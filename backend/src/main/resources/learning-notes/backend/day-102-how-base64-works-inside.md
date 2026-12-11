# Backend Day 102: How Base64 Works Inside (`java.util.Base64` turns every 3 bytes into 4 characters from a 64-letter alphabet. It comes in three flavours: basic (RFC 4648), URL-safe (`-` and `_` instead of `+` and `/`) and MIME (RFC 2045: lines of at most 76 characters joined by CRLF). Each encoder works out the output size first, fills the array, then trims it. Each decoder looks bytes up in a 256-entry table where -1 means "not in the alphabet" and -2 means "`=`", and follows a few strict rules about padding. Here it is rebuilt from the JDK's bytecode and checked against the real classes, plus a surprise: the JIT-compiled decoder can word its error message differently from the interpreted one.)

**Goal:**
- Know the 3-to-4 mapping well enough to encode `"Man"` by hand, and know why the output is 4 × ⌈n/3⌉ characters, about 33% more than the input.
- Know the three encoders and three decoders and how they differ: alphabet, padding, line breaks, and what each decoder does with a character outside its alphabet. Basic and URL throw; MIME skips it.
- Know the decoder's exact padding rules: `=` is allowed only as the 3rd and 4th characters of the last group. A missing `=` is fine. A lone character in the last group is an error. Anything after the padding is an error, except that MIME skips non-alphabet bytes there.
- Know the costs and traps: `encodeToString` makes an extra copy; the URL decoder rejects `+` and `/`; the basic decoder rejects line breaks; non-canonical input such as `"TWF="` decodes without complaint; and error messages are not a stable API.
- Ready for: "How does Base64 work?", "Why is Base64 33% bigger?", "What's the difference between basic, URL-safe and MIME?", "What is the padding for, and can you drop it?", "Is Base64 encryption?", "Why does my JWT fail to decode with `Base64.getDecoder()`?".

**Run:** `javac BaseLab.java && java -XX:+UnlockDiagnosticVMOptions -XX:-UseBASE64Intrinsics BaseLab` on JDK 21 takes about 3 s. It covers the mapping, sizes, MIME lines, a table of what each decoder accepts, round trips, 3,000 random cases against the real classes, and 9 planted bugs. The flag is explained below; without it the program still runs, but it compares only exception classes, not messages. The timed part is `javac BaseTimed.java && java BaseTimed` and takes about 5 s.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs with AVX2 and AVX-512 and may be shared with other programs. The JDK source isn't on the box, so I read `java.util.Base64`, `Base64$Encoder` and `Base64$Decoder` with `javap -p -constants` (fields: `newline`, `linemax`, `isURL`, `doPadding`, `MIMELINEMAX = 76`, `isMIME`, the `fromBase64` tables) and `javap -c -p` (the bytecode of `encodedOutLength`, `encode0`, `encodeBlock`, `getMimeEncoder(int, byte[])`, `decodedOutLength`, `decodeBlock`, `decode0` and the static initialiser). The rebuild follows that bytecode line by line.
- `BaseLab`, run with the flag, printed the same output on 6 runs (md5 `ffecbb5f`), and the pasted output is a 7th run.
- **The checks, with the real classes as the reference:**
  - **Section 4:** 22 hand-picked inputs through all three real decoders and the rebuild. The outcome is the bytes, or the exception class and message, and the rebuild must agree on all 66.
  - **Section 7:** 3,000 random cases (seeds 102,000 to 104,999, spread by multiplying by a large odd constant). Each case has two parts:
    - A random encoder configuration (basic, URL, MIME, or `getMimeEncoder` with a random line length from -2 to 43 and one of 9 separators, some illegal, each with or without padding) encodes random bytes. Some of the byte arrays are full of `0xff` and `0xfb`, to hit `+`, `/`, `-` and `_`.
    - A real encoding, damaged by 0 to 3 random edits (junk characters, deletions, extra or misplaced `=`, CRLFs), goes through all three decoders in both worlds.
  - **9 planted bugs** in the rebuild must each change at least one case. A tenth, a size bug that can't be seen from outside, is shown separately.
- `BaseTimed`'s numbers are ranges over 7 runs (6 before the build plus the one pasted). Each is the best of 3 or 5 after a warm-up. The sizes and round-trip checks it prints are the same on every run.
- **What I changed after a run:**
  - **The first full run hung.** A planted bug I first wrote, `LINEMAX_NO_ROUND` (keep `linemax` as given instead of rounding it down to a multiple of 4), made the bytes-per-line value 0 for line lengths 1 to 3, so `encode0`'s loop never advanced. I replaced it with `LINEMAX_ROUND_UP`.
  - **The real classes disagreed with themselves.** The first comparison found 8 (later 4) decoder cases where the rebuild and the real class threw the same `IllegalArgumentException` with different messages. On one of them (in `BaseTimed`), the real decoder gives "incorrect ending byte at 60" on the first call and "wrong 4-byte ending unit" after 200,000 calls. With `-Xint` (interpreter only) or `-XX:-UseBASE64Intrinsics`, it gives the first message every time.
    - So the JIT replaces the Java fast path with its own machine code (an "intrinsic"), and on malformed input that code stops at a different place. The input is rejected either way; only the message changes.
    - **What the lab does about it:** it compares bytes and exception classes always. It compares messages only when the intrinsic is off, which is why the run command has the flag. With default flags, 3 runs gave "0 differ" on bytes and classes.
    - I'm describing the behaviour I measured, not the intrinsic's code, which I haven't read.
  - **One planted bug couldn't be seen.** `NOPAD_STILL_PADS` (size the array as if padding were on) changed 0 cases, because `encode()` trims the array to the bytes written. I kept it as a demonstration and added `PAD_AFTER_FULL_GROUP` to the list.
  - **Small fixes:**
    - I added `+` and `\n=` to the separators, because no configuration was being refused.
    - I removed two leftover lines that did nothing.
    - I corrected a label that said 6 bytes where the code encodes 7.
  - The md5 runs came after all of these changes.
- It builds on backend Day 35 (serialization formats: where Base64 shows up), Day 39 (text encodings: bytes against characters, ISO-8859-1), Day 43 (applied cryptography: Base64 is not encryption) and Day 24 (JWTs, which use the URL-safe alphabet without padding).

---

## 1. Simple explanation
> **In one line:** Base64 writes any bytes using only 64 safe characters, 6 bits per character, so 3 bytes (24 bits) become exactly 4 characters.
>
> **Picture:** a conveyor belt of bits. The belt comes in as 8-bit boxes and leaves as 6-bit boxes, each stamped with one of 64 letters. Every 3 boxes in make 4 boxes out. If the belt ends with 1 or 2 boxes left over, you fill the gap with zeros and stamp `=` on the boxes that carry no real data.

**Why it exists:** many channels carry text, not arbitrary bytes. Email bodies, JSON strings, URLs, HTTP headers, XML and environment variables may mangle bytes such as `0x00`, `0x0A` or `0xFF`. Base64's 64 characters (A–Z, a–z, 0–9 and two more) survive almost anywhere.

**The cost:** 4 output characters for every 3 input bytes, so 33% bigger, plus line breaks for MIME. Hex is the other common text form, and it doubles the size.

**What it is not:** encryption, hashing or compression. Anyone can decode it, and it always makes the data bigger.

**Dry run: encoding "Man"**

| Step | Value |
|---|---|
| bytes | `M` = 77 = `01001101`, `a` = 97 = `01100001`, `n` = 110 = `01101110` |
| 24 bits | `010011 010110 000101 101110` |
| four 6-bit numbers | 19, 22, 5, 46 |
| alphabet lookup | `T` (19), `W` (22), `F` (5), `u` (46) |
| result | `TWFu` |

**Dry run: the leftovers.** For `"Ma"`, 16 bits are padded with two zero bits to 18, which gives 3 characters `TWE`; one `=` makes `TWE=`. For `"M"`, 8 bits are padded to 12, which gives `TQ`, and `==` makes `TQ==`. Without padding the outputs are `TWE` and `TQ`. The decoder can tell how many bytes there were from the length alone: 2 characters left means 1 byte, 3 means 2. Padding is redundant when you know where the data ends, which is why JWTs drop it.

**Dry run: decoding "TWE=" the way `decode0` does.** It keeps `bits` and `shiftto`, the bit position where the next 6 bits go, starting at 18.

| char | table value | bits after (24-bit view) | shiftto after |
|---|---|---|---|
| T | 19 | `010011 000000 000000 000000` | 12 |
| W | 22 | `010011 010110 000000 000000` | 6 |
| E | 4 | `010011 010110 000100 000000` | 0 |
| `=` | -2 | shiftto is 0 (not 6 and not 18), so this is a legal end | stop |

