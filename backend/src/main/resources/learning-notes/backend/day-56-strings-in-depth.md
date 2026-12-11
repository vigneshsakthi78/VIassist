# Backend Day 56: Strings in Java, In Depth (`==` against `equals` and the string pool, constant folding and `intern`, hash codes that collide on purpose, `length()` counting UTF-16 units, the Turkish-i and `ß` locale traps, `split` dropping fields, `trim` against `strip`, compact strings measured on the heap, de-duplication with `intern` against a map, and what `+=` in a loop, `String.format`, regex splits and `toLowerCase` really cost)

**Goal:**
- Know how `String` behaves and what it costs: when two strings are the same object, how its hash works, what `length()` counts, where locale changes the answer, how much heap a string takes, and which everyday operations are cheap or expensive.
- Know what interviewers probe: `==` against `equals`, the string pool and `intern`, immutability, `StringBuilder` against `+`, compact strings, `split` and regex, and case-insensitive comparison.
- Ready for: "Why is `==` on strings wrong?", "What does `intern` do, and should I use it?", "Why is `+=` in a loop slow?", "How much memory does a `String` use?", "Why did `toUpperCase` break in Turkey?", "Why did `split` lose my empty columns?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1, Debian's OpenJDK build) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share.
- `StringBasics` prints the same output every run (the same md5 on 6 runs).
- `StringMemory` starts 12 child JVMs (`-Xms1g -Xmx1g -XX:+UseSerialGC`), each keeping 1,000,000 strings, and reads heap use after `System.gc()`. Its numbers moved by at most 0.1 byte per string across 7 runs (6 before the build plus the one pasted).
- `StringCost` is timed: each figure is the median of 5 timed runs after 2 warm-ups, and the ranges come from 7 runs. Nothing else of mine ran at the same time.
- **Two things I changed after measuring:**
  - My first `StringMemory` showed 42.4 bytes for an 8-char string and **−5.8** bytes per kept string for `intern`, which is impossible. The baseline was taken before the first round of class loading and JIT work; my reading is that about 5.8 MB counted in the baseline went away later, though I didn't pin down which objects. Warming the loop up and throwing away the first measurement fixed it: 48.0 bytes (47.9 in one of 7 runs), exactly 24 for the `String` plus 24 for its 8-byte array. The first version also said the array slots were counted; they aren't (the array exists before the baseline), so the header now says so.
  - My first case-insensitive test compared every word with one that matched (1,000 of 1,000), so it only measured the "equal" path. Now a third of the pairs match (334 of 1,000).
- **Three things a run showed me:**
  - **`+=` in a loop is quadratic:** doubling the pieces multiplied its time by 3.5–4.5x; at 40,000 pieces it took 473.6–571.2 ms against 0.30–0.33 ms for a `StringBuilder` (1,479–1,732x slower).
  - **A precompiled `Pattern(",")` was slower than `String.split(",")`:** 39.7–46.8 ms against 21.4–27.4 ms in every run. `split` skips the regex engine for a single ordinary character, so "always precompile" is wrong for this case.
  - **Compact strings halve text:** 1,000,000 strings of 100 Latin-1 characters took 144.0 bytes each, against 239.9 with `-XX:-CompactStrings`, and a single `€` in a string put it back at 240.0.
- Builds on backend [Day 39](day-39-text-encodings-unicode-utf8.md) (encodings and UTF-16), [Day 38](day-38-regular-expressions.md) (regex), [Day 33](day-33-jvm-memory-garbage-collection.md) (heap and GC), [Day 51](day-51-collections-and-streams.md) (hash maps), [Day 37](day-37-dates-times-time-zones.md) (locales in formatting).

---

## 1. Simple explanation
> **In one line:** a `String` is an immutable object wrapping a byte array (one byte per char when every char fits in Latin-1, two otherwise); `==` asks "same object?", `equals` asks "same text?", and most string bugs and slowdowns come from forgetting one of those facts.
>
> **Picture:** a printed label. You can't change the ink, only print a new label; two labels can say the same thing and still be two pieces of paper; and labels in plain Latin letters use half the paper of ones that need wider characters.

| You want | Use | Watch out for |
|---|---|---|
| compare text | `a.equals(b)`, `Objects.equals(a, b)` | `==` only works by luck (literals, interned strings) |
| compare ignoring case | `equalsIgnoreCase`, or `toLowerCase(Locale.ROOT)` on both | default-locale `toLowerCase`; `ß` against `SS` |
| build text in a loop | `StringBuilder`, `String.join`, `Collectors.joining` | `+=` in a loop copies everything each time |
| build one line | `+` (javac turns it into an efficient call) | `String.format` cost 11x–13x more here |
| split a line | `split(",")` for one plain character, `split(",", -1)` to keep empty fields | `.` and `\|` are regex characters |
| strip whitespace | `strip()` (Unicode), `isBlank()` | `trim()` only removes characters up to U+0020 |
| count characters | `codePointCount` | `length()` counts UTF-16 units |
| save memory on repeated values | a `HashMap` pool or the GC's string de-duplication | `intern()` was 8x–9x slower than a map here |

