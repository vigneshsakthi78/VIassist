# Day 96: Design a Huffman Compressor with Canonical Codes (count how often each byte appears, give frequent bytes short bit codes and rare bytes long ones, store only the code lengths in a small header, and decode the bits back exactly; the same idea as the Huffman stage inside DEFLATE, gzip, PNG and JPEG)

**Goal:**
- Design `compress(byte[]) → byte[]` and `decompress(byte[]) → byte[]` with **Huffman codes**:
  - **Count** how often each of the 256 byte values appears.
  - **Code lengths:** repeatedly merge the two lightest trees in a priority queue; a byte's code length is its depth in the final tree. This gives the shortest possible total length for any code that gives one fixed bit string to each byte.
  - **Canonical codes:** throw the tree away and keep only the lengths. Sort the bytes by (length, value) and count upwards: the first code is all zeros, each next code is the previous plus 1, shifted left when the length grows. The decoder can rebuild the exact same codes from the lengths alone.
  - **The file format:** original length (4 bytes), the number of byte values used (2 bytes, because it can be 256), one (value, length) pair per used byte, then the payload, written **most significant bit first** and padded with zeros to a whole byte.
  - **Decoding:** read one bit at a time and ask, for each length, "is the code so far one of the codes of this length?" using only a count per length. Stop after the original length, so the padding bits are never decoded.
- Get the edge cases right: an empty input, an input with one distinct byte (it still needs a 1-bit code), all 256 byte values, bytes above 127 (Java's `byte` is signed), and very long codes (Fibonacci-like counts give codes longer than 32 bits).
- Know what interviewers probe: why Huffman is optimal and where it isn't (it can't go below 1 bit per symbol, and it ignores repeats such as "the the the", which LZ77 handles); why canonical codes; table-driven decoding; length-limited codes (DEFLATE caps them at 15 bits); and when compression isn't worth it.
- Ready for: "Implement Huffman coding", "Design a file compressor", "How does gzip work?", "Why can't you compress random data?", "Make the decoder faster".

**Run:** `javac HuffLab.java && java HuffLab` on JDK 21 (about 2 s: a worked example, 12 tests, 2,000 random inputs and 12 planted bugs). The timed part uses the lab's methods: `javac HuffLab.java HuffTimed.java && java HuffTimed` (about 2 s; times change on every run, sizes don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about zlib, gzip, zstd, Brotli, JPEG and PNG is as I know it, except for the zlib sizes and speeds measured here through `java.util.zip.Deflater`.
- `HuffLab` printed the same output on 6 runs (md5 `b4ee782d`), and the pasted output is a 7th. All 12 tests passed, all 12 planted bugs failed at least one check, and the real design passed all 2,000 random inputs.
- **The checks on every input:**
  - **Round trip:** `decompress(compress(x))` must equal `x` byte for byte.
  - **Optimal size:** the payload's bit count must equal the optimum computed a second, independent way: the **two-queue method** (sort the counts once; keep merged trees in a second queue, which stays sorted by itself; the total cost is the sum of every merged weight).
  - **The code rules:** the Kraft sum Σ 2^(−length) must be exactly 1 (no wasted code space; computed with `BigInteger`, so no rounding), no code may be the start of another (prefix-free), and every code must fit in its length.
  - **Random inputs:** each seed (96,000 to 97,999, spread by multiplying by a large odd constant) makes 0–399 bytes from one of four shapes: uniform over 1–256 values, a skewed (exponential) shape, lowercase letters, or bytes 128–255 only.
- **A second, independent implementation:** a Python version of the same format (`heapq` with the same tie rule, canonical codes, MSB-first bits) produced exactly the same compressed bytes as the Java on 500 random inputs (0 of 500 differ; the Java prints them with `java HuffLab dump`).
- `HuffTimed` checks that both decoders give the 1 MiB text back exactly. Sizes are the same on every run; speeds are ranges over 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - The first version of `canonical()` had a leftover line that shifted the very first code by its length. It was a no-op (0 shifted is still 0), but it made the method confusing, so I removed it and simplified the loop. The output and md5 were the same before and after.
  - I added the `dump` mode and the Python cross-check after the first full run had passed, as an extra check; it found no differences.
  - Two planted bugs are caught only by the hand-written tests, not by any random input: `LONGCODEINT` (codes over 31 bits need about 3.5 million bytes with Fibonacci-like counts, far bigger than a random input) and `HEADERLEN255` (all 256 byte values rarely appear in under 400 random bytes). I kept them because tests 9, 4 and 12 exist exactly for these corners.

**What you'll be able to do after this:**
- Build a Huffman tree by hand for any small input and give each byte its code.
- Turn code lengths into canonical codes and decode a bit string with only a count per length.
- Explain entropy, Kraft's inequality and why random data doesn't compress.
- Explain where Huffman sits inside gzip, and why zlib was smaller than this compressor on 100 bytes but larger on the DNA-like data.

---

## 1. Words you need today

**One-line summary:** a code gives each byte a bit string; a good code gives short strings to common bytes, and no string may be the start of another.

| Word | Meaning | Example from today |
|---|---|---|
| **Symbol** | One thing to encode; here, one byte value (0–255) | `'a'` = 97 |
| **Frequency (count, weight)** | How many times a symbol appears in the input | `abracadabra`: a 5, b 2, r 2, c 1, d 1 |
| **Code** | The bit string given to a symbol | `a` → `0`, `b` → `100` |
| **Prefix-free code** | No code is the beginning of another code, so the decoder always knows where one code ends without a separator | `0`, `100`, `101`, `110`, `111` |
| **Huffman tree** | A binary tree whose leaves are symbols; left edge = 0, right edge = 1; a code is the path from the root | `a` sits right under the root: depth 1 |
| **Code length** | The number of bits in a symbol's code = the leaf's depth | `a` 1, the others 3 |
| **Canonical code** | Codes rebuilt from lengths alone by a fixed rule: sort by (length, symbol), count upwards | the header stores only lengths |
| **Payload** | The encoded symbols, after the header | 23 bits for `abracadabra` |
| **Header** | What the decoder needs before the payload: original length and the code lengths | 16 bytes for `abracadabra` |
| **Padding** | Zero bits added to finish the last byte | 1 bit after 23 payload bits |
| **Entropy** | The lower bound on average bits per symbol for any code that looks at symbols one at a time: H = −Σ p·log₂ p | 3.726 bits per byte on today's text |
| **Kraft inequality** | A prefix-free code with lengths lᵢ exists exactly when Σ 2^(−lᵢ) ≤ 1; a Huffman code makes it exactly 1 | 2^−1 + 4·2^−3 = 1 |
| **MSB-first** | Write the most significant bit of each code first, filling each byte from its high bit | `0100 1110` = 0x4e |
| **DEFLATE** | The format inside zip, gzip and PNG: LZ77 (replace repeats with back-references) followed by Huffman codes | `Deflater` in `java.util.zip` |
| **LZ77** | Replace a repeated string with "go back d bytes, copy l bytes" | catches "the the the"; Huffman alone can't |

