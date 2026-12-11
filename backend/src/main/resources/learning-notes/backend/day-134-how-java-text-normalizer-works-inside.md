# Backend Day 134: How `java.text.Normalizer` Works Inside (one call, `Normalizer.normalize(s, Form.NFC)`, runs a port of ICU 72 inside the JDK: a 16-bit value per code point from a compact trie says "nothing to do", "decomposes to these code points", "is a combining mark of class N" or "may combine with the one before"; Hangul syllables are split and joined by **arithmetic**, marks are put in a fixed order by their **combining class**, and composition joins a starter with a later mark only when nothing **blocks** it and the pair isn't on the **exclusion** list; an already-normalized `String` comes back as the **same object**)

**Goal:**
- Know what `Normalizer.normalize` and `Normalizer.isNormalized` do on JDK 21, step by step, with a simple equivalent and its cost: the four forms (NFC, NFD, NFKC, NFKD), the call chain (`Normalizer` → `NormalizerBase` → `Normalizer2` → `NormalizerImpl`), the data files (`nfc.nrm`, `nfkc.nrm`, Unicode 15.0), the String fast path (`spanQuickCheckYes`), decomposition, Hangul arithmetic, canonical ordering (`ReorderingBuffer.insert`), and composition with blocking and exclusions.
- Know the corners, each shown on the installed JDK: `"café"` typed two ways is not `equals` until normalized; NFC is **not** always shorter (U+0958 becomes two code points); `Å` (ANGSTROM SIGN) and `Ω` (OHM SIGN) change even in NFC; NFKC turns `ﬁ` into `fi` and `½` into `1⁄2`; the order of two marks can matter (two marks of the same class) or not (different classes); Tamil `கொ` is stored as one vowel sign in NFC and two in NFD.
- Ready for: "Why do two equal-looking strings fail `equals`?", "Which form should a database or a login use?", "How would you build an accent-insensitive search key?", "How does Unicode normalization work?".

**Run:** download four files of the Unicode 15.0 data (`UnicodeData.txt`, `CompositionExclusions.txt`, `DerivedNormalizationProps.txt`, `NormalizationTest.txt`, from `https://www.unicode.org/Public/15.0.0/ucd/`) into a folder, then `javac NormLab.java && java NormLab FOLDER` on JDK 21 (about 16 s). `java NormLab FOLDER FILE` also writes the dump for `xcheck.py`. `java NormTimed.java` (about 10 s) gives the timings in Section 4.

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux x86-64 on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **The source:** this box's `lib/src.zip` is a broken link, so I read `Normalizer.java`, `NormalizerBase.java`, `Normalizer2.java`, `Norm2AllModes.java` and `NormalizerImpl.java` from the OpenJDK **jdk21u** repository on GitHub, only the methods shown here. Every rule was then checked on the installed JDK.
- **The data:** the four Unicode **15.0** files came from unicode.org on 9 Dec 2026 (JDK 21 implements Unicode 15.0; from memory, and consistent with the ICU data path `72b` in `VersionInfo.java`). They were used for the run only and are not kept in these notes.
- **What was checked on the box:**
  - `NormLab` builds **my own normalizer** from `UnicodeData.txt` and `CompositionExclusions.txt` (about 40 lines of logic) and compares it with the JDK. My derived "full composition exclusion" set (1,120 code points) **equals** the UCD's own list in `DerivedNormalizationProps.txt`.
  - The official **`NormalizationTest.txt`** (19,074 lines; each line has five columns and four forms, so 381,480 results): **the JDK got 0 wrong, and so did mine**. Every code point that the file doesn't list must be unchanged by all four forms: **the JDK changed 0** of 1,095,035, and so did mine.
  - **All 1,112,064 code points** (no surrogates) in all four forms, and **100,000 random strings** (accents, marks of different classes, Hangul jamo, Tamil and Kannada vowel signs, exclusions, random code points) in all four forms: my normalizer equals the JDK every time, and four properties of the JDK hold (normalizing twice changes nothing; `isNormalized` agrees with `normalize`; NFC(NFD(x)) = NFC(x); NFKC(x) = NFC(NFKD(x))). **10,609,876 checks, 0 failed.**
  - **10 planted bugs** in my normalizer: 9 fail between 222 and 107,764 checks; one, "only the file's exclusions", fails **0**, and Section 3 explains why that is correct, not a weak test.
- `NormLab` printed the same output on 6 runs (md5 `f2a424d0`), and the pasted output is a 7th. `NormTimed`'s numbers vary; Section 4 shows one of 3 runs and the spread.
- **Checked by a separate program:** `xcheck.py` gives the 100,000 random strings to **Python's `unicodedata.normalize`** (CPython's own C code and its own copy of the Unicode database, version 15.1): **0 of 400,000 results differ**. A test of the test changes 100 results in a copy: it reports exactly 100.
- **From memory, not checked on the box:** the internal layout of the `.nrm` files and the meaning of each `norm16` range beyond the constants shown; that ICU's Java code is the origin of `jdk.internal.icu`; the history (normalization came to Java as `sun.text.Normalizer`, public `java.text.Normalizer` since Java 6); which systems use which form (macOS file names, IDNA, Java's `Pattern.CANON_EQ`).
- **What I changed after a run, disclosed:** (1) my first version collected the code points with a lambda that captured a variable it later reassigned, which didn't compile; I switched to a plain loop. (2) My first list of planted bugs had "only the file's exclusions" as a bug, and it failed 0 checks; instead of hiding it I kept it, explained it, and added "compose only with the mark right after the starter" (`ADJACENT_ONLY`, 5,450 failures). (3) I renamed the first tour row, whose two spellings of `café` looked identical on screen. (4) The data folder can now also be given as `-Dunicode.dir`, so the build script could run the program; the output didn't change.

**What you'll be able to do after this:**
- Explain in four steps what `Normalizer.normalize(s, NFC)` does (fast check, decompose, reorder, compose) and what it costs.
- Pick a form on purpose: NFC for storage and comparison, NFKC (plus case folding) for identifiers and search keys, NFD when you want to strip accents.

---

