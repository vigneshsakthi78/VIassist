# Day 27: Design a Spreadsheet Engine (cells with numbers and formulas, a recursive-descent parser with precedence and left-to-right order, an expression tree as Composite + Interpreter, a dependency graph kept in both directions, recalculating only the affected cells in topological order with Kahn's algorithm, cycle detection as #CYCLE!, error values that flow down, undo/redo as commands, checked against a re-evaluate-everything model on 3,000 random edit sequences)

**Goal:** design the core of a spreadsheet the way LLD rounds expect: a cell holds a number or a formula like `=A1*2+SUM(B1:B3)`; changing a cell updates **everything that depends on it, and nothing else**, each cell **after** its inputs; `*` and `/` bind tighter than `+` and `-`, and `10-4-3` is `3`; **cycles** don't hang or crash, they show `#CYCLE!`; `=1/0` shows `#DIV/0!` and errors **flow down** to dependents; a bad formula is **refused** without changing anything; and **undo/redo** work and recalculate. Proved with 14 tests (including 3,000 random edit sequences compared with a slow model that has its own evaluator) and 8 mutants.

**Run:** `java SpreadsheetLld.java` on JDK 21 (about 1 second). **Practice set:** [Day 27 practice problems](day-27-practice-problems.md). Related: [Day 3 design patterns](day-03-design-patterns-for-lld.md) (Composite, Interpreter, Command, Observer), [Day 24 text editor](day-24-text-editor-undo-redo.md) (undo/redo), [Day 26 job scheduler](day-26-job-scheduler.md) (dependencies as a DAG, Kahn's algorithm).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output: 14/14 tests passed, all 8 mutants killed). The `RecalcScale` program in §8 was also run. Real spreadsheets (Excel, Google Sheets, LibreOffice) have many more functions, types and rules; the rules here (integers only, `#CYCLE!` winning over other errors, refusing bad formulas instead of storing them) are **choices for this design**: in an interview, state the rules you chose.

---

## 1. Words you need today
> **In one line:** the spreadsheet vocabulary this design uses.
>
> **Picture:** a school notice board of numbered boxes, where some boxes say "add up boxes 1 to 3" instead of a number.

| Word | Meaning |
|---|---|
| cell / reference | one box, named by column letter and row number (`B3`); here `A1`–`Z99` |
| raw text | what the user typed: `42`, `=A1*2`, or empty |
| formula | text starting with `=`, an expression over numbers, references, `+ - * /`, brackets, `SUM(range)`, `MAX(range)` |
| value | what the cell shows: a number or an error (`#DIV/0!`, `#CYCLE!`) |
| range | a rectangle `A1:B3`, both corners included, in any corner order |
| precedence | `*` and `/` before `+` and `-` |
| left-associative | `10-4-3` = `(10-4)-3` = 3, not `10-(4-3)` = 9 |
| expression tree (AST) | the parsed formula as nodes: numbers, references, operations |
| precedents ("reads") | the cells a formula uses |
| dependents ("read by") | the cells whose formulas use this cell |
| affected set | the changed cell plus all its dependents, directly or through others |
| topological order | an order where every cell comes after the cells it reads |
| cycle | cells that depend on themselves through a loop (`A1 = B1 + 1`, `B1 = A1`) |
| recursive descent | a parser with one method per grammar rule, calling each other |

## 2. Requirements
> **In one line:** agree on the rules before the classes.
>
> **Picture:** the rules pinned at the top of the notice board.

Functional:
- `set(ref, text)`: a number, a formula (`=`...) or empty (clears the cell). `get(ref)` returns the value as text; empty cells are 0.
- Formulas: integers, references, `+ - * /` with usual precedence and left-to-right order, unary minus, brackets, `SUM(a:b)`, `MAX(a:b)`. Integer division truncates toward zero.
- After a change, every affected cell shows the right value; unaffected cells are not recomputed.
- Errors: division by zero → `#DIV/0!`; cells on a cycle, or reading one, → `#CYCLE!` (it wins over other errors); any other error flows to dependents (the left one first).
- An invalid formula or a reference outside `A1`–`Z99` is refused with a message, and the sheet is unchanged.
- Undo and redo of `set`, with recalculation.

Non-functional:
- A change costs time proportional to the **affected** cells, not the whole sheet.
- Deep chains (tens of thousands of cells) must not overflow the stack.
- Deterministic: same edits, same values.

Out of scope (say so): text and decimal values, formatting, many sheets, saving to a file, many users at once (in §11), functions beyond SUM/MAX.

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the board, the boxes, the instruction cards and the person who reads them.

| Class | Responsibility |
|---|---|
| `Sheet` | owns the cells and the graph; `set`, `get`, `undo`, `redo`; finds the affected set and recalculates in order |
| `Cell` | raw text, parsed `Expr`, current `Value`, `reads` and `readBy` sets |
| `Parser` | text → `Expr` by recursive descent (`expr` → `term` → `factor`); refuses bad input |
| `Expr` (sealed: `Num`, `Ref`, `Neg`, `Bin`, `Fn`) | the formula tree (Composite) |
| `Evaluator` | walks a tree with an environment that gives cell values (Interpreter); division and ranges |
| `Value` (record) | a number or an error |
| undo / redo stacks of `(ref, oldText)` | the Command pattern, stored as the inverse edit |

## 4. Class diagram
> **In one line:** one sheet, many cells, each cell a tree and two sets of edges.
>
> **Picture:** boxes on a board joined by strings: "this box reads that box".

```text
Sheet 1 ──── * Cell (by ref "A1".."Z99")          Sheet ──► Parser (expr → term → factor)  Sheet ──► Evaluator
                 │ text, value: Value(num | err)    undo, redo: Deque<[ref, oldText]>      evaluations (a counter)
                 │ expr: Expr ── sealed ── Num(v) | Ref(ref) | Neg(e) | Bin(op, l, r) | Fn(SUM|MAX, from, to)
                 │ reads: Set<ref>   readBy: Set<ref>   (the same edge stored at both ends)
Value(num, err)  DIV0 = "#DIV/0!"  CYCLE = "#CYCLE!"   combine(a, b): CYCLE wins, then the left error
```

## 5. APIs
> **In one line:** four methods carry the whole flow.
>
> **Picture:** the board's four buttons.

```text
void    set(ref, text)   -> parse (or refuse), replace the cell's edges, recalculate the affected cells; push undo
String  get(ref)         -> "42", "#DIV/0!", "#CYCLE!" ("0" for an empty cell)
boolean undo() / redo()  -> re-apply the stored old text (with recalculation); false if nothing to do
```

## 6. The key design decisions
> **In one line:** seven choices carry the whole design.
>
> **Picture:** seven rules on the board's back.

1. **Parse once, evaluate many times.** `set` turns text into a tree; recalculation walks trees, never re-reads text. The tree also gives the precedents.
2. **One method per precedence level.** `expr` handles `+ -` in a **loop** (left to right), `term` handles `* /`, `factor` handles numbers, references, brackets and unary minus. A loop, not recursion on the right, is what makes `10-4-3` equal 3 (mutant `RightAssoc`); separate levels give precedence (mutant `FlatPrecedence`).
3. **Edges in both directions.** `reads` answers "what do I use?", `readBy` answers "who uses me?". Changing a formula **removes the old edges first** (mutant `StaleEdges`).
4. **Recalculate the affected set in topological order.** BFS over `readBy` collects everyone downstream (mutant `OnlyDirect` stops at direct readers); Kahn's algorithm inside that set evaluates each cell after its inputs, with no recursion, so a 200,000-cell chain is fine (§8).
5. **Cycles fall out of Kahn's algorithm.** Cells that never become ready are on a cycle or below one: they get `#CYCLE!` (mutant `CycleKeepsOld` leaves stale numbers). No separate cycle search is needed.
6. **Errors are values.** `#DIV/0!` is a `Value` like a number, so it flows through `+` or `SUM` naturally; `combine` gives `#CYCLE!` priority so results don't depend on evaluation order.
7. **Undo stores the inverse edit.** `(ref, oldText)` re-applied through the same `apply`, so undo recalculates and rebuilds edges like any edit (mutant `UndoNoRecalc` only restores text).

## 7. The full program
> **In one line:** the whole design, a demo, 14 tests and 8 mutants in one file.
>
> **Picture:** the working notice board.

```java
import java.util.*;                                                      // HashMap, ArrayDeque, Random ...
import java.util.function.*;                                             // Supplier

public class SpreadsheetLld {
    // ---------- values: a number or an error ----------
    record Value(long num, String err) {
        static Value of(long n) { return new Value(n, null); }
        static final Value DIV0 = new Value(0, "#DIV/0!"), CYCLE = new Value(0, "#CYCLE!");
        boolean isErr() { return err != null; }
        public String toString() { return isErr() ? err : String.valueOf(num); }
    }
    static Value combine(Value a, Value b) {                             // error rule: #CYCLE! wins, else the left error, else the right one
        if (a == Value.CYCLE || b == Value.CYCLE) return Value.CYCLE;
        return a.isErr() ? a : b.isErr() ? b : null;
    }
    interface Env { Value get(String ref); }

    // ---------- the formula tree (Composite + Interpreter) ----------
    sealed interface Expr permits Num, Ref, Neg, Bin, Fn {}
    record Num(long v) implements Expr {}
    record Ref(String ref) implements Expr {}
    record Neg(Expr e) implements Expr {}
    record Bin(char op, Expr l, Expr r) implements Expr {}
    record Fn(String name, String from, String to) implements Expr {}    // SUM(A1:B3), MAX(A1:B3)

    static class Evaluator {
        Value eval(Expr e, Env env) {
            return switch (e) {
                case Num n -> Value.of(n.v());
                case Ref r -> env.get(r.ref());
                case Neg n -> { Value v = eval(n.e(), env); yield v.isErr() ? v : Value.of(-v.num()); }
                case Bin b -> { Value l = eval(b.l(), env), r = eval(b.r(), env), bad = combine(l, r);
                    if (bad != null) yield bad;
                    yield switch (b.op()) { case '+' -> Value.of(l.num() + r.num()); case '-' -> Value.of(l.num() - r.num()); case '*' -> Value.of(l.num() * r.num());
                        default -> divide(l.num(), r.num()); }; }
                case Fn f -> { Value acc = null;
                    for (String ref : cells(f.from(), f.to())) { Value v = env.get(ref);
                        if (acc == null) { acc = v; continue; }
                        Value bad = combine(acc, v); if (bad != null) { acc = bad; continue; }
                        acc = Value.of(f.name().equals("SUM") ? acc.num() + v.num() : Math.max(acc.num(), v.num())); }
                    yield acc; }
            };
        }
        Value divide(long a, long b) { return b == 0 ? Value.DIV0 : Value.of(a / b); }
        List<String> cells(String from, String to) {                     // row by row, then column by column
            int c0 = Math.min(from.charAt(0), to.charAt(0)), c1 = Math.max(from.charAt(0), to.charAt(0));
            int r0 = Math.min(row(from), row(to)), r1 = Math.max(row(from), row(to)); List<String> out = new ArrayList<>();
            for (int r = r0; r <= lastRow(r1); r++) for (int c = c0; c <= c1; c++) out.add("" + (char) c + r);
            return out;
        }
        int lastRow(int r1) { return r1; }
    }
    static int row(String ref) { return Integer.parseInt(ref.substring(1)); }
    static void refs(Expr e, Evaluator ev, Set<String> out) {            // every cell a formula reads
        switch (e) {
            case Num n -> { } case Ref r -> out.add(r.ref()); case Neg n -> refs(n.e(), ev, out);
            case Bin b -> { refs(b.l(), ev, out); refs(b.r(), ev, out); } case Fn f -> out.addAll(ev.cells(f.from(), f.to()));
        }
    }

    // ---------- the parser: recursive descent, one method per precedence level ----------
    static class Parser {
        String s; int i;
        Expr parse(String text) {
            s = text.replace(" ", ""); i = 0; Expr e = expr();
            if (i != s.length()) throw new IllegalArgumentException("unexpected '" + s.charAt(i) + "' at " + i);
            return e;
        }
        Expr expr() { Expr e = term(); while (i < s.length() && (peek() == '+' || peek() == '-')) { char op = s.charAt(i++); e = new Bin(op, e, term()); } return e; } // left to right
        Expr term() { Expr e = factor(); while (i < s.length() && (peek() == '*' || peek() == '/')) { char op = s.charAt(i++); e = new Bin(op, e, factor()); } return e; }
        Expr factor() {
            if (i >= s.length()) throw new IllegalArgumentException("unexpected end");
            char c = peek();
            if (c == '-') { i++; return new Neg(factor()); }
            if (c == '(') { i++; Expr e = expr(); expect(')'); return e; }
            if (Character.isDigit(c)) { int j = i; while (i < s.length() && Character.isDigit(peek())) i++; return new Num(Long.parseLong(s.substring(j, i))); }
            if (s.startsWith("SUM(", i) || s.startsWith("MAX(", i)) { String name = s.substring(i, i + 3); i += 4; String a = ref(); expect(':'); String b = ref(); expect(')'); return new Fn(name, a, b); }
            return new Ref(ref());
        }
        String ref() {
            int j = i; if (i < s.length() && peek() >= 'A' && peek() <= 'Z') i++; else throw new IllegalArgumentException("bad reference at " + j);
            int d = i; while (i < s.length() && Character.isDigit(peek())) i++;
            if (i == d || i - d > 2 || s.charAt(d) == '0') throw new IllegalArgumentException("bad reference at " + j); // A1..Z99
            return s.substring(j, i);
        }
        char peek() { return s.charAt(i); }
        void expect(char c) { if (i >= s.length() || s.charAt(i) != c) throw new IllegalArgumentException("expected '" + c + "' at " + i); i++; }
    }

    // ---------- the sheet: cells, the dependency graph, recalculation, undo ----------
    static final class Cell { String text = ""; Expr expr; Value value = Value.of(0); final Set<String> reads = new HashSet<>(), readBy = new HashSet<>(); }
    static class Sheet {
        final Map<String, Cell> cells = new HashMap<>(); final Evaluator ev = evaluator(); final Parser parser = parser();
        final ArrayDeque<String[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>(); long evaluations = 0;
        Evaluator evaluator() { return new Evaluator(); }
        Parser parser() { return new Parser(); }
        Cell cell(String ref) { return cells.computeIfAbsent(ref, k -> new Cell()); }
        String get(String ref) { Cell c = cells.get(ref); return c == null ? "0" : c.value.toString(); }
        String text(String ref) { Cell c = cells.get(ref); return c == null ? "" : c.text; }

        void set(String ref, String text) { String old = text(ref); apply(ref, text); undo.push(new String[]{ref, old}); redo.clear(); }
        boolean undo() { if (undo.isEmpty()) return false; String[] u = undo.pop(); redo.push(new String[]{u[0], text(u[0])}); apply(u[0], u[1]); return true; }
        boolean redo() { if (redo.isEmpty()) return false; String[] r = redo.pop(); undo.push(new String[]{r[0], text(r[0])}); apply(r[0], r[1]); return true; }

        void apply(String ref, String text) {
            Expr e;                                                      // parse first: a bad formula changes nothing
            if (text.isEmpty()) e = new Num(0);
            else if (text.startsWith("=")) e = parser.parse(text.substring(1));
            else { try { e = new Num(Long.parseLong(text.trim())); if (((Num) e).v() < 0) e = new Neg(new Num(-((Num) e).v())); } catch (NumberFormatException x) { throw new IllegalArgumentException("not a number or formula: " + text); } }
            Cell c = cell(ref); unlink(ref, c);
            c.text = text; c.expr = e; Set<String> rs = new HashSet<>(); refs(e, ev, rs);
            for (String r : rs) { c.reads.add(r); cell(r).readBy.add(ref); }
            recalc(ref);
        }
        void unlink(String ref, Cell c) { for (String r : c.reads) cell(r).readBy.remove(ref); c.reads.clear(); } // drop the old edges

        Set<String> affected(String start) {                             // the cell and everything that reads it, directly or not
            Set<String> seen = new LinkedHashSet<>(); ArrayDeque<String> q = new ArrayDeque<>(List.of(start)); seen.add(start);
            while (!q.isEmpty()) for (String d : cell(q.poll()).readBy) if (seen.add(d)) q.add(d);
            return seen;
        }
        void recalc(String start) {                                      // Kahn's algorithm inside the affected set
            Set<String> aff = affected(start); Map<String, Integer> indeg = new HashMap<>();
            for (String a : aff) { int n = 0; for (String r : cell(a).reads) if (aff.contains(r)) n++; indeg.put(a, n); }
            ArrayDeque<String> ready = new ArrayDeque<>(); for (String a : aff) if (indeg.get(a) == 0) ready.add(a);
            Set<String> done = new HashSet<>();
            while (!ready.isEmpty()) {
                String a = ready.poll(); Cell c = cell(a); done.add(a); evaluations++;
                c.value = c.expr == null ? Value.of(0) : ev.eval(c.expr, ref -> cells.containsKey(ref) ? cells.get(ref).value : Value.of(0));
                for (String d : c.readBy) if (aff.contains(d) && indeg.merge(d, -1, Integer::sum) == 0) ready.add(d);
            }
            for (String a : aff) if (!done.contains(a)) markCycle(cell(a)); // never became ready: on a cycle or downstream of one
        }
        void markCycle(Cell c) { c.value = Value.CYCLE; }
    }

    // ---------- mutants: each breaks one rule ----------
    static class OnlyDirect extends Sheet { Set<String> affected(String s) { Set<String> a = new LinkedHashSet<>(List.of(s)); a.addAll(cell(s).readBy); return a; } }
    static class StaleEdges extends Sheet { void unlink(String ref, Cell c) { c.reads.clear(); } }
    static class CycleKeepsOld extends Sheet { void markCycle(Cell c) { } }
    static class RightAssoc extends Sheet { Parser parser() { return new Parser() {
        Expr expr() { Expr e = term(); if (i < s.length() && (peek() == '+' || peek() == '-')) { char op = s.charAt(i++); return new Bin(op, e, expr()); } return e; } }; } }
    static class FlatPrecedence extends Sheet { Parser parser() { return new Parser() {
        Expr expr() { Expr e = factor(); while (i < s.length() && "+-*/".indexOf(peek()) >= 0) { char op = s.charAt(i++); e = new Bin(op, e, factor()); } return e; } }; } }
    static class RangeExclusive extends Sheet { Evaluator evaluator() { return new Evaluator() { int lastRow(int r1) { return r1 - 1; } }; } }
    static class DivZeroIsZero extends Sheet { Evaluator evaluator() { return new Evaluator() { Value divide(long a, long b) { return Value.of(b == 0 ? 0 : a / b); } }; } }
    static class UndoNoRecalc extends Sheet {
        boolean undo() { if (undo.isEmpty()) return false; String[] u = undo.pop(); redo.push(new String[]{u[0], text(u[0])}); cell(u[0]).text = u[1]; return true; } }

    // ---------- a slow, obviously-right model: re-evaluate every cell from its text, recursively ----------
    static final class Model {
        final Map<String, String> text = new HashMap<>(); Map<String, Value> memo; Set<String> stack;
        Value value(String ref) {
            if (memo.containsKey(ref)) return memo.get(ref);
            if (stack.contains(ref)) return Value.CYCLE;                // back on the current path: a cycle
            stack.add(ref); String t = text.getOrDefault(ref, "");
            Value v = t.isEmpty() ? Value.of(0) : t.startsWith("=") ? new Calc(t.substring(1).replace(" ", "")).sum() : Value.of(Long.parseLong(t.trim()));
            stack.remove(ref); memo.put(ref, v); return v;
        }
        Map<String, String> all(Collection<String> refs) { memo = new HashMap<>(); stack = new HashSet<>(); Map<String, String> m = new TreeMap<>(); for (String r : refs) m.put(r, value(r).toString()); return m; }
        final class Calc {                                               // evaluates while reading the characters
            final String s; int i; Calc(String s) { this.s = s; }
            Value sum() { Value v = prod(); while (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) { char op = s.charAt(i++); v = op(op, v, prod()); } return v; }
            Value prod() { Value v = atom(); while (i < s.length() && (s.charAt(i) == '*' || s.charAt(i) == '/')) { char op = s.charAt(i++); v = op(op, v, atom()); } return v; }
            Value op(char op, Value a, Value b) {
                Value bad = combine(a, b); if (bad != null) return bad;
                if (op == '/' && b.num() == 0) return Value.DIV0;
                return Value.of(op == '+' ? a.num() + b.num() : op == '-' ? a.num() - b.num() : op == '*' ? a.num() * b.num() : a.num() / b.num());
            }
            Value atom() {
                char c = s.charAt(i);
                if (c == '-') { i++; Value v = atom(); return v.isErr() ? v : Value.of(-v.num()); }
                if (c == '(') { i++; Value v = sum(); i++; return v; }
                if (Character.isDigit(c)) { int j = i; while (i < s.length() && Character.isDigit(s.charAt(i))) i++; return Value.of(Long.parseLong(s.substring(j, i))); }
                if (s.startsWith("SUM(", i) || s.startsWith("MAX(", i)) {
                    boolean sum = s.charAt(i) == 'S'; int close = s.indexOf(')', i); String[] ab = s.substring(i + 4, close).split(":"); i = close + 1;
                    Value acc = null;
                    for (int r = Math.min(row(ab[0]), row(ab[1])); r <= Math.max(row(ab[0]), row(ab[1])); r++)
                        for (char col = (char) Math.min(ab[0].charAt(0), ab[1].charAt(0)); col <= Math.max(ab[0].charAt(0), ab[1].charAt(0)); col++) {
                            Value v = value("" + col + r);
                            if (acc == null) acc = v; else { Value bad = combine(acc, v); acc = bad != null ? bad : Value.of(sum ? acc.num() + v.num() : Math.max(acc.num(), v.num())); }
                        }
                    return acc;
                }
                int j = i++; while (i < s.length() && Character.isDigit(s.charAt(i))) i++; return value(s.substring(j, i));
            }
        }
    }
    static final String[] GRID = {"A1", "A2", "A3", "B1", "B2", "B3", "C1", "C2", "C3"};
    static String randomFormula(Random r, int depth) {
        int k = r.nextInt(depth <= 0 ? 3 : 8);
        return switch (k) {
            case 0 -> String.valueOf(r.nextInt(10));
            case 1, 2 -> GRID[r.nextInt(GRID.length)];
            case 3 -> "SUM(" + GRID[r.nextInt(GRID.length)] + ":" + GRID[r.nextInt(GRID.length)] + ")";
            case 4 -> "MAX(" + GRID[r.nextInt(GRID.length)] + ":" + GRID[r.nextInt(GRID.length)] + ")";
            case 5 -> "(" + randomFormula(r, depth - 1) + ")";
            case 6 -> "-" + randomFormula(r, depth - 1);
            default -> randomFormula(r, depth - 1) + "+-*/".charAt(r.nextInt(4)) + randomFormula(r, depth - 1) + (r.nextBoolean() ? "" : "+-*/".charAt(r.nextInt(4)) + randomFormula(r, depth - 1));
        };
    }
    static boolean randomRun(Supplier<Sheet> mk, long seed) {
        Random r = new Random(seed); Sheet s = mk.get(); Model m = new Model(); ArrayDeque<String[]> mu = new ArrayDeque<>(), mr = new ArrayDeque<>();
        for (int step = 0; step < 12; step++) {
            int what = r.nextInt(10);
            if (what < 7) {
                String ref = GRID[r.nextInt(GRID.length)], t = r.nextInt(4) == 0 ? String.valueOf(r.nextInt(21) - 10) : r.nextInt(10) == 0 ? "" : "=" + randomFormula(r, 2);
                mu.push(new String[]{ref, m.text.getOrDefault(ref, "")}); mr.clear(); m.text.put(ref, t); s.set(ref, t);
            } else if (what < 9) { if (!mu.isEmpty()) { String[] u = mu.pop(); mr.push(new String[]{u[0], m.text.getOrDefault(u[0], "")}); m.text.put(u[0], u[1]); } s.undo(); }
            else { if (!mr.isEmpty()) { String[] u = mr.pop(); mu.push(new String[]{u[0], m.text.getOrDefault(u[0], "")}); m.text.put(u[0], u[1]); } s.redo(); }
            Map<String, String> want = m.all(List.of(GRID));
            for (String g : GRID) if (!s.get(g).equals(want.get(g))) return false;
        }
        return true;
    }

    // ---------- tests ----------
    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static boolean suite(Supplier<Sheet> mk, boolean verbose) {
        int p0 = passed, f0 = failed; quiet = !verbose;
        { Sheet s = mk.get(); s.set("A1", "=2+3*4"); s.set("A2", "=(2+3)*4"); s.set("A3", "=10-4-3"); s.set("B1", "=-2*-3"); s.set("B2", "=7/2"); s.set("B3", "=-7/2"); // 1: precedence, associativity
          check("2+3*4=14, (2+3)*4=20, 10-4-3=3, -2*-3=6, 7/2=3, -7/2=-3", s.get("A1").equals("14") && s.get("A2").equals("20") && s.get("A3").equals("3") && s.get("B1").equals("6") && s.get("B2").equals("3") && s.get("B3").equals("-3")); }
        { Sheet s = mk.get(); s.set("A1", "5"); s.set("B1", "=A1*2"); s.set("C1", "=B1+1"); s.set("A1", "7");  // 2: a change flows down the chain
          check("chain recalculates", s.get("B1").equals("14") && s.get("C1").equals("15")); }
        { Sheet s = mk.get(); s.set("A1", "1"); s.set("A2", "2"); s.set("B1", "3"); s.set("B2", "4"); s.set("C1", "=SUM(A1:B2)"); s.set("C2", "=MAX(B2:A1)"); // 3: ranges, both corners included
          check("SUM(A1:B2)=10, MAX reversed range=4", s.get("C1").equals("10") && s.get("C2").equals("4")); }
        { Sheet s = mk.get(); s.set("A1", "=1/0"); s.set("A2", "=A1+5"); s.set("A3", "=A2*0");             // 4: errors propagate
          check("#DIV/0! flows down", s.get("A1").equals("#DIV/0!") && s.get("A3").equals("#DIV/0!")); }
        { Sheet s = mk.get(); s.set("A1", "=B1+1"); s.set("B1", "=C1+1"); s.set("C1", "=A1+1"); s.set("D1", "=C1*2"); // 5: a cycle, and a cell below it
          check("cycle cells and dependents show #CYCLE!", s.get("A1").equals("#CYCLE!") && s.get("B1").equals("#CYCLE!") && s.get("C1").equals("#CYCLE!") && s.get("D1").equals("#CYCLE!")); }
        { Sheet s = mk.get(); s.set("A1", "=B1+1"); s.set("B1", "=A1"); s.set("B1", "10");                  // 6: breaking the cycle heals it
          check("breaking a cycle", s.get("A1").equals("11") && s.get("B1").equals("10")); }
        { Sheet s = mk.get(); s.set("A1", "1"); s.set("B1", "=A1"); s.set("B1", "=5"); s.set("A1", "100");  // 7: old edges are removed
          check("changed formula drops old dependency", s.get("B1").equals("5") && !s.cell("A1").readBy.contains("B1")); }
        { Sheet s = mk.get(); s.set("A1", "1"); boolean refused = false; try { s.set("A1", "=2+*3"); } catch (IllegalArgumentException e) { refused = true; } // 8: bad input changes nothing
          boolean refused2 = false; try { s.set("A2", "=A100"); } catch (IllegalArgumentException e) { refused2 = true; }
          check("bad formulas refused, old value kept", refused && refused2 && s.get("A1").equals("1") && s.text("A1").equals("1")); }
        { Sheet s = mk.get(); s.set("A1", "1"); s.set("B1", "=A1+1"); s.set("A1", "5"); s.undo();          // 9: undo and redo recalculate
          boolean afterUndo = s.get("B1").equals("2"); s.redo();
          check("undo/redo", afterUndo && s.get("B1").equals("6") && s.undo() && s.undo() && s.get("B1").equals("0") && s.text("B1").isEmpty()); }
        { Sheet s = mk.get(); s.set("A1", "=Z99+1"); s.set("Z99", "41");                                     // 10: a reference to a cell set later
          check("forward reference", s.get("A1").equals("42")); }
        { Sheet s = mk.get(); s.set("A1", "1"); for (int i = 2; i <= 99; i++) s.set("A" + i, "=A" + (i - 1) + "+1"); // 11: only affected cells are evaluated
          long before = s.evaluations; s.set("A99", "=A98*2"); long tail = s.evaluations - before; before = s.evaluations; s.set("A1", "2"); long head = s.evaluations - before;
          check("recalc touches only what depends on the change", s.get("A99").equals("198") && tail == 1 && head == 99); }
        { Sheet s = mk.get(); s.set("A1", "=1/0"); s.set("B1", "=A1+B1"); check("cycle wins over other errors", s.get("B1").equals("#CYCLE!")); } // 12
        boolean allRandom = true;                                       // 13: 3,000 random edit sequences against the model
        for (long seed = 0; seed < 3_000 && allRandom; seed++) allRandom = randomRun(mk, seed);
        check("3,000 random edit sequences match the model", allRandom);
        { Sheet s = mk.get(); s.set("A1", "=B1"); s.set("B1", "=A1"); s.undo(); check("undo removes the cycle", s.get("A1").equals("0") && s.get("B1").equals("0")); } // 14
        quiet = false;
        return failed - f0 == 0 && passed - p0 == 14;
    }

    public static void main(String[] args) {
        Sheet s = new Sheet();
        System.out.println("demo: a small budget sheet");
        String[][] script = {{"A1", "1200"}, {"A2", "800"}, {"A3", "=SUM(A1:A2)"}, {"B1", "=A3*18/100"}, {"B2", "=A3+B1"}, {"A2", "950"}, {"C1", "=B2/(A1-1200)"}, {"A1", "=B2"}, {"A1", "1500"}};
        for (String[] st : script) { s.set(st[0], st[1]); System.out.printf("  set %-3s %-14s -> A1=%s A2=%s A3=%s B1=%s B2=%s C1=%s   (cells evaluated so far: %d)%n", st[0], st[1], s.get("A1"), s.get("A2"), s.get("A3"), s.get("B1"), s.get("B2"), s.get("C1"), s.evaluations); }
        s.undo(); System.out.println("  undo           -> A1=" + s.get("A1") + " B2=" + s.get("B2") + " C1=" + s.get("C1"));
        try { s.set("D1", "=SUM(A1:)"); } catch (IllegalArgumentException e) { System.out.println("  set D1 =SUM(A1:) refused: " + e.getMessage()); }
        System.out.println("tests on the real design:");
        boolean ok = suite(Sheet::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Supplier<Sheet>> muts = new LinkedHashMap<>();
        muts.put("OnlyDirect", OnlyDirect::new); muts.put("StaleEdges", StaleEdges::new); muts.put("CycleKeepsOld", CycleKeepsOld::new); muts.put("RightAssoc", RightAssoc::new);
        muts.put("FlatPrecedence", FlatPrecedence::new); muts.put("RangeExclusive", RangeExclusive::new); muts.put("DivZeroIsZero", DivZeroIsZero::new); muts.put("UndoNoRecalc", UndoNoRecalc::new);
        int killed = 0;
        for (var m : muts.entrySet()) { int p = passed, fl = failed; boolean survived; try { survived = suite(m.getValue(), false); } catch (RuntimeException | StackOverflowError e) { survived = false; } int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++; System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)")); }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo: a small budget sheet
  set A1  1200           -> A1=1200 A2=0 A3=0 B1=0 B2=0 C1=0   (cells evaluated so far: 1)
  set A2  800            -> A1=1200 A2=800 A3=0 B1=0 B2=0 C1=0   (cells evaluated so far: 2)
  set A3  =SUM(A1:A2)    -> A1=1200 A2=800 A3=2000 B1=0 B2=0 C1=0   (cells evaluated so far: 3)
  set B1  =A3*18/100     -> A1=1200 A2=800 A3=2000 B1=360 B2=0 C1=0   (cells evaluated so far: 4)
  set B2  =A3+B1         -> A1=1200 A2=800 A3=2000 B1=360 B2=2360 C1=0   (cells evaluated so far: 5)
  set A2  950            -> A1=1200 A2=950 A3=2150 B1=387 B2=2537 C1=0   (cells evaluated so far: 9)
  set C1  =B2/(A1-1200)  -> A1=1200 A2=950 A3=2150 B1=387 B2=2537 C1=#DIV/0!   (cells evaluated so far: 10)
  set A1  =B2            -> A1=#CYCLE! A2=950 A3=#CYCLE! B1=#CYCLE! B2=#CYCLE! C1=#CYCLE!   (cells evaluated so far: 10)
  set A1  1500           -> A1=1500 A2=950 A3=2450 B1=441 B2=2891 C1=9   (cells evaluated so far: 15)
  undo           -> A1=#CYCLE! B2=#CYCLE! C1=#CYCLE!
  set D1 =SUM(A1:) refused: bad reference at 7
tests on the real design:
  14 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  OnlyDirect: killed (4 failing tests)
  StaleEdges: killed (2 failing tests)
  CycleKeepsOld: killed (3 failing tests)
  RightAssoc: killed (2 failing tests)
  FlatPrecedence: killed (2 failing tests)
  RangeExclusive: killed (1 failing tests)
  DivZeroIsZero: killed (2 failing tests)
  UndoNoRecalc: killed (3 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the board.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `sealed interface Expr permits ...` + `switch (e) { case Num n -> ... }` | pattern matching over a closed set of record types; the compiler checks every case is handled | `if (e instanceof Num) { Num n = (Num) e; ... } else if ...` (or a `visit` method per class) | O(1) per node |
| `record Bin(char op, Expr l, Expr r)` | a final class with fields, a constructor, accessors, `equals`/`hashCode`/`toString` | the same class written by hand | - |
| `ArrayDeque` as a queue / a stack | a circular array; `push`/`pop` at the head, `add`/`poll` at both ends | `LinkedList` (slower, more memory) | O(1) amortised |
| `LinkedHashSet` | a `HashSet` plus a linked list in insertion order | a `HashSet` and an `ArrayList` together | O(1) per add |
| `Map.merge(d, -1, Integer::sum)` | finds the entry; puts −1 if absent, else stores old + (−1); returns the new value | `int v = m.get(d) - 1; m.put(d, v);` | O(1) average |
| `computeIfAbsent(ref, k -> new Cell())` | returns the existing value or creates, stores and returns a new one | `Cell c = m.get(k); if (c == null) { c = new Cell(); m.put(k, c); }` | O(1) average |
| `Long.parseLong` | reads digits, checks the range, throws `NumberFormatException` on bad input | a digit loop `v = v * 10 + (ch - '0')` with an overflow check | O(length) |

Why the recalculation is **iterative** and **incremental**, measured (`RecalcScale`): a chain of 200,000 cells, and a random sheet of 100,000 cells where each cell reads 1-3 of the 50 cells before it:

```java
import java.util.*;                                                      // ArrayList, ArrayDeque, Random

public class RecalcScale {
    // cells 0..n-1; cell i = 1 + sum of its inputs (all inputs have smaller numbers: a DAG)
    static List<int[]> inputs; static List<List<Integer>> readers; static long[] val;
    static long evalRecursive(int i, long[] memo, boolean[] has) {      // the "obvious" way: evaluate inputs first, recursively
        if (has[i]) return memo[i]; long v = 1; for (int j : inputs.get(i)) v += evalRecursive(j, memo, has); has[i] = true; return memo[i] = v;
    }
    static int recalcFrom(int start) {                                   // the sheet's way: affected set + Kahn, no recursion
        Set<Integer> aff = new HashSet<>(); ArrayDeque<Integer> q = new ArrayDeque<>(List.of(start)); aff.add(start);
        while (!q.isEmpty()) for (int d : readers.get(q.poll())) if (aff.add(d)) q.add(d);
        Map<Integer, Integer> indeg = new HashMap<>(); for (int a : aff) { int k = 0; for (int j : inputs.get(a)) if (aff.contains(j)) k++; indeg.put(a, k); }
        ArrayDeque<Integer> ready = new ArrayDeque<>(); for (int a : aff) if (indeg.get(a) == 0) ready.add(a); int n = 0;
        while (!ready.isEmpty()) { int a = ready.poll(); n++; long v = 1; for (int j : inputs.get(a)) v += val[j]; val[a] = v; for (int d : readers.get(a)) if (aff.contains(d) && indeg.merge(d, -1, Integer::sum) == 0) ready.add(d); }
        return n;
    }
    static void build(int n, boolean chain, Random r) {
        inputs = new ArrayList<>(); readers = new ArrayList<>(); val = new long[n];
        for (int i = 0; i < n; i++) { readers.add(new ArrayList<>()); int[] in;
            if (chain) in = i == 0 ? new int[0] : new int[]{i - 1};
            else { int k = i == 0 ? 0 : Math.min(i, 1 + r.nextInt(3)); in = new int[k]; for (int t = 0; t < k; t++) in[t] = Math.max(0, i - 1 - r.nextInt(Math.min(i, 50))); } // inputs from the 50 cells before
            inputs.add(in); for (int j : in) readers.get(j).add(i); }
    }
    public static void main(String[] args) {
        int n = 200_000; build(n, true, null);
        try { evalRecursive(n - 1, new long[n], new boolean[n]); System.out.println("chain of 200,000: recursive evaluation finished"); }
        catch (StackOverflowError e) { System.out.println("chain of 200,000 cells: recursive evaluation -> StackOverflowError (default thread stack)"); }
        long t0 = System.nanoTime(); int done = recalcFrom(0);
        System.out.printf("chain of 200,000 cells: Kahn recalculation from the first cell evaluated %,d cells in %,d ms, last value %,d%n", done, (System.nanoTime() - t0) / 1_000_000, val[n - 1]);
        Random r = new Random(27); n = 100_000; build(n, false, r); recalcFrom(0);
        for (int start : new int[]{n - 1, n - 1_000, n / 2, 0}) {
            t0 = System.nanoTime(); int k = recalcFrom(start); long ms = (System.nanoTime() - t0) / 1_000;
            System.out.printf("random sheet of 100,000 cells: change cell %,6d -> %,6d cells recalculated (%.1f%%) in %,7d us%n", start, k, 100.0 * k / n, ms);
        }
    }
}
```

Real output (JDK 21):

```text
chain of 200,000 cells: recursive evaluation -> StackOverflowError (default thread stack)
chain of 200,000 cells: Kahn recalculation from the first cell evaluated 200,000 cells in 91 ms, last value 200,000
random sheet of 100,000 cells: change cell 99,999 ->      1 cells recalculated (0.0%) in     126 us
random sheet of 100,000 cells: change cell 99,000 ->    865 cells recalculated (0.9%) in     584 us
random sheet of 100,000 cells: change cell 50,000 -> 49,811 cells recalculated (49.8%) in  28,282 us
random sheet of 100,000 cells: change cell      0 -> 100,000 cells recalculated (100.0%) in  64,116 us
```

What it shows:
- The "obvious" recursive evaluation (evaluate my inputs, then me) **overflows the stack** on a long chain; Kahn's algorithm evaluates all 200,000 cells in about 0.1 s with a queue.
- Changing a cell near the end of the random sheet recalculates **1 or 865 cells**, not 100,000: incremental recalculation is what makes a big sheet feel instant. Changing the very first cell still touches everything that depends on it (here all of them), which is the honest worst case.

## 9. Dry run of the demo
> **In one line:** follow the demo by hand.
>
> **Picture:** the board after each edit.

| Edit | Affected set (in order) | Values after | Evaluations |
|---|---|---|---|
| A1=1200, A2=800 | just the cell | A1 1200, A2 800 | 1, 2 |
| A3 = SUM(A1:A2) | A3 | 2000 | 3 |
| B1 = A3*18/100 | B1 | `*` and `/` left to right: 2000×18 = 36000, /100 = 360 | 4 |
| B2 = A3+B1 | B2 | 2360 | 5 |
| A2 = 950 | A2 → A3 → B1 → B2 (B2 waits for both A3 and B1) | 2150, 387, 2537 | 9 (4 cells) |
| C1 = B2/(A1-1200) | C1 | A1-1200 = 0 → `#DIV/0!` | 10 |
| A1 = B2 | A1, A3, B1, B2, C1 (BFS) | A1 reads B2, B2 reads A3, A3 reads A1: no cell becomes ready → all `#CYCLE!` | 10 (none evaluated) |
| A1 = 1500 | A1, A3, B1, B2, C1 | A1 no longer reads B2: 2450, 441, 2891; C1 = 2891/300 = 9 | 15 (5 cells) |
| undo | back to `=B2` | the cycle again | - |
| D1 = SUM(A1:) | refused at character 7 | nothing changes | - |

## 10. Concurrency
> **In one line:** a sheet is a single-writer object; serialise edits, and let readers see a consistent snapshot.
>
> **Picture:** one person writes on the board at a time; others may look at a photo of it.

- `set` changes many cells and edges together, so it must be **atomic** with respect to other edits: one lock (or one thread, an event loop like a UI thread) per sheet. The program is single-threaded on purpose.
- Readers during a long recalculation would see half-updated values. Either read under the same lock, or recalculate into new values and **publish** them at the end (copy-on-write of the changed cells), so readers see before or after, never between.
- For a big recalculation, independent parts of the affected set can be evaluated in parallel: every cell in Kahn's ready queue at the same time is independent. Real engines do this, as I know it (Excel's multi-threaded recalculation).
- Many users editing one sheet (Google Sheets) is a different problem: operations are sent to a server that orders them, with operational transforms or CRDTs for concurrent edits to the same cell, like the collaborative editor in [System Design Day 21](../system-design/day-21-collaborative-editing-google-docs.md).