## 2. Key definitions
- **Immutable:** a `String`'s characters never change; methods that "change" it return a new `String` (or the same one when nothing changed).
- **String pool (string table):** a JVM-wide set of strings. Every literal and compile-time constant is in it, so equal literals are the same object. It lives on the heap (since JDK 7, as I know it).
- **`intern()`:** returns the pool's copy of an equal string, adding this one if there's none.
- **Compile-time constant:** an expression javac can work out, like `"hel" + "lo"` or a `static final String` made of literals; javac folds it into one literal.
- **Compact strings:** since JDK 9 (JEP 254, as I know it), a string stores one byte per char (Latin-1) when every char is ≤ U+00FF, and two bytes per char (UTF-16) otherwise. The `coder` field says which. `-XX:-CompactStrings` turns this off.
- **UTF-16 code unit:** what `char` holds; characters above U+FFFF (most emoji) take two, a surrogate pair.
- **`hashCode`:** `s[0]*31^(n-1) + … + s[n-1]` in `int` arithmetic, cached in the object after the first call.
- **Indified concatenation:** since JDK 9 (JEP 280, as I know it), javac compiles `a + b + c` into one `invokedynamic` call that sizes the result once, instead of a chain of `StringBuilder.append` calls.
- **`StringBuilder`:** a growable char buffer; `toString()` copies it into a new `String`.

## 3. How strings behave
> **In one line:** print identity, hashes, lengths, case, splits and whitespace, and see where intuition fails.
>
> **Picture:** holding two labels up to the light to see whether they are one sheet or two.

```java
import java.util.*;

public class StringBasics {                                                     // behaviour only: every line prints the same on every run
    static final String HELLO = "hel" + "lo";                                   // a compile-time constant: folded by javac into "hello"
    public static void main(String[] args) {
        System.out.println("-- 1. identity: == compares references, equals compares characters --");
        String a = "hello", b = "hello", c = new String("hello"), part = "hel", d = part + "lo";
        System.out.println("literal == literal: " + (a == b) + "; literal == constant expression: " + (a == HELLO) + "; literal == new String: " + (a == c));
        System.out.println("literal == runtime concatenation: " + (a == d) + "; after intern(): " + (a == d.intern()) + "; equals in every case: " + (a.equals(c) && a.equals(d)));
        System.out.println("-- 2. hashCode: s[0]*31^(n-1) + ... + s[n-1], computed once and cached --");
        System.out.println("\"hello\".hashCode() = " + "hello".hashCode() + "; \"Aa\" and \"BB\" both hash to " + "Aa".hashCode() + " and " + "BB".hashCode());
        List<String> coll = new ArrayList<>(List.of("Aa", "BB"));
        for (int i = 0; i < 2; i++) { List<String> next = new ArrayList<>(); for (String x : coll) { next.add(x + "Aa"); next.add(x + "BB"); } coll = next; }
        Set<Integer> hs = new HashSet<>(); for (String x : coll) hs.add(x.hashCode());
        System.out.println(coll.size() + " different strings of 6 letters built from Aa/BB share " + hs.size() + " hash code: " + coll.subList(0, 4) + " ...");
        System.out.println("the empty string's hash is " + "".hashCode() + "; a string whose hash is really 0 is recomputed each time, which is why String keeps a separate 'hash is zero' flag in JDK 21, as I know it");
        System.out.println("-- 3. length() counts UTF-16 units, not characters --");
        String face = "ok \uD83D\uDE00";                                       // "ok" + space + one emoji outside the BMP
        System.out.println("\"ok 😀\": length " + face.length() + ", code points " + face.codePointCount(0, face.length()) + ", bytes in UTF-8 " + face.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + "; substring(0, 4) cuts the emoji in half: " + Integer.toHexString(face.substring(0, 4).charAt(3)));
        System.out.println("-- 4. case and locale --");
        Locale tr = Locale.forLanguageTag("tr");
        System.out.println("\"title\".toUpperCase(ROOT) = " + "title".toUpperCase(Locale.ROOT) + "; with Turkish rules = " + "title".toUpperCase(tr) + "; equals(\"TITLE\"): " + "title".toUpperCase(tr).equals("TITLE"));
        System.out.println("\"FILE\".toLowerCase(tr) = " + "FILE".toLowerCase(tr) + "; \"straße\".toUpperCase(ROOT) = " + "straße".toUpperCase(Locale.ROOT) + " (length " + "straße".length() + " -> " + "straße".toUpperCase(Locale.ROOT).length() + ")");
        System.out.println("\"STRASSE\".equalsIgnoreCase(\"straße\") = " + "STRASSE".equalsIgnoreCase("straße") + "; equalsIgnoreCase compares char by char, so it can't match one char to two");
        System.out.println("String.format(GERMAN, \"%.2f\", 1234.5) = " + String.format(Locale.GERMAN, "%.2f", 1234.5) + "; with ROOT = " + String.format(Locale.ROOT, "%.2f", 1234.5) + "; %,d in GERMAN = " + String.format(Locale.GERMAN, "%,d", 1234567));
        System.out.println("-- 5. split: a regex, trailing empty strings dropped, leading ones kept --");
        System.out.println("\"a,b,,\".split(\",\") -> " + Arrays.toString("a,b,,".split(",")) + " (2 parts); with limit -1 -> " + Arrays.toString("a,b,,".split(",", -1)) + " (4 parts)");
        System.out.println("\",a\".split(\",\") -> " + Arrays.toString(",a".split(",")) + "; \"1.2.3\".split(\".\") -> " + "1.2.3".split(".").length + " parts (\".\" is any character); split(\"\\\\.\") -> " + Arrays.toString("1.2.3".split("\\.")));
        System.out.println("\"a|b\".split(\"|\") -> " + Arrays.toString("a|b".split("|")) + "; \"\".split(\",\") -> " + "".split(",").length + " part (the empty string itself)");
        System.out.println("-- 6. trim vs strip, blank vs empty --");
        String em = "\u2003x\u2003";                                            // EM SPACE: whitespace in Unicode, but above U+0020
        System.out.println("trim() removes chars <= U+0020 only: \"[EM SPACE]x[EM SPACE]\".trim().length() = " + em.trim().length() + "; strip().length() = " + em.strip().length());
        System.out.println("\"  \".isEmpty() = " + "  ".isEmpty() + ", isBlank() = " + "  ".isBlank() + "; \"\\u2003\".isBlank() = " + "\u2003".isBlank());
        System.out.println("-- 7. text blocks, repeat, join, chars --");
        String json = """
            {"id": 7,
             "name": "Asha"}
            """;
        System.out.println("text block: " + json.lines().count() + " lines, ends with a newline: " + json.endsWith("\n") + ", incidental indentation removed: " + json.startsWith("{"));
        System.out.println("\"ab\".repeat(3) = " + "ab".repeat(3) + "; String.join(\"-\", List.of(\"x\",\"y\",\"z\")) = " + String.join("-", List.of("x", "y", "z")) + "; \"hello\".chars().filter(ch -> ch == 'l').count() = " + "hello".chars().filter(ch -> ch == 'l').count());
        System.out.println("-- 8. Strings are immutable: \"changing\" one makes a new object --");
        String s = "abc", t = s.toUpperCase(), u = s.concat(""), v = s.replace('z', 'q');
        System.out.println("toUpperCase gave a new object: " + (s != t) + "; concat(\"\") returned the same object: " + (s == u) + "; replace with nothing to replace returned the same object: " + (s == v));
        System.out.println("substring(0) is the same object: " + (s.substring(0) == s) + "; substring(1) is a new String with its own copy of the characters (since JDK 7u6, as I know it)");
        System.out.println("-- 9. switch on a String uses hashCode, then equals --");
        for (String key : new String[]{"Aa", "BB", "Ab"}) System.out.print(key + " -> " + switch (key) { case "Aa" -> "first"; case "BB" -> "second"; default -> "neither"; } + "  ");
        System.out.println("(Aa and BB share a hash, and the switch still tells them apart)");
    }
}
```

