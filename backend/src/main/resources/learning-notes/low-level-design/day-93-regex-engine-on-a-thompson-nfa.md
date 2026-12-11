# Day 93: Design a Regex Engine on a Thompson NFA (parse the pattern into a tree, build a small machine of states with Thompson's construction, and run it on the text by keeping the **set** of states you could be in, so the time is pattern size × text length, never exponential; compared with a backtracking matcher that tries one path at a time)

**Goal:**
- Design a tiny **regular-expression engine**: `matches(pattern, text)` says whether the whole text matches. Syntax: letters, `.` (any character), classes `[abc]` and `[a-c]`, `*` (zero or more), `+` (one or more), `?` (zero or one), `|` (or) and groups `( )`.
- Get the details right:
  - **Parsing with the right precedence:** repetition binds tightest, then concatenation, then `|`; `ab|cd` is `(ab)|(cd)`, not `a(b|c)d`.
  - **Thompson's construction:** each piece of the pattern becomes a **fragment** with one start state and a list of **dangling arrows**; joining fragments means pointing the dangling arrows of one at the start of the next.
  - **The simulation:** start with the set of states reachable from the start by empty arrows; for each character, move every state that accepts it and take the empty-arrow closure again; match if the final set holds the match state. A state goes into a set at most once per step.
  - **The backtracker** walks the same tree depth-first and retries alternatives on failure; it's what `java.util.regex` and most libraries do, and it can take exponential time.
- Know what interviewers probe: NFA vs DFA vs backtracking, why some regexes hang servers (ReDoS), what backtracking buys (backreferences, lazy quantifiers), full match against search, and complexity.
- Ready for: "Implement regex matching with `.` and `*`" (LeetCode 10), "Design a regex engine", "Why did our service hang on one input?", "How does grep stay fast?", "What's the difference between an NFA and a DFA?".

**Run:** `javac RegexLab.java && java RegexLab` on JDK 21 (about 2.5 s: 12 tests, 2,000 random patterns with 10 texts each against `java.util.regex`, and 12 planted bugs against both). The timed part uses the lab's classes: `javac RegexLab.java RegexTimed.java && java RegexTimed` (about 1 s; its times change on every run, its step counts don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about grep, RE2, Go, Rust, Perl, PCRE, Ken Thompson's 1968 paper and the 2019 Cloudflare outage is as I know it.
- `RegexLab` printed the same output on 6 runs (md5 `b7f0b208`), and the pasted output is a 7th. All 12 tests passed, all 12 planted bugs failed at least one test, and the real design agreed with `java.util.regex` on all 2,000 random patterns.
- **The checks:**
  - **Every expectation in the 12 tests is also checked against `Pattern.matches`** before it is used, so a wrong expectation stops the program instead of passing silently.
  - **Each random pattern** is built from `a`, `b`, `c`, `.`, four classes, groups up to two levels deep, `*`, `+`, `?` and `|`; it gets 10 texts: 5 generated from the pattern itself (so about half the texts match) and 5 random strings of up to 7 letters. The NFA and the backtracker must give the same answer as `java.util.regex` on every text; 20,000 texts were compared.
  - **A planted bug's count** is the number of patterns (of 2,000) where at least one text gets a different answer. A crash or a runaway state list counts as a wrong answer.
- `RegexTimed` checks that all three engines agree on every timed input. Times are ranges over 7 runs (6 before the build plus the one pasted); step counts are the same on every run.
- **What I simplified, on purpose:** no backreferences, anchors, counted repetition `{m,n}`, lazy quantifiers, captures or Unicode classes; whole-text matching only (section 11 covers search and captures); characters below 128.
- **Things I changed after a run:** none in `RegexLab`; the tests passed and the counts are from the first run. `RegexTimed`'s `(a|aa)*b` rows surprised me: `java.util.regex` stayed under a millisecond while my backtracker grew like Fibonacci. I checked separately that it stays fast at n = 160 (0.4 ms), so it has a shortcut for this shape; as I understand it, newer JDKs remember positions where a repeated group already failed, but I didn't read the source. The text says so instead of claiming Java is always exponential.
- **What the runs showed:**
  - **The NFA is small and linear:** at most 38 states for the random patterns, 3.17 state visits per character on average.
  - **`a?ⁿaⁿ` on `aⁿ` at n = 22:** the NFA visited 782 states in 0.09–0.15 ms; my backtracker took 58,720,296 steps (173–218 ms) and `java.util.regex` 72–87 ms, both about 20 times slower every 4 more letters.
  - **`(a|aa)*b` on 28 a's:** my backtracker 7,563,381 steps (61–96 ms), the NFA 173 visits; `java.util.regex` 0.1–0.3 ms (the shortcut above).
  - **Ordinary pattern, ordinary text:** `java.util.regex` 104–116 million characters a second against my NFA's 23.0–26.0: on easy inputs a tuned backtracker wins by 4.4–4.7 times.
- It builds on Day 45 (search autocomplete on a trie), Day 88 (HTTP router on a radix tree) and Day 89 (keyword filter on Aho-Corasick, another automaton that reads text once). Backend Day 38 (regular expressions in Java) and Backend Day 75 (how regex engines work) cover using `java.util.regex` and its backtracking from the library side; this day designs an engine from scratch.

---

## 1. Words you need today
> **In one line:** pattern, literal, class, quantifier, alternation, precedence, syntax tree, automaton, state, NFA, DFA, empty (ε) arrow, fragment, dangling arrow, closure, state set, backtracking, full match, ReDoS.
>
> **Picture:** a board game. The pattern is the board: squares are states, arrows say "move here if you read this letter", and some arrows are free moves. A backtracker plays with one token and, when stuck, goes back to the last fork. The Thompson simulation puts a token on every square you could be on, and moves them all together, one letter at a time.

