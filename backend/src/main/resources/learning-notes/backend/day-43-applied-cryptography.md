# Backend Day 43: Applied cryptography for backend developers (hashes vs checksums, what SHA-256 promises and what CRC32 doesn't, birthday collisions of short IDs, why `sha256(secret + message)` is forgeable and HMAC isn't, signing webhooks with a timestamp, a replay window and secret rotation, constant-time comparison, AES-GCM and the IV you must never reuse, ECB patterns, envelope encryption with key rotation and crypto-shredding, why `java.util.Random` must never make tokens, modulo bias, and how fast each primitive really is, including a JIT warm-up trap)

**Goal:**
- Pick the right tool for each job: a checksum to catch accidents, a hash to identify content, an HMAC to prove who sent a message, an AEAD cipher (encryption with a built-in tamper check) to keep data secret, and envelope encryption to manage keys.
- Know the classic ways these break, because you saw each one break in a real run: a length-extension forgery, a replayed webhook, a reused IV, a predicted "random" token.
- Ready for: "How do you sign and verify a webhook?", "Why HMAC and not hash(secret + message)?", "What happens if you reuse a GCM nonce?", "How do you rotate an encryption key without re-encrypting everything?", "Why not `Math.random()` for a reset token?", "Is MD5 faster than SHA-256?".

