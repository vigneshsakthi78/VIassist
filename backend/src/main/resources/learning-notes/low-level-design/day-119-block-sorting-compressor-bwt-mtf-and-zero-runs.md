# Day 119: Design a Block-Sorting Compressor Core: the Burrows–Wheeler Transform, Move-to-Front and Zero Runs, like bzip2 (the **Burrows–Wheeler transform (BWT)** writes down every rotation of a block of bytes, sorts them, and keeps only the **last column** plus the row number of the original. It compresses nothing by itself, but it puts bytes that come before the same context next to each other, so `the`, `then` and `there` all leave their `t`… in one place and the last column is full of **runs**. **Move-to-front** turns those runs into lots of **0**s, the zeros are written as short **RUNA/RUNB** codes, and a per-symbol coder like Huffman (Day 96) finishes the job. The surprise is that the last column alone can be **undone**: the LF mapping walks it backwards in O(n))

**Goal:**
- Design the core of a block-sorting compressor: `bwt` (sort the rotations), `inverse` (LF mapping), `mtf` / `unmtf`, and zero-run coding with RUNA/RUNB, as one pipeline with a round trip you can trust.
- Get every corner right: rotations wrap around (they are not suffixes), the **primary index** must be stored, a periodic input like `abcabc` has **equal rotations**, the empty and 1-byte inputs, signed Java bytes (`& 0xFF` before comparing), and zero runs written in **bijective base 2** so every length has exactly one code.
- Know what interviewers probe: why sorting helps compression, why the transform is reversible, why naive sorting is O(n² log n) on `aaaa…` and how prefix doubling fixes it, what move-to-front does, and how the same idea gives the **FM-index** for searching compressed text.
- Ready for: "Implement the BWT and its inverse", "Why is bzip2 slow on repetitive files?", "Explain move-to-front", "Search a compressed log without decompressing it".

**Run:** `javac BwtLab.java && java BwtLab` on JDK 21 (about 6 s: "banana" rotation by rotation, the LF walk, a periodic input, move-to-front and run codes, what the transform buys on 100,000 bytes of text, then 3,300 random inputs through every stage, then 10 planted bugs each re-run on everything). The timed part uses the lab's methods: `javac BwtLab.java BwtTimed.java && java BwtTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `BwtLab` printed the same output on 6 runs (md5 `5970b5c5`), and the pasted output is a 7th.
- **Checks inside the lab**, on 3,000 random inputs of 0–64 bytes and 300 of 0–1,500 bytes (alphabets of 1, 2, 4, 26 and 256 byte values, bytes on both sides of 0x80, periodic inputs, generated text):
  - **The sort:** the fast rotation sort (prefix doubling) must give the same last column and primary index as a **naive** sort that compares whole rotations byte by byte.
  - **Round trips:** `inverse(bwt(s)) = s`; `unmtf(mtf(x)) = x`; zero-run decoding gives the move-to-front values back; and the whole pipeline gives the input back.
  - **A second move-to-front** written differently (a `LinkedList` with `indexOf`) must give the same numbers. This matters: one planted bug keeps every round trip working and is caught **only** here.
  - **The run codes:** lengths 1 to 2,046 must get 2,046 different codes of at most 10 letters, each decoding back, and 1 to 7 must be `A B AA BA AB BB AAA`.
  - **10 planted bugs** must each make something fail.
- **Checked by a separate program:** `java BwtLab FILE` dumps every input with its last column, primary index, move-to-front values and zero-run symbols. `xcheck.py` (Python 3.13.5) recomputes all of them its own way: it sorts the actual rotation strings, does move-to-front on a Python list, and writes a run of `r` as the binary digits of `r + 1` without the leading 1 (section 7).
- What I say about bzip2's real format (900 k blocks, its first run-length step, Huffman tables, the 0x314159265359 block marker) and about the FM-index, `bwa` and `bowtie` is **from memory**, not checked on the box. The numbers about this lab were all run.
- **What I changed after a run, disclosed:**
  - In the first full run, the `LAST_RUN_DROPPED` bug also showed "BWT round-trip failures 52". It was wrong: a crash in the decoding stage was counted against the BWT. I gave each stage its own `try`; now that bug shows only decoding failures. The other numbers didn't change.
  - The demo first printed only bytes 0–47 of the text's BWT, which are all `.` (every `\n` follows a `.`), so it didn't show much. I added a slice from the middle (`iiii…`) and kept both.
  - `xcheck.py`'s "sort suffixes instead of rotations" sensitivity first printed **1,434** while the lab's `NOT_CYCLIC` bug showed **2,181**. I checked rather than guessed: 1,434 is "the last column differs", 2,181 is "the last column **or** the primary index differs", which is what the lab counts. `xcheck.py` now prints both.
  - Everything else passed on the first full run.

**What you'll be able to do after this:**
- Compute the BWT of a word by hand, and undo it with the LF mapping.
- Write the BWT, its inverse, move-to-front and zero-run coding from memory, and say the cost of each.
- Explain why the transform helps, where it is slow, and how it leads to searching compressed text.

---

## 1. Words you need today
- **Block:** the piece of input the compressor works on at once (bzip2 uses up to 900,000 bytes, from memory). Everything below is per block.
- **Rotation:** the same bytes with a starting point moved: rotations of `banana` are `banana`, `ananab`, `nanaba`, `anaban`, `nabana`, `abanan`. They **wrap around**.
- **Suffix:** the tail from a position to the end (`nana`). Not the same as a rotation: suffixes don't wrap.
- **Burrows–Wheeler transform (BWT):** sort all n rotations; output the **last column** (the last byte of each sorted rotation) and the **primary index**.
- **Primary index:** the row number where the original input ended up after sorting. Without it the inverse doesn't know where to start.
- **First column (F) and last column (L):** in the sorted table, F is the sorted bytes; L is the BWT. Each row's L byte comes just **before** its F byte in the input (it wraps).
- **LF mapping:** for row j, `LF(j)` is the row of the rotation that starts one byte earlier. `LF(j) = C[c] + (number of c's in L above row j)`, where c = L[j] and `C[c]` = how many bytes in the block are smaller than c.
- **Context:** the bytes that follow a position. Sorting rotations groups positions by what follows them, so bytes with the same context sit together in L.
- **Prefix doubling:** sort by the first 1 byte, then 2, then 4, …: each round sorts pairs (rank of the first half, rank of the second half), so log₂ n rounds are enough.
- **Rank:** a small number for "which group of equal prefixes a rotation is in, in sorted order".
- **Periodic input:** made of one piece repeated, like `abcabc` or `aaaa`. Some rotations are **equal**, so the sort has ties.
- **Move-to-front (MTF):** keep the 256 byte values in a list; for each byte, write its **position** in the list, then move it to the front. A run of the same byte becomes one number then zeros.
- **Zero run, RUNA / RUNB:** after MTF there are long runs of 0. A run of r zeros is written as r in **bijective base 2** with digits RUNA = 1 and RUNB = 2, least significant first: 1 = A, 2 = B, 3 = AA, 4 = BA, 5 = AB, 6 = BB, 7 = AAA. Other values v are written as v + 1.
- **Bijective base 2:** like binary but with digits 1 and 2 and no 0, so every positive number has exactly one spelling and no "leading zeros" problem.
- **Order-0 entropy:** the size a perfect per-symbol coder could reach if it only knew how often each symbol appears: −Σ count × log₂(count / total) bits. Huffman gets close to it.

