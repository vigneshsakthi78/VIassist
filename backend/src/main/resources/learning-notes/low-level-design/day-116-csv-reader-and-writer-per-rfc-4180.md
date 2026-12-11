# Day 116: Design a CSV Reader and Writer per RFC 4180 (a file like `id,name,city` / `2,"Ravi, Jr.",Madurai` is read **one record at a time** by a small **state machine** that knows four places it can be: the start of a field, inside a plain field, inside a quoted field, and just after a closing quote. So commas and line breaks inside quotes stay in the field, `""` inside quotes is one `"`, `\r\n`, `\n` and `\r` all end a record, a blank line is a record with no fields, and a broken file stops with the **line and column** of the mistake. The writer quotes only when needed and still reads back to exactly the same records)

**Goal:**
- Design the CSV layer that every import screen, bank-statement upload, report export and data pipeline needs:
  - **A streaming reader:** `next()` returns one record (a `List<String>`), reading characters through a fixed buffer, so a 10 GB file needs a few KB of memory.
  - **A writer** with minimal quoting: a field is quoted only if it contains a comma, a quote, `\r` or `\n`; quotes inside are doubled; records end with `\r\n`; a record with one empty field is written `""`, so it doesn't turn into a blank line.
  - **A table layer:** the first record is the header; names must be unique and non-empty; every record must have as many fields as the header; blank lines are skipped.
  - **Exact errors:** "end of input inside a quoted field" at the **opening** quote, and "expected , or a line end after a closing quote" at the bad character, both with line and column.
- Get the edge cases right: an empty file, a last empty field (`a,`), `""` vs nothing, `""""` (one quote), a quote in the middle of a plain field (`a"b` is kept as it is), a space before a quote (` "a"` is a plain field), `\r\n` split across two buffer reads, line breaks inside quotes and how they change the line numbers.
- Know what interviewers probe: why `line.split(",")` is wrong, why reading line by line is wrong, the state machine, streaming vs loading the whole file, quoting rules, round-trip testing, and CSV injection.
- Ready for: "Parse a CSV file", "Design a bulk-upload feature", "Write a CSV exporter", "LeetCode-style: split a line with quoted fields", "How would you handle a 10 GB CSV?".