**How this was verified, honestly:**
- All seven programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK: no libraries, no database, no network.
- Six programs are deterministic (fixed seeds; random values only where the output is a stable yes/no). Each printed identical output on 3 runs (the same md5). The output pasted below is the real output of the build run. `Speed` (§9) measures time, so its numbers change: the ranges come from 8 runs.
- Checked against published test vectors, inside the programs: SHA-256 and the others on "abc" (also matched by Python's `hashlib`), HMAC-SHA256 with RFC 4231 test case 2, AES-GCM with the GCM specification's test cases 1 and 2, and AES key wrap with RFC 3394 §4.1. All printed `true`.
- Cross-checked separately with Python (`hashlib`, `hmac` and the `cryptography` 43.0.0 package already on the box; this check is not part of the pasted output):
  - Python decrypted a Java AES-GCM ciphertext, with its associated data, to the same text.
  - Python unwrapped a Java-wrapped data key to the same bytes.
  - Python's `sha256(secret + forged message)` equalled the forged tag from §4.
  - Python computed the same webhook signature as §5.
- **Two things I got wrong first, and fixed after a run showed it:**
  - My first `Speed` run put AES-256-GCM at **90–92 MB/s**. The cause was the warm-up: three calls on 64 MiB were not enough for the JIT to switch on the CPU's AES instructions. With 3,000 small warm-up calls it ran at 3–4 GB/s (§9).
  - My key-rotation byte counter first printed 96,000 instead of the 64,000 I expected, because it also counted the verification pass afterwards. It is now read right after the rotation (§7).
- Real systems (TLS, KMS services, Tink, Spring, JWT algorithms, PCI rules) in §10 are described **as I know them, not run**.
- Builds on backend [Day 16](day-16-security.md) (password hashing with PBKDF2, JWT with HMAC), [Day 24](day-24-oauth2-resource-server-jwt.md) (JWT signatures and key rotation), [Day 35](day-35-serialization-formats-compression.md) (Base64, checksums) and [Day 39](day-39-text-encodings-unicode-utf8.md) (bytes vs text).

## 1. Simple explanation
> **In one line:** a hash is a fingerprint of data, an HMAC is a fingerprint only someone with the secret can make, encryption hides data, and AES-GCM does both hiding and tamper-checking at once, as long as you never reuse its IV.
>
> **Picture:** a parcel. A **checksum** is the sticker that says "contents: 12 items" (it catches a box that fell open, but a thief can rewrite it). A **hash** is a photo of the contents. An **HMAC** is a wax seal pressed with your own ring. **Encryption** is a locked box. **AES-GCM** is a locked box with a seal on the lock. **Envelope encryption** is every box having its own small key, and all the small keys kept in one safe.

- **Checksums (CRC32)** catch accidental damage. They are fast and linear, and anyone can recompute them, so they protect against noise, not people.
- **Cryptographic hashes (SHA-256)** give a fixed-size fingerprint. Changing one bit changes about half the output bits, and nobody can find two inputs with the same SHA-256 (as far as anyone knows). There is **no key**, though, so a hash alone proves nothing about who sent the data.
- **HMAC** mixes a secret key into the hash in a way that can't be extended. Use it to sign webhooks, cookies, links and API requests.
- **AES-GCM** encrypts and adds a 16-byte tag. Any change to the stored bytes, the IV or the associated data makes decryption fail. **One key plus one IV must never encrypt two messages.**
- **Keys are the hard part:** where they live, how they rotate, how you destroy them. Envelope encryption keeps the master key inside a KMS and gives each record its own data key.
- **Randomness:** `java.util.Random` can be predicted from two outputs. Tokens, keys, IVs and salts come from `SecureRandom`.

## 2. Key definitions
> **In one line:** the words used in every security review.
>
> **Picture:** the labels on the parcel, the seal and the safe.

| Term | Meaning |
|---|---|
| Checksum | a small value that detects accidental changes (CRC32, Adler-32); not built to resist attackers |
| Cryptographic hash | a function to a fixed-size digest (SHA-256: 32 bytes) for which nobody can find collisions or reverse it, as far as anyone knows |
| Avalanche | flipping one input bit changes about half the output bits |
| Collision | two different inputs with the same digest; the **birthday bound** says that for b-bit digests one appears after about 2^(b/2) inputs |
| Length extension | for SHA-256 (and MD5, SHA-1), knowing `H(x)` and the length of x lets anyone compute `H(x + padding + y)` without knowing x |
| MAC / HMAC | message authentication code: a tag only a key holder can make; HMAC builds one from a hash: `H((K^opad) + H((K^ipad) + m))` |
| Constant-time compare | comparing all bytes every time, so the time taken doesn't reveal where the first difference is |
| Replay | sending a captured valid message again; stopped by timestamps, nonces or ids that are remembered |
| Symmetric cipher | the same key encrypts and decrypts (AES, ChaCha20) |
| IV / nonce | a per-message value that must be unique for a key (GCM: 12 bytes); it is not secret |
| AEAD | authenticated encryption with associated data: encrypts, and detects any change to the ciphertext or the associated data (AES-GCM, ChaCha20-Poly1305) |
| Associated data (AAD) | data that is authenticated but not encrypted, such as a record id or a header |
| Tag | the 16-byte authentication value that GCM appends |
| ECB | a mode that encrypts each 16-byte block on its own: equal blocks give equal ciphertext; never use it for data |
| KEK / DEK | key-encryption key (the master, kept in a KMS) / data-encryption key (one per record or file) |
| Key wrap | encrypting a key with another key; RFC 3394 AES key wrap adds an 8-byte integrity check |
| Envelope encryption | data encrypted with a DEK; the DEK stored wrapped by the KEK next to the data |
| Crypto-shredding | deleting data by destroying its key |
| CSPRNG | a cryptographically secure random generator (`SecureRandom`); its future outputs can't be predicted from past ones |
| Modulo bias | `random % n` favours small values when the range isn't a multiple of n |

## 3. Hashes vs checksums
> **In one line:** SHA-256 changes completely when one bit changes and can't be steered; CRC32 changes in a fixed, predictable way; and any 32-bit value collides within tens of thousands of inputs (13,696 to 141,478 in seven tries here).
>
> **Picture:** a photo of the parcel's contents versus a sticker with an item count.

The program prints the digests of "abc", measures the avalanche effect, tests whether the XOR rule holds, searches for collisions of a 32-bit hash, and computes collision chances for ID sizes:

```java
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

public class Hashes {                                                           // what a hash promises, what a checksum doesn't, and how short hashes collide
    static final HexFormat HEX = HexFormat.of();
    static long crc(byte[] in) { CRC32 c = new CRC32(); c.update(in); return c.getValue(); }   // 32 bits, made to catch accidents
    static int bitsDiffer(byte[] x, byte[] y) { int n = 0; for (int i = 0; i < x.length; i++) n += Integer.bitCount((x[i] ^ y[i]) & 0xff); return n; }
    static byte[] xor(byte[]... bs) { byte[] r = new byte[bs[0].length]; for (byte[] b : bs) for (int i = 0; i < r.length; i++) r[i] ^= b[i]; return r; }

    public static void main(String[] args) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");               // one instance, reused (not thread-safe)
        byte[] abc = "abc".getBytes(StandardCharsets.UTF_8);
        System.out.println("1. Same input, same fixed-size output (input \"abc\")");
        for (String alg : List.of("MD5", "SHA-1", "SHA-256", "SHA-512", "SHA3-256")) {
            byte[] d = MessageDigest.getInstance(alg).digest(abc); String h = HEX.formatHex(d);
            System.out.printf("   %-8s %3d bits  %s%n", alg, d.length * 8, h.length() > 64 ? h.substring(0, 64) + "..." : h);
        }
        System.out.printf("   %-8s %3d bits  %08x%n", "CRC32", 32, crc(abc));
        byte[] d = sha.digest(abc);
        System.out.println("   SHA-256 as hex: " + HEX.formatHex(d).length() + " chars, Base64: " + Base64.getEncoder().encodeToString(d).length()
            + " chars, Base64url without padding: " + Base64.getUrlEncoder().withoutPadding().encodeToString(d).length() + " chars");

        System.out.println("\n2. Avalanche: flip ONE input bit, count changed output bits (2,000 random 32-byte messages)");
        Random r = new Random(43); int n = 2000, sMin = 999, sMax = 0, cMin = 99, cMax = 0; long sSum = 0, cSum = 0;
        for (int i = 0; i < n; i++) {
            byte[] m = new byte[32]; r.nextBytes(m); byte[] m2 = m.clone(); int bit = r.nextInt(256); m2[bit / 8] ^= (byte) (1 << (bit % 8));
            int s = bitsDiffer(sha.digest(m), sha.digest(m2)); sMin = Math.min(sMin, s); sMax = Math.max(sMax, s); sSum += s;
            int c = Long.bitCount(crc(m) ^ crc(m2)); cMin = Math.min(cMin, c); cMax = Math.max(cMax, c); cSum += c;
        }
        System.out.printf("   SHA-256: %d to %d of 256 bits changed, average %.1f (half would be 128)%n", sMin, sMax, (double) sSum / n);
        System.out.printf("   CRC32:   %d to %d of 32 bits changed, average %.1f%n", cMin, cMax, (double) cSum / n);

        System.out.println("\n3. CRC32 is linear: crc(a) ^ crc(b) ^ crc(c) == crc(a ^ b ^ c) for equal-length inputs?");
        int crcHolds = 0, shaHolds = 0;
        for (int i = 0; i < 1000; i++) {
            byte[] a = new byte[32], b = new byte[32], c = new byte[32]; r.nextBytes(a); r.nextBytes(b); r.nextBytes(c);
            if ((crc(a) ^ crc(b) ^ crc(c)) == crc(xor(a, b, c))) crcHolds++;
            if (Arrays.equals(xor(sha.digest(a), sha.digest(b), sha.digest(c)), sha.digest(xor(a, b, c)))) shaHolds++;
        }
        Set<Long> patterns = new HashSet<>();                                   // flip bit 77 in 1,000 different messages: how many different CRC changes?
        for (int i = 0; i < 1000; i++) { byte[] m = new byte[32]; r.nextBytes(m); byte[] m2 = m.clone(); m2[77 / 8] ^= (byte) (1 << (77 % 8)); patterns.add(crc(m) ^ crc(m2)); }
        System.out.println("   flipping bit 77 of 1,000 different messages changed the CRC in " + patterns.size() + " distinct way(s)");
        System.out.println("   CRC32 holds in " + crcHolds + "/1000 random triples; SHA-256 holds in " + shaHolds + "/1000");

        System.out.println("\n4. Birthday: hash \"<prefix>-0\", \"<prefix>-1\", ... keeping only the first 32 bits of SHA-256");
        List<Integer> tries = new ArrayList<>();
        for (String prefix : List.of("a", "b", "c", "d", "e", "f", "g")) {
            Map<Integer, Integer> seen = new HashMap<>();
            for (int i = 0; ; i++) {
                int k = ByteBuffer.wrap(sha.digest((prefix + "-" + i).getBytes(StandardCharsets.UTF_8))).getInt();
                Integer j = seen.putIfAbsent(k, i);
                if (j != null) { tries.add(i + 1); System.out.printf("   prefix %s: first collision after %,d hashes (%s-%d and %s-%d)%n", prefix, i + 1, prefix, j, prefix, i); break; }
            }
        }
        System.out.printf("   range %,d to %,d; the birthday estimate sqrt(pi/2 * 2^32) is %,.0f%n", Collections.min(tries), Collections.max(tries), Math.sqrt(Math.PI / 2 * Math.pow(2, 32)));

        System.out.println("\n5. Chance of at least one collision among n random IDs of b bits: 1 - exp(-n^2 / 2^(b+1))");
        System.out.println("   n                32 bits      64 bits      128 bits");
        for (double m : new double[]{1e4, 1e6, 1e9}) {
            System.out.printf("   %-15s", String.format("%,.0f", m));
            for (int b : new int[]{32, 64, 128}) System.out.printf("  %-11.3g", -Math.expm1(-m * m / Math.pow(2, b + 1)));
            System.out.println();
        }
    }
}
```

Real output (JDK 21):

```text
1. Same input, same fixed-size output (input "abc")
   MD5      128 bits  900150983cd24fb0d6963f7d28e17f72
   SHA-1    160 bits  a9993e364706816aba3e25717850c26c9cd0d89d
   SHA-256  256 bits  ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad
   SHA-512  512 bits  ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a...
   SHA3-256 256 bits  3a985da74fe225b2045c172d6bd390bd855f086e3e9d525b46bfe24511431532
   CRC32     32 bits  352441c2
   SHA-256 as hex: 64 chars, Base64: 44 chars, Base64url without padding: 43 chars

2. Avalanche: flip ONE input bit, count changed output bits (2,000 random 32-byte messages)
   SHA-256: 96 to 156 of 256 bits changed, average 128.0 (half would be 128)
   CRC32:   10 to 24 of 32 bits changed, average 15.4

3. CRC32 is linear: crc(a) ^ crc(b) ^ crc(c) == crc(a ^ b ^ c) for equal-length inputs?
   flipping bit 77 of 1,000 different messages changed the CRC in 1 distinct way(s)
   CRC32 holds in 1000/1000 random triples; SHA-256 holds in 0/1000

4. Birthday: hash "<prefix>-0", "<prefix>-1", ... keeping only the first 32 bits of SHA-256
   prefix a: first collision after 82,852 hashes (a-57049 and a-82851)
   prefix b: first collision after 54,127 hashes (b-33188 and b-54126)
   prefix c: first collision after 33,648 hashes (c-14068 and c-33647)
   prefix d: first collision after 13,696 hashes (d-12496 and d-13695)
   prefix e: first collision after 32,271 hashes (e-9749 and e-32270)
   prefix f: first collision after 52,489 hashes (f-10849 and f-52488)
   prefix g: first collision after 141,478 hashes (g-27989 and g-141477)
   range 13,696 to 141,478; the birthday estimate sqrt(pi/2 * 2^32) is 82,137

5. Chance of at least one collision among n random IDs of b bits: 1 - exp(-n^2 / 2^(b+1))
   n                32 bits      64 bits      128 bits
   10,000           0.0116       2.71e-12     1.47e-31   
   1,000,000        1.00         2.71e-08     1.47e-27   
   1,000,000,000    1.00         0.0267       1.47e-21   
```

**What the output shows:**
- **Sizes and encodings (§1 of the output):** a SHA-256 digest is 32 bytes. That is 64 hex characters, 44 in Base64 or 43 in Base64url without padding, which is the shortest safe form for a URL or a header. All five digests match Python's `hashlib`, and they are the well-known values for "abc".
- **Avalanche:** flipping one bit changed 96–156 of SHA-256's 256 bits, 128.0 on average. CRC32 changed 10–24 of its 32 bits, but **flipping bit 77 changed the CRC in exactly one way across 1,000 different messages**. The change depends only on which bit was flipped, not on the message, so an attacker who edits a message knows exactly how to fix its CRC.
- **Linearity:** `crc(a) ^ crc(b) ^ crc(c) == crc(a ^ b ^ c)` held for 1,000/1,000 equal-length triples, and for SHA-256 0/1,000. CRC is linear algebra (affine, as I know it). That makes it great for spotting noise and useless as a seal.
- **Birthday:** keeping 32 bits of SHA-256, the first collision came after 13,696 to 141,478 hashes over seven tries. The estimate √(π/2 · 2³²) ≈ 82,137 sits in the middle of that range. A 32-bit ID (an `int` hash, a short code) collides in the tens of thousands.
- **ID sizes:** at a billion IDs, 64 bits still has a 2.7% chance of a collision and 128 bits (a UUID-sized value) about 1.5e-21. Use 128 bits or more for random IDs and tokens.

**Dry run, birthday:** with b-bit digests there are 2^b boxes. After n inputs there are n²/2 pairs, and each pair lands in the same box with chance 1/2^b. So the expected number of collisions is n²/2^(b+1). It reaches about 1 at n ≈ 2^(b/2): about 65,000 for 32 bits, about 4 billion for 64 bits.

**Where each fits (as I know it):**
- CRC32 or CRC32C: network frames, ZIP files, Kafka records, disk blocks (accidents only).
- SHA-256: content addressing (Git is moving to it, Docker image digests use it), ETags, deduplication, integrity of downloaded files whose expected hash came over a trusted channel.
- MD5 and SHA-1 have practical collisions (the SHA-1 "SHAttered" collision was published in 2017), so never use them for signatures or certificates; they are still seen as non-security checksums.

## 4. Why `sha256(secret + message)` is not a signature
> **In one line:** SHA-256's output is its internal state, so anyone holding a tag can keep hashing from it and sign a longer message without the secret; HMAC hashes twice with the key and blocks this.
>
> **Picture:** a seal that is simply the last page of a notebook: anyone can glue more pages after it and the seal still matches.

The program contains a SHA-256 written from the specification in about 40 lines. Its constants are computed from square and cube roots of primes, as the standard defines them. It is checked against the JDK on 1,000 random messages. Then it performs the attack: the server checks the forgery with the **real** secret and the **JDK's** SHA-256.

```java
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class LengthExtension {                                                  // why sha256(secret + message) is NOT a signature, and HMAC is
    static final int[] K = new int[64], H0 = new int[8];
    static {                                                                    // SHA-256's constants: fractional parts of square and cube roots of the first primes
        int found = 0;
        for (int p = 2; found < 64; p++) {
            boolean prime = true; for (int q = 2; q * q <= p; q++) if (p % q == 0) prime = false;
            if (!prime) continue;
            if (found < 8) H0[found] = frac(Math.sqrt(p));
            K[found++] = frac(Math.cbrt(p));
        }
    }
    static int frac(double x) { return (int) (long) ((x - Math.floor(x)) * 4294967296.0); }
    static void compress(int[] h, byte[] blk, int off) {                        // one 64-byte block into the 8-word state
        int[] w = new int[64];
        for (int i = 0; i < 16; i++) w[i] = ((blk[off + 4 * i] & 0xff) << 24) | ((blk[off + 4 * i + 1] & 0xff) << 16) | ((blk[off + 4 * i + 2] & 0xff) << 8) | (blk[off + 4 * i + 3] & 0xff);
        for (int i = 16; i < 64; i++) {
            int s0 = Integer.rotateRight(w[i - 15], 7) ^ Integer.rotateRight(w[i - 15], 18) ^ (w[i - 15] >>> 3);
            int s1 = Integer.rotateRight(w[i - 2], 17) ^ Integer.rotateRight(w[i - 2], 19) ^ (w[i - 2] >>> 10);
            w[i] = w[i - 16] + s0 + w[i - 7] + s1;
        }
        int a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7];
        for (int i = 0; i < 64; i++) {
            int t1 = hh + (Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i];
            int t2 = (Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22)) + ((a & b) ^ (a & c) ^ (b & c));
            hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
    }
    static byte[] pad(long len) {                                               // 0x80, zeros, then the length in bits: what SHA-256 appends to a message of len bytes
        int k = (int) ((55 - len % 64 + 64) % 64); byte[] p = new byte[1 + k + 8]; p[0] = (byte) 0x80;
        for (int i = 0; i < 8; i++) p[p.length - 1 - i] = (byte) ((len * 8) >>> (8 * i));
        return p;
    }
    static byte[] cat(byte[]... bs) { int n = 0; for (byte[] b : bs) n += b.length; byte[] r = new byte[n]; int o = 0; for (byte[] b : bs) { System.arraycopy(b, 0, r, o, b.length); o += b.length; } return r; }
    static byte[] sha256From(int[] state, long already, byte[] data) {          // continue hashing after 'already' bytes (a multiple of 64) that left this state
        int[] h = state.clone(); byte[] all = cat(data, pad(already + data.length));
        for (int off = 0; off < all.length; off += 64) compress(h, all, off);
        byte[] out = new byte[32]; for (int i = 0; i < 32; i++) out[i] = (byte) (h[i / 4] >>> (24 - 8 * (i % 4))); return out;
    }
    static int[] stateOf(byte[] digest) { int[] h = new int[8]; for (int i = 0; i < 32; i++) h[i / 4] |= (digest[i] & 0xff) << (24 - 8 * (i % 4)); return h; }
    static String show(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(x > 32 && x < 127 ? String.valueOf((char) x) : String.format("\\x%02x", x & 0xff)); return s.toString(); }
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    public static void main(String[] args) throws Exception {
        MessageDigest jdk = MessageDigest.getInstance("SHA-256"); Random r = new Random(5); int same = 0;
        for (int i = 0; i < 1000; i++) { byte[] m = new byte[r.nextInt(300)]; r.nextBytes(m); if (Arrays.equals(sha256From(H0, 0, m), jdk.digest(m))) same++; }
        System.out.println("1. My 40-line SHA-256 equals the JDK's on " + same + "/1000 random messages (0 to 299 bytes)");

        byte[] secret = new byte[16]; new Random(77).nextBytes(secret);         // the server's secret; the attacker never sees it
        byte[] msg = b("user=ann&role=viewer");
        byte[] naiveTag = jdk.digest(cat(secret, msg));                         // the naive "signature": sha256(secret + message)
        Mac hm = Mac.getInstance("HmacSHA256"); hm.init(new SecretKeySpec(secret, "HmacSHA256")); byte[] hmacTag = hm.doFinal(msg);
        System.out.println("\n2. The server hands out \"" + show(msg) + "\" with a tag; the attacker appends \"&role=admin\" without the secret");
        byte[] extra = b("&role=admin");
        for (int guess = 1; guess <= 64; guess++) {                             // the attacker doesn't know the secret's length either: try them
            byte[] glue = pad(guess + msg.length);
            byte[] forged = cat(msg, glue, extra);
            byte[] forgedTag = sha256From(stateOf(naiveTag), guess + msg.length + glue.length, extra);
            boolean naiveOk = MessageDigest.isEqual(jdk.digest(cat(secret, forged)), forgedTag);  // the server checks with the REAL secret and the JDK's SHA-256
            if (naiveOk) {
                System.out.println("   sha256(secret+msg): ACCEPTED on guess " + guess + " (the secret is " + secret.length + " bytes)");
                System.out.println("   forged message (" + forged.length + " bytes): " + show(forged));
                byte[] hmacForged = sha256From(stateOf(hmacTag), guess + msg.length + glue.length, extra);
                System.out.println("   HMAC-SHA256 with the same trick: " + (MessageDigest.isEqual(hm.doFinal(forged), hmacForged) ? "ACCEPTED" : "rejected"));
                break;
            }
        }
        int hmacAccepted = 0;
        for (int guess = 1; guess <= 64; guess++) {
            byte[] glue = pad(guess + msg.length); byte[] forged = cat(msg, glue, extra);
            if (MessageDigest.isEqual(hm.doFinal(forged), sha256From(stateOf(hmacTag), guess + msg.length + glue.length, extra))) hmacAccepted++;
        }
        System.out.println("   HMAC-SHA256 over all 64 length guesses: " + hmacAccepted + " accepted");
    }
}
```

Real output (JDK 21):

```text
1. My 40-line SHA-256 equals the JDK's on 1000/1000 random messages (0 to 299 bytes)

2. The server hands out "user=ann&role=viewer" with a tag; the attacker appends "&role=admin" without the secret
   sha256(secret+msg): ACCEPTED on guess 16 (the secret is 16 bytes)
   forged message (59 bytes): user=ann&role=viewer\x80\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x01\x20&role=admin
   HMAC-SHA256 with the same trick: rejected
   HMAC-SHA256 over all 64 length guesses: 0 accepted
```

**Dry run of the forgery:**
1. The server computes `tag = SHA-256(secret(16 bytes) + "user=ann&role=viewer"(20 bytes))`, which is 36 bytes of input.
2. SHA-256 pads 36 bytes to one 64-byte block: `0x80`, then 19 zero bytes, then the length in bits (288 = `0x0120`) as 8 bytes. That padding is the "glue" in the output (`\x80 ... \x01\x20`). The tag **is** the hash's internal state after that block.
3. The attacker loads the tag as the state and hashes `"&role=admin"` as if it were block 2, telling the padding that 64 bytes were already processed (64 + 11 = 75 bytes in total).
4. The server hashes `secret + "user=ann&role=viewer" + glue + "&role=admin"`. Block 1 gives exactly the old tag as the state, and block 2 is exactly what the attacker hashed, so the tags match. The attacker didn't know the secret's length either, so they tried 1, 2, 3… and was accepted on guess 16.
5. Many query-string parsers take the **last** `role=` value, so the forged request reads as admin (as I know typical parsers; not run here).

**Why HMAC is safe here:** HMAC = `SHA-256((K ^ opad) + SHA-256((K ^ ipad) + m))`. The tag is the **outer** hash, whose input the attacker can't extend without the key. All 64 length guesses failed. SHA-3 and SHA-512/256 are not open to length extension (as I know it), but HMAC is still the standard, safe choice.

## 5. Signing webhooks: timestamp, raw body, window, replay, rotation
> **In one line:** sign `timestamp + "." + raw body` with HMAC, reject anything outside a few minutes, remember what you accepted inside that window, compare in constant time, and accept two secrets while rotating.
>
> **Picture:** a cheque with the date written inside the signed part: you can't re-date it, and the bank refuses old ones and the same cheque twice.

```java
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class Hmac {                                                             // signing webhooks: HMAC over timestamp + raw body, a time window, replay protection, rotation
    static final HexFormat HEX = HexFormat.of();
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static byte[] hmac(byte[] key, byte[] msg) throws Exception { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(key, "HmacSHA256")); return m.doFinal(msg); }
    static String sign(byte[] secret, long t, String body) throws Exception { return "t=" + t + ",v1=" + HEX.formatHex(hmac(secret, b(t + "." + body))); }

    static final long TOLERANCE = 300;                                          // seconds
    static String verify(List<byte[]> secrets, String header, String rawBody, long now, Set<String> seen) throws Exception {
        long t = -1; String v1 = null;
        for (String part : header.split(",")) { String[] kv = part.split("=", 2); if (kv[0].equals("t")) t = Long.parseLong(kv[1]); if (kv[0].equals("v1")) v1 = kv[1]; }
        if (t < 0 || v1 == null) return "rejected: malformed header";
        if (Math.abs(now - t) > TOLERANCE) return "rejected: timestamp " + (now - t) + " s away (limit " + TOLERANCE + ")";
        byte[] given = HEX.parseHex(v1); boolean ok = false;
        for (byte[] s : secrets) ok |= MessageDigest.isEqual(hmac(s, b(t + "." + rawBody)), given);   // try every active secret; constant-time compare
        if (!ok) return "rejected: bad signature";
        if (!seen.add(t + ":" + v1)) return "rejected: replay (already seen)";  // keep these for the tolerance window only
        return "accepted";
    }
    static int stepsEarlyExit(byte[] a, byte[] b) { for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return i + 1; return a.length; }
    static int stepsConstant(byte[] a, byte[] b) { int diff = 0, steps = 0; for (int i = 0; i < a.length; i++) { diff |= a[i] ^ b[i]; steps++; } return steps; }

    public static void main(String[] args) throws Exception {
        String rfc = HEX.formatHex(hmac(b("Jefe"), b("what do ya want for nothing?")));
        System.out.println("1. RFC 4231 test case 2: " + rfc);
        System.out.println("   matches the RFC's published value: " + rfc.equals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"));

        byte[] oldSecret = b("whsec_old_0123456789"), newSecret = b("whsec_new_9876543210");
        String body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"amount\":100}";
        long now = 1_796_500_000L; Set<String> seen = new HashSet<>();
        String h = sign(oldSecret, now, body);
        System.out.println("\n2. A webhook: header " + h.substring(0, 30) + "...");
        List<byte[]> active = List.of(oldSecret);
        String[][] cases = {
            {"a fresh, correct delivery", h, body, String.valueOf(now + 2)},
            {"the same delivery again", h, body, String.valueOf(now + 40)},
            {"amount changed 100 -> 900", h, body.replace("100", "900"), String.valueOf(now + 3)},
            {"attacker sets t to now, keeps v1", h.replace("t=" + now, "t=" + (now + 3600)), body, String.valueOf(now + 3601)},
            {"a correct delivery 10 minutes late", sign(oldSecret, now - 600, body), body, String.valueOf(now)},
            {"body re-serialised by a JSON library", sign(oldSecret, now + 5, body), body.replace(",", ", ").replace(":", ": "), String.valueOf(now + 6)},
        };
        for (String[] c : cases) System.out.printf("   %-38s -> %s%n", c[0], verify(active, c[1], c[2], Long.parseLong(c[3]), seen));

        System.out.println("\n3. Rotating the secret: accept both for a while, then drop the old one");
        List<byte[]> both = List.of(oldSecret, newSecret), onlyNew = List.of(newSecret);
        System.out.println("   during rotation, signed with new -> " + verify(both, sign(newSecret, now + 10, body), body, now + 10, seen));
        System.out.println("   during rotation, signed with old -> " + verify(both, sign(oldSecret, now + 11, body), body, now + 11, seen));
        System.out.println("   after rotation,  signed with old -> " + verify(onlyNew, sign(oldSecret, now + 12, body), body, now + 12, seen));

        System.out.println("\n4. Signing only the body (no timestamp): a delivery captured today, replayed a week later");
        byte[] tagNoTs = hmac(oldSecret, b(body)); long weekLater = now + 7 * 86_400;
        System.out.println("   at t+" + (weekLater - now) + " s the signature still checks out: " + MessageDigest.isEqual(hmac(oldSecret, b(body)), tagNoTs)
            + " (nothing in it ages; only an event-id store kept forever would stop it)");
        System.out.println("\n5. Comparing 32-byte tags: bytes looked at before answering 'not equal'");
        byte[] good = hmac(oldSecret, b("x"));
        System.out.println("   first wrong byte at   early-exit loop   constant-time loop");
        for (int pos : new int[]{0, 1, 8, 16, 31}) {
            byte[] bad = good.clone(); bad[pos] ^= 1;
            System.out.printf("   %-21d %-17d %d%n", pos, stepsEarlyExit(good, bad), stepsConstant(good, bad));
        }
        System.out.println("   an early-exit compare leaks how many leading bytes were right: about 32 x 256 = " + (32 * 256) + " guesses instead of 2^256");
    }
}
```

Real output (JDK 21):

```text
1. RFC 4231 test case 2: 5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843
   matches the RFC's published value: true

2. A webhook: header t=1796500000,v1=d704d24f7cb204...
   a fresh, correct delivery              -> accepted
   the same delivery again                -> rejected: replay (already seen)
   amount changed 100 -> 900              -> rejected: bad signature
   attacker sets t to now, keeps v1       -> rejected: bad signature
   a correct delivery 10 minutes late     -> rejected: timestamp 600 s away (limit 300)
   body re-serialised by a JSON library   -> rejected: bad signature

3. Rotating the secret: accept both for a while, then drop the old one
   during rotation, signed with new -> accepted
   during rotation, signed with old -> accepted
   after rotation,  signed with old -> rejected: bad signature

4. Signing only the body (no timestamp): a delivery captured today, replayed a week later
   at t+604800 s the signature still checks out: true (nothing in it ages; only an event-id store kept forever would stop it)

5. Comparing 32-byte tags: bytes looked at before answering 'not equal'
   first wrong byte at   early-exit loop   constant-time loop
   0                     1                 32
   1                     2                 32
   8                     9                 32
   16                    17                32
   31                    32                32
   an early-exit compare leaks how many leading bytes were right: about 32 x 256 = 8192 guesses instead of 2^256
```

**What each line proves:**
- **RFC 4231 test case 2** matched the published value, and Python's `hmac` printed the same.
- **Replay inside the window** was caught only because the verifier remembers `(t, v1)` pairs. The timestamp alone can't stop a replay within 300 seconds. The store only needs to keep entries for the window, so it stays small.
- **Changing the amount, or re-dating the header,** broke the signature, because `t` is inside the signed bytes.
- **Late delivery:** 600 s is outside the 300 s window and is rejected. Senders usually retry with a fresh timestamp and signature (as I know Stripe's scheme, `t=...,v1=...` with a 5-minute default; not checked here).
- **Re-serialised JSON** failed. Verify the **raw request bytes** before any JSON parsing; in Spring, read the body as `byte[]` or a `String` first (as I know it, not run).
- **Rotation:** with both secrets active, either signature passes; after the old one is removed, it fails. The order is: add the new secret to the verifier, switch the sender, wait out the window and any retries, then remove the old one.
- **Signing only the body:** a week later the tag still matched. Nothing in it ages.
- **Constant-time comparison:** an early-exit loop stops at the first wrong byte, so its running time reveals how many leading bytes were right. An attacker can then guess one byte at a time, at most 32 × 256 = 8,192 tries per tag instead of 2^256. The table counts the bytes looked at; it doesn't time anything. `MessageDigest.isEqual` is documented as constant-time for equal lengths (since an old Java 6 update, as I know it), so use it, not `Arrays.equals` or `String.equals`.

## 6. AES-GCM: encryption with a tamper seal, and the IV rule
> **In one line:** AES-GCM gives secrecy and integrity in one call; it rejects any change, but the same key with the same IV twice leaks the XOR of the two plaintexts.
>
> **Picture:** a lockbox that also shows if anyone touched it, as long as every box gets a fresh serial number.

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

public class Aead {                                                             // AES-GCM: encryption that also detects tampering, and the one rule you must never break
    static final HexFormat HEX = HexFormat.of();
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static byte[] gcm(int mode, byte[] key, byte[] iv, byte[] aad, byte[] in) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));   // 128-bit tag
        if (aad != null) c.updateAAD(aad);                                      // authenticated, not encrypted
        return c.doFinal(in);                                                   // ciphertext followed by the 16-byte tag
    }
    static String tryOpen(byte[] key, byte[] iv, byte[] aad, byte[] ct) {
        try { return "opened: \"" + new String(gcm(Cipher.DECRYPT_MODE, key, iv, aad, ct), StandardCharsets.UTF_8) + "\""; }
        catch (AEADBadTagException e) { return "rejected (AEADBadTagException)"; }
        catch (Exception e) { return "rejected (" + e.getClass().getSimpleName() + ")"; }
    }

    public static void main(String[] args) throws Exception {
        byte[] z16 = new byte[16], z12 = new byte[12];
        String t1 = HEX.formatHex(gcm(Cipher.ENCRYPT_MODE, z16, z12, null, new byte[0]));
        String t2 = HEX.formatHex(gcm(Cipher.ENCRYPT_MODE, z16, z12, null, new byte[16]));
        System.out.println("1. GCM spec test case 1 (zero key, zero IV, empty text): tag " + t1 + "  matches: " + t1.equals("58e2fccefa7e3061367f1d57a4e7455a"));
        System.out.println("   test case 2 (16 zero bytes): " + t2.substring(0, 32) + " + tag " + t2.substring(32)
            + "  matches: " + t2.equals("0388dace60b6a392f328c2b971b2fe78" + "ab6e47d42cec13bdf53a67b21257bddf"));

        Random r = new Random(9); byte[] key = new byte[32], iv = new byte[12]; r.nextBytes(key); r.nextBytes(iv);   // fixed here so the output repeats; use SecureRandom for real
        byte[] pt = b("card=4111111111111111"), aad = b("user=42");
        byte[] ct = gcm(Cipher.ENCRYPT_MODE, key, iv, aad, pt);
        System.out.println("\n2. Round trip: " + pt.length + " bytes of text -> " + ct.length + " bytes stored (text + 16-byte tag); " + tryOpen(key, iv, aad, ct));

        int rejected = 0;
        for (int bit = 0; bit < ct.length * 8; bit++) { byte[] x = ct.clone(); x[bit / 8] ^= (byte) (1 << (bit % 8)); if (tryOpen(key, iv, aad, x).startsWith("rejected")) rejected++; }
        System.out.println("\n3. Tampering");
        System.out.println("   flip any one of the " + (ct.length * 8) + " stored bits: " + rejected + " rejected");
        System.out.println("   associated data user=43 instead of user=42: " + tryOpen(key, iv, b("user=43"), ct));
        byte[] iv2 = iv.clone(); iv2[0] ^= 1;
        System.out.println("   a different IV: " + tryOpen(key, iv2, aad, ct));
        System.out.println("   tag cut off (last 16 bytes removed): " + tryOpen(key, iv, aad, Arrays.copyOf(ct, ct.length - 16)));

        System.out.println("\n4. Reusing an IV with the same key");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); GCMParameterSpec spec = new GCMParameterSpec(128, iv); SecretKeySpec k = new SecretKeySpec(key, "AES");
        c.init(Cipher.ENCRYPT_MODE, k, spec); c.doFinal(pt);
        try { c.init(Cipher.ENCRYPT_MODE, k, spec); System.out.println("   same Cipher object: allowed"); }
        catch (Exception e) { System.out.println("   same Cipher object: " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        byte[] p1 = b("salary=1500000 for ann"), p2 = b("salary=0950000 for raj");
        byte[] c1 = gcm(Cipher.ENCRYPT_MODE, key, iv, null, p1), c2 = gcm(Cipher.ENCRYPT_MODE, key, iv, null, p2);   // a NEW Cipher each time: nothing stops it
        byte[] rec = new byte[p2.length]; for (int i = 0; i < rec.length; i++) rec[i] = (byte) (c1[i] ^ c2[i] ^ p1[i]);
        System.out.println("   a new Cipher each time: allowed. Knowing message 1, ciphertext1 ^ ciphertext2 ^ message1 = \"" + new String(rec, StandardCharsets.UTF_8) + "\"");

        System.out.println("\n5. Patterns: 64 blocks of 16 bytes, 48 of them the same \"sky\" block");
        byte[] img = new byte[64 * 16]; for (int i = 0; i < 64; i++) { if (i % 4 == 0) { byte[] x = new byte[16]; r.nextBytes(x); System.arraycopy(x, 0, img, i * 16, 16); } else Arrays.fill(img, i * 16, i * 16 + 16, (byte) 0x7f); }
        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding"); ecb.init(Cipher.ENCRYPT_MODE, k); byte[] e = ecb.doFinal(img);
        byte[] g = gcm(Cipher.ENCRYPT_MODE, key, iv, null, img);
        System.out.println("   distinct ciphertext blocks: ECB " + distinct(e, 64) + " of 64, GCM " + distinct(g, 64) + " of 64");
        Cipher cbc = Cipher.getInstance("AES/CBC/PKCS5Padding"); IvParameterSpec fixed = new IvParameterSpec(new byte[16]);
        cbc.init(Cipher.ENCRYPT_MODE, k, fixed); byte[] a1 = cbc.doFinal(b("vote=yes")); cbc.init(Cipher.ENCRYPT_MODE, k, fixed); byte[] a2 = cbc.doFinal(b("vote=yes"));
        System.out.println("   CBC with a fixed IV, the same vote encrypted twice: identical ciphertexts = " + Arrays.equals(a1, a2));

        System.out.println("\n6. Random 96-bit IVs: chance that two messages under one key share an IV, 1 - exp(-n^2 / 2^97)");
        for (int e2 : new int[]{20, 32, 40, 48}) System.out.printf("   n = 2^%d messages: %.3g%n", e2, -Math.expm1(-Math.pow(2, 2 * e2) / Math.pow(2, 97)));
    }
    static int distinct(byte[] x, int blocks) { Set<String> s = new HashSet<>(); for (int i = 0; i < blocks; i++) s.add(HEX.formatHex(x, i * 16, i * 16 + 16)); return s.size(); }
}
```

Real output (JDK 21):

```text
1. GCM spec test case 1 (zero key, zero IV, empty text): tag 58e2fccefa7e3061367f1d57a4e7455a  matches: true
   test case 2 (16 zero bytes): 0388dace60b6a392f328c2b971b2fe78 + tag ab6e47d42cec13bdf53a67b21257bddf  matches: true

