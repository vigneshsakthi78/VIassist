# Backend Day 109: How `Deflater` and `Inflater` Work Inside (DEFLATE is **LZ77 plus Huffman coding** written as a stream of bits: each block is **stored**, **fixed Huffman** or **dynamic Huffman**; a block is a list of literal bytes and (length, distance) back-references, each sent as a Huffman code plus "extra bits"; zlib wraps it with a 2-byte header and an **Adler-32**, gzip with a 10-byte header, a **CRC-32** and the length)

**Goal:**
- Read a DEFLATE stream by hand: bits taken **from the low end of each byte**, Huffman codes taken **most significant bit first**, the 3-bit block header, the length and distance symbols with their extra bits, and the end-of-block symbol.
- Know the three block types: **stored** (up to 65,535 raw bytes, after padding to a byte boundary), **fixed** (a code table built into the format) and **dynamic** (the block starts with its own code table, itself compressed with run lengths and a third Huffman code).
- Understand why a match may be **longer than its distance** (`"hello hello hello"` is one literal run and one overlapping copy) and why it must be copied byte by byte.
- Know what zlib and gzip add around DEFLATE (header, checksum, length), what the compression levels and strategies change, and what `SYNC_FLUSH` writes.
- Know the costs on this box: Deflater level 1 at about 103–108 MB/s and level 9 at 6.8–7.1 MB/s on text, Inflater at 257–273 MB/s, and about 7.3–7.7 µs to compress one 1 KiB message.
- Ready for: "How does gzip work?", "What is the difference between zlib, gzip and DEFLATE?", "Why can't you compress random data?", "What does the level do?", "What is a zip bomb and how do you defend against it?", "Why must `Deflater.end()` be called?".

