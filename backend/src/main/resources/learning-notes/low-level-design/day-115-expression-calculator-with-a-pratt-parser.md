# Day 115: Design an Expression Calculator on a Pratt Parser (you type `max(a, b) - 2 ^ 3 ^ 2 * -x`; the calculator cuts the text into **tokens**, builds a **tree** where every operator gets the right operands, so `*` beats `+`, `10 - 4 - 3` groups from the left and `2 ^ 3 ^ 2` from the right, and `-2 ^ 2` is `-4`, then evaluates it on `long` **without ever wrapping around silently**, and every mistake comes back as a message **with the position** where it happened)

**Goal:**
- Design the core of a calculator, the part inside a spreadsheet formula bar, a pricing-rule engine, a search filter, or the `calc` in a chat bot:
  - **A lexer** that turns text into tokens (numbers, names, the operators `+ - * / % ^`, brackets, commas, an end marker), each with its position.
  - **A Pratt parser** (also called "top-down operator precedence"): one loop and a small table of **binding powers** that decides precedence and associativity, unary minus, brackets and function calls `abs(x)`, `min(…)`, `max(…)`.
  - **A tree** (`Num`, `Var`, `Neg`, `Bin`, `Call`) that can be printed fully bracketed, so you can see the grouping.
  - **An evaluator** on `long` with **exact** arithmetic: overflow, division by zero, a negative exponent and an unknown name are errors, never a wrong number.
  - **Errors with positions** for every kind of bad input: an empty input, a missing operand, a missing `)`, extra tokens, an unknown function, the wrong number of arguments, a bad character, a number too big.
- Get the edge cases right: `Long.MIN_VALUE / -1`, `abs(Long.MIN_VALUE)`, `-7 / 2` and `-7 % 3` (Java rounds toward zero), `2 ^ 63`, `0 ^ 0`, `--3`, `+3`, and why the literal `-9223372036854775808` cannot be typed.
- Know what interviewers probe: precedence vs associativity, why the right binding power is one more (or one less) than the left, where unary minus sits, how a recursive-descent parser does the same job, and how to extend it with new operators.
- Ready for: "Design a calculator", "Evaluate an arithmetic expression string", "Basic Calculator I/II/III" (LeetCode 224, 227, 772), "Write a parser for a formula language", "How does a compiler know `*` comes before `+`?".

**Run:** `javac CalcLab.java && java CalcLab` on JDK 21 (about 1 s: a 38-line demo, 12,000 random expressions checked against a second parser, then 11 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac CalcLab.java CalcTimed.java && java CalcTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about how real compilers, spreadsheets, Python, JavaScript or Desmos parse is **from memory**, not checked on the box, except Python's own parser, which `xcheck.py` really uses. The language here is my own small one (whole numbers only, three functions).
- `CalcLab` printed the same output on 6 runs (md5 `7ccf22c0`), and the pasted output is a 7th.
- **Checks inside the lab, on 3,000 random worlds** (each world: up to four variables `a b c x` with values picked from `0, 1, -1, 2, -7, 13, 3037000499, Long.MAX_VALUE, Long.MIN_VALUE, 2^32`, and some left undefined; 4 random expressions of depth 1 to 4 built from numbers like `3037000500` and `9223372036854775808`, names (including undefined `y`), unary minus, brackets, calls including the unknown `sqrt`, and all six operators; 1 in 6 broken on purpose by deleting a character, inserting one of `()+-*/%^,9x @`, or cutting the text):
  - The Pratt parser plus the `long` evaluator must give **exactly** the same text (the bracketed tree and the value, or the same error at the same position) as a **second implementation**: a classic recursive-descent parser with one method per precedence level (`Levels`) plus an evaluator on `BigInteger` that checks the range after every step.
  - **11 planted bugs** must each make the two differ somewhere.
- **Checked by a separate program:** `java CalcLab FILE` dumps every expression, its variables and the Java answer; `xcheck.py` parses each one with **Python's own parser** (`ast`, with `^` turned into `**`, which has the same precedence and unary-minus rules), keeps only the calculator's subset, prints the tree the same way and evaluates with Java's rules on Python's unlimited integers. It compares everything except error positions.
- **What I changed after a run:**
  - The first fuzz run **crashed the truth, not the calculator**: in `BigInteger` code I wrote `l.pow(r.intValue())` after an "exponent above 64 overflows" check that skipped bases 0, 1 and -1. For `1 ^ 9223372036854775807`, `intValue()` keeps only the low 32 bits, gives `-1`, and `BigInteger.pow(-1)` throws `ArithmeticException: Negative exponent`. I now answer bases 0, 1 and -1 directly (`0^0 = 1`, `0^r = 0`, `1^r = 1`, `(-1)^r` by the parity of `r`) and re-ran everything. A good reminder that a narrowing cast silently drops bits.
  - `xcheck.py`'s first version called 14 good expressions "rejected": Python refuses an expression that **starts with a space** (it reads it as indentation) and refuses **leading zeros** such as `07`, while the calculator skips spaces and reads `07` as 7. I strip leading spaces and leading zeros before handing the text to Python; then all 12,000 agreed. Made to divide by flooring (Python's `//`) instead of truncating, it disagreed on 112, so it can tell.
  - Honest weak spots, not fixed: the random expressions never produced `Long.MIN_VALUE / -1` (the `MIN_DIV_MINUS_ONE` bug is caught only by the demo line `x / -1`), and `abs(Long.MIN_VALUE)` came up only 10 times.

**What you'll be able to do after this:**
- Write a lexer, a Pratt parser and an exact evaluator from memory, and explain every number in the binding-power table.
- Write the same parser as recursive descent and say when you would pick which.
- List the arithmetic traps of `long` in Java and the exact methods that catch them.

---

## 1. Words you need today
- **Expression:** a formula like `1 + 2 * x`. It has a value once every name has a value.
- **Token:** the smallest meaningful piece of the text, like a word in a sentence: `12`, `x`, `+`, `(`. The **lexer** (tokenizer, scanner) cuts the text into tokens and drops spaces.
- **Parser:** reads the tokens and builds a **tree** that shows which operator works on which parts. **Parsing** is like putting brackets into a sentence so it can mean only one thing.
- **Syntax tree (AST, abstract syntax tree):** the tree the parser builds. For `1 + 2 * 3` the root is `+`, its left child is `1`, and its right child is the `*` node with `2` and `3`. Brackets are not stored; the shape of the tree remembers them.
- **Operand:** what an operator works on. In `2 * 3`, `2` and `3` are the operands of `*`.
- **Binary operator:** needs two operands (`a - b`). **Unary operator:** needs one (`-b`). The same `-` sign is either, depending on where it stands.
- **Precedence:** which operator grabs its operands first. `*` has higher precedence than `+`, so `1 + 2 * 3` is `1 + (2 * 3)`.
- **Associativity:** what happens with the same operator twice. **Left-associative:** `10 - 4 - 3` is `(10 - 4) - 3 = 3`. **Right-associative:** `2 ^ 3 ^ 2` is `2 ^ (3 ^ 2) = 512`, the way maths writes powers.
- **Prefix position / infix position:** a token at the start of an operand (a number, a name, `(`, a unary `-`) is in prefix position; a token between two operands (`+`, binary `-`) is in infix position. Pratt parsing is built on this split.
- **Binding power:** a number saying how strongly an operator pulls its operands, like a magnet. Each binary operator has a **left** and a **right** binding power; the difference between them decides associativity.
- **Pratt parser (top-down operator precedence):** a parser with one function `expr(minBp)`: read one operand, then keep taking operators while they bind at least `minBp`. Vaughan Pratt described it in 1973 (from memory).
- **Recursive descent:** a parser with one method per grammar level (`sum`, `product`, `unary`, `power`, `primary`), each calling the next one down.
- **Grammar:** the rules of which texts are valid, e.g. `sum := product (('+' | '-') product)*`.
- **Overflow:** the true result does not fit in the type. A Java `long` holds −9,223,372,036,854,775,808 (`Long.MIN_VALUE`, −2^63) to 9,223,372,036,854,775,807 (`Long.MAX_VALUE`, 2^63 − 1). Plain `+ - *` silently **wrap around** (`MAX + 1 == MIN`); the **exact** methods (`Math.addExact` and friends) throw `ArithmeticException` instead.
- **Truncating division:** Java's `/` rounds toward zero: `-7 / 2 == -3`. **Floor division** rounds down: `Math.floorDiv(-7, 2) == -4` (Python's `//`). Java's `%` takes the sign of the left operand: `-7 % 3 == -1`; `Math.floorMod(-7, 3) == 2`.
- **Square-and-multiply (fast power):** computes `b^e` with about `2 × log2(e)` multiplications by reading the bits of `e`.
- **Position:** the index (from 0) of the character where a token starts; every error names one so the user can see where to look.

