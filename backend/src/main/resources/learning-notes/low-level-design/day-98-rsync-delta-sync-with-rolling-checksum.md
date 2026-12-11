# Day 98: Design rsync-Style Delta Sync with a Rolling Checksum (the receiver sends a short **signature** of the file it already has, a checksum per block; the sender slides a window over the new file one byte at a time, updating a cheap **rolling checksum** in O(1) per step, looks it up, confirms a hit with a **strong checksum**, and sends only "copy block i" or "here are some new bytes"; the receiver rebuilds the new file from its old blocks)

**Goal:**
- Design `signature(old, B)`, `delta(signature, new)` and `apply(old, delta)` the way rsync does:
  - **The signature:** the old file is cut into blocks of B bytes (the last may be short); for each block, a 32-bit **weak checksum** and a 64-bit **strong checksum** (the first 8 bytes of MD5 here): 12 bytes per block plus an 8-byte header.
  - **The weak checksum rolls:** `a` = sum of the bytes, `b` = sum of (L − k) × byte k, both mod 2^16; weak = `b << 16 | a`. Sliding the window one byte to the right needs two subtractions and two additions: `a' = a − out + in`, `b' = b − L·out + a'`.
  - **The delta:** at each position, look the weak checksum up in a hash table of the old blocks; on a hit, compute the strong checksum of the window and compare; on a match emit "copy block i" and jump B bytes; otherwise emit the byte as a literal and roll one byte on.
  - **The wire format:** varints for the block size and the new length, then operations: `0 len bytes` for a literal run, `1 first count` for a run of consecutive blocks.
- Get the edge cases right: a short last block (matched here only at the very end of the new file), duplicate blocks in the old file (the lowest index wins), weak checksum collisions (`abcd` and `babe` have the same weak sum), bytes above 127 (unsigned arithmetic), empty files, a new file shorter than a block, block size 1, and literal runs of 128 bytes or more (two-byte varints).
- Know what interviewers probe: why two checksums, why the weak one must roll, how to pick the block size (the cost is 12·N/B for the signature plus about B bytes per edit), why only the receiver's signature crosses the network, and what to do when the files are completely different.
- Ready for: "Design rsync", "Sync a large file over a slow link", "Implement a rolling hash", "How does Dropbox upload only the changed part?", "Design a binary patch format".

**Run:** `javac SyncLab.java && java SyncLab` on JDK 21 (about 2 s: the checksum by hand, a worked sync, 13 tests, 2,000 random edits and 11 planted bugs). The timed part uses the lab's methods: `javac SyncLab.java SyncTimed.java && java SyncTimed` (about 3 s; times change on every run, sizes don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about rsync's own internals (its checksum seeds, MD4/MD5/xxHash, its block-size rule, its tag table), zsync, librsync and Dropbox is as I know them; none of them were run.
- `SyncLab` printed the same output on 6 runs (md5 `38d34bb0`), and the pasted output is a 7th. All 13 tests passed, all 11 planted bugs failed at least one check, and the real design passed all 2,000 random edits.
- **The checks on every random edit:**
  - **Rolling = from scratch:** at every window position of both files, the rolled weak checksum must equal one computed from scratch.
  - **Delta = brute force:** the operations must be exactly those of a reference that compares bytes directly (for each position, the lowest-numbered full block with identical bytes; the short last block only at the end). This catches missed matches, false matches and wrong tie-breaking.
  - **Round trip:** `apply(old, delta)` must equal the new file byte for byte.
  - **Size formula:** the delta must be exactly 2 varints + (1 + varint + length) per literal run + (1 + 2 varints) per copy run.
  - **Signature size:** 8 + 12 × ⌈n / B⌉ bytes.
  - **Identity:** syncing a file against itself must produce no literal bytes and still rebuild it.
  - **Random edits:** each seed (98,000 to 99,999, spread by multiplying by a large odd constant) makes an old file of 0–299 bytes (3 letters, 26 letters, or bytes 128–255), then 0–4 edits (insert, delete, replace, or move a piece of 1–12 bytes), with a block size from 1 to 16.
- **A second, independent implementation:** a Python version (brute-force block matching, its own varint encoder) produced exactly the same delta bytes as the Java on 500 random edits (0 of 500 differ; the Java prints them with `java SyncLab dump`).
- `SyncTimed` checks that every delta rebuilds the new file. The size table was identical on all 6 runs before the build; speeds are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - The first run reported 316 of 2,000 random edits failing. The program was right; my **identity check** was wrong: I expected syncing a file against itself to give "copy blocks 0 to n−1" in one run, but when the old file has duplicate blocks the lowest index wins, so the copies can be `C0x6 C0x1 ...`. I changed the check to "no literal bytes, and it rebuilds the file".
  - Test 9's expected literal bytes were **my** hand arithmetic, and wrong (`e1 df` instead of `e7 e4`; byte i is 255 − 3i, so bytes 8 and 9 are 231 and 228). I fixed the expected string.
  - I added a round-trip check to test 3 so that the planted bug `COPY_FULL_BLOCK` (copying a full B bytes for the short last block) is caught by a test, not only by random edits.
  - The md5 runs were after all three changes.

**What you'll be able to do after this:**
- Compute and roll the weak checksum by hand, and show a collision.
- Run the sync by hand on a short example and write the delta bytes.
- Choose a block size from the file size and the expected number of edits.
- Explain which side computes what, and why the cheap checksum must be confirmed.

---

## 1. Words you need today

**One-line summary:** the receiver describes what it has; the sender describes the new file in terms of it.