## 1. Simple explanation
**In one line:** the same letter can be stored in more than one way; normalization rewrites a string into **one** agreed way, so equal-looking text compares equal.

**Real-life analogy:** a dosa order written two ways: "masala dosa" or "plain dosa + masala". The kitchen wants one way. **NFD** ("decomposed") writes every order as base + add-ons, always listing the add-ons in the same fixed order (chutney before sambar); **NFC** ("composed") then writes back the combo name wherever a combo exists ("masala dosa"). **NFKD/NFKC** ("compatibility") also rewrite look-alikes: "dosa ×2" becomes "dosa dosa", a fancy menu font becomes plain letters. Some combos are never written back (exclusions), even though they appear on the old menu.

### 1.1 The four forms, on this JDK
- **NFD** (canonical decomposition): split every precomposed character into base + marks, recursively, then sort the marks.
- **NFC** (canonical composition): NFD, then join base + mark back wherever a primary composite exists.
- **NFKD / NFKC:** the same, but also apply **compatibility** mappings (ligatures, fractions, full-width letters, superscripts, `ſ`), which change meaning or look, not just encoding.
- **Canonical equivalence** (same character, different code points) is what NFC and NFD remove; **compatibility equivalence** (similar meaning) is what NFKC and NFKD also remove.

### 1.2 The call chain
```java
// java.text.Normalizer (jdk21u)
public static String normalize(CharSequence src, Form form) {
    return NormalizerBase.normalize(src.toString(), form);
}
// jdk.internal.icu.text.NormalizerBase
public static String normalize(String str, Normalizer.Form form) {
    return NormalizerBase.normalize(str, toMode(form), UNICODE_LATEST);
}
public static String normalize(String str, Mode mode, int options) {
    return mode.getNormalizer2(options).normalize(str);
}
private static final class NFCMode extends Mode {
    protected Normalizer2 getNormalizer2(int options) {
        return (options&UNICODE_3_2) != 0 ?
                NFC32ModeImpl.INSTANCE.normalizer2 :
                NFCModeImpl.INSTANCE.normalizer2;
    }
}
```
- `Form` picks a **mode**; the mode hands out a `Normalizer2` singleton. The `UNICODE_3_2` option is an old Unicode 3.2 mode used internally (from memory: by IDN, `java.net.IDN`); the public API always uses the latest data.
- NFC and NFD share one data file, `nfc.nrm`; NFKC and NFKD share `nfkc.nrm` (`Norm2AllModes` builds a `comp` and a `decomp` normalizer from each, loaded from `VersionInfo.ICU_DATA_VERSION_PATH + "/" + name + ".nrm"`, with the path `72b`).

### 1.3 The String fast path
```java
// jdk.internal.icu.text.Normalizer2
public String normalize(CharSequence src) {
    if(src instanceof String) {
        // Fastpath: Do not construct a new String if the src is a String
        // and is already normalized.
        int spanLength=spanQuickCheckYes(src);
        if(spanLength==src.length()) {
            return (String)src;
        }
        if (spanLength != 0) {
            StringBuilder sb=new StringBuilder(src.length()).append(src, 0, spanLength);
            return normalizeSecondAndAppend(sb, src.subSequence(spanLength, src.length())).toString();
        }
    }
    return normalize(src, new StringBuilder(src.length())).toString();
}
```
- `spanQuickCheckYes` walks the string and stops at the first code point whose data says "not surely normalized"; if it reaches the end, **the same `String` object** comes back (checked: `normalize("hello", NFC) == "hello"` is `true`). Otherwise only the tail after the "yes" prefix is processed.
- `isNormalized(s)` is `s.length() == spanQuickCheckYes(s)` (for NFC the quick check can also say "maybe"; from memory, the compose normalizer then resolves it by actually composing that part).

### 1.4 One 16-bit value per code point
```java
// jdk.internal.icu.impl.NormalizerImpl (constants, abridged)
public static final int MIN_YES_YES_WITH_CC=0xfe02;
public static final int JAMO_VT=0xfe00;
public static final int MIN_NORMAL_MAYBE_YES=0xfc00;
public static final int INERT=1;  // offset=0 hasCompBoundaryAfter=true
public boolean isDecompYes(int norm16) { return norm16<minYesNo || minMaybeYes<=norm16; }
public boolean isCompNo(int norm16) { return minNoNo<=norm16 && norm16<minMaybeYes; }
```
- A trie (a compact two-level lookup table, like a book index by first letter then page) maps each code point to a 16-bit `norm16`. **Ranges** of that number encode the answers: below `minYesNo` = "doesn't decompose"; the yes-no and no-no ranges = "decomposes, and here is an offset into `extraData`"; from `MIN_NORMAL_MAYBE_YES` up = "a combining mark (the class is in the low bits) that may combine backwards". The range boundaries come from the data file's header (`inIndexes[IX_MIN_YES_NO]` and so on).
- Code points below `minDecompNoCP` (for NFC data that includes all of ASCII and Latin-1 up to `À`, from memory) skip the lookup entirely: that is why ASCII costs about 0.3 ns a character in Section 4.

### 1.5 Decompose one code point
```java
private void decompose(int c, int norm16, ReorderingBuffer buffer) {
    // get the decomposition and the lead and trail cc's
    if (norm16 >= limitNoNo) {
        if (isMaybeOrNonZeroCC(norm16)) {
            buffer.append(c, getCCFromYesOrMaybe(norm16));
            return;
        }
        // Maps to an isCompYesAndZeroCC.
        c=mapAlgorithmic(c, norm16);
        norm16=getRawNorm16(c);
    }
    if (norm16 < minYesNo) {
        // c does not decompose
        buffer.append(c, 0);
    } else if(isHangulLV(norm16) || isHangulLVT(norm16)) {
        // Hangul syllable: decompose algorithmically
        Hangul.decompose(c, buffer);
    } else {
        // c decomposes, get everything from the variable-length extra data
        int mapping=norm16>>OFFSET_SHIFT;
        int firstUnit=extraData.charAt(mapping);
        int length=firstUnit&MAPPING_LENGTH_MASK;
        ...
        buffer.append(extraData, mapping, mapping+length, true, leadCC, trailCC);
    }
}
```
- The stored mapping is the **full** (already recursive) decomposition (from memory of how ICU's data builder works): `ǖ` (U+01D6) is stored as `u + ¨ + ¯`, not as `ü + ¯`. My simple equivalent recurses instead (and the planted bug `ONE_LEVEL_DECOMP` shows what goes wrong if you don't: 222 failures).
- **Hangul** syllables (11,172 of them, U+AC00–U+D7A3) aren't in any table: `s = c − 0xAC00; L = 0x1100 + s / 588; V = 0x1161 + (s % 588) / 28; T = 0x11A7 + s % 28` (no T when `s % 28 == 0`). `한` U+D55C → `1112 1161 11AB`.