Real output (JDK 21):

```text
-- 1. identity: == compares references, equals compares characters --
literal == literal: true; literal == constant expression: true; literal == new String: false
literal == runtime concatenation: false; after intern(): true; equals in every case: true
-- 2. hashCode: s[0]*31^(n-1) + ... + s[n-1], computed once and cached --
"hello".hashCode() = 99162322; "Aa" and "BB" both hash to 2112 and 2112
8 different strings of 6 letters built from Aa/BB share 1 hash code: [AaAaAa, AaAaBB, AaBBAa, AaBBBB] ...
the empty string's hash is 0; a string whose hash is really 0 is recomputed each time, which is why String keeps a separate 'hash is zero' flag in JDK 21, as I know it
-- 3. length() counts UTF-16 units, not characters --
"ok 😀": length 5, code points 4, bytes in UTF-8 7; substring(0, 4) cuts the emoji in half: d83d
-- 4. case and locale --
"title".toUpperCase(ROOT) = TITLE; with Turkish rules = TİTLE; equals("TITLE"): false
"FILE".toLowerCase(tr) = fıle; "straße".toUpperCase(ROOT) = STRASSE (length 6 -> 7)
"STRASSE".equalsIgnoreCase("straße") = false; equalsIgnoreCase compares char by char, so it can't match one char to two
String.format(GERMAN, "%.2f", 1234.5) = 1234,50; with ROOT = 1234.50; %,d in GERMAN = 1.234.567
-- 5. split: a regex, trailing empty strings dropped, leading ones kept --
"a,b,,".split(",") -> [a, b] (2 parts); with limit -1 -> [a, b, , ] (4 parts)
",a".split(",") -> [, a]; "1.2.3".split(".") -> 0 parts ("." is any character); split("\\.") -> [1, 2, 3]
"a|b".split("|") -> [a, |, b]; "".split(",") -> 1 part (the empty string itself)
-- 6. trim vs strip, blank vs empty --
trim() removes chars <= U+0020 only: "[EM SPACE]x[EM SPACE]".trim().length() = 3; strip().length() = 1
"  ".isEmpty() = false, isBlank() = true; "\u2003".isBlank() = true
-- 7. text blocks, repeat, join, chars --
text block: 2 lines, ends with a newline: true, incidental indentation removed: true
"ab".repeat(3) = ababab; String.join("-", List.of("x","y","z")) = x-y-z; "hello".chars().filter(ch -> ch == 'l').count() = 2
-- 8. Strings are immutable: "changing" one makes a new object --
toUpperCase gave a new object: true; concat("") returned the same object: true; replace with nothing to replace returned the same object: true
substring(0) is the same object: true; substring(1) is a new String with its own copy of the characters (since JDK 7u6, as I know it)
-- 9. switch on a String uses hashCode, then equals --
Aa -> first  BB -> second  Ab -> neither  (Aa and BB share a hash, and the switch still tells them apart)
```

