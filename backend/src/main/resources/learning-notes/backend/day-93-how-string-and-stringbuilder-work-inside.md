# Backend Day 93: How String and StringBuilder Work Inside (a `String` is a `byte[]` plus a one-byte `coder`: one byte per char when every char fits in Latin-1 (0 to 255), two bytes otherwise; its `hashCode` is `31 * h + c` over the chars, computed on the first call and cached in a field; a `StringBuilder` grows to `max(needed, old × 2 + 2)` and switches to two bytes per char on the first wide char, never back; `s + x` compiles to one `invokedynamic`; building a 50,000-char string with `s += c` took 167,853–209,170 us here against 103–175 us with a `StringBuilder`, and my 30-line copy of the builder's sizing rules matched the real one on 2,000 random programs)

**Goal:**
- Know the layout: `String` has `byte[] value`, `byte coder` (0 = LATIN1, 1 = UTF16), `int hash` and `boolean hashIsZero`; **compact strings** (JDK 9, JEP 254) store Latin-1 text in one byte per char.
- Know `hashCode`: the polynomial `s[0]·31^(n−1) + … + s[n−1]` in `int` arithmetic, cached on first use (and a zero result cached through `hashIsZero`), why `"Aa"` and `"BB"` collide, and why `Math.abs(hashCode())` can be negative.
- Know `StringBuilder`: an `AbstractStringBuilder` with its own `byte[]`, `coder` and `count`; capacity 16 by default, `length + 16` from a string; growth to `max(needed, 2 × old + 2)`; inflation to UTF16 on the first char above 255; `trimToSize`, `setLength`, `ensureCapacity`; why `s += c` in a loop is quadratic.
- Know what `+` compiles to (JDK 9+, JEP 280: `invokedynamic` to `StringConcatFactory.makeConcatWithConstants`), interning and `==`, and that `substring` copies.
- Ready for: "How is a String stored in Java 9+?", "Why is String immutable and why does that matter?", "How does String.hashCode work, and is it cached?", "StringBuilder vs StringBuffer vs +?", "What is the default capacity and how does it grow?", "== vs equals vs intern?", "Does substring share the array?".

**Run:** `java --add-opens java.base/java.lang=ALL-UNNAMED StringLab.java` on JDK 21 (about 2 s; the flag lets the lab read the JDK's private fields by reflection, and part D compiles a tiny class with the JDK's own `javac` and `javap` tools). The timed part: `java StringTimed.java` (about 4 s; its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. Field names (`value`, `coder`, `hash`, `hashIsZero`) are JDK 21's private internals, read by reflection; other versions may differ.
- `StringLab` printed the same output on 6 runs (md5 `0c29638c`); the pasted output is a 7th.
- **The model check (part C)** uses the **real `StringBuilder` as the reference**:
  - **`Mini`** is my copy of the sizing rules, written from how I understand JDK 21's `AbstractStringBuilder`: a capacity in chars, a UTF16 flag and the text as a plain `String`. It never touches a real `StringBuilder`.
  - **Each of 2,000 random programs** starts a builder one of three ways (no argument, a capacity of 0 to 20, or a string of up to 10 chars, sometimes with wide chars) and makes up to 40 calls: `append(String)`, `append(char)`, `insert`, `deleteCharAt`, `setLength`, `ensureCapacity` (including negative values) and `trimToSize`. About 1 string in 8 contains chars above 255, and 1 char in 10 is an accented Latin-1 letter (one byte, not wide).
  - After every call the real builder's `capacity()`, its `coder`, its `byte[]` length and its text must match `Mini`. 0 of 2,000 programs differed on the first run (72,939 calls, 41,019 of them on a UTF16 builder).
  - **12 planted bugs** in `Mini`, each changing one rule; all 12 were caught, by 558 to 1,990 programs.
- `StringTimed` warms its three builders 20,000 times on short strings first and checks every result's length; its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **What I changed after a run:** part D first listed the constructor call `Object.<init>` that every class has, which has nothing to do with concatenation; it now leaves it out. Nothing else changed.
- **What the runs showed:**
  - **Layout:** `"hello"` and `"héllo"` take 5 bytes (é is 233, still Latin-1); `"hello€"` takes 12 (€ is 8,364); a string built from wide text that ends up all Latin-1 is compressed again.
  - **hashCode:** the field is 0 before the first call and the hash after; `"f5a5a608"` hashes to 0 and sets `hashIsZero`; `"Aa"`, `"BB"` (2,112) and their 4 two-pair combinations (2,031,744) collide; `"polygenelubricants"` hashes to `Integer.MIN_VALUE`, and `Math.abs` of it stays negative; my loop matched on 10,000 of 10,000 random strings.
  - **Growth:** appending 200 chars one at a time went 16 → 34 → 70 → 142 → 286; `new StringBuilder("abc")` has capacity 19 in 19 bytes, and one `€` makes it 19 in 38 bytes, UTF16 for good.
  - **javac:** `s + "=" + x` became one `invokedynamic … makeConcatWithConstants`; with `-XDstringConcat=inline` it became the old `new StringBuilder().append(…).append(…).append(…).toString()`.
  - **Timed:** `s += c` for 50,000 chars 167,853–209,170 us against 103–175 us with a `StringBuilder` and 81–150 us presized; hashing 10,000,000 chars 0.92–0.95 ns a char the first time and 1,622–2,218 ns the second; `indexOf` over 10,000,000 chars 1,789–2,306 us in Latin-1 against 1,997–3,415 us in UTF16.
- It builds on Java DSA Day 2 (strings basics), backend Day 76 (`HashMap` inside: why hash quality matters) and backend Day 71 (bits and binary data).

---

## 1. Simple explanation
> **In one line:** a `String` is a sealed box of bytes that never changes, with a note saying whether each char takes one byte or two, and a sticky note where it writes its hash the first time someone asks; a `StringBuilder` is a box with spare room that doubles (plus two) whenever it runs out.
>
> **Picture:** a printed label (a `String`) against a whiteboard with extra space (a `StringBuilder`); to change a label you print a new one, to change the whiteboard you write on it, and when it's full you fetch one twice as big and copy everything over.

- **Immutable:** a `String`'s bytes never change after construction. That makes it safe to share between threads, safe as a `HashMap` key (its hash can't change), and safe to cache its hash.
- **Compact:** English text, numbers, JSON keys and most identifiers are Latin-1, so they take one byte per char; one wide char (€, 日, an emoji) makes the whole string two bytes per char.
- **Building:** every `s += c` makes a new string and copies all the old chars into it, so n appends copy about n²/2 chars. A `StringBuilder` copies only when it grows, and it grows geometrically, so n appends copy about 2n chars in total.

