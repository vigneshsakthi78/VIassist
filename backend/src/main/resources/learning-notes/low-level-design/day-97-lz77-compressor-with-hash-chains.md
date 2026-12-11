# Day 97: Design an LZ77 Compressor with Hash Chains (replace every repeated string with "go back d bytes and copy l bytes", find those repeats fast with a hash table of chains, and choose between taking a match now or waiting one byte for a longer one; the same match finder that sits inside DEFLATE, gzip, zip and PNG)

**Goal:**
- Design `compress(byte[]) → byte[]` and `decompress(byte[]) → byte[]` with **LZ77** in the simple **LZSS** format:
  - **Tokens:** the output is a list of tokens; each is either a **literal** (one byte, copied as is) or a **match** `<d, l>` meaning "copy `l` bytes starting `d` bytes back in what you have already produced".
  - **The window:** a match may reach back at most 4,096 bytes (12 bits for `d − 1`) and copy 3 to 18 bytes (4 bits for `l − 3`). Shorter matches don't pay: a match costs 17 bits, three literals cost 27.
  - **The format:** the original length (4 bytes), then groups of up to 8 tokens, each group led by a **flag byte** whose bit k says whether token k is a match (1) or a literal (0); a literal is 1 byte, a match is 2 bytes.
  - **Finding matches with hash chains:** hash the next 3 bytes; `head[h]` holds the most recent position with that hash and `prev[p]` the one before position p with the same hash. Walking the chain visits earlier candidates nearest first; compare bytes to get the real match length, keep the longest, stop at the window edge or after `maxChain` candidates.
  - **Greedy or lazy parsing:** greedy takes the longest match at each position. Lazy (what zlib does at levels 4–9) first looks one byte ahead, and if a longer match starts there, emits one literal and takes the longer match instead.
- Get the edge cases right: matches that **overlap** what they're copying (`aaaaaaaa` is `a` then `<1, 7>`), matches clipped at the end of the input, distance exactly 4,096, length exactly 18, a last group with fewer than 8 tokens, bytes above 127, and inputs that don't compress (random data grows by an eighth here).
- Know what interviewers probe: why hash chains instead of a search of the whole window, what the chain limit trades, greedy vs lazy vs optimal parsing, why the decoder is so much faster than the encoder, why `System.arraycopy` is wrong for overlapping matches, and how LZ77 and Huffman combine in DEFLATE.
- Ready for: "Implement LZ77", "Design a file compressor", "How does gzip find repeats?", "Why is decompression faster than compression?", "What do compression levels 1 to 9 change?".

**Run:** `javac LzLab.java && java LzLab` on JDK 21 (about 8 s: three worked examples, 14 tests, 2,000 random inputs and 12 planted bugs). The timed part uses the lab's methods: `javac LzLab.java LzTimed.java && java LzTimed` (about 10 s; times change on every run, sizes don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about zlib's internals, gzip, zstd, LZ4, Snappy and Brotli is as I know it, except for the zlib sizes and speeds measured here through `java.util.zip.Deflater` and `Inflater`.
- `LzLab` printed the same output on 6 runs (md5 `6d0ee062`), and the pasted output is a 7th. All 14 tests passed, all 12 planted bugs failed at least one check, and the real design passed all 2,000 random inputs.
- **The checks on every input, for both greedy and lazy parsing:**
  - **Hash chains = brute force:** with an unlimited chain, the tokens must be exactly the tokens of a brute-force matcher that tries every distance from 1 to 4,096 and keeps the longest, nearest on ties. This catches a match finder that misses matches or picks a different one.
  - **Round trip:** `decompress(compress(x))` must equal `x` byte for byte.
  - **Size formula:** the output must be exactly 4 + ⌈tokens / 8⌉ + literals + 2 × matches bytes.
  - **Never better than optimal:** the token cost (9 bits a literal, 17 a match) must be at least the optimum found by dynamic programming over all parses.
  - **A short chain still round-trips:** with a chain limit of 4 (different, worse matches) the output must still decode exactly.
  - **Random inputs:** each seed (97,000 to 98,999, spread by multiplying by a large odd constant) makes 0–499 bytes from one of four shapes: uniform over a few or many byte values, a skewed shape, bytes 128–255 only, or lowercase letters with frequent copies of earlier text.
