# Day 36: String Algorithms (KMP, Z-function, rolling hash / Rabin–Karp, and how `String.indexOf` really searches)

## 1. Simple explanation
> **In one line:** string matching finds where a pattern appears in a text; KMP, the Z-function and rolling hashes do it in O(n + m).
>
> **Picture:** finding a word in a book by sliding a cut-out window along each line.

You have a long piece of text (a log file, a book, a DNA string) and a short **pattern** (a word). The question is: **where does the pattern appear?**

**Child-level picture: looking for the word "abab" in a long line of letter tiles.** The simple way is to put a cardboard window that shows 4 tiles at the start, check if it says "abab", and if not, slide the window one tile to the right and check all 4 again. That works, but if you had already matched "aba" before a mismatch, you **forget** everything you just read and start again from scratch.

The clever algorithms today never forget:
- **KMP** (Knuth–Morris–Pratt) prepares a small "memory table" from the pattern. When a mismatch happens, the table says "you've still matched the first 2 letters, carry on from there", so it **never moves backwards in the text**.
- **Z-function** measures, for every position, how many letters there match the start of the string. Glue `pattern + # + text` together and every position with a big enough value is a match.
- **Rolling hash** (Rabin–Karp) turns each window of letters into one number (a "fingerprint"). Sliding the window updates the number in O(1): remove the letter that leaves, add the letter that enters. Compare numbers instead of letters.

```
text:     a b a b a b c a
pattern:      a b a b c a          ← found at index 2
```

Where you meet it at work:
- **Log search:** `grep`, IDE "Find", and log tools search huge texts for a pattern.
- **Plagiarism and duplicate detection:** rolling hashes of every k-word window (fingerprints) find shared passages.
- **rsync and backup tools** use a rolling checksum to find blocks of a file that didn't change, so only the changed parts are sent.
- **Security:** intrusion-detection systems scan network traffic for thousands of attack signatures at once (Aho–Corasick, which is KMP on a trie, Day 32).
- **Bioinformatics:** finding gene sequences in DNA.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Text (n)** | The long string we search in; n = its length |
| **Pattern (m)** | The short string we search for; m = its length |
| **Prefix** | A start piece: "ab" is a prefix of "abcd" |
| **Suffix** | An end piece: "cd" is a suffix of "abcd" |
| **Proper prefix** | A prefix that isn't the whole string |
| **Border** | A string that is both a proper prefix and a suffix ("ab" in "abcab") |
| **Prefix function `pi[i]`** (also called LPS, "longest prefix suffix") | Length of the longest border of `p[0..i]` |
| **Z-array `z[i]`** | Length of the longest piece starting at i that equals a prefix of the string |
| **Hash** | A number computed from a string; equal strings always give equal hashes |
| **Collision** | Two **different** strings with the same hash |
| **Rolling hash** | A hash of a window that can be updated in O(1) when the window slides |
| **Period** | p is a period if `s[i] == s[i + p]` for every valid i ("abcabcab" has period 3) |
| **Prefix function (pi)** | pi[i] = the length of the longest border of `pattern[0..i]` (example: for "aabaaab": [0, 1, 0, 1, 2, 2, 3]) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Match / occurrence** | A place where the pattern appears in the text | "abra" occurs at 0 and 7 in "abracadabra" |
| **Overlapping matches** | Matches that share characters | "aa" in "aaa" at 0 and 1 |
| **Fall back** | Jump to a shorter matched prefix after a mismatch instead of starting over | k: 4 → 2 |
| **Window** | A block of m neighbouring characters we look at, then slide by one | "abra" → "brac" |
| **Separator** | A character placed between two strings that appears in neither | `pat + '\u0000' + text` |
| **Base (B)** | The number each position is multiplied by in a hash, like 10 in decimal | 131 |
| **Modulus (M)** | We keep only the remainder after dividing by M, so numbers stay small | 1,000,000,007 |
| **Horner's rule** | Building a number digit by digit: `h = h · B + c` | "abc" → ((a)·B + b)·B + c |
| **Prime** | A number divisible only by 1 and itself; good for moduli | 10⁹ + 7 |
| **Adversarial input** | Input built on purpose to hit the worst case | a million `a`s |
| **Intrinsic** | A method the JIT replaces with special fast machine code | `indexOf` on x86 |
| **Surrogate pair** | Two `char`s that together make one character outside the basic range | 😀 |
| **Code point** | One real character, whatever its size in `char`s | "a😀b" has 3 |
| **Amortised** | Averaged over the whole run: some steps are slow but the total is small | KMP's fall backs |

## 3. The naive search and why it can be slow
> **In one line:** try every start position and compare character by character: O(n · m) in the worst case.
>
> **Picture:** checking every seat in a stadium to find your friend, starting from scratch at each seat.

```java
public class Naive {  // the whole program: Naive
    // Try every start position i, and compare the pattern char by char
    static int find(String text, String pat) {  // helper find(String text, String pat)
        int n = text.length(), m = pat.length();  // text length and pattern length
        for (int i = 0; i + m <= n; i++) {        // every place the pattern could start
            int j = 0;                            // how many chars matched so far
            while (j < m && text.charAt(i + j) == pat.charAt(j)) j++; // compare until a mismatch
            if (j == m) return i;                 // all m chars matched: found at i
        }                                         // a mismatch throws away everything we learned and slides by 1
        return -1;                                // no start position worked
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(find("hello world", "world")); // 6
        System.out.println(find("aaaaaaaaab", "aaab"));   // 6 (but it re-compared the a's again and again)
        System.out.println(find("abc", "abcd"));          // -1 (pattern longer than text)
    }
}
```
- **Time:** O(n·m) in the worst case, O(n) on typical text (mismatches come early). **Space:** O(1).
- **The bad case:** text = a million `a`s, pattern = 5,000 `a`s then `b`. At every one of the ~10⁶ starts it matches 5,000 chars before failing: about 5·10⁹ comparisons.

**Measured on the box (JDK 21, the range over 3 runs in one JVM):**

| Search | Worst case (10⁶ × `a`, pattern `a`×5000 + `b`) | Random text (10⁶ letters, 20-letter pattern) |
|---|---|---|
| Naive loop above | about 1,000–4,900 ms | about 1 ms |
| `String.indexOf` | about 1,100 ms | under 1 ms |
| KMP | about 3–25 ms | about 1 ms |
| Rabin–Karp | about 9–15 ms | about 6 ms |

So on normal text `indexOf` is the fastest (keep using it!), but on repetitive, adversarial input only the linear algorithms stay fast.

## 4. KMP: never move backwards in the text
> **In one line:** precompute, for each prefix of the pattern, its longest border, so a mismatch reuses what already matched.
>
> **Picture:** a reader who, after a mismatch, remembers how much of the phrase they had already seen, instead of starting over.

**The idea in one line:** after a mismatch, we already know the last k text chars equal `pat[0..k-1]`. The longest border of that piece tells us how much of the pattern **still** matches, so we continue from there instead of from 0.

**Step 1: the prefix function** for pattern `ababca`:

| i | 0 | 1 | 2 | 3 | 4 | 5 |
|---|---|---|---|---|---|---|
| p[i] | a | b | a | b | c | a |
| pi[i] | 0 | 0 | 1 | 2 | 0 | 1 |

