# Backend Day 39: Text encodings, Unicode and UTF-8 in Java (bytes vs chars vs code points vs what a reader calls a letter, UTF-16 inside `String` and surrogate pairs, how many bytes `₹`, `😀` and a family emoji take, mojibake and how to repair it once, broken bytes becoming U+FFFD or an exception, the BOM that breaks a CSV header, cutting text to a byte limit safely, Java's "modified UTF-8", NFC vs NFD and look-alike strings, `ß` and the Turkish dotless i, `trim` vs `strip` vs a no-break space, sorting with a Collator, percent-encoding, Base64 flavours and their sizes)

**Goal:**
- Know exactly what a Java `String` holds and how it becomes bytes, so names, prices in `₹`, emoji and Indian scripts survive databases, files, HTTP and logs.
- Recognise the classic bugs on sight: `Ã©` instead of `é`, `�`, a header column that won't match `"id"`, two equal-looking usernames, a truncated message ending in garbage, a `+` that became a space.
- Ready for: "What is the difference between a char and a code point?", "Why does `"😀".length()` return 2?", "A customer's name shows as `ZoÃ«`: what happened and how do you fix it?", "How many bytes is this string?", "How would you enforce a 255-byte limit?", "Why did `equals` say false for two identical-looking strings?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries; each printed the same output on 3 repeated runs (same md5). Nothing in them measures time.
- What a terminal or editor **shows** for some characters (combining accents, emoji, zero-width spaces, Devanagari) depends on its fonts; the code point lists and byte dumps in the output are the reliable part.
- Grapheme counts come from the JDK 21 Unicode tables; facts about Unicode versions, databases, Spring and HTTP rules are **as I know them** and marked so; none of that was run here.
- Builds on backend [Day 13](day-13-validation-and-errors.md) (validation), [Day 16](day-16-security.md) (security), [Day 35](day-35-serialization-formats-compression.md) (serialization), [Day 36](day-36-full-text-search.md) (tokenising and folding text), [Day 37](day-37-dates-times-time-zones.md) (another "looks simple, isn't" topic) and [Day 38](day-38-regular-expressions.md) (Unicode in regex).

---

## 1. Simple explanation
> **In one line:** computers store numbers, not letters; Unicode gives every character a number (a code point), and an encoding like UTF-8 says which bytes write that number down; most text bugs come from writing with one encoding and reading with another.
>
> **Picture:** a secret code book. Unicode is the list "A = 65, é = 233, ₹ = 8377, 😀 = 128512"; UTF-8 is the way you write those numbers on paper. If the reader uses a different way to read the paper, the message comes out as nonsense.

- **Characters → numbers (Unicode), numbers → bytes (an encoding).** UTF-8 uses 1 byte for ASCII, 2 for most European letters, 3 for `₹`, `€` and Indian scripts, 4 for emoji.
- **Java's `String` is UTF-16 inside:** a `char` is a 16-bit unit, so characters above U+FFFF (emoji) take **two** chars, a "surrogate pair". `length()` counts chars, not characters.
- **What a reader calls one letter** (a "grapheme") can be several code points: `e` + an accent, a flag (two code points), a family emoji (five), a Devanagari syllable.
- **Bytes only become text when you name an encoding.** Always pass `StandardCharsets.UTF_8` explicitly.

## 2. Key definitions
> **In one line:** the vocabulary of text.
>
> **Picture:** the legend printed under a map.

| Term | Meaning |
|---|---|
| Code point | the number Unicode gives a character, written U+20B9 (₹); range U+0000 to U+10FFFF |
| BMP | the first 65,536 code points (U+0000–U+FFFF): most living scripts |
| Supplementary character | above U+FFFF: emoji, rarer CJK, historic scripts |
| Encoding (charset) | rules turning code points into bytes: UTF-8, UTF-16, ISO-8859-1 (Latin-1), windows-1252 |
| UTF-8 | 1–4 bytes per code point; ASCII stays 1 byte; the standard for files, HTTP, JSON and databases |
| UTF-16 | 2 or 4 bytes per code point; Java's `String`, JavaScript and Windows APIs use it inside |
| Code unit | one `char` (16 bits) in UTF-16, one byte in UTF-8 |
| Surrogate pair | two chars (high U+D800–DBFF, then low U+DC00–DFFF) encoding one supplementary code point |
| Grapheme cluster | what a reader sees as one character; may be many code points |
| Combining mark | a code point that modifies the previous one, such as U+0301 (acute accent) |
| Normalization | NFC (composed: `é` as one code point), NFD (decomposed: `e` + accent), NFKC/NFKD (also fold look-alikes such as `ﬁ` → `fi`) |
| Mojibake | garbled text from decoding bytes with the wrong charset: `cafÃ©` |
| U+FFFD | the replacement character `�`, used where bytes couldn't be decoded |
| BOM | byte order mark U+FEFF at the start of a file; in UTF-8 the bytes EF BB BF |
| Percent-encoding | `%E2%82%B9`: bytes written as `%` + hex in URLs |
| Base64 | binary to 64 safe ASCII characters, 4 characters per 3 bytes |
| Collation | language-aware sorting and comparing (a `Collator`) |

## 3. Chars, code points, bytes and graphemes
> **In one line:** the same text has four different lengths, and you must pick the one that fits the job.
>
> **Picture:** a train: the number of passengers (graphemes), seats taken (code points), seat halves (chars), and the weight in kilos (bytes) are four different numbers for one train.

