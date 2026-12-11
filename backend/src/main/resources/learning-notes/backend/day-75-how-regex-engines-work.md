# Backend Day 75: How Regex Engines Work, Built in Java (a parser, a Thompson NFA, set simulation, a backtracker, subset construction to a DFA, minimisation and a lazy DFA, all checked against `java.util.regex` on 12,000 random cases with 0 disagreements; why `^(a?){n}a{n}$` took java.util.regex 11,534,335 character reads at n = 20 and the NFA 651 steps; why `(a+)+b` is quadratic in Java but doubled per letter in a naive backtracker; why "the n-th letter from the end is a" needs 2ⁿ + 1 DFA states, and a lazy DFA builds only those it visits; what backreferences and leftmost-first cost; and, timed, a DFA at 18.3–19.6 ms against java.util.regex at 282.7–312.0 ms on 200,000 strings)

**Goal:**
- Know what happens inside a regex engine, so you can say why one pattern runs in microseconds and a similar one hangs a server, and which engines can't hang at all.
- Build the three classic designs (backtracking, NFA simulation, DFA) small enough to read in one sitting, and measure how much work each does on the same patterns.
- Ready for: "Why is `java.util.regex` vulnerable to ReDoS and RE2 isn't?", "What is a Thompson NFA?", "Why don't linear-time engines support backreferences?", "How big can a DFA get?", "Why does `a|ab` find `a`?", "How would you match untrusted patterns safely?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `EngineLab` printed the same output on 6 runs (md5 `c9ec64bb`), and the pasted output is a 7th. Its random patterns and inputs come from a seeded `Random`, and "work" means characters that `java.util.regex` read (through a counting `CharSequence`) or calls and state visits that my own engines counted.
- `EngineBench` runs each ordinary case 5 times per round and prints the median of the second round, and times each evil-pattern match 5 times after an untimed warm-up; its times are ranges over 7 runs (6 before the build plus the one pasted).
- My engines support only letters, `.`, `|`, `*`, `+`, `?` and parentheses, matching the whole input. What I say about how `java.util.regex`, RE2, Rust's `regex`, grep and POSIX engines are built is as I know it from their documentation and well-known papers (Thompson 1968, and Russ Cox's articles on RE2), not something these programs show, except where an output does.
- **What I changed after a run:**
  - The day started as a tour of the `Pattern`/`Matcher` API (split, replacement strings, flags, possessive quantifiers). Backend [Day 38](day-38-regular-expressions.md) already covers that, so I replaced it with this lesson on engines. Nothing from that draft is used here.
  - The rejected-pattern rows first showed only my parser's verdict. I added `java.util.regex`'s verdict next to it, so the comparison is visible.
  - The evil-pattern timings first used a median of 3 with no warm-up. One run took 123 ms at n = 20 and 366 ms at n = 24, a ratio of 3 where the read counts predict about 16, so the JIT was evidently still compiling the engine mid-measurement. I added an untimed warm-up and a median of 5, and reran all 7 runs.
  - The benchmark's comment first described its pattern as "at least two c's, the last followed only by a's and b's". The DFA came out with 3 states, which made me look again: the second half is always true, so the language is simply "at least two c's". I corrected the comment and use that fact in section 4.
- **What the runs showed:**
  - **Agreement:** on 12,000 random pattern-input pairs (6,046 matches), my backtracker, my NFA simulation and my DFA all agreed with `java.util.regex`: 0 disagreements. Every NFA had at most one state per pattern character, plus one.
  - **Exponential vs linear:** `^(a?){n}a{n}$` on n a's took `java.util.regex` 111, 6,143, 278,527 and 11,534,335 reads at n = 5, 10, 15, 20, about 2× per extra letter. The NFA simulation took 51, 176, 376 and 651 steps.
  - **Java's guard:** `(a+)+b` on k a's took Java k² reads (400 at k = 20), while my naive backtracker took 2^(k+2) steps (4,194,304). With a backreference added, `(a+)+b\1`, Java took 6,291,454 reads at k = 22.
  - **DFA size:** "the n-th letter from the end is a" needed 2ⁿ + 1 DFA states (65,537 at n = 16) against 3n + 3 NFA states, and minimisation didn't shrink it. A lazy DFA built 1,977 states for 2,000 letters at n = 16.
  - **Timed:** 200,000 strings: `java.util.regex` 282.7–312.0 ms, NFA simulation 250.0–287.3 ms, DFA 18.3–19.6 ms. `^(a?){n}a{n}$`: Java 1.07–7.55, 15.2–19.7 and 283.4–357.5 ms at n = 16, 20, 24; the NFA 0.007–0.012 ms at n = 24.
- It builds on backend [Day 38](day-38-regular-expressions.md) (the regex API and measured catastrophic backtracking), [Day 36](day-36-full-text-search.md) (search) and [Day 63](day-63-benchmarking-and-load-testing.md) (benchmarking).

---

## 1. Simple explanation
> **In one line:** a regex is a small machine; a backtracking engine explores its paths one at a time and may retry the same work exponentially often, while an automaton engine walks all paths at once and never reads a character twice.
>
> **Picture:** a maze with forks. One explorer tries the left fork to the end, comes back, tries the right, and comes back again at every fork after that. A crowd sends one person down every fork at once, and two people who reach the same room merge into one.

A regex like `a(b|c)*d` describes a set of strings. An engine first **parses** it into a tree, then turns the tree into a **machine**: states joined by arrows labelled with letters, plus "free" arrows that read nothing (the forks). Matching means finding a path from the start to the end state that spells the input.