`pi[3] = 2` because in "abab", "ab" is both a prefix and a suffix.

**Step 2: the search**, text `abababca`:

| i | text[i] | k before | what happens | k after |
|---|---|---|---|---|
| 0–3 | a b a b | 0→3 | each char matches | 4 |
| 4 | a | 4 | mismatch with p[4] = `c` → fall back to k = pi[3] = 2; then `a` == p[2] | 3 |
| 5 | b | 3 | match | 4 |
| 6 | c | 4 | match | 5 |
| 7 | a | 5 | match → k = 6 = m: **found at 7 − 6 + 1 = 2** | |

Notice that i only went forward. The fall back reused "ab" that we had already read.

```java
import java.util.ArrayList;                       // to collect every match position
import java.util.Arrays;                          // to print the table
import java.util.List;                            // list interface

public class Kmp {  // the whole program: Kmp
    // pi[i] = length of the longest proper prefix of p[0..i] that is also a suffix of p[0..i]
    static int[] prefixFunction(String p) {  // build pi for pattern p in O(m)
        int m = p.length();                       // pattern length
        int[] pi = new int[m];                    // pi[0] = 0: a single char has no proper prefix
        int k = 0;                                // length of the current matched prefix
        for (int i = 1; i < m; i++) {             // extend one char at a time
            while (k > 0 && p.charAt(i) != p.charAt(k)) // the next char doesn't continue the prefix...
                k = pi[k - 1];                    // ...so fall back to the next shorter prefix that is also a suffix
            if (p.charAt(i) == p.charAt(k)) k++;  // it continues: the prefix grows by one
            pi[i] = k;                            // record the answer for position i
        }
        return pi;                                // O(m) total: k goes up at most m times, so it can come down at most m times
    }

    // Every start index where pat occurs in text (overlaps included)
    static List<Integer> search(String text, String pat) {  // every start of pat in text
        List<Integer> hits = new ArrayList<>();   // the answer
        if (pat.isEmpty()) return hits;           // define: no matches for an empty pattern (avoid pat.charAt(0))
        int[] pi = prefixFunction(pat);           // O(m) preparation
        int k = 0;                                // chars of pat matched so far
        for (int i = 0; i < text.length(); i++) { // each text char is read exactly once: i never goes back
            while (k > 0 && text.charAt(i) != pat.charAt(k)) k = pi[k - 1]; // mismatch: keep the longest still-valid prefix
            if (text.charAt(i) == pat.charAt(k)) k++; // match: one more char
            if (k == pat.length()) {              // the whole pattern matched, ending at i
                hits.add(i - k + 1);              // it started k - 1 chars earlier
                k = pi[k - 1];                    // keep going, allowing overlaps ("aa" in "aaa" → 0, 1)
            }
        }
        return hits;                              // O(n + m) in total
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(Arrays.toString(prefixFunction("ababaca"))); // [0, 0, 1, 2, 3, 0, 1]
        System.out.println(Arrays.toString(prefixFunction("aabaaab"))); // [0, 1, 0, 1, 2, 2, 3]
        System.out.println(search("abababab", "abab")); // [0, 2, 4]
        System.out.println(search("ERROR: disk ERROR: net", "ERROR")); // [0, 12]
        System.out.println(search("aaaaaaaaab", "aaab")); // [6]
    }
}
```
- **Time:** O(m) for the table + O(n) for the search = **O(n + m)**, even in the worst case. **Space:** O(m) for `pi`.
- **Why the `while` loop is still linear:** k goes up by at most 1 per text char (n times in total) and every fall back lowers it, so all fall backs together are at most n. The same amortised argument as the monotonic stack (Day 17).

**Dry run: the prefix function of `"aabaaab"`** (k = the current border length)

| i | char | k before | Comparisons and fall-backs | pi[i] |
|---|---|---|---|---|
| 0 | a | | always 0 | 0 |
| 1 | a | 0 | p[0] = a = a ✓ | 1 |
| 2 | b | 1 | p[1] = a ≠ b → k = pi[0] = 0; p[0] = a ≠ b | 0 |
| 3 | a | 0 | p[0] = a ✓ | 1 |
| 4 | a | 1 | p[1] = a ✓ | 2 |
| 5 | a | 2 | p[2] = b ≠ a → k = pi[1] = 1; p[1] = a ✓ | 2 |
| 6 | b | 2 | p[2] = b ✓ | **3** |

The total number of fall-backs is at most the number of increases, so building pi is O(m).

## 5. Z-function: "how much of the start do I see from here?"
> **In one line:** z[i] = how many characters starting at i match the start of the string.
>
> **Picture:** standing at each letter and asking "how much of the opening line do I see from here?".

For `aabxaab`: z = `[0, 1, 0, 0, 3, 1, 0]`. At i = 4 the piece "aab" equals the prefix "aab", so z[4] = 3.

**The trick that makes it O(n):** keep the window [l, r) that reaches furthest right and equals a prefix. For a position i inside it, `s[i..r)` is a copy of `s[i−l..r−l)`, so z[i] is at least `min(r − i, z[i − l])` without comparing anything. Only extend past r by direct comparison, and r never moves left.

```java
import java.util.Arrays;                          // to print arrays

public class ZFunc {  // the whole program: ZFunc
    // z[i] = length of the longest substring starting at i that is also a prefix of s (z[0] is left as 0)
    static int[] zFunction(String s) {  // build z for s in O(n)
        int n = s.length();                       // string length
        int[] z = new int[n];                     // all zeros to start
        int l = 0, r = 0;                         // [l, r) = the rightmost window known to equal a prefix
        for (int i = 1; i < n; i++) {             // every position except 0
            if (i < r) z[i] = Math.min(r - i, z[i - l]); // inside the window: copy the answer from the matching spot near the start
            while (i + z[i] < n && s.charAt(z[i]) == s.charAt(i + z[i])) z[i]++; // try to extend by direct comparison
            if (i + z[i] > r) { l = i; r = i + z[i]; } // this match reaches further right: it becomes the new window
        }
        return z;                                 // O(n): r only moves right, at most n times in total
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(Arrays.toString(zFunction("aabxaab"))); // [0, 1, 0, 0, 3, 1, 0]
        String pat = "aab", text = "baabaab";     // find pat in text
        String s = pat + "\u0000" + text;         // a separator char that appears in neither string
        int[] z = zFunction(s);                   // one O(n + m) pass
        StringBuilder hits = new StringBuilder(); // match positions
        for (int i = pat.length() + 1; i < s.length(); i++) // only positions inside the text
            if (z[i] == pat.length()) hits.append(i - pat.length() - 1).append(' '); // a full pattern starts here
        System.out.println(hits.toString().trim()); // 1 4
    }
}
```
- **Time:** O(n + m). **Space:** O(n + m) for the joined string and the z-array.
- **Why the separator:** it stops a z-value from running past the pattern into the text, so `z[i] == m` means exactly "the pattern starts here". Use a char that can't appear in either string.
- **KMP or Z?** Both are linear and solve the same problems. Many people find Z easier to remember; KMP has the advantage of working on a **stream** (you never need the text all at once).

