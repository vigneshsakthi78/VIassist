# Day 121: Design an Arithmetic Coder with an Adaptive Model, the Entropy Coder Behind Modern Compressors (arithmetic coding turns a whole message into **one number inside a shrinking interval**: each symbol narrows the interval in proportion to its probability, so likely symbols cost less than one bit, something Huffman can't do; the integer version keeps only a 32-bit window **[low, high]**, writes a bit whenever the window is entirely in one half, and remembers **pending bits** when the window straddles the middle; a separate **model** supplies the counts, so the same coder works with adaptive order-0 counts, a Fenwick tree, or one table per previous byte)

**Goal:**
- Design an arithmetic encoder and decoder that agree bit for bit: 32-bit `low`/`high`, renormalisation by halves and quarters, pending (underflow) bits, a 2-bit finish, MSB-first bits; symbols 0–255 plus an EOF symbol (256).
- Keep the **coder** and the **model** apart behind one interface (`total`, `low`, `freq`, `find`, `update`): an adaptive order-0 model with a linear scan, the same model on a **Fenwick tree**, and an order-1 model (one table per previous byte).
- Get every corner right: the `+ 1` and `− 1` in the formulas, a count that must never reach 0, the 64-bit multiply, the decoder updating the model only **after** decoding, the finish that makes trailing bits irrelevant, empty input.
- Know the trade-offs: arithmetic vs Huffman coding, adaptive vs static models, order-0 vs order-1, linear scan vs Fenwick tree, and how far the output is from the ideal code length.
- Ready for: "Explain arithmetic coding", "Why can it beat Huffman?", "What is underflow / pending bits?", "How does the decoder know which symbol it is?", "Model vs coder: what's the split?".

**Run:** `javac ArcLab.java && java ArcLab` on JDK 21 (about 35 s: two step-by-step traces with an 8-bit coder, sizes against entropy, static Huffman and `Deflater`, the model-work count, then 3,000 random inputs with every check, then 10 planted bugs). `java ArcLab FILE` also writes the dump for `xcheck.py`.

**How this was verified, honestly:**
- `ArcLab` ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. It printed the same output on 6 runs (md5 `3c3dbb9b`), and the pasted output is a 7th.
- **Checks inside the lab,** on 3,000 random inputs (0 to 31,977 bytes, 5,556,525 bytes in all; alphabets of 1, 2, 3, 4, 26 (skewed) and 256 byte values, runs, generated English-like text; 133 inputs are 20,000+ bytes, long enough for the counts to be halved several times):
  - **Round trip:** `decompress(compress(x)) == x`, decoding twice: once reading **0s** past the end of the data and once reading **1s**; both must work (the finish makes the bits after the end irrelevant).
  - **Two models, one answer:** the Fenwick-tree model must produce **exactly the same bytes** as the linear-scan model (same counts, different data structure) and round-trip.
  - **Order-1:** the order-1 model must round-trip.
  - **Size bound:** the bits written must be at least the **ideal adaptive code length** (the sum of `log2(total / freq)` for every symbol under the same model) and at most that + 2 bits + 0.0001 bit per symbol (my bound: 2 bits for the finish, and a tiny rounding loss per symbol because each sub-interval is rounded down to whole numbers).
  - **10 planted bugs** must each make a check fail.
