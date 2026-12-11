# Day 125: Design an Amount-in-Words Library for Cheques, Invoices and Payment Forms: Lakh and Crore, Million and Billion, Rupees and Paise, 12,34,567.50 Grouping, and a Strict Words Parser (a cheque says `12,34,567.50` in figures and "Rupees Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven and Fifty Paise Only" in words; design the library that **writes** any amount in words in the **Indian** or the **international** system, **groups** digits the Indian way, turns rupees and paise into the cheque phrase, **parses** words back into a number while accepting only the one correct spelling, and **checks** that words and figures agree; then find out how long the words can get and what the built-in Java classes get wrong)

**Goal:**
- Build the pieces: a **writer** (number → words, with a **recursive crore**: `10^14` is "One Crore Crore"), an **international writer** (thousand, million, billion … quintillion), **Indian digit grouping** (`12,34,567`: the last 3 digits, then pairs), the **money phrase** (rupees, paise, "One Paisa", "Only"), a **strict parser** (words → number, only canonical spellings, overflow checked) and a **cheque check** (OK / MISMATCH / INVALID_WORDS / INVALID_FIGURES).
- Get every corner right: zero, 10, 11–19, round tens, `One Hundred One`, empty groups (`One Crore One`), `Long.MAX_VALUE` and `Long.MIN_VALUE`, amounts with 3 decimals (rejected, never rounded), `12.500`, one paisa, `/-` after figures, wrong grouping (`123,456`), and words in any case, with hyphens or with "and".
- Know the limits: measure the **longest** amount in words (how wide the cheque line must be), how many random word sequences are valid, and why `NumberFormat` for `en-IN` doesn't print lakhs on this JDK.
- Ready for: "Convert a number to words (Indian system)", "Design a cheque-printing module", "How do you parse words back to a number?", "How do you validate that words and figures match?", "Why not use `double` for money?", "What happens with `Long.MIN_VALUE`?".

**Run:** `javac AmtLab.java && java AmtLab` on JDK 21 (about 8 s: traces, checks, tables, the longest-amount search over 1 crore values, then 11 planted bugs). `java AmtLab FILE` also writes the dump for `xcheck.py`. `java BuiltIns.java` shows the built-in traps in Section 8; `AmtTimed` (Section 10) times the pieces.

**How this was verified, honestly:**
- `AmtLab` ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `28881a31`), and the pasted output is a 7th.
- **Checks inside the lab (0 failed):**
  - **Known values:** 21 numbers in both systems, written **and** parsed back (0, 7, 15, 20, 21, 100, 101, 110, 1,000, 1,001, 1 lakh, 12,34,567, 1 crore, 1 crore 1, 99 crore, 100 crore, 1 lakh crore, 1 crore crore, −45, `Long.MAX_VALUE`, `Long.MIN_VALUE`), plus the "And" style.
  - **Round trips and a slow truth:** 20,000 random numbers (all sizes, 1 in 8 negative, powers of ten and one less) in both systems: `parse(words(n)) = n`, and `words(n)` equals a second writer built from **digit strings** (`substring`, `Integer.parseInt`) instead of division.
  - **Grouping:** 8 fixed rows plus 20,000 random amounts against a slow truth that inserts commas while counting digits, and the international grouping against `DecimalFormat("#,##0")`.
  - **The parser accepts only canonical spellings:** 30,000 random word sequences (half are a correct amount with one word removed, added or swapped); **9,702 were accepted**, and for **every one** of them, writing the parsed number back gives exactly the input (ignoring case, hyphens and "and"). So two different spellings can never mean the same amount.
  - **Rejects:** 18 malformed phrases with the expected reason; **money:** 14 amounts; **cheques:** 11 fixed rows plus 5,000 random cheques written by the library (must be OK) and 5,000 with the words of a different amount (must be MISMATCH).
  - **11 planted bugs** must each make a check fail; all 11 did.
- **Checked by a separate program:** `xcheck.py` (Python 3, whose integers never overflow) recomputes 26,000 dumped results with its own code: the Indian words **iteratively** from base-10^7 "levels" (the Java recurses), the international grouping with Python's own `f"{n:,}"`, the Indian grouping by slicing, and the parser with a **regular expression** for the part below a crore (the Java walks the tokens with ranks). **0 differ.** As a test of the test, I changed 100 values in a copy of the dump (25 of each kind): it reported exactly 100.
- **From memory, not checked on the box:** how Indian banks print and read cheques (the "Only" at the end, "/-" after the figures, words-and-figures mismatch as a return reason; HLD Day 124 has the clearing side), that CLDR's pattern for `en-IN` is `#,##,##0.###` (the JDK's `DecimalFormat` can't hold two grouping sizes, Section 8), the names beyond a crore that some people use (arab, kharab), and the short-scale vs long-scale "billion" history.
- **What I changed after a run, disclosed:**
  - **My own expected value for `Long.MAX_VALUE` was wrong.** I wrote the Indian words by hand by splitting the digits as 3-2-2 from the left; the first run failed those 4 checks (the words and the parse, for MAX and MIN). The program was right: 9,223,372,036,854,775,807 is 92,233 crore crore + 72,03,685 crore + 47,75,807 → "Ninety Two Thousand Two Hundred Thirty Three Crore Seventy Two Lakh Three Thousand Six Hundred Eighty Five Crore Forty Seven Lakh …". The slow truth and the Python check (which never saw my hand value) agree; I replaced my expected strings.
  - **Two of my reject rows were not wrong at all:** `One Thousand Crore Crore` is the canonical way to write 10^17 (1,000 crore crore), so the parser rightly accepted it; and `One Thousand Million` fails at `Million` as an unexpected word, not as "out of order". I replaced them with `One Crore Thousand` and `One Thousand Two Million`.
  - **A test generator that used the code under test:** the random phrases were first built from `words(...)`, so with the `CRORE_NOT_RECURSIVE` bug switched on, the generator itself crashed. They are now built from the slow truth, so every bug sees the same inputs.
  - **Honest weak spots:** `SIGNED_DIVISION` is caught by **2** checks (only `Long.MIN_VALUE` has a magnitude with the top bit set), `PAISE_ROUNDED` by 2 (`12.505` and `2.675`) and `ONE_PAISE` by 2. Each is caught only because those rows exist; Section 12 says why each still matters.

**What you'll be able to do after this:**
- Write any amount in words in the Indian and the international system by hand, including crore crore.
- Design a money-to-words module with a strict parser and a words-vs-figures check, and say which inputs it must refuse.
- Test it with known values, round trips, a slow truth, a "only one spelling" property, an independent implementation and planted bugs.

---

## 1. Words you need today
- **Amount in words:** the amount written as words (`Five Thousand`), as on a cheque or a legal document. It is harder to alter than figures: `5,000` can become `50,000` with one stroke, "Five Thousand" can't.
- **Figures:** the amount written with digits (`5,000.00`).
- **Indian numbering system:** names for 10^3 (**thousand**), 10^5 (**lakh**) and 10^7 (**crore**); above a crore, the crore part is itself a number (`1,00,000 crore` = "One Lakh Crore").
- **International (short-scale) system:** a new name every 1,000 times: thousand (10^3), million (10^6), billion (10^9), trillion (10^12), quadrillion (10^15), quintillion (10^18).
- **Digit grouping:** commas that make figures readable. Indian: the last 3 digits, then groups of 2 (`12,34,567`); international: groups of 3 (`1,234,567`).
- **Paise / paisa:** 1 rupee = 100 paise; one is a **paisa**, more are **paise**.
- **"Only":** the word written after the amount so nobody can add more words after it (from memory, the usual cheque practice).
- **Canonical form:** the one agreed way to write something. Here: Title Case, single spaces, no "and", the parts in a fixed order.
- **Parser:** code that reads text and builds a value (here: words → number), refusing anything outside its rules (its **grammar**).
- **Token:** one word of the input after lower-casing and splitting.
- **Rank:** the place of a part in the order lakh (3) → thousand (2) → hundred (1) → units (0); ranks must go strictly down.
- **Round trip:** writing then reading back (or the other way) must give the original.
- **Unsigned:** reading the 64 bits of a `long` as 0 to 2^64 − 1 instead of −2^63 to 2^63 − 1 (`Long.divideUnsigned`).
- **Overflow:** a result too big for its type; `long` arithmetic wraps around silently.
- **BigDecimal:** an exact decimal number (backend Day 42); its **scale** is the number of digits after the point.
- **Slow truth:** a second, simpler and slower implementation used only to check the fast one.

## 2. Requirements
**Functional:**
1. `words(long n, Scale)` for every `long`, in the **Indian** or the **international** system, Title Case, single spaces, "Minus" for negatives, "Zero" for 0.
2. An option for British style: "One Hundred **And** Five".
3. `group(plain, Scale)`: `-1234567.50` → `-12,34,567.50` (Indian) or `-1,234,567.50`.
4. `rupees(amount)`: a plain decimal (`[0-9]+(.[0-9]+)?`) → "Rupees R Only", "Rupees R and P Paise Only" or "P Paise Only"; **one paisa** is singular; more than 2 decimals is an **error** (never rounded); `12.500` is fine (it is exactly 12.50); anything that doesn't fit in a `long` of paise is an error.
5. `parse(words, Scale)`: words → number; case, hyphens (`Thirty-Four`) and "and" are ignored; **only canonical spellings** are accepted (no `Twelve Hundred`, no `Five Thousand Two Lakh`); out of `long` range is an error, but `Long.MIN_VALUE` itself parses.
6. `cheque(figures, words)`: OK, MISMATCH, INVALID_WORDS or INVALID_FIGURES. Figures may end with `/-`, may be plain or grouped, but grouping must be the Indian one, and decimals must be exactly 2 if present; words must end with "Only" and start with "Rupees" (unless only paise).

