# Backend Day 115: How `java.util.Scanner` Works Inside (one `char` buffer of **1,024** chars that is slid to the front or **doubled** when full; one `Matcher` that first **skips the delimiters** (by default `\p{javaWhitespace}+`), then calls a token **complete only when a delimiter follows it or the input has ended**, waiting for more input whenever the regex "hit the end" of what has arrived; `nextInt` is the same token step with a **big integer regex** (signs, Unicode digits, and the locale's **group separator** in groups of exactly three) followed by `Integer.parseInt`; a token of the wrong shape is **not consumed**; `hasNext...` remembers where it started and **puts the position back**; and `nextLine` is a different regex, `.*(\r\n|[\n\r\u2028\u2029\u0085])|.+$`, that returns the rest of the current line, which is why `nextInt()` followed by `nextLine()` gives `""`)

**Goal:**
- Predict what any mix of `next`, `nextInt`, `hasNext`, `hasNextInt`, `nextLine` and `hasNextLine` returns, including the traps: `nextInt()` then `nextLine()` on `"5\nhello\n"` gives `5`, `""`; a failed `nextInt()` on `"abc"` leaves `"abc"` in place, so a retry loop without `next()` never ends; `"1,234"` is the int `1234` but `"12,34"` and `"0,123"` are not ints at all; `"2147483648"` makes `hasNextInt()` false; `"١٢٣"` (Arabic-Indic digits) is `123`.
- Know how the buffer works, how much it asks its `Reader` for (`1024`, then `1024, 2048, 4096...` while a long token grows the buffer), and why one 5,000-character token is still read in one piece.
- Know what the locale changes (`Locale.GERMANY` reads `"1.234"` as `1234`, `en-IN` refuses lakh grouping `"12,34,567"`, `Locale.FRANCE` groups with U+202F, not the ordinary no-break space).
- Know the costs on this box: reading 1,000,000 ints with `Scanner.nextInt` took about 272–342 ns per int, `BufferedReader` + `split` + `parseInt` 44.5–65.6 ns, `StreamTokenizer` 158–161 ns, a hand-written byte reader 16.3–17.5 ns.
- Ready for: "Why does `nextLine()` return an empty string after `nextInt()`?", "Why is my `Scanner` loop infinite?", "Why is `Scanner` slow for competitive programming?", "What does `hasNext` do to the position?", "What delimiter does `Scanner` use?", "Why did closing my `Scanner` break `System.in`?".

