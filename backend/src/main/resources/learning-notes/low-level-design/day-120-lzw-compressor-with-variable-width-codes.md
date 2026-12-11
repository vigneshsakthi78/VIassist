# Day 120: Design an LZW Compressor with Variable-Width Codes and a Dictionary Reset, like GIF and Unix `compress` (LZW builds a **dictionary of strings while it reads**: it starts with the 256 single bytes, writes the code of the longest string it already knows, and adds "that string plus the next byte" as a new code. The decoder builds **the same dictionary from the codes alone**, one step behind, so nothing but the codes is stored. Codes start at **9 bits** and grow to **12** as the dictionary grows; when all 4,096 codes are used, the encoder either sends **CLEAR** and starts again, or **freezes** the dictionary. The two traps are the **KwKwK** case, where the decoder receives a code it hasn't made yet, and the **one-step lag**, which decides when the decoder must start reading wider codes)

**Goal:**
- Design an LZW encoder and decoder that agree bit for bit: codes 0–255 for bytes, 256 = CLEAR, 257 = END, new codes from 258; widths from 9 to 12 bits; bits packed least-significant first, like GIF.
- Get every corner right: the KwKwK code, the width switch with the decoder one entry behind, the cap at 12 bits when the table is full, what CLEAR resets, the very last code, empty and 1-byte inputs, and signed Java bytes.
- Know the trade-offs: RESET vs FREEZE when the table is full, 12 vs 16 bits, a `HashMap` trie vs a dense child table, and why LZW lost to Deflate.
- Ready for: "Implement LZW", "Why can the decoder rebuild the dictionary?", "What is the KwKwK case?", "How does GIF compress?", "Why does compressing random data make it bigger?".

