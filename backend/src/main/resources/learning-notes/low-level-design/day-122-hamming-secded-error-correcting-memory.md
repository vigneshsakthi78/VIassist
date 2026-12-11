# Day 122: Design a Hamming SECDED Error-Correcting Code for Memory Words, like ECC RAM (a cosmic ray or a weak cell can flip one bit of a memory word; **ECC memory** stores a few extra **check bits** with every word so it can **fix any one flipped bit and notice any two**: put the data bits in the positions that are not powers of two, make the **XOR of the positions of all 1 bits equal 0**, add one **overall parity** bit; when reading, the XOR of the positions of the 1 bits (the **syndrome**) *is* the position of a single flipped bit; then design the memory around it: a read path that corrects, a **patrol scrubber** that writes fixes back before a second flip arrives, and **interleaving** so a burst of flips is spread over many words)

**Goal:**
- Design an encoder and decoder for any word size k (1 to 64 data bits): r parity bits at positions 1, 2, 4, 8, …, the smallest r with 2^r ≥ k + r + 1, an overall parity bit at position 0; the decoder answers **OK**, **CORRECTED (position)** or **DETECTED** (uncorrectable).
- Build the classes around it: the `Secded` code, an `EccMemory` with a read path and a **scrubber**, and an **interleaver** for bursts.
- Get every corner right: a flip of the overall bit itself (syndrome 0, parity odd), a syndrome that points **past the end** of a shortened code, a decoder that must not change its input, the 72-bit word that doesn't fit in one `long`.
- Know the limits: **three** flips are usually turned into a wrong answer that looks fixed; know when scrubbing and interleaving help.
- Ready for: "How does ECC memory fix a bit?", "Why 72 bits for 64?", "What is a syndrome?", "Why one more parity bit for double-error detection?", "What does memory scrubbing do?", "How do you handle burst errors?".

**Run:** `javac HamLab.java && java HamLab` on JDK 21 (about 17 s: two traces with an (8,4) code, the overhead table, every check, the bursts, the ECC memory simulation, then 10 planted bugs). `java HamLab FILE` also writes the dump for `xcheck.py`.

**How this was verified, honestly:**
- `HamLab` ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. It printed the same output on 6 runs (md5 `c4421a48`), and the pasted output is a 7th.
- **Checks inside the lab** (4,682,630 decodes in all):
  - **Every case, small codes:** for k = 1, 4, 8 and 11, every data value; for each, the clean word must decode **OK**, **every** single flip must be **CORRECTED** at the right position with the right data, and **every** pair of flips must be **DETECTED**. The decoder must never change the word it was given.
  - **Random words, big codes:** 600 data values each for k = 16, 26, 32, 57 and 64 (3,000 in all, including all-0s and all-1s), again with **every** single flip and **every** pair of flips (for k = 64 that is 72 singles and 2,556 pairs per value).
  - **Three flips:** 50 random triples per value (150,000): a triple must never look clean (OK), and a "corrected" position must never be past the end of the word.
  - **Bursts:** 8 interleaved (72,64) words; every burst length 1 to 17 at every start: lengths ≤ 8 must all be corrected, lengths ≤ 16 must never be silently wrong. Plus bursts inside one word without interleaving.
  - **ECC memory:** 4,096 words for 2,000 simulated hours, with and without a daily scrub; after every scrub every word must be clean, and with the daily scrub there must be no silent corruption.
  - **10 planted bugs** must each make a check fail.
- **Checked by a separate program:** `xcheck.py` (Python 3) rebuilds the code as a **parity-check matrix H** (one row per parity bit plus a row of all 1s), encodes by making each row's sum even, and decodes by computing `H · w mod 2` and searching for the **column equal to the syndrome**. It re-encodes and re-decodes 30,000 dumped cases (k = 16 to 64, 0 to 3 flips): **0 differ**. With its overall bit forced to 0 it reports 14,530 differences, so it can fail.
- What I say about real hardware (72-bit ECC DIMMs, chipkill, DDR5's on-die ECC, how often bits flip, Richard Hamming's 1950 paper, flash and disks using stronger codes) is **from memory**, not checked on the box.
- **The exact rules here are my own choice** (which position holds which data bit, overall parity at position 0, even parity). Real memory controllers use the same idea but often a different matrix (from memory, Hsiao codes, which balance the rows for faster hardware); their check bits differ from mine.
- **What I changed after a run, disclosed:**
  - **My first speed comparison was unfair:** it compared the syndrome loop turns of **all** 4.7 million decodes (58,012,536) with the position-by-position loop on only 600 clean words (42,600), so the "fast" method looked 1,000× slower. I now count both on the same 600 clean k = 64 words: 21,680 vs 42,600.
  - **Honest weak spots:** `NO_RANGE_CHECK` is caught only by the three-flip check (1,800 failed checks): one or two flips can never make a syndrome past the end. `SYNDROME_LOW_WORD_ONLY` (forgetting the second `long`) shows only for k = 64, the one code longer than 64 bits. `INTERLEAVE_ROW_MAJOR` and `SCRUB_NO_WRITEBACK` are caught only by their own checks (21 and 84 failures): the code itself is fine, the system around it is wrong.

**What you'll be able to do after this:**
- Encode and decode a Hamming SECDED word by hand, and find a flipped bit with one XOR.
- Explain why the overall parity bit turns "fix 1" into "fix 1, detect 2", and why 3 flips fool it.
- Design an ECC memory with a read path, counters, a scrubber and interleaving, and test it with planted bugs.

---

