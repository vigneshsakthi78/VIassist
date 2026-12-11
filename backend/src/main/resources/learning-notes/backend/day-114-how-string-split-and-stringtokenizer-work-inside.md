# Backend Day 114: How `String.split`, `Pattern.split`, `splitWithDelimiters` and `StringTokenizer` Work Inside (a one-character, non-special separator takes a **fast path** with `indexOf` and never touches the regex engine; everything else is compiled with `Pattern` and cut with `Matcher.find` in a loop; the **limit** decides how many pieces there can be and whether **trailing empty strings are thrown away** (only when it is 0); a zero-width match at position 0 gives **no leading empty string**; "no match" returns the input itself, which is why `"".split(",")` is `[""]` but `",".split(",")` is `[]`; and `StringTokenizer` is a different tool: a **set** of separator characters, runs of them skipped, **never** an empty token)

**Goal:**
- Predict the result of any `split` call, including the surprising ones: `"a.b.c".split(".")` is `[]`, `"a|b".split("|")` is `["a", "|", "b"]`, `"a,b,,c,,".split(",")` is `["a", "b", "", "c"]` but with limit `-1` it keeps all six pieces, `" a  b ".split(" ")` starts with `""`, and `"x".split("x?", -1)` is `["", "", ""]`.
- Know which separators take the fast path (`","`, `"\\."`, `"\\|"`, `"]"`) and which go through the regex engine (`"."`, `"|"`, `"\\t"`, `"\\s+"`, `"[,]"`, `""`).
- Know what `splitWithDelimiters` (new in JDK 21) adds and how `StringTokenizer` differs.
- Know the costs on this box: `line.split(",")` is about 286–342 ns for a 20-field line, `line.split("[,]")` 772–945 ns, a hand-written `indexOf` loop 270–298 ns; and `Pattern.split(big, 2)` reads **the whole line** (233,456–273,951 ns on 58,889 chars) where the fast path stops after the first comma (7,691–9,679 ns).
- Ready for: "Why does `split(".")` return an empty array?", "Why did my CSV lose its last empty columns?", "What does the limit argument do?", "Is `split` slow?", "`split` or `StringTokenizer`?", "Why is there an empty string at the start?".