**Run:** `javac CsvLab.java && java CsvLab` on JDK 21 (about 2 s: a 21-line demo, 20,000 random texts and 10,000 random record lists, then 11 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac CsvLab.java CsvTimed.java && java CsvTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- What I say about RFC 4180's exact wording, Excel, Google Sheets, OpenCSV, Apache Commons CSV and Jackson is **from memory**, not checked on the box. Python's `csv` module is the exception: `xcheck.py` really uses it (Python 3.13.5 on the box).
- My reading rules are those of Python's `csv` module in **strict** mode (I checked 9 tricky inputs against it by hand before writing the lab, then all 20,000 random ones with `xcheck.py`).
- `CsvLab` printed the same output on 6 runs (md5 `da8fee27`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **Differential:** 20,000 random texts of up to 24 characters drawn from `a b , " \r \n` space and `é`. Each is read by the streaming reader with a **random buffer of 1 to 8 characters** (so `\r` and `\n` often land in different reads) and by a **second reader** written differently: it holds the whole string, finds closing quotes with `indexOf`, and computes line and column afterwards by counting line ends before the index. Both must give the same records, or the same error at the same line and column.
  - **Round trip:** 10,000 random lists of records (0 to 4 records of 0 to 4 fields, including empty fields and fields made of `, " \r \n` space and `é`). Each is written, read back with a random small buffer, and must give the same records; and writing what the second reader reads must give the same text again.
  - The 21 demo inputs are read three ways (buffer 8,192, buffer 1, whole string), which must agree.
  - **11 planted bugs** must each make something differ.
- **Checked by a separate program:** `java CsvLab FILE` dumps every random text with the Java records (or `ERROR`), and every random record list with the Java text. `xcheck.py` reads each text with Python's `csv.reader(..., strict=True)` and writes each list with `csv.writer`, then compares (for errors, only "error or not").
- **What I changed after a run:**
  - The first demo printed `\r` and `\n` as `\u000d` and `\u000a`, which was hard to read; the printer now writes `\r` and `\n`. It also said "1 fields" in a table error; now "1 field". Nothing else changed.
  - `xcheck.py` agreed on its first run. To make sure it can disagree at all, I ran it with Python's **non-strict** reader: it then accepted all 8,722 texts that strict mode rejects. With the writer set to quote every non-number field, 6,344 of the 10,000 texts differed.
  - Honest weak spots, not fixed:
    - `LAST_EMPTY_FIELD_DROPPED` is never seen by the round trip, because the writer always ends records with `\r\n`; only texts that end right after a comma show it.
    - `WRITER_SINGLE_EMPTY` is caught only by the round trip (a record `[""]` turns into a blank line).

**What you'll be able to do after this:**
- Write a streaming CSV reader as a four-state machine from memory, with exact error positions.
- Write a writer that always reads back to the same records, and explain each quoting rule.
- Test any parser the strong way: a second implementation, random inputs, tiny buffers, round trips and planted bugs.

---

## 1. Words you need today
- **CSV (comma-separated values):** a text format for tables: one **record** (row) per line, **fields** (cells) separated by commas.
- **RFC 4180:** the 2005 document that wrote down the common rules: records end with CRLF, fields may be in double quotes, a quoted field may contain commas, quotes (doubled) and line breaks, and an optional header line (from memory). Many real files break some rule; readers choose how strict to be.
- **Record:** one row: a list of fields. **Field:** one cell, a string.
- **Delimiter:** the character between fields, `,` here. (Some files use `;` or a tab.)
- **Quoted field:** a field that starts with `"`. It ends at a `"` that is not followed by another `"`.
- **Escaped quote:** `""` inside a quoted field means one `"`. `"say ""hi"""` is `say "hi"`.
- **CR, LF, CRLF:** carriage return `\r`, line feed `\n`, and the pair `\r\n` (Windows). All three end a record here; inside quotes they're kept as they are.
- **Blank line:** a line end right at the start of a record. It's a record with **no** fields, `[]`, which is different from a record with one empty field, `[""]`.
- **State machine:** code that is always in one of a few named situations (states) and decides, for each character, what to do and which state comes next.
- **Streaming:** reading a little at a time through a **buffer** (a small array refilled from the file), never holding the whole file.
- **Lookahead (peek):** looking at the next character without taking it. Needed once: after `\r`, to see whether `\n` follows.
- **Strict mode:** rejecting text that breaks the rules (like `"a"b`) instead of guessing.
- **Round trip:** write records to text, read the text back, and get the same records.
- **Minimal quoting:** quote a field only when it must be quoted.
- **Header:** the first record, holding the column names.
- **Ragged row:** a record with a different number of fields from the header.
- **CSV injection (formula injection):** a field like `=HYPERLINK(...)` that a spreadsheet runs as a formula when the file is opened (from memory; section 11).

## 2. Requirements
**Functional:**
- Read records one at a time from any `Reader`; return `null` at the end.
- Handle quoted fields with commas, doubled quotes and line breaks; `\r\n`, `\n`, `\r` as record ends; blank lines as `[]`.
- Report the first error with its line and column, and stop.
- Write records so that reading them back gives exactly the same records.
- Map records to header names, rejecting duplicate or empty names and ragged rows.

**Non-functional:**
- **Memory independent of file size:** one buffer plus the current record.
- **Same result whatever the buffer size,** including a buffer of 1 character.
- **Fast:** about the speed of `line.split(",")`, which is wrong anyway.
- **No silent guessing:** a broken file fails loudly with a position.

**Out of scope:** guessing the delimiter or the encoding, byte order marks (BOM), typed columns (numbers, dates), comments, and other dialects (from memory: Excel in some countries uses `;`).

## 3. Entities and responsibilities
| Class | Job |
|---|---|
| `CsvReader` | owns the buffer, the position (line, column) and the four-state machine; `next()` returns one record |
| `CsvException` | an error with a message, a line and a column |
| `writeRecord` / `writeAll` | minimal quoting, doubled quotes, `\r\n` after each record, `""` for a lone empty field |
| `Table` / `table(text)` | header checks, blank lines skipped, field counts checked, rows as maps |
| `slowRead` | the second reader, only for checking |

## 4. The flow
1. `next()` reads one character. End of input: return `null`. A line end: a blank line, return `[]`.
2. Otherwise run the machine from `START` until a line end or the end of input outside quotes; each comma closes a field.
3. A line end `\r` checks the next character; if it's `\n`, it's taken as part of the same line end.
4. The table layer calls `next()` until `null`, skips `[]`, checks the header and the field counts.
5. The writer turns each record into one line (which may contain line breaks inside quotes).

## 5. APIs
```java
CsvReader r = new CsvReader(reader, 8192);     // any Reader, any buffer size >= 1
List<String> rec = r.next();                    // null at the end; throws CsvException("line L, column C: ...")
String line = writeRecord(List.of("2", "Ravi, Jr.", "Madurai"));   // 2,"Ravi, Jr.",Madurai\r\n
Table t = table(text);                          // t.header(), t.rows(): List<Map<String, String>>
```

## 6. The key design decisions
- **A state machine over characters, not `split`:** a comma inside quotes is not a delimiter, and a line break inside quotes is not a record end. Only a parser that remembers "am I inside quotes?" can tell. `String.split(",")` also **drops trailing empty fields**: on the box, `"a,,".split(",")` gave `[a]` (length 1) and `",".split(",")` gave length 0; `split(",", -1)` keeps them. And `split("|")` splits between every character, because the argument is a regex.
- **Records, not lines:** a reader that first splits the file into lines (`BufferedReader.readLine`) breaks every field with a line break inside quotes.
- **Four states:**

| State | `"` | `,` | `\r` or `\n` | end of input | other |
|---|---|---|---|---|---|
| START | → QUOTED | empty field, stay | empty field, record ends | empty field, record ends | keep it, → UNQUOTED |
| UNQUOTED | keep it (a plain character) | field ends, → START | field ends, record ends | field ends, record ends | keep it |
| QUOTED | → AFTER_QUOTE | keep it | keep it | **error** at the opening quote | keep it |
| AFTER_QUOTE | keep one `"`, → QUOTED | field ends, → START | field ends, record ends | field ends, record ends | **error** here |

- **Strict after a closing quote:** `"a"b` and `"a" ,b` are errors, not `ab` or `a `. Guessing hides broken exports.
- **Lenient inside a plain field:** `a"b` is kept as `a"b`, and a field starting with a space then a quote (` "a"`) is plain text. This is what Python does; RFC 4180 doesn't allow quotes in unquoted fields (from memory), so a stricter reader could reject it.
- **The position is of the character just read:** line and column are updated in `read()`, so errors don't need extra bookkeeping. `\r\n` counts as one line end: the `\n` after a `\r` stays on the same line.
- **The writer is the reader's inverse:** quote when the field has `,` `"` `\r` or `\n`; double the quotes; a lone empty field is written `""`.

## 7. The full program
```java
import java.io.*; import java.util.*; import java.util.regex.*;
// LLD Day 116: a streaming CSV reader and a writer (RFC 4180 rules, read the way Python's csv module reads in strict mode).
public class CsvLab {
    static int BUG = 0;
    static final String[] BUGS = {"", "ESCAPED_QUOTE_DROPPED", "CRLF_TWO_RECORDS", "LAST_EMPTY_FIELD_DROPPED", "TEXT_AFTER_QUOTE_ALLOWED", "EOF_IN_QUOTES_OK",
        "WRITER_NO_DOUBLING", "WRITER_NO_QUOTE_CR", "WRITER_SINGLE_EMPTY", "BUFFER_BOUNDARY", "COL_NOT_RESET", "QUOTE_ANYWHERE"};
    static final class CsvException extends RuntimeException {
        final int line, col;
        CsvException(String msg, int line, int col) { super("line " + line + ", column " + col + ": " + msg); this.line = line; this.col = col; }
    }
    // ---------- the reader: one record per next(), reading characters through a small buffer ----------
    static final class CsvReader {
        private final Reader in; private final char[] buf; private int len, pos;
        private int line = 1, col = 0, prev = -1; private boolean pendingLine;   // the position of the character just read
        private enum S { START, UNQUOTED, QUOTED, AFTER_QUOTE }
        CsvReader(Reader in, int bufSize) { this.in = in; this.buf = new char[bufSize]; }
        private boolean fill() throws IOException { if (pos < len) return true; len = in.read(buf, 0, buf.length); pos = 0; return len > 0; }
        private int peek() throws IOException {
            if (pos < len) return buf[pos];
            if (BUG == 9) return -1;                                            // forgets that the next buffer may start with '\n'
            return fill() ? buf[pos] : -1;
        }
        private int read() throws IOException {
            if (!fill()) return -1;
            int c = buf[pos++];
            if (pendingLine && !(c == '\n' && prev == '\r')) { line++; if (BUG != 10) col = 0; pendingLine = false; }
            col++; if (c == '\r' || c == '\n') pendingLine = true; prev = c;
            return c;
        }
        private void endOfLine(int c) throws IOException { if (c == '\r' && BUG != 2 && peek() == '\n') read(); }   // CR LF is one line end
        List<String> next() throws IOException {
            int c = read(); if (c == -1) return null;
            List<String> rec = new ArrayList<>(); StringBuilder f = new StringBuilder();
            if (c == '\r' || c == '\n') { endOfLine(c); return rec; }            // a blank line: a record with no fields
            S s = S.START; int qLine = 0, qCol = 0;
            while (true) {
                switch (s) {
                    case START -> {
                        if (c == '"') { s = S.QUOTED; qLine = line; qCol = col; }
                        else if (c == ',') rec.add("");
                        else if (c == '\r' || c == '\n') { rec.add(""); endOfLine(c); return rec; }
                        else if (c == -1) { if (BUG != 3) rec.add(""); return rec; }   // "a," ends with an empty field
                        else { f.append((char) c); s = S.UNQUOTED; }
                    }
                    case UNQUOTED -> {
                        if (c == ',') { rec.add(f.toString()); f.setLength(0); s = S.START; }
                        else if (c == '\r' || c == '\n') { rec.add(f.toString()); endOfLine(c); return rec; }
                        else if (c == -1) { rec.add(f.toString()); return rec; }
                        else if (c == '"' && BUG == 11) { s = S.QUOTED; qLine = line; qCol = col; }
                        else f.append((char) c);                               // a quote inside an unquoted field is just a character
                    }
                    case QUOTED -> {
                        if (c == '"') s = S.AFTER_QUOTE;
                        else if (c == -1) { if (BUG == 5) { rec.add(f.toString()); return rec; } throw new CsvException("end of input inside a quoted field", qLine, qCol); }
                        else f.append((char) c);                               // commas and line breaks are kept
                    }
                    case AFTER_QUOTE -> {
                        if (c == '"') { if (BUG != 1) f.append('"'); s = S.QUOTED; }   // "" inside quotes is one quote
                        else if (c == ',') { rec.add(f.toString()); f.setLength(0); s = S.START; }
                        else if (c == '\r' || c == '\n') { rec.add(f.toString()); endOfLine(c); return rec; }
                        else if (c == -1) { rec.add(f.toString()); return rec; }
                        else if (BUG == 4) { f.append((char) c); s = S.UNQUOTED; }
                        else throw new CsvException("expected , or a line end after a closing quote, found " + show(c), line, col);
                    }
                }
                c = read();
            }
        }
    }
    static List<List<String>> readAll(String text, int bufSize) {
        try { CsvReader r = new CsvReader(new StringReader(text), bufSize); List<List<String>> out = new ArrayList<>(); List<String> x; while ((x = r.next()) != null) out.add(x); return out; }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
    // ---------- the writer: quote only when needed ----------
    static String writeRecord(List<String> rec) {
        if (rec.size() == 1 && rec.get(0).isEmpty() && BUG != 8) return "\"\"\r\n";   // else [""] would read back as []
        StringJoiner j = new StringJoiner(",", "", "\r\n");
        for (String f : rec) {
            boolean q = f.indexOf(',') >= 0 || f.indexOf('"') >= 0 || f.indexOf('\n') >= 0 || (BUG != 7 && f.indexOf('\r') >= 0);
            j.add(q ? "\"" + (BUG == 6 ? f : f.replace("\"", "\"\"")) + "\"" : f);
        }
        return j.toString();
    }
    static String writeAll(List<List<String>> recs) { StringBuilder sb = new StringBuilder(); for (List<String> r : recs) sb.append(writeRecord(r)); return sb.toString(); }
    // ---------- a table: the first record names the columns ----------
    record Table(List<String> header, List<Map<String, String>> rows) {}
    static Table table(String text) {
        List<List<String>> all = readAll(text, 8192); List<String> header = null; List<Map<String, String>> rows = new ArrayList<>(); int n = 0;
        for (List<String> r : all) {
            if (r.isEmpty()) continue;                                         // blank lines are skipped
            n++;
            if (header == null) {
                Set<String> seen = new HashSet<>();
                for (String h : r) { if (h.isEmpty()) throw new IllegalArgumentException("header: an empty column name"); if (!seen.add(h)) throw new IllegalArgumentException("header: duplicate column " + h); }
                header = r; continue;
            }
            if (r.size() != header.size()) throw new IllegalArgumentException("record " + n + " has " + r.size() + (r.size() == 1 ? " field" : " fields") + ", the header has " + header.size());
            Map<String, String> m = new LinkedHashMap<>(); for (int i = 0; i < r.size(); i++) m.put(header.get(i), r.get(i)); rows.add(m);
        }
        if (header == null) throw new IllegalArgumentException("no header");
        return new Table(header, rows);
    }
    // ---------- the second reader, for checking: the whole text at once, by index, positions computed afterwards ----------
    static List<List<String>> slowRead(String t) {
        List<List<String>> out = new ArrayList<>(); int i = 0, n = t.length();
        while (i < n) {
            List<String> rec = new ArrayList<>();
            if (isEol(t.charAt(i))) { out.add(rec); i = skipEol(t, i); continue; }
            while (true) {                                                      // one field per turn
                if (i < n && t.charAt(i) == '"') {
                    int open = i; StringBuilder f = new StringBuilder(); i++;
                    while (true) {
                        int q = t.indexOf('"', i);
                        if (q < 0) throw at(t, open, "end of input inside a quoted field");
                        f.append(t, i, q);
                        if (q + 1 < n && t.charAt(q + 1) == '"') { f.append('"'); i = q + 2; } else { i = q + 1; break; }
                    }
                    rec.add(f.toString());
                    if (i < n && t.charAt(i) != ',' && !isEol(t.charAt(i))) throw at(t, i, "expected , or a line end after a closing quote, found " + show(t.charAt(i)));
                } else {
                    int j = i; while (j < n && t.charAt(j) != ',' && !isEol(t.charAt(j))) j++;
                    rec.add(t.substring(i, j)); i = j;
                }
                if (i < n && t.charAt(i) == ',') { i++; continue; }            // another field follows, possibly empty at the end
                break;
            }
            out.add(rec); if (i < n) i = skipEol(t, i);
        }
        return out;
    }
    static boolean isEol(char c) { return c == '\r' || c == '\n'; }
    static int skipEol(String t, int i) { return t.charAt(i) == '\r' && i + 1 < t.length() && t.charAt(i + 1) == '\n' ? i + 2 : i + 1; }
    static CsvException at(String t, int idx, String msg) {                     // line and column of an index: count line ends before it
        int line = 1, start = 0;
        for (int k = 0; k < idx; k++) { char c = t.charAt(k); if (c == '\n' || (c == '\r' && !(k + 1 < t.length() && t.charAt(k + 1) == '\n'))) { line++; start = k + 1; } }
        return new CsvException(msg, line, idx - start + 1);
    }
    static String show(int c) { return c == '\r' ? "\\r" : c == '\n' ? "\\n" : c == ' ' ? "a space" : "'" + (char) c + "'"; }
    static String esc(String s) {                                              // a JSON string, for printing and for the dump
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) { if (c == '"' || c == '\\') b.append('\\').append(c); else if (c == '\r') b.append("\\r"); else if (c == '\n') b.append("\\n"); else if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
        return b.append('"').toString();
    }
    static String show(List<List<String>> recs) { StringJoiner j = new StringJoiner(", ", "[", "]"); for (List<String> r : recs) { StringJoiner k = new StringJoiner(", ", "[", "]"); for (String f : r) k.add(esc(f)); j.add(k.toString()); } return j.toString(); }
    static String result(String text, int buf) { try { return show(readAll(text, buf)); } catch (CsvException e) { return "error: " + e.getMessage(); } }
    static String slowResult(String text) { try { return show(slowRead(text)); } catch (CsvException e) { return "error: " + e.getMessage(); } }
    // ---------- random inputs ----------
    static final String ALPHA = "ab,\"\r\n é";
    static String randomText(Random r) {
        StringBuilder b = new StringBuilder(); int n = r.nextInt(25);
        for (int i = 0; i < n; i++) { int k = r.nextInt(100); b.append(k < 30 ? 'a' : k < 40 ? 'b' : k < 58 ? ',' : k < 76 ? '"' : k < 83 ? '\r' : k < 92 ? '\n' : k < 97 ? ' ' : 'é'); }
        return b.toString();
    }
    static List<List<String>> randomRecords(Random r) {
        List<List<String>> recs = new ArrayList<>(); int n = r.nextInt(5);
        for (int i = 0; i < n; i++) {
            List<String> rec = new ArrayList<>(); int m = r.nextInt(5);
            for (int j = 0; j < m; j++) { StringBuilder f = new StringBuilder(); int len = r.nextInt(5) == 0 ? 0 : r.nextInt(6); for (int k = 0; k < len; k++) f.append(ALPHA.charAt(r.nextInt(ALPHA.length()))); rec.add(f.toString()); }
            recs.add(rec);
        }
        return recs;
    }
    static final String[] DEMO = {"a,b,c\r\nd,e,f\r\n", "a,b\nc,d", "a,b\rc,d", "", "\r\n", "a\r\n\r\nb", ",", "a,", "\"\"", "\"a,b\",c", "\"say \"\"hi\"\"\",x",
        "\"line1\r\nline2\",x\r\ny", "a\"b,c", " \"a\",b", "\"a\" ,b", "\"a\"b", "\"abc", "x\r\n\"ab\nc", "a,\"b\"\"", "\"\"\"\"", "é,ü\r\n"};
    static int[] run(PrintStream out, boolean print, PrintWriter dump) {
        int demoBad = 0, fuzzBad = 0, rtBad = 0, ok = 0, err = 0, rtN = 0;
        for (String t : DEMO) {
            String a = result(t, 8192), b = slowResult(t), c = result(t, 1); if (!a.equals(b) || !a.equals(c)) demoBad++;
            if (print) out.printf("  %-28s %s%n", esc(t), a);
        }
        Random R = new Random(116);
        for (int i = 0; i < 20_000; i++) {
            String t = randomText(R); int buf = 1 + R.nextInt(8);
            String a = result(t, buf), b = slowResult(t); if (!a.equals(b)) fuzzBad++;
            if (a.startsWith("error")) err++; else ok++;
            if (dump != null) dump.println("R " + esc(t) + " " + (a.startsWith("error") ? "ERROR" : a));
        }
        for (int i = 0; i < 10_000; i++) {
            List<List<String>> recs = randomRecords(R); String w = writeAll(recs); rtN++;
            boolean good; try { good = readAll(w, 1 + R.nextInt(8)).equals(recs) && writeAll(slowRead(w)).equals(w); } catch (CsvException e) { good = false; }
            if (!good) rtBad++;
            if (dump != null) dump.println("W " + show(recs) + " " + esc(w));
        }
        if (print) out.printf("fuzz: 20,000 random texts with buffers of 1 to 8 chars (%,d read fine, %,d errors); streaming reader and whole-string reader differ on %d%n" +
            "round trip: %,d random record lists written then read back (and rewritten): %d differ%n", ok, err, fuzzBad, rtN, rtBad);
        return new int[]{demoBad, fuzzBad, rtBad};
    }
    public static void main(String[] args) throws Exception {
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        System.out.println("demo (input as a JSON string, then the records, or the error):");
        int[] r = run(System.out, true, dump); if (dump != null) dump.close();
        System.out.println("demo lines where the three readings (buffer 8192, buffer 1, whole string) differ: " + r[0]);
        System.out.println("writing: " + esc(writeAll(List.of(List.of(""), List.of(), List.of("a b", " x"), List.of("q\"", "c,d"), List.of("1\r2"), List.of("", "")))));
        System.out.println("table:");
        String csv = "id,name,city\r\n1,Kavya,Chennai\r\n\r\n2,\"Ravi, Jr.\",\"Madurai\"\r\n";
        Table tb = table(csv); System.out.println("  " + tb.header() + " " + tb.rows());
        for (String bad : new String[]{"id,name,id\r\n1,a,b", "id,,x\r\n", "id,name\r\n1,a\r\n2\r\n", "\r\n\r\n"}) {
            try { table(bad); System.out.println("  " + esc(bad) + " -> accepted?!"); } catch (IllegalArgumentException e) { System.out.println("  " + esc(bad) + " -> " + e.getMessage()); }
        }
        System.out.println("planted bugs (demo lines / fuzz texts / round trips that differ):");
        int caught = 0;
        for (int b = 1; b < BUGS.length; b++) {
            BUG = b; int[] x; try { x = run(new PrintStream(OutputStream.nullOutputStream()), false, null); } finally { BUG = 0; }
            boolean c = x[0] + x[1] + x[2] > 0; caught += c ? 1 : 0;
            System.out.printf("  %-26s %3d / %5d / %5d  -> %s%n", BUGS[b], x[0], x[1], x[2], c ? "caught" : "MISSED");
        }
        System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
demo (input as a JSON string, then the records, or the error):
  "a,b,c\r\nd,e,f\r\n"         [["a", "b", "c"], ["d", "e", "f"]]
  "a,b\nc,d"                   [["a", "b"], ["c", "d"]]
  "a,b\rc,d"                   [["a", "b"], ["c", "d"]]
  ""                           []
  "\r\n"                       [[]]
  "a\r\n\r\nb"                 [["a"], [], ["b"]]
  ","                          [["", ""]]
  "a,"                         [["a", ""]]
  "\"\""                       [[""]]
  "\"a,b\",c"                  [["a,b", "c"]]
  "\"say \"\"hi\"\"\",x"       [["say \"hi\"", "x"]]
  "\"line1\r\nline2\",x\r\ny"  [["line1\r\nline2", "x"], ["y"]]
  "a\"b,c"                     [["a\"b", "c"]]
  " \"a\",b"                   [[" \"a\"", "b"]]
  "\"a\" ,b"                   error: line 1, column 4: expected , or a line end after a closing quote, found a space
  "\"a\"b"                     error: line 1, column 4: expected , or a line end after a closing quote, found 'b'
  "\"abc"                      error: line 1, column 1: end of input inside a quoted field
  "x\r\n\"ab\nc"               error: line 2, column 1: end of input inside a quoted field
  "a,\"b\"\""                  error: line 1, column 3: end of input inside a quoted field
  "\"\"\"\""                   [["\""]]
  "\u00e9,\u00fc\r\n"          [["\u00e9", "\u00fc"]]
fuzz: 20,000 random texts with buffers of 1 to 8 chars (11,278 read fine, 8,722 errors); streaming reader and whole-string reader differ on 0
round trip: 10,000 random record lists written then read back (and rewritten): 0 differ
demo lines where the three readings (buffer 8192, buffer 1, whole string) differ: 0
writing: "\"\"\r\n\r\na b, x\r\n\"q\"\"\",\"c,d\"\r\n\"1\r2\"\r\n,\r\n"
table:
  [id, name, city] [{id=1, name=Kavya, city=Chennai}, {id=2, name=Ravi, Jr., city=Madurai}]
  "id,name,id\r\n1,a,b" -> header: duplicate column id
  "id,,x\r\n" -> header: an empty column name
  "id,name\r\n1,a\r\n2\r\n" -> record 3 has 1 field, the header has 2
  "\r\n\r\n" -> no header
planted bugs (demo lines / fuzz texts / round trips that differ):
  ESCAPED_QUOTE_DROPPED        2 /   305 /  4941  -> caught
  CRLF_TWO_RECORDS             5 /   588 /  8067  -> caught
  LAST_EMPTY_FIELD_DROPPED     2 /  1975 /     0  -> caught
  TEXT_AFTER_QUOTE_ALLOWED     2 /  4317 /     0  -> caught
  EOF_IN_QUOTES_OK             3 /  4405 /     0  -> caught
  WRITER_NO_DOUBLING           0 /     0 /  4941  -> caught
  WRITER_NO_QUOTE_CR           0 /     0 /  2322  -> caught
  WRITER_SINGLE_EMPTY          0 /     0 /  1271  -> caught
  BUFFER_BOUNDARY              5 /   193 /  4007  -> caught
  COL_NOT_RESET                1 /  5743 /     0  -> caught
  QUOTE_ANYWHERE               2 /  7451 /     0  -> caught
11/11 planted bugs caught
```

**The independent Python check** (`xcheck.py`, run on the dump of 20,000 texts and 10,000 record lists) uses Python's own `csv` module:

```python
# Python's own csv module (strict mode) as a third reader and a second writer, on everything CsvLab dumped.
import csv, io, json, sys
rd = wr = rbad = wbad = rerr = 0
for line in open(sys.argv[1], encoding='utf-8'):
    kind, rest = line.rstrip('\n').split(' ', 1)
    dec = json.JSONDecoder(); text, end = dec.raw_decode(rest); java = rest[end + 1:]
    if kind == 'R':
        rd += 1
        try: py = json.dumps(list(csv.reader(io.StringIO(text, newline=''), strict=True)), separators=(', ', ': '), ensure_ascii=True)
        except csv.Error: py = 'ERROR'; rerr += 1
        jv = 'ERROR' if java == 'ERROR' else json.dumps(json.loads(java), separators=(', ', ': '), ensure_ascii=True)
        rbad += py != jv
    else:
        wr += 1; recs = text; out = json.loads(java); s = io.StringIO(); w = csv.writer(s)
        for r in recs: w.writerow(r)
        wbad += s.getvalue() != out
print(f'reader: {rd:,} texts ({rerr:,} rejected by Python), Python differs on {rbad}; writer: {wr:,} record lists, Python writes different text for {wbad}')
```

```text
reader: 20,000 texts (8,722 rejected by Python), Python differs on 0; writer: 10,000 record lists, Python writes different text for 0
```

## 8. How the built-in pieces work inside
- **`Reader.read(char[], off, len)`** returns how many characters it put in the array, which can be **fewer** than asked, or `-1` at the end. The reader refills only when the buffer is used up. `peek()` must refill too: the `BUFFER_BOUNDARY` bug returned "end" when `\r` was the last character of a buffer, so `\r\n` became two line ends (caught on 193 texts and 4,007 round trips, with buffers of 1 to 8).
- **`StringReader`** reads from a `String`; a `FileReader` or `InputStreamReader(in, UTF_8)` reads a file the same way. Choose the charset explicitly (from memory: Excel often writes Windows-1252 or UTF-8 with a BOM).
- **`StringBuilder.setLength(0)`** empties the field buffer and keeps its capacity, so no new builder per field.
- **`String.indexOf(char)`** is a simple scan, used by the writer (four scans per field) and by the second reader to jump to the next quote.
- **`String.replace("\"", "\"\"")`** replaces literal text (no regex), every occurrence. `replaceAll` would read its first argument as a regex.
- **`String.split(regex)`** drops trailing empty strings (checked above); `split(regex, -1)` keeps them.
- **`Pattern` / `Matcher.lookingAt`** (used in `CsvTimed`): matches at the region's start; `region` moves the start without copying.
- **`List.equals`** compares element by element, so the round trip compares records with one call.

## 9. Dry run: the demo
**Reading `"say ""hi""",x`:**
1. `"` in START → QUOTED (opening quote at column 1).
2. `say ` → kept. `"` → AFTER_QUOTE. Next `"` → keep one `"`, back to QUOTED.
3. `hi` kept; `""` again → one `"`. Then `"` → AFTER_QUOTE; `,` → the field `say "hi"` ends, → START.
4. `x` → UNQUOTED; end of input → the field `x` ends. Record: `["say \"hi\"", "x"]`.

**Reading `x\r\n"ab\nc`:** record `["x"]`; then `"` at line 2, column 1 opens a quoted field; `ab\nc` is kept (the line counter moves to 3 inside the field); end of input inside quotes → **error at line 2, column 1**, the opening quote. Pointing at the opening quote is what helps a person find the mistake; the end of the file could be thousands of lines later.

**The other demo lines:**
- `""` is `[""]`, an empty input is no records, `\r\n` alone is `[[]]`.
- `a,` is `["a", ""]` and `,` is `["", ""]`.
- `""""` is `["\""]`.
- `"a" ,b` fails at column 4 (the space).
- The writer's line shows `[""]` written as `""` and `[]` as an empty line; ` x` is not quoted (spaces don't need quotes); `q"` and `c,d` and `1\r2` are quoted.

**The planted bugs and what caught them:**
- `ESCAPED_QUOTE_DROPPED`: `""` read as nothing.
- `CRLF_TWO_RECORDS`: `\r\n` read as two line ends (an extra blank record).
- `LAST_EMPTY_FIELD_DROPPED`: `a,` at the end of the input read as `["a"]`.
- `TEXT_AFTER_QUOTE_ALLOWED`: `"a"b` accepted as `ab`.
- `EOF_IN_QUOTES_OK`: a missing closing quote accepted.
- `WRITER_NO_DOUBLING`: quotes not doubled when writing.
- `WRITER_NO_QUOTE_CR`: a field containing only `\r` as its line break not quoted.
- `WRITER_SINGLE_EMPTY`: `[""]` written as a blank line.
- `BUFFER_BOUNDARY`: section 8.
- `COL_NOT_RESET`: the column not reset at a new line (only error messages change: 5,743 texts).
- `QUOTE_ANYWHERE`: a quote in the middle of a plain field opens a quoted part.

## 10. Sizes and speed, measured
```java
import java.io.*; import java.util.*; import java.util.regex.*;
// Reading 200,000 rows three ways: the streaming state machine, String.split(",") per line (wrong for quoted commas), and a regex per line.
public class CsvTimed {
    public static void main(String[] args) throws Exception {
        Random R = new Random(1160); StringBuilder sb = new StringBuilder(); int rows = 200_000, quoted = 0;
        String[] cities = {"Chennai", "Madurai", "Coimbatore", "\"Salem, TN\"", "\"Trichy \"\"Rock Fort\"\"\""};
        for (int i = 0; i < rows; i++) { String c = cities[R.nextInt(cities.length)]; if (c.startsWith("\"")) quoted++; sb.append(i).append(",name").append(R.nextInt(1000)).append(',').append(c).append(',').append(R.nextInt(100000)).append(",ok\r\n"); }
        String text = sb.toString(); double mb = text.length() / 1e6;
        Pattern P = Pattern.compile("\"((?:[^\"]|\"\")*)\"|([^,\"]*)");
        long sink = 0; double[] best = {1e18, 1e18, 1e18, 1e18}; int splitWrong = 0, regexRows = 0, smRows = 0;
        for (int round = 0; round < 7; round++) {
            long t0 = System.nanoTime(); CsvLab.CsvReader r = new CsvLab.CsvReader(new StringReader(text), 8192); List<String> x; int n = 0;
            while ((x = r.next()) != null) { n++; sink += x.get(3).length(); } smRows = n;
            long t1 = System.nanoTime(); int wrong = 0;
            for (String line : text.split("\r\n")) { String[] f = line.split(","); if (f.length != 5) wrong++; sink += f[2].length(); }
            splitWrong = wrong;
            long t2 = System.nanoTime(); int rr = 0;
            for (String line : text.split("\r\n")) {
                Matcher m = P.matcher(line); int pos = 0; List<String> f = new ArrayList<>();
                while (true) { m.region(pos, line.length()); if (!m.lookingAt()) break; f.add(m.group(1) != null ? m.group(1).replace("\"\"", "\"") : m.group(2)); pos = m.end();
                    if (pos < line.length() && line.charAt(pos) == ',') pos++; else break; }
                rr++; sink += f.get(3).length();
            }
            regexRows = rr;
            long t3 = System.nanoTime(); StringBuilder out = new StringBuilder(text.length() + 1024);
            for (int i = 0; i < rows; i++) out.append(CsvLab.writeRecord(List.of(String.valueOf(i), "name", i % 5 == 3 ? "Salem, TN" : "Chennai", "42", "ok")));
            long t4 = System.nanoTime(); sink += out.length();
            if (round >= 2) { best[0] = Math.min(best[0], (t1 - t0) / (double) rows); best[1] = Math.min(best[1], (t2 - t1) / (double) rows); best[2] = Math.min(best[2], (t3 - t2) / (double) rows); best[3] = Math.min(best[3], (t4 - t3) / (double) rows); }
        }
        System.out.printf("input: %,d rows, %.1f MB, %,d with a quoted field%n", rows, mb, quoted);
        System.out.printf("state machine: %.0f ns a row (%.0f MB/s), %,d rows%n", best[0], mb / (best[0] * rows / 1e9), smRows);
        System.out.printf("split(\",\"): %.0f ns a row, %,d rows split into the wrong number of fields%n", best[1], splitWrong);
        System.out.printf("regex per line: %.0f ns a row, %,d rows%n", best[2], regexRows);
        System.out.printf("writer: %.0f ns a row%n(best of 5 rounds after 2 warm-ups; sink %d)%n", best[3], sink % 7);
    }
}
```

Real output (JDK 21):

```text
input: 200,000 rows, 7.3 MB, 80,087 with a quoted field
state machine: 228 ns a row (161 MB/s), 200,000 rows
split(","): 210 ns a row, 40,032 rows split into the wrong number of fields
regex per line: 590 ns a row, 200,000 rows
writer: 111 ns a row
(best of 5 rounds after 2 warm-ups; sink 0)
```

Over 7 runs (6 plus the pasted one), per row of 5 fields (about 37 bytes):
- **The state machine:** 211–231 ns a row, 159–174 MB/s, one character at a time through an 8 KB buffer.
- **`split(",")` per line:** 196–237 ns, about the same speed, and **wrong** on all 40,032 rows with `"Salem, TN"` (6 fields instead of 5). It also keeps the quotes in `"Trichy ""Rock Fort"""`. Being fast doesn't help when the answer is wrong.
- **A regex per line:** 492–590 ns, slower than the machine, and it still can't handle line breaks inside quotes because it works on lines.
- **The writer:** 111–116 ns a row.
- **At this speed,** a 10 GB file takes about a minute to read on one core. The disk or the network is usually the limit.

## 11. Extensibility: likely follow-ups
- **Another delimiter or quote character:** make them constructor parameters (`;`, tab, `'`); the machine doesn't change.
- **A BOM at the start** (`\uFEFF`): skip it before the first record (from memory, Excel's "CSV UTF-8" adds one).
- **Typed columns:** a schema per header name (`int`, `date`, `money`) applied after reading, with errors that name the row and the column.
- **Bad rows without stopping:** in a bulk upload, collect errors per row (up to a limit) and report them all, but only for field-count and type errors; a broken quote makes the rest of the file unreliable, so stop there.
- **CSV injection:** when **writing** for spreadsheets, a field starting with `=`, `+`, `-` or `@` can run as a formula; prefix it with `'` or refuse it (from memory, the OWASP advice).
- **Very long fields:** limit the field length (Python's default is 131,072 characters, from memory) so a missing quote can't make one field eat the whole file into memory.
- **Parallel reading:** you can't start reading in the middle of a file, because you don't know whether you're inside quotes. Split files on the writer's side, or do a first quick pass that counts quotes.

## 12. Common mistakes
1. **`line.split(",")`**: wrong for quoted commas; drops trailing empty fields.
2. **Reading lines first** (`readLine`), so line breaks inside quotes split records.
3. **Treating `\r\n` as two line ends** (`CRLF_TWO_RECORDS`), or only accepting `\n`.
4. **Forgetting `""` inside quotes** (`ESCAPED_QUOTE_DROPPED`).
5. **Losing the last empty field** (`LAST_EMPTY_FIELD_DROPPED`).
6. **Accepting text after a closing quote** (`TEXT_AFTER_QUOTE_ALLOWED`) or a missing closing quote (`EOF_IN_QUOTES_OK`).
7. **A writer that doesn't double quotes or doesn't quote `\r`** (`WRITER_NO_DOUBLING`, `WRITER_NO_QUOTE_CR`).
8. **Writing `[""]` as an empty line** (`WRITER_SINGLE_EMPTY`).
9. **A `peek` that doesn't refill the buffer** (`BUFFER_BOUNDARY`): test with a buffer of 1.
10. **Error positions that drift** (`COL_NOT_RESET`), or that point at the end of the file instead of the opening quote.
11. **Loading the whole file** into a `String` for a 10 GB upload.

## 13. Every-corner checklist
- [ ] Empty input → no records; `\r\n` → `[[]]`; trailing line end → no extra record.
- [ ] `,` → `["", ""]`; `a,` → `["a", ""]`; `""` → `[""]`; `""""` → `["\""]`.
- [ ] `\r\n`, `\n`, `\r` all end records; inside quotes they're kept.
- [ ] `a"b` kept; ` "a"` plain; `"a"b` and `"a" ,b` errors at the bad character.
- [ ] Missing closing quote: error at the opening quote's line and column.
- [ ] Same records for buffers of 1, 2, … and 8,192.
- [ ] Writer: quote for `,` `"` `\r` `\n`; double quotes; `[""]` → `""`; `[]` → an empty line; round trip exact.
- [ ] Table: unique non-empty header names, blank lines skipped, every row the header's width.

## 14. Interview questions with answers
1. **Why not `split(",")`?** Quoted fields can contain commas and line breaks; `split` also drops trailing empty fields and takes a regex.
2. **What are the states?** START, UNQUOTED, QUOTED, AFTER_QUOTE; the table in section 6 is the whole algorithm.
3. **How do you read a 10 GB file?** Stream: a fixed buffer, one record at a time, nothing else kept. Memory is the buffer plus the longest record.
4. **How is `""` handled?** In AFTER_QUOTE, another `"` means one literal quote and back to QUOTED.
5. **When does the writer quote?** When the field contains the delimiter, a quote, `\r` or `\n`; quotes are doubled. A record that is a single empty field is written `""`.
6. **What's the difference between `[]` and `[""]`?** A blank line has no fields; a single empty field must be written `""` so it reads back the same.
7. **Where do you report a missing closing quote?** At the opening quote, with line and column; that's where the mistake starts.
8. **How do you test a parser?** A second implementation written differently, random inputs from a small alphabet of tricky characters, tiny buffers, round trips, a reference library (Python's `csv`), and planted bugs.
9. **Can you parse a CSV file in parallel?** Not by cutting at arbitrary bytes: you don't know whether a cut is inside quotes. Split at the source, or scan quotes first.
10. **What is CSV injection?** A cell like `=HYPERLINK(...)` runs as a formula in a spreadsheet; neutralise it when writing files people will open in Excel.

## 15. Scenario-based questions
1. **"Customer addresses with commas shifted every column after them."** A `split(",")` reader; replace it with the state machine and add a test with `"Salem, TN"`.
2. **"Some uploads have one extra empty row between every row."** `\r\n` read as two line ends; or the file has `\r\r\n` (from memory, a known Windows double-conversion problem), which really is a blank line in between.
3. **"An upload of 2 million rows ran out of memory."** The whole file was read into a `String` or into a list of records; stream and process record by record.
4. **"Error says line 98,000, but the mistake is on line 12."** A missing closing quote reported at the end; report the opening quote's position.
5. **"After export and re-import, a comment column lost its quotes."** The writer didn't double quotes; add the round-trip test.
6. **"Finance opens our export and Excel shows numbers as dates and runs a formula."** Typing in Excel isn't a CSV problem (from memory, Excel guesses types); offer an XLSX export, and neutralise fields that start with `=`, `+`, `-` or `@`.

## 16. Quick revision
- Four states: START, UNQUOTED, QUOTED, AFTER_QUOTE.
- In quotes, everything is kept except `"`; `""` is one quote; after the closing quote only `,`, a line end or the end is allowed.
- `\r\n` is one line end; peek must refill the buffer.
- Blank line = `[]`; `a,` ends with an empty field; empty input = no records.
- Writer: quote for `,` `"` `\r` `\n`; double quotes; `[""]` → `""`.
- Test with tiny buffers, a second reader, round trips and Python's `csv`.

**Practice:** [day-116-practice-problems.md](day-116-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: splitting one line with quotes, the writer's quoting rules, error line and column, the header and ragged rows, re-quoting for another delimiter, and a column total streamed from a big file.