- **Pattern:** the regular expression, for example `(a|b)*c`. **Literal:** a character that matches itself. **Class:** `[abc]` or `[a-c]`, one character from a set; a **range** `a-c` includes both ends. **`.`:** any character.
- **Quantifier:** `*` zero or more, `+` one or more, `?` zero or one, applied to the atom just before it.
- **Alternation:** `x|y`, either side. **Concatenation:** `xy`, x then y.
- **Precedence:** the order operators bind: quantifiers first, then concatenation, then `|`.
- **Syntax tree (AST):** the pattern as a tree of nodes: `LIT`, `CAT`, `ALT`, `STAR`, `PLUS`, `QUEST`, `EMPTY`.
- **Automaton:** a machine of **states** and arrows. **NFA** (nondeterministic finite automaton): from one state, a letter can lead to several states, and **ε-arrows** (empty arrows) move without reading anything. **DFA** (deterministic): exactly one next state per letter, no ε-arrows.
- **Thompson's construction:** the recipe (Ken Thompson, 1968) that turns each tree node into an NFA **fragment**: a start state plus a list of **dangling arrows** that will be connected to whatever comes next.
- **States here:** `CHAR` (reads one character from a set, one arrow out), `SPLIT` (two ε-arrows `out` and `out1`, no character) and `MATCH`.
- **Closure:** all states reachable from a state by ε-arrows alone. **State set (list):** the states the machine could be in after reading a prefix of the text.
- **Backtracking:** trying one alternative and going back to try another on failure, depth-first.
- **Full match:** the whole text must match (`Pattern.matches`); **search** finds a match anywhere (`Matcher.find`).
- **ReDoS (regular-expression denial of service):** an input that makes a backtracking engine run for seconds or hours.

## 2. Requirements
> **In one line:** parse, compile, answer full matches correctly in time proportional to pattern × text.
>
> **Picture:** the game's rule book.

- **Functional:** `new Nfa(pattern)` (throws `IllegalArgumentException` for bad syntax); `boolean matches(text)`.
- **Guarantees (each pinned by a test):**
  - **Whole text only:** `abc` matches `abc`, not `ab`, `abcd`, `aabc` (test 1).
  - **Star includes empty** and loops (test 2); **plus needs one** (test 3); **`?` takes at most one** (test 4).
  - **`|` binds loosest:** `ab|cd` doesn't match `ad`, `abd` or `acd` (test 5).
  - **Ranges include both ends** (test 6); **every exit of a group is connected** to what follows (test 7).
  - **A star of something that can be empty terminates:** `(a*)*` (test 8); `.` matches any character (test 9).
  - **Groups repeat as units** (tests 10–12).
- **Performance:** O(m) states for a pattern of length m; O(m × n) time for a text of length n; O(m) memory.
- **Not required today:** search, captures, backreferences, anchors, `{m,n}`, lazy quantifiers, Unicode.

## 3. Entities and responsibilities
> **In one line:** a parser, a tree, a compiler of fragments, an NFA with a simulator, and a backtracker for comparison.
>
> **Picture:** the rule book, the board, the tokens, and a second player with one token.

- **`Parser`:** recursive descent, one method per precedence level: `alt` → `cat` → `repeat` → `atom`.
- **`Node`:** a record `(kind, set, a, b)`; `set` is a `boolean[128]` for `LIT`.
- **`State`, `Hole`, `Frag`:** a state; a dangling arrow (state + which arrow); a fragment (start + holes).
- **`Nfa`:** builds the fragments, patches the last holes to `MATCH`, runs `matches` with two lists and a generation counter (`listGen`).
- **`Back`:** the backtracker over the same tree.
- **Test machinery:** `TESTS` (12 hand tests), `randomFails` (2,000 random patterns), `BUGS` (12 planted bugs).

## 4. The flow
> **In one line:** parse into a tree; build fragments bottom-up; then step a set of states across the text.
>
> **Picture:** draw the board from the rules, then move all tokens together.

1. **Parse:** `alt` reads `cat ('|' cat)*`; `cat` reads `repeat` until `|`, `)` or the end (nothing read = `EMPTY`); `repeat` reads an `atom` and any `*`, `+`, `?` after it; `atom` is a group, `.`, a class or a literal.
2. **Build (Thompson):**
   - `LIT`: one `CHAR` state; its `out` is the hole.
   - `CAT(a, b)`: patch every hole of a to b's start; holes = b's holes.
   - `ALT(a, b)`: a `SPLIT` with `out = a.start`, `out1 = b.start`; holes = a's + b's.
   - `STAR(a)`: a `SPLIT` s with `out = a.start`; patch a's holes back to s; start = s, hole = `s.out1`.
   - `PLUS(a)`: like star, but start = `a.start` (a must run once).
   - `QUEST(a)`: a `SPLIT` with `out = a.start`; holes = a's holes + `s.out1`.
   - `EMPTY`: a `SPLIT` whose two arrows are both holes.
   - Finally patch the whole pattern's holes to a new `MATCH` state.
3. **Run:** `listGen++`; `add(cur, start)`. For each character c: `listGen++`; for each `CHAR` state in `cur` whose set has c, `add(next, state.out)`; `cur = next`. Answer: does `cur` contain `MATCH`?
4. **`add(list, s)`:** if s is null or `s.lastList == listGen`, stop; else set `lastList`, and if s is a `SPLIT` add both arrows, otherwise append s.

## 5. APIs
> **In one line:** compile once, match many times.
>
> **Picture:** print the board once, play many games on it.

- `Nfa(String pattern)`: `IllegalArgumentException` with the position for `)` without `(`, a missing `)` or `]`, or a quantifier with nothing before it.
- `boolean matches(String text)`: full match. Not thread-safe: it writes `lastList` in the states (a real engine keeps that per match, or uses a sparse set per thread).
- `int states`, `int steps`: size and work counters for tests and timing.
- `Back(String pattern).matches(text)`: the backtracker, same answers, different cost.

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random patterns where an answer changed (of 2,000).
>
> **Picture:** the board-game rule card.

1. **Never add a state to a list twice in one step** (the `lastList` check). Without it, a loop of ε-arrows such as `(a*)*` recurses forever, and other patterns build huge lists (1 test, 88 patterns).
2. **A star loops back:** patch the inner fragment's holes to the star's `SPLIT`. Forgetting it turns `*` into `?` (5 tests, 551).
3. **A plus starts at its inner fragment,** not at the `SPLIT`, or `a+` matches the empty text (2 tests, 395).
4. **A `?` doesn't loop:** its inner holes go forward, not back to the split (1 test, 203).
5. **An alternation keeps both branches** (3 tests, 628).
6. **`|` binds loosest:** parse it in `alt`, above concatenation (1 test, 569 random patterns, because many have a `|`).
7. **A range includes both ends** (1 test, 976).
8. **Take the closure of the start state** before reading anything; otherwise any pattern that starts with a `SPLIT` (a star, a `?`, an alternation) never matches (7 tests, 1,068).
9. **Match only at the end of the text.** Accepting `MATCH` part-way turns full match into prefix match (6 tests, 1,320).
10. **Start every step with an empty list.** Keeping the old states lets them match letters later (9 tests, 1,636).
11. **Bump the generation every step.** Without it, a state added in the previous step can't be added again, so loops stop after one turn (8 tests, 1,559).
12. **Patch every dangling arrow** when concatenating: a group like `(a|b)` has two (3 tests, 485).

