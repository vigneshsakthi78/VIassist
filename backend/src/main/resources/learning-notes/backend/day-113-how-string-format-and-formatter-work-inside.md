# Backend Day 113: How `String.format` and `java.util.Formatter` Work Inside (the format string is **parsed completely first**, so one bad `%q` at the end throws before anything is printed; each specifier is `%[index$][flags][width][.precision]conversion`; the checks run in a **fixed order** that decides which exception you get; then the arguments are taken in order, by number or **again with `<`**, and printed with signs, zero padding **after** the sign, grouping, parentheses, and **two's complement** for negative `int`, `long`, `short` and `byte` in hex and octal)

**Goal:**
- Read any format string the way `Formatter` does: where a specifier starts and ends, what each flag means, which conversions take a width or a precision, and which argument each specifier uses.
- Predict the output for the integer, string, character and boolean conversions (`%d %o %x %X %s %S %c %b %h %n %%`), including the surprising ones: `%x` of `-1` is `ffffffff`, of `(byte) -1` is `ff`, of `BigInteger.valueOf(-255)` is `-ff`; `%b` of the string `"false"` is `true`; `%S` of `ßtraße` is `SSTRASSE`; `%,015d` of `-1234567` is `-000001,234,567`.
- Predict **which exception** a bad format string throws, because the checks run in a fixed order.
- Know the costs on this box: `String.format("%d", i)` is about 75–104 ns against 9.9–11.0 ns for `Integer.toString`.
- Ready for: "Why does `%x` print `ffffffff` for -1?", "Why did my log line throw `UnknownFormatConversionException`?", "What does `%2$s` mean?", "Why is `String.format` slow in a hot loop?", "Why does `%d` throw `IllegalFormatConversionException` for a `String`?".

**Run:** `javac FmtLab.java && java FmtLab` on JDK 21 (about 2 seconds: a demo string taken apart, 39 corners compared with the JDK, 40,000 random format strings with random arguments compared with `String.format`, then 10 planted bugs). The timed part: `javac FmtLab.java FmtTimed.java && java FmtTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** the `java.util.Formatter` Javadoc and its source as I remember them, **not opened on this run**. What makes the rules here trustworthy is the comparison: my formatter must give the same text, or throw an exception of the same class, as `String.format(Locale.ROOT, ...)` on every one of 40,000 random cases. Floating-point conversions (`%f %e %g %a`) and dates (`%t`) are left out (Days 72 and 108 cover `%.2f` and `Double.toString`).
- `FmtLab` printed the same output on 6 runs (md5 `05721281`), and the pasted output is a 7th.
- **Checked by a separate program:** `java FmtLab FILE` dumps the 40,000 cases with the JDK's answers; `xcheck.py` formats them with its own Python formatter, which finds each specifier with **one regular expression** shaped like the JDK's own pattern (the lab walks characters), formats integers with Python's `format`, computes Java's `hashCode` itself for `%h`, and replays the 10 planted bugs (section 3).
- `FmtTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **What I changed after a run:**
  - My first formatter differed from the JDK on **1,178 of 20,000** cases, every one of them a different exception class for an illegal string: I had the checks in the wrong order. Three rules fixed all of them: for `%d %o %x` a missing width is reported **before** a bad flag combination and before a precision; for `%s %b %h` a `#` on `%b`/`%h` comes first, then a missing width, then the other bad flags; and **`<` is a flag**, so `%<n` and `%<%` throw `IllegalFormatFlagsException`. Then 20,000/20,000.
  - That fuzz threw on 85% of its cases, so it tested the printing rules lightly. I added **a second set of 20,000** mostly legal strings with matching argument types (75% print). Both sets: 20,000/20,000.
  - Trying some hand-written cases next to the JDK (`%.d`, `%0$s`, `%1$<s`, `abc%`) showed three more rules: a `.` without digits is an unknown conversion (I had thrown an anonymous precision exception), **index 0** throws `IllegalFormatArgumentIndexException`, and **`<` wins over an explicit `1$`**. I fixed them, added them to the corners and to the random generator, and re-ran: still 40,000/40,000.
  - The Python check first differed on 676 cases, all of them its own mistakes: a tab printed by `%c` (byte 9) broke my dump's tab-separated columns (now escaped), Python counted a surrogate pair as one character where Java counts two for width and precision, and Python checked a conversion letter before the index and flags. After the fixes, 40,000/40,000.

**What you'll be able to do after this:**
- Write a `Formatter` for the integer and text conversions (about 150 lines) that agrees with the JDK, exceptions included.
- Read a format string character by character and say what it prints or throws.
- Choose between `String.format`, a reused `Formatter`, `StringBuilder` and text blocks with `formatted`, knowing what each costs.

---

## 1. Simple explanation
A format string is like a **form letter with blanks**: "Dear ____, your order ____ ships on ____." Each `%…` is a blank, with instructions written inside it: which answer goes there, how wide the blank is, and how to write the answer.

```text
   "%-6s|%+,8d|%(07d|%#x|%08X|%2$s|%<d|%c|%b%n"
    ^^^^  ^^^^^  ^^^^^ ^^^ ^^^^ ^^^^ ^^^ ^^ ^^^^
    |     |      |     |   |    |    |   |  %b  "true" unless the argument is null or Boolean.FALSE;  %n  the line separator
    |     |      |     |   |    |    |   %c  one character (a char, or an int code point)
    |     |      |     |   |    |    %<d  the SAME argument as the previous specifier, again
    |     |      |     |   |    %2$s  argument number 2 (1-based), whatever the order
    |     |      |     |   %08X  upper-case hex, zero-padded to 8: -1 -> FFFFFFFF
    |     |      |     %#x  hex with a 0x prefix: 255 -> 0xff
    |     |      %(07d  negative in parentheses, zero-padded to 7 in total: -42 -> (00042)
    |     +,8d  always a sign, groups of 3 digits, width 8: 1234567 -> +1,234,567
    %-6s  a string, left-justified in 6 columns: "id" -> "id    "
```

`String.format(fmt, args)` is `new Formatter().format(fmt, args).toString()`. It works in **two steps**:
1. **Parse.** Cut the whole string into plain text and specifiers. Each specifier is `%`, an optional **argument index** `n$`, any **flags** from `-#+ 0,(<`, an optional **width**, an optional **`.precision`**, and one **conversion** character. Each specifier is **checked now**: duplicate flags, an index of 0, a missing width, flags that can't go together (`+` with space, `-` with `0`), a precision where there can't be one, flags the conversion doesn't take, an unknown conversion. **The first failure throws, before any text is produced**, so `"%d %q"` throws `UnknownFormatConversionException` even though `%d` was fine.
2. **Print.** Walk the pieces. Plain text is copied. A specifier takes its argument: the **next ordinary** one, the numbered one (`2$`), or the **previous** one (`<`); a missing argument throws `MissingFormatArgumentException`. Then the conversion turns the argument into text (and may still throw, for example `%d` of a `String` is `IllegalFormatConversionException`), the precision cuts it (text conversions only), upper case is applied for `%S %X %B %H %C`, and the width pads it with spaces (on the left, or on the right with `-`).