### 1.6 Put the marks in order
```java
private void insert(int c, int cc) {
    for(setIterator(), skipPrevious(); previousCC()>cc;) {}
    // insert c at codePointLimit, after the character with prevCC<=cc
    if(c<=0xffff) {
        str.insert(codePointLimit, (char)c);
        if(cc<=1) {
            reorderStart=codePointLimit+1;
        }
    } else {
        str.insert(codePointLimit, Character.toChars(c));
        ...
    }
}
```
- Every code point has a **canonical combining class** (ccc, 0–254): 0 for base letters ("starters"), 230 for marks above, 220 for marks below, 202 for attached below (cedilla), 9 for viramas (Tamil `்`). A new mark walks **back** over marks with a **greater** class and stops at an equal or smaller one or at a starter: a stable insertion sort, which is what the standard requires. So `a + ̂ (230) + ̣ (220)` becomes `a + ̣ + ̂`, but two marks of class 230 keep their order (`á̀` ≠ `à́`).

### 1.7 Compose
- Walk the decomposed, ordered string, remembering the last **starter** S. A mark C may join S if a **primary composite** for (S, C) exists and C is **not blocked**: nothing between S and C has class 0 or a class ≥ C's. On success S is replaced by the composite (and can combine again: `a + ̣ → ạ`, then `ạ + ̂ → ậ`).
- **Exclusions:** some characters have a canonical decomposition but are never produced by composition: 81 listed in `CompositionExclusions.txt` (script-specific ones like Devanagari `क़` U+0958, and characters added after Unicode 3.0), all **singletons** (`Å` ANGSTROM SIGN → `Å` U+00C5, `Ω` OHM SIGN → `Ω`), and decompositions that start with a non-starter. Together: the **full composition exclusion** set, 1,120 code points in Unicode 15.0.
- **Hangul composition** is arithmetic again: L + V → LV syllable; LV + T → LVT.

## 2. Key definitions
| Word | Meaning |
|---|---|
| Code point | one Unicode character number, U+0000–U+10FFFF; a Java `char` is a UTF-16 unit, so some code points take two `char`s |
| Precomposed character | one code point for base + mark (`é` U+00E9) |
| Combining mark | a code point drawn on the previous one (`◌́` U+0301) |
| Canonical combining class (ccc) | a number 0–254 that fixes the order of marks; 0 = starter |
| Canonical decomposition | a mapping that keeps the meaning exactly (`é` → `e` + `◌́`) |
| Compatibility decomposition | a mapping that may lose formatting (`ﬁ` → `fi`, `½` → `1⁄2`) |
| Primary composite | a character that composition is allowed to produce |
| Blocked | a mark C is blocked from starter S if something between has class 0 or class ≥ C's |
| Composition exclusion | a decomposable character that composition never produces |
| Quick check | a per-character yes / no / maybe answer to "is this already normalized?" |
| `norm16` | ICU's 16-bit per-code-point value whose range encodes the answers |
| Trie | a compact multi-level table for per-code-point data |