**Where this engine loses, by design:**
- **On easy inputs it's slower than a tuned backtracker** (`java.util.regex` 4.4–4.7 times faster on an ordinary pattern here): it pays for list handling at every character even when only one path is alive.
- **It can't do backreferences** (`(a+)\1`): matching them is NP-hard in general, so no automaton handles them.
- **Captures need more state per thread** (section 11), and a DFA cache is what makes engines like RE2 fast in practice.

## 7. The full program
> **In one line:** parser, Thompson compiler, simulator, backtracker, tests, random checks and planted bugs, in one file.
>
> **Picture:** the rule book, the board, both players and the referee.

```java
import java.util.*;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

public class RegexLab {                                                         // LLD Day 93: a regex engine on a Thompson NFA, checked against a backtracking matcher and java.util.regex
    static final Set<String> BUGS = new HashSet<>();                            // planted bugs: each name turns one rule off in the NFA engine
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- the syntax tree: the parser builds it, the NFA compiler and the backtracker both read it ----------
    static final int LIT = 0, CAT = 1, ALT = 2, STAR = 3, PLUS = 4, QUEST = 5, EMPTY = 6;
    record Node(int kind, boolean[] set, Node a, Node b) {}
    static final class Parser {
        final String p; int pos; final boolean withBugs;
        Parser(String p, boolean withBugs) { this.p = p; this.withBugs = withBugs; }
        boolean b(String name) { return withBugs && bug(name); }
        Node parse() { Node n = alt(); if (pos != p.length()) throw new IllegalArgumentException("unexpected '" + p.charAt(pos) + "' at " + pos); return n; }
        Node alt() {
            Node n = cat();
            while (pos < p.length() && p.charAt(pos) == '|') { pos++; n = new Node(ALT, null, n, cat()); }
            return n;
        }
        Node cat() {
            Node n = null;
            while (pos < p.length() && p.charAt(pos) != '|' && p.charAt(pos) != ')') {
                Node r = repeat();
                if (b("PRECEDENCE") && pos < p.length() && p.charAt(pos) == '|') { pos++; r = new Node(ALT, null, r, repeat()); }   // bug: | binds tighter than concatenation
                n = n == null ? r : new Node(CAT, null, n, r);
            }
            return n == null ? new Node(EMPTY, null, null, null) : n;
        }
        Node repeat() {
            Node n = atom();
            while (pos < p.length() && "*+?".indexOf(p.charAt(pos)) >= 0) { char c = p.charAt(pos++); n = new Node(c == '*' ? STAR : c == '+' ? PLUS : QUEST, null, n, null); }
            return n;
        }
        Node atom() {
            if (pos >= p.length()) throw new IllegalArgumentException("missing atom at " + pos);
            char c = p.charAt(pos++); boolean[] set = new boolean[128];
            switch (c) {
                case '(' -> { Node n = alt(); if (pos >= p.length() || p.charAt(pos) != ')') throw new IllegalArgumentException("missing ) at " + pos); pos++; return n; }
                case '.' -> { for (int i = 32; i < 127; i++) set[i] = true; }
                case '[' -> {
                    while (pos < p.length() && p.charAt(pos) != ']') {
                        char lo = p.charAt(pos++), hi = lo;
                        if (pos + 1 < p.length() && p.charAt(pos) == '-' && p.charAt(pos + 1) != ']') { hi = p.charAt(pos + 1); pos += 2; }
                        for (char x = lo; b("RANGEEXCL") && hi > lo ? x < hi : x <= hi; x++) set[x] = true;   // a range includes both ends
                    }
                    if (pos >= p.length()) throw new IllegalArgumentException("missing ]"); pos++;
                }
                case '*', '+', '?', ')', '|' -> throw new IllegalArgumentException("unexpected '" + c + "' at " + (pos - 1));
                default -> set[c] = true;
            }
            return new Node(LIT, set, null, null);
        }
    }

    // ---------- Thompson's construction: one fragment per node, dangling arrows patched later ----------
    static final int CHAR = 0, SPLIT = 1, MATCH = 2;
    static final class State { final int type; final boolean[] set; State out, out1; int lastList = -1; final int id; State(int type, boolean[] set, int id) { this.type = type; this.set = set; this.id = id; } }
    record Hole(State s, boolean second) {}                                     // an arrow not yet pointing anywhere: s.out (or s.out1)
    record Frag(State start, List<Hole> holes) {}
    static final class Nfa {
        final State start; int states, listGen, steps;
        Nfa(String pattern) { Frag f = build(new Parser(pattern, true).parse()); State m = new State(MATCH, null, states++); patch(f.holes(), m); start = f.start(); }
        State st(int type, boolean[] set) { return new State(type, set, states++); }
        static void patch(List<Hole> hs, State to) { for (Hole h : hs) { if (h.second()) h.s().out1 = to; else h.s().out = to; } }
        static List<Hole> join(List<Hole> a, List<Hole> b) { List<Hole> r = new ArrayList<>(a); r.addAll(b); return r; }
        Frag build(Node n) {
            switch (n.kind()) {
                case LIT -> { State s = st(CHAR, n.set()); return new Frag(s, List.of(new Hole(s, false))); }
                case EMPTY -> { State s = st(SPLIT, null); return new Frag(s, List.of(new Hole(s, false), new Hole(s, true))); }   // an epsilon: both arrows go to whatever follows
                case CAT -> {
                    Frag a = build(n.a()), b = build(n.b());
                    patch(bug("PATCHFIRST") ? a.holes().subList(0, 1) : a.holes(), b.start());   // every dangling arrow of a goes to b
                    return new Frag(a.start(), b.holes());
                }
                case ALT -> { Frag a = build(n.a()), b = build(n.b()); State s = st(SPLIT, null); s.out = a.start(); s.out1 = bug("ALTLEFT") ? null : b.start(); return new Frag(s, join(a.holes(), b.holes())); }
                case STAR -> {
                    Frag a = build(n.a()); State s = st(SPLIT, null); s.out = a.start();
                    if (bug("STARNOLOOP")) return new Frag(s, join(a.holes(), List.of(new Hole(s, true))));   // bug: never loops back, so * acts like ?
                    patch(a.holes(), s); return new Frag(s, List.of(new Hole(s, true)));
                }
                case PLUS -> { Frag a = build(n.a()); State s = st(SPLIT, null); s.out = a.start(); patch(a.holes(), s); return new Frag(bug("PLUSASSTAR") ? s : a.start(), List.of(new Hole(s, true))); }
                default -> {                                                     // QUEST
                    Frag a = build(n.a()); State s = st(SPLIT, null); s.out = a.start();
                    if (bug("QASSTAR")) { patch(a.holes(), s); return new Frag(s, List.of(new Hole(s, true))); }
                    return new Frag(s, join(a.holes(), List.of(new Hole(s, true))));
                }
            }
        }
        void add(List<State> l, State s) {                                      // add s and everything reachable from it by empty arrows
            if (s == null) return;
            if (!bug("NODEDUP") && s.lastList == listGen) return;               // already in this step's list
            if (l.size() > 100_000) throw new IllegalStateException("state list blew up");
            s.lastList = listGen; steps++;
            if (s.type == SPLIT) { add(l, s.out); add(l, s.out1); } else l.add(s);
        }
        boolean matches(String text) {
            List<State> cur = new ArrayList<>(); listGen++;
            if (bug("STARTCLOSURE")) { if (start.type == SPLIT) { start.lastList = listGen; } else cur.add(start); } else add(cur, start);
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (bug("MATCHANY") && hasMatch(cur)) return true;              // bug: a match before the end counts
                if (!bug("LISTIDONCE")) listGen++;                              // a new list: every state may be added again
                List<State> next = bug("NOCLEAR") ? new ArrayList<>(cur) : new ArrayList<>();
                for (State s : cur) if (s.type == CHAR && c < 128 && s.set[c]) add(next, s.out);
                cur = next;
            }
            return hasMatch(cur);
        }
        static boolean hasMatch(List<State> l) { for (State s : l) if (s.type == MATCH) return true; return false; }
        String listString(List<State> l) { StringJoiner j = new StringJoiner(",", "{", "}"); for (State s : l) j.add(s.type == MATCH ? "M" : String.valueOf(s.id)); return j.toString(); }
        List<String> trace(String text) {                                       // the state list before each character and at the end (for the dry run)
            List<String> out = new ArrayList<>(); List<State> cur = new ArrayList<>(); listGen++; add(cur, start); out.add("start " + listString(cur));
            for (int i = 0; i < text.length(); i++) { char c = text.charAt(i); listGen++; List<State> next = new ArrayList<>(); for (State s : cur) if (s.type == CHAR && s.set[c]) add(next, s.out); cur = next; out.add("after '" + c + "' " + listString(cur)); }
            return out;
        }
    }

    // ---------- the backtracker: tries one path at a time, in continuation style ----------
    static final class Back {
        final Node root; long steps; String t;
        Back(String pattern) { root = new Parser(pattern, false).parse(); }
        boolean matches(String text) { t = text; return m(root, 0, j -> j == t.length()); }
        boolean m(Node n, int i, IntPredicate k) {
            steps++;
            return switch (n.kind()) {
                case LIT -> i < t.length() && t.charAt(i) < 128 && n.set()[t.charAt(i)] && k.test(i + 1);
                case CAT -> m(n.a(), i, j -> m(n.b(), j, k));
                case ALT -> m(n.a(), i, k) || m(n.b(), i, k);
                case STAR -> star(n.a(), i, k);
                case PLUS -> m(n.a(), i, j -> star(n.a(), j, k));
                case QUEST -> m(n.a(), i, k) || k.test(i);
                default -> k.test(i);
            };
        }
        boolean star(Node a, int i, IntPredicate k) { return m(a, i, j -> j > i && star(a, j, k)) || k.test(i); }   // an empty pass through the loop never helps, so it is refused
    }

    // ---------- random patterns and texts ----------
    static final String[] ATOMS = {"a", "b", "c", ".", "[ab]", "[a-c]", "[bc]", "[a-b]"};
    static String randPattern(Random r, int depth) {
        int parts = 1 + r.nextInt(3); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts; i++) {
            String atom = depth > 0 && r.nextInt(3) == 0 ? "(" + randPattern(r, depth - 1) + ")" : ATOMS[r.nextInt(ATOMS.length)];
            int op = r.nextInt(8); sb.append(atom).append(op == 0 ? "*" : op == 1 ? "+" : op == 2 ? "?" : "");
        }
        if (depth > 0 && r.nextInt(4) == 0) sb.append('|').append(randPattern(r, depth - 1));
        return sb.toString();
    }
    static void sample(Node n, Random r, StringBuilder sb) {                   // a random string the pattern matches
        switch (n.kind()) {
            case LIT -> { List<Character> cs = new ArrayList<>(); for (char c = 'a'; c <= 'c'; c++) if (n.set()[c]) cs.add(c); if (cs.isEmpty()) cs.add('x'); sb.append(cs.get(r.nextInt(cs.size()))); }
            case CAT -> { sample(n.a(), r, sb); sample(n.b(), r, sb); }
            case ALT -> sample(r.nextBoolean() ? n.a() : n.b(), r, sb);
            case STAR -> { for (int i = r.nextInt(3); i > 0; i--) sample(n.a(), r, sb); }
            case PLUS -> { for (int i = 1 + r.nextInt(2); i > 0; i--) sample(n.a(), r, sb); }
            case QUEST -> { if (r.nextBoolean()) sample(n.a(), r, sb); }
            default -> { }
        }
    }
    static List<String> texts(String pattern, Random r) {
        List<String> ts = new ArrayList<>(); Node n = new Parser(pattern, false).parse();
        for (int i = 0; i < 5; i++) { StringBuilder sb = new StringBuilder(); sample(n, r, sb); ts.add(sb.toString()); }
        for (int i = 0; i < 5; i++) { StringBuilder sb = new StringBuilder(); for (int k = r.nextInt(8); k > 0; k--) sb.append((char) ('a' + r.nextInt(3))); ts.add(sb.toString()); }
        return ts;
    }
    static boolean nfaSays(String p, String t) { try { return new Nfa(p).matches(t); } catch (RuntimeException | StackOverflowError e) { return !Pattern.matches(p, t); } }   // a crash counts as a wrong answer

    // ---------- the hand tests: every expectation is also checked against java.util.regex ----------
    static final String[][] TESTS = {
        {"literal, whole text only", "abc", "abc:1 ab:0 abcd:0 aabc:0 xabc:0"},
        {"star, including empty", "a*", ":1 a:1 aaa:1 ab:0"},
        {"plus needs one", "a+", ":0 a:1 aaaa:1 b:0"},
        {"optional", "ab?c", "ac:1 abc:1 abbc:0"},
        {"alternation is lowest", "ab|cd", "ab:1 cd:1 ad:0 abd:0 acd:0"},
        {"class ranges include both ends", "[a-c]+x", "abcx:1 cx:1 dx:0"},
        {"a group with two exits", "(a|b)c", "ac:1 bc:1 abc:0"},
        {"a star of a star", "(a*)*", ":1 aaa:1 b:0"},
        {"dot", "a.c", "abc:1 a.c:1 ac:0"},
        {"star of a group, then a letter", "(ab)*c", "c:1 ababc:1 abac:0 abc:1"},
        {"plus of a group with a star inside", "((a|b)*c)+", "abcac:1 c:1 abca:0 :0"},
        {"optional group, then star", "(ab)?b*", ":1 ab:1 abbb:1 bb:1 aab:0"},
    };
    static int testsFailed(StringBuilder log) {
        int failed = 0;
        for (int i = 0; i < TESTS.length; i++) {
            String p = TESTS[i][1]; boolean ok = true;
            for (String c : TESTS[i][2].split(" ")) {
                int k = c.lastIndexOf(':'); String t = c.substring(0, k); boolean want = c.charAt(k + 1) == '1';
                if (Pattern.matches(p, t) != want) throw new AssertionError("my expectation is wrong: " + p + " on " + t);
                if (nfaSays(p, t) != want) ok = false;
            }
            if (!ok) failed++;
            if (log != null) {
                String states = ""; try { states = new Nfa(p).states + " states"; } catch (RuntimeException e) { states = "?"; }
                log.append(String.format("  test %2d %-34s %-12s %-10s %s%n", i + 1, TESTS[i][0], p, states, ok ? "pass" : "FAIL"));
            }
        }
        return failed;
    }
    static int[] randomFails(int runs, boolean checkBack, long[] stats) {       // {patterns where the NFA differs from java.util.regex, where the backtracker does}
        Random r = new Random(93); int nfa = 0, back = 0;
        for (int run = 0; run < runs; run++) {
            String p = randPattern(r, 2); boolean nfaBad = false, backBad = false; Back bk = checkBack ? new Back(p) : null;
            for (String t : texts(p, r)) {
                boolean truth = Pattern.matches(p, t);
                if (nfaSays(p, t) != truth) nfaBad = true;
                if (checkBack && bk.matches(t) != truth) backBad = true;
                if (stats != null) { stats[0]++; if (truth) stats[1]++; Nfa n = new Nfa(p); n.matches(t); stats[2] += n.steps; stats[3] += t.length() + 1; stats[4] = Math.max(stats[4], n.states); }
            }
            if (nfaBad) nfa++; if (backBad) back++;
        }
        return new int[]{nfa, back};
    }

    public static void main(String[] args) {
        System.out.println("== The 12 tests (each expectation also checked against java.util.regex) ==");
        StringBuilder log = new StringBuilder(); int f = testsFailed(log); System.out.print(log); System.out.println("  " + (TESTS.length - f) + "/" + TESTS.length + " tests pass");
        System.out.println("\n== Dry run: (a|b)*c on \"abc\" (state lists; M = the match state) ==");
        Nfa d = new Nfa("(a|b)*c"); System.out.println("  " + d.states + " states; " + String.join(" | ", d.trace("abc")));
        System.out.println("\n== The real design on 2,000 random patterns, 10 texts each, against java.util.regex ==");
        long[] st = new long[5]; int[] rf = randomFails(2_000, true, st);
        System.out.printf("  NFA differs on %d of 2,000 patterns; backtracker differs on %d%n", rf[0], rf[1]);
        System.out.printf("  %,d texts compared, %,d of them matching; NFA work %.2f state visits per character (largest NFA %d states)%n", st[0], st[1], (double) st[2] / st[3], st[4]);
        System.out.println("\n== Planted bugs: tests failed, and random patterns (of 2,000) where the answer differs ==");
        String[] mutants = {"NODEDUP", "STARNOLOOP", "PLUSASSTAR", "QASSTAR", "ALTLEFT", "PRECEDENCE", "RANGEEXCL", "STARTCLOSURE", "MATCHANY", "NOCLEAR", "LISTIDONCE", "PATCHFIRST"};
        int killed = 0;
        for (String m : mutants) {
            BUGS.clear(); BUGS.add(m); int tf = testsFailed(null); int rr = randomFails(2_000, false, null)[0]; BUGS.clear();
            if (tf > 0) killed++;
            System.out.printf("  %-12s %2d tests failed, %,5d random patterns%n", m, tf, rr);
        }
        System.out.println("  " + killed + "/" + mutants.length + " planted bugs caught by the tests");
    }
}
```