When the loop ends with shiftto 0, the decoder writes 2 bytes: `bits >> 16` = `M` and `bits >> 8` = `a`. Ending with shiftto 6 writes 1 byte. Ending with shiftto 12 (only one character in the last group) throws "Last unit does not have enough valid bits". Ending with 18 means the groups came out even.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Alphabet** | The 64 characters for the values 0–63. Basic (RFC 4648 §4) is `A–Z a–z 0–9 + /`. URL-safe (§5) is the same with `-` and `_` at 62 and 63, because `+` and `/` mean something in URLs and file names. |
| **Padding** | `=` characters added so the output is a multiple of 4: one when 2 bytes are left over, two when 1 is left over. `withoutPadding()` drops them. |
| **MIME (RFC 2045)** | Basic alphabet with lines of at most 76 characters joined by `\r\n`, and no line break after the last line. `getMimeEncoder(n, sep)` chooses the line length (rounded down to a multiple of 4, and no breaks at all if that leaves 0 or less) and the separator (any bytes outside the alphabet). |
| **`fromBase64` table** | `int[256]`: the value 0–63 for an alphabet byte, -2 for `=`, -1 for anything else. One table per alphabet. The input byte is masked with `& 0xff` before the lookup, so negative bytes don't index out of bounds. |
| **`shiftto`** | In `decode0`, where the next 6 bits go: 18, 12, 6, 0. Below 0 means a full group of 3 bytes is ready. Its value at the end tells how many bytes the last group holds. |
| **Fast path / slow path** | `decodeBlock` decodes whole 4-character groups while every byte is in the alphabet. `decode0`'s byte-by-byte loop handles everything else: padding, MIME junk, errors. The encoder has the same split (`encodeBlock` for whole triples, inline code for the 1 or 2 leftover bytes). |
| **Intrinsic** | Code the JIT substitutes for a Java method, here `encodeBlock` and `decodeBlock` using vector instructions. It is controlled by `-XX:UseBASE64Intrinsics` (true by default on this box). |
| **Lenient vs strict** | The basic and URL decoders are strict: a byte outside the alphabet is an error. The MIME decoder is lenient: it skips bytes outside the alphabet, but still errors on bad padding. None of the decoders check the unused low bits of the last character. |
| **Canonical encoding** | The one encoding the encoder would produce. `"TWF="` is not canonical (`"TWE="` is) but decodes to the same bytes. That matters if you compare encoded strings or use them as keys. |

**The size formulas, from the bytecode:**

| Case | Formula |
|---|---|
| padded | `4 * ((n + 2) / 3)`, computed with `addExact`/`multiplyExact`; on overflow `encode` throws `OutOfMemoryError("Encoded size is too large")` |
| unpadded | `4 * (n / 3) + (n % 3 == 0 ? 0 : n % 3 + 1)` |
| with lines | `+ (len - 1) / linemax * newline.length` |
| decoder's guess | `3 * ((len + 3) / 4) - paddings`, where `paddings` counts trailing `=` (basic/URL), or for MIME first subtracts the non-alphabet bytes and everything from the first `=` on |

Both sides allocate the guessed size, run, and `Arrays.copyOf` down if fewer bytes were written. That is why a guess that is too big is invisible from outside (see `NOPAD_STILL_PADS`), while a guess that is too small would throw `ArrayIndexOutOfBoundsException`.

## 3. The program: Base64 rebuilt and compared with the JDK
> **In one line:** the rebuild matches the real encoders and decoders on every hand-picked and random case, including the exact error messages, and every planted bug that can be seen breaks that.
>
> **Picture:** a second translator who learned from the same rulebook, checked word for word, including the way they phrase complaints about bad input.