## 2. Requirements
**Functional:**
- `bwt(bytes)` → last column + primary index; `inverse(last, primary)` → the bytes.
- `mtf(bytes)` → positions; `unmtf(positions)` → bytes.
- `zrle(values)` → symbols with zero runs as RUNA/RUNB; `unzrle(symbols)` → values.
- The whole pipeline undoes itself exactly, for any bytes (0x00–0xFF), of any length including 0 and 1.

**Non-functional:**
- **Fast on bad inputs:** O(n log² n) for the sort even on `aaaa…` (a naive sort is O(n² log n) there: measured in section 10).
- **Small memory:** a few `int`s or `long`s per byte (section 10).
- **Deterministic:** ties between equal rotations broken the same way every time.

**Out of scope:** the final entropy coder (Huffman tables: Day 96), bzip2's file format and its first run-length step, linear-time suffix-array algorithms (SA-IS, from memory), and multithreaded blocks.

## 3. Entities and responsibilities
| Class / method | Job |
|---|---|
| `sortRotations` | prefix doubling: packs (rank, rank of the next k bytes, index) into one `long`, sorts, re-ranks, doubles k |
| `naiveRotations` | the truth: compares whole rotations byte by byte, ties by index |
| `Bwt` record + `bwt` | the last column and the primary index from the sorted order |
| `lf` / `inverse` | the LF mapping from counts, then the backward walk from the primary row |
| `mtf` / `unmtf` / `mtf2` | move-to-front with `System.arraycopy`, its inverse, and a second one on a `LinkedList` for checking |
| `runCode` / `zrle` / `unzrle` | zero runs in bijective base 2 (RUNA/RUNB), other values + 1 |
| `entropyBytes` / `deflated` | the order-0 size and the JDK's `Deflater` for comparison |
| `check` | 3,300 inputs through every stage, with the counts that the bugs must move |

## 4. The flow
**Compress (one block):**
1. Sort the n rotations (section 6: prefix doubling).
2. `L[j]` = the byte just before row j's rotation: `s[(sa[j] − 1 + n) % n]`. The primary index is the j with `sa[j] = 0`.
3. Move-to-front over L: each byte → its position in the list, then move it to the front.
4. Replace each run of zeros by its RUNA/RUNB code; every other value v by v + 1.
5. (Not in this lesson) Huffman-code the symbols.

**Decompress:**
1. Undo the zero runs: RUNA adds 1 × weight, RUNB adds 2 × weight, the weight doubles; a non-run symbol ends the run.
2. Undo move-to-front: position → the byte at that position, then move it to the front.
3. Build C (bytes smaller than c) and LF; start at the primary row; n times: write `L[j]` at the end-going-backwards, `j = LF[j]`.

## 5. APIs
```java
int[] sa = BwtLab.sortRotations(s);           // row -> start position of that rotation
BwtLab.Bwt t = BwtLab.bwt(s, sa);             // "banana" -> last "nnbaaa", primary 3
byte[] back = BwtLab.inverse(t);              // "banana"
int[] m = BwtLab.mtf(t.last());               // [110, 0, 99, 99, 0, 0]
int[] z = BwtLab.zrle(m);                     // [111, 0, 100, 100, 1]   (0 = RUNA, 1 = RUNB)
```

## 6. The key design decisions
- **Sort rotations, not suffixes:** the inverse relies on "L[j] comes just before row j", which is true for rotations (they wrap). Sorting suffixes without an end marker gives a different, wrong column (`NOT_CYCLIC`: 2,181 inputs differ). The other standard choice is to append a unique smallest end marker `$`; then rotations and suffixes sort the same, and the marker's row replaces the primary index (section 11).
- **Prefix doubling on packed `long`s:** round 0 ranks by the first byte. Round k sorts by (rank[i], rank[(i + k) % n]), which is the order by the first 2k bytes. Packing `rank1 << 42 | rank2 << 21 | i` makes one `Arrays.sort(long[])` do it (n < 2²¹ = 2,097,152 here); then equal (rank1, rank2) get the same new rank. Stop when all n ranks differ, or when 2k ≥ n (then equal rows are really equal rotations).
- **Ties by index:** a periodic input has equal rotations. Any order of equal rows gives the **same** last column (equal rows have equal last bytes), but the primary index depends on it, so the order must be fixed. The packed index does that, and the naive sort uses the same rule.
- **Compare bytes as unsigned:** `& 0xFF` before ranking; without it every byte ≥ 0x80 sorts first (`SIGNED_ORDER`: 870 inputs). The column still undoes itself only if both sides agree, and other tools would disagree.
- **Store the primary index:** n rotations of the same bytes have the same L; only the primary index says which one was the input. Off by one (`PRIMARY_OFF_BY_ONE`) gives back a rotation of the input.
- **LF from counts, stable:** `C[c]` counts the bytes **smaller** than c (not "smaller or equal", `LF_COUNT_INCLUSIVE`), and the k-th c in L (top to bottom) maps to the k-th c in F. Counting from the bottom (`LF_RANK_FROM_END`) breaks it.
- **Move-to-front, the real one:** move the byte to position 0. "Move up one place" (`MTF_TRANSPOSE`) is a known variant; it undoes itself perfectly, so **every round trip passes**, but it's a different format (2,942 outputs differ) and compresses worse. Only the second implementation catches it.
- **Zero runs in bijective base 2:** plain binary with digits 0 and 1 can't tell `0` from `00` without a length, so lengths collide (`RUNS_PLAIN_BINARY`: 2,047 run-code failures). With digits 1 and 2 every length has exactly one code, and a run of a million zeros is 19 symbols.
- **Flush the last run:** a block that ends in zeros has a run with nothing after it (`LAST_RUN_DROPPED`).

