# Backend Day 106: How SHA-256 and HMAC Work Inside (SHA-256 **pads** the message to whole 64-byte blocks with a 1 bit, zeros and the bit length, then runs each block through **64 rounds** of additions, rotations and bit mixing that update eight 32-bit words, and **adds the result back** into the running state; the final eight words are the digest. **HMAC** hashes twice with the key mixed in (`H(key ^ opad || H(key ^ ipad || message))`), which is what makes it a safe MAC where `H(key || message)` is not)

**Goal:**
- Know what SHA-256 computes, step by step: the padding rule (a message of 55 bytes fits one block, 56 needs two), the 64-word message schedule, the 64 rounds, the feed-forward, and the big-endian output, well enough to write it in about 80 lines of Java that matches `MessageDigest` on every input.
- Know where the "magic" constants come from (fractional parts of square and cube roots of the first primes) and why that matters (nobody could have hidden a weakness in them).
- Know HMAC exactly (RFC 2104): keys longer than 64 bytes are hashed first, shorter ones are padded with zeros, `ipad = 0x36`, `opad = 0x5c`.
- See the **length-extension attack** work: from `SHA-256(secret || message)` and the lengths alone, the lab forges a valid tag for `message || padding || "&role=admin"` without the secret; HMAC stops it.
- Know the costs: `MessageDigest` SHA-256 at about 1,554–1,719 MB/s here with the CPU's SHA instructions, 204–227 MB/s without them, a plain Java rebuild at 129–143 MB/s, and about 97–112 ns per small message (most of a short HMAC is fixed cost).
- Ready for: "How does SHA-256 work?", "Hash vs MAC vs signature?", "Why not `sha256(secret + data)` for API signatures?", "What is HMAC and why two hashes?", "Is `MessageDigest` thread-safe?", "How do you compare tokens safely?", "Can I hash passwords with SHA-256?".

**Run:** `javac ShaLab.java && java ShaLab` on JDK 21 (about 17 s: the constants, padding, 10 published test vectors, 10,000 random messages and HMAC keys against the JDK, the length-extension attack, and 9 planted bugs). The timed part uses the lab's classes: `javac ShaLab.java ShaTimed.java && java ShaTimed` (about 40 s; it starts a second JVM with the SHA-256 intrinsic switched off).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs (with SHA extensions) that other programs may share.
- `ShaLab` printed the same output on 6 runs (md5 `e942dc38`), and the pasted output is a 7th.
- **The checks, with the JDK as the reference:**
  - **10 published test vectors:** the SHA-256 examples from FIPS 180-4 (`"abc"`, the empty string, the 56-byte two-block message, a million `a`) and RFC 4231's HMAC-SHA256 cases 1–4, 6 and 7 (case 5 tests truncated output, which I skipped). I typed the expected hex values from memory of those documents; the program asserts that the **JDK** produces each of them before comparing mine, so a typo would have stopped the run. None did.
  - **The constants:** computed with `double` square and cube roots, then checked against exact integer roots with `BigInteger` (72 of 72 equal).
  - **10,000 random cases** (seed 1060): every length 0–299 (so every padding case), then lengths up to 3,000 with extra weight at 50–79 bytes; each message also fed in random pieces; each with a random HMAC key of 1–200 bytes (so both the "pad" and the "hash the key first" paths). Compared with `MessageDigest` and `Mac`.
  - **9 planted bugs** must each change at least one case.