- **Checked by a separate program:** `xcheck.py` (Python 3) re-encodes all 3,000 inputs from the dump with its own coder (counts summed in 16-symbol blocks, bits in a list, Python's unlimited integers) and compares the bit count and an md5 prefix of the packed bytes: **0 of 3,000 differ**. With its increment changed from 32 to 31 it reports 2,942 differences, so it can fail.
- What I say about real compressors (which use arithmetic or range coding: from memory, the JPEG arithmetic option, H.264/HEVC's CABAC, LZMA's range coder, Zstandard's FSE/ANS, the old patent story) is **from memory**, not checked on the box.
- **The exact rules here are my own choice,** close to the classic Witten–Neal–Cleary coder from 1987 (from memory): counts start at 1, +32 per symbol, halved with `(f + 1) / 2` when the total passes 65,536.
- **What I changed after a run, disclosed:**
  - **The first bug run crashed:** with `NO_PENDING` the interval collapsed (`high < low`), the encoder then wrote bits forever and the JVM ran out of memory. I added two guards to the coder: "interval collapsed" when `high < low` (or out of range), and a limit on output bits; a broken run now throws and counts as a failure.
  - **One planted bug could never be caught, so I replaced it:** `PAD_WITH_ONES` (pad the last byte with 1s and read 1s past the end) still round-trips, because the finish bits put the value inside the final interval whatever follows. I turned that fact into a check (decode reading 1s as well as 0s past the end) and planted `STALE_TOTAL` instead (after halving, the total is set to `total / 2` instead of being recomputed).
  - **Smaller inputs:** the first version used 1 input in 10 of 20,000–80,000 bytes (17.3 MB, about 2 minutes per pass); 11 passes took too long, so I made it 1 in 20 of 20,000–32,000 bytes (5.6 MB). The numbers in this file are from the smaller set.
  - **Honest weak spots:** `HIGH_NO_MINUS_ONE` (neighbouring intervals overlap by one value) fails only 59 inputs and `TARGET_NO_PLUS_ONE` only 67: both are off-by-one errors that matter only when the value sits exactly on an edge. `RESCALE_TO_ZERO` and `STALE_TOTAL` fail only the 586 inputs long enough to halve the counts. `FENWICK_FIND_LT` breaks only the Fenwick model (the linear-scan check can't see it), which is why the lab compares the two models.

**What you'll be able to do after this:**
- Encode and decode a short message by hand with an 8-bit coder, including pending bits.
- Write a coder that is separate from its model, and plug in a new model without touching the coder.
- Explain why arithmetic coding gets within a few bits of the model's ideal, and why the model, not the coder, decides how well a file compresses.

---

## 1. Words you need today
- **Symbol:** one thing to code: here a byte 0–255, or **EOF** (256), which marks the end so the decoder knows when to stop.
- **Model:** something that gives each symbol a count `freq(s)`; the probability is `freq(s) / total`. `low(s)` is the sum of the counts of all smaller symbols (the **cumulative count**).
- **Interval:** the coder's current range of numbers. Coding symbol s turns `[low, high]` into the slice that belongs to s: of width about `(high − low + 1) × freq(s) / total`.
- **Ideal code length:** `log2(total / freq(s))` bits for symbol s (a symbol with probability 1/8 costs 3 bits; with probability 0.9 it costs 0.15 bits). Arithmetic coding gets the sum of these, plus about 2 bits for the whole message.
- **Huffman's limit:** Huffman gives every symbol a whole number of bits, at least 1. For "90% a, 10% b" it needs 1 bit per symbol; the ideal is 0.47.
- **Renormalisation:** when the window is entirely in the lower half (`high < HALF`), the first bit of every number in it is 0: write 0 and double the window. Entirely in the upper half: write 1, subtract HALF, double.
- **Pending (underflow) bits:** the window straddles the middle but sits inside `[Q1, Q3)`: we don't know the next bit yet, but we know it will be followed by its opposite. Count it as pending, subtract Q1, double. When the next bit `b` is finally written, write `pending` copies of `1 − b` after it.
- **Finish:** after EOF, one more pending bit and one bit that picks a quarter inside the window; after those, whatever bits follow, the number stays inside the final interval.
- **Adaptive model:** both sides start with the same counts and update them after each symbol, so no table is sent. **Halving** keeps the total small and lets old statistics fade.
- **Fenwick tree (binary indexed tree):** an array where entry i holds the sum of a block of counts ending at i, sized by i's lowest set bit; prefix sums and updates in O(log n).
- **Order-0 / order-1:** order-0 counts each byte on its own; order-1 keeps a separate count table per previous byte ("after `q` comes `u`").

## 2. Requirements
**Functional:**
- `compress(bytes, model)` → packed bytes; `decompress(packed, model)` → the bytes. Works for any bytes, any length including 0.
- Models are pluggable: order-0 linear, order-0 Fenwick, order-1; the coder doesn't know which.
- The decoder needs only the packed bytes and the same model rules (no table is sent).

**Non-functional:**
- Bit-exact: encoder and decoder must compute the same interval for every symbol; all integer arithmetic, no floating point.
- Output within 2 bits + a tiny per-symbol loss of the model's ideal code length.
- Model work per symbol O(log 257) with the Fenwick tree.

**Out of scope:** range coders that output whole bytes (from memory, the LZMA style), binary arithmetic coders with shift-based probabilities (CABAC), ANS, context mixing, and models above order 1.

## 3. Entities and responsibilities
| Class / method | Job |
|---|---|
| `Model` (interface) | `total()`, `low(s)`, `freq(s)`, `find(target)`, `update(s)`: everything the coder needs from a model |
| `Linear` | counts in an array; `low` and `find` scan from symbol 0; halves when the total passes 65,536 |
| `Fenwick` | the same counts plus a Fenwick tree: `low` by walking down `i -= i & -i`, `find` by binary descent |
| `Fixed` | a fixed table, for the teaching traces |
| `Models` | which model to use given the previous byte: one model (order-0) or 256 (order-1) |
| `Coder` | `low`, `high`, `pending`, `value`; `narrow`, `encode`, `finish`, `decode` |
| `BitOut` / `BitIn` | MSB-first bits; `BitIn` returns a chosen bit (0 or 1) past the end |
| `ideal` | the ideal adaptive code length, for the size bound |
| `checkAll` | 3,000 inputs: round trips (0s and 1s past the end), linear = Fenwick bytes, order-1 round trip, size bound |

## 4. The flow
**Encode one symbol s:**
1. `range = high − low + 1`; `high = low + range × (low(s) + freq(s)) / total − 1`; `low = low + range × low(s) / total` (integer division, 64-bit).
2. Repeat: `high < HALF` → write 0; else `low ≥ HALF` → write 1, subtract HALF; else `Q1 ≤ low` and `high < Q3` → pending + 1, subtract Q1; else stop. After each of the three: `low = 2 × low`, `high = 2 × high + 1`.
3. `model.update(s)`.

**Encode a message:** every byte, then EOF, then the finish: `pending + 1`, then write 0 if `low < Q1` else 1 (with its pending bits). Pad the last byte with 0s.

**Decode:**
1. `value` = the first 32 bits.
2. For each symbol: `target = ((value − low + 1) × total − 1) / range`; `s = model.find(target)` (the symbol whose slice `[low(s), low(s) + freq(s))` contains `target`); narrow exactly like the encoder; renormalise the same way, also shifting `value` and reading the next bit into it; `model.update(s)`; stop at EOF.

## 5. APIs
```java
byte[] z = ArcLab.compress(bytes, ArcLab.order0(true));      // true = Fenwick model, false = linear scan
byte[] back = ArcLab.decompress(z, ArcLab.order0(true), maxBytes);
byte[] z1 = ArcLab.compress(bytes, ArcLab.order1());         // 256 tables, chosen by the previous byte
interface Model { int total(); int low(int s); int freq(int s); int find(int target); void update(int s); }
```

## 6. The key design decisions
- **Coder and model are separate (the Strategy pattern):** the coder only asks "where is s's slice, out of how much?". All compression power lives in the model; the coder just turns probabilities into bits with almost no loss. The lab proves the split: three models, one coder, and the Fenwick model gives the **same bytes** as the linear one.
- **32-bit window, counts up to 2^16:** after renormalising, the window is always wider than a quarter (more than 2^30), so every slice is at least 2^30 / 2^16 = 2^14 wide: never empty. `range × count` is up to 2^48, so the multiply must be `long` (`INT_MULTIPLY` broke all 3,000 inputs).
- **The `− 1` on `high`:** `high` is inclusive. Without it, neighbouring slices share one value (`HIGH_NO_MINUS_ONE`), and the decoder sometimes picks the wrong symbol: only 59 inputs, because the value must land exactly on the shared edge.
- **The decoder's `+ 1` and `− 1`:** `target = ((value − low + 1) × total − 1) / range` is the exact inverse of the encoder's rounding. The "obvious" `(value − low) × total / range` (`TARGET_NO_PLUS_ONE`) is off by one on rare edges: 67 inputs.
- **Pending bits:** without them a window like `[0x7FFF0000, 0x8000FFFF]` can't renormalise at all, and keeps shrinking until it collapses (`NO_PENDING`: 546 round-trip failures, 1,048 size-bound breaks before the guard stopped it). Writing the pending bits as the **same** bit instead of the opposite (`PENDING_SAME_BIT`) breaks 2,999 of 3,000 (all but the empty input, which has no pending bits).
- **The finish:** `pending + 1`, then one bit. The window is wider than a quarter, so it contains either `[Q1, HALF)` or `[HALF, Q3)`; those two bits name that quarter, and every continuation stays inside. That is why reading 1s past the end works too. Without the extra pending bit (`FINISH_NO_PENDING`), the result depends on reading 0s after the end, and it fails 2,018 inputs here.
- **Counts never reach 0:** halving with `(f + 1) / 2` keeps every count ≥ 1, so every symbol can still be coded. `f / 2` (`RESCALE_TO_ZERO`) makes a count 0, and a later byte with that value can't be coded (586 inputs: all that were long enough to halve).
- **Update after coding, on both sides:** the decoder can only update after it knows the symbol, so the encoder must do the same. `UPDATE_BEFORE_CODING` breaks every input.
- **The total is a model invariant:** after halving it must be recomputed from the counts (`STALE_TOTAL` uses `total / 2`, which is a little too small, so slices run past the end of the window: 586 failures, caught by the interval guard).
- **Fenwick `find`:** "the largest position whose prefix sum is `≤ target`". With `<` (`FENWICK_FIND_LT`) the search stops one symbol early whenever the target equals a slice's start; every input breaks, but only in the Fenwick model.

## 7. The full program
```java
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.Deflater;
// An arithmetic coder (Witten-Neal-Cleary style, integer low/high with pending bits) behind a Model interface:
// adaptive order-0 counts (linear scan or Fenwick tree), order-1 contexts; checked by round trips, model agreement,
// a size bound against the ideal code length, an independent Python run, and 10 planted bugs
public class ArcLab {
    enum Bug { NONE, NO_PENDING, PENDING_SAME_BIT, FINISH_NO_PENDING, RESCALE_TO_ZERO, TARGET_NO_PLUS_ONE, HIGH_NO_MINUS_ONE, INT_MULTIPLY, FENWICK_FIND_LT, STALE_TOTAL, UPDATE_BEFORE_CODING }
    static Bug BUG = Bug.NONE;
    static final int EOF = 256, NSYM = 257, INC = 32, MAX_TOTAL = 1 << 16;
    static long steps;                                            // model work counter (loop turns), for the search-cost table

    // ---------- models ----------
    interface Model { int total(); int low(int s); int freq(int s); int find(int target); void update(int s); }
    static class Linear implements Model {                      // counts in an array; low() and find() scan from symbol 0
        final int[] f = new int[NSYM]; int total = NSYM;
        Linear() { Arrays.fill(f, 1); }
        public int total() { return total; }
        public int freq(int s) { return f[s]; }
        public int low(int s) { int c = 0; for (int i = 0; i < s; i++) { c += f[i]; steps++; } return c; }
        public int find(int t) { int c = 0; for (int s = 0; ; s++) { steps++; if (t < c + f[s]) return s; c += f[s]; } }
        public void update(int s) { f[s] += INC; total += INC; if (total > MAX_TOTAL) { int t = 0; for (int i = 0; i < NSYM; i++) { f[i] = BUG == Bug.RESCALE_TO_ZERO ? f[i] / 2 : (f[i] + 1) / 2; t += f[i]; } total = BUG == Bug.STALE_TOTAL ? total / 2 : t; } }
    }
    static class Fenwick implements Model {                     // the same counts, plus a Fenwick tree for prefix sums
        final int[] f = new int[NSYM], tree = new int[NSYM + 1]; int total;
        Fenwick() { Arrays.fill(f, 1); rebuild(); }
        void rebuild() { Arrays.fill(tree, 0); total = 0; for (int i = 0; i < NSYM; i++) { add(i, f[i]); total += f[i]; } }
        void add(int s, int d) { for (int i = s + 1; i <= NSYM; i += i & -i) tree[i] += d; }
        public int total() { return total; }
        public int freq(int s) { return f[s]; }
        public int low(int s) { int c = 0; for (int i = s; i > 0; i -= i & -i) { c += tree[i]; steps++; } return c; }
        public int find(int t) {                                  // the largest pos with prefix(pos) <= t; the symbol is pos
            int pos = 0; for (int step = Integer.highestOneBit(NSYM); step > 0; step >>= 1) { steps++;
                int nx = pos + step; if (nx <= NSYM && (BUG == Bug.FENWICK_FIND_LT ? tree[nx] < t : tree[nx] <= t)) { pos = nx; t -= tree[nx]; } }
            return pos;
        }
        public void update(int s) { f[s] += INC; add(s, INC); total += INC; if (total > MAX_TOTAL) { for (int i = 0; i < NSYM; i++) f[i] = BUG == Bug.RESCALE_TO_ZERO ? f[i] / 2 : (f[i] + 1) / 2; rebuild(); } }
    }
    static class Fixed implements Model {                       // a fixed table, for the teaching traces
        final int[] f; final int total; Fixed(int... f) { this.f = f; total = Arrays.stream(f).sum(); }
        public int total() { return total; } public int freq(int s) { return f[s]; }
        public int low(int s) { int c = 0; for (int i = 0; i < s; i++) c += f[i]; return c; }
        public int find(int t) { int c = 0; for (int s = 0; ; s++) { if (t < c + f[s]) return s; c += f[s]; } }
        public void update(int s) {}
    }

    // ---------- bits ----------
    static class BitOut { final ByteArrayOutputStream b = new ByteArrayOutputStream(); int cur, n; long bits;
        void bit(int x) { if (bits > limit) throw new IllegalStateException("runaway output"); cur = cur << 1 | x; n++; bits++; if (n == 8) { b.write(cur); cur = n = 0; } }
        long limit = Long.MAX_VALUE;                            // a broken coder can emit bits forever; stop it
        byte[] done() { if (n > 0) b.write(cur << (8 - n)); return b.toByteArray(); } }
    static class BitIn { final byte[] d; long pos; final int past; BitIn(byte[] d, int past) { this.d = d; this.past = past; }   // past = the bit read after the end
        int bit() { long i = pos++; if (i / 8 >= d.length) return past; return (d[(int) (i / 8)] >> (7 - (int) (i % 8))) & 1; } }

    // ---------- the coder ----------
    static class Coder {
        final int bits; final long top, half, q1, q3; long low, high, value; int pending; BitOut out; BitIn in; StringBuilder trace;
        Coder(int bits) { this.bits = bits; top = (1L << bits) - 1; half = 1L << (bits - 1); q1 = half >> 1; q3 = 3 * q1; low = 0; high = top; }
        void emit(int b) { out.bit(b); if (trace != null) trace.append(b); while (pending > 0) { int p = BUG == Bug.PENDING_SAME_BIT ? b : 1 - b; out.bit(p); if (trace != null) trace.append(p); pending--; } }
        void narrow(Model m, int s) {
            long range = high - low + 1; int tot = m.total(), lo = m.low(s), hi = lo + m.freq(s);
            if (BUG == Bug.INT_MULTIPLY) { high = low + (int) range * hi / tot - 1; low = low + (int) range * lo / tot; }
            else { high = low + range * hi / tot - (BUG == Bug.HIGH_NO_MINUS_ONE ? 0 : 1); low = low + range * lo / tot; }
            if (high < low || low < 0 || high > top || tot <= 0) throw new IllegalStateException("interval collapsed");
        }
        void encode(Model m, int s) {
            narrow(m, s);
            while (true) {
                if (high < half) emit(0);
                else if (low >= half) { emit(1); low -= half; high -= half; }
                else if (low >= q1 && high < q3 && BUG != Bug.NO_PENDING) { pending++; low -= q1; high -= q1; }
                else break;
                low = low << 1; high = high << 1 | 1;
            }
        }
        void finish() { if (BUG != Bug.FINISH_NO_PENDING) pending++; emit(low < q1 ? 0 : 1); }
        void startDecode(byte[] d) { startDecode(d, 0); }
        void startDecode(byte[] d, int past) { in = new BitIn(d, past); for (int i = 0; i < bits; i++) value = value << 1 | in.bit(); }
        int decode(Model m) {
            long range = high - low + 1; int tot = m.total();
            long target = BUG == Bug.TARGET_NO_PLUS_ONE ? ((value - low) * tot) / range : ((value - low + 1) * tot - 1) / range;
            if (target < 0 || target >= tot) throw new IllegalStateException("target " + target + " outside 0.." + (tot - 1));
            int s = m.find((int) target);
            narrow(m, s);
            while (true) {
                if (high < half) { }
                else if (low >= half) { value -= half; low -= half; high -= half; }
                else if (low >= q1 && high < q3 && BUG != Bug.NO_PENDING) { value -= q1; low -= q1; high -= q1; }
                else break;
                low = low << 1; high = high << 1 | 1; value = value << 1 | in.bit();
            }
            return s;
        }
    }
    interface Models { Model at(int prev); }
    static Models order0(boolean fen) { Model m = fen ? new Fenwick() : new Linear(); return p -> m; }
    static Models order1() { Model[] ms = new Model[256]; return p -> ms[p] == null ? (ms[p] = new Fenwick()) : ms[p]; }
    static long lastBits;
    static byte[] compress(byte[] in, Models ms) {
        Coder c = new Coder(32); c.out = new BitOut(); c.out.limit = 16L * in.length + 1024; int prev = 0;
        for (int i = 0; i <= in.length; i++) {
            int s = i == in.length ? EOF : in[i] & 0xFF; Model m = ms.at(prev);
            if (BUG == Bug.UPDATE_BEFORE_CODING) m.update(s);
            c.encode(m, s);
            if (BUG != Bug.UPDATE_BEFORE_CODING) m.update(s);
            prev = s & 0xFF;
        }
        c.finish(); lastBits = c.out.bits; return c.out.done();
    }
    static byte[] decompress(byte[] d, Models ms, int limit) { return decompress(d, ms, limit, 0); }
    static byte[] decompress(byte[] d, Models ms, int limit, int past) {
        Coder c = new Coder(32); c.startDecode(d, past); ByteArrayOutputStream o = new ByteArrayOutputStream(); int prev = 0;
        while (true) {
            Model m = ms.at(prev); int s = c.decode(m); m.update(s);
            if (s == EOF) return o.toByteArray();
            o.write(s); prev = s; if (o.size() > limit) throw new IllegalStateException("runaway");
        }
    }
    static double ideal(byte[] in) {                             // the ideal adaptive code length: sum of log2(total / freq) under the same model
        Linear m = new Linear(); double b = 0;
        for (int i = 0; i <= in.length; i++) { int s = i == in.length ? EOF : in[i] & 0xFF; b += Math.log((double) m.total() / m.freq(s)) / Math.log(2); m.update(s); }
        return b;
    }

    // ---------- inputs ----------
    static final String[] WORDS = "the of and to in a is that for it as was with be by on not he this are or his from at which but have an they you were her she there one all we their been has when who will more no if out so said what up its about into than them can only other new some could time these two may then do first any my now such like our over man me even most made after also did many before must through back years where much your way well down should because each just those people how too little state good very make world still own see men work long get here between both life being under never day same another know while last might us great old year off come since against go came right used take three".split(" ");
    static byte[] text(Random r, int n) {
        StringBuilder sb = new StringBuilder(); boolean cap = true;
        while (sb.length() < n) { String w = WORDS[(int) (WORDS.length * Math.pow(r.nextDouble(), 2.2))]; sb.append(cap ? Character.toUpperCase(w.charAt(0)) + w.substring(1) : w); cap = false;
            double q = r.nextDouble(); if (q < 0.07) { sb.append(". "); cap = true; } else if (q < 0.12) sb.append(", "); else if (q < 0.125) sb.append(".\n"); else sb.append(' '); }
        return sb.substring(0, n).getBytes();
    }
    static byte[] randomInput(Random r) {
        int kind = r.nextInt(8), n = r.nextInt(20) == 0 ? 20000 + r.nextInt(12000) : r.nextInt(r.nextBoolean() ? 50 : 3000);
        if (kind == 7) return text(r, n);
        int[] alpha = {1, 2, 3, 4, 26, 256, 256}; int a = alpha[kind]; byte[] b = new byte[n]; int base = a == 256 ? 0 : r.nextInt(256 - a + 1);
        for (int i = 0; i < n; ) { int len = kind == 6 ? 1 + r.nextInt(40) : 1, v = base + (a == 26 ? (int) (a * Math.pow(r.nextDouble(), 3)) : r.nextInt(a)); for (int j = 0; j < len && i < n; j++) b[i++] = (byte) v; }
        return b;
    }
    static String md5(byte[] b) throws Exception { byte[] h = MessageDigest.getInstance("MD5").digest(b); return String.format("%02x%02x%02x%02x", h[0], h[1], h[2], h[3]); }

    // ---------- checks ----------
    static final int N = 3000;
    static int[] checkAll(PrintWriter dump, boolean verbose) throws Exception {
        Random r = new Random(12100); int rtFail = 0, agree = 0, o1Fail = 0, bound = 0; long bytes = 0, bitsAll = 0; double idealAll = 0, maxSlack = -1e9, minSlack = 1e9; int big = 0;
        for (int k = 0; k < N; k++) {
            byte[] x = randomInput(r); bytes += x.length; if (x.length >= 20000) big++;
            byte[] a; long bitsA;
            try { a = compress(x, order0(false)); bitsA = lastBits; } catch (RuntimeException e) { rtFail++; agree++; o1Fail++; continue; }
            try { if (!Arrays.equals(decompress(a, order0(false), x.length), x) || !Arrays.equals(decompress(a, order0(false), x.length, 1), x)) rtFail++; } catch (RuntimeException e) { rtFail++; }   // reading 0s or 1s past the end must both work
            try { byte[] f = compress(x, order0(true)); if (!Arrays.equals(f, a) || !Arrays.equals(decompress(f, order0(true), x.length), x)) agree++; } catch (RuntimeException e) { agree++; }
            try { byte[] o = compress(x, order1()); if (!Arrays.equals(decompress(o, order1(), x.length), x)) o1Fail++; } catch (RuntimeException e) { o1Fail++; }
            double id = ideal(x), slack = bitsA - id; idealAll += id; bitsAll += bitsA;
            maxSlack = Math.max(maxSlack, slack); minSlack = Math.min(minSlack, slack); if (slack > 2 + 1e-4 * (x.length + 1) || slack < 0) bound++;
            if (dump != null) dump.println(Base64.getEncoder().encodeToString(x) + " " + bitsA + " " + md5(a));
        }
        if (verbose) {
            System.out.printf("%,d inputs (%,d bytes; %d of them 20,000+ bytes), order-0 linear model:%n", N, bytes, big);
            System.out.printf("  round trip failures (reading 0s and 1s past the end) %d; Fenwick model gave different bytes or failed %d; order-1 round trip failures %d%n", rtFail, agree, o1Fail);
            System.out.printf("  size: %,d bits written vs ideal adaptive code length %,.1f bits; per input (bits - ideal) from %.3f to %.3f; outside [0, 2 + 0.0001 x symbols] %d%n", bitsAll, idealAll, minSlack, maxSlack, bound);
        }
        return new int[]{rtFail, agree, o1Fail, bound};
    }

    // ---------- demos ----------
    static void traceDemo(String title, String msg, String alphabet, int[] counts) {
        Model m = new Fixed(counts); Coder c = new Coder(8); c.out = new BitOut(); c.trace = new StringBuilder();
        System.out.println(title);
        for (char ch : msg.toCharArray()) {
            int s = alphabet.indexOf(ch); long l0 = c.low, h0 = c.high; c.narrow(m, s); long l1 = c.low, h1 = c.high; c.low = l0; c.high = h0; int t0 = c.trace.length();
            c.encode(m, s);
            System.out.printf("  %c: [%3d, %3d] -> narrowed [%3d, %3d] -> bits \"%s\", pending %d, window now [%3d, %3d]%n", ch, l0, h0, l1, h1, c.trace.substring(t0), c.pending, c.low, c.high);
        }
        int t0 = c.trace.length(); c.finish(); byte[] out = c.out.done();
        System.out.printf("  finish: low %d %s Q1=%d -> bits \"%s\"; all bits %s (%d), bytes %s%n", c.low, c.low < c.q1 ? "<" : ">=", c.q1, c.trace.substring(t0), c.trace, c.trace.length(), hex(out));
        Coder d = new Coder(8); d.startDecode(out); StringBuilder back = new StringBuilder();
        for (int i = 0; i < msg.length(); i++) back.append(alphabet.charAt(d.decode(m)));
        System.out.println("  decoded with the same 8-bit coder: " + back);
    }
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }
    static long deflate(byte[] x) { Deflater d = new Deflater(9); d.setInput(x); d.finish(); byte[] buf = new byte[x.length + 1024]; int n = 0; while (!d.finished()) n += d.deflate(buf, n, buf.length - n); d.end(); return n; }
    static double entropyBytes(byte[] x) { long[] c = new long[256]; for (byte b : x) c[b & 0xFF]++; double h = 0; for (long v : c) if (v > 0) h += v * Math.log((double) x.length / v) / Math.log(2); return h / 8; }
    static long huffmanBytes(byte[] x) { long[] c = new long[256]; for (byte b : x) c[b & 0xFF]++; PriorityQueue<Long> q = new PriorityQueue<>(); for (long v : c) if (v > 0) q.add(v);
        if (q.size() == 1) return (x.length + 7) / 8; long bits = 0; while (q.size() > 1) { long a = q.poll(), b = q.poll(); bits += a + b; q.add(a + b); } return (bits + 7) / 8; }
    static void sizes() {
        Random r = new Random(121); byte[] txt = text(r, 100_000), noise = new byte[100_000], skew = new byte[100_000], half = new byte[100_000];
        r.nextBytes(noise); for (int i = 0; i < skew.length; i++) skew[i] = (byte) (r.nextDouble() < 0.9 ? 'a' : 'b');
        System.arraycopy(text(new Random(7), 50_000), 0, half, 0, 50_000); for (int i = 50_000; i < 100_000; i++) half[i] = (byte) ('0' + r.nextInt(10));
        System.out.println("\nSizes in bytes (100,000-byte inputs): order-0 entropy | static Huffman | adaptive arithmetic order-0 | order-1 | Deflater level 9");
        for (Object[] row : new Object[][]{{"text", txt}, {"90% a / 10% b", skew}, {"text then digits", half}, {"random bytes", noise}}) {
            byte[] x = (byte[]) row[1];
            System.out.printf("  %-17s %,10.0f | %,8d | %,8d | %,8d | %,8d%n", row[0], entropyBytes(x), huffmanBytes(x), compress(x, order0(false)).length, compress(x, order1()).length, deflate(x));
        }
        steps = 0; compress(txt, order0(false)); long lin = steps; steps = 0; compress(txt, order0(true)); long fen = steps;
        System.out.printf("Model work for the text (loop turns in low/find): linear scan %,d, Fenwick tree %,d (%.1fx fewer)%n", lin, fen, (double) lin / fen);
    }
    public static void main(String[] args) throws Exception {
        System.out.println("Teaching traces with an 8-bit coder (window 0..255, HALF 128, Q1 64, Q3 192) and fixed counts:");
        traceDemo("Message \"aab!\" with counts a=2 b=1 !=1 (total 4):", "aab!", "ab!", new int[]{2, 1, 1});
        traceDemo("Message \"mmmm!\" with counts a=3 m=2 z=3 !=1 (total 9): m sits in the middle, so pending bits pile up:", "mmmm!", "amz!", new int[]{3, 2, 3, 1});
        sizes();
        System.out.println();
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        checkAll(dump, true); if (dump != null) dump.close();
        System.out.println("\nPlanted bugs (each rerun on the same 3,000 inputs): round-trip fails | Fenwick disagrees | order-1 fails | size bound broken");
        for (Bug b : Bug.values()) { if (b == Bug.NONE) continue; BUG = b; int[] f = checkAll(null, false); BUG = Bug.NONE;
            System.out.printf("  %-20s %5d | %5d | %5d | %5d  %s%n", b, f[0], f[1], f[2], f[3], f[0] + f[1] + f[2] + f[3] > 0 ? "CAUGHT" : "missed"); }
    }
}
```

Real output (JDK 21):

```text
Teaching traces with an 8-bit coder (window 0..255, HALF 128, Q1 64, Q3 192) and fixed counts:
Message "aab!" with counts a=2 b=1 !=1 (total 4):
  a: [  0, 255] -> narrowed [  0, 127] -> bits "0", pending 0, window now [  0, 255]
  a: [  0, 255] -> narrowed [  0, 127] -> bits "0", pending 0, window now [  0, 255]
  b: [  0, 255] -> narrowed [128, 191] -> bits "10", pending 0, window now [  0, 255]
  !: [  0, 255] -> narrowed [192, 255] -> bits "11", pending 0, window now [  0, 255]
  finish: low 0 < Q1=64 -> bits "01"; all bits 00101101 (8), bytes 2d
  decoded with the same 8-bit coder: aab!
Message "mmmm!" with counts a=3 m=2 z=3 !=1 (total 9): m sits in the middle, so pending bits pile up:
  m: [  0, 255] -> narrowed [ 85, 141] -> bits "", pending 1, window now [ 42, 155]
  m: [ 42, 155] -> narrowed [ 80, 104] -> bits "011", pending 1, window now [  0, 199]
  m: [  0, 199] -> narrowed [ 66, 110] -> bits "011", pending 0, window now [  8, 187]
  m: [  8, 187] -> narrowed [ 68, 107] -> bits "01", pending 0, window now [ 16, 175]
  !: [ 16, 175] -> narrowed [158, 175] -> bits "10", pending 1, window now [112, 255]
  finish: low 112 >= Q1=64 -> bits "100"; all bits 0110110110100 (13), bytes 6da0
  decoded with the same 8-bit coder: mmmm!

Sizes in bytes (100,000-byte inputs): order-0 entropy | static Huffman | adaptive arithmetic order-0 | order-1 | Deflater level 9
  text                  51,007 |   51,332 |   51,279 |   36,516 |   34,490
  90% a / 10% b          5,856 |   12,500 |    5,968 |    5,978 |    8,242
  text then digits      58,801 |   59,412 |   46,928 |   39,566 |   43,273
  random bytes          99,977 |  100,000 |  100,993 |  120,240 |  100,041
Model work for the text (loop turns in low/find): linear scan 8,842,319, Fenwick tree 348,371 (25.4x fewer)

3,000 inputs (5,556,525 bytes; 133 of them 20,000+ bytes), order-0 linear model:
  round trip failures (reading 0s and 1s past the end) 0; Fenwick model gave different bytes or failed 0; order-1 round trip failures 0
  size: 20,023,143 bits written vs ideal adaptive code length 20,019,948.2 bits; per input (bits - ideal) from 0.021 to 1.994; outside [0, 2 + 0.0001 x symbols] 0

Planted bugs (each rerun on the same 3,000 inputs): round-trip fails | Fenwick disagrees | order-1 fails | size bound broken
  NO_PENDING             546 |    38 |    57 |  1048  CAUGHT
  PENDING_SAME_BIT      2999 |  2999 |  2994 |     0  CAUGHT
  FINISH_NO_PENDING     2018 |  1854 |  1868 |  1328  CAUGHT
  RESCALE_TO_ZERO        586 |   586 |   586 |     0  CAUGHT
  TARGET_NO_PLUS_ONE      67 |    67 |    66 |     0  CAUGHT
  HIGH_NO_MINUS_ONE       59 |    58 |    32 |     0  CAUGHT
  INT_MULTIPLY          3000 |  3000 |  3000 |     0  CAUGHT
  FENWICK_FIND_LT          0 |  3000 |  3000 |     0  CAUGHT
  STALE_TOTAL            586 |   586 |   153 |     0  CAUGHT
  UPDATE_BEFORE_CODING  3000 |  3000 |  3000 |  3000  CAUGHT
```

**The independent Python check** (run on the dump of the same inputs):

```python
# Independent Python arithmetic coder (counts kept in 16-symbol blocks for prefix sums, bits collected in a list),
# compared with ArcLab's dump: the number of code bits and an md5 prefix of the packed bytes for every input
import sys, base64, hashlib
EOF_SYM, NSYM, INC, MAXT = 256, 257, 32, 1 << 16
TOP, HALF, Q1 = (1 << 32) - 1, 1 << 31, 1 << 30
Q3 = 3 * Q1
def encode(data):
    f = [1] * NSYM; blk = [16] * 16 + [1]; total = NSYM; lo, hi, pend, bits = 0, TOP, 0, []
    def put(b):
        nonlocal pend
        bits.append(b); bits.extend([1 - b] * pend); pend = 0
    for s in list(data) + [EOF_SYM]:
        b = s >> 4; cl = sum(blk[:b]) + sum(f[b * 16:s]); ch = cl + f[s]; rng = hi - lo + 1
        hi = lo + rng * ch // total - 1; lo = lo + rng * cl // total
        while True:
            if hi < HALF: put(0)
            elif lo >= HALF: put(1); lo -= HALF; hi -= HALF
            elif lo >= Q1 and hi < Q3: pend += 1; lo -= Q1; hi -= Q1
            else: break
            lo, hi = 2 * lo, 2 * hi + 1
        f[s] += INC; blk[b] += INC; total += INC
        if total > MAXT:
            f = [(v + 1) // 2 for v in f]; blk = [sum(f[i:i + 16]) for i in range(0, NSYM, 16)]; total = sum(f)
    pend += 1; put(0 if lo < Q1 else 1)
    n = len(bits); bits += [0] * (-n % 8)
    packed = bytes(int(''.join(map(str, bits[i:i + 8])), 2) for i in range(0, len(bits), 8))
    return n, hashlib.md5(packed).hexdigest()[:8]
bad = n = 0
for line in open(sys.argv[1]):
    b64, nb, md = line.rstrip('\n').split(' ')            # an empty input has an empty Base64 field
    got = encode(base64.b64decode(b64)); n += 1
    if got != (int(nb), md): bad += 1; print('DIFF', n, got, nb, md) if bad < 4 else None
print(f'{n:,} inputs re-encoded in Python: {bad} differ (bit count or md5 of the packed bytes)')
```

Real output:

```text
3,000 inputs re-encoded in Python: 0 differ (bit count or md5 of the packed bytes)
```

## 8. How the built-in pieces work inside
- **`long` arithmetic:** `range × count` needs up to 48 bits; an `int` multiply silently wraps (two's complement) above 2^31. Java has no unsigned 32-bit type, so the 32-bit window lives in `long`s.
- **`i & -i`:** the lowest set bit of i (in two's complement, `-i` = `~i + 1`). The Fenwick update walks `i += i & -i`, the prefix sum `i -= i & -i`: O(log n) each.
- **`Integer.highestOneBit(257)`** = 256: the first step of the Fenwick binary descent. Equivalent: `1 << (31 − Integer.numberOfLeadingZeros(n))`. O(1).
- **`ByteArrayOutputStream`:** a growing `byte[]` that doubles when full; `toByteArray()` copies the used part. Amortised O(1) per byte.
- **`PriorityQueue<Long>`:** a binary heap; the static Huffman size comes from merging the two smallest counts n − 1 times (each merge adds `a + b` bits to the total): O(n log n).
- **`Deflater(9)`:** LZ77 + Huffman (Days 97 and 96, Backend Day 109), only for comparing sizes.
- **`MessageDigest.getInstance("MD5")` and `Base64`:** a fingerprint of each packed stream and a text form of each input for the dump (not for security).
- **`Math.log(x) / Math.log(2)`:** log base 2 for the ideal code length (Java has no `log2`).

## 9. Dry run
**Message `aab!`, counts a = 2, b = 1, ! = 1 (total 4), 8-bit coder** (window 0–255, HALF 128, Q1 64, Q3 192), from the lab's first trace:

| Symbol | Window | Narrowed to | Why | Bits | Window after |
|---|---|---|---|---|---|
| a | [0, 255] | [0, 127] | `256 × 2 / 4 − 1 = 127` | `0` (lower half) | [0, 255] |
| a | [0, 255] | [0, 127] | same | `0` | [0, 255] |
| b | [0, 255] | [128, 191] | `low = 256 × 2 / 4`, `high = 256 × 3 / 4 − 1` | `1` (upper half → [0, 127]) then `0` | [0, 255] |
| ! | [0, 255] | [192, 255] | `low = 256 × 3 / 4` | `1`, `1` | [0, 255] |
| finish | | | `low = 0 < Q1`: pending 1, write 0 then 1 | `01` | |

Bits `00101101` = byte `2d`. The ideal is 1 + 1 + 2 + 2 = 6 bits; the finish costs the other 2.

**Message `mmmm!` (a = 3, m = 2, z = 3, ! = 1; total 9):** `m` narrows [0, 255] to [85, 141]: straddles the middle, inside [64, 192), so **pending 1**, window [42, 155]. The second `m` narrows to [80, 104] (lower half): write `0`, then the pending `1`, then another `1` after more doubling: bits `011`. In all, 13 bits for 5 symbols; the ideal is 4 × log2(9/2) + log2(9) = 11.85 bits.

**Decoding the first symbol of `2d`:** value = `00101101` = 45; `target = ((45 − 0 + 1) × 4 − 1) / 256 = 183 / 256 = 0` → the slice [0, 2) is `a`.

## 10. Sizes and speed, measured
**Sizes** (100,000-byte inputs, from the lab's output in section 7):
- **Text:** order-0 arithmetic 51,279 bytes, 272 above the static order-0 entropy (51,007; that is the price of learning the counts) and 53 below static Huffman (51,332, which also would need to send its table). **Order-1 gets 36,516:** the model matters far more than the coder. `Deflater` (34,490) still wins: it uses whole repeated words.
- **90% `a`, 10% `b`:** arithmetic 5,968 bytes (0.48 bits a symbol, the entropy is 5,856); static Huffman **12,500** (1 bit a symbol); `Deflater` 8,242. This is the case arithmetic coding exists for.
- **Text, then digits:** adaptive arithmetic **46,928**, better than the static entropy of the whole file (58,801): halving lets the counts forget the text and learn the digits. Static Huffman can't adapt (59,412).
- **Random bytes:** 100,993 (+1%: the cost of learning 256 equal counts); order-1 **120,240** (+20%: 256 tables each learning from scratch). Deflate stores it (100,041). A real format adds a "stored" fallback (practice B2 of Day 120).

**Model work** (loop turns in `low` and `find` for the 100,000-byte text): linear scan 8,842,319, Fenwick 348,371: **25.4× fewer**. The linear scan walks on average to the middle of 257 symbols twice per byte; the Fenwick tree takes about 9 steps each. (I counted loop turns instead of timing, so the output stays the same on every run.)

**Closeness to the ideal** (3,000 inputs): 20,023,143 bits written vs 20,019,948.2 ideal: **3,195 bits over in total, about 1.07 bits per input**, between 0.021 and 1.994 bits for each input, always inside my bound.

## 11. Extensibility: likely follow-ups
- **A byte-wise range coder:** keep `low` in 64 bits, output whole bytes when the top byte is settled, and handle carries (from memory, the LZMA style); faster, slightly less exact.
- **Binary models:** code each byte as 8 yes/no decisions with a 12-bit probability each, updated by shifting (from memory, LZMA and CABAC do this); no `find` search at all.
- **Higher orders and mixing:** order-2/3 contexts with an escape to lower orders (PPM), or mix several models' predictions (context mixing, from memory, PAQ); the coder doesn't change.
- **A static model:** count once, send the counts in a header, code with fixed counts; no learning cost but a header cost.
- **Combine with BWT + MTF (Day 119) or LZ77 (Day 97):** those turn data into skewed symbols; arithmetic coding then codes them near their entropy.

## 12. Common mistakes
1. `int` for `range × count`: silent overflow.
2. Forgetting `− 1` on `high` or the `+ 1 … − 1` in the decoder's target.
3. Forgetting pending bits, or writing them as the same bit.
4. A finish of one bit (or none): output that depends on what's read past the end.
5. A count that can reach 0 after halving.
6. A stale total after halving.
7. Updating the model before coding on one side.
8. Counts too large for the window (total must stay ≤ 2^16 here, so slices are never empty).
9. Signed bytes used as indices (`b & 0xFF`).
10. No EOF symbol and no length: the decoder doesn't know where to stop.
11. Testing only round trips: an inefficient coder can round-trip and still waste bits; compare with the ideal.

## 13. Every-corner checklist
- [ ] Empty input (only EOF): EOF has probability 1/257, so log2(257) = 8.006 bits + the finish = **10 bits** (checked on the box).
- [ ] One byte value repeated 30,000 times: counts halved many times; **317 bits** in all, about 0.01 bit a byte (checked on the box).
- [ ] All 256 values: no count reaches 0.
- [ ] A window straddling the middle for many symbols in a row (pending count grows).
- [ ] The value exactly on a slice edge (the `+1/−1` matter).
- [ ] Decoding reading 0s and 1s past the end.
- [ ] Linear and Fenwick models give the same bytes.
- [ ] Order-1: the first symbol uses context 0.
- [ ] Bits written ≥ the ideal, and ≤ ideal + 2 + a tiny per-symbol loss.

## 14. Interview questions with answers
1. **What is arithmetic coding in one sentence?** It codes the whole message as a number inside an interval that shrinks by each symbol's probability, so the total length is about the sum of `log2(1/p)`.
2. **Why can it beat Huffman?** Huffman spends a whole number of bits per symbol (at least 1); arithmetic coding spends fractions, so a 90% symbol costs 0.15 bits instead of 1.
3. **What are pending bits?** When the window straddles the middle inside [Q1, Q3), the next bit isn't known; we count it and later write it followed by opposite bits.
4. **How does the decoder pick the symbol?** It maps its value into the count scale (`target`) and finds the symbol whose cumulative slice contains it.
5. **Why integers, not floating point?** Both sides must get exactly the same interval; integers with fixed rounding rules are reproducible everywhere.
6. **How does an adaptive model work without sending a table?** Both sides start equal and update the same way after each symbol.
7. **Why halve the counts?** To keep the total within range (slices never empty) and to let old statistics fade.
8. **Where is arithmetic or range coding used?** (From memory) LZMA/7-Zip/xz, H.264/HEVC (CABAC), JPEG's arithmetic option, Zstandard's cousins (ANS).
9. **What decides the compression ratio?** The model; the coder loses only about 2 bits per message here.
10. **How do you test it?** Round trips (with any trailing bits), two models that must give the same bytes, a bound against the ideal code length, an independent implementation, and planted bugs.

## 15. Scenario-based questions
1. **"Decoding fails on 1 file in 10,000."** Suspect the edge cases: the `−1` on `high`, the decoder's target formula, the finish, or a count reaching 0. Re-run with an 8-bit coder and a fixed model to make edges common.
2. **"It's slow."** Profile the model, not the coder: replace the linear scan with a Fenwick tree (25× fewer steps here) or binary decisions.
3. **"Compression of our logs is poor."** Change the model (order-1 or higher, per-field contexts); the coder is already near-ideal.
4. **"The encoder writes gigabytes for a small input."** The interval collapsed (a missing pending case or a zero count); add an invariant check: `low ≤ high` after every symbol.
5. **"We need to start decoding in the middle of a file."** Reset the model and the coder at block boundaries (flush + new model per block) and keep an index of block offsets.

## 16. Quick revision
- Interval narrowing: `high = low + range × (low(s) + f(s)) / total − 1`, `low = low + range × low(s) / total`, 64-bit.
- Renormalise: lower half → 0; upper half → 1; middle quarter band → pending; then double.
- Pending bits come out as the **opposite** of the next written bit.
- Finish: pending + 1, then one bit; trailing bits don't matter.
- Decoder: `target = ((value − low + 1) × total − 1) / range`, find the symbol, narrow and renormalise the same way, update after.
- Model = all the compression: order-0 text 51,279 bytes, order-1 36,516; arithmetic beats Huffman most on skewed data (5,968 vs 12,500).
- Fenwick tree: 25.4× fewer model steps than a linear scan.
- Output ≈ ideal + about 1 bit per input on average (0.021 to 1.994).
