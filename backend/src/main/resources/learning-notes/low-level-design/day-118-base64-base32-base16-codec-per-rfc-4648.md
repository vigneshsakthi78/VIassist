# Day 118: Design a Base64, Base32 and Base16 Codec per RFC 4648 (email attachments, JSON Web Tokens, data: URLs, TOTP secrets and Git-style hashes all carry bytes as **text**. The trick is one small loop: put the bytes' bits in a row, cut the row into pieces of **6** bits (Base64), **5** (Base32) or **4** (Base16), and look each piece up in a 64-, 32- or 16-letter **alphabet**; pad the end with `=` so the length is a whole number of blocks. The hard part is the **decoder**: which strings to accept. A strict decoder rejects letters outside the alphabet, wrong or misplaced padding, a lone last character, and **non-zero pad bits**, so every byte string has exactly **one** valid text)

**Goal:**
- Design one small library for the five RFC 4648 encodings: **Base64**, **Base64url** (with and without padding), **Base32**, **Base32hex** and **Base16** (hex), plus **MIME** line wrapping, from a single class that only needs an alphabet and a number of bits.
- Get every corner right: 1 byte → 2 characters + `==`, 2 bytes → 3 + `=`; Base32's padding of 6, 4, 3 or 1 `=`; a negative Java `byte` must be masked with `& 0xFF`; the last character's unused bits must be **zero**; `Zh==` decodes to the same byte as `Zg==` unless you check that; `+/` belong to Base64 and `-_` to Base64url, never both.
- Know what interviewers probe: why the output is 4/3 the size, why padding exists and when you can drop it, why a strict decoder matters (signatures and caches compare **text**), and how `java.util.Base64` differs from a strict RFC decoder.
- Ready for: "Implement Base64 encode/decode", "Why does my JWT fail to verify?", "Design a URL-safe id from bytes", "Hex-encode a hash", "Why is my MIME attachment corrupt?".