```java
import java.util.*;
import java.nio.charset.StandardCharsets;

public class BaseLab {
    // ---------- Mini: java.util.Base64 rebuilt from the JDK 21 bytecode ----------
    static String BUG = "";
    static boolean DEBUG = false;
    static final char[] STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    static final char[] URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
    static final int[] FROM_STD = new int[256], FROM_URL = new int[256];
    static {
        Arrays.fill(FROM_STD, -1); Arrays.fill(FROM_URL, -1);
        for (int i = 0; i < 64; i++) { FROM_STD[STD[i]] = i; FROM_URL[URL[i]] = i; }
        FROM_STD['='] = -2; FROM_URL['='] = -2;                       // '=' is -2: "padding", not "illegal"
    }
    static final byte[] CRLF = {'\r', '\n'};

    static final class Enc {
        final boolean url, pad; final byte[] newline; final int linemax;
        Enc(boolean url, byte[] newline, int linemax, boolean pad) { this.url = url; this.newline = newline; this.linemax = linemax; this.pad = pad; }
        static Enc basic() { return new Enc(false, null, -1, true); }
        static Enc urlSafe() { return new Enc(true, null, -1, true); }
        static Enc mime() { return new Enc(false, CRLF, 76, true); }
        static Enc mime(int linemax, byte[] sep) {                   // Base64.getMimeEncoder(int, byte[])
            Objects.requireNonNull(sep);
            for (byte b : sep) if (FROM_STD[b & 0xff] != -1) throw new IllegalArgumentException("Illegal base64 line separator character 0x" + Integer.toString(b, 16));
            linemax = BUG.equals("LINEMAX_ROUND_UP") ? (linemax + 3) & ~3 : linemax & ~3;   // round down to a multiple of 4
            if (linemax <= 0) return basic();
            return new Enc(false, sep, linemax, true);
        }
        Enc withoutPadding() { return new Enc(url, newline, linemax, false); }
        int outLength(int n) {
            int len;
            if (pad || BUG.equals("NOPAD_STILL_PADS")) len = Math.multiplyExact(4, Math.addExact(n, 2) / 3);
            else { int r = n % 3; len = Math.addExact(Math.multiplyExact(4, n / 3), r == 0 ? 0 : r + 1); }
            if (linemax > 0) len = Math.addExact(len, (len - 1) / linemax * newline.length);
            return len;
        }
        byte[] encode(byte[] src) {
            byte[] dst = new byte[outLength(src.length)];
            int n = encode0(src, 0, src.length, dst);
            return n != dst.length ? Arrays.copyOf(dst, n) : dst;
        }
        String encodeToString(byte[] src) { return new String(encode(src), StandardCharsets.ISO_8859_1); }
        int encode0(byte[] src, int off, int end, byte[] dst) {
            char[] t = url ? URL : STD;
            int sp = off, slen = (end - off) / 3 * 3, sl = off + slen;
            if (linemax > 0 && slen > linemax / 4 * 3) slen = linemax / 4 * 3;  // bytes per full line
            int dp = 0;
            while (sp < sl) {
                int sl0 = Math.min(sp + slen, sl);
                for (int i = sp; i < sl0; i += 3) {                       // encodeBlock: 3 bytes -> 24 bits -> 4 chars
                    int bits = (src[i] & 0xff) << 16 | (src[i + 1] & 0xff) << 8 | (src[i + 2] & 0xff);
                    if (BUG.equals("NO_BYTE_MASK")) bits = src[i] << 16 | src[i + 1] << 8 | src[i + 2];
                    dst[dp++] = (byte) t[(bits >>> 18) & 0x3f]; dst[dp++] = (byte) t[(bits >>> 12) & 0x3f];
                    dst[dp++] = (byte) t[(bits >>> 6) & 0x3f]; dst[dp++] = (byte) t[bits & 0x3f];
                }
                int dlen = (sl0 - sp) / 3 * 4; sp = sl0;
                if (dlen == linemax && (sp < end || BUG.equals("NEWLINE_AT_END")))
                    for (byte b : newline) dst[dp++] = b;
            }
            if (sp < end) {                                                // 1 or 2 bytes left
                int b0 = src[sp++] & 0xff;
                dst[dp++] = (byte) t[b0 >> 2];
                if (sp == end) {
                    dst[dp++] = (byte) t[(b0 << 4) & 0x3f];
                    if (pad) { dst[dp++] = '='; dst[dp++] = '='; }
                } else {
                    int b1 = src[sp++] & 0xff;
                    dst[dp++] = (byte) t[(b0 << 4) & 0x3f | (b1 >> 4)];
                    dst[dp++] = (byte) t[(b1 << 2) & 0x3f];
                    if (pad) dst[dp++] = '=';
                }
            }
            return dp;
        }
    }

    static final class Dec {
        final boolean url, mime;
        Dec(boolean url, boolean mime) { this.url = url; this.mime = mime; }
        byte[] decode(String s) { return decode(s.getBytes(StandardCharsets.ISO_8859_1)); }
        byte[] decode(byte[] src) {
            byte[] dst = new byte[outLength(src, 0, src.length)];
            int n = decode0(src, 0, src.length, dst);
            return n != dst.length ? Arrays.copyOf(dst, n) : dst;
        }
        int outLength(byte[] src, int sp, int sl) {
            int[] base = url ? FROM_URL : FROM_STD;
            int paddings = 0, len = sl - sp;
            if (len == 0) return 0;
            if (len < 2) {
                if (mime && base[0] == -1) return 0;
                throw new IllegalArgumentException("Input byte[] should at least have 2 bytes for base64 bytes");
            }
            if (mime) {
                int n = 0;
                while (sp < sl) {
                    int b = src[sp++] & 0xff;
                    if (b == '=') { len -= (sl - sp + 1); break; }
                    if (base[b] == -1) n++;
                }
                len -= n;
            } else if (src[sl - 1] == '=') {
                paddings++;
                if (src[sl - 2] == '=') paddings++;
            }
            if (paddings == 0 && (len & 3) != 0) paddings = 4 - (len & 3);
            return 3 * (int) ((len + 3L) / 4) - paddings;
        }
        int block(byte[] src, int sp, int sl, byte[] dst, int dp) {        // decodeBlock: the fast path, whole groups only
            int[] base = url ? FROM_URL : FROM_STD;
            int sl0 = sp + ((sl - sp) & ~3), start = dp;
            while (sp < sl0) {
                int b1 = base[src[sp++] & 0xff], b2 = base[src[sp++] & 0xff], b3 = base[src[sp++] & 0xff], b4 = base[src[sp++] & 0xff];
                if ((b1 | b2 | b3 | b4) < 0) return dp - start;              // stop before the group with a non-alphabet byte
                int bits = b1 << 18 | b2 << 12 | b3 << 6 | b4;
                dst[dp++] = (byte) (bits >> 16); dst[dp++] = (byte) (bits >> 8); dst[dp++] = (byte) bits;
            }
            return dp - start;
        }
        int decode0(byte[] src, int sp, int sl, byte[] dst) {
            int[] base = url && !BUG.equals("URL_USES_STD_TABLE") ? FROM_URL : FROM_STD;
            int dp = 0, bits = 0, shiftto = 18;
            while (sp < sl) {
                if (shiftto == 18 && sp < sl - 4) {
                    int dl = block(src, sp, sl, dst, dp);
                    sp += (dl + 2) / 3 * 4; dp += dl;
                }
                if (sp >= sl) break;
                int b = src[sp++] & 0xff;
                if ((b = base[b]) < 0) {
                    if (b == -2) {
                        if (BUG.equals("ONE_PAD_OK")) { if (shiftto == 18) throw new IllegalArgumentException("Input byte array has wrong 4-byte ending unit"); if (shiftto == 6 && sp < sl && src[sp] == '=') sp++; break; }
                        if (shiftto == 6 && (sp == sl || src[sp++] != '=') || shiftto == 18 && !BUG.equals("PAD_AFTER_FULL_GROUP"))
                            throw new IllegalArgumentException("Input byte array has wrong 4-byte ending unit");
                        break;
                    }
                    if (mime) continue;
                    int c = BUG.equals("ERRMSG_UNSIGNED") ? src[sp - 1] & 0xff : src[sp - 1];
                    throw new IllegalArgumentException("Illegal base64 character " + Integer.toString(c, 16));
                }
                bits |= b << shiftto; shiftto -= 6;
                if (shiftto < 0) {
                    dst[dp++] = (byte) (bits >> 16); dst[dp++] = (byte) (bits >> 8); dst[dp++] = (byte) bits;
                    shiftto = 18; bits = 0;
                }
            }
            if (shiftto == 6) dst[dp++] = (byte) (bits >> 16);
            else if (shiftto == 0) { dst[dp++] = (byte) (bits >> 16); dst[dp++] = (byte) (bits >> 8); }
            else if (shiftto == 12 && !BUG.equals("LONE_CHAR_DROPPED")) throw new IllegalArgumentException("Last unit does not have enough valid bits");
            if (BUG.equals("NO_TAIL_CHECK")) return dp;
            while (sp < sl) {
                if (mime && base[src[sp++] & 0xff] < 0) continue;
                throw new IllegalArgumentException("Input byte array has incorrect ending byte at " + sp);
            }
            return dp;
        }
    }
    static Dec basicDec() { return new Dec(false, false); }
    static Dec urlDec() { return new Dec(true, false); }
    static Dec mimeDec() { return new Dec(false, true); }

    // ---------- helpers ----------
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }
    static String show(byte[] b) { return new String(b, StandardCharsets.ISO_8859_1).replace("\r", "\\r").replace("\n", "\\n"); }
    interface Act { byte[] get(); }
    static String outcome(Act a) {
        try { return "ok " + hex(a.get()); }
        catch (RuntimeException e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); }
    }
    static String bits(int v, int n) { String s = Integer.toBinaryString(v); while (s.length() < n) s = "0" + s; return s; }

    static Base64.Decoder realDec(int k) { return k == 0 ? Base64.getDecoder() : k == 1 ? Base64.getUrlDecoder() : Base64.getMimeDecoder(); }
    static Dec miniDec(int k) { return k == 0 ? basicDec() : k == 1 ? urlDec() : mimeDec(); }

    // one random encoder configuration, built the same way in both worlds
    static final byte[][] SEPS = {{'\r', '\n'}, {'\n'}, {' '}, {}, {'\t', '\t', '\t'}, {'#'}, {'-'}, {'+'}, {'\n', '='}};
    static Object[] encPair(Random r) {
        int k = r.nextInt(6); boolean nopad = r.nextInt(3) == 0;
        Base64.Encoder re; Enc me;
        if (k == 0) { re = Base64.getEncoder(); me = Enc.basic(); }
        else if (k == 1) { re = Base64.getUrlEncoder(); me = Enc.urlSafe(); }
        else if (k == 2) { re = Base64.getMimeEncoder(); me = Enc.mime(); }
        else { int lm = r.nextInt(3) == 0 ? r.nextInt(12) - 2 : 4 + r.nextInt(40); byte[] sep = SEPS[r.nextInt(SEPS.length)];
               re = null; me = null;
               try { re = Base64.getMimeEncoder(lm, sep); } catch (IllegalArgumentException e) { }
               try { me = Enc.mime(lm, sep); } catch (IllegalArgumentException e) { }
               if ((re == null) != (me == null)) return new Object[]{null, null, "constructor differs"};
               if (re == null) return new Object[]{null, null, "both refuse separator " + Arrays.toString(sep)}; }
        if (nopad) { re = re.withoutPadding(); me = me.withoutPadding(); }
        return new Object[]{re, me, ""};
    }
    static byte[] randBytes(Random r) {
        int n = r.nextInt(4) == 0 ? r.nextInt(4) : r.nextInt(r.nextBoolean() ? 20 : 300);
        byte[] b = new byte[n]; r.nextBytes(b);
        if (r.nextInt(4) == 0) for (int i = 0; i < n; i++) b[i] = (byte) (r.nextBoolean() ? 0xff : 0xfb);   // bytes that hit '+' '/' '-' '_'
        return b;
    }
    // a random decoder input: a real encoding, then damaged
    static final String JUNK = "\r\n \t=!-_+/.*\u00e9\u00ff\u0000A";
    static byte[] randInput(Random r) {
        byte[] raw = randBytes(r); int style = r.nextInt(4);
        Base64.Encoder e = style == 0 ? Base64.getEncoder() : style == 1 ? Base64.getUrlEncoder() : style == 2 ? Base64.getMimeEncoder(8 + 4 * r.nextInt(5), CRLF) : Base64.getEncoder().withoutPadding();
        StringBuilder s = new StringBuilder(new String(e.encode(raw), StandardCharsets.ISO_8859_1));
        int edits = r.nextInt(4) == 0 ? 0 : 1 + r.nextInt(3);
        for (int i = 0; i < edits; i++) {
            int op = r.nextInt(5), at = s.length() == 0 ? 0 : r.nextInt(s.length() + 1);
            if (op == 0) s.insert(at, JUNK.charAt(r.nextInt(JUNK.length())));
            else if (op == 1 && s.length() > 0) s.deleteCharAt(Math.min(at, s.length() - 1));
            else if (op == 2) s.append(r.nextBoolean() ? "=" : "==");
            else if (op == 3 && s.length() > 0) { int j = s.length() - 1 - r.nextInt(Math.min(3, s.length())); s.setCharAt(j, '='); }
            else s.insert(at, "\r\n");
        }
        return s.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    static final String[] BUGS = {"LINEMAX_ROUND_UP", "PAD_AFTER_FULL_GROUP", "NO_BYTE_MASK", "NEWLINE_AT_END", "URL_USES_STD_TABLE", "ONE_PAD_OK",
        "ERRMSG_UNSIGNED", "LONE_CHAR_DROPPED", "NO_TAIL_CHECK"};

    // strict = same bytes, or same exception class and message; loose = same bytes, or same exception class
    static String loose(String o) { int i = o.indexOf(':'); return o.startsWith("ok ") || i < 0 ? o : o.substring(0, i); }
    static int[] differential(int cases, long seed0) {
        int encBad = 0, decStrict = 0, decLoose = 0, refused = 0;
        for (int c = 0; c < cases; c++) {
            Random r = new Random((seed0 + c) * 0x9E3779B97F4A7C15L);
            Object[] p = encPair(r);
            if (p[2].equals("constructor differs")) encBad++;
            else if (p[0] == null) refused++;
            else {
                Base64.Encoder re = (Base64.Encoder) p[0]; Enc me = (Enc) p[1];
                byte[] raw = randBytes(r);
                if (!outcome(() -> re.encode(raw)).equals(outcome(() -> me.encode(raw)))) encBad++;
            }
            byte[] in = randInput(r); boolean s = false, l = false;
            for (int k = 0; k < 3; k++) {
                final int kk = k;
                String ro = outcome(() -> realDec(kk).decode(in)), mo = outcome(() -> miniDec(kk).decode(in));
                if (!ro.equals(mo)) { s = true; if (DEBUG) System.out.println("DIFF k=" + k + " in=" + show(in) + " real=" + ro + " mini=" + mo); }
                if (!loose(ro).equals(loose(mo))) l = true;
            }
            if (s) decStrict++; if (l) decLoose++;
        }
        return new int[]{encBad, decStrict, decLoose, refused};
    }
    static boolean intrinsicOn() {
        return java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class).getVMOption("UseBASE64Intrinsics").getValue().equals("true");
    }

    public static void main(String[] args) {
        System.out.println("== 1. Three bytes become four characters ==");
        for (String w : new String[]{"Man", "Ma", "M"}) {
            byte[] b = w.getBytes(StandardCharsets.US_ASCII); StringBuilder bs = new StringBuilder();
            for (byte x : b) bs.append(bits(x & 0xff, 8)).append(' ');
            System.out.printf("%-4s bytes %s-> %s (mini %s)%n", w, bs, Base64.getEncoder().encodeToString(b), Enc.basic().encodeToString(b));
        }
        int v = ('M' << 16) | ('a' << 8) | 'n';
        System.out.printf("\"Man\" as 24 bits: %s -> groups of 6: %d %d %d %d -> %c%c%c%c%n", bits(v, 24), v >>> 18, (v >>> 12) & 63, (v >>> 6) & 63, v & 63,
            STD[v >>> 18], STD[(v >>> 12) & 63], STD[(v >>> 6) & 63], STD[v & 63]);
        System.out.println("the two alphabets differ only at 62 and 63: basic '" + STD[62] + "' '" + STD[63] + "', URL-safe '" + URL[62] + "' '" + URL[63] + "'");
        byte[] fb = {(byte) 0xfb, (byte) 0xff, (byte) 0xbf};
        System.out.println("bytes fb ff bf: basic " + Base64.getEncoder().encodeToString(fb) + ", URL " + Base64.getUrlEncoder().encodeToString(fb));

        System.out.println("\n== 2. Output sizes ==");
        StringBuilder a1 = new StringBuilder(), a2 = new StringBuilder();
        for (int n = 0; n <= 7; n++) {
            byte[] b = new byte[n];
            a1.append(n).append("->").append(Base64.getEncoder().encode(b).length).append(' ');
            a2.append(n).append("->").append(Base64.getEncoder().withoutPadding().encode(b).length).append(' ');
            if (Enc.basic().outLength(n) != Base64.getEncoder().encode(b).length) throw new AssertionError();
        }
        System.out.println("padded:     " + a1.toString().trim());
        System.out.println("no padding: " + a2.toString().trim());
        for (int n : new int[]{57, 58, 114, 1000, 1_000_000}) {
            byte[] b = new byte[n]; int real = Base64.getMimeEncoder().encode(b).length;
            System.out.printf("MIME %,d bytes -> %,d chars (mini formula %,d), %,d line breaks%n", n, real, Enc.mime().outLength(n), (4 * ((n + 2) / 3) - 1) / 76);
        }
        System.out.println("4 * ceil(n / 3) for n = 1,000,000: " + 4 * ((1_000_000 + 2) / 3) + " (+33.3%)");
        try { Base64.getEncoder().encode(new byte[0]); int big = Integer.MAX_VALUE / 4 * 3 + 3;
              System.out.println("largest input whose padded output fits an int: " + String.format("%,d", (Integer.MAX_VALUE / 4) * 3) + " bytes");
              Enc.basic().outLength(big); System.out.println("no overflow?");
        } catch (ArithmeticException e) { System.out.println("outLength(" + String.format("%,d", Integer.MAX_VALUE / 4 * 3 + 3) + ") -> ArithmeticException (the JDK turns it into OutOfMemoryError \"Encoded size is too large\")"); }

        System.out.println("\n== 3. MIME lines and custom separators ==");
        byte[] hund = new byte[60]; for (int i = 0; i < 60; i++) hund[i] = (byte) i;
        System.out.println("60 bytes, MIME: " + show(Base64.getMimeEncoder().encode(hund)));
        System.out.println("57 bytes, MIME (exactly one line, no trailing CRLF): " + show(Base64.getMimeEncoder().encode(Arrays.copyOf(hund, 57))));
        System.out.println("12 bytes, getMimeEncoder(10, \"|\") -> lines of 8: " + show(Base64.getMimeEncoder(10, new byte[]{'|'}).encode(Arrays.copyOf(hund, 12))));
        System.out.println("12 bytes, getMimeEncoder(3, \"|\") -> linemax 0, no breaks: " + show(Base64.getMimeEncoder(3, new byte[]{'|'}).encode(Arrays.copyOf(hund, 12))));
        for (byte[] sep : new byte[][]{{'A'}, {'='}, {'\n', '+'}}) {
            try { Base64.getMimeEncoder(8, sep); System.out.println("accepted?"); }
            catch (IllegalArgumentException e) { System.out.println("separator " + show(sep) + ": " + e.getMessage()); }
        }
        System.out.println("7 bytes, getMimeEncoder(8, CRLF) without padding vs with: " + show(Base64.getMimeEncoder(8, CRLF).withoutPadding().encode(Arrays.copyOf(hund, 7))) + " / " + show(Base64.getMimeEncoder(8, CRLF).encode(Arrays.copyOf(hund, 7))));

        System.out.println("\n== 4. What each decoder accepts (real JDK; mini must agree) ==");
        String[] inputs = {"TWFu", "TWE=", "TWE", "TQ==", "TQ=", "TQ", "T", "TWF=", "TWFu=", "TWE=TWE=", "TWE==", "====", "", "TW-_", "TW+/", "TWFu\r\nTWE=", "TW Fu", "TWFu!", "TWFu\u00e9", "\r\n", "TQ==\r\n", "TQ==x"};
        int agree = 0;
        for (String s : inputs) {
            byte[] in = s.getBytes(StandardCharsets.ISO_8859_1); StringBuilder line = new StringBuilder(String.format("%-14s", "\"" + s.replace("\r", "\\r").replace("\n", "\\n") + "\""));
            for (int k = 0; k < 3; k++) {
                final int kk = k;
                String re = outcome(() -> realDec(kk).decode(in)), mi = outcome(() -> miniDec(kk).decode(in));
                if (re.equals(mi)) agree++;
                line.append(" | ").append(re.replace("IllegalArgumentException: ", "IAE: "));
            }
            System.out.println(line);
        }
        System.out.println("columns: basic | URL | MIME. mini agrees on " + agree + " of " + 3 * inputs.length + " outcomes");
        System.out.println("decode(\"TWE=\") = " + new String(Base64.getDecoder().decode("TWE="), StandardCharsets.US_ASCII) + ", decode(\"TWF=\") = " + new String(Base64.getDecoder().decode("TWF="), StandardCharsets.US_ASCII)
            + " (the unused low bits of 'F' are ignored, so two strings decode to the same bytes)");
        System.out.println("decode(String) with a char above 255: \"TW\\u0101u\" -> " + outcome(() -> Base64.getDecoder().decode("TW\u0101u")) + " (ISO-8859-1 turns it into '?', 0x3f)");

        System.out.println("\n== 5. The decoder's size guess ==");
        for (String s : new String[]{"TWFu", "TWE=", "TWE", "TQ", "TWFuTQ==", "TWFu\r\nTQ==", "TWFu\r\n\r\n"}) {
            byte[] in = s.getBytes(StandardCharsets.ISO_8859_1);
            System.out.printf("%-16s basic guess %s, MIME guess %d, MIME actual %d%n", "\"" + s.replace("\r", "\\r").replace("\n", "\\n") + "\"",
                guess(basicDec(), in), mimeDec().outLength(in, 0, in.length), Base64.getMimeDecoder().decode(in).length);
        }

        System.out.println("\n== 6. Round trips ==");
        Random rt = new Random(102);
        int trips = 0;
        for (int i = 0; i < 3000; i++) {
            byte[] b = new byte[rt.nextInt(200)]; rt.nextBytes(b);
            for (Base64.Encoder e : new Base64.Encoder[]{Base64.getEncoder(), Base64.getEncoder().withoutPadding(), Base64.getMimeEncoder()})
                if (Arrays.equals(b, (e == Base64.getMimeEncoder() ? Base64.getMimeDecoder() : Base64.getDecoder()).decode(e.encode(b)))) trips++;
            if (Arrays.equals(b, Base64.getUrlDecoder().decode(Base64.getUrlEncoder().withoutPadding().encode(b)))) trips++;
            if (Arrays.equals(b, Base64.getMimeDecoder().decode(Base64.getMimeEncoder(12, new byte[]{'\n'}).encode(b)))) trips++;
        }
        System.out.println("5 encoder/decoder pairs x 3,000 random arrays: " + String.format("%,d", trips) + " of 15,000 round trips exact");
        byte[] std = Base64.getEncoder().encode(fb);
        System.out.println("basic text into the URL decoder: " + outcome(() -> Base64.getUrlDecoder().decode(std)) + "; into the MIME decoder: " + outcome(() -> Base64.getMimeDecoder().decode(Base64.getUrlEncoder().encode(fb))));

        System.out.println("\n== 7. Rebuild vs the real classes ==");
        int[] d = differential(3000, 102_000); boolean strict = !intrinsicOn();
        System.out.printf("3,000 random cases (an encoder config + bytes, and a damaged input through all 3 decoders): encoders differ %d (%d configs refused by both: a separator with an alphabet byte)%n", d[0], d[3]);
        System.out.printf("decoders, same bytes or same exception class: %d differ%n", d[2]);
        if (strict) System.out.printf("decoders, also the same exception message: %d differ (Base64 intrinsic off)%n", d[1]);
        else System.out.println("decoders, exception message: not compared (the Base64 intrinsic is on; run with -XX:+UnlockDiagnosticVMOptions -XX:-UseBASE64Intrinsics)");
        System.out.println("\n== 8. Planted bugs ==");
        int caught = 0;
        for (String bug : BUGS) {
            BUG = bug; int[] e = differential(3000, 102_000); BUG = "";
            int tot = e[0] + (strict ? e[1] : e[2]); if (tot > 0) caught++;
            System.out.printf("%-20s %,d%n", bug, tot);
        }
        System.out.println(caught + "/" + BUGS.length + " planted bugs caught (" + (strict ? "strict" : "class-only") + " comparison)");
        BUG = "NOPAD_STILL_PADS"; int[] e = differential(3000, 102_000); BUG = "";
        System.out.println("NOPAD_STILL_PADS (a too-big size guess when padding is off): " + (e[0] + (strict ? e[1] : e[2])) + " differences, invisible because encode() trims with Arrays.copyOf");
    }
    static String guess(Dec d, byte[] in) { try { return String.valueOf(d.outLength(in, 0, in.length)); } catch (IllegalArgumentException e) { return "IAE"; } }
}
```