**Run:** `javac SplitLab.java && java SplitLab` on JDK 21 (about 1 second: 26 corner cases next to the JDK, 50,000 random cases compared with the JDK, then 9 planted bugs). The timed part: `javac SplitTimed.java && java SplitTimed` (about 9 seconds).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** this time I **read the JDK 21 source**: `String.java` (`split(String, int, boolean)` and `split(char, int, boolean)`), `Pattern.java` (`split(CharSequence, int, boolean)`) and `StringTokenizer.java`, fetched from the OpenJDK `jdk21u` repository on GitHub (the box's own `src.zip` link is broken). The rules in section 1 are those methods, and the code quoted in section 1 is copied from them. The comparison then checks that my rebuild matches the real methods.
- `SplitLab` printed the same output on 6 runs (md5 `4e6418df`), and the pasted output is a 7th.
- **Checked by a separate program:** `java SplitLab FILE` dumps the 50,000 random cases with the JDK's answers (20,000 `split`, 20,000 `splitWithDelimiters`, 10,000 `StringTokenizer`); `xcheck.py` recomputes them with **Python's `re` module** as the matcher plus its own copy of Java's split rules and its own tokenizer. Result: 0 differences (section 3). That also shows Python 3's and Java's rules for where an empty match may start agree on these patterns (an empty match **may** start right where a non-empty one ended, which is why `"x".split("x?", -1)` has three pieces).
- `SplitTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:** nothing. The lab matched the JDK on the first run (26/26 corners, 0/50,000 random cases), and every planted bug was caught on the first run. `NO_MATCH_EMPTY_ARRAY` only changes the empty input (when a non-empty input has no match, my code with the bug still adds the whole input as the last piece), so it is caught only by the empty strings in the fuzz (1,361 cases).

**What you'll be able to do after this:**
- Write `split` and `StringTokenizer` yourself (about 60 lines) and have them agree with the JDK.
- Choose between `split`, a precompiled `Pattern`, `StringTokenizer`, an `indexOf` loop and a real CSV parser, knowing what each costs and what each does with empty fields.

---

## 1. Simple explanation
Splitting is like **cutting a ribbon** at every mark. If there are 3 marks there are 4 pieces, and a mark at the very start or end gives an **empty** piece there. `split` then does two things a ribbon cutter would not: it can **stop cutting** after a number of pieces (the limit), and by default it **throws away empty pieces from the end** of the ribbon (only the end, never the start or the middle).

`s.split(regex)` is `s.split(regex, 0)`. Inside, `String.split(regex, limit)` first asks one question:

```text
Is regex ONE character that is not one of   . $ | ( ) [ { ^ ? * + \
   or TWO characters: a backslash and then something that is not an ASCII letter or digit?
   (and that character is not half of a surrogate pair)
      yes -> FAST PATH: split(char, limit)   indexOf in a loop, no Pattern, no Matcher
      no  -> Pattern.compile(regex).split(this, limit)   the regex engine, Matcher.find in a loop
```

So `","`, `";"`, `" "`, `"-"`, `"]"`, `"}"`, `"\\."` (the regex `\.`), `"\\|"`, `"\\\\"` (one backslash) and `"\\$"` are fast. `"."`, `"|"`, `"$"`, `"("`, `"\\t"`, `"\\d"`, `"\\s+"`, `",+"`, `"[,]"` and `""` are not. **`"\\t"` is not fast** because `t` is a letter: `\t` is a regex escape meaning tab, and the fast path only takes escapes that mean the character itself. (A real tab character `"\t"`, one char, **is** fast.)

**The fast path, copied from JDK 21** (`String.split(char ch, int limit, boolean withDelimiters)`, shortened):

```java
int matchCount = 0, off = 0, next; boolean limited = limit > 0;
while ((next = indexOf(ch, off)) != -1) {
    if (!limited || matchCount < limit - 1) {          // still allowed to cut
        list.add(substring(off, next)); if (withDelimiters) list.add(del);
        off = next + 1; ++matchCount;
    } else {                                           // "last one": the rest is the final piece
        list.add(substring(off, length())); off = length(); ++matchCount;
        break;                                         // stops reading the string
    }
}
if (off == 0) return new String[] {this};              // no match: the string itself
if (!limited || matchCount < limit) list.add(substring(off, length()));   // the piece after the last cut
int resultSize = list.size();
if (limit == 0) while (resultSize > 0 && list.get(resultSize - 1).isEmpty()) resultSize--;   // drop trailing ""
```

**The regex path** (`Pattern.split(CharSequence, int, boolean)`) is the same loop with `m.find()` instead of `indexOf`, with two differences:
1. A **zero-width match at position 0** (a match of length 0 at the very start, like `""` or `(?=a)` on `"abc"`) is **skipped**, so there is no empty first piece: `"abc".split("")` is `["a", "b", "c"]`, not `["", "a", "b", "c"]`.
2. In the "last one" branch it does **not** `break`: it adds the rest of the input and **keeps calling `find()` until the end of the input**, doing nothing with those matches. With a limit on a long line that is wasted work (section 4).

**The limit, in one table:**

| limit | Pieces | Trailing empty strings |
|---|---|---|
| `0` (the default) | as many as there are | **removed** |
| negative (any, `-1` is usual) | as many as there are | kept |
| `n > 0` | at most `n`; the last piece is "everything after cut `n-1`", separators and all | kept |

**Why `"".split(",")` is `[""]` but `",".split(",")` is `[]`:** in `""` there is no comma, so `off == 0` and the method returns the string itself, `[""]`, before trimming ever happens. In `","` there is one comma, so the pieces are `["", ""]`, and limit 0 removes both trailing empties: `[]`. The same thing makes `"a.b.c".split(".")` return `[]`: `.` is the regex "any character", every character is a separator, all 6 pieces are empty, and trimming removes all of them.

**`splitWithDelimiters(regex, limit)`** (JDK 21) is the same method with `withDelimiters = true`: after each piece it also adds **the text that matched**: `"a1b22c".splitWithDelimiters("\\d+", 0)` is `["a", "1", "b", "22", "c"]`. Trailing-empty trimming still applies to the last pieces when the limit is 0 (a separator is never empty unless the regex matched empty).

**`StringTokenizer(str, delims, returnDelims)`** (since JDK 1.0) works differently:
- `delims` is a **set of characters**, not a regex: `new StringTokenizer(s, ",;")` cuts at every `,` and every `;`. The default set is space, tab, newline, carriage return and form feed.
- Before each token it **skips all delimiters** (`skipDelimiters`), then takes characters until the next delimiter (`scanToken`). So runs of delimiters count as one and there is **never an empty token**: `"a,b,,c,"` gives `a`, `b`, `c`.
- With `returnDelims = true` nothing is skipped and **each delimiter character is its own token**: `a , b , , , c ,`.
- It keeps the highest delimiter char (`maxDelimCodePoint`) so that most characters are rejected by one comparison before `delimiters.indexOf(c)`; surrogate pairs in the delimiter set switch it to code points.
- Its Javadoc calls it "a legacy class that is retained for compatibility reasons although its use is discouraged in new code"; it recommends `split` or `java.util.regex`.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Separator / delimiter** | The text you cut at. In `split` it is a **regular expression**; in `StringTokenizer` it is a **set of single characters** |
| **Piece / token** | A part between two cuts. `split` can return empty pieces; `StringTokenizer` never returns empty tokens |
| **Regex metacharacter** | A character with a special meaning in a regex: `. $ \| ( ) [ { ^ ? * +` and `\`. `"."` means "any character", `"\|"` means "or" |
| **Escape** | A backslash before a character. `\.` means a real dot; in Java source it is written `"\\."` because the string literal also uses backslash |
| **Fast path** | The `split(char, ...)` method: used when the regex is one plain character or a backslash plus a non-letter, non-digit. It is `indexOf` and `substring`, with no `Pattern` object |
| **Limit** | Second argument of `split`. `0`: all pieces, trailing empties removed. Negative: all pieces, kept. `n > 0`: at most `n` pieces |
| **Trailing empty strings** | Empty pieces at the **end** of the result. Only these are removed, and only with limit 0 |
| **Zero-width match** | A match of length 0: `""`, `x?` where there is no `x`, `(?=,)`, `\b`. It cuts without consuming any character |
| **Lookahead** | `(?=X)`: "X follows here", zero-width. Splitting on `(?=,)` keeps the comma at the start of the next piece |
| **`Pattern.compile`** | Turns a regex string into a matcher program. `String.split` calls it **every time** for non-fast regexes; a static final `Pattern` reuses one |
| **`splitWithDelimiters`** | JDK 21: `split` that also returns the matched separators between the pieces |
| **`StringTokenizer`** | Legacy JDK 1.0 class. Character-set delimiters, skips runs, no empty tokens, optional `returnDelims` |
| **Surrogate pair** | Two `char`s that together make one character above U+FFFF (most emoji). A lone surrogate as the separator goes to the regex path |

## 3. The program: split and StringTokenizer rebuilt, next to the JDK's
What it does:
- `fastChar` is the JDK's fast-path test, rule by rule. `split` is the fast loop or the `Matcher.find` loop (the regex engine itself is the JDK's: this day is about splitting, Day 75 is about regex engines). `tokens` is `StringTokenizer`.
- **26 corners** printed with the JDK's answer and checked against mine, then `splitWithDelimiters` and `StringTokenizer` examples.
- **Fuzz:** 20,000 random strings over `a b , ; space . | \ - ] x` (0 to 12 chars) with 32 regexes (12 fast ones, 17 regex ones, 3 invalid ones that must throw `PatternSyntaxException` on both sides) and limits `-3 -1 0 1 2 3 5` (0 more often). Each case is checked with `split` and with `splitWithDelimiters`; the first 5,000 also check that `Pattern.compile(re).split(s, lim)` equals `s.split(re, lim)`. Then 10,000 tokenizer cases with a random delimiter set (sometimes empty) and `returnDelims` true one time in three.
- **9 planted bugs**, each re-running the whole fuzz.

```java
import java.util.*;
import java.util.regex.*;
import java.io.*;

// String.split, Pattern.split, String.splitWithDelimiters and StringTokenizer, rebuilt from the JDK 21 source and compared with the real ones.
public class SplitLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG == b; }

    // the fast-path test from String.split: one char that is not a regex metacharacter, or a backslash plus a char that is not
    // an ASCII letter or digit; and the char must not be a surrogate. Returns the char, or -1 for "use the regex engine".
    static int fastChar(String regex) {
        String metas = bug("FAST_PATH_ON_DOT") ? "$|()[{^?*+\\" : ".$|()[{^?*+\\";
        char ch;
        if (regex.length() == 1 && metas.indexOf(ch = regex.charAt(0)) == -1) return Character.isSurrogate(ch) ? -1 : ch;
        if (regex.length() == 2 && regex.charAt(0) == '\\') {
            ch = regex.charAt(1);
            boolean alnum = ch >= '0' && ch <= '9' || ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z';
            if (!alnum || bug("ESCAPED_LETTER_FAST")) return Character.isSurrogate(ch) ? -1 : ch;
        }
        return -1;
    }

    static String[] split(String s, String regex, int limit, boolean withDelims) {
        int fc = fastChar(regex);
        List<String> list = new ArrayList<>(); int count = 0, off = 0; boolean limited = limit > 0;
        if (fc >= 0) {                                                         // the fast path: indexOf and substring, nothing compiled
            int next;
            while ((next = s.indexOf(fc, off)) != -1) {
                if (!limited || count < limit - 1 || bug("LIMIT_OFF_BY_ONE") && count < limit) {
                    list.add(s.substring(off, next)); if (withDelims && !bug("FAST_DROPS_DELIMITER")) list.add(String.valueOf((char) fc));
                    off = next + 1; count++;
                } else { list.add(s.substring(off)); off = s.length(); count++; break; }
            }
        } else {                                                               // the regex path: Matcher.find in a loop
            Matcher m = Pattern.compile(regex).matcher(s);
            while (m.find()) {
                if (!limited || count < limit - 1 || bug("LIMIT_OFF_BY_ONE") && count < limit) {
                    if (off == 0 && m.start() == 0 && m.end() == 0 && !bug("LEADING_EMPTY_KEPT")) continue;   // no leading "" for a zero-width match at 0
                    list.add(s.substring(off, m.start())); if (withDelims) list.add(m.group());
                    off = m.end(); count++;
                } else if (count == limit - 1) { list.add(s.substring(off)); off = m.end(); count++; }
            }
        }
        if (off == 0 && !bug("NO_MATCH_EMPTY_ARRAY")) return new String[] { s };   // no match (or only a skipped zero-width one): the input itself
        if (off == 0 && s.isEmpty()) return new String[0];
        if (!limited || count < limit || bug("LIMIT_OFF_BY_ONE")) list.add(s.substring(off));
        int size = list.size();
        if (limit == 0 && !bug("NO_TRAILING_TRIM") || bug("TRIM_EVEN_WITH_NEGATIVE_LIMIT") && limit < 0)
            while (size > 0 && list.get(size - 1).isEmpty()) size--;          // trailing empty strings are dropped only when limit == 0
        return list.subList(0, size).toArray(new String[0]);
    }

    // StringTokenizer: delimiters are a set of chars; runs of delimiters are skipped, so there are no empty tokens (unless returnDelims)
    static List<String> tokens(String s, String delims, boolean returnDelims) {
        List<String> out = new ArrayList<>(); int pos = 0, n = s.length();
        while (true) {
            if (!returnDelims) while (pos < n && delims.indexOf(s.charAt(pos)) >= 0 && !bug("TOKENIZER_KEEPS_EMPTY")) pos++;   // skipDelimiters
            if (pos >= n) break;
            int start = pos;
            while (pos < n && delims.indexOf(s.charAt(pos)) < 0) pos++;      // scanToken
            if (returnDelims && start == pos) pos++;                          // the delimiter itself is the token
            if (bug("TOKENIZER_KEEPS_EMPTY") && start == pos && !returnDelims) { out.add(""); pos++; continue; }
            out.add(s.substring(start, pos));
        }
        return out;
    }
    static List<String> jdkTokens(String s, String delims, boolean returnDelims) {
        StringTokenizer st = new StringTokenizer(s, delims, returnDelims); List<String> out = new ArrayList<>();
        while (st.hasMoreTokens()) out.add(st.nextToken());
        return out;
    }

    static String show(String[] a) { return show(Arrays.asList(a)); }
    static String show(List<String> a) { StringBuilder sb = new StringBuilder("["); for (int i = 0; i < a.size(); i++) sb.append(i > 0 ? ", " : "").append('"').append(a.get(i).replace("\\", "\\\\")).append('"'); return sb.append(']').toString(); }
    static String q(String s) { return '"' + s.replace("\\", "\\\\") + '"'; }
    static String jdk(String s, String re, int lim, boolean wd) {
        try { return show(wd ? s.splitWithDelimiters(re, lim) : s.split(re, lim)); } catch (RuntimeException e) { return "error: " + e.getClass().getSimpleName(); }
    }
    static String mine(String s, String re, int lim, boolean wd) {
        try { return show(split(s, re, lim, wd)); } catch (RuntimeException e) { return "error: " + e.getClass().getSimpleName(); }
    }

    static final String ALPHA = "ab,; .|\\-]x";
    static final String[] REGEXES = { ",", ";", " ", "a", "-", "]", "\\.", "\\|", "\\\\", "\\,", "\\$", "\\(",
        ".", "|", "$", "^", "\\t", "\\s", "\\s+", ",+", ",*", "", "(?=,)", ",|;", "[,;]", "a|", " *, *", "\\b", "x?", "(", "[", "\\" };
    static final int[] LIMITS = { -1, 0, 0, 0, 1, 2, 3, 5, -3 };
    static String rs(Random r) { int n = r.nextInt(13); StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append(ALPHA.charAt(r.nextInt(ALPHA.length()))); return sb.toString(); }

    static int[] fuzz(long seed, PrintWriter dump) {
        Random r = new Random(seed); int bad = 0, badWd = 0, badTok = 0, badPat = 0, errors = 0, fast = 0;
        for (int i = 0; i < 20_000; i++) {
            String s = rs(r), re = REGEXES[r.nextInt(REGEXES.length)]; int lim = LIMITS[r.nextInt(LIMITS.length)];
            String j = jdk(s, re, lim, false); if (!j.equals(mine(s, re, lim, false))) bad++;
            if (j.startsWith("error")) errors++; if (fastChar(re) >= 0) fast++;
            if (dump != null) dump.println("S\t" + s + "\t" + re + "\t" + lim + "\t" + j);
            String jw = jdk(s, re, lim, true); if (!jw.equals(mine(s, re, lim, true))) badWd++;
            if (dump != null) dump.println("W\t" + s + "\t" + re + "\t" + lim + "\t" + jw);
            if (i < 5_000) { String p; try { p = show(Pattern.compile(re).split(s, lim)); } catch (RuntimeException e) { p = "error: " + e.getClass().getSimpleName(); } if (!p.equals(j)) badPat++; }
        }
        for (int i = 0; i < 10_000; i++) {
            String s = rs(r); StringBuilder d = new StringBuilder(); for (char c : ",; .|".toCharArray()) if (r.nextBoolean()) d.append(c);
            boolean rd = r.nextInt(3) == 0; List<String> j = jdkTokens(s, d.toString(), rd);
            if (!j.equals(tokens(s, d.toString(), rd))) badTok++;
            if (dump != null) dump.println("T\t" + s + "\t" + d + "\t" + rd + "\t" + show(j));
        }
        return new int[] { bad, badWd, badTok, badPat, errors, fast };
    }

    public static void main(String[] args) throws IOException {
        String[][] corners = {
            { "a,b,,c,,", ",", "0" }, { "a,b,,c,,", ",", "-1" }, { "a,b,,c,,", ",", "2" }, { "a,b,,c,,", ",", "1" }, { "", ",", "0" }, { ",", ",", "0" }, { ",,,", ",", "-1" },
            { "abc", ",", "0" }, { ",a", ",", "0" }, { "a.b.c", ".", "0" }, { "a.b.c", "\\.", "0" }, { "a|b", "|", "0" }, { "a|b", "\\|", "0" }, { "abc", "", "0" },
            { "abc", "", "-1" }, { "a1b22c", "\\d+", "0" }, { "a\tb", "\\t", "0" }, { " a  b ", " ", "0" }, { " a  b ", "\\s+", "0" }, { "a, b ,c", " *, *", "0" },
            { "a,b;c", "[,;]", "0" }, { "a,b", "(?=,)", "0" }, { "x", "x?", "-1" }, { "a\\b", "\\\\", "0" }, { "a]b", "]", "0" }, { "a(b", "(", "0" } };
        System.out.println("corners: JDK 21 String.split (every line also checked against my split)");
        int agree = 0;
        for (String[] c : corners) {
            int lim = Integer.parseInt(c[2]); String j = jdk(c[0], c[1], lim, false), m = mine(c[0], c[1], lim, false); if (j.equals(m)) agree++;
            System.out.printf("  %-12s .split(%-8s %2d) %s %-28s %s%n", q(c[0]), q(c[1]) + ",", lim, fastChar(c[1]) >= 0 ? "fast " : "regex", "= " + j, j.equals(m) ? "" : "MINE DIFFERS: " + m);
        }
        System.out.printf("  %d/%d corners: mine = JDK%n", agree, corners.length);
        System.out.println("splitWithDelimiters (new in JDK 21):");
        for (String[] c : new String[][] { { "a,b,,c,", ",", "0" }, { "a,b,,c,", ",", "-1" }, { "a1b22c", "\\d+", "0" }, { "a,b,c", ",", "2" } })
            System.out.printf("  %-11s .splitWithDelimiters(%-7s %2s) = %s%n", q(c[0]), q(c[1]) + ",", c[2], jdk(c[0], c[1], Integer.parseInt(c[2]), true));
        System.out.println("StringTokenizer:");
        for (String[] c : new String[][] { { "a,b,,c,", ",", "false" }, { "a,b,,c,", ",", "true" }, { " a  b ", " ", "false" }, { "a,b;c", ",;", "false" }, { "a,b", "", "false" }, { ",,,", ",", "false" } })
            System.out.printf("  new StringTokenizer(%-10s %-5s %-5s) -> %s%n", q(c[0]) + ",", q(c[1]) + ",", c[2], show(jdkTokens(c[0], c[1], Boolean.parseBoolean(c[2]))));
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        int[] f = fuzz(11400, dump); if (dump != null) dump.close();
        System.out.printf("%nfuzz (seed 11400): split %,d/20,000 differ, splitWithDelimiters %,d/20,000 differ, StringTokenizer %,d/10,000 differ, Pattern.split vs String.split %,d/5,000 differ%n", f[0], f[1], f[2], f[3]);
        System.out.printf("  of the 20,000 split cases %,d took the fast path and %,d threw PatternSyntaxException (both sides)%n", f[5], f[4]);
        String[] bugs = { "FAST_PATH_ON_DOT", "ESCAPED_LETTER_FAST", "LIMIT_OFF_BY_ONE", "LEADING_EMPTY_KEPT", "NO_MATCH_EMPTY_ARRAY", "NO_TRAILING_TRIM",
                          "TRIM_EVEN_WITH_NEGATIVE_LIMIT", "FAST_DROPS_DELIMITER", "TOKENIZER_KEEPS_EMPTY" };
        System.out.println("\nplanted bugs (fuzz cases that differ from the JDK: split | splitWithDelimiters | tokenizer):");
        int caught = 0;
        for (String b : bugs) {
            BUG = b; int[] x = fuzz(11400, null); BUG = "";
            boolean c = x[0] + x[1] + x[2] > 0; if (c) caught++;
            System.out.printf("  %-30s %,6d | %,6d | %,6d -> %s%n", b, x[0], x[1], x[2], c ? "caught" : "NOT CAUGHT");
        }
        System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
corners: JDK 21 String.split (every line also checked against my split)
  "a,b,,c,,"   .split(",",      0) fast  = ["a", "b", "", "c"]        
  "a,b,,c,,"   .split(",",     -1) fast  = ["a", "b", "", "c", "", ""] 
  "a,b,,c,,"   .split(",",      2) fast  = ["a", "b,,c,,"]            
  "a,b,,c,,"   .split(",",      1) fast  = ["a,b,,c,,"]               
  ""           .split(",",      0) fast  = [""]                       
  ","          .split(",",      0) fast  = []                         
  ",,,"        .split(",",     -1) fast  = ["", "", "", ""]           
  "abc"        .split(",",      0) fast  = ["abc"]                    
  ",a"         .split(",",      0) fast  = ["", "a"]                  
  "a.b.c"      .split(".",      0) regex = []                         
  "a.b.c"      .split("\\.",    0) fast  = ["a", "b", "c"]            
  "a|b"        .split("|",      0) regex = ["a", "|", "b"]            
  "a|b"        .split("\\|",    0) fast  = ["a", "b"]                 
  "abc"        .split("",       0) regex = ["a", "b", "c"]            
  "abc"        .split("",      -1) regex = ["a", "b", "c", ""]        
  "a1b22c"     .split("\\d+",   0) regex = ["a", "b", "c"]            
  "a	b"        .split("\\t",    0) regex = ["a", "b"]                 
  " a  b "     .split(" ",      0) fast  = ["", "a", "", "b"]         
  " a  b "     .split("\\s+",   0) regex = ["", "a", "b"]             
  "a, b ,c"    .split(" *, *",  0) regex = ["a", "b", "c"]            
  "a,b;c"      .split("[,;]",   0) regex = ["a", "b", "c"]            
  "a,b"        .split("(?=,)",  0) regex = ["a", ",b"]                
  "x"          .split("x?",    -1) regex = ["", "", ""]               
  "a\\b"       .split("\\\\",   0) fast  = ["a", "b"]                 
  "a]b"        .split("]",      0) fast  = ["a", "b"]                 
  "a(b"        .split("(",      0) regex = error: PatternSyntaxException 
  26/26 corners: mine = JDK
splitWithDelimiters (new in JDK 21):
  "a,b,,c,"   .splitWithDelimiters(",",     0) = ["a", ",", "b", ",", "", ",", "c", ","]
  "a,b,,c,"   .splitWithDelimiters(",",    -1) = ["a", ",", "b", ",", "", ",", "c", ",", ""]
  "a1b22c"    .splitWithDelimiters("\\d+",  0) = ["a", "1", "b", "22", "c"]
  "a,b,c"     .splitWithDelimiters(",",     2) = ["a", ",", "b,c"]
StringTokenizer:
  new StringTokenizer("a,b,,c,", ",",  false) -> ["a", "b", "c"]
  new StringTokenizer("a,b,,c,", ",",  true ) -> ["a", ",", "b", ",", ",", "c", ","]
  new StringTokenizer(" a  b ",  " ",  false) -> ["a", "b"]
  new StringTokenizer("a,b;c",   ",;", false) -> ["a", "b", "c"]
  new StringTokenizer("a,b",     "",   false) -> ["a,b"]
  new StringTokenizer(",,,",     ",",  false) -> []

fuzz (seed 11400): split 0/20,000 differ, splitWithDelimiters 0/20,000 differ, StringTokenizer 0/10,000 differ, Pattern.split vs String.split 0/5,000 differ
  of the 20,000 split cases 7,522 took the fast path and 1,861 threw PatternSyntaxException (both sides)

planted bugs (fuzz cases that differ from the JDK: split | splitWithDelimiters | tokenizer):
  FAST_PATH_ON_DOT                  527 |    527 |      0 -> caught
  ESCAPED_LETTER_FAST               654 |    654 |      0 -> caught
  LIMIT_OFF_BY_ONE                2,176 |  2,176 |      0 -> caught
  LEADING_EMPTY_KEPT              2,579 |  2,579 |      0 -> caught
  NO_MATCH_EMPTY_ARRAY            1,361 |  1,361 |      0 -> caught
  NO_TRAILING_TRIM                1,714 |  1,714 |      0 -> caught
  TRIM_EVEN_WITH_NEGATIVE_LIMIT   1,238 |  1,238 |      0 -> caught
  FAST_DROPS_DELIMITER                0 |  2,255 |      0 -> caught
  TOKENIZER_KEEPS_EMPTY               0 |      0 |  4,236 -> caught
9/9 planted bugs caught
```

How to read it:
- **`"a.b.c".split(".")` is `[]`** and `"a|b".split("|")` is `["a", "|", "b"]`: unescaped metacharacters. `|` is "empty or empty", a zero-width match at every position, so the string is cut between every character (and the zero-width match at 0 is skipped).
- **`" a  b ".split(" ")`** starts with `""` and has an `""` in the middle: one space is one cut. `"\\s+"` merges the runs but still gives the leading `""`, because the match at 0 is **not** zero-width. Trim first, or use `strip().split("\\s+")`.
- **`"abc".split("", -1)`** is `["a", "b", "c", ""]`: the empty regex matches at 0 (skipped), 1, 2 **and 3**, and the piece after position 3 is empty; limit 0 removes it.
- **`"x".split("x?", -1)`** is `["", "", ""]`: `x?` matches `"x"` at 0–1 (piece `""` before it), then the empty string at 1 (piece `""` between), then the rest `""`.
- **`"a,b".split("(?=,)")`** is `["a", ",b"]`: a lookahead cuts **before** the comma and keeps it.
- **Fuzz:** 0 differences in all four comparisons; 7,522 of the 20,000 split cases took the fast path, 1,861 threw (both sides).
- **Planted bugs**, what each one does:
  - `FAST_PATH_ON_DOT`: `.` left out of the metacharacter list, so `"."` splits at real dots (527 cases).
  - `ESCAPED_LETTER_FAST`: `"\\t"` taken as the letter `t` on the fast path (654).
  - `LIMIT_OFF_BY_ONE`: cuts one more time than the limit allows (2,176).
  - `LEADING_EMPTY_KEPT`: keeps the empty first piece of a zero-width match at 0 (2,579).
  - `NO_MATCH_EMPTY_ARRAY`: the empty input returns `[]` instead of `[""]` (1,361).
  - `NO_TRAILING_TRIM` / `TRIM_EVEN_WITH_NEGATIVE_LIMIT`: trimming at the wrong limits (1,714 / 1,238).
  - `FAST_DROPS_DELIMITER`: the fast path forgets the delimiter in `splitWithDelimiters` (only that column, 2,255).
  - `TOKENIZER_KEEPS_EMPTY`: the tokenizer returns `""` between two delimiters (4,236).

**The independent check** (`java SplitLab dump.txt && python3 xcheck.py dump.txt`):

```python
# Independent check of SplitLab's dump: Python's re module for matching, plus Java's split rules and StringTokenizer rewritten here.
import re, sys
def show(a): return "[" + ", ".join('"' + x.replace("\\", "\\\\") + '"' for x in a) + "]"
def jsplit(s, regex, limit, wd):
    try: p = re.compile(regex)
    except re.error: return "error: PatternSyntaxException"
    out, off, count = [], 0, 0
    for m in p.finditer(s):
        if limit <= 0 or count < limit - 1:
            if off == 0 and m.start() == 0 and m.end() == 0: continue
            out.append(s[off:m.start()]);
            if wd: out.append(m.group())
            off = m.end(); count += 1
        elif count == limit - 1:
            out.append(s[off:]); off = len(s); count += 1   # Java keeps scanning but the answer is fixed now
    if off == 0: return show([s])
    if limit <= 0 or count < limit: out.append(s[off:])
    if limit == 0:
        while out and out[-1] == "": out.pop()
    return show(out)
def toks(s, d, rd):
    out, i, n = [], 0, len(s)
    while True:
        if not rd:
            while i < n and s[i] in d: i += 1
        if i >= n: break
        st = i
        while i < n and s[i] not in d: i += 1
        if rd and st == i: i += 1
        out.append(s[st:i])
    return show(out)
cnt, bad, ex = {}, {}, []
for line in open(sys.argv[1], encoding="utf-8"):
    k, s, a, b, want = line.rstrip("\n").split("\t")
    got = toks(s, a, b == "true") if k == "T" else jsplit(s, a, int(b), k == "W")
    cnt[k] = cnt.get(k, 0) + 1
    if got != want:
        bad[k] = bad.get(k, 0) + 1
        if len(ex) < 5: ex.append((k, s, a, b, want, got))
names = {"S": "String.split", "W": "splitWithDelimiters", "T": "StringTokenizer"}
for k in "SWT": print(f"{names[k]:20s} {cnt[k]:,} cases, {bad.get(k, 0):,} differ from Python")
for e in ex: print("  example:", e)
```

```text
String.split         20,000 cases, 0 differ from Python
splitWithDelimiters  20,000 cases, 0 differ from Python
StringTokenizer      10,000 cases, 0 differ from Python
```

## 4. Timed: what splitting costs
`SplitTimed` splits one 149-character line of 20 fields many ways (best of 5 rounds of 200,000 calls after a warm-up; not JMH, Day 34 explains why that matters), then cuts a 58,889-character line of 10,000 fields with limit 2.

```java
import java.util.*;
import java.util.regex.*;

// Rough timings (not JMH): one 20-field CSV line split many ways; then limit 2 on a 10,000-field line.
public class SplitTimed {
    static final Pattern COMMA = Pattern.compile(",");
    static long sink;
    interface Job { int run(String s); }
    static double time(String s, Job j, int reps) {
        for (int i = 0; i < reps; i++) sink += j.run(s);                 // warm-up
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long t = System.nanoTime(); for (int i = 0; i < reps; i++) sink += j.run(s); best = Math.min(best, System.nanoTime() - t);
        }
        return best / (double) reps;
    }
    static int indexOfLoop(String s) {
        List<String> out = new ArrayList<>(); int off = 0, next;
        while ((next = s.indexOf(',', off)) != -1) { out.add(s.substring(off, next)); off = next + 1; }
        out.add(s.substring(off)); return out.size();
    }
    public static void main(String[] a) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 20; i++) sb.append(i > 0 ? "," : "").append("field").append(i);
        String line = sb.toString();
        System.out.printf("one line of %d chars, 20 fields, best of 5 rounds x 200,000 calls:%n", line.length());
        System.out.printf("  line.split(\",\")               fast path    %7.1f ns%n", time(line, s -> s.split(",").length, 200_000));
        System.out.printf("  line.split(\"[,]\")             regex, compiled every call %7.1f ns%n", time(line, s -> s.split("[,]").length, 200_000));
        System.out.printf("  COMMA.split(line)              precompiled  %7.1f ns%n", time(line, s -> COMMA.split(s).length, 200_000));
        System.out.printf("  StringTokenizer loop                        %7.1f ns%n", time(line, s -> { StringTokenizer t = new StringTokenizer(s, ","); int n = 0; while (t.hasMoreTokens()) { t.nextToken(); n++; } return n; }, 200_000));
        System.out.printf("  hand-written indexOf loop                   %7.1f ns%n", time(line, SplitTimed::indexOfLoop, 200_000));
        sb.setLength(0);
        for (int i = 0; i < 10_000; i++) sb.append(i > 0 ? "," : "").append("v").append(i);
        String big = sb.toString();
        System.out.printf("limit 2 on a line of %,d chars (10,000 fields), best of 5 x 2,000 calls:%n", big.length());
        System.out.printf("  big.split(\",\", 2)             fast path stops at the 1st comma %9.1f ns%n", time(big, s -> s.split(",", 2).length, 2_000));
        System.out.printf("  COMMA.split(big, 2)            Pattern keeps calling find to the end %9.1f ns%n", time(big, s -> COMMA.split(s, 2).length, 2_000));
        System.out.printf("  big.split(\",\")                all 10,000 pieces %9.1f ns%n", time(big, s -> s.split(",").length, 2_000));
        System.out.println("(sink " + (sink != 0 ? "used" : "zero") + ")");
    }
}
```

Real output (JDK 21):

```text
one line of 149 chars, 20 fields, best of 5 rounds x 200,000 calls:
  line.split(",")               fast path      286.7 ns
  line.split("[,]")             regex, compiled every call   772.1 ns
  COMMA.split(line)              precompiled    710.5 ns
  StringTokenizer loop                          246.2 ns
  hand-written indexOf loop                     274.6 ns
limit 2 on a line of 58,889 chars (10,000 fields), best of 5 x 2,000 calls:
  big.split(",", 2)             fast path stops at the 1st comma    7749.8 ns
  COMMA.split(big, 2)            Pattern keeps calling find to the end  273951.4 ns
  big.split(",")                all 10,000 pieces  164501.5 ns
(sink used)
```

Ranges over 7 runs:

| Way (20 fields) | ns per line |
|---|---|
| `line.split(",")` (fast path) | 286–342 |
| `line.split("[,]")` (compiled on every call) | 772–945 |
| `COMMA.split(line)` (static final `Pattern`) | 702–786 |
| `StringTokenizer` loop | 232–414 |
| hand-written `indexOf` loop into an `ArrayList` | 270–298 |

| Long line, 10,000 fields | ns per call |
|---|---|
| `big.split(",", 2)` (fast path) | 7,691–9,679 |
| `COMMA.split(big, 2)` | 233,456–273,951 |
| `big.split(",")`, all pieces | 158,011–167,307 |

What it shows:
- **The fast path is almost a hand-written loop** (286–342 against 270–298 ns). Its cost is mostly the 20 `substring` copies and the list.
- **The regex path costs about 2.5 times more** for the same cut. Precompiling `[,]` saved little here (772–945 against 702–786 ns) because a one-class pattern compiles fast; for a long pattern the compile step matters more (from memory: it is a recursive-descent parser building a node tree, see Day 75).
- `StringTokenizer` was the **fastest in 5 of the 7 runs** (232–254 ns) and 413–414 ns in the first two: it builds no array and no list, and this loop only counts the tokens (each `nextToken` still makes a substring). Its speed is not a reason to use it in new code; its silent dropping of empty fields is a reason not to.
- **Limit 2 on a long line:** the fast path breaks after the first comma; its 7,691–9,679 ns is mainly copying the 58,880-character rest into a new string. `Pattern.split(big, 2)` **keeps calling `find()` to the end of the line** (the "last one" branch has no `break`), so it costs **more than a full split** (233,456–273,951 ns, against 158,011–167,307 ns for all 10,000 pieces on the fast path, because each `find()` on the regex path costs more than an `indexOf`). If you only want the first field of a long line, use `indexOf` and `substring`, or a fast-path separator.

## 5. Patterns in production practice
1. **Always think about the limit.** Data with empty last columns (`"id,name,,"`) needs `split(",", -1)`, otherwise the column count changes per row. A key-value line `"key=a=b"` needs `split("=", 2)` to keep `a=b` together.
2. **Prefer fast-path separators** (`","`, `"\t"` as a real tab, `"\\|"`). For a real regex in a hot loop, keep a `private static final Pattern`.
3. **Real CSV is not `split(",")`.** Quoted fields (`"Smith, John"`), escaped quotes and newlines inside quotes need a CSV parser (Apache Commons CSV, OpenCSV, Jackson CSV) or a small state machine.
4. **Whitespace:** `s.strip().split("\\s+")`, and treat an empty input separately (`"".strip().split("\\s+")` is `[""]`, one empty word).
5. **Literal user input as the separator:** `Pattern.quote(sep)` (it wraps it in `\Q...\E`), otherwise a user's `"."` or `"|"` silently means something else.
6. **Logs and protocols with a prefix:** `line.split(" ", 3)` for "level time message" keeps the message whole, spaces and all.
7. **Big inputs:** splitting a 1 GB file line by line into arrays makes many short-lived strings; streaming with `indexOf` or `Scanner`/`BufferedReader` plus a reused buffer keeps garbage down. `Pattern.splitAsStream(input)` gives a lazy stream (note: it never returns trailing empty strings).
8. **New code:** `split` or a `Pattern`; `StringTokenizer` only in old code you are maintaining, remembering that it silently drops empty fields.

## 6. Java built-ins used today, explained
| API | What it does |
|---|---|
| `String.split(String regex)` | `split(regex, 0)` |
| `String.split(String regex, int limit)` | Fast path for one plain char or `\` plus a non-alphanumeric char; otherwise `Pattern.compile(regex).split(this, limit)` |
| `String.splitWithDelimiters(String regex, int limit)` | JDK 21: pieces and the matched separators, alternating |
| `Pattern.split(CharSequence, int)` / `splitWithDelimiters` | The `Matcher.find` loop; skips a zero-width match at 0; with a limit it still scans to the end |
| `Pattern.splitAsStream(CharSequence)` | Lazy stream of pieces, no trailing empty strings (from the Javadoc, from memory; not run today) |
| `Pattern.quote(String)` | A regex that matches the text literally |
| `Matcher.find()`, `start()`, `end()`, `group()` | Next match, its bounds and its text |
| `String.indexOf(int ch, int from)` | Position of the next `ch` from `from`, or -1: the fast path's engine |
| `String.substring(begin, end)` | A new string with a copy of those chars (since JDK 7u6 it copies; it no longer shares the array) |
| `StringTokenizer(str, delims, returnDelims)` | Legacy tokenizer; `hasMoreTokens`, `nextToken`, `countTokens`, `nextToken(newDelims)` changes the set |
| `PatternSyntaxException` | Thrown for an invalid regex such as `"("`, `"["` or a lone `"\\"` |

## 7. Common mistakes
1. **`split(".")`, `split("|")`, `split("$")`, `split("+")`:** metacharacters. `.` gives `[]`, `|` cuts between every character, `+` throws (dangling meta character). Escape: `"\\."`, `"\\|"`, or `Pattern.quote`.
2. **Forgetting limit 0 removes trailing empty strings.** `"a,b,,".split(",").length` is 2, not 4.
3. **Expecting leading empty strings to be removed too.** `",a".split(",")` is `["", "a"]`.
4. **`"".split(",")` has length 1**, not 0. Code that counts fields gets 1 for an empty line.
5. **`split(" ")` on text with double spaces** gives empty words; use `"\\s+"` after `strip()`.
6. **Thinking `split(",", 2)` gives two cuts.** The limit counts **pieces**, not cuts.
7. **Compiling a complex regex per line** with `String.split` in a hot loop.
8. **Using `StringTokenizer` for CSV**: `"a,,c"` gives 2 tokens, so columns shift silently.
9. **Passing a multi-character string to `StringTokenizer` expecting one separator**: `new StringTokenizer(s, "::")` treats `:` as the delimiter (a set), so `"a:b"` is also cut.
10. **Splitting on `"\\"` (a lone backslash regex):** throws `PatternSyntaxException`; one backslash as a separator is `"\\\\"`.

## 8. Every-corner checklist
- [ ] Empty input: `[""]` for `split`, no tokens for `StringTokenizer`.
- [ ] Input that is only separators: `[]` with limit 0; `n+1` empty strings with limit -1.
- [ ] No separator in the input: `[input]` (the same string object on both paths, as the source shows; don't rely on it).
- [ ] Separator at the start: a leading `""` (unless the match is zero-width at 0).
- [ ] Separator at the end: a trailing `""` only with a negative or large enough positive limit.
- [ ] Limit 1: the whole input, unchanged, in a one-element array.
- [ ] Limit larger than the number of pieces: same as a negative limit.
- [ ] Zero-width regexes: `""`, `(?=x)`, `\b`, `x?`, `x*`.
- [ ] Metacharacters, and `"\\t"` vs a real tab.
- [ ] Invalid regex: `PatternSyntaxException` at call time, every call.
- [ ] `splitWithDelimiters` with limit: the separators count as no extra pieces; `"a,b,c"` with limit 2 is `["a", ",", "b,c"]`.
- [ ] `StringTokenizer` with an empty delimiter set: the whole string is one token.
- [ ] `StringTokenizer` with `returnDelims`: each delimiter char is a token, runs are not merged.
- [ ] Surrogate characters as separators: regex path; in `StringTokenizer`, code points.

## 9. Interview questions with answers
1. **What does the second argument of `split` do?** It is the limit: 0 means all pieces with trailing empty strings removed, negative means all pieces kept, `n > 0` means at most `n` pieces with the last holding the rest.
2. **Why does `"a.b.c".split(".")` return an empty array?** `.` is a regex for any character, so all pieces are empty and limit 0 removes trailing empty strings, which is all of them.
3. **Is `String.split` always regex-based?** No. One plain character, or a backslash plus a non-alphanumeric character, takes a fast path with `indexOf` and no `Pattern`.
4. **Why is `"".split(",")` of length 1?** No match means the input is returned as the only element, before trimming.
5. **Why no empty first element for `"abc".split("")`?** `Pattern.split` skips a zero-width match at the start of the input (since JDK 8; from memory, older versions gave a leading `""`).
6. **`split` vs `StringTokenizer`?** `split` takes a regex, can return empty strings, returns an array; `StringTokenizer` takes a set of chars, merges runs, never returns empty tokens, is legacy.
7. **How do you split on a user-supplied string?** `Pattern.quote(sep)` or `Pattern.compile(sep, Pattern.LITERAL)`.
8. **Is `split` slow?** The fast path is close to a hand loop. A non-trivial regex is compiled on every call; keep a static `Pattern`. With a limit on long input, `Pattern.split` still scans to the end.
9. **What is `splitWithDelimiters`?** JDK 21 method returning pieces and matched separators alternately, useful for tokenizers that need to keep operators.
10. **How would you write `split` yourself?** A loop of find-next-separator, substring, count against the limit; skip a zero-width match at 0; return the input if nothing matched; add the tail; trim trailing empties if the limit is 0.

## 10. Scenario-based questions
1. **"Our CSV import says row 812 has 3 columns, but the header has 5."** The row ends in `,,`; `split(",")` dropped them. Use `split(",", -1)`, then a real CSV parser for quotes.
2. **"Splitting log lines on `|` gives one character per element."** `|` is alternation of empty patterns; use `"\\|"`.
3. **"A profile shows `Pattern.compile` at 12% of CPU in the parser."** `String.split` with a multi-char regex per line; hoist a `static final Pattern`, or use a one-char separator.
4. **"We read only the first field of a 1 MB line with `PATTERN.split(line, 2)[0]` and it is slow."** `Pattern.split` scans the whole line even with a limit; use `indexOf`.
5. **"A legacy service using `StringTokenizer` mis-assigns empty middle names."** Empty fields vanish; replace with `split(",", -1)` and fix the data contract.

## 11. Practice tasks and quick revision
**Practice:** [day-114-practice-problems.md](day-114-practice-problems.md) has 12 problems: the fast-path test, the fast split with a limit, trailing-empty trimming, the regex split with zero-width matches, splitting on every character, `splitWithDelimiters`, `StringTokenizer` with and without `returnDelims`, a quote-aware CSV line splitter, `split` with `Pattern.quote` semantics, counting fields without making strings, key=value parsing with limit 2, and rebuilding a string from its pieces (join is the inverse of split only for limit -1).

**Tasks:**
1. Add a `splitAsStream` rebuild to the lab and fuzz it against the JDK (watch the trailing empty strings).
2. Make the lab's fast path work for any literal separator string (like `"::"`) with `indexOf(String)` and measure it against `Pattern.quote`.
3. Write a zero-garbage field reader: callbacks with (start, end) instead of substrings, and time it against `split`.
4. Add surrogate separators (an emoji) to the fuzz and check both paths.
5. Write the RFC 4180 CSV state machine and fuzz it against a library you trust.

**Quick revision:**
- One plain char or `\` + non-alphanumeric: fast `indexOf` path; anything else: `Pattern.compile` every call.
- Limit 0: all, trailing `""` removed; negative: all kept; `n`: at most `n` pieces.
- No match: `[input]`, so `"".split(",")` is `[""]`.
- Zero-width match at 0: no leading `""`. Empty matches can follow a non-empty match.
- `Pattern.split` with a limit still scans to the end; the fast path stops.
- `StringTokenizer`: char set, runs skipped, no empty tokens; legacy.