## 2. Requirements
**Functional:**
- Whole numbers `0` to `9223372036854775807`; names made of a lowercase letter then letters or digits; operators `+ - * / % ^`; brackets; the functions `abs(x)` (exactly 1 argument), `min(…)` and `max(…)` (1 or more).
- Precedence from loose to tight: `+ -`, then `* / %`, then unary `-`, then `^`. `+ - * / %` are left-associative; `^` is right-associative; `-2 ^ 2 = -4`, `2 ^ -1` parses (and then fails: negative exponent).
- Values are `long`; any result outside the range is an **overflow error**, never a wrapped number. Division and remainder by 0 are errors; `/` and `%` follow Java (toward zero).
- Every error has a message and a position; parsing stops at the first error; evaluation goes left operand first, so `1 / 0 + y` reports the division, not the unknown `y`.
- Parse once, evaluate many times with different variable values.

**Non-functional:** a formula with 11 operators and 2 function calls evaluates in 136–148 ns from its tree; parsing is linear in the text length; no recursion limit handling here (section 11 covers deep nesting).

## 3. Entities and responsibilities
| Class | Job | Knows nothing about |
|---|---|---|
| `Tok(k, text, pos, val)` | one token: kind, text, position, value for numbers | grammar |
| `lex(String)` | text → token list ending with `END`; "unexpected character", "number too big" | precedence |
| `Node` (sealed: `Num`, `Var`, `Neg`, `Bin`, `Call`) | the tree; each node keeps the position of its operator or name for error messages | values |
| `Pratt` | tokens → tree using the binding-power table; syntax errors | arithmetic |
| `eval(Node, env)` | tree + variable map → `long`, exact; evaluation errors | text |
| `CalcError(pos, message)` | one error type for all three stages, printed as `error at P: message` | where it came from |
| `Levels` + `big(...)` | the second implementation, used only to check | — |

## 4. The flow
1. **Lex:** `"2 ^ -x"` → `NUM 2 @0`, `OP ^ @2`, `OP - @4`, `ID x @5`, `END @6`.
2. **Parse:** `expr(0)` reads the operand `2`, sees `^` (left power 41 ≥ 0), takes it and parses the right side with `expr(40)`; that side starts with a prefix `-`, which parses its operand with `expr(30)` and gets `x`. Tree: `(2 ^ (-x))`.
3. Back at the top, the next token is `END`, not an operator, so the loop stops; `parse()` checks that everything was used.
4. **Evaluate** (many times): post-order walk, left child first, each step with an exact method; an error carries the node's position.
5. **Print:** `show(tree)` gives the fully bracketed text, then `= value` or `-> error at P: message`.

## 5. APIs
```java
List<Tok> lex(String text)                         // throws CalcError
Node new Pratt(String text).parse()               // throws CalcError at the first syntax error
long eval(Node tree, Map<String, Long> env)       // throws CalcError (overflow, division by zero, negative exponent, unknown variable)
String show(Node tree)                             // "(1 + (2 * 3))"
String calc(String text, Map<String, Long> env)   // all of it, as one line of text
```
A real product would return a result object (`value` or `error`, `position`, `message`) instead of a string, and would let callers register functions.

## 6. The key design decisions
| Decision | Chosen | Why | Rejected (what it costs) |
|---|---|---|---|
| Parser | Pratt, one loop + a table | adding an operator is one table row; precedence is data, not code shape | one method per level (works; checked here as `Levels`; every new level is a new method) |
| `+ -` binding powers | left 10, right 11 | the right side must bind **tighter**, so the next `-` stops it: left-associative | 10/10 (the `MINUS_RIGHT_ASSOC` bug: `10 - 4 - 3 = 9`; 562 fuzz differences) |
| `^` binding powers | left 41, right 40 | the right side may take another `^` (41 ≥ 40): right-associative | 40/41 (`POW_LEFT_ASSOC`: `2 ^ 3 ^ 2 = 64`; 86) |
| Unary minus | parses its operand at 30: above `* /` (21), below `^` (41) | `-a * b = (-a) * b` and `-2 ^ 2 = -(2 ^ 2)` like maths | parsing it at 50 (`UNARY_OVER_POW`: `-2 ^ 2 = 4`; 194) |
| Number type | `long` with exact methods | fast; errors instead of wrong money totals | plain `+ - *` (`NO_OVERFLOW_CHECK`: 604 differences, silent wrong answers); `BigInteger` (no overflow; with its own parser and text output it took 1.7 to 1.9 times as long as parse + walk here) |
| Division | Java's truncation | matches the host language and SQL | floor (`DIV_FLOOR` 112, `MOD_FLOOR` 134): a valid choice (Python), but say which one |
| Order of evaluation | left operand first | the first error from the left is the one reported | right first (`RIGHT_FIRST`: 441 different errors) |
| End of input | must be `END` after the top expression | `1 + 2)` and `2 3` are errors, not `3` and `2` | stop quietly (`TRAILING_IGNORED`: 286) |
| Error position | the token's first character | points where the user must look | its last character (`ERROR_POS_END`: 488) |

