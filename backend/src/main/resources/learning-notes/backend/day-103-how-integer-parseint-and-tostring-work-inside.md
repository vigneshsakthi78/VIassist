# Backend Day 103: How Integer.parseInt and Integer.toString Work Inside (`parseInt` reads the digits left to right and builds the number **negatively**, because −2,147,483,648 has no positive twin; two precomputed limits, `multmin` and `limit`, catch overflow **before** it happens; `Character.digit` decides what a digit is, so Arabic-Indic and fullwidth digits parse too. `toString` first counts the characters (`stringSize`), then fills a byte array **from the right, two digits per division by 100** using two 100-entry tables, again working with negative numbers. `toHexString` uses shifts and masks instead of division. Rebuilt from the JDK 21 bytecode and checked against the real classes and against Python.)

**Goal:**
- Know `parseInt`'s exact rules: an optional `+` or `-`, then at least one digit, nothing else (no spaces, no `_`, no `0x`), the value must fit in an `int`, and every failure is a `NumberFormatException` with the message `For input string: "…"` (plus ` under radix N` when the radix isn't 10).
- Know **why** it accumulates negatively, what `multmin` and `limit` are, and be able to run the loop by hand on `"2147483648"` and `"-2147483648"`.
- Know how `toString(int)` produces the characters (size first, two digits per step, a tables lookup instead of `% 10`), how `toString(i, radix)` and `toHexString` differ (sign versus raw bits), and what an invalid radix does in each method (throws in `parseInt`, silently means 10 in `toString`).
- Know the traps and costs: parse-and-catch is about 17–19× slower than checking first when most inputs are bad; `String.format("%d")` is about 4–5× slower than `"" + i`; `Math.abs(Integer.MIN_VALUE)` is negative; `parseInt` accepts non-ASCII digits; `parseUnsignedInt("4294967295")` returns −1.
- Ready for: "Implement atoi / `parseInt`", "How do you detect overflow without a `long`?", "Why is `Math.abs(Integer.MIN_VALUE)` negative?", "How does `Integer.toString` work?", "What does `parseInt(\" 42\")` do?", "Fastest way to turn an int into a String?".

**Run:** `javac IntLab.java && java IntLab` on JDK 21 (about 17 s: hand cases, the limits and loop traces, `toString` internals, `Character.digit` counts, 300,000 random cases against the real classes, and 11 planted bugs each re-run on all 300,000). The timed part uses the lab's classes: `javac IntLab.java IntTimed.java && java IntTimed` (about 11 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The JDK source isn't on the box. I read `java.lang.Integer` with `javap -c -p` (the bytecode of `parseInt(String, int)`, `parseUnsignedInt(String, int)`, `toString(int)`, `getChars`, `stringSize`, `toString(int, int)`, `toUnsignedString0` and `formatUnsignedInt`) and `NumberFormatException.forInputString`, and skimmed `Long.parseLong` (the same limits and steps with `long`). The rebuild follows that bytecode; the only JDK call it keeps is `Character.digit` (Unicode tables).
- **Where the rebuild is mine, not the JDK's:** `toUnsignedString` (the JDK widens to `long` and calls `Long.toString`; I wrote a simple loop), and the last step of `toString` (the JDK wraps the byte array in a `String` without copying, through a package-private constructor; I call `new String(bytes, ISO_8859_1)`, which copies). Both give the same strings.
- `IntLab` printed the same output on 6 runs (md5 `4c5faf32`), and the pasted output is a 7th.
- **The checks, with the real classes as the reference:**
  - **30 hand cases** of `parseInt`: value or exception class and message; the rebuild agrees on all 30.
  - **300,000 random cases** (seeds 103,000 to 402,999, spread by multiplying by a large odd constant). Each draws a radix (mostly 10 and 16, 1 in 20 invalid) and a string: a boundary value (0, ±1, `Integer.MIN/MAX_VALUE`, 2³², `Long.MIN/MAX_VALUE` and their neighbours, powers of ten, random ints and longs) written in that radix, sometimes with `+`, leading zeros or upper case, sometimes edited, or random characters from a pool that includes Arabic-Indic, Devanagari and fullwidth digits, fullwidth letters, `²`, `Ⅷ` and a math-bold digit (2 chars). The rebuild's `parseInt`, `parseUnsignedInt` and `parseLong` must give the same value or the same exception and message as the real ones, and its `toString`, `toString(radix)`, hex, octal, binary, unsigned and `stringSize` the same strings for a random boundary int.
  - **11 planted bugs** in the rebuild must each change at least one case.
- **A second, independent check, with Python:** `java IntLab dump 20000` prints what the **real** classes return for 20,000 more random strings and ints (`parseInt`, `parseUnsignedInt`, `Long.parseLong`, and the five `toString` forms), plus `Character.digit(c, 36)` for all 65,536 chars. `xcheck.py` recomputes everything with Python's unlimited integers (so no overflow tricks at all) and `unicodedata` for the digit rule. **0 differences** on the first run, and 0 of 65,536 for `Character.digit`, even though Python's tables are Unicode 15.1 and Java 21's are 15.0 (as I know it). The script and its output are in section 3.
- `IntTimed`'s numbers are ranges over 7 runs (6 plus the one pasted), each the best of 5 after 3 warm-up rounds; the parsers' agreement line is the same on every run.
- **What I changed after a run:**
  - The loop trace in part 2 first showed only a successful parse; I added two failing ones (`2147483648` stopped by `limit`, `9999999999` stopped by `multmin`), because the stops are the point.
  - The dump first printed outcomes as plain text; a string with half a surrogate pair in its message can't be written as UTF-8, so I made the dump print the outcome's UTF-16 units in hex.
  - In `IntTimed`, `HexFormat.toHexDigits` first took 3.4–3.7 ms against 13 ms for `toHexString`. The loop used only the result's length, and that length is always 8, so the JIT could skip building the String (my guess; I didn't check the compiled code). I changed the `toString` and hex loops to store every result in an array, which forces the String to be built; then it took 12.3–13.5 ms.
  - The md5 runs were after all of these.