## 6. Rolling hash and Rabin–Karp
> **In one line:** turn each window into a number, and update it in O(1) as the window slides.
>
> **Picture:** a running fingerprint of the window that changes a little with each step.

**The fingerprint:** treat the string as a number in base B: `hash("abc") = (a·B² + b·B + c) mod M`. Equal strings → equal hashes. Different strings → usually different hashes (with a big prime M, a random collision has chance about 1/M).

**Sliding the window by one** (remove `out`, add `in`):
```
newHash = ((oldHash − out · B^(m−1)) · B + in) mod M        ← O(1)
```

```java
import java.util.ArrayList;                       // to collect matches
import java.util.List;                            // list interface

public class RabinKarp {  // the whole program: RabinKarp
    static final long MOD = 1_000_000_007L;       // a large prime keeps collisions rare
    static final long BASE = 131;                 // bigger than any char we expect in ASCII text

    // Every start index where pat occurs in text
    static List<Integer> search(String text, String pat) {  // every start of pat in text
        List<Integer> hits = new ArrayList<>();   // the answer
        int n = text.length(), m = pat.length();  // lengths
        if (m == 0 || m > n) return hits;         // nothing to find
        long hp = 0, ht = 0, pow = 1;             // pattern hash, window hash, BASE^(m-1)
        for (int i = 0; i < m; i++) {             // hash the pattern and the first window together
            hp = (hp * BASE + pat.charAt(i)) % MOD; // Horner: h = h·B + c
            ht = (ht * BASE + text.charAt(i)) % MOD; // same for the first m chars of the text
            if (i > 0) pow = pow * BASE % MOD;    // ends as BASE^(m-1), the weight of the window's first char
        }
        for (int i = 0; ; i++) {                  // window = text[i .. i+m-1]
            if (ht == hp && text.regionMatches(i, pat, 0, m)) hits.add(i); // equal hashes: confirm char by char
            if (i + m >= n) break;                // no next window
            ht = (ht - text.charAt(i) * pow % MOD + MOD) % MOD; // remove the leaving char (+MOD keeps it ≥ 0)
            ht = (ht * BASE + text.charAt(i + m)) % MOD;       // shift left and add the entering char
        }
        return hits;                              // O(n + m) expected; O(n·m) only if hashes collide everywhere
    }

    // Prefix hashes: compare ANY two substrings in O(1) after O(n) setup
    static long[] h, p;                           // h[i] = hash of s[0..i-1], p[i] = BASE^i
    static void build(String s) {  // helper build(String s)
        int n = s.length();                       // string length
        h = new long[n + 1]; p = new long[n + 1]; // one extra slot for the empty prefix
        p[0] = 1;                                 // BASE^0
        for (int i = 0; i < n; i++) {             // one pass
            h[i + 1] = (h[i] * BASE + s.charAt(i)) % MOD; // extend the prefix hash
            p[i + 1] = p[i] * BASE % MOD;         // next power
        }
    }
    static long hash(int l, int r) {              // hash of s[l..r-1]
        return ((h[r] - h[l] * p[r - l]) % MOD + MOD) % MOD; // cut off the prefix before l
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(search("abracadabra", "abra")); // [0, 7]
        System.out.println(search("aaaaa", "aa"));         // [0, 1, 2, 3]
        build("abcabcab");                        // prefix hashes for one string
        System.out.println(hash(0, 3) == hash(3, 6)); // true: "abc" == "abc"
        System.out.println(hash(0, 3) == hash(1, 4)); // false: "abc" vs "bca"
    }
}
```
- **Search time:** O(n + m) expected. Each hash match is confirmed with `regionMatches` (O(m)), so a wrong answer is impossible; only the time suffers if collisions are frequent. **Space:** O(1) for the search, O(n) for prefix hashes.
- **Prefix hashes** are the real super-power: after O(n) setup, **any** two substrings can be compared in O(1). That turns problems like "longest repeated substring" into binary search + hashing: O(n log n) (Practice Problem 10).
- **Why `% MOD` everywhere and `long`:** `h * BASE` is below 10⁹ · 131 ≈ 1.3·10¹¹, which fits in a `long` but not an `int`. Products of two values below MOD (up to 10¹⁸) still fit in a `long` (max about 9.2·10¹⁸).
- **Anti-hash tests:** in contests (and in security-sensitive code) an attacker who knows your B and M can build collisions. Use a random base (`B = 131 + random`), or two different moduli ("double hashing") and compare both.

## 7. Classic uses of the three tools
> **In one line:** search, period finding, repeated substrings, the shortest palindrome, and comparing substrings fast.
>
> **Picture:** one toolkit, many repair jobs.

| Problem | Tool | How |
|---|---|---|
| Find all occurrences | any of the three | as above |
| Smallest period of s | prefix function | `p = n − pi[n−1]`; s repeats a whole number of times iff `n % p == 0` |
| Shortest palindrome by adding chars in front | prefix function | `pi` of `s + "#" + reverse(s)`: the last value is the longest palindromic prefix |
| Count distinct substrings (small n) | rolling hash | put every substring's hash in a `HashSet`: O(n²) |
| Longest repeated substring | prefix hashes + binary search on the length | O(n log n) |
| String compression check ("abcabc" = "abc"×2) | Z or prefix function | the period trick |
| Many patterns at once (blocked words, signatures) | Aho–Corasick | KMP's fall back links on a trie (Day 32) |

## 8. How it works inside: `String.indexOf`, `contains`, `hashCode`, `regionMatches`
> **In one line:** `indexOf` is a simple loop (with CPU tricks), `hashCode` is a polynomial, and `regionMatches` compares in place.
>
> **Picture:** opening the JDK's own search tool.

**`String.indexOf(String)`:** the JDK does **not** use KMP. For a Latin-1 string, `StringLatin1.indexOf` finds the first char of the pattern with a quick scan, then compares the rest; on a mismatch it moves on to the next start. It's the naive algorithm, tuned. On x86 the JIT replaces it with an **intrinsic** that compares 16 or 32 bytes per instruction (SSE4.2/AVX2), which is why it beat everything on random text in Section 3, yet it is still O(n·m) on adversarial input (1.1 s measured). Why no KMP? Real patterns are short and real text rarely repeats, so the table costs more than it saves.

**`String.contains(s)`** is just `indexOf(s) >= 0`. **`String.split(regex)`** and `Pattern.matcher().find()` use a regex engine with backtracking, which can be even slower in the worst case (see `internals/split-contains-indexof.md`).

**`String.hashCode()`** is a polynomial hash with base 31, without a modulus (it lets `int` overflow wrap). It's computed on the first call and cached in the `hash` field, so later calls are O(1). It is **not** a rolling hash API: Java can't update it for a sliding window, which is why we write our own. And because 31 is fixed and known, collisions are easy to build: `"Aa"` and `"BB"` have the same hash (2112).

