# Backend Day 135: How `java.text.MessageFormat` and `ChoiceFormat` Work Inside (a pattern like `"Hello {0}, you have {1} new messages."` is cut **once** into plain text plus a list of "argument N goes at offset K, formatted by F"; formatting then walks that list, so `'` is a quote character, `{n}` with no argument prints `{n}` itself, `null` prints `null`, a number with no type still gets a locale `NumberFormat`, and a choice result that contains `{` is formatted **again** as a new pattern)

**Goal:**
- Know what `new MessageFormat(pattern, locale)` and `format(args)` do on JDK 21, step by step, with a simple equivalent and its cost: the four-segment state machine in `applyPattern` (text, index, type, modifier), the apostrophe rules, brace depth inside an argument, `makeFormat` (index parsing, the 10,000 limit, keyword matching), `subformat` (missing argument, `null`, `Number` without a type, the choice re-format), and `ChoiceFormat` (`#`, `<`, `≤`, `∞`, the order check, the lookup) plus how `{0,number}` rounds a `double`.
- Know the corners, each shown on the installed JDK: `Don't {0}` prints `Dont {0}`; `{01}`, `{+1}` and `{١}` (Arabic-Indic one) all mean argument 1, but `{ 0}` is an error; `{0, NUMBER , integer}` works; `pay } now` is fine but `{0` is an error, while `{0,choice,0#{` silently prints nothing; `0.0005`, `0.0015`, `0.0025` print `0`, `0.002`, `0.003`; `-0.0` prints `-0`; an empty choice pattern throws `ArrayIndexOutOfBoundsException` at format time.
- Ready for: "Why did my apostrophe disappear?", "How do I pluralize with `MessageFormat`?", "Is `MessageFormat` thread-safe / fast?", "MessageFormat vs `String.format`?".