2. Round trip: 21 bytes of text -> 37 bytes stored (text + 16-byte tag); opened: "card=4111111111111111"

3. Tampering
   flip any one of the 296 stored bits: 296 rejected
   associated data user=43 instead of user=42: rejected (AEADBadTagException)
   a different IV: rejected (AEADBadTagException)
   tag cut off (last 16 bytes removed): rejected (AEADBadTagException)

4. Reusing an IV with the same key
   same Cipher object: InvalidAlgorithmParameterException: Cannot reuse iv for GCM encryption
   a new Cipher each time: allowed. Knowing message 1, ciphertext1 ^ ciphertext2 ^ message1 = "salary=0950000 for raj"

5. Patterns: 64 blocks of 16 bytes, 48 of them the same "sky" block
   distinct ciphertext blocks: ECB 17 of 64, GCM 64 of 64
   CBC with a fixed IV, the same vote encrypted twice: identical ciphertexts = true

6. Random 96-bit IVs: chance that two messages under one key share an IV, 1 - exp(-n^2 / 2^97)
   n = 2^20 messages: 6.94e-18
   n = 2^32 messages: 1.16e-10
   n = 2^40 messages: 7.63e-06
   n = 2^48 messages: 0.393
```

**What the output shows:**
- **Test vectors:** both GCM specification cases matched, so the JDK's AES-GCM is the standard one, as you'd expect. Python's `cryptography` package also decrypted this program's ciphertext with `user=42` as the associated data.
- **Size:** 21 bytes of text became 37 bytes: the ciphertext is the same length as the text (GCM is a stream mode), plus the 16-byte tag. Store the 12-byte IV alongside it.
- **Tampering:** all 296 single-bit flips, the wrong associated data, a different IV and a cut-off tag were all rejected with `AEADBadTagException`. Treat that exception as "someone changed this", not as a bug to retry.
- **IV reuse:** the JDK refuses only when the **same `Cipher` object** is re-initialised with the same key and IV ("Cannot reuse iv for GCM encryption"). A new `Cipher` accepted it. XOR-ing the two ciphertexts with the known first message revealed the second salary exactly. GCM is a stream of keystream XOR text, so the same IV means the same keystream. As I know it, a reused GCM nonce also exposes the authentication key, which lets an attacker forge tags. This program does not demonstrate that.
- **ECB:** 48 identical blocks encrypted to identical ciphertext blocks (17 distinct of 64); this is the famous "ECB penguin" picture. GCM gave 64 distinct blocks. CBC with a fixed IV gave the same ciphertext for the same vote twice, which leaks equality.
- **Random IVs:** with 96-bit random IVs the chance of a repeat is about 1.2e-10 after 2^32 messages and 39% after 2^48. As I know it, NIST's guidance limits random-IV GCM to 2^32 messages per key, so very high-volume systems use a counter IV or rotate keys.

**How to generate IVs:** `SecureRandom` 12 bytes per message, a strictly increasing counter that never repeats across restarts, or let a library do it (Tink's AEAD puts a random IV in front of the ciphertext for you, as I know it).

## 7. Envelope encryption, key rotation and crypto-shredding
> **In one line:** each record gets its own data key, wrapped by a master key that never leaves the KMS; rotating the master key means re-wrapping 32-byte keys, not re-encrypting the data.
>
> **Picture:** every box has its own small key; the small keys sit in envelopes, and only the safe's master key opens the envelopes.

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

public class Envelope {                                                         // envelope encryption: a data key per record, wrapped by a key-encryption key; rotation re-wraps only the small keys
    static final HexFormat HEX = HexFormat.of();
    record Stored(String kekId, byte[] wrappedDek, byte[] iv, byte[] ct) {}
    static final Map<String, byte[]> kms = new LinkedHashMap<>();               // stands in for a KMS/HSM: in real life these keys never leave it
    static final Random R = new Random(2026);                                   // fixed so the output repeats; real data keys come from SecureRandom or the KMS
    static long kekBytes = 0;                                                   // bytes the KEK had to process

    static byte[] wrap(String kekId, byte[] dek) throws Exception {
        Cipher c = Cipher.getInstance("AESWrap"); c.init(Cipher.WRAP_MODE, new SecretKeySpec(kms.get(kekId), "AES")); kekBytes += dek.length;
        return c.wrap(new SecretKeySpec(dek, "AES"));                           // RFC 3394: 32-byte key -> 40 bytes, with a built-in integrity check
    }
    static byte[] unwrap(String kekId, byte[] w) throws Exception {
        byte[] kek = kms.get(kekId); if (kek == null) throw new IllegalStateException("KEK " + kekId + " is gone");
        Cipher c = Cipher.getInstance("AESWrap"); c.init(Cipher.UNWRAP_MODE, new SecretKeySpec(kek, "AES")); kekBytes += w.length - 8;
        return c.unwrap(w, "AES", Cipher.SECRET_KEY).getEncoded();
    }
    static byte[] gcm(int mode, byte[] key, byte[] iv, byte[] aad, byte[] in) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv)); c.updateAAD(aad); return c.doFinal(in);
    }
    static Stored seal(String id, byte[] data, String kekId) throws Exception {
        byte[] dek = new byte[32], iv = new byte[12]; R.nextBytes(dek); R.nextBytes(iv);
        return new Stored(kekId, wrap(kekId, dek), iv, gcm(Cipher.ENCRYPT_MODE, dek, iv, id.getBytes(StandardCharsets.UTF_8), data));   // the record id is the AAD
    }
    static byte[] open(String id, Stored s) throws Exception { return gcm(Cipher.DECRYPT_MODE, unwrap(s.kekId(), s.wrappedDek()), s.iv(), id.getBytes(StandardCharsets.UTF_8), s.ct()); }
    static String attempt(String id, Stored s) { try { open(id, s); return "opened"; } catch (Exception e) { return "failed: " + e.getClass().getSimpleName() + (e.getMessage() != null && e.getMessage().length() < 40 ? " (" + e.getMessage() + ")" : ""); } }

    public static void main(String[] args) throws Exception {
        kms.put("test", HEX.parseHex("000102030405060708090a0b0c0d0e0f"));
        String w = HEX.formatHex(wrap("test", HEX.parseHex("00112233445566778899aabbccddeeff")));
        System.out.println("1. RFC 3394 section 4.1 key wrap: " + w + "  matches: " + w.equals("1fa68b0a8112b447aef34bd8fb5a7b829d3e862371d2cfe5"));
        kms.remove("test");

        byte[] k1 = new byte[32], k2 = new byte[32]; R.nextBytes(k1); R.nextBytes(k2); kms.put("kek-1", k1);
        Map<String, Stored> db = new LinkedHashMap<>(); Map<String, byte[]> plain = new HashMap<>(); long dataBytes = 0;
        for (int i = 0; i < 1000; i++) { byte[] d = new byte[10_000]; R.nextBytes(d); String id = "rec-" + i; plain.put(id, d); db.put(id, seal(id, d, "kek-1")); dataBytes += d.length; }
        Stored s0 = db.get("rec-0");
        System.out.printf("%n2. Stored 1,000 records of 10,000 bytes under kek-1; each row: kekId, wrapped key %d bytes, IV %d bytes, ciphertext %,d bytes%n", s0.wrappedDek().length, s0.iv().length, s0.ct().length);

        kms.put("kek-2", k2); kekBytes = 0;
        for (Map.Entry<String, Stored> e : db.entrySet()) { Stored s = e.getValue(); e.setValue(new Stored("kek-2", wrap("kek-2", unwrap(s.kekId(), s.wrappedDek())), s.iv(), s.ct())); }
        long rotationBytes = kekBytes; kms.remove("kek-1");
        int ok = 0; for (Map.Entry<String, Stored> e : db.entrySet()) if (Arrays.equals(open(e.getKey(), e.getValue()), plain.get(e.getKey()))) ok++;
        System.out.printf("%n3. Rotate to kek-2 by re-wrapping only the data keys: %,d bytes went through a KEK (unwrap 32 + wrap 32 per record);%n", rotationBytes);
        System.out.printf("   re-encrypting the records themselves would have touched %,d bytes, %,d times more%n", dataBytes, dataBytes / rotationBytes);
        System.out.println("   kek-1 deleted; records that still open and match: " + ok + "/1000");

        System.out.println("\n4. Copy-paste attack: put rec-2's row under id rec-1 -> " + attempt("rec-1", db.get("rec-2")));
        Stored s7 = db.get("rec-7");
        System.out.println("   a row that still names kek-1 -> " + attempt("rec-7", new Stored("kek-1", s7.wrappedDek(), s7.iv(), s7.ct())));
        kms.put("kek-x", new byte[32]);
        System.out.println("   rec-7's key unwrapped with the wrong KEK -> " + attempt("rec-7", new Stored("kek-x", s7.wrappedDek(), s7.iv(), s7.ct())));

        db.put("rec-9", new Stored("kek-2", new byte[40], db.get("rec-9").iv(), db.get("rec-9").ct()));   // crypto-shredding: destroy only this record's key
        System.out.println("\n5. Crypto-shredding: rec-9's wrapped key overwritten -> " + attempt("rec-9", db.get("rec-9")) + "; rec-8 -> " + attempt("rec-8", db.get("rec-8")));
    }
}
```