## 7. The full program
```java
import java.io.*; import java.util.*;
// LLD Day 115: an expression calculator on a Pratt parser (long arithmetic, exact overflow checks, errors with positions),
// checked against a second parser written the classic way (one method per precedence level) on random and broken expressions.
public class CalcLab {
    static int BUG = 0;
    static final String[] BUGS = {"", "POW_LEFT_ASSOC", "UNARY_OVER_POW", "MINUS_RIGHT_ASSOC", "DIV_FLOOR", "MOD_FLOOR", "NO_OVERFLOW_CHECK",
                                  "MIN_DIV_MINUS_ONE", "RIGHT_FIRST", "TRAILING_IGNORED", "ABS_PLAIN", "ERROR_POS_END"};
    // ---------- errors and tokens ----------
    static final class CalcError extends RuntimeException { final int pos; CalcError(int pos, String m) { super(m); this.pos = pos; }
        public String toString() { return "error at " + pos + ": " + getMessage(); } }
    enum K { NUM, ID, OP, LP, RP, COMMA, END }
    record Tok(K k, String text, int pos, long val) { String show() { return k == K.END ? "end" : "'" + text + "'"; } }
    static List<Tok> lex(String s) {
        List<Tok> out = new ArrayList<>(); int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ') { i++; continue; }
            int st = i;
            if (Character.isDigit(c)) {
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
                String d = s.substring(st, i); long v;
                try { v = Long.parseLong(d); } catch (NumberFormatException e) { throw new CalcError(st, "number too big"); }
                out.add(new Tok(K.NUM, d, st, v));
            } else if (c >= 'a' && c <= 'z') {
                while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) && s.charAt(i) < 128)) i++;
                out.add(new Tok(K.ID, s.substring(st, i), st, 0));
            } else if ("+-*/%^".indexOf(c) >= 0) { out.add(new Tok(K.OP, "" + c, st, 0)); i++; }
            else if (c == '(') { out.add(new Tok(K.LP, "(", st, 0)); i++; }
            else if (c == ')') { out.add(new Tok(K.RP, ")", st, 0)); i++; }
            else if (c == ',') { out.add(new Tok(K.COMMA, ",", st, 0)); i++; }
            else throw new CalcError(st, "unexpected character '" + c + "'");
        }
        out.add(new Tok(K.END, "", s.length(), 0)); return out;
    }
    // ---------- the tree ----------
    sealed interface Node permits Num, Var, Neg, Bin, Call {}
    record Num(long v) implements Node {}
    record Var(String name, int pos) implements Node {}
    record Neg(Node e, int pos) implements Node {}
    record Bin(char op, Node l, Node r, int pos) implements Node {}
    record Call(String f, List<Node> args, int pos) implements Node {}
    static String show(Node n) {
        return switch (n) {
            case Num x -> Long.toString(x.v()); case Var x -> x.name(); case Neg x -> "(-" + show(x.e()) + ")";
            case Bin x -> "(" + show(x.l()) + " " + x.op() + " " + show(x.r()) + ")";
            case Call x -> { StringJoiner j = new StringJoiner(", ", x.f() + "(", ")"); for (Node a : x.args()) j.add(show(a)); yield j.toString(); }
        };
    }
    static final Map<String, Integer> ARITY = Map.of("abs", 1, "min", -1, "max", -1);   // -1: one or more
    static CalcError err(Tok t, String m) { return new CalcError(BUG == 11 ? t.pos() + Math.max(0, t.text().length() - 1) : t.pos(), m); }
    // ---------- the Pratt parser: one loop, binding powers decide who takes an operand ----------
    static final class Pratt {
        final List<Tok> ts; int i = 0; Pratt(String s) { ts = lex(s); }
        Tok peek() { return ts.get(i); } Tok next() { return ts.get(i++); }
        static int[] bp(char op) {                                  // {left binding power, right binding power}
            return switch (op) {
                case '+', '-' -> BUG == 3 ? new int[]{10, 10} : new int[]{10, 11};     // left-associative: the right side must bind tighter
                case '*', '/', '%' -> new int[]{20, 21};
                default -> BUG == 1 ? new int[]{40, 41} : new int[]{41, 40};            // '^' is right-associative
            };
        }
        static final int UNARY = 30;                                // below '^' so -2^2 = -(2^2); above * so -a*b = (-a)*b
        Node parse() { Node e = expr(0); if (peek().k() != K.END && BUG != 9) throw err(peek(), "unexpected " + peek().show()); return e; }
        Node expr(int minBp) {
            Tok t = next(); Node left;
            switch (t.k()) {
                case NUM -> left = new Num(t.val());
                case ID -> left = peek().k() == K.LP ? call(t) : new Var(t.text(), t.pos());
                case LP -> { left = expr(0); Tok c = next(); if (c.k() != K.RP) throw err(c, "expected ) but found " + c.show()); }
                default -> { if (t.k() == K.OP && t.text().equals("-")) left = new Neg(expr(BUG == 2 ? 50 : UNARY), t.pos());
                             else throw err(t, "expected a number, name, - or ( but found " + t.show()); }
            }
            while (peek().k() == K.OP) {
                int[] p = bp(peek().text().charAt(0)); if (p[0] < minBp) break;
                Tok op = next(); left = new Bin(op.text().charAt(0), left, expr(p[1]), op.pos());
            }
            return left;
        }
        Node call(Tok name) {
            next(); List<Node> args = new ArrayList<>();                // '('
            for (;;) { args.add(expr(0)); Tok c = next(); if (c.k() == K.RP) break; if (c.k() != K.COMMA) throw err(c, "expected , or ) but found " + c.show()); }
            Integer ar = ARITY.get(name.text());
            if (ar == null) throw err(name, "unknown function " + name.text());
            if (ar > 0 && args.size() != ar) throw err(name, name.text() + " takes " + ar + " argument");
            return new Call(name.text(), args, name.pos());
        }
    }
    // ---------- the evaluator: exact long arithmetic, left operand first ----------
    static long eval(Node n, Map<String, Long> env) {
        switch (n) {
            case Num x -> { return x.v(); }
            case Var x -> { Long v = env.get(x.name()); if (v == null) throw new CalcError(x.pos(), "unknown variable " + x.name()); return v; }
            case Neg x -> { long v = eval(x.e(), env); try { return BUG == 6 ? -v : Math.negateExact(v); } catch (ArithmeticException e) { throw new CalcError(x.pos(), "overflow"); } }
            case Call x -> { long[] a = new long[x.args().size()]; for (int k = 0; k < a.length; k++) a[k] = eval(x.args().get(k), env);
                if (x.f().equals("abs")) { if (BUG == 10) return Math.abs(a[0]); try { return Math.absExact(a[0]); } catch (ArithmeticException e) { throw new CalcError(x.pos(), "overflow"); } }
                long r = a[0]; for (long v : a) r = x.f().equals("min") ? Math.min(r, v) : Math.max(r, v); return r; }
            case Bin x -> {
                long l, r;
                if (BUG == 8) { r = eval(x.r(), env); l = eval(x.l(), env); } else { l = eval(x.l(), env); r = eval(x.r(), env); }
                try {
                    return switch (x.op()) {
                        case '+' -> BUG == 6 ? l + r : Math.addExact(l, r);
                        case '-' -> BUG == 6 ? l - r : Math.subtractExact(l, r);
                        case '*' -> BUG == 6 ? l * r : Math.multiplyExact(l, r);
                        case '/' -> { if (r == 0) throw new CalcError(x.pos(), "division by zero"); yield BUG == 4 ? Math.floorDiv(l, r) : BUG == 7 ? l / r : Math.divideExact(l, r); }
                        case '%' -> { if (r == 0) throw new CalcError(x.pos(), "division by zero"); yield BUG == 5 ? Math.floorMod(l, r) : l % r; }
                        default -> { if (r < 0) throw new CalcError(x.pos(), "negative exponent"); yield pow(l, r); }
                    };
                } catch (ArithmeticException e) { throw new CalcError(x.pos(), "overflow"); }
            }
        }
    }
    static long pow(long b, long e) {                               // square-and-multiply; squares only when another bit is left
        long r = 1;
        while (e > 0) { if ((e & 1) == 1) r = BUG == 6 ? r * b : Math.multiplyExact(r, b); e >>= 1; if (e > 0) b = BUG == 6 ? b * b : Math.multiplyExact(b, b); }
        return r;
    }
    static long new_eval(String s, Map<String, Long> env) { return eval(new Pratt(s).parse(), env); }   // parse and walk, every time
    static String calc(String s, Map<String, Long> env) {
        try { Node t = new Pratt(s).parse(); try { return show(t) + " = " + eval(t, env); } catch (CalcError e) { return show(t) + " -> " + e; } }
        catch (CalcError e) { return e.toString(); }
    }
    // ---------- the second implementation: one method per precedence level, no binding powers ----------
    static final class Levels {
        final List<Tok> ts; int i = 0; Levels(String s) { ts = lex(s); }
        Tok peek() { return ts.get(i); } Tok next() { return ts.get(i++); }
        boolean isOp(String ops) { return peek().k() == K.OP && ops.contains(peek().text()); }
        Node all() { Node e = sum(); if (peek().k() != K.END) throw new CalcError(peek().pos(), "unexpected " + peek().show()); return e; }
        Node sum() { Node e = product(); while (isOp("+-")) { Tok o = next(); e = new Bin(o.text().charAt(0), e, product(), o.pos()); } return e; }
        Node product() { Node e = unary(); while (isOp("*/%")) { Tok o = next(); e = new Bin(o.text().charAt(0), e, unary(), o.pos()); } return e; }
        Node unary() { if (isOp("-")) { Tok o = next(); return new Neg(unary(), o.pos()); } return power(); }
        Node power() { Node b = primary(); if (isOp("^")) { Tok o = next(); return new Bin('^', b, unary(), o.pos()); } return b; }   // the right side may start with '-', and recursion makes it right-associative
        Node primary() {
            Tok t = next();
            if (t.k() == K.NUM) return new Num(t.val());
            if (t.k() == K.LP) { Node e = sum(); Tok c = next(); if (c.k() != K.RP) throw new CalcError(c.pos(), "expected ) but found " + c.show()); return e; }
            if (t.k() == K.ID && peek().k() != K.LP) return new Var(t.text(), t.pos());
            if (t.k() == K.ID) {
                next(); List<Node> a = new ArrayList<>(List.of(sum()));
                while (peek().k() == K.COMMA) { next(); a.add(sum()); }
                Tok c = next(); if (c.k() != K.RP) throw new CalcError(c.pos(), "expected , or ) but found " + c.show());
                if (!List.of("abs", "min", "max").contains(t.text())) throw new CalcError(t.pos(), "unknown function " + t.text());
                if (t.text().equals("abs") && a.size() != 1) throw new CalcError(t.pos(), "abs takes 1 argument");
                return new Call(t.text(), a, t.pos());
            }
            throw new CalcError(t.pos(), "expected a number, name, - or ( but found " + t.show());
        }
    }
    static String truth(String s, Map<String, Long> env) {          // parse with Levels, evaluate with BigInteger and range checks
        try { Node t = new Levels(s).all(); try { return show(t) + " = " + big(t, env); } catch (CalcError e) { return show(t) + " -> " + e; } }
        catch (CalcError e) { return e.toString(); }
    }
    static final java.math.BigInteger MIN = java.math.BigInteger.valueOf(Long.MIN_VALUE), MAX = java.math.BigInteger.valueOf(Long.MAX_VALUE);
    static java.math.BigInteger fit(java.math.BigInteger v, int pos) { if (v.compareTo(MIN) < 0 || v.compareTo(MAX) > 0) throw new CalcError(pos, "overflow"); return v; }
    static java.math.BigInteger big(Node n, Map<String, Long> env) {
        return switch (n) {
            case Num x -> java.math.BigInteger.valueOf(x.v());
            case Var x -> { Long v = env.get(x.name()); if (v == null) throw new CalcError(x.pos(), "unknown variable " + x.name()); yield java.math.BigInteger.valueOf(v); }
            case Neg x -> fit(big(x.e(), env).negate(), x.pos());
            case Call x -> { List<java.math.BigInteger> a = new ArrayList<>(); for (Node m : x.args()) a.add(big(m, env));
                yield x.f().equals("abs") ? fit(a.get(0).abs(), x.pos()) : x.f().equals("min") ? Collections.min(a) : Collections.max(a); }
            case Bin x -> { java.math.BigInteger l = big(x.l(), env), r = big(x.r(), env);
                yield switch (x.op()) {
                    case '+' -> fit(l.add(r), x.pos()); case '-' -> fit(l.subtract(r), x.pos()); case '*' -> fit(l.multiply(r), x.pos());
                    case '/' -> { if (r.signum() == 0) throw new CalcError(x.pos(), "division by zero"); yield fit(l.divide(r), x.pos()); }      // BigInteger.divide truncates toward 0, like Java's /
                    case '%' -> { if (r.signum() == 0) throw new CalcError(x.pos(), "division by zero"); yield l.remainder(r); }               // remainder takes the sign of l, like Java's %
                    default -> { if (r.signum() < 0) throw new CalcError(x.pos(), "negative exponent");
                        if (l.abs().compareTo(java.math.BigInteger.ONE) <= 0) yield l.signum() == 0 ? (r.signum() == 0 ? java.math.BigInteger.ONE : l) : l.signum() > 0 || !r.testBit(0) ? java.math.BigInteger.ONE : l;   // 0, 1, -1: no size limit
                        if (r.compareTo(java.math.BigInteger.valueOf(64)) > 0) throw new CalcError(x.pos(), "overflow");
                        yield fit(l.pow(r.intValue()), x.pos()); }
                }; }
        };
    }
    // ---------- random expressions ----------
    static final String[] BIGS = {"0", "1", "2", "3", "7", "10", "64", "100", "3037000499", "3037000500", "4294967296", "9223372036854775807", "9223372036854775808", "1000000007"};
    static String gen(Random R, int d) {
        int c = d <= 0 ? R.nextInt(3) : R.nextInt(10);
        String sp = R.nextInt(3) == 0 ? " " : "";
        return switch (c) {
            case 0 -> BIGS[R.nextInt(BIGS.length)];
            case 1 -> "" + "abcxy".charAt(R.nextInt(5));
            case 2 -> "" + R.nextInt(20);
            case 3 -> "-" + gen(R, d - 1);
            case 4 -> "(" + gen(R, d - 1) + ")";
            case 5 -> { String f = R.nextInt(8) == 0 ? "sqrt" : "abs min max".split(" ")[R.nextInt(3)]; int n = 1 + R.nextInt(f.equals("abs") && R.nextInt(4) > 0 ? 1 : 3);
                StringJoiner j = new StringJoiner("," + sp, f + "(", ")"); for (int k = 0; k < n; k++) j.add(gen(R, d - 1)); yield j.toString(); }
            default -> gen(R, d - 1) + sp + "+-*/%^".charAt(R.nextInt(6)) + sp + gen(R, d - 1);
        };
    }
    static String breakIt(Random R, String s) {
        int i = R.nextInt(s.length() + 1);
        return switch (R.nextInt(3)) { case 0 -> i < s.length() ? s.substring(0, i) + s.substring(i + 1) : s + ")";
            case 1 -> s.substring(0, i) + "()+-*/%^,9x @".charAt(R.nextInt(13)) + s.substring(i); default -> s.substring(0, i); };
    }
    static Map<String, Long> env(Random R) {
        long[] pool = {0, 1, -1, 2, -7, 13, 3037000499L, Long.MAX_VALUE, Long.MIN_VALUE, 1L << 32};
        Map<String, Long> m = new TreeMap<>(); for (String v : new String[]{"a", "b", "c", "x"}) if (R.nextInt(6) > 0) m.put(v, pool[R.nextInt(pool.length)]); return m;
    }
    static PrintWriter dump;
    static int[] fuzz(boolean print) {
        Random R = new Random(115); int differ = 0, n = 0, ok = 0, runtimeErr = 0, syntaxErr = 0;
        for (int w = 0; w < 3000; w++) {
            Map<String, Long> env = env(R);
            for (int q = 0; q < 4; q++) {
                String s = gen(R, 1 + R.nextInt(4)); if (R.nextInt(6) == 0) s = breakIt(R, s);
                String mine = calc(s, env), want = truth(s, env); n++;
                if (!mine.equals(want)) differ++;
                if (BUG == 0) { if (want.startsWith("error")) syntaxErr++; else if (want.contains(" -> ")) runtimeErr++; else ok++; }
                if (dump != null) dump.println(s + "\t" + env + "\t" + mine);
            }
        }
        if (print) System.out.printf("fuzz: 3,000 worlds, %,d expressions (%,d values, %,d evaluation errors, %,d syntax errors); Pratt and Levels differ on %d%n", n, ok, runtimeErr, syntaxErr, differ);
        return new int[]{differ};
    }
    static final String[] DEMO = {"1 + 2 * 3", "(1 + 2) * 3", "10 - 4 - 3", "2 ^ 3 ^ 2", "-2 ^ 2", "(-2) ^ 2", "2 ^ -1", "-a * b", "7 / 2", "-7 / 2", "-7 % 3", "7 % -3",
        "max(a, b, 4) - min(3, abs(-5))", "9223372036854775807 + 1", "-9223372036854775807 - 1", "x / -1", "abs(x)", "2 ^ 62", "2 ^ 63", "3037000499 * 3037000499",
        "3037000500 * 3037000500", "1 / (a - a)", "y + 1", "1 / 0 + y", "", "1 +", "(1 + 2", "1 + 2)", "2 3", "max(1 2)", "sqrt(4)", "abs(1, 2)", "max()", "1 $ 2",
        "99999999999999999999", "--3", "+3", "a(1)"};
    public static void main(String[] args) throws Exception {
        Map<String, Long> env = new TreeMap<>(Map.of("a", 6L, "b", 7L, "x", Long.MIN_VALUE));
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        System.out.println("demo (a = 6, b = 7, x = Long.MIN_VALUE); each line: the tree as fully bracketed text, then the value or the error:");
        int same = 0; for (String s : DEMO) { String m = calc(s, env); if (m.equals(truth(s, env))) same++; System.out.printf("  %-34s %s%n", "\"" + s + "\"", m); }
        System.out.println("demo: Pratt = Levels on " + same + " of " + DEMO.length);
        fuzz(true); if (dump != null) { dump.close(); dump = null; }
        System.out.println("planted bugs (expressions of 12,000 where Pratt now differs from Levels, plus demo lines):");
        int caught = 0;
        for (int b = 1; b < BUGS.length; b++) {
            BUG = b; int d = fuzz(false)[0], dd = 0; for (String s : DEMO) if (!calc(s, env).equals(truth(s, env))) dd++; BUG = 0;
            caught += d + dd > 0 ? 1 : 0; System.out.printf("  %-20s fuzz %5d, demo %2d -> %s%n", BUGS[b], d, dd, d + dd > 0 ? "caught" : "MISSED");
        }
        System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
demo (a = 6, b = 7, x = Long.MIN_VALUE); each line: the tree as fully bracketed text, then the value or the error:
  "1 + 2 * 3"                        (1 + (2 * 3)) = 7
  "(1 + 2) * 3"                      ((1 + 2) * 3) = 9
  "10 - 4 - 3"                       ((10 - 4) - 3) = 3
  "2 ^ 3 ^ 2"                        (2 ^ (3 ^ 2)) = 512
  "-2 ^ 2"                           (-(2 ^ 2)) = -4
  "(-2) ^ 2"                         ((-2) ^ 2) = 4
  "2 ^ -1"                           (2 ^ (-1)) -> error at 2: negative exponent
  "-a * b"                           ((-a) * b) = -42
  "7 / 2"                            (7 / 2) = 3
  "-7 / 2"                           ((-7) / 2) = -3
  "-7 % 3"                           ((-7) % 3) = -1
  "7 % -3"                           (7 % (-3)) = 1
  "max(a, b, 4) - min(3, abs(-5))"   (max(a, b, 4) - min(3, abs((-5)))) = 4
  "9223372036854775807 + 1"          (9223372036854775807 + 1) -> error at 20: overflow
  "-9223372036854775807 - 1"         ((-9223372036854775807) - 1) = -9223372036854775808
  "x / -1"                           (x / (-1)) -> error at 2: overflow
  "abs(x)"                           abs(x) -> error at 0: overflow
  "2 ^ 62"                           (2 ^ 62) = 4611686018427387904
  "2 ^ 63"                           (2 ^ 63) -> error at 2: overflow
  "3037000499 * 3037000499"          (3037000499 * 3037000499) = 9223372030926249001
  "3037000500 * 3037000500"          (3037000500 * 3037000500) -> error at 11: overflow
  "1 / (a - a)"                      (1 / (a - a)) -> error at 2: division by zero
  "y + 1"                            (y + 1) -> error at 0: unknown variable y
  "1 / 0 + y"                        ((1 / 0) + y) -> error at 2: division by zero
  ""                                 error at 0: expected a number, name, - or ( but found end
  "1 +"                              error at 3: expected a number, name, - or ( but found end
  "(1 + 2"                           error at 6: expected ) but found end
  "1 + 2)"                           error at 5: unexpected ')'
  "2 3"                              error at 2: unexpected '3'
  "max(1 2)"                         error at 6: expected , or ) but found '2'
  "sqrt(4)"                          error at 0: unknown function sqrt
  "abs(1, 2)"                        error at 0: abs takes 1 argument
  "max()"                            error at 4: expected a number, name, - or ( but found ')'
  "1 $ 2"                            error at 2: unexpected character '$'
  "99999999999999999999"             error at 0: number too big
  "--3"                              (-(-3)) = 3
  "+3"                               error at 0: expected a number, name, - or ( but found '+'
  "a(1)"                             error at 0: unknown function a
demo: Pratt = Levels on 38 of 38
fuzz: 3,000 worlds, 12,000 expressions (6,792 values, 2,951 evaluation errors, 2,257 syntax errors); Pratt and Levels differ on 0
planted bugs (expressions of 12,000 where Pratt now differs from Levels, plus demo lines):
  POW_LEFT_ASSOC       fuzz    86, demo  1 -> caught
  UNARY_OVER_POW       fuzz   194, demo  1 -> caught
  MINUS_RIGHT_ASSOC    fuzz   562, demo  1 -> caught
  DIV_FLOOR            fuzz   112, demo  2 -> caught
  MOD_FLOOR            fuzz   134, demo  2 -> caught
  NO_OVERFLOW_CHECK    fuzz   604, demo  3 -> caught
  MIN_DIV_MINUS_ONE    fuzz     0, demo  1 -> caught
  RIGHT_FIRST          fuzz   441, demo  1 -> caught
  TRAILING_IGNORED     fuzz   286, demo  2 -> caught
  ABS_PLAIN            fuzz    10, demo  1 -> caught
  ERROR_POS_END        fuzz   488, demo  2 -> caught
11/11 planted bugs caught
```