```java
import java.nio.charset.*; import java.text.BreakIterator; import java.util.*; import java.util.regex.*;

// What a Java String really holds: UTF-16 code units. How many bytes, chars, code points and "letters" a text has.
public class CharsAndBytes {
    static String hex(byte[] b) { StringJoiner j = new StringJoiner(" "); for (byte x : b) j.add(String.format("%02X", x)); return j.toString(); }
    static int graphemes(String s) { BreakIterator it = BreakIterator.getCharacterInstance(); it.setText(s); int n = 0; while (it.next() != BreakIterator.DONE) n++; return n; }
    static int graphemesRegex(String s) { Matcher m = Pattern.compile("\\X").matcher(s); int n = 0; while (m.find()) n++; return n; }
    public static void main(String[] a) {
        System.out.println("default charset: " + Charset.defaultCharset() + " (UTF-8 by default since JDK 18)");
        String[][] texts = {{"A", "A"}, {"é (one code point)", "\u00e9"}, {"₹ rupee", "\u20b9"}, {"€ euro", "\u20ac"}, {"😀 emoji", "\ud83d\ude00"},
            {"family emoji", "\ud83d\udc68\u200d\ud83d\udc69\u200d\ud83d\udc67"}, {"🇮🇳 flag", "\ud83c\uddee\ud83c\uddf3"}, {"é as e + accent", "e\u0301"}, {"नमस्ते", "\u0928\u092e\u0938\u094d\u0924\u0947"}};
        System.out.printf("%-18s %6s %11s %6s %8s %9s %9s  %s%n", "text", "length", "codePoints", "UTF-8", "UTF-16LE", "ISO-8859", "graphemes", "UTF-8 bytes");
        for (String[] t : texts) {
            String s = t[1]; byte[] u8 = s.getBytes(StandardCharsets.UTF_8);
            boolean latin = StandardCharsets.ISO_8859_1.newEncoder().canEncode(s);
            System.out.printf("%-18s %6d %11d %6d %8d %9s %9d  %s%n", t[0], s.length(), s.codePointCount(0, s.length()), u8.length,
                s.getBytes(StandardCharsets.UTF_16LE).length, latin ? String.valueOf(s.getBytes(StandardCharsets.ISO_8859_1).length) : "can't", graphemes(s), hex(u8));
        }
        String smile = "hi\ud83d\ude00";
        System.out.println("\"hi😀\".charAt(2) is a high surrogate: " + Character.isHighSurrogate(smile.charAt(2)) + ", U+" + Integer.toHexString(smile.charAt(2)).toUpperCase());
        System.out.println("codePointAt(2): U+" + Integer.toHexString(smile.codePointAt(2)).toUpperCase() + ", Character.charCount = " + Character.charCount(smile.codePointAt(2)));
        String cut = smile.substring(0, 3);
        System.out.println("substring(0, 3) cuts the emoji in half; as UTF-8 bytes: " + hex(cut.getBytes(StandardCharsets.UTF_8)) + "  (3F = '?', the lone surrogate couldn't be encoded)");
        System.out.println("StringBuilder.reverse keeps pairs: " + new StringBuilder("ab\ud83d\ude00").reverse() + "   a char-by-char reverse leaves lone surrogates: " + hasLoneSurrogate(naiveReverse("ab\ud83d\ude00")));
        String fam = texts[5][1];
        System.out.println("family emoji code points: " + fam.codePoints().mapToObj(c -> "U+" + Integer.toHexString(c).toUpperCase()).toList() + ", graphemes by BreakIterator " + graphemes(fam) + ", by \\X " + graphemesRegex(fam));
        System.out.println("Hindi word: graphemes by BreakIterator " + graphemes(texts[8][1]) + ", by \\X " + graphemesRegex(texts[8][1]));
        System.out.println("Character.isLetter on 'é', '₹', '5', '٣' (Arabic-Indic 3): " + Character.isLetter('\u00e9') + " " + Character.isLetter('\u20b9') + " " + Character.isDigit('5') + " " + Character.isDigit('\u0663'));
        System.out.println("Integer.parseInt(\"٣٤\") = " + Integer.parseInt("\u0663\u0664") + "   (parseInt accepts any Unicode digits)");
    }
    static String naiveReverse(String s) { StringBuilder b = new StringBuilder(); for (int i = s.length() - 1; i >= 0; i--) b.append(s.charAt(i)); return b.toString(); }
    static boolean hasLoneSurrogate(String s) { return s.codePoints().anyMatch(cp -> cp <= 0xFFFF && Character.isSurrogate((char) cp)); }
}
```

Real output (JDK 21):

```text
default charset: UTF-8 (UTF-8 by default since JDK 18)
text               length  codePoints  UTF-8 UTF-16LE  ISO-8859 graphemes  UTF-8 bytes
A                       1           1      1        2         1         1  41
é (one code point)      1           1      2        2         1         1  C3 A9
₹ rupee                 1           1      3        2     can't         1  E2 82 B9
€ euro                  1           1      3        2     can't         1  E2 82 AC
😀 emoji                2           1      4        4     can't         1  F0 9F 98 80
family emoji            8           5     18       16     can't         1  F0 9F 91 A8 E2 80 8D F0 9F 91 A9 E2 80 8D F0 9F 91 A7
🇮🇳 flag               4           2      8        8     can't         1  F0 9F 87 AE F0 9F 87 B3
é as e + accent         2           2      3        4     can't         1  65 CC 81
नमस्ते                  6           6     18       12     can't         4  E0 A4 A8 E0 A4 AE E0 A4 B8 E0 A5 8D E0 A4 A4 E0 A5 87
"hi😀".charAt(2) is a high surrogate: true, U+D83D
codePointAt(2): U+1F600, Character.charCount = 2
substring(0, 3) cuts the emoji in half; as UTF-8 bytes: 68 69 3F  (3F = '?', the lone surrogate couldn't be encoded)
StringBuilder.reverse keeps pairs: 😀ba   a char-by-char reverse leaves lone surrogates: true
family emoji code points: [U+1F468, U+200D, U+1F469, U+200D, U+1F467], graphemes by BreakIterator 1, by \X 1
Hindi word: graphemes by BreakIterator 4, by \X 4
Character.isLetter on 'é', '₹', '5', '٣' (Arabic-Indic 3): true false true true
Integer.parseInt("٣٤") = 34   (parseInt accepts any Unicode digits)
```

- **`length()` counts UTF-16 chars:** 2 for `😀`, 8 for the family emoji, 4 for the Indian flag, which is two "regional indicator" code points. `codePointCount` gives code points; `BreakIterator.getCharacterInstance()` or the regex `\X` give graphemes, and both said 1 for each emoji.
- **Bytes depend on the encoding:** `₹` is 1 char but 3 UTF-8 bytes; `नमस्ते` is 6 chars, 18 UTF-8 bytes, 12 UTF-16 bytes. ISO-8859-1 can't hold `₹` at all. **A database column limit in bytes and a validation limit in chars disagree** for every non-ASCII name.
- **`é` can be one code point or two** (`e` + U+0301): same look, different lengths and bytes (2 vs 3 UTF-8 bytes). §5 shows how to make them equal.
- **The Hindi word gave 4 graphemes on JDK 21** (न, म, स्, ते), while a reader would probably say 3 syllables. As I know it, Unicode 15.1 changed the rules so conjuncts like स्ते stay together, and JDK 21 predates that; count graphemes for cursor movement and display, not for limits.
- **`charAt` can return half a character:** `"hi😀".charAt(2)` is the high surrogate U+D83D. `substring(0, 3)` cut the emoji in half, and encoding that lone surrogate to UTF-8 produced `3F` (`?`). Use `codePointAt`, `Character.charCount`, `offsetByCodePoints` or `codePoints()`.
- **`StringBuilder.reverse()` keeps surrogate pairs together;** a hand-written char-by-char reverse left lone surrogates. Neither keeps graphemes together (a flag reversed becomes a different flag, as I know it).
- **Unicode digits:** `Character.isDigit('٣')` is true and `Integer.parseInt("٣٤")` returned 34. That is convenient for users typing in their own script, and a surprise if a validator only expected `0–9` ([Day 38](day-38-regular-expressions.md): `\d` is ASCII-only by default).
- **The default charset printed UTF-8:** as I know it, it has been UTF-8 by default since JDK 18 (JEP 400); on older JDKs it came from the operating system, which is where many "works on my machine" encoding bugs came from. Still pass the charset explicitly.