| Word | Meaning | Example from today |
|---|---|---|
| **Basis file** | The old version the receiver already has | `the quick brown fox jumps over the lazy dog` |
| **Block size B** | The length of each signature block | 4 or 8 in the examples; 1,024 is the best for the 8 MB file |
| **Signature** | Per block: a weak and a strong checksum | 6 blocks → 80 bytes |
| **Weak checksum** | Cheap, rolls in O(1), collides easily | `abcd` → `0x03d4018a`, and so does `babe` |
| **Rolling** | Updating a window's checksum when it slides by one byte, without rereading it | `a' = a − out + in`, `b' = b − L·out + a'` |
| **Strong checksum** | Expensive, collisions practically impossible; confirms a weak hit | the first 8 bytes of MD5 |
| **Delta** | A list of operations that rebuilds the new file from the basis | `C0x1 L"X" C1x2` |
| **Literal run** | New bytes sent as they are | `L"k red "` |
| **Copy run** | Consecutive basis blocks, sent as (first, count) | `C2x3` = blocks 2, 3, 4 |
| **Varint** | 7 bits per byte, the high bit says "more follows" | 300 → `ac 02`, 512 → `80 04` |
| **Short tail block** | The last block of the basis when its length isn't a multiple of B | `ij` in `abcdefghij` with B = 4 |

---

## 2. Requirements

**One-line summary:** rebuild the exact new file while sending as little as possible, in one pass over each file.

**Functional:**
1. `signature(old, B)` describes the basis in 8 + 12 × ⌈n / B⌉ bytes.
2. `delta(signature, new)` needs only the signature and the new file, never the old file.
3. `apply(old, delta)` rebuilds the new file exactly, for every input, including empty files.
4. Copies of consecutive blocks are merged; adjacent literal bytes form one run.

**Non-functional:**
- O(1) work per byte of the new file on the miss path (a roll and a hash lookup), plus one strong checksum per weak hit.
- O(blocks) memory for the signature table, independent of the new file's size.
- Deterministic output: the lowest block index wins when several blocks have the same contents.
- A false match must never corrupt the output: every weak hit is confirmed with the strong checksum (planted bug `WEAK_ONLY` shows what happens otherwise).

**Out of scope (say so in the interview):** the network protocol and pipelining, whole-file checksums after the rebuild, compressing literals, many files and directories, and content-defined chunking (system design Day 15); section 11 covers each.

---

## 3. Entities and responsibilities

**One-line summary:** a checksum, a signature, a delta builder with an emitter, an encoder and an applier.

| Class or method | Responsibility |
|---|---|
| `Rolling` | Holds `a`, `b` and the window length; `init` from scratch, `roll(out, in)` in O(1), `value()` |
| `weakScratch`, `strong` | The weak checksum without rolling (for the signature and the checks), and the first 8 bytes of MD5 |
| `Signature` (record) | Block size, basis length, `int[] weak`, `long[] strong`; knows its block count, last block length and wire size |
| `delta(sig, new)` | The sliding-window search: weak lookup, strong confirmation, short-tail rule, jump or roll |
| `Emitter` | Collects operations: appends literal bytes, merges consecutive copies, flushes the last literal run |
| `Op` = `Copy(first, count)` \| `Lit(bytes)` | A sealed interface with two records |
| `encode`, `apply` | The varint wire format and the rebuild |
| `deltaBrute` | The reference that compares bytes directly; used only by the checks |

The emitter is the small design decision that keeps `delta` readable: the search loop says only "copy block i" or "literal byte x", and merging happens in one place, used by both the real search and the reference.

---

## 4. The flow

**One-line summary:** the receiver signs, the sender searches, the receiver applies.

```text
receiver (has old)                      sender (has new)
  sig = signature(old, B)  ---- sig ---->
                                          table: weak -> [block indexes]   (full blocks only, in block order)
                                          p = 0; window = new[p, p+B)
                                          while p < n:
                                            if window fits and table has weak(window):
                                                for idx in table[weak]: if strong(window) == sig.strong[idx]: match
                                            if no match and the short tail fits exactly at the end: match the tail
                                            match:    emit COPY idx; p += len; recompute the window from scratch
                                            no match: emit LITERAL new[p]; roll(out = new[p], in = new[p+B]); p += 1
  new = apply(old, delta) <--- delta ----
```

```text
rolling the window "abcd" -> "bcde" (L = 4):
  a = 97+98+99+100 = 394            b = 4·97 + 3·98 + 2·99 + 1·100 = 980
  a' = 394 − 97 + 101 = 398         b' = 980 − 4·97 + 398 = 990   (= 4·98 + 3·99 + 2·100 + 101)
```

---

## 5. APIs

**One-line summary:** three calls, one knob.

```java
Signature signature(byte[] old, int blockSize);   // receiver side
List<Op> delta(Signature sig, byte[] nw);         // sender side: needs the signature, not the old file
byte[] encode(int blockSize, int newLen, List<Op> ops);
byte[] apply(byte[] old, byte[] delta);           // receiver side; throws if the delta writes the wrong length
byte[] sync(byte[] old, byte[] nw, int blockSize);  // the three together, for tests and tools
```

- **Why the new length goes first:** the applier allocates the output once and checks at the end that exactly that many bytes were written.
- **Why the block size is in the delta:** the applier needs it to turn a block index into an offset; it can't be guessed from the old file.

---

## 6. The key design decisions

**One-line summary:** seven choices, each with the alternative an interviewer may suggest.

1. **Two checksums, not one.** A strong checksum at every position would cost a full MD5 of B bytes per byte of input; a weak one alone would accept false matches and corrupt the file (`abcd` and `babe` collide; planted bug `WEAK_ONLY` failed 397 of 2,000 random edits, most of them on 3-letter files where small sums collide often). The weak sum filters, the strong one confirms, and it is computed only on a weak hit.
2. **A weak checksum that rolls.** `a` and `b` can be updated in O(1) when the window slides; a hash like CRC or MD5 would need the whole window again. The `b` update must use the **new** `a` (planted bug `ROLL_B_OLD_A` broke 1,942 of 2,000).
3. **Unsigned bytes.** `byte` in Java is signed; `x & 0xff` everywhere (planted bug `SIGNED_BYTE` broke only inputs with bytes above 127: 676 of 2,000).
4. **The lowest block index wins.** Any block with identical bytes rebuilds the same file, but a fixed rule makes the output deterministic and testable (planted bug `LAST_CANDIDATE`).
5. **The short last block matches only at the end of the new file.** This is today's rule, chosen for simplicity: the search window always has length B, and the short block is compared only when exactly that many bytes remain, which is where it sits in an unchanged or appended-to-the-front file. Matching it anywhere would also rebuild correctly, but costs a second checksum per position (or a second rolling window of the tail's length); the planted bug `TAIL_ANYWHERE` checks it at every position, a different rule from the reference's, so its deltas differ (193 of 2,000 random edits), and never matching it (`NO_TAIL`) wastes up to B − 1 literal bytes on every file whose length isn't a multiple of B.
6. **After a match, jump B bytes and recompute the window from scratch.** Rolling on from the old window would describe the wrong bytes (planted bug `STALE_WEAK` broke 1,873 of 2,000).
7. **Copy runs and varints.** An unchanged 8 MB file with B = 1,024 is one `1 0 8192` operation, a few bytes; without merging it would be 8,192 operations.

---

## 7. The full program

`SyncLab.java`: the checksum, signature, delta, emitter, wire format and applier, the brute-force reference, 13 tests, 2,000 random edits and 11 planted bugs.

```java
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.*;

