# Backend Day 130: How `java.util.UUID` Works Inside (two `long`s and nothing else; `randomUUID` = 16 `SecureRandom` bytes with 6 bits forced, so 122 are random; `nameUUIDFromBytes` = MD5 with **no namespace**; `toString` written right to left into a 36-byte buffer; a `fromString` with a fast strict path and a **lenient** fallback that accepts `1-2-3-4-5`, a `+` sign, a Tamil digit, and silently cuts a too-long group; a `hashCode` that is 0 for every `UUID(x, x)`; and a **signed** `compareTo` that disagrees with text order and with your database)

**Goal:**
- Know how `UUID` works inside on JDK 21, with a simple equivalent and its cost: the two fields, the byte constructor, `randomUUID`, `nameUUIDFromBytes`, `toString` (`Long.fastUUID`), `fromString` (the fast path with the `NIBBLES` table, then `fromString1`), `version`, `variant` (a branch-free formula), `timestamp`/`clockSequence`/`node`, `hashCode`, `equals`, `compareTo`.
- Know the corners, each shown on the installed JDK: what `fromString` accepts that it shouldn't, why `nameUUIDFromBytes` is not RFC version 3 unless **you** add the namespace, why sorting `UUID`s in Java gives a different order than sorting their text, why `UUID(x, x)` always hashes to 0, and how to build a time-ordered version 7 by hand (JDK 21 has no factory for it, from memory).
- Ready for: "What is inside a UUID?", "How random is randomUUID, and can two collide?", "Is UUID.fromString a validator?", "Why are random UUIDs bad primary keys, and what is UUID v7?", "What does nameUUIDFromBytes do?", "Why does my UUID order differ from Postgres?".

**Run:** `javac UuidLab.java && java UuidLab` on JDK 21 (about 2 s). `java UuidTimed.java` (about 2 s) gives the timings in Section 4.

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read `java/util/UUID.java`, `Long.fastUUID` with `Long.formatUnsignedLong0`, and `Integer.digits` from the OpenJDK **jdk21u** repository on GitHub. Section 1 quotes them (comments removed). Because that is not byte for byte the installed JDK, **every rule was checked against the installed JDK**: my rebuild `MyUuid`, written from the source, was compared with the real `UUID` on 20,000 random cases of each of four kinds (the seven facts of a `UUID`, `compareTo`, `fromString` with its exception class and message, `nameUUIDFromBytes`): **0 of 80,000 differ**.
- **11 planted bugs** in the rebuild must each make a comparison differ; all 11 did.
- `UuidLab` printed the same output on 6 runs (md5 `a12a3358`), and the pasted output is a 7th. The `randomUUID` part prints only facts that hold for any run (all version 4, all distinct, every free bit between 48% and 52%), so it doesn't change. `UuidTimed`'s numbers vary; Section 4 shows 3 runs.
- **Checked by a separate program:** `java UuidLab FILE` dumps 5,000 cases of each kind with the JDK's answers; `xcheck.py` (Python 3) recomputes them with Python's own `uuid` module (string form, variant, the version 1 fields, `uuid3`), `hashlib.md5`, and a model of `fromString` written from the rules in Section 1.5. **0 of 20,002 differ** on the first run; a test of the test (100 answers changed in a copy) finds exactly 100.
- **From memory, not checked on the box:** the RFC numbers (RFC 4122 from 2005, replaced by RFC 9562 in 2024, which added versions 6, 7 and 8), that JDK 21 has no version 7 factory, and the database orderings in Section 5.
- **What I changed after a run, disclosed:**
  - My first tour example, `new UUID(0x123456789abcdef0L, 0xfedcba9876543210L)`, happened to have a hash of **0** (its two halves XOR to a value whose two 32-bit halves are equal), which made the hash line confusing; I used the standard-looking `123e4567-e89b-12d3-a456-426614174000` instead.
  - **The planted bug `LENIENT_NO_MASK` (no masks on the lenient path) was not caught on my first run:** my random "longer group" texts were always longer than 36 characters, so they never reached the masks. I changed the generator to cut the other groups short at the same time; now it is caught (52 of 8,000). That is a weakness of the first test, not of the code.

**What you'll be able to do after this:**
- Explain a UUID as 128 bits with 4 version bits and 2–3 variant bits, and read the version from the text (the first digit of the third group).
- Use `UUID` safely: validate text yourself, add the namespace for version 3, sort with the right comparator, and pick v7 for database keys.

---

## 1. Simple explanation
**In one line:** a `UUID` is two `long`s; every method is bit shifting on them, except `randomUUID` (which asks `SecureRandom`) and `nameUUIDFromBytes` (which asks MD5).

**Real-life analogy:** a 128-digit (binary) roll number printed on an exam hall ticket. A few digits say **what kind** of number it is (the version, the variant); the rest are either random (v4), a fingerprint of a name (v3), or a timestamp (v1, v7). Printing it on the ticket is `toString`; reading it from a form is `fromString`, and the clerk who reads forms is **generous**: he accepts a lot of things that aren't really roll numbers.

### 1.1 The fields
```java
public final class UUID implements java.io.Serializable, Comparable<UUID> {
    private final long mostSigBits;    // bits 127..64: time_low (32), time_mid (16), version (4) + time_hi (12)
    private final long leastSigBits;   // bits 63..0:   variant (2-3) + clock_seq, node (48)
```
- **Immutable and final:** two `final long`s, no setters, no subclasses. Thread-safe to share.
- **Memory:** 12-byte header + 2 × 8 = 28, padded to **32 bytes** per object (from memory of the usual 64-bit layout, not measured today). As text it is a 36-character `String`: about 40 bytes of array plus 24 of `String`. Storing the two `long`s (or 16 bytes in a database `uuid` column) is about 4× smaller than storing text.
- **The layout:** `xxxxxxxx-xxxx-Mxxx-Nxxx-xxxxxxxxxxxx`. **M** (the 13th hex digit) is the version; the top bits of **N** are the variant (8, 9, a or b for the normal IETF variant).

### 1.2 `randomUUID` and the byte constructor
```java
private static class Holder { static final SecureRandom numberGenerator = new SecureRandom(); }

public static UUID randomUUID() {
    SecureRandom ng = Holder.numberGenerator;
    byte[] randomBytes = new byte[16];
    ng.nextBytes(randomBytes);
    randomBytes[6]  &= 0x0f;  /* clear version        */
    randomBytes[6]  |= 0x40;  /* set to version 4     */
    randomBytes[8]  &= 0x3f;  /* clear variant        */
    randomBytes[8]  |= (byte) 0x80;  /* set to IETF variant  */
    return new UUID(randomBytes);
}
private UUID(byte[] data) {
    long msb = 0, lsb = 0;
    for (int i=0; i<8; i++)  msb = (msb << 8) | (data[i] & 0xff);
    for (int i=8; i<16; i++) lsb = (lsb << 8) | (data[i] & 0xff);
    this.mostSigBits = msb; this.leastSigBits = lsb;
}
```
- **`Holder`** is the "lazy holder" idiom: the `SecureRandom` is created the first time `randomUUID` runs (class initialisation is lazy and thread-safe), so programs that never call it never pay for it.
- **`SecureRandom`, not `Random`:** unpredictable bytes from the operating system's generator (from memory: on Linux the default is backed by `/dev/urandom`-style sources). `java.util.Random` ([Backend Day 119](day-119-how-java-util-random-works-inside.md)) has only 48 bits of state and can be predicted from a few outputs; never use it for ids that must not be guessed.
- **Six bits are forced:** byte 6's high 4 bits become `0100` (version 4), byte 8's high 2 bits become `10` (the IETF variant). **122 bits stay random.** The lab checked 100,000 of them: exactly 6 bit positions never change and the other 122 are set in 48–52% of UUIDs.
- **`& 0xff`** in the byte constructor: a Java `byte` is signed, so `(byte) 0x9c` is −100; without the mask, `msb << 8 | data[i]` would smear 1 bits over everything above (the planted bug `BYTES_SIGN_EXTEND` fails all 2,000 name checks).
- **Can two collide?** With 122 random bits, the chance that n UUIDs contain a repeat is about n² / 2¹²³ (the birthday bound). For 1 billion UUIDs that is about 10¹⁸ / 10³⁷ ≈ 10⁻¹⁹: zero for practical purposes, **if** the random source is good. Collisions in real systems come from bad sources (cloned VMs, a seeded `Random`), not from the maths. Practice Problem 8 computes it.