- **Backtracking** (Java, Perl, Python, JavaScript, PCRE, as I know it) follows one path; at a dead end it goes back to the last fork and tries the other branch. It's simple and supports extras like backreferences, but some patterns make it revisit the same position along exponentially many paths.
- **NFA simulation** (Thompson's idea; RE2, Go, Rust's `regex`) keeps the *set* of states the input could be in. Each letter moves the whole set one step. The set can't hold more states than the machine has, so the work is at most (input length × states).
- **A DFA** precomputes, for each possible set, where each letter leads. Matching is then one table lookup per letter, but the number of sets can be exponential, so real engines build the table **lazily**, only for sets the input reaches.

## 2. Key definitions
> **In one line:** the vocabulary of automata, as engines use it.
>
> **Picture:** the labels on the maze map.

- **AST:** the parse tree; here shown in prefix form, `(& a b)` for "a then b", `(| a b)` for "a or b", `(* x)` for "x repeated".
- **NFA (nondeterministic finite automaton):** states with letter arrows and empty (ε) arrows; a state can have several ways forward. **Thompson construction:** builds an NFA from the AST with at most one state per pattern character (plus a MATCH state).
- **ε-closure:** all states reachable from a state through empty arrows only.
- **NFA simulation:** keep the ε-closed set of current states; for each letter, move every state that accepts it and close again.
- **DFA (deterministic):** exactly one next state per letter. **Subset construction:** each DFA state is a set of NFA states. **Dead state:** the empty set; once there, nothing matches.
- **Minimal DFA:** the smallest DFA for the language. **Moore's algorithm** splits groups of states until states in a group behave the same.
- **Lazy DFA:** builds DFA states on demand while matching, with a cache (and, in RE2, a memory limit, as I know it).
- **Backtracking:** depth-first search over choices, undoing on failure. **Leftmost-first:** the first match found in pattern order wins (Java, Perl). **Leftmost-longest:** the longest match at the leftmost position (POSIX).
- **Regular language:** a set that some finite automaton recognises. Backreferences go beyond it.

## 3. The program: three engines and java.util.regex on the same patterns
> **In one line:** the parser, the NFA, the backtracker and the DFA in about 200 lines, checked against the JDK and then measured.
>
> **Picture:** the explorer and the crowd sent into the same mazes, with a step counter each.