## 3. The program: my own normalizer from the Unicode data files, checked against the JDK
```java
import java.io.*; import java.nio.file.*; import java.text.Normalizer; import java.text.Normalizer.Form; import java.util.*;
public class NormLab {   // Backend Day 134: java.text.Normalizer, checked against my own normalizer built from the Unicode 15.0 data files
    enum Bug { NONE, NO_REORDER, UNSTABLE_REORDER, ONE_LEVEL_DECOMP, NO_EXCLUSIONS, ONLY_FILE_EXCLUSIONS, ADJACENT_ONLY, BLOCKING_IGNORED, EQUAL_CLASS_NOT_BLOCKED, NO_HANGUL_LVT, COMPAT_IN_NFC }
    static Bug bug = Bug.NONE;
    static final int SB = 0xAC00, LB = 0x1100, VB = 0x1161, TB = 0x11A7, LC = 19, VC = 21, TC = 28, NC = VC * TC, SC = LC * NC;
    static final int[] ccc = new int[0x110000];
    static final Map<Integer, int[]> decomp = new HashMap<>(); static final Set<Integer> compatTag = new HashSet<>();
    static final Map<Long, Integer> compose = new HashMap<>(); static final Set<Integer> fileExcl = new TreeSet<>(), fullExcl = new TreeSet<>();
    static void load(Path dir) throws IOException {
        for (String l : Files.readAllLines(dir.resolve("UnicodeData.txt"))) {
            String[] f = l.split(";", -1); int c = Integer.parseInt(f[0], 16); ccc[c] = Integer.parseInt(f[3]);
            if (f[5].isEmpty()) continue;
            String d = f[5]; if (d.startsWith("<")) { compatTag.add(c); d = d.substring(d.indexOf('>') + 2); }
            decomp.put(c, Arrays.stream(d.split(" ")).mapToInt(x -> Integer.parseInt(x, 16)).toArray()); }
        for (String l : Files.readAllLines(dir.resolve("CompositionExclusions.txt"))) { String t = l.replaceAll("#.*", "").trim(); if (!t.isEmpty()) fileExcl.add(Integer.parseInt(t, 16)); }
        for (var e : decomp.entrySet()) { int c = e.getKey(); int[] d = e.getValue(); if (compatTag.contains(c)) continue;
            boolean excluded = fileExcl.contains(c) || d.length == 1 || ccc[c] != 0 || ccc[d[0]] != 0;   // the file + singletons + non-starter decompositions
            if (excluded) fullExcl.add(c);
            boolean skip = bug == Bug.NO_EXCLUSIONS ? false : bug == Bug.ONLY_FILE_EXCLUSIONS ? fileExcl.contains(c) : excluded;
            if (!skip && d.length == 2) compose.put(((long) d[0] << 21) | d[1], c); } }
    static void decompose(int c, boolean k, List<Integer> out, int depth) {
        if (c >= SB && c < SB + SC) { int s = c - SB; out.add(LB + s / NC); out.add(VB + s % NC / TC); if (s % TC != 0) out.add(TB + s % TC); return; }
        int[] d = decomp.get(c);
        if (d == null || (compatTag.contains(c) && !k)) { out.add(c); return; }
        for (int x : d) if (bug == Bug.ONE_LEVEL_DECOMP && depth > 0) out.add(x); else decompose(x, k, out, depth + 1); }
    static int pair(int a, int b) {
        if (a >= LB && a < LB + LC && b >= VB && b < VB + VC) return SB + ((a - LB) * VC + (b - VB)) * TC;      // L + V
        if (a >= SB && a < SB + SC && (a - SB) % TC == 0 && b > TB && b < TB + TC && bug != Bug.NO_HANGUL_LVT) return a + (b - TB);   // LV + T
        return compose.getOrDefault(((long) a << 21) | b, -1); }
    static String my(String s, Form f) {
        boolean k = f == Form.NFKC || f == Form.NFKD || (bug == Bug.COMPAT_IN_NFC && f == Form.NFC);
        List<Integer> d = new ArrayList<>(); for (int i = 0; i < s.length(); ) { int c = s.codePointAt(i); decompose(c, k, d, 0); i += Character.charCount(c); }
        if (bug != Bug.NO_REORDER) for (int i = 1; i < d.size(); i++) { int cc = ccc[d.get(i)]; if (cc == 0) continue;    // canonical ordering: a stable insertion sort of each run of marks
            for (int j = i; j > 0 && (bug == Bug.UNSTABLE_REORDER ? ccc[d.get(j - 1)] >= cc && ccc[d.get(j - 1)] > 0 : ccc[d.get(j - 1)] > cc); j--) Collections.swap(d, j, j - 1); }
        if (f == Form.NFC || f == Form.NFKC) {                               // canonical composition (UAX #15)
            List<Integer> r = new ArrayList<>(); int si = -1, last = 0;
            for (int c : d) { int cc = ccc[c];
                if (si >= 0) { int p = pair(r.get(si), c);
                    boolean unblocked = bug == Bug.ADJACENT_ONLY ? last == 0 && r.size() - 1 == si : bug == Bug.BLOCKING_IGNORED || last == 0 && r.size() - 1 == si || (bug == Bug.EQUAL_CLASS_NOT_BLOCKED ? last <= cc : last < cc) && last != 0;
                    if (p >= 0 && unblocked) { r.set(si, p); continue; } }
                if (cc == 0) { si = r.size(); last = 0; } else last = cc;
                r.add(c); }
            d = r; }
        StringBuilder sb = new StringBuilder(); for (int c : d) sb.appendCodePoint(c); return sb.toString(); }
    static String hex(String s) { StringJoiner j = new StringJoiner(" "); s.codePoints().forEach(c -> j.add(String.format("%04X", c))); return j.toString(); }
    static String un(String h) { StringBuilder sb = new StringBuilder(); for (String x : h.trim().split(" ")) sb.appendCodePoint(Integer.parseInt(x, 16)); return sb.toString(); }
    static final Form[] F = { Form.NFC, Form.NFD, Form.NFKC, Form.NFKD };
    static long checks, failed; static String first;
    static void ok(boolean c, String what) { checks++; if (!c) { failed++; if (first == null) first = what; } }
    static final int[] PIECES = { 'a', 'e', 'o', 'A', 's', 'd', 'K', 0x300, 0x301, 0x302, 0x303, 0x308, 0x323, 0x327, 0x328, 0x31B, 0x345, 0x5B0, 0x5B7, 0x93C, 0x94D, 0xBCD,
        0xE9, 0x1EAD, 0x1E09, 0x1D5, 0x958, 0x2126, 0x212B, 0xFB01, 0xBD, 0x1E9B, 0x344, 0x340, 0xF73, 0x1100, 0x1112, 0x1161, 0x1175, 0x11A8, 0x11AB, 0x11C2, 0xD55C, 0xAC00,
        0x915, 0xB95, 0xBC6, 0xBC7, 0xBCA, 0xBBE, 0xBD7, 0x3099, 0x304B, 0x309A, 0x1F80, 0x0CC6, 0x0CC2, 0x0CD5, 0x1D15E, 0x1D165 };
    static String rnd(Random R) { StringBuilder sb = new StringBuilder(); int n = 1 + R.nextInt(8);
        for (int i = 0; i < n; i++) { int c = R.nextInt(10) == 0 ? R.nextInt(0x110000) : PIECES[R.nextInt(PIECES.length)]; if (c >= 0xD800 && c < 0xE000) c = 'z'; sb.appendCodePoint(c); }
        return sb.toString(); }
    static void run(Path dir, boolean print, PrintWriter dump) throws IOException {
        checks = failed = 0; first = null; decomp.clear(); compatTag.clear(); compose.clear(); fileExcl.clear(); fullExcl.clear(); Arrays.fill(ccc, 0); load(dir);
        // 1. the official NormalizationTest.txt for Unicode 15.0: c2 = NFC(c1..c3), c4 = NFC(c4, c5), c3 = NFD(c1..c3), c5 = NFD(c4, c5), c4 = NFKC(all), c5 = NFKD(all)
        BitSet part1 = new BitSet(); boolean inPart1 = false; long lines = 0, jdkBad = 0;
        for (String l : Files.readAllLines(dir.resolve("NormalizationTest.txt"))) {
            if (l.startsWith("@")) { inPart1 = l.startsWith("@Part1"); continue; }
            if (l.isEmpty() || l.startsWith("#")) continue;
            String[] c = new String[5]; String[] f = l.split(";"); for (int i = 0; i < 5; i++) c[i] = un(f[i]);
            if (inPart1) part1.set(c[0].codePointAt(0)); lines++;
            String[][] want = { { c[1], c[1], c[1], c[3], c[3] }, { c[2], c[2], c[2], c[4], c[4] }, { c[3], c[3], c[3], c[3], c[3] }, { c[4], c[4], c[4], c[4], c[4] } };
            for (int fi = 0; fi < 4; fi++) for (int i = 0; i < 5; i++) { ok(my(c[i], F[fi]).equals(want[fi][i]), "test line " + l);
                if (bug == Bug.NONE && !Normalizer.normalize(c[i], F[fi]).equals(want[fi][i])) jdkBad++; } }
        // 2. every code point NOT in Part 1 must be unchanged by all four forms; and every code point, mine vs the JDK
        long inert = 0, cps = 0, jdkInert = 0;
        for (int cp = 0; cp < 0x110000; cp++) { if (cp >= 0xD800 && cp < 0xE000) continue; String s = Character.toString(cp); cps++;
            for (Form f : F) { String m = my(s, f); if (!part1.get(cp)) { ok(m.equals(s), "not in Part 1 but changed " + Integer.toHexString(cp)); inert++; }
                if (bug == Bug.NONE) { String j = Normalizer.normalize(s, f); ok(m.equals(j), "code point " + Integer.toHexString(cp) + " " + f); if (!part1.get(cp) && !j.equals(s)) jdkInert++; } } }
        // 3. random strings: mine vs the JDK, plus four properties of the JDK
        Random R = new Random(13401); int n = 100_000; long changed = 0;
        for (int i = 0; i < n; i++) { String s = rnd(R); StringBuilder line = new StringBuilder(hex(s));
            for (Form f : F) { String m = my(s, f); String j = bug == Bug.NONE ? Normalizer.normalize(s, f) : null;
                if (j != null) { ok(m.equals(j), "random " + hex(s) + " " + f); line.append(';').append(hex(j)); if (!j.equals(s)) changed++;
                    ok(Normalizer.normalize(j, f).equals(j), "idempotent"); ok(Normalizer.isNormalized(s, f) == j.equals(s), "isNormalized"); } }
            if (bug == Bug.NONE) { String nfc = Normalizer.normalize(s, Form.NFC);
                ok(Normalizer.normalize(Normalizer.normalize(s, Form.NFD), Form.NFC).equals(nfc), "NFC(NFD(x))");
                ok(Normalizer.normalize(Normalizer.normalize(s, Form.NFKD), Form.NFC).equals(Normalizer.normalize(s, Form.NFKC)), "NFKC = NFC(NFKD)"); }
            if (dump != null) dump.println(line); }
        if (print) {
            System.out.printf("== data: %,d decompositions (%,d compatibility), %,d composition pairs, CompositionExclusions.txt %d, my full exclusion set %,d%n", decomp.size(), compatTag.size(), compose.size(), fileExcl.size(), fullExcl.size());
            Set<Integer> ucd = new TreeSet<>(); for (String l : Files.readAllLines(dir.resolve("DerivedNormalizationProps.txt"))) { String t = l.replaceAll("#.*", "").trim(); if (!t.contains("; Full_Composition_Exclusion")) continue;
                String[] r = t.split(";")[0].trim().split("\\.\\."); int a = Integer.parseInt(r[0], 16), b = r.length > 1 ? Integer.parseInt(r[1], 16) : a; for (int c = a; c <= b; c++) ucd.add(c); }
            System.out.printf("   the UCD's own Full_Composition_Exclusion list: %,d code points, equal to mine: %s%n", ucd.size(), ucd.equals(fullExcl));
            System.out.printf("== NormalizationTest.txt (Unicode 15.0): %,d lines x 5 columns x 4 forms; the JDK got %d wrong%n", lines, jdkBad);
            System.out.printf("== %,d code points (no surrogates), %,d not in Part 1: the JDK changed %d of them%n", cps, inert / 4, jdkInert);
            System.out.printf("== %,d random strings x 4 forms (%,d results differ from the input)%n", n, changed);
            System.out.printf("== %,d checks, %d failed%s%n", checks, failed, failed > 0 ? " (first: " + first + ")" : ""); } }
    static void tour() {
        String[][] t = { { "cafe + U+0301 (typed apart)", "cafe\u0301", "" }, { "ANGSTROM SIGN U+212B", "\u212B", "" }, { "OHM SIGN U+2126", "\u2126", "" }, { "ligature fi U+FB01", "\uFB01", "" },
            { "vulgar half U+00BD", "\u00BD", "" }, { "Hangul \uD55C", "\uD55C", "" }, { "a + dot below + circumflex", "a\u0323\u0302", "" }, { "a + circumflex + dot below", "a\u0302\u0323", "" },
            { "Tamil ko \u0B95\u0BCA", "\u0B95\u0BCA", "" }, { "Tamil k + e + aa", "\u0B95\u0BC6\u0BBE", "" }, { "Devanagari QA U+0958", "\u0958", "" }, { "long s with dot U+1E9B", "\u1E9B", "" } };
        System.out.println("== tour: the JDK's four forms (code points in hex)");
        for (String[] r : t) { System.out.printf("  %-28s %-16s NFC %-16s NFD %-16s NFKC %-16s NFKD %s%n", r[0], hex(r[1]), hex(Normalizer.normalize(r[1], Form.NFC)), hex(Normalizer.normalize(r[1], Form.NFD)),
            hex(Normalizer.normalize(r[1], Form.NFKC)), hex(Normalizer.normalize(r[1], Form.NFKD))); }
        String a = "caf\u00E9", b = "cafe\u0301";
        System.out.println("  \"caf\u00E9\".equals(\"cafe\\u0301\") = " + a.equals(b) + "; after NFC both: " + Normalizer.normalize(a, Form.NFC).equals(Normalizer.normalize(b, Form.NFC)) + "; lengths " + a.length() + " and " + b.length());
        String ascii = "hello"; System.out.println("  normalize(\"hello\", NFC) returns the same String object: " + (Normalizer.normalize(ascii, Form.NFC) == ascii) + "; isNormalized(\"cafe\\u0301\", NFC) = " + Normalizer.isNormalized(b, Form.NFC)); }
    public static void main(String[] a) throws Exception {
        Path dir = Paths.get(a.length > 0 ? a[0] : System.getProperty("unicode.dir", ".")); tour();
        PrintWriter dump = a.length > 1 ? new PrintWriter(a[1]) : null; run(dir, true, dump); if (dump != null) dump.close();
        System.out.println("== planted bugs in my normalizer: checks that fail (test file + inert code points only; the JDK is not re-run)");
        for (Bug b : Bug.values()) { if (b == Bug.NONE) continue; bug = b; run(dir, false, null); System.out.printf("  %-24s %,8d of %,d checks fail%s%n", b, failed, checks, failed > 0 ? "" : b == Bug.ONLY_FILE_EXCLUSIONS ? "  (no effect, as expected: such pairs never meet a starter)" : "  MISSED"); }
        bug = Bug.NONE; }
}
```

