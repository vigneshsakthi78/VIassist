# Day 128: Design a Punycode Codec and an Internationalised Domain-Name Library (RFC 3492): Bias Adaptation, Variable-Length Digits, Overflow Checks, xn-- Labels, the 63-Octet Limit, NFC and Canonical A-Labels (so that `தமிழ்.இந்தியா` becomes `xn--rlcus7b3d.xn--xkc2dl3a5ee0h` and back, and `999999999999` is refused instead of wrapping)

**Goal:**
- Build the pieces:
  - **Punycode** (RFC 3492): turn any Unicode string into letters, digits and hyphens only, and back, exactly. The ASCII letters are kept as they are; every other character is written as a **delta** (how far to jump from the last one) in a clever base-36 number system whose digit widths adapt to the text (**bias adaptation**).
  - **Overflow checks** in the decoder, because the input comes from strangers: `999999999999` must be an error, not a wrapped number that decodes to a random character.
  - **Labels** (the parts between dots of a domain name): a non-ASCII label becomes `xn--` + Punycode (an **A-label**); the result must fit in **63** characters; hyphens can't start or end a label; `--` in positions 3–4 is reserved for `xn--`; input must be in **NFC**; an incoming `xn--` label must decode **and** re-encode to itself.
  - **Domain names:** split on `.` and the three other dots that phones type (`。`, `．`, `｡`), convert each label, total at most 253 characters.
- Get every corner right: an empty string, a string with no ASCII (no `-` delimiter), a string that is all ASCII (`abc` → `abc-`), uppercase digits in the input, the **last** hyphen as the delimiter, a surrogate code point, a code point past U+10FFFF, `-abc`, `xn--` labels that don't decode, a decomposed `ü`, a root dot at the end.
- Know the limits: Punycode is short for one script (a 10-letter Tamil word: **15.8 characters**, half its UTF-8 size) and long for scattered code points (10 random CJK characters: **31.3**). The 63 limit is about 37 Tamil letters but only about 19 random CJK ones.
- Ready for: "How do domain names with Tamil or Chinese letters work?", "Design Punycode", "Why is the delimiter the last hyphen?", "How do you defend a decoder against hostile input?", "Why must an A-label round-trip?".

**Run:** `javac PunyLab.java && java PunyLab` on JDK 21 (about 2 s: the RFC samples, the hand rows, 20,000 random strings with 3 checks each, 5,000 labels against `java.net.IDN`, 5,000 random ASCII strings decoded, the length table, then 13 planted bugs). `java PunyLab FILE` also writes the dump for `xcheck.py`. `java BuiltIns.java` shows the JDK traps in Section 8.