```java
import java.util.*;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

public class EngineLab {                                                        // three ways to run one regex: backtracking, an NFA set, a DFA
    // ---- parsing: letters a-z, '.', '|', '*', '+', '?', parentheses ----
    record Node(char op, char c, Node l, Node r) {}                             // op: 'c' letter, '.' any, '&' concat, '|' alt, '*' '+' '?', 'e' empty
    static String src; static int at;
    static Node parse(String p) { src = p; at = 0; Node n = alt(); if (at != p.length()) throw new IllegalArgumentException("unexpected " + p.charAt(at) + " at " + at); return n; }
    static Node alt() { Node n = cat(); while (at < src.length() && src.charAt(at) == '|') { at++; n = new Node('|', ' ', n, cat()); } return n; }
    static Node cat() {
        Node n = null;
        while (at < src.length() && src.charAt(at) != '|' && src.charAt(at) != ')') { Node x = rep(); n = n == null ? x : new Node('&', ' ', n, x); }
        return n == null ? new Node('e', ' ', null, null) : n;
    }
    static Node rep() { Node n = atom(); while (at < src.length() && "*+?".indexOf(src.charAt(at)) >= 0) n = new Node(src.charAt(at++), ' ', n, null); return n; }
    static Node atom() {
        if (at >= src.length()) throw new IllegalArgumentException("missing atom at " + at);
        char ch = src.charAt(at++);
        if (ch == '(') { Node n = alt(); if (at >= src.length() || src.charAt(at) != ')') throw new IllegalArgumentException("unclosed ( "); at++; return n; }
        if (ch == '.' ) return new Node('.', ' ', null, null);
        if (ch >= 'a' && ch <= 'z') return new Node('c', ch, null, null);
        throw new IllegalArgumentException("unexpected " + ch + " at " + (at - 1));
    }
    static String show(Node n) {                                                // prefix form, to see how the parser grouped things
        return switch (n.op()) { case 'c' -> "" + n.c(); case '.' -> "."; case 'e' -> "ε";
            case '&', '|' -> "(" + n.op() + " " + show(n.l()) + " " + show(n.r()) + ")"; default -> "(" + n.op() + " " + show(n.l()) + ")"; };
    }

    // ---- Thompson NFA, built backwards: compile(node, next) returns the state where the node starts ----
    static int[] lab = new int[1 << 16], o1 = new int[1 << 16], o2 = new int[1 << 16]; static int ns;   // lab: a letter, ANY, SPLIT (o1 then o2), or MATCH
    static final int ANY = -1, SPLIT = -2, MATCH = -3;
    static int state(int l, int a, int b) { lab[ns] = l; o1[ns] = a; o2[ns] = b; return ns++; }
    static int compile(Node n, int next) {
        switch (n.op()) {
            case 'c': return state(n.c(), next, -1);
            case '.': return state(ANY, next, -1);
            case 'e': return next;
            case '&': return compile(n.l(), compile(n.r(), next));
            case '|': return state(SPLIT, compile(n.l(), next), compile(n.r(), next));
            case '?': return state(SPLIT, compile(n.l(), next), next);
            default: {                                                          // '*' and '+': a split that loops back into the body
                int s = state(SPLIT, -1, next); int body = compile(n.l(), s); o1[s] = body; return n.op() == '*' ? s : body;
            }
        }
    }
    static int start;
    static void build(String p) { ns = 0; state(MATCH, -1, -1); start = compile(parse(p), 0); }

    // ---- 1. NFA simulation: carry the set of states the input could be in; linear in the input length ----
    static long steps;
    static int[] mark = new int[1 << 16]; static int gen;
    static void add(int[] set, int[] size, int s) {                             // add s and everything reachable from it without reading a character
        if (mark[s] == gen) return; mark[s] = gen; steps++;
        if (lab[s] == SPLIT) { add(set, size, o1[s]); add(set, size, o2[s]); } else set[size[0]++] = s;
    }
    static boolean nfa(String in) {
        int[] cur = new int[ns], nxt = new int[ns], cs = {0}, xs = {0};
        gen++; add(cur, cs, start);
        for (int i = 0; i < in.length(); i++) {
            char ch = in.charAt(i); gen++; xs[0] = 0;
            for (int k = 0; k < cs[0]; k++) { int s = cur[k]; if (lab[s] == ch || lab[s] == ANY) add(nxt, xs, o1[s]); }
            int[] t = cur; cur = nxt; nxt = t; cs[0] = xs[0];
            if (cs[0] == 0) return false;                                       // no state left: no match is possible
        }
        for (int k = 0; k < cs[0]; k++) if (lab[cur[k]] == MATCH) return true;
        return false;
    }

    // ---- 2. backtracking, the way java.util.regex works in spirit: try one choice, undo on failure ----
    static String text;
    static boolean bt(Node n, int pos, IntPredicate k) {                        // match n at pos, then ask the continuation k about the rest
        steps++;
        return switch (n.op()) {
            case 'c' -> pos < text.length() && text.charAt(pos) == n.c() && k.test(pos + 1);
            case '.' -> pos < text.length() && k.test(pos + 1);
            case 'e' -> k.test(pos);
            case '&' -> bt(n.l(), pos, p -> bt(n.r(), p, k));
            case '|' -> bt(n.l(), pos, k) || bt(n.r(), pos, k);
            case '?' -> bt(n.l(), pos, k) || k.test(pos);
            case '*' -> star(n.l(), pos, k);
            default -> bt(n.l(), pos, p -> star(n.l(), p, k));                  // '+': one copy, then a star
        };
    }
    static boolean star(Node body, int pos, IntPredicate k) {                   // greedy: one more copy first (only if it consumed something), else stop
        return bt(body, pos, p -> p != pos && star(body, p, k)) || k.test(pos);
    }
    static boolean backtrack(Node root, String in) { text = in; return bt(root, 0, p -> p == in.length()); }

    // ---- 3. DFA by subset construction: each DFA state is a set of NFA states, over the alphabet a, b, c ----
    static final String SIGMA = "abc";
    static List<int[]> dfaTable; static List<Boolean> dfaAccept;
    static int[] closureOf(int[] from, char ch) {                               // the NFA set after reading ch (ch == 0: the start set)
        int[] set = new int[ns], size = {0}; gen++;
        if (ch == 0) add(set, size, start); else for (int s : from) if (lab[s] == ch || lab[s] == ANY) add(set, size, o1[s]);
        int[] r = Arrays.copyOf(set, size[0]); Arrays.sort(r); return r;
    }
    static int dfa(int limit) {                                                 // builds every reachable state (the empty set counts as one: the dead state)
        Map<String, Integer> id = new HashMap<>(); List<int[]> sets = new ArrayList<>(); dfaTable = new ArrayList<>(); dfaAccept = new ArrayList<>();
        int[] s0 = closureOf(null, (char) 0); id.put(Arrays.toString(s0), 0); sets.add(s0);
        for (int i = 0; i < sets.size(); i++) {
            int[] row = new int[SIGMA.length()];
            for (int c = 0; c < SIGMA.length(); c++) {
                int[] t = closureOf(sets.get(i), SIGMA.charAt(c)); String key = Arrays.toString(t);
                Integer j = id.get(key); if (j == null) { j = sets.size(); id.put(key, j); sets.add(t); if (sets.size() > limit) return -1; }
                row[c] = j;
            }
            dfaTable.add(row); boolean acc = false; for (int s : sets.get(i)) acc |= lab[s] == MATCH; dfaAccept.add(acc);
        }
        return sets.size();
    }
    static boolean runDfa(String in) { int s = 0; for (int i = 0; i < in.length(); i++) s = dfaTable.get(s)[SIGMA.indexOf(in.charAt(i))]; return dfaAccept.get(s); }
    static int minimal() {                                                      // Moore's refinement: split groups until every state's moves agree
        int n = dfaTable.size(); int[] g = new int[n]; for (int i = 0; i < n; i++) g[i] = dfaAccept.get(i) ? 1 : 0;
        int groups = -1;
        while (true) {
            Map<String, Integer> sig = new HashMap<>(); int[] ng = new int[n];
            for (int i = 0; i < n; i++) { StringBuilder b = new StringBuilder().append(g[i]); for (int t : dfaTable.get(i)) b.append(',').append(g[t]); ng[i] = sig.computeIfAbsent(b.toString(), x -> sig.size()); }
            g = ng; if (sig.size() == groups) return groups; groups = sig.size();
        }
    }
    static int lazyStates(String in) {                                          // a lazy DFA builds only the states the input visits
        Set<String> seen = new HashSet<>(); int[] cur = closureOf(null, (char) 0); seen.add(Arrays.toString(cur));
        for (int i = 0; i < in.length(); i++) { cur = closureOf(cur, in.charAt(i)); seen.add(Arrays.toString(cur)); }
        return seen.size();
    }

    // ---- java.util.regex, with a CharSequence that counts how many characters it reads ----
    static long reads;
    record Counted(String s) implements CharSequence {
        public char charAt(int i) { reads++; return s.charAt(i); }
        public int length() { return s.length(); }
        public CharSequence subSequence(int a, int b) { return s.substring(a, b); }
        public String toString() { return s; }
    }
    static long javaReads(String p, String in) { reads = 0; Pattern.compile(p).matcher(new Counted(in)).matches(); return reads; }
    static long btSteps(String p, String in) { steps = 0; backtrack(parse(p), in); return steps; }
    static long nfaSteps(String p, String in) { build(p); steps = 0; nfa(in); return steps; }

    static String randomPattern(Random r, int depth) {                          // a small random pattern over a, b, c
        int k = r.nextInt(depth <= 0 ? 2 : 7);
        String base = switch (k) { case 0 -> "" + SIGMA.charAt(r.nextInt(3)); case 1 -> "."; case 2, 3 -> randomPattern(r, depth - 1) + randomPattern(r, depth - 1);
            case 4 -> "(" + randomPattern(r, depth - 1) + "|" + randomPattern(r, depth - 1) + ")"; default -> "(" + randomPattern(r, depth - 1) + ")"; };
        int q = r.nextInt(6); return q < 3 ? base : (base.endsWith(")") || base.length() == 1 ? base : "(" + base + ")") + "*+?".charAt(q - 3);
    }

    public static void main(String[] args) {
        System.out.println("1. parsing and the Thompson NFA (states include the MATCH state):");
        for (String p : new String[] { "ab|c", "a(b|c)*d", "(a|b)*abb", "a+?", "(a*)*", "x|" }) {
            build(p); System.out.printf("   %-10s parsed as %-28s %2d NFA states for %d pattern characters%n", p, show(parse(p)), ns, p.length());
        }
        for (String bad : new String[] { "(ab", "a)", "*a", "a||" }) {
            String res, jres; try { parse(bad); res = "accepted"; } catch (IllegalArgumentException e) { res = "rejected (" + e.getMessage().trim() + ")"; }
            try { Pattern.compile(bad); jres = "accepted"; } catch (java.util.regex.PatternSyntaxException e) { jres = "rejected (" + e.getDescription() + ")"; }
            System.out.printf("   %-10s mine: %-28s java.util.regex: %s%n", bad, res, jres);
        }

        System.out.println("2. the three engines against java.util.regex on random patterns and inputs:");
        Random r = new Random(75); int cases = 0, matches = 0, disagree = 0, maxStates = 0, biggestDfa = 0; boolean linear = true;
        for (int t = 0; t < 3000; t++) {
            String p = randomPattern(r, 4); build(p); maxStates = Math.max(maxStates, ns); linear &= ns <= p.length() + 1; Node root = parse(p);
            boolean small = dfa(5000) > 0; if (small) biggestDfa = Math.max(biggestDfa, dfaTable.size());
            Pattern jp = Pattern.compile(p);
            for (int i = 0; i < 4; i++) {
                StringBuilder sb = new StringBuilder(); int len = r.nextInt(9); for (int j = 0; j < len; j++) sb.append(SIGMA.charAt(r.nextInt(3)));
                String in = sb.toString(); boolean want = jp.matcher(in).matches(); cases++; if (want) matches++;
                if (nfa(in) != want || backtrack(root, in) != want || (small && runDfa(in) != want)) disagree++;
            }
        }
        System.out.printf("   %,d pattern-input pairs (%,d match): %d disagreements; largest NFA %d states, largest DFA %d states%n", cases, matches, disagree, maxStates, biggestDfa);
        System.out.println("   every NFA had at most (pattern length + 1) states: " + linear);

        System.out.println("3. ^(a?){n}a{n}$ on n a's (it matches, with every a? taking nothing): work done");
        System.out.println("     n | java.util.regex reads | my backtracker steps | NFA simulation steps");
        for (int n : new int[] { 5, 10, 15, 20 }) {
            String p = "a?".repeat(n) + "a".repeat(n), in = "a".repeat(n);
            System.out.printf("    %2d | %,21d | %,20d | %,20d%n", n, javaReads(p, in), btSteps(p, in), nfaSteps(p, in));
        }

        System.out.println("4. (a+)+b on k a's (no b, so it fails): work done");
        System.out.println("     k | java.util.regex reads | my backtracker steps | NFA simulation steps");
        for (int k : new int[] { 5, 10, 15, 20 }) {
            String p = "(a+)+b", in = "a".repeat(k);
            System.out.printf("    %2d | %,21d | %,20d | %,20d%n", k, javaReads(p, in), btSteps(p, in), nfaSteps(p, in));
        }

        System.out.println("5. (a|b)*a(a|b)^(n-1): 'the n-th letter from the end is a'");
        System.out.println("     n | NFA states | DFA states (with the dead state) | minimal DFA | lazy DFA states built on 2,000 random a/b letters");
        Random r2 = new Random(5); StringBuilder ab = new StringBuilder(); for (int i = 0; i < 2000; i++) ab.append(r2.nextBoolean() ? 'a' : 'b');
        for (int n : new int[] { 2, 4, 8, 12, 16 }) {
            String p = "(a|b)*a" + "(a|b)".repeat(n - 1); build(p); int full = dfa(1 << 20);
            System.out.printf("    %2d | %10d | %,32d | %,11d | %,d%n", n, ns, full, minimal(), lazyStates(ab.toString()));
        }

        System.out.println("6. what a backtracking engine gives you that an automaton can't, and the reverse:");
        System.out.println("   leftmost-first: a|ab finds \"" + first("a|ab", "abc") + "\" in \"abc\"; ab|a finds \"" + first("ab|a", "abc") + "\" (a POSIX leftmost-longest engine returns ab for both)");
        System.out.println("   backreference (a+)b\\1 matches \"aabaa\": " + Pattern.matches("(a+)b\\1", "aabaa") + ", \"aaba\": " + Pattern.matches("(a+)b\\1", "aaba") + " (no finite automaton can compare two counts like this)");
        System.out.println("   (a+)+b\\1 on 22 a's: " + String.format("%,d", javaReads("(a+)+b\\1", "a".repeat(22))) + " reads; (a+)+b: " + String.format("%,d", javaReads("(a+)+b", "a".repeat(22))) + " reads");
    }
    static String first(String p, String in) { var m = Pattern.compile(p).matcher(in); return m.find() ? m.group() : "-"; }
}
```

