# Day 124: Design a Fuzzy Name-Matching Library for KYC and Duplicate Checks: a Normaliser, Soundex, Jaro-Winkler and Initials (the bank says "S. VIGNESH", the PAN card says "VIGNESH SAKTHIRAJAN", the app form says "Mr. Vignesh S": are they the same person? Exact string comparison says no to all three; design a library that **normalises** names, scores them **token by token** with **Jaro-Winkler**, understands **initials** and **reordered** names, finds the best pairing of tokens, decides **MATCH / REVIEW / NO_MATCH**, and uses **Soundex** to avoid comparing against every record; then measure what it gets right and wrong on 1,400 queries)

**Goal:**
- Build the pieces: a **normaliser** (case, accents, dots, honorifics), **American Soundex** (a 4-character "sounds like" code), **Jaro** and **Jaro-Winkler** (similarity between 0 and 1 that forgives typos and rewards a shared start), a **token score** that knows that `S` can stand for `SAKTHIRAJAN`, the **best assignment** of tokens (a small bitmask DP), and a **decision** with a "weakest link" rule.
- Get every corner right: names in a different order, a missing middle name, a surname split in two (`SAKTHI RAJAN`), honorifics (`Mr.`, `Smt`), accents (`René`), the Turkish upper-case `İ`, Tamil script, empty names, and two **different** people with almost the same name.
- Know the limits: measure how many queries of each kind are matched, sent to a person, or missed, how many **other** people still look like a MATCH, and how much work Soundex **blocking** saves and what it loses.
- Ready for: "How would you match customer names across systems?", "What is Jaro-Winkler and why not edit distance?", "How does Soundex work?", "How do you avoid comparing a name with every record?", "What threshold would you choose and why?", "How do you handle initials and name order?".

**Run:** `javac NameLab.java && java NameLab` on JDK 21 (about 4 s: traces, the published examples and checks, the synthetic register, then 10 planted bugs). `java NameLab FILE` also writes the dump for `xcheck.py`. `java BuiltIns.java` shows the built-in traps in Section 8; `NameTimed` (Section 10) times the pieces.

**How this was verified, honestly:**
- `NameLab` ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. It printed the same output on 6 runs (md5 `5713e69c`), and the pasted output is a 7th.
- **Checks inside the lab:**
  - **Published examples:** 12 Soundex codes (Robert and Rupert R163, Rubin R150, Ashcraft and Ashcroft A261, Tymczak T522, Pfister P236, Honeyman H555, Lee L000, Gutierrez G362, Jackson J250, Washington W252) and 3 Jaro / Jaro-Winkler pairs (MARTHA/MARHTA 0.944 and 0.961, DWAYNE/DUANE 0.822 and 0.840, DIXON/DICKSONX 0.767 and 0.813). These are well-known textbook examples I remembered; all of them come out right, which is strong evidence the rules are the standard ones.
  - **The normaliser:** 12 inputs with the expected tokens; **name pairs:** 14 pairs with the expected decision (one of them a **known wrong** MATCH, kept to show the limit).
  - **Properties and a slow truth:** on 2,000 random string pairs, Jaro and Jaro-Winkler must stay in 0..1, Jaro-Winkler ≥ Jaro, Jaro(s, s) = 1, and both must equal a second, slower version written separately from the definition. **0 failed.**
  - **The assignment:** on 1,000 random score tables, the bitmask DP must equal a brute force that tries every pairing. **0 differ.**
  - **10 planted bugs** must each make a check fail; all 10 did.
