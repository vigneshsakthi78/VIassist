# Backend Day 71: Bits and Binary Data in Java (two's complement and why `Math.abs(Integer.MIN_VALUE)` is negative; `>>` against `>>>`, and shift distances taken mod 32 so `1 << 32` is 1; silent overflow and `Math.addExact`; bytes that are signed, so `b & 0xFF`; unsigned views; `x & -x`, `x & (x - 1)` and the other tricks; flags, `EnumSet` and packed ids; byte order and `ByteBuffer`; `BitSet`; and why `HashMap` spreads hash bits and never uses `%`; timed: `Integer.bitCount` at 3.42–4.04 ns, and a million-member set as a `BitSet` in 0.5 MB against 50.5–51.1 MB as a `HashSet<Integer>`)

**Goal:**
- Read and write bit-level code with confidence: two's complement, the three shift operators, masks, unsigned values in signed types, and the JDK's bit methods (`Integer.bitCount`, `numberOfTrailingZeros`, `highestOneBit`, `rotateLeft`, `reverseBytes`, the `*Unsigned` methods).
- Know where it bites in backend code: binary protocols and file formats (bytes are signed, byte order), ids packed into a `long` (Snowflake-style, backend [Day 66](day-66-unique-ids-uuid-snowflake-sequences.md)), permission and feature flags, overflow in arithmetic on sizes, money and timestamps, and hash-table indexes.
- Ready for: "What does `>>>` do?", "Why is `Math.abs` negative here?", "Why did reading bytes from a socket give negative numbers?", "Check whether a number is a power of two", "Count the set bits", "How does `HashMap` pick a bucket?", "Why did my id generator produce duplicates after 1,024 workers?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about the JIT (that `Integer.bitCount` becomes one CPU instruction, as I know HotSpot's intrinsics), about `HashMap`'s source and about protocols and file formats is as I know it, not something these programs show.
- `BitLab` printed the same output on 6 runs (md5 `a3cc0ae6`), and the pasted output is a 7th. Everything in it is arithmetic, except "native order here", which is a property of this x86_64 box.
- `BitBench` runs each measurement twice in one JVM and prints the second; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Every run checked that the three popcounts gave the same sum and the three sets the same number of hits; those counts don't depend on timing and were the same every run.
- **What I changed after a run:** my first `BitLab` showed `"polygenelubricants".hashCode() % 16` as "a negative index", but that hash is `Integer.MIN_VALUE`, and its remainder by 16 is 0. Section 10 now uses `"tenant-9"` (hash −1,306,694,698, `% 16` = −10) for the negative remainder and keeps `"polygenelubricants"` for the `Math.abs` trap, with `% 10`.
- **What the runs showed:**
  - **Two's complement:** −5 is `~5 + 1`; `Math.abs(MIN_VALUE)` and `-MIN_VALUE` are both `MIN_VALUE`.
  - **Shifts:** `-16 >> 2` = −4, `-16 >>> 2` = 1,073,741,820; `1 << 32` = 1, `1 << 33` = 2, `1 << -1` = `MIN_VALUE`, `1L << 64` = 1; `(byte) 0xF0 >>> 4` = 268,435,455.
  - **Overflow:** `MAX_VALUE + 1` = `MIN_VALUE`; the midpoint of 2,000,000,000 and 2,100,000,000 by `(lo + hi) / 2` was −97,483,648; `1_000_000 * 1_000_000` as an `int` was −727,379,968.
  - **Bytes:** CA FE BA BE assembled without `& 0xFF` gave `FFFFFFBE`.
  - **Timed:** `Integer.bitCount` took 3.42–4.04 ns per int, a loop testing all 32 bits 8.31–13.41 ns and the `x &= x − 1` loop 16.24–18.74 ns. A set of 885,159 values below 4,000,000 took 0.5 MB as a `BitSet`, 4.0 MB as a `boolean[]` and 50.5–51.1 MB as a `HashSet<Integer>`, with lookups of 1.27–1.48, 2.87–3.20 and 26.77–37.75 ns.
- It builds on backend [Day 35](day-35-serialization-formats-compression.md) (binary formats and varints), [Day 49](day-49-probabilistic-data-structures.md) (Bloom filters are bit arrays), [Day 51](day-51-collections-and-streams.md) (`HashMap`) and [Day 57](day-57-tcp-sockets-in-java.md) (reading bytes from sockets).

---

## 1. Simple explanation
> **In one line:** an `int` is 32 switches; Java gives you operators to flip, test and slide them, and a few rules (signed bytes, wrapped overflow, masked shift distances) decide whether your code is right.
>
> **Picture:** a row of 32 light switches; the leftmost one doesn't mean "add 2^31", it means "subtract 2^31".

