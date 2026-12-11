# Day 89: Design a Keyword Filter on Aho-Corasick (the piece behind banned-word filters, PII and secret scanners in logs, `grep -F` with many words, and intrusion-detection signatures: all the patterns go into one trie, every node gets a **fail link** to the longest suffix of its text that is also in the trie and a **dictionary link** to the nearest pattern among those suffixes, so one pass over the text finds every occurrence of every pattern; on 10,000 patterns over 200,000 characters one pass took 6,427–9,311 us on this box, or 928–2,080 us as flat arrays, against 283,395–397,947 us for `indexOf` once per pattern)

**Goal:**
- Design a **multi-keyword matcher**: build it once from a set of patterns, then answer for any text: every match (`findAll`), whether there is any (`containsAny`), the text with every matched character starred (`mask`), and a non-overlapping choice of matches, leftmost first and longest at each start (`leftmostLongest`), with an `ignoreCase` option.
- Get the details right:
  - **The trie:** one node per distinct prefix of the patterns; a node where a pattern ends remembers it.
  - **Fail links:** for each node, the longest proper suffix of its text that is also a node; built breadth first, so a node's link uses the links of shorter nodes, and found by walking **as many levels up as needed**, not one.
  - **Dictionary links:** for each node, the nearest node on its fail chain where a pattern ends, so `she` also reports `he`, and `aaa` also reports `aa` and `a`.
  - **The scan:** on a character with no edge, follow fail links until an edge exists or the root is reached; after each character, report the node's own pattern and every pattern on its dictionary chain.
  - **Rules:** an empty pattern is refused; a duplicate pattern counts once; regex characters are plain text; `ignoreCase` lowercases both the patterns and the text.
- Know what interviewers probe: why not one `indexOf` per pattern or one big regex, what a fail link is and why breadth first, why dictionary links, the complexity, how matches are chosen for masking, word boundaries (the Scunthorpe problem), Unicode and case, streaming text in chunks, and sharing one matcher across threads.
- Ready for: "Design a profanity filter for a chat app", "Scan every log line for 5,000 secret patterns", "Implement multi-pattern search", "Find all dictionary words inside a string", "How does `grep -F` search for many words at once?".

