# Day 132: Design a Command-Line Parser: Shell-Style Word Splitting (Spaces, Single and Double Quotes, Backslashes, Line Continuations, Comments), Quoting Words Back Safely, and getopt-Style Options (Bundled Flags, Attached Values, Long Options With Unique Prefixes, `--`, POSIX vs GNU Order)

**Goal:**
- Build the two pieces every command-line tool, job runner and chat-bot command box needs:
  - **The splitter:** turn one line of text like `cp -r "My Files" 'it'\''s' backup\ 2` into the list of **words** the program receives, by the shell's quoting rules: spaces separate words, `'...'` keeps everything literally, `"..."` keeps almost everything, `\` makes the next character ordinary, backslash-newline joins lines, `#` at the start of a word starts a comment.
  - **Quoting back:** the reverse, turning any list of words into text that splits back to exactly those words (what you need before you hand a file name to a shell).
  - **The option parser (getopt):** turn the words into **options** and **operands**: `-abc` = three flags, `-ofile` and `-o file` = option `o` with value `file`, `--name=v` and `--name v`, unique prefixes like `--verb` for `--verbose`, `--` ends the options, and two orders: **POSIX** (options stop at the first operand) and **GNU** (operands may come between options).
- Get every corner right: `''` is an empty word (not nothing), `"a\b"` keeps the backslash but `"a\"b"` doesn't, `\` before a newline vanishes even inside `"..."`, `a#b` is one word but `a #b` is a comment, `-` alone is an operand, `-o --` takes `--` as the value, `--ver` with `--verbose` and `--version` is ambiguous, `--verbose=1` on a flag is an error.
- Know the numbers: my splitter agrees with **real bash** on **3,012 of 3,024** random lines; all 12 differences are one corner that bash itself treats two ways (a backslash at the very end of a text that has a newline). My `quote` equals Python's `shlex.quote` on **4,472** words, and my getopt equals **Python 3.13.5's `getopt`/`gnu_getopt`** on **3,026** calls (0 differences).
- Ready for: "Write a command-line argument parser", "Split a string into arguments respecting quotes", "Why is `Runtime.exec(String)` dangerous?", "How would you design a CLI framework?", "How do you safely pass a file name to a shell?".

**Run:** `javac CmdLineLab.java && java CmdLineLab` on JDK 21 (about 1 s: 50 hand rows, 9,000 random cases with properties, then 11 planted bugs). `java CmdLineLab FILE` writes the dump for `xcheck.py`. `javac BuiltIns.java && java BuiltIns` shows the JDK pieces in Section 8 (it runs `/usr/bin/printf` twice).

**How this was verified, honestly:**
- `CmdLineLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `62c294a1`), and the pasted output is a 7th. `BuiltIns` too (md5 `86a98a16`, 3 runs).
- **The rules:** the splitter follows the POSIX shell's quoting rules **as bash does them**, without any expansion (no `$VAR`, no `*`, no `~`); the getopt rules are exactly those of Python 3.13's `getopt` module, whose source is on this box (`/usr/lib/python3.13/getopt.py`; I read it). C's GNU `getopt_long` is similar but not identical (from memory: it also has optional values and `-W`), so "GNU" here means Python's `gnu_getopt`.
- **What was checked on the box:**
  - 50 hand rows (24 splitting, 26 getopt) give exactly the expected result.
  - **Properties on 9,000 random cases:** splitting, quoting back and splitting again gives the same words (3,000 random lines and 3,000 random word lists with quotes, backslashes, tabs, newlines, `#`, `$`, `*` and Tamil letters); POSIX operands are always a tail of the input. **6,667 checks, 0 failed.**
  - **11 planted bugs:** each fails at least one check (the last block of Section 7).