Real output (JDK 21):

```text
1. parsing and the Thompson NFA (states include the MATCH state):
   ab|c       parsed as (| (& a b) c)                 5 NFA states for 4 pattern characters
   a(b|c)*d   parsed as (& (& a (* (| b c))) d)       7 NFA states for 8 pattern characters
   (a|b)*abb  parsed as (& (& (& (* (| a b)) a) b) b)  8 NFA states for 9 pattern characters
   a+?        parsed as (? (+ a))                     4 NFA states for 3 pattern characters
   (a*)*      parsed as (* (* a))                     4 NFA states for 5 pattern characters
   x|         parsed as (| x ε)                       3 NFA states for 2 pattern characters
   (ab        mine: rejected (unclosed ()        java.util.regex: rejected (Unclosed group)
   a)         mine: rejected (unexpected ) at 1) java.util.regex: rejected (Unmatched closing ')')
   *a         mine: rejected (unexpected * at 0) java.util.regex: rejected (Dangling meta character '*')
   a||        mine: accepted                     java.util.regex: accepted
2. the three engines against java.util.regex on random patterns and inputs:
   12,000 pattern-input pairs (6,046 match): 0 disagreements; largest NFA 37 states, largest DFA 19 states
   every NFA had at most (pattern length + 1) states: true
3. ^(a?){n}a{n}$ on n a's (it matches, with every a? taking nothing): work done
     n | java.util.regex reads | my backtracker steps | NFA simulation steps
     5 |                   111 |                  182 |                   51
    10 |                 6,143 |                8,208 |                  176
    15 |               278,527 |              344,090 |                  376
    20 |            11,534,335 |           13,631,524 |                  651
4. (a+)+b on k a's (no b, so it fails): work done
     k | java.util.regex reads | my backtracker steps | NFA simulation steps
     5 |                    25 |                  128 |                   21
    10 |                   100 |                4,096 |                   41
    15 |                   225 |              131,072 |                   61
    20 |                   400 |            4,194,304 |                   81
5. (a|b)*a(a|b)^(n-1): 'the n-th letter from the end is a'
     n | NFA states | DFA states (with the dead state) | minimal DFA | lazy DFA states built on 2,000 random a/b letters
     2 |          9 |                                5 |           5 | 4
     4 |         15 |                               17 |          17 | 16
     8 |         27 |                              257 |         257 | 256
    12 |         39 |                            4,097 |       4,097 | 1,601
    16 |         51 |                           65,537 |      65,537 | 1,977
6. what a backtracking engine gives you that an automaton can't, and the reverse:
   leftmost-first: a|ab finds "a" in "abc"; ab|a finds "ab" (a POSIX leftmost-longest engine returns ab for both)
   backreference (a+)b\1 matches "aabaa": true, "aaba": false (no finite automaton can compare two counts like this)
   (a+)+b\1 on 22 a's: 6,291,454 reads; (a+)+b: 484 reads
```