**`regionMatches(i, other, j, len)`** compares a region in place, with no new object. `text.substring(i, i + m).equals(pat)` gives the same answer but first copies m chars into a new `String`, which is O(m) extra memory per check.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
public class Inside {  // the whole program: Inside
    // How String.indexOf(pat) behaves (the JDK's Java fallback; the JIT may swap in a faster vectorised version)
    static int myIndexOf(String s, String pat) {  // helper myIndexOf(String s, String pat)
        int n = s.length(), m = pat.length();     // lengths
        if (m == 0) return 0;                     // the empty string is found at index 0
        char first = pat.charAt(0);               // remember the first char
        for (int i = 0; i <= n - m; i++) {        // every possible start
            if (s.charAt(i) != first)             // quick skip: look for the first char...
                while (++i <= n - m && s.charAt(i) != first); // ...without starting a full compare
            if (i <= n - m) {                     // found the first char at i
                int j = i + 1, end = i + m;       // compare the rest
                for (int k = 1; j < end && s.charAt(j) == pat.charAt(k); j++, k++); // stop at the first difference
                if (j == end) return i;           // the whole pattern matched
            }
        }
        return -1;                                // not found. Worst case O(n·m), no extra memory
    }

    // How String.hashCode() works: s[0]·31^(n-1) + ... + s[n-1], computed once and cached
    static class MyString {  // a tiny String with a cached hash
        final char[] value;                       // the characters
        int hash;                                 // 0 = "not computed yet" (the JDK also keeps a hashIsZero flag)
        MyString(String s) { value = s.toCharArray(); } // copy the chars in
        public int hashCode() {  // the same formula as String.hashCode
            int h = hash;                         // cached value?
            if (h == 0) {                         // first call: compute it
                for (char c : value) h = 31 * h + c; // Horner's rule with base 31, overflow wraps silently
                hash = h;                         // cache it: later calls are O(1)
            }
            return h;                             // O(n) the first time, O(1) after
        }
    }