## 7. The full program
```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.Deflater;
// A block-sorting compressor core (the bzip2 idea): Burrows-Wheeler transform by sorting rotations with prefix doubling,
// the inverse by LF mapping, move-to-front, and zero runs written as RUNA/RUNB; checked against a naive rotation sort,
// a second move-to-front, round trips, and 10 planted bugs
public class BwtLab {
    enum Bug { NONE, SIGNED_ORDER, NOT_CYCLIC, STOP_AT_HALF, PRIMARY_OFF_BY_ONE, LF_COUNT_INCLUSIVE, LF_RANK_FROM_END, MTF_NO_MOVE, MTF_TRANSPOSE, RUNS_PLAIN_BINARY, LAST_RUN_DROPPED }
    static Bug BUG = Bug.NONE;
    static int rounds;                                    // doubling rounds of the last sort (shown in the demo)

    // ---- 1. sort the n rotations by prefix doubling: rank pairs packed into one long (rank1 | rank2 | index), O(n log^2 n) ----
    static int[] sortRotations(byte[] s) {
        int n = s.length; int[] sa = new int[n], rank = new int[n], tmp = new int[n]; long[] key = new long[n]; rounds = 0;
        if (n == 0) return sa;
        for (int i = 0; i < n; i++) rank[i] = BUG == Bug.SIGNED_ORDER ? (s[i] ^ 0x80) & 0xFF : s[i] & 0xFF;   // round 0: by the first byte
        for (int k = 1; ; k <<= 1) {
            for (int i = 0; i < n; i++) {
                long r2 = BUG == Bug.NOT_CYCLIC ? (i + k < n ? rank[i + k] + 1 : 0) : rank[(int) ((i + (long) k) % n)];   // the next k bytes, wrapping
                key[i] = ((long) rank[i] << 42) | (r2 << 21) | i;                 // ranks < 2^21, index < 2^21
            }
            Arrays.sort(key); rounds++;
            int r = 0;
            for (int j = 0; j < n; j++) {
                if (j > 0 && (key[j] >>> 21) != (key[j - 1] >>> 21)) r++;        // a new (rank1, rank2) pair -> a new rank
                sa[j] = (int) (key[j] & 0x1FFFFF); tmp[sa[j]] = r;
            }
            System.arraycopy(tmp, 0, rank, 0, n);
            if (r == n - 1) break;                                                // all rotations told apart
            if ((long) k * 2 >= (BUG == Bug.STOP_AT_HALF ? n / 2 : n)) break;     // compared 2k >= n bytes: equal rows are truly equal
        }
        return sa;                                                                // ties (a periodic input) come out by index
    }
    // ---- the truth: compare whole rotations byte by byte, ties by index, O(n^2 log n) ----
    static int[] naiveRotations(byte[] s) {
        int n = s.length; Integer[] o = new Integer[n]; for (int i = 0; i < n; i++) o[i] = i;
        Arrays.sort(o, (a, b) -> { for (int t = 0; t < n; t++) { int x = s[(a + t) % n] & 0xFF, y = s[(b + t) % n] & 0xFF; if (x != y) return x - y; } return a - b; });
        int[] r = new int[n]; for (int i = 0; i < n; i++) r[i] = o[i]; return r;
    }
    record Bwt(byte[] last, int primary) {}
    static Bwt bwt(byte[] s, int[] sa) {
        int n = s.length; byte[] L = new byte[n]; int p = 0;
        for (int j = 0; j < n; j++) { L[j] = s[(sa[j] + n - 1) % n]; if (sa[j] == (BUG == Bug.PRIMARY_OFF_BY_ONE ? 1 % n : 0)) p = j; }
        return new Bwt(L, p);
    }
    // ---- 2. the inverse: LF(j) = C[c] + (how many c's above row j in L), walk backwards from the primary row, O(n) ----
    static int[] lf(byte[] L) {
        int n = L.length; int[] C = new int[257], seen = new int[256], LF = new int[n];
        for (byte b : L) C[(b & 0xFF) + 1]++;
        for (int c = 0; c < 256; c++) C[c + 1] += C[c];                         // C[c] = how many bytes are smaller than c
        if (BUG == Bug.LF_COUNT_INCLUSIVE) for (int c = 0; c < 256; c++) C[c] = C[c + 1];
        if (BUG == Bug.LF_RANK_FROM_END) { for (int i = n - 1; i >= 0; i--) { int c = L[i] & 0xFF; LF[i] = C[c] + seen[c]++; } return LF; }
        for (int i = 0; i < n; i++) { int c = L[i] & 0xFF; LF[i] = C[c] + seen[c]++; }
        return LF;
    }
    static byte[] inverse(Bwt t) {
        byte[] L = t.last(); int n = L.length; byte[] out = new byte[n]; if (n == 0) return out;
        int[] LF = lf(L); int j = t.primary();
        for (int k = n - 1; k >= 0; k--) { out[k] = L[j]; j = LF[j]; }           // L[j] is the byte before row j's rotation
        return out;
    }
    static int cycles(int[] LF) { boolean[] v = new boolean[LF.length]; int c = 0; for (int i = 0; i < LF.length; i++) if (!v[i]) { c++; for (int j = i; !v[j]; j = LF[j]) v[j] = true; } return c; }
    // ---- 3. move-to-front: write each byte's position in a list of 0..255, then move it to the front, O(256 n) worst ----
    static int[] mtf(byte[] x) {
        byte[] list = new byte[256]; for (int i = 0; i < 256; i++) list[i] = (byte) i; int[] out = new int[x.length];
        for (int k = 0; k < x.length; k++) {
            byte b = x[k]; int i = 0; while (list[i] != b) i++; out[k] = i;
            if (BUG == Bug.MTF_NO_MOVE) continue;
            int to = BUG == Bug.MTF_TRANSPOSE ? Math.max(i - 1, 0) : 0;
            System.arraycopy(list, to, list, to + 1, i - to); list[to] = b;        // shift the ones above down by one
        }
        return out;
    }
    static byte[] unmtf(int[] v) {
        byte[] list = new byte[256]; for (int i = 0; i < 256; i++) list[i] = (byte) i; byte[] out = new byte[v.length];
        for (int k = 0; k < v.length; k++) {
            int i = v[k]; byte b = list[i]; out[k] = b;
            int to = BUG == Bug.MTF_TRANSPOSE ? Math.max(i - 1, 0) : 0;
            System.arraycopy(list, to, list, to + 1, i - to); list[to] = b;
        }
        return out;
    }
    static int[] mtf2(byte[] x) {                                               // a second move-to-front, on a LinkedList, for checking
        LinkedList<Integer> list = new LinkedList<>(); for (int i = 0; i < 256; i++) list.add(i); int[] out = new int[x.length];
        for (int k = 0; k < x.length; k++) { Integer b = x[k] & 0xFF; int i = list.indexOf(b); out[k] = i; list.remove(i); list.addFirst(b); }
        return out;
    }
    // ---- 4. zero runs: a run of r zeros -> r in bijective base 2, least significant digit first (RUNA = 1, RUNB = 2); other v -> v + 1 ----
    static final int RUNA = 0, RUNB = 1;
    static void runCode(int r, List<Integer> out) {
        if (BUG == Bug.RUNS_PLAIN_BINARY) { while (r > 0) { out.add((r & 1) == 1 ? RUNB : RUNA); r >>= 1; } return; }
        while (r > 0) { if ((r & 1) == 1) { out.add(RUNA); r = (r - 1) >> 1; } else { out.add(RUNB); r = (r - 2) >> 1; } }
    }
    static int[] zrle(int[] v) {
        List<Integer> out = new ArrayList<>(); int run = 0;
        for (int x : v) { if (x == 0) { run++; continue; } runCode(run, out); run = 0; out.add(x + 1); }
        runCode(run, out); return out.stream().mapToInt(Integer::intValue).toArray();
    }
    static int[] unzrle(int[] s) {
        List<Integer> out = new ArrayList<>(); long run = 0, w = 1;
        for (int x : s) {
            if (x == RUNA || x == RUNB) { run += (x == RUNA ? 1 : 2) * w; w <<= 1; continue; }
            for (long i = 0; i < run; i++) out.add(0); run = 0; w = 1; out.add(x - 1);
        }
        if (BUG != Bug.LAST_RUN_DROPPED) for (long i = 0; i < run; i++) out.add(0);
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
    static String runName(int r) { List<Integer> o = new ArrayList<>(); runCode(r, o); StringBuilder sb = new StringBuilder(); for (int x : o) sb.append(x == RUNA ? 'A' : 'B'); return sb.toString(); }
    // ---- sizes: order-0 entropy in bytes (a perfect per-symbol coder like Huffman gets close), and the JDK's Deflater ----
    static double entropyBytes(int[] v) { Map<Integer, Integer> f = new HashMap<>(); for (int x : v) f.merge(x, 1, Integer::sum); double h = 0; for (int c : f.values()) h -= c * (Math.log((double) c / v.length) / Math.log(2)); return h / 8; }
    static int deflated(byte[] x) { Deflater d = new Deflater(9); d.setInput(x); d.finish(); byte[] buf = new byte[x.length + 1024]; int n = d.deflate(buf); d.end(); return n; }
    static int runsOf(byte[] x) { int r = x.length > 0 ? 1 : 0; for (int i = 1; i < x.length; i++) if (x[i] != x[i - 1]) r++; return r; }
    static int[] toInts(byte[] x) { int[] r = new int[x.length]; for (int i = 0; i < x.length; i++) r[i] = x[i] & 0xFF; return r; }
    static String vis(byte[] x) { StringBuilder sb = new StringBuilder(); for (byte b : x) { int u = b & 0xFF; sb.append(u >= 32 && u < 127 ? String.valueOf((char) u) : String.format("\\x%02X", u)); } return sb.toString(); }
    static final String[] WORDS = "the a of to and in is it that for on was with as order payment ship port vessel cargo booking invoice container status update".split(" ");
    static byte[] text(Random r, int n) { StringBuilder sb = new StringBuilder(); while (sb.length() < n) sb.append(WORDS[r.nextInt(WORDS.length)]).append(r.nextInt(12) == 0 ? ".\n" : " "); return sb.substring(0, n).getBytes(StandardCharsets.US_ASCII); }
    static byte[] world(Random r, int maxLen) {                                  // random bytes from a small or large alphabet, sometimes periodic
        int kind = r.nextInt(5), n = r.nextInt(maxLen + 1); int[] alpha = {1, 2, 4, 26, 256}; int a = alpha[r.nextInt(5)];
        byte[] x = new byte[n];
        if (kind == 0 && n > 0) { int p = 1 + r.nextInt(Math.min(n, 6)); for (int i = 0; i < n; i++) x[i] = i < p ? (byte) (r.nextInt(a) + (a == 26 ? 'a' : 0)) : x[i - p]; }
        else if (kind == 1) { byte[] t = text(r, n); x = t; }
        else for (int i = 0; i < n; i++) x[i] = (byte) (a == 26 ? 'a' + r.nextInt(26) : r.nextInt(a) + (a == 256 ? 0 : 0x7E));   // 0x7E.. crosses 0x80
        return x;
    }
    static PrintWriter dump;
    // checks: [0] BWT disagreements vs naive, [1] BWT round-trip failures, [2] MTF disagreements vs the second MTF, [3] MTF round-trip failures,
    //         [4] zero-run round-trip failures, [5] whole-pipeline failures, [6] run-code table failures
    static long[] check() {
        long[] f = new long[7]; Random r = new Random(11900);
        for (int w = 0; w < 3300; w++) {
            byte[] s = world(r, w < 3000 ? 64 : 1500);
            Bwt t;
            try {
                int[] sa = sortRotations(s); t = bwt(s, sa); Bwt u = bwt(s, naiveRotations(s));
                if (!Arrays.equals(t.last(), u.last()) || t.primary() != u.primary()) f[0]++;
                if (!Arrays.equals(inverse(t), s)) f[1]++;
            } catch (RuntimeException e) { f[1]++; f[5]++; continue; }                // a crash counts as a failed round trip
            try {
                int[] m = mtf(t.last()); if (!Arrays.equals(m, mtf2(t.last()))) f[2]++;
                if (!Arrays.equals(unmtf(m), t.last())) f[3]++;
                int[] z = zrle(m); if (!Arrays.equals(unzrle(z), m)) f[4]++;
                byte[] back = inverse(new Bwt(unmtf(unzrle(z)), t.primary())); if (!Arrays.equals(back, s)) f[5]++;
                if (dump != null && BUG == Bug.NONE) dump.println(HexFormat.of().formatHex(s) + " " + HexFormat.of().formatHex(t.last()) + " " + t.primary() + " " + Arrays.toString(m).replace(" ", "") + " " + Arrays.toString(z).replace(" ", ""));
            } catch (RuntimeException e) { f[5]++; }
        }
        Set<String> seen = new HashSet<>();                                       // bijective: lengths 1..2046 get 2046 different codes of 1..10 letters
        for (int k = 1; k <= 2046; k++) { String c = runName(k); int[] back = unzrle(zrle(new int[k])); if (!seen.add(c) || c.length() > 10 || back.length != k) f[6]++; }
        if (!runName(1).equals("A") || !runName(2).equals("B") || !runName(3).equals("AA") || !runName(4).equals("BA") || !runName(5).equals("AB") || !runName(6).equals("BB") || !runName(7).equals("AAA")) f[6]++;
        return f;
    }
    static final String[] NAMES = {"BWT disagreements", "BWT round-trip failures", "MTF disagreements", "MTF round-trip failures", "zero-run round-trip failures", "whole-pipeline failures", "run-code table failures"};
    public static void main(String[] args) throws IOException {
        System.out.println("== \"banana\": every rotation, sorted ==");
        byte[] ban = "banana".getBytes(StandardCharsets.US_ASCII); int[] sa = sortRotations(ban);
        for (int j = 0; j < sa.length; j++) { String rot = "banana".substring(sa[j]) + "banana".substring(0, sa[j]); System.out.println("  row " + j + ": " + rot + "   starts at " + sa[j] + ", last byte " + rot.charAt(5) + (sa[j] == 0 ? "   <- the original (primary row)" : "")); }
        Bwt bt = bwt(ban, sa); System.out.println("  BWT = \"" + vis(bt.last()) + "\", primary = " + bt.primary() + ", doubling rounds = " + rounds);
        System.out.println("== the inverse by LF mapping ==");
        int[] LF = lf(bt.last()); System.out.println("  LF = " + Arrays.toString(LF));
        StringBuilder walk = new StringBuilder(); int j = bt.primary();
        for (int k = 0; k < ban.length; k++) { walk.append("row ").append(j).append(" gives ").append((char) bt.last()[j]).append(k < ban.length - 1 ? ", " : ""); j = LF[j]; }
        System.out.println("  " + walk + "\n  read backwards: \"" + vis(inverse(bt)) + "\"");
        System.out.println("== a periodic input: \"abcabc\" ==");
        byte[] per = "abcabc".getBytes(StandardCharsets.US_ASCII); Bwt pt = bwt(per, sortRotations(per)); int[] plf = lf(pt.last());
        System.out.println("  BWT = \"" + vis(pt.last()) + "\", primary = " + pt.primary() + ", rounds = " + rounds + ", LF = " + Arrays.toString(plf) + ", cycles = " + cycles(plf) + ", inverse = \"" + vis(inverse(pt)) + "\"");
        byte[] aaa = new byte[1000]; Arrays.fill(aaa, (byte) 'a'); Bwt at = bwt(aaa, sortRotations(aaa));
        System.out.println("  1,000 x 'a': rounds = " + rounds + ", primary = " + at.primary() + ", LF cycles = " + cycles(lf(at.last())) + ", inverse ok = " + Arrays.equals(inverse(at), aaa));
        System.out.println("== move-to-front and zero runs on \"banana\"'s BWT ==");
        int[] m = mtf(bt.last()); int[] z = zrle(m);
        System.out.println("  MTF = " + Arrays.toString(m) + "   zero runs -> " + Arrays.toString(z) + " (0 = RUNA, 1 = RUNB, v + 1 otherwise)");
        StringBuilder rc = new StringBuilder(); for (int k = 1; k <= 10; k++) rc.append(k).append('=').append(runName(k)).append(' ');
        System.out.println("  run codes: " + rc.toString().trim() + "   1,000,000 = " + runName(1_000_000) + " (" + runName(1_000_000).length() + " symbols)");
        System.out.println("== what the transform buys, on 100,000 bytes of generated text ==");
        byte[] tx = text(new Random(119), 100_000); Bwt tt = bwt(tx, sortRotations(tx)); int[] tm = mtf(tt.last()); int[] tz = zrle(tm);
        System.out.printf("  runs of equal bytes: text %,d, BWT %,d%n", runsOf(tx), runsOf(tt.last()));
        System.out.printf("  order-0 entropy: text %,.0f bytes, MTF of text %,.0f, BWT then MTF %,.0f, BWT + MTF + zero runs %,.0f (%,d symbols)%n", entropyBytes(toInts(tx)), entropyBytes(mtf(tx)), entropyBytes(tm), entropyBytes(tz), tz.length);
        long zeros = Arrays.stream(tm).filter(v -> v == 0).count();
        System.out.printf("  MTF zeros: %,d of %,d (%.1f%%); Deflater level 9: %,d bytes; doubling rounds %d%n", zeros, tm.length, 100.0 * zeros / tm.length, deflated(tx), rounds);
        System.out.println("  BWT bytes 0-47:          \"" + vis(Arrays.copyOfRange(tt.last(), 0, 48)) + "\"");
        System.out.println("  BWT bytes 60,000-60,047: \"" + vis(Arrays.copyOfRange(tt.last(), 60_000, 60_048)) + "\"");
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        long[] f = check(); if (dump != null) dump.close(); dump = null;
        System.out.println("== checks: 3,000 random inputs of 0-64 bytes and 300 of 0-1,500 (alphabets of 1, 2, 4, 26 and 256 bytes; periodic; text) ==");
        StringBuilder sb = new StringBuilder("checks: "); for (int k = 0; k < 7; k++) sb.append(NAMES[k]).append(' ').append(f[k]).append(k < 6 ? ", " : ""); System.out.println(sb);
        System.out.println("== planted bugs ==");
        int caught = 0;
        for (Bug bg : Bug.values()) {
            if (bg == Bug.NONE) continue; BUG = bg; long[] q = check(); StringBuilder p = new StringBuilder();
            for (int k = 0; k < 7; k++) if (q[k] > 0) p.append(p.length() > 0 ? ", " : "").append(NAMES[k]).append(' ').append(String.format("%,d", q[k]));
            if (p.length() > 0) caught++; System.out.println("  " + bg + ": " + (p.length() > 0 ? p : "nothing"));
        }
        BUG = Bug.NONE; System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== "banana": every rotation, sorted ==
  row 0: abanan   starts at 5, last byte n
  row 1: anaban   starts at 3, last byte n
  row 2: ananab   starts at 1, last byte b
  row 3: banana   starts at 0, last byte a   <- the original (primary row)
  row 4: nabana   starts at 4, last byte a
  row 5: nanaba   starts at 2, last byte a
  BWT = "nnbaaa", primary = 3, doubling rounds = 2
== the inverse by LF mapping ==
  LF = [4, 5, 3, 0, 1, 2]
  row 3 gives a, row 0 gives n, row 4 gives a, row 1 gives n, row 5 gives a, row 2 gives b
  read backwards: "banana"
== a periodic input: "abcabc" ==
  BWT = "ccaabb", primary = 0, rounds = 3, LF = [4, 5, 0, 1, 2, 3], cycles = 2, inverse = "abcabc"
  1,000 x 'a': rounds = 10, primary = 0, LF cycles = 1000, inverse ok = true
== move-to-front and zero runs on "banana"'s BWT ==
  MTF = [110, 0, 99, 99, 0, 0]   zero runs -> [111, 0, 100, 100, 1] (0 = RUNA, 1 = RUNB, v + 1 otherwise)
  run codes: 1=A 2=B 3=AA 4=BA 5=AB 6=BB 7=AAA 8=BAA 9=ABA 10=BBA   1,000,000 = BAAAAABAABAAAABABBB (19 symbols)
== what the transform buys, on 100,000 bytes of generated text ==
  runs of equal bytes: text 98,392, BWT 30,363
  order-0 entropy: text 51,057 bytes, MTF of text 54,818, BWT then MTF 22,512, BWT + MTF + zero runs 16,901 (41,122 symbols)
  MTF zeros: 69,637 of 100,000 (69.6%); Deflater level 9: 21,041 bytes; doubling rounds 6
  BWT bytes 0-47:          "................................................"
  BWT bytes 60,000-60,047: "iiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiii"
== checks: 3,000 random inputs of 0-64 bytes and 300 of 0-1,500 (alphabets of 1, 2, 4, 26 and 256 bytes; periodic; text) ==
checks: BWT disagreements 0, BWT round-trip failures 0, MTF disagreements 0, MTF round-trip failures 0, zero-run round-trip failures 0, whole-pipeline failures 0, run-code table failures 0
== planted bugs ==
  SIGNED_ORDER: BWT disagreements 870, BWT round-trip failures 870, whole-pipeline failures 870
  NOT_CYCLIC: BWT disagreements 2,181, BWT round-trip failures 1,451, whole-pipeline failures 1,451
  STOP_AT_HALF: BWT disagreements 151, BWT round-trip failures 151, whole-pipeline failures 151
  PRIMARY_OFF_BY_ONE: BWT round-trip failures 2,609, whole-pipeline failures 2,609
  LF_COUNT_INCLUSIVE: BWT round-trip failures 3,229, whole-pipeline failures 3,229
  LF_RANK_FROM_END: BWT round-trip failures 2,292, whole-pipeline failures 2,292
  MTF_NO_MOVE: MTF disagreements 3,065, MTF round-trip failures 3,065, whole-pipeline failures 3,065
  MTF_TRANSPOSE: MTF disagreements 2,942
  RUNS_PLAIN_BINARY: zero-run round-trip failures 2,644, whole-pipeline failures 2,644, run-code table failures 2,047
  LAST_RUN_DROPPED: zero-run round-trip failures 1,471, whole-pipeline failures 1,471, run-code table failures 2,046
caught 10 of 10
```

