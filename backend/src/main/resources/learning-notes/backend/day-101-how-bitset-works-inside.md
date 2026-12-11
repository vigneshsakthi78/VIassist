# Backend Day 101: How BitSet Works Inside (`java.util.BitSet` is a `long[] words` where bit i lives in word `i >> 6` at position `i & 63`, plus a count of the words in use, `wordsInUse`, and a flag, `sizeIsSticky`; it grows by doubling, finds set bits with `Long.numberOfTrailingZeros`, counts them with `Long.bitCount`, and does `and`/`or`/`xor` 64 bits at a time; rebuilt here from the JDK's bytecode and checked against the real class after every operation; and, timed, an `and` plus a count over 64 million bits in 2.8–3.4 ms against 97.3–108.6 ms for `boolean[]`)

**Goal:**
- Know BitSet's three fields and their invariants: `words` (the array, whose length × 64 is `size()`), `wordsInUse` (the number of words up to the last non-zero one; `length()`, `hashCode()`, `equals` and `toLongArray` look only at those) and `sizeIsSticky` (true when you asked for a size in the constructor and it hasn't grown since).
- Know the mask tricks the source uses: `1L << i` (Java uses only the low 6 bits of the shift), `-1L << from` and `-1L >>> -to` for ranges, `numberOfTrailingZeros` / `numberOfLeadingZeros` for the next and previous set bits.
- Know the costs that surprise people: one bit at index 10,000,000 allocates a 1.25 MB array; `clone()` trims the array (of the original too) unless the size is sticky; `size()` is capacity, not the number of bits set; `equals` ignores capacity.
- Ready for: "How is BitSet stored?", "What's the difference between `size()`, `length()` and `cardinality()`?", "BitSet or `boolean[]`?", "How does `nextSetBit` work?", "Is BitSet thread-safe?", "How would you store a billion flags?".