Real output (JDK 21):

```text
== tour: the JDK's four forms (code points in hex)
  cafe + U+0301 (typed apart)  0063 0061 0066 0065 0301 NFC 0063 0061 0066 00E9 NFD 0063 0061 0066 0065 0301 NFKC 0063 0061 0066 00E9 NFKD 0063 0061 0066 0065 0301
  ANGSTROM SIGN U+212B         212B             NFC 00C5             NFD 0041 030A        NFKC 00C5             NFKD 0041 030A
  OHM SIGN U+2126              2126             NFC 03A9             NFD 03A9             NFKC 03A9             NFKD 03A9
  ligature fi U+FB01           FB01             NFC FB01             NFD FB01             NFKC 0066 0069        NFKD 0066 0069
  vulgar half U+00BD           00BD             NFC 00BD             NFD 00BD             NFKC 0031 2044 0032   NFKD 0031 2044 0032
  Hangul 한                     D55C             NFC D55C             NFD 1112 1161 11AB   NFKC D55C             NFKD 1112 1161 11AB
  a + dot below + circumflex   0061 0323 0302   NFC 1EAD             NFD 0061 0323 0302   NFKC 1EAD             NFKD 0061 0323 0302
  a + circumflex + dot below   0061 0302 0323   NFC 1EAD             NFD 0061 0323 0302   NFKC 1EAD             NFKD 0061 0323 0302
  Tamil ko கொ                  0B95 0BCA        NFC 0B95 0BCA        NFD 0B95 0BC6 0BBE   NFKC 0B95 0BCA        NFKD 0B95 0BC6 0BBE
  Tamil k + e + aa             0B95 0BC6 0BBE   NFC 0B95 0BCA        NFD 0B95 0BC6 0BBE   NFKC 0B95 0BCA        NFKD 0B95 0BC6 0BBE
  Devanagari QA U+0958         0958             NFC 0915 093C        NFD 0915 093C        NFKC 0915 093C        NFKD 0915 093C
  long s with dot U+1E9B       1E9B             NFC 1E9B             NFD 017F 0307        NFKC 1E61             NFKD 0073 0307
  "café".equals("cafe\u0301") = false; after NFC both: true; lengths 4 and 5
  normalize("hello", NFC) returns the same String object: true; isNormalized("cafe\u0301", NFC) = false
== data: 5,857 decompositions (3,796 compatibility), 941 composition pairs, CompositionExclusions.txt 81, my full exclusion set 1,120
   the UCD's own Full_Composition_Exclusion list: 1,120 code points, equal to mine: true
== NormalizationTest.txt (Unicode 15.0): 19,074 lines x 5 columns x 4 forms; the JDK got 0 wrong
== 1,112,064 code points (no surrogates), 1,095,035 not in Part 1: the JDK changed 0 of them
== 100,000 random strings x 4 forms (244,012 results differ from the input)
== 10,609,876 checks, 0 failed
== planted bugs in my normalizer: checks that fail (test file + inert code points only; the JDK is not re-run)
  NO_REORDER                  9,586 of 4,761,620 checks fail
  UNSTABLE_REORDER           38,900 of 4,761,620 checks fail
  ONE_LEVEL_DECOMP              222 of 4,761,620 checks fail
  NO_EXCLUSIONS                 824 of 4,761,620 checks fail
  ONLY_FILE_EXCLUSIONS            0 of 4,761,620 checks fail  (no effect, as expected: such pairs never meet a starter)
  ADJACENT_ONLY               5,450 of 4,761,620 checks fail
  BLOCKING_IGNORED            6,610 of 4,761,620 checks fail
  EQUAL_CLASS_NOT_BLOCKED     4,970 of 4,761,620 checks fail
  NO_HANGUL_LVT             107,764 of 4,761,620 checks fail
  COMPAT_IN_NFC              11,436 of 4,761,620 checks fail
```