What it shows:
- **1. Parsing and the NFA:**
  - The parser follows the usual precedence: repetition binds tightest, then concatenation, then `|`. So `ab|c` is `(| (& a b) c)`, "ab, or c", not "a, then b or c".
  - `a+?` is `(? (+ a))` in my grammar. In Java, `+?` is a reluctant quantifier, as Day 38 showed. Same characters, a different language: small grammars disagree in exactly these corners.
  - `(a*)*` builds a loop of empty arrows. The NFA's closure handles it because it marks visited states; the backtracker needs its "the body must consume something" rule (`p != pos` in `star`), or it would loop forever.
  - `x|` has an empty alternative (ε). `a||` has two, and both my parser and `java.util.regex` accepted it. Both rejected `(ab`, `a)` and `*a`, with different messages.
  - Thompson's NFA has at most one state per pattern character plus MATCH: 8 states for the 9 characters of `(a|b)*abb`.
- **2. Agreement:** 12,000 random pattern-input pairs over a, b, c: all three engines agreed with `java.util.regex` every time (6,046 matched). The largest NFA had 37 states and the largest DFA 19. That is the evidence that the engines below are real implementations of the same thing, not toys that happen to pass a few examples.
- **3. `^(a?){n}a{n}$` on n a's:** this is the classic example from Russ Cox's article (as I know it). The match exists only if every `a?` takes nothing, and a greedy backtracker tries "take it" first at each of the n forks:
  - `java.util.regex` read 111, 6,143, 278,527 and 11,534,335 characters at n = 5, 10, 15, 20, about ×2.1 per extra letter. My backtracker grew the same way (182 to 13,631,524 calls).
  - The NFA simulation took 51, 176, 376 and 651 steps, under (input length × NFA states) = 20 × 61 = 1,220 at n = 20. It never visits the same state twice at one position.