    // How a.regionMatches(i, b, j, len) works: compare len chars starting at a[i] and b[j]
    static boolean myRegionMatches(String a, int i, String b, int j, int len) {  // helper myRegionMatches(String a, int i, String b, int j, int len)
        if (i < 0 || j < 0 || i + len > a.length() || j + len > b.length()) return false; // out of range: no match
        for (int k = 0; k < len; k++)             // compare char by char
            if (a.charAt(i + k) != b.charAt(j + k)) return false; // first difference ends it
        return true;                              // O(len), no new String is created (unlike substring().equals())
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(myIndexOf("log: ERROR disk", "ERROR") + " " + "log: ERROR disk".indexOf("ERROR")); // 5 5
        System.out.println(myIndexOf("abc", "") + " " + "abc".indexOf(""));   // 0 0
        System.out.println(new MyString("hello").hashCode() + " " + "hello".hashCode()); // 99162322 99162322
        System.out.println(myRegionMatches("abracadabra", 7, "abra", 0, 4) + " " + "abracadabra".regionMatches(7, "abra", 0, 4)); // true true
    }
}
```
**Output:**
```
5 5
0 0
99162322 99162322
true true
```

| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `s.indexOf(pat)` | `myIndexOf` | O(n·m) worst, about O(n) typical | O(1) |
| `s.contains(pat)` | `myIndexOf(...) >= 0` | same as `indexOf` | O(1) |
| `s.hashCode()` | `MyString.hashCode` | O(n) first call, O(1) after | O(1) (one cached `int`) |
| `a.regionMatches(i, b, j, len)` | `myRegionMatches` | O(len) | O(1) |
| `a.substring(i, j).equals(b)` | (copy, then compare) | O(j − i) | O(j − i) |

## 9. Which one should I use?
> **In one line:** for one search use `indexOf`; for guaranteed linear time use KMP or Z; for many substring comparisons use hashes.
>
> **Picture:** a screwdriver, a power drill, or a full workshop.

| Situation | Use |
|---|---|
| Everyday code, one search, normal text | `String.indexOf` / `contains` |
| Repetitive or attacker-controlled input, or a hard time limit | KMP or Z (guaranteed O(n + m)) |
| Text arrives as a stream (bytes from a socket) | KMP (needs only the pattern table and k) |
| Compare many substrings of one string, "longest repeated", 2D patterns | Rolling hash with prefix arrays |
| Period, borders, shortest palindrome | Prefix function |
| Many patterns at once | Aho–Corasick (or a trie walk from each position for short patterns) |

## 10. Complexity summary
> **In one line:** how much time and memory each string matching operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Algorithm | Time | Extra space |
|-----------|------|-------------|
| Naive / `indexOf` | O(n·m) worst, O(n) typical | O(1) |
| KMP | O(n + m) always | O(m) |
| Z-function search | O(n + m) always | O(n + m) |
| Rabin–Karp (with check) | O(n + m) expected, O(n·m) worst | O(1) |
| Prefix hashes: build, then compare two substrings | O(n), then O(1) each | O(n) |
| Longest repeated substring (binary search + hash) | O(n log n) expected | O(n) |

## 11. Common mistakes
> **In one line:** the bugs people really make with string matching, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Resetting k to 0 after a match in KMP.** Set `k = pi[k − 1]`, or overlapping matches ("aa" in "aaa") are missed.
2. **Off-by-one in the prefix function:** the loop starts at i = 1, and `pi[0]` is always 0.
3. **Using `if` instead of `while` for the fall back.** One fall back may not be enough; keep falling back until a char matches or k = 0.
4. **No separator (or a separator that occurs in the text) in Z-search**, so z-values run across the boundary.
5. **Negative hashes:** `(h − x) % M` can be negative in Java. Add M before the final `% M`.
6. **`int` overflow in hashing:** `h * BASE` must be `long`.
7. **Trusting a hash match without checking**, then reporting a false match after a collision. Confirm with `regionMatches`, or use double hashing when an occasional mistake is acceptable and you've said so.
8. **Using `String.hashCode()` as a rolling hash.** It can't slide, and collisions are trivial to build.
9. **`substring` in a loop** to compare windows: O(m) memory and time per window. Use indexes and `regionMatches` or hashes.

### Every-corner checklist (run through it before you say "done")
- **Empty pattern:** `"abc".indexOf("")` is 0, and there are n + 1 empty matches. Decide what your function returns (many specs say 0). An empty text with a non-empty pattern gives −1.
- **The pattern longer than the text:** return −1 at once (and avoid a negative loop bound `n − m`).
- **Overlapping matches:** "aa" in "aaaa" occurs 3 times (positions 0, 1, 2). After a match, KMP continues from `pi[m − 1]`, not from 0.
- **Separators in Z-search:** `pattern + '#' + text` needs a character that can appear in neither. With arbitrary characters, compute Z on the pattern and the text separately, or cap the z values at m.
- **Hash safety:** use a large prime modulus (around 10⁹ + 7, or two moduli). Keep values non-negative (`((h % M) + M) % M`), compute products in `long`, and confirm matches with `regionMatches`.
- **Unicode:** `char`-based algorithms treat an emoji as 2 characters, so normalise or use code points if needed.
- **Case:** case-insensitive search should lower-case both strings with `Locale.ROOT` first, or use `regionMatches(true, ...)`.

### More corners (checked in the runnable sections below)
- **Overlaps after a match:** continue from `pi[k − 1]`, not 0 (13b, trace 3).
- **`while`, not `if`:** one fall back can leave a wrong state and even report a false match (13b, trace 4).
- **Z without a separator** misses matches (13b, trace 6).
- **Negative remainders:** Java's `%` keeps the sign, and the rolling subtraction is negative about half the time (13b, trace 7).
- **Small moduli collide a lot:** confirm every hash match (13b, trace 8).
- **Emoji and locales:** `length()` counts `char`s, not characters; lower-case keys with `Locale.ROOT` (13c).

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about string matching, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is the worst case of `String.indexOf`, and why doesn't Java use KMP?** O(n·m). Real patterns are short and real text rarely repeats, so the simple scan with CPU vector instructions is faster in practice; KMP's table setup would cost more than it saves.
2. **Explain the prefix function.** `pi[i]` is the length of the longest proper prefix of `p[0..i]` that is also a suffix. It tells KMP how much of the pattern still matches after a mismatch.
3. **Why is KMP O(n + m) when it has a `while` inside a `for`?** k rises by at most 1 per character and each fall back lowers it, so the total number of fall backs is at most the total number of rises: amortised O(n).
4. **What does the Z-array store?** z[i] = length of the longest substring starting at i that equals a prefix of the string.
5. **How does Rabin–Karp avoid comparing every window char by char?** It compares hashes (O(1) each, updated in O(1) per slide) and only checks characters when the hashes are equal.
6. **What is a hash collision, and how do you deal with it?** Two different strings with equal hashes. Confirm matches by comparing chars, use a large prime modulus, a random base, or two moduli.
7. **How do you find the smallest period of a string?** `p = n − pi[n − 1]`. The string is an exact repetition of its first p chars iff `n % p == 0`.
8. **How would you find the longest substring that appears twice?** Binary search on the length L; for each L, put all window hashes in a `HashSet` and check for a repeat. O(n log n). (A suffix array is the other classic answer.)
9. **How do you search for 10,000 patterns at once?** Aho–Corasick: a trie of all patterns with KMP-style failure links, one pass over the text, O(n + total pattern length + matches).
10. **Why use `regionMatches` instead of `substring().equals()`?** It compares in place without creating a new `String`, so no O(m) copy per check.

11. **What goes wrong if KMP uses `if` instead of `while` to fall back?** After one fall back the next pattern char may still not match, so k is wrong; the search can miss matches or report false ones (13b, trace 4).
12. **Why does Z copy `min(r − i, z[i − l])` and not just `z[i − l]`?** Beyond r we know nothing yet; the copy is only guaranteed up to the window's end, and the loop extends past it by comparing (13b, trace 5).
13. **Why add MOD before taking `%` in a rolling hash?** Java's `%` keeps the sign of the left side, so `(h − x) % M` is negative about half the time (13b, trace 7).
14. **How likely is a collision with a good modulus?** About 1/M per comparison for random text; with M = 101 we saw 794 colliding pairs among 79,800, with 10⁹ + 7 you would expect almost none (13b, trace 8).
15. **Why can `StringBuilder.reverse()` be trusted with emoji but a manual char swap cannot?** `reverse` puts each surrogate pair back in order; a plain swap flips the two halves and breaks the character (13c).
16. **How do you search case-insensitively without copying the text?** `regionMatches(true, …)` at each position, or lower-case both strings once with `Locale.ROOT` (13c).

## 13. Scenario-based questions
> **In one line:** real work situations where string matching decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"Our log viewer freezes when someone searches for a long string of repeated characters in a log full of padding characters."**
   That's exactly the `indexOf` worst case: O(n·m) on repetitive text (Section 3 measured 1.1 s for 1 MB). Switch to KMP for user-supplied patterns longer than a few dozen chars, or cap the pattern length. Since the text is streamed from disk, KMP also lets you search chunk by chunk without loading the whole file.
2. **"We need to detect which uploaded documents share long passages with existing ones, across 2 million documents."**
   Comparing every pair is impossible. Fingerprint each document: take the rolling hash of every window of k words, keep a sample (for example the minimum hash in each group of w windows, called "winnowing"), and store fingerprint → document ids in an index. Documents sharing many fingerprints are candidates; only those get a detailed comparison.
3. **"A service sends a 2 GB file to a backup server every night, though only a few KB change."**
   Use the rsync idea: the server sends hashes of fixed-size blocks; the client slides a rolling checksum over its file one byte at a time and looks each value up in a hash set of the server's blocks. Matching blocks are sent as references, and only the unmatched bytes travel. The O(1) roll is what makes checking every byte offset affordable.
4. **"A web firewall checks each request body against 5,000 attack signatures with `contains`, and latency doubled."**
   That's 5,000 scans per request. Build an Aho–Corasick automaton once (a trie with failure links, the multi-pattern version of KMP) and scan each body in a single pass, whatever the number of signatures.
5. **"A deduplication job keys records by `name.hashCode()` and occasionally merges two different customers."**
   `String.hashCode()` is a 32-bit hash with a fixed base; collisions are guaranteed at scale (for example `"Aa"` and `"BB"`). A hash can **find candidates**, but equality must be decided by comparing the actual values (or by a cryptographic hash like SHA-256 if you only store hashes).
6. **"Our DNA tool must find the longest sequence that appears at least twice in a 10⁶-letter genome, and the O(n²) version runs for hours."**
   Binary search on the length L, and for each L hash all windows of length L with prefix hashes into a `HashSet` (O(n) per L). That's O(n log n) in total, seconds instead of hours. Confirm the final answer by comparing characters, or use double hashing.
7. **"A chat filter must find the first occurrence of any of 10,000 banned words in each message."**
   Build Aho–Corasick once: a trie of all the words (Day 32) plus "failure links" that work like KMP's prefix function, so the text is read once and never backs up. O(total word length) to build, then O(message length + matches) per message, independent of the number of words.
8. **"Two data centres want to check that their copies of a 1 MB config blob are identical without sending the whole blob. Someone suggests comparing `String.hashCode()` values."**
   `hashCode()` (and any simple polynomial rolling hash) is easy to collide on purpose ("Aa" and "BB" already collide). Compare a cryptographic hash such as SHA-256 (`MessageDigest`), which nobody can practically collide. Rolling hashes are great for searching, not for security or integrity checks.

9. **"The log scanner counts 'ERRORERROR' as one ERROR-ERROR pair but misses overlapping keys like 'aaa' for 'aa'."**
   After a match the code reset k to 0 (13b, trace 3). Continue from `pi[m − 1]`.
10. **"A hand-written KMP passed all unit tests but flagged a match in production text where there is none."**
    The fall back used `if` instead of `while` (13b, trace 4). Add a randomized test that compares against `indexOf` on small two-letter strings: it finds this in a second.
11. **"Our Rabin–Karp sometimes throws ArrayIndexOutOfBounds when hashes are used as table indexes."**
    The rolled hash went negative because `%` kept the sign (13b, trace 7). Add MOD before the final `%`.
12. **"User names with emoji are cut in half when we reverse or truncate them."**
    The code worked on `char`s, so it split surrogate pairs (13c). Use `StringBuilder.reverse()`, `codePointCount` and `offsetByCodePoints` for text that users type.

## 13b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print KMP, Z and rolling hashes step by step, with their traps.
>
> **Picture:** a slow-motion replay of a match: every pass shown frame by frame.

Eight small runs that print what the string algorithms do inside: the prefix function and KMP step by step, the Z window, a rolling hash, and the traps from section 11 shown live.

```java
import java.util.*;                                            // lists, random