## 4. Mojibake, broken bytes, BOMs and byte limits
> **In one line:** decoding with the wrong charset garbles text, broken bytes become `�` silently unless you ask for errors, a BOM hides in the first column, and byte limits must be cut at character boundaries.
>
> **Picture:** reading a letter written in Tamil script with a Hindi alphabet chart: every letter comes out wrong, and copying the wrong reading again makes it worse.

```java
import java.io.*; import java.nio.*; import java.nio.charset.*; import java.nio.file.*; import java.util.*;

// What goes wrong between bytes and text: the wrong charset, broken bytes, a BOM, and cutting at a byte limit.
public class Mojibake {
    static String hex(byte[] b) { StringJoiner j = new StringJoiner(" "); for (byte x : b) j.add(String.format("%02X", x)); return j.toString(); }
    public static void main(String[] a) throws Exception {
        String name = "Zoë paid ₹500 — café";
        byte[] u8 = name.getBytes(StandardCharsets.UTF_8);
        String wrong = new String(u8, StandardCharsets.ISO_8859_1), wrong1252 = new String(u8, Charset.forName("windows-1252"));
        System.out.println("UTF-8 bytes read as ISO-8859-1:   " + wrong.replaceAll("[\\p{Cntrl}\\x80-\\x9F]", "·") + "   (control characters shown as ·)");
        System.out.println("UTF-8 bytes read as windows-1252: " + wrong1252);
        String twice = new String(wrong1252.getBytes(StandardCharsets.UTF_8), Charset.forName("windows-1252"));
        System.out.println("encoded wrong twice:              " + twice);
        System.out.println("repair once (back to bytes as 1252, read as UTF-8): " + new String(wrong1252.getBytes(Charset.forName("windows-1252")), StandardCharsets.UTF_8));
        System.out.println("ISO-8859-1 round trip is lossless for any bytes: " + Arrays.equals(new String(u8, StandardCharsets.ISO_8859_1).getBytes(StandardCharsets.ISO_8859_1), u8));
        System.out.println("'₹' into ISO-8859-1 with getBytes: " + hex("₹".getBytes(StandardCharsets.ISO_8859_1)) + " (silently '?')");

        byte[] broken = {0x63, 0x61, 0x66, (byte) 0xC3};                      // "caf" + the first byte of "é"
        System.out.println("\nnew String on broken UTF-8 (caf + C3): \"" + new String(broken, StandardCharsets.UTF_8) + "\" = " + new String(broken, StandardCharsets.UTF_8).codePoints().mapToObj(c -> String.format("U+%04X", c)).toList());
        try { StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(broken)); }
        catch (CharacterCodingException e) { System.out.println("a strict decoder throws: " + e); }
        byte[] overlong = {(byte) 0xC0, (byte) 0xAF};                          // an overlong '/', a classic attack on filters
        System.out.println("overlong C0 AF decoded: " + new String(overlong, StandardCharsets.UTF_8).codePoints().mapToObj(c -> String.format("U+%04X", c)).toList() + " (rejected, not '/')");

        Path f = Files.createTempFile("bom", ".csv");
        Files.write(f, new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'i', 'd', ',', 'n', 'a', 'm', 'e'});
        String header = Files.readAllLines(f).get(0); String first = header.split(",")[0];
        System.out.println("\nCSV saved with a BOM: first column is \"" + first + "\", length " + first.length() + ", equals(\"id\") = " + first.equals("id") + ", first char U+" + Integer.toHexString(first.charAt(0)).toUpperCase());
        System.out.println("after stripping \\uFEFF: equals(\"id\") = " + first.replace("\uFEFF", "").equals("id"));
        Files.write(f, "x".getBytes(StandardCharsets.UTF_16));
        System.out.println("\"x\" written as UTF_16 (Java adds a BOM): " + hex(Files.readAllBytes(f)) + "; as UTF_16LE: " + hex("x".getBytes(StandardCharsets.UTF_16LE)));
        Files.write(f, new byte[]{'o', 'k', (byte) 0xE9});
        try { Files.readString(f); } catch (IOException e) { System.out.println("Files.readString on Latin-1 bytes: " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        System.out.println("Files.readAllLines with ISO_8859_1: " + Files.readAllLines(f, StandardCharsets.ISO_8859_1));
        Files.delete(f);

        String msg = "Order ₹500 ok 😀";
        System.out.println("\nlimit 8 bytes, cut the byte array: \"" + new String(Arrays.copyOf(msg.getBytes(StandardCharsets.UTF_8), 8), StandardCharsets.UTF_8) + "\"");
        for (int lim : new int[]{7, 8, 10, 18, 19}) System.out.println("limit " + lim + " bytes, cut at a code point: \"" + cutUtf8(msg, lim) + "\" (" + cutUtf8(msg, lim).getBytes(StandardCharsets.UTF_8).length + " bytes)");

        ByteArrayOutputStream bo = new ByteArrayOutputStream(); new DataOutputStream(bo).writeUTF("a\u0000😀");
        System.out.println("\nDataOutputStream.writeUTF(\"a\\0😀\"): " + hex(bo.toByteArray()) + "  (2-byte length, then 'modified UTF-8': NUL as C0 80, the emoji as two 3-byte surrogates)");
        System.out.println("standard UTF-8 of the same text:   " + hex("a\u0000😀".getBytes(StandardCharsets.UTF_8)));
    }
    static String cutUtf8(String s, int maxBytes) {                           // longest prefix of whole code points that fits
        int bytes = 0, i = 0;
        while (i < s.length()) {
            int cp = s.codePointAt(i), n = cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
            if (bytes + n > maxBytes) break;
            bytes += n; i += Character.charCount(cp);
        }
        return s.substring(0, i);
    }
}
```

Real output (JDK 21):