**Run:** `javac LzwLab.java && java LzwLab` on JDK 21 (about 35 s: the classic TOBEORNOT example step by step, two KwKwK inputs, where the widths change on 100,000 bytes of text, sizes against `Deflater`, then 3,000 random inputs checked against a naive encoder, then 10 planted bugs each rerun on all of them). The timed part: `javac LzwLab.java LzwTimed.java && java LzwTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `LzwLab` printed the same output on 6 runs (md5 `244ee530`), and the pasted output is a 7th.
- **Checks inside the lab,** on 3,000 random inputs (0 to 32,858 bytes, 7,247,936 bytes in all; alphabets of 1, 2, 3, 4, 26 and 256 byte values, long runs, generated text; one input in ten is long enough to fill the 4,096-code table), each with **both** policies:
  - **Codes and widths:** must equal a **naive** encoder that keeps a `HashMap<String, Integer>` of real strings, finds the longest known string at each position with `substring`, and computes widths with its own formula (`numberOfLeadingZeros`).
  - **Packed bytes:** must equal the naive encoder's own packing (a `BitSet`, bit by bit).
  - **Round trip:** `decode(encode(x))` must give `x` back, with no exception.
  - **10 planted bugs** must each make something fail.
- **Checked by a separate program:** `java LzwLab FILE` dumps every input (Base64) and, for each policy, the number of codes, resets, packed length and an md5 prefix of the packed bytes. `xcheck.py` (Python 3.13.5) redoes them with a dict keyed by `bytes`, widths from `int.bit_length`, and packing into one big integer (section 7).
- What I say about GIF's and Unix `compress`'s real formats (GIF's minimum code size and its "deferred clear" practice, `compress`'s 16-bit codes and its ratio-based reset, the patent history) is **from memory**, not checked on the box. The numbers about this lab were all run.
- **The exact rules here are my own choice,** close to GIF's: width = the smallest w ≥ 9 with 2^w ≥ next (the encoder's next free code), at most 12; END is written at the width the decoder will expect after catching up (`next + 1`, capped).
- **What I changed after a run, disclosed:**
  - The first full run passed every check and caught all 10 bugs. I changed one demo line afterwards: FREEZE printed "first at code #-1" for a CLEAR that never happens; it now prints nothing there.
  - **The bench changed after its first run.** I expected the dense `int[4096 × 256]` child table to be much faster than the `HashMap`, and in the first version of the bench (6 runs) it was only about 1.3–1.5× faster. The reason: on every reset it cleared all 4 MB with `Arrays.fill` (68 resets per megabyte of text). I added a third version that clears only the slots it set (an "undo list"); that one is 2.2–2.4× faster than the `HashMap`. All three give the same bytes; the timings below are from the second version of the bench.
  - **Honest weak spots:** `KEY_COLLISION` (a key `w * 255 + c` that can collide) failed only 58 inputs; `DECODER_NO_CAP`, `CLEAR_KEEPS_TABLE` and `ADD_WHEN_FULL` fail only on the 138 inputs that fill the table. And the END-width rule (`next + 1`) mattered on **1 stream in 3,000** (`xcheck.py`'s sensitivity line): a rule like that is easy to get wrong and hard to catch with random tests.

**What you'll be able to do after this:**
- Encode and decode a short string with LZW by hand, including the KwKwK case.
- Write a variable-width LZW codec whose encoder and decoder agree on every width switch.
- Explain where LZW is used (GIF, TIFF, old `compress`, PDF's LZWDecode, from memory), why it's simple, and why it loses to Deflate.

---

## 1. Words you need today
- **Dictionary (code table):** the strings both sides know, each with a number (a **code**). It starts with the 256 single bytes.
- **Literal codes:** 0–255, one per byte value. **CLEAR** = 256 ("forget the dictionary"), **END** = 257 ("the data ends here"). New strings get 258, 259, …
- **`next`:** the next free code number.
- **Prefix and suffix:** every new string is "a known string (its prefix code) + one byte (its suffix)". So the dictionary is a **trie**: each code is a node, its parent is the prefix.
- **Greedy longest match:** the encoder keeps extending the current string while "string + next byte" is in the dictionary. Because every prefix of a dictionary string is also in it, this finds the longest known match.
- **The one-step lag:** the encoder adds a new string right after writing a code; the decoder can only add that string after reading the **next** code (it needs that code's first byte). So the decoder is always one entry behind.
- **KwKwK:** when the input has the pattern `K w K w K` (K a byte, w a string), the encoder writes the code it made **one step ago**, which the decoder doesn't have yet. The decoder knows it must be "the previous string + its own first byte".
- **Variable-width codes:** write each code with just enough bits for the largest code that could appear now: 9 bits while `next ≤ 512`, then 10, 11, 12.
- **LSB-first packing:** the first code goes into the lowest bits of the first byte (GIF's order; Unix `compress` uses the same, from memory; TIFF and PDF go MSB-first, from memory).
- **Table full:** at 12 bits there are 4,096 codes. **RESET:** write CLEAR and start a fresh dictionary. **FREEZE:** keep using the dictionary, add nothing.

## 2. Requirements
**Functional:**
- `encode(bytes, policy)` → packed bytes (plus the codes and widths, for checking); `decode(packed)` → the bytes.
- Works for any bytes 0x00–0xFF, any length including 0 and 1, and for inputs long enough to fill the table many times.
- The decoder needs nothing but the packed bytes (and the agreed rules: 9–12 bits, CLEAR/END numbers, LSB-first).

**Non-functional:**
- One pass, constant memory (4,096 entries), O(n) time.
- Bit-exact: the encoder and decoder must agree on the width of **every** code.

**Out of scope:** GIF's file format (blocks of 255 bytes, colour tables, the minimum code size per image), TIFF's "early change", Unix `compress`'s header and ratio-based reset, and LZW variants like LZMW and LZAP.

## 3. Entities and responsibilities
| Class / method | Job |
|---|---|
| `width(n)` | the code width for a table whose next free code is n: 9 to `MAXBITS` |
| `BitWriter` / `BitReader` | LSB-first bit packing in a `long` accumulator |
| `encode` | the trie as a `HashMap<Integer, Integer>` from `(prefix << 8) \| byte` to a code; RESET or FREEZE when full |
| `decode` | `prefix[]`, `suffix[]`, `len[]` arrays; the lagged width; the KwKwK case; CLEAR |
| `str(code, ...)` | rebuilds a string by walking prefixes backwards |
| `truth` | the naive encoder: real strings, `substring`, its own width formula and a `BitSet` packer |
| `checkAll` | 3,000 inputs × 2 policies: codes, widths, packed bytes, round trip |

## 4. The flow
**Encode:**
1. `w` = the first byte (as a code 0–255).
2. For each next byte c: if `(w, c)` is in the dictionary, `w` = its code (the match grows). Otherwise: write `w` at `width(next)`; if `next < 4096` add `(w, c)` as `next++`; else on RESET write CLEAR (12 bits) and start a new dictionary; then `w = c`.
3. At the end write `w`, then END at `width(min(next + 1, 4096))`. An empty input is just END (9 bits).

**Decode:**
1. `prev` = none, `next` = 258.
2. Read a code at width `width(next)` if `prev` is none (start, or just after CLEAR), else `width(min(next + 1, 4096))`.
3. END: stop. CLEAR: `next = 258`, `prev = none`. Otherwise the string s: the code's string if `code < next`; if `code == next`: `str(prev) + first byte of str(prev)` (KwKwK); anything else is corrupt.
4. If there is a `prev` and the table isn't full: add `str(prev) + s[0]` as `next++`. Output s; `prev = code`.

## 5. APIs
```java
LzwLab.Enc e = LzwLab.encode(bytes, LzwLab.Policy.RESET);   // e.packed, e.codes[0..e.size), e.widths, e.resets
byte[] back = LzwLab.decode(e.packed);                      // the original bytes
LzwLab.MAXBITS = 16;                                        // 9..16-bit codes (both sides must agree)
```

## 6. The key design decisions
- **Why the decoder can rebuild the dictionary:** every entry the encoder adds is "the string it just wrote + the first byte of the next string". The decoder learns that byte when it decodes the next code, so it adds the same entry one step later.
- **KwKwK:** the only code the decoder can receive that it doesn't know is exactly `next` (the entry it's about to add). That string must start with `str(prev)`, and its last byte is its own first byte, which is `str(prev)[0]`. Forgetting the case (`NO_KWKWK`) breaks 1,600 inputs; using the last byte instead (`KWKWK_LAST_BYTE`) breaks 664.
- **The lag decides the widths:** when the encoder writes code number i, it has made i entries; the decoder, about to read it, has made only i − 1. So the decoder must compute the width from `next + 1` (except right after a start or CLEAR, when both are at 258). Using its own `next` (`DECODER_WIDTH_NO_LAG`) reads the wrong number of bits at every switch: 993 inputs broken. Moving the encoder's switch one code early (`ENCODER_WIDTH_EARLY`) breaks 994.
- **The cap:** when the table is full, `next + 1` = 4,097 would ask for 13 bits; the width must stay at 12 (`DECODER_NO_CAP`), and the encoder must stop adding (`ADD_WHEN_FULL` writes code numbers that don't fit in 12 bits).
- **RESET vs FREEZE:** RESET adapts when the data changes (text, then noise, then text: 106,140 vs 107,878 bytes); FREEZE keeps a good dictionary on steady data (the 100,000-byte text: 33,046 vs 37,048). Unix `compress` resets only when the ratio gets worse (from memory), which tries to get both.
- **CLEAR must reset everything:** `next` back to 258 and "no previous code". Keeping the table (`CLEAR_KEEPS_TABLE`) breaks every input that fills it.
- **The END width:** after the last data code the decoder catches up by one entry, so END is written at `width(min(next + 1, 4096))`. It changes the output on only 1 random stream in 3,000, because it matters only when `next` sits right at a power of two.
- **The trie key:** `(w << 8) | c` is unique because c < 256. `w * 255 + c` collides (`KEY_COLLISION`) and makes the encoder "find" strings it never added.
- **Bytes are unsigned:** `in[i] & 0xFF`; without it, bytes ≥ 0x80 become negative codes (`SIGNED_BYTE`: 428 inputs).
- **The last code:** after the loop the current match is still unwritten (`LAST_CODE_DROPPED`: 2,853 inputs).

## 7. The full program
```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.Deflater;
// LZW with variable-width codes (9 to 12 bits), CLEAR and END codes and two "table full" policies (RESET, FREEZE), bits packed LSB-first like GIF.
// Checked against a naive string-dictionary encoder with its own bit packer, on 3,000 random inputs, with 10 planted bugs.
public class LzwLab {
    static final int CLEAR = 256, END = 257, FIRST = 258;
    static int MAXBITS = 12;
    enum Policy { RESET, FREEZE }
    enum Bug { NONE, DECODER_WIDTH_NO_LAG, NO_KWKWK, KWKWK_LAST_BYTE, ENCODER_WIDTH_EARLY, DECODER_NO_CAP, CLEAR_KEEPS_TABLE, ADD_WHEN_FULL, LAST_CODE_DROPPED, SIGNED_BYTE, KEY_COLLISION }
    static Bug BUG = Bug.NONE;
    static int full() { return 1 << MAXBITS; }
    static int width(int n) { int w = 9; while ((1 << w) < n) w++; return Math.min(w, MAXBITS); }   // smallest w >= 9 with 2^w >= n, at most MAXBITS
    // ---------------- bits, LSB first ----------------
    static final class BitWriter { final ByteArrayOutputStream out = new ByteArrayOutputStream(); long acc; int n; long bits;
        void write(int code, int w) { acc |= (long) (code & ((1 << w) - 1)) << n; n += w; bits += w; while (n >= 8) { out.write((int) (acc & 0xFF)); acc >>>= 8; n -= 8; } }
        byte[] finish() { if (n > 0) out.write((int) (acc & 0xFF)); return out.toByteArray(); } }
    static final class BitReader { final byte[] b; int pos; long acc; int n; BitReader(byte[] b) { this.b = b; }
        int read(int w) { while (n < w) { if (pos >= b.length) throw new IllegalStateException("out of bits"); acc |= (long) (b[pos++] & 0xFF) << n; n += 8; } int v = (int) (acc & ((1L << w) - 1)); acc >>>= w; n -= w; return v; } }
    // ---------------- the encoder: a trie stored as a map from (prefix code, next byte) to a code ----------------
    static final class Enc { int[] codes = new int[16], widths = new int[16]; int size, resets; byte[] packed;
        void add(int c, int w) { if (size == codes.length) { codes = Arrays.copyOf(codes, size * 2); widths = Arrays.copyOf(widths, size * 2); } codes[size] = c; widths[size++] = w; } }
    static Enc encode(byte[] in, Policy pol) {
        Map<Integer, Integer> dict = new HashMap<>(); int next = FIRST; Enc e = new Enc(); BitWriter bw = new BitWriter();
        java.util.function.IntBinaryOperator emit = (c, w) -> { e.add(c, w); bw.write(c, w); return 0; };
        if (in.length > 0) {
            int w = BUG == Bug.SIGNED_BYTE ? in[0] : in[0] & 0xFF;
            for (int i = 1; i < in.length; i++) {
                int c = BUG == Bug.SIGNED_BYTE ? in[i] : in[i] & 0xFF;
                int key = BUG == Bug.KEY_COLLISION ? w * 255 + c : (w << 8) | c;
                Integer k = dict.get(key);
                if (k != null) { w = k; continue; }                                    // the longer string is known: keep going
                emit.applyAsInt(w, width(BUG == Bug.ENCODER_WIDTH_EARLY ? next + 1 : next));
                if (next < full() || (BUG == Bug.ADD_WHEN_FULL && pol == Policy.FREEZE)) dict.put(key, next++);
                else if (pol == Policy.RESET) { emit.applyAsInt(CLEAR, width(next)); dict.clear(); next = FIRST; e.resets++; }
                w = c;
            }
            if (BUG != Bug.LAST_CODE_DROPPED) emit.applyAsInt(w, width(BUG == Bug.ENCODER_WIDTH_EARLY ? next + 1 : next));
            emit.applyAsInt(END, width(Math.min(next + 1, full())));                // the decoder has caught up by one entry here
        } else emit.applyAsInt(END, width(next));
        e.packed = bw.finish(); return e;
    }
    // ---------------- the decoder: prefix/suffix arrays, one entry behind the encoder ----------------
    static int kwkwk;
    static byte[] decode(byte[] packed) {
        int cap = full() + 2; int[] prefix = new int[cap], len = new int[cap]; byte[] suffix = new byte[cap], firstB = new byte[cap];
        for (int i = 0; i < 256; i++) { prefix[i] = -1; len[i] = 1; suffix[i] = (byte) i; firstB[i] = (byte) i; }
        BitReader r = new BitReader(packed); ByteArrayOutputStream out = new ByteArrayOutputStream(); int next = FIRST, prev = -1;
        while (true) {
            int wd = prev < 0 || BUG == Bug.DECODER_WIDTH_NO_LAG ? width(next) : width(BUG == Bug.DECODER_NO_CAP ? next + 1 : Math.min(next + 1, full()));
            if (BUG == Bug.DECODER_NO_CAP && prev >= 0 && next + 1 > full()) wd = MAXBITS + 1;
            int code = r.read(wd);
            if (code == END) break;
            if (code == CLEAR) { if (BUG != Bug.CLEAR_KEEPS_TABLE) next = FIRST; prev = -1; continue; }
            byte[] s;
            if (code < next && code != CLEAR && code != END) s = str(code, prefix, suffix, len);
            else if (code == next && prev >= 0 && BUG != Bug.NO_KWKWK) {           // KwKwK: the code the encoder made one step ago
                byte[] p = str(prev, prefix, suffix, len); s = Arrays.copyOf(p, p.length + 1); s[p.length] = BUG == Bug.KWKWK_LAST_BYTE ? p[p.length - 1] : p[0]; kwkwk++;
            } else throw new IllegalStateException("bad code " + code + " with next " + next);
            if (prev >= 0 && next < full()) { prefix[next] = prev; suffix[next] = s[0]; len[next] = len[prev] + 1; firstB[next] = firstB[prev]; next++; }
            out.write(s, 0, s.length); prev = code;
        }
        return out.toByteArray();
    }
    static byte[] str(int code, int[] prefix, byte[] suffix, int[] len) { byte[] s = new byte[len[code]]; for (int c = code, i = s.length - 1; c >= 0; c = prefix[c], i--) s[i] = suffix[c]; return s; }
    // ---------------- the truth: a dictionary of strings, greedy longest match, its own width rule and packer ----------------
    static final class Truth { List<Integer> codes = new ArrayList<>(), widths = new ArrayList<>(); byte[] packed; }
    static int bitsFor(int n) { int w = 32 - Integer.numberOfLeadingZeros(Math.max(n - 1, 1)); return Math.max(9, Math.min(MAXBITS, w)); }   // 2^w >= n
    static Truth truth(byte[] in, Policy pol) {
        Truth t = new Truth(); String s = new String(in, StandardCharsets.ISO_8859_1); Map<String, Integer> dict = new HashMap<>(); int next = FIRST;
        for (int i = 0; i < 256; i++) dict.put(String.valueOf((char) i), i);
        int i = 0;
        while (i < s.length()) {
            int j = i + 1; while (j < s.length() && dict.containsKey(s.substring(i, j + 1))) j++;   // the longest known string starting at i
            t.codes.add(dict.get(s.substring(i, j))); t.widths.add(bitsFor(next));
            if (j < s.length()) {
                if (next < full()) dict.put(s.substring(i, j + 1), next++);
                else if (pol == Policy.RESET) { t.codes.add(CLEAR); t.widths.add(bitsFor(next)); dict.keySet().removeIf(k -> k.length() > 1); next = FIRST; }
            }
            i = j;
        }
        t.codes.add(END); t.widths.add(bitsFor(s.isEmpty() ? next : Math.min(next + 1, full())));
        long total = 0; for (int w : t.widths) total += w; BitSet bs = new BitSet(); long p = 0;
        for (int k = 0; k < t.codes.size(); k++) { for (int b = 0; b < t.widths.get(k); b++) if ((t.codes.get(k) >> b & 1) == 1) bs.set((int) (p + b)); p += t.widths.get(k); }
        t.packed = Arrays.copyOf(bs.toByteArray(), (int) ((total + 7) / 8)); return t;
    }
    // ---------------- inputs ----------------
    static final String[] WORDS = "the of and to in is was that for it with as on be at by this had not are but from or have an they which one you were all her she there would their we him been has when who will more no if out so said what up its about into than them can only other new some could time these two may then do first any my now such like our over man me even most made after also did many before must through back years where much your way well down should because each just those people how too little state good very make world still own see men work long get here between both life being under never day same another know while last might us great old year off come since against go came right used take three".split(" ");
    static byte[] text(Random r, int n) { StringBuilder sb = new StringBuilder(); while (sb.length() < n) { sb.append(WORDS[(int) Math.min(WORDS.length - 1, -Math.log(1 - r.nextDouble()) * 25)]); sb.append(r.nextInt(12) == 0 ? ".\n" : " "); } return sb.substring(0, n).getBytes(StandardCharsets.ISO_8859_1); }
    static byte[] randomInput(Random r) {
        int kind = r.nextInt(10), n = r.nextInt(10) == 0 ? 8_000 + r.nextInt(25_000) : r.nextInt(r.nextBoolean() ? 40 : 3_000);
        if (kind == 0) n = r.nextInt(3);
        byte[] b = new byte[n]; int alpha = new int[]{1, 2, 3, 4, 26, 256}[r.nextInt(6)];
        if (kind == 1) return text(r, n);
        for (int i = 0; i < n; i++) b[i] = (byte) (alpha == 26 ? 'a' + r.nextInt(26) : alpha == 256 ? r.nextInt(256) : 'a' + r.nextInt(alpha));
        if (kind == 2) for (int i = 0; i + 1 < n; i++) if (r.nextInt(3) > 0) b[i + 1] = b[i];   // long runs
        return b;
    }
    static String hex(byte[] d) throws Exception { byte[] h = MessageDigest.getInstance("MD5").digest(d); StringBuilder sb = new StringBuilder(); for (int i = 0; i < 6; i++) sb.append(String.format("%02x", h[i])); return sb.toString(); }
    // ---------------- checks ----------------
    static long[] checkAll(List<byte[]> ins, PrintWriter dump) throws Exception {
        long[] f = new long[5];   // codes differ, widths differ, packed bytes differ, round trip fails (wrong output or an exception), inputs that failed anything
        for (byte[] x : ins) {
            boolean bad = false;
            for (Policy p : Policy.values()) {
                Enc e = encode(x, p); Truth t = truth(x, p);
                boolean cd = e.size != t.codes.size(), wd = cd; for (int k = 0; !cd && k < e.size; k++) { if (e.codes[k] != t.codes.get(k)) cd = true; if (e.widths[k] != t.widths.get(k)) wd = true; }
                boolean pd = !Arrays.equals(e.packed, t.packed), rt;
                try { rt = !Arrays.equals(decode(e.packed), x); } catch (RuntimeException ex) { rt = true; }
                if (cd) f[0]++; if (wd) f[1]++; if (pd) f[2]++; if (rt) f[3]++; bad |= cd || wd || pd || rt;
                if (dump != null) dump.println(p + " " + e.size + " " + e.resets + " " + e.packed.length + " " + hex(e.packed));
            }
            if (bad) f[4]++;
        }
        return f;
    }
    static void trace(String s) {
        byte[] in = s.getBytes(StandardCharsets.ISO_8859_1); Map<Integer, Integer> dict = new HashMap<>(); Map<Integer, String> name = new HashMap<>(); int next = FIRST; int w = in[0] & 0xFF; String ws = s.substring(0, 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < in.length; i++) {
            int c = in[i] & 0xFF; Integer k = dict.get((w << 8) | c);
            if (k != null) { w = k; ws += (char) c; continue; }
            sb.append(String.format("  emit %3d (%s)   new %d = %s%n", w, ws, next, ws + (char) c)); dict.put((w << 8) | c, next); name.put(next, ws + (char) c); next++; w = c; ws = String.valueOf((char) c);
        }
        sb.append(String.format("  emit %3d (%s)   then END%n", w, ws)); System.out.print(sb);
    }
    public static void main(String[] args) throws Exception {
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        System.out.println("== demo 1: encoding TOBEORNOTTOBEORTOBEORNOT ==");
        trace("TOBEORNOTTOBEORTOBEORNOT");
        Enc e1 = encode("TOBEORNOTTOBEORTOBEORNOT".getBytes(StandardCharsets.ISO_8859_1), Policy.RESET);
        System.out.printf("  %d codes x 9 bits = %d bits -> %d bytes for 24 input bytes; decodes back: %b%n", e1.size, e1.size * 9, e1.packed.length, new String(decode(e1.packed), StandardCharsets.ISO_8859_1).equals("TOBEORNOTTOBEORTOBEORNOT"));
        System.out.println("== demo 2: the code the decoder doesn't know yet (KwKwK) ==");
        for (String s : new String[]{"abababa", "aaaaaaa"}) {
            Enc e = encode(s.getBytes(StandardCharsets.ISO_8859_1), Policy.RESET); kwkwk = 0; String back = new String(decode(e.packed), StandardCharsets.ISO_8859_1);
            System.out.printf("  %s -> codes %s; decoder met a code equal to its next free code %d times; back: %s%n", s, Arrays.toString(Arrays.copyOf(e.codes, e.size)), kwkwk, back);
        }
        System.out.println("== demo 3: code widths on 100,000 bytes of text ==");
        byte[] txt = text(new Random(12001), 100_000);
        for (Policy p : Policy.values()) {
            Enc e = encode(txt, p); StringBuilder sb = new StringBuilder(); int last = 0, clears = 0, firstClear = -1;
            for (int k = 0; k < e.size; k++) { if (e.widths[k] != last) { if (k < 5000) sb.append(" code #").append(k).append(": ").append(e.widths[k]).append(" bits;"); last = e.widths[k]; } if (e.codes[k] == CLEAR) { clears++; if (firstClear < 0) firstClear = k; } }
            System.out.printf("  %s:%s CLEAR codes %d%s; %,d codes, %,d bytes%n", p, sb, clears, firstClear < 0 ? "" : " (first at code #" + firstClear + ")", e.size, e.packed.length);
        }
        System.out.println("== demo 4: sizes (bytes) ==");
        Random rr = new Random(12002); byte[] noise = new byte[50_000]; rr.nextBytes(noise);
        byte[] shifted = new byte[150_000]; System.arraycopy(text(new Random(12003), 50_000), 0, shifted, 0, 50_000); System.arraycopy(noise, 0, shifted, 50_000, 50_000); System.arraycopy(text(new Random(12004), 50_000), 0, shifted, 100_000, 50_000);
        byte[] runs = new byte[100_000]; Arrays.fill(runs, (byte) 'a');
        String[] names = {"text 100,000", "text, noise, text 150,000", "noise 50,000", "all 'a' 100,000"}; byte[][] data = {txt, shifted, noise, runs};
        for (int d = 0; d < data.length; d++) {
            int r12 = encode(data[d], Policy.RESET).packed.length, f12 = encode(data[d], Policy.FREEZE).packed.length;
            MAXBITS = 16; int r16 = encode(data[d], Policy.RESET).packed.length; MAXBITS = 12;
            Deflater df = new Deflater(9); df.setInput(data[d]); df.finish(); byte[] buf = new byte[data[d].length * 2 + 100]; int dl = df.deflate(buf); df.end();
            System.out.printf("  %-26s RESET-12 %,7d  FREEZE-12 %,7d  RESET-16 %,7d  Deflater-9 %,7d%n", names[d], r12, f12, r16, dl);
        }
        MAXBITS = 16; boolean ok16 = Arrays.equals(decode(encode(shifted, Policy.RESET).packed), shifted) && Arrays.equals(decode(encode(txt, Policy.FREEZE).packed), txt); MAXBITS = 12;
        System.out.println("  16-bit round trips: " + ok16);
        System.out.println("== random inputs: system vs truth ==");
        Random r = new Random(12005); List<byte[]> ins = new ArrayList<>(); for (int i = 0; i < 3000; i++) ins.add(randomInput(r));
        long bytes = 0, codes = 0, resets = 0, longest = 0; for (byte[] x : ins) { bytes += x.length; longest = Math.max(longest, x.length); Enc e = encode(x, Policy.RESET); codes += e.size; resets += e.resets; }
        if (dump != null) for (byte[] x : ins) dump.println("IN " + Base64.getEncoder().encodeToString(x));
        kwkwk = 0; long[] f = checkAll(ins, dump); long kw = kwkwk;
        System.out.printf("  3,000 inputs, %,d bytes (longest %,d), %,d codes with RESET, %,d resets, %,d KwKwK codes met by the decoder (both policies)%n", bytes, longest, codes, resets, kw);
        String[] CH = {"codes differ", "widths differ", "packed bytes differ", "round trips fail", "inputs failing anything"};
        StringBuilder sb = new StringBuilder(); for (int k = 0; k < 5; k++) sb.append(k > 0 ? ", " : "").append(CH[k]).append(' ').append(String.format("%,d", f[k]));
        System.out.println("  checks (each input x 2 policies): " + sb);
        if (dump != null) dump.close();
        System.out.println("== planted bugs (each rerun on all 3,000 inputs) ==");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; BUG = b; long[] g = checkAll(ins, null); BUG = Bug.NONE;
            StringBuilder s = new StringBuilder(); for (int k = 0; k < 5; k++) if (g[k] > 0) s.append(s.length() > 0 ? ", " : "").append(CH[k]).append(' ').append(String.format("%,d", g[k]));
            if (g[4] > 0) caught++; System.out.printf("  %s: %s%n", b, s.length() == 0 ? "NOT CAUGHT" : s);
        }
        System.out.println("caught " + caught + " of 10");
    }
}
```

Real output (JDK 21):

```text
== demo 1: encoding TOBEORNOTTOBEORTOBEORNOT ==
  emit  84 (T)   new 258 = TO
  emit  79 (O)   new 259 = OB
  emit  66 (B)   new 260 = BE
  emit  69 (E)   new 261 = EO
  emit  79 (O)   new 262 = OR
  emit  82 (R)   new 263 = RN
  emit  78 (N)   new 264 = NO
  emit  79 (O)   new 265 = OT
  emit  84 (T)   new 266 = TT
  emit 258 (TO)   new 267 = TOB
  emit 260 (BE)   new 268 = BEO
  emit 262 (OR)   new 269 = ORT
  emit 267 (TOB)   new 270 = TOBE
  emit 261 (EO)   new 271 = EOR
  emit 263 (RN)   new 272 = RNO
  emit 265 (OT)   then END
  17 codes x 9 bits = 153 bits -> 20 bytes for 24 input bytes; decodes back: true