---

## 2. Requirements

**One-line summary:** lossless, compact, self-describing, and correct on every possible byte array.

**Functional:**
1. `compress(byte[])` returns bytes that contain everything needed to decompress; no shared dictionary.
2. `decompress(compress(x))` equals `x` for every `x`, including empty arrays, one repeated byte, and all 256 values.
3. The payload must be as short as any per-byte prefix code can make it (Huffman-optimal).
4. Works for any byte value, including negative Java bytes (128–255).

**Non-functional:**
- **Fast:** linear time in the input; the decoder should not walk a tree pointer by pointer for each bit if speed matters (section 10 measures a table decoder).
- **Small header:** for tiny inputs the header can be bigger than the savings, so the format should say how big it is (ours: 6 + 2 × used bytes).
- **Deterministic:** the same input gives the same output, so tests and caches work; that needs a fixed tie rule in the priority queue.

**Out of scope (say so in the interview):** LZ77 matching, streaming with blocks, checksums (gzip adds CRC-32), length-limited codes, adaptive (changing) codes.

---

## 3. Entities and responsibilities

**One-line summary:** five small pieces, each testable alone.

| Piece | Responsibility | Today |
|---|---|---|
| `FrequencyCounter` | Count each byte value, using `b & 0xFF` | the loop at the top of `compress` |
| `CodeLengthBuilder` | Heap merges → depth of each leaf | `codeLengths(long[])` |
| `CanonicalCoder` | Lengths → codes by the (length, symbol) rule | `canonical(int[])` |
| `BitWriter` / `BitReader` | Pack bits MSB-first into bytes; pad the last byte; read bits back | the two nested classes |
| `HuffmanCodec` | Write the header and payload; read the header, rebuild the codes, decode exactly `n` symbols | `compress`, `decompress` |

**Relationships:** the codec uses the other four; the decoder never needs the tree, only `int[256]` lengths, which is the whole point of canonical codes.

---

## 4. The flow

**One-line summary:** two passes over the input to compress (count, then encode); one pass over the bits to decompress.

```text
compress(x)                                   decompress(z)
  count[256] ← one pass over x                  n ← 4 bytes, used ← 2 bytes
  lengths    ← heap merges of the counts        lengths ← `used` (symbol, length) pairs
  codes      ← canonical(lengths)               count per length, symbols sorted by (length, symbol)
  write n, used, (symbol, length) pairs         repeat n times:
  for each byte: write codes[b] (len bits)         read bits until the code so far is a code of this length
  pad last byte with zeros                         output that symbol
```

The original length `n` is what stops the decoder; without it the zero padding could be read as extra symbols (the planted bug `PADDECODE` and test 11).

---

## 5. APIs

**One-line summary:** two public methods; the rest are package-private for tests.

```java
static byte[] compress(byte[] in);              // header + payload
static byte[] decompress(byte[] z);             // throws IllegalStateException("truncated" / "bad code") on bad input
static int[]  codeLengths(long[] freq);         // 0 = symbol not used
static long[] canonical(int[] len);             // code values; code[s] has len[s] bits
static long   payloadBits(byte[] in);           // for the optimal-size check
```

`long[]` for counts and codes: counts of a huge file overflow `int` past 2³¹ bytes, and codes can be longer than 32 bits (test 9 builds a 39-bit code).

---

## 6. The key design decisions

**One-line summary:** each decision here protects against a specific bug that the lab plants.

1. **Merge the two lightest trees, every time.** Merging the heaviest (`MERGEMAX`) still round-trips, but the payload is too long: 1,645 of 2,000 inputs miss the optimum. Only the size check catches it, which is why the optimum is computed independently.
2. **A single distinct symbol still gets 1 bit.** The tree is just one leaf at depth 0, and a 0-bit code can't be written or read (`SINGLE0`: 156 random inputs fail, the ones with one distinct byte).
3. **Canonical codes, not tree codes.** Sending the tree costs more and needs a tree format; sending lengths costs one byte per used symbol and the rule rebuilds identical codes on both sides. Sorting by symbol only (`CANONORDER`) or shifting by 1 instead of by the length difference (`CANONSHIFT`) breaks the prefix rule.
4. **Codes in `long`.** Code length is bounded by the number of symbols minus 1 and by how skewed the counts are; with Fibonacci counts a 40-symbol alphabet gives a 39-bit code. Truncating to `int` (`LONGCODEINT`) makes two codes collide. Real formats cap lengths instead (DEFLATE: 15 bits), see section 11.
5. **MSB-first on both sides.** Writer and reader must agree on bit order; mixing them (`BITORDER`) breaks 1,995 of 2,000 inputs. DEFLATE actually packs bits LSB-first but stores Huffman codes bit-reversed; either works if both sides agree.
6. **Store the original length and stop there.** It costs 4 bytes, and it means padding never decodes (`PADDECODE`) and the decoder can allocate the output array once.
7. **`used` in 2 bytes.** 256 doesn't fit in one byte; `HEADERLEN255` writes 0 and loses every symbol (tests 4 and 12).
8. **`b & 0xFF` everywhere.** Java bytes are −128..127; `freq[x]` with a negative `x` throws (`SIGNEDBYTE`).
9. **Deterministic ties.** The heap compares (weight, creation order). Different tie rules give different but equally optimal lengths; fixing the rule makes the output byte-for-byte reproducible, which let the Python version check every byte.

---

## 7. The full program

`HuffLab.java`: everything above, the independent two-queue optimum, the code-rule checks, 12 tests, 2,000 random inputs and 12 planted bugs.