- **Independent checks** (`xcheck.py`):
  - **Real bash** (`/bin/bash -c 'set -f; eval "set -- $LINE"'` with an empty environment, so nothing can run; the random lines are built so that every raw newline is inside quotes or after a backslash): **3,012 of 3,024** lines give the same words or the same error. **The 12 differences are all one corner:** a backslash at the very end of a text that also contains a newline. Bash keeps a final backslash in a one-line text (`a\` → `a\`) but drops it when the text has a newline (`'⏎'a\` → `⏎a`); POSIX leaves it open, as far as I remember. My rule keeps it always.
  - **Python's `shlex.split`:** agrees on 1,790 lines; differs on 1,234, and every one of those contains one of three known differences (shlex keeps backslash-newline, refuses a trailing backslash, and reads `#` as a letter unless asked).
  - **`shlex.quote`:** 0 of 4,472 words differ. **Python's getopt:** 0 of 3,026 calls differ (1,549 of them are errors, on purpose). A test of the test changes 100 getopt results in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - My first `xcheck.py` called `bash` by name with an empty `PATH`, so it couldn't start; it now calls `/bin/bash`.
  - The first bash comparison showed 12 differences; I printed them, found the trailing-backslash corner above, and made `xcheck.py` classify them instead of changing my rule (keeping the backslash is the simpler rule, and bash itself disagrees with itself here).
  - My first getopt generator made 63% errors (1,910 of 3,026); I made valid options more common (now 51%, 1,549). The rules didn't change.

---

## 1. Words you need today
- **Command line:** the text a user types to start a program, e.g. `grep -i "hello world" notes.txt`.
- **Word (argument):** one string the program receives; Java's `main(String[] args)` gets them already split.
- **Shell:** the program (bash, sh, zsh) that reads the line, splits it into words, and starts the program. **Splitting** is its first job.
- **Whitespace:** space, tab, newline; outside quotes they separate words.
- **Quoting:** marking characters as "just text": `'...'` (single quotes: everything literal), `"..."` (double quotes: literal except `\` before `"` `\` `$` `` ` `` and newline).
- **Escape:** a backslash `\` that makes the next character ordinary (`\ ` is a space inside a word).
- **Line continuation:** a backslash just before a newline: both vanish, and the line goes on.
- **Comment:** `#` at the start of a word, to the end of the line; ignored.
- **Option:** a word that changes how the program behaves: **short** `-v`, **long** `--verbose`. **Flag:** an option without a value. **Option argument (value):** `-o file`, `--name=x`.
- **Bundling:** several short flags in one word: `-abc` = `-a -b -c`.
- **Operand:** a word that is not an option (a file name, say). **`--`:** "end of options": everything after is an operand.
- **POSIX order / GNU order:** stop at the first operand / keep looking for options after operands.
- **getopt:** the classic C (and Python) function that parses options from a spec like `"ab:c"` (`b` takes a value).

## 2. Requirements
**Functional:**
- `split(line)` → words, or an error for an unclosed quote. Rules: Section 6.
- `quote(word)` and `join(words)` → text that `split` turns back into exactly those words.
- `getopt(words, shortSpec, longSpec, mode)` → `(options in order, operands)` or one clear error: not recognized, requires an argument, must not have an argument, not a unique prefix.
- Options may repeat; their order is kept (`-v -v` = more verbose).

**Non-functional:**
- **Exactly the shell's meaning:** a user who tests a line in bash gets the same words in our tool.
- **Never run anything:** no expansion of `$`, `` ` `` or `*`; splitting is pure text work.
- **Clear errors** with the option's name, for a usage message.
- **O(n)** in the length of the line.

## 3. Entities and responsibilities
| Piece | Responsibility | Lab name |
|---|---|---|
| Splitter | a state machine over the characters: outside / in `'...'` / in `"..."`, plus the escape rules | `split` |
| Quoter | leave safe words alone; wrap others in `'...'`, writing `'` as `'"'"'` | `safe`, `quote`, `join` |
| Option spec | parse `"+ab:c"` and `["name=", "verbose"]` once; answer "does `-b` take a value?" and "which long option is `--verb`?" | `Spec`, `shortTakesValue`, `longMatch` |
| Parser | walk the words: `--`, long, short bundle, operand; POSIX or GNU order | `getopt` |
| Results | an option is a (name, value) pair; operands a list | `Opt`, `Parsed` |
| Errors | one exception type, no stack trace, message for the user | `ParseError` |

## 4. The flow
1. The user types a line (in a job runner's text box, a chat command, a config file).
2. `split(line)` → words, or "unclosed double quote".
3. `getopt(words, spec, mode)` → options and operands, or "option --ver not a unique prefix".
4. The program acts on the options; the operands are the file names or targets.
5. If the program must pass words to a shell again (a script, `ssh host cmd`), `join(words)` quotes them so the next shell sees exactly the same words.

## 5. APIs
```java
static List<String> split(String line) throws ParseError;          // shell-style words
static String quote(String word);                                   // safe for a POSIX shell
static String join(List<String> words);                             // quote each, separate by one space
record Opt(String name, String value) {}                            // "-o"/"--name", value or ""
record Parsed(List<Opt> opts, List<String> operands) {}
Spec(String shorts, List<String> longs, boolean gnu);              // "ab:" + ["name=", "verbose"]; "+" first = stop at operands
static Parsed getopt(List<String> args, Spec spec) throws ParseError;
```

## 6. The key design decisions
1. **A character state machine, not `split(" ")` or a regex.** Quotes change the meaning of every character until they close, and the same character (`\`) means three different things in three states. A loop with an index and a `StringBuilder` handles it in one pass.
2. **`inWord` is separate from "the buffer is non-empty".** `''` and `""` start a word that is empty; without the flag, `a '' b` would lose its middle word (planted bug `NO_EMPTY_WORD`).
3. **Double quotes escape only four characters** (`"` `\` `$` `` ` ``) and the newline; `"a\b"` keeps its backslash (bug `DQ_ESCAPES_ALL`). Single quotes escape nothing: `'a\b'` is `a\b`, and a `'` can't appear inside `'...'` at all (bug `SQ_HAS_ESCAPES`).
4. **Backslash-newline vanishes everywhere except inside `'...'`** (bug `BS_NEWLINE_KEPT`, which is what `shlex` does).
5. **`#` is a comment only at the start of a word** (bug `COMMENT_MIDWORD`).
6. **A backslash at the very end is kept** (my choice; bash keeps it in a one-line text).
7. **Quoting back with single quotes:** inside `'...'` nothing is special, so the only problem is `'` itself: close the quote, write `"'"`, reopen: `it's` → `'it'"'"'s'`. Leave "safe" words (ASCII letters, digits, `@%+=:,./-_`) unquoted for readability (bug `QUOTE_NO_ESCAPE` breaks the round trip).
8. **getopt: `--` first, then `--long`, then `-short`, then operand.** `-` alone is an operand (standard input, by convention) (bug `DASH_IS_OPTION`).
9. **A short option that takes a value eats the rest of the word, or the next word**, whatever it is: `-o --` gives `o = "--"` (bug `ATTACHED_IGNORED` loses `-ofile`).
10. **Long options: an exact name wins; otherwise a unique prefix; otherwise an error** (bug `PREFIX_TAKES_FIRST`). `--flag=x` on a flag is an error (bug `EQ_ON_FLAG_OK`).
11. **POSIX vs GNU** is one boolean: stop at the first operand, or collect operands and go on (bug `GNU_STOPS`). A `+` at the start of the GNU spec switches to POSIX order.

## 7. The full program
```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.util.*;
public class CmdLineLab {   // LLD Day 132: a command-line parser: shell-style word splitting (quotes, backslashes, comments), quoting back, and getopt-style options (POSIX and GNU order)
    enum Bug { NONE, NO_EMPTY_WORD, DQ_ESCAPES_ALL, SQ_HAS_ESCAPES, BS_NEWLINE_KEPT, COMMENT_MIDWORD, QUOTE_NO_ESCAPE, GNU_STOPS, DASH_IS_OPTION, PREFIX_TAKES_FIRST, ATTACHED_IGNORED, EQ_ON_FLAG_OK }
    static Bug bug = Bug.NONE;
    static final class ParseError extends Exception { ParseError(String m) { super(m, null, false, false); } }

    // ---------- 1. the splitter: a string -> words, by the POSIX shell's quoting rules (as bash does them, without expansions)
    static List<String> split(String s) throws ParseError {
        List<String> words = new ArrayList<>(); StringBuilder cur = new StringBuilder(); boolean inWord = false; int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n') { if (inWord) { words.add(cur.toString()); cur.setLength(0); inWord = false; } i++; }
            else if (c == '#' && (!inWord || bug == Bug.COMMENT_MIDWORD)) { while (i < n && s.charAt(i) != '\n') i++; }   // a comment runs to the end of the line
            else if (c == '\\') {
                if (i + 1 == n) { cur.append('\\'); inWord = true; i++; }                                 // a backslash at the very end stays (bash)
                else if (s.charAt(i + 1) == '\n' && bug != Bug.BS_NEWLINE_KEPT) i += 2;                   // backslash-newline: the line continues, both vanish
                else { cur.append(s.charAt(i + 1)); inWord = true; i += 2; }                              // any other character is taken literally
            }
            else if (c == '\'') {
                int j = i + 1; while (j < n && s.charAt(j) != '\'') {
                    if (bug == Bug.SQ_HAS_ESCAPES && s.charAt(j) == '\\' && j + 1 < n) { cur.append(s.charAt(j + 1)); j += 2; continue; }
                    cur.append(s.charAt(j++)); }
                if (j >= n) throw new ParseError("unclosed single quote");
                inWord = true; i = j + 1;                                                                   // '' makes an empty word
            }
            else if (c == '"') {
                int j = i + 1;
                while (j < n && s.charAt(j) != '"') {
                    char d = s.charAt(j);
                    if (d == '\\' && j + 1 < n) {
                        char e = s.charAt(j + 1);
                        if (e == '"' || e == '\\' || e == '$' || e == '`' || bug == Bug.DQ_ESCAPES_ALL) { cur.append(e); j += 2; }   // only these four are escaped
                        else if (e == '\n' && bug != Bug.BS_NEWLINE_KEPT) j += 2;                       // line continuation inside "..." too
                        else { cur.append('\\'); j++; }                                                 // otherwise the backslash is an ordinary character
                    } else { cur.append(d); j++; }
                }
                if (j >= n) throw new ParseError("unclosed double quote");
                inWord = true; i = j + 1;
            }
            else { cur.append(c); inWord = true; i++; }
        }
        if (inWord) words.add(cur.toString());
        if (bug == Bug.NO_EMPTY_WORD) words.removeIf(String::isEmpty);
        return words;
    }

    // ---------- 2. quoting back: a word -> text the shell reads as exactly that word (the same rule as Python's shlex.quote)
    static boolean safe(char c) { return c < 128 && (Character.isLetterOrDigit(c) || c == '_' || "@%+=:,./-".indexOf(c) >= 0); }
    static String quote(String w) {
        if (w.isEmpty()) return "''";
        boolean ok = true; for (int i = 0; i < w.length(); i++) if (!safe(w.charAt(i))) { ok = false; break; }
        if (ok) return w;
        return "'" + (bug == Bug.QUOTE_NO_ESCAPE ? w : w.replace("'", "'\"'\"'")) + "'";             // close, put ' in "...", reopen
    }
    static String join(List<String> ws) { StringJoiner j = new StringJoiner(" "); for (String w : ws) j.add(quote(w)); return j.toString(); }

    // ---------- 3. getopt: words -> options and operands (the rules of Python 3.13's getopt.getopt and getopt.gnu_getopt)
    record Opt(String name, String value) { public String toString() { return "(" + name + "," + value + ")"; } }
    record Parsed(List<Opt> opts, List<String> operands) {}
    static final class Spec {                                   // "ab:c" = -a, -b VALUE, -c; long "name" is a flag, "name=" takes a value
        final String shorts; final List<String> longs; final boolean stopAtOperand;
        Spec(String shorts, List<String> longs, boolean gnu) {
            boolean plus = gnu && shorts.startsWith("+");          // GNU mode: a leading + means "stop at the first operand" (POSIXLY_CORRECT is not read here)
            this.shorts = plus ? shorts.substring(1) : shorts; this.longs = longs; this.stopAtOperand = !gnu || plus;
        }
        boolean shortTakesValue(char c) throws ParseError {
            for (int i = 0; i < shorts.length(); i++) if (shorts.charAt(i) == c && c != ':') return i + 1 < shorts.length() && shorts.charAt(i + 1) == ':';
            throw new ParseError("option -" + c + " not recognized");
        }
        String[] longMatch(String name) throws ParseError {       // {full name, "1" if it takes a value}
            List<String> cands = new ArrayList<>(); for (String l : longs) if (l.startsWith(name)) cands.add(l);
            if (cands.isEmpty()) throw new ParseError("option --" + name + " not recognized");
            if (cands.contains(name)) return new String[]{name, "0"};                                   // an exact flag name wins
            if (cands.contains(name + "=")) return new String[]{name, "1"};                             // then an exact name with a value
            if (cands.size() > 1 && bug != Bug.PREFIX_TAKES_FIRST) throw new ParseError("option --" + name + " not a unique prefix");
            String u = cands.get(0); return u.endsWith("=") ? new String[]{u.substring(0, u.length() - 1), "1"} : new String[]{u, "0"};
        }
    }
    static Parsed getopt(List<String> args, Spec spec) throws ParseError {
        List<Opt> opts = new ArrayList<>(); List<String> operands = new ArrayList<>(); int i = 0;
        while (i < args.size()) {
            String a = args.get(i);
            if (a.equals("--")) { operands.addAll(args.subList(i + 1, args.size())); return new Parsed(opts, operands); }   // -- ends the options
            if (a.startsWith("--")) {
                String name = a.substring(2), val = null; int eq = name.indexOf('=');
                if (eq >= 0) { val = name.substring(eq + 1); name = name.substring(0, eq); }
                String[] m = spec.longMatch(name); i++;
                if (m[1].equals("1")) { if (val == null) { if (i >= args.size()) throw new ParseError("option --" + m[0] + " requires argument"); val = args.get(i++); } }
                else if (val != null && bug != Bug.EQ_ON_FLAG_OK) throw new ParseError("option --" + m[0] + " must not have an argument");
                opts.add(new Opt("--" + m[0], m[1].equals("1") || bug == Bug.EQ_ON_FLAG_OK && val != null ? val : ""));
            } else if (a.startsWith("-") && (!a.equals("-") || bug == Bug.DASH_IS_OPTION)) {
                i++; String rest = a.substring(1);
                while (!rest.isEmpty()) {
                    char c = rest.charAt(0); rest = rest.substring(1);
                    if (spec.shortTakesValue(c)) {
                        if (rest.isEmpty() || bug == Bug.ATTACHED_IGNORED) { if (i >= args.size()) throw new ParseError("option -" + c + " requires argument"); rest = args.get(i++); }
                        opts.add(new Opt("-" + c, rest)); rest = "";                                      // -ofile: the rest of the word is the value
                    } else opts.add(new Opt("-" + c, ""));                                                  // -abc: three flags
                }
            } else if (spec.stopAtOperand || bug == Bug.GNU_STOPS) { operands.addAll(args.subList(i, args.size())); return new Parsed(opts, operands); }
            else { operands.add(a); i++; }                                                                  // GNU: operands may come between options
        }
        return new Parsed(opts, operands);
    }

    // ---------- the lab: hand rows, random properties, planted bugs, a dump for xcheck.py
    static String show(List<String> ws) { StringBuilder b = new StringBuilder("["); for (String w : ws) b.append(b.length() > 1 ? "," : "").append(js(w)); return b + "]"; }
    static String js(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) { if (c == '"' || c == '\\') b.append('\\').append(c); else if (c == '\n') b.append("\\n"); else if (c == '\t') b.append("\\t"); else b.append(c); }
        return b.append('"').toString();
    }
    static String trySplit(String s) { try { return show(split(s)); } catch (ParseError e) { return "error: " + e.getMessage(); } }
    static String tryGetopt(List<String> a, String sh, List<String> lo, boolean gnu) {
        try { Parsed p = getopt(a, new Spec(sh, lo, gnu)); return "opts " + p.opts() + " operands " + show(p.operands()); } catch (ParseError e) { return "error: " + e.getMessage(); }
    }
    static final String[][] SPLIT_ROWS = {
        {"a b", "[\"a\",\"b\"]"}, {"  a \t b  ", "[\"a\",\"b\"]"}, {"", "[]"}, {"a '' b", "[\"a\",\"\",\"b\"]"}, {"\"\"", "[\"\"]"},
        {"a\"b c\"d", "[\"ab cd\"]"}, {"a\\ b", "[\"a b\"]"}, {"'a\\b'", "[\"a\\\\b\"]"}, {"\"a\\b\"", "[\"a\\\\b\"]"}, {"\"a\\\"b\"", "[\"a\\\"b\"]"},
        {"\"a\\\\b\"", "[\"a\\\\b\"]"}, {"a\\\nb", "[\"ab\"]"}, {"\"a\\\nb\"", "[\"ab\"]"}, {"a \\\n b", "[\"a\",\"b\"]"}, {"a\\", "[\"a\\\\\"]"},
        {"'it'\\''s'", "[\"it's\"]"}, {"#x y", "[]"}, {"a #x y", "[\"a\"]"}, {"a#b", "[\"a#b\"]"}, {"'#x'", "[\"#x\"]"}, {"\"abc", "error: unclosed double quote"}, {"a'b", "error: unclosed single quote"},
        {"'a\nb'", "[\"a\\nb\"]"}, {"\"x y\"'z'w", "[\"x yzw\"]"},
    };
    static final Object[][] OPT_ROWS = {   // args, shortopts, longopts, gnu, expected
        {"-a -b x", "ab", "", false, "opts [(-a,), (-b,)] operands [\"x\"]"}, {"-ab", "ab", "", false, "opts [(-a,), (-b,)] operands []"},
        {"-ofile x", "o:", "", false, "opts [(-o,file)] operands [\"x\"]"}, {"-o file x", "o:", "", false, "opts [(-o,file)] operands [\"x\"]"},
        {"-ao", "ao:", "", false, "error: option -o requires argument"}, {"-aox y", "ao:", "", false, "opts [(-a,), (-o,x)] operands [\"y\"]"},
        {"-z", "ab", "", false, "error: option -z not recognized"}, {"x -a", "a", "", false, "opts [] operands [\"x\",\"-a\"]"}, {"x -a", "a", "", true, "opts [(-a,)] operands [\"x\"]"},
        {"x -a", "+a", "", true, "opts [] operands [\"x\",\"-a\"]"}, {"- -a", "a", "", true, "opts [(-a,)] operands [\"-\"]"}, {"- -a", "a", "", false, "opts [] operands [\"-\",\"-a\"]"},
        {"-a -- -b", "ab", "", true, "opts [(-a,)] operands [\"-b\"]"}, {"--verbose", "", "verbose", false, "opts [(--verbose,)] operands []"},
        {"--verb", "", "verbose version", false, "opts [(--verbose,)] operands []"}, {"--ver", "", "verbose version", false, "error: option --ver not a unique prefix"},
        {"--name=x", "", "name=", false, "opts [(--name,x)] operands []"}, {"--name x", "", "name=", false, "opts [(--name,x)] operands []"}, {"--name", "", "name=", false, "error: option --name requires argument"},
        {"--verbose=1", "", "verbose", false, "error: option --verbose must not have an argument"}, {"--na=", "", "name=", false, "opts [(--name,)] operands []"},
        {"--al", "", "alpha alpha=", false, "error: option --al not a unique prefix"}, {"--alpha", "", "alpha alpha=", false, "opts [(--alpha,)] operands []"},
        {"--=v", "", "name=", false, "opts [(--name,v)] operands []"}, {"-o -- x", "o:", "", true, "opts [(-o,--)] operands [\"x\"]"}, {"-a-", "a", "", false, "error: option -- not recognized"},
    };
    static long checks, failed; static String firstFail;
    static void ok(boolean c, String what) { checks++; if (!c) { failed++; if (firstFail == null) firstFail = what; } }
    static List<String> words(String s) { return s.isEmpty() ? List.of() : Arrays.asList(s.split(" ")); }
    static void hand(boolean print) {
        for (String[] r : SPLIT_ROWS) { String got = trySplit(r[0]); ok(got.equals(r[1]), "split " + js(r[0])); if (print) System.out.printf("  split %-16s -> %s%s%n", js(r[0]), got, got.equals(r[1]) ? "" : "   WRONG, expected " + r[1]); }
        for (Object[] r : OPT_ROWS) { String got = tryGetopt(words((String) r[0]), (String) r[1], words((String) r[2]), (Boolean) r[3]); ok(got.equals(r[4]), "getopt " + r[0]);
            if (print) System.out.printf("  %-4s %-9s %-6s %-21s -> %s%s%n", (Boolean) r[3] ? "GNU" : "POSIX", js((String) r[0]), js((String) r[1]), r[2].equals("") ? "" : "[" + r[2] + "]", got, got.equals(r[4]) ? "" : "   WRONG, expected " + r[4]); }
    }
    static final String PLAIN = "xyz-=:.@அ";
    static String genLine(Random r) {                                              // built from pieces so that every raw newline is inside quotes or after a backslash
        StringBuilder b = new StringBuilder(); int words = r.nextInt(5);
        for (int w = 0; w < words; w++) {
            if (w > 0 || r.nextInt(4) == 0) b.append(r.nextInt(3) == 0 ? "\t" : r.nextInt(4) == 0 ? "  " : " ");
            int segs = 1 + r.nextInt(4); boolean afterBsNl = false;
            for (int s = 0; s < segs; s++) {
                int k = r.nextInt(14); boolean wasBsNl = false;
                if (k < 4) b.append(PLAIN.charAt(r.nextInt(PLAIN.length())));
                else if (k < 6) b.append('\'').append(inner(r, "xy \"\\\n#")).append('\'');
                else if (k < 8) b.append('"').append(innerDq(r)).append('"');
                else if (k < 10) b.append('\\').append(" xy'\"\\#\t".charAt(r.nextInt(8)));
                else if (k == 10) { b.append("\\\n"); wasBsNl = true; }
                else if (k == 11 && s > 0 && !afterBsNl) b.append('#');
                else if (k == 12) b.append("''");
                else b.append(PLAIN.charAt(r.nextInt(3)));
                afterBsNl = wasBsNl;
            }
        }
        int e = r.nextInt(20);
        if (e == 0) b.append(" #").append(inner(r, "xy '\"\\"));                 // a comment at the end (no newline in it)
        else if (e == 1) b.append('\\');                                       // a trailing backslash
        else if (e == 2) b.append(r.nextBoolean() ? "'x" : "\"x");             // an unclosed quote
        return b.toString();
    }
    static String inner(Random r, String alphabet) { StringBuilder b = new StringBuilder(); for (int i = r.nextInt(4); i > 0; i--) b.append(alphabet.charAt(r.nextInt(alphabet.length()))); return b.toString(); }
    static String innerDq(Random r) { StringBuilder b = new StringBuilder(); for (int i = r.nextInt(4); i > 0; i--) { int k = r.nextInt(6); b.append(k == 0 ? "\\\"" : k == 1 ? "\\\\" : k == 2 ? "\\\n" : k == 3 ? "\\x" : String.valueOf("xy '#\n".charAt(r.nextInt(6)))); } return b.toString(); }
    static String genWord(Random r) { StringBuilder b = new StringBuilder(); String a = "xy -'\"\\\n\t$`#=@அ*"; for (int i = r.nextInt(6); i > 0; i--) b.append(a.charAt(r.nextInt(a.length()))); return b.toString(); }
    static Object[] genOpt(Random r) {
        String[] pool = {"-a", "-b", "-ab", "-ba", "-c", "-o", "-ofile", "-aofile", "-", "--", "x", "y", "x", "y", "--alpha", "--al", "--alpha=1", "--beta", "--be", "--name=v", "--na", "-z", "--zz", "--=v", "-a-", "--alpha=", "--beta=2", "-ao", "--name"};
        List<String> a = new ArrayList<>(); for (int i = r.nextInt(6); i > 0; i--) a.add(pool[r.nextInt(pool.length)]);
        String[] shorts = {"abo:", "abo:c", "+abo:", "abco:", "ab", "a:b:", "o:"}; String[][] longs = {{"alpha", "beta", "name="}, {"alpha=", "beta", "name="}, {"alpha", "alpha=", "name"}, {"alpha", "alpine", "beta", "name="}, {}};
        return new Object[]{a, shorts[r.nextInt(shorts.length)], Arrays.asList(longs[r.nextInt(longs.length)]), r.nextBoolean()};
    }
    static void random(PrintWriter dump) {
        Random r = new Random(13200);
        for (int t = 0; t < 3000; t++) {
            String s = genLine(r), got = trySplit(s);
            if (dump != null) dump.println("S\t" + js(s) + "\t" + got);
            if (!got.startsWith("error")) { try { List<String> ws = split(s); ok(split(join(ws)).equals(ws), "split(join(split(s))) == split(s)"); } catch (ParseError e) { ok(false, "join must re-split"); } }
        }
        for (int t = 0; t < 3000; t++) {
            List<String> ws = new ArrayList<>(); for (int i = r.nextInt(4); i > 0; i--) ws.add(genWord(r));
            try { ok(split(join(ws)).equals(ws), "split(join(words)) == words"); } catch (ParseError e) { ok(false, "split(join(words)) == words"); }
            if (dump != null) for (String w : ws) dump.println("Q\t" + js(w) + "\t" + js(quote(w)));
        }
        for (int t = 0; t < 3000; t++) {
            Object[] g = genOpt(r); @SuppressWarnings("unchecked") List<String> a = (List<String>) g[0]; @SuppressWarnings("unchecked") List<String> lo = (List<String>) g[2];
            String got = tryGetopt(a, (String) g[1], lo, (Boolean) g[3]);
            if (dump != null) dump.println("G\t" + show(a) + "\t" + js((String) g[1]) + "\t" + show(lo) + "\t" + g[3] + "\t" + got);
            if (!got.startsWith("error") && !(Boolean) g[3]) { try { List<String> ops = getopt(a, new Spec((String) g[1], lo, false)).operands();   // POSIX operands are a tail of the input
                ok(ops.equals(a.subList(a.size() - ops.size(), a.size())) || a.contains("--"), "POSIX operands are a tail of the arguments"); } catch (ParseError e) { ok(false, "repeatable"); } }
        }
    }
    public static void main(String[] a) throws Exception {
        if (a.length == 1) { try (PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(a[0]), StandardCharsets.UTF_8))) {
            for (String[] r : SPLIT_ROWS) w.println("S\t" + js(r[0]) + "\t" + trySplit(r[0]));
            for (Object[] r : OPT_ROWS) w.println("G\t" + show(words((String) r[0])) + "\t" + js((String) r[1]) + "\t" + show(words((String) r[2])) + "\t" + r[3] + "\t" + tryGetopt(words((String) r[0]), (String) r[1], words((String) r[2]), (Boolean) r[3]));
            random(w); } return; }
        System.out.println("== Hand rows: splitting (input shown as a Java string) ==");
        checks = 0; failed = 0; hand(true); System.out.println("  (getopt rows: mode, arguments, short options, long options -> result)");
        System.out.printf("hand rows: %d checks, %d failed%n", checks, failed);
        long hc = checks, hf = failed; checks = 0; failed = 0; random(null);
        System.out.printf("%n== 3,000 random lines, 3,000 random word lists, 3,000 random getopt calls: %,d property checks, %d failed ==%n", checks, failed);
        System.out.printf("total: %,d checks, %d failed%n", hc + checks, hf + failed);
        System.out.println("\n== Planted bugs (each must fail a hand row or a property) ==");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; bug = b; checks = 0; failed = 0; firstFail = null; hand(false); random(null); if (failed > 0) caught++;
            System.out.printf("  %-19s %,6d failed, first: %s%n", b, failed, firstFail);
        }
        bug = Bug.NONE; System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== Hand rows: splitting (input shown as a Java string) ==
  split "a b"            -> ["a","b"]
  split "  a \t b  "     -> ["a","b"]
  split ""               -> []
  split "a '' b"         -> ["a","","b"]
  split "\"\""           -> [""]
  split "a\"b c\"d"      -> ["ab cd"]
  split "a\\ b"          -> ["a b"]
  split "'a\\b'"         -> ["a\\b"]
  split "\"a\\b\""       -> ["a\\b"]
  split "\"a\\\"b\""     -> ["a\"b"]
  split "\"a\\\\b\""     -> ["a\\b"]
  split "a\\\nb"         -> ["ab"]
  split "\"a\\\nb\""     -> ["ab"]
  split "a \\\n b"       -> ["a","b"]
  split "a\\"            -> ["a\\"]
  split "'it'\\''s'"     -> ["it's"]
  split "#x y"           -> []
  split "a #x y"         -> ["a"]
  split "a#b"            -> ["a#b"]
  split "'#x'"           -> ["#x"]
  split "\"abc"          -> error: unclosed double quote
  split "a'b"            -> error: unclosed single quote
  split "'a\nb'"         -> ["a\nb"]
  split "\"x y\"'z'w"    -> ["x yzw"]
  POSIX "-a -b x" "ab"                         -> opts [(-a,), (-b,)] operands ["x"]
  POSIX "-ab"     "ab"                         -> opts [(-a,), (-b,)] operands []
  POSIX "-ofile x" "o:"                         -> opts [(-o,file)] operands ["x"]
  POSIX "-o file x" "o:"                         -> opts [(-o,file)] operands ["x"]
  POSIX "-ao"     "ao:"                        -> error: option -o requires argument
  POSIX "-aox y"  "ao:"                        -> opts [(-a,), (-o,x)] operands ["y"]
  POSIX "-z"      "ab"                         -> error: option -z not recognized
  POSIX "x -a"    "a"                          -> opts [] operands ["x","-a"]
  GNU  "x -a"    "a"                          -> opts [(-a,)] operands ["x"]
  GNU  "x -a"    "+a"                         -> opts [] operands ["x","-a"]
  GNU  "- -a"    "a"                          -> opts [(-a,)] operands ["-"]
  POSIX "- -a"    "a"                          -> opts [] operands ["-","-a"]
  GNU  "-a -- -b" "ab"                         -> opts [(-a,)] operands ["-b"]
  POSIX "--verbose" ""     [verbose]             -> opts [(--verbose,)] operands []
  POSIX "--verb"  ""     [verbose version]     -> opts [(--verbose,)] operands []
  POSIX "--ver"   ""     [verbose version]     -> error: option --ver not a unique prefix
  POSIX "--name=x" ""     [name=]               -> opts [(--name,x)] operands []
  POSIX "--name x" ""     [name=]               -> opts [(--name,x)] operands []
  POSIX "--name"  ""     [name=]               -> error: option --name requires argument
  POSIX "--verbose=1" ""     [verbose]             -> error: option --verbose must not have an argument
  POSIX "--na="   ""     [name=]               -> opts [(--name,)] operands []
  POSIX "--al"    ""     [alpha alpha=]        -> error: option --al not a unique prefix
  POSIX "--alpha" ""     [alpha alpha=]        -> opts [(--alpha,)] operands []
  POSIX "--=v"    ""     [name=]               -> opts [(--name,v)] operands []
  GNU  "-o -- x" "o:"                         -> opts [(-o,--)] operands ["x"]
  POSIX "-a-"     "a"                          -> error: option -- not recognized
  (getopt rows: mode, arguments, short options, long options -> result)