Real output (JDK 21):

```text
== 1. Three bytes become four characters ==
Man  bytes 01001101 01100001 01101110 -> TWFu (mini TWFu)
Ma   bytes 01001101 01100001 -> TWE= (mini TWE=)
M    bytes 01001101 -> TQ== (mini TQ==)
"Man" as 24 bits: 010011010110000101101110 -> groups of 6: 19 22 5 46 -> TWFu
the two alphabets differ only at 62 and 63: basic '+' '/', URL-safe '-' '_'
bytes fb ff bf: basic +/+/, URL -_-_

== 2. Output sizes ==
padded:     0->0 1->4 2->4 3->4 4->8 5->8 6->8 7->12
no padding: 0->0 1->2 2->3 3->4 4->6 5->7 6->8 7->10
MIME 57 bytes -> 76 chars (mini formula 76), 0 line breaks
MIME 58 bytes -> 82 chars (mini formula 82), 1 line breaks
MIME 114 bytes -> 154 chars (mini formula 154), 1 line breaks
MIME 1,000 bytes -> 1,370 chars (mini formula 1,370), 17 line breaks
MIME 1,000,000 bytes -> 1,368,422 chars (mini formula 1,368,422), 17,543 line breaks
4 * ceil(n / 3) for n = 1,000,000: 1333336 (+33.3%)
largest input whose padded output fits an int: 1,610,612,733 bytes
outLength(1,610,612,736) -> ArithmeticException (the JDK turns it into OutOfMemoryError "Encoded size is too large")

== 3. MIME lines and custom separators ==
60 bytes, MIME: AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMzQ1Njc4\r\nOTo7
57 bytes, MIME (exactly one line, no trailing CRLF): AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMzQ1Njc4
12 bytes, getMimeEncoder(10, "|") -> lines of 8: AAECAwQF|BgcICQoL
12 bytes, getMimeEncoder(3, "|") -> linemax 0, no breaks: AAECAwQFBgcICQoL
separator A: Illegal base64 line separator character 0x41
separator =: Illegal base64 line separator character 0x3d
separator \n+: Illegal base64 line separator character 0x2b
7 bytes, getMimeEncoder(8, CRLF) without padding vs with: AAECAwQF\r\nBg / AAECAwQF\r\nBg==

== 4. What each decoder accepts (real JDK; mini must agree) ==
"TWFu"         | ok 4d616e | ok 4d616e | ok 4d616e
"TWE="         | ok 4d61 | ok 4d61 | ok 4d61
"TWE"          | ok 4d61 | ok 4d61 | ok 4d61
"TQ=="         | ok 4d | ok 4d | ok 4d
"TQ="          | IAE: Input byte array has wrong 4-byte ending unit | IAE: Input byte array has wrong 4-byte ending unit | IAE: Input byte array has wrong 4-byte ending unit
"TQ"           | ok 4d | ok 4d | ok 4d
"T"            | IAE: Input byte[] should at least have 2 bytes for base64 bytes | IAE: Input byte[] should at least have 2 bytes for base64 bytes | IAE: Last unit does not have enough valid bits
"TWF="         | ok 4d61 | ok 4d61 | ok 4d61
"TWFu="        | IAE: Input byte array has wrong 4-byte ending unit | IAE: Input byte array has wrong 4-byte ending unit | IAE: Input byte array has wrong 4-byte ending unit
"TWE=TWE="     | IAE: Input byte array has incorrect ending byte at 4 | IAE: Input byte array has incorrect ending byte at 4 | IAE: Input byte array has incorrect ending byte at 5
"TWE=="        | IAE: Input byte array has incorrect ending byte at 4 | IAE: Input byte array has incorrect ending byte at 4 | ok 4d61
"===="         | IAE: Input byte array has wrong 4-byte ending unit | IAE: Input byte array has wrong 4-byte ending unit | IAE: Input byte array has wrong 4-byte ending unit
""             | ok  | ok  | ok 
"TW-_"         | IAE: Illegal base64 character 2d | ok 4d6fbf | ok 4d
"TW+/"         | ok 4d6fbf | IAE: Illegal base64 character 2b | ok 4d6fbf
"TWFu\r\nTWE=" | IAE: Illegal base64 character d | IAE: Illegal base64 character d | ok 4d616e4d61
"TW Fu"        | IAE: Illegal base64 character 20 | IAE: Illegal base64 character 20 | ok 4d616e
"TWFu!"        | IAE: Illegal base64 character 21 | IAE: Illegal base64 character 21 | ok 4d616e
"TWFué"        | IAE: Illegal base64 character -17 | IAE: Illegal base64 character -17 | ok 4d616e
"\r\n"         | IAE: Illegal base64 character d | IAE: Illegal base64 character d | ok 
"TQ==\r\n"     | IAE: Input byte array has incorrect ending byte at 4 | IAE: Input byte array has incorrect ending byte at 4 | ok 4d
"TQ==x"        | IAE: Input byte array has incorrect ending byte at 4 | IAE: Input byte array has incorrect ending byte at 4 | IAE: Input byte array has incorrect ending byte at 5
columns: basic | URL | MIME. mini agrees on 66 of 66 outcomes
decode("TWE=") = Ma, decode("TWF=") = Ma (the unused low bits of 'F' are ignored, so two strings decode to the same bytes)
decode(String) with a char above 255: "TW\u0101u" -> IllegalArgumentException: Illegal base64 character 3f (ISO-8859-1 turns it into '?', 0x3f)

== 5. The decoder's size guess ==
"TWFu"           basic guess 3, MIME guess 3, MIME actual 3
"TWE="           basic guess 2, MIME guess 2, MIME actual 2
"TWE"            basic guess 2, MIME guess 2, MIME actual 2
"TQ"             basic guess 1, MIME guess 1, MIME actual 1
"TWFuTQ=="       basic guess 4, MIME guess 4, MIME actual 4
"TWFu\r\nTQ=="   basic guess 7, MIME guess 4, MIME actual 4
"TWFu\r\n\r\n"   basic guess 6, MIME guess 3, MIME actual 3

== 6. Round trips ==
5 encoder/decoder pairs x 3,000 random arrays: 15,000 of 15,000 round trips exact
basic text into the URL decoder: IllegalArgumentException: Illegal base64 character 2b; into the MIME decoder: ok 

== 7. Rebuild vs the real classes ==
3,000 random cases (an encoder config + bytes, and a damaged input through all 3 decoders): encoders differ 0 (354 configs refused by both: a separator with an alphabet byte)
decoders, same bytes or same exception class: 0 differ
decoders, also the same exception message: 0 differ (Base64 intrinsic off)

== 8. Planted bugs ==
LINEMAX_ROUND_UP     362
PAD_AFTER_FULL_GROUP 408
NO_BYTE_MASK         1,911
NEWLINE_AT_END       81
URL_USES_STD_TABLE   1,277
ONE_PAD_OK           212
ERRMSG_UNSIGNED      65
LONE_CHAR_DROPPED    515
NO_TAIL_CHECK        256
9/9 planted bugs caught (strict comparison)
NOPAD_STILL_PADS (a too-big size guess when padding is off): 0 differences, invisible because encode() trims with Arrays.copyOf
```