Real output (JDK 21):

```text
== The 12 tests (each expectation also checked against java.util.regex) ==
  test  1 literal, whole text only           abc          4 states   pass
  test  2 star, including empty              a*           3 states   pass
  test  3 plus needs one                     a+           3 states   pass
  test  4 optional                           ab?c         5 states   pass
  test  5 alternation is lowest              ab|cd        6 states   pass
  test  6 class ranges include both ends     [a-c]+x      4 states   pass
  test  7 a group with two exits             (a|b)c       5 states   pass
  test  8 a star of a star                   (a*)*        4 states   pass
  test  9 dot                                a.c          4 states   pass
  test 10 star of a group, then a letter     (ab)*c       5 states   pass
  test 11 plus of a group with a star inside ((a|b)*c)+   7 states   pass
  test 12 optional group, then star          (ab)?b*      6 states   pass
  12/12 tests pass

== Dry run: (a|b)*c on "abc" (state lists; M = the match state) ==
  6 states; start {0,1,4} | after 'a' {0,1,4} | after 'b' {0,1,4} | after 'c' {M}

== The real design on 2,000 random patterns, 10 texts each, against java.util.regex ==
  NFA differs on 0 of 2,000 patterns; backtracker differs on 0
  20,000 texts compared, 12,294 of them matching; NFA work 3.17 state visits per character (largest NFA 38 states)

== Planted bugs: tests failed, and random patterns (of 2,000) where the answer differs ==
  NODEDUP       1 tests failed,    88 random patterns
  STARNOLOOP    5 tests failed,   551 random patterns
  PLUSASSTAR    2 tests failed,   395 random patterns
  QASSTAR       1 tests failed,   203 random patterns
  ALTLEFT       3 tests failed,   628 random patterns
  PRECEDENCE    1 tests failed,   569 random patterns
  RANGEEXCL     1 tests failed,   976 random patterns
  STARTCLOSURE  7 tests failed, 1,068 random patterns
  MATCHANY      6 tests failed, 1,320 random patterns
  NOCLEAR       9 tests failed, 1,636 random patterns
  LISTIDONCE    8 tests failed, 1,559 random patterns
  PATCHFIRST    3 tests failed,   485 random patterns
  12/12 planted bugs caught by the tests
```