- It builds on backend Day 71 (bits and binary data: two's complement), Day 93 (how `String` and `StringBuilder` work inside: Latin-1 byte arrays, `append(int)`), Day 98 (autoboxing and the `Integer` cache: `valueOf`), Day 39 (Unicode) and Day 42 (money and `BigDecimal`).

---

## 1. Simple explanation
> **In one line:** `parseInt` multiplies by the radix and subtracts each digit, checking before every step that the next step can't overflow; `toString` divides by 100 and looks up two characters at a time, filling the array from the end.
>
> **Picture:** a cashier counting coins into a jar that holds exactly 2,147,483,647 cents (or 2,147,483,648 cents of debt). Before each handful goes in, the cashier checks the label "stop multiplying above this" (`multmin`) and "stop adding above this" (`limit`). Counting debts is safer because the debt jar is one cent bigger, so the cashier counts everything as debt and flips the sign at the end.

**Why negative?** An `int` holds −2,147,483,648 to +2,147,483,647. The negative side is one larger. If you parse `"-2147483648"` by building +2,147,483,648 and negating, the positive value doesn't fit. Building −2, −21, −214, … −2,147,483,648 always fits. For a positive input the limit is −2,147,483,647, so the final negation is safe.

**Dry run: `parseInt("-123")`**

| Step | char | digit | check `result < multmin` (−214748364) | `result *= 10` | check `result < limit + digit` | `result -= digit` |
|---|---|---|---|---|---|---|
| sign | `-` | | | | negative = true, limit = −2,147,483,648 | |
| 1 | `1` | 1 | 0 < … no | 0 | 0 < −2,147,483,647 no | −1 |
| 2 | `2` | 2 | −1 no | −10 | no | −12 |
| 3 | `3` | 3 | −12 no | −120 | no | −123 |
| end | | | | | negative, so return −123 as is | |

**Dry run: `Integer.toString(-1234567)`**
- `stringSize(-1234567)`: 1 for the minus; the number made negative (it already is) is compared with −10, −100, … −10,000,000: it is greater than −10,000,000, so 7 digits; size 8.
- `getChars`, from the right: −1234567 / 100 = −12345, remainder pair 67 → write `7`, `6`; −12345 → pair 45 → `5`, `4`; −123 → pair 23 → `3`, `2`; −1 is above −100, so write the last digit `1` (−1 is not below −9, so no tens digit); then `-`.
- Result `-1234567`. Three divisions instead of seven.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Radix** | The base: 2 to 36 (`Character.MIN_RADIX`, `MAX_RADIX`). Digits above 9 are letters `a`–`z` in either case. |
| **`Character.digit(c, radix)`** | The value of `c` as a digit, or −1. It accepts every Unicode decimal digit (category Nd: 370 chars in the 16-bit range, measured), ASCII letters and **fullwidth** letters (`Ａ`–`Ｚ`, `ａ`–`ｚ`). It works on one `char`, so a digit outside the 16-bit range (a surrogate pair) is not a digit. |
| **`limit`** | The most negative value allowed: `-Integer.MAX_VALUE` (−2,147,483,647) for a positive number, `Integer.MIN_VALUE` for a negative one. |
| **`multmin`** | `limit / radix`: if `result` is already below it, `result * radix` would pass the limit, so stop. |
| **`limit + digit`** | After multiplying, if `result` is below `limit + digit`, then `result - digit` would pass the limit, so stop. Both checks compare instead of computing the overflowing value. |
| **`forInputString`** | The one factory for the message `For input string: "s"` plus ` under radix N` when radix ≠ 10. Every bad-character, empty, lone-sign and overflow failure uses it, so the message never says *which* problem it was. |
| **`stringSize`** | Number of characters of an `int`: 1 for a minus sign plus the digit count, found by comparing the (negative) number with −10, −100, … (no division, no log). |
| **`DigitTens` / `DigitOnes`** | Two 100-byte tables: for r in 0–99, the tens digit and the ones digit of r as ASCII. One division by 100 then yields two characters. |
| **Unsigned string** | `toUnsignedString`, `toHexString`, `toOctalString`, `toBinaryString` treat the 32 bits as 0 to 4,294,967,295. `toHexString(-1)` is `ffffffff`, while `toString(-1, 16)` is `-1`. |
| **`parseUnsignedInt`** | Accepts 0 to 4,294,967,295 and returns the same 32 bits as a signed int (so `"4294967295"` gives −1). Short strings go to `parseInt`; longer ones to `Long.parseLong`, then a range check. |

**The rules, side by side:**

| Method | Bad radix | Sign | Result for "too big" |
|---|---|---|---|
| `parseInt(s, radix)` | throws `radix N less than Character.MIN_RADIX` / `greater than … MAX_RADIX` | `+` or `-` | `For input string` |
| `parseUnsignedInt(s, radix)` | throws (via `parseInt`/`parseLong`) | `+` only; `-` → `Illegal leading minus sign on unsigned string s.` | `String value s exceeds range of unsigned int.` (or `For input string` beyond `long`) |
| `toString(i, radix)` | **uses 10** silently | `-` for negatives | n/a |
| `toHexString(i)` etc. | n/a | none (raw bits) | n/a |

## 3. The program: parseInt and toString rebuilt and compared with the JDK
> **In one line:** the rebuild matches the real `Integer` and `Long` on 30 hand cases and 300,000 random ones, messages included; Python, with no overflow at all, agrees with the real classes on 20,000 more and on `Character.digit` for every char; every planted bug breaks something.
>
> **Picture:** a forged key tried in the real lock 300,000 times, then a locksmith with a completely different method confirming the lock's behaviour.

```java
import java.nio.charset.StandardCharsets;
import java.util.*;

public class IntLab {
    static String BUG = "";

    // ---------- the rebuild, following the JDK 21 bytecode of java.lang.Integer (read with javap -c -p) ----------
    static final class Mine {
        static final char[] DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz".toCharArray();
        static final byte[] DIGIT_TENS = new byte[100], DIGIT_ONES = new byte[100];  // "00".."99": tens and ones digit of each pair
        static { for (int r = 0; r < 100; r++) { DIGIT_TENS[r] = (byte) ('0' + r / 10); DIGIT_ONES[r] = (byte) ('0' + r % 10); } }

        static NumberFormatException forInputString(String s, int radix) {
            return new NumberFormatException("For input string: \"" + s + "\"" + (radix == 10 ? "" : " under radix " + radix));
        }
        static int digit(char c, int radix) {
            if (BUG.equals("ASCII_DIGITS")) { int d = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'z' ? c - 'a' + 10 : c >= 'A' && c <= 'Z' ? c - 'A' + 10 : 99; return d < radix ? d : -1; }
            return Character.digit(c, radix);                                     // the one JDK call the rebuild keeps: Unicode tables
        }
        static int parseInt(String s, int radix) {
            if (s == null) throw new NumberFormatException("Cannot parse null string");
            if (radix < Character.MIN_RADIX) throw new NumberFormatException("radix " + radix + " less than Character.MIN_RADIX");
            if (radix > Character.MAX_RADIX) throw new NumberFormatException("radix " + radix + " greater than Character.MAX_RADIX");
            if (BUG.equals("POSITIVE_ACCUM")) return parsePositive(s, radix);
            boolean negative = false; int i = 0, len = s.length();
            int limit = BUG.equals("LIMIT_ALWAYS_MIN") ? Integer.MIN_VALUE : -Integer.MAX_VALUE;   // accumulate NEGATIVE: -2^31 has no positive twin
            if (len <= 0) throw forInputString(s, radix);
            char first = s.charAt(0);
            if (first < '0') {                                                    // '+' (43) and '-' (45) sort below '0' (48)
                if (first == '-') { negative = true; limit = Integer.MIN_VALUE; }
                else if (first != '+' || BUG.equals("PLUS_REJECTED")) throw forInputString(s, radix);
                if (len == 1 && !BUG.equals("LONE_SIGN_OK")) throw forInputString(s, radix);   // "-" or "+" alone
                i++;
            }
            int multmin = limit / radix, result = 0;
            while (i < len) {
                int d = digit(s.charAt(i++), radix);
                if (d < 0 || (result < multmin && !BUG.equals("NO_MULTMIN"))) throw forInputString(s, radix);   // result * radix would pass the limit
                result *= radix;
                if (result < limit + d) throw forInputString(s, radix);           // result - d would pass the limit
                result -= d;
            }
            return negative ? result : -result;
        }
        static int parsePositive(String s, int radix) {                           // the planted bug: the "obvious" positive version
            int i = 0, len = s.length(); boolean negative = false;
            if (len == 0) throw forInputString(s, radix);
            if (s.charAt(0) == '-' || s.charAt(0) == '+') { negative = s.charAt(0) == '-'; i++; if (len == 1) throw forInputString(s, radix); }
            int result = 0;
            while (i < len) {
                int d = digit(s.charAt(i++), radix);
                if (d < 0 || result > (Integer.MAX_VALUE - d) / radix) throw forInputString(s, radix);
                result = result * radix + d;
            }
            return negative ? -result : result;
        }
        static long parseLong(String s, int radix) {                              // Long.parseLong: the same algorithm with long
            if (s == null) throw new NumberFormatException("Cannot parse null string");
            if (radix < Character.MIN_RADIX) throw new NumberFormatException("radix " + radix + " less than Character.MIN_RADIX");
            if (radix > Character.MAX_RADIX) throw new NumberFormatException("radix " + radix + " greater than Character.MAX_RADIX");
            boolean negative = false; int i = 0, len = s.length(); long limit = -Long.MAX_VALUE;
            if (len <= 0) throw forInputString(s, radix);
            char first = s.charAt(0);
            if (first < '0') {
                if (first == '-') { negative = true; limit = Long.MIN_VALUE; }
                else if (first != '+') throw forInputString(s, radix);
                if (len == 1) throw forInputString(s, radix);
                i++;
            }
            long multmin = limit / radix, result = 0;
            while (i < len) {
                int d = digit(s.charAt(i++), radix);
                if (d < 0 || result < multmin) throw forInputString(s, radix);
                result *= radix;
                if (result < limit + d) throw forInputString(s, radix);
                result -= d;
            }
            return negative ? result : -result;
        }
        static int parseUnsignedInt(String s, int radix) {
            if (s == null) throw new NumberFormatException("Cannot parse null string");
            int len = s.length();
            if (len <= 0) throw forInputString(s, radix);
            if (s.charAt(0) == '-') throw new NumberFormatException(String.format("Illegal leading minus sign on unsigned string %s.", s));
            if (len <= 5 || (radix == 10 && len <= (BUG.equals("UNSIGNED_SHORTPATH_10") ? 10 : 9))) return parseInt(s, radix);   // surely fits in a signed int
            long ell = parseLong(s, radix);
            if ((ell & 0xffff_ffff_0000_0000L) == 0) return (int) ell;
            throw new NumberFormatException(String.format("String value %s exceeds range of unsigned int.", s));
        }
        static int stringSize(int x) {                                            // digits of x, plus 1 for '-'; compares against -10, -100, ... (negative again)
            int d = 1;
            if (x >= 0) { d = 0; x = -x; }
            int p = -10;
            for (int i = 1; i < 10; i++) {
                if (BUG.equals("STRINGSIZE_OFF") ? x >= p : x > p) return i + d;
                p = 10 * p;
            }
            return 10 + d;
        }
        static int getChars(int i, int index, byte[] buf) {                        // writes from the end, two digits per division by 100
            int q, r, charPos = index;
            boolean negative = i < 0;
            if (!negative) i = -i;
            while (i <= -100) {
                q = i / 100;
                r = (q * 100) - i;                                                // 0..99, the last two digits
                i = q;
                buf[--charPos] = DIGIT_ONES[r];
                buf[--charPos] = DIGIT_TENS[r];
            }
            buf[--charPos] = DIGIT_ONES[-i];                                      // one or two digits left
            if (i < -9) buf[--charPos] = DIGIT_TENS[-i];
            if (negative) buf[--charPos] = (byte) '-';
            return charPos;
        }
        static String toString(int i) {
            if (BUG.equals("TOSTRING_ABS")) return toStringAbs(i);
            int size = stringSize(i);
            byte[] buf = new byte[size];
            getChars(i, size, buf);
            return new String(buf, StandardCharsets.ISO_8859_1);                  // the JDK makes a Latin-1 String from the array without copying
        }
        static String toStringAbs(int i) {                                         // the planted bug: make it positive first
            boolean neg = i < 0; if (neg) i = -i;                                 // -(-2^31) is still -2^31
            byte[] buf = new byte[11]; int p = 11;
            do { buf[--p] = (byte) ('0' + i % 10); i /= 10; } while (i != 0);
            if (neg) buf[--p] = '-';
            return new String(buf, p, 11 - p, StandardCharsets.ISO_8859_1);
        }
        static String toString(int i, int radix) {
            if ((radix < Character.MIN_RADIX || radix > Character.MAX_RADIX) && !BUG.equals("RADIX_NO_FALLBACK")) radix = 10;   // a bad radix silently means 10
            if (radix == 10) return toString(i);
            byte[] buf = new byte[33];
            boolean negative = i < 0;
            int charPos = 32;
            if (!negative) i = -i;
            while (i <= -radix) {
                buf[charPos--] = (byte) DIGITS[-(i % radix)];
                i = i / radix;
            }
            buf[charPos] = (byte) DIGITS[-i];
            if (negative) buf[--charPos] = '-';
            return new String(buf, charPos, 33 - charPos, StandardCharsets.ISO_8859_1);
        }
        static String toUnsignedString0(int val, int shift) {                     // hex (4), octal (3), binary (1): bits, no division
            int mag = Integer.SIZE - Integer.numberOfLeadingZeros(val);
            int chars = BUG.equals("HEX_ZERO_EMPTY") ? (mag + (shift - 1)) / shift : Math.max(((mag + (shift - 1)) / shift), 1);
            byte[] buf = new byte[chars];
            int charPos = chars, radix = 1 << shift, mask = radix - 1;
            do { buf[--charPos] = (byte) DIGITS[val & mask]; val >>>= shift; } while (charPos > 0);
            return new String(buf, StandardCharsets.ISO_8859_1);
        }
        static String toHexString(int i) { return toUnsignedString0(i, 4); }
        static String toOctalString(int i) { return toUnsignedString0(i, 3); }
        static String toBinaryString(int i) { return toUnsignedString0(i, 1); }
        static String toUnsignedString(int i) {                                   // the JDK widens to long and calls Long.toString
            long v = i & 0xffffffffL; StringBuilder b = new StringBuilder();
            do { b.append((char) ('0' + v % 10)); v /= 10; } while (v != 0);
            return b.reverse().toString();
        }
    }

    // ---------- outcomes: the value, or the exception class and message ----------
    interface Call { Object get(); }
    static String outcome(Call c) {
        try { return "= " + c.get(); }
        catch (NumberFormatException e) { return "NFE: " + e.getMessage(); }
        catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }
    static String show(String s) {                                                // printable: non-ASCII as \\uXXXX
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) b.append(c >= 0x20 && c < 0x7f ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        return b.append('"').toString();
    }

    // ---------- random inputs ----------
    static Random rnd(long seed) { return new Random(seed * 0x9E3779B97F4A7C15L); }
    static final String POOL = "0123456789abcdefzABZ+-_ .\u0660\u0663\u0669\u0966\u096f\uff10\uff19\uff21\uff46\uff5a\u00b2\u2167\ud835\udfcf";   // ASCII, Arabic-Indic, Devanagari, fullwidth digits and letters, superscript 2, Roman 8, a math-bold digit (2 chars)
    static int radix(Random r) { int k = r.nextInt(20); return k < 6 ? 10 : k < 9 ? 16 : k < 10 ? new int[]{-1, 0, 1, 37, 100}[r.nextInt(5)] : 2 + r.nextInt(35); }
    static long boundary(Random r) {
        long[] b = {0, 1, -1, Integer.MAX_VALUE, Integer.MIN_VALUE, 0xffffffffL, Long.MAX_VALUE, Long.MIN_VALUE, 1L << 32};
        int k = r.nextInt(5);
        if (k == 0) return b[r.nextInt(b.length)] + r.nextInt(5) - 2;
        if (k == 1) return r.nextInt();
        if (k == 2) return r.nextLong() >> r.nextInt(64);
        if (k == 3) { long p = 1; for (int j = r.nextInt(19); j > 0; j--) p *= 10; return (r.nextBoolean() ? p : -p) + r.nextInt(3) - 1; }   // powers of ten and their neighbours
        return r.nextInt() & 0xffffffffL;
    }
    static String randString(Random r, int radix) {
        int k = r.nextInt(3);
        if (k < 2) {                                                              // a real number written in this radix (or in 10), maybe edited
            int rr = radix >= 2 && radix <= 36 ? radix : 10;
            String t = Long.toString(boundary(r), rr);
            if (r.nextInt(4) == 0) t = (t.startsWith("-") ? "-" : "+") + "0".repeat(r.nextInt(3)) + (t.startsWith("-") ? t.substring(1) : t);
            if (r.nextBoolean()) t = t.toUpperCase();
            if (k == 1) {
                StringBuilder b = new StringBuilder(t);
                for (int e = 1 + r.nextInt(2); e > 0; e--) {
                    int at = r.nextInt(b.length() + 1), op = r.nextInt(3);
                    if (op == 0) b.insert(at, POOL.charAt(r.nextInt(POOL.length())));
                    else if (b.length() > 0 && op == 1) b.deleteCharAt(Math.min(at, b.length() - 1));
                    else if (b.length() > 0) b.setCharAt(Math.min(at, b.length() - 1), POOL.charAt(r.nextInt(POOL.length())));
                }
                t = b.toString();
            }
            return t;
        }
        StringBuilder b = new StringBuilder(); int n = r.nextInt(12);
        for (int j = 0; j < n; j++) b.append(POOL.charAt(r.nextInt(POOL.length())));
        return b.toString();
    }

    // ---------- the comparisons: {parse cases differing, toString cases differing} ----------
    static int[] compare(int n, long seed0) {
        int pbad = 0, tbad = 0;
        for (int t = 0; t < n; t++) {
            Random r = rnd(seed0 + t);
            int radix = radix(r); String s = r.nextInt(500) == 0 ? null : randString(r, radix);
            if (!outcome(() -> Integer.parseInt(s, radix)).equals(outcome(() -> Mine.parseInt(s, radix)))) pbad++;
            else if (!outcome(() -> Integer.parseUnsignedInt(s, radix)).equals(outcome(() -> Mine.parseUnsignedInt(s, radix)))) pbad++;
            else if (!outcome(() -> Long.parseLong(s, radix)).equals(outcome(() -> Mine.parseLong(s, radix)))) pbad++;
            int v = (int) boundary(r);
            String real = Integer.toString(v) + Integer.toString(v, radix) + Integer.toHexString(v) + Integer.toOctalString(v) + Integer.toBinaryString(v) + Integer.toUnsignedString(v) + Integer.toString(v).length();
            String mine = outcome(() -> Mine.toString(v) + Mine.toString(v, radix) + Mine.toHexString(v) + Mine.toOctalString(v) + Mine.toBinaryString(v) + Mine.toUnsignedString(v) + Mine.stringSize(v));
            if (!("= " + real).equals(mine)) tbad++;
        }
        return new int[]{pbad, tbad};
    }
    static final Object[][] HAND = {
        {"123", 10}, {"+123", 10}, {"-0", 10}, {"007", 10}, {"2147483647", 10}, {"2147483648", 10}, {"-2147483648", 10}, {"-2147483649", 10},
        {"", 10}, {"-", 10}, {"+", 10}, {" 1", 10}, {"1 ", 10}, {"1_000", 10}, {"0x1F", 16}, {"1F", 16}, {"-ff", 16}, {"80000000", 16},
        {"-80000000", 16}, {"Kona", 27}, {"zz", 36}, {"12", 2}, {"\u0663\u0662", 10}, {"\uff11\uff12\uff13", 10}, {"\uff46\uff46", 16}, {"\ud835\udfcf", 10},
        {"\u00b2", 10}, {"5", 1}, {"5", 37}, {null, 10},
    };

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { dump(Integer.parseInt(args[1])); return; }
        System.out.println("== 1. parseInt by hand: the real Integer, and whether the rebuild agrees ==");
        int agree = 0;
        for (Object[] h : HAND) {
            String s = (String) h[0]; int radix = (Integer) h[1];
            String real = outcome(() -> Integer.parseInt(s, radix)), mine = outcome(() -> Mine.parseInt(s, radix));
            if (real.equals(mine)) agree++;
            System.out.printf("parseInt(%-22s %2d) %s%n", show(s) + ",", radix, real);
        }
        System.out.println(agree + " of " + HAND.length + " agree with the rebuild");

        System.out.println("\n== 2. Why negative accumulation: the limits for radix 10 ==");
        System.out.println("limit for a positive number = -Integer.MAX_VALUE = " + (-Integer.MAX_VALUE) + ", multmin = limit / 10 = " + (-Integer.MAX_VALUE / 10));
        System.out.println("limit for a negative number = Integer.MIN_VALUE = " + Integer.MIN_VALUE + ", multmin = " + (Integer.MIN_VALUE / 10));
        System.out.println("-(-2147483648) = " + (-Integer.MIN_VALUE) + " and Math.abs(-2147483648) = " + Math.abs(Integer.MIN_VALUE) + ": there is no +2147483648");
        System.out.println("\"-2147483648\" digit by digit (limit MIN_VALUE): " + trace("2147483648", Integer.MIN_VALUE));
        System.out.println("\"2147483648\"  digit by digit (limit -MAX_VALUE): " + trace("2147483648", -Integer.MAX_VALUE));
        System.out.println("\"9999999999\"  digit by digit (limit -MAX_VALUE): " + trace("9999999999", -Integer.MAX_VALUE));

        System.out.println("\n== 3. toString: sizes, two digits per division, other radixes ==");
        for (int v : new int[]{0, 9, 10, 99, 100, -1, -10, 999_999_999, 1_000_000_000, Integer.MAX_VALUE, Integer.MIN_VALUE})
            System.out.printf("stringSize(%d) = %d%n", v, Mine.stringSize(v));
        byte[] buf = new byte[8]; int pos = Mine.getChars(-1234567, 8, buf);
        System.out.println("getChars(-1234567): pairs 67, 45, 23 from the right, then 1 and '-': \"" + new String(buf, pos, 8 - pos, StandardCharsets.ISO_8859_1) + "\"");
        System.out.println("toString(255, 16) = " + Integer.toString(255, 16) + ", toString(-255, 16) = " + Integer.toString(-255, 16) + ", toHexString(-255) = " + Integer.toHexString(-255) + ", toString(255, 40) = " + Integer.toString(255, 40) + " (bad radix means 10)");
        System.out.println("toBinaryString(-8) = " + Integer.toBinaryString(-8) + ", toOctalString(8) = " + Integer.toOctalString(8) + ", toHexString(0) = " + Integer.toHexString(0) + ", toUnsignedString(-1) = " + Integer.toUnsignedString(-1));
        System.out.println("toString(MIN_VALUE, 2) = " + Integer.toString(Integer.MIN_VALUE, 2) + " (33 chars: the buffer size)");

        System.out.println("\n== 4. Character.digit: which chars count as digits ==");
        int[] count = new int[37]; int nd = 0;
        for (int c = 0; c < 65536; c++) { if (Character.digit((char) c, 36) >= 0) count[36]++; if (Character.digit((char) c, 10) >= 0) count[10]++; if (Character.digit((char) c, 16) >= 0) count[16]++; if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER) nd++; }
        System.out.printf("of the 65,536 chars: %,d are digits in radix 10, %,d in radix 16, %,d in radix 36; %,d are Unicode decimal digits (Nd)%n", count[10], count[16], count[36], nd);
        System.out.println("parseInt of Arabic-Indic \u0663\u0662 (shown as " + show("\u0663\u0662") + ") = " + Integer.parseInt("\u0663\u0662") + "; Long.parseLong of fullwidth 1-2-3 = " + Long.parseLong("\uff11\uff12\uff13"));

        System.out.println("\n== 5. 300,000 random cases against the real classes ==");
        int[] x = compare(300_000, 103_000);
        System.out.printf("parseInt/parseUnsignedInt/parseLong outcomes that differ: %d; toString/toString(radix)/hex/octal/binary/unsigned/size that differ: %d%n", x[0], x[1]);

        System.out.println("\n== 6. Planted bugs ==");
        String[] bugs = {"POSITIVE_ACCUM", "NO_MULTMIN", "LIMIT_ALWAYS_MIN", "LONE_SIGN_OK", "PLUS_REJECTED", "ASCII_DIGITS", "UNSIGNED_SHORTPATH_10", "TOSTRING_ABS", "STRINGSIZE_OFF", "RADIX_NO_FALLBACK", "HEX_ZERO_EMPTY"};
        int caught = 0;
        for (String b : bugs) {
            BUG = b; int hand = 0;
            for (Object[] h : HAND) { String s = (String) h[0]; int radix = (Integer) h[1]; if (!outcome(() -> Integer.parseInt(s, radix)).equals(outcome(() -> Mine.parseInt(s, radix)))) hand++; }
            int[] y = compare(300_000, 103_000); BUG = "";
            if (hand + y[0] + y[1] > 0) caught++;
            System.out.printf("%-22s hand cases %d, random parse %,d, random toString %,d%n", b, hand, y[0], y[1]);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }

    static String trace(String digits, int limit) {                            // the loop of parseInt, printing result after each digit; stops at the first failed check
        StringBuilder t = new StringBuilder(); int result = 0, multmin = limit / 10;
        for (char c : digits.toCharArray()) {
            int d = c - '0';
            if (result < multmin) return t.append("stop: ").append(result).append(" < multmin ").append(multmin).toString();
            result *= 10;
            if (result < limit + d) return t.append("stop: ").append(result).append(" < limit + ").append(d).append(" = ").append(limit + d).toString();
            result -= d; t.append(result).append(' ');
        }
        return t.toString().trim();
    }

    static String hex(String s) { StringBuilder h = new StringBuilder(); for (char c : s.toCharArray()) h.append(String.format("%04x", (int) c)); return h.toString(); }
    // for xcheck.py: kind TAB hex(UTF-16 units of s) TAB radix TAB hex(outcome), from the REAL classes; T lines: value, radix, the five strings; D lines: Character.digit(c, 36)
    static void dump(int n) {
        StringBuilder out = new StringBuilder();
        for (int t = 0; t < n; t++) {
            Random r = rnd(900_000 + t); int radix = radix(r); String s = randString(r, radix); int v = (int) boundary(r);
            String h = hex(s);
            out.append("I\t").append(h).append('\t').append(radix).append('\t').append(hex(outcome(() -> Integer.parseInt(s, radix)))).append('\n');   // messages contain s, which may hold a lone surrogate: send UTF-16 hex
            out.append("U\t").append(h).append('\t').append(radix).append('\t').append(hex(outcome(() -> Integer.parseUnsignedInt(s, radix)))).append('\n');
            out.append("L\t").append(h).append('\t').append(radix).append('\t').append(hex(outcome(() -> Long.parseLong(s, radix)))).append('\n');
            out.append("T\t").append(v).append('\t').append(radix).append('\t').append(Integer.toString(v, radix)).append(' ').append(Integer.toHexString(v)).append(' ').append(Integer.toOctalString(v)).append(' ').append(Integer.toBinaryString(v)).append(' ').append(Integer.toUnsignedString(v)).append('\n');
        }
        for (int c = 0; c < 65536; c++) out.append("D\t").append(c).append('\t').append(Character.digit((char) c, 36)).append('\n');
        System.out.print(out);
    }
}
```

Real output (JDK 21):

```text
== 1. parseInt by hand: the real Integer, and whether the rebuild agrees ==
parseInt("123",                 10) = 123
parseInt("+123",                10) = 123
parseInt("-0",                  10) = 0
parseInt("007",                 10) = 7
parseInt("2147483647",          10) = 2147483647
parseInt("2147483648",          10) NFE: For input string: "2147483648"
parseInt("-2147483648",         10) = -2147483648
parseInt("-2147483649",         10) NFE: For input string: "-2147483649"
parseInt("",                    10) NFE: For input string: ""
parseInt("-",                   10) NFE: For input string: "-"
parseInt("+",                   10) NFE: For input string: "+"
parseInt(" 1",                  10) NFE: For input string: " 1"
parseInt("1 ",                  10) NFE: For input string: "1 "
parseInt("1_000",               10) NFE: For input string: "1_000"
parseInt("0x1F",                16) NFE: For input string: "0x1F" under radix 16
parseInt("1F",                  16) = 31
parseInt("-ff",                 16) = -255
parseInt("80000000",            16) NFE: For input string: "80000000" under radix 16
parseInt("-80000000",           16) = -2147483648
parseInt("Kona",                27) = 411787
parseInt("zz",                  36) = 1295
parseInt("12",                   2) NFE: For input string: "12" under radix 2
parseInt("\u0663\u0662",        10) = 32
parseInt("\uff11\uff12\uff13",  10) = 123
parseInt("\uff46\uff46",        16) = 255
parseInt("\ud835\udfcf",        10) NFE: For input string: "𝟏"
parseInt("\u00b2",              10) NFE: For input string: "²"
parseInt("5",                    1) NFE: radix 1 less than Character.MIN_RADIX
parseInt("5",                   37) NFE: radix 37 greater than Character.MAX_RADIX
parseInt(null,                  10) NFE: Cannot parse null string
30 of 30 agree with the rebuild

== 2. Why negative accumulation: the limits for radix 10 ==
limit for a positive number = -Integer.MAX_VALUE = -2147483647, multmin = limit / 10 = -214748364
limit for a negative number = Integer.MIN_VALUE = -2147483648, multmin = -214748364
-(-2147483648) = -2147483648 and Math.abs(-2147483648) = -2147483648: there is no +2147483648
"-2147483648" digit by digit (limit MIN_VALUE): -2 -21 -214 -2147 -21474 -214748 -2147483 -21474836 -214748364 -2147483648
"2147483648"  digit by digit (limit -MAX_VALUE): -2 -21 -214 -2147 -21474 -214748 -2147483 -21474836 -214748364 stop: -2147483640 < limit + 8 = -2147483639
"9999999999"  digit by digit (limit -MAX_VALUE): -9 -99 -999 -9999 -99999 -999999 -9999999 -99999999 -999999999 stop: -999999999 < multmin -214748364

== 3. toString: sizes, two digits per division, other radixes ==
stringSize(0) = 1
stringSize(9) = 1
stringSize(10) = 2
stringSize(99) = 2
stringSize(100) = 3
stringSize(-1) = 2
stringSize(-10) = 3
stringSize(999999999) = 9
stringSize(1000000000) = 10
stringSize(2147483647) = 10
stringSize(-2147483648) = 11
getChars(-1234567): pairs 67, 45, 23 from the right, then 1 and '-': "-1234567"
toString(255, 16) = ff, toString(-255, 16) = -ff, toHexString(-255) = ffffff01, toString(255, 40) = 255 (bad radix means 10)
toBinaryString(-8) = 11111111111111111111111111111000, toOctalString(8) = 10, toHexString(0) = 0, toUnsignedString(-1) = 4294967295
toString(MIN_VALUE, 2) = -10000000000000000000000000000000 (33 chars: the buffer size)

== 4. Character.digit: which chars count as digits ==
of the 65,536 chars: 370 are digits in radix 10, 394 in radix 16, 474 in radix 36; 370 are Unicode decimal digits (Nd)
parseInt of Arabic-Indic ٣٢ (shown as "\u0663\u0662") = 32; Long.parseLong of fullwidth 1-2-3 = 123

== 5. 300,000 random cases against the real classes ==
parseInt/parseUnsignedInt/parseLong outcomes that differ: 0; toString/toString(radix)/hex/octal/binary/unsigned/size that differ: 0

== 6. Planted bugs ==
POSITIVE_ACCUM         hand cases 2, random parse 449, random toString 0
NO_MULTMIN             hand cases 0, random parse 59,069, random toString 0
LIMIT_ALWAYS_MIN       hand cases 2, random parse 466, random toString 0
LONE_SIGN_OK           hand cases 2, random parse 1,040, random toString 0
PLUS_REJECTED          hand cases 1, random parse 13,353, random toString 0
ASCII_DIGITS           hand cases 3, random parse 20,218, random toString 0
UNSIGNED_SHORTPATH_10  hand cases 0, random parse 4,497, random toString 0
TOSTRING_ABS           hand cases 0, random parse 0, random toString 2,635
STRINGSIZE_OFF         hand cases 0, random parse 0, random toString 9,835
RADIX_NO_FALLBACK      hand cases 0, random parse 0, random toString 13,894
HEX_ZERO_EMPTY         hand cases 0, random parse 0, random toString 11,349
11/11 planted bugs caught
```

**What the output shows:**
- **Part 1:** `"+123"`, `"-0"` and `"007"` parse; spaces, `_`, `0x` and a lone sign don't. `"2147483648"` fails but `"-2147483648"` works, and in radix 16 `"80000000"` fails while `"-80000000"` works: the same asymmetry. `"Kona"` in radix 27 is 411,787 (the Javadoc's own example). Arabic-Indic `٣٢` is 32 and fullwidth `１２３` is 123; `ｆｆ` in radix 16 is 255. The math-bold `𝟏` fails (two chars, neither a digit), and so does `²` (a digit in everyday sense, but category No, not Nd). The radix messages and the null message are different from all the others.
- **Part 2:** the two limits and the shared `multmin` (−214,748,364 in both cases, because integer division rounds toward zero). The traces show the three ways the loop ends: success at exactly −2,147,483,648; `2147483648` passes `multmin` at the last digit (−214,748,364 is not below −214,748,364) but fails `limit + 8`; `9999999999` fails `multmin` before the 10th digit.
- **Part 3:** `stringSize` steps at 10, 100, 10⁹ and counts the minus; `getChars` on −1,234,567. `toString(-255, 16)` is `-ff` (sign and magnitude) while `toHexString(-255)` is `ffffff01` (bits); radix 40 silently gives decimal. `toString(MIN_VALUE, 2)` needs all 33 bytes of its buffer (a sign and 32 digits). `toHexString(0)` is `0`, not empty, because of the `Math.max(…, 1)`.
- **Part 4:** 370 chars are radix-10 digits, exactly the Nd category; radix 16 adds 12 letters (6 ASCII in two cases) plus 12 fullwidth = 394; radix 36 adds all 52 + 52 = 474.
- **Part 5:** 0 differences in 300,000 random cases, for parsing (value or message) and for every `toString` form.
- **Part 6, planted bugs:**
  - **`NO_MULTMIN` (59,069):** without the first check, `result * radix` wraps around silently, and the second check is fooled because the wrapped value is no longer near the limit. Long overflowing strings parse to garbage.
  - **`ASCII_DIGITS` (20,218 + 3 hand cases):** a hand-rolled digit test refuses `٣٢`, `１２３` and `ｆｆ`. Arguably that is what you **want** in a protocol parser (see section 5), but it isn't what `parseInt` does.
  - **`PLUS_REJECTED` (13,353)**, **`LONE_SIGN_OK` (1,040: `"-"` and `"+"` parse as 0)**.
  - **`POSITIVE_ACCUM` (449 + 2)** and **`LIMIT_ALWAYS_MIN` (466 + 2):** the classic mistakes. Accumulating positively can't represent −2,147,483,648; using `MIN_VALUE` as the limit for positive numbers lets `"2147483648"` through, where the final negation wraps it to −2,147,483,648.
  - **`UNSIGNED_SHORTPATH_10` (4,497):** sending 10-digit decimal strings to `parseInt` refuses 2,147,483,648 to 4,294,967,295.
  - **`TOSTRING_ABS` (2,635):** "make it positive, then print" breaks on `MIN_VALUE`, which stays negative.
  - **`STRINGSIZE_OFF` (9,835):** `>=` instead of `>` makes 10, 100, … one character short, and the array overflows.
  - **`RADIX_NO_FALLBACK` (13,894)** and **`HEX_ZERO_EMPTY` (11,349)**.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# an independent check of the REAL java.lang.Integer / Long against Python's arbitrary-size integers and unicodedata