## 2. Key definitions
> **In one line:** coder, Latin-1, UTF-16, compact strings, hash caching, `hashIsZero`, capacity, length, growth, inflation, interning, string concat factory.
>
> **Picture:** the labels on the parts of the box.

- **`coder`:** 0 (`LATIN1`): `value` has one byte per char; 1 (`UTF16`): two bytes per char, a UTF-16 code unit each.
- **Latin-1 (ISO-8859-1):** the first 256 Unicode code points: ASCII plus Western European accented letters.
- **UTF-16:** Java's `char` is a 16-bit code unit; chars above U+FFFF (emoji) take two `char`s, a **surrogate pair**, so `length()` counts code units, not characters people see.
- **Compact strings:** the JVM flag `-XX:+CompactStrings` (on by default since JDK 9); off, every string is UTF16.
- **`hash` and `hashIsZero`:** the cached hash; since the cache "empty" value is 0, a string whose hash really is 0 sets `hashIsZero` so it isn't recomputed every time (JDK 13+, as I know it).
- **Capacity vs length:** capacity is how many chars fit before the builder must grow; length (`count`) is how many it holds.
- **Inflation:** switching a builder (or building a string) from LATIN1 to UTF16 by copying each byte into two.
- **Interning:** the JVM keeps one shared `String` per distinct literal (and per string passed to `intern()`) in the string table.
- **`StringConcatFactory`:** the bootstrap method that `invokedynamic` calls the first time a `+` expression runs; it builds a method handle that computes the exact length, allocates once and copies the parts.

## 3. The program: the real classes, then my copy checked against them
> **In one line:** look inside real strings and builders by reflection, compare my sizing rules with the real builder on 2,000 random programs, and ask `javac` what `+` becomes.
>
> **Picture:** opening the label printer, then building a copy of the whiteboard and checking it against the real one after every stroke.