## 8. How the built-in pieces work inside
> **In one line:** `java.util.regex` (a backtracker), `boolean[128]` sets, `ArrayList` as a state list, `IntPredicate` continuations, records, and `String.repeat`.
>
> **Picture:** the tools in the game box.

- **`java.util.regex.Pattern.matches(p, t)`:** compiles `p` into a tree of matcher nodes and runs it by recursive backtracking, as I know it; equivalent to `Pattern.compile(p).matcher(t).matches()`. Compiling costs O(m); matching is O(n) on simple patterns and exponential in the worst case (the a?ⁿaⁿ rows: about 20 times slower for every 4 more letters). Compile once and reuse the `Pattern`, which is immutable and thread-safe; a `Matcher` isn't thread-safe.
- **`boolean[128]` as a character set:** membership is one array read, O(1); a class costs 128 bytes. A simple equivalent for `[a-c]`:

  ```java
  boolean[] set = new boolean[128];
  for (char x = 'a'; x <= 'c'; x++) set[x] = true;   // inclusive: the planted bug RANGEEXCL uses x < 'c'
  boolean ok = c < 128 && set[c];                    // check the bound first, or a non-ASCII char throws
  ```

  Real engines use ranges or bitmaps for Unicode.
- **`ArrayList<State>` as the state list with a generation counter:** clearing a "seen" flag in every state each step would cost O(m); instead each state records the generation it was last added in, and a new step just increments the counter. Append is amortised O(1); the list never holds more than m states.
- **`IntPredicate` continuations in the backtracker:** `m(node, i, k)` means "match `node` at position i, then call `k` with the end position". Alternatives are tried with `||`, so failure in `k` falls back to the next alternative: that's the backtracking. Each lambda is a small object; recursion depth grows with the text and pattern, so very long inputs can overflow the stack (a real risk with `java.util.regex` too, as I know it).
- **Records (`Node`, `Hole`, `Frag`):** immutable value classes with generated `equals`, `hashCode` and accessors; `State` is a normal class because its arrows are patched after creation.
- **`String.repeat(n)`:** builds a string of n copies in O(n × length); used to make `a?a?…aaa…`.
- **`Pattern.compile` vs `String.matches`:** `"abc".matches(p)` compiles p every call, a common hidden cost in loops.