- **4. `(a+)+b` on k a's (fails):**
  - My naive backtracker made exactly 2^(k+2) calls (128 at k = 5, 4,194,304 at k = 20): every way of cutting k a's into groups gets tried.
  - `java.util.regex` read exactly k² characters (25, 100, 225, 400). As I know it, JDK 9 and later remember positions where a greedy loop inside another loop has already failed, which turns this case polynomial. Day 38 found the same "stays flat".
  - The guard has limits: with a backreference, `(a+)+b\1` took 6,291,454 reads at k = 22, against 484 (22²) without it. Day 38 found bounded repeats like `{1,30}` escape it too.
  - The NFA took 4k + 1 steps.
- **5. DFA size:**
  - "The n-th letter from the end is a" needs a DFA that remembers the last n letters: 2ⁿ + 1 states (5, 17, 257, 4,097, 65,537; the +1 is the dead state for `c`), against 3n + 3 NFA states.
  - Moore's minimisation returned the same count, so the blow-up is real: no smaller DFA exists. (By contrast, the benchmark's 17-state NFA became a 3-state DFA.)
  - A lazy DFA reading 2,000 random letters built at most one new state per letter: 1,601 at n = 12, 1,977 at n = 16, not 65,537. That is why RE2-style engines build DFAs lazily and fall back to the NFA when the cache fills, as I know it.
- **6. What backtracking buys:**
  - **Leftmost-first:** `a|ab` finds `a` in "abc", and `ab|a` finds `ab`. The order of alternatives is part of the meaning in Java. A POSIX engine would return `ab` for both, as I know it.
  - **Backreferences:** `(a+)b\1` matched "aabaa" and not "aaba". Recognising "the same count on both sides" needs unbounded memory, which no finite automaton has. So linear-time engines leave backreferences out, as I know it.

## 4. Speed, timed
> **In one line:** on an ordinary pattern, a compiled DFA is several times faster than both, and an NFA simulation is in the same range as Java's backtracker; on an evil pattern Java grows exponentially and the NFA stays near zero.
>
> **Picture:** the crowd timed with the floor plan memorised (a DFA) and while still reading the map (an NFA).

```java
import java.util.*;
import java.util.regex.Pattern;

public class EngineBench {                                                      // time: java.util.regex against EngineLab's NFA and DFA, on a normal and an evil pattern
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    public static void main(String[] a) {
        String p = "(a|b)*c(a|b|c)*c(a|b)*";                                    // in words: at least two c's
        Random r = new Random(75); int n = 200_000; String[] in = new String[n];
        for (int i = 0; i < n; i++) { StringBuilder sb = new StringBuilder(); for (int j = 0; j < 40; j++) sb.append(r.nextInt(10) == 0 ? 'c' : r.nextBoolean() ? 'a' : 'b'); in[i] = sb.toString(); }
        Pattern jp = Pattern.compile(p); EngineLab.build(p); int states = EngineLab.dfa(1 << 20);
        int[][] table = EngineLab.dfaTable.toArray(new int[0][]); boolean[] acc = new boolean[states]; for (int i = 0; i < states; i++) acc[i] = EngineLab.dfaAccept.get(i);
        double[] res = new double[3]; int count = 0;
        for (int round = 0; round < 2; round++) {
            double[][] t = new double[3][5];
            for (int rep = 0; rep < 5; rep++) {
                int c0 = 0, c1 = 0, c2 = 0; long t0;
                t0 = System.nanoTime(); for (String s : in) if (jp.matcher(s).matches()) c0++; t[0][rep] = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); for (String s : in) if (EngineLab.nfa(s)) c1++; t[1][rep] = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); for (String s : in) { int st = 0; for (int k = 0; k < s.length(); k++) st = table[st][s.charAt(k) - 'a']; if (acc[st]) c2++; } t[2][rep] = (System.nanoTime() - t0) / 1e6;
                if (c0 != c1 || c1 != c2) throw new AssertionError(c0 + " " + c1 + " " + c2); count = c0;
            }
            for (int i = 0; i < 3; i++) res[i] = median(t[i]);
        }
        System.out.printf("%s on 200,000 strings of 40 letters (%,d match; NFA %d states, DFA %d), median of 5, second round:%n", p, count, EngineLab.ns, states);
        String[] names = { "java.util.regex (backtracking)", "NFA simulation (state sets)", "DFA (one table lookup per letter)" };
        for (int i = 0; i < 3; i++) System.out.printf("  %-36s | %7.1f ms%n", names[i], res[i]);
        System.out.println("^(a?){n}a{n}$ on n a's, one match each, after an untimed warm-up, median of 5:");
        Pattern warm = Pattern.compile("a?".repeat(18) + "a".repeat(18)); for (int i = 0; i < 5; i++) warm.matcher("a".repeat(18)).matches();   // let the JIT compile the engine first
        for (int k : new int[] { 16, 20, 24 }) {
            String ep = "a?".repeat(k) + "a".repeat(k), s = "a".repeat(k); Pattern e = Pattern.compile(ep); EngineLab.build(ep);
            double[] tj = new double[5], tn = new double[5]; e.matcher(s).matches(); EngineLab.nfa(s);
            for (int rep = 0; rep < 5; rep++) {
                long t0 = System.nanoTime(); boolean x = e.matcher(s).matches(); tj[rep] = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); boolean y = EngineLab.nfa(s); tn[rep] = (System.nanoTime() - t0) / 1e6;
                if (!x || !y) throw new AssertionError();
            }
            System.out.printf("  n=%d | java.util.regex %9.2f ms | NFA simulation %6.3f ms%n", k, median(tj), median(tn));
        }
    }
}
```