```java
import java.io.*;
import java.util.*;

public class HuffLab {                                                          // LLD Day 96: a Huffman compressor with canonical codes, checked against an independent optimal cost
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- 1. code lengths from frequencies: repeatedly merge the two lightest trees ----------
    static int[] codeLengths(long[] freq) {
        record Node(long w, int order, int sym, Node l, Node r) {}
        PriorityQueue<Node> pq = new PriorityQueue<>(Comparator.comparingLong(Node::w).thenComparingInt(Node::order)); int order = 0;
        for (int s = 0; s < freq.length; s++) if (freq[s] > 0) pq.add(new Node(freq[s], order++, s, null, null));
        int[] len = new int[freq.length];
        if (pq.isEmpty()) return len;
        if (pq.size() == 1) { len[pq.peek().sym()] = bug("SINGLE0") ? 0 : 1; return len; }   // one symbol still needs a 1-bit code
        while (pq.size() > 1) {
            Node a, b;
            if (bug("MERGEMAX")) { List<Node> all = new ArrayList<>(pq); all.sort(Comparator.comparingLong(Node::w).reversed()); a = all.get(0); b = all.get(1); pq.remove(a); pq.remove(b); }
            else { a = pq.poll(); b = pq.poll(); }
            pq.add(new Node(a.w() + b.w(), order++, -1, a, b));
        }
        Deque<Object[]> st = new ArrayDeque<>(); st.push(new Object[]{pq.poll(), 0});
        while (!st.isEmpty()) {
            Object[] e = st.pop(); Node n = (Node) e[0]; int d = (int) e[1];
            if (n.sym() >= 0) len[n.sym()] = bug("DEPTHPLUS") ? d + 1 : d;
            else { st.push(new Object[]{n.l(), d + 1}); st.push(new Object[]{n.r(), d + 1}); }
        }
        return len;
    }

    // ---------- 2. canonical codes: sort by (length, symbol), count upwards, shift left when the length grows ----------
    static long[] canonical(int[] len) {
        Integer[] syms = new Integer[len.length]; for (int i = 0; i < len.length; i++) syms[i] = i;
        Arrays.sort(syms, bug("CANONORDER") ? Comparator.comparingInt(s -> s) : Comparator.<Integer>comparingInt(s -> len[s]).thenComparingInt(s -> s));
        long[] code = new long[len.length]; long next = 0; int prevLen = 0;
        for (int s : syms) {
            if (len[s] == 0) continue;
            if (prevLen > 0) next = bug("CANONSHIFT") ? (next + 1) << 1 : (next + 1) << (len[s] - prevLen);   // the first code is all zeros
            if (bug("LONGCODEINT")) next = (int) next;                               // a 39-bit code doesn't fit an int
            code[s] = next; prevLen = len[s];
        }
        return code;
    }

    // ---------- 3. bits, most significant first ----------
    static final class BitWriter {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(); int cur, n;
        void write(long code, int len) { for (int i = len - 1; i >= 0; i--) bit((int) (code >>> (bug("BITORDER") ? len - 1 - i : i)) & 1); }
        void bit(int b) { cur = (cur << 1) | b; if (++n == 8) { out.write(cur); cur = 0; n = 0; } }
        byte[] finish() { if (n > 0 && !bug("FLUSHLOST")) out.write(cur << (8 - n)); return out.toByteArray(); }   // pad the last byte with zeros
    }
    static final class BitReader {
        final byte[] b; int pos; BitReader(byte[] b, int pos) { this.b = b; this.pos = pos * 8; }
        int bit() { int i = pos >> 3; if (i >= b.length) return -1; int v = (b[i] >> (7 - (pos & 7))) & 1; pos++; return v; }
    }

    // ---------- 4. the format: [original length: 4 bytes][symbols used: 2 bytes][(symbol, length) pairs][payload] ----------
    static byte[] compress(byte[] in) {
        long[] freq = new long[256]; for (byte x : in) freq[bug("SIGNEDBYTE") ? x : x & 0xFF]++;
        int[] len = codeLengths(freq); long[] code = canonical(len);
        BitWriter w = new BitWriter(); int used = 0; for (int l : len) if (l > 0) used++;
        for (int i = 3; i >= 0; i--) w.write((in.length >>> (8 * i)) & 0xFF, 8);
        if (bug("HEADERLEN255")) w.write(used & 0xFF, 8); else w.write(used, 16);
        for (int s = 0; s < 256; s++) if (len[s] > 0) { w.write(s, 8); w.write(len[s], 8); }
        for (byte x : in) { int s = x & 0xFF; w.write(code[s], len[s]); }
        return w.finish();
    }
    static long payloadBits(byte[] in) { long[] f = new long[256]; for (byte x : in) f[x & 0xFF]++; int[] len = codeLengths(f); long bits = 0; for (int s = 0; s < 256; s++) bits += f[s] * len[s]; return bits; }

    static byte[] decompress(byte[] z) {
        BitReader r = new BitReader(z, 0); java.util.function.IntUnaryOperator read = k -> { int v = 0; for (int i = 0; i < k; i++) { int b = r.bit(); if (b < 0) throw new IllegalStateException("truncated"); v = (v << 1) | b; } return v; };
        int n = 0; for (int i = 0; i < 4; i++) n = (n << 8) | read.applyAsInt(8);
        int used = bug("HEADERLEN255") ? read.applyAsInt(8) : read.applyAsInt(16);
        int[] len = new int[256]; int max = 0; for (int i = 0; i < used; i++) { int s = read.applyAsInt(8); len[s] = read.applyAsInt(8); max = Math.max(max, len[s]); }
        int[] count = new int[max + 1]; for (int l : len) if (l > 0) count[l]++;
        List<Integer> sorted = new ArrayList<>(); for (int l = 1; l <= max; l++) for (int s = 0; s < 256; s++) if (len[s] == l) sorted.add(s);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (bug("PADDECODE") ? r.pos < z.length * 8 : out.size() < n) {
            long codeV = 0, firstV = 0; int index = 0; boolean done = false;
            for (int l = 1; l <= max; l++) {                                      // walk down the lengths: is the code so far one of the count[l] codes of length l?
                int b = r.bit(); if (b < 0) { if (bug("PADDECODE")) { done = true; break; } throw new IllegalStateException("truncated"); }
                codeV = codeV | b;
                if (codeV - firstV < count[l]) { out.write(sorted.get(index + (int) (codeV - firstV))); done = true; break; }
                index += count[l]; firstV += count[l]; if (!bug("DECODEFIRST")) firstV <<= 1; codeV <<= 1;
            }
            if (!done) throw new IllegalStateException("bad code");
            if (bug("PADDECODE") && r.pos >= z.length * 8) break;
        }
        return out.toByteArray();
    }

    // ---------- the independent optimum: the two-queue method on sorted weights ----------
    static long optimalCost(long[] freq) {
        long[] w = Arrays.stream(freq).filter(x -> x > 0).sorted().toArray();
        if (w.length == 0) return 0; if (w.length == 1) return w[0];             // one symbol: 1 bit each
        ArrayDeque<Long> leaves = new ArrayDeque<>(), merged = new ArrayDeque<>(); for (long x : w) leaves.add(x); long cost = 0;
        while (leaves.size() + merged.size() > 1) {
            long a = take(leaves, merged), b = take(leaves, merged); cost += a + b; merged.add(a + b);   // every merge adds one bit to every symbol below it
        }
        return cost;
    }
    static long take(ArrayDeque<Long> x, ArrayDeque<Long> y) { if (y.isEmpty() || (!x.isEmpty() && x.peek() <= y.peek())) return x.poll(); return y.poll(); }

    static String checkCodes(int[] len, long[] code) {                            // Kraft sum, prefix-free, canonical order
        List<Integer> used = new ArrayList<>(); for (int s = 0; s < len.length; s++) if (len[s] > 0) used.add(s);
        if (used.size() >= 2) { java.math.BigInteger k = java.math.BigInteger.ZERO, one = java.math.BigInteger.ONE; int max = 0; for (int s : used) max = Math.max(max, len[s]);
            for (int s : used) k = k.add(one.shiftLeft(max - len[s])); if (!k.equals(one.shiftLeft(max))) return "Kraft sum isn't 1"; }
        for (int a : used) for (int b : used) if (a != b && len[a] <= len[b] && (code[b] >>> (len[b] - len[a])) == code[a]) return "code of " + a + " is a prefix of " + b;
        for (int a : used) if (len[a] < 64 && code[a] >>> len[a] != 0) return "code longer than its length";
        return null;
    }
    static String roundTrip(byte[] in) {
        byte[] z = compress(in); byte[] back = decompress(z);
        if (!Arrays.equals(in, back)) return "round trip differs";
        long[] f = new long[256]; for (byte x : in) f[x & 0xFF]++; int[] len = codeLengths(f);
        if (payloadBits(in) != optimalCost(f)) return "payload " + payloadBits(in) + " bits, optimum " + optimalCost(f);
        return checkCodes(len, canonical(len));
    }

    // ---------- tests ----------
    interface T { String run(); }
    static byte[] b(String s) { return s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1); }
    static final T[] TESTS = {
        () -> roundTrip(new byte[0]),                                               // 1: empty input
        () -> roundTrip(b("aaaaaaa")),                                              // 2: one distinct symbol
        () -> roundTrip(b("abracadabra")),                                          // 3: the classic
        () -> { byte[] x = new byte[256]; for (int i = 0; i < 256; i++) x[i] = (byte) i; return roundTrip(x); },   // 4: every byte value once
        () -> roundTrip(new byte[]{(byte) 200, (byte) 200, (byte) 255, 0}),         // 5: bytes above 127
        () -> roundTrip(b("ab")),                                                   // 6: two symbols, 1 bit each, payload fits in one byte with padding
        () -> roundTrip(b("aaaaaaab")),                                             // 7: exactly 8 payload bits: no padding
        () -> { int[] len = codeLengths(new long[]{5, 9, 12, 13, 16, 45}); long[] c = canonical(len); return Arrays.toString(len).equals("[4, 4, 3, 3, 3, 1]") && c[5] == 0 && c[2] == 4 && c[0] == 14 ? checkCodes(len, c) : "lengths " + Arrays.toString(len) + " codes " + Arrays.toString(c); },   // 8: the textbook frequencies
        () -> { long[] f = new long[40]; f[0] = 1; f[1] = 1; for (int i = 2; i < 40; i++) f[i] = f[i - 1] + f[i - 2]; int[] len = codeLengths(f); return len[0] == 39 ? checkCodes(len, canonical(len)) : "max length " + len[0]; },   // 9: Fibonacci weights: a 39-bit code
        () -> { byte[] x = b("aab"); byte[] z = compress(x); return z.length == 4 + 2 + 4 + 1 ? null : "size " + z.length; },   // 10: header 4 + 2 + 2 pairs, payload 3 bits -> 1 byte
        () -> { byte[] x = b("aaab"); byte[] back = decompress(compress(x)); return new String(back).equals("aaab") ? null : "got " + new String(back); },   // 11: padding zeros must not decode as extra 'a's
        () -> { byte[] x = new byte[300]; for (int i = 0; i < 300; i++) x[i] = (byte) (i % 256); return roundTrip(x); },   // 12: 256 symbols, uneven counts
    };
    static int tests() { int f = 0; for (T t : TESTS) { String r; try { r = t.run(); } catch (Throwable e) { r = e.getClass().getSimpleName(); } if (r != null) f++; } return f; }

    static String randomRun(long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); int n = r.nextInt(400), kind = r.nextInt(4), alpha = 1 + r.nextInt(r.nextBoolean() ? 6 : 256);
        byte[] x = new byte[n];
        for (int i = 0; i < n; i++) x[i] = (byte) switch (kind) { case 0 -> r.nextInt(alpha); case 1 -> Math.min(alpha - 1, (int) (-Math.log(1 - r.nextDouble()) * 3)); case 2 -> 97 + r.nextInt(Math.min(alpha, 26)); default -> 128 + r.nextInt(Math.min(alpha, 128)); };
        return roundTrip(x);
    }
    static int randomFailures() { int f = 0; for (int s = 0; s < 2_000; s++) { String e; try { e = randomRun(96_000 + s); } catch (Throwable t) { e = t.getClass().getSimpleName(); } if (e != null) f++; } return f; }

    public static void main(String[] a) {
        if (a.length > 0) { for (int s = 0; s < 500; s++) { Random r = new Random(s * 0x9E3779B97F4A7C15L); byte[] x = new byte[r.nextInt(300)]; int alpha = 1 + r.nextInt(r.nextBoolean() ? 5 : 256); for (int i = 0; i < x.length; i++) x[i] = (byte) r.nextInt(alpha);
            System.out.println(HexFormat.of().formatHex(x) + " " + HexFormat.of().formatHex(compress(x))); } return; }   // "dump": 500 inputs and outputs for the Python check
        System.out.println("== 1. abracadabra, step by step ==");
        byte[] in = b("abracadabra"); long[] f = new long[256]; for (byte x : in) f[x & 0xFF]++;
        int[] len = codeLengths(f); long[] code = canonical(len);
        for (int s = 0; s < 256; s++) if (f[s] > 0) System.out.printf("  '%c': count %d, length %d, code %s%n", (char) s, f[s], len[s], String.format("%" + len[s] + "s", Long.toBinaryString(code[s])).replace(' ', '0'));
        byte[] z = compress(in); StringBuilder hex = new StringBuilder(); for (byte x : z) hex.append(String.format("%02x ", x));
        System.out.println("  payload " + payloadBits(in) + " bits (optimum by the two-queue method: " + optimalCost(f) + "); compressed " + z.length + " bytes: " + hex.toString().trim());
        System.out.println("  decompressed: " + new String(decompress(z)));
        System.out.println("\n== 2. Tests, random inputs and planted bugs ==");
        System.out.println("  " + (TESTS.length - tests()) + "/" + TESTS.length + " tests pass");
        System.out.println("  real design: " + randomFailures() + " of 2,000 random inputs fail (round trip, payload = optimum, Kraft sum, prefix-free)");
        String[] bugs = {"SINGLE0", "MERGEMAX", "DEPTHPLUS", "CANONSHIFT", "CANONORDER", "LONGCODEINT", "BITORDER", "FLUSHLOST", "PADDECODE", "HEADERLEN255", "SIGNEDBYTE", "DECODEFIRST"};
        int caught = 0;
        for (String bg : bugs) { BUGS.add(bg); int tf = tests(), rf = randomFailures(); BUGS.clear(); if (tf > 0 || rf > 0) caught++; System.out.printf("  planted bug %-13s %2d tests failed, %,5d of 2,000 inputs%n", bg, tf, rf); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. abracadabra, step by step ==
  'a': count 5, length 1, code 0
  'b': count 2, length 3, code 100
  'c': count 1, length 3, code 101
  'd': count 1, length 3, code 110
  'r': count 2, length 3, code 111
  payload 23 bits (optimum by the two-queue method: 23); compressed 19 bytes: 00 00 00 0b 00 05 61 01 62 03 63 03 64 03 72 03 4e ac 9c
  decompressed: abracadabra

== 2. Tests, random inputs and planted bugs ==
  12/12 tests pass
  real design: 0 of 2,000 random inputs fail (round trip, payload = optimum, Kraft sum, prefix-free)
  planted bug SINGLE0        1 tests failed,   156 of 2,000 inputs
  planted bug MERGEMAX       6 tests failed, 1,645 of 2,000 inputs
  planted bug DEPTHPLUS      8 tests failed, 1,839 of 2,000 inputs
  planted bug CANONSHIFT     9 tests failed, 1,839 of 2,000 inputs
  planted bug CANONORDER     3 tests failed, 1,392 of 2,000 inputs
  planted bug LONGCODEINT    1 tests failed,     0 of 2,000 inputs
  planted bug BITORDER       8 tests failed, 1,995 of 2,000 inputs
  planted bug FLUSHLOST      6 tests failed, 1,721 of 2,000 inputs
  planted bug PADDECODE      5 tests failed, 1,345 of 2,000 inputs
  planted bug HEADERLEN255   3 tests failed,     0 of 2,000 inputs
  planted bug SIGNEDBYTE     3 tests failed,   636 of 2,000 inputs
  planted bug DECODEFIRST    2 tests failed, 1,483 of 2,000 inputs
  12/12 planted bugs caught
```

