# Day 130: Design a .gitignore Matcher: Comments and Escapes, Negation with `!`, Directory-Only Patterns, Anchoring by a Slash, `*` `?` `[...]` and `**`, Last Match Wins, and Why `!logs/keep` Can't Rescue a File Inside an Ignored `logs/` (checked rule by rule against the real git)

**Goal:**
- Build the piece of git that decides which files `git add -A` skips, the same rules used by Docker's `.dockerignore`-like tools, editors' file trees and backup tools (their rules differ in small ways; today is git's):
  - **Parsing:** blank lines and `#` comments are skipped; `\#` and `\!` start a pattern with a real `#` or `!`; trailing spaces are dropped unless escaped (`a\ `); a leading `!` **negates** (re-includes); a trailing `/` means **directories only**.
  - **Anchoring:** a pattern with a slash at the start or in the middle (`/build`, `doc/*.txt`) matches the **path from the root**; a pattern without one (`*.log`, `build/`) matches the **name at any level**.
  - **Globs:** `*` (anything except `/`), `?` (one character except `/`), `[abc]`, `[a-z]`, `[!a]` (not `a`), `\x` (a literal x), and `**`: `**/` at the start or after a slash = zero or more directories, `/**` at the end = everything inside; any other `**` is just `*`.
  - **Deciding:** the **last** matching line wins; and if a **directory** is excluded, git never looks inside it, so no later `!` line can re-include a file in it.
- Get every corner right: `build/` vs a file named `build`, `/*.log` vs `logs/x.log`, `a/**` vs `a` itself, `doc/**/*.txt` vs `doc/a.txt` (zero directories), `x*y` vs `x/y`, `a**b` vs `a/x/b`, an unclosed `[`, a trailing backslash, `{a,b}` (no braces in git), the classic "ignore everything except `src/main.c`" recipe.
- Know the numbers: 51 hand rows and **12,419 file verdicts in 1,500 random repositories agree with the real git 2.47.3** on this box, 0 differences.
- Ready for: "Implement .gitignore matching", "Wildcard matching with * and ? (the LeetCode classic) plus `**`", "Why doesn't my `!` line work?", "Design a file-sync tool's ignore rules".

**Run:** `javac IgnoreLab.java && java IgnoreLab` on JDK 21 (about 2 s: 51 hand rows with explanations, 6,000 random globs against `java.util.regex`, 1,500 random repositories with two properties, then 11 planted bugs). `java IgnoreLab FILE` also writes the dump for `xcheck.py`. `javac BuiltIns.java IgnoreLab.java && java BuiltIns` shows the JDK pieces in Section 8.

**How this was verified, honestly:**
- `IgnoreLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `877bfbb3`), and the pasted output is a 7th. `BuiltIns` too (md5 `236414ed`, 3 runs).
- **From memory:** the rules as written in git's `gitignore` documentation, and git's internals (the `wildmatch` code, how `dir.c` stops at an excluded directory). **Every rule was then checked against the real git on this box** (version 2.47.3), not taken on trust.
- **What was checked on the box, not from memory:**
  - 51 hand rows give exactly the expected verdict; **all 51 also agree with the real git** (`xcheck.py` builds each in a fresh repository and runs `git add -A -n`, which lists the files git would add).
  - **6,000 random globs × 8 random paths**: my matcher equals a translation of the glob into `java.util.regex` (written separately).
  - **1,500 random repositories** (3–16 files up to 3 directories deep, 1–6 random `.gitignore` lines with `!`, leading and trailing slashes): two properties hold for every file (a file inside an excluded directory is ignored; appending `!path` re-includes it exactly when no parent directory is excluded).
  - **66,925 checks, 0 failed. 11 planted bugs** each fail at least one check.
- **An independent check:** `xcheck.py` gives the dump to **a Python matcher** (regular expressions, written the other way round) **and to the real git**: **0 of 12,419 file verdicts differ** for either, and git's verdict on the `.gitignore` file itself matches the Python matcher in all 1,500 repositories. A test of the test flips 100 verdicts in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - My first Python matcher stripped **all** trailing and leading slashes (`rstrip('/')`), so a generated line like `b//` became `b` and 85 verdicts differed; git agreed with Java (one slash is stripped; `b/` with a slash left is anchored and matches nothing). I changed Python to strip exactly one. The Java matcher didn't change.
  - My first test of the test reported 183 for 100 flips, because of the same Python bug; after the fix it reports 100.
  - I added two hand rows about braces (`{a,b}.c`) after the `BuiltIns` table showed the JDK's glob supports braces; git agreed that braces are literal. The md5 above is from after that change.
  - My first way of reading the hand rows from the Java source in `xcheck.py` split on `{ }` and broke on the brace rows; it now reads the string literals three at a time. The rows didn't change.

---

## 1. Words you need today
- **Ignore file (`.gitignore`):** a text file of patterns, one per line, telling git which untracked files to leave alone.
- **Pattern:** one line after parsing: a glob plus three flags (negated, directory-only, anchored).
- **Glob:** a wildcard pattern (`*.log`), simpler than a regular expression.
- **Negation (`!`):** a line that re-includes what earlier lines excluded.
- **Anchored:** matched against the whole path from the `.gitignore`'s folder, because the pattern contains a slash (at the start or in the middle).
- **Basename:** the last part of a path (`x.log` in `logs/deep/x.log`).
- **Directory-only:** a pattern ending in `/` that matches only directories.
- **Excluded directory:** a directory the rules exclude; git doesn't walk into it, so everything inside is ignored.
- **Memoisation:** remembering the answer of a sub-problem (here: "do tokens from i match the path from j?") so it's computed once.
- **Token:** one unit of a glob after scanning: a literal letter, `?`, `*`, a class `[...]`, "zero or more directories" (`**/`), or "everything" (`/**` at the end).
- **Last match wins:** among all lines that match a path, the one lowest in the file decides.

**Real-life analogy:** a school's "do not disturb" list on the staff-room door. "All Class 10 rooms" (a directory), "except 10-B's lab" (a negation), "any room called Store" (a name at any level). And if the whole Class 10 corridor is locked, nobody checks the "except 10-B's lab" note: you can't reach the lab.

## 2. Requirements
**Functional:**
- `parse(text)`: lines to rules, keeping the line number and text for explanations.
- `ignored(rules, path)`: the verdict for a file path relative to the root, using git's walk (an excluded parent wins).
- `why(rules, path)`: the deciding line and the directory it hit, like `git check-ignore -v`.
- Exactly git's behaviour for `*`, `?`, `[...]`, `[!...]`, `\`, `**`, `!`, trailing `/`, leading or middle `/`, comments, blank lines and trailing spaces.

**Non-functional:**
- Linear-ish matching: no exponential backtracking on `*a*a*a*a*b` (the memo bounds the work by tokens × path length).
- Predictable: the same input always gives the same answer; invalid patterns (unclosed `[`, a trailing `\`) never match instead of crashing.

**Out of scope (Section 11):** nested `.gitignore` files in subfolders, `.git/info/exclude` and the global excludes file, case-insensitive file systems, `[[:alpha:]]` classes.

## 3. Entities and responsibilities
| Piece | Responsibility | Lab name |
|---|---|---|
| Line parser | comments, escapes, trailing spaces, `!`, trailing `/`, anchoring | `parse`, `trimTrailingSpaces` |
| Rule | glob + negate + dirOnly + anchored + line | `Rule` |
| Tokenizer | glob to tokens, `**` cases, classes | `tokens`, `Tok` |
| Matcher | tokens vs a path, memoised | `glob`, `m`, `inSet` |
| Decider | last matching rule for one path | `decide`, `excludedHere` |
| Walker | parents first, then the file | `ignored` |
| Explainer | the deciding line | `why` |

## 4. The flow
**`logs/*` then `!logs/keep`, for the file `logs/keep`:**
1. Parents first: is the directory `logs` excluded? `logs/*` needs something after `logs/`, so it doesn't match `logs`. `!logs/keep` doesn't match either. No rule: the directory is not excluded, so git walks into it.
2. The file: `logs/*` matches `logs/keep` (anchored, `*` = `keep`): excluded so far. `!logs/keep` matches too and comes later: **re-included**. Verdict: kept.

**`logs/` then `!logs/keep`:** step 1 already says the directory `logs` is excluded (`logs/` matches a directory named `logs` at any level), so git never reads `logs/keep`, and the `!` line is never used. Verdict: ignored. This is the most common `.gitignore` surprise.

## 5. APIs
```java
List<Rule> parse(String gitignoreText);
boolean ignored(List<Rule> rules, String path);        // path relative to the .gitignore's folder, '/' separators, a file
Rule decide(List<Rule> rules, String path, boolean isDir);   // the last matching rule, or null
String why(List<Rule> rules, String path);             // "ignored by line 1 'logs/' on the directory logs/"
boolean glob(String pattern, String path);             // the glob alone, pathname rules (* and ? never cross '/')
```
- Paths use `/` on every OS; the caller converts Windows paths.
- A real library adds a `Matcher` per folder for nested `.gitignore` files and caches directory verdicts during a walk.

## 6. The key design decisions
1. **Tokenize once, then match.** The `**` rules depend on what is around the stars (a slash before and after, or the end), so decide that while scanning, not while matching.
2. **`*` and `?` never match `/`** in a path (`STAR_CROSSES_SLASH` fails 997 glob checks and 2 rows; `QMARK_MATCHES_SLASH` fails 220 glob checks).
3. **`**/` matches zero directories too:** `doc/**/*.txt` matches `doc/a.txt` (`DSTAR_NEEDS_DIR` fails 532 glob checks and 2 rows).
4. **Memoise (token, position).** A naive backtracking matcher can take exponential time on many stars; with the memo every pair is solved once.
5. **A slash anywhere except the end anchors.** `doc/x` is anchored even without a leading slash (`ANCHOR_ONLY_LEADING` fails 6 rows).
6. **Unanchored patterns test the basename**, so `*.c` matches `src/a.c` (`BASENAME_FULLPATH` fails 3 rows).
7. **Directory-only is a flag, not part of the glob** (`NO_DIR_ONLY` fails 2 rows: `build/` started matching a file named `build`).
8. **Last match wins** (`FIRST_MATCH_WINS` fails 4 rows: `*.c` then `!keep.c` stopped working).
9. **Parents first; an excluded directory ends the question** (`REINCLUDE_IN_EXCLUDED_DIR` fails 5 rows).
10. **Parse exactly like git:** `[!a]` is "not a" (`CLASS_NEGATION_IGNORED` fails 464 glob checks and 2 rows), trailing spaces are dropped (`TRAILING_SPACE_KEPT` fails 1 row), `\#` is a pattern, not a comment (`COMMENT_ESCAPE_IGNORED` fails 1 row).
11. **Invalid patterns match nothing** (an unclosed `[`, a trailing `\`), the same as git on this box.

## 7. The full program
```java
import java.util.*; import java.util.regex.*; import java.io.*;
public class IgnoreLab {   // a .gitignore matcher: parse the lines, match globs (* ? [..] ** \), last match wins, no re-including inside an excluded directory
    static String BUG = "";                                            // a planted bug's name, or "" for the correct matcher
    record Rule(String glob, boolean negate, boolean dirOnly, boolean anchored, int line, String text) {}
    // ---- 1. parsing one .gitignore ----
    static List<Rule> parse(String file) {
        List<Rule> out = new ArrayList<>(); String[] lines = file.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i];
            if (s.startsWith("#")) continue;                               // a comment ("\#" is a pattern that starts with #)
            if (!BUG.equals("TRAILING_SPACE_KEPT")) s = trimTrailingSpaces(s);
            if (s.isEmpty()) continue;                                     // a blank line separates groups, nothing else
            boolean neg = false; if (s.startsWith("!")) { neg = true; s = s.substring(1); }
            if (BUG.equals("COMMENT_ESCAPE_IGNORED") && s.startsWith("\\#")) continue;
            boolean dir = false; if (s.endsWith("/") && !BUG.equals("NO_DIR_ONLY")) { dir = true; s = s.substring(0, s.length() - 1); }
            else if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
            if (s.isEmpty()) continue;
            boolean anchored = BUG.equals("ANCHOR_ONLY_LEADING") ? s.startsWith("/") : s.indexOf('/') >= 0;   // a slash at the start or in the middle anchors
            if (s.startsWith("/")) s = s.substring(1);
            out.add(new Rule(s, neg, dir, anchored, i + 1, lines[i])); }
        return out; }
    static String trimTrailingSpaces(String s) {                           // drop trailing spaces, but keep one escaped by a backslash ("a\ " stays "a\ ")
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == ' ') { int bs = 0; for (int k = end - 2; k >= 0 && s.charAt(k) == '\\'; k--) bs++; if (bs % 2 == 1) break; end--; }
        return s.substring(0, end); }
    // ---- 2. the glob, turned into tokens ----
    static final int LIT = 0, ANY = 1, STAR = 2, CLASS = 3, DIRS = 4, REST = 5;
    record Tok(int kind, char c, String set, boolean neg) {}
    static List<Tok> tokens(String p) {                                    // null means "this pattern can never match" (an unclosed [ or a trailing \)
        List<Tok> t = new ArrayList<>();
        for (int i = 0; i < p.length(); i++) { char c = p.charAt(i);
            if (c == '\\') { if (i + 1 == p.length()) return null; t.add(new Tok(LIT, p.charAt(++i), null, false)); }
            else if (c == '?') t.add(new Tok(ANY, c, null, false));
            else if (c == '[') { int j = i + 1; boolean neg = false;
                if (j < p.length() && (p.charAt(j) == '!' || p.charAt(j) == '^') && !BUG.equals("CLASS_NEGATION_IGNORED")) { neg = true; j++; }
                int start = j; if (j < p.length() && p.charAt(j) == ']') j++;          // a ] right after [ or [! is a member
                while (j < p.length() && p.charAt(j) != ']') j++;
                if (j >= p.length()) return null;
                t.add(new Tok(CLASS, c, p.substring(start, j), neg)); i = j; }
            else if (c == '*') { int j = i; while (j < p.length() && p.charAt(j) == '*') j++;
                boolean atStart = i == 0 || p.charAt(i - 1) == '/';
                if (j - i >= 2 && atStart && j < p.length() && p.charAt(j) == '/') { t.add(new Tok(DIRS, c, null, false)); i = j; }   // "**/" = zero or more directories
                else if (j - i >= 2 && atStart && j == p.length()) { t.add(new Tok(REST, c, null, false)); i = j - 1; }       // "/**" at the end = everything inside
                else { t.add(new Tok(STAR, c, null, false)); i = j - 1; } }                                                  // any other run of * is one *
            else t.add(new Tok(LIT, c, null, false)); }
        return t; }
    static boolean inSet(String set, char c) {
        for (int i = 0; i < set.length(); i++) {
            if (i + 2 < set.length() && set.charAt(i + 1) == '-') { if (set.charAt(i) <= c && c <= set.charAt(i + 2)) return true; i += 2; }
            else if (set.charAt(i) == c) return true; }
        return false; }
    // ---- 3. matching tokens against a path (memoised: each (token, position) pair is solved once) ----
    static boolean glob(String pattern, String s) { List<Tok> t = tokens(pattern); return t != null && m(t, 0, s, 0, new Boolean[t.size() + 1][s.length() + 1]); }
    static boolean m(List<Tok> t, int ti, String s, int si, Boolean[][] memo) {
        if (memo[ti][si] != null) return memo[ti][si];
        boolean r;
        if (ti == t.size()) r = si == s.length();
        else { Tok k = t.get(ti); boolean more = si < s.length(); char c = more ? s.charAt(si) : 0;
            switch (k.kind()) {
                case LIT -> r = more && c == k.c() && m(t, ti + 1, s, si + 1, memo);
                case ANY -> r = more && (c != '/' || BUG.equals("QMARK_MATCHES_SLASH")) && m(t, ti + 1, s, si + 1, memo);
                case CLASS -> r = more && c != '/' && (inSet(k.set(), c) != k.neg()) && m(t, ti + 1, s, si + 1, memo);
                case STAR -> { r = false; for (int j = si; j <= s.length(); j++) { if (m(t, ti + 1, s, j, memo)) { r = true; break; }
                        if (j < s.length() && s.charAt(j) == '/' && !BUG.equals("STAR_CROSSES_SLASH")) break; } }
                case DIRS -> { r = !BUG.equals("DSTAR_NEEDS_DIR") && m(t, ti + 1, s, si, memo);
                        for (int j = si; j < s.length() && !r; j++) if (s.charAt(j) == '/') r = m(t, ti + 1, s, j + 1, memo); }
                default -> r = true; } }                                                 // REST matches whatever is left
        return memo[ti][si] = r; }
    // ---- 4. one path against the rules: the last matching rule decides ----
    static Rule decide(List<Rule> rules, String path, boolean isDir) {
        String base = path.substring(path.lastIndexOf('/') + 1); Rule hit = null;
        for (Rule r : rules) {
            if (r.dirOnly() && !isDir) continue;
            boolean ok = r.anchored() || BUG.equals("BASENAME_FULLPATH") ? glob(r.glob(), path) : glob(r.glob(), base);
            if (ok) { hit = r; if (BUG.equals("FIRST_MATCH_WINS")) break; } }
        return hit; }
    static boolean excludedHere(List<Rule> rules, String path, boolean isDir) { Rule r = decide(rules, path, isDir); return r != null && !r.negate(); }
    // ---- 5. a file in the tree: excluded if any parent directory is excluded (git never looks inside it), else by its own rules ----
    static boolean ignored(List<Rule> rules, String path) {
        if (!BUG.equals("REINCLUDE_IN_EXCLUDED_DIR"))
            for (int i = path.indexOf('/'); i >= 0; i = path.indexOf('/', i + 1)) if (excludedHere(rules, path.substring(0, i), true)) return true;
        return excludedHere(rules, path, false); }
    static String why(List<Rule> rules, String path) {   // like "git check-ignore -v": which line decided, and for which directory
        for (int i = path.indexOf('/'); i >= 0; i = path.indexOf('/', i + 1)) { String d = path.substring(0, i); Rule r = decide(rules, d, true);
            if (r != null && !r.negate()) return "ignored by line " + r.line() + " '" + r.text() + "' on the directory " + d + "/"; }
        Rule r = decide(rules, path, false);
        return r == null ? "not ignored (no rule matches)" : r.negate() ? "not ignored: line " + r.line() + " '" + r.text() + "' re-includes it" : "ignored by line " + r.line() + " '" + r.text() + "'"; }
    // ---- an independent oracle for the glob alone: translate to java.util.regex ----
    static String toRegex(String p) {
        StringBuilder b = new StringBuilder(); int i = 0;
        while (i < p.length()) { char c = p.charAt(i);
            if (c == '\\') { if (i + 1 == p.length()) return null; b.append(Pattern.quote(String.valueOf(p.charAt(i + 1)))); i += 2; }
            else if (c == '?') { b.append("[^/]"); i++; }
            else if (c == '[') { int j = p.indexOf(']', i + 2 + (i + 1 < p.length() && "!^".indexOf(p.charAt(i + 1)) >= 0 ? 1 : 0)); if (j < 0) return null;
                int s = i + 1; boolean neg = "!^".indexOf(p.charAt(s)) >= 0; if (neg) s++;
                StringBuilder set = new StringBuilder(); for (int k = s; k < j; k++) { char x = p.charAt(k); set.append(x == '-' && k > s && k < j - 1 ? "-" : Pattern.quote(String.valueOf(x)).replace("\\Q", "").replace("\\E", "").replaceAll("([\\[\\]\\\\^&-])", "\\\\$1")); }
                b.append(neg ? "[^/" : "[").append(set).append("]"); i = j + 1; }
            else if (c == '*') { int j = i; while (j < p.length() && p.charAt(j) == '*') j++;
                boolean seg = (i == 0 || p.charAt(i - 1) == '/') && j - i >= 2;
                if (seg && j < p.length() && p.charAt(j) == '/') { b.append("(?:.*/)?"); i = j + 1; } else if (seg && j == p.length()) { b.append(".*"); i = j; } else { b.append("[^/]*"); i = j; } }
            else { b.append(Pattern.quote(String.valueOf(c))); i++; } }
        return b.toString(); }
    // ---- checks ----
    static int fails, checks;
    static void ok(boolean c, String what) { checks++; if (!c) { if (fails < 4 && BUG.isEmpty()) System.out.println("  FAILED: " + what); fails++; } }
    static final String[][] ROWS = {   // .gitignore (lines joined by |), path, expected: I = ignored, K = kept
        {"*.log", "x.log", "I"}, {"*.log", "logs/deep/x.log", "I"}, {"*.log", "x.log.txt", "K"}, {"/*.log", "logs/x.log", "K"}, {"/*.log", "x.log", "I"},
        {"build/", "build/out.o", "I"}, {"build/", "build", "K"}, {"build/", "src/build/a", "I"}, {"/build/", "src/build/a", "K"}, {"doc/*.txt", "doc/a.txt", "I"},
        {"doc/*.txt", "doc/sub/a.txt", "K"}, {"doc/**/*.txt", "doc/sub/a.txt", "I"}, {"doc/**/*.txt", "doc/a.txt", "I"}, {"**/logs", "a/b/logs/x", "I"}, {"**/logs", "logs", "I"},
        {"a/**", "a/x", "I"}, {"a/**", "a", "K"}, {"*.c|!keep.c", "keep.c", "K"}, {"!keep.c|*.c", "keep.c", "I"}, {"logs/|!logs/keep", "logs/keep", "I"},
        {"logs/*|!logs/keep", "logs/keep", "K"}, {"logs/*|!logs/keep", "logs/x", "I"}, {"/*|!/src/|/src/*|!/src/main.c", "src/main.c", "K"}, {"/*|!/src/|/src/*|!/src/main.c", "src/util.c", "I"},
        {"/*|!/src/|/src/*|!/src/main.c", "README", "I"}, {"\\#notes", "#notes", "I"}, {"#notes", "#notes", "K"}, {"\\!x", "!x", "I"}, {"!x", "x", "K"},
        {"a.txt   ", "a.txt", "I"}, {"a\\ ", "a ", "I"}, {"a\\ ", "a", "K"}, {"[ab].c", "b.c", "I"}, {"[!ab].c", "b.c", "K"}, {"[!ab].c", "c.c", "I"}, {"[a-c]?", "bz", "I"},
        {"x?y", "x/y", "K"}, {"x*y", "x/y", "K"}, {"a**b", "a/x/b", "K"}, {"a**b", "axxb", "I"}, {"a/b", "x/a/b", "K"}, {"[]x]", "]", "I"}, {"[", "[", "K"}, {"x\\", "x\\", "K"},
        {"src/*.c", "src/a.c", "I"}, {"*.c", "src/a.c", "I"}, {"**", "any/thing", "I"}, {"*/", "a/b", "I"}, {"*/", "b", "K"}, {"{a,b}.c", "b.c", "K"}, {"{a,b}.c", "{a,b}.c", "I"}};
    public static void main(String[] a) throws Exception {
        System.out.println("== hand rows: .gitignore (lines joined by |), path -> verdict and why");
        int shown = 0;
        for (String[] r : ROWS) { List<Rule> rules = parse(r[0].replace("|", "\n")); boolean ig = ignored(rules, r[1]);
            ok(ig == r[2].equals("I"), "row " + Arrays.toString(r));
            if (shown++ < 26) System.out.printf("  %-34s %-16s %s%n", r[0], r[1], why(rules, r[1])); }
        System.out.println("  ... " + (ROWS.length - 26) + " more rows checked the same way (" + ROWS.length + " in all)");
        // random globs vs the regex oracle
        Random R = new Random(13030); String alpha = "ab./"; int agree = 0, globs = 0;
        for (int i = 0; i < 6000; i++) {
            StringBuilder p = new StringBuilder(); int n = 1 + R.nextInt(7);
            for (int k = 0; k < n; k++) { int c = R.nextInt(12); p.append(c < 4 ? String.valueOf(alpha.charAt(c)) : c == 4 ? "?" : c == 5 ? "*" : c == 6 ? "**" : c == 7 ? "**/" : c == 8 ? "/**" : c == 9 ? "[ab]" : c == 10 ? "[!a]" : "[a-b]"); }
            String pat = p.toString(), rx = toRegex(pat); if (rx == null) continue; Pattern P = Pattern.compile(rx); globs++;
            for (int k = 0; k < 8; k++) { StringBuilder s = new StringBuilder(); int len = R.nextInt(8); for (int q = 0; q < len; q++) s.append("ab./".charAt(R.nextInt(4)));
                boolean mine = glob(pat, s.toString()), theirs = P.matcher(s).matches(); ok(mine == theirs, "glob " + pat + " vs '" + s + "' mine " + mine); if (mine) agree++; } }
        System.out.printf("== glob vs java.util.regex: %,d random globs x 8 random paths (%,d matches among them)%n", globs, agree);
        // random repositories: dump for xcheck.py (Python's own matcher and real git) and check two properties here
        String[] dirs = {"a", "b", "build", "src", "logs", "x.log"}, files = {"a", "b", "keep", "main.c", "x.log", ".env", "notes.txt", "b.c"};
        String[] pats = {"*.log", "*.c", "build", "build/", "a", "b/", "keep", "*", "src/*", "a/**", "**/b", "**/logs/", "a/**/keep", "[ab]", "[!a]*", "?.c", "\\#x", "#c", "",
            "logs/*", "x.lo?", "src/**/*.c", "b*", "**/*.log", "*/keep", "a/b", "*/", ".*", "src", "logs", "main.c", "a/*", "**", "build/**", "*.txt", "n*", "[a-c]", "b/**/a"};
        PrintWriter dump = a.length > 0 ? new PrintWriter(a[0]) : null; int cases = 1500, verdicts = 0, ignoredCount = 0;
        for (int c = 0; c < cases; c++) {
            TreeSet<String> tree = new TreeSet<>(); int nf = 3 + R.nextInt(14);
            for (int f = 0; f < nf; f++) { StringBuilder p = new StringBuilder(); int depth = R.nextInt(4); for (int d = 0; d < depth; d++) p.append(dirs[R.nextInt(dirs.length)]).append('/');
                String path = p + files[R.nextInt(files.length)]; boolean clash = false;
                for (String o : tree) if (o.startsWith(path + "/") || path.startsWith(o + "/")) clash = true;
                if (!clash) tree.add(path); }
            StringBuilder gi = new StringBuilder(); int nl = 1 + R.nextInt(6);
            for (int l = 0; l < nl; l++) { String s = pats[R.nextInt(pats.length)]; if (!s.isEmpty() && !s.startsWith("#")) { if (R.nextInt(4) == 0) s = "!" + s; if (R.nextInt(6) == 0 && !s.startsWith("!")) s = "/" + s; if (R.nextInt(8) == 0) s = s + "/"; }
                gi.append(s).append('\n'); }
            List<Rule> rules = parse(gi.toString()); StringBuilder line = new StringBuilder();
            for (String f : tree) { boolean ig = ignored(rules, f); verdicts++; if (ig) ignoredCount++; line.append(f).append(ig ? ":I " : ":K ");
                for (int i = f.indexOf('/'); i >= 0; i = f.indexOf('/', i + 1)) if (excludedHere(rules, f.substring(0, i), true)) ok(ig, "inside an excluded directory " + f);
                List<Rule> plus = parse(gi + "!" + f + "\n"); boolean parentOut = false;                         // appending "!path" re-includes it unless a parent is excluded
                for (int i = f.indexOf('/'); i >= 0; i = f.indexOf('/', i + 1)) parentOut |= excludedHere(plus, f.substring(0, i), true);
                ok(ignored(plus, f) == parentOut, "re-include " + f); }
            if (dump != null) { dump.println(gi.toString().replace("\n", "\u0001")); dump.println(line.toString().trim()); } }
        if (dump != null) dump.close();
        System.out.printf("== random repositories: %,d cases, %,d file verdicts (%,d ignored)%n", cases, verdicts, ignoredCount);
        System.out.printf("checks: %,d, failed: %d%n", checks, fails);
        String[] bugs = {"STAR_CROSSES_SLASH", "QMARK_MATCHES_SLASH", "DSTAR_NEEDS_DIR", "CLASS_NEGATION_IGNORED", "NO_DIR_ONLY", "FIRST_MATCH_WINS", "REINCLUDE_IN_EXCLUDED_DIR",
            "ANCHOR_ONLY_LEADING", "BASENAME_FULLPATH", "TRAILING_SPACE_KEPT", "COMMENT_ESCAPE_IGNORED"};
        int caught = 0; int keepF = fails, keepC = checks;
        for (String b : bugs) { BUG = b; fails = 0; checks = 0; int rowFails = 0;
            for (String[] r : ROWS) { List<Rule> rules = parse(r[0].replace("|", "\n")); if (ignored(rules, r[1]) != r[2].equals("I")) rowFails++; }
            Random Q = new Random(13030); int globFails = 0;
            for (int i = 0; i < 6000; i++) { StringBuilder p = new StringBuilder(); int n = 1 + Q.nextInt(7);
                for (int k = 0; k < n; k++) { int c = Q.nextInt(12); p.append(c < 4 ? String.valueOf(alpha.charAt(c)) : c == 4 ? "?" : c == 5 ? "*" : c == 6 ? "**" : c == 7 ? "**/" : c == 8 ? "/**" : c == 9 ? "[ab]" : c == 10 ? "[!a]" : "[a-b]"); }
                String pat = p.toString(); String rx; BUG = ""; rx = toRegex(pat); BUG = b; if (rx == null) continue; Pattern P = Pattern.compile(rx);
                for (int k = 0; k < 8; k++) { StringBuilder s = new StringBuilder(); int len = Q.nextInt(8); for (int q = 0; q < len; q++) s.append("ab./".charAt(Q.nextInt(4)));
                    if (glob(pat, s.toString()) != P.matcher(s).matches()) globFails++; } }
            BUG = ""; if (rowFails + globFails > 0) caught++;
            System.out.printf("  planted bug %-26s hand rows failed: %2d, glob checks failed: %,6d%n", b, rowFails, globFails); }
        System.out.println("planted bugs caught: " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
== hand rows: .gitignore (lines joined by |), path -> verdict and why
  *.log                              x.log            ignored by line 1 '*.log'
  *.log                              logs/deep/x.log  ignored by line 1 '*.log'
  *.log                              x.log.txt        not ignored (no rule matches)
  /*.log                             logs/x.log       not ignored (no rule matches)
  /*.log                             x.log            ignored by line 1 '/*.log'
  build/                             build/out.o      ignored by line 1 'build/' on the directory build/
  build/                             build            not ignored (no rule matches)
  build/                             src/build/a      ignored by line 1 'build/' on the directory src/build/
  /build/                            src/build/a      not ignored (no rule matches)
  doc/*.txt                          doc/a.txt        ignored by line 1 'doc/*.txt'
  doc/*.txt                          doc/sub/a.txt    not ignored (no rule matches)
  doc/**/*.txt                       doc/sub/a.txt    ignored by line 1 'doc/**/*.txt'
  doc/**/*.txt                       doc/a.txt        ignored by line 1 'doc/**/*.txt'
  **/logs                            a/b/logs/x       ignored by line 1 '**/logs' on the directory a/b/logs/
  **/logs                            logs             ignored by line 1 '**/logs'
  a/**                               a/x              ignored by line 1 'a/**'
  a/**                               a                not ignored (no rule matches)
  *.c|!keep.c                        keep.c           not ignored: line 2 '!keep.c' re-includes it
  !keep.c|*.c                        keep.c           ignored by line 2 '*.c'
  logs/|!logs/keep                   logs/keep        ignored by line 1 'logs/' on the directory logs/
  logs/*|!logs/keep                  logs/keep        not ignored: line 2 '!logs/keep' re-includes it
  logs/*|!logs/keep                  logs/x           ignored by line 1 'logs/*'
  /*|!/src/|/src/*|!/src/main.c      src/main.c       not ignored: line 4 '!/src/main.c' re-includes it
  /*|!/src/|/src/*|!/src/main.c      src/util.c       ignored by line 3 '/src/*'
  /*|!/src/|/src/*|!/src/main.c      README           ignored by line 1 '/*'
  \#notes                            #notes           ignored by line 1 '\#notes'
  ... 25 more rows checked the same way (51 in all)
== glob vs java.util.regex: 6,000 random globs x 8 random paths (3,669 matches among them)
== random repositories: 1,500 cases, 12,419 file verdicts (5,464 ignored)
checks: 66,925, failed: 0
  planted bug STAR_CROSSES_SLASH         hand rows failed:  2, glob checks failed:    997
  planted bug QMARK_MATCHES_SLASH        hand rows failed:  0, glob checks failed:    220
  planted bug DSTAR_NEEDS_DIR            hand rows failed:  2, glob checks failed:    532
  planted bug CLASS_NEGATION_IGNORED     hand rows failed:  2, glob checks failed:    464
  planted bug NO_DIR_ONLY                hand rows failed:  2, glob checks failed:      0
  planted bug FIRST_MATCH_WINS           hand rows failed:  4, glob checks failed:      0
  planted bug REINCLUDE_IN_EXCLUDED_DIR  hand rows failed:  5, glob checks failed:      0
  planted bug ANCHOR_ONLY_LEADING        hand rows failed:  6, glob checks failed:      0
  planted bug BASENAME_FULLPATH          hand rows failed:  3, glob checks failed:      0
  planted bug TRAILING_SPACE_KEPT        hand rows failed:  1, glob checks failed:      0
  planted bug COMMENT_ESCAPE_IGNORED     hand rows failed:  1, glob checks failed:      0
planted bugs caught: 11 of 11
```

**Reading the output:**
- The `why` column is the explanation a user needs: "ignored by line 1 'build/' on the directory src/build/" says the file was never even looked at.
- Rows 23–25 are the "ignore everything except" recipe: `/*` excludes the top level, `!/src/` re-includes the directory, `/src/*` excludes its contents, `!/src/main.c` re-includes one file. Each level must be re-opened before a file inside it can be re-included.
- The planted bugs show which check catches what: matcher bugs fail hundreds of random glob checks; rule bugs (anchoring, last match, parents) only show up in hand rows, which is why the hand rows were also checked against git.

**The independent check in Python, with the real git:**

```python
# Independent check for LLD Day 130: Python's own gitignore matcher (regular expressions) and REAL git (git add -A -n) against Java's dump
import re, os, sys, subprocess, tempfile, shutil, random
def rx(g):                                   # one glob -> a Python regex, or None if it can never match
    out, i = '', 0
    while i < len(g):
        c = g[i]
        if c == '\\':
            if i + 1 == len(g): return None
            out += re.escape(g[i + 1]); i += 2
        elif c == '?': out += '[^/]'; i += 1
        elif c == '[':
            j = i + 1; neg = j < len(g) and g[j] in '!^'; j += neg; k = g.find(']', j + 1)
            if k < 0: return None
            body = g[j:k]; parts = []; t = 0
            while t < len(body):
                if t + 2 < len(body) and body[t + 1] == '-': parts.append(re.escape(body[t]) + '-' + re.escape(body[t + 2])); t += 3
                else: parts.append(re.escape(body[t])); t += 1
            out += ('[^/' if neg else '[') + ''.join(parts) + ']'; i = k + 1
        elif c == '*':
            j = i
            while j < len(g) and g[j] == '*': j += 1
            seg = j - i > 1 and (i == 0 or g[i - 1] == '/')
            if seg and j < len(g) and g[j] == '/': out += '(?:[^/]*/)*'; i = j + 1
            elif seg and j == len(g): out += '.*'; i = j
            else: out += '[^/]*'; i = j
        else: out += re.escape(c); i += 1
    return re.compile(out)
def rules(text):
    rs = []
    for line in text.split('\n'):
        if line.startswith('#'): continue
        s = re.sub(r'(?<!\\) +$', '', line)          # trailing spaces go, unless the last one is escaped (good enough for these inputs)
        if not s: continue
        neg = s.startswith('!'); s = s[1:] if neg else s
        dir_only = s.endswith('/'); s = s[:-1] if dir_only else s          # exactly one trailing slash
        if not s: continue
        anchored = '/' in s; s = s[1:] if s.startswith('/') else s           # exactly one leading slash
        rs.append((rx(s), neg, dir_only, anchored))
    return rs
def out_here(rs, path, is_dir):
    v = False
    for r, neg, d, anc in rs:
        if r is None or (d and not is_dir): continue
        if r.fullmatch(path if anc else path.rsplit('/', 1)[-1]): v = not neg
    return v
def ignored(rs, path):
    parts = path.split('/')
    return any(out_here(rs, '/'.join(parts[:k]), True) for k in range(1, len(parts))) or out_here(rs, path, False)
L = open(sys.argv[1]).read().split('\n'); cases = [(L[i].replace('\x01', '\n'), L[i + 1].split()) for i in range(0, len(L) - 1, 2)]
env = dict(os.environ, GIT_CONFIG_GLOBAL='/dev/null', GIT_CONFIG_NOSYSTEM='1')
d = tempfile.mkdtemp(); subprocess.run(['git', 'init', '-q', d], check=True, env=env)
py_diff = git_diff = total = gi_diff = 0; first = []
for n, (gi, items) in enumerate(cases):
    for x in os.listdir(d):
        if x != '.git': p = os.path.join(d, x); shutil.rmtree(p) if os.path.isdir(p) else os.remove(p)
    files = {}
    for it in items:
        f, v = it.rsplit(':', 1); files[f] = v == 'I'; os.makedirs(os.path.join(d, os.path.dirname(f)), exist_ok=True); open(os.path.join(d, f), 'w').close()
    open(os.path.join(d, '.gitignore'), 'w').write(gi)
    r = subprocess.run(['git', '-c', 'core.excludesFile=/dev/null', '-c', 'core.quotepath=off', 'add', '-A', '-n'], cwd=d, capture_output=True, text=True, env=env)
    kept = {l[5:-1] for l in r.stdout.split('\n') if l.startswith("add '")}
    rs = rules(gi)
    for f, ig in files.items():
        total += 1; py = ignored(rs, f); gt = f not in kept
        if py != ig: py_diff += 1
        if gt != ig:
            git_diff += 1
            if len(first) < 3: first.append((gi, f, ig))
    gi_diff += ignored(rs, '.gitignore') != ('.gitignore' not in kept)
shutil.rmtree(d)
print(f'{len(cases):,} cases, {total:,} files: Python matcher differs on {py_diff}, real git (add -A -n) differs on {git_diff}; the .gitignore file itself: {gi_diff} of {len(cases):,} differ')
for x in first: print('  GIT DIFF', repr(x))
# test of the test: flip 100 random Java verdicts in a copy and count what the Python matcher reports
R = random.Random(130); flat = [(k, j) for k, (_, it) in enumerate(cases) for j in range(len(it))]; pick = set(R.sample(flat, 100)); rep = 0
for k, (gi, items) in enumerate(cases):
    rs = rules(gi)
    for j, it in enumerate(items):
        f, v = it.rsplit(':', 1); v = (v == 'I') != ((k, j) in pick); rep += ignored(rs, f) != v
print('test of the test: flipped 100, reported', rep)
# the hand rows of IgnoreLab.java, each in a fresh tree, against real git
import ast
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'IgnoreLab.java')).read()
body = src[src.index('ROWS = {') + 8: src.index('};', src.index('ROWS = {'))]
lits = [ast.literal_eval(x) for x in re.findall(r'"(?:[^"\\]|\\.)*"', body)]; rows = [tuple(lits[i:i + 3]) for i in range(0, len(lits), 3)]   # three literals a row
d = tempfile.mkdtemp(); subprocess.run(['git', 'init', '-q', d], check=True, env=env); bad = 0
for gi, path, exp in rows:
    for x in os.listdir(d):
        if x != '.git': p = os.path.join(d, x); shutil.rmtree(p) if os.path.isdir(p) else os.remove(p)
    os.makedirs(os.path.join(d, os.path.dirname(path)), exist_ok=True); open(os.path.join(d, path), 'w').close(); open(os.path.join(d, '.gitignore'), 'w').write(gi.replace('|', '\n') + '\n')
    r = subprocess.run(['git', '-c', 'core.excludesFile=/dev/null', '-c', 'core.quotepath=off', 'add', '-A', '-n'], cwd=d, capture_output=True, text=True, env=env)
    kept = {l[5:-1] for l in r.stdout.split('\n') if l.startswith("add '")}
    if (path not in kept) != (exp == 'I'): bad += 1; print('  ROW DIFF', gi, path, exp)