== demo 2: the code the decoder doesn't know yet (KwKwK) ==
  abababa -> codes [97, 98, 258, 260, 257]; decoder met a code equal to its next free code 1 times; back: abababa
  aaaaaaa -> codes [97, 258, 259, 97, 257]; decoder met a code equal to its next free code 2 times; back: aaaaaaa
== demo 3: code widths on 100,000 bytes of text ==
  RESET: code #0: 9 bits; code #255: 10 bits; code #767: 11 bits; code #1791: 12 bits; code #3840: 9 bits; code #4095: 10 bits; code #4607: 11 bits; CLEAR codes 6 (first at code #3839); 26,339 codes, 37,048 bytes
  FREEZE: code #0: 9 bits; code #255: 10 bits; code #767: 11 bits; code #1791: 12 bits; CLEAR codes 0; 22,265 codes, 33,046 bytes
== demo 4: sizes (bytes) ==
  text 100,000               RESET-12  37,048  FREEZE-12  33,046  RESET-16  32,336  Deflater-9  31,468
  text, noise, text 150,000  RESET-12 106,140  FREEZE-12 107,878  RESET-16 110,321  Deflater-9  85,904
  noise 50,000               RESET-12  68,428  FREEZE-12  70,797  RESET-16  72,051  Deflater-9  50,026
  all 'a' 100,000            RESET-12     529  FREEZE-12     529  RESET-16     529  Deflater-9     121
  16-bit round trips: true