- **`==` is about objects:** two literals, and a literal against `"hel" + "lo"`, were the same object, because javac folded the constant and the JVM pooled it. A runtime concatenation (`part + "lo"`) built a new object; `intern()` returned the pooled one. Code that passes tests with `==` and literals fails with strings read from a request or a database.
- **Hash codes collide easily:** `"Aa"` and `"BB"` both hash to 2112, so any mix of those pairs collides: 8 strings, 1 hash. A `HashMap` still works (it compares with `equals` within a bucket, and turns long buckets into trees, as I know it), and so does `switch` on a string. Attackers once used such collisions to slow down web servers' parameter maps, as I know it.
- **`length()` is not "characters":** `"ok 😀"` has length 5, 4 code points and 7 UTF-8 bytes, and `substring(0, 4)` left half an emoji (a lone `d83d`). Truncate user text by code points, or better by grapheme, not by `length()`.
- **Locale changes answers:** with Turkish rules `"title".toUpperCase()` gave `TİTLE` (a dotted capital I) and `"FILE".toLowerCase()` gave `fıle` (a dotless i). Code that upper-cases a header name or an enum constant with the default locale breaks on a server set to Turkish. `ß` upper-cases to `SS`, so the length changed from 6 to 7, and `equalsIgnoreCase` (char by char) said `STRASSE` and `straße` differ.
- **Formatting uses the locale too:** `%.2f` gave `1234,50` in German and `%,d` gave `1.234.567`. Machine-readable output (CSV, JSON, logs parsed by tools) needs `Locale.ROOT`.
- **`split` is a regex with a surprise:** trailing empty fields vanish (`"a,b,,"` gave 2 parts; `-1` keeps 4), leading ones stay, `"."` matches everything (0 parts), and `"|"` is "empty or empty", splitting between every character.
- **`trim` is from 1996:** it removes only characters ≤ U+0020, so an EM SPACE survived; `strip()` and `isBlank()` know Unicode whitespace.
- **"Changes" return new objects, unless nothing changes:** `concat("")`, `replace` with nothing to replace and `substring(0)` returned the same object; `toUpperCase` returned a new one.

## 4. How much heap a string takes
> **In one line:** keep 1,000,000 strings in child JVMs and read the heap, with compact strings on and off.
>
> **Picture:** weighing a box of labels, once printed in narrow letters and once in wide ones.

Each figure is (heap after − heap before) / 1,000,000, so it counts the `String` object and its byte array but not the slot in the array that holds it. Values over 7 runs:

```java
import java.lang.management.*;
import java.util.*;

public class StringMemory {                                                     // real heap use of strings, measured in child JVMs
    static final int N = 1_000_000;

    static long used() {                                                        // heap in use after a full collection
        for (int i = 0; i < 3; i++) System.gc();
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    static String make(int i, boolean wide, int len) {                          // a distinct string of len chars; wide adds one char above U+00FF
        StringBuilder sb = new StringBuilder(len);
        String num = Integer.toString(i);
        for (int k = 0; k < len - num.length(); k++) sb.append(wide && k == 0 ? '\u20AC' : 'x');
        return sb.append(num).toString();
    }

    static void child(String kind, int len) {                                   // runs inside the child JVM: prints bytes per string
        String[] keep = new String[N];
        for (int i = 0; i < 20_000; i++) keep[i] = make(i, true, len).intern();   // warm-up: load and compile everything the loop uses
        Arrays.fill(keep, null);
        used();                                                                 // the first measurement also loads classes; throw it away
        long before = used();
        if (kind.equals("dup")) { for (int i = 0; i < N; i++) keep[i] = make(i % 1000, false, len); }
        else if (kind.equals("intern")) { for (int i = 0; i < N; i++) keep[i] = make(i % 1000, false, len).intern(); }
        else if (kind.equals("map")) { Map<String, String> pool = new HashMap<>(); for (int i = 0; i < N; i++) keep[i] = pool.computeIfAbsent(make(i % 1000, false, len), k -> k); }
        else { boolean wide = kind.equals("wide"); for (int i = 0; i < N; i++) keep[i] = make(i, wide, len); }
        long after = used();
        System.out.printf("%.1f%n", Math.round((after - before) * 10.0 / N) / 10.0 + 0.0);   // + 0.0 turns -0.0 into 0.0
        if (keep[N - 1].isEmpty()) System.out.println("unreachable");          // keeps the array alive until after the measurement
    }

    static String run(String flag, String kind, int len) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"), "-Xmx1g", "-Xms1g", "-XX:+UseSerialGC", flag,
            "-cp", System.getProperty("java.class.path"), "StringMemory", "child", kind, Integer.toString(len)));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()).trim();
        if (p.waitFor() != 0) throw new IllegalStateException(out);
        return out;
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("child")) { child(args[1], Integer.parseInt(args[2])); return; }
        System.out.println("1,000,000 distinct strings kept in an array; bytes of heap per string (the array is allocated before the baseline, so its slots are not counted), SerialGC, measured after System.gc()");
        System.out.printf("%-6s %-26s %-26s %-26s%n", "chars", "Latin-1 text, compact on", "Latin-1 text, compact off", "one char > U+00FF, compact on");
        for (int len : new int[]{8, 20, 100}) {
            System.out.printf("%-6d %-26s %-26s %-26s%n", len, run("-XX:+CompactStrings", "latin", len), run("-XX:-CompactStrings", "latin", len), run("-XX:+CompactStrings", "wide", len));
        }
        System.out.println("1,000,000 strings of 20 chars but only 1,000 distinct values; bytes of heap per string kept:");
        System.out.printf("  every copy kept: %s   String.intern(): %s   HashMap pool: %s%n", run("-XX:+CompactStrings", "dup", 20), run("-XX:+CompactStrings", "intern", 20), run("-XX:+CompactStrings", "map", 20));
    }
}
```

Real output (JDK 21):

```text
1,000,000 distinct strings kept in an array; bytes of heap per string (the array is allocated before the baseline, so its slots are not counted), SerialGC, measured after System.gc()
chars  Latin-1 text, compact on   Latin-1 text, compact off  one char > U+00FF, compact on
8      48.0                       55.9                       55.9                      
20     63.9                       79.9                       79.9                      
100    144.0                      239.9                      240.0                     
1,000,000 strings of 20 chars but only 1,000 distinct values; bytes of heap per string kept:
  every copy kept: 63.9   String.intern(): 0.0   HashMap pool: 0.0
```

| Chars | Latin-1, compact on | Latin-1, compact off | One char above U+00FF, compact on |
|---|---|---|---|
| 8 | 47.9–48.0 | 55.9 | 55.9 |
| 20 | 63.9 | 79.9 | 79.9 |
| 100 | 144.0 | 239.9 | 240.0 |