### 1.3 `nameUUIDFromBytes`: MD5, version 3, and the missing namespace
```java
public static UUID nameUUIDFromBytes(byte[] name) {
    MessageDigest md = MessageDigest.getInstance("MD5");     // (the try/catch for NoSuchAlgorithmException removed)
    byte[] md5Bytes = md.digest(name);
    md5Bytes[6]  &= 0x0f;  md5Bytes[6]  |= 0x30;             // version 3
    md5Bytes[8]  &= 0x3f;  md5Bytes[8]  |= (byte) 0x80;      // IETF variant
    return new UUID(md5Bytes);
}
```
- **Same name, same UUID, everywhere:** `"hello"` always gives `5d41402a-bc4b-3a76-b971-9d911017c592`. It is the MD5 of "hello" (`5d41402abc4b2a76…`) with digit 13 changed from `2` to `3` and the variant bits set.
- **The trap:** RFC version 3 hashes **namespace bytes + name**. Java hashes only what you pass. To get the standard `uuid3(NAMESPACE_DNS, "example.com")`, put the 16 namespace bytes in front yourself (the lab does, and gets `9073926b-929f-31c2-abc9-fad77ae3e8eb`, the same as Python's `uuid.uuid3`).
- **MD5 is broken for security** (collisions can be made on purpose; from memory). A version 3 UUID is a stable id, not a secret and not a signature. There is no version 5 (SHA-1) factory in the JDK; build it the same way with `MessageDigest.getInstance("SHA-1")`, taking the first 16 bytes and setting `0x50` (SHA-256 inside is [Backend Day 106](day-106-how-sha-256-and-hmac-work-inside.md)).

### 1.4 `toString`: `Long.fastUUID`
```java
public String toString() { return jla.fastUUID(leastSigBits, mostSigBits); }   // jla = SharedSecrets.getJavaLangAccess(): a back door into java.lang

static String fastUUID(long lsb, long msb) {                      // in java.lang.Long (the COMPACT_STRINGS branch)
    byte[] buf = new byte[36];
    formatUnsignedLong0(lsb,        4, buf, 24, 12);
    formatUnsignedLong0(lsb >>> 48, 4, buf, 19, 4);
    formatUnsignedLong0(msb,        4, buf, 14, 4);
    formatUnsignedLong0(msb >>> 16, 4, buf, 9,  4);
    formatUnsignedLong0(msb >>> 32, 4, buf, 0,  8);
    buf[23] = '-'; buf[18] = '-'; buf[13] = '-'; buf[8]  = '-';
    return new String(buf, LATIN1);                                // no copy: the String takes the array
}
private static void formatUnsignedLong0(long val, int shift, byte[] buf, int offset, int len) {
    int charPos = offset + len; int radix = 1 << shift; int mask = radix - 1;
    do { buf[--charPos] = (byte)Integer.digits[((int) val) & mask]; val >>>= shift; } while (charPos > offset);
}
```
- **Right to left:** each group is filled from its last character, 4 bits at a time, for exactly `len` characters. So leading zeros are **always** written (`00000001-…`), and bits beyond the group are simply never looked at (`lsb` for the last 12 digits takes only its low 48 bits).
- **Lowercase:** `Integer.digits` is `0-9a-z`. `toString` is always lowercase; `fromString` accepts both, so `UUID.fromString(s).toString().equals(s)` is **false** for uppercase input. Compare `UUID` objects, not strings.
- **Why it is fast:** one 36-byte array, no `StringBuilder`, no `String.format`, and the `String` is built around the array without copying (that needs `java.lang` internals, hence the `jla` back door). `HexFormat` ([Backend Day 126](day-126-how-java-util-hexformat-works-inside.md)) is the public tool for the same job.
- **Cost:** O(1): 32 table lookups. About 35 ns in Section 4.

### 1.5 `fromString`: a strict fast path, then a lenient one
```java
public static UUID fromString(String name) {
    if (name.length() == 36) {
        char ch1 = name.charAt(8), ch2 = name.charAt(13), ch3 = name.charAt(18), ch4 = name.charAt(23);
        if (ch1 == '-' && ch2 == '-' && ch3 == '-' && ch4 == '-') {
            long msb1 = parse4Nibbles(name, 0),  msb2 = parse4Nibbles(name, 4),  msb3 = parse4Nibbles(name, 9),  msb4 = parse4Nibbles(name, 14);
            long lsb1 = parse4Nibbles(name, 19), lsb2 = parse4Nibbles(name, 24), lsb3 = parse4Nibbles(name, 28), lsb4 = parse4Nibbles(name, 32);
            if ((msb1 | msb2 | msb3 | msb4 | lsb1 | lsb2 | lsb3 | lsb4) >= 0) {
                return new UUID(msb1 << 48 | msb2 << 32 | msb3 << 16 | msb4, lsb1 << 48 | lsb2 << 32 | lsb3 << 16 | lsb4);
            }
        }
    }
    return fromString1(name);
}
private static long parse4Nibbles(String name, int pos) {
    byte[] ns = NIBBLES;                                          // 256 entries: 0-15 for 0-9 a-f A-F, -1 for everything else
    char ch1 = name.charAt(pos), ch2 = name.charAt(pos + 1), ch3 = name.charAt(pos + 2), ch4 = name.charAt(pos + 3);
    return (ch1 | ch2 | ch3 | ch4) > 0xff ? -1 : ns[ch1] << 12 | ns[ch2] << 8 | ns[ch3] << 4 | ns[ch4];
}
```
- **The fast path:** exactly 36 characters, dashes at 8, 13, 18, 23, and 8 groups of 4 hex digits read with a 256-entry table. A non-hex character has the table value −1, and `-1 << 12 | …` is negative, so **one** test `(all eight ORed) >= 0` checks every digit at once.
- **`(ch1 | ch2 | ch3 | ch4) > 0xff`:** one OR tests whether any of the four characters is outside the table. Without it, a character like `௩` (U+0BE9) would index past the 256-entry array (the planted bug `NO_LATIN1_GUARD` crashes with `ArrayIndexOutOfBoundsException`).
- **If anything fails, it doesn't throw:** it falls through to the lenient path.

```java
private static UUID fromString1(String name) {
    int len = name.length();
    if (len > 36) throw new IllegalArgumentException("UUID string too large");
    int dash1 = name.indexOf('-'), dash2 = name.indexOf('-', dash1 + 1), dash3 = name.indexOf('-', dash2 + 1),
        dash4 = name.indexOf('-', dash3 + 1), dash5 = name.indexOf('-', dash4 + 1);
    if (dash4 < 0 || dash5 >= 0) throw new IllegalArgumentException("Invalid UUID string: " + name);
    long mostSigBits = Long.parseLong(name, 0, dash1, 16) & 0xffffffffL;
    mostSigBits <<= 16; mostSigBits |= Long.parseLong(name, dash1 + 1, dash2, 16) & 0xffffL;
    mostSigBits <<= 16; mostSigBits |= Long.parseLong(name, dash2 + 1, dash3, 16) & 0xffffL;
    long leastSigBits = Long.parseLong(name, dash3 + 1, dash4, 16) & 0xffffL;
    leastSigBits <<= 48; leastSigBits |= Long.parseLong(name, dash4 + 1, len, 16) & 0xffffffffffffL;
    return new UUID(mostSigBits, leastSigBits);
}
```
- **Exactly 4 dashes, anywhere:** `indexOf` finds them; the groups can be any length from 1 up.
- **Each group goes through `Long.parseLong(…, 16)`** ([Backend Day 103](day-103-how-integer-parseint-and-tostring-work-inside.md)), which accepts a leading `+` (or `-`), and any character `Character.digit(c, 16)` accepts: **Unicode decimal digits** (Arabic-Indic, Devanagari, **Tamil** `௩` = 3) and fullwidth `Ａ`–`Ｆ`.
- **Then a mask:** `& 0xffffffffL` keeps only the low 8 hex digits of the first group. A group that is too long is **silently cut**: `123456789-0-0-0-0` becomes `23456789-0000-…`. No error.
- **So `fromString` is a parser, not a validator.** The lab's table (Section 3) shows 5 surprising inputs it accepts. If the text comes from a user or another system, check it first with a strict rule: `[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-…` (or, faster, length 36 + dashes + ASCII hex), and only then call `fromString`.
- **Errors:** more than 36 characters → `UUID string too large` (so `{…}` with braces too); not exactly 4 dashes → `Invalid UUID string: …`; an empty group or a non-digit → `NumberFormatException` (a subclass of `IllegalArgumentException`, so one `catch (IllegalArgumentException e)` handles all three).

### 1.6 `version`, `variant`, and the version 1 fields
```java
public int version() { return (int)((mostSigBits >> 12) & 0x0f); }
public int variant() { return (int) ((leastSigBits >>> (64 - (leastSigBits >>> 62))) & (leastSigBits >> 63)); }
public long timestamp() { if (version() != 1) throw new UnsupportedOperationException("Not a time-based UUID");
    return (mostSigBits & 0x0FFFL) << 48 | ((mostSigBits >> 16) & 0x0FFFFL) << 32 | mostSigBits >>> 32; }
public int clockSequence() { /* version 1 only */ return (int)((leastSigBits & 0x3FFF000000000000L) >>> 48); }
public long node()         { /* version 1 only */ return leastSigBits & 0x0000FFFFFFFFFFFFL; }
```
- **`version`:** bits 12–15 of `msb`: the 13th hex digit of the text. It works on any 128 bits, so `new UUID(0x123456789abcdef0L, …)` reports version **13**, which doesn't exist. A version is a claim, not a check.
- **The `variant` formula, step by step:** let `t = lsb >>> 62` (the top 2 bits, 0–3).
  - Top bit 0 (t = 0 or 1): `lsb >> 63` is 0, so the result is **0**.
  - Top bits `10` (t = 2): shift by 64 − 2 = 62, giving `10` = **2**; `lsb >> 63` is all ones, so the AND keeps it.
  - Top bits `11` (t = 3): shift by 61, giving the top 3 bits `110` = **6** or `111` = **7**.
  - (A shift by 64 or 63 is fine: Java uses only the low 6 bits of a shift count, so `>>> 64` is `>>> 0`.) The lab checked all 8 patterns with 1,000 random lower bits each.
- **Version 1 fields:** the 60-bit timestamp is stored in three pieces (low 32 at the front of the text!), so the text of a version 1 UUID does **not** sort by time. That is the main reason versions 6 and 7 exist.

### 1.7 `hashCode`, `equals`, `compareTo`
```java
public int hashCode() { return Long.hashCode(mostSigBits ^ leastSigBits); }           // (int) (x ^ (x >>> 32))
public boolean equals(Object obj) {
    if ((null == obj) || (obj.getClass() != UUID.class)) return false;
    UUID id = (UUID)obj; return (mostSigBits == id.mostSigBits && leastSigBits == id.leastSigBits);
}
public int compareTo(UUID val) {
    int mostSigBits = Long.compare(this.mostSigBits, val.mostSigBits);
    return mostSigBits != 0 ? mostSigBits : Long.compare(this.leastSigBits, val.leastSigBits);
}
```
- **`hashCode` folds 128 bits to 32 with XOR.** Fine for random UUIDs. But `UUID(x, x)` always hashes to **0**, and `UUID(a, b)` and `UUID(b, a)` always collide. Ids made by putting the same counter in both halves would all land in one `HashMap` bucket (a `HashMap` then turns that bucket into a tree, [Backend Day 76](day-76-how-hashmap-works-inside.md), so it degrades to O(log n), not O(n)).
- **`compareTo` is signed.** `Long.compare` treats a `long` whose top bit is 1 as negative, so every UUID whose text starts with `8`–`f` sorts **before** every UUID starting with `0`–`7`. Sorted Java lists, `TreeMap<UUID, …>` and database `ORDER BY` (which compare bytes as unsigned, from memory, in PostgreSQL's `uuid` type) give **different orders**. For random UUIDs the lab found 0 of 10,000 at the same position.
- **Version 7 is safe here:** its first 48 bits are Unix milliseconds, and the top bit stays 0 until about the year 6400 (2⁴⁷ ms, from my own arithmetic), so signed, unsigned and text order all agree with creation order. The lab built 10,000 and checked.

### 1.8 A simple equivalent and its cost
`MyUuid` in Section 3 is the whole class as a 60-line record, written from the source above. Costs:

| Operation | Time | Space |
|---|---|---|
| `new UUID(msb, lsb)`, `equals`, `hashCode`, `compareTo`, `version`, `variant` | O(1) | 32 bytes per object |
| `toString` | O(1): 32 lookups | a 36-byte array + a `String` |
| `fromString` (fast path) | O(1): 32 table lookups | none extra |
| `fromString` (lenient path) | O(length ≤ 36): `indexOf` × 5, `parseLong` × 5 | none extra |
| `randomUUID` | one `SecureRandom.nextBytes(16)`: the slowest call here (about 220 ns) | 16-byte array |
| `nameUUIDFromBytes` | one MD5: O(name length) | 16-byte digest |

## 2. Key definitions
- **UUID (universally unique identifier):** a 128-bit number written as 32 hex digits in groups 8-4-4-4-12.
- **Version:** 4 bits that say how the UUID was made: 1 time + node, 3 MD5 of a name, 4 random, 5 SHA-1 of a name, 7 Unix time + random (from memory: RFC 9562).
- **Variant:** 1–3 bits that say which layout the rest uses. `10` is the IETF one that `UUID` makes.
- **Namespace:** a UUID that is hashed together with a name in versions 3 and 5, so "example.com" as a DNS name and as a URL give different UUIDs.
- **Birthday bound:** among n random values from N possibilities, a repeat appears with probability about n² / (2N).
- **Signed vs unsigned comparison:** whether a `long` with its top bit set counts as negative (signed, `Long.compare`) or as a big positive number (unsigned, `Long.compareUnsigned`).
- **Lenient parser:** one that accepts more than the format allows. The opposite is strict.

## 3. The program: the rebuild, next to the JDK
```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.security.MessageDigest; import java.util.*;
// Backend Day 130: how java.util.UUID works inside. A rebuild (MyUuid) written from the jdk21u source, compared with the installed JDK.
// Run: java UuidLab [dumpFile]
public class UuidLab {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- the rebuild: the same two longs and the same rules ----------
    record MyUuid(long msb, long lsb) {
        static MyUuid fromBytes(byte[] d) { long m = 0, l = 0;                  // big-endian: byte 0 is the top of msb
            for (int i = 0; i < 8; i++) m = (m << 8) | (d[i] & 0xff);
            for (int i = 8; i < 16; i++) l = (l << 8) | (d[i] & 0xff);
            return bug("BYTES_SIGN_EXTEND") ? fromBytesBad(d) : new MyUuid(m, l); }
        static MyUuid fromBytesBad(byte[] d) { long m = 0, l = 0; for (int i = 0; i < 8; i++) m = (m << 8) | d[i]; for (int i = 8; i < 16; i++) l = (l << 8) | d[i]; return new MyUuid(m, l); }
        static MyUuid nameUuid(byte[] name) throws Exception {
            byte[] h = MessageDigest.getInstance("MD5").digest(name);
            h[6] &= 0x0f; h[6] |= bug("NAME_VERSION_5") ? 0x50 : 0x30; h[8] &= 0x3f; h[8] |= (byte) 0x80; return fromBytes(h); }
        int version() { return (int) ((msb >> (bug("VERSION_SHIFT_8") ? 8 : 12)) & 0x0f); }
        int variant() { return bug("VARIANT_TWO_BITS") ? (int) (lsb >>> 62) : (int) ((lsb >>> (64 - (lsb >>> 62))) & (lsb >> 63)); }
        long timestamp() { v1(); return (msb & 0x0FFFL) << 48 | ((msb >> 16) & 0x0FFFFL) << 32 | msb >>> 32; }
        int clockSequence() { v1(); return (int) ((lsb & 0x3FFF000000000000L) >>> 48); }
        long node() { v1(); return lsb & 0x0000FFFFFFFFFFFFL; }
        void v1() { if (version() != 1) throw new UnsupportedOperationException("Not a time-based UUID"); }
        public int hashCode() { return bug("HASH_PLUS") ? Long.hashCode(msb + lsb) : Long.hashCode(msb ^ lsb); }
        int compareTo(MyUuid o) { int c = bug("COMPARE_UNSIGNED") ? Long.compareUnsigned(msb, o.msb) : Long.compare(msb, o.msb);
            return c != 0 ? c : bug("COMPARE_UNSIGNED") ? Long.compareUnsigned(lsb, o.lsb) : Long.compare(lsb, o.lsb); }
        public String toString() {                                           // Long.fastUUID: fill a 36-byte buffer from the right of each group
            byte[] b = new byte[36];
            hex(lsb, b, 24, 12); hex(lsb >>> 48, b, 19, 4); hex(msb, b, 14, 4); hex(msb >>> 16, b, 9, 4); hex(msb >>> 32, b, 0, 8);
            b[8] = b[13] = b[18] = b[23] = '-';
            String s = new String(b, StandardCharsets.ISO_8859_1);
            if (bug("TOSTRING_UPPER")) return s.toUpperCase(Locale.ROOT);
            if (bug("TOSTRING_NO_PAD")) return Long.toHexString(msb >>> 32) + "-" + Long.toHexString((msb >>> 16) & 0xffff) + "-" + Long.toHexString(msb & 0xffff) + "-" + Long.toHexString(lsb >>> 48) + "-" + Long.toHexString(lsb & 0xffffffffffffL);
            return s;
        }
        static void hex(long v, byte[] b, int off, int len) { int p = off + len; do { b[--p] = (byte) "0123456789abcdef".charAt((int) v & 15); v >>>= 4; } while (p > off); }

        static final byte[] NIB = new byte[256];
        static { Arrays.fill(NIB, (byte) -1); for (int i = 0; i < 16; i++) { NIB["0123456789abcdef".charAt(i)] = (byte) i; NIB["0123456789ABCDEF".charAt(i)] = (byte) i; } }
        static long four(String s, int p) { char a = s.charAt(p), b = s.charAt(p + 1), c = s.charAt(p + 2), d = s.charAt(p + 3);
            if (!bug("NO_LATIN1_GUARD") && (a | b | c | d) > 0xff) return -1;    // one OR tests all four: any char above 0xff gives a big value
            return NIB[a] << 12 | NIB[b] << 8 | NIB[c] << 4 | NIB[d]; }        // a -1 nibble makes the whole int negative
        static MyUuid parse(String s) {
            if (s.length() == 36 && s.charAt(8) == '-' && s.charAt(13) == '-' && s.charAt(18) == '-' && s.charAt(23) == '-') {
                long m1 = four(s, 0), m2 = four(s, 4), m3 = four(s, 9), m4 = four(s, 14), l1 = four(s, 19), l2 = four(s, 24), l3 = four(s, 28), l4 = four(s, 32);
                if ((m1 | m2 | m3 | m4 | l1 | l2 | l3 | l4) >= 0) return new MyUuid(m1 << 48 | m2 << 32 | m3 << 16 | m4, l1 << 48 | l2 << 32 | l3 << 16 | l4);
            }
            if (bug("STRICT_ONLY")) throw new IllegalArgumentException("Invalid UUID string: " + s);
            int len = s.length(); if (len > 36) throw new IllegalArgumentException("UUID string too large");
            int d1 = s.indexOf('-'), d2 = s.indexOf('-', d1 + 1), d3 = s.indexOf('-', d2 + 1), d4 = s.indexOf('-', d3 + 1), d5 = s.indexOf('-', d4 + 1);
            if (d4 < 0 || d5 >= 0) throw new IllegalArgumentException("Invalid UUID string: " + s);
            boolean mask = !bug("LENIENT_NO_MASK");
            long m = Long.parseLong(s, 0, d1, 16) & (mask ? 0xffffffffL : -1L); m <<= 16;
            m |= Long.parseLong(s, d1 + 1, d2, 16) & (mask ? 0xffffL : -1L); m <<= 16;
            m |= Long.parseLong(s, d2 + 1, d3, 16) & (mask ? 0xffffL : -1L);
            long l = Long.parseLong(s, d3 + 1, d4, 16) & (mask ? 0xffffL : -1L); l <<= 48;
            l |= Long.parseLong(s, d4 + 1, len, 16) & (mask ? 0xffffffffffffL : -1L);
            return new MyUuid(m, l);
        }
    }

    // ---------- answers as text, so the JDK and the rebuild can be compared line by line ----------
    static String jdkParse(String s) { try { UUID u = UUID.fromString(s); return u.getMostSignificantBits() + " " + u.getLeastSignificantBits(); } catch (RuntimeException e) { return err(e); } }
    static String myParse(String s) { try { MyUuid u = MyUuid.parse(s); return u.msb() + " " + u.lsb(); } catch (RuntimeException e) { return err(e); } }
    static String err(RuntimeException e) { return e.getClass().getSimpleName() + (e instanceof NumberFormatException ? "" : ": " + e.getMessage()); }
    static String v1(java.util.function.LongSupplier f) { try { return Long.toString(f.getAsLong()); } catch (RuntimeException e) { return err(e); } }
    static String jdkFacts(long m, long l) { UUID u = new UUID(m, l); return u + " " + u.version() + " " + u.variant() + " " + u.hashCode() + " " + v1(u::timestamp) + " " + v1(u::clockSequence) + " " + v1(u::node); }
    static String myFacts(long m, long l) { MyUuid u = new MyUuid(m, l); return u + " " + u.version() + " " + u.variant() + " " + u.hashCode() + " " + v1(u::timestamp) + " " + v1(u::clockSequence) + " " + v1(u::node); }

    // ---------- random inputs ----------
    static final long[] SPECIAL = {0, -1, Long.MIN_VALUE, Long.MAX_VALUE, 0x1000L, 0x8000000000000000L | 0x3fffffffffffffffL, 0x4000000000000000L, 0xC000000000000000L, 0xE000000000000000L};
    static long word(Random r) { int k = r.nextInt(10); return k < 2 ? SPECIAL[r.nextInt(SPECIAL.length)] : k < 4 ? (r.nextLong() & ~0xF000L) | ((long) r.nextInt(16) << 12) : r.nextLong(); }
    static final String WEIRD = "gG+-xz {}é٣३௩Ａｆ:";                       // non-hex letters, signs, braces, é, Arabic/Devanagari/Tamil digit three, fullwidth A and f
    static String text(Random r) {
        String s = new UUID(word(r), word(r)).toString(); StringBuilder b = new StringBuilder(s);
        switch (r.nextInt(9)) {
            case 0: return s;
            case 1: return s.toUpperCase(Locale.ROOT);
            case 2: { int i = r.nextInt(36); b.setCharAt(i, WEIRD.charAt(r.nextInt(WEIRD.length()))); return b.toString(); }
            case 3: { String[] g = s.split("-"); StringJoiner j = new StringJoiner("-"); for (String x : g) j.add(x.substring(r.nextInt(x.length()))); return j.toString(); }  // groups cut short from the left
            case 4: { String[] g = s.split("-"); int i = r.nextInt(5);                                   // one group made longer, the others cut short
                      for (int j = 0; j < 5; j++) if (j != i) g[j] = g[j].substring(r.nextInt(g[j].length()));
                      g[i] = "1234567890abcdef".substring(0, 1 + r.nextInt(16)) + g[i]; return String.join("-", g); }
            case 5: b.deleteCharAt(new int[] {8, 13, 18, 23}[r.nextInt(4)]); return b.toString();
            case 6: b.insert(r.nextInt(37), '-'); return b.toString();
            case 7: return s.replace("-", "");
            default: { String[] g = s.split("-"); int i = r.nextInt(5); g[i] = "+" + g[i].substring(1); return String.join("-", g); }
        }
    }

    // the check every planted bug must fail
    static long quick(int n) throws Exception {
        long bad = 0; Random r = new Random(130);
        for (int i = 0; i < n; i++) {
            long m = word(r), l = word(r), m2 = r.nextInt(4) == 0 ? m : word(r), l2 = word(r);
            if (!myFacts(m, l).equals(jdkFacts(m, l))) bad++;
            if (Integer.signum(new MyUuid(m, l).compareTo(new MyUuid(m2, l2))) != Integer.signum(new UUID(m, l).compareTo(new UUID(m2, l2)))) bad++;
            String t = text(r); if (!myParse(t).equals(jdkParse(t))) bad++;
            byte[] name = new byte[r.nextInt(40)]; r.nextBytes(name);
            UUID a = UUID.nameUUIDFromBytes(name); MyUuid b = MyUuid.nameUuid(name);
            if (a.getMostSignificantBits() != b.msb() || a.getLeastSignificantBits() != b.lsb()) bad++;
        }
        return bad;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. The tour, on the installed JDK ==");
        UUID f = new UUID(0x123e4567e89b12d3L, 0xa456426614174000L);
        System.out.println("  new UUID(0x123e4567e89b12d3L, 0xa456426614174000L) = " + f + "  version " + f.version() + ", variant " + f.variant() + ", hashCode " + f.hashCode());
        System.out.println("  hashCode by hand: (int) (x ^ (x >>> 32)) with x = msb ^ lsb = " + (int) ((0x123e4567e89b12d3L ^ 0xa456426614174000L) ^ ((0x123e4567e89b12d3L ^ 0xa456426614174000L) >>> 32)));

        int n = 100_000; Set<UUID> seen = new HashSet<>(); int[] ones = new int[128]; boolean fixed = true;
        for (int i = 0; i < n; i++) { UUID u = UUID.randomUUID(); seen.add(u); fixed &= u.version() == 4 && u.variant() == 2;
            for (int k = 0; k < 64; k++) { if ((u.getMostSignificantBits() >>> (63 - k) & 1) == 1) ones[k]++; if ((u.getLeastSignificantBits() >>> (63 - k) & 1) == 1) ones[64 + k]++; } }
        int fixedBits = 0, fair = 0;
        for (int k = 0; k < 128; k++) { double p = ones[k] / (double) n; if (p == 0 || p == 1) fixedBits++; else if (p > 0.48 && p < 0.52) fair++; }
        System.out.printf("  randomUUID x %,d: all version 4 and variant 2: %b; distinct: %,d; bits always the same: %d (4 version + 2 variant); bits set in 48-52%% of them: %d%n", n, fixed, seen.size(), fixedBits, fair);

        byte[] hello = "hello".getBytes(StandardCharsets.UTF_8); UUID h = UUID.nameUUIDFromBytes(hello);
        System.out.println("  nameUUIDFromBytes(\"hello\") = " + h + "  version " + h.version() + "; MD5 of \"hello\" = " + HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(hello)));
        UUID dns = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8"); ByteArrayOutputStream bo = new ByteArrayOutputStream();
        for (long w : new long[] {dns.getMostSignificantBits(), dns.getLeastSignificantBits()}) for (int k = 56; k >= 0; k -= 8) bo.write((int) (w >>> k));
        bo.write("example.com".getBytes(StandardCharsets.UTF_8));
        System.out.println("  with the DNS namespace bytes put in front by hand, \"example.com\" -> " + UUID.nameUUIDFromBytes(bo.toByteArray()) + " (xcheck.py compares it with Python's uuid3)");

        System.out.println("\n  fromString, strict and lenient:");
        String[] rows = {"123e4567-e89b-12d3-a456-426614174000", "123E4567-E89B-12D3-A456-426614174000", "1-2-3-4-5", "123456789-0-0-0-0", "0-0-0-0-1234567890abcdef",
                "+23e4567-e89b-12d3-a456-426614174000", "123e4567-e89b-12d3-a456-42661417400\u0be9", "123e4567-e89b-12d3-a456-4266141740000", "123e4567e89b12d3a456426614174000",
                "{123e4567-e89b-12d3-a456-426614174000}", "-1-2-3-4", "1-2-3-4-", "123e4567-e89b-12d3-a456-42661417400g", ""};
        for (String s : rows) { String j = jdkParse(s); System.out.printf("  %-40s -> %s%n", "\"" + s + "\"", j.contains(" ") && !j.contains(":") ? new UUID(Long.parseLong(j.split(" ")[0]), Long.parseLong(j.split(" ")[1])).toString() : j); }

        System.out.println("\n  variant() for each top-3-bit pattern of lsb (formula vs the table in the source comment):");
        StringBuilder vb = new StringBuilder("  "); Random r0 = new Random(7); boolean vok = true;
        for (int top = 0; top < 8; top++) { int want = top < 4 ? 0 : top < 6 ? 2 : top; 
            for (int k = 0; k < 1000; k++) { long l = ((long) top << 61) | (r0.nextLong() >>> 3); vok &= new UUID(0, l).variant() == want; }
            vb.append(String.format("%3s->%d ", Integer.toBinaryString(8 | top).substring(1), new UUID(0, (long) top << 61).variant())); }
        System.out.println(vb + " (1,000 random lower bits each agree: " + vok + ")");

        Random r1 = new Random(13); List<UUID> list = new ArrayList<>(); for (int i = 0; i < 10_000; i++) list.add(new UUID(r1.nextLong(), r1.nextLong()));
        List<UUID> byCompare = new ArrayList<>(list), byText = new ArrayList<>(list); Collections.sort(byCompare); byText.sort(Comparator.comparing(UUID::toString));
        int same = 0; for (int i = 0; i < list.size(); i++) if (byCompare.get(i).equals(byText.get(i))) same++;
        System.out.println("\n  10,000 random UUIDs sorted by compareTo vs by toString: same position for " + same + "; compareTo's first: " + byCompare.get(0).toString().substring(0, 8) + "..., text order's first: " + byText.get(0).toString().substring(0, 8) + "...");
        UUID lo = UUID.fromString("7fffffff-ffff-4fff-bfff-ffffffffffff"), hi = UUID.fromString("80000000-0000-4000-8000-000000000000");
        System.out.println("  7fffffff-... compareTo 80000000-... = " + lo.compareTo(hi) + " (signed: 0x8000... is a negative long)");
        System.out.println("  hashCode of new UUID(x, x) for 5 random x: " + Arrays.toString(new int[] {new UUID(5, 5).hashCode(), new UUID(-1, -1).hashCode(), new UUID(123456789, 123456789).hashCode(), new UUID(Long.MIN_VALUE, Long.MIN_VALUE).hashCode(), new UUID(42, 42).hashCode()})
                + "; (a, b) and (b, a) equal: " + (new UUID(1, 2).hashCode() == new UUID(2, 1).hashCode()));
        try { UUID.randomUUID().timestamp(); } catch (UnsupportedOperationException e) { System.out.println("  randomUUID().timestamp(): UnsupportedOperationException: " + e.getMessage()); }
        long ts = 0x1d1e2f3a4b5c6d7L, cs = 0x2abc, node = 0x0a1b2c3d4e5fL;                    // a version 1 UUID built from its three fields
        UUID t1 = new UUID((ts & 0xffffffffL) << 32 | ((ts >>> 32) & 0xffff) << 16 | 0x1000 | (ts >>> 48), 0x8000000000000000L | cs << 48 | node);
        System.out.printf("  version 1 built from timestamp %x, clock %x, node %x: %s -> timestamp %x, clockSequence %x, node %x%n", ts, cs, node, t1, t1.timestamp(), t1.clockSequence(), t1.node());

        System.out.println("\n  a hand-made version 7 (48-bit Unix milliseconds, version 7, a 12-bit counter, variant, 62 random bits):");
        Random r2 = new Random(70); List<UUID> v7 = new ArrayList<>(); long ms = 1_765_000_000_000L; int ctr = 0;
        for (int i = 0; i < 10_000; i++) { if (r2.nextInt(3) == 0) { ms += 1 + r2.nextInt(5); ctr = r2.nextInt(1024); } else ctr++;
            v7.add(new UUID(ms << 16 | 0x7000 | (ctr & 0xfff), 0x8000000000000000L | (r2.nextLong() >>> 2))); }
        List<UUID> s7 = new ArrayList<>(v7); Collections.sort(s7); List<UUID> t7 = new ArrayList<>(v7); t7.sort(Comparator.comparing(UUID::toString));
        System.out.println("  " + v7.get(0) + " ... " + v7.get(9999) + "; creation order = compareTo order: " + s7.equals(v7) + "; = text order: " + t7.equals(v7) + "; version " + v7.get(0).version());

        System.out.println("\n== 2. The rebuild vs the JDK, 20,000 random cases of each kind ==");
        long fails = quick(20_000);
        System.out.println("  facts (toString, version, variant, hashCode, timestamp, clockSequence, node), compareTo, fromString (result or exception and message) and nameUUIDFromBytes: " + fails + " differ of 80,000");
        Random r3 = new Random(130); Map<String, Integer> kinds = new TreeMap<>();
        for (int i = 0; i < 20_000; i++) { word(r3); word(r3); if (r3.nextInt(4) != 0) word(r3); word(r3); String t = text(r3); String j = jdkParse(t);
            kinds.merge(j.contains(":") || j.equals("NumberFormatException") ? j.split(":")[0] : "parsed", 1, Integer::sum); byte[] nm = new byte[r3.nextInt(40)]; r3.nextBytes(nm); }
        System.out.println("  fromString outcomes on those 20,000 texts: " + kinds);

        if (args.length > 0) try (PrintWriter w = new PrintWriter(args[0], StandardCharsets.UTF_8)) {
            Random g = new Random(13013);
            for (int i = 0; i < 5000; i++) { long m = word(g), l = word(g), m2 = g.nextInt(4) == 0 ? m : word(g), l2 = word(g); UUID u = new UUID(m, l);
                w.println("F\t" + m + "\t" + l + "\t" + jdkFacts(m, l)); w.println("C\t" + m + "\t" + l + "\t" + m2 + "\t" + l2 + "\t" + Integer.signum(u.compareTo(new UUID(m2, l2))));
                String t = text(g); w.println("P\t" + t + "\t" + jdkParse(t));
                byte[] nm = new byte[g.nextInt(40)]; g.nextBytes(nm); w.println("N\t" + HexFormat.of().formatHex(nm) + "\t" + UUID.nameUUIDFromBytes(nm)); }
            w.println("D\texample.com\t" + UUID.nameUUIDFromBytes(bo.toByteArray()));
            w.println("T\t" + t1 + "\t" + t1.timestamp() + "\t" + t1.clockSequence() + "\t" + t1.node());
        }

        System.out.println("\n== 3. Planted bugs in the rebuild (each must make at least one comparison differ) ==");
        String[] bugs = {"BYTES_SIGN_EXTEND", "NAME_VERSION_5", "VERSION_SHIFT_8", "VARIANT_TWO_BITS", "HASH_PLUS", "COMPARE_UNSIGNED", "TOSTRING_UPPER", "TOSTRING_NO_PAD", "NO_LATIN1_GUARD", "STRICT_ONLY", "LENIENT_NO_MASK"};
        int caught = 0;
        for (String b : bugs) { BUG = b; long k; try { k = quick(2000); } catch (RuntimeException e) { k = -1; } BUG = "";
            if (k != 0) caught++; System.out.printf("  %-18s differ: %s%n", b, k < 0 ? "the rebuild crashed (counts as caught)" : String.format("%,d", k)); }
        System.out.println("  caught " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
== 1. The tour, on the installed JDK ==
  new UUID(0x123e4567e89b12d3L, 0xa456426614174000L) = 123e4567-e89b-12d3-a456-426614174000  version 1, variant 2, hashCode 1256478162
  hashCode by hand: (int) (x ^ (x >>> 32)) with x = msb ^ lsb = 1256478162
  randomUUID x 100,000: all version 4 and variant 2: true; distinct: 100,000; bits always the same: 6 (4 version + 2 variant); bits set in 48-52% of them: 122
  nameUUIDFromBytes("hello") = 5d41402a-bc4b-3a76-b971-9d911017c592  version 3; MD5 of "hello" = 5d41402abc4b2a76b9719d911017c592
  with the DNS namespace bytes put in front by hand, "example.com" -> 9073926b-929f-31c2-abc9-fad77ae3e8eb (xcheck.py compares it with Python's uuid3)

  fromString, strict and lenient:
  "123e4567-e89b-12d3-a456-426614174000"   -> 123e4567-e89b-12d3-a456-426614174000
  "123E4567-E89B-12D3-A456-426614174000"   -> 123e4567-e89b-12d3-a456-426614174000
  "1-2-3-4-5"                              -> 00000001-0002-0003-0004-000000000005
  "123456789-0-0-0-0"                      -> 23456789-0000-0000-0000-000000000000
  "0-0-0-0-1234567890abcdef"               -> 00000000-0000-0000-0000-567890abcdef
  "+23e4567-e89b-12d3-a456-426614174000"   -> 023e4567-e89b-12d3-a456-426614174000
  "123e4567-e89b-12d3-a456-42661417400௩"   -> 123e4567-e89b-12d3-a456-426614174003
  "123e4567-e89b-12d3-a456-4266141740000"  -> IllegalArgumentException: UUID string too large
  "123e4567e89b12d3a456426614174000"       -> IllegalArgumentException: Invalid UUID string: 123e4567e89b12d3a456426614174000
  "{123e4567-e89b-12d3-a456-426614174000}" -> IllegalArgumentException: UUID string too large
  "-1-2-3-4"                               -> NumberFormatException
  "1-2-3-4-"                               -> NumberFormatException
  "123e4567-e89b-12d3-a456-42661417400g"   -> NumberFormatException
  ""                                       -> IllegalArgumentException: Invalid UUID string: 

  variant() for each top-3-bit pattern of lsb (formula vs the table in the source comment):
  000->0 001->0 010->0 011->0 100->2 101->2 110->6 111->7  (1,000 random lower bits each agree: true)

  10,000 random UUIDs sorted by compareTo vs by toString: same position for 0; compareTo's first: 8012af17..., text order's first: 001113de...
  7fffffff-... compareTo 80000000-... = 1 (signed: 0x8000... is a negative long)
  hashCode of new UUID(x, x) for 5 random x: [0, 0, 0, 0, 0]; (a, b) and (b, a) equal: true
  randomUUID().timestamp(): UnsupportedOperationException: Not a time-based UUID
  version 1 built from timestamp 1d1e2f3a4b5c6d7, clock 2abc, node a1b2c3d4e5f: a4b5c6d7-e2f3-11d1-aabc-0a1b2c3d4e5f -> timestamp 1d1e2f3a4b5c6d7, clockSequence 2abc, node a1b2c3d4e5f

  a hand-made version 7 (48-bit Unix milliseconds, version 7, a 12-bit counter, variant, 62 random bits):
  019af232-b201-71b8-9ea1-2dd391bb2464 ... 019af232-d94a-713a-98b4-fcbcc99df251; creation order = compareTo order: true; = text order: true; version 7

== 2. The rebuild vs the JDK, 20,000 random cases of each kind ==
  facts (toString, version, variant, hashCode, timestamp, clockSequence, node), compareTo, fromString (result or exception and message) and nameUUIDFromBytes: 0 differ of 80,000
  fromString outcomes on those 20,000 texts: {IllegalArgumentException=7875, NumberFormatException=1549, parsed=10576}

== 3. Planted bugs in the rebuild (each must make at least one comparison differ) ==
  BYTES_SIGN_EXTEND  differ: 2,000
  NAME_VERSION_5     differ: 2,000
  VERSION_SHIFT_8    differ: 1,547
  VARIANT_TWO_BITS   differ: 1,010
  HASH_PLUS          differ: 1,688
  COMPARE_UNSIGNED   differ: 995
  TOSTRING_UPPER     differ: 1,984
  TOSTRING_NO_PAD    differ: 879
  NO_LATIN1_GUARD    differ: 46
  STRICT_ONLY        differ: 1,045
  LENIENT_NO_MASK    differ: 52
  caught 11 of 11
```

**What the output shows:**
- **The tour:** the example UUID is version 1, variant 2; its hash by hand equals `hashCode`. 100,000 `randomUUID`s: all version 4, all distinct, 6 fixed bits and 122 fair ones. `nameUUIDFromBytes("hello")` is MD5 with one digit changed. With the namespace in front, it equals RFC version 3.
- **The `fromString` table:** canonical and uppercase parse the same; then 5 surprising acceptances (`1-2-3-4-5`, a too-long first group **silently cut**, a too-long last group cut to 12 digits, a `+` sign, a Tamil digit `௩` read as 3) and 7 failures of 3 kinds, with their exact exceptions.
- **Ordering:** sorting by `compareTo` and by text put **0 of 10,000** at the same position; `7fffffff-…` is "greater" than `80000000-…`.
- **Hashes:** `UUID(x, x)` gives 0 five times out of five.
- **Version 7:** creation order = `compareTo` order = text order.
- **Section 2:** 80,000 comparisons, 0 differ. Of 20,000 random texts, 10,576 parsed, 7,875 were refused by `UUID` itself and 1,549 by `Long.parseLong`.
- **Section 3:** each of the 11 planted bugs is caught. The weak ones are `NO_LATIN1_GUARD` (46: it needs a character above U+00FF in a 36-character text with all four dashes) and `LENIENT_NO_MASK` (52: it needs a too-long group in a text of at most 36 characters).

**The independent check** (`xcheck.py`, run on the dump of `java UuidLab dump.txt`):

```python
# Independent check of UuidLab's dump with Python's uuid and hashlib modules, plus a parser model written from the rules in the lesson.
import sys, uuid, hashlib, unicodedata, random
M64 = (1 << 64) - 1
def s64(x): x &= M64; return x - (1 << 64) if x >> 63 else x
def s32(x): x &= 0xffffffff; return x - (1 << 32) if x >> 31 else x
VAR = {uuid.RESERVED_NCS: 0, uuid.RFC_4122: 2, uuid.RESERVED_MICROSOFT: 6, uuid.RESERVED_FUTURE: 7}
def facts(m, l):
    u = uuid.UUID(int=(m & M64) << 64 | (l & M64)); ver = (m >> 12) & 0xf; x = (m ^ l) & M64
    t = [u.time, u.clock_seq, u.node] if ver == 1 else ['UnsupportedOperationException: Not a time-based UUID'] * 3
    return ' '.join(map(str, [u, ver, VAR[u.variant], s32(x ^ (x >> 32))] + t))
def digit16(c):                                    # what Character.digit(c, 16) gives for the characters the generator uses
    if c in '0123456789abcdefABCDEF': return int(c, 16)
    if '\uff21' <= c <= '\uff26': return ord(c) - 0xff21 + 10   # fullwidth A-F
    if '\uff41' <= c <= '\uff46': return ord(c) - 0xff41 + 10   # fullwidth a-f
    d = unicodedata.decimal(c, None); return d if d is not None else -1
class NFE(Exception): pass
def parse_long(t):                                 # Long.parseLong(t, 16): optional sign, at least one digit, must fit in 64 signed bits
    if not t: raise NFE
    neg = t[0] == '-'; body = t[1:] if t[0] in '+-' else t
    if not body: raise NFE
    v = 0
    for c in body:
        d = digit16(c)
        if d < 0: raise NFE
        v = v * 16 + d
    v = -v if neg else v
    if not -(1 << 63) <= v < (1 << 63): raise NFE
    return v
def parse(s):
    if len(s) == 36 and all(s[i] == '-' for i in (8, 13, 18, 23)) and all(c in '0123456789abcdefABCDEF' for i, c in enumerate(s) if i not in (8, 13, 18, 23)):
        h = int(s.replace('-', ''), 16); return f'{s64(h >> 64)} {s64(h)}'
    if len(s) > 36: return 'IllegalArgumentException: UUID string too large'
    d = []; p = -1
    for _ in range(5): p = s.find('-', p + 1); d.append(p)
    if d[3] < 0 or d[4] >= 0: return 'IllegalArgumentException: Invalid UUID string: ' + s
    try:
        g = [parse_long(s[a:b]) for a, b in ((0, d[0]), (d[0] + 1, d[1]), (d[1] + 1, d[2]), (d[2] + 1, d[3]), (d[3] + 1, len(s)))]
    except NFE: return 'NumberFormatException'
    m = (g[0] & 0xffffffff) << 32 | (g[1] & 0xffff) << 16 | (g[2] & 0xffff); l = (g[3] & 0xffff) << 48 | (g[4] & 0xffffffffffff)
    return f'{s64(m)} {s64(l)}'
def name(hx):
    h = bytearray(hashlib.md5(bytes.fromhex(hx)).digest()); h[6] = h[6] & 0x0f | 0x30; h[8] = h[8] & 0x3f | 0x80; return str(uuid.UUID(bytes=bytes(h)))
def check(lines, quiet=False):
    diff = {}; n = {}
    for ln in lines:
        k, *f = ln.split('\t'); n[k] = n.get(k, 0) + 1
        if k == 'F': want, got = facts(int(f[0]), int(f[1])), f[2]
        elif k == 'C': a, b = (int(f[0]), int(f[1])), (int(f[2]), int(f[3])); want, got = str((a > b) - (a < b)), f[4]
        elif k == 'P': want, got = parse(f[0]), f[1]
        elif k == 'N': want, got = name(f[0]), f[1]
        elif k == 'D': want, got = str(uuid.uuid3(uuid.NAMESPACE_DNS, f[0])), f[1]
        else: u = uuid.UUID(f[0]); want, got = f'{u.time} {u.clock_seq} {u.node}', ' '.join(f[1:])
        if want != got:
            diff[k] = diff.get(k, 0) + 1
            if not quiet and sum(diff.values()) <= 3: print('  differ:', ln[:120], '| python:', want)
    return n, diff
lines = open(sys.argv[1], encoding='utf-8').read().splitlines()
n, diff = check(lines)
print('lines by kind:', n, '| differ:', sum(diff.values()), diff)
print('uuid3(NAMESPACE_DNS, "example.com") =', uuid.uuid3(uuid.NAMESPACE_DNS, 'example.com'))
bad = list(lines); rnd = random.Random(5)
for i in rnd.sample(range(len(lines)), 100): bad[i] = bad[i] + 'x'
print('test of the test (100 Java answers changed in a copy): differ', sum(check(bad, True)[1].values()))
```

```text
lines by kind: {'F': 5000, 'C': 5000, 'P': 5000, 'N': 5000, 'D': 1, 'T': 1} | differ: 0 {}
uuid3(NAMESPACE_DNS, "example.com") = 9073926b-929f-31c2-abc9-fad77ae3e8eb
test of the test (100 Java answers changed in a copy): differ 100
```

## 4. Timed: what each call costs
1,000,000 calls each, the second of two rounds, 3 runs (nanoseconds per call; times vary by machine and run):

| What | Run 1 | Run 2 | Run 3 |
|---|---|---|---|
| `UUID.randomUUID()` | 320 | 224 | 221 |
| `toString()` | 164 | 36 | 34 |
| `fromString` (36 characters: the fast path) | 22 | 23 | 23 |
| `fromString` (35 characters: the lenient path, plus a `substring`) | 237 | 163 | 77 |
| `nameUUIDFromBytes` (11-byte name: one MD5) | 173 | 172 | 192 |
| `new UUID(random.nextLong(), random.nextLong()).hashCode()` | 42 | 43 | 42 |

- **`randomUUID` is the slow one,** because `SecureRandom` is slower than a plain generator, and all threads share **one** `SecureRandom` (the `Holder`), which is synchronized inside (from memory). At about 4.5 million a second on one thread, it is rarely the bottleneck; under heavy contention, measure.
- **The fast path is about 3–10 times faster than the lenient one.** Canonical input gets the fast path; that is the case worth optimising.
- **`toString`'s first run (164 ns)** includes the garbage collector catching up with a million new strings; the steady value is about 35 ns.

```java
import java.nio.charset.StandardCharsets; import java.util.*;
// Rough timings (nanoseconds per call, the second of two rounds so the JIT has warmed up). They vary by machine and run.
public class UuidTimed {
    static long sink;
    public static void main(String[] a) {
        int n = 1_000_000;
        for (int round = 1; round <= 2; round++) {
            long t = System.nanoTime(); UUID[] us = new UUID[n]; for (int i = 0; i < n; i++) us[i] = UUID.randomUUID(); long rnd = System.nanoTime() - t;
            t = System.nanoTime(); String[] ss = new String[n]; for (int i = 0; i < n; i++) ss[i] = us[i].toString(); long str = System.nanoTime() - t;
            t = System.nanoTime(); for (int i = 0; i < n; i++) sink += UUID.fromString(ss[i]).getLeastSignificantBits(); long fast = System.nanoTime() - t;
            t = System.nanoTime(); for (int i = 0; i < n; i++) sink += UUID.fromString(ss[i].substring(1)).getLeastSignificantBits(); long slow = System.nanoTime() - t;   // 35 chars: the lenient path (plus a substring)
            byte[] nm = "customer-42".getBytes(StandardCharsets.UTF_8);
            t = System.nanoTime(); for (int i = 0; i < n; i++) { nm[0] = (byte) i; sink += UUID.nameUUIDFromBytes(nm).getMostSignificantBits(); } long md5 = System.nanoTime() - t;
            Random r = new Random(1); t = System.nanoTime(); for (int i = 0; i < n; i++) sink += new UUID(r.nextLong(), r.nextLong()).hashCode(); long plain = System.nanoTime() - t;
            if (round == 2) System.out.printf("randomUUID %.0f | toString %.0f | fromString 36 chars %.0f | fromString 35 chars %.0f | nameUUIDFromBytes %.0f | new UUID(Random) + hashCode %.0f%n",
                    rnd / (double) n, str / (double) n, fast / (double) n, slow / (double) n, md5 / (double) n, plain / (double) n);
        }
    }
}
```

## 5. Patterns in production practice
- **Validate text before `fromString`.** A strict check (36 characters, dashes at 8/13/18/23, ASCII hex) at the API boundary; otherwise `1-2-3-4-5` and `௩` become valid ids in your database, and a too-long id silently maps to a different, real one.
- **Store UUIDs as 16 bytes (a native `uuid` column), not as text.** Smaller indexes, and no uppercase/lowercase duplicates.
- **Random UUIDs (v4) are bad clustered primary keys:** each insert lands at a random place in the B-tree index ([Backend Day 3](day-03-indexes-and-btrees.md)), so pages split all over and the cache is wasted. Use version 7 (time-ordered) or a sequence; choosing among ids is [Backend Day 66](day-66-unique-ids-uuid-snowflake-sequences.md).
- **Don't depend on Java's `compareTo` order matching the database.** Sort in the database, or compare with `Comparator.comparing(UUID::getMostSignificantBits, Long::compareUnsigned)` and then the low half the same way.
- **Name-based ids for idempotency:** `nameUUIDFromBytes(namespaceBytes + "order:42")` gives the same id on every retry, from every service. Write down the namespace and the exact bytes (UTF-8, no trailing spaces).
- **Never use UUIDs as secrets** (a password-reset token). v4 has 122 random bits, which is enough, but the type invites logging and printing; use a dedicated token of 128+ random bits with `SecureRandom` and treat it as a secret.

## 6. Java built-ins used today, explained
- **`java.util.UUID`:** the class of this lesson.
- **`java.security.SecureRandom`:** a generator for unpredictable bytes; `nextBytes(byte[])` fills an array.
- **`java.security.MessageDigest`:** `getInstance("MD5")` and `digest(bytes)` give the 16-byte MD5 hash.
- **`Long.parseLong(CharSequence, begin, end, radix)`:** parses part of a string without making a substring (JDK 9+); accepts a sign and any Unicode digit.
- **`Long.compare` vs `Long.compareUnsigned`:** signed vs unsigned ordering of 64-bit values.
- **`Long.hashCode(long)`:** `(int) (value ^ (value >>> 32))`.
- **`HexFormat.of().formatHex(bytes)`:** bytes to lowercase hex, used in the lab to print the MD5.
- **`Character.digit(c, 16)`:** the digit value of `c` in base 16, or −1; it knows every Unicode decimal digit.

## 7. Common mistakes
1. **Using `fromString` as a validator** (it accepts `1-2-3-4-5`, `+`, Tamil digits, and cuts long groups).
2. **Comparing UUID strings** instead of UUID objects (uppercase input vs lowercase `toString`).
3. **Expecting `nameUUIDFromBytes` to equal another language's `uuid3`** without adding the namespace bytes.
4. **Sorting UUIDs in Java and expecting the database's order** (signed vs unsigned).
5. **Random UUIDs as clustered primary keys** on big, write-heavy tables.
6. **Making UUIDs from `java.util.Random` or a timestamp alone:** predictable and, across machines, colliding.
7. **Putting the same value in both halves** (`new UUID(id, id)`): every hash is 0.
8. **Calling `timestamp()` on a v4** (it throws `UnsupportedOperationException`).
9. **Storing UUIDs as `VARCHAR(36)`:** more than twice the bytes, and case duplicates.
10. **Treating `version()` as a check:** it reads 4 bits of anything.

## 8. Every-corner checklist
- [ ] Two `final long`s; immutable; `equals` by both halves; `hashCode` = `Long.hashCode(msb ^ lsb)`.
- [ ] `randomUUID`: 16 `SecureRandom` bytes, byte 6 high nibble 4, byte 8 high bits `10`; 122 random bits.
- [ ] `nameUUIDFromBytes`: MD5 of exactly your bytes, version 3; add the namespace yourself.
- [ ] `toString`: always 36 lowercase characters with leading zeros.
- [ ] `fromString`: fast path for 36 characters with dashes at 8/13/18/23 and ASCII hex; otherwise lenient: 4 dashes, `parseLong` per group (sign, Unicode digits), masks that cut long groups; > 36 → "too large".
- [ ] `variant`: 0 (top bit 0), 2 (`10`), 6 (`110`), 7 (`111`).
- [ ] `timestamp`/`clockSequence`/`node` only for version 1.
- [ ] `compareTo` is signed per half; text order and database order differ.
- [ ] Version 7: 48-bit Unix ms first, so all three orders match creation order.

## 9. Interview questions with answers
1. **What is inside a `UUID` object?** Two `long`s, the high and low 64 bits. Nothing else, so it is immutable and cheap.
2. **How random is `randomUUID`?** 122 random bits from `SecureRandom`; 6 bits are fixed for version 4 and the variant.
3. **Can two random UUIDs collide?** In theory; the birthday bound for a billion is about 10⁻¹⁹. In practice only with a broken random source.
4. **Is `UUID.fromString` a validator?** No. It is lenient: groups of any length, signs, Unicode digits, and long groups silently cut. Validate first.
5. **What does `nameUUIDFromBytes` do?** MD5 of the bytes with the version set to 3. It doesn't add a namespace, so to match RFC v3 you prepend one.
6. **Why does my Java sort differ from Postgres?** `compareTo` compares each half as a signed `long`; the database compares unsigned bytes.
7. **Why are random UUIDs bad primary keys?** Random insert positions in the index: page splits, poor caching. Use v7 or a sequence.
8. **What is UUID v7?** 48 bits of Unix milliseconds, then version 7, then random (or a counter), then the variant and more random: time-ordered, so index-friendly.
9. **What does `variant()` return?** 0, 2, 6 or 7 from the top bits of the low half, computed without branches.
10. **What is wrong with `new UUID(x, x)`?** Its hash is always 0.

## 10. Scenario-based questions
1. **"Our API accepted `1-2-3-4-5` as an order id."** `fromString` is lenient. Add a strict format check before it, and reject anything not in the canonical 36-character form.
2. **"Two different order ids from a partner map to the same order."** A group longer than its width was silently cut by the mask (`123456789-…` and `023456789-…`, say). Strict validation fixes it.
3. **"Inserts into the events table slowed down as it grew."** Random v4 keys in a B-tree; switch new rows to v7 (or a sequence) and watch page splits drop.
4. **"Our Java service and our Python service generate different ids for the same customer."** Java's `nameUUIDFromBytes` without a namespace vs Python's `uuid3(namespace, name)`; or different bytes (UTF-8 vs UTF-16, trailing spaces).
5. **"Paging by `id > lastId` returns rows twice in Java but not in SQL."** Java's signed order differs from the database's; page in the database, or compare unsigned in Java.

## 11. Practice tasks and quick revision
**Practice:** [day-130-practice-problems.md](day-130-practice-problems.md): 12 problems: `toString` by hand, the version and variant from the text, `hashCode`, a strict validator, the lenient parser, signed vs unsigned order, the version 1 fields, `nameUUIDFromBytes`'s last step, building and reading a version 7, the birthday bound, and 16 bytes to two `long`s.

**Quick revision:**
- Two `long`s. Version = digit 13; variant = top bits of digit 17.
- `randomUUID`: `SecureRandom`, 122 random bits, version 4. `nameUUIDFromBytes`: MD5, version 3, **no namespace**.
- `toString`: right to left into 36 bytes, lowercase, zero-padded.
- `fromString`: strict fast path, then **lenient** (`parseLong` per group + masks). Not a validator.
- `hashCode`: `msb ^ lsb` folded; `UUID(x, x)` → 0. `compareTo`: **signed**, ≠ text order ≠ database order.
- v7 for database keys: time first, so every order matches creation order.
- Related: choosing ids in [Backend Day 66](day-66-unique-ids-uuid-snowflake-sequences.md); `parseLong` in [Backend Day 103](day-103-how-integer-parseint-and-tostring-work-inside.md); hex in [Backend Day 126](day-126-how-java-util-hexformat-works-inside.md); `Random` vs `SecureRandom` in [Backend Day 119](day-119-how-java-util-random-works-inside.md).