```java
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.spi.ToolProvider;

public class StringLab {                                                        // Backend Day 93: how String and StringBuilder work inside (run with --add-opens java.base/java.lang=ALL-UNNAMED)
    static Field f(Class<?> c, String n) throws Exception { Field x = c.getDeclaredField(n); x.setAccessible(true); return x; }
    static Field SV, SC, SH, SZ, BV, BC;
    static String coder(String s) throws Exception { return ((byte) SC.get(s)) == 0 ? "LATIN1" : "UTF16"; }
    static int bytes(String s) throws Exception { return ((byte[]) SV.get(s)).length; }

    // ---------------- C. my copy of StringBuilder's sizing rules, checked against the real one ----------------
    static String BUG = ""; static boolean bug(String n) { return BUG.equals(n); }
    static final String[] MUTANTS = {"growth is old * 2, not old * 2 + 2", "growth ignores the minimum needed", "new StringBuilder() starts at 10, not 16",
        "new StringBuilder(s) starts at s.length(), not + 16", "a non-Latin-1 char doesn't inflate", "after inflating, capacity counts bytes, not chars",
        "trimToSize does nothing", "setLength grows to exactly the length asked", "ensureCapacity grows even when there is room",
        "deleteCharAt shrinks the capacity", "insert checks room for the old length only", "a Latin-1 append deflates back to LATIN1"};
    static final class Mini {                                                   // capacity in chars, coder, and the text (kept as a plain String)
        int cap; boolean utf16; String text = "";
        Mini() { cap = bug(MUTANTS[2]) ? 10 : 16; }
        Mini(int c) { cap = c; }
        Mini(String s) { cap = bug(MUTANTS[3]) ? s.length() : s.length() + 16; utf16 = !latin1(s) ; text = s; }
        static boolean latin1(String s) { for (char c : s.toCharArray()) if (c > 0xFF) return false; return true; }
        int capacity() { return bug(MUTANTS[5]) && utf16 ? cap * 2 : cap; }
        void ensureInternal(int min) {
            if (min > cap) {
                int grown = bug(MUTANTS[0]) ? cap * 2 : cap * 2 + 2;
                cap = bug(MUTANTS[1]) ? grown : Math.max(min, grown);
            }
        }
        void inflateFor(String s) { if (!latin1(s) && !bug(MUTANTS[4])) utf16 = true; else if (bug(MUTANTS[11]) && latin1(s)) utf16 = false; }
        void append(String s) { ensureInternal(text.length() + s.length()); inflateFor(s); text += s; }
        void append(char c) { ensureInternal(text.length() + 1); inflateFor(String.valueOf(c)); text += c; }
        void insert(int at, String s) { ensureInternal(bug(MUTANTS[10]) ? text.length() : text.length() + s.length()); inflateFor(s); text = text.substring(0, at) + s + text.substring(at); }
        void deleteCharAt(int i) { text = text.substring(0, i) + text.substring(i + 1); if (bug(MUTANTS[9])) cap = Math.max(text.length(), cap - 1); }
        void setLength(int n) { if (bug(MUTANTS[7])) { if (n > cap) cap = n; } else ensureInternal(n); text = n <= text.length() ? text.substring(0, n) : text + "\0".repeat(n - text.length()); }
        void ensureCapacity(int min) { if (bug(MUTANTS[8]) && min > 0) cap = Math.max(cap * 2 + 2, min); else if (min > 0) ensureInternal(min); }
        void trimToSize() { if (!bug(MUTANTS[6]) && text.length() < cap) cap = text.length(); }
    }
    static String rs(Random r, int max) { StringBuilder b = new StringBuilder(); int n = r.nextInt(max + 1); boolean wide = r.nextInt(8) == 0;
        for (int i = 0; i < n; i++) b.append(wide && r.nextInt(3) == 0 ? (char) (0x100 + r.nextInt(0x700)) : r.nextInt(10) == 0 ? (char) (0xC0 + r.nextInt(64)) : (char) ('a' + r.nextInt(26))); return b.toString(); }
    static long[] stats = new long[3];
    static String program(long seed) throws Exception {                         // null if Mini and the real StringBuilder agree after every call
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); StringBuilder real; Mini m;
        switch (r.nextInt(3)) { case 0 -> { real = new StringBuilder(); m = new Mini(); } case 1 -> { int c = r.nextInt(21); real = new StringBuilder(c); m = new Mini(c); }
            default -> { String s = rs(r, 10); real = new StringBuilder(s); m = new Mini(s); } }
        for (int step = 0; step < 40; step++) {
            String what;
            switch (r.nextInt(8)) {
                case 0, 1 -> { String s = rs(r, 12); real.append(s); m.append(s); what = "append(\"" + s + "\")"; }
                case 2 -> { char c = r.nextInt(12) == 0 ? (char) (0x100 + r.nextInt(100)) : (char) ('a' + r.nextInt(26)); real.append(c); m.append(c); what = "append('" + c + "')"; }
                case 3 -> { String s = rs(r, 6); int at = r.nextInt(real.length() + 1); real.insert(at, s); m.insert(at, s); what = "insert"; }
                case 4 -> { if (real.length() == 0) continue; int i = r.nextInt(real.length()); real.deleteCharAt(i); m.deleteCharAt(i); what = "deleteCharAt"; }
                case 5 -> { int n = r.nextInt(2 * real.length() + 6); real.setLength(n); m.setLength(n); what = "setLength(" + n + ")"; }
                case 6 -> { int c = r.nextInt(70) - 5; real.ensureCapacity(c); m.ensureCapacity(c); what = "ensureCapacity(" + c + ")"; }
                default -> { if (r.nextInt(3) != 0) continue; real.trimToSize(); m.trimToSize(); what = "trimToSize"; }
            }
            stats[0]++;
            int realCap = real.capacity(); boolean realUtf16 = ((byte) BC.get(real)) == 1; int realBytes = ((byte[]) BV.get(real)).length;
            if (realBytes != (realUtf16 ? 2 : 1) * realCap) return "bytes vs capacity";
            if (realCap != m.capacity() || realUtf16 != m.utf16 || !real.toString().equals(m.text)) return what + ": real cap " + realCap + (realUtf16 ? " UTF16" : " LATIN1") + ", mine " + m.capacity() + (m.utf16 ? " UTF16" : " LATIN1");
            if (realUtf16) stats[1]++;
        }
        return null;
    }
    static int fails() throws Exception { int f = 0; for (int s = 1; s <= 2_000; s++) if (program(s) != null) f++; return f; }

    static int myHash(String s) { int h = 0; for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i); return h; }

    public static void main(String[] a) throws Exception {
        SV = f(String.class, "value"); SC = f(String.class, "coder"); SH = f(String.class, "hash"); SZ = f(String.class, "hashIsZero");
        Class<?> asb = Class.forName("java.lang.AbstractStringBuilder"); BV = f(asb, "value"); BC = f(asb, "coder");

        System.out.println("A. compact strings: one byte per char when every char fits in Latin-1 (0-255), else two");
        for (String s : new String[]{"hello", "héllo", "hello€", "日本語", ""})
            System.out.printf("  %-10s length %d, coder %-6s, byte[] of %d%n", "\"" + s + "\"", s.length(), coder(s), bytes(s));
        String mixed = "hello" + "€".substring(0, 1).replace('€', 'x');
        System.out.printf("  %-10s built from a UTF16 string but all Latin-1 again: coder %s (Strings are compressed when created)%n", "\"" + mixed + "\"", coder(mixed));

        System.out.println("B. hashCode: h = 31 * h + c over the chars, computed on first call and cached in a field");
        String k = new String("interview".toCharArray());
        System.out.printf("  \"interview\" before hashCode(): hash field %d; hashCode() %d; field after %d; my loop %d%n", (int) SH.get(k), k.hashCode(), (int) SH.get(k), myHash("interview"));
        String z = new String("f5a5a608".toCharArray());
        System.out.printf("  \"f5a5a608\": hashCode() %d, hash field %d, hashIsZero %b (so a zero hash is cached too)%n", z.hashCode(), (int) SH.get(z), (boolean) SZ.get(z));
        System.out.printf("  \"Aa\" and \"BB\": %d and %d; \"AaAa\", \"AaBB\", \"BBAa\", \"BBBB\": %s%n", "Aa".hashCode(), "BB".hashCode(),
            new HashSet<>(List.of("AaAa".hashCode(), "AaBB".hashCode(), "BBAa".hashCode(), "BBBB".hashCode())));
        System.out.printf("  \"polygenelubricants\".hashCode() = %d (Math.abs of it is still negative: %d)%n", "polygenelubricants".hashCode(), Math.abs("polygenelubricants".hashCode()));
        Random hr = new Random(93); int same = 0; for (int i = 0; i < 10_000; i++) { String s = rs(hr, 30); if (s.hashCode() == myHash(s)) same++; }
        System.out.printf("  my loop equals String.hashCode on %,d of 10,000 random strings%n", same);

        System.out.println("C. StringBuilder sizing: grow to max(needed, old * 2 + 2); capacity in chars; inflate to UTF16 on the first wide char, never back");
        StringBuilder sb = new StringBuilder(); List<String> caps = new ArrayList<>(); int last = -1;
        for (int i = 0; i < 200; i++) { sb.append('x'); if (sb.capacity() != last) { last = sb.capacity(); caps.add(String.valueOf(last)); } }
        System.out.println("  appending 200 chars one by one, capacities: " + String.join(" -> ", caps));
        StringBuilder w = new StringBuilder("abc"); int c0 = w.capacity(), b0 = ((byte[]) BV.get(w)).length; w.append('€'); int c1 = w.capacity(), b1 = ((byte[]) BV.get(w)).length; w.setLength(3); w.append('d');
        System.out.printf("  new StringBuilder(\"abc\"): capacity %d (%d bytes); append('€'): capacity %d (%d bytes), coder %s; back to \"abcd\": coder %s%n", c0, b0, c1, b1,
            ((byte) BC.get(w)) == 0 ? "LATIN1" : "UTF16", ((byte) BC.get(w)) == 0 ? "LATIN1" : "UTF16");
        int real = fails();
        System.out.printf("  my copy against the real StringBuilder: %d of 2,000 random programs differ (%,d calls, %,d of them on a UTF16 builder)%n", real, stats[0], stats[1]);
        int killed = 0;
        for (String mu : MUTANTS) { BUG = mu; int fl = fails(); BUG = ""; if (fl > 0) killed++; System.out.printf("    %-52s differs in %,d programs%n", mu, fl); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " planted bugs caught");

        System.out.println("D. what javac makes of s + x (JDK 9+: one invokedynamic; with -XDstringConcat=inline: a StringBuilder chain)");
        Path d = Files.createTempDirectory("b93");
        Files.writeString(d.resolve("Cat.java"), "class Cat { static String f(String s, int x) { return s + \"=\" + x; } }");
        for (String mode : new String[]{"indy", "inline"}) {
            ToolProvider javac = ToolProvider.findFirst("javac").get(), javap = ToolProvider.findFirst("javap").get();
            List<String> args = new ArrayList<>(List.of("-d", d.toString())); if (mode.equals("inline")) args.add("-XDstringConcat=inline"); args.add(d.resolve("Cat.java").toString());
            javac.run(System.out, System.err, args.toArray(new String[0]));
            java.io.StringWriter sw = new java.io.StringWriter(); javap.run(new java.io.PrintWriter(sw), new java.io.PrintWriter(System.err), "-c", "-cp", d.toString(), "Cat");
            List<String> calls = new ArrayList<>();
            for (String line : sw.toString().split("\n")) if (line.contains("invoke") && !line.contains("java/lang/Object.\"<init>\"")) calls.add(line.replaceAll("^.*?(invoke\\w+).*// (.*)$", "$1 $2").trim());
            System.out.println("  " + mode + ": " + String.join(" | ", calls));
        }
        try (var st = Files.walk(d)) { st.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }

        System.out.println("E. identity: literals are interned once; new String and runtime results are new objects");
        String lit = "ticket", built = new String("ticket"), cat = "tick" + "et"; String run = "tick"; String cat2 = run + "et";
        System.out.printf("  lit == \"ticket\" %b; new String == lit %b; \"tick\" + \"et\" == lit %b (folded by javac); run + \"et\" == lit %b; (run + \"et\").intern() == lit %b%n",
            lit == "ticket", built == lit, cat == lit, cat2 == lit, cat2.intern() == lit);
        String big = "x".repeat(1_000), sub = big.substring(10, 20);
        System.out.printf("  substring(10, 20) of a 1,000-char string has its own byte[] of %d (no sharing since JDK 7u6)%n", bytes(sub));
    }
}
```

