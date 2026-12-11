# Backend Day 116: How `java.io.BufferedReader` and `InputStreamReader` Work Inside (a `char[]` of **8,192** chars refilled from the `Reader` underneath; `readLine` scans for `\n` or `\r`, and after a `\r` it sets one flag, **`skipLF`**, so that a `\n` arriving **later**, even in the next refill or the next call, is swallowed instead of making an empty line; `read(char[], off, len)` with `len` at least the buffer size **skips the buffer** and reads straight into your array, and otherwise keeps reading only **while `ready()` says yes**; `mark(limit)` keeps chars from the mark on in the buffer, **sliding** or **growing** it to `limit`, and the mark dies at the first refill after `limit` chars; and under it, `InputStreamReader` decodes bytes through an **8,192-byte** buffer, keeps an incomplete multi-byte sequence for the next read, replaces bad bytes with **U+FFFD**, and hands out one char of a surrogate pair at a time)

**Goal:**
- Predict what any mix of `readLine`, `read()`, `read(char[])`, `skip`, `ready`, `mark` and `reset` returns, including the traps: `"a\r\nb"` is two lines even when `\r` and `\n` arrive in different refills; `"x\n"` has **one** line, not two; `"a\n\rb"` has three; `mark(0)` **before** the first read is dead at once, `reset` after `mark(2)` and 4 chars still **works** if no refill happened; an `InputStream` that returns 0 bytes makes `InputStreamReader` throw.
- Know what each call asks the layer below for (every call was logged and compared with the JDK).
- Know what `Files.newBufferedReader` does differently (a **strict** decoder: bad bytes throw instead of becoming U+FFFD), and where Java and Python disagree on bad UTF-8.
- Know the costs on this box for a 20 MB file: `readLine` 30–40 ms, `read()` one char at a time 305–322 ms, `read(char[8192])` 4.6–6.4 ms, unbuffered `InputStreamReader.read()` 623–674 ms.
- Ready for: "How does `readLine` handle `\r\n`?", "Why wrap a `FileReader` in a `BufferedReader`?", "What does `mark`'s argument mean?", "Why did my file reading throw `MalformedInputException`?", "What does `ready()` promise?".