**Run:** `javac FilterLab.java && java FilterLab` on JDK 21 (about 1.5 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design's 2,000 random runs, and an experiment). The timed part uses the lab's classes: `javac FilterLab.java FilterTimed.java && java FilterTimed` (about 5 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `FilterLab` printed the same output on 6 runs (md5 `489ecdfb`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **The model** knows nothing about tries: it keeps the distinct patterns in a list and tries every pattern at every position of the text with `startsWith`, then sorts the matches by end position, longest first (the order the automaton reports them in). Its `leftmostLongest` walks the text and, at each position, takes the longest pattern that starts there and jumps past it; its `mask` stars every match.
  - **Each random run** picks 1 to 8 patterns of 1 to 4 letters from a tiny alphabet (`abc`, or `abAB` with `ignoreCase` in about 1 run in 4), with a duplicate now and then and an empty pattern about 1 time in 30, then scans 10 random texts of 0 to 40 letters. Matcher and model must agree on whether the patterns are accepted and, for every text, on `findAll`, `mask`, `leftmostLongest` and `containsAny`. A tiny alphabet makes overlaps, shared prefixes and long fail chains common.
  - 2,000 runs gave 8,811 patterns and 17,040 texts, in which the model found 165,852 matches.
- `FilterTimed` checks that the trie, the array version and `indexOf` count the same matches on every row before printing it; the regex count is printed beside its time. Its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **Edges are a `HashMap<Character, Node>`:** simple and works for any `char`, but slow (section 8); `FilterTimed` also builds the flat-array version for a 27-character alphabet to show the difference.
  - **No word boundaries, no normalisation of look-alike characters** (`b@d`, full-width letters): section 11.
  - **`ignoreCase` uses `toLowerCase(Locale.ROOT)` on the whole text,** which is right for ASCII but can change the length of some Unicode strings, and then the offsets no longer point into the original text (section 8).
- **Things I changed after a run:**
  - **A planted bug survived the tests.** I had planted "a mismatch skips a character"; it turned out to behave exactly like "a mismatch follows only one fail link", and no test needed two fail links in a row during the scan. I renamed it to what it really does and extended test 4 with a second case (`abcx`, `bcy`, `cz` on `abcz`) that needs two fail links while searching; the first case needs two levels while building.
  - **The `ignoreCase` bug failed 0 of 2,000 random runs:** `new Random(seed).nextInt(4)` is never 0 for the seeds 1 to 2,000 (the first value from small, consecutive seeds is badly spread), so no run used `ignoreCase`. The random runs now scramble the seed (`seed * 0x9E3779B97F4A7C15L`); the counts below are from that version.
  - **The first `FilterTimed` runs were unfair to `indexOf`:** with 10 patterns it took about 1,500 us, but the same work at the end of the run took about 250 us. The counting method hadn't been fully compiled yet (the JIT turns `indexOf` into fast vector code only once its caller is compiled by the optimising compiler). The warm-up now calls each counting method 20,000 times on a short piece of the text first, and a last row repeats 10 new patterns to show the first row is now warm.
- **What the runs showed:**
  - **Trie size:** 5,000 random words (35,270 characters) made 25,304 nodes; 28.3% of the characters were shared by prefix.
  - **Timed, 200,000 characters:** the trie with `HashMap` edges took 2,516–6,779 us with 10 patterns and 6,427–9,311 us with 10,000; the array version 460–964 us and 928–2,080 us; `indexOf` per pattern 262–692 us and 283,395–397,947 us; one regex alternation 5,930–8,267 us with 10 patterns and 698,245–831,587 us with 1,000.
- It builds on Day 45 (the trie behind autocomplete), Day 88 (the radix-tree router) and Day 5 (concurrency: safe publication).

---

## 1. Words you need today
> **In one line:** pattern, match, trie, node depth, proper suffix, fail link, dictionary link, goto, automaton, overlapping matches, leftmost-longest, masking.
>
> **Picture:** a reader with one finger on the text and the other on a map of every banned word; when the next letter leads nowhere on the map, the finger jumps to the longest ending of what was just read that is still the beginning of some word.

- **Pattern:** a keyword to find, such as `heck`. **Match:** a pattern and where it starts in the text: `heck@13`.
- **Trie:** a tree with one character per edge; the path from the root to a node spells that node's text. Patterns that share a beginning share nodes.
- **Depth:** the length of a node's text. The root has depth 0.
- **Proper suffix:** an ending shorter than the whole: the proper suffixes of `she` are `he`, `e` and the empty string.
- **Fail link:** from a node, to the node for the longest proper suffix of its text that is also in the trie. `she` → `he` when `he` is a pattern prefix; otherwise eventually the root.
- **Dictionary link (output link):** from a node, to the nearest node on its fail chain where a pattern ends. It lets the scan report every pattern that ends at this character without walking the whole fail chain.
- **Goto:** the trie edge for the next character, if there is one.
- **Automaton:** the trie plus the links: a machine whose state is the node, moved by each character of the text.
- **Overlapping matches:** `aa` in `aaaa` occurs at 0, 1 and 2; `findAll` reports all of them.
- **Leftmost-longest:** a way to pick non-overlapping matches: scan left to right, at each start take the longest match, skip past it.
- **Masking:** replacing the characters of matched text with `*`.

## 2. Requirements
> **In one line:** build once from a pattern set, refusing empty patterns; then, for any text, report every match, mask every matched character, or choose non-overlapping matches, in time proportional to the text plus the matches.
>
> **Picture:** the map is drawn once; then every message is read with one finger, once.

- **Functional:** `new Matcher(patterns, ignoreCase)` throws `IllegalArgumentException` for an empty pattern; `findAll(text)`, `containsAny(text)`, `mask(text)`, `leftmostLongest(text)`.
- **Guarantees:**
  - **Every match, including the ones inside others** (test 1: `she`, `he` and `hers` in `ushers`), and nothing for no match or an empty text (test 2).
  - **Overlapping copies** are all reported (test 3).
  - **Fail links that go up more than one level** are right, both when building and when scanning (test 4).
  - **Every pattern that ends at a position is reported,** through chains of dictionary links (test 5).
  - **A duplicate pattern counts once** (test 6); **an empty pattern is refused** (test 7).
  - **`ignoreCase` folds both sides** (test 8).
  - **`mask` stars every matched character,** overlapping matches included (test 9).
  - **`leftmostLongest`** takes the longest at the leftmost start and never overlaps (test 10).
  - **The trie shares prefixes:** `he`, `she`, `his`, `hers` make 10 nodes (test 11).
  - **Patterns are plain text:** `a.b`, `x*`, `(y)` match only themselves (test 12).
- **Not required today:** word boundaries, look-alike characters, wildcards inside patterns, changing the pattern set without rebuilding.

## 3. Entities and responsibilities
> **In one line:** a node, the matcher that builds the automaton and scans, a brute-force model, and the test machinery.
>
> **Picture:** the map's junctions, the reader, and an inspector who checks every word at every position by hand.

- **`Node`:** `next` (edges by character), `fail`, `dict`, `word` (the pattern ending here, or `null`), `depth`.
- **`Matcher`:** the constructor (insert every pattern, then link breadth first), `findAll` (the scan), `containsAny`, `leftmostLongest` and `mask` (built on `findAll`); counter `nodes`.
- **`Match`:** a record of `start` and `word`.
- **`Model`:** the brute-force reference (section 7 header).
- **The test machinery:** `suite()` (12 tests), `failsOf(mutant)`, `run(seed)` (one random run against the model), `experiments()`.

## 4. The flow
> **In one line:** insert every pattern into the trie; link the nodes level by level; scan the text one character at a time, falling back along fail links on a miss and reporting along dictionary links on every step.
>
> **Picture:** draw the roads, then the detour signs; then drive the text, taking a detour whenever the road ends.

1. **Insert:** for each pattern (refuse it if empty, lowercase it if `ignoreCase`), walk from the root, creating a node for each missing character; mark the last node with the pattern. A second copy finds the node already marked and changes nothing.
2. **Link, breadth first:** the root's children fail to the root. Then, for each node `u` taken from the queue and each child `v` on character `c`: start at `f = u.fail` and, while `f` isn't the root and has no edge `c`, move `f = f.fail`. Then `v.fail` is `f`'s child on `c` if it exists (and isn't `v` itself, which happens only at depth 1), else the root. Finally `v.dict` is `v.fail` if a pattern ends there, else `v.fail.dict`.
3. **Scan:** state `s = root`. For each character `c` at position `i`: while `s` isn't the root and has no edge `c`, `s = s.fail`; then take the edge if there is one, else stay at the root. If a pattern ends at `s`, report it at `i − length + 1`; then follow `s.dict`, `s.dict.dict`, … reporting each.
4. **`mask`** stars every reported range; **`leftmostLongest`** sorts the matches by start and then longest first and keeps each one that starts at or after the end of the last one kept.

## 5. APIs
> **In one line:** a constructor and four reads.
>
> **Picture:** the reader's four answers.

- `Matcher(Collection<String> patterns, boolean ignoreCase)`: `IllegalArgumentException` for an empty pattern.
- `List<Match> findAll(String text)`: every match, ordered by end position, longest first at the same end.
- `boolean containsAny(String text)`; `String mask(String text)`; `List<Match> leftmostLongest(String text)`.
- In production `containsAny` would stop at the first match instead of collecting them all (section 11).

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random runs failed (of 2,000).
>
> **Picture:** the reader's rule card.

1. **A fail link walks up as many levels as needed when it's built.** For `xyzq` with `yzw` and `zq` in the trie, `xyz` fails to `yz`, but `yz` has no `q`; one more step, to `z`, finds `zq`. Stopping after one step links `xyzq` to the root and loses `zq` (1 test, 761 runs).
2. **Dictionary links report the patterns hidden inside a longer one.** Without them, the scan at the `e` of `she` reports `she` but not `he` (5 tests, 1,017 runs).
3. **Dictionary links are followed to the end of the chain.** One hop finds `aa` inside `aaa` but not `a` (1 test, 176 runs).
4. **On a miss the scan follows fail links, never restarts at the root.** Restarting forgets that the last characters read may begin another pattern: after `abc` a `z` must continue from `c` to find `cz` (4 tests, 1,278 runs).
5. **On a miss the scan follows fail links until one has the edge.** Stopping after one link is the bug in decision 1, but at scan time: `abc` → `bc` has no `z`, so one more step to `c` is needed (1 test, 1,200 runs).
6. **A match's start is `i − length + 1`.** Off by one shifts every match and every mask (9 tests, 1,692 runs).
7. **Duplicates count once.** Keeping both reports every match of that pattern twice (1 test, 773 runs).
8. **An empty pattern is refused.** Accepting it marks the root as a pattern, so the scan reports empty matches all over the text (1 test, 296 runs).
9. **`ignoreCase` lowercases the patterns too.** Lowering only the text means `Bad` never matches anything (1 test, 401 runs).
10. **`mask` stars every match, not just a non-overlapping choice.** With `abc` and `bcd` in `xabcdx`, leftmost-longest keeps only `abc`, and the `d` stays visible (1 test, 959 runs).
11. **Leftmost-longest prefers the longest at a start.** Taking the shortest picks `a@0` out of `a`, `ab`, `abc` on `abcd`, which leaves `bcd@1` free: `[a@0, bcd@1]` instead of `[abc@0, d@3]` (1 test, 895 runs).
12. **Leftmost-longest never overlaps.** Letting a later start inside the last match through gives overlapping replacements (1 test, 1,332 runs).

**Where Aho-Corasick loses, by design:** with a handful of patterns, a vectorised `indexOf` per pattern is faster (section 10); the `HashMap` trie takes, by my estimate, over a hundred bytes per node with its map and entries (several MB for 10,000 patterns), and the flat-array version takes alphabet × nodes × 4 bytes; the pattern set is fixed at build time, so adding a word means rebuilding; and it finds exact strings only, so `b@d`, `baaad` or `b a d` need a normalisation step first (section 11).

## 7. The full program
> **In one line:** the matcher, the model, the tests, the random runs and an experiment, in one file.
>
> **Picture:** the map, the reader, the inspector and a survey of a big map.

```java
import java.util.*;
import java.util.function.*;

public class FilterLab {                                                        // Day 89: a keyword filter on Aho-Corasick: a trie of the patterns, fail links, dictionary links
    static String BUG = "";                                                     // the planted bugs: each name turns one rule off
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static final String[] MUTANTS = { "a fail link looks only one level up", "no dictionary links: only the node's own pattern is reported",
        "dictionary links are followed one hop only", "a mismatch restarts at the root", "a mismatch follows only one fail link",
        "a match's start is off by one", "duplicate patterns are kept twice", "an empty pattern is accepted", "ignoreCase lowers the text but not the patterns",
        "mask stars only the leftmost-longest matches", "leftmost-longest takes the shortest at a start", "leftmost-longest lets matches overlap" };

    record Match(int start, String word) { public String toString() { return word + "@" + start; } }

    static final class Node {
        final Map<Character, Node> next = new HashMap<>();                      // trie edges
        Node fail, dict;                                                        // fail: longest proper suffix that is a trie node; dict: nearest terminal on the fail chain
        String word;                                                            // the pattern ending here, or null
        final int depth; Node(int d) { depth = d; }
    }

    static final class Matcher {
        final Node root = new Node(0); final boolean ignoreCase; int nodes = 1;
        Matcher(Collection<String> patterns, boolean ignoreCase) {
            this.ignoreCase = ignoreCase;
            List<String> seen = new ArrayList<>();
            for (String p0 : patterns) {
                if (p0.isEmpty() && !bug("an empty pattern is accepted")) throw new IllegalArgumentException("empty pattern");
                String p = ignoreCase && !bug("ignoreCase lowers the text but not the patterns") ? p0.toLowerCase(Locale.ROOT) : p0;
                Node n = root;
                for (char c : p.toCharArray()) { Node m = n.next.get(c); if (m == null) { m = new Node(n.depth + 1); n.next.put(c, m); nodes++; } n = m; }
                if (n.word == null || bug("duplicate patterns are kept twice")) { if (n.word != null) seen.add(p); n.word = p; }
            }
            dupes = seen;
            ArrayDeque<Node> q = new ArrayDeque<>(); root.fail = root;
            for (Node c : root.next.values()) { c.fail = root; q.add(c); }      // depth 1: fail to the root
            while (!q.isEmpty()) {                                              // breadth first, so every shorter node's links are ready
                Node u = q.poll();
                for (Map.Entry<Character, Node> e : u.next.entrySet()) {
                    char c = e.getKey(); Node v = e.getValue(), f = u.fail;
                    if (!bug("a fail link looks only one level up")) while (f != root && !f.next.containsKey(c)) f = f.fail;
                    Node t = f.next.get(c); v.fail = t != null && t != v ? t : root;
                    v.dict = v.fail.word != null ? v.fail : v.fail.dict;          // the nearest pattern among v's proper suffixes
                    q.add(v);
                }
            }
        }
        final List<String> dupes;
        List<Match> findAll(String text0) {
            String text = ignoreCase ? text0.toLowerCase(Locale.ROOT) : text0; List<Match> out = new ArrayList<>(); Node s = root;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (bug("a mismatch restarts at the root")) { if (!s.next.containsKey(c)) s = root; }
                else while (s != root && !s.next.containsKey(c)) { s = s.fail; if (bug("a mismatch follows only one fail link")) break; }
                Node t = s.next.get(c); s = t != null ? t : root;
                int off = bug("a match's start is off by one") ? 0 : 1;
                if (s.word != null) { out.add(new Match(i - s.word.length() + off, s.word)); if (bug("duplicate patterns are kept twice")) for (String d : dupes) if (d.equals(s.word)) out.add(new Match(i - d.length() + off, d)); }
                if (!bug("no dictionary links: only the node's own pattern is reported"))
                    for (Node d = s.dict; d != null; d = bug("dictionary links are followed one hop only") ? null : d.dict) out.add(new Match(i - d.word.length() + off, d.word));
            }
            return out;
        }
        boolean containsAny(String text) { return !findAll(text).isEmpty(); }
        List<Match> leftmostLongest(String text) {
            List<Match> all = new ArrayList<>(findAll(text));
            all.sort(Comparator.comparingInt(Match::start).thenComparing(m -> bug("leftmost-longest takes the shortest at a start") ? m.word().length() : -m.word().length()));
            List<Match> out = new ArrayList<>(); int end = 0;
            for (Match m : all) if (m.start() >= end || (bug("leftmost-longest lets matches overlap") && (out.isEmpty() || m.start() > out.get(out.size() - 1).start()))) { out.add(m); end = m.start() + m.word().length(); }
            return out;
        }
        String mask(String text) {
            char[] c = text.toCharArray();
            for (Match m : bug("mask stars only the leftmost-longest matches") ? leftmostLongest(text) : findAll(text))
                for (int i = m.start(); i < m.start() + m.word().length() && i < c.length && i >= 0; i++) c[i] = '*';
            return new String(c);
        }
    }

    // ---------------- the model: no trie; try every pattern at every position ----------------
    static final class Model {
        final List<String> ps = new ArrayList<>(); final boolean ic;
        Model(Collection<String> patterns, boolean ic) {
            this.ic = ic;
            for (String p : patterns) { if (p.isEmpty()) throw new IllegalArgumentException(); String q = ic ? p.toLowerCase(Locale.ROOT) : p; if (!ps.contains(q)) ps.add(q); }
        }
        List<Match> findAll(String t0) {
            String t = ic ? t0.toLowerCase(Locale.ROOT) : t0; List<Match> out = new ArrayList<>();
            for (int i = 0; i < t.length(); i++) for (String p : ps) if (t.startsWith(p, i)) out.add(new Match(i, p));
            out.sort(Comparator.comparingInt((Match m) -> m.start() + m.word().length()).thenComparing(m -> -m.word().length()));   // by end, longest first
            return out;
        }
        List<Match> leftmostLongest(String t0) {
            String t = ic ? t0.toLowerCase(Locale.ROOT) : t0; List<Match> out = new ArrayList<>();
            for (int i = 0; i < t.length(); ) {
                String best = null; for (String p : ps) if (t.startsWith(p, i) && (best == null || p.length() > best.length())) best = p;
                if (best == null) i++; else { out.add(new Match(i, best)); i += best.length(); }
            }
            return out;
        }
        String mask(String t) { char[] c = t.toCharArray(); for (Match m : findAll(t)) for (int i = m.start(); i < m.start() + m.word().length(); i++) c[i] = '*'; return new String(c); }
    }

    // ---------------- tests ----------------
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String err; try { err = body.get(); } catch (RuntimeException e) { err = "threw " + e; }
        if (err == null) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name + ": " + err); }
        if (!quiet && err == null) System.out.println("  ok   " + name);
    }
    static String same(Object got, Object want) { return Objects.equals(String.valueOf(got), String.valueOf(want)) ? null : "got " + got + ", want " + want; }
    static Matcher m(String... ps) { return new Matcher(List.of(ps), false); }
    static void suite() {
        test("1. the classic: he, she, his, hers in \"ushers\"", () -> same(m("he", "she", "his", "hers").findAll("ushers"), "[she@1, he@2, hers@2]"));
        test("2. no match, and an empty text", () -> same(m("abc").findAll("ababab") + " " + m("abc").findAll("") + " " + m("abc").containsAny("xxabcxx"), "[] [] true"));
        test("3. overlapping copies of one pattern", () -> same(m("aa").findAll("aaaa"), "[aa@0, aa@1, aa@2]"));
        test("4. fail links two levels up, when building and when searching", () -> same(m("xyzq", "yzw", "zq").findAll("xyzq") + " " + m("abcx", "bcy", "cz").findAll("abcz"), "[xyzq@0, zq@2] [cz@2]"));
        test("5. dictionary links chain through every suffix", () -> same(m("a", "aa", "aaa").findAll("aaa"), "[a@0, aa@0, a@1, aaa@0, aa@1, a@2]"));
        test("6. duplicate patterns count once", () -> same(m("ab", "ab", "b").findAll("ab"), "[ab@0, b@1]"));
        test("7. an empty pattern is rejected", () -> { try { m("ok", ""); return "accepted"; } catch (IllegalArgumentException e) { return null; } });
        test("8. ignoreCase folds both sides", () -> same(new Matcher(List.of("Bad", "WORD"), true).findAll("a bAd Word"), "[bad@2, word@6]"));
        test("9. mask covers overlapping matches", () -> same(m("abc", "bcd").mask("xabcdx"), "x****x"));
        test("10. leftmost-longest skips what it took", () -> same(m("a", "ab", "abc", "bcd", "d").leftmostLongest("abcd") + " " + m("ab", "bcd").leftmostLongest("abcd"), "[abc@0, d@3] [ab@0]"));
        test("11. node count for he, she, his, hers", () -> same(m("he", "she", "his", "hers").nodes, 10));
        test("12. regex characters are plain text", () -> same(m("a.b", "x*", "(y)").findAll("axb a.b x* (y)"), "[a.b@4, x*@8, (y)@11]"));
    }
    static int failsOf(String mutant) { BUG = mutant; int f0 = failed; quiet = true; suite(); quiet = false; BUG = ""; return failed - f0; }

    // ---------------- random runs against the model ----------------
    static String run(long seed, long[] st) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); boolean ic = r.nextInt(4) == 0; int np = 1 + r.nextInt(8); List<String> ps = new ArrayList<>();
        String alpha = ic ? "abAB" : "abc";
        for (int i = 0; i < np; i++) {
            if (r.nextInt(30) == 0) { ps.add(""); continue; }
            if (i > 0 && r.nextInt(8) == 0) { ps.add(ps.get(r.nextInt(i))); continue; }   // a duplicate now and then
            StringBuilder b = new StringBuilder(); int len = 1 + r.nextInt(4); for (int k = 0; k < len; k++) b.append(alpha.charAt(r.nextInt(alpha.length()))); ps.add(b.toString());
        }
        Matcher a; Model mo; String ra, rm;
        try { a = new Matcher(ps, ic); ra = "ok"; } catch (IllegalArgumentException e) { a = null; ra = "invalid"; }
        try { mo = new Model(ps, ic); rm = "ok"; } catch (IllegalArgumentException e) { mo = null; rm = "invalid"; }
        if (!ra.equals(rm)) return "build " + ps + ": " + ra + " vs " + rm;
        st[0] += np; if (a == null) return null;
        for (int k = 0; k < 10; k++) {
            StringBuilder b = new StringBuilder(); int len = r.nextInt(41); for (int j = 0; j < len; j++) b.append(alpha.charAt(r.nextInt(alpha.length()))); String t = b.toString();
            String x = a.findAll(t) + "|" + a.mask(t) + "|" + a.leftmostLongest(t) + "|" + a.containsAny(t);
            List<Match> fm = mo.findAll(t); String y = fm + "|" + mo.mask(t) + "|" + mo.leftmostLongest(t) + "|" + !fm.isEmpty();
            st[1]++; st[2] += fm.size();
            if (!x.equals(y)) return ps + (ic ? " ignoreCase" : "") + " on \"" + t + "\": " + x + " vs " + y;
        }
        return null;
    }
    static String[] runs(long[][] st) { String[] res = new String[2_001]; for (int sd = 1; sd <= 2_000; sd++) res[sd] = run(sd, st[sd]); return res; }

    static void experiments() {
        System.out.println("experiment: a filter of 5,000 random lowercase words (4 to 10 letters, seed 89)");
        Random r = new Random(89); Set<String> words = new LinkedHashSet<>();
        while (words.size() < 5_000) { int len = 4 + r.nextInt(7); StringBuilder b = new StringBuilder(); for (int i = 0; i < len; i++) b.append((char) ('a' + r.nextInt(26))); words.add(b.toString()); }
        Matcher mt = new Matcher(words, false); long chars = 0; for (String w : words) chars += w.length();
        int[] failDepth = new int[11]; int toRoot = 0, withDict = 0; ArrayDeque<Node> q = new ArrayDeque<>(mt.root.next.values());
        while (!q.isEmpty()) { Node n = q.poll(); failDepth[Math.min(10, n.fail.depth)]++; if (n.fail == mt.root) toRoot++; if (n.dict != null) withDict++; q.addAll(n.next.values()); }
        System.out.printf("  %,d pattern characters -> %,d trie nodes (%.1f%% shared by prefix)%n", chars, mt.nodes, 100.0 * (chars + 1 - mt.nodes) / chars);
        System.out.printf("  fail links: %,d to the root, %,d to depth 1, %,d to depth 2, %,d deeper; %,d nodes have a dictionary link%n", toRoot, failDepth[1], failDepth[2], Arrays.stream(failDepth, 3, 11).sum(), withDict);
        Matcher demo = new Matcher(List.of("darn", "heck", "dang", "an"), true);
        String text = "Darn it, the hecking DANGER sign";
        System.out.println("  " + text + " -> mask: " + demo.mask(text) + "; leftmost-longest: " + demo.leftmostLongest(text));
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][3]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd; }
            System.out.printf("  %-58s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][3]; String[] res = runs(st); long[] stats = new long[3]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 3; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; if (realBad <= 5) System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (1 to 8 random patterns, then 10 random texts; matcher vs model): real design fails %d of 2,000%n", realBad);
        System.out.printf("  patterns given %,d; texts scanned %,d; matches found by the model %,d%n", stats[0], stats[1], stats[2]);
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  ok   1. the classic: he, she, his, hers in "ushers"
  ok   2. no match, and an empty text
  ok   3. overlapping copies of one pattern
  ok   4. fail links two levels up, when building and when searching
  ok   5. dictionary links chain through every suffix
  ok   6. duplicate patterns count once
  ok   7. an empty pattern is rejected
  ok   8. ignoreCase folds both sides
  ok   9. mask covers overlapping matches
  ok   10. leftmost-longest skips what it took
  ok   11. node count for he, she, his, hers
  ok   12. regex characters are plain text
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  a fail link looks only one level up                        killed by 1 test  | random runs: fails   761 of 2,000; first: seed 2
  no dictionary links: only the node's own pattern is reported killed by 5 tests | random runs: fails 1,017 of 2,000; first: seed 4
  dictionary links are followed one hop only                 killed by 1 test  | random runs: fails   176 of 2,000; first: seed 23
  a mismatch restarts at the root                            killed by 4 tests | random runs: fails 1,278 of 2,000; first: seed 2
  a mismatch follows only one fail link                      killed by 1 test  | random runs: fails 1,200 of 2,000; first: seed 2
  a match's start is off by one                              killed by 9 tests | random runs: fails 1,692 of 2,000; first: seed 1
  duplicate patterns are kept twice                          killed by 1 test  | random runs: fails   773 of 2,000; first: seed 2
  an empty pattern is accepted                               killed by 1 test  | random runs: fails   296 of 2,000; first: seed 17
  ignoreCase lowers the text but not the patterns            killed by 1 test  | random runs: fails   401 of 2,000; first: seed 12
  mask stars only the leftmost-longest matches               killed by 1 test  | random runs: fails   959 of 2,000; first: seed 2
  leftmost-longest takes the shortest at a start             killed by 1 test  | random runs: fails   895 of 2,000; first: seed 4
  leftmost-longest lets matches overlap                      killed by 1 test  | random runs: fails 1,332 of 2,000; first: seed 2
  12/12 mutants killed
random runs (1 to 8 random patterns, then 10 random texts; matcher vs model): real design fails 0 of 2,000
  patterns given 8,811; texts scanned 17,040; matches found by the model 165,852
experiment: a filter of 5,000 random lowercase words (4 to 10 letters, seed 89)
  35,270 pattern characters -> 25,304 trie nodes (28.3% shared by prefix)
  fail links: 26 to the root, 676 to depth 1, 19,532 to depth 2, 5,069 deeper; 23 nodes have a dictionary link
  Darn it, the hecking DANGER sign -> mask: **** it, the ****ing ****ER sign; leftmost-longest: [darn@0, heck@13, dang@21]
```

## 8. How the built-in pieces work inside
> **In one line:** `HashMap<Character, Node>` for edges (with boxing), `ArrayDeque` as the breadth-first queue, `toLowerCase(Locale.ROOT)`, `String.indexOf` as a vectorised intrinsic, and `Pattern` alternation, which backtracks.
>
> **Picture:** the reader's tools, and the two rivals' tools.

- **`HashMap<Character, Node>` for edges:** each lookup boxes the `char` into a `Character` (`Character.valueOf` returns cached objects for 0 to 127, so ASCII doesn't allocate, but it still hashes, indexes a table and follows a pointer to an entry and then to the node). That's why the lab's scan cost 13–47 ns a character in `FilterTimed`. The flat-array version in `FilterTimed` stores the next state for every (state, character) pair in one `int[]`, so a step is one multiply, one add and one array read:
  ```java
  s = delta[s * A + code(text.charAt(i))];   // no fail links at scan time: they are folded into delta when it's built
  k += out[s];                              // how many patterns end here, dictionary chain included
  ```
  Building `delta` breadth first: a missing edge from state `s` on `c` copies `delta[fail(s) * A + c]`, which is already filled because `fail(s)` is shallower. That turns the automaton into a DFA: exactly one step per character, no fail-link loop.
- **`ArrayDeque` as the queue:** a circular array; `add` and `poll` are O(1). Breadth first guarantees that every node's fail target, which is shallower, already has its own links when the node is processed.
- **`String.toLowerCase(Locale.ROOT)`:** `Locale.ROOT` avoids the Turkish rule where `I` lowercases to a dotless `ı`. Some characters change length: `"İ".toLowerCase(Locale.ROOT)` is two `char`s (`i` plus a combining dot), so offsets found in the lowered text can point past the right place in the original. A production filter maps each character separately (`Character.toLowerCase(int)`) or keeps an offset map.
- **`String.indexOf(String, from)`:** for Latin-1 strings, the JIT replaces the search with vector instructions that compare many bytes at once once its caller is compiled by the optimising compiler; here that was 0.14–0.20 ns a character per pattern at 10,000 patterns (section 10). Its cost is one pass per pattern: k patterns read the text k times.
- **`Pattern.compile("a|b|c")` and `Matcher.find()`:** `java.util.regex` is a backtracking engine; at each position it tries the alternatives in order, so k alternatives cost up to k attempts per position, which is why 1,000 alternatives took 698,245–831,587 us here. It also reports leftmost-first, non-overlapping matches (the first alternative that fits, not the longest), so it can't replace `findAll`. `Pattern.quote` wraps each word in `\Q…\E` so `.` and `*` are plain text.
- **`List.sort` with a `Comparator` chain:** `leftmostLongest` sorts by start, then by length descending; TimSort is stable and O(m log m) for m matches.

## 9. Dry run of four tests
> **In one line:** follow four tests through the automaton by hand.
>
> **Picture:** one finger on the text, a pencil on the map.

1. **Test 1, `he`, `she`, `his`, `hers` in `ushers`:** the trie has 10 nodes: root, `h`, `he`*, `her`, `hers`*, `hi`, `his`*, `s`, `sh`, `she`* (test 11 counts them). Fail links: `h`, `s` → root; `he`, `hi`, `her` → root; `sh` → `h`; `she` → `he`; `his`, `hers` → `s`. Dictionary link: `she` → `he`. Scan: `u` no edge, stay at the root; `s` → `s`; `h` → `sh`; `e` → `she`: report `she@1`, then its dictionary link `he@2`; `r`: `she` has no `r`, fail to `he`, which has one → `her`; `s` → `hers`: report `hers@2`. Result `[she@1, he@2, hers@2]`.
2. **Test 4, two levels up:** `xyzq`, `yzw`, `zq`. Building: `xy` fails to `y`; `xyz` fails to `yz` (`y` has a `z`); for `xyzq`, start at `yz`: no `q`; go to `yz.fail` = `z`, which has `q`: `xyzq` fails to `zq`, and since `zq` is a pattern, `xyzq.dict = zq`. Scanning `xyzq` follows edges all the way and reports `xyzq@0` and `zq@2`. Second case, `abcx`, `bcy`, `cz` on `abcz`: after `abc`, `z` has no edge; fail to `bc`, still no `z`; fail to `c`, which has one: `cz@2`.
3. **Test 5, chains of dictionary links:** `a`, `aa`, `aaa` on `aaa`. `aaa` fails to `aa`, which fails to `a`; all three are patterns, so `aaa.dict = aa`, `aa.dict = a`. Position 0: `a@0`. Position 1: `aa@0`, then `a@1`. Position 2: `aaa@0`, `aa@1`, `a@2`.
4. **Test 10, leftmost-longest:** `a`, `ab`, `abc`, `bcd`, `d` on `abcd`: all matches are `a@0`, `ab@0`, `abc@0`, `bcd@1`, `d@3`. Sorted by start, longest first: take `abc@0` (it ends at 3), skip `ab@0`, `a@0` and `bcd@1` (it starts before 3), take `d@3`. With only `ab` and `bcd`, the result is `[ab@0]`: leftmost-longest is greedy, so it doesn't look for the choice that covers the most text.

## 10. Concurrency and time: sharing one matcher and what a scan costs, timed
> **In one line:** build once, then only read, so any number of threads can scan with one matcher; the scan state is a local variable; on many patterns one pass beats one pass per pattern by a wide margin, but on a few patterns the vectorised `indexOf` wins.
>
> **Picture:** one printed map handed to every reader; each reader keeps a finger of their own.

```java
import java.util.*;
import java.util.regex.*;

public class FilterTimed {                                                      // Day 89, timed: Aho-Corasick vs indexOf per pattern vs one regex alternation
    static long best(java.util.function.LongSupplier f, long[] out) {           // best of 3 passes, in microseconds; out[0] = the count
        long b = Long.MAX_VALUE; for (int i = 0; i < 3; i++) { long t0 = System.nanoTime(); out[0] = f.getAsLong(); b = Math.min(b, System.nanoTime() - t0); } return b / 1000;
    }
    static int rowsDone = 0;
    static final class Dfa {                                                     // the same automaton as flat arrays: next state for every (state, character) precomputed, a count of patterns ending at each state
        final int[] delta; final int[] out; static final int A = 27;            // alphabet: 'a'..'z' and the space (index 26)
        static int code(char c) { return c == ' ' ? 26 : c - 'a'; }
        Dfa(FilterLab.Matcher m) {
            Map<FilterLab.Node, Integer> id = new HashMap<>(); List<FilterLab.Node> order = new ArrayList<>(); ArrayDeque<FilterLab.Node> q = new ArrayDeque<>(List.of(m.root));
            while (!q.isEmpty()) { FilterLab.Node n = q.poll(); id.put(n, order.size()); order.add(n); q.addAll(n.next.values()); }   // breadth first: a fail target always gets a smaller id
            delta = new int[order.size() * A]; out = new int[order.size()];
            for (int s = 0; s < order.size(); s++) {
                FilterLab.Node n = order.get(s); int f = n == m.root ? 0 : id.get(n.fail);
                out[s] = (n.word != null ? 1 : 0) + (n == m.root ? 0 : out[f]);
                for (int c = 0; c < A; c++) { FilterLab.Node g = n.next.get(c == 26 ? ' ' : (char) ('a' + c)); delta[s * A + c] = g != null ? id.get(g) : n == m.root ? 0 : delta[f * A + c]; }
            }
        }
        long count(String text) { long k = 0; int s = 0; for (int i = 0; i < text.length(); i++) { s = delta[s * A + code(text.charAt(i))]; k += out[s]; } return k; }
    }
    static long countIndexOf(String text, Collection<String> ws) { long k = 0; for (String w : ws) for (int i = text.indexOf(w); i >= 0; i = text.indexOf(w, i + 1)) k++; return k; }
    public static void main(String[] a) {
        Random r = new Random(891); int TEXT = 200_000; StringBuilder sb = new StringBuilder(TEXT);
        for (int i = 0; i < TEXT; i++) sb.append(r.nextInt(6) == 0 ? ' ' : (char) ('a' + r.nextInt(26)));
        String text = sb.toString();
        { List<String> warm = new ArrayList<>(); Random wr = new Random(1); while (warm.size() < 8) warm.add(Long.toString(wr.nextLong() & 0xFFFFFFFL, 36));   // warm-up: 20,000 calls on a short text, so the JIT compiles both methods fully
          FilterLab.Matcher wm = new FilterLab.Matcher(warm, false); String part = text.substring(0, 2_000); long s = 0; for (int i = 0; i < 20_000; i++) { s += wm.findAll(part).size(); s += countIndexOf(part, warm); s += new Dfa(wm).count(part); } if (s == 42) System.out.print(""); }
        System.out.printf("text: %,d random characters (letters and spaces); patterns: random words of 4 to 7 letters; best of 3 passes%n", TEXT);
        System.out.printf("%9s %12s %13s %13s %15s %14s %12s%n", "patterns", "matches", "Aho-Corasick", "as an array", "indexOf each", "regex a|b|c", "trie nodes");
        for (int n : new int[]{10, 100, 1_000, 10_000, 10}) {
            Set<String> ws = new LinkedHashSet<>();
            while (ws.size() < n) { int len = 4 + r.nextInt(4); StringBuilder w = new StringBuilder(); for (int i = 0; i < len; i++) w.append((char) ('a' + r.nextInt(26))); ws.add(w.toString()); }
            FilterLab.Matcher m = new FilterLab.Matcher(ws, false); long[] c1 = new long[1], c2 = new long[1], c3 = new long[1];
            long tAc = best(() -> m.findAll(text).size(), c1);
            long tIx = best(() -> countIndexOf(text, ws), c2);
            Dfa dfa = new Dfa(m); long[] c4 = new long[1]; long tDf = best(() -> dfa.count(text), c4);
            if (c1[0] != c2[0] || c1[0] != c4[0]) throw new AssertionError("counts differ " + c1[0] + " " + c2[0] + " " + c4[0]);
            String rx = "-";
            if (n <= 1_000) {
                StringJoiner j = new StringJoiner("|"); for (String w : ws) j.add(Pattern.quote(w)); Pattern p = Pattern.compile(j.toString());
                long tRx = best(() -> { long k = 0; java.util.regex.Matcher mm = p.matcher(text); while (mm.find()) k++; return k; }, c3);
                rx = String.format("%,d us (%,d)", tRx, c3[0]);
            }
            if (n == 10 && m.nodes > 0 && rowsDone++ > 0) System.out.println("  again, 10 new patterns after the 10,000 row:");
            System.out.printf("%,9d %,12d %,10d us %,10d us %,12d us %14s %,12d%n", n, c1[0], tAc, tDf, tIx, rx, m.nodes);
        }
        System.out.println("(the regex counts non-overlapping leftmost-first matches, so its count can be lower; 10,000 alternatives were not timed)");
    }
}
```

Real output (JDK 21):

```text
text: 200,000 random characters (letters and spaces); patterns: random words of 4 to 7 letters; best of 3 passes
 patterns      matches  Aho-Corasick   as an array    indexOf each    regex a|b|c   trie nodes
       10            0      2,798 us        573 us          291 us   6,880 us (0)           52
      100            6      4,441 us        541 us        3,414 us  72,386 us (6)          481
    1,000           59      4,375 us        711 us       32,104 us 762,271 us (59)        3,951
   10,000          527      6,793 us      1,038 us      316,854 us              -       33,466
  again, 10 new patterns after the 10,000 row:
       10            0      2,873 us        544 us          258 us   7,914 us (0)           58
(the regex counts non-overlapping leftmost-first matches, so its count can be lower; 10,000 alternatives were not timed)
```

- **The trie with `HashMap` edges stays near one pass whatever the number of patterns:** 2,516–6,779 us with 10, 6,427–9,311 us with 10,000 (bigger tries miss the CPU cache more, and there are more matches to collect). `indexOf` grows with every pattern: 262–692 us, 2,926–3,876 us, 29,316–35,076 us, 283,395–397,947 us. At 10,000 patterns the trie was 42–47 times faster.
- **With few patterns, `indexOf` wins:** at 10 patterns it took 262–692 us against 2,516–6,779 us for the trie, and at 100 they were close (2,926–3,876 against 3,654–6,552 us). The trie pays for its `HashMap` steps on every character; `indexOf` skims with vector instructions.
- **The flat-array version** took 460–964 us with 10 patterns and 928–2,080 us with 10,000, 4.5–7.2 times faster than the `HashMap` trie at 10,000 (it only counts matches, and matches were rare here, so collecting them would add little). It costs 27 × 4 bytes per node: 3.6 MB for 33,466 nodes.
- **One regex alternation** took 5,930–8,267 us, 66,628–72,386 us and 698,245–831,587 us for 10, 100 and 1,000 patterns: it tries the alternatives one by one at each position. I didn't time 10,000. Its counts (0, 6, 59) equal the others' only because matches were rare here.
- **The last row** repeats 10 new patterns after everything else: `indexOf` 237–436 us, close to the first row, which shows the warm-up worked (before I fixed it, the first row was 5 to 7 times slower than the last).
- **Thread safety:** the constructor builds every node, then nothing writes to them; `findAll` keeps its state `s` in a local variable. Publish the matcher safely (a `final` field, or a `volatile` reference) and share it among all request threads without locks.
- **Changing the word list at runtime:** build a new matcher off to the side and swap a `volatile Matcher` reference; scans in flight finish on the old one.
- **Streaming text** (a log tailer, a socket): keep the current state between chunks, so a pattern split across two chunks is still found; a match's start may then be in the previous chunk.

## 11. Extensibility: likely follow-ups
> **In one line:** word boundaries, normalisation, stop at the first match, payloads per pattern, streaming, and updates.
>
> **Picture:** more rules on the same reader.

- **Word boundaries (the Scunthorpe problem):** `class` contains `ass` and `Scunthorpe` contains a banned word. Check that the characters before and after a match aren't letters, or only match whole tokens. An allow-list of longer words (`classic`) that, when matched, hide the banned matches inside them also works.
- **Normalisation:** map look-alikes before scanning (`@` → `a`, `0` → `o`, full-width → ASCII, accents stripped with `Normalizer.normalize(s, NFKD)`), collapse repeated letters (`baaad` → `bad`), and drop separators (`b.a.d`), keeping an offset map back to the original text for masking.
- **Stop at the first match:** `containsAny` returns as soon as a node with a pattern (or a dictionary link) is reached.
- **Payloads:** store a category and a severity on each pattern node (`profanity: 2`, `secret: AWS key prefix`), and return them with the match.
- **Updates:** adding a pattern changes fail links all over the trie; rebuild and swap. With frequent small updates, keep a big automaton plus a small one for recent additions, and rebuild the big one now and then (the same idea as an LSM tree).
- **Huge pattern sets:** the flat array costs alphabet × nodes; use a double-array trie or sorted edge arrays to save memory, or shard the patterns over several automatons.

## 12. Common mistakes
> **In one line:** one pass per pattern, a giant regex, fail links one level deep, restarting at the root, no dictionary links, length-changing case folds, and masking only a chosen subset.

1. **Calling `indexOf` (or `contains`) once per pattern** when there are thousands: k passes over every text.
2. **One giant regex alternation:** backtracking tries the alternatives in order, and it reports leftmost-first, not all matches.
3. **Building fail links depth first,** before shorter nodes have theirs.
4. **Looking only one level up** for a fail link, or following only one fail link on a miss.
5. **Restarting at the root on a mismatch:** misses patterns that begin inside what was just read.
6. **No dictionary links:** misses patterns that are suffixes of others (`he` in `she`).
7. **Lowercasing the text but not the patterns,** or lowercasing in a way that changes lengths.
8. **Accepting an empty pattern.**
9. **Masking only the leftmost-longest choice:** overlapping matches leave banned characters visible.
10. **Matching without word boundaries** and blocking `class`.
11. **Editing the trie while other threads scan it.**

## 13. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.

- [ ] Empty patterns refused; duplicates collapsed; patterns are plain text.
- [ ] Fail links built breadth first, walking up as far as needed.
- [ ] Dictionary links followed to the end of the chain.
- [ ] Scan follows fail links on a miss, never restarts.
- [ ] Case folding on both sides, with lengths kept or an offset map.
- [ ] Word boundaries and normalisation decided for the use case.
- [ ] Overlaps handled: all matches for masking, a clear rule for replacing.
- [ ] Built once, shared read-only, swapped whole on change.
- [ ] State carried across chunks for streams.
- [ ] Memory checked: nodes × edge storage.

## 14. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **Why not `indexOf` per pattern?** It reads the text once per pattern: O(n × k). Aho-Corasick reads it once: O(n + total pattern length + matches).
2. **What is a fail link?** The node for the longest proper suffix of the current text that is still in the trie; on a miss, the scan continues from there instead of starting over.
3. **Why build them breadth first?** A node's fail target is shallower, so its own link must already exist; breadth first processes all shallower nodes first.
4. **Why dictionary links?** A pattern can end inside a longer match (`he` inside `she`); the dictionary link jumps straight to the next pattern on the fail chain, so reporting costs O(1) per match.
5. **What's the complexity?** Building: O(total pattern length) with hash edges (times the alphabet for a full DFA table). Scanning: O(n + matches); the fail-link walks add up to at most n, because each one lowers the depth, which only rises by one per character.
6. **How is it different from KMP?** KMP is Aho-Corasick with one pattern: the failure function is the fail links of a trie that is a single path.
7. **How would you mask overlapping banned words?** Star every match from `findAll`; don't use a non-overlapping choice.
8. **How do you avoid blocking `class`?** Word boundaries, or an allow-list of longer words that override the matches inside them.
9. **How do you scan a stream?** Keep the state between chunks.
10. **How would you share it across threads?** Immutable after construction, safely published; a new automaton for changes, swapped by one `volatile` write.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Users can't type 'classic' or the town 'Scunthorpe'."** No word boundaries; add them, or an allow-list.
2. **"`she` is caught but `he` isn't reported in the same word."** Dictionary links missing.
3. **"Adding the 3,000th banned word made message sending slow."** A loop of `contains` per word, or a regex alternation; move to one automaton.
4. **"Banned words written as `B@D` or `bаd` with a Cyrillic а get through."** No normalisation step.
5. **"A secret split across two log chunks wasn't found."** The scan state was reset per chunk.
6. **"Masked text still shows part of a word."** Masking a non-overlapping choice instead of every match.
7. **"After a word-list update, a few messages crashed the filter."** The trie was modified in place while threads scanned it; build and swap.

## 16. Quick revision
> **In one line:** the pocket card.

- **Practice:** [Day 89 practice problems](day-89-practice-problems.md): 6 change requests with model answers (A1–A6) and 6 Java problems (C1–C6).
- Trie of the patterns; fail link = longest proper suffix in the trie; dictionary link = nearest pattern on the fail chain.
- Build breadth first; walk up as far as needed; scan never restarts.
- Report own pattern plus the whole dictionary chain; start = i − length + 1.
- Empty refused, duplicates once, both sides lowercased, mask every match.
- One pass for any number of patterns: 6,427–9,311 us for 10,000 patterns here vs 283,395–397,947 us with `indexOf`; but `indexOf` wins for a handful.