Real output (JDK 21):

```text
1. RFC 3394 section 4.1 key wrap: 1fa68b0a8112b447aef34bd8fb5a7b829d3e862371d2cfe5  matches: true

2. Stored 1,000 records of 10,000 bytes under kek-1; each row: kekId, wrapped key 40 bytes, IV 12 bytes, ciphertext 10,016 bytes

3. Rotate to kek-2 by re-wrapping only the data keys: 64,000 bytes went through a KEK (unwrap 32 + wrap 32 per record);
   re-encrypting the records themselves would have touched 10,000,000 bytes, 156 times more
   kek-1 deleted; records that still open and match: 1000/1000

4. Copy-paste attack: put rec-2's row under id rec-1 -> failed: AEADBadTagException (Tag mismatch)
   a row that still names kek-1 -> failed: IllegalStateException (KEK kek-1 is gone)
   rec-7's key unwrapped with the wrong KEK -> failed: InvalidKeyException

5. Crypto-shredding: rec-9's wrapped key overwritten -> failed: InvalidKeyException; rec-8 -> opened
```

**What the output shows:**
- **RFC 3394 key wrap** matched the published vector. A wrapped 32-byte key is 40 bytes (8 bytes of integrity check), and Python's `aes_key_unwrap` recovered the same key from a Java-wrapped one.
- **A row stores:** the KEK id (so you know which master key to ask for), the wrapped DEK, the IV and the ciphertext, which is 16 bytes longer than the data.
- **Rotation:** re-wrapping 1,000 data keys sent 64,000 bytes through a KEK; re-encrypting the data would have meant 10,000,000 bytes, 156 times more. On larger records the ratio grows. After kek-1 was deleted, all 1,000 records still opened and matched. This counter is the one that first read 96,000, before I moved the reading to right after the loop.
- **The record id as associated data** stopped a copy-paste attack: moving rec-2's row under rec-1's id failed the tag check, even though every key was valid.
- **Failures are loud:** a row that names a deleted KEK fails, and so does unwrapping with the wrong KEK (`InvalidKeyException` from the key-wrap integrity check).
- **Crypto-shredding:** overwriting rec-9's wrapped key made rec-9 unreadable while rec-8 still opened. Backups that contain rec-9's ciphertext become unreadable too, once every copy of that wrapped key is gone. That is how "delete my data" can reach backups (as I know common practice).