**What the output shows:**
- **Part 1:** the hand-worked `TWFu`, `TWE=` and `TQ==`. The 24 bits of "Man" split into 19, 22, 5 and 46. The two alphabets differ only at positions 62 and 63, so bytes `fb ff bf` (all ones in the right places) encode as `+/+/` in basic and `-_-_` in URL-safe.
- **Part 2, sizes:**
  - Padded output jumps in steps of 4 (1 to 3 bytes give 4 characters). Unpadded output is ⌈4n/3⌉ (1 byte gives 2, 2 give 3).
  - MIME: 57 bytes is exactly one 76-character line with no line break; 58 bytes needs a second line. 1,000,000 bytes is 1,333,336 characters plus 17,543 CRLFs, 1,368,422 in all.
  - The largest padded input whose output fits an `int` is 1,610,612,733 bytes. The rebuild's `outLength` throws `ArithmeticException` just above it, where the JDK's `encode` throws `OutOfMemoryError`.
- **Part 3, MIME lines:**
  - 60 bytes make one full line and a short second one.
  - `getMimeEncoder(10, "|")` gives lines of 8, because 10 is rounded down to a multiple of 4. `getMimeEncoder(3, …)` rounds to 0 and returns the plain basic encoder.
  - A separator containing `A`, `=` or `+` is refused. Note that `=` is refused even though its table value is -2, not 0–63: the check is "must be -1".