public class Day36Trace {                                      // eight small traces of the string ideas in this note
    static int[] pi(String p) { int m = p.length(); int[] pi = new int[m]; int k = 0; for (int i = 1; i < m; i++) { while (k > 0 && p.charAt(i) != p.charAt(k)) k = pi[k - 1]; if (p.charAt(i) == p.charAt(k)) k++; pi[i] = k; } return pi; } // section 4
    static List<Integer> kmp(String t, String p, boolean resetToZero, boolean ifNotWhile) { // KMP with two switchable bugs
        List<Integer> hits = new ArrayList<>(); int[] pi = pi(p); int k = 0; // table and matched length
        for (int i = 0; i < t.length(); i++) {                 // each text char once
            if (ifNotWhile) { if (k > 0 && t.charAt(i) != p.charAt(k)) k = pi[k - 1]; } else while (k > 0 && t.charAt(i) != p.charAt(k)) k = pi[k - 1]; // fall back once, or as often as needed
            if (t.charAt(i) == p.charAt(k)) k++;               // match
            if (k == p.length()) { hits.add(i - k + 1); k = resetToZero ? 0 : pi[k - 1]; } // found
        }
        return hits;                                           // every start
    }
    static List<Integer> naive(String t, String p) { List<Integer> h = new ArrayList<>(); for (int i = 0; i + p.length() <= t.length(); i++) if (t.startsWith(p, i)) h.add(i); return h; } // the plain answer

    public static void main(String[] args) {                   // run the eight traces
        System.out.println("Trace 1: the prefix function of \"aabaaab\" (section 4 dry run)"); // header
        String p = "aabaaab"; int[] tab = new int[p.length()]; int k = 0; // build it while printing
        for (int i = 1; i < p.length(); i++) { StringBuilder sb = new StringBuilder("  i=" + i + " '" + p.charAt(i) + "' k=" + k); while (k > 0 && p.charAt(i) != p.charAt(k)) { sb.append(" fall back to ").append(tab[k - 1]); k = tab[k - 1]; } if (p.charAt(i) == p.charAt(k)) k++; tab[i] = k; System.out.println(sb + " -> pi=" + k); } // one row per i
        System.out.println("  pi = " + Arrays.toString(tab));   // [0, 1, 0, 1, 2, 2, 3]

        System.out.println("Trace 2: KMP over \"abababca\" looking for \"ababca\"");  // header
        String t = "abababca", q = "ababca"; int[] pq = pi(q); k = 0; // section 4 example
        for (int i = 0; i < t.length(); i++) { int before = k; while (k > 0 && t.charAt(i) != q.charAt(k)) k = pq[k - 1]; if (t.charAt(i) == q.charAt(k)) k++; System.out.println("  i=" + i + " '" + t.charAt(i) + "' k " + before + " -> " + k + (k == q.length() ? "  found at " + (i - k + 1) : "")); if (k == q.length()) k = pq[k - 1]; } // k per step

        System.out.println("Trace 3: resetting k to 0 after a match loses overlaps"); // header
        System.out.println("  \"aa\" in \"aaaa\": right " + kmp("aaaa", "aa", false, false) + ", reset to 0 " + kmp("aaaa", "aa", true, false)); // 0 1 2 vs 0 2

        System.out.println("Trace 4: 'if' instead of 'while' for the fall back");    // header
        Random rnd = new Random(36); String bt = null, bp = null; // search for a small counterexample
        while (bt == null) { StringBuilder a = new StringBuilder(), b = new StringBuilder(); for (int i = 0; i < 8; i++) a.append((char) ('a' + rnd.nextInt(2))); for (int i = 0; i < 4; i++) b.append((char) ('a' + rnd.nextInt(2))); if (!kmp(a.toString(), b.toString(), false, true).equals(naive(a.toString(), b.toString()))) { bt = a.toString(); bp = b.toString(); } } // until 'if' disagrees
        System.out.println("  text \"" + bt + "\", pattern \"" + bp + "\" (pi " + Arrays.toString(pi(bp)) + "): while " + kmp(bt, bp, false, false) + ", if " + kmp(bt, bp, false, true)); // the difference

        System.out.println("Trace 5: the Z window [l, r) for \"aabxaab\"");          // header
        String s = "aabxaab"; int n = s.length(); int[] z = new int[n]; int l = 0, r = 0; // section 5 example
        for (int i = 1; i < n; i++) { String how = i < r ? "copy min(r-i, z[i-l]) = " + Math.min(r - i, z[i - l]) : "outside window"; if (i < r) z[i] = Math.min(r - i, z[i - l]); while (i + z[i] < n && s.charAt(z[i]) == s.charAt(i + z[i])) z[i]++; if (i + z[i] > r) { l = i; r = i + z[i]; } System.out.println("  i=" + i + " " + how + " -> z=" + z[i] + ", window [" + l + "," + r + ")"); } // one row per i

        System.out.println("Trace 6: Z-search with and without a separator");       // header
        for (String sep : new String[]{"\u0000", ""}) { String pat = "aa", txt = "aaa", js = pat + sep + txt; int[] zz = new int[js.length()]; int L = 0, Rr = 0; for (int i = 1; i < js.length(); i++) { if (i < Rr) zz[i] = Math.min(Rr - i, zz[i - L]); while (i + zz[i] < js.length() && js.charAt(zz[i]) == js.charAt(i + zz[i])) zz[i]++; if (i + zz[i] > Rr) { L = i; Rr = i + zz[i]; } } // z of the joined string
            List<Integer> hits = new ArrayList<>(); for (int i = pat.length() + sep.length(); i < js.length(); i++) if (zz[i] == pat.length()) hits.add(i - pat.length() - sep.length()); System.out.println("  " + (sep.isEmpty() ? "no separator: " : "with separator: ") + "z=" + Arrays.toString(zz) + " -> hits " + hits); } // missing hits without it

        System.out.println("Trace 7: sliding a hash window, and the negative-modulo trap"); // header
        long MOD = 1_000_000_007L, B = 131; String tx = "abracadabra"; int m = 4; long h = 0, pow = 1; for (int i = 0; i < m; i++) { h = (h * B + tx.charAt(i)) % MOD; if (i > 0) pow = pow * B % MOD; } // first window
        for (int i = 0; i + m <= tx.length(); i++) { long direct = 0; for (int j = i; j < i + m; j++) direct = (direct * B + tx.charAt(j)) % MOD; System.out.println("  window \"" + tx.substring(i, i + m) + "\" rolled " + h + " direct " + direct); // compare with a fresh hash
            if (i + m >= tx.length()) break; h = (h - tx.charAt(i) * pow % MOD + MOD) % MOD; h = (h * B + tx.charAt(i + m)) % MOD; } // roll

        System.out.println("  Java: (5 - 7) % 13 = " + ((5 - 7) % 13) + ", but ((5 - 7) % 13 + 13) % 13 = " + (((5 - 7) % 13 + 13) % 13)); // % keeps the sign of the left side
        Random r7 = new Random(77); int neg = 0; StringBuilder big = new StringBuilder(); for (int i = 0; i < 1020; i++) big.append((char) ('a' + r7.nextInt(26))); long hh = 0, pw = 1; for (int i = 0; i < 20; i++) { hh = (hh * B + big.charAt(i)) % MOD; if (i > 0) pw = pw * B % MOD; } // a 20-letter window over random text
        for (int i = 0; i + 20 < big.length(); i++) { long minus = (hh - big.charAt(i) * pw % MOD) % MOD; if (minus < 0) neg++; hh = ((minus + MOD) % MOD * B + big.charAt(i + 20)) % MOD; } // how often the subtraction goes negative
        System.out.println("  over 1000 slides of a 20-letter window, (h - out*pow) % MOD was negative " + neg + " times"); // why +MOD is needed
        System.out.println("Trace 8: collisions are real: check the characters");   // header
        System.out.println("  \"Aa\".hashCode() = " + "Aa".hashCode() + ", \"BB\".hashCode() = " + "BB".hashCode()); // the classic pair
        long smallMod = 101; Map<Long, String> seen = new HashMap<>(); int falseHits = 0, pairs = 0; String[] words = new String[400]; Random r2 = new Random(7); // a tiny modulus makes collisions common
        for (int i = 0; i < 400; i++) { StringBuilder w = new StringBuilder(); for (int j = 0; j < 5; j++) w.append((char) ('a' + r2.nextInt(26))); words[i] = w.toString(); } // 400 random words
        for (int i = 0; i < 400; i++) for (int j = i + 1; j < 400; j++) { long h1 = 0, h2 = 0; for (char c : words[i].toCharArray()) h1 = (h1 * B + c) % smallMod; for (char c : words[j].toCharArray()) h2 = (h2 * B + c) % smallMod; if (h1 == h2) { pairs++; if (!words[i].equals(words[j])) falseHits++; } } // equal hashes vs equal words
        System.out.println("  mod 101: " + pairs + " equal-hash pairs among 400 words, " + falseHits + " of them different words (about 1/101 of 79,800 pairs)"); // why we confirm
    }
}
```
```text
Trace 1: the prefix function of "aabaaab" (section 4 dry run)
  i=1 'a' k=0 -> pi=1
  i=2 'b' k=1 fall back to 0 -> pi=0
  i=3 'a' k=0 -> pi=1
  i=4 'a' k=1 -> pi=2
  i=5 'a' k=2 fall back to 1 -> pi=2
  i=6 'b' k=2 -> pi=3
  pi = [0, 1, 0, 1, 2, 2, 3]