The independent check, `xcheck.py`, reads the dump of all 3,300 inputs:

```python
# Independent check of BwtLab's dump in Python: the BWT by sorting whole rotations, move-to-front on a list, and zero runs from binary(r + 1)
import sys
def bwt(s):
    n = len(s); o = sorted(range(n), key=lambda i: (s[i:] + s[:i], i))
    return bytes(s[(i - 1) % n] for i in o), (o.index(0) if n else 0)
def mtf(x, transpose=False):
    lst = list(range(256)); out = []
    for b in x:
        i = lst.index(b); out.append(i); lst.pop(i); lst.insert(max(i - 1, 0) if transpose else 0, b)
    return out
def runs(r):                     # bijective base 2 = binary of r + 1 without its top 1, least significant first: 0 -> RUNA (0), 1 -> RUNB (1)
    return [int(c) for c in reversed(bin(r + 1)[3:])]
def zrle(v):
    out, run = [], 0
    for x in v:
        if x == 0: run += 1; continue
        out += runs(run); run = 0; out.append(x + 1)
    return out + runs(run)
lines = open(sys.argv[1]).read().split('\n')[:-1]; bad = [0, 0, 0, 0]; suffix_diff = suffix_lp = transpose_diff = 0
for ln in lines:
    sh, lh, p, m, z = ln.split(' '); s = bytes.fromhex(sh); L, P = bwt(s)
    M = mtf(L); Z = zrle(M)
    bad[0] += L.hex() != lh or P != int(p); bad[1] += str(M).replace(' ', '') != m; bad[2] += str(Z).replace(' ', '') != z
    o = sorted(range(len(s)), key=lambda i: (s[i:], i))                    # sensitivity: suffixes instead of rotations
    SL = bytes(s[(i - 1) % len(s)] for i in o); suffix_diff += SL != L; suffix_lp += SL != L or (o.index(0) if s else 0) != P
    transpose_diff += mtf(L, True) != M
print(f'{len(lines):,} lines: BWT or primary differing {bad[0]}; MTF differing {bad[1]}; zero-run symbols differing {bad[2]}')
print(f'sensitivity: sorting suffixes instead of rotations changes {suffix_diff:,} BWTs ({suffix_lp:,} counting the primary row); a transposing MTF changes {transpose_diff:,} outputs')
```