Real output (JDK 21):

```text
A. compact strings: one byte per char when every char fits in Latin-1 (0-255), else two
  "hello"    length 5, coder LATIN1, byte[] of 5
  "héllo"    length 5, coder LATIN1, byte[] of 5
  "hello€"   length 6, coder UTF16 , byte[] of 12
  "日本語"      length 3, coder UTF16 , byte[] of 6
  ""         length 0, coder LATIN1, byte[] of 0
  "hellox"   built from a UTF16 string but all Latin-1 again: coder LATIN1 (Strings are compressed when created)
B. hashCode: h = 31 * h + c over the chars, computed on first call and cached in a field
  "interview" before hashCode(): hash field 0; hashCode() 503107969; field after 503107969; my loop 503107969
  "f5a5a608": hashCode() 0, hash field 0, hashIsZero true (so a zero hash is cached too)
  "Aa" and "BB": 2112 and 2112; "AaAa", "AaBB", "BBAa", "BBBB": [2031744]
  "polygenelubricants".hashCode() = -2147483648 (Math.abs of it is still negative: -2147483648)
  my loop equals String.hashCode on 10,000 of 10,000 random strings
C. StringBuilder sizing: grow to max(needed, old * 2 + 2); capacity in chars; inflate to UTF16 on the first wide char, never back
  appending 200 chars one by one, capacities: 16 -> 34 -> 70 -> 142 -> 286
  new StringBuilder("abc"): capacity 19 (19 bytes); append('€'): capacity 19 (38 bytes), coder UTF16; back to "abcd": coder UTF16
  my copy against the real StringBuilder: 0 of 2,000 random programs differ (72,939 calls, 41,019 of them on a UTF16 builder)
    growth is old * 2, not old * 2 + 2                   differs in 1,988 programs
    growth ignores the minimum needed                    differs in 878 programs
    new StringBuilder() starts at 10, not 16             differs in 558 programs
    new StringBuilder(s) starts at s.length(), not + 16  differs in 612 programs
    a non-Latin-1 char doesn't inflate                   differs in 1,584 programs
    after inflating, capacity counts bytes, not chars    differs in 1,653 programs
    trimToSize does nothing                              differs in 1,636 programs
    setLength grows to exactly the length asked          differs in 1,179 programs
    ensureCapacity grows even when there is room         differs in 1,934 programs
    deleteCharAt shrinks the capacity                    differs in 1,990 programs
    insert checks room for the old length only           differs in 791 programs
    a Latin-1 append deflates back to LATIN1             differs in 1,619 programs
  12/12 planted bugs caught
D. what javac makes of s + x (JDK 9+: one invokedynamic; with -XDstringConcat=inline: a StringBuilder chain)
  indy: invokedynamic InvokeDynamic #0:makeConcatWithConstants:(Ljava/lang/String;I)Ljava/lang/String;
  inline: invokespecial Method java/lang/StringBuilder."<init>":()V | invokevirtual Method java/lang/StringBuilder.append:(Ljava/lang/String;)Ljava/lang/StringBuilder; | invokevirtual Method java/lang/StringBuilder.append:(Ljava/lang/String;)Ljava/lang/StringBuilder; | invokevirtual Method java/lang/StringBuilder.append:(I)Ljava/lang/StringBuilder; | invokevirtual Method java/lang/StringBuilder.toString:()Ljava/lang/String;
E. identity: literals are interned once; new String and runtime results are new objects
  lit == "ticket" true; new String == lit false; "tick" + "et" == lit true (folded by javac); run + "et" == lit false; (run + "et").intern() == lit true
  substring(10, 20) of a 1,000-char string has its own byte[] of 10 (no sharing since JDK 7u6)
```