== random inputs: system vs truth ==
  3,000 inputs, 7,247,936 bytes (longest 32,858), 2,500,739 codes with RESET, 335 resets, 49,134 KwKwK codes met by the decoder (both policies)
  checks (each input x 2 policies): codes differ 0, widths differ 0, packed bytes differ 0, round trips fail 0, inputs failing anything 0
== planted bugs (each rerun on all 3,000 inputs) ==
  DECODER_WIDTH_NO_LAG: round trips fail 1,986, inputs failing anything 993
  NO_KWKWK: round trips fail 3,184, inputs failing anything 1,600
  KWKWK_LAST_BYTE: round trips fail 1,321, inputs failing anything 664
  ENCODER_WIDTH_EARLY: widths differ 1,988, packed bytes differ 1,988, round trips fail 1,988, inputs failing anything 994
  DECODER_NO_CAP: round trips fail 276, inputs failing anything 138
  CLEAR_KEEPS_TABLE: round trips fail 138, inputs failing anything 138
  ADD_WHEN_FULL: codes differ 135, widths differ 133, packed bytes differ 135, round trips fail 135, inputs failing anything 135
  LAST_CODE_DROPPED: codes differ 5,706, widths differ 5,706, packed bytes differ 5,706, round trips fail 5,706, inputs failing anything 2,853
  SIGNED_BYTE: codes differ 856, widths differ 562, packed bytes differ 856, round trips fail 856, inputs failing anything 428
  KEY_COLLISION: codes differ 114, widths differ 113, packed bytes differ 114, round trips fail 114, inputs failing anything 58