**What the output shows:**
- **The tour:** `Å` and `Ω` sign change even in NFC (they are singletons, decomposed and never recomposed); `ﬁ` and `½` change only in the K forms; both orders of `a` + dot below + circumflex give the same `ậ` (U+1EAD), because the marks have different classes; Tamil `கொ` (`0B95 0BCA`) is one vowel sign in NFC and `ெ` + `ா` (`0BC6 0BBE`) in NFD, and typing the two halves gives the same NFC; Devanagari `क़` (U+0958) becomes **two** code points even in NFC (an exclusion); `ẛ` (long s with dot) keeps `ſ` in NFD but becomes `ṡ` in NFKC.
- **The data:** 5,857 decompositions (3,796 of them compatibility), 941 composable pairs, and my exclusion set (the file's 81 + singletons + non-starter decompositions) equals the UCD's list exactly.
- **The JDK and mine** pass the official test file and every code point.
- **Why `ONLY_FILE_EXCLUSIONS` fails nothing:** a singleton has a one-code-point decomposition, so there is no pair to compose; and a non-starter decomposition starts with a mark, but composition only combines **onto a starter** (class 0). So in this algorithm those two parts of the exclusion set can never fire. The UCD lists them anyway because the *definition* of "primary composite" and other algorithms (pair tables keyed by any first character, incremental normalizers) need them. This is a 0 that tells you something, not a weak test: the other 9 bugs fail between 222 and 107,764 checks.

**The independent check (`xcheck.py`, Python 3):**

```python
# Independent check for Backend Day 134: the JDK's four forms (dumped by `java NormLab DIR FILE`) against Python's own
# unicodedata.normalize (CPython's C code with its own copy of the Unicode database, version printed below). Usage: python3 xcheck.py FILE
import sys, unicodedata, random
un = lambda h: ''.join(chr(int(x, 16)) for x in h.split())
FORMS = ['NFC', 'NFD', 'NFKC', 'NFKD']
def run(lines):
    bad = 0
    for l in lines:
        f = l.rstrip('\n').split(';'); s = un(f[0])
        for i, form in enumerate(FORMS):
            if unicodedata.normalize(form, s) != un(f[i + 1]): bad += 1
    return bad
L = open(sys.argv[1]).readlines()
print(f'Python {sys.version.split()[0]}, unicodedata {unicodedata.unidata_version}: {run(L)} of {len(L) * 4:,} results differ from the JDK')
random.seed(13401); F = list(L)
for i in random.sample(range(len(F)), 100):              # test of the test: append U+0301 to the JDK's NFD result, which can never be right
    f = F[i].rstrip('\n').split(';'); f[2] += ' 0301'; F[i] = ';'.join(f) + '\n'
print('test of the test: 100 changed results ->', run(F), 'reported')
```

Real output (`python3 xcheck.py dump.txt`):

```text
Python 3.13.5, unicodedata 15.1.0: 0 of 400,000 results differ from the JDK
test of the test: 100 changed results -> 100 reported
```

- Python's data is Unicode **15.1**, the JDK's is 15.0. Comparing Python's assigned characters with the 15.0 `UnicodeData.txt` on this box: 15.1 added **627** characters (U+2FFC to U+2EE5D) and **none** of them has a decomposition, so the two versions normalize everything the same way.

## 4. Timed: what normalizing costs
One run of `java NormTimed.java` (best of 7 rounds of 3,000 calls on strings of about 1,000 characters, after a warm-up):

```text
input                     chars      NFC      NFD     NFKC     NFKD   (ns per char, best of 7 rounds)
ASCII (already NFC)       1,012     0.31     1.32     0.31     1.30
accented, precomposed       870     0.30     6.64     0.66     6.55
accented, decomposed      1,050     9.65     1.56     9.79     1.54
Tamil                     1,100     2.07     6.52     2.10     6.64
Hangul syllables          1,000     1.17    16.18     1.22    15.67
isNormalized(ASCII, NFC): 0.27 ns per char
```

- **Already normalized, ASCII:** about **0.3 ns a character** for NFC: the quick check skips the lookup for low code points and the same `String` comes back (no copy). NFD and NFKD on ASCII cost a bit more (about 1 ns): a different quick-check loop (from memory, the decompose span checks each code point against `minDecompNoCP` and the trie).
- **Decomposed accents to NFC** cost about **10 ns a character**: decompose, reorder, look up pairs, build a new string. Precomposed accents to NFD cost about 6.5–7 ns, and Tamil about 2 ns (NFC) and 6–7 ns (NFD).
- **Hangul to NFD** is the most expensive (about 16 ns): every syllable becomes 2–3 jamo, so the output is 2–3 times longer.
- Across the 3 runs, most cells moved by less than 10%; the biggest moves were ASCII NFC (0.29–0.58 ns), ASCII NFD (0.83–1.32 ns) and decomposed accents to NFD (1.04–1.66 ns). The ranking didn't change. (Six earlier runs while I wrote the program gave the same picture, with one Hangul NFD cell at 23 ns.)
- **My simple equivalent** (boxed `List<Integer>`, a `HashMap` per pair) is much slower than ICU; it's for understanding, not production.

## 5. Patterns in production practice
- **Normalize at the boundary:** convert incoming text (form fields, CSV imports, file names from macOS, which historically used a decomposed form, from memory) to **NFC** once, then store and compare.
- **Identifiers and logins:** NFKC plus case folding (from memory, the PRECIS rules for usernames build on NFKC/NFC), so `ｖｉｇｎｅｓｈ` (full-width) and `vignesh` collide on purpose; reject what remains ambiguous.
- **Search keys:** NFKD, drop the combining marks, lower-case (`résumé` → `resume`); store the key in its own column with an index.
- **Database uniqueness:** a unique index on raw text treats `café` and `cafe + ◌́` as different; normalize before insert, or index the normalized form.
- **Length limits:** normalization can change length in both directions; check `VARCHAR(n)` limits **after** normalizing (and in the unit the database counts: characters or UTF-8 bytes; [Backend Day 39](day-39-text-encodings-unicode-utf8.md)).
- **Don't normalize what must round-trip byte for byte** (passwords before hashing are a judgment call; signatures over text must use the exact bytes that were signed).

## 6. Java built-ins used today, explained
- **`Normalizer.normalize(CharSequence, Form)`** → `NormalizerBase` → `Normalizer2.normalize`: quick-check span, then decompose/reorder/compose into a `StringBuilder`. Time O(n × the longest expansion, at most 18 code points for one character: U+FDFA in NFKD, checked over every code point on the box); extra space O(n). Returns the same `String` when nothing changes.
- **`Normalizer.isNormalized(CharSequence, Form)`:** the quick-check span; O(n), no allocation when the answer is "yes".
- **`String.codePointAt` / `Character.charCount` / `appendCodePoint`:** walk and build by code points, so characters above U+FFFF (`𝅗𝅥` U+1D15E, which decomposes) aren't split into halves ([Backend Day 93](day-93-how-string-and-stringbuilder-work-inside.md)).
- **`Character.getType` / `Character.NON_SPACING_MARK`:** the general category, used to drop marks for a search key; it is **not** the combining class, which the public JDK API doesn't expose ([Backend Day 132](day-132-how-character-gettype-isletter-and-the-unicode-tables-work-inside.md)).
- **`Collections.swap` on an `ArrayList`:** O(1); my reordering is an insertion sort, O(k²) for a run of k marks (k is tiny in real text).
- **`HashMap<Long, Integer>`** with the pair packed as `(first << 21) | second` (21 bits hold any code point): O(1) average lookup ([Backend Day 76](day-76-how-hashmap-works-inside.md)).
- **`Files.readAllLines`:** reads the UCD files as UTF-8 lines; fine for 2 MB.

## 7. Common mistakes
- **Comparing user text with `equals` without normalizing:** `café` from two keyboards differs.
- **Assuming NFC is always shorter or equal:** U+0958 and other exclusions grow; check limits after normalizing.
- **Using NFKC for storage:** it destroys information (`²` → `2`, `ﬁ` → `fi`); use it for keys, keep the original.
- **Sorting marks with an unstable sort** or across starters: two marks of the same class must keep their order (`UNSTABLE_REORDER` fails 38,900 checks).
- **Composing only with the mark right after the starter** (`ADJACENT_ONLY`, 5,450) or ignoring blocking (`BLOCKING_IGNORED`, 6,610; `EQUAL_CLASS_NOT_BLOCKED`, 4,970).
- **Forgetting the exclusions** (`NO_EXCLUSIONS`, 824: U+0958 would be recomposed).
- **One-level decomposition** (`ONE_LEVEL_DECOMP`, 222).
- **Forgetting Hangul LV + T** (`NO_HANGUL_LVT`, 107,764: every syllable with a final consonant stays split).
- **Using compatibility mappings in NFC** (`COMPAT_IN_NFC`, 11,436).
- **Thinking `Character.getType` gives the combining class.**

## 8. Every-corner checklist
- [ ] Four forms: NFD, NFC, NFKD, NFKC; K = also compatibility mappings.
- [ ] Decompose fully (recursively); Hangul by arithmetic.
- [ ] Reorder marks by ccc with a stable sort that stops at starters.
- [ ] Compose onto the last starter; blocked if something between has class 0 or ≥ the mark's.
- [ ] Exclusions: the file's 81 + singletons + non-starter decompositions = 1,120.
- [ ] Hangul L + V and LV + T.
- [ ] The same `String` comes back when it is already normalized.
- [ ] NFC can grow; NFKC loses information.
- [ ] Work in code points, not `char`s.
- [ ] Test with the official `NormalizationTest.txt`.

## 9. Interview questions with answers
1. **Why can `"café".equals("café")` be false?** One is `é` (U+00E9), the other `e` + U+0301; normalize both to NFC (or NFD) first.
2. **NFC vs NFD vs NFKC?** NFD splits into base + ordered marks; NFC recomposes where allowed; NFKC also maps compatibility characters (ligatures, full-width, superscripts) and is lossy.
3. **What is canonical ordering?** Sorting runs of combining marks by their combining class with a stable sort; marks of different classes commute, marks of the same class don't.
4. **What blocks composition?** A character between the starter and the mark with class 0 or a class ≥ the mark's class.
5. **Why are some characters excluded from composition?** Stability and history: script-specific forms (Devanagari nukta letters), characters added after the composition data was frozen, and singletons like the Ångström and Ohm signs, which should normalize to the ordinary letters.
6. **How does the JDK make normalization fast?** One trie lookup per code point to a 16-bit value, a quick-check span that returns the same object for already-normalized text, precomputed full decompositions, and arithmetic for Hangul.
7. **Which form for a database?** NFC for stored text; an extra NFKC-casefolded column for unique usernames or search.
8. **How did you check your normalizer?** Against the official Unicode test file, every code point, 100,000 random strings against the JDK, Python's own `unicodedata`, and 10 planted bugs.

## 10. Scenario-based questions
1. **Two accounts `José` and `José` exist after a mobile app release.** The app sent NFD; normalize usernames to NFKC + case fold before the uniqueness check, migrate existing rows, and add a test with both spellings.
2. **Search for `resume` doesn't find `résumé`.** Build a search key: NFKD, remove `NON_SPACING_MARK`s, lower-case with `Locale.ROOT`; index it.
3. **A `VARCHAR(20)` insert fails only for some Hindi names.** Exclusions like `क़` grow under NFC; validate length after normalizing, and size columns for the normalized form.
4. **A file uploaded from a Mac can't be found by its name typed on Windows.** File names arrived decomposed; normalize names to NFC at the boundary and look up by the normalized name.
5. **A signature check over a JSON field fails after a proxy "cleaned" the text.** Someone normalized the text in between; sign and verify the exact bytes, and never normalize signed content.

## 11. Practice tasks and quick revision
**Practice:** [12 problems](day-134-practice-problems.md): Hangul by arithmetic both ways, canonical ordering, blocking, decomposing and composing with a small table, the exclusion rules, and JDK-based tasks (search keys, canonical vs compatible equivalence, UTF-8 length after NFC, the String fast path), each checked against an independent Python version.

**Quick revision:**
- `normalize` = quick check (same object if yes) → decompose (full, Hangul by arithmetic) → reorder (stable by ccc) → compose (last starter, not blocked, not excluded).
- NFC for storage, NFKC (+ case fold) for keys, NFD to strip accents.
- Exclusions: 81 + singletons + non-starter decompositions = 1,120 (Unicode 15.0).
- NFC can grow; work in code points; test with `NormalizationTest.txt`.

**Related days:** encodings and the forms as concepts in [Backend Day 39](day-39-text-encodings-unicode-utf8.md); strings in depth in [Backend Day 56](day-56-strings-in-depth.md); `String` and `StringBuilder` in [Backend Day 93](day-93-how-string-and-stringbuilder-work-inside.md); `Character.getType` and the Unicode tables in [Backend Day 132](day-132-how-character-gettype-isletter-and-the-unicode-tables-work-inside.md); `HashMap` in [Backend Day 76](day-76-how-hashmap-works-inside.md).

**Revision plan:**
1. Today: decompose `한` and `ậ` by hand, then compose them back.
2. Tomorrow: explain blocking with `a + ̣ + ̂` and with two class-230 marks.
3. In 3 days: practice problems 3, 4 and 8 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