- **Part A:** the byte arrays are exactly length × 1 or length × 2. `"日本語"` is 3 chars and 6 bytes (each is one UTF-16 code unit). The last line builds `"hellox"` from a string that held `€`; the result is LATIN1 again, because every new `String` is compressed if it can be.
- **Part B:** `hash` is 0 until the first `hashCode()`. Strings are immutable, so the race is harmless: two threads may both compute it and write the same value. `"Aa"` and `"BB"` collide because `31·'A' + 'a' = 31·65 + 97 = 2,112 = 31·66 + 66`; any string made of those blocks collides with the others of the same length, which is how hash-flooding attacks build thousands of colliding keys (and why `HashMap` turns long bins into trees).
- **Part C:** growth from 16 adds 2 each time it doubles: 16 → 34 → 70 → 142 → 286. `new StringBuilder("abc")` gets `3 + 16 = 19`. After `€`, the capacity is still 19 chars, but the array is 38 bytes; setting the length back to 3 and appending `d` doesn't make it LATIN1 again.
- **Part D:** with `invokedynamic`, the bytecode names only the shape (`(String, int) → String`) and a recipe with the constant `"="`; the strategy is chosen at run time, so later JDKs can make old class files faster.
- **Part E:** `"tick" + "et"` is folded into the literal `"ticket"` by `javac`, so it is the same interned object; `run + "et"` is computed at run time and is a new object until `intern()`.