```text
UTF-8 bytes read as ISO-8859-1:   ZoÃ« paid â·¹500 â·· cafÃ©   (control characters shown as ·)
UTF-8 bytes read as windows-1252: ZoÃ« paid â‚¹500 â€” cafÃ©
encoded wrong twice:              ZoÃƒÂ« paid Ã¢â€šÂ¹500 Ã¢â‚¬â€� cafÃƒÂ©
repair once (back to bytes as 1252, read as UTF-8): Zoë paid ₹500 — café
ISO-8859-1 round trip is lossless for any bytes: true
'₹' into ISO-8859-1 with getBytes: 3F (silently '?')

new String on broken UTF-8 (caf + C3): "caf�" = [U+0063, U+0061, U+0066, U+FFFD]
a strict decoder throws: java.nio.charset.MalformedInputException: Input length = 1
overlong C0 AF decoded: [U+FFFD, U+FFFD] (rejected, not '/')

CSV saved with a BOM: first column is "﻿id", length 3, equals("id") = false, first char U+FEFF
after stripping \uFEFF: equals("id") = true
"x" written as UTF_16 (Java adds a BOM): FE FF 00 78; as UTF_16LE: 78 00
Files.readString on Latin-1 bytes: MalformedInputException: Input length = 1
Files.readAllLines with ISO_8859_1: [oké]

limit 8 bytes, cut the byte array: "Order �"
limit 7 bytes, cut at a code point: "Order " (6 bytes)
limit 8 bytes, cut at a code point: "Order " (6 bytes)
limit 10 bytes, cut at a code point: "Order ₹5" (10 bytes)
limit 18 bytes, cut at a code point: "Order ₹500 ok " (16 bytes)
limit 19 bytes, cut at a code point: "Order ₹500 ok " (16 bytes)

DataOutputStream.writeUTF("a\0😀"): 00 09 61 C0 80 ED A0 BD ED B8 80  (2-byte length, then 'modified UTF-8': NUL as C0 80, the emoji as two 3-byte surrogates)
standard UTF-8 of the same text:   61 00 F0 9F 98 80
```

- **The `Ã` pattern means UTF-8 bytes were read as Latin-1 or windows-1252:** `é` (C3 A9) became `Ã©`, `—` became `â€”`. Encoding the wrong text again doubled the damage (`ÃƒÂ«`), and it even lost a byte: 0x9D has no character in windows-1252, so it became `�`, and that step can no longer be undone exactly.
- **Repair once, carefully:** turning the garbled text back into bytes with the wrong charset and decoding them as UTF-8 restored `Zoë paid ₹500 — café`. Only do this when you know exactly which mistake happened, test it on samples, and fix the writer first.
- **ISO-8859-1 maps every byte to a char,** so it never fails and round-trips any bytes, which is why it hides mistakes. Encoding `₹` into it silently gave `?` (3F).
- **`new String(bytes, UTF_8)` never throws:** broken bytes (`caf` + C3) became U+FFFD. A `CharsetDecoder` with `CodingErrorAction.REPORT` threw `MalformedInputException`. Use the strict form for imports, where silently storing `�` would destroy data.
- **Overlong encodings are rejected:** C0 AF (an illegal way to write `/`) decoded to two U+FFFD, not `/`. Old decoders that accepted them let attackers sneak `../` past filters, as I know the history.
- **The BOM broke the CSV header:** the first column read as `\uFEFFid`, length 3, so `equals("id")` was false and a lookup by column name failed. Strip a leading U+FEFF when reading files that Excel or Windows tools may have written. Java's `UTF_16` encoder **writes** a BOM (FE FF); `UTF_16LE` and `UTF_16BE` don't.
- **`Files.readString` and `readAllLines` default to UTF-8 and are strict:** Latin-1 bytes (`ok` + E9) threw `MalformedInputException`. Reading with `ISO_8859_1` gave `oké`. When an old system sends Latin-1, say so in code.
- **Cutting the byte array at 8 bytes** left half of `₹`, which decoded as `Order �`. `cutUtf8` cuts at the last whole code point that fits (6 bytes for a limit of 7 or 8). It keeps code points whole, not graphemes; for a flag or family emoji, cut at grapheme boundaries if the cut must look right.
- **`DataOutputStream.writeUTF` is not UTF-8:** it wrote NUL as C0 80 and the emoji as two 3-byte surrogates (6 bytes instead of 4), after a 2-byte length (so at most 65,535 bytes). As I know it, Java serialization and class files use this "modified UTF-8", and other languages reading it as UTF-8 will see broken text. Use `getBytes(UTF_8)` and your own length prefix for wire formats.

## 5. Comparing, case, whitespace and sorting
> **In one line:** normalise before comparing, use `Locale.ROOT` for machine text, strip Unicode spaces knowingly, and sort for humans with a Collator.
>
> **Picture:** two keys cut differently that open the same lock: they must be filed to the same shape before you can say they match.