hand rows: 50 checks, 0 failed

== 3,000 random lines, 3,000 random word lists, 3,000 random getopt calls: 6,617 property checks, 0 failed ==
total: 6,667 checks, 0 failed

== Planted bugs (each must fail a hand row or a property) ==
  NO_EMPTY_WORD          682 failed, first: split "a '' b"
  DQ_ESCAPES_ALL           2 failed, first: split "\"a\\b\""
  SQ_HAS_ESCAPES       1,420 failed, first: split "'a\\b'"
  BS_NEWLINE_KEPT          3 failed, first: split "a\\\nb"
  COMMENT_MIDWORD          1 failed, first: split "a#b"
  QUOTE_NO_ESCAPE        946 failed, first: split(join(split(s))) == split(s)
  GNU_STOPS                2 failed, first: getopt x -a
  DASH_IS_OPTION           2 failed, first: getopt - -a
  PREFIX_TAKES_FIRST       2 failed, first: getopt --ver
  ATTACHED_IGNORED         2 failed, first: getopt -ofile x
  EQ_ON_FLAG_OK            1 failed, first: getopt --verbose=1
caught 11 of 11
```

**The independent check (`xcheck.py`, Python 3):**

```python
# Independent check for LLD Day 132: the Java splitter against REAL bash (set -f, eval "set -- LINE", no PATH), and against Python's shlex.split;
# Java's quote against shlex.quote; Java's getopt against Python 3.13's getopt.getopt / getopt.gnu_getopt. Reads the dump written by `java CmdLineLab FILE`.
import sys, json, shlex, getopt, subprocess, os, random
S, Q, G = [], [], []
for line in open(sys.argv[1], encoding='utf-8'):
    f = line.rstrip('\n').split('\t')
    if f[0] == 'S': S.append((json.loads(f[1]), f[2]))
    elif f[0] == 'Q': Q.append((json.loads(f[1]), json.loads(f[2])))
    else: G.append((json.loads(f[1]), json.loads(f[2]), json.loads(f[3]), f[4] == 'true', f[5]))