**The independent Python check** (`xcheck.py`, run on the dump of the 12,000 expressions) uses Python's own parser as a third parser:

```python
# Independent check: parse every dumped expression with Python's own parser (ast, '^' turned into '**'), keep only the
# arithmetic subset, print the tree in the same bracketed form, evaluate with Java's long rules on big integers, and compare
# with what the Java Pratt parser said. Positions are not compared (Python's offsets point at operands, not operators).
import ast, re, sys
LO, HI = -2 ** 63, 2 ** 63 - 1
class Bad(Exception): pass
class Err(Exception): pass
OPS = {ast.Add: '+', ast.Sub: '-', ast.Mult: '*', ast.Div: '/', ast.Mod: '%', ast.Pow: '^'}
def check(n):                                        # the subset the calculator accepts
    if isinstance(n, ast.Constant): 
        if type(n.value) is not int or n.value > HI: raise Bad
    elif isinstance(n, ast.Name): pass
    elif isinstance(n, ast.UnaryOp):
        if not isinstance(n.op, ast.USub): raise Bad
        check(n.operand)
    elif isinstance(n, ast.BinOp):
        if type(n.op) not in OPS: raise Bad
        check(n.left); check(n.right)
    elif isinstance(n, ast.Call):
        if not isinstance(n.func, ast.Name) or n.func.id not in ('abs', 'min', 'max') or n.keywords or not n.args: raise Bad
        if n.func.id == 'abs' and len(n.args) != 1: raise Bad
        for a in n.args: check(a)
    else: raise Bad
def show(n):
    if isinstance(n, ast.Constant): return str(n.value)
    if isinstance(n, ast.Name): return n.id
    if isinstance(n, ast.UnaryOp): return f'(-{show(n.operand)})'
    if isinstance(n, ast.BinOp): return f'({show(n.left)} {OPS[type(n.op)]} {show(n.right)})'
    return n.func.id + '(' + ', '.join(show(a) for a in n.args) + ')'
def fit(v):
    if not LO <= v <= HI: raise Err('overflow')
    return v
def ev(n, env):
    if isinstance(n, ast.Constant): return n.value
    if isinstance(n, ast.Name):
        if n.id not in env: raise Err('unknown variable ' + n.id)
        return env[n.id]
    if isinstance(n, ast.UnaryOp): return fit(-ev(n.operand, env))
    if isinstance(n, ast.Call):
        a = [ev(x, env) for x in n.args]
        return fit(abs(a[0])) if n.func.id == 'abs' else (min(a) if n.func.id == 'min' else max(a))
    l, r = ev(n.left, env), ev(n.right, env); op = type(n.op)
    if op in (ast.Div, ast.Mod) and r == 0: raise Err('division by zero')
    if op is ast.Add: return fit(l + r)
    if op is ast.Sub: return fit(l - r)
    if op is ast.Mult: return fit(l * r)
    q = abs(l) // abs(r) * (1 if (l < 0) == (r < 0) else -1) if op in (ast.Div, ast.Mod) else None   # Java: round toward zero
    if op is ast.Div: return fit(q)
    if op is ast.Mod: return l - r * q
    if r < 0: raise Err('negative exponent')
    if abs(l) > 1 and r > 64: raise Err('overflow')
    return fit(l ** r)
def env_of(s): return {k: int(v) for k, v in re.findall(r'(\w+)=(-?\d+)', s)}
n = same = syn = 0
for line in open(sys.argv[1]):
    expr, env, got = line.rstrip('\n').split('\t'); n += 1
    text = re.sub(r'\b0+(\d)', r'\1', expr).replace('^', '**').strip()   # Java reads 07 as 7 and skips leading spaces; Python refuses both
    try:
        t = ast.parse(text, mode='eval').body; check(t)
        try: want = show(t) + ' = ' + str(ev(t, env_of(env)))
        except Err as e: want = show(t) + ' -> error: ' + str(e)
        got2 = re.sub(r' -> error at \d+: ', ' -> error: ', got)
    except (SyntaxError, Bad):
        want, got2 = 'rejected', ('rejected' if got.startswith('error at') else got); syn += 1
    same += want == got2
    if want != got2 and n - same < 4: print('DIFF', repr(expr), env, '| java:', got, '| python:', want)
print(f'expressions {n:,}: Python equal {same:,} (of them {syn:,} rejected by Python\'s parser or the subset rules)')
```

