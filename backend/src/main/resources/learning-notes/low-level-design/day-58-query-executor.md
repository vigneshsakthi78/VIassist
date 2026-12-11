# Day 58: Design a Query Executor (the Volcano iterator model: operators with open, next and close; scan, filter, project, nested-loop, hash and sort-merge joins, sort, grouped aggregation and limit; SQL's rules for NULL; counted join costs, pipelining against blocking operators, and a hash join's table built by four real threads five ways)

**Goal:**
- Design the part of a database that runs a query plan, as in an LLD round: each operator is an object with `open()`, `next()` and `close()`, operators are stacked into a tree, and rows are pulled up one at a time from the leaves.
- Know what interviewers probe: why the iterator interface makes operators composable, which operators **pipeline** (filter, project, limit) and which **block** (sort, aggregate, a hash join's build side), how the three join algorithms differ in cost and when each wins, what happens with duplicate keys, why `NULL = NULL` doesn't join, why `COUNT(col)` skips NULLs while a global aggregate over no rows still returns one row, why `LIMIT` must stop pulling, and why a shared hash table needs a concurrent design.
- Ready for: "Design a query execution engine", "Implement a hash join", "Nested loop vs hash vs merge join?", "What does `SELECT COUNT(*) FROM t WHERE false` return?", "How does LIMIT avoid reading the whole table?", "How do you parallelise a hash join?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Rows are arrays of nullable integers; the data is synthetic and seeded.
- `QueryExecutor` printed the same output on 6 runs (md5 `5e3d232c`), and the pasted output is a 7th. Its 12 tests passed, all 8 planted bugs (mutants) were killed, and the real design failed 0 of 2,000 random runs. Each run builds 3 random plans up to 3 levels deep over small tables with 20% NULLs, executes each plan **twice on the same operator objects** (open again after close), and compares with a separate model. The model evaluates the plan eagerly on whole lists: joins by a double loop whatever the algorithm, sort by insertion, groups by linear search. Rows are compared in order where the order is defined (scan, filter, project, sort over ordered input, limit) and as a multiset elsewhere, plus a check that sorted output really is sorted.
- `QERace` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - My test 11 expected `[27,1]` as the second row of `ORDER BY (37 × i) mod 1000`. That was my arithmetic, not the code: 37 × 27 = 999, so the value 1 comes from i = 973. I fixed the expected value to `[973,1] [946,2]`, and the real design then passed all 12 tests.
  - The `BuildKeepsLast` mutant didn't compile at first (`List.of(row)` spreads an array argument into its elements); I built the one-row list by hand.
  - My first `QERace` ran the unsafe shared `HashMap` in the middle of the measurements, three times, with a 20 s wait for its threads. Its last repetition finished but had lost 584,146 keys; the run as a whole took 2.5 minutes of wall time and 13 minutes of CPU, so in at least one repetition the threads must have kept spinning after the wait, using CPU during the measurements that followed. My second version ran it once, last, and its 4 threads were still running after 5 s; then the lookups that check the result hung as well. Now the joins are timed first, the unsafe build runs once, last, with a 5 s limit on both the build and the check, and the program exits without waiting for the spinning threads.
  - To name which tests kill each mutant (section 6), I ran a throwaway copy of `QueryExecutor` once with every test result printed; that copy was deleted.
- **What the runs showed:**
  - **The join algorithm decides the cost:** on 2,000 × 2,000 rows, the nested loop made 4,000,000 key comparisons and read 4,002,000 rows (the inner side 2,000 times); the hash join made 2,000 probes and read each row once; the merge join made 39,964 comparisons, mostly in its two sorts. All three returned the same 4,057 rows. On 20,000 × 20,000 rows, the nested loop took 869.1–968.9 ms, the hash join 6.2–8.3 ms and the merge join 11.4–18.4 ms.
  - **Skew multiplies the output, not just the work:** with half of each side on one key, all three joins returned 1,003,008 rows from 4,000 input rows.
  - **Pipelining stops early; a sort doesn't:** `LIMIT 10` over a filter read 943 of 1,000,000 rows; with a sort in between, it read all 1,000,000.
  - **A shared `HashMap` built by 4 threads is not just wrong, it can hang:** in all 7 runs, 3 or 4 of the 4 threads were still running after 5 s, and checking the keys didn't finish within 5 s either: the table was corrupted. (In my first, flawed version of the program, one build did finish, and had lost 584,146 of the 2,000,000 keys.) Partitioning the keys so each thread owns its own map, or a `ConcurrentHashMap`, built the 2,000,000-key table in 96–134 ms and 97–192 ms against 228–445 ms for one thread, losing nothing; one lock around a `HashMap` (`synchronizedMap`) was slower than one thread (527–701 ms).
- Builds on low-level design [Day 3](day-03-design-patterns-for-lld.md) (iterator and composite), [Day 5](day-05-concurrency-in-lld.md) (shared state between threads), [Day 55](day-55-b-plus-tree-index.md) (the index a scan could use), [Day 56](day-56-buffer-pool-manager.md) (where a real scan's pages come from) and [Day 57](day-57-lock-manager.md) (the locks a query takes while it runs).

---

## 1. Words you need today
> **In one line:** a query executor runs a tree of operators, each pulling rows from its children and handing them to its parent.
>
> **Picture:** an assembly line in reverse: the packer at the end asks the worker before them for one item, who asks the worker before them, all the way back to the warehouse shelf.

- **Plan:** a tree of operators chosen by the query optimiser (not built today); leaves read tables, the root produces the result.
- **Volcano (iterator) model:** every operator implements `open()` (prepare), `next()` (return one row, or nothing when done) and `close()` (release); a parent calls its children's methods. Named after Goetz Graefe's Volcano system, as I know it.
- **Pipelining operator:** produces a row as soon as it has read enough input for that row (scan, filter, project, limit, the probe side of a hash join).
- **Blocking operator:** must read all of its input before producing its first row (sort, aggregate, the build side of a hash join, and both sides of a merge join that must sort them).
- **Nested-loop join:** for each row of the outer (left) side, scan the inner (right) side and keep matching pairs. **Hash join:** build a hash table on one side's key, then probe it with each row of the other side. **Sort-merge join:** sort both sides by the key and walk them together.
- **Equi-join:** a join on equality of keys; all three algorithms here are inner equi-joins.
- **NULL semantics (SQL):** a comparison with NULL is *unknown*, so `WHERE x > 5` drops NULLs and `NULL = NULL` doesn't join; `COUNT(col)`, `SUM`, `MIN` and `MAX` skip NULLs; `GROUP BY` puts all NULLs in one group; `SUM` over no values is NULL; an aggregate with no `GROUP BY` returns exactly one row even for no input.
- **Stable sort:** rows with equal keys keep their input order. SQL itself doesn't promise an order for ties; this executor does, which makes its output testable.

## 2. Requirements
> **In one line:** composable operators that return exactly the rows SQL defines, read no more than they need, and can be run again.
>
> **Picture:** the assembly line's rule book.

**Functional:**
- Operators: scan, filter (`col = | < | > constant`), project (pick and reorder columns), nested-loop, hash and merge joins, sort (nulls first, stable), aggregate (`GROUP BY` one column or none; `COUNT`, `SUM`, `MIN`, `MAX` of one column) and limit.
- The three joins return the same rows (as a multiset) for the same inputs, including duplicate keys on both sides.
- NULLs follow SQL's rules (section 1).
- A plan can be opened again after it is closed and returns the same rows.

**Non-functional:**
- Pipelining: `LIMIT n` above a pipeline reads only as many rows as it needs.
- Memory: only blocking operators hold rows; a pipeline holds one row per operator.
- Each `open` is matched by a `close`, so resources (files, buffer-pool pins, hash tables) are released.
- Parallel builds must be correct; section 10 measures four designs.

## 3. Entities and responsibilities
> **In one line:** a plan node describes, an operator executes, an executor owns the counters, and a model checks.
>
> **Picture:** the work order, the workers, the foreman's tally sheet, and an inspector who does the job by hand.

| Entity | Holds | Responsibility |
|---|---|---|
| `Node` (record) | operator name, children, parameters, table | describes a plan; read by both the executor and the model |
| `Op` (interface) | — | `open`, `next`, `close` |
| `Scan`, `Filter`, `Project`, `Limit` | child, parameters, a position | pipelining operators |
| `NestedLoop`, `HashJoin`, `MergeJoin` | two children, key columns, a hash table or sorted lists | joins |
| `Sort`, `Agg` | child, buffered rows or groups | blocking operators |
| `Exec` | counters (rows read, opens, closes, rescans, comparisons) and the rule hooks the mutants override | builds operators from nodes and runs plans |
| `model` | — | evaluates a plan on whole lists, a different way, for checking |

## 4. The flow of a query
> **In one line:** the root's `next()` pulls a row through the tree; blocking operators do their work in `open()`.
>
> **Picture:** the packer tugs a string, and the tug runs back along the line.

```
limit(10)                      open(): child.open()                     next(): if count == n -> done; r = child.next(); count++
  filter(b = 42)               open(): child.open()                     next(): pull until a row passes (NULL never passes)
    scan(big)                  open(): position = 0                     next(): the next row, or done

hash join(left key, right key) open(): read ALL of left into map key -> list of rows (skip NULL keys); then right.open()
                               next(): for the current right row, return each matching left row in turn; then pull the next right row
merge join                     open(): read and sort both sides (NULL keys skipped); walk them; for equal keys emit every pair of the two runs
nested loop                    open(): left.open(), right.open(), cur = left.next()
                               next(): pull right rows; on match return cur+row; when right ends: cur = left.next(), right.close(), right.open()
sort(col)                      open(): read ALL rows, stable sort by col with NULLs first     next(): the next sorted row
agg(group col, value col)      open(): read ALL rows into groups; no GROUP BY and no rows -> one row (count 0, NULLs)
```

## 5. APIs
> **In one line:** three methods per operator, and plan builders that read like the query.
>
> **Picture:** the work order form.

```java
interface Op { void open(); Integer[] next(); void close(); }          // next() returns null when done

Node plan = limit(sort(filter(scan(orders), 2, 2, 100), 1), 10);       // SELECT * FROM orders WHERE c2 > 100 ORDER BY c1 LIMIT 10
List<Integer[]> rows = new Exec().run(plan);                           // open, pull until null, close
Node j = join("hash", scan(emp), scan(dept), 1, 0);                    // emp JOIN dept ON emp.c1 = dept.c0 (left is the build side)
Node a = agg(scan(emp), -1, 1);                                        // SELECT NULL, COUNT(c1), SUM(c1), MIN(c1), MAX(c1) FROM emp
```

## 6. The key design decisions
> **In one line:** each choice below is one hook in `Exec`, and a planted bug that reverses it fails the named tests.
>
> **Picture:** the rule book, with the accident each rule prevents.

| Decision | Planted bug | Tests that kill it | Random runs it fails (of 2,000) |
|---|---|---|---|
| NULL keys never join | `NullsJoin`: NULL = NULL matches | 3 | 226 |
| a hash bucket keeps every row with that key | `BuildKeepsLast`: one row per key | 2, 6 | 86 |
| merge join pairs whole runs of equal keys | `MergeOnePair`: one pair, then both sides advance | 3, 5, 6 | 131 |
| the nested loop restarts its inner side for each outer row | `NoRewind`: the inner side is read once | 3, 4, 6 | 187 |
| `COUNT(col)` skips NULLs | `CountNulls`: counts every row | 8 | 291 |
| a global aggregate over no rows returns one row | `EmptyNoRow`: returns none | 7 | 115 |
| sort is stable | `UnstableSort`: ties in reverse input order | 9 | 159 |
| limit checks its count before pulling | `LimitPullsExtra`: pulls one more row first | 10 | 679 |

- Both join mutants also fail test 3, for different reasons: `MergeOnePair` because emp's key 20 matches two dept rows, and `NoRewind` because only the first employee ever sees the dept rows.
- **Why the iterator interface:** every operator has the same shape, so any operator can sit above any other (the composite pattern), the optimiser can swap one join for another without touching its parent, and rows flow without materialising whole tables. Its cost is a virtual call per row per operator; section 11 mentions the batch-at-a-time alternative.
- **Why the left side is the build side:** the optimiser should make the smaller input the build side, because the hash table must fit in memory; the executor takes the order it is given.

## 7. The full program
> **In one line:** the operators, the eight mutants, the model, random plans, 12 tests, and a demo of join costs and pipelining.
>
> **Picture:** the assembly line, built and inspected.

```java
import java.util.*;
public class QueryExecutor {                                                    // a Volcano-style executor: open/next/close operators, three joins, sort, aggregate, limit, SQL nulls; 12 tests, 8 mutants, a model
    // ---- a plan is a tree of nodes; the executor and the model both read it ----
    record Node(String op, Node l, Node r, int[] p, List<Integer[]> table) {}
    static Node scan(List<Integer[]> t) { return new Node("scan", null, null, new int[0], t); }
    static Node filter(Node c, int col, int cmp, int v) { return new Node("filter", c, null, new int[]{col, cmp, v}, null); }  // cmp 0 '=', 1 '<', 2 '>'
    static Node project(Node c, int... cols) { return new Node("project", c, null, cols, null); }
    static Node join(String kind, Node l, Node r, int lc, int rc) { return new Node(kind, l, r, new int[]{lc, rc}, null); }   // "nlj", "hash", "merge"
    static Node sort(Node c, int col) { return new Node("sort", c, null, new int[]{col}, null); }
    static Node agg(Node c, int g, int a) { return new Node("agg", c, null, new int[]{g, a}, null); }   // g = -1: one global group
    static Node limit(Node c, int n) { return new Node("limit", c, null, new int[]{n}, null); }

    interface Op { void open(); Integer[] next(); void close(); }               // next() returns null when there are no more rows
    static Integer[] concat(Integer[] a, Integer[] b) { Integer[] o = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, o, a.length, b.length); return o; }
    static int nullsFirst(Integer a, Integer b) { return a == null ? (b == null ? 0 : -1) : b == null ? 1 : Integer.compare(a, b); }

    static class Exec {
        long pulls, opens, closes, rescans, comparisons, overPull;              // counters the tests and the demo read
        boolean nullsMatch() { return false; }                                  // SQL: NULL = NULL is not true, so null keys never join
        boolean keyEq(Integer a, Integer b) { comparisons++; if (a == null || b == null) return nullsMatch() && a == null && b == null; return a.equals(b); }
        boolean rewind() { return true; }                                       // the nested loop restarts its inner side for each outer row
        void addToBuild(Map<Integer, List<Integer[]>> m, Integer k, Integer[] row) { m.computeIfAbsent(k, x -> new ArrayList<>()).add(row); }
        boolean wholeRuns() { return true; }                                    // merge join pairs every left row of a key with every right row of it
        Comparator<int[]> tieOrder() { return Comparator.comparingInt(x -> x[1]); }   // stable sort: equal keys keep input order
        boolean countRow(Integer v) { return v != null; }                        // COUNT(col) skips nulls
        boolean emptyGlobalRow() { return true; }                                // an aggregate with no GROUP BY returns one row even with no input
        boolean pullBeforeCheck() { return false; }

        Op build(Node n) {
            return switch (n.op()) {
                case "scan" -> new Scan(n.table()); case "filter" -> new Filter(build(n.l()), n.p()); case "project" -> new Project(build(n.l()), n.p());
                case "nlj" -> new NestedLoop(build(n.l()), build(n.r()), n.p()[0], n.p()[1]); case "hash" -> new HashJoin(build(n.l()), build(n.r()), n.p()[0], n.p()[1]);
                case "merge" -> new MergeJoin(build(n.l()), build(n.r()), n.p()[0], n.p()[1]); case "sort" -> new Sort(build(n.l()), n.p()[0]);
                case "agg" -> new Agg(build(n.l()), n.p()[0], n.p()[1]); case "limit" -> new Limit(build(n.l()), n.p()[0]);
                default -> throw new IllegalArgumentException(n.op());
            };
        }
        List<Integer[]> run(Node n) { Op op = build(n); List<Integer[]> out = new ArrayList<>(); op.open(); for (Integer[] r; (r = op.next()) != null; ) out.add(r); op.close(); return out; }

        class Scan implements Op {
            final List<Integer[]> t; int i;
            Scan(List<Integer[]> t) { this.t = t; }
            public void open() { i = 0; opens++; }
            public Integer[] next() { if (i == t.size()) return null; pulls++; return t.get(i++); }
            public void close() { closes++; }
        }
        class Filter implements Op {
            final Op c; final int col, cmp, v;
            Filter(Op c, int[] p) { this.c = c; col = p[0]; cmp = p[1]; v = p[2]; }
            public void open() { c.open(); }
            public Integer[] next() {
                for (Integer[] r; (r = c.next()) != null; ) { Integer x = r[col]; if (x == null) continue;   // a comparison with NULL is unknown: the row is dropped
                    if (cmp == 0 ? x == v : cmp == 1 ? x < v : x > v) return r; }
                return null;
            }
            public void close() { c.close(); }
        }
        class Project implements Op {
            final Op c; final int[] cols;
            Project(Op c, int[] cols) { this.c = c; this.cols = cols; }
            public void open() { c.open(); }
            public Integer[] next() { Integer[] r = c.next(); if (r == null) return null; Integer[] o = new Integer[cols.length]; for (int i = 0; i < cols.length; i++) o[i] = r[cols[i]]; return o; }
            public void close() { c.close(); }
        }
        class NestedLoop implements Op {                                        // for each outer row, scan the inner side again
            final Op l, r; final int lc, rc; Integer[] cur;
            NestedLoop(Op l, Op r, int lc, int rc) { this.l = l; this.r = r; this.lc = lc; this.rc = rc; }
            public void open() { l.open(); r.open(); cur = l.next(); }
            public Integer[] next() {
                while (cur != null) {
                    Integer[] x = r.next();
                    if (x == null) { cur = l.next(); if (cur != null && rewind()) { r.close(); r.open(); rescans++; } continue; }
                    if (keyEq(cur[lc], x[rc])) return concat(cur, x);
                }
                return null;
            }
            public void close() { l.close(); r.close(); }
        }
        class HashJoin implements Op {                                          // build a table from the left side, stream the right side past it
            final Op l, r; final int lc, rc; Map<Integer, List<Integer[]>> table; Integer[] probe; List<Integer[]> hits = List.of(); int hi;
            HashJoin(Op l, Op r, int lc, int rc) { this.l = l; this.r = r; this.lc = lc; this.rc = rc; }
            public void open() {
                table = new HashMap<>(); l.open();
                for (Integer[] x; (x = l.next()) != null; ) if (x[lc] != null || nullsMatch()) addToBuild(table, x[lc], x);
                l.close(); r.open(); hits = List.of(); hi = 0;
            }
            public Integer[] next() {
                while (hi == hits.size()) {
                    probe = r.next(); if (probe == null) return null;
                    comparisons++; hits = (probe[rc] == null && !nullsMatch()) ? List.of() : table.getOrDefault(probe[rc], List.of()); hi = 0;
                }
                return concat(hits.get(hi++), probe);
            }
            public void close() { r.close(); table = null; }
        }
        class MergeJoin implements Op {                                         // sort both sides by the key, then walk them together
            final Op l, r; final int lc, rc; List<Integer[]> out; int oi;
            MergeJoin(Op l, Op r, int lc, int rc) { this.l = l; this.r = r; this.lc = lc; this.rc = rc; }
            List<Integer[]> sorted(Op o, int c) {
                List<Integer[]> a = new ArrayList<>(); o.open(); for (Integer[] x; (x = o.next()) != null; ) if (x[c] != null || nullsMatch()) a.add(x); o.close();
                a.sort((p, q) -> { comparisons++; return nullsFirst(p[c], q[c]); }); return a;
            }
            public void open() {
                List<Integer[]> a = sorted(l, lc), b = sorted(r, rc); out = new ArrayList<>(); oi = 0; int i = 0, j = 0;
                while (i < a.size() && j < b.size()) {
                    comparisons++; int c = nullsFirst(a.get(i)[lc], b.get(j)[rc]);
                    if (c < 0) i++; else if (c > 0) j++;
                    else if (!wholeRuns()) { out.add(concat(a.get(i++), b.get(j++))); }
                    else {
                        int i2 = i, j2 = j; while (i2 < a.size() && nullsFirst(a.get(i2)[lc], a.get(i)[lc]) == 0) i2++; while (j2 < b.size() && nullsFirst(b.get(j2)[rc], b.get(j)[rc]) == 0) j2++;
                        for (int x = i; x < i2; x++) for (int y = j; y < j2; y++) out.add(concat(a.get(x), b.get(y)));   // every pair in the two runs
                        i = i2; j = j2;
                    }
                }
            }
            public Integer[] next() { return oi < out.size() ? out.get(oi++) : null; }
            public void close() { out = null; }
        }
        class Sort implements Op {                                              // a blocking operator: reads everything on open
            final Op c; final int col; List<Integer[]> out; int oi;
            Sort(Op c, int col) { this.c = c; this.col = col; }
            public void open() {
                List<Integer[]> a = new ArrayList<>(); c.open(); for (Integer[] x; (x = c.next()) != null; ) a.add(x); c.close();
                List<int[]> idx = new ArrayList<>(); for (int i = 0; i < a.size(); i++) idx.add(new int[]{0, i});
                Comparator<int[]> byKey = (p, q) -> nullsFirst(a.get(p[1])[col], a.get(q[1])[col]);
                idx.sort(byKey.thenComparing(tieOrder()));
                out = new ArrayList<>(); for (int[] p : idx) out.add(a.get(p[1])); oi = 0;
            }
            public Integer[] next() { return oi < out.size() ? out.get(oi++) : null; }
            public void close() { out = null; }
        }
        class Agg implements Op {                                               // GROUP BY g: COUNT(a), SUM(a), MIN(a), MAX(a); NULLs skipped, NULL group kept
            final Op c; final int g, a; Iterator<Integer[]> it;
            Agg(Op c, int g, int a) { this.c = c; this.g = g; this.a = a; }
            public void open() {
                Map<Integer, long[]> m = new LinkedHashMap<>();                   // count, sum, min, max, number of non-null values
                c.open();
                for (Integer[] x; (x = c.next()) != null; ) {
                    long[] s = m.computeIfAbsent(g < 0 ? null : x[g], k -> new long[]{0, 0, Long.MAX_VALUE, Long.MIN_VALUE, 0});
                    Integer v = x[a]; if (countRow(v)) s[0]++; if (v != null) { s[1] += v; s[2] = Math.min(s[2], v); s[3] = Math.max(s[3], v); s[4]++; }
                }
                c.close();
                if (g < 0 && m.isEmpty() && emptyGlobalRow()) m.put(null, new long[]{0, 0, Long.MAX_VALUE, Long.MIN_VALUE, 0});
                List<Integer[]> out = new ArrayList<>();
                for (var e : m.entrySet()) { long[] s = e.getValue(); boolean any = s[4] > 0;
                    out.add(new Integer[]{e.getKey(), (int) s[0], any ? (int) s[1] : null, any ? (int) s[2] : null, any ? (int) s[3] : null}); }   // SUM of no values is NULL
                it = out.iterator();
            }
            public Integer[] next() { return it.hasNext() ? it.next() : null; }
            public void close() { it = null; }
        }
        class Limit implements Op {                                             // stops pulling once it has n rows
            final Op c; final int n; int count, pulled;
            Limit(Op c, int n) { this.c = c; this.n = n; }
            public void open() { c.open(); count = 0; pulled = 0; }
            public Integer[] next() {
                if (pullBeforeCheck()) { Integer[] r = c.next(); if (r != null) pulled++; overPull = Math.max(overPull, pulled - n); if (count >= n) return null; if (r != null) count++; return r; }
                if (count >= n) return null;
                Integer[] r = c.next(); if (r != null) { count++; pulled++; } return r;
            }
            public void close() { c.close(); }
        }
    }
    // ---- planted bugs (mutants) ----
    static class NullsJoin extends Exec { boolean nullsMatch() { return true; } }
    static class BuildKeepsLast extends Exec { void addToBuild(Map<Integer, List<Integer[]>> m, Integer k, Integer[] row) { List<Integer[]> one = new ArrayList<>(); one.add(row); m.put(k, one); } }
    static class MergeOnePair extends Exec { boolean wholeRuns() { return false; } }
    static class NoRewind extends Exec { boolean rewind() { return false; } }
    static class CountNulls extends Exec { boolean countRow(Integer v) { return true; } }
    static class EmptyNoRow extends Exec { boolean emptyGlobalRow() { return false; } }
    static class UnstableSort extends Exec { Comparator<int[]> tieOrder() { return Comparator.comparingInt((int[] x) -> x[1]).reversed(); } }
    static class LimitPullsExtra extends Exec { boolean pullBeforeCheck() { return true; } }
    interface Maker { Exec make(); }

    // ---- the model: evaluate the plan eagerly on whole lists; joins by double loop; sort by insertion; groups by linear search ----
    record Res(List<Integer[]> rows, boolean ordered) {}
    static Res model(Node n) {
        switch (n.op()) {
            case "scan": return new Res(new ArrayList<>(n.table()), true);
            case "filter": { Res c = model(n.l()); List<Integer[]> o = new ArrayList<>(); int[] p = n.p();
                for (Integer[] r : c.rows()) { Integer x = r[p[0]]; if (x != null && (p[1] == 0 ? x == p[2] : p[1] == 1 ? x < p[2] : x > p[2])) o.add(r); } return new Res(o, c.ordered()); }
            case "project": { Res c = model(n.l()); List<Integer[]> o = new ArrayList<>(); for (Integer[] r : c.rows()) { Integer[] y = new Integer[n.p().length]; for (int i = 0; i < y.length; i++) y[i] = r[n.p()[i]]; o.add(y); } return new Res(o, c.ordered()); }
            case "nlj": case "hash": case "merge": { Res a = model(n.l()), b = model(n.r()); List<Integer[]> o = new ArrayList<>();
                for (Integer[] x : a.rows()) for (Integer[] y : b.rows()) { Integer k1 = x[n.p()[0]], k2 = y[n.p()[1]]; if (k1 != null && k2 != null && k1.intValue() == k2.intValue()) o.add(concat(x, y)); }
                return new Res(o, false); }
            case "sort": { Res c = model(n.l()); List<Integer[]> o = new ArrayList<>(); int col = n.p()[0];
                for (Integer[] r : c.rows()) { int i = o.size(); while (i > 0 && nullsFirst(o.get(i - 1)[col], r[col]) > 0) i--; o.add(i, r); }   // insert after equal keys: stable
                return new Res(o, c.ordered()); }
            case "agg": { Res c = model(n.l()); int g = n.p()[0], a = n.p()[1]; List<Integer> keys = new ArrayList<>(); List<List<Integer>> vals = new ArrayList<>();
                for (Integer[] r : c.rows()) { Integer k = g < 0 ? null : r[g]; int i = keys.indexOf(k); if (i < 0) { keys.add(k); vals.add(new ArrayList<>()); i = keys.size() - 1; } vals.get(i).add(r[a]); }
                if (g < 0 && keys.isEmpty()) { keys.add(null); vals.add(new ArrayList<>()); }
                List<Integer[]> o = new ArrayList<>();
                for (int i = 0; i < keys.size(); i++) { List<Integer> nn = vals.get(i).stream().filter(Objects::nonNull).toList();
                    o.add(new Integer[]{keys.get(i), nn.size(), nn.isEmpty() ? null : nn.stream().mapToInt(x -> x).sum(), nn.isEmpty() ? null : Collections.min(nn), nn.isEmpty() ? null : Collections.max(nn)}); }
                return new Res(o, false); }
            case "limit": { Res c = model(n.l()); return new Res(new ArrayList<>(c.rows().subList(0, Math.min(n.p()[0], c.rows().size()))), true); }
        }
        throw new IllegalArgumentException(n.op());
    }
    static List<String> keys(List<Integer[]> rows) { List<String> s = new ArrayList<>(); for (Integer[] r : rows) s.add(Arrays.toString(r)); return s; }
    static boolean same(List<Integer[]> got, Res want, Node n) {
        List<String> g = keys(got), w = keys(want.rows());
        if (!want.ordered()) { Collections.sort(g); Collections.sort(w); }
        if (!g.equals(w)) return false;
        if (n.op().equals("sort")) for (int i = 1; i < got.size(); i++) if (nullsFirst(got.get(i - 1)[n.p()[0]], got.get(i)[n.p()[0]]) > 0) return false;  // sorted even when ties are free
        return true;
    }
    // ---- random plans ----
    static List<Integer[]> table(Random r, int cols, int maxRows) { List<Integer[]> t = new ArrayList<>(); int n = r.nextInt(maxRows + 1); for (int i = 0; i < n; i++) { Integer[] x = new Integer[cols]; for (int j = 0; j < cols; j++) x[j] = r.nextInt(5) == 0 ? null : r.nextInt(5); t.add(x); } return t; }
    record Gen(Node n, int cols, boolean ordered) {}
    static Gen gen(Random r, int depth) {
        if (depth == 0 || r.nextInt(4) == 0) return new Gen(scan(table(r, 2, 7)), 2, true);
        Gen c = gen(r, depth - 1); int k = r.nextInt(c.ordered() ? 7 : 6);
        switch (k) {
            case 0: return new Gen(filter(c.n(), r.nextInt(c.cols()), r.nextInt(3), r.nextInt(5)), c.cols(), c.ordered());
            case 1: { int m = 1 + r.nextInt(3); int[] p = new int[m]; for (int i = 0; i < m; i++) p[i] = r.nextInt(c.cols()); return new Gen(project(c.n(), p), m, c.ordered()); }
            case 2: case 3: { Gen d = gen(r, depth - 1); String kind = new String[]{"nlj", "hash", "merge"}[r.nextInt(3)]; return new Gen(join(kind, c.n(), d.n(), r.nextInt(c.cols()), r.nextInt(d.cols())), c.cols() + d.cols(), false); }
            case 4: return new Gen(sort(c.n(), r.nextInt(c.cols())), c.cols(), c.ordered());
            case 5: return new Gen(agg(c.n(), r.nextInt(3) == 0 ? -1 : r.nextInt(c.cols()), r.nextInt(c.cols())), 5, false);
            default: return new Gen(limit(c.n(), r.nextInt(5)), c.cols(), true);
        }
    }
    static boolean randomRun(Maker mk, long seed) {                             // three plans per seed; each run twice on the same operators (open again after close)
        Random r = new Random(seed);
        for (int q = 0; q < 3; q++) {
            Node n = gen(r, 3).n(); Exec e = mk.make(); Res want = model(n);
            Op op = e.build(n);
            for (int pass = 0; pass < 2; pass++) { List<Integer[]> got = new ArrayList<>(); op.open(); for (Integer[] x; (x = op.next()) != null; ) got.add(x); op.close(); if (!same(got, want, n)) return false; }
            if (e.overPull > 0 || e.opens != e.closes) return false;
        }
        return true;
    }
    // ---- tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static List<Integer[]> rows(Integer[]... r) { return new ArrayList<>(Arrays.asList(r)); }
    static Integer[] R(Integer... v) { return v; }
    static String show(List<Integer[]> l) { StringJoiner s = new StringJoiner(" "); for (Integer[] r : l) s.add(Arrays.toString(r).replace(" ", "")); return s.toString(); }
    static String sorted(List<Integer[]> l) { List<String> k = keys(l); Collections.sort(k); return String.join(" ", k).replace(", ", ","); }
    static boolean suite(Maker mk) {
        int f0 = failed;
        List<Integer[]> emp = rows(R(1, 10), R(2, 20), R(3, null), R(null, 40)), dept = rows(R(10, 7), R(20, 8), R(20, 9), R(null, 6));
        { Exec e = mk.make(); check("1 filter drops nulls, project picks columns", show(e.run(project(filter(scan(emp), 1, 2, 5), 1, 0))).equals("[10,1] [20,2] [40,null]")); }
        { List<Integer[]> l = rows(R(1, 5), R(2, 5)), r = rows(R(5, 0), R(5, 1), R(5, 2)); Exec e = mk.make();
          check("2 hash join keeps every duplicate (2 x 3 = 6 rows)", e.run(join("hash", scan(l), scan(r), 1, 0)).size() == 6); }
        { boolean ok = true; for (String k : new String[]{"nlj", "hash", "merge"}) { Exec e = mk.make(); ok &= sorted(e.run(join(k, scan(emp), scan(dept), 1, 0))).equals("[1,10,10,7] [2,20,20,8] [2,20,20,9]"); }
          check("3 null keys never join, in all three joins", ok); }
        { List<Integer[]> l = rows(R(1), R(2), R(3)), r = rows(R(1), R(2), R(3)); Exec e = mk.make(); List<Integer[]> out = e.run(join("nlj", scan(l), scan(r), 0, 0));
          check("4 nested loop rescans the inner side per outer row", out.size() == 3 && e.rescans == 2 && e.comparisons == 9); }
        { List<Integer[]> l = rows(R(7, 1), R(7, 2), R(8, 3)), r = rows(R(7, 4), R(8, 5), R(7, 6)); Exec e = mk.make();
          check("5 merge join pairs whole runs of equal keys", sorted(e.run(join("merge", scan(l), scan(r), 0, 0))).equals("[7,1,7,4] [7,1,7,6] [7,2,7,4] [7,2,7,6] [8,3,8,5]")); }
        { Random rr = new Random(58); List<Integer[]> a = table(rr, 2, 40), b = table(rr, 2, 40); String[] res = new String[3]; int i = 0;
          for (String k : new String[]{"nlj", "hash", "merge"}) { Exec e = mk.make(); res[i++] = sorted(e.run(join(k, scan(a), scan(b), 0, 1))); }
          check("6 the three joins return the same rows", res[0].equals(res[1]) && res[1].equals(res[2]) && !res[0].isEmpty()); }
        { Exec e = mk.make(); check("7 an aggregate with no GROUP BY over no rows returns one row", show(e.run(agg(filter(scan(emp), 0, 2, 99), -1, 1))).equals("[null,0,null,null,null]")); }
        { List<Integer[]> t = rows(R(1, 5), R(1, null), R(null, 3), R(null, null), R(2, null)); Exec e = mk.make();
          check("8 COUNT skips nulls, the NULL group is a group, SUM of nothing is NULL", sorted(e.run(agg(scan(t), 0, 1))).equals("[1,1,5,5,5] [2,0,null,null,null] [null,1,3,3,3]")); }
        { List<Integer[]> t = rows(R(2, 1), R(1, 2), R(null, 3), R(2, 4), R(1, 5)); Exec e = mk.make();
          check("9 sort is stable and puts nulls first", show(e.run(sort(scan(t), 0))).equals("[null,3] [1,2] [1,5] [2,1] [2,4]")); }
        { List<Integer[]> big = new ArrayList<>(); for (int i = 0; i < 1000; i++) big.add(R(i, i % 7)); Exec e = mk.make(); List<Integer[]> out = e.run(limit(scan(big), 2));
          check("10 limit pulls only the rows it returns", out.size() == 2 && e.pulls == 2 && e.overPull == 0); }
        { List<Integer[]> big = new ArrayList<>(); for (int i = 0; i < 1000; i++) big.add(R(i, (i * 37) % 1000)); Exec e = mk.make(); List<Integer[]> out = e.run(limit(sort(scan(big), 1), 3));
          check("11 limit over sort: sort reads all 1,000, limit returns 3", e.pulls == 1000 && show(out).equals("[0,0] [973,1] [946,2]")); }
        { Exec e = mk.make(); Op op = e.build(join("nlj", filter(scan(emp), 1, 1, 30), scan(dept), 1, 0)); String a = "", b = "";
          op.open(); for (Integer[] x; (x = op.next()) != null; ) a += Arrays.toString(x); op.close(); op.open(); for (Integer[] x; (x = op.next()) != null; ) b += Arrays.toString(x); op.close();
          check("12 a plan can be opened again and gives the same rows; every open is closed", a.equals(b) && !a.isEmpty() && e.opens == e.closes); }
        return failed == f0;
    }
    public static void main(String[] args) {
        System.out.println("tests on the real design:"); suite(Exec::new); System.out.println("  " + passed + " passed, " + failed + " failed");
        Map<String, Maker> muts = new LinkedHashMap<>();
        muts.put("NullsJoin", NullsJoin::new); muts.put("BuildKeepsLast", BuildKeepsLast::new); muts.put("MergeOnePair", MergeOnePair::new); muts.put("NoRewind", NoRewind::new);
        muts.put("CountNulls", CountNulls::new); muts.put("EmptyNoRow", EmptyNoRow::new); muts.put("UnstableSort", UnstableSort::new); muts.put("LimitPullsExtra", LimitPullsExtra::new);
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String crash = "";
            try { survived = suite(mu.getValue()); } catch (RuntimeException ex) { survived = false; crash = ", then " + ex.getClass().getSimpleName() + " stopped the suite"; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + crash + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd)) bad++; } catch (RuntimeException ex) { bad++; } }
            alone.append(String.format("  %-18s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs against the model alone (no hand-written test; 3 plans per run, each executed twice):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Exec::new, sd)) realBad++;
        System.out.println("  real design        fails " + realBad + " of 2,000 random runs");
        demo();
    }
    static void demo() {
        System.out.println("join cost, counted (2,000 x 2,000 rows, keys 0-999 on both sides):");
        for (int skew = 0; skew < 2; skew++) {
            Random r = new Random(5858); List<Integer[]> a = new ArrayList<>(), b = new ArrayList<>();
            for (int i = 0; i < 2000; i++) { a.add(R(skew == 1 && r.nextInt(2) == 0 ? 7 : r.nextInt(1000), i)); b.add(R(skew == 1 && r.nextInt(2) == 0 ? 7 : r.nextInt(1000), i)); }
            System.out.println(skew == 0 ? "  uniform keys:" : "  half of each side has key 7:");
            for (String k : new String[]{"nlj", "hash", "merge"}) { Exec e = new Exec(); int out = e.run(join(k, scan(a), scan(b), 0, 0)).size();
                System.out.printf("    %-6s output %,9d rows  key comparisons or probes %,11d  rows read %,d  inner rescans %,d%n", k, out, e.comparisons, e.pulls, e.rescans); }
        }
        List<Integer[]> big = new ArrayList<>(); for (int i = 0; i < 1_000_000; i++) big.add(R(i, i % 100));
        Exec e1 = new Exec(); e1.run(limit(filter(scan(big), 1, 0, 42), 10));
        Exec e2 = new Exec(); e2.run(limit(sort(filter(scan(big), 1, 0, 42), 0), 10));
        System.out.printf("pipelining: LIMIT 10 over a filter (1 row in 100 passes) read %,d of 1,000,000 rows; with a sort in between it read %,d%n", e1.pulls, e2.pulls);
    }
}
```

Real output (JDK 21):

```text
tests on the real design:
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  NullsJoin: killed (1 failing test)
  BuildKeepsLast: killed (2 failing tests)
  MergeOnePair: killed (3 failing tests)
  NoRewind: killed (3 failing tests)
  CountNulls: killed (1 failing test)
  EmptyNoRow: killed (1 failing test)
  UnstableSort: killed (1 failing test)
  LimitPullsExtra: killed (1 failing test)
  8/8 mutants killed
random runs against the model alone (no hand-written test; 3 plans per run, each executed twice):
  NullsJoin          fails 226 of 2,000 random runs
  BuildKeepsLast     fails 86 of 2,000 random runs
  MergeOnePair       fails 131 of 2,000 random runs
  NoRewind           fails 187 of 2,000 random runs
  CountNulls         fails 291 of 2,000 random runs
  EmptyNoRow         fails 115 of 2,000 random runs
  UnstableSort       fails 159 of 2,000 random runs
  LimitPullsExtra    fails 679 of 2,000 random runs
  real design        fails 0 of 2,000 random runs
join cost, counted (2,000 x 2,000 rows, keys 0-999 on both sides):
  uniform keys:
    nlj    output     4,057 rows  key comparisons or probes   4,000,000  rows read 4,002,000  inner rescans 1,999
    hash   output     4,057 rows  key comparisons or probes       2,000  rows read 4,000  inner rescans 0
    merge  output     4,057 rows  key comparisons or probes      39,964  rows read 4,000  inner rescans 0
  half of each side has key 7:
    nlj    output 1,003,008 rows  key comparisons or probes   4,000,000  rows read 4,002,000  inner rescans 1,999
    hash   output 1,003,008 rows  key comparisons or probes       2,000  rows read 4,000  inner rescans 0
    merge  output 1,003,008 rows  key comparisons or probes      31,383  rows read 4,000  inner rescans 0
pipelining: LIMIT 10 over a filter (1 row in 100 passes) read 943 of 1,000,000 rows; with a sort in between it read 1,000,000
```

## 8. How the built-in pieces work inside
> **In one line:** what the JDK and real databases do in the same places, as I know them.
>
> **Picture:** the real factories this one imitates.

- **`HashMap`** holds the hash join's table and the groups; it accepts a `null` key, which is how the NULL group works in `Agg`. It is not safe for concurrent writes (section 10).
- **`List.sort`** is a stable merge sort (TimSort), as the JDK documents; the sort operator sorts indexes with an explicit tie-break, so the mutant can change only the tie order.
- **`record Node`** gives an immutable plan description with equality for free; the operators are separate objects, so one plan can be executed many times.
- **PostgreSQL**, as I know it, uses this iterator model, chooses among nested-loop, hash and merge joins by estimated cost, and spills a hash join to disk in batches when the table doesn't fit `work_mem`.
- **Column stores and newer engines** (DuckDB, ClickHouse, Spark's code generation), as I know them, process batches of rows (vectors) per `next()` call, or compile the whole pipeline into one loop, to avoid a virtual call per row.
- **`ConcurrentHashMap`** locks or uses compare-and-set per bin, so threads inserting different keys rarely wait for each other.

## 9. Dry run of three tests
> **In one line:** trace the nested loop, the merge of duplicate runs and the empty aggregate, and each mutant's failure is plain.
>
> **Picture:** three work orders followed by hand.

**Test 4 (the nested loop rescans its inner side):**
1. Left and right are both `[1] [2] [3]`, joined on column 0. `open` opens both and takes the first left row, 1.
2. `next` pulls right rows 1 (match, returned), then 2 and 3 (no match), then gets "done".
3. It takes left row 2, then closes and reopens the right side (rescan 1), and finds 2; the same for 3 (rescan 2).
4. Result: 3 rows, 2 rescans, 9 key comparisons (3 × 3). Mutant `NoRewind` never reopens the right side, so left rows 2 and 3 see an exhausted inner side: 1 row.

**Test 5 (merge join with duplicate keys on both sides):**
1. Left `[7,1] [7,2] [8,3]` and right `[7,4] [8,5] [7,6]` on column 0. After sorting: left 7, 7, 8 and right 7, 7, 8 (the right side's 7s keep their order: `[7,4]`, `[7,6]`).
2. Both fronts are 7. The run on the left is 2 rows long, and so is the one on the right: emit 2 × 2 = 4 pairs, then move both past their runs.
3. Both fronts are 8: emit 1 pair. Result: 5 rows.
4. Mutant `MergeOnePair` emits `[7,1,7,4]`, advances both, emits `[7,2,7,6]`, then `[8,3,8,5]`: 3 rows, missing two of the four 7-pairs.

**Test 7 (a global aggregate over nothing):**
1. The filter `c0 > 99` passes no employee, so `Agg` sees no rows and its group map is empty.
2. With no `GROUP BY`, SQL still returns one row: count 0, and SUM, MIN and MAX of no values are NULL. Output `[null,0,null,null,null]`.
3. Mutant `EmptyNoRow` returns nothing, which is what `GROUP BY` over no rows correctly returns; the difference between "no groups" and "one empty group" is a classic interview question.

## 10. Concurrency: building a hash table with four threads (timed)
> **In one line:** four threads inserting into one `HashMap` lose keys or corrupt it; one lock serialises them; a concurrent map or partitioned maps are both correct and faster.
>
> **Picture:** four workers filing cards into one cabinet at once: they tear the drawers, or queue for one key, or each get a cabinet of their own.

`QERace` first times the three joins on 20,000 × 20,000 rows with the executor. Then it builds a table of 2,000,000 distinct keys, in shuffled order: with one thread; with 4 threads sharing a `Collections.synchronizedMap`; with 4 threads sharing a `ConcurrentHashMap`; and **partitioned**, where each of the 4 threads scans all the keys but inserts only those with `key & 3` equal to its number into its own `HashMap`, as a parallel hash join's build does, as I know it. Each is the best of 3. Last, once, 4 threads share a plain `HashMap`, with a 5 s limit for the build and another for checking the keys.

```java
import java.util.*; import java.util.concurrent.*;
public class QERace {                                                           // timed: building a hash join's table with 4 threads, five ways; and the three joins on 20,000 x 20,000 rows
    static final int N = 2_000_000, T = 4;
    static int[] keys;
    interface Build { Map<Integer, Integer>[] run() throws Exception; }
    static long found(Map<Integer, Integer>[] parts) { long f = 0; for (int k : keys) { Map<Integer, Integer> m = parts.length == 1 ? parts[0] : parts[k & (T - 1)]; try { if (m.get(k) != null) f++; } catch (RuntimeException e) { } } return f; }
    static String[] errors = new String[1]; static String note = "";
    static Map<Integer, Integer>[] threads(Map<Integer, Integer> shared, boolean partitioned) throws Exception {
        @SuppressWarnings("unchecked") Map<Integer, Integer>[] parts = new Map[partitioned ? T : 1];
        if (partitioned) for (int i = 0; i < T; i++) parts[i] = new HashMap<>(); else parts[0] = shared;
        Thread[] th = new Thread[T]; int[] errs = new int[1];
        for (int t = 0; t < T; t++) { final int id = t; th[t] = new Thread(() -> {
            try {
                if (partitioned) { Map<Integer, Integer> m = parts[id]; for (int k : keys) if ((k & (T - 1)) == id) m.put(k, k); }   // each thread owns a quarter of the keys
                else for (int i = id; i < N; i += T) shared.put(keys[i], keys[i]);                                                 // each thread inserts a quarter of the rows
            } catch (Throwable e) { synchronized (errs) { errs[0]++; errors[0] = e.getClass().getSimpleName(); } } });
            th[t].setDaemon(true); th[t].start(); }
        long deadline = System.nanoTime() + 5_000_000_000L; for (Thread x : th) x.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
        int alive = 0; for (Thread x : th) if (x.isAlive()) alive++;
        note = (alive > 0 ? "; " + alive + " thread(s) still running after 5 s" : "") + (errs[0] > 0 ? "; " + errs[0] + " thread(s) threw " + errors[0] : "");
        return parts;
    }
    public static void main(String[] a) throws Exception {
        keys = new int[N]; for (int i = 0; i < N; i++) keys[i] = i; Random r = new Random(5858); for (int i = N - 1; i > 0; i--) { int j = r.nextInt(i + 1); int x = keys[i]; keys[i] = keys[j]; keys[j] = x; }
        Random q = new Random(58); List<Integer[]> L = new ArrayList<>(), R = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) { L.add(new Integer[]{q.nextInt(10_000), i}); R.add(new Integer[]{q.nextInt(10_000), i}); }
        System.out.println("joining 20,000 x 20,000 rows on keys 0-9,999 with the executor (best of 3):");
        for (String k : new String[]{"nlj", "hash", "merge"}) {
            long best = Long.MAX_VALUE; int out = 0;
            for (int rep = 0; rep < 3; rep++) { QueryExecutor.Exec e = new QueryExecutor.Exec(); long t0 = System.nanoTime(); out = e.run(QueryExecutor.join(k, QueryExecutor.scan(L), QueryExecutor.scan(R), 0, 0)).size(); best = Math.min(best, System.nanoTime() - t0); }
            System.out.printf("  %-6s %8.1f ms  %,d rows%n", k, best / 1e6, out);
        }
        Map<String, Build> b = new LinkedHashMap<>();
        b.put("one thread, HashMap", () -> { Map<Integer, Integer> m = new HashMap<>(); for (int k : keys) m.put(k, k); @SuppressWarnings("unchecked") Map<Integer, Integer>[] p = new Map[]{m}; return p; });
        b.put("4 threads, synchronizedMap", () -> threads(Collections.synchronizedMap(new HashMap<>()), false));
        b.put("4 threads, ConcurrentHashMap", () -> threads(new ConcurrentHashMap<>(), false));
        b.put("4 threads, partitioned", () -> threads(null, true));
        System.out.printf("building a hash table of %,d distinct keys (best of 3 for time; keys found checked after the last); the unsafe shared HashMap is run once, at the end:%n", N);
        for (var e : b.entrySet()) { note = "";
            long best = Long.MAX_VALUE; Map<Integer, Integer>[] p = null;
            for (int rep = 0; rep < 3; rep++) { System.gc(); long t0 = System.nanoTime(); p = e.getValue().run(); best = Math.min(best, System.nanoTime() - t0); }
            System.out.printf("  %-30s %6.0f ms  keys found %,d (lost %,d)%s%n", e.getKey(), best / 1e6, found(p), N - found(p), note);
        }
        System.gc(); long t0 = System.nanoTime(); Map<Integer, Integer>[] p = threads(new HashMap<>(), false); long ms = (System.nanoTime() - t0) / 1_000_000;   // last, and once: it may corrupt the map
        long[] f = {-1}; Thread look = new Thread(() -> f[0] = found(p)); look.setDaemon(true); look.start(); look.join(5_000);   // a corrupted map can make lookups loop forever too
        if (f[0] < 0) System.out.printf("  %-30s %6d ms  checking the keys did not finish in 5 s: the map is corrupted%s%n", "4 threads, shared HashMap", ms, note);
        else System.out.printf("  %-30s %6d ms  keys found %,d (lost %,d)%s%n", "4 threads, shared HashMap", ms, f[0], N - f[0], note);
        System.exit(0);                                                         // spinning daemon threads may still be running
    }
}
```

Real output (JDK 21):

```text
joining 20,000 x 20,000 rows on keys 0-9,999 with the executor (best of 3):
  nlj       946.8 ms  39,353 rows
  hash        6.3 ms  39,353 rows
  merge      11.7 ms  39,353 rows
building a hash table of 2,000,000 distinct keys (best of 3 for time; keys found checked after the last); the unsafe shared HashMap is run once, at the end:
  one thread, HashMap               275 ms  keys found 2,000,000 (lost 0)
  4 threads, synchronizedMap        572 ms  keys found 2,000,000 (lost 0)
  4 threads, ConcurrentHashMap      134 ms  keys found 2,000,000 (lost 0)
  4 threads, partitioned            100 ms  keys found 2,000,000 (lost 0)
  4 threads, shared HashMap        5006 ms  checking the keys did not finish in 5 s: the map is corrupted; 3 thread(s) still running after 5 s
```

What 7 runs showed:
- **Joins:** nested loop 869.1–968.9 ms, hash 6.2–8.3 ms, merge 11.4–18.4 ms, all with the same 39,353 rows. The nested loop does 400 million comparisons; it is the right choice only when one side is tiny or an index makes the inner side a lookup (an index nested-loop join).
- **The shared `HashMap`:** in all 7 runs, 3 or 4 of the 4 threads were still running after 5 s, and checking the keys didn't finish within 5 s either: the table was corrupted. (In my first, flawed version of the program, one build did finish, and had lost 584,146 of the 2,000,000 keys.) Concurrent resizes and bin updates can lose entries or link a bin into a loop, so a later `put` or `get` spins forever, as I know `HashMap`'s internals; a run that happens to finish is still wrong.
- **One lock is correct and slow:** 527–701 ms, slower than one thread (228–445 ms), because the 4 threads take turns and pay for the lock hand-offs.
- **Concurrent or partitioned is correct and fast:** `ConcurrentHashMap` 97–192 ms; partitioned 96–134 ms. Partitioning needs no synchronisation during the build at all, because no two threads touch the same map; the probe side must then look up the partition from the key (`found` does this).

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up is one new operator or one change to how rows move.
>
> **Picture:** new stations on the line.

- **Outer joins:** a left join emits the left row with NULLs when nothing matches; in a hash join, track whether each probe row matched (or, for a right join, mark matched build rows).
- **Spilling:** when the build side doesn't fit memory, partition both sides by hash to disk and join partition by partition (a grace hash join); sort spills as sorted runs and merges them.
- **Index nested-loop join:** probe an index (Day 55's B+ tree) instead of rescanning the inner side.
- **Top-N:** `LIMIT n` over `ORDER BY` can keep a heap of n rows instead of sorting everything; it still reads all input (test 11) but uses O(n) memory.
- **Vectorised execution:** `next()` returns a batch of 1,024 rows in column arrays, cutting per-row call overhead.
- **Parallel query:** an exchange operator splits rows across worker threads by hash and merges them back; the partitioned build in section 10 is its simplest form.
- **Expressions:** replace `col cmp constant` with an expression tree evaluated per row, with three-valued logic for AND, OR and NOT.

## 12. Common mistakes
> **In one line:** the bugs the mutants planted, and a few more.
>
> **Picture:** the accidents on the factory's notice board.

- Joining NULL to NULL.
- Keeping one row per key in the hash table.
- Advancing both sides of a merge join after a match, losing duplicate pairs.
- Forgetting to restart the inner side of a nested loop.
- `COUNT(col)` counting NULLs; `SUM` of nothing returning 0 instead of NULL.
- Returning no row for a global aggregate over empty input.
- Assuming SQL keeps ties in order (it doesn't promise it; use a full `ORDER BY`).
- A limit that pulls one row too many, which matters when the child is expensive or has side effects.
- Operators that can't be reopened, which breaks nested loops above them.
- Building a shared hash table from several threads without a concurrent design.

## 13. Every-corner checklist
> **In one line:** what to check before saying "the executor is done".
>
> **Picture:** the inspector's sheet.

- Every operator supports open, next, close, and open again.
- Pipelining operators never buffer; blocking ones say so.
- Joins: duplicates on both sides, NULL keys, empty sides, a key on only one side.
- Aggregates: NULL values, a NULL group, empty input with and without `GROUP BY`.
- Sort: NULLs first or last decided and documented; stable or a full tie-break.
- Limit: n = 0, n larger than the input, and no extra pull.
- Every open is closed, also on errors.
- Memory: the build side's size is known or bounded; spilling planned.
- Threads: no shared mutable structure without a concurrent design.

## 14. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **What is the Volcano model?** Every operator has open, next, close; the root pulls rows one at a time through the tree.
2. **Nested loop, hash or merge join?** Hash for large unsorted inputs with an equality key (2,000 probes against 4,000,000 comparisons here); merge when inputs are already sorted or the output must be sorted; nested loop when one side is tiny or indexed, or for non-equality joins.
3. **Which operators block?** Sort, aggregate and a hash join's build side; that's why `LIMIT 10` over a sort read all 1,000,000 rows but over a filter only 943.
4. **What does `SELECT COUNT(*) FROM t WHERE false` return?** One row with 0; with a `GROUP BY` it returns no rows.
5. **Does NULL join with NULL?** No: `NULL = NULL` is unknown, so the row is dropped (test 3).
6. **What does `COUNT(col)` do with NULLs?** Skips them; `COUNT(*)` counts rows.
7. **How does a merge join handle duplicates?** It pairs the whole run of equal keys on one side with the whole run on the other.
8. **What happens with skewed keys?** Output and memory explode: 1,003,008 rows from 4,000 here. Some systems, as I know it, detect heavy hitters and handle them separately.
9. **How do you parallelise a hash join's build?** Partition by key hash so each thread owns a partition (no locks), or use a concurrent map; never a plain shared `HashMap`.
10. **Why must operators be reopenable?** A nested loop reopens its inner side for every outer row.

## 15. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the factory floor on a bad day.

1. **"A report's totals dropped after we rewrote the join."** A merge or hash join keeping one row per key, or advancing past duplicates; compare row counts with a nested loop on a sample.
2. **"`SELECT ... LIMIT 1` takes 40 seconds."** Something blocking under the limit (a sort without an index, a hash aggregate); check the plan for a blocking operator.
3. **"A dashboard shows 0 instead of 'no data'."** `SUM` over no rows should be NULL; code that maps it to 0 hides the difference.
4. **"The parallel import sometimes hangs at 100% CPU."** A shared `HashMap` written by several threads; take a thread dump and look for threads stuck in `HashMap.putVal`.
5. **"A join ran out of memory on Black Friday."** The build side grew or a key became hot; build on the smaller side, spill to disk, and treat heavy keys separately.
6. **"Results come back in a different order after an upgrade."** The query never had a full `ORDER BY`; ties have no defined order in SQL.

## 16. Quick revision
> **In one line:** the practice set has six change requests with model answers and six coding problems on joins, aggregates and pipelines; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-58-practice-problems.md](day-58-practice-problems.md).

- open, next, close; the root pulls.
- Pipelining: scan, filter, project, limit, probe. Blocking: sort, aggregate, build.
- Hash join for big equality joins; merge for sorted inputs; nested loop for tiny or indexed inner sides.
- Duplicates pair whole runs; NULL keys never join.
- COUNT(col) skips NULLs; SUM of nothing is NULL; a global aggregate always returns one row.
- Parallel builds: partition by key or use a concurrent map.