## 11. Extensibility: likely follow-ups
> **In one line:** where each new feature plugs in.
>
> **Picture:** spare hooks on the board.

| Follow-up | Change |
|---|---|
| More functions (AVERAGE, IF, COUNT) | a new `Fn` name (or a function registry: name → implementation), parser unchanged except the name list |
| Decimals and text | `Value` gets a type (number as `BigDecimal` or `double`, text, boolean); operators check types and return `#VALUE!` |
| Lazy functions (`IF(c, a, b)`) | evaluate only the chosen branch, but keep **both** as precedents (the graph is static) |
| Volatile functions (`NOW()`, `RAND()`) | mark cells volatile and add them to every recalculation |
| Insert or delete a row | rewrite references in all formulas (`A5` → `A6`); a deleted reference becomes `#REF!` |
| Big sheets | store only non-empty cells (as here, a `Map`), ranges as edges to a range node instead of to every cell |
| Copy/paste with relative references | store references as offsets (`R[-1]C`) and rebuild text on display |
| Undo for multi-cell edits | a command that holds a list of `(ref, oldText)` applied in one recalculation |
| Saving | the raw texts are enough; values are recomputed on load |

## 12. Common mistakes
> **In one line:** the ways spreadsheet designs go wrong.
>
> **Picture:** the board's complaint box.