**Run:** `javac ScanLab.java && java ScanLab` on JDK 21 (about 25 seconds: 26 corner cases next to the JDK, locale corners, the read sizes, 3,000 random worlds compared with the JDK, then 10 planted bugs each re-running all of them). The timed part: `javac ScanTimed.java && java ScanTimed` (about 4 seconds).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** I **read the JDK 21 source** of `java/util/Scanner.java`, fetched from the OpenJDK `jdk21u` repository on GitHub: `readInput`, `makeSpace`, `getCompleteTokenInBuffer`, `hasTokenInBuffer`, `findPatternInBuffer`, `findWithinHorizon`, `next`, `next(Pattern)`, `hasNext`, `hasNext(Pattern)`, `nextInt`, `hasNextInt`, `nextLine`, `hasNextLine`, `saveState`/`revertState`, `throwFor`, `buildIntegerPatternString`, `processIntegerToken`, `useLocale` and `close`. The code in section 1 is shortened from those methods. My `MiniScanner` in the lab is a re-write of the same steps, and the lab checks it against the real class.
- `ScanLab` printed the same output on 6 runs (md5 `ecd431e7`), and the pasted output is a 7th.
- **Checked by a separate program:** `java ScanLab FILE` dumps the 3,000 random worlds with the JDK's answers; `xcheck.py` recomputes every answer in **Python on the whole string at once** (no buffer, no chunks, its own whitespace, digit, integer-shape and line-end rules). Result: 0 differences (section 3). So the buffering really is invisible: the answers depend only on the text and the calls, never on how the text arrived.
- `ScanTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:** nothing. The lab matched the JDK on the first run (26/26 corners, 0 of 3,000 worlds), `xcheck.py` matched on its first run, and all 10 planted bugs were caught on the first run. One is caught only barely: `COMPACT_IGNORES_SAVED` changes 2 of the 3,000 worlds (plus one corner built for it), because it needs a `hasNext...` call whose look-ahead fills the whole 1,024-char buffer.
- **Not shown on the box:** `processIntegerToken`'s branch for locales whose negative numbers have a **suffix** (for example `5-`) reads as if it keeps the suffix; no locale on this box has a negative suffix, so I could not run it. I mention it only as "the code looks like this", not as a fact about behaviour.

**What you'll be able to do after this:**
- Write a small `Scanner` yourself (about 150 lines) and have it agree with the JDK on mixed calls, odd line endings and input that arrives one character at a time.
- Choose between `Scanner`, `BufferedReader` + `split`, `StreamTokenizer` and a byte reader, knowing what each costs and what each accepts.

---

## 1. Simple explanation
**In one line:** `Scanner` is a reader with a **small window** (the buffer) that slides along the input; each call asks a regex "what is at the front of the window?", and if the answer could still change when more text arrives, it **waits for more text** before answering.

**Picture:** a cashier reading numbers off a long paper roll that is fed through a small window. Before saying "the next number is 12" the cashier must see the space **after** the 2, otherwise the number might be 123 with the 3 still under the cover. Before saying "that was the last number" the cashier must see the end of the roll.

**The state** (fields in `Scanner.java`, plus one I name `saved`):

| Field | Meaning |
|---|---|
| `buf` | `CharBuffer`, starts at `BUFFER_SIZE = 1024` chars |
| `position` | Index in `buf` of the first char not used yet |
| `buf.limit()` | One past the last char that has arrived |
| `sourceClosed` | The `Reader` said "end" (`read` returned -1) |
| `needInput` | "My answer could change with more text: read more, then ask again" |
| `skipped` | Leading delimiters already skipped during this call |
| `savedScannerPosition` | Where a `hasNext...` call started, so it can go back |
| `hasNextPattern`, `hasNextResult`, `typeCache` | What the last `hasNext...` found, so the next `next...` does not scan again |

**Reading more: `readInput` and `makeSpace`.** When the buffer is full, `makeSpace` first slides the unused part to the front (`compact`), dropping what was already used; the drop point is `savedScannerPosition` during a `hasNext...` call (so that call can still go back), otherwise `position`. Only if **nothing** can be dropped (the token or line being read already fills the buffer) is the buffer **doubled**. Then it asks the `Reader` for **all the free space** (`capacity - limit` chars). A `-1` sets `sourceClosed`.

**A token (`next`, `nextInt`): `getCompleteTokenInBuffer(pattern)`**, shortened:

```java
matcher.usePattern(delimPattern);
if (!skipped) {                                   // skip leading delimiters once per call
    matcher.region(position, buf.limit());
    if (matcher.lookingAt()) {                    // delimiters right here
        if (matcher.hitEnd() && !sourceClosed) { needInput = true; return null; }   // the run may go on
        skipped = true; position = matcher.end();
    }
}
if (position == buf.limit()) { if (sourceClosed) return null; needInput = true; return null; }
matcher.region(position, buf.limit());
boolean foundNextDelim = matcher.find();          // where does the token end?
if (foundNextDelim && matcher.end() == position) foundNextDelim = matcher.find();
if (foundNextDelim) {
    if (matcher.requireEnd() && !sourceClosed) { needInput = true; return null; }
    int tokenEnd = matcher.start();
    matcher.usePattern(pattern);                  // (?s).*  for next(), the integer regex for nextInt()
    matcher.region(position, tokenEnd);
    if (matcher.matches()) { String s = matcher.group(); position = matcher.end(); return s; }
    return null;                                  // a complete token of the wrong shape
}
if (sourceClosed) { /* the rest of the input is the token: same matches() test on [position, limit) */ }
needInput = true; return null;                    // no delimiter yet: the token may go on
```

and `next(pattern)` around it:

```java
while (true) {
    String token = getCompleteTokenInBuffer(pattern);
    if (token != null) { skipped = false; return token; }
    if (needInput) readInput();
    else throwFor();     // NoSuchElementException if sourceClosed and position == limit, else InputMismatchException
}
```

Four things follow from this code, and most `Scanner` surprises are one of them:
1. **The token ends where the delimiter starts, and `position` stops there.** The delimiter after the token (for example the `\n` after `5`) is **left in the input**. The next `next()` skips it; the next `nextLine()` does **not**.
2. **A complete token of the wrong shape is not consumed.** `nextInt()` on `"abc"` throws `InputMismatchException` and `abc` is still the next token. But the delimiters **before** it were already skipped, and they stay skipped.
3. **"I can't tell yet" means read more.** `hitEnd()` ("the regex looked at the last char that has arrived") while skipping, or a missing delimiter after the token, makes it read more. That is why `Scanner` on a keyboard **blocks** until you press Enter: the line has no delimiter after the last token yet.
4. **The token is the text between two delimiters**, whatever the pattern is. `nextInt()` does not look for "digits at the front"; it takes the whole next token and asks whether **all** of it is an integer.

**`nextInt()`**: `next(integerPattern())`; if the match used the "grouped" branch, `processIntegerToken` removes the group separators; then `Integer.parseInt`. If `parseInt` throws (the shape was right but the value is too big), it sets `position = matcher.start()` ("don't skip bad token") and throws `InputMismatchException`.

**The integer regex** (`buildIntegerPatternString`, radix 10, `Locale.US`):

```text
digit    = ((?i)[0123456789\p{javaDigit}])          any Unicode decimal digit, like ٣ or ９
non0     = [\p{javaDigit}&&[^0]]                    a digit that is not the ASCII 0
grouped  = (non0 digit? digit? (\x{2c} digit digit digit)+)     1,234  12,345  123,456,789
numeral  = ((digit++) | grouped)
integer  = ([-+]? numeral)  |  (numeral)  |  (\Q-\E numeral)    the last two come from the locale
```

The group separator `\x{2c}` is `,` here; `useLocale` puts in the locale's own (`.` in Germany, U+202F in France, U+066C in Egypt). Note what the grouped branch **refuses**: a first group of 4 or more (`"1234,567"`), a group of 2 (`"12,34"`, so India's lakh style `12,34,567` is refused even for `en-IN`), and a leading ASCII zero (`"0,123"`).

**`hasNext()` / `hasNextInt()`**: `saveState()` (`savedScannerPosition = position`), the same token step, then `revertState()` (`position = savedScannerPosition`, `skipped = false`). So **`hasNext...` never moves you**, not even past the delimiters. `hasNextInt` also tries `parseInt` and keeps the answer in `typeCache`, so a following `nextInt()` does not scan or parse again.

**`nextLine()`**: `findWithinHorizon(linePattern, 0)` with

```text
.*(\r\n|[\n\r\u2028\u2029\u0085])|.+$
```

"any characters that are not line ends, then one line end" or "one or more characters up to the very end". `.` does not match the five line-end characters, so the match is exactly the rest of the current line. If it hit the end of the arrived text before the source closed, it reads more and tries again. Group 1 (the line end) is cut off before returning. If nothing matches (`position` is at the end), it throws `NoSuchElementException("No line found")`. `\r\n` is tried before `\r`, so a Windows line end counts once.

**Dry run 1: `"5\nhello\n"` with `nextInt(); nextLine(); nextLine()`.**

| Call | position before | What happens | Returns | position after |
|---|---|---|---|---|
| `nextInt()` | 0 | no delimiter at 0; next delimiter `\n` at 1; token `"5"` matches the integer regex | `5` | 1 (before the `\n`) |
| `nextLine()` | 1 | `.*` matches nothing, then `\n` | `""` | 2 |
| `nextLine()` | 2 | `hello` then `\n` | `"hello"` | 8 |

**Dry run 2: `"12 34"` from a `Reader` that gives one char per `read`.**

| Step | Arrived | What the token step sees | Action |
|---|---|---|---|
| 1 | `1` | no delimiter after `1` | `needInput`, read |
| 2 | `12` | still none | read |
| 3 | `12 ` | delimiter at 2, `requireEnd` false | token `12` |
| 4 | `12 3` | (second `nextInt`) skip `" "`: the run ends before the last char, so no `hitEnd` | then no delimiter after `3`: read |
| 5 | `12 34` | none | read |
| 6 | end (`-1`) | source closed | the rest `34` is the token |

**Time and space** (from the code):

| Operation | Time | Space |
|---|---|---|
| `next()` / `nextInt()` | about O(d + t) for d delimiter chars and a t-char token, when the text is already in the buffer; each `readInput` that arrives in the middle of a token **re-scans from `position`**, so a t-char token that arrives in pieces of c chars costs O(t²/c) | the buffer must hold the whole token: O(t); it only grows |
| `nextLine()` | O(line length), same re-scan rule | the buffer holds the whole line: a 50-million-char line means a buffer of 64 Mi chars (128 MiB) |
| `hasNext...` then `next...` | one scan (the result is cached) | - |
| reading n ints from a big input | O(total chars), but each token pays for two regex runs (delimiter, integer) and a `String` | O(1) beyond the buffer |

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Token** | The text between two delimiters (or between a delimiter and the start or end of the input). `next()` returns it |
| **Delimiter** | What separates tokens; a **regex**, by default `\p{javaWhitespace}+` (one or more whitespace chars). `useDelimiter(",\\s*")` changes it |
| **Java whitespace** | `Character.isWhitespace`: space, tab, `\n`, `\r`, form feed, vertical tab, U+001C to U+001F, and the Unicode space, line and paragraph separators (like U+3000 and U+2028) **except** the no-break spaces U+00A0, U+2007, U+202F. So `"a\u00a0b"` is **one** token |
| **Line separator** | For `nextLine`: `\r\n`, `\n`, `\r`, U+2028, U+2029 or U+0085 (NEL). U+0085 ends a line but is **not** whitespace, so `"a\u0085b"` is one token and two lines |
| **Buffer** | The `CharBuffer` window holding text that has arrived but is not all used yet |
| **Compact** | Slide the unused chars to the start of the buffer so there is room at the end |
| **`hitEnd()`** | `Matcher` method: "while matching, I looked at the last char of the region". More text could change the match |
| **`requireEnd()`** | `Matcher` method: "more text could turn this match into a non-match" (for example a `$`) |
| **`lookingAt()` / `find()` / `matches()`** | Match at the start of the region / anywhere in it / the whole region |
| **Locale** | Language and country settings. `Scanner` uses `Locale.getDefault(Locale.Category.FORMAT)` for the group separator, decimal point, signs, NaN and infinity strings |
| **Group separator** | The thousands mark: `,` in the US, `.` in Germany, U+202F in France. `nextInt` accepts it only in groups of three |
| **Radix** | Number base; `nextInt(16)` reads hex like `ff` |
| **`InputMismatchException`** | The next token exists but is not of the type you asked for. It extends `NoSuchElementException` |
| **`NoSuchElementException`** | Nothing left: the source is closed and only delimiters (or nothing) remain |
| **Possessive quantifier `++`** | Regex "take as many as you can and never give any back"; it stops the integer regex from backtracking on long digit strings |

## 3. The program: a Scanner rebuilt, next to the JDK's
What it does:
- `Mini` is my copy of the algorithm: a 1,024-char buffer that compacts or doubles, one regex per job (delimiter, `(?s).*`, the integer regex built like `buildIntegerPatternString` for `Locale.US`, the line regex) and the same waiting rules. `Jdk` wraps a real `Scanner` with `useLocale(Locale.US)`.
- `Chunky` is a `Reader` that hands out a random number of chars per `read` and records how many chars it was **asked** for.
- **26 corners** run the same calls on both. `IME` is `InputMismatchException`, `NSE` is `NoSuchElementException`. Then locale corners on the JDK only, and the read sizes.
- **Fuzz:** 3,000 random worlds: 1 to 12 tokens from a mix of ints, grouped and badly grouped numbers, overflow, Unicode digits, words, `3.5`, `a\u00a0b` and `q\u0085r`, separated by spaces, tabs, `\n`, `\r\n`, `\r`, U+2028 and U+3000; one world in five uses a comma delimiter instead (`,[ \t]*` or `[;,]+`); one in ten has a token or a blank run of 900 to 2,600 chars; 1 to 14 random calls; reads of at most 1, 2, 5, 64 or 4,096 chars.
- **10 planted bugs**, each re-running every corner and every world.

```java
import java.io.*;
import java.nio.CharBuffer;
import java.util.*;
import java.util.regex.*;

