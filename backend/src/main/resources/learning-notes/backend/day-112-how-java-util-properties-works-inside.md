# Backend Day 112: How `java.util.Properties` Works Inside (a `.properties` file is read in three steps: the text is cut into **logical lines** (comments and blank lines dropped, a line ending in an odd number of backslashes joined to the next), each logical line is split into a **key** and a **value** at the first unescaped `=`, `:` or space, and **escapes** like `\t` and `\u00e9` are turned into characters; `store` does the reverse, sorted by key; underneath, a `Properties` is a `Hashtable` of `Object`s with a chain of **defaults** behind it)

**Goal:**
- Read any `.properties` file by hand exactly as `Properties.load` does: where a comment starts, when a line continues, where the key ends, what the value keeps (trailing spaces!) and what each escape means.
- Write it back the way `store` does: which characters get a backslash, why a key's spaces are escaped and a value's only at the start, and why `store(OutputStream)` writes `\u00E9` while `store(Writer)` writes `é`.
- Know the API traps: `getProperty` vs `get` with defaults and with non-`String` values, `size()` and `keySet()` ignoring defaults, the ISO-8859-1 trap of `load(InputStream)`, `list()` cutting values at 40 characters, hash order instead of file order, and the date comment that makes every stored file different (and `-Djava.properties.date` that fixes it).
- Know the costs on this box: about 189–203 µs to load a 1,000-entry file, 7.7–18.7 ns for a `getProperty` found at once.
- Ready for: "Why does my value have a trailing space?", "Why is `café` read as `cafÃ©`?", "Why does `getProperty` return null when `get` doesn't?", "Why did the build produce a different file every time?", "How do I write a multi-line value?".