## 4. Building strings and hashing, timed
> **In one line:** `s += c` is quadratic (6,484–8,258 us for 10,000 chars, 167,853–209,170 us for 50,000), a `StringBuilder` is linear (22–34 and 103–175 us), presizing saves a little more; a long string's hash costs about 0.92–0.95 ns a char once and then nothing; Latin-1 halves the memory, and `indexOf` was only a little faster on it.
>
> **Picture:** reprinting the whole label for every letter against writing on a whiteboard.

```java
public class StringTimed {                                                      // Backend Day 93, timed: building strings, hashing long strings, Latin-1 against UTF16
    static volatile Object sink;
    static String plus(int n) { String s = ""; for (int i = 0; i < n; i++) s += 'x'; return s; }
    static String builder(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append('x'); return b.toString(); }
    static String presized(int n) { StringBuilder b = new StringBuilder(n); for (int i = 0; i < n; i++) b.append('x'); return b.toString(); }
    static long best(java.util.function.IntFunction<String> f, int n, int reps) {
        long b = Long.MAX_VALUE; for (int r = 0; r < reps; r++) { long t = System.nanoTime(); String s = f.apply(n); b = Math.min(b, System.nanoTime() - t); if (s.length() != n) throw new AssertionError(); sink = s; } return b;
    }
    public static void main(String[] a) {
        for (int i = 0; i < 20_000; i++) { sink = plus(20); sink = builder(20); sink = presized(20); }   // warm the real methods
        System.out.println("building an n-char string one char at a time, best of 5, microseconds");
        System.out.printf("  %8s %14s %14s %14s%n", "n", "s += c", "StringBuilder", "presized");
        for (int n : new int[]{1_000, 10_000, 50_000})
            System.out.printf("  %,8d %,14d %,14d %,14d%n", n, best(StringTimed::plus, n, 5) / 1_000, best(StringTimed::builder, n, 5) / 1_000, best(StringTimed::presized, n, 5) / 1_000);
        System.out.println("hashCode of a new 10,000,000-char string: first call computes, second reads the cached field (ns)");
        long first = Long.MAX_VALUE, second = Long.MAX_VALUE;
        for (int r = 0; r < 5; r++) { String s = new String("ab".repeat(5_000_000).toCharArray()); long t = System.nanoTime(); int h1 = s.hashCode(); long t1 = System.nanoTime(); int h2 = s.hashCode(); long t2 = System.nanoTime();
            if (h1 != h2) throw new AssertionError(); first = Math.min(first, t1 - t); second = Math.min(second, t2 - t1); }
        System.out.printf("  first %,d ns (%.2f ns a char), second %,d ns%n", first, first / 1e7, second);
        String lat = "a".repeat(10_000_000) + "needle", wide = "a".repeat(10_000_000) + "needle€";
        long lt = Long.MAX_VALUE, wt = Long.MAX_VALUE;
        for (int r = 0; r < 20; r++) { long t = System.nanoTime(); int i1 = lat.indexOf("needle"); long t1 = System.nanoTime(); int i2 = wide.indexOf("needle"); long t2 = System.nanoTime();
            if (i1 != i2) throw new AssertionError(); lt = Math.min(lt, t1 - t); wt = Math.min(wt, t2 - t1); }
        System.out.printf("indexOf(\"needle\") at the end of 10,000,000 chars: LATIN1 %,d us, UTF16 %,d us (%.1fx); memory %,d vs %,d bytes%n", lt / 1_000, wt / 1_000, (double) wt / lt, lat.length(), 2L * wide.length());
    }
}
```

Real output (JDK 21):

```text
building an n-char string one char at a time, best of 5, microseconds
         n         s += c  StringBuilder       presized
     1,000             76              1              1
    10,000          8,258             26             23
    50,000        174,366            126            112
hashCode of a new 10,000,000-char string: first call computes, second reads the cached field (ns)
  first 9,411,693 ns (0.94 ns a char), second 1,824 ns
indexOf("needle") at the end of 10,000,000 chars: LATIN1 2,306 us, UTF16 3,415 us (1.5x); memory 10,000,006 vs 20,000,014 bytes
```