**Run:** `javac DeflateLab.java && java DeflateLab` on JDK 21 (about 5 s: one stream traced bit by bit, the block types `Deflater` chooses, my inflater on 405 streams that `Deflater` and `GZIPOutputStream` produced from 45 inputs, my encoder decoded by `Inflater`, 9 planted bugs, and 7,935 single-bit corruptions). `java DeflateLab DIR` also writes the streams and per-stream statistics to DIR for `xcheck.py`. The timed part uses the lab's classes: `javac DeflateLab.java DeflateTimed.java && java DeflateTimed` (about 30 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source of the rules:** the formats are RFC 1951 (DEFLATE), RFC 1950 (zlib) and RFC 1952 (gzip). I wrote the tables and the decoding steps **from my knowledge of those RFCs, without opening them on this run**; what makes them trustworthy here is that my decoder reproduces every one of 405 streams written by the JDK's zlib, and the JDK's `Inflater` accepts every stream my encoder writes. The decoding loop follows the style of Mark Adler's `puff.c` (counts per code length instead of a table), as I know it. That the JDK's `java.util.zip` calls the C zlib library (bundled or the system's, depending on the build) is as I know it.
- `DeflateLab` printed the same output on 6 runs (md5 `ca4be313`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - My inflater must give back exactly the original bytes **and stop on the stream's last byte** for every stream; the JDK's `Inflater` (or `GZIPInputStream`) must too, as a check on the corpus itself.
  - My Adler-32 must equal `java.util.zip.Adler32` on 180 slices of the inputs and on 10 MB of `0xff` (the case that tests the overflow bound).
  - My encoder's raw and zlib streams must decode with the JDK's `Inflater`.
  - **9 planted bugs** must each break at least one stream.
  - For 7,935 single-bit flips, my decoder and the JDK's must accept and reject the same streams.
- **Checked by a separate program:** `xcheck.py` reads the dumped streams and decodes them with **its own Python inflater**, written differently (it reads one bit at a time from a bit position and looks codes up in a dictionary keyed by (length, code), built the RFC way with `next_code`), and with Python's `zlib` module; it compares its per-stream statistics with the Java ones and re-implements the 9 planted bugs to check that each breaks the same number of streams (section 3).
- `DeflateTimed`'s numbers are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - My `jdkInflate` helper threw "input ends early" for the empty input: it checked `needsInput()` before `finished()`, and an empty stream is finished after 0 output bytes. It now checks `finished()` first.
  - The trace's last line said the match copies 18 bytes; the stream actually holds a 16-byte match after a second literal `h`. The line now says 16.
  - `xcheck.py`'s table of distance extra bits was wrong on its first run (`i // 2` instead of `(i − 2) // 2`); its own assertion stopped it before any comparison.
  - I added the line about 10 MB of zeros after the first runs, and the ratio column in `DeflateTimed` went from 3 to 4 decimals (random data printed as "1.000").

**What you'll be able to do after this:**
- Explain gzip, zlib and DEFLATE precisely, down to the bit order, and decode a short stream on paper.
- Write a correct inflater in about 150 lines and test it against `Deflater` the way the lab does.
- Choose a level, a strategy and a flush mode for HTTP responses, logs, Kafka messages and files, and protect a service against decompression bombs.

---

## 1. Simple explanation
Compression in DEFLATE happens in two stages (you met both before: LZ77 in [LLD Day 97](../low-level-design/day-97-lz77-compressor-with-hash-chains.md), Huffman in [LLD Day 96](../low-level-design/day-96-huffman-compressor-with-canonical-codes.md)):
1. **LZ77:** the text becomes a list of **tokens**: a literal byte, or "copy `length` bytes from `distance` bytes back" (length 3 to 258, distance 1 to 32,768).
2. **Huffman:** the tokens are written with variable-length codes, short ones for common symbols.

**The alphabet.** Literals and lengths share one alphabet of 286 symbols: 0–255 are the bytes, **256 is end-of-block**, 257–285 are length **ranges** (symbol 257 is length 3, …, 265 is lengths 11–12 with 1 extra bit, …, 284 is 227–257 with 5 extra bits, 285 is exactly 258). Distances have their own alphabet of 30 symbols, also ranges plus extra bits (symbol 4 is 5–6 with 1 extra bit, … symbol 29 is 24,577–32,768 with 13). The **extra bits** pick the exact value inside the range; they are plain numbers, not Huffman codes.

**The bits.** The stream is read as bits starting from the **lowest bit of the first byte**. Plain numbers (headers, extra bits, lengths) are packed lowest bit first. **Huffman codes are packed starting with their first (most significant) bit**, so a decoder reads them one bit at a time, appending each bit to the code so far.

**A block** starts with 3 bits: `BFINAL` (1 if this is the last block) and `BTYPE`:
- **00 stored:** skip to the next byte boundary, then `LEN` and `NLEN` (two 16-bit little-endian numbers, `NLEN` = ~`LEN`), then `LEN` raw bytes. Used when compression doesn't help (random or already compressed data): the cost is 5 bytes per block of up to 65,535 bytes.
- **01 fixed Huffman:** a table built into the format: literals 0–143 have 8-bit codes, 144–255 9 bits, symbols 256–279 7 bits, 280–287 8 bits; every distance symbol 5 bits. No table to send: good for short inputs.
- **10 dynamic Huffman:** the block first describes its own codes. It sends only the **code length** of each symbol (canonical Huffman: the lengths alone define the codes). The lengths (up to 286 + 30 of them) are themselves compressed: symbols 0–15 are a length, **16** repeats the previous length 3–6 times, **17** writes 3–10 zeros, **18** writes 11–138 zeros, and these 19 symbols get a third Huffman code, whose 3-bit lengths are sent first in the fixed order 16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15 (the rarely used lengths last, so trailing zeros can be left off). Header: `HLIT` (5 bits, + 257), `HDIST` (5 bits, + 1), `HCLEN` (4 bits, + 4).

**Copying a match** goes one byte at a time from `distance` back. When the length is bigger than the distance, the copy reads bytes it has just written: `"ab"` followed by (length 6, distance 2) gives `"abababab"`. This is how a run of 10 MB of zeros becomes one literal and tens of thousands of 258-byte matches at distance 1.

**The wrappers.**
- **zlib (RFC 1950):** 2 header bytes: `CMF` = 0x78 (method 8 = deflate, a 32 KiB window) and `FLG`, chosen so that `CMF × 256 + FLG` is a multiple of 31, with 2 bits hinting the level (`78 01`, `78 5e`, `78 9c`, `78 da`). After the deflate data: **Adler-32** of the original bytes, big-endian. `Deflater` and `Inflater` use zlib by default; `new Deflater(level, true)` ("nowrap") gives raw DEFLATE.
- **gzip (RFC 1952):** 10 header bytes (`1f 8b`, method 8, flags, a 4-byte time, extra flags, an OS byte; optional extra field, file name, comment and header CRC follow when their flags are set), the deflate data, then **CRC-32** and the length mod 2^32, both little-endian. `GZIPOutputStream`, `.gz` files and HTTP `Content-Encoding: gzip` use it.
- **Adler-32** is two running sums mod 65,521 (the largest prime below 2^16): `a = 1 + sum of bytes`, `b = sum of the a's`. Faster to write in plain code than a CRC, but weaker for short inputs; [Backend Day 105](day-105-how-crc32-and-crc32c-work-inside.md) covers CRC-32.

**What a compressor decides** (the format doesn't say): which matches to take (zlib's levels 1–9 trade search effort for size: longer hash chains and "lazy" matching, which checks whether waiting one byte gives a longer match), where to end blocks, and which block type is smallest. Every valid decoder reads every encoder's output; my encoder in section 3 is simple and still decoded by the JDK.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **DEFLATE** | The compressed format itself (RFC 1951): blocks of LZ77 tokens coded with Huffman codes |
| **zlib / gzip** | Wrappers around DEFLATE: zlib adds 2 header bytes and an Adler-32; gzip adds a 10+ byte header, a CRC-32 and the length |
| **Literal, match** | A token that is one byte; a token that copies `length` (3–258) bytes from `distance` (1–32,768) back |
| **Window** | The last 32 KiB of output, the farthest a match can reach back |
| **Literal/length alphabet** | 286 symbols: 0–255 bytes, 256 end-of-block, 257–285 length ranges |
| **Extra bits** | A plain number after a length or distance symbol that picks the exact value in its range |
| **Canonical Huffman code** | Codes determined by the code lengths alone: shorter codes first, then by symbol order |
| **Stored / fixed / dynamic block** | Raw bytes; codes from the built-in table; codes described at the start of the block |
| **Code-length code** | The third Huffman code, used to send a dynamic block's code lengths (symbols 0–15, 16, 17, 18) |
| **Level, strategy** | How hard zlib searches for matches (0 = store only, 1 fastest, 9 smallest); `FILTERED` prefers literals for noisy data, `HUFFMAN_ONLY` turns LZ77 off |
| **SYNC_FLUSH** | Emit everything so far and end on a byte boundary with an empty stored block (`00 00 ff ff`), so the receiver can decode it now |

## 3. The program: a DEFLATE decoder and encoder checked against `java.util.zip`
> **In one line:** an inflater written from the RFC decodes all 405 streams the JDK wrote (raw, zlib and gzip; levels 0–9; three strategies; flushes), a 150-line encoder writes streams the JDK's `Inflater` accepts, and each of 9 classic decoding bugs breaks between 42 and 405 streams.
>
> **Picture:** a conveyor of bits: a reader pulls bits off the low end of each byte, looks them up in a code book until it has a symbol, then either writes a byte or reaches back into the last 32 KiB of output and copies.

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

// Backend Day 109: DEFLATE (RFC 1951), zlib (RFC 1950) and gzip (RFC 1952) rebuilt and checked against java.util.zip.
public class DeflateLab {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---- the RFC 1951 tables ----
    static final int[] LBASE = {3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258};
    static final int[] LEXT = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0};
    static final int[] DBASE = {1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577};
    static final int[] DEXT = {0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13};
    static final int[] CLORDER = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};

    static final class Bad extends RuntimeException { Bad(String m) { super(m); } }

    // canonical Huffman code given only the code lengths: count per length + symbols sorted by (length, symbol)
    static final class Huff {
        final int[] count = new int[16]; final int[] sym;
        Huff(int[] len, int from, int n) {
            for (int i = 0; i < n; i++) count[len[from + i]]++;
            count[0] = 0; int left = 1;
            for (int l = 1; l <= 15; l++) { left <<= 1; left -= count[l]; if (left < 0) throw new Bad("over-subscribed code"); }
            int[] offs = new int[16]; for (int l = 1; l < 15; l++) offs[l + 1] = offs[l] + count[l];
            sym = new int[n]; for (int i = 0; i < n; i++) if (len[from + i] != 0) sym[offs[len[from + i]]++] = i;
        }
    }

    static final class Stats { int stored, fixed, dynamic, lits, matches; long matchBytes; int maxDist, maxLen; }

    // ---- the inflater ----
    static final class Inflate {
        final byte[] in; int pos; long bitbuf; int bitcnt; byte[] out = new byte[1 << 16]; int outLen; final Stats st = new Stats();
        Inflate(byte[] in, int pos) { this.in = in; this.pos = pos; }
        int bits(int need) {
            while (bitcnt < need) {
                if (pos >= in.length) throw new Bad("input ends early");
                int b = in[pos++] & 0xff; if (bug("BITS_MSB_FIRST")) b = Integer.reverse(b) >>> 24;
                bitbuf |= (long) b << bitcnt; bitcnt += 8;
            }
            int v = (int) (bitbuf & ((1L << need) - 1)); bitbuf >>>= need; bitcnt -= need; return v;
        }
        void put(int b) { if (outLen == out.length) out = Arrays.copyOf(out, out.length * 2); out[outLen++] = (byte) b; }
        int decode(Huff h) {                                 // codes are sent most significant bit first, one bit at a time
            int code = 0, first = 0, index = 0;
            for (int len = 1; len <= 15; len++) {
                code |= bits(1); int c = h.count[len];
                if (code - c < first) return h.sym[index + (code - first)];
                index += c; first += c; first <<= 1; code <<= 1;
            }
            throw new Bad("invalid code");
        }
        void stored() {
            if (!bug("STORED_NO_ALIGN")) { bitbuf = 0; bitcnt = 0; }   // the rest of the current byte is padding
            int len = bits(16), nlen = bits(16);
            if (len != (~nlen & 0xffff)) throw new Bad("stored length check fails");
            for (int i = 0; i < len; i++) put(bits(8));
        }
        void codes(Huff lit, Huff dist) {
            for (;;) {
                int s = decode(lit);
                if (s < 256) { put(s); st.lits++; continue; }
                if (s == 256) return;
                s -= 257; if (s >= 29) throw new Bad("invalid length symbol");
                int len = (s == 28 && bug("LENGTH_258_AS_EXTRA")) ? 227 + bits(5) : LBASE[s] + bits(LEXT[s]);
                int ds = decode(dist); if (ds >= 30) throw new Bad("invalid distance symbol");
                int d = DBASE[ds] + bits(bug("DIST_EXTRA_FROM_CODE_BELOW") ? DEXT[Math.max(ds - 1, 0)] : DEXT[ds]);
                if (d > outLen) throw new Bad("distance too far back");
                st.matches++; st.matchBytes += len; st.maxDist = Math.max(st.maxDist, d); st.maxLen = Math.max(st.maxLen, len);
                if (bug("BULK_COPY_OVERLAP")) {
                    while (outLen + len > out.length) out = Arrays.copyOf(out, out.length * 2);
                    System.arraycopy(out, outLen - d, out, outLen, len); outLen += len;
                } else for (int i = 0; i < len; i++) put(out[outLen - d]);   // byte by byte: a match may overlap itself
            }
        }
        static Huff fixedLit, fixedDist;
        static {
            int[] l = new int[288]; Arrays.fill(l, 0, 144, 8); Arrays.fill(l, 144, 256, 9); Arrays.fill(l, 256, 280, 7); Arrays.fill(l, 280, 288, 8);
            fixedLit = new Huff(l, 0, 288); int[] d = new int[30]; Arrays.fill(d, 5); fixedDist = new Huff(d, 0, 30);
        }
        int[] lastHeader;                                    // HLIT, HDIST, HCLEN of the last dynamic block (for the trace)
        int[] lastLengths;
        void dynamic() {
            int nlen = bits(5) + 257, ndist = bits(5) + 1, ncode = bits(4) + 4;
            if (nlen > 286 || ndist > 30) throw new Bad("too many length or distance symbols");
            lastHeader = new int[]{nlen, ndist, ncode};
            int[] cl = new int[19];
            for (int i = 0; i < ncode; i++) cl[bug("CLEN_ORDER_NATURAL") ? i : CLORDER[i]] = bits(3);
            Huff lencode = new Huff(cl, 0, 19);
            int[] lengths = new int[nlen + ndist]; int idx = 0;
            while (idx < nlen + ndist) {
                int sym = decode(lencode);
                if (sym < 16) { lengths[idx++] = sym; continue; }
                int val = 0, rep;
                if (sym == 16) { if (idx == 0) throw new Bad("repeat with no first length"); val = bug("REPEAT16_REPEATS_ZERO") ? 0 : lengths[idx - 1]; rep = 3 + bits(2); }
                else if (sym == 17) rep = 3 + bits(3); else rep = 11 + bits(7);
                if (idx + rep > nlen + ndist) throw new Bad("too many lengths");
                while (rep-- > 0) lengths[idx++] = val;
            }
            if (lengths[256] == 0) throw new Bad("no end-of-block code");
            lastLengths = lengths;
            codes(new Huff(lengths, 0, nlen), new Huff(lengths, nlen, ndist));
        }
        void run() {
            boolean last;
            do {
                last = bits(1) == 1; int type = bits(2);
                switch (type) {
                    case 0 -> { st.stored++; stored(); }
                    case 1 -> { st.fixed++; codes(fixedLit, fixedDist); }
                    case 2 -> { st.dynamic++; dynamic(); }
                    default -> throw new Bad("invalid block type");
                }
                if (bug("STOP_AFTER_FIRST_BLOCK")) last = true;
            } while (!last);
            bitbuf = 0; bitcnt = 0;                          // a wrapper's trailer starts on the next byte
        }
        byte[] result() { return Arrays.copyOf(out, outLen); }
    }

    static long adler32(byte[] b, int off, int len) {
        long a = 1, s = 0; int mod = bug("ADLER_MOD_65535") ? 65535 : 65521;
        while (len > 0) {
            int n = Math.min(len, 5552); len -= n;           // 5552 bytes can't overflow a long... or an int: the zlib NMAX
            while (n-- > 0) { a += b[off++] & 0xff; s += a; }
            a %= mod; s %= mod;
        }
        return s << 16 | a;
    }

    record Result(byte[] data, Stats st, int consumed) {}
    static Result inflateRaw(byte[] s) { Inflate f = new Inflate(s, 0); f.run(); return new Result(f.result(), f.st, f.pos); }
    static Result inflateZlib(byte[] s) {
        int cmf = s[0] & 0xff, flg = s[1] & 0xff;
        if ((cmf & 15) != 8 || (cmf >> 4) > 7) throw new Bad("not deflate / window too big");
        if (((cmf << 8) | flg) % 31 != 0) throw new Bad("header check fails");
        if ((flg & 0x20) != 0) throw new Bad("preset dictionary");
        Inflate f = new Inflate(s, 2); f.run(); byte[] d = f.result(); int p = f.pos;
        if (p + 4 > s.length) throw new Bad("trailer missing");
        long want = ((s[p] & 0xffL) << 24) | ((s[p + 1] & 0xff) << 16) | ((s[p + 2] & 0xff) << 8) | (s[p + 3] & 0xff);
        if (adler32(d, 0, d.length) != want) throw new Bad("Adler-32 mismatch");
        return new Result(d, f.st, p + 4);
    }
    static Result inflateGzip(byte[] s) {
        if ((s[0] & 0xff) != 0x1f || (s[1] & 0xff) != 0x8b || s[2] != 8) throw new Bad("not gzip");
        int flg = s[3] & 0xff, p = 10;
        if ((flg & 4) != 0) p += 2 + ((s[p] & 0xff) | (s[p + 1] & 0xff) << 8);
        if ((flg & 8) != 0) while (s[p++] != 0) { }
        if ((flg & 16) != 0) while (s[p++] != 0) { }
        if ((flg & 2) != 0) p += 2;
        Inflate f = new Inflate(s, p); f.run(); byte[] d = f.result(); p = f.pos;
        long crc = le32(s, p), size = le32(s, p + 4); CRC32 c = new CRC32(); c.update(d);
        if (c.getValue() != crc) throw new Bad("CRC-32 mismatch");
        if ((d.length & 0xffffffffL) != size) throw new Bad("ISIZE mismatch");
        return new Result(d, f.st, p + 8);
    }
    static long le32(byte[] s, int p) { return (s[p] & 0xffL) | (s[p + 1] & 0xffL) << 8 | (s[p + 2] & 0xffL) << 16 | (s[p + 3] & 0xffL) << 24; }

    // ---- the JDK side ----
    static byte[] deflate(byte[] data, int level, int strategy, boolean nowrap, int syncEvery) {
        Deflater d = new Deflater(level, nowrap); d.setStrategy(strategy);
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] buf = new byte[8192];
        if (syncEvery > 0) {
            for (int off = 0; off < data.length; off += syncEvery) {
                d.setInput(data, off, Math.min(syncEvery, data.length - off));
                int n; do { n = d.deflate(buf, 0, buf.length, Deflater.SYNC_FLUSH); bo.write(buf, 0, n); } while (n == buf.length);
            }
        } else d.setInput(data);
        d.finish(); while (!d.finished()) { int n = d.deflate(buf); bo.write(buf, 0, n); }
        d.end(); return bo.toByteArray();
    }
    static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(bo)) { g.write(data); }
        return bo.toByteArray();
    }
    static byte[] jdkInflate(byte[] s, boolean nowrap) throws DataFormatException {
        Inflater f = new Inflater(nowrap); f.setInput(s); ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] buf = new byte[8192];
        while (!f.finished()) {
            int n = f.inflate(buf); bo.write(buf, 0, n);
            if (n == 0 && !f.finished() && (f.needsInput() || f.needsDictionary())) { f.end(); throw new DataFormatException("input ends early"); }
        }
        f.end(); return bo.toByteArray();
    }

    // ---- my encoder: stored or fixed-Huffman blocks, greedy LZ77 with hash chains ----
    static final class BitW {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); long buf; int cnt;
        void bits(int v, int n) { buf |= (long) v << cnt; cnt += n; while (cnt >= 8) { bo.write((int) buf & 0xff); buf >>>= 8; cnt -= 8; } }
        void code(int code, int len) { bits(Integer.reverse(code) >>> (32 - len), len); }  // Huffman codes go most significant bit first
        void align() { if (cnt > 0) bits(0, 8 - cnt); }
    }
    static void fixedLitCode(BitW w, int v) {
        if (v < 144) w.code(0x30 + v, 8); else if (v < 256) w.code(0x190 + v - 144, 9); else if (v < 280) w.code(v - 256, 7); else w.code(0xc0 + v - 280, 8);
    }
    static int lenSym(int len) { int s = 28; while (LBASE[s] > len) s--; return s; }
    static int distSym(int d) { int s = 29; while (DBASE[s] > d) s--; return s; }
    static int fixedLitBits(int v) { return v < 144 ? 8 : v < 256 ? 9 : v < 280 ? 7 : 8; }
    static byte[] myDeflate(byte[] data, boolean zlib) {
        BitW w = new BitW();
        if (zlib) { w.bits(0x78, 8); w.bits(0x01, 8); }      // 0x7801: 32 KiB window, "fastest" level hint; 0x7801 % 31 == 0
        int[] head = new int[1 << 15], prev = new int[32768]; Arrays.fill(head, -1);
        int pos = 0; final int BLOCK = 65535;
        do {
            int end = Math.min(data.length, pos + BLOCK); List<int[]> toks = new ArrayList<>(); long cost = 3;
            int i = pos;
            while (i < end) {
                int bestLen = 0, bestDist = 0;
                if (i + 2 < data.length) {
                    int h = ((data[i] & 0xff) << 10 ^ (data[i + 1] & 0xff) << 5 ^ (data[i + 2] & 0xff)) & 0x7fff;
                    int cand = head[h], chain = 64;
                    while (cand >= 0 && i - cand <= 32768 && chain-- > 0) {
                        int l = 0, max = Math.min(258, data.length - i);
                        while (l < max && data[cand + l] == data[i + l]) l++;
                        if (l > bestLen) { bestLen = l; bestDist = i - cand; if (l == max) break; }
                        cand = prev[cand & 32767];
                    }
                }
                int step = bestLen >= 3 ? bestLen : 1;
                for (int k = i; k < i + step && k + 2 < data.length; k++) {   // insert every position, including inside a match
                    int h = ((data[k] & 0xff) << 10 ^ (data[k + 1] & 0xff) << 5 ^ (data[k + 2] & 0xff)) & 0x7fff;
                    prev[k & 32767] = head[h]; head[h] = k;
                }
                if (bestLen >= 3) {
                    int ls = lenSym(bestLen), ds = distSym(bestDist);
                    toks.add(new int[]{bestLen, bestDist}); cost += fixedLitBits(257 + ls) + LEXT[ls] + 5 + DEXT[ds];
                } else { toks.add(new int[]{data[i] & 0xff, 0}); cost += fixedLitBits(data[i] & 0xff); }
                i += step;
            }
            end = i;                                         // a match may run past the block end: the block ends after it
            cost += 7;                                       // end-of-block
            boolean last = end >= data.length;
            int n = end - pos; long storedCost = 3 + 7 + 32L + 8L * n;      // header, worst-case padding, LEN/NLEN, bytes
            if (n <= 65535 && storedCost < cost) {
                w.bits(last ? 1 : 0, 1); w.bits(0, 2); w.align(); w.bits(n, 16); w.bits(~n & 0xffff, 16);
                for (int k = pos; k < end; k++) w.bits(data[k] & 0xff, 8);
            } else {
                w.bits(last ? 1 : 0, 1); w.bits(1, 2);
                for (int[] t : toks) {
                    if (t[1] == 0) fixedLitCode(w, t[0]);
                    else {
                        int ls = lenSym(t[0]), ds = distSym(t[1]);
                        fixedLitCode(w, 257 + ls); w.bits(t[0] - LBASE[ls], LEXT[ls]); w.code(ds, 5); w.bits(t[1] - DBASE[ds], DEXT[ds]);
                    }
                }
                fixedLitCode(w, 256);
            }
            pos = end;
        } while (pos < data.length);
        w.align();
        if (zlib) { long a = adler32(data, 0, data.length); for (int k = 3; k >= 0; k--) w.bits((int) (a >>> (8 * k)) & 0xff, 8); }
        return w.bo.toByteArray();
    }

    // ---- the test corpus (deterministic) ----
    static final String[] WORDS = ("the of and to in is that for it as was with be by on not he this are or his from at which but have an they you were " +
        "her she there been one all would their we him has when who will more no if out so said what up its about into than them can only other new " +
        "some could time these two may then do first any my now such like our over man me even most made after also did many before must through back " +
        "years where much your way well down should because each just those people how too little state good very make world still own see men work " +
        "long get here between both life being under never day same another know while last might us great old year off come since against go came").split(" ");
    static byte[] text(Random r, int n) {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < n) { sb.append(WORDS[(int) Math.min(WORDS.length - 1, Math.abs(r.nextGaussian()) * 40)]); sb.append(r.nextInt(12) == 0 ? ".\n" : " "); }
        return sb.substring(0, n).getBytes(StandardCharsets.US_ASCII);
    }
    static byte[] log(Random r, int n) {
        StringBuilder sb = new StringBuilder(); String[] lv = {"INFO", "INFO", "INFO", "WARN", "ERROR", "DEBUG"}; String[] path = {"/api/orders", "/api/users", "/health", "/api/cart/items", "/login"};
        long t = 1_700_000_000_000L;
        while (sb.length() < n) {
            t += r.nextInt(5000);
            sb.append("{\"ts\":").append(t).append(",\"level\":\"").append(lv[r.nextInt(lv.length)]).append("\",\"path\":\"").append(path[r.nextInt(path.length)])
              .append("\",\"status\":").append(r.nextInt(10) == 0 ? 500 : 200).append(",\"ms\":").append(r.nextInt(900)).append(",\"user\":").append(r.nextInt(100000)).append("}\n");
        }
        return sb.substring(0, n).getBytes(StandardCharsets.US_ASCII);
    }
    record Item(String kind, byte[] data) {}
    static List<Item> corpus() {
        Random r = new Random(109); List<Item> c = new ArrayList<>();
        c.add(new Item("empty", new byte[0])); c.add(new Item("one", new byte[]{'A'}));
        c.add(new Item("short", "hello hello hello hello!".getBytes(StandardCharsets.US_ASCII)));
        for (int i = 0; i < 12; i++) c.add(new Item("text", text(r, 50 + r.nextInt(i < 6 ? 2000 : 60000))));
        for (int i = 0; i < 8; i++) c.add(new Item("log", log(r, 200 + r.nextInt(50000))));
        for (int i = 0; i < 6; i++) { byte[] b = new byte[1 + r.nextInt(40000)]; r.nextBytes(b); c.add(new Item("random", b)); }
        for (int i = 0; i < 4; i++) { byte[] b = new byte[1000 + r.nextInt(100000)]; int v = r.nextInt(3); for (int k = 0; k < b.length; k++) if (r.nextInt(5000) == 0) v = r.nextInt(3); else b[k] = (byte) v; c.add(new Item("runs", b)); }
        for (int i = 0; i < 6; i++) {
            int per = 1 + r.nextInt(300); byte[] unit = new byte[per]; r.nextBytes(unit); byte[] b = new byte[2000 + r.nextInt(30000)];
            for (int k = 0; k < b.length; k++) b[k] = r.nextInt(500) == 0 ? (byte) r.nextInt(256) : unit[k % per];
            c.add(new Item("period", b));
        }
        for (int i = 0; i < 4; i++) {                       // a random chunk seen again 30,000-32,768 bytes later: the longest distances
            byte[] b = new byte[70000]; r.nextBytes(b); int gap = 30000 + r.nextInt(2768); System.arraycopy(b, 1000, b, 1000 + gap, 5000);
            c.add(new Item("far", b));
        }
        c.add(new Item("big", text(r, 300_000))); c.add(new Item("biglog", log(r, 300_000)));
        return c;
    }
    record Cfg(String name, int level, int strategy, int wrap, int sync) {}   // wrap 0 raw, 1 zlib, 2 gzip stream
    static final Cfg[] CFGS = {
        new Cfg("raw L0", 0, Deflater.DEFAULT_STRATEGY, 0, 0), new Cfg("raw L1", 1, Deflater.DEFAULT_STRATEGY, 0, 0),
        new Cfg("raw L6", 6, Deflater.DEFAULT_STRATEGY, 0, 0), new Cfg("raw L9", 9, Deflater.DEFAULT_STRATEGY, 0, 0),
        new Cfg("raw L6 FILTERED", 6, Deflater.FILTERED, 0, 0), new Cfg("raw L6 HUFFMAN_ONLY", 6, Deflater.HUFFMAN_ONLY, 0, 0),
        new Cfg("raw L6 SYNC_FLUSH/4KiB", 6, Deflater.DEFAULT_STRATEGY, 0, 4096),
        new Cfg("zlib L6", 6, Deflater.DEFAULT_STRATEGY, 1, 0), new Cfg("GZIPOutputStream", -1, 0, 2, 0)};
    static byte[] make(Cfg c, byte[] d) throws IOException { return c.wrap == 2 ? gzip(d) : deflate(d, c.level, c.strategy, c.wrap == 0, c.sync); }
    static Result inflate(Cfg c, byte[] s) { return c.wrap == 0 ? inflateRaw(s) : c.wrap == 1 ? inflateZlib(s) : inflateGzip(s); }

    static String hex(byte[] b, int n) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < Math.min(n, b.length); i++) sb.append(String.format("%02x ", b[i] & 0xff)); return sb.toString().trim(); }
    static String f(long v) { return String.format("%,d", v); }

    public static void main(String[] args) throws Exception {
        String dump = args.length > 0 ? args[0] : null;
        System.out.println("== 1. One stream traced: \"hello hello hello hello!\" through Deflater(6, nowrap) ==");
        byte[] hello = "hello hello hello hello!".getBytes(StandardCharsets.US_ASCII);
        byte[] hs = deflate(hello, 6, Deflater.DEFAULT_STRATEGY, true, 0);
        System.out.println("24 bytes in, " + hs.length + " bytes out: " + hex(hs, 64));
        {
            Inflate fl = new Inflate(hs, 0); boolean last = fl.bits(1) == 1; int type = fl.bits(2);
            System.out.println("first 3 bits (read from the low end of byte 0): BFINAL=" + (last ? 1 : 0) + ", BTYPE=" + type + " (" + (type == 1 ? "fixed Huffman" : type == 2 ? "dynamic Huffman" : "stored") + ")");
            StringBuilder toks = new StringBuilder(); int bitsUsed;
            for (;;) {
                int s = fl.decode(Inflate.fixedLit);
                if (s < 256) { toks.append('\'').append((char) s).append("' "); fl.put(s); continue; }
                if (s == 256) { toks.append("END"); break; }
                int ls = s - 257, len = LBASE[ls] + fl.bits(LEXT[ls]); int ds = fl.decode(Inflate.fixedDist), d = DBASE[ds] + fl.bits(DEXT[ds]);
                toks.append("<symbol ").append(s).append(" + ").append(LEXT[ls]).append(" extra = length ").append(len).append(", distance code ").append(ds).append(" + ").append(DEXT[ds]).append(" extra = distance ").append(d).append("> ");
                for (int i = 0; i < len; i++) fl.put(fl.out[fl.outLen - d]);
            }
            bitsUsed = fl.pos * 8 - fl.bitcnt;
            System.out.println("tokens: " + toks);
            System.out.println("decoded: \"" + new String(fl.result(), StandardCharsets.US_ASCII) + "\" using " + bitsUsed + " bits of " + hs.length * 8 + " (the rest of the last byte is padding)");
            System.out.println("the match copies 16 bytes from 6 back: it overlaps itself (bytes it writes are bytes it then reads), so it must be copied byte by byte");
        }

        System.out.println();
        System.out.println("== 2. The three block types, as Deflater chooses them ==");
        Random tr = new Random(7);
        byte[] rnd = new byte[300]; tr.nextBytes(rnd);
        byte[] txt = text(new Random(8), 4000);
        Object[][] demo = {{"300 random bytes, level 6", rnd, 6}, {"300 random bytes, level 0", rnd, 0}, {"4,000 bytes of text, level 6", txt, 6}, {"the same text, HUFFMAN_ONLY", txt, -6}};
        for (Object[] dm : demo) {
            byte[] d = (byte[]) dm[1]; int lv = (Integer) dm[2];
            byte[] s = deflate(d, Math.abs(lv), lv < 0 ? Deflater.HUFFMAN_ONLY : Deflater.DEFAULT_STRATEGY, true, 0);
            Inflate fl = new Inflate(s, 0); fl.run();
            String types = (fl.st.stored > 0 ? fl.st.stored + " stored " : "") + (fl.st.fixed > 0 ? fl.st.fixed + " fixed " : "") + (fl.st.dynamic > 0 ? fl.st.dynamic + " dynamic " : "");
            System.out.printf("%-30s -> %,6d bytes, blocks: %s| literals %,d, matches %,d covering %,d bytes%n", dm[0], s.length, types, fl.st.lits, fl.st.matches, fl.st.matchBytes);
            if (fl.lastHeader != null) {
                int[] L = fl.lastLengths; int nlen = fl.lastHeader[0]; int[] cnt = new int[16]; for (int i = 0; i < nlen; i++) cnt[L[i]]++;
                StringBuilder sb = new StringBuilder(); for (int l = 1; l <= 15; l++) if (cnt[l] > 0) sb.append(l).append(':').append(cnt[l]).append(' ');
                int lenE = L['e'], lenSp = L[' '], lenQ = L['q'], lenEob = L[256];
                System.out.printf("   header: HLIT %d, HDIST %d, HCLEN %d | literal/length code lengths (length:symbols) %s| ' '=%d bits, 'e'=%d, 'q'=%d, end-of-block=%d%n",
                    fl.lastHeader[0], fl.lastHeader[1], fl.lastHeader[2], sb, lenSp, lenE, lenQ, lenEob);
            }
        }

        System.out.println();
        System.out.println("== 3. My inflater against java.util.zip on a corpus ==");
        List<Item> corpus = corpus(); long totalIn = 0; Map<String, Integer> kinds = new LinkedHashMap<>();
        for (Item it : corpus) { totalIn += it.data.length; kinds.merge(it.kind, 1, Integer::sum); }
        System.out.println(corpus.size() + " inputs, " + f(totalIn) + " bytes: " + kinds);
        DataOutputStream dos = dump == null ? null : new DataOutputStream(new BufferedOutputStream(new FileOutputStream(dump + "/streams.bin")));
        PrintWriter stw = dump == null ? null : new PrintWriter(dump + "/java_stats.txt");
        if (dos != null) { dos.writeInt(corpus.size()); for (Item it : corpus) { dos.writeInt(it.data.length); dos.write(it.data); } }
        List<byte[]> streams = new ArrayList<>(); List<Integer> streamItem = new ArrayList<>(), streamCfg = new ArrayList<>();
        System.out.println("config                    streams    bytes out  stored fixed dynamic   literals    matches   longest dist  my inflater  JDK Inflater");
        int allOk = 0, all = 0;
        for (int ci = 0; ci < CFGS.length; ci++) {
            Cfg c = CFGS[ci]; long out = 0; int okMine = 0, okJdk = 0; Stats sum = new Stats();
            for (int ii = 0; ii < corpus.size(); ii++) {
                byte[] d = corpus.get(ii).data, s = make(c, d); streams.add(s); streamItem.add(ii); streamCfg.add(ci); out += s.length;
                Result res = inflate(c, s);
                if (Arrays.equals(res.data, d) && res.consumed == s.length) okMine++;
                byte[] j = c.wrap == 2 ? new GZIPInputStream(new ByteArrayInputStream(s)).readAllBytes() : jdkInflate(s, c.wrap == 0);
                if (Arrays.equals(j, d)) okJdk++;
                sum.stored += res.st.stored; sum.fixed += res.st.fixed; sum.dynamic += res.st.dynamic; sum.lits += res.st.lits; sum.matches += res.st.matches;
                sum.maxDist = Math.max(sum.maxDist, res.st.maxDist);
                if (dos != null) { dos.writeByte(c.wrap); dos.writeInt(ii); dos.writeInt(s.length); dos.write(s); }
                if (stw != null) stw.printf("%d %d %d %d %d %d %d %d %d%n", streams.size() - 1, res.st.stored, res.st.fixed, res.st.dynamic, res.st.lits, res.st.matches, res.st.matchBytes, res.st.maxDist, res.st.maxLen);
            }
            all += corpus.size(); allOk += okMine;
            System.out.printf("%-24s %8d %12s %7d %5d %7d %10s %10s %14s %8d/%d %9d/%d%n", c.name, corpus.size(), f(out), sum.stored, sum.fixed, sum.dynamic, f(sum.lits), f(sum.matches), f(sum.maxDist), okMine, corpus.size(), okJdk, corpus.size());
        }
        System.out.println("my inflater reproduced " + allOk + " of " + all + " streams exactly and stopped on the last byte of each");
        byte[] e6 = deflate(new byte[0], 6, 0, true, 0), z6 = deflate(new byte[0], 6, 0, false, 0), g0 = gzip(new byte[0]);
        System.out.println("empty input: raw " + hex(e6, 9) + " | zlib " + hex(z6, 16) + " | gzip " + hex(g0, 30));
        byte[] sy = deflate("abc".getBytes(), 6, 0, true, 4096);
        System.out.println("SYNC_FLUSH after \"abc\" then finish: " + hex(sy, 30) + "  (00 00 ff ff = an empty stored block, LEN 0 and NLEN 0xffff)");
        System.out.print("zlib header for levels 0-9:");
        for (int lv = 0; lv <= 9; lv++) { byte[] z = deflate(new byte[]{1}, lv, 0, false, 0); System.out.print(" " + lv + "=" + hex(z, 2).replace(" ", "")); }
        System.out.println("  ((CMF*256+FLG) % 31 == 0 for all: " + checkHeaders() + ")");
        byte[] gz = gzip("x".getBytes());
        System.out.println("GZIPOutputStream header: " + hex(gz, 10) + " | trailer: CRC-32 " + hex(Arrays.copyOfRange(gz, gz.length - 8, gz.length - 4), 4) + " (little-endian), ISIZE " + hex(Arrays.copyOfRange(gz, gz.length - 4, gz.length), 4));
        long adlerOk = 0, adlerN = 0;
        for (Item it : corpus) for (int k = 0; k < 4; k++) {
            int off = it.data.length == 0 ? 0 : (k * 7919) % it.data.length, len = it.data.length - off; Adler32 a = new Adler32(); a.update(it.data, off, len);
            adlerN++; if (a.getValue() == adler32(it.data, off, len)) adlerOk++;
        }
        byte[] ff = new byte[10_000_000]; Arrays.fill(ff, (byte) 0xff); Adler32 a = new Adler32(); a.update(ff);
        byte[] zeros = new byte[10_000_000];
        for (int lv : new int[]{1, 9}) { byte[] z = deflate(zeros, lv, 0, true, 0); System.out.printf("10,000,000 zero bytes at level %d -> %,d bytes (%,d : 1)%n", lv, z.length, zeros.length / z.length); }
        System.out.println("Adler-32 port vs java.util.zip.Adler32: " + adlerOk + "/" + adlerN + " slices equal; 10 MB of 0xff: " + Long.toHexString(adler32(ff, 0, ff.length)) + " vs " + Long.toHexString(a.getValue()));

        System.out.println();
        System.out.println("== 4. My encoder (stored or fixed Huffman per block, greedy LZ77) decoded by java.util.zip.Inflater ==");
        long mine = 0, l1 = 0, l6 = 0, l9 = 0, h6 = 0; int okE = 0, okZ = 0, okSelf = 0;
        for (Item it : corpus) {
            byte[] e = myDeflate(it.data, false), z = myDeflate(it.data, true);
            if (Arrays.equals(jdkInflate(e, true), it.data)) okE++;
            if (Arrays.equals(jdkInflate(z, false), it.data)) okZ++;
            if (Arrays.equals(inflateRaw(e).data, it.data)) okSelf++;
            if (dos != null) { dos.writeByte(3); dos.writeInt(corpus.indexOf(it)); dos.writeInt(z.length); dos.write(z); }
            mine += e.length; l1 += deflate(it.data, 1, 0, true, 0).length; l6 += deflate(it.data, 6, 0, true, 0).length; l9 += deflate(it.data, 9, 0, true, 0).length;
            h6 += deflate(it.data, 6, Deflater.HUFFMAN_ONLY, true, 0).length;
        }
        System.out.println("raw streams decoded by Inflater(nowrap): " + okE + "/" + corpus.size() + "; zlib streams by Inflater(): " + okZ + "/" + corpus.size() + "; by my inflater: " + okSelf + "/" + corpus.size());
        System.out.printf("total size, %s bytes in: mine %s | Deflater L1 %s | L6 %s | L9 %s | L6 HUFFMAN_ONLY %s%n", f(totalIn), f(mine), f(l1), f(l6), f(l9), f(h6));
        for (String k : new String[]{"big", "biglog", "random"}) {
            Item it = corpus.stream().filter(x -> x.kind.equals(k)).findFirst().get();
            System.out.printf("  %-7s %,8d bytes: mine %,8d | L1 %,8d | L6 %,8d | L9 %,8d%n", k, it.data.length, myDeflate(it.data, false).length,
                deflate(it.data, 1, 0, true, 0).length, deflate(it.data, 6, 0, true, 0).length, deflate(it.data, 9, 0, true, 0).length);
        }
        if (dos != null) { dos.writeByte(255); dos.close(); stw.close(); }

        System.out.println();
        System.out.println("== 5. Planted bugs in my inflater (each run over all " + streams.size() + " streams) ==");
        String[] bugs = {"BITS_MSB_FIRST", "LENGTH_258_AS_EXTRA", "DIST_EXTRA_FROM_CODE_BELOW", "BULK_COPY_OVERLAP", "STORED_NO_ALIGN", "REPEAT16_REPEATS_ZERO", "CLEN_ORDER_NATURAL", "STOP_AFTER_FIRST_BLOCK", "ADLER_MOD_65535"};
        int caught = 0;
        for (String b : bugs) {
            BUGS.clear(); BUGS.add(b); int wrong = 0, thrown = 0; Map<String, Integer> why = new TreeMap<>();
            for (int si = 0; si < streams.size(); si++) {
                Cfg c = CFGS[streamCfg.get(si)]; byte[] d = corpus.get(streamItem.get(si)).data;
                try { Result res = inflate(c, streams.get(si)); if (!Arrays.equals(res.data, d) || res.consumed != streams.get(si).length) { wrong++; why.merge("wrong output", 1, Integer::sum); } }
                catch (Bad | ArrayIndexOutOfBoundsException | NegativeArraySizeException e) { thrown++; why.merge(e instanceof Bad ? e.getMessage() : e.getClass().getSimpleName(), 1, Integer::sum); }
            }
            BUGS.clear(); if (wrong + thrown > 0) caught++;
            System.out.printf("%-27s %3d streams fail (%s)%n", b, wrong + thrown, why.toString().replace("{", "").replace("}", ""));
        }
        System.out.println("caught " + caught + " of " + bugs.length);

        System.out.println();
        System.out.println("== 6. Corruption: flip one bit of a zlib stream (text, 20,000 bytes), every 7th bit position ==");
        byte[] base = deflate(text(new Random(9), 20000), 6, 0, false, 0), orig = text(new Random(9), 20000);
        Map<String, Integer> mineWhy = new TreeMap<>(), jdkWhy = new TreeMap<>(); int flips = 0, agree = 0;
        for (int bit = 0; bit < base.length * 8; bit += 7) {
            byte[] s = base.clone(); s[bit / 8] ^= (byte) (1 << (bit % 8)); flips++;
            String m, j;
            try { byte[] d = inflateZlib(s).data; m = Arrays.equals(d, orig) ? "decoded correctly" : "WRONG DATA ACCEPTED"; } catch (Bad e) { m = e.getMessage(); } catch (RuntimeException e) { m = "exception " + e.getClass().getSimpleName(); }
            try { byte[] d = jdkInflate(s, false); j = Arrays.equals(d, orig) ? "decoded correctly" : "WRONG DATA ACCEPTED"; } catch (DataFormatException e) { j = String.valueOf(e.getMessage()); }
            mineWhy.merge(m, 1, Integer::sum); jdkWhy.merge(j, 1, Integer::sum);
            if (m.equals("decoded correctly") == j.equals("decoded correctly")) agree++;
        }
        System.out.println(flips + " flips of " + base.length * 8 + " bits");
        System.out.println("  mine: " + mineWhy);
        System.out.println("  JDK:  " + jdkWhy);
        System.out.println("  both decoders accepted or rejected the same flips: " + agree + "/" + flips);
    }
    static boolean checkHeaders() { for (int lv = 0; lv <= 9; lv++) { byte[] z = deflate(new byte[]{1}, lv, 0, false, 0); if ((((z[0] & 0xff) << 8) | (z[1] & 0xff)) % 31 != 0) return false; } return true; }
}
```

Real output (JDK 21):

```text
== 1. One stream traced: "hello hello hello hello!" through Deflater(6, nowrap) ==
24 bytes in, 11 bytes out: cb 48 cd c9 c9 57 c8 40 27 15 01
first 3 bits (read from the low end of byte 0): BFINAL=1, BTYPE=1 (fixed Huffman)
tokens: 'h' 'e' 'l' 'l' 'o' ' ' 'h' <symbol 267 + 1 extra = length 16, distance code 4 + 1 extra = distance 6> '!' END
decoded: "hello hello hello hello!" using 88 bits of 88 (the rest of the last byte is padding)
the match copies 16 bytes from 6 back: it overlaps itself (bytes it writes are bytes it then reads), so it must be copied byte by byte