**Run:** `javac PropsLab.java && java PropsLab` on JDK 21 (about 3 seconds: a demo file, 20,000 random files read by `Properties.load` and by my loader, 20,000 random maps stored and loaded back, the encoding trap, the API corners including a child JVM, and 10 planted bugs). `java PropsLab DIR` also writes the files, the maps and every bug's results for `xcheck.py`. The timed part reuses the lab's loader: `javac PropsLab.java PropsTimed.java && java PropsTimed` (about 3 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** the `Properties.load(Reader)` and `store(Writer, String)` Javadoc and the class's source as I remember them, **not opened on this run**. What makes the rules trustworthy here is the comparison, not my memory: my loader must give exactly the map `Properties.load` gives (or fail with the same partial map) on 20,000 random files built from the characters that matter (backslashes, line ends, `=`, `:`, `#`, `!`, spaces, tabs, `u` and hex digits), and my saver must write exactly the text `store` writes for 20,000 random maps.
- `PropsLab` printed the same output on 6 runs (md5 `e87d702c`), and the pasted output is a 7th. (The child JVM's output is fixed by `-Djava.properties.date`; the in-process store's date line is never printed.)
- **Checked by a separate program:** `xcheck.py` reads the same 20,000 files with its own loader, written as one character-by-character state machine (the lab's loader cuts the text into line segments instead), and writes the same 20,000 maps with its own saver: 0 differences from what the JDK did. It also models the 10 planted bugs: each model's output equals the lab's dumped output on all 20,000 lines, with the same counts (section 3).
- `PropsTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:** my first loader differed from `Properties.load` on **71** of the 20,000 random files, all because of two JDK behaviours I didn't know: (1) a line that is only a continuation backslash, followed by a line starting with `#` or `!`, makes that next line a **comment** (the JDK sees an empty buffer and treats the line as new); (2) when the file **ends right after** a continuation's 1-character line end (`\` + LF at the very end), the JDK still returns the (empty) line, so the key `""` gets the value `""`; if anything follows (a space, or the LF of a CR LF) it doesn't. I added both rules to my loader (and to the edge-case list), then: 20,000/20,000. I also fixed a garbled length test for `\uXXXX` in my code and accepted only `0-9a-fA-F` as hex digits, before that run. The Python check matched on its first run.

**What you'll be able to do after this:**
- Write a `.properties` loader and saver (about 100 lines) that agree with the JDK, including the odd corners.
- Predict what `load`, `getProperty`, `stringPropertyNames`, `store` and `list` return on tricky input.
- Choose `load(Reader)` with UTF-8, defaults, and a fixed date for reproducible builds.

---

## 1. Simple explanation
A `.properties` file is like a **notice board with sticky notes**: each note says `name = value`. Notes starting with `#` or `!` are remarks for people. A note that is too long ends with a `\` meaning "continued on the next note".

```text
   # shop settings                      <- comment (also ! ...)
   app.name = Chennai Store             <- key "app.name", value "Chennai Store   " (trailing spaces kept!)
   greeting=Vanakkam\u0021 \            <- \u0021 is "!", the final \ joins the next line
            welcome                     <- its leading spaces are skipped: value "Vanakkam! welcome"
   key\ with\ spaces : x = y            <- "\ " is a space inside the key; the value is "x = y"
```

`Properties.load` reads it in **three steps**:
1. **Logical lines.** Skip the whitespace at the start of every line (only space, tab and form feed count as whitespace). Skip blank lines. A line whose first character is then `#` or `!` is a comment, to the end of that line only: **a comment never continues**, even if it ends with `\`. A line ending in an **odd** number of backslashes continues: drop that last backslash, skip the next line's leading whitespace, and glue it on. An **even** number (`\\`) is just escaped backslashes. Line ends are LF, CR, or CR LF.
2. **Key and value.** The key runs to the first `=`, `:` or whitespace **not preceded by a backslash**. Then skip whitespace, **at most one** `=` or `:`, and whitespace again: everything after that is the value, **trailing spaces included**. So `a = b`, `a=b`, `a:b` and `a b` all give `a` → `b`; `a ==b` gives the value `=b`; a line with only `emptyValue` gives the value `""`.
3. **Escapes** in both key and value: `\t \n \r \f` are tab, LF, CR, form feed; `\uXXXX` is one UTF-16 character and needs exactly four hex digits, otherwise `load` throws `IllegalArgumentException: Malformed \uxxxx encoding.` (the entries read before stay in the map); **any other** `\x` is just `x`, so `\b` is `b`, `\=` is `=`, `\\` is `\`, `\ ` is a space.

**`store` goes the other way:** one `key=value` line per entry, **sorted by key** (JDK 18+), after a `#` + date comment line (and your comment, if you pass one). It puts a backslash before `\`, `=`, `:`, `#`, `!`, writes tab/LF/CR/FF as `\t \n \r \f`, escapes **every space in a key** but **only a leading space in a value**, and `store(OutputStream)` (which writes ISO-8859-1 bytes) also writes every character outside `0x20–0x7E` as `\uXXXX`. `store(Writer)` leaves `é` and `₹` as they are.

**Underneath:** `class Properties extends Hashtable<Object,Object>`. Since JDK 9 it keeps its entries in an internal `ConcurrentHashMap` (as I know the source), so reads don't lock. A `Properties` can have **defaults**: another `Properties` that `getProperty` asks when a key is missing, and so on down the chain. `get`, `size`, `keySet` and `containsKey` are the plain map methods and **ignore defaults**.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Natural line** | A line of the file as separated by LF, CR or CR LF |
| **Logical line** | One entry: a natural line plus the lines joined to it by continuation backslashes |
| **Comment line** | A natural line whose first non-whitespace character is `#` or `!`; never continued |
| **Whitespace** | For `Properties` only space, `\t` and `\f`; not `\u00A0` or other Unicode spaces |
| **Separator** | The first unescaped `=`, `:` or whitespace in the logical line; at most one `=`/`:` is skipped after the key |
| **Escape** | A backslash and the next character: `\t \n \r \f`, `\uXXXX`, or any other character taken literally |
| **ISO-8859-1** | The 1-byte encoding `load(InputStream)` assumes: each byte is one character (`0xC3` → `Ã`) |
| **Defaults** | The `Properties` passed to `new Properties(defaults)`; `getProperty` looks there when a key is missing |
| **`java.properties.date`** | A system property (JDK 18+) whose value `store` writes instead of the current date; read at JVM start |

## 3. The program: a Properties loader and saver next to the JDK's
```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class PropsLab {                                                         // java.util.Properties inside: my loader and saver next to load/store
    static final Set<String> BUG = new HashSet<>();                             // planted bugs switched on one at a time in part F

    // ---------- my loader, step 1: text -> logical lines ----------
    static boolean ws(char c) { return c == ' ' || c == '\t' || c == '\f'; }    // the only whitespace Properties knows
    static boolean isEnd(char c) { return c == '\n' || (c == '\r' && !BUG.contains("CR_NOT_A_LINE_END")); }
    static int skipEnd(String s, int i) {                                       // step over \n, \r or \r\n
        return s.charAt(i) == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n' ? i + 2 : i + 1;
    }
    static boolean oddBackslashes(String s, int from, int to) {                 // does s[from, to) end in an odd run of backslashes?
        int k = 0;
        while (to - 1 - k >= from && s.charAt(to - 1 - k) == '\\') k++;
        return k % 2 == 1;
    }
    static List<String> logicalLines(String s) {
        List<String> out = new ArrayList<>();
        int i = 0, n = s.length();
        while (i < n) {
            while (i < n && ws(s.charAt(i))) i++;                               // leading whitespace of a natural line
            if (i == n) break;
            char c = s.charAt(i);
            if (isEnd(c)) { i = skipEnd(s, i); continue; }                      // blank line
            if (c == '#' || c == '!') {                                         // comment: to the end of this natural line, never continued
                while (true) {
                    int st = i;
                    while (i < n && !isEnd(s.charAt(i))) i++;
                    boolean more = BUG.contains("COMMENT_CONTINUES") && oddBackslashes(s, st, i);
                    if (i < n) i = skipEnd(s, i);
                    if (!more || i == n) break;
                }
                continue;
            }
            StringBuilder line = new StringBuilder();
            while (true) {
                int st = i;
                while (i < n && !isEnd(s.charAt(i))) i++;
                line.append(s, st, i);
                boolean odd = BUG.contains("ANY_TRAILING_BACKSLASH_CONTINUES") ? i > st && s.charAt(i - 1) == '\\' : oddBackslashes(s, st, i);
                if (i == n) {                                                   // end of file: an empty buffer is no line
                    if (line.length() > 0) { if (odd) line.setLength(line.length() - 1); out.add(line.toString()); }
                    break;
                }
                if (odd) line.setLength(line.length() - 1);                     // the continuation backslash itself is dropped
                int end = i;
                i = skipEnd(s, i);
                if (!odd) { if (line.length() > 0) out.add(line.toString()); break; }   // at a line end an empty buffer is dropped
                if (i == n && i - end == 1) { out.add(line.toString()); break; }        // JDK quirk: the file ends right after a 1-char line end: the line counts, even empty
                if (!BUG.contains("CONTINUATION_KEEPS_INDENT")) while (i < n && ws(s.charAt(i))) i++;
                if (line.length() == 0 && i < n && (s.charAt(i) == '#' || s.charAt(i) == '!')) break;   // nothing kept yet: the JDK reads this as a new line, so a comment
            }
        }
        return out;
    }

    // ---------- my loader, step 2: logical line -> key and value; step 3: escapes ----------
    static boolean isSep(char c) { return c == '=' || (c == ':' && !BUG.contains("COLON_NOT_SEPARATOR")); }
    static String[] keyValue(String line) {
        int n = line.length(), k = 0;
        boolean esc = false;
        while (k < n) {                                                         // the key ends at the first unescaped =, : or whitespace
            char c = line.charAt(k);
            if (!esc && (isSep(c) || ws(c))) break;
            esc = c == '\\' && !esc;
            k++;
        }
        int v = n;
        boolean sep = false;
        if (k < n) { sep = !ws(line.charAt(k)); v = k + 1; }
        while (v < n) {                                                         // then whitespace, at most one = or :, whitespace
            char c = line.charAt(v);
            if (ws(c)) { v++; continue; }
            if (!sep && isSep(c) && !BUG.contains("NO_EQUALS_AFTER_SPACE")) { sep = true; v++; continue; }
            break;
        }
        String value = unescape(line.substring(v));
        if (BUG.contains("VALUE_TRIMMED")) { int e = value.length(); while (e > 0 && ws(value.charAt(e - 1))) e--; value = value.substring(0, e); }
        return new String[] { unescape(line.substring(0, k)), value };
    }
    static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\') { b.append(c); continue; }
            if (i + 1 == s.length()) break;                                     // a lone backslash at the very end (only a planted bug gets here)
            c = s.charAt(++i);
            if (c == 'u') {                                                     // exactly 4 hex digits, or the whole load fails
                if (i + 4 >= s.length()) throw new IllegalArgumentException("Malformed \\uxxxx encoding.");
                int x = 0;
                for (int j = 1; j <= 4; j++) {
                    int d = "0123456789abcdef".indexOf(Character.toLowerCase(s.charAt(i + j)));
                    if (d < 0) throw new IllegalArgumentException("Malformed \\uxxxx encoding.");
                    x = x * 16 + d;
                }
                b.append((char) x);
                i += 4;
            } else if (c == 't') b.append('\t');
            else if (c == 'r') b.append('\r');
            else if (c == 'n') b.append('\n');
            else if (c == 'f') b.append('\f');
            else { if (BUG.contains("UNKNOWN_ESCAPE_KEEPS_BACKSLASH") && Character.isLetterOrDigit(c)) b.append('\\'); b.append(c); }   // \b is just b
        }
        return b.toString();
    }
    static TreeMap<String, String> myLoad(String s) {                           // throws like load; the map then holds the lines before the bad one
        TreeMap<String, String> m = new TreeMap<>();
        partial = m;
        for (String line : logicalLines(s)) { String[] kv = keyValue(line); m.put(kv[0], kv[1]); }
        return m;
    }
    static TreeMap<String, String> partial;

    // ---------- my saver ----------
    static String escape(String s, boolean isKey, boolean unicode) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> b.append("\\\\");
                case ' ' -> b.append(i == 0 || (isKey && !BUG.contains("KEY_SPACES_NOT_ESCAPED")) ? "\\ " : " ");   // keys: every space; values: a leading one
                case '\t' -> b.append("\\t");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\f' -> b.append("\\f");
                case '=', ':', '#', '!' -> b.append(c == '#' && BUG.contains("HASH_NOT_ESCAPED") ? "" : "\\").append(c);
                default -> {
                    if (unicode && (c < 0x20 || c > 0x7e)) b.append(String.format("\\u%04X", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.toString();
    }
    static String myStoreBody(Map<String, String> m, boolean unicode) {          // store's lines after the date comment: sorted by key (JDK 18+)
        StringBuilder b = new StringBuilder();
        for (var e : new TreeMap<>(m).entrySet()) b.append(escape(e.getKey(), true, unicode)).append('=').append(escape(e.getValue(), false, unicode)).append('\n');
        return b.toString();
    }

    // ---------- helpers ----------
    static String show(String s) {                                              // invisible characters made visible: <LF> <CR> <TAB> <FF>, other controls as hex
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '\n' -> b.append("<LF>"); case '\r' -> b.append("<CR>"); case '\t' -> b.append("<TAB>"); case '\f' -> b.append("<FF>");
                default -> { if (c < 0x20 || (c > 0x7e && c < 0xa0)) b.append(String.format("\\u%04X", (int) c)); else b.append(c); }
            }
        }
        return b.toString();
    }
    static TreeMap<String, String> asMap(Properties p) {
        TreeMap<String, String> m = new TreeMap<>();
        for (String k : p.stringPropertyNames()) m.put(k, p.getProperty(k));
        return m;
    }
    static String jdkResult(String s) {                                         // "OK"/"ERR" + the map, from Properties.load
        Properties p = new Properties();
        try { p.load(new StringReader(s)); return "OK " + asMap(p); }
        catch (IllegalArgumentException e) { return "ERR " + asMap(p); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
    static String myResult(String s) {
        try { return "OK " + myLoad(s); } catch (IllegalArgumentException e) { return "ERR " + partial; }
    }
    static String hex(String s) { StringBuilder b = new StringBuilder(); for (char c : s.toCharArray()) b.append(String.format("%04x", (int) c)); return b.toString(); }
    static String hexResult(String r, Map<String, String> m) {
        StringJoiner j = new StringJoiner(",");
        for (var e : m.entrySet()) j.add(hex(e.getKey()) + ":" + hex(e.getValue()));
        return r.substring(0, r.indexOf(' ')) + " " + j;
    }
    static final String FUZZ = "aabbk  \t\f==::#!\\\\\\\\\n\n\n\ru0Aftnr\u00e9";  // weighted: backslashes and line ends are common
    static final String MAPCH = "ab=:#! \\\t\n\r\f\u00e9\u20ac\u0001xyz";
    static String fuzzText(Random r) { StringBuilder b = new StringBuilder(); int n = r.nextInt(31); for (int i = 0; i < n; i++) b.append(FUZZ.charAt(r.nextInt(FUZZ.length()))); return b.toString(); }
    static String mapText(Random r) { StringBuilder b = new StringBuilder(); int n = r.nextInt(7); for (int i = 0; i < n; i++) b.append(MAPCH.charAt(r.nextInt(MAPCH.length()))); return b.toString(); }
    static String jdkStore(Properties p, boolean stream) throws IOException {   // store's text with its first line (the date comment) removed
        String t;
        if (stream) { ByteArrayOutputStream o = new ByteArrayOutputStream(); p.store(o, null); t = o.toString(StandardCharsets.ISO_8859_1); }
        else { StringWriter w = new StringWriter(); p.store(w, null); t = w.toString(); }
        return t.substring(t.indexOf('\n') + 1);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--child")) {                    // run by part E with -Djava.properties.date=...
            Properties p = new Properties(); p.setProperty("b", "2"); p.setProperty("a", "1");
            StringWriter w = new StringWriter(); p.store(w, "made by the child JVM"); System.out.print(w);
            return;
        }
        String dir = args.length > 0 ? args[0] : null;

        System.out.println("== A. One file, read by Properties.load and by my loader ==");
        String demo = "# shop settings\n! also a comment\n   app.name = Chennai Store   \ndup=first\ngreeting=Vanakkam\\u0021 \\\n         welcome\npath=C:\\\\data\\\\shop\n"
            + "key\\ with\\ spaces : value with = and : inside\ntabs=a\\tb\\nc\nurl:http://example.com/x?a=1\nemptyValue\nspaced   =   x\nodd\\b=\\b is just b\n"
            + "#not a key \\\nnext=after a comment ending in a backslash\ncaf\\u00e9=price \\u20B9 99\r\nwindows=crlf line\r\n\\#hash=key starts with #\ndup=second wins\n";
        System.out.println("logical lines (after comments, blank lines, continuations):");
        for (String l : logicalLines(demo)) System.out.println("  [" + show(l) + "]");
        Properties p = new Properties();
        p.load(new StringReader(demo));
        System.out.println("Properties.load gave " + p.size() + " entries (sorted here; [ ] marks the ends of each string):");
        for (var e : asMap(p).entrySet()) System.out.println("  [" + show(e.getKey()) + "] = [" + show(e.getValue()) + "]");
        System.out.println("my loader gives the same map: " + asMap(p).equals(myLoad(demo)));
        System.out.println("edge cases, Properties.load vs mine:");
        for (String s : new String[] { "\\", "a\\", "\\\n", "\\\n\n", "#c\\\nx=1", " \\\n  =x", "k=\\u00e", "a=1\nb=\\uzzzz\nc=3", "k\\\r\n  v", "a:=b", "a ==b", "a\\=b=c", "\\\n!x\ny=1", "\\\\\\\n!x", "\\\n ", "\\\r\n" })
            System.out.printf("  %-28s -> %-22s mine %s%n", "\"" + show(s) + "\"", jdkResult(s), myResult(s).equals(jdkResult(s)) ? "same" : "DIFFERENT " + myResult(s));

        System.out.println("\n== B. 20,000 random files: Properties.load vs my loader ==");
        Random r = new Random(11200);
        String[] fuzz = new String[20000];
        int same = 0, errs = 0, cont = 0, comments = 0;
        PrintWriter dl = dir == null ? null : new PrintWriter(Files.newBufferedWriter(Path.of(dir, "load.txt")));
        for (int t = 0; t < fuzz.length; t++) {
            String s = fuzz[t] = fuzzText(r);
            String j = jdkResult(s), m = myResult(s);
            if (j.equals(m)) same++;
            if (j.startsWith("ERR")) errs++;
            if (s.matches("(?s).*[^\\\\]\\\\[\\r\\n].*|^\\\\[\\r\\n].*")) cont++;
            if (s.matches("(?s)(^|.*[\\r\\n])[ \\t\\f]*[#!].*")) comments++;
            if (dl != null) { Properties q = new Properties(); try { q.load(new StringReader(s)); } catch (IllegalArgumentException e) { } dl.println(hex(s) + "\t" + hexResult(j, asMap(q))); }
        }
        if (dl != null) dl.close();
        System.out.printf("files 20,000 (0-30 characters from %d symbols): mine equal %,d/20,000; load threw on %,d (malformed \\u); with a backslash continuation %,d; with a comment line %,d%n", FUZZ.length(), same, errs, cont, comments);

        System.out.println("\n== C. 20,000 random maps: store, then load back ==");
        int rtW = 0, rtS = 0, txtW = 0, txtS = 0, sorted = 0;
        List<TreeMap<String, String>> maps = new ArrayList<>();
        PrintWriter ds = dir == null ? null : new PrintWriter(Files.newBufferedWriter(Path.of(dir, "store.txt")));
        for (int t = 0; t < 20000; t++) {
            TreeMap<String, String> m = new TreeMap<>();
            int n = 1 + r.nextInt(5);
            for (int i = 0; i < n; i++) m.put(mapText(r), mapText(r));
            maps.add(m);
            Properties q = new Properties(); q.putAll(m);
            String w = jdkStore(q, false), st = jdkStore(q, true);
            Properties back = new Properties(); back.load(new StringReader(w)); if (asMap(back).equals(m)) rtW++;
            Properties back2 = new Properties(); back2.load(new ByteArrayInputStream(st.getBytes(StandardCharsets.ISO_8859_1))); if (asMap(back2).equals(m)) rtS++;
            if (w.equals(myStoreBody(m, false))) txtW++;
            if (st.equals(myStoreBody(m, true))) txtS++;
            if (ds != null) ds.println(hexResult("OK x", m) + "\t" + hex(w) + "\t" + hex(st));
        }
        if (ds != null) ds.close();
        System.out.printf("round trip through store(Writer) + load(Reader): %,d/20,000; store(OutputStream) + load(InputStream): %,d/20,000%n", rtW, rtS);
        System.out.printf("my saver's text equals store's (after the date line): Writer %,d/20,000, OutputStream %,d/20,000%n", txtW, txtS);
        Properties ex = new Properties(); ex.setProperty("zone", "IST"); ex.setProperty("a key", " lead and trail "); ex.setProperty("#tag", "x=1:2!"); ex.setProperty("caf\u00e9", "\u20b9\t5\u0001");
        System.out.print("store(Writer), date line removed:\n" + jdkStore(ex, false).replaceAll("(?m)^", "  ").replace("\u0001", "<U+0001>"));
        System.out.print("store(OutputStream), date line removed:\n" + jdkStore(ex, true).replaceAll("(?m)^", "  "));

        System.out.println("\n== D. Bytes are ISO-8859-1 unless you pass a Reader ==");
        byte[] utf8 = "city=Chennai\nshop=Caf\u00e9 \u20b9\n".getBytes(StandardCharsets.UTF_8);
        Properties a = new Properties(); a.load(new ByteArrayInputStream(utf8));
        Properties b = new Properties(); b.load(new InputStreamReader(new ByteArrayInputStream(utf8), StandardCharsets.UTF_8));
        System.out.println("file saved as UTF-8, " + utf8.length + " bytes; load(InputStream): shop = [" + show(a.getProperty("shop")) + "] (" + a.getProperty("shop").length() + " chars)");
        System.out.println("load(Reader, UTF-8): shop = [" + b.getProperty("shop") + "] (" + b.getProperty("shop").length() + " chars)");
        System.out.println("store(OutputStream) writes it as ASCII: " + jdkStore(b, true).lines().filter(l -> l.startsWith("shop")).findFirst().get());

        System.out.println("\n== E. The map underneath, defaults, odd values ==");
        Properties base = new Properties(); base.setProperty("db.host", "localhost"); base.setProperty("db.port", "5432");
        Properties env = new Properties(base); env.setProperty("db.host", "prod-db");
        Properties cli = new Properties(env); cli.setProperty("debug", "true");
        System.out.println("three levels: cli -> env -> base");
        System.out.println("  cli.getProperty(\"db.host\") = " + cli.getProperty("db.host") + ", getProperty(\"db.port\") = " + cli.getProperty("db.port") + ", get(\"db.port\") = " + cli.get("db.port") + ", getProperty(\"x\", \"fallback\") = " + cli.getProperty("x", "fallback"));
        System.out.println("  cli.size() = " + cli.size() + ", keySet() = " + cli.keySet() + ", stringPropertyNames() = " + new TreeSet<>(cli.stringPropertyNames()) + ", containsKey(\"db.port\") = " + cli.containsKey("db.port"));
        cli.put("retries", 3);
        System.out.println("  put(\"retries\", 3): get = " + cli.get("retries") + ", getProperty = " + cli.getProperty("retries") + ", in stringPropertyNames: " + cli.stringPropertyNames().contains("retries"));
        try { cli.store(new StringWriter(), null); } catch (ClassCastException e) { System.out.println("  store() then throws " + e.getClass().getSimpleName()); }
        try { cli.setProperty("k", null); } catch (NullPointerException e) { System.out.println("  setProperty(\"k\", null) throws NullPointerException"); }
        System.out.println("  cli instanceof Hashtable: " + (cli instanceof Hashtable) + ", its class: " + cli.getClass().getSuperclass().getName());
        Properties order = new Properties();
        for (String k : new String[] { "zeta", "alpha", "mid", "beta", "k10", "k9", "server.port" }) order.setProperty(k, "v");
        System.out.println("  inserted zeta, alpha, mid, beta, k10, k9, server.port; keySet() order: " + order.keySet());
        Properties lp = new Properties(); lp.setProperty("short", "ok"); lp.setProperty("long", "0123456789012345678901234567890123456789X");
        ByteArrayOutputStream lo = new ByteArrayOutputStream(); lp.list(new PrintStream(lo, true, StandardCharsets.UTF_8));
        System.out.print("  list():\n" + lo.toString(StandardCharsets.UTF_8).replaceAll("(?m)^", "    "));
        System.setProperty("java.properties.date", "set too late");
        StringWriter dw = new StringWriter(); lp.store(dw, null);
        System.out.println("  System.setProperty(\"java.properties.date\", ...) inside main, then store(): first line is that text: " + dw.toString().startsWith("#set too late") + " (it is today's date, different every run)");
        String java = ProcessHandle.current().info().command().orElse("java");
        Process pr = new ProcessBuilder(java, "-Djava.properties.date=build 2026-12-08", "-cp", System.getProperty("java.class.path"), "PropsLab", "--child").redirectErrorStream(true).start();
        String child = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        System.out.print("  a child JVM started with -Djava.properties.date=\"build 2026-12-08\" stores (exit " + pr.waitFor() + "):\n" + child.replaceAll("(?m)^", "    "));

        System.out.println("\n== F. Planted bugs: each must change some results ==");
        String[] bugs = { "COMMENT_CONTINUES", "CONTINUATION_KEEPS_INDENT", "ANY_TRAILING_BACKSLASH_CONTINUES", "COLON_NOT_SEPARATOR", "NO_EQUALS_AFTER_SPACE", "VALUE_TRIMMED",
            "UNKNOWN_ESCAPE_KEEPS_BACKSLASH", "CR_NOT_A_LINE_END", "KEY_SPACES_NOT_ESCAPED", "HASH_NOT_ESCAPED" };
        int caught = 0;
        for (String bug : bugs) {
            BUG.clear(); BUG.add(bug);
            boolean store = bug.endsWith("ESCAPED");
            int bad = 0;
            PrintWriter db = dir == null ? null : new PrintWriter(Files.newBufferedWriter(Path.of(dir, "bug_" + bug + ".txt")));
            if (!store) {
                for (String s : fuzz) {
                    String m = myResult(s);
                    if (!m.equals(jdkResult(s))) bad++;
                    if (db != null) db.println(hexResult(m, partial));
                }
            } else {
                for (TreeMap<String, String> m : maps) {
                    String body = myStoreBody(m, false);
                    Properties back = new Properties(); back.load(new StringReader(body));
                    if (!asMap(back).equals(m)) bad++;
                    if (db != null) db.println(hex(body));
                }
            }
            if (db != null) db.close();
            if (bad > 0) caught++;
            System.out.printf("  %-34s %s %,6d/20,000%n", bug, store ? "maps not coming back" : "files read differently", bad);
        }
        BUG.clear();
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== A. One file, read by Properties.load and by my loader ==
logical lines (after comments, blank lines, continuations):
  [app.name = Chennai Store   ]
  [dup=first]
  [greeting=Vanakkam\u0021 welcome]
  [path=C:\\data\\shop]
  [key\ with\ spaces : value with = and : inside]
  [tabs=a\tb\nc]
  [url:http://example.com/x?a=1]
  [emptyValue]
  [spaced   =   x]
  [odd\b=\b is just b]
  [next=after a comment ending in a backslash]
  [caf\u00e9=price \u20B9 99]
  [windows=crlf line]
  [\#hash=key starts with #]
  [dup=second wins]
Properties.load gave 14 entries (sorted here; [ ] marks the ends of each string):
  [#hash] = [key starts with #]
  [app.name] = [Chennai Store   ]
  [café] = [price ₹ 99]
  [dup] = [second wins]
  [emptyValue] = []
  [greeting] = [Vanakkam! welcome]
  [key with spaces] = [value with = and : inside]
  [next] = [after a comment ending in a backslash]
  [oddb] = [b is just b]
  [path] = [C:\data\shop]
  [spaced] = [x]
  [tabs] = [a<TAB>b<LF>c]
  [url] = [http://example.com/x?a=1]
  [windows] = [crlf line]
my loader gives the same map: true
edge cases, Properties.load vs mine:
  "\"                          -> OK {=}                 mine same
  "a\"                         -> OK {a=}                mine same
  "\<LF>"                      -> OK {=}                 mine same
  "\<LF><LF>"                  -> OK {}                  mine same
  "#c\<LF>x=1"                 -> OK {x=1}               mine same
  " \<LF>  =x"                 -> OK {=x}                mine same
  "k=\u00e"                    -> ERR {}                 mine same
  "a=1<LF>b=\uzzzz<LF>c=3"     -> ERR {a=1}              mine same
  "k\<CR><LF>  v"              -> OK {kv=}               mine same
  "a:=b"                       -> OK {a==b}              mine same
  "a ==b"                      -> OK {a==b}              mine same
  "a\=b=c"                     -> OK {a=b=c}             mine same
  "\<LF>!x<LF>y=1"             -> OK {y=1}               mine same
  "\\\<LF>!x"                  -> OK {\!x=}              mine same
  "\<LF> "                     -> OK {}                  mine same
  "\<CR><LF>"                  -> OK {}                  mine same

== B. 20,000 random files: Properties.load vs my loader ==
files 20,000 (0-30 characters from 31 symbols): mine equal 20,000/20,000; load threw on 922 (malformed \u); with a backslash continuation 3,637; with a comment line 3,734

== C. 20,000 random maps: store, then load back ==
round trip through store(Writer) + load(Reader): 20,000/20,000; store(OutputStream) + load(InputStream): 20,000/20,000
my saver's text equals store's (after the date line): Writer 20,000/20,000, OutputStream 20,000/20,000
store(Writer), date line removed:
  \#tag=x\=1\:2\!
  a\ key=\ lead and trail 
  café=₹\t5<U+0001>
  zone=IST
store(OutputStream), date line removed:
  \#tag=x\=1\:2\!
  a\ key=\ lead and trail 
  caf\u00E9=\u20B9\t5\u0001
  zone=IST

== D. Bytes are ISO-8859-1 unless you pass a Reader ==
file saved as UTF-8, 28 bytes; load(InputStream): shop = [CafÃ© â\u0082¹] (9 chars)
load(Reader, UTF-8): shop = [Café ₹] (6 chars)
store(OutputStream) writes it as ASCII: shop=Caf\u00E9 \u20B9

== E. The map underneath, defaults, odd values ==
three levels: cli -> env -> base
  cli.getProperty("db.host") = prod-db, getProperty("db.port") = 5432, get("db.port") = null, getProperty("x", "fallback") = fallback
  cli.size() = 1, keySet() = [debug], stringPropertyNames() = [db.host, db.port, debug], containsKey("db.port") = false
  put("retries", 3): get = 3, getProperty = null, in stringPropertyNames: false
  store() then throws ClassCastException
  setProperty("k", null) throws NullPointerException
  cli instanceof Hashtable: true, its class: java.util.Hashtable
  inserted zeta, alpha, mid, beta, k10, k9, server.port; keySet() order: [zeta, alpha, server.port, mid, k10, beta, k9]
  list():
    -- listing properties --
    short=ok
    long=0123456789012345678901234567890123456...
  System.setProperty("java.properties.date", ...) inside main, then store(): first line is that text: false (it is today's date, different every run)
  a child JVM started with -Djava.properties.date="build 2026-12-08" stores (exit 0):
    #made by the child JVM
    #build 2026-12-08
    a=1
    b=2

== F. Planted bugs: each must change some results ==
  COMMENT_CONTINUES                  files read differently    160/20,000
  CONTINUATION_KEEPS_INDENT          files read differently    333/20,000
  ANY_TRAILING_BACKSLASH_CONTINUES   files read differently    683/20,000
  COLON_NOT_SEPARATOR                files read differently  7,210/20,000
  NO_EQUALS_AFTER_SPACE              files read differently  1,181/20,000
  VALUE_TRIMMED                      files read differently  2,545/20,000
  UNKNOWN_ESCAPE_KEEPS_BACKSLASH     files read differently  5,754/20,000
  CR_NOT_A_LINE_END                  files read differently  6,837/20,000
  KEY_SPACES_NOT_ESCAPED             maps not coming back  5,828/20,000
  HASH_NOT_ESCAPED                   maps not coming back  2,631/20,000
10/10 planted bugs caught
```

**Reading the output:**
- **Part A:** the 19-line demo becomes 15 logical lines: the three comments vanish, `greeting` is glued to `welcome`, the comment ending in `\` does **not** swallow the `next=` line, and CR LF works like LF. The map has 14 entries because `dup` appears twice: **the last one wins**. In the display, `<LF>`, `<CR>` and `<TAB>` stand for the real invisible characters and `\` is a real backslash. Note `[app.name] = [Chennai Store   ]` (trailing spaces kept), `[oddb] = [b is just b]` (`\b` is just `b`), `[café] = [price ₹ 99]` (`\u` escapes), `[#hash]` (an escaped `#` at the start is a key, not a comment).
- **The edge cases** are the corners worth remembering: a file that is just `\` gives the key `""`; `k=\u00e` (three hex digits) makes `load` throw; in `a=1`, `b=\uzzzz`, `c=3` the exception comes after `a` was stored and `c` is never read; `a:=b` and `a ==b` give the value `=b` (only one separator is skipped); `a\=b=c` has the key `a=b`. The last four are the two JDK behaviours I found only through the random test (see "What I changed after a run"): `\` + LF + `!x` makes `!x` a comment, but after three backslashes (one escaped pair kept) it doesn't.
- **Part B:** on 20,000 random files my loader gives the same map as `Properties.load` on all of them, including the 922 where `load` throws (same partial map). 3,637 files had a continuation and 3,734 a comment line, so those paths were exercised a lot.
- **Part C:** every random map comes back unchanged through `store` + `load`, both through a `Writer` and through bytes, and my saver writes byte-for-byte the text `store` writes. The example shows the escaping rules: `\#tag`, `x\=1\:2\!`, `a\ key` but `\ lead and trail ` (only the leading space of a value), and `café=₹\t5` through a `Writer` vs `caf\u00E9=\u20B9\t5\u0001` through a stream.
- **Part D:** the same UTF-8 file read by `load(InputStream)` gives `CafÃ© â\u0082¹`: 9 characters instead of 6, because each of the bytes `C3 A9` (é) and `E2 82 B9` (₹) became its own character. `load(new InputStreamReader(in, UTF_8))` reads it right.
- **Part E:** `getProperty` walks the chain (`db.port` comes from `base`, two levels down), while `get`, `size()` (1), `keySet()` and `containsKey` see only `cli`'s own entry. A non-`String` value is visible to `get` but **invisible** to `getProperty` and `stringPropertyNames`, and makes `store` throw `ClassCastException`. `keySet()` comes in hash order, not insertion order. `list()` cuts values longer than 40 characters to 37 plus `...`, so never use it for a config dump you need to trust. Setting `java.properties.date` with `System.setProperty` inside `main` did nothing; passed with `-D` to a new JVM, `store` wrote `#build 2026-12-08` instead of the date, which makes the file reproducible.
- **Part F:** all 10 planted bugs change results. The weakest, `COMMENT_CONTINUES` (160 of 20,000), needs a comment ending in an odd number of backslashes followed by a real entry; `COLON_NOT_SEPARATOR` changes 7,210 files and `CR_NOT_A_LINE_END` 6,837, because `:` and CR are common in the random text. `KEY_SPACES_NOT_ESCAPED` breaks 5,828 round trips (`a b=c` is read back as key `a`, value `b=c`), and `HASH_NOT_ESCAPED` 2,631 (a key starting with `#` becomes a comment).

**The Python re-check** (`xcheck.py`): `java PropsLab DIR` writes every random file with the JDK's map, every random map with the two texts `store` wrote, and each planted bug's 20,000 outputs; Python reads and writes them with its own code and models every bug:

```python
# Independent check of PropsLab: a Python loader written as one character-by-character state machine
# (the shape of the JDK's LineReader, not the lab's "segments" loop), an own saver, and models of the 10 planted bugs.
import sys, os
D = sys.argv[1]
def unhex(h): return ''.join(chr(int(h[i:i+4], 16)) for i in range(0, len(h), 4))
def unmap(t):
    st, _, rest = t.partition(' ')
    m = {}
    for kv in (rest.split(',') if rest else []):
        k, v = kv.split(':'); m[unhex(k)] = unhex(v)
    return st, m
WS = ' \t\f'

def lines(s, bug=None):
    """yield logical lines; one pass, flags instead of nested loops"""
    ends = '\n' if bug == 'CR_NOT_A_LINE_END' else '\n\r'
    out, buf = [], []
    at_start, in_comment, skip_ws, after_cont, skip_lf, odd = True, False, True, False, False, False
    i, n = 0, len(s)
    while i < n:
        c = s[i]; i += 1
        if skip_lf:                       # the \n of a \r\n pair
            skip_lf = False
            if c == '\n': continue
        if in_comment:
            if c in ends:
                if bug == 'COMMENT_CONTINUES' and odd:
                    odd = False
                    if c == '\r' and ends == '\n\r': skip_lf = True
                    continue
                in_comment, at_start, skip_ws, odd = False, True, True, False
                if c == '\r': skip_lf = True
            else:
                odd = (not odd) if c == '\\' else False
            continue
        if skip_ws:
            if c in WS and not (bug == 'CONTINUATION_KEEPS_INDENT' and after_cont): continue
            if c in ends and not after_cont:
                if c == '\r': skip_lf = True
                continue
            skip_ws = False
            if after_cont and not buf and c in '#!': at_start = True     # nothing kept: a new line, as the JDK does
            after_cont = False
        if at_start:
            at_start = False
            if c in '#!': in_comment, odd = True, False; continue
        if c not in ends:
            buf.append(c)
            odd = (not odd) if c == '\\' else False
            if bug == 'ANY_TRAILING_BACKSLASH_CONTINUES': odd = c == '\\'
            continue
        if c == '\r': skip_lf = True
        if odd:                           # continuation: drop the backslash, skip the next line's indent
            buf.pop(); odd = False; skip_ws = True; after_cont = True
            if i == n: out.append(''.join(buf)); return out     # JDK quirk: file ends right after a 1-char line end
            continue
        if buf: out.append(''.join(buf))
        buf, at_start, skip_ws, after_cont = [], True, True, False
    if buf and not in_comment:
        if odd: buf.pop()
        out.append(''.join(buf))
    return out

def conv(t, bug=None):
    r, i = [], 0
    while i < len(t):
        c = t[i]; i += 1
        if c != '\\': r.append(c); continue
        if i == len(t): break
        c = t[i]; i += 1
        if c == 'u':
            h = t[i:i+4]
            if len(h) < 4 or any(x not in '0123456789abcdefABCDEF' for x in h): raise ValueError
            r.append(chr(int(h, 16))); i += 4
        else:
            m = {'t': '\t', 'r': '\r', 'n': '\n', 'f': '\f'}
            if c in m: r.append(m[c])
            else:
                if bug == 'UNKNOWN_ESCAPE_KEEPS_BACKSLASH' and c.isalnum(): r.append('\\')
                r.append(c)
    return ''.join(r)

def split(L, bug=None):
    seps = '=' if bug == 'COLON_NOT_SEPARATOR' else '=:'
    k, esc = 0, False
    while k < len(L) and (esc or (L[k] not in seps and L[k] not in WS)):
        esc = (L[k] == '\\') and not esc; k += 1
    rest = L[k:]
    sep = bool(rest) and rest[0] in seps
    rest = rest[1:]
    j = 0
    while j < len(rest):
        if rest[j] in WS: j += 1
        elif not sep and rest[j] in seps and bug != 'NO_EQUALS_AFTER_SPACE': sep = True; j += 1
        else: break
    v = conv(rest[j:], bug)
    if bug == 'VALUE_TRIMMED': v = v.rstrip(WS)
    return conv(L[:k], bug), v

def load(s, bug=None):
    m = {}
    try:
        for L in lines(s, bug):
            k, v = split(L, bug); m[k] = v
        return 'OK', m
    except ValueError:
        return 'ERR', m

def esc(t, key, uni, bug=None):
    r = []
    for i, c in enumerate(t):
        if c == ' ': r.append('\\ ' if i == 0 or (key and bug != 'KEY_SPACES_NOT_ESCAPED') else ' ')
        elif c in '\t\n\r\f': r.append('\\' + {'\t': 't', '\n': 'n', '\r': 'r', '\f': 'f'}[c])
        elif c == '\\': r.append('\\\\')
        elif c in '=:!' or (c == '#' and bug != 'HASH_NOT_ESCAPED'): r.append('\\' + c)
        elif uni and (ord(c) < 0x20 or ord(c) > 0x7e): r.append('\\u%04X' % ord(c))
        else: r.append(c)
    return ''.join(r)
def store(m, uni, bug=None): return ''.join(esc(k, True, uni, bug) + '=' + esc(m[k], False, uni, bug) + '\n' for k in sorted(m))

def main():
    bad = 0; tot = 0; errs = 0
    files = []
    for ln in open(os.path.join(D, 'load.txt')):
        h, res = ln.rstrip('\n').split('\t'); s = unhex(h); files.append(s)
        st, m = unmap(res); tot += 1; errs += st == 'ERR'
        if load(s) != (st, m): bad += 1
    print(f"load: {tot:,} files, my Python loader differs from Properties.load on {bad} (load threw on {errs:,})")
    maps = []; bw = bs = rt = 0
    for ln in open(os.path.join(D, 'store.txt')):
        mh, w, st_ = ln.rstrip('\n').split('\t'); _, m = unmap(mh); maps.append(m)
        if store(m, False) != unhex(w): bw += 1
        if store(m, True) != unhex(st_): bs += 1
        if load(unhex(w)) != ('OK', m) or load(unhex(st_)) != ('OK', m): rt += 1
    print(f"store: {len(maps):,} maps, my Python saver differs from store(Writer) on {bw}, from store(OutputStream) on {bs}; loading store's text back fails on {rt}")
    for bug in ['COMMENT_CONTINUES', 'CONTINUATION_KEEPS_INDENT', 'ANY_TRAILING_BACKSLASH_CONTINUES', 'COLON_NOT_SEPARATOR', 'NO_EQUALS_AFTER_SPACE', 'VALUE_TRIMMED',
                'UNKNOWN_ESCAPE_KEEPS_BACKSLASH', 'CR_NOT_A_LINE_END', 'KEY_SPACES_NOT_ESCAPED', 'HASH_NOT_ESCAPED']:
        lab = [l.rstrip('\n') for l in open(os.path.join(D, 'bug_' + bug + '.txt'))]
        eq = caught = 0
        if bug.endswith('ESCAPED'):
            for m, l in zip(maps, lab):
                body = store(m, False, bug); eq += body == unhex(l); caught += load(body) != ('OK', m)
            what = 'maps not coming back'
        else:
            for s, l in zip(files, lab):
                r = load(s, bug); eq += r == unmap(l); caught += r != load(s)
            what = 'files read differently'
        print(f"  {bug:34} model equals the lab's dump {eq:,}/{len(lab):,}; {what} {caught:,}")
main()
```

```text
load: 20,000 files, my Python loader differs from Properties.load on 0 (load threw on 922)
store: 20,000 maps, my Python saver differs from store(Writer) on 0, from store(OutputStream) on 0; loading store's text back fails on 0
  COMMENT_CONTINUES                  model equals the lab's dump 20,000/20,000; files read differently 160
  CONTINUATION_KEEPS_INDENT          model equals the lab's dump 20,000/20,000; files read differently 333
  ANY_TRAILING_BACKSLASH_CONTINUES   model equals the lab's dump 20,000/20,000; files read differently 683
  COLON_NOT_SEPARATOR                model equals the lab's dump 20,000/20,000; files read differently 7,210
  NO_EQUALS_AFTER_SPACE              model equals the lab's dump 20,000/20,000; files read differently 1,181
  VALUE_TRIMMED                      model equals the lab's dump 20,000/20,000; files read differently 2,545
  UNKNOWN_ESCAPE_KEEPS_BACKSLASH     model equals the lab's dump 20,000/20,000; files read differently 5,754
  CR_NOT_A_LINE_END                  model equals the lab's dump 20,000/20,000; files read differently 6,837
  KEY_SPACES_NOT_ESCAPED             model equals the lab's dump 20,000/20,000; maps not coming back 5,828
  HASH_NOT_ESCAPED                   model equals the lab's dump 20,000/20,000; maps not coming back 2,631
```

## 4. Timed: what Properties work costs
```java
import java.io.*;
import java.util.*;

public class PropsTimed {                                                       // what Properties work costs: load, getProperty through defaults, store
    static long sink;
    interface Job { void run() throws Exception; }
    static double best(int reps, Job j) throws Exception {                      // best of 5 rounds after 2 warm-up rounds, in ns per repetition
        double b = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < reps; i++) j.run();
            double ns = (System.nanoTime() - t) / (double) reps;
            if (round >= 2) b = Math.min(b, ns);
        }
        return b;
    }
    public static void main(String[] args) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            if (i % 10 == 0) sb.append("# section ").append(i / 10).append('\n');
            if (i % 50 == 0) sb.append("app.list").append(i).append(" = one, \\\n    two, \\\n    three\n");
            else sb.append("app.key").append(i).append(" = value number ").append(i).append(" with a \\t tab\n");
        }
        String text = sb.toString();
        System.out.printf("a file of 1,000 entries, %,d characters (comments every 10 lines, a 3-line continuation every 50)%n", text.length());
        double jl = best(300, () -> { Properties p = new Properties(); p.load(new StringReader(text)); sink += p.size(); });
        double ml = best(300, () -> sink += PropsLab.myLoad(text).size());
        System.out.printf("Properties.load(Reader): %,d us a file%n", Math.round(jl / 1000));
        System.out.printf("my loader (TreeMap, strings per line): %,d us a file%n", Math.round(ml / 1000));

        Properties base = new Properties(); Properties env = new Properties(base); Properties cli = new Properties(env);
        for (int i = 0; i < 1000; i++) base.setProperty("base.k" + i, "v"); 
        for (int i = 0; i < 100; i++) env.setProperty("env.k" + i, "v");
        for (int i = 0; i < 10; i++) cli.setProperty("cli.k" + i, "v");
        HashMap<String, String> hm = new HashMap<>(); for (int i = 0; i < 10; i++) hm.put("cli.k" + i, "v");
        String[] direct = new String[1024], deep = new String[1024], miss = new String[1024];
        Random r = new Random(11201);
        for (int i = 0; i < 1024; i++) { direct[i] = "cli.k" + r.nextInt(10); deep[i] = "base.k" + r.nextInt(1000); miss[i] = "none.k" + r.nextInt(1000); }
        double gd = best(20, () -> { for (String k : direct) sink += cli.getProperty(k).length(); }) / 1024;
        double gp = best(20, () -> { for (String k : deep) sink += cli.getProperty(k).length(); }) / 1024;
        double gm = best(20, () -> { for (String k : miss) sink += cli.getProperty(k, "").length(); }) / 1024;
        double hg = best(20, () -> { for (String k : direct) sink += hm.get(k).length(); }) / 1024;
        System.out.printf("getProperty found at the first level: %.1f ns; two defaults down: %.1f ns; missing (3 levels searched): %.1f ns; HashMap.get: %.1f ns%n", gd, gp, gm, hg);

        Properties big = new Properties(); big.load(new StringReader(text));
        double js = best(300, () -> { StringWriter w = new StringWriter(); big.store(w, null); sink += w.getBuffer().length(); });
        Map<String, String> bm = PropsLab.myLoad(text);
        double ms = best(300, () -> sink += PropsLab.myStoreBody(bm, false).length());
        System.out.printf("store(Writer) of the 1,000 entries (sorted by key): %,d us; my saver: %,d us%n", Math.round(js / 1000), Math.round(ms / 1000));
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
a file of 1,000 entries, 45,033 characters (comments every 10 lines, a 3-line continuation every 50)
Properties.load(Reader): 189 us a file
my loader (TreeMap, strings per line): 339 us a file
getProperty found at the first level: 15.7 ns; two defaults down: 19.2 ns; missing (3 levels searched): 25.0 ns; HashMap.get: 9.9 ns
store(Writer) of the 1,000 entries (sorted by key): 271 us; my saver: 180 us
(sink true)
```

- **Loading** a 1,000-entry file (45,033 characters) costs 189–203 µs: about 0.2 µs an entry, for one pass over the characters plus two strings and a map insert per entry. My loader, which first builds a `String` per logical line and uses a `TreeMap`, takes 334–369 µs. Either way it is a startup cost, not something to optimise.
- **`getProperty`** costs 7.7–18.7 ns when the key is in the first map, 18.9–35.9 ns when it is found two defaults down, and 13.6–32.6 ns for a missing key (three maps searched); a `HashMap.get` costs 8.7–10.5 ns. These small numbers moved a lot between runs (JIT and cache effects), but the shape holds: **each level of defaults is one more hash lookup**. Reading a value in a hot loop is fine; copying it into a field once is better and also gives you a typed value.
- **`store(Writer)`** of 1,000 entries costs 268–283 µs, including sorting the keys; my saver 177–191 µs.

## 5. Patterns in production practice
1. **Always read with a `Reader` in UTF-8:** `try (Reader r = Files.newBufferedReader(path, UTF_8)) { props.load(r); }`. `load(InputStream)` is ISO-8859-1 by specification (section 3, part D). For `ResourceBundle`s the JDK reads UTF-8 by default since JDK 9 (as I know it), which is why the same file can look right as a bundle and wrong through `Properties.load`.
2. **Layer configuration with defaults:** built-in defaults ← file ← environment ← command line, as `new Properties(lower)` chains, and always read with `getProperty` / `stringPropertyNames()`, never `get` / `keySet()`.
3. **Keep only strings in it:** use `setProperty`, never `put`; a non-`String` value is invisible to `getProperty` and breaks `store`.
4. **Convert and validate once, at startup:** parse ports, timeouts and flags into typed fields and fail fast with the key name in the message; `Integer.parseInt(" 8080")` fails on the trailing-space values a `.properties` file happily keeps.
5. **Reproducible output:** `store` sorts keys since JDK 18; set `-Djava.properties.date=...` (or strip the first comment line) so build artefacts that contain a stored `.properties` file are byte-identical between builds.
6. **Secrets don't belong in `.properties` files in the repository;** read them from the environment or a secret store, and don't `list()` or log the whole `Properties`.
7. **Spring Boot's `application.properties`** is read by Spring's own loader with the same basic syntax, plus Spring features (profiles, `${...}` placeholders, multi-document files); check your Boot version's documentation for its encoding and extras rather than assuming `Properties.load` rules.

## 6. Java built-ins used today, explained
- **`new Properties()` / `new Properties(Properties defaults)`**: an empty table, optionally with a defaults chain (JDK 10 added `new Properties(int initialCapacity)`).
- **`load(Reader)` / `load(InputStream)`**: the three-step reading of section 1; the stream version decodes bytes as ISO-8859-1. Later keys overwrite earlier ones; on a malformed `\u` it throws `IllegalArgumentException` and keeps what it read before. `loadFromXML` / `storeToXML` use an XML format instead.
- **`getProperty(key)` / `getProperty(key, def)`**: the value if it is a `String`, else the defaults' answer, else `null` / `def`.
- **`setProperty(key, value)`**: `put` with `String`s; `null` key or value throws `NullPointerException`.
- **`stringPropertyNames()`**: an unmodifiable set of all keys with `String` key and value, **including defaults**; `propertyNames()` is the old `Enumeration` version.
- **`store(Writer, comments)` / `store(OutputStream, comments)`**: comments, a date line (or `java.properties.date`), then sorted `key=value` lines with the escaping of section 1; the stream version writes ISO-8859-1 with `\uXXXX` for everything else.
- **`list(PrintStream)`**: a debugging dump that cuts long values; don't parse it.
- **Inherited `Hashtable` methods** (`get`, `put`, `size`, `keySet`, `entrySet`, `containsKey`, `remove`): the object's own entries only; no `null` keys or values.

## 7. Common mistakes
1. **Trailing spaces in values:** `timeout=30 ` is `"30 "`; `Integer.parseInt` throws. Trim when converting (my `VALUE_TRIMMED` bug shows that trimming in the loader is *wrong* behaviour for `Properties`, so trim where you convert).
2. **Reading a UTF-8 file with `load(InputStream)`** and getting `Ã©`.
3. **Windows paths:** `path=C:\data\new` is not what it looks like: `\d` is just `d` and `\n` is a **line feed**, giving `C:data` + LF + `ew`. Write `C:\\data\\new` or `C:/data/new`.
4. **A comment ending in `\`** doesn't hide the next line, and **a value ending in `\`** swallows the next line.
5. **`get` instead of `getProperty`** with defaults (null), or `put` of a non-`String` (invisible, then `ClassCastException` in `store`).
6. **Expecting file order** from `keySet()` or `entrySet()`: it's hash order; `store` writes sorted.
7. **Logging `list()` output** and trusting the truncated values.
8. **`a ==b` expecting `b`:** only one separator is skipped, the value is `=b`.
9. **Writing `.properties` by string concatenation** (`key + "=" + value`): a value with a leading space, a `\`, or a key with `#`, `=` or a space comes back different; use `store` or escape like it does.
10. **Assuming a stored file is reproducible:** the date line changes every time unless you set `java.properties.date`.

## 8. Every-corner checklist
- [ ] Leading whitespace before a key; trailing whitespace after a value (kept).
- [ ] `=`, `:`, whitespace as separators; `a = b`, `a:=b`, `a ==b`, a key with no value.
- [ ] Escaped separators in keys (`a\=b`, `key\ with\ spaces`).
- [ ] Comments with `#` and `!`, after leading whitespace; a comment ending in `\`; an escaped `\#` key.
- [ ] Continuations with odd vs even backslashes; the next line's indent skipped; CR LF after the backslash; a blank line after a continuation; a backslash at the very end of the file.
- [ ] `\uXXXX` with too few or non-hex digits (throws, partial map kept); `\t \n \r \f`; unknown escapes like `\b`.
- [ ] Duplicate keys (last wins); the empty key.
- [ ] Encodings: `InputStream` vs `Reader`; `store(OutputStream)` vs `store(Writer)` for non-ASCII and control characters.
- [ ] Defaults: `getProperty` vs `get`, `size`, `keySet`, `containsKey`, `stringPropertyNames`.
- [ ] Non-`String` values; `null` keys and values.

## 9. Interview questions with answers
1. **How does `Properties.load` find the key?** It reads a logical line (comments and blank lines skipped, continuations joined), takes characters up to the first unescaped `=`, `:` or whitespace, then skips whitespace, one `=`/`:`, and whitespace; the rest is the value, then escapes are converted.
2. **How do you write a value over several lines?** End each line with a single `\`; the next line's leading whitespace is skipped. For a real line feed in the value, write `\n`.
3. **Why is `café` read as `cafÃ©`?** `load(InputStream)` decodes ISO-8859-1; the file is UTF-8. Use `load(Reader)` with UTF-8, or `\u00e9` escapes.
4. **What does `getProperty` do that `get` doesn't?** It ignores non-`String` values and falls back to the defaults chain.
5. **Is `Properties` thread-safe?** Its methods are safe to call from several threads (a `Hashtable`, with a `ConcurrentHashMap` inside since JDK 9 as I know it), but a load followed by reads needs a safe publication, and compound updates need your own locking.
6. **Why did a stored file differ between two builds?** The date comment; since JDK 18 the order is sorted and `-Djava.properties.date` fixes the date.
7. **What escaping does `store` do?** `\`, `=`, `:`, `#`, `!` get a backslash; tab/LF/CR/FF become `\t \n \r \f`; every key space and a leading value space get a backslash; with a stream, everything outside `0x20–0x7E` becomes `\uXXXX`.
8. **What happens on `\u00e`?** `IllegalArgumentException: Malformed \uxxxx encoding.`; the entries before it stay in the object.
9. **Why doesn't `size()` count defaults?** `size` is the inherited `Hashtable` method; defaults are a separate object. Use `stringPropertyNames().size()`.
10. **How would you test a properties parser?** Against the JDK on random files made of the special characters (backslashes, line ends, separators, comment marks), plus round trips through `store`, plus planted bugs; that's how this lesson found two corners I didn't know.

## 10. Scenario-based questions
1. **"`server.port=8080 ` fails to start with NumberFormatException."** The value has a trailing space; trim when converting, and fix the file.
2. **"The German labels show `Ã¼` instead of `ü` in our admin page."** The file is UTF-8 but loaded with `load(InputStream)`; load with a UTF-8 `Reader`, or `native2ascii`-style `\u` escapes in the file.
3. **"A Windows path in config lost its backslashes and gained a line break."** `\n` in `C:\new` is a line feed; double the backslashes or use `/`.
4. **"The production override is ignored."** The code reads `props.get(key)` (or iterates `keySet()`) while the override lives in a defaults layer, or the other way round; use `getProperty` and `stringPropertyNames()` everywhere.
5. **"Every build changes the jar's checksum."** A stored `.properties` (like a build-info file) contains the date; pass `-Djava.properties.date` to the build JVM or post-process the file.
6. **"Our config dump in the logs shows the JDBC URL cut off with `...`."** It used `list()`; print `stringPropertyNames()` with values (masking secrets).

## 11. Practice tasks and quick revision
**Practice:** [day-112-practice-problems.md](day-112-practice-problems.md) has 12 problems: cutting a file into logical lines, splitting key and value, converting escapes, a whole loader, escaping an entry for `store`, the full `store` output with comments, a defaults chain, non-`String` values, `list()` truncation, the ISO-8859-1 trap, a trailing-whitespace lint, and finding entries that naive `key=value` writing breaks, each with a Java solution checked against Python on 500 inputs.

**Tasks:**
1. Add `loadFromXML`/`storeToXML` to the lab and check the round trip on the same 20,000 maps.
2. Write a "lint" for `.properties` files: trailing spaces in values, duplicate keys, comments ending in `\`, non-ASCII in a file that will be loaded as bytes.
3. Make the lab's loader report the line number of each entry (as Spring Boot's origin tracking does) and test it on the random files.
4. Measure `load` through `InputStreamReader` with UTF-8 vs `load(InputStream)` on a 1 MB file.
5. Build a 4-level defaults chain from files, environment variables (`APP_DB_HOST` → `app.db.host`) and arguments, and print where each value came from.

**Quick revision:**
- Three steps: logical lines (comments `#`/`!`, odd `\` continues, indent skipped) → key up to the first unescaped `=`/`:`/space, one separator skipped → escapes (`\t\n\r\f`, `\uXXXX` or throw, others literal).
- Values keep trailing spaces; the last duplicate wins; a comment never continues.
- `load(InputStream)` = ISO-8859-1; use a UTF-8 `Reader`.
- `store`: date line (or `java.properties.date`), sorted keys, key spaces and a leading value space escaped, `\uXXXX` only through a stream.
- `getProperty` = strings + defaults; `get`/`size`/`keySet` = own entries only; `list()` truncates.