```java
import java.text.*; import java.util.*;

// Two strings that look the same but aren't equal, case mapping that changes length or depends on the locale, whitespace, and sorting.
public class CompareText {
    static String cps(String s) { StringJoiner j = new StringJoiner(" "); s.codePoints().forEach(c -> j.add(String.format("U+%04X", c))); return j.toString(); }
    public static void main(String[] a) {
        String nfc = "caf\u00e9", nfd = "cafe\u0301";
        System.out.println("\"" + nfc + "\" vs \"" + nfd + "\": equals " + nfc.equals(nfd) + ", lengths " + nfc.length() + " and " + nfd.length() + ", code points [" + cps(nfc) + "] vs [" + cps(nfd) + "]");
        System.out.println("after NFC both: equals " + Normalizer.normalize(nfc, Normalizer.Form.NFC).equals(Normalizer.normalize(nfd, Normalizer.Form.NFC)) + "; isNormalized(nfd, NFC) = " + Normalizer.isNormalized(nfd, Normalizer.Form.NFC));
        System.out.println("HashSet.of both: " + new HashSet<>(List.of(nfc, nfd)).size() + " entries; equalsIgnoreCase: " + nfc.equalsIgnoreCase(nfd));
        String fancy = "\ufb01le \u2460 \uff21\uff22\uff23 x\u00b2";
        System.out.println("NFKC folds look-alikes: \"" + fancy + "\" -> \"" + Normalizer.normalize(fancy, Normalizer.Form.NFKC) + "\"");
        System.out.println("strip accents (NFD, then remove marks): " + Normalizer.normalize("Crème Brûlée Ñandú", Normalizer.Form.NFD).replaceAll("\\p{M}", ""));

        System.out.println("\n\"straße\".toUpperCase() = " + "straße".toUpperCase(Locale.ROOT) + " (length 6 -> " + "straße".toUpperCase(Locale.ROOT).length() + ")");
        System.out.println("\"STRASSE\".equalsIgnoreCase(\"straße\") = " + "STRASSE".equalsIgnoreCase("straße"));
        Locale tr = Locale.forLanguageTag("tr");
        System.out.println("\"TITLE\".toLowerCase(tr) = " + "TITLE".toLowerCase(tr) + "   \"title\".toUpperCase(tr) = " + "title".toUpperCase(tr) + "   with Locale.ROOT: " + "TITLE".toLowerCase(Locale.ROOT) + " / " + "title".toUpperCase(Locale.ROOT));
        System.out.println("so \"FILE\".toLowerCase(tr).equals(\"file\") = " + "FILE".toLowerCase(tr).equals("file") + "; \"İ\".toLowerCase(ROOT) = [" + cps("\u0130".toLowerCase(Locale.ROOT)) + "] length " + "\u0130".toLowerCase(Locale.ROOT).length());
        System.out.println("Character.toUpperCase('ß') = " + Character.toUpperCase('ß') + " (char by char can't grow, so it stays ß)");

        String[] spaces = {" a ", "\u00a0a\u00a0", "\u2003a\u2003", "\u200ba\u200b", "\ta\n"};
        String[] names = {"space", "no-break U+00A0", "em space U+2003", "zero-width U+200B", "tab/newline"};
        System.out.printf("%n%-20s %6s %6s %13s %11s%n", "around \"a\"", "trim", "strip", "isWhitespace", "isSpaceChar");
        for (int i = 0; i < spaces.length; i++) { char c = spaces[i].charAt(0);
            System.out.printf("%-20s %6d %6d %13s %11s%n", names[i], spaces[i].trim().length(), spaces[i].strip().length(), Character.isWhitespace(c), Character.isSpaceChar(c)); }
        System.out.println("\"\\u00a0\".isBlank() = " + "\u00a0".isBlank() + ", \"\\u2003\".isBlank() = " + "\u2003".isBlank() + ", \"\\u00a0\".replaceAll(\"\\\\s\", \"\") length = " + "\u00a0".replaceAll("\\s", "").length() + ", with (?U) = " + "\u00a0".replaceAll("(?U)\\s", "").length());

        List<String> words = new ArrayList<>(List.of("zebra", "Apple", "éclair", "apple", "Zoë", "eclair", "banana"));
        List<String> byCode = new ArrayList<>(words); Collections.sort(byCode);
        List<String> ci = new ArrayList<>(words); ci.sort(String.CASE_INSENSITIVE_ORDER);
        Collator en = Collator.getInstance(Locale.ENGLISH); List<String> col = new ArrayList<>(words); col.sort(en);
        System.out.println("\ncompareTo (UTF-16 code units): " + byCode);
        System.out.println("CASE_INSENSITIVE_ORDER:        " + ci);
        System.out.println("Collator (English):            " + col);
        en.setStrength(Collator.PRIMARY);
        System.out.println("Collator PRIMARY: \"eclair\" vs \"Éclair\" compare = " + en.compare("eclair", "Éclair") + "; TERTIARY (default) = " + Collator.getInstance(Locale.ENGLISH).compare("eclair", "Éclair"));
        System.out.println("\"😀\".compareTo(\"\\uFFFD\") = " + Integer.signum("\ud83d\ude00".compareTo("\ufffd")) + " (by UTF-16 units the emoji sorts first) but by code point " + Integer.signum(Integer.compare("\ud83d\ude00".codePointAt(0), 0xFFFD)));
    }
}
```

Real output (JDK 21):

```text
"café" vs "café": equals false, lengths 4 and 5, code points [U+0063 U+0061 U+0066 U+00E9] vs [U+0063 U+0061 U+0066 U+0065 U+0301]
after NFC both: equals true; isNormalized(nfd, NFC) = false
HashSet.of both: 2 entries; equalsIgnoreCase: false
NFKC folds look-alikes: "ﬁle ① ＡＢＣ x²" -> "file 1 ABC x2"
strip accents (NFD, then remove marks): Creme Brulee Nandu

"straße".toUpperCase() = STRASSE (length 6 -> 7)
"STRASSE".equalsIgnoreCase("straße") = false
"TITLE".toLowerCase(tr) = tıtle   "title".toUpperCase(tr) = TİTLE   with Locale.ROOT: title / TITLE
so "FILE".toLowerCase(tr).equals("file") = false; "İ".toLowerCase(ROOT) = [U+0069 U+0307] length 2
Character.toUpperCase('ß') = ß (char by char can't grow, so it stays ß)

around "a"             trim  strip  isWhitespace isSpaceChar
space                     1      1          true        true
no-break U+00A0           3      3         false        true
em space U+2003           3      1          true        true
zero-width U+200B         3      3         false       false
tab/newline               1      1          true       false
"\u00a0".isBlank() = false, "\u2003".isBlank() = true, "\u00a0".replaceAll("\\s", "") length = 1, with (?U) = 0

compareTo (UTF-16 code units): [Apple, Zoë, apple, banana, eclair, zebra, éclair]
CASE_INSENSITIVE_ORDER:        [Apple, apple, banana, eclair, zebra, Zoë, éclair]
Collator (English):            [apple, Apple, banana, eclair, éclair, zebra, Zoë]
Collator PRIMARY: "eclair" vs "Éclair" compare = 0; TERTIARY (default) = -1
"😀".compareTo("\uFFFD") = -1 (by UTF-16 units the emoji sorts first) but by code point 1
```