## 8. How the built-in pieces work inside

**One-line summary:** a binary heap for the merges, a doubling byte array for output, and native zlib for the comparison.

| Built-in | What it does inside | Cost |
|---|---|---|
| `PriorityQueue<Node>` with `Comparator.comparingLong(w).thenComparingInt(order)` | A binary heap in an array; `add` sifts up, `poll` moves the last element to the root and sifts down | `add`/`poll` O(log k), k ≤ 256 symbols, so building the tree is O(k log k) and tiny next to the O(n) counting pass |
| `PriorityQueue.remove(Object)` | Linear search for the element, then a sift | O(k); used only by the planted `MERGEMAX` bug |
| `ByteArrayOutputStream.write(int)` | `synchronized`; `ensureCapacity` calls `ArraysSupport.newLength(old, needed − old, old)`, i.e. it grows to about double, then `Arrays.copyOf` (seen with `javap -c -p`) | amortized O(1) per byte; the lock is uncontended here, so cheap, but it's one reason a hand-written `byte[]` writer is faster |
| `Arrays.sort(Integer[], comparator)` | TimSort, stable | O(k log k) for 256 symbols |
| `BigInteger.shiftLeft` / `add` | Arbitrary precision, so Σ 2^(max−len) is exact even with 39-bit codes | fine for a check |
| `java.util.zip.Deflater` | A thin Java wrapper over the native zlib (`private native long deflateBytesBytes(...)`, `init`, `end` in `javap -p`); `setStrategy(HUFFMAN_ONLY)` turns off LZ77 matching; `new Deflater(level, true)` gives raw DEFLATE with no zlib header | native code; call `end()` to free native memory, or it waits for the cleaner |
| `HexFormat.of().formatHex(byte[])` | JDK 17+, two hex digits per byte | O(n) |