## 9. Dry run of four tests
> **In one line:** a build, a simulation, a star of a star, and a precedence check, step by step.
>
> **Picture:** drawing the board and moving the tokens by hand.

1. **Building `(a|b)*c`:** `a` → state 0 (`CHAR a`), `b` → state 1 (`CHAR b`); `a|b` → state 2 `SPLIT(0, 1)`, holes = 0.out, 1.out. `*` → state 3 `SPLIT(out = 2)`, patch 0.out and 1.out to 3, hole = 3.out1. `c` → state 4; concatenation patches 3.out1 to 4; the final hole 4.out goes to `MATCH` (state 5). Six states, as printed.
2. **Running it on `abc`** (the printed trace): the start is state 3; its closure follows 3 → 2 → {0, 1} and 3 → 4, so the list is {0, 1, 4}. Read `a`: only 0 accepts; its arrow goes to 3, whose closure is again {0, 1, 4}. Read `b`: only 1 accepts; again {0, 1, 4}. Read `c`: only 4 accepts; its arrow goes to `MATCH`: {M}. The text ends with M in the list: match. Each step touched at most 6 states, whatever the text length.
3. **Test 8, `(a*)*` on `aaa`:** inner star s1 = `SPLIT(out = a)`, the `a` state loops back to s1; outer star s2 = `SPLIT(out = s1)`, s1's hole (s1.out1) is patched back to s2. Closure from s2: s2 → s1 → `a` and s1 → s2 again. The second visit to s2 sees `lastList == listGen` and stops. Without that check (planted bug NODEDUP) the recursion never ends: the 1 failed test is this one, by stack overflow.
4. **Test 5, `ab|cd` on `ad`:** `alt` calls `cat` and gets `ab`, sees `|`, calls `cat` again and gets `cd`: the tree is `ALT(CAT(a, b), CAT(c, d))`, so `ad` fails. The PRECEDENCE bug lets `cat` grab the `|` between `b` and `c`, giving `a(b|c)d`, which accepts `abd` and `acd` and rejects `ab`.

## 10. NFA against backtracking, measured
> **In one line:** the NFA's work grows with pattern × text; the backtrackers' can double with each letter.
>
> **Picture:** one token that must try every fork, against a token on every square at once.