**Run:** `javac BitLab.java && java BitLab` on JDK 21 (about 20 s: words and masks, growth, the sticky size, 2,000 random op sequences against `java.util.BitSet` and 13 planted bugs). The timed part: `javac BitTimed.java && java BitTimed` (about 9 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The JDK source isn't on the box (`lib/src.zip` is a broken link), so I read `java.util.BitSet` with `javap -p -constants` (fields and constants: `ADDRESS_BITS_PER_WORD` 6, `words`, `wordsInUse`, `sizeIsSticky`) and `javap -c -p` (the bytecode of `ensureCapacity`, `expandTo`, `initWords`, both constructors, `recalculateWordsInUse`, `clone`, `trimToSize`, `hashCode`, `equals`, `toString`, `valueOf`, `toByteArray`, `get(int, int)`, `nextClearBit`, `set`/`clear`/`flip` and `and`/`or`/`xor`/`andNot`), and wrote `Mini` from it. What I say about the source's comments and history is as I know it.
- `BitLab` printed the same output on 6 runs (md5 `dbf75a3d`), and the pasted output is a 7th.
- **The checks, with the real class as the reference:**
  - **After every operation:** 2,000 random sequences of 40 operations (seeds 101,000 to 102,999, spread by multiplying by a large odd constant) run the same calls on a real `BitSet` and on `Mini`: single-bit and range `set`/`clear`/`flip`, `set(i, boolean)`, `get`, `get(from, to)`, the four next/previous searches, `intersects`, `and`/`or`/`xor`/`andNot` with a second set built the same way in both worlds, `clone`, `equals` and `clear()`. Indexes are mostly below 200 or 1,300, sometimes up to 5,000 (to force growth), sometimes negative or with `from > to` (to force exceptions). After each call the two sets must agree on `toLongArray`, `size()` (so the growth policy and trimming must match), `length()`, `cardinality()`, `hashCode()`, `isEmpty()`, `toByteArray()` and `toString()`; results must be equal, and exceptions of the same class. Sequences start from `new BitSet()`, `new BitSet(n)` or `valueOf` with trailing zero words.
  - **13 planted bugs** in `Mini` must each make at least one sequence differ.
- `BitTimed`'s numbers are ranges over 7 runs (6 before the build plus the one pasted), each the best of 3 or 5 after a warm-up; the counts it prints (primes, bits) are the same every run and are checked between the two representations.
- **What I changed after a run:**
  - The first build didn't compile (I called `size()` on `Object` from `clone()`, and tried to subclass the final `Mini` to show the hash formula; I now compute the formula from `toLongArray()` directly).
  - The first full run ran out of memory on the planted bug `NEXTCLEAR_END_MINUS1`: with it, `toString`'s inner loop (`do ... while (++i != end)`) never meets `end` and appends forever. I added a guard to `Mini.toString` that stops when `end <= i`. It never fires in the real design (for a set bit i, `nextClearBit(i)` is always greater than i), but it is a line the JDK doesn't have.
  - On that run `CLEAR_NO_RECALC` (not shrinking `wordsInUse` after clearing a bit) was caught by only 1 of 2,000 sequences, because random clears rarely hit the last set bit. I made half the single-bit clears clear the highest set bit; it is now caught by 396. The md5 runs were after all three changes.
- It builds on backend Day 71 (bits and binary data: shifts, masks, `BitSet` as a tool), Day 77 (`ArrayList`'s growing array, the same idea for `long[]`), Day 49 (probabilistic data structures: Bloom filters are bit arrays) and LLD Day 82 (Roaring bitmaps: what to use when the bits are sparse).

---

## 1. Simple explanation
> **In one line:** a BitSet is a row of 64-bit numbers used as switches; most operations touch one number, and whole-set operations do 64 switches per instruction.
>
> **Picture:** a hotel with floors of 64 rooms. Room 70 is on floor 1 (70 ÷ 64), sixth from the left (70 mod 64). Each floor has one light panel (a `long`). To check "is anyone in room 70?" you look at one panel. To find the next occupied room you skip dark floors whole and, on a lit floor, read the first lit lamp. To count guests you ask each panel how many lamps are on (`bitCount`).

- **Storage:** `words[i >> 6]`, bit `i & 63`. 8 bits per byte instead of `boolean[]`'s 1, so 8× less memory.
- **Growth:** setting a bit past the end grows the array to max(2 × length, needed), like `ArrayList`.
- **`wordsInUse`:** the words up to the last non-zero one; everything above is zero and ignored by `length`, `equals` and `hashCode`.
- **Bulk operations:** `and`, `or`, `xor`, `cardinality` work a word at a time; that is where BitSet is tens of times faster than a `boolean[]`.

## 2. Key definitions
> **In one line:** words, wordsInUse, sticky size, and the three sizes people mix up.
>
> **Picture:** the hotel's floors, the highest lit floor, and the building permit.

- **`words`:** `long[]`; `size()` = `words.length × 64`, the **capacity**, not anything about which bits are set.
- **`wordIndex(i)`** = `i >> 6`; the bit inside the word is `1L << i` (a `long` shift uses only the low 6 bits of the count, so `1L << 70` = `1L << 6`).
- **`wordsInUse`:** the index of the last non-zero word + 1. Invariant: `words[wordsInUse − 1] != 0` (or `wordsInUse == 0`), and every word at or above `wordsInUse` is zero. `recalculateWordsInUse()` restores it after anything that can clear bits.
- **`length()`:** the highest set bit + 1: `64 × (wordsInUse − 1) + (64 − numberOfLeadingZeros(last word))`.
- **`cardinality()`:** the number of set bits: the sum of `Long.bitCount` over the words in use.
- **`sizeIsSticky`:** true after `new BitSet(nbits)`; cleared when the array has to grow, and false for `new BitSet()` and `valueOf`. `clone()` (and serialization) trim the array to `wordsInUse` when it is false.
- **`ensureCapacity(req)`:** if `words.length < req`, copy to `max(2 × words.length, req)` words and clear `sizeIsSticky`. **`expandTo(wordIndex)`** calls it and raises `wordsInUse`.
- **Range masks:** for `[from, to)`, the first word is masked with `-1L << from` (bits from `from & 63` up) and the last with `-1L >>> -to` (bits below `to & 63`; when `to` is a multiple of 64, `-to & 63` = 0 and the mask is all ones). Words in between are set to all ones or zeros.
- **`hashCode()`:** `h = 1234; for i from wordsInUse − 1 down to 0: h ^= words[i] × (i + 1); return (int) ((h >> 32) ^ h)`.
- **Not thread-safe:** no synchronization; share with a lock or confine to one thread.

## 3. The program: BitSet rebuilt and compared with the JDK
> **In one line:** `Mini` matches `java.util.BitSet` after every one of 80,000 random operations, including its array sizes, and every planted bug breaks that.
>
> **Picture:** two hotels run by two managers, inspected after every check-in and check-out.

```java
import java.util.*;

public class BitLab {                                                           // Backend Day 101: java.util.BitSet rebuilt from its bytecode and compared with the real class
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    static final class Mini implements Cloneable {                             // the same three fields as java.util.BitSet
        long[] words; int wordsInUse = 0; boolean sizeIsSticky = false;
        static int wordIndex(int bit) { return bit >> 6; }
        Mini() { initWords(64); sizeIsSticky = false; }
        Mini(int nbits) { if (nbits < 0) throw new NegativeArraySizeException("nbits < 0: " + nbits); initWords(nbits); sizeIsSticky = true; }
        private Mini(long[] w) { words = w; wordsInUse = w.length; }
        void initWords(int nbits) { words = new long[wordIndex(nbits - 1) + 1]; }
        static Mini valueOf(long[] longs) { int n = longs.length; if (!bug("VALUEOF_NO_TRIM")) while (n > 0 && longs[n - 1] == 0) n--; return new Mini(Arrays.copyOf(longs, n)); }
        void recalculateWordsInUse() { int i; for (i = wordsInUse - 1; i >= 0; i--) if (words[i] != 0) break; wordsInUse = i + 1; }
        void ensureCapacity(int req) { if (words.length < req) { int len = bug("GROW_EXACT") ? req : Math.max(2 * words.length, req); words = Arrays.copyOf(words, len); if (!bug("STICKY_ALWAYS")) sizeIsSticky = false; } }
        void expandTo(int wi) { int req = wi + 1; if (wordsInUse < req) { ensureCapacity(req); wordsInUse = req; } }
        static void checkRange(int from, int to) { if (from < 0) throw new IndexOutOfBoundsException("fromIndex < 0: " + from); if (to < 0) throw new IndexOutOfBoundsException("toIndex < 0: " + to); if (from > to) throw new IndexOutOfBoundsException("fromIndex: " + from + " > toIndex: " + to); }
        static void checkBit(int i) { if (i < 0) throw new IndexOutOfBoundsException("bitIndex < 0: " + i); }
        long lastMask(int to) { return bug("RANGE_SIGNED_SHIFT") ? -1L >> -to : -1L >>> -to; }   // bits below to within its word (to = 64 -> all)
        void set(int i) { checkBit(i); int u = wordIndex(i); expandTo(u); words[u] |= 1L << i; }   // a shift by i uses only i's low 6 bits
        void set(int i, boolean v) { if (v) set(i); else clear(i); }
        void clear(int i) { checkBit(i); int u = wordIndex(i); if (u >= wordsInUse) return; words[u] &= ~(1L << i); if (!bug("CLEAR_NO_RECALC")) recalculateWordsInUse(); }
        void flip(int i) { checkBit(i); int u = wordIndex(i); expandTo(u); words[u] ^= 1L << i; recalculateWordsInUse(); }
        boolean get(int i) { checkBit(i); int u = wordIndex(i); return u < wordsInUse && (words[u] & (1L << i)) != 0; }
        void set(int from, int to) {
            checkRange(from, to); if (from == to) return;
            int su = wordIndex(from), eu = wordIndex(to - 1); expandTo(eu);
            long first = -1L << from, last = lastMask(to);
            if (su == eu) words[su] |= first & last;
            else { words[su] |= first; for (int i = su + 1; i < eu; i++) words[i] = -1L; words[eu] |= last; }
        }
        void set(int from, int to, boolean v) { if (v) set(from, to); else clear(from, to); }
        void clear(int from, int to) {
            checkRange(from, to); if (from == to) return;
            int su = wordIndex(from); if (su >= wordsInUse) return;
            int eu = wordIndex(to - 1); if (eu >= wordsInUse) { to = length(); eu = wordsInUse - 1; }
            long first = -1L << from, last = lastMask(to);
            if (su == eu) words[su] &= ~(first & last);
            else { words[su] &= ~first; for (int i = su + 1; i < eu; i++) words[i] = 0; words[eu] &= ~last; }
            recalculateWordsInUse();
        }
        void flip(int from, int to) {
            checkRange(from, to); if (from == to) return;
            int su = wordIndex(from), eu = wordIndex(to - 1); expandTo(eu);
            long first = -1L << from, last = lastMask(to);
            if (su == eu) words[su] ^= first & last;
            else { words[su] ^= first; for (int i = su + 1; i < eu; i++) words[i] ^= -1L; words[eu] ^= last; }
            recalculateWordsInUse();
        }
        void clear() { while (wordsInUse > 0) words[--wordsInUse] = 0; }
        Mini get(int from, int to) {
            checkRange(from, to); int len = length();
            if (len <= from || from == to) return new Mini(0);
            if (to > len) to = len;
            Mini r = new Mini(to - from); int target = wordIndex(to - from - 1) + 1, src = wordIndex(from);
            boolean aligned = !bug("ALIGNED_AS_UNALIGNED") && (from & 63) == 0;
            for (int i = 0; i < target - 1; i++, src++) r.words[i] = aligned ? words[src] : (words[src] >>> from) | (words[src + 1] << -from);   // << -from: a shift by 64 - from%64
            long last = -1L >>> -to;
            r.words[target - 1] = ((to - 1) & 63) < (from & 63) ? (words[src] >>> from) | ((words[src + 1] & last) << -from) : (words[src] & last) >>> from;
            r.wordsInUse = target; r.recalculateWordsInUse(); return r;
        }
        int nextSetBit(int from) {
            if (from < 0) throw new IndexOutOfBoundsException("fromIndex < 0: " + from);
            int u = wordIndex(from); if (u >= wordsInUse) return -1;
            long w = words[u] & (-1L << from);
            while (true) { if (w != 0) return u * 64 + Long.numberOfTrailingZeros(w); if (++u == wordsInUse) return -1; w = words[u]; }
        }
        int nextClearBit(int from) {
            if (from < 0) throw new IndexOutOfBoundsException("fromIndex < 0: " + from);
            int u = wordIndex(from); if (u >= wordsInUse) return from;
            long w = ~words[u] & (-1L << from);
            while (true) { if (w != 0) return u * 64 + Long.numberOfTrailingZeros(w); if (++u == wordsInUse) return bug("NEXTCLEAR_END_MINUS1") ? wordsInUse * 64 - 1 : wordsInUse * 64; w = ~words[u]; }
        }
        int previousSetBit(int from) {
            if (from < 0) { if (from == -1) return -1; throw new IndexOutOfBoundsException("fromIndex < -1: " + from); }
            int u = wordIndex(from); if (u >= wordsInUse) return length() - 1;
            long w = words[u] & (-1L >>> -(from + 1));
            while (true) { if (w != 0) return (u + 1) * 64 - 1 - Long.numberOfLeadingZeros(w); if (u-- == 0) return -1; w = words[u]; }
        }
        int previousClearBit(int from) {
            if (from < 0) { if (from == -1) return -1; throw new IndexOutOfBoundsException("fromIndex < -1: " + from); }
            int u = wordIndex(from); if (u >= wordsInUse) return from;
            long w = ~words[u] & (-1L >>> -(from + 1));
            while (true) { if (w != 0) return (u + 1) * 64 - 1 - Long.numberOfLeadingZeros(w); if (u-- == 0) return -1; w = ~words[u]; }
        }
        int length() { return wordsInUse == 0 ? 0 : 64 * (wordsInUse - 1) + (64 - Long.numberOfLeadingZeros(words[wordsInUse - 1])); }
        boolean isEmpty() { return wordsInUse == 0; }
        int cardinality() { int s = 0; for (int i = 0; i < wordsInUse; i++) s += Long.bitCount(words[i]); return s; }
        boolean intersects(Mini o) { for (int i = Math.min(wordsInUse, o.wordsInUse) - 1; i >= 0; i--) if ((words[i] & o.words[i]) != 0) return true; return false; }
        void and(Mini o) {
            if (this == o) return;
            if (bug("AND_KEEP_TAIL")) { for (int i = 0; i < Math.min(wordsInUse, o.wordsInUse); i++) words[i] &= o.words[i]; recalculateWordsInUse(); return; }
            while (wordsInUse > o.wordsInUse) words[--wordsInUse] = 0;
            for (int i = 0; i < wordsInUse; i++) words[i] &= o.words[i];
            recalculateWordsInUse();
        }
        void or(Mini o) {
            if (this == o) return;
            int common = Math.min(wordsInUse, o.wordsInUse);
            if (wordsInUse < o.wordsInUse) { ensureCapacity(o.wordsInUse); wordsInUse = o.wordsInUse; }
            for (int i = 0; i < common; i++) words[i] |= o.words[i];
            if (common < o.wordsInUse && !bug("OR_NO_TAIL")) System.arraycopy(o.words, common, words, common, wordsInUse - common);
        }
        void xor(Mini o) {
            int common = Math.min(wordsInUse, o.wordsInUse);
            if (wordsInUse < o.wordsInUse) { ensureCapacity(o.wordsInUse); wordsInUse = o.wordsInUse; }
            for (int i = 0; i < common; i++) words[i] ^= o.words[i];
            if (common < o.wordsInUse) System.arraycopy(o.words, common, words, common, o.wordsInUse - common);
            recalculateWordsInUse();
        }
        void andNot(Mini o) { for (int i = Math.min(wordsInUse, o.wordsInUse) - 1; i >= 0; i--) words[i] &= ~o.words[i]; recalculateWordsInUse(); }
        public int hashCode() {
            long h = 1234;
            for (int i = wordsInUse; --i >= 0; ) h ^= words[i] * (bug("HASH_NO_PLUS1") ? i : i + 1);
            return bug("HASH_NO_FOLD") ? (int) h : (int) ((h >> 32) ^ h);
        }
        public boolean equals(Object x) { if (!(x instanceof Mini o)) return false; if (this == o) return true; if (wordsInUse != o.wordsInUse) return false; for (int i = 0; i < wordsInUse; i++) if (words[i] != o.words[i]) return false; return true; }
        int size() { return words.length * 64; }
        public Mini clone() {
            if (!sizeIsSticky && !bug("NO_TRIM_ON_CLONE")) trimToSize();
            try { Mini r = (Mini) super.clone(); r.words = words.clone(); return r; } catch (CloneNotSupportedException e) { throw new InternalError(e); }
        }
        void trimToSize() { if (wordsInUse != words.length) words = Arrays.copyOf(words, wordsInUse); }
        long[] toLongArray() { return Arrays.copyOf(words, wordsInUse); }
        byte[] toByteArray() {
            int n = wordsInUse; if (n == 0) return new byte[0];
            int len = 8 * (n - 1); for (long x = words[n - 1]; x != 0; x >>>= 8) len++;
            if (bug("TOBYTES_NO_TRIM")) len = 8 * n;
            byte[] b = new byte[len]; int k = 0;
            for (int i = 0; i < n; i++) for (int j = 0; j < 8 && k < len; j++) b[k++] = (byte) (words[i] >>> (8 * j));   // little-endian, the last word only as far as its highest non-zero byte
            return b;
        }
        public String toString() {
            StringBuilder sb = new StringBuilder("{");
            int i = nextSetBit(0);
            if (i != -1) { sb.append(i); while (true) { if (++i < 0) break; if ((i = nextSetBit(i)) < 0) break; int end = nextClearBit(i); if (end <= i) { sb.append(" !broken"); break; } do { sb.append(", ").append(i); } while (++i != end); } }
            return sb.append('}').toString();
        }
    }

    // ---------- comparing with the real class ----------
    static String state(BitSet r) { return Arrays.toString(r.toLongArray()) + "|" + r.size() + "|" + r.length() + "|" + r.cardinality() + "|" + r.hashCode() + "|" + r.isEmpty() + "|" + Arrays.toString(r.toByteArray()) + "|" + r.toString(); }
    static String state(Mini m) { return Arrays.toString(m.toLongArray()) + "|" + m.size() + "|" + m.length() + "|" + m.cardinality() + "|" + m.hashCode() + "|" + m.isEmpty() + "|" + Arrays.toString(m.toByteArray()) + "|" + m.toString(); }
    interface Act { Object run(); }
    static String tryIt(Act a) { try { Object o = a.run(); return String.valueOf(o); } catch (RuntimeException e) { return "threw " + e.getClass().getSimpleName(); } }

    static int hashFormula(long[] w) { long h = 1234; for (int i = w.length; --i >= 0; ) h ^= w[i] * (i + 1); return (int) ((h >> 32) ^ h); }
    static int idx(Random r) { int k = r.nextInt(10); return k < 6 ? r.nextInt(200) : k < 9 ? r.nextInt(1300) : (k == 9 && r.nextInt(8) == 0 ? -1 - r.nextInt(3) : r.nextInt(5000)); }
    static boolean sequence(long seed, int ops) {                               // one random op sequence; false at the first difference
        Random r = new Random(seed);
        int ctor = r.nextInt(3), nb = r.nextInt(700);
        BitSet A = ctor == 0 ? new BitSet() : ctor == 1 ? new BitSet(nb) : BitSet.valueOf(new long[]{r.nextLong(), 0, r.nextInt(3) == 0 ? r.nextLong() : 0, 0});
        Random r2 = new Random(seed); r2.nextInt(3); r2.nextInt(700);
        Mini M = ctor == 0 ? new Mini() : ctor == 1 ? new Mini(nb) : Mini.valueOf(new long[]{r2.nextLong(), 0, r2.nextInt(3) == 0 ? r2.nextLong() : 0, 0});
        BitSet B = new BitSet(); Mini N = new Mini();
        if (!state(A).equals(state(M))) return false;
        for (int s = 0; s < ops; s++) {
            int op = r.nextInt(22), i = idx(r), j = idx(r), lo = Math.min(i, j), hi = Math.max(i, j); boolean v = r.nextBoolean();
            if (op == 1 && v && A.length() > 0) i = A.length() - 1;                // half the single clears hit the highest set bit, so the top word can empty
            if (r.nextInt(20) == 0) { int t = lo; lo = hi; hi = t; }               // sometimes from > to: both must throw
            final int fi = i, flo = lo, fhi = hi;
            String x, y;
            switch (op) {
                case 0 -> { x = tryIt(() -> { A.set(fi); return ""; }); y = tryIt(() -> { M.set(fi); return ""; }); }
                case 1 -> { x = tryIt(() -> { A.clear(fi); return ""; }); y = tryIt(() -> { M.clear(fi); return ""; }); }
                case 2 -> { x = tryIt(() -> { A.flip(fi); return ""; }); y = tryIt(() -> { M.flip(fi); return ""; }); }
                case 3 -> { x = tryIt(() -> { A.set(flo, fhi); return ""; }); y = tryIt(() -> { M.set(flo, fhi); return ""; }); }
                case 4 -> { x = tryIt(() -> { A.clear(flo, fhi); return ""; }); y = tryIt(() -> { M.clear(flo, fhi); return ""; }); }
                case 5 -> { x = tryIt(() -> { A.flip(flo, fhi); return ""; }); y = tryIt(() -> { M.flip(flo, fhi); return ""; }); }
                case 6 -> { x = tryIt(() -> { A.set(fi, v); return ""; }); y = tryIt(() -> { M.set(fi, v); return ""; }); }
                case 7 -> { x = tryIt(() -> A.get(fi)); y = tryIt(() -> M.get(fi)); }
                case 8 -> { x = tryIt(() -> { BitSet g = A.get(flo, fhi); return state(g) + "#" + ((BitSet) g.clone()).size(); }); y = tryIt(() -> { Mini g = M.get(flo, fhi); return state(g) + "#" + g.clone().size(); }); }
                case 9 -> { x = tryIt(() -> A.nextSetBit(fi)); y = tryIt(() -> M.nextSetBit(fi)); }
                case 10 -> { x = tryIt(() -> A.nextClearBit(fi)); y = tryIt(() -> M.nextClearBit(fi)); }
                case 11 -> { x = tryIt(() -> A.previousSetBit(fi)); y = tryIt(() -> M.previousSetBit(fi)); }
                case 12 -> { x = tryIt(() -> A.previousClearBit(fi)); y = tryIt(() -> M.previousClearBit(fi)); }
                case 13 -> { x = A.intersects(B) + ""; y = M.intersects(N) + ""; }
                case 14 -> { A.and(B); M.and(N); x = y = ""; }
                case 15 -> { A.or(B); M.or(N); x = y = ""; }
                case 16 -> { A.xor(B); M.xor(N); x = y = ""; }
                case 17 -> { A.andNot(B); M.andNot(N); x = y = ""; }
                case 18 -> { x = state((BitSet) A.clone()); y = state(M.clone()); }  // clone may trim the original's array too
                case 19 -> { x = A.equals(B) + "" + A.equals(A.clone()); y = M.equals(N) + "" + M.equals(M.clone()); }
                case 20 -> { if (v) { A.clear(); M.clear(); } x = y = ""; }
                default -> { x = tryIt(() -> { B.set(flo, fhi); return ""; }); y = tryIt(() -> { N.set(flo, fhi); return ""; }); if (r.nextBoolean()) { B.clear(fi % 300 < 0 ? 0 : fi % 300); N.clear(fi % 300 < 0 ? 0 : fi % 300); } }
            }
            if (!x.equals(y) || !state(A).equals(state(M)) || !state(B).equals(state(N))) return false;
        }
        return true;
    }
    static int randomChecks() { int bad = 0; for (int c = 0; c < 2000; c++) if (!sequence((101_000L + c) * 0x9E3779B97F4A7C15L, 40)) bad++; return bad; }

    public static void main(String[] args) {
        System.out.println("== 1. Words and masks ==");
        BitSet b = new BitSet(); b.set(3); b.set(64); b.set(70, 75);
        System.out.printf("  set 3, 64 and 70..74: words %s, length %d, cardinality %d, size %d, toString %s%n", Arrays.toString(b.toLongArray()), b.length(), b.cardinality(), b.size(), b);
        System.out.printf("  bit 3 lives in word 3 >> 6 = %d as 1L << 3 = %d; bit 64 in word %d as 1L << 64 = 1L << 0 = %d (shifts use the low 6 bits)%n", 3 >> 6, 1L << 3, 64 >> 6, 1L << 64);
        System.out.printf("  range masks for set(70, 75): -1L << 70 = 0x%016x, -1L >>> -75 = 0x%016x, both = 0x%016x%n", -1L << 70, -1L >>> -75, (-1L << 70) & (-1L >>> -75));
        System.out.printf("  toByteArray: %s (little-endian, trimmed after the highest non-zero byte)%n", Arrays.toString(b.toByteArray()));
        System.out.printf("  hashCode: %d; from the formula h = 1234 ^ w[i]*(i+1) folded: %d%n", b.hashCode(), hashFormula(b.toLongArray()));
        System.out.println("\n== 2. Growth: the array doubles, or grows to what is needed ==");
        BitSet g = new BitSet(); StringBuilder sb = new StringBuilder("  default BitSet, size after set(i):");
        for (int i : new int[]{0, 63, 64, 128, 200, 300, 1000, 5000, 100_000}) { g.set(i); sb.append(String.format(" %d->%d", i, g.size())); }
        System.out.println(sb);
        System.out.printf("  new BitSet(100).size() = %d, new BitSet(0).size() = %d, new BitSet(1).size() = %d%n", new BitSet(100).size(), new BitSet(0).size(), new BitSet(1).size());
        BitSet far = new BitSet(); far.set(10_000_000);
        System.out.printf("  one bit at 10,000,000: size %,d bits = %,d longs = %,d bytes of array%n", far.size(), far.size() / 64, far.size() / 8);
        System.out.println("\n== 3. sizeIsSticky: when clone() trims the array ==");
        BitSet s1 = new BitSet(1000); s1.set(5);
        BitSet s2 = new BitSet(); s2.set(999); s2.clear(999); s2.set(5);
        BitSet s3 = new BitSet(1000); s3.set(5000); s3.clear(5000); s3.set(5);
        System.out.printf("  new BitSet(1000), set 5:            size %5d, clone size %5d (sticky: the caller asked for this size)%n", s1.size(), ((BitSet) s1.clone()).size());
        System.out.printf("  new BitSet(), set 999, clear, set 5: size %5d, clone size %5d (not sticky: trimmed to wordsInUse)%n", s2.size(), ((BitSet) s2.clone()).size());
        System.out.printf("  new BitSet(1000), set 5000, clear:   size %5d, clone size %5d (growing cleared the sticky flag)%n", s3.size(), ((BitSet) s3.clone()).size());
        System.out.printf("  after cloning, the originals: %d, %d, %d (clone() trims the original too)%n", s1.size(), s2.size(), s3.size());
        System.out.printf("  equals ignores capacity: %b; valueOf(new long[]{5, 0, 0}).size() = %d%n", s1.equals(s2) && s2.equals(s3), BitSet.valueOf(new long[]{5, 0, 0}).size());
        System.out.println("\n== 4. Random op sequences against java.util.BitSet ==");
        System.out.printf("  real rebuild: %,d of 2,000 sequences of 40 ops differ (after every op: words, size, length, cardinality, hashCode, bytes, toString, results, exceptions)%n", randomChecks());
        String[] bugs = {"GROW_EXACT", "STICKY_ALWAYS", "NO_TRIM_ON_CLONE", "CLEAR_NO_RECALC", "HASH_NO_PLUS1", "HASH_NO_FOLD", "ALIGNED_AS_UNALIGNED", "RANGE_SIGNED_SHIFT", "AND_KEEP_TAIL", "OR_NO_TAIL", "NEXTCLEAR_END_MINUS1", "VALUEOF_NO_TRIM", "TOBYTES_NO_TRIM"};
        int caught = 0;
        for (String x : bugs) { BUGS.add(x); int rc = randomChecks(); BUGS.clear(); if (rc > 0) caught++; System.out.printf("  planted bug %-21s %,5d of 2,000 sequences differ%n", x, rc); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. Words and masks ==
  set 3, 64 and 70..74: words [8, 1985], length 75, cardinality 7, size 128, toString {3, 64, 70, 71, 72, 73, 74}
  bit 3 lives in word 3 >> 6 = 0 as 1L << 3 = 8; bit 64 in word 1 as 1L << 64 = 1L << 0 = 1 (shifts use the low 6 bits)
  range masks for set(70, 75): -1L << 70 = 0xffffffffffffffc0, -1L >>> -75 = 0x00000000000007ff, both = 0x00000000000007c0
  toByteArray: [8, 0, 0, 0, 0, 0, 0, 0, -63, 7] (little-endian, trimmed after the highest non-zero byte)
  hashCode: 2904; from the formula h = 1234 ^ w[i]*(i+1) folded: 2904

== 2. Growth: the array doubles, or grows to what is needed ==
  default BitSet, size after set(i): 0->64 63->64 64->128 128->256 200->256 300->512 1000->1024 5000->5056 100000->100032
  new BitSet(100).size() = 128, new BitSet(0).size() = 0, new BitSet(1).size() = 64
  one bit at 10,000,000: size 10,000,064 bits = 156,251 longs = 1,250,008 bytes of array

== 3. sizeIsSticky: when clone() trims the array ==
  new BitSet(1000), set 5:            size  1024, clone size  1024 (sticky: the caller asked for this size)
  new BitSet(), set 999, clear, set 5: size  1024, clone size    64 (not sticky: trimmed to wordsInUse)
  new BitSet(1000), set 5000, clear:   size  5056, clone size    64 (growing cleared the sticky flag)
  after cloning, the originals: 1024, 64, 64 (clone() trims the original too)
  equals ignores capacity: true; valueOf(new long[]{5, 0, 0}).size() = 64

== 4. Random op sequences against java.util.BitSet ==
  real rebuild: 0 of 2,000 sequences of 40 ops differ (after every op: words, size, length, cardinality, hashCode, bytes, toString, results, exceptions)
  planted bug GROW_EXACT            1,066 of 2,000 sequences differ
  planted bug STICKY_ALWAYS           495 of 2,000 sequences differ
  planted bug NO_TRIM_ON_CLONE      1,604 of 2,000 sequences differ
  planted bug CLEAR_NO_RECALC         396 of 2,000 sequences differ
  planted bug HASH_NO_PLUS1         2,000 of 2,000 sequences differ
  planted bug HASH_NO_FOLD          1,999 of 2,000 sequences differ
  planted bug ALIGNED_AS_UNALIGNED     15 of 2,000 sequences differ
  planted bug RANGE_SIGNED_SHIFT    1,994 of 2,000 sequences differ
  planted bug AND_KEEP_TAIL         1,220 of 2,000 sequences differ
  planted bug OR_NO_TAIL              583 of 2,000 sequences differ
  planted bug NEXTCLEAR_END_MINUS1    455 of 2,000 sequences differ
  planted bug VALUEOF_NO_TRIM         664 of 2,000 sequences differ
  planted bug TOBYTES_NO_TRIM       2,000 of 2,000 sequences differ
  13/13 planted bugs caught
```

**What the output shows:**
- **Part 1, words and masks:** bits 3, 64 and 70–74 are words `[8, 1985]` (8 = bit 3 of word 0; 1985 = 0b11111000001: bit 0 of word 1 is index 64, bits 6–10 are 70–74). `length()` 75, `cardinality()` 7, `size()` 128 (two words: the default array of one word doubled). The range masks for `set(70, 75)` are `0x...ffc0` (bits 6 and up) and `0x7ff` (bits below 11); their `and` is `0x7c0`. `toByteArray` is little-endian and stops after the highest non-zero byte, so 10 bytes, not 16. The hash formula reproduces `hashCode()`.
- **Part 2, growth:** a default BitSet starts with one word (64 bits); setting bit 64 doubles it to 128, bit 128 to 256, bit 300 to 512, bit 1,000 to 1,024. Bit 5,000 needs 79 words, more than double 16, so it grows to exactly 79 (5,056 bits); bit 100,000 to exactly 1,563 words. `new BitSet(100)` reserves 2 words, `new BitSet(0)` none. One bit at index 10,000,000 costs a 1,250,008-byte array: BitSet is for dense, smallish ranges.
- **Part 3, sticky size:** `new BitSet(1000)` keeps its 1,024 bits through `clone()`, because the caller asked for them. A default BitSet that once held bit 999 is trimmed to 64 bits by `clone()`, and so is the original (`clone()` calls `trimToSize()` on `this` before copying). A sized BitSet that had to grow lost its stickiness and is trimmed too. `equals` compares only the words in use, so all three are equal; `valueOf` drops trailing zero words.
- **Part 4:** all 2,000 sequences matched after every operation; each planted bug changed between 15 and 2,000 of them. The rarest, `ALIGNED_AS_UNALIGNED` (15), needs `get(from, to)` with `from` a multiple of 64 on a set with bits past the first word; there, the "unaligned" formula `(w >>> from) | (next << -from)` becomes `w | next` because both shifts are by 0 (mod 64), which is exactly why the source special-cases aligned copies.

## 4. Timed: BitSet against boolean[]
> **In one line:** about the same for one-bit-at-a-time work, much faster for anything that can use whole words, and 8× smaller.
>
> **Picture:** reading 64 lamps on one panel at once instead of walking past 64 separate light switches.

```java
import java.util.*;

public class BitTimed {                                                         // Backend Day 101: timed - BitSet against boolean[] (numbers vary run to run, counts don't)
    static double best(Runnable r, int reps) { double b = 1e18; for (int i = 0; i < reps + 1; i++) { long t = System.nanoTime(); r.run(); double ms = (System.nanoTime() - t) / 1e6; if (i > 0) b = Math.min(b, ms); } return b; }
    static int primesBits, primesBools; static long sink;
    public static void main(String[] args) {
        int N = 50_000_000;
        System.out.printf("== 1. Sieve of Eratosthenes below %,d ==%n", N);
        double tb = best(() -> { BitSet comp = new BitSet(N); for (int p = 2; (long) p * p < N; p = comp.nextClearBit(p + 1)) for (int m = p * p; m < N; m += p) comp.set(m); primesBits = N - 2 - comp.cardinality(); }, 3);
        double tz = best(() -> { boolean[] comp = new boolean[N]; for (int p = 2; (long) p * p < N; p++) if (!comp[p]) for (int m = p * p; m < N; m += p) comp[m] = true; int c = 0; for (int i = 2; i < N; i++) if (!comp[i]) c++; primesBools = c; }, 3);
        System.out.printf("  primes found: BitSet %,d, boolean[] %,d; memory %,d bytes vs %,d bytes (8x less)%n", primesBits, primesBools, (long) N / 8, (long) N);
        System.out.printf("  time: BitSet %.1f ms, boolean[] %.1f ms%n", tb, tz);
        int M = 64_000_000; Random r = new Random(101);
        long[] wa = new long[M / 64], wb = new long[M / 64]; for (int i = 0; i < wa.length; i++) { wa[i] = r.nextLong(); wb[i] = r.nextLong(); }
        BitSet A = BitSet.valueOf(wa), B = BitSet.valueOf(wb);
        boolean[] a = new boolean[M], b = new boolean[M]; for (int i = 0; i < M; i++) { a[i] = A.get(i); b[i] = B.get(i); }
        System.out.printf("%n== 2. Bulk operations on %,d random bits ==%n", M);
        double tAnd = best(() -> { BitSet c = (BitSet) A.clone(); c.and(B); sink += c.cardinality(); }, 5);
        double tAndB = best(() -> { boolean[] c = a.clone(); for (int i = 0; i < M; i++) c[i] &= b[i]; int k = 0; for (boolean x : c) if (x) k++; sink += k; }, 5);
        BitSet c = (BitSet) A.clone(); c.and(B); int k = 0; for (int i = 0; i < M; i++) if (a[i] && b[i]) k++;
        System.out.printf("  and + count: BitSet %.1f ms, boolean[] %.1f ms (both count %,d bits)%n", tAnd, tAndB, c.cardinality() == k ? k : -1);
        double tCard = best(() -> sink += A.cardinality(), 5);
        double tCardB = best(() -> { int n = 0; for (boolean x : a) if (x) n++; sink += n; }, 5);
        System.out.printf("  count only: BitSet.cardinality %.2f ms (Long.bitCount per word), boolean[] loop %.1f ms%n", tCard, tCardB);
        BitSet sparse = new BitSet(M); for (int i = 0; i < M; i += 1000 + r.nextInt(7)) sparse.set(i);
        boolean[] sp = new boolean[M]; for (int i = sparse.nextSetBit(0); i >= 0; i = sparse.nextSetBit(i + 1)) sp[i] = true;
        double tIt = best(() -> { long s = 0; for (int i = sparse.nextSetBit(0); i >= 0; i = sparse.nextSetBit(i + 1)) s += i; sink += s; }, 5);
        double tItB = best(() -> { long s = 0; for (int i = 0; i < M; i++) if (sp[i]) s += i; sink += s; }, 5);
        System.out.printf("  visit the %,d set bits of a sparse set (1 in about 1,003): nextSetBit %.2f ms, boolean[] scan %.1f ms%n", sparse.cardinality(), tIt, tItB);
        double tSet = best(() -> { BitSet x = new BitSet(); Random q = new Random(5); for (int i = 0; i < 10_000_000; i++) x.set(q.nextInt(M)); sink += x.size(); }, 3);
        double tSetB = best(() -> { boolean[] x = new boolean[M]; Random q = new Random(5); for (int i = 0; i < 10_000_000; i++) x[q.nextInt(M)] = true; sink += x.length; }, 3);
        System.out.printf("  10,000,000 random set(i) into an empty set: BitSet %.1f ms, boolean[] %.1f ms%n", tSet, tSetB);
        System.out.println("  (sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
== 1. Sieve of Eratosthenes below 50,000,000 ==
  primes found: BitSet 3,001,134, boolean[] 3,001,134; memory 6,250,000 bytes vs 50,000,000 bytes (8x less)
  time: BitSet 177.7 ms, boolean[] 239.7 ms

== 2. Bulk operations on 64,000,000 random bits ==
  and + count: BitSet 2.9 ms, boolean[] 100.1 ms (both count 16,001,384 bits)
  count only: BitSet.cardinality 0.28 ms (Long.bitCount per word), boolean[] loop 49.3 ms
  visit the 63,809 set bits of a sparse set (1 in about 1,003): nextSetBit 0.74 ms, boolean[] scan 16.2 ms
  10,000,000 random set(i) into an empty set: BitSet 265.7 ms, boolean[] 768.8 ms
  (sink true)
```

- **Sieve:** both found 3,001,134 primes below 50 million; the BitSet took 177.7–214.1 ms against 217.6–241.8 ms for `boolean[]`, in 6.25 MB instead of 50 MB. One-bit operations cost about the same (a shift and an `or` against a byte store); the smaller footprint fits caches better.
- **`and` + count over 64 million bits:** 2.8–3.4 ms against 97.3–108.6 ms: one `long` `and` replaces 64 byte `and`s, and `cardinality()` is one `Long.bitCount` (a single `popcnt` instruction on x86, as I know HotSpot's intrinsic) per word. Counting alone: 0.24–0.29 ms against 48.3–52.0 ms.
- **Sparse iteration:** visiting 63,809 set bits with `nextSetBit` took 0.64–0.92 ms against 11.5–17.9 ms for scanning a `boolean[]`: empty words are skipped 64 bits at a time and `numberOfTrailingZeros` jumps straight to the bit.
- **Random `set(i)`:** 256.3–286.7 ms against 768.8–1031.9 ms for 10 million random positions: the BitSet's 8 MB array stays in cache far better than the 64 MB `boolean[]`. (The BitSet started empty and grew by doubling to 64 million bits on the way.)

## 5. Patterns in production practice
> **In one line:** use BitSet for dense flags over a known range of small integers; reach for something else when the range is huge and sparse, or when threads share it.
>
> **Picture:** the hotel works when rooms are numbered 0 to a few million and many are occupied.

- **Good fits:** visited flags in graph searches over int ids; sieves; feature or permission masks over a fixed list; set algebra over row ids (an in-memory filter index: one BitSet per value, `and` them for a query); Bloom filter bit arrays (Day 49).
- **Presize when you know the range:** `new BitSet(n)` avoids the doubling copies and keeps the size through `clone()`.
- **Sparse or huge ranges:** one bit at 2 billion costs 256 MB; use a `HashSet<Integer>` for a few values, or Roaring bitmaps (LLD Day 82) for many values spread over a large range.
- **Concurrency:** not thread-safe and no atomic variants in the JDK; for concurrent flags use `AtomicLongArray` with your own masks (CAS per word) or a lock around the BitSet.
- **Persisting:** `toLongArray`/`valueOf(long[])` or `toByteArray`/`valueOf(byte[])` (little-endian, trailing zero bytes dropped); store the logical length separately if trailing zeros matter.
- **Streams:** `stream()` gives the set indexes as an `IntStream`, in order.

## 6. Java built-ins used today, explained
> **In one line:** the bit tricks under BitSet and what each costs.
>
> **Picture:** the electrician's toolbox.

| Built-in | Use inside BitSet | Cost |
|---|---|---|
| `1L << i`, `-1L << from`, `-1L >>> -to` | the bit and the range masks; shift counts are taken mod 64 | 1 instruction |
| `Long.numberOfTrailingZeros` | `nextSetBit`, `nextClearBit` (on `~word`) | an intrinsic (`tzcnt`/`bsf`), O(1) |
| `Long.numberOfLeadingZeros` | `length()`, `previousSetBit` | an intrinsic (`lzcnt`/`bsr`), O(1) |
| `Long.bitCount` | `cardinality()` | an intrinsic (`popcnt`), O(1) per word |
| `Arrays.copyOf(long[], n)` | `ensureCapacity`, `trimToSize`, `toLongArray` | O(n) |
| `System.arraycopy` | `or`/`xor` copying the other set's extra words | O(n) |
| `ByteBuffer.wrap(...).order(LITTLE_ENDIAN).putLong` | `toByteArray` | O(n) |
| `long[].clone()` | `clone()` copies the (possibly trimmed) array | O(n) |
| `BitSet` operations | `get`/`set`/`clear`/`flip(i)` O(1) amortized; ranges O(words); `and`/`or`/`xor`/`cardinality`/`equals`/`hashCode` O(wordsInUse); `nextSetBit` O(words skipped) | memory: `length` ÷ 8 bytes, rounded up to words, up to 2× slack |

## 7. Common mistakes
> **In one line:** confusing the three sizes, and using a dense structure for sparse data.
>
> **Picture:** counting the hotel's rooms when asked how many guests there are.

1. **`size()` as the number of elements:** it is capacity in bits; the count is `cardinality()`, the highest bit + 1 is `length()`.
2. **One huge index:** `set(2_000_000_000)` allocates about 250 MB.
3. **Sharing a BitSet between threads** without a lock: lost updates (two threads `or` into the same word).
4. **Iterating with `for (int i = 0; i < size(); i++) if (get(i))`** instead of `nextSetBit`: scans capacity, including empty words.
5. **Expecting `toByteArray().length` to be fixed:** trailing zero bytes are dropped; a fixed-width format needs its own length.
6. **`nextSetBit(i + 1)` overflow at `Integer.MAX_VALUE`:** the documented loop checks `if (i == Integer.MAX_VALUE) break;`.
7. **Negative indexes:** `IndexOutOfBoundsException`; `previousSetBit(-1)` is the exception to the exception (returns −1, so loops can end there).
8. **Assuming `clone()` leaves the original untouched internally:** it may trim the original's array (harmless, but `size()` changes).
9. **`boolean[]` "because it's simpler"** for big sets with bulk operations: 8× the memory and tens of times slower `and`/count.
10. **Comparing BitSets of different logical lengths** with `equals` and expecting trailing zeros to matter: they don't.

## 8. Every-corner checklist
> **In one line:** say these before you finish.
>
> **Picture:** the hotel inspector's list.

- [ ] `words`, `i >> 6`, `1L << i` (shift mod 64).
- [ ] `wordsInUse` and its invariant; `recalculateWordsInUse` after clears, `and`, `xor`, `andNot`, `flip`.
- [ ] Growth: max(2 × length, needed); the cost of one far bit.
- [ ] `size()` vs `length()` vs `cardinality()`.
- [ ] `sizeIsSticky` and `clone()` trimming; `valueOf` trimming.
- [ ] Range masks, including `to` on a word boundary.
- [ ] `nextSetBit`/`nextClearBit`/`previous...` with `numberOfTrailingZeros`/`LeadingZeros`; `previousSetBit(-1)`.
- [ ] `hashCode` formula; `equals` ignores capacity.
- [ ] `toByteArray` little-endian and trimmed.
- [ ] Not thread-safe; alternatives for sparse data (Roaring) and concurrent flags (`AtomicLongArray`).

## 9. Interview questions with answers
> **In one line:** 30-second answers.
>
> **Picture:** the senior engineer's quiz.

1. **How is a BitSet stored?** A `long[]`; bit i is bit `i & 63` of word `i >> 6`; plus `wordsInUse` (words up to the last non-zero) and `sizeIsSticky`.
2. **`size()`, `length()`, `cardinality()`?** Capacity in bits (array length × 64); highest set bit + 1; number of set bits.
3. **How does it grow?** To max(2 × current words, needed words), like `ArrayList`; set bit 5,000 on a 16-word set and it jumps straight to 79 words.
4. **How does `nextSetBit` work?** Mask off the bits below `from` in its word, then skip zero words; in the first non-zero word, `numberOfTrailingZeros` gives the bit.
5. **Why is `cardinality()` so fast?** One `Long.bitCount` per word, compiled to a `popcnt` instruction: 64 million bits in 0.24–0.29 ms here.
6. **BitSet or `boolean[]`?** BitSet: 8× less memory and word-at-a-time bulk operations (2.8–3.4 vs 97.3–108.6 ms for `and` + count). `boolean[]` mainly when several threads write different elements without a lock: separate array elements never interfere, while two bits in one `long` do (or use `AtomicLongArray` with masks, which stays compact).
7. **Is BitSet thread-safe?** No; two threads setting different bits in the same word can lose one update. Use a lock, confinement, or `AtomicLongArray` with CAS.
8. **Why does `clone()` change the original's `size()`?** If the size isn't sticky (you didn't pass one to the constructor, or it grew), `clone()` first trims the original's array to `wordsInUse`.
9. **How would you store which of 2 billion users clicked today?** If many did, a 250 MB BitSet (or an array of them by range); if few did, a Roaring bitmap, which compresses sparse and run-heavy ranges and still supports fast `and`/`or`.
10. **What's special about `set(from, to)` masks?** First word `-1L << from`, last word `-1L >>> -to` (shift counts mod 64 make the full-word case work), all ones in between, and one combined mask when both ends are in the same word.

## 10. Scenario-based questions
> **In one line:** what you'd do.
>
> **Picture:** the incident channel.

1. **"A service's heap jumped by 250 MB after a deploy."** Someone did `bits.set(userId)` with ids near 2 billion; switch to a Roaring bitmap or a `HashSet` for sparse ids, or offset ids into a dense range.
2. **"A filter index over 50 million rows is slow."** It loops over `boolean[]`s; store one BitSet per value and `and` them; count with `cardinality()`, iterate with `nextSetBit`.
3. **"Flags set by worker threads go missing."** A shared BitSet without a lock; use `AtomicLongArray` (CAS on `words[i >> 6] | 1L << i`), per-thread BitSets merged with `or` at the end, or a lock.
4. **"Serialized BitSets have different lengths for 'the same' schema."** `toByteArray` drops trailing zero bytes; store the bit length alongside, or pad on read.
5. **"Memory per cached BitSet is twice what we expected."** Growth doubling left slack; presize with `new BitSet(n)`, or `clone()` a non-sticky one to trim it before caching.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-101-practice-problems.md](day-101-practice-problems.md): twelve problems: word index and mask, growth sizes, range masks, `nextSetBit` on words, `previousSetBit`, `length` and `wordsInUse`, `hashCode`, `toByteArray`, `get(from, to)` with shifts, `and`/`or` on word arrays, sticky size and `clone()`, and a sieve count.
- **Quick revision:**
  - `long[] words`; bit i → word `i >> 6`, mask `1L << i`; `wordsInUse` = last non-zero word + 1.
  - `size()` capacity; `length()` highest bit + 1; `cardinality()` bits set (`bitCount`).
  - Growth max(2×, needed); one far bit is expensive; presize with `new BitSet(n)` (sticky).
  - `clone()` trims non-sticky arrays, the original's too; `equals`/`hashCode` ignore capacity.
  - Ranges: `-1L << from`, `-1L >>> -to`; `get(from, to)` special-cases word-aligned `from`.
  - Bulk ops 64 bits at a time: `and` + count 2.8–3.4 ms vs 97.3–108.6 ms for `boolean[]`; 8× less memory.
  - Not thread-safe; sparse data → Roaring; concurrent flags → `AtomicLongArray`.