== 2. The three block types, as Deflater chooses them ==
300 random bytes, level 6      ->    305 bytes, blocks: 1 stored | literals 0, matches 0 covering 0 bytes
300 random bytes, level 0      ->    305 bytes, blocks: 1 stored | literals 0, matches 0 covering 0 bytes
4,000 bytes of text, level 6   ->  1,514 bytes, blocks: 1 dynamic | literals 381, matches 667 covering 3,619 bytes
   header: HLIT 268, HDIST 24, HCLEN 14 | literal/length code lengths (length:symbols) 3:3 4:3 5:6 6:13 7:4 8:2 9:1 10:6 | ' '=6 bits, 'e'=5, 'q'=0, end-of-block=10
the same text, HUFFMAN_ONLY    ->  2,044 bytes, blocks: 1 dynamic | literals 4,000, matches 0 covering 0 bytes
   header: HLIT 257, HDIST 2, HCLEN 18 | literal/length code lengths (length:symbols) 2:1 4:7 5:7 6:5 7:1 8:1 9:1 10:1 11:1 12:2 | ' '=2 bits, 'e'=4, 'q'=0, end-of-block=12

== 3. My inflater against java.util.zip on a corpus ==
45 inputs, 1,752,365 bytes: {empty=1, one=1, short=1, text=12, log=8, random=6, runs=4, period=6, far=4, big=1, biglog=1}
config                    streams    bytes out  stored fixed dynamic   literals    matches   longest dist  my inflater  JDK Inflater
raw L0                         45    1,752,700      67     0       0          0          0              0       45/45        45/45
raw L1                         45      655,996      21     4      40     77,101    161,883         32,504       45/45        45/45
raw L6                         45      598,112      21     3      39    107,598     98,139         32,505       45/45        45/45
raw L9                         45      591,266      21     4      38    110,799     94,020         32,505       45/45        45/45
raw L6 FILTERED                45      597,025      21     3      41    156,745     83,979         32,505       45/45        45/45
raw L6 HUFFMAN_ONLY            45    1,054,217      29     3     104  1,385,641          0              0       45/45        45/45
raw L6 SYNC_FLUSH/4KiB         45      606,020     539    80     334     67,256     98,231         32,505       45/45        45/45
zlib L6                        45      598,382      21     3      39    107,598     98,139         32,505       45/45        45/45
GZIPOutputStream               45      598,922      21     3      39    107,598     98,139         32,505       45/45        45/45
my inflater reproduced 405 of 405 streams exactly and stopped on the last byte of each
empty input: raw 03 00 | zlib 78 9c 03 00 00 00 00 01 | gzip 1f 8b 08 00 00 00 00 00 00 ff 03 00 00 00 00 00 00 00 00 00
SYNC_FLUSH after "abc" then finish: 4a 4c 4a 06 00 00 00 ff ff 03 00  (00 00 ff ff = an empty stored block, LEN 0 and NLEN 0xffff)
zlib header for levels 0-9: 0=7801 1=7801 2=785e 3=785e 4=785e 5=785e 6=789c 7=78da 8=78da 9=78da  ((CMF*256+FLG) % 31 == 0 for all: true)
GZIPOutputStream header: 1f 8b 08 00 00 00 00 00 00 ff | trailer: CRC-32 83 16 dc 8c (little-endian), ISIZE 01 00 00 00
10,000,000 zero bytes at level 1 -> 43,649 bytes (229 : 1)
10,000,000 zero bytes at level 9 -> 9,732 bytes (1,027 : 1)
Adler-32 port vs java.util.zip.Adler32: 180/180 slices equal; 10 MB of 0xff: afe3d1db vs afe3d1db