```java
import java.util.*;
import java.util.regex.Pattern;

public class RegexTimed {                                                       // LLD Day 93, timed: the NFA against backtracking (mine and java.util.regex) on bad and ordinary patterns
    static volatile boolean sink;
    static double ms(long ns) { return ns / 1e6; }
    public static void main(String[] args) {
        System.out.println("== a?^n a^n against a^n: every a? can take or skip, and only one choice matches ==");
        for (int n : new int[]{10, 14, 18, 22}) {
            String p = "a?".repeat(n) + "a".repeat(n), t = "a".repeat(n);
            RegexLab.Nfa nfa = new RegexLab.Nfa(p); RegexLab.Back bk = new RegexLab.Back(p); Pattern jp = Pattern.compile(p);
            for (int w = 0; w < 3; w++) { sink = nfa.matches(t); sink = jp.matcher(t).matches(); }   // warm-up
            nfa.steps = 0; long t0 = System.nanoTime(); boolean a = nfa.matches(t); long t1 = System.nanoTime();
            bk.steps = 0; boolean b = bk.matches(t); long t2 = System.nanoTime();
            boolean c = jp.matcher(t).matches(); long t3 = System.nanoTime();
            if (!(a && b && c)) throw new AssertionError("all three must match");
            System.out.printf("  n = %2d: NFA %,6d state visits in %8.3f ms | my backtracker %,12d steps in %9.1f ms | java.util.regex %9.1f ms%n", n, nfa.steps, ms(t1 - t0), bk.steps, ms(t2 - t1), ms(t3 - t2));
        }
        System.out.println("\n== (a|aa)*b against a^n with no b: the number of ways to split the a's grows like Fibonacci ==");
        for (int n : new int[]{20, 24, 28}) {
            String p = "(a|aa)*b", t = "a".repeat(n);
            RegexLab.Nfa nfa = new RegexLab.Nfa(p); RegexLab.Back bk = new RegexLab.Back(p); Pattern jp = Pattern.compile(p);
            for (int w = 0; w < 3; w++) sink = nfa.matches(t);
            nfa.steps = 0; long t0 = System.nanoTime(); boolean a = nfa.matches(t); long t1 = System.nanoTime();
            bk.steps = 0; boolean b = bk.matches(t); long t2 = System.nanoTime();
            boolean c = jp.matcher(t).matches(); long t3 = System.nanoTime();
            if (a || b || c) throw new AssertionError("none may match");
            System.out.printf("  n = %2d: NFA %,6d state visits in %8.3f ms | my backtracker %,12d steps in %9.1f ms | java.util.regex %9.1f ms%n", n, nfa.steps, ms(t1 - t0), bk.steps, ms(t2 - t1), ms(t3 - t2));
        }
        System.out.println("\n== An ordinary pattern: [a-c]*abc[a-c]* on 20,000 random 50-letter texts ==");
        Random r = new Random(93); String[] ts = new String[20_000]; int truth = 0;
        for (int i = 0; i < ts.length; i++) { StringBuilder sb = new StringBuilder(); for (int k = 0; k < 50; k++) sb.append((char) ('a' + r.nextInt(3))); ts[i] = sb.toString(); }
        String p = "[a-c]*abc[a-c]*"; RegexLab.Nfa nfa = new RegexLab.Nfa(p); Pattern jp = Pattern.compile(p);
        for (String t : ts) if (jp.matcher(t).matches()) truth++;
        double best1 = 1e18, best2 = 1e18; int c1 = 0, c2 = 0;
        for (int round = 0; round < 5; round++) {
            c1 = 0; long t0 = System.nanoTime(); for (String t : ts) if (nfa.matches(t)) c1++; long t1 = System.nanoTime();
            c2 = 0; for (String t : ts) if (jp.matcher(t).matches()) c2++; long t2 = System.nanoTime();
            best1 = Math.min(best1, t1 - t0); best2 = Math.min(best2, t2 - t1);
        }
        if (c1 != truth || c2 != truth) throw new AssertionError("counts differ");
        System.out.printf("  %,d of 20,000 match; NFA %.1f M chars/s, java.util.regex %.1f M chars/s (best of 5 rounds)%n", truth, 1e6 / best1 * 1e3, 1e6 / best2 * 1e3);
    }
}
```

Real output (JDK 21):

```text
== a?^n a^n against a^n: every a? can take or skip, and only one choice matches ==
  n = 10: NFA    176 state visits in    0.078 ms | my backtracker        8,208 steps in       3.3 ms | java.util.regex       0.1 ms
  n = 14: NFA    330 state visits in    0.073 ms | my backtracker      163,864 steps in       6.2 ms | java.util.regex       0.7 ms
  n = 18: NFA    532 state visits in    0.052 ms | my backtracker    3,145,760 steps in       9.1 ms | java.util.regex       3.7 ms
  n = 22: NFA    782 state visits in    0.109 ms | my backtracker   58,720,296 steps in     172.8 ms | java.util.regex      71.5 ms

== (a|aa)*b against a^n with no b: the number of ways to split the a's grows like Fibonacci ==
  n = 20: NFA    125 state visits in    0.013 ms | my backtracker      160,992 steps in       8.4 ms | java.util.regex       0.3 ms
  n = 24: NFA    149 state visits in    0.014 ms | my backtracker    1,103,479 steps in      14.0 ms | java.util.regex       0.1 ms
  n = 28: NFA    173 state visits in    0.016 ms | my backtracker    7,563,381 steps in      61.1 ms | java.util.regex       0.1 ms

== An ordinary pattern: [a-c]*abc[a-c]* on 20,000 random 50-letter texts ==
  17,128 of 20,000 match; NFA 26.0 M chars/s, java.util.regex 115.6 M chars/s (best of 5 rounds)
```

- **`a?ⁿaⁿ`:** each `a?` can take or skip a letter, and only the choice "skip all, then the n plain a's take them" works. A backtracker tries the greedy choices first and backs out of each: my steps went 8,208 → 163,864 → 3,145,760 → 58,720,296 for n = 10, 14, 18, 22, and `java.util.regex` grew alike (72–87 ms at 22). The NFA's visits went 176 → 330 → 532 → 782: about 1.5n visits per character over n + 1 positions (16 per position at n = 10, 34 at n = 22), so roughly quadratic in n here only because the pattern grows with n too.
- **`(a|aa)*b` with no `b`:** every way of splitting the a's into 1s and 2s is tried before giving up; my backtracker's steps grew like Fibonacci (160,992 → 1,103,479 → 7,563,381). `java.util.regex` didn't: 0.1–0.3 ms, and 0.4 ms at n = 160 in a separate check, so it has a shortcut for this shape (see "How this was verified").
- **Ordinary input:** a tuned backtracker that rarely backtracks is fast: 104–116 M chars/s against my NFA's 23.0–26.0. That's why most libraries backtrack, and why engines built for safety (RE2, Go's `regexp`, Rust's `regex`, as I know them) add a cached DFA on top of the NFA idea to get both.

## 11. Extensibility: likely follow-ups
> **In one line:** search, captures, a DFA cache, counted repetition, and safety limits.
>
> **Picture:** new rules for the board game.

