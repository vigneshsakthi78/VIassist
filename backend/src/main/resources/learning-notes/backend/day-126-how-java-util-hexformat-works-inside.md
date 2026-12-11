# Backend Day 126: How `java.util.HexFormat` Works Inside (and the Older `Integer.toHexString` and `parseUnsignedInt`) (since Java 17, `HexFormat` turns bytes into hex text and back: `ff:00:0a`, `0xff, 0x00`, `FF000A`; inside it is **two 16-entry digit tables** (lower and upper case) for formatting, **one 256-entry table** from character to value for parsing, and a **fixed stride** (prefix + 2 digits + suffix + delimiter) so parsing never searches, it only checks characters at known places; the object is immutable, so `HexFormat.of()` is one shared instance and every `with…` call returns a new one)

**Goal:**
- Know how `HexFormat` works inside on JDK 21, with a simple equivalent and its cost: `of`, `ofDelimiter`, `withPrefix` / `withSuffix` / `withUpperCase`, `formatHex`, `parseHex`, `toHexDigits` (byte, char, short, int, long, and long with a digit count), `fromHexDigit(s)`, `isHexDigit`.
- Know the corners: `parseHex("")` is an empty array, `formatHex(new byte[0])` is `""` even with a prefix, `fromHexDigits("")` is **0**, `fromHexDigits("ffffffff")` is **−1** (no overflow error), 9 digits throw, upper and lower case are **both** accepted when parsing, `NumberFormatException` for a bad digit but `IllegalArgumentException` for a bad layout, and `Character.digit` accepts full-width letters that `HexFormat` refuses.
- Know the older methods: `Integer.toHexString` (no padding, negatives as 8 digits), `Integer.parseInt("ffffffff", 16)` throws but `parseUnsignedInt` gives −1, and `BigInteger.toString(16)` drops leading zeros.
- Ready for: "Print a byte array as hex", "Why is `String.format("%02x")` slow?", "Parse a MAC address", "Why does `Integer.toHexString((byte) -1)` print `ffffffff`?", "What's the difference between `>>` and `>>>` here?", "Is `HexFormat` thread-safe?".