- **Checked by a separate program:** `xcheck.py` (Python 3) recomputes 10,099 dumped cases with its own code: Soundex by **passes** (delete H/W, code, merge runs with `itertools.groupby`, drop vowels) instead of one loop, Jaro with index **sets and lists**, the best assignment by trying **every permutation** (`itertools.permutations`) instead of a DP, and the normaliser with regular expressions and `unicodedata`. **0 differ** (one score differs only in the last bits, because the sums are added in a different order). As a test of the test, I changed 100 values in a copy of the dump (50 Soundex codes, 50 decisions): it reported exactly 100.
- **From memory, not checked on the box:** the history (Soundex patented in 1918 by Russell and Odell, used for the US census; Jaro 1989 at the US Census Bureau, Winkler's prefix boost 1990), Winkler's 0.7 boost threshold and the 0.1 scale with at most 4 prefix letters as the "standard" choice, how Indian KYC and banks compare names (penny-drop name match scores, PAN vs bank name), and that Soundex was designed for English surnames.
- **What I changed after a run, disclosed:**
  - **My first decision rule was far too generous:** the first version took 0.08 off per unpaired token, had no "weakest link" rule and always used the score of the joined-up name. On the register, **150 of 200 "other person" queries came out MATCH** (for example `KARTHIK RAJENDRAN` vs `KARTHIK PANDIAN`, and every name that was a register name minus its middle name). I raised the penalty to 0.12, added the rule that every token of the shorter name needs a partner scoring at least 0.88, and use the joined name only when it scores at least 0.95. Now **16 of 200** come out MATCH; Section 10 shows them and Section 6 says why some remain. The pasted output is from after the change, and two expected decisions in the pair table changed with it (`R Kumar` / `S Kumar` from REVIEW to NO_MATCH, `Vignesh` / `Vignesh Sakthirajan` from MATCH to REVIEW).
  - **A wrong word in my own text:** Section 8's Tamil line first said the "vowel signs" are marks; the name `வசந்த்` has no vowel signs, only two viramas (`்`). Corrected.
  - **Honest weak spots:** `SOUNDEX_FIRST_NOT_COUNTED` and `INITIAL_MATCHES_ANY` are caught by **1** check each (Pfister; R Kumar / S Kumar), and `SOUNDEX_HW_SEPARATES` by 2. Each is caught only because I chose those examples; a test suite should hold several per rule. Sections 6 and 12 explain each.

**What you'll be able to do after this:**
- Compute Soundex, Jaro and Jaro-Winkler by hand.
- Design a name matcher with a normaliser, token scores, an assignment and a decision with thresholds, and say what each threshold costs.
- Test it with published examples, a slow truth, a brute force, an independent implementation and planted bugs, and measure it on realistic variations.

---

## 1. Words you need today
- **Name matching (fuzzy matching):** deciding whether two differently written names belong to the same person. "Fuzzy" means "close enough", not "exactly equal". Like a teacher recognising "Vicky" and "Vignesh S." on two answer sheets as the same student.
- **KYC (Know Your Customer):** the checks a bank or wallet must do to confirm who a customer is; comparing the name on the PAN card, the bank account and the form is one of them.
- **Deduplication (dedup):** finding records in one register that are the same person entered twice.
- **Normalise:** turn every way of writing a name into one canonical form before comparing (upper case, no dots, no accents, no `Mr.`).
- **Token:** one word of a name after normalising (`VIGNESH`, `S`).
- **Initial:** a one-letter token that stands for a longer name (`S` for `SAKTHIRAJAN`).
- **Honorific:** a title before a name (`Mr`, `Mrs`, `Dr`, `Shri`, `Smt`, `Kum`).
- **Phonetic code:** a short code for how a word **sounds**, so that spellings that sound alike get the same code.
- **Soundex:** the classic phonetic code: the first letter plus three digits (`ROBERT` → `R163`).
- **Jaro similarity:** a number from 0 (nothing in common) to 1 (equal) built from how many characters match (near the same position) and how many of those are in a different order.
- **Jaro-Winkler:** Jaro plus a bonus for a shared start (up to 4 letters), because people make fewer mistakes at the start of a name.
- **Match window:** how far apart two equal characters may be and still count as a match: `max(|a|, |b|) / 2 − 1`.
- **Transposition:** a matched character that appears in a different order in the other string (`TH` vs `HT`); Jaro counts half of the out-of-order matches.
- **Edit distance (Levenshtein):** the smallest number of single-character insertions, deletions and changes that turn one string into the other (java-dsa Day 29). Today we use Jaro-Winkler instead; Section 6 says why.
- **Assignment problem:** pairing tokens of one name with tokens of the other so that the total score is largest, each token used at most once.
- **Bitmask DP:** dynamic programming where the state is a set stored as the bits of an integer (bit j = token j already used).
- **Blocking:** comparing a query only with records that share a cheap key (here a Soundex code), instead of with every record.
- **Precision / recall:** of the pairs you called MATCH, how many were right (precision); of the true pairs, how many you found (recall).
- **False match / false non-match:** saying "same person" for two different people / "different" for the same person. In KYC a false match is the dangerous one.
- **Threshold:** the score at which the decision changes (MATCH at 0.90, REVIEW at 0.78 here).
- **REVIEW:** "a person must look": the honest answer when the machine isn't sure.

## 2. Requirements
**Functional:**
1. `normalize(raw)` returns the tokens: upper case (`Locale.ROOT`), accents removed, only A–Z kept, `.`, `,`, `-`, tab and space separate tokens, other characters (apostrophes, digits, other scripts) are dropped, honorifics are removed.
2. `soundex(word)`, `jaro(a, b)`, `jw(a, b)` work on A–Z strings.
3. `match(a, b)` returns a `Verdict`: score, the weakest token partner, whether the joined-up name decided it, and `MATCH`, `REVIEW` or `NO_MATCH`.
4. Initials: `S` vs `S` scores 1.0, `S` vs `SAKTHIRAJAN` scores 0.9, `S` vs `KUMAR` scores 0.
5. Order doesn't matter (`SAKTHIRAJAN VIGNESH` = `VIGNESH SAKTHIRAJAN`); a split or joined surname still matches (`SAKTHI RAJAN`).
6. A register search returns the best record, and sends the answer to REVIEW if another, **different** name is also a MATCH within 0.02 (ambiguous).

**Non-functional:**
- **Deterministic:** the same inputs always give the same decision (no locale or hash order dependence).
- **Fast enough for a register:** about 2 µs per full comparison (measured, Section 10); blocking cuts the comparisons to a few per cent.
- **Explainable:** the verdict carries the numbers, so a reviewer can see **why**.
- **Safe default:** when unsure, REVIEW, never MATCH.

**Out of scope:** names in Tamil or other scripts (they would need transliteration first; Section 11), dates of birth and other fields that real KYC combines with the name, and machine-learned scores.

## 3. Entities and responsibilities
| Piece | Job |
|---|---|
| `normalize` | raw text → list of A–Z tokens |
| `soundex`, `code` | the phonetic key for blocking |
| `jaro`, `jw`, `window` | string similarity |
| `tokenScore` | one token against one token (initials, else Jaro-Winkler) |
| `bestAssignment` | best total over token pairings (bitmask DP) |
| `match` → `Verdict` (record) | score, weakest partner, joined-up check, decision |
| `Decision` (enum) | `MATCH`, `REVIEW`, `NO_MATCH` |
| register search (in `main`) | best record, ambiguity rule, Soundex blocks |
| `jaroSlow`, `jwSlow`, `bruteAssignment` | slow truths for the tests |

Each piece is a pure function, so each can be tested on its own and swapped: Soundex could become Metaphone, Jaro-Winkler could become an edit distance, without touching the others (the **Strategy** idea from Day 123, here as plain functions).

## 4. The flow
**Soundex of one word:**
1. Keep the first letter. Remember its code (B F P V = 1; C G J K Q S X Z = 2; D T = 3; L = 4; M N = 5; R = 6; vowels A E I O U Y = 0; H and W have no code).
2. For each next letter: H or W → skip it, and **don't** reset the remembered code. A vowel → remember 0 (so a repeated code after a vowel is written again). A consonant → write its digit only if it differs from the remembered code; remember it.
3. Stop at 4 characters; pad with `0`.

**Jaro of a and b:**
1. Window w = max(0, max(|a|, |b|) / 2 − 1) (integer division).
2. For each character of a from the left, take the **first** unused equal character of b within w places; count matches m.
3. Read the matched characters of a in order and those of b in order; count positions where they differ; t = that count / 2.
4. Jaro = (m/|a| + m/|b| + (m − t)/m) / 3 (0 if m = 0).
5. **Jaro-Winkler:** if Jaro ≥ 0.7, add l × 0.1 × (1 − Jaro), l = common prefix length, at most 4.

**Matching two names:**
1. Normalise both; if either is empty → NO_MATCH.
2. Score every token pair (`tokenScore`).
3. Best assignment total (DP) / the smaller token count × (1 − 0.12 × unpaired tokens) = the token score.
4. Weakest = the lowest "best partner" score over the tokens of the shorter name.
5. If the joined-up names (`VIGNESHSAKTHIRAJAN`) score ≥ 0.95 with Jaro-Winkler and beat the token score → MATCH.
6. Else MATCH if token score ≥ 0.90 **and** weakest ≥ 0.88; REVIEW if ≥ 0.78; else NO_MATCH.

**Searching a register:** score the query against every record (or only the Soundex block), keep the best; if the best is a MATCH and another different name is a MATCH within 0.02 → REVIEW (ambiguous).

## 5. APIs
```java
NameLab.normalize("Mr. Vignesh  S.");                      // [VIGNESH, S]
NameLab.soundex("SAKTHIRAJAN");                             // "S236"
NameLab.jw("MARTHA", "MARHTA");                             // 0.9611...
NameLab.compare("Vignesh S", "Vignesh Sakthirajan");        // Verdict[score=0.95, weakest=0.9, joinedUsed=false, decision=MATCH]
NameLab.compare("R Kumar", "S Kumar").decision();           // NO_MATCH
```

## 6. The key design decisions
- **Normalise first, and only into A–Z:** all comparisons then work on 26 letters. NFD splits `é` into `e` + an accent mark, and dropping the mark keeps `RENE` (without NFD the `É` is lost and `REN` is left). Upper-case with `Locale.ROOT`: on a Turkish-locale server `"vijay".toUpperCase()` gives `VİJAY` with a dotted `İ`, which the A–Z filter would drop (Section 8).
- **Drop honorifics after splitting:** `MRS` must disappear as a whole token, not as letters inside `MRINALINI` (the normaliser table tests both). Keeping them (`NORM_KEEPS_HONORIFIC`) breaks 7 checks: `Mr. Anand` vs `Anand` becomes a two-token name against one.
- **Jaro-Winkler, not edit distance, for names:** names are short, and what matters is "how much is shared, and is the start right". An edit distance of 2 is small for `SUBRAMANIAN` and huge for `RAM`; Jaro is already a 0..1 ratio, and the prefix bonus rewards the typical case where the start is right. Edit distance is still the better choice for long free text.
- **The window has `− 1`:** without it (`JARO_WINDOW_NO_MINUS1`), characters further apart count as matches and scores rise (336 failed checks, all against the slow truth). The published examples don't catch it on their own, which is why the slow truth exists.
- **Half the transpositions:** each swapped pair shows up as **two** out-of-order positions, so t = count / 2. Forgetting the half (`JARO_TRANS_NOT_HALVED`) breaks MARTHA (0.889 instead of 0.944) and 298 checks.
- **Winkler's boost: at most 4 letters, only above 0.7:** uncapped (`JW_PREFIX_UNCAPPED`), long shared prefixes push the score past 1 (26 failed checks); always boosting (`JW_BOOST_ALWAYS`) lifts weak pairs (Jaro below 0.7) just because they share a start (132).
- **Initials score 0.9, not 1.0:** `S` matches `SAKTHIRAJAN` but is weaker evidence than the full name; 0.9 keeps `VIGNESH S` vs `VIGNESH SAKTHIRAJAN` at 0.95 (MATCH) while two initials of the same letter score 1.0. Matching an initial to **any** token (`INITIAL_MATCHES_ANY`) makes `R Kumar` and `S Kumar` the same person: 1 failed check, the most dangerous bug of the ten.
- **The best assignment, not greedy:** taking the biggest pair first (`TOKEN_GREEDY`) can block a better overall pairing (169 failed checks against the brute force). With at most 8 tokens, the DP is O(n × 2^m × m) ≤ 8 × 256 × 8 = 16,384 steps: cheap and exact.
- **A penalty per unpaired token (0.12) and a weakest-link rule (0.88):** a missing middle name or a different surname should not be a MATCH. My first rule (0.08, no weakest link) called 150 of 200 different people a MATCH; this one calls 16 (Section 10).
- **The joined-up name only at ≥ 0.95:** it rescues `SAKTHI RAJAN` vs `SAKTHIRAJAN` (score 1.0), but at lower scores it would say yes to names that merely share letters.
- **Ambiguity goes to a person:** in the register, `VIGNESH S` fits several records (`VIGNESH SAKTHIRAJAN`, `VIGNESH SEKAR`, …); 82 of 200 initial queries were ambiguous and went to REVIEW. Picking the top score silently would be right only 152 times in 200.
- **What still goes wrong, honestly:** `SANGEETHA KRISHNAN` vs `GEETHA KRISHNAN` is a MATCH (score 0.944, weakest 0.889): Jaro sees `GEETHA` inside `SANGEETHA`. This is the kind of false match that a second field (date of birth, PAN) must stop; the name alone can't.
- **Soundex blocking is a speed tool, not a matcher:** it cut the work to 7.0% and kept the best record for every query **except** split or joined surnames (185 of 200): `SAKTHI` + `RAJAN` have different codes from `SAKTHIRAJAN`. A second blocking key (the first 4 letters of the joined name) would catch those (Section 11).

## 7. The full program
```java
import java.io.*;
import java.text.Normalizer;
import java.util.*;

// Day 124: a fuzzy name-matching library for KYC and duplicate checks. A normaliser, American Soundex, Jaro and Jaro-Winkler,
// a token score that understands initials, the best token assignment (bitmask DP), MATCH / REVIEW / NO_MATCH, Soundex blocking,
// a synthetic test set, and 10 planted bugs. "java NameLab FILE" also writes a dump for xcheck.py.
public class NameLab {
    static String BUG = "";                                       // the planted bug that is switched on ("" = none)
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- 1. Normaliser: what the user typed -> a list of A-Z tokens ----------
    static final Set<String> HONORIFICS = Set.of("MR", "MRS", "MS", "DR", "SHRI", "SMT", "KUM");
    static List<String> normalize(String raw) {
        if (raw == null) return List.of();
        String s = Normalizer.normalize(raw, Normalizer.Form.NFD).toUpperCase(Locale.ROOT);   // é -> e + accent mark, then upper-case
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') b.append(c);
            else if (c == ' ' || c == '.' || c == '-' || c == ',' || c == '\t') b.append(' ');   // separators become a space
            // anything else (apostrophes, accent marks, digits, other scripts) is dropped
        }
        List<String> out = new ArrayList<>();
        for (String t : b.toString().split(" ")) {
            if (t.isEmpty()) continue;                                // "S.  KUMAR" -> empty pieces between separators
            if (!bug("NORM_KEEPS_HONORIFIC") && HONORIFICS.contains(t)) continue;
            out.add(t);
        }
        return out;
    }

    // ---------- 2. American Soundex ----------
    static char code(char c) {                                    // '0' = vowel (separates), 'h' = H or W (does not separate)
        return switch (c) {
            case 'B', 'F', 'P', 'V' -> '1';
            case 'C', 'G', 'J', 'K', 'Q', 'S', 'X', 'Z' -> '2';
            case 'D', 'T' -> '3';
            case 'L' -> '4';
            case 'M', 'N' -> '5';
            case 'R' -> '6';
            case 'H', 'W' -> 'h';
            default -> '0';                                       // A E I O U Y
        };
    }
    static String soundex(String w) {
        if (w.isEmpty()) return "";
        StringBuilder sb = new StringBuilder().append(w.charAt(0));
        char last = bug("SOUNDEX_FIRST_NOT_COUNTED") ? '0' : code(w.charAt(0));   // the first letter's code counts: PFISTER -> P236
        for (int i = 1; i < w.length() && sb.length() < 4; i++) {
            char d = code(w.charAt(i));
            if (d == 'h') { if (bug("SOUNDEX_HW_SEPARATES")) last = '0'; continue; }   // H, W: skipped, the same codes still merge
            if (d == '0') { last = '0'; continue; }               // a vowel: the next code is written even if it repeats
            if (d != last) sb.append(d);
            last = d;
        }
        if (!bug("SOUNDEX_NO_PAD")) while (sb.length() < 4) sb.append('0');
        return sb.toString();
    }

    // ---------- 3. Jaro and Jaro-Winkler ----------
    static int window(int la, int lb) { return Math.max(0, Math.max(la, lb) / 2 - (bug("JARO_WINDOW_NO_MINUS1") ? 0 : 1)); }
    static double jaro(String a, String b) {
        int la = a.length(), lb = b.length();
        if (la == 0 && lb == 0) return 1.0;
        if (la == 0 || lb == 0) return 0.0;
        int w = window(la, lb), m = 0;
        boolean[] ma = new boolean[la], mb = new boolean[lb];
        for (int i = 0; i < la; i++) {                            // greedy: the first free equal character inside the window
            for (int j = Math.max(0, i - w), hi = Math.min(lb - 1, i + w); j <= hi; j++)
                if (!mb[j] && a.charAt(i) == b.charAt(j)) { ma[i] = mb[j] = true; m++; break; }
        }
        if (m == 0) return 0.0;
        int k = 0, outOfOrder = 0;
        for (int i = 0; i < la; i++) if (ma[i]) {                 // walk both matched sequences in order
            while (!mb[k]) k++;
            if (a.charAt(i) != b.charAt(k)) outOfOrder++;
            k++;
        }
        double t = bug("JARO_TRANS_NOT_HALVED") ? outOfOrder : outOfOrder / 2.0;
        return ((double) m / la + (double) m / lb + (m - t) / m) / 3.0;
    }
    static double jw(String a, String b) {
        double j = jaro(a, b);
        if (j < 0.7 && !bug("JW_BOOST_ALWAYS")) return j;         // Winkler's boost only for strings that are already close
        int cap = bug("JW_PREFIX_UNCAPPED") ? Integer.MAX_VALUE : 4, l = 0;
        while (l < Math.min(cap, Math.min(a.length(), b.length())) && a.charAt(l) == b.charAt(l)) l++;
        return j + l * 0.1 * (1 - j);
    }

    // ---------- 4. Tokens, assignment, the name score ----------
    static double tokenScore(String x, String y) {
        if (x.length() == 1 && y.length() == 1) return x.equals(y) ? 1.0 : 0.0;
        if (x.length() == 1 || y.length() == 1) return (bug("INITIAL_MATCHES_ANY") || x.charAt(0) == y.charAt(0)) ? 0.9 : 0.0;
        return jw(x, y);
    }
    static double bestAssignment(double[][] s) {                  // max total over pairs (i, j), each row and column used at most once
        int n = s.length, m = s[0].length;
        if (bug("TOKEN_GREEDY")) {                                // tempting but wrong: always take the biggest remaining pair
            boolean[] ur = new boolean[n], uc = new boolean[m]; double tot = 0;
            for (int step = 0; step < Math.min(n, m); step++) {
                int bi = -1, bj = -1;
                for (int i = 0; i < n; i++) if (!ur[i]) for (int j = 0; j < m; j++) if (!uc[j] && (bi < 0 || s[i][j] > s[bi][bj])) { bi = i; bj = j; }
                ur[bi] = uc[bj] = true; tot += s[bi][bj];
            }
            return tot;
        }
        double[] dp = new double[1 << m];                          // dp[mask] = best total using exactly the columns in mask so far
        Arrays.fill(dp, -1); dp[0] = 0;
        for (int i = 0; i < n; i++) {
            double[] nd = dp.clone();                             // row i left unpaired
            for (int mask = 0; mask < (1 << m); mask++) if (dp[mask] >= 0)
                for (int j = 0; j < m; j++) if ((mask & (1 << j)) == 0) nd[mask | 1 << j] = Math.max(nd[mask | 1 << j], dp[mask] + s[i][j]);
            dp = nd;
        }
        double best = 0; for (double v : dp) best = Math.max(best, v);
        return best;
    }
    static double bruteAssignment(double[][] s, int i, boolean[] used) {   // the slow truth: try every choice for every row
        if (i == s.length) return 0;
        double best = bruteAssignment(s, i + 1, used);
        for (int j = 0; j < s[0].length; j++) if (!used[j]) { used[j] = true; best = Math.max(best, s[i][j] + bruteAssignment(s, i + 1, used)); used[j] = false; }
        return best;
    }
    static final int MAX_TOKENS = 8;
    record Verdict(double score, double weakest, boolean joinedUsed, Decision decision) {}
    static Verdict match(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) return new Verdict(0.0, 0.0, false, Decision.NO_MATCH);
        if (a.size() > MAX_TOKENS) a = a.subList(0, MAX_TOKENS);
        if (b.size() > MAX_TOKENS) b = b.subList(0, MAX_TOKENS);
        double[][] s = new double[a.size()][b.size()];
        for (int i = 0; i < a.size(); i++) for (int j = 0; j < b.size(); j++) s[i][j] = tokenScore(a.get(i), b.get(j));
        int lo = Math.min(a.size(), b.size()), hi = Math.max(a.size(), b.size());
        double tok = Math.max(0.0, bestAssignment(s) / lo * (1 - PENALTY * (hi - lo)));   // average of the pairs, minus 0.12 per unpaired token
        double weakest = 1.0;                                     // every token of the shorter name needs a close partner
        if (a.size() <= b.size()) for (double[] row : s) { double m = 0; for (double v : row) m = Math.max(m, v); weakest = Math.min(weakest, m); }
        if (b.size() <= a.size()) for (int j = 0; j < b.size(); j++) { double m = 0; for (double[] row : s) m = Math.max(m, row[j]); weakest = Math.min(weakest, m); }
        double joined = jw(String.join("", a), String.join("", b));   // "SAKTHI RAJAN" vs "SAKTHIRAJAN"
        if (joined >= 0.95 && joined > tok) return new Verdict(joined, weakest, true, Decision.MATCH);
        Decision d = tok >= 0.90 && weakest >= 0.88 ? Decision.MATCH : tok >= 0.78 ? Decision.REVIEW : Decision.NO_MATCH;
        return new Verdict(tok, weakest, false, d);
    }
    static final double PENALTY = 0.12;
    enum Decision { MATCH, REVIEW, NO_MATCH }
    static Verdict compare(String x, String y) { return match(normalize(x), normalize(y)); }

    // ---------- 5. The slow truth for Jaro / Jaro-Winkler (written from the definition, separately) ----------
    static double jaroSlow(String a, String b) {
        if (a.isEmpty() && b.isEmpty()) return 1.0;
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        int w = Math.max(a.length(), b.length()) / 2 - 1; if (w < 0) w = 0;
        List<Integer> ia = new ArrayList<>(); TreeSet<Integer> ib = new TreeSet<>();
        for (int i = 0; i < a.length(); i++) for (int j = 0; j < b.length(); j++)
            if (Math.abs(i - j) <= w && !ib.contains(j) && a.charAt(i) == b.charAt(j)) { ia.add(i); ib.add(j); break; }
        int m = ia.size(); if (m == 0) return 0.0;
        Iterator<Integer> it = ib.iterator(); int half = 0;
        for (int i : ia) if (a.charAt(i) != b.charAt(it.next())) half++;
        return (m / (double) a.length() + m / (double) b.length() + (m - half / 2.0) / m) / 3.0;
    }
    static double jwSlow(String a, String b) {
        double j = jaroSlow(a, b); if (j < 0.7) return j;
        int l = 0; while (l < 4 && l < a.length() && l < b.length() && a.charAt(l) == b.charAt(l)) l++;
        return j + l * 0.1 * (1 - j);
    }

    // ---------- 6. Checks (the planted bugs must each fail one) ----------
    static String r3(double v) { return String.format(Locale.ROOT, "%.3f", v); }
    static final String[][] SOUNDEX_EX = {{"ROBERT", "R163"}, {"RUPERT", "R163"}, {"RUBIN", "R150"}, {"ASHCRAFT", "A261"}, {"ASHCROFT", "A261"},
        {"TYMCZAK", "T522"}, {"PFISTER", "P236"}, {"HONEYMAN", "H555"}, {"LEE", "L000"}, {"GUTIERREZ", "G362"}, {"JACKSON", "J250"}, {"WASHINGTON", "W252"}};
    static final String[][] JARO_EX = {{"MARTHA", "MARHTA", "0.944", "0.961"}, {"DWAYNE", "DUANE", "0.822", "0.840"}, {"DIXON", "DICKSONX", "0.767", "0.813"}};
    static final String[][] NORM_EX = {{"Mr. Vignesh  S.", "VIGNESH S"}, {"  vignesh-sakthirajan ", "VIGNESH SAKTHIRAJAN"}, {"Dr.Priya Raman", "PRIYA RAMAN"},
        {"D'Souza, Anita", "DSOUZA ANITA"}, {"René Müller", "RENE MULLER"}, {"Smt K. Lakshmi", "K LAKSHMI"}, {"MRS", ""}, {"Kumar 2", "KUMAR"},
        {"வசந்த் Kumar", "KUMAR"}, {"", ""}, {"Mrs Mrinalini", "MRINALINI"}, {"Shri\tRam", "RAM"}};
    static final String[][] PAIR_EX = {{"Vignesh Sakthirajan", "VIGNESH SAKTHIRAJAN", "MATCH"}, {"Vignesh S", "Vignesh Sakthirajan", "MATCH"},
        {"Sakthirajan Vignesh", "Vignesh Sakthirajan", "MATCH"}, {"Vignesh Sakthi Rajan", "Vignesh Sakthirajan", "MATCH"},
        {"Vigneshwaran S", "Vignesh S", "MATCH"}, {"R Kumar", "S Kumar", "NO_MATCH"}, {"Priya Raman", "Ramesh Kannan", "NO_MATCH"},
        {"Vignesh", "Vignesh Sakthirajan", "REVIEW"}, {"Karthik Rajendran", "Karthik Pandian", "REVIEW"}, {"Sangeetha Krishnan", "Geetha Krishnan", "MATCH"}, {"Mr. Anand", "Anand", "MATCH"}, {"Karthik R", "Kartik Ramesh", "MATCH"}, {"", "Anand", "NO_MATCH"}};
    static long checks(boolean print) {
        long f = 0;
        for (String[] e : SOUNDEX_EX) { String g = soundex(e[0]); if (!g.equals(e[1])) f++; if (print) System.out.printf("  soundex %-10s = %s (published %s)%s%n", e[0], g, e[1], g.equals(e[1]) ? "" : "  FAIL"); }
        for (String[] e : JARO_EX) { String j = r3(jaro(e[0], e[1])), w = r3(jw(e[0], e[1])); if (!j.equals(e[2])) f++; if (!w.equals(e[3])) f++;
            if (print) System.out.printf("  %s / %s: jaro %s (published %s), jaro-winkler %s (published %s)%n", e[0], e[1], j, e[2], w, e[3]); }
        for (String[] e : NORM_EX) { String g = String.join(" ", normalize(e[0])); if (!g.equals(e[1])) f++;
            if (print) System.out.printf("  normalize %-26s -> [%s]%s%n", "\"" + e[0].replace("\t", "\\t") + "\"", g, g.equals(e[1]) ? "" : "  FAIL, expected " + e[1]); }
        for (String[] e : PAIR_EX) { Verdict v = compare(e[0], e[1]); double sc = v.score(); String d = v.decision().name(); if (!d.equals(e[2])) f++;
            if (print) System.out.printf("  %-20s vs %-20s score %s weakest %s -> %s%s%n", e[0], e[1], r3(sc), r3(v.weakest()), d, d.equals(e[2]) ? "" : "  FAIL, expected " + e[2]); }
        Random r = new Random(124);
        long prop = 0, slow = 0, dpf = 0;
        for (int q = 0; q < 2000; q++) {
            String a = randWord(r, "ABCDEH", r.nextInt(9)), b = q % 3 == 0 ? mutate(r, a) : randWord(r, "ABCDEH", r.nextInt(9));
            double j = jaro(a, b), w = jw(a, b);
            if (j < 0 || j > 1 || w < j || w > 1 || jaro(a, a) != 1.0) prop++;
            if (j != jaroSlow(a, b) || w != jwSlow(a, b)) slow++;
        }
        for (int q = 0; q < 1000; q++) {
            int n = 1 + r.nextInt(5), m = 1 + r.nextInt(5); double[][] s = new double[n][m];
            for (double[] row : s) for (int j = 0; j < m; j++) row[j] = r.nextInt(11) / 10.0;
            if (Math.abs(bestAssignment(s) - bruteAssignment(s, 0, new boolean[m])) > 1e-9) dpf++;
        }
        f += prop + slow + dpf;
        if (print) System.out.printf("  2,000 random pairs: %d broke a property (0..1, jw >= jaro, jaro(s, s) = 1), %d differ from the slow truth; 1,000 random score tables: DP != brute force %d%n", prop, slow, dpf);
        return f;
    }
    static String randWord(Random r, String alpha, int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(alpha.charAt(r.nextInt(alpha.length()))); return b.toString(); }
    static String mutate(Random r, String a) {                     // one typing mistake: change, delete, insert or swap neighbours
        if (a.length() < 2) return a + "A";
        int i = r.nextInt(a.length() - 1); char[] c = a.toCharArray();
        return switch (r.nextInt(4)) {
            case 0 -> { c[i] = (char) ('A' + r.nextInt(26)); yield new String(c); }
            case 1 -> a.substring(0, i) + a.substring(i + 1);
            case 2 -> a.substring(0, i) + (char) ('A' + r.nextInt(26)) + a.substring(i);
            default -> { char t = c[i]; c[i] = c[i + 1]; c[i + 1] = t; yield new String(c); }
        };
    }

    // ---------- 7. A synthetic register and queries ----------
    static final String[] FIRST = {"VIGNESH", "KARTHIK", "PRIYA", "LAKSHMI", "ANAND", "DIVYA", "SURESH", "MEENA", "RAMESH", "KAVITHA", "ARUN", "DEEPA",
        "SENTHIL", "GEETHA", "MURUGAN", "SARANYA", "BALAJI", "NITHYA", "GANESH", "REVATHI", "PRAKASH", "SANGEETHA", "VENKATESH", "SHANTHI",
        "SATHISH", "JAYANTHI", "MOHAN", "PREETHI", "RAJESH", "HARINI", "SIVA", "KEERTHANA", "ASHOK", "VIDHYA", "DINESH", "POOJA", "MANOJ", "ANITHA", "SELVAM", "RAMYA"};
    static final String[] SUR = {"SAKTHIRAJAN", "RAMAN", "KANNAN", "SUBRAMANIAN", "KRISHNAN", "NATARAJAN", "PANDIAN", "RAJENDRAN", "SHANMUGAM", "ARUMUGAM",
        "GOVINDARAJ", "VENKATRAMAN", "SEKAR", "PALANISAMY", "MUTHUKUMAR", "SRINIVASAN", "CHANDRASEKAR", "DURAISAMY", "ELANGOVAN", "THANGARAJ",
        "KUPPUSAMY", "MANICKAM", "RAJAGOPAL", "SUNDARAM", "VELUSAMY", "ANBALAGAN", "JEYAKUMAR", "PERUMAL", "SWAMINATHAN", "LOGANATHAN"};
    static final String[][] SPELL = {{"TH", "T"}, {"SH", "S"}, {"EE", "I"}, {"V", "W"}, {"AA", "A"}, {"KA", "CA"}, {"NA", "NNA"}, {"Y", "I"}};
    static final String[] KINDS = {"TYPO", "SPELLING", "INITIAL", "ORDER", "DECOR", "SPLIT_JOIN", "OTHER_PERSON"};
    static String variant(Random r, String name, int kind) {
        List<String> t = new ArrayList<>(Arrays.asList(name.split(" ")));
        switch (kind) {
            case 0 -> { int i = r.nextInt(t.size()); String w = t.get(i); if (w.length() >= 4) t.set(i, w.charAt(0) + mutate(r, w.substring(1))); }
            case 1 -> { for (int tries = 0; tries < 20; tries++) { String[] sp = SPELL[r.nextInt(SPELL.length)]; int i = r.nextInt(t.size());
                        if (t.get(i).contains(sp[0])) { t.set(i, t.get(i).replaceFirst(sp[0], sp[1])); break; } } }
            case 2 -> { int i = t.size() - 1; t.set(i, t.get(i).substring(0, 1)); }
            case 3 -> Collections.reverse(t);
            case 4 -> { String s = String.join(r.nextBoolean() ? "  " : ". ", t); s = r.nextBoolean() ? s.toLowerCase(Locale.ROOT) : s;
                        return (r.nextBoolean() ? "Mr. " : "Smt ") + s; }
            case 5 -> { int i = t.size() - 1; String w = t.get(i); if (w.length() >= 8) { int cut = 4 + r.nextInt(w.length() - 7); t.set(i, w.substring(0, cut) + " " + w.substring(cut)); }
                        else if (t.size() >= 2) { t.set(t.size() - 2, t.get(t.size() - 2) + t.remove(t.size() - 1)); } }
        }
        return String.join(" ", t);
    }
    static String person(Random r) { String f = FIRST[r.nextInt(FIRST.length)], s = SUR[r.nextInt(SUR.length)];
        return r.nextInt(10) < 3 ? f + " " + FIRST[r.nextInt(FIRST.length)] + " " + s : f + " " + s; }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. Traces ==");
        String w = "ASHCRAFT"; StringBuilder tr = new StringBuilder("Soundex " + w + ": keep A (code 0)");
        for (int i = 1; i < w.length(); i++) tr.append(", ").append(w.charAt(i)).append('=').append(code(w.charAt(i)) == 'h' ? "skip" : code(w.charAt(i)) == '0' ? "vowel" : String.valueOf(code(w.charAt(i))));
        System.out.println(tr + " -> " + soundex(w) + " (S=2, H skipped, C=2 merges with S; R=6, F=1; cut at 4)");
        String a = "MARTHA", b = "MARHTA"; int win = window(a.length(), b.length());
        System.out.println("Jaro " + a + " / " + b + ": window = max(6, 6) / 2 - 1 = " + win);
        boolean[] mb = new boolean[b.length()]; StringBuilder ms = new StringBuilder();
        for (int i = 0; i < a.length(); i++) for (int j = Math.max(0, i - win); j <= Math.min(b.length() - 1, i + win); j++)
            if (!mb[j] && a.charAt(i) == b.charAt(j)) { mb[j] = true; ms.append(String.format("  %c: a[%d] <-> b[%d]%n", a.charAt(i), i, j)); break; }
        System.out.print(ms);
        System.out.println("  m = 6; in order a gives MARTHA, b gives MARHTA: T/H and H/T differ -> 2 out of order, t = 1");
        System.out.printf(Locale.ROOT, "  jaro = (6/6 + 6/6 + (6 - 1)/6) / 3 = %.6f; common prefix MAR = 3 -> jw = jaro + 3 x 0.1 x (1 - jaro) = %.6f%n", jaro(a, b), jw(a, b));
        List<String> x = normalize("Sakthirajan Vignesh S."), y = normalize("Vignesh S");
        System.out.println("Name score " + x + " vs " + y + ":");
        for (String p : x) { StringBuilder row = new StringBuilder("  " + String.format("%-12s", p)); for (String q : y) row.append(String.format(Locale.ROOT, " %s=%.3f", q, tokenScore(p, q))); System.out.println(row); }
        double[][] sm = new double[x.size()][y.size()]; for (int i = 0; i < x.size(); i++) for (int j = 0; j < y.size(); j++) sm[i][j] = tokenScore(x.get(i), y.get(j));
        Verdict v0 = match(x, y);
        System.out.printf(Locale.ROOT, "  best assignment %.3f over min(3, 2) = 2 pairs -> %.3f x (1 - 0.12 x 1 extra token) = %.4f; weakest partner %.3f; joined jw %.4f (< 0.95, not used) -> %s%n",
            bestAssignment(sm), bestAssignment(sm) / 2, v0.score(), v0.weakest(), jw(String.join("", x), String.join("", y)), v0.decision());

        System.out.println("\n== 2. Published examples, the normaliser, name pairs, properties ==");
        long f = checks(true);
        System.out.println("failed checks: " + f);

        System.out.println("\n== 3. A synthetic register: 1,000 people, 1,400 queries (200 of each kind); ambiguous = another name also MATCH within 0.02, sent to REVIEW ==");
        Random r = new Random(2026);
        List<String> reg = new ArrayList<>(); List<List<String>> regT = new ArrayList<>();
        for (int i = 0; i < 1000; i++) { String p = person(r); reg.add(p); regT.add(normalize(p)); }
        Set<List<String>> regSet = new HashSet<>(regT);
        Map<String, List<Integer>> block = new HashMap<>();                 // Soundex of every full token -> record ids
        for (int i = 0; i < reg.size(); i++) for (String t : new TreeSet<>(regT.get(i))) if (t.length() > 1) block.computeIfAbsent(soundex(t), k -> new ArrayList<>()).add(i);
        System.out.println("records " + reg.size() + ", distinct names " + regSet.size() + ", Soundex blocks " + block.size());
        System.out.printf("%-13s | %-6s %-6s %-8s | %-9s | %-11s | %s%n", "kind", "MATCH", "REVIEW", "NO_MATCH", "ambiguous", "top-1 right", "blocking kept the best");
        long compAll = 0, compBlock = 0; List<String> dump = new ArrayList<>(); int[][] all = new int[KINDS.length][];
        for (int kind = 0; kind < KINDS.length; kind++) {
            int[] dec = new int[3]; int right = 0, kept = 0, amb = 0;
            for (int q = 0; q < 200; q++) {
                int src = r.nextInt(reg.size()); String query;
                if (kind == 6) { do query = person(r); while (regSet.contains(normalize(query))); }
                else query = variant(r, reg.get(src), kind);
                List<String> qt = normalize(query);
                Verdict best = null; int bi = -1; Verdict[] vs = new Verdict[reg.size()];
                for (int i = 0; i < reg.size(); i++) { vs[i] = match(qt, regT.get(i)); if (best == null || vs[i].score() > best.score()) { best = vs[i]; bi = i; } }
                compAll += reg.size();
                Decision fin = best.decision();
                if (fin == Decision.MATCH) for (int i = 0; i < reg.size(); i++)      // another, different name almost as good: a person must choose
                    if (!regT.get(i).equals(regT.get(bi)) && vs[i].decision() == Decision.MATCH && vs[i].score() >= best.score() - 0.02) { fin = Decision.REVIEW; amb++; break; }
                Set<Integer> cand = new TreeSet<>(); for (String t : qt) if (t.length() > 1) cand.addAll(block.getOrDefault(soundex(t), List.of()));
                compBlock += cand.size();
                double bb = -1; for (int i : cand) bb = Math.max(bb, vs[i].score());
                if (bb == best.score()) kept++;
                dec[fin.ordinal()]++;
                if (kind < 6 && regT.get(bi).equals(regT.get(src))) right++;
                dump.add("N " + query + "|" + reg.get(bi) + "|" + best.score() + "|" + best.weakest() + "|" + best.decision());
            }
            System.out.printf("%-13s | %-6d %-6d %-8d | %-9d | %-11s | %d of 200%n", KINDS[kind], dec[0], dec[1], dec[2], amb, kind < 6 ? right + " of 200" : "-", kept);
        }
        System.out.printf("name scores: %,d without blocking, %,d with Soundex blocking (%.1f%% of the work)%n", compAll, compBlock, 100.0 * compBlock / compAll);

        System.out.println("\n== 4. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"SOUNDEX_FIRST_NOT_COUNTED", "SOUNDEX_HW_SEPARATES", "SOUNDEX_NO_PAD", "JARO_WINDOW_NO_MINUS1", "JARO_TRANS_NOT_HALVED",
            "JW_PREFIX_UNCAPPED", "JW_BOOST_ALWAYS", "NORM_KEEPS_HONORIFIC", "TOKEN_GREEDY", "INITIAL_MATCHES_ANY"};
        int caught = 0;
        for (String bg : bugs) { BUG = bg; long n = checks(false); BUG = ""; if (n > 0) caught++; System.out.printf("  %-26s failed checks: %,d%s%n", bg, n, n > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length);

        if (args.length > 0) try (PrintWriter out = new PrintWriter(args[0], "UTF-8")) {   // dump for xcheck.py
            Random d = new Random(77);
            Set<String> words = new TreeSet<>(); for (List<String> t : regT) words.addAll(t);
            for (int q = 0; q < 3000; q++) words.add(randWord(d, "ABCDEFGHIJKLMNOPQRSTUVWXYZ", 1 + d.nextInt(9)));
            for (String t : words) out.println("S " + t + " " + soundex(t));
            for (int q = 0; q < 6000; q++) { String p = randWord(d, q % 2 == 0 ? "AEHRST" : "ABCDEFGHIJKLMNOPQRSTUVWXYZ", d.nextInt(12)), s2 = q % 3 == 0 ? mutate(d, p) : randWord(d, "AEHRST", d.nextInt(12));
                out.println("J " + p + "|" + s2 + "|" + jaro(p, s2) + "|" + jw(p, s2)); }
            for (String[] e : NORM_EX) out.println("T " + e[0].replace("\t", "\\t") + "|" + String.join(" ", normalize(e[0])));
            for (String line : dump) out.println(line);
        }
    }
}
```

Real output (JDK 21):

```text
== 1. Traces ==
Soundex ASHCRAFT: keep A (code 0), S=2, H=skip, C=2, R=6, A=vowel, F=1, T=3 -> A261 (S=2, H skipped, C=2 merges with S; R=6, F=1; cut at 4)
Jaro MARTHA / MARHTA: window = max(6, 6) / 2 - 1 = 2
  M: a[0] <-> b[0]
  A: a[1] <-> b[1]
  R: a[2] <-> b[2]
  T: a[3] <-> b[4]
  H: a[4] <-> b[3]
  A: a[5] <-> b[5]
  m = 6; in order a gives MARTHA, b gives MARHTA: T/H and H/T differ -> 2 out of order, t = 1
  jaro = (6/6 + 6/6 + (6 - 1)/6) / 3 = 0.944444; common prefix MAR = 3 -> jw = jaro + 3 x 0.1 x (1 - jaro) = 0.961111
Name score [SAKTHIRAJAN, VIGNESH, S] vs [VIGNESH, S]:
  SAKTHIRAJAN  VIGNESH=0.323 S=0.900
  VIGNESH      VIGNESH=1.000 S=0.000
  S            VIGNESH=0.000 S=1.000
  best assignment 2.000 over min(3, 2) = 2 pairs -> 1.000 x (1 - 0.12 x 1 extra token) = 0.8800; weakest partner 1.000; joined jw 0.4035 (< 0.95, not used) -> REVIEW

== 2. Published examples, the normaliser, name pairs, properties ==
  soundex ROBERT     = R163 (published R163)
  soundex RUPERT     = R163 (published R163)
  soundex RUBIN      = R150 (published R150)
  soundex ASHCRAFT   = A261 (published A261)
  soundex ASHCROFT   = A261 (published A261)
  soundex TYMCZAK    = T522 (published T522)
  soundex PFISTER    = P236 (published P236)
  soundex HONEYMAN   = H555 (published H555)
  soundex LEE        = L000 (published L000)
  soundex GUTIERREZ  = G362 (published G362)
  soundex JACKSON    = J250 (published J250)
  soundex WASHINGTON = W252 (published W252)
  MARTHA / MARHTA: jaro 0.944 (published 0.944), jaro-winkler 0.961 (published 0.961)
  DWAYNE / DUANE: jaro 0.822 (published 0.822), jaro-winkler 0.840 (published 0.840)
  DIXON / DICKSONX: jaro 0.767 (published 0.767), jaro-winkler 0.813 (published 0.813)
  normalize "Mr. Vignesh  S."          -> [VIGNESH S]
  normalize "  vignesh-sakthirajan "   -> [VIGNESH SAKTHIRAJAN]
  normalize "Dr.Priya Raman"           -> [PRIYA RAMAN]
  normalize "D'Souza, Anita"           -> [DSOUZA ANITA]
  normalize "René Müller"              -> [RENE MULLER]
  normalize "Smt K. Lakshmi"           -> [K LAKSHMI]
  normalize "MRS"                      -> []
  normalize "Kumar 2"                  -> [KUMAR]
  normalize "வசந்த் Kumar"             -> [KUMAR]
  normalize ""                         -> []
  normalize "Mrs Mrinalini"            -> [MRINALINI]
  normalize "Shri\tRam"                -> [RAM]
  Vignesh Sakthirajan  vs VIGNESH SAKTHIRAJAN  score 1.000 weakest 1.000 -> MATCH
  Vignesh S            vs Vignesh Sakthirajan  score 0.950 weakest 0.900 -> MATCH
  Sakthirajan Vignesh  vs Vignesh Sakthirajan  score 1.000 weakest 1.000 -> MATCH
  Vignesh Sakthi Rajan vs Vignesh Sakthirajan  score 1.000 weakest 0.909 -> MATCH
  Vigneshwaran S       vs Vignesh S            score 0.958 weakest 0.917 -> MATCH
  R Kumar              vs S Kumar              score 0.500 weakest 0.000 -> NO_MATCH
  Priya Raman          vs Ramesh Kannan        score 0.623 weakest 0.456 -> NO_MATCH
  Vignesh              vs Vignesh Sakthirajan  score 0.880 weakest 1.000 -> REVIEW
  Karthik Rajendran    vs Karthik Pandian      score 0.878 weakest 0.757 -> REVIEW
  Sangeetha Krishnan   vs Geetha Krishnan      score 0.944 weakest 0.889 -> MATCH
  Mr. Anand            vs Anand                score 1.000 weakest 1.000 -> MATCH
  Karthik R            vs Kartik Ramesh        score 0.936 weakest 0.900 -> MATCH
                       vs Anand                score 0.000 weakest 0.000 -> NO_MATCH
  2,000 random pairs: 0 broke a property (0..1, jw >= jaro, jaro(s, s) = 1), 0 differ from the slow truth; 1,000 random score tables: DP != brute force 0
failed checks: 0

== 3. A synthetic register: 1,000 people, 1,400 queries (200 of each kind); ambiguous = another name also MATCH within 0.02, sent to REVIEW ==
records 1000, distinct names 826, Soundex blocks 67
kind          | MATCH  REVIEW NO_MATCH | ambiguous | top-1 right | blocking kept the best
TYPO          | 196    4      0        | 0         | 200 of 200  | 200 of 200
SPELLING      | 188    12     0        | 3         | 197 of 200  | 200 of 200
INITIAL       | 118    82     0        | 82        | 152 of 200  | 200 of 200
ORDER         | 199    1      0        | 1         | 200 of 200  | 200 of 200
DECOR         | 198    2      0        | 2         | 199 of 200  | 200 of 200
SPLIT_JOIN    | 200    0      0        | 0         | 200 of 200  | 185 of 200
OTHER_PERSON  | 16     184    0        | 0         | -           | 200 of 200
name scores: 1,400,000 without blocking, 98,039 with Soundex blocking (7.0% of the work)

== 4. Planted bugs (each must make a check fail) ==
  SOUNDEX_FIRST_NOT_COUNTED  failed checks: 1
  SOUNDEX_HW_SEPARATES       failed checks: 2
  SOUNDEX_NO_PAD             failed checks: 3
  JARO_WINDOW_NO_MINUS1      failed checks: 336
  JARO_TRANS_NOT_HALVED      failed checks: 298
  JW_PREFIX_UNCAPPED         failed checks: 26
  JW_BOOST_ALWAYS            failed checks: 132
  NORM_KEEPS_HONORIFIC       failed checks: 7
  TOKEN_GREEDY               failed checks: 169
  INITIAL_MATCHES_ANY        failed checks: 1
caught 10 of 10
```

**The independent Python check** (run on the dump of 10,099 cases):

```python
# Independent check for Day 124: recompute every dumped Soundex code, Jaro / Jaro-Winkler value, normalised name and verdict (Python 3, own code)
import sys, re, unicodedata, itertools
G = {**dict.fromkeys('BFPV', '1'), **dict.fromkeys('CGJKQSXZ', '2'), **dict.fromkeys('DT', '3'), 'L': '4', **dict.fromkeys('MN', '5'), 'R': '6'}
def soundex(w):                       # by passes: delete H/W after the first letter, codes, merge runs, drop vowels, pad
    if not w: return ''
    full = (G.get(w[0], '0') if w[0] not in 'HW' else 'h') + ''.join(G.get(c, '0') for c in re.sub('[HW]', '', w[1:]))
    runs = [k for k, _ in itertools.groupby(full)]
    return (w[0] + ''.join(k for k in runs[1:] if k != '0') + '000')[:4]
def jaro(a, b):
    if not a and not b: return 1.0
    if not a or not b: return 0.0
    w = max(0, max(len(a), len(b)) // 2 - 1); taken = set(); pa = []
    for i, c in enumerate(a):
        j = next((j for j in range(max(0, i - w), min(len(b), i + w + 1)) if j not in taken and b[j] == c), None)
        if j is not None: taken.add(j); pa.append(c)
    m = len(pa)
    if m == 0: return 0.0
    pb = [b[j] for j in sorted(taken)]
    t = sum(x != y for x, y in zip(pa, pb)) / 2
    return (m / len(a) + m / len(b) + (m - t) / m) / 3
def jw(a, b):
    j = jaro(a, b)
    if j < 0.7: return j
    l = sum(1 for _ in itertools.takewhile(lambda p: p[0] == p[1], zip(a[:4], b[:4])))   # common prefix, at most 4
    return j + l * 0.1 * (1 - j)
HON = {'MR', 'MRS', 'MS', 'DR', 'SHRI', 'SMT', 'KUM'}
def normalize(raw):
    s = unicodedata.normalize('NFD', raw).upper()
    s = re.sub(r'[ .,\t-]', ' ', s); s = re.sub('[^A-Z ]', '', s)
    return [t for t in s.split() if t not in HON]
def ts(x, y):
    if len(x) == 1 and len(y) == 1: return 1.0 if x == y else 0.0
    if len(x) == 1 or len(y) == 1: return 0.9 if x[0] == y[0] else 0.0
    return jw(x, y)
def match(a, b):
    if not a or not b: return 0.0, 0.0, 'NO_MATCH'
    a, b = a[:8], b[:8]; s = [[ts(x, y) for y in b] for x in a]
    short, long_ = (a, b) if len(a) <= len(b) else (b, a)
    best = max(sum(ts(short[i], long_[p[i]]) for i in range(len(short))) for p in itertools.permutations(range(len(long_)), len(short)))
    lo, hi = len(short), len(long_); tok = max(0.0, best / lo * (1 - 0.12 * (hi - lo)))
    weak = 1.0
    if len(a) <= len(b): weak = min(weak, min(max(r) for r in s))
    if len(b) <= len(a): weak = min(weak, min(max(col) for col in zip(*s)))
    joined = jw(''.join(a), ''.join(b))
    if joined >= 0.95 and joined > tok: return joined, weak, 'MATCH'
    return tok, weak, 'MATCH' if tok >= 0.90 and weak >= 0.88 else 'REVIEW' if tok >= 0.78 else 'NO_MATCH'
bad = {'S': 0, 'J': 0, 'T': 0, 'N': 0}; n = dict.fromkeys(bad, 0); close = 0
for line in open(sys.argv[1], encoding='utf-8'):
    k, rest = line.rstrip('\n').split(' ', 1); n[k] += 1
    if k == 'S': w, c = rest.split(' '); bad[k] += soundex(w) != c
    elif k == 'J':
        a, b, j, w = rest.split('|'); bad[k] += abs(jaro(a, b) - float(j)) > 1e-12 or abs(jw(a, b) - float(w)) > 1e-12
    elif k == 'T': raw, got = rest.split('|'); bad[k] += ' '.join(normalize(raw.replace('\\t', '\t'))) != got
    else:
        q, rec, sc, wk, d = rest.split('|'); s2, w2, d2 = match(normalize(q), normalize(rec))
        bad[k] += abs(s2 - float(sc)) > 1e-9 or abs(w2 - float(wk)) > 1e-9 or d2 != d; close += abs(s2 - float(sc)) > 0
print('Soundex codes: %d checked, %d differ' % (n['S'], bad['S']))
print('Jaro and Jaro-Winkler pairs: %d checked, %d differ (tolerance 1e-12)' % (n['J'], bad['J']))
print('normaliser rows: %d checked, %d differ' % (n['T'], bad['T']))
print('best-match verdicts: %d checked, %d differ (score, weakest and decision); %d scores differ only in the last bits' % (n['N'], bad['N'], close))
print('total differ:', sum(bad.values()), 'of', sum(n.values()))
```

Real output:

```text
Soundex codes: 2687 checked, 0 differ
Jaro and Jaro-Winkler pairs: 6000 checked, 0 differ (tolerance 1e-12)
normaliser rows: 12 checked, 0 differ
best-match verdicts: 1400 checked, 0 differ (score, weakest and decision); 1 scores differ only in the last bits
total differ: 0 of 10099
```

## 8. How the built-in pieces work inside
- **`String.toUpperCase(Locale)`:** case mapping depends on the language. In Turkish, `i` upper-cases to `İ` (U+0130, with a dot) and `ı` (dotless) to `I`. `toUpperCase()` without an argument uses the **default locale** of the server, so the same code can behave differently on another machine. Always pass `Locale.ROOT` for identifiers and keys.
- **`String.toUpperCase` can change the length:** `ß` → `SS`. `Character.toUpperCase(char)` can't (it returns one char), so `ß` stays `ß`. Here the A–Z filter would drop a stray `ß`.
- **`java.text.Normalizer` (NFD):** splits a character with an accent into the base letter + a **combining mark** (`é` → `e` + U+0301). After that, keeping A–Z removes only the mark (Backend Day 39 covers NFC/NFD/NFKC).
- **`Character.isLetter`:** true for letters in **every** script (Tamil `வ` is a letter), false for combining marks like the Tamil virama `்`. An A–Z filter therefore drops a Tamil name completely: the normaliser must not pretend that's a match (an empty name → NO_MATCH).
- **`String.split(" ")`:** two spaces give an empty piece between them, and a leading space gives an empty first piece (`split("\\s+")` still gives one at the start; Backend Day 114). The normaliser skips empty pieces.
- **`trim` vs `strip`:** `trim` removes characters ≤ U+0020; `strip` removes what `Character.isWhitespace` says, which includes the em space U+2003 but **not** the no-break space U+00A0. The normaliser doesn't depend on either: everything that isn't A–Z or a separator is dropped.
- **`Set.of`:** an immutable set (Backend Day 95); `contains` is case-sensitive, and `Set.of` with a duplicate throws `IllegalArgumentException` at start-up.
- **`(double) m / la`:** cast before dividing; `m / la` with two ints is integer division (5 / 6 = 0), the classic Jaro bug.
- **`record Verdict`:** Java writes the constructor, accessors, `equals`, `hashCode` and `toString` (`Verdict[score=0.95, ...]`).

```java
import java.text.Normalizer;
import java.util.*;

// Day 124, Section 8: the built-in traps behind a name normaliser (run: java BuiltIns.java)
public class BuiltIns {
    public static void main(String[] a) {
        System.out.println("1. \"vijay\".toUpperCase(Turkish) = " + "vijay".toUpperCase(Locale.forLanguageTag("tr")) + "  (dotted capital I, U+0130); with Locale.ROOT = " + "vijay".toUpperCase(Locale.ROOT));
        System.out.println("   so a Turkish-locale server would turn VIJAY into a name with no ASCII I: " + Arrays.toString("vijay".toUpperCase(Locale.forLanguageTag("tr")).chars().filter(c -> c > 127).mapToObj(Integer::toHexString).toArray()));
        String rene = "Ren\u00e9";
        System.out.println("2. \"René\" has " + rene.length() + " chars; NFD has " + Normalizer.normalize(rene, Normalizer.Form.NFD).length() + " (e + U+0301 accent); keeping only A-Z after NFD gives "
            + Normalizer.normalize(rene, Normalizer.Form.NFD).toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", ""));
        System.out.println("   without NFD, keeping A-Z gives " + rene.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "") + " (the É is lost)");
        System.out.println("3. \"straße\".toUpperCase() = " + "stra\u00dfe".toUpperCase(Locale.ROOT) + " (length 6 -> 7); Character.toUpperCase('ß') = " + Character.toUpperCase('\u00df') + " (unchanged)");
        String tamil = "\u0bb5\u0b9a\u0ba8\u0bcd\u0ba4\u0bcd";
        System.out.println("4. Tamil " + tamil + ": Character.isLetter for each char " + tamil.chars().mapToObj(c -> Character.isLetter(c) ? "L" : "-").reduce("", String::concat)
            + " (the two viramas are combining marks, not letters); an A-Z filter drops the whole name");
        System.out.println("5. \" S  KUMAR\".split(\" \") = " + Arrays.toString(" S  KUMAR".split(" ")) + " -> empty pieces; split(\"\\\\s+\") = " + Arrays.toString(" S  KUMAR".split("\\s+")) + " (still one empty piece first)");
        String nb = "KUMAR\u00a0", em = "KUMAR\u2003";
        System.out.println("6. trim/strip: \"KUMAR\\u00A0\" trim " + nb.trim().length() + ", strip " + nb.strip().length() + " (no-break space is not whitespace to Java); \"KUMAR\\u2003\" trim " + em.trim().length() + ", strip " + em.strip().length());
        System.out.println("7. Set.of(\"MR\", \"MRS\").contains(\"Mr\") = " + Set.of("MR", "MRS").contains("Mr") + " (upper-case first); Set.of(\"MR\", \"MR\") throws: " + tryDup());
        System.out.println("8. (double) 5 / 6 = " + (double) 5 / 6 + ", 5 / 6 = " + 5 / 6 + " (integer division: the classic Jaro bug); 0.1 * 3 = " + 0.1 * 3);
    }
    static String tryDup() { try { Set.of("MR", "MR"); return "no"; } catch (IllegalArgumentException e) { return e.getClass().getSimpleName(); } }
}
```

Real output (JDK 21):

```text
1. "vijay".toUpperCase(Turkish) = VİJAY  (dotted capital I, U+0130); with Locale.ROOT = VIJAY
   so a Turkish-locale server would turn VIJAY into a name with no ASCII I: [130]
2. "René" has 4 chars; NFD has 5 (e + U+0301 accent); keeping only A-Z after NFD gives RENE
   without NFD, keeping A-Z gives REN (the É is lost)
3. "straße".toUpperCase() = STRASSE (length 6 -> 7); Character.toUpperCase('ß') = ß (unchanged)
4. Tamil வசந்த்: Character.isLetter for each char LLL-L- (the two viramas are combining marks, not letters); an A-Z filter drops the whole name
5. " S  KUMAR".split(" ") = [, S, , KUMAR] -> empty pieces; split("\\s+") = [, S, KUMAR] (still one empty piece first)
6. trim/strip: "KUMAR\u00A0" trim 6, strip 6 (no-break space is not whitespace to Java); "KUMAR\u2003" trim 6, strip 5
7. Set.of("MR", "MRS").contains("Mr") = false (upper-case first); Set.of("MR", "MR") throws: IllegalArgumentException
8. (double) 5 / 6 = 0.8333333333333334, 5 / 6 = 0 (integer division: the classic Jaro bug); 0.1 * 3 = 0.30000000000000004
```

## 9. Dry run
**Soundex of ASHCRAFT** (from the lab's trace): keep `A` (code 0). `S` = 2 → write 2. `H` → skip, the remembered code stays 2. `C` = 2 → same as remembered, **not** written. `R` = 6 → write. `A` → vowel, remember 0. `F` = 1 → write; now `A261`, 4 characters, stop. If `H` reset the code (the bug), `C` would be written: `A226`.

**Soundex of PFISTER:** keep `P` (code 1); `F` = 1 = the first letter's code → not written; `I` vowel; `S` = 2, `T` = 3, `E` vowel, `R` = 6 → `P236`.

**Jaro of MARTHA / MARHTA:**
1. Window = 6 / 2 − 1 = 2.
2. Matches: M–M, A–A, R–R (same places), T (a[3]) with T (b[4]), H (a[4]) with H (b[3]), A–A: m = 6.
3. In order: a gives `MARTHA`, b gives `MARHTA`; places 3 and 4 differ → 2 out of order → t = 1.
4. Jaro = (6/6 + 6/6 + 5/6) / 3 = 0.9444.
5. Prefix `MAR` = 3 letters, Jaro ≥ 0.7 → 0.9444 + 3 × 0.1 × 0.0556 = **0.9611**.

**Name score: `Sakthirajan Vignesh S.` vs `Vignesh S`** (from the trace):
1. Tokens [SAKTHIRAJAN, VIGNESH, S] and [VIGNESH, S].
2. Scores: VIGNESH–VIGNESH 1.0, S–S 1.0, SAKTHIRAJAN–S 0.9 (an initial), the rest low.
3. Best assignment: VIGNESH–VIGNESH + S–S = 2.0 (not SAKTHIRAJAN–S, which would leave S unpaired); over 2 pairs = 1.0.
4. One unpaired token: 1.0 × (1 − 0.12) = **0.88** → REVIEW. Is the extra `SAKTHIRAJAN` the person's father's name or someone else's? A person decides.

**`Vignesh S` vs `Vignesh Sakthirajan`:** VIGNESH–VIGNESH 1.0 + S–SAKTHIRAJAN 0.9 = 1.9 / 2 = 0.95; no unpaired token; weakest 0.9 ≥ 0.88 → **MATCH**.

## 10. Sizes and speed, measured
**The register** (1,000 people from 40 first names and 30 surnames, 30% with a middle name; 826 distinct names, because real registers have namesakes too). 200 queries of each kind:

| Query kind | What changed | MATCH | REVIEW | NO_MATCH | Ambiguous | Top-1 right |
|---|---|---|---|---|---|---|
| TYPO | one letter changed, deleted, inserted or swapped (not the first) | 196 | 4 | 0 | 0 | 200 |
| SPELLING | TH→T, SH→S, EE→I, V→W, … | 188 | 12 | 0 | 3 | 197 |
| INITIAL | surname → its initial | 118 | 82 | 0 | 82 | 152 |
| ORDER | tokens reversed | 199 | 1 | 0 | 1 | 200 |
| DECOR | `Mr.`/`Smt`, dots, lower case | 198 | 2 | 0 | 2 | 199 |
| SPLIT_JOIN | surname split in two, or two tokens joined | 200 | 0 | 0 | 0 | 200 |
| OTHER_PERSON | a name not in the register | **16** | 184 | 0 | 0 | – |

What the numbers say:
- **No true variant was ever NO_MATCH**: the matcher's worst failure on real variants is sending them to a person.
- **INITIAL** queries are often truly ambiguous (several `VIGNESH S…` records); sending 82 to REVIEW is the right answer: silently taking the top score would have picked the wrong record 48 times in 200.
- **16 different people still came out MATCH** (8%): names that are a register name with a longer or shorter first name (`SANGEETHA`/`GEETHA`) or with a close surname. 184 went to REVIEW, **none** to NO_MATCH: in a register of similar names, "different person" usually looks "similar". That is why KYC matches a name **and** another field.
- **Blocking** compared 98,039 pairs instead of 1,400,000 (**7.0%**) and kept the best record for every query except SPLIT_JOIN (185 of 200).

**Speed** (`NameTimed`, 3 rounds; numbers vary run to run, the third round is warmed up):

```java
import java.util.*;

// Day 124, Section 10: rough speed of the pieces (timings vary run to run; not part of the md5 runs)
public class NameTimed {
    public static void main(String[] a) {
        Random r = new Random(1); String[] names = new String[2000];
        for (int i = 0; i < names.length; i++) names[i] = NameLab.person(r);
        List<List<String>> t = new ArrayList<>(); for (String n : names) t.add(NameLab.normalize(n));
        long sink = 0;
        for (int round = 0; round < 3; round++) {
            long t0 = System.nanoTime(); for (int k = 0; k < 20; k++) for (String n : names) sink += NameLab.normalize(n).size(); long t1 = System.nanoTime();
            for (int k = 0; k < 20; k++) for (List<String> x : t) for (String w : x) sink += NameLab.soundex(w).charAt(1); long t2 = System.nanoTime();
            int pairs = 0; for (int i = 0; i < 400; i++) for (int j = 0; j < 400; j++) { sink += (long) (1000 * NameLab.jw(t.get(i).get(0), t.get(j).get(0))); pairs++; } long t3 = System.nanoTime();
            int ms = 0; for (int i = 0; i < 300; i++) for (int j = 0; j < 300; j++) { sink += NameLab.match(t.get(i), t.get(j)).decision().ordinal(); ms++; } long t4 = System.nanoTime();
            System.out.printf("round %d: normalize %.0f ns/name, soundex %.0f ns/token, jaro-winkler %.0f ns/pair, full match %.0f ns/pair%n", round + 1,
                (t1 - t0) / 40000.0, (t2 - t1) / (20.0 * t.stream().mapToInt(List::size).sum()), (t3 - t2) / (double) pairs, (t4 - t3) / (double) ms);
        }
        System.out.println("(sink " + (sink % 7) + ")");
    }
}
```

Real output (JDK 21):

```text
round 1: normalize 1051 ns/name, soundex 216 ns/token, jaro-winkler 308 ns/pair, full match 2450 ns/pair
round 2: normalize 572 ns/name, soundex 65 ns/token, jaro-winkler 95 ns/pair, full match 2383 ns/pair
round 3: normalize 406 ns/name, soundex 68 ns/token, jaro-winkler 86 ns/pair, full match 2002 ns/pair
(sink 1)
```

A full comparison costs about 2 µs, so 1 lakh queries against a 1-crore register without blocking would be 10^12 comparisons (about 23 CPU-days); with blocking at 7% and smaller blocks in a bigger register, you search only a few thousand candidates per query.

## 11. Extensibility: likely follow-ups
- **Better phonetic keys:** Soundex was built for English surnames (from memory); Metaphone / Double Metaphone, or a key designed for Indian names (TH/T, SH/S, V/W, double letters), would block better. Only `soundex` changes.
- **A second blocking key:** the first 4 letters of the joined name catches split and joined surnames; take the union of the two blocks.
- **Other scripts:** transliterate Tamil, Hindi and others to Latin letters first (ICU4J, from memory) and match both the original and the transliteration.
- **Nicknames and known variants:** a table (`VICKY` → `VIGNESH`, `BALU` → `BALAJI`) consulted before scoring; tokens that are in the same group score 0.95.
- **Weights for rare names:** a shared rare surname is stronger evidence than a shared `KUMAR`; weight each token by how rare it is in the register (inverse frequency, like BM25 in search).
- **More fields:** combine the name score with date of birth, PAN and address into one decision; the name alone can't separate namesakes.
- **Audit trail:** store the `Verdict` numbers with every decision, so a reviewer or an auditor can see why.

## 12. Common mistakes
- **Comparing raw strings:** `"Mr. Vignesh S."` ≠ `"VIGNESH S"`. Normalise first.
- **`toUpperCase()` without a locale:** works on your laptop, breaks on a Turkish-locale server.
- **Removing honorifics by `replace("MR", "")`:** `MRINALINI` becomes `INALINI`. Remove whole tokens.
- **Soundex: resetting the code at H or W** (`ASHCRAFT` → `A226`), **forgetting the first letter's code** (`PFISTER` → `P123`), **forgetting to pad** (`RUBIN` → `R15`).
- **Jaro: integer division, no `− 1` in the window, not halving the transpositions, matching the same character of b twice.**
- **Jaro-Winkler: an uncapped prefix** (scores above 1) **or the boost on weak pairs.**
- **Greedy token pairing:** the biggest pair first is not the best total.
- **An initial that matches anything:** `R Kumar` = `S Kumar`.
- **One threshold, no REVIEW band:** forces the machine to guess on exactly the hard cases.
- **Testing only with examples you picked:** my first rule passed every hand-picked pair and still called 150 of 200 different people a MATCH; measure on a realistic set.

## 13. Every-corner checklist
- Empty name, only an honorific (`MRS`), only another script → NO_MATCH, never an exception.
- Extra spaces, dots, commas, hyphens, tabs, lower case, accents.
- Apostrophes (`D'SOUZA` → `DSOUZA`) and digits (dropped).
- Honorifics as whole tokens only (`MRINALINI` stays).
- Initials vs initials, initials vs full tokens, initials of different letters.
- Reordered names; a missing or extra middle name; a split or joined surname.
- Typos at the start (no prefix bonus) and later (bonus).
- Two different people with nearly the same name; namesakes in the register.
- Jaro of empty strings (both empty = 1, one empty = 0) and of strings with no matches.
- More than 8 tokens (cut to 8 for the DP).
- Locale-independent upper-casing.

## 14. Interview questions with answers
1. **How would you match customer names across two systems?** Normalise (case, accents, punctuation, honorifics), split into tokens, score token pairs with Jaro-Winkler and an initials rule, find the best pairing, penalise unpaired tokens, and decide MATCH / REVIEW / NO_MATCH with a weakest-link rule. Block with a phonetic key for large registers.
2. **What is Jaro-Winkler?** A similarity in 0..1: Jaro counts matching characters within a window and half the out-of-order ones, (m/|a| + m/|b| + (m − t)/m) / 3; Winkler adds up to 4 × 0.1 × (1 − Jaro) for a shared prefix.
3. **Why not edit distance?** For short names an absolute count is unfair across lengths, and it doesn't reward the correct start; Jaro-Winkler is a ratio with a prefix bonus. Edit distance is fine for longer text or when you need the actual edits.
4. **How does Soundex work?** First letter + 3 digits from consonant groups; vowels separate, H and W don't, same codes merge, pad with zeros. ROBERT and RUPERT both give R163.
5. **How do you avoid comparing with every record?** Blocking: index records by a cheap key (Soundex of each token), compare only within the blocks the query hits; measure what blocking loses (here split surnames).
6. **How do you choose thresholds?** On a labelled set: count false matches and false non-matches at each threshold, and choose by their costs; in KYC a false match is worse, so MATCH is strict and a REVIEW band takes the middle.
7. **How do you handle initials?** An initial scores high (0.9) against a token with the same first letter, 1.0 against the same initial, 0 otherwise.
8. **How do you handle name order?** Score all token pairs and take the best assignment (a bitmask DP for up to 8 tokens), so order doesn't matter.
9. **What is the risk of fuzzy matching in KYC?** Calling two different people the same (a namesake, `GEETHA` vs `SANGEETHA`); combine with other fields and keep a human review band.
10. **How did you test it?** Published Soundex and Jaro-Winkler values, a slow truth, a brute-force assignment, an independent Python version, planted bugs, and a realistic synthetic register with measured outcomes.

## 15. Scenario-based questions
1. **"Penny-drop name checks fail for 15% of customers because banks print initials."** Add the initials rule and the token assignment; send ambiguous cases to REVIEW instead of failing them.
2. **"Two different customers were merged as duplicates."** Find the verdict numbers in the audit trail; likely a missing weakest-link rule or a namesake. Require a second field (date of birth) for automatic merges.
3. **"The matcher is slow on our 2-crore register."** Blocking with Soundex plus a prefix key; measure how often blocking loses the best candidate on a sample.
4. **"Matching suddenly changed on the new servers."** A default-locale `toUpperCase` on servers with a different locale; use `Locale.ROOT`.
5. **"Customers enter names in Tamil."** Transliterate first and match both; never treat an empty normalised name as a match.

## 16. Quick revision
- Normalise: NFD, `Locale.ROOT` upper case, A–Z only, separators → spaces, whole-token honorifics out.
- Soundex: first letter + 3 digits; vowels separate, H/W don't; the first letter's code counts; pad to 4.
- Jaro: window max/2 − 1, greedy first free match, t = out-of-order / 2, (m/|a| + m/|b| + (m − t)/m) / 3.
- Jaro-Winkler: + l × 0.1 × (1 − J), l ≤ 4, only when J ≥ 0.7.
- Tokens: initials 1.0 / 0.9 / 0; best assignment by bitmask DP; −0.12 per unpaired token; weakest partner ≥ 0.88 for MATCH.
- Decision: MATCH ≥ 0.90, REVIEW ≥ 0.78; ambiguous → REVIEW; the name alone can't separate namesakes.
- Blocking: 7% of the work; it misses split surnames unless a second key is added.