| n chars, one at a time | `s += c` (us) | `StringBuilder` (us) | presized (us) |
|---|---|---|---|
| 1,000 | 73–101 | 1–3 | 1–3 |
| 10,000 | 6,484–8,258 | 22–34 | 17–29 |
| 50,000 | 167,853–209,170 | 103–175 | 81–150 |

- **Quadratic vs linear:** 5 times more chars made `s += c` about 20 to 30 times slower (each append copies everything so far: about n²/2 bytes, 1.25 billion for 50,000), while the builder grew about 3 to 8 times (small times are noisy). The JIT does not turn a `+=` loop into a builder: each `+=` is its own `invokedynamic` call that allocates a new string.
- **Presizing** (`new StringBuilder(n)`) skips the copies made while growing (16 → 34 → … → 73,726 is 12 copies, about 2n chars copied in total) and was a bit faster.
- **The hash is computed once:** 9,176,177–9,459,865 ns for 10,000,000 chars (0.92–0.95 ns a char), then 1,622–2,218 ns for the second call. That second number is mostly the cost of the timer calls and an uncompiled method, not of reading a field.
- **Latin-1 halves memory** (10,000,006 against 20,000,014 bytes) and `indexOf` took 1,789–2,306 us against 1,997–3,415 us (1.0–1.5 times): both are vectorised intrinsics, and at 0.2 ns a char the scan is bound by memory bandwidth more than by the char size.

## 5. Patterns in production practice
> **In one line:** use a builder in loops, presize when you know the size, let `+` handle one-line expressions, compare with `equals`, and be careful with hashes from user input.
>
> **Picture:** the house rules for labels and whiteboards.

- **One expression: just use `+`.** `"user=" + id + " status=" + s` is one `invokedynamic`, as fast as a hand-written builder or faster.
- **Loops: a `StringBuilder`,** or `String.join`, `Collectors.joining`, `StringJoiner`. Presize for big outputs (`new StringBuilder(rows * 40)`).
- **`StringBuffer`** is the old synchronized version; there's no reason to use it in new code.
- **Logging:** use placeholders (`log.debug("user {}", id)`) so the string isn't built when the level is off.
- **Keys from users in a `HashMap`:** `String.hashCode` is predictable, so attackers can send colliding keys; `HashMap` trees long bins (backend Day 76), and request-size limits cap the damage.
- **Memory:** compact strings make Latin-1 text half the size; one emoji in a big string doubles it. Deduplication of equal strings in the heap is a G1 option (`-XX:+UseStringDeduplication`), as I know it.
- **Don't intern user input:** the string table is a native hash table; interning millions of distinct values costs memory and time. Use a `HashMap` as your own pool if you need deduplication.
- **Passwords:** a `char[]` you can clear is preferred over a `String` that lingers until garbage collected.

## 6. Java built-ins used today, explained
> **In one line:** the pieces the programs use and what they do inside.
>
> **Picture:** the tools on the bench.

- **`Field.setAccessible(true)`:** reflection into `java.base` needs `--add-opens java.base/java.lang=ALL-UNNAMED` since JDK 16 (strong encapsulation); without it, it throws `InaccessibleObjectException`.
- **`String.hashCode()`:** if `hash == 0 && !hashIsZero`, compute with `StringLatin1.hashCode` or `StringUTF16.hashCode` (the same polynomial, over bytes or chars), then store `hash` or set `hashIsZero`.
- **`new String(char[])`:** tries to compress the chars to Latin-1 (`StringUTF16.compress`); if any char is above 255, it keeps a UTF16 copy.
- **`StringBuilder.append(char)`:** `ensureCapacityInternal(count + 1)`; if LATIN1 and the char fits, store one byte; otherwise `inflate()` (copy every byte into two) and store two bytes.
- **`ensureCapacityInternal` and `newCapacity`:** if the minimum is above the capacity, copy to `max(minimum, 2 × old + 2)` chars (through `ArraysSupport.newLength`, which also caps the size near `Integer.MAX_VALUE`).
- **`StringBuilder.toString()`:** copies the bytes into a new `String` (compressing if possible), so the builder can keep changing.
- **`String.substring`:** copies the range into a new array (since JDK 7u6), so a small substring doesn't keep a huge parent alive.
- **`String.intern()`:** looks the string up in the JVM's string table and returns the shared instance.
- **`ToolProvider.findFirst("javac")` / `("javap")`:** runs the JDK's tools inside the same JVM, as if from the command line.
- **`String.indexOf(String)`:** an intrinsic; for Latin-1 strings, the JIT uses vector instructions that compare many bytes at once.

## 7. Common mistakes
> **In one line:** `+=` in loops, `==` for comparison, assuming one char is one character, and trusting `Math.abs(hashCode())`.