**Entropy, the lower bound:** for symbol probabilities pᵢ, no code that encodes symbols one at a time independently can average fewer than H = −Σ pᵢ log₂ pᵢ bits. Huffman's average L satisfies H ≤ L < H + 1. When every probability is a power of ½, L = H exactly; the "skewed" corpus in section 10 (A ½, C ¼, G ⅛, T ⅛) comes within 0.00001 bit of it.

**Why Huffman is optimal (the interview sketch):**
1. In some optimal code, the two least frequent symbols are siblings at the deepest level (swap them down; that can't make the cost larger).
2. Merge them into one symbol of weight w₁ + w₂. Every code for the merged problem gives a code for the original with cost exactly w₁ + w₂ more.
3. So an optimal code for the smaller problem gives an optimal code for the original; induction finishes it. The same argument shows the total cost equals the sum of all merged weights, which is what the two-queue check adds up.

---

## 9. Dry run: `abracadabra`

**One-line summary:** 11 bytes → 23 payload bits, matching the program's output above.

**Counts:** a 5, b 2, r 2, c 1, d 1. Creation order in the heap: a 0, b 1, c 2, d 3, r 4.

**Merges (the heap compares weight, then creation order):**

| Step | Pop | Pop | New tree | Heap after |
|---|---|---|---|---|
| 1 | c (1, #2) | d (1, #3) | cd (2, #5) | b 2, r 2, cd 2, a 5 |
| 2 | b (2, #1) | r (2, #4) | br (4, #6) | cd 2, br 4, a 5 |
| 3 | cd (2) | br (4) | (cd br) 6, #7 | a 5, 6 |
| 4 | a (5) | (cd br) (6) | root 11 | done |

**Depths:** a is a child of the root → 1; c, d, b, r are 3 levels down → 3. Kraft: 2^−1 + 4 × 2^−3 = ½ + ½ = 1.

**Canonical codes**, sorted by (length, symbol): a (1), b, c, d, r (3).

```text
a: first code             → 0                         (length 1)
b: (0 + 1) << (3 − 1) = 4 → 100                       (length 3)
c: 4 + 1 = 5              → 101
d: 6                      → 110
r: 7                      → 111
```

**The two-queue check:** sorted counts 1 1 2 2 5. Merge 1 + 1 = 2 (cost 2); the smallest two are now leaf 2 and leaf 2 (a tie goes to the leaf queue) → 4 (cost 6); then merged 2 and merged 4 → 6 (cost 12); then 5 and 6 → 11 (cost 23). Optimum 23 = 5 × 1 + 6 × 3.

**The bytes:**

```text
header:  00 00 00 0b          original length 11
         00 05                5 symbols used
         61 01 62 03 63 03 64 03 72 03     (a,1) (b,3) (c,3) (d,3) (r,3)
payload: a   b   r   a c   a d   a b   r   a
         0 100 111 0 101 0 110 0 100 111 0      = 23 bits
         0100 1110 | 1010 1100 | 1001 110 + 0 (padding)
         4e          ac          9c
```

**Decoding `100` with counts only:** count[1] = 1, count[2] = 0, count[3] = 4; symbols in canonical order [a, b, c, d, r].

| Length | Bit | code | first | code − first < count? | Then |
|---|---|---|---|---|---|
| 1 | 1 | 1 | 0 | 1 < 1? no | index 1, first (0 + 1) × 2 = 2, code 2 |
| 2 | 0 | 2 | 2 | 0 < 0? no | index 1, first (2 + 0) × 2 = 4, code 4 |
| 3 | 0 | 4 | 4 | 0 < 4? yes | symbol [1 + 0] = **b** |

"first" is the first code of the current length; codes of one length are consecutive, so one subtraction tells whether we have one.

**Edge cases in the tests:**
- Test 1 `""`: header only, 6 bytes; the decoder returns an empty array.
- Test 2 `"aaaaaaa"`: one symbol, length 1, code `0`; payload 7 bits.
- Test 6 `"ab"`: two 1-bit codes; payload 2 bits plus 6 padding bits.
- Test 7 `"aaaaaaab"`: payload exactly 8 bits, so no padding; catches a writer that always adds a byte.
- Test 10 `"aab"`: 4 + 2 + 2 × 2 = 10 header bytes, 3 payload bits → 1 byte: 11 bytes total.
- Test 11 `"aaab"`: payload `0 0 0 1` + `0000` padding; a decoder that reads to the end of the bytes would add four `a`s.

---

## 10. Sizes and speed, measured

**One-line summary:** Huffman reaches entropy within 1%, but zlib wins on real text because it also removes repeats; a lookup-table decoder is about 3× faster than reading bit by bit.

```java
import java.util.*;
import java.util.zip.*;

public class HuffTimed {                                                        // LLD Day 96: sizes against entropy and zlib, and speed of two decoders
    static byte[] corpus(String kind, int n) {
        Random r = new Random(96L * 0x9E3779B97F4A7C15L); byte[] x = new byte[n];
        switch (kind) {
            case "text" -> { String[] words = ("the of and to a in is it you that he was for on are with as I his they be at one have this from or had by hot word but what some we can out other were all there when up use your how said an each she which do their time if will way about many then them write would like so these her long make thing see him two has look more day could go come did number sound no most people my over know water than call first who may down side been now find").split(" ");
                double[] cum = new double[words.length]; double t = 0; for (int i = 0; i < words.length; i++) { t += 1.0 / (i + 1); cum[i] = t; }
                int p = 0; while (p < n) { double u = r.nextDouble() * t; int i = 0; while (cum[i] < u) i++; String w = (r.nextInt(12) == 0 ? ". " : " ") + words[i]; for (char c : w.toCharArray()) if (p < n) x[p++] = (byte) c; } }
            case "skewed" -> { for (int i = 0; i < n; i++) { int u = r.nextInt(8); x[i] = (byte) "AAAACCGT".charAt(u); } }   // A 1/2, C 1/4, G 1/8, T 1/8
            default -> r.nextBytes(x);
        }
        return x;
    }
    static double entropy(byte[] x) { long[] f = new long[256]; for (byte b : x) f[b & 0xFF]++; double h = 0; for (long c : f) if (c > 0) { double p = (double) c / x.length; h -= p * Math.log(p) / Math.log(2); } return h; }
    static int zlib(byte[] x, int level, int strategy) { Deflater d = new Deflater(level, true); d.setStrategy(strategy); d.setInput(x); d.finish(); byte[] buf = new byte[x.length * 2 + 1024]; int n = 0; while (!d.finished()) n += d.deflate(buf, n, buf.length - n); d.end(); return n; }

    // a lookup-table decoder: peek max bits, one table read gives (symbol, length)
    static byte[] tableDecode(byte[] z) {
        int pos = 0; int n = 0; for (int i = 0; i < 4; i++) n = (n << 8) | (z[pos++] & 0xFF);
        int used = ((z[pos++] & 0xFF) << 8) | (z[pos++] & 0xFF); int[] len = new int[256]; int max = 0;
        for (int i = 0; i < used; i++) { int s = z[pos++] & 0xFF; len[s] = z[pos++] & 0xFF; max = Math.max(max, len[s]); }
        long[] code = HuffLab.canonical(len);
        int[] table = new int[1 << max];                                           // entry = symbol << 8 | length
        for (int s = 0; s < 256; s++) if (len[s] > 0) { int lo = (int) (code[s] << (max - len[s])), hi = lo + (1 << (max - len[s])); for (int i = lo; i < hi; i++) table[i] = s << 8 | len[s]; }
        byte[] out = new byte[n]; long buf = 0; int have = 0;
        for (int o = 0; o < n; o++) {
            while (have < max) { buf = (buf << 8) | (pos < z.length ? z[pos] & 0xFF : 0); pos++; have += 8; }
            int e = table[(int) (buf >>> (have - max)) & ((1 << max) - 1)];
            out[o] = (byte) (e >>> 8); have -= e & 0xFF;
        }
        return out;
    }

    public static void main(String[] a) {
        System.out.println("== 1. Sizes (deterministic) ==");
        System.out.println("  corpus          bytes   entropy  Huffman   ours: bytes  ratio   zlib Huffman-only   zlib level 6");
        for (String k : new String[]{"text", "skewed", "random", "text-small"}) {
            byte[] x = k.equals("text-small") ? corpus("text", 100) : corpus(k, 1 << 20);
            double huffBits = (double) HuffLab.payloadBits(x) / x.length; int ours = HuffLab.compress(x).length;
            System.out.printf("  %-11s %,9d   %5.3f    %5.3f   %,11d  %5.3f   %,12d       %,10d%n", k, x.length, entropy(x), huffBits, ours, (double) ours / x.length, zlib(x, 6, Deflater.HUFFMAN_ONLY), zlib(x, 6, Deflater.DEFAULT_STRATEGY));
        }
        byte[] text = corpus("text", 1 << 20); byte[] z = HuffLab.compress(text);
        int max = 0; { long[] f = new long[256]; for (byte b : text) f[b & 0xFF]++; for (int l : HuffLab.codeLengths(f)) max = Math.max(max, l); }
        System.out.println("  text: longest code " + max + " bits, so the lookup table has 2^" + max + " = " + (1 << max) + " entries");
        System.out.println("  both decoders give the input back: " + (Arrays.equals(HuffLab.decompress(z), text) && Arrays.equals(tableDecode(z), text)));
        System.out.println("\n== 2. Speed on the 1 MiB text (best of 5 rounds after warm-up), MB/s of original bytes ==");
        double c = 0, d1 = 0, d2 = 0, zc = 0; long sink = 0;
        for (int round = 0; round < 8; round++) {
            long t0 = System.nanoTime(); byte[] zz = HuffLab.compress(text); long t1 = System.nanoTime(); byte[] b1 = HuffLab.decompress(zz); long t2 = System.nanoTime(); byte[] b2 = tableDecode(zz); long t3 = System.nanoTime(); int zl = zlib(text, 6, Deflater.HUFFMAN_ONLY); long t4 = System.nanoTime();
            sink += zz.length + b1[7] + b2[9] + zl;
            if (round >= 3) { double mb = text.length / 1e6; c = Math.max(c, mb / ((t1 - t0) / 1e9)); d1 = Math.max(d1, mb / ((t2 - t1) / 1e9)); d2 = Math.max(d2, mb / ((t3 - t2) / 1e9)); zc = Math.max(zc, mb / ((t4 - t3) / 1e9)); }
        }
        System.out.printf("  compress (ours)                 %6.1f MB/s%n", c);
        System.out.printf("  decompress, bit at a time       %6.1f MB/s%n", d1);
        System.out.printf("  decompress, lookup table        %6.1f MB/s%n", d2);
        System.out.printf("  zlib Huffman-only compress      %6.1f MB/s%n", zc);
        System.out.println("  (sink " + (sink % 7) + ")");
    }
}
```

Real output (JDK 21):

```text
== 1. Sizes (deterministic) ==
  corpus          bytes   entropy  Huffman   ours: bytes  ratio   zlib Huffman-only   zlib level 6
  text        1,048,576   3.726    3.758       492,564  0.470        494,587          310,041
  skewed      1,048,576   1.750    1.750       229,448  0.219        246,761          292,796
  random      1,048,576   8.000    8.000     1,049,094  1.000      1,048,901        1,048,896
  text-small        100   3.603    3.630            92  0.920             72               69
  text: longest code 9 bits, so the lookup table has 2^9 = 512 entries
  both decoders give the input back: true

== 2. Speed on the 1 MiB text (best of 5 rounds after warm-up), MB/s of original bytes ==
  compress (ours)                   73.6 MB/s
  decompress, bit at a time         53.4 MB/s
  decompress, lookup table         185.5 MB/s
  zlib Huffman-only compress       124.2 MB/s
  (sink 4)
```

**What the numbers say:**
- **Text (1 MiB of random words):** Huffman uses 3.758 bits per byte against an entropy of 3.726 (0.9% above), so ours is 47.0% of the original. zlib's Huffman-only mode is almost the same size (494,587 vs 492,564 bytes). zlib level 6 reaches 310,041 bytes (29.6%) because LZ77 replaces repeated words with back-references; per-byte Huffman can't see repeats.
- **Skewed DNA-like data (A ½, C ¼, G ⅛, T ⅛):** the true probabilities are powers of ½, so Huffman meets entropy: 1.750440 vs 1.750437 bits on the counts actually drawn (the tiny gap is because the drawn counts aren't exactly ½, ¼, ⅛, ⅛). zlib level 6 is *worse* than Huffman-only here (292,796 vs 246,761 bytes): there are no long repeats in random letters, and the matches it does find cost more than they save. Ours is smaller than zlib's Huffman-only because DEFLATE starts a new block with new code tables every so often and stores them, and zlib's literal/length alphabet has 286 symbols, not 4.
- **Random bytes:** 8.000 bits per byte, nothing to gain; ours adds 518 bytes of header (6 + 256 × 2), zlib adds 325. You can't compress random data: there are 2ⁿ inputs of n bits and fewer than 2ⁿ shorter outputs, so any compressor makes some inputs longer.
- **100 bytes of text:** the header (6 + 2 × 20 used byte values = 46 bytes) eats most of the savings: 46 header bytes + 46 payload bytes (363 bits) = 92 bytes. zlib's 72 comes from its compact way of storing code lengths (lengths of the lengths, Huffman-coded, with run-length codes). For tiny messages, a fixed, agreed table (DEFLATE's "fixed Huffman" block, or a trained dictionary as in zstd and Brotli) beats a per-message table.
- **Speed:** compress 65.6–87.7 MB/s; bit-at-a-time decode 51.5–56.6 MB/s; lookup-table decode 166.1–188.7 MB/s (3.2–3.6× faster); zlib Huffman-only compress 115.1–127.0 MB/s (native code). The table decoder peeks the longest code length (9 bits for this text) and one array read gives both the symbol and how many bits to consume; real decoders use a first-level table of about 9–10 bits plus a second level for rare long codes, so the table stays small even when codes reach 15 bits.

---

## 11. Extensibility: likely follow-ups

**One-line summary:** each follow-up changes one piece.

1. **"Limit codes to 15 bits."** Needed for table decoders and for DEFLATE. Options: the package-merge algorithm (optimal for a given limit), or the zlib heuristic (build normally, then move overflowing leaves up and fix the Kraft sum). Costs a tiny bit of size.
2. **"Add LZ77."** Find repeats with a hash of the next 3 bytes into a chain of earlier positions, emit (length, distance) pairs, then Huffman-code literals + lengths in one alphabet and distances in another: that is DEFLATE.
3. **"Stream it / huge files."** Split into blocks (say 64 KiB–1 MiB), each with its own table; the decoder never needs the whole file. Blocks also adapt to data that changes.
4. **"Detect corruption."** Add a CRC-32 (`java.util.zip.CRC32`) of the original in a trailer, as gzip does; today a flipped bit gives wrong output or a "bad code" exception.
5. **"Better than 1 bit per symbol."** Arithmetic coding or ANS (asymmetric numeral systems, used by zstd and LZFSE) can spend fractional bits; for a symbol with p = 0.99 Huffman must spend 1 bit, ANS about 0.015.
6. **"Encode faster."** Replace `ByteArrayOutputStream` and the per-bit loop with a 64-bit buffer: `buf = buf << len | code; have += len; while (have >= 8) out[o++] = (byte) (buf >>> (have -= 8));`.
7. **"Parallel."** Count frequencies per chunk in parallel and add the arrays; encode each block on its own thread; decoding is parallel per block.

---

## 12. Common mistakes

**One-line summary:** every one of these round-trips on some inputs and fails on others, which is why random testing matters.

| Mistake | What goes wrong | Caught by |
|---|---|---|
| 0-bit code for a single symbol | nothing written, decoder loops or throws | test 2, `SINGLE0` |
| Merging the heaviest trees | round trip works, size isn't optimal | the two-queue optimum, `MERGEMAX` |
| Off-by-one depth | every code 1 bit too long; still prefix-free | Kraft sum = 1, optimum, `DEPTHPLUS` |
| Shift by 1 instead of by the length jump | codes overlap | prefix check, `CANONSHIFT` |
| Sorting only by symbol | codes not in length order; overlap | prefix check, `CANONORDER` |
| `int` codes | codes over 31 bits collide | test 9, `LONGCODEINT` |
| Writer and reader disagree on bit order | garbage | round trip, `BITORDER` |
| Forgetting to flush the last partial byte | the tail is lost | round trip, `FLUSHLOST` |
| Decoding until the bytes end | padding becomes extra symbols | test 11, `PADDECODE` |
| Symbol count in one byte | 256 becomes 0 | tests 4 and 12, `HEADERLEN255` |
| `freq[b]` with signed bytes | `ArrayIndexOutOfBoundsException` | test 5, `SIGNEDBYTE` |
| Not doubling `first` per length | wrong symbols for longer codes | round trip, `DECODEFIRST` |

---

## 13. Every-corner checklist

**One-line summary:** say these out loud before you call the design done.

- [ ] Empty input → header only; decode returns empty.
- [ ] One distinct symbol → 1-bit code.
- [ ] 256 distinct symbols → `used` needs more than one byte.
- [ ] Bytes 128–255 → `& 0xFF`.
- [ ] Very skewed counts → long codes; use `long`, or cap lengths.
- [ ] Payload a multiple of 8 bits → no extra padding byte.
- [ ] Padding never decoded → store `n` (or an end-of-block symbol, as DEFLATE does with symbol 256).
- [ ] Ties in the heap → fixed rule, so output is reproducible.
- [ ] Truncated or corrupt input → a clear exception, never an infinite loop.
- [ ] Tiny inputs → header overhead; consider "stored" mode (DEFLATE falls back to raw blocks when compression would grow the data).
- [ ] Counts above 2³¹ → `long`.

---

## 14. Interview questions with answers

**One-line summary:** short answers you can say in 30 seconds each.

1. **Why must the code be prefix-free?** So the decoder knows where each code ends without separators: reading left to right, the first time the bits match a code, that is the symbol.
2. **Why is the greedy merge optimal?** The two rarest symbols can always be siblings at the bottom of an optimal tree; merging them reduces the problem by one symbol and adds exactly their combined weight to the cost; induction (section 8).
3. **What's the time complexity?** Counting O(n); building the tree O(k log k) for k distinct symbols (k ≤ 256); encoding O(n + total bits); decoding O(total bits) bit by bit, or O(n) table lookups.
4. **Why canonical codes?** The decoder can rebuild the codes from lengths alone, so the header is one length per symbol, and decoding can use "count per length" tables or a lookup table. DEFLATE, JPEG and zstd's Huffman literals all do this.
5. **What's entropy and how close does Huffman get?** H = −Σ p log₂ p; Huffman averages less than H + 1 bit, and equals H when every probability is a power of ½. Measured: 3.758 vs 3.726 on text, 1.75044 vs 1.75044 on the skewed data.
6. **Why can't you compress random data?** Counting: 2ⁿ possible n-bit inputs, fewer than 2ⁿ shorter outputs, so a lossless compressor must make some inputs longer; random data has no pattern to exploit. Measured: 1,048,576 → 1,049,094 bytes.
7. **How does gzip relate to this?** gzip = header + DEFLATE + CRC-32 + length. DEFLATE = LZ77 back-references + two Huffman alphabets (literals/lengths, distances) per block, codes capped at 15 bits, with the code lengths themselves Huffman-coded.
8. **How do you decode fast?** Peek k bits, look up (symbol, length) in a 2^k table, consume `length` bits; long codes go to a second table. Measured 3.2–3.6× over bit-by-bit.
9. **What if one symbol has probability 0.99?** Huffman still spends 1 bit on it; use arithmetic coding or ANS, or run-length encode first, or code pairs of symbols.
10. **What happens on a corrupted file?** Without a checksum, wrong output or a "bad code"/"truncated" exception; production formats add a CRC (gzip) or an xxHash (zstd frames).
11. **How do you test a compressor?** Round trip on many random and adversarial inputs, size against an independent optimum, code rules (Kraft, prefix), edge cases (empty, one symbol, 256 symbols, exact byte boundaries), and planted bugs to prove the tests catch mistakes.

---

## 15. Scenario-based questions

**One-line summary:** what you'd actually do.

1. **"Our API compresses every JSON response, even 200-byte ones, and latency went up."** Small payloads pay the header and CPU cost for little gain (measured: 100 bytes → 92 with our header, 72 with zlib Huffman-only, 69 with zlib level 6). Compress only above a threshold (often 1–2 KB), or use a shared dictionary (zstd's trained dictionaries) for many small, similar messages.
2. **"Logs compress 10×, but images in the same pipeline compress 0%."** JPEG and PNG are already compressed (Huffman or DEFLATE inside), so they look random. Skip compression by content type.
3. **"A file decoded with garbage at the end."** Suspect the padding: is the decoder stopping at the original length or an end-of-block symbol? Test 11 is that case.
4. **"Our compressor's output changes between runs, breaking a content-addressed cache."** A tie rule that depends on hash order or object identity; make ties deterministic (weight, then creation order or symbol).
5. **"We need to decode on a tiny device with 1 KB of RAM."** Cap code length (say 11 bits) so a small table works, or decode with the count-per-length method (a few hundred bytes of tables), as `decompress` does here.
6. **"Huffman-only is 47% of the text, can we do better?"** Add LZ77 for repeats (zlib level 6: 29.6% measured), then consider a better entropy coder (ANS) and larger windows (zstd, Brotli, xz).

---

## 16. Quick revision

**One-line summary:** the ten lines to read the night before.

- Count bytes → merge the two lightest trees until one is left → code length = depth.
- One distinct symbol still needs a 1-bit code.
- Canonical: sort by (length, symbol); first code 0; next = (prev + 1) << (len − prevLen). Send only lengths.
- Decode with count per length: `code |= bit; if (code − first < count[len]) hit; else index += count, first = (first + count) << 1, code <<= 1`.
- Store the original length (or an end symbol) so padding is never decoded.
- `b & 0xFF`; `long` codes or cap lengths at 15; `used` can be 256.
- H ≤ Huffman average < H + 1; equal when probabilities are powers of ½. Measured 3.758 vs 3.726.
- Huffman can't see repeats; DEFLATE = LZ77 + Huffman: 29.6% vs 47.0% on text.
- Random data can't be compressed (counting argument); tiny inputs lose to header overhead.
- Fast decode: a 2^k lookup table, 3.2–3.6× faster here.