== 4. My encoder (stored or fixed Huffman per block, greedy LZ77) decoded by java.util.zip.Inflater ==
raw streams decoded by Inflater(nowrap): 45/45; zlib streams by Inflater(): 45/45; by my inflater: 45/45
total size, 1,752,365 bytes in: mine 692,424 | Deflater L1 655,996 | L6 598,112 | L9 591,266 | L6 HUFFMAN_ONLY 1,054,217
  big      300,000 bytes: mine  127,151 | L1  115,718 | L6   94,507 | L9   93,251
  biglog   300,000 bytes: mine   56,773 | L1   57,809 | L6   43,905 | L9   40,341
  random    13,277 bytes: mine   13,282 | L1   13,282 | L6   13,282 | L9   13,282

== 5. Planted bugs in my inflater (each run over all 405 streams) ==
BITS_MSB_FIRST              405 streams fail (Adler-32 mismatch=1, CRC-32 mismatch=1, distance too far back=53, input ends early=70, invalid block type=101, invalid code=27, invalid length symbol=1, over-subscribed code=53, repeat with no first length=18, stored length check fails=75, wrong output=5)
LENGTH_258_AS_EXTRA          98 streams fail (Adler-32 mismatch=3, CRC-32 mismatch=3, distance too far back=60, input ends early=9, invalid block type=4, invalid code=1, stored length check fails=4, wrong output=14)
DIST_EXTRA_FROM_CODE_BELOW  248 streams fail (Adler-32 mismatch=7, ArrayIndexOutOfBoundsException=1, CRC-32 mismatch=7, distance too far back=174, input ends early=28, invalid block type=3, invalid code=1, stored length check fails=1, wrong output=26)
BULK_COPY_OVERLAP           215 streams fail (Adler-32 mismatch=31, CRC-32 mismatch=31, wrong output=153)
STORED_NO_ALIGN             158 streams fail (invalid block type=2, invalid code=1, invalid length symbol=1, over-subscribed code=2, stored length check fails=151, wrong output=1)
REPEAT16_REPEATS_ZERO       201 streams fail (distance too far back=32, invalid code=169)
CLEN_ORDER_NATURAL          281 streams fail (input ends early=14, invalid code=2, no end-of-block code=30, over-subscribed code=214, too many lengths=21)
STOP_AFTER_FIRST_BLOCK      126 streams fail (Adler-32 mismatch=8, CRC-32 mismatch=8, wrong output=110)
ADLER_MOD_65535              42 streams fail (Adler-32 mismatch=42)
caught 9 of 9