- **Search instead of full match:** add the start state's closure to the list at every step (an implicit `.*` in front), and stop as soon as `MATCH` appears for "is there a match"; for the leftmost match, remember where each thread started.
- **Captures (Pike VM):** each thread in the list carries an array of capture positions; on `SPLIT` it is copied; the list's order gives priority, so the first thread to reach `MATCH` has the leftmost-greedy captures. Still O(m × n), with O(m × groups) memory.
- **A lazy DFA cache:** each distinct state set becomes a DFA state, built when first needed and cached (a full DFA can have 2ᵐ states); grep and RE2 work like this, as I know them, with a cap on the cache.
- **Counted repetition `x{2,4}`:** expand to `xx(x(x)?)?`; large counts blow up the NFA, so limit them.
- **Character classes for Unicode:** ranges of code points instead of `boolean[128]`.
- **Backreferences:** need backtracking; offer them only in a separate, time-limited engine.
- **Safety:** reject patterns over a size limit, cap the text length, and run backtracking engines with a time or step budget.

## 12. Common mistakes
> **In one line:** wrong precedence, broken loops and closures, partial matches, and trusting a backtracker with user input.

1. **`|` parsed tighter than concatenation** (569 random patterns differed).
2. **Forgetting the ε-closure of the start state** (1,068) or of a state reached after a character.
3. **No "already in this list" check:** infinite recursion on `(a*)*`.
4. **Reusing the old list or the old generation number** (1,636 and 1,559).
5. **Accepting a match before the end** when the task is a full match (1,320).
6. **Connecting only one exit of a group** (485).
7. **Ranges that miss their last character** (976).
8. **Running user-supplied patterns on a backtracking engine** with no time limit: one nested quantifier can take a server down (ReDoS).
9. **`String.matches` in a loop,** recompiling the pattern every time.
10. **Assuming `java.util.regex` is linear:** a?ⁿaⁿ took 72–87 ms at only 22 letters.
11. **Building a full DFA up front:** the number of state sets can be exponential.
12. **Sharing one mutable matcher across threads.**

## 13. Every-corner checklist
> **In one line:** the questions to answer before calling it done.

- [ ] Precedence: quantifier > concatenation > `|`; parentheses override.
- [ ] Empty pieces: `()`, `a|`, an empty pattern (an `EMPTY` fragment).
- [ ] Syntax errors reported with a position: `)`, `(`, `]`, a quantifier with nothing before it.
- [ ] Ranges inclusive; `.` covers the whole alphabet you support; characters outside the set handled.
- [ ] Every hole patched; the final holes go to `MATCH`.
- [ ] Closure of the start state; closure after every move; dedupe per step.
- [ ] Generation number bumped each step; new empty list each step.
- [ ] Full match checked only at the end (or search semantics stated).
- [ ] Empty text: matches exactly when the start closure contains `MATCH`.
- [ ] Nested stars terminate; worst case O(m × n) measured.
- [ ] Thread safety: per-match state, or a fresh list per call.
- [ ] Limits on pattern size and text length when patterns come from users.

## 14. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How would you implement regex matching?** Parse into a tree, build a Thompson NFA (one or two states per pattern character), and simulate it with a set of current states; O(m × n) time, O(m) space.
2. **Why not just backtrack?** It's simpler and fast on easy inputs, but exponential on patterns like `a?ⁿaⁿ` or `(a|aa)*b`: 58,720,296 steps at n = 22 here, against 782 state visits for the NFA.
3. **NFA or DFA?** An NFA is small (O(m) states) but tracks a set per step; a DFA does one lookup per character but can have exponentially many states; build DFA states lazily from the NFA's sets and cache them.
4. **What is ReDoS?** A crafted input that makes a backtracking regex run for a very long time, blocking a thread; the defence is a linear-time engine, time limits, or patterns without nested ambiguous quantifiers.
5. **What does `java.util.regex` use?** A backtracking matcher, as I know it; it supports backreferences and lazy quantifiers, which an automaton can't fully do.
6. **How do you support `.` and classes?** A `CHAR` state with a set of accepted characters (a bitmap or ranges).
7. **How do you handle `*` of something that can be empty, like `(a*)*`?** Add each state to a step's list at most once; the ε-loop then ends. In a backtracker, refuse a loop iteration that consumed nothing.
8. **How do you find a match anywhere, not just the whole text?** Re-add the start state at every position (an implicit `.*?` prefix) and stop at the first `MATCH`.
9. **How do you return capture groups in linear time?** A Pike VM: threads carry capture arrays, and list order encodes priority.
10. **LeetCode 10 (`.` and `*` only) in an interview?** Dynamic programming over (i, j) is the expected answer, O(m × n); it's the same idea as the NFA: remember which (pattern position, text position) pairs are possible instead of re-exploring them.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"One request pinned a CPU at 100% for minutes."** A backtracking regex met a bad input; find patterns with nested quantifiers like `(x+)+` or overlapping alternatives, and move them to a linear engine or add limits.
2. **"Our regex accepts strings with extra characters at the end."** `find` was used where a full match was meant (or the pattern lacks anchors).
3. **"`ab|cd` matches `acd` in our home-grown engine."** The parser gives `|` the wrong precedence.
4. **"Validation of 10,000 emails takes seconds."** `String.matches` compiles the pattern each time; compile once.
5. **"The DFA-based matcher ran out of memory on one pattern."** Its DFA was built eagerly; switch to lazy construction with a bounded cache.
6. **"Stack overflow while matching a long text."** A recursive backtracker on a long input; use an iterative engine or limit the length.

## 16. Quick revision
> **In one line:** the pocket card.

- **Practice:** [Day 93 practice problems](day-93-practice-problems.md): 6 change requests with model answers (A1–A6) and 6 Java problems (C1–C6).
- Precedence: quantifier > concatenation > `|`; recursive descent `alt` → `cat` → `repeat` → `atom`.
- Thompson: fragments with dangling arrows; star loops back to its split, plus starts inside, `?` goes forward.
- Simulate: closure of start; per character move + closure; dedupe by generation; match only at the end.
- NFA O(m × n); backtracking exponential worst case; lazy DFA for speed.
- Here: n = 22 → NFA 782 visits vs 58,720,296 backtracking steps; on easy input `java.util.regex` 4.4–4.7× faster than my NFA.