def show(ws): return '[' + ','.join(json.dumps(w, ensure_ascii=False) for w in ws) + ']'
# bash prints each word NUL-terminated; any parse error -> "error"; runs with an empty environment and no PATH, globbing off
script = 'set -f; eval "set -- $1" 2>/dev/null || { printf E; exit 0; }; printf W; for a in "$@"; do printf "%s\\0" "$a"; done'
def bash(line):
    out = subprocess.run(['/bin/bash', '-c', script, 'x', line], capture_output=True, env={'PATH': '/nonexistent'}).stdout.decode('utf-8')
    return 'error' if out[:1] == 'E' else show(out[1:].split('\0')[:-1])
def java_kind(g): return 'error' if g.startswith('error') else g
diff = [s for s, g in S if java_kind(g) != bash(s)]; tb = [s for s in diff if s.endswith('\\') and '\n' in s and not s.endswith('\\\\')]
print(f'splitter vs real bash: {len(S):,} lines ({sum(g.startswith("error") for _, g in S)} errors), {len(diff)} differ; {len(tb)} of them end in a backslash in a line that also has a newline (bash drops that backslash; my rule keeps it)')
print('bash on the two-line test: "a\\" gives', bash('a\\'), 'and "\x27\\n\x27a\\" gives', bash("'\n'a\\"))
def shl(s):
    try: return show(shlex.split(s))
    except ValueError: return 'error'