- **Part 4, what each decoder accepts.** The columns are basic, URL and MIME; the rebuild agreed on all 66 outcomes.
  - **Padding:** missing padding is fine (`TWE`, `TQ`). `TQ=` (one `=` where two are needed) is "wrong 4-byte ending unit", and so is `TWFu=` (padding after a full group). A single character is rejected by basic and URL before decoding even starts ("should at least have 2 bytes"), and by MIME during decoding ("Last unit does not have enough valid bits").
  - **After the padding:** `TWE=TWE=` and `TWE==` fail in basic and URL with "incorrect ending byte at 4", because anything after the padding is an error. MIME accepts `TWE==` (the extra `=` is skipped) but not `TWE=TWE=` (alphabet bytes after the padding).
  - **Alphabet:** URL rejects `+` (2b) and basic rejects `-` (2d). MIME silently skips `-` and `_`, so `"TW-_"` becomes the single byte `4d`, which is wrong data, not an error. That is the price of leniency.
  - **Line breaks** (`\r` = d), spaces (20), `!` (21) and `é` fail in basic and URL; MIME ignores them. The message for `é` says `-17`, because the byte 0xE9 is negative as a Java `byte` and is printed signed.
  - `"TWF="` and `"TWE="` both decode to `Ma`: the decoder ignores the low 4 bits of the last character.
  - `decode(String)` converts with ISO-8859-1, so a character above 255 becomes `?` (3f) and is rejected.
- **Part 5, the decoder's size guess:** for basic input the guess is exact. For MIME the guess subtracts the non-alphabet bytes, so `"TWFu\r\nTQ=="` guesses 4, not 7.
- **Part 6:** 15,000 of 15,000 round trips are exact. Basic text containing `+` or `/` fails in the URL decoder. URL-safe text in the MIME decoder silently loses its `-` and `_` characters, and here gave an empty array.
- **Part 7:**
  - The encoders and the 354 refused configurations matched.
  - The decoders matched on bytes, exception classes and messages, with the intrinsic off.
- **Part 8, planted bugs:**
  - **`NO_BYTE_MASK` (1,911):** combining bytes without `& 0xff`, so a negative byte's sign bits smear across the group. It shows up on most inputs.
  - **`URL_USES_STD_TABLE` (1,277):** the URL decoder looks bytes up in the basic table.
  - **`LONE_CHAR_DROPPED` (515):** a single character in the last group is dropped silently instead of rejected.
  - **`PAD_AFTER_FULL_GROUP` (408)** accepts `TWFu=`; **`ONE_PAD_OK` (212)** accepts `TQ=`; **`NO_TAIL_CHECK` (256)** ignores everything after the padding.
  - **`LINEMAX_ROUND_UP` (362)** and **`NEWLINE_AT_END` (81)** are line-break mistakes. `NEWLINE_AT_END` only shows when the input fills its last line exactly.
  - **`ERRMSG_UNSIGNED` (65)** prints the bad byte unsigned (`e9` instead of `-17`). Only the message changes, which is why it needs the intrinsic off.
  - **`NOPAD_STILL_PADS`** changes nothing visible.

## 4. Timed: the JDK, the rebuild, MIME, strings and hex
> **In one line:** the JDK decodes about 1,381–1,524 MB/s here, the plain-Java rebuild is close on encoding and slower on decoding, and the slow things are lenient MIME decoding, `String` round trips and character-at-a-time code.
>
> **Picture:** the same recipe cooked by a chef with a food processor (the intrinsic) and a chef with a knife (plain Java). For chopping onions (decoding) the processor wins clearly. For plating (encoding, mostly allocating the output) they're close.

```java
import java.util.*;
import java.nio.charset.StandardCharsets;

public class BaseTimed {
    static double best(int reps, Runnable r) {
        double b = Double.MAX_VALUE;
        for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); }
        return b;
    }
    static volatile Object sink;
    static String naive(byte[] src) {                         // the textbook loop: StringBuilder, one char at a time
        String A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < src.length; i += 3) {
            int b0 = src[i] & 0xff, b1 = i + 1 < src.length ? src[i + 1] & 0xff : 0, b2 = i + 2 < src.length ? src[i + 2] & 0xff : 0;
            int v = b0 << 16 | b1 << 8 | b2;
            sb.append(A.charAt(v >>> 18)).append(A.charAt((v >>> 12) & 63));
            sb.append(i + 1 < src.length ? A.charAt((v >>> 6) & 63) : '=').append(i + 2 < src.length ? A.charAt(v & 63) : '=');
        }
        return sb.toString();
    }
    public static void main(String[] args) {
        // 1. the error message for one malformed input, cold and after the decoder is JIT-compiled
        String bad = "Uly9zzEyWCoUHnPu14T2mjvzogl+JcMJ4fHWQOeZCxlGrefG6/4cwkTmD5M==";
        String first = msg(bad); for (int i = 0; i < 300_000; i++) msg(bad);
        System.out.println("malformed input (61 chars), 1st call: " + first);
        System.out.println("same input, after 300,000 calls:     " + msg(bad));

        int n = 30_000_000; byte[] data = new byte[n]; new Random(102).nextBytes(data);
        Base64.Encoder enc = Base64.getEncoder(); Base64.Decoder dec = Base64.getDecoder();
        byte[] e = enc.encode(data); byte[] m = Base64.getMimeEncoder().encode(data); String hex = HexFormat.of().formatHex(data);
        System.out.printf("30,000,000 bytes -> base64 %,d chars, MIME %,d, hex %,d%n", e.length, m.length, hex.length());
        System.out.println("round trips: basic " + Arrays.equals(data, dec.decode(e)) + ", MIME " + Arrays.equals(data, Base64.getMimeDecoder().decode(m))
            + ", mini " + Arrays.equals(e, new BaseLab.Enc(false, null, -1, true).encode(data)) + ", naive " + naive(data).equals(new String(e, StandardCharsets.ISO_8859_1))
            + ", hex " + Arrays.equals(data, HexFormat.of().parseHex(hex)));
        for (int w = 0; w < 3; w++) { sink = enc.encode(data); sink = dec.decode(e); sink = new BaseLab.Enc(false, null, -1, true).encode(data); sink = new BaseLab.Dec(false, false).decode(e); }

        double je = best(5, () -> sink = enc.encode(data)), jd = best(5, () -> sink = dec.decode(e));
        double me = best(5, () -> sink = new BaseLab.Enc(false, null, -1, true).encode(data)), md = best(5, () -> sink = new BaseLab.Dec(false, false).decode(e));
        System.out.printf("JDK encode %.1f ms (%.0f MB/s), decode %.1f ms (%.0f MB/s)%n", je, n / 1e3 / je, jd, n / 1e3 / jd);
        System.out.printf("mini (same algorithm, plain Java) encode %.1f ms, decode %.1f ms%n", me, md);
        double mm = best(5, () -> sink = Base64.getMimeDecoder().decode(m));
        System.out.printf("MIME decode (a CRLF every 76 chars) %.1f ms vs basic decode %.1f ms%n", mm, jd);
        double ts = best(5, () -> sink = enc.encodeToString(data));
        System.out.printf("encodeToString %.1f ms vs encode to byte[] %.1f ms%n", ts, je);
        for (int w = 0; w < 2; w++) sink = naive(data);
        double nv = best(3, () -> sink = naive(data));
        System.out.printf("naive StringBuilder encoder %.1f ms%n", nv);
        double hx = best(5, () -> sink = HexFormat.of().formatHex(data)), hp = best(5, () -> sink = HexFormat.of().parseHex(hex));
        System.out.printf("hex: format %.1f ms, parse %.1f ms%n", hx, hp);
    }
    static String msg(String s) { try { Base64.getDecoder().decode(s); return "ok"; } catch (IllegalArgumentException x) { return x.getMessage(); } }
}
```

Real output (JDK 21):

```text
malformed input (61 chars), 1st call: Input byte array has incorrect ending byte at 60
same input, after 300,000 calls:     Input byte array has wrong 4-byte ending unit
30,000,000 bytes -> base64 40,000,000 chars, MIME 41,052,630, hex 60,000,000
round trips: basic true, MIME true, mini true, naive true, hex true
JDK encode 37.2 ms (807 MB/s), decode 19.8 ms (1514 MB/s)
mini (same algorithm, plain Java) encode 49.3 ms, decode 34.1 ms
MIME decode (a CRLF every 76 chars) 49.6 ms vs basic decode 19.8 ms
encodeToString 60.1 ms vs encode to byte[] 37.2 ms
naive StringBuilder encoder 98.1 ms
hex: format 33.9 ms, parse 52.4 ms
```