# usage: python3 xcheck.py <classdir> <n>  -> runs `java IntLab dump n` and recomputes every outcome
import subprocess, sys, unicodedata
def digit(u, radix):                                         # Character.digit as documented: Unicode decimal digits, ASCII and fullwidth Latin letters
    if 0xD800 <= u <= 0xDFFF: return -1                      # half of a pair is not a digit (parseInt works on chars, not code points)
    c = chr(u); v = None
    if unicodedata.category(c) == 'Nd': v = unicodedata.decimal(c)
    elif 0x41 <= u <= 0x5A: v = u - 0x41 + 10
    elif 0x61 <= u <= 0x7A: v = u - 0x61 + 10
    elif 0xFF21 <= u <= 0xFF3A: v = u - 0xFF21 + 10
    elif 0xFF41 <= u <= 0xFF5A: v = u - 0xFF41 + 10
    return v if v is not None and v < radix else -1
def text(units): return b''.join(u.to_bytes(2, 'big') for u in units).decode('utf-16-be', 'surrogatepass')
def parse(units, radix, bits):
    if radix < 2: return f'NFE: radix {radix} less than Character.MIN_RADIX'
    if radix > 36: return f'NFE: radix {radix} greater than Character.MAX_RADIX'
    fis = f'NFE: For input string: "{text(units)}"' + ('' if radix == 10 else f' under radix {radix}')
    neg = bool(units) and units[0] == ord('-'); body = units[1:] if units and units[0] in (ord('-'), ord('+')) else units
    if not body: return fis
    ds = [digit(u, radix) for u in body]
    if min(ds) < 0: return fis
    v = 0
    for d in ds: v = v * radix + d                           # exact: Python ints don't overflow
    v = -v if neg else v
    return f'= {v}' if -2 ** (bits - 1) <= v < 2 ** (bits - 1) else fis