- **The numbers are the object layout, exactly:** a `String` is 24 bytes (12-byte header, a 4-byte compressed reference to the array, an `int` hash, the `coder` byte and a `hashIsZero` flag, padded to 8), and a `byte[]` is 16 bytes of header plus its data, padded to 8. With 8 Latin-1 chars that is 24 + 24 = 48; with 20, 24 + 40 = 64; with 100, 24 + 120 = 144. In UTF-16 the data doubles: 24 + 32 = 56, 24 + 56 = 80, 24 + 216 = 240. These layout figures are for a 64-bit JVM with compressed references and an 8-byte alignment, the defaults for a 1 GB heap, as I know them.
- **A small string is mostly overhead:** an 8-char string spent 40 of its 48 bytes on headers, the reference and the hash. Millions of tiny strings (status codes, country codes, flags) are better stored as enums or small ints.
- **One wide character changes the whole string:** a `€` at the start of a 100-char string made all 100 chars two bytes each, the same as turning compact strings off.
- **De-duplication works:** keeping 1,000,000 references to 1,000 distinct values cost 63.9 bytes per string when each was a separate copy, and 0.0 with `intern()` or a `HashMap` pool (only the 1,000 pooled strings stay; the rest become garbage).
- **G1 can do this for you:** `-XX:+UseStringDeduplication` makes the GC share the byte arrays of equal long-lived strings in the background (and other collectors since JDK 18, as I know it). I didn't run it here.

## 5. What string operations cost (timed)
> **In one line:** time the everyday operations against their alternatives on the same data.
>
> **Picture:** five races, each between two ways of doing the same job.

Ranges over 7 runs, each figure the median of 5 timed runs after 2 warm-ups:

```java
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.*;

public class StringCost {                                                       // what common string operations cost on this box
    static long sink;                                                           // results go here so the JIT can't drop the work

    interface Job { long run(); }

    static double ms(Job job) {                                                 // median of 5 timed runs after 2 warm-ups
        for (int i = 0; i < 2; i++) sink += job.run();
        double[] t = new double[5];
        for (int i = 0; i < 5; i++) { long s = System.nanoTime(); sink += job.run(); t[i] = (System.nanoTime() - s) / 1e6; }
        Arrays.sort(t);
        return t[2];
    }

    static String plusLoop(int n) { String s = ""; for (int i = 0; i < n; i++) s += "item" + (i % 10) + ","; return s; }
    static String builder(int n, int cap) { StringBuilder sb = new StringBuilder(cap); for (int i = 0; i < n; i++) sb.append("item").append(i % 10).append(','); return sb.toString(); }

    public static void main(String[] args) {
        System.out.println("-- A. joining n pieces of 6 chars: += in a loop vs StringBuilder --");
        System.out.println("same text from both: " + plusLoop(5000).equals(builder(5000, 16)));
        System.out.printf("%-8s %-14s %-18s %-18s%n", "n", "+= loop ms", "StringBuilder ms", "presized SB ms");
        double[] plus = new double[3]; double[] sbt = new double[3]; int k = 0;
        for (int n : new int[]{10_000, 20_000, 40_000}) {
            plus[k] = ms(() -> plusLoop(n).length());
            sbt[k] = ms(() -> builder(n, 16).length());
            double pre = ms(() -> builder(n, n * 6).length());
            System.out.printf("%-8d %-14.2f %-18.3f %-18.3f%n", n, plus[k], sbt[k], pre);
            k++;
        }
        System.out.printf("doubling n multiplies += time by %.1fx and %.1fx (quadratic would be 4x); at 40,000 pieces += is %.0fx slower than StringBuilder%n", plus[1] / plus[0], plus[2] / plus[1], plus[2] / sbt[2]);

        System.out.println("-- B. building 200,000 log lines --");
        int L = 200_000;
        String[] users = new String[100]; for (int i = 0; i < 100; i++) users[i] = "user" + i;
        boolean same = String.format(Locale.ROOT, "%s id=%d took=%dms", users[7], 7, 7 % 500).equals(users[7] + " id=" + 7 + " took=" + 7 % 500 + "ms");
        double fmt = ms(() -> { long h = 0; for (int i = 0; i < L; i++) h += String.format(Locale.ROOT, "%s id=%d took=%dms", users[i % 100], i, i % 500).length(); return h; });
        double cat = ms(() -> { long h = 0; for (int i = 0; i < L; i++) h += (users[i % 100] + " id=" + i + " took=" + i % 500 + "ms").length(); return h; });
        double reuse = ms(() -> { long h = 0; StringBuilder sb = new StringBuilder(64); for (int i = 0; i < L; i++) { sb.setLength(0); sb.append(users[i % 100]).append(" id=").append(i).append(" took=").append(i % 500).append("ms"); h += sb.length(); } return h; });
        System.out.printf("same text: %b; String.format %.1f ms, + concatenation %.1f ms, one reused StringBuilder %.1f ms; format is %.1fx slower than +%n", same, fmt, cat, reuse, fmt / cat);

        System.out.println("-- C. splitting 200,000 CSV lines of 8 fields --");
        String[] lines = new String[L];
        for (int i = 0; i < L; i++) lines[i] = i + ",acme," + (i % 97) + ",IN,ok," + (i * 7 % 1000) + ",x,end";
        Pattern comma = Pattern.compile(","), loose = Pattern.compile("\\s*,\\s*");
        int fields = lines[5].split(",").length + comma.split(lines[5]).length + lines[5].split("\\s*,\\s*").length;
        double fast = ms(() -> { long h = 0; for (String s : lines) h += s.split(",").length; return h; });
        double pre = ms(() -> { long h = 0; for (String s : lines) h += comma.split(s).length; return h; });
        double regex = ms(() -> { long h = 0; for (String s : lines) h += s.split("\\s*,\\s*").length; return h; });
        double preLoose = ms(() -> { long h = 0; for (String s : lines) h += loose.split(s).length; return h; });
        double index = ms(() -> { long h = 0; for (String s : lines) { int from = 0, n = 1, at; while ((at = s.indexOf(',', from)) >= 0) { n++; from = at + 1; } h += n; } return h; });
        System.out.printf("fields per line from all three: %d (expect 24); split(\",\") %.1f ms, precompiled Pattern(\",\") %.1f ms, split(\"\\\\s*,\\\\s*\") %.1f ms, precompiled loose Pattern %.1f ms, indexOf loop (counts only) %.1f ms%n", fields, fast, pre, regex, preLoose, index);
        System.out.printf("a regex split costs %.1fx the one-char split; compiling it once saves %.0f%% of that%n", regex / fast, 100 * (regex - preLoose) / regex);

        System.out.println("-- D. 2,000,000 case-insensitive compares --");
        String[] words = new String[1000]; for (int i = 0; i < 1000; i++) words[i] = (i % 2 == 0 ? "Content-Type-" : "content-type-") + (i / 2 % 50);   // i and i^1 differ only in case
        int C = 2_000_000;
        int[] other = new int[1000]; for (int i = 0; i < 1000; i++) other[i] = i % 3 == 0 ? i ^ 1 : (i + 2) % 1000;   // a third of the pairs match
        long m1 = 0, m2 = 0; for (int i = 0; i < 1000; i++) { if (words[i].equalsIgnoreCase(words[other[i % 1000]])) m1++; if (words[i].toLowerCase(Locale.ROOT).equals(words[other[i % 1000]].toLowerCase(Locale.ROOT))) m2++; }
        double eic = ms(() -> { long h = 0; for (int i = 0; i < C; i++) if (words[i % 1000].equalsIgnoreCase(words[other[i % 1000]])) h++; return h; });
        double low = ms(() -> { long h = 0; for (int i = 0; i < C; i++) if (words[i % 1000].toLowerCase(Locale.ROOT).equals(words[other[i % 1000]].toLowerCase(Locale.ROOT))) h++; return h; });
        System.out.printf("matches agree: %b (%d of 1000); equalsIgnoreCase %.1f ms, toLowerCase().equals %.1f ms (%.1fx, two new strings per compare)%n", m1 == m2, m1, eic, low, low / eic);

        System.out.println("-- E. de-duplicating 1,000,000 strings with 1,000 distinct values --");
        int D = 1_000_000;
        String[] raw = new String[D]; for (int i = 0; i < D; i++) raw[i] = new String("customer-" + (i % 1000));
        double intern = ms(() -> { long h = 0; for (String s : raw) h += System.identityHashCode(s.intern()) & 1; return h; });
        double map = ms(() -> { Map<String, String> pool = new HashMap<>(); long h = 0; for (String s : raw) h += System.identityHashCode(pool.computeIfAbsent(s, x -> x)) & 1; return h; });
        System.out.printf("String.intern() %.1f ms, HashMap pool %.1f ms (intern %.1fx the map)%n", intern, map, intern / map);
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
-- A. joining n pieces of 6 chars: += in a loop vs StringBuilder --
same text from both: true
n        += loop ms     StringBuilder ms   presized SB ms    
10000    37.68          0.714              0.228             
20000    132.50         0.232              0.200             
40000    534.07         0.308              0.255             
doubling n multiplies += time by 3.5x and 4.0x (quadratic would be 4x); at 40,000 pieces += is 1732x slower than StringBuilder
-- B. building 200,000 log lines --
same text: true; String.format 32.9 ms, + concatenation 3.0 ms, one reused StringBuilder 5.9 ms; format is 10.9x slower than +
-- C. splitting 200,000 CSV lines of 8 fields --
fields per line from all three: 24 (expect 24); split(",") 23.1 ms, precompiled Pattern(",") 46.8 ms, split("\\s*,\\s*") 114.1 ms, precompiled loose Pattern 99.9 ms, indexOf loop (counts only) 6.0 ms
a regex split costs 4.9x the one-char split; compiling it once saves 13% of that
-- D. 2,000,000 case-insensitive compares --
matches agree: true (334 of 1000); equalsIgnoreCase 18.9 ms, toLowerCase().equals 58.0 ms (3.1x, two new strings per compare)
-- E. de-duplicating 1,000,000 strings with 1,000 distinct values --
String.intern() 71.0 ms, HashMap pool 7.5 ms (intern 9.4x the map)
(sink true)
```

| Job | Slow way | Fast way |
|---|---|---|
| join 40,000 pieces | `+=` in a loop: 473.6–571.2 ms | `StringBuilder`: 0.30–0.33 ms; presized: 0.25–0.26 ms |
| 200,000 log lines | `String.format`: 32.1–38.3 ms | `+`: 2.8–3.0 ms; one reused `StringBuilder`: 5.9–10.7 ms |
| split 200,000 CSV lines | `split("\\s*,\\s*")`: 103.6–114.1 ms (precompiled: 87.2–99.9 ms) | `split(",")`: 21.4–27.4 ms; precompiled `Pattern(",")`: 39.7–46.8 ms; an `indexOf` loop that only counts: 5.6–6.0 ms |
| 2,000,000 case-insensitive compares | `toLowerCase(ROOT).equals`: 53.5–58.0 ms | `equalsIgnoreCase`: 17.8–18.9 ms |
| de-duplicate 1,000,000 strings | `intern()`: 67.4–71.0 ms | `HashMap` pool: 7.4–8.8 ms |