**Run:** `javac BrLab.java && java BrLab` on JDK 21 (about 5 seconds: 28 corners next to the JDK, 3,000 random worlds next to the JDK, the decoding corners and 2,000 random byte arrays, then 10 planted bugs each re-running every world and corner). The timed part: `javac BrTimed.java && java BrTimed` (about 4 seconds; it writes a 20 MB file to a temporary folder and deletes it).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** I **read the JDK 21 source** of `java/io/BufferedReader.java`, `java/io/InputStreamReader.java` and `sun/nio/cs/StreamDecoder.java`, fetched from the OpenJDK `jdk21u` repository on GitHub (the JDK's own `src.zip` link on this box points to a missing file). The methods: `fill`, `implRead`, `read1`, `implReadLine`, `implSkip`, `implReady`, `implMark`, `implReset`, `implClose`; and `lockedRead0`, `lockedRead`, `readBytes`, `implRead`, `inReady` in `StreamDecoder`. Section 1 is shortened from them. My `MiniBR` in the lab is a re-write of the same steps, and the lab checks it against the real class.
- `BrLab` printed the same output on 6 runs (md5 `628823c2`), and the pasted output is a 7th.
- **Checked by a separate program:** `java BrLab FILE` dumps 2,020 readLine-only worlds (tiny buffers, random pieces) with the JDK's answers, and the 2,000 byte arrays with what `InputStreamReader` produced; `xcheck.py` recomputes the lines in Python **on the whole string at once** and decodes the bytes with **Python's own UTF-8 decoder** (section 3).
- `BrTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:**
  - Corner titles: I had titled one corner "mark(0), read 1, reset: still works", and the JDK said `Mark invalid`. The mark was set **before the first fill**, and the fill counts as passing the limit. I renamed it to what it shows and added the corner I had meant (`mark(0)` inside a filled buffer, where reset works). I also rewrote two corners that didn't exercise what their titles said (the bypass-with-`skipLF` corner needed the `\r` to be the **last** char of a refill; the `ready()` loop corner needed a `ready()` that says yes), and made the "returns 0" corner return 0 on purpose instead of by chance.
  - The first run of the planted bugs **ran out of memory**: with `NO_GROW_FOR_MARK`, `fill` slid the marked chars to the front of a buffer they already filled, then asked the `Reader` for **0 chars**, got 0, and asked again for ever (the `do ... while (n == 0)` loop), while my logging `Reader` grew its log. That is exactly why the JDK grows the buffer. I made the logging `Reader` throw after 100,000 calls, so the bug shows as a difference instead of a hang.
  - `xcheck.py`'s first run reported **18** readLine worlds different: my Python compared the number of answers wrongly when a world made fewer calls than it had lines. Fixed in the checker; 2,020 of 2,020 equal.
  - `xcheck.py`'s first run also reported **45 of 2,000** byte arrays different, and that one is real: see section 3, "Java and Python disagree".
  - I added the strict-decoder line after the first run, and confirmed `Files.newBufferedReader`, `Files.readAllLines` and `Files.readString` all throw `MalformedInputException: Input length = 1` on the bytes `61 80` with a separate throwaway program (not in the lab).

**What you'll be able to do after this:**
- Write a `BufferedReader` yourself (about 100 lines) that agrees with the JDK down to each call on the `Reader` underneath.
- Choose between `readLine`, `Files.readAllLines`, `Files.lines` and raw `read(char[])`, and pick a decoder that fails or replaces on purpose.

---

## 1. Simple explanation
**In one line:** `BufferedReader` keeps a **box of chars** (8,192 by default) filled from a slower `Reader`; every call takes from the box, and only when the box is empty does it ask the `Reader` for a new boxful. One extra flag remembers "I just ended a line at a `\r`; if the next char is `\n`, it belongs to that line end".

**Picture:** a librarian copying sentences from a book that arrives one page at a time. When a sentence ends at the very bottom of a page with a full stop that **might** be followed by a second mark on the next page (`\r` then `\n`), she writes a sticky note, "ignore a leading `\n` on the next page", so she never counts an empty sentence.

**The state** (fields in `BufferedReader.java`):

| Field | Meaning |
|---|---|
| `in` | the `Reader` underneath; `null` after `close()` |
| `cb` | the `char[]` buffer, 8,192 chars unless you pass a size |
| `nextChar` | index of the next char to hand out |
| `nChars` | one past the last valid char in `cb` |
| `skipLF` | "the last line ended with `\r`: swallow one `\n` if it comes next" |
| `markedChar` | where `mark` was called; `-1` = no mark, `-2` = mark invalidated |
| `readAheadLimit` | how many chars after the mark you promised to read at most before `reset` |
| `markedSkipLF` | `skipLF` as it was at `mark`, restored by `reset` |

**Refilling: `fill()`**, shortened:

```java
int dst;
if (markedChar <= UNMARKED) dst = 0;                       // no mark: overwrite from the start
else {
    int delta = nextChar - markedChar;                     // chars read since the mark
    if (delta >= readAheadLimit) { markedChar = INVALIDATED; readAheadLimit = 0; dst = 0; }   // promise used up: drop the mark
    else {
        if (readAheadLimit <= cb.length) System.arraycopy(cb, markedChar, cb, 0, delta);      // slide the marked part to the front
        else { char[] ncb = new char[readAheadLimit]; System.arraycopy(cb, markedChar, ncb, 0, delta); cb = ncb; }  // grow
        markedChar = 0; dst = delta; nextChar = nChars = delta;
    }
}
int n;
do { n = in.read(cb, dst, cb.length - dst); } while (n == 0);   // ask for all the free space; 0 means "ask again"
if (n > 0) { nChars = dst + n; nextChar = dst; }
```

**`readLine()`**, shortened:

```java
boolean omitLF = skipLF;                                   // a "\r" ended the last line
for (;;) {
    if (nextChar >= nChars) fill();
    if (nextChar >= nChars) return (s != null && s.length() > 0) ? s.toString() : null;   // end: a last line without an end, or null
    if (omitLF && cb[nextChar] == '\n') nextChar++;        // the "\n" of a "\r\n" split across calls or refills
    skipLF = false; omitLF = false;
    int i = nextChar; while (i < nChars && cb[i] != '\n' && cb[i] != '\r') i++;
    if (i < nChars) {                                      // found the end of the line
        String str = (s == null) ? new String(cb, nextChar, i - nextChar) : s.append(cb, nextChar, i - nextChar).toString();
        if (cb[i] == '\r') skipLF = true;                  // don't look ahead: just remember
        nextChar = i + 1; return str;
    }
    if (s == null) s = new StringBuilder(80);              // the line goes on past the buffer: keep the part and refill
    s.append(cb, nextChar, i - nextChar); nextChar = i;
}
```

**`read(cbuf, off, len)`** is `read1` once, then more `read1` calls **while `n < len` and `in.ready()`**. `read1`:
- buffer empty, `len >= cb.length`, no mark, no pending `skipLF` → `return in.read(cbuf, off, len)`: **straight from the `Reader` into your array**, no copy ("buffered streams cascade harmlessly", the source comment says).
- otherwise `fill()` if empty, swallow a pending `\n`, and copy `min(len, nChars - nextChar)`.

**`read()`, `skip(n)`, `ready()`** all honour `skipLF`: `read()` skips a pending `\n`; `skip` skips it **before** counting; `ready()` may even `fill()` to find out whether the next char is that `\n` (and swallows it). `mark(limit)` just records `nextChar`, `limit` and `skipLF`; `reset()` goes back or throws `Stream not marked` / `Mark invalid`. `close()` closes `in` and drops the buffer; any later call except `close()` throws `IOException: Stream closed`.

**Under it: `InputStreamReader` → `StreamDecoder`** (source, shortened):
- A `ByteBuffer` of **8,192 bytes** and a `CharsetDecoder` set to **REPLACE** malformed and unmappable input (so bad bytes become U+FFFD).
- `read(cbuf, off, len)`: decode what's in the byte buffer into your chars; when the decoder needs more bytes (**underflow**), `compact()` the leftover bytes (an incomplete `é` stays) and read more from the `InputStream`, but **block at most once**: if some chars are already produced and `in.available()` is 0, return them.
- At the end of the stream it decodes with `endOfInput = true`, so an incomplete sequence at the end becomes U+FFFD.
- `read()` decodes **two** chars at a time into a small array and keeps the second as a **leftover char**, so a surrogate pair is never split inside the decoder.
- An `InputStream` that returns 0 bytes for a non-empty request is a broken stream: `IOException("Underlying input stream returned zero bytes")`.

**Costs:**

| Operation | Time | Space |
|---|---|---|
| `readLine` of a line of length L | O(L) plus refills; O(L) extra copy if the line crosses a refill (the `StringBuilder`) | O(L) for the `String` |
| `read()` | O(1) amortised, but a lock per call | O(1) |
| `read(cbuf, 0, len)` | O(len); no copy if `len >= cb.length` and no mark | O(1) extra |
| `skip(n)` | O(n / buffer size) refills, no copying | O(1) |
| `mark(limit)` with `limit > cb.length` | O(limit) once, when the buffer grows | the buffer becomes `limit` chars and stays that size |
| decoding | O(bytes) | 8,192 bytes + your chars |

**A simple equivalent** (what `readLine` means, ignoring buffering, the same rule my Python checker uses):

```java
static List<String> lines(String t) {                      // O(n) time, O(n) space
    List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder();
    for (int i = 0; i < t.length(); i++) {
        char c = t.charAt(i);
        if (c == '\n' || c == '\r') { out.add(cur.toString()); cur.setLength(0); if (c == '\r' && i + 1 < t.length() && t.charAt(i + 1) == '\n') i++; }
        else cur.append(c);
    }
    if (cur.length() > 0) out.add(cur.toString());         // a last line without an end, only if not empty
    return out;
}
```

**Dry run 1: `"ab\r\ncd"` with a buffer of 2.**
1. `readLine`: fill → `"ab"`; no end in it; `s = "ab"`; fill → `"\r\n"`; the end is at index 0 (`\r`); return `"ab"`, `skipLF = true`, `nextChar = 1`.
2. `readLine`: `omitLF = true`; `cb[1]` is `\n` → skip it; buffer empty; fill → `"cd"`; no end; `s = "cd"`; fill → end of stream; `s` is not empty → return `"cd"`.
3. `readLine`: end of stream, `s == null` → `null`.

**Dry run 2: `mark(2)` passed at a refill**, text `"abcdefgh"`, buffer 4: `skip(1)` fills `"abcd"`, `nextChar = 1`. `mark(2)`: `markedChar = 1`. `skip(3)` → `nextChar = 4` (no refill needed). `read()`: buffer empty → `fill()`: `delta = 4 - 1 = 3 >= 2` → **mark invalidated**, fill `"efgh"`, returns `e`. `reset()` → `IOException: Mark invalid`. Without the `read()`, `reset()` would have worked although 3 chars were read: the limit is only checked **when the buffer is refilled**.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **`Reader`** | Java's source of **chars** (`InputStream` is the source of **bytes**) |
| **Buffer** | the `char[]` holding chars already fetched but not handed out yet |
| **Fill / refill** | asking the `Reader` underneath for as many chars as fit in the free part of the buffer |
| **Line terminator** | for `readLine`: `\n`, `\r`, or `\r\n` (only these three; not U+2028 or U+0085, unlike `Scanner.nextLine`) |
| **`skipLF`** | the flag "swallow one `\n` if it comes next", set after a line ends at `\r` |
| **Mark / reset** | remember a position and later go back to it |
| **Read-ahead limit** | the most chars you promise to read after `mark` before `reset`; beyond it, at the next refill, the mark is dropped |
| **Bypass** | a big `read(char[])` that goes straight to the `Reader` underneath, skipping the buffer |
| **`ready()`** | "the next `read` won't block"; **not** "there's more data" (false can just mean "not yet") |
| **Decoder (`CharsetDecoder`)** | turns bytes into chars for one charset (UTF-8 here) |
| **Malformed input** | bytes that aren't valid in the charset, like a lone `80` in UTF-8 |
| **REPLACE / REPORT** | what a decoder does with bad input: put U+FFFD (the replacement character) or throw `MalformedInputException` |
| **Surrogate pair** | two `char`s (high U+D800–DBFF, then low U+DC00–DFFF) that together are one character above U+FFFF, like 😀 |
| **Underflow / overflow** | decoder results: "give me more bytes" / "your char array is full" |

## 3. The program: a BufferedReader rebuilt, next to the JDK's
What it does:
- `MiniBR` is my copy of `BufferedReader`'s algorithm. `Script` is a `Reader` that hands out **a random number of chars** per call (sometimes 0), answers `ready()` at random while text remains, and **logs every call** (`r<off>/<len>=<n>` for a read, `R1`/`R0` for `ready()`). The JDK class and mine each get their own `Script` with the same seed, so the logs must match call for call.
- **28 corners**; for some, the log of the calls underneath is printed.
- **Fuzz:** 3,000 random worlds: random texts (letters and `\n`, `\r`, `\r\n`, `\n\r`, `\r\r\n`), a buffer of 1 to 24 chars (or 8,192 in one world in eight), pieces of at most 1 to 50 chars, 1 to 40 random calls (`readLine`, `read`, `read(char[])` at an offset, `skip`, `ready`, `mark`, `reset`), and sometimes a `close` followed by one more call.
- **Decoding:** `InputStreamReader` on bytes given one or a few at a time, against `new String(bytes, UTF_8)`.
- **10 planted bugs**, each re-running every world and every corner.

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// How java.io.BufferedReader and InputStreamReader work inside (JDK 21). MiniBR re-writes BufferedReader's steps from the jdk21u
// source; the lab runs it next to the real class on corners and 3,000 random worlds, logging every call each makes to the Reader
// underneath. Then InputStreamReader: bytes split across reads, malformed bytes, surrogate pairs, compared with new String(bytes).
public class BrLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- my BufferedReader ----------
    static final class MiniBR extends Reader {
        private Reader in; private char[] cb; private int nChars, nextChar;
        private static final int INVALIDATED = -2, UNMARKED = -1;
        private int markedChar = UNMARKED, readAheadLimit = 0;
        private boolean skipLF, markedSkipLF;
        MiniBR(Reader in, int sz) { if (sz <= 0) throw new IllegalArgumentException("Buffer size <= 0"); this.in = in; cb = new char[sz]; }
        private void ensureOpen() throws IOException { if (in == null) throw new IOException("Stream closed"); }
        private void fill() throws IOException {
            int dst;
            if (markedChar <= UNMARKED) dst = 0;                       // no mark: refill from the start
            else {
                int delta = nextChar - markedChar;
                if (bug("MARK_LIMIT_OFF_BY_ONE") ? delta > readAheadLimit : delta >= readAheadLimit) { markedChar = INVALIDATED; readAheadLimit = 0; dst = 0; }
                else {
                    if (readAheadLimit <= cb.length || bug("NO_GROW_FOR_MARK")) System.arraycopy(cb, markedChar, cb, 0, delta);  // slide the marked part to the front
                    else { char[] ncb = new char[readAheadLimit]; System.arraycopy(cb, markedChar, ncb, 0, delta); cb = ncb; }  // grow to the limit
                    markedChar = 0; dst = delta; nextChar = nChars = delta;
                }
            }
            int n;
            do { n = in.read(cb, dst, cb.length - dst); } while (n == 0);   // a 0 from the Reader means "try again"
            if (n > 0) { nChars = dst + n; nextChar = dst; }
        }
        @Override public int read() throws IOException {
            ensureOpen();
            for (;;) {
                if (nextChar >= nChars) { fill(); if (nextChar >= nChars) return -1; }
                if (skipLF && !bug("READ_IGNORES_SKIPLF")) { skipLF = false; if (cb[nextChar] == '\n') { nextChar++; continue; } }
                return cb[nextChar++];
            }
        }
        private int read1(char[] cbuf, int off, int len) throws IOException {
            if (nextChar >= nChars) {
                if (len >= cb.length && markedChar <= UNMARKED && (!skipLF || bug("BYPASS_IGNORES_SKIPLF")) && !bug("NO_BYPASS")) return in.read(cbuf, off, len);
                fill();
            }
            if (nextChar >= nChars) return -1;
            if (skipLF) { skipLF = false; if (cb[nextChar] == '\n') { nextChar++; if (nextChar >= nChars) fill(); if (nextChar >= nChars) return -1; } }
            int n = Math.min(len, nChars - nextChar);
            System.arraycopy(cb, nextChar, cbuf, off, n); nextChar += n; return n;
        }
        @Override public int read(char[] cbuf, int off, int len) throws IOException {
            ensureOpen(); Objects.checkFromIndexSize(off, len, cbuf.length);
            if (len == 0) return 0;
            int n = read1(cbuf, off, len);
            if (n <= 0) return n;
            while (n < len && in.ready() && !bug("NO_READY_LOOP")) { int n1 = read1(cbuf, off + n, len - n); if (n1 <= 0) break; n += n1; }
            return n;
        }
        String readLine() throws IOException {
            StringBuilder s = null; ensureOpen();
            boolean omitLF = skipLF && !bug("READLINE_IGNORES_SKIPLF");
            for (;;) {
                if (nextChar >= nChars) fill();
                if (nextChar >= nChars) return s != null && (s.length() > 0 || bug("EOF_RETURNS_EMPTY")) ? s.toString() : null;
                boolean eol = false; char c = 0; int i;
                if (omitLF && cb[nextChar] == '\n') nextChar++;       // the '\n' of a "\r\n" split over two calls
                skipLF = false; omitLF = false;
                for (i = nextChar; i < nChars; i++) { c = cb[i]; if (c == '\n' || c == '\r') { eol = true; break; } }
                int start = nextChar; nextChar = i;
                if (eol) {
                    String str = s == null ? new String(cb, start, i - start) : s.append(cb, start, i - start).toString();
                    nextChar++; if (c == '\r') skipLF = true; return str;
                }
                if (s == null) s = new StringBuilder(80);
                s.append(cb, start, i - start);
            }
        }
        @Override public long skip(long n) throws IOException {
            if (n < 0L) throw new IllegalArgumentException("skip value is negative");
            ensureOpen(); long r = n;
            while (r > 0) {
                if (nextChar >= nChars) fill();
                if (nextChar >= nChars) break;
                if (skipLF && !bug("SKIP_IGNORES_SKIPLF")) { skipLF = false; if (cb[nextChar] == '\n') nextChar++; }
                long d = nChars - nextChar;
                if (r <= d) { nextChar += (int) r; r = 0; break; } else { r -= d; nextChar = nChars; }
            }
            return n - r;
        }
        @Override public boolean ready() throws IOException {
            ensureOpen();
            if (skipLF) {
                if (nextChar >= nChars && in.ready()) fill();
                if (nextChar < nChars) { if (cb[nextChar] == '\n') nextChar++; skipLF = false; }
            }
            return nextChar < nChars || in.ready();
        }
        @Override public void mark(int limit) throws IOException {
            if (limit < 0) throw new IllegalArgumentException("Read-ahead limit < 0");
            ensureOpen(); readAheadLimit = limit; markedChar = nextChar; markedSkipLF = skipLF;
        }
        @Override public void reset() throws IOException {
            ensureOpen();
            if (markedChar < 0) throw new IOException(markedChar == INVALIDATED ? "Mark invalid" : "Stream not marked");
            nextChar = markedChar; if (!bug("RESET_FORGETS_SKIPLF")) skipLF = markedSkipLF;
        }
        @Override public void close() throws IOException { if (in == null) return; try { in.close(); } finally { in = null; cb = null; } }
    }

    // ---------- a Reader that hands out text in random pieces and logs every call ----------
    static final class Script extends Reader {
        final String text; int pos, zeros, calls; final Random rnd; final int maxChunk; final StringBuilder log = new StringBuilder();
        Script(String text, long seed, int maxChunk) { this.text = text; this.rnd = new Random(seed); this.maxChunk = maxChunk < 0 ? 50 : maxChunk; zeros = Math.max(0, -maxChunk); }
        @Override public int read(char[] b, int off, int len) {
            if (++calls > 100_000) throw new IllegalStateException("stuck: the Reader was asked 100,000 times");
            int n;
            if (zeros > 0) { zeros--; n = 0; }
            else if (pos >= text.length()) n = -1;
            else if (rnd.nextInt(10) == 0) n = 0;                              // a Reader may return 0
            else { n = Math.min(len, Math.min(1 + rnd.nextInt(maxChunk), text.length() - pos)); text.getChars(pos, pos + n, b, off); pos += n; }
            log.append("r").append(off).append('/').append(len).append('=').append(n).append(' ');
            return n;
        }
        @Override public boolean ready() { boolean r = pos < text.length() && rnd.nextBoolean(); log.append(r ? "R1 " : "R0 "); return r; }
        @Override public void close() { log.append("C "); }
    }

    // one call on a reader, as a string (so the JDK's and mine can be compared, exceptions included)
    static String op(Reader r, String o, int a, int b) {
        try {
            switch (o) {
                case "line": return "line " + show(r instanceof BufferedReader br ? br.readLine() : ((MiniBR) r).readLine());
                case "read": { int c = r.read(); return "read " + (c < 0 ? "-1" : show(String.valueOf((char) c))); }
                case "buf": { char[] x = new char[a + b]; int n = r.read(x, b, a); return "buf " + n + (n > 0 ? " " + show(new String(x, b, n)) : ""); }
                case "skip": return "skip " + r.skip(a);
                case "ready": return "ready " + r.ready();
                case "mark": r.mark(a); return "mark";
                case "reset": r.reset(); return "reset";
                case "close": r.close(); return "close";
            }
        } catch (IOException | RuntimeException e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); }
        throw new IllegalStateException(o);
    }
    static String m(String log) { return "$0"; }
    static String show(String s) { return s == null ? "null" : "\"" + s.replace("\r", "\\r").replace("\n", "\\n") + "\""; }

    record Op(String o, int a, int b) {}
    record World(String text, int size, int maxChunk, long seed, List<Op> ops) {}
    static String text(Random rnd) {
        StringBuilder sb = new StringBuilder(); int n = rnd.nextInt(10) == 0 ? rnd.nextInt(3) : rnd.nextInt(rnd.nextBoolean() ? 40 : 400);
        String[] ends = {"\n", "\r", "\r\n", "\n\r", "\r\r\n"};
        for (int i = 0; i < n; i++) sb.append(rnd.nextInt(6) == 0 ? ends[rnd.nextInt(ends.length)] : String.valueOf((char) ('a' + rnd.nextInt(26))));
        return sb.toString();
    }
    static List<World> worlds(int n, long seed) {
        Random rnd = new Random(seed); List<World> out = new ArrayList<>();
        String[] kinds = {"line", "line", "line", "read", "read", "buf", "buf", "skip", "ready", "mark", "reset"};
        for (int w = 0; w < n; w++) {
            String t = text(rnd); int size = rnd.nextInt(8) == 0 ? 8192 : 1 + rnd.nextInt(24); List<Op> ops = new ArrayList<>();
            int k = 1 + rnd.nextInt(40);
            for (int i = 0; i < k; i++) {
                String o = kinds[rnd.nextInt(kinds.length)];
                int a = switch (o) { case "buf" -> rnd.nextInt(3 * Math.min(size, 40) + 1); case "skip" -> rnd.nextInt(60); case "mark" -> rnd.nextInt(2 * Math.min(size, 40) + 1); default -> 0; };
                ops.add(new Op(o, a, o.equals("buf") ? rnd.nextInt(3) : 0));
            }
            if (rnd.nextInt(20) == 0) { ops.add(new Op("close", 0, 0)); ops.add(new Op(kinds[rnd.nextInt(kinds.length)], 1, 0)); }
            out.add(new World(t, size, 1 + rnd.nextInt(rnd.nextBoolean() ? 3 : 50), rnd.nextLong(), ops));
        }
        return out;
    }
    // run one world on a reader made by `make`; return the answers and the underlying log
    static String[] runWorld(World w, boolean jdk) {
        Script s = new Script(w.text(), w.seed(), w.maxChunk());
        Reader r = jdk ? new BufferedReader(s, w.size()) : new MiniBR(s, w.size());
        StringBuilder out = new StringBuilder();
        for (Op o : w.ops()) out.append(op(r, o.o(), o.a(), o.b())).append(" | ");
        return new String[]{out.toString(), s.log.toString()};
    }

    // ---------- corners, side by side ----------
    static int corners = 0, cornersSame = 0;
    static void corner(String title, String text, int size, int chunk, String... ops) {
        List<Op> list = new ArrayList<>();
        for (String o : ops) { String[] p = o.split(":"); list.add(new Op(p[0], p.length > 1 ? Integer.parseInt(p[1]) : 0, p.length > 2 ? Integer.parseInt(p[2]) : 0)); }
        World w = new World(text, size, chunk, 1, list);
        String[] j = runWorld(w, true), m = runWorld(w, false);
        corners++; boolean same = j[0].equals(m[0]) && j[1].equals(m[1]); if (same) cornersSame++;
        boolean log = title.startsWith("*"); if (log) title = title.substring(1);
        System.out.printf("  %-44s %s%n      JDK: %s%n", title + (same ? " (mine = JDK)" : " (DIFFERENT)"), show(text), j[0]);
        if (log) System.out.println("      the Reader underneath was asked: " + j[1].replaceAll("R[01] ", m(j[1])));
        if (!same) System.out.println("     mine: " + m[0]);
    }
    static void corners() {
        System.out.println("== BufferedReader corners (each run on the JDK class and on MiniBR; answers and every call underneath must match) ==");
        corner("\\n, \\r, \\r\\n all end a line", "a\nb\rc\r\nd", 8192, 50, "line", "line", "line", "line", "line");
        corner("last line without an end is returned", "x\ny", 8192, 50, "line", "line", "line");
        corner("a final line end gives no empty line", "x\n", 8192, 50, "line", "line");
        corner("empty lines are \"\"", "\n\n\r\n", 8192, 50, "line", "line", "line", "line");
        corner("\\r\\n split across two fills (buffer 2)", "ab\r\ncd", 2, 50, "line", "line", "line");
        corner("\\r\\n split, size 3, chunks of 1", "ab\r\ncd", 3, 1, "line", "line", "line");
        corner("\\n\\r is two line ends", "a\n\rb", 8192, 50, "line", "line", "line", "line");
        corner("read() after readLine skips the \\n of \\r\\n", "a\r\nb", 8192, 50, "line", "read", "read");
        corner("read() after a lone \\r keeps the next char", "a\rb", 8192, 50, "line", "read");
        corner("ready() eats the pending \\n", "a\r\n", 8192, 50, "line", "ready", "read");
        corner("skip counts after the pending \\n", "a\r\nbcd", 8192, 50, "line", "skip:2", "read");
        corner("empty input", "", 8192, 50, "line", "read", "ready", "skip:5");
        corner("*big read bypasses the buffer (size 4, ask 10)", "abcdefghijkl", 4, 50, "buf:10");
        corner("*small read fills the buffer (size 4, ask 3)", "abcdefghijkl", 4, 50, "buf:3", "buf:3");
        corner("*no bypass while a \\n may need skipping", "abc\r\nefghijkl", 4, 50, "line", "buf:10");
        corner("*read(buf) goes on only while ready()", "abcdefghijklmnopqrstuvwxyz", 4, 3, "buf:12", "buf:12", "buf:12");
        corner("read(buf, 0) returns 0", "abc", 8192, 50, "buf:0");
        corner("reset without mark", "abc", 8192, 50, "reset");
        corner("mark(0) before the first fill: invalid at once", "abcdefgh", 8192, 50, "mark:0", "read", "reset", "read");
        corner("mark(0) inside a full buffer: reset works", "abcdefgh", 8192, 50, "read", "mark:0", "read", "reset", "read");
        corner("mark(2), read 4 in one buffer, reset works", "abcdefgh", 8192, 50, "mark:2", "skip:4", "reset", "read");
        corner("mark(2) passed at a refill: invalid", "abcdefgh", 4, 50, "skip:1", "mark:2", "skip:3", "read", "reset");
        corner("mark(10) > buffer 4: the buffer grows", "abcdefghijklmn", 4, 50, "mark:10", "skip:9", "reset", "line");
        corner("reset restores a pending \\n skip", "a\r\nb", 8192, 50, "line", "mark:5", "read", "reset", "read");
        corner("mark(-1)", "abc", 8192, 50, "mark:-1");
        corner("skip(-1)", "abc", 8192, 50, "skip:-1");
        corner("anything after close", "abc", 8192, 50, "close", "line", "close", "ready");
        corner("*a Reader that returns 0 is asked again", "abcd", 8, -2, "line");
    }

    // ---------- InputStreamReader ----------
    static final class Bytes extends InputStream {                     // gives bytes in pieces of at most `max`, logs every ask
        final byte[] b; int pos; final int max; final Random rnd; final List<Integer> asks = new ArrayList<>(); boolean zeroOnce;
        Bytes(byte[] b, int max, long seed) { this.b = b; this.max = max; this.rnd = new Random(seed); }
        @Override public int read() { return pos < b.length ? b[pos++] & 0xff : -1; }
        @Override public int read(byte[] d, int off, int len) {
            asks.add(len);
            if (zeroOnce) { zeroOnce = false; return 0; }
            if (pos >= b.length) return -1;
            int n = Math.min(len, Math.min(1 + rnd.nextInt(max), b.length - pos)); System.arraycopy(b, pos, d, off, n); pos += n; return n;
        }
        @Override public int available() { return rnd.nextBoolean() ? b.length - pos : 0; }
    }
    static String readAll(Reader r, int chunk) throws IOException {
        StringBuilder sb = new StringBuilder(); char[] x = new char[chunk]; int n;
        if (chunk == 1) { int c; while ((c = r.read()) >= 0) sb.append((char) c); }
        else while ((n = r.read(x, 0, chunk)) >= 0) sb.append(x, 0, n);
        return sb.toString();
    }
    static String hex(String s) { StringBuilder sb = new StringBuilder(); for (char c : s.toCharArray()) sb.append(c < 128 && c >= 32 ? String.valueOf(c) : String.format("\\u%04X", (int) c)); return sb.toString(); }
    static void decoding(PrintWriter dump) throws IOException {
        System.out.println("\n== InputStreamReader (UTF-8): bytes in pieces ==");
        String[][] cases = {{"é in one piece", "C3A9"}, {"é split over 2 reads", "C3A9"}, {"₹ (3 bytes) one byte at a time", "E282B9"}, {"emoji (4 bytes) = 2 chars", "F09F9880"},
                {"a lone continuation byte", "618062"}, {"truncated at the end", "61E282"}, {"an overlong 'A' (C1 81)", "C181"}, {"a UTF-16 surrogate in UTF-8 (ED A0 80)", "EDA080"}};
        for (int i = 0; i < cases.length; i++) {
            byte[] b = HexFormat.of().parseHex(cases[i][1]);
            Bytes in = new Bytes(b, i == 0 ? 8 : 1, 3);
            String got = readAll(new InputStreamReader(in, StandardCharsets.UTF_8), i == 3 ? 1 : 16);
            String whole = new String(b, StandardCharsets.UTF_8);
            System.out.printf("  %-40s bytes %-8s -> %-22s new String: %-22s %s%n", cases[i][0], cases[i][1], hex(got), hex(whole), got.equals(whole) ? "same" : "DIFFERENT");
        }
        Bytes ask = new Bytes(new byte[20_000], 100_000, 5);
        readAll(new InputStreamReader(ask, StandardCharsets.UTF_8), 50_000);
        System.out.println("  byte reads asked for (20,000 bytes, char reads of 50,000): " + ask.asks.subList(0, Math.min(6, ask.asks.size())) + (ask.asks.size() > 6 ? " ..." : "") + " (" + ask.asks.size() + " asks)");
        Bytes z = new Bytes("abc".getBytes(), 8, 1); z.zeroOnce = true;
        try { new InputStreamReader(z, StandardCharsets.UTF_8).read(); System.out.println("  zero-byte read: no error"); }
        catch (IOException e) { System.out.println("  an InputStream that returns 0 bytes: IOException: " + e.getMessage()); }
        try { readAll(new InputStreamReader(new ByteArrayInputStream(HexFormat.of().parseHex("6180")), StandardCharsets.UTF_8.newDecoder()), 16); System.out.println("  strict decoder: no error"); }
        catch (IOException e) { System.out.println("  the same bytes 61 80 with a strict decoder (what Files.newBufferedReader uses): " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        Reader leftover = new InputStreamReader(new ByteArrayInputStream(HexFormat.of().parseHex("F09F988041")), StandardCharsets.UTF_8);
        int c1 = leftover.read(); boolean rd = leftover.ready(); int c2 = leftover.read();
        System.out.printf("  read() on an emoji: %04X, then ready() %s, then %04X (the low surrogate was kept back as the 'leftover char')%n", c1, rd, c2);

        System.out.println("\n== 2,000 random byte arrays, each read in random pieces, against new String(bytes, UTF_8) ==");
        Random rnd = new Random(1160); int same = 0, replaced = 0;
        for (int w = 0; w < 2000; w++) {
            int n = rnd.nextInt(60); byte[] b = new byte[n];
            for (int i = 0; i < n; i++) {
                int k = rnd.nextInt(10);
                b[i] = (byte) (k < 4 ? 'a' + rnd.nextInt(26) : k < 6 ? 0x80 + rnd.nextInt(64) : k < 7 ? 0xC0 + rnd.nextInt(32) : k < 8 ? 0xE0 + rnd.nextInt(16) : k < 9 ? 0xF0 + rnd.nextInt(16) : rnd.nextInt(256));
            }
            if (rnd.nextBoolean()) { String ok = "é₹😀a"; byte[] v = ok.getBytes(StandardCharsets.UTF_8); int at = rnd.nextInt(n + 1); byte[] m = new byte[n + v.length]; System.arraycopy(b, 0, m, 0, at); System.arraycopy(v, 0, m, at, v.length); System.arraycopy(b, at, m, at + v.length, n - at); b = m; }
            String whole = new String(b, StandardCharsets.UTF_8);
            String got = readAll(new InputStreamReader(new Bytes(b, 1 + rnd.nextInt(5), w), StandardCharsets.UTF_8), rnd.nextBoolean() ? 1 : 2 + rnd.nextInt(10));
            if (got.equals(whole)) same++;
            replaced += (int) whole.chars().filter(c -> c == 0xFFFD).count();
            if (dump != null) dump.println("D " + HexFormat.of().formatHex(b) + " " + HexFormat.of().formatHex(got.getBytes(StandardCharsets.UTF_16BE)));
        }
        System.out.printf("  same as new String: %,d of 2,000 (U+FFFD replacement chars in all: %,d)%n", same, replaced);
    }

    public static void main(String[] args) throws IOException {
        corners();
        System.out.printf("corners: mine = JDK in %d of %d%n", cornersSame, corners);
        List<World> ws = worlds(3000, 116);
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        int diff = 0, calls = 0, under = 0;
        for (World w : ws) {
            String[] j = runWorld(w, true), m = runWorld(w, false);
            if (!j[0].equals(m[0]) || !j[1].equals(m[1])) diff++;
            calls += w.ops().size(); under += j[1].split(" ").length;
            if (dump != null && w.ops().stream().allMatch(o -> o.o().equals("line"))) dump.println("L " + HexFormat.of().formatHex(w.text().getBytes(StandardCharsets.UTF_8)) + " " + j[0].replace(" | ", "\u0001"));
        }
        System.out.printf("%n== 3,000 random worlds (texts with \\n \\r \\r\\n, buffers of 1-24 or 8,192 chars, pieces of 1-50 chars, 10%% zero reads) ==%n");
        System.out.printf("  calls %,d, calls to the Reader underneath %,d; worlds where mine and the JDK differ: %d%n", calls, under, diff);
        decoding(dump);
        if (dump != null) {                                            // readLine-only worlds for xcheck.py: more of them
            Random rnd = new Random(1161);
            for (int i = 0; i < 2000; i++) {
                String t = text(rnd); List<Op> ops = new ArrayList<>(); for (int k = 0; k < 1 + t.length(); k++) ops.add(new Op("line", 0, 0));
                World w = new World(t, 1 + rnd.nextInt(8), 1 + rnd.nextInt(5), rnd.nextLong(), ops);
                dump.println("L " + HexFormat.of().formatHex(t.getBytes(StandardCharsets.UTF_8)) + " " + runWorld(w, true)[0].replace(" | ", "\u0001"));
            }
            dump.close();
        }
        String[] bugs = {"MARK_LIMIT_OFF_BY_ONE", "NO_GROW_FOR_MARK", "READ_IGNORES_SKIPLF", "BYPASS_IGNORES_SKIPLF", "NO_BYPASS", "NO_READY_LOOP",
                "READLINE_IGNORES_SKIPLF", "EOF_RETURNS_EMPTY", "SKIP_IGNORES_SKIPLF", "RESET_FORGETS_SKIPLF"};
        System.out.println("\nplanted bugs in MiniBR (worlds that differ from the JDK, of 3,000; corners that differ, of " + corners + "):");
        int caught = 0;
        PrintStream real = System.out;
        for (String b : bugs) {
            BUG = b; int d = 0, dl = 0;
            for (World w : ws) { String[] j = runWorld(w, true), m = runWorld(w, false); if (!j[0].equals(m[0]) || !j[1].equals(m[1])) { d++; if (j[0].equals(m[0])) dl++; } }
            System.setOut(new PrintStream(OutputStream.nullOutputStream())); corners = 0; cornersSame = 0; corners(); System.setOut(real);
            int dc = corners - cornersSame; if (d + dc > 0) caught++;
            System.out.printf("  %-24s worlds %4d (%d only in the calls underneath), corners %d -> %s%n", b, d, dl, dc, d + dc > 0 ? "caught" : "MISSED");
        }
        BUG = ""; System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
== BufferedReader corners (each run on the JDK class and on MiniBR; answers and every call underneath must match) ==
  \n, \r, \r\n all end a line (mine = JDK)     "a\nb\rc\r\nd"
      JDK: line "a" | line "b" | line "c" | line "d" | line null | 
  last line without an end is returned (mine = JDK) "x\ny"
      JDK: line "x" | line "y" | line null | 
  a final line end gives no empty line (mine = JDK) "x\n"
      JDK: line "x" | line null | 
  empty lines are "" (mine = JDK)              "\n\n\r\n"
      JDK: line "" | line "" | line "" | line null | 
  \r\n split across two fills (buffer 2) (mine = JDK) "ab\r\ncd"
      JDK: line "ab" | line "cd" | line null | 
  \r\n split, size 3, chunks of 1 (mine = JDK) "ab\r\ncd"
      JDK: line "ab" | line "cd" | line null | 
  \n\r is two line ends (mine = JDK)           "a\n\rb"
      JDK: line "a" | line "" | line "b" | line null | 
  read() after readLine skips the \n of \r\n (mine = JDK) "a\r\nb"
      JDK: line "a" | read "b" | read -1 | 
  read() after a lone \r keeps the next char (mine = JDK) "a\rb"
      JDK: line "a" | read "b" | 
  ready() eats the pending \n (mine = JDK)     "a\r\n"
      JDK: line "a" | ready false | read -1 | 
  skip counts after the pending \n (mine = JDK) "a\r\nbcd"
      JDK: line "a" | skip 2 | read "d" | 
  empty input (mine = JDK)                     ""
      JDK: line null | read -1 | ready false | skip 0 | 
  big read bypasses the buffer (size 4, ask 10) (mine = JDK) "abcdefghijkl"
      JDK: buf 10 "abcdefghij" | 
      the Reader underneath was asked: r0/10=10 
  small read fills the buffer (size 4, ask 3) (mine = JDK) "abcdefghijkl"
      JDK: buf 3 "abc" | buf 1 "d" | 
      the Reader underneath was asked: r0/4=4 R0 
  no bypass while a \n may need skipping (mine = JDK) "abc\r\nefghijkl"
      JDK: line "abc" | buf 3 "efg" | 
      the Reader underneath was asked: r0/4=4 r0/4=4 R0 
  read(buf) goes on only while ready() (mine = JDK) "abcdefghijklmnopqrstuvwxyz"
      JDK: buf 2 "ab" | buf 3 "cde" | buf 4 "fghi" | 
      the Reader underneath was asked: r0/12=2 R0 r0/12=3 R0 r0/12=2 R1 r2/10=2 R0 
  read(buf, 0) returns 0 (mine = JDK)          "abc"
      JDK: buf 0 | 
  reset without mark (mine = JDK)              "abc"
      JDK: IOException: Stream not marked | 
  mark(0) before the first fill: invalid at once (mine = JDK) "abcdefgh"
      JDK: mark | read "a" | IOException: Mark invalid | read "b" | 
  mark(0) inside a full buffer: reset works (mine = JDK) "abcdefgh"
      JDK: read "a" | mark | read "b" | reset | read "b" | 
  mark(2), read 4 in one buffer, reset works (mine = JDK) "abcdefgh"
      JDK: mark | skip 4 | reset | read "a" | 
  mark(2) passed at a refill: invalid (mine = JDK) "abcdefgh"
      JDK: skip 1 | mark | skip 3 | read "e" | IOException: Mark invalid | 
  mark(10) > buffer 4: the buffer grows (mine = JDK) "abcdefghijklmn"
      JDK: mark | skip 9 | reset | line "abcdefghijklmn" | 
  reset restores a pending \n skip (mine = JDK) "a\r\nb"
      JDK: line "a" | mark | read "b" | reset | read "b" | 
  mark(-1) (mine = JDK)                        "abc"
      JDK: IllegalArgumentException: Read-ahead limit < 0 | 
  skip(-1) (mine = JDK)                        "abc"
      JDK: IllegalArgumentException: skip value is negative | 
  anything after close (mine = JDK)            "abc"
      JDK: close | IOException: Stream closed | close | IOException: Stream closed | 
  a Reader that returns 0 is asked again (mine = JDK) "abcd"
      JDK: line "abcd" | 
      the Reader underneath was asked: r0/8=0 r0/8=0 r0/8=4 r0/8=-1 
corners: mine = JDK in 28 of 28

== 3,000 random worlds (texts with \n \r \r\n, buffers of 1-24 or 8,192 chars, pieces of 1-50 chars, 10% zero reads) ==
  calls 62,362, calls to the Reader underneath 109,681; worlds where mine and the JDK differ: 0

== InputStreamReader (UTF-8): bytes in pieces ==
  é in one piece                           bytes C3A9     -> \u00E9                 new String: \u00E9                 same
  é split over 2 reads                     bytes C3A9     -> \u00E9                 new String: \u00E9                 same
  ₹ (3 bytes) one byte at a time           bytes E282B9   -> \u20B9                 new String: \u20B9                 same
  emoji (4 bytes) = 2 chars                bytes F09F9880 -> \uD83D\uDE00           new String: \uD83D\uDE00           same
  a lone continuation byte                 bytes 618062   -> a\uFFFDb               new String: a\uFFFDb               same
  truncated at the end                     bytes 61E282   -> a\uFFFD                new String: a\uFFFD                same
  an overlong 'A' (C1 81)                  bytes C181     -> \uFFFD\uFFFD           new String: \uFFFD\uFFFD           same
  a UTF-16 surrogate in UTF-8 (ED A0 80)   bytes EDA080   -> \uFFFD                 new String: \uFFFD                 same
  byte reads asked for (20,000 bytes, char reads of 50,000): [8192, 8192, 8192, 8192] (4 asks)
  an InputStream that returns 0 bytes: IOException: Underlying input stream returned zero bytes
  the same bytes 61 80 with a strict decoder (what Files.newBufferedReader uses): MalformedInputException: Input length = 1
  read() on an emoji: D83D, then ready() true, then DE00 (the low surrogate was kept back as the 'leftover char')

== 2,000 random byte arrays, each read in random pieces, against new String(bytes, UTF_8) ==
  same as new String: 2,000 of 2,000 (U+FFFD replacement chars in all: 27,734)

planted bugs in MiniBR (worlds that differ from the JDK, of 3,000; corners that differ, of 28):
  MARK_LIMIT_OFF_BY_ONE    worlds  809 (250 only in the calls underneath), corners 2 -> caught
  NO_GROW_FOR_MARK         worlds 1289 (751 only in the calls underneath), corners 1 -> caught
  READ_IGNORES_SKIPLF      worlds  619 (21 only in the calls underneath), corners 2 -> caught
  BYPASS_IGNORES_SKIPLF    worlds  228 (79 only in the calls underneath), corners 1 -> caught
  NO_BYPASS                worlds 1567 (1179 only in the calls underneath), corners 2 -> caught
  NO_READY_LOOP            worlds 1244 (31 only in the calls underneath), corners 1 -> caught
  READLINE_IGNORES_SKIPLF  worlds  564 (2 only in the calls underneath), corners 4 -> caught
  EOF_RETURNS_EMPTY        worlds    9 (0 only in the calls underneath), corners 1 -> caught
  SKIP_IGNORES_SKIPLF      worlds  306 (77 only in the calls underneath), corners 1 -> caught
  RESET_FORGETS_SKIPLF     worlds   38 (1 only in the calls underneath), corners 1 -> caught
10/10 planted bugs caught
```

How to read it:
- **`\r\n split across two fills (buffer 2)`: `"ab"`, `"cd"`, `null`.** Dry run 1: the flag carries the `\r\n` across refills (and across calls).
- **`a final line end gives no empty line`:** `"x\n"` is one line. A file "ending with a newline" doesn't have an empty last line, but `"x\n\n"` has two lines, the second empty.
- **`\n\r is two line ends`:** only `\r\n` is a pair; `\n\r` is a line end then another (an old Acorn/RISC OS convention; from memory).
- **`read() after readLine skips the \n of \r\n`:** `read` returns `b`, not `\n`. Mixing `readLine` and `read` is safe.
- **`ready() eats the pending \n`:** on `"a\r\n"`, after the line `ready()` fills, swallows the `\n`, and then says `false`.
- **`big read bypasses the buffer`:** one call underneath, `r0/10=10`: straight into your array. **`small read fills the buffer`:** `r0/4=4` (a full buffer), and the second read returns only `"d"`, what's left, because `ready()` said no (`R0`).
- **`no bypass while a \n may need skipping`:** the `\r` was the last char of a refill, so the next big read must look at the next char first: it fills (`r0/4=4`), drops the `\n`, and copies.
- **`read(buf) goes on only while ready()`:** the third call got 2, asked `ready()` (`R1`), read 2 more at offset 2 (`r2/10=2`), asked again (`R0`) and stopped with 4 of 12.
- **The mark corners:** `mark(0)` before any fill is dead at the first fill; inside a filled buffer it works until the next refill; `mark(2)` survives reading 4 chars from one buffer; `mark(10)` on a buffer of 4 **grows** the buffer so the 9 chars fit, and `reset` works.
- **`a Reader that returns 0 is asked again`:** `r0/8=0 r0/8=0 r0/8=4`: `fill` loops on 0.
- **Fuzz:** 0 of 3,000 worlds differ, in answers **or** in the 109,681 calls underneath.
- **Decoding:** a split `é` or `₹` decodes exactly as in one piece; a lone continuation byte, a truncated sequence at the end, an overlong `C1 81` and an encoded surrogate `ED A0 80` all become U+FFFD; byte reads ask for 8,192; a zero-byte `InputStream` is an error; `read()` on 😀 returns the high surrogate, says `ready()` (the low one is waiting as the leftover char), then the low one. 2,000 of 2,000 random arrays decode in pieces exactly as in one piece.
- **Planted bugs**, what each one does (worlds that differ, of 3,000):
  - `MARK_LIMIT_OFF_BY_ONE`: `delta > readAheadLimit` instead of `>=` (809).
  - `NO_GROW_FOR_MARK`: never grows the buffer for a big limit (1,289; it would hang, see the top).
  - `READ_IGNORES_SKIPLF`: `read()` returns the `\n` of a `\r\n` (619).
  - `BYPASS_IGNORES_SKIPLF`: bypasses even with a pending `\n` (228).
  - `NO_BYPASS`: always copies through the buffer: the answers are right, but 1,179 worlds differ **only** in the calls underneath (1,567 in all).
  - `NO_READY_LOOP`: one `read1` per `read(char[])` (1,244).
  - `READLINE_IGNORES_SKIPLF`: `\r\n` split across calls gives an extra `""` (564).
  - `EOF_RETURNS_EMPTY`: returns `""` instead of `null` when a refill left only a swallowed `\n` before the end (9: rare, needs `\r` at the end of one refill and `\n` alone in the last).
  - `SKIP_IGNORES_SKIPLF` (306) and `RESET_FORGETS_SKIPLF` (38).

**The independent check** (`java BrLab dump.txt && python3 xcheck.py dump.txt`):

```python
# Independent check of BrLab in Python, on the whole input at once (no buffer, no pieces):
#  L lines: the text's lines by the rule "\r\n, \r or \n ends a line; text after the last end is a line if not empty", then None
#     for ever; must equal what the JDK's BufferedReader.readLine returned with tiny buffers and random pieces.
#  D lines: bytes.decode('utf-8', errors='replace') (Python's own decoder) against what InputStreamReader produced from pieces.
#     Python and Java disagree on one thing: an encoded surrogate, ED followed by A0-BF. Python replaces each byte (ED A0 80 -> 3
#     U+FFFD); Java replaces ED, the A0-BF byte and one more continuation byte if there is one, with a single U+FFFD. The second
#     count applies that one rule (found from the first run's differences, see the lesson) and Python's decoder for the rest.
import sys, re
SUR = re.compile(rb'\xed[\xa0-\xbf][\x80-\xbf]?')
def java_like(by):
    out, last = [], 0
    for m in SUR.finditer(by): out += [by[last:m.start()].decode('utf-8', errors='replace'), '\ufffd']; last = m.end()
    return ''.join(out) + by[last:].decode('utf-8', errors='replace')
def lines(t):
    out, cur, i = [], [], 0
    while i < len(t):
        c = t[i]
        if c in '\r\n':
            out.append(''.join(cur)); cur = []
            if c == '\r' and i + 1 < len(t) and t[i + 1] == '\n': i += 1
        else: cur.append(c)
        i += 1
    if cur: out.append(''.join(cur))
    return out
nl = okl = nd = okd = okj = pat = 0; fffd = 0
for raw in open(sys.argv[1], encoding='utf-8'):
    kind, a, b = (raw.rstrip('\n').split(' ', 2) + [''])[:3]
    if kind == 'L':
        t = bytes.fromhex(a).decode('utf-8'); got = b.split('\x01')[:-1]
        exp = ['line "%s"' % x for x in lines(t)]
        exp += ['line null'] * len(got); nl += 1; okl += got == exp[:len(got)]
    elif kind == 'D':
        s = bytes.fromhex(a).decode('utf-8', errors='replace'); nd += 1; okd += s.encode('utf-16-be').hex() == b; fffd += s.count('\ufffd')
        okj += java_like(bytes.fromhex(a)).encode('utf-16-be').hex() == b; pat += SUR.search(bytes.fromhex(a)) is not None
print(f'readLine worlds {nl}: equal {okl}')
print(f'decoding arrays {nd}: equal to Python errors=replace {okd} (U+FFFD in Python: {fffd}); arrays with an encoded surrogate {pat}')
print(f'decoding arrays {nd}: equal with the encoded-surrogate rule {okj}')
```

```text
readLine worlds 2020: equal 2020
decoding arrays 2000: equal to Python errors=replace 1955 (U+FFFD in Python: 27785); arrays with an encoded surrogate 45
decoding arrays 2000: equal with the encoded-surrogate rule 2000
```

**Java and Python disagree** on one kind of bad UTF-8, and the checker found it: **45** of the 2,000 arrays decoded differently, and those 45 are **exactly** the arrays containing `ED` followed by a byte `A0`–`BF` (the start of an encoded UTF-16 surrogate, which UTF-8 forbids). Java replaces `ED`, that byte and one more continuation byte with **one** U+FFFD; Python replaces **each byte**: `ED A0 80` is 1 U+FFFD in Java and 3 in Python (checked on the box with a separate tiny program and the dump). With that one rule added, all 2,000 agree. The Unicode Standard recommends the "maximal subpart" practice, which as I remember it gives Python's answer, so this looks like a JDK choice to document rather than something to rely on: if two systems must produce identical text from bad bytes, test them against each other.

## 4. Timed: reading a 20 MB file
`BrTimed` writes 400,000 random lines of 20–80 letters (every 10th ends with `\r\n`) to a temporary file and reads it eight ways, best of 3 each. Not JMH; the file is in the page cache after the first run.

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

// Reading a 20 MB text file of 400,000 lines in different ways (best of 3 each). The file is written to a temporary folder and deleted.
public class BrTimed {
    static long sink;
    interface Job { long run(Path p) throws IOException; }
    static void time(String name, Path p, Job j) throws IOException {
        double best = Double.MAX_VALUE; long r = 0;
        for (int i = 0; i < 3; i++) { long t = System.nanoTime(); r = j.run(p); best = Math.min(best, (System.nanoTime() - t) / 1e6); }
        sink += r; System.out.printf("  %-52s %8.1f ms  (result %,d)%n", name, best, r);
    }
    static long lines(Path p, int size) throws IOException {
        long n = 0; try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(p.toFile()), StandardCharsets.UTF_8), size)) { String l; while ((l = br.readLine()) != null) n += l.length(); } return n;
    }
    public static void main(String[] a) throws IOException {
        Path dir = Files.createTempDirectory("brtimed"), p = dir.resolve("lines.txt");
        Random rnd = new Random(42); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 400_000; i++) { int len = 20 + rnd.nextInt(61); for (int k = 0; k < len; k++) sb.append((char) ('a' + rnd.nextInt(26))); sb.append(i % 10 == 0 ? "\r\n" : "\n"); }
        Files.writeString(p, sb, StandardCharsets.UTF_8);
        System.out.printf("file: %,d bytes, 400,000 lines (every 10th ends with \\r\\n)%n", Files.size(p));
        time("BufferedReader.readLine, buffer 8,192", p, q -> lines(q, 8192));
        time("BufferedReader.readLine, buffer 64", p, q -> lines(q, 64));
        time("BufferedReader.readLine, buffer 65,536", p, q -> lines(q, 65536));
        time("Files.readAllLines", p, q -> { long n = 0; for (String l : Files.readAllLines(q)) n += l.length(); return n; });
        time("Files.lines (a lazy stream of lines)", p, q -> { try (var s = Files.lines(q)) { return s.mapToLong(String::length).sum(); } });
        time("BufferedReader.read() one char at a time", p, q -> { long n = 0; try (BufferedReader br = Files.newBufferedReader(q)) { while (br.read() >= 0) n++; } return n; });
        time("BufferedReader.read(char[8192])", p, q -> { long n = 0; char[] b = new char[8192]; int k; try (BufferedReader br = Files.newBufferedReader(q)) { while ((k = br.read(b)) >= 0) n += k; } return n; });
        time("InputStreamReader.read() one char at a time, no BufferedReader", p, q -> { long n = 0; try (Reader r = new InputStreamReader(new FileInputStream(q.toFile()), StandardCharsets.UTF_8)) { while (r.read() >= 0) n++; } return n; });
        Files.delete(p); Files.delete(dir);
    }
}
```

Real output (JDK 21):

```text
file: 20,435,221 bytes, 400,000 lines (every 10th ends with \r\n)
  BufferedReader.readLine, buffer 8,192                    32.5 ms  (result 19,995,221)
  BufferedReader.readLine, buffer 64                       47.9 ms  (result 19,995,221)
  BufferedReader.readLine, buffer 65,536                   26.3 ms  (result 19,995,221)
  Files.readAllLines                                       36.1 ms  (result 19,995,221)
  Files.lines (a lazy stream of lines)                     26.9 ms  (result 19,995,221)
  BufferedReader.read() one char at a time                305.8 ms  (result 20,435,221)
  BufferedReader.read(char[8192])                           4.9 ms  (result 20,435,221)
  InputStreamReader.read() one char at a time, no BufferedReader    644.1 ms  (result 20,435,221)