```text
3,300 lines: BWT or primary differing 0; MTF differing 0; zero-run symbols differing 0
sensitivity: sorting suffixes instead of rotations changes 1,434 BWTs (2,181 counting the primary row); a transposing MTF changes 2,942 outputs
```

Its sensitivity line shows it can disagree: sorting suffixes would change 1,434 last columns (2,181 with the primary index, exactly the lab's `NOT_CYCLIC` count), and the transposing MTF would change 2,942 outputs (exactly the lab's `MTF_TRANSPOSE` count).

## 8. How the built-in pieces work inside
- **`Arrays.sort(long[])`:** dual-pivot quicksort for primitives (Backend Day 107): O(n log n) on average, in place, not stable, which is fine because every key is unique (the index is in the low bits).
- **`System.arraycopy(list, 0, list, 1, i)`:** moves `i` bytes one place down, safely even though the ranges overlap (it copies as if through a temporary array; Backend Day 118). That's the "shift the ones above down" in move-to-front: O(i), at most 255.
- **`LinkedList.indexOf` + `remove(int)` + `addFirst`:** a walk from the head, O(i) each; slower, but written completely differently, which is the point of a second implementation.
- **`Deflater(9)`:** LZ77 + Huffman (Days 97 and 96, Backend Day 109); here only for comparing sizes.
- **`HexFormat.of().formatHex`:** bytes → lower-case hex for the dump.
- **`record Bwt(byte[] last, int primary)`:** a small immutable pair. Careful: a record's `equals` compares arrays by reference, so the lab compares with `Arrays.equals`.