public class SyncLab {                                                          // LLD Day 98: rsync-style delta sync (signature -> delta -> apply) with a rolling checksum
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- the weak checksum: a = sum of bytes, b = sum of (len - k) * byte, both mod 2^16 ----------
    static final class Rolling {
        int a, b, len;
        void init(byte[] d, int off, int len) { this.len = len; a = 0; b = 0; for (int k = 0; k < len; k++) { int x = d[off + k] & 0xff; a += x; b += (len - k) * x; } a &= 0xffff; b &= 0xffff; }
        void roll(byte out, byte in) {                                          // slide one byte: drop `out` on the left, take `in` on the right, O(1)
            int xo = bug("SIGNED_BYTE") ? out : out & 0xff, xi = in & 0xff;
            int oldA = a;
            a = (a - xo + xi) & 0xffff;
            b = (b - len * xo + (bug("ROLL_B_OLD_A") ? oldA : a)) & 0xffff;
        }
        int value() { return b << 16 | a; }
    }
    static int weakScratch(byte[] d, int off, int len) { long a = 0, b = 0; for (int k = 0; k < len; k++) { int x = d[off + k] & 0xff; a += x; b += (long) (len - k) * x; } return (int) ((b & 0xffff) << 16 | (a & 0xffff)); }
    static long strong(byte[] d, int off, int len) {                            // the strong checksum: the first 8 bytes of MD5
        try { MessageDigest md = MessageDigest.getInstance("MD5"); md.update(d, off, len); byte[] h = md.digest(); long s = 0; for (int i = 0; i < 8; i++) s = s << 8 | (h[i] & 0xff); return s; }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    // ---------- the signature of the old file ----------
    record Signature(int blockSize, int length, int[] weak, long[] strong) {
        int blocks() { return weak.length; }
        int lastLen() { return length - (blocks() - 1) * blockSize; }           // the last block may be short
        int wireBytes() { return 8 + 12 * blocks(); }                           // block size and length (4 + 4), then 4 + 8 per block
    }
    static Signature signature(byte[] old, int B) {
        int n = (old.length + B - 1) / B; int[] w = new int[n]; long[] s = new long[n];
        for (int i = 0; i < n; i++) { int off = i * B, len = Math.min(B, old.length - off); w[i] = weakScratch(old, off, len); s[i] = strong(old, off, len); }
        return new Signature(B, old.length, w, s);
    }

    // ---------- delta operations ----------
    sealed interface Op permits Copy, Lit {}
    record Copy(int first, int count) implements Op {}
    record Lit(byte[] bytes) implements Op {}
    static final class Emitter {                                                // collects ops, merging adjacent literals and consecutive block copies
        final List<Op> ops = new ArrayList<>(); final ByteArrayOutputStream lit = new ByteArrayOutputStream();
        void literal(byte x) { lit.write(x); }
        void flush() { if (lit.size() > 0) { ops.add(new Lit(lit.toByteArray())); lit.reset(); } }
        void copy(int idx) {
            flush();
            if (!ops.isEmpty() && ops.get(ops.size() - 1) instanceof Copy c && (bug("MERGE_ANY") || c.first() + c.count() == idx)) ops.set(ops.size() - 1, new Copy(c.first(), c.count() + 1));
            else ops.add(new Copy(idx, 1));
        }
        List<Op> done() { if (!bug("NO_FINAL_FLUSH")) flush(); return ops; }
    }

    // ---------- the delta: slide a window over the new file, look the weak sum up, confirm with the strong sum ----------
    static List<Op> delta(Signature sig, byte[] nw) {
        int B = sig.blockSize(), n = nw.length, full = sig.length() / B;       // blocks 0..full-1 are full-size; a short last block is index full
        boolean shortTail = sig.length() % B != 0; int tailLen = sig.length() % B;
        Map<Integer, List<Integer>> byWeak = new HashMap<>();
        for (int i = 0; i < full; i++) byWeak.computeIfAbsent(sig.weak()[i], k -> new ArrayList<>()).add(i);   // in block order
        Emitter em = new Emitter(); Rolling r = new Rolling(); int p = 0; boolean fresh = true;
        while (p < n) {
            int match = -1;
            if (p + B <= n) {
                if (fresh) { r.init(nw, p, B); fresh = false; }
                List<Integer> cand = byWeak.get(r.value());
                if (cand != null) {
                    long s = 0; boolean have = false;
                    List<Integer> order = cand;
                    if (bug("LAST_CANDIDATE")) { order = new ArrayList<>(cand); Collections.reverse(order); }
                    for (int idx : order) {
                        if (bug("WEAK_ONLY")) { match = idx; break; }
                        if (!have) { s = strong(nw, p, B); have = true; }       // computed at most once per position, only on a weak hit
                        if (s == sig.strong()[idx]) { match = idx; break; }
                    }
                }
            }
            if (match < 0 && shortTail && !bug("NO_TAIL") && (bug("TAIL_ANYWHERE") ? p + tailLen <= n : n - p == tailLen)
                    && weakScratch(nw, p, tailLen) == sig.weak()[full] && strong(nw, p, tailLen) == sig.strong()[full]) {
                em.copy(full); p += tailLen; fresh = true; continue;
            }
            if (match >= 0) { em.copy(match); p += B; fresh = !bug("STALE_WEAK"); if (bug("STALE_WEAK") && p + B <= n) r.init(nw, p - 1, B); continue; }
            em.literal(nw[p]);
            if (p + B < n && !fresh) r.roll(nw[p], nw[p + B]); else fresh = true;
            p++;
        }
        return em.done();
    }
    // ---------- the reference: the same greedy rule by comparing bytes directly ----------
    static List<Op> deltaBrute(byte[] old, int B, byte[] nw) {
        int n = nw.length, full = old.length / B, tailLen = old.length % B; Emitter em = new Emitter(); int p = 0;
        while (p < n) {
            int match = -1;
            if (p + B <= n) for (int i = 0; i < full && match < 0; i++) if (Arrays.equals(old, i * B, i * B + B, nw, p, p + B)) match = i;
            if (match >= 0) { em.copy(match); p += B; continue; }
            if (tailLen > 0 && n - p == tailLen && Arrays.equals(old, full * B, old.length, nw, p, n)) { em.copy(full); p = n; continue; }
            em.literal(nw[p]); p++;
        }
        return em.done();
    }

    // ---------- wire format: varint B, varint new length, then ops: 0 varint(len) bytes | 1 varint(first) varint(count) ----------
    static void varint(ByteArrayOutputStream o, long v) {
        if (bug("VARINT_7BIT")) { o.write((int) (v & 0x7f)); return; }
        while (v >= 0x80) { o.write((int) (v & 0x7f) | 0x80); v >>>= 7; } o.write((int) v);
    }
    static int varLen(long v) { int k = 1; while (v >= 0x80) { v >>>= 7; k++; } return k; }
    static byte[] encode(int B, int newLen, List<Op> ops) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); varint(o, B); varint(o, newLen);
        for (Op op : ops) {
            if (op instanceof Lit l) { o.write(0); varint(o, l.bytes().length); o.writeBytes(l.bytes()); }
            else if (op instanceof Copy c) { o.write(1); varint(o, c.first()); varint(o, c.count()); }
        }
        return o.toByteArray();
    }
    static long sizeFormula(int B, int newLen, List<Op> ops) {
        long s = varLen(B) + varLen(newLen);
        for (Op op : ops) s += op instanceof Lit l ? 1 + varLen(l.bytes().length) + l.bytes().length : 1 + varLen(((Copy) op).first()) + varLen(((Copy) op).count());
        return s;
    }
    static final class In { final byte[] d; int i; In(byte[] d) { this.d = d; } int u8() { return d[i++] & 0xff; } long var() { long v = 0; int sh = 0, x; do { x = u8(); v |= (long) (x & 0x7f) << sh; sh += 7; } while ((x & 0x80) != 0); return v; } }
    static byte[] apply(byte[] old, byte[] delta) {
        In in = new In(delta); int B = (int) in.var(), n = (int) in.var(); byte[] out = new byte[n]; int w = 0;
        while (in.i < delta.length) {
            int tag = in.u8();
            if (tag == 0) { int len = (int) in.var(); System.arraycopy(delta, in.i, out, w, len); in.i += len; w += len; }
            else { int first = (int) in.var(), count = (int) in.var();
                for (int b = first; b < first + count; b++) { int off = b * B, len = bug("COPY_FULL_BLOCK") ? B : Math.min(B, old.length - off); System.arraycopy(old, off, out, w, len); w += len; } }
        }
        if (w != n) throw new IllegalStateException("wrote " + w + " of " + n);
        return out;
    }
    static byte[] sync(byte[] old, byte[] nw, int B) { return encode(B, nw.length, delta(signature(old, B), nw)); }

    // ---------- printing ----------
    static String show(List<Op> ops) {
        StringBuilder sb = new StringBuilder();
        for (Op op : ops) {
            if (sb.length() > 0) sb.append(' ');
            if (op instanceof Copy c) sb.append('C').append(c.first()).append('x').append(c.count());
            else { sb.append("L\""); for (byte x : ((Lit) op).bytes()) { int u = x & 0xff; if (u >= 32 && u < 127 && u != '"' && u != '\\') sb.append((char) u); else sb.append(String.format("\\x%02x", u)); } sb.append('"'); }
        }
        return sb.length() == 0 ? "(no ops)" : sb.toString();
    }
    static String hex(byte[] b) { StringBuilder sb = new StringBuilder(); for (byte x : b) sb.append(sb.length() == 0 ? "" : " ").append(String.format("%02x", x & 0xff)); return sb.toString(); }
    static byte[] s(String x) { return x.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1); }

    // ---------- tests ----------
    static int failed; static List<String> fails = new ArrayList<>();
    static void t(boolean ok, String name) { if (!ok) { failed++; fails.add(name); } if (BUGS.isEmpty()) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + name); }
    static boolean roundTrip(byte[] old, byte[] nw, int B) { try { return Arrays.equals(apply(old, sync(old, nw, B)), nw); } catch (RuntimeException e) { return false; } }
    static String ops(String old, String nw, int B) { return show(delta(signature(s(old), B), s(nw))); }
    static void tests() {
        failed = 0; fails.clear();
        t(ops("abcdefghijkl", "abcdefghijkl", 4).equals("C0x3"), "1. identical file: one copy run of all 3 blocks");
        t(ops("abcdefghijkl", "abcdXefghijkl", 4).equals("C0x1 L\"X\" C1x2") && roundTrip(s("abcdefghijkl"), s("abcdXefghijkl"), 4), "2. one inserted byte costs one literal; the copy run after it merges");
        t(ops("abcdefghij", "xxabcdefghij", 4).equals("L\"xx\" C0x3") && roundTrip(s("abcdefghij"), s("xxabcdefghij"), 4), "3. a prefix, then blocks 0, 1 and the short tail block 2 (matched at the very end) in one run");
        t(ops("abcdefghij", "ijabcdefgh", 4).equals("L\"ij\" C0x2"), "4. the short tail block is not matched away from the end");
        t(ops("abcdefghijkl", "abcdijkl", 4).equals("C0x1 C2x1"), "5. a deleted block: copies 0 and 2 stay separate runs");
        t(ops("abcdabcdxyzw", "abcd", 4).equals("C0x1"), "6. duplicate blocks in the old file: the lowest index wins");
        t(weakScratch(s("abcd"), 0, 4) == weakScratch(s("babe"), 0, 4) && ops("abcd", "babe", 4).equals("L\"babe\"") && roundTrip(s("abcd"), s("babe"), 4), "7. \"abcd\" and \"babe\" share a weak checksum; the strong checksum rejects the false match");
        t(ops("", "hello", 4).equals("L\"hello\"") && ops("hello", "", 4).equals("(no ops)") && roundTrip(new byte[0], s("hello"), 4) && roundTrip(s("hello"), new byte[0], 4), "8. empty old file (all literal) and empty new file (no ops)");
        byte[] hi = new byte[64]; for (int i = 0; i < 64; i++) hi[i] = (byte) (255 - 3 * i);
        byte[] hi2 = Arrays.copyOf(hi, 65); System.arraycopy(hi, 10, hi2, 11, 54); hi2[10] = (byte) 0x80;
        t(rollingOk(hi2, 8) && show(delta(signature(hi, 8), hi2)).equals("C0x1 L\"\\xe7\\xe4\\x80\\xe1\\xde\\xdb\\xd8\\xd5\\xd2\" C2x6") && roundTrip(hi, hi2, 8), "9. bytes above 127: rolling = from scratch, and the delta finds blocks after the edit");
        byte[] lit = new byte[300]; for (int i = 0; i < 300; i++) lit[i] = (byte) ('a' + i % 26);
        t(hex(sync(new byte[0], lit, 512)).startsWith("80 04 ac 02 00 ac 02 61 62") && roundTrip(new byte[0], lit, 512), "10. a 300-byte literal run: varints 512 = 80 04 and 300 = ac 02");
        t(ops("abcdefgh", "abc", 4).equals("L\"abc\"") && ops("abc", "abc", 4).equals("C0x1"), "11. new file shorter than a block: literal, unless it equals a short last block");
        t(hex(sync(s("abcdefghijkl"), s("abcdXefghijkl"), 4)).equals("04 0d 01 00 01 00 01 58 01 01 02"), "12. the wire bytes of test 2");
        t(ops("abc", "cab", 1).equals("C2x1 C0x2"), "13. block size 1: every byte is a block");
    }
    static boolean rollingOk(byte[] d, int B) {
        if (d.length < B) return true;
        Rolling r = new Rolling(); r.init(d, 0, B);
        for (int p = 0; ; p++) { if (r.value() != weakScratch(d, p, B)) return false; if (p + B >= d.length) return true; r.roll(d[p], d[p + B]); }
    }

    // ---------- random checks ----------
    static byte[] randomOld(Random r) {
        int n = r.nextInt(300), shape = r.nextInt(3); byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) (shape == 0 ? 'a' + r.nextInt(3) : shape == 1 ? 'a' + r.nextInt(26) : 128 + r.nextInt(128));
        return b;
    }
    static byte[] edit(Random r, byte[] old) {
        List<Byte> x = new ArrayList<>(); for (byte b : old) x.add(b);
        int edits = r.nextInt(5);
        for (int e = 0; e < edits; e++) {
            int kind = r.nextInt(4), pos = x.isEmpty() ? 0 : r.nextInt(x.size() + 1), len = 1 + r.nextInt(12);
            if (kind == 0) for (int i = 0; i < len; i++) x.add(Math.min(pos, x.size()), (byte) ('A' + r.nextInt(26)));                 // insert
            else if (kind == 1) for (int i = 0; i < len && pos < x.size(); i++) x.remove(pos);                                       // delete
            else if (kind == 2) for (int i = 0; i < len && pos + i < x.size(); i++) x.set(pos + i, (byte) ('A' + r.nextInt(26)));     // replace
            else if (!x.isEmpty()) { int from = r.nextInt(x.size()), l = Math.min(len, x.size() - from); List<Byte> mv = new ArrayList<>(x.subList(from, from + l)); x.subList(from, from + l).clear(); x.addAll(r.nextInt(x.size() + 1), mv); }   // move a piece
        }
        byte[] b = new byte[x.size()]; for (int i = 0; i < b.length; i++) b[i] = x.get(i); return b;
    }
    static boolean identityOk(Signature sig, byte[] old) {                     // syncing a file against itself: no literal bytes at all, and it still rebuilds
        List<Op> d = delta(sig, old); for (Op op : d) if (op instanceof Lit) return false;
        return Arrays.equals(apply(old, encode(sig.blockSize(), old.length, d)), old);
    }
    static int randomChecks() {
        int bad = 0;
        for (int c = 0; c < 2000; c++) {
            Random r = new Random((98_000 + c) * 0x9E3779B97F4A7C15L);
            byte[] old = randomOld(r), nw = edit(r, old); int B = 1 + r.nextInt(16);
            boolean ok;
            try {
                Signature sig = signature(old, B); List<Op> d = delta(sig, nw); byte[] enc = encode(B, nw.length, d);
                ok = rollingOk(nw, B) && rollingOk(old, B)
                  && show(d).equals(show(deltaBrute(old, B, nw)))
                  && Arrays.equals(apply(old, enc), nw)
                  && enc.length == sizeFormula(B, nw.length, d)
                  && sig.wireBytes() == 8 + 12 * ((old.length + B - 1) / B)
                  && identityOk(sig, old);
            } catch (RuntimeException e) { ok = false; }
            if (!ok) bad++;
        }
        return bad;
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) {                        // for xcheck.py: the same random pairs, delta bytes in hex
            for (int c = 0; c < 500; c++) { Random r = new Random((98_000 + c) * 0x9E3779B97F4A7C15L); byte[] old = randomOld(r), nw = edit(r, old); int B = 1 + r.nextInt(16);
                System.out.println(B + "|" + hex(old) + "|" + hex(nw) + "|" + hex(sync(old, nw, B))); }
            return;
        }
        System.out.println("== 1. The weak checksum by hand ==");
        byte[] ab = s("abcde"); Rolling r = new Rolling(); r.init(ab, 0, 4);
        System.out.printf("  \"abcd\": a = %d, b = %d, weak = 0x%08x%n", r.a, r.b, r.value());
        r.roll(ab[0], ab[4]);
        System.out.printf("  roll to \"bcde\": a = %d, b = %d (from scratch: 0x%08x, rolled: 0x%08x)%n", r.a, r.b, weakScratch(ab, 1, 4), r.value());
        System.out.printf("  \"babe\": weak = 0x%08x, the same as \"abcd\"; strong 0x%016x vs 0x%016x%n", weakScratch(s("babe"), 0, 4), strong(s("babe"), 0, 4), strong(s("abcd"), 0, 4));
        System.out.println("\n== 2. A worked sync ==");
        String o = "the quick brown fox jumps over the lazy dog", nw = "the quick red fox jumps over the lazy dog!";
        Signature sg = signature(s(o), 8); List<Op> d = delta(sg, s(nw)); byte[] enc = encode(8, nw.length(), d);
        System.out.printf("  old (%d bytes, block 8): %d blocks, signature %d bytes%n", o.length(), sg.blocks(), sg.wireBytes());
        System.out.printf("  new (%d bytes): %s%n", nw.length(), show(d));
        System.out.printf("  delta %d bytes: %s%n", enc.length, hex(enc));
        System.out.printf("  applied: \"%s\" (matches: %b)%n", new String(apply(s(o), enc), java.nio.charset.StandardCharsets.ISO_8859_1), Arrays.equals(apply(s(o), enc), s(nw)));
        System.out.println("\n== 3. Tests ==");
        tests(); System.out.println("  " + (13 - failed) + "/13 tests pass");
        System.out.println("\n== 4. Random checks and planted bugs ==");
        System.out.printf("  real design: %,d of 2,000 random edits fail (rolling = scratch, delta = brute force, round trip, size formula, identity)%n", randomChecks());
        String[] bugs = {"SIGNED_BYTE", "ROLL_B_OLD_A", "WEAK_ONLY", "NO_TAIL", "TAIL_ANYWHERE", "STALE_WEAK", "LAST_CANDIDATE", "MERGE_ANY", "NO_FINAL_FLUSH", "VARINT_7BIT", "COPY_FULL_BLOCK"};
        int caught = 0;
        for (String b : bugs) { BUGS.add(b); tests(); int tf = failed; List<String> which = new ArrayList<>(fails); int rc = randomChecks(); BUGS.clear(); if (tf + rc > 0) caught++;
            System.out.printf("  planted bug %-16s %2d tests failed, %,5d of 2,000 random edits fail%s%n", b, tf, rc, tf > 0 && tf <= 2 ? "  (tests " + String.join(", ", which.stream().map(x -> x.substring(0, x.indexOf('.'))).toList()) + ")" : ""); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. The weak checksum by hand ==
  "abcd": a = 394, b = 980, weak = 0x03d4018a
  roll to "bcde": a = 398, b = 990 (from scratch: 0x03de018e, rolled: 0x03de018e)
  "babe": weak = 0x03d4018a, the same as "abcd"; strong 0x420fc26fa13e665e vs 0xe2fc714c4727ee93

== 2. A worked sync ==
  old (43 bytes, block 8): 6 blocks, signature 80 bytes
  new (42 bytes): C0x1 L"k red " C2x3 L"dog!"
  delta 22 bytes: 08 2a 01 00 01 00 06 6b 20 72 65 64 20 01 02 03 00 04 64 6f 67 21
  applied: "the quick red fox jumps over the lazy dog!" (matches: true)

== 3. Tests ==
  pass  1. identical file: one copy run of all 3 blocks
  pass  2. one inserted byte costs one literal; the copy run after it merges
  pass  3. a prefix, then blocks 0, 1 and the short tail block 2 (matched at the very end) in one run
  pass  4. the short tail block is not matched away from the end
  pass  5. a deleted block: copies 0 and 2 stay separate runs
  pass  6. duplicate blocks in the old file: the lowest index wins
  pass  7. "abcd" and "babe" share a weak checksum; the strong checksum rejects the false match
  pass  8. empty old file (all literal) and empty new file (no ops)
  pass  9. bytes above 127: rolling = from scratch, and the delta finds blocks after the edit
  pass  10. a 300-byte literal run: varints 512 = 80 04 and 300 = ac 02
  pass  11. new file shorter than a block: literal, unless it equals a short last block
  pass  12. the wire bytes of test 2
  pass  13. block size 1: every byte is a block
  13/13 tests pass

== 4. Random checks and planted bugs ==
  real design: 0 of 2,000 random edits fail (rolling = scratch, delta = brute force, round trip, size formula, identity)
  planted bug SIGNED_BYTE       1 tests failed,   676 of 2,000 random edits fail  (tests 9)
  planted bug ROLL_B_OLD_A      5 tests failed, 1,942 of 2,000 random edits fail
  planted bug WEAK_ONLY         1 tests failed,   397 of 2,000 random edits fail  (tests 7)
  planted bug NO_TAIL           2 tests failed, 1,578 of 2,000 random edits fail  (tests 3, 11)
  planted bug TAIL_ANYWHERE     1 tests failed,   193 of 2,000 random edits fail  (tests 4)
  planted bug STALE_WEAK        8 tests failed, 1,873 of 2,000 random edits fail
  planted bug LAST_CANDIDATE    1 tests failed,   315 of 2,000 random edits fail  (tests 6)
  planted bug MERGE_ANY         2 tests failed,   244 of 2,000 random edits fail  (tests 5, 13)
  planted bug NO_FINAL_FLUSH    4 tests failed,   357 of 2,000 random edits fail
  planted bug VARINT_7BIT       1 tests failed, 1,164 of 2,000 random edits fail  (tests 10)
  planted bug COPY_FULL_BLOCK   1 tests failed, 1,578 of 2,000 random edits fail  (tests 3)
  11/11 planted bugs caught
```

---

## 8. How the built-in pieces work inside

**One-line summary:** a hash map does the lookup, `MessageDigest` the strong checksum, and boxing is the hidden cost of the miss path.

| Built-in | What it does inside | Cost |
|---|---|---|
| `HashMap<Integer, List<Integer>>` | `get(r.value())` boxes the `int` (values outside −128..127 allocate a new `Integer`), hashes it, and walks one bin | O(1) expected, but an allocation per byte on the miss path; section 10's random file ran at only 35.0–43.4 MB/s, mostly this |
| `MessageDigest.getInstance("MD5")` | Looks the algorithm up among the security providers and returns a new digest object; `update` + `digest` hash the bytes | O(B) per call plus a lookup and allocation; a real implementation keeps one instance and calls `reset()` |
| `computeIfAbsent(weak, k -> new ArrayList<>())` | Builds the table of candidates per weak sum in block order | O(1) per block |
| `Arrays.equals(a, from, to, b, from, to)` (JDK 9+) | Compares ranges with an intrinsic vectorised mismatch | O(B); used by the brute-force reference |
| `ByteArrayOutputStream.writeBytes` (JDK 11+) | Appends to a growing `byte[]` (doubles when full) | amortised O(1) per byte |
| `System.arraycopy` in `apply` | A native memory move; safe here because source (old file or delta) and destination (output) are different arrays | O(len), the reason apply ran at 3450.6–3735.9 MB/s |
| `sealed interface Op permits Copy, Lit` + records + `instanceof Copy c` | JDK 17 sealed types and JDK 16 pattern matching: the compiler knows there are only two kinds of operation | free at run time |

**Why the miss path matters:** a file with nothing in common with the basis costs a roll, a box and a failed lookup per byte. rsync puts a small table indexed by 16 bits of the weak sum (its "tag table", as I know it) in front of the full search, so most misses cost one array read; a primitive `int`→`int[]` open-addressing table would do the same here.

---

## 9. Dry run: old `abcdefghijkl`, new `abcdXefghijkl`, B = 4

**One-line summary:** copy, one literal, then the window rolls into the next block and the copy run resumes.

Signature: block 0 `abcd`, block 1 `efgh`, block 2 `ijkl`; no short tail (12 is a multiple of 4).

| p | Window | Weak hit? | Strong equal? | Emit | Next |
|---|---|---|---|---|---|
| 0 | `abcd` | block 0 | yes | copy 0 → `C0x1` | p = 4, recompute |
| 4 | `Xefg` | no | — | literal `X` | roll out `X`, in `h`; p = 5 |
| 5 | `efgh` | block 1 | yes | copy 1 → new run `C1x1` (a literal is in between) | p = 9, recompute |
| 9 | `ijkl` | block 2 | yes | copy 2 → merged into `C1x2` | p = 13 = n, done |

**Delta:** `C0x1 L"X" C1x2`. **Bytes:** `04 0d | 01 00 01 | 00 01 58 | 01 01 02`:
- `04` block size 4, `0d` new length 13.
- `01 00 01`: copy, first block 0, count 1.
- `00 01 58`: literal run of 1 byte, `X` (0x58).
- `01 01 02`: copy, first block 1, count 2.

11 bytes instead of 13, and the gap grows with the file: in section 7's worked sync, 42 bytes became a 22-byte delta, and in section 10, 8 MB became 202 KB.

**The worked sync in section 7 shows the tail rule:** the old file ends with the short block `dog`, but the new file ends with `dog!`, so at `d` the remaining length is 4, not 3, and `dog!` goes as literals.

---

## 10. Sizes and speed, measured

**One-line summary:** the block size trades signature bytes against literal bytes; the model 12N/B + E·B predicts the best size.

```java
import java.util.*;

public class SyncTimed {                                                        // LLD Day 98: sizes (deterministic) and speeds (vary run to run) of the sync on an 8 MB file
    public static void main(String[] args) {
        Random r = new Random(98);
        String[] words = new String[2000]; for (int i = 0; i < words.length; i++) { StringBuilder w = new StringBuilder(); int len = 2 + r.nextInt(8); for (int k = 0; k < len; k++) w.append((char) ('a' + r.nextInt(26))); words[i] = w.toString(); }
        StringBuilder sb = new StringBuilder(); while (sb.length() < 8 << 20) sb.append(words[(int) Math.min(words.length - 1, -Math.log(1 - r.nextDouble()) * 300)]).append(r.nextInt(12) == 0 ? ".\n" : " ");
        byte[] old = SyncLab.s(sb.substring(0, 8 << 20));
        int E = 100; byte[] nw = old;                                           // 100 scattered edits of 1-64 bytes
        for (int e = 0; e < E; e++) {
            int pos = r.nextInt(nw.length), len = 1 + r.nextInt(64), kind = r.nextInt(3);
            byte[] ins = new byte[len]; for (int i = 0; i < len; i++) ins[i] = (byte) ('A' + r.nextInt(26));
            if (kind == 0) { byte[] x = new byte[nw.length + len]; System.arraycopy(nw, 0, x, 0, pos); System.arraycopy(ins, 0, x, pos, len); System.arraycopy(nw, pos, x, pos + len, nw.length - pos); nw = x; }
            else if (kind == 1) { int l = Math.min(len, nw.length - pos); byte[] x = new byte[nw.length - l]; System.arraycopy(nw, 0, x, 0, pos); System.arraycopy(nw, pos + l, x, pos, nw.length - pos - l); nw = x; }
            else { nw = nw.clone(); for (int i = 0; i < len && pos + i < nw.length; i++) nw[pos + i] = ins[i]; }
        }
        System.out.printf("== 1. Sizes: old %,d bytes, new %,d bytes after %d scattered edits ==%n", old.length, nw.length, E);
        System.out.println("  block   signature        delta   literal bytes   copy runs   total on the wire   model 12N/B + E*B   vs sending the file");
        int[] Bs = {256, 1024, 4096, 16384, 65536};
        for (int B : Bs) {
            SyncLab.Signature sig = SyncLab.signature(old, B); List<SyncLab.Op> d = SyncLab.delta(sig, nw); byte[] enc = SyncLab.encode(B, nw.length, d);
            long lit = 0, runs = 0; for (SyncLab.Op op : d) if (op instanceof SyncLab.Lit l) lit += l.bytes().length; else runs++;
            if (!Arrays.equals(SyncLab.apply(old, enc), nw)) throw new AssertionError("round trip " + B);
            long total = sig.wireBytes() + enc.length;
            System.out.printf("  %6d %,11d %,12d %,15d %,11d %,19d %,19d %,20.1fx less%n", B, sig.wireBytes(), enc.length, lit, runs, total, 12L * old.length / B + (long) E * B, nw.length / (double) total);
        }
        System.out.printf("  best block size by the model: sqrt(12N/E) = %,.0f bytes%n", Math.sqrt(12.0 * old.length / E));
        byte[] rnd = new byte[old.length]; new Random(7).nextBytes(rnd);
        System.out.println("\n== 2. Speeds (MB/s of input; best of 3 after a warm-up) ==");
        System.out.println("  block   signature   delta (edited file)   delta (random file: every position misses)   apply");
        for (int B : new int[]{1024, 16384}) {
            double sigS = 1e9, delS = 1e9, rndS = 1e9, appS = 1e9;
            for (int rep = 0; rep < 4; rep++) {
                long t0 = System.nanoTime(); SyncLab.Signature sig = SyncLab.signature(old, B);
                long t1 = System.nanoTime(); byte[] enc = SyncLab.encode(B, nw.length, SyncLab.delta(sig, nw));
                long t2 = System.nanoTime(); SyncLab.delta(sig, rnd);
                long t3 = System.nanoTime(); byte[] back = SyncLab.apply(old, enc);
                long t4 = System.nanoTime();
                if (back.length != nw.length) throw new AssertionError();
                if (rep > 0) { sigS = Math.min(sigS, (t1 - t0) / 1e9); delS = Math.min(delS, (t2 - t1) / 1e9); rndS = Math.min(rndS, (t3 - t2) / 1e9); appS = Math.min(appS, (t4 - t3) / 1e9); }
            }
            double mb = old.length / 1048576.0;
            System.out.printf("  %6d %11.1f %21.1f %44.1f %7.1f%n", B, mb / sigS, mb / delS, mb / rndS, mb / appS);
        }
    }
}
```

Real output (JDK 21):

```text
== 1. Sizes: old 8,388,608 bytes, new 8,388,421 bytes after 100 scattered edits ==
  block   signature        delta   literal bytes   copy runs   total on the wire   model 12N/B + E*B   vs sending the file
     256     393,224       29,312          28,485         101             422,536             418,816                 19.9x less
    1024      98,312      103,948         103,237          98             202,260             200,704                 41.5x less
    4096      24,584      401,869         401,221          93             426,453             434,176                 19.7x less
   16384       6,152    1,507,708       1,507,141          75           1,513,860           1,644,544                  5.5x less
   65536       1,544    4,653,145       4,652,869          39           4,654,689           6,555,136                  1.8x less
  best block size by the model: sqrt(12N/E) = 1,003 bytes

== 2. Speeds (MB/s of input; best of 3 after a warm-up) ==
  block   signature   delta (edited file)   delta (random file: every position misses)   apply
    1024       456.4                 326.2                                         35.0  3450.6
   16384       502.4                 155.7                                         37.1  3854.5
```

- **The U-shaped cost:** small blocks make a big signature (393 KB at 256 bytes), large blocks waste a whole block of literals for each edit (4.65 MB of literals at 64 KB). The best measured was 1,024 bytes: 202,260 bytes in total, 41.5× less than sending the file.
- **The model** 12N/B + E·B (signature plus about one block of literals per edit) predicted each total within a few percent for small blocks (418,816 vs 422,536; 200,704 vs 202,260), and put the best size at √(12N/E) = 1,003 bytes. For large blocks it overestimates, because several edits fall into the same block.
- **Speeds:** the signature ran at 456.4–495.3 MB/s (an MD5 per block dominates), the delta at 326.2–402.8 MB/s for B = 1,024 but 155.2–178.0 MB/s for B = 16,384: with big blocks, more of the file is literal and goes through the slow per-byte miss path. A completely different file ran at 35.0–43.4 MB/s. Applying is a memory copy: 3450.6–3735.9 MB/s.
- **rsync's own rule** (as I know it) picks a block size of about √(file size), rounded, with a floor of 700 bytes; today's model says the right answer also depends on how many edits you expect.

---

## 11. Extensibility: likely follow-ups

**One-line summary:** the same three calls grow into a real tool.

| Follow-up | Change |
|---|---|
| "Verify the result" | Send a whole-file strong checksum with the delta; if the rebuilt file differs (a strong-checksum collision), retry with a different checksum seed |
| "Compress the literals" | Pass literal runs through DEFLATE or zstd (rsync's `-z`), ideally with the matched blocks as a dictionary |
| "Don't send the signature" | zsync: the server publishes the signature next to the file, and the client does the sliding search and fetches only the missing ranges with HTTP range requests |
| "Many files" | Sync the file list first (sizes and modification times), skip unchanged files, delta the rest |
| "Insertions shift fixed blocks" | They don't hurt here (the window slides byte by byte); for deduplication across many files, content-defined chunking (system design Day 15) gives boundaries that survive insertions |
| "Very large files" | Stream the new file through a buffer of B + chunk bytes instead of loading it; the table stays O(blocks) |
| "Adversarial input" | Weak checksums are easy to collide on purpose; seed the weak sum or the strong one per session so an attacker can't precompute collisions |

---

## 12. Common mistakes

**One-line summary:** signed bytes, stale windows and trusting the weak checksum.

1. **Trusting the weak checksum:** collisions are common (`abcd`/`babe`); always confirm.
2. **Signed bytes in the rolling update:** passes on ASCII, breaks on binary files.
3. **Using the old `a` in the `b` update:** the formula is `b' = b − L·out + a'` with the new `a`.
4. **Rolling on after a match** instead of recomputing the window at the new position.
5. **Rolling past the end of the file:** stop rolling when `p + B` reaches `n`; the last bytes are literals unless the short tail matches.
6. **Copying a full B bytes for the short last block** in the applier.
7. **Forgetting to flush the last literal run:** the file comes back short.
8. **Writing a length ≥ 128 in one byte:** varints need a continuation bit.
9. **Merging any two adjacent copies** instead of only consecutive block numbers.
10. **Computing the strong checksum at every position** "to be safe": correct, but tens of times slower.

---

## 13. Every-corner checklist

**One-line summary:** say these before you finish.

- [ ] Weak checksum definition, mod 2^16, unsigned bytes, the rolling formulas.
- [ ] Strong checksum on weak hits only; what happens on a strong collision (whole-file check).
- [ ] Short last block: where it may match.
- [ ] Duplicate blocks: which index wins.
- [ ] After a match: jump B and recompute.
- [ ] Near the end of the file: stop rolling, emit literals, try the tail.
- [ ] Copy-run merging, literal runs, varints, the length header.
- [ ] Empty basis, empty new file, a new file shorter than B, B = 1.
- [ ] Block size choice: 12N/B + E·B; √(12N/E).
- [ ] Who computes what, and what crosses the network.

---

## 14. Interview questions with answers

**One-line summary:** 30-second answers.

1. **How does rsync avoid sending the whole file?** The receiver sends per-block checksums of its copy; the sender finds those blocks anywhere in the new file with a rolling checksum and sends only block references and new bytes.
2. **Why a rolling checksum?** A matching block can start at any byte offset, so the sender must check every position; a rolling sum updates in O(1) per byte instead of O(B).
3. **Why two checksums?** The weak one is cheap but collides (`abcd` and `babe`); the strong one is expensive but reliable, so it's computed only when the weak one hits.
4. **Write the rolling update.** `a' = (a − out + in) mod 2^16`; `b' = (b − L·out + a') mod 2^16`; weak = `b << 16 | a`.
5. **How do you pick the block size?** Total ≈ 12N/B + E·B; the minimum is at √(12N/E). For 8 MB and 100 edits that's about 1 KB, and it measured 202 KB in total, 41.5× less than the file.
6. **What if the files share nothing?** The delta is all literals (plus a few bytes of framing) and the signature was wasted; for small files or a fresh copy, send the whole file.
7. **What does an insertion cost?** About one block of literals: the window slides past the inserted bytes and finds the next block (dry run: one literal for one inserted byte).
8. **Why is the receiver the one that computes the signature?** It's the side with the old file; the signature is small, so the expensive search happens on the side with the new file.
9. **What's the risk with a 64-bit strong checksum?** A collision would silently corrupt the file; it's astronomically unlikely by chance, but a whole-file checksum after the rebuild catches it, and seeding stops deliberate collisions.
10. **rsync vs content-defined chunking?** rsync compares two versions of one file with fixed blocks and a byte-by-byte search; content-defined chunking (Dropbox, backup tools) cuts at content-chosen boundaries so identical chunks can be deduplicated across files and versions by hash alone.

---

## 15. Scenario-based questions

**One-line summary:** what you'd do.

1. **"Nightly sync of 50 GB database dumps over a WAN takes hours."** Use delta sync with a block size around √(12N/E) for the expected change rate (tens of KB for 50 GB), compress the literals, and make sure the dump order is stable so unchanged rows stay in place.
2. **"Delta sync of VM images is slow on the sender's CPU."** The miss path dominates (random-looking regions); add a 16-bit tag table in front of the lookup, reuse the digest object, and use a faster strong hash (xxHash-style) where security isn't a concern.
3. **"A user's synced file was corrupted once."** Probably no whole-file verification: add a strong whole-file checksum to the delta and retry with a different seed on mismatch.
4. **"Mobile clients download app updates."** Server-side: precompute deltas between popular versions (bsdiff/courgette style) or publish zsync-style signatures so clients fetch only missing ranges over HTTP.
5. **"Millions of small files sync slowly."** Per-file overhead dominates; batch the file list, skip by size and modification time, send small files whole, and pipeline requests.

---

## 16. Quick revision

**One-line summary:** the ten lines to read the night before.

- Receiver: signature = per block (B bytes, last may be short) a weak and a strong checksum: 8 + 12 × blocks bytes.
- Weak: a = Σ x, b = Σ (L − k)·x, mod 2^16; weak = b << 16 | a. Unsigned bytes.
- Roll: a' = a − out + in; b' = b − L·out + a' (the new a).
- Sender: weak lookup → strong confirm → copy and jump B (recompute), else literal and roll.
- Lowest block index wins; short last block only at the end of the new file.
- Copy runs (first, count), literal runs, varints; length first.
- `abcd` and `babe` collide on the weak sum: always confirm.
- Cost ≈ 12N/B + E·B; best B ≈ √(12N/E): 1,024 bytes gave 202,260 bytes for 8 MB with 100 edits (41.5× less).
- The miss path (roll + lookup per byte) is the slow path: 35.0–43.4 MB/s on unrelated data here.
- Whole-file checksum after apply; seed checksums against deliberate collisions.