1. **Updating only direct dependents.** `C1 = B1 + 1` keeps an old value when A1 changes (mutant `OnlyDirect`).
2. **Evaluating in the wrong order.** A cell computed before one of its inputs uses a stale value; use a topological order, not BFS order.
3. **Right-recursive grammar for `-` and `/`.** `10-4-3` becomes 9 (mutant `RightAssoc`).
4. **One loop for all operators.** `2+3*4` becomes 20 (mutant `FlatPrecedence`).
5. **Forgetting to remove old edges.** A cell keeps updating from a cell it no longer reads (mutant `StaleEdges`).
6. **Recursion with no cycle check.** A cycle overflows the stack; even without cycles a long chain does (§8).
7. **Leaving old values on cycle cells** (mutant `CycleKeepsOld`).
8. **Exclusive range ends.** `SUM(A1:A3)` must include A3 (mutant `RangeExclusive`).
9. **Treating `x/0` as 0.** Hides real problems (mutant `DivZeroIsZero`).
10. **Undo that restores text without recalculating** (mutant `UndoNoRecalc`).
11. **Storing a bad formula and failing later.** Validate at `set`; nothing changes on error.

## 13. Every-corner checklist
> **In one line:** the questions to answer before saying "done".
>
> **Picture:** the checklist taped to the board.