**How this was verified, honestly:**
- `PunyLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `1e135f92`), and the pasted output is a 7th. `BuiltIns` too (md5 `707175a8`, 3 runs).
- **From memory:** the RFC 3492 constants (base 36, tmin 1, tmax 26, skew 38, damp 700, initial bias 72, initial n 128), the seven sample strings of its section 7.1 that I used, and the label rules (63 octets, 253 for a name, `xn--`, the four dots). The samples came out exactly as remembered, and Python's own codec agreed (below). My label rules are **a simplified IDNA**: real IDNA2008 has a table of allowed code points and context rules for some characters (for example the Tamil virama is allowed but some joiners only in context); mine allows letters, digits and the two kinds of combining marks. The ".இந்தியா" (India in Tamil) and ".भारत" top-level domains are real as far as I remember.
- **What was checked on the box, not from memory:**
  - the 7 RFC samples encode **and** decode exactly; 30 hand rows give exactly the expected answer or error
  - 20,000 random strings mixing ASCII, Latin-1, Tamil, Devanagari, CJK, kana, Hangul and emoji (0–20 code points): decode(encode(s)) = s; the same with the digits upper-cased; the output is ASCII only
  - **5,000 random labels** (Tamil, Devanagari, CJK, Hiragana, Hangul letters with ASCII letters, digits and hyphens) give exactly what **`java.net.IDN.toASCII`** gives, including the same 268 refusals (all of them labels over 63 characters)
  - **65,044 checks, 0 failed.** **13 planted bugs** each fail at least one check.
- **An independent check:** `xcheck.py` gives the dumped strings to **Python's own `punycode` and `idna` codecs**: 0 of 20,000 encodings differ, 0 of 5,000 labels differ, 0 of 9 non-ASCII hand rows differ. Of 5,000 random ASCII strings decoded, 4,855 give the same answer and **145 differ, all in two explained ways**: 129 start with the only `-` (Python ignores it; the RFC's sample code, which I follow, reads it as a bad digit) and 16 decode to a **surrogate** (Python returns it; I refuse it, because a Java `String` can't hold one as a character). A test of the test changes 100 encodings in a copy: exactly 100 differ.
- **What I changed after a run, disclosed:**
  - **Three of my hand rows were wrong, not the code:** I expected `इंडिया` → `xn--h2brj9c`, but that A-label is **भारत** (I mixed up the two Hindi words); the row now uses भारत, and Python confirms it. My "not canonical" example `xn--abc-` was refused earlier by the hyphen rule, so it never reached the canonical check; it is now an A-label that decodes to a decomposed `ü` (and the error now says which inner rule failed). My first "too long" example (6 × தமிழ், 30 code points) is **not** too long: it repeats, so Punycode squeezes it to 44 characters. It stays as a row that passes, with 30 different letters (52 characters, fits) and 42 letters (67, too long).
  - **A planted bug that crashed instead of failing:** my first threshold bug (no clamp at tmax) divided by zero. I replaced it with `T_LOW_EDGE` (`<` for `<=` at the low edge), and the bug runs now count an exception as a failure instead of stopping.
  - **The random checks stopped at the first exception under some bugs** (a decoder error thrown outside a check); each check now catches its own error, so the counts are real.
  - **`xcheck.py` mis-sorted the surrogate cases** (it compared a variable I had already shortened to "error"); after the fix the 16 cases show under their own heading. Java's answers didn't change.
  - I rewrote one line of `BuiltIns` (the int-overflow example) whose first wording was confusing.

---

## 1. Words you need today
- **Code point:** the number Unicode gives a character: `A` = U+0041, `த` = U+0BA4, 😀 = U+1F600.
- **Basic code point:** one below 128 (ASCII). Punycode copies these as they are.
- **Domain label:** one part of a name between dots: `example` in `www.example.com`.
- **LDH:** letters, digits, hyphen: the only characters the old DNS rules allow in a label.
- **IDN (internationalised domain name):** a domain name with non-ASCII letters, like `தமிழ்.இந்தியா`.
- **A-label:** the ASCII form of a non-ASCII label: `xn--` + Punycode. **U-label:** the Unicode form.
- **Delimiter:** the **last** `-` in a Punycode string; before it, the basic code points; after it, the encoded deltas.
- **Delta:** how many steps the decoder's state moves before the next insertion (it packs "which character" and "where").
- **Generalised variable-length integer:** a number written as base-36 digits where each digit's **threshold** t says whether more digits follow (digit < t: last digit).
- **Bias:** a number that sets the thresholds; it **adapts** after each character so the next delta is written in few digits.
- **NFC:** a Unicode normal form where `u` + combining diaeresis is stored as one `ü`. Two strings that look the same must be NFC to be equal.
- **Surrogate:** a code point in U+D800–U+DFFF, reserved for UTF-16's pairs; not a character on its own.

## 2. Requirements
**Functional:**
1. `encode(int[] codePoints)` → Punycode text; `decode(String)` → code points, or the first error (bad digit, truncated, overflow, past U+10FFFF, surrogate, non-ASCII before the delimiter).
2. `toAscii(label)`: lower-case ASCII letters, check hyphens, LDH for ASCII labels, verify any `xn--` label, NFC and allowed characters for non-ASCII labels, then `xn--` + Punycode, at most 63 characters.
3. `toUnicode(label)`: the same checks, then decode an A-label.
4. `domainToAscii(name)`: split on the four dots, keep one trailing root dot, at most 253 characters.

**Non-functional:**
- **Exact and reversible:** decode(encode(s)) = s for every string of code points.
- **Safe on hostile input:** no int overflow, no exception other than the library's own error, no unbounded loops.
- **Canonical:** one Unicode label has exactly one A-label; an A-label that isn't the canonical one is refused (otherwise two different-looking names could be "the same" or a filter could be bypassed).

## 3. Entities and responsibilities
| Piece | Responsibility | Lab name |
|---|---|---|
| Parameters | the RFC's seven constants | `BASE`, `TMIN`, `TMAX`, `SKEW`, `DAMP`, `BIAS0`, `N0` |
| Bias adaptation | the new bias after each delta | `adapt` |
| Threshold | t for the digit at position k | `threshold` |
| Digits | 0–25 = a–z, 26–35 = 0–9; either case in | `digit`, `value` |
| Encoder | basic code points, delimiter, then deltas in increasing code-point order | `encode` |
| Decoder | basic part, then deltas → insertions, every overflow checked | `decode` |
| Label rules | hyphens, LDH, NFC, allowed characters, A-label check, 63 | `toAscii`, `toUnicode` |
| Name rules | four dots, root dot, 253 | `domainToAscii` |
| Error | one checked exception with a message | `Bad` |

## 4. The flow
**Encoding `Bücher`:**
1. Copy the basic code points in order: `Bcher`; there are some, so add the delimiter: `Bcher-`.
2. The decoder will start at n = 128 and position 0. The smallest non-basic code point is `ü` = 252. Jump n to 252: delta += (252 − 128) × (5 + 1) = **744** (6 = the string length the decoder will have, one more than the 5 basic letters).
3. Walk the string: `B` is smaller than n, delta = 745; `ü` equals n: write 745 as a variable-length integer: **`kva`** (Section 9). Adapt the bias. The rest are smaller.
4. Result `Bcher-kva`; the label is lower-cased first, so the A-label is `xn--bcher-kva`.

**Decoding is the same walk backwards:** read the digits into a delta, adapt the bias the same way, then n += delta ÷ (length + 1) and the position = delta mod (length + 1), insert, and go on.

## 5. APIs
```java
String encode(int[] codePoints) throws Bad;   // "Bcher-kva"
int[] decode(String punycode) throws Bad;     // case-insensitive digits; checks every overflow
String toAscii(String label) throws Bad;      // "xn--bcher-kva", or Bad("label longer than 63") ...
String toUnicode(String label) throws Bad;    // "bücher"
String domainToAscii(String name) throws Bad; // "xn--rlcus7b3d.xn--xkc2dl3a5ee0h"
```
- Code points in and out, not `String`/`char`, so a supplementary character (😀 = two `char`s) is one unit, and a surrogate can be refused.
- A real library also returns **which rule** failed (here the message), because a registrar must explain a refusal.

## 6. The key design decisions
1. **Last hyphen is the delimiter.** The basic part may itself contain hyphens (`Hello-Another-Way-`), and the encoded part never does, so the last one is the only safe choice (`FIRST_DELIM` fails 477 checks).
2. **No delimiter when there are no basic code points.** `そのスピードで` is `d9juau41awczczp`, not `-d9ju…` (`DELIM_ALWAYS` fails 32,833: the decoder reads the leading `-` as a bad digit).
3. **Deltas, not code points.** Characters of one script sit close together, so the jumps are small, and the bias makes small jumps cheap: a Tamil word costs about 1.6 characters per letter.
4. **Check every multiplication and addition in the decoder** against `Integer.MAX_VALUE` **before** doing it, exactly as the RFC's sample code does. Hostile input is the normal case for a decoder.
5. **Refuse surrogates and anything past U+10FFFF.** Python accepts a surrogate; a Java `String` can't represent it as a character, and an A-label that decodes to one is not a real name.
6. **Case-insensitive digits in, lower-case out.** DNS is case-insensitive, so `XN--BCHER-KVA` must work, and the canonical form is lower case.
7. **Verify A-labels by round trip.** Decode, run the U-label through `toAscii`, and require the same string. That rejects non-NFC payloads and anything the encoder would never produce.
8. **63 is counted on the A-label,** after `xn--` and Punycode, never on the Unicode letters (`LABEL_LEN_CODEPOINTS` fails 269).
9. **Lower-case only ASCII letters, with no locale.** `toLowerCase()` in a Turkish locale turns `I` into a dotless `ı` (Section 8).

## 7. The full program
```java
import java.util.*; import java.io.*; import java.text.Normalizer;
// Low-Level Design Day 128: Punycode (RFC 3492) and internationalised domain labels: an encoder and decoder with bias adaptation and
// overflow checks, label rules (xn--, 63 octets, hyphens, NFC, canonical A-labels) and whole domain names; checked against the RFC's
// sample strings, hand rows, round trips, java.net.IDN, then planted bugs. Run: java PunyLab [dumpFile]
public class PunyLab {
    static final int BASE = 36, TMIN = 1, TMAX = 26, SKEW = 38, DAMP = 700, BIAS0 = 72, N0 = 128, MAXINT = Integer.MAX_VALUE;
    static String BUG = ""; static boolean bug(String b) { return BUG.equals(b); }
    static class Bad extends Exception { Bad(String m) { super(m); } }

    static int adapt(int delta, int numPoints, boolean first) {
        delta = first ? delta / (bug("ADAPT_DAMP_2") ? 2 : DAMP) : delta / 2;
        if (!bug("ADAPT_NO_NUMPOINTS")) delta += delta / numPoints;
        int k = 0;
        while (delta > ((BASE - TMIN) * TMAX) / 2) { delta /= BASE - TMIN; k += BASE; }
        return k + (BASE - TMIN + 1) * delta / (delta + SKEW);
    }
    static int threshold(int k, int bias) { return (bug("T_LOW_EDGE") ? k < bias : k <= bias) ? TMIN : k >= bias + TMAX ? TMAX : k - bias; }
    static char digit(int d) { return (char) (d < 26 ? 'a' + d : '0' + d - 26); }
    static int value(char c) {
        if (c >= 'a' && c <= 'z') return c - 'a';
        if (c >= 'A' && c <= 'Z') return bug("UPPERCASE_DIGITS_REJECTED") ? BASE : c - 'A';
        if (c >= '0' && c <= '9') return c - '0' + 26;
        return BASE;                                                            // not a digit
    }
    static int bias0() { return bug("BIAS0_36") ? 36 : BIAS0; }