Every `int` is 32 bits, every `long` 64, a `byte` 8, and all of them are **signed**: the top bit counts as a negative value (two's complement). Most code never looks at the bits, but binary protocols, compact sets, flags, ids, hashing and checksums do, and a handful of rules cause most of the bugs: a byte read from a stream is −54, not 202; `>>` copies the sign bit; shifting an `int` by 32 does nothing; arithmetic wraps without an error.

## 2. Key definitions
> **In one line:** the vocabulary of bit-level code.
>
> **Picture:** the labels under the switches.

- **Two's complement:** −x is `~x + 1`; the top bit has weight −2^31 (for `int`); the range is −2,147,483,648 to 2,147,483,647, with one more negative number than positive.
- **`&`, `|`, `^`, `~`:** and, or, xor, not, bit by bit.
- **`<<`:** shift left, zeros in. **`>>`:** arithmetic shift right, copies of the sign bit in. **`>>>`:** logical shift right, zeros in.
- **Mask:** a pattern selecting bits: `x & 0xFF` keeps the low 8; `x & ~(1 << k)` clears bit k.
- **Widening:** `byte`, `short` and `char` become `int` before any operator, with sign extension for `byte` and `short`.
- **Overflow:** a result outside the range wraps around silently; `Math.addExact`, `multiplyExact` and `toIntExact` throw instead.
- **Unsigned view:** the same 32 bits read as 0 to 4,294,967,295; Java has no unsigned `int`, only methods (`toUnsignedString`, `compareUnsigned`, `divideUnsigned`, `toUnsignedLong`).
- **Byte order (endianness):** big-endian writes the most significant byte first (network order, Java's `DataOutputStream` and `ByteBuffer` default); little-endian the least significant first (x86 and ARM memory).
- **Popcount:** the number of set bits (`Integer.bitCount`).

## 3. The program: what the bits do
> **In one line:** every rule above, printed by real code.
>
> **Picture:** flipping each switch and writing down the light.

```java
import java.nio.*;
import java.util.*;

public class BitLab {                                                           // bits in Java: two's complement, shifts, overflow, bytes, unsigned views, tricks, packing, endianness, BitSet, hash spreading
    static String bin(int x) { String s = String.format("%32s", Integer.toBinaryString(x)).replace(' ', '0'); return s.substring(0, 8) + "_" + s.substring(8, 16) + "_" + s.substring(16, 24) + "_" + s.substring(24); }
    enum Perm { READ, WRITE, EXEC, ADMIN }
    public static void main(String[] a) {
        System.out.println("1. two's complement");
        for (int x : new int[]{ 5, -5, 0, -1, Integer.MAX_VALUE, Integer.MIN_VALUE }) System.out.printf("  %12d = %s%n", x, bin(x));
        System.out.println("  -5 == ~5 + 1: " + (-5 == ~5 + 1) + " | Math.abs(MIN_VALUE) = " + Math.abs(Integer.MIN_VALUE) + " | -MIN_VALUE == MIN_VALUE: " + (-Integer.MIN_VALUE == Integer.MIN_VALUE));
        System.out.println("2. shifts");
        int n = -16;
        System.out.println("  -16 >> 2 = " + (n >> 2) + " (sign copied) | -16 >>> 2 = " + (n >>> 2) + " (zeros in) | -16 << 2 = " + (n << 2));
        int s32 = 32, s33 = 33, sNeg = -1; long l64 = 64;
        System.out.println("  1 << 32 = " + (1 << s32) + " | 1 << 33 = " + (1 << s33) + " | 1 << -1 = " + (1 << sNeg) + " | 1L << 64 = " + (1L << l64) + " (an int shift uses the low 5 bits of the distance, a long shift the low 6)");
        byte b = (byte) 0xF0;
        System.out.println("  (byte) 0xF0 >>> 4 = " + (b >>> 4) + " (the byte is widened to int with its sign first) | (b & 0xFF) >>> 4 = " + ((b & 0xFF) >>> 4));
        System.out.println("3. overflow");
        int big = Integer.MAX_VALUE;
        System.out.println("  MAX_VALUE + 1 = " + (big + 1) + " | (long) MAX_VALUE + 1 = " + ((long) big + 1));
        try { Math.addExact(big, 1); } catch (ArithmeticException e) { System.out.println("  Math.addExact(MAX_VALUE, 1) threw ArithmeticException: " + e.getMessage()); }
        int lo = 2_000_000_000, hi = 2_100_000_000;
        System.out.println("  midpoint of " + lo + " and " + hi + ": (lo + hi) / 2 = " + (lo + hi) / 2 + " | (lo + hi) >>> 1 = " + ((lo + hi) >>> 1) + " | lo + (hi - lo) / 2 = " + (lo + (hi - lo) / 2));
        System.out.println("  1_000_000 * 1_000_000 as int = " + (1_000_000 * 1_000_000) + " | as long = " + (1_000_000L * 1_000_000));
        System.out.println("4. bytes");
        byte[] raw = { (byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE };
        int wrong = 0, right = 0; for (byte x : raw) { wrong = (wrong << 8) | x; right = (right << 8) | (x & 0xFF); }
        System.out.printf("  bytes CA FE BA BE read as signed: %d %d %d %d | as unsigned: %d %d %d %d%n", raw[0], raw[1], raw[2], raw[3], raw[0] & 0xFF, raw[1] & 0xFF, raw[2] & 0xFF, raw[3] & 0xFF);
        System.out.printf("  assembled without & 0xFF: %08X | with: %08X%n", wrong, right);
        System.out.println("  (char) -1 = " + (int) (char) -1 + " | (short) 40000 = " + (short) 40000 + " | (byte) 200 = " + (byte) 200);
        System.out.println("5. unsigned views");
        int m1 = -1;
        System.out.println("  -1 unsigned: " + Integer.toUnsignedString(m1) + " | toUnsignedLong: " + Integer.toUnsignedLong(m1) + " | Long.toUnsignedString(-1L): " + Long.toUnsignedString(-1L));
        System.out.println("  compare -1 and 1: signed " + Integer.compare(-1, 1) + ", unsigned " + Integer.compareUnsigned(-1, 1) + " | divideUnsigned(-1, 2) = " + Integer.divideUnsigned(-1, 2) + " | remainderUnsigned(-1, 10) = " + Integer.remainderUnsigned(-1, 10));
        System.out.println("  parseUnsignedInt(\"4294967295\") = " + Integer.parseUnsignedInt("4294967295") + " | Integer.parseInt(\"FFFFFFFF\", 16) throws: " + throwsNfe());
        System.out.println("6. tricks");
        for (int x : new int[]{ 12, 64, 0, -8 }) System.out.printf("  x = %3d: bitCount %2d | lowest set bit x & -x = %3d | clear it x & (x - 1) = %3d | trailing zeros %2d | highestOneBit %11d | power of two %s%n",
            x, Integer.bitCount(x), x & -x, x & (x - 1), Integer.numberOfTrailingZeros(x), Integer.highestOneBit(x), x > 0 && (x & (x - 1)) == 0);
        System.out.println("  rotateLeft(0x80000001, 1) = " + String.format("%08X", Integer.rotateLeft(0x80000001, 1)) + " | reverse(1) = " + String.format("%08X", Integer.reverse(1)) + " | reverseBytes(0x11223344) = " + String.format("%08X", Integer.reverseBytes(0x11223344)));
        for (int c : new int[]{ 0, 1, 17, 64, 1000 }) { int t = c <= 1 ? 1 : Integer.highestOneBit(c - 1) << 1; System.out.print((c == 0 ? "  next power of two >= n:" : "") + " " + c + "->" + t); }
        System.out.println();
        System.out.println("7. flags and packing");
        int mask = 0; mask |= 1 << Perm.READ.ordinal(); mask |= 1 << Perm.EXEC.ordinal(); mask &= ~(1 << Perm.READ.ordinal()); mask ^= 1 << Perm.ADMIN.ordinal();
        EnumSet<Perm> set = EnumSet.of(Perm.READ, Perm.EXEC); set.remove(Perm.READ); set.add(Perm.ADMIN);
        System.out.println("  int mask after grant READ, grant EXEC, revoke READ, toggle ADMIN: " + bin(mask).substring(27) + " = " + mask + " | EnumSet: " + set);
        long ts = 1_765_000_000_000L - 1_288_834_974_657L, worker = 513, seq = 4095;   // a Snowflake-style id: 41 bits of milliseconds since an epoch, 10 of worker, 12 of sequence
        long id = (ts << 22) | (worker << 12) | seq;
        System.out.println("  packed id " + id + " -> ts " + (id >>> 22) + ", worker " + ((id >>> 12) & 0x3FF) + ", seq " + (id & 0xFFF) + " | worker 1024 needs 11 bits: (1024 << 12) bleeds into the timestamp: " + (((1024L << 12) >>> 22) != 0));
        System.out.println("8. byte order");
        ByteBuffer be = ByteBuffer.allocate(4).putInt(0x11223344), le = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x11223344);
        System.out.println("  0x11223344 big-endian (ByteBuffer's default, network order): " + hex(be.array()) + " | little-endian: " + hex(le.array()) + " | native order here: " + ByteOrder.nativeOrder());
        System.out.println("  the big-endian bytes read as little-endian: " + String.format("%08X", ByteBuffer.wrap(be.array()).order(ByteOrder.LITTLE_ENDIAN).getInt()));
        System.out.println("9. BitSet");
        BitSet x = new BitSet(); x.set(3); x.set(64); x.set(100, 105); BitSet y = new BitSet(); y.set(64); y.set(102); y.set(200);
        BitSet and = (BitSet) x.clone(); and.and(y); BitSet or = (BitSet) x.clone(); or.or(y); BitSet xor = (BitSet) x.clone(); xor.xor(y); BitSet not = (BitSet) x.clone(); not.andNot(y);
        System.out.println("  x = " + x + " (" + x.cardinality() + " bits, length " + x.length() + ") | y = " + y);
        System.out.println("  and " + and + " | or " + or + " | xor " + xor + " | andNot " + not);
        StringBuilder it = new StringBuilder(); for (int i = x.nextSetBit(0); i >= 0; i = x.nextSetBit(i + 1)) it.append(i).append(' ');
        System.out.println("  nextSetBit loop over x: " + it.toString().trim() + " | nextClearBit(100) = " + x.nextClearBit(100));
        System.out.println("10. hash spreading");
        int[] hs = { 0x10000, 0x20000, 0x30000, 0x40000, 0x50000, 0x60000, 0x70000, 0x80000 };   // differ only above bit 15
        System.out.print("  a 16-slot table, hashes differing only in high bits: h & 15 ->"); for (int h : hs) System.out.print(" " + (h & 15));
        System.out.print(" | (h ^ (h >>> 16)) & 15 ->"); for (int h : hs) System.out.print(" " + ((h ^ (h >>> 16)) & 15)); System.out.println();
        int neg = "tenant-9".hashCode(), min = "polygenelubricants".hashCode();
        System.out.println("  \"tenant-9\".hashCode() = " + neg + " | % 16 = " + (neg % 16) + " (a negative index) | & 15 = " + (neg & 15) + " | Math.floorMod(h, 16) = " + Math.floorMod(neg, 16));
        System.out.println("  \"polygenelubricants\".hashCode() = " + min + " (MIN_VALUE) | Math.abs(h) % 10 = " + (Math.abs(min) % 10) + " (still negative) | Math.floorMod(h, 10) = " + Math.floorMod(min, 10));
    }
    static String throwsNfe() { try { Integer.parseInt("FFFFFFFF", 16); return "no"; } catch (NumberFormatException e) { return "NumberFormatException"; } }
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02X ", x)); return s.toString().trim(); }
}
```

Real output (JDK 21):

```text
1. two's complement
             5 = 00000000_00000000_00000000_00000101
            -5 = 11111111_11111111_11111111_11111011
             0 = 00000000_00000000_00000000_00000000
            -1 = 11111111_11111111_11111111_11111111
    2147483647 = 01111111_11111111_11111111_11111111
   -2147483648 = 10000000_00000000_00000000_00000000
  -5 == ~5 + 1: true | Math.abs(MIN_VALUE) = -2147483648 | -MIN_VALUE == MIN_VALUE: true
2. shifts
  -16 >> 2 = -4 (sign copied) | -16 >>> 2 = 1073741820 (zeros in) | -16 << 2 = -64
  1 << 32 = 1 | 1 << 33 = 2 | 1 << -1 = -2147483648 | 1L << 64 = 1 (an int shift uses the low 5 bits of the distance, a long shift the low 6)
  (byte) 0xF0 >>> 4 = 268435455 (the byte is widened to int with its sign first) | (b & 0xFF) >>> 4 = 15
3. overflow
  MAX_VALUE + 1 = -2147483648 | (long) MAX_VALUE + 1 = 2147483648
  Math.addExact(MAX_VALUE, 1) threw ArithmeticException: integer overflow
  midpoint of 2000000000 and 2100000000: (lo + hi) / 2 = -97483648 | (lo + hi) >>> 1 = 2050000000 | lo + (hi - lo) / 2 = 2050000000
  1_000_000 * 1_000_000 as int = -727379968 | as long = 1000000000000
4. bytes
  bytes CA FE BA BE read as signed: -54 -2 -70 -66 | as unsigned: 202 254 186 190
  assembled without & 0xFF: FFFFFFBE | with: CAFEBABE
  (char) -1 = 65535 | (short) 40000 = -25536 | (byte) 200 = -56
5. unsigned views
  -1 unsigned: 4294967295 | toUnsignedLong: 4294967295 | Long.toUnsignedString(-1L): 18446744073709551615
  compare -1 and 1: signed -1, unsigned 1 | divideUnsigned(-1, 2) = 2147483647 | remainderUnsigned(-1, 10) = 5
  parseUnsignedInt("4294967295") = -1 | Integer.parseInt("FFFFFFFF", 16) throws: NumberFormatException
6. tricks
  x =  12: bitCount  2 | lowest set bit x & -x =   4 | clear it x & (x - 1) =   8 | trailing zeros  2 | highestOneBit           8 | power of two false
  x =  64: bitCount  1 | lowest set bit x & -x =  64 | clear it x & (x - 1) =   0 | trailing zeros  6 | highestOneBit          64 | power of two true
  x =   0: bitCount  0 | lowest set bit x & -x =   0 | clear it x & (x - 1) =   0 | trailing zeros 32 | highestOneBit           0 | power of two false
  x =  -8: bitCount 29 | lowest set bit x & -x =   8 | clear it x & (x - 1) = -16 | trailing zeros  3 | highestOneBit -2147483648 | power of two false
  rotateLeft(0x80000001, 1) = 00000003 | reverse(1) = 80000000 | reverseBytes(0x11223344) = 44332211
  next power of two >= n: 0->1 1->1 17->32 64->64 1000->1024
7. flags and packing
  int mask after grant READ, grant EXEC, revoke READ, toggle ADMIN: 00001100 = 12 | EnumSet: [EXEC, ADMIN]
  packed id 1997180870458351615 -> ts 476165025343, worker 513, seq 4095 | worker 1024 needs 11 bits: (1024 << 12) bleeds into the timestamp: true
8. byte order
  0x11223344 big-endian (ByteBuffer's default, network order): 11 22 33 44 | little-endian: 44 33 22 11 | native order here: LITTLE_ENDIAN
  the big-endian bytes read as little-endian: 44332211
9. BitSet
  x = {3, 64, 100, 101, 102, 103, 104} (7 bits, length 105) | y = {64, 102, 200}
  and {64, 102} | or {3, 64, 100, 101, 102, 103, 104, 200} | xor {3, 100, 101, 103, 104, 200} | andNot {3, 100, 101, 103, 104}
  nextSetBit loop over x: 3 64 100 101 102 103 104 | nextClearBit(100) = 105
10. hash spreading
  a 16-slot table, hashes differing only in high bits: h & 15 -> 0 0 0 0 0 0 0 0 | (h ^ (h >>> 16)) & 15 -> 1 2 3 4 5 6 7 8
  "tenant-9".hashCode() = -1306694698 | % 16 = -10 (a negative index) | & 15 = 6 | Math.floorMod(h, 16) = 6
  "polygenelubricants".hashCode() = -2147483648 (MIN_VALUE) | Math.abs(h) % 10 = -8 (still negative) | Math.floorMod(h, 10) = 2
```

What it shows:
- **1. Two's complement:** −1 is all ones; `MIN_VALUE` is a single top bit. `Math.abs(MIN_VALUE)` is `MIN_VALUE`, because +2,147,483,648 doesn't fit, so any "make the hash positive with `Math.abs`" code has a bug for one value in four billion (section 10 shows a real string with that hash).
- **2. Shifts:**
  - `>>` keeps negative numbers negative (−16 → −4); `>>>` fills with zeros and turns −16 into a large positive number.
  - **The shift distance is taken mod 32 for `int` and mod 64 for `long`:** `1 << 32` is 1, not 0, and `1 << -1` is `1 << 31`. Code that builds a mask with `(1 << bits) - 1` breaks at `bits = 32`.
  - **A `byte` is widened with its sign before shifting:** `(byte) 0xF0 >>> 4` is 268,435,455, not 15. Mask first: `(b & 0xFF) >>> 4`.
- **3. Overflow wraps silently:** the midpoint `(lo + hi) / 2` of two large positive ints came out negative. That is the bug that sat for years in binary searches, as I know the story of the JDK's own `binarySearch`. `(lo + hi) >>> 1` and `lo + (hi - lo) / 2` are right. `1_000_000 * 1_000_000` needs a `long` operand (`1_000_000L`).
- **4. Bytes are signed:** CA FE BA BE read as −54, −2, −70, −66. Assembling them into an `int` without `& 0xFF` let the sign of each byte overwrite the higher bytes, which left `FFFFFFBE`. `char` is the only unsigned type: `(char) -1` is 65,535.
- **5. Unsigned views:** the same bits print as 4,294,967,295 with `toUnsignedString`, and compare above 1 with `compareUnsigned`. `Integer.parseInt("FFFFFFFF", 16)` throws, because the value is above `MAX_VALUE`; `parseUnsignedInt` accepts it.
- **6. Tricks:**
  - `x & -x` keeps the lowest set bit, and `x & (x - 1)` clears it.
  - `x > 0 && (x & (x - 1)) == 0` tests for a power of two; without `x > 0`, 0 would pass.
  - `numberOfTrailingZeros(0)` is 32.
  - The next power of two ≥ n is `highestOneBit(n − 1) << 1` for n > 1 (`HashMap` sizes its table this way, as I know it).
- **7. Flags and packing:**
  - **Masks:** an `int` mask and an `EnumSet` give the same set after grant, revoke (`&= ~bit`) and toggle (`^=`).
  - **A packed id:** 41 bits of timestamp, 10 of worker and 12 of sequence unpack exactly. A worker number of 1,024 needs 11 bits, and its top bit lands in the timestamp field, which can make two ids equal.
- **8. Byte order:** `ByteBuffer` writes big-endian by default (11 22 33 44); reading those bytes as little-endian gives `44332211`. This box's memory is little-endian, which only matters when bytes are reinterpreted, never for arithmetic.
- **9. `BitSet`:** set operations on whole words, `cardinality` for the size, and a `nextSetBit` loop to visit members in order.
- **10. Hash spreading:**
  - Hashes that differ only above bit 15 all landed in slot 0 of a 16-slot table with `h & 15`. `HashMap`'s `h ^ (h >>> 16)` mixes the high half into the low, and spread them over 8 slots.
  - `%` on a negative hash gives a negative index (−10), and `Math.abs` fails on `MIN_VALUE` (−8). Use `h & (n − 1)` for a power-of-two size, or `Math.floorMod`.

## 4. What bits buy (timed)
> **In one line:** the JDK's bit methods are faster than loops, and a set of small integers as bits is about 100 times smaller than a `HashSet` and faster.
>
> **Picture:** one switch per possible value, instead of a box per value with a label and a pointer.

```java
import java.util.*;

public class BitBench {                                                         // what bits buy: an intrinsic popcount, and sets of small integers as bits
    static volatile long sink;
    static long used() throws InterruptedException { Runtime rt = Runtime.getRuntime(); for (int i = 0; i < 3; i++) { System.gc(); Thread.sleep(50); } return rt.totalMemory() - rt.freeMemory(); }
    static int loopEveryBit(int x) { int c = 0; for (int i = 0; i < 32; i++) c += (x >>> i) & 1; return c; }
    static int kernighan(int x) { int c = 0; while (x != 0) { x &= x - 1; c++; } return c; }
    public static void main(String[] a) throws Exception {
        Random r = new Random(71); int n = 10_000_000; int[] xs = new int[n]; for (int i = 0; i < n; i++) xs[i] = r.nextInt();
        int range = 4_000_000, members = 1_000_000, queries = 10_000_000; int[] mem = new int[members], qs = new int[queries];
        for (int i = 0; i < members; i++) mem[i] = r.nextInt(range); for (int i = 0; i < queries; i++) qs[i] = r.nextInt(range);
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            long s1 = 0, s2 = 0, s3 = 0, t0 = System.nanoTime();
            for (int x : xs) s1 += Integer.bitCount(x); double tBc = (System.nanoTime() - t0) / (double) n; t0 = System.nanoTime();
            for (int x : xs) s2 += kernighan(x); double tK = (System.nanoTime() - t0) / (double) n; t0 = System.nanoTime();
            for (int x : xs) s3 += loopEveryBit(x); double tL = (System.nanoTime() - t0) / (double) n;
            if (s1 != s2 || s1 != s3) throw new AssertionError(); sink = s1;
            long b0 = used(); boolean[] arr = new boolean[range]; for (int m : mem) arr[m] = true; long b1 = used();
            BitSet bits = new BitSet(range); for (int m : mem) bits.set(m); long b2 = used();
            HashSet<Integer> hash = new HashSet<>(); for (int m : mem) hash.add(m); long b3 = used();
            long h1 = 0, h2 = 0, h3 = 0; t0 = System.nanoTime();
            for (int q : qs) if (arr[q]) h1++; double qA = (System.nanoTime() - t0) / (double) queries; t0 = System.nanoTime();
            for (int q : qs) if (bits.get(q)) h2++; double qB = (System.nanoTime() - t0) / (double) queries; t0 = System.nanoTime();
            for (int q : qs) if (hash.contains(q)) h3++; double qH = (System.nanoTime() - t0) / (double) queries;
            if (h1 != h2 || h1 != h3) throw new AssertionError(); sink = h1 + arr.length + bits.size() + hash.size();
            if (round == 0) continue;
            System.out.printf("popcount of %,d random ints (sum %,d, the same three ways):%n", n, s1);
            System.out.printf("  Integer.bitCount        %6.2f ns per int%n", tBc);
            System.out.printf("  x &= x - 1 loop         %6.2f ns per int%n", tK);
            System.out.printf("  test all 32 bits        %6.2f ns per int%n", tL);
            System.out.printf("%,d random draws from [0, %,d) (%,d distinct values) in a set, %,d lookups (%,d hits, the same three ways):%n", members, range, bits.cardinality(), queries, h1);
            System.out.printf("  boolean[]          %6.1f MB  %6.2f ns per lookup%n", (b1 - b0) / 1048576.0, qA);
            System.out.printf("  BitSet             %6.1f MB  %6.2f ns per lookup%n", (b2 - b1) / 1048576.0, qB);
            System.out.printf("  HashSet<Integer>   %6.1f MB  %6.2f ns per lookup%n", (b3 - b2) / 1048576.0, qH);
        }
    }
}
```

Real output (JDK 21):

```text
popcount of 10,000,000 random ints (sum 160,015,603, the same three ways):
  Integer.bitCount          3.47 ns per int
  x &= x - 1 loop          16.24 ns per int
  test all 32 bits         12.98 ns per int
1,000,000 random draws from [0, 4,000,000) (885,159 distinct values) in a set, 10,000,000 lookups (2,212,681 hits, the same three ways):
  boolean[]             4.0 MB    3.12 ns per lookup
  BitSet                0.5 MB    1.32 ns per lookup
  HashSet<Integer>     51.1 MB   28.00 ns per lookup
```

Over 7 runs:
- **Popcount:** `Integer.bitCount` took 3.42–4.04 ns per int (array read and sum included), at least 2 times faster than either loop. As I know HotSpot, it becomes one `popcnt` instruction. The loop testing all 32 bits took 8.31–13.41 ns and beat the "clever" `x &= x − 1` loop (16.24–18.74 ns) in every run: that loop runs a random number of times (16 on average for random ints), so the CPU mispredicts its exit, while a fixed 32-step loop can be unrolled. Use the library method.
- **Sets of small integers:** the same 885,159 values took 0.5 MB as a `BitSet` (one bit per possible value), 4.0 MB as a `boolean[]` (one byte each) and 50.5–51.1 MB as a `HashSet<Integer>` (an entry object, a boxed `Integer` and a table slot per member).
- **Lookups:** the `BitSet` took 1.27–1.48 ns and beat the `boolean[]` (2.87–3.20 ns) in every run, because half a megabyte fits in the CPU cache and 4 MB doesn't. The `HashSet` took 26.77–37.75 ns: it hashes, follows pointers and compares boxed values.
- **When not to use bits:** a `BitSet` costs one bit per *possible* value, so it suits dense ranges (ids up to a few million, ports, days). Sparse values over a huge range need a hash set, or a compressed bitmap such as Roaring, as I know it.

## 5. Patterns in production practice
> **In one line:** where these rules show up in real services.
>
> **Picture:** the switches inside the machines you already run.

- **Binary protocols and files:** read with `DataInputStream` or `ByteBuffer` (big-endian unless the format says otherwise), mask every byte, and use `readUnsignedByte` and `readUnsignedShort` where they exist. Formats like Kafka's, Protobuf's varints and PNG define their byte order; the bug is always assuming the other one.
- **Ids:** Snowflake-style ids pack fields with shifts and masks; validate every field against its width before packing (P07 of the practice set).
- **Flags:** permissions, feature bits and status columns in a database as an `int` mask; in code, prefer `EnumSet` (as fast, as I know it, because it is a bit vector inside, and type-safe).
- **Overflow:** sizes, offsets, counters and money in `long`; `Math.*Exact` where an overflow must be an error; `(lo + hi) >>> 1` for midpoints.
- **Hash tables:** sizes as powers of two, `h & (n − 1)` for the slot, spread the bits first; never `Math.abs(h) % n`.
- **Sliding windows:** anti-replay and deduplication windows keep the last 64 sequence numbers in one `long` (P12).

## 6. Java built-ins used today, explained
> **In one line:** the JDK pieces for bits.
>
> **Picture:** the switchboard's tools.

- **`Integer.bitCount`, `numberOfTrailingZeros`, `numberOfLeadingZeros`, `highestOneBit`, `lowestOneBit`:** counts and positions; all have `Long` versions.
- **`Integer.rotateLeft/Right`, `reverse`, `reverseBytes`:** rotation (no bits lost), bit reversal, byte swap.
- **`Integer.toBinaryString`, `toHexString`:** no leading zeros; pad with `String.format("%32s", …).replace(' ', '0')`.
- **`Integer.toUnsignedString`, `toUnsignedLong`, `compareUnsigned`, `divideUnsigned`, `remainderUnsigned`, `parseUnsignedInt`:** unsigned arithmetic on signed types.
- **`Math.addExact`, `subtractExact`, `multiplyExact`, `toIntExact`, `floorMod`:** overflow checks, and a modulo that is never negative for a positive divisor.
- **`ByteBuffer`:** `allocate`, `wrap`, `order(ByteOrder.LITTLE_ENDIAN)`, `putInt`/`getInt`; `ByteOrder.nativeOrder()`.
- **`BitSet`:** `set`, `get`, `clear`, `and`, `or`, `xor`, `andNot`, `cardinality`, `nextSetBit`, `nextClearBit`, `length` (highest set bit + 1), `size` (bits allocated).
- **`EnumSet`:** a set of enum constants stored as bits.

## 7. Common mistakes
> **In one line:** the bit bugs that reach production.
>
> **Picture:** the switches people flip by accident.

1. Reading bytes as signed: assemble with `& 0xFF`.
2. `>>` where `>>>` was meant (or the reverse) on negative values.
3. `1 << 32` expecting 0; `(1 << bits) - 1` for `bits = 32`.
4. `int` arithmetic that overflows: sizes, `count * size`, timestamps in ms times something.
5. `(lo + hi) / 2` in binary searches.
6. `Math.abs(hash) % n` for a slot: negative for `MIN_VALUE`; `%` alone is negative for negative hashes.
7. A power-of-two test without `x > 0`.
8. Packing a field wider than its bits, so it spills into the next field.
9. Assuming the platform's byte order in a file or protocol.
10. `Integer.parseInt` on an unsigned hex value above `7FFFFFFF`.
11. Toggling (`^`) when revoking a flag: a revoke of a flag you don't have grants it.
12. A `HashSet<Integer>` for a dense range of small ids: about 100 times the memory of a `BitSet`.

## 8. Every-corner checklist
> **In one line:** what to check in any bit-level code.
>
> **Picture:** the switchboard inspection.

- Every byte read is masked or read with an unsigned method.
- Every shift: which operator, and can the distance reach 32 (or 64)?
- Every arithmetic result: can it overflow? `long` or `*Exact`?
- Every packed field: width checked, shifts and masks consistent between pack and unpack.
- Byte order stated for every binary format.
- Hash slots: power-of-two size, mask, spreading, no `%` on raw hashes.
- Tests with 0, −1, `MIN_VALUE`, `MAX_VALUE`, and bytes ≥ 0x80.

## 9. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards with a row of switches on the back.

1. **`>>` and `>>>`?** `>>` copies the sign bit in, `>>>` zeros: −16 >> 2 = −4, −16 >>> 2 = 1,073,741,820.
2. **Why is `Math.abs(Integer.MIN_VALUE)` negative?** +2^31 doesn't fit in an `int`; negating `MIN_VALUE` wraps back to itself.
3. **What is `1 << 32`?** 1: an `int` shift uses only the low 5 bits of the distance.
4. **Why are bytes from a stream negative?** `byte` is signed; 0xCA is −54. Use `b & 0xFF`.
5. **Test a power of two?** `x > 0 && (x & (x − 1)) == 0`.
6. **Count set bits?** `Integer.bitCount`: 3.42–4.04 ns here, faster than any loop.
7. **Safe midpoint?** `(lo + hi) >>> 1` or `lo + (hi − lo) / 2`; `(lo + hi) / 2` gave −97,483,648 here.
8. **How does `HashMap` pick a bucket?** `(h ^ (h >>> 16)) & (n − 1)` with n a power of two; the xor brings high bits into the index.
9. **Big- or little-endian?** Network and Java streams are big-endian; x86 memory is little-endian; say which in every format.
10. **How do you detect overflow?** `Math.addExact` and friends throw `ArithmeticException`; or compute in `long` and check the range.
11. **`BitSet` or `HashSet<Integer>`?** For dense small values a `BitSet`: 0.5 MB against 50.5–51.1 MB here, and faster lookups.
12. **Unsigned ints in Java?** Store in `int`, use the `*Unsigned` methods, or widen to `long` with `toUnsignedLong`.

## 10. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the switchboard's incident book.

1. **A binary parser reads lengths of −2 and crashes.** Bytes assembled without `& 0xFF`; mask them, or use `getShort() & 0xFFFF`.
2. **An id generator produced duplicates after scaling to 1,500 workers.** The worker field has 10 bits; worker 1,024 and above spill into the timestamp. Validate widths, or reallocate bits.
3. **A binary search loops forever on a huge array.** `(lo + hi) / 2` overflowed; use `>>> 1`.
4. **A sharding function sent some keys to shard −3.** `hash % n` with negative hashes; use `Math.floorMod(hash, n)`.
5. **A file written on one service reads as garbage on another.** One wrote little-endian, the other read big-endian; fix the format's byte order.
6. **A permission revoke granted access.** It used `^` (toggle) instead of `& ~` (clear).

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the switchboard operator's homework and pocket card.

- **Practice:** [Day 71 practice problems](day-71-practice-problems.md): 12 problems checked against Python (signed and unsigned views, shifts with masked distances, overflow-safe midpoints, assembling bytes in both orders, bit tricks, the next power of two, packing an id, permission flags, Gray codes, rotation, hash-table slots, and a 64-packet anti-replay window).
- **Quick revision:**
  - Two's complement: −x = ~x + 1; `MIN_VALUE` has no positive twin.
  - `>>` sign, `>>>` zeros; distances mod 32 / 64.
  - Bytes: `& 0xFF`. Overflow: `long`, `*Exact`, `>>> 1`.
  - `x & -x`, `x & (x − 1)`, `bitCount`, `highestOneBit`.
  - Pack with shifts and masks; check widths.
  - Big-endian on the wire; say it.
  - Slots: `(h ^ (h >>> 16)) & (n − 1)`; never `Math.abs(h) % n`.