**In a real system (as I know it, not run):** the KMS (AWS KMS, Google Cloud KMS, Vault Transit) generates the data key and returns it both in plain form and wrapped. You use the plain key in memory, store the wrapped one, and call the KMS to unwrap on read, with a cache. The KMS keeps old key versions able to decrypt, so you rotate by re-wrapping lazily on read or in a background job.

## 8. Randomness: `Random` is predictable, `SecureRandom` is not
> **In one line:** two outputs of `java.util.Random` reveal its whole future, a clock seed is found in seconds, `% n` is biased, and `SecureRandom` plus Base64url gives safe tokens.
>
> **Picture:** a "random" number list printed in a book; once you find the page, you know every next number.

```java
import java.security.SecureRandom;
import java.util.*;

public class Randomness {                                                       // java.util.Random is predictable; tokens need SecureRandom
    static final long MULT = 0x5DEECE66DL, ADD = 0xBL, MASK = (1L << 48) - 1;   // Random's documented 48-bit linear congruential generator
    static long step(long s) { return (s * MULT + ADD) & MASK; }

    public static void main(String[] args) {
        System.out.println("1. Two outputs of java.util.Random reveal all future ones");
        Random victim = new Random(8_675_309L);                                 // the attacker does not know this seed
        int v1 = victim.nextInt(), v2 = victim.nextInt();                       // e.g. two password-reset codes the attacker requested for their own account
        long state = -1; int matches = 0;
        for (long low = 0; low < 65_536; low++) {                               // nextInt() shows the top 32 of 48 bits: guess the other 16
            long s = ((v1 & 0xFFFFFFFFL) << 16) | low;
            if ((int) (step(s) >>> 16) == v2) { state = step(s); matches++; }
        }
        System.out.println("   seen: " + v1 + ", " + v2 + "; internal states consistent with both: " + matches + " (of 65,536 tried)");
        int right = 0; StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) { state = step(state); int predicted = (int) (state >>> 16), actual = victim.nextInt(); if (predicted == actual) right++; sb.append(i == 0 ? "" : ", ").append(predicted); }
        System.out.println("   predicted next 5: " + sb + "; correct: " + right + "/5");

        System.out.println("\n2. Seeding with the clock: the server made a token at some millisecond during one known hour");
        long t0 = 1_796_500_000_000L, seedUsed = t0 + 2_345_678;                // the attacker knows the hour, not the millisecond
        long token = new Random(seedUsed).nextLong(); long tries = 0, found = -1;
        for (long s = t0; s < t0 + 3_600_000; s++) { tries++; if (new Random(s).nextLong() == token) { found = s; break; } }
        System.out.printf("   found seed t0+%,d after %,d tries (an hour has 3,600,000 milliseconds)%n", found - t0, tries);

        System.out.println("\n3. Modulo bias: a random byte % 10 as a digit");
        int[] cnt = new int[10]; for (int x = 0; x < 256; x++) cnt[x % 10]++;
        System.out.println("   out of the 256 byte values: " + Arrays.toString(cnt) + " -> digits 0-5 are " + String.format("%.1f%%", 100.0 * (cnt[0] - cnt[9]) / cnt[9]) + " more likely");
        long range = 1L << 31; long extra = range % 1_000_000;
        System.out.printf("   (nextInt() & 0x7fffffff) %% 1,000,000 for a 6-digit code: %,d codes come up %d times, the other %,d come up %d times%n", extra, range / 1_000_000 + 1, 1_000_000 - extra, range / 1_000_000);

        System.out.println("\n4. What to use instead");
        SecureRandom sr = new SecureRandom(); byte[] tok = new byte[32]; sr.nextBytes(tok);
        System.out.println("   a 32-byte SecureRandom token as Base64url without padding: " + Base64.getUrlEncoder().withoutPadding().encodeToString(tok).length() + " characters, 256 bits");
        int v4 = 0, variant2 = 0; Set<UUID> u = new HashSet<>();
        for (int i = 0; i < 100_000; i++) { UUID x = UUID.randomUUID(); if (x.version() == 4) v4++; if (x.variant() == 2) variant2++; u.add(x); }
        System.out.printf("   100,000 UUID.randomUUID(): version 4 in %,d, variant 2 in %,d, distinct %,d (6 bits are fixed, 122 are random)%n", v4, variant2, u.size());
        int[] d = new int[10]; for (int i = 0; i < 1_000_000; i++) d[sr.nextInt(10)]++;
        boolean flat = Arrays.stream(d).allMatch(c -> Math.abs(c - 100_000) <= 1_500);   // the standard deviation is about 300
        System.out.println("   SecureRandom.nextInt(10) a million times: every digit within 100,000 +- 1,500: " + flat + " (no modulo bias; the exact counts change every run)");
    }
}
```