corners = lambda s: '\\\n' in s or s.endswith('\\') or any(w.startswith('#') for w in s.replace('\t', ' ').replace('\n', ' ').split(' '))
same = [java_kind(g) == shl(s) for s, g in S]; other = [s for (s, g), m in zip(S, same) if not m]
print(f'splitter vs shlex.split: {sum(same):,} agree, {len(other)} differ, and all {sum(map(corners, other))} of those contain a known difference (backslash-newline, a trailing backslash, a # word)' if all(map(corners, other)) else f'UNEXPLAINED shlex differences: {[s for s in other if not corners(s)][:3]}')
print(f'quote vs shlex.quote: {len(Q):,} words, {sum(shlex.quote(w) != q for w, q in Q)} differ')
def py_getopt(a, sh, lo, gnu):
    try: o, rest = (getopt.gnu_getopt if gnu else getopt.getopt)(a, sh, lo)
    except getopt.GetoptError as e: return 'error: ' + e.msg
    return 'opts [' + ', '.join(f'({n},{v})' for n, v in o) + '] operands ' + show(rest)
os.environ.pop('POSIXLY_CORRECT', None)
print(f'getopt vs Python {sys.version.split()[0]} getopt/gnu_getopt: {len(G):,} calls ({sum(g[4].startswith("error") for g in G)} errors), {sum(py_getopt(*g[:4]) != g[4] for g in G)} differ')
R = random.Random(5); idx = set(R.sample(range(len(G)), 100)); flipped = [(a, s, l, gn, out + 'X' if i in idx else out) for i, (a, s, l, gn, out) in enumerate(G)]
print('test of the test: changed 100 getopt results, comparison reports', sum(py_getopt(*g[:4]) != g[4] for g in flipped))
```

Real output (`java CmdLineLab /tmp/dump.txt && python3 xcheck.py /tmp/dump.txt`):

```text
splitter vs real bash: 3,024 lines (151 errors), 12 differ; 12 of them end in a backslash in a line that also has a newline (bash drops that backslash; my rule keeps it)
bash on the two-line test: "a\" gives ["a\\"] and "'\n'a\" gives ["\na"]
splitter vs shlex.split: 1,790 agree, 1234 differ, and all 1234 of those contain a known difference (backslash-newline, a trailing backslash, a # word)
quote vs shlex.quote: 4,472 words, 0 differ
getopt vs Python 3.13.5 getopt/gnu_getopt: 3,026 calls (1549 errors), 0 differ
test of the test: changed 100 getopt results, comparison reports 100
```

## 8. How the built-in pieces work inside
```java
import java.io.*; import java.util.*;
public class BuiltIns {   // LLD Day 132: the JDK pieces behind a command-line parser, each shown on a real call
    static String run(Process p) throws Exception { String out = new String(p.getInputStream().readAllBytes()); p.waitFor(); return out; }
    @SuppressWarnings("deprecation")
    public static void main(String[] a) throws Exception {
        System.out.println("1. split on a space keeps empty pieces: " + Arrays.toString("a  b".split(" ")) + "; on \\s+ a leading space makes one: " + Arrays.toString(" a b".split("\\s+")) + "; neither knows quotes: " + Arrays.toString("'a b' c".split(" ")));
        StringTokenizer st = new StringTokenizer("printf [%s] 'a b'"); List<String> toks = new ArrayList<>(); while (st.hasMoreTokens()) toks.add(st.nextToken());
        System.out.println("2. StringTokenizer (what Runtime.exec(String) uses inside) splits on whitespace only: " + toks);
        System.out.println("   Runtime.exec(\"/usr/bin/printf [%s] 'a b'\") prints:            " + run(Runtime.getRuntime().exec("/usr/bin/printf [%s] 'a b'")));
        System.out.println("   new ProcessBuilder(\"/usr/bin/printf\", \"[%s]\", \"a b\") prints: " + run(new ProcessBuilder("/usr/bin/printf", "[%s]", "a b").start()) + "   (no shell: each String is one argument)");
        String arg = "--name=a=b"; int eq = arg.indexOf('=');
        System.out.println("3. indexOf('=') finds the first '=': " + arg + " -> name " + arg.substring(2, eq) + ", value " + arg.substring(eq + 1) + "; startsWith(\"--\") on \"-\": " + "-".startsWith("--") + ", on \"--\": " + "--".startsWith("--"));
        List<String> args = new ArrayList<>(List.of("-a", "x", "y")); List<String> view = args.subList(1, 3); args.set(1, "X");
        System.out.println("4. subList is a view, not a copy: after args.set(1, \"X\") the view is " + view + "; addAll(view) copies the 2 elements");
        System.out.println("5. replace changes every match: " + "it's 'ok'".replace("'", "'\"'\"'"));
        System.out.println("6. Character.isLetterOrDigit: 'x' " + Character.isLetterOrDigit('x') + ", 'அ' " + Character.isLetterOrDigit('அ') + ", the vowel sign 'ி' " + Character.isLetterOrDigit('ி') + ", '٣' (Arabic-Indic 3) " + Character.isLetterOrDigit('٣') + " -> my safe() also needs c < 128, like Python's re.ASCII \\w");
        StringBuilder sb = new StringBuilder("word"); int cap = sb.capacity(); sb.setLength(0);
        System.out.println("7. StringBuilder.setLength(0) empties it and keeps the array: length " + sb.length() + ", capacity still " + (sb.capacity() == cap));
        System.out.println("8. List.equals compares in order: " + List.of("a", "").equals(Arrays.asList("a", "")) + ", and [a] vs [a, \"\"]: " + List.of("a").equals(List.of("a", "")));
    }
}
```

Real output (JDK 21):

```text
1. split on a space keeps empty pieces: [a, , b]; on \s+ a leading space makes one: [, a, b]; neither knows quotes: ['a, b', c]
2. StringTokenizer (what Runtime.exec(String) uses inside) splits on whitespace only: [printf, [%s], 'a, b']
   Runtime.exec("/usr/bin/printf [%s] 'a b'") prints:            ['a][b']
   new ProcessBuilder("/usr/bin/printf", "[%s]", "a b") prints: [a b]   (no shell: each String is one argument)
3. indexOf('=') finds the first '=': --name=a=b -> name name, value a=b; startsWith("--") on "-": false, on "--": true
4. subList is a view, not a copy: after args.set(1, "X") the view is [X, y]; addAll(view) copies the 2 elements
5. replace changes every match: it'"'"'s '"'"'ok'"'"'
6. Character.isLetterOrDigit: 'x' true, 'அ' true, the vowel sign 'ி' false, '٣' (Arabic-Indic 3) true -> my safe() also needs c < 128, like Python's re.ASCII \w
7. StringBuilder.setLength(0) empties it and keeps the array: length 0, capacity still true
8. List.equals compares in order: true, and [a] vs [a, ""]: false
```

- **`String.split(" ")`** cuts at every single space, so two spaces make an empty word, and it knows nothing about quotes; `split("\\s+")` gives an empty first word for a leading space. Neither can be a shell splitter ([Backend Day 114](../backend/day-114-how-string-split-and-stringtokenizer-work-inside.md)). O(n).
- **`Runtime.exec(String)`** is `exec(String, null, null)`, which (checked in the OpenJDK jdk21u source of `java/lang/Runtime.java`) does `new StringTokenizer(command)` and passes the tokens on: whitespace only, **quotes are ordinary characters**, so `'a b'` becomes two arguments `'a` and `b'`, exactly as the run shows. It is `@Deprecated(since="18")` for this reason. **`ProcessBuilder(List<String>)`** passes each `String` as one argument with no shell in between: the safe way, and there is nothing to quote.
- **`StringTokenizer`:** a cursor over the string that skips delimiter characters (default `" \t\n\r\f"`) and returns the runs between them; O(n) in total.
- **`String.indexOf('=')`** returns the first match, so `--name=a=b` has the value `a=b`. **`startsWith("--")`** is a `regionMatches` at 0: O(prefix length).
- **`List.subList(from, to)`** is a **view** (no copy; changes to the list show through, as the run shows); `addAll(view)` copies its elements. O(1) to create, O(k) to copy ([Backend Day 77](../backend/day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md)).
- **`String.replace(CharSequence, CharSequence)`** replaces every non-overlapping match left to right in one pass. O(n).
- **`Character.isLetterOrDigit`** is Unicode-wide: `அ` and `٣` are true, the vowel sign `ி` is false (a combining mark). Python's `shlex.quote` uses `\w` with `re.ASCII`, so my `safe()` adds `c < 128` to match it. Tamil words always get quoted, which is safe, just less pretty.
- **`StringBuilder.setLength(0)`** sets the count to 0 and keeps the array, so one builder serves every word without new allocations ([Backend Day 93](../backend/day-93-how-string-and-stringbuilder-work-inside.md)).
- **`List.equals`** compares sizes and then elements in order: the right test for "same words".

## 9. Dry run
**`split("a \"b\\\"c\" 'd'\\''e' #x")`** (as typed: `a "b\"c" 'd'\''e' #x`):

| Position | Character | State | Action | Words so far, current word |
|---|---|---|---|---|
| 0 | `a` | outside | append, inWord | `[]`, `a` |
| 1 | space | outside | end word | `[a]`, `` |
| 2 | `"` | → double | start | `[a]`, `` |
| 3 | `b` | double | append | `[a]`, `b` |
| 4–5 | `\"` | double | `"` is one of the four: append `"` | `[a]`, `b"` |
| 6 | `c` | double | append | `[a]`, `b"c` |
| 7 | `"` | → outside | inWord | `[a]`, `b"c` |
| 8 | space | outside | end word | `[a, b"c]`, `` |
| 9–11 | `'d'` | single | append `d` | `[a, b"c]`, `d` |
| 12–13 | `\'` | outside | escaped: append `'` | `[a, b"c]`, `d'` |
| 14–16 | `'e'` | single | append `e` | `[a, b"c]`, `d'e` |
| 17 | space | outside | end word | `[a, b"c, d'e]` |
| 18 | `#` | outside, not in a word | comment to the end | `[a, b"c, d'e]` |

Result: `["a", "b\"c", "d'e"]` (Python's `shlex.split(..., comments=True)` gives the same).

**`getopt(["-aofile", "--na=v", "x", "-b"], "abo:", ["alpha", "name="])`:**
1. `-aofile` is a short bundle: `a` is a flag → `(-a,)`; `o` takes a value and the rest of the word is `file` → `(-o,file)`; the word is used up.
2. `--na=v`: name `na`, value `v`; candidates starting with `na`: `name=` only → `(--name,v)`.
3. `x` is an operand. **POSIX:** stop; operands `[x, -b]`. **GNU:** keep it and go on.
4. GNU: `-b` → `(-b,)`. Result: `[(-a,), (-o,file), (--name,v), (-b,)]`, operands `[x]` (Python's `gnu_getopt` gives the same).

## 10. Sizes and speed, measured
- The whole lab (6,667 checks, then 11 planted bugs re-running everything) took about 1 s on this box (one measurement; other programs may share the CPUs). `xcheck.py` started bash 3,026 times (3,024 lines plus two demonstrations) in about 3 s.
- **`split`:** one pass, each character looked at once (O(n) time); the words are the only output (O(n) space).
- **`quote`/`join`:** O(n) each; the output is at most about 5 × longer for a word made only of `'` characters (each becomes `'"'"'`).
- **`getopt`:** O(total length of the words) plus, for each long option, a scan of the long spec (O(L × name length)); a `TreeMap` of long names would make prefix lookups O(log L) with `ceilingKey`, which matters only for tools with hundreds of options.

## 11. Extensibility: likely follow-ups
- **Variables:** `$NAME`, `${NAME:-default}` inside `"..."` and outside, never inside `'...'`; then **field splitting** of unquoted results (the classic `rm $FILE` bug).
- **Globs:** `*.txt` outside quotes; reuse the matcher from [LLD Day 130](day-130-gitignore-matcher-with-negation-anchoring-and-double-star.md).
- **Optional values** (`-v[level]`, Python 3.14 adds `::`, from memory), **repeated counts** (`-vvv`), **typed values** (ints, enums) with messages.
- **Subcommands** (`git commit -m ...`): the first operand picks a spec, then parse the rest.
- **Help text** generated from the spec; **"did you mean"** for unknown long options (edit distance).
- **Windows rules** (`CommandLineToArgvW`: backslashes before a `"` are special) are different; keep the rule set as a strategy object.
- **Annotation-driven CLIs** (picocli-style): fields with `@Option(names = "-o")` filled by reflection, built on the same parser.

## 12. Common mistakes
1. **`line.split(" ")`:** breaks on quoted spaces and makes empty words from double spaces.
2. **Dropping empty words:** `a '' b` has three words.
3. **Escaping everything inside `"..."`:** only `"` `\` `$` `` ` `` and newline.
4. **Treating `\` inside `'...'` as an escape:** nothing escapes there.
5. **`#` anywhere as a comment:** only at the start of a word.
6. **`Runtime.exec(String)` with a file name that has spaces:** it splits on whitespace and ignores quotes. Use `ProcessBuilder` with a list.
7. **Building a shell command by concatenation:** `"rm " + name` with a name like `x; rm -rf ~` runs both; quote, or better, don't use a shell.
8. **Treating `-` as an option, or `--` as an operand.**
9. **Taking the first matching long option:** `--ver` must be an error when two match.
10. **Allowing `--flag=value`:** it must be an error, or users think the value did something.
11. **Forgetting that GNU order permutes:** `cmd file -v` sets `-v` in GNU order, not in POSIX order.

## 13. Every-corner checklist
- [ ] Spaces, tabs, newlines between words; leading and trailing whitespace; an empty line → no words.
- [ ] `''` and `""` → an empty word; `a''b` → `ab`.
- [ ] `'...'`: everything literal, including `\` and newlines; no `'` inside.
- [ ] `"..."`: `\"` `\\` `\$` `` \` `` and backslash-newline; any other `\x` keeps the backslash.
- [ ] Outside: `\x` → `x`; backslash-newline vanishes; a final `\` (my rule: kept).
- [ ] `#` at a word start → comment; `a#b` is a word; `'#'` is a word.
- [ ] Unclosed `'` or `"` → error.
- [ ] Quote back: safe words bare; `''` for empty; `'` → `'"'"'`; round trip holds.
- [ ] getopt: `-abc`, `-ofile`, `-o file`, `-o` at the end (error), `-o --`, `-` operand, `--` end.
- [ ] Long: exact wins, exact with `=` next, unique prefix, ambiguous error, `=` on a flag error, `--name=` (empty value), `--=v` (Python's quirk: the empty name is a prefix of every option).
- [ ] POSIX vs GNU vs GNU with `+`.

## 14. Interview questions with answers
1. **Why not split on spaces?** Quotes and escapes change the meaning of spaces; you need a state machine over characters.
2. **What's the difference between single and double quotes?** Single: everything literal. Double: literal except `\` before `"` `\` `$` `` ` `` newline (and in a real shell, `$` and `` ` `` expand).
3. **How do you put a `'` inside a single-quoted word?** End the quote, add `\'` or `"'"`, start again: `'it'\''s'`.
4. **How do you safely run an external program with a user's file name?** `ProcessBuilder` with a list of arguments: no shell, nothing to quote. If a shell is unavoidable, quote every word.
5. **Why is `Runtime.exec(String)` deprecated?** It splits the command with a `StringTokenizer` on whitespace and ignores quotes, so arguments with spaces break.
6. **What does `--` mean?** End of options: a file named `-rf` can be passed as `rm -- -rf`.
7. **POSIX vs GNU option order?** POSIX stops at the first operand; GNU keeps parsing options after operands.
8. **How are long-option prefixes resolved?** Exact match first, then a single option starting with the prefix; two or more is an error.
9. **What's the complexity of splitting?** O(n): each character is looked at once.

## 15. Scenario-based questions
1. **"Our job scheduler runs `sh -c "backup " + path` and someone made a folder called `x; rm -rf /tmp/*`."** That is command injection. Store the command as a list of words and start it with `ProcessBuilder`; if a shell is needed, `join` the words with `quote`.
2. **"Users' `--config=~/app.yml` doesn't find the file."** `~` is expanded by the shell only at the start of a word (and not after `=` in every shell, from memory). Expand it yourself, or document the full path.
3. **"After an upgrade, `tool --ver` fails with 'not a unique prefix'."** A new option `--version` collided with `--verbose`. Ask users for full names in scripts; consider turning prefixes off for new tools.
4. **"A chat bot's `/deploy "my app" --env prod` sees four words."** It used `split(" ")`. Use the splitter.
5. **"`cmd file -v` works on Linux but not with our parser."** GNU order (permuting) vs POSIX order; choose and document one.

## 16. Quick revision
- Splitter: a state machine: outside / `'...'` / `"..."`; `inWord` for empty words; four escapes in `"..."`; backslash-newline vanishes; `#` only at a word start.
- Quote back: bare if safe, else `'...'` with `'` → `'"'"'`.
- getopt: `--` stops; `--name[=v]` exact or unique prefix; `-abc` bundles; a value takes the rest of the word or the next word; `-` is an operand; POSIX stops at operands, GNU doesn't.
- Never `Runtime.exec(String)`; use `ProcessBuilder(List)`.

**Practice:** [12 problems](day-132-practice-problems.md): A1–A3 estimates, B1–B3 design questions, C1–C6 Java problems (split a line, quote a word, short options, long options, POSIX vs GNU order, the usage line).

**Related days:** `String.split` and `StringTokenizer` in [Backend Day 114](../backend/day-114-how-string-split-and-stringtokenizer-work-inside.md); `StringBuilder` in [Backend Day 93](../backend/day-93-how-string-and-stringbuilder-work-inside.md); `subList` and `ArrayList` in [Backend Day 77](../backend/day-77-how-arraylist-arraydeque-priorityqueue-work-inside.md); pattern matching for globs in [LLD Day 130](day-130-gitignore-matcher-with-negation-anchoring-and-double-star.md); a regex engine in [LLD Day 93](day-93-regex-engine-on-a-thompson-nfa.md).

**Revision plan:**
1. Today: redo the two dry runs by hand.
2. Tomorrow: write `split` from memory and test it on `a '' b`, `"a\b"`, `a\⏎b` and `a#b`.
3. In 3 days: practice C1 and C5 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.

