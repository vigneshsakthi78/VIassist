# Day 123: Design a Check-Digit Validation Library: Luhn for Cards, Verhoeff for Aadhaar, Damm, ISBN-10/13 and IBAN (MOD 97-10) (a typo in a card number, an Aadhaar number or a bank account should be caught **before** the payment or the KYC call goes out; a **check digit** is one extra digit computed from the others, so a wrong digit or two swapped neighbours almost always break the sum; design one `Scheme` interface with six algorithms behind it, a validator that **normalises**, checks the **shape** and then the **check digit**, and measure exactly which mistakes each scheme can and can't see)

**Goal:**
- Build six check-digit schemes behind one interface: **Luhn** (cards), **Verhoeff** (Aadhaar), **Damm**, **ISBN-10** (mod 11, with `X`), **ISBN-13** (weights 1 and 3) and **ISO 7064 MOD 97-10** (two check digits; used by IBAN).
- Build the `IdValidator` around them: strip spaces and hyphens, check the characters, the length and the prefix, then the check digit, and say **why** something failed (`EMPTY`, `BAD_CHAR`, `BAD_LENGTH`, `BAD_PREFIX`, `BAD_CHECK`).
- Get every corner right: odd-length Luhn numbers, the ISBN-10 `X` that is allowed only last, IBAN letters that become two digits, a 28-digit number that doesn't fit in a `long`, non-ASCII digits that `Character.isDigit` accepts.
- Know the limits: measure which typing mistakes each scheme misses (Luhn misses `09 ↔ 90`, ISBN-13 misses swaps of digits 5 apart, Luhn and ISBN-13 miss **every** jump swap) and why a check digit is **not** a security feature.
- Ready for: "How does the Luhn check work?", "Why does Aadhaar use Verhoeff and not Luhn?", "How is an IBAN validated?", "Why two check digits?", "Design a validator for many ID types", "Can a valid check digit be fake?".

**Run:** `javac CheckLab.java && java CheckLab` on JDK 21 (about 2 s: traces, the published examples and the validator, round trips, the error table, then 10 planted bugs). `java CheckLab FILE` also writes the dump for `xcheck.py`. `java BuiltIns.java` shows the built-in traps in Section 8.

**How this was verified, honestly:**
- `CheckLab` ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `2cc2e676`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **Published examples:** the classic Luhn number 79927398713, the test card 4111 1111 1111 1111, Verhoeff 236 → 2363 and 12345 → 123451, Damm 572 → 5724, ISBN-10 0-306-40615-2 and 0-8044-2957-X, ISBN-13 978-0-306-40615-7, ISO 7064's 794 → 79444, and the IBANs GB82 WEST 1234 5698 7654 32 and DE89 3704 0044 0532 0130 00. These are well-known textbook examples I remembered; the lab shows that all of them pass, which is strong evidence that my tables and rules are the standard ones.
  - **The validator:** 18 inputs with the expected reason for each.
  - **Round trips:** 1,000 random payloads per scheme: payload + `checkFor(payload)` must pass, and **exactly one** check value must pass (for MOD 97-10, exactly one in 02–98).
  - **Promises:** every scheme must catch **every** error of the kinds it promises (Luhn: one wrong digit; Verhoeff, Damm, MOD 97-10: also any swapped neighbours; ISBN-10: also any jump swap), on 200 more random payloads each.
  - **IBANs:** 2,000 random IBANs (any two letters, 11 to 30 letters and digits) must pass, and each with one changed character must fail.
  - **10 planted bugs** must each make a check fail.