Real output (JDK 21):

```text
1. Two outputs of java.util.Random reveal all future ones
   seen: -1053177025, -150178720; internal states consistent with both: 1 (of 65,536 tried)
   predicted next 5: -1306427041, -1948289137, 805407297, 660896711, 691369822; correct: 5/5

2. Seeding with the clock: the server made a token at some millisecond during one known hour
   found seed t0+2,345,678 after 2,345,679 tries (an hour has 3,600,000 milliseconds)

3. Modulo bias: a random byte % 10 as a digit
   out of the 256 byte values: [26, 26, 26, 26, 26, 26, 25, 25, 25, 25] -> digits 0-5 are 4.0% more likely
   (nextInt() & 0x7fffffff) % 1,000,000 for a 6-digit code: 483,648 codes come up 2148 times, the other 516,352 come up 2147 times

4. What to use instead
   a 32-byte SecureRandom token as Base64url without padding: 43 characters, 256 bits
   100,000 UUID.randomUUID(): version 4 in 100,000, variant 2 in 100,000, distinct 100,000 (6 bits are fixed, 122 are random)
   SecureRandom.nextInt(10) a million times: every digit within 100,000 +- 1,500: true (no modulo bias; the exact counts change every run)
```

**Dry run of the prediction:** `Random` keeps a 48-bit state and moves to `state × 0x5DEECE66D + 0xB` (mod 2^48), as its Javadoc specifies. `nextInt()` returns the top 32 bits. So the first output fixes 32 of the 48 bits, leaving 65,536 candidates for the other 16. Stepping each candidate once and comparing with the second output left exactly **1** state, and the next 5 outputs were predicted 5/5. That is at most 65,536 multiplications, which takes well under a second.