- **A second, independent check, with Python 3.13:** `java ShaLab dump` prints every 10th random case (1,000 messages, about 1.1 MB) with my digest and HMAC; `xcheck.py` recomputes them with `hashlib` (OpenSSL) and `hmac`. 0 differences; 5 of the planted bugs re-dumped all disagree with Python (section 3).
- `ShaTimed`'s numbers are ranges over 7 runs (6 plus the one pasted); its "same digest" lines were true on every run.
- **What I changed after a run:**
  - The first lab used 20,000 random cases and took 33 s, uncomfortably close to my build script's 60-second limit on a shared box; I halved it to 10,000 (the bug columns are halved too; every bug is still caught).
  - My first `ShaTimed` started the second JVM with `-XX:-UseSHA256Intrinsics`, which JDK 21 refuses without `-XX:+UnlockDiagnosticVMOptions` (it's a diagnostic flag); the line printed `Error:` instead of a number. I added the unlock flag and made the program fail loudly if the child JVM fails.
  - My first draft of this lesson said SHA-512 used no intrinsic "as the numbers suggest". Before publishing I checked `java -XX:+UnlockDiagnosticVMOptions -XX:+PrintFlagsFinal -version`: `UseSHA512Intrinsics` (and the MD5, SHA-1 and SHA-3 ones) are `true` on this JDK, so I rewrote that sentence. Speeds alone do not tell you whether an intrinsic is on.
  - My session was interrupted while the timing runs were going; the 4th output file was cut off mid-way, so I threw it away and reran runs 4–6 from the same compiled classes. Run 6 overlapped with a second of practice checking, so I ran it once more on its own.
  - I added a `dump <bug>` option for `xcheck.py`; it doesn't change the normal output.

## 1. Simple explanation
> **In one line:** chop the message into 64-byte blocks (padding the last one with its length), and stir each block into a 256-bit state with 64 rounds of cheap 32-bit operations; the final state is the fingerprint.
>
> **Picture:** a cement mixer with eight compartments. Each block of message is shovelled in, the drum turns 64 times so every grain touches every compartment, and then the old contents are mixed back in so the drum can't be run backwards. After the last block, you photograph the eight compartments.

**What a cryptographic hash promises** (for SHA-256, as far as anyone publicly knows):
- **Fixed size:** any input gives 32 bytes.
- **Preimage resistance:** from a digest you can't find a message that produces it.
- **Collision resistance:** you can't find two different messages with the same digest (best known generic attack: about 2^128 work).
- **Avalanche:** flipping one input bit changes about half the output bits.

**What it does not promise:** secrecy of the input if the input is guessable (hashing a phone number doesn't hide it), or authenticity (anyone can compute a hash: that's what a MAC adds).

**The algorithm in five steps:**
1. **Pad:** append byte `0x80` (a 1 bit), then zero bytes until the length is 56 mod 64, then the message length **in bits** as a 64-bit big-endian number. `"abc"` (3 bytes) becomes exactly one 64-byte block.
2. **Split** the padded message into 64-byte blocks.
3. **Schedule:** turn a block into 16 big-endian 32-bit words, then extend to 64 words: `w[t] = w[t−16] + σ0(w[t−15]) + w[t−7] + σ1(w[t−2])`, where `σ0(x) = rotr(x,7) ^ rotr(x,18) ^ (x >>> 3)` and `σ1(x) = rotr(x,17) ^ rotr(x,19) ^ (x >>> 10)`.
4. **Compress:** copy the state into `a…h`, run 64 rounds:
   ```text
   T1 = h + Σ1(e) + Ch(e,f,g) + K[t] + w[t]      Σ1(e) = rotr(e,6) ^ rotr(e,11) ^ rotr(e,25);  Ch = (e & f) ^ (~e & g)   "e chooses f or g"
   T2 = Σ0(a) + Maj(a,b,c)                      Σ0(a) = rotr(a,2) ^ rotr(a,13) ^ rotr(a,22);  Maj = majority of the three bits
   h=g; g=f; f=e; e=d+T1; d=c; c=b; b=a; a=T1+T2
   ```
   then **add** `a…h` into the state (the feed-forward; without it each block could be undone).
5. **Output** the eight state words big-endian: 32 bytes.

**All additions are mod 2^32**, which is exactly what Java `int` addition does when it overflows. That's why SHA-256 is so natural in Java: no masking needed, as long as right shifts use `>>>`.

**HMAC in one picture:**
```text
K' = key.length > 64 ? SHA-256(key) : key, padded with zeros to 64 bytes
inner = SHA-256( (K' ^ 0x36 0x36 …) || message )
tag   = SHA-256( (K' ^ 0x5c 0x5c …) || inner )
```

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Digest** | The hash output: 32 bytes for SHA-256, shown as 64 hex characters |
| **Block** | 64 bytes (512 bits), the unit SHA-256 compresses |
| **Padding** | `0x80`, zeros, then the 64-bit bit length, making the total a multiple of 64 |
| **Message schedule** | The 64 words derived from one block's 16 |
| **Compression function** | 64 rounds that mix one block into the 8-word state |
| **Merkle–Damgård** | The construction: state = compress(state, block) for each block; the final state is the digest. It's why length extension works |
| **IV** | The initial state: fractional parts of √2, √3, √5, … √19 |
| **K** | The 64 round constants: fractional parts of ∛2 … ∛311 |
| **MAC** | Message authentication code: a tag only key holders can compute |
| **HMAC** | A MAC built from a hash by hashing twice with the key xored with `ipad` and `opad` |
| **Length extension** | Computing `H(m || pad || x)` from `H(m)` and `len(m)` without knowing `m` |
| **Constant-time comparison** | Comparing secrets without stopping at the first difference, so timing reveals nothing (`MessageDigest.isEqual`) |
| **Intrinsic** | A JDK method that the JIT replaces with hand-written machine code (here using `sha256rnds2`/`sha256msg1`/`sha256msg2` on x86, as I know them) |

## 3. The program: SHA-256 and HMAC rebuilt and compared with the JDK
> **In one line:** the rebuild matches `MessageDigest` and `Mac` on 10 published vectors and 10,000 random cases, Python's `hashlib` and `hmac` agree on 1,000 more, the length-extension attack forges a tag against `SHA-256(secret || message)` and fails against HMAC, and every planted bug breaks something.
>
> **Picture:** two clocks built from the same plans, one by hand and one by the factory, compared at 10,000 random moments.

```java
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// SHA-256 and HMAC-SHA256 rebuilt from FIPS 180-4 and RFC 2104, checked against java.security.MessageDigest and javax.crypto.Mac.
public class ShaLab {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final int[] PRIMES = new int[64];
    static { for (int n = 2, k = 0; k < 64; n++) { boolean p = true; for (int d = 2; d * d <= n; d++) if (n % d == 0) { p = false; break; } if (p) PRIMES[k++] = n; } }
    // "nothing up my sleeve" constants: the first 32 bits of the fractional parts of square roots (IV) and cube roots (K) of the first primes
    static int frac32(double x) { return (int) (long) ((x - Math.floor(x)) * 4294967296.0); }
    static final int[] K = new int[64], IV = new int[8];
    static { for (int i = 0; i < 64; i++) K[i] = frac32(Math.cbrt(PRIMES[i])); for (int i = 0; i < 8; i++) IV[i] = frac32(Math.sqrt(PRIMES[i])); }

    static final class Sha256 {
        private final int[] h = new int[8]; private final byte[] buf = new byte[64]; private int bufLen; private long total;
        private final int[] w = new int[64];
        Sha256() { reset(); }
        void reset() { System.arraycopy(IV, 0, h, 0, 8); if (bug("IV_ZERO")) Arrays.fill(h, 0); bufLen = 0; total = 0; }
        static int rotr(int x, int n) { return bug("ROTR_AS_SHIFT") ? x >>> n : Integer.rotateRight(x, n); }
        void compress(byte[] b, int off) {
            for (int t = 0; t < 16; t++)                                        // big-endian words
                w[t] = bug("LITTLE_ENDIAN_WORDS") ? (b[off + 4 * t] & 0xff) | (b[off + 4 * t + 1] & 0xff) << 8 | (b[off + 4 * t + 2] & 0xff) << 16 | b[off + 4 * t + 3] << 24
                     : b[off + 4 * t] << 24 | (b[off + 4 * t + 1] & 0xff) << 16 | (b[off + 4 * t + 2] & 0xff) << 8 | (b[off + 4 * t + 3] & 0xff);
            for (int t = 16; t < 64; t++) {                                     // the message schedule
                int s0 = rotr(w[t - 15], 7) ^ rotr(w[t - 15], 18) ^ (bug("SIGNED_SHIFT") ? w[t - 15] >> 3 : w[t - 15] >>> 3);
                int s1 = rotr(w[t - 2], 17) ^ rotr(w[t - 2], 19) ^ (w[t - 2] >>> 10);
                w[t] = w[t - 16] + s0 + w[t - 7] + s1;                          // int addition wraps mod 2^32, exactly what SHA-256 wants
            }
            int a = h[0], bb = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7];
            for (int t = 0; t < 64; t++) {
                int S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25), ch = (e & f) ^ (~e & g);
                int t1 = hh + S1 + ch + K[t] + w[t];
                int S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22), maj = (a & bb) ^ (a & c) ^ (bb & c);
                int t2 = S0 + maj;
                hh = g; g = f; f = e; e = d + t1; d = c; c = bb; bb = a; a = t1 + t2;
            }
            h[0] += a; h[1] += bb; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
            if (bug("NO_FEED_FORWARD")) { h[0] = a; h[1] = bb; h[2] = c; h[3] = d; h[4] = e; h[5] = f; h[6] = g; h[7] = hh; }
        }
        void update(byte[] in, int off, int len) {
            total += len;
            while (len > 0) {
                int n = Math.min(len, 64 - bufLen); System.arraycopy(in, off, buf, bufLen, n); bufLen += n; off += n; len -= n;
                if (bufLen == 64) { compress(buf, 0); bufLen = 0; }
            }
        }
        void update(byte[] in) { update(in, 0, in.length); }
        byte[] digest() {
            long bits = bug("LENGTH_IN_BYTES") ? total : total * 8;
            byte[] pad = new byte[(bufLen < (bug("PAD_BOUNDARY_55") ? 55 : 56) ? 56 : 120) - bufLen + 8];
            pad[0] = (byte) 0x80;                                               // a single 1 bit, then zeros, then the 64-bit length
            for (int i = 0; i < 8; i++) pad[pad.length - 1 - i] = (byte) (bits >>> (8 * i));
            long keep = total; update(pad, 0, pad.length); total = keep;
            byte[] out = new byte[32];
            for (int i = 0; i < 8; i++) { out[4 * i] = (byte) (h[i] >>> 24); out[4 * i + 1] = (byte) (h[i] >>> 16); out[4 * i + 2] = (byte) (h[i] >>> 8); out[4 * i + 3] = (byte) h[i]; }
            reset(); return out;
        }
        static byte[] of(byte[] m) { Sha256 s = new Sha256(); s.update(m); return s.digest(); }
    }

    // HMAC (RFC 2104): H((K' ^ opad) || H((K' ^ ipad) || m)), K' = the key padded to 64 bytes, or its hash if longer than 64
    static byte[] hmac(byte[] key, byte[] msg) {
        if (key.length > 64 && !bug("LONG_KEY_NOT_HASHED")) key = Sha256.of(key);
        byte[] k = Arrays.copyOf(key, 64), ip = new byte[64], op = new byte[64];
        for (int i = 0; i < 64; i++) { ip[i] = (byte) (k[i] ^ (bug("PADS_SWAPPED") ? 0x5c : 0x36)); op[i] = (byte) (k[i] ^ (bug("PADS_SWAPPED") ? 0x36 : 0x5c)); }
        Sha256 s = new Sha256(); s.update(ip); s.update(msg); byte[] inner = s.digest();
        s.update(op); s.update(inner); return s.digest();
    }

    // length extension: from H(secret || m) and len(secret || m) alone, compute H(secret || m || padding || extra)
    static byte[] padding(long len) { int r = (int) (len % 64); byte[] p = new byte[(r < 56 ? 56 : 120) - r + 8]; p[0] = (byte) 0x80; for (int i = 0; i < 8; i++) p[p.length - 1 - i] = (byte) ((len * 8) >>> (8 * i)); return p; }
    static byte[] extend(byte[] digest, long origLen, byte[] extra) {
        Sha256 s = new Sha256();
        for (int i = 0; i < 8; i++) s.h[i] = (digest[4 * i] & 0xff) << 24 | (digest[4 * i + 1] & 0xff) << 16 | (digest[4 * i + 2] & 0xff) << 8 | (digest[4 * i + 3] & 0xff);
        s.total = origLen + padding(origLen).length;                            // pretend we already hashed secret || m || padding
        s.update(extra); return s.digest();
    }

    static String hex(byte[] b) { return HexFormat.of().formatHex(b); }
    static byte[] jdkSha(byte[] m) throws Exception { return MessageDigest.getInstance("SHA-256").digest(m); }
    static byte[] jdkHmac(byte[] k, byte[] m) throws Exception { Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(k.length == 0 ? new byte[1] : k, "HmacSHA256")); if (k.length == 0) return null; return mac.doFinal(m); }
    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static byte[] rep(int b, int n) { byte[] x = new byte[n]; Arrays.fill(x, (byte) b); return x; }

    record Result(int handFail, long randomDiff, long splitDiff, long hmacDiff, boolean extensionWorks) {}
    static List<String> DUMP = null;
    static Result checks(boolean print) throws Exception {
        // hand cases: FIPS 180-4 examples (as published), a million 'a', and RFC 4231 HMAC cases 1-4 and 6-7 (case 5 is truncated output)
        Object[][] sha = {
            {ascii("abc"), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"},
            {new byte[0], "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"},
            {ascii("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"), "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"},
            {rep('a', 1_000_000), "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"}};
        Object[][] mac = {
            {rep(0x0b, 20), ascii("Hi There"), "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7"},
            {ascii("Jefe"), ascii("what do ya want for nothing?"), "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"},
            {rep(0xaa, 20), rep(0xdd, 50), "773ea91e36800e46854db8ebd09181a72959098b3ef8c122d9635514ced565fe"},
            {HexFormat.of().parseHex("0102030405060708090a0b0c0d0e0f10111213141516171819"), rep(0xcd, 50), "82558a389a443c0ea4cc819899f2083a85f0faa3e578f8077a2e3ff46729665b"},
            {rep(0xaa, 131), ascii("Test Using Larger Than Block-Size Key - Hash Key First"), "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54"},
            {rep(0xaa, 131), ascii("This is a test using a larger than block-size key and a larger than block-size data. The key needs to be hashed before being used by the HMAC algorithm."), "9b09ffa71b942fcb27635fbcd5b0e944bfdc63644f0713938a7f51535c3a35e2"}};
        int handFail = 0;
        for (Object[] c : sha) { String mine = hex(Sha256.of((byte[]) c[0])), jdk = hex(jdkSha((byte[]) c[0])); if (!mine.equals(c[1])) handFail++; if (!jdk.equals(c[1])) throw new AssertionError("JDK differs from FIPS");
            if (print) System.out.printf("  SHA-256 %-14s %s  mine %s, JDK %s%n", ((byte[]) c[0]).length > 60 ? ((byte[]) c[0]).length + " bytes" : "\"" + new String((byte[]) c[0], StandardCharsets.UTF_8).substring(0, Math.min(10, ((byte[]) c[0]).length)) + (((byte[]) c[0]).length > 10 ? "…\"" : "\""), ((String) c[1]).substring(0, 16) + "…", mine.equals(c[1]) ? "ok" : "WRONG", jdk.equals(c[1]) ? "ok" : "WRONG"); }
        int ci = 0;
        for (Object[] c : mac) { ci++; String mine = hex(hmac((byte[]) c[0], (byte[]) c[1])), jdk = hex(jdkHmac((byte[]) c[0], (byte[]) c[1])); if (!mine.equals(c[2])) handFail++; if (!jdk.equals(c[2])) throw new AssertionError("JDK differs from RFC 4231");
            if (print) System.out.printf("  HMAC RFC 4231 case %d (key %3d bytes)  %s  mine %s, JDK %s%n", ci < 5 ? ci : ci + 1, ((byte[]) c[0]).length, ((String) c[2]).substring(0, 16) + "…", mine.equals(c[2]) ? "ok" : "WRONG", jdk.equals(c[2]) ? "ok" : "WRONG"); }
        // random cases against the JDK
        Random r = new Random(1060); long rd = 0, sd = 0, hd = 0; MessageDigest md = MessageDigest.getInstance("SHA-256"); Mac jm = Mac.getInstance("HmacSHA256");
        int N = 10_000;
        for (int i = 0; i < N; i++) {
            int len = i < 300 ? i : r.nextInt(4) == 0 ? 50 + r.nextInt(30) : r.nextInt(3000);       // every length 0-299, extra weight near the 55/56/64 boundaries
            byte[] m = new byte[len]; r.nextBytes(m);
            byte[] mine = Sha256.of(m), jdk = md.digest(m);
            if (!Arrays.equals(mine, jdk)) rd++;
            Sha256 s = new Sha256(); int p = 0; while (p < len) { int n = Math.min(len - p, r.nextInt(130)); s.update(m, p, n); p += n; }   // the same bytes in random pieces
            if (!Arrays.equals(s.digest(), jdk)) sd++;
            byte[] key = new byte[1 + r.nextInt(r.nextBoolean() ? 64 : 200)]; r.nextBytes(key);
            jm.init(new SecretKeySpec(key, "HmacSHA256")); byte[] hj = jm.doFinal(m), hm = hmac(key, m);
            if (!Arrays.equals(hm, hj)) hd++;
            if (DUMP != null && i % 10 == 0) DUMP.add(hex(m) + " " + hex(key) + " " + hex(mine) + " " + hex(hm));
        }
        // length extension against "MAC = SHA-256(secret || message)"
        byte[] secret = ascii("s3cr3t-k3y-16byt"), msg = ascii("user=bob&role=user"), extra = ascii("&role=admin");
        byte[] naive = Sha256.of(concat(secret, msg)); byte[] forged = extend(naive, secret.length + msg.length, extra);
        byte[] forgedMsg = concat(concat(msg, padding(secret.length + msg.length)), extra);
        boolean works = Arrays.equals(forged, jdkSha(concat(secret, forgedMsg)));
        if (print) {
            System.out.printf("  random: %,d messages (every length 0-299, then up to 3,000 bytes) and %,d HMAC keys of 1-200 bytes%n", N, N);
            System.out.printf("  differences from MessageDigest: %d; fed in random pieces: %d; HMAC differences from Mac: %d%n", rd, sd, hd);
            System.out.println("== length extension: why SHA-256(secret || message) is not a MAC ==");
            System.out.println("  tag = SHA-256(secret || \"user=bob&role=user\") = " + hex(naive).substring(0, 16) + "… ; the attacker knows the tag and the length (16 + 18), not the secret");
            System.out.println("  forged message = original + " + padding(34).length + " bytes of SHA-256 padding + \"&role=admin\" (" + forgedMsg.length + " bytes)");
            System.out.println("  forged tag computed without the secret: " + hex(forged).substring(0, 16) + "… ; server's SHA-256(secret || forged message) equal: " + works);
            byte[] h1 = hmac(secret, msg); Mac m2 = Mac.getInstance("HmacSHA256"); m2.init(new SecretKeySpec(secret, "HmacSHA256"));
            System.out.println("  HMAC-SHA256(secret, forged message) equals the extended tag: " + Arrays.equals(hmac(secret, forgedMsg), forged) + " (HMAC hashes the inner digest again, so the attack has nothing to extend); JDK agrees on the real HMAC: " + Arrays.equals(h1, m2.doFinal(msg)));
        }
        return new Result(handFail, rd, sd, hd, works);
    }
    static byte[] concat(byte[] a, byte[] b) { byte[] c = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, c, a.length, b.length); return c; }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("dump")) { DUMP = new ArrayList<>(); if (args.length > 1) BUGS.add(args[1]); checks(false); DUMP.forEach(System.out::println); return; }
        System.out.println("== the constants ==");
        System.out.printf("  IV[0] = frac(sqrt(2)) = %08x, IV[7] = frac(sqrt(19)) = %08x; K[0] = frac(cbrt(2)) = %08x, K[63] = frac(cbrt(311)) = %08x (prime 64 is %d)%n", IV[0], IV[7], K[0], K[63], PRIMES[63]);
        int exact = 0;                                                           // the double computation, checked with exact integer roots: floor(cbrt(p * 2^96)) mod 2^32
        for (int i = 0; i < 64; i++) { BigInteger v = BigInteger.valueOf(PRIMES[i]).shiftLeft(96); BigInteger lo = BigInteger.ZERO, hi = BigInteger.ONE.shiftLeft(40);
            while (lo.compareTo(hi) < 0) { BigInteger mid = lo.add(hi).add(BigInteger.ONE).shiftRight(1); if (mid.pow(3).compareTo(v) <= 0) lo = mid; else hi = mid.subtract(BigInteger.ONE); }
            if (lo.intValue() == K[i]) exact++; }
        for (int i = 0; i < 8; i++) if (BigInteger.valueOf(PRIMES[i]).shiftLeft(64).sqrt().intValue() == IV[i]) exact++;
        System.out.println("  all 72 constants equal the exact integer roots: " + (exact == 72) + " (" + exact + "/72)");
        System.out.println("== padding: \"abc\" becomes one 64-byte block ==");
        byte[] p = concat(ascii("abc"), padding(3));
        System.out.println("  " + p.length + " bytes: 61 62 63 | 80 | " + (p.length - 12) + " zero bytes | " + hex(Arrays.copyOfRange(p, 56, 64)) + " (the length, 24 bits)");
        for (int len : new int[]{55, 56, 63, 64}) System.out.printf("  a %d-byte message is padded to %d bytes (%d block%s)%n", len, len + padding(len).length, (len + padding(len).length) / 64, (len + padding(len).length) / 64 > 1 ? "s" : "");
        System.out.println("== hand cases (FIPS 180-4 examples, RFC 4231) and random cases ==");
        Result ok = checks(true);
        System.out.println("== planted bugs ==");
        String[] bugs = {"ROTR_AS_SHIFT", "SIGNED_SHIFT", "LITTLE_ENDIAN_WORDS", "IV_ZERO", "NO_FEED_FORWARD", "LENGTH_IN_BYTES", "PAD_BOUNDARY_55", "LONG_KEY_NOT_HASHED", "PADS_SWAPPED"};
        int caught = 0;
        for (String b : bugs) {
            BUGS.clear(); BUGS.add(b); Result x = checks(false); BUGS.clear();
            if (x.handFail() + x.randomDiff() + x.splitDiff() + x.hmacDiff() > 0) caught++;
            System.out.printf("  %-20s hand cases failing %2d of 10; random SHA-256 %,6d, pieces %,6d, HMAC %,6d of 10,000%n", b, x.handFail(), x.randomDiff(), x.splitDiff(), x.hmacDiff());
        }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== the constants ==
  IV[0] = frac(sqrt(2)) = 6a09e667, IV[7] = frac(sqrt(19)) = 5be0cd19; K[0] = frac(cbrt(2)) = 428a2f98, K[63] = frac(cbrt(311)) = c67178f2 (prime 64 is 311)
  all 72 constants equal the exact integer roots: true (72/72)
== padding: "abc" becomes one 64-byte block ==
  64 bytes: 61 62 63 | 80 | 52 zero bytes | 0000000000000018 (the length, 24 bits)
  a 55-byte message is padded to 64 bytes (1 block)
  a 56-byte message is padded to 128 bytes (2 blocks)
  a 63-byte message is padded to 128 bytes (2 blocks)
  a 64-byte message is padded to 128 bytes (2 blocks)
== hand cases (FIPS 180-4 examples, RFC 4231) and random cases ==
  SHA-256 "abc"          ba7816bf8f01cfea…  mine ok, JDK ok
  SHA-256 ""             e3b0c44298fc1c14…  mine ok, JDK ok
  SHA-256 "abcdbcdecd…"  248d6a61d20638b8…  mine ok, JDK ok
  SHA-256 1000000 bytes  cdc76e5c9914fb92…  mine ok, JDK ok
  HMAC RFC 4231 case 1 (key  20 bytes)  b0344c61d8db3853…  mine ok, JDK ok
  HMAC RFC 4231 case 2 (key   4 bytes)  5bdcc146bf60754e…  mine ok, JDK ok
  HMAC RFC 4231 case 3 (key  20 bytes)  773ea91e36800e46…  mine ok, JDK ok
  HMAC RFC 4231 case 4 (key  25 bytes)  82558a389a443c0e…  mine ok, JDK ok
  HMAC RFC 4231 case 6 (key 131 bytes)  60e431591ee0b67f…  mine ok, JDK ok
  HMAC RFC 4231 case 7 (key 131 bytes)  9b09ffa71b942fcb…  mine ok, JDK ok
  random: 10,000 messages (every length 0-299, then up to 3,000 bytes) and 10,000 HMAC keys of 1-200 bytes
  differences from MessageDigest: 0; fed in random pieces: 0; HMAC differences from Mac: 0
== length extension: why SHA-256(secret || message) is not a MAC ==
  tag = SHA-256(secret || "user=bob&role=user") = 5bdb004b67fdd66d… ; the attacker knows the tag and the length (16 + 18), not the secret
  forged message = original + 30 bytes of SHA-256 padding + "&role=admin" (59 bytes)
  forged tag computed without the secret: 34c01eda11d7e8d2… ; server's SHA-256(secret || forged message) equal: true
  HMAC-SHA256(secret, forged message) equals the extended tag: false (HMAC hashes the inner digest again, so the attack has nothing to extend); JDK agrees on the real HMAC: true
== planted bugs ==
  ROTR_AS_SHIFT        hand cases failing 10 of 10; random SHA-256 10,000, pieces 10,000, HMAC 10,000 of 10,000
  SIGNED_SHIFT         hand cases failing 10 of 10; random SHA-256 10,000, pieces 10,000, HMAC 10,000 of 10,000
  LITTLE_ENDIAN_WORDS  hand cases failing 10 of 10; random SHA-256 10,000, pieces 10,000, HMAC 10,000 of 10,000
  IV_ZERO              hand cases failing 10 of 10; random SHA-256 10,000, pieces 10,000, HMAC 10,000 of 10,000
  NO_FEED_FORWARD      hand cases failing 10 of 10; random SHA-256 10,000, pieces 10,000, HMAC 10,000 of 10,000
  LENGTH_IN_BYTES      hand cases failing  9 of 10; random SHA-256  9,998, pieces  9,998, HMAC 10,000 of 10,000
  PAD_BOUNDARY_55      hand cases failing  0 of 10; random SHA-256    218, pieces    218, HMAC    266 of 10,000
  LONG_KEY_NOT_HASHED  hand cases failing  2 of 10; random SHA-256      0, pieces      0, HMAC  3,471 of 10,000
  PADS_SWAPPED         hand cases failing  6 of 10; random SHA-256      0, pieces      0, HMAC 10,000 of 10,000
  9/9 planted bugs caught
```

**What the output shows:**
- **Constants:** `6a09e667` is the first 32 bits of the fraction of √2 (1.41421356… → 0.41421356 × 2^32); all 72 constants from `double` arithmetic equal the exact integer roots. Their origin is public, so nobody could have chosen them to plant a weakness.
- **Padding:** a 55-byte message fits one block (55 + 1 + 8 = 64); 56 bytes need two, as do 63 and 64. Off-by-one padding (`PAD_BOUNDARY_55`) passes all 10 published vectors and only shows on lengths ≡ 55 mod 64, which is why the random lengths include every value 0–299.
- **Hand cases:** all 10 match for my code and the JDK, including a million `a` (15,625 blocks) and keys longer than the block (RFC 4231 cases 6 and 7, 131 bytes).
- **Length extension:** with only the tag of `user=bob&role=user` and the length 34, the attacker computes a tag for `user=bob&role=user` + 30 padding bytes + `&role=admin`, and the server's `SHA-256(secret || forged)` equals it: the attacker becomes admin. HMAC's outer hash covers the inner digest, so there is nothing to extend.
- **Planted bugs:**
  - **Wrong everywhere:** `ROTR_AS_SHIFT` (`>>>` where a rotation is needed), `SIGNED_SHIFT` (`>>` in σ0, dragging in the sign bit), `LITTLE_ENDIAN_WORDS`, `IV_ZERO`, `NO_FEED_FORWARD`. One wrong bit anywhere changes everything (avalanche), so these fail every test.
  - **`LENGTH_IN_BYTES`:** the length field in bytes instead of bits; only the empty message survives (0 × 8 = 0).
  - **`PAD_BOUNDARY_55`:** wrong only for lengths ≡ 55 mod 64; no published vector has one.
  - **`LONG_KEY_NOT_HASHED`:** HMAC keys over 64 bytes truncated instead of hashed: only the two long-key vectors and about a third of the random keys catch it, and plain SHA-256 is unaffected.
  - **`PADS_SWAPPED`:** `ipad` and `opad` exchanged: every HMAC wrong, SHA-256 fine.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent check of ShaLab with Python's hashlib (OpenSSL) and hmac: every 10th random case from `java ShaLab dump`,
# plus the same planted-bug dumps to show they disagree.
import subprocess, sys, hashlib, hmac
def run(bug=None):
    out = subprocess.run(["java", "-cp", sys.argv[1], "ShaLab", "dump"] + ([bug] if bug else []), capture_output=True, text=True, check=True).stdout.split("\n")
    n = ds = dh = 0; total = 0
    for line in out:
        if not line: continue
        m, k, sha, mac = line.split(" "); m, k = bytes.fromhex(m), bytes.fromhex(k); n += 1; total += len(m)
        ds += hashlib.sha256(m).hexdigest() != sha
        dh += hmac.new(k, m, hashlib.sha256).hexdigest() != mac
    return n, total, ds, dh
n, total, ds, dh = run()
print(f"Python {sys.version.split()[0]}: {n} messages ({total:,} bytes): SHA-256 differing from hashlib {ds}, HMAC differing from hmac {dh}")
for b in ["ROTR_AS_SHIFT", "LENGTH_IN_BYTES", "PAD_BOUNDARY_55", "LONG_KEY_NOT_HASHED", "PADS_SWAPPED"]:
    n, total, ds, dh = run(b); print(f"  {b}: SHA-256 differing {ds}, HMAC differing {dh} of {n}")
```

Output:

```text
Python 3.13.5: 1000 messages (1,096,640 bytes): SHA-256 differing from hashlib 0, HMAC differing from hmac 0
  ROTR_AS_SHIFT: SHA-256 differing 1000, HMAC differing 1000 of 1000
  LENGTH_IN_BYTES: SHA-256 differing 999, HMAC differing 1000 of 1000
  PAD_BOUNDARY_55: SHA-256 differing 22, HMAC differing 27 of 1000
  LONG_KEY_NOT_HASHED: SHA-256 differing 0, HMAC differing 366 of 1000
  PADS_SWAPPED: SHA-256 differing 0, HMAC differing 1000 of 1000
```

## 4. Timed: throughput and cost per message
> **In one line:** with the CPU's SHA instructions, `MessageDigest` SHA-256 runs at about 1,554–1,719 MB/s, faster than MD5 (738–818 MB/s) on this machine; without them, about 204–227 MB/s; a short message costs about 97–112 ns with a reused object.
>
> **Picture:** the same mixing done by hand, by a general-purpose machine and by a machine built for exactly this job.

```java
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// Timings: SHA-256 with and without the CPU's SHA instructions, the rebuild, other digests, and the cost per small message.
public class ShaTimed {
    static volatile Object sink;
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    interface Body { void run() throws Exception; }
    static Runnable u(Body b) { return () -> { try { b.run(); } catch (Exception e) { throw new RuntimeException(e); } }; }
    public static void main(String[] a) throws Exception {
        byte[] big = new byte[16 << 20]; new Random(106).nextBytes(big); double mb = big.length / 1e6;
        if (a.length > 0 && a[0].equals("child")) {                              // run in a JVM started with -XX:-UseSHA256Intrinsics
            MessageDigest md = MessageDigest.getInstance("SHA-256"); Runnable r = () -> sink = md.digest(big);
            for (int w = 0; w < 3; w++) r.run(); double t = best(5, r);
            System.out.printf("%.0f %s%n", mb / t * 1000, HexFormat.of().formatHex((byte[]) sink).substring(0, 16)); return;
        }
        System.out.println("== 1. throughput on 16 MB (best of 5 after 3 warm-ups) ==");
        Map<String, Runnable> S = new LinkedHashMap<>();
        for (String alg : new String[]{"SHA-256", "SHA-1", "MD5", "SHA-512", "SHA3-256"}) { MessageDigest md = MessageDigest.getInstance(alg); S.put("MessageDigest " + alg, () -> sink = md.digest(big)); }
        S.put("my SHA-256 rebuild", () -> sink = ShaLab.Sha256.of(big));
        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(new byte[32], "HmacSHA256")); S.put("Mac HmacSHA256", () -> sink = mac.doFinal(big));
        String jdkHex = null, mineHex = null;
        for (var e : S.entrySet()) {
            for (int w = 0; w < 3; w++) e.getValue().run();
            double t = best(5, e.getValue());
            if (e.getKey().equals("MessageDigest SHA-256")) jdkHex = HexFormat.of().formatHex((byte[]) sink);
            if (e.getKey().equals("my SHA-256 rebuild")) mineHex = HexFormat.of().formatHex((byte[]) sink);
            System.out.printf("  %-26s %7.1f ms  %6.0f MB/s%n", e.getKey(), t, mb / t * 1000);
        }
        Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-XX:+UnlockDiagnosticVMOptions", "-XX:-UseSHA256Intrinsics", "-cp", System.getProperty("java.class.path"), "ShaTimed", "child").redirectErrorStream(true).start();
        String[] child = new String(p.getInputStream().readAllBytes()).trim().split(" "); if (p.waitFor() != 0 || child.length != 2) throw new IllegalStateException(String.join(" ", child));
        System.out.printf("  %-26s %6s MB/s (a second JVM with the SHA-256 intrinsic off); same digest: %b%n", "MessageDigest SHA-256", child[0], jdkHex.startsWith(child[1]));
        System.out.println("  my rebuild gives the same digest as MessageDigest: " + jdkHex.equals(mineHex));
        System.out.println("== 2. cost per 64-byte message (1,000,000 messages, best of 5) ==");
        byte[] m = Arrays.copyOf(big, 64); int N = 1_000_000;
        MessageDigest reused = MessageDigest.getInstance("SHA-256");
        Map<String, Runnable> T = new LinkedHashMap<>();
        T.put("MessageDigest, reused", () -> { for (int i = 0; i < N; i++) sink = reused.digest(m); });
        T.put("MessageDigest.getInstance each time", u(() -> { for (int i = 0; i < N; i++) sink = MessageDigest.getInstance("SHA-256").digest(m); }));
        T.put("my rebuild", () -> { for (int i = 0; i < N; i++) sink = ShaLab.Sha256.of(m); });
        T.put("Mac, reused (init once)", () -> { for (int i = 0; i < N; i++) sink = mac.doFinal(m); });
        SecretKeySpec key = new SecretKeySpec(new byte[32], "HmacSHA256");
        T.put("Mac.getInstance + init each time", u(() -> { for (int i = 0; i < N; i++) { Mac x = Mac.getInstance("HmacSHA256"); x.init(key); sink = x.doFinal(m); } }));
        T.put("my HMAC", () -> { byte[] k = new byte[32]; for (int i = 0; i < N; i++) sink = ShaLab.hmac(k, m); });
        for (var e : T.entrySet()) { for (int w = 0; w < 2; w++) e.getValue().run(); double t = best(5, e.getValue()); System.out.printf("  %-36s %6.0f ns per message%n", e.getKey(), t * 1e6 / N); }
    }
}
```

Real output (JDK 21):

```text
== 1. throughput on 16 MB (best of 5 after 3 warm-ups) ==
  MessageDigest SHA-256          9.8 ms    1712 MB/s
  MessageDigest SHA-1            8.6 ms    1945 MB/s
  MessageDigest MD5             20.9 ms     805 MB/s
  MessageDigest SHA-512         23.8 ms     705 MB/s
  MessageDigest SHA3-256        35.9 ms     468 MB/s
  my SHA-256 rebuild           126.3 ms     133 MB/s
  Mac HmacSHA256                10.1 ms    1654 MB/s
  MessageDigest SHA-256         218 MB/s (a second JVM with the SHA-256 intrinsic off); same digest: true
  my rebuild gives the same digest as MessageDigest: true