def unsigned(units, radix):
    if not units: return f'NFE: For input string: ""' + ('' if radix == 10 else f' under radix {radix}')
    if units[0] == ord('-'): return f'NFE: Illegal leading minus sign on unsigned string {text(units)}.'
    if len(units) <= 5 or (radix == 10 and len(units) <= 9): return parse(units, radix, 32)
    r = parse(units, radix, 64)
    if not r.startswith('= '): return r
    v = int(r[2:])
    if 0 <= v < 2 ** 32: return f'= {v - 2 ** 32 if v >= 2 ** 31 else v}'   # the bits come back as a signed int
    return f'NFE: String value {text(units)} exceeds range of unsigned int.'
def to_radix(v, radix):
    r = radix if 2 <= radix <= 36 else 10; a = abs(v); out = ''
    while True:
        out = '0123456789abcdefghijklmnopqrstuvwxyz'[a % r] + out; a //= r
        if a == 0: break
    return ('-' if v < 0 else '') + out
def hexs(s): return ''.join('%04x' % u for u in [int.from_bytes(s.encode('utf-16-be', 'surrogatepass')[k:k + 2], 'big') for k in range(0, len(s.encode('utf-16-be', 'surrogatepass')), 2)])
lines = subprocess.run(['java', '-cp', sys.argv[1], 'IntLab', 'dump', sys.argv[2]], capture_output=True, text=True, check=True).stdout.splitlines()
bad = {k: 0 for k in 'IULTD'}; tot = {k: 0 for k in 'IULTD'}; ok = {k: 0 for k in 'IUL'}
for l in lines:
    f = l.split('\t'); k = f[0]; tot[k] += 1
    if k == 'D':
        bad[k] += digit(int(f[1]), 36) != int(f[2]); continue
    a, radix, got = f[1], int(f[2]), f[3]
    if k in 'IUL':
        units = [int(a[j:j + 4], 16) for j in range(0, len(a), 4)]
        exp = parse(units, radix, 32) if k == 'I' else unsigned(units, radix) if k == 'U' else parse(units, radix, 64)
        ok[k] += exp.startswith('= ')
        if hexs(exp) != got: bad[k] += 1
    elif k == 'T':
        v = int(a); m = v & 0xFFFFFFFF
        exp = ' '.join([to_radix(v, radix), format(m, 'x'), format(m, 'o'), format(m, 'b'), str(m)])
        if exp != got: bad[k] += 1