**The rest of the output:**
- **Clock seeds:** a token made from `new Random(currentTimeMillis())` within a known hour was found after 2,345,679 tries. An hour has only 3.6 million milliseconds.
- **Modulo bias:** `byte % 10` gives digits 0–5 from 26 byte values each and 6–9 from 25, so 0–5 are 4% more likely. For a 6-digit code from `nextInt() & 0x7fffffff`, the bias is 2,148 vs 2,147, which is small but real. `SecureRandom.nextInt(10)` rejects the uneven tail (as I know its implementation), and a million draws stayed within ±1,500 of 100,000 per digit.
- **What to use:** 32 bytes from `SecureRandom` as Base64url without padding (43 characters) for reset links, API keys and session ids. `UUID.randomUUID()` gave version 4 and variant 2 in 100,000/100,000 cases, with 122 random bits. It draws from `SecureRandom` (as I know the JDK source), which is fine for ids. For secrets, prefer the 256-bit token.

## 9. How fast is each primitive (and a warm-up trap)
> **In one line:** on this machine SHA-256 ran faster than MD5 and SHA-512, AES-GCM ran at several GB/s, and none of it showed until the JIT was warmed up with many calls.
>
> **Picture:** a car's top speed measured only after the engine is warm.

`Speed` hashes or encrypts one 64 MiB buffer. Before measuring, it warms each job up with 3,000 calls on 16 KiB. It then reports the best of 5 timed passes. This is the output of the build run:

```java
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;
import javax.crypto.*;
import javax.crypto.spec.*;

public class Speed {                                                            // rough throughput of checksums, hashes, MACs and ciphers on one 64 MiB buffer (numbers vary by machine and run)
    interface Job { void run(byte[] data) throws Exception; }
    public static void main(String[] args) throws Exception {
        byte[] data = new byte[64 << 20]; new Random(1).nextBytes(data);
        byte[] key = new byte[32]; new Random(2).nextBytes(key); long[] ctr = {0}; byte[] iv = new byte[12];
        Map<String, Job> jobs = new LinkedHashMap<>();
        jobs.put("CRC32", d -> { CRC32 c = new CRC32(); c.update(d); });
        jobs.put("MD5", d -> MessageDigest.getInstance("MD5").digest(d));
        jobs.put("SHA-256", d -> MessageDigest.getInstance("SHA-256").digest(d));
        jobs.put("SHA-512", d -> MessageDigest.getInstance("SHA-512").digest(d));
        jobs.put("HmacSHA256", d -> { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(key, "HmacSHA256")); m.doFinal(d); });
        jobs.put("AES-256-GCM", d -> { java.nio.ByteBuffer.wrap(iv).putLong(4, ++ctr[0]); Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv)); c.doFinal(d); });
        jobs.put("ChaCha20-Poly1305", d -> { java.nio.ByteBuffer.wrap(iv).putLong(4, ++ctr[0]); Cipher c = Cipher.getInstance("ChaCha20-Poly1305"); c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "ChaCha20"), new IvParameterSpec(iv)); c.doFinal(d); });
        for (Map.Entry<String, Job> j : jobs.entrySet()) {
            byte[] small = Arrays.copyOf(data, 16 << 10);
            for (int w = 0; w < 3_000; w++) j.getValue().run(small);            // warm-up: MANY calls, so the JIT compiles the hot methods and switches on the CPU's AES/SHA instructions
            j.getValue().run(data);
            long best = Long.MAX_VALUE;
            for (int i = 0; i < 5; i++) { long t = System.nanoTime(); j.getValue().run(data); best = Math.min(best, System.nanoTime() - t); }
            System.out.printf("%-18s %,6d MB/s%n", j.getKey(), (long) (data.length / 1e6 / (best / 1e9)));
        }
    }
}
```

Real output (JDK 21):

```text
CRC32              28,038 MB/s
MD5                   821 MB/s
SHA-256             1,911 MB/s
SHA-512               751 MB/s
HmacSHA256          1,903 MB/s
AES-256-GCM         3,877 MB/s
ChaCha20-Poly1305   2,420 MB/s
```

| Primitive | MB/s over 8 runs (this box: 8 vCPUs, an Intel Xeon reporting `aes`, `pclmulqdq`, `sha_ni`, `avx2`) |
|---|---|
| CRC32 | 25,080–31,188 |
| MD5 | 809–827 |
| SHA-256 | 1,887–1,927 |
| SHA-512 | 729–751 |
| HmacSHA256 | 1,842–1,926 |
| AES-256-GCM | 3,153–4,278 |
| ChaCha20-Poly1305 | 2,420–2,672 |