**Run:** `javac MsgLab.java && java MsgLab` on JDK 21 (about 5 s). `java MsgLab FILE` writes 20,000 (pattern, arguments, JDK result) lines for `python3 xcheck.py FILE`. `java MsgTimed.java` (about 3 s) prints the costs.

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. Every result uses `Locale.US` (the box default is plain `en`).
- **The source:** this box's `lib/src.zip` is a broken link, so I read `MessageFormat.java`, `ChoiceFormat.java` and `DigitList.java` from the OpenJDK **jdk21u** repository on GitHub, only the methods shown here. Every rule was then checked on the installed JDK.
- **My version vs the JDK:** 32 of 32 tour rows and **100,000** random patterns with random arguments (seed 13500) give the **same string**, including the same exception class and message; 60,707 of them are exceptions, because random pieces like `{`, `'` and `{ 0}` break most patterns. My version covers `""`, `number`, `number,integer` and `choice`; `date`, `time`, `currency`, `percent` and custom number patterns throw `UnsupportedOperationException` in mine and are skipped (0 of the 100,000 random cases needed that).
- **Planted bugs:** 11 one-line bugs, each must change at least one of the 100,000 results; all 11 do (counts in the output).
- **Independent check:** `xcheck.py` is a separate Python model (Python's `repr` for the shortest digits, `decimal` for exact values) run on the JDK's own results: 0 of 20,000 differ.
- The output of `MsgLab` was identical (md5 `8a68ac6c`) over 6 runs. `MsgTimed` numbers change run to run; the ranges over 3 runs are given.
- **Fixes made after running, disclosed:**
  1. My first number formatting rounded the **exact** binary value half-even with `BigDecimal`; that differed from the JDK on 2,524 of 100,000 (`NaN` crashed `BigDecimal`, and `0.0005` printed `0.001` instead of `0`). I rewrote it as a port of `DigitList`, which rounds the **shortest decimal digits** (see 1.6): 0 differences.
  2. `SPACES_KEPT_IN_TYPE` first changed nothing: keyword matching trims anyway, so the skip of leading spaces only shows in the **error message** for an unknown type. I added the piece `{0, nummer}` to the random patterns; now it is caught.
  3. The output differed between runs in the bug counts: after many throws the JIT drops the message of an implicit `ArrayIndexOutOfBoundsException` (it prints `null`; this is `-XX:+OmitStackTraceInFastThrow`, on by default). Both sides now show only the class name for implicit exceptions; after that, 6 identical runs.
  4. I widened the random `0.0005 × k` arguments from k in −4..4 to −6..6 so that `0.0025` and `0.003` appear: before that, a Python model with the "hidden tie" rule removed still matched all 20,000 lines, so the data did not test it. Now removing it gives 36 differences.
- Anything not checked on this box is marked "from memory".

## 1. Simple explanation
**One line:** `MessageFormat` is a fill-in-the-blanks form: it reads the form once, remembers where each blank is and what kind of blank it is, and later writes the answers in.

**Analogy:** a printed bank slip "Pay ____ the sum of ____ rupees". The printer (the pattern parse) runs once; every customer (each `format` call) only writes in the blanks. A blank can be a plain blank, a "write this as a number with commas" blank, or a "tick one box" blank (`choice`).

### 1.1 What a pattern is made of
```text
"Hello {0}, you have {1,number,integer} new messages."
 └text─┘└arg┘└──text──┘└───────arg──────────┘└──text──┘
argument:  { index , type , modifier }
            0        number  integer
```
- **Index:** which element of the `Object[]` to use (0-based).
- **Type:** `number`, `date`, `time`, `choice`, or nothing.
- **Modifier (style):** for `number`: `integer`, `currency`, `percent`, or a `DecimalFormat` pattern like `#.##`; for `choice`: the choice pattern.
- **Quotes:** `'` starts and ends a quoted part in which `{` is a plain character; `''` is one real apostrophe.

### 1.2 What the object keeps (fields in `MessageFormat.java`)
```text
pattern          = "Hello , you have  new messages."   (only the literal text, quotes removed)
offsets[]        = {6, 17}                              (where in that text each argument goes)
argumentNumbers[]= {0, 1}
formats[]        = {null, NumberFormat.getIntegerInstance(US)}
maxOffset        = 1                                   (index of the last used slot)
locale           = en_US
```
The arrays start with room for 10 (`INITIAL_FORMATS`) and grow. `toPattern()` rebuilds a pattern string from these fields, so it can differ from the original: `{2,choice,0#a|1<b}` comes back as `{2,choice,0.0#a|1.0<b}` (checked here).

### 1.3 `applyPattern`: a state machine with four segments
`segments[0..3]` = text, index, type, modifier; `part` says which one we are writing; `inQuote` and `braceStack` are the only other state.
```text
part 0 (text):   '  -> if next is ' : append one ', skip both     else toggle inQuote
                 {  -> if not inQuote: part = 1 (start an argument)
                 other (also a lone '}') -> append
part 1..3:       inQuote   -> append; a ' ends the quote (the quote chars are KEPT, for the subformat)
                 ,         -> part < 3 ? next part : append (commas inside the modifier stay)
                 {         -> braceStack++, append
                 }         -> braceStack == 0 ? makeFormat(...), part = 0 : braceStack--, append
                 ' '       -> skipped only while the TYPE segment is still empty
                 '         -> inQuote = true, append
end:  if braceStack == 0 && part != 0 -> "Unmatched braces in the pattern."
```
Dry run of `Don't {0}`: `D`,`o`,`n` go to the text; `'` (next char is `t`, not `'`) turns on the quote; `t forget {0}` is all quoted text, so `{0}` is **not** an argument. Result: `Dont forget {0}`. Write `Don''t`.

Surprise from the source: when the pattern ends **inside nested braces** (`braceStack > 0`, like `{0,choice,0#{`), there is no error: the half-written argument is silently dropped and the output is just the text before it (empty here).

### 1.4 `makeFormat`: turning one argument into a slot
1. **Index:** `Integer.parseInt(segments[1])`. So `+1` and `01` work, and any Unicode decimal digit works (`١` is ARABIC-INDIC DIGIT ONE, `Character.digit` gives 1); a space does not (`{ 0}` → `can't parse argument number:  0`). Negative → `negative argument number`; ≥ 10,000 → `exceeds the ArgumentIndex implementation limit`.
2. **Type keyword:** `findKeyword` tries an **exact** match against `"", number, date, time, choice` first, then `trim().toLowerCase(Locale.ROOT)`. So `NUMBER` and ` number ` work; `nummer` → `unknown format type: nummer`.
3. **The format object:** `number` with no style → `NumberFormat.getInstance(locale)`; `integer` → `getIntegerInstance`; `currency`, `percent`; anything else → `new DecimalFormat(style, DecimalFormatSymbols.getInstance(locale))`. `choice` → `new ChoiceFormat(style)`; any error there becomes `Choice Pattern incorrect: <style>`. `date`/`time` → `DateFormat` styles `short`, `medium`, `long`, `full` or a `SimpleDateFormat` pattern.
4. **Empty type** (`{0}` or `{0,,anything}`): no format object; the modifier is ignored.

### 1.5 `subformat`: writing the answers in
For each slot in order: copy the text up to its offset, then
```text
args == null or index >= args.length  ->  "{index}"   (the placeholder itself, no error)
arg == null                           ->  "null"
slot has a format:
    ChoiceFormat -> s = choice.format(arg); if s contains '{' -> new MessageFormat(s, locale).format(ALL args)
    other        -> format.format(arg)     (a String into number -> "Cannot format given Object as a Number")
no format:  Number -> NumberFormat.getInstance(locale) (a new one each call!)
            Date   -> DateFormat SHORT, SHORT
            String -> as is;  anything else -> toString()
```
Extra arguments are ignored; the same index can be used many times. There is a commented-out "recursion protection" in the source (`if (false)`); nesting is finite anyway because each re-format pattern is a piece of the previous one.

### 1.6 How `{0,number}` rounds a `double` (Locale.US: `#,##0.###`, HALF_EVEN)
`DecimalFormat` → `DigitList.set(double)`: it takes the **shortest decimal digits** of the double (`Double.toString`, see [Backend Day 108](day-108-how-double-tostring-and-parsedouble-work-inside.md)) and rounds **those digits** half-even, with one extra piece of information from the conversion: whether the shortest digits were rounded up, rounded down, or exact.
- `1234.5675` → digits `12345675`, keep 3 decimals: the next digit is the last digit `5`, a tie in the digits. The double is really `1234.56750000000010913…`, so `Double.toString` rounded **down** to `…675`; the real value is above the tie → round up: `1,234.568` (plain half-even on the digits would also give `…568`, because `7` is odd).
- `0.0025` is really `0.00250000000000000005204…` (above the tie): up → `0.003`, although half-even on the digits alone would give `0.002`. `0.0015` (really `0.00150000000000000003…`) → `0.002`.
- `0.0005` prints **`0`**, although the double is `0.00050000000000000001040…` (above). Why: `Double.toString` gives `5.0E-4`, the digits are `50` (the `.0` is counted), and when the first digit sits exactly at the cut (`-decimalAt == maximumDigits`), `DigitList` asks "round up at position 0?": the digit there is `5` but it is **not** the last digit, so the "what did the conversion do" rule is skipped; everything after it is `0`, so: no. A real JDK 21 quirk, shown in the tour.
- `-0.0` and anything that rounds to zero from below print `-0` (the sign is kept). `NaN` → `NaN`, infinity → `∞`. `1.0E20` → `100,000,000,000,000,000,000`.
- Integers (`Integer`, `Long`) are grouped exactly; `en-IN` also prints `12,345,678` (no lakh grouping: `DecimalFormat` has one grouping size, from memory the CLDR pattern `#,##,##0` is reduced to it).

### 1.7 `ChoiceFormat`: pick a text by number range
Pattern `0#no files|1#one file|1<{0,number,integer} files` means three intervals:
```text
limit 0     (#  = from this number)                          -> "no files"
limit 1                                                       -> "one file"
limit nextUp(1) = 1.0000000000000002  (<  = more than this)   -> "{0,number,integer} files"
```
- **Parse:** `#` and `≤` (U+2264) mean "≥ limit", `<` means "> limit" and is stored as `Math.nextUp(limit)` (`ChoiceFormat.nextDouble`); `∞` and `-∞` are infinities; a limit not above the previous one → error; a text with no number before it (`#x`) → error; a second `#` in one part is an error (`0#a#b`); quotes work like in `MessageFormat` (`'#1 pick'`).
- **Format:** find the **last limit ≤ x** by a linear scan (`if (!(x >= limits[i])) break;`); below the first limit uses the **first** text (so `-3` → `no files`); `NaN` is ≥ nothing, so it also gets the first text; an empty pattern has no texts → `ArrayIndexOutOfBoundsException`.
- **Nested:** the chosen text `{0,number,integer} files` contains `{`, so `MessageFormat` formats it again with the same arguments: `2000` → `2,000 files`, `1.5` → `2 files` (half-even).
- **A literal `{` inside a choice text** must survive **two** parses: `'{'` in the outer pattern is unquoted by `ChoiceFormat` into `{x`, which the re-format then rejects (`Unmatched braces`). `'''{'''` gives `'{'` to the re-format, which prints `{x` (checked on this box).

### 1.8 Costs (n = pattern length, k = number of arguments, c = choice intervals)
| Step | Time | Space |
|---|---|---|
| `applyPattern` | O(n) one pass, plus building each sub-format (a `DecimalFormat` parse, a `ChoiceFormat` parse O(length)) | O(n) text + O(k) slots |
| `format` | O(output length) + one sub-format per slot; a choice slot O(c) scan + a re-parse of the chosen text if it has `{` | O(output) |
| Number with no type | a **new** `NumberFormat` from `getInstance(locale)` per call | one object per call |
| Static `MessageFormat.format(p, args)` | parses the pattern every call (default locale) | a new `MessageFormat` each call |

## 2. Key definitions
- **Pattern:** the template string with literal text and `{…}` arguments.
- **Argument (format element):** `{index}`, `{index,type}` or `{index,type,style}`.
- **Index:** the position in the `Object[]`; parsed by `Integer.parseInt`.
- **Type / style:** what kind of formatting (`number`, `date`, `time`, `choice`) and its option (`integer`, a pattern…).
- **Quoting:** `'…'` makes `{` and `}` plain; `''` is one apostrophe.
- **Sub-format:** the `Format` object (`NumberFormat`, `DateFormat`, `ChoiceFormat`) stored for one slot.
- **Offset:** where in the stripped text an argument's result is inserted.
- **Limit:** the lower end of a choice interval, a `double`.
- **`nextUp(x)`:** the smallest `double` greater than `x`.
- **Half-even (banker's) rounding:** a tie goes to the even neighbour (`2.5` → `2`, `3.5` → `4`).
- **Shortest digits:** the fewest decimal digits that still read back as the same `double` (what `Double.toString` prints).
- **Locale:** language + region rules for numbers and dates (`en_US`: `1,234.5`; `de_DE`: `1.234,5`).

## 3. The program: my own MessageFormat and ChoiceFormat, checked against the JDK
`MsgLab` has four parts: a tour of corners on the real JDK, my own version of the same rules (the state machine, `makeFormat`, `subformat`, `ChoiceFormat`, and a `DigitList`-style number formatter), a comparison on 100,000 random patterns built from risky pieces (`'`, `''`, `{`, `}`, `{ 0}`, `{١}`, nested choices…) and random arguments (`null`, Strings, ints, longs, doubles like `-0.0`, `NaN`, `0.0025`), and 11 planted bugs.

```java
import java.io.*; import java.math.*; import java.nio.charset.StandardCharsets; import java.text.*; import java.util.*;
public class MsgLab {   // Backend Day 135: how java.text.MessageFormat and ChoiceFormat work inside: a tour on the JDK, my own version of the same rules, a comparison on random patterns, planted bugs
    static String BUG = ""; static boolean bug(String b) { return BUG.equals(b); }
    static String jdk(String pattern, Object[] args) {                      // the real thing, in a fixed locale
        try { return new MessageFormat(pattern, Locale.US).format(args); } catch (Exception e) { return err(e); }
    }
    // the JIT may drop the message of an implicit exception it throws often (-XX:+OmitStackTraceInFastThrow), so those show only the class name
    static String err(Exception e) { String n = e.getClass().getSimpleName(); return e instanceof ArrayIndexOutOfBoundsException || e instanceof NullPointerException || e instanceof ClassCastException || e instanceof ArithmeticException ? "! " + n : "! " + n + ": " + e.getMessage(); }
    static String mine(String pattern, Object[] args) { try { return format(pattern, args); } catch (Exception e) { return err(e); } }

    // ---------- my MessageFormat: the same four-segment state machine as MessageFormat.applyPattern, then the same formatting as subformat
    record Arg(int offset, int index, String type, String modifier) {}       // offset = where in the literal text the argument goes
    static String format(String pattern, Object[] args) {
        StringBuilder text = new StringBuilder(); List<Arg> argsAt = new ArrayList<>();
        StringBuilder[] seg = {text, null, null, null}; int part = 0, braces = 0; boolean q = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (part == 0) {
                if (c == '\'') { if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '\'' && !bug("QUOTE_PAIR_TOGGLES")) { text.append(c); i++; } else q = !q; }   // '' is one quote; ' toggles
                else if (c == '{' && !q) { part = 1; seg[1] = new StringBuilder(); }
                else text.append(c);                                            // a lone } in the text is just a character
            } else if (q) { seg[part].append(c); if (c == '\'') q = false; }   // inside an argument quotes are kept for the subformat
            else switch (c) {
                case ',' -> { if (part < 3) seg[++part] = new StringBuilder(); else seg[part].append(c); }
                case '{' -> { if (!bug("NO_BRACE_DEPTH")) braces++; seg[part].append(c); }
                case '}' -> { if (braces == 0) { argsAt.add(makeArg(text.length(), seg)); part = 0; seg[1] = seg[2] = seg[3] = null; } else { braces--; seg[part].append(c); } }
                case ' ' -> { if (part != 2 || seg[2].length() > 0 || bug("SPACES_KEPT_IN_TYPE")) seg[part].append(c); }   // leading spaces of the type are skipped
                case '\'' -> { q = true; seg[part].append(c); }
                default -> seg[part].append(c);
            }
        }
        if (braces == 0 && part != 0) throw new IllegalArgumentException("Unmatched braces in the pattern.");   // (braces > 0 at the end: silently dropped, like the JDK)
        StringBuilder out = new StringBuilder(); int last = 0;
        for (Arg a : argsAt) {
            out.append(text, last, a.offset()); last = a.offset();
            if (args == null || a.index() >= args.length) { out.append(bug("MISSING_ARG_EMPTY") ? "" : "{" + a.index() + "}"); continue; }
            Object o = args[a.index()];
            if (o == null) { out.append(bug("NULL_EMPTY") ? "" : "null"); continue; }
            String type = keyword(a.type(), "", "number", "date", "time", "choice");
            if (type == null) throw new IllegalArgumentException("unknown format type: " + a.type());
            if (type.equals("choice")) {
                String r = choice(a.modifier(), o);
                out.append(r.indexOf('{') >= 0 && !bug("CHOICE_NO_RECURSION") ? format(r, args) : r);        // a choice result with { is formatted again, with the same arguments
            } else if (type.equals("number") || type.isEmpty() && o instanceof Number) {
                String mod = type.isEmpty() ? "" : keyword(a.modifier(), "", "currency", "percent", "integer");
                if (mod == null || mod.equals("currency") || mod.equals("percent")) throw new UnsupportedOperationException("not in my subset");
                if (!(o instanceof Number n)) throw new IllegalArgumentException("Cannot format given Object as a Number");
                out.append(number(n, mod.equals("integer") ? 0 : 3));
            } else if (type.isEmpty()) out.append(o.toString());
            else throw new UnsupportedOperationException("not in my subset");
        }
        return out.append(text, last, text.length()).toString();
    }
    static Arg makeArg(int offset, StringBuilder[] seg) {
        String idx = seg[1].toString(), type = seg[2] == null ? "" : seg[2].toString(), mod = seg[3] == null ? "" : seg[3].toString();
        int n = parseIndex(idx);
        if (n < 0) throw new IllegalArgumentException("negative argument number: " + n);
        if (n >= 10_000) throw new IllegalArgumentException(n + " exceeds the ArgumentIndex implementation limit");
        if (!type.isEmpty() && keyword(type, "", "number", "date", "time", "choice") == null) throw new IllegalArgumentException("unknown format type: " + type);
        if (!type.isEmpty() && keyword(type, "", "number", "date", "time", "choice").equals("choice")) {
            try { parseChoice(mod); } catch (Exception e) { throw new IllegalArgumentException("Choice Pattern incorrect: " + mod, e); }
        }
        return new Arg(offset, n, type, mod);
    }
    static int parseIndex(String s) {                                         // what Integer.parseInt accepts: an optional sign, then decimal digits of any script
        long v = 0; int i = 0; boolean neg = false;
        if (!s.isEmpty() && (s.charAt(0) == '-' || s.charAt(0) == '+')) { neg = s.charAt(0) == '-'; i = 1; }
        if (i == s.length()) throw new IllegalArgumentException("can't parse argument number: " + s);
        for (; i < s.length(); i++) {
            int d = bug("ASCII_DIGITS_ONLY") ? (s.charAt(i) >= '0' && s.charAt(i) <= '9' ? s.charAt(i) - '0' : -1) : Character.digit(s.charAt(i), 10);
            if (d < 0) throw new IllegalArgumentException("can't parse argument number: " + s);
            v = v * 10 + d; if (v > (neg ? 2147483648L : 2147483647L)) throw new IllegalArgumentException("can't parse argument number: " + s);
        }
        return (int) (neg ? -v : v);
    }
    static String keyword(String s, String... list) {                         // exact first, then trimmed and lower-cased (Locale.ROOT)
        for (String k : list) if (s.equals(k)) return k;
        String t = s.trim().toLowerCase(Locale.ROOT); for (String k : list) if (t.equals(k)) return k;
        return null;
    }
    // ---------- my ChoiceFormat
    static List<Object[]> parseChoice(String p) {                             // [limit (Double), text (String)]
        List<Object[]> out = new ArrayList<>(); StringBuilder[] seg = {new StringBuilder(), new StringBuilder()}; int part = 0; boolean q = false; double start = 0, old = Double.NaN;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\'') { if (i + 1 < p.length() && p.charAt(i + 1) == '\'') { seg[part].append(c); i++; } else q = !q; }
            else if (q) seg[part].append(c);
            else if (c == '<' || c == '#' || c == '\u2264') {
                if (seg[0].length() == 0) throw new IllegalArgumentException("Each interval must contain a number before a format");
                String t = seg[0].toString();
                start = t.equals("\u221E") ? Double.POSITIVE_INFINITY : t.equals("-\u221E") ? Double.NEGATIVE_INFINITY : Double.parseDouble(t);
                if (c == '<' && !Double.isInfinite(start) && !bug("LESS_THAN_INCLUSIVE")) start = Math.nextUp(start);   // 1< means "more than 1": the next double after 1
                if (start <= old) throw new IllegalArgumentException("Incorrect order of intervals, must be in ascending order");
                seg[0].setLength(0); part = 1;
            } else if (c == '|') { out.add(new Object[]{start, seg[1].toString()}); old = start; seg[1].setLength(0); part = 0; }
            else seg[part].append(c);
        }
        if (part == 1) out.add(new Object[]{start, seg[1].toString()});
        return out;
    }
    static String choice(String p, Object o) {
        List<Object[]> lim = parseChoice(p);
        if (!(o instanceof Number n)) throw new IllegalArgumentException("Cannot format given Object as a Number");
        double x = n.doubleValue(); int i = 0;
        while (i < lim.size() && x >= (Double) lim.get(i)[0]) i++;           // the last limit <= x (NaN is >= nothing)
        i--; if (i < 0 && !bug("BELOW_FIRST_EMPTY")) i = 0;
        if (i < 0) return "";
        Object[][] arr = lim.toArray(new Object[0][]); return (String) arr[i][1];   // an empty pattern: index 0 of length 0, like the JDK
    }
    // ---------- my NumberFormat for Locale.US: group by 3, at most `frac` decimals, rounded half-even the way java.text.DigitList does it
    static String number(Number n, int frac) {
        if (!(n instanceof Double || n instanceof Float)) { long v = n.longValue(); return (v < 0 ? "-" : "") + group(v == Long.MIN_VALUE ? "9223372036854775808" : String.valueOf(Math.abs(v))); }
        double d = n.doubleValue(); boolean neg = d < 0 || d == 0 && 1 / d < 0;
        if (Double.isNaN(d)) return "NaN";
        if (Double.isInfinite(d)) return (neg ? "-" : "") + "\u221E";
        String s = Double.toString(Math.abs(d));                                // the shortest digits, e.g. "5.0E-4" or "1234.5675"
        BigDecimal exact = new BigDecimal(Math.abs(d)), shown = new BigDecimal(s);
        boolean exactDec = exact.compareTo(shown) == 0, roundedUp = shown.compareTo(exact) > 0;   // what FloatingDecimal reports to DigitList
        StringBuilder dg = new StringBuilder(); int at = -1, exp = 0, lead = 0; boolean nz = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.') at = dg.length();
            else if (c == 'E') { exp = Integer.parseInt(s.substring(i + 1)); break; }
            else { if (!nz) { nz = c != '0'; if (!nz && at != -1) lead++; } if (nz) dg.append(c); }
        }
        if (at == -1) at = dg.length();
        if (nz) at += exp - lead;
        if (-at > frac) dg.setLength(0);                                           // like 0.0009 to 2 decimals: zero
        else if (-at == frac) { if (roundUp(dg, 0, roundedUp, exactDec)) { dg.setLength(0); dg.append('1'); at++; } else dg.setLength(0); }   // the digits still carry the ".0"
        else {
            while (dg.length() > 1 && dg.charAt(dg.length() - 1) == '0') dg.setLength(dg.length() - 1);
            int m = frac + at;
            if (m >= 0 && m < dg.length()) {
                boolean up = roundUp(dg, m, roundedUp, exactDec); dg.setLength(m);
                if (up) { int k = m - 1; while (k >= 0 && dg.charAt(k) == '9') { dg.setCharAt(k, '0'); k--; } if (k < 0) { dg.setLength(0); dg.append('1'); at++; } else dg.setCharAt(k, (char) (dg.charAt(k) + 1)); }
                while (dg.length() > 1 && dg.charAt(dg.length() - 1) == '0') dg.setLength(dg.length() - 1);
                if (dg.length() == 1 && dg.charAt(0) == '0') dg.setLength(0);
            }
        }
        if (dg.length() == 0) return (neg ? "-" : "") + "0";
        StringBuilder ip = new StringBuilder(), fp = new StringBuilder();
        for (int i = 0; i < Math.max(at, 0); i++) ip.append(i < dg.length() ? dg.charAt(i) : '0');
        for (int i = Math.max(at, 0); i < dg.length(); i++) fp.append(dg.charAt(i));
        String zeros = at < 0 ? "0".repeat(-at) : "";
        return (neg ? "-" : "") + group(ip.length() == 0 ? "0" : ip.toString()) + (fp.length() == 0 ? "" : "." + zeros + fp);
    }
    static boolean roundUp(StringBuilder dg, int m, boolean roundedUp, boolean exact) {   // DigitList.shouldRoundUp for HALF_EVEN
        if (m >= dg.length()) return false;
        char c = dg.charAt(m);
        if (c > '5') return true;
        if (c < '5') return false;
        if (bug("HALF_UP_ROUNDING")) return true;
        if (m == dg.length() - 1) return !roundedUp && (!exact || m > 0 && (dg.charAt(m - 1) - '0') % 2 != 0);
        for (int i = m + 1; i < dg.length(); i++) if (dg.charAt(i) != '0') return true;
        return false;
    }
    static String group(String ip) { StringBuilder g = new StringBuilder(); for (int k = 0; k < ip.length(); k++) { if (k > 0 && (ip.length() - k) % 3 == 0 && !bug("NO_GROUPING")) g.append(','); g.append(ip.charAt(k)); } return g.toString(); }
    // ---------- random patterns and arguments
    static final String[] PIECES = {"x", "y", " ", "'", "''", "'{'", "{", "}", ",", "#", "|", "<", "{0}", "{1}", "{2}", "{9}", "{01}", "{+1}", "{-1}", "{ 0}", "{0 }", "{١}", "{x}", "{}", "{10000}", "{99999999999}",
        "{0,number}", "{0,number,integer}", "{1, number , integer}", "{0,NUMBER}", "{0,}", "{0, }", "{0,,x}", "{0,nummer}", "{0, nummer}", "{0,choice,0#none|1#one|1<many}", "{1,choice,-1#neg|0#zero|2<big}",
        "{0,choice,0#no files|1#one file|1<{0,number,integer} files}", "{0,choice,1#a|0#b}", "{0,choice,#x}", "{0,choice,}", "{0,choice,0#a#b}", "{0,choice,0#'#'|2#x}", "{0,choice,-∞#lo|∞#hi}",
        "{0,choice,0#a|1#{1}}", "{0,choice,0#'{'x}", "{0,choice,0#{1,choice,0#p|1#q}}", "{2,choice,0.5#half|1.5<more}", "{0,choice,0#{}", "Don't {0}", "'{0}'", "''{0}''", "{0}'"};
    static Object randArg(Random r) {
        int k = r.nextInt(12);
        return switch (k) { case 0 -> null; case 1, 2 -> "s" + r.nextInt(10); case 3 -> r.nextInt(5) - 1; case 4 -> (long) r.nextInt(2_000_000_000) * (r.nextBoolean() ? 1 : -1);
            case 5 -> r.nextInt(3) + 0.5; case 6 -> (r.nextInt(2_000_001) - 1_000_000) / 1000.0; case 7 -> r.nextGaussian() * 1e4; case 8 -> -0.0; case 9 -> Double.NaN; case 10 -> 0.0005 * (r.nextInt(13) - 6); default -> r.nextInt(3); };
    }
    static String randPattern(Random r) { StringBuilder b = new StringBuilder(); for (int i = r.nextInt(5); i >= 0; i--) b.append(PIECES[r.nextInt(PIECES.length)]); return b.toString(); }
    static String showArgs(Object[] a) { StringJoiner j = new StringJoiner(", ", "[", "]"); for (Object o : a) j.add(o == null ? "null" : o instanceof String s ? "\"" + s + "\"" : o.getClass().getSimpleName() + " " + o); return j.toString(); }
    static long[] compare(int n, PrintWriter dump) {
        Random r = new Random(13500); long same = 0, diff = 0, errors = 0; String first = null;
        for (int t = 0; t < n; t++) {
            String p = randPattern(r); Object[] a = new Object[r.nextInt(4)]; for (int i = 0; i < a.length; i++) a[i] = randArg(r);
            String j = jdk(p, a), m = mine(p, a);
            if (m.startsWith("! UnsupportedOperationException")) continue;
            if (j.equals(m)) same++; else { diff++; if (first == null) first = p + " " + showArgs(a) + " jdk=" + j + " mine=" + m; }
            if (j.startsWith("! ")) errors++;
            if (dump != null) dump.println(json(p) + "\t" + jsonArgs(a) + "\t" + json(j));
        }
        firstDiff = first; return new long[]{same, diff, errors};
    }
    static String firstDiff;
    static String json(String s) { StringBuilder b = new StringBuilder("\""); for (char c : s.toCharArray()) { if (c == '"' || c == '\\') b.append('\\').append(c); else if (c < 32) b.append(String.format("\\u%04x", (int) c)); else b.append(c); } return b.append('"').toString(); }
    static String jsonArgs(Object[] a) {                                       // ["S", "text"] / ["I", 3] / ["L", 5] / ["D", "0x1.8p1"] / null
        StringJoiner j = new StringJoiner(",", "[", "]");
        for (Object o : a) j.add(o == null ? "null" : o instanceof String s ? "[\"S\"," + json(s) + "]" : o instanceof Integer i ? "[\"I\"," + i + "]" : o instanceof Long l ? "[\"L\"," + l + "]" : "[\"D\",\"" + Double.toHexString((Double) o) + "\"]");
        return j.toString();
    }
    public static void main(String[] a) throws Exception {
        if (a.length == 1) { try (PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(a[0]), StandardCharsets.UTF_8))) { compare(20_000, w); } return; }
        System.out.println("== Tour: the real MessageFormat (Locale.US) on the corners; then what my version prints ==");
        Object[][] tour = {{"Hello {0}, you have {1} new messages.", new Object[]{"Vicky", 1234567}}, {"Don't forget {0}", new Object[]{"lunch"}}, {"Don''t forget {0}", new Object[]{"lunch"}},
            {"'{0}' is {0}", new Object[]{"x"}}, {"{2} and {01} and {+1}", new Object[]{"a", "b"}}, {"{١}", new Object[]{"zero", "one"}}, {"{ 0}", new Object[]{"a"}}, {"{0, NUMBER , integer}", new Object[]{2.5}},
            {"{0,,anything}", new Object[]{3.14159}}, {"{0} {0,number,integer} {0,number}", new Object[]{1234.5675}}, {"{0} | {0}", new Object[]{null}}, {"pay } now", new Object[]{}},
            {"{0,choice,0#no files|1#one file|1<{0,number,integer} files}", new Object[]{0}}, {"{0,choice,0#no files|1#one file|1<{0,number,integer} files}", new Object[]{1}}, {"{0,choice,0#no files|1#one file|1<{0,number,integer} files}", new Object[]{1.5}},
            {"{0,choice,0#no files|1#one file|1<{0,number,integer} files}", new Object[]{2000}}, {"{0,choice,0#no files|1#one file|1<{0,number,integer} files}", new Object[]{-3}}, {"{0,choice,0#no files|1#one file}", new Object[]{Double.NaN}},
            {"{0,choice,0#no|1#yes}", new Object[]{"1"}}, {"{0,choice,0#a#b}", new Object[]{0}}, {"{0,choice,1#a|0#b}", new Object[]{0}}, {"{0,choice,}", new Object[]{0}}, {"{0,choice,0#'{'x}", new Object[]{0}},
            {"{0,choice,0#{", new Object[]{0}}, {"{0", new Object[]{0}}, {"{0,date}", new Object[]{"x"}}, {"{0,choice,0#'#1 pick'|1#x}", new Object[]{0}}, {"{0} {0,number} {0,number,integer}", new Object[]{-0.0}},
            {"{0,number} {1,number} {2,number}", new Object[]{0.0005, 0.0015, 0.0025}}, {"{0,number}", new Object[]{1e20}}, {"{0,nummer}", new Object[]{1}}, {"{10000}", new Object[]{1}}};
        int agree = 0;
        for (Object[] t : tour) {
            String p = (String) t[0]; Object[] args = (Object[]) t[1]; String j = jdk(p, args), m = mine(p, args); boolean same = j.equals(m) || m.startsWith("! Unsupported"); if (same) agree++;
            System.out.printf("  %-58s %-34s -> %s%s%n", p, showArgs(args), j, j.equals(m) ? "" : m.startsWith("! Unsupported") ? "   (mine: not in my subset)" : "   MINE: " + m);
        }
        System.out.println("  tour rows where mine = JDK (or outside my subset): " + agree + " of " + tour.length);
        long[] c = compare(100_000, null);
        System.out.printf("%n== 100,000 random patterns and arguments (minus those outside my subset): mine = JDK on %,d, differ on %,d; %,d of them are exceptions ==%n", c[0], c[1], c[2]);
        if (firstDiff != null) System.out.println("first difference: " + firstDiff);
        System.out.println("\n== Planted bugs in my version (each must differ from the JDK somewhere) ==");
        String[] bugs = {"QUOTE_PAIR_TOGGLES", "NO_BRACE_DEPTH", "SPACES_KEPT_IN_TYPE", "MISSING_ARG_EMPTY", "NULL_EMPTY", "CHOICE_NO_RECURSION", "ASCII_DIGITS_ONLY", "LESS_THAN_INCLUSIVE", "BELOW_FIRST_EMPTY", "HALF_UP_ROUNDING", "NO_GROUPING"}; int caught = 0;
        for (String b : bugs) { BUG = b; long[] x = compare(100_000, null); if (x[1] > 0) caught++; System.out.printf("  %-20s differs on %,6d of %,d%n", b, x[1], x[0] + x[1]); }
        BUG = ""; System.out.println("caught " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
== Tour: the real MessageFormat (Locale.US) on the corners; then what my version prints ==
  Hello {0}, you have {1} new messages.                      ["Vicky", Integer 1234567]         -> Hello Vicky, you have 1,234,567 new messages.
  Don't forget {0}                                           ["lunch"]                          -> Dont forget {0}
  Don''t forget {0}                                          ["lunch"]                          -> Don't forget lunch
  '{0}' is {0}                                               ["x"]                              -> {0} is x
  {2} and {01} and {+1}                                      ["a", "b"]                         -> {2} and b and b
  {١}                                                        ["zero", "one"]                    -> one
  { 0}                                                       ["a"]                              -> ! IllegalArgumentException: can't parse argument number:  0
  {0, NUMBER , integer}                                      [Double 2.5]                       -> 2
  {0,,anything}                                              [Double 3.14159]                   -> 3.142
  {0} {0,number,integer} {0,number}                          [Double 1234.5675]                 -> 1,234.568 1,235 1,234.568
  {0} | {0}                                                  [null]                             -> null | null
  pay } now                                                  []                                 -> pay } now
  {0,choice,0#no files|1#one file|1<{0,number,integer} files} [Integer 0]                        -> no files
  {0,choice,0#no files|1#one file|1<{0,number,integer} files} [Integer 1]                        -> one file
  {0,choice,0#no files|1#one file|1<{0,number,integer} files} [Double 1.5]                       -> 2 files
  {0,choice,0#no files|1#one file|1<{0,number,integer} files} [Integer 2000]                     -> 2,000 files
  {0,choice,0#no files|1#one file|1<{0,number,integer} files} [Integer -3]                       -> no files
  {0,choice,0#no files|1#one file}                           [Double NaN]                       -> no files
  {0,choice,0#no|1#yes}                                      ["1"]                              -> ! IllegalArgumentException: Cannot format given Object as a Number
  {0,choice,0#a#b}                                           [Integer 0]                        -> ! IllegalArgumentException: Choice Pattern incorrect: 0#a#b
  {0,choice,1#a|0#b}                                         [Integer 0]                        -> ! IllegalArgumentException: Choice Pattern incorrect: 1#a|0#b
  {0,choice,}                                                [Integer 0]                        -> ! ArrayIndexOutOfBoundsException
  {0,choice,0#'{'x}                                          [Integer 0]                        -> ! IllegalArgumentException: Unmatched braces in the pattern.
  {0,choice,0#{                                              [Integer 0]                        -> 
  {0                                                         [Integer 0]                        -> ! IllegalArgumentException: Unmatched braces in the pattern.
  {0,date}                                                   ["x"]                              -> ! IllegalArgumentException: Cannot format given Object as a Date   (mine: not in my subset)
  {0,choice,0#'#1 pick'|1#x}                                 [Integer 0]                        -> #1 pick
  {0} {0,number} {0,number,integer}                          [Double -0.0]                      -> -0 -0 -0
  {0,number} {1,number} {2,number}                           [Double 5.0E-4, Double 0.0015, Double 0.0025] -> 0 0.002 0.003
  {0,number}                                                 [Double 1.0E20]                    -> 100,000,000,000,000,000,000
  {0,nummer}                                                 [Integer 1]                        -> ! IllegalArgumentException: unknown format type: nummer
  {10000}                                                    [Integer 1]                        -> ! IllegalArgumentException: 10000 exceeds the ArgumentIndex implementation limit
  tour rows where mine = JDK (or outside my subset): 32 of 32

== 100,000 random patterns and arguments (minus those outside my subset): mine = JDK on 100,000, differ on 0; 60,707 of them are exceptions ==

== Planted bugs in my version (each must differ from the JDK somewhere) ==
  QUOTE_PAIR_TOGGLES   differs on  4,852 of 100,000
  NO_BRACE_DEPTH       differs on 12,186 of 100,000
  SPACES_KEPT_IN_TYPE  differs on  3,633 of 100,000
  MISSING_ARG_EMPTY    differs on 14,533 of 100,000
  NULL_EMPTY           differs on  2,188 of 100,000
  CHOICE_NO_RECURSION  differs on  2,052 of 100,000
  ASCII_DIGITS_ONLY    differs on  3,580 of 100,000
  LESS_THAN_INCLUSIVE  differs on  7,034 of 100,000
  BELOW_FIRST_EMPTY    differs on  3,763 of 100,000
  HALF_UP_ROUNDING     differs on    387 of 100,000
  NO_GROUPING          differs on  2,935 of 100,000
caught 11 of 11
```

**What the output shows:**
- **The tour** is section 1 in action: `Don't` loses its apostrophe and the argument; `{01}` and `{+1}` and `{١}` all pick argument 1; a lone `}` in text is fine; `{0,choice,0#{` prints nothing at all; `0.0005` → `0`.
- **Mine = JDK on all 100,000**, exceptions included (60,707 of them, because the random pieces break most patterns on purpose).
- **The planted bugs** each break thousands of results, except `HALF_UP_ROUNDING` (387): exact ties in the shortest digits are rare among random doubles. `MISSING_ARG_EMPTY` breaks the most (14,533): placeholders with no argument are very common when arrays have 0–3 elements.

**The independent check (`xcheck.py`, Python 3):** written separately from the rules in section 1, not from my Java: Python's `repr` gives the same shortest digits as Java 19+ `Double.toString`, `decimal.Decimal(x)` gives the exact value of the double, and the rounding rule is written as "round the shortest digits; a tie is decided by whether the exact value is above or below them, or half-even if equal; except the `5.0E-4` case".

```python
# Backend Day 135 cross-check: an independent Python model of MessageFormat + ChoiceFormat (Locale.US),
# run on the 20,000 (pattern, arguments, JDK result) lines that `java MsgLab FILE` wrote.
import json, math, re, sys, unicodedata
from decimal import Decimal, ROUND_DOWN

class JErr(Exception):
    def __init__(self, cls, msg=None): super().__init__(cls); self.cls, self.msg = cls, msg
    def show(self): return "! " + self.cls + ("" if self.msg is None else ": " + self.msg)

def jtrim(s):                       # String.trim: drop chars <= ' ' at both ends
    a, b = 0, len(s)
    while a < b and s[a] <= ' ': a += 1
    while b > a and s[b - 1] <= ' ': b -= 1
    return s[a:b]

def keyword(s, words):
    if s in words: return s
    t = jtrim(s).lower()
    return t if t in words else None

def parse_int(s):                   # Integer.parseInt: sign, then Unicode decimal digits, int range
    i, neg = 0, False
    if s[:1] in ('+', '-'): neg, i = s[0] == '-', 1
    if i == len(s): raise ValueError
    v = 0
    for ch in s[i:]:
        d = unicodedata.decimal(ch, -1)
        if d < 0: raise ValueError
        v = v * 10 + d
        if v > (2**31 if neg else 2**31 - 1): raise ValueError
    return -v if neg else v

FP = re.compile(r'[+-]?(NaN|Infinity|((\d+\.?\d*|\.\d+)([eE][+-]?\d+)?)[fFdD]?)\Z')
def parse_double(s):                # Double.parseDouble for the decimal forms (hex forms never show up in this data)
    t = jtrim(s)
    if not FP.match(t): raise ValueError
    t = t.rstrip('fFdD') if not t.endswith('NaN') and not t.endswith('Infinity') else t
    return float(t.replace('Infinity', 'inf'))

def choice_parse(p):
    limits, texts, seg, part, q, start, old = [], [], ['', ''], 0, False, 0.0, math.nan
    i = 0
    while i < len(p):
        c = p[i]
        if c == "'":
            if p[i + 1:i + 2] == "'": seg[part] += c; i += 1
            else: q = not q
        elif q: seg[part] += c
        elif c in '<#\u2264':
            if seg[0] == '': raise ValueError
            start = math.inf if seg[0] == '\u221e' else -math.inf if seg[0] == '-\u221e' else parse_double(seg[0])
            if c == '<' and not math.isinf(start): start = math.nextafter(start, math.inf)
            if start <= old: raise ValueError
            seg[0], part = '', 1
        elif c == '|':
            limits.append(start); texts.append(seg[1]); old = start; seg[1], part = '', 0
        else: seg[part] += c
        i += 1
    if part == 1: limits.append(start); texts.append(seg[1])
    return limits, texts

def choice_pick(limits, texts, x):
    i = 0
    while i < len(limits) and x >= limits[i]: i += 1
    i = max(i - 1, 0)
    if i >= len(texts): raise JErr("ArrayIndexOutOfBoundsException")
    return texts[i]

def group(digits):
    out = ''
    for k, ch in enumerate(digits):
        if k and (len(digits) - k) % 3 == 0: out += ','
        out += ch
    return out

def fmt_number(kind, v, frac):
    if kind != 'D': return ('-' if v < 0 else '') + group(str(abs(v)))
    if math.isnan(v): return 'NaN'
    neg = v < 0 or (v == 0 and math.copysign(1, v) < 0)
    if math.isinf(v): return ('-' if neg else '') + '\u221e'
    shown, exact = Decimal(repr(abs(v))), Decimal(abs(v))   # repr = the same shortest digits as Java 19+ Double.toString
    unit = Decimal(1).scaleb(-frac)
    down = shown.quantize(unit, rounding=ROUND_DOWN); rest = shown - down
    if rest > unit / 2: up = True
    elif rest < unit / 2: up = False
    elif shown < Decimal('0.001') and down == 0 and frac == 3: up = False     # DigitList quirk: "5.0E-4" keeps its ".0", so the tie looks exact-and-even
    elif exact != shown: up = exact > shown                                   # the shortest digits hid which side of the tie the double is on
    else: up = int(down.scaleb(frac)) % 2 == 1                                # a true tie: half-even
    r = down + unit if up else down
    s = format(r, 'f')
    ip, _, fp = s.partition('.')
    fp = fp.rstrip('0')
    return ('-' if neg else '') + group(ip) + ('.' + fp if fp else '')

def compile_pattern(p):
    text, items, seg, part, depth, q = '', [], None, 0, 0, False
    i = 0
    while i < len(p):
        c = p[i]
        if part == 0:
            if c == "'":
                if p[i + 1:i + 2] == "'": text += c; i += 1
                else: q = not q
            elif c == '{' and not q: part, seg = 1, ['', '', '', '']
            else: text += c
        elif q:
            seg[part] += c
            if c == "'": q = False
        elif c == ',':
            if part < 3: part += 1
            else: seg[part] += c
        elif c == '{': depth += 1; seg[part] += c
        elif c == '}':
            if depth == 0: items.append((len(text), make_item(seg))); part = 0
            else: depth -= 1; seg[part] += c
        elif c == ' ':
            if part != 2 or seg[2]: seg[part] += c
        elif c == "'": q = True; seg[part] += c
        else: seg[part] += c
        i += 1
    if depth == 0 and part != 0: raise JErr("IllegalArgumentException", "Unmatched braces in the pattern.")
    return text, items

def make_item(seg):
    try: n = parse_int(seg[1])
    except ValueError: raise JErr("IllegalArgumentException", "can't parse argument number: " + seg[1])
    if n < 0: raise JErr("IllegalArgumentException", "negative argument number: %d" % n)
    if n >= 10000: raise JErr("IllegalArgumentException", "%d exceeds the ArgumentIndex implementation limit" % n)
    kind, mod = seg[2], seg[3]
    if kind == '': return (n, '', None)
    k = keyword(kind, ('', 'number', 'date', 'time', 'choice'))
    if k is None: raise JErr("IllegalArgumentException", "unknown format type: " + kind)
    if k == 'number':
        m = keyword(mod, ('', 'currency', 'percent', 'integer'))
        if m in ('', 'integer'): return (n, 'number', 0 if m == 'integer' else 3)
        return (n, 'other', None)
    if k == 'choice':
        try: return (n, 'choice', choice_parse(mod))
        except ValueError: raise JErr("IllegalArgumentException", "Choice Pattern incorrect: " + mod)
    return (n, 'other', None)

def fmt(p, args):
    text, items = compile_pattern(p)
    out, last = '', 0
    for at, (n, kind, extra) in items:
        out += text[last:at]; last = at
        if n >= len(args): out += '{%d}' % n; continue
        a = args[n]
        if a is None: out += 'null'; continue
        tag, v = a
        if kind == 'other': raise NotImplementedError
        if kind == '':
            out += v if tag == 'S' else fmt_number(tag, v, 3)
        elif kind == 'number':
            if tag == 'S': raise JErr("IllegalArgumentException", "Cannot format given Object as a Number")
            out += fmt_number(tag, v, extra)
        else:
            if tag == 'S': raise JErr("IllegalArgumentException", "Cannot format given Object as a Number")
            r = choice_pick(*extra, float(v))
            out += fmt(r, args) if '{' in r else r
    return out + text[last:]

def run(p, args):
    try: return fmt(p, args)
    except JErr as e: return e.show()

def load_arg(a):
    if a is None: return None
    tag, v = a
    return (tag, float.fromhex(v) if tag == 'D' else v)

same = diff = skipped = errs = 0; first = None
with open(sys.argv[1], encoding='utf-8') as f:
    for line in f:
        p, a, want = (json.loads(x) for x in line.rstrip('\n').split('\t'))
        args = [load_arg(x) for x in a]
        try: got = run(p, args)
        except NotImplementedError: skipped += 1; continue
        if got == want: same += 1
        else:
            diff += 1
            if first is None: first = (p, a, want, got)
        errs += want.startswith('! ')
print("Python model vs JDK on %s lines: same %s, differ %s, outside the model %s; %s of the compared are exceptions"
      % (f"{same + diff + skipped:,}", f"{same:,}", f"{diff:,}", f"{skipped:,}", f"{errs:,}"))
if first: print("first difference:", first)
```

Real output (`python3 xcheck.py dump.txt`):

```text
Python model vs JDK on 20,000 lines: same 20,000, differ 0, outside the model 0; 12,167 of the compared are exceptions
```

- **Test of the test:** with the `0.0005` quirk line removed, the same script reports 62 differences; with the "exact value above or below the tie" rule removed, 36. So both rules are really exercised by the data.

## 4. Timed: what one message costs
One run of `java MsgTimed.java` (best of 7 rounds of 20,000 calls, after a warm-up):

```text
way to build the message                              ns/call
new MessageFormat(p).format(args) every call              986
MessageFormat.format(p, args) (static)                    983
one cached MessageFormat, format(args)                    742
cached, both arguments Strings (no NumberFormat)          191
cached choice with a nested {0,number,integer}            502
String.format("Hello %s, you have %,d ...")               328
plain + concatenation (no grouping)                        35
sample: Hello Vicky, you have 3,663 new messages. | no files | one file | 2,002 files
```

- Across 3 runs: new every call 929–1,096 ns; static 946–1,027; cached 731–946; cached with Strings 191–196; choice 475–502; `String.format` 300–328; concatenation 34–35.
- **Caching the `MessageFormat` saves less than you'd think** when an argument is a number: for `{1}` with an `Integer`, `subformat` calls `NumberFormat.getInstance(locale)` **every time** (1.5), and that, not the pattern parse, is most of the cost. With only Strings, a cached format costs about **190 ns**.
- **`String.format`** was about 2–3 times faster than `MessageFormat` here, and plain concatenation about 20–30 times faster. For log lines and hot paths, don't use `MessageFormat`; for user-facing, translated text the cost rarely matters.
- One machine, shared; treat the numbers as a ranking, not a promise.

## 5. Patterns in production practice
- **Translated messages:** keep patterns in `ResourceBundle` `.properties` files (`greeting=Hello {0}, you have {1} new messages.`); load with the user's locale; `new MessageFormat(bundle.getString(key), locale)`. Spring's `MessageSource` does this and (from memory) caches `MessageFormat` objects per code and locale, and by default does **not** run `MessageFormat` for messages without arguments, so `''` rules apply only when there are arguments (`alwaysUseMessageFormat=false`). Check your setup with a test.
- **Translators and apostrophes:** French `l'utilisateur {0}` silently breaks; lint every pattern in CI: an odd number of single `'`, or a `'` directly before `{`, is almost always a bug.
- **Plurals:** `ChoiceFormat` handles English-style "0 / 1 / many", but many languages need more categories (Tamil and English two, Russian or Arabic more; from memory CLDR plural rules). For real i18n use ICU4J `MessageFormat` with `{n, plural, one{…} other{…}}` (from memory); in plain JDK, keep `choice` simple.
- **Thread safety:** `MessageFormat` is **not** thread-safe (it says so in the source comment). Don't share one in a static field across request threads; create per use, use a `ThreadLocal`, or let a framework cache it per thread/locale.
- **Never put user input into the pattern:** a user name with `{` or `'` breaks formatting; pass it as an **argument**.
- **Locale explicitly:** `MessageFormat.format(p, args)` uses the default locale; a server's default may be `en` or anything. Use `new MessageFormat(p, locale)`.
- **Logs:** SLF4J `{}` placeholders are not `MessageFormat`; `'` has no meaning there and no number grouping happens.

## 6. Java built-ins used today, explained
- **`new MessageFormat(String, Locale)` / `applyPattern`:** parse once, O(n); throws `IllegalArgumentException` for bad patterns.
- **`format(Object[])` / `format(Object, StringBuffer, FieldPosition)`:** O(output) plus sub-formats; uses a `StringBuffer` inside.
- **`MessageFormat.format(String, Object...)` (static):** parse + format each call, default locale.
- **`toPattern()`, `getFormatsByArgumentIndex()`, `parse(String)`:** rebuild a pattern; the formats per index (`[null, null]` for `{1} before {0}`); parse text back (`"Vicky has 1,234 files"` → `["Vicky", 1234L]`, a `Long`, checked here).
- **`new ChoiceFormat(String)` / `format(double)` / `ChoiceFormat.nextDouble(x)`:** O(c) parse and lookup; `nextDouble(1.0)` = `1.0000000000000002`.
- **`NumberFormat.getInstance(Locale)` / `getIntegerInstance`:** a `DecimalFormat`, `#,##0.###` / `#,##0` for `en_US`, `RoundingMode.HALF_EVEN`.
- **`Integer.parseInt` / `Character.digit(c, 10)`:** the index parse; any Unicode decimal digit ([Backend Day 103](day-103-how-integer-parseint-and-tostring-work-inside.md)).
- **`Double.toString`, `new BigDecimal(double)`:** shortest digits vs the exact value; my `DigitList` port compares them to know which way the conversion rounded.
- **`Math.nextUp`:** the `<` limit.
- **`String.trim().toLowerCase(Locale.ROOT)`:** the keyword fallback; `Locale.ROOT` avoids the Turkish dotless-i problem (`"TIME".toLowerCase(tr)` is `tıme`, checked here).

## 7. Common mistakes
- **A single apostrophe in text** (`Don't {0}`) → the rest is quoted; write `''` (`QUOTE_PAIR_TOGGLES` changes 4,852 results).
- **Thinking a missing argument throws** → it prints `{1}`; test with the real argument count (`MISSING_ARG_EMPTY`, 14,533).
- **Expecting `null` to become empty** → it prints `null` (`NULL_EMPTY`, 2,188).
- **Counting braces wrongly** when writing your own parser: `}` inside a nested choice must not end the argument (`NO_BRACE_DEPTH`, 12,186).
- **Keeping the spaces before a type** (`SPACES_KEPT_IN_TYPE`, 3,633: only error messages change) or **ASCII-only digits** (`ASCII_DIGITS_ONLY`, 3,580: `{١}` would fail).
- **Reading `1<` as "1 or more"** → it means "more than 1" (`LESS_THAN_INCLUSIVE`, 7,034).
- **Expecting an empty result below the first limit** → you get the first text (`BELOW_FIRST_EMPTY`, 3,763).
- **Forgetting the choice re-format** → `{0,number,integer} files` printed raw (`CHOICE_NO_RECURSION`, 2,052).
- **HALF_UP thinking:** `{0,number,integer}` of `2.5` is `2`, of `1.5` is `2` (`HALF_UP_ROUNDING`, 387).
- **No grouping:** the default number format adds commas (`NO_GROUPING`, 2,935); for IDs use `{0,number,#}` or pass a String (otherwise `1,234,567` lands in your URL).
- **Sharing one `MessageFormat` across threads.**
- **Putting user text in the pattern instead of the arguments.**

## 8. Every-corner checklist
- [ ] `'` toggles quoting; `''` is one `'`; `'{'` is a literal brace.
- [ ] Inside an argument, quotes are kept and passed on to the sub-format.
- [ ] `}` alone in text is fine; `{` without `}` is an error, unless inside nested braces (then silently dropped).
- [ ] Index: `Integer.parseInt` (sign, leading zeros, any Unicode digit); < 0 and ≥ 10,000 are errors.
- [ ] Type keyword: exact, then trimmed + lower-cased with `Locale.ROOT`; leading spaces of the type skipped.
- [ ] Missing argument → `{n}`; `null` → `null`; extra arguments ignored.
- [ ] A number with no type still uses the locale's `NumberFormat` (grouping, 3 decimals, half-even).
- [ ] Doubles round their shortest digits; `0.0005` → `0`, `0.0025` → `0.003`, `-0.0` → `-0`.
- [ ] Choice: `#`/`≤` = from, `<` = above (`nextUp`), ascending limits, below-first → first text, NaN → first text, empty → AIOOBE.
- [ ] A choice result containing `{` is formatted again with the same arguments; a literal `{` there needs `'''{'''`.
- [ ] Not thread-safe; default locale in the static method.

## 9. Interview questions with answers
1. **Why does `MessageFormat.format("Don't forget {0}", x)` print `Dont forget {0}`?** `'` starts a quoted section, so `t forget {0}` is literal text and the apostrophe is removed. Write `''`.
2. **How does `MessageFormat` work inside?** It parses the pattern once with a four-segment state machine (text, index, type, style) into literal text + arrays of offsets, argument numbers and sub-formats; `format` walks those slots and appends each argument formatted by its sub-format.
3. **What happens with a missing or `null` argument?** Missing → the placeholder `{n}` is printed; `null` → the text `null`. No exception.
4. **How do you pluralize?** `{0,choice,0#no files|1#one file|1<{0,number,integer} files}`; `<` means "greater than"; the chosen text is formatted again, so it can contain arguments. For languages with more plural forms, ICU's `plural`.
5. **Is it thread-safe?** No. Create one per use, use a `ThreadLocal`, or a per-thread cache; the static `format` creates a new one each call.
6. **`MessageFormat` vs `String.format`?** `MessageFormat`: indexed, reorderable arguments (translators can move `{1}` before `{0}`), locale number/date formats, choice; slower (about 0.7–1 µs here vs about 0.3 µs). `String.format`: `%s`/`%d`, positional `%2$s`, faster, no `'` trap ([Backend Day 113](day-113-how-string-format-and-formatter-work-inside.md)).
7. **Why does `{0,number}` print `1,234.568` for `1234.5675` but `0` for `0.0005`?** It rounds the shortest decimal digits half-even, using whether `Double.toString` rounded up or down to settle ties; `0.0005` hits a `DigitList` edge where that extra check is skipped and the tie goes down.
8. **How did you check your version?** Same output as the JDK on 32 corner cases and 100,000 random patterns (including exception messages), 11 planted bugs all caught, and an independent Python model agreeing on 20,000 JDK results.

## 10. Scenario-based questions
1. **The French translation shows `Lutilisateur {0} a été supprimé`.** A single `'` quoted the rest. Fix the bundle to `l''utilisateur`, and add a CI lint over all `.properties` patterns (odd lone apostrophes, `'` before `{`).
2. **An email says "You have {1} new messages".** The code passed one argument; `MessageFormat` doesn't throw. Add a test that formats every bundle key with its expected argument count and fails on a leftover `{n}`.
3. **Order IDs appear as `1,234,567` in a link.** `{0}` with a `Long` used the number format with grouping; pass `String.valueOf(id)` or use `{0,number,#}`.
4. **Under load, messages sometimes come out mixed up.** A shared static `MessageFormat` was used by many threads; use a per-call instance or a `ThreadLocal`, and keep the pattern cache (Strings) shared instead.
5. **Profiling shows `MessageFormat.format` in a hot logging path.** Each call parses the pattern and creates a `NumberFormat` for numeric arguments (about 1 µs); switch to the logger's `{}` placeholders or plain concatenation.

## 11. Practice tasks and quick revision
**Practice:** [12 problems](day-135-practice-problems.md): unquoting text, cutting a pattern into segments, the index parse, keyword matching, the missing/`null` rules, `ChoiceFormat` parsing and lookup, grouping, the choice re-format, escaping a literal for a pattern, and two lints (apostrophes, placeholders vs argument count).

**Quick revision:**
- Parse once: text + slots (offset, index, sub-format); format walks the slots.
- `'` quotes, `''` is `'`; missing → `{n}`; `null` → `null`; numbers get grouping even with no type.
- Choice: `#` from, `<` above, last limit ≤ x, below first → first text, `{` in the result → formatted again.
- Doubles round their shortest digits half-even (`0.0005` → `0`, `0.0025` → `0.003`).
- Not thread-safe; give a locale; slower than `String.format`.

**Related days:** `String.format` and `Formatter` inside in [Backend Day 113](day-113-how-string-format-and-formatter-work-inside.md); `Double.toString` shortest digits in [Backend Day 108](day-108-how-double-tostring-and-parsedouble-work-inside.md); `Integer.parseInt` in [Backend Day 103](day-103-how-integer-parseint-and-tostring-work-inside.md); rounding money in [Backend Day 42](day-42-money-bigdecimal-rounding.md); strings in [Backend Day 56](day-56-strings-in-depth.md).

**Revision plan:**
1. Today: run the state machine by hand on `Don''t {0} '{'x'}' {1,choice,0#a|1<b}`.
2. Tomorrow: write the plural pattern for "no / one / N files" and explain `<`.
3. In 3 days: practice problems 2, 6 and 9 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