```text
expressions 12,000: Python equal 12,000 (of them 2,257 rejected by Python's parser or the subset rules)
```

## 8. How the built-in pieces work inside
- **`Math.addExact(a, b)`** computes `r = a + b` and throws if `((a ^ r) & (b ^ r)) < 0`: overflow happened exactly when both operands have the same sign and the result has the other sign (from memory of the JDK source; the JIT turns it into an add plus a jump on the CPU's overflow flag). `subtractExact` is the same with `(a ^ b) & (a ^ r)`.
- **`Math.multiplyExact(long, long)`** uses `Math.multiplyHigh` (the top 64 bits of the 128-bit product) or a check `r / b != a` plus the special case `MIN * -1`, depending on the JDK version (from memory). Demo: `3037000499 * 3037000499` fits (3037000499 is ⌊√MAX⌋), `3037000500 * 3037000500` does not.
- **`Math.negateExact(x)` / `absExact(x)`** throw only for `Long.MIN_VALUE`, whose positive twin does not exist. Plain `Math.abs(Long.MIN_VALUE)` returns `Long.MIN_VALUE`, a negative "absolute value" (the `ABS_PLAIN` bug).
- **`Math.divideExact(a, b)`** (JDK 18+, from memory) throws for `MIN / -1`. Plain `Long.MIN_VALUE / -1` gives `Long.MIN_VALUE` with no exception: the only division that overflows (the `MIN_DIV_MINUS_ONE` bug). `/` by 0 on `long` throws `ArithmeticException: / by zero`; the calculator checks for 0 first so it can give its own message and position.
- **`%`** never overflows: `MIN % -1 == 0`.
- **`Long.parseLong("9223372036854775808")`** throws `NumberFormatException`; this is why the literal `-9223372036854775808` cannot be written here (the lexer sees the number before the minus, as in Java source, where `-9223372036854775808L` is a special case of the compiler). Write `-9223372036854775807 - 1`.
- **`BigInteger.pow(int)`** takes an `int`; `intValue()` of a big `BigInteger` keeps only the low 32 bits (my crash in the first run). `BigInteger.divide` truncates toward zero and `remainder` takes the sign of the dividend, like `long`.
- **`sealed interface` + records + pattern `switch`** (JDK 21): the compiler checks that `eval` and `show` handle all five node kinds.

## 9. Dry run: the demo
**How `expr` decides (the whole algorithm):**
```java
Node expr(int minBp) {
    Node left = prefix(next());            // a number, a name or call, ( expr(0) ), or - expr(30)
    while (peek() is an operator) {
        int[] p = bp(op);                  // {left power, right power}
        if (p[0] < minBp) break;           // this operator binds more weakly than what called us: leave it to them
        next(); left = new Bin(op, left, expr(p[1]));
    }
    return left;
}
```
**`10 - 4 - 3`:** `expr(0)`: left = `10`. `-` has left power 10 ≥ 0: take it, parse the right with `expr(11)`. Inside: left = `4`; the next `-` has left power 10 < 11: **break**, return `4`. Now left = `(10 - 4)`. Back in the loop: `-` 10 ≥ 0: take it, `expr(11)` returns `3`. Result `((10 - 4) - 3) = 3`. If the right power were 10 (the bug), the inner call would take the second `-` too: `(10 - (4 - 3)) = 9`.

**`2 ^ 3 ^ 2`:** left = `2`; `^` 41 ≥ 0, right side `expr(40)`: left = `3`; `^` 41 ≥ 40: **take it** → `(3 ^ 2)`; so `(2 ^ (3 ^ 2)) = 512`.

**`-2 ^ 2`:** prefix `-` parses `expr(30)`: left = `2`, `^` 41 ≥ 30: take it → `(2 ^ 2)`; so `(-(2 ^ 2)) = -4`. And `-a * b`: inside `expr(30)`, `*` has 20 < 30: break, so `-` gets only `a`: `((-a) * b)`.

**`1 + 2 * 3`:** after `1`, `+` 10 ≥ 0, right `expr(11)`: left = `2`, `*` 20 ≥ 11: take → `(2 * 3)`; `END` stops. `(1 + (2 * 3)) = 7`.

**The value lines:**
| Input | What it shows |
|---|---|
| `7 / 2 = 3`, `-7 / 2 = -3`, `-7 % 3 = -1`, `7 % -3 = 1` | truncation toward zero; `%` has the sign of the left side; always `(a / b) * b + a % b == a` |
| `9223372036854775807 + 1` | error at 20 (the `+`): overflow, instead of `-9223372036854775808` |
| `-9223372036854775807 - 1` | the only way to write `Long.MIN_VALUE` |
| `x / -1` and `abs(x)` with `x = MIN` | the two hidden overflows |
| `2 ^ 62` fits, `2 ^ 63` does not | 2^63 is one more than `MAX` |
| `1 / 0 + y` | the division error wins: left first |

**The error lines:** `""` and `"1 +"` fail where an operand was expected (at `end`, position 0 and 3); `(1 + 2` at the end, missing `)`; `1 + 2)` and `2 3` at the leftover token; `max(1 2)` at `2`, where a `,` or `)` was expected; `sqrt(4)` and `a(1)` at the name (unknown functions; `a` is a variable, but `a(` is a call); `abs(1, 2)` at the name; `max()` at the `)` where an argument should be; `1 $ 2` at the `$`; `99999999999999999999` at its first digit. `--3` is fine (`-(-3)`); `+3` is an error, because this language has no unary plus.

**Fuzz:** of 12,000 random expressions, 6,792 had values, 2,951 failed while evaluating and 2,257 while parsing; Pratt and Levels differed on 0. Each planted bug changed between 0 and 604 fuzz results (0 only for `MIN_DIV_MINUS_ONE`, caught by the demo).

## 10. Sizes and speed, measured
```java
import java.util.*;

// One formula, evaluated for x = 0..999: parse once and walk the tree each time, parse every time, the BigInteger truth, and the same formula written as Java code.
public class CalcTimed {
    static final String F = "a * x ^ 2 + b * x - c / (x + 1) + max(a, b, x) - abs(x - 500) % 7";
    static long direct(long a, long b, long c, long x) { return a * x * x + b * x - c / (x + 1) + Math.max(Math.max(a, b), x) - Math.abs(x - 500) % 7; }
    public static void main(String[] args) {
        Map<String, Long> env = new HashMap<>(Map.of("a", 3L, "b", -4L, "c", 1000L, "x", 0L));
        CalcLab.Node tree = new CalcLab.Pratt(F).parse();
        System.out.println("formula: " + F);
        System.out.println("tree:    " + CalcLab.show(tree));
        boolean same = true; long check = 0;
        for (long x = 0; x < 1000; x++) { env.put("x", x); long v = CalcLab.eval(tree, env); check += v;
            same &= v == direct(3, -4, 1000, x) && v == CalcLab.new_eval(F, env) && CalcLab.truth(F, env).endsWith(" = " + v); }
        System.out.printf("x = 0..999: tree walk = parse-every-time = BigInteger truth = Java code on all 1,000: %b (sum %,d)%n", same, check);
        String[] names = {"parse once, walk the tree", "parse + walk every time", "Levels + BigInteger (truth)", "the formula as Java code"};
        double[][] ns = new double[4][5]; long sink = 0;
        for (int round = 0; round < 5; round++)
            for (int k = 0; k < 4; k++) {
                int n = k == 2 ? 100_000 : 400_000; long t0 = System.nanoTime();
                for (int i = 0; i < n; i++) { long x = i % 1000; env.put("x", x);
                    sink += switch (k) { case 0 -> CalcLab.eval(tree, env); case 1 -> CalcLab.new_eval(F, env); case 2 -> CalcLab.truth(F, env).length(); default -> direct(3, -4, 1000, x); }; }
                ns[k][round] = (System.nanoTime() - t0) / (double) n;
            }
        for (int k = 0; k < 4; k++) { double[] m = Arrays.copyOfRange(ns[k], 2, 5); Arrays.sort(m); System.out.printf("%-30s %,9.1f ns per evaluation (median of rounds 3-5)%n", names[k] + ":", m[1]); }
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
formula: a * x ^ 2 + b * x - c / (x + 1) + max(a, b, x) - abs(x - 500) % 7
tree:    (((((a * (x ^ 2)) + (b * x)) - (c / (x + 1))) + max(a, b, x)) - (abs((x - 500)) % 7))
x = 0..999: tree walk = parse-every-time = BigInteger truth = Java code on all 1,000: true (sum 996,991,946)
parse once, walk the tree:         136.4 ns per evaluation (median of rounds 3-5)
parse + walk every time:         1,130.6 ns per evaluation (median of rounds 3-5)
Levels + BigInteger (truth):     2,145.9 ns per evaluation (median of rounds 3-5)
the formula as Java code:            9.5 ns per evaluation (median of rounds 3-5)
```

Over 7 runs (6 plus the pasted one):
- **Parse once, walk the tree:** 136–148 ns per evaluation: 11 operator nodes and 2 calls, a `HashMap` lookup per variable, an exact method per step.
- **Parse every time:** 1,131–1,257 ns, about 7.9 to 8.9 times the tree walk: lexing creates a token list and strings, parsing creates nodes. Cache the tree when the same formula runs on many rows.
- **Levels + `BigInteger`:** 2,144–2,347 ns: every step allocates a new `BigInteger` and the result becomes a string; fine as a checker, too slow as the product.
- **The formula written as Java code:** 9.5–10.1 ns, about 14 to 15 times faster than the tree walk, because the JIT compiles it into a few machine instructions. To get near that for a hot formula, compile the tree to bytecode or to a chain of lambdas (section 11).

## 11. Extensibility: likely follow-ups
- **Decimals:** use `BigDecimal` with a fixed scale and `RoundingMode.HALF_EVEN` for money; a `double` gives `0.1 + 0.2 = 0.30000000000000004`.
- **Comparisons and `&&`, `||`, `? :`:** new rows in the table: `||` 1/2, `&&` 3/4, `== !=` 5/6, `< <= > >=` 7/8, `? :` a right-associative mixfix handled in the infix loop (from memory of common tables). `&&` and `||` must skip the right side when the left decides (short circuit).
- **Postfix operators** (`5!`): a third table, checked in the loop before infix operators.
- **User functions:** a registry `name → (arity, Function<long[], Long>)` instead of the fixed `ARITY` map.
- **Variables and assignment** (`x = 3`): `=` as right-associative with the lowest power; the left side must be a `Var`, which is a check on the tree.
- **Deep nesting:** `((((…))))` 100,000 deep overflows the Java stack; count the depth in `expr` and fail at, say, 1,000 with a position.
- **Speed:** turn the tree into nested lambdas once (`LongSupplier`-like objects), or generate bytecode; constant-fold `2 * 3` to `6` at parse time.
- **Spreadsheets:** cells as variables, a dependency graph, re-evaluation in topological order, cycle detection (LLD day 27 is the spreadsheet).
- **Thread safety:** the tree is immutable, so many threads can evaluate it at once with their own variable maps.

## 12. Common mistakes
| Mistake | What goes wrong | Fix |
|---|---|---|
| Same left and right power for `+ -` | `10 - 4 - 3 = 9` | right = left + 1 |
| `^` left-associative | `2 ^ 3 ^ 2 = 64` | right = left − 1 |
| Unary minus binds tighter than `^` | `-2 ^ 2 = 4`, unlike maths and Python | unary power between `*` and `^` |
| Plain `+ - *` on `long` | silent wrap: `MAX + 1` becomes a huge negative number | `Math.addExact` etc. |
| Forgetting `MIN / -1` and `abs(MIN)` | the two overflows that `/` and `Math.abs` do not report | `divideExact`, `absExact` |
| Floor vs truncation mixed up | `-7 / 2` differs between languages | pick one, test negatives |
| Not checking for leftover tokens | `2 3` returns 2 | require `END` |
| Positions of the end of tokens, or no positions | users cannot find the error | the first character of the token |
| `BigInteger.pow(r.intValue())` | huge `r` turns negative and throws | handle bases 0, 1, −1 and cap `r` first |
| Using `eval` of a scripting engine | code injection and odd semantics | your own small parser |
| Recursion without a depth limit | `StackOverflowError` on hostile input | count depth |

## 13. Every-corner checklist
- [ ] Empty input, only spaces, a lone operator: "expected a number, name, - or ( but found …".
- [ ] `(1 + 2` missing `)`; `1 + 2)` and `2 3` leftover tokens; `max(1 2)` missing comma.
- [ ] `max()`, `abs(1, 2)`, `sqrt(4)`, `a(1)`: argument and function checks.
- [ ] `$`, `@` and other characters; numbers above `MAX`; leading zeros (`07` is 7).
- [ ] `10 - 4 - 3`, `2 ^ 3 ^ 2`, `-2 ^ 2`, `(-2) ^ 2`, `-a * b`, `2 ^ -1`, `--3`, `+3`.
- [ ] `-7 / 2`, `-7 % 3`, `7 % -3`; division and remainder by 0.
- [ ] `MAX + 1`, `MIN - 1`, `MIN / -1`, `abs(MIN)`, `-MIN`, `3037000500 * 3037000500`, `2 ^ 63`, `0 ^ 0 = 1`, `1 ^ MAX`, `(-1) ^ MAX`.
- [ ] Unknown variable; the first error from the left wins.
- [ ] The tree is reused across many evaluations; a variable map per evaluation.

## 14. Interview questions with answers
1. **What is the difference between precedence and associativity?** Precedence decides between different operators (`*` before `+`); associativity decides between equal ones (`-` groups left, `^` right).
2. **How does a Pratt parser encode both?** Each operator has a left and a right binding power. The loop takes an operator only if its left power ≥ the current minimum; its right side is parsed with its right power. Right > left gives left-associativity; right < left gives right-associativity; bigger numbers mean tighter binding.
3. **Where does unary minus go, and why?** It parses its operand with a power between `*` and `^`, so `-a * b` is `(-a) * b` and `-2 ^ 2` is `-(2 ^ 2)`, as in maths and Python.
4. **Pratt or recursive descent?** Both are top-down and linear. Recursive descent mirrors the grammar and is easy to read for few levels; Pratt keeps precedence in a table, so many levels and new operators are cheap. They produce the same trees here on 12,000 random inputs.
5. **Why not the shunting-yard algorithm?** It works too (two stacks, Dijkstra, from memory), but unary minus, functions with many arguments and good error messages need extra bookkeeping; Pratt handles them in the recursion.
6. **How do you avoid silent overflow?** `Math.addExact`, `subtractExact`, `multiplyExact`, `negateExact`, `absExact`, `divideExact`, and a square-and-multiply power with exact steps, all turning `ArithmeticException` into an error with a position.
7. **Which `long` operations overflow without being obvious?** `MIN / -1`, `abs(MIN)` and `-MIN` all give `MIN`.
8. **Why keep positions in tree nodes?** Evaluation errors (overflow, division by zero) happen after parsing; the node remembers where its operator was.
9. **Parse once or every time?** Once: here a cached tree evaluates about 7.9 to 8.9 times faster than parsing again.
10. **How would you test it?** Table tests for every precedence pair and every error, then random expressions against an independent implementation (here a second parser plus `BigInteger`, and Python's parser), plus planted bugs to prove the tests can fail.

## 15. Scenario-based questions
1. **"A pricing rule `base - discount - coupon` charges too much."** The parser groups `-` from the right: `base - (discount - coupon)`. Fix the binding powers to left 10 / right 11 and add the test `10 - 4 - 3 = 3`.
2. **"A big order's total came out negative."** Plain `long` arithmetic wrapped around. Use exact methods and return an overflow error, or switch to `BigDecimal` for money.
3. **"The formula bar says 'error' with no hint."** Carry positions on tokens and nodes and print `error at P: message`; the UI can underline from `P`.
4. **"Reports with 1 million rows are slow."** The formula is parsed per row; parse once, cache by text, evaluate the tree per row (measured: 7.9 to 8.9 times faster), or compile hot formulas.
5. **"A user pasted 50,000 opening brackets and the server crashed."** `StackOverflowError` from recursion; limit the nesting depth and the input length.
6. **"Finance says `-7 / 2` should be `-4`."** That is floor division; Java truncates. Agree on the rule, document it, and use `Math.floorDiv`/`floorMod` if floor is wanted.

## 16. Quick revision
- Lex into tokens with positions; parse to a tree; evaluate the tree many times.
- `expr(minBp)`: one operand, then take operators whose left power ≥ minBp; the right side uses the right power.
- `+ -` 10/11, `* / %` 20/21, unary 30, `^` 41/40: left-associative means right power bigger.
- Exact methods for every step; `MIN / -1`, `abs(MIN)`, `-MIN` are the hidden overflows.
- `/` and `%` truncate toward zero in Java; the first error from the left, with its position.

**Practice:** [day-115-practice-problems.md](day-115-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: a lexer with positions, the binding-power parser printing bracketed trees, exact arithmetic with errors, truncating vs floor division, an error-position checker, and a parse-once evaluator over many rows.