== 6. Corruption: flip one bit of a zlib stream (text, 20,000 bytes), every 7th bit position ==
7935 flips of 55544 bits
  mine: {Adler-32 mismatch=6352, decoded correctly=3, distance too far back=1521, header check fails=1, input ends early=10, invalid code=12, no end-of-block code=3, not deflate / window too big=2, over-subscribed code=14, too many lengths=17}
  JDK:  {decoded correctly=3, incorrect data check=6352, incorrect header check=3, input ends early=10, invalid bit length repeat=17, invalid code -- missing end-of-block=3, invalid code lengths set=6, invalid distance too far back=1519, invalid distances set=11, invalid literal/lengths set=11}
  both decoders accepted or rejected the same flips: 7935/7935
```

**What the output shows:**
- **The trace (section 1):** `Deflater` wrote 24 bytes as 11. The first byte `cb` is 11001011 in binary; reading from its low end gives `BFINAL` = 1 and `BTYPE` = 01, a fixed block. Then 7 literals, **one match of length 16 at distance 6** (symbol 267 means lengths 15–16 with 1 extra bit; distance symbol 4 means 5–6 with 1 extra bit), the literal `!` and end-of-block. The match starts right after the second `h` and copies from 6 bytes back (the first `e`); of the 16 bytes it copies, the last 10 were written by the copy itself. All 88 bits are used; with fewer, the last byte would be padded with zeros.
- **Block types (section 2):**
  - 300 random bytes: a **stored** block at level 6 as at level 0 (305 bytes: 300 + 5). Storing costs 5 bytes per stored block, and a stored block holds at most 65,535 bytes (zlib often makes them smaller), plus the wrapper.
  - 4,000 bytes of text: **dynamic**. Its header sends 268 literal/length code lengths (no symbol above 267 is used) and 24 distance lengths, using 14 of the 19 code-length lengths. Space gets a 6-bit code here, because most spaces end up inside matches; with `HUFFMAN_ONLY` (no matches) space gets **2 bits** and `e` 4. `q` never occurs, so its length is 0: it has no code.
- **The corpus (section 3):** 45 inputs (text, JSON logs, random bytes, long runs, short periods, a chunk repeated 30,000–32,768 bytes later, two 300 KB files) times 9 configurations: **405 of 405 streams decoded exactly**, each ending on its last byte. Some details:
  - Level 0 writes only stored blocks (67 for 45 inputs: big inputs need several), 335 bytes more than the input in total.
  - Level 1 finds more but shorter matches than level 6 (161,883 vs 98,139) and is 10% larger; level 9 is only 1% smaller than level 6.
  - `HUFFMAN_ONLY` has no matches at all and is 76% larger than level 6 (1,054,217 vs 598,112 bytes).
  - `SYNC_FLUSH` every 4 KiB gives 539 stored blocks instead of 21 (each flush ends with an empty stored block, and incompressible data is now stored 4 KiB at a time) and 334 dynamic blocks instead of 39, each with its own code table. That costs 1.3% in size; matches can still reach back across a flush.
  - The longest distance used is 32,505, close to the 32,768 limit (the "far" inputs).
  - zlib adds 6 bytes per stream (598,382 − 598,112 = 270 = 45 × 6) and gzip 18.
- **Fixed byte patterns:** the empty input is `03 00` raw (a final fixed block holding only end-of-block); zlib adds `78 9c` and the Adler-32 of nothing, `00 00 00 01`; gzip's header is `1f 8b 08 00 00000000 00 ff` (no flags, no time, OS = 255 "unknown"), and its trailer is a CRC-32 and a length of 0. `SYNC_FLUSH` writes `00 00 ff ff`. The second zlib byte gives the level hint: 01 for levels 0–1, 5e for 2–5, 9c for 6, da for 7–9.
- **10 MB of zeros becomes 9,732 bytes at level 9 (1,027 : 1)**, close to the format's limit of about 1,032 : 1 (a 258-byte match in 2 bits, as I know the figure). A 10 KB upload can inflate to 10 MB, and nesting multiplies that: section 5 covers the defence.
- **My encoder (section 4):** greedy LZ77 with hash chains (64 candidates at most) and only stored or fixed blocks. The JDK decodes all 45 raw and all 45 zlib streams. It is 5.6% larger than level 1 overall: on text it loses because fixed codes can't adapt to the letter frequencies (127,151 vs 115,718 bytes), while on the JSON logs it beats level 1 (56,773 vs 57,809) because it searches longer chains. Level 6 is better than both: dynamic codes plus lazy matching.
- **The planted bugs (section 5), all caught:**
  - `BITS_MSB_FIRST` (reading each byte from the top bit) breaks all 405 streams, most of them at once with nonsense block types.
  - `LENGTH_258_AS_EXTRA` (treating symbol 285 as "227 plus 5 extra bits" like 284) only matters for streams that contain a 258-byte match: 98 of 405.
  - `DIST_EXTRA_FROM_CODE_BELOW` (an off-by-one in the extra-bits table) breaks 248; most are caught as "distance too far back".
  - `BULK_COPY_OVERLAP` (copying a match with `System.arraycopy`, which behaves as if the source were copied first) breaks 215: every stream with a match longer than its distance. 153 of them **decode without any error and give wrong bytes**; only the zlib and gzip streams catch it, by their checksums. Raw DEFLATE has no checksum.
  - `STORED_NO_ALIGN` breaks all 158 streams that contain a stored block.
  - `REPEAT16_REPEATS_ZERO`, `CLEN_ORDER_NATURAL` (the code-length lengths read in the order 0, 1, 2, … instead of 16, 17, 18, 0, 8, …) break dynamic blocks: 201 and 281 streams.
  - `STOP_AFTER_FIRST_BLOCK` breaks the 126 streams with more than one block.
  - `ADLER_MOD_65535` breaks 42 zlib streams: all except the three shortest inputs, whose sums never reach 65,521.
- **Corruption (section 6):** flipping one bit in a 6,943-byte zlib stream, every 7th position:
  - 6,352 flips decode to wrong data that **only the Adler-32 catches** ("incorrect data check" in the JDK's words);
  - 1,580 are rejected earlier: a bad header, invalid codes, distances too far back, bad code-length sets or a short input;
  - **3 flips decode to the original bytes**. I looked at them afterwards with a small test (not part of the lab): the token counts and match lengths are unchanged, so the flip changed a distance's bits to another earlier copy of the same bytes. The data is right, so the checksum rightly passes.
  - Both decoders accepted and rejected exactly the same flips; only their error messages differ.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent Python check for Backend Day 109 (DeflateLab).
# Usage: java DeflateLab DIR > lab.txt ; python3 xcheck.py DIR lab.txt
# Its own inflater (bit position counter, canonical codes in a dict keyed by (length, code)), Python's zlib (the C library)
# as a second opinion, per-stream statistics against the Java ones, and the 9 planted bugs re-implemented here.
import sys, struct, zlib, re
from multiprocessing import Pool
LB = [3,4,5,6,7,8,9,10,11,13,15,17,19,23,27,31,35,43,51,59,67,83,99,115,131,163,195,227,258]
LE = [0]*8 + [1]*4 + [2]*4 + [3]*4 + [4]*4 + [5]*4 + [0]
DB = [1,2,3,4,5,7,9,13,17,25,33,49,65,97,129,193,257,385,513,769,1025,1537,2049,3073,4097,6145,8193,12289,16385,24577]
DE = [0, 0] + [(i - 2) // 2 for i in range(2, 30)]
ORDER = [16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1,15]
assert DE[4] == 1 and DE[29] == 13 and LE[8] == 1 and LE[27] == 5

class Bad(Exception): pass

def canon(lengths):                                   # RFC 1951 3.2.2: bl_count, next_code, then codes in symbol order
    bl = [0] * 16
    for l in lengths: bl[l] += 1
    bl[0] = 0; left = 1
    for l in range(1, 16):
        left = left * 2 - bl[l]
        if left < 0: raise Bad('over-subscribed')
    code, nxt = 0, [0] * 16
    for l in range(1, 16): code = (code + bl[l - 1]) << 1; nxt[l] = code
    table = {}
    for s, l in enumerate(lengths):
        if l: table[(l, nxt[l])] = s; nxt[l] += 1
    return table

FIXED_LIT = canon([8] * 144 + [9] * 112 + [7] * 24 + [8] * 8)
FIXED_DIST = canon([5] * 30)

class Inf:
    def __init__(self, s, byte, bug):
        self.s, self.p, self.bug = s, byte * 8, bug; self.out = bytearray()
        self.st = [0, 0, 0, 0, 0, 0, 0, 0]               # stored fixed dynamic lits matches matchbytes maxdist maxlen
    def bit(self):
        q = self.p >> 3
        if q >= len(self.s): raise Bad('ends')
        k = self.p & 7; self.p += 1
        return (self.s[q] >> (7 - k if self.bug == 'BITS_MSB_FIRST' else k)) & 1
    def bits(self, n):
        v = 0
        for i in range(n): v |= self.bit() << i
        return v
    def sym(self, t):
        code = 0
        for l in range(1, 16):
            code = code << 1 | self.bit()
            if (l, code) in t: return t[(l, code)]
        raise Bad('invalid code')
    def block_codes(self, lit, dist):
        out, st = self.out, self.st
        while True:
            s = self.sym(lit)
            if s < 256: out.append(s); st[3] += 1; continue
            if s == 256: return
            s -= 257
            if s >= 29: raise Bad('length symbol')
            n = 227 + self.bits(5) if (s == 28 and self.bug == 'LENGTH_258_AS_EXTRA') else LB[s] + self.bits(LE[s])
            ds = self.sym(dist)
            if ds >= 30: raise Bad('distance symbol')
            d = DB[ds] + self.bits(DE[max(ds - 1, 0)] if self.bug == 'DIST_EXTRA_FROM_CODE_BELOW' else DE[ds])
            if d > len(out): raise Bad('too far')
            st[4] += 1; st[5] += n; st[6] = max(st[6], d); st[7] = max(st[7], n)
            if self.bug == 'BULK_COPY_OVERLAP':      # System.arraycopy copies as if through a temporary array; unwritten bytes are 0
                src = out[len(out) - d:len(out) - d + n]; out += src + bytes(n - len(src))
            elif d >= n: out += out[len(out) - d:len(out) - d + n]
            else:
                for _ in range(n): out.append(out[-d])
    def run(self):
        while True:
            last = self.bit(); t = self.bits(2)
            if t == 0:
                self.st[0] += 1
                if self.bug != 'STORED_NO_ALIGN': self.p = (self.p + 7) // 8 * 8
                n, nn = self.bits(16), self.bits(16)
                if n != (~nn & 0xffff): raise Bad('stored check')
                if self.p % 8 == 0 and self.bug != 'BITS_MSB_FIRST':
                    q = self.p // 8
                    if q + n > len(self.s): raise Bad('ends')
                    self.out += self.s[q:q + n]; self.p += 8 * n
                else:
                    for _ in range(n): self.out.append(self.bits(8))
            elif t == 1:
                self.st[1] += 1; self.block_codes(FIXED_LIT, FIXED_DIST)
            elif t == 2:
                self.st[2] += 1
                hlit, hdist, hclen = self.bits(5) + 257, self.bits(5) + 1, self.bits(4) + 4
                if hlit > 286 or hdist > 30: raise Bad('counts')
                cl = [0] * 19
                for i in range(hclen): cl[i if self.bug == 'CLEN_ORDER_NATURAL' else ORDER[i]] = self.bits(3)
                ct = canon(cl); L = []
                while len(L) < hlit + hdist:
                    s = self.sym(ct)
                    if s < 16: L.append(s); continue
                    if s == 16:
                        if not L: raise Bad('repeat first')
                        v, r = (0 if self.bug == 'REPEAT16_REPEATS_ZERO' else L[-1]), 3 + self.bits(2)
                    elif s == 17: v, r = 0, 3 + self.bits(3)
                    else: v, r = 0, 11 + self.bits(7)
                    if len(L) + r > hlit + hdist: raise Bad('too many')
                    L += [v] * r
                if L[256] == 0: raise Bad('no eob')
                self.block_codes(canon(L[:hlit]), canon(L[hlit:]))
            else: raise Bad('type 3')
            if last or self.bug == 'STOP_AFTER_FIRST_BLOCK': break
        return (self.p + 7) // 8

def adler(b, mod=65521):
    a, s = 1, 0
    for i in range(0, len(b), 5552):
        for x in b[i:i + 5552]: a += x; s += a
        a %= mod; s %= mod
    return s << 16 | a

def unwrap(w, s, bug=None):                            # returns (data, stats, bytes consumed)
    if w == 0:
        f = Inf(s, 0, bug); end = f.run(); return bytes(f.out), f.st, end
    if w in (1, 3):
        if (s[0] & 15) != 8 or (s[0] >> 4) > 7 or (s[0] * 256 + s[1]) % 31 or s[1] & 32: raise Bad('zlib header')
        f = Inf(s, 2, bug); end = f.run(); d = bytes(f.out)
        if end + 4 > len(s) or struct.unpack('>I', s[end:end + 4])[0] != adler(d, 65535 if bug == 'ADLER_MOD_65535' else 65521): raise Bad('adler')
        return d, f.st, end + 4
    if s[:3] != b'\x1f\x8b\x08': raise Bad('gzip magic')
    flg, p = s[3], 10
    if flg & 4: p += 2 + s[p] + 256 * s[p + 1]
    if flg & 8: p = s.index(0, p) + 1
    if flg & 16: p = s.index(0, p) + 1
    if flg & 2: p += 2
    f = Inf(s, p, bug); end = f.run(); d = bytes(f.out)
    crc, size = struct.unpack('<II', s[end:end + 8])
    if crc != zlib.crc32(d) or size != len(d) & 0xffffffff: raise Bad('gzip trailer')
    return d, f.st, end + 8

ITEMS, STREAMS = [], []
def load(path):
    b = open(path, 'rb').read(); p = 4; n = struct.unpack('>i', b[:4])[0]
    for _ in range(n):
        l = struct.unpack('>i', b[p:p + 4])[0]; ITEMS.append(b[p + 4:p + 4 + l]); p += 4 + l
    while b[p] != 255:
        w, it, l = b[p], *struct.unpack('>ii', b[p + 1:p + 9]); STREAMS.append((w, it, b[p + 9:p + 9 + l])); p += 9 + l

def job(args):
    i, bug = args; w, it, s = STREAMS[i]
    try:
        d, st, end = unwrap(w, s, bug); return i, (d == ITEMS[it] and end == len(s)), st
    except (Bad, IndexError, ValueError, struct.error): return i, False, None

if __name__ == '__main__':
    load(sys.argv[1] + '/streams.bin'); lab = open(sys.argv[2]).read()
    jst = {int(l.split()[0]): list(map(int, l.split()[1:])) for l in open(sys.argv[1] + '/java_stats.txt')}
    jdk = [i for i, s in enumerate(STREAMS) if s[0] != 3]; mine = [i for i, s in enumerate(STREAMS) if s[0] == 3]
    print(f'{len(ITEMS)} inputs, {sum(map(len, ITEMS)):,} bytes; {len(jdk)} streams from java.util.zip, {len(mine)} zlib streams from the lab encoder')
    with Pool(8) as pool:
        res = pool.map(job, [(i, None) for i in range(len(STREAMS))], chunksize=4)
        ok = sum(r[1] for r in res if r[0] in jdk); okm = sum(r[1] for r in res if r[0] in mine)
        same = sum(res[i][2] == jst[i] for i in jdk)
        zw = {0: -15, 1: 15, 2: 31, 3: 15}
        zok = sum(zlib.decompress(s, zw[w]) == ITEMS[it] for w, it, s in STREAMS)
        print(f'my Python inflater: {ok}/{len(jdk)} JDK streams and {okm}/{len(mine)} lab-encoder streams decoded exactly, each to its last byte')
        print(f'per-stream statistics (block types, literals, matches, match bytes, longest distance, longest match) equal to the Java ones: {same}/{len(jdk)}')
        print(f'Python zlib.decompress agrees with the originals: {zok}/{len(STREAMS)}')
        print('adler32 own vs zlib.adler32 on every input:', sum(adler(x) == zlib.adler32(x) for x in ITEMS), '/', len(ITEMS))
        javab = dict(re.findall(r'^([A-Z0-9_]+)\s+(\d+) streams fail', lab, re.M)); agree = 0
        for bug in ['BITS_MSB_FIRST', 'LENGTH_258_AS_EXTRA', 'DIST_EXTRA_FROM_CODE_BELOW', 'BULK_COPY_OVERLAP', 'STORED_NO_ALIGN', 'REPEAT16_REPEATS_ZERO', 'CLEN_ORDER_NATURAL', 'STOP_AFTER_FIRST_BLOCK', 'ADLER_MOD_65535']:
            r = pool.map(job, [(i, bug) for i in jdk], chunksize=4); fail = sum(not x[1] for x in r); agree += fail == int(javab[bug])
            print(f'{bug:27s} python {fail:3d} failing streams | java {javab[bug]:>3s}')
        print('bug counts equal:', agree, 'of 9')
```