- **Checked by a separate program:** `xcheck.py` (Python 3) recomputes 16,000 dumped cases with different methods: Luhn by building the string of doubled digits, Verhoeff from the **formula** of the dihedral group and repeated use of the permutation (not the lab's tables), check digits by **trying all ten** instead of a formula, ISBN-10 with weights 1..10 instead of 10..1, and MOD 97-10 and IBAN with **Python's big integers** instead of digit-by-digit remainders. **0 differ.** For Damm I had no second method, so the script asserts the three properties the table must have (0 on the diagonal, every row and column a permutation, weak total anti-symmetry). As a test of the test, I flipped 100 verdicts in a copy of the dump: it reported exactly 100.
- **From memory, not checked on the box:** which real systems use which scheme (cards: Luhn; Aadhaar: Verhoeff; IBAN: ISO 13616 with MOD 97-10), the Aadhaar rule that the first digit is never 0 or 1, card lengths of 12 to 19 digits, the IBAN length limit of 34, the history (Luhn's 1954 patent, Verhoeff 1969, Damm 2004), and the idea that people's typing mistakes are mostly single digits and neighbour swaps.
- **What I changed after a run, disclosed:**
  - **A wrong expectation in my own test:** I typed `2345 6789 0124` as an Aadhaar number with a **bad** check digit, without computing it. The first run said `OK` and counted a failed check: that number happens to be valid (1 in 10 random numbers is). I changed the test to `...0125`, which the lab now rejects.
  - **A wrong number in my own text:** the lab first printed "22 characters → 26 digits" from a string I typed; the real count is 28 (four letters each become two digits). The line now computes the number.
  - **A hole found while writing Section 8:** my ISBN-10 shape check used `Character.isDigit` for the last character, which also says yes to non-ASCII digits like the Arabic-Indic `٣`; the number was still rejected, but with the wrong reason (`BAD_CHECK` instead of `BAD_CHAR`). It now uses the same ASCII check as everything else. The pasted output is from after the fix.
  - **Honest weak spots:** `LUHN_DOUBLE_FROM_LEFT` is caught by **1** check only (the 11-digit example): on even lengths, doubling from the left doubles the same digits as doubling from the right, so every 16-digit card still passes. `MOD97_LONG_OVERFLOW` (7) and `NORMALIZE_STRIPS_ALL` (2) are also thin: an overflowing remainder is used for both computing and checking, so round trips still agree. Sections 6 and 12 explain each.

**What you'll be able to do after this:**
- Compute and check a Luhn, Verhoeff, Damm, ISBN or IBAN check digit by hand.
- Say which typing mistakes each scheme catches, with measured numbers, and why.
- Design a validator for many ID types behind one interface, with clear failure reasons, and test it with published examples, round trips and planted bugs.

---

## 1. Words you need today
- **Check digit:** one extra digit computed from the other digits and stored with them. If someone types one digit wrong, the computed value no longer matches. Like the total at the bottom of a bill: change one line and the total looks wrong.
- **Payload:** the digits that carry meaning (the account, the card, the book). **Full number** = payload + check digit(s).
- **Single-digit error (substitution):** one digit typed wrong (`4` instead of `7`).
- **Neighbour swap (adjacent transposition):** two neighbours typed in the wrong order (`43` instead of `34`). With single errors these are most of what people get wrong (from memory, studies put them at about 80–90% together).
- **Twin error:** a doubled digit typed as a different doubled digit (`55` instead of `22`).
- **Jump swap (jump transposition):** digits one apart swapped (`abc` → `cba`).
- **Modulus (mod):** the remainder after division. `23 mod 10 = 3`. A check digit usually makes a weighted sum a multiple of 10, 11 or 97.
- **Weight:** a multiplier given to each position (ISBN-10 uses 10, 9, …, 1), so that the same digit counts differently in different places. Without weights, swapping two digits would never change the sum.
- **Luhn (mod 10):** double every second digit from the right, subtract 9 from anything over 9, add everything; the total must end in 0.
- **Verhoeff:** a scheme built on the **dihedral group D5** (the 10 ways to turn or flip a regular pentagon); its "multiplication" is not commutative (`a·b ≠ b·a`), and that is exactly what catches swaps. Aadhaar uses it (from memory).
- **Damm:** a scheme built on one 10 × 10 table (a **quasigroup**: every row and column holds each digit once) with 0 on the diagonal.
- **MOD 97-10 (ISO 7064):** two check digits that make the whole number leave remainder 1 when divided by 97. IBANs use it.
- **IBAN:** International Bank Account Number: 2-letter country, 2 check digits, then the bank's own account format (the **BBAN**), up to 34 characters (from memory). India doesn't use IBAN, but every SEPA payment does.
- **Normalise:** turn what the user typed into one canonical form (remove spaces and hyphens, upper-case letters) **before** checking.
- **Quasigroup, Latin square:** a table where every row and every column contains each symbol exactly once (a Sudoku row rule for a whole table).

## 2. Requirements
**Functional:**
1. `checkFor(payload)` returns the check character(s); `isValid(full)` returns true or false. For every scheme.
2. `validate(type, raw)` for `CARD`, `AADHAAR`, `ISBN` (10 or 13) and `IBAN` returns a reason: `OK`, `EMPTY`, `BAD_CHAR`, `BAD_LENGTH`, `BAD_PREFIX` or `BAD_CHECK`, and the normalised number.
3. Spaces and hyphens are allowed anywhere and ignored; letters are upper-cased (`x` in an ISBN, lower-case IBANs). Anything else (dots, underscores, non-ASCII digits) is `BAD_CHAR`.
4. Shape rules (my choices, partly from memory): cards 12–19 digits; Aadhaar exactly 12 digits, first digit 2–9; ISBN-13 starts with 978 or 979; ISBN-10's `X` only in the last place; IBAN 15–34 characters, 2 letters, 2 digits, then letters and digits.

**Non-functional:**
- **Pure and fast:** no I/O, no allocation per digit; O(length) time, O(1) extra space (IBAN builds one digit string).
- **Never throw on user input:** any string gets a reason, not an exception.
- **One place per rule:** a new ID type is a new `Scheme` plus a shape rule; nothing else changes.

**Out of scope:** checking that the number really **exists** (that needs the issuer: a card network, UIDAI, a bank). A valid check digit only means "probably typed correctly".

## 3. Entities and responsibilities
| Class | Job |
|---|---|
| `Scheme` (interface) | `checkFor`, `isValid`, `alphabet` (the symbols allowed at a position, used by the error table) |
| `Luhn`, `Verhoeff`, `Damm`, `Isbn10`, `Isbn13`, `Mod97` | one algorithm each; no knowledge of ID types |
| `ibanDigits`, `ibanValid`, `ibanCheck` | IBAN on top of `mod97`: rearrange, letters to numbers |
| `IdValidator` (`validate`, `normalize`) | normalise, shape rules, then the right scheme; returns a `Result` |
| `Result` (record) | type, `Reason`, normalised number |

This is the **Strategy** pattern: the validator holds a `Scheme` per ID type and doesn't care how it computes. The shape rules sit **outside** the schemes because the same scheme serves different IDs (Luhn also checks IMEI numbers and Canadian SINs, from memory).

## 4. The flow
**Luhn, checking a full number:**
1. Walk from the **right**; place k = 0 is the check digit.
2. Double the digits at odd places (k = 1, 3, 5, …). If the double is over 9, subtract 9 (the same as adding its two digits: 16 → 1 + 6 = 7 = 16 − 9).
3. Add everything. Valid if the total mod 10 is 0.
4. **Computing** the check digit: run the same sum on payload + "0" (the 0 adds nothing, and it puts every payload digit at the right place), then check = (10 − total mod 10) mod 10.

**Verhoeff:** c = 0; for each digit from the right at place k: `c = d[c][p[k mod 8][digit]]`; valid if c = 0. To compute: the same over the payload with places starting at 1, then check = `inv[c]`.

**Damm:** c = 0; for each digit from the **left**: `c = T[c][digit]`; valid if c = 0. The check digit is just the final c of the payload (because `T[c][c] = 0`).

**ISBN-10:** sum of digit × weight with weights 10, 9, …, 1 (X = 10); valid if the sum mod 11 = 0. Check = (11 − sum of the first 9 mod 11) mod 11, written `X` if 10.

**ISBN-13 / EAN-13:** weights 1, 3, 1, 3, … from the left; valid if the sum mod 10 = 0.

**MOD 97-10:** check = 98 − (payload × 100 mod 97), always two digits 02–98; valid if the full number mod 97 = 1. **IBAN:** move the first 4 characters to the end, replace each letter by 10–35 (A = 10, …, Z = 35), then MOD 97-10. The remainder is computed digit by digit: `r = (r × 10 + digit) mod 97`, so no big numbers are needed.

**Validator:** normalise → empty? → characters → length → prefix → check digit. The **order matters**: `BAD_CHAR` before `BAD_LENGTH`, so "4111.1111…" tells the user about the dots, not the length.

## 5. APIs
```java
CheckLab.Scheme luhn = CheckLab.LUHN;
luhn.checkFor("7992739871");                         // "3"
luhn.isValid("79927398713");                         // true
CheckLab.validate("AADHAAR", "1234 5678 9012");      // Result[type=AADHAAR, reason=BAD_PREFIX, normalized=123456789012]
CheckLab.validate("IBAN", "gb82west12345698765432"); // Result[type=IBAN, reason=OK, normalized=GB82WEST12345698765432]
CheckLab.ibanCheck("GB", "WEST12345698765432");      // "82"
```

## 6. The key design decisions
- **Double from the right, not the left:** Luhn's doubling is anchored at the check digit. Card numbers have different lengths (15, 16, 19, …), so counting from the left doubles the wrong digits on odd lengths. `LUHN_DOUBLE_FROM_LEFT` looks fine on every 16-digit card and fails only on the 11-digit example: **1** failed check. Test odd and even lengths.
- **Subtract 9 after doubling:** without it (`LUHN_NO_MINUS_9`), `2 × d mod 10` is the same for d and d + 5 (2 × 1 = 2 and 2 × 6 = 12), so changing a 1 to a 6 in a doubled place goes unseen: 1,601 failed checks, mostly "one wrong digit missed".
- **Verhoeff needs both the permutation and the right direction:** the permutation `p` makes the same digit count differently in each place; without it (`VERHOEFF_NO_PERM`) swaps of neighbours slip through (663). Reading from the left (`VERHOEFF_NO_REVERSE`) breaks every published example and the promise checks (3,312).
- **Damm's table order is `T[interim][digit]`:** `T[digit][interim]` (`DAMM_SWAPPED_INDEX`) is a different function and breaks 5724 and the promises (154).
- **ISBN-10's `X`:** mod 11 has 11 possible check values, but there are only 10 digits, so 10 is written `X`, and only in the last place. Rejecting `X` (`ISBN10_NO_X`) rejects about 1 in 11 real books: each such payload fails its round trip and its "exactly one" check (200 failed checks).
- **Two check digits for MOD 97-10:** one wrong digit changes the number by (difference) × 10^k and a neighbour swap by (difference) × 9 × 10^k; 97 is a prime that divides neither 10 nor any difference up to 9, so both always change the remainder; with 97 possible values, a random mistake slips through only about 1 time in 97. The check is always 02–98 (never 00, 01, 99), so `00`, `01`, `99` endings are always wrong.
- **Remainders digit by digit, never a `long`:** a GB IBAN becomes 28 digits; a `long` holds 19. Pushing it into a `long` (`MOD97_LONG_OVERFLOW`) overflows **silently**; since the same broken function computes and checks, random round trips still pass, and only the published IBANs catch it (7 failed checks). Known answers from outside are the only defence against a bug that is consistent with itself.
- **Move the first 4 characters to the end:** the IBAN check digits sit at positions 3–4, but MOD 97-10 wants them last. Forgetting that (`IBAN_NO_REARRANGE`) fails nearly every IBAN (1,995).
- **Normalise only what you promise to ignore:** removing every non-letter (`NORMALIZE_STRIPS_ALL`) turns `4111.1111.1111.1111` and `GB82_WEST_…` into "valid" numbers. The user typed something odd; say so (`BAD_CHAR`). 2 failed checks: only the two demo rows test it, which is a reason to add more.
- **Reasons, not booleans:** a form can say "this number has 11 digits, cards have 12–19" instead of "invalid". The order of the rules is part of the design.

## 7. The full program
```java
import java.io.*;
import java.util.*;

// Day 123: a check-digit validation library. Six schemes behind one interface (Luhn, Verhoeff, Damm, ISBN-10, ISBN-13, MOD 97-10),
// an IBAN check on top of MOD 97-10, an IdValidator that normalises, checks length/characters/prefix and then the check digit,
// an error-detection table, and 10 planted bugs. "java CheckLab FILE" also writes a dump for xcheck.py.
public class CheckLab {
    static String BUG = "";                                       // the planted bug that is switched on ("" = none)
    static boolean bug(String b) { return BUG.equals(b); }

    interface Scheme {                                            // one check-digit algorithm
        String name();
        String checkFor(String payload);                         // the check character(s) to append
        boolean isValid(String full);                            // payload + check: does it pass?
        String alphabet(int pos, int len);                       // allowed symbols at a position (for the error table)
    }
    static final String DIG = "0123456789";

    static final class Luhn implements Scheme {                  // cards: double every 2nd digit from the right, minus 9 if > 9
        public String name() { return "Luhn"; }
        static int sum(String s) {
            int sum = 0, n = s.length();
            for (int i = n - 1, k = 0; i >= 0; i--, k++) {
                int d = s.charAt(i) - '0';
                boolean dbl = bug("LUHN_DOUBLE_FROM_LEFT") ? i % 2 == 0 : k % 2 == 1;
                if (dbl) { d *= 2; if (d > 9 && !bug("LUHN_NO_MINUS_9")) d -= 9; }
                sum += d;
            }
            return sum;
        }
        public String checkFor(String p) { return String.valueOf((10 - sum(p + "0") % 10) % 10); }   // a 0 adds nothing
        public boolean isValid(String f) { return sum(f) % 10 == 0; }
        public String alphabet(int pos, int len) { return DIG; }
    }

    static final class Verhoeff implements Scheme {               // Aadhaar: the dihedral group D5 + a position permutation
        static final int[][] D = {{0,1,2,3,4,5,6,7,8,9},{1,2,3,4,0,6,7,8,9,5},{2,3,4,0,1,7,8,9,5,6},{3,4,0,1,2,8,9,5,6,7},{4,0,1,2,3,9,5,6,7,8},
                                  {5,9,8,7,6,0,4,3,2,1},{6,5,9,8,7,1,0,4,3,2},{7,6,5,9,8,2,1,0,4,3},{8,7,6,5,9,3,2,1,0,4},{9,8,7,6,5,4,3,2,1,0}};
        static final int[] P1 = {1,5,7,6,2,8,3,0,9,4}, INV = {0,4,3,2,1,5,6,7,8,9};
        static final int[][] P = new int[8][10];
        static { for (int x = 0; x < 10; x++) P[0][x] = x; for (int i = 1; i < 8; i++) for (int x = 0; x < 10; x++) P[i][x] = P1[P[i - 1][x]]; }
        public String name() { return "Verhoeff"; }
        static int run(String s, int shift) {                     // shift 1 = leave room for the check digit at k = 0
            int c = 0, n = s.length();
            for (int k = 0; k < n; k++) {
                int d = s.charAt(bug("VERHOEFF_NO_REVERSE") ? k : n - 1 - k) - '0';
                c = D[c][bug("VERHOEFF_NO_PERM") ? d : P[(k + shift) % 8][d]];
            }
            return c;
        }
        public String checkFor(String p) { return String.valueOf(INV[run(p, 1)]); }
        public boolean isValid(String f) { return run(f, 0) == 0; }
        public String alphabet(int pos, int len) { return DIG; }
    }

    static final class Damm implements Scheme {                   // a quasigroup table with 0 on the diagonal
        static final int[][] T = {{0,3,1,7,5,9,8,6,4,2},{7,0,9,2,1,5,4,8,6,3},{4,2,0,6,8,7,1,3,5,9},{1,7,5,0,9,8,3,4,2,6},{6,1,2,3,0,4,5,9,7,8},
                                  {3,6,7,4,2,0,9,5,8,1},{5,8,6,9,7,2,0,1,3,4},{8,9,4,5,3,6,2,0,1,7},{9,4,3,8,6,1,7,2,0,5},{2,5,8,1,4,3,6,7,9,0}};
        public String name() { return "Damm"; }
        static int interim(String s) { int c = 0; for (int i = 0; i < s.length(); i++) { int d = s.charAt(i) - '0'; c = bug("DAMM_SWAPPED_INDEX") ? T[d][c] : T[c][d]; } return c; }
        public String checkFor(String p) { return String.valueOf(interim(p)); }
        public boolean isValid(String f) { return interim(f) == 0; }
        public String alphabet(int pos, int len) { return DIG; }
    }

    static final class Isbn10 implements Scheme {                 // weights 10..1, mod 11, X = 10 only in the last place
        public String name() { return "ISBN-10"; }
        public String checkFor(String p) { int s = 0; for (int i = 0; i < 9; i++) s += (10 - i) * (p.charAt(i) - '0'); int c = (11 - s % 11) % 11; return c == 10 ? "X" : String.valueOf(c); }
        public boolean isValid(String f) {
            if (f.length() != 10) return false;
            int s = 0;
            for (int i = 0; i < 10; i++) {
                char ch = f.charAt(i); int v;
                if (ch >= '0' && ch <= '9') v = ch - '0'; else if (ch == 'X' && i == 9 && !bug("ISBN10_NO_X")) v = 10; else return false;
                s += (10 - i) * v;
            }
            return s % 11 == 0;
        }
        public String alphabet(int pos, int len) { return pos == len - 1 ? DIG + "X" : DIG; }
    }

    static final class Isbn13 implements Scheme {                 // EAN-13: weights 1, 3, 1, 3, ... mod 10
        public String name() { return "ISBN-13"; }
        static int sum(String s) { int t = 0; for (int i = 0; i < s.length(); i++) t += (s.charAt(i) - '0') * ((i % 2 == 0) != bug("ISBN13_WEIGHTS_31") ? 1 : 3); return t; }
        public String checkFor(String p) { return String.valueOf((10 - sum(p) % 10) % 10); }
        public boolean isValid(String f) { return f.length() == 13 && sum(f) % 10 == 0; }
        public String alphabet(int pos, int len) { return DIG; }
    }

    static int mod97(String digits) {                             // the remainder of a long decimal number, one digit at a time
        if (bug("MOD97_LONG_OVERFLOW")) { long v = 0; for (int i = 0; i < digits.length(); i++) v = v * 10 + (digits.charAt(i) - '0'); return (int) Math.floorMod(v, 97L); }
        int r = 0; for (int i = 0; i < digits.length(); i++) r = (r * 10 + (digits.charAt(i) - '0')) % 97; return r;
    }
    static final class Mod97 implements Scheme {                  // ISO 7064 MOD 97-10: two check digits, the whole number mod 97 must be 1
        public String name() { return "MOD 97-10"; }
        public String checkFor(String p) { int c = 98 - mod97(p + "00"); return (c < 10 ? "0" : "") + c; }
        public boolean isValid(String f) { return mod97(f) == 1; }
        public String alphabet(int pos, int len) { return DIG; }
    }
    static String ibanDigits(String iban) {                       // move the first 4 to the end; A = 10 ... Z = 35
        String r = bug("IBAN_NO_REARRANGE") ? iban : iban.substring(4) + iban.substring(0, 4);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.length(); i++) sb.append(Character.digit(r.charAt(i), 36));
        return sb.toString();
    }
    static boolean ibanValid(String iban) { return mod97(ibanDigits(iban)) == 1; }
    static String ibanCheck(String country, String bban) { int c = 98 - mod97(ibanDigits(country + "00" + bban)); return (c < 10 ? "0" : "") + c; }

    // ---------- the validator: normalise, then shape rules, then the check digit ----------
    enum Reason { OK, EMPTY, BAD_CHAR, BAD_LENGTH, BAD_PREFIX, BAD_CHECK }
    record Result(String type, Reason reason, String normalized) { boolean ok() { return reason == Reason.OK; } }
    static final Scheme LUHN = new Luhn(), VERHOEFF = new Verhoeff(), DAMM = new Damm(), ISBN10 = new Isbn10(), ISBN13 = new Isbn13(), MOD97 = new Mod97();
    static String normalize(String raw) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (bug("NORMALIZE_STRIPS_ALL") ? !Character.isLetterOrDigit(c) : (c == ' ' || c == '-')) continue;
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }
    static boolean allDigits(String s, int from, int to) { for (int i = from; i < to; i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false; return true; }
    static Result validate(String type, String raw) {
        String s = normalize(raw);
        if (s.isEmpty()) return new Result(type, Reason.EMPTY, s);
        switch (type) {
            case "CARD" -> { if (!allDigits(s, 0, s.length())) return new Result(type, Reason.BAD_CHAR, s);
                             if (s.length() < 12 || s.length() > 19) return new Result(type, Reason.BAD_LENGTH, s);
                             return new Result(type, LUHN.isValid(s) ? Reason.OK : Reason.BAD_CHECK, s); }
            case "AADHAAR" -> { if (!allDigits(s, 0, s.length())) return new Result(type, Reason.BAD_CHAR, s);
                                if (s.length() != 12) return new Result(type, Reason.BAD_LENGTH, s);
                                if (s.charAt(0) < '2') return new Result(type, Reason.BAD_PREFIX, s);
                                return new Result(type, VERHOEFF.isValid(s) ? Reason.OK : Reason.BAD_CHECK, s); }
            case "ISBN" -> { if (s.length() != 10 && s.length() != 13) return new Result(type, Reason.BAD_LENGTH, s);
                             if (s.length() == 13) { if (!allDigits(s, 0, 13)) return new Result(type, Reason.BAD_CHAR, s);
                                                     if (!s.startsWith("978") && !s.startsWith("979")) return new Result(type, Reason.BAD_PREFIX, s);
                                                     return new Result(type, ISBN13.isValid(s) ? Reason.OK : Reason.BAD_CHECK, s); }
                             if (!allDigits(s, 0, 9) || !allDigits(s, 9, 10) && s.charAt(9) != 'X') return new Result(type, Reason.BAD_CHAR, s);
                             return new Result(type, ISBN10.isValid(s) ? Reason.OK : Reason.BAD_CHECK, s); }
            case "IBAN" -> { if (s.length() < 15 || s.length() > 34) return new Result(type, Reason.BAD_LENGTH, s);
                             for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); boolean ok = i < 2 ? c >= 'A' && c <= 'Z' : i < 4 ? c >= '0' && c <= '9' : (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z');
                                                                    if (!ok) return new Result(type, Reason.BAD_CHAR, s); }
                             return new Result(type, ibanValid(s) ? Reason.OK : Reason.BAD_CHECK, s); }
            default -> throw new IllegalArgumentException("unknown type " + type);
        }
    }

    // ---------- error model ----------
    static final Scheme[] ALL = {LUHN, VERHOEFF, DAMM, ISBN10, ISBN13, MOD97};
    static final int[] PAYLOAD = {15, 11, 11, 9, 12, 18};       // card 16, Aadhaar 12, Damm 12, ISBN 10 and 13, account 20
    static final String[] KINDS = {"single digit wrong", "neighbours swapped (ab->ba)", "twin (aa->bb)", "jump swap (abc->cba)"};
    static String randDigits(Random r, int n) { char[] c = new char[n]; for (int i = 0; i < n; i++) c[i] = (char) ('0' + r.nextInt(10)); return new String(c); }
    static String swap(String s, int i, int j) { char[] c = s.toCharArray(); char t = c[i]; c[i] = c[j]; c[j] = t; return new String(c); }
    static long[][] errorTable(Scheme sc, int plen, int nPayloads, Random r) {   // [kind][0] = errors tried, [kind][1] = missed
        long[][] t = new long[4][2];
        for (int q = 0; q < nPayloads; q++) {
            String p = randDigits(r, plen), w = p + sc.checkFor(p); int n = w.length();
            for (int i = 0; i < n; i++) for (char c : sc.alphabet(i, n).toCharArray()) if (c != w.charAt(i)) {
                t[0][0]++; if (sc.isValid(w.substring(0, i) + c + w.substring(i + 1))) t[0][1]++; }
            for (int i = 0; i + 1 < n; i++) if (w.charAt(i) != w.charAt(i + 1)) { t[1][0]++; if (sc.isValid(swap(w, i, i + 1))) t[1][1]++; }
            for (int i = 0; i + 1 < n; i++) if (w.charAt(i) == w.charAt(i + 1) && w.charAt(i) != 'X') for (char b = '0'; b <= '9'; b++) if (b != w.charAt(i)) {
                t[2][0]++; if (sc.isValid(w.substring(0, i) + b + b + w.substring(i + 2))) t[2][1]++; }
            for (int i = 0; i + 2 < n; i++) if (w.charAt(i) != w.charAt(i + 2)) { t[3][0]++; if (sc.isValid(swap(w, i, i + 2))) t[3][1]++; }
        }
        return t;
    }
    static final int[][] MUST = {{0}, {0, 1}, {0, 1}, {0, 1, 3}, {0}, {0, 1}};   // error kinds each scheme promises to catch every time

    // ---------- checks: returns the number of failed checks ----------
    static final String[][] KAT = {   // scheme index, payload, published check
        {"0", "7992739871", "3"}, {"0", "411111111111111", "1"}, {"1", "236", "3"}, {"1", "12345", "1"}, {"2", "572", "4"},
        {"3", "030640615", "2"}, {"3", "080442957", "X"}, {"4", "978030640615", "7"}, {"5", "794", "44"}};
    static final String[][] DEMO = {   // type, raw input, expected reason
        {"CARD", "4111 1111 1111 1111", "OK"}, {"CARD", "4111-1111-1111-1112", "BAD_CHECK"}, {"CARD", "4111.1111.1111.1111", "BAD_CHAR"}, {"CARD", "79927398713", "BAD_LENGTH"},
        {"CARD", "   ", "EMPTY"}, {"AADHAAR", "2345 6789 0125", "BAD_CHECK"}, {"AADHAAR", "1234 5678 9012", "BAD_PREFIX"}, {"AADHAAR", "@AADHAAR_OK@", "OK"},
        {"ISBN", "0-306-40615-2", "OK"}, {"ISBN", "0-8044-2957-x", "OK"}, {"ISBN", "978-0-306-40615-7", "OK"}, {"ISBN", "977-0-306-40615-7", "BAD_PREFIX"},
        {"ISBN", "0-306-40615-X", "BAD_CHECK"}, {"IBAN", "GB82 WEST 1234 5698 7654 32", "OK"}, {"IBAN", "gb82west12345698765432", "OK"},
        {"IBAN", "DE89 3704 0044 0532 0130 00", "OK"}, {"IBAN", "GB28 WEST 1234 5698 7654 32", "BAD_CHECK"}, {"IBAN", "GB82_WEST_1234_5698_7654_32", "BAD_CHAR"}};
    static String aadhaarOk() { String p = "23456789012"; return p + VERHOEFF.checkFor(p); }
    static long checks(boolean print) {
        long fail = 0;
        for (String[] k : KAT) { Scheme sc = ALL[Integer.parseInt(k[0])]; boolean ok = sc.checkFor(k[1]).equals(k[2]) && sc.isValid(k[1] + k[2]);
            if (!ok) fail++; if (print) System.out.printf("  %-9s %s + %s -> computed %s, valid %b%s%n", sc.name(), k[1], k[2], sc.checkFor(k[1]), sc.isValid(k[1] + k[2]), ok ? "" : "  FAIL"); }
        for (String[] d : DEMO) { String raw = d[1].equals("@AADHAAR_OK@") ? aadhaarOk() : d[1]; Result r = validate(d[0], raw); boolean ok = r.reason().name().equals(d[2]);
            if (!ok) fail++; if (print) System.out.printf("  %-7s %-28s -> %-10s (normalised %s)%s%n", d[0], '"' + raw + '"', r.reason(), r.normalized(), ok ? "" : "  FAIL, expected " + d[2]); }
        Random r = new Random(123);
        for (int s = 0; s < ALL.length; s++) {
            Scheme sc = ALL[s];
            for (int q = 0; q < 1000; q++) {                              // round trip + exactly one check value passes
                String p = randDigits(r, PAYLOAD[s]), c = sc.checkFor(p); if (!sc.isValid(p + c)) fail++;
                int passing = 0;
                if (sc == MOD97) { for (int x = 2; x <= 98; x++) if (sc.isValid(p + (x < 10 ? "0" : "") + x)) passing++; }
                else for (char ch : sc.alphabet(PAYLOAD[s], PAYLOAD[s] + 1).toCharArray()) if (sc.isValid(p + ch)) passing++;
                if (passing != 1) fail++;
            }
            long[][] t = errorTable(sc, PAYLOAD[s], 200, r);
            for (int k : MUST[s]) fail += t[k][1];                       // each missed error of a promised kind is one failed check
        }
        for (int q = 0; q < 2000; q++) {                                  // IBANs: build, then validate, then one wrong character
            String cc = "" + (char) ('A' + r.nextInt(26)) + (char) ('A' + r.nextInt(26)); StringBuilder b = new StringBuilder();
            int len = 11 + r.nextInt(20); for (int i = 0; i < len; i++) b.append(r.nextInt(3) == 0 ? (char) ('A' + r.nextInt(26)) : (char) ('0' + r.nextInt(10)));
            String iban = cc + ibanCheck(cc, b.toString()) + b; if (!ibanValid(iban)) fail++;
            int i = 4 + r.nextInt(len); char old = iban.charAt(i), nw = Character.isDigit(old) ? (char) ('0' + (old - '0' + 1 + r.nextInt(9)) % 10) : (char) ('A' + (old - 'A' + 1 + r.nextInt(25)) % 26);
            if (ibanValid(iban.substring(0, i) + nw + iban.substring(i + 1))) fail++;
        }
        return fail;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. Traces ==");
        String w = "79927398713"; int sum = 0;
        System.out.println("Luhn on " + w + " (k = place from the right; odd places are doubled):");
        for (int i = w.length() - 1, k = 0; i >= 0; i--, k++) { int d = w.charAt(i) - '0', v = k % 2 == 1 ? (2 * d > 9 ? 2 * d - 9 : 2 * d) : d; sum += v;
            System.out.printf("  k=%2d digit %d -> %d%s  running sum %d%n", k, d, v, k % 2 == 1 ? " (doubled" + (2 * d > 9 ? " = " + 2 * d + ", -9)" : ")") : "", sum); }
        System.out.println("  sum " + sum + " % 10 = " + sum % 10 + " -> " + (sum % 10 == 0 ? "valid" : "invalid"));
        System.out.println("Verhoeff check digit for 236 (digits read from the right, place k starts at 1):");
        int c = 0; String p = "236";
        for (int k = 0; k < 3; k++) { int d = p.charAt(2 - k) - '0', pd = Verhoeff.P[(k + 1) % 8][d]; int nc = Verhoeff.D[c][pd];
            System.out.printf("  k=%d digit %d: p[%d][%d] = %d, d[%d][%d] = %d%n", k + 1, d, (k + 1) % 8, d, pd, c, pd, nc); c = nc; }
        System.out.println("  c = " + c + ", check = inv[" + c + "] = " + Verhoeff.INV[c] + " -> 2363; validating 2363 gives c = " + Verhoeff.run("2363", 0));
        System.out.print("Damm on 572: interim 0");
        c = 0; for (char ch : "572".toCharArray()) { c = Damm.T[c][ch - '0']; System.out.print(" -> " + c); }
        System.out.println(" = check digit; 5724 ends at " + Damm.interim("5724"));
        System.out.println("IBAN GB82WEST12345698765432: rearranged WEST12345698765432GB82 -> digits " + ibanDigits("GB82WEST12345698765432") + " (" + ibanDigits("GB82WEST12345698765432").length() + " digits) mod 97 = " + mod97(ibanDigits("GB82WEST12345698765432")));
        System.out.println("  that number needs " + new java.math.BigInteger(ibanDigits("GB82WEST12345698765432")).bitLength() + " bits; a long holds 63, so the digit-by-digit remainder is used");

        System.out.println("\n== 2. Published examples and the validator ==");
        long f = checks(true);
        System.out.println("failed checks (examples, validator, 6 x 1,000 round trips, promised error kinds, 2,000 IBANs): " + f);

        System.out.println("\n== 3. Which errors does each scheme catch? (1,000 random payloads each, every error of each kind) ==");
        System.out.printf("%-10s %4s | %-30s %-30s %-30s %-30s%n", "scheme", "len", KINDS[0], KINDS[1], KINDS[2], KINDS[3]);
        Random r = new Random(2026);
        for (int s = 0; s < ALL.length; s++) {
            long[][] t = errorTable(ALL[s], PAYLOAD[s], 1000, r); StringBuilder sb = new StringBuilder();
            for (int k = 0; k < 4; k++) sb.append(String.format(" %-30s", String.format("%,d missed of %,d (%.3f%%)", t[k][1], t[k][0], 100.0 * (t[k][0] - t[k][1]) / t[k][0])));
            System.out.printf("%-10s %4d |%s%n", ALL[s].name(), PAYLOAD[s] + ALL[s].checkFor(randDigits(new Random(1), PAYLOAD[s])).length(), sb);
        }
        System.out.print("Luhn's missed neighbour swaps by pair:");
        Map<String, Integer> miss = new TreeMap<>();
        for (int a = 0; a < 10; a++) for (int b = 0; b < 10; b++) if (a != b) {
            String pl = "4000000000000" + a + b; String wv = pl + LUHN.checkFor(pl); String sw = swap(wv, 13, 14); if (LUHN.isValid(sw)) miss.merge("" + a + b, 1, Integer::sum); }
        System.out.println(" " + miss.keySet());
        System.out.print("ISBN-13's missed neighbour swaps by pair:");
        miss.clear();
        for (int a = 0; a < 10; a++) for (int b = 0; b < 10; b++) if (a != b) { String pl = "97800000000" + a; String q = pl.substring(0, 10) + a + b; String wv = q + ISBN13.checkFor(q); if (ISBN13.isValid(swap(wv, 10, 11))) miss.merge("" + a + b, 1, Integer::sum); }
        System.out.println(" " + miss.size() + " of 90 ordered pairs, e.g. " + String.join(", ", new ArrayList<>(miss.keySet()).subList(0, 6)));
        System.out.println("Work per validation: Luhn 1 add per digit, Verhoeff 2 table reads per digit, Damm 1, ISBN 1 multiply per digit, IBAN 1 remainder per digit after letters become 2 digits (GB IBAN: 22 characters -> " + ibanDigits("GB82WEST12345698765432").length() + " digits)");

        System.out.println("\n== 4. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"LUHN_DOUBLE_FROM_LEFT", "LUHN_NO_MINUS_9", "VERHOEFF_NO_REVERSE", "VERHOEFF_NO_PERM", "DAMM_SWAPPED_INDEX", "ISBN10_NO_X", "ISBN13_WEIGHTS_31", "MOD97_LONG_OVERFLOW", "IBAN_NO_REARRANGE", "NORMALIZE_STRIPS_ALL"};
        int caught = 0;
        for (String b : bugs) { BUG = b; long n = checks(false); BUG = ""; if (n > 0) caught++; System.out.printf("  %-22s failed checks: %,d%s%n", b, n, n > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length);

        if (args.length > 0) {                                           // dump for xcheck.py
            try (PrintWriter out = new PrintWriter(args[0])) {
                Random d = new Random(77);
                for (int s = 0; s < ALL.length; s++) for (int q = 0; q < 1000; q++) {
                    String pl = randDigits(d, 1 + d.nextInt(PAYLOAD[s] + 6)); if (ALL[s] == ISBN10) pl = randDigits(d, 9); if (ALL[s] == ISBN13) pl = randDigits(d, 12);
                    String full = pl + ALL[s].checkFor(pl); out.println("C " + s + " " + pl + " " + ALL[s].checkFor(pl));
                    int i = d.nextInt(full.length()); String bad = full.substring(0, i) + (char) ('0' + d.nextInt(10)) + full.substring(i + 1);
                    if (d.nextBoolean() && full.length() > 1) { int j = d.nextInt(full.length() - 1); bad = swap(full, j, j + 1); }
                    out.println("V " + s + " " + bad + " " + (ALL[s].isValid(bad) ? 1 : 0));
                }
                for (int q = 0; q < 2000; q++) {
                    String cc = "" + (char) ('A' + d.nextInt(26)) + (char) ('A' + d.nextInt(26)); StringBuilder b = new StringBuilder();
                    int len = 11 + d.nextInt(20); for (int i = 0; i < len; i++) b.append(d.nextInt(3) == 0 ? (char) ('A' + d.nextInt(26)) : (char) ('0' + d.nextInt(10)));
                    String iban = cc + ibanCheck(cc, b.toString()) + b; out.println("I " + iban + " " + (ibanValid(iban) ? 1 : 0));
                    String bad = d.nextBoolean() ? swap(iban, 4 + d.nextInt(len - 1), 5 + d.nextInt(len - 1)) : iban.substring(0, 2) + (char) ('0' + d.nextInt(10)) + iban.substring(3);
                    out.println("I " + bad + " " + (ibanValid(bad) ? 1 : 0));
                }
            }
        }
    }
}
```

Real output (JDK 21):

```text
== 1. Traces ==
Luhn on 79927398713 (k = place from the right; odd places are doubled):
  k= 0 digit 3 -> 3  running sum 3
  k= 1 digit 1 -> 2 (doubled)  running sum 5
  k= 2 digit 7 -> 7  running sum 12
  k= 3 digit 8 -> 7 (doubled = 16, -9)  running sum 19
  k= 4 digit 9 -> 9  running sum 28
  k= 5 digit 3 -> 6 (doubled)  running sum 34
  k= 6 digit 7 -> 7  running sum 41
  k= 7 digit 2 -> 4 (doubled)  running sum 45
  k= 8 digit 9 -> 9  running sum 54
  k= 9 digit 9 -> 9 (doubled = 18, -9)  running sum 63
  k=10 digit 7 -> 7  running sum 70
  sum 70 % 10 = 0 -> valid
Verhoeff check digit for 236 (digits read from the right, place k starts at 1):
  k=1 digit 6: p[1][6] = 3, d[0][3] = 3
  k=2 digit 3: p[2][3] = 3, d[3][3] = 1
  k=3 digit 2: p[3][2] = 1, d[1][1] = 2
  c = 2, check = inv[2] = 3 -> 2363; validating 2363 gives c = 0
Damm on 572: interim 0 -> 9 -> 7 -> 4 = check digit; 5724 ends at 0
IBAN GB82WEST12345698765432: rearranged WEST12345698765432GB82 -> digits 3214282912345698765432161182 (28 digits) mod 97 = 1
  that number needs 92 bits; a long holds 63, so the digit-by-digit remainder is used

== 2. Published examples and the validator ==
  Luhn      7992739871 + 3 -> computed 3, valid true
  Luhn      411111111111111 + 1 -> computed 1, valid true
  Verhoeff  236 + 3 -> computed 3, valid true
  Verhoeff  12345 + 1 -> computed 1, valid true
  Damm      572 + 4 -> computed 4, valid true
  ISBN-10   030640615 + 2 -> computed 2, valid true
  ISBN-10   080442957 + X -> computed X, valid true
  ISBN-13   978030640615 + 7 -> computed 7, valid true
  MOD 97-10 794 + 44 -> computed 44, valid true
  CARD    "4111 1111 1111 1111"        -> OK         (normalised 4111111111111111)
  CARD    "4111-1111-1111-1112"        -> BAD_CHECK  (normalised 4111111111111112)
  CARD    "4111.1111.1111.1111"        -> BAD_CHAR   (normalised 4111.1111.1111.1111)
  CARD    "79927398713"                -> BAD_LENGTH (normalised 79927398713)
  CARD    "   "                        -> EMPTY      (normalised )
  AADHAAR "2345 6789 0125"             -> BAD_CHECK  (normalised 234567890125)
  AADHAAR "1234 5678 9012"             -> BAD_PREFIX (normalised 123456789012)
  AADHAAR "234567890124"               -> OK         (normalised 234567890124)
  ISBN    "0-306-40615-2"              -> OK         (normalised 0306406152)
  ISBN    "0-8044-2957-x"              -> OK         (normalised 080442957X)
  ISBN    "978-0-306-40615-7"          -> OK         (normalised 9780306406157)
  ISBN    "977-0-306-40615-7"          -> BAD_PREFIX (normalised 9770306406157)
  ISBN    "0-306-40615-X"              -> BAD_CHECK  (normalised 030640615X)
  IBAN    "GB82 WEST 1234 5698 7654 32" -> OK         (normalised GB82WEST12345698765432)
  IBAN    "gb82west12345698765432"     -> OK         (normalised GB82WEST12345698765432)
  IBAN    "DE89 3704 0044 0532 0130 00" -> OK         (normalised DE89370400440532013000)
  IBAN    "GB28 WEST 1234 5698 7654 32" -> BAD_CHECK  (normalised GB28WEST12345698765432)
  IBAN    "GB82_WEST_1234_5698_7654_32" -> BAD_CHAR   (normalised GB82_WEST_1234_5698_7654_32)
failed checks (examples, validator, 6 x 1,000 round trips, promised error kinds, 2,000 IBANs): 0

== 3. Which errors does each scheme catch? (1,000 random payloads each, every error of each kind) ==
scheme      len | single digit wrong             neighbours swapped (ab->ba)    twin (aa->bb)                  jump swap (abc->cba)          
Luhn         16 | 0 missed of 144,000 (100.000%) 277 missed of 13,523 (97.952%) 903 missed of 13,293 (93.207%) 12,629 missed of 12,629 (0.000%)
Verhoeff     12 | 0 missed of 108,000 (100.000%) 0 missed of 9,917 (100.000%)   438 missed of 9,747 (95.506%)  533 missed of 8,997 (94.076%) 
Damm         12 | 0 missed of 108,000 (100.000%) 0 missed of 9,886 (100.000%)   900 missed of 10,026 (91.023%) 874 missed of 9,000 (90.289%) 
ISBN-10      10 | 0 missed of 91,000 (100.000%)  0 missed of 8,134 (100.000%)   900 missed of 7,794 (88.453%)  0 missed of 7,246 (100.000%)  
ISBN-13      13 | 0 missed of 117,000 (100.000%) 1,174 missed of 10,775 (89.104%) 1,225 missed of 11,025 (88.889%) 9,922 missed of 9,922 (0.000%)
MOD 97-10    20 | 0 missed of 180,000 (100.000%) 0 missed of 17,094 (100.000%)  0 missed of 17,154 (100.000%)  0 missed of 16,187 (100.000%) 
Luhn's missed neighbour swaps by pair: [09, 90]
ISBN-13's missed neighbour swaps by pair: 10 of 90 ordered pairs, e.g. 05, 16, 27, 38, 49, 50
Work per validation: Luhn 1 add per digit, Verhoeff 2 table reads per digit, Damm 1, ISBN 1 multiply per digit, IBAN 1 remainder per digit after letters become 2 digits (GB IBAN: 22 characters -> 28 digits)

== 4. Planted bugs (each must make a check fail) ==
  LUHN_DOUBLE_FROM_LEFT  failed checks: 1
  LUHN_NO_MINUS_9        failed checks: 1,601
  VERHOEFF_NO_REVERSE    failed checks: 3,312
  VERHOEFF_NO_PERM       failed checks: 663
  DAMM_SWAPPED_INDEX     failed checks: 154
  ISBN10_NO_X            failed checks: 200
  ISBN13_WEIGHTS_31      failed checks: 2,962
  MOD97_LONG_OVERFLOW    failed checks: 7
  IBAN_NO_REARRANGE      failed checks: 1,995
  NORMALIZE_STRIPS_ALL   failed checks: 2
caught 10 of 10
```

**The independent Python check** (run on the dump of 16,000 cases):

```python
# Independent check for Day 123: recompute every dumped check digit and verdict with different methods (Python 3, no shared tables except Damm's)
import sys
def luhn_ok(s):                       # double from the right by building the string of doubled digits, then add all its digits
    t = ''.join(str(int(c) * 2) if k % 2 else c for k, c in enumerate(reversed(s)))
    return sum(map(int, t)) % 10 == 0
def luhn_check(p): return next(str(c) for c in range(10) if luhn_ok(p + str(c)))
def d5(j, k):                         # the dihedral group D5 by formula: 0-4 rotations, 5-9 reflections
    if j < 5 and k < 5: return (j + k) % 5
    if j < 5: return 5 + (j + k) % 5
    if k < 5: return 5 + (j - k) % 5
    return (j - k) % 5
P1 = [1, 5, 7, 6, 2, 8, 3, 0, 9, 4]
def perm(i, x):
    for _ in range(i % 8): x = P1[x]
    return x
def verhoeff_ok(s):
    c = 0
    for k, ch in enumerate(reversed(s)): c = d5(c, perm(k, int(ch)))
    return c == 0
def verhoeff_check(p): return next(str(c) for c in range(10) if verhoeff_ok(p + str(c)))   # search, not the inverse table
T = [[0,3,1,7,5,9,8,6,4,2],[7,0,9,2,1,5,4,8,6,3],[4,2,0,6,8,7,1,3,5,9],[1,7,5,0,9,8,3,4,2,6],[6,1,2,3,0,4,5,9,7,8],
     [3,6,7,4,2,0,9,5,8,1],[5,8,6,9,7,2,0,1,3,4],[8,9,4,5,3,6,2,0,1,7],[9,4,3,8,6,1,7,2,0,5],[2,5,8,1,4,3,6,7,9,0]]
assert all(T[i][i] == 0 for i in range(10)) and all(sorted(r) == list(range(10)) for r in T) and all(sorted(c) == list(range(10)) for c in zip(*T))
assert all(T[T[c][x]][y] != T[T[c][y]][x] for c in range(10) for x in range(10) for y in range(10) if x != y)   # weak total anti-symmetry
def damm_ok(s):
    c = 0
    for ch in s: c = T[c][int(ch)]
    return c == 0
def damm_check(p): return next(str(c) for c in range(10) if damm_ok(p + str(c)))
def isbn10_ok(s):
    if len(s) != 10 or not s[:9].isdigit() or not (s[9].isdigit() or s[9] == 'X'): return False
    v = [int(c) for c in s[:9]] + [10 if s[9] == 'X' else int(s[9])]
    return sum((i + 1) * x for i, x in enumerate(v)) % 11 == 0      # weights 1..10: the same test, a different sum
def isbn10_check(p): return next(c for c in '0123456789X' if isbn10_ok(p + c))
def isbn13_ok(s): return len(s) == 13 and sum(int(c) * (3 if i % 2 else 1) for i, c in enumerate(s)) % 10 == 0
def isbn13_check(p): return next(str(c) for c in range(10) if isbn13_ok(p + str(c)))
def mod97_ok(s): return int(s) % 97 == 1                              # Python's big integers: no digit-by-digit remainder
def mod97_check(p): return '%02d' % (98 - int(p) * 100 % 97)
def iban_ok(s):
    r = s[4:] + s[:4]
    return int(''.join(str(int(c, 36)) for c in r)) % 97 == 1
F = [(luhn_check, luhn_ok), (verhoeff_check, verhoeff_ok), (damm_check, damm_ok), (isbn10_check, isbn10_ok), (isbn13_check, isbn13_ok), (mod97_check, mod97_ok)]
n = bad = 0; per = [0] * 7
for line in open(sys.argv[1]):
    t = line.split(); n += 1
    if t[0] == 'C': ok = F[int(t[1])][0](t[2]) == t[3]; i = int(t[1])
    elif t[0] == 'V': ok = F[int(t[1])][1](t[2]) == (t[3] == '1'); i = int(t[1])
    else: ok = iban_ok(t[1]) == (t[2] == '1'); i = 6
    if not ok:
        bad += 1; per[i] += 1
        if bad < 4: print('DIFFER', line.strip())
print(f'{n:,} dumped cases (6 schemes x 1,000 check digits + 1,000 verdicts, 4,000 IBAN verdicts) re-checked: {bad} differ', per)
print('Damm table: zero diagonal, Latin square, weakly totally anti-symmetric: all asserted')
```

Real output:

```text
16,000 dumped cases (6 schemes x 1,000 check digits + 1,000 verdicts, 4,000 IBAN verdicts) re-checked: 0 differ [0, 0, 0, 0, 0, 0, 0]
Damm table: zero diagonal, Latin square, weakly totally anti-symmetric: all asserted
```

## 8. How the built-in pieces work inside
- **`c - '0'`:** a `char` is a 16-bit number (UTF-16). The ASCII digits '0'–'9' are 48–57, so `'7' - '0'` = 7. It is only correct **after** checking the character is in '0'–'9'.
- **`Character.isDigit` and `Character.digit` accept much more than ASCII:** they follow Unicode, so the Arabic-Indic `٣` (U+0663) is a digit with value 3, and `Integer.parseInt("٣٤")` is 34. If a validator checks with `isDigit` but computes with `c - '0'`, `٣` counts as 1,587. Checked below.
- **`Character.digit(c, 36)`:** gives 0–9 for digits and 10–35 for letters A–Z in **either case**, −1 otherwise. That is exactly IBAN's letter rule, but it also accepts the full-width `Ａ` (U+FF21), so check ASCII first (the lab does).
- **`Character.toUpperCase(char)` vs `String.toUpperCase()`:** the `String` version can change the length (`ß` becomes `SS`); the `char` version can't. For IDs, upper-casing one ASCII character at a time is safe.
- **`StringBuilder`:** the normaliser appends into one growing array (Backend Day 93): O(n) for the whole string.
- **`Math.floorMod` and `%`:** for non-negative numbers they agree; all sums here are non-negative, so `%` is fine. `floorMod` only matters in the overflow bug, where the long has become negative.
- **`BigInteger.mod`** would also work for IBANs (Backend Day 94), but it allocates and is slower; the digit-by-digit remainder needs one `int` because `r × 10 + 9 < 970` fits easily.
- **`record Result`:** Java writes `equals`, `hashCode` and `toString` for it (`Result[type=..., reason=..., normalized=...]`, seen in Section 5).

```java
// Day 123: the built-in methods the validator leans on, and their traps (printed as numbers so the output is plain ASCII)
public class BuiltIns {
    public static void main(String[] a) {
        System.out.println("Character.digit('A', 36) = " + Character.digit('A', 36) + ", ('z', 36) = " + Character.digit('z', 36) + ", ('#', 36) = " + Character.digit('#', 36));
        System.out.println("Arabic-Indic three U+0663: isDigit = " + Character.isDigit('\u0663') + ", digit(.., 10) = " + Character.digit('\u0663', 10)
                + ", Integer.parseInt(U+0663 U+0664) = " + Integer.parseInt("\u0663\u0664"));
        System.out.println("Full-width A U+FF21: digit(.., 36) = " + Character.digit('\uFF21', 36) + ", isLetterOrDigit = " + Character.isLetterOrDigit('\uFF21'));
        System.out.println("'7' - '0' = " + ('7' - '0') + ", but U+0663 - '0' = " + ('\u0663' - '0'));
        System.out.println("Long.MAX_VALUE has " + Long.toString(Long.MAX_VALUE).length() + " digits; a GB IBAN as digits has 28");
        System.out.println("BigInteger(\"3214282912345698765432161182\").mod(97) = " + new java.math.BigInteger("3214282912345698765432161182").mod(java.math.BigInteger.valueOf(97)));
        long v = 0; for (char c : "3214282912345698765432161182".toCharArray()) v = v * 10 + (c - '0');
        System.out.println("the same digits pushed into a long (silent overflow): " + v + ", floorMod 97 = " + Math.floorMod(v, 97L));
        System.out.println("upper case of sharp s U+00DF as a String has length " + "\u00DF".toUpperCase().length() + "; Character.toUpperCase keeps it: " + (int) Character.toUpperCase('\u00DF'));
    }
}
```

Real output (JDK 21):

```text
Character.digit('A', 36) = 10, ('z', 36) = 35, ('#', 36) = -1
Arabic-Indic three U+0663: isDigit = true, digit(.., 10) = 3, Integer.parseInt(U+0663 U+0664) = 34
Full-width A U+FF21: digit(.., 36) = 10, isLetterOrDigit = true
'7' - '0' = 7, but U+0663 - '0' = 1587
Long.MAX_VALUE has 19 digits; a GB IBAN as digits has 28
BigInteger("3214282912345698765432161182").mod(97) = 1
the same digits pushed into a long (silent overflow): -3183685907628686434, floorMod 97 = 87
upper case of sharp s U+00DF as a String has length 2; Character.toUpperCase keeps it: 223
```

## 9. Dry run
**Luhn on 79927398713** (from the lab's trace): from the right, places 0–10. Doubled places 1, 3, 5, 7, 9 hold 1, 8, 3, 2, 9 → 2, 16 − 9 = 7, 6, 4, 18 − 9 = 9. Others: 3, 7, 9, 7, 9, 7. Total 28 + 42 = **70**, ends in 0 → **valid**.

**Verhoeff check digit for 236:** read 6, 3, 2 at places 1, 2, 3.
1. Place 1, digit 6: `p[1][6]` = 3; `c = d[0][3]` = 3.
2. Place 2, digit 3: `p[2][3]` = 3; `c = d[3][3]` = 1.
3. Place 3, digit 2: `p[3][2]` = 1; `c = d[1][1]` = 2.
4. Check = `inv[2]` = **3** → 2363. Validating 2363 from place 0 ends at c = 0.

**Damm on 572:** `T[0][5]` = 9, `T[9][7]` = 7, `T[7][2]` = **4** → 5724; then `T[4][4]` = 0, valid.

**IBAN GB82 WEST 1234 5698 7654 32:**
1. Normalise: GB82WEST12345698765432 (22 characters, length 15–34 OK, shape OK).
2. Rearrange: WEST12345698765432**GB82**.
3. Letters: W = 32, E = 14, S = 28, T = 29, G = 16, B = 11 → 3214282912345698765432161182 (28 digits).
4. Remainder digit by digit: … = **1** → valid. Change 82 to 28: remainder ≠ 1 → `BAD_CHECK`.

**Why Luhn misses 09 ↔ 90:** in "…09…" one of the two is doubled. 0 doubled is 0 and 9 doubled is 18 − 9 = 9, so the pair adds to 9 either way. For any other pair the totals differ.

## 10. Sizes and speed, measured
**What each scheme catches** (1,000 random payloads per scheme, **every** error of each kind; lengths: card 16, Aadhaar-like 12, ISBN 10 and 13, account 20):

| Scheme | One wrong digit | Neighbours swapped | Twin (aa → bb) | Jump swap (abc → cba) |
|---|---|---|---|---|
| Luhn | 100% | 97.952% (277 of 13,523 missed: only 09 ↔ 90) | 93.207% | **0%** |
| Verhoeff | 100% | **100%** | 95.506% | 94.076% |
| Damm | 100% | **100%** | 91.023% | 90.289% |
| ISBN-10 (mod 11) | 100% | **100%** | 88.453% | **100%** |
| ISBN-13 (1, 3) | 100% | 89.104% (pairs 5 apart: 05, 16, 27, …) | 88.889% | **0%** |
| MOD 97-10 | 100% | **100%** | **100%** | **100%** |

What the numbers say:
- **Every** scheme catches every single wrong digit (that is the minimum).
- **Luhn** misses only 2 of the 90 ordered neighbour pairs (09 and 90), but **every** jump swap: places two apart are both doubled or both not, so swapping them changes nothing. Same for ISBN-13 (both weight 1 or both weight 3).
- **ISBN-13** misses neighbours whose difference is 5 (10 of 90 ordered pairs): the swap changes the sum by 2 × (a − b), and 2 × 5 = 10 ≡ 0 mod 10.
- **ISBN-10** catches every swap of any two digits (11 is prime and every weight is different), but misses **all** twins at positions 5–6: their weights 6 + 5 = 11 ≡ 0.
- **Verhoeff and Damm** catch every neighbour swap with **one** digit, which mod 10 weighted sums can't. That is why Aadhaar uses Verhoeff (from memory).
- **MOD 97-10** missed nothing in 230,435 errors: two digits buy a 1-in-97 chance for random garbage, and certainty for these four kinds.

**Work per check:** Luhn 1 addition per digit; Verhoeff 2 table reads; Damm 1; ISBN 1 multiply; IBAN 1 remainder per digit after letters become 2 digits (22 characters → 28 digits). All O(n), O(1) extra memory except the IBAN digit string, which could be avoided by feeding the remainder one character at a time.

## 11. Extensibility: likely follow-ups
- **A new ID type** (PAN, GSTIN, IMEI, vehicle VIN, from memory: GSTIN has a mod-36 check character, IMEI uses Luhn): a new `Scheme` if the algorithm is new, plus a shape rule. A registry `Map<String, Validator>` instead of the `switch` once there are more than a handful.
- **Letters as symbols:** ISO 7064 also has MOD 37-2 and MOD 1271-36 for alphanumeric codes (from memory); the same interface fits.
- **Showing the user where the mistake is:** a check digit can't say which digit is wrong. For a form, show the number grouped (4-4-4-4) so the user can compare.
- **Card brand detection:** the first digits (the IIN/BIN range) tell Visa (4…), Mastercard (51–55, 2221–2720) and so on (from memory); a separate rule, not part of the check digit.
- **Generating test data:** `checkFor` makes valid-looking numbers for tests, e.g. 4111 1111 1111 1111; never real customer numbers.

## 12. Common mistakes
1. **Doubling from the left** in Luhn: right on 16 digits, wrong on 15 or 19.
2. **Forgetting −9** (or using `2d mod 10`): one wrong digit can slip through.
3. **Parsing the whole IBAN as a `long`**: 28+ digits overflow silently. Use digit-by-digit remainders or `BigInteger`.
4. **Forgetting to move the country and check digits to the end** in IBAN.
5. **Allowing `X` anywhere** in an ISBN-10, or not allowing it at the end.
6. **Using `Character.isDigit`** and then `c - '0'`: non-ASCII digits pass the check and break the arithmetic.
7. **Stripping every odd character** while normalising: the user's typo becomes "valid".
8. **Treating a valid check digit as proof:** anyone can compute one; it says "probably typed correctly", not "exists" or "belongs to this person".
9. **Testing only with your own round trips:** a bug in the shared helper passes every round trip; you need published examples (the lab's `MOD97_LONG_OVERFLOW`).
10. **Storing IDs as numbers** (`long`): leading zeros vanish (ISBN 0-306-…), and `X` can't be stored. Keep them as strings.

## 13. Every-corner checklist
- Empty or all-space input → `EMPTY`, not an exception.
- Spaces and hyphens anywhere, lower-case `x` and IBAN letters → normalised.
- Dots, underscores, non-ASCII digits, full-width letters → `BAD_CHAR`.
- Odd and even lengths for Luhn (11, 15, 16, 19).
- ISBN-10 ending in `X`; `X` anywhere else → `BAD_CHAR`.
- ISBN-13 not starting 978/979 → `BAD_PREFIX`.
- Aadhaar starting with 0 or 1 → `BAD_PREFIX`.
- MOD 97-10 check digits 02–98; endings 00, 01, 99 never valid.
- IBAN longer than 18 digits after conversion → no `long`.
- Exactly one check value passes per payload (round trip + uniqueness).
- Known answers from outside the code.

## 14. Interview questions with answers
1. **How does the Luhn check work?** From the right, double every second digit, subtract 9 if over 9, add all; valid if the total ends in 0. It catches every single wrong digit and every neighbour swap except 09 ↔ 90.
2. **Why subtract 9?** It is the sum of the two digits of the double (16 → 7), and it keeps the doubled values 0, 2, 4, 6, 8, 1, 3, 5, 7, 9 all different, so one wrong digit always changes the total.
3. **Why double from the right?** The check digit is on the right, and numbers have different lengths; anchoring at the right means the same digits are doubled whatever the length.
4. **Why does Aadhaar use Verhoeff?** It catches every single error and **every** neighbour swap with one digit; Luhn misses 09 ↔ 90. Verhoeff gets this from a non-commutative group plus a position permutation (from memory for the Aadhaar part).
5. **What is Damm's advantage over Verhoeff?** One table instead of three, no permutation, digits read left to right, same guarantees for single errors and neighbour swaps.
6. **How is an IBAN checked?** Move the first 4 characters to the end, letters to 10–35, the whole number mod 97 must be 1; compute the remainder digit by digit.
7. **Why are IBAN check digits never 00 or 01?** They are 98 − r for r in 0–96, so 02–98.
8. **Why does ISBN-10 need `X`?** Mod 11 has 11 possible check values; the 11th is written X.
9. **Is a valid card number a real card?** No. The check digit only catches typing mistakes; existence and ownership need the issuer (a payment authorisation).
10. **How do you test a validator?** Published examples, round trips with uniqueness, measured error-detection promises, an independent implementation, and planted bugs; include odd lengths and odd characters.

## 15. Scenario-based questions
1. **"Customers type card numbers with spaces and our form rejects them."** Normalise spaces and hyphens before checking; reject only characters you don't understand, with a clear reason.
2. **"A KYC form must catch Aadhaar typos before calling the UIDAI API."** Verhoeff + 12 digits + first digit 2–9 locally; the API still decides if it exists. Saves calls and gives instant feedback.
3. **"A partner's system says valid IBANs fail on our side for some countries only."** Long IBANs: probably a `long` overflow or a 32-bit remainder bug; test with each country's published example.
4. **"We generate invoice numbers; how do we catch typos when people phone them in?"** Add a check digit: Damm or Verhoeff for one digit (catches neighbour swaps), MOD 97-10 for two digits if you can afford them.
5. **"Someone used valid-looking card numbers to create free trials."** A check digit isn't security; anyone can generate one. Verify with a small authorisation or a payment token.

## 16. Quick revision
- Check digit = typo detector, not proof of existence.
- Luhn: double every 2nd from the right, −9, total mod 10 = 0; misses 09 ↔ 90 and every jump swap.
- Verhoeff: D5 table + permutation `p[k mod 8]`, from the right, `inv` for the check; catches every single error and neighbour swap.
- Damm: one table, `c = T[c][d]` from the left, valid when c = 0.
- ISBN-10: weights 10..1 mod 11, X = 10 last; ISBN-13: weights 1, 3 mod 10 (misses swaps 5 apart).
- MOD 97-10: 98 − (payload × 100 mod 97), valid when mod 97 = 1; IBAN moves 4 characters to the end, A = 10; digit-by-digit remainder, never a `long`.
- Validator: normalise only spaces and hyphens → chars → length → prefix → check; return a reason.