## 9. Dry run
Input `banana` (n = 6). Rotations and their start positions: 0 `banana`, 1 `ananab`, 2 `nanaba`, 3 `anaban`, 4 `nabana`, 5 `abanan`.

**Prefix doubling:**
1. Round 1 (k = 1), keys = (first byte, second byte): `a` = 97, `b` = 98, `n` = 110. Positions 1, 3, 5 start with `a`; their second bytes are `n`, `n`, `b`, so 5 (`ab`) comes first, then 1 and 3 (`an`, still tied). Then 0 (`ba`), then 2 and 4 (`na`, tied). Ranks: 5→0, 1→1, 3→1, 0→2, 2→3, 4→3. Not all different, and 2k = 2 < 6: go on.
2. Round 2 (k = 2), keys = (rank[i], rank[i + 2]): 1 → (1, rank[3] = 1), 3 → (1, rank[5] = 0), so 3 (`anab`) before 1 (`anan`). 2 → (3, rank[4] = 3), 4 → (3, rank[0] = 2), so 4 (`naba`) before 2 (`nana`). All 6 ranks now differ: stop after 2 rounds, as the lab prints.
3. Sorted: 5 `abanan`, 3 `anaban`, 1 `ananab`, 0 `banana`, 4 `nabana`, 2 `nanaba`. Last column `n n b a a a`; the original (start 0) is row 3.