public class ScanLab {
    interface Sc { String next(); int nextInt(); boolean hasNext(); boolean hasNextInt(); String nextLine(); boolean hasNextLine(); }

    // The JDK's own Scanner, wrapped so both can run the same op list.
    static final class Jdk implements Sc {
        final Scanner s;
        Jdk(Reader r, String delim) { s = new Scanner(r).useLocale(Locale.US); if (delim != null) s.useDelimiter(delim); }
        public String next() { return s.next(); }
        public int nextInt() { return s.nextInt(); }
        public boolean hasNext() { return s.hasNext(); }
        public boolean hasNextInt() { return s.hasNextInt(); }
        public String nextLine() { return s.nextLine(); }
        public boolean hasNextLine() { return s.hasNextLine(); }
    }

    // My copy of the JDK 21 algorithm: one char buffer, one regex per job, wait for more input whenever the answer could still change.
    static final class Mini implements Sc {
        static final Pattern WS = Pattern.compile("\\p{javaWhitespace}+");
        static final Pattern ANY = Pattern.compile("(?s).*");
        static final Pattern LINE = Pattern.compile(".*(\r\n|[\n\r\u2028\u2029\u0085])|.+$");
        static final Pattern LINE_BAD = Pattern.compile(".*([\n\r\u2028\u2029\u0085])|.+$");
        static Pattern intPattern(boolean grouping) {
            String digit = "((?i)[0123456789\\p{javaDigit}])";
            String non0 = "[\\p{javaDigit}&&[^0]]";
            String grouped = "(" + non0 + digit + "?" + digit + "?(\\x{2c}" + digit + digit + digit + ")+)";
            String numeral = "((" + digit + "++)|" + (grouping ? grouped : "(?!)") + ")";
            String javaStyle = "([-+]?(" + numeral + "))";
            return Pattern.compile("(" + javaStyle + ")|(" + numeral + ")|(\\Q-\\E" + numeral + ")");
        }
        static final Pattern INT = intPattern(true), INT_NO_GROUP = intPattern(false);

        final Reader src; final String bug;
        char[] buf = new char[1024];
        int pos, lim, saved = -1;
        boolean closed, needInput, skipped;
        Pattern delim = WS;
        Matcher lastTok;

        Mini(Reader src, String delim, String bug) { this.src = src; this.bug = bug; if (delim != null) this.delim = Pattern.compile(delim); }
        boolean is(String b) { return bug.equals(b); }

        Matcher mat(Pattern p, int from, int to) {
            Matcher m = p.matcher(CharBuffer.wrap(buf, 0, lim));
            m.useTransparentBounds(true); m.useAnchoringBounds(false); m.region(from, to);
            return m;
        }
        void readInput() {
            if (lim == buf.length && !makeSpace()) { closed = true; needInput = false; return; }
            int n;
            try { n = src.read(buf, lim, buf.length - lim); } catch (IOException e) { n = -1; }
            if (n == -1) { closed = true; needInput = false; }
            if (n > 0) { lim += n; needInput = false; }
        }
        boolean makeSpace() {
            int off = saved == -1 ? pos : saved;
            if (is("COMPACT_IGNORES_SAVED")) off = pos;
            if (off > 0) {                                   // slide the unread part to the front
                System.arraycopy(buf, off, buf, 0, lim - off);
                lim -= off; pos -= off;
                if (saved != -1) saved = Math.max(0, saved - off);
                return true;
            }
            if (is("NO_GROW")) return false;                 // bug: a full buffer is treated as the end
            buf = Arrays.copyOf(buf, buf.length * 2);        // nothing to drop: double it
            return true;
        }
        // getCompleteTokenInBuffer: skip delimiters once, then a token is complete only when a delimiter follows it or the input ended.
        String token(Pattern p) {
            Matcher m = mat(delim, pos, lim);
            if (!skipped && m.lookingAt()) {
                if (m.hitEnd() && !closed && !is("DELIM_HITEND_IGNORED")) { needInput = true; return null; }
                skipped = true; pos = m.end();
            }
            if (pos == lim) { if (closed) return null; needInput = true; return null; }
            m = mat(delim, pos, lim);
            boolean found = m.find();
            if (found && m.end() == pos) found = m.find();
            int end;
            if (found) {
                if (m.requireEnd() && !closed) { needInput = true; return null; }
                end = m.start();
            } else if (closed || is("TOKEN_AT_BUFFER_END")) {
                end = lim;
            } else { needInput = true; return null; }
            Matcher t = mat(p, pos, end);
            if (t.matches()) { lastTok = t; pos = t.end(); return t.group(); }
            if (is("BAD_TOKEN_CONSUMED")) pos = end;
            return null;                                     // complete token, wrong shape
        }
        String nextP(Pattern p) {
            while (true) {
                String t = token(p);
                if (t != null) { skipped = false; return t; }
                if (needInput) readInput();
                else { skipped = false; if (closed && pos == lim) throw new NoSuchElementException(); throw new InputMismatchException(); }
            }
        }
        boolean revert(boolean b) { if (!is("HAS_NEXT_CONSUMES")) pos = saved; saved = -1; skipped = false; return b; }
        boolean hasTokenInBuffer() {
            Matcher m = mat(delim, pos, lim);
            if (m.lookingAt()) { if (m.hitEnd() && !closed) { needInput = true; return false; } pos = m.end(); }
            return pos != lim;
        }
        Pattern ip() { return is("NO_GROUPING") ? INT_NO_GROUP : INT; }
        int parse(Matcher t) {
            String s = t.group();
            if (t.group(5) == null) s = s.replace(",", "");  // processIntegerToken: drop group separators
            return is("OVERFLOW_WRAPS") ? (int) Long.parseLong(s) : Integer.parseInt(s);
        }
        public String next() { return nextP(ANY); }
        public int nextInt() {
            nextP(ip());
            try { return parse(lastTok); }
            catch (NumberFormatException e) { if (!is("BAD_TOKEN_CONSUMED")) pos = lastTok.start(); throw new InputMismatchException(); }
        }
        public boolean hasNext() {
            saved = pos;
            while (!closed) { if (hasTokenInBuffer()) return revert(true); readInput(); }
            return revert(hasTokenInBuffer());
        }
        public boolean hasNextInt() {
            saved = pos;
            boolean r;
            while (true) {
                if (token(ip()) != null) { r = true; break; }
                if (needInput) readInput(); else { r = false; break; }
            }
            revert(r);
            if (!r) return false;
            try { parse(lastTok); return true; } catch (NumberFormatException e) { return false; }
        }
        Matcher findLine() {                                 // findWithinHorizon(linePattern, 0)
            while (true) {
                Matcher m = mat(is("CRLF_AS_TWO") ? LINE_BAD : LINE, pos, lim);
                if (m.find()) { if (m.hitEnd() && !closed) needInput = true; else { pos = m.end(); return m; } }
                else if (!closed) needInput = true;
                if (needInput) readInput(); else return null;
            }
        }
        public String nextLine() {
            Matcher m = findLine();
            if (m == null) throw new NoSuchElementException("No line found");
            String s = m.group(), sep = m.group(1);
            if (sep != null && !is("NEXTLINE_NO_STRIP")) s = s.substring(0, s.length() - sep.length());
            return s;
        }
        public boolean hasNextLine() { saved = pos; return revert(findLine() != null); }
    }