**What to take from it:**
- **SHA-256 was over twice as fast as MD5** here. The CPU has SHA instructions (`sha_ni`) that the JDK uses for SHA-256 (as I know HotSpot's intrinsics). SHA-512 gets no such help on this CPU, so it was the slowest hash. On a CPU without SHA instructions the order can flip; SHA-512 is often faster than SHA-256 on plain 64-bit CPUs (as I know it). **"MD5 is faster" is not a reason to use it.**
- **HMAC costs about the same as the hash** on large inputs; it adds only two short extra blocks.
- **AES-GCM was the fastest after CRC32**, thanks to AES-NI and carry-less multiply. ChaCha20-Poly1305 was slower here. As I know it, ChaCha wins on CPUs without AES instructions, such as many older phones.
- **The trap:** with only 3 warm-up calls on 64 MiB, the first version of this program measured AES-256-GCM at **90–92 MB/s** and ChaCha20 at 628–677 MB/s (5 runs). A one-off check, not included here, timed the very first 64 MiB call at 83 MB/s and later calls at 3–7 GB/s. The JIT compiles and switches to the intrinsic after enough calls; a single long call stays slow, as far as I can tell from these runs. Benchmark with many warm-up calls, or better with JMH.
- **Scale:** at about 2 GB/s, hashing a 1 KB webhook body takes well under a microsecond, so HMAC on every request is free compared with the network. Password hashing (Day 16) is the one place you want it slow on purpose.

## 10. Real systems (as I know them, not run)
> **In one line:** use TLS for data in transit, a KMS for keys, a high-level library for crypto, and never invent your own scheme.
>
> **Picture:** a bank uses certified safes and armoured vans; it doesn't weld its own.

- **In transit:** TLS 1.2+ (TLS 1.3 preferred) everywhere, including inside the data centre for sensitive traffic; mTLS between services when you need service identity.
- **At rest:** disk or database encryption covers stolen disks. Application-level envelope encryption (§7) covers a database dump or a curious DBA, for the few fields that need it (card data, national ids, health data).
- **Libraries:** Google Tink gives `Aead`, `Mac` and `DeterministicAead` with safe defaults, IV handling and key rotation built in. Bouncy Castle adds algorithms the JDK lacks. Prefer them to hand-assembled `Cipher` calls.
- **Spring:** Spring Security's `Encryptors.stronger(password, salt)` gives AES-GCM (as I know it); Spring Cloud Vault and AWS SDK clients talk to KMS services; webhook verification is usually a filter that reads the raw body first.
- **JWT (Day 24):** HS256 is HMAC (one shared secret); RS256 and ES256 are public-key signatures, which let many services verify without being able to sign. Pin the expected algorithm, never accept `alg: none`, and look up keys by `kid`.
- **Searchable encrypted fields:** store an HMAC of the normalised value (a "blind index") beside the ciphertext to search for equality without decrypting. It leaks which rows are equal, so use a separate key.
- **Rules:** PCI DSS asks for card numbers to be encrypted or tokenised, with keys separated from data and rotated; GDPR's erasure rule is one reason teams use crypto-shredding.
- **Never roll your own:** custom ciphers, "XOR with a key", ECB, unauthenticated CBC (padding-oracle attacks), RSA without OAEP or PSS, or reusing one key for several purposes.

## 11. Java built-ins used today, explained
> **In one line:** every API in today's programs.
>
> **Picture:** the locksmith's toolbox.

| Built-in | What it does here |
|---|---|
| `MessageDigest.getInstance("SHA-256")`, `digest(bytes)` | a hash; instances are **not** thread-safe, get one per use or per thread |
| `MessageDigest.isEqual(a, b)` | constant-time comparison of tags |
| `java.util.zip.CRC32` (`update`, `getValue`) | a 32-bit checksum as a `long` |
| `HexFormat.of().formatHex` / `parseHex` | bytes to and from hex (JDK 17+) |
| `Base64.getUrlEncoder().withoutPadding()` | URL-safe Base64 for tokens (`-` and `_`, no `=`) |
| `Mac.getInstance("HmacSHA256")`, `init(SecretKeySpec)`, `doFinal` | HMAC |
| `SecretKeySpec(bytes, "AES")` | wraps raw key bytes as a key |
| `Cipher.getInstance("AES/GCM/NoPadding")` | AES-GCM; `init(mode, key, new GCMParameterSpec(128, iv))` |
| `cipher.updateAAD(bytes)` | associated data: authenticated, not encrypted |
| `AEADBadTagException` | thrown by `doFinal` on decrypt when anything was changed |
| `Cipher.getInstance("AESWrap")`, `WRAP_MODE`, `wrap`, `unwrap` | RFC 3394 key wrap (also `AES/KW/NoPadding` since JDK 17, as I know it) |
| `Cipher.getInstance("ChaCha20-Poly1305")` | the other AEAD in the JDK (JDK 11+), 12-byte nonce via `IvParameterSpec` |
| `AES/ECB/NoPadding`, `AES/CBC/PKCS5Padding` | shown only to show their weaknesses |
| `java.util.Random` | a 48-bit LCG: fine for simulations and tests, never for secrets |
| `SecureRandom`, `nextBytes`, `nextInt(bound)` | the CSPRNG for tokens, keys, IVs and salts |
| `UUID.randomUUID()`, `version()`, `variant()` | random version-4 UUIDs |
| `Integer.rotateRight`, `>>>` | the bit operations inside SHA-256 |
| `Math.expm1` | accurate `e^x − 1` for tiny collision probabilities |

## 12. Common mistakes
> **In one line:** the bugs that turn up in security reviews and incident reports.
>
> **Picture:** the seals that looked fine until someone tried them.

1. **A checksum or a plain hash as proof of who sent something** (CRC32, MD5, SHA-256 with no key).
2. **`sha256(secret + message)` as a signature** (length extension, §4).
3. **Comparing tags with `equals`** or an early-exit loop instead of `MessageDigest.isEqual`.
4. **Verifying a webhook after parsing and re-serialising the JSON** instead of over the raw bytes.
5. **No timestamp in the signed data,** or a timestamp with no replay store inside the window.
6. **Reusing a GCM IV:** a fixed IV in config, an IV counter that resets on restart, or random IVs past 2^32 messages per key.
7. **ECB mode,** or a fixed IV in CBC, or CBC with no MAC.
8. **Catching `AEADBadTagException` and retrying or logging the plaintext,** instead of treating it as tampering.
9. **No associated data,** so encrypted values can be swapped between rows or users.
10. **One master key encrypting all data directly,** so rotation means re-encrypting everything; or keys in the same database as the data.
11. **`Random`, `Math.random()` or a clock seed for tokens, IDs that must be unguessable, or OTPs.**
12. **`random % n` for codes,** or 32- or 64-bit random IDs where 128 bits are needed.
13. **Benchmarking crypto with too little warm-up** and choosing an algorithm on that basis (§9).
14. **Sharing a `MessageDigest`, `Mac` or `Cipher` between threads** (they hold state).

## 13. Every-corner checklist
> **In one line:** tick these before shipping anything that signs or encrypts.
>
> **Picture:** the security reviewer's clipboard.

- [ ] Checksums only for accidents; SHA-256 for identity of content; HMAC or signatures for authenticity.
- [ ] Every MAC is HMAC-SHA256 (or better), keyed with at least 32 random bytes, compared with `MessageDigest.isEqual`.
- [ ] Webhooks: signature over `timestamp + "." + raw body`; window of a few minutes; a replay store for that window; two secrets during rotation.
- [ ] Encryption is an AEAD (AES-GCM or ChaCha20-Poly1305) with a 128-bit tag; never ECB, never unauthenticated CBC.
- [ ] IVs are unique per key: random 12 bytes from `SecureRandom`, or a persistent counter; message count per key is bounded and keys rotate.
- [ ] Associated data binds the ciphertext to its context (record id, tenant, field name).
- [ ] Envelope encryption: KEK in a KMS, DEK per record or file, KEK id stored with the data, rotation by re-wrapping.
- [ ] A plan for crypto-shredding and for losing a key (what becomes unreadable).
- [ ] Tokens: 32 bytes from `SecureRandom`, Base64url; codes generated without modulo bias; tokens stored hashed, as passwords are.
- [ ] Crypto objects are not shared between threads; keys are never logged.
- [ ] Benchmarks use JMH or a large warm-up; algorithm choice is based on the target CPU.

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **Hash vs HMAC vs encryption?** A hash fingerprints data (no key), an HMAC proves the data came from a key holder and wasn't changed, and encryption hides it. AES-GCM hides it and detects changes.
2. **Why not `sha256(secret + message)`?** Length extension: the tag is SHA-256's internal state, so anyone can append data and compute a valid tag. §4 forged one that the JDK accepted. HMAC's outer hash stops this.
3. **How do you sign a webhook?** HMAC-SHA256 over `timestamp.rawBody`. The receiver checks the time window (such as 5 minutes), compares in constant time, remembers accepted signatures or event ids within the window, and accepts two secrets during rotation.
4. **Why constant-time comparison?** An early-exit compare leaks how many leading bytes are right through timing, so the tag can be guessed one byte at a time (about 8,192 tries instead of 2^256).
5. **What does the GCM tag protect?** The ciphertext, the IV and the associated data. Any change makes decryption throw `AEADBadTagException` (296/296 bit flips in §6).
6. **What happens if you reuse a GCM nonce?** The two messages share a keystream, so XOR-ing the ciphertexts gives the XOR of the plaintexts (§6 recovered a salary). As I know it, reuse also exposes the authentication key, which allows forgeries.
7. **How do you rotate an encryption key cheaply?** Envelope encryption: re-wrap each data key with the new master key. §7 moved 64,000 bytes instead of 10 MB, and every record still opened after the old key was deleted.
8. **What is crypto-shredding?** Deleting data, even in backups, by destroying the only copies of its key.
9. **Why not `java.util.Random` for tokens?** It is a 48-bit LCG. Two outputs gave the full state and 5/5 next values in §8. Use `SecureRandom`.
10. **How long should a random token be?** 128 bits at least, 256 for long-lived secrets. 32 bytes is 43 Base64url characters.
11. **Is MD5 faster than SHA-256?** Not necessarily: on this box SHA-256 ran at about 1.9 GB/s and MD5 at about 0.8 GB/s, thanks to SHA instructions. MD5 is broken for collisions anyway.
12. **How do you encrypt one column so that it is still searchable?** AEAD for the value plus a separate-key HMAC "blind index" for equality lookups. It leaks equality, and range queries need other designs.

## 15. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** the incident channel at 2 a.m.

1. **Attackers replay a "payment succeeded" webhook and get goods twice.** The signature had no timestamp, or nothing remembered accepted deliveries. Sign `t.body`, use a 5-minute window and a replay store keyed by event id, and make the handler idempotent (Day 20).
2. **Webhook signatures fail only for some partners.** The framework parsed and re-serialised the JSON (spacing, key order, Unicode escapes) before verifying. Verify the raw bytes.
3. **A security scan says "timing attack on API key check".** The code uses `apiKey.equals(given)`. Store a hash of the key, look it up by an id prefix, and compare with `MessageDigest.isEqual`.
4. **After a deploy, some encrypted values decrypt to garbage or throw `AEADBadTagException`.** The IV is derived from a counter that reset on restart, so IVs were reused, or a wrong key version was used. Move to random 12-byte IVs stored with the data and a key id per row. Rotate the affected key, because IV reuse may have exposed it.
5. **Compliance asks for yearly key rotation on 4 TB of encrypted files.** Use envelope encryption: rotate the KEK in the KMS and re-wrap the DEKs, gigabytes less work than re-encrypting the files.
6. **A user exercises "right to erasure", but their data is in 30 days of backups.** Give each user a data key, so deleting the key makes their backup data unreadable. Document it in the retention policy.
7. **Password-reset links are being guessed.** The tokens came from `Random` seeded with the time, or were 6 digits with no rate limit. Use 32 `SecureRandom` bytes, store only their hash, expire them in 15–60 minutes, and allow one use.
8. **A team picked ChaCha20 because "it benchmarked faster than AES".** The benchmark had almost no warm-up (as in §9). Re-run with JMH on the production CPU; with AES-NI, AES-GCM is usually faster.

## 16. Practice tasks and quick revision
> **In one line:** do the practice set, then keep this card.
>
> **Picture:** the card in the security reviewer's wallet.

**Practice:** [Day 43 practice problems](day-43-practice-problems.md): 12 problems that implement these ideas by hand and check them against Python: CRC32 bit by bit, SHA-256 padding, HMAC from a hash, a webhook verifier, constant-time comparison, Base64url, a GCM-style counter keystream with IV reuse, PKCS#7 padding, largest-collision-free ID length, rejection sampling without modulo bias, LCG state recovery, and key-rotation bookkeeping.

**Quick revision:**
- Checksum = accidents; hash = identity; HMAC = authenticity; AEAD = secrecy + integrity.
- Never `hash(secret + msg)`; HMAC. Compare with `MessageDigest.isEqual`.
- Webhooks: sign `t.rawBody`, 5-minute window, replay store, two secrets while rotating.
- AES-GCM: unique 12-byte IV per key, AAD for context, a bad tag means tampering.
- Envelope encryption: DEK per record, KEK in a KMS, rotate by re-wrapping, shred by deleting the DEK.
- `SecureRandom` for anything secret; 32 bytes Base64url; no `% n`.
- Measure with warm-up; SHA-256 and AES-GCM are fast on modern CPUs.