Output:

```text
45 inputs, 1,752,365 bytes; 405 streams from java.util.zip, 45 zlib streams from the lab encoder
my Python inflater: 405/405 JDK streams and 45/45 lab-encoder streams decoded exactly, each to its last byte
per-stream statistics (block types, literals, matches, match bytes, longest distance, longest match) equal to the Java ones: 405/405
Python zlib.decompress agrees with the originals: 450/450
adler32 own vs zlib.adler32 on every input: 45 / 45
BITS_MSB_FIRST              python 405 failing streams | java 405
LENGTH_258_AS_EXTRA         python  98 failing streams | java  98
DIST_EXTRA_FROM_CODE_BELOW  python 248 failing streams | java 248
BULK_COPY_OVERLAP           python 215 failing streams | java 215
STORED_NO_ALIGN             python 158 failing streams | java 158
REPEAT16_REPEATS_ZERO       python 201 failing streams | java 201
CLEN_ORDER_NATURAL          python 281 failing streams | java 281
STOP_AFTER_FIRST_BLOCK      python 126 failing streams | java 126
ADLER_MOD_65535             python  42 failing streams | java  42
bug counts equal: 9 of 9
```

- A second inflater, in another language and built another way, decodes all 405 JDK streams and the 45 streams from my encoder. Its per-stream statistics (the counts of each block type, literals, matches, match bytes, the longest distance and the longest match) equal the Java ones for all 405.
- Python's `zlib` (the C library) agrees with the originals for all 450 streams.
- Each planted bug, written again in Python, breaks **exactly** as many streams as in Java.