- **The error message changes as the code warms up:** the first call says "incorrect ending byte at 60"; after 300,000 calls it says "wrong 4-byte ending unit". It was the same on all 7 runs. Never match on Base64 error messages: they are not specified, and as this shows, not even stable within one process.
- **30 MB of random bytes:**
  - **Encoding:** the JDK took 37.2–39.2 ms (766–807 MB/s) and the rebuild 41.2–49.3 ms.
  - **Decoding:** the JDK took 19.7–21.7 ms (1,381–1,524 MB/s) and the rebuild 32.8–35.8 ms.
  - Both time a new 40 MB or 30 MB array, so allocation and memory bandwidth are part of every number. Decoding is where the vectorised intrinsic pulls clearly ahead.
- **MIME decoding** of the same data with a CRLF every 76 characters took 49.2–51.5 ms against 19.7–21.7 ms for basic. The fast path stops at every line break and restarts after a few slow-path steps, and the decoder first scans the whole input once to count the bytes it will skip.
- **`encodeToString`** took 59.7–64.9 ms against 37.2–39.2 ms for `encode` to `byte[]`. It encodes to a `byte[]` and then builds a `String` from it, which costs one more 40 MB pass and allocation. If the next step wants bytes (a stream, a buffer, a socket), stay in `byte[]`.
- **A textbook `StringBuilder` encoder** took 98.1–120.0 ms. Every character goes through `charAt` and `append` with bounds checks, and the builder grows by copying.
- **Hex** (`HexFormat`, JDK 17+) is twice the size (60,000,000 characters against 40,000,000). It took 30.1–36.7 ms to format and 51.7–56.4 ms to parse. Use hex when people read it (hashes, ids); use Base64 when size matters.
- All 5 round-trip checks printed `true`, and the rebuild's output equalled the JDK's byte for byte on the 30 MB input.

## 5. Patterns in production practice
- **Pick the variant by where the text goes:**
  - JSON fields, HTTP bodies and databases: `getEncoder()`.
  - URLs, cookies, file names and JWTs: `getUrlEncoder().withoutPadding()`.
  - Email, PEM-style files and anything with a line-length limit: `getMimeEncoder()`.
  - Decode with the matching decoder. If you receive "Base64" from outside and don't know the variant, normalise first: replace `-` and `_` with `+` and `/`, and strip whitespace. Or use the MIME decoder, accepting that it skips junk silently.
- **JWT segments** are `base64url` without padding. `Base64.getUrlDecoder().decode(segment)` works, because missing padding is fine; `getDecoder()` fails on the first `-` or `_`.
- **Basic auth headers:** `"Basic " + getEncoder().encodeToString((user + ":" + pass).getBytes(UTF_8))`. Always name the charset, both when making the bytes and when turning decoded bytes back into a `String`.
- **Large data: stream it, don't load it.** `encoder.wrap(outputStream)` encodes on the way out and `decoder.wrap(inputStream)` decodes on the way in, so a 2 GB file never needs a 2.7 GB string. Close the encoding stream, or the last 1 or 2 bytes and their padding are never written.
- **Store binary as binary.** A `bytea`/`BLOB` column or a binary protocol (protobuf `bytes`) is 25% smaller than Base64 text and needs no encoding step. Base64 is for the hop that must be text.
- **Validate at the edge:** catch `IllegalArgumentException` from `decode` and turn it into a 400 with a message you wrote. Don't echo the JDK's message, which may change. Also bound the input length before decoding, because the output array is allocated up front (about ¾ of the input).
- **Comparing secrets or tokens:** compare decoded bytes, ideally with `MessageDigest.isEqual`, not the encoded strings. Different strings (`TWE=`, `TWF=`, with or without padding) can mean the same bytes.
- **Logging:** a Base64 blob in a log is still the secret. Mask tokens before logging them, because "it's encoded" protects nothing.

## 6. Java built-ins used today, explained
| API | What it does | Cost |
|---|---|---|
| `Base64.getEncoder()` / `getUrlEncoder()` / `getMimeEncoder()` | Shared, immutable, thread-safe encoder instances (static finals `RFC4648`, `RFC4648_URLSAFE`, `RFC2045`) | O(1), no allocation |
| `Base64.getMimeEncoder(int lineLength, byte[] sep)` | A new encoder; checks each separator byte against the table and rounds the line length down to a multiple of 4 | O(sep length) |
| `encoder.withoutPadding()` | A new encoder that is the same except `doPadding = false` | O(1) |
| `encoder.encode(byte[])` | Size, allocate, fill, trim if needed | O(n) time, 4n/3 output |
| `encoder.encode(byte[] src, byte[] dst)` | Writes into your array; throws `IllegalArgumentException` if `dst` is too small; returns the count | O(n), no allocation |
| `encoder.encodeToString(byte[])` | `encode` then `new String(bytes, ISO_8859_1)` | O(n), an extra copy |
| `encoder.encode(ByteBuffer)` | Encodes the buffer's remaining bytes into a new buffer | O(n) |
| `encoder.wrap(OutputStream)` | A streaming encoder; buffers up to 2 bytes between writes; `close()` writes the tail | O(n) total, O(1) memory |
| `Base64.getDecoder()` / `getUrlDecoder()` / `getMimeDecoder()` | Shared, thread-safe decoders | O(1) |
| `decoder.decode(byte[])` / `decode(String)` | Guess the size, allocate, decode, trim; the `String` version converts with ISO-8859-1 first | O(n) |
| `decoder.decode(byte[] src, byte[] dst)` | Decodes into your array; throws if it can't fit the guessed size | O(n) |
| `decoder.wrap(InputStream)` | A streaming decoder; errors surface as `IOException` while reading | O(n), O(1) memory |
| `HexFormat.of().formatHex(byte[])` / `parseHex(CharSequence)` | Hex text, 2 characters per byte (JDK 17+) | O(n) |
| `Arrays.copyOf(byte[], int)` | The trim step on both sides | O(n) |
| `Math.addExact` / `multiplyExact` | Overflow-checked size arithmetic in `encodedOutLength` | O(1) |
| `Integer.toString(int, 16)` | Formats the bad byte in "Illegal base64 character …", signed (so `-17`, not `e9`) | O(1) |

## 7. Common mistakes
1. **Thinking Base64 hides anything.** It is a reversible format, not a cipher. Credentials in Basic auth are protected by TLS, not by Base64.
2. **Decoding URL-safe text with `getDecoder()`.** It fails on `-` or `_` ("Illegal base64 character 2d"), and only for some inputs. A test with data that never produces characters 62 or 63 passes until production data does.
3. **Decoding MIME or wrapped text with `getDecoder()`.** It fails on `\r` ("Illegal base64 character d"). PEM files, email bodies and copy-pasted keys have line breaks, so use `getMimeDecoder()` or strip whitespace first.
4. **Using the MIME decoder everywhere "to be safe".** It silently skips characters outside its alphabet, so URL-safe input or a corrupted character gives wrong bytes with no error (part 4: `TW-_` became `4d`).
5. **Platform-default charsets.** `new String(decoded)` and `s.getBytes()` without a charset depend on the machine. Say `UTF_8`.
6. **Comparing encoded strings.** `TWE=`, `TWF=` and `TWE` are the same bytes to the decoder. Compare decoded bytes, or always produce canonical output yourself and reject anything else.
7. **Matching on exception messages.** They differ between interpreted and JIT-compiled runs (part 4 of the timed program). Catch `IllegalArgumentException` and use your own message.
8. **Forgetting to close `wrap(OutputStream)`.** The last group and its padding are written only on `close()`, so the output is silently missing its last 2 to 4 characters.
9. **Loading huge files into one encoded `String`.** About 2.7× the file in memory: the bytes, the encoded bytes and the `String`. Stream with `wrap` instead.
10. **Hand-rolled encoders.** They usually miss the `& 0xff` (the `NO_BYTE_MASK` bug breaks almost every input with a byte ≥ 0x80), get the padding wrong, or break lines after the last line. The JDK's is faster too.
11. **Using `getMimeEncoder()` for JSON or HTTP headers.** The CRLFs break single-line headers and need escaping in JSON.

## 8. Every-corner checklist
- [ ] Empty input encodes to an empty array and decodes from one (all three decoders).
- [ ] 1, 2 and 3 bytes: `TQ==`, `TWE=`, `TWFu`; without padding `TQ`, `TWE`, `TWFu`.
- [ ] Bytes ≥ 0x80 and all-ones bytes (`fb ff bf` → `+/+/` and `-_-_`).
- [ ] Missing padding accepted; `TQ=` rejected; `TWFu=` rejected; data after the padding rejected (basic and URL) or skipped only if it isn't alphabet (MIME).
- [ ] A single character: basic and URL say "at least 2 bytes"; MIME says "Last unit does not have enough valid bits", or returns empty if the byte is outside the alphabet.
- [ ] MIME output of exactly 57 × k bytes has no trailing CRLF; 57 × k + 1 bytes adds a line.
- [ ] `getMimeEncoder(n, sep)` with n not a multiple of 4, with n < 4 (no line breaks at all), and with a separator containing an alphabet byte or `=` (refused).
- [ ] The URL decoder rejects `+` and `/`, and the basic decoder rejects `-` and `_`.
- [ ] Non-canonical input (`TWF=`) is accepted. Decide whether your API should reject it.
- [ ] `decode(String)` with characters above 255 (they become `?` and are rejected).
- [ ] Very large inputs: the output size is computed with overflow checks, and the input length is bounded at your API edge.
- [ ] Streams: `close()` the encoding stream; the decoding stream throws `IOException` on bad input.
- [ ] Error handling doesn't depend on the message text.