**Inverse:** L = `nnbaaa`. C: `a` → 0, `b` → 3, `n` → 4. The a's in L are rows 3, 4, 5 → LF 0, 1, 2; the b at row 2 → 3; the n's at rows 0, 1 → 4, 5. So LF = [4, 5, 3, 0, 1, 2]. Start at row 3: write `a`, go to row 0: `n`, row 4: `a`, row 1: `n`, row 5: `a`, row 2: `b`. Written from the end backwards: `banana`.

**Move-to-front of `nnbaaa`:** `n` is at 110 → 110, list now n, 0, 1, …; `n` → 0; `b` was 98, now at 99 → 99, list b, n, …; `a` was 97, now at 99 → 99; `a` → 0; `a` → 0. So [110, 0, 99, 99, 0, 0]. Zero runs: 110 → 111, run 1 → A (0), 99 → 100, 99 → 100, run 2 → B (1): [111, 0, 100, 100, 1].

**A periodic input, `abcabc`:** rotations 0 and 3 are equal, and so are 1 and 4, 2 and 5. Ties by index put 0 before 3, so the primary is 0. LF = [4, 5, 0, 1, 2, 3] has **2 cycles** of 3 rows, not one cycle of 6. The walk from row 0 only visits rows 0, 4, 2 and goes round twice, but each of those rows has the same last byte as its equal twin, so the output is still `abcabc`. For 1,000 × `a`, LF is the identity (1,000 cycles of 1) and the output is still right.