## 4. Timed: what compression costs
> **In one line:** on text, level 1 compresses at about 103–108 MB/s and level 9 at 6.8–7.1 MB/s for a file about 20% smaller; decompression is much faster (257–273 MB/s); random data costs time and saves nothing.
>
> **Picture:** packing a suitcase: folding quickly, or trying every arrangement for a slightly smaller bag; unpacking is always quick.

```java
import java.io.*;
import java.util.*;
import java.util.zip.*;

// Backend Day 109, timed: what compression costs on this box. Uses DeflateLab's corpus generators and inflater.
public class DeflateTimed {
    static double median(double[] a) { double[] b = a.clone(); Arrays.sort(b); return b[b.length / 2]; }
    interface Job { long run() throws Exception; }
    static long sink;
    static double time(Job j, int reps) throws Exception {      // median seconds of reps runs, after 3 warm-up runs
        for (int i = 0; i < 3; i++) sink += j.run();
        double[] t = new double[reps];
        for (int i = 0; i < reps; i++) { long t0 = System.nanoTime(); sink += j.run(); t[i] = (System.nanoTime() - t0) / 1e9; }
        return median(t);
    }
    public static void main(String[] a) throws Exception {
        byte[] text = DeflateLab.text(new Random(1), 4 << 20), log = DeflateLab.log(new Random(2), 4 << 20);
        byte[] rnd = new byte[4 << 20]; new Random(3).nextBytes(rnd);
        System.out.println("inputs: 4 MiB each of text, JSON log lines, random bytes; MB/s are of uncompressed bytes (1 MB = 10^6 bytes)");
        for (Object[] in : new Object[][]{{"text", text}, {"log", log}, {"random", rnd}}) {
            byte[] d = (byte[]) in[1]; StringBuilder sb = new StringBuilder(String.format("%-6s", in[0]));
            for (int lv : new int[]{1, 6, 9}) {
                byte[][] keep = new byte[1][];
                double s = time(() -> { keep[0] = DeflateLab.deflate(d, lv, 0, true, 0); return keep[0].length; }, 5);
                sb.append(String.format(" | L%d %6.1f MB/s ratio %.4f", lv, d.length / s / 1e6, keep[0].length / (double) d.length));
            }
            byte[] z = DeflateLab.deflate(d, 6, 0, true, 0);
            double sj = time(() -> DeflateLab.jdkInflate(z, true).length, 7);
            double sm = time(() -> DeflateLab.inflateRaw(z).data().length, 7);
            sb.append(String.format(" | Inflater %6.0f MB/s | my inflater %5.0f MB/s", d.length / sj / 1e6, d.length / sm / 1e6));
            System.out.println(sb);
        }
        byte[] big = new byte[64 << 20]; new Random(4).nextBytes(big);
        double sa = time(() -> { Adler32 x = new Adler32(); x.update(big); return x.getValue(); }, 7);
        double sc = time(() -> { CRC32 x = new CRC32(); x.update(big); return x.getValue(); }, 7);
        double sc2 = time(() -> { CRC32C x = new CRC32C(); x.update(big); return x.getValue(); }, 7);
        double so = time(() -> DeflateLab.adler32(big, 0, big.length), 7);
        System.out.printf("checksums over 64 MiB: Adler32 %.1f GB/s | CRC32 %.1f GB/s | CRC32C %.1f GB/s | my Adler-32 loop %.1f GB/s%n",
            big.length / sa / 1e9, big.length / sc / 1e9, big.length / sc2 / 1e9, big.length / so / 1e9);
        byte[] msg = Arrays.copyOf(log, 1024); int N = 20000; byte[] buf = new byte[4096];
        double sNew = time(() -> { long t = 0; for (int i = 0; i < N; i++) { Deflater d = new Deflater(6, true); d.setInput(msg); d.finish(); t += d.deflate(buf); d.end(); } return t; }, 5);
        Deflater re = new Deflater(6, true);
        double sRe = time(() -> { long t = 0; for (int i = 0; i < N; i++) { re.reset(); re.setInput(msg); re.finish(); t += re.deflate(buf); } return t; }, 5);
        double sGz = time(() -> { long t = 0; for (int i = 0; i < N; i++) { ByteArrayOutputStream bo = new ByteArrayOutputStream(); try (GZIPOutputStream g = new GZIPOutputStream(bo)) { g.write(msg); } t += bo.size(); } return t; }, 5);
        double sL1 = time(() -> { long t = 0; for (int i = 0; i < N; i++) { re.reset(); re.setLevel(1); re.setInput(msg); re.finish(); t += re.deflate(buf); } return t; }, 5);
        re.end();
        System.out.printf("one 1 KiB log message: new Deflater(6)+end() %.1f us | reused Deflater.reset() L6 %.1f us | reset() L1 %.1f us | new GZIPOutputStream %.1f us (compressed to %d bytes)%n",
            sNew / N * 1e6, sRe / N * 1e6, sL1 / N * 1e6, sGz / N * 1e6, DeflateLab.deflate(msg, 6, 0, true, 0).length);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
inputs: 4 MiB each of text, JSON log lines, random bytes; MB/s are of uncompressed bytes (1 MB = 10^6 bytes)
text   | L1  102.8 MB/s ratio 0.3850 | L6   13.6 MB/s ratio 0.3117 | L9    7.0 MB/s ratio 0.3070 | Inflater    259 MB/s | my inflater   119 MB/s
log    | L1  227.7 MB/s ratio 0.1918 | L6   76.7 MB/s ratio 0.1454 | L9   20.8 MB/s ratio 0.1337 | Inflater    463 MB/s | my inflater   203 MB/s
random | L1   57.0 MB/s ratio 1.0003 | L6   54.8 MB/s ratio 1.0003 | L9   55.0 MB/s ratio 1.0003 | Inflater   1840 MB/s | my inflater   425 MB/s
checksums over 64 MiB: Adler32 3.8 GB/s | CRC32 28.9 GB/s | CRC32C 27.8 GB/s | my Adler-32 loop 2.5 GB/s
one 1 KiB log message: new Deflater(6)+end() 7.9 us | reused Deflater.reset() L6 7.4 us | reset() L1 6.4 us | new GZIPOutputStream 9.8 us (compressed to 284 bytes)
```

- **Levels on text** (4 MiB): L1 103–108 MB/s to ratio 0.3850; L6 13.6–14.2 MB/s to 0.3117; L9 6.8–7.1 MB/s to 0.3070. Level 9 takes about 15–16× as long as level 1 for a file about 20% smaller. My text generator repeats a small vocabulary, so it has many candidate matches and long hash chains: that is what makes levels 6 and 9 slow here; real text often behaves better.
- **On JSON logs:** L1 226–230, L6 74.3–77.6, L9 20.8–21.9 MB/s, ratios 0.1918, 0.1454, 0.1337. Repetitive structured data compresses to 13–19%.
- **On random bytes** every level runs at about 54.8–57.3 MB/s and the output is slightly **bigger** (ratio 1.0003): the time spent searching is wasted. Don't compress already compressed data (JPEG, ZIP, encrypted bytes).
- **Inflating:** the JDK's `Inflater` at 257–273 MB/s on text, 431–481 on logs and 1,474–1,957 on random data (stored blocks are just copied). My Java inflater (bit-by-bit Huffman decoding) reaches 119–123, 198–206 and 397–434 MB/s. zlib decodes several bits at a time with lookup tables.
- **Checksums over 64 MiB:** `CRC32` 23.7–29.2 GB/s and `CRC32C` 23.4–28.7 GB/s, both with hardware help; `Adler32` 3.2–3.8 GB/s and my Adler-32 loop 1.9–2.6 GB/s. On this box a CRC is faster than Adler-32 despite being the "harder" algorithm.
- **One 1 KiB message** (to 284 bytes): a new `Deflater` plus `end()` costs 7.8–8.2 µs, a reused one with `reset()` 7.3–7.7 µs, level 1 6.0–6.5 µs, a new `GZIPOutputStream` 8.2–9.8 µs. The cost is mostly compressing, not setup; for many small messages a shared dictionary (`setDictionary`) or batching helps more than reuse.