## 1. Words you need today
- **Bit flip (soft error):** a stored 0 becomes 1 or a 1 becomes 0 without anyone writing it: a particle from space, a weak or worn cell, electrical noise. The cell isn't broken; rewriting fixes it.
- **Codeword:** the data bits plus the check bits, stored together. Here: positions 0 to n.
- **Parity bit:** a bit chosen so that a group of bits has an **even** number of 1s. One flip in the group makes it odd.
- **Hamming code:** parity bit 2^j covers every position whose number has bit j set (bit 1 covers 1, 3, 5, 7…; bit 2 covers 2, 3, 6, 7…; bit 4 covers 4–7, 12–15…). Every position is covered by a **different set** of parity bits: the set *is* its number in binary.
- **Syndrome:** the XOR of the positions of all 1 bits. For a correct codeword it is 0; after one flip at position p it becomes **p**. ("Syndrome" is a doctor's word: the pattern of symptoms that names the illness.)
- **Overall parity bit:** position 0, making the whole word even. One flip (or three) makes it odd; two flips keep it even.
- **SEC / SECDED:** single error correction / single error correction **and** double error detection. Hamming alone is SEC; with the overall bit it is SECDED.
- **Hamming distance:** the number of positions where two words differ. SECDED codewords differ in at least **4** positions: 1 flip is closer to the original (fix it), 2 flips are halfway (only notice), 3 flips are closer to a *different* codeword (fooled).
- **CE / UE / SDC:** corrected error, uncorrectable (detected) error, **silent data corruption** (wrong data that looks fine: the worst kind).
- **Scrubbing:** reading every word in the background and writing back the corrected value, so single flips don't pile up into doubles.
- **Interleaving:** sending bit 0 of 8 words, then bit 1 of 8 words, and so on, so a run of neighbouring flips (a **burst**) lands in different words.
- **Shortened code:** a code with fewer data bits than the parity bits could cover (k = 64 uses positions 1–71, but 7 parity bits can name positions up to 127). A syndrome of 72–127 can't be a real position.

## 2. Requirements
**Functional:**
- `encode(data)` → codeword; `decode(word)` → `OK` + data, `CORRECTED` + position + data, or `DETECTED`.
- Any k from 1 to 64; r chosen automatically.
- `EccMemory`: `write(address, data)`, `read(address)` (corrects the returned value), `scrub()` (corrects and writes back), counters for CE, UE and scrub fixes.
- An interleaver that spreads `depth` codewords column by column.

**Non-functional:**
- Correct **every** single flip and detect **every** double flip, for every data value, including flips of the check bits.
- Never return wrong data silently for 1 or 2 flips; never claim a position outside the word.
- Overhead about 12.5% for 64-bit words (72 bits stored).
- `decode` is pure: it doesn't change its input.

**Out of scope:** chipkill / symbol codes that survive a whole memory chip failing, BCH and Reed–Solomon codes (many errors per word, used in flash, disks and QR codes; from memory), the hardware XOR trees, and what the operating system does on an uncorrectable error.

## 3. Entities and responsibilities
| Class / method | Job |
|---|---|
| `Secded` | k, r, n and `dataPos`; `encode`, `syndrome`, `extract`, `decode` |
| `Status`, `Result` | `OK` / `CORRECTED` / `DETECTED`, the position and the data |
| `get`, `flip`, `ones` | bits of a 128-bit word kept in two `long`s |
| `syndromeByPositions` | the slow, obvious syndrome (one loop turn per position), to compare |
| `streamIndex` | where bit `col` of word `row` goes in an interleaved stream |
| `EccMemory` | the cells, `write`, `read`, `hit` (a flip), `scrub`, counters |
| `checkAll` | every check: exhaustive small codes, random big codes, triples, bursts, the memory simulation |

## 4. The flow
**Encode k data bits:**
1. Put data bit i at `dataPos[i]` (positions 3, 5, 6, 7, 9, 10, … : every position that is not a power of two).
2. `s` = XOR of the positions of the data 1 bits.
3. For every bit j set in s, set parity bit `2^j`. Now the XOR of all 1-bit positions is 0 (each parity bit cancels its own bit of s).
4. Count all 1s; if odd, set bit 0. Now the word is even.

**Decode:**
1. `s` = XOR of the positions of the 1 bits; `par` = number of 1s mod 2.
2. `s = 0`, `par = 0` → **OK**.
3. `par = 1` → an odd number of flips; assume one at position s (s = 0 means bit 0 itself). If `s > n` → **DETECTED** (no such position). Else flip it → **CORRECTED**.
4. `par = 0`, `s ≠ 0` → an even number of flips, at least 2 → **DETECTED**.
5. Read the data bits back from `dataPos`.

**Memory:** `read` decodes a copy (the cell keeps its error); every 24 hours `scrub` decodes every cell and writes back corrected words; an uncorrectable word is counted, and the page is reloaded from disk (in the simulation: rewritten from the truth).

## 5. APIs
```java
HamLab.Secded c = new HamLab.Secded(64);              // r = 7, positions 0..71: the 72-bit ECC word
long[] w = c.encode(0xCAFEBABEL);                     // two longs: positions 0..63 and 64..127
HamLab.Result r = c.decode(w);                        // Result[status=OK, pos=-1, data=3405691582]
HamLab.EccMemory m = new HamLab.EccMemory(c, 4096);   // m.write(a, d); m.read(a); m.scrub(truth)
```

## 6. The key design decisions
- **Data in the non-power-of-two positions, parity at the powers of two:** each parity bit then sits alone in its own group, so it can be set without disturbing the others, and the syndrome reads out the flipped position in binary with no table. Getting the parity positions wrong (`PARITY_SHIFTED`) breaks 246,351 checks.
- **The overall parity bit:** without it, two flips at p and q give syndrome p XOR q, which looks like one flip at a third position: the "fix" adds a **third** wrong bit (`NO_OVERALL_CHECK`: 3,476,558 failed checks). With it, the parity says "odd = one flip, even = two".
- **The overall bit must be set last:** it must count the parity bits too. Computing it before them (`OVERALL_BEFORE_PARITY`) gives clean words with odd parity: the decoder "corrects" bit 0 on a perfect word (1,845,568 failed checks).
- **"Detected" is an answer, not a failure:** for two flips the code can't know which two; returning `OK` (`DOUBLE_REPORTED_OK`) turns a crash you can see into silent corruption you can't.
- **The range check:** a 72-bit word uses positions 0–71, but a syndrome can be up to 127. Three flips can produce one of those; without the check (`NO_RANGE_CHECK`) the decoder "corrects" a bit that doesn't exist and reports success.
- **`decode` works on a copy:** the read path must not secretly repair the cell (that is the scrubber's job, with a write you can count). Decoding in place (`DECODE_IN_PLACE`) changes the caller's array: 343,818 failed checks.
- **Two `long`s for 72 bits:** `p >> 6` picks the `long`, `p & 63` the bit. Scanning only the first one (`SYNDROME_LOW_WORD_ONLY`) loses positions 64–71.
- **The scrubber writes back:** reading alone fixes only the copy; the cell keeps its flip and the next flip makes it uncorrectable (`SCRUB_NO_WRITEBACK`).
- **Interleave column by column:** `stream index = col × depth + row`. Row by row (`INTERLEAVE_ROW_MAJOR`) puts neighbouring stream bits in the same word, and a 2-bit burst is already uncorrectable.

## 7. The full program
```java
import java.io.*; import java.nio.file.*; import java.util.*;

// Day 122: a Hamming SECDED code (single error correction, double error detection) for memory words, like ECC RAM.
// java HamLab        -> traces, overhead, every check, the ECC memory simulation, 10 planted bugs
// java HamLab FILE   -> also writes the dump for xcheck.py
public class HamLab {
    static String bug = "";                                   // the planted bug being tried ("" = the correct program)
    static boolean is(String b) { return bug.equals(b); }

    enum Status { OK, CORRECTED, DETECTED }
    record Result(Status status, int pos, long data) {}      // pos = the corrected position, -1 if none

    // ---------- the code: k data bits -> n + 1 code bits (positions 0..n), at most 128 bits, kept in two longs ----------
    static final class Secded {
        final int k, r, n; final int[] dataPos;               // dataPos[i] = the position of data bit i
        long syndromeSteps;                                   // loop turns spent computing syndromes (to compare two methods)
        Secded(int k) {
            this.k = k; int r = 0; while ((1 << r) < k + r + 1) r++;   // enough parity bits to name every position + "no error"
            this.r = r; this.n = k + r; dataPos = new int[k];
            int i = 0; for (int p = 1; p <= n; p++) if ((p & (p - 1)) != 0) dataPos[i++] = p;   // skip powers of two
        }
        static boolean get(long[] w, int p) { return (w[p >> 6] >>> (p & 63) & 1) != 0; }
        static void flip(long[] w, int p) { w[p >> 6] ^= 1L << (p & 63); }
        static int ones(long[] w) { return Long.bitCount(w[0]) + Long.bitCount(w[1]); }
        static void overall(long[] w) { if ((ones(w) & 1) == 1) flip(w, 0); }   // make the whole word even

        long[] encode(long d) {
            long[] w = new long[2]; int s = 0;
            for (int i = 0; i < k; i++) if ((d >>> i & 1) != 0) { flip(w, dataPos[i]); s ^= dataPos[i]; }
            if (is("OVERALL_BEFORE_PARITY")) overall(w);
            for (int j = 0; j < r; j++) if ((s >> j & 1) != 0) flip(w, is("PARITY_SHIFTED") ? Math.min(n, 1 << (j + 1)) : 1 << j);   // now the syndrome is 0
            if (!is("OVERALL_BEFORE_PARITY")) overall(w);
            return w;
        }
        int syndrome(long[] w) {                              // XOR of the positions of all 1 bits (position 0 adds nothing)
            int s = 0;
            for (int h = 0; h < (is("SYNDROME_LOW_WORD_ONLY") ? 1 : 2); h++)
                for (long x = w[h]; x != 0; x &= x - 1) { s ^= (h << 6) + Long.numberOfTrailingZeros(x); syndromeSteps++; }
            return s;
        }
        int syndromeByPositions(long[] w) { int s = 0; for (int p = 1; p <= n; p++) { syndromeSteps++; if (get(w, p)) s ^= p; } return s; }
        long extract(long[] w) { long d = 0; for (int i = 0; i < k; i++) if (get(w, dataPos[i])) d |= 1L << i; return d; }
        Result decode(long[] in) {
            long[] w = is("DECODE_IN_PLACE") ? in : in.clone();
            int s = syndrome(w), par = ones(w) & 1;
            if (s == 0 && par == 0) return new Result(Status.OK, -1, extract(w));
            if (par == 1 || is("NO_OVERALL_CHECK")) {         // an odd number of flips: assume one, at position s
                if (s > n && !is("NO_RANGE_CHECK")) return new Result(Status.DETECTED, -1, 0);
                int fix = is("CORRECT_OFF_BY_ONE") && s > 0 ? s - 1 : s;
                if (fix < 128) flip(w, fix);
                return new Result(Status.CORRECTED, s, extract(w));
            }
            if (is("DOUBLE_REPORTED_OK")) return new Result(Status.OK, -1, extract(w));
            return new Result(Status.DETECTED, -1, 0);        // even number of flips, not zero: two (or more) errors
        }
    }

    static String bits(long[] w, int n) { StringBuilder b = new StringBuilder(); for (int p = 0; p <= n; p++) b.append(Secded.get(w, p) ? '1' : '0'); return b.toString(); }
    static long mask(int k) { return k == 64 ? -1L : (1L << k) - 1; }

    // ---------- interleaving: depth codewords sent column by column, so a burst hits each word at most ceil(len/depth) times ----------
    static int streamIndex(int row, int col, int depth, int width) { return is("INTERLEAVE_ROW_MAJOR") ? row * width + col : col * depth + row; }

    // ---------- an ECC memory with an optional patrol scrubber ----------
    static final class EccMemory {
        final Secded code; final long[][] cell; long ce, ue, sdc, scrubFixed, scrubUe;
        EccMemory(Secded code, int words) { this.code = code; cell = new long[words][]; for (int a = 0; a < words; a++) cell[a] = code.encode(0); }
        void write(int a, long d) { cell[a] = code.encode(d); }
        Result read(int a) { return code.decode(cell[a]); }    // corrects the copy it returns; the cell keeps its error
        void hit(int a, int bit) { Secded.flip(cell[a], bit); }  // a cosmic-ray flip
        void scrub(long[] truth) {                            // read every word; write back corrected ones
            for (int a = 0; a < cell.length; a++) {
                Result x = code.decode(cell[a]);
                if (x.status() == Status.CORRECTED) { scrubFixed++; if (!is("SCRUB_NO_WRITEBACK")) cell[a] = code.encode(x.data()); }
                else if (x.status() == Status.DETECTED) { scrubUe++; cell[a] = code.encode(truth[a]); }   // the page is reloaded from disk
            }
        }
    }

    // ---------- the checks ----------
    static long fails;                                        // failed checks (any check)
    static String firstFail = "";
    static void fail(String what) { if (fails++ == 0) firstFail = what; }
    static long decodes;

    static void expect(Secded c, long[] w, Status st, int pos, long data, String what) {
        long[] before = w.clone(); Result x = c.decode(w); decodes++;
        if (!Arrays.equals(before, w)) { fail(what + ": decode changed its input"); return; }
        if (x.status() != st || x.pos() != pos || (st != Status.DETECTED && x.data() != data)) fail(what + " k=" + c.k + " got " + x);
    }
    static void allSinglesAndDoubles(Secded c, long d) {
        long[] w = c.encode(d);
        if (c.syndrome(w) != 0 || (Secded.ones(w) & 1) != 0 || c.extract(w) != d) fail("encode k=" + c.k);
        expect(c, w, Status.OK, -1, d, "clean");
        for (int p = 0; p <= c.n; p++) {
            Secded.flip(w, p); expect(c, w, Status.CORRECTED, p, d, "single " + p);
            for (int q = p + 1; q <= c.n; q++) { Secded.flip(w, q); expect(c, w, Status.DETECTED, -1, 0, "double " + p + "," + q); Secded.flip(w, q); }
            Secded.flip(w, p);
        }
    }

    static long[] tripleStats(Secded c, Random rnd, long d, int tries) {   // {OK, corrected to the right data, wrong data, detected, pos > n}
        long[] st = new long[5]; long[] w = c.encode(d);
        for (int t = 0; t < tries; t++) {
            int a = rnd.nextInt(c.n + 1), b, e; do b = rnd.nextInt(c.n + 1); while (b == a); do e = rnd.nextInt(c.n + 1); while (e == a || e == b);
            Secded.flip(w, a); Secded.flip(w, b); Secded.flip(w, e);
            Result x = c.decode(w); decodes++;
            if (x.status() == Status.OK) st[0]++; else if (x.status() == Status.DETECTED) st[3]++; else if (x.data() == d) st[1]++; else st[2]++;
            if (x.status() == Status.CORRECTED && x.pos() > c.n) st[4]++;
            Secded.flip(w, a); Secded.flip(w, b); Secded.flip(w, e);
        }
        if (st[0] > 0) fail("a triple error looked clean k=" + c.k);
        if (st[4] > 0) fail("corrected a position past the end k=" + c.k);
        return st;
    }

    static long[] bursts(Secded c, Random rnd, int depth, int blocks, int maxLen) {   // per burst length: rows {silent wrong, detected}
        int width = c.n + 1, len = depth * width; long[] silent = new long[maxLen + 1], det = new long[maxLen + 1];
        for (int b = 0; b < blocks; b++) {
            long[] data = new long[depth]; boolean[] stream = new boolean[len];
            for (int row = 0; row < depth; row++) {
                data[row] = rnd.nextLong() & mask(c.k); long[] w = c.encode(data[row]);
                for (int col = 0; col < width; col++) stream[streamIndex(row, col, depth, width)] = Secded.get(w, col);
            }
            for (int L = 1; L <= maxLen; L++)
                for (int start = 0; start + L <= len; start++) {
                    for (int t = start; t < start + L; t++) stream[t] = !stream[t];
                    for (int row = 0; row < depth; row++) {
                        long[] w = new long[2];
                        for (int col = 0; col < width; col++) if (stream[streamIndex(row, col, depth, width)]) Secded.flip(w, col);
                        Result x = c.decode(w); decodes++;
                        if (x.status() == Status.DETECTED) det[L]++; else if (x.data() != data[row]) silent[L]++;
                    }
                    for (int t = start; t < start + L; t++) stream[t] = !stream[t];
                }
        }
        for (int L = 1; L <= maxLen; L++) {
            if (L <= depth && (det[L] > 0 || silent[L] > 0)) fail("burst " + L + " not corrected");
            if (L <= 2 * depth && silent[L] > 0) fail("burst " + L + " silently wrong");
        }
        long[] out = new long[2 * maxLen + 2]; System.arraycopy(silent, 0, out, 0, maxLen + 1); System.arraycopy(det, 0, out, maxLen + 1, maxLen + 1); return out;
    }

    static long[] memorySim(int scrubEvery, long seed) {      // {reads, ce, ue at read, sdc, scrub fixed, scrub ue, dirty words at end}
        Secded c = new Secded(64); int words = 4096; EccMemory m = new EccMemory(c, words); long[] truth = new long[words];
        Random rnd = new Random(seed); long reads = 0;
        for (int hour = 1; hour <= 2000; hour++) {
            for (int f = 0; f < 4; f++) m.hit(rnd.nextInt(words), rnd.nextInt(c.n + 1));
            for (int t = 0; t < 64; t++) { int a = rnd.nextInt(words); truth[a] = rnd.nextLong(); m.write(a, truth[a]); }
            for (int t = 0; t < 256; t++) {
                int a = rnd.nextInt(words); Result x = m.read(a); reads++;
                if (x.status() == Status.DETECTED) { m.ue++; m.write(a, truth[a]); }      // the program crashes; the page is reloaded
                else if (x.data() != truth[a]) m.sdc++;                                   // silent data corruption
                else if (x.status() == Status.CORRECTED) m.ce++;
            }
            if (scrubEvery > 0 && hour % scrubEvery == 0) {
                m.scrub(truth);
                for (int a = 0; a < words; a++) if (c.syndrome(m.cell[a]) != 0 || (Secded.ones(m.cell[a]) & 1) != 0) { fail("dirty word after scrub"); break; }
            }
        }
        long dirty = 0; for (int a = 0; a < words; a++) if (c.decode(m.cell[a]).status() != Status.OK) dirty++;
        return new long[]{reads, m.ce, m.ue, m.sdc, m.scrubFixed, m.scrubUe, dirty};
    }

    static final int[] RANDOM_K = {16, 26, 32, 57, 64};
    static long[] t3 = new long[5]; static long[] burstOut, simNo, simDay; static long stepsTz, stepsPos;
    static StringBuilder dump;

    static void checkAll(boolean print) {
        fails = 0; firstFail = ""; decodes = 0; t3 = new long[5]; stepsTz = 0;
        for (int k : new int[]{1, 4, 8, 11}) { Secded c = new Secded(k); for (long d = 0; d < (1L << k); d++) allSinglesAndDoubles(c, d); }
        Random rnd = new Random(12201);
        for (int k : RANDOM_K) {
            Secded c = new Secded(k); Secded c2 = new Secded(k);
            for (int i = 0; i < 600; i++) {
                long d = i == 0 ? 0 : i == 1 ? mask(k) : rnd.nextLong() & mask(k);
                allSinglesAndDoubles(c, d);
                long[] w = c.encode(d);
                if (k == 64) { long before = c.syndromeSteps; c.syndrome(w); stepsTz += c.syndromeSteps - before; c2.syndromeByPositions(w); }
                long[] s = tripleStats(c, rnd, d, 50); for (int j = 0; j < 5; j++) t3[j] += s[j];
                if (dump != null) {
                    for (int t = 0; t < 10; t++) {
                        int nf = t < 1 ? 0 : t < 4 ? 1 : t < 7 ? 2 : 3; long[] x = w.clone(); TreeSet<Integer> fl = new TreeSet<>();
                        while (fl.size() < nf) fl.add(rnd.nextInt(c.n + 1));
                        for (int p : fl) Secded.flip(x, p);
                        Result res = c.decode(x);
                        dump.append(k).append(' ').append(Long.toHexString(d)).append(' ').append(Long.toHexString(w[1])).append(':').append(Long.toHexString(w[0])).append(' ')
                            .append(fl.isEmpty() ? "-" : String.join(",", fl.stream().map(String::valueOf).toList())).append(' ')
                            .append(res.status()).append(' ').append(res.pos()).append(' ').append(Long.toHexString(res.data())).append('\n');
                    }
                }
            }
            if (k == 64) stepsPos = c2.syndromeSteps;
        }
        burstOut = bursts(new Secded(64), new Random(12202), 8, 6, 17);
        long[] plain = bursts1(new Secded(64), new Random(12203));
        simNo = memorySim(0, 12204); simDay = memorySim(24, 12204);
        if (simDay[3] > 0) fail("silent corruption with a daily scrub");
        if (print) {
            System.out.printf("decodes checked: %,d; failed checks: %d%n", decodes, fails);
            System.out.printf("triple errors (k = 16..64, %,d tries): looked clean %d, corrected to the right data %d, wrong data returned %,d, detected %,d, position past the end %d%n",
                    t3[0] + t3[1] + t3[2] + t3[3], t3[0], t3[1], t3[2], t3[3], t3[4]);
            System.out.printf("syndrome loop turns for k = 64 (600 clean words): one per 1 bit %,d vs one per position %,d%n", stepsTz, stepsPos);
            System.out.println("bursts on 8 interleaved (72,64) words, 6 blocks, every start: length -> rows detected / rows silently wrong");
            StringBuilder b = new StringBuilder();
            for (int L = 1; L <= 17; L++) b.append(String.format("  %d -> %,d / %,d%s", L, burstOut[18 + L], burstOut[L], L % 6 == 0 ? "\n" : ""));
            System.out.println(b.toString().stripTrailing());
            System.out.printf("the same bursts without interleaving (one 72-bit word): length 1 corrected %d of %d, length 2 detected %d of %d, length 3 silently wrong %d of %d, length 4 silently wrong %d of %d%n",
                    plain[0], plain[1], plain[2], plain[3], plain[4], plain[5], plain[6], plain[7]);
            String[] names = {"reads", "corrected at read", "uncorrectable at read", "silent corruption", "scrub fixed", "scrub uncorrectable", "words with an error at the end"};
            System.out.println("ECC memory, 4,096 words x 2,000 hours, 4 flips/hour, 64 writes and 256 reads/hour:");
            for (int i = 0; i < names.length; i++) System.out.printf("  %-31s no scrub %,8d | scrub every 24 h %,8d%n", names[i], simNo[i], simDay[i]);
        }
    }
    static long[] bursts1(Secded c, Random rnd) {             // a burst inside one word: {L1 corrected, L1 total, L2 detected, L2 total, L3 wrong, L3 total, L4 wrong, L4 total}
        long[] o = new long[8];
        for (int i = 0; i < 200; i++) {
            long d = rnd.nextLong(); long[] w = c.encode(d);
            for (int L = 1; L <= 4; L++) for (int s = 0; s + L <= c.n + 1; s++) {
                long[] x = w.clone(); for (int p = s; p < s + L; p++) Secded.flip(x, p);
                Result r = c.decode(x); int j = 2 * (L - 1); o[j + 1]++;
                if (L == 1 && r.status() == Status.CORRECTED && r.data() == d) o[j]++;
                if (L == 2 && r.status() == Status.DETECTED) o[j]++;
                if (L >= 3 && r.status() != Status.DETECTED && r.data() != d) o[j]++;
            }
        }
        if (o[0] != o[1] || o[2] != o[3]) fail("plain burst 1 or 2");
        return o;
    }

    static void trace() {
        Secded c = new Secded(4);
        System.out.println("=== (8,4): data 11 = bits d0..d3 = 1,1,0,1 at positions 3,5,6,7 ===");
        long[] w = c.encode(11);
        System.out.println("positions 01234567, parity at 1,2,4, overall at 0");
        System.out.println("codeword  " + bits(w, c.n) + "  (syndrome of the data bits 3^5^7 = " + (3 ^ 5 ^ 7) + ", so parity bit 1 is set; four 1s, so bit 0 stays 0)");
        int[][] cases = {{5}, {0}, {2, 6}, {1, 2, 4}, {3, 5, 6}};
        for (int[] f : cases) {
            long[] x = w.clone(); for (int p : f) Secded.flip(x, p);
            Result r = c.decode(x);
            System.out.printf("flip %-7s -> %s  syndrome %d, overall parity %d -> %s pos %d data %d%n", Arrays.toString(f), bits(x, c.n), c.syndrome(x), Secded.ones(x) & 1, r.status(), r.pos(), r.data());
        }
        System.out.println("=== overhead: k data bits -> r parity bits + 1 overall bit ===");
        for (int k : new int[]{4, 8, 11, 16, 26, 32, 57, 64, 120}) { Secded s = new Secded(k); System.out.printf("k=%3d r=%d word=%3d bits overhead %5.1f%%%n", k, s.r, s.n + 1, 100.0 * (s.r + 1) / k); }
    }

    public static void main(String[] a) throws IOException {
        trace();
        if (a.length > 0) dump = new StringBuilder();
        checkAll(true);
        if (a.length > 0) Files.writeString(Path.of(a[0]), dump);
        dump = null;
        String[] bugs = {"NO_OVERALL_CHECK", "OVERALL_BEFORE_PARITY", "PARITY_SHIFTED", "CORRECT_OFF_BY_ONE", "DOUBLE_REPORTED_OK",
                "NO_RANGE_CHECK", "DECODE_IN_PLACE", "SYNDROME_LOW_WORD_ONLY", "INTERLEAVE_ROW_MAJOR", "SCRUB_NO_WRITEBACK"};
        int caught = 0;
        for (String b : bugs) {
            bug = b; try { checkAll(false); } catch (RuntimeException e) { fail("threw " + e.getClass().getSimpleName()); }
            bug = ""; if (fails > 0) caught++;
            System.out.printf("bug %-23s failed checks %,9d  first: %s%n", b, fails, firstFail);
        }
        System.out.println("planted bugs caught: " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
=== (8,4): data 11 = bits d0..d3 = 1,1,0,1 at positions 3,5,6,7 ===
positions 01234567, parity at 1,2,4, overall at 0
codeword  01010101  (syndrome of the data bits 3^5^7 = 1, so parity bit 1 is set; four 1s, so bit 0 stays 0)
flip [5]     -> 01010001  syndrome 5, overall parity 1 -> CORRECTED pos 5 data 11
flip [0]     -> 11010101  syndrome 0, overall parity 1 -> CORRECTED pos 0 data 11
flip [2, 6]  -> 01110111  syndrome 4, overall parity 0 -> DETECTED pos -1 data 0
flip [1, 2, 4] -> 00111101  syndrome 7, overall parity 1 -> CORRECTED pos 7 data 3
flip [3, 5, 6] -> 01000011  syndrome 0, overall parity 1 -> CORRECTED pos 0 data 12
=== overhead: k data bits -> r parity bits + 1 overall bit ===
k=  4 r=3 word=  8 bits overhead 100.0%
k=  8 r=4 word= 13 bits overhead  62.5%
k= 11 r=4 word= 16 bits overhead  45.5%
k= 16 r=5 word= 22 bits overhead  37.5%
k= 26 r=5 word= 32 bits overhead  23.1%
k= 32 r=6 word= 39 bits overhead  21.9%
k= 57 r=6 word= 64 bits overhead  12.3%
k= 64 r=7 word= 72 bits overhead  12.5%
k=120 r=7 word=128 bits overhead   6.7%
decodes checked: 4,682,630; failed checks: 0
triple errors (k = 16..64, 150,000 tries): looked clean 0, corrected to the right data 0, wrong data returned 124,017, detected 25,983, position past the end 0
syndrome loop turns for k = 64 (600 clean words): one per 1 bit 21,680 vs one per position 42,600
bursts on 8 interleaved (72,64) words, 6 blocks, every start: length -> rows detected / rows silently wrong
  1 -> 0 / 0  2 -> 0 / 0  3 -> 0 / 0  4 -> 0 / 0  5 -> 0 / 0  6 -> 0 / 0
  7 -> 0 / 0  8 -> 0 / 0  9 -> 3,408 / 0  10 -> 6,804 / 0  11 -> 10,188 / 0  12 -> 13,560 / 0
  13 -> 16,920 / 0  14 -> 20,268 / 0  15 -> 23,604 / 0  16 -> 26,928 / 0  17 -> 23,520 / 3,360
the same bursts without interleaving (one 72-bit word): length 1 corrected 14400 of 14400, length 2 detected 14200 of 14200, length 3 silently wrong 14000 of 14000, length 4 silently wrong 7000 of 13800
ECC memory, 4,096 words x 2,000 hours, 4 flips/hour, 64 writes and 256 reads/hour:
  reads                           no scrub  512,000 | scrub every 24 h  512,000
  corrected at read               no scrub   27,931 | scrub every 24 h    5,419
  uncorrectable at read           no scrub      343 | scrub every 24 h       34
  silent corruption               no scrub       19 | scrub every 24 h        0
  scrub fixed                     no scrub        0 | scrub every 24 h    6,460
  scrub uncorrectable             no scrub        0 | scrub every 24 h       47
  words with an error at the end  no scrub      226 | scrub every 24 h       27
bug NO_OVERALL_CHECK        failed checks 3,476,558  first: double 0,1 k=1 got Result[status=CORRECTED, pos=1, data=0]
bug OVERALL_BEFORE_PARITY   failed checks 1,845,568  first: encode k=4
bug PARITY_SHIFTED          failed checks   246,351  first: encode k=1
bug CORRECT_OFF_BY_ONE      failed checks   157,691  first: single 3 k=1 got Result[status=CORRECTED, pos=3, data=1]
bug DOUBLE_REPORTED_OK      failed checks 3,890,276  first: double 0,1 k=1 got Result[status=OK, pos=-1, data=0]
bug NO_RANGE_CHECK          failed checks     1,800  first: corrected a position past the end k=16
bug DECODE_IN_PLACE         failed checks   343,818  first: single 0: decode changed its input
bug SYNDROME_LOW_WORD_ONLY  failed checks    62,279  first: double 0,64 k=64 got Result[status=OK, pos=-1, data=0]
bug INTERLEAVE_ROW_MAJOR    failed checks        21  first: burst 2 not corrected
bug SCRUB_NO_WRITEBACK      failed checks        84  first: dirty word after scrub
planted bugs caught: 10 of 10
```

**The independent Python check** (run on the dump of the same inputs):

```python
# Independent check for Day 122: re-encode and re-decode every dumped case with a parity-check matrix H (lists of 0/1, no XOR-of-positions trick)
import sys
def build(k):
    r = 0
    while 2 ** r < k + r + 1: r += 1
    n = k + r
    H = [[(p >> j) & 1 for p in range(n + 1)] for j in range(r)] + [[1] * (n + 1)]   # row j: positions with bit j; last row: all bits
    data_pos = [p for p in range(1, n + 1) if p & (p - 1)]
    return r, n, H, data_pos
def encode(k, d, bug=False):
    r, n, H, dp = build(k); w = [0] * (n + 1)
    for i, p in enumerate(dp): w[p] = (d >> i) & 1
    for j in range(r): w[2 ** j] = sum(w[p] for p in range(1, n + 1) if H[j][p] and p != 2 ** j) % 2   # each parity row even
    w[0] = sum(w[1:]) % 2 if not bug else 0
    return w
def decode(k, w):
    r, n, H, dp = build(k)
    syn = [sum(h * x for h, x in zip(row, w)) % 2 for row in H]           # H . w mod 2
    if not any(syn): status, pos = 'OK', -1
    elif syn[-1] == 1:
        cols = [p for p in range(n + 1) if [H[j][p] for j in range(r + 1)] == syn]   # the column equal to the syndrome
        if not cols: return 'DETECTED', -1, 0
        pos = cols[0]; w = w[:]; w[pos] ^= 1; status = 'CORRECTED'
    else: return 'DETECTED', -1, 0
    return status, pos, sum(w[p] << i for i, p in enumerate(dp))
def hexword(w): v = sum(b << p for p, b in enumerate(w)); return f'{v >> 64:x}:{v & (2 ** 64 - 1):x}'
bug = len(sys.argv) > 2
lines = open(sys.argv[1]).read().split('\n')[:-1]; bad = 0; kinds = {}
for ln in lines:
    k, d, cw, fl, st, pos, out = ln.split(); k = int(k); d = int(d, 16)
    w = encode(k, d, bug)
    if hexword(w) != cw: bad += 1; continue
    for p in ([] if fl == '-' else map(int, fl.split(','))): w[p] ^= 1
    got = decode(k, w); kinds[got[0]] = kinds.get(got[0], 0) + 1
    if got != (st, int(pos), int(out, 16)): bad += 1
print(f'{len(lines):,} cases (k = 16, 26, 32, 57, 64; 0-3 flips): {bad} differ;', ', '.join(f'{a} {b:,}' for a, b in sorted(kinds.items())))
```

Real output:

```text
30,000 cases (k = 16, 26, 32, 57, 64; 0-3 flips): 0 differ; CORRECTED 16,406, DETECTED 10,594, OK 3,000
```

## 8. How the built-in pieces work inside
- **`Long.bitCount(x)`:** the number of 1 bits (population count), used for the overall parity: `(bitCount(w0) + bitCount(w1)) & 1`. Equivalent: `int c = 0; while (x != 0) { x &= x - 1; c++; }`, O(number of 1 bits); the JDK version is a fixed set of shifts and adds, O(1), and the JIT usually turns it into one CPU instruction (from memory: `popcnt` on x86).
- **`x &= x - 1`:** clears the lowest 1 bit (subtracting 1 turns the lowest 1 into 0 and the 0s below it into 1s; the AND keeps neither). The syndrome loop runs once per **1 bit**, not once per position.
- **`Long.numberOfTrailingZeros(x)`:** the index of the lowest 1 bit (64 for 0). Equivalent: `int i = 0; while ((x & 1) == 0) { x >>>= 1; i++; }`, O(64); the JDK's version is O(1) (a binary search on the bits, and usually one instruction).
- **`>>>` vs `>>`:** `w >>> p` shifts in zeros; `>>` copies the sign bit. `(w >>> p) & 1` reads bit p safely even for bit 63.
- **`1L << (p & 63)`:** the `L` matters: `1 << 40` on an `int` shifts by 40 mod 32 = 8. Java masks shift counts: by 31 for `int`, 63 for `long`.
- **`long[].clone()`:** a new array with the same values, O(length); that is how `decode` keeps its input unchanged.
- **`Arrays.equals(a, b)`:** element by element (Backend Day 120); used to check that the input survived.
- **`record Result(...)`:** an immutable value class with `equals`, `hashCode` and `toString` generated; `toString` is what the lab prints for a failed check.
- **`java.util.Random(seed)`:** the same seed gives the same flips every run (Backend Day 119), so the output is reproducible.

## 9. Dry run
**Encoding data 11 with k = 4** (data bits d0..d3 = 1, 1, 0, 1, lowest first), from the lab's first trace:

| Step | What happens | Word (positions 0–7) |
|---|---|---|
| place data | d0 → 3, d1 → 5, d2 → 6, d3 → 7 | `0 0 0 1 0 1 0 1` |
| syndrome of data | 3 XOR 5 XOR 7 = 1 (`011 ^ 101 = 110`, `110 ^ 111 = 001`) | |
| parity bits | s = 1 → set bit 1 | `0 1 0 1 0 1 0 1` |
| overall | four 1s, even → bit 0 stays 0 | `01010101` |

**Decoding with flips** (all from the trace):

| Flipped | Syndrome | Parity | Decision | Data |
|---|---|---|---|---|
| 5 | 1^3^7 = 5 | odd | CORRECTED at 5 | 11 ✔ |
| 0 | 0 | odd | CORRECTED at 0 (the overall bit itself) | 11 ✔ |
| 2 and 6 | 2^6 = 4 | even | DETECTED | — |
| 1, 2, 4 | 1^2^4 = 7 | odd | "CORRECTED" at 7: now 4 bits are wrong | **3 ✘** |
| 3, 5, 6 | 3^5^6 = 0 | odd | "CORRECTED" at 0 | **12 ✘** |

The last two rows are the lesson's warning: three flips look exactly like one flip somewhere else.

## 10. Sizes and speed, measured
**Overhead** (from the lab's table): k = 8 → 13 bits (62.5%), k = 16 → 22 (37.5%), k = 32 → 39 (21.9%), **k = 64 → 72 (12.5%)**, k = 120 → 128 (6.7%). Wider words are cheaper, which is one reason memory controllers protect 64 data bits at a time (from memory: a 72-bit ECC DIMM has a ninth chip for the 8 check bits).

**Three flips** (150,000 random triples, k = 16 to 64): **124,070 (82.7%) returned wrong data marked CORRECTED**, 25,930 (17.3%) were detected (syndrome past the end of a shortened code), 0 looked clean (they can't: the distance is 4). SECDED is a promise about 1 and 2 flips only.

**Syndrome loop** (600 clean k = 64 words): one turn per 1 bit 21,680 vs one per position 42,600: 2× fewer, because a random word has about half its bits set.

**Bursts:** 8 interleaved words fix **every** burst up to 8 bits; bursts of 9–16 are always detected, never silently wrong (each word gets at most 2 flips); at 17 one word can get 3, and 3,360 rows came back silently wrong. Without interleaving, a 2-bit burst is already uncorrectable (14,200 of 14,200 detected) and a 3-bit burst is **always** silently wrong (14,000 of 14,000; three neighbours XOR to a position inside the word).

**ECC memory** (4,096 words, 2,000 hours, 4 flips an hour):

| | No scrub | Scrub every 24 h |
|---|---|---|
| Corrected at read | 27,931 | 5,419 |
| **Uncorrectable at read** | **343** | **34** |
| **Silent corruption** | **19** | **0** |
| Words with an error at the end | 226 | 27 |

Without scrubbing, a single flip sits in a word until a second one arrives (or a write replaces the word): **10× more** uncorrectable reads, and some words collect 3 flips and come back silently wrong. The scrubber fixed 6,460 words before they got worse.

## 11. Extensibility: likely follow-ups
- **Chipkill (symbol codes):** treat each memory chip's 4 or 8 bits as one symbol and use a Reed–Solomon-like code that corrects a whole symbol, so a dead chip is survivable (from memory).
- **Report and retire:** count CEs per page; a page with many CEs is probably a weak cell: copy it elsewhere and stop using it (from memory, Linux's EDAC and page offlining do this).
- **Faster hardware:** Hsiao codes choose columns with an odd number of 1s so the XOR trees are shallower (from memory).
- **Other media:** flash and disks see many errors per block; they use BCH or LDPC codes over whole pages (from memory). The class design (code behind an interface, scrubber, counters) stays.
- **Software use:** protect a long-lived in-memory table or a file header with SECDED, or simply with a CRC (detects, doesn't fix; Backend Day 105) plus a second copy.

## 12. Common mistakes
1. Setting the overall parity bit before the parity bits.
2. Treating a nonzero syndrome as "fix it" without looking at the overall parity: doubles become triples.
3. Forgetting that position 0 can flip too (syndrome 0, parity odd).
4. No range check on a shortened code.
5. Returning `OK` for a detected double.
6. Decoding in place on the read path, so errors are repaired invisibly and never counted.
7. A scrubber that reads but doesn't write back.
8. `1 << p` instead of `1L << p` for positions above 31, or forgetting the second `long` for 72 bits.
9. Believing SECDED handles 3 flips: it usually returns wrong data marked "corrected".
10. Interleaving row by row (which is no interleaving at all).
11. Testing only random single flips: the bugs hide in the overall bit, the check bits, the doubles and the last positions; test every single and every pair.

## 13. Every-corner checklist
- [ ] k = 1: r = 2, a 4-bit word (one data bit at position 3); everything still works (checked exhaustively).
- [ ] A flip of the overall bit (position 0): syndrome 0, parity odd → CORRECTED at 0, data unchanged.
- [ ] A flip of each parity bit (1, 2, 4, …): corrected; data unchanged.
- [ ] Every pair, including pairs with bit 0: detected.
- [ ] Positions 64–71 of a 72-bit word (the second `long`).
- [ ] A syndrome past the end (only possible with 3+ flips): DETECTED, not a phantom fix.
- [ ] All-0s and all-1s data.
- [ ] `decode` leaves its input unchanged.
- [ ] After a scrub, every word is clean.
- [ ] Bursts of exactly `depth` and `depth + 1` bits.

## 14. Interview questions with answers
1. **How does a Hamming code find the flipped bit?** Each position is checked by the parity bits matching its binary number; the failing checks spell the position. Computed as the XOR of the positions of the 1 bits.
2. **Why are parity bits at powers of two?** Each one then appears in exactly one check, so each can be set independently, and the syndrome is the position itself.
3. **How many check bits for 64 data bits?** 7 for correction (2^7 = 128 ≥ 64 + 7 + 1) plus 1 overall = 8: a 72-bit word, 12.5%.
4. **What does the extra overall parity bit buy?** It tells one flip (odd) from two (even), turning SEC into SECDED.
5. **What happens with 3 flips?** Parity is odd, so it looks like one flip; the decoder usually "corrects" a wrong bit: silent corruption (82.7% in the lab), unless the syndrome points past the end.
6. **What is scrubbing and why is it needed?** A background pass that reads every word and writes back corrected data, so single flips don't accumulate into uncorrectable doubles (10× fewer uncorrectable reads in the lab).
7. **How do you survive burst errors?** Interleave: spread neighbouring bits over different codewords; depth 8 fixes any burst up to 8 bits.
8. **CRC vs ECC?** A CRC detects (many errors, cheaply) but can't fix; ECC fixes a few. Networks resend on a CRC failure; memory can't resend, so it corrects.
9. **What should the system do on an uncorrectable error?** Never return the data as good: kill the process or reload the page, log it, and retire the page if it repeats (from memory, what operating systems do).
10. **How do you test an ECC implementation?** Exhaustively for small k (every value, every single and pair), every single and pair for random big words, invariants for triples, an independent implementation (a parity-check matrix), and planted bugs.

## 15. Scenario-based questions
1. **"Our servers log corrected memory errors every day; should we worry?"** One CE now and then is normal; many CEs on the same page or DIMM means a weak cell or failing chip: retire the page and schedule a DIMM swap before a double flip becomes a UE.
2. **"We turned off scrubbing to save power and UEs went up."** Expected: single flips now wait for a second one (343 vs 34 in the lab). Scrub less often instead of never.
3. **"A storage link flips several neighbouring bits at once."** SECDED per word fails on bursts; interleave words (depth ≥ the longest burst) or use a burst-correcting code.
4. **"Data came back wrong but the log says 'corrected'."** Three or more flips; SECDED can't promise anything there. Check the error rate (stronger code needed) and look for a hardware fault.
5. **"Design ECC for a 32-bit microcontroller memory."** k = 32 → r = 6 + 1 overall = 39 bits (21.9%); or protect 64 bits at a time for 12.5% if reads are always 64 bits wide.

## 16. Quick revision
- Parity bits at 1, 2, 4, 8…; data elsewhere; r = smallest with 2^r ≥ k + r + 1; plus 1 overall bit.
- Syndrome = XOR of the positions of the 1 bits = the flipped position.
- Decode: (0, even) OK; odd → fix position s (0 = the overall bit; > n = detected); (≠0, even) detected.
- Distance 4: fix 1, detect 2, **fooled by 3** (82.7% wrong data in the lab).
- 64 data bits → 72 stored (12.5%).
- Scrub to stop flips piling up (UE 343 → 34); interleave for bursts (depth 8 fixes 8-bit bursts).
- Never decode in place on the read path; never call a detected error OK.