- `2+3*4`, `(2+3)*4`, `10-4-3`, `-2*-3`, `-7/2`, `=5` (a formula that is just a number).
- Empty cells read as 0; clearing a cell that others read.
- A reference to a cell that is set later; `Z99`; `A100` and `A0` (refused).
- Ranges in reverse corner order, a one-cell range, a range containing the formula's own cell (a cycle).
- `1/0`, errors through `SUM`, a cycle plus another error.
- Making a cycle, breaking it, undoing back into it.
- Changing a formula so it reads different cells.
- A 100,000-cell chain; changing the first and the last cell.

## 14. Interview questions with answers
> **In one line:** short answers that show you've thought it through.
>
> **Picture:** the whiteboard round.

1. **How do you parse formulas?** Recursive descent: `expr = term (('+'|'-') term)*`, `term = factor (('*'|'/') factor)*`, `factor = number | ref | '(' expr ')' | '-' factor | SUM(range)`. Loops give left-to-right order; levels give precedence.
2. **How do you know what to recalculate?** Keep `readBy` edges; BFS from the changed cell gives the affected set.
3. **In what order?** Topological order within the affected set (Kahn's algorithm with in-degrees counted inside the set).
4. **How do you detect cycles?** Cells left over after Kahn's algorithm are on a cycle or downstream of one; or DFS with "on the current path" marks.
5. **Why not just recompute everything?** O(sheet) per keystroke; incremental recalculation is O(affected).
6. **Why not recursive evaluation with memoisation?** Fine for small sheets, but deep chains overflow the stack and it needs its own cycle check; Kahn is iterative.
7. **Which patterns?** Composite + Interpreter (the expression tree), Observer (dependents are told to update, as graph edges), Command (undo/redo), Strategy or a registry for functions.
8. **How do errors work?** As values that operators pass on; give `#CYCLE!` priority so results don't depend on evaluation order.
9. **How would you support `IF`?** Lazy evaluation of the branches, but both branches stay as precedents so the graph is still correct.
10. **How do ranges scale?** A range of 10,000 cells as 10,000 edges is heavy; use a range node (or an interval index) that cells in the range notify.
11. **How do you handle insert row?** Shift references in all formulas; references into deleted rows become `#REF!`; the graph is rebuilt for changed formulas.
12. **How do you test it?** Unit tests per rule, a random comparison with a slow model that has its own evaluator, and mutants for each rule.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the support desk's notebook.

1. **A user's total doesn't update when a far-away cell changes.** Only direct dependents were recalculated; recalculate the whole affected set.
2. **The app freezes when a user types `=A1` into A1.** Recursive evaluation without a cycle check; show `#CYCLE!`.
3. **A big financial model takes 20 s per edit.** Full recalculation; make it incremental; parallelise independent ready cells; cache range sums.
4. **`=100-10-10` shows 100.** The parser treats `-` as right-associative; use a loop.
5. **After pasting a column, undo leaves half of it.** Each cell was a separate command; group the paste into one command.
6. **A crash with StackOverflowError on a 50,000-row running total.** Recursive evaluation; use the iterative topological order.
7. **Two users editing the same cell see different results.** Edits weren't ordered by the server; a single sequencer per sheet (or OT/CRDT) is needed.
8. **A sheet with `NOW()` doesn't update.** Volatile functions must be recalculated on every change (or on a timer), not only when inputs change.

## 16. Quick revision
> **In one line:** the spreadsheet on one card.
>
> **Picture:** the sticky note on the board.

- Parse once into a tree: `expr` (+ −, a loop) → `term` (* /, a loop) → `factor` (number, ref, brackets, unary minus, SUM/MAX).
- Keep `reads` and `readBy`; replace a cell's edges on every change.
- Affected set by BFS over `readBy`; evaluate it in Kahn order; leftovers are `#CYCLE!`.
- Errors are values; `#CYCLE!` wins, then the left error.
- Validate before changing anything; undo = re-apply the old text through the same path.
