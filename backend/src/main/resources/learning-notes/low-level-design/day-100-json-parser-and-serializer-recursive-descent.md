# Day 100: Design a JSON Parser and Serializer by Recursive Descent (one method per grammar rule, `value → object | array | string | number | true | false | null`; the parser walks the text once with an index, keeps **numbers as their exact text** and **keys in order**, reports errors with **line:column**, and refuses nesting deeper than 512 so hostile input can't overflow the stack; the writer turns the tree back into compact or pretty text with correct escapes)

**Goal:**
- Design `Parser.parse(text)` and `write(value, pretty)` the way Jackson, Gson and `org.json` do at their core, at a size you can write in an interview:
  - **The value model:** `null`, `Boolean`, `String`, `Num` (a record holding the number's exact text), `List<Object>`, `LinkedHashMap<String, Object>`.
  - **The grammar (RFC 8259):** whitespace is only space, tab, `\n`, `\r`; strings are in double quotes with 8 escapes (`\" \\ \/ \b \f \n \r \t`) plus `\uXXXX`, and no raw character below U+0020; numbers are `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?`; no trailing commas, no comments, no `NaN`, nothing after the value but whitespace.
  - **Choices the RFC leaves open, made explicit:** a duplicate key keeps the **last** value; nesting deeper than **512** is an error; numbers are kept as text and converted only when asked (`BigDecimal` or `double`).
  - **The writer:** compact (`{"a":1}`) or pretty (2 spaces, `": "`); escapes `"` `\` and every control character, writes other characters as they are (UTF-8 output), and writes a lone surrogate as `\uXXXX` because it can't be encoded.
- Get the edge cases right: `-0`, `1E400`, a 30-digit integer, `01`, `1.`, `.5`, `+1`, `\/`, a surrogate pair written as two escapes, a lone `\ud800`, a raw tab inside a string, `[1,]`, `{a:1}`, a duplicate key, `[1] [2]`, empty input, `nulls`, 100,000 nested arrays.
- Know what interviewers probe: why recursive descent, how to report positions, why numbers as text (money, 64-bit ids), why a depth limit, streaming versus tree parsers, why `StringBuilder`, and what Jackson's annotations add on top.
- Ready for: "Write a JSON parser", "Implement `JSON.stringify`", "Parse nested expressions", "Pretty-print JSON", "Why did my id 9007199254740993 change?", "Design a config-file loader with good errors".

**Run:** `javac JsonLab.java && java JsonLab` on JDK 21 (under 1 s: a demo, 8 error messages, 43 hand cases, 3,000 random values and 3,000 broken texts, and 9 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac JsonLab.java JsonTimed.java && java JsonTimed` (10–20 s; times change on every run, sizes don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Jackson, Gson, `org.json`, JavaScript's `JSON` and other parsers is as I know them; none of them were run. Python's `json` module **was** run (below).
- `JsonLab` printed the same output on 6 runs (md5 `475a7952`), and the pasted output is a 7th. All 43 hand cases gave the expected result, 3,000 random values round-tripped exactly in compact and pretty form, 3,000 broken texts produced only `JsonException` (no other exception), and all 9 planted bugs failed at least one check.
- **The hand cases** are input → expected canonical output (or `ERR`), written by me from the RFC. `xcheck.py` then runs each through Python's `json.loads` (strict, numbers kept as text) and my Python writer: 43 of 43 agree. That includes the two choices the RFC leaves open: Python also keeps the last duplicate key, and it refuses 100,000 nested arrays (`RecursionError`, counted as a refusal) while parsing 512.
- **A second, independent implementation:** Python 3's `json.loads` (with `parse_int` and `parse_float` returning the text, `parse_constant` raising so `NaN` and `Infinity` are refused, and `RecursionError` counted as a refusal) plus my own canonical writer in Python. `java JsonLab dump` prints 4,000 texts (2,000 written from random values, compact or pretty, and 2,000 broken by 1–3 random edits) as hex UTF-8 with Java's verdict and canonical output. Python's verdict and canonical output matched on **all 4,000** (Python accepts 2,653 of them). The script and its output are in section 10.
- **The Java was not changed after the Python check started**, except for adding a `cases` mode that prints the hand cases for it (the normal output and its md5 stayed the same).
- `JsonTimed` checks that its document round-trips (compact and pretty) and that the `+=` builder writes the same text. Its size lines were identical on all 6 runs; times are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - The Python check first found 2 differences. A random edit had deleted half of a surrogate pair, so the Java string (with a lone surrogate) and the UTF-8 bytes I sent to Python (where the lone half became `?`) were different texts. Java was not wrong; the test harness was. `dump` now sends the text through UTF-8 and back before parsing, so both sides see the same text, and the differences went to 0.
  - My first random generator almost never produced a duplicate key, a trailing comma or an escaped slash, so the planted bugs `DUP_KEY_FIRST_WINS`, `TRAILING_COMMA_OK` and `NO_SLASH_ESCAPE` showed 0 differences in the Python check. I changed it: a key is `k0`–`k2` one time in three, and two edit types insert a comma before the last `]`/`}` or `\/` (or a digit) into the first string.
  - The depth case was 600 nested arrays, which `NO_DEPTH_LIMIT` parsed fine (600 frames fit the stack), so the case only showed the error message changing. I made it 100,000, which overflows the stack without the limit; 600 stays as a printed error message.
  - In `JsonTimed`, the order items were first built with `Map.of`, whose iteration order changes between JVM runs, so the written text was not reproducible (only its length was). I changed them to `LinkedHashMap`.
  - The first Python run over the hand cases gave 42 of 43: it refused the 512-deep case. That was **my Python writer**, not `json.loads` (which parses 1,000 deep on Python 3.13.5): my recursive `canon()` uses 2 Python frames per level and hit the default limit of 1,000. `xcheck.py` now raises the limit to 5,000; then 43 of 43.
  - The md5 runs were after all of these.

**What you'll be able to do after this:**
- Write a recursive-descent parser for JSON (or any small grammar) from its grammar, with good error positions.
- Write the escaping rules for a JSON string without looking them up.
- Explain the number problem (doubles versus text versus `BigDecimal`) and the depth problem.
- Choose between a tree parser, a streaming parser and data binding for a given job.

---

## 1. Words you need today

**One-line summary:** a grammar describes the text; the parser has one method per rule; the tree is the result.

| Word | Meaning | Example from today |
|---|---|---|
| **Grammar** | Rules saying what text is valid, each built from smaller rules | `array = '[' ws (value (',' value)*)? ']'` |
| **Recursive descent** | A parser with one method per rule; a rule that contains itself calls itself | `value()` calls `array()`, which calls `value()` |
| **Lookahead** | The next character, read without consuming it, that decides which rule applies | `[` → array, `"` → string, `-` or digit → number |
| **Token** | The smallest meaningful piece: `{`, `:`, a string, a number, `true` | `-12.50e+1` is one number token |
| **Tree (DOM)** | The whole document as nested maps and lists in memory | `{"a":[1]}` → Map{a → List[Num 1]} |
| **Streaming parser** | Hands out tokens one at a time instead of building a tree | Jackson's `JsonParser.nextToken()` |
| **Escape** | A backslash sequence standing for a character | `\n` → newline, `\u00e9` → é, `\/` → `/` |
| **Surrogate pair** | Two UTF-16 chars that together encode one character above U+FFFF | 😀 = `\ud83d\ude00` |
| **Lone surrogate** | Half a pair; valid in a Java `String`, impossible in UTF-8 | `"\ud800"` |
| **Canonical form** | One agreed way of writing a value, so equal values give equal text | compact, keys in their order, numbers as written |
| **Round trip** | write(parse(text)) = text, or parse(write(v)) = v | 3,000 random values: 0 wrong |
| **Depth limit** | The most nesting allowed before refusing | 512; 600 nested arrays → error at 1:513 |

---

## 2. Requirements

**One-line summary:** turn any valid JSON text into a tree and back, refuse everything else with a useful message.

**Functional:**
1. `parse(text)` returns the tree for valid JSON (RFC 8259), with object keys in their original order and numbers exactly as written.
2. Invalid text throws `JsonException` with a message and the 1-based line and column of the problem; never another exception type, never a wrong tree.
3. `write(value, false)` gives compact text; `write(value, true)` gives 2-space pretty text; both parse back to the same tree.
4. A duplicate key keeps the last value; nesting deeper than 512 arrays or objects is refused.

**Non-functional:**
- One pass over the text, O(n) time, memory O(n) for the tree plus O(depth) stack.
- About 100 MB/s or better on ordinary documents (measured 113–186 MB/s of characters here).
- Safe on hostile input: deep nesting can't crash the thread, huge numbers can't blow up (they stay text until asked).
- Deterministic, so it can be tested exactly.

**Out of scope (say so in the interview):** binding to Java classes (`@JsonProperty`, reflection; section 11), streaming very large files without a tree, comments and trailing commas (JSON5), reading bytes in other encodings (we take a Java `String`), and schema validation.

---

## 3. Entities and responsibilities

**One-line summary:** a value model, a parser with one method per rule, a writer, and the test machinery.

| Class or method | Responsibility |
|---|---|
| `Num(String text)` | A number kept as its exact text; `decimal()` and `asDouble()` convert on demand |
| `JsonException` | Message plus line and column |
| `Parser.parse(text)` | Skip whitespace, read one value, skip whitespace, insist on end of input |
| `value()` | Look at one character and pick the rule |
| `object()`, `array()` | The two recursive rules; count depth on entry, insist on `,` or the closing bracket |
| `string()` | Read until the closing quote, decoding escapes, refusing raw control characters |
| `number()` | Walk the number grammar; return the substring |
| `err(msg)` | Turn the current index into line:column |
| `write`, `quote`, `nl` | The writer: compact or pretty; escapes |
| `CASES`, `checks`, `randValue`, `mutate`, `dump` | Hand cases, random round trips, broken texts, planted bugs, the Python export |

---

## 4. The flow

**One-line summary:** look at the next character, call the rule it starts, and let that rule call others.

```text
parse(text):  ws; v = value(); ws; if not at end → error "unexpected X after the value"

value():      peek →  '{' object | '[' array | '"' string | 't' "true" | 'f' "false" | 'n' "null"
                      '-' or digit → number | anything else → error

array():      depth++ (> 512 → error); skip '['; ws
              ']' → empty
              loop: ws; value; ws; next char: ']' → done | ',' → again | else error
              depth--

object():     same, but each member is: ws; '"' required; key = string(); ws; ':'; ws; value
              map.put(key, value)  (last one wins)

string():     loop over chars: '"' → done | < 0x20 → error | '\' → escape (8 letters or uXXXX) | else append

number():     '-'?  then '0' (no digit may follow) or 1-9 digits*;  ('.' digit+)?;  ([eE] [+-]? digit+)?
              return the substring: the parser never converts it
```

```text
The call stack while parsing  {"a": [1, {"b": null}]}  at the word null:

  parse
   └ value      '{'
      └ object  depth 1   key "a"
         └ value '['
            └ array  depth 2   element 2
               └ value '{'
                  └ object depth 3   key "b"
                     └ value 'n' → word("null")
```

The Java call stack **is** the parser's memory of where it is. That is why recursive descent is short to write, and why nesting depth must be limited.

---

## 5. APIs

**One-line summary:** one static method each way, plus two conversions on numbers.

```java
static Object parse(String text);                  // throws JsonException(msg, line, col)
static String write(Object value, boolean pretty); // value: null, Boolean, String, Num, List, Map<String, ?>
record Num(String text) { BigDecimal decimal(); double asDouble(); }
```

- **Why `Object`?** JSON values have six kinds; a sealed interface (`JsonNull`, `JsonBool`, …, like Jackson's `JsonNode` or Gson's `JsonElement`) gives type safety, plain JDK types are simpler to show. In an interview, mention the sealed interface with pattern-matching `switch` (Java 21).
- **Callers convert numbers.** `((Num) m.get("price")).decimal()` for money, `Long.parseLong(n.text())` for ids, `asDouble()` for measurements.
- **The writer refuses other types** (`IllegalArgumentException`): it is not a data binder.

---

## 6. The key design decisions

**One-line summary:** seven choices, each with the alternative an interviewer may suggest.

1. **Recursive descent, by hand.** JSON's grammar is tiny and decided by one character of lookahead, so a hand-written parser is short, fast and gives precise errors. A parser generator (ANTLR) or regular expressions would be slower or unable to match nesting. Jackson, Gson and `org.json` are hand-written too (as I know them).
2. **Numbers as text.** A `double` has 53 bits of precision: 9007199254740993 and `12345678901234567890.12345678901234567890` lose digits (the demo shows it), and `0.1 + 0.2` is `0.30000000000000004` (measured). Keeping the text loses nothing and costs nothing until a caller converts, and converting a million numbers took 34.0–45.7 ms with `Double.parseDouble` and 33.6–36.6 ms with `BigDecimal` (measured). Jackson parses to `int`/`long`/`double` by default and to `BigDecimal` when asked (`USE_BIG_DECIMAL_FOR_FLOATS`, as I know it).
3. **Keys in order (`LinkedHashMap`).** JSON objects are unordered by the RFC, but people read configs and diffs; keeping insertion order makes the output match the input. The cost is a linked list per map.
4. **Duplicate keys: last wins.** The RFC says behaviour is unpredictable; most parsers keep the last (Python and JavaScript do), some refuse (Jackson's `STRICT_DUPLICATE_DETECTION`, off by default, as I know it). Two services disagreeing here is a security bug (one checks `"role":"user"`, the other uses `"role":"admin"`), so pick one and say it.
5. **A depth limit of 512.** Every level costs a stack frame; without a limit, `[[[[…` from an attacker throws `StackOverflowError`, which many servers treat as fatal. With a 512 KB stack, the parser without its limit died at 3,278 levels (measured). An explicit stack of states removes recursion entirely, at the cost of a harder parser. Jackson 2.15+ limits nesting to 1,000 by default (`StreamReadConstraints`, as I know it).
6. **Errors carry line:column, computed only on error.** The parser tracks just an index; `err()` counts newlines up to it when something goes wrong, so the fast path pays nothing.
7. **A `StringBuilder` writer, escaping exactly what must be escaped.** `"`, `\` and characters below U+0020 must be escaped; everything else may be written as is (we write UTF-8, like Python's `ensure_ascii=False`). Writing with `String +=` copies the growing text each time: 4,000 orders took about 50× longer (measured).

---

## 7. The full program

`JsonLab.java`: the value model, the parser, the writer, 43 hand cases, random values and broken texts, 9 planted bugs, and `dump` for the Python check.

```java
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class JsonLab {
    static String BUG = "";

    // ---------- the value model: null, Boolean, String, Num (exact text), List, LinkedHashMap ----------
    record Num(String text) {                                                    // keeps the number exactly as written; convert on demand
        BigDecimal decimal() { return new BigDecimal(text); }
        double asDouble() { return Double.parseDouble(text); }
    }
    static final class JsonException extends RuntimeException {
        final int line, col;
        JsonException(String msg, int line, int col) { super(msg + " at " + line + ":" + col); this.line = line; this.col = col; }
    }

    // ---------- the parser: recursive descent over a String, one method per grammar rule ----------
    static final class Parser {
        static final int MAX_DEPTH = 512;
        final String s; int i = 0, depth = 0;
        Parser(String s) { this.s = s; }

        static Object parse(String text) {
            Parser p = new Parser(text);
            p.ws();
            Object v = p.value();
            p.ws();
            if (p.i < p.s.length() && !BUG.equals("TRAILING_DATA_OK")) throw p.err("unexpected '" + p.s.charAt(p.i) + "' after the value");
            return v;
        }
        JsonException err(String m) {                                            // line and column of position i, both from 1
            int line = 1, col = 1;
            for (int k = 0; k < i && k < s.length(); k++) { if (s.charAt(k) == '\n') { line++; col = 1; } else col++; }
            return new JsonException(m, line, col);
        }
        void ws() { while (i < s.length()) { char c = s.charAt(i); if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++; else break; } }
        char peek() { if (i >= s.length()) throw err("unexpected end of input"); return s.charAt(i); }
        void expect(char c) { if (peek() != c) throw err("expected '" + c + "' but found '" + peek() + "'"); i++; }

        Object value() {
            char c = peek();
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': word("true"); return Boolean.TRUE;
                case 'f': word("false"); return Boolean.FALSE;
                case 'n': word("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return number();
                    throw err("unexpected '" + c + "'");
            }
        }
        void word(String w) {
            if (!s.startsWith(w, i)) throw err("expected '" + w + "'");
            i += w.length();
        }
        void enter() { if (++depth > MAX_DEPTH && !BUG.equals("NO_DEPTH_LIMIT")) throw err("nesting deeper than " + MAX_DEPTH); }

        Map<String, Object> object() {
            enter(); i++;                                                        // past '{'
            Map<String, Object> m = new LinkedHashMap<>();
            ws();
            if (peek() == '}') { i++; depth--; return m; }
            while (true) {
                ws();
                if (peek() != '"') throw err("expected a string key");
                String k = string();
                ws(); expect(':'); ws();
                Object v = value();
                if (BUG.equals("DUP_KEY_FIRST_WINS")) m.putIfAbsent(k, v); else m.put(k, v);   // RFC 8259 leaves duplicates open; we keep the last, like most parsers
                ws();
                char c = peek(); i++;
                if (c == '}') break;
                if (c != ',') { i--; throw err("expected ',' or '}'"); }
                if (BUG.equals("TRAILING_COMMA_OK")) { ws(); if (peek() == '}') { i++; break; } }
            }
            depth--; return m;
        }
        List<Object> array() {
            enter(); i++;
            List<Object> a = new ArrayList<>();
            ws();
            if (peek() == ']') { i++; depth--; return a; }
            while (true) {
                ws(); a.add(value()); ws();
                char c = peek(); i++;
                if (c == ']') break;
                if (c != ',') { i--; throw err("expected ',' or ']'"); }
                if (BUG.equals("TRAILING_COMMA_OK")) { ws(); if (peek() == ']') { i++; break; } }
            }
            depth--; return a;
        }
        String string() {
            i++;                                                                 // past the opening quote
            StringBuilder b = new StringBuilder();
            while (true) {
                if (i >= s.length()) throw err("unterminated string");
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c < 0x20 && !BUG.equals("CONTROL_CHAR_OK")) { i--; throw err("control character U+" + String.format("%04X", (int) c) + " in a string"); }
                if (c != '\\') { b.append(c); continue; }
                if (i >= s.length()) throw err("unterminated escape");
                char e = s.charAt(i++);
                switch (e) {
                    case '"' -> b.append('"');
                    case '\\' -> b.append('\\');
                    case '/' -> { if (BUG.equals("NO_SLASH_ESCAPE")) { i--; throw err("bad escape '\\" + e + "'"); } b.append('/'); }
                    case 'b' -> b.append('\b');
                    case 'f' -> b.append('\f');
                    case 'n' -> b.append('\n');
                    case 'r' -> b.append('\r');
                    case 't' -> b.append('\t');
                    case 'u' -> {
                        if (i + 4 > s.length()) throw err("short \\u escape");
                        int v = 0;
                        for (int k = 0; k < 4; k++) {
                            int d = Character.digit(s.charAt(i + k), 16);
                            if (d < 0) { i += k; throw err("bad hex digit in \\u escape"); }
                            v = v * 16 + d;
                        }
                        i += 4; b.append((char) v);                              // a surrogate pair arrives as two escapes; two chars make the pair in Java
                    }
                    default -> { i--; throw err("bad escape '\\" + e + "'"); }
                }
            }
        }
        Num number() {
            int start = i;
            if (s.charAt(i) == '-') i++;
            if (i >= s.length() || !isDigit(s.charAt(i))) throw err("expected a digit");
            if (s.charAt(i) == '0') { i++; if (i < s.length() && isDigit(s.charAt(i)) && !BUG.equals("LEADING_ZERO_OK")) throw err("leading zero"); while (BUG.equals("LEADING_ZERO_OK") && i < s.length() && isDigit(s.charAt(i))) i++; }
            else while (i < s.length() && isDigit(s.charAt(i))) i++;
            if (i < s.length() && s.charAt(i) == '.') {
                i++;
                if ((i >= s.length() || !isDigit(s.charAt(i))) && !BUG.equals("EMPTY_FRACTION_OK")) throw err("expected a digit after '.'");
                while (i < s.length() && isDigit(s.charAt(i))) i++;
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                if (i >= s.length() || !isDigit(s.charAt(i))) throw err("expected a digit in the exponent");
                while (i < s.length() && isDigit(s.charAt(i))) i++;
            }
            return new Num(s.substring(start, i));
        }
        static boolean isDigit(char c) { return c >= '0' && c <= '9'; }
    }

    // ---------- the writer: compact or pretty (2 spaces); escapes like Python's json.dumps(ensure_ascii=False) ----------
    static String write(Object v, boolean pretty) { StringBuilder b = new StringBuilder(); write(v, pretty, 0, b); return b.toString(); }
    static void write(Object v, boolean pretty, int ind, StringBuilder b) {
        if (v == null) b.append("null");
        else if (v instanceof Boolean x) b.append(x ? "true" : "false");
        else if (v instanceof Num n) b.append(n.text());
        else if (v instanceof String x) quote(x, b);
        else if (v instanceof List<?> a) {
            if (a.isEmpty()) { b.append("[]"); return; }
            b.append('[');
            for (int k = 0; k < a.size(); k++) {
                if (k > 0) b.append(',');
                if (pretty) nl(b, ind + 1);
                write(a.get(k), pretty, ind + 1, b);
            }
            if (pretty) nl(b, ind);
            b.append(']');
        } else if (v instanceof Map<?, ?> m) {
            if (m.isEmpty()) { b.append("{}"); return; }
            b.append('{'); int k = 0;
            for (var e : m.entrySet()) {
                if (k++ > 0) b.append(',');
                if (pretty) nl(b, ind + 1);
                quote((String) e.getKey(), b); b.append(pretty ? ": " : ":");
                write(e.getValue(), pretty, ind + 1, b);
            }
            if (pretty) nl(b, ind);
            b.append('}');
        } else throw new IllegalArgumentException("not a JSON value: " + v.getClass());
    }
    static void nl(StringBuilder b, int ind) { b.append('\n'); for (int k = 0; k < ind; k++) b.append("  "); }
    static void quote(String x, StringBuilder b) {
        b.append('"');
        for (int k = 0; k < x.length(); k++) {
            char c = x.charAt(k);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                case '\b' -> b.append("\\b");
                case '\f' -> b.append("\\f");
                default -> {
                    boolean lone = Character.isHighSurrogate(c) ? !(k + 1 < x.length() && Character.isLowSurrogate(x.charAt(k + 1))) : Character.isLowSurrogate(c) && !(k > 0 && Character.isHighSurrogate(x.charAt(k - 1)));
                    if ((c < 0x20 && !BUG.equals("WRITER_NO_CONTROL_ESCAPE")) || lone) b.append(String.format("\\u%04x", (int) c));   // a lone surrogate can't be UTF-8, so escape it
                    else b.append(c);
                }
            }
        }
        b.append('"');
    }

    // ---------- equality that compares numbers by their text (what the parser kept) ----------
    static boolean same(Object a, Object b) { return Objects.equals(write(a, false), write(b, false)); }

    // ---------- random values and broken texts ----------
    static final String CH = "aZ09 _-\"\\/\b\f\n\r\t\u0001\u001f\u00e9\u4e2d\ud83d\ude00\ud800";
    static Object randValue(Random r, int depth) {
        int c = r.nextInt(depth > 4 ? 6 : 9);
        switch (c) {
            case 0: return null;
            case 1: return r.nextBoolean();
            case 2: case 3: return new Num(randNum(r));
            case 4: case 5: return randStr(r);
            case 6: case 7: { List<Object> a = new ArrayList<>(); int n = r.nextInt(5); for (int k = 0; k < n; k++) a.add(randValue(r, depth + 1)); return a; }
            default: { Map<String, Object> m = new LinkedHashMap<>(); int n = r.nextInt(5); for (int k = 0; k < n; k++) m.put(r.nextInt(3) == 0 ? "k" + r.nextInt(3) : randStr(r), randValue(r, depth + 1)); return m; }
        }
    }
    static String randStr(Random r) { StringBuilder b = new StringBuilder(); int n = r.nextInt(6); for (int k = 0; k < n; k++) b.append(CH.charAt(r.nextInt(CH.length()))); return b.toString(); }
    static String randNum(Random r) {
        StringBuilder b = new StringBuilder();
        if (r.nextInt(3) == 0) b.append('-');
        if (r.nextInt(4) == 0) b.append('0'); else { b.append((char) ('1' + r.nextInt(9))); int n = r.nextInt(r.nextInt(5) == 0 ? 25 : 4); for (int k = 0; k < n; k++) b.append((char) ('0' + r.nextInt(10))); }
        if (r.nextInt(3) == 0) { b.append('.'); int n = 1 + r.nextInt(4); for (int k = 0; k < n; k++) b.append((char) ('0' + r.nextInt(10))); }
        if (r.nextInt(4) == 0) { b.append(r.nextBoolean() ? 'e' : 'E'); int s = r.nextInt(3); if (s == 1) b.append('+'); if (s == 2) b.append('-'); b.append(r.nextInt(400)); }
        return b.toString();
    }
    static final String JUNK = "{}[]\",:.-+eE0123456789 \n\ttrufalsn\\/u\u0001x";
    static String mutate(Random r, String t) {
        StringBuilder b = new StringBuilder(t); int edits = 1 + r.nextInt(3);
        for (int k = 0; k < edits; k++) {
            int op = r.nextInt(5), at = b.length() == 0 ? 0 : r.nextInt(b.length() + (op == 0 ? 1 : 0));
            if (op == 3) { int c = Math.max(b.lastIndexOf("]"), b.lastIndexOf("}")); if (c > 0) b.insert(c, ','); continue; }   // a trailing comma
            if (op == 4) { int q = b.indexOf("\""); if (q >= 0) b.insert(q + 1, r.nextBoolean() ? "\\/" : "0"); continue; }   // an escaped slash, or a stray digit, inside the first string
            if (op == 0) b.insert(at, JUNK.charAt(r.nextInt(JUNK.length())));
            else if (op == 1 && b.length() > 0) b.deleteCharAt(Math.min(at, b.length() - 1));
            else if (b.length() > 0) b.setCharAt(Math.min(at, b.length() - 1), JUNK.charAt(r.nextInt(JUNK.length())));
        }
        return b.toString();
    }
    static Random rnd(long seed) { return new Random(seed * 0x9E3779B97F4A7C15L); }

    // ---------- the hand-written expectations: input -> canonical output, or "ERR" ----------
    static final String[][] CASES = {
        {"null", "null"}, {" true ", "true"}, {"0", "0"}, {"-0", "-0"}, {"-0.0e-0", "-0.0e-0"}, {"1E400", "1E400"}, {"123456789012345678901234567890", "123456789012345678901234567890"},
        {"01", "ERR"}, {"-", "ERR"}, {"1.", "ERR"}, {".5", "ERR"}, {"+1", "ERR"}, {"1e", "ERR"}, {"1e+", "ERR"}, {"0x10", "ERR"}, {"NaN", "ERR"}, {"Infinity", "ERR"},
        {"\"a\\/b\"", "\"a/b\""}, {"\"\\u00e9\\uD83D\\uDE00\"", "\"\u00e9\ud83d\ude00\""}, {"\"\\ud800\"", "\"\\ud800\""}, {"\"tab\there\"", "ERR"}, {"\"\\x\"", "ERR"}, {"\"\\u12g4\"", "ERR"}, {"\"open", "ERR"},
        {"\"\\u0001\"", "\"\\u0001\""}, {"[]", "[]"}, {"[1,]", "ERR"}, {"[,1]", "ERR"}, {"[1 2]", "ERR"}, {"{}", "{}"}, {"{\"a\":1,}", "ERR"}, {"{a:1}", "ERR"}, {"{\"a\" 1}", "ERR"},
        {"{\"a\":1,\"a\":2}", "{\"a\":2}"}, {"{\"b\":1,\"a\":2}", "{\"b\":1,\"a\":2}"}, {"[1] [2]", "ERR"}, {"", "ERR"}, {"  ", "ERR"}, {"tru", "ERR"}, {"nulls", "ERR"},
        {"[[[[[[[[[[1]]]]]]]]]]", "[[[[[[[[[[1]]]]]]]]]]"}, {"[".repeat(100_000) + "]".repeat(100_000), "ERR"}, {"[".repeat(512) + "]".repeat(512), "[".repeat(512) + "]".repeat(512)},
    };
    static String outcome(String in) {
        try { return write(Parser.parse(in), false); }
        catch (JsonException e) { return "ERR"; }
        catch (StackOverflowError e) { return "StackOverflowError"; }
        catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }
    static String msg(String in) { try { Parser.parse(in); return "ok"; } catch (JsonException e) { return e.getMessage(); } }

    // all checks; returns {cases wrong, round trips wrong, fuzz crashes (non-JsonException), prettyWrong}
    static int[] checks(int n, long seed0) {
        int caseBad = 0, rtBad = 0, crash = 0, prettyBad = 0;
        for (String[] c : CASES) if (!outcome(c[0]).equals(c[1])) caseBad++;
        for (int t = 0; t < n; t++) {
            Random r = rnd(seed0 + t);
            Object v = randValue(r, 0);
            String compact = write(v, false), pretty = write(v, true);
            if (!outcome(compact).equals(compact)) rtBad++;
            if (!outcome(pretty).equals(compact)) prettyBad++;
            String broken = mutate(r, compact), o = outcome(broken);
            if (!o.equals("ERR") && !o.startsWith("ok") && (o.endsWith("Error") || o.endsWith("Exception"))) crash++;
        }
        return new int[]{caseBad, rtBad, crash, prettyBad};
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { BUG = args.length > 1 ? args[1] : ""; dump(); return; }
        if (args.length > 0 && args[0].equals("cases")) { for (String[] c : CASES) System.out.println(hex(c[0]) + "\t" + (c[1].equals("ERR") ? "ERR" : hex(c[1]))); return; }   // for xcheck.py
        System.out.println("== 1. Parse and write ==");
        String doc = "{\"id\": 42, \"name\": \"Ad\u00e9la \\\"A\\\"\", \"tags\": [\"x\", \"y\\n\"], \"price\": -12.50e+1, \"ok\": true, \"none\": null, \"nested\": {\"a\": [], \"b\": {}}}";
        Object v = Parser.parse(doc);
        System.out.println("input:   " + doc);
        System.out.println("compact: " + write(v, false));
        System.out.println("pretty:\n" + write(v, true));
        Map<?, ?> m = (Map<?, ?>) v; Num price = (Num) m.get("price");
        System.out.println("price kept as text " + price.text() + " -> BigDecimal " + price.decimal() + " -> double " + price.asDouble());
        Num big = (Num) Parser.parse("12345678901234567890.12345678901234567890");
        System.out.println("12345678901234567890.12345678901234567890 as double: " + big.asDouble() + " (digits lost); as BigDecimal: " + big.decimal().toPlainString());
        System.out.println("key order kept: " + m.keySet());

        System.out.println("\n== 2. Errors with line and column ==");
        for (String bad : new String[]{"{\"a\": 1,\n \"b\": }", "[1, 2,\n\n   3 4]", "\"tab\there\"", "{\"a\":01}", "[\"\\q\"]", "[1, 2", "{\"a\" 1}", "true false"})
            System.out.printf("%-26s -> %s%n", "\"" + bad.replace("\n", "\\n").replace("\t", "\\t") + "\"", msg(bad));
        System.out.println("600 nested arrays -> " + msg("[".repeat(600) + "]".repeat(600)));

        System.out.println("\n== 3. The hand-written cases ==");
        int ok = 0; StringBuilder fails = new StringBuilder();
        for (String[] c : CASES) { String o = outcome(c[0]); if (o.equals(c[1])) ok++; else fails.append(c[0]).append(" -> ").append(o).append("; "); }
        System.out.println(ok + " of " + CASES.length + " cases as expected " + fails);

        System.out.println("\n== 4. Random values and broken texts ==");
        int[] r = checks(3000, 100_000);
        System.out.printf("3,000 random values: compact round trips wrong %d, pretty round trips wrong %d; 3,000 broken texts: crashes other than a JSON error %d%n", r[1], r[3], r[2]);
        int accepted = 0; for (int t = 0; t < 3000; t++) { Random rr = rnd(100_000 + t); Object x = randValue(rr, 0); if (!outcome(mutate(rr, write(x, false))).equals("ERR")) accepted++; }
        System.out.printf("of the broken texts, %,d still parse (an edit can leave valid JSON, e.g. a digit added to a number); the Python check below decides who is right%n", accepted);

        System.out.println("\n== 5. Planted bugs ==");
        String[] bugs = {"TRAILING_DATA_OK", "NO_DEPTH_LIMIT", "DUP_KEY_FIRST_WINS", "TRAILING_COMMA_OK", "CONTROL_CHAR_OK", "NO_SLASH_ESCAPE", "LEADING_ZERO_OK", "EMPTY_FRACTION_OK", "WRITER_NO_CONTROL_ESCAPE"};
        int caught = 0;
        for (String b : bugs) {
            BUG = b; int[] x = checks(3000, 100_000); BUG = "";
            int tot = x[0] + x[1] + x[2] + x[3]; if (tot > 0) caught++;
            System.out.printf("%-26s cases %d, round trips %d, pretty %d, crashes %d%n", b, x[0], x[1], x[3], x[2]);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }

    // for xcheck.py: 2,000 valid texts (compact or pretty) and 2,000 broken ones; hex(UTF-8 input) TAB verdict TAB hex(canonical)
    static void dump() {
        StringBuilder out = new StringBuilder();
        for (int t = 0; t < 4000; t++) {
            Random r = rnd(200_000 + t); Object v = randValue(r, 0);
            String text = t % 2 == 0 ? write(v, r.nextBoolean()) : mutate(r, write(v, false));
            text = new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);   // an edit can split a surrogate pair; send Java and Python the same (UTF-8-safe) text
            String o = outcome(text);
            out.append(hex(text)).append('\t').append(o.equals("ERR") ? "ERR" : "OK").append('\t').append(o.equals("ERR") ? "" : hex(o)).append('\n');
        }
        System.out.print(out);
    }
    static String hex(String s) { StringBuilder b = new StringBuilder(); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x)); return b.toString(); }
}
```

Real output (JDK 21):

```text
== 1. Parse and write ==
input:   {"id": 42, "name": "Adéla \"A\"", "tags": ["x", "y\n"], "price": -12.50e+1, "ok": true, "none": null, "nested": {"a": [], "b": {}}}
compact: {"id":42,"name":"Adéla \"A\"","tags":["x","y\n"],"price":-12.50e+1,"ok":true,"none":null,"nested":{"a":[],"b":{}}}
pretty:
{
  "id": 42,
  "name": "Adéla \"A\"",
  "tags": [
    "x",
    "y\n"
  ],
  "price": -12.50e+1,
  "ok": true,
  "none": null,
  "nested": {
    "a": [],
    "b": {}
  }
}
price kept as text -12.50e+1 -> BigDecimal -125.0 -> double -125.0
12345678901234567890.12345678901234567890 as double: 1.2345678901234567E19 (digits lost); as BigDecimal: 12345678901234567890.12345678901234567890
key order kept: [id, name, tags, price, ok, none, nested]

