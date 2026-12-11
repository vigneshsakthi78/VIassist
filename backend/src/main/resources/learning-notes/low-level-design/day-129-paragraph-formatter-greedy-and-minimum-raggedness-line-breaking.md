# Day 129: Design a Paragraph Formatter: Display Width, No-Break Spaces, Greedy Wrapping, Minimum-Raggedness Line Breaking by Dynamic Programming, Long Words Cut Between Letters, and Full Justification (so that `aaa bb cc ddddd` at width 6 becomes `aaa / bb cc / ddddd` instead of the greedy `aaa bb / cc / ddddd`, and `சென்னை` is never cut between a letter and its vowel sign)

**Goal:**
- Build the pieces of a text formatter, the kind behind a terminal help screen, an e-reader, a receipt printer or `git log` output:
  - **Display width:** how many screen columns a string takes. Not `String.length()`: a Tamil virama takes 0 columns, a Chinese character 2, an emoji is 2 `char`s but 2 columns.
  - **Words:** split on real whitespace only. A **no-break space** (U+00A0) keeps `Rs. 500` on one line.
  - **Greedy wrapping:** put as many words on a line as fit, then start a new one (what Python's `textwrap` does).
  - **Minimum raggedness:** choose the line breaks so the right edge is as even as possible, by **dynamic programming** (a smaller cousin of how TeX breaks paragraphs).
  - **Long words:** a word wider than the line is cut, but only **between clusters** (a letter plus its marks), never between `ச` and its vowel sign `ெ`.
  - **Alignment:** left, right, centre, and **full justification** (stretch the spaces so both edges are straight; the extra spaces go to the left gaps; the last line is not stretched).
- Get every corner right: empty text, only spaces, tabs and newlines, a blank line between paragraphs, a word exactly as wide as the line, a word wider than the line, a single character wider than the line (a CJK character at width 1), one word on a line, the last line, a tie between two equally good break sets.
- Know the numbers: on 2,000 random paragraphs the optimal breaks are **7.8–10.8% less ragged** than greedy, yet they almost never need an extra line (3 of 6,000). The DP looks at only **10.9 candidate lines per word** at width 60, not all 50 million pairs.
- Ready for: "Design a text justifier", "Word wrap with minimum cost (the LeetCode/CLRS classic)", "Why is `String.length()` wrong for alignment?", "How would an e-reader re-flow a book when the font changes?".

**Run:** `javac FmtLab.java && java FmtLab` on JDK 21 (about 30 s: 39 hand rows, 4,000 random paragraphs with every invariant and a brute force over all break sets for the short ones, the greedy-vs-optimal table, then 13 planted bugs, each a full re-run). `java FmtLab FILE` also writes the dump for `xcheck.py`. `java BuiltIns.java` shows the JDK traps in Section 8.

**How this was verified, honestly:**
- `FmtLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `f00625f5`), and the pasted output is a 7th. `BuiltIns` too (md5 `1e2d1f32`, 3 runs).
- **From memory:** the wide ranges in my width table (a hand-picked part of Unicode's East Asian Width "W" and "F" classes), the idea that a cluster is "a code point plus the marks after it" (the real rule is Unicode's UAX #29 grapheme clusters, which has more cases), and the history: TeX's Knuth–Plass algorithm (1981) uses boxes, glue and penalties; the "sum of squared slack, last line free" cost here is the textbook simplification (CLRS problem 15-4, as I remember it).
- **What was checked on the box, not from memory:**
  - 39 hand rows give exactly the expected lines (or width).
  - **4,000 random paragraphs** (half ASCII, half mixing Tamil, Chinese, Japanese, Korean, emoji and `Rs. 500` amounts with a no-break space; tabs, newlines and U+3000 between words; widths 2–31), each through greedy **and** optimal: every word kept in order, no line wider than the width (unless it is one cluster), no line starts or ends with a space, no line starts with a mark, greedy really is greedy, optimal cost ≤ greedy cost, and for paragraphs of at most 13 pieces **optimal cost = a brute force over all 2^(n−1) break sets**; then every justified line is exactly the width with gaps that differ by at most 1, wider on the left, and the last and single-word lines untouched.
  - **89,268 checks, 0 failed. 13 planted bugs** each fail at least one check.
- **An independent check:** `xcheck.py` gives the dump to **Python's own `textwrap.wrap`**, a **Python forward DP** written the other way round, and **Python's `unicodedata`** (Section 7). Greedy: 1,742 of 2,000 paragraphs identical and **258 differ only by a trailing space** that `textwrap` leaves when a long word arrives with 0 columns left (a `textwrap` quirk; mine never leaves trailing spaces). Optimal: **0 of 4,000 costs differ**, 0 line counts differ. Widths: 2,686 of 3,000 random code points agree; **314 differ, all explained**: 306 are scripts my hand table doesn't list as wide (271 Tangut and Khitan, 24 historic kana, 9 newer emoji, 2 small form variants) and 8 are symbols inside my emoji ranges that Unicode calls narrow. A test of the test changes 100 costs in a copy: exactly 100 differ.
- **What I changed after a run, disclosed:**
  - **Six of my hand rows were wrong, not the code.** I expected the optimal breaks of `aaa bb cc ddddd` at width 10 to differ from greedy; they don't (greedy's `aaa bb cc` leaves 1 column, cost 1). The interesting case is width 6, now a separate row. I expected `சென்னை` to be 4 columns, but its two vowel signs are **spacing** marks (1 column each in my rule): 5. Two justify rows and one centre row had my arithmetic wrong (`a b c d e` at width 10 is one line with one extra space, not two lines). One optimal row equalled greedy; corrected.
  - **A real design fix:** my first cluster rule attached only 0-width marks, so a long Tamil word could be cut **between `ம` and its vowel sign `ி`** (a spacing mark, 1 column). Clusters now take every mark type (Mn, Me, Mc, Cf); the check "no line starts with a mark" uses the same rule, and the JDK's own `BreakIterator` cuts `சென்னை` the same way (Section 8).
  - **The tie rule changed:** first I kept the **shorter** first line on a tie; I switched to the **longer** one (like greedy, so the text fills early) and added a tie row (`a b c dd` at width 3). The tie bug then fails **only that hand row**, because a tie doesn't change the cost; it is listed honestly.
  - I deleted a leftover always-false condition in `cut` before the final runs; the output didn't change.

---

## 1. Words you need today
- **Display width:** the number of terminal or monospace columns a string takes on screen.
- **Code point:** the number Unicode gives a character (`த` = U+0BA4). One Java `char` holds code points up to U+FFFF; an emoji needs two.
- **Mark:** a code point that belongs to the letter before it. **Non-spacing** (Mn, takes no column: the Tamil virama `்`), **spacing** (Mc, takes a column: the Tamil vowel sign `ெ`), **enclosing** (Me), and **format** characters (Cf, like the zero-width joiner).
- **Cluster:** what a reader sees as one letter: a code point plus the marks after it (`செ`, `ன்`). Cutting inside a cluster shows a broken letter.
- **East Asian wide:** Chinese, Japanese and Korean characters (and most emoji) are drawn two columns wide in a terminal.
- **No-break space (NBSP, U+00A0):** looks like a space but must not be a line-break point: `Rs. 500`, `10 km`.
- **Slack:** the empty columns at the end of a line: width W minus the line's width.
- **Raggedness (cost):** the sum of slack² over every line **except the last**. Squaring punishes one very short line more than two slightly short ones.
- **Greedy:** fill each line as much as possible before starting the next; never look ahead.
- **Dynamic programming (DP):** solve a big problem from the answers of smaller ones, each computed once: here "the best way to set the words from i to the end".
- **Full justification:** stretch the spaces so every line (but the last) is exactly W wide.

## 2. Requirements
**Functional:**
1. `width(String)` in columns (marks 0, wide characters 2, others 1).
2. `words(text)`: split on whitespace (space, tab, newline, U+3000), keep NBSP inside words; paragraphs are separated by a blank line.
3. `greedy(words, W)` and `optimal(words, W)` → lines, none wider than W (unless a single cluster is), no leading or trailing spaces, words in order.
4. Words wider than W are cut between clusters.
5. `format(text, W, mode)` with mode left / justify / centre / right.

**Non-functional:**
- **Exact:** every character of every word appears once, in order; only spaces are added or removed.
- **Fast enough to re-flow:** a book of 100,000 words at width 60 in about a million DP steps.
- **Predictable:** the same input always gives the same lines (fixed tie rule).

## 3. Entities and responsibilities
| Piece | Responsibility | Lab name |
|---|---|---|
| Width table | columns for one code point | `cpWidth`, `WIDE` |
| Measurer | columns for a string | `width` |
| Tokenizer | words, paragraphs | `words`, `format` |
| Cluster splitter | letter + marks | `isMark`, `clusters` |
| Cutter | the longest cluster prefix that fits | `cut`, `pieces` |
| Greedy breaker | fill each line | `greedy` |
| Optimal breaker | least total slack² | `breaks`, `optimal`, `lineCost` |
| Aligner | left, justify, centre, right | `justify`, `centre`, `right` |

## 4. The flow
**Greedy, `aaa bb cc ddddd` at width 6:**
1. `aaa` (3) starts line 1. `bb`: 3 + 1 space + 2 = 6 ≤ 6, add. `cc`: 6 + 1 + 2 = 9 > 6, new line.
2. `cc` (2). `ddddd`: 2 + 1 + 5 = 8 > 6, new line. Result `aaa bb / cc / ddddd`: slack 0 and 4, cost 0 + 16 = **16**.

**Optimal:** the DP tries every legal end for each line, from the last word backwards, and keeps the cheapest: `aaa / bb cc / ddddd`, slack 3 and 1, cost 9 + 1 = **10** (Section 9 traces it).

**Then align:** for justify, line `bb cc` (5 columns at width 6) gets the one extra space in its only gap: `bb  cc`. The last line `ddddd` stays as it is.

## 5. APIs
```java
int width(String s);                                   // "சென்னை" -> 5, "日本語" -> 6
List<String> words(String text);                       // "Rs.\u00A0500 only" -> [Rs. 500, only]
List<String> greedy(List<String> words, int W);
List<String> optimal(List<String> words, int W);
List<String> format(String text, int W, String mode);  // mode: left, justify, centre, right
```
- Lines out as plain strings without trailing spaces; the caller adds `\n`.
- In a real library, the width rule is a pluggable `WidthMeasurer` (terminal, proportional font in pixels, thermal printer), and the cost is a pluggable `LineCost`.

## 6. The key design decisions
1. **Measure columns, not chars.** `String.length()` is wrong for every non-ASCII script (`WIDTH_IS_LENGTH` fails 6 checks: the width rows and Tamil/CJK lines).
2. **Split on `Character.isWhitespace`.** It is true for space, tab, newline and the ideographic space U+3000, and **false for NBSP**, which is exactly what a wrapper wants (`NBSP_BREAKS` fails 1,794).
3. **Count the space between words.** A line of k words is the sum of their widths + (k − 1) (`GREEDY_NO_SPACE` fails 2,728).
4. **A word that fits exactly fits:** `≤ W`, not `< W` (`GREEDY_STRICT_FIT` fails 780).
5. **Cut long words between clusters, not code points** (`SPLIT_INSIDE_CLUSTER` fails 251).
6. **Long word in greedy: fill what is left of the line** (if at least 1 column is left after the space), then whole lines: the `textwrap` rule, so the two can be compared. Another valid choice is "start long words on a fresh line".
7. **Optimal: the last line is free.** A short last line is normal; charging for it pushes words down to fill it (`DP_LAST_LINE_COUNTS` fails 1,332).
8. **Square the slack.** With plain slack the cost is almost the same for every break set, so the DP doesn't even out the lines (`DP_LINEAR_COST` fails 274: its breaks lose to the brute force).
9. **Fix the tie rule** (longer first line wins) so the output is repeatable and looks like greedy when nothing is gained.
10. **Justify: extra spaces go to the left gaps; never stretch the last line or a one-word line; never pad with trailing spaces** (`JUSTIFY_EXTRA_RIGHT` fails 1,782, `JUSTIFY_LAST_LINE` 1,367, `JUSTIFY_SINGLE_PADDED` 8,911).

## 7. The full program
```java
import java.util.*; import java.io.*;
// Low-Level Design Day 129: a paragraph formatter: display width (marks 0, wide East Asian 2), words split on real whitespace only
// (NBSP keeps words together), greedy wrapping like Python's textwrap, minimum-raggedness line breaking by dynamic programming,
// long words cut between grapheme-like clusters, then left / full-justify / centre / right alignment. Checked by hand rows,
// invariants on random paragraphs, a brute force over every break set, then planted bugs. Run: java FmtLab [dumpFile]
public class FmtLab {
    static String BUG = ""; static boolean bug(String b) { return BUG.equals(b); }

    // ---- 1. display width of one code point and of a string ----
    static final int[][] WIDE = {{0x1100, 0x115F}, {0x2E80, 0x303E}, {0x3041, 0x33FF}, {0x3400, 0x4DBF}, {0x4E00, 0x9FFF}, {0xA000, 0xA4CF},
        {0xAC00, 0xD7A3}, {0xF900, 0xFAFF}, {0xFE30, 0xFE4F}, {0xFF00, 0xFF60}, {0xFFE0, 0xFFE6}, {0x1F300, 0x1F64F}, {0x1F900, 0x1F9FF}, {0x20000, 0x3FFFD}};
    static int cpWidth(int c) {
        int t = Character.getType(c);
        if (!bug("MARKS_COUNT_1") && (t == Character.NON_SPACING_MARK || t == Character.ENCLOSING_MARK || t == Character.FORMAT)) return 0;
        if (!bug("WIDE_AS_1")) for (int[] r : WIDE) if (c >= r[0] && c <= r[1]) return 2;
        return 1;
    }
    static int width(String s) { if (bug("WIDTH_IS_LENGTH")) return s.length(); int w = 0; for (int i = 0; i < s.length(); ) { int c = s.codePointAt(i); w += cpWidth(c); i += Character.charCount(c); } return w; }

    // ---- 2. words: split on whitespace (Character.isWhitespace), so U+00A0 NO-BREAK SPACE stays inside a word ----
    static List<String> words(String text) {
        List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i); i += Character.charCount(c);
            boolean ws = Character.isWhitespace(c) || (bug("NBSP_BREAKS") && c == 0xA0);
            if (ws) { if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); } } else cur.appendCodePoint(c);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }
    // a mark: a code point that belongs to the letter before it (Unicode general types Mn, Me, Mc and Cf)
    static boolean isMark(int c) { int t = Character.getType(c); return t == Character.NON_SPACING_MARK || t == Character.ENCLOSING_MARK || t == Character.COMBINING_SPACING_MARK || t == Character.FORMAT; }
    // clusters: a code point plus the marks after it (a Tamil letter + its vowel sign or virama stays one unit)
    static List<String> clusters(String w) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < w.length(); ) {
            int c = w.codePointAt(i); i += Character.charCount(c);
            if (!out.isEmpty() && isMark(c) && !bug("SPLIT_INSIDE_CLUSTER")) out.set(out.size() - 1, out.get(out.size() - 1) + Character.toString(c));
            else out.add(Character.toString(c));
        }
        return out;
    }
    // take clusters from w while they fit in room columns (at least one cluster, so a too-wide character still moves forward)
    static String[] cut(String w, int room) {
        StringBuilder head = new StringBuilder(); int used = 0; List<String> cl = clusters(w); int k = 0;
        while (k < cl.size() && used + width(cl.get(k)) <= room) { used += width(cl.get(k)); head.append(cl.get(k)); k++; }
        return new String[]{head.toString(), String.join("", cl.subList(k, cl.size()))};
    }

    // ---- 3. greedy wrapping (the rule of Python's textwrap with break_long_words) ----
    static List<String> greedy(List<String> ws, int W) {
        List<String> lines = new ArrayList<>(); StringBuilder cur = new StringBuilder(); int curW = 0;
        for (String w0 : ws) {
            String w = w0; int ww = width(w);
            int need = curW == 0 ? ww : curW + (bug("GREEDY_NO_SPACE") ? 0 : 1) + ww;
            if (bug("GREEDY_STRICT_FIT") ? need < W : need <= W) { if (curW > 0) cur.append(' '); cur.append(w); curW = need; continue; }
            if (ww > W) {                                               // a long word: fill what is left of this line, then whole lines
                if (curW > 0 && W - curW - 1 >= 1) {
                    String[] p = cut(w, W - curW - 1);
                    if (!p[0].isEmpty()) { cur.append(' ').append(p[0]); w = p[1]; }
                }
                if (curW > 0) { lines.add(cur.toString()); cur.setLength(0); curW = 0; }
                while (width(w) > W) {
                    String[] p = cut(w, W); if (p[0].isEmpty()) p = new String[]{clusters(w).get(0), w.substring(clusters(w).get(0).length())};  // one cluster wider than W: alone
                    lines.add(p[0]); w = p[1];
                }
                if (!w.isEmpty()) { cur.append(w); curW = width(w); }
                continue;
            }
            lines.add(cur.toString()); cur.setLength(0); cur.append(w); curW = ww;
        }
        if (curW > 0 || cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    // ---- 4. minimum raggedness: words wider than W are first cut into W-wide pieces; cost = sum of (W - width)^2 over all lines but the last ----
    static List<String> pieces(List<String> ws, int W) {
        List<String> out = new ArrayList<>();
        for (String w : ws) {
            while (width(w) > W) { String[] p = cut(w, W); if (p[0].isEmpty()) p = new String[]{clusters(w).get(0), w.substring(clusters(w).get(0).length())}; out.add(p[0]); w = p[1]; }
            if (!w.isEmpty()) out.add(w);
        }
        return out;
    }
    static long lineCost(int W, int lineW, boolean last) { if (last && !bug("DP_LAST_LINE_COUNTS")) return 0; long s = Math.max(0, W - lineW); return bug("DP_LINEAR_COST") ? s : s * s; }
    static long steps;                                                   // inner-loop steps, to show the O(n x words per line) cost
    static int[] breaks(List<String> t, int W) {                         // next[i] = index of the first word of the line after the one starting at i
        int n = t.size(); long[] best = new long[n + 1]; int[] next = new int[n + 1]; int[] w = new int[n];
        for (int i = 0; i < n; i++) w[i] = width(t.get(i));
        for (int i = n - 1; i >= 0; i--) {
            best[i] = Long.MAX_VALUE; int lineW = -1;
            for (int j = i + 1; j <= n; j++) {
                lineW += 1 + w[j - 1]; steps++;
                if (lineW > W && j > i + 1) break;                         // a single piece wider than W (one wide character) may stand alone
                long c = lineCost(W, lineW, j == n) + best[j];
                if (bug("DP_TIE_SHORTER") ? c < best[i] : c <= best[i]) { best[i] = c; next[i] = j; }   // a tie: the longer first line wins (like greedy)
            }
        }
        return next;
    }
    static List<String> optimal(List<String> ws, int W) {
        List<String> t = pieces(ws, W); int[] next = breaks(t, W); List<String> lines = new ArrayList<>();
        for (int i = 0; i < t.size(); i = next[i]) lines.add(String.join(" ", t.subList(i, next[i])));
        return lines;
    }
    static long cost(List<String> lines, int W) { long s = 0; for (int i = 0; i < lines.size(); i++) s += lineCost(W, width(lines.get(i)), i == lines.size() - 1); return s; }

    // ---- 5. alignment ----
    static String justify(String line, int W, boolean last) {
        List<String> ws = words(line); int lw = width(line);
        if ((last && !bug("JUSTIFY_LAST_LINE")) || ws.size() < 2) return ws.size() < 2 && bug("JUSTIFY_SINGLE_PADDED") ? line + " ".repeat(Math.max(0, W - lw)) : line;
        int gaps = ws.size() - 1, extra = W - lw; StringBuilder sb = new StringBuilder(ws.get(0));
        for (int g = 0; g < gaps; g++) {
            boolean more = bug("JUSTIFY_EXTRA_RIGHT") ? g >= gaps - extra % gaps : g < extra % gaps;
            sb.append(" ".repeat(1 + extra / gaps + (more ? 1 : 0))).append(ws.get(g + 1));
        }
        return sb.toString();
    }
    static String centre(String line, int W) { return " ".repeat(Math.max(0, (W - width(line)) / 2)) + line; }
    static String right(String line, int W) { return " ".repeat(Math.max(0, W - width(line))) + line; }
    static List<String> format(String text, int W, String mode, boolean opt) {
        List<String> out = new ArrayList<>();
        String[] paras = text.split("\n\\s*\n", -1);
        for (int p = 0; p < paras.length; p++) {
            if (p > 0) out.add("");
            List<String> ws = words(paras[p]); if (ws.isEmpty()) continue;
            List<String> ls = opt ? optimal(ws, W) : greedy(ws, W);
            for (int i = 0; i < ls.size(); i++) out.add(switch (mode) { case "justify" -> justify(ls.get(i), W, i == ls.size() - 1); case "centre" -> centre(ls.get(i), W); case "right" -> right(ls.get(i), W); default -> ls.get(i); });
        }
        return out;
    }
    static String show(List<String> ls) { StringBuilder sb = new StringBuilder(); for (String l : ls) sb.append('[').append(l.replace('\u00A0', '~')).append(']'); return sb.toString(); }

    // ---- hand rows: {mode, width, text, expected} (mode: g = greedy, o = optimal, j = justify greedy, jo = justify optimal, c = centre, r = right, w = width) ----
    static final String[][] ROWS = {
        {"g", "10", "aaa bb cc ddddd", "[aaa bb cc][ddddd]"},
        {"o", "10", "aaa bb cc ddddd", "[aaa bb cc][ddddd]"},
        {"o", "6", "aaa bb cc ddddd", "[aaa][bb cc][ddddd]"},
        {"g", "6", "aaa bb cc ddddd", "[aaa bb][cc][ddddd]"},
        {"g", "10", "ab cdefghijklmnop", "[ab cdefghi][jklmnop]"},
        {"g", "4", "abc defghijk", "[abc][defg][hijk]"},
        {"g", "5", "abcdefghijkl", "[abcde][fghij][kl]"},
        {"o", "5", "abcdefghijkl x", "[abcde][fghij][kl x]"},
        {"g", "7", "  lead   and\ttrail  \n", "[lead][and][trail]"},
        {"g", "7", "   ", ""},
        {"g", "9", "Rs.\u00A0500 only", "[Rs.~500][only]"},
        {"g", "3", "Rs.\u00A0500", "[Rs.][~50][0]"},
        {"w", "0", "தமிழ்", "4"},
        {"w", "0", "சென்னை", "5"},
        {"w", "0", "日本語", "6"},
        {"w", "0", "a😀b", "4"},
        {"w", "0", "e\u0301", "1"},
        {"g", "4", "日本語です", "[日本][語で][す]"},
        {"g", "5", "日本語です", "[日本][語で][す]"},
        {"g", "1", "日本", "[日][本]"},
        {"o", "1", "日本", "[日][本]"},
        {"g", "2", "தமிழ்", "[த][மி][ழ்]"},
        {"g", "11", "நான் சென்னையில் இருக்கிறேன்", "[நான்][சென்னையில்][இருக்கிறேன்]"},
        {"j", "16", "This is an example of text justification.", "[This    is    an][example  of text][justification.]"},
        {"jo", "16", "This is an example of text justification.", "[This    is    an][example  of text][justification.]"},
        {"j", "10", "a b c d e f g", "[a  b c d e][f g]"},
        {"j", "12", "aaaa bb c dddd", "[aaaa   bb  c][dddd]"},
        {"j", "8", "a b c d e", "[a  b c d][e]"},
        {"j", "5", "hello world", "[hello][world]"},
        {"c", "9", "ab cd efgh", "[  ab cd][  efgh]"},
        {"r", "9", "ab cd efgh", "[    ab cd][     efgh]"},
        {"o", "6", "aa bb cc dd", "[aa bb][cc dd]"},
        {"o", "3", "a b c dd", "[a b][c][dd]"},
        {"o", "8", "a b c d e f", "[a b c d][e f]"},
        {"g", "8", "a b c d e f", "[a b c d][e f]"},
        {"o", "12", "the quick brown fox jumps", "[the quick][brown fox][jumps]"},
        {"g", "12", "the quick brown fox jumps", "[the quick][brown fox][jumps]"},
        {"g", "20", "one\n\ntwo three", "[one][][two three]"},
    };
    static String runRow(String[] r) {
        int W = Integer.parseInt(r[1]); String t = r[2];
        return switch (r[0]) {
            case "w" -> String.valueOf(width(t));
            case "g" -> show(format(t, W, "left", false));
            case "o" -> show(format(t, W, "left", true));
            case "j" -> show(format(t, W, "justify", false));
            case "jo" -> show(format(t, W, "justify", true));
            case "c" -> show(format(t, W, "centre", false));
            default -> show(format(t, W, "right", false));
        };
    }

    // ---- random paragraphs and the checks ----
    static final String[] TAMIL = {"தமிழ்", "சென்னை", "வணக்கம்", "இந்தியா", "நான்", "கற்கிறேன்", "ஜாவா"};
    static final String[] CJK = {"日本", "語", "中文字", "한국어", "テスト", "東京都", "😀", "🙏"};
    static Random rnd; static long checks, fails; static boolean quiet; static PrintWriter dump;
    static void ck(boolean ok, String what) { checks++; if (!ok) { fails++; if (!quiet && fails <= 5) System.out.println("  FAIL " + what); } }
    static String word(boolean asciiOnly) {
        int k = rnd.nextInt(20);
        if (asciiOnly || k < 13) { int len = k == 0 ? 13 + rnd.nextInt(30) : 1 + rnd.nextInt(9); StringBuilder sb = new StringBuilder(); for (int i = 0; i < len; i++) sb.append((char) ('a' + rnd.nextInt(26))); return sb.toString(); }
        if (k < 16) return TAMIL[rnd.nextInt(TAMIL.length)] + (rnd.nextInt(4) == 0 ? TAMIL[rnd.nextInt(TAMIL.length)] : "");
        if (k < 18) return CJK[rnd.nextInt(CJK.length)];
        return "Rs.\u00A0" + rnd.nextInt(10_000);
    }
    static String para(boolean ascii, int n) { StringBuilder sb = new StringBuilder(); String[] gaps = {" ", " ", " ", "  ", "\t", "\n", "\u3000"}; for (int i = 0; i < n; i++) { if (i > 0) sb.append(ascii ? " " : gaps[rnd.nextInt(gaps.length)]); sb.append(word(ascii)); } return sb.toString(); }
    static String noWs(String s) { StringBuilder sb = new StringBuilder(); s.codePoints().filter(c -> !Character.isWhitespace(c)).forEach(sb::appendCodePoint); return sb.toString(); }
    static boolean startsWithMark(String l) { return !l.isEmpty() && isMark(l.codePointAt(0)); }
    static boolean fits(String l, int W) { return width(l) <= W || clusters(l).size() == 1; }
    static long brute(List<String> t, int W) {                            // every one of the 2^(n-1) break sets
        int n = t.size(); long best = Long.MAX_VALUE;
        for (int m = 0; m < 1 << (n - 1); m++) {
            List<String> ls = new ArrayList<>(); int s = 0;
            for (int i = 1; i <= n; i++) if (i == n || (m >> (i - 1) & 1) == 1) { ls.add(String.join(" ", t.subList(s, i))); s = i; }
            if (ls.stream().allMatch(l -> fits(l, W))) best = Math.min(best, costTrue(ls, W));
        }
        return best;
    }
    static long costTrue(List<String> ls, int W) { long s = 0; for (int i = 0; i < ls.size() - 1; i++) { long d = Math.max(0, W - width(ls.get(i))); s += d * d; } return s; }
    static void checkOne(String text, int W, boolean ascii) {
        List<String> ws = words(text); List<String> g = greedy(ws, W), o = optimal(ws, W);
        for (List<String> ls : List.of(g, o)) {
            ck(noWs(String.join("", ls)).equals(noWs(text)) && String.join("", ls).replace(" ", "").equals(String.join("", ws)), "words kept " + text);
            ck(ls.stream().allMatch(l -> fits(l, W) && !l.startsWith(" ") && !l.endsWith(" ") && !l.contains("  ") && !startsWithMark(l)), "line shape W=" + W + " " + show(ls));
        }
        boolean anyLong = ws.stream().anyMatch(w -> width(w) > W);
        if (!anyLong) {
            for (int i = 0; i + 1 < g.size(); i++) ck(width(g.get(i)) + 1 + width(words(g.get(i + 1)).get(0)) > W, "greedy is greedy " + show(g));
            ck(costTrue(o, W) <= costTrue(g, W), "optimal <= greedy " + text);
        }
        List<String> t = pieces(ws, W);
        if (t.size() >= 1 && t.size() <= 13) ck(costTrue(o, W) == brute(t, W), "optimal = brute force W=" + W + " " + show(o));
        for (int i = 0; i < o.size(); i++) {
            String j = justify(o.get(i), W, i == o.size() - 1); boolean last = i == o.size() - 1, multi = words(o.get(i)).size() > 1;
            ck(String.join(" ", words(j)).equals(o.get(i)), "justify keeps words " + j);
            if (!last && multi && width(o.get(i)) <= W) {
                ck(width(j) == W, "justified width " + j);
                int[] gs = gapSizes(j); boolean ok = true; for (int k = 1; k < gs.length; k++) ok &= gs[k] <= gs[k - 1] && gs[0] - gs[k] <= 1; ck(ok, "gaps wider on the left " + j);
            } else ck(j.equals(o.get(i)), "last or single line not stretched [" + j + "]");
        }
        if (dump != null) {
            if (ascii) dump.println("G\t" + W + "\t" + text + "\t" + String.join("|", g));
            StringBuilder sb = new StringBuilder(); for (String p : t) sb.append(width(p)).append(' ');
            dump.println("O\t" + W + "\t" + sb.toString().trim() + "\t" + costTrue(o, W) + "\t" + o.size());
        }
    }
    static int[] gapSizes(String j) { List<Integer> g = new ArrayList<>(); int run = 0; for (char c : j.toCharArray()) { if (c == ' ') run++; else if (run > 0) { g.add(run); run = 0; } } return g.stream().mapToInt(x -> x).toArray(); }
    static void runChecks() {
        checks = 0; fails = 0; rnd = new Random(129);
        for (String[] r : ROWS) ck(runRow(r).equals(r[3]), "hand row " + r[2] + " -> " + runRow(r));
        for (int s = 0; s < 4_000; s++) { boolean ascii = s % 2 == 0; int W = 2 + rnd.nextInt(30); checkOne(para(ascii, rnd.nextInt(s % 10 == 0 ? 60 : 13)), W, ascii); }
        if (dump != null) { Random r2 = new Random(1291); for (int s = 0; s < 3_000; s++) { int c; do c = r2.nextInt(0x20000); while (c >= 0xD800 && c <= 0xDFFF || !Character.isDefined(c)); dump.println("W\t" + Integer.toHexString(c) + "\t" + cpWidth(c)); } }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. Hand rows ==");
        for (String[] r : ROWS) { String got = runRow(r); String in = r[2].replace("\n", "\\n").replace("\t", "\\t").replace('\u00A0', '~'); System.out.printf("  %-2s W=%-2s %-34s -> %s%s%n", r[0], r[1], in.length() > 34 ? in.substring(0, 31) + "..." : in, got, got.equals(r[3]) ? "" : "   EXPECTED " + r[3]); }
        System.out.println("\n== 2. All checks (39 hand rows + 4,000 random paragraphs: ASCII, Tamil, CJK, emoji, Rs. amounts with NBSP; widths 2-31) ==");
        if (args.length > 0) dump = new PrintWriter(args[0], "UTF-8");
        runChecks(); if (dump != null) { dump.close(); dump = null; }
        System.out.printf("  %,d checks, %d failed%n", checks, fails);
        System.out.println("\n== 3. Greedy vs minimum raggedness (2,000 random ASCII paragraphs of 40-120 words, words 1-9 letters) ==");
        System.out.println("  width | paragraphs that differ | mean cost greedy -> optimal | lines greedy -> optimal | optimal used more lines");
        for (int W : new int[]{20, 40, 60}) {
            rnd = new Random(1290 + W); int diff = 0, more = 0; long cg = 0, co = 0, lg = 0, lo = 0;
            for (int s = 0; s < 2_000; s++) {
                StringBuilder sb = new StringBuilder(); int n = 40 + rnd.nextInt(81); for (int i = 0; i < n; i++) { if (i > 0) sb.append(' '); int len = 1 + rnd.nextInt(9); for (int k = 0; k < len; k++) sb.append((char) ('a' + rnd.nextInt(26))); }
                List<String> ws = words(sb.toString()), g = greedy(ws, W), o = optimal(ws, W);
                if (!g.equals(o)) diff++; if (o.size() > g.size()) more++; cg += costTrue(g, W); co += costTrue(o, W); lg += g.size(); lo += o.size();
            }
            System.out.printf("  %5d | %,6d (%4.1f%%) | %8.1f -> %6.1f (%4.1f%% less) | %7.3f -> %7.3f | %d%n", W, diff, diff / 20.0, cg / 2000.0, co / 2000.0, 100.0 * (cg - co) / cg, lg / 2000.0, lo / 2000.0, more);
        }
        rnd = new Random(1299); StringBuilder big = new StringBuilder(); for (int i = 0; i < 10_000; i++) { if (i > 0) big.append(' '); int len = 1 + rnd.nextInt(9); for (int k = 0; k < len; k++) big.append((char) ('a' + rnd.nextInt(26))); }
        steps = 0; optimal(words(big.toString()), 60); long s60 = steps; steps = 0; optimal(words(big.toString()), 120);
        System.out.printf("  DP inner steps for 10,000 words: width 60 -> %,d (%.1f a word), width 120 -> %,d (%.1f a word); all pairs would be %,d%n", s60, s60 / 1e4, steps, steps / 1e4, 10_000L * 10_001 / 2);
        System.out.println("\n== 4. Planted bugs (each must fail at least one check) ==");
        String[] bugs = {"MARKS_COUNT_1", "WIDE_AS_1", "WIDTH_IS_LENGTH", "NBSP_BREAKS", "SPLIT_INSIDE_CLUSTER", "GREEDY_STRICT_FIT", "GREEDY_NO_SPACE",
                         "DP_LAST_LINE_COUNTS", "DP_LINEAR_COST", "DP_TIE_SHORTER", "JUSTIFY_EXTRA_RIGHT", "JUSTIFY_LAST_LINE", "JUSTIFY_SINGLE_PADDED"};
        int caught = 0; quiet = true;
        for (String b : bugs) { BUG = b; long f; try { runChecks(); f = fails; } catch (Exception e) { f = fails + 1; System.out.println("  (" + b + " stopped the run: " + e + ")"); } BUG = ""; caught += f > 0 ? 1 : 0; System.out.printf("  %-22s fails %,6d of %,d checks%n", b, f, checks); }
        System.out.printf("caught %d of %d%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
== 1. Hand rows ==
  g  W=10 aaa bb cc ddddd                    -> [aaa bb cc][ddddd]
  o  W=10 aaa bb cc ddddd                    -> [aaa bb cc][ddddd]
  o  W=6  aaa bb cc ddddd                    -> [aaa][bb cc][ddddd]
  g  W=6  aaa bb cc ddddd                    -> [aaa bb][cc][ddddd]
  g  W=10 ab cdefghijklmnop                  -> [ab cdefghi][jklmnop]
  g  W=4  abc defghijk                       -> [abc][defg][hijk]
  g  W=5  abcdefghijkl                       -> [abcde][fghij][kl]
  o  W=5  abcdefghijkl x                     -> [abcde][fghij][kl x]
  g  W=7    lead   and\ttrail  \n            -> [lead][and][trail]
  g  W=7                                     -> 
  g  W=9  Rs.~500 only                       -> [Rs.~500][only]
  g  W=3  Rs.~500                            -> [Rs.][~50][0]
  w  W=0  தமிழ்                              -> 4
  w  W=0  சென்னை                             -> 5
  w  W=0  日本語                                -> 6
  w  W=0  a😀b                               -> 4
  w  W=0  é                                 -> 1
  g  W=4  日本語です                              -> [日本][語で][す]
  g  W=5  日本語です                              -> [日本][語で][す]
  g  W=1  日本                                 -> [日][本]
  o  W=1  日本                                 -> [日][本]
  g  W=2  தமிழ்                              -> [த][மி][ழ்]
  g  W=11 நான் சென்னையில் இருக்கிறேன்        -> [நான்][சென்னையில்][இருக்கிறேன்]
  j  W=16 This is an example of text just... -> [This    is    an][example  of text][justification.]
  jo W=16 This is an example of text just... -> [This    is    an][example  of text][justification.]
  j  W=10 a b c d e f g                      -> [a  b c d e][f g]
  j  W=12 aaaa bb c dddd                     -> [aaaa   bb  c][dddd]
  j  W=8  a b c d e                          -> [a  b c d][e]
  j  W=5  hello world                        -> [hello][world]
  c  W=9  ab cd efgh                         -> [  ab cd][  efgh]
  r  W=9  ab cd efgh                         -> [    ab cd][     efgh]
  o  W=6  aa bb cc dd                        -> [aa bb][cc dd]
  o  W=3  a b c dd                           -> [a b][c][dd]
  o  W=8  a b c d e f                        -> [a b c d][e f]
  g  W=8  a b c d e f                        -> [a b c d][e f]
  o  W=12 the quick brown fox jumps          -> [the quick][brown fox][jumps]
  g  W=12 the quick brown fox jumps          -> [the quick][brown fox][jumps]
  g  W=20 one\n\ntwo three                   -> [one][][two three]

== 2. All checks (39 hand rows + 4,000 random paragraphs: ASCII, Tamil, CJK, emoji, Rs. amounts with NBSP; widths 2-31) ==
  89,268 checks, 0 failed

== 3. Greedy vs minimum raggedness (2,000 random ASCII paragraphs of 40-120 words, words 1-9 letters) ==
  width | paragraphs that differ | mean cost greedy -> optimal | lines greedy -> optimal | optimal used more lines
     20 |  1,859 (93.0%) |    386.7 ->  345.1 (10.8% less) |  27.018 ->  27.019 | 3
     40 |  1,357 (67.9%) |    181.4 ->  164.6 ( 9.3% less) |  12.906 ->  12.906 | 0
     60 |    987 (49.4%) |    120.8 ->  111.4 ( 7.8% less) |   8.792 ->   8.792 | 0
  DP inner steps for 10,000 words: width 60 -> 109,240 (10.9 a word), width 120 -> 209,673 (21.0 a word); all pairs would be 50,005,000

== 4. Planted bugs (each must fail at least one check) ==
  MARKS_COUNT_1          fails      3 of 89,914 checks
  WIDE_AS_1              fails      4 of 88,562 checks
  WIDTH_IS_LENGTH        fails      6 of 89,273 checks
  NBSP_BREAKS            fails  1,794 of 89,357 checks
  SPLIT_INSIDE_CLUSTER   fails    251 of 89,178 checks
  GREEDY_STRICT_FIT      fails    780 of 89,687 checks
  GREEDY_NO_SPACE        fails  2,728 of 88,653 checks
  DP_LAST_LINE_COUNTS    fails  1,332 of 89,078 checks
  DP_LINEAR_COST         fails    274 of 89,122 checks
  DP_TIE_SHORTER         fails      1 of 89,266 checks
  JUSTIFY_EXTRA_RIGHT    fails  1,782 of 89,268 checks
  JUSTIFY_LAST_LINE      fails  1,367 of 89,268 checks
  JUSTIFY_SINGLE_PADDED  fails  8,911 of 89,268 checks
caught 13 of 13
```

The independent check (`java FmtLab dump.txt && python3 xcheck.py dump.txt`):

```python
# Independent check for LLD Day 129: Python's textwrap (greedy), a Python forward DP (minimum raggedness) and unicodedata widths against Java's dump
import sys, textwrap, unicodedata, collections, random
G, O, Wd = [], [], []
for line in open(sys.argv[1], encoding='utf-8'):
    f = line.rstrip('\n').split('\t')
    if f[0] == 'G': G.append((int(f[1]), f[2], f[3]))
    elif f[0] == 'O': O.append((int(f[1]), [int(x) for x in f[2].split()] if f[2] else [], int(f[3]), int(f[4])))
    else: Wd.append((int(f[1], 16), int(f[2])))
kinds = collections.Counter()
for W, text, j in G:
    p = textwrap.wrap(text, W, break_on_hyphens=False)
    if '|'.join(p) == j: kinds['same'] += 1
    elif '|'.join(l.rstrip(' ') for l in p) == j: kinds['textwrap left a trailing space (a long word with 0 columns left)'] += 1
    else: kinds['OTHER'] += 1; print('  differ', W, repr(text), p, '|', j)
print(f'greedy: {len(G):,} ASCII paragraphs vs textwrap.wrap:', dict(kinds))
def forward(ws, W):                       # f[j] = least cost of the first j pieces; the last line is free
    n = len(ws); INF = float('inf'); f = [0] + [INF] * n; lines = [0] + [0] * n
    pre = [0]
    for w in ws: pre.append(pre[-1] + w)
    for j in range(1, n + 1):
        for i in range(j - 1, -1, -1):
            lw = pre[j] - pre[i] + (j - i - 1)
            if lw > W and j - i > 1: break
            c = f[i] + (0 if j == n else max(0, W - lw) ** 2)
            if c < f[j] or (c == f[j] and lines[i] + 1 < lines[j]): f[j], lines[j] = c, lines[i] + 1
    return f[n], lines[n]
bad_c = bad_l = 0
for W, ws, c, nl in O:
    pc, pl = forward(ws, W) if ws else (0, 0)
    bad_c += pc != c; bad_l += pl != nl
print(f'optimal: {len(O):,} paragraphs, Python forward DP cost differs on {bad_c}; line count differs on {bad_l} (ties may legally differ)')
def pw(c):
    ch = chr(c)
    if unicodedata.category(ch) in ('Mn', 'Me', 'Cf'): return 0
    return 2 if unicodedata.east_asian_width(ch) in ('W', 'F') else 1
wk = collections.Counter()
for c, j in Wd:
    p = pw(c)
    if p == j: wk['same'] += 1
    else: wk[f'Java {j} Python {p}'] += 1
print(f'widths: {len(Wd):,} random defined code points below U+20000 vs unicodedata (category + east_asian_width):', dict(wk))
ex = collections.defaultdict(list)
for c, j in Wd:
    if pw(c) != j: ex[(j, pw(c))].append(f'U+{c:04X} {unicodedata.name(chr(c), "?")[:28]}')
for k, v in sorted(ex.items()): print(f'  Java {k[0]} Python {k[1]}: e.g.', '; '.join(v[:3]))
r = random.Random(129); copy = list(O)
for i in r.sample(range(len(copy)), 100): W, ws, c, nl = copy[i]; copy[i] = (W, ws, c + 1, nl)
print('test of the test (100 costs changed in a copy): differ:', sum(1 for W, ws, c, nl in copy if (forward(ws, W)[0] if ws else 0) != c))
```

Its output:

```text
greedy: 2,000 ASCII paragraphs vs textwrap.wrap: {'textwrap left a trailing space (a long word with 0 columns left)': 258, 'same': 1742}
optimal: 4,000 paragraphs, Python forward DP cost differs on 0; line count differs on 0 (ties may legally differ)
widths: 3,000 random defined code points below U+20000 vs unicodedata (category + east_asian_width): {'same': 2686, 'Java 1 Python 2': 306, 'Java 2 Python 1': 8}
  Java 1 Python 2: e.g. U+1718F ?; U+17837 ?; U+187CF ?
  Java 2 Python 1: e.g. U+1F5EE LEFT ANGER BUBBLE; U+1F53E LOWER RIGHT SHADOWED WHITE C; U+1F5F6 BALLOT BOLD SCRIPT X
test of the test (100 costs changed in a copy): differ: 100
```

## 8. How the built-in pieces work inside
```java
import java.text.BreakIterator; import java.util.*;
// LLD Day 129: the JDK pieces under a paragraph formatter, and their traps (each line printed by the JDK itself)
public class BuiltIns {
    static List<String> pieces(BreakIterator b, String s) { b.setText(s); List<String> out = new ArrayList<>(); for (int st = b.first(), en = b.next(); en != BreakIterator.DONE; st = en, en = b.next()) out.add(s.substring(st, en)); return out; }
    static String tryIt(java.util.function.Supplier<Object> f) { try { return String.valueOf(f.get()); } catch (RuntimeException e) { return e.getClass().getSimpleName(); } }
    public static void main(String[] a) {
        for (String s : new String[]{"சென்னை", "日本語", "😀"}) System.out.println("(1) \"" + s + "\": length " + s.length() + ", code points " + s.codePointCount(0, s.length()) + ", types " + Arrays.toString(s.codePoints().map(Character::getType).toArray()));
        System.out.println("(2) %-8s pads by chars, not columns: [" + String.format("%-8s", "abc") + "] [" + String.format("%-8s", "日本語") + "] [" + String.format("%-8s", "சென்னை") + "]");
        System.out.println("(3) split: \"  a  b \".split(\" \") = " + Arrays.toString("  a  b ".split(" ")) + "; split(\"\\\\s+\") = " + Arrays.toString("  a  b ".split("\\s+")) + "; \"\".split(\"\\\\s+\").length = " + "".split("\\s+").length);
        System.out.println("(4) isWhitespace: U+0020 " + Character.isWhitespace(' ') + ", U+00A0 (no-break) " + Character.isWhitespace(0xA0) + ", U+2007 (figure) " + Character.isWhitespace(0x2007) + ", U+3000 (ideographic) " + Character.isWhitespace(0x3000) + "; isSpaceChar(U+00A0) " + Character.isSpaceChar(0xA0));
        String id = "\u3000x\u3000";
        System.out.println("(5) trim vs strip on U+3000 x U+3000: trim length " + id.trim().length() + ", strip length " + id.strip().length() + "; \"\\u00A0x\".strip() length " + "\u00A0x".strip().length());
        System.out.println("(6) Tamil marks: U+0BC6 (vowel sign e) type " + Character.getType(0x0BC6) + " = COMBINING_SPACING_MARK, U+0BCD (virama) type " + Character.getType(0x0BCD) + " = NON_SPACING_MARK, U+200D (ZWJ) type " + Character.getType(0x200D) + " = FORMAT");
        System.out.println("(7) BreakIterator characters: \"சென்னை\" -> " + pieces(BreakIterator.getCharacterInstance(), "சென்னை") + ", \"e\\u0301x\" -> " + pieces(BreakIterator.getCharacterInstance(), "e\u0301x").size() + " pieces");
        System.out.println("(8) BreakIterator line breaks: " + pieces(BreakIterator.getLineInstance(Locale.ROOT), "state-of-the-art Rs.\u00A0500 日本語です"));
        System.out.println("(9) \" \".repeat(-1) -> " + tryIt(() -> " ".repeat(-1)) + "; \" \".repeat(0) -> [" + " ".repeat(0) + "]");
        int sum = 0; long lsum = 0; for (int i = 0; i < 1_000_000; i++) { sum += 60 * 60; lsum += 60 * 60; }
        System.out.println("(10) a million lines with 60 spare columns: int cost " + sum + ", long cost " + lsum);
        System.out.println("(11) String.join(\" \", List.of()) = [" + String.join(" ", List.of()) + "]; \"a\\n\\n b\".split(\"\\\\n\\\\s*\\\\n\") = " + Arrays.toString("a\n\n b".split("\n\\s*\n")));
    }
}
```

Real output (JDK 21):

```text
(1) "சென்னை": length 6, code points 6, types [5, 8, 5, 6, 5, 8]
(1) "日本語": length 3, code points 3, types [5, 5, 5]
(1) "😀": length 2, code points 1, types [28]
(2) %-8s pads by chars, not columns: [abc     ] [日本語     ] [சென்னை  ]
(3) split: "  a  b ".split(" ") = [, , a, , b]; split("\\s+") = [, a, b]; "".split("\\s+").length = 1
(4) isWhitespace: U+0020 true, U+00A0 (no-break) false, U+2007 (figure) false, U+3000 (ideographic) true; isSpaceChar(U+00A0) true
(5) trim vs strip on U+3000 x U+3000: trim length 3, strip length 1; "\u00A0x".strip() length 2
(6) Tamil marks: U+0BC6 (vowel sign e) type 8 = COMBINING_SPACING_MARK, U+0BCD (virama) type 6 = NON_SPACING_MARK, U+200D (ZWJ) type 16 = FORMAT
(7) BreakIterator characters: "சென்னை" -> [செ, ன், னை], "e\u0301x" -> 2 pieces
(8) BreakIterator line breaks: [state-, of-, the-, art , Rs. 500 , 日, 本, 語, で, す]
(9) " ".repeat(-1) -> IllegalArgumentException; " ".repeat(0) -> []
(10) a million lines with 60 spare columns: int cost -694967296, long cost 3600000000
(11) String.join(" ", List.of()) = []; "a\n\n b".split("\\n\\s*\\n") = [a,  b]
```

- **(1)** `சென்னை` is 6 `char`s and 6 code points: letter (type 5), spacing mark (8), letter, non-spacing mark (6), letter, spacing mark. Only the virama is 0 columns in my rule, so 5 columns. The emoji is 2 `char`s for 1 code point.
- **(2)** `String.format("%-8s")` pads to 8 **chars**: `日本語` gets 5 spaces and takes 11 columns on screen; tables of mixed scripts drift. Pad with `" ".repeat(W - width(s))` instead.
- **(3)** `split(" ")` gives empty strings for runs of spaces and a leading empty string; `split("\\s+")` still gives a leading empty string; `"".split("\\s+")` has **one** element (the empty string), not zero. The lab walks code points instead.
- **(4)** `isWhitespace` is false for NBSP and the figure space U+2007 (both "no-break" by design) and true for U+3000; `isSpaceChar` is true for NBSP. Pick the one that matches the meaning you want.
- **(5)** `trim()` removes only characters ≤ U+0020, so it leaves U+3000; `strip()` uses `isWhitespace`, so it removes U+3000 but keeps NBSP.
- **(6)** The three mark types the cluster rule uses; `Character.getType` returns them as the constants 8, 6 and 16.
- **(7)** The JDK's character `BreakIterator` cuts `சென்னை` into `செ`, `ன்`, `னை`: the same clusters as the lab. `e` + combining acute is one piece.
- **(8)** The JDK's line `BreakIterator` (Unicode line-breaking rules) allows breaks **after hyphens** and **between CJK characters**, and not at the NBSP: a fuller rule set than "split on spaces" (follow-up 2 in Section 11).
- **(9)** `" ".repeat(negative)` throws: always clamp the padding with `Math.max(0, …)`, because a single wide character can be wider than W.
- **(10)** Costs are squares; a long document overflows `int`. The lab uses `long`.
- **(11)** `String.join` on an empty list is `""`; the paragraph split keeps the leading space of the next paragraph, which `words` then drops.

## 9. Dry run
**Optimal breaks of `aaa bb cc ddddd` (widths 3, 2, 2, 5) at W = 6.** best[i] = least cost to set words i… to the end; best[4] = 0.

| i (first word) | candidate line | line width | cost (slack², last line 0) | + best[j] | total | keep |
|---|---|---|---|---|---|---|
| 3 `ddddd` | `ddddd` | 5 | 0 (last) | 0 | 0 | best[3] = 0, next 4 |
| 2 `cc` | `cc` | 2 | 16 | best[3] = 0 | 16 | |
| 2 | `cc ddddd` | 8 > 6 | stop | | | best[2] = 16, next 3 |
| 1 `bb` | `bb` | 2 | 16 | best[2] = 16 | 32 | |
| 1 | `bb cc` | 5 | 1 | best[3] = 0 | **1** | best[1] = 1, next 3 |
| 0 `aaa` | `aaa` | 3 | 9 | best[1] = 1 | **10** | |
| 0 | `aaa bb` | 6 | 0 | best[2] = 16 | 16 | |
| 0 | `aaa bb cc` | 9 > 6 | stop | | | best[0] = 10, next 1 |

Follow `next` from 0: 0 → 1 → 3 → 4, so `aaa / bb cc / ddddd`, cost 10. Greedy took `aaa bb` because it fits perfectly, and paid 16 later: **a locally perfect line can be globally bad.**

**Justifying `This is an example of text justification.` at W = 16.** Greedy lines: `This is an` (10), `example of text` (15), `justification.` (last).
- Line 1: extra = 6, gaps = 2 → each gap 1 + 6 ÷ 2 = 4, remainder 0: `This····is····an`.
- Line 2: extra = 1, gaps = 2 → each gap 1 + 0, and the remainder 1 goes to the **first** gap: `example··of·text`.
- Line 3 is the last: left as it is.

**Cutting `தமிழ்` at W = 2.** Clusters: `த` (1), `மி` (ம 1 + ி 1 = 2), `ழ்` (ழ 1 + ் 0 = 1). `த` fits; adding `மி` makes 3 > 2, so line 1 is `த`; line 2 `மி`; line 3 `ழ்`. Cutting by code point instead gives `தம` / `ிழ்`: a line starting with a vowel sign.

**A tie at W = 3, `a b c dd`:** `a / b c / dd` costs 4 + 0 = 4, and `a b / c / dd` costs 0 + 4 = 4. The rule "≤ keeps the later end" picks the longer first line: `a b / c / dd`.

## 10. Sizes and speed, measured
- **Greedy vs optimal** (2,000 random paragraphs of 40–120 words at each width, Section 7, part 3): the optimal breaks differ from greedy in 93% of paragraphs at width 20, 68% at 40, 49% at 60, and lower the cost by **10.8%, 9.3% and 7.8%**. The line count is almost never higher: 3 paragraphs of 6,000 got one extra line.
- **DP work:** the inner loop stops as soon as a line is too wide, so each word is tried with only the few words that can share its line: **109,240 steps for 10,000 words at width 60** (10.9 per word), 209,673 at width 120 (21.0). That is O(n × words per line), not the O(n²) = 50,005,000 pairs. Memory: two arrays of n + 1.
- **Greedy** is O(total characters), one pass.
- **The whole run** (about 90,000 checks, of which the brute force over up to 4,096 break sets per short paragraph is most, then 13 bug re-runs) takes about 30 seconds including JVM start; not timed more finely.

## 11. Extensibility: likely follow-ups
1. **Hyphenation:** let words break at allowed points (`hy-phen-a-tion`, from a dictionary or Liang's patterns as used by TeX, from memory), adding a visible `-` that costs one column and a penalty (practice C5).
2. **Unicode line breaking (UAX #14):** break after hyphens, between CJK characters, never before `。` or `)`; the JDK's `BreakIterator.getLineInstance` implements a version of it (Section 8).
3. **Proportional fonts:** widths in pixels from font metrics; the DP doesn't change, only `width`.
4. **Full Knuth–Plass:** stretchable and shrinkable glue, penalties, "fitness classes" so a tight line isn't next to a loose one, and looking at the whole paragraph.
5. **Re-flow on demand:** an e-reader keeps paragraphs separate, so a font change re-runs the DP per visible paragraph only (practice B1).
6. **Right-to-left scripts** (Arabic, Hebrew) and mixed directions: the line breaking is on logical order, the drawing reverses runs.
7. **Truncation with an ellipsis** by width (`Vignesh Sakthi…`), for notification previews and table cells.

## 12. Common mistakes
1. **Using `String.length()` or `%-10s` for column alignment.**
2. **Forgetting the space between words** or using `<` where `≤` is right.
3. **Splitting on `" "`** (breaks on tabs and newlines badly, and gives empty words) or **treating NBSP as a space**.
4. **Cutting a word between a letter and its mark.**
5. **Charging for the last line** in the DP, or using linear slack.
6. **Stretching the last line or a single-word line** when justifying; **trailing spaces** on padded lines.
7. **Putting the extra spaces on the right** (the usual convention, and LeetCode 68's, is left).
8. **No rule for a character wider than the line** (W = 1 with `日`): an infinite loop or an exception from `repeat(-1)`.
9. **`int` for summed squared costs.**
10. **Believing greedy is optimal** because it is optimal for the **number** of lines (it is, from memory a classic exchange argument) but not for raggedness.

## 13. Every-corner checklist
- [ ] Empty text and whitespace-only text → no lines; blank line between paragraphs kept.
- [ ] Tabs, newlines, U+3000 split words; NBSP doesn't.
- [ ] Width: marks Mn/Me/Cf 0, spacing marks 1, wide 2, emoji 2; `width ≤ W` uses `≤`.
- [ ] A word of exactly W columns sits alone on one line; a longer one is cut between clusters.
- [ ] A single cluster wider than W stands alone (the only line allowed over W).
- [ ] DP: last line free, squared slack, `long` costs, fixed tie rule.
- [ ] Justify: exactly W, extras on the left, last and single-word lines untouched, no trailing spaces.
- [ ] Centre: `(W − width) / 2` spaces on the left, rounded down; right: `W − width`.

## 14. Interview questions with answers
1. **Greedy or DP for word wrap?** Greedy minimises the number of lines and is O(n); the DP minimises raggedness (sum of slack²) and is O(n × words per line). Editors and terminals use greedy; typesetting uses the DP family.
2. **Why square the slack?** To prefer two lines short by 2 (cost 8) over one line short by 4 (cost 16): it evens out the edge. With linear slack the total is nearly constant.
3. **Why is the last line free?** It is meant to be short; charging for it would pull words down from earlier lines.
4. **State the recurrence.** best[i] = min over j of cost(line i..j−1) + best[j], best[n] = 0, only for lines that fit; answer best[0], reconstruct with next[i].
5. **How do you measure width?** Per code point: marks 0, East Asian wide/full-width 2, others 1 (a terminal's `wcwidth`); in a GUI, font metrics in pixels.
6. **How do you justify a line?** extra = W − width, gaps = words − 1; each gap gets 1 + extra ÷ gaps, and the first extra mod gaps gaps get one more.
7. **A word longer than the line?** Cut it between grapheme clusters (or hyphenate); a single cluster wider than the line stands alone.
8. **How would you test it?** Invariants (words kept, widths, no spaces at the edges), a brute force for small inputs, another implementation (`textwrap`), hand rows for ties and scripts, planted bugs.
9. **Complexity of re-flowing a 100,000-word book?** About a million DP steps at width 60 (Section 10): a few milliseconds of CPU, from memory; per paragraph it is far less.

## 15. Scenario-based questions
1. **"The help text of our CLI looks broken in Japanese."** The code pads with `%-20s`; measure display width and pad with spaces by columns.
2. **"An amount `Rs. 1,250` got split across two lines on the receipt."** Use a NBSP between `Rs.` and the number, and don't treat NBSP as a break.
3. **"Tamil names on the printed receipt show a vowel sign at the start of a line."** The cutter splits by code point; cut by clusters.
4. **"Justified paragraphs have huge gaps on short last lines."** The last line is being stretched; leave it left-aligned.
5. **"Re-flowing a 900-page book on font change freezes the e-reader."** Re-flow only the visible paragraphs first, the rest in the background, and cache per paragraph and width.

## 16. Quick revision
- Width in columns: marks 0, wide 2, else 1; never `length()` or `%-Ns`.
- Words on `isWhitespace`; NBSP is not a break; cut long words between clusters.
- Greedy: fill each line (`≤ W`, count the spaces); fewest lines, ragged edge.
- DP: best[i] = min cost(i..j−1) + best[j]; cost = slack², last line free; stop the inner loop when the line is too wide; ties to the longer first line.
- Justify: extras to the left gaps; not the last or single-word line; no trailing spaces.
- Test with invariants, a brute force, `textwrap`, and hand rows for Tamil and CJK.
- Related: greedy word wrap as a warm-up in [Backend Day 56 practice](../backend/day-56-practice-problems.md); text encodings in [Backend Day 39](../backend/day-39-text-encodings-unicode-utf8.md); code points and labels in [LLD Day 128](day-128-punycode-and-internationalised-domain-names.md); a text buffer in [LLD Day 83](day-83-rope-text-buffer.md); an editor with undo in [LLD Day 24](day-24-text-editor-undo-redo.md).

**Practice:** [day-129-practice-problems.md](day-129-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.