Trace 2: KMP over "abababca" looking for "ababca"
  i=0 'a' k 0 -> 1
  i=1 'b' k 1 -> 2
  i=2 'a' k 2 -> 3
  i=3 'b' k 3 -> 4
  i=4 'a' k 4 -> 3
  i=5 'b' k 3 -> 4
  i=6 'c' k 4 -> 5
  i=7 'a' k 5 -> 6  found at 2
Trace 3: resetting k to 0 after a match loses overlaps
  "aa" in "aaaa": right [0, 1, 2], reset to 0 [0, 2]
Trace 4: 'if' instead of 'while' for the fall back
  text "aababaab", pattern "aaab" (pi [0, 1, 2, 0]): while [], if [4]
Trace 5: the Z window [l, r) for "aabxaab"
  i=1 outside window -> z=1, window [1,2)
  i=2 outside window -> z=0, window [1,2)
  i=3 outside window -> z=0, window [3,3)
  i=4 outside window -> z=3, window [4,7)
  i=5 copy min(r-i, z[i-l]) = 1 -> z=1, window [4,7)
  i=6 copy min(r-i, z[i-l]) = 0 -> z=0, window [4,7)
Trace 6: Z-search with and without a separator
  with separator: z=[0, 1, 0, 2, 2, 1] -> hits [0, 1]
  no separator: z=[0, 4, 3, 2, 1] -> hits [1]
Trace 7: sliding a hash window, and the negative-modulo trap
  window "abra" rolled 219761636 direct 219761636
  window "brac" rolled 222282078 direct 222282078
  window "raca" rolled 257960057 direct 257960057
  window "acad" rolled 219776573 direct 219776573
  window "cada" rolled 224238823 direct 224238823
  window "adab" rolled 219793732 direct 219793732
  window "dabr" rolled 226486669 direct 226486669
  window "abra" rolled 219761636 direct 219761636
  Java: (5 - 7) % 13 = -2, but ((5 - 7) % 13 + 13) % 13 = 11
  over 1000 slides of a 20-letter window, (h - out*pow) % MOD was negative 509 times
Trace 8: collisions are real: check the characters
  "Aa".hashCode() = 2112, "BB".hashCode() = 2112
  mod 101: 794 equal-hash pairs among 400 words, 794 of them different words (about 1/101 of 79,800 pairs)
```
**What to notice:**
- Trace 1: this is the dry run of section 4, printed by the program. Only i = 2 and i = 5 fall back.
- Trace 2: the text index i only moves forward. At i = 4 the mismatch drops k from 4 to 2 and then the `a` matches, so k becomes 3; the pattern is found at 2.
- Trace 3: resetting k to 0 after a match finds `aa` in `aaaa` only at 0 and 2; the right fall back `pi[k − 1]` also finds 1.
- Trace 4: with `if` instead of `while`, a single fall back leaves a wrong k, and the search reported a match at 4 that does not exist.
- Trace 5: at i = 5 and 6 the answer is copied from inside the window [4, 7) without any comparison: that is what makes Z linear.
- Trace 6: without a separator, z-values run from the pattern into the text (z = 4, 3) and the match at 0 is missed.
- Trace 7: every rolled hash equals the hash computed from scratch. Java's `%` keeps the sign of the left side, and over 1000 slides the subtraction went negative 509 times: always add MOD before the final `%`.
- Trace 8: `"Aa"` and `"BB"` share a hash. With a tiny modulus, 794 pairs of different words had equal hashes, which is why a hash match must be confirmed character by character.

## 13c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the other string built-ins this note mentions, rebuilt as simple code and checked against the JDK.
>
> **Picture:** opening a toy to see the gears inside, then closing it again.

Section 8 rebuilt `indexOf`, `contains`, `hashCode` and `regionMatches`. Here are the other string built-ins the note mentions, written as simple code and checked against the JDK on 500 random cases each, using text with capital letters and emoji.

```java
import java.util.*;                                            // Random, Locale

public class Day36Builtins {                                   // simple versions of the other string built-ins this note mentions, checked against the JDK
    static Random rnd = new Random(3636);                      // fixed seed