print(f'parseInt: {bad["I"]} of {tot["I"]:,} differ ({ok["I"]:,} parse); parseUnsignedInt: {bad["U"]} of {tot["U"]:,} differ ({ok["U"]:,} parse); parseLong: {bad["L"]} of {tot["L"]:,} differ ({ok["L"]:,} parse)')
print(f'toString(radix)/hex/octal/binary/unsigned: {bad["T"]} of {tot["T"]:,} differ; Character.digit(c, 36) for every char: {bad["D"]} of {tot["D"]:,} differ (Python {unicodedata.unidata_version} tables)')
```

Output:

```text
parseInt: 0 of 20,000 differ (6,635 parse); parseUnsignedInt: 0 of 20,000 differ (5,558 parse); parseLong: 0 of 20,000 differ (10,678 parse)
toString(radix)/hex/octal/binary/unsigned: 0 of 20,000 differ; Character.digit(c, 36) for every char: 0 of 65,536 differ (Python 15.1.0 tables)
```

- It checks the **real** JDK, not my rebuild, with a different method: Python's integers never overflow, so it parses by plain `v * radix + d` and checks the range at the end. Agreement means the JDK's two-check trick is exactly a range check.
- `Character.digit` matched `unicodedata` for all 65,536 chars, which confirms the digit rule in section 2 (Nd digits, ASCII and fullwidth letters, nothing else).

## 4. Timed: parsing, failing, printing, hex
> **In one line:** `parseInt` costs about 30 ns, but parse-and-catch on bad input about 530 ns, because creating the exception (and its stack trace) dominates; `Integer.toString` and `"" + i` cost about 25 ns, `String.format` about 4–5 times that.
>
> **Picture:** a toll gate: waving a valid ticket through is quick; calling the supervisor (an exception) for every bad ticket is what makes the queue.

```java
import java.util.*;