**Run:** `javac B64Lab.java && java B64Lab` on JDK 21 (about 4 s: the bits of "Man", the RFC's vectors for every encoding, strict decoding corners side by side with `java.util.Base64`, MIME, then 30,000 random byte arrays through all six codecs and 180,000 damaged strings through the strict decoder, then 10 planted bugs each re-run on everything). The timed part uses the lab's classes: `javac B64Lab.java B64Timed.java && java B64Timed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The rules come from the RFC itself:** RFC 4648's text was fetched from rfc-editor.org on 8 Dec 2026. Its 28 test vectors (section 10) were cut out by a script into `rfc_vectors.txt` and pasted into the program as a text block, not typed by hand; sections 3.1 (line feeds), 3.3 (non-alphabet characters) and 3.5 (canonical encoding) were read on the box. What I say about JWT, MIME, PEM, TOTP, browsers and other libraries is **from memory**, not checked on the box; what the lab prints about `java.util.Base64` and `HexFormat` was run.
- `B64Lab` printed the same output on 6 runs (md5 `71634ea0`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **The RFC's 28 vectors:** encode must match, and decoding the expected text must give the input back.
  - **Encoding agreement:** 30,000 random byte arrays (0–23 bytes, and every tenth one 0–199 bytes) through all 6 codecs. Each result must equal a **second codec written differently** (whole blocks packed into a `long`), and also `java.util.Base64` (Base64, Base64url, unpadded Base64url) or `HexFormat` (Base16). The JDK has no Base32, so there only the second codec checks it.
  - **Round trips:** decoding every encoding must give the bytes back.
  - **Strict decisions:** every encoding is damaged (a letter changed, a stranger like `-`, `+`, a space or a line break put in, a character deleted or added, a `=` added, the last data letter changed, a block glued on; every third one is also lower-cased) and decoded strictly. The answer (accept or reject) must equal a **truth defined a different way:** "a string is valid exactly when it is the canonical encoding of whatever it decodes to". For Base64 the truth decodes with `java.util.Base64` and re-encodes; for Base16 with `HexFormat`; for Base32 with the second codec's permissive decoder and encoder.
  - **MIME:** every array's MIME text must equal `Base64.getMimeEncoder()` and decode back.
  - **10 planted bugs** must each make something fail.
- **Checked by a separate program:** `java B64Lab FILE` dumps every (codec, bytes, encoding, damaged string, my decision). `xcheck.py` (Python 3.13.5) checks every encoding with Python's `base64` module, and every decision with its own truth: decode with `binascii.a2b_base64(..., strict_mode=True)` or `base64.b32decode` / `b32hexdecode` / `b16decode`, and accept only if re-encoding gives the same text (section 7).
- **What I changed after a run, disclosed:**
  - The first run stopped with an exception: my parser for the vector lines split `BASE64("") = ""` wrongly. I replaced it with a regular expression. Small text fixes after that: "1 characters" became "1 character", an empty encoding prints as `(empty)`, and decoded bytes print as text with `\xNN` for non-ASCII (the first run printed `Îoo`).
  - The lab first read the vectors from `rfc_vectors.txt`; the build runs programs in an empty folder, so I moved the same 28 lines into a text block in the source. The output (md5) didn't change.
  - Everything else passed on the first full run: 0 failures in every check, all 10 bugs caught, and `xcheck.py` agreeing on all 180,000 lines. To make sure `xcheck.py` can disagree, it also counts how many decisions would change with a weaker truth: **17,700** if "decodes without an error" were enough (exactly the lab's count for `NO_PAD_BITS_CHECK`), and **9,419** if Base32 and Base16 folded lower case.
  - **Honest weak spot, not fixed:** my encoder is about 7.3–7.8× slower than `java.util.Base64` (section 10): it appends one `char` at a time to a `StringBuilder`. Section 10 says how to make it fast; I kept the clear version.

**What you'll be able to do after this:**
- Write Base64, Base32 and hex encoders and decoders from memory with one bit-buffer loop.
- Explain padding, the 4/3 size, the URL-safe alphabet, MIME's 76-character lines and why pad bits must be zero.
- Choose between strict and lenient decoding for a given job, and test a codec against a standard and a second implementation.

---

## 1. Words you need today
- **Encoding (binary-to-text):** writing bytes using only "safe" printable letters, so they survive email, JSON, URLs and copy-paste. It is **not** encryption: anyone can decode it.
- **RFC 4648:** the 2006 standard that defines Base64, Base64url, Base32, Base32hex and Base16.
- **Alphabet:** the list of letters an encoding uses. Base64: `A–Z a–z 0–9 + /` (64). Base64url: the same with `-` and `_` instead of `+` and `/`. Base32: `A–Z 2–7`. Base32hex: `0–9 A–V`. Base16: `0–9 A–F`.
- **Bits per character:** 6 for Base64 (2⁶ = 64), 5 for Base32, 4 for Base16.
- **Block (quantum):** the smallest number of whole bytes that is also a whole number of characters: Base64 3 bytes = 24 bits = 4 characters; Base32 5 bytes = 40 bits = 8 characters; Base16 1 byte = 2 characters.
- **Padding:** `=` signs added after the last block so the text length is a multiple of the block (4 or 8). Base64: 1 leftover byte → `==`, 2 → `=`. Base32: 1, 2, 3, 4 leftover bytes → 6, 4, 3, 1 `=`. Base16 never pads.
- **Pad bits:** the unused low bits of the last character. One byte is 8 bits; two Base64 characters carry 12; the last 4 must be **zero**.
- **Canonical encoding:** the one text a correct encoder produces for given bytes. RFC 4648 section 3.5: decoders **may** reject non-zero pad bits; a strict decoder does.
- **Strict decoder:** accepts only canonical text: alphabet letters, correct padding (or none, for the unpadded variant), nothing after the padding, no lone character in the last block, zero pad bits.
- **Lenient decoder:** skips or forgives some of that (missing padding, line breaks, non-zero pad bits). `java.util.Base64`'s basic decoder is lenient about padding and pad bits (section 7 shows it).
- **MIME:** the email format (RFC 2045, from memory) that wraps Base64 at **76 characters** a line with CRLF (`\r\n`). RFC 4648 section 3.1 itself says encoders must **not** add line feeds unless the referring spec says so.
- **Signed byte:** Java's `byte` is −128..127. `(byte) 0xFB` is −5; used in an `int` without `& 0xFF` it becomes `0xFFFFFFFB` and spills 1-bits into the result.
- **Bit buffer:** an `int` that collects bits from the left: shift left by 8 and add a byte; take pieces from the top.

## 2. Requirements
**Functional:**
- `encode(bytes)` → text, for each of the six codecs; `mime(bytes)` → Base64 wrapped at 76 with CRLF.
- `decode(text)` → bytes, **strict**, with a reason when it rejects; `mimeDecode(text)` skips line breaks.
- One `Codec` class configured by name, alphabet, bits per character and "padded or not".

**Non-functional:**
- **Exact to the standard:** the RFC's vectors are the test of record; every encoding equals `java.util.Base64` / `HexFormat` where the JDK has one.
- **One text per byte string:** the strict decoder accepts exactly the canonical texts (checked against a round-trip truth).
- **Total:** never throws anything but `IllegalArgumentException` with a reason, on any input.
- **Fast enough:** megabytes per few milliseconds (measured in section 10).

**Out of scope:** streaming encoders for huge files (`Base64.Encoder.wrap(OutputStream)`, from memory), Base58 and Bech32 (Bitcoin), Ascii85, Crockford's Base32, and the "z-base-32" alphabet.

## 3. Entities and responsibilities
| Class / method | Job |
|---|---|
| `Codec` | name, alphabet, bits per character, padded or not; derives the block size and a 128-entry lookup table |
| `Codec.encode` | the bit-buffer loop; the last partial character shifted left (pad bits zero); `=` up to a whole block |
| `Codec.decode` | strict: length, padding, lone character, alphabet, pad bits, in that order, each with its own message |
| `mime` / `mimeDecode` | wrap at 76 with CRLF / skip non-alphabet characters, then decode strictly |
| `enc2` / `permissive` | a second codec (whole blocks in a `long`) and a decoder that forgives everything, only for checking |
| `truthValid` | "canonical encoding of what it decodes to", via the JDK or the second codec |
| `mutate` | damages a valid text in one or two random ways |

## 4. The flow
**Encode:**
1. For each byte: `buf = (buf << 8) | (b & 0xFF)`, `n += 8`.
2. While `n ≥ bits`: write `alphabet[(buf >> (n − bits)) & mask]`, `n −= bits`; keep only the low `n` bits of `buf`.
3. At the end, if `n > 0`: write `alphabet[(buf << (bits − n)) & mask]`: the leftover bits at the top, zeros below.
4. If padded: append `=` until the length is a multiple of the block's characters.

**Decode (strict):**
1. Padded: the length must be a multiple of the block; everything from the first `=` must be `=`, and less than a whole block of them.
2. The data length's remainder in the last block must carry at least one whole byte (Base64: not 1; Base32: not 1, 3 or 6; Base16: not 1), and with padding, data + `=` must fill the block exactly.
3. Every data character must be in the alphabet (case matters).
4. Collect bits, write a byte every 8; at the end the leftover bits must be zero.

## 5. APIs
```java
Codec b64 = CODECS[0];                     // base64, base64url, base64url-nopad, base32, base32hex, base16
String t = b64.encode("Man".getBytes());   // "TWFu"
byte[] x = b64.decode("Zg==");             // {0x66} = "f"
b64.decode("Zh==");                        // IllegalArgumentException: pad bits are not zero
String m = mime(bytes);                    // 76-character lines joined by "\r\n", none at the end
```

## 6. The key design decisions
- **One class, many alphabets:** every RFC 4648 encoding is "cut the bit row into pieces of `bits`". Name, alphabet, bits and padding are the only differences, so one tested loop serves all six; the block size comes from `lcm(8, bits)`.
- **A bit buffer, not a table per block size:** the loop never needs to know whether a block is 3 or 5 bytes. The buffer stays small because the used bits are masked away (`buf &= (1 << n) − 1`), so an `int` never overflows.
- **Mask every byte with `& 0xFF`:** a negative `byte` widened to `int` is sign-extended; without the mask `0xFB` sets 24 extra 1-bits (`SIGNED_BYTE`: 128,356 wrong encodings of 180,000).
- **Shift the last piece left:** the leftover `n` bits go to the **top** of the last character, with zeros below; writing them at the bottom (`LAST_CHAR_UNSHIFTED`) breaks 14 of the RFC's vectors.
- **Padding from the block, not from 4:** Base32's block is 8 characters (`B32_PADS_LIKE_B64` breaks 6 vectors).
- **Strict decoding, rule by rule, with reasons:** each rule is one `if` with its own message, checked in a fixed order (length, padding, lone character, alphabet, pad bits), so a rejection says why. The alternative, "decode leniently, re-encode, compare", is shorter and is exactly what the truth does; the rule-by-rule version gives better errors and is what the lab tests against it.
- **Case-sensitive Base32 and Base16:** RFC 4648 lists upper-case alphabets; a strict decoder takes them as listed. Accepting lower case is a choice for a lenient mode (`LOWERCASE_ACCEPTED` shows the difference: 7,603 decisions).
- **The URL alphabet is a different alphabet:** `-_` replace `+/`; a Base64url decoder that also accepts `+/` (`URL_ACCEPTS_PLUS_SLASH`) lets two texts mean the same bytes.
- **MIME lives outside the codec:** wrapping is a presentation choice of one user (email); the codec itself never adds line breaks (RFC 4648 section 3.1). `mimeDecode` drops non-alphabet characters, then decodes strictly.

## 7. The full program
```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
// Base64, Base64url, Base32, Base32hex and Base16 per RFC 4648: one bit-buffer codec, a strict decoder that checks every rule,
// a second block-based codec, java.util.Base64 and HexFormat for agreement, a round-trip truth for strict decoding, and 10 planted bugs
public class B64Lab {
    enum Bug { NONE, SIGNED_BYTE, LAST_CHAR_UNSHIFTED, B32_PADS_LIKE_B64, NO_PAD_BITS_CHECK, DATA_AFTER_PAD, DANGLING_CHAR, URL_ACCEPTS_PLUS_SLASH, LOWERCASE_ACCEPTED, MIME_WRAP_64, MIME_TRAILING_CRLF }
    static Bug BUG = Bug.NONE;

    static final class Codec {
        final String name, alphabet; final int bits, blockChars, blockBytes; final boolean padded; final int[] table = new int[128];
        Codec(String name, String alphabet, int bits, boolean padded) {
            this.name = name; this.alphabet = alphabet; this.bits = bits; this.padded = padded;
            int l = bits == 6 ? 24 : bits == 5 ? 40 : 8; blockChars = l / bits; blockBytes = l / 8;   // lcm(8, bits)
            Arrays.fill(table, -1); for (int i = 0; i < alphabet.length(); i++) table[alphabet.charAt(i)] = i;
        }
        String encode(byte[] in) {
            StringBuilder sb = new StringBuilder(); int buf = 0, n = 0, mask = (1 << bits) - 1;
            for (byte b : in) {
                buf = (buf << 8) | (BUG == Bug.SIGNED_BYTE ? b : b & 0xFF); n += 8;
                while (n >= bits) { sb.append(alphabet.charAt((buf >> (n - bits)) & mask)); n -= bits; }
                buf &= (1 << n) - 1;                                          // keep only the bits not yet written
            }
            if (n > 0) sb.append(alphabet.charAt(BUG == Bug.LAST_CHAR_UNSHIFTED ? buf & mask : (buf << (bits - n)) & mask));  // pad bits are zero
            int bc = BUG == Bug.B32_PADS_LIKE_B64 && bits == 5 ? 4 : blockChars;
            if (padded) while (sb.length() % bc != 0) sb.append('=');
            return sb.toString();
        }
        int value(char c) {
            if (BUG == Bug.LOWERCASE_ACCEPTED && bits != 6 && c >= 'a' && c <= 'z') c = Character.toUpperCase(c);
            if (BUG == Bug.URL_ACCEPTS_PLUS_SLASH && alphabet.endsWith("-_")) { if (c == '+') c = '-'; else if (c == '/') c = '_'; }
            return c < 128 ? table[c] : -1;
        }
        // strict: every RFC 4648 rule; throws IllegalArgumentException with the reason
        byte[] decode(String s) {
            int len = s.length(), data = len;
            if (padded) {
                if (len % blockChars != 0) throw new IllegalArgumentException("length " + len + " is not a multiple of " + blockChars);
                int firstPad = s.indexOf('=');
                if (firstPad >= 0) {
                    if (BUG == Bug.DATA_AFTER_PAD) { data = firstPad; }
                    else { for (int i = firstPad; i < len; i++) if (s.charAt(i) != '=') throw new IllegalArgumentException("data after padding at " + i); data = firstPad; }
                    if (BUG != Bug.DATA_AFTER_PAD && len - firstPad >= blockChars) throw new IllegalArgumentException("a whole block of padding");
                }
            }
            int rem = data % blockChars;
            if (rem != 0 && rem * bits / 8 == (rem - 1) * bits / 8 && BUG != Bug.DANGLING_CHAR)   // the last character would carry no whole byte
                throw new IllegalArgumentException(rem + (rem == 1 ? " character" : " characters") + " can't end a block");
            if (padded && data % blockChars != 0 && BUG != Bug.DATA_AFTER_PAD && len - data != blockChars - rem) throw new IllegalArgumentException("wrong padding");
            ByteArrayOutputStream out = new ByteArrayOutputStream(); int buf = 0, n = 0;
            for (int i = 0; i < data; i++) {
                int v = value(s.charAt(i)); if (v < 0) throw new IllegalArgumentException("'" + s.charAt(i) + "' at " + i + " is not in the alphabet");
                buf = (buf << bits) | v; n += bits;
                if (n >= 8) { out.write((buf >> (n - 8)) & 0xFF); n -= 8; buf &= (1 << n) - 1; }
            }
            if (buf != 0 && BUG != Bug.NO_PAD_BITS_CHECK) throw new IllegalArgumentException("pad bits are not zero");
            return out.toByteArray();
        }
    }
    static final String B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/", URL = B64.substring(0, 62) + "-_";
    static final Codec[] CODECS = {new Codec("base64", B64, 6, true), new Codec("base64url", URL, 6, true), new Codec("base64url-nopad", URL, 6, false),
        new Codec("base32", "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567", 5, true), new Codec("base32hex", "0123456789ABCDEFGHIJKLMNOPQRSTUV", 5, true), new Codec("base16", "0123456789ABCDEF", 4, false)};
    static String mime(byte[] in) {
        String e = CODECS[0].encode(in); int w = BUG == Bug.MIME_WRAP_64 ? 64 : 76; StringBuilder sb = new StringBuilder();
        for (int i = 0; i < e.length(); i += w) { if (i > 0) sb.append("\r\n"); sb.append(e, i, Math.min(e.length(), i + w)); }
        if (BUG == Bug.MIME_TRAILING_CRLF && e.length() > 0) sb.append("\r\n");
        return sb.toString();
    }
    static byte[] mimeDecode(String s) {                                  // MIME: line breaks (and other non-alphabet characters) are skipped
        StringBuilder sb = new StringBuilder(); for (char c : s.toCharArray()) if (c == '=' || CODECS[0].value(c) >= 0) sb.append(c);
        return CODECS[0].decode(sb.toString());
    }

    // ---------- a second codec, written differently: whole blocks in a long, and a permissive decoder ----------
    static String enc2(Codec c, byte[] in) {
        StringBuilder sb = new StringBuilder(); int mask = (1 << c.bits) - 1, blockBits = c.blockBytes * 8;
        for (int p = 0; p < in.length; p += c.blockBytes) {
            int n = Math.min(c.blockBytes, in.length - p); long v = 0;
            for (int j = 0; j < c.blockBytes; j++) v = (v << 8) | (j < n ? in[p + j] & 0xFFL : 0);
            int dataChars = (n * 8 + c.bits - 1) / c.bits;
            for (int k = 0; k < c.blockChars; k++) { if (k < dataChars) sb.append(c.alphabet.charAt((int) (v >> (blockBits - (k + 1) * c.bits)) & mask)); else if (c.padded) sb.append('='); }
        }
        return sb.toString();
    }
    static byte[] permissive(Codec c, String s) {                          // every alphabet character's bits, '=' skipped, leftovers dropped; null if a stranger
        ByteArrayOutputStream out = new ByteArrayOutputStream(); long buf = 0; int n = 0;
        for (char ch : s.toCharArray()) {
            if (ch == '=') continue; int v = c.alphabet.indexOf(ch); if (v < 0) return null;
            buf = (buf << c.bits) | v; n += c.bits; if (n >= 8) { out.write((int) (buf >> (n - 8)) & 0xFF); n -= 8; }
        }
        return out.toByteArray();
    }
    // the truth for strict decoding: a string is valid exactly when it is the canonical encoding of what it decodes to
    static boolean truthValid(Codec c, String s) {
        if (c.name.startsWith("base64")) {                                 // via java.util.Base64
            try {
                Base64.Decoder d = c.name.equals("base64") ? Base64.getDecoder() : Base64.getUrlDecoder();
                Base64.Encoder e = c.name.equals("base64") ? Base64.getEncoder() : c.padded ? Base64.getUrlEncoder() : Base64.getUrlEncoder().withoutPadding();
                return e.encodeToString(d.decode(s)).equals(s);
            } catch (IllegalArgumentException ex) { return false; }
        }
        if (c.bits == 4) { try { return HexFormat.of().withUpperCase().formatHex(HexFormat.of().parseHex(s)).equals(s); } catch (IllegalArgumentException ex) { return false; } }
        byte[] x = permissive(c, s); return x != null && enc2(c, x).equals(s);
    }
    static String jdk(Codec c, byte[] x) {
        return switch (c.name) {
            case "base64" -> Base64.getEncoder().encodeToString(x);
            case "base64url" -> Base64.getUrlEncoder().encodeToString(x);
            case "base64url-nopad" -> Base64.getUrlEncoder().withoutPadding().encodeToString(x);
            case "base16" -> HexFormat.of().withUpperCase().formatHex(x);
            default -> enc2(c, x);                                         // the JDK has no Base32: the second codec stands in
        };
    }
    static final String JUNK = "=+/-_ \nazAZ09!";
    static String mutate(Random r, Codec c, String s) {
        StringBuilder sb = new StringBuilder(s); int k = 1 + r.nextInt(2);
        for (int j = 0; j < k; j++) {
            int u = r.nextInt(6), p = sb.length() == 0 ? 0 : r.nextInt(sb.length());
            if (u == 0 && sb.length() > 0) sb.setCharAt(p, c.alphabet.charAt(r.nextInt(c.alphabet.length())));
            else if (u == 1 && sb.length() > 0) sb.setCharAt(p, JUNK.charAt(r.nextInt(JUNK.length())));
            else if (u == 2 && sb.length() > 0) sb.deleteCharAt(p);
            else if (u == 3) sb.insert(p, r.nextBoolean() ? '=' : c.alphabet.charAt(r.nextInt(c.alphabet.length())));
            else if (u == 4) { int last = sb.indexOf("="); last = (last < 0 ? sb.length() : last) - 1; if (last >= 0) sb.setCharAt(last, c.alphabet.charAt(r.nextInt(c.alphabet.length()))); }
            else sb.append(r.nextBoolean() ? "=" : s.isEmpty() ? "A" : s.substring(0, Math.min(s.length(), c.blockChars)));
        }
        return sb.toString();
    }
    static PrintWriter dump;
    static String hex(byte[] x) { return HexFormat.of().formatHex(x); }
    // returns {vector failures, encode disagreements, round-trip failures, strict decisions wrong, MIME disagreements}
    static long[] check(boolean print) {
        long[] bad = new long[5];
        Map<String, Codec> byRfc = Map.of("BASE64", CODECS[0], "BASE32", CODECS[3], "BASE32-HEX", CODECS[4], "BASE16", CODECS[5]);
        int vec = 0;
        for (String line : RFC) {
            java.util.regex.Matcher f = java.util.regex.Pattern.compile("(\\S+)\\(\"(.*)\"\\) = \"(.*)\"").matcher(line); if (!f.matches()) throw new IllegalStateException(line);
            Codec c = byRfc.get(f.group(1)); String in = f.group(2), want = f.group(3);
            String got = c.encode(in.getBytes(StandardCharsets.US_ASCII)); boolean ok = got.equals(want);
            try { ok &= new String(c.decode(want), StandardCharsets.US_ASCII).equals(in); } catch (IllegalArgumentException e) { ok = false; }
            if (!ok) bad[0]++; vec++;
        }
        Random r = new Random(118); int pairs = 0, strict = 0, valid = 0, mimeN = 0;
        for (int i = 0; i < 30_000; i++) {
            byte[] x = new byte[r.nextInt(i % 10 == 0 ? 200 : 24)]; r.nextBytes(x);
            for (Codec c : CODECS) {
                String e = c.encode(x); pairs++;
                if (!e.equals(jdk(c, x)) || !e.equals(enc2(c, x))) bad[1]++;
                try { if (!Arrays.equals(c.decode(e), x)) bad[2]++; } catch (IllegalArgumentException ex) { bad[2]++; }
                String m = mutate(r, c, i % 3 == 0 ? e.toLowerCase() : e); boolean mine; strict++;
                try { c.decode(m); mine = true; } catch (IllegalArgumentException ex) { mine = false; }
                boolean want = truthValid(c, m); if (want) valid++; if (mine != want) bad[3]++;
                if (dump != null) dump.println(c.name + " " + hex(x) + " " + e + " " + m.replace("\n", "\\n").replace(" ", "\\s") + " " + (mine ? 1 : 0));
            }
            String mm = mime(x); mimeN++;
            if (!mm.equals(Base64.getMimeEncoder().encodeToString(x))) bad[4]++;
            try { if (!Arrays.equals(mimeDecode(mm), x)) bad[4]++; } catch (IllegalArgumentException ex) { bad[4]++; }
        }
        if (print) {
            System.out.printf("RFC 4648 section 10 vectors: %d checked (encode and decode back)%n", vec);
            System.out.printf("random: %,d (codec, bytes) pairs encoded (6 codecs x 30,000 arrays of 0-199 bytes), %,d mutated strings decoded strictly (%,d valid by the truth), %,d MIME texts%n", pairs, strict, valid, mimeN);
        }
        return bad;
    }
    static List<String> RFC;
    // the 28 test vectors of RFC 4648 section 10, cut out of the RFC text by a script (rfc_vectors.txt), not typed by hand
    static final String RFC_TEXT = """
        BASE64("") = ""
        BASE64("f") = "Zg=="
        BASE64("fo") = "Zm8="
        BASE64("foo") = "Zm9v"
        BASE64("foob") = "Zm9vYg=="
        BASE64("fooba") = "Zm9vYmE="
        BASE64("foobar") = "Zm9vYmFy"
        BASE32("") = ""
        BASE32("f") = "MY======"
        BASE32("fo") = "MZXQ===="
        BASE32("foo") = "MZXW6==="
        BASE32("foob") = "MZXW6YQ="
        BASE32("fooba") = "MZXW6YTB"
        BASE32("foobar") = "MZXW6YTBOI======"
        BASE32-HEX("") = ""
        BASE32-HEX("f") = "CO======"
        BASE32-HEX("fo") = "CPNG===="
        BASE32-HEX("foo") = "CPNMU==="
        BASE32-HEX("foob") = "CPNMUOG="
        BASE32-HEX("fooba") = "CPNMUOJ1"
        BASE32-HEX("foobar") = "CPNMUOJ1E8======"
        BASE16("") = ""
        BASE16("f") = "66"
        BASE16("fo") = "666F"
        BASE16("foo") = "666F6F"
        BASE16("foob") = "666F6F62"
        BASE16("fooba") = "666F6F6261"
        BASE16("foobar") = "666F6F626172"
        """;
    static String text(byte[] x) { StringBuilder sb = new StringBuilder("\""); for (byte v : x) { int u = v & 0xFF; sb.append(u >= 32 && u < 127 ? String.valueOf((char) u) : String.format("\\x%02X", u)); } return sb.append('"').toString(); }
    static String show(Codec c, String s) { try { return text(c.decode(s)); } catch (IllegalArgumentException e) { return "rejected (" + e.getMessage() + ")"; } }
    static String showJdk(String s) { try { return text(Base64.getDecoder().decode(s)); } catch (IllegalArgumentException e) { return "throws (" + e.getMessage() + ")"; } }
    public static void main(String[] args) throws IOException {
        RFC = RFC_TEXT.lines().toList();
        System.out.println("== the bits of \"Man\", 3 bytes -> 4 characters ==");
        byte[] man = "Man".getBytes(StandardCharsets.US_ASCII); StringBuilder b = new StringBuilder();
        for (byte x : man) b.append(String.format("%8s", Integer.toBinaryString(x & 0xFF)).replace(' ', '0'));
        String bits = b.toString(); StringBuilder g = new StringBuilder();
        for (int i = 0; i < 24; i += 6) { int v = Integer.parseInt(bits.substring(i, i + 6), 2); g.append(bits, i, i + 6).append('=').append(v).append("->").append(B64.charAt(v)).append("  "); }
        System.out.println("  " + bits + "\n  " + g.toString().trim());
        System.out.println("== the RFC's vectors, every codec ==");
        for (String s : new String[]{"", "f", "fo", "foo", "foob", "fooba", "foobar"}) {
            StringBuilder sb = new StringBuilder(String.format("  %-9s", "\"" + s + "\"")); for (Codec c : CODECS) { String e = c.encode(s.getBytes(StandardCharsets.US_ASCII)); sb.append(String.format(" %-17s", e.isEmpty() ? "(empty)" : e)); }
            System.out.println(sb);
        }
        System.out.println("  (columns: " + String.join(", ", Arrays.stream(CODECS).map(c -> c.name).toList()) + ")");
        System.out.println("== a negative byte: 0xFB 0xFF -> base64 ==");
        System.out.println("  correct: " + CODECS[0].encode(new byte[]{(byte) 0xFB, (byte) 0xFF}) + " (url: " + CODECS[1].encode(new byte[]{(byte) 0xFB, (byte) 0xFF}) + "); JDK: " + Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFB, (byte) 0xFF}));
        System.out.println("== strict decoding, against java.util.Base64's basic decoder ==");
        for (String s : new String[]{"Zm9v", "Zg==", "Zg", "Zh==", "Zg=", "Z===", "Zm9vY", "Zg==Zg==", "Zm9v====", "Zm-_", "Zm9v\r\nYmFy", "zm9v"})
            System.out.printf("  %-14s mine: %-46s JDK: %s%n", "\"" + s.replace("\r\n", "\\r\\n") + "\"", show(CODECS[0], s), showJdk(s));
        System.out.println("  base64url \"-_8=\" -> " + show(CODECS[1], "-_8=") + ", base64url \"+/8=\" -> " + show(CODECS[1], "+/8=") + ", unpadded \"Zg\" -> " + show(CODECS[2], "Zg") + ", unpadded \"Zg==\" -> " + show(CODECS[2], "Zg=="));
        System.out.println("  base32 \"MY======\" -> " + show(CODECS[3], "MY======") + ", \"MZ======\" -> " + show(CODECS[3], "MZ======") + ", \"M=======\" -> " + show(CODECS[3], "M=======") + ", \"my======\" -> " + show(CODECS[3], "my======"));
        System.out.println("  base16 \"666F\" -> " + show(CODECS[5], "666F") + ", \"666f\" -> " + show(CODECS[5], "666f") + ", \"666\" -> " + show(CODECS[5], "666"));
        System.out.println("== MIME: 76 characters a line, CRLF between lines, none at the end ==");
        byte[] sixty = new byte[60]; for (int i = 0; i < 60; i++) sixty[i] = (byte) i; String m = mime(sixty);
        System.out.println("  60 bytes -> " + m.length() + " characters: lines of " + Arrays.toString(Arrays.stream(m.split("\r\n")).mapToInt(String::length).toArray()) + "; same as Base64.getMimeEncoder(): " + m.equals(Base64.getMimeEncoder().encodeToString(sixty)));
        String[] names = {"vector failures", "encode disagreements", "round-trip failures", "strict decisions wrong", "MIME disagreements"};
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        long[] r = check(true); if (dump != null) { dump.close(); dump = null; }
        StringBuilder sb = new StringBuilder("checks:"); for (int i = 0; i < r.length; i++) sb.append(i == 0 ? " " : ", ").append(names[i]).append(' ').append(r[i]);
        System.out.println(sb);
        System.out.println("== planted bugs (only the checks that failed) ==");
        int caught = 0;
        for (Bug bg : Bug.values()) {
            if (bg == Bug.NONE) continue; BUG = bg; long[] q = check(false); StringBuilder p = new StringBuilder();
            for (int i = 0; i < q.length; i++) if (q[i] != 0) p.append(p.length() > 0 ? ", " : "").append(names[i]).append(' ').append(String.format("%,d", q[i]));
            if (p.length() > 0) caught++; System.out.println("  " + bg + ": " + (p.length() > 0 ? p : "nothing"));
        }
        BUG = Bug.NONE; System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== the bits of "Man", 3 bytes -> 4 characters ==
  010011010110000101101110
  010011=19->T  010110=22->W  000101=5->F  101110=46->u
== the RFC's vectors, every codec ==
  ""        (empty)           (empty)           (empty)           (empty)           (empty)           (empty)          
  "f"       Zg==              Zg==              Zg                MY======          CO======          66               
  "fo"      Zm8=              Zm8=              Zm8               MZXQ====          CPNG====          666F             
  "foo"     Zm9v              Zm9v              Zm9v              MZXW6===          CPNMU===          666F6F           
  "foob"    Zm9vYg==          Zm9vYg==          Zm9vYg            MZXW6YQ=          CPNMUOG=          666F6F62         
  "fooba"   Zm9vYmE=          Zm9vYmE=          Zm9vYmE           MZXW6YTB          CPNMUOJ1          666F6F6261       
  "foobar"  Zm9vYmFy          Zm9vYmFy          Zm9vYmFy          MZXW6YTBOI======  CPNMUOJ1E8======  666F6F626172     
  (columns: base64, base64url, base64url-nopad, base32, base32hex, base16)
== a negative byte: 0xFB 0xFF -> base64 ==
  correct: +/8= (url: -_8=); JDK: +/8=
== strict decoding, against java.util.Base64's basic decoder ==
  "Zm9v"         mine: "foo"                                          JDK: "foo"
  "Zg=="         mine: "f"                                            JDK: "f"
  "Zg"           mine: rejected (length 2 is not a multiple of 4)     JDK: "f"
  "Zh=="         mine: rejected (pad bits are not zero)               JDK: "f"
  "Zg="          mine: rejected (length 3 is not a multiple of 4)     JDK: throws (Input byte array has wrong 4-byte ending unit)
  "Z==="         mine: rejected (1 character can't end a block)       JDK: throws (Last unit does not have enough valid bits)
  "Zm9vY"        mine: rejected (length 5 is not a multiple of 4)     JDK: throws (Last unit does not have enough valid bits)
  "Zg==Zg=="     mine: rejected (data after padding at 4)             JDK: throws (Input byte array has incorrect ending byte at 4)
  "Zm9v===="     mine: rejected (a whole block of padding)            JDK: throws (Input byte array has wrong 4-byte ending unit)
  "Zm-_"         mine: rejected ('-' at 2 is not in the alphabet)     JDK: throws (Illegal base64 character 2d)
  "Zm9v\r\nYmFy" mine: rejected (length 10 is not a multiple of 4)    JDK: throws (Illegal base64 character d)
  "zm9v"         mine: "\xCEoo"                                       JDK: "\xCEoo"
  base64url "-_8=" -> "\xFB\xFF", base64url "+/8=" -> rejected ('+' at 0 is not in the alphabet), unpadded "Zg" -> "f", unpadded "Zg==" -> rejected ('=' at 2 is not in the alphabet)
  base32 "MY======" -> "f", "MZ======" -> rejected (pad bits are not zero), "M=======" -> rejected (1 character can't end a block), "my======" -> rejected ('m' at 0 is not in the alphabet)
  base16 "666F" -> "fo", "666f" -> rejected ('f' at 3 is not in the alphabet), "666" -> rejected (1 character can't end a block)
== MIME: 76 characters a line, CRLF between lines, none at the end ==
  60 bytes -> 82 characters: lines of [76, 4]; same as Base64.getMimeEncoder(): true
RFC 4648 section 10 vectors: 28 checked (encode and decode back)
random: 180,000 (codec, bytes) pairs encoded (6 codecs x 30,000 arrays of 0-199 bytes), 180,000 mutated strings decoded strictly (37,722 valid by the truth), 30,000 MIME texts
checks: vector failures 0, encode disagreements 0, round-trip failures 0, strict decisions wrong 0, MIME disagreements 0
== planted bugs (only the checks that failed) ==
  SIGNED_BYTE: encode disagreements 128,356, round-trip failures 128,356, MIME disagreements 51,124
  LAST_CHAR_UNSHIFTED: vector failures 14, encode disagreements 87,468, round-trip failures 87,468, MIME disagreements 33,860
  B32_PADS_LIKE_B64: vector failures 6, encode disagreements 25,042, round-trip failures 25,042
  NO_PAD_BITS_CHECK: strict decisions wrong 17,700
  DATA_AFTER_PAD: strict decisions wrong 6,590
  DANGLING_CHAR: strict decisions wrong 858
  URL_ACCEPTS_PLUS_SLASH: strict decisions wrong 1,080
  LOWERCASE_ACCEPTED: strict decisions wrong 7,603
  MIME_WRAP_64: MIME disagreements 2,312
  MIME_TRAILING_CRLF: MIME disagreements 28,880
caught 10 of 10
```

**Reading the output:**
- **"Man":** `01001101 01100001 01101110` cut into 6-bit pieces `19 22 5 46` → `T W F u`.
- **The vectors:** every column matches the RFC's section 10 (the lab checks all 28), and the unpadded Base64url column is the padded one without `=`.
- **A negative byte:** `0xFB 0xFF` → `+/8=` (Base64) and `-_8=` (Base64url), the same as the JDK; these are the two letters that differ between the alphabets.
- **Strict against `java.util.Base64`:** the JDK's basic decoder **accepts** `Zg` (no padding) and `Zh==` (non-zero pad bits) and returns `f` for both; mine rejects both, so only `Zg==` means `f`. Both reject `Zg=`, `Z===`, `Zm9vY`, `Zg==Zg==`, `Zm9v====`, `-_` in plain Base64 and a line break. Both accept `zm9v` (lower case is a different, valid Base64 text: `\xCEoo`).
- **Base32 and Base16:** `MZ======` has a non-zero pad bit; `M=======` is a lone character; `my======` and `666f` are lower case (rejected by this strict decoder); `666` is half a byte.
- **MIME:** 60 bytes → 80 Base64 characters (82 with the CRLF) → one line of 76, CRLF, a line of 4; identical to `Base64.getMimeEncoder()`.
- **Random:** 180,000 encodings, 180,000 damaged strings (37,722 of them still valid by the truth) and 30,000 MIME texts: **0** failures everywhere.
- **The bugs:** encoding bugs show up as disagreements and round-trip failures; decoding bugs only as wrong strict decisions (between 858 for `DANGLING_CHAR` and 17,700 for `NO_PAD_BITS_CHECK`); MIME bugs only in the MIME check. Every check catches at least one bug, and every bug fails at least one check.

**The independent check, `xcheck.py`:**

```python
# Independent check of B64Lab's dump with Python's base64 and binascii: every encoding, and every strict decision
import base64, binascii, sys
def dec(codec, m, fold=False):
    if codec == 'base64': return binascii.a2b_base64(m.encode(), strict_mode=True)
    if codec == 'base64url':
        if '+' in m or '/' in m: raise ValueError('not url')
        return binascii.a2b_base64(m.translate(str.maketrans('-_', '+/')).encode(), strict_mode=True)
    if codec == 'base64url-nopad':
        if '=' in m or '+' in m or '/' in m: raise ValueError('not url, or padded')
        return binascii.a2b_base64((m + '=' * (-len(m) % 4)).translate(str.maketrans('-_', '+/')).encode(), strict_mode=True)
    if codec == 'base32': return base64.b32decode(m, casefold=fold)
    if codec == 'base32hex': return base64.b32hexdecode(m, casefold=fold)
    return base64.b16decode(m, casefold=fold)
ENC = {'base64': base64.b64encode, 'base64url': base64.urlsafe_b64encode, 'base64url-nopad': lambda x: base64.urlsafe_b64encode(x).rstrip(b'='),
       'base32': base64.b32encode, 'base32hex': base64.b32hexencode, 'base16': base64.b16encode}
def valid(codec, m, canonical=True, fold=False):
    if not m.isascii(): return False
    try: x = dec(codec, m, fold)
    except (binascii.Error, ValueError): return False
    return ENC[codec](x).decode() == m if canonical else True
n = bad_e = bad_s = 0; per = {}; loose = fold = 0
for line in open(sys.argv[1]):
    codec, hx, e, m, mine = line.rstrip('\n').split(' ')
    m = m.replace('\\n', '\n').replace('\\s', ' '); x = bytes.fromhex(hx); n += 1
    if ENC[codec](x).decode() != e: bad_e += 1
    v = valid(codec, m); per.setdefault(codec, [0, 0]); per[codec][0] += 1; per[codec][1] += v
    if v != (mine == '1'): bad_s += 1
    if valid(codec, m, canonical=False) != v: loose += 1
    if codec in ('base32', 'base32hex', 'base16') and valid(codec, m, canonical=False, fold=True) != valid(codec, m, canonical=False): fold += 1
print(f'{n:,} lines: encodings differing {bad_e}; strict decisions differing {bad_s}')
for c, (k, v) in per.items(): print(f'  {c}: {k:,} mutated strings, {v:,} valid')
print(f'  [if "decodes without an error" were enough (no canonical check)] decisions differing: {loose:,}')
print(f'  [if base32/base16 folded lower case to upper (casefold=True)] decisions differing: {fold:,}')
```

Output on the dump of the same run:

```text
180,000 lines: encodings differing 0; strict decisions differing 0
  base64: 30,000 mutated strings, 6,902 valid
  base64url: 30,000 mutated strings, 7,008 valid
  base64url-nopad: 30,000 mutated strings, 9,524 valid
  base32: 30,000 mutated strings, 3,474 valid
  base32hex: 30,000 mutated strings, 3,522 valid
  base16: 30,000 mutated strings, 7,292 valid
  [if "decodes without an error" were enough (no canonical check)] decisions differing: 17,700
  [if base32/base16 folded lower case to upper (casefold=True)] decisions differing: 9,419
```

## 8. How the built-in pieces work inside
- **`java.util.Base64.Encoder`** (from memory of the JDK source, not read on the box): it holds a `char[64]` table (`toBase64` or `toBase64URL`), works out the output length first (`4 × ceil(n / 3)`, or less without padding), fills a `byte[]` in one pass of whole 3-byte groups, then writes the last 1 or 2 bytes with padding. Its inner loop over whole groups is a HotSpot **intrinsic** on common CPUs (vector instructions), which is part of why it is several times faster than my loop (section 10). The output length up front plus a `byte[]` instead of a `StringBuilder` is the other part.
- **`java.util.Base64.Decoder`** (from memory): a 256-entry `int` table with −1 for "not in the alphabet" and −2 for `=`; it decodes 4 characters at a time. What the lab **showed on the box**: the basic decoder accepts missing padding (`Zg`) and ignores non-zero pad bits (`Zh==` → `f`), but rejects a wrong amount of padding, data after padding, a lone final character and any non-alphabet character, with messages like `Last unit does not have enough valid bits` and `Illegal base64 character 2d`.
- **`Base64.getMimeEncoder()` / `getMimeDecoder()`:** 76-character lines with CRLF and none at the end (shown on the box); the MIME decoder skips characters outside the alphabet (from memory).
- **`HexFormat`** (Java 17+): `formatHex` writes two hex digits per byte (lower case by default; `withUpperCase()` for RFC 4648 style); `parseHex` accepts both cases (from memory; the lab's truth gives the same answer either way, because it re-encodes in upper case and compares).
- **`StringBuilder.append(char)`:** amortised O(1) with a growing array; fine, but a pre-sized `char[]` or `byte[]` saves the growing and the bounds checks.
- **`ByteArrayOutputStream.write(int)`:** keeps the low 8 bits; its methods are `synchronized` (from memory), which costs a little per byte in my decoder.
- **Complexity:** both directions O(n) time; output is `4 × ceil(n / 3)` characters for Base64 (+33%), `8 × ceil(n / 5)` for Base32 (+60%), `2n` for Base16 (+100%); O(1) extra space besides the output.

## 9. Dry run
`encode("fo")` in Base64 (`f` = 0x66 = `01100110`, `o` = 0x6F = `01101111`):

| Step | Byte in | `buf` (low `n` bits) | `n` | Written |
|---|---|---|---|---|
| 1 | `f` | `01100110` | 8 → 2 after writing | `011001` = 25 → `Z` |
| 2 | `o` | `10` + `01101111` = `1001101111` | 10 → 4 after writing | `100110` = 38 → `m` |
| 3 | end | `1111` | 4 | `1111` shifted left 2 = `111100` = 60 → `8` |
| 4 | pad | | | length 3 → one `=` → `Zm8=` |

`decode("Zm9=")` (strict): length 4 ✓; one `=` at the end ✓; 3 data characters carry 18 bits → 2 bytes ✓; `Z` 25, `m` 38, `9` 61 → bits `011001 100110 111101` → bytes `01100110` (`f`), `01101111` (`o`), leftover `01` ≠ 0 → **rejected, pad bits are not zero**. `Zm8=` is the only text for `fo`.

## 10. Sizes and speed, measured
```java
import java.util.*;
// 1 MiB of random bytes through base64, timed: my bit-buffer codec, my block codec, and java.util.Base64 (best of 5 rounds after a warm-up)
public class B64Timed {
    interface Job { Object run(); }
    static long best(Job j) {
        long b = Long.MAX_VALUE; Object sink = null;
        for (int round = 0; round < 8; round++) { long t0 = System.nanoTime(); sink = j.run(); long el = System.nanoTime() - t0; if (round >= 3) b = Math.min(b, el); }
        if (sink == null) throw new AssertionError(); return b / 1000;
    }
    public static void main(String[] args) {
        byte[] x = new byte[1 << 20]; new Random(118).nextBytes(x);
        B64Lab.Codec c = B64Lab.CODECS[0]; String e = c.encode(x);
        System.out.println("same text from all three: " + (e.equals(B64Lab.enc2(c, x)) && e.equals(Base64.getEncoder().encodeToString(x))) + "; decodes back: " + Arrays.equals(c.decode(e), x));
        long a = best(() -> c.encode(x)), b = best(() -> B64Lab.enc2(c, x)), j = best(() -> Base64.getEncoder().encodeToString(x));
        long d = best(() -> c.decode(e)), k = best(() -> Base64.getDecoder().decode(e));
        System.out.printf("encode 1 MiB: bit buffer %,d us, blocks in a long %,d us, java.util.Base64 %,d us (%.1fx faster than my bit buffer)%n", a, b, j, a / (double) j);
        System.out.printf("decode strictly: mine %,d us, java.util.Base64 %,d us (%.1fx)%n", d, k, d / (double) k);
        B64Lab.Codec h = B64Lab.CODECS[5];
        long hx = best(() -> h.encode(x)), hj = best(() -> HexFormat.of().withUpperCase().formatHex(x));
        System.out.printf("base16 1 MiB: mine %,d us, HexFormat %,d us%n", hx, hj);
    }
}
```

Real output (JDK 21):

```text
same text from all three: true; decodes back: true
encode 1 MiB: bit buffer 9,079 us, blocks in a long 7,710 us, java.util.Base64 1,161 us (7.8x faster than my bit buffer)
decode strictly: mine 3,961 us, java.util.Base64 903 us (4.4x)
base16 1 MiB: mine 8,825 us, HexFormat 1,146 us
```

**Reading the output (ranges over 7 runs: 6 before the build and the one pasted):**
- **Encode 1 MiB:** my bit buffer 7,848–9,079 µs, my block codec 6,919–7,710 µs, `java.util.Base64` 1,051–1,161 µs: the JDK is **7.3–7.8×** faster than my clear loop.
- **Decode strictly:** mine 3,661–4,044 µs, the JDK 823–986 µs (3.8–4.6×), even though mine checks more.
- **Base16:** mine 8,122–8,825 µs, `HexFormat` 966–1,197 µs.
- **Why mine is slower, and how to fix it:** write into a pre-sized `byte[]` (the length is known: `4 × ceil(n / 3)`), handle whole 3-byte groups in one step with no inner `while`, use a `byte[]` alphabet, and build the `String` once with `ISO_8859_1`. Or just use `java.util.Base64` for Base64 and `HexFormat` for hex, and keep a hand-written codec for Base32, strict rules, or alphabets the JDK lacks.
- **Sizes:** 1 MiB of bytes becomes 1,398,104 Base64 characters (+33%), 1,677,728 Base32 (+60%), 2,097,152 hex (+100%); with MIME, 2 more bytes per 76 characters (+2.6%).

## 11. Extensibility: likely follow-ups
- **Streaming:** keep `buf` and `n` between calls, so a 2 GB file can be encoded in 64 KB pieces; `flush()` writes the last character and padding.
- **A lenient mode:** a flag set (`allowMissingPadding`, `ignoreNonAlphabet`, `allowNonZeroPadBits`, `caseInsensitive`), each one rule skipped; the strict path stays the default.
- **Other alphabets:** Crockford's Base32 (no I, L, O, U; case-insensitive), z-base-32, or a custom 64-letter alphabet: only a new `Codec` line, if the bits per character divide nicely.
- **Base58 (Bitcoin) is different:** 58 is not a power of two, so it can't be a bit cut; it is a base conversion of the whole number (O(n²)).
- **Constant-time decoding** for secrets (PEM private keys): table lookups indexed by secret data can leak through cache timing; some libraries decode with arithmetic instead (from memory).

## 12. Common mistakes
1. **No `& 0xFF`** on bytes (`SIGNED_BYTE`).
2. **Writing the leftover bits at the bottom** of the last character (`LAST_CHAR_UNSHIFTED`).
3. **Base32 padded to a multiple of 4** (`B32_PADS_LIKE_B64`).
4. **Not checking pad bits** (`NO_PAD_BITS_CHECK`): many texts per byte string; signatures over the text break.
5. **Stopping at the first `=`** and ignoring the rest (`DATA_AFTER_PAD`).
6. **Accepting a lone last character** that carries no byte (`DANGLING_CHAR`).
7. **Mixing the alphabets:** `+/` in Base64url (`URL_ACCEPTS_PLUS_SLASH`), or lower case where the alphabet is upper case (`LOWERCASE_ACCEPTED`).
8. **MIME at 64 characters** (that's PEM, from memory) (`MIME_WRAP_64`), or a CRLF at the end (`MIME_TRAILING_CRLF`).
9. **Treating Base64 as encryption,** or putting standard Base64 into a URL (`+` becomes a space in form encoding, `/` splits the path).
10. **Comparing encodings to decide "same data"** without canonical text on both sides.

## 13. Every-corner checklist
- [ ] Empty input → empty text, and empty text → empty bytes.
- [ ] 1, 2, 3 bytes (Base64) and 1–5 bytes (Base32): the padding table 2/1/0 and 6/4/3/1/0.
- [ ] Bytes ≥ 0x80 (masked); all-zero and all-0xFF arrays.
- [ ] The last character's pad bits zero on encode, checked on decode.
- [ ] Length not a multiple of the block; `=` in the middle; a whole block of `=`; a lone last character.
- [ ] Characters outside the alphabet, including the other Base64 alphabet, lower case, spaces and line breaks.
- [ ] Unpadded variant: `=` rejected, remainders 2 and 3 accepted.
- [ ] MIME: exactly 76 per line, CRLF between, none at the end; decode skips them.
- [ ] Tests: the RFC's vectors, a second implementation, the JDK, round trips, damaged strings against a round-trip truth.

## 14. Interview questions with answers
1. **Why is Base64 4/3 the size?** Each character carries 6 bits; 3 bytes = 24 bits = 4 characters.
2. **What is the padding for, and can you drop it?** It makes the length a multiple of 4 so blocks can be found and texts concatenated; the decoder can work out the missing bytes from the length, so JWT and Base64url often drop it.
3. **What are pad bits, and why check them?** The unused low bits of the last character; if not checked, `Zg==` and `Zh==` both mean `f`, so the same data has several texts and text comparisons (signatures, caches) fail.
4. **Base64 vs Base64url?** Same except `+/` → `-_`; url-safe and filename-safe; usually unpadded in JWT.
5. **Why Base32 at all?** Only upper-case letters and digits 2–7, no look-alikes like 0/O and 1/l: good for humans typing (TOTP secrets, from memory) and case-insensitive systems.
6. **What does `java.util.Base64.getDecoder()` accept that a strict decoder doesn't?** Missing padding and non-zero pad bits (shown in section 7).
7. **Why `& 0xFF`?** Java bytes are signed; widening sign-extends, and the extra 1-bits corrupt the buffer.
8. **How do you decode strictly in one line of logic?** Decode leniently, re-encode, and require the same text.
9. **What does MIME add?** Lines of at most 76 characters with CRLF; decoders skip the line breaks.
10. **How fast can it be?** About 1 GB a second in the JDK (section 10: about 1 ms a MiB); hand loops are several times slower unless they write to pre-sized arrays.

## 15. Scenario-based questions
1. **"Our JWT verifies in Node but not in Java."** One side pads or uses `+/`; Base64url without padding is the JWT form. Decode with the URL decoder; compare bytes, not texts.
2. **"Two different strings decode to the same image, and our cache stores it twice."** Non-canonical inputs (pad bits, missing padding). Canonicalise (decode then re-encode) before using text as a key, or reject non-canonical input.
3. **"Customer emails arrive with broken attachments."** Lines longer than 76, or LF instead of CRLF; use the MIME encoder.
4. **"A user typed a TOTP secret in lower case and it was rejected."** For human-typed Base32, fold to upper case and strip spaces before strict decoding.
5. **"An id in a URL sometimes 404s."** It's standard Base64 with `/` and `+`; switch to Base64url.
6. **"Hex hashes from two systems don't match."** One uses lower case; compare bytes, or pick one case everywhere.

## 16. Quick revision
- Bits in a row, cut by 6 / 5 / 4, look up in the alphabet; mask bytes with `& 0xFF`.
- Blocks: 3→4, 5→8, 1→2; padding 2/1 (Base64), 6/4/3/1 (Base32), none (Base16).
- Last character: leftover bits at the top, zeros below; strict decoders check them.
- Strict: length, padding only at the end and less than a block, no lone character, alphabet only, zero pad bits.
- Base64url = `-_`, often unpadded; MIME = 76 + CRLF; `java.util.Base64` forgives missing padding and pad bits.
- Test: RFC vectors, a second codec, the JDK, round trips, damaged strings vs "canonical encoding of what it decodes to".