    static int myLastIndexOf(String s, String p) { for (int i = s.length() - p.length(); i >= 0; i--) if (s.startsWith(p, i)) return i; return -1; } // String.lastIndexOf: try starts from the right
    static boolean myStartsWith(String s, String p, int off) { if (off < 0 || off + p.length() > s.length()) return false; for (int k = 0; k < p.length(); k++) if (s.charAt(off + k) != p.charAt(k)) return false; return true; } // String.startsWith(p, offset)
    static boolean myRegionIgnoreCase(String a, int i, String b, int j, int len) { // regionMatches(true, ...): compare after case folding
        if (i < 0 || j < 0 || i + len > a.length() || j + len > b.length()) return false; // out of range
        for (int k = 0; k < len; k++) { char x = a.charAt(i + k), y = b.charAt(j + k); if (x == y) continue; char ux = Character.toUpperCase(x), uy = Character.toUpperCase(y); if (ux == uy) continue; if (Character.toLowerCase(ux) == Character.toLowerCase(uy)) continue; return false; } // upper, then lower, like the JDK
        return true;                                           // all equal ignoring case
    }
    static String myReverse(String s) {                        // StringBuilder.reverse: reverse chars, but keep surrogate pairs (emoji) in order
        char[] c = s.toCharArray(); for (int i = 0, j = c.length - 1; i < j; i++, j--) { char t = c[i]; c[i] = c[j]; c[j] = t; } // plain reverse
        for (int i = 0; i + 1 < c.length; i++) if (Character.isLowSurrogate(c[i]) && Character.isHighSurrogate(c[i + 1])) { char t = c[i]; c[i] = c[i + 1]; c[i + 1] = t; i++; } // fix pairs that got flipped
        return new String(c);                                  // the reversed text
    }
    static int myCodePointCount(String s) { int n = 0; for (int i = 0; i < s.length(); i++) { n++; if (Character.isHighSurrogate(s.charAt(i)) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) i++; } return n; } // String.codePointCount(0, length)
    static String myRepeat(String s, int k) { StringBuilder sb = new StringBuilder(s.length() * k); for (int i = 0; i < k; i++) sb.append(s); return sb.toString(); } // String.repeat

    static String rand() { String al = "abAB\uD83D\uDE00"; StringBuilder sb = new StringBuilder(); int L = rnd.nextInt(8); for (int i = 0; i < L; i++) { int c = rnd.nextInt(5); if (c == 4) sb.append("\uD83D\uDE00"); else sb.append(al.charAt(c)); } return sb.toString(); } // letters, capitals and an emoji (two chars)

    public static void main(String[] args) {                   // 500 random cases for each built-in
        int last = 0, sw = 0, ric = 0, rev = 0, cpc = 0, rep = 0; // agreements
        for (int t = 0; t < 500; t++) {                        // one case
            String s = rand(), p = rnd.nextBoolean() ? "a" : "ab"; int off = rnd.nextInt(10) - 1; // text, a short pattern, an offset (sometimes bad)
            if (myLastIndexOf(s, p) == s.lastIndexOf(p)) last++; if (myStartsWith(s, p, off) == s.startsWith(p, off)) sw++; // lastIndexOf, startsWith
            String b = rand(); int i = rnd.nextInt(5), j = rnd.nextInt(5), len = rnd.nextInt(4); if (myRegionIgnoreCase(s, i, b, j, len) == s.regionMatches(true, i, b, j, len)) ric++; // ignore-case regions
            if (myReverse(s).equals(new StringBuilder(s).reverse().toString())) rev++; // reverse keeps emoji whole
            if (myCodePointCount(s) == s.codePointCount(0, s.length())) cpc++; // code points
            int k = rnd.nextInt(4); if (myRepeat(p, k).equals(p.repeat(k))) rep++; // repeat
        }
        System.out.println("String.lastIndexOf: " + last + "/500"); // results
        System.out.println("String.startsWith(p, offset): " + sw + "/500"); // results
        System.out.println("regionMatches(ignoreCase = true): " + ric + "/500"); // results
        System.out.println("StringBuilder.reverse (emoji kept whole): " + rev + "/500"); // results
        System.out.println("String.codePointCount: " + cpc + "/500"); // results
        System.out.println("String.repeat: " + rep + "/500"); // results
        String e = "a\uD83D\uDE00b"; System.out.println("\"a😀b\".length() = " + e.length() + ", codePointCount = " + e.codePointCount(0, e.length())); // an emoji is 2 chars
        System.out.println("\"TITLE\".toLowerCase(Locale.ROOT) = " + "TITLE".toLowerCase(Locale.ROOT) + ", in Turkish: " + "TITLE".toLowerCase(Locale.forLanguageTag("tr"))); // why Locale.ROOT
    }
}
```
```text
String.lastIndexOf: 500/500
String.startsWith(p, offset): 500/500
regionMatches(ignoreCase = true): 500/500
StringBuilder.reverse (emoji kept whole): 500/500
String.codePointCount: 500/500
String.repeat: 500/500
"a😀b".length() = 4, codePointCount = 3
"TITLE".toLowerCase(Locale.ROOT) = title, in Turkish: tıtle
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `s.lastIndexOf(p)` | tries start positions from the right | O(n·m) worst | O(1) |
| `s.startsWith(p, off)` | range check, then compares characters from `off` | O(m) | O(1) |
| `regionMatches(true, i, b, j, len)` | compares each pair after upper-casing, then lower-casing | O(len) | O(1) |
| `new StringBuilder(s).reverse()` | reverses the chars, then puts each surrogate pair (emoji) back in order | O(n) | O(n) |
| `s.codePointCount(0, n)` | counts characters, treating a surrogate pair as one | O(n) | O(1) |
| `s.repeat(k)` | one array of n · k chars, filled by copying | O(n · k) | O(n · k) |

**Worth remembering:** an emoji is 2 `char`s (`"a😀b".length()` is 4), and lower-casing `"TITLE"` in a Turkish locale gives a dotless `ı`. Use `Locale.ROOT` for keys and code points when the text may contain emoji.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that string matching becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Find the Index of the First Occurrence in a String (28), Repeated Substring Pattern (459), Rotate String (796).
- Shortest Palindrome (214), Longest Happy Prefix (1392), Repeated String Match (686).
- Longest Duplicate Substring (1044), Repeated DNA Sequences (187), Distinct Echo Substrings (1316).
- Sum of Scores of Built Strings (2223, Z-function), Find All Anagrams in a String (438, sliding counts as a "hash").

**Practice:** solve [day-36-practice-problems.md](day-36-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Naive / `indexOf`: O(n·m) worst (1.1 s measured on 1 MB of `a`s), but fastest on normal text.
- KMP: `pi[i]` = longest border of `p[0..i]`; on a mismatch `k = pi[k − 1]`; after a match `k = pi[k − 1]` (overlaps). O(n + m), never moves back in the text.
- Z: z[i] = match length with the prefix; keep the rightmost window [l, r); search with `pat + sep + text`.
- Rolling hash: `h = h·B + c (mod M)`; slide by removing `out·B^(m−1)`; always add M before `% M`; confirm matches.
- Prefix hashes: `hash(l, r) = h[r] − h[l]·B^(r−l)`, any substring compare in O(1).
- Period = `n − pi[n − 1]`. Many patterns → Aho–Corasick.
- `String.hashCode()` = base-31 polynomial, cached, easy to collide ("Aa" vs "BB").

---

**Next:** [Day 37, advanced graphs](day-37-advanced-graphs.md): Floyd–Warshall (all-pairs shortest paths), bridges and articulation points, and strongly connected components.