public class IntTimed {
    static volatile long sink;
    static final String[] OUT = new String[1_000_000];                           // results are kept, so every String must really be built
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    static int asciiOnly(String s) {                                              // the hand-rolled loop many people write: ASCII digits, positive accumulation with a long
        int i = 0, n = s.length(); boolean neg = n > 0 && s.charAt(0) == '-'; if (neg || (n > 0 && s.charAt(0) == '+')) i++;
        if (i == n) throw new NumberFormatException(s);
        long v = 0;
        for (; i < n; i++) { int d = s.charAt(i) - '0'; if (d < 0 || d > 9) throw new NumberFormatException(s); v = v * 10 + d; if (v > 2147483648L) throw new NumberFormatException(s); }
        v = neg ? -v : v; if (v > Integer.MAX_VALUE) throw new NumberFormatException(s); return (int) v;
    }
    public static void main(String[] a) {
        Random r = new Random(103);
        int N = 1_000_000; int[] vals = new int[N]; String[] strs = new String[N], bad = new String[N];
        for (int i = 0; i < N; i++) { vals[i] = r.nextInt() >> r.nextInt(32); strs[i] = Integer.toString(vals[i]); bad[i] = strs[i] + "x"; }
        long check = 0; for (int i = 0; i < N; i++) check += Integer.parseInt(strs[i]) == IntLab.Mine.parseInt(strs[i], 10) && asciiOnly(strs[i]) == vals[i] ? 1 : 0;
        System.out.println("1,000,000 random ints (sizes spread from 1 to 11 characters); parsers agree on " + String.format("%,d", check));
        System.out.println("== 1. parsing 1,000,000 strings (ms, best of 5 after warm-up) ==");
        Map<String, Runnable> P = new LinkedHashMap<>();
        P.put("Integer.parseInt", () -> { long s = 0; for (String x : strs) s += Integer.parseInt(x); sink = s; });
        P.put("IntLab.Mine.parseInt (the rebuild)", () -> { long s = 0; for (String x : strs) s += IntLab.Mine.parseInt(x, 10); sink = s; });
        P.put("ASCII-only loop with a long", () -> { long s = 0; for (String x : strs) s += asciiOnly(x); sink = s; });
        P.put("Long.parseLong", () -> { long s = 0; for (String x : strs) s += Long.parseLong(x); sink = s; });
        P.put("Integer.valueOf (boxes)", () -> { long s = 0; for (String x : strs) s += Integer.valueOf(x); sink = s; });
        P.put("new java.math.BigInteger(s).intValue()", () -> { long s = 0; for (String x : strs) s += new java.math.BigInteger(x).intValue(); sink = s; });
        run(P);
        System.out.println("== 2. invalid input: 1,000,000 strings ending in 'x' ==");
        Map<String, Runnable> E = new LinkedHashMap<>();
        E.put("parseInt + catch NumberFormatException", () -> { long s = 0; for (String x : bad) { try { s += Integer.parseInt(x); } catch (NumberFormatException e) { s--; } } sink = s; });
        E.put("check the chars first, no exception", () -> { long s = 0; for (String x : bad) { boolean ok = !x.isEmpty(); for (int i = 0; i < x.length() && ok; i++) { char c = x.charAt(i); ok = (c >= '0' && c <= '9') || (i == 0 && c == '-' && x.length() > 1); } if (ok) s += Integer.parseInt(x); else s--; } sink = s; });
        run(E);
        System.out.println("== 3. int to String: 1,000,000 ints (each result is stored in an array, so every String is really built) ==");
        StringBuilder sb = new StringBuilder(16);
        Map<String, Runnable> T = new LinkedHashMap<>();
        T.put("Integer.toString", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = Integer.toString(v); } sink = OUT[vals.length - 1].length(); });
        T.put("\"\" + i", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = ("" + v); } sink = OUT[vals.length - 1].length(); });
        T.put("IntLab.Mine.toString (the rebuild)", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = IntLab.Mine.toString(v); } sink = OUT[vals.length - 1].length(); });
        T.put("one digit per division (% 10, / 10)", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = IntLab.Mine.toStringAbs(v == Integer.MIN_VALUE ? 0 : v); } sink = OUT[vals.length - 1].length(); });
        T.put("StringBuilder.append(int), reused, no String", () -> { long s = 0; for (int v : vals) { sb.setLength(0); sb.append(v); s += sb.charAt(sb.length() - 1); } sink = s; });
        T.put("String.format(\"%d\")", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = String.format("%d", v); } sink = OUT[vals.length - 1].length(); });
        run(T);
        System.out.println("== 4. hex: 1,000,000 ints ==");
        HexFormat hf = HexFormat.of();
        Map<String, Runnable> H = new LinkedHashMap<>();
        H.put("Integer.toHexString", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = Integer.toHexString(v); } sink = OUT[vals.length - 1].length(); });
        H.put("Integer.toString(i, 16) (signed)", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = Integer.toString(v, 16); } sink = OUT[vals.length - 1].length(); });
        H.put("HexFormat.toHexDigits (always 8)", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = hf.toHexDigits(v); } sink = OUT[vals.length - 1].length(); });
        H.put("String.format(\"%x\")", () -> { for (int i = 0; i < vals.length; i++) { int v = vals[i]; OUT[i] = String.format("%x", v); } sink = OUT[vals.length - 1].length(); });
        run(H);
    }
    static void run(Map<String, Runnable> m) {
        for (int w = 0; w < 3; w++) for (Runnable x : m.values()) x.run();
        for (var e : m.entrySet()) System.out.printf("  %-46s %8.1f ms%n", e.getKey(), best(5, e.getValue()));
    }
}
```

Real output (JDK 21):

```text
1,000,000 random ints (sizes spread from 1 to 11 characters); parsers agree on 1,000,000
== 1. parsing 1,000,000 strings (ms, best of 5 after warm-up) ==
  Integer.parseInt                                   29.7 ms
  IntLab.Mine.parseInt (the rebuild)                 32.4 ms
  ASCII-only loop with a long                        24.8 ms
  Long.parseLong                                     29.3 ms
  Integer.valueOf (boxes)                            29.4 ms
  new java.math.BigInteger(s).intValue()             51.1 ms