Real output (JDK 21):

```text
(a|b)*c(a|b|c)*c(a|b)* on 200,000 strings of 40 letters (183,779 match; NFA 17 states, DFA 3), median of 5, second round:
  java.util.regex (backtracking)       |   299.7 ms
  NFA simulation (state sets)          |   265.1 ms
  DFA (one table lookup per letter)    |    18.9 ms
^(a?){n}a{n}$ on n a's, one match each, after an untimed warm-up, median of 5:
  n=16 | java.util.regex      1.07 ms | NFA simulation  0.003 ms
  n=20 | java.util.regex     19.72 ms | NFA simulation  0.018 ms
  n=24 | java.util.regex    348.84 ms | NFA simulation  0.010 ms
```

- **Ordinary pattern, 200,000 strings of 40 letters:** `java.util.regex` 282.7–312.0 ms, my NFA simulation 250.0–287.3 ms, my DFA 18.3–19.6 ms. The NFA simulation landed in the same range as Java, and the DFA was several times faster than both. The DFA does one array lookup per letter; the NFA updates a set of up to 17 states per letter; Java's backtracker has an optimised compiled node tree, and on this pattern backtracks little. A production NFA engine is much faster than mine (as I know it, RE2 and Rust's `regex` use DFAs whenever they can, and literal prefilters).
- **The pattern's language was simply "at least two c's":** the 17-state NFA became a 3-state DFA. Subset construction found the simplification that I missed when writing the comment.
- **`^(a?){n}a{n}$`:** Java 1.07–7.55 ms at n = 16, 15.2–19.7 ms at n = 20 and 283.4–357.5 ms at n = 24; the NFA 0.003–0.020, 0.007–0.035 and 0.007–0.012 ms. From n = 20 to 24, Java's time grew 18–19 times across the runs (2⁴ = 16 if each letter doubled the work; the read counts in section 3 grew about ×2.1 per letter, so about 20). These are single matches, so JIT warm-up and noise move them; the read counts are the steadier evidence. Extrapolating ×2 per letter, n = 30 would take tens of seconds. The NFA's work grows with n², and its times stayed under a millisecond.
- **What this doesn't measure:** `find()` on long texts (searching adds a loop over start positions, or a `.*` prefix in an automaton), Unicode classes, capture groups (an NFA needs more bookkeeping per thread to report them, as I know it), or a production engine like RE2/J.

## 5. Patterns in production practice
> **In one line:** keep untrusted input away from backtracking blow-ups, and keep untrusted patterns away from a backtracking engine altogether.
>
> **Picture:** the maze owner's rules for visitors.

- **Untrusted input, your pattern:** avoid nested and overlapping repeats (`(a+)+`, `(a|a?)+`, `(.*a){k}`), bound input length before matching, and prefer possessive quantifiers or atomic groups where backtracking can't help (Day 38).
- **Untrusted patterns (users type a regex):** use a linear-time engine. As I know it: RE2/J in Java, `regexp` in Go, `regex` in Rust. Or bound the work: a counting `CharSequence` like this lesson's can throw once a read budget is spent, which stops `java.util.regex` mid-match (I didn't run that here).
- **Measure work, not time:** a counting `CharSequence` (as here) shows growth per extra character without timing noise. Add a test with a 30-character adversarial input for every regex on a request path.
- **Don't use a regex where a scanner is clearer:** a hand-written check or a split is often faster and can't backtrack.
- **Literal search:** for a fixed string use `indexOf`, and for many fixed strings use an Aho-Corasick automaton (the practice set builds one). Engines do this internally as prefilters, as I know it.
- **DFAs in your own code:** for a fixed, simple language (a protocol state machine, a lexer), a table-driven DFA is fast and its worst case is obvious.

## 6. Java built-ins used today, explained
> **In one line:** the JDK pieces behind the experiment.
>
> **Picture:** the explorer's kit.

| API | What it does | Notes |
|---|---|---|
| `Pattern.compile(p).matcher(cs).matches()` | backtracking full match | accepts any `CharSequence`, so reads can be counted |
| `CharSequence` | `charAt`, `length`, `subSequence` | the engine reads only through these |
| `Matcher.find()` / `group()` | leftmost-first search | alternation order matters |
| `PatternSyntaxException.getDescription()` | the error without the pointer line | e.g. "Dangling meta character '*'" |
| `record` | the AST node and the counting wrapper | Day 54 |
| `java.util.function.IntPredicate` | the backtracker's continuation ("does the rest match from here?") | a lambda per choice point |
| `HashMap<String, Integer>` | DFA state ids keyed by the sorted NFA set | `Arrays.toString` as a key: simple, not fast |