**Run:** `javac HexLab.java && java HexLab` on JDK 21 (about 4 s: the behaviour tour, 100,000 random cases, the look-alikes, then 11 planted bugs). The timed part: `javac HexTimed.java && java HexTimed` (about 1.5 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read `java/util/HexFormat.java` and `Integer.toHexString`, `toUnsignedString0`, `formatUnsignedInt` and `parseUnsignedInt` from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes them (comments removed). Because that is not byte for byte the installed JDK, **every rule was checked against the installed JDK** by the lab.
- **Three ways for every input:** (1) my rebuild, written from the source; (2) the real JDK; (3) a slow **truth** that shares no trick with either (`String.format("%02x")` and a `StringJoiner` for formatting; a parser that walks the text with `startsWith`; `Long.toHexString` for `toHexString`). Rebuild and JDK must agree exactly, **including the exception class**; the truth must agree on the bytes or on "error".
- **Inputs:** 100,000 random cases: 8 delimiters (including none, a newline and `::`), 5 prefixes, 4 suffixes, both cases, 0–12 bytes with extra 0, −1, −128, 127, 15, 16; 60% of the parse inputs are corrupted (a character replaced, deleted or inserted from `0aF9:G x-,\n#h;Zf`, an Arabic-Indic `٣` or a full-width `Ａ`, cut short, or upper-cased). **1,200,000 comparisons, 0 failed.** Plus all 65,536 `char` values through `isHexDigit`: 0 differ.
- `HexLab` printed the same output on 6 runs (md5 `f8c12ec5`), and the pasted output is a 7th. `HexTimed`'s numbers are ranges over 7 runs; the pasted output is an 8th.
- **Checked by a separate program:** `java HexLab FILE` dumps 6,000 more random cases (24,000 lines) with the JDK's answers; `xcheck.py` (Python 3) recomputes them with `format(x, '02x')`, one **regular expression** per layout, and `int(s, 16)`: **0 differ**. To show it can fail, a Python formatter that forgets the suffix differs on 2,784 of the 6,000 formatting lines.
- **What I changed after a run, disclosed:**
  - **A planted bug that couldn't fire:** `DIGITS_NO_LOWERCASE` changes how the static digit table is built, but a static table is built once when the class loads, so switching the bug on later did nothing. Before the first full run the compiler error elsewhere made me reread the code and I caught it: the table is now built by a method that the bug loop calls again. (This is also a real lesson: static state ignores later configuration.)
  - **My first Python check was wrong, not the JDK:** the dump didn't record whether `toHexDigits` was called on an upper-case format, so 2,240 lines "differed" only in case. The dump now carries the flag; 0 differ.
  - **My first timing warmed up too little** (5 calls), so the first of 7 runs was often 5× slower and the ranges were useless. Each method now warms up with as many calls as one timed run.
  - **Output kept ASCII:** the JDK's error message for `٣` contains the character itself; the lab prints it as `\u0663` so the output is the same whatever the terminal's encoding.
  - **Honest weak spots:** `FROMHEX_NO_LATIN1_CHECK` (227) and `PARSE_NO_EVEN_CHECK` (219) are caught only by the few corrupted inputs that contain a non-Latin-1 character or have an odd length with no delimiters; the two look-alikes in Section 3 are not bugs at all.

**What you'll be able to do after this:**
- Explain and write, from memory, table-based hex formatting and parsing, with prefix, suffix and delimiter, and say what each costs.
- Choose the right method for each job (bytes ↔ text, one number ↔ fixed digits, unsigned values) and avoid the slow and the wrong ones.
- Know the corners that make hex code fail in production: signed bytes, leading zeros, odd lengths, non-ASCII digits, and which exception you get.

---

## 1. Simple explanation
> **In one line:** a byte is two hex digits, the high 4 bits and the low 4 bits, and `HexFormat` gets each digit by looking it up in a 16-character table; going back, it looks each character up in a 256-entry table and checks that the delimiters are exactly where the fixed layout says they must be.
>
> **Picture:** a typist with a card showing `0123456789abcdef`: for each byte she reads two numbers 0–15 and copies the characters at those places. A second card, for reading, lists every keyboard character with its value or a cross.

### 1.1 The tables and the object
From the jdk21u source:

```java
private static final byte[] UPPERCASE_DIGITS = { '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F', };
private static final byte[] LOWERCASE_DIGITS = { '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f', };
private static final byte[] DIGITS = { /* 256 entries: -1 everywhere except '0'-'9' -> 0-9, 'A'-'F' and 'a'-'f' -> 10-15 */ };
private static final HexFormat HEX_FORMAT = new HexFormat("", "", "", LOWERCASE_DIGITS);

private HexFormat(String delimiter, String prefix, String suffix, byte[] digits) { ... }   // four final fields
public static HexFormat of() { return HEX_FORMAT; }                                          // one shared instance
public static HexFormat ofDelimiter(String delimiter) { return new HexFormat(delimiter, "", "", LOWERCASE_DIGITS); }
public HexFormat withUpperCase() { return new HexFormat(this.delimiter, this.prefix, this.suffix, UPPERCASE_DIGITS); }
```

- **Four fields, all final:** delimiter, prefix, suffix, and which digit table. Immutable, so one instance can be shared by every thread with no locks.
- **`of()` is a singleton;** `withLowerCase()` always makes a **new** object, even when nothing changes (`of() == of().withLowerCase()` is false), but `equals` compares the four fields, so they are equal.
- **The parse table has 256 entries:** only characters 0–255 can be looked up; anything above is refused before the lookup.

**Simple equivalent:** `static final char[] LOW = "0123456789abcdef".toCharArray();` and `int v = Character.digit(c, 16)` guarded by `c < 128`. Cost: O(1) per digit, 16 + 16 + 256 bytes of tables shared by everyone.

### 1.2 One byte to two digits
```java
public char toLowHexDigit(int value) { return (char)digits[value & 0xf]; }
public char toHighHexDigit(int value) { return (char)digits[(value >> 4) & 0xf]; }
```
- A Java `byte` is **signed**: `(byte) 0xff` is −1, and when it becomes an `int` it is `0xffffffff`. `value >> 4` keeps the sign bits, but `& 0xf` keeps only 4 bits, so −1 still gives `f`, `f`. Without the mask the index would be −1 and the lookup would throw (the lab's `HIGH_NIBBLE_NO_MASK`).
- `>>` or `>>>` here makes no difference because of the mask: the lab checks all 256 bytes (look-alike 2).

### 1.3 `formatHex`: the fast path and the general path
```java
public String formatHex(byte[] bytes, int fromIndex, int toIndex) {
    Objects.requireNonNull(bytes,"bytes");
    Objects.checkFromToIndex(fromIndex, toIndex, bytes.length);
    if (toIndex - fromIndex == 0) { return ""; }
    String s = formatOptDelimiter(bytes, fromIndex, toIndex);     // no prefix/suffix, delimiter of 0 or 1 Latin-1 char
    if (s == null) {
        long stride = prefix.length() + 2L + suffix.length() + delimiter.length();
        int capacity = checkMaxArraySize((toIndex - fromIndex) * stride - delimiter.length());
        StringBuilder sb = new StringBuilder(capacity);
        formatHex(sb, bytes, fromIndex, toIndex);
        s = sb.toString();
    }
    return s;
}
// the general path, inside formatHex(Appendable, ...):
String between = suffix + delimiter + prefix;
out.append(prefix);
toHexDigits(out, bytes[fromIndex]);
for (int i = 1; i < length; i++) { out.append(between); toHexDigits(out, bytes[fromIndex + i]); }
out.append(suffix);
```
- **Fast path** (`formatOptDelimiter`): with no prefix or suffix and a delimiter of at most one Latin-1 character, it fills a `byte[]` of exactly `2n` or `3n − 1` characters and hands it to the `String` **without copying** (`jla.newStringNoRepl`, an internal shortcut). That is why it beats a hand-written `char[]` loop (Section 4).
- **General path:** "between" is **suffix + delimiter + prefix**, so `#ff;#00;` comes out right: the suffix closes one value, the delimiter separates, the prefix opens the next. The `StringBuilder` is sized exactly, so it never grows.
- **Empty input** returns `""` before anything else: no prefix, no suffix.

**Simple equivalent:** a `StringJoiner(delimiter)` adding `prefix + two digits + suffix` per byte (the lab's truth). Cost: O(n) time, O(n × stride) space.

### 1.4 `parseHex`: a fixed stride, no searching
```java
public byte[] parseHex(CharSequence string, int fromIndex, int toIndex) {
    ...
    if (string.isEmpty()) return EMPTY_BYTES;
    if (delimiter.isEmpty() && prefix.isEmpty() && suffix.isEmpty()) return parseNoDelimiter(string);
    long valueChars = prefix.length() + 2L + suffix.length();
    long stride = valueChars + delimiter.length();
    if ((string.length() - valueChars) % stride != 0)
        throw new IllegalArgumentException("extra or missing delimiters " +
                "or values consisting of prefix, two hexadecimal digits, and suffix");
    checkLiteral(string, 0, prefix);
    checkLiteral(string, string.length() - suffix.length(), suffix);
    String between = suffix + delimiter + prefix;
    final int len = (int)((string.length() - valueChars) / stride + 1L);
    byte[] bytes = new byte[len];
    int i, offset;
    for (i = 0, offset = prefix.length(); i < len - 1; i++, offset += 2 + between.length()) {
        bytes[i] = (byte) fromHexDigits(string, offset);
        checkLiteral(string, offset + 2, between);
    }
    bytes[i] = (byte) fromHexDigits(string, offset);
    return bytes;
}
private static byte[] parseNoDelimiter(CharSequence string) {
    if ((string.length() & 1) != 0) throw new IllegalArgumentException("string length not even: " + string.length());
    byte[] bytes = new byte[string.length() / 2];
    for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) fromHexDigits(string, i * 2);
    return bytes;
}
```
- **The length decides the count:** n values take `n × valueChars + (n − 1) × delimiter` characters. If `(length − valueChars)` isn't a multiple of the stride, the layout is wrong before a single character is read: `ff:00:` fails that way.
- **Then characters at known places:** the prefix at 0, the suffix at the end, "between" after every value. A wrong delimiter (`ff-00`) fails in `checkLiteral` with the index.
- **The order of failures is the order of the loop:** for each value, first its two digits (`NumberFormatException`), then the literal after it (`IllegalArgumentException`). `NumberFormatException` **extends** `IllegalArgumentException`, so `catch (IllegalArgumentException e)` catches both.
- **Case doesn't matter when parsing:** the parse table knows both cases, whatever the format's case. `FFaa0A` parses with `HexFormat.of()`.
- **`checkLiteral`** has a shortcut for empty and one-character literals, then compares character by character (my bug `CHECKLITERAL_FIRST_CHAR` checks only the first one and accepts `0y12` for prefix `0x`).

**Simple equivalent:** walk the text with `startsWith(prefix, i)`, two digits, `startsWith(suffix, i)`, `startsWith(delimiter, i)` (the lab's truth). Cost: O(n) time, O(n / stride) bytes out, no regex, no `split`.

### 1.5 `toHexDigits` for numbers
```java
public String toHexDigits(int value) {                // 8 digits: the bytes from the top, each through the 2-digit helpers
    byte[] rep = new byte[8];
    rep[0] = (byte)toHighHexDigit((byte)(value >> 24));
    rep[1] = (byte)toLowHexDigit((byte)(value >> 24));
    ...
    rep[7] = (byte)toLowHexDigit((byte)value);
    return jla.newStringNoRepl(rep, StandardCharsets.ISO_8859_1);
}
public String toHexDigits(long value, int digits) {
    if (digits < 0 || digits > 16) throw new IllegalArgumentException("number of digits: " + digits);
    if (digits == 0) return "";
    byte[] rep = new byte[digits];
    for (int i = rep.length - 1; i >= 0; i--) { rep[i] = (byte)toLowHexDigit((byte)(value)); value = value >>> 4; }
    return jla.newStringNoRepl(rep, StandardCharsets.ISO_8859_1);
}
```
- **Always padded:** byte → 2 digits, `char`/`short` → 4, `int` → 8, `long` → 16. `toHexDigits(255L, 4)` is `00ff`; `toHexDigits(0x12345L, 2)` is `45` (it keeps the **lowest** digits, silently).
- **Unrolled:** the fixed sizes are written out by hand (8 or 16 lines), no loop.
- **`>>>` vs `>>` in the loop doesn't matter:** at most 16 digits = 64 bits are read, so the sign bits shifted in at the top are never reached (look-alike 1: 3,400,000 answers equal).

### 1.6 `fromHexDigit(s)` and `isHexDigit`
```java
public static boolean isHexDigit(int ch) { return ((ch >>> 8) == 0 && DIGITS[ch] >= 0); }
public static int fromHexDigit(int ch) {
    int value;
    if ((ch >>> 8) == 0 && (value = DIGITS[ch]) >= 0) { return value; }
    throw new NumberFormatException("not a hexadecimal digit: \"" + (char) ch + "\" = " + ch);
}
public static int fromHexDigits(CharSequence string, int fromIndex, int toIndex) {
    ...
    int length = checkDigitCount(fromIndex, toIndex, 8);     // more than 8 -> IllegalArgumentException
    int value = 0;
    for (int i = 0; i < length; i++) { value = (value << 4) + fromHexDigit(string.charAt(fromIndex + i)); }
    return value;
}
```
- **`(ch >>> 8) == 0`** means "0 ≤ ch ≤ 255": one test for both "not negative" and "fits the table". Without it, `٣` (1,635) would index past the table (`FROMHEX_NO_LATIN1_CHECK` throws `ArrayIndexOutOfBoundsException` instead of `NumberFormatException`).
- **Exactly 22 characters are hex digits** (the lab counts all 65,536 `char`s): `0-9`, `A-F`, `a-f`. `Character.digit(c, 16)` accepts many more (full-width `Ａ` is 10, Arabic-Indic digits…).
- **8 digits fill an `int` and wrap:** `ffffffff` is −1, `80000000` is `MIN_VALUE`, no overflow check; 9 digits are refused. `fromHexDigits("")` loops zero times and returns **0** (an empty string is not an error here, unlike `Integer.parseInt("")`).
- `fromHexDigitsToLong`: the same with 16 digits.

### 1.7 The older methods: `Integer.toHexString` and `parseUnsignedInt`
```java
public static String toHexString(int i) { return toUnsignedString0(i, 4); }
private static String toUnsignedString0(int val, int shift) {
    int mag = Integer.SIZE - Integer.numberOfLeadingZeros(val);
    int chars = Math.max(((mag + (shift - 1)) / shift), 1);
    ... byte[] buf = new byte[chars]; formatUnsignedInt(val, shift, buf, chars); ...
}
private static void formatUnsignedInt(int val, int shift, byte[] buf, int len) {
    int charPos = len; int radix = 1 << shift; int mask = radix - 1;
    do { buf[--charPos] = (byte)Integer.digits[val & mask]; val >>>= shift; } while (charPos > 0);
}
public static int parseUnsignedInt(String s, int radix) {
    ... if (firstChar == '-') throw ...;
    if (len <= 5 || (radix == 10 && len <= 9)) return parseInt(s, radix);
    long ell = Long.parseLong(s, radix);
    if ((ell & 0xffff_ffff_0000_0000L) == 0) return (int) ell;
    throw new NumberFormatException(String.format("String value %s exceeds range of unsigned int.", s));
}
```
- **`toHexString` counts the digits first:** the number of significant bits (`32 − numberOfLeadingZeros`, Backend Day 125) divided by 4, rounded up, **at least 1** so 0 prints `0` (`TOHEXSTRING_NO_MIN1` prints `""`). No padding: 10 → `a`, not `0a`.
- **Negative ints print as 8 digits** (unsigned view). So `Integer.toHexString(b)` for a `byte` −1 is `ffffffff`: the byte was widened to an `int` with its sign. Write `b & 0xff`.
- **`parseInt("ffffffff", 16)` throws** (it is 4,294,967,295, more than `MAX_VALUE`); `parseUnsignedInt` parses it as a `long` and keeps the low 32 bits: −1. Up to 5 hex digits it is just `parseInt` (5 digits can't overflow). A leading `+` is accepted; `-` is refused.

## 2. Key definitions
- **Hexadecimal (hex):** base 16, digits `0-9a-f`; one hex digit = 4 bits (a **nibble**), two = one byte.
- **Nibble:** 4 bits; a byte has a high nibble (`b >> 4 & 0xf`) and a low nibble (`b & 0xf`).
- **Signed byte:** Java's `byte` is −128..127; `0xff` stored in a byte is −1. Widening to `int` copies the sign (**sign extension**); `b & 0xff` gives 0–255.
- **Delimiter, prefix, suffix:** text between values (`:`), before each value (`0x`), after each value (`h`).
- **Stride:** the characters one value takes including its delimiter: prefix + 2 + suffix + delimiter.
- **Immutable / value-based:** the object never changes after construction; share it freely, compare with `equals`, not `==`.
- **Latin-1 (ISO-8859-1):** characters 0–255; Java stores strings of only these in one byte per character (**compact strings**).
- **`>>` vs `>>>`:** arithmetic shift (copies the sign) vs logical shift (fills with 0). With a mask afterwards, often no difference.

## 3. The program: the rebuild, next to the JDK and a slow truth
```java
import java.io.*;
import java.util.*;

// Backend Day 126: java.util.HexFormat rebuilt from the jdk21u source, next to the real JDK and a slow truth; plus Integer.toHexString and
// Integer.parseUnsignedInt(s, 16), the older hex methods. 11 planted bugs and 2 look-alikes. "java HexLab FILE" also writes a dump for xcheck.py.
public class HexLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- the rebuild ----------
    static final class MyHex {
        static final byte[] LOWER = "0123456789abcdef".getBytes(), UPPER = "0123456789ABCDEF".getBytes();
        static final byte[] DIGITS = new byte[256];              // char -> value, -1 if not a hex digit (only chars 0..255)
        static { buildTable(); }
        static void buildTable() {                               // static, so the bug loop rebuilds it when DIGITS_NO_LOWERCASE is switched
            Arrays.fill(DIGITS, (byte) -1);
            for (int i = 0; i < 16; i++) { DIGITS[UPPER[i]] = (byte) i; if (!bug("DIGITS_NO_LOWERCASE")) DIGITS[LOWER[i]] = (byte) i; }
        }
        final String delimiter, prefix, suffix; final byte[] digits;
        MyHex(String d, String p, String s, boolean upper) { delimiter = d; prefix = p; suffix = s; digits = upper ? UPPER : LOWER; }
        char low(int v) { return (char) digits[v & 0xf]; }
        char high(int v) { return (char) digits[bug("HIGH_NIBBLE_NO_MASK") ? v >> 4 : (v >> 4) & 0xf]; }
        String formatHex(byte[] b) {
            if (b.length == 0) return "";
            String between = bug("BETWEEN_WRONG_ORDER") ? delimiter + suffix + prefix : suffix + delimiter + prefix;
            StringBuilder sb = new StringBuilder(b.length * (prefix.length() + 2 + suffix.length() + delimiter.length()));
            sb.append(prefix).append(high(b[0])).append(low(b[0]));
            for (int i = 1; i < b.length; i++) sb.append(between).append(high(b[i])).append(low(b[i]));
            if (!bug("NO_FINAL_SUFFIX")) sb.append(suffix);
            return sb.toString();
        }
        static int fromHexDigit(int ch) {
            int v;
            if ((bug("FROMHEX_NO_LATIN1_CHECK") || (ch >>> 8) == 0) && (v = DIGITS[ch]) >= 0) return v;
            throw new NumberFormatException("not a hexadecimal digit: \"" + (char) ch + "\" = " + ch);
        }
        static int two(CharSequence s, int i) { return (fromHexDigit(s.charAt(i)) << 4) | fromHexDigit(s.charAt(i + 1)); }
        static void literal(CharSequence s, int at, String lit) {
            int n = bug("CHECKLITERAL_FIRST_CHAR") ? Math.min(1, lit.length()) : lit.length();
            for (int i = 0; i < n; i++) if (s.charAt(at + i) != lit.charAt(i)) throw new IllegalArgumentException("found other than \"" + lit + "\" at " + at);
        }
        byte[] parseHex(CharSequence s) {
            if (s.length() == 0) return new byte[0];
            if (delimiter.isEmpty() && prefix.isEmpty() && suffix.isEmpty()) {
                if ((s.length() & 1) != 0 && !bug("PARSE_NO_EVEN_CHECK")) throw new IllegalArgumentException("string length not even: " + s.length());
                byte[] r = new byte[s.length() / 2];
                for (int i = 0; i < r.length; i++) r[i] = (byte) two(s, 2 * i);
                return r;
            }
            long value = prefix.length() + 2L + suffix.length(), stride = value + (bug("STRIDE_IGNORES_DELIMITER") ? 0 : delimiter.length());
            if (s.length() < value || (s.length() - value) % stride != 0) throw new IllegalArgumentException("extra or missing delimiters");
            literal(s, 0, prefix); literal(s, s.length() - suffix.length(), suffix);
            String between = suffix + delimiter + prefix; int n = (int) ((s.length() - value) / stride + 1);
            byte[] r = new byte[n]; int off = prefix.length();
            for (int i = 0; i < n - 1; i++, off += 2 + between.length()) { r[i] = (byte) two(s, off); literal(s, off + 2, between); }
            r[n - 1] = (byte) two(s, off);
            return r;
        }
        String toHexDigits(long v, int n) {                       // the lowest n hex digits, right to left
            if (n < 0 || n > 16) throw new IllegalArgumentException("number of digits: " + n);
            char[] c = new char[n];
            for (int i = n - 1; i >= 0; i--) { c[i] = low((int) v); v = bug("LOOKALIKE_SIGNED_SHIFT") ? v >> 4 : v >>> 4; }
            return new String(c);
        }
        static int fromHexDigits(CharSequence s) {
            if (s.length() > 8 && !bug("FROMHEXDIGITS_NO_LIMIT")) throw new IllegalArgumentException("string length greater than 8: " + s.length());
            int v = 0; for (int i = 0; i < s.length(); i++) v = (v << 4) + fromHexDigit(s.charAt(i)); return v;
        }
    }
    static String myToHexString(int v) {                          // Integer.toHexString = toUnsignedString0(v, 4)
        int mag = 32 - Integer.numberOfLeadingZeros(v), chars = bug("TOHEXSTRING_NO_MIN1") ? (mag + 3) / 4 : Math.max((mag + 3) / 4, 1);
        char[] c = new char[chars];
        for (int p = chars - 1; p >= 0; p--) { c[p] = (char) MyHex.LOWER[v & 15]; v >>>= 4; }
        return new String(c);
    }
    static int myParseUnsignedHex(String s) {                    // Integer.parseUnsignedInt(s, 16)
        if (s.isEmpty() || s.charAt(0) == '-') throw new NumberFormatException(s);
        if (s.length() <= 5 || bug("PARSEUNSIGNED_SIGNED_RANGE")) return Integer.parseInt(s, 16);
        long v = Long.parseLong(s, 16);
        if ((v & 0xffff_ffff_0000_0000L) != 0) throw new NumberFormatException("exceeds range of unsigned int: " + s);
        return (int) v;
    }

    // ---------- the slow truths (no nibble tricks) ----------
    static String truthFormat(byte[] b, String d, String p, String s, boolean up) {
        StringJoiner j = new StringJoiner(d);
        for (byte x : b) { String h = String.format("%02x", x & 0xff); j.add(p + (up ? h.toUpperCase(Locale.ROOT) : h) + s); }
        return j.toString();
    }
    static boolean asciiHex(char c) { return c < 128 && Character.digit(c, 16) >= 0; }
    static String truthParse(String str, String d, String p, String s) {   // "[b1, b2]" or "error"
        if (str.isEmpty()) return "[]";
        List<Integer> out = new ArrayList<>(); int i = 0;
        while (true) {
            if (!str.startsWith(p, i)) return "error"; i += p.length();
            if (i + 2 > str.length() || !asciiHex(str.charAt(i)) || !asciiHex(str.charAt(i + 1))) return "error";
            out.add(Integer.parseInt(str.substring(i, i + 2), 16)); i += 2;
            if (!str.startsWith(s, i)) return "error"; i += s.length();
            if (i == str.length()) break;
            if (d.isEmpty() && p.isEmpty() && s.isEmpty()) continue;
            if (!str.startsWith(d, i)) return "error"; i += d.length();
            if (i == str.length()) return "error";
        }
        StringBuilder sb = new StringBuilder("[");
        for (int k = 0; k < out.size(); k++) sb.append(k == 0 ? "" : ", ").append((byte) (int) out.get(k));
        return sb.append(']').toString();
    }

    // ---------- inputs ----------
    static final String[] DELIMS = {"", "", ":", " ", ", ", "-", "\n", "::"}, PREFIXES = {"", "", "0x", "#", "\\x"}, SUFFIXES = {"", "", "h", ";"};
    static final byte[] SPECIAL = {0, -1, -128, 127, 15, 16, -16, 10};
    static byte[] randBytes(Random r) { byte[] b = new byte[r.nextInt(13)]; for (int i = 0; i < b.length; i++) b[i] = r.nextInt(4) == 0 ? SPECIAL[r.nextInt(8)] : (byte) r.nextInt(); return b; }
    static final String NOISE = "0aF9:G x-,\n#h;Zf\u0663\uFF21";
    static String corrupt(Random r, String s) {
        int k = r.nextInt(10);
        if (k < 4 || s.isEmpty()) return s;
        int i = r.nextInt(s.length()); char c = NOISE.charAt(r.nextInt(NOISE.length()));
        return switch (k) { case 4, 5 -> s.substring(0, i) + c + s.substring(i + 1); case 6 -> s.substring(0, i) + s.substring(i + 1);
                            case 7 -> s.substring(0, i) + c + s.substring(i); case 8 -> s.toUpperCase(Locale.ROOT); default -> s.substring(0, i); };
    }
    static String result(java.util.function.Supplier<Object> f) {
        try { Object o = f.get(); return o instanceof byte[] b ? Arrays.toString(b) : String.valueOf(o); }
        catch (RuntimeException e) { return "!" + e.getClass().getSimpleName(); }
    }
    static String randHexText(Random r) {
        int n = r.nextInt(12); StringBuilder sb = new StringBuilder(r.nextInt(8) == 0 ? "+" : r.nextInt(12) == 0 ? "-" : "");
        for (int i = 0; i < n; i++) sb.append(r.nextInt(30) == 0 ? 'g' : "0123456789abcdefABCDEF".charAt(r.nextInt(22)));
        return sb.toString();
    }
    static int randInt(Random r) { return switch (r.nextInt(4)) { case 0 -> r.nextInt(); case 1 -> r.nextInt() >>> r.nextInt(32); case 2 -> new int[]{0, -1, Integer.MIN_VALUE, Integer.MAX_VALUE, 15, 16}[r.nextInt(6)]; default -> r.nextInt(256); }; }

    static long[] checks(int n, long seed, PrintWriter dump) {     // [comparisons, failed]
        Random r = new Random(seed); long cmp = 0, bad = 0;
        for (int t = 0; t < n; t++) {
            String d = DELIMS[r.nextInt(DELIMS.length)], p = PREFIXES[r.nextInt(PREFIXES.length)], s = SUFFIXES[r.nextInt(SUFFIXES.length)]; boolean up = r.nextBoolean();
            HexFormat j0 = HexFormat.ofDelimiter(d).withPrefix(p).withSuffix(s), jdk = up ? j0.withUpperCase() : j0;
            MyHex my = new MyHex(d, p, s, up); byte[] b = randBytes(r);
            String fj = jdk.formatHex(b), fm = result(() -> my.formatHex(b)), ft = truthFormat(b, d, p, s, up);
            cmp += 2; if (!fj.equals(fm)) bad++; if (!fj.equals(ft)) bad++;
            String in = corrupt(r, fj);
            String pj = result(() -> jdk.parseHex(in)), pm = result(() -> my.parseHex(in)), pt = truthParse(in, d, p, s);
            cmp += 2; if (!pj.equals(pm)) bad++; if (!(pj.startsWith("!") ? pt.equals("error") : pj.equals(pt))) bad++;
            long v = r.nextLong() >> r.nextInt(64); int nd = r.nextInt(18);
            String hj = result(() -> jdk.toHexDigits(v, nd)), hm = result(() -> my.toHexDigits(v, nd)); cmp++; if (!hj.equals(hm)) bad++;
            int iv = randInt(r);
            cmp += 3; if (!jdk.toHexDigits(iv).equals(my.toHexDigits(iv & 0xffffffffL, 8))) bad++;
            if (!jdk.toHexDigits((byte) iv).equals(my.toHexDigits(iv & 0xff, 2))) bad++;
            if (!jdk.toHexDigits((char) iv).equals(my.toHexDigits(iv & 0xffff, 4))) bad++;
            String ts = Integer.toHexString(iv); cmp += 2; if (!ts.equals(result(() -> myToHexString(iv)))) bad++; if (!ts.equals(Long.toHexString(iv & 0xffffffffL))) bad++;
            String ht = randHexText(r); String hx = ht.startsWith("+") || ht.startsWith("-") ? ht.substring(1) : ht;
            String uj = result(() -> Integer.parseUnsignedInt(ht, 16)), um = result(() -> myParseUnsignedHex(ht)); cmp++; if (!uj.equals(um)) bad++;
            String xj = result(() -> HexFormat.fromHexDigits(hx)), xm = result(() -> MyHex.fromHexDigits(hx)); cmp++; if (!xj.equals(xm)) bad++;
            if (dump != null) {
                dump.println("F|" + enc(d) + "|" + enc(p) + "|" + enc(s) + "|" + (up ? 1 : 0) + "|" + enc(new String(b, java.nio.charset.StandardCharsets.ISO_8859_1)) + "|" + enc(fj));
                dump.println("P|" + enc(d) + "|" + enc(p) + "|" + enc(s) + "|" + enc(in) + "|" + pj);
                dump.println("H|" + v + "|" + nd + "|" + hj + "|" + iv + "|" + ts + "|" + (up ? 1 : 0));
                dump.println("U|" + enc(ht) + "|" + uj + "|" + enc(hx) + "|" + xj);
            }
        }
        return new long[]{cmp, bad};
    }
    static String enc(String s) { StringBuilder sb = new StringBuilder("="); for (char c : s.toCharArray()) sb.append(String.format("%04x", (int) c)); return sb.toString(); }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. What HexFormat does ==");
        byte[] b = {-1, 0, 10, 127, -128};
        HexFormat h = HexFormat.of();
        System.out.println("of().formatHex({-1, 0, 10, 127, -128}) = " + h.formatHex(b));
        System.out.println("withUpperCase()                         = " + h.withUpperCase().formatHex(b));
        System.out.println("ofDelimiter(\":\")                        = " + HexFormat.ofDelimiter(":").formatHex(b));
        System.out.println("ofDelimiter(\", \").withPrefix(\"0x\")      = " + HexFormat.ofDelimiter(", ").withPrefix("0x").formatHex(b));
        System.out.println("withPrefix(\"#\").withSuffix(\";\")         = " + h.withPrefix("#").withSuffix(";").formatHex(b));
        System.out.println("formatHex(new byte[0]) with prefix 0x   = \"" + h.withPrefix("0x").formatHex(new byte[0]) + "\"");
        System.out.println("parseHex(\"FFaa0A\") (mixed case)         = " + Arrays.toString(h.parseHex("FFaa0A")));
        System.out.println("parseHex(\"\")                            = " + Arrays.toString(h.parseHex("")));
        for (String bad : new String[]{"abc", "zz", "a\u0663"}) System.out.println("parseHex(\"" + ascii(bad) + "\")" + " ".repeat(Math.max(0, 28 - ascii(bad).length())) + "-> " + err(() -> h.parseHex(bad)));
        HexFormat colon = HexFormat.ofDelimiter(":");
        System.out.println("ofDelimiter(\":\").parseHex(\"ff:00\")      = " + Arrays.toString(colon.parseHex("ff:00")));
        for (String bad : new String[]{"ff:00:", "ff-00", "ff00"}) System.out.println("ofDelimiter(\":\").parseHex(\"" + bad + "\")" + " ".repeat(10 - bad.length()) + "-> " + err(() -> colon.parseHex(bad)));
        System.out.println("toHexDigits((byte) -1) = " + h.toHexDigits((byte) -1) + ", ((short) -1) = " + h.toHexDigits((short) -1) + ", ('A') = " + h.toHexDigits('A') + ", (-1) = " + h.toHexDigits(-1) + ", (-1L) = " + h.toHexDigits(-1L));
        System.out.println("toHexDigits(255L, 4) = " + h.toHexDigits(255L, 4) + ", (0x12345L, 2) = " + h.toHexDigits(0x12345L, 2) + ", (1, 0) = \"" + h.toHexDigits(1, 0) + "\", (1, 17) -> " + err(() -> h.toHexDigits(1, 17)));
        System.out.println("fromHexDigits(\"ffffffff\") = " + HexFormat.fromHexDigits("ffffffff") + ", (\"\") = " + HexFormat.fromHexDigits("") + ", (\"7fffffff\") = " + HexFormat.fromHexDigits("7fffffff")
                + ", (\"123456789\") -> " + err(() -> HexFormat.fromHexDigits("123456789")));
        System.out.println("fromHexDigitsToLong(\"ffffffffffffffff\") = " + HexFormat.fromHexDigitsToLong("ffffffffffffffff") + "; isHexDigit('g') = " + HexFormat.isHexDigit('g') + ", (U+FF21) = " + HexFormat.isHexDigit('\uFF21')
                + ", but Character.digit(U+FF21, 16) = " + Character.digit('\uFF21', 16));
        System.out.println("the older methods: Integer.toHexString(255) = " + Integer.toHexString(255) + ", (0) = " + Integer.toHexString(0) + ", (-1) = " + Integer.toHexString(-1)
                + "; parseInt(\"ffffffff\", 16) -> " + err(() -> Integer.parseInt("ffffffff", 16)) + ", parseUnsignedInt = " + Integer.parseUnsignedInt("ffffffff", 16)
                + ", parseUnsignedInt(\"+ff\", 16) = " + Integer.parseUnsignedInt("+ff", 16) + ", (\"100000000\", 16) -> " + err(() -> Integer.parseUnsignedInt("100000000", 16)));
        System.out.println("of() == of(): " + (HexFormat.of() == HexFormat.of()) + "; of().equals(of().withLowerCase()): " + HexFormat.of().equals(HexFormat.of().withLowerCase())
                + "; of() == of().withLowerCase(): " + (HexFormat.of() == HexFormat.of().withLowerCase()));
        System.out.println("toString: " + HexFormat.ofDelimiter("\n").withPrefix("0x"));
        System.out.println("NumberFormatException is an IllegalArgumentException: " + IllegalArgumentException.class.isAssignableFrom(NumberFormatException.class));

        System.out.println("\n== 2. Rebuild = JDK = slow truth ==");
        long[] c = checks(100_000, 126, null);
        System.out.printf("100,000 random cases (8 delimiters, 5 prefixes, 4 suffixes, both cases, 0-12 bytes, 60%% of parse inputs corrupted): %,d comparisons, %,d failed%n", c[0], c[1]);
        long eq = 0, tried = 0; Random r = new Random(7);
        MyHex m = new MyHex("", "", "", false);
        for (int t = 0; t < 200_000; t++) { long v = t < 6 ? new long[]{0, -1, Long.MIN_VALUE, Long.MAX_VALUE, 1, -16}[t] : r.nextLong() >> r.nextInt(64);
            for (int nd = 0; nd <= 16; nd++) { String a = m.toHexDigits(v, nd); BUG = "LOOKALIKE_SIGNED_SHIFT"; String bb = m.toHexDigits(v, nd); BUG = ""; tried++; if (a.equals(bb)) eq++; } }
        System.out.printf("look-alike 1: toHexDigits with v >> 4 instead of v >>> 4: %,d of %,d answers equal (at most 16 digits never reach the sign-extended bits)%n", eq, tried);
        eq = 0; for (int x = -128; x < 128; x++) if (((x >> 4) & 0xf) == ((x >>> 4) & 0xf)) eq++;
        System.out.println("look-alike 2: high digit (v >> 4) & 0xf vs (v >>> 4) & 0xf: equal for " + eq + " of 256 bytes (the mask removes the sign bits)");
        int count = 0; for (int ch = 0; ch < 65536; ch++) if (HexFormat.isHexDigit(ch) != (ch < 256 && MyHex.DIGITS[ch] >= 0)) count++;
        System.out.println("isHexDigit for all 65,536 chars vs the rebuilt table: " + count + " differ; hex digits found: " + countHex());

        System.out.println("\n== 3. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"HIGH_NIBBLE_NO_MASK", "DIGITS_NO_LOWERCASE", "FROMHEX_NO_LATIN1_CHECK", "PARSE_NO_EVEN_CHECK", "STRIDE_IGNORES_DELIMITER", "BETWEEN_WRONG_ORDER",
                         "NO_FINAL_SUFFIX", "FROMHEXDIGITS_NO_LIMIT", "TOHEXSTRING_NO_MIN1", "PARSEUNSIGNED_SIGNED_RANGE", "CHECKLITERAL_FIRST_CHAR"};
        int caught = 0;
        for (String bg : bugs) { BUG = bg; MyHex.buildTable(); long[] x = checks(20_000, 126, null); BUG = ""; MyHex.buildTable(); if (x[1] > 0) caught++; System.out.printf("  %-27s failed comparisons: %,d%s%n", bg, x[1], x[1] > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length);
        if (args.length > 0) try (PrintWriter w = new PrintWriter(args[0], "UTF-8")) { checks(6_000, 4242, w); }
    }
    static int countHex() { int n = 0; for (int ch = 0; ch < 65536; ch++) if (HexFormat.isHexDigit(ch)) n++; return n; }
    static String err(java.util.function.Supplier<Object> f) { try { return "returned " + f.get(); } catch (RuntimeException e) { return e.getClass().getSimpleName() + ": " + ascii(e.getMessage()); } }
    static String ascii(String s) { StringBuilder sb = new StringBuilder(); for (char c : s.toCharArray()) sb.append(c < 128 ? String.valueOf(c) : String.format("\\u%04X", (int) c)); return sb.toString(); }
}
```

Real output (JDK 21):

```text
== 1. What HexFormat does ==
of().formatHex({-1, 0, 10, 127, -128}) = ff000a7f80
withUpperCase()                         = FF000A7F80
ofDelimiter(":")                        = ff:00:0a:7f:80
ofDelimiter(", ").withPrefix("0x")      = 0xff, 0x00, 0x0a, 0x7f, 0x80
withPrefix("#").withSuffix(";")         = #ff;#00;#0a;#7f;#80;
formatHex(new byte[0]) with prefix 0x   = ""
parseHex("FFaa0A") (mixed case)         = [-1, -86, 10]
parseHex("")                            = []
parseHex("abc")                         -> IllegalArgumentException: string length not even: 3
parseHex("zz")                          -> NumberFormatException: not a hexadecimal digit: "z" = 122
parseHex("a\u0663")                     -> NumberFormatException: not a hexadecimal digit: "\u0663" = 1635
ofDelimiter(":").parseHex("ff:00")      = [-1, 0]
ofDelimiter(":").parseHex("ff:00:")    -> IllegalArgumentException: extra or missing delimiters or values consisting of prefix, two hexadecimal digits, and suffix
ofDelimiter(":").parseHex("ff-00")     -> IllegalArgumentException: found: "-", expected: ":", index: 2 ch: 45
ofDelimiter(":").parseHex("ff00")      -> IllegalArgumentException: extra or missing delimiters or values consisting of prefix, two hexadecimal digits, and suffix
toHexDigits((byte) -1) = ff, ((short) -1) = ffff, ('A') = 0041, (-1) = ffffffff, (-1L) = ffffffffffffffff
toHexDigits(255L, 4) = 00ff, (0x12345L, 2) = 45, (1, 0) = "", (1, 17) -> IllegalArgumentException: number of digits: 17
fromHexDigits("ffffffff") = -1, ("") = 0, ("7fffffff") = 2147483647, ("123456789") -> IllegalArgumentException: string length greater than 8: 9
fromHexDigitsToLong("ffffffffffffffff") = -1; isHexDigit('g') = false, (U+FF21) = false, but Character.digit(U+FF21, 16) = 10
the older methods: Integer.toHexString(255) = ff, (0) = 0, (-1) = ffffffff; parseInt("ffffffff", 16) -> NumberFormatException: For input string: "ffffffff" under radix 16, parseUnsignedInt = -1, parseUnsignedInt("+ff", 16) = 255, ("100000000", 16) -> NumberFormatException: String value 100000000 exceeds range of unsigned int.
of() == of(): true; of().equals(of().withLowerCase()): true; of() == of().withLowerCase(): false
toString: uppercase: false, delimiter: "\n", prefix: "0x", suffix: ""
NumberFormatException is an IllegalArgumentException: true

== 2. Rebuild = JDK = slow truth ==
100,000 random cases (8 delimiters, 5 prefixes, 4 suffixes, both cases, 0-12 bytes, 60% of parse inputs corrupted): 1,200,000 comparisons, 0 failed
look-alike 1: toHexDigits with v >> 4 instead of v >>> 4: 3,400,000 of 3,400,000 answers equal (at most 16 digits never reach the sign-extended bits)
look-alike 2: high digit (v >> 4) & 0xf vs (v >>> 4) & 0xf: equal for 256 of 256 bytes (the mask removes the sign bits)
isHexDigit for all 65,536 chars vs the rebuilt table: 0 differ; hex digits found: 22

== 3. Planted bugs (each must make a check fail) ==
  HIGH_NIBBLE_NO_MASK         failed comparisons: 16,684
  DIGITS_NO_LOWERCASE         failed comparisons: 12,434
  FROMHEX_NO_LATIN1_CHECK     failed comparisons: 227
  PARSE_NO_EVEN_CHECK         failed comparisons: 219
  STRIDE_IGNORES_DELIMITER    failed comparisons: 7,169
  BETWEEN_WRONG_ORDER         failed comparisons: 6,256
  NO_FINAL_SUFFIX             failed comparisons: 9,164
  FROMHEXDIGITS_NO_LIMIT      failed comparisons: 5,048
  TOHEXSTRING_NO_MIN1         failed comparisons: 1,070
  PARSEUNSIGNED_SIGNED_RANGE  failed comparisons: 784
  CHECKLITERAL_FIRST_CHAR     failed comparisons: 1,382
caught 11 of 11
```

**What the output shows:**
- **Section 1:** every corner from the goal list, printed by the real JDK: formats, empty input, both cases accepted, the two exception kinds, padding, wrapping at 8 digits, the 22 hex characters, and the older methods.
- **Section 2:** the rebuild matched the JDK on 1,200,000 comparisons, including the exception class; the slow truths agreed. The two **look-alikes** are changes that look wrong but can't change an answer.
- **Section 3:** each planted bug made checks fail. The weak spots are the two that need rare inputs (non-Latin-1 characters, odd lengths).

**The independent Python check** (run on the dump of 6,000 more cases):

```python
# Independent check for Backend Day 126: every dumped HexFormat / toHexString / parseUnsignedInt answer recomputed with Python's bytes.hex, regular expressions and int(s, 16)
import re, sys
def dec(f): return ''.join(chr(int(f[i:i + 4], 16)) for i in range(1, len(f), 4))
def fmt(b, d, p, s, up):
    hx = [format(x, '02x') for x in b]
    if up: hx = [h.upper() for h in hx]
    return d.join(p + h + s for h in hx)
def parse(t, d, p, s):                       # one regular expression of fixed-length pieces, ASCII hex only
    if t == '': return '[]'
    H = '([0-9a-fA-F]{2})'; one = re.escape(p) + H + re.escape(s)
    if not re.fullmatch(one + '(?:' + re.escape(d) + one + ')*', t): return None
    vals = [int(x, 16) for x in re.findall(re.escape(p) + H + re.escape(s), t)] if (p or s or d) else [int(t[i:i + 2], 16) for i in range(0, len(t), 2)]
    if d and not (p or s):                   # findall on bare pairs could straddle a delimiter; split instead
        vals = [int(x, 16) for x in t.split(d)]
    return '[' + ', '.join(str(v - 256 if v > 127 else v) for v in vals) + ']'
def hexdigits(v, n): return 'ERR' if not 0 <= n <= 16 else format(v & (16 ** n - 1), '0%dx' % n) if n else ''
def unsigned(t):
    if not re.fullmatch(r'\+?[0-9a-fA-F]+', t): return None
    v = int(t, 16); return None if v > 0xffffffff else str(v - 2 ** 32 if v >= 2 ** 31 else v)
def fromhex(t):
    if len(t) > 8 or not re.fullmatch(r'[0-9a-fA-F]*', t): return None
    v = int(t, 16) if t else 0; return str(v - 2 ** 32 if v >= 2 ** 31 else v)
n = bad = 0; kinds = {}
for line in open(sys.argv[1], encoding='utf-8'):
    f = line.rstrip('\n').split('|'); k = f[0]
    if k == 'F': got, exp = dec(f[6]), fmt(dec(f[5]).encode('latin-1'), dec(f[1]), dec(f[2]), dec(f[3]), f[4] == '1')
    elif k == 'P': exp = parse(dec(f[4]), dec(f[1]), dec(f[2]), dec(f[3])); got = None if f[5].startswith('!') else f[5]
    elif k == 'H':
        v, nd, iv = int(f[1]), int(f[2]), int(f[4]); got = (f[3] if not f[3].startswith('!') else 'ERR', f[5]); h = hexdigits(v, nd); exp = (h.upper() if f[6] == '1' and h != 'ERR' else h, format(iv & 0xffffffff, 'x'))
    else:
        got = (None if f[2].startswith('!') else f[2], None if f[4].startswith('!') else f[4]); exp = (unsigned(dec(f[1])), fromhex(dec(f[3])))
    n += 1; kinds[k] = kinds.get(k, 0) + 1
    if got != exp:
        bad += 1
        if bad < 4: print('DIFFER', line.strip()[:200], got, exp)
print(f'{n:,} dumped lines re-checked ({kinds}): {bad} differ')
wrong = sum(1 for line in open(sys.argv[1], encoding='utf-8') if line.startswith('F|') and (lambda f: dec(f[6]) != fmt(dec(f[5]).encode('latin-1'), dec(f[1]), dec(f[2]), '', f[4] == '1'))(line.rstrip('\n').split('|')))
print(f'to show the test can fail: a Python formatter that forgets the suffix differs on {wrong:,} of 6,000 F lines')
```

Real output:

```text
24,000 dumped lines re-checked ({'F': 6000, 'P': 6000, 'H': 6000, 'U': 6000}): 0 differ
to show the test can fail: a Python formatter that forgets the suffix differs on 2,784 of 6,000 F lines
```

## 4. Timed: what each way costs
```java
import java.math.BigInteger;
import java.util.*;

// Backend Day 126, timed: five ways to turn 1 KB into hex, and three ways back. Each way has its own loop (so the JIT can inline it),
// 7 runs after a warm-up; prints min-max ns per byte. Timings vary between runs and machines; only the order matters.
public class HexTimed {
    static final char[] LOW = "0123456789abcdef".toCharArray();
    static String table(byte[] b) { char[] c = new char[b.length * 2]; for (int i = 0; i < b.length; i++) { c[2 * i] = LOW[(b[i] >> 4) & 15]; c[2 * i + 1] = LOW[b[i] & 15]; } return new String(c); }
    static String format(byte[] b) { StringBuilder sb = new StringBuilder(); for (byte x : b) sb.append(String.format("%02x", x)); return sb.toString(); }
    static String toHex(byte[] b) { StringBuilder sb = new StringBuilder(); for (byte x : b) { String h = Integer.toHexString(x & 0xff); if (h.length() == 1) sb.append('0'); sb.append(h); } return sb.toString(); }
    static String big(byte[] b) { return new BigInteger(1, b).toString(16); }      // drops leading zero digits!
    static byte[] parseInts(String s) { byte[] r = new byte[s.length() / 2]; for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return r; }
    static byte[] parseDigit(String s) { byte[] r = new byte[s.length() / 2]; for (int i = 0; i < r.length; i++) r[i] = (byte) (Character.digit(s.charAt(2 * i), 16) << 4 | Character.digit(s.charAt(2 * i + 1), 16)); return r; }
    static long sink;
    interface Job { long run(); }
    static void time(String name, Job j, int reps, int bytes) {
        for (int w = 0; w < reps; w++) j.run();                       // warm-up: as many calls as one timed run
        double lo = 1e9, hi = 0;
        for (int run = 0; run < 7; run++) { long t = System.nanoTime(); for (int i = 0; i < reps; i++) sink += j.run(); double ns = (System.nanoTime() - t) / (double) reps / bytes; lo = Math.min(lo, ns); hi = Math.max(hi, ns); }
        System.out.printf("  %-44s %6.2f - %6.2f ns per byte%n", name, lo, hi);
    }
    public static void main(String[] a) {
        byte[] b = new byte[1024]; new Random(1).nextBytes(b); b[0] = 0; HexFormat h = HexFormat.of(); String s = h.formatHex(b);
        System.out.println("bytes -> hex (1,024 bytes, first byte 0):");
        time("HexFormat.of().formatHex", () -> h.formatHex(b).length(), 2000, 1024);
        time("hand-written char table", () -> table(b).length(), 2000, 1024);
        time("Integer.toHexString + padding", () -> toHex(b).length(), 500, 1024);
        time("BigInteger(1, b).toString(16)", () -> big(b).length(), 500, 1024);
        time("String.format(\"%02x\") per byte", () -> format(b).length(), 20, 1024);
        System.out.println("hex -> bytes:");
        time("HexFormat.of().parseHex", () -> h.parseHex(s).length, 2000, 1024);
        time("Character.digit per char", () -> parseDigit(s).length, 2000, 1024);
        time("Integer.parseInt(substring, 16) per byte", () -> parseInts(s).length, 500, 1024);
        System.out.println("same answers: table " + table(b).equals(s) + ", toHexString " + toHex(b).equals(s) + ", format " + format(b).equals(s)
                + ", BigInteger " + big(b).equals(s) + " (its length " + big(b).length() + " instead of " + s.length() + ")" + ", parse " + Arrays.equals(parseInts(s), b) + "/" + Arrays.equals(parseDigit(s), b));
    }
}
```

Real output (JDK 21):

```text
bytes -> hex (1,024 bytes, first byte 0):
  HexFormat.of().formatHex                       1.18 -   2.51 ns per byte
  hand-written char table                        3.56 -   6.69 ns per byte
  Integer.toHexString + padding                 11.50 -  29.37 ns per byte
  BigInteger(1, b).toString(16)                 77.29 -  96.23 ns per byte
  String.format("%02x") per byte               981.43 - 1686.54 ns per byte
hex -> bytes:
  HexFormat.of().parseHex                        1.88 -  12.82 ns per byte
  Character.digit per char                       1.80 -   2.26 ns per byte
  Integer.parseInt(substring, 16) per byte      10.51 -  18.33 ns per byte
same answers: table true, toHexString true, format true, BigInteger false (its length 2046 instead of 2048), parse true/true
```

Over 7 runs (best run of 7 per method, ns per byte; the box is shared, so only the order matters):

| bytes → hex | ns/byte | | hex → bytes | ns/byte |
|---|---|---|---|---|
| `HexFormat.formatHex` | 1.2–1.6 | | `HexFormat.parseHex` | 1.9–11.6 |
| hand-written `char[]` table | 3.6–4.1 | | `Character.digit` per char | 1.8–3.0 |
| `Integer.toHexString` + padding | 10.9–12.3 | | `Integer.parseInt(substring, 16)` | 10.3–12.4 |
| `BigInteger.toString(16)` | 65–91 (and **wrong**: drops leading zeros) | | | |
| `String.format("%02x")` per byte | 470–1,180 | | | |

- **`HexFormat` wins formatting** because it writes Latin-1 bytes straight into the new `String` (no `char[]` to compress and copy); my `char[]` table is about 3× slower for that copy alone (my reading of the source; I did not profile it).
- **`String.format` is 400–900× slower:** it parses the format string `"%02x"` on every call and builds a `Formatter` (Backend Day 113). Never use it in a loop over bytes.
- **`BigInteger`** is slow and gives 2,046 characters for 1,024 bytes when the first byte is 0: leading zeros vanish.
- **Parsing:** `HexFormat.parseHex` and a hand-written `Character.digit` loop are close (the hand loop does no layout checks and accepts non-ASCII digits); `parseInt(substring)` creates a `String` per byte.

## 5. Patterns in production practice
- **Printing digests and keys:** `HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data))` (Backend Day 106) gives the 64 lower-case characters tools like `sha256sum` print.
- **MAC addresses and colon-separated bytes:** `HexFormat.ofDelimiter(":").withUpperCase().formatHex(mac)` → `00:1A:2B:3C:4D:5E`; parse with the same format.
- **Debug dumps of binary protocols:** `HexFormat.ofDelimiter(" ").formatHex(buf, 0, n)`; for a 16-bytes-per-line dump, format slices with `formatHex(bytes, from, to)`.
- **Fixed-width ids in logs:** `HexFormat.of().toHexDigits(id)` for a `long` gives 16 digits that sort as text in the same order as unsigned numbers.
- **Reading config:** `HexFormat.fromHexDigits("ff8800")` for colours, `parseHex` for keys; catch `IllegalArgumentException` (it covers `NumberFormatException` too) and report the bad value.
- **Before Java 17:** a hand-written 16-character table loop; avoid `String.format` and `BigInteger`.

## 6. Java built-ins used today, explained
- **`Objects.checkFromToIndex(from, to, length)`:** throws `IndexOutOfBoundsException` unless 0 ≤ from ≤ to ≤ length; used by every range method.
- **`StringBuilder(capacity)`:** sized exactly, never grows (Backend Day 93).
- **`StringJoiner(delimiter)`:** joins with a delimiter only **between** elements; the lab's truth.
- **`String.format("%02x", x & 0xff)`:** two lower-case digits with zero padding; `& 0xff` turns the signed byte into 0–255 first (checked on the box: `String.format("%02x", (byte) -1)` is `ff`, because `Formatter` treats a `Byte` argument as 8 bits, but the same value as an `int` is `ffffffff`; the lab masks anyway).
- **`Long.toHexString(i & 0xffffffffL)`:** the unsigned 32-bit value as a `long`, used to cross-check `Integer.toHexString`.
- **`Character.digit(c, 16)`:** Unicode-aware; accepts non-ASCII digits (Section 1.6).
- **`Supplier<Object>` + `instanceof byte[] b` pattern:** the lab's `result` helper runs a call and turns its answer or exception into one comparable string.

## 7. Common mistakes
1. **`Integer.toHexString(b)` on a `byte`:** −1 prints `ffffffff`. Use `b & 0xff`, or better `HexFormat.of().toHexDigits(b)`.
2. **Forgetting padding:** `Integer.toHexString(10)` is `a`, so a byte loop gives `a` instead of `0a` and the text can't be parsed back.
3. **`new BigInteger(1, bytes).toString(16)`** for digests: leading zeros disappear (an MD5 starting with `0` comes out 31 characters).
4. **`String.format("%02x")` in a loop:** correct but hundreds of times slower.
5. **`Integer.parseInt("ffffffff", 16)`** for a 32-bit value: throws. Use `parseUnsignedInt` or `HexFormat.fromHexDigits`.
6. **Expecting `fromHexDigits` to check overflow:** 8 digits always fit by wrapping (`ffffffff` = −1); only the count is checked.
7. **Parsing with the wrong format:** `HexFormat.of().parseHex("ff:00")` throws (it expects no delimiter); use the same format you formatted with.
8. **Catching only `NumberFormatException`:** layout errors are plain `IllegalArgumentException`.
9. **Comparing formats with `==`:** `with…` returns a new object; use `equals`.
10. **Validating hex with `Character.isDigit` / `Character.digit`:** they accept non-ASCII digits; `HexFormat.isHexDigit` accepts exactly 22 characters.

## 8. Every-corner checklist
- Empty array → `""` (no prefix/suffix); `""` → empty array.
- Negative bytes: −1 → `ff`, −128 → `80`.
- Odd length with no delimiter → `IllegalArgumentException`.
- A trailing delimiter (`ff:00:`) or a missing one (`ff00` with `:`) → `IllegalArgumentException`.
- A bad digit → `NumberFormatException` (a subclass).
- Mixed case parses whatever the format's case.
- `toHexDigits(v, 0)` → `""`; 17 → exception; fewer digits than needed keep the lowest.
- `fromHexDigits`: `""` → 0, `ffffffff` → −1, 9 digits → exception.
- Characters ≥ 256 → refused before the table lookup.
- `Integer.toHexString(0)` → `0`; negatives → 8 digits; `parseUnsignedInt` accepts `+`, refuses `-` and more than 32 bits.

## 9. Interview questions with answers
1. **How do you print a byte array as hex in modern Java?** `HexFormat.of().formatHex(bytes)`; with a delimiter `HexFormat.ofDelimiter(":")`. It is fast (a table lookup per nibble) and thread-safe (immutable).
2. **How does it turn one byte into two characters?** High digit `digits[(b >> 4) & 0xf]`, low digit `digits[b & 0xf]`; the mask handles negative bytes.
3. **How does `parseHex` handle delimiters without searching?** The layout has a fixed stride, so the length fixes the number of values and every delimiter's position; it checks characters at those positions.
4. **Why does `Integer.toHexString((byte) -1)` print `ffffffff`?** The byte is widened to an `int` with sign extension (`0xffffffff`); mask with `& 0xff`.
5. **`>>` or `>>>` in `(b >> 4) & 0xf`?** Either: the mask keeps only 4 bits, so the shifted-in sign bits are dropped.
6. **Why is `String.format("%02x")` slow?** It parses the pattern and creates formatting objects on every call; hundreds of times slower than a table.
7. **What does `fromHexDigits("ffffffff")` return?** −1: eight digits fill the `int` and wrap; nine throw.
8. **Which exception does `parseHex("zz")` throw?** `NumberFormatException`; a layout error throws `IllegalArgumentException`, its parent.
9. **Is `HexFormat` thread-safe?** Yes: immutable, every `with…` returns a new instance; `of()` is a shared singleton.
10. **Why not `BigInteger.toString(16)` for a hash?** It drops leading zeros and is much slower.

## 10. Scenario-based questions
1. **"Our SHA-256 strings are sometimes 63 characters long."** Someone used `BigInteger.toString(16)`; leading zero nibbles vanish. Use `HexFormat.of().formatHex(digest)` or pad to 64.
2. **"A config loader accepts `٣٤` as a colour component."** It validates with `Character.digit`/`isDigit`; use `HexFormat.isHexDigit` or `fromHexDigits`, which accept only ASCII.
3. **"Profiling shows 30% of CPU in `Formatter.format` in our packet logger."** Replace `String.format("%02x")` with `HexFormat`; and log hex only at debug level.
4. **"Device ids `ffffffff` crash the importer."** `Integer.parseInt(s, 16)` overflows; use `Integer.parseUnsignedInt(s, 16)` or `HexFormat.fromHexDigits(s)`, and store as `long` if you need the unsigned value.
5. **"MACs come as `00-1A-2B…` from one vendor and `00:1a:2b…` from another."** Normalise the delimiter first (replace `-` with `:`), then parse with `ofDelimiter(":")`; case is accepted either way.

## 11. Practice tasks and quick revision
**Practice:** [day-126-practice-problems.md](day-126-practice-problems.md): 12 problems.

**Tasks:**
1. Write a 16-bytes-per-line hex dump (offset, hex with spaces, printable ASCII) using `formatHex(bytes, from, to)` and test it on a file of 1,000 random bytes.
2. Rebuild `parseHex` for a format with prefix `0x` and delimiter `, ` and compare it with the JDK on 10,000 random and corrupted inputs, including the exception class.
3. Time `HexFormat` against your own table loop for 16-byte and 1 MB arrays; explain the difference.

**Quick revision:**
- Format: `digits[(b >> 4) & 0xf]`, `digits[b & 0xf]`; two 16-entry tables (lower/upper).
- Parse: one 256-entry table, both cases; `(ch >>> 8) == 0` first; fixed stride, `checkLiteral` at known places.
- Between = suffix + delimiter + prefix; empty in → empty out.
- `toHexDigits`: padded to 2/4/8/16; `(v, n)` keeps the lowest n digits, n ≤ 16.
- `fromHexDigits`: up to 8 digits, wraps (`ffffffff` = −1), `""` = 0.
- Bad digit → `NumberFormatException`; bad layout → `IllegalArgumentException` (its parent).
- `Integer.toHexString`: no padding, negatives 8 digits; `parseUnsignedInt` for values above `MAX_VALUE`.
- Immutable: `of()` is shared; `with…` returns new objects; compare with `equals`.