    // RFC 3492 section 6.3: code points in, ASCII out
    static String encode(int[] in) throws Bad {
        StringBuilder out = new StringBuilder(); int n = N0, delta = 0, bias = bias0();
        for (int c : in) if (c < 0x80) out.append((char) c);
        int b = out.length(), h = b;
        if (b > 0 || bug("DELIM_ALWAYS")) out.append('-');
        while (h < in.length) {
            int m = MAXINT; for (int c : in) if (c >= n && c < m) m = c;
            if (m - n > (MAXINT - delta) / (h + 1)) throw new Bad("overflow");
            delta += (m - n) * (h + 1); n = m;
            for (int c : in) {
                if (c < n) { if (delta == MAXINT) throw new Bad("overflow"); delta++; }
                if (c == n) {
                    int q = delta;
                    for (int k = BASE; ; k += BASE) {
                        int t = threshold(k, bias); if (q < t) break;
                        out.append(digit(t + (q - t) % (BASE - t))); q = (q - t) / (BASE - t);
                    }
                    out.append(digit(q)); bias = adapt(delta, h + 1, h == b); delta = 0; h++;
                }
            }
            delta++; n++;
        }
        return out.toString();
    }
    // RFC 3492 section 6.2: ASCII in, code points out (every overflow refused, as in the RFC's sample code)
    static int[] decode(String in) throws Bad {
        List<Integer> out = new ArrayList<>(); int n = N0, i = 0, bias = bias0();
        int b = bug("FIRST_DELIM") ? Math.max(0, in.indexOf('-')) : Math.max(0, in.lastIndexOf('-'));
        for (int j = 0; j < b; j++) { char c = in.charAt(j); if (c >= 0x80) throw new Bad("non-basic before the delimiter"); out.add((int) c); }
        for (int p = b > 0 ? b + 1 : 0; p < in.length(); ) {
            int oldi = i, w = 1;
            for (int k = BASE; ; k += BASE) {
                if (p >= in.length()) throw new Bad("truncated");
                int d = value(in.charAt(p++)); if (d >= BASE) throw new Bad("bad digit");
                if (d > (MAXINT - i) / w && !bug("NO_OVERFLOW_CHECK")) throw new Bad("overflow");
                i += d * w; int t = threshold(k, bias); if (d < t) break;
                if (w > MAXINT / (BASE - t) && !bug("NO_OVERFLOW_CHECK")) throw new Bad("overflow");
                w *= BASE - t;
            }
            int len = out.size() + 1; bias = adapt(i - oldi, len, oldi == 0);
            if (i / len > MAXINT - n && !bug("NO_OVERFLOW_CHECK")) throw new Bad("overflow");
            n += i / len; i %= len;
            if (n < 0 || i < 0 || n > 0x10FFFF) throw new Bad("beyond U+10FFFF");
            if (n >= 0xD800 && n <= 0xDFFF && !bug("NO_SURROGATE_CHECK")) throw new Bad("surrogate");
            out.add(i, n); i++;
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
    static String str(int[] cps) { return new String(cps, 0, cps.length); }

    // one label to ASCII (the lab's IDNA rules, simpler than IDNA2008: no full mapping tables)
    static String toAscii(String label) throws Bad {
        if (label.isEmpty()) throw new Bad("empty label");
        boolean ascii = label.chars().allMatch(c -> c < 0x80);
        StringBuilder low = new StringBuilder();
        for (char c : label.toCharArray()) low.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
        String s = low.toString();
        if (s.startsWith("-") || s.endsWith("-")) throw new Bad("hyphen at the start or end");
        String out;
        if (ascii) {
            for (char c : s.toCharArray()) if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-')) throw new Bad("bad character U+" + String.format("%04X", (int) c));
            if (s.length() >= 4 && s.startsWith("--", 2)) {
                if (!s.startsWith("xn--")) { if (!bug("HYPHEN_34_ALLOWED")) throw new Bad("-- in positions 3-4"); }
                else if (!bug("ALABEL_NOT_VERIFIED")) {
                    String u; try { u = str(decode(s.substring(4))); } catch (Bad e) { throw new Bad("bad A-label (" + e.getMessage() + ")"); }
                    String back; try { back = toAscii(u); } catch (Bad e) { throw new Bad("bad A-label (" + e.getMessage() + ")"); }
                    if (u.chars().allMatch(c -> c < 0x80) || !back.equals(s)) throw new Bad("bad A-label (not canonical)");
                }
            }
            out = s;
        } else {
            if (!bug("NFC_NOT_CHECKED") && !Normalizer.isNormalized(s, Normalizer.Form.NFC)) throw new Bad("not NFC");
            for (int c : s.codePoints().toArray()) {
                int ty = Character.getType(c);
                boolean ok = c < 0x80 ? (c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-') : Character.isLetterOrDigit(c) || ty == Character.NON_SPACING_MARK || ty == Character.COMBINING_SPACING_MARK;
                if (!ok) throw new Bad("bad character U+" + String.format("%04X", c));
            }
            out = "xn--" + encode(s.codePoints().toArray());
        }
        if ((bug("LABEL_LEN_CODEPOINTS") ? label.codePointCount(0, label.length()) : out.length()) > 63) throw new Bad("label longer than 63");
        return out;
    }
    static String toUnicode(String label) throws Bad {
        String a = toAscii(label); return a.startsWith("xn--") ? str(decode(a.substring(4))) : a;
    }
    static String domainToAscii(String d) throws Bad {
        String[] parts = d.split("[.\u3002\uFF0E\uFF61]", -1); StringJoiner j = new StringJoiner(".");
        for (int k = 0; k < parts.length; k++) { if (k == parts.length - 1 && parts[k].isEmpty() && k > 0) { j.add(""); break; } j.add(toAscii(parts[k])); }
        String r = j.toString(); if ((r.endsWith(".") ? r.length() - 1 : r.length()) > 253) throw new Bad("name longer than 253"); return r;
    }
    static String tryIt(Callable c) { try { return c.call(); } catch (Bad e) { return "error: " + e.getMessage(); } }
    interface Callable { String call() throws Bad; }
    static String hex(int[] c) { StringJoiner j = new StringJoiner(" "); for (int x : c) j.add(Integer.toHexString(x)); return j.toString(); }

    // ---------------- checks ----------------
    static long checks, fails; static boolean quiet;
    static void ck(boolean ok, String what) { checks++; if (!ok) { fails++; if (!quiet && fails <= 5) System.out.println("  FAILED: " + what); } }
    static final String[][] RFC = {                                             // RFC 3492 section 7.1 samples (L, M, N, P, Q, R, S), from memory
        {"3年B組金八先生", "3B-ww4c5e180e575a65lsy2b"},
        {"安室奈美恵-with-SUPER-MONKEYS", "-with-SUPER-MONKEYS-pc58ag80a8qai00g7n9n"},
        {"Hello-Another-Way-それぞれの場所", "Hello-Another-Way--fc4qua05auwb3674vfr0b"},
        {"MajiでKoiする5秒前", "MajiKoi5-783gue6qz075azm5e"},
        {"パフィーdeルンバ", "de-jg4avhby1noc0d"},
        {"そのスピードで", "d9juau41awczczp"},
        {"-> $1.00 <-", "-> $1.00 <--"}};
    static final String[][] ROWS = {
        {"label", "Bücher", "xn--bcher-kva"}, {"label", "münchen", "xn--mnchen-3ya"}, {"label", "தமிழ்", "xn--rlcus7b3d"},
        {"label", "भारत", "xn--h2brj9c"}, {"label", "XN--BCHER-KVA", "xn--bcher-kva"}, {"label", "NONNFC", "error: bad A-label (not NFC)"},
        {"label", "xn--zz", "error: bad A-label (truncated)"}, {"label", "ab--cd", "error: -- in positions 3-4"}, {"label", "-abc", "error: hyphen at the start or end"},
        {"label", "mu\u0308nchen", "error: not NFC"}, {"label", "a b", "error: bad character U+0020"}, {"label", "", "error: empty label"},
        {"label", "தமிழ்தமிழ்தமிழ்தமிழ்தமிழ்தமிழ்", "xn--rlcaaaaa9dbbbbb2eccccc7qddddd54aeeeee"}, {"label", "அஆஇஈஉஊஎஏஐஒஓஔகஙசஞடணதநபமயரலவழளறன", "xn--vkccdefg2aijulmn0dp8dr6eta4fvav6gyaz0a0a2a2a3a"}, {"label", "அஆஇஈஉஊஎஏஐஒஓஔகஙசஞடணதநபமயரலவழளறனஅஆஇஈஉஊஎஏஐஒஓஔ", "error: label longer than 63"}, {"label", "a".repeat(63), "a".repeat(63)}, {"label", "a".repeat(64), "error: label longer than 63"},
        {"unicode", "xn--rlcus7b3d", "தமிழ்"}, {"unicode", "XN--MNCHEN-3YA", "münchen"},
        {"domain", "தமிழ்.இந்தியா", "xn--rlcus7b3d.xn--xkc2dl3a5ee0h"}, {"domain", "Bücher.example.", "xn--bcher-kva.example."}, {"domain", "例え\u3002テスト", "xn--r8jz45g.xn--zckzah"},
        {"domain", "a..b", "error: empty label"},
        {"decode", "999999999999", "error: overflow"}, {"decode", "-abc", "error: bad digit"}, {"decode", "abc-", "abc"}, {"decode", "\u00e9-a", "error: non-basic before the delimiter"},
        {"decode", "SURROGATE", "error: surrogate"}, {"decode", "BCHER-KVA", "BüCHER"}, {"decode", "egbpdaj6bu4bxfgehfvwxn", "ليهمابتكلموشعربي؟"}};
    static String special(String x) { return x.equals("SURROGATE") ? tryIt(() -> encode(new int[]{0x61, 0xD800})) : x.equals("NONNFC") ? "xn--" + tryIt(() -> encode("mu\u0308nchen".codePoints().toArray())) : x; }
    static Random rnd;
    static final int[][] SCRIPTS = {{0x20, 0x7E}, {0xC0, 0xFF}, {0x0B80, 0x0BFF}, {0x0900, 0x097F}, {0x4E00, 0x9FFF}, {0x3041, 0x30FF}, {0xAC00, 0xD7A3}, {0x1F300, 0x1F64F}};
    static int[] randomString(int maxLen) {
        int n = rnd.nextInt(maxLen + 1), k = 1 + rnd.nextInt(3); int[][] sc = new int[k][]; for (int j = 0; j < k; j++) sc[j] = SCRIPTS[rnd.nextInt(SCRIPTS.length)];
        int[] c = new int[n]; for (int j = 0; j < n; j++) { int[] r = sc[rnd.nextInt(k)]; c[j] = r[0] + rnd.nextInt(r[1] - r[0] + 1); } return c;
    }
    static final int[][] LETTERS = {{0x0B85, 0x0BB9}, {0x0905, 0x0939}, {0x4E00, 0x9FA5}, {0x3041, 0x3096}, {0xAC00, 0xD7A3}};
    static String randomLabel() {
        int[] r = LETTERS[rnd.nextInt(LETTERS.length)]; int n = 1 + rnd.nextInt(rnd.nextInt(4) == 0 ? 40 : 12); StringBuilder sb = new StringBuilder();
        for (int j = 0; j < n; j++) {
            int x = rnd.nextInt(10);
            if (x == 0) sb.append((char) ('a' + rnd.nextInt(26))); else if (x == 1) sb.append((char) ('0' + rnd.nextInt(10)));
            else if (x == 2 && j > 0 && j < n - 1 && j != 2 && j != 3) sb.append('-');
            else { int c; do c = r[0] + rnd.nextInt(r[1] - r[0] + 1); while (!Character.isLetter(c)); sb.appendCodePoint(c); }
        }
        return sb.toString();
    }
    static PrintWriter dump;
    static void runChecks() throws Bad {
        checks = 0; fails = 0; rnd = new Random(128);
        for (String[] r : RFC) { ck(tryIt(() -> encode(r[0].codePoints().toArray())).equals(r[1]), "rfc encode " + r[1]); ck(tryIt(() -> str(decode(r[1]))).equals(r[0]), "rfc decode " + r[1]); }
        for (String[] r : ROWS) {
            String in = special(r[1]);
            String got = switch (r[0]) { case "label" -> tryIt(() -> toAscii(in)); case "unicode" -> tryIt(() -> toUnicode(in)); case "domain" -> tryIt(() -> domainToAscii(in)); default -> tryIt(() -> str(decode(in))); };
            ck(got.equals(r[2]), r[0] + " " + r[1] + " -> " + got);
        }
        long rt = 0, upper = 0, ascii = 0;                                       // 20,000 random strings: round trip, digits in either case, ASCII only
        for (int s = 0; s < 20_000; s++) {
            int[] c = randomString(20); String e = tryIt(() -> encode(c));
            ck(tryIt(() -> hex(decode(e))).equals(hex(c)), "round trip " + hex(c)); rt++;
            int cut = e.lastIndexOf('-') + 1; String up = e.substring(0, cut) + e.substring(cut).toUpperCase(Locale.ROOT);
            ck(tryIt(() -> hex(decode(up))).equals(hex(c)), "uppercase digits " + e); upper++;
            ck(e.chars().allMatch(x -> x < 0x80) && (c.length == 0 || !e.equals("-")), "ascii " + e); ascii++;
            if (dump != null) dump.println("E\t" + hex(c) + "\t" + e);
        }
        long same = 0, idnErr = 0, tooLong = 0;                                               // 5,000 labels against java.net.IDN (IDNA2003, STD3 rules)
        for (int s = 0; s < 5_000; s++) {
            String l = randomLabel(); if (!Normalizer.normalize(l, Normalizer.Form.NFKC).equals(l)) { s--; continue; }
            String mine = tryIt(() -> toAscii(l)), jdk;
            try { jdk = java.net.IDN.toASCII(l, java.net.IDN.ALLOW_UNASSIGNED | java.net.IDN.USE_STD3_ASCII_RULES); } catch (IllegalArgumentException e) { jdk = "error"; idnErr++; }
            if (mine.equals("error: label longer than 63")) tooLong++;
            boolean ok = mine.startsWith("error") ? jdk.equals("error") : mine.equals(jdk); ck(ok, "IDN " + l + " " + mine + " vs " + jdk); if (ok) same++;
            if (dump != null) dump.println("L\t" + hex(l.codePoints().toArray()) + "\t" + mine);
        }
        int dec = 0;                                                             // 5,000 random ASCII strings decoded (for the Python comparison)
        String alpha = "abcxyz0189-ABZ";
        for (int s = 0; s < 5_000; s++) {
            StringBuilder g = new StringBuilder(); int n = rnd.nextInt(12); for (int j = 0; j < n; j++) g.append(alpha.charAt(rnd.nextInt(alpha.length())));
            String r = tryIt(() -> hex(decode(g.toString()))); if (!r.startsWith("error")) dec++;
            if (dump != null) dump.println("G\t" + g + "\t" + r);
        }
        for (String[] r : ROWS) if (dump != null && !r[2].startsWith("error") && (r[0].equals("label") || r[0].equals("domain")) && !r[1].chars().allMatch(c -> c < 0x80)) {
            String a = r[0].equals("label") ? tryIt(() -> toAscii(r[1])) : tryIt(() -> domainToAscii(r[1])); dump.println("H\t" + hex(r[1].codePoints().toArray()) + "\t" + a);
        }
        if (!quiet) System.out.printf("  random: %,d round trips, %,d uppercase-digit decodes, %,d ASCII-only outputs; java.net.IDN agreed on %,d of 5,000 labels (%,d refused by the JDK; mine refused %,d as longer than 63); %,d of 5,000 random ASCII strings decode%n", rt, upper, ascii, same, idnErr, tooLong, dec);
    }
    public static void main(String[] args) throws Exception {
        System.out.println("== 1. The RFC 3492 samples ==");
        for (String[] r : RFC) System.out.printf("  %-30s -> %s%n", r[0], encode(r[0].codePoints().toArray()));
        System.out.println("\n== 2. Hand rows ==");
        for (String[] r : ROWS) {
            String in = special(r[1]);
            String got = switch (r[0]) { case "label" -> tryIt(() -> toAscii(in)); case "unicode" -> tryIt(() -> toUnicode(in)); case "domain" -> tryIt(() -> domainToAscii(in)); default -> tryIt(() -> str(decode(in))); };
            System.out.printf("  %-7s %-34s -> %s%s%n", r[0], in.length() > 34 ? in.substring(0, 31) + "..." : in, got, got.equals(r[2]) ? "" : "   EXPECTED " + r[2]);
        }
        System.out.println("\n== 3. All checks ==");
        if (args.length > 0) dump = new PrintWriter(args[0], "UTF-8");
        runChecks(); if (dump != null) { dump.close(); dump = null; }
        System.out.printf("  %,d checks, %d failed%n", checks, fails);
        System.out.println("\n== 4. How long are A-labels? (10,000 random 10-letter words per script) ==");
        String[] names = {"Tamil", "Devanagari", "CJK", "Hiragana", "Hangul"}; Random r2 = new Random(1280);
        for (int s = 0; s < LETTERS.length; s++) {
            long u8 = 0, pc = 0; for (int k = 0; k < 10_000; k++) { StringBuilder sb = new StringBuilder(); while (sb.codePointCount(0, sb.length()) < 10) { int c = LETTERS[s][0] + r2.nextInt(LETTERS[s][1] - LETTERS[s][0] + 1); if (Character.isLetter(c)) sb.appendCodePoint(c); }
                u8 += sb.toString().getBytes("UTF-8").length; pc += encode(sb.codePoints().toArray()).length(); }
            System.out.printf("  %-10s UTF-8 %5.1f bytes, Punycode %5.1f characters (+4 for xn--)%n", names[s], u8 / 1e4, pc / 1e4);
        }
        System.out.println("\n== 5. Planted bugs (each must fail at least one check) ==");
        String[] bugs = {"ADAPT_DAMP_2", "ADAPT_NO_NUMPOINTS", "T_LOW_EDGE", "BIAS0_36", "DELIM_ALWAYS", "FIRST_DELIM", "UPPERCASE_DIGITS_REJECTED", "NO_OVERFLOW_CHECK",
                         "NO_SURROGATE_CHECK", "LABEL_LEN_CODEPOINTS", "ALABEL_NOT_VERIFIED", "NFC_NOT_CHECKED", "HYPHEN_34_ALLOWED"};
        int caught = 0; quiet = true;
        for (String b : bugs) { BUG = b; long f; try { runChecks(); f = fails; } catch (Exception e) { f = fails + 1; System.out.println("  (" + b + " stopped the run: " + e + ")"); } BUG = ""; caught += f > 0 ? 1 : 0; System.out.printf("  %-26s %,6d failed checks%s%n", b, f, f > 0 ? "" : "  NOT CAUGHT"); }
        System.out.printf("caught %d of %d%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
== 1. The RFC 3492 samples ==
  3年B組金八先生                       -> 3B-ww4c5e180e575a65lsy2b
  安室奈美恵-with-SUPER-MONKEYS       -> -with-SUPER-MONKEYS-pc58ag80a8qai00g7n9n
  Hello-Another-Way-それぞれの場所      -> Hello-Another-Way--fc4qua05auwb3674vfr0b
  MajiでKoiする5秒前                  -> MajiKoi5-783gue6qz075azm5e
  パフィーdeルンバ                      -> de-jg4avhby1noc0d
  そのスピードで                        -> d9juau41awczczp
  -> $1.00 <-                    -> -> $1.00 <--

== 2. Hand rows ==
  label   Bücher                             -> xn--bcher-kva
  label   münchen                            -> xn--mnchen-3ya
  label   தமிழ்                              -> xn--rlcus7b3d
  label   भारत                               -> xn--h2brj9c
  label   XN--BCHER-KVA                      -> xn--bcher-kva
  label   xn--munchen-gie                    -> error: bad A-label (not NFC)
  label   xn--zz                             -> error: bad A-label (truncated)
  label   ab--cd                             -> error: -- in positions 3-4
  label   -abc                               -> error: hyphen at the start or end
  label   münchen                           -> error: not NFC
  label   a b                                -> error: bad character U+0020
  label                                      -> error: empty label
  label   தமிழ்தமிழ்தமிழ்தமிழ்தமிழ்தமிழ்     -> xn--rlcaaaaa9dbbbbb2eccccc7qddddd54aeeeee
  label   அஆஇஈஉஊஎஏஐஒஓஔகஙசஞடணதநபமயரலவழளறன     -> xn--vkccdefg2aijulmn0dp8dr6eta4fvav6gyaz0a0a2a2a3a
  label   அஆஇஈஉஊஎஏஐஒஓஔகஙசஞடணதநபமயரலவழளறனஅ... -> error: label longer than 63
  label   aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa... -> aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
  label   aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa... -> error: label longer than 63
  unicode xn--rlcus7b3d                      -> தமிழ்
  unicode XN--MNCHEN-3YA                     -> münchen
  domain  தமிழ்.இந்தியா                      -> xn--rlcus7b3d.xn--xkc2dl3a5ee0h
  domain  Bücher.example.                    -> xn--bcher-kva.example.
  domain  例え。テスト                             -> xn--r8jz45g.xn--zckzah
  domain  a..b                               -> error: empty label
  decode  999999999999                       -> error: overflow
  decode  -abc                               -> error: bad digit
  decode  abc-                               -> abc
  decode  é-a                                -> error: non-basic before the delimiter
  decode  a-rc4g                             -> error: surrogate
  decode  BCHER-KVA                          -> BüCHER
  decode  egbpdaj6bu4bxfgehfvwxn             -> ليهمابتكلموشعربي؟

== 3. All checks ==
  random: 20,000 round trips, 20,000 uppercase-digit decodes, 20,000 ASCII-only outputs; java.net.IDN agreed on 5,000 of 5,000 labels (268 refused by the JDK; mine refused 268 as longer than 63); 2,616 of 5,000 random ASCII strings decode
  65,044 checks, 0 failed

== 4. How long are A-labels? (10,000 random 10-letter words per script) ==
  Tamil      UTF-8  30.0 bytes, Punycode  15.8 characters (+4 for xn--)
  Devanagari UTF-8  30.0 bytes, Punycode  15.7 characters (+4 for xn--)
  CJK        UTF-8  30.0 bytes, Punycode  31.3 characters (+4 for xn--)
  Hiragana   UTF-8  30.0 bytes, Punycode  17.4 characters (+4 for xn--)
  Hangul     UTF-8  30.0 bytes, Punycode  30.8 characters (+4 for xn--)

== 5. Planted bugs (each must fail at least one check) ==
  ADAPT_DAMP_2                3,702 failed checks
  ADAPT_NO_NUMPOINTS          3,417 failed checks
  T_LOW_EDGE                  4,655 failed checks
  BIAS0_36                    4,661 failed checks
  DELIM_ALWAYS               32,833 failed checks
  FIRST_DELIM                   477 failed checks
  UPPERCASE_DIGITS_REJECTED  18,063 failed checks
  NO_OVERFLOW_CHECK               1 failed checks
  NO_SURROGATE_CHECK              1 failed checks
  LABEL_LEN_CODEPOINTS          269 failed checks
  ALABEL_NOT_VERIFIED             2 failed checks
  NFC_NOT_CHECKED                 2 failed checks
  HYPHEN_34_ALLOWED               1 failed checks
caught 13 of 13
```

**What the output shows:**
- **Section 1:** the seven RFC samples, character for character as published (as I remember them, and Python agrees).
- **Section 2:** 30 hand rows, including 12 kinds of error.
- **Section 3:** 65,044 checks, 0 failed; `java.net.IDN` (the JDK's IDNA2003 implementation) agreed on every one of 5,000 labels.
- **Section 4:** Punycode's size depends on how close the code points are. Tamil and Devanagari letters sit within 128 code points of each other: about 1.6 characters per letter. CJK and Hangul spread over 11,000 to 21,000 code points: about 3.1 per character, longer than UTF-8.
- **Section 5, the planted bugs, and what they teach:**
  - `ADAPT_DAMP_2`, `ADAPT_NO_NUMPOINTS`, `T_LOW_EDGE` and `BIAS0_36` change the **number system** on both sides at once, so **every round trip still passes**. They fail only against the RFC samples and `java.net.IDN` (3,417 to 4,661 checks, almost all from the IDN comparison). Same lesson as Day 127: **a symmetric mistake survives round trips; compare with a published or independent answer.**
  - `DELIM_ALWAYS` (32,833) and `UPPERCASE_DIGITS_REJECTED` (18,063) break round trips, so they are loud.
  - `NO_OVERFLOW_CHECK`, `NO_SURROGATE_CHECK` and `HYPHEN_34_ALLOWED` fail **1** check each, `ALABEL_NOT_VERIFIED` and `NFC_NOT_CHECKED` 2: random friendly strings never hit them. Only hand rows written **as an attacker** do. A decoder's test suite must include hostile inputs on purpose.

**The independent Python check** (run on the dump of the same run):

```python
# Independent check for LLD Day 128: Python's own punycode codec (RFC 3492) and idna codec (IDNA2003) against Java's dumped answers
import sys, random, collections
E, G, L, H = [], [], [], []
for line in open(sys.argv[1], encoding='utf-8'):
    k, a, b = line.rstrip('\n').split('\t')
    cps = lambda h: ''.join(chr(int(x, 16)) for x in h.split()) if h else ''
    if k == 'E': E.append((cps(a), b))
    elif k == 'G': G.append((a, b))
    elif k == 'L': L.append((cps(a), b))
    else: H.append((cps(a), b))
def py_decode(s):
    try: return ' '.join(format(ord(c), 'x') for c in s.encode('ascii').decode('punycode'))
    except UnicodeError: return 'error'
bad_e = sum(1 for s, j in E if s.encode('punycode').decode('ascii') != j)
print(f'encode: {len(E):,} random strings, Python punycode differs from Java on {bad_e}')
kinds = collections.Counter()
for g, j in G:
    p = py_decode(g); jj = 'error' if j.startswith('error') else j
    if p == jj: kinds['same'] += 1
    elif g.startswith('-') and g.count('-') == 1 and jj == 'error': kinds['leading "-" only: Python ignores it, the RFC sample code reads it as a bad digit'] += 1
    elif j == 'error: surrogate': kinds['surrogate: Python returns it, Java refuses'] += 1
    else: kinds['OTHER'] += 1; print('  differ', repr(g), p, '|', j)
print(f'decode: {len(G):,} random ASCII strings:', dict(kinds))
def py_label(s):
    try: return s.encode('idna').decode('ascii')
    except UnicodeError: return 'error'
bad_l = sum(1 for s, j in L if py_label(s) != ('error' if j.startswith('error') else j))
print(f'labels: {len(L):,} random labels, Python idna (IDNA2003) differs from Java on {bad_l}')
bad_h = sum(1 for s, j in H if py_label(s) != j)
print(f'hand rows with non-ASCII input: {len(H)}, Python idna differs on {bad_h}')
r = random.Random(128); copy = list(E)
for i in r.sample(range(len(copy)), 100): s, j = copy[i]; copy[i] = (s, j + 'a')
print('test of the test (100 encodings changed in a copy): differ:', sum(1 for s, j in copy if s.encode('punycode').decode('ascii') != j))
```

Real output:

```text
encode: 20,000 random strings, Python punycode differs from Java on 0
decode: 5,000 random ASCII strings: {'same': 4855, 'leading "-" only: Python ignores it, the RFC sample code reads it as a bad digit': 129, 'surrogate: Python returns it, Java refuses': 16}
labels: 5,000 random labels, Python idna (IDNA2003) differs from Java on 0
hand rows with non-ASCII input: 9, Python idna differs on 0
test of the test (100 encodings changed in a copy): differ: 100
```

- **129 strings like `-abc`:** the RFC's sample code takes b = the position of the last delimiter, and when b = 0 it starts reading digits **at 0**, so the `-` is a bad digit. Python starts after the hyphen and decodes `abc`. Both are defensible; the library must pick one and say so. An encoder never produces such a string (no basic code points means no delimiter), so a strict decoder loses nothing.
- **16 surrogates:** a deliberate difference, decision 5.

## 8. How the built-in pieces work inside
```java
import java.net.IDN; import java.text.Normalizer; import java.util.*;
// LLD Day 128: the JDK pieces under a Punycode / IDN library, and their traps (each line printed by the JDK itself)
public class BuiltIns {
    static String idn(String s, int flags) { try { return IDN.toASCII(s, flags); } catch (IllegalArgumentException e) { return "IllegalArgumentException: " + e.getMessage(); } }
    public static void main(String[] a) {
        String tamil = "தமிழ்", emoji = "😀";
        System.out.println("(1) length vs code points: \"" + tamil + "\" length " + tamil.length() + ", code points " + tamil.codePointCount(0, tamil.length()) + "; \"" + emoji + "\" length " + emoji.length() + ", code points " + emoji.codePointCount(0, emoji.length()));
        System.out.println("(2) code points out and back: " + Arrays.toString(emoji.codePoints().toArray()) + " -> \"" + new String(new int[]{0x1F600}, 0, 1) + "\"; charAt(0) is a lone surrogate U+" + Integer.toHexString(emoji.charAt(0)).toUpperCase());
        System.out.println("(3) Tamil marks: U+0BCD (virama) type " + Character.getType(0x0BCD) + " = NON_SPACING_MARK " + Character.NON_SPACING_MARK + ", U+0BBF type " + Character.getType(0x0BBF) + " = COMBINING_SPACING_MARK " + Character.COMBINING_SPACING_MARK + "; isLetter: " + Character.isLetter(0x0BCD) + ", " + Character.isLetter(0x0BBF) + "; U+0BE7 isDigit " + Character.isDigit(0x0BE7));
        String dec = "mu\u0308nchen", nfc = Normalizer.normalize(dec, Normalizer.Form.NFC);
        System.out.println("(4) NFC: \"mu\\u0308nchen\" length " + dec.length() + " -> length " + nfc.length() + ", equals \"münchen\": " + nfc.equals("münchen") + "; isNormalized before: " + Normalizer.isNormalized(dec, Normalizer.Form.NFC));
        System.out.println("(5) java.net.IDN (IDNA2003): Bücher -> " + idn("Bücher", 0) + ", Straße -> " + idn("Straße", 0) + ", BÜCHER -> " + idn("BÜCHER", 0));
        System.out.println("(6) hyphens: ab--cd -> " + idn("ab--cd", IDN.USE_STD3_ASCII_RULES) + "; -abc with STD3 -> " + idn("-abc", IDN.USE_STD3_ASCII_RULES) + "; -abc without -> " + idn("-abc", 0));
        System.out.println("(7) toUnicode never throws: IDN.toUnicode(\"xn--zz\") = " + IDN.toUnicode("xn--zz") + ", IDN.toUnicode(\"xn--rlcus7b3d\") = " + IDN.toUnicode("xn--rlcus7b3d"));
        System.out.println("(8) 64 a's: " + idn("a".repeat(64), 0).replaceAll("a{64}", "a x 64"));
        System.out.println("(9) Turkish lower case: \"TITLE\".toLowerCase(tr) = " + "TITLE".toLowerCase(Locale.forLanguageTag("tr")) + ", toLowerCase(Locale.ROOT) = " + "TITLE".toLowerCase(Locale.ROOT));
        System.out.println("(10) int wraps: Integer.MAX_VALUE + 1 = " + (Integer.MAX_VALUE + 1) + "; 36^6 = " + 2176782336L + ": (int) Math.pow(36, 6) = " + (int) Math.pow(36, 6) + " (a double cast clamps), (int) 2176782336L = " + (int) 2176782336L + " (a long cast wraps)");
        System.out.println("(11) split drops trailing empties: \"a.b.\".split(\"\\\\.\") has " + "a.b.".split("\\.").length + " parts, split(\"\\\\.\", -1) has " + "a.b.".split("\\.", -1).length);
        System.out.println("(12) dots: U+3002 " + "例え\u3002テスト".split("[.\u3002\uFF0E\uFF61]").length + " labels; IDN.toASCII(\"例え\\u3002テスト\") = " + idn("例え\u3002テスト", 0));
    }
}
```

Real output (JDK 21):

```text
(1) length vs code points: "தமிழ்" length 5, code points 5; "😀" length 2, code points 1
(2) code points out and back: [128512] -> "😀"; charAt(0) is a lone surrogate U+D83D
(3) Tamil marks: U+0BCD (virama) type 6 = NON_SPACING_MARK 6, U+0BBF type 8 = COMBINING_SPACING_MARK 8; isLetter: false, false; U+0BE7 isDigit true
(4) NFC: "mu\u0308nchen" length 8 -> length 7, equals "münchen": true; isNormalized before: false
(5) java.net.IDN (IDNA2003): Bücher -> xn--bcher-kva, Straße -> strasse, BÜCHER -> xn--bcher-kva
(6) hyphens: ab--cd -> ab--cd; -abc with STD3 -> IllegalArgumentException: Has leading or trailing hyphen; -abc without -> -abc
(7) toUnicode never throws: IDN.toUnicode("xn--zz") = xn--zz, IDN.toUnicode("xn--rlcus7b3d") = தமிழ்
(8) 64 a's: IllegalArgumentException: The label in the input is too long
(9) Turkish lower case: "TITLE".toLowerCase(tr) = tıtle, toLowerCase(Locale.ROOT) = title
(10) int wraps: Integer.MAX_VALUE + 1 = -2147483648; 36^6 = 2176782336: (int) Math.pow(36, 6) = 2147483647 (a double cast clamps), (int) 2176782336L = -2118184960 (a long cast wraps)
(11) split drops trailing empties: "a.b.".split("\\.") has 2 parts, split("\\.", -1) has 3
(12) dots: U+3002 2 labels; IDN.toASCII("例え\u3002テスト") = xn--r8jz45g.xn--zckzah
```

- **(1)** `String.length()` counts UTF-16 `char`s, not characters: 😀 is 2. `தமிழ்` is 5 code points (த, ம, the vowel sign ி, ழ, the virama ்) although a reader sees 3 letters ("grapheme clusters"). Punycode works on code points. More in [Backend Day 39](../backend/day-39-text-encodings-unicode-utf8.md).
- **(2)** `codePoints()` and `new String(int[], offset, count)` are the safe way between `String` and code points; `charAt(0)` of an emoji is half of it, a lone surrogate.
- **(3)** Tamil vowel signs and the virama are **marks**, not letters, so a rule of "letters and digits only" would refuse every real Tamil word. The lab allows the two mark types too.
- **(4)** `Normalizer` turns `u` + U+0308 into `ü` (8 → 7 `char`s). The lab refuses non-NFC input instead of silently normalising, so the caller knows what was registered.
- **(5)** `java.net.IDN` implements **IDNA2003**, which maps before encoding: upper case to lower (`BÜCHER` works) and **`ß` to `ss`**. IDNA2008 (from memory) keeps `ß` as its own letter (`xn--strae-oqa`), so the two standards send `straße` to different names. Know which one your platform uses.
- **(6)** Without `USE_STD3_ASCII_RULES`, `IDN.toASCII` accepts a leading hyphen; and it accepts `ab--cd` even with it (IDNA2003 had no rule about positions 3–4; the lab follows the newer rule).
- **(7)** `IDN.toUnicode` never throws: an invalid A-label comes back unchanged. Code that assumes "it decoded" must compare the result with the input.
- **(8)** `IDN.toASCII` does refuse labels over 63.
- **(9)** `toLowerCase()` uses the default locale; on a Turkish machine `TITLE` becomes `tıtle`. Domain code must use `Locale.ROOT` or, as the lab does, change only `A`–`Z`.
- **(10)** `int` arithmetic wraps silently; a `double` cast to `int` clamps to `Integer.MAX_VALUE` while a `long` cast wraps. The decoder therefore checks **before** each operation: `d > (MAXINT − i) / w` and `w > MAXINT / (BASE − t)` ([Backend Day 121](../backend/day-121-how-math-addexact-multiplyexact-floordiv-and-floormod-work-inside.md) covers `Math.*Exact`, another way).
- **(11)** `split` drops trailing empty strings unless the limit is negative; the lab uses `-1` to see the root dot.
- **(12)** The ideographic full stop `。` that Japanese and Chinese keyboards type is a label separator, for the JDK and for the lab.

## 9. Dry run
**Writing delta 745 for `ü` (bias 72):**

| k | t (k ≤ bias → 1; k ≥ bias + 26 → 26; else k − bias) | q | q ≥ t? | digit written | next q |
|---|---|---|---|---|---|
| 36 | 1 | 745 | yes | t + (q − t) mod (36 − t) = 1 + 744 mod 35 = 1 + 9 = 10 → **k** | (745 − 1) / 35 = 21 |
| 72 | 1 | 21 | yes | 1 + 20 mod 35 = 21 → **v** | 20 / 35 = 0 |
| 108 | 26 (108 ≥ 98) | 0 | no | q = 0 → **a** | stop |

**Reading `kva` back:** i = 0, w = 1. `k` = 10: i = 10, t = 1, 10 ≥ 1 so w = 35. `v` = 21: i = 10 + 21 × 35 = **745**, t = 1, w = 1,225. `a` = 0: t = 26, 0 < 26: stop. The string `bcher` has 5 code points, so length + 1 = 6: n = 128 + 745 ÷ 6 = 128 + 124 = **252 (ü)**, position 745 mod 6 = **1**: `b` + `ü` + `cher`.

**The new bias after `ü`:** adapt(745, 6, first = true): 745 ÷ 700 = 1; 1 + 1 ÷ 6 = 1; not above 455, so k = 0; bias = 36 × 1 ÷ (1 + 38) = **0**. A small bias means the next character's digits get large thresholds sooner: the system expects the next jump to be small.

**Why `999999999999` overflows:** each `9` is 35, never below t, so the digits never end; w grows 35 → 1,225 → 42,875 → … and i by 35 × w each time. Within a few digits `d > (MAXINT − i) / w` is true, and the decoder says `overflow` before any wrap.

**Why `xn--zz` is refused:** `z` = 25 ≥ t = 1, so another digit must follow; the second `z` (25) meets t = 1 again, and the input ends while the integer is unfinished: `truncated`.

## 10. Sizes and speed, measured
- **Characters per letter** (Section 4): Tamil 1.58, Devanagari 1.57, Hiragana 1.74, Hangul 3.08, CJK 3.13, all plus `xn--`. So the 63 limit allows roughly **37 Tamil letters but about 19 CJK characters**; the lab's 30 different Tamil letters took 52 characters, 42 took 67 (refused).
- **Repeats are cheap:** 6 × `தமிழ்` (30 code points) is only 44 characters, because after the first occurrence each delta is tiny.
- **Speed:** not timed; the whole run (about 100,000 encodes and decodes plus 13 bug runs) takes about 2 seconds including JVM start. The encoder is O(n²) in the worst case (it rescans the string once per distinct code point), which is fine for 63-character labels (from memory, RFC 3492 says the same).

## 11. Extensibility: likely follow-ups
1. **Full IDNA2008:** replace "letters, digits, marks" with the official derived-property table (PVALID, CONTEXTJ, CONTEXTO, DISALLOWED) and the context rules (for example, ZERO WIDTH JOINER only after a virama, from memory).
2. **UTS #46 mapping:** browsers map before checking (case folding, width folding of `ＡＢＣ`); add it as a separate, versioned step in front.
3. **Confusables and mixed scripts:** refuse labels that mix Latin and Cyrillic (`раypal` with a Cyrillic `р`), or show them as A-labels in the address bar (from memory, what browsers do).
4. **Bidi rules** for Arabic and Hebrew labels.
5. **Streaming and limits:** cap the input length before decoding (a 1 MB "label" must not take seconds).
6. **Email addresses** (SMTPUTF8): the domain part uses A-labels; the local part stays UTF-8.

## 12. Common mistakes
1. **Splitting at the first hyphen.**
2. **Always writing the delimiter.**
3. **Plain `int` arithmetic in the decoder** (overflow wraps to a valid-looking character).
4. **Counting 63 on the Unicode letters,** not the A-label.
5. **Accepting any `xn--` label** without the round trip: one name, two spellings.
6. **`toLowerCase()` with the default locale.**
7. **Treating `String.length()` as characters.**
8. **Testing only with friendly random strings:** five of the planted bugs fail only on hostile rows.
9. **Assuming IDNA2003 and IDNA2008 agree** (`ß`, some symbols and emoji differ).

## 13. Every-corner checklist
- [ ] Empty string ↔ empty; all-ASCII `abc` ↔ `abc-`; no ASCII → no delimiter.
- [ ] The last hyphen is the delimiter; `-abc` handled as documented.
- [ ] Digits accepted in either case; output in lower case; basic code points keep their case inside Punycode.
- [ ] Every `+` and `*` in the decoder checked first; result ≤ U+10FFFF; no surrogates.
- [ ] Labels: not empty, no hyphen at either end, `--` at 3–4 only for `xn--`, LDH for ASCII.
- [ ] Non-ASCII labels: NFC, allowed characters, `xn--` + Punycode ≤ 63.
- [ ] `xn--` labels decode and re-encode to themselves.
- [ ] Names: the four dots, one root dot allowed, ≤ 253.

## 14. Interview questions with answers
1. **What is Punycode?** A reversible way to write any Unicode string with only letters, digits and hyphens: ASCII characters copied, the rest encoded as deltas in an adaptive base-36 number system (RFC 3492).
2. **Why not just percent-encode or Base64?** DNS labels allow only LDH, are case-insensitive, and are limited to 63 characters; Base64 needs case and `+/`, and both are longer for one-script text.
3. **What does the bias do?** It sets the digit thresholds so that the next delta, expected to be about as big as the last ones, is written in as few digits as possible.
4. **Why the last hyphen?** The basic part can contain hyphens; the encoded part never does.
5. **How do you defend the decoder?** Check every operation against the int limit before doing it, reject bad digits and truncated integers, cap code points at U+10FFFF, refuse surrogates, and cap input length.
6. **Why must an A-label round-trip?** So each name has one spelling: otherwise a blocklist on the canonical form can be bypassed with a non-canonical one.
7. **IDNA2003 vs IDNA2008?** 2003 maps (case, `ß` → `ss`) and allows symbols; 2008 uses a per-code-point table, keeps `ß`, and leaves mapping to the application (UTS #46).
8. **How long can a Tamil label be?** 63 characters of A-label: about 37 Tamil letters, fewer with scattered characters.
9. **How would you test it?** Published samples, round trips, another implementation (`java.net.IDN`, Python's codecs), and hostile inputs written by hand.

## 15. Scenario-based questions
1. **"A user registered `xn--Bcher-kva` and someone else `xn--bcher-kva`."** Lower-case and canonicalise before storing; the uniqueness check must run on the canonical A-label.
2. **"Our blocklist has `paypal`, but `раypal` got through."** A mixed-script confusable; add script-mixing rules and a confusables check, and show such names as A-labels.
3. **"The decoder service went to 100% CPU on one request."** Unbounded input; cap the length and keep the overflow checks.
4. **"`straße.de` opens a different site on two systems."** One uses IDNA2003 (`strasse`), the other IDNA2008 (`xn--strae-oqa`).
5. **"A Tamil name the client wants is refused as too long."** Measure the A-label, not the letters; suggest a shorter word or a hyphenated split into two labels.

## 16. Quick revision
- Punycode = basic code points + `-` (if any) + deltas as variable-length base-36 integers with thresholds from an adaptive bias.
- Encode in increasing code-point order; decode n += delta ÷ (len + 1), position = delta mod (len + 1).
- Delimiter = last hyphen; none when there are no basic code points; digits either case in.
- Check every decoder operation for overflow; refuse surrogates and > U+10FFFF.
- Label: lower-case ASCII only, hyphens, LDH, NFC, `xn--` + Punycode ≤ 63, A-labels must round-trip; name ≤ 253, four dots.
- Symmetric bugs pass round trips: compare with published samples and another implementation; write hostile rows by hand.
- Related: text encodings in [Backend Day 39](../backend/day-39-text-encodings-unicode-utf8.md); URIs in [LLD Day 117](day-117-uri-reference-resolver-and-normaliser-per-rfc-3986.md); Base64 and friends in [LLD Day 118](day-118-base64-base32-base16-codec-per-rfc-4648.md); overflow-safe arithmetic in [Backend Day 121](../backend/day-121-how-math-addexact-multiplyexact-floordiv-and-floormod-work-inside.md).

**Practice:** [day-128-practice-problems.md](day-128-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.