## 7. Common mistakes
> **In one line:** most regex outages are a backtracking engine meeting a pattern with many ways to match the same text.
>
> **Picture:** the explorer lost at the same fork a million times.

1. **Nested or overlapping repeats** on input users control: `(a?){n}a{n}` took 11,534,335 reads at n = 20.
2. **Trusting the JDK's guard:** it covered `(a+)+b` (k² reads), not `(a+)+b\1` (6,291,454 reads at k = 22).
3. **Letting users supply patterns** to `java.util.regex`.
4. **Expecting POSIX longest match:** `a|ab` finds `a`.
5. **Building a full DFA eagerly** for patterns with "n-th from the end" structure: 65,537 states at n = 16.
6. **A star over something that can match empty** in a hand-written backtracker: an infinite loop without a progress check.
7. **Testing a regex only on matching inputs:** the slow case is usually a near-miss that fails at the end.
8. **Timing regexes on a laptop** and calling them safe: count work against input length instead.

## 8. Every-corner checklist
> **In one line:** the questions to ask of any regex in a service.
>
> **Picture:** the maze inspector's list.

- [ ] Who controls the input? Who controls the pattern?
- [ ] Is the input length bounded before matching?
- [ ] Any repeat inside a repeat, or alternatives that overlap (`a|a?`, `\w|\d`)?
- [ ] A backreference or lookaround (only backtracking engines have them)?
- [ ] Near-miss inputs tested (a long run that fails on the last character)?
- [ ] Could `indexOf`, `split` or a small hand scanner do it?
- [ ] For user-supplied patterns: a linear-time engine or a work budget.

## 9. Interview questions with answers
> **In one line:** short, precise answers.
>
> **Picture:** the maze designer's interview.

1. **Why is `java.util.regex` vulnerable to ReDoS?** It backtracks: it explores one path at a time, and some patterns have exponentially many paths over the same text. `^(a?){n}a{n}$` doubled its reads per extra letter here.
2. **What is a Thompson NFA?** An automaton built from the parse tree with at most one state per pattern character, simulated by keeping the set of current states. Its work is at most input length × states.
3. **Why don't RE2-style engines support backreferences?** A backreference can require remembering an unbounded string; finite automata can't, and the known algorithms for backreferences are exponential in the worst case (as I know it, the problem is NP-hard).
4. **How big can a DFA get?** Exponential in the pattern: 2ⁿ + 1 states for "the n-th letter from the end is a", minimal. Hence lazy DFAs.
5. **What is a lazy DFA?** Build DFA states only when the input reaches them, cache them, and bound the cache. Here it built 1,977 states for 2,000 letters instead of 65,537.
6. **Why does `a|ab` find `a`?** Leftmost-first semantics: the first alternative that leads to a match wins. POSIX requires the longest.
7. **Is `(a+)+b` exponential in Java?** Not on JDK 21: k² reads here, because of a guard against repeated failures in nested greedy loops (as I know it). Variants with backreferences or bounded repeats still blow up.
8. **How do you make a pattern safe on a backtracking engine?** Remove ambiguity (one way to match each piece), use possessive or atomic groups, anchor it, bound the input, and test near-misses while counting work.
9. **How would you let users search with regexes?** A linear-time engine (RE2/J), a pattern-length limit, and a timeout or read budget anyway.
10. **When would you write a DFA yourself?** For a small fixed language on a hot path: a lexer, a protocol state machine, a validator. One table lookup per character.

## 10. Scenario-based questions
> **In one line:** apply it to real failures.
>
> **Picture:** the maze on a busy day.

1. **One request pins a CPU at 100% for minutes; the thread dump shows deep `java.util.regex.Pattern$...` frames (Day 38).** A backtracking blow-up. Find the pattern and the input; reproduce with a counting `CharSequence`; rewrite the pattern without nested or overlapping repeats; cap the input length.
2. **Your log-search product lets customers type regexes.** Run them on a linear-time engine (RE2/J), reject backreferences up front, cap pattern size and DFA memory, and still set a per-query time budget.
3. **A validation regex passes all tests but times out in production on one customer's data.** The tests only used valid inputs; add near-miss inputs of growing length and check that the work grows linearly.
4. **A WAF rule set has 5,000 literal keywords and is slow.** Replace the alternation with an Aho-Corasick automaton (one pass over the text for all keywords), or let the engine's literal prefilter do it.
5. **A lexer written with 30 regexes tried in order is a hotspot.** Combine the token rules into one DFA (as lexer generators do) and scan each character once.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the maze-building homework and pocket card.

- **Practice:** [Day 75 practice problems](day-75-practice-problems.md): 12 problems checked against Python (shunting-yard to postfix, Thompson NFA size, NFA simulation, backtracking step counts, subset construction, DFA minimisation, leftmost-longest matching, KMP, Aho-Corasick, nullable and first sets, Brzozowski derivatives, and counting matched strings with a DFA).
- **Quick revision:**
  - Backtracking: simple, features (backreferences, lookaround), exponential worst case.
  - NFA simulation: a set of states, input × states work, no backreferences.
  - DFA: one lookup per letter, possibly 2ⁿ states; build it lazily.
  - Java guards `(a+)+`, not `(a?){n}a{n}` or `(a+)+b\1`.
  - Untrusted pattern: linear engine. Untrusted input: unambiguous pattern, bounded length.