**Non-functional:**
- **Exact:** no `double` anywhere on the money path.
- **Deterministic and locale-proof:** `Locale.ROOT` for case changes (Section 8's Turkish `ı`).
- **Fast enough to print a lakh cheques:** under 1 µs to write, about 2 µs to parse (Section 10).
- **Safe:** when the input is doubtful, refuse with a reason; never guess an amount.

**Out of scope:** other languages and scripts (Tamil or Hindi words; Section 11), ordinal words ("Twenty First"), old Indian names beyond the crore (arab, kharab), and reading handwriting (that is OCR, a different problem).

## 3. Entities and responsibilities
| Piece | Job |
|---|---|
| `Scale` (enum) | `INDIAN` or `INTERNATIONAL`: which names and which grouping |
| `below100`, `below1000` | the words for 1–99 and 1–999 (the building blocks) |
| `indian`, `international`, `words` | the writer; `udiv`/`urem` keep it right for `Long.MIN_VALUE` |
| `group` | figures with commas |
| `rupees` | the money phrase from a plain decimal string |
| `tokens`, `below100At`, `belowCrore`, `pIndian`, `pIntl`, `parse` | the parser |
| `figuresPaise`, `wordsPaise`, `cheque` → `Cheque` (enum) | the words-vs-figures check |
| `slowWords`, `slowGroup` | slow truths for the tests |

Each piece is a pure function: the writer and the parser share only the word tables. Adding a scale (Section 11) means a new writer, a new parser branch and a new `Scale` value; the money phrase and the cheque check don't change (the **Strategy** idea from Day 123 again, here as an enum switch).

## 4. The flow
**Writing n in the Indian system (n > 0):**
1. Split n into the **crore part** `n / 10^7` and the **rest** `n % 10^7`.
2. If the crore part isn't 0: write it **with the same method** (it can be huge) and add "Crore".
3. Split the rest into lakh = rest / 1,00,000 (0–99), thousand = rest / 1,000 % 100 (0–99) and the last 3 digits (0–999).
4. Write each **non-zero** part: "X Lakh", "Y Thousand", "Z" (with "Hundred" inside if ≥ 100). Join with single spaces.

**Writing n in the international system:** take groups of 3 digits from the right; write each non-zero group with its name (none, Thousand, Million, …); join from the left.

**Negative n:** "Minus " + the words of the magnitude. The magnitude of `Long.MIN_VALUE` (2^63) doesn't fit in a `long`, so the writer reads it as **unsigned** (Section 8).

**Grouping:** keep the sign and the decimals aside; take the last 3 digits; then groups of 2 (Indian) or 3 (international) from the right; join with commas.

**Parsing words (Indian):**
1. Lower-case with `Locale.ROOT`, hyphens → spaces, split on spaces, drop "and".
2. "Zero" only alone; "Minus" only first.
3. If there is a "crore": split at the **last** one. The left side (not empty) is parsed by the same method and multiplied by 10^7; the right side is a number below a crore (may be empty).
4. Below a crore: read a number 1–99 (a ones word, or a tens word plus an optional ones word); if the next word is Lakh, Thousand or Hundred, that is its rank (Hundred only after 1–9); ranks must go strictly down; add up.
5. Work in `BigInteger`, then check the range once: −2^63 to 2^63 − 1.

**The cheque check:** read the figures into paise (refuse bad grouping), read the words into paise (refuse anything the parser refuses, or without "Only"), compare.

## 5. APIs
```java
AmtLab.words(1234567, Scale.INDIAN);          // "Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven"
AmtLab.words(100_000_000_000_000L, Scale.INDIAN); // "One Crore Crore"
AmtLab.group("-1234567.50", Scale.INDIAN);    // "-12,34,567.50"
AmtLab.rupees("100000.01");                   // "Rupees One Lakh and One Paisa Only"
AmtLab.rupees("12.505");                      // IllegalArgumentException: more than 2 decimals
AmtLab.parse("twelve lakh thirty-four thousand five hundred and sixty-seven", Scale.INDIAN); // 1234567
AmtLab.parse("Twelve Hundred", Scale.INDIAN); // IllegalArgumentException: only One to Nine before Hundred
AmtLab.cheque("12,34,567/-", "Rupees Twelve Lakh ... Sixty Seven Only");   // OK
```

## 6. The key design decisions
- **The crore part is recursive:** after crore there is no new name in everyday Indian use, so `n / 10^7` is written with the **same** method: 1 lakh crore = "One Lakh Crore", 10^14 = "One Crore Crore". Writing the crore part with the 1–99 table (`CRORE_NOT_RECURSIVE`) works up to 99 crore and then crashes: **31,489 failed checks**, the loudest bug of the eleven.
- **Skip zero parts:** 1,00,00,001 is "One Crore One", not "One Crore Zero Lakh Zero Thousand One" (`ZERO_GROUP_WRITTEN`, 3,746 checks).
- **Indian grouping is 3 then 2s:** the last group has 3 digits, every other group 2. Using 3s everywhere (`LAKH_GROUPS_OF_THREE`) prints `123,456` for 1,23,456: 14,910 checks. And the sign is not a digit: counting it (`GROUP_COUNTS_SIGN`) prints `-,123,456` (6,792).
- **Never round money silently:** `12.505` is a typing mistake or a calculation that wasn't finished; the library refuses it (`setScale(2, UNNECESSARY)` throws). Rounding it (`PAISE_ROUNDED`) prints a cheque for an amount nobody asked for. `12.500` is fine: it **is** 12.50.
- **A strict parser that accepts exactly one spelling per amount:** a lenient parser ("Twelve Hundred" = 1,200, "Five Thousand Two Lakh" = 2,05,000) looks friendly, but on a cheque two readings of one phrase is a fraud risk. The test is a property: for every phrase the parser accepts, writing the number back must give the same phrase. Allowing any number before Hundred (`HUNDRED_ANY_MULTIPLIER`) breaks it 324 times, dropping the order check (`NO_ORDER_CHECK`) 7,425 times. Case, hyphens and "and" are ignored because they don't change the meaning.
- **Split at the last crore, not the first:** in "One Crore Crore Five" the last Crore separates "One Crore" (× 10^7) from "Five". Splitting at the first one (`SPLIT_FIRST_CRORE`) leaves "Crore Five" on the right: 8,039 checks.
- **BigInteger inside the parser, one range check at the end:** "Ninety Two Thousand … Crore Crore Crore" is far beyond a `long`; with `long` arithmetic it would wrap to some other number and be accepted (`OVERFLOW_UNCHECKED`, 64 checks). Checking once at the end also lets `Long.MIN_VALUE` (whose magnitude is one more than `Long.MAX_VALUE`) parse.
- **Unsigned division for the magnitude:** `-Long.MIN_VALUE` is still `Long.MIN_VALUE`; read as unsigned it is exactly 2^63, so `Long.divideUnsigned` gives the right digits. With signed `/` and `%` (`SIGNED_DIVISION`) the digits come out negative (2 checks: MIN_VALUE in both systems).
- **"One Paisa", but read both:** the writer is grammatical (`ONE_PAISE`, 2 checks); the cheque **reader** accepts "One Paise" too, because people write it and it doesn't change the amount.
- **The cheque check reports, it doesn't decide:** a MISMATCH goes to a person (or back to the customer); the library doesn't pick the words or the figures as "the right one" (from memory: rules differ by bank and country).

## 7. The full program
```java
import java.io.*;
import java.math.*;
import java.text.*;
import java.util.*;

// Day 125: an amount-in-words library (Indian lakh/crore and international scales, rupees and paise, digit grouping,
// a strict words parser and a cheque words-vs-figures check), with traces, checks, measurements and 11 planted bugs.
// "java AmtLab FILE" also writes a dump for xcheck.py.
public class AmtLab {
    static String BUG = "";                                       // the planted bug that is switched on ("" = none)
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- 1. Word tables and the writer ----------
    enum Scale { INDIAN, INTERNATIONAL }
    static final String[] ONES = {"Zero", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven",
        "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen"};
    static final String[] TENS = {"", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety"};
    static final String[] INTL = {"", "Thousand", "Million", "Billion", "Trillion", "Quadrillion", "Quintillion"};
    static final long CRORE = 10_000_000L, LAKH = 100_000L;
    static boolean AND_STYLE = false;                              // true: "One Hundred And Five" (British style)

    static String below100(int n) { return n < 20 ? ONES[n] : TENS[n / 10] + (n % 10 > 0 ? " " + ONES[n % 10] : ""); }
    static String below1000(int n) {
        if (n < 100) return below100(n);
        String h = ONES[n / 100] + " Hundred";
        return n % 100 == 0 ? h : h + (AND_STYLE ? " And " : " ") + below100(n % 100);
    }
    // m is a magnitude read as UNSIGNED: only Long.MIN_VALUE's magnitude (2^63) has the top bit set
    static long udiv(long a, long b) { return bug("SIGNED_DIVISION") ? a / b : Long.divideUnsigned(a, b); }
    static long urem(long a, long b) { return bug("SIGNED_DIVISION") ? a % b : Long.remainderUnsigned(a, b); }

    static String indian(long m) {                                // m != 0
        List<String> parts = new ArrayList<>();
        long hi = udiv(m, CRORE); int lo = (int) urem(m, CRORE);
        if (hi != 0) parts.add((bug("CRORE_NOT_RECURSIVE") ? below100((int) hi) : indian(hi)) + " Crore");   // 10^14 = One Crore Crore
        int lakh = (int) (lo / LAKH), th = lo / 1000 % 100, rest = lo % 1000;
        boolean all = bug("ZERO_GROUP_WRITTEN") && hi != 0;         // the bug writes "Zero Lakh" etc. after a crore
        if (lakh > 0 || all) parts.add(below100(lakh) + " Lakh");
        if (th > 0 || all) parts.add(below100(th) + " Thousand");
        if (rest > 0) parts.add(below1000(rest));
        return String.join(" ", parts);
    }
    static String international(long m) {
        Deque<String> parts = new ArrayDeque<>();
        for (int g = 0; m != 0; g++) {
            int grp = (int) urem(m, 1000); m = udiv(m, 1000);
            if (grp > 0) parts.addFirst(below1000(grp) + (g > 0 ? " " + INTL[g] : ""));
        }
        return String.join(" ", parts);
    }
    static String words(long n, Scale s) {
        if (n == 0) return "Zero";
        long m = n < 0 ? -n : n;                                  // -MIN_VALUE == MIN_VALUE, but read unsigned it is 2^63: correct
        String w = s == Scale.INDIAN ? indian(m) : international(m);
        return n < 0 ? "Minus " + w : w;
    }

    // ---------- 2. Digit grouping: 12,34,567.50 (Indian) or 1,234,567.50 ----------
    static String group(String plain, Scale s) {                  // plain: -?digits(.digits)?
        int start = plain.startsWith("-") && !bug("GROUP_COUNTS_SIGN") ? 1 : 0;
        int dot = plain.indexOf('.'), end = dot < 0 ? plain.length() : dot;
        String d = plain.substring(start, end);
        int next = s == Scale.INDIAN && !bug("LAKH_GROUPS_OF_THREE") ? 2 : 3;
        Deque<String> g = new ArrayDeque<>(); int i = d.length(), k = Math.min(3, i);
        g.addFirst(d.substring(i - k, i)); i -= k;                // the last 3 digits are always one group
        while (i > 0) { k = Math.min(next, i); g.addFirst(d.substring(i - k, i)); i -= k; }
        return plain.substring(0, start) + String.join(",", g) + plain.substring(end);
    }

    // ---------- 3. Money: rupees and paise ----------
    static String rupees(String amount) {
        String t = amount.trim();
        if (!t.matches("[0-9]+(\\.[0-9]+)?")) throw new IllegalArgumentException("not a plain amount");
        BigDecimal a = new BigDecimal(t);
        if (bug("PAISE_ROUNDED")) a = a.setScale(2, RoundingMode.HALF_UP);
        else try { a = a.setScale(2, RoundingMode.UNNECESSARY); } catch (ArithmeticException e) { throw new IllegalArgumentException("more than 2 decimals"); }
        long paise;
        try { paise = a.movePointRight(2).longValueExact(); } catch (ArithmeticException e) { throw new IllegalArgumentException("too large"); }
        long r = paise / 100; int p = (int) (paise % 100);
        String ps = p == 1 && !bug("ONE_PAISE") ? "One Paisa" : below100(p) + " Paise";
        if (p == 0) return "Rupees " + words(r, Scale.INDIAN) + " Only";
        if (r == 0) return ps + " Only";
        return "Rupees " + words(r, Scale.INDIAN) + " and " + ps + " Only";
    }

    // ---------- 4. The parser: canonical forms only ----------
    static final Map<String, Integer> SMALL = new HashMap<>(), SCALE_I = new HashMap<>();
    static {
        for (int i = 1; i < 20; i++) SMALL.put(ONES[i].toLowerCase(Locale.ROOT), i);
        for (int i = 2; i < 10; i++) SMALL.put(TENS[i].toLowerCase(Locale.ROOT), i * 10);
        for (int g = 1; g < INTL.length; g++) SCALE_I.put(INTL[g].toLowerCase(Locale.ROOT), g);
    }
    static List<String> tokens(String text) {
        List<String> t = new ArrayList<>();
        for (String w : text.toLowerCase(Locale.ROOT).replace('-', ' ').trim().split("\\s+")) if (!w.isEmpty() && !w.equals("and")) t.add(w);
        return t;
    }
    static IllegalArgumentException bad(String why) { return new IllegalArgumentException(why); }
    static int[] below100At(List<String> t, int i) {              // {value, next index}
        Integer a = i < t.size() ? SMALL.get(t.get(i)) : null;
        if (a == null) throw bad(i < t.size() ? "unexpected word '" + t.get(i) + "'" : "a number is missing at the end");
        int n = a; i++;
        if (a >= 20 && i < t.size()) { Integer b = SMALL.get(t.get(i)); if (b != null && b < 10) { n += b; i++; } }
        return new int[]{n, i};
    }
    static long belowCrore(List<String> t) {
        long v = 0; int lastRank = 4, i = 0;
        while (i < t.size()) {
            int[] r = below100At(t, i); int n = r[0]; i = r[1];
            int rank = 0; long mult = 1;
            if (i < t.size()) switch (t.get(i)) {
                case "lakh" -> { rank = 3; mult = LAKH; }
                case "thousand" -> { rank = 2; mult = 1000; }
                case "hundred" -> { rank = 1; mult = 100; }
                default -> { }
            }
            if (rank > 0) i++;
            if (rank == 1 && n > 9 && !bug("HUNDRED_ANY_MULTIPLIER")) throw bad("only One to Nine before Hundred");
            if (rank >= lastRank && !bug("NO_ORDER_CHECK")) throw bad("parts out of order");
            v += n * mult; lastRank = rank;
        }
        return v;
    }
    static BigInteger pIndian(List<String> t) {
        int c = bug("SPLIT_FIRST_CRORE") ? t.indexOf("crore") : t.lastIndexOf("crore");
        if (c < 0) return BigInteger.valueOf(belowCrore(t));
        if (c == 0) throw bad("Crore needs a number before it");
        return pIndian(t.subList(0, c)).multiply(BigInteger.valueOf(CRORE)).add(BigInteger.valueOf(belowCrore(t.subList(c + 1, t.size()))));
    }
    static BigInteger pIntl(List<String> t) {
        BigInteger v = BigInteger.ZERO; int last = INTL.length, i = 0;
        while (i < t.size()) {
            int[] r = below100At(t, i); int n = r[0]; i = r[1];
            if (i < t.size() && t.get(i).equals("hundred")) {
                if (n > 9) throw bad("only One to Nine before Hundred");
                n *= 100; i++;
                if (i < t.size() && SMALL.containsKey(t.get(i))) { r = below100At(t, i); n += r[0]; i = r[1]; }
            }
            int g = 0;
            if (i < t.size() && SCALE_I.containsKey(t.get(i))) { g = SCALE_I.get(t.get(i)); i++; }
            if (g >= last) throw bad("parts out of order");
            v = v.add(BigInteger.valueOf(n).multiply(BigInteger.valueOf(1000).pow(g))); last = g;
        }
        return v;
    }
    static long parse(String text, Scale s) {
        List<String> t = tokens(text);
        if (t.isEmpty()) throw bad("empty");
        boolean neg = t.get(0).equals("minus");
        if (neg) t = t.subList(1, t.size());
        if (t.equals(List.of("zero"))) { if (neg) throw bad("Minus Zero"); return 0; }
        if (t.isEmpty()) throw bad("Minus needs a number");
        BigInteger v = s == Scale.INDIAN ? pIndian(t) : pIntl(t);
        if (neg) v = v.negate();
        if (bug("OVERFLOW_UNCHECKED")) return v.longValue();     // wraps silently
        if (v.bitLength() > 63) throw bad("outside long");
        return v.longValueExact();
    }

    // ---------- 5. The cheque check: words vs figures ----------
    enum Cheque { OK, MISMATCH, INVALID_WORDS, INVALID_FIGURES }
    static long figuresPaise(String f) {
        String s = f.trim();
        if (s.endsWith("/-")) s = s.substring(0, s.length() - 2);
        if (!s.matches("[0-9,]+(\\.[0-9]{2})?") || s.startsWith(",")) throw bad("figures");
        int dot = s.indexOf('.'); String ip = dot < 0 ? s : s.substring(0, dot);
        String plain = ip.replace(",", "");
        if (ip.contains(",") && !group(plain, Scale.INDIAN).equals(ip)) throw bad("grouping");
        if (plain.length() > 15) throw bad("too large");
        return Long.parseLong(plain) * 100 + (dot < 0 ? 0 : Integer.parseInt(s.substring(dot + 1)));
    }
    static long wordsPaise(String w) {
        List<String> t = new ArrayList<>(Arrays.asList(w.toLowerCase(Locale.ROOT).replace('-', ' ').trim().split("\\s+")));
        if (t.isEmpty() || !t.get(t.size() - 1).equals("only")) throw bad("must end with Only");
        t.remove(t.size() - 1);
        long paise = 0;
        if (!t.isEmpty() && (t.get(t.size() - 1).equals("paise") || t.get(t.size() - 1).equals("paisa"))) {
            int and = t.lastIndexOf("and");
            List<String> pw = t.subList(and + 1, t.size() - 1);
            long p = pIndian(tokens(String.join(" ", pw))).longValueExact();
            if (pw.isEmpty() || p < 1 || p > 99) throw bad("paise must be One to Ninety Nine");
            paise = p; t = new ArrayList<>(t.subList(0, Math.max(and, 0)));
            if (and < 0) return paise;                            // "Fifty Paise Only"
        }
        if (t.isEmpty() || !(t.get(0).equals("rupees") || t.get(0).equals("rupee"))) throw bad("must start with Rupees");
        long r = parse(String.join(" ", t.subList(1, t.size())), Scale.INDIAN);
        if (r < 0) throw bad("negative");
        return Math.addExact(Math.multiplyExact(r, 100), paise);
    }
    static Cheque cheque(String figures, String words) {
        long f, w;
        try { f = figuresPaise(figures); } catch (RuntimeException e) { return Cheque.INVALID_FIGURES; }
        try { w = wordsPaise(words); } catch (RuntimeException e) { return Cheque.INVALID_WORDS; }
        return f == w ? Cheque.OK : Cheque.MISMATCH;
    }

    // ---------- 6. Slow truths (written separately, from digit strings) ----------
    static String slowWords(long n, Scale s) {
        if (n == 0) return "Zero";
        String d = n < 0 ? new BigInteger(Long.toString(n)).negate().toString() : Long.toString(n);
        String w = s == Scale.INDIAN ? slowIndian(d) : slowIntl(d);
        return n < 0 ? "Minus " + w : w;
    }
    static String two(String d) { int v = Integer.parseInt(d); return v == 0 ? "" : v < 20 ? ONES[v] : (TENS[v / 10] + " " + (v % 10 == 0 ? "" : ONES[v % 10])).trim(); }
    static String three(String d) {
        int h = d.charAt(0) - '0'; String rest = two(d.substring(1));
        return ((h > 0 ? ONES[h] + " Hundred" : "") + " " + rest).trim();
    }
    static String slowIndian(String d) {
        String crore = d.length() > 7 ? d.substring(0, d.length() - 7) : "";
        String low = "0000000" + d.substring(Math.max(0, d.length() - 7)); low = low.substring(low.length() - 7);
        StringBuilder sb = new StringBuilder();
        if (!crore.isEmpty() && !crore.matches("0+")) sb.append(slowIndian(crore.replaceFirst("^0+", ""))).append(" Crore ");
        String l = two(low.substring(0, 2)), t = two(low.substring(2, 4)), h = three(low.substring(4));
        if (!l.isEmpty()) sb.append(l).append(" Lakh ");
        if (!t.isEmpty()) sb.append(t).append(" Thousand ");
        sb.append(h);
        return sb.toString().trim();
    }
    static String slowIntl(String d) {
        while (d.length() % 3 != 0) d = "0" + d;
        StringBuilder sb = new StringBuilder(); int groups = d.length() / 3;
        for (int k = 0; k < groups; k++) {
            String w = three(d.substring(3 * k, 3 * k + 3)); int g = groups - 1 - k;
            if (!w.isEmpty()) sb.append(w).append(g > 0 ? " " + INTL[g] : "").append(' ');
        }
        return sb.toString().trim();
    }
    static String slowGroup(String plain, Scale s) {              // insert commas right to left, counting digits
        String sign = plain.startsWith("-") ? "-" : "", body = sign.isEmpty() ? plain : plain.substring(1);
        String frac = body.contains(".") ? body.substring(body.indexOf('.')) : "", ip = body.substring(0, body.length() - frac.length());
        StringBuilder sb = new StringBuilder(); int count = 0;
        for (int i = ip.length() - 1; i >= 0; i--) {
            boolean comma = s == Scale.INDIAN ? (count == 3 || (count > 3 && count % 2 == 1)) : (count > 0 && count % 3 == 0);
            if (comma) sb.append(',');
            sb.append(ip.charAt(i)); count++;
        }
        return sign + sb.reverse() + frac;
    }

    // ---------- 7. Checks (the planted bugs must each fail one) ----------
    static long fails; static boolean show;
    static void expect(String what, Object got, Object exp) {
        if (!Objects.equals(got, exp)) { fails++; if (show && fails <= 8) System.out.println("  FAIL " + what + ": got " + got + ", expected " + exp); }
    }
    static Object safe(java.util.function.Supplier<Object> f) { try { return f.get(); } catch (RuntimeException e) { return "error: " + e.getMessage(); } }
    static final Object[][] KNOWN = {
        {0L, "Zero", "Zero"}, {7L, "Seven", "Seven"}, {15L, "Fifteen", "Fifteen"}, {20L, "Twenty", "Twenty"}, {21L, "Twenty One", "Twenty One"},
        {100L, "One Hundred", "One Hundred"}, {101L, "One Hundred One", "One Hundred One"}, {110L, "One Hundred Ten", "One Hundred Ten"},
        {1000L, "One Thousand", "One Thousand"}, {1001L, "One Thousand One", "One Thousand One"},
        {100000L, "One Lakh", "One Hundred Thousand"}, {1234567L, "Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven", "One Million Two Hundred Thirty Four Thousand Five Hundred Sixty Seven"},
        {10000000L, "One Crore", "Ten Million"}, {10000001L, "One Crore One", "Ten Million One"}, {990000000L, "Ninety Nine Crore", "Nine Hundred Ninety Million"},
        {1000000000L, "One Hundred Crore", "One Billion"}, {1000000000000L, "One Lakh Crore", "One Trillion"},
        {100000000000000L, "One Crore Crore", "One Hundred Trillion"}, {-45L, "Minus Forty Five", "Minus Forty Five"},
        {Long.MAX_VALUE, "Ninety Two Thousand Two Hundred Thirty Three Crore Seventy Two Lakh Three Thousand Six Hundred Eighty Five Crore Forty Seven Lakh Seventy Five Thousand Eight Hundred Seven",
            "Nine Quintillion Two Hundred Twenty Three Quadrillion Three Hundred Seventy Two Trillion Thirty Six Billion Eight Hundred Fifty Four Million Seven Hundred Seventy Five Thousand Eight Hundred Seven"},
        {Long.MIN_VALUE, "Minus Ninety Two Thousand Two Hundred Thirty Three Crore Seventy Two Lakh Three Thousand Six Hundred Eighty Five Crore Forty Seven Lakh Seventy Five Thousand Eight Hundred Eight",
            "Minus Nine Quintillion Two Hundred Twenty Three Quadrillion Three Hundred Seventy Two Trillion Thirty Six Billion Eight Hundred Fifty Four Million Seven Hundred Seventy Five Thousand Eight Hundred Eight"},
    };
    static final String[][] GROUPS = {   // plain, Indian, international
        {"0", "0", "0"}, {"999", "999", "999"}, {"1000", "1,000", "1,000"}, {"100000", "1,00,000", "100,000"}, {"1234567.50", "12,34,567.50", "1,234,567.50"},
        {"-123456", "-1,23,456", "-123,456"}, {"-999999", "-9,99,999", "-999,999"}, {"9223372036854775807", "92,23,37,20,36,85,47,75,807", "9,223,372,036,854,775,807"}};
    static final String[][] REJECTS = {   // text, the reason it is rejected
        {"", "empty"}, {"Hundred", "unexpected word 'hundred'"}, {"Lakh", "unexpected word 'lakh'"}, {"Twelve Hundred", "only One to Nine before Hundred"},
        {"Five Thousand Two Lakh", "parts out of order"}, {"One Two", "parts out of order"}, {"Twenty Twenty", "parts out of order"},
        {"Crore Five", "Crore needs a number before it"}, {"One Lakh Lakh", "unexpected word 'lakh'"}, {"Hundred Thousand", "unexpected word 'hundred'"},
        {"One Zero", "unexpected word 'zero'"}, {"Minus", "Minus needs a number"}, {"Minus Zero", "Minus Zero"}, {"Five Rupees", "unexpected word 'rupees'"},
        {"One Crore Thousand", "unexpected word 'thousand'"}, {"Ninety Two Thousand Two Hundred Thirty Three Crore Crore Crore", "outside long"}};
    static final String[][] MONEY = {
        {"0", "Rupees Zero Only"}, {"1", "Rupees One Only"}, {"0.01", "One Paisa Only"}, {"0.5", "Fifty Paise Only"}, {"12.500", "Rupees Twelve and Fifty Paise Only"},
        {"1234567.50", "Rupees Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven and Fifty Paise Only"}, {"100000.01", "Rupees One Lakh and One Paisa Only"},
        {"12.505", "error: more than 2 decimals"}, {"2.675", "error: more than 2 decimals"}, {"-5", "error: not a plain amount"}, {"1E3", "error: not a plain amount"},
        {"12,345", "error: not a plain amount"}, {"92233720368547758.08", "error: too large"}, {"92233720368547758.07", "Rupees Nine Hundred Twenty Two Crore Thirty Three Lakh Seventy Two Thousand Thirty Six Crore Eighty Five Lakh Forty Seven Thousand Seven Hundred Fifty Eight and Seven Paise Only"}};
    static final String[][] CHEQUES = {
        {"12,34,567.50", "Rupees Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven and Fifty Paise Only", "OK"},
        {"12,34,567/-", "Rupees Twelve Lakh Thirty-Four Thousand Five Hundred and Sixty-Seven Only", "OK"},
        {"5,000", "RUPEES FIVE THOUSAND ONLY", "OK"}, {"0.75", "Seventy Five Paise Only", "OK"}, {"1,00,000.01", "Rupees One Lakh and One Paise Only", "OK"},
        {"12,34,567", "Rupees Twelve Lakh Thirty Four Thousand Five Hundred Seventy Six Only", "MISMATCH"},
        {"50,000", "Rupees Five Thousand Only", "MISMATCH"}, {"5,000", "Rupees Five Thousand", "INVALID_WORDS"},
        {"5,000", "Rupees Five Thousand Thousand Only", "INVALID_WORDS"}, {"123,456", "Rupees One Lakh Twenty Three Thousand Four Hundred Fifty Six Only", "INVALID_FIGURES"},
        {"1,23,456.5", "Rupees One Lakh Twenty Three Thousand Four Hundred Fifty Six Only", "INVALID_FIGURES"}};

    static Random rnd;
    static long randomLong() {
        int k = rnd.nextInt(6);
        long v = k == 0 ? rnd.nextLong() : k == 1 ? rnd.nextInt(1000) : k == 2 ? rnd.nextInt(CRORE_INT) : k == 3 ? (long) (rnd.nextDouble() * 1e15) : k == 4 ? pow10(rnd.nextInt(19)) - rnd.nextInt(2) : rnd.nextLong() / pow10(rnd.nextInt(18));
        return rnd.nextInt(8) == 0 ? -v : v;
    }
    static final int CRORE_INT = 10_000_000;
    static long pow10(int k) { long p = 1; while (k-- > 0) p *= 10; return p; }
    static final String[] VOCAB = {"one", "two", "five", "nine", "ten", "twelve", "nineteen", "twenty", "forty", "ninety", "hundred", "thousand", "lakh", "crore", "and", "zero", "minus"};
    static String randomTokens() {
        if (rnd.nextBoolean()) {                                   // a canonical phrase with one change
            List<String> t = new ArrayList<>(tokens(slowWords(randomLong(), Scale.INDIAN)));   // the slow truth: the inputs stay the same when a bug is on
            int op = rnd.nextInt(4), i = rnd.nextInt(t.size());
            if (op == 0 && t.size() > 1) t.remove(i);
            else if (op == 1) t.add(i, VOCAB[rnd.nextInt(VOCAB.length)]);
            else if (op == 2 && t.size() > 1) { int j = rnd.nextInt(t.size()); String x = t.get(i); t.set(i, t.get(j)); t.set(j, x); }
            return String.join(" ", t);
        }
        StringBuilder sb = new StringBuilder(); int n = 1 + rnd.nextInt(7);
        for (int i = 0; i < n; i++) sb.append(i > 0 ? " " : "").append(VOCAB[rnd.nextInt(VOCAB.length)]);
        return sb.toString();
    }
    static String canonical(String text) {                        // Title Case of the tokens, "and" dropped
        StringBuilder sb = new StringBuilder();
        for (String w : tokens(text)) sb.append(sb.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return sb.toString();
    }
    static int accepted;
    static long checks(boolean print) {
        fails = 0; show = print; rnd = new Random(125); accepted = 0;
        for (Object[] k : KNOWN) for (Scale s : Scale.values()) {
            long n = (Long) k[0]; String exp = (String) k[s == Scale.INDIAN ? 1 : 2];
            expect("words " + n + " " + s, safe(() -> words(n, s)), exp);
            expect("parse " + exp, safe(() -> parse(exp, s)), n);
        }
        AND_STYLE = true; expect("and-style 105", below1000(105), "One Hundred And Five"); expect("parse and-style", safe(() -> parse("One Hundred And Five", Scale.INDIAN)), 105L); AND_STYLE = false;
        for (int i = 0; i < 20_000; i++) {                         // round trip and slow truth, both scales
            long n = randomLong();
            for (Scale s : Scale.values()) {
                Object w = safe(() -> words(n, s));
                expect("slow " + n, w, safe(() -> slowWords(n, s)));
                expect("round trip " + n, safe(() -> parse((String) w, s)), n);
            }
        }
        DecimalFormat df = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.ROOT));
        for (String[] g : GROUPS) { expect("group " + g[0], safe(() -> group(g[0], Scale.INDIAN)), g[1]); expect("group " + g[0], safe(() -> group(g[0], Scale.INTERNATIONAL)), g[2]); }
        for (int i = 0; i < 20_000; i++) {
            long n = randomLong(); String p = n + (rnd.nextBoolean() ? "." + (10 + rnd.nextInt(90)) : "");
            for (Scale s : Scale.values()) expect("group vs slow " + p, safe(() -> group(p, s)), slowGroup(p, s));
            expect("group vs DecimalFormat " + n, safe(() -> group(Long.toString(n), Scale.INTERNATIONAL)), df.format(n));
        }
        for (int i = 0; i < 30_000; i++) {                         // every accepted phrase is the canonical way to write its value
            String t = randomTokens(); Object v = safe(() -> parse(t, Scale.INDIAN));
            if (v instanceof Long x) { accepted++; expect("unique " + t, safe(() -> words(x, Scale.INDIAN)), canonical(t)); }
        }
        for (String[] r : REJECTS) expect("reject '" + r[0] + "'", safe(() -> parse(r[0], Scale.INDIAN)), "error: " + r[1]);
        expect("intl reject", safe(() -> parse("One Thousand Two Million", Scale.INTERNATIONAL)), "error: parts out of order");
        expect("intl reject", safe(() -> parse("Ten Quintillion", Scale.INTERNATIONAL)), "error: outside long");
        for (String[] m : MONEY) expect("money " + m[0], safe(() -> rupees(m[0])), m[1]);
        for (String[] c : CHEQUES) expect("cheque " + c[0] + " / " + c[1], cheque(c[0], c[1]).name(), c[2]);
        for (int i = 0; i < 5_000; i++) {                          // random cheques: written by the library, then read back
            long paise = rnd.nextInt(4) == 0 ? rnd.nextInt(100) : (long) (rnd.nextDouble() * 1e13);
            String plain = paise / 100 + "." + String.format("%02d", paise % 100);
            String fig = group(plain, Scale.INDIAN), w = (String) safe(() -> rupees(plain));
            expect("cheque round trip " + plain, cheque(fig, w).name(), "OK");
            long other = paise + 1 + rnd.nextInt(1000); String op = other / 100 + "." + String.format("%02d", other % 100);
            expect("cheque mismatch " + plain, cheque(fig, (String) safe(() -> rupees(op))).name(), "MISMATCH");
        }
        return fails;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. Traces ==");
        long n = 1234567; int lo = (int) n;
        System.out.printf("words(1,234,567, INDIAN): crore part %d (none); lakh = %d, thousand = %d, rest = %d -> %s%n", n / CRORE, lo / LAKH, lo / 1000 % 100, lo % 1000, words(n, Scale.INDIAN));
        long big = 100_000_000_000_005L;
        System.out.printf("words(%d): crore part %d -> words(%d) = \"%s\" + \" Crore\"; rest %d -> %s%n", big, big / CRORE, big / CRORE, words(big / CRORE, Scale.INDIAN), big % CRORE, words(big, Scale.INDIAN));
        System.out.println("group(-123456789.50): sign kept aside, last 3 = 789, then pairs of what is left (123456): 56, 34, 12 -> " + group("-123456789.50", Scale.INDIAN) + " (international " + group("-123456789.50", Scale.INTERNATIONAL) + ")");
        String ph = "One Lakh Twenty Thousand Crore Five";
        System.out.println("parse(\"" + ph + "\"): last Crore splits it; left \"One Lakh Twenty Thousand\" = " + belowCrore(tokens("One Lakh Twenty Thousand")) + ", right \"Five\" = 5 -> " + parse(ph, Scale.INDIAN));
        System.out.println("Long.MIN_VALUE: -n = " + (-Long.MIN_VALUE) + ", read unsigned " + Long.toUnsignedString(-Long.MIN_VALUE) + "; Long.divideUnsigned(it, 10^7) = " + Long.divideUnsigned(Long.MIN_VALUE, CRORE) + " crore, remainder " + Long.remainderUnsigned(Long.MIN_VALUE, CRORE));

        System.out.println("\n== 2. Checks: " + KNOWN.length + " known values x 2 scales (words and parse), 20,000 random round trips and slow truths x 2 scales, " + GROUPS.length + " grouping rows, 20,000 random groupings (slow truth both scales + DecimalFormat), 30,000 random phrases (accepted = canonical), " + (REJECTS.length + 2) + " rejects, " + MONEY.length + " money rows, " + CHEQUES.length + " cheque rows, 5,000 random cheques x 2 ==");
        long f = checks(true);
        System.out.println("failed checks: " + f + "; random phrases accepted by the parser: " + accepted + " of 30,000, each one the canonical spelling of its value");

        System.out.println("\n== 3. Money and cheque tables ==");
        for (String[] m : MONEY) System.out.printf("  %-22s -> %s%n", m[0], safe(() -> rupees(m[0])));
        for (String[] c : CHEQUES) System.out.printf("  %-13s | %-72s -> %s%n", c[0], c[1].length() > 72 ? c[1].substring(0, 69) + "..." : c[1], cheque(c[0], c[1]));
        System.out.println("  rejects: " + Arrays.stream(REJECTS).map(r -> "'" + r[0] + "' (" + r[1] + ")").reduce((a, b) -> a + ", " + b).orElse(""));

        System.out.println("\n== 4. Longest amounts in words (how wide the cheque line must be) ==");
        int best = 0; long arg = 0, total = 0;
        for (long v = 1; v < CRORE; v++) { int len = words(v, Scale.INDIAN).length(); total += len; if (len > best) { best = len; arg = v; } }
        System.out.printf("  1 to 99,99,999: longest %d characters at %s = \"%s\"; average %.1f%n", best, group(Long.toString(arg), Scale.INDIAN), words(arg, Scale.INDIAN), (double) total / (CRORE - 1));
        int bp = 0; int pArg = 0; for (int p = 1; p < 100; p++) if (below100(p).length() > bp) { bp = below100(p).length(); pArg = p; }
        String longest = "Rupees " + words(arg, Scale.INDIAN) + " and " + below100(pArg) + " Paise Only";
        System.out.printf("  with paise (longest paise %d = %s): %d characters, %d words%n", pArg, below100(pArg), longest.length(), longest.split(" ").length);
        for (long v : new long[]{77_77_77_777L, 7_77_77_77_77_777L}) { System.out.printf("  %s: %d characters (%s)%n", group(Long.toString(v), Scale.INDIAN), words(v, Scale.INDIAN).length(), words(v, Scale.INDIAN)); }
        int bi = 0; long ai = 0; for (long v = 1; v < 1_000_000; v++) { int len = words(v, Scale.INTERNATIONAL).length(); if (len > bi) { bi = len; ai = v; } }
        System.out.printf("  international 1 to 999,999: longest %d characters at %s = \"%s\"%n", bi, group(Long.toString(ai), Scale.INTERNATIONAL), words(ai, Scale.INTERNATIONAL));

        System.out.println("\n== 5. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"SIGNED_DIVISION", "CRORE_NOT_RECURSIVE", "ZERO_GROUP_WRITTEN", "LAKH_GROUPS_OF_THREE", "GROUP_COUNTS_SIGN", "PAISE_ROUNDED", "ONE_PAISE",
            "HUNDRED_ANY_MULTIPLIER", "NO_ORDER_CHECK", "SPLIT_FIRST_CRORE", "OVERFLOW_UNCHECKED"};
        int caught = 0;
        for (String bg : bugs) { BUG = bg; long k = checks(false); BUG = ""; if (k > 0) caught++; System.out.printf("  %-24s failed checks: %,d%s%n", bg, k, k > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length);

        if (args.length > 0) try (PrintWriter pw = new PrintWriter(args[0], "UTF-8")) {   // the dump for xcheck.py
            rnd = new Random(1250);
            for (int i = 0; i < 6000; i++) { long v = randomLong(); pw.println("W I " + v + " " + words(v, Scale.INDIAN)); pw.println("W N " + v + " " + words(v, Scale.INTERNATIONAL)); }
            for (int i = 0; i < 3000; i++) { long v = randomLong(); String p = v + (rnd.nextBoolean() ? "." + (10 + rnd.nextInt(90)) : ""); pw.println("G I " + p + " " + group(p, Scale.INDIAN)); pw.println("G N " + p + " " + group(p, Scale.INTERNATIONAL)); }
            for (int i = 0; i < 6000; i++) { String t = randomTokens(); Object v = safe(() -> parse(t, Scale.INDIAN)); pw.println("P " + (v instanceof Long ? v : "ERR") + " " + t); }
            for (int i = 0; i < 2000; i++) { long paise = rnd.nextInt(3) == 0 ? rnd.nextInt(100) : (long) (rnd.nextDouble() * 1e12); String p = paise / 100 + "." + String.format("%02d", paise % 100); pw.println("M " + p + " " + rupees(p)); }
        }
    }
}
```

Real output (JDK 21):

```text
== 1. Traces ==
words(1,234,567, INDIAN): crore part 0 (none); lakh = 12, thousand = 34, rest = 567 -> Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven
words(100000000000005): crore part 10000000 -> words(10000000) = "One Crore" + " Crore"; rest 5 -> One Crore Crore Five
group(-123456789.50): sign kept aside, last 3 = 789, then pairs of what is left (123456): 56, 34, 12 -> -12,34,56,789.50 (international -123,456,789.50)
parse("One Lakh Twenty Thousand Crore Five"): last Crore splits it; left "One Lakh Twenty Thousand" = 120000, right "Five" = 5 -> 1200000000005
Long.MIN_VALUE: -n = -9223372036854775808, read unsigned 9223372036854775808; Long.divideUnsigned(it, 10^7) = 922337203685 crore, remainder 4775808

== 2. Checks: 21 known values x 2 scales (words and parse), 20,000 random round trips and slow truths x 2 scales, 8 grouping rows, 20,000 random groupings (slow truth both scales + DecimalFormat), 30,000 random phrases (accepted = canonical), 18 rejects, 14 money rows, 11 cheque rows, 5,000 random cheques x 2 ==
failed checks: 0; random phrases accepted by the parser: 9702 of 30,000, each one the canonical spelling of its value

== 3. Money and cheque tables ==
  0                      -> Rupees Zero Only
  1                      -> Rupees One Only
  0.01                   -> One Paisa Only
  0.5                    -> Fifty Paise Only
  12.500                 -> Rupees Twelve and Fifty Paise Only
  1234567.50             -> Rupees Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven and Fifty Paise Only
  100000.01              -> Rupees One Lakh and One Paisa Only
  12.505                 -> error: more than 2 decimals
  2.675                  -> error: more than 2 decimals
  -5                     -> error: not a plain amount
  1E3                    -> error: not a plain amount
  12,345                 -> error: not a plain amount
  92233720368547758.08   -> error: too large
  92233720368547758.07   -> Rupees Nine Hundred Twenty Two Crore Thirty Three Lakh Seventy Two Thousand Thirty Six Crore Eighty Five Lakh Forty Seven Thousand Seven Hundred Fifty Eight and Seven Paise Only
  12,34,567.50  | Rupees Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven and ... -> OK
  12,34,567/-   | Rupees Twelve Lakh Thirty-Four Thousand Five Hundred and Sixty-Seven ... -> OK
  5,000         | RUPEES FIVE THOUSAND ONLY                                                -> OK
  0.75          | Seventy Five Paise Only                                                  -> OK
  1,00,000.01   | Rupees One Lakh and One Paise Only                                       -> OK
  12,34,567     | Rupees Twelve Lakh Thirty Four Thousand Five Hundred Seventy Six Only    -> MISMATCH
  50,000        | Rupees Five Thousand Only                                                -> MISMATCH
  5,000         | Rupees Five Thousand                                                     -> INVALID_WORDS
  5,000         | Rupees Five Thousand Thousand Only                                       -> INVALID_WORDS
  123,456       | Rupees One Lakh Twenty Three Thousand Four Hundred Fifty Six Only        -> INVALID_FIGURES
  1,23,456.5    | Rupees One Lakh Twenty Three Thousand Four Hundred Fifty Six Only        -> INVALID_FIGURES
  rejects: '' (empty), 'Hundred' (unexpected word 'hundred'), 'Lakh' (unexpected word 'lakh'), 'Twelve Hundred' (only One to Nine before Hundred), 'Five Thousand Two Lakh' (parts out of order), 'One Two' (parts out of order), 'Twenty Twenty' (parts out of order), 'Crore Five' (Crore needs a number before it), 'One Lakh Lakh' (unexpected word 'lakh'), 'Hundred Thousand' (unexpected word 'hundred'), 'One Zero' (unexpected word 'zero'), 'Minus' (Minus needs a number), 'Minus Zero' (Minus Zero), 'Five Rupees' (unexpected word 'rupees'), 'One Crore Thousand' (unexpected word 'thousand'), 'Ninety Two Thousand Two Hundred Thirty Three Crore Crore Crore' (outside long)

== 4. Longest amounts in words (how wide the cheque line must be) ==
  1 to 99,99,999: longest 69 characters at 73,73,373 = "Seventy Three Lakh Seventy Three Thousand Three Hundred Seventy Three"; average 55.3
  with paise (longest paise 73 = Seventy Three): 105 characters, 16 words
  77,77,77,777: 89 characters (Seventy Seven Crore Seventy Seven Lakh Seventy Seven Thousand Seven Hundred Seventy Seven)
  7,77,77,77,77,777: 126 characters (Seventy Seven Thousand Seven Hundred Seventy Seven Crore Seventy Seven Lakh Seventy Seven Thousand Seven Hundred Seventy Seven)
  international 1 to 999,999: longest 64 characters at 373,373 = "Three Hundred Seventy Three Thousand Three Hundred Seventy Three"

== 5. Planted bugs (each must make a check fail) ==
  SIGNED_DIVISION          failed checks: 2
  CRORE_NOT_RECURSIVE      failed checks: 31,489
  ZERO_GROUP_WRITTEN       failed checks: 3,746
  LAKH_GROUPS_OF_THREE     failed checks: 14,910
  GROUP_COUNTS_SIGN        failed checks: 6,792
  PAISE_ROUNDED            failed checks: 2
  ONE_PAISE                failed checks: 2
  HUNDRED_ANY_MULTIPLIER   failed checks: 324
  NO_ORDER_CHECK           failed checks: 7,425
  SPLIT_FIRST_CRORE        failed checks: 8,039
  OVERFLOW_UNCHECKED       failed checks: 64
caught 11 of 11
```

**The independent check** (`xcheck.py`, run on the dump of `java AmtLab dump.txt`):

```python
# Independent check for Day 125: recompute every dumped amount in words, grouping, parse result and money phrase (Python 3, own code)
import sys, re
ONES = 'zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen'.split()
TENS = ['', '', 'twenty', 'thirty', 'forty', 'fifty', 'sixty', 'seventy', 'eighty', 'ninety']
INTL = ['', 'thousand', 'million', 'billion', 'trillion', 'quadrillion', 'quintillion']
def lt100(n): return [] if n == 0 else [ONES[n]] if n < 20 else [TENS[n // 10]] + ([ONES[n % 10]] if n % 10 else [])
def lt1000(n): return ([ONES[n // 100], 'hundred'] if n >= 100 else []) + lt100(n % 100)
def indian(n):        # iterative, Python ints: split into base-10^7 "levels"; each Crore word multiplies everything written before it
    levels = []
    while n: n, r = divmod(n, 10**7); levels.append(r)
    out = []
    for depth in range(len(levels) - 1, -1, -1):
        r = levels[depth]
        if r // 10**5: out += lt100(r // 10**5) + ['lakh']
        if r // 1000 % 100: out += lt100(r // 1000 % 100) + ['thousand']
        out += lt1000(r % 1000)
        if depth and out: out.append('crore')
    return out
def words(n, sc):
    if n == 0: return 'Zero'
    w = indian(abs(n)) if sc == 'I' else intl(abs(n))
    return ' '.join(x.capitalize() for x in (['minus'] if n < 0 else []) + w)
def intl(n):
    out, g = [], 0
    while n: n, r = divmod(n, 1000); out = (lt1000(r) + ([INTL[g]] if g and r else [])) + out; g += 1
    return out
def group(p, sc):
    sign = '-' if p.startswith('-') else ''; body = p.lstrip('-'); ip, _, fr = body.partition('.')
    if sc == 'N': g = f'{int(ip):,}'
    else:
        head, last = ip[:-3], ip[-3:]; parts = []
        while head: parts.insert(0, head[-2:]); head = head[:-2]
        g = ','.join(parts + [last])
    return sign + g + ('.' + fr if fr else '')
N = r'(?:(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?: (?:one|two|three|four|five|six|seven|eight|nine))?|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen)'
BELOW = re.compile(rf'^(?:({N}) lakh ?)?(?:({N}) thousand ?)?(?:(one|two|three|four|five|six|seven|eight|nine) hundred ?)?({N})?$')
def nval(s): return sum(ONES.index(w) if w in ONES else TENS.index(w) * 10 for w in s.split())
def below(s):
    m = BELOW.match(s)
    if not m or (s and not any(m.groups())): return None
    l, t, h, u = m.groups(); return (nval(l) if l else 0) * 10**5 + (nval(t) if t else 0) * 1000 + (ONES.index(h) * 100 if h else 0) + (nval(u) if u else 0)
def pind(toks):
    if 'crore' not in toks:
        return below(' '.join(toks)) if toks else None
    i = len(toks) - 1 - toks[::-1].index('crore'); left = pind(toks[:i])
    right = below(' '.join(toks[i + 1:])) if toks[i + 1:] else 0
    return None if left is None or right is None else left * 10**7 + right
def parse(text):
    t = [w for w in text.lower().replace('-', ' ').split() if w != 'and']
    if not t: return None
    neg = t[0] == 'minus'; t = t[1:] if neg else t
    if t == ['zero']: return None if neg else 0
    v = pind(t) if t else None
    if v is None or 'zero' in t: return None
    v = -v if neg else v
    return v if -2**63 <= v < 2**63 else None
def money(p):
    r, ps = divmod(round(int(p.replace('.', ''))), 100); pw = 'One Paisa' if ps == 1 else words(ps, 'I') + ' Paise'
    return 'Rupees %s Only' % words(r, 'I') if ps == 0 else pw + ' Only' if r == 0 else 'Rupees %s and %s Only' % (words(r, 'I'), pw)
kinds = {}; differ = 0
for line in open(sys.argv[1], encoding='utf-8'):
    line = line.rstrip('\n'); k = line[0]
    if k == 'W': _, sc, n, w = line.split(' ', 3); ok = words(int(n), sc) == w; name = 'words'
    elif k == 'G': _, sc, p, g = line.split(' '); ok = group(p, sc) == g; name = 'groupings'
    elif k == 'P': _, v, t = line.split(' ', 2); ok = str(parse(t) if parse(t) is not None else 'ERR') == v; name = 'parses'
    else: _, p, w = line.split(' ', 2); ok = money(p) == w; name = 'money phrases'
    c = kinds.setdefault(name, [0, 0]); c[0] += 1; c[1] += not ok; differ += not ok
    if not ok and differ <= 5: print('DIFFER', line[:160])
for name, (n, d) in kinds.items(): print(f'{name}: {n} checked, {d} differ')
print('total differ:', differ, 'of', sum(n for n, _ in kinds.values()))
```

Its output, and the test of the test:

```text
words: 12000 checked, 0 differ
groupings: 6000 checked, 0 differ
parses: 6000 checked, 0 differ
money phrases: 2000 checked, 0 differ
total differ: 0 of 26000
test of the test (100 values changed in a copy: 25 per kind): total differ: 100 of 26000
```

## 8. How the built-in pieces work inside
- **`NumberFormat.getInstance(en-IN)` prints `12,345,678.9` on this JDK**, not `1,23,45,678.9`. Its pattern is `#,##0.###`. From memory, CLDR's pattern for Indian English is `#,##,##0.###`, but `DecimalFormat` holds **one** grouping size, so the secondary size is lost. Even the currency format (`₹1,234,567.50`) has Western grouping. Backend Day 42 met the same limit; here it is the reason to write your own grouping (16 lines) and test it.
- **`new DecimalFormat("#,##,##0.00")`** doesn't help: the Javadoc rule (checked here) is that with several grouping separators, the interval between the **last** one and the end is used: `1,234,567.50`.
- **`CompactNumberFormat` for `en-IN` knows "Cr"** (`12345678` → `1Cr`, rounded down to one digit), and the US long style says `12 million`. Fine for a dashboard, useless for a cheque.
- **`new BigDecimal(2.675)`** is the double's exact value `2.67499999999999982236…`, so rounding HALF_UP gives 2.67, while `new BigDecimal("2.675")` gives 2.68 and `Math.round(2.675 * 100)` gives 268. Always build money from **strings** (backend Day 42).
- **`setScale(2, RoundingMode.UNNECESSARY)`** throws `ArithmeticException("Rounding necessary")` when digits would be lost, and succeeds on `12.500` → `12.50`: exactly "at most 2 decimals, trailing zeros allowed".
- **`new BigDecimal("1E3")`** is legal: value 1000, **scale −3**, printed `1E+3`. A form field should refuse it; the library checks `[0-9]+(\.[0-9]+)?` first.
- **Non-ASCII digits:** `new BigDecimal("१२३")` and `Long.parseLong("१२३")` both give 123 (they use `Character.digit`, backend Day 103), while the regex `\d` matches only ASCII 0–9 unless `UNICODE_CHARACTER_CLASS` is on. So the regex check is what stops Devanagari digits here; decide on purpose whether you accept them.
- **`Math.abs(Long.MIN_VALUE)` is negative** (two's complement has no +2^63); `Math.absExact` throws; `Long.toUnsignedString`, `Long.divideUnsigned` and `Long.remainderUnsigned` read the same bits as 2^63. Signed `MIN_VALUE % 10` is −8, which would index the word table at −8.
- **`String.split("\\s+")`** on `" One  Lakh"` gives `["", "One", "Lakh"]` (a leading empty piece), and on `""` gives `[""]` (length 1); `trim()` first and skip empty pieces (backend Day 114).
- **`toLowerCase()` without a locale:** on a Turkish-locale server `"FIVE"` becomes `fıve` (dotless ı) and stops matching `five`. The parser uses `Locale.ROOT`.
- **`long` arithmetic wraps:** 10^5 × 10^5 × 10^5 × 10^4 prints `-8446744073709551616`; `Math.multiplyExact` throws "long overflow" (backend Day 121). The parser uses `BigInteger` instead and checks the range once.
- **`String.join(" ", emptyList)`** is `""`, which is why every part is added only when it is non-zero, and why 0 is handled first ("Zero").

```java
import java.math.*;
import java.text.*;
import java.util.*;

// Day 125, Section 8: the built-in traps around amounts, grouping and words (JDK 21)
public class BuiltIns {
    public static void main(String[] args) {
        Locale in = Locale.forLanguageTag("en-IN");
        NumberFormat nf = NumberFormat.getInstance(in);
        System.out.println("1. NumberFormat en-IN: " + nf.format(12345678.9) + "  pattern " + ((DecimalFormat) nf).toPattern() + "  currency " + NumberFormat.getCurrencyInstance(in).format(1234567.5));
        System.out.println("2. new DecimalFormat(\"#,##,##0.00\"): " + new DecimalFormat("#,##,##0.00", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(1234567.5) + "  (one grouping size only: the last one)");
        System.out.println("3. compact en-IN SHORT: " + NumberFormat.getCompactNumberInstance(in, NumberFormat.Style.SHORT).format(12345678) + ", US LONG: " + NumberFormat.getCompactNumberInstance(Locale.US, NumberFormat.Style.LONG).format(12345678));
        System.out.println("4. new BigDecimal(\"2.675\") = " + new BigDecimal("2.675") + ", new BigDecimal(2.675) = " + new BigDecimal(2.675));
        System.out.println("   HALF_UP to 2 places: " + new BigDecimal("2.675").setScale(2, RoundingMode.HALF_UP) + " vs " + new BigDecimal(2.675).setScale(2, RoundingMode.HALF_UP) + "; Math.round(2.675 * 100) = " + Math.round(2.675 * 100));
        try { new BigDecimal("12.505").setScale(2, RoundingMode.UNNECESSARY); } catch (ArithmeticException e) { System.out.println("5. setScale(2, UNNECESSARY) on 12.505: " + e.getMessage() + "; on 12.500: " + new BigDecimal("12.500").setScale(2, RoundingMode.UNNECESSARY)); }
        System.out.println("6. new BigDecimal(\"1E3\") = " + new BigDecimal("1E3") + ", toPlainString " + new BigDecimal("1E3").toPlainString() + ", scale " + new BigDecimal("1E3").scale());
        String dev = "\u0967\u0968\u0969";                       // Devanagari digits 1 2 3
        System.out.println("7. Devanagari \"" + dev + "\": new BigDecimal = " + new BigDecimal(dev) + ", Long.parseLong = " + Long.parseLong(dev) + ", matches(\"[0-9]+\") = " + dev.matches("[0-9]+") + ", matches(\"\\\\d+\") = " + dev.matches("\\d+"));
        System.out.println("8. Math.abs(Long.MIN_VALUE) = " + Math.abs(Long.MIN_VALUE) + "; -Long.MIN_VALUE = " + (-Long.MIN_VALUE) + "; Long.toUnsignedString = " + Long.toUnsignedString(Long.MIN_VALUE));
        System.out.println("   MIN_VALUE / 10^7 = " + (Long.MIN_VALUE / 10_000_000) + " (signed), Long.divideUnsigned = " + Long.divideUnsigned(Long.MIN_VALUE, 10_000_000) + "; MIN_VALUE % 10 = " + (Long.MIN_VALUE % 10));
        try { Math.absExact(Long.MIN_VALUE); } catch (ArithmeticException e) { System.out.println("   Math.absExact(MIN_VALUE): " + e.getMessage()); }
        System.out.println("9. \" One  Lakh\".split(\"\\\\s+\") = " + Arrays.toString(" One  Lakh".split("\\s+")) + "; after trim() = " + Arrays.toString(" One  Lakh".trim().split("\\s+")) + "; \"\".split = " + Arrays.toString("".split("\\s+")) + " (length " + "".split("\\s+").length + ")");
        System.out.println("10. \"FIVE\".toLowerCase(tr) = " + "FIVE".toLowerCase(Locale.forLanguageTag("tr")) + " (dotless i), ROOT = " + "FIVE".toLowerCase(Locale.ROOT) + "; equals(\"five\"): " + "FIVE".toLowerCase(Locale.forLanguageTag("tr")).equals("five"));
        System.out.println("11. 100000L * 100000 * 100000 * 10000 = " + (100000L * 100000 * 100000 * 10000) + " (wrapped); Math.multiplyExact throws: " + tryMul());
        System.out.println("12. String.join(\" \", List.of()) = \"" + String.join(" ", List.of()) + "\"; BigInteger.valueOf(1000).pow(6) = " + BigInteger.valueOf(1000).pow(6) + ", bitLength " + BigInteger.valueOf(1000).pow(6).bitLength());
    }
    static String tryMul() { try { return "" + Math.multiplyExact(Math.multiplyExact(100000L * 100000, 100000L), 10000L); } catch (ArithmeticException e) { return e.getMessage(); } }
}
```

Real output (JDK 21):

```text
1. NumberFormat en-IN: 12,345,678.9  pattern #,##0.###  currency ₹1,234,567.50
2. new DecimalFormat("#,##,##0.00"): 1,234,567.50  (one grouping size only: the last one)
3. compact en-IN SHORT: 1Cr, US LONG: 12 million
4. new BigDecimal("2.675") = 2.675, new BigDecimal(2.675) = 2.67499999999999982236431605997495353221893310546875
   HALF_UP to 2 places: 2.68 vs 2.67; Math.round(2.675 * 100) = 268
5. setScale(2, UNNECESSARY) on 12.505: Rounding necessary; on 12.500: 12.50
6. new BigDecimal("1E3") = 1E+3, toPlainString 1000, scale -3
7. Devanagari "१२३": new BigDecimal = 123, Long.parseLong = 123, matches("[0-9]+") = false, matches("\\d+") = false
8. Math.abs(Long.MIN_VALUE) = -9223372036854775808; -Long.MIN_VALUE = -9223372036854775808; Long.toUnsignedString = 9223372036854775808
   MIN_VALUE / 10^7 = -922337203685 (signed), Long.divideUnsigned = 922337203685; MIN_VALUE % 10 = -8
   Math.absExact(MIN_VALUE): Overflow to represent absolute value of Long.MIN_VALUE
9. " One  Lakh".split("\\s+") = [, One, Lakh]; after trim() = [One, Lakh]; "".split = [] (length 1)
10. "FIVE".toLowerCase(tr) = fıve (dotless i), ROOT = five; equals("five"): false
11. 100000L * 100000 * 100000 * 10000 = -8446744073709551616 (wrapped); Math.multiplyExact throws: long overflow
12. String.join(" ", List.of()) = ""; BigInteger.valueOf(1000).pow(6) = 1000000000000000000, bitLength 60
```

## 9. Dry run
**words(12,34,567):** crore part 0 → nothing. Rest 12,34,567: lakh = 12,34,567 / 1,00,000 = **12**, thousand = 12,34,567 / 1,000 % 100 = 1,234 % 100 = **34**, last 3 digits = **567**. Words: "Twelve Lakh", "Thirty Four Thousand", "Five Hundred Sixty Seven" → **Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven**.

**words(1,00,00,000,00,00,005) = 10^14 + 5:** crore part = 10^7 = 1,00,00,000, rest = 5. The crore part is written by the same method: its own crore part is 1 → "One" + " Crore", rest 0 → "One Crore". Add " Crore" → "One Crore Crore", then "Five" → **One Crore Crore Five**.

**group("-123456789.50", INDIAN):** keep `-` and `.50` aside; digits `123456789`; the last 3 digits: `789`; what is left, `123456`, is cut into pairs from the right: `56`, `34`, `12` → `-12,34,56,789.50`. (International: groups of 3, `-123,456,789.50`.)

**parse("One Lakh Twenty Thousand Crore Five"):**
1. Tokens: one, lakh, twenty, thousand, crore, five. The last "crore" is at position 4.
2. Left `one lakh twenty thousand`: One → next is Lakh, rank 3, + 1,00,000; Twenty → next is Thousand, rank 2 < 3, + 20,000 → 1,20,000.
3. Right `five`: rank 0 → 5.
4. 1,20,000 × 10^7 + 5 = **1,200,000,000,005** (1,20,000 crore and 5).

**parse("Five Thousand Two Lakh"):** Five Thousand → rank 2; Two Lakh → rank 3, not below 2 → **"parts out of order"**. (The canonical way to write 2,05,000 is "Two Lakh Five Thousand".)

**Long.MIN_VALUE:** −n is still −9,223,372,036,854,775,808; read unsigned it is 9,223,372,036,854,775,808; `Long.divideUnsigned` by 10^7 gives 922,337,203,685 crore and remainder 47,75,808 → "Minus … Forty Seven Lakh Seventy Five Thousand Eight Hundred Eight".

**The cheque `12,34,567/-` with "Rupees Twelve Lakh Thirty-Four Thousand Five Hundred and Sixty-Seven Only":** figures: strip `/-`, the grouping `12,34,567` equals `group("1234567")`, so 12,34,56,700 paise. Words: ends with Only, doesn't end with Paise, starts with Rupees; the rest (hyphens and "and" ignored) parses to 12,34,567 → 12,34,56,700 paise. Equal → **OK**.

## 10. Sizes and speed, measured
**How wide must the words line be?** (from Section 4 of the output, a search over every amount from 1 to 99,99,999):

| Amounts | Longest in words | Characters |
|---|---|---|
| 1 to 99,99,999 rupees | 73,73,373 = "Seventy Three Lakh Seventy Three Thousand Three Hundred Seventy Three" | 69 (average 55.3) |
| the same, as a cheque phrase with the longest paise (73) | "Rupees … and Seventy Three Paise Only" | 105, 16 words |
| 77,77,77,777 (all sevens, 9 digits) | "Seventy Seven Crore … Seventy Seven" | 89 |
| 7,77,77,77,77,777 (13 digits) | "Seventy Seven Thousand Seven Hundred Seventy Seven Crore …" | 126 |
| international 1 to 999,999 | 373,373 = "Three Hundred Seventy Three Thousand Three Hundred Seventy Three" | 64 |

So a cheque-printing layout must wrap the words onto two lines (cheques have two lines for the amount, from memory) or use a smaller font for big amounts; **3** and **7** are the longest digits in English words ("Three", "Seven"; "Seventy" is the longest tens word), which is why the worst case is made of them.

**The parser's strictness:** of 30,000 random phrases, 9,702 (32%) were valid, and every valid one was the canonical spelling of its number. Half of the phrases were a correct amount with one word removed, added or swapped: most of those become invalid, which is what you want from a cheque reader.

**Speed** (`AmtTimed`, the third of three rounds, 4 runs, amounts below 10^13; times vary by machine):

| Piece | ns per call (4 runs) |
|---|---|
| `words` | 387, 408, 496, 595 |
| `parse` | 1,987, 1,952, 2,248, 1,944 |
| `group` | 161, 150, 147, 215 |

A bank printing 10 lakh cheques a day spends well under a second on words; the parser is slower (it builds lists and `BigInteger`s) and still far below anything a person would notice.

```java
import java.util.*;

// Day 125, Section 10: how long the pieces take (times vary by machine and run; compile with AmtLab.java)
public class AmtTimed {
    public static void main(String[] args) {
        Random r = new Random(1);
        long[] v = new long[1 << 16]; for (int i = 0; i < v.length; i++) v[i] = (long) (r.nextDouble() * 1e13);
        String[] w = new String[v.length]; for (int i = 0; i < v.length; i++) w[i] = AmtLab.words(v[i], AmtLab.Scale.INDIAN);
        long sink = 0;
        for (int round = 0; round < 3; round++) {
            long t0 = System.nanoTime(); for (int k = 0; k < 8; k++) for (long x : v) sink += AmtLab.words(x, AmtLab.Scale.INDIAN).length();
            long t1 = System.nanoTime(); for (int k = 0; k < 8; k++) for (String s : w) sink += AmtLab.parse(s, AmtLab.Scale.INDIAN);
            long t2 = System.nanoTime(); for (int k = 0; k < 8; k++) for (long x : v) sink += AmtLab.group(Long.toString(x), AmtLab.Scale.INDIAN).length();
            long t3 = System.nanoTime(); int n = 8 * v.length;
            System.out.printf("round %d: words %.0f ns, parse %.0f ns, group %.0f ns per call (amounts below 10^13)%n", round, (t1 - t0) / (double) n, (t2 - t1) / (double) n, (t3 - t2) / (double) n);
        }
        System.out.println(sink != 42 ? "" : "!");
    }
}
```

## 11. Extensibility: likely follow-ups
- **Other languages:** Tamil, Hindi or Bengali words need their own tables **and** their own rules (in Hindi every number 1–99 has its own word, so "below100" becomes a 100-entry table; from memory). Keep `Scale` for grouping and add a `Language` strategy for words.
- **Old Indian names beyond the crore:** arab (100 crore), kharab (100 arab) (from memory); a new `Scale` with its own writer and parser, the grouping stays 3-then-2.
- **Other currencies:** dollars and cents, euros: the money phrase takes a currency object (major name, minor name, singular forms, minor digits: 2 for most, 0 for yen, 3 for some).
- **"And" styles:** the `AND_STYLE` switch here; a `Style` record could also carry hyphens (`Thirty-Four`) and case (UPPER for some printers).
- **A lenient reader for OCR:** a second parser that suggests the nearest canonical phrase (edit distance on tokens, java-dsa Day 29), always sent to a person, never used to pay.
- **Cheque printing:** fill the words into two lines at word boundaries, with a line of stars or "Only" to stop additions.

## 12. Common mistakes
- **`double` for money:** `2.675` is really 2.67499…; build `BigDecimal` from strings.
- **Rounding a third decimal silently** instead of refusing it.
- **Writing zero parts:** "One Lakh Zero Thousand".
- **Thinking crore is the last name:** writing the crore part with a 1–99 table breaks at 100 crore.
- **Grouping in 3s for Indian figures**, or counting the minus sign as a digit.
- **`Math.abs(Long.MIN_VALUE)`** (still negative) and signed `%` on it (negative remainders, negative array indexes).
- **`NumberFormat` for `en-IN` expected to print lakhs:** it doesn't on JDK 21.
- **A lenient parser:** accepting "Twelve Hundred" or parts out of order means two spellings for one amount.
- **`long` arithmetic in the parser without overflow checks:** a huge phrase wraps into a valid-looking number.
- **`toLowerCase()` without `Locale.ROOT`**, `split` without `trim`.
- **"One Paise"** in the writer, and **forgetting "Only"**.
- **Testing only round trips:** a writer and a parser can share the same mistake and still round-trip; the slow truth, the known values and the Python check catch what the round trip can't (my own wrong hand value for `Long.MAX_VALUE` is the reverse lesson: check expected values too).

## 13. Every-corner checklist
- 0, 1–19, round tens (20, 90), 21, 99, 100, 101, 110, 999, 1,000, 1,001.
- Empty groups: 1,00,000; 1,00,00,001; 10^14 + 5.
- 99 crore, 100 crore, 1 lakh crore, crore crore.
- `Long.MAX_VALUE`, `Long.MIN_VALUE`, −45.
- Grouping: 1–3 digits (no comma), 4, 6, 7, 19 digits; negative numbers whose digit count is a multiple of the group size; decimals kept as they are.
- Money: 0, 1, 0.01 (one paisa), 0.5, 12.500, 12.505, 2.675, −5, `1E3`, `12,345`, non-ASCII digits, the largest `long` of paise and one more.
- Parser: empty, a scale word alone, "Twelve Hundred", parts out of order, two units in a row, Crore first, Lakh twice, Zero inside, Minus alone, Minus Zero, unknown words, too large; any case, hyphens, "and".
- Cheques: `/-`, plain figures, wrong grouping, one decimal digit, words without "Only" or "Rupees", only paise, "One Paise".

## 14. Interview questions with answers
1. **Convert a number to words in the Indian system.** Handle 0 first; split off the crore part (`n / 10^7`) and write it recursively + "Crore"; split the rest into lakh (2 digits), thousand (2 digits) and the last 3 digits; write only non-zero parts from small tables for 1–19 and the tens.
2. **And in the international system?** Groups of 3 digits from the right, each with Thousand, Million, Billion, …; skip zero groups.
3. **How do you group digits the Indian way?** The last 3 digits, then groups of 2 from the right; the sign and the decimals are kept aside.
4. **Why not `NumberFormat` with `en-IN`?** On JDK 21 its `DecimalFormat` has one grouping size, so it prints `12,345,678`; write and test your own.
5. **How do you turn 1234.505 into a cheque phrase?** You don't: refuse more than 2 decimals; never round money silently. 1234.50 → "Rupees One Thousand Two Hundred Thirty Four and Fifty Paise Only".
6. **How do you parse words back to a number?** Tokenise (lower case, hyphens, drop "and"), split at the last Crore recursively, then read 1–99 numbers with a rank word, requiring ranks to go strictly down and Hundred only after 1–9; compute in `BigInteger` and check the range.
7. **How do you test a parser like that?** Round trips, known values, rejects with reasons, and the property "every accepted phrase is the canonical spelling of its value" on random phrases.
8. **What happens with `Long.MIN_VALUE`?** Its negation overflows to itself; use unsigned division (or `BigInteger`) for the magnitude.
9. **How do you check a cheque's words against its figures?** Parse both into paise with strict rules; equal → OK; both valid but different → MISMATCH (to a person); either invalid → INVALID with the reason.
10. **How long can the words get?** Measure: 69 characters for amounts below a crore (73,73,373), 105 as a full cheque phrase with paise; plan the layout for it.

## 15. Scenario-based questions
1. **"Cheques for ₹1,00,00,00,000 and more print garbage."** The crore part was written with the 1–99 table; make it recursive and add known values at 100 crore and 1 lakh crore.
2. **"The invoice shows 12,345,678.00 for Indian customers."** `NumberFormat` for `en-IN` on JDK 21; replace it with the tested `group`.
3. **"A customer's cheque was paid for 2.68 crore instead of 2.675 crore."** Somebody rounded a 3-decimal amount (or built `BigDecimal` from a `double`); refuse more than 2 decimals and build from strings.
4. **"Our OCR team wants the parser to accept 'Twelve Hundred'."** Keep the strict parser for payment decisions; add a lenient suggester whose output goes to a person.
5. **"Words-to-number fails on some servers."** `toLowerCase()` with a Turkish default locale; use `Locale.ROOT`.

## 16. Quick revision
- Indian: crore part recursive + "Crore"; then [1–99 Lakh] [1–99 Thousand] [1–9 Hundred] [1–99]; skip zero parts; 10^14 = One Crore Crore.
- International: groups of 3 with Thousand … Quintillion.
- Grouping: last 3, then 2s (Indian) or 3s; the sign isn't a digit; `NumberFormat en-IN` doesn't do it on JDK 21.
- Money: strings → `BigDecimal`, `setScale(2, UNNECESSARY)`, refuse 3 decimals, "One Paisa", "Only".
- Parser: `Locale.ROOT`, hyphens and "and" ignored, split at the last Crore, strictly decreasing ranks, Hundred after 1–9, `BigInteger` + one range check; accepted ⇒ canonical.
- `Long.MIN_VALUE`: unsigned division for the magnitude.
- Longest words below a crore: 69 characters (73,73,373); a full cheque phrase: 105.