- **A second, independent implementation:** a Python version (brute-force longest match, its own encoder for the format) produced exactly the same compressed bytes as the Java, greedy and lazy, on 500 random inputs (0 of 500 differ; the Java prints them with `java LzLab dump`).
- `LzTimed` checks that every compressed corpus decodes back exactly. Sizes are the same on every run; speeds are ranges over 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - Two tests (9 and 10) failed on the first run because **I** had worked out their expected tokens wrongly by hand (I wrote distances 9 and 13; the real distances are 10 and 10, as the dry run in section 9 shows). The program was right; I fixed the expected strings.
  - The planted bug `DIST4097` (allowing distance 4,097, which doesn't fit in 12 bits) was not caught at first: test 7 meant to plant a repeat at distance 4,097 but actually planted one at 4,098. I fixed the test to plant distances 4,096 and 4,097. The md5 runs were after both fixes.
  - `DIST4097` is caught only by that test, not by random inputs: they are under 500 bytes, so no distance comes near 4,096. The other 11 bugs are caught by random inputs too.

**What you'll be able to do after this:**
- Compress a short string by hand into literals and `<d, l>` matches, greedy and lazy, and write the bytes.
- Explain hash chains, the chain limit and lazy matching, and what zlib's levels change.
- Decode overlapping matches correctly and say why `System.arraycopy` is wrong for them.
- Explain why LZ77 alone beat Huffman alone on English-like text but lost on DNA-like data, and why DEFLATE uses both.

---

## 1. Words you need today

**One-line summary:** LZ77 turns repeats into back-references; the rest of the lesson is how to find good ones fast.

| Word | Meaning | Example from today |
|---|---|---|
| **Literal** | A byte written as is | `a` |
| **Match (back-reference)** | "Copy `l` bytes from `d` bytes back in the output so far" | `<7,4>` copies `abra` |
| **Distance `d`** | How far back the copy starts: 1 means "the previous byte" | 1 to 4,096 here |
| **Length `l`** | How many bytes to copy | 3 to 18 here |
| **Window** | The part of the past a match may point into | the last 4,096 bytes |
| **Overlapping match** | A match with `d < l`: it copies bytes it is still writing, which repeats a pattern | `a<1,9>` is ten `a`s |
| **Token** | One literal or one match | `abracad<7,4> <12,11>` is 10 tokens |
| **Flag byte** | One byte per 8 tokens; bit k says whether token k is a match | `0x80`: only token 7 is a match |
| **LZSS** | The LZ77 variant with a flag bit per token and a minimum match length, so short matches don't cost more than literals | today's format |
| **Hash chain** | A linked list (in two `int` arrays) of earlier positions whose next 3 bytes have the same hash | `head[h]`, `prev[p]` |
| **Chain limit** | The most candidates checked per position | 4 (fast) to 4,096 (thorough) |
| **Greedy parsing** | Take the longest match at each position | `<14,3><10,5>` in section 9 |
| **Lazy parsing** | Before taking a match, check whether a longer one starts one byte later | `a<10,7>` in section 9 |
| **Optimal parsing** | Choose the cheapest sequence of tokens overall (dynamic programming) | used here as a check |
| **DEFLATE** | LZ77 with a 32 KiB window and lengths 3–258, then Huffman codes for literals, lengths and distances | `java.util.zip.Deflater` |

---

## 2. Requirements

**One-line summary:** exact round trips first, then good compression, then speed, with the trade-off adjustable.

**Functional:**
1. `compress(byte[] in)` returns bytes from which `decompress` gives back `in` exactly, for every input, including empty.
2. Matches reach back at most 4,096 bytes and copy 3 to 18 bytes; matches may overlap the bytes they produce.
3. The compressor can be tuned: a chain limit (speed vs size) and greedy or lazy parsing.
4. The output format is self-describing enough to decode with no other information: original length first.

**Non-functional:**
- The decoder must never read outside its input or output, even on corrupt data: it checks every distance and length.
- Memory: O(n) for the input's `prev` array plus a fixed 4,096-entry `head` (real compressors keep `prev` only for the window: 32 K entries in zlib).
- Deterministic output: the same input and settings always give the same bytes.

**Out of scope (say so in the interview):** the entropy coding stage (Huffman, Day 96), streaming with a sliding buffer, checksums, and a stored (uncompressed) mode for incompressible data; section 11 covers each.

---

## 3. Entities and responsibilities

**One-line summary:** a match finder, a parser, an encoder and a decoder, each replaceable.

| Class or method | Responsibility |
|---|---|
| `Matcher` (interface) | `find(i)` returns the best `{distance, length}` at position i; `insert(i)` makes position i available to later searches |
| `HashChains` | The fast matcher: `head[4096]`, `prev[n]`, a 3-byte hash, nearest-first chain walk with a limit |
| `Brute` | The reference matcher: tries every distance; used only by the checks |
| `parse(x, matcher, lazy)` | Turns the input into tokens, greedy or lazy, inserting every position it passes |
| `encode(n, tokens)` | Writes the length, the flag bytes and the token bytes |
| `decompress(z)` | Reads groups and tokens and copies matches byte by byte |
| `optimalBits(x)` | Dynamic programming over positions: the cheapest token cost possible |

The `Matcher` interface is the design decision that makes testing cheap: the parser is the same code for both matchers, so "hash chains give the same tokens as brute force" isolates the match finder.

---

## 4. The flow

**One-line summary:** search, insert, choose, emit; then the decoder replays the tokens.

```text
compress:
  i = 0
  while i < n:
      (d, l) = find(i); insert(i)
      if lazy and l >= 3 and find(i+1).length > l:  emit literal x[i]; i += 1; continue
      if l >= 3:  emit <d, l>; insert(i+1 .. i+l-1); i += l
      else:       emit literal x[i]; i += 1
  write: length (4 bytes) | flag byte | up to 8 tokens | flag byte | ... 

decompress:
  read n; while out < n: every 8 tokens read a flag byte;
      bit 0 -> copy one byte;  bit 1 -> read 2 bytes -> (d, l); copy out[o] = out[o - d] l times
```

```text
hash chains for the 3-byte string at position i:

  head[h] ──► 412 ──► 377 ──► 90 ──► -1        prev[412] = 377, prev[377] = 90, prev[90] = -1
              nearest          farthest         stop at -1, at i − p > 4096, or after maxChain candidates
```

---

## 5. APIs

**One-line summary:** two public calls and two knobs.

```java
byte[] compress(byte[] in);                              // defaults: chain 128, lazy
byte[] compress(byte[] in, int maxChain, boolean lazy);  // the knobs
byte[] decompress(byte[] z);                             // throws IllegalStateException on a bad match
List<int[]> parse(byte[] x, Matcher m, boolean lazy);    // tokens, for tests and tools
```

- A token is `int[]{d, l, b}`: `{0, 0, byte}` for a literal, `{d, l, 0}` for a match.
- **Why the length first:** the decoder knows when to stop, so the unused bits of the last flag byte are never read as tokens.

---

## 6. The key design decisions

**One-line summary:** six choices, each with the alternative an interviewer may suggest.

1. **12-bit distance, 4-bit length (LZSS, like the classic 1989 Okumura format), not DEFLATE's 32 KiB and 258.** Two bytes per match keeps the format byte-aligned and simple. The cost: a small window and short maximum length; the logs corpus in section 10 shows the window limit.
2. **Minimum match of 3.** A match costs 17 bits; two literals cost 18 bits, so a 2-byte match would save 1 bit and make the format harder (the length field would need a code for 2); three literals cost 27, so length 3 is the first clear win. The planted bug `MIN2` emits length-2 matches the 4-bit field can't represent.
3. **Hash chains over 3 bytes, not a search of the window.** Brute force tries 4,096 distances per position; chains try only positions that start with a byte triple of the same hash, nearest first. With an unlimited chain they find exactly the same matches (checked on every input).
4. **Insert every position, including inside matches.** Skipping them is faster but misses later matches (planted bug `NOINSERTINMATCH`). zlib's fastest levels do skip inserts inside long matches, on purpose, as I know it.
5. **Nearest candidate on ties.** Smaller distances are more likely to repeat and, in DEFLATE, get shorter distance codes; it also makes output reproducible.
6. **Byte-by-byte copy in the decoder.** It's what makes overlapping matches work: `a<1,9>` copies the `a` it just wrote, nine times.

---

## 7. The full program

`LzLab.java`: both matchers, greedy and lazy parsing, the format, the optimal-parse check, 14 tests, 2,000 random inputs and 12 planted bugs.

```java
import java.util.*;

public class LzLab {                                                            // LLD Day 97: an LZ77 compressor (LZSS format) with hash chains, greedy and lazy parsing
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final int WINDOW = 4096, MIN = 3, MAX = 18, HASH_BITS = 12;            // 12-bit distance (1..4096), 4-bit length (3..18)

    // ---------- match finders ----------
    interface Matcher { int[] find(int i); void insert(int i); }                  // find returns {distance, length}; length 0 = no match
    static final class HashChains implements Matcher {
        final byte[] x; final int[] head = new int[1 << HASH_BITS], prev; final int maxChain;
        HashChains(byte[] x, int maxChain) { this.x = x; this.maxChain = maxChain; prev = new int[x.length]; Arrays.fill(head, -1); }
        int hash(int i) { return (((x[i] & 0xFF) << 10) ^ ((x[i + 1] & 0xFF) << 5) ^ (x[i + 2] & 0xFF)) & ((1 << HASH_BITS) - 1); }
        public void insert(int i) { if (i + MIN > x.length) return; int h = hash(i); prev[i] = head[h]; head[h] = i; }
        public int[] find(int i) {
            if (i + MIN > x.length) return new int[]{0, 0};
            int limit = bug("ENDCLIP") ? MAX : Math.min(bug("LEN19") ? MAX + 1 : MAX, x.length - i);
            int best = 0, bestD = 0, chain = maxChain;
            for (int c = head[hash(i)]; c >= 0 && i - c <= (bug("DIST4097") ? WINDOW + 1 : WINDOW) && chain-- > 0; c = prev[c]) {   // nearest first
                int l = 0; while (l < limit && x[c + l] == x[i + l]) l++;          // may run past i: an overlapping match
                if (bug("FARTHEST") ? l >= best && l > 0 : l > best) { best = l; bestD = i - c; if (bug("MATCHFIRST") ? l >= MIN : l == limit) break; }
            }
            return new int[]{bestD, best};
        }
    }
    static final class Brute implements Matcher {                                 // the reference: try every distance 1..4096, keep the longest, nearest on ties
        final byte[] x; Brute(byte[] x) { this.x = x; }
        public void insert(int i) { }
        public int[] find(int i) {
            int limit = Math.min(MAX, x.length - i), best = 0, bestD = 0;
            if (limit < MIN) return new int[]{0, 0};
            for (int d = 1; d <= Math.min(WINDOW, i); d++) { int l = 0; while (l < limit && x[i - d + l] == x[i + l]) l++; if (l > best) { best = l; bestD = d; } }
            return new int[]{bestD, best};
        }
    }

    // ---------- parsing into tokens: {0, 0, byte} is a literal, {d, len, 0} a match ----------
    static List<int[]> parse(byte[] x, Matcher m, boolean lazy) {
        List<int[]> t = new ArrayList<>(); int i = 0;
        while (i < x.length) {
            int[] f = m.find(i); m.insert(i);
            if (lazy && f[1] >= MIN && i + 1 < x.length) {
                int[] g = m.find(i + 1);
                if (g[1] > f[1]) { t.add(new int[]{0, 0, x[i] & 0xFF}); i++; continue; }   // a longer match starts one byte later: emit a literal and move on
            }
            if (f[1] >= (bug("MIN2") ? 2 : MIN)) {
                t.add(new int[]{f[0], f[1], 0});
                if (!bug("NOINSERTINMATCH")) for (int k = 1; k < f[1]; k++) m.insert(i + k);   // every position goes into the chains, or later matches are missed
                i += f[1];
            } else { t.add(new int[]{0, 0, x[i] & 0xFF}); i++; }
        }
        return t;
    }

    // ---------- the format: 4-byte length, then groups of a flag byte (bit k = 1: token k is a match) and up to 8 tokens ----------
    static byte[] encode(int n, List<int[]> toks) {
        byte[] out = new byte[4 + toks.size() * 2 + (toks.size() + 7) / 8]; int p = 0;
        for (int s = 24; s >= 0; s -= 8) out[p++] = (byte) (n >>> s);
        int flagPos = -1, flags = 0, k = 0;
        for (int[] t : toks) {
            if (k == 0) { flagPos = p++; flags = 0; }
            if (t[1] == 0) out[p++] = (byte) t[2];
            else {
                int d = bug("DISTNOMINUS1") ? t[0] : t[0] - 1;
                out[p++] = (byte) (d >>> 4); out[p++] = (byte) ((d & 0xF) << 4 | (t[1] - 3));
                flags |= bug("FLAGORDER") ? 0x80 >>> k : 1 << k;
            }
            if (++k == 8) { out[flagPos] = (byte) flags; k = 0; }
        }
        if (k > 0 && !bug("PARTIALFLAG")) out[flagPos] = (byte) flags;           // the last, partly filled group
        return Arrays.copyOf(out, p);
    }
    static byte[] compress(byte[] x, int maxChain, boolean lazy) { return encode(x.length, parse(x, new HashChains(x, maxChain), lazy)); }
    static byte[] compress(byte[] x) { return compress(x, 128, true); }

    static byte[] decompress(byte[] z) {
        int p = 0, n = 0; for (int s = 0; s < 4; s++) n = (n << 8) | (z[p++] & 0xFF);
        byte[] out = new byte[n]; int o = 0, flags = 0, k = 8;
        while (o < n) {
            if (k == 8) { flags = z[p++] & 0xFF; k = 0; }
            if ((flags >> k++ & 1) == 0) out[o++] = z[p++];
            else {
                int hi = z[p++] & 0xFF, lo = bug("SIGNEDBYTE") ? z[p++] : z[p++] & 0xFF;
                int d = (hi << 4 | lo >> 4) + 1, len = (lo & 0xF) + 3;
                if (d > o || o + len > n) throw new IllegalStateException("bad match " + d + "," + len + " at " + o);
                if (bug("NOOVERLAP")) { System.arraycopy(out, o - d, out, o, len); o += len; }   // copies as if through a temporary array: wrong when d < len
                else for (int j = 0; j < len; j++, o++) out[o] = out[o - d];        // byte by byte, so a match can copy bytes it is still writing
            }
        }
        return out;
    }

    // ---------- checks ----------
    static long bits(List<int[]> t) { long b = 0; for (int[] x : t) b += x[1] == 0 ? 9 : 17; return b; }   // flag bit + 8, or flag bit + 16
    static long optimalBits(byte[] x) {                                          // dynamic programming over positions, with the brute-force longest match
        Brute br = new Brute(x); long[] c = new long[x.length + 1];
        for (int i = x.length - 1; i >= 0; i--) { c[i] = 9 + c[i + 1]; int L = br.find(i)[1]; for (int l = MIN; l <= L; l++) c[i] = Math.min(c[i], 17 + c[i + l]); }
        return c[0];
    }
    static String same(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return a.size() + " vs " + b.size() + " tokens";
        for (int i = 0; i < a.size(); i++) if (!Arrays.equals(a.get(i), b.get(i))) return "token " + i + " differs";
        return null;
    }
    static String check(byte[] x) {
        long opt = optimalBits(x);
        for (boolean lazy : new boolean[]{false, true}) {
            List<int[]> h = parse(x, new HashChains(x, WINDOW), lazy), b = parse(x, new Brute(x), lazy);
            String s = same(h, b); if (s != null) return (lazy ? "lazy" : "greedy") + " hash chains vs brute force: " + s;
            byte[] z = encode(x.length, h);
            if (!Arrays.equals(decompress(z), x)) return (lazy ? "lazy" : "greedy") + " round trip differs";
            long m = h.stream().filter(t -> t[1] > 0).count();
            if (z.length != 4 + (h.size() + 7) / 8 + (h.size() - m) + 2 * m) return "size formula";
            if (bits(h) < opt) return "beats the optimum?";
        }
        byte[] z4 = compress(x, 4, true); if (!Arrays.equals(decompress(z4), x)) return "chain 4 round trip differs";
        return null;
    }
    static String show(List<int[]> t) { StringBuilder s = new StringBuilder(); for (int[] x : t) s.append(x[1] == 0 ? String.valueOf((char) x[2]) : "<" + x[0] + "," + x[1] + ">"); return s.toString(); }

    // ---------- tests ----------
    interface T { String run(); }
    static byte[] b(String s) { return s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1); }
    static byte[] rep(String s, int n) { return b(s.repeat(n)); }
    static String tokensAre(String in, boolean lazy, String want) { String got = show(parse(b(in), new HashChains(b(in), WINDOW), lazy)); String c = check(b(in)); return c != null ? c : got.equals(want) ? null : "tokens " + got; }
    static final T[] TESTS = {
        () -> check(new byte[0]),                                                   // 1: empty
        () -> check(b("a")),                                                        // 2: one byte (no 3-byte hash possible)
        () -> tokensAre("aa", false, "aa"),                                         // 3: two bytes: too short to match
        () -> tokensAre("aaaaaaaaaa", false, "a<1,9>"),                             // 4: a run is one overlapping match (distance 1)
        () -> tokensAre("abcabcabcabc", false, "abc<3,9>"),                         // 5: overlapping with distance 3
        () -> tokensAre("a".repeat(40), false, "a<1,18><1,18><1,3>"),               // 6: lengths are capped at 18
        () -> { byte[] x = new byte[4200]; Random r = new Random(1); r.nextBytes(x); System.arraycopy(x, 0, x, 4096, 3); System.arraycopy(x, 53, x, 4150, 3);   // 7: distance 4096 allowed, 4097 not
            List<int[]> t = parse(x, new HashChains(x, WINDOW), false); boolean d4096 = t.stream().anyMatch(k -> k[0] == 4096), d4097 = t.stream().anyMatch(k -> k[0] > 4096);
            return !d4096 || d4097 ? "distance 4096 used " + d4096 + ", over 4096 used " + d4097 : Arrays.equals(decompress(encode(x.length, t)), x) ? null : "round trip"; },
        () -> check(new byte[]{(byte) 200, (byte) 201, (byte) 202, (byte) 200, (byte) 201, (byte) 202, (byte) 255}),   // 8: bytes above 127
        () -> tokensAre("abcxxbcdefghyyabcdefgh", false, "abcxxbcdefghyy<14,3><10,5>"),   // 9: greedy takes "abc", then "defgh"
        () -> tokensAre("abcxxbcdefghyyabcdefgh", true, "abcxxbcdefghyya<10,7>"),        // 10: lazy sees the longer "bcdefgh" one byte later
        () -> { byte[] x = rep("abcdefgh", 2); byte[] z = compress(x, WINDOW, false); return z.length == 4 + 2 + 8 + 2 * 1 ? null : "size " + z.length; },   // 11: 9 tokens: two flag bytes
        () -> { byte[] x = rep("ab", 1); byte[] z = compress(x); return z.length == 4 + 1 + 2 && Arrays.equals(decompress(z), x) ? null : "size " + z.length; },   // 12: a partial group
        () -> check(rep("xyz", 300)),                                               // 13: many maximal matches in a row
        () -> { byte[] x = b("q" + "abcdefghijklmnopqr".repeat(3)); List<int[]> t = parse(x, new HashChains(x, WINDOW), false); return show(t).equals("qabcdefghijklmnopqr<18,18><18,18>") ? check(x) : show(t); },   // 14: exactly 18 at distance 18
    };
    static int tests() { int f = 0; for (T t : TESTS) { String r; try { r = t.run(); } catch (Throwable e) { r = e.getClass().getSimpleName(); } if (r != null) f++; } return f; }

    static byte[] randomInput(long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); int n = r.nextInt(500), kind = r.nextInt(4), alpha = 1 + r.nextInt(r.nextBoolean() ? 4 : 256);
        byte[] x = new byte[n];
        for (int i = 0; i < n; i++) {
            if (kind == 3 && i > 8 && r.nextInt(4) == 0) { int d = 1 + r.nextInt(Math.min(i, 64)), l = 1 + r.nextInt(30); for (int j = 0; j < l && i < n; j++, i++) x[i] = x[i - d]; i--; continue; }   // copies of earlier text
            x[i] = (byte) switch (kind) { case 0 -> r.nextInt(alpha); case 1 -> Math.min(alpha - 1, (int) (-Math.log(1 - r.nextDouble()) * 2)); case 2 -> 128 + r.nextInt(Math.min(alpha, 128)); default -> 97 + r.nextInt(Math.min(alpha, 26)); };
        }
        return x;
    }
    static int randomFailures() { int f = 0; for (int s = 0; s < 2_000; s++) { String e; try { e = check(randomInput(97_000 + s)); } catch (Throwable t) { e = t.getClass().getSimpleName(); } if (e != null) f++; } return f; }

    public static void main(String[] a) {
        if (a.length > 0) { for (int s = 0; s < 500; s++) { byte[] x = randomInput(s); System.out.println(HexFormat.of().formatHex(x) + " " + HexFormat.of().formatHex(compress(x, WINDOW, false)) + " " + HexFormat.of().formatHex(compress(x, WINDOW, true))); } return; }   // "dump" for the Python check
        System.out.println("== 1. Worked examples ==");
        for (String s : new String[]{"abracadabra abracadabra", "aaaaaaaaaaaaaaaaaaaa", "abcxxbcdefghyyabcdefgh"}) {
            byte[] x = b(s);
            for (boolean lazy : new boolean[]{false, true}) {
                List<int[]> t = parse(x, new HashChains(x, WINDOW), lazy); byte[] z = encode(x.length, t);
                StringBuilder hex = new StringBuilder(); for (byte y : z) hex.append(String.format("%02x ", y));
                System.out.printf("  %-24s %-6s %s%n", "\"" + s + "\"", lazy ? "lazy" : "greedy", show(t));
                System.out.printf("  %-24s %-6s %d tokens, %d bits (optimum %d), %d bytes from %d: %s%n", "", "", t.size(), bits(t), optimalBits(x), z.length, x.length, hex.toString().trim());
            }
            System.out.println("  decompressed: " + new String(decompress(compress(x))));
        }
        System.out.println("\n== 2. Tests, random inputs and planted bugs ==");
        System.out.println("  " + (TESTS.length - tests()) + "/" + TESTS.length + " tests pass");
        System.out.println("  real design: " + randomFailures() + " of 2,000 random inputs fail (hash chains = brute force, round trip, size formula, bits >= optimum, chain 4 round trip)");
        String[] bugs = {"ENDCLIP", "LEN19", "DIST4097", "FARTHEST", "MATCHFIRST", "MIN2", "NOINSERTINMATCH", "DISTNOMINUS1", "FLAGORDER", "PARTIALFLAG", "SIGNEDBYTE", "NOOVERLAP"};
        int caught = 0;
        for (String bg : bugs) { BUGS.add(bg); int tf = tests(), rf = randomFailures(); BUGS.clear(); if (tf > 0 || rf > 0) caught++; System.out.printf("  planted bug %-16s %2d tests failed, %,5d of 2,000 inputs%n", bg, tf, rf); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. Worked examples ==
  "abracadabra abracadabra" greedy abracad<7,4> <12,11>
                                  10 tokens, 106 bits (optimum 106), 18 bytes from 23: 00 00 00 17 80 61 62 72 61 63 61 64 00 61 02 20 00 b8
  "abracadabra abracadabra" lazy   abracad<7,4> <12,11>
                                  10 tokens, 106 bits (optimum 106), 18 bytes from 23: 00 00 00 17 80 61 62 72 61 63 61 64 00 61 02 20 00 b8
  decompressed: abracadabra abracadabra
  "aaaaaaaaaaaaaaaaaaaa"   greedy a<1,18>a
                                  3 tokens, 35 bits (optimum 35), 9 bytes from 20: 00 00 00 14 02 61 00 0f 61
  "aaaaaaaaaaaaaaaaaaaa"   lazy   a<1,18>a
                                  3 tokens, 35 bits (optimum 35), 9 bytes from 20: 00 00 00 14 02 61 00 0f 61
  decompressed: aaaaaaaaaaaaaaaaaaaa
  "abcxxbcdefghyyabcdefgh" greedy abcxxbcdefghyy<14,3><10,5>
                                  16 tokens, 160 bits (optimum 152), 24 bytes from 22: 00 00 00 16 00 61 62 63 78 78 62 63 64 c0 65 66 67 68 79 79 00 d0 00 92
  "abcxxbcdefghyyabcdefgh" lazy   abcxxbcdefghyya<10,7>
                                  16 tokens, 152 bits (optimum 152), 23 bytes from 22: 00 00 00 16 00 61 62 63 78 78 62 63 64 80 65 66 67 68 79 79 61 00 94
  decompressed: abcxxbcdefghyyabcdefgh

== 2. Tests, random inputs and planted bugs ==
  14/14 tests pass
  real design: 0 of 2,000 random inputs fail (hash chains = brute force, round trip, size formula, bits >= optimum, chain 4 round trip)
  planted bug ENDCLIP           8 tests failed, 1,157 of 2,000 inputs
  planted bug LEN19             3 tests failed,   640 of 2,000 inputs
  planted bug DIST4097          1 tests failed,     0 of 2,000 inputs
  planted bug FARTHEST          0 tests failed, 1,137 of 2,000 inputs
  planted bug MATCHFIRST        0 tests failed, 1,107 of 2,000 inputs
  planted bug MIN2              2 tests failed, 1,466 of 2,000 inputs
  planted bug NOINSERTINMATCH   2 tests failed, 1,427 of 2,000 inputs
  planted bug DISTNOMINUS1      9 tests failed, 1,546 of 2,000 inputs
  planted bug FLAGORDER         8 tests failed, 1,531 of 2,000 inputs
  planted bug PARTIALFLAG       6 tests failed, 1,353 of 2,000 inputs
  planted bug SIGNEDBYTE        3 tests failed, 1,216 of 2,000 inputs
  planted bug NOOVERLAP         4 tests failed, 1,192 of 2,000 inputs
  12/12 planted bugs caught
```

---

## 8. How the built-in pieces work inside

**One-line summary:** two `int` arrays do the indexing, a list holds the tokens, and native zlib is the yardstick.

| Built-in | What it does inside | Cost |
|---|---|---|
| `int[] head`, `int[] prev` with `Arrays.fill(head, -1)` | Plain arrays; a chain is followed by `c = prev[c]` | O(1) per insert; O(chain length × match length) per search |
| `ArrayList<int[]>` | An `Object[]` that grows by about 1.5× when full | amortized O(1) per token |
| `System.arraycopy(src, s, dst, d, len)` | Documented to behave **as if** the bytes were first copied to a temporary array, so an overlapping copy within one array moves the old bytes, not the bytes just written | O(len), very fast, and **wrong** for `d < l` matches (planted bug `NOOVERLAP`): `a<1,9>` would copy `a` and then 8 zero bytes |
| `Arrays.copyOf(out, p)` | Allocates and copies | O(n), once at the end |
| `java.util.zip.Deflater` / `Inflater` | Thin wrappers over native zlib (`private native long deflateBytesBytes(...)` and `init` in `javap -p`); the level picks zlib's match-finder settings; `new Deflater(level, true)` writes raw DEFLATE | native; always call `end()` to free native memory |
| `HexFormat.of().formatHex` | JDK 17+, two hex digits per byte | O(n) |

**What zlib's levels change (as I know zlib's source):** each level is four numbers plus a strategy: `good_length` (when the current match is already this long, search only a quarter of the chain), `max_lazy` (don't look for a longer match if this one is already this long), `nice_length` (stop searching when a match this long is found) and `max_chain` (the chain limit). Level 1 is {4, 4, 8, 4} with a fast greedy loop that also skips inserting long matches; level 6 is {8, 16, 128, 128} with lazy matching; level 9 is {32, 258, 258, 4096}. Today's "chain 4 greedy", "chain 128 lazy" and "chain 4096 lazy" columns are rough analogues of levels 1, 6 and 9, without those shortcuts.

**Why decompression is fast:** the decoder does no searching at all; each token is one flag test and either a byte copy or a short loop. Here it ran at 332.2–379.4 MB/s against 4.7–4.9 MB/s for the chain-128 lazy compressor.

---

## 9. Dry run: `abcxxbcdefghyyabcdefgh`

**One-line summary:** greedy grabs the first match it sees; lazy waits one byte and wins 8 bits.

Positions: `a0 b1 c2 x3 x4 b5 c6 d7 e8 f9 g10 h11 y12 y13 a14 b15 c16 d17 e18 f19 g20 h21`, n = 22.

**Greedy:**
| i | Best match found | Token | Notes |
|---|---|---|---|
| 0–13 | none of length ≥ 3 (`bc` at 5 matches only 2 bytes of `bcx` at 1) | 14 literals | every position is inserted into the chains |
| 14 | `abc` at 0: distance 14, length 3 (`x` at 3 ≠ `d` at 17) | `<14,3>` | insert 15 and 16 too |
| 17 | `defgh` at 7: distance 10, length 5 (input ends) | `<10,5>` | the length is clipped at the end |

16 tokens = 14 × 9 + 2 × 17 = **160 bits**; bytes: 4 (length) + 2 flag bytes + 14 literals + 2 × 2 = **24 bytes**, more than the 22-byte input.

**Lazy:**
| i | Match here | Match at i + 1 | Decision |
|---|---|---|---|
| 14 | `<14,3>` | `bcdefgh` at 5: length 7 | 7 > 3: emit literal `a`, move to 15 |
| 15 | `<10,7>` | `cdefgh` at 6: length 6 | 6 is not > 7: emit `<10,7>` |

16 tokens = 15 × 9 + 17 = **152 bits**, 23 bytes, and the dynamic-programming optimum is also 152. Lazy isn't always optimal (it looks only one byte ahead), but here it is.

**The bytes (from section 7's output):** greedy `00 00 00 16 | 00 | 61 62 63 78 78 62 63 64 | c0 | 65 66 67 68 79 79 00 d0 00 92`.
- `00 00 00 16`: length 22. First flag `00`: tokens 0–7 are literals.
- Second flag `c0` = bits 6 and 7: tokens 14 and 15 of the stream (positions 6 and 7 in this group) are matches.
- `<14,3>` → d − 1 = 13 = `0x00D`, l − 3 = 0: bytes `00`, `D0`. `<10,5>` → 9 = `0x009`, 2: bytes `00`, `92`.

**An overlapping match:** `aaaaaaaaaaaaaaaaaaaa` (20 bytes) is `a<1,18>a`: at position 1 the best match starts at 0, one byte back, and runs as far as the length cap. The decoder copies `out[1] = out[0]`, `out[2] = out[1]`, …, each byte just written. Bytes: `00 00 00 14 | 02 | 61 | 00 0f | 61`: flag `02` marks token 1 as the match; `00 0f` is d − 1 = 0 and l − 3 = 15.

**The classic:** `abracadabra abracadabra` is `abracad<7,4> <12,11>`: `abra` from 7 back, a space, then the whole first word plus the space from 12 back, 18 bytes from 23.

---

## 10. Sizes and speed, measured

`LzTimed.java`: four 1 MiB corpora (English-like words, web-server log lines, DNA-like letters with A ½, C ¼, G and T ⅛, and random bytes), our compressor at four settings, and zlib at levels 1, 6 and 9.

```java
import java.util.*;
import java.util.zip.*;

public class LzTimed {                                                          // LLD Day 97: sizes against zlib, and how the chain limit trades speed for size
    static byte[] corpus(String kind, int n) {
        Random r = new Random(97L * 0x9E3779B97F4A7C15L); byte[] x = new byte[n]; int p = 0;
        switch (kind) {
            case "text" -> { String[] words = ("the of and to a in is it you that he was for on are with as I his they be at one have this from or had by hot word but what some we can out other were all there when up use your how said an each she which do their time if will way about many then them write would like so these her long make thing see him two has look more day could go come did number sound no most people my over know water than call first who may down side been now find").split(" ");
                double[] cum = new double[words.length]; double t = 0; for (int i = 0; i < words.length; i++) { t += 1.0 / (i + 1); cum[i] = t; }
                while (p < n) { double u = r.nextDouble() * t; int i = 0; while (cum[i] < u) i++; String w = (r.nextInt(12) == 0 ? ". " : " ") + words[i]; for (char c : w.toCharArray()) if (p < n) x[p++] = (byte) c; } }
            case "logs" -> { String[] lvl = {"INFO", "INFO", "INFO", "WARN", "ERROR"}, path = {"/api/orders", "/api/users", "/health", "/api/cart"};
                long ts = 1_765_000_000_000L;
                while (p < n) { ts += r.nextInt(50); String l = ts + " " + lvl[r.nextInt(5)] + " GET " + path[r.nextInt(4)] + "/" + r.nextInt(10_000) + " status=" + (r.nextInt(20) == 0 ? 500 : 200) + " took=" + r.nextInt(300) + "ms\n";
                    for (char c : l.toCharArray()) if (p < n) x[p++] = (byte) c; } }
            case "dna" -> { for (int i = 0; i < n; i++) x[i] = (byte) "AAAACCGT".charAt(r.nextInt(8)); }
            default -> r.nextBytes(x);
        }
        return x;
    }
    static int zlib(byte[] x, int level) { Deflater d = new Deflater(level, true); d.setInput(x); d.finish(); byte[] buf = new byte[x.length * 2 + 1024]; int n = 0; while (!d.finished()) n += d.deflate(buf, n, buf.length - n); d.end(); return n; }
    static byte[] zlibBytes(byte[] x) { Deflater d = new Deflater(6, true); d.setInput(x); d.finish(); byte[] buf = new byte[x.length * 2 + 1024]; int n = 0; while (!d.finished()) n += d.deflate(buf, n, buf.length - n); d.end(); return Arrays.copyOf(buf, n); }
    static byte[] inflate(byte[] z, int n) throws Exception { Inflater f = new Inflater(true); f.setInput(z); byte[] out = new byte[n]; int k = 0; while (k < n) k += f.inflate(out, k, n - k); f.end(); return out; }

    public static void main(String[] a) throws Exception {
        int[][] cfg = {{4, 0}, {32, 0}, {128, 1}, {4096, 1}};                      // {max chain, lazy}
        System.out.println("== 1. Sizes of 1 MiB inputs (deterministic), bytes ==");
        System.out.println("  corpus    chain 4 greedy  chain 32 greedy  chain 128 lazy  chain 4096 lazy   zlib level 1   zlib level 6   zlib level 9");
        for (String k : new String[]{"text", "logs", "dna", "random"}) {
            byte[] x = corpus(k, 1 << 20); StringBuilder s = new StringBuilder(String.format("  %-8s", k));
            for (int[] c : cfg) { byte[] z = LzLab.compress(x, c[0], c[1] == 1); if (!Arrays.equals(LzLab.decompress(z), x)) throw new AssertionError(k); s.append(String.format(" %,15d", z.length)); }
            for (int lv : new int[]{1, 6, 9}) s.append(String.format(" %,14d", zlib(x, lv)));
            System.out.println(s);
        }
        byte[] text = corpus("text", 1 << 20);
        List<int[]> t = LzLab.parse(text, new LzLab.HashChains(text, 128), true); long m = 0, ml = 0; for (int[] k : t) if (k[1] > 0) { m++; ml += k[1]; }
        System.out.printf("  text, chain 128 lazy: %,d tokens, %.1f%% matches, average match %.2f bytes, %.1f%% of bytes covered by matches%n", t.size(), 100.0 * m / t.size(), (double) ml / m, 100.0 * ml / text.length);
        System.out.println("\n== 2. Speed on the 1 MiB text (best of 5 rounds after 3 warm-up), MB/s of original bytes ==");
        double[] c = new double[cfg.length]; double dec = 0, zc = 0, zd = 0; long sink = 0; byte[] zz = LzLab.compress(text); byte[] zl = zlibBytes(text);
        for (int round = 0; round < 8; round++) {
            double mb = text.length / 1e6;
            for (int i = 0; i < cfg.length; i++) { long t0 = System.nanoTime(); byte[] z = LzLab.compress(text, cfg[i][0], cfg[i][1] == 1); long t1 = System.nanoTime(); sink += z.length; if (round >= 3) c[i] = Math.max(c[i], mb / ((t1 - t0) / 1e9)); }
            long t0 = System.nanoTime(); byte[] b = LzLab.decompress(zz); long t1 = System.nanoTime(); sink += b[11];
            byte[] z6 = zlibBytes(text); long t2 = System.nanoTime(); byte[] b6 = inflate(zl, text.length); long t3 = System.nanoTime(); sink += z6.length + b6[5];
            if (round >= 3) { dec = Math.max(dec, mb / ((t1 - t0) / 1e9)); zc = Math.max(zc, mb / ((t2 - t1) / 1e9)); zd = Math.max(zd, mb / ((t3 - t2) / 1e9)); }
        }
        for (int i = 0; i < cfg.length; i++) System.out.printf("  compress, chain %-4d %-6s     %7.1f MB/s%n", cfg[i][0], cfg[i][1] == 1 ? "lazy" : "greedy", c[i]);
        System.out.printf("  decompress (ours)               %7.1f MB/s%n", dec);
        System.out.printf("  zlib level 6 compress           %7.1f MB/s%n", zc);
        System.out.printf("  zlib inflate                    %7.1f MB/s%n", zd);
        System.out.println("  (sink " + (sink % 7) + ")");
    }
}
```

Real output (JDK 21):

```text
== 1. Sizes of 1 MiB inputs (deterministic), bytes ==
  corpus    chain 4 greedy  chain 32 greedy  chain 128 lazy  chain 4096 lazy   zlib level 1   zlib level 6   zlib level 9
  text             501,987         404,590         370,910         366,606        384,137        310,634        298,977
  logs             253,343         236,128         235,692         235,691        224,574        169,464        160,951
  dna              544,307         396,330         359,482         349,010        339,527        292,709        275,990
  random         1,179,338       1,179,338       1,179,338       1,179,338      1,048,896      1,048,896      1,048,896
  text, chain 128 lazy: 197,354 tokens, 75.4% matches, average match 6.72 bytes, 95.4% of bytes covered by matches

== 2. Speed on the 1 MiB text (best of 5 rounds after 3 warm-up), MB/s of original bytes ==
  compress, chain 4    greedy        41.2 MB/s
  compress, chain 32   greedy        17.6 MB/s
  compress, chain 128  lazy           4.8 MB/s
  compress, chain 4096 lazy           3.8 MB/s
  decompress (ours)                 346.2 MB/s
  zlib level 6 compress              15.7 MB/s
  zlib inflate                      372.2 MB/s
  (sink 1)
```

- **The chain limit has diminishing returns:** on the text, chain 4 greedy gave 501,987 bytes, chain 32 greedy 404,590, chain 128 lazy 370,910 and chain 4096 lazy 366,606, while speed fell from 41.2–45.9 to 17.1–18.2, 4.7–4.9 and 3.7–4.0 MB/s. The last 1.2% cost most of the time. That is why zlib's default is level 6 and why its `nice_length` and `good_length` shortcuts exist.
- **LZ77 beats Huffman on text, loses on DNA:** on the same text, Day 96's Huffman-only compressor gave 492,564 bytes; LZSS with chain 128 gives 370,910 (35.4%) because 95.4% of the bytes are covered by matches (average 6.72 bytes, the length of a word plus a space). On the DNA-like data, whose letters are independent, Huffman gave 229,448 bytes and LZSS 349,010: matches there are short accidents, and every byte still costs a whole literal.
- **Together they win:** zlib (LZ77 with a 32 KiB window, then Huffman) gave 310,634 bytes at level 6 and 298,977 at level 9 on the text. DEFLATE codes literals, lengths and distances with Huffman codes, so a common literal costs about 4 bits instead of 9.
- **The window matters for logs:** chain 128 and chain 4096 give the same size (235,692 vs 235,691) on logs, because the 4 KiB window, not the search, is the limit; zlib's 32 KiB window and Huffman stage give 169,464.
- **Random data grows:** every literal carries a flag bit, so 1,048,576 random bytes become 1,179,338 (+12.5%: 9 bits per byte). zlib stores incompressible blocks raw and grows by only 320 bytes. A real format needs a stored mode (section 11).
- **Speed:** compress 41.2–45.9 MB/s (chain 4 greedy) down to 3.7–4.0 MB/s (chain 4096 lazy); decompress 332.2–379.4 MB/s; zlib level 6 compress 15.2–16.1 MB/s and inflate 356.8–388.5 MB/s (native code). Lazy matching at chain 128 is slow here because it runs a second full search at almost every position; zlib skips the second search when the first match is already `max_lazy` long and shortens the chain when it's `good_length` long.

---

## 11. Extensibility: likely follow-ups

**One-line summary:** each follow-up maps to one component.

1. **Add an entropy stage (DEFLATE):** code literals and lengths in one Huffman alphabet (0–255 literals, 256 end-of-block, 257–285 lengths with extra bits) and distances in another (30 codes with extra bits). The parser doesn't change.
2. **A bigger window:** 32 KiB (DEFLATE), 8 MB and more (zstd, LZMA). Needs wider distance fields and a `prev` array indexed by `position & (window − 1)`.
3. **Streaming:** keep a buffer of 2 × window; when the write position reaches the end, slide the second half down and subtract the window size from every `head` and `prev` entry (zlib's `fill_window` does this, as I know it).
4. **Stored blocks:** if a block's compressed size exceeds its raw size, write it raw with a header; random data then grows by a few bytes per block.
5. **Faster matching:** LZ4 and Snappy keep a single candidate per hash (a chain limit of 1, no chains at all) and are much faster at a worse ratio; zstd uses binary trees or hash chains depending on the level.
6. **Better parsing:** optimal parsing with real costs (zstd's high levels, LZMA): dynamic programming over positions with prices from the entropy coder. `optimalBits` here is the simple version.
7. **A preset dictionary:** start with a dictionary in the window (`Deflater.setDictionary`), so small messages with common phrases compress well; this is how zstd dictionaries help small JSON payloads.

---

## 12. Common mistakes

**One-line summary:** most bugs are at the edges of the fields or the window.

1. **`System.arraycopy` for matches** (`NOOVERLAP`): wrong whenever `d < l`.
2. **Not clipping the match at the end of the input** (`ENDCLIP`): reads past the array.
3. **Lengths or distances that don't fit their fields** (`LEN19`, `DIST4097`): length 19 needs 5 bits; distance 4,097 makes `d − 1` = 4,096, 13 bits. Silent corruption, not an exception.
4. **Storing `d` instead of `d − 1`** (`DISTNOMINUS1`): wastes the value 0 and breaks distance 4,096.
5. **Flag bit order differs between encoder and decoder** (`FLAGORDER`): pick LSB-first or MSB-first and write it in the format.
6. **Forgetting the last, partial flag byte** (`PARTIALFLAG`): matches in the last group decode as literals.
7. **Signed bytes in the decoder** (`SIGNEDBYTE`): `z[p]` without `& 0xFF` gives negative distances for second bytes ≥ 0x80.
8. **Not inserting positions inside matches** (`NOINSERTINMATCH`): later repeats of those strings are missed.
9. **Stopping at the first candidate that matches 3 bytes** (`MATCHFIRST`) or preferring farther candidates on ties (`FARTHEST`): still decodes, but compresses worse and differs from the reference.
10. **Matches shorter than the minimum** (`MIN2`): the length field can't represent them.
11. **Trusting the input in the decoder:** a corrupt distance larger than the bytes produced so far must be rejected, not used.

---

## 13. Every-corner checklist

**One-line summary:** say these out loud before you call the design done.

- [ ] Empty input → 4-byte header only.
- [ ] Inputs of 1 or 2 bytes → no 3-byte hash possible; all literals.
- [ ] A run of one byte → one overlapping match per 18 bytes.
- [ ] Distance exactly 4,096 allowed; 4,097 never.
- [ ] Length exactly 18 allowed; matches clipped at the input's end.
- [ ] A multiple of 8 tokens → no extra flag byte; otherwise one partial group.
- [ ] Bytes 128–255 → `& 0xFF` in the hash and the decoder.
- [ ] Ties → nearest candidate, so output is reproducible.
- [ ] Corrupt input → the decoder checks `d <= produced` and `o + l <= n`.
- [ ] Incompressible input → grows by an eighth here; a stored mode fixes it.

---

## 14. Interview questions with answers

**One-line summary:** short answers you can say in 30 seconds each.

1. **What does LZ77 do?** It replaces a string that appeared recently with a (distance, length) pair pointing at the earlier copy. Repeats anywhere in the window shrink to a couple of bytes.
2. **How do you find matches fast?** Hash the next 3 bytes; chains of earlier positions with the same hash, nearest first; compare bytes for the true length; stop after `maxChain` candidates or at the window edge.
3. **What's the complexity?** Brute force is O(n × W × L). Hash chains are O(n × chain × L) in the worst case and close to O(n) on most data with a small chain limit. Decoding is O(n).
4. **Why is decompression faster than compression?** The decoder only follows instructions; the encoder searches. Measured 332.2–379.4 vs 4.7–4.9 MB/s.
5. **Greedy vs lazy vs optimal?** Greedy takes the longest match now; lazy checks one byte ahead and can turn a short match into a literal plus a long match (152 vs 160 bits in section 9); optimal uses dynamic programming over all parses and the real token costs.
6. **How can a match be longer than its distance?** The decoder copies byte by byte, so it copies bytes it has just written: `<1, 18>` repeats one byte 18 times. That's how LZ77 does run-length encoding for free.
7. **What do zlib levels change?** The chain limit, the lazy threshold and the "good enough" lengths; level 1 is greedy with a chain of 4, level 9 searches 4,096 candidates.
8. **Why does DEFLATE add Huffman?** LZ77 removes repeats; Huffman removes the skew in what's left (common letters, common lengths). Measured: LZSS 370,910, Huffman 492,564, both (zlib level 6) 310,634 bytes.
9. **Why 3 bytes for the hash?** It's the minimum match length; a longer hash key would miss length-3 matches, a shorter one would make chains much longer.
10. **Why can't random data compress?** There are fewer short outputs than inputs; here every literal also carries a flag bit, so random data grows by 12.5%.

---

## 15. Scenario-based questions

**One-line summary:** apply the trade-offs to a product decision.

1. **"Compress API responses on the fly at 10 Gbps."** Use a fast LZ (LZ4, zstd level 1, or gzip level 1): short chains or a single candidate per hash. Measured: chain 4 ran 41.2–45.9 MB/s vs 3.7–4.0 for chain 4096, for 37% more output.
2. **"Compress log archives once, read rarely."** Spend CPU: large window (zstd with a long window, xz), lazy or optimal parsing. The logs corpus here was window-limited, not search-limited.
3. **"Millions of 300-byte JSON messages compress badly."** Each message is too short to contain its own repeats; use a preset dictionary trained on samples (zstd `--train`, `Deflater.setDictionary`).
4. **"A customer's 'compressed' upload is bigger than the original."** The data was already compressed or encrypted; detect it (try a block, compare sizes) and store raw.
5. **"A decompression bug causes crashes on crafted files."** The decoder trusted distances and lengths; validate `d <= produced` and output bounds, cap the declared output size, and fuzz it.

---

## 16. Quick revision

**One-line summary:** the ten lines to read the night before.

- Tokens: literal or `<d, l>`; here d 1–4,096 (12 bits as d − 1), l 3–18 (4 bits as l − 3), a flag byte per 8 tokens.
- Hash chains: `head[hash3]` → nearest position, `prev[p]` → the one before; walk nearest first, keep the longest, nearest on ties.
- Insert every position, including inside matches; search before inserting the current position.
- Clip the length at the input end; stop the chain at the window edge or the limit.
- Lazy: if a longer match starts at i + 1, emit a literal first. 152 vs 160 bits on `abcxxbcdefghyyabcdefgh`.
- Decode byte by byte: overlapping matches (`d < l`) are runs. Never `System.arraycopy` there.
- Validate distances and lengths in the decoder.
- Chain limit: 4 → 32 → 128 → 4,096 gave 501,987 → 404,590 → 370,910 → 366,606 bytes at 41.2–45.9 → 3.7–4.0 MB/s.
- LZ77 + Huffman = DEFLATE: 310,634 bytes vs 370,910 (LZSS) and 492,564 (Huffman) on the text.
- Random data grows by 12.5% here; real formats have stored blocks.