== 2. cost per 64-byte message (1,000,000 messages, best of 5) ==
  MessageDigest, reused                    98 ns per message
  MessageDigest.getInstance each time     147 ns per message
  my rebuild                             1035 ns per message
  Mac, reused (init once)                 237 ns per message
  Mac.getInstance + init each time        492 ns per message
  my HMAC                                2559 ns per message
```

- **SHA-256 with the intrinsic:** 1,554–1,719 MB/s, and HMAC over 16 MB costs the same (1,628–1,765 MB/s): the two extra blocks are nothing at that size.
- **Without the intrinsic** (a second JVM with `-XX:+UnlockDiagnosticVMOptions -XX:-UseSHA256Intrinsics`): 204–227 MB/s. My plain Java rebuild: 129–143 MB/s. The CPU instructions are the difference; on a machine without SHA extensions, expect the slower figure.
- **Other digests:** SHA-1 1,289–1,945 MB/s (broken for collisions, still used by Git with collision detection), MD5 738–818 MB/s (broken; never for security), SHA-512 618–724 MB/s (`-XX:+PrintFlagsFinal` shows `UseSHA512Intrinsics = true` here too, but this CPU lists `sha_ni` and no SHA-512 instructions, so that intrinsic is AVX2 vector code rather than dedicated rounds), SHA3-256 449–487 MB/s. "MD5 is faster" is not true on this hardware.
- **Small messages (64 bytes):** `MessageDigest` reused 97–112 ns, `getInstance` each time 147–171 ns, my rebuild 978–1,035 ns. HMAC with a reused `Mac` 221–244 ns; `getInstance` + `init` each time 470–518 ns; my HMAC 2,408–2,726 ns. A 64-byte message pads to two blocks, and HMAC adds two more (the ipad and opad blocks), so HMAC on small inputs is about four compressions.

## 5. Patterns in production practice
- **Fingerprints and content addressing:** SHA-256 for file ids, cache keys, deduplication and download checks (Git is moving from SHA-1 to SHA-256; Day 102 of the LLD track built Git's object store).
- **API request signing and webhooks:** HMAC-SHA256 over a canonical string (method, path, timestamp, body hash), with a timestamp window to stop replays. AWS Signature Version 4 and most webhook schemes (Stripe, GitHub) are HMAC-SHA256, as I know them.
- **JWT HS256** is HMAC-SHA256 over `header.payload`; RS256/ES256 are signatures (anyone with the public key can verify, only the private key can sign).
- **Compare tags with `MessageDigest.isEqual`**, never `Arrays.equals` or `String.equals`, which can stop at the first differing byte.
- **Passwords:** never plain SHA-256 (billions of guesses a second on a GPU). Use a slow, salted KDF: bcrypt, scrypt, Argon2, or PBKDF2 with a high iteration count.
- **Objects are not thread-safe:** `MessageDigest` and `Mac` hold the state of one computation. Use one per thread (or per call: `getInstance` cost about 147–171 ns here versus 97–112 ns reused) and `clone()` a primed `Mac` if `init` is costly.
- **Avoid length extension by construction:** use HMAC, or a hash without it (SHA-3, or a truncated SHA-512/256), never `H(secret || data)`.
- **Hash a stream, not a byte array:** `DigestInputStream`, or `update(buffer, 0, n)` in a read loop, so large files don't have to fit in memory.

## 6. Java built-ins used today, explained

| Built-in | What it does inside | Cost |
|---|---|---|
| `MessageDigest.getInstance("SHA-256")` | looks up the provider (SUN) and creates a `SHA2` object with its own 64-byte buffer and state | about 147–171 ns per call including a digest, here |
| `MessageDigest.update/digest` | buffers bytes into 64-byte blocks and calls `implCompress`, which the JIT replaces with the SHA intrinsic | 1,554–1,719 MB/s here |
| `MessageDigest.isEqual(a, b)` | compares every byte (xor accumulated), so the time doesn't depend on where the first difference is | O(n) |
| `Mac.getInstance("HmacSHA256")` + `init(SecretKeySpec)` | precomputes the ipad and opad blocks for the key | `init` is per key; `doFinal` then resets for reuse |
| `Integer.rotateRight(x, n)` | `(x >>> n) | (x << -n)`; the JIT emits one `ror` instruction | O(1) |
| `>>>` vs `>>` | unsigned vs sign-extending shift; SHA-256's σ functions need `>>>` | O(1) |
| `int` overflow | wraps mod 2^32, as the algorithm requires | free |
| `HexFormat.of().formatHex(bytes)` | bytes to lower-case hex (Java 17+) | O(n) |
| `BigInteger.sqrt()` | exact integer square root (Java 9+), used to check the constants | O(n²) for n-bit numbers |
| `SecretKeySpec` | wraps raw key bytes; rejects an empty key | O(key) |

## 7. Common mistakes
1. **`H(secret || message)` as a MAC:** length extension (section 3). Use HMAC.
2. **Comparing tags with `equals`:** a timing side channel. Use `MessageDigest.isEqual`.
3. **Sharing one `MessageDigest` or `Mac` between threads:** corrupted digests, no exception.
4. **`>>` instead of `>>>`** in a rebuild, or rotations written as shifts.
5. **Length in bytes instead of bits**, or padding that breaks at 55/56 bytes.
6. **Hashing `String.getBytes()` without a charset:** the digest depends on the platform default. Always `StandardCharsets.UTF_8`.
7. **Hashing passwords with SHA-256.**
8. **Calling `digest()` and expecting to keep updating:** `digest()` resets the object.
9. **Treating MD5 or SHA-1 as safe for signatures or certificates:** collisions are practical.
10. **Concatenating fields ambiguously before hashing** (`"ab" + "c"` vs `"a" + "bc"`): include lengths or a separator that can't appear.

## 8. Every-corner checklist
- [ ] Padding: `0x80`, zeros to 56 mod 64, 64-bit length in **bits**, big-endian.
- [ ] Words read and written big-endian.
- [ ] σ functions use `>>>`; Σ functions and σ rotations use `rotateRight`.
- [ ] Feed-forward: add the round result into the state.
- [ ] IV and K exact (derive them, or check them against the standard).
- [ ] Streaming: any split of `update` calls gives the same digest; `digest()` resets.
- [ ] HMAC: keys > 64 bytes hashed, shorter keys zero-padded; ipad 0x36, opad 0x5c.
- [ ] Tags compared in constant time; a timestamp or nonce in signed requests.
- [ ] Explicit charset for strings; unambiguous encoding of multiple fields.
- [ ] Tests: published vectors, every length 0–200, random splits, long keys, and planted bugs.

## 9. Interview questions with answers
1. **How does SHA-256 work?** Pad with a 1 bit, zeros and the bit length to whole 64-byte blocks; for each block, expand 16 words to 64, run 64 rounds of additions, rotations, Ch and Maj over eight 32-bit words, then add the result into the state; output the state.
2. **Why the padding with the length?** So two different messages can't pad to the same blocks, and it is part of the security proof (Merkle–Damgård strengthening).
3. **Hash vs MAC vs signature?** A hash anyone can compute; a MAC needs a shared secret key; a signature needs a private key to create and a public key to verify (non-repudiation).
4. **Why is `sha256(secret + message)` unsafe?** The digest is the full internal state, so an attacker can continue hashing from it: length extension.
5. **Why does HMAC hash twice?** The outer hash, keyed separately, covers the inner digest; extending the inner hash doesn't give the outer one, and the construction is provably a PRF if the compression function is.
6. **What happens to HMAC keys longer than 64 bytes?** They are hashed to 32 bytes first; shorter keys are padded with zeros.
7. **Is `MessageDigest` thread-safe?** No. One per thread or per call.
8. **How do you compare two HMACs?** `MessageDigest.isEqual`, constant time.
9. **Is SHA-256 good for passwords?** No; it's fast by design. Use bcrypt/scrypt/Argon2/PBKDF2 with a salt.
10. **Why are SHA-256's constants roots of primes?** "Nothing up my sleeve": anyone can recompute them, so nobody chose them to hide a backdoor.
11. **How fast is SHA-256 in Java?** Here about 1,554–1,719 MB/s with the CPU's SHA instructions and 204–227 MB/s without; small messages cost about 97–112 ns.

## 10. Scenario-based questions
1. **"Our webhook verification sometimes rejects valid requests from one partner."** Check what is signed: the raw body bytes versus a re-serialised JSON (whitespace and key order change the digest), and the charset. Sign and verify the exact bytes received.
2. **"A pentest says our API signatures can be forged by appending parameters."** The signature is `SHA-256(secret || params)`: length extension. Switch to HMAC-SHA256 with constant-time comparison.
3. **"Digests of the same file differ between two runs of our service."** A `MessageDigest` shared between threads, or `digest()` called mid-stream. One instance per computation.
4. **"After porting our C hashing code to Java, digests differ for some inputs."** Look for `>>` vs `>>>`, signed bytes (`b & 0xff`), and the 55/56-byte padding boundary; test every length 0–200.
5. **"Hashing is 30% of CPU on our upload service."** Check that the SHA intrinsic is used (a recent JDK on a CPU with SHA extensions), reuse `MessageDigest` objects per thread, hash while streaming instead of after buffering, and consider whether a non-cryptographic checksum (CRC32C, Day 105) is enough for the purpose.
6. **"Leaked database: user passwords were SHA-256 hashes."** Assume they're cracked; force resets; migrate to Argon2/bcrypt (rehash on next login while wrapping the old hash in the meantime).

## 11. Practice tasks and quick revision
**Practice:** [day-106-practice-problems.md](day-106-practice-problems.md) has 12 problems: rotations and shifts, Ch and Maj, the padding length, the padding bytes, big-endian words, the message schedule, one round, a full SHA-256, HMAC, a length-extension forgery, constant-time comparison, and a canonical request signature. Each is checked against Python's `hashlib`/`hmac` or an independent Python model.

**Tasks:**
1. Add SHA-224 (different IV, output truncated to 28 bytes) and check it against `MessageDigest.getInstance("SHA-224")`.
2. Implement SHA-512 (64-bit words, 80 rounds, 128-byte blocks) and SHA-512/256; show that length extension fails on the truncated one.
3. Implement PBKDF2-HMAC-SHA256 and compare with `SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")`.
4. Measure `Arrays.equals` versus `MessageDigest.isEqual` on 32-byte tags differing at byte 0 and byte 31.
5. Build a Merkle tree over 1 MB chunks of a file with SHA-256 and verify one chunk with its proof.

**Quick revision:**
- Pad: `0x80`, zeros to 56 mod 64, 64-bit bit length, big-endian.
- Schedule: 16 → 64 words with σ0, σ1 (`>>>` and rotations).
- 64 rounds: T1 = h + Σ1(e) + Ch + K + w; T2 = Σ0(a) + Maj; then feed forward.
- HMAC = H(K' ^ opad || H(K' ^ ipad || m)); long keys hashed first.
- Never H(secret || m); compare with `MessageDigest.isEqual`; passwords need a slow KDF.
- Measured here: SHA-256 1,554–1,719 MB/s with intrinsics, 204–227 MB/s without; about 97–112 ns per 64-byte message.