== 2. Errors with line and column ==
"{"a": 1,\n "b": }"        -> unexpected '}' at 2:7
"[1, 2,\n\n   3 4]"        -> expected ',' or ']' at 3:6
""tab\there""              -> control character U+0009 in a string at 1:5
"{"a":01}"                 -> leading zero at 1:7
"["\q"]"                   -> bad escape '\q' at 1:4
"[1, 2"                    -> unexpected end of input at 1:6
"{"a" 1}"                  -> expected ':' but found '1' at 1:6
"true false"               -> unexpected 'f' after the value at 1:6
600 nested arrays -> nesting deeper than 512 at 1:513

== 3. The hand-written cases ==
43 of 43 cases as expected 

== 4. Random values and broken texts ==
3,000 random values: compact round trips wrong 0, pretty round trips wrong 0; 3,000 broken texts: crashes other than a JSON error 0
of the broken texts, 932 still parse (an edit can leave valid JSON, e.g. a digit added to a number); the Python check below decides who is right

== 5. Planted bugs ==
TRAILING_DATA_OK           cases 3, round trips 0, pretty 0, crashes 0
NO_DEPTH_LIMIT             cases 1, round trips 0, pretty 0, crashes 0
DUP_KEY_FIRST_WINS         cases 1, round trips 0, pretty 0, crashes 0
TRAILING_COMMA_OK          cases 2, round trips 0, pretty 0, crashes 0
CONTROL_CHAR_OK            cases 1, round trips 0, pretty 0, crashes 0
NO_SLASH_ESCAPE            cases 1, round trips 0, pretty 0, crashes 0
LEADING_ZERO_OK            cases 1, round trips 0, pretty 0, crashes 0
EMPTY_FRACTION_OK          cases 1, round trips 0, pretty 0, crashes 0
WRITER_NO_CONTROL_ESCAPE   cases 1, round trips 413, pretty 413, crashes 0
9/9 planted bugs caught
```

---

## 8. How the built-in pieces work inside

**One-line summary:** the parser leans on `String.charAt`, `StringBuilder`, `LinkedHashMap` and `BigDecimal`; know what each costs.

| Built-in | What it does inside | Cost |
|---|---|---|
| `String.charAt(i)` | Reads one byte (Latin-1 strings) or one 2-byte char (UTF-16 strings) from the backing array, after a bounds check | O(1) |
| `String.startsWith(w, i)` | Compares w's chars at offset i | O(len w) |
| `String.substring(a, b)` | Copies the chars into a new array (since JDK 7u6, no sharing) | O(b − a) |
| `StringBuilder.append` | Writes into a growable array; when full, allocates about twice the size and copies | amortised O(1) per char |
| `String +=` in a loop | Each step builds a brand-new String of the whole text so far | O(n²) total |
| `LinkedHashMap.put` | A `HashMap` entry plus before/after links; a repeated key replaces the value and keeps its position | O(1) average |
| `ArrayList.add` | Array that grows by 1.5× | amortised O(1) |
| `Character.digit(c, 16)` | Value of a hex digit, −1 if not one | O(1) |
| `new BigDecimal(text)` | Parses the digits into an unscaled `BigInteger` (or a long when small) and a scale | O(digits) |
| `Double.parseDouble(text)` | Correctly rounded decimal → binary conversion (`FloatingDecimal`) | O(digits); the rare hard cases use big integers |
| `String.format("%04x")` | Parses the format each call; slow, so used only for the rare control characters | about µs |
| Thread stack | Each Java call pushes a frame (locals, return address); the size is fixed when the thread starts (`-Xss` or the `Thread` constructor) | `StackOverflowError` when full |

- **The one copy per string:** `string()` appends to a `StringBuilder`, then `toString()` copies once. A faster parser scans ahead for the closing quote and, if there was no backslash, takes `substring` directly (one copy instead of two); Jackson works on byte buffers and does similar tricks (as I know it).
- **Why `LinkedHashMap` and not `TreeMap`:** sorting keys would change the document's order and cost O(log n) per key.

---

## 9. Dry run: parsing `{"a": [1, -0.5e2], "b": "x\"y"}`

**One-line summary:** follow the index through the text, the calls and the depth.

Positions (0-based index `i`; `_` is a space):

```text
char:  {  "  a  "  :  _  [  1  ,  _  -  0  .  5  e  2  ]  ,  _  "  b  "  :  _  "  x  \  "  y  "  }
i:     0  1  2  3  4  5  6  7  8  9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30
```

| Step | Call | What it sees | Effect |
|---|---|---|---|
| 1 | `parse` → `ws()` | `{` at 0 | nothing to skip |
| 2 | `value()` | `{` | → `object()`; depth 1; i = 1 |
| 3 | `object()` | `"` | `string()` reads `a`, stops after the closing quote; i = 4 |
| 4 | `ws(); expect(':'); ws()` | `:` then a space | i = 6 |
| 5 | `value()` | `[` | → `array()`; depth 2; i = 7 |
| 6 | `array()` → `value()` | `1` | `number()`: no `-`; `1` is not `0`, so read digits; no `.`, no `e`; returns `Num("1")`; i = 8 |
| 7 | `array()` | `,` | another element; `ws()` skips the space |
| 8 | `value()` → `number()` | `-0.5e2` | `-`, then `0` (next must not be a digit: it is `.`, fine), `.5`, `e2`; returns `Num("-0.5e2")` (not −50: the text is kept) |
| 9 | `array()` | `]` | done; depth back to 1; returns `[1, -0.5e2]` |
| 10 | `object()` | `,` | `m.put("a", [...])`; next member |
| 11 | `string()` for the key | `b` | key `b` |
| 12 | `value()` → `string()` | `x \ " y "` | `x`; `\` → escape, next char `"` → append `"`; `y`; `"` → end. Value `x"y` |
| 13 | `object()` | `}` | done; depth 0 |
| 14 | `parse` | end of text | no trailing data: success |

Writing it back compact: `{"a":[1,-0.5e2],"b":"x\"y"}`: the `"` inside the value is escaped again, and the number comes back exactly as written. Pretty, 2 spaces:

```text
{
  "a": [
    1,
    -0.5e2
  ],
  "b": "x\"y"
}
```

**An error by hand:** `"[1, 2,\n\n   3 4]"`. After `3`, `array()` skips the space and sees `4`: neither `,` nor `]`. It throws at i = 13 (the characters are `[` 0, `1` 1, `,` 2, space 3, `2` 4, `,` 5, `\n` 6, `\n` 7, three spaces 8–10, `3` 11, space 12, `4` 13). `err()` counts: two `\n` before index 13 → line 3; the last newline is at 7, so the column is 13 − 7 = 6. The program prints `expected ',' or ']' at 3:6`.

**A number by hand:** `-12.50e+1` → `BigDecimal` unscaled −1250, scale 2, then ×10¹ → −125.0 (scale 1). The `double` is −125.0. Both print the same here; they differ for `12345678901234567890.12345678901234567890` (double `1.2345678901234567E19`).

---

## 10. Sizes and speed, measured

**One-line summary:** 113–186 MB/s parsing, `+=` about 50× slower than a builder, numbers cheap to keep as text, and the stack is the limit without a depth check.

```java
import java.math.BigDecimal;
import java.util.*;

public class JsonTimed {
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    static volatile Object sink;
    public static void main(String[] a) {
        // 1. a 20 MB-ish document: 100,000 order objects
        Random r = new Random(100);
        List<Object> orders = new ArrayList<>();
        for (int i = 0; i < 100_000; i++) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", new JsonLab.Num(String.valueOf(1_000_000 + i)));
            o.put("customer", "user-" + r.nextInt(50_000) + (r.nextInt(10) == 0 ? " \"vip\"\n" : ""));
            o.put("amount", new JsonLab.Num(r.nextInt(100_000) + "." + String.format("%02d", r.nextInt(100))));
            o.put("paid", r.nextBoolean());
            List<Object> items = new ArrayList<>(); for (int k = 0; k < 1 + r.nextInt(4); k++) { Map<String, Object> it = new LinkedHashMap<>(); it.put("sku", "SKU" + r.nextInt(9999)); it.put("qty", new JsonLab.Num(String.valueOf(1 + r.nextInt(5)))); items.add(it); }
            o.put("items", items); o.put("note", r.nextInt(5) == 0 ? null : "ok");
            orders.add(o);
        }
        String compact = JsonLab.write(orders, false), pretty = JsonLab.write(orders, true);
        System.out.printf("document: 100,000 orders, compact %,d chars, pretty %,d chars%n", compact.length(), pretty.length());
        System.out.println("round trip equal: " + JsonLab.write(JsonLab.Parser.parse(compact), false).equals(compact) + ", pretty parses to the same: " + JsonLab.write(JsonLab.Parser.parse(pretty), false).equals(compact));
        for (int w = 0; w < 3; w++) { sink = JsonLab.Parser.parse(compact); sink = JsonLab.write(orders, false); }
        double tp = best(5, () -> sink = JsonLab.Parser.parse(compact)), tpp = best(5, () -> sink = JsonLab.Parser.parse(pretty));
        double tw = best(5, () -> sink = JsonLab.write(orders, false)), twp = best(5, () -> sink = JsonLab.write(orders, true));
        System.out.printf("parse compact %.1f ms (%.0f MB/s of chars), parse pretty %.1f ms; write compact %.1f ms, write pretty %.1f ms%n", tp, compact.length() / 1e3 / tp, tpp, tw, twp);

        // 2. numbers: keep the text, or convert
        String[] nums = new String[1_000_000]; for (int i = 0; i < nums.length; i++) nums[i] = r.nextInt(1_000_000) + "." + r.nextInt(1000);
        for (int w = 0; w < 3; w++) { conv(nums, 0); conv(nums, 1); conv(nums, 2); }
        double t0 = best(5, () -> sink = conv(nums, 0)), t1 = best(5, () -> sink = conv(nums, 1)), t2 = best(5, () -> sink = conv(nums, 2));
        System.out.printf("1,000,000 numbers: keep the text (wrap it in a Num) %.1f ms, Double.parseDouble %.1f ms, new BigDecimal %.1f ms%n", t0, t1, t2);
        System.out.println("0.1 + 0.2 as doubles = " + (Double.parseDouble("0.1") + Double.parseDouble("0.2")) + ", as BigDecimal = " + new BigDecimal("0.1").add(new BigDecimal("0.2")));

        // 3. building the output: StringBuilder against String +=
        List<Object> small = orders.subList(0, 4000);
        for (int w = 0; w < 2; w++) { sink = JsonLab.write(small, false); sink = concat(small); }
        double sb = best(3, () -> sink = JsonLab.write(small, false)), pl = best(3, () -> sink = concat(small));
        System.out.printf("4,000 orders: StringBuilder writer %.2f ms, String += per order %.1f ms (same text: %b)%n", sb, pl, concat(small).equals(JsonLab.write(small, false)));

        // 4. how deep the recursion goes without the depth limit (measured in a thread with a 512 KB stack)
        int[] deepest = new int[1];
        Thread th = new Thread(null, () -> {
            JsonLab.BUG = "NO_DEPTH_LIMIT"; int lo = 1, hi = 200_000;
            while (lo < hi) { int mid = (lo + hi + 1) / 2; try { JsonLab.Parser.parse("[".repeat(mid) + "]".repeat(mid)); lo = mid; } catch (StackOverflowError e) { hi = mid - 1; } }
            deepest[0] = lo; JsonLab.BUG = "";
        }, "deep", 512 * 1024);
        th.start(); try { th.join(); } catch (InterruptedException e) { }
        System.out.printf("without the limit, a 512 KB stack parsed at most %,d nested arrays before StackOverflowError%n", deepest[0]);
    }
    static Object conv(String[] s, int how) { double d = 0; int n = 0; for (String x : s) { if (how == 0) n += new JsonLab.Num(x).text().length(); else if (how == 1) d += Double.parseDouble(x); else n += new BigDecimal(x).scale(); } return d + n; }
    static String concat(List<Object> xs) { String s = "["; for (int i = 0; i < xs.size(); i++) s += (i > 0 ? "," : "") + JsonLab.write(xs.get(i), false); return s + "]"; }
}
```

Real output (JDK 21):

```text
document: 100,000 orders, compact 14,960,436 chars, pretty 27,203,881 chars
round trip equal: true, pretty parses to the same: true
parse compact 80.2 ms (186 MB/s of chars), parse pretty 108.8 ms; write compact 93.0 ms, write pretty 119.8 ms
1,000,000 numbers: keep the text (wrap it in a Num) 3.6 ms, Double.parseDouble 45.7 ms, new BigDecimal 35.8 ms
0.1 + 0.2 as doubles = 0.30000000000000004, as BigDecimal = 0.3
4,000 orders: StringBuilder writer 2.88 ms, String += per order 166.0 ms (same text: true)
without the limit, a 512 KB stack parsed at most 3,278 nested arrays before StackOverflowError
```

- **Parse:** a 15.0-million-character compact document (100,000 orders) in 80.2–132.8 ms (113–186 MB/s of characters); the 27.2-million-character pretty version in 93.5–108.8 ms. Pretty has 1.8× the characters but took about as long (the run-to-run noise is larger than the difference: the compact parse is timed first, right after building and writing two big texts, and its slowest runs are probably garbage collection; I did not measure that), because whitespace is skipped in a tight loop. Most of the time goes into building maps, lists and strings, not into reading characters.
- **Write:** 92.2–104.3 ms compact and 112.7–121.3 ms pretty: about the same as parsing, because both are dominated by creating or walking 100,000 maps and appending characters.
- **Numbers:** wrapping a million number texts in `Num` took 1.8–3.6 ms; converting them took 34.0–45.7 ms with `Double.parseDouble` and 33.6–36.6 ms with `new BigDecimal`. Text first, convert when needed, costs nothing when the field is never read.
- **`+=` against a builder:** 2.74–3.01 ms with the `StringBuilder` writer against 151.9–166.0 ms appending each order's text with `+=` for 4,000 orders (the same text). Each `+=` copies everything so far; the total is quadratic.
- **Depth:** without the limit, the parser ran in a thread with a 512 KB stack until `StackOverflowError` at 3,278 nested arrays (a binary search over depths). Each level is a `value()` frame plus an `array()` frame. With the default thread stack (often 1 MB on 64-bit Linux, as I know it) it is roughly twice that, and the main thread's stack may differ again; the limit of 512 is far below all of these.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026 against the compiled classes; it calls `java JsonLab dump [BUG]` once per build):

```python
# an independent check with Python's json module (strict, no NaN/Infinity), numbers kept as their text, and my own canonical writer;
# usage: python3 xcheck.py <classdir> [BUG ...]  -> for each build, how many of 4,000 texts get a different verdict or value
import json, subprocess, sys
class Num(str): pass
def bad_const(x): raise ValueError('constant ' + x)
def canon(v):
    if v is None: return 'null'
    if v is True: return 'true'
    if v is False: return 'false'
    if isinstance(v, Num): return str(v)
    if isinstance(v, str): return q(v)
    if isinstance(v, list): return '[' + ','.join(canon(x) for x in v) + ']'
    return '{' + ','.join(q(k) + ':' + canon(x) for k, x in v.items()) + '}'
ESC = {'"': '\\"', '\\': '\\\\', '\n': '\\n', '\r': '\\r', '\t': '\\t', '\b': '\\b', '\f': '\\f'}
def q(s):
    out = []
    for c in s:
        o = ord(c)
        if c in ESC: out.append(ESC[c])
        elif o < 0x20 or 0xD800 <= o <= 0xDFFF: out.append('\\u%04x' % o)   # a code point in the surrogate range here is a lone surrogate (pairs were joined)
        else: out.append(c)
    return '"' + ''.join(out) + '"'
def py(text):
    try: return canon(json.loads(text, parse_int=Num, parse_float=Num, parse_constant=bad_const))
    except (ValueError, RecursionError): return None
sys.setrecursionlimit(5000)   # my canon() needs 2 Python frames per level; the default 1,000 would refuse the 512-deep case
cases = subprocess.run(['java', '-cp', sys.argv[1], 'JsonLab', 'cases'], capture_output=True, text=True, check=True).stdout.splitlines()
same = 0
for l in cases:
    h, e = l.split('\t')
    p = py(bytes.fromhex(h).decode('utf-8', 'surrogatepass'))
    same += (p is None and e == 'ERR') or (p is not None and e != 'ERR' and p == bytes.fromhex(e).decode('utf-8', 'surrogatepass'))
print(f'hand cases: Python gives the expected result for {same} of {len(cases)}')
for bug in [''] + sys.argv[2:]:
    lines = subprocess.run(['java', '-Xss8m', '-cp', sys.argv[1], 'JsonLab', 'dump'] + ([bug] if bug else []), capture_output=True, text=True, check=True).stdout.splitlines()
    diff = acc = 0
    for l in lines:
        h, verdict, c = (l.split('\t') + [''])[:3]
        text = bytes.fromhex(h).decode('utf-8'); exp = py(text)
        got = None if verdict == 'ERR' else bytes.fromhex(c).decode('utf-8')
        if exp is not None: acc += 1
        if got != exp: diff += 1
    print(f'{bug or "the real parser"}: {diff} of {len(lines)} texts differ from Python (Python accepts {acc})')
```

Output:

```text
hand cases: Python gives the expected result for 43 of 43
the real parser: 0 of 4000 texts differ from Python (Python accepts 2653)
TRAILING_DATA_OK: 184 of 4000 texts differ from Python (Python accepts 2653)
NO_DEPTH_LIMIT: 0 of 4000 texts differ from Python (Python accepts 2653)
DUP_KEY_FIRST_WINS: 1 of 4000 texts differ from Python (Python accepts 2653)
TRAILING_COMMA_OK: 68 of 4000 texts differ from Python (Python accepts 2653)
CONTROL_CHAR_OK: 8 of 4000 texts differ from Python (Python accepts 2653)
NO_SLASH_ESCAPE: 72 of 4000 texts differ from Python (Python accepts 2653)
LEADING_ZERO_OK: 6 of 4000 texts differ from Python (Python accepts 2653)
EMPTY_FRACTION_OK: 1 of 4000 texts differ from Python (Python accepts 2653)
WRITER_NO_CONTROL_ESCAPE: 0 of 4000 texts differ from Python (Python accepts 2322)
```

- **The real parser agrees with Python on every one of the 4,000 texts**, both on accept/refuse and on the canonical output.
- **Six planted parser bugs show up as differences**, because Python refuses what they accept or accepts what they refuse: `TRAILING_DATA_OK` 184, `NO_SLASH_ESCAPE` 72, `TRAILING_COMMA_OK` 68, `CONTROL_CHAR_OK` 8, `LEADING_ZERO_OK` 6, `DUP_KEY_FIRST_WINS` 1, `EMPTY_FRACTION_OK` 1. Small counts mean the random edits rarely make that exact mistake, which is why the hand cases matter.
- **Two show 0 here, honestly:** `NO_DEPTH_LIMIT`, because no random text is nested more than 512 deep (the 100,000-deep hand case catches it); and `WRITER_NO_CONTROL_ESCAPE`, because it is a writer bug: the texts it writes contain raw control characters, Python refuses them, and so does the Java parser (Python accepts 2,322 instead of 2,653). `JsonLab` catches it in 413 round trips.

---

## 11. Extensibility: likely follow-ups

1. **"Bind JSON to my `Order` class."** Data binding: for each class, find its fields or constructor (reflection, or a record's components), then map keys to them, converting `Num` to the field's type. Jackson does this with cached per-class serializers and deserializers, annotations for names (`@JsonProperty`) and unknown-key handling (`FAIL_ON_UNKNOWN_PROPERTIES`, on by default, as I know it).
2. **"The file is 20 GB."** Don't build a tree. A streaming (pull) parser: `nextToken()` returns `START_OBJECT`, `FIELD_NAME`, `VALUE_NUMBER`… and the caller keeps only what it needs. Our parser becomes a state machine over a `Reader` with a small buffer, and the call stack becomes an explicit stack of "inside array/object".
3. **"Allow comments and trailing commas in config files."** JSON5 or a lenient mode: `ws()` also skips `//…` and `/*…*/`; `array()`/`object()` accept `,]` (exactly the `TRAILING_COMMA_OK` bug, now a feature behind a flag). Never enable it for data from other services.
4. **"Ids above 2⁵³ change in the browser."** JavaScript numbers are doubles. Send 64-bit ids as strings (`"id":"9007199254740993"`); our parser keeps them exact either way.
5. **"Errors should say which field."** Keep a path stack (`$.orders[3].amount`) as you descend; push the key or index in `object()`/`array()`, include it in the message.
6. **"Parse bytes, not a String."** Decode UTF-8 as you go (RFC 8259 requires UTF-8 between systems), refuse invalid sequences, and avoid building the whole `String` first.
7. **"Sort the keys for signing."** Canonical JSON (RFC 8785, JCS): sorted keys, numbers in a fixed shortest form, fixed escapes; then the same value always gives the same bytes to sign.

---

## 12. Common mistakes

1. **Accepting trailing data.** Parsing `[1] [2]` as `[1]` and ignoring the rest hides concatenated or truncated messages (`TRAILING_DATA_OK`: 3 cases, 184 Python differences).
2. **No depth limit.** One request of 100,000 `[` kills the thread with `StackOverflowError` (`NO_DEPTH_LIMIT`).
3. **Parsing numbers into `double`.** Money and 64-bit ids silently change.
4. **Leading zeros, `1.`, `.5`, `+1`.** All invalid; the number grammar is stricter than `Double.parseDouble` (which accepts `+1`, `.5`, `1.`, ` 1 `, `NaN`, `0x1p3`). Don't hand the raw token to `parseDouble` and call that validation.
5. **Forgetting `\/`.** It is a legal escape, rarely used; a parser that refuses it fails on some PHP and older JavaScript output (`NO_SLASH_ESCAPE`).
6. **Raw control characters.** A raw tab or newline inside a string is invalid JSON; accepting it (`CONTROL_CHAR_OK`) means accepting what other parsers refuse, and writing it (`WRITER_NO_CONTROL_ESCAPE`) means producing what they refuse.
7. **`\u` escapes and surrogates.** `\ud83d\ude00` is two escapes that make one character; a parser that converts each to a code point separately gets garbage. In Java, appending two `char`s is exactly right.
8. **`String +=` in the writer.** Quadratic.
9. **Reading past the end.** Every `charAt` needs a bounds check or a `peek()` that throws "unexpected end of input"; otherwise `[1, 2` gives `StringIndexOutOfBoundsException` instead of a JSON error (the fuzz check counts those as crashes: 0).
10. **First key wins in one service, last in another.** A real class of security bugs; pick one and test it.

---

## 13. Every-corner checklist

| Input | Expected | Why |
|---|---|---|
| `-0`, `-0.0e-0` | kept as written | valid; text model keeps the sign |
| `1E400` | kept | valid JSON; a `double` would be Infinity |
| 30-digit integer | kept exactly | beyond `long` |
| `01`, `-`, `1.`, `.5`, `+1`, `1e`, `1e+`, `0x10` | error | number grammar |
| `NaN`, `Infinity` | error | not JSON (JavaScript writes `null` for them) |
| `"a\/b"` | `"a/b"` | the solidus escape |
| `"\u00e9\uD83D\uDE00"` | `"é😀"` | hex is case-insensitive; a pair makes one character |
| `"\ud800"` | written back as `"\ud800"` | a lone surrogate can't be UTF-8 |
| raw tab in a string | error at its column | control characters must be escaped |
| `"\x"`, `"\u12g4"`, `"open` | error | bad escape, bad hex, unterminated |
| `"\u0001"` | written back as `"\u0001"` | writer escapes controls |
| `[1,]`, `[,1]`, `[1 2]`, `{"a":1,}`, `{a:1}`, `{"a" 1}` | error | separators and quoted keys |
| `{"a":1,"a":2}` | `{"a":2}` | last wins (our choice) |
| `{"b":1,"a":2}` | same order | insertion order kept |
| `[1] [2]`, `nulls`, `tru` | error | trailing data, exact literals |
| empty or only spaces | error | a value is required |
| 512 nested arrays | parses | at the limit |
| 513+ nested arrays | error `nesting deeper than 512` | depth limit |
| 100,000 nested arrays | error, no `StackOverflowError` | the limit is checked before recursing deeper |

---

## 14. Interview questions with answers

1. **Why recursive descent for JSON?** The grammar is LL(1): one character tells you which rule comes next, and nesting maps onto recursion. The code mirrors the grammar, so it is easy to check against the RFC.
2. **What does the call stack have to do with it?** It holds the path from the root to where you are. Deep input means a deep stack; limit depth or use an explicit stack.
3. **How do you report line and column cheaply?** Keep only the index while parsing; on error, count newlines before it. Errors are rare, so the O(n) count doesn't matter.
4. **Why keep numbers as strings?** Exactness (money, ids above 2⁵³, more than 17 significant digits), and laziness (unread fields cost nothing). Convert with `BigDecimal`, `Long.parseLong` or `Double.parseDouble` as the field requires.
5. **What must a JSON writer escape?** `"`, `\` and U+0000–U+001F. `/` may be escaped (handy inside HTML `<script>`), non-ASCII may be written as `\uXXXX` or as UTF-8.
6. **How do you write a character above U+FFFF as an escape?** As its surrogate pair: 😀 U+1F600 → `\ud83d\ude00`. In Java the `String` already holds the two chars.
7. **Tree parser or streaming parser?** Tree when the document fits in memory and you need random access; streaming for huge inputs or when you need only a few fields; data binding (Jackson `ObjectMapper`) when you map to classes.
8. **Is JSON key order meaningful?** Not by the RFC. Keep it for humans (`LinkedHashMap`); never rely on it between systems; sort it for canonical forms (signing, hashing).
9. **What goes wrong with duplicate keys?** Parsers disagree (first, last, error), so a security check and the code that acts can see different values. Choose one; reject duplicates for security-sensitive input.
10. **How would you make it faster?** Work on bytes, not chars; find string ends with a fast scan and copy once; avoid boxing numbers; reuse buffers; intern common keys; streaming for big inputs. SIMD parsers (simdjson) find structural characters 32–64 bytes at a time (as I know it).
11. **How do you test a parser?** Hand cases from the grammar (both valid and invalid), round trips of random values, random edits of valid text checking you only ever throw your own exception, and a second, independent parser as an oracle (here: Python, 4,000 texts, 0 differences).
12. **What does `JSON.stringify` do with `NaN` or `undefined`?** As I know it: `NaN` and `Infinity` become `null`; `undefined` and functions are dropped from objects and become `null` in arrays. Our writer has no such values: `Num` is always valid text.

---

## 15. Scenario-based questions

1. **"After a deploy, some payment amounts are off by a cent."** A service started parsing amounts into `double` and formatting them back. Parse to `BigDecimal` (or keep text), use integer minor units (cents) on the wire, and add a test with `0.1 + 0.2`-style values.
2. **"Our API crashed with `StackOverflowError` from one request."** Unlimited nesting. Add a depth limit at parse time (Jackson's `StreamReadConstraints.maxNestingDepth`), cap request size at the gateway, and treat `StackOverflowError` as a 400, not a crash.
3. **"Two services read the same JSON and disagree on the user's role."** Duplicate keys with first-wins in one and last-wins in the other. Reject duplicates on that path, and align the parser settings.
4. **"Config errors say only 'invalid JSON'."** Add line:column and a JSON path, and show the offending line with a caret. People fix configs at 2 a.m.; the error message is the user interface.
5. **"Parsing a 2 GB export runs out of memory."** Switch to streaming: read one record at a time (`JsonParser` over an `InputStream`), or ask for JSON Lines (one value per line) so any line reader works.
6. **"Our JSON breaks inside an HTML page."** A string contained `</script>`. Escape `/` (or `<`) when embedding JSON in HTML; the `\/` escape exists for this.

---

## 16. Quick revision

**One-line summary:** the whole day in a few lines.

- One method per rule: `value` dispatches on one character to `object`, `array`, `string`, `number`, or a literal.
- After the value: only whitespace. Whitespace: space, tab, `\n`, `\r`.
- Strings: 8 escapes + `\uXXXX`; no raw char below U+0020; pairs are two escapes.
- Numbers: `-? (0 | [1-9]\d*) (\.\d+)? ([eE][+-]?\d+)?`; keep the text; convert with `BigDecimal` for money.
- Objects: quoted keys, `LinkedHashMap`, last duplicate wins (say it); no trailing commas.
- Depth limit (512) before recursing; errors as line:column computed on failure.
- Writer: `StringBuilder`; escape `"`, `\`, controls (and lone surrogates).
- Measured: 113–186 MB/s parsing, `+=` about 50× slower than a builder, Python agrees on 4,000/4,000 texts, 9/9 planted bugs caught.