## 10. Sizes and speed, measured
**What the transform buys** (100,000 bytes of generated text from a 25-word list, from the lab's output in section 7):
- Runs of equal bytes: **98,392** in the text, **30,363** in the BWT.
- Order-0 size: the text **51,057** bytes; move-to-front on the raw text **54,818** (worse: MTF needs runs); BWT then MTF **22,512**; plus zero runs **16,901**. `Deflater` level 9: **21,041**. On this very repetitive text, BWT + MTF + zero runs + a good per-symbol coder would beat `Deflater`; on real files results differ (bzip2 usually beats gzip on text and is slower, from memory).
- 69.6% of the move-to-front values are 0.

**Speed** (`BwtTimed`, best of 5 (naive: best of 3, or 2 for all-`a`), 6 runs + the pasted one):

| Input | Prefix doubling | Naive rotation sort | Inverse |
|---|---|---|---|
| text, 10,000 bytes | 3,649–4,756 µs (5 rounds) | 4,661–6,324 µs | 351–523 µs |
| text, 100,000 bytes | 38,817–41,062 µs (6 rounds) | 69,311–93,312 µs | 1,043–1,353 µs |
| text, 1,000,000 bytes | 476,972–513,636 µs (6 rounds) | not run | 29,636–31,650 µs |
| all `a`, 2,000 bytes | 130–162 µs (11 rounds) | 13,568–14,723 µs | |
| all `a`, 8,000 bytes | 709–800 µs (13 rounds) | 218,939–230,527 µs | |

```java
import java.util.*;
// times the rotation sort (prefix doubling vs comparing whole rotations) and the inverse; uses BwtLab's methods
public class BwtTimed {
    static long best(Runnable r, int reps) { long b = Long.MAX_VALUE; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, System.nanoTime() - t); } return b; }
    public static void main(String[] a) {
        for (int n : new int[]{10_000, 100_000, 1_000_000}) {
            byte[] tx = BwtLab.text(new Random(119), n); for (int w = 0; w < 3; w++) BwtLab.sortRotations(tx);
            long d = best(() -> BwtLab.sortRotations(tx), 5); int[] sa = BwtLab.sortRotations(tx); BwtLab.Bwt t = BwtLab.bwt(tx, sa);
            long inv = best(() -> BwtLab.inverse(t), 5);
            String nv = n <= 100_000 ? String.format("%,d us", best(() -> BwtLab.naiveRotations(tx), 3) / 1000) : "(not run)";
            System.out.printf("text %,9d bytes: doubling %,9d us (%d rounds), naive %s, inverse %,d us%n", n, d / 1000, BwtLab.rounds, nv, inv / 1000);
        }
        for (int n : new int[]{2_000, 8_000}) {
            byte[] aa = new byte[n]; Arrays.fill(aa, (byte) 'a');
            long d = best(() -> BwtLab.sortRotations(aa), 5), nv = best(() -> BwtLab.naiveRotations(aa), 2);
            System.out.printf("all 'a' %,6d bytes: doubling %,d us (%d rounds), naive %,d us%n", n, d / 1000, BwtLab.rounds, nv / 1000);
        }
    }
}
```

Real output (JDK 21):

```text
text    10,000 bytes: doubling     4,370 us (5 rounds), naive 4,661 us, inverse 351 us
text   100,000 bytes: doubling    38,817 us (6 rounds), naive 93,312 us, inverse 1,225 us
text 1,000,000 bytes: doubling   477,906 us (6 rounds), naive (not run), inverse 31,042 us
all 'a'  2,000 bytes: doubling 130 us (11 rounds), naive 14,221 us
all 'a'  8,000 bytes: doubling 741 us (13 rounds), naive 224,351 us
```

What it shows:
- On text, naive comparisons stop after a few bytes, so naive is only about 1.2–2.4× slower here (compare the columns). On all-`a`, every comparison reads the whole rotation: 4× the input made naive about **15–17×** slower (O(n²) per sort), while doubling just adds rounds.
- The inverse is O(n) and much faster than the sort; its time grows faster than n at 1 MB because the LF walk jumps around memory (cache misses).
- **Memory** (worked out, not measured): the doubling sort holds `sa`, `rank`, `tmp` (3 × 4 bytes) and `key` (8 bytes) per input byte: **20n**, so 18 MB for a 900,000-byte block. The inverse needs L plus LF: 5n.

## 11. Extensibility: likely follow-ups
- **An end marker instead of a primary index:** append a unique byte `$` smaller than all others (in practice an extra symbol 256). Then sorting rotations = sorting suffixes = building a **suffix array**, and the marker's row is the start.
- **Faster sorts:** suffix arrays in O(n) (SA-IS, from memory) or bzip2's own tuned sort with a fallback for repetitive blocks (from memory).
- **Searching without decompressing (FM-index):** with the marker, all rows starting with pattern P form one range of rows. Go backwards through P: `lo = C[c] + rank(c, lo)`, `hi = C[c] + rank(c, hi)`, where `rank(c, i)` = c's in L above row i. The range size is the number of matches. The practice set's C6 does it. Genome aligners use this (from memory).
- **Blocks in parallel:** each block is independent, so compress them on separate threads (pbzip2 does, from memory).
- **A first run-length step:** bzip2 shortens runs of 4+ equal bytes before the BWT, originally to protect the sort from long runs (from memory).
- **Streaming:** read 900 k, compress, write a block header with its CRC (Backend Day 105), repeat.

## 12. Common mistakes
1. **Sorting suffixes instead of rotations** without an end marker: the column can't be undone.
2. **Forgetting the primary index:** you get a rotation of the input back.
3. **Signed bytes:** `s[i]` without `& 0xFF` sorts 0x80–0xFF before 0x00.
4. **Naive comparison sort in production:** fine on text, catastrophic on `aaaa…` (n² work).
5. **Stopping the doubling early:** stopping at k ≥ n/2 instead of 2k ≥ n misses some long repeats (`STOP_AT_HALF`: 151 inputs, all with long repeated stretches).
6. **C counting "≤ c" instead of "< c":** every LF is off by one group.
7. **Numbering the k-th c from the bottom:** the LF mapping must be stable top to bottom.
8. **Testing only round trips:** a transposing MTF round-trips perfectly and is still the wrong format. Compare with a second implementation or a reference.
9. **Plain binary run lengths:** `0` and `00` collide; use bijective base 2.
10. **Dropping the final run** when a block ends in zeros.
11. **Assuming the LF walk visits every row:** on periodic inputs it doesn't, and that's fine; don't "detect" it as corruption.

## 13. Every-corner checklist
- [ ] Empty input: L empty, primary 0, inverse empty. 1 byte: L = the byte, primary 0.
- [ ] All the same byte: every rotation equal; doubling stops at 2k ≥ n; primary 0; LF is the identity.
- [ ] Periodic (`abcabc`): ties by index; several LF cycles; output still right.
- [ ] Bytes 0x00 and 0xFF in the same block; values on both sides of 0x80.
- [ ] Rotations wrap: `(i + k) % n` (in `long` if i + k could overflow).
- [ ] Packing: rank and index each below 2²¹, or use two sorts / a comparator.
- [ ] C[c] = count of bytes < c; LF stable top to bottom.
- [ ] MTF: list of 256, move to position 0; decoder does the same moves.
- [ ] Zero runs: 1 = A, 2 = B, 3 = AA, 4 = BA, …; run at the very end flushed; other values + 1.
- [ ] Tests: a naive sort, round trips at every stage, a second MTF, a run-code table, an independent program in another language, planted bugs.

## 14. Interview questions with answers
1. **What is the BWT?** Sort all rotations of a block; output the last column and the row of the original.
2. **Why does it help compression?** Rows are sorted by what **follows** each position, so bytes that precede the same context (like the `t` before `he `) land together; the last column has long runs and few different bytes locally.
3. **Why can it be undone?** The first column is just the sorted last column, and the k-th c in L is the same byte as the k-th c in F (both orders are "by what follows"). That's the LF mapping; walking it from the primary row rebuilds the input backwards.
4. **Cost?** Naive O(n² log n) worst case; prefix doubling O(n log² n) (O(n log n) with radix sort); suffix-array algorithms O(n). The inverse is O(n) time and O(n) space.
5. **What does move-to-front do?** Turns "the same byte as a moment ago" into 0 and "a recent byte" into a small number, so the output has a few very common symbols.
6. **Why RUNA/RUNB?** Long runs of 0 become about log₂(r) symbols; bijective base 2 gives each length exactly one code without a separate length field.
7. **Is BWT compression?** No: the output is the same size (plus the index). MTF, run coding and Huffman do the compressing.
8. **Why is bzip2 slower than gzip?** Sorting a 900 k block is much more work than LZ77 hashing; decompression is faster than compression but still slower than gzip's (from memory).
9. **What's the FM-index?** The BWT with counts that let you count and find a pattern in compressed text by backward search, in O(length of the pattern) rank queries.
10. **What happens with a periodic block?** Equal rotations; the column is still the same whichever order they're in; the primary index needs a fixed tie rule; the inverse still works.

## 15. Scenario-based questions
1. **"Our compressor takes minutes on a file of zeros."** A comparison sort of rotations does n² work on long runs. Use prefix doubling or a suffix-array algorithm, or shorten runs first (bzip2's first step).
2. **"Decompressed files come out rotated."** The primary index is wrong or not stored (off by one, or the row of rotation 1).
3. **"Our MTF passes all round-trip tests but another decoder reads our files wrong."** You implemented a variant (like transpose). Test against a reference implementation, not only against yourself.
4. **"Files that end in many zero bytes lose their tail."** The final zero run isn't flushed at end of block.
5. **"We need to grep 50 GB of compressed logs often."** An FM-index: count and locate matches without decompressing, at the cost of building it once.
6. **"Bytes above 127 come out scrambled when a C tool reads our blocks."** Java compared signed bytes; mask with `& 0xFF`.

## 16. Quick revision
- BWT = sort all rotations, keep the last column + the primary row; same size, more runs.
- Inverse: C[c] = bytes < c; LF[j] = C[L[j]] + (L[j]'s seen above j); walk n times from the primary row, writing backwards.
- Sort fast: prefix doubling, keys (rank[i], rank[(i + k) % n], i); stop when all ranks differ or 2k ≥ n; ties by index.
- MTF: position, then move to front; runs → zeros. Zero runs: bijective base 2 with A = 1, B = 2, least significant first; other v → v + 1.
- Corners: empty, 1 byte, all equal, periodic, signed bytes, the last run, the primary index.
- Test: a naive sort, round trips, a second MTF, a run-code table, another language, planted bugs.