    // A Reader that hands out random-sized pieces and records how many chars the Scanner asked for each time.
    static final class Chunky extends Reader {
        final String s; final Random r; final int max; int i; final List<Integer> asks = new ArrayList<>();
        Chunky(String s, long seed, int max) { this.s = s; this.r = new Random(seed); this.max = max; }
        public int read(char[] b, int off, int len) {
            asks.add(len);
            if (len == 0) return 0;
            if (i >= s.length()) return -1;
            int n = Math.min(len, Math.min(s.length() - i, 1 + r.nextInt(max)));
            s.getChars(i, i + n, b, off); i += n; return n;
        }
        public void close() {}
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\\') b.append("\\\\");
            else if (c >= 32 && c < 127) b.append(c);
            else b.append(String.format("\\u%04x", (int) c));
        }
        return b.toString();
    }
    static String show(String r) {                           // short form for tables
        if (r.startsWith("s:")) { String v = r.substring(2); return v.length() > 30 ? "<" + v.length() + " chars>" : "\"" + esc(v) + "\""; }
        if (r.startsWith("x:")) return r.substring(2);
        return r.substring(2);
    }
    static List<String> run(Sc sc, String[] ops) {
        List<String> out = new ArrayList<>();
        for (String op : ops) {
            try {
                switch (op) {
                    case "next" -> out.add("s:" + sc.next());
                    case "nextInt" -> out.add("i:" + sc.nextInt());
                    case "hasNext" -> out.add("b:" + sc.hasNext());
                    case "hasNextInt" -> out.add("b:" + sc.hasNextInt());
                    case "nextLine" -> out.add("s:" + sc.nextLine());
                    case "hasNextLine" -> out.add("b:" + sc.hasNextLine());
                    default -> throw new IllegalStateException(op);
                }
            } catch (InputMismatchException e) { out.add("x:IME");
            } catch (NoSuchElementException e) { out.add("x:NSE");
            } catch (RuntimeException e) { out.add("x:" + e.getClass().getSimpleName()); }
        }
        return out;
    }

    record Corner(String name, String input, String delim, int chunk, String ops) {}
    static final String LONG = "a".repeat(3000);
    static final Corner[] CORNERS = {
        new Corner("nextInt then nextLine", "5\nhello\n", null, 4096, "nextInt nextLine nextLine"),
        new Corner("nextInt then next", "5\nhello\n", null, 4096, "nextInt next"),
        new Corner("bad token stays put", "abc 7", null, 4096, "nextInt nextInt next nextInt"),
        new Corner("grouping rules", "1,234 12,34 0,123 1,234,567 -1,000", null, 4096, "nextInt hasNextInt next hasNextInt next nextInt nextInt"),
        new Corner("signs and zeros", "+5 -0 007 2147483647 -2147483648", null, 4096, "nextInt nextInt nextInt nextInt nextInt"),
        new Corner("overflow", "2147483648 x", null, 4096, "hasNextInt nextInt next"),
        new Corner("Unicode digits", "\u0661\u0662\u0663 \uff19\uff19", null, 4096, "nextInt nextInt"),
        new Corner("decimal is not int", "3.5", null, 4096, "hasNextInt next"),
        new Corner("five line endings", "a\r\nb\rc\u2028d\u0085e", null, 4096, "nextLine nextLine nextLine nextLine nextLine hasNextLine"),
        new Corner("last line, no newline", "last", null, 4096, "nextLine hasNextLine nextLine"),
        new Corner("empty input", "", null, 4096, "hasNext hasNextLine next nextLine"),
        new Corner("NBSP is not whitespace", "a\u00a0b c", null, 4096, "next next"),
        new Corner("U+0085: one token...", "a\u0085b", null, 4096, "next"),
        new Corner("...but two lines", "a\u0085b", null, 4096, "nextLine nextLine"),
        new Corner("only blanks", "  \n  ", null, 4096, "hasNext nextLine nextLine hasNextLine"),
        new Corner("one line then end", "x\n", null, 4096, "nextLine hasNextLine"),
        new Corner("empty lines", "\n\n", null, 4096, "nextLine nextLine hasNextLine"),
        new Corner("comma delimiter", "a, b,,c", ",[ \t]*", 4096, "next next next next"),
        new Corner("failed nextInt eats the newline", "1\nabc\n", null, 4096, "nextInt nextInt nextLine"),
        new Corner("hasNextInt does not", "1\nabc\n", null, 4096, "nextInt hasNextInt nextLine"),
        new Corner("3,000-char token, 7-char reads", LONG + " b", null, 7, "next next"),
        new Corner("token split over 1-char reads", "12 34", null, 1, "nextInt nextInt"),
        new Corner("blanks split over 1-char reads", "x  \n  7", null, 1, "next nextInt"),
        new Corner("hasNext keeps 1,020 blanks", " ".repeat(1020) + "abcdefghij\n", null, 4096, "hasNextInt nextLine"),
        new Corner("\\r then \\n in the next read", "a\r\nb", null, 1, "nextLine nextLine"),
        new Corner("only blanks, then hasNext", "   ", null, 4096, "hasNext nextLine"),
    };
    static final String[] BUGS = {"NEXTLINE_NO_STRIP", "CRLF_AS_TWO", "TOKEN_AT_BUFFER_END", "BAD_TOKEN_CONSUMED", "NO_GROUPING",
            "HAS_NEXT_CONSUMES", "NO_GROW", "DELIM_HITEND_IGNORED", "COMPACT_IGNORES_SAVED", "OVERFLOW_WRAPS"};

    static List<String> corner(Corner c, String bug) {
        String[] ops = c.ops().split(" ");
        Reader r = new Chunky(c.input(), 7, c.chunk());
        return run(bug == null ? new Jdk(r, c.delim()) : new Mini(r, c.delim(), bug), ops);
    }

    // ---- fuzz worlds ----
    static final String[] TOK = {"0", "7", "42", "-5", "+3", "1,234", "12,34", "0,123", "2147483647", "2147483648", "-2147483648",
            "\u0661\u0662\u0663", "\uff19\uff19", "abc", "x1", "3.5", "1,234,567", "-1,000", "-0", "007", "a\u00a0b", "q\u0085r"};
    static final String[] WSP = {" ", "  ", "\t", "\n", "\r\n", "\r", "\u2028", "\u3000", " \n "};
    static final String[] CSEP = {",", ", ", ";", ",,", "\n", " ", ",\t"};
    static final String[] DELIMS = {",[ \t]*", "[;,]+"};
    static final String[] OPS = {"next", "next", "next", "next", "next", "nextInt", "nextInt", "nextInt", "nextInt", "hasNext", "hasNext",
            "hasNextInt", "hasNextInt", "hasNextInt", "nextLine", "nextLine", "nextLine", "nextLine", "hasNextLine", "hasNextLine"};
    static final int[] CHUNKS = {1, 2, 5, 64, 4096};
    record World(String input, String delim, int chunk, long rseed, String[] ops) {}
    static World world(Random r) {
        String delim = r.nextInt(5) == 0 ? DELIMS[r.nextInt(2)] : null;
        String[] seps = delim == null ? WSP : CSEP;
        StringBuilder b = new StringBuilder();
        if (r.nextInt(3) == 0) b.append(seps[r.nextInt(seps.length)]);
        int k = 1 + r.nextInt(12);
        boolean longW = r.nextInt(10) == 0;
        int longAt = longW ? r.nextInt(k) : -1;
        for (int i = 0; i < k; i++) {
            if (i == longAt) {
                int n = 900 + r.nextInt(1700);
                switch (r.nextInt(3)) {
                    case 0 -> b.append("a".repeat(n));
                    case 1 -> b.append("1").append("0".repeat(n));
                    default -> b.append(" ".repeat(n)).append(TOK[r.nextInt(TOK.length)]);
                }
            } else b.append(TOK[r.nextInt(TOK.length)]);
            if (i < k - 1 || r.nextInt(2) == 0) b.append(seps[r.nextInt(seps.length)]);
        }
        String[] ops = new String[1 + r.nextInt(14)];
        for (int i = 0; i < ops.length; i++) ops[i] = OPS[r.nextInt(OPS.length)];
        return new World(b.toString(), delim, CHUNKS[r.nextInt(CHUNKS.length)], r.nextLong(), ops);
    }
    static List<String> runWorld(World w, String bug) {
        Reader rd = new Chunky(w.input(), w.rseed(), w.chunk());
        return run(bug == null ? new Jdk(rd, w.delim()) : new Mini(rd, w.delim(), bug), w.ops());
    }

    public static void main(String[] args) throws IOException {
        System.out.println("== 1. corners: the JDK Scanner and my MiniScanner, same input, same calls (Locale.US) ==");
        int same = 0;
        for (Corner c : CORNERS) {
            List<String> j = corner(c, null), m = corner(c, "NONE");
            boolean ok = j.equals(m); if (ok) same++;
            StringBuilder sb = new StringBuilder();
            for (String x : j) sb.append(sb.length() == 0 ? "" : " | ").append(show(x));
            System.out.printf("%-34s %-62s %s%n", c.name(), sb, ok ? "same" : "MINE DIFFERS " + m);
        }
        System.out.println(same + "/" + CORNERS.length + " corners: mine = JDK");

        System.out.println();
        System.out.println("== 2. locale corners (JDK only; my copy knows only Locale.US) ==");
        Object[][] loc = {
            {Locale.GERMANY, "1.234 3,5"}, {Locale.forLanguageTag("en-IN"), "12,34,567 1,234,567"},
            {Locale.FRANCE, "1\u202f234 1\u00a0234"}, {Locale.US, "1.234 3,5"}};
        for (Object[] l : loc) {
            Scanner s = new Scanner((String) l[1]).useLocale((Locale) l[0]);
            List<String> got = new ArrayList<>();
            while (s.hasNext()) {
                if (s.hasNextInt()) got.add("int " + s.nextInt());
                else if (s.hasNextDouble()) got.add("double " + s.nextDouble());
                else got.add("text \"" + esc(s.next()) + "\"");
            }
            System.out.printf("%-6s %-24s -> %s%n", l[0], "\"" + esc((String) l[1]) + "\"", got);
        }
        Scanner hx = new Scanner("ff 1A 10");
        System.out.println("radix 16: nextInt(16) x3 on \"ff 1A 10\" -> " + hx.nextInt(16) + ", " + hx.nextInt(16) + ", " + hx.nextInt(16));

        System.out.println();
        System.out.println("== 3. how much the Scanner asks its Reader for ==");
        String big = "a".repeat(5000);
        Chunky cj = new Chunky(big, 1, 1 << 20), cm = new Chunky(big, 1, 1 << 20);
        new Jdk(cj, null).next(); new Mini(cm, null, "NONE").next();
        System.out.println("one 5,000-char token   JDK asks " + cj.asks + "   mine asks " + cm.asks);
        StringBuilder nums = new StringBuilder();
        for (int i = 1; i <= 2000; i++) nums.append(i).append(i % 10 == 0 ? "\n" : " ");
        Chunky dj = new Chunky(nums.toString(), 1, 1 << 20), dm = new Chunky(nums.toString(), 1, 1 << 20);
        Sc sj = new Jdk(dj, null), sm = new Mini(dm, null, "NONE");
        long sumJ = 0, sumM = 0;
        while (sj.hasNextInt()) sumJ += sj.nextInt();
        while (sm.hasNextInt()) sumM += sm.nextInt();
        System.out.printf("2,000 ints (%,d chars)  JDK: %d reads, largest ask %d, sum %,d   mine: %d reads, largest ask %d, sum %,d%n",
                nums.length(), dj.asks.size(), Collections.max(dj.asks), sumJ, dm.asks.size(), Collections.max(dm.asks), sumM);
        System.out.println("asks equal: " + dj.asks.equals(dm.asks) + " and " + cj.asks.equals(cm.asks));

        System.out.println();
        System.out.println("== 4. fuzz: random input x random calls x random read sizes ==");
        PrintWriter dump = args.length > 0 ? new PrintWriter(new OutputStreamWriter(new FileOutputStream(args[0]), "UTF-8")) : null;
        Random r = new Random(11500);
        int cases = 3000, diff = 0, opsN = 0, longN = 0, delimN = 0;
        Map<String, Integer> kinds = new TreeMap<>();
        World[] worlds = new World[cases];
        List<List<String>> jdkOut = new ArrayList<>();
        for (int i = 0; i < cases; i++) {
            World w = world(r); worlds[i] = w;
            List<String> j = runWorld(w, null), m = runWorld(w, "NONE");
            jdkOut.add(j);
            if (!j.equals(m)) { diff++; if (diff <= 3) System.out.println("DIFF " + esc(w.input()) + " " + Arrays.toString(w.ops()) + " " + j + " " + m); }
            opsN += w.ops().length;
            if (w.input().length() > 900) longN++;
            if (w.delim() != null) delimN++;
            for (String x : j) {
                String k = x.startsWith("x:") ? x : x.startsWith("b:") ? x : x.equals("s:") ? "empty string" : x.startsWith("i:") ? "int" : "string";
                kinds.merge(k, 1, Integer::sum);
            }
            if (dump != null) {
                StringBuilder sb = new StringBuilder();
                sb.append(i).append('\t').append(w.delim() == null ? "WS" : esc(w.delim())).append('\t').append(esc(w.input())).append('\t').append(String.join(" ", w.ops()));
                for (String x : j) sb.append('\t').append(esc(x));
                dump.println(sb);
            }
        }
        if (dump != null) dump.close();
        System.out.printf("%,d worlds (%,d longer than 900 chars, %,d with a custom delimiter), %,d calls: mine differs from JDK in %,d%n", cases, longN, delimN, opsN, diff);
        System.out.println("JDK answers by kind: " + kinds);

        System.out.println();
        System.out.println("== 5. planted bugs ==");
        System.out.printf("%-22s | %-15s | %s%n", "bug", "corners failing", "fuzz worlds differing (of 3,000)");
        int caught = 0;
        for (String bug : BUGS) {
            int cf = 0;
            for (Corner c : CORNERS) if (!corner(c, null).equals(corner(c, bug))) cf++;
            int fd = 0;
            for (int i = 0; i < cases; i++) if (!jdkOut.get(i).equals(runWorld(worlds[i], bug))) fd++;
            if (cf + fd > 0) caught++;
            System.out.printf("%-22s | %15d | %,6d%s%n", bug, cf, fd, cf + fd > 0 ? "" : "   NOT CAUGHT");
        }
        System.out.println(caught + "/" + BUGS.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. corners: the JDK Scanner and my MiniScanner, same input, same calls (Locale.US) ==
nextInt then nextLine              5 | "" | "hello"                                               same
nextInt then next                  5 | "hello"                                                    same
bad token stays put                IME | IME | "abc" | 7                                          same
grouping rules                     1234 | false | "12,34" | false | "0,123" | 1234567 | -1000     same
signs and zeros                    5 | 0 | 7 | 2147483647 | -2147483648                           same
overflow                           false | IME | "2147483648"                                     same
Unicode digits                     123 | 99                                                       same
decimal is not int                 false | "3.5"                                                  same
five line endings                  "a" | "b" | "c" | "d" | "e" | false                            same
last line, no newline              "last" | false | NSE                                           same
empty input                        false | false | NSE | NSE                                      same
NBSP is not whitespace             "a\u00a0b" | "c"                                               same
U+0085: one token...               "a\u0085b"                                                     same
...but two lines                   "a" | "b"                                                      same
only blanks                        false | "  " | "  " | false                                    same
one line then end                  "x" | false                                                    same
empty lines                        "" | "" | false                                                same
comma delimiter                    "a" | "b" | "" | "c"                                           same
failed nextInt eats the newline    1 | IME | "abc"                                                same
hasNextInt does not                1 | false | ""                                                 same
3,000-char token, 7-char reads     <3000 chars> | "b"                                             same
token split over 1-char reads      12 | 34                                                        same
blanks split over 1-char reads     "x" | 7                                                        same
hasNext keeps 1,020 blanks         false | <1030 chars>                                           same
\r then \n in the next read        "a" | "b"                                                      same
only blanks, then hasNext          false | "   "                                                  same
26/26 corners: mine = JDK

== 2. locale corners (JDK only; my copy knows only Locale.US) ==
de_DE  "1.234 3,5"              -> [int 1234, double 3.5]
en_IN  "12,34,567 1,234,567"    -> [text "12,34,567", int 1234567]
fr_FR  "1\u202f234 1\u00a0234"  -> [int 1234, text "1\u00a0234"]
en_US  "1.234 3,5"              -> [double 1.234, text "3,5"]
radix 16: nextInt(16) x3 on "ff 1A 10" -> 255, 26, 16

== 3. how much the Scanner asks its Reader for ==
one 5,000-char token   JDK asks [1024, 1024, 2048, 4096, 3192]   mine asks [1024, 1024, 2048, 4096, 3192]
2,000 ints (8,893 chars)  JDK: 10 reads, largest ask 1024, sum 2,001,000   mine: 10 reads, largest ask 1024, sum 2,001,000
asks equal: true and true

== 4. fuzz: random input x random calls x random read sizes ==
3,000 worlds (308 longer than 900 chars, 616 with a custom delimiter), 22,984 calls: mine differs from JDK in 0
JDK answers by kind: {b:false=3100, b:true=4939, empty string=687, int=1747, string=7108, x:IME=1725, x:NSE=3678}

== 5. planted bugs ==
bug                    | corners failing | fuzz worlds differing (of 3,000)
NEXTLINE_NO_STRIP      |              10 |  1,785
CRLF_AS_TWO            |               2 |    120
TOKEN_AT_BUFFER_END    |               2 |  1,315
BAD_TOKEN_CONSUMED     |               3 |    937
NO_GROUPING            |               1 |    403
HAS_NEXT_CONSUMES      |               5 |  1,573
NO_GROW                |               2 |    162
DELIM_HITEND_IGNORED   |               1 |    335
COMPACT_IGNORES_SAVED  |               1 |      2
OVERFLOW_WRAPS         |               1 |    191
10/10 planted bugs caught
```

How to read it:
- **`nextInt then nextLine`: `5 | "" | "hello"`.** Dry run 1. The `\n` after `5` is still there.
- **`bad token stays put`: `IME | IME | "abc" | 7`.** Two `nextInt()` calls in a row fail on the same `abc`; only `next()` moves past it.
- **`failed nextInt eats the newline` vs `hasNextInt does not`:** on `"1\nabc\n"`, a failed `nextInt()` has already skipped the `\n` (delimiters are skipped before the shape test), so the following `nextLine()` is `"abc"`. A `hasNextInt()` puts everything back, so the following `nextLine()` is `""`.
- **`grouping rules`:** `1,234` and `1,234,567` and `-1,000` are ints; `12,34` and `0,123` are complete tokens that `next()` returns as text.
- **`overflow`: `false | IME | "2147483648"`.** The shape is right, `parseInt` fails, the token is not consumed.
- **`five line endings`:** `\r\n`, `\r`, U+2028 and U+0085 each end one line. **`U+0085`** is the odd one: one token, two lines.
- **`only blanks`:** `hasNext()` is false on `"  \n  "`, but there are two lines, both `"  "`. "No tokens" does not mean "no lines".
- **`comma delimiter`:** `",[ \t]*"` gives an **empty token** between `,,`: the delimiter matches one comma at a time. `"[;,]+"` would not.
- **`\r then \n in the next read`:** the `\r` arrived alone; the line regex tries `\r\n` first, hits the end, and waits, so `"a\r\nb"` is still two lines, not three.
- **Read sizes:** a 5,000-char token is read with asks of `1024, 1024, 2048, 4096, 3192`: each time the buffer is full and nothing can be dropped, it doubles (to 2,048, 4,096, 8,192) and asks for the free half. 2,000 small ints (8,893 chars) take 10 reads of at most 1,024: compaction is enough.
- **Fuzz:** 0 differences in 3,000 worlds. 687 answers were the empty string (mostly `nextLine` right after a token), 1,725 were `InputMismatchException`.
- **Planted bugs**, what each one does:
  - `NEXTLINE_NO_STRIP`: returns the line with its line end (1,785 worlds).
  - `CRLF_AS_TWO`: the line regex without the `\r\n` alternative, so `\r\n` is two line ends (120).
  - `TOKEN_AT_BUFFER_END`: takes whatever has arrived as a complete token instead of waiting for a delimiter (1,315: every world read in small pieces).
  - `BAD_TOKEN_CONSUMED`: a failed `nextInt` moves past the bad token (937).
  - `NO_GROUPING`: the integer regex without the grouped branch (403).
  - `HAS_NEXT_CONSUMES`: forgets `revertState` (1,573).
  - `NO_GROW`: a full buffer with nothing to drop is treated as the end of the input (162: the long worlds).
  - `DELIM_HITEND_IGNORED`: does not wait when the delimiter run touches the end of the arrived text, so a split blank run produces an empty token (335).
  - `COMPACT_IGNORES_SAVED`: compacts from `position` during `hasNext...`, dropping chars it must go back to (2, and the `hasNext keeps 1,020 blanks` corner).
  - `OVERFLOW_WRAPS`: parses with `Long.parseLong` and casts, so `2147483648` becomes `-2147483648` (191).

**The independent check** (`java ScanLab dump.txt && python3 xcheck.py dump.txt`):

```python
# Independent check of ScanLab's fuzz dump: Scanner's rules rewritten in Python on the whole string (no buffer, no chunks).
import re, sys, unicodedata
def unesc(s): return re.sub(r'\\u([0-9a-f]{4})|\\\\', lambda m: chr(int(m.group(1), 16)) if m.group(1) else '\\', s)
def java_ws(c):                       # Character.isWhitespace
    if c in '\t\n\x0b\x0c\r\x1c\x1d\x1e\x1f': return True
    return unicodedata.category(c) in ('Zs', 'Zl', 'Zp') and c not in '\u00a0\u2007\u202f'
SEPS = '\n\r\u2028\u2029\u0085'
def is_digit(c): return unicodedata.category(c) == 'Nd'
def int_value(t):                     # Scanner's integer shape for Locale.US, then Integer.parseInt's range
    body = t[1:] if t[:1] in '+-' else t
    if not body or not all(is_digit(c) or c == ',' for c in body): return None
    if ',' in body:
        parts = body.split(',')
        if not (1 <= len(parts[0]) <= 3) or parts[0][0] == '0' or any(len(p) != 3 for p in parts[1:]): return None
    v = int(body.replace(',', ''))   # Python's int() also reads any Unicode decimal digit
    if t[0] == '-': v = -v
    return v if -2**31 <= v < 2**31 else 'overflow'
class Model:
    def __init__(s, text, delim): s.t, s.p = text, 0; s.d = None if delim == 'WS' else re.compile(delim)
    def skip(s, i):                   # end of the delimiter run that starts at i (or i)
        if s.d is None:
            while i < len(s.t) and java_ws(s.t[i]): i += 1
            return i
        m = s.d.match(s.t, i); return m.end() if m else i
    def tok_end(s, i):                # where the next delimiter starts
        if s.d is None:
            while i < len(s.t) and not java_ws(s.t[i]): i += 1
            return i
        m = s.d.search(s.t, i); return m.start() if m else len(s.t)
    def token(s):
        a = s.skip(s.p)
        return a, (None if a == len(s.t) else s.tok_end(a))
    def line(s):
        if s.p == len(s.t): return None
        i = s.p
        while i < len(s.t) and s.t[i] not in SEPS: i += 1
        if i == len(s.t): return s.t[s.p:], len(s.t)
        return s.t[s.p:i], i + (2 if s.t[i] == '\r' and s.t[i+1:i+2] == '\n' else 1)
    def op(s, o):
        if o in ('next', 'nextInt', 'hasNext', 'hasNextInt'):
            a, e = s.token()
            if o == 'hasNext': return 'b:' + ('true' if e is not None else 'false')
            v = None if e is None else int_value(s.t[a:e])
            if o == 'hasNextInt': return 'b:' + ('true' if isinstance(v, int) else 'false')
            s.p = a                   # delimiters are used up even when the call fails
            if e is None: return 'x:NSE'
            if o == 'next': s.p = e; return 's:' + s.t[a:e]
            if not isinstance(v, int): return 'x:IME'   # bad token: stays for the next call
            s.p = e; return 'i:' + str(v)
        r = s.line()
        if o == 'hasNextLine': return 'b:' + ('true' if r else 'false')
        if r is None: return 'x:NSE'
        s.p = r[1]; return 's:' + r[0]
n = bad = calls = 0; ex = []
for raw in open(sys.argv[1], encoding='utf-8'):
    f = raw.rstrip('\n').split('\t')
    text, ops, want = unesc(f[2]), f[3].split(' '), [unesc(x) for x in f[4:]]
    m = Model(text, unesc(f[1]) if f[1] != 'WS' else 'WS')
    got = [m.op(o) for o in ops]
    n += 1; calls += len(ops)
    if got != want:
        bad += 1
        if len(ex) < 3: ex.append((f[0], f[2][:80], ops, want, got))
print(f"{n:,} worlds, {calls:,} calls: Python differs from the JDK in {bad:,}")
for e in ex: print("  example:", e)
```

```text
3,000 worlds, 22,984 calls: Python differs from the JDK in 0
```

## 4. Timed: reading a million ints
`ScanTimed` builds 1,000,000 random ints between -1,000,000,000 and 1,000,000,000 (10 per line, about 10 MB of ASCII) in memory and reads them back four ways from a `ByteArrayInputStream`, like reading `System.in`. Each way runs 4 times; the first run is a warm-up and the best of the other 3 is printed; each checks the sum. Not JMH (Day 34 explains why that matters).

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class ScanTimed {
    static final int N = 1_000_000;
    interface Way { long sum(InputStream in) throws IOException; }

    static long scanner(InputStream in) {
        Scanner s = new Scanner(in); long t = 0;
        for (int i = 0; i < N; i++) t += s.nextInt();
        return t;
    }
    static long splitParse(InputStream in) throws IOException {
        BufferedReader br = new BufferedReader(new InputStreamReader(in)); long t = 0; String line;
        while ((line = br.readLine()) != null) for (String p : line.split(" ")) t += Integer.parseInt(p);
        return t;
    }
    static long streamTokenizer(InputStream in) throws IOException {
        StreamTokenizer st = new StreamTokenizer(new BufferedReader(new InputStreamReader(in))); long t = 0;
        while (st.nextToken() != StreamTokenizer.TT_EOF) t += (int) st.nval;
        return t;
    }
    static long byteReader(InputStream in) throws IOException {   // read raw bytes, build each number by hand
        byte[] b = new byte[1 << 16]; int len = 0, p = 0; long t = 0;
        int v = 0; boolean neg = false, in_num = false;
        while (true) {
            if (p == len) { len = in.read(b, 0, b.length); p = 0; if (len <= 0) break; }
            byte c = b[p++];
            if (c == '-') { neg = true; }
            else if (c >= '0' && c <= '9') { v = v * 10 + (c - '0'); in_num = true; }
            else if (in_num) { t += neg ? -v : v; v = 0; neg = false; in_num = false; }
        }
        if (in_num) t += neg ? -v : v;
        return t;
    }
    public static void main(String[] args) throws IOException {
        Random r = new Random(11500); StringBuilder sb = new StringBuilder(); long want = 0;
        for (int i = 1; i <= N; i++) { int x = r.nextInt(2_000_000_001) - 1_000_000_000; want += x; sb.append(x).append(i % 10 == 0 ? '\n' : ' '); }
        byte[] data = sb.toString().getBytes(StandardCharsets.US_ASCII);
        String[] names = {"Scanner.nextInt", "BufferedReader + split + parseInt", "StreamTokenizer", "hand-written byte reader"};
        Way[] ways = {ScanTimed::scanner, ScanTimed::splitParse, ScanTimed::streamTokenizer, ScanTimed::byteReader};
        System.out.printf("input: %,d ints, %,d bytes, sum %,d%n", N, data.length, want);
        for (int w = 0; w < ways.length; w++) {
            long best = Long.MAX_VALUE; boolean ok = true;
            for (int rep = 0; rep < 4; rep++) {
                long t0 = System.nanoTime(); long got = ways[w].sum(new ByteArrayInputStream(data)); long t1 = System.nanoTime();
                if (got != want) ok = false;
                if (rep > 0) best = Math.min(best, t1 - t0);   // rep 0 is warm-up
            }
            System.out.printf("%-34s %8.1f ns per int   sum ok: %s%n", names[w], best / (double) N, ok);
        }
    }
}
```

Real output (JDK 21):

```text
input: 1,000,000 ints, 10,388,977 bytes, sum -295,525,539,988
Scanner.nextInt                       298.0 ns per int   sum ok: true
BufferedReader + split + parseInt      44.5 ns per int   sum ok: true
StreamTokenizer                       159.5 ns per int   sum ok: true
hand-written byte reader               16.3 ns per int   sum ok: true
```

Ranges over 7 runs:

| Way | ns per int |
|---|---|
| `Scanner.nextInt()` | 272–342 |
| `BufferedReader.readLine` + `split(" ")` + `Integer.parseInt` | 44.5–65.6 |
| `StreamTokenizer` (`nval` is a `double`) | 158–161 |
| hand-written byte reader (64 KiB `byte[]`, digits by hand) | 16.3–17.5 |

What it shows:
- **`Scanner` is the slowest by far.** Per int it runs the delimiter regex, the `find` for the next delimiter, the integer regex's `matches`, makes a `String`, then `parseInt`; it also decodes bytes to chars through an `InputStreamReader`. For a million ints that is about 0.27 to 0.34 seconds, which is why competitive programmers avoid it for big inputs.
- **`split` + `parseInt` is several times faster:** `split(" ")` is the fast path from Day 114 (`indexOf`, no regex).
- **`StreamTokenizer`** is in between. It reads numbers as `double`, which is exact only up to 2^53 and loses digits for big `long` values; it also has its own idea of words and comments (from memory: `/` starts a comment by default).
- **The byte reader** never makes a `String` or a `char`; it is the fastest and the least safe (no overflow check, no Unicode digits, no `+`).

## 5. Patterns in production practice
1. **Mixing `nextInt` and `nextLine`:** read whole lines with `nextLine()` and parse them yourself (`Integer.parseInt(line.strip())`), or call one extra `nextLine()` after `nextInt()` to throw away the rest of the line.
2. **Validating user input:** `while (!sc.hasNextInt()) { sc.next(); /* or nextLine() */ print("not a number"); }`; never loop on `nextInt()` inside a `catch` without consuming the bad token.
3. **Locale-proof parsing:** `new Scanner(in).useLocale(Locale.ROOT)` (or `US`) for machine-written files, so a German default locale does not turn `3.5` into a mismatch and `1.234` into 1234.
4. **Big inputs:** `BufferedReader` + `split`/`parseInt`, `DataInputStream`, or a byte reader. `Scanner` is fine for small inputs and for convenience.
5. **CSV-ish input:** `useDelimiter(",|\\R")` (comma or any line break) reads a simple comma file token by token; `\R` is the regex for any line break (from the `Pattern` Javadoc, from memory; not run today). Quoted fields still need a real CSV parser.
6. **Do not close a `Scanner` on `System.in`** unless the program is done with `System.in`: `close()` closes the source (`Closeable.close`), and later reads of `System.in` fail. Make one `Scanner` for `System.in` and share it.
7. **Not thread-safe:** the Javadoc says a `Scanner` is not safe for use by several threads without outside locking (from memory of the Javadoc's wording).
8. **Errors from the source:** `Scanner` **swallows** `IOException`s from its `Reader` (it treats them as the end and keeps them in `ioException()`); check `ioException()` when reading files or sockets.

## 6. Java built-ins used today, explained
| API | What it does |
|---|---|
| `new Scanner(InputStream)` | Wraps it in an `InputStreamReader` with the default charset (UTF-8 since JDK 18, JEP 400; from memory) |
| `new Scanner(String)` / `new Scanner(Readable)` | Wraps a `StringReader` / reads from any `Readable` |
| `next()` | Skip delimiters, return the next complete token |
| `nextInt()` / `nextInt(radix)` | The next token if it is an int in the locale's format; otherwise `InputMismatchException`, token kept |
| `hasNext()`, `hasNextInt()`, `hasNextLine()` | Look without moving; results cached for the matching `next...` |
| `nextLine()` | Rest of the current line, line end removed; `NoSuchElementException("No line found")` at the end |
| `useDelimiter(String / Pattern)` | Change the delimiter regex |
| `useLocale(Locale)` | Change group separator, decimal point, signs; rebuilds the number regexes |
| `findInLine`, `findWithinHorizon`, `skip` | Search with any regex, ignoring delimiters (`nextLine` is `findWithinHorizon` with the line regex) |
| `ioException()` | The last `IOException` the source threw |
| `close()` | Closes the source if it is `Closeable` |
| `Matcher.hitEnd()` / `requireEnd()` | "More input could change this match" / "more input could break it" |
| `Matcher.region`, `useTransparentBounds`, `useAnchoringBounds(false)` | Match only inside `[position, limit)`; let lookarounds see outside; `^`/`$` do not match at the region edges |
| `CharBuffer.compact()` | Move the unread chars to the front |
| `StreamTokenizer` | Old (JDK 1.0) tokenizer: words, numbers as `double`, comments, quotes |

## 7. Common mistakes
1. **`nextInt()` then `nextLine()`**, expecting the next line: you get `""`, the rest of the line the number was on.
2. **Retrying `nextInt()` in a `catch (InputMismatchException e)` without `next()`:** an infinite loop, because the bad token is still there.
3. **Expecting `nextInt()` to read `"12abc"` as 12.** The token is `12abc`, which is not an int.
4. **Forgetting the locale:** on a German machine `nextDouble()` wants `3,5`, and `"1.234"` is the int 1234.
5. **Trusting `hasNext()` to mean `hasNextLine()`.** Blank lines have no tokens.
6. **Closing a `Scanner(System.in)`** in a helper method, then reading `System.in` again.
7. **Making a new `Scanner(System.in)` per call:** the first one may already have read (and buffered) up to 1,024 chars that the next one never sees.
8. **Using `Scanner` for millions of numbers** under a time limit.
9. **Setting `useDelimiter(",")` and expecting it to also split lines:** newlines become part of the tokens (`"3\n4"` is one token); use `",|\\R"` or `"[,\\s]+"`.
10. **Assuming a no-break space (from a web page or Excel) separates tokens:** U+00A0 is not Java whitespace.

## 8. Every-corner checklist
- [ ] Empty input: `hasNext()` and `hasNextLine()` false, `next()` and `nextLine()` throw `NoSuchElementException`.
- [ ] Only blanks: no tokens, but `nextLine()` returns them.
- [ ] Last line without a line end: `nextLine()` returns it; then `hasNextLine()` is false.
- [ ] A line end at the very end: no extra empty line after it (`"x\n"` has one line).
- [ ] `\r\n`, `\r`, `\n`, U+2028, U+2029, U+0085; `\r\n` split across two reads.
- [ ] `nextInt` then `nextLine` gives `""`.
- [ ] A bad token is kept; a failed `nextInt` still skips the delimiters before it; `hasNextInt` skips nothing.
- [ ] Ints: `+5`, `-0`, `007`, `2147483647`, `-2147483648` ok; `2147483648` not; `1,234` ok; `12,34`, `0,123`, `1234,567` not; Unicode digits ok.
- [ ] Locale: group separator and decimal point; `en-IN` lakh grouping refused.
- [ ] Tokens longer than 1,024 chars: the buffer doubles.
- [ ] Input arriving one char at a time: the same answers.
- [ ] A delimiter that can match one char at a time (`,`): empty tokens between two of them.
- [ ] No-break spaces inside tokens.
- [ ] `close()` closes the source.

## 9. Interview questions with answers
1. **Why does `nextLine()` return `""` after `nextInt()`?** `nextInt()` stops right after the digits; the line end is still unread, and `nextLine()` returns everything up to it: nothing.
2. **What is the default delimiter?** The regex `\p{javaWhitespace}+`, one or more `Character.isWhitespace` chars.
3. **Does `hasNextInt()` consume anything?** No. It saves the position, scans, and restores it; the result is cached for the next `nextInt()`.
4. **What happens when `nextInt()` sees `"abc"`?** `InputMismatchException`, and `abc` is still the next token. The delimiters before it are used up.
5. **How does `Scanner` know a token is complete?** A delimiter follows it in the buffer, or the source is closed. Otherwise it reads more, which is why it blocks on a keyboard until Enter.
6. **How big is `Scanner`'s buffer?** 1,024 chars to start; compacted when possible, doubled when a single token or line does not fit.
7. **Why is `Scanner` slow?** Several regex runs, a `String` and a `parseInt` per token, plus decoding; `BufferedReader` + `split` + `parseInt` was several times faster on this box (section 4).
8. **Is `"1,234"` an int to `Scanner`?** Yes in `Locale.US` (grouping in threes), giving 1234; `Integer.parseInt("1,234")` throws.
9. **What is the difference between `InputMismatchException` and `NoSuchElementException` here?** Mismatch: there is a token, wrong type. No such element: no token at all. The first is a subclass of the second, so catch it first.
10. **`Scanner` vs `BufferedReader`?** `BufferedReader` gives lines fast and throws `IOException`; `Scanner` parses typed tokens with regexes and locales, swallows `IOException`, and is slower.

## 10. Scenario-based questions
1. **"The menu program skips the name prompt after asking for the age."** `nextInt()` for the age, then `nextLine()` for the name returns `""`. Read the age with `Integer.parseInt(sc.nextLine().strip())`.
2. **"Our input validator hangs at 100% CPU when a user types `ten`."** The loop catches `InputMismatchException` and calls `nextInt()` again; add `sc.next()` in the `catch`, or use `hasNextInt()`.
3. **"A batch job reading prices gives wrong totals on the new German build server."** The default locale changed: `"1.234"` became 1234 and `"3.5"` a mismatch. Use `useLocale(Locale.ROOT)`.
4. **"A solution times out reading 2 million numbers."** Replace `Scanner` with a `BufferedReader` + `StringTokenizer`/`split` or a byte reader.
5. **"After a helper closed its `Scanner`, the main loop gets `NoSuchElementException` immediately."** The helper closed `System.in`; share one `Scanner`.
6. **"Amounts copied from a web page are read as one token: `1 234`."** The space is U+00A0 or U+202F, not whitespace; for `Locale.FRANCE` U+202F is even the group separator, so `1\u202f234` is the int 1234 while `1\u00a0234` is text.

## 11. Practice tasks and quick revision
**Practice:** [day-115-practice-problems.md](day-115-practice-problems.md) has 12 problems: Java whitespace, splitting text into tokens like `next()`, the integer shape for `nextInt`, a full `nextInt` with overflow, `nextLine` with all line ends, mixing `nextInt` and `nextLine`, `hasNext` that does not move, the buffer's compact-or-double ask sizes, tokens read through small chunks, a custom delimiter with empty tokens, locale group separators, and an input validator that never loops forever.

**Tasks:**
1. Add `nextDouble` to the lab (the decimal regex with exponent, `NaN`, `Infinity`) and fuzz it against the JDK.
2. Add `findInLine` and `skip` to `Mini` and test them on chunked input.
3. Measure `Scanner` on a 1-char-per-read `Reader` with a 100,000-char token and check the O(t²/c) re-scan cost from section 1.
4. Write a fast reader that also handles `+`, `-`, overflow (throw) and `\r\n`, and fuzz it against `Integer.parseInt`.
5. Read the decimal pattern in `buildFloatAndDecimalPattern` and explain why `"1,5"` is a double in Germany but not in the US.

**Quick revision:**
- Buffer 1,024 chars; compact, else double; ask for all free space.
- Token = skip delimiters, then text up to the next delimiter; complete only when a delimiter follows or the input ended.
- `position` stops at the end of the token, before the delimiter: `nextInt` + `nextLine` = `""`.
- Wrong shape: `InputMismatchException`, token kept, earlier delimiters used up.
- `hasNext...`: look, then put the position back; the result is cached.
- `nextLine`: `.*(\r\n|[\n\r\u2028\u2029\u0085])|.+$`, line end removed.
- Ints: sign, Unicode digits, group separator in threes; `Integer.parseInt` decides the range.
- Slow for millions of numbers; don't close it on `System.in`.
