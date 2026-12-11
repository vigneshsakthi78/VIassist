# Backend Day 105: How CRC32 and CRC32C Work Inside (A CRC is the **remainder of a polynomial division over bits**, where subtraction is XOR. Done one bit at a time it is a shift and a conditional XOR; a **256-entry table** does eight of those steps in one lookup; **eight tables** ("slicing by 8") do eight bytes per round, which is exactly the Java loop inside `java.util.zip.CRC32C`. On this machine both `CRC32` and `CRC32C` are replaced by **CPU instructions** (carry-less multiply) and run at about 13,682–27,525 MB/s. A CRC catches every single-bit error, every burst up to 32 bits and, for messages of a few hundred bytes, every error of up to 4 bits; but it is **linear**, so anyone can make any message have any CRC by appending 4 bytes. `Adler32` is two running sums instead, faster to write but weaker. Rebuilt, checked against the JDK and against Python's zlib.)

**Goal:**
- Know what a CRC computes (the remainder of the message, seen as a polynomial over bits, divided by a fixed 33-bit polynomial) and the three extra conventions every real CRC-32 has: bits taken **lowest first** (so the polynomial is mirrored, `0xEDB88320`), the register **starts at all ones**, and the result is **inverted** at the end.
- Be able to run one table step by hand (CRC32 of `"1"` is `83dcefb7`), and explain the table and the slicing-by-8 loop well enough to write them.
- Know the two polynomials in the JDK: `CRC32` (IEEE 802.3, used by zip, gzip, PNG and Ethernet) and `CRC32C` (Castagnoli, used by iSCSI, ext4, Btrfs and Kafka's record batches, as I know them), and why CRC32C is the better choice for new formats (it caught all 4-bit errors in 512-byte messages here; CRC32 missed 1,232 patterns).
- Know what a CRC is **not**: a hash for hash tables (it's fine there, actually), a fingerprint against an attacker (it's not: the lab forges one in 4 bytes), or a guarantee that a large file is intact against everything (it's a 1-in-4-billion check for random damage).
- Know the costs: the JDK's CRCs at about 13,682–27,525 MB/s with intrinsics, `Adler32` about 2,185–3,579 MB/s, a plain table loop about 429–466 MB/s, and SHA-256 about 1,421–1,641 MB/s.
- Ready for: "How does a CRC work?", "CRC vs checksum vs hash?", "Which errors does CRC32 detect?", "How would you checksum a file in parallel?", "Why did the zip say the file is fine but it was tampered with?", "Why does Kafka use CRC32C?".

**Run:** `javac CrcLab.java && java CrcLab` on JDK 21 (about 15 s: the numbers inside, a dry run, a forgery, a combine, 13 hand cases, 200,000 random cases against the JDK, an exact count of undetected error patterns, all short bursts, and 9 planted bugs). The timed part uses the lab's classes: `javac CrcLab.java CrcTimed.java && java CrcTimed` (about 20 s; it starts a second JVM with the CRC intrinsics switched off).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs (with `pclmulqdq`, AVX-512 and SHA extensions) that other programs may share. The JDK source isn't on the box. I read `java.util.zip.CRC32C` with `javap -c -p` (its `updateBytes`, `getValue`, `reset` and the static table builder); `CRC32` and `Adler32` call native code (`updateBytes0`, `updateBytes`), so for those the JDK class is only the reference, not something I could read.
- **Where the rebuild is mine, not the JDK's:** the JDK's 8-byte loop reads with `Unsafe.getLong` after aligning the memory address to 8; I read with a little-endian `VarHandle` and align the index the same way (assuming the usual 16-byte array header), so the same bytes go through the same loops. The slicing loop, its tables and its "fewer than 8 left → byte loop" rule (`off < end - 8`) follow the bytecode. The combine is zlib's `crc32_combine` algorithm as I know it; the forgery is a standard trick.
- `CrcLab` printed the same output on 6 runs (md5 `72c755ad`), and the pasted output is a 7th.
- **The checks, with the JDK as the reference:**
  - **13 hand cases:** the published check values for `"123456789"` (`cbf43926`, `e3069283`, `091e01de`), the three CRC32C test vectors from RFC 3720, empty inputs, `"The quick brown fox…"`, and 6,000 bytes of `0xff` for Adler32 (past zlib's 5,552-byte block). Both the rebuild and the JDK pass all 13.
  - **200,000 random cases** (seed 1050): random bytes, all `0xff`, letters or mostly zeros, lengths up to 12,000, random sub-ranges; my bit-by-bit, one-table and sliced CRC32 and CRC32C, my Adler32, the same bytes fed in random pieces (including single `update(int)` calls), `combine` at a random split, a forgery to a random target, and the JDK's heap path against its direct-`ByteBuffer` path. **0 differences in every column.**
  - **9 planted bugs** must each change at least one case.
- **A second, independent check, with Python 3.13:** `java CrcLab dump 1500` prints 1,500 random messages (856,846 bytes) with the rebuild's results, plus the error-pattern counts for 32- and 128-byte messages. `xcheck.py` recomputes CRC32 and Adler32 with Python's `zlib` module (the C zlib library), CRC32C with its own bit-by-bit code, checks the combine and the forgery with `zlib.crc32`, and recounts the undetected patterns using linearity. **0 differences**, and every planted bug differs (section 3).
- `CrcTimed`'s numbers are ranges over 7 runs (6 plus the one pasted), each the best of 5 after 3 warm-up rounds; its "same values" line was true on every run.
- **What I changed after a run:**
  - My first Adler32 failed the 6,000 × `0xff` hand case and 853 random cases. zlib's 5,552-byte block is chosen so the sums fit in **32 unsigned bits**; a Java `int` is signed, so the second sum went negative before the `%`. It now uses `Integer.remainderUnsigned`. This is a real porting trap, so section 7 lists it.
  - I tidied one expression in the hand-case loop (it recomputed the expected value inline) without changing what it checks.
  - I added the second JVM with intrinsics off after seeing the 25 GB/s figures, to show what the JDK does without the CPU instructions.
  - The md5 runs were after all of these.

## 1. Simple explanation
> **In one line:** treat the message as one huge binary number, divide it by a fixed 33-bit number using XOR instead of subtraction, and keep the 32-bit remainder; a table lets you divide a whole byte at a time.
>
> **Picture:** long division at school, but with no borrowing: at each step, if the leading digit is 1, write the divisor under it and XOR. What's left at the end is the remainder, and any small change to the number changes the remainder.

**The register picture (the way code does it, bits lowest first):**

```text
state = 0xFFFFFFFF                                  start with all ones
for each byte b:
    state ^= b                                       mix the byte into the low 8 bits
    repeat 8 times:
        if (state & 1) state = (state >>> 1) ^ 0xEDB88320    a 1 falls out: subtract (XOR) the divisor
        else           state =  state >>> 1                  a 0 falls out: nothing to subtract
crc = ~state                                         invert at the end
```

**Why those three conventions?** Mirrored bits match serial hardware, which sends the lowest bit first. Starting at all ones makes leading zero bytes count (with a zero start, `00 00 01` and `01` would have the same CRC). The final inversion makes the CRC of a message followed by its own CRC a fixed constant, which hardware checks easily.

**The table:** the 8 inner steps depend only on the low 8 bits of `state ^ b`, so precompute them for all 256 values: `table[i]` = run the 8 steps on `i`. Then one step per byte:

```java
state = (state >>> 8) ^ table[(state ^ b) & 0xFF];
```

**Dry run: CRC32 of `"1"` (byte 0x31)**, printed by the program:

| Step | Value |
|---|---|
| start | `state = 0xffffffff` |
| index | `(0xffffffff ^ 0x31) & 0xff = 0xce` |
| shift | `0xffffffff >>> 8 = 0x00ffffff` |
| lookup and XOR | `0x00ffffff ^ table[0xce] = 0x7c231048` |
| invert | `~0x7c231048 = 0x83dcefb7`, the same as `java.util.zip.CRC32` |

**Slicing by 8:** `table[k][i]` is the effect of byte `i` followed by `k` zero bytes. XOR the next 8 bytes into the state (4 into the state, 4 kept aside), and 8 independent lookups give the state after all 8 bytes. The lookups don't depend on each other, so the CPU does them in parallel. That's the loop in `CRC32C.updateBytes`:

```java
c ^= lo;                                                            // bytes 0-3, little-endian
c = t7[c & 0xFF] ^ t6[(c >>> 8) & 0xFF] ^ t5[(c >>> 16) & 0xFF] ^ t4[c >>> 24]
  ^ t3[hi & 0xFF] ^ t2[(hi >>> 8) & 0xFF] ^ t1[(hi >>> 16) & 0xFF] ^ t0[hi >>> 24];   // bytes 4-7
```

**Adler32** is different: `a` = 1 + the sum of the bytes, `b` = the sum of the `a`s, both mod 65,521 (the largest prime below 2^16), result `b << 16 | a`. It is cheap but weak on short messages: with few bytes, `a` and `b` stay small and use only part of the 32 bits.

## 2. Key definitions

| Term | Meaning |
|---|---|
| **CRC** | Cyclic redundancy check: the remainder of the message polynomial (times x^32) divided by a generator polynomial, over GF(2) |
| **GF(2)** | Arithmetic on bits where `+` and `−` are both XOR and there are no carries |
| **Generator polynomial** | The divisor. CRC-32: `0x04C11DB7` (x^32 is implied); CRC-32C: `0x1EDC6F41` |
| **Reflected (mirrored)** | Bits processed lowest first; the polynomial is bit-reversed: `0xEDB88320`, `0x82F63B78` |
| **Init / xorout** | The starting register (`0xFFFFFFFF`) and the final XOR (`0xFFFFFFFF`) |
| **Check value** | The CRC of ASCII `"123456789"`, used to identify a CRC variant: CRC-32 `cbf43926`, CRC-32C `e3069283` |
| **Syndrome** | Here: how much one flipped bit changes the CRC. An error is missed when the syndromes of its bits XOR to 0 |
| **Hamming distance (HD)** | The fewest flipped bits that can go unnoticed. HD 5 means every error of 1–4 bits is caught |
| **Burst error** | Errors confined to a run of bits (first and last bit wrong, anything in between) |
| **Intrinsic** | A method the JIT replaces with hand-written machine code, here using `pclmulqdq` (carry-less multiply) or the SSE4.2 `crc32` instruction |
| **Adler-32** | Two sums mod 65,521; used inside the zlib format |
| **Checksum (interface)** | `java.util.zip.Checksum`: `update(int)`, `update(byte[], off, len)`, `update(ByteBuffer)`, `getValue()`, `reset()` |

## 3. The program: CRC32, CRC32C and Adler32 rebuilt and compared with the JDK
> **In one line:** three ways to compute the same CRC agree with the JDK on 200,000 random cases; Python's zlib agrees on 1,500 more; the exact count of undetected error patterns shows where CRC32C beats CRC32; every planted bug breaks something.
>
> **Picture:** three people adding the same column of numbers: one digit by digit, one with a times table, one eight digits at a time, and the totals match the calculator.

```java
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.Adler32;
import java.util.zip.CRC32;
import java.util.zip.CRC32C;
import java.util.zip.Checksum;

// CRC32, CRC32C and Adler32 rebuilt: bit by bit, a byte at a time with one table, 8 bytes at a time with 8 tables (as java.util.zip.CRC32C does it
// in Java), Adler32 with deferred modulo, zlib's crc32_combine, and a 4-byte forgery. Checked against the JDK classes; error detection measured.
public class CrcLab {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final int CRC32_POLY = 0x04C11DB7, CRC32C_POLY = 0x1EDC6F41;                  // as usually written: x^32 is implied
    static final VarHandle LE_LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    // ---------- tables: t[0] is the classic byte table; t[k][i] = the effect of byte i followed by k zero bytes ----------
    static int[][] tables(int poly) {
        int rev = bug("TABLE_UNREVERSED_POLY") ? poly : Integer.reverse(poly);       // the bits go lowest first, so the polynomial is mirrored
        int[][] t = new int[8][256];
        for (int i = 0; i < 256; i++) { int c = i; for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? (c >>> 1) ^ rev : c >>> 1; t[0][i] = c; }
        for (int i = 0; i < 256; i++) { int c = t[0][i]; for (int k = 1; k < 8; k++) { c = t[0][c & 0xFF] ^ (c >>> 8); t[k][i] = c; } }
        return t;
    }

    // ---------- three ways to run the same CRC; state is kept inverted, as CRC32C does (reset = -1, value = ~state) ----------
    static final class Crc implements Checksum {
        final int poly; final int[][] t; int state; final int mode;                   // mode 0 = bit by bit, 1 = one table, 8 = slicing by 8
        Crc(int poly, int mode) { this.poly = poly; this.mode = mode; t = tables(poly); reset(); }
        public void reset() { state = bug("INIT_ZERO") ? 0 : -1; }
        public long getValue() { return (bug("NO_FINAL_XOR") ? state : ~state) & 0xFFFFFFFFL; }
        public void update(int b) { byte[] one = {(byte) b}; update(one, 0, 1); }   // only the low 8 bits count
        public void update(byte[] b, int off, int len) {
            Objects.checkFromIndexSize(off, len, b.length);
            state = mode == 0 ? bitwise(state, b, off, off + len) : mode == 1 ? byTable(state, b, off, off + len) : sliced(state, b, off, off + len);
        }
        int bitwise(int c, byte[] b, int off, int end) {
            int rev = Integer.reverse(poly);
            for (int i = off; i < end; i++) { c ^= b[i] & 0xFF; for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? (c >>> 1) ^ rev : c >>> 1; }
            return c;
        }
        int byTable(int c, byte[] b, int off, int end) {                              // Sarwate (1988): one lookup per byte
            int[] t0 = t[0];
            for (int i = off; i < end; i++) c = (bug("SIGNED_SHIFT") ? c >> 8 : c >>> 8) ^ t0[(c ^ b[i]) & 0xFF];
            return c;
        }
        // The loop from java.util.zip.CRC32C.updateBytes (JDK 21 bytecode), on a little-endian machine. The JDK reads with Unsafe.getLong after
        // aligning the address to 8; a VarHandle allows any index, but the same alignment step is kept so the same bytes go through each loop.
        int sliced(int c, byte[] b, int off, int end) {
            if (end - off >= 8) {
                int align = (8 - ((16 + off) & 7)) & 7;                                 // 16 = the array header size on this 64-bit JVM
                for (int lim = off + align; off < lim; off++) c = (c >>> 8) ^ t[0][(c ^ b[off]) & 0xFF];
                int[] t0 = t[0], t1 = t[1], t2 = t[2], t3 = t[3], t4 = t[4], t5 = t[5], t6 = t[6], t7 = t[7];
                if (bug("SLICE_TABLE_ORDER")) { int[] x = t0; t0 = t7; t7 = x; x = t1; t1 = t6; t6 = x; x = t2; t2 = t5; t5 = x; x = t3; t3 = t4; t4 = x; }
                for (; off < end - 8; off += 8) {                                       // "<", as in the JDK: exactly 8 left go to the byte loop
                    long v = (long) LE_LONG.get(b, off); int lo = (int) v, hi = (int) (v >>> 32);
                    c ^= lo;
                    c = t7[c & 0xFF] ^ t6[(c >>> 8) & 0xFF] ^ t5[(c >>> 16) & 0xFF] ^ t4[c >>> 24]
                      ^ t3[hi & 0xFF] ^ t2[(hi >>> 8) & 0xFF] ^ t1[(hi >>> 16) & 0xFF] ^ t0[hi >>> 24];
                }
            }
            if (bug("SLICE_TAIL_SKIPPED")) return c;
            for (; off < end; off++) c = (c >>> 8) ^ t[0][(c ^ b[off]) & 0xFF];
            return c;
        }
    }

    // ---------- Adler32: two sums mod 65521, the modulo deferred for up to 5552 bytes (zlib's NMAX) ----------
    static final class Adler implements Checksum {
        static final int MOD = 65521, NMAX = 5552; int a = 1, b = 0;
        public void reset() { a = 1; b = 0; }
        public long getValue() { return ((long) b << 16) | a; }
        public void update(int x) { update(new byte[]{(byte) x}, 0, 1); }
        public void update(byte[] d, int off, int len) {
            Objects.checkFromIndexSize(off, len, d.length);
            int m = bug("ADLER_MOD_65536") ? 65536 : MOD;
            while (len > 0) {
                int n = Math.min(len, NMAX); len -= n;                                   // 5552 bytes of 255 can't overflow 32 unsigned bits before the modulo
                for (int i = 0; i < n; i++) { if (bug("ADLER_B_BEFORE_A")) { b += a; a += d[off++] & 0xFF; } else { a += d[off++] & 0xFF; b += a; } }
                a = Integer.remainderUnsigned(a, m); b = Integer.remainderUnsigned(b, m);   // b can pass 2^31 within 5552 bytes: zlib's sums are unsigned
            }
        }
    }

    // ---------- zlib's crc32_combine: crc(A+B) from crc(A), crc(B) and len(B), with 32x32 bit matrices over GF(2) ----------
    static int times(int[] mat, int vec) { int sum = 0; for (int i = 0; vec != 0; i++, vec >>>= 1) if ((vec & 1) != 0) sum ^= mat[i]; return sum; }
    static void square(int[] sq, int[] mat) { for (int n = 0; n < 32; n++) sq[n] = times(mat, mat[n]); }
    static long combine(long crc1, long crc2, long len2, int poly) {
        if (bug("COMBINE_LEN_BITS")) len2 *= 8;
        if (len2 <= 0) return crc1;
        int[] even = new int[32], odd = new int[32]; int c1 = (int) crc1;
        odd[0] = Integer.reverse(poly); for (int n = 1, row = 1; n < 32; n++, row <<= 1) odd[n] = row;   // the operator for one zero bit
        square(even, odd); square(odd, even);                                           // two zero bits, then four
        do {                                                                            // apply len2 zero bytes: square up to 8, 16, 32... bits
            square(even, odd); if ((len2 & 1) != 0) c1 = times(even, c1); len2 >>= 1;
            if (len2 == 0) break;
            square(odd, even); if ((len2 & 1) != 0) c1 = times(odd, c1); len2 >>= 1;
        } while (len2 != 0);
        return (c1 ^ crc2) & 0xFFFFFFFFL;
    }

    // ---------- forging: 4 bytes appended to any message give any CRC32 you like ----------
    static byte[] forge(long crcOfMessage, long target, int poly) {
        int[] t = tables(poly)[0]; int[] byTop = new int[256]; for (int i = 0; i < 256; i++) byTop[t[i] >>> 24] = i;   // top bytes of the table are all different
        int r = ~(int) target; int[] idx = new int[4];
        for (int k = 3; k >= 0; k--) { idx[k] = byTop[r >>> 24]; r = (r ^ t[idx[k]]) << 8; }   // which table rows the last 4 steps must use
        int reg = ~(int) crcOfMessage; byte[] out = new byte[4];
        for (int k = 0; k < 4; k++) { out[k] = (byte) ((reg ^ idx[k]) & 0xFF); reg = (reg >>> 8) ^ t[idx[k]]; }   // pick each byte to hit that row
        return out;
    }

    static long jdk(Checksum c, byte[] b) { c.reset(); c.update(b, 0, b.length); return c.getValue(); }
    static long mine(Checksum c, byte[] b) { c.reset(); c.update(b, 0, b.length); return c.getValue(); }
    static String hex(long v) { return String.format("%08x", v); }
    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }

    // ---------- error detection: which error patterns a CRC can't see ----------
    // A CRC is linear: crc(m ^ e) differs from crc(m) by rawcrc(e) (init 0, no final xor). An error is missed exactly when the xor of the
    // "syndromes" of its flipped bits is 0. Bits of the 32-bit check value itself have syndrome 1 << j.
    static int[] syndromes(int poly, int bytes) {
        int[] t = tables(poly)[0]; int n = bytes * 8 + 32; int[] s = new int[n];
        for (int p = 0; p < bytes * 8; p++) {
            int c = 0; for (int i = 0; i < bytes; i++) { int byt = i == p / 8 ? 1 << (p % 8) : 0; c = (c >>> 8) ^ t[(c ^ byt) & 0xFF]; } s[p] = c;
        }
        for (int j = 0; j < 32; j++) s[bytes * 8 + j] = 1 << j;
        return s;
    }
    static long[] undetected(int[] s) {                                                // missed 1-, 2-, 3- and 4-bit error patterns
        int n = s.length; long one = 0, two = 0, three = 0, four = 0;
        for (int x : s) if (x == 0) one++;
        int[] sorted = s.clone(); Arrays.sort(sorted);
        for (int i = 1; i < n; i++) if (sorted[i] == sorted[i - 1]) two++;
        int[] pairs = new int[n * (n - 1) / 2]; int k = 0;
        for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) pairs[k++] = s[i] ^ s[j];
        for (int x : pairs) if (Arrays.binarySearch(sorted, x) >= 0) three++;          // each missed triple is found from its 3 pairs
        Arrays.sort(pairs);
        for (int i = 0, j; i < pairs.length; i = j) { j = i; while (j < pairs.length && pairs[j] == pairs[i]) j++; long r = j - i; four += r * (r - 1) / 2; }
        return new long[]{one, two, three / 3, four / 3};                               // each missed 4-set is 3 equal pairs of pairs
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { if (args.length > 2) BUGS.add(args[2]); dump(Integer.parseInt(args[1])); return; }
        System.out.println("== the numbers inside ==");
        System.out.println("CRC32 polynomial 0x" + Integer.toHexString(CRC32_POLY) + ", mirrored 0x" + Integer.toHexString(Integer.reverse(CRC32_POLY)) + "; CRC32C 0x" + Integer.toHexString(CRC32C_POLY) + ", mirrored 0x" + Integer.toHexString(Integer.reverse(CRC32C_POLY)));
        int[][] t32 = tables(CRC32_POLY), t32c = tables(CRC32C_POLY);
        System.out.println("CRC32 table[1] = 0x" + Integer.toHexString(t32[0][1]) + ", table[128] = 0x" + Integer.toHexString(t32[0][128]) + ", table[255] = 0x" + Integer.toHexString(t32[0][255]) + "; CRC32C table[1] = 0x" + Integer.toHexString(t32c[0][1]));
        System.out.println("8 tables x 256 ints = " + 8 * 256 * 4 + " bytes per polynomial; table[1] row 1..7 for CRC32: " + Arrays.stream(t32).skip(1).map(r -> Integer.toHexString(r[1])).toList());
        byte[] nine = ascii("123456789");
        System.out.println("dry run, CRC32 of \"1\" (0x31): state 0xffffffff, index (0xffffffff ^ 0x31) & 0xff = 0x" + Integer.toHexString((0xffffffff ^ 0x31) & 0xff) + ", state = 0x00ffffff ^ table[0xce] = 0x" + Integer.toHexString((0xffffffff >>> 8) ^ t32[0][0xce]) + ", value = ~state = 0x" + Integer.toHexString(~((0xffffffff >>> 8) ^ t32[0][0xce])) + " (JDK: " + hex(jdk(new CRC32(), ascii("1"))) + ")");
        System.out.println("check values for \"123456789\": CRC32 " + hex(jdk(new CRC32(), nine)) + ", CRC32C " + hex(jdk(new CRC32C(), nine)) + ", Adler32 " + hex(jdk(new Adler32(), nine)));
        System.out.println("CRC32 keeps the finished value in its field (getValue = crc & 0xffffffff); CRC32C keeps it inverted (reset sets -1, getValue returns ~crc)");
        Checksum u = new CRC32(); u.update(0x131); long a1 = u.getValue(); u.reset(); u.update(0x31);
        System.out.println("update(int) uses only the low 8 bits: update(0x131) " + hex(a1) + " = update(0x31) " + hex(u.getValue()));
        byte[] m = ascii("pay 100 to alice;"); long target = jdk(new CRC32(), ascii("pay 900 to mallory;"));
        byte[] fx = forge(jdk(new CRC32(), m), target, CRC32_POLY); byte[] forged = Arrays.copyOf(m, m.length + 4); System.arraycopy(fx, 0, forged, m.length, 4);
        System.out.println("forgery: CRC32(\"pay 900 to mallory;\") = " + hex(target) + "; \"pay 100 to alice;\" + 4 bytes " + HexFormat.of().formatHex(fx) + " -> CRC32 " + hex(jdk(new CRC32(), forged)) + " (JDK)");
        byte[] ab = ascii("hello, world"); long ca = jdk(new CRC32(), Arrays.copyOf(ab, 7)), cb = jdk(new CRC32(), Arrays.copyOfRange(ab, 7, 12));
        System.out.println("combine: crc(\"hello, \") " + hex(ca) + ", crc(\"world\") " + hex(cb) + " -> " + hex(combine(ca, cb, 5, CRC32_POLY)) + "; crc(\"hello, world\") " + hex(jdk(new CRC32(), ab)));

        System.out.println("== hand cases ==");
        Object[][] hand = {
            {"CRC32 \"123456789\"", 32, nine, 0xcbf43926L}, {"CRC32C \"123456789\"", 0, nine, 0xe3069283L}, {"Adler32 \"123456789\"", 1, nine, 0x091e01deL},
            {"CRC32 empty", 32, new byte[0], 0L}, {"CRC32C empty", 0, new byte[0], 0L}, {"Adler32 empty", 1, new byte[0], 1L},
            {"CRC32 quick brown fox", 32, ascii("The quick brown fox jumps over the lazy dog"), 0x414fa339L},
            {"CRC32C 32 zero bytes (RFC 3720)", 0, new byte[32], 0x8a9136aaL}, {"CRC32C 32 x 0xff (RFC 3720)", 0, filled(32, 0xff), 0x62a8ab43L},
            {"CRC32C 0..31 (RFC 3720)", 0, ramp(32), 0x46dd794eL}, {"Adler32 \"Wikipedia\"", 1, ascii("Wikipedia"), 0x11e60398L},
            {"CRC32 one zero byte", 32, new byte[1], 0xd202ef8dL}, {"Adler32 6000 x 0xff (past NMAX)", 1, filled(6000, 0xff), -1L}};
        int okMine = 0, okJdk = 0;
        for (Object[] h : hand) {
            int kind = (int) h[1]; byte[] d = (byte[]) h[2]; long want = (long) h[3];
            long j = jdk(kind == 32 ? new CRC32() : kind == 0 ? new CRC32C() : new Adler32(), d);
            if (want < 0) want = adlerSlow(d);
            long[] got = kind == 1 ? new long[]{mine(new Adler(), d)} : new long[]{mine(new Crc(kind == 32 ? CRC32_POLY : CRC32C_POLY, 0), d), mine(new Crc(kind == 32 ? CRC32_POLY : CRC32C_POLY, 1), d), mine(new Crc(kind == 32 ? CRC32_POLY : CRC32C_POLY, 8), d)};
            final long w = want; boolean allMine = Arrays.stream(got).allMatch(g -> g == w);
            if (allMine) okMine++; if (j == want) okJdk++;
            System.out.println("  " + h[0] + " = " + hex(want) + (allMine ? "" : " REBUILD WRONG") + (j == want ? "" : " JDK DIFFERS " + hex(j)));
        }
        System.out.println("hand cases: rebuild " + okMine + " of " + hand.length + ", JDK " + okJdk + " of " + hand.length);
        long[] r = randomChecks(200_000, 1050);
        System.out.printf("200,000 random cases vs the JDK: CRC32 bitwise %d, by table %d, sliced %d; CRC32C bitwise %d, by table %d, sliced %d; Adler32 %d; streamed in pieces %d; combine %d; forgery %d; JDK heap vs direct buffer %d differences%n",
            r[0], r[1], r[2], r[3], r[4], r[5], r[6], r[7], r[8], r[9], r[10]);

        System.out.println("== error detection (codeword = message + 32 check bits; counts of error patterns NOT detected) ==");
        for (int bytes : new int[]{32, 128, 512}) for (int[] p : new int[][]{{CRC32_POLY}, {CRC32C_POLY}}) {
            int[] s = syndromes(p[0], bytes); long[] und = undetected(s); long n = s.length;
            System.out.printf("  %-6s %3d-byte message (%,d bits): 1-bit %d of %,d, 2-bit %d of %,d, 3-bit %d of %,d, 4-bit %,d of %,d%n", p[0] == CRC32_POLY ? "CRC32" : "CRC32C", bytes, n,
                und[0], n, und[1], n * (n - 1) / 2, und[2], n * (n - 1) * (n - 2) / 6, und[3], n * (n - 1) * (n - 2) * (n - 3) / 24);
        }
        long bursts = 0, missed = 0; byte[] msg = new byte[16]; new Random(7).nextBytes(msg); long base = jdk(new CRC32(), msg);
        for (int len = 1; len <= 16; len++) for (int start = 0; start + len <= 128; start++) for (int mid = 0; mid < (len <= 2 ? 1 : 1 << (len - 2)); mid++) {
            long pat = len == 1 ? 1 : (1L | ((long) mid << 1) | (1L << (len - 1))); byte[] e = msg.clone();
            for (int q = 0; q < len; q++) if ((pat >> q & 1) != 0) { int bit = start + q; e[bit / 8] ^= (byte) (1 << (bit % 8)); }
            bursts++; if (jdk(new CRC32(), e) == base) missed++;
        }
        System.out.printf("  every burst of length 1..16 in a 16-byte message (%,d patterns): CRC32 missed %d%n", bursts, missed);

        System.out.println("== planted bugs ==");
        String[] bugs = {"TABLE_UNREVERSED_POLY", "INIT_ZERO", "NO_FINAL_XOR", "SIGNED_SHIFT", "SLICE_TABLE_ORDER", "SLICE_TAIL_SKIPPED", "ADLER_MOD_65536", "ADLER_B_BEFORE_A", "COMBINE_LEN_BITS"};
        int caught = 0;
        for (String bg : bugs) {
            BUGS.clear(); BUGS.add(bg); int hf = 0;
            for (Object[] h : hand) { int kind = (int) h[1]; byte[] d = (byte[]) h[2]; long want = (long) h[3] >= 0 ? (long) h[3] : adlerSlow(d);
                if (kind == 1) { if (mine(new Adler(), d) != want) hf++; } else { int p = kind == 32 ? CRC32_POLY : CRC32C_POLY; if (mine(new Crc(p, 1), d) != want || mine(new Crc(p, 8), d) != want) hf++; } }
            long[] rb = randomChecks(20_000, 1050); long tot = Arrays.stream(rb).sum(); BUGS.clear();
            if (hf + tot > 0) caught++;
            System.out.printf("%-22s hand cases failing %d, random differences %,d (by table %d, sliced %d, Adler32 %d, combine %d, forgery %d)%n", bg, hf, tot, rb[1] + rb[4], rb[2] + rb[5], rb[6], rb[8], rb[9]);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
    static byte[] filled(int n, int v) { byte[] b = new byte[n]; Arrays.fill(b, (byte) v); return b; }
    static byte[] ramp(int n) { byte[] b = new byte[n]; for (int i = 0; i < n; i++) b[i] = (byte) i; return b; }
    static long adlerSlow(byte[] d) { long a = 1, b = 0; for (byte x : d) { a = (a + (x & 0xFF)) % 65521; b = (b + a) % 65521; } return b << 16 | a; }   // the definition, modulo every byte

    static byte[] randomBytes(Random r) {
        int k = r.nextInt(10); int n = k < 4 ? r.nextInt(17) : k < 8 ? r.nextInt(300) : r.nextInt(12_000);
        byte[] b = new byte[n]; int style = r.nextInt(4);
        for (int i = 0; i < n; i++) b[i] = (byte) (style == 0 ? r.nextInt(256) : style == 1 ? 0xFF : style == 2 ? 'a' + r.nextInt(26) : (r.nextInt(8) == 0 ? r.nextInt(256) : 0));
        return b;
    }
    static long[] randomChecks(int n, long seed) {
        Random r = new Random(seed); long[] bad = new long[11];
        CRC32 j32 = new CRC32(); CRC32C j32c = new CRC32C(); Adler32 jad = new Adler32();
        Crc[] mine32 = {new Crc(CRC32_POLY, 0), new Crc(CRC32_POLY, 1), new Crc(CRC32_POLY, 8)}, mine32c = {new Crc(CRC32C_POLY, 0), new Crc(CRC32C_POLY, 1), new Crc(CRC32C_POLY, 8)}; Adler ad = new Adler();
        for (int i = 0; i < n; i++) {
            byte[] b = randomBytes(r); int off = b.length == 0 ? 0 : r.nextInt(b.length + 1), len = r.nextInt(b.length - off + 1);
            j32.reset(); j32.update(b, off, len); j32c.reset(); j32c.update(b, off, len); jad.reset(); jad.update(b, off, len);
            boolean slowOk = len <= 400;                                                  // bit by bit only on short inputs, to keep the run short
            for (int k = 0; k < 3; k++) { if (k == 0 && !slowOk) continue; Crc c = mine32[k]; c.reset(); c.update(b, off, len); if (c.getValue() != j32.getValue()) bad[k]++;
                Crc d = mine32c[k]; d.reset(); d.update(b, off, len); if (d.getValue() != j32c.getValue()) bad[3 + k]++; }
            ad.reset(); ad.update(b, off, len); if (ad.getValue() != jad.getValue()) bad[6]++;
            Crc s = mine32c[2]; s.reset(); Adler sa = new Adler(); int p = off, end = off + len;           // the same bytes fed in random pieces
            while (p < end) { int q = Math.min(end, p + 1 + r.nextInt(40)); if (r.nextInt(10) == 0) { s.update(b[p]); sa.update(b[p]); q = p + 1; } else { s.update(b, p, q - p); sa.update(b, p, q - p); } p = q; }
            if (s.getValue() != j32c.getValue() || sa.getValue() != jad.getValue()) bad[7]++;
            int cut = len == 0 ? 0 : r.nextInt(len + 1); CRC32 x = new CRC32(), y = new CRC32(); x.update(b, off, cut); y.update(b, off + cut, len - cut);
            CRC32C xc = new CRC32C(), yc = new CRC32C(); xc.update(b, off, cut); yc.update(b, off + cut, len - cut);
            if (combine(x.getValue(), y.getValue(), len - cut, CRC32_POLY) != j32.getValue() || combine(xc.getValue(), yc.getValue(), len - cut, CRC32C_POLY) != j32c.getValue()) bad[8]++;
            long tgt = r.nextLong() & 0xFFFFFFFFL; boolean use32 = r.nextBoolean(); Checksum jc = use32 ? new CRC32() : new CRC32C();
            jc.update(b, off, len); byte[] f = forge(jc.getValue(), tgt, use32 ? CRC32_POLY : CRC32C_POLY); jc.update(f, 0, 4); if (jc.getValue() != tgt) bad[9]++;
            if (i % 10 == 0) { ByteBuffer db = ByteBuffer.allocateDirect(len); db.put(b, off, len).flip(); CRC32C dc = new CRC32C(); dc.update(db); CRC32 d2 = new CRC32(); db.rewind(); d2.update(db);
                if (dc.getValue() != j32c.getValue() || d2.getValue() != j32.getValue()) bad[10]++; }
        }
        return bad;
    }

    // For xcheck.py: random messages with the rebuild's CRC32, CRC32C, Adler32, a split with its combine, and a forgery; then syndromes summary
    static void dump(int n) {
        Random r = new Random(4105); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            byte[] b = randomBytes(r); if (b.length > 3000) b = Arrays.copyOf(b, 3000);
            int cut = r.nextInt(b.length + 1); long tgt = r.nextLong() & 0xFFFFFFFFL;
            long c32 = mine(new Crc(CRC32_POLY, 8), b), c32c = mine(new Crc(CRC32C_POLY, 8), b), c32t = mine(new Crc(CRC32_POLY, 1), b);
            long comb = combine(mine(new Crc(CRC32_POLY, 8), Arrays.copyOf(b, cut)), mine(new Crc(CRC32_POLY, 8), Arrays.copyOfRange(b, cut, b.length)), b.length - cut, CRC32_POLY);
            byte[] f = forge(c32, tgt, CRC32_POLY);
            sb.append(HexFormat.of().formatHex(b)).append(b.length == 0 ? "-" : "").append(' ').append(hex(c32)).append(' ').append(hex(c32t)).append(' ').append(hex(c32c)).append(' ').append(hex(mine(new Adler(), b)))
              .append(' ').append(cut).append(' ').append(hex(comb)).append(' ').append(hex(tgt)).append(' ').append(HexFormat.of().formatHex(f)).append('\n');
        }
        for (int bytes : new int[]{32, 128}) for (int p : new int[]{CRC32_POLY, CRC32C_POLY}) { long[] u = undetected(syndromes(p, bytes)); sb.append("U ").append(p == CRC32_POLY ? "crc32 " : "crc32c ").append(bytes).append(' ').append(u[0]).append(' ').append(u[1]).append(' ').append(u[2]).append(' ').append(u[3]).append('\n'); }
        System.out.print(sb);
    }
}
```

Real output (JDK 21):

```text
== the numbers inside ==
CRC32 polynomial 0x4c11db7, mirrored 0xedb88320; CRC32C 0x1edc6f41, mirrored 0x82f63b78
CRC32 table[1] = 0x77073096, table[128] = 0xedb88320, table[255] = 0x2d02ef8d; CRC32C table[1] = 0xf26b8303
8 tables x 256 ints = 8192 bytes per polynomial; table[1] row 1..7 for CRC32: [191b3141, 1c26a37, b8bc6765, 3d6029b0, cb5cd3a5, a6770bb4, ccaa009e]
dry run, CRC32 of "1" (0x31): state 0xffffffff, index (0xffffffff ^ 0x31) & 0xff = 0xce, state = 0x00ffffff ^ table[0xce] = 0x7c231048, value = ~state = 0x83dcefb7 (JDK: 83dcefb7)
check values for "123456789": CRC32 cbf43926, CRC32C e3069283, Adler32 091e01de
CRC32 keeps the finished value in its field (getValue = crc & 0xffffffff); CRC32C keeps it inverted (reset sets -1, getValue returns ~crc)
update(int) uses only the low 8 bits: update(0x131) 83dcefb7 = update(0x31) 83dcefb7
forgery: CRC32("pay 900 to mallory;") = 64d2c86f; "pay 100 to alice;" + 4 bytes 1ee41260 -> CRC32 64d2c86f (JDK)
combine: crc("hello, ") 11ea5699, crc("world") 3a771143 -> ffab723a; crc("hello, world") ffab723a
== hand cases ==
  CRC32 "123456789" = cbf43926
  CRC32C "123456789" = e3069283
  Adler32 "123456789" = 091e01de
  CRC32 empty = 00000000
  CRC32C empty = 00000000
  Adler32 empty = 00000001
  CRC32 quick brown fox = 414fa339
  CRC32C 32 zero bytes (RFC 3720) = 8a9136aa
  CRC32C 32 x 0xff (RFC 3720) = 62a8ab43
  CRC32C 0..31 (RFC 3720) = 46dd794e
  Adler32 "Wikipedia" = 11e60398
  CRC32 one zero byte = d202ef8d
  Adler32 6000 x 0xff (past NMAX) = a49759ea
hand cases: rebuild 13 of 13, JDK 13 of 13
200,000 random cases vs the JDK: CRC32 bitwise 0, by table 0, sliced 0; CRC32C bitwise 0, by table 0, sliced 0; Adler32 0; streamed in pieces 0; combine 0; forgery 0; JDK heap vs direct buffer 0 differences
== error detection (codeword = message + 32 check bits; counts of error patterns NOT detected) ==
  CRC32   32-byte message (288 bits): 1-bit 0 of 288, 2-bit 0 of 41,328, 3-bit 0 of 3,939,936, 4-bit 0 of 280,720,440
  CRC32C  32-byte message (288 bits): 1-bit 0 of 288, 2-bit 0 of 41,328, 3-bit 0 of 3,939,936, 4-bit 0 of 280,720,440
  CRC32  128-byte message (1,056 bits): 1-bit 0 of 1,056, 2-bit 0 of 557,040, 3-bit 0 of 195,706,720, 4-bit 0 of 51,519,794,040
  CRC32C 128-byte message (1,056 bits): 1-bit 0 of 1,056, 2-bit 0 of 557,040, 3-bit 0 of 195,706,720, 4-bit 0 of 51,519,794,040
  CRC32  512-byte message (4,128 bits): 1-bit 0 of 4,128, 2-bit 0 of 8,518,128, 3-bit 0 of 11,715,265,376, 4-bit 1,232 of 12,081,367,419,000
  CRC32C 512-byte message (4,128 bits): 1-bit 0 of 4,128, 2-bit 0 of 8,518,128, 3-bit 0 of 11,715,265,376, 4-bit 0 of 12,081,367,419,000
  every burst of length 1..16 in a 16-byte message (3,735,551 patterns): CRC32 missed 0
== planted bugs ==
TABLE_UNREVERSED_POLY  hand cases failing 7, random differences 95,065 (by table 30026, sliced 30026, Adler32 0, combine 0, forgery 20000)
INIT_ZERO              hand cases failing 9, random differences 134,690 (by table 40000, sliced 40000, Adler32 0, combine 0, forgery 0)
NO_FINAL_XOR           hand cases failing 9, random differences 134,690 (by table 40000, sliced 40000, Adler32 0, combine 0, forgery 0)
SIGNED_SHIFT           hand cases failing 7, random differences 32,416 (by table 32416, sliced 0, Adler32 0, combine 0, forgery 0)
SLICE_TABLE_ORDER      hand cases failing 6, random differences 26,353 (by table 0, sliced 17768, Adler32 0, combine 0, forgery 0)
SLICE_TAIL_SKIPPED     hand cases failing 7, random differences 48,624 (by table 0, sliced 32416, Adler32 0, combine 0, forgery 0)
ADLER_MOD_65536        hand cases failing 1, random differences 12,728 (by table 0, sliced 0, Adler32 6364, combine 0, forgery 0)
ADLER_B_BEFORE_A       hand cases failing 3, random differences 30,006 (by table 0, sliced 0, Adler32 15003, combine 0, forgery 0)
COMBINE_LEN_BITS       hand cases failing 0, random differences 11,752 (by table 0, sliced 0, Adler32 0, combine 11752, forgery 0)
9/9 planted bugs caught
```

**What the output shows:**
- **The numbers inside:** `table[1] = 0x77073096` and `table[128] = 0xedb88320` (the mirrored polynomial itself: byte 0x80 has one bit, which falls out on the 8th step). 8 tables × 256 ints = 8 KB per polynomial, which fits in the L1 cache.
- **Two kinds of state:** `CRC32` keeps the finished value in its `crc` field and its native code does the inversions; `CRC32C` keeps the register inverted (`reset` stores −1, `getValue` returns `~crc & 0xffffffffL`). Both return a `long` because the value is an unsigned 32-bit number.
- **`update(int)` takes only the low 8 bits:** `update(0x131)` equals `update(0x31)`. It does not add an `int` as 4 bytes.
- **Forgery:** `"pay 100 to alice;"` plus 4 chosen bytes has the same CRC32 as `"pay 900 to mallory;"`. The JDK confirms it. Any CRC check against tampering is worthless: use an HMAC or a signature.
- **Combine:** `crc("hello, ")` and `crc("world")` give `crc("hello, world")` with only the second length, using 32×32 bit matrices (about 2 log2(length) squarings). This lets you checksum the parts of a file in parallel and join the results.
- **Error detection, counted exactly** (every pattern of 1, 2, 3 and 4 flipped bits in the message and its check value):
  - 32- and 128-byte messages: nothing missed by either polynomial, out of up to 51.5 billion 4-bit patterns.
  - **512-byte messages: CRC32 misses 1,232 of 12.1 trillion 4-bit patterns; CRC32C misses none.** That matches the published tables as I remember them (Koopman): CRC-32 keeps HD 5 only up to about 2,974 data bits, CRC-32C keeps HD 6 up to about 5,243. A 512-byte message is 4,096 data bits.
  - All 3.7 million bursts of length 1–16 in a 16-byte message are caught. In fact every burst of 32 bits or fewer is caught, because the error polynomial then has lower degree than the generator and can't be a multiple of it.
- **Planted bugs** (hand cases failing, random differences):
  - **`TABLE_UNREVERSED_POLY` (7, 95,065):** building the table with `0x04C11DB7` in the mirrored algorithm. It's still a valid CRC (of the reciprocal polynomial, with the same error-detection strength, which is why the error counts didn't change in Python), but no one else computes it.
  - **`INIT_ZERO` (9, 134,690)** and **`NO_FINAL_XOR` (9, 134,690):** wrong on every input, including the empty one (CRC32 of nothing is `00000000` only because the start and the final XOR cancel).
  - **`SIGNED_SHIFT` (7, 32,416):** `>>` instead of `>>>` in the table loop drags the sign bit in. Only the one-table version uses it; the sliced loop has its own shifts.
  - **`SLICE_TABLE_ORDER` (6, 26,353):** the 8 tables applied in the wrong order. Inputs shorter than about 16 bytes never enter the 8-byte loop, so short tests miss it.
  - **`SLICE_TAIL_SKIPPED` (7, 48,624):** forgetting the last `length % 8` bytes (and everything under 8 bytes).
  - **`ADLER_MOD_65536` (1, 12,728):** mod 2^16 instead of the prime 65,521; only visible once a sum passes 65,520, so short inputs hide it.
  - **`ADLER_B_BEFORE_A` (3, 30,006):** adding `a` to `b` before adding the byte to `a`.
  - **`COMBINE_LEN_BITS` (0, 11,752):** passing the length in bits; no hand case uses combine, the random cases catch it.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent check of CrcLab with Python 3.13: zlib.crc32 and zlib.adler32 (the C zlib) for CRC32 and Adler32, and a separate bit-by-bit
# CRC32C written here from the RFC 3720 description. Error-detection counts are recomputed from zlib/own CRCs using linearity.
import sys, subprocess, zlib
from collections import Counter
d, N = sys.argv[1], sys.argv[2]
def crc32c(b):
    c = 0xFFFFFFFF
    for x in b:
        c ^= x
        for _ in range(8): c = (c >> 1) ^ 0x82F63B78 if c & 1 else c >> 1
    return c ^ 0xFFFFFFFF
def adler_def(b):                                  # the definition, modulo after every byte
    a, s = 1, 0
    for x in b: a = (a + x) % 65521; s = (s + a) % 65521
    return s << 16 | a
def rows(bug=None):
    out = subprocess.run(['java', '-cp', d, 'CrcLab', 'dump', N] + ([bug] if bug else []), capture_output=True, text=True, check=True).stdout.splitlines()
    return [l.split() for l in out if not l.startswith('U ')], [l.split() for l in out if l.startswith('U ')]
def undetected(f, nbytes):
    zero = f(bytes(nbytes)); s = []
    for p in range(nbytes * 8):
        e = bytearray(nbytes); e[p // 8] = 1 << (p % 8); s.append(f(bytes(e)) ^ zero)   # linearity: the change in the CRC caused by one flipped bit
    s += [1 << j for j in range(32)]
    n = len(s); one = s.count(0); two = sum(c * (c - 1) // 2 for c in Counter(s).values())
    pairs = Counter(s[i] ^ s[j] for i in range(n) for j in range(i + 1, n)); ss = set(s)
    three = sum(c for x, c in pairs.items() if x in ss) // 3; four = sum(c * (c - 1) // 2 for c in pairs.values()) // 3
    return [one, two, three, four]
def compare(R, U):
    bad = Counter()
    for r in R:
        b = bytes.fromhex(r[0].rstrip('-')); c32, c32t, c32c, ad, cut, comb, tgt, f = r[1:]
        z = zlib.crc32(b)
        if int(c32, 16) != z: bad['crc32 sliced'] += 1
        if int(c32t, 16) != z: bad['crc32 by table'] += 1
        if int(c32c, 16) != crc32c(b): bad['crc32c'] += 1
        if int(ad, 16) != zlib.adler32(b) or (len(b) < 600 and zlib.adler32(b) != adler_def(b)): bad['adler32'] += 1
        if int(comb, 16) != z: bad['combine'] += 1
        if zlib.crc32(b + bytes.fromhex(f)) != int(tgt, 16): bad['forgery'] += 1
    for u in U:
        f = zlib.crc32 if u[1] == 'crc32' else crc32c
        if list(map(int, u[3:])) != undetected(f, int(u[2])): bad['error counts ' + u[1] + ' ' + u[2]] += 1
    return bad
R, U = rows()
print(f'{len(R)} random messages ({sum(len(r[0]) // 2 for r in R):,} bytes) and {len(U)} error-count lines')
print('correct version, differences from Python:', dict(compare(R, U)) or 'none')
for u in U: print('  Python agrees:', u[1], u[2], 'bytes, missed 1/2/3/4-bit patterns', u[3:])
for bug in ['TABLE_UNREVERSED_POLY', 'INIT_ZERO', 'NO_FINAL_XOR', 'SIGNED_SHIFT', 'SLICE_TABLE_ORDER', 'SLICE_TAIL_SKIPPED', 'ADLER_MOD_65536', 'ADLER_B_BEFORE_A', 'COMBINE_LEN_BITS']:
    R, U = rows(bug); print(f'{bug}:', dict(sorted(compare(R, U).items())))
```

Output:

```text
1500 random messages (856,846 bytes) and 4 error-count lines
correct version, differences from Python: none
  Python agrees: crc32 32 bytes, missed 1/2/3/4-bit patterns ['0', '0', '0', '0']
  Python agrees: crc32c 32 bytes, missed 1/2/3/4-bit patterns ['0', '0', '0', '0']
  Python agrees: crc32 128 bytes, missed 1/2/3/4-bit patterns ['0', '0', '0', '0']
  Python agrees: crc32c 128 bytes, missed 1/2/3/4-bit patterns ['0', '0', '0', '0']
TABLE_UNREVERSED_POLY: {'combine': 1404, 'crc32 by table': 1425, 'crc32 sliced': 1425, 'crc32c': 1425, 'forgery': 1500}
INIT_ZERO: {'combine': 1408, 'crc32 by table': 1500, 'crc32 sliced': 1500, 'crc32c': 1500, 'forgery': 1500}
NO_FINAL_XOR: {'combine': 1500, 'crc32 by table': 1500, 'crc32 sliced': 1500, 'crc32c': 1500, 'forgery': 1500}
SIGNED_SHIFT: {'crc32 by table': 1467}
SLICE_TABLE_ORDER: {'combine': 1049, 'crc32 sliced': 1160, 'crc32c': 1160, 'forgery': 1160}
SLICE_TAIL_SKIPPED: {'combine': 1467, 'crc32 sliced': 1467, 'crc32c': 1467, 'forgery': 1467}
ADLER_MOD_65536: {'adler32': 803}
ADLER_B_BEFORE_A: {'adler32': 1413}
COMBINE_LEN_BITS: {'combine': 1269}
```

- Python's `zlib` is a different implementation from my Java (C code from zlib); my Python CRC32C is a bit-by-bit loop written from the RFC description, unrelated to the 8 tables.
- Each bug's damage lands where you'd expect: `SIGNED_SHIFT` only in the one-table column, the Adler bugs only in Adler32, `COMBINE_LEN_BITS` only in the combine. The forgery column fails whenever the table is wrong, because the forgery uses the table to steer.

## 4. Timed: throughput and cost per message
> **In one line:** with CPU instructions the JDK's CRCs run at about 13,682–27,525 MB/s, 9–17 times faster than SHA-256 (the low end is one noisy run on this shared box: 13,682–27,525 MB/s is the full spread over 7 runs); without them, a good Java table loop does 1–2 GB/s, and a bit-by-bit loop about 91–118 MB/s.
>
> **Picture:** the same division done by hand, with a times table, with eight times tables at once, and by a calculator chip.

```java
import java.security.MessageDigest;
import java.util.*;
import java.util.function.ToLongFunction;
import java.util.zip.*;

// Timings for Backend Day 105: checksum throughput on 64 MB and cost per call on 64-byte messages. Best of 5 after 3 warm-up rounds.
public class CrcTimed {
    static long sink;
    static double best(Runnable r) { for (int i = 0; i < 3; i++) r.run(); double b = 1e18; for (int i = 0; i < 5; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    public static void main(String[] args) throws Exception {
        byte[] big = new byte[64 << 20]; new Random(1).nextBytes(big); byte[] four = Arrays.copyOf(big, 4 << 20);
        if (args.length > 0) {                                                          // child JVM started below with the CRC intrinsics switched off
            double a = best(() -> { CRC32 c = new CRC32(); c.update(big); sink += c.getValue(); }), b = best(() -> { CRC32C c = new CRC32C(); c.update(big); sink += c.getValue(); });
            System.out.printf("  intrinsics off: CRC32 %.2f ms (%,.0f MB/s, native zlib), CRC32C %.2f ms (%,.0f MB/s, the Java slicing-by-8 loop)%n", a, 64 / (a / 1000), b, 64 / (b / 1000)); return;
        }
        Map<String, Long> values = new LinkedHashMap<>();
        Object[][] whole = {
            {"java.util.zip.CRC32 (intrinsic)", (ToLongFunction<byte[]>) b -> { CRC32 c = new CRC32(); c.update(b); return c.getValue(); }, big},
            {"java.util.zip.CRC32C (intrinsic)", (ToLongFunction<byte[]>) b -> { CRC32C c = new CRC32C(); c.update(b); return c.getValue(); }, big},
            {"java.util.zip.Adler32", (ToLongFunction<byte[]>) b -> { Adler32 c = new Adler32(); c.update(b); return c.getValue(); }, big},
            {"rebuild CRC32C, slicing by 8", (ToLongFunction<byte[]>) b -> CrcLab.mine(new CrcLab.Crc(CrcLab.CRC32C_POLY, 8), b), big},
            {"rebuild CRC32C, one table", (ToLongFunction<byte[]>) b -> CrcLab.mine(new CrcLab.Crc(CrcLab.CRC32C_POLY, 1), b), big},
            {"rebuild CRC32C, bit by bit (4 MB)", (ToLongFunction<byte[]>) b -> CrcLab.mine(new CrcLab.Crc(CrcLab.CRC32C_POLY, 0), b), four},
            {"rebuild Adler32", (ToLongFunction<byte[]>) b -> CrcLab.mine(new CrcLab.Adler(), b), big},
            {"MessageDigest MD5", (ToLongFunction<byte[]>) b -> { try { return MessageDigest.getInstance("MD5").digest(b)[0]; } catch (Exception e) { throw new RuntimeException(e); } }, big},
            {"MessageDigest SHA-256", (ToLongFunction<byte[]>) b -> { try { return MessageDigest.getInstance("SHA-256").digest(b)[0]; } catch (Exception e) { throw new RuntimeException(e); } }, big}};
        System.out.println("throughput, best of 5:");
        for (Object[] w : whole) {
            @SuppressWarnings("unchecked") ToLongFunction<byte[]> f = (ToLongFunction<byte[]>) w[1]; byte[] b = (byte[]) w[2];
            double ms = best(() -> sink += f.applyAsLong(b));
            System.out.printf("  %-36s %8.2f ms for %2d MB = %,8.0f MB/s%n", w[0], ms, b.length >> 20, (b.length >> 20) / (ms / 1000));
        }
        System.out.println("same values: CRC32C JDK = sliced = table: " + (CrcLab.jdk(new CRC32C(), big) == CrcLab.mine(new CrcLab.Crc(CrcLab.CRC32C_POLY, 8), big) && CrcLab.jdk(new CRC32C(), big) == CrcLab.mine(new CrcLab.Crc(CrcLab.CRC32C_POLY, 1), big))
            + ", Adler32 JDK = rebuild: " + (CrcLab.jdk(new Adler32(), big) == CrcLab.mine(new CrcLab.Adler(), big)));
        byte[][] small = new byte[1 << 16][64]; Random r = new Random(2); for (byte[] s : small) r.nextBytes(s);
        System.out.println("64-byte messages, 65,536 of them, best of 5 (ns per message):");
        CRC32 c32 = new CRC32(); CRC32C c32c = new CRC32C(); CrcLab.Crc mine = new CrcLab.Crc(CrcLab.CRC32C_POLY, 8);
        Object[][] per = {{"CRC32, reused object", (Runnable) () -> { for (byte[] s : small) { c32.reset(); c32.update(s); sink += c32.getValue(); } }},
            {"CRC32C, reused object", (Runnable) () -> { for (byte[] s : small) { c32c.reset(); c32c.update(s); sink += c32c.getValue(); } }},
            {"CRC32C, new object each time", (Runnable) () -> { for (byte[] s : small) { CRC32C c = new CRC32C(); c.update(s); sink += c.getValue(); } }},
            {"rebuild CRC32C sliced, reused", (Runnable) () -> { for (byte[] s : small) { mine.reset(); mine.update(s, 0, 64); sink += mine.getValue(); } }},
            {"SHA-256, reused MessageDigest", (Runnable) () -> { try { MessageDigest md = MessageDigest.getInstance("SHA-256"); for (byte[] s : small) sink += md.digest(s)[0]; } catch (Exception e) { throw new RuntimeException(e); } }}};
        for (Object[] p : per) { double ms = best((Runnable) p[1]); System.out.printf("  %-36s %6.1f ns%n", p[0], ms * 1e6 / small.length); }
        System.out.println("the same 64 MB in a second JVM with -XX:-UseCRC32Intrinsics -XX:-UseCRC32CIntrinsics:");
        Process pr = new ProcessBuilder(ProcessHandle.current().info().command().orElse("java"), "-XX:+UnlockDiagnosticVMOptions", "-XX:-UseCRC32Intrinsics", "-XX:-UseCRC32CIntrinsics",
            "-cp", System.getProperty("java.class.path"), "CrcTimed", "off").redirectErrorStream(true).start();
        System.out.print(new String(pr.getInputStream().readAllBytes())); pr.waitFor();
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
throughput, best of 5:
  java.util.zip.CRC32 (intrinsic)          2.36 ms for 64 MB =   27,154 MB/s
  java.util.zip.CRC32C (intrinsic)         2.38 ms for 64 MB =   26,935 MB/s
  java.util.zip.Adler32                   17.88 ms for 64 MB =    3,579 MB/s
  rebuild CRC32C, slicing by 8            55.55 ms for 64 MB =    1,152 MB/s
  rebuild CRC32C, one table              137.38 ms for 64 MB =      466 MB/s
  rebuild CRC32C, bit by bit (4 MB)       34.83 ms for  4 MB =      115 MB/s
  rebuild Adler32                         18.98 ms for 64 MB =    3,372 MB/s
  MessageDigest MD5                       83.46 ms for 64 MB =      767 MB/s
  MessageDigest SHA-256                   39.01 ms for 64 MB =    1,641 MB/s
same values: CRC32C JDK = sliced = table: true, Adler32 JDK = rebuild: true
64-byte messages, 65,536 of them, best of 5 (ns per message):
  CRC32, reused object                    9.0 ns
  CRC32C, reused object                   7.1 ns
  CRC32C, new object each time            8.8 ns
  rebuild CRC32C sliced, reused          53.5 ns
  SHA-256, reused MessageDigest          99.0 ns
the same 64 MB in a second JVM with -XX:-UseCRC32Intrinsics -XX:-UseCRC32CIntrinsics:
  intrinsics off: CRC32 12.88 ms (4,968 MB/s, native zlib), CRC32C 35.83 ms (1,786 MB/s, the Java slicing-by-8 loop)
(sink true)
```

- **Intrinsics:** `CRC32` 13,682–27,525 MB/s and `CRC32C` 13,754–26,935 MB/s. The JIT replaces `updateBytes` with code that folds large blocks at a time with carry-less multiplication. In a JVM started with `-XX:-UseCRC32Intrinsics -XX:-UseCRC32CIntrinsics`, `CRC32` fell to 3,368–5,303 MB/s (its native code, zlib's `crc32` as I know it) and `CRC32C` to 1,622–1,786 MB/s (the Java slicing-by-8 loop from section 1, compiled by the JIT).
- **My rebuild:** slicing by 8 1,030–1,152 MB/s, one table 429–466 MB/s, bit by bit 91–118 MB/s. My sliced loop is slower than the JDK's identical Java loop (1,622–1,786 MB/s): the JDK reads with `Unsafe.getLong`, with no bounds checks, while my `VarHandle` reads are checked.
- **Adler32:** the JDK's native version 2,185–3,579 MB/s and my Java rebuild 2,763–3,372 MB/s: two additions per byte vectorise well. On this machine it is slower than the CRC intrinsics, so the old advice "Adler is faster than CRC" no longer holds here.
- **Hashes:** MD5 665–772 MB/s, SHA-256 1,421–1,641 MB/s (with the CPU's SHA instructions). A CRC is not a replacement for either: it has no resistance to deliberate changes.
- **Small messages (64 bytes):** `CRC32` 6.8–9.3 ns and `CRC32C` 7.1–9.2 ns per message with a reused object, 8.2–15.2 ns with a new object each time, my sliced rebuild 40.7–58.8 ns, SHA-256 92.3–117.6 ns. For records of a few dozen bytes, the call overhead is most of the cost.

## 5. Patterns in production practice
- **Pick CRC32C for new formats** (`java.util.zip.CRC32C`, Java 9+): stronger on longer messages (section 3) and fast everywhere. Use `CRC32` only when a format requires it (zip, gzip, PNG).
- **Checksum at the boundaries:** compute when data is created, store it next to the data (a header field, an object-store metadata field), and verify on every read and after every copy. Storage engines and log formats store a CRC per record or block; Kafka stores a CRC32C per record batch, as I know it.
- **Reuse the object, call `reset()`:** `CRC32C` objects are not thread-safe; use one per thread or per call (a new one costs little, as measured).
- **Feed in pieces freely:** `update` can be called with any split; the result equals one call on the whole (checked on 200,000 random splits).
- **Parallel checksums:** split a big file into parts, CRC each part on its own thread, and join with `crc32_combine` (needs only the CRCs and the second part's length). The JDK has no combine; the lab shows the 30-line version.
- **Use `update(ByteBuffer)`** with direct buffers from NIO reads (`FileChannel`) to avoid copying into a `byte[]`.
- **Don't confuse integrity with authenticity:** for downloads, tokens and anything an attacker can touch, use SHA-256 for fingerprints and HMAC-SHA256 or signatures for authenticity.
- **Masking when a CRC is stored inside the data it covers:** some formats store a rotated, offset value (LevelDB's masked CRC32C) so that computing a CRC over data that already contains CRCs doesn't create special patterns, as I know it.

## 6. Java built-ins used today, explained

| Built-in | What it does inside | Cost |
|---|---|---|
| `java.util.zip.CRC32` | `int crc` field; `update(byte[], off, len)` checks the range, then `updateBytes0` (native) or the JIT intrinsic; `getValue()` = `crc & 0xFFFFFFFFL` | O(n); 13,682–27,525 MB/s here |
| `java.util.zip.CRC32C` | Pure Java: `int crc` (inverted), `byteTable` plus 8 slicing tables built in the static initialiser from `Integer.reverse(0x1EDC6F41)`; the 8-byte loop reads with `Unsafe`; the JIT swaps it for an intrinsic | O(n); 13,754–26,935 MB/s, 1,622–1,786 MB/s without the intrinsic |
| `java.util.zip.Adler32` | `int adler` = `b << 16 \| a`; native `updateBytes` (zlib) | O(n); 2,185–3,579 MB/s |
| `Checksum.update(byte[])` | A default method: `update(b, 0, b.length)` | |
| `Checksum.update(ByteBuffer)` | Default method: direct buffers go through a native/`Unsafe` path by address, heap buffers through the array | O(n) |
| `Integer.reverse(int)` | Bit reversal by swapping halves (16, 8, 4, 2, 1 bits) with masks; usually one instruction or a few | O(1) |
| `Integer.remainderUnsigned` | Remainder treating the `int` as unsigned (via `long` or a JIT intrinsic) | O(1) |
| `MethodHandles.byteArrayViewVarHandle(long[].class, LITTLE_ENDIAN)` | Reads 8 bytes at any index of a `byte[]` as a `long`, with a bounds check | O(1) |
| `Objects.checkFromIndexSize(off, len, n)` | Throws `IndexOutOfBoundsException` unless `0 <= off <= off + len <= n` without overflow; the JIT treats it as an intrinsic | O(1) |
| `MessageDigest` (MD5, SHA-256) | 64-byte blocks through 64 rounds; SHA-256 uses the CPU's SHA instructions when the JIT has an intrinsic for them | O(n); 1,421–1,641 MB/s SHA-256 here |

## 7. Common mistakes

| Mistake | What happens | Fix |
|---|---|---|
| Storing `getValue()` in an `int` and comparing with a `long` | Values above 2^31 compare unequal | Keep the `long`, or compare `(int) value` on both sides |
| Using `update(int)` to add an `int` | Only the low byte is added | Write the 4 bytes yourself (`ByteBuffer.putInt`) |
| Mixing CRC variants | "Corrupt" data that is fine: CRC32 vs CRC32C vs non-reflected CRC-32/BZIP2 | Check `"123456789"` against the check value |
| Forgetting `reset()` when reusing | The next checksum continues from the last one | `reset()` before each new message |
| Signed shift `>>` | Wrong CRC whenever the top bit is set (`SIGNED_SHIFT`: 32,416/40,000 here) | `>>>` |
| Porting zlib's Adler32 with a Java `int` | The sum passes 2^31 within 5,552 bytes and `%` goes negative (my first version: 853 of 200,000 wrong) | `Integer.remainderUnsigned`, or a smaller block, or `long` |
| Testing only short inputs | Slicing and Adler bugs hide below 16 bytes or before sums reach 65,521 | Test lengths 0–20, around multiples of 8, and several KB |
| Trusting a CRC against attackers | 4 appended bytes give any CRC (forgery demo) | HMAC-SHA256 or a signature |
| Checksumming after the bug | A CRC computed from already-corrupted data in memory proves nothing | Compute where data is created; verify where it is used |
| Using Adler32 for short records | Weak: sums don't reach the full 32 bits | CRC32C |

## 8. Every-corner checklist
- [ ] Which polynomial and which conventions (reflected, init, xorout)? Check value for `"123456789"`.
- [ ] Empty input: CRC32 and CRC32C give 0, Adler32 gives 1.
- [ ] `getValue()` is unsigned in a `long`.
- [ ] `update(int)` takes one byte.
- [ ] Streaming in pieces equals one call; `reset()` between messages.
- [ ] Lengths 0–7 (no 8-byte loop), exactly 8 (byte loop in the JDK's `<` rule), 9–16, and large.
- [ ] Offsets that aren't aligned (the JDK aligns before the fast loop).
- [ ] Heap and direct `ByteBuffer`s give the same value.
- [ ] Adler32 past 5,552 bytes of `0xff`; sums mod 65,521, not 65,536.
- [ ] Combine with a zero-length second part returns the first CRC.
- [ ] One object per thread.
- [ ] Never used for security.

## 9. Interview questions with answers

**Q1. What does a CRC compute?** The remainder of dividing the message, seen as a polynomial with bit coefficients, by a fixed generator polynomial, using XOR for subtraction. Real CRC-32s also process bits lowest first, start with all ones and invert the result.

**Q2. Why is a table faster, and what is slicing by 8?** The 8 bit-steps for one byte depend only on 8 bits of state, so a 256-entry table replaces them with one lookup (Sarwate). Slicing by 8 uses 8 tables, for "byte followed by k zero bytes", so 8 independent lookups process 8 bytes per round. Measured: bit by bit 91–118 MB/s, one table 429–466 MB/s, 8 tables 1,030–1,152 MB/s in my Java.

**Q3. How is the JDK's CRC32C so fast?** The JIT replaces it with an intrinsic that uses carry-less multiplication (`pclmulqdq`) to fold many bytes at once, or the SSE4.2 `crc32` instruction: 13,754–26,935 MB/s here, against 1,622–1,786 MB/s for the same class with the intrinsic switched off.

**Q4. CRC32 or CRC32C?** CRC32C for anything new: same speed, better Hamming distance on longer messages (here CRC32 missed 1,232 4-bit patterns in 512-byte messages, CRC32C none). CRC32 when a format requires it.

**Q5. Which errors does a CRC-32 always catch?** Every single-bit error, every 2- and 3-bit error at practical lengths, every burst of up to 32 bits, and, for a polynomial with an `x + 1` factor, any odd number of flipped bits. CRC-32C's polynomial has that factor (it has an even number of terms, 18); CRC-32's has 15 terms, so it doesn't. Random damage beyond that slips through about once in 2^32.

**Q6. Is CRC a good hash for security?** No. It's linear: `crc(a ^ b) = crc(a) ^ crc(b) ^ crc(0…)`, so an attacker can compute 4 bytes that give any CRC. The lab did it with `"pay 100 to alice;"`.

**Q7. How do you checksum a 100 GB file quickly?** Read in large blocks with NIO, use the intrinsic `CRC32C`; for more speed split the file, CRC parts in parallel, and combine with `crc32_combine` (needs only the part CRCs and lengths). At 13,682–27,525 MB/s the disk is usually the limit.

**Q8. What's the difference between Adler32 and CRC32?** Adler32 is two modular sums: simple, used in zlib streams, but weak for short messages, where the sums don't spread over all 32 bits. CRC32 is polynomial division: stronger guarantees. Here the CRC intrinsics were faster too.

**Q9. Why does `getValue()` return a `long`?** The CRC is an unsigned 32-bit number; Java's `int` is signed, so the API widens it to a non-negative `long`.

**Q10. What does `update(int b)` do?** Adds one byte, the low 8 bits of `b`. `update(0x131)` and `update(0x31)` give the same result.

**Q11. Is `CRC32` thread-safe?** No: it has one mutable `int` field and no locking. Use one instance per thread or per call.

**Q12. Why start the register at all ones?** With a zero start, leading zero bytes don't change the CRC, so `00 00 01` and `01` would collide; all ones makes every byte count. The final inversion pairs with it, which is why the CRC of an empty input is 0.

## 10. Scenario-based questions

**S1. "Our zip file passed its CRC check but contained a modified binary."** CRC detects accidents, not attackers: the attacker recomputed or steered the CRC (4 bytes are enough). Publish a SHA-256 of the artifact over a trusted channel, or sign it.

**S2. "We get rare corrupted records after a network hop, but TCP has a checksum."** TCP's checksum is a 16-bit ones'-complement sum: weak, and it doesn't cover bugs in proxies or memory. Add an end-to-end CRC32C per record, computed by the producer and verified by the consumer.

**S3. "Checksumming our 2 TB nightly backup takes hours."** Check that you use the intrinsic path (`CRC32C` on a recent JDK), read with large NIO buffers, and parallelise by file part with combine. At 13,754–26,935 MB/s per core, CPU is no longer the limit; the disk is.

**S4. "A Python service and a Java service disagree on checksums."** Different variants: Python's `zlib.crc32` is CRC-32 (IEEE); a library called "crc32c" uses Castagnoli. Also check signedness (old Python 2 returned signed values) and whether one side checksums text (encoding!) and the other bytes.

**S5. "Design the record format for a write-ahead log."** `[length 4 bytes][crc32c 4 bytes][payload]`, with the CRC over length and payload. On recovery, stop at the first record whose length is impossible or whose CRC fails: that's the torn write at the end of the log.

**S6. "Dedup by CRC32 to save storage?"** No: with 2^32 values, collisions become likely after about 77,000 random blocks (birthday bound). Use SHA-256 for content addressing, as Git and backup tools do, and CRC only to catch damage.

## 11. Practice tasks and quick revision
**Practice:** [day-105-practice-problems.md](day-105-practice-problems.md) has 12 problems: CRC bit by bit with any polynomial and conventions, building the table, the table loop, slicing by 8, Adler32 with deferred modulo, check values to identify a variant, streaming in pieces, combine, forging 4 bytes, counting undetected 2-bit errors, burst detection, and a record format with a CRC.

**Tasks:**
1. Compute CRC32 of `"12"` by hand with two table lookups (use the program to print `table[]` entries), and check with `java.util.zip.CRC32`.
2. Write CRC-32/BZIP2 (not reflected: shift left, polynomial `0x04C11DB7`) and check `"123456789"` gives `fc891918`.
3. Time `CRC32C` against `CRC32` on your laptop with and without `-XX:-UseCRC32CIntrinsics`.
4. Find the shortest message length at which CRC32 misses some 4-bit error (the lab's counting method; the answer should be near 2,974 data bits if the published table is right).
5. Write a parallel file checksum with `combine` and compare with a single-threaded `CRC32` over the same file.

**Quick revision:**
- CRC = remainder of polynomial division over GF(2); real CRC-32: reflected, init `0xFFFFFFFF`, xorout `0xFFFFFFFF`.
- CRC32 `0xEDB88320` (zip, gzip, PNG); CRC32C `0x82F63B78` (iSCSI, ext4, Kafka); check values `cbf43926`, `e3069283`.
- Table step: `c = (c >>> 8) ^ T[(c ^ b) & 0xFF]`; slicing by 8: 8 tables, 8 bytes per round; JDK `CRC32C` is that loop in Java plus an intrinsic.
- Catches all 1-bit errors and all bursts ≤ 32 bits; 2–4-bit errors depending on length (CRC32C stronger).
- Linear: not secure; 4 bytes forge any CRC; combine joins parts.
- Adler32: two sums mod 65,521, 5,552-byte blocks in unsigned 32-bit math.
- Measured: intrinsics 13,682–27,525 MB/s, table 429–466 MB/s, bit by bit 91–118 MB/s, SHA-256 1,421–1,641 MB/s.