- **NFC and NFD `café` are not `equals`** and gave 2 `HashSet` entries; after `Normalizer.normalize(..., NFC)` they were equal. Normalise usernames, search keys and file names **once on the way in**, and store the normalised form.
- **NFKC folds look-alikes** (`ﬁle ① ＡＢＣ x²` → `file 1 ABC x2`): useful for search and for blocking look-alike usernames, but it changes meaning (`x²` became `x2`), so don't use it on text you display. Removing marks after NFD gave `Creme Brulee Nandu` for accent-insensitive search; it drops information, so keep the original too.
- **Case mapping can change length:** `straße` became `STRASSE` (6 → 7 chars), and `equalsIgnoreCase` still said false, because it compares char by char. `Character.toUpperCase('ß')` stayed `ß`.
- **The Turkish locale lowercases `I` to dotless `ı`:** `"TITLE".toLowerCase(tr)` gave `tıtle`, and `"FILE".toLowerCase(tr).equals("file")` was false. Code that lowercases keys, HTTP headers or enum names with the default locale breaks on a server set to Turkish. Use `toLowerCase(Locale.ROOT)` for anything machine-readable. `"İ".toLowerCase(ROOT)` gave 2 code points (`i` + a combining dot).
- **`trim()` only removes chars ≤ U+0020;** `strip()` removes Unicode whitespace, so it removed the em space. **Neither removed the no-break space U+00A0** (it is a space character but not "whitespace" in Java's definition), and the zero-width space U+200B is neither. `"\u00a0".isBlank()` was false; `\s` didn't match it without `(?U)`. Names pasted from web pages and spreadsheets often carry U+00A0: replace `[\p{Z}\u200B\uFEFF]` explicitly when cleaning input.
- **Sorting:** `compareTo` compares UTF-16 code units, so all capitals came first and `éclair` came last. `CASE_INSENSITIVE_ORDER` fixed the capitals but not the accent. A `Collator` sorted like a dictionary (`apple, Apple, banana, eclair, éclair, zebra, Zoë`); with `PRIMARY` strength it treated `eclair` and `Éclair` as equal.
- **UTF-16 order is not code point order:** `😀` sorted before U+FFFD by `compareTo`, but after it by code point. As I know it, a database or another language sorting UTF-8 bytes uses code point order, so keyset pagination comparing a Java-sorted list with database order can skip or repeat rows when emoji are involved.

## 6. Text on the wire: URLs, Base64, headers and domain names
> **In one line:** percent-encode bytes in URLs with the right rules, choose the Base64 flavour your receiver expects, and remember that these are encodings, not encryption.
>
> **Picture:** packing fragile things for the post: you wrap them so the carrier can handle them, and the receiver must unwrap with the same method.

```java
import java.net.*; import java.nio.charset.StandardCharsets; import java.util.*;

// Text in URLs, headers and binary-safe forms: percent-encoding, Base64 flavours, hex, and what each does to size.
public class WireEncodings {
    public static void main(String[] a) throws Exception {
        String q = "a b&c=d/é?😀+";
        String form = URLEncoder.encode(q, StandardCharsets.UTF_8);
        System.out.println("URLEncoder.encode (HTML form rules): " + form + "   (space -> '+', '+' -> %2B)");
        System.out.println("URLDecoder.decode back: " + URLDecoder.decode(form, StandardCharsets.UTF_8).equals(q) + "; URLDecoder.decode(\"a+b\") = \"" + URLDecoder.decode("a+b", StandardCharsets.UTF_8) + "\" (a literal '+' in a path becomes a space)");
        URI u = new URI("https", "example.com", "/files/my report é.pdf", "q=a b&x=1", null);
        System.out.println("multi-argument URI quotes illegal chars: " + u.toASCIIString());
        System.out.println("  its getPath(): " + u.getPath() + "   getRawPath(): " + u.getRawPath());
        try { new URI("https://example.com/my report.pdf"); } catch (URISyntaxException e) { System.out.println("new URI(\"...my report.pdf\") throws: " + e.getMessage()); }
        System.out.println("encoding twice: " + URLEncoder.encode(form, StandardCharsets.UTF_8) + "   (% becomes %25)");

        byte[][] inputs = {"a".getBytes(StandardCharsets.UTF_8), "ab".getBytes(StandardCharsets.UTF_8), "abc".getBytes(StandardCharsets.UTF_8), {(byte) 0xFB, (byte) 0xFF, (byte) 0xBF}, "₹😀".getBytes(StandardCharsets.UTF_8)};
        System.out.printf("%n%-12s %5s %-12s %-12s %-12s %s%n", "bytes", "n", "Base64", "URL-safe", "no padding", "hex");
        for (byte[] b : inputs) System.out.printf("%-12s %5d %-12s %-12s %-12s %s%n", b.length <= 3 && b[0] > 0 ? new String(b, StandardCharsets.UTF_8) : b.length == 3 ? "FB FF BF" : "₹😀 (UTF-8)", b.length,
            Base64.getEncoder().encodeToString(b), Base64.getUrlEncoder().encodeToString(b), Base64.getUrlEncoder().withoutPadding().encodeToString(b), HexFormat.of().formatHex(b));
        try { Base64.getDecoder().decode("-_-_"); } catch (IllegalArgumentException e) { System.out.println("basic decoder on URL-safe text: " + e.getMessage()); }
        try { Base64.getDecoder().decode("YWJj\n"); } catch (IllegalArgumentException e) { System.out.println("basic decoder with a newline: " + e.getMessage()); }
        System.out.println("MIME decoder ignores the newline: " + new String(Base64.getMimeDecoder().decode("YWJj\n"), StandardCharsets.UTF_8) + "; decoder accepts missing padding \"YQ\": " + new String(Base64.getDecoder().decode("YQ"), StandardCharsets.UTF_8));
        String mime = Base64.getMimeEncoder().encodeToString(new byte[100]);
        System.out.println("MIME encoder on 100 bytes: " + mime.length() + " chars, lines of " + mime.indexOf('\r') + " joined by \\r\\n");
        for (int n : new int[]{1, 2, 3, 30, 1000, 1_000_000}) System.out.printf("size %,9d bytes -> Base64 %,9d chars (x%.3f), hex %,9d%n", n, Base64.getEncoder().encodeToString(new byte[n]).length(), Base64.getEncoder().encodeToString(new byte[n]).length() / (double) n, 2 * n);

        String user = "vignesh", pass = "pä:ss";
        String basic = Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
        System.out.println("\nBasic auth header: Basic " + basic + " -> decodes to " + new String(Base64.getDecoder().decode(basic), StandardCharsets.UTF_8) + " (encoding, not encryption)");
        String back = new String(Base64.getDecoder().decode(basic), StandardCharsets.UTF_8); int colon = back.indexOf(':');
        System.out.println("split at the FIRST ':' -> user=" + back.substring(0, colon) + " pass=" + back.substring(colon + 1));
        System.out.println("IDN: " + IDN.toASCII("bücher.example") + " <- bücher.example (DNS only carries ASCII)");
    }
}
```

Real output (JDK 21):

```text
URLEncoder.encode (HTML form rules): a+b%26c%3Dd%2F%C3%A9%3F%F0%9F%98%80%2B   (space -> '+', '+' -> %2B)
URLDecoder.decode back: true; URLDecoder.decode("a+b") = "a b" (a literal '+' in a path becomes a space)
multi-argument URI quotes illegal chars: https://example.com/files/my%20report%20%C3%A9.pdf?q=a%20b&x=1
  its getPath(): /files/my report é.pdf   getRawPath(): /files/my%20report%20é.pdf
new URI("...my report.pdf") throws: Illegal character in path at index 22: https://example.com/my report.pdf
encoding twice: a%2Bb%2526c%253Dd%252F%25C3%25A9%253F%25F0%259F%2598%2580%252B   (% becomes %25)

bytes            n Base64       URL-safe     no padding   hex
a                1 YQ==         YQ==         YQ           61
ab               2 YWI=         YWI=         YWI          6162
abc              3 YWJj         YWJj         YWJj         616263
FB FF BF         3 +/+/         -_-_         -_-_         fbffbf
₹😀 (UTF-8)      7 4oK58J+YgA== 4oK58J-YgA== 4oK58J-YgA   e282b9f09f9880
basic decoder on URL-safe text: Illegal base64 character 2d
basic decoder with a newline: Illegal base64 character a
MIME decoder ignores the newline: abc; decoder accepts missing padding "YQ": a
MIME encoder on 100 bytes: 138 chars, lines of 76 joined by \r\n
size         1 bytes -> Base64         4 chars (x4.000), hex         2
size         2 bytes -> Base64         4 chars (x2.000), hex         4
size         3 bytes -> Base64         4 chars (x1.333), hex         6
size        30 bytes -> Base64        40 chars (x1.333), hex        60
size     1,000 bytes -> Base64     1,336 chars (x1.336), hex     2,000
size 1,000,000 bytes -> Base64 1,333,336 chars (x1.333), hex 2,000,000

Basic auth header: Basic dmlnbmVzaDpww6Q6c3M= -> decodes to vignesh:pä:ss (encoding, not encryption)
split at the FIRST ':' -> user=vignesh pass=pä:ss
IDN: xn--bcher-kva.example <- bücher.example (DNS only carries ASCII)
```

- **`URLEncoder` follows HTML form rules,** not URL path rules: a space became `+` and `+` became `%2B`. That is right for query strings sent as forms; in a path a space must be `%20`, and `URLDecoder` turned a literal `+` into a space. The multi-argument `URI` constructor quoted the path and query correctly (`%20`, `%C3%A9` in `toASCIIString()`), while `getRawPath()` kept `é` unescaped; the one-argument `URI` constructor threw on a raw space.
- **Encode exactly once:** encoding twice turned `%` into `%25`, the usual cause of `%2520` in logs and of links that 404.
- **Base64 flavours:** the basic alphabet uses `+` and `/`; the URL-safe one uses `-` and `_` (bytes FB FF BF showed the difference). The basic decoder rejected URL-safe text (`Illegal base64 character 2d`) and a trailing newline (`character a`); the MIME decoder ignored the newline. The JDK decoder accepted missing padding (`YQ`), but other libraries may not, as I know it. JWTs use URL-safe without padding (as I know it; [Day 24](day-24-oauth2-resource-server-jwt.md)).
- **Size:** Base64 is 4 chars per 3 bytes, about 1.333x (1,000,000 bytes → 1,333,336 chars), plus padding on small inputs (1 byte → 4 chars); MIME adds `\r\n` every 76 chars. Hex is exactly 2x. Sending files inside JSON as Base64 costs about a third more bandwidth and memory than raw bytes ([Day 35](day-35-serialization-formats-compression.md)).
- **Basic auth is Base64 of `user:password`, not encryption:** anyone can decode it, so it needs HTTPS. The password may contain `:`, so split at the **first** colon; usernames can't contain one. Encode as UTF-8 (as I know it, RFC 7617 lets a server advertise `charset="UTF-8"`).
- **Domain names are ASCII on the wire:** `bücher.example` became `xn--bcher-kva.example` (Punycode). Look-alike domains made with other scripts use this; browsers show the `xn--` form for suspicious mixes, as I know it.

## 7. Databases, Spring and HTTP (as I know them, not run)
> **In one line:** every hop must agree on UTF-8, and limits must say whether they count bytes or characters.
>
> **Picture:** a relay race: if one runner drops the baton (uses a different charset), everyone after them carries the wrong thing.

- **MySQL `utf8` is a 3-byte subset** (no emoji); use `utf8mb4` for columns, tables and the connection. As I know it, emoji inserted into `utf8` columns fail or become `?` depending on the SQL mode.
- **PostgreSQL** databases are usually UTF-8; `VARCHAR(n)` counts characters (code points), while MySQL counts characters too but the row and index size limits are in bytes, as I know them. Oracle's `VARCHAR2(n BYTE)` vs `(n CHAR)` makes the difference explicit.
- **Indexes and collations:** case- or accent-insensitive collations make `=` and unique constraints treat `Zoë` and `zoe` as equal or not; decide on purpose. PostgreSQL ICU collations and MySQL's `utf8mb4_0900_ai_ci` are examples, as I know them.
- **HTTP:** `Content-Type: application/json` is UTF-8 by the JSON spec (RFC 8259, as I know it); for `text/*` say `; charset=UTF-8`. Spring Boot's `server.servlet.encoding.charset` defaults to UTF-8 and Jackson writes UTF-8, as I know them. Headers should stay ASCII; for a non-ASCII file name in `Content-Disposition`, use `filename*=UTF-8''...` (RFC 6266/8187, as I know it).
- **Logs and terminals:** a log shipper or console with a different encoding shows mojibake even when the data is fine; check the bytes (`xxd`, `hexdump`) before "fixing" data.
- **Security:** normalise before validating (or validate after decoding fully), reject or strip control and bidi-override characters in names and file names (U+202E can make `exe.pdf` look like `fdp.exe`, as I know it), and compare passwords as bytes of a normalised string consistently ([Day 16](day-16-security.md)).

## 8. Java built-ins used today, explained
> **In one line:** what each call does and what to watch.
>
> **Picture:** the type-setter's tool rack.

| Built-in | What it does | Watch out |
|---|---|---|
| `String.getBytes(StandardCharsets.UTF_8)` | encodes to bytes | unmappable chars and lone surrogates become `?` silently |
| `new String(bytes, UTF_8)` | decodes | malformed bytes become U+FFFD silently |
| `Charset.newDecoder().onMalformedInput(REPORT)` | strict decoding | throws `MalformedInputException`; use for imports |
| `length()`, `charAt`, `substring` | work in UTF-16 chars | can split surrogate pairs |
| `codePointAt`, `codePointCount`, `codePoints()`, `offsetByCodePoints` | work in code points | still not graphemes |
| `Character.charCount`, `isSurrogate`, `isLetter`, `isDigit` | per-code-point facts | `isDigit` is true for all Unicode digits |
| `BreakIterator.getCharacterInstance()`, regex `\X` | grapheme boundaries | follow the JDK's Unicode version |
| `Normalizer.normalize(s, Form.NFC)` | composes or decomposes | NFKC changes meaning; store one form |
| `toLowerCase(Locale.ROOT)` | locale-independent case | the no-argument form uses the default locale |
| `strip()`, `isBlank()` vs `trim()` | Unicode whitespace vs ≤ U+0020 | neither touches U+00A0 or U+200B |
| `Collator.getInstance(locale)`, `setStrength` | language-aware compare and sort | slower than `compareTo`; use `CollationKey` for many sorts |
| `URLEncoder.encode(s, UTF_8)` | form encoding (`+` for space) | not for path segments |
| `new URI(scheme, host, path, query, fragment)` | quotes illegal characters | `toASCIIString()` for the fully escaped form |
| `Base64.getEncoder / getUrlEncoder / getMimeEncoder` | the three alphabets and line rules | decoders are strict about the alphabet |
| `HexFormat.of().formatHex` | bytes to hex (JDK 17+) | 2x size |
| `IDN.toASCII` | Punycode for domain names | old IDNA rules, as I know it |
| `DataOutputStream.writeUTF` | modified UTF-8 with a 2-byte length | not real UTF-8; 65,535-byte limit |

## 9. Common mistakes
> **In one line:** what bites people in production.
>
> **Picture:** letters that arrive scrambled.

1. `getBytes()` or `new String(bytes)` without a charset, or `FileReader`/`InputStreamReader` without one on old JDKs.
2. Validating length in chars while the database limits bytes (or the reverse); truncating byte arrays mid-character.
3. Assuming one `char` is one character: `charAt`, `substring` and `reverse` on emoji and combining marks.
4. Comparing unnormalised strings: duplicate usernames, failed lookups, two "identical" files.
5. `toLowerCase()`/`toUpperCase()` with the default locale on keys, headers and enum names.
6. `trim()` for user input pasted from the web (U+00A0, U+200B survive).
7. "Fixing" mojibake in the reader while the writer keeps producing it; repairing twice.
8. Treating `new String(bytes, UTF_8)` as validation: it never fails.
9. `URLEncoder` for paths; encoding twice; decoding a `+` that was meant literally.
10. Mixing Base64 alphabets; treating Base64 as encryption.
11. MySQL `utf8` instead of `utf8mb4`.
12. Ignoring the BOM in uploaded CSV files.

## 10. Every-corner checklist
> **In one line:** strings to test with before saying "done".
>
> **Picture:** the test card a TV station shows: every colour at once.

- ASCII, `é` composed and decomposed, `₹`, `€`, a Devanagari or Tamil word, an emoji, a flag, a family emoji, a skin-tone emoji.
- A name with U+00A0, U+200B, a leading BOM, a tab.
- Uppercase and lowercase with `ß`, `İ`, `ı`; the server's default locale set to `tr`.
- Text exactly at the byte limit with a multi-byte character straddling it.
- Malformed bytes (a cut sequence, an overlong encoding) in an import.
- A file saved by Excel (BOM, maybe windows-1252).
- URLs with spaces, `+`, `%`, `/`, `?`, `#` and non-ASCII in paths and queries.
- Base64 with and without padding, URL-safe, with line breaks.
- Sorting lists with capitals, accents and emoji; paging through them.

## 11. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **char vs code point?** A `char` is a 16-bit UTF-16 unit; a code point is the Unicode number; characters above U+FFFF need two chars.
2. **Why is `"😀".length()` 2?** It's one code point stored as a surrogate pair; use `codePointCount` for code points, `BreakIterator` for graphemes.
3. **UTF-8 vs UTF-16?** Both encode all of Unicode; UTF-8 is 1–4 bytes and ASCII-compatible (files, network); UTF-16 is 2 or 4 bytes (Java strings in memory).
4. **What causes `Ã©`?** UTF-8 bytes decoded as Latin-1 or windows-1252; fix the decoding at the boundary, and repair stored data once only if you know the exact mistake.
5. **How many bytes is "₹500" in UTF-8?** 6: 3 for `₹`, 1 for each digit.
6. **How do you enforce a 255-byte limit?** Encode to UTF-8 and cut at the last whole code point (or grapheme) that fits; never cut the byte array blindly.
7. **Why can two equal-looking strings differ?** Different normalization (NFC vs NFD), look-alike characters, or invisible characters; normalise to NFC, and consider NFKC plus confusable checks for usernames.
8. **Why use `Locale.ROOT`?** Case mapping depends on the locale (Turkish `i`); machine text must not.
9. **`trim` vs `strip`?** `trim` removes ≤ U+0020; `strip` removes Unicode whitespace; neither removes U+00A0.
10. **How do you sort names for people?** A `Collator` for their locale, not `compareTo`.
11. **URL encoding vs Base64?** Percent-encoding escapes bytes in URLs; Base64 turns any bytes into 64 safe characters, about 33 % bigger; both are reversible, neither is encryption.
12. **What is a BOM, and should UTF-8 files have one?** U+FEFF at the start, marking byte order for UTF-16; in UTF-8 it's optional and usually unwanted, so strip it when reading.

## 12. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the incident board.

1. **Customer names show as `ZoÃ«` in emails but are fine in the app.** The email step decodes or sends with the wrong charset: check its `Content-Type` charset and the bytes stored; fix the writer, then repair affected rows once.
2. **A CSV import can't find the `id` column for some customers.** Their files start with a BOM: strip U+FEFF from the first header (and accept windows-1252 explicitly if Excel wrote it).
3. **Two accounts `josé` and `josé` exist.** One is NFD (macOS input or a copied name): normalise to NFC on sign-up and login, add a unique index on the normalised form, and merge the duplicates.
4. **Inserting a review with an emoji fails in MySQL.** The column or connection is `utf8`: migrate to `utf8mb4` (columns, tables and the JDBC connection), with care for index length limits in bytes.
5. **SMS messages arrive cut with a `�` at the end.** The gateway's byte or unit limit cut a multi-byte character: cut on code point boundaries yourself (and know that SMS uses GSM-7 or UCS-2 limits, as I know it).
6. **A feature flag lookup fails only on one server.** Its default locale is Turkish and keys go through `toLowerCase()`: use `Locale.ROOT` everywhere and set the JVM locale explicitly.
7. **Links in emails 404 with `%2520` in them.** The path was encoded twice: encode once, at the point where the URL is built.

## 13. Practice tasks and quick revision
> **In one line:** do the practice set, then keep this card.
>
> **Picture:** the code book on the fridge.

**Practice:** [Day 39 practice problems](day-39-practice-problems.md): 12 problems, each implementing a piece of encoding behaviour by hand (UTF-8 encode and decode, surrogate pairs, safe truncation, percent-encoding, Base64, and more) and checked against Python's own codecs.

**Quick revision:**
- Unicode = numbers; UTF-8 = bytes (1/2/3/4: ASCII / `é` / `₹` and Indian scripts / emoji). Java `String` = UTF-16 chars.
- Four lengths: chars (`length`), code points (`codePointCount`), graphemes (`BreakIterator`, `\X`), bytes (`getBytes(UTF_8).length`).
- Always name the charset. `new String(bytes, UTF_8)` never fails (U+FFFD); a `REPORT` decoder does.
- `Ã©` = UTF-8 read as Latin-1/1252. Fix the writer; repair once.
- Strip a leading BOM U+FEFF from files; cut byte limits at code point boundaries.
- Normalise (NFC) before comparing or storing keys; `Locale.ROOT` for machine case; `strip` doesn't remove U+00A0.
- Sort for people with a `Collator`; `compareTo` is UTF-16 order, not code point order.
- `URLEncoder` = form rules (`+`); paths need `%20`; encode once. Base64 ≈ 1.333x; URL-safe uses `-_`; it's not encryption.
- `writeUTF` is modified UTF-8. MySQL needs `utf8mb4`.