- **`+=` in a loop is quadratic:** each step copies the whole string so far, so 10,000, 20,000 and 40,000 pieces took 29.2–37.8, 117.2–134.5 and 473.6–571.2 ms; each doubling multiplied the time by 3.5–4.5x, close to the 4x of a quadratic. A `StringBuilder` grows its buffer by doubling, so its total copying is linear: 0.30–0.33 ms for 40,000 pieces, 1,479–1,732x faster. (The `StringBuilder` row for 10,000 was slower than the one for 20,000 in every run; it is measured first, before the JIT has finished, and at a fraction of a millisecond that is noise, not a trend.)
- **`String.format` is an interpreter:** it parses the format string every call; it was 10.9–12.9x slower than `+`. Plain `+` beat a reused `StringBuilder` too (2.8–3.0 against 5.9–10.7 ms): the `invokedynamic` concatenation works out the exact length first and fills one array, while `StringBuilder.toString()` copies its buffer. I didn't dig further into the gap. Logging frameworks' `{}` placeholders avoid both when the level is off, as I know them.
- **Regex splits cost real time:** `split("\\s*,\\s*")` cost 4.2–5.2x the one-char split. Compiling the pattern once saved only 13–24% of that, because matching, not compiling, is most of the cost. For a single plain character, `String.split` takes a fast path without the regex engine and beat the precompiled `Pattern(",")` in every run.
- **`toLowerCase` on both sides allocates:** two new strings per compare made it 3.0–3.1x slower than `equalsIgnoreCase`, which compares in place. (They agree here because the words are ASCII; with `ß` they don't, as section 3 shows.)
- **`intern()` is a slow pool:** 7.8–9.4x slower than a `HashMap` for the same de-duplication. As I know it, each call crosses into the JVM's native string table, which is tuned for literals, not for millions of runtime strings; a map you own is faster and can be dropped when you're done.

## 6. Where this bites in a backend
> **In one line:** the places strings decide correctness or capacity.
>
> **Picture:** the labels leaving the print shop.

- **Comparing IDs, tokens or statuses with `==`:** works in a test with literals, fails with values from JSON or JDBC. Use `equals`; for secrets use `MessageDigest.isEqual` on bytes, so the comparison takes the same time whatever matches ([Day 43](day-43-applied-cryptography.md)).
- **Default locale on servers:** `toUpperCase()`, `toLowerCase()` and `String.format` without a locale change with the machine's settings; header names, enum lookups (`Status.valueOf(s.toUpperCase())`) and CSV numbers break on a Turkish or German server. Pass `Locale.ROOT`.
- **CSV and log parsing:** `split(",")` drops trailing empty columns, so a row with empty last fields seems to have fewer columns; use `split(",", -1)` or a real CSV parser (quoted commas).
- **Truncating to a column width** (`VARCHAR(50)`, an SMS) with `substring` can cut a surrogate pair and store a broken character; cut by code points and check the byte length the database counts ([Day 39](day-39-text-encodings-unicode-utf8.md)).
- **Heap full of strings:** a heap dump where `byte[]` and `String` dominate usually means repeated values (country codes, JSON keys) or huge strings held by a cache. Pool or enum the repeated ones; check that text is Latin-1 where it can be.
- **Hot paths:** `String.format` in a per-request log line, a regex `split` per row in a batch job, `toLowerCase` per header compare: each looked small and cost 3x–13x here.

## 7. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the print shop's tools.

| Built-in | What it does | Used for |
|---|---|---|
| `String.intern()` | returns the pool's copy of an equal string | identity demo, de-duplication |
| `codePointCount`, `getBytes(UTF_8)` | counts code points; encodes to bytes | the emoji example |
| `toUpperCase(Locale)`, `Locale.forLanguageTag("tr")`, `Locale.ROOT` | case mapping with given rules | the Turkish and `ß` examples |
| `String.format(Locale, …)` | `printf`-style formatting | locale-dependent numbers; the cost race |
| `split(regex, limit)`, `Pattern.compile(...).split` | splitting by a regex; `limit` -1 keeps trailing empties | section 3 and the split race |
| `strip()`, `isBlank()`, `trim()` | Unicode-aware and ASCII-only whitespace handling | the EM SPACE example |
| text blocks `"""…"""`, `lines()`, `repeat`, `String.join`, `chars()` | multi-line literals and small helpers | section 3 |
| `StringBuilder(capacity)`, `setLength(0)` | a growable buffer, presized or reused | the join and log-line races |
| `ManagementFactory.getMemoryMXBean().getHeapMemoryUsage()` | the heap in use | measuring bytes per string |
| `ProcessBuilder` + `ProcessHandle.current().info().command()` | starts a child JVM with the same `java` | one JVM per heap measurement |
| `-XX:-CompactStrings`, `-XX:+UseSerialGC` | turns off Latin-1 storage; a simple single-threaded collector | the memory table |

## 8. Common mistakes
> **In one line:** the slips that cost a bug or a CPU.
>
> **Picture:** smudged labels.

- **`==` on strings:** compares objects; `"hello" == part + "lo"` was `false`.
- **`toUpperCase()` / `toLowerCase()` without a locale** on machine text: `TİTLE` on a Turkish server.
- **Assuming `length()` counts characters:** an emoji counts 2.
- **`split(".")` or `split("|")`:** regex characters; escape them or use `Pattern.quote`.
- **Losing empty trailing CSV fields** with `split(",")`.
- **`trim()` on user input** with non-ASCII spaces (from copy-paste): the EM SPACE stayed.
- **`+=` in a loop:** 473.6–571.2 ms against 0.30–0.33 ms at 40,000 pieces.
- **`String.format` on a hot path:** 10.9–12.9x the cost of `+`.
- **`intern()` as a cache:** slower than a map, and the pool isn't yours to clear.
- **`equalsIgnoreCase` for languages with multi-char case mappings:** `straße` against `STRASSE` was `false`; normalise with `toUpperCase(Locale.ROOT)` (or a `Collator`) when that matters.

## 9. Every-corner checklist
> **In one line:** what to check in any string-heavy code.
>
> **Picture:** the proofreader's list.

- [ ] Text compared with `equals` (or `MessageDigest.isEqual` for secrets), never `==`.
- [ ] Every `toUpperCase`/`toLowerCase`/`format` on machine text passes `Locale.ROOT`.
- [ ] `split` patterns escaped; `-1` limit where empty fields matter; quoted CSV parsed by a parser.
- [ ] Lengths and truncation by code points (and bytes for storage), not `length()`.
- [ ] `strip`/`isBlank` for user input.
- [ ] No `+=` in loops; `StringBuilder` or `join`.
- [ ] No `String.format` or regex per item on hot paths without a measurement.
- [ ] Repeated values pooled or turned into enums when a heap dump shows millions of strings.

## 10. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **`==` against `equals` for strings?** `==` compares references, `equals` compares characters. Literals and compile-time constants are pooled, so `==` happens to work for them, and fails for strings built at runtime.
2. **What is the string pool?** A JVM-wide table of strings; literals go in automatically, and `intern()` adds or finds others. It's on the heap.
3. **Should I use `intern()` to save memory?** It de-duplicates, but here it was 8x–9x slower than a `HashMap` pool; prefer a map you own, enums, or G1's string de-duplication.
4. **Why are strings immutable?** Safe sharing across threads and in the pool, a cacheable hash code, and security: a checked file name or URL can't change after the check.
5. **Why is `+=` in a loop slow?** Each step copies the whole string, so the total work is quadratic; doubling the pieces took about 4x the time here. Use a `StringBuilder`.
6. **Is `a + b + c` slow?** No: since JDK 9 it compiles to one `invokedynamic` call that sizes the result once; it beat a reused `StringBuilder` here.
7. **How much memory does a `String` take?** About 24 bytes for the object plus 16 + n bytes for the array (padded to 8) when all characters are Latin-1, and 16 + 2n when one isn't: 48 bytes for 8 ASCII characters, measured (47.9–48.0).
8. **What are compact strings?** Since JDK 9, strings store one byte per character when all fit in Latin-1; a single wider character makes the whole string UTF-16.
9. **Does `length()` return the number of characters?** It returns UTF-16 code units; characters above U+FFFF take two. Use `codePointCount`.
10. **What's the Turkish-i problem?** In Turkish, upper-case `i` is `İ` and lower-case `I` is `ı`, so default-locale case conversion breaks ASCII comparisons; pass `Locale.ROOT`.
11. **Why did `split` lose fields?** It removes trailing empty strings unless you pass a negative limit, and its argument is a regex.
12. **Two strings with the same `hashCode`: a problem?** Not for correctness (`equals` decides), but many collisions make hash lookups slower; `"Aa"` and `"BB"` show how easily they happen.

## 11. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Login works for everyone except one customer in Istanbul."** Some code upper- or lower-cases with the default locale (an email, a role name). Pass `Locale.ROOT` and add a test that runs with `Locale.setDefault(Locale.forLanguageTag("tr"))`.
2. **"Our nightly CSV import says some rows have 7 columns instead of 9."** Rows ending in empty fields: `split(",")` drops them. Use `split(",", -1)` or a CSV parser.
3. **"A heap dump shows 40% of the heap in `byte[]` from `String`."** Look at the duplicated values (a dump analyser groups them); pool repeated values or turn them into enums, enable string de-duplication, and check whether some text forces UTF-16.
4. **"A report endpoint got slower as reports grew, and the profile points at string building."** Look for `+=` in a loop; with 40,000 pieces it cost about 1,500x–1,700x a `StringBuilder` here.
5. **"Our SMS gateway rejects some messages as invalid UTF-8."** Truncation with `substring` cut a surrogate pair; truncate by code points and check the byte length.
6. **"A batch job spends most of its time in `Pattern`."** A regex `split` per line; use `split` with one plain character, `indexOf`, or precompile and measure.

## 12. Practice tasks and quick revision
> **In one line:** do these, then read the sticky note.
>
> **Picture:** the warm-up laps and the note on the monitor.

1. In `StringBasics`, add `"ǅ"` (a title-case letter) to the case section and see what `toUpperCase` and `toLowerCase` return.
2. In `StringMemory`, add a run with `-XX:+UseG1GC -XX:+UseStringDeduplication` for the "every copy kept" case, and wait a second before measuring.
3. In `StringCost`, add `Collectors.joining` and `String.join` to the join race.
4. Write `truncate(String s, int maxBytes)` that never splits a character and never exceeds `maxBytes` in UTF-8.

**Practice:** [Day 56 practice problems](day-56-practice-problems.md): 12 Java problems checked against independent Python versions.

**Quick revision:**
- `==` = same object; `equals` = same text; literals and constants are pooled.
- Hash = 31-polynomial, cached; `Aa`/`BB` collide.
- `length()` = UTF-16 units; emoji = 2.
- Case and format need `Locale.ROOT`; `ß` → `SS`.
- `split`: regex, drops trailing empties (use -1).
- `strip` > `trim`; `isBlank`.
- String = 24 + (16 + n, padded); Latin-1 = 1 byte/char, else 2.
- `+=` in loops is quadratic; `+` in one expression is fine; `format` 11x–13x `+`.
- `intern` is slow; pool with a map.