## 9. Interview questions with answers
**Q1. How does Base64 encoding work?**
It takes 3 bytes (24 bits) at a time, splits them into four 6-bit numbers and maps each to a character from a 64-character alphabet. If 1 or 2 bytes are left at the end, it pads with zero bits to a whole character and adds `=` so the output length is a multiple of 4. Decoding reverses this with a lookup table from character to value.

**Q2. Why is the output 33% bigger?**
Each character carries 6 bits but takes a byte (8 bits) to store: 8/6 = 1.33. Precisely, n bytes become 4·⌈n/3⌉ characters with padding, plus line breaks for MIME (2 bytes per 76 characters, about 2.6% more).

**Q3. What's the difference between basic, URL-safe and MIME?**
Basic uses `+` and `/`, no line breaks, and its decoder rejects anything outside the alphabet. URL-safe swaps in `-` and `_`, so the text can go in URLs and file names without escaping; its decoder rejects `+` and `/`. MIME uses the basic alphabet with lines of at most 76 characters separated by CRLF, and its decoder ignores bytes outside the alphabet.

**Q4. What is the padding for, and can you drop it?**
It makes the length a multiple of 4, so concatenated or streamed groups stay aligned and a reader can tell where a value ends. When the length of each value is known, as in JWTs or URL parameters, it is redundant and usually dropped. The JDK decoders accept input with or without padding, but reject wrong padding such as `TQ=`.

**Q5. Is Base64 encryption? Is it safe for passwords?**
No. It is an encoding anyone can reverse with no key. Basic auth headers are Base64 and are safe only because TLS encrypts the connection. For stored passwords use a slow hash (bcrypt, Argon2); for confidentiality use real encryption (AES-GCM) and then Base64 the ciphertext if it has to travel as text.

**Q6. Why does my JWT fail with `Base64.getDecoder()`?**
JWT segments use the URL-safe alphabet without padding. The basic decoder rejects `-` and `_` ("Illegal base64 character 2d" or "5f"), and only when the data happens to contain characters 62 or 63, which is why it seems random. Use `Base64.getUrlDecoder()`; missing padding is fine.

**Q7. How does the JDK decoder handle a character outside the alphabet?**
It looks every byte up in a 256-entry table: a value from 0 to 63 is data, -2 is `=`, and -1 is not in the alphabet. On -1, the basic and URL decoders throw `IllegalArgumentException("Illegal base64 character " + the byte in hex)`, and the MIME decoder skips the byte and continues.

**Q8. Can two different Base64 strings decode to the same bytes?**
Yes. The last character of a padded group carries unused low bits that the decoder ignores (`TWE=` and `TWF=` both mean "Ma"). With or without padding, and for MIME with line breaks or junk anywhere, many strings mean the same bytes. Compare decoded bytes, not strings, and produce canonical output if strings are used as keys.

**Q9. Are the `Base64.Encoder` and `Decoder` instances thread-safe?**
Yes. They are immutable (all fields final), and the getters return shared static instances, so cache them or call the getter each time; both are cheap. The streams from `wrap` are not thread-safe, like any stream.

**Q10. How would you Base64 a 5 GB file?**
Stream it: `try (OutputStream out = Base64.getEncoder().wrap(Files.newOutputStream(target))) { Files.copy(source, out); }`. Memory stays constant, and closing writes the final group. A single `encode(byte[])` can't work anyway: arrays hold at most about 2^31 elements, and encoding more than about 1.6 GB in one call overflows the size calculation.

**Q11. Base64 or hex?**
Hex is 2 characters per byte (100% bigger), easy to read, and has no padding or alphabet variants; it's good for hashes and ids. Base64 is 33% bigger and better for payloads, keys and binary in JSON. In the timed run, 30 MB became 60 million hex characters against 40 million Base64.

**Q12. Why can the same bad input give different error messages?**
On this box, HotSpot replaces the decoder's fast-path method with a vectorised intrinsic once it is hot. On malformed input it evidently stops at a different place than the Java version (I measured the behaviour; I haven't read the intrinsic's code), so the slow path that produces the error starts elsewhere. The input is rejected either way, but the message changes, from "incorrect ending byte at 60" to "wrong 4-byte ending unit" in the timed run. Messages aren't part of the API.

## 10. Scenario-based questions
**S1. A partner sends signed webhooks with a Base64 signature, and most (but not all) verifications fail with "Illegal base64 character 2d" or "5f".**
2d is `-` and 5f is `_`. The partner sends URL-safe Base64, and you decode with `getDecoder()`. A signature fails only if it contains character 62 or 63. An HMAC-SHA256 is 32 bytes, or 43 characters without padding, and each character is 62 or 63 with probability 2/64. So about 1 − (62/64)^43 ≈ 75% fail and 25% pass, which looks like a flaky bug. Switch to `getUrlDecoder()`, or accept both: try URL and fall back to basic, or normalise `-_` to `+/`. Compare the decoded signature bytes with `MessageDigest.isEqual`.

**S2. Uploaded images arrive as Base64 in JSON, and the service runs out of memory at 200 MB uploads.**
One request holds the JSON string (UTF-16 or Latin-1 inside `String`), the extracted Base64 `String`, the decoded `byte[]` (150 MB) and possibly copies made by the JSON library: several hundred MB per request. Fixes:
- Upload as multipart or raw binary instead of Base64-in-JSON.
- Stream the field with a streaming JSON parser into `Base64.getDecoder().wrap(...)`.
- Cap the request size at the edge.

**S3. A PEM private key loads fine from a file but fails when pasted into an environment variable.**
The PEM body has line breaks (MIME style). The file loader strips them or uses the MIME decoder; the environment-variable path calls `getDecoder()` on text with `\n` or spaces ("Illegal base64 character a"). Strip the header lines and whitespace, then use `getDecoder()`, or use `getMimeDecoder()`. Better, store the key in a secret store, not an environment variable.

**S4. A cache keyed by a Base64 token has duplicates for the same user.**
Clients send the same token with and without padding, or with a different last character (non-canonical). The key is the string, so they miss each other. Decode and re-encode canonically before using the token as a key, or key by the decoded bytes (or a hash of them).

**S5. After a library upgrade, an integration test that asserts `e.getMessage().equals("Illegal base64 character 2d")` fails intermittently.**
Base64 messages aren't specified. Even on one JDK, the wording for some malformed inputs changes once the intrinsic kicks in, so whether the test passes can depend on how warm the JVM is. Assert the exception type, and if needed your own error code. Remove the message match.

**S6. An email attachment is corrupted, but only the last few bytes.**
The encoder stream from `wrap()` was flushed but never closed, so the final group (1 or 2 bytes plus padding) was never written. `close()` it, or use try-with-resources. MIME readers then decode a slightly short file.

## 11. Practice tasks and quick revision
**Practice:** [day-102-practice-problems.md](day-102-practice-problems.md) has 12 problems: encode a group by hand, output lengths, the MIME line rule, decode with the padding rules, find the illegal character, non-canonical detection and more. Each is checked against an independent Python model.

**Tasks:**
1. Encode `"Hi!"` and `"Hi"` by hand (answers: `SGkh`, `SGk=`), then check with `Base64.getEncoder()`.
2. Write `isCanonical(String s)` for the basic alphabet: decode, re-encode, compare. Then do it without re-encoding by checking the padding and the unused low bits of the last character.
3. Wrap a `FileOutputStream` with `getMimeEncoder().wrap(...)`, write 100 bytes, and look at the file before and after `close()`.
4. Write a tolerant decoder that accepts both alphabets and optional padding but rejects anything else (unlike MIME, which skips junk).
5. Run part 7 of the lab without the flag and with `-Xint`, and note which lines change.

**Quick revision:**
- 3 bytes → 24 bits → 4 × 6 bits → 4 characters. The output is 4·⌈n/3⌉ (33% more); unpadded it is ⌈4n/3⌉.
- Basic `+/`; URL `-_`; MIME is basic plus CRLF every 76 characters, with no CRLF after the last line.
- Decoder table: 0–63 data, -2 `=`, -1 not in the alphabet. Basic and URL throw on -1, MIME skips it.
- Padding: optional, but if present it must be correct; nothing is allowed after it except MIME junk. A single character in the last group is an error.
- Not checked: the unused low bits (`TWF=` = `TWE=`).
- Both sides allocate a guessed size and trim with `Arrays.copyOf`. Thread-safe singletons; `wrap()` streams, and you must close them.
- Don't parse error messages; the JIT intrinsic can change them.