1. **`s += x` in a loop:** quadratic; 167,853–209,170 us against 103–175 us for 50,000 chars here.
2. **Comparing with `==`:** works for literals by accident (interning), fails for runtime strings.
3. **`length()` as "number of characters":** emoji and other characters above U+FFFF are two `char`s; use `codePointCount` or a `BreakIterator` for what users see.
4. **`Math.abs(s.hashCode()) % n` for a bucket:** `Math.abs(Integer.MIN_VALUE)` is negative; use `Math.floorMod(h, n)` or `(h & 0x7fffffff) % n`.
5. **Using `StringBuffer`** out of habit: it locks on every call.
6. **Building log messages when logging is off.**
7. **Interning unbounded user input.**
8. **Assuming `substring` is O(1)** and shares memory: it copies.
9. **Expecting a builder to shrink:** `setLength(0)` keeps the big array; `trimToSize()` or a new builder frees it.
10. **One wide char in a huge string** doubling its memory, unnoticed.
11. **Reflection into `String` internals** in production code: private fields change between JDK versions.

## 8. Every-corner checklist
> **In one line:** the questions to answer before calling it done.

- [ ] Strings built in loops use a builder, `join` or a collector; big outputs are presized.
- [ ] Comparisons use `equals` (or `equalsIgnoreCase`, or a `Collator` for human sorting).
- [ ] Character counts for users use code points or grapheme clusters, not `length()`.
- [ ] Hash-based bucketing uses `floorMod`, not `Math.abs`.
- [ ] Maps keyed by user strings have size limits.
- [ ] Logging uses placeholders.
- [ ] Long-lived builders are trimmed or replaced.
- [ ] Interning only for a small, known set of values.
- [ ] Secrets in `char[]` that are cleared after use.
- [ ] Code doesn't depend on `String`'s private fields.

## 9. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How is a String stored since Java 9?** A `byte[]` and a `coder`: one byte per char if all chars are Latin-1, else two (UTF-16); plus a cached hash.
2. **Why is String immutable?** Safe sharing across threads, safe as a hash key, safe to cache the hash, safe to intern literals, and security (a checked file name can't change after the check).
3. **How does `hashCode` work?** `h = 31 * h + c` for each char, in `int` arithmetic, computed on the first call and cached; a zero hash is cached through a flag.
4. **Why 31?** An odd prime that spreads well, and `31 * h` is `(h << 5) − h`, which compilers make cheap.
5. **Default capacity and growth of `StringBuilder`?** 16 (or `length + 16` from a string); grows to `max(needed, 2 × old + 2)`; appending 200 chars goes 16 → 34 → 70 → 142 → 286.
6. **What happens when you append `€` to a Latin-1 builder?** It inflates: the array is copied to two bytes per char, and it stays UTF16.
7. **`StringBuilder` vs `StringBuffer` vs `+`?** `+` in one expression compiles to `invokedynamic` and is fine; in a loop, use `StringBuilder`; `StringBuffer` is synchronized and legacy.
8. **`==` vs `equals` vs `intern`?** `==` compares references; literals are interned so equal literals are the same object; `intern()` returns the shared copy; always use `equals` for content.
9. **Does `substring` share the array?** Not since JDK 7u6; it copies.
10. **Why might `Math.abs(s.hashCode())` be negative?** If the hash is `Integer.MIN_VALUE` (for example `"polygenelubricants"`), its absolute value doesn't fit in an `int`.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"A report endpoint takes 20 seconds for a large export."** Look for `+=` on a `String` in a loop; switch to a presized `StringBuilder` or a streaming writer.
2. **"Our heap is full of `byte[]` after we added emoji support to chat messages."** One wide char doubles a string; check the share of UTF16 strings in a heap dump.
3. **"A cache keyed by `Math.abs(key.hashCode()) % 16` threw `ArrayIndexOutOfBoundsException` once in production."** A key hashed to `Integer.MIN_VALUE`; use `Math.floorMod`.
4. **"Login with the right password fails for some users after a refactor."** A `==` comparison replaced `equals`; it worked in tests with literals.
5. **"A public API slowed to a crawl under a request with 100,000 form fields."** Hash flooding with colliding keys; limit parameter counts and sizes.
6. **"Memory grows after we started interning every incoming product name."** The string table holds them all; use a bounded map or stop interning.
7. **"A text field's limit of 280 characters cuts emoji in half."** `length()` and `substring` work on UTF-16 code units; count and cut by code points or grapheme clusters.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 93 practice problems](day-93-practice-problems.md): 12 Java problems (P01–P12) on hashing, compact storage, builder growth and inflation, concatenation costs, interning, code points and safe bucketing, each checked against Python with a planted bug.
- **Quick revision:**
  - `String` = `byte[]` + `coder` (LATIN1 one byte, UTF16 two) + cached `hash` (+ `hashIsZero`).
  - `hashCode` = `31 * h + c`; `"Aa"` = `"BB"` = 2,112; `Math.abs` can be negative.
  - Builder: 16 or `len + 16`; grow to `max(need, 2 × old + 2)`; inflate on the first wide char, never back; `toString` copies.
  - `+` in one expression = `invokedynamic`; `+=` in a loop is quadratic (167,853–209,170 us against 103–175 us for 50,000 chars here).
  - Literals interned; `equals` for content; `substring` copies.