shutil.rmtree(d); print(f'hand rows against real git: {len(rows)} rows, {bad} differ')
```

Real output:

```text
1,500 cases, 12,419 files: Python matcher differs on 0, real git (add -A -n) differs on 0; the .gitignore file itself: 0 of 1,500 differ
test of the test: flipped 100, reported 100
hand rows against real git: 51 rows, 0 differ
```

## 8. How the built-in pieces work inside
```java
import java.nio.file.*; import java.util.*; import java.util.regex.*;
public class BuiltIns {   // JDK pieces behind today's matcher, and the JDK's own glob (PathMatcher), which is NOT gitignore
    public static void main(String[] a) {
        System.out.println("split(\"\\n\")     of \"a\\n\\n\": " + Arrays.toString("a\n\n".split("\n")) + "  (trailing empty strings dropped)");
        System.out.println("split(\"\\n\", -1) of \"a\\n\\n\": " + Arrays.toString("a\n\n".split("\n", -1)) + "  (limit -1 keeps them, so line numbers stay right)");
        System.out.println("Pattern.quote(\"a.b*\") = " + Pattern.quote("a.b*") + "  -> matches only the literal text: " + "a.b*".matches(Pattern.quote("a.b*")) + ", 'axb*': " + "axb*".matches(Pattern.quote("a.b*")));
        FileSystem fs = FileSystems.getDefault();
        String[][] t = {{"*.c", "src/a.c"}, {"**/*.c", "a.c"}, {"**/*.c", "src/a.c"}, {"**.c", "src/x/a.c"}, {"{a,b}.c", "b.c"}, {"[!a].c", "b.c"}, {"src/**", "src"}};
        System.out.println("JDK PathMatcher \"glob:\" vs today's gitignore matcher (anchored like a pattern with a slash, basename-only like one without):");
        for (String[] x : t) { boolean jdk = fs.getPathMatcher("glob:" + x[0]).matches(Paths.get(x[1]));
            boolean git = IgnoreLab.ignored(IgnoreLab.parse(x[0]), x[1]);
            System.out.printf("  %-9s %-10s JDK glob: %-5s  gitignore: %s%n", x[0], x[1], jdk, git ? "ignored" : "not ignored"); }
    }
}
```

Real output (JDK 21):

```text
split("\n")     of "a\n\n": [a]  (trailing empty strings dropped)
split("\n", -1) of "a\n\n": [a, , ]  (limit -1 keeps them, so line numbers stay right)
Pattern.quote("a.b*") = \Qa.b*\E  -> matches only the literal text: true, 'axb*': false
JDK PathMatcher "glob:" vs today's gitignore matcher (anchored like a pattern with a slash, basename-only like one without):
  *.c       src/a.c    JDK glob: false  gitignore: ignored
  **/*.c    a.c        JDK glob: false  gitignore: ignored
  **/*.c    src/a.c    JDK glob: true   gitignore: ignored
  **.c      src/x/a.c  JDK glob: true   gitignore: ignored
  {a,b}.c   b.c        JDK glob: true   gitignore: not ignored
  [!a].c    b.c        JDK glob: true   gitignore: ignored
  src/**    src        JDK glob: false  gitignore: not ignored
```

- **`String.split(regex)`** drops trailing empty strings (a `limit` of 0); `split("\n", -1)` keeps them, so line numbers in `why` stay right even when the file ends with blank lines. Inside, `split` with a one-character literal takes a fast path without compiling a regex (from [Backend Day 114](../backend/day-114-how-string-split-and-stringtokenizer-work-inside.md)). Time O(n), space O(n).
- **`Pattern.quote(s)`** wraps `s` in `\Q...\E`, so every character is literal; the oracle uses it for literal letters. Simple equivalent: escape each of `\.[]{}()*+-?^$|` with a backslash. O(n).
- **`FileSystems.getDefault().getPathMatcher("glob:...")`** is the JDK's own glob, and it is **not** gitignore: no basename rule (`*.c` doesn't match `src/a.c`), `**` crosses directories anywhere (`**.c`), braces `{a,b}` are alternatives, and `src/**` doesn't match `src`. Use it for file-system tools, not for git rules. Inside, it translates the glob into a `java.util.regex` pattern (from memory: `sun.nio.fs.Globs.toRegexPattern`).
- **`Boolean[][] memo`:** `null` means "not solved yet", so a single array marks both "solved" and the answer. Space O(tokens × path length).
- **`TreeSet<String>`** keeps the random tree sorted, so the dump is the same every run (a red-black tree, O(log n) per insert; [Backend Day 78](../backend/day-78-how-treemap-works-inside.md)).

## 9. Dry run
**`glob("doc/**/*.txt", "doc/a.txt")`.** Tokens: `d o c /` (literals), DIRS (from `**/`), STAR, `. t x t`.
1. Literals `d o c /` match `doc/` → token 4 (DIRS) at position 4.
2. DIRS first tries **zero** directories: token 5 (STAR) at position 4.
3. STAR tries to stop at 4, 5, …: at position 5 (`*` = `a`), the literals `.txt` match `.txt` and the end of the path is reached → **true**.
4. Had the path been `doc/x/a.txt`, step 3 would fail at every stop (`*` can't cross `/`), and DIRS would try its next option: skip `x/` (the `/` at position 5) and continue at 6 → `a.txt` → true.

**`ignored(["logs/", "!logs/keep"], "logs/keep")`.** Parents: the prefix `logs` as a directory. Line 1: dirOnly and a directory → the glob `logs` (unanchored) vs the basename `logs` → match. Line 2: `logs/keep` (anchored) vs `logs` → no. Last match: line 1, not negated → the directory is excluded → **ignored**, without ever testing the file.

## 10. Sizes and speed, measured
- The whole lab (66,925 checks, 1,500 repositories, 11 bug re-runs) ran in about 1.5 s of wall time on this box (one measurement, other programs may share the CPUs).
- **Matching cost:** the memo has (tokens + 1) × (path length + 1) cells; a STAR or DIRS cell loops over the rest of the path, so the worst case is O(T × L²), and typical patterns are close to O(T + L). A naive recursive matcher without the memo is exponential on patterns like `*a*a*a*a*b` against `aaaaaaaaaaaaaaaaaaaa`.
- **Deciding one file** at depth d with R rules: (d + 1) × R glob matches. A real walker caches each directory's verdict once, so a whole tree costs O(files × R) matches plus O(dirs × R).
- `xcheck.py` started 1,551 `git add -A -n` runs (1,500 random repositories + 51 rows) in about 4 s.

## 11. Extensibility: likely follow-ups
- **Nested `.gitignore` files:** each folder's file applies to paths below it, relative to that folder; a deeper file's lines come **after** the parent's (so they win). Keep a stack of rule lists during the walk.
- **`.git/info/exclude` and `core.excludesFile`:** more rule lists with lower priority (from memory, the order is: the folders' `.gitignore` files win over `info/exclude`, which wins over the global file).
- **Tracked files:** ignore rules only affect untracked files; a tracked file stays tracked until `git rm --cached`.
- **Case-insensitive file systems:** `core.ignorecase` compares case-insensitively; add a flag to the matcher.
- **Character classes like `[[:digit:]]`:** extend `inSet`.
- **Speed for big trees:** group rules by the literal suffix (`*.log` → `.log`) and test only rules whose suffix fits.

## 12. Common mistakes
- **Trying to re-include inside an excluded directory** (`logs/` then `!logs/keep`): use `logs/*` instead.
- **Thinking `/` only anchors at the start:** `doc/x` is anchored too.
- **Matching unanchored patterns against the full path**, so `*.c` misses `src/a.c`.
- **`*` crossing `/`** in an anchored pattern: `src/*.c` must not match `src/x/a.c`.
- **Forgetting zero directories for `**/`**.
- **Stripping every trailing slash** (`b//`): git strips one; my first Python checker did this wrong.
- **Assuming the JDK's `PathMatcher` glob or the shell's glob is the same as git's** (braces, `**`, basenames).
- **Exponential backtracking** without a memo.

## 13. Every-corner checklist
- [ ] `#` comment; `\#` pattern; blank line skipped; trailing spaces dropped unless escaped.
- [ ] `!` negates; `\!` is a literal `!`; a lone `!` is nothing.
- [ ] One trailing `/` → directories only; one leading `/` stripped; any other slash anchors.
- [ ] `*`, `?`, classes never match `/`; `[!a]` and `[^a]` negate; `]` first in a class is a member.
- [ ] `**/` (zero or more directories), `/**` at the end (everything inside), other `**` = `*`.
- [ ] Unclosed `[` and a trailing `\` never match.
- [ ] Last match wins; parents first; an excluded parent can't be overridden.
- [ ] `why` names the line and the directory.
- [ ] Memoised matching; tests against the real git.

## 14. Interview questions with answers
1. **Why doesn't `!logs/keep` work after `logs/`?** The directory is excluded, and git doesn't look inside excluded directories; use `logs/*` so the directory itself stays visible.
2. **When is a pattern matched against the full path?** When it contains a slash at the start or in the middle (after removing one trailing slash). Otherwise it matches the basename at any level.
3. **What does `**` mean?** `**/` = zero or more directories, `/**` at the end = everything inside, `/**/` in the middle = zero or more directories; anywhere else it's a plain `*`.
4. **How do you avoid exponential matching?** Memoise (token index, path index), or use a DP table, as in wildcard matching; each pair is solved once.
5. **How do you explain a verdict?** Return the last matching rule (line number and text) and, if a parent decided it, the directory; that is `git check-ignore -v`.
6. **How would you support nested `.gitignore` files?** A rule list per folder with patterns relative to it; deeper lists are checked after (and so win over) shallower ones; the walk carries a stack.
7. **How did you know your rules were right?** Hand rows and 12,419 random file verdicts were compared with the real git (`git add -A -n`): 0 differences.
8. **What's the difference from shell or Java globs?** No braces, the basename rule, `**` only at segment boundaries, directory-only patterns, negation and the parent rule.

## 15. Scenario-based questions
1. **A teammate's `.env.example` keeps being ignored by `.env*`.** Add `!.env.example` after it (the file is at the top level, so no excluded parent blocks it); check with `git check-ignore -v .env.example`.
2. **The build output appears in `git status` from a nested module.** `/build/` only matches the top level; use `build/` (any level) or `**/build/`.
3. **A backup tool reuses the matcher but users on macOS complain that `README.MD` isn't ignored by `readme.md`.** Add a case-insensitive option (like `core.ignorecase`) and turn it on by the file system.
4. **A `.gitignore` with 5,000 generated lines makes the editor's file tree slow.** Cache directory verdicts during the walk, index rules by literal suffix, and skip rules that can't match the basename.
5. **Someone wants to keep only `config/default.yml` in an ignored `config/` folder.** Change `config/` to `config/*` and add `!config/default.yml`.

## 16. Quick revision
- Parse: comments, escapes, trailing spaces, `!`, one trailing `/` (directories), one leading `/`, slash = anchored.
- Glob: `*` `?` `[..]` don't cross `/`; `**/` zero or more directories; `/**` everything inside.
- Decide: last match wins; parents first; no re-including inside an excluded directory.
- Explain with the deciding line; memoise the matcher; test against the real git.

**Practice:** [12 problems](day-130-practice-problems.md): A1–A3 estimates, B1–B3 design questions, C1–C6 Java problems (parse one line, the glob matcher, last match wins, the parent rule, the check-ignore explanation, nested ignore files).

**Related days:** globs with `*`, `?`, `**` in the in-memory file system in [LLD Day 29](day-29-in-memory-file-system.md); a regex engine in [LLD Day 93](day-93-regex-engine-on-a-thompson-nfa.md); how regex engines work in [Backend Day 75](../backend/day-75-how-regex-engines-work.md); `String.split` in [Backend Day 114](../backend/day-114-how-string-split-and-stringtokenizer-work-inside.md).

**Revision plan:**
1. Today: redo the two dry runs by hand.
2. Tomorrow: write the "ignore everything except `src/main.c`" recipe from memory and explain each line.
3. In 3 days: practice C2 and C4 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