== 2. invalid input: 1,000,000 strings ending in 'x' ==
  parseInt + catch NumberFormatException            537.6 ms
  check the chars first, no exception                28.5 ms
== 3. int to String: 1,000,000 ints (each result is stored in an array, so every String is really built) ==
  Integer.toString                                   24.8 ms
  "" + i                                             25.5 ms
  IntLab.Mine.toString (the rebuild)                 34.6 ms
  one digit per division (% 10, / 10)                32.0 ms
  StringBuilder.append(int), reused, no String       20.5 ms
  String.format("%d")                                97.8 ms
== 4. hex: 1,000,000 ints ==
  Integer.toHexString                                19.0 ms
  Integer.toString(i, 16) (signed)                   33.1 ms
  HexFormat.toHexDigits (always 8)                   12.9 ms
  String.format("%x")                                85.5 ms
```

- **Parsing 1,000,000 strings:** `Integer.parseInt` 29.5–31.0 ms; my rebuild 32.4–34.7 ms; `Long.parseLong` 29.3–31.0 ms; `Integer.valueOf` 28.4–30.5 ms (boxing cost little here; most of these values are outside the −128…127 cache, so the JIT probably removed the boxes, which never leave the loop; I didn't check); `new BigInteger(s).intValue()` 50.1–52.7 ms. The ASCII-only loop with a `long` accumulator took 24.6–27.4 ms: a little faster because it skips `Character.digit`'s Unicode lookup, and it gives the same answers on ASCII input.
- **Bad input:** `parseInt` + `catch` took 513.4–547.0 ms for 1,000,000 bad strings against 28.5–29.9 ms for checking the characters first (about 17–19×): each `NumberFormatException` fills in a stack trace and builds its message. If bad input is common (user input, CSV columns), validate first (about 17–19× cheaper here) or write a parser that returns a flag.
- **int to String:** `Integer.toString` 24.8–44.7 ms, `"" + i` 24.5–26.9 ms (string concatenation compiles to `StringConcatFactory`, which ends up in the same digit code), my rebuild 30.7–36.3 ms (it copies the byte array once more, see the verification notes), one digit per division 32.0–36.0 ms, appending to a reused `StringBuilder` 20.5–22.9 ms (no String at all), `String.format("%d")` 97.8–118.0 ms (it parses the format string and goes through `Formatter` every time). `Integer.toString` was the noisiest number: it runs first in its group, right after a million results of the previous group became garbage, so its slow runs are probably garbage collection; I didn't measure that.
- **Hex:** `toHexString` 17.4–19.0 ms (shifts and masks), `toString(i, 16)` 30.6–33.1 ms (division, and a sign), `HexFormat.toHexDigits` 12.3–13.5 ms (always 8 digits, no size calculation), `String.format("%x")` 83.3–89.7 ms.

## 5. Patterns in production practice
- **Decide what "a number" means at your boundary.** `parseInt` accepts `+5`, `007`, `٣٢` and `１２３`. For ids in URLs, protocol fields or anything compared as text later, validate with an ASCII rule first (`[0-9]{1,9}` or a loop), so `"007"` and `"7"` or `"١"` and `"1"` don't become the same key by accident.
- **Trim deliberately:** `parseInt(" 42")` throws. `Integer.parseInt(s.strip())` if spaces are allowed; never silently.
- **Don't use exceptions for control flow on hot paths:** when many inputs are invalid, check first (section 4: about 17–19× cheaper). Guava's `Ints.tryParse` returns `null` instead of throwing (as I know it).
- **Big or unknown sizes:** `Long.parseLong` for 64-bit ids, `new BigInteger(s)` beyond that, `new BigDecimal(s)` for decimals (Day 94).
- **Unsigned values from other systems** (C `uint32_t`, protocol fields): `parseUnsignedInt`, `toUnsignedString`, `Integer.toUnsignedLong`, `divideUnsigned`, `compareUnsigned`. Remember the int is still signed for `<` and `/`.
- **Formatting for humans:** `String.format("%,d")` or `NumberFormat` for grouping and locales; `Integer.toString` for machines (logs, keys, protocols). In a loop that builds text, append the int to the `StringBuilder` directly instead of making a String first.
- **Hex for ids and hashes:** `HexFormat` (JDK 17+) for fixed-width hex and byte arrays; `toHexString` for "no leading zeros".

## 6. Java built-ins used today, explained
| Built-in | What it does inside | Cost |
|---|---|---|
| `Integer.parseInt(s, radix)` | Radix check, sign, negative accumulation with `multmin` and `limit + digit` checks, `Character.digit` per char | O(length) |
| `Long.parseLong` | The same with `long` limits | O(length) |
| `Integer.valueOf(String)` | `parseInt`, then `valueOf(int)` (the −128…127 cache, Day 98) | as parseInt plus maybe a box |
| `Integer.parseUnsignedInt` | `-` refused; ≤ 5 chars (≤ 9 in radix 10) → `parseInt`; else `Long.parseLong` and a check that the top 32 bits are 0 | O(length) |
| `Character.digit(c, radix)` | Unicode property tables (`CharacterData`) for the char's digit value, letters 10–35 | O(1) |
| `Integer.toString(int)` | `stringSize`, a `byte[]` of that size, `getChars` (pairs via `DigitTens`/`DigitOnes`), wrapped as a Latin-1 String without copying | O(digits), one allocation for the bytes and one for the String |
| `Integer.toString(i, radix)` | Bad radix → 10; radix 10 → `toString(i)`; else a 33-byte buffer filled from the right with `digits[-(i % radix)]` | O(digits) |
| `toHexString`/`toOctalString`/`toBinaryString` | `32 − numberOfLeadingZeros` bits, `⌈bits / shift⌉` chars (at least 1), mask and unsigned shift | O(digits) |
| `Math.abs(int)` | `a < 0 ? -a : a`; `-MIN_VALUE` overflows back to `MIN_VALUE` | O(1) |
| `Math.negateExact`, `Math.absExact` | Throw `ArithmeticException` instead of wrapping | O(1) |
| `String.format("%d")` | Parses the format, creates a `Formatter` and a `StringBuilder`, handles flags and locale | about 4–5× `"" + i` (measured) |
| `HexFormat.of().toHexDigits(int)` | Exactly 8 lower-case hex digits, table lookups | O(1) |
| `NumberFormatException` | `IllegalArgumentException` subclass; the constructor fills in the stack trace | microseconds, not nanoseconds |

## 7. Common mistakes
1. **Accumulating positively in a hand-written atoi** and then negating: `"-2147483648"` fails or wraps (`POSITIVE_ACCUM`).
2. **Detecting overflow after it happened** (`if (result < 0)`): wrapped values can be positive again (`NO_MULTMIN` shows how silent this is).
3. **`Math.abs(x)` as a non-negative value:** `Math.abs(Integer.MIN_VALUE) < 0`, so `Math.abs(hash) % n` can be negative. Use `Math.floorMod(hash, n)` or `(hash & 0x7fffffff) % n`.
4. **Expecting `parseInt` to trim or to accept `1_000`, `1,000`, `0x1F` or `1e3`.** None of them parse; use `Integer.decode` for `0x`/`#`/leading-0 octal (as I know it).
5. **Assuming only ASCII digits pass:** `parseInt("١٢٣")` is 123.
6. **`toString(i, 16)` when you meant the bits:** `-1` versus `ffffffff`. Use `toHexString` or `HexFormat`.
7. **An invalid radix in `toString`** silently gives decimal; in `parseInt` it throws.
8. **Parse-and-catch on mostly bad input:** about 17–19× slower here.
9. **`String.format` in hot loops** for plain numbers.
10. **Reading the exception message to find out what was wrong:** it is always `For input string: "…"` for every content problem.