## 5. Patterns in production practice
- **HTTP:** `Content-Encoding: gzip` is gzip; `deflate` should mean zlib, but some old servers sent raw DEFLATE, so robust clients try both. Spring Boot's `server.compression.enabled=true` with `min-response-size` (default 2 KB) compresses responses; tiny bodies aren't worth it.
- **Pick the level by where the time goes:** level 1 for logs, network streams and anything on the request path; level 6 (the default) for files; 9 rarely pays. Newer codecs (zstd, LZ4, Snappy, Brotli) beat DEFLATE on speed or size and are common in Kafka, Parquet and HTTP, but gzip remains the format everyone can read.
- **Defend against decompression bombs:** count bytes while inflating and stop at a limit (`Inflater.getBytesWritten()`, or a counting `InputStream`), limit nesting (archives inside archives), and check the declared size of ZIP entries without trusting it.
- **Always `end()` a `Deflater` or `Inflater`** (or use try-with-resources on the streams, whose `close()` ends the ones they created): they hold native zlib memory (hundreds of KiB for a deflater at the default settings, as I know it) that the garbage collector doesn't see. Pooling or `reset()` avoids allocating it again.
- **Streaming:** `GZIPOutputStream(out, true)` (syncFlush) makes `flush()` send everything so far, which a log shipper or a server-sent stream needs; without it, `flush()` may hold data back inside zlib.
- **Concatenated gzip members** are valid (`cat a.gz b.gz > c.gz`); `GZIPInputStream` reads them all.
- **Detect corruption:** zlib and gzip have checksums; raw DEFLATE doesn't (inside ZIP files the CRC sits in the ZIP headers). A wrong-but-valid stream is otherwise undetectable (section 3: 153 streams).
- **Compress before encrypting, never after:** encrypted bytes look random. But compressing secrets together with attacker-controlled text leaks information through the size (CRIME and BREACH attacks on HTTPS, as I know them).

## 6. Java built-ins used today, explained
| Built-in | What it does | Note |
|---|---|---|
| `new Deflater(level, nowrap)` | A zlib compressor; `nowrap = true` for raw DEFLATE | Levels 0–9, `DEFAULT_COMPRESSION` = −1 (level 6) |
| `setInput`, `finish()`, `deflate(buf)`, `finished()` | Feed input, mark the end, pull compressed bytes until finished | `deflate(buf, off, len, SYNC_FLUSH / FULL_FLUSH)` to flush |
| `setStrategy(FILTERED / HUFFMAN_ONLY)`, `setLevel` | How matches are searched | Takes effect from the next `deflate` call |
| `new Inflater(nowrap)`, `inflate(buf)` | A zlib decompressor | Throws `DataFormatException` for invalid data; check `needsInput()` |
| `reset()`, `end()` | Start a new stream with the same object; free the native memory | Always `end()` in `finally` |
| `getBytesRead()`, `getBytesWritten()`, `getRemaining()` | Progress counters; bytes after the end of the stream | Use `getBytesWritten` to cap output |
| `setDictionary(byte[])` | A preset dictionary of likely strings, for small messages | zlib sets the `FDICT` bit and the receiver must supply it |
| `GZIPOutputStream`, `GZIPInputStream` | gzip files and HTTP bodies | `GZIPOutputStream(out, true)` for flushable streams |
| `DeflaterOutputStream`, `InflaterInputStream` | zlib streams | Pass your own `Deflater` to choose the level |
| `Adler32`, `CRC32`, `CRC32C` | The checksums | All implement `Checksum`; CRC32 is hardware-assisted |
| `Integer.reverse(int)` | Reverse the 32 bits | The encoder uses it to write Huffman codes first bit first |

## 7. Common mistakes
1. **Reading bits from the top of each byte.** DEFLATE starts at the lowest bit (`BITS_MSB_FIRST` broke all 405 streams).
2. **Writing Huffman codes like plain numbers.** Codes go first bit first, numbers lowest bit first; mixing them up produces streams no one can read.
3. **Copying a match in bulk** (`System.arraycopy`, `Arrays.copyOfRange`): wrong whenever length > distance, and silent without a checksum.
4. **Forgetting the byte alignment before a stored block,** or the `NLEN` check.
5. **Tables off by one:** symbol 285 is exactly 258 with no extra bits; distance extra bits are (code − 2) / 2 for codes 2 and up (the Python check's own first table was wrong).
6. **The code-length lengths in natural order** instead of 16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15.
7. **Stopping after one block,** or ignoring the bytes after the stream (`getRemaining()`): concatenated gzip members and ZIP entries follow each other.
8. **Treating `deflate`/`zlib`/`gzip` as the same thing:** `new Inflater()` on a gzip stream fails with "incorrect header check"; `nowrap` on a zlib stream fails too.
9. **Not calling `end()`:** native memory grows outside the Java heap until the process is killed.
10. **Inflating untrusted input without an output limit** (zip bombs), and compressing random or already compressed data.

## 8. Every-corner checklist
- [ ] Empty input, one byte, input under 3 bytes (no match possible).
- [ ] Data needing several stored blocks (more than 65,535 incompressible bytes).
- [ ] A 258-byte match (long runs), and a length-3 match.
- [ ] A distance of 1 (runs) and of nearly 32,768 (the window's end).
- [ ] Matches longer than their distance (overlapping copies).
- [ ] All three block types and a stream with many blocks; `SYNC_FLUSH` empty stored blocks.
- [ ] A dynamic block whose code-length repeats (16, 17, 18) run across the literal/distance boundary.
- [ ] raw, zlib and gzip, with gzip's optional fields (extra, name, comment, header CRC).
- [ ] Adler-32 over more than 5,552 bytes of `0xff` (overflow), CRC-32 and the length in the gzip trailer.
- [ ] Truncated input, a flipped bit, a block type of 3, distances beyond the output so far, trailing bytes after the stream.

## 9. Interview questions with answers
1. **What is the difference between DEFLATE, zlib and gzip?** DEFLATE is the compressed data; zlib wraps it with a 2-byte header and an Adler-32; gzip with a 10-byte header, a CRC-32 and the length. Same compression, different framing.
2. **How does DEFLATE compress?** LZ77 replaces repeats with (length, distance) back-references into the last 32 KiB; Huffman coding gives frequent symbols shorter codes. Lengths and distances are sent as range symbols plus extra bits.
3. **Why three block types?** Stored for data that doesn't compress (at most 5 bytes overhead per 64 KiB), fixed for short data (no table to send), dynamic for everything else (codes fitted to the block).
4. **How is a Huffman table sent so compactly?** Only the code lengths are sent (canonical codes), run-length coded with symbols 16/17/18, and those symbols are themselves Huffman coded.
5. **Can a match be longer than its distance?** Yes; the copy reads bytes it has just written, which turns runs and short periods into a single match. Copy byte by byte.
6. **What do compression levels change?** Only the encoder's effort: hash chain length and lazy matching. The format and the decoder are the same; level 9 was 1% smaller than level 6 on the lab's corpus and 15–16× slower than level 1 on text.
7. **Why can't random data be compressed?** There are no repeats and all bytes are equally common; by counting, no lossless scheme can shrink every input. Deflate stores it with 5 bytes per block of overhead.
8. **What is a zip bomb and how do you defend?** A small file that inflates to a huge one (DEFLATE reaches about 1,000 : 1; nested archives multiply that). Cap the output bytes and the nesting while inflating.
9. **Why must you call `Deflater.end()`?** It frees zlib's native memory, which the garbage collector doesn't account for.
10. **Adler-32 or CRC-32?** Adler-32 is simpler in plain code, but weaker on short inputs; CRC-32 detects all burst errors up to 32 bits and is hardware-accelerated in Java (faster than Adler-32 on this box).

## 10. Scenario-based questions
1. **"The API's p99 went up after we enabled gzip on all responses."** Level 6 on every response, including tiny and already compressed ones. Set a minimum size, exclude images and archives, and use a faster level for dynamic responses.
2. **"`Inflater` throws 'incorrect header check' on a file our partner sends."** It is gzip (starts `1f 8b`) or raw DEFLATE, not zlib. Use `GZIPInputStream`, or `new Inflater(true)` for raw.
3. **"The service's memory keeps growing, but the heap looks fine."** Deflaters or Inflaters created per request and never ended: native zlib memory. End them in `finally`, or reuse them with `reset()`.
4. **"An upload endpoint that unzips files took the service down."** A decompression bomb. Count bytes while inflating and stop at a limit; limit entries and nesting.
5. **"The log shipper only delivers lines every few minutes."** The `GZIPOutputStream` buffers inside zlib until it has enough data. Use `GZIPOutputStream(out, true)` and `flush()`, or ship uncompressed and compress in batches.
6. **"Compressed Kafka messages of 1 KB each barely shrink."** Each message is compressed alone, without context. Batch messages (Kafka compresses per batch), or use a preset dictionary of common field names.

## 11. Practice tasks and quick revision
**Practice:** [day-109-practice-problems.md](day-109-practice-problems.md) has 12 problems: reading bits lowest first, canonical codes from lengths, length and distance symbols with extra bits, decoding a fixed-Huffman block, writing stored blocks, Adler-32, checking a zlib header, expanding code-length repeats, applying LZ77 tokens with overlapping copies, parsing a gzip header, and choosing between a stored and a fixed block, each with a Java solution checked against Python on 500 inputs.

**Tasks:**
1. Add dynamic blocks to the lab's encoder: count symbol frequencies per block, build length-limited (15-bit) Huffman codes (LLD Day 96), and write the header with 16/17/18 run lengths. Compare with level 6.
2. Add lazy matching to the encoder (try the match at the next byte before taking the current one) and measure the gain.
3. Speed up the inflater with a lookup table for the first 9 bits of each code, as zlib does, and time it against `Inflater`.
4. Write a ZIP reader: the central directory, local headers, and the CRC-32 of each entry.
5. Add an output limit to `jdkInflate` and test it with the 10 MB of zeros.

**Quick revision:**
- Bits lowest first; Huffman codes first bit first; plain numbers lowest bit first.
- Block header: `BFINAL`, `BTYPE` 00 stored / 01 fixed / 10 dynamic.
- Literal/length alphabet: 0–255 bytes, 256 end, 257–285 lengths 3–258; 30 distance symbols up to 32,768; extra bits pick the value.
- Dynamic header: `HLIT`, `HDIST`, `HCLEN`, code-length lengths in the order 16, 17, 18, 0, 8, …; 16 repeats the previous length, 17 and 18 write zeros.
- Matches may overlap themselves: copy byte by byte.
- zlib = 2 bytes + DEFLATE + Adler-32 (big-endian); gzip = 10 bytes + DEFLATE + CRC-32 + length (little-endian).
- Level = encoder effort; `end()` frees native memory; cap output when inflating untrusted data.