**Integers in detail:** `%d` writes the sign and the decimal digits; `,` groups them in threes (the locale's separator; `Locale.ROOT` uses `,`); `+` writes `+` for positives, a space writes ` `, `(` writes negatives as `(5)`. `0` pads with zeros **between the sign and the digits** (`%05d` of -42 is `-0042`, not `00-42`), and the zeros are **not** grouped. `%x` and `%o` of a negative `byte`, `short`, `int` or `long` print its **two's complement** for that type's width (`ff`, `ffff`, `ffffffff`, 16 `f`s), so they take no sign flags; a negative **`BigInteger`** prints a minus sign (`-ff`) and does take `+`, space and `(`. `#` adds `0x` or `0`.

**Underneath:** a `Formatter` writes to an `Appendable` (a `StringBuilder` by default). Each call parses the format string again (as I remember the source, into a list of `FormatString` objects); nothing is cached, which is why a hot loop pays the parse every time (section 4).

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Format specifier** | `%[argument_index$][flags][width][.precision]conversion` |
| **Ordinary index** | No `n$` and no `<`: the next argument in order; numbered specifiers don't move it |
| **Explicit index `n$`** | Argument n, 1-based; `0$` is illegal |
| **Relative index `<`** | A flag: reuse the previous specifier's argument |
| **Flags** | `-` left-justify, `#` alternate form (`0x`, `0`), `+` always sign, space sign-or-space, `0` zero-pad, `,` grouping, `(` parentheses for negatives |
| **Width** | The minimum number of characters (UTF-16 chars); padding is added to reach it |
| **Precision** | For `%s %b %h`: the maximum number of characters; not allowed for `%d %o %x %c %n %%` |
| **Conversion** | The letter: `b h s c d o x n %` (upper case = upper-case output) |
| **Two's complement** | The bit pattern of a negative number; `%x` of `(byte) -1` reads the 8 bits `11111111` as `ff` |
| **`Locale.ROOT`** | The neutral locale: `,` for grouping, no locale-specific digits; pass it for machine-readable text |

## 3. The program: a formatter next to the JDK's
```java
import java.io.*;
import java.math.BigInteger;
import java.util.*;

// String.format / java.util.Formatter for the non-floating conversions (b h s c d o x n %), written by hand and fuzzed against the JDK.
public class FmtLab {
    enum Bug { NONE, ZERO_PAD_BEFORE_SIGN, NEGATIVE_HEX_SIGNED, BYTE_HEX_AS_INT, NO_GROUPING, PAREN_KEEPS_MINUS, PRECISION_AFTER_PAD,
               ORDINARY_INDEX_AFTER_EXPLICIT_RESETS, LT_USES_NEXT, PARSE_LAZILY, BOOLEAN_TRUE_ONLY_FOR_TRUE }
    static Bug bug = Bug.NONE;

    // the JDK's own class with this name is package-private, so mine has the same simple name
    static final class IllegalFormatArgumentIndexException extends IllegalArgumentException { IllegalFormatArgumentIndexException(int i) { super("Illegal format argument index = " + i); } }
    static final class Spec { int index; String flags = ""; int width = -1, precision = -1; char conv; boolean upper; String text; }
    static final String FLAGS = "-#+ 0,(<";   // '<' is a flag too: "use the previous argument"

    // phase 1: parse the whole format string; any bad specifier throws before anything is printed
    static List<Object> parse(String f) {
        List<Object> out = new ArrayList<>(); int i = 0;
        while (i < f.length()) {
            int p = f.indexOf('%', i);
            if (p < 0) { out.add(f.substring(i)); break; }
            if (p > i) out.add(f.substring(i, p));
            int j = p + 1; Spec s = new Spec(); s.index = 0;
            // argument index: digits followed by '$', or '<'
            int k = j; while (k < f.length() && Character.isDigit(f.charAt(k))) k++;
            if (k < f.length() && f.charAt(k) == '$' && k > j) { s.index = Integer.parseInt(f.substring(j, k)); if (s.index == 0) throw new IllegalFormatArgumentIndexException(0); j = k + 1; }
            int fs = j; while (j < f.length() && FLAGS.indexOf(f.charAt(j)) >= 0) j++;
            s.flags = f.substring(fs, j); if (has(s, '<')) s.index = -1;                // '<' wins over an explicit n$
            for (char c : s.flags.toCharArray()) if (s.flags.indexOf(c) != s.flags.lastIndexOf(c)) throw new DuplicateFormatFlagsException(String.valueOf(c));
            int ws = j; while (j < f.length() && Character.isDigit(f.charAt(j))) j++;
            if (j > ws) s.width = Integer.parseInt(f.substring(ws, j));
            if (j < f.length() && f.charAt(j) == '.') {
                int ps = ++j; while (j < f.length() && Character.isDigit(f.charAt(j))) j++;
                if (j == ps) throw new UnknownFormatConversionException(String.valueOf(f.charAt(p + 1)));   // the JDK names the character after the %
                s.precision = Integer.parseInt(f.substring(ps, j));
            }
            if (j >= f.length()) throw new UnknownFormatConversionException("%");
            char c = f.charAt(j);
            if ("bBhHsScCdoxXn%".indexOf(c) < 0) throw new UnknownFormatConversionException(String.valueOf(c));
            s.conv = Character.toLowerCase(c); s.upper = Character.isUpperCase(c) && c != 'n'; s.text = f.substring(p, j + 1);
            check(s); out.add(s); i = j + 1;
        }
        return out;
    }
    static boolean has(Spec s, char c) { return s.flags.indexOf(c) >= 0; }
    // the checks, in the JDK's order for each kind of conversion (the first failing one decides the exception)
    static void check(Spec s) {
        switch (s.conv) {
            case 'n', '%' -> {
                if (s.precision >= 0) throw new IllegalFormatPrecisionException(s.precision);
                if (s.conv == '%') { if (!s.flags.isEmpty() && !s.flags.equals("-")) throw new IllegalFormatFlagsException(s.flags);
                    if (has(s, '-') && s.width < 0) throw new MissingFormatWidthException(s.text); }
                else { if (s.width >= 0) throw new IllegalFormatWidthException(s.width); if (!s.flags.isEmpty()) throw new IllegalFormatFlagsException(s.flags); }
            }
            case 'b', 'h', 's' -> {
                if (s.conv != 's' && has(s, '#')) throw new FormatFlagsConversionMismatchException("#", s.conv);
                if (has(s, '-') && s.width < 0) throw new MissingFormatWidthException(s.text);
                for (char c : "+ 0,(".toCharArray()) if (has(s, c)) throw new FormatFlagsConversionMismatchException(String.valueOf(c), s.conv);
            }
            case 'c' -> {
                if (s.precision >= 0) throw new IllegalFormatPrecisionException(s.precision);
                for (char c : "#+ 0,(".toCharArray()) if (has(s, c)) throw new FormatFlagsConversionMismatchException(String.valueOf(c), s.conv);
                if (has(s, '-') && s.width < 0) throw new MissingFormatWidthException(s.text);
            }
            default -> {                                                   // d, o, x
                if ((has(s, '-') || has(s, '0')) && s.width < 0) throw new MissingFormatWidthException(s.text);
                if ((has(s, '+') && has(s, ' ')) || (has(s, '-') && has(s, '0'))) throw new IllegalFormatFlagsException(s.flags);
                if (s.precision >= 0) throw new IllegalFormatPrecisionException(s.precision);
                if (s.conv == 'd' && has(s, '#')) throw new FormatFlagsConversionMismatchException("#", s.conv);
                if (s.conv != 'd' && has(s, ',')) throw new FormatFlagsConversionMismatchException(",", s.conv);
            }
        }
    }

    // phase 2: print, taking arguments in order (ordinary), by number (n$) or again (<)
    record Lazy(String text) {}
    static String format(String f, Object... args) {
        List<Object> parts = bug == Bug.PARSE_LAZILY ? split(f) : parse(f);
        StringBuilder sb = new StringBuilder(); int ordinary = 0, last = -1;
        for (Object o : parts) {
            if (o instanceof String t) { sb.append(t); continue; }
            if (o instanceof Lazy z) o = parse(z.text()).get(0);          // the bug: each specifier is checked only when it is reached
            Spec s = (Spec) o;
            if (s.conv == 'n') { sb.append(System.lineSeparator()); continue; }
            if (s.conv == '%') { sb.append(justify(s, "%")); continue; }
            int at;
            if (s.index > 0) { at = s.index - 1; if (bug == Bug.ORDINARY_INDEX_AFTER_EXPLICIT_RESETS) ordinary = s.index; }
            else if (s.index < 0) { if (last < 0) throw new MissingFormatArgumentException(s.text); at = bug == Bug.LT_USES_NEXT ? ordinary : last; }
            else at = ordinary++;
            if (at >= args.length) throw new MissingFormatArgumentException(s.text);
            last = at; sb.append(one(s, args[at]));
        }
        return sb.toString();
    }
    // for the PARSE_LAZILY bug: cut the text at each '%' up to the next conversion letter, without checking anything yet
    static List<Object> split(String f) {
        List<Object> out = new ArrayList<>(); int i = 0;
        while (i < f.length()) {
            int p = f.indexOf('%', i); if (p < 0) { out.add(f.substring(i)); break; }
            if (p > i) out.add(f.substring(i, p));
            int j = p + 1; while (j < f.length() && "bBhHsScCdoxXn%".indexOf(f.charAt(j)) < 0 && Character.isLetter(f.charAt(j)) == false) j++;
            int e = Math.min(f.length(), j + 1); out.add(new Lazy(f.substring(p, e))); i = e;
        }
        return out;
    }

    static String one(Spec s, Object a) {
        String r;
        switch (s.conv) {
            case 'b' -> r = a == null ? "false" : a instanceof Boolean b ? b.toString() : bug == Bug.BOOLEAN_TRUE_ONLY_FOR_TRUE ? "false" : "true";
            case 'h' -> r = a == null ? "null" : Integer.toHexString(a.hashCode());
            case 's' -> { if (has(s, '#') && !(a instanceof Formattable)) throw new FormatFlagsConversionMismatchException("#", 's'); r = String.valueOf(a); }
            case 'c' -> r = a == null ? "null" : character(s, a);
            default -> r = a == null ? "null" : integer(s, a);
        }
        if (s.precision >= 0 && s.precision < r.length() && bug != Bug.PRECISION_AFTER_PAD) r = r.substring(0, s.precision);
        if (s.upper) r = r.toUpperCase(Locale.ROOT);
        String j = justify(s, r);
        if (bug == Bug.PRECISION_AFTER_PAD && s.precision >= 0 && s.precision < j.length()) j = j.substring(0, s.precision);
        return j;
    }
    static String character(Spec s, Object a) {
        int cp;
        if (a instanceof Character ch) return String.valueOf(ch);
        else if (a instanceof Byte b) cp = b; else if (a instanceof Short sh) cp = sh; else if (a instanceof Integer i) cp = i;
        else throw new IllegalFormatConversionException('c', a.getClass());
        if (!Character.isValidCodePoint(cp)) throw new IllegalFormatCodePointException(cp);
        return new String(Character.toChars(cp));
    }
    static String integer(Spec s, Object a) {
        BigInteger v; int bits;
        if (a instanceof Byte b) { v = BigInteger.valueOf(b); bits = 8; } else if (a instanceof Short sh) { v = BigInteger.valueOf(sh); bits = 16; }
        else if (a instanceof Integer i) { v = BigInteger.valueOf(i); bits = 32; } else if (a instanceof Long l) { v = BigInteger.valueOf(l); bits = 64; }
        else if (a instanceof BigInteger bi) { v = bi; bits = 0; } else throw new IllegalFormatConversionException(s.conv, a.getClass());
        boolean big = bits == 0;
        if (s.conv != 'd' && !big) for (char c : "+ (".toCharArray()) if (has(s, c)) throw new FormatFlagsConversionMismatchException(String.valueOf(c), s.conv);
        String digits, prefix = ""; boolean neg = v.signum() < 0;
        if (s.conv == 'd') { digits = v.abs().toString(); if (has(s, ',') && bug != Bug.NO_GROUPING) digits = group(digits); }
        else {
            int radix = s.conv == 'x' ? 16 : 8;
            if (!big && neg) {
                int w = bug == Bug.BYTE_HEX_AS_INT && bits < 32 ? 32 : bits;
                if (bug == Bug.NEGATIVE_HEX_SIGNED) digits = v.abs().toString(radix);
                else { digits = v.add(BigInteger.ONE.shiftLeft(w)).toString(radix); neg = false; }
            } else { digits = v.abs().toString(radix); }
            if (!big && bug == Bug.NEGATIVE_HEX_SIGNED && v.signum() < 0) { /* keeps neg = true: prints a minus sign */ }
            else if (!big) neg = false;
            if (has(s, '#')) prefix = radix == 16 ? "0x" : "0";
        }
        String lead = neg ? (has(s, '(') ? "(" : "-") : has(s, '+') ? "+" : has(s, ' ') ? " " : "";
        if (neg && has(s, '(') && bug == Bug.PAREN_KEEPS_MINUS) lead = "(-";
        String trail = neg && has(s, '(') ? ")" : "";
        String body = prefix + digits;
        if (has(s, '0')) {
            int need = s.width - lead.length() - body.length() - trail.length();
            if (need > 0) { String z = "0".repeat(need); body = bug == Bug.ZERO_PAD_BEFORE_SIGN ? body : prefix + z + digits; if (bug == Bug.ZERO_PAD_BEFORE_SIGN) lead = z + lead; }
        }
        String r = lead + body + trail;
        return s.upper ? r.toUpperCase(Locale.ROOT) : r;
    }
    static String group(String d) { StringBuilder sb = new StringBuilder(); int n = d.length(); for (int i = 0; i < n; i++) { if (i > 0 && (n - i) % 3 == 0) sb.append(','); sb.append(d.charAt(i)); } return sb.toString(); }
    static String justify(Spec s, String r) {
        if (s.width <= r.length()) return r;
        String pad = " ".repeat(s.width - r.length());
        return has(s, '-') ? r + pad : pad + r;
    }

    // ---- the fuzz ----
    static final Random R = new Random(113);
    static String randSpec() {
        StringBuilder b = new StringBuilder("%");
        int x = R.nextInt(40); if (x < 2) b.append('<'); else if (x < 8) b.append(1 + R.nextInt(4)).append('$'); else if (x == 8) b.append("0$"); else if (x == 9) b.append("1$<");
        int nf = R.nextInt(10) < 6 ? 0 : 1 + R.nextInt(2); for (int i = 0; i < nf; i++) b.append(FLAGS.charAt(R.nextInt(FLAGS.length() - 1)));
        if (R.nextInt(3) == 0) b.append(1 + R.nextInt(12));
        if (R.nextInt(6) == 0) b.append('.').append(R.nextInt(6));
        b.append("dddxxoXsSbBhcCn%".charAt(R.nextInt(16)));
        if (R.nextInt(60) == 0) b.setCharAt(b.length() - 1, "qy".charAt(R.nextInt(2)));
        return b.toString();
    }
    // the second fuzz set: specifiers that are mostly legal, with arguments of a matching type, so the printing rules get exercised
    static String validSpec(List<Object> args) {
        char conv = "ddddxxooXsSbBhHcCn%".charAt(R.nextInt(19)); StringBuilder b = new StringBuilder("%");
        String allowed = switch (conv) { case 'd' -> "-+ 0,("; case 'x', 'o', 'X' -> "-#0"; case 'n' -> ""; case '%' -> "-"; default -> "-"; };
        if (R.nextInt(8) == 0 && conv != 'n' && conv != '%') b.append('<');
        StringBuilder fl = new StringBuilder(); for (int i = 0; i < 2; i++) if (!allowed.isEmpty() && R.nextBoolean()) { char c = allowed.charAt(R.nextInt(allowed.length())); if (fl.indexOf(String.valueOf(c)) < 0) fl.append(c); }
        b.append(fl);
        if ((fl.indexOf("-") >= 0 || fl.indexOf("0") >= 0 || R.nextBoolean()) && conv != 'n') b.append(1 + R.nextInt(25));
        if ("sSbBhH".indexOf(conv) >= 0 && R.nextInt(3) == 0) b.append('.').append(R.nextInt(8));
        b.append(conv);
        if ("dxoX".indexOf(conv) >= 0) args.add(R.nextInt(5) == 0 ? randArg() : switch (R.nextInt(5)) { case 0 -> (byte) R.nextInt(256); case 1 -> (short) R.nextInt(65536); case 2 -> R.nextLong() >> R.nextInt(64);
            case 3 -> new BigInteger(80, R).subtract(BigInteger.ONE.shiftLeft(79)); default -> R.nextBoolean() ? R.nextInt() : R.nextInt(2000) - 1000; });
        else if ("cC".indexOf(conv) >= 0) args.add(R.nextInt(4) == 0 ? (Object) (0x1F600 + R.nextInt(80)) : (char) ('a' + R.nextInt(26)));
        else if (conv != 'n' && conv != '%') args.add(randArg());
        return b.toString();
    }
    static Object randArg() {
        switch (R.nextInt(10)) {
            case 0, 1 -> { int[] edge = { 0, -1, 1, Integer.MIN_VALUE, Integer.MAX_VALUE, 1234567, -9876 }; return R.nextBoolean() ? edge[R.nextInt(edge.length)] : R.nextInt(); }
            case 2 -> { return R.nextBoolean() ? Long.MIN_VALUE + R.nextInt(3) : R.nextLong() >> R.nextInt(60); }
            case 3 -> { return new BigInteger(70, R).subtract(BigInteger.ONE.shiftLeft(69)); }
            case 4 -> { return (byte) R.nextInt(256); }
            case 5 -> { return (short) R.nextInt(65536); }
            case 6 -> { return new String[] { "abc", "Chennai", "", "ßtraße", "x y" }[R.nextInt(5)]; }
            case 7 -> { return (char) ('a' + R.nextInt(26)); }
            case 8 -> { return R.nextBoolean(); }
            default -> { return null; }
        }
    }
    static String jdk(String f, Object[] a) { try { return "= " + String.format(Locale.ROOT, f, a); } catch (Exception e) { return "! " + e.getClass().getSimpleName(); } }
    static String mine(String f, Object[] a) { try { return "= " + format(f, a); } catch (Exception e) { return "! " + e.getClass().getSimpleName(); } }
    static String esc(String t) { StringBuilder b = new StringBuilder(); for (char c : t.toCharArray()) { if (c == '\n') b.append("\\n"); else if (c < 32 || c > 126 || c == '\\') b.append(String.format("\\u%04x", (int) c)); else b.append(c); } return b.toString(); }
    static String show(Object o) { return o == null ? "null" : o.getClass().getSimpleName().charAt(0) + ":" + o; }

    public static void main(String[] args) throws IOException {
        System.out.println("== Demo: one format string, step by step");
        String f = "%-6s|%+,8d|%(07d|%#x|%08X|%2$s|%<d|%c|%b%n"; Object[] a = { "id", 1234567, -42, 255, -1, 'Z', "no" };
        for (Object o : parse(f)) System.out.println(o instanceof Spec s ? String.format("  spec %-7s index %2d flags '%s' width %2d precision %2d conversion %c%s", s.text, s.index, s.flags, s.width, s.precision, s.conv, s.upper ? " (upper)" : "") : "  text '" + o + "'");
        System.out.println("  JDK : " + jdk(f, a).replace("\n", "\\n")); System.out.println("  mine: " + mine(f, a).replace("\n", "\\n"));
        String[][] corners = { { "%05d", "-42" }, { "%x", "-1" }, { "%x", "b-1" }, { "%x", "B-255" }, { "%,d", "-1234567" }, { "%(d", "-5" }, { "%+ d", "1" }, { "%-05d", "1" }, { "%-d", "1" }, { "%.2d", "1" },
            { "%#d", "1" }, { "%,x", "1" }, { "%+x", "1" }, { "%+x", "B-255" }, { "%#o", "8" }, { "%.3s", "sChennai" }, { "%S", "sßtraße" }, { "%b", "null" }, { "%b", "sfalse" }, { "%c", "i128512" }, { "%c", "i-1" }, { "%d %d", "1" }, { "%<s", "sx" }, { "%2$s %s", "sa sb" }, { "%d %q", "1" }, { "%5n", "" }, { "%-%", "" }, { "%5%", "" }, { "%<n", "" }, { "%(08d", "-123" }, { "%,015d", "-1234567" }, { "%#08x", "255" }, { "%h", "sChennai" }, { "%#s", "sx" }, { "%.d", "i1" }, { "%0$s", "sx" }, { "%1$<s", "sx" }, { "%01$s", "sx" }, { "abc%", "" } };
        System.out.println("\n== Corners (JDK vs mine)");
        for (String[] c : corners) {
            List<Object> l = new ArrayList<>();
            for (String t : c[1].split(" ")) { if (t.isEmpty()) continue; char k = t.charAt(0); String v = t.substring(1);
                l.add(k == 's' ? v : k == 'b' ? (Object) Byte.valueOf(v) : k == 'B' ? new BigInteger(v) : k == 'i' ? Integer.valueOf(v) : t.equals("null") ? null : Integer.valueOf(t)); }
            Object[] arr = l.toArray(); String j = jdk(c[0], arr), m = mine(c[0], arr);
            System.out.printf("  %-9s %-22s JDK %-38s %s%n", c[0], Arrays.stream(arr).map(FmtLab::show).toList(), j.replace("\n", "\\n"), j.equals(m) ? "mine same" : "mine DIFFERENT: " + m);
        }
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        int n = 40_000, same = 0, threw = 0, same2 = 0, threw2 = 0; Map<String, Integer> kinds = new TreeMap<>(); List<String[]> cases = new ArrayList<>(); List<Object[]> argl = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            StringBuilder fb = new StringBuilder(); int specs = 1 + R.nextInt(3); Object[] ar;
            if (i < 20_000) {
                for (int k = 0; k < specs; k++) { if (R.nextBoolean()) fb.append("ab".charAt(R.nextInt(2))); fb.append(randSpec()); }
                ar = new Object[R.nextInt(4)]; for (int k = 0; k < ar.length; k++) ar[k] = randArg();
            } else {
                List<Object> al = new ArrayList<>();
                for (int k = 0; k < specs; k++) { if (R.nextBoolean()) fb.append("ab".charAt(R.nextInt(2))); fb.append(validSpec(al)); }
                if (R.nextInt(10) == 0) fb.append("%2$s");
                ar = al.toArray();
            }
            String j = jdk(fb.toString(), ar), m = mine(fb.toString(), ar);
            if (i >= 20_000) { if (j.equals(m)) same2++; if (j.startsWith("!")) threw2++; }
            if (j.equals(m)) same++; else if (System.getenv("FMTDIFF") != null) System.out.println("  DIFF " + fb + " " + Arrays.stream(ar).map(FmtLab::show).toList() + " JDK " + j + " mine " + m);
            if (j.startsWith("!") && i < 20_000) { threw++; kinds.merge(j.substring(2), 1, Integer::sum); }
            cases.add(new String[] { fb.toString(), j }); argl.add(ar);
            if (dump != null) { StringBuilder d = new StringBuilder(); for (Object o : ar) d.append('\t').append(esc(o == null ? "n:" : o.getClass().getSimpleName() + ":" + o));
                dump.println(esc(fb.toString()) + "\t" + esc(j) + d); }
        }
        if (dump != null) dump.close();
        System.out.printf("%n== Fuzz set 1: 20,000 random format strings with random arguments%n  mine equal to String.format: %,d/20,000; the JDK threw on %,d:%n", same - same2, threw);
        for (var e : kinds.entrySet()) System.out.printf("    %-42s %,6d%n", e.getKey(), e.getValue());
        System.out.printf("== Fuzz set 2: 20,000 mostly legal format strings with matching arguments%n  mine equal to String.format: %,d/20,000; the JDK threw on %,d, printed %,d%n", same2, threw2, 20_000 - threw2);
        System.out.println("\n== Planted bugs (each must differ from the JDK on some fuzz cases)");
        int caught = 0;
        for (Bug b : Bug.values()) { if (b == Bug.NONE) continue; bug = b; int d = 0; for (int i = 0; i < n; i++) if (!mine(cases.get(i)[0], argl.get(i)).equals(cases.get(i)[1])) d++; bug = Bug.NONE;
            if (d > 0) caught++; System.out.printf("  %-38s cases differing %,6d/%,d%s%n", b, d, n, d > 0 ? "" : " NOT CAUGHT"); }
        System.out.println("  " + caught + "/10 planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== Demo: one format string, step by step
  spec %-6s    index  0 flags '-' width  6 precision -1 conversion s
  text '|'
  spec %+,8d   index  0 flags '+,' width  8 precision -1 conversion d
  text '|'
  spec %(07d   index  0 flags '(0' width  7 precision -1 conversion d
  text '|'
  spec %#x     index  0 flags '#' width -1 precision -1 conversion x
  text '|'
  spec %08X    index  0 flags '0' width  8 precision -1 conversion x (upper)
  text '|'
  spec %2$s    index  2 flags '' width -1 precision -1 conversion s
  text '|'
  spec %<d     index -1 flags '<' width -1 precision -1 conversion d
  text '|'
  spec %c      index  0 flags '' width -1 precision -1 conversion c
  text '|'
  spec %b      index  0 flags '' width -1 precision -1 conversion b
  spec %n      index  0 flags '' width -1 precision -1 conversion n
  JDK : = id    |+1,234,567|(00042)|0xff|FFFFFFFF|1234567|1234567|Z|true\n
  mine: = id    |+1,234,567|(00042)|0xff|FFFFFFFF|1234567|1234567|Z|true\n

== Corners (JDK vs mine)
  %05d      [I:-42]                JDK = -0042                                mine same
  %x        [I:-1]                 JDK = ffffffff                             mine same
  %x        [B:-1]                 JDK = ff                                   mine same
  %x        [B:-255]               JDK = -ff                                  mine same
  %,d       [I:-1234567]           JDK = -1,234,567                           mine same
  %(d       [I:-5]                 JDK = (5)                                  mine same
  %+ d      [I:1]                  JDK ! IllegalFormatFlagsException          mine same
  %-05d     [I:1]                  JDK ! IllegalFormatFlagsException          mine same
  %-d       [I:1]                  JDK ! MissingFormatWidthException          mine same
  %.2d      [I:1]                  JDK ! IllegalFormatPrecisionException      mine same
  %#d       [I:1]                  JDK ! FormatFlagsConversionMismatchException mine same
  %,x       [I:1]                  JDK ! FormatFlagsConversionMismatchException mine same
  %+x       [I:1]                  JDK ! FormatFlagsConversionMismatchException mine same
  %+x       [B:-255]               JDK = -ff                                  mine same
  %#o       [I:8]                  JDK = 010                                  mine same
  %.3s      [S:Chennai]            JDK = Che                                  mine same
  %S        [S:ßtraße]             JDK = SSTRASSE                             mine same
  %b        [null]                 JDK = false                                mine same
  %b        [S:false]              JDK = true                                 mine same
  %c        [I:128512]             JDK = 😀                                   mine same
  %c        [I:-1]                 JDK ! IllegalFormatCodePointException      mine same
  %d %d     [I:1]                  JDK ! MissingFormatArgumentException       mine same
  %<s       [S:x]                  JDK ! MissingFormatArgumentException       mine same
  %2$s %s   [S:a, S:b]             JDK = b a                                  mine same
  %d %q     [I:1]                  JDK ! UnknownFormatConversionException     mine same
  %5n       []                     JDK ! IllegalFormatWidthException          mine same
  %-%       []                     JDK ! MissingFormatWidthException          mine same
  %5%       []                     JDK =     %                                mine same
  %<n       []                     JDK ! IllegalFormatFlagsException          mine same
  %(08d     [I:-123]               JDK = (000123)                             mine same
  %,015d    [I:-1234567]           JDK = -000001,234,567                      mine same
  %#08x     [I:255]                JDK = 0x0000ff                             mine same
  %h        [S:Chennai]            JDK = 8f7c7268                             mine same
  %#s       [S:x]                  JDK ! FormatFlagsConversionMismatchException mine same
  %.d       [I:1]                  JDK ! UnknownFormatConversionException     mine same
  %0$s      [S:x]                  JDK ! IllegalFormatArgumentIndexException  mine same
  %1$<s     [S:x]                  JDK ! MissingFormatArgumentException       mine same
  %01$s     [S:x]                  JDK = x                                    mine same
  abc%      []                     JDK ! UnknownFormatConversionException     mine same

== Fuzz set 1: 20,000 random format strings with random arguments
  mine equal to String.format: 20,000/20,000; the JDK threw on 17,303:
    DuplicateFormatFlagsException                 831
    FormatFlagsConversionMismatchException      4,618
    IllegalFormatArgumentIndexException           711
    IllegalFormatCodePointException               184
    IllegalFormatConversionException            1,125
    IllegalFormatFlagsException                 1,157
    IllegalFormatPrecisionException             2,928
    IllegalFormatWidthException                   501
    MissingFormatArgumentException              3,010
    MissingFormatWidthException                 1,787
    UnknownFormatConversionException              451
== Fuzz set 2: 20,000 mostly legal format strings with matching arguments
  mine equal to String.format: 20,000/20,000; the JDK threw on 5,008, printed 14,992

== Planted bugs (each must differ from the JDK on some fuzz cases)
  ZERO_PAD_BEFORE_SIGN                   cases differing    429/40,000
  NEGATIVE_HEX_SIGNED                    cases differing  2,948/40,000
  BYTE_HEX_AS_INT                        cases differing  1,456/40,000
  NO_GROUPING                            cases differing    678/40,000
  PAREN_KEEPS_MINUS                      cases differing    536/40,000
  PRECISION_AFTER_PAD                    cases differing  2,418/40,000
  ORDINARY_INDEX_AFTER_EXPLICIT_RESETS   cases differing     80/40,000
  LT_USES_NEXT                           cases differing  1,419/40,000
  PARSE_LAZILY                           cases differing  2,269/40,000
  BOOLEAN_TRUE_ONLY_FOR_TRUE             cases differing  2,885/40,000
  10/10 planted bugs caught
```

**Reading the output:**
- **The demo** shows the parse: 9 specifiers and the text between them, each with its index (0 = ordinary, −1 = `<`), flags, width and precision. The JDK and my formatter print the same line.
- **The corners** are one line each: `%05d` of −42 is `-0042`; `%x` of `-1` is `ffffffff` but of the byte `-1` is `ff` and of the `BigInteger` −255 is `-ff`; `%+ d` and `%-05d` are illegal flag pairs; `%-d` has no width; `%,x` and `%+x` are illegal for an `int` but `%+x` is fine for a `BigInteger`; `%b` of the string `"false"` is `true`; `%<s` with no previous argument throws; `%2$s %s` prints `b a`; `%d %q` throws although `%d` comes first; `%5%` pads a percent sign; `%(08d` of −123 is `(000123)`; `%,015d` of −1234567 pads with ungrouped zeros.
- **Set 1** is mostly illegal strings: the JDK threw on 86.5% of them; the table shows which exception how often. **Set 2** is mostly legal: 74.96% printed. My formatter matched every case of both.
- **The planted bugs** each change hundreds or thousands of the 40,000 answers; the weakest is `ORDINARY_INDEX_AFTER_EXPLICIT_RESETS` (80), which needs an explicit index followed by an ordinary specifier.

**The independent check in Python (`xcheck.py`):**
```python
# Independent check of FmtLab in Python: one regular expression per specifier (the shape of the JDK's own pattern, not the
# lab's character loop), checks in the JDK's order, Python's int formatting, and its own Java hashCode for %h. It reads the
# 40,000 dumped cases with the JDK's answers, and also replays the 10 planted bugs to count how many cases each one changes.
import re, sys, collections
SPEC = re.compile(r'%(\d+\$)?([-#+ 0,(<]*)?(\d+)?(\.\d+)?([a-zA-Z%])')
class Fail(Exception): pass
def bad(name): raise Fail(name)
def unesc(t): return re.sub(r'\\u([0-9a-f]{4})', lambda m: chr(int(m[1], 16)), t).replace('\\n', '\n').encode('utf-16', 'surrogatepass').decode('utf-16', 'surrogatepass')
def esc(t):
    out = []
    for ch in t:
        for u in ([ord(ch)] if ord(ch) < 0x10000 else [0xD800 + ((ord(ch) - 0x10000) >> 10), 0xDC00 + ((ord(ch) - 0x10000) & 0x3FF)]):
            out.append('\\n' if u == 10 else chr(u) if 32 <= u <= 126 and u != 92 else '\\u%04x' % u)
    return ''.join(out)
def ulen(t): return len(t.encode('utf-16-le', 'surrogatepass')) // 2       # Java counts UTF-16 chars
def i32(x): x &= 0xFFFFFFFF; return x - (1 << 32) if x >> 31 else x
def jhash(t, v):
    if t in ('Integer', 'Byte', 'Short'): return v
    if t == 'Long': return i32(v ^ ((v & (2**64 - 1)) >> 32))
    if t == 'Boolean': return 1231 if v else 1237
    if t == 'Character': return ord(v)
    if t == 'String':
        h = 0
        units = [int.from_bytes(v.encode('utf-16-be', 'surrogatepass')[i:i + 2], 'big') for i in range(0, len(v.encode('utf-16-be', 'surrogatepass')), 2)]
        for u in units: h = i32(31 * h + u)
        return h
    if t == 'BigInteger':
        a = abs(v); mag = []
        while a: mag.append(a & 0xFFFFFFFF); a >>= 32
        h = 0
        for w in reversed(mag): h = i32(31 * h + i32(w))
        return i32(h * (1 if v > 0 else -1 if v < 0 else 0))
def tokens(f):
    out, i = [], 0
    while i < len(f):
        p = f.find('%', i)
        if p < 0: out.append(f[i:]); break
        if p > i: out.append(f[i:p])
        m = SPEC.match(f, p)
        if not m: out.append(('err', 'UnknownFormatConversionException', None)); i = p + 1; continue
        out.append(('spec', m, f[p:m.end()])); i = m.end()     # an unknown letter is reported by spec_of, after the index and flags
    return out
def lazy_tokens(f):           # the PARSE_LAZILY bug: the lab cuts each specifier at the first conversion character or letter
    out, i = [], 0
    while i < len(f):
        p = f.find('%', i)
        if p < 0: out.append(f[i:]); break
        if p > i: out.append(f[i:p])
        j = p + 1
        while j < len(f) and f[j] not in 'bBhHsScCdoxXn%' and not f[j].isalpha(): j += 1
        e = min(len(f), j + 1); out.append(('lazy', f[p:e], None)); i = e
    return out
def spec_of(m):
    idx, flags, width, prec, conv = m.groups(); flags = flags or ''
    index = int(idx[:-1]) if idx else 0
    if idx and index == 0: bad('IllegalFormatArgumentIndexException')      # the index is checked before the flags
    for c in flags:
        if flags.count(c) > 1: bad('DuplicateFormatFlagsException')
    if '<' in flags: index = -1
    if conv not in 'bBhHsScCdoxXn%': bad('UnknownFormatConversionException')
    s = dict(index=index, flags=flags, width=int(width) if width else -1, prec=int(prec[1:]) if prec else -1, conv=conv.lower(), upper=conv.isupper() and conv != 'n', text=m[0])
    F, w, pr, c = s['flags'], s['width'], s['prec'], s['conv']
    if c in 'n%':
        if pr >= 0: bad('IllegalFormatPrecisionException')
        if c == '%':
            if F not in ('', '-'): bad('IllegalFormatFlagsException')
            if '-' in F and w < 0: bad('MissingFormatWidthException')
        else:
            if w >= 0: bad('IllegalFormatWidthException')
            if F: bad('IllegalFormatFlagsException')
    elif c in 'bhs':
        if c != 's' and '#' in F: bad('FormatFlagsConversionMismatchException')
        if '-' in F and w < 0: bad('MissingFormatWidthException')
        if set(F) & set('+ 0,('): bad('FormatFlagsConversionMismatchException')
    elif c == 'c':
        if pr >= 0: bad('IllegalFormatPrecisionException')
        if set(F) & set('#+ 0,('): bad('FormatFlagsConversionMismatchException')
        if '-' in F and w < 0: bad('MissingFormatWidthException')
    else:
        if ('-' in F or '0' in F) and w < 0: bad('MissingFormatWidthException')
        if ('+' in F and ' ' in F) or ('-' in F and '0' in F): bad('IllegalFormatFlagsException')
        if pr >= 0: bad('IllegalFormatPrecisionException')
        if c == 'd' and '#' in F: bad('FormatFlagsConversionMismatchException')
        if c != 'd' and ',' in F: bad('FormatFlagsConversionMismatchException')
    return s
def integer(s, t, v, bug):
    F, c = s['flags'], s['conv']
    if t not in ('Byte', 'Short', 'Integer', 'Long', 'BigInteger'): bad('IllegalFormatConversionException')
    big = t == 'BigInteger'; bits = {'Byte': 8, 'Short': 16, 'Integer': 32, 'Long': 64}.get(t, 0)
    if c != 'd' and not big and set(F) & set('+ ('): bad('FormatFlagsConversionMismatchException')
    neg, prefix = v < 0, ''
    if c == 'd':
        digits = str(abs(v)) if bug == 'NO_GROUPING' or ',' not in F else f'{abs(v):,}'
    else:
        fmt = 'x' if c == 'x' else 'o'
        if neg and not big:
            if bug == 'NEGATIVE_HEX_SIGNED': digits = format(-v, fmt)
            else: digits = format(v + (1 << (32 if bug == 'BYTE_HEX_AS_INT' and bits < 32 else bits)), fmt); neg = False
        else: digits = format(abs(v), fmt)
        if '#' in F: prefix = '0x' if c == 'x' else '0'
    lead = ('(' if '(' in F else '-') if neg else '+' if '+' in F else ' ' if ' ' in F else ''
    if neg and '(' in F and bug == 'PAREN_KEEPS_MINUS': lead = '(-'
    trail = ')' if neg and '(' in F else ''
    body = prefix + digits
    if '0' in F:
        need = s['width'] - len(lead) - len(body) - len(trail)
        if need > 0:
            if bug == 'ZERO_PAD_BEFORE_SIGN': lead = '0' * need + lead
            else: body = prefix + '0' * need + digits
    r = lead + body + trail
    return r.upper() if s['upper'] else r
def one(s, t, v, bug):
    c = s['conv']
    if c == 'b': r = 'false' if t == 'n' else ('true' if v else 'false') if t == 'Boolean' else 'false' if bug == 'BOOLEAN_TRUE_ONLY_FOR_TRUE' else 'true'
    elif c == 'h': r = 'null' if t == 'n' else format(jhash(t, v) & 0xFFFFFFFF, 'x')
    elif c == 's':
        if '#' in s['flags']: bad('FormatFlagsConversionMismatchException')
        r = 'null' if t == 'n' else ('true' if v else 'false') if t == 'Boolean' else str(v)
    elif c == 'c':
        if t == 'n': r = 'null'
        elif t == 'Character': r = v
        elif t in ('Byte', 'Short', 'Integer'):
            if not 0 <= v <= 0x10FFFF: bad('IllegalFormatCodePointException')
            r = chr(v)
        else: bad('IllegalFormatConversionException')
    else: r = 'null' if t == 'n' else integer(s, t, v, bug)
    if 0 <= s['prec'] < ulen(r) and bug != 'PRECISION_AFTER_PAD': r = r[:s['prec']]
    if s['upper']: r = r.upper()
    if s['width'] > ulen(r): r = r + ' ' * (s['width'] - ulen(r)) if '-' in s['flags'] else ' ' * (s['width'] - ulen(r)) + r
    if bug == 'PRECISION_AFTER_PAD' and 0 <= s['prec'] < ulen(r): r = r[:s['prec']]
    return r
def run(f, args, bug=None):
    try:
        toks = lazy_tokens(f) if bug == 'PARSE_LAZILY' else tokens(f)
        if bug != 'PARSE_LAZILY':
            parsed = []
            for tk in toks:
                if isinstance(tk, str): parsed.append(tk)
                elif tk[0] == 'err': bad(tk[1])
                else: parsed.append(spec_of(tk[1]))
            toks = parsed
        out, ordinary, last = [], 0, -1
        for tk in toks:
            if isinstance(tk, str): out.append(tk); continue
            if isinstance(tk, tuple):                        # lazy: check this one now
                m = SPEC.match(tk[1])
                if not m: bad('UnknownFormatConversionException')
                tk = spec_of(m)
            s = tk
            if s['conv'] == 'n': out.append('\n'); continue
            if s['conv'] == '%': w = s['width']; out.append(('%' + ' ' * (w - 1) if '-' in s['flags'] else ' ' * (w - 1) + '%') if w > 1 else '%'); continue
            if s['index'] > 0:
                at = s['index'] - 1
                if bug == 'ORDINARY_INDEX_AFTER_EXPLICIT_RESETS': ordinary = s['index']
            elif s['index'] < 0:
                if last < 0: bad('MissingFormatArgumentException')
                at = ordinary if bug == 'LT_USES_NEXT' else last
            else: at = ordinary; ordinary += 1
            if at >= len(args): bad('MissingFormatArgumentException')
            last = at; out.append(one(s, *args[at], bug))
        return '= ' + ''.join(out)
    except Fail as e: return '! ' + e.args[0]
def arg(a):
    t, _, v = a.partition(':'); v = unesc(v)
    if t in ('Integer', 'Long', 'BigInteger', 'Byte', 'Short'): return (t, int(v))
    if t == 'Boolean': return (t, v == 'true')
    return (t, v)
cases = []
for line in open(sys.argv[1], encoding='ascii'):
    parts = line.rstrip('\n').split('\t'); cases.append((unesc(parts[0]), parts[1], [arg(a) for a in parts[2:]]))
same = [run(f, a) == esc(r) or esc(run(f, a)) == r for f, r, a in cases]
print(f'set 1: Python equal to the JDK on {sum(same[:20000]):,}/20,000; set 2: {sum(same[20000:]):,}/20,000')
kinds = collections.Counter(r[2:] for f, r, a in cases[:20000] if r.startswith('!'))
print('JDK exceptions in set 1, recounted:', ', '.join(f'{k} {v:,}' for k, v in sorted(kinds.items())))
mine = [run(f, a) for f, r, a in cases]
for b in ['ZERO_PAD_BEFORE_SIGN', 'NEGATIVE_HEX_SIGNED', 'BYTE_HEX_AS_INT', 'NO_GROUPING', 'PAREN_KEEPS_MINUS', 'PRECISION_AFTER_PAD',
          'ORDINARY_INDEX_AFTER_EXPLICIT_RESETS', 'LT_USES_NEXT', 'PARSE_LAZILY', 'BOOLEAN_TRUE_ONLY_FOR_TRUE']:
    print(f'bug model {b:38} cases differing {sum(run(f, a, b) != m for (f, r, a), m in zip(cases, mine)):,}/40,000')
```

Its output on the dump:

```text
set 1: Python equal to the JDK on 20,000/20,000; set 2: 20,000/20,000
JDK exceptions in set 1, recounted: DuplicateFormatFlagsException 831, FormatFlagsConversionMismatchException 4,618, IllegalFormatArgumentIndexException 711, IllegalFormatCodePointException 184, IllegalFormatConversionException 1,125, IllegalFormatFlagsException 1,157, IllegalFormatPrecisionException 2,928, IllegalFormatWidthException 501, MissingFormatArgumentException 3,010, MissingFormatWidthException 1,787, UnknownFormatConversionException 451
bug model ZERO_PAD_BEFORE_SIGN                   cases differing 429/40,000
bug model NEGATIVE_HEX_SIGNED                    cases differing 2,948/40,000
bug model BYTE_HEX_AS_INT                        cases differing 1,456/40,000
bug model NO_GROUPING                            cases differing 678/40,000
bug model PAREN_KEEPS_MINUS                      cases differing 536/40,000
bug model PRECISION_AFTER_PAD                    cases differing 2,418/40,000
bug model ORDINARY_INDEX_AFTER_EXPLICIT_RESETS   cases differing 80/40,000
bug model LT_USES_NEXT                           cases differing 1,419/40,000
bug model PARSE_LAZILY                           cases differing 2,269/40,000
bug model BOOLEAN_TRUE_ONLY_FOR_TRUE             cases differing 2,885/40,000
```

- Python matched the JDK on all 40,000 cases, and each of its 10 bug models changes exactly as many cases as the lab's planted bug does.

## 4. Timed: what formatting costs
```java
import java.util.*;

// Times String.format against plain alternatives on JDK 21 (best of 7 rounds of 200,000 calls; times change on every run, results don't).
public class FmtTimed {
    interface Job { String run(int i); }
    static double time(Job j, long[] sum) {
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) { long s = System.nanoTime(), h = 0; for (int i = 0; i < 200_000; i++) h += j.run(i).length(); best = Math.min(best, (System.nanoTime() - s) / 200_000.0); sum[0] += h; }
        return best;
    }
    public static void main(String[] args) {
        long[] sum = { 0 }; StringBuilder buf = new StringBuilder(); Formatter reused = new Formatter(buf, Locale.ROOT);
        double f1 = time(i -> String.format("%d", i), sum), t1 = time(i -> Integer.toString(i), sum);
        double f2 = time(i -> String.format("INV-%06d/%s", i, "IN"), sum);
        double t2 = time(i -> { String d = Integer.toString(i); StringBuilder b = new StringBuilder(16).append("INV-"); for (int k = d.length(); k < 6; k++) b.append('0'); return b.append(d).append("/IN").toString(); }, sum);
        double f3 = time(i -> { buf.setLength(0); reused.format("INV-%06d/%s", i, "IN"); return buf.toString(); }, sum);
        double f4 = time(i -> String.format("%,d", i * 997L), sum);
        double m2 = time(i -> FmtLab.format("INV-%06d/%s", i, "IN"), sum);
        System.out.printf("String.format(\"%%d\"): %.0f ns; Integer.toString: %.1f ns%n", f1, t1);
        System.out.printf("String.format(\"INV-%%06d/%%s\"): %.0f ns; StringBuilder by hand: %.1f ns; one reused Formatter: %.0f ns; my FmtLab.format: %.0f ns%n", f2, t2, f3, m2);
        System.out.printf("String.format(\"%%,d\"): %.0f ns%n", f4);
        System.out.println("same text both ways: " + String.format("INV-%06d/%s", 42, "IN").equals("INV-000042/IN") + " (sum " + (sum[0] > 0) + ")");
    }
}
```

Real output (JDK 21):

```text
String.format("%d"): 104 ns; Integer.toString: 11.0 ns
String.format("INV-%06d/%s"): 249 ns; StringBuilder by hand: 31.4 ns; one reused Formatter: 238 ns; my FmtLab.format: 244 ns
String.format("%,d"): 522 ns
same text both ways: true (sum true)
```

- **`String.format("%d", i)`: 75–104 ns** per call; `Integer.toString(i)`: **9.9–11.0 ns**. The format string is parsed on every call, a `Formatter` and a `StringBuilder` are made, and the argument is boxed into an `Object[]`.
- **A padded invoice id** `INV-%06d/%s`: **249–282 ns** with `String.format`, **25.4–31.4 ns** with a `StringBuilder` by hand, **229–264 ns** with one reused `Formatter` (reusing it saves little: the parse is the cost), and **244–270 ns** with my `FmtLab.format`, which also parses every time.
- **`%,d`** (with the default locale, as most code calls it): **505–554 ns**: grouping looks up the locale's separator (through `DecimalFormatSymbols`, as I remember the source) on every call.
- **What to do with it:** `String.format` is fine for log messages that are built once and for user-facing text; in a loop that runs millions of times (ids, CSV, metrics names), use `StringBuilder` or precompute. Logging frameworks' `{}` placeholders are cheaper still because they skip the work when the level is off.

## 5. Patterns in production practice
- **Pass a locale for machine-readable text:** `String.format(Locale.ROOT, "%,d", n)`. I tried `%,d` of 1234567 in four locales on this box: `de_DE` writes `1.234.567`, `ar_EG` writes `١٬٢٣٤٬٥٦٧` (Arabic-Indic digits), and `en_IN` and `hi_IN` write `1,234,567` (Java's formatter does not use the lakh grouping `12,34,567`). The box's default locale is `en`. For JSON, CSV, file names and SQL, use `Locale.ROOT` (or don't use `%,d` at all).
- **`"…".formatted(args)`** (JDK 15+) is `String.format(this, args)`, the same cost; nice with text blocks.
- **Prefer explicit indices in translated messages:** `"%2$s sent %1$d files"` lets a translation reorder the words without changing the code; `java.text.MessageFormat` (`{0}`) is the other common way.
- **Validate format strings at build time:** IDE and Error Prone checks catch `%d` with a `String` argument; a format string from configuration should be tried once at start-up.
- **Logging:** `log.info("user {} paid {}", id, amount)` (SLF4J) instead of `String.format`, so nothing is formatted when INFO is off.
- **Hex dumps:** `%02x` of a `byte` variable is fine: it is boxed to a `Byte` and prints two's complement in 8 bits (`ff`). The trap is turning it into an `int` first (`(int) b`, `b + 0`), which prints `ffffffff`; mask with `b & 0xff`, or use `HexFormat` (JDK 17+).

## 6. Java built-ins used today, explained
| Built-in | What it does inside | Cost |
|---|---|---|
| `String.format(Locale, String, Object...)` | `new Formatter(locale).format(...).toString()`: parse, then print to a `StringBuilder` | parse + print each call; boxes primitives |
| `Formatter(Appendable, Locale)` | writes to any `Appendable`; `format` returns `this` for chaining | the same parse per call |
| `BigInteger.toString(radix)` | repeated division (Schoenhage recursive split for big numbers) | O(n²) for n digits, tiny here |
| `BigInteger.add(ONE.shiftLeft(w))` | how the lab makes two's complement: −1 + 2^32 = 0xffffffff | O(words) |
| `String.toUpperCase(Locale.ROOT)` | per-character upper case; `ß` becomes `SS`, so the length can grow | O(n) |
| `Character.toChars(cp)` / `isValidCodePoint` | a code point to 1 or 2 UTF-16 chars; valid means 0 to 0x10FFFF (lone surrogates included) | O(1) |
| `Integer.toHexString(h)` | `%h`: the hash code as unsigned hex | O(1) |
| `IllegalFormatException` subclasses | all extend `IllegalArgumentException`; the class name tells you which rule failed | — |

## 7. Common mistakes
- `%d` with a `String`, `Double` or `Character`: `IllegalFormatConversionException` at run time; with `null` it prints `null`.
- `%x` of a negative `int` expecting `-1`: it prints `ffffffff`; use `Integer.toString(v, 16)` for a signed hex.
- `%02x` of a byte promoted to `int` (`b & 0xff` forgotten when the byte comes as an `int`): `ffffff80`.
- `%b` of a non-null non-Boolean: always `true` (even the string `"false"`); use `Boolean.parseBoolean`.
- Forgetting that `%n` is the platform's line separator (`\r\n` on Windows) while `\n` is always LF.
- A `%` in user text passed as the format string: `String.format(userText)` throws on `50% off`; use `format("%s", userText)`.
- Relying on the default locale for numbers in files or protocols.
- `%.2s` expecting two code points: precision counts UTF-16 chars, so it can cut an emoji in half.
- `String.format` in a hot loop.

## 8. Every-corner checklist
- [ ] The whole string is parsed first; the first bad specifier throws before any output.
- [ ] Specifier order: index `n$`, flags (with `<`), width, `.precision`, conversion.
- [ ] `0$` is illegal; `<` wins over `n$`; numbered specifiers don't move the ordinary counter.
- [ ] Integer checks: missing width (for `-` or `0`), then `+`/space and `-`/`0` pairs, then precision, then `#` on `%d` or `,` on `%o %x`.
- [ ] Text checks: `#` on `%b %h`, missing width, then `+ 0 , (` and space; `%c` also rejects precision and `#`.
- [ ] `%n`: no precision, width or flags; `%%`: no precision, only the `-` flag (with a width).
- [ ] Zero padding goes after the sign or `(` and after `0x`; it is not grouped.
- [ ] Negative `byte`/`short`/`int`/`long` in `%x %o`: two's complement of that width; `BigInteger`: a minus sign.
- [ ] `%b`: `false` only for `null` and `Boolean.FALSE`.
- [ ] Width and precision count UTF-16 chars; upper case can lengthen text (`ß` → `SS`).
- [ ] Machine-readable output uses `Locale.ROOT`.

## 9. Interview questions with answers
1. **What happens inside `String.format`?** A new `Formatter` parses the whole string into text and specifiers (checking each), then prints each piece into a `StringBuilder` with its argument.
2. **Why does `%x` of -1 print `ffffffff`?** For `int`, `long`, `short` and `byte`, `%x` and `%o` print the two's-complement bits of that width; only `BigInteger` gets a minus sign.
3. **What do `%2$s` and `%<s` mean?** Argument 2; the same argument as the previous specifier.
4. **Why did `"%d %q"` throw without printing the `%d`?** Parsing comes first and checks every specifier.
5. **Where do the zeros go in `%08d` of -42?** After the sign: `-0000042`.
6. **How do you print a literal percent sign?** `%%` (it takes a width and `-`).
7. **Is `String.format` thread-safe?** Yes: each call makes its own `Formatter`. A shared `Formatter` is not.
8. **Why is it slow?** Parsing per call, boxing into `Object[]`, a new `StringBuilder`, locale lookups for grouping. About 7 to 9 times `Integer.toString` here.
9. **What does `%b` print for `"false"`?** `true`: any non-null non-Boolean is true.
10. **How do you make output independent of the server's locale?** Pass `Locale.ROOT`.

## 10. Scenario-based questions
1. **"A log line with a user's message crashed the request."** The message was used as the format string and contained `%`. Use a placeholder (`log.info("{}", msg)` or `format("%s", msg)`).
2. **"Invoices from the German server show `1.234,00`."** Default locale; pass `Locale.ROOT` (or format money with `BigDecimal` and an explicit format, Day 94).
3. **"A hex dump shows `ffffff8a` instead of `8a`."** A `byte` was widened to `int` before `%02x`; mask with `& 0xff` or use `HexFormat.of().toHexDigits(b)`.
4. **"Generating 10 million CSV lines takes 4 seconds."** `String.format` per line; switch to `StringBuilder` and measure (section 4: 8 to 11 times faster for a padded id).
5. **"After a translation, the message prints the names in the wrong order."** Use explicit indices (`%2$s … %1$s`) so translators can reorder.

## 11. Practice tasks and quick revision
**Practice:** [day-113-practice-problems.md](day-113-practice-problems.md) has 12 problems: splitting a specifier into its parts, which argument each specifier uses, the check order for integers, the check order for text conversions, `%d` with sign, zeros and parentheses, `%x`/`%o` of negatives by type, `%,d` grouping, `%s` with width and precision, `%b` and `%h` of any value, `%c` with code points, `%S` when upper case changes the length, and user text used as the format.

**Tasks:**
1. Add `%e` and `%f` for `BigDecimal` to the lab and fuzz them against the JDK.
2. Add `Formattable` support for `%s` with `#` and check `-` and width through `formatTo`.
3. Write a linter that reads Java sources and checks `String.format` calls whose format string is a literal: argument count and types.
4. Cache parsed format strings in the lab and measure the speed-up on the invoice id.
5. Compare `MessageFormat` with `String.format` on the same messages (escaping of `'`, `{0,number}`).

**Quick revision:**
- Parse everything first; the first bad specifier throws.
- `%[n$][flags][width][.prec]conv`; `<` is a flag; `0$` illegal; `<` beats `n$`.
- Zero padding after the sign, ungrouped; `(` for negatives; `+`/space and `-`/`0` don't mix.
- `%x %o`: two's complement for byte/short/int/long, sign for `BigInteger`.
- `%b` false only for null/FALSE; `%n` is the platform separator; `Locale.ROOT` for machines.