## 8. Every-corner checklist
| Input | Result | Why |
|---|---|---|
| `parseInt("-2147483648")` | −2,147,483,648 | negative accumulation reaches it exactly |
| `parseInt("2147483648")` | NFE | fails `result < limit + 8` at the last digit |
| `parseInt("-0")`, `"+0"`, `"000"` | 0 | signs and leading zeros are fine |
| `parseInt("")`, `"-"`, `"+"` | NFE `For input string: ""` / `"-"` / `"+"` | at least one digit |
| `parseInt(" 1")`, `"1 "`, `"1_0"` | NFE | no trimming, no separators |
| `parseInt(null)` | NFE `Cannot parse null string` | not a `NullPointerException` |
| `parseInt("5", 37)` | NFE `radix 37 greater than Character.MAX_RADIX` | radix checked before the string |
| `parseInt("٣٢")` | 32 | `Character.digit` accepts Nd digits |
| `parseInt("²")`, `"𝟏"` | NFE | category No; a surrogate pair is two non-digits |
| `parseInt("80000000", 16)` | NFE | 2³¹ doesn't fit; `parseUnsignedInt` gives −2,147,483,648 |
| `parseUnsignedInt("4294967295")` | −1 | the bits of 2³² − 1 |
| `parseUnsignedInt("-0")` | NFE `Illegal leading minus sign…` | any leading `-` |
| `toString(Integer.MIN_VALUE)` | `-2147483648` | negative arithmetic; no `abs` |
| `toString(255, 40)` | `255` | bad radix → 10 |
| `toString(-255, 16)` / `toHexString(-255)` | `-ff` / `ffffff01` | sign and magnitude versus bits |
| `toHexString(0)` | `0` | at least one digit |
| `stringSize(-10)` | 3 | minus plus 2 digits |

## 9. Interview questions with answers
1. **Write `parseInt` (atoi) without using `long`.** Sign, then for each digit: if `result < limit / 10` fail; `result *= 10`; if `result < limit + d` fail; `result -= d`; return `negative ? result : -result`, with `limit = negative ? MIN_VALUE : -MAX_VALUE`. Explain why negative.
2. **Why does Java accumulate negatively?** The negative range is one larger; `-2147483648` can be built exactly, while its positive magnitude doesn't fit.
3. **How do you detect overflow before it happens?** Compare against precomputed bounds (`multmin`, `limit + digit`), or use `Math.multiplyExact`/`addExact`, or a `long` accumulator for an `int` (that only moves the problem for `long`).
4. **Why is `Math.abs(Integer.MIN_VALUE)` negative?** Two's complement: negating `100…0` gives `100…0`. `Math.absExact` throws instead.
5. **How does `Integer.toString` work?** Count the characters (`stringSize` by comparisons), allocate exactly, fill from the right two digits per division by 100 via two lookup tables, with negative arithmetic so `MIN_VALUE` works; the bytes become a Latin-1 String without a copy.
6. **Why two digits per step?** Division is the expensive operation; one division by 100 and two table lookups replace two divisions by 10 (here: 3 divisions instead of 7 for a 7-digit number).
7. **`toString(-1, 16)` versus `toHexString(-1)`?** `-1` (signed value) versus `ffffffff` (the 32 bits as unsigned).
8. **What does `parseInt` accept that people don't expect?** A leading `+`, leading zeros, and non-ASCII decimal digits (Arabic-Indic, Devanagari, fullwidth…), plus fullwidth letters for radix > 10.
9. **What doesn't it accept?** Whitespace, `_`, `,`, `0x`, exponents, a lone sign, the empty string; and `null` gives NFE, not NPE.
10. **How expensive is a `NumberFormatException`?** Here about 500 ns each against 30 ns for a successful parse (measured): the stack trace dominates. Validate first when failure is common.
11. **Fastest int → String?** `Integer.toString` / `String.valueOf` / `"" + i` are about the same; appending to an existing `StringBuilder` avoids the String; `String.format` is several times slower.
12. **How does `parseUnsignedInt` handle values above `MAX_VALUE`?** It parses as `long` (for longer strings), checks the top 32 bits are zero, and casts, so 4,294,967,295 becomes −1; compare with `Integer.compareUnsigned`.

## 10. Scenario-based questions
1. **"Customers in Egypt can log in with an account number we don't have."** Their phones typed Arabic-Indic digits; `parseInt` turned `١٢٣٤` into 1234 and matched, while the text stored elsewhere didn't. Validate ASCII digits at the boundary (or convert once with `Character.digit` and store the canonical ASCII form). NFKC normalisation would turn fullwidth digits into ASCII but not Arabic-Indic ones (as I know it).
2. **"The CSV import takes 40 minutes and most rows have an empty column."** Each empty field threw and caught a `NumberFormatException`. Check `isEmpty()` (and the characters) first; the lab measured about 17–19× less time per bad value.
3. **"Shard index came out negative and crashed the router."** `Math.abs(key.hashCode()) % shards` with a hash of `MIN_VALUE`. Use `Math.floorMod`.
4. **"A 32-bit counter from a device shows −2,147,483,000."** It is unsigned on the wire. Read it with `Integer.toUnsignedLong` or `parseUnsignedInt`, and print it with `toUnsignedString`.
5. **"Logging got slow after we switched to `String.format` everywhere."** Formatting numbers through `Formatter` costs several times `toString`; use parameterised logging (`log.info("id={}", id)`) so nothing is formatted when the level is off.
6. **"An order id `0042` and `42` were treated as different orders by one service and the same by another."** One compared strings, the other `parseInt` values. Pick a canonical form (no leading zeros, or always fixed width) and enforce it at the edge.

## 11. Practice tasks and quick revision
**Practice:** [day-103-practice-problems.md](day-103-practice-problems.md) has 12 problems: the parse loop with its two checks, the failure step, `stringSize`, pairs from `getChars`, radix conversion, unsigned and hex forms, `Character.digit` classes, overflow-safe atoi variants and more. Each is checked against an independent Python model.

**Tasks:**
1. Run the parse loop by hand for `"-2147483649"` and say which check stops it and at which digit.
2. Write `tryParseInt(String) → OptionalInt` that accepts only ASCII digits and an optional `-`, without exceptions and without `long`.
3. Print `Integer.toString(Integer.MIN_VALUE, r)` for r = 2, 8, 16, 36 and explain the lengths.
4. Count the chars for which `Character.isDigit(c)` is true but `c` is not `0`–`9`; print five of them with their names (`Character.getName`).
5. Time `parseInt` + catch on 1,000,000 bad strings with `-XX:-StackTraceInThrowable` and compare with section 4.

**Quick revision:**
- `parseInt`: radix check → sign (`+`/`-`, not alone) → for each char: digit ≥ 0 and `result ≥ multmin`; `result *= radix`; `result ≥ limit + d`; `result -= d` → negate unless negative.
- `limit` = −MAX for positive, MIN for negative; `multmin = limit / radix`.
- Every content error is `For input string: "s"` (+ ` under radix N`); radix and null have their own messages.
- `Character.digit`: Nd digits, ASCII and fullwidth letters; one char at a time.
- `toString`: `stringSize` by comparisons → fill from the right, two digits per `/ 100`, negative arithmetic → Latin-1 String.
- `toString(i, radix)`: bad radix → 10, signed; `toHexString`: bits, at least one digit.
- Measured: parse about 30 ns, a caught exception about 500 ns, `toString` about 25 ns, `String.format` about 4–5× `"" + i`.