```

Ranges over 7 runs:

| Way | ms |
|---|---|
| `readLine`, buffer 8,192 | 30–40 |
| `readLine`, buffer 64 | 46–50 |
| `readLine`, buffer 65,536 | 25–28 |
| `Files.readAllLines` | 33–40 |
| `Files.lines` | 26–30 |
| `read()` one char at a time, buffered | 305–322 |
| `read(char[8192])` (the bypass) | 4.6–6.4 |
| `InputStreamReader.read()` one char at a time, unbuffered | 623–674 |

What it shows:
- **Lines cost about the same however you ask:** `readLine`, `readAllLines` and `Files.lines` are all within a factor of two; the work is decoding and making 400,000 `String`s.
- **Buffer size matters little** above a few KB: 64 chars is only somewhat slower because the `InputStreamReader` underneath still reads 8,192 bytes at a time; 65,536 helps a little.
- **One char at a time is about 7 to 11 times slower** than `readLine`, because each `read()` takes the reader's lock; **unbuffered `InputStreamReader.read()` is about twice as slow again**: every call goes through the decoder, two chars at a time, into a fresh `char[2]`.
- **`read(char[8192])` is the fastest**: with a request as big as the buffer, `BufferedReader` passes it straight down, and nothing makes `String`s.

## 5. Patterns in production practice
1. **Read text files with an explicit charset:** `Files.newBufferedReader(path, UTF_8)`, or `new BufferedReader(new InputStreamReader(in, UTF_8))`. The default charset has been UTF-8 since JDK 18 (JEP 400, from memory), but being explicit is free.
2. **Decide what bad bytes should do:** `Files.newBufferedReader`/`readAllLines`/`readString` **throw** (`MalformedInputException`, verified today); `InputStreamReader` with a `Charset` **replaces**. For user uploads, replacing may hide corruption; for logs, throwing may lose a whole file. Pick on purpose: `new InputStreamReader(in, UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT))`.
3. **Big files:** `Files.lines(path)` streams lazily (close it: try-with-resources), `readAllLines` holds every line in memory.
4. **Network input:** `readLine` has **no length limit**: a peer that never sends `\n` makes it grow a `StringBuilder` until memory runs out. Wrap with a limit (count chars, or read into a fixed `char[]`).
5. **`ready()` is not "more data":** don't loop `while (br.ready())` to read a socket; it stops early when data is merely slow. Loop until `readLine()` returns `null`.
6. **Peeking:** `mark(n)` + `read` + `reset()` to sniff a header (a BOM, a magic word); give a limit at least as long as what you'll read.
7. **Don't double-buffer:** `new BufferedReader(Files.newBufferedReader(p))` adds a copy for nothing (the outer one bypasses on big reads, but `readLine` copies).
8. **Thread safety:** each call takes the reader's lock (an internal lock or `synchronized`), so one call is atomic, but two threads calling `readLine` get lines in an undefined interleaving.

## 6. Java built-ins used today, explained
| API | What it does |
|---|---|
| `new BufferedReader(reader)` / `(reader, size)` | a buffer of 8,192 chars / `size` chars; `size <= 0` throws `IllegalArgumentException` |
| `readLine()` | the next line without its terminator, or `null` at the end |
| `read()` / `read(cbuf, off, len)` | one char (or -1) / up to `len` chars (or -1); `len == 0` returns 0 |
| `skip(n)` | skips up to `n` chars, returns how many; negative → `IllegalArgumentException` |
| `ready()` | `true` if a read won't block |
| `mark(limit)` / `reset()` | remember / go back; `IOException("Stream not marked")` or `("Mark invalid")` |
| `lines()` | a lazy `Stream<String>` over `readLine` |
| `new InputStreamReader(in, charset)` | decodes with REPLACE |
| `new InputStreamReader(in, decoder)` | decodes with that decoder's actions (REPORT by default for a fresh `newDecoder()`) |
| `Files.newBufferedReader(p)` | UTF-8, strict decoder |
| `new String(bytes, UTF_8)` | decodes the whole array at once with replacement |
| `HexFormat.of().parseHex("C3A9")` / `formatHex(bytes)` | hex text ↔ bytes (used in the lab) |
| `Objects.checkFromIndexSize(off, len, length)` | the bounds check `read(cbuf, off, len)` uses |

## 7. Common mistakes
1. **Splitting `\r\n` by hand at a buffer edge:** handle `\r` at the end of one chunk and `\n` at the start of the next (the `skipLF` flag).
2. **Thinking `"x\n"` has an empty last line**, or that a missing last newline loses the line (it doesn't).
3. **`mark(n)` with `n` smaller than what you read:** works in tests (one buffer), fails in production (a refill in between).
4. **Calling `mark` before reading anything with a small limit:** dead at the first fill.
5. **Using `ready()` as "end of data".**
6. **Reading one char at a time from an unbuffered `InputStreamReader`:** about twice as slow as through a `BufferedReader`, and 100 times slower than bulk reads (section 4).
7. **Ignoring the charset:** a file in Windows-1252 read as UTF-8 turns `é` (one byte `E9`) into U+FFFD silently with `InputStreamReader`, or throws with `Files.newBufferedReader`.
8. **Expecting Python and Java to replace bad bytes the same way.**
9. **Unbounded `readLine` on untrusted input.**
10. **Closing a `BufferedReader` around `System.in`:** it closes `System.in` too.

## 8. Every-corner checklist
- [ ] `\n`, `\r`, `\r\n` end lines; `\n\r` is two; U+2028 and U+0085 are **not** line ends here.
- [ ] Last line without terminator returned; no empty line after a final terminator; empty input → `null` at once.
- [ ] `\r` at the end of a refill and `\n` at the start of the next: one line end, also across calls, and for `read`, `skip` and `ready`.
- [ ] `read(cbuf, off, 0)` → 0; `len >= buffer size` with no mark and no pending `\n` → bypass.
- [ ] `read(char[])` stops when `ready()` is false, even if `len` isn't reached.
- [ ] `mark` limit checked only at refill; `>=` kills it; a limit above the buffer size grows the buffer.
- [ ] `reset` restores the `skipLF` state; `Stream not marked` vs `Mark invalid`.
- [ ] After `close`, everything throws `Stream closed` except `close` itself.
- [ ] A `Reader` returning 0 is asked again; an `InputStream` returning 0 to `InputStreamReader` is an error.
- [ ] Split multi-byte sequences decode correctly; truncated at the end → U+FFFD; `read()` gives a surrogate pair one char at a time.
- [ ] REPLACE (`InputStreamReader`) vs REPORT (`Files.newBufferedReader`).

## 9. Interview questions with answers
1. **Why wrap a `Reader` in a `BufferedReader`?** Each call to the underlying reader can be a system call and a decode step; the buffer turns thousands of tiny reads into one big one, and adds `readLine`.
2. **How does `readLine` handle `\r\n`?** It stops at either `\r` or `\n`; after `\r` it sets `skipLF`, and the next read of any kind drops a leading `\n`. It never looks ahead, so it doesn't block waiting to see whether a `\n` follows.
3. **What is `mark`'s argument?** The number of chars you may read before `reset` is still guaranteed. The buffer keeps (and if needed grows to hold) the chars since the mark; at a refill after that many, the mark is dropped.
4. **Does a big `read(char[])` copy twice?** No: if the buffer is empty, the request is at least the buffer size, and there's no mark or pending `\n`, it reads straight into your array.
5. **What does `ready()` mean?** That the next read won't block. `false` doesn't mean the end.
6. **What happens with invalid UTF-8?** `InputStreamReader` with a charset replaces with U+FFFD; `Files.newBufferedReader` throws `MalformedInputException`.
7. **How does `InputStreamReader` handle a character split across two `read`s of the stream?** The decoder reports underflow, the leftover bytes are compacted to the front of the 8,192-byte buffer, more bytes are read, and decoding continues.
8. **Why does `InputStreamReader.read()` decode two chars?** So a surrogate pair is produced by the decoder at once; the second char waits as a leftover for the next call.
9. **Is `BufferedReader` thread-safe?** Each method locks, so calls don't corrupt it, but the order of lines between threads is undefined.
10. **`readLine` vs `Scanner.nextLine`?** `readLine` knows only `\n`, `\r`, `\r\n` and returns `null` at the end; `nextLine` also ends lines at U+2028, U+2029 and U+0085, and throws `NoSuchElementException` at the end (Day 115).

## 10. Scenario-based questions
1. **"A Windows file shows an empty line between every line."** Something split on `\n` and then on `\r` separately (or used a reader that treats them separately); `readLine` treats `\r\n` as one end.
2. **"Our protocol parser loses the first byte of the body after the headers."** It peeked with `mark(1)` but read more before `reset`, across a refill; use a limit as long as the longest header block.
3. **"The service ran out of memory reading from a partner's socket."** `readLine` on a stream that never sent `\n`; add a maximum line length.
4. **"The nightly import fails on one file with `MalformedInputException`."** `Files.readAllLines` uses a strict decoder: the file isn't UTF-8 (often Windows-1252). Read it with the right charset, or decide to replace.
5. **"Names from the same CSV look different in our Java and Python services."** Bad bytes were replaced differently (an encoded surrogate: 1 vs 3 U+FFFD); clean the data at the boundary and test both decoders.
6. **"Reading a 2 GB file char by char takes minutes."** Use `read(char[])` with a big array, or `readLine`.

## 11. Practice tasks and quick revision
**Practice:** [Day 116 practice problems](day-116-practice-problems.md): 12 problems (P01–P12) on lines and `\r\n`, `skipLF` across calls, mark and its limit, the bypass rule, `ready`, `skip`, UTF-8 decoding and replacement, surrogate pairs and leftover chars.

**Quick revision:**
- Buffer 8,192 chars; refill asks for all the free space; a 0 from the `Reader` means ask again.
- `readLine`: stop at `\n` or `\r`; after `\r` set `skipLF`; last line returned if not empty; then `null`.
- `read(char[])`: bypass when big and safe; otherwise copy, and go on only while `ready()`.
- `mark(limit)`: checked at refill with `>=`; slide or grow; `reset` restores `skipLF`.
- `InputStreamReader`: 8,192-byte buffer, keep partial sequences, REPLACE with U+FFFD, leftover char for surrogates; `Files.newBufferedReader` is strict.