caught 10 of 10
```

The independent check, `xcheck.py`, reads the dump of all 3,000 inputs:

```python
# Independent Python LZW (dict keyed by byte strings, widths from int.bit_length, packing into one big integer), compared with LzwLab's dump
import sys, base64, hashlib
CLEAR, END, FIRST, FULL = 256, 257, 258, 4096
def w_for(n): return max(9, min(12, (n - 1).bit_length()))          # smallest w >= 9 with 2**w >= n
def lzw(data, reset, end_lag=True):
    d = {bytes([i]): i for i in range(256)}; nxt = FIRST; out = []; resets = 0
    if not data: return [(END, w_for(nxt))], 0
    cur = data[:1]
    for b in data[1:]:
        cand = cur + bytes([b])
        if cand in d: cur = cand; continue
        out.append((d[cur], w_for(nxt)))
        if nxt < FULL: d[cand] = nxt; nxt += 1
        elif reset:
            out.append((CLEAR, w_for(nxt))); d = {bytes([i]): i for i in range(256)}; nxt = FIRST; resets += 1
        cur = bytes([b])
    out.append((d[cur], w_for(nxt))); out.append((END, w_for(min(nxt + 1, FULL)) if end_lag else w_for(nxt)))
    return out, resets
def pack(codes):
    v = 0; pos = 0
    for c, w in codes: v |= c << pos; pos += w
    return v.to_bytes((pos + 7) // 8, 'little')
lines = open(sys.argv[1]).read().split('\n')
ins = [base64.b64decode(l[3:]) for l in lines if l.startswith('IN ')]
res = [l.split() for l in lines if l.startswith('RESET ') or l.startswith('FREEZE ')]
diff = 0; same_policy = 0; end_sens = 0; total = 0
for i, x in enumerate(ins):
    outs = []
    for j, reset in enumerate((True, False)):
        codes, rs = lzw(x, reset); p = pack(codes); outs.append(p)
        mine = [('RESET' if reset else 'FREEZE'), str(len(codes)), str(rs), str(len(p)), hashlib.md5(p).hexdigest()[:12]]
        if mine != res[2 * i + j]: diff += 1
        total += 1
        if reset and pack(lzw(x, True, end_lag=False)[0]) != p: end_sens += 1
    if outs[0] == outs[1]: same_policy += 1
print(f'{len(ins):,} inputs x 2 policies = {total:,} streams; streams differing from Java (code count, resets, length, md5): {diff}')
print(f'inputs where RESET and FREEZE give the same bytes: {same_policy:,} (the others filled the 4,096-code table)')
print(f'sensitivity: END written at the width of next instead of next + 1 changes {end_sens:,} RESET streams')
```

```text
3,000 inputs x 2 policies = 6,000 streams; streams differing from Java (code count, resets, length, md5): 0
inputs where RESET and FREEZE give the same bytes: 2,862 (the others filled the 4,096-code table)
sensitivity: END written at the width of next instead of next + 1 changes 1 RESET streams
```

- Every one of the 6,000 streams has the same code count, reset count, length and md5 prefix in Python.
- 2,862 inputs give the same bytes with either policy; the other 138 are exactly the ones that filled the table, the same 138 that `DECODER_NO_CAP` and `CLEAR_KEEPS_TABLE` broke.
- The sensitivity line shows how rarely the END width matters: 1 stream.

## 8. How the built-in pieces work inside
- **`HashMap<Integer, Integer>`:** each `(prefix, byte)` key is boxed into an `Integer` (values −128 to 127 are cached, the rest allocated), hashed, and stored in a node; a lookup per input byte. Simple, and fast enough (32–35 ms a megabyte here), but it allocates.
- **A dense `int[4096 * 256]` child table:** `child[w * 256 + c]` is the code, 0 = none (code 0 is a literal, never a child). One array read per byte, no allocation, but 4 MB that must be cleared on every reset: `Arrays.fill` writes all 4 MB each time; an undo list of the ≤ 3,838 slots that were set clears only those.
- **`ByteArrayOutputStream`:** a growing `byte[]` (it doubles); `toByteArray()` copies it out.
- **The bit accumulator:** a `long` holds up to 64 bits; `write` ORs the code in at bit `n` and spills whole bytes; `read` refills a byte at a time. With codes ≤ 16 bits and at most 7 leftover bits it never overflows.
- **`BitSet`:** the truth's packer sets bit by bit; `toByteArray()` is little-endian (bit 0 of byte 0 first) and drops trailing zero bytes, so the truth pads with `Arrays.copyOf` to the exact length.
- **`Deflater(9)`:** LZ77 with Huffman codes (Days 97 and 96, Backend Day 109), only for comparing sizes.
- **`MessageDigest.getInstance("MD5")`:** a short fingerprint of each packed stream for the dump (not for security).

## 9. Dry run
**Encoding `TOBEORNOTTOBEORTOBEORNOT`** (the lab's demo 1): `T` then `O`: `TO` unknown, so write 84 (`T`), add 258 = `TO`. The same for `OB`, `BE`, `EO`, `OR`, `RN`, `NO`, `OT`, `TT` (codes 259–266). Then `TO` is known: extend to `TOB`, unknown: write 258, add 267 = `TOB`. Then `BE` → 260 (add `BEO`), `OR` → 262 (add `ORT`), `TOB` → 267 (add `TOBE`), `EO` → 261, `RN` → 263, `OT` → 265 and END. **17 codes** (16 + END) × 9 bits = 153 bits = **20 bytes** for 24.

**Decoding `abababa`** = codes 97, 98, 258, 260:
| Read | `next` | Output | Add |
|---|---|---|---|
| 97 | 258 | `a` | (no previous) |
| 98 | 258 | `b` | 258 = `a` + `b` = `ab` |
| 258 | 259 | `ab` | 259 = `b` + `a` = `ba` |
| 260 | 260 | **260 = next: KwKwK** → `ab` + `a` = `aba` | 260 = `ab` + `a` = `aba` |

Output `a b ab aba` = `abababa`. For `aaaaaaa` the codes are 97, 258, 259, 97: both 258 and 259 arrive as KwKwK.

**The width switches** (demo 3): code #255 is the first written with `next` = 513, so it's the first 10-bit code; 11 bits from code #767, 12 from #1,791; with RESET the first CLEAR comes after code #3,838 and the widths start again at 9.

## 10. Sizes and speed, measured
**Sizes** (from the lab's output in section 7):
- **Text, 100,000 bytes:** RESET-12 37,048, FREEZE-12 33,046, RESET-16 32,336, `Deflater` level 9 31,468. LZW is in the same league as Deflate on simple text, but behind.
- **Text, noise, text:** RESET adapts (106,140) better than FREEZE (107,878); 16 bits is worse here (110,321), because noise fills a big dictionary with useless strings and every code costs more bits.
- **Noise, 50,000 bytes:** LZW **expands** it to 68,428 (+37%): every code is 9–12 bits for about one byte. `Deflater` stores it almost as is (50,026), because Deflate has "stored" blocks. A real format needs a "store raw" fallback.
- **All `a`, 100,000 bytes:** 529 bytes (the matches grow by one each time: about √(2n) codes); `Deflater` 121.

**Speed** (`LzwTimed`, 1,000,000 bytes of text, best of 12 rounds, 6 runs + the pasted one):

| Encoder | Time |
|---|---|
| `HashMap` trie (the lab's) | 32,818–35,386 µs |
| dense table, cleared with `Arrays.fill` | 24,324–26,381 µs |
| dense table, cleared with an undo list | 14,537–15,463 µs |
| decode (the lab's) | 7,535–7,816 µs |

```java
import java.util.*;
// Timing LZW on 1,000,000 bytes of text: the lab's HashMap trie, a dense child table int[4096 * 256] cleared with Arrays.fill on every reset,
// the same table clearing only the slots it set, and the lab's decoder
public class LzwTimed {
    static byte[] dense(byte[] in) { return dense(in, false); }
    static byte[] dense(byte[] in, boolean undo) {                       // same codes and bits as LzwLab.encode(in, RESET), with child[code * 256 + byte] instead of a map
        int[] child = new int[LzwLab.full() * 256], used = new int[LzwLab.full()]; int next = LzwLab.FIRST; LzwLab.BitWriter bw = new LzwLab.BitWriter();
        if (in.length == 0) { bw.write(LzwLab.END, 9); return bw.finish(); }
        int w = in[0] & 0xFF;
        for (int i = 1; i < in.length; i++) {
            int c = in[i] & 0xFF, k = child[w * 256 + c];
            if (k != 0) { w = k; continue; }                // 0 means "no child": code 0 can never be a child, it is a literal
            bw.write(w, LzwLab.width(next));
            if (next < LzwLab.full()) { used[next - LzwLab.FIRST] = w * 256 + c; child[w * 256 + c] = next++; }
            else { bw.write(LzwLab.CLEAR, LzwLab.width(next)); if (undo) for (int u = 0; u < next - LzwLab.FIRST; u++) child[used[u]] = 0; else Arrays.fill(child, 0); next = LzwLab.FIRST; resets++; }
            w = c;
        }
        bw.write(w, LzwLab.width(next)); bw.write(LzwLab.END, LzwLab.width(Math.min(next + 1, LzwLab.full())));
        return bw.finish();
    }
    static int resets;
    public static void main(String[] args) {
        byte[] txt = LzwLab.text(new Random(12006), 1_000_000);
        byte[] a = LzwLab.encode(txt, LzwLab.Policy.RESET).packed, b = dense(txt), c = dense(txt, true);
        System.out.printf("1,000,000 bytes of text -> %,d bytes, %d resets; both dense tables give the same bytes: %b; decodes back: %b%n", a.length, resets / 2, Arrays.equals(a, b) && Arrays.equals(a, c), Arrays.equals(LzwLab.decode(a), txt));
        long[] best = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE}; long sink = 0;
        for (int round = 0; round < 12; round++) {               // the first rounds warm up the JIT; the best of 12 is reported
            long t0 = System.nanoTime(); sink += LzwLab.encode(txt, LzwLab.Policy.RESET).packed.length; long t1 = System.nanoTime();
            sink += dense(txt).length; long t2 = System.nanoTime(); sink += dense(txt, true).length; long t2b = System.nanoTime(); sink += LzwLab.decode(a).length; long t3 = System.nanoTime();
            best[0] = Math.min(best[0], t1 - t0); best[1] = Math.min(best[1], t2 - t1); best[3] = Math.min(best[3], t2b - t2); best[2] = Math.min(best[2], t3 - t2b);
        }
        System.out.printf("TIME encode HashMap %d us, dense + fill %d us, dense + undo list %d us, decode %d us (best of 12; sink %d)%n", best[0] / 1000, best[1] / 1000, best[3] / 1000, best[2] / 1000, sink % 7);
    }
}
```

Real output (JDK 21):

```text
1,000,000 bytes of text -> 370,077 bytes, 68 resets; both dense tables give the same bytes: true; decodes back: true
TIME encode HashMap 33766 us, dense + fill 25477 us, dense + undo list 15463 us, decode 7816 us (best of 12; sink 6)
```

What it shows:
- The dense table is only a little faster than the `HashMap` while every reset clears all of it: `Arrays.fill` of 4 MB × 68 resets is about 270 MB of writes per megabyte of input. With the undo list the reset is cheap, and the dense table wins clearly.
- Decoding is faster than encoding: one array lookup per code and a copy of the string, no searching.
- **Memory** (worked out, not measured): the decoder needs 4,096 × (4 + 1 + 4 + 1) bytes ≈ 40 KB; the dense encoder 4 MB; the `HashMap` encoder about 4,096 entries × ~50 bytes ≈ 200 KB.

## 11. Extensibility: likely follow-ups
- **Wider codes:** `MAXBITS = 16` like `compress -b16` (from memory): better on long steady data, worse on changing data.
- **Smarter reset:** watch the ratio and send CLEAR only when it gets worse (Unix `compress`, from memory).
- **A raw fallback:** if a block got bigger, store it raw with a flag.
- **GIF:** the minimum code size depends on the number of colours (e.g. 2 bits + 1 for a 4-colour image), CLEAR and END are `2^min` and `2^min + 1`, and the codes go into sub-blocks of 255 bytes (from memory).
- **TIFF/PDF "early change":** the width switches one code early on both sides (from memory); a decoder must know which convention the file uses.
- **Better successors:** Deflate (LZ77 + Huffman) won after the LZW patents (from memory, they expired around 2003–2004); LZMA, zstd and Brotli are far better.

## 12. Common mistakes
1. **Forgetting KwKwK:** the decoder crashes on `aaaa…` or `ababa…`.
2. **KwKwK with the wrong byte:** it's the **first** byte of the previous string.
3. **Width switches without the lag:** the decoder must use `next + 1`.
4. **No cap at full:** 13-bit reads after 4,096 codes.
5. **Adding entries when full** in FREEZE mode.
6. **CLEAR that doesn't reset `next` and "no previous".**
7. **Dropping the last match** at the end of the input.
8. **Signed bytes** as codes.
9. **A trie key that can collide** (`w * 255 + c`, or a hash used as a key).
10. **Testing only the round trip on short strings:** the width switches and the full table never happen below about 250 codes; random tests need long inputs too.
11. **Assuming LZW always shrinks data:** random data grows by about a third.

## 13. Every-corner checklist
- [ ] Empty input: just END (9 bits) = 2 bytes. One byte: the literal + END.
- [ ] `aaaa…` and `abab…`: KwKwK; the matches grow one byte at a time.
- [ ] Width switches at `next` = 513, 1,025, 2,049 (encoder) and one code later in the decoder's own count.
- [ ] Table full: width stays 12; RESET writes CLEAR at 12 bits; FREEZE adds nothing.
- [ ] After CLEAR: `next = 258`, no previous code, the first code at 9 bits.
- [ ] END width uses `min(next + 1, 4096)`.
- [ ] Bytes 0x80–0xFF; all 256 values in one input.
- [ ] LSB-first on both sides; the last partial byte flushed.
- [ ] Tests: a naive string encoder, its own packer, round trips, long inputs that fill the table, a second program in another language, planted bugs.

## 14. Interview questions with answers
1. **How does LZW work?** Start with all single bytes in a dictionary; repeatedly write the code of the longest known string, then add "that string + the next byte" as a new code.
2. **How does the decoder get the dictionary?** It rebuilds it: after decoding each code, it adds "previous string + first byte of this string", the same entry the encoder added one step earlier.
3. **What's the KwKwK case?** The encoder uses an entry it made one step ago, before the decoder could add it. The decoder sees `code == next` and builds `prev + prev[0]`.
4. **Why variable-width codes?** Early on, codes are small; writing them in 12 bits wastes space. Start at 9 and add a bit each time the table doubles.
5. **What happens when the table is full?** Reset (CLEAR, start over), freeze (stop adding), or reset only when the ratio drops.
6. **Why is LZW worse than Deflate?** Its dictionary grows one byte per entry, it can't refer back to any earlier position like LZ77, and it has no entropy coding of the codes (every code at the same width). It is simpler and needs only a small table.
7. **Cost?** O(n) time; the encoder's dictionary lookups and the decoder's string copies; 4,096 entries of memory.
8. **Where is it used?** GIF, TIFF (optionally), PDF's LZWDecode filter, Unix `compress` (`.Z`) (from memory).
9. **What breaks if the encoder and decoder disagree by one on widths?** Everything after the first switch: the reader is misaligned, so every later code is garbage.
10. **How would you test it?** A naive encoder written differently (real strings), bit-exact comparison, round trips, inputs long enough to fill the table, and planted bugs to prove the tests can fail.

## 15. Scenario-based questions
1. **"Our GIF decoder works on small images but large ones turn to noise halfway."** The width switch or the cap at 12 bits is off by one, or CLEAR isn't handled.
2. **"Decoding crashes on images with large areas of one colour."** The KwKwK case is missing.
3. **"Our TIFF reader decodes files from one program but not another."** One uses "early change" and the other doesn't (from memory, TIFF LZW switches a code early).
4. **"Compressing our already-compressed backups made them bigger."** Random-looking data expands under LZW; detect it and store raw.
5. **"Compression is slow on huge files."** Profile the dictionary: a `HashMap` boxes keys; a dense table with a cheap reset (undo list) was 2.2–2.4× faster here.
6. **"Files ending in a long run of one byte lose the end."** The last match is never written.

## 16. Quick revision
- Codes: 0–255 bytes, 256 CLEAR, 257 END, new from 258; 9 → 12 bits.
- Encode: extend while known; write `w`; add `w + c`; `w = c`; at the end write `w` and END.
- Decode: one entry behind; width from `next + 1` (capped; `next` after a start or CLEAR); `code == next` → `prev + prev[0]`; add `prev + s[0]`.
- Full: RESET (CLEAR) or FREEZE; never 13 bits.
- Corners: empty, 1 byte, runs, `abab`, the last code, signed bytes, the END width.
- Test: a naive encoder, its own packer, long inputs, another language, planted bugs.
