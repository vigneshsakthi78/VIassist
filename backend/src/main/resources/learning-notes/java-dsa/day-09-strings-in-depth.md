# Day 9: Strings in Depth (immutability, String pool, StringBuilder)

## 1. Simple explanation
> **In one line:** a String is an unchangeable sequence of characters; every "change" really makes a new String.
>
> **Picture:** a printed sticker: to fix a typo you print a new sticker; the old one stays as it was.

A **String** is a piece of text: a sequence of characters like `"MACK-DMS"`. In Java, a String is an **object** of the class `String`, and it is **immutable**: once created, its characters can never change. Every "change" actually creates a brand-new String.

**Child-level picture:** a String is like a word carved in stone. You can't rub out a letter. If you want a different word, you carve a new stone. A `StringBuilder` is like a whiteboard: you can write, erase and add letters on the same board.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **String** | Immutable sequence of characters (class `java.lang.String`) |
| **Immutable** | Cannot be changed after creation |
| **String literal** | Text written in double quotes in code: `"hello"` |
| **String pool** (String constant pool) | A special area in the heap where Java keeps one shared copy of each literal |
| **Interning** | Putting a String into the pool (or getting the pooled copy): `s.intern()` |
| **Concatenation** | Joining strings: `"a" + "b"` |
| **`StringBuilder`** | Mutable, fast, not thread-safe text builder |
| **`StringBuffer`** | Mutable, thread-safe (synchronized), older and slower |
| **Substring** | A part of a string: `"server".substring(0, 3)` → `"ser"` |
| **Unicode / UTF-16** | Java stores characters as UTF-16 code units (`char` = 2 bytes) |
| **Lexicographic order** | Dictionary order, comparing character codes from left to right (example: `"10".compareTo("9")` is negative, because '1' < '9') |
| **Code point** | One real character number in Unicode; emoji need two `char`s (a surrogate pair) (example: `"😀".length()` is 2, but it is one code point) |
| **Regex (regular expression)** | A pattern language used by `split`, `replaceAll` and `matches` (example: `"\\s+"` means one or more blanks) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Character code** | The number Java stores for a character | `'A'` is 65, `'a'` is 97 |
| **Index (in a String)** | The position of a character, starting at 0 | in `"dms"`, `charAt(0)` is `'d'` |
| **Frequency array** | An array with one counter per possible letter | `int[26]`, slot `c - 'a'` |
| **Buffer** | A growing box of characters that you can change | the array inside `StringBuilder` |
| **Capacity** | How many characters the buffer can hold before it must grow | 16 for `new StringBuilder()` |
| **Delimiter** | The separator you split on or join with | `","` in `"a,b,c"` |
| **Escape** | A backslash that makes a special character ordinary | `"\\."` means a real dot in a regex |
| **Whitespace** | Spaces, tabs and line breaks | `' '`, `'\t'`, `'\n'` |
| **Locale** | Language and country rules (they change upper and lower case for some letters) | `Locale.ROOT` for neutral rules |
| **Format specifier** | A placeholder in a format string | `%s` for text, `%d` for whole numbers |
| **Hash code** | A number worked out from the text, used by `HashMap` to find it fast | `"abc".hashCode()` is 96354 |

## 3. Creating Strings and the String pool
> **In one line:** string literals are shared from a pool, while `new String(...)` always makes a fresh object.
>
> **Picture:** a library: everyone who asks for the same book title gets pointed to the same copy (the pool); `new` buys you a private copy.

```java
String a = "hello";               // literal: goes into the String pool
String b = "hello";               // same literal: Java REUSES the pooled object
String c = new String("hello");   // 'new' always creates a separate object on the heap
String d = c.intern();            // returns the pooled "hello"
System.out.println(a == b);       // true  -> same object from the pool
System.out.println(a == c);       // false -> c is a different object
System.out.println(a.equals(c));  // true  -> same characters
System.out.println(a == d);       // true  -> intern gave back the pooled one
String e = "hel" + "lo";          // both are constants: joined at COMPILE time -> pooled "hello"
System.out.println(a == e);       // true
String part = "hel";  // a variable, not a constant
String f = part + "lo";           // involves a variable: built at RUNTIME -> new object
System.out.println(a == f);       // false
final String fixed = "hel";  // final + a literal value = a compile-time constant
System.out.println(a == (fixed + "lo")); // true: final constant counts as compile-time constant
```
```
Heap
 ├── String pool: ["hello"]  <- a, b, d, e point here
 └── other objects: "hello" (from new)  <- c points here
```
**How many objects does `new String("hello")` create?** Up to two: the literal `"hello"` in the pool (if not already there) and the new object on the heap.

Since Java 7, the pool lives in the main heap (earlier it was in PermGen), so pooled strings can be garbage collected.

## 4. Why are Strings immutable? (top interview question)
> **In one line:** Strings can't change, so they are safe to share, to cache their hash, to use as map keys, and to pass across threads.
>
> **Picture:** a signed contract: because nobody can alter it after signing, everyone can safely keep a copy.

1. **String pool safety:** many variables share one pooled object. If one could change it, all others would see the change.
2. **Security:** file paths, URLs, DB connection strings, class names and usernames are Strings. They can't be altered after validation.
3. **Thread safety:** immutable objects can be shared between threads with no locking.
4. **Hash caching:** a String's `hashCode` is computed once and cached, making it a fast, reliable `HashMap` key.
5. **Class loading:** class names are Strings; immutability guarantees the right class is loaded.

```java
String s = "data";  // a String: its characters can never change
s.toUpperCase();                 // creates "DATA" but nobody keeps it: s is unchanged
System.out.println(s);           // data
s = s.toUpperCase();             // store the new object; the variable now points to "DATA"
System.out.println(s);           // DATA  (the old "data" object itself never changed)
```
The `String` class is also declared `final`, so nobody can create a mutable subclass.

## 5. Essential String methods
> **In one line:** `length`, `charAt`, `substring`, `indexOf`, `split`, `trim`/`strip`, `replace` and `toUpperCase` each return a new value.
>
> **Picture:** the tools on a pencil case: each one does one small job to the text.

```java
String log = "  2026-12-01 10:15:32 ERROR [DmsUpload] File upload failed  ";  // a raw log line with spaces at both ends
String t = log.trim();                                   // remove spaces at both ends (strip() is Unicode-aware)
System.out.println(t.length());                          // number of characters
System.out.println(t.charAt(0));                         // '2' first character
System.out.println(t.indexOf("ERROR"));                  // 20: position of first match, -1 if absent
System.out.println(t.lastIndexOf('e'));                  // last position of 'e'
System.out.println(t.contains("upload"));                // true (case-sensitive)
System.out.println(t.startsWith("2026") + " " + t.endsWith("failed")); // true true
System.out.println(t.substring(11, 19));                 // 10:15:32 (begin inclusive, end exclusive)
System.out.println(t.substring(20));                     // from index 20 to the end
System.out.println(t.toLowerCase().contains("upload"));  // case-insensitive check
System.out.println(t.replace("ERROR", "WARN"));          // replace all occurrences (returns a new String)
String[] parts = t.split(" ");                           // split by a regex (here one space)
System.out.println(parts[2]);                            // ERROR
System.out.println(String.join("|", "a", "b", "c"));     // a|b|c
System.out.println("ERROR".equalsIgnoreCase("error"));   // true
System.out.println("apple".compareTo("banana"));         // negative: "apple" sorts before "banana"
System.out.println("".isEmpty() + " " + "   ".isBlank()); // true true (isBlank Java 11+)
System.out.println("ab".repeat(3));                      // ababab (Java 11+)
char[] chars = "dms".toCharArray();                      // String -> char array
System.out.println(new String(chars) + String.valueOf(42)); // char array -> String, int -> String
System.out.println("a,b,,c".split(",").length);          // 4 (empty string between ,, kept)
System.out.println("a.b.c".split("\\.").length);         // 3: '.' is regex "any char", so escape it
```

## 6. Comparing Strings
> **In one line:** use `equals` for the same text, `compareTo` for dictionary order, and `==` only to ask "is it the very same object?".
>
> **Picture:** two copies of the same book: `equals` says same story, `==` asks whether it's literally the same copy in your hand.

| Method | Checks |
|---|---|
| `a == b` | same object? (almost never what you want) |
| `a.equals(b)` | same characters, case-sensitive |
| `a.equalsIgnoreCase(b)` | same characters, ignoring case |
| `a.compareTo(b)` | dictionary order: negative, 0, positive |
| `Objects.equals(a, b)` | null-safe equals |

```java
String level = null;  // a missing value
System.out.println("ERROR".equals(level));               // false, no crash (constant first)
System.out.println(java.util.Objects.equals(level, null)); // true
// level.equals("ERROR") would throw NullPointerException
```

**Dry run: `"apple".compareTo("apricot")`**

| Position | char in "apple" | char in "apricot" | Equal? |
|---|---|---|---|
| 0 | a | a | yes |
| 1 | p | p | yes |
| 2 | p (112) | r (114) | **no**: the result is 112 − 114 = **−2** |

When one string runs out first (`"a".compareTo("ab")`), the result is the length difference: 1 − 2 = **−1**.

## 7. Concatenation cost and StringBuilder
> **In one line:** `+` in a loop copies the whole text every time (O(n²)); `StringBuilder` appends in place (O(n)).
>
> **Picture:** rewriting a whole letter every time you add a word, versus just writing the next word at the end.

Because Strings are immutable, `s = s + x` inside a loop creates a new String every time and copies all previous characters. For n iterations that's 1 + 2 + ... + n character copies = **O(n²)**.

```java
public class BuilderDemo {  // times String += against StringBuilder
    public static void main(String[] args) {  // the program starts here
        int n = 20000;  // how many pieces to add
        long t1 = System.nanoTime();  // start the clock (nanoseconds)
        String slow = "";  // start with empty text
        for (int i = 0; i < n; i++) slow += "x";          // new String each time: O(n^2) total
        long t2 = System.nanoTime();  // stop the first clock
        StringBuilder sb = new StringBuilder();           // one growing buffer
        for (int i = 0; i < n; i++) sb.append("x");       // amortized O(1) each: O(n) total
        String fast = sb.toString();                      // create the final String once
        long t3 = System.nanoTime();  // stop the second clock
        System.out.println(slow.length() == fast.length()); // true
        System.out.println("String += took " + (t2 - t1) / 1_000_000 + " ms, StringBuilder took " + (t3 - t2) / 1_000_000 + " ms");  // the times change from run to run; StringBuilder is always far faster
    }
}
```
A single line like `"a" + x + "b"` is fine: the compiler optimizes it (Java 9+ uses `invokedynamic` / `StringConcatFactory`). The problem is only `+=` **inside loops**.

### StringBuilder methods
```java
StringBuilder sb = new StringBuilder("DMS");  // a builder that starts with "DMS"
sb.append("-").append(2026);           // chaining: DMS-2026 (append returns the same builder)
sb.insert(0, "MACK-");                 // MACK-DMS-2026
sb.replace(0, 4, "mack");              // mack-DMS-2026
sb.deleteCharAt(sb.length() - 1);      // mack-DMS-202
sb.delete(8, sb.length());             // mack-DMS
sb.setCharAt(0, 'M');                  // Mack-DMS
System.out.println(sb);                // Mack-DMS
System.out.println(sb.reverse());      // SMD-kcaM (reverse in place)
System.out.println(sb.length() + " " + sb.indexOf("D")); // 8 2 (sb is reversed now: SMD-kcaM)
String result = sb.toString();         // convert back to an immutable String
System.out.println(result);  // SMD-kcaM
```
Internally a `StringBuilder` holds a resizable array (default capacity 16). When full it grows to about `2 × old + 2` and copies. Give a size hint if you know it: `new StringBuilder(10_000)`.

## 8. String vs StringBuilder vs StringBuffer
> **In one line:** String is immutable, StringBuilder is mutable and fast, and StringBuffer is mutable and thread-safe but slower.
>
> **Picture:** a printed page, a whiteboard, and a whiteboard with a lock on it.

| | `String` | `StringBuilder` | `StringBuffer` |
|---|---|---|---|
| Mutable | No | Yes | Yes |
| Thread-safe | Yes (immutable) | No | Yes (synchronized methods) |
| Speed for many edits | Slow | Fastest | Slower than Builder (locking) |
| Since | 1.0 | 1.5 | 1.0 |
| Use when | value won't change, map keys, constants | building text in one thread (most cases) | legacy code / shared between threads |
| `equals` compares content? | Yes | No (reference; compare `toString()` or use `compareTo` Java 11+) | No |

## 9. Characters and common String algorithms
> **In one line:** most string problems are character loops: count, compare from both ends, or map each character to a number.
>
> **Picture:** reading a word letter by letter with your finger.

```java
public class StringAlgos {  // small String jobs, one method each
    static boolean isPalindrome(String s) {           // two pointers from both ends: O(n) time, O(1) space
        int i = 0, j = s.length() - 1;  // one pointer at each end
        while (i < j) {  // until they meet
            if (s.charAt(i) != s.charAt(j)) return false;  // a mismatch: not a palindrome
            i++; j--;  // both pointers move inward
        }
        return true;  // every pair matched
    }
    static String reverse(String s) {  // reverse by letting StringBuilder do it
        return new StringBuilder(s).reverse().toString(); // O(n)
    }
    static int countVowels(String s) {  // count a, e, i, o, u in any case
        int count = 0;  // none yet
        for (char ch : s.toLowerCase().toCharArray()) {  // look at each character in lower case
            if ("aeiou".indexOf(ch) >= 0) count++;     // is ch one of the vowels?
        }
        return count;  // the count
    }
    static boolean isAnagram(String a, String b) {     // same letters, different order? O(n)
        if (a.length() != b.length()) return false;  // different lengths can never be anagrams
        int[] freq = new int[26];                       // one counter per letter a..z
        for (int i = 0; i < a.length(); i++) {  // walk both words together
            freq[a.charAt(i) - 'a']++;                  // 'c' - 'a' = 2 -> index of letter c
            freq[b.charAt(i) - 'a']--;  // the same letter in b takes one away
        }
        for (int f : freq) if (f != 0) return false;  // any counter not back to 0 means a difference
        return true;  // all counters are 0: same letters
    }
    public static void main(String[] args) {  // the program starts here
        System.out.println(isPalindrome("madam") + " " + isPalindrome("dms"));  // true false
        System.out.println(reverse("WildFly"));                                 // ylFdliW
        System.out.println(countVowels("Vignesh Sakthirajan"));                 // 6
        System.out.println(isAnagram("listen", "silent"));                      // true
        System.out.println(Character.isDigit('7') + " " + Character.isLetter('x') + " " + Character.isWhitespace(' '));  // true true true
        System.out.println((char) ('a' + 2) + " " + ('z' - 'a') + " " + (int) 'A'); // c 25 65
    }
}
```
The `int[26]` frequency trick is used in dozens of interview problems (anagrams, first unique character, ransom note...).

**Dry run: is `"racecar"` a palindrome?** (two pointers from both ends)

| Step | i | j | `s[i]` | `s[j]` | Same? |
|---|---|---|---|---|---|
| 1 | 0 | 6 | r | r | yes |
| 2 | 1 | 5 | a | a | yes |
| 3 | 2 | 4 | c | c | yes |
| 4 | 3 | 3 | | | i < j is false: stop, **palindrome** |

There are n / 2 comparisons, so O(n) time and O(1) space. The first mismatch returns `false` straight away.

## 10. Text blocks and formatting (modern Java)
> **In one line:** `"""` text blocks hold multi-line text, and `formatted` or `String.format` fill templates.
>
> **Picture:** a pre-printed letter with blanks to fill in.

```java
String json = /* a Java 15+ text block starts on the next line */ """
    {
      "doc": "invoice.pdf",
      "status": "UPLOADED"
    }
    """;                                         // Java 15+ text block: multi-line, no \n needed
System.out.print(json);  // print the text block exactly as laid out
String msg = "User %s uploaded %d files".formatted("vignesh", 3); // Java 15+
System.out.println(msg);  // User vignesh uploaded 3 files
```

## 11. Time and space complexity
> **In one line:** how much time and memory each strings operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Time |
|---|---|
| `length()`, `charAt(i)` | O(1) |
| `equals`, `compareTo`, `indexOf`, `contains`, `replace`, `toUpperCase` | O(n) |
| `substring` | O(k) for length k (Java 7u6+ copies the characters) |
| `a + b` | O(len(a) + len(b)) |
| `+=` in a loop of n | O(n²) total |
| `StringBuilder.append` | amortized O(1) per char |
| `hashCode()` | O(n) the first time, then O(1) (cached) |
Space: a String of n chars is O(n). Since Java 9, **Compact Strings** store Latin-1 text in 1 byte per char (UTF-16 only when needed), roughly halving memory for typical English text.

## 12. Common mistakes
> **In one line:** the bugs people really make with strings, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Comparing with `==` instead of `.equals()`.
- Calling `s.trim()` / `s.replace()` / `s.toUpperCase()` without storing the result.
- `+=` in loops (O(n²)).
- `split(".")` or `split("|")` without escaping (`"\\."`, `"\\|"`), since `split` takes a regex.
- `substring(begin, end)`: end is exclusive; going past `length()` throws `StringIndexOutOfBoundsException`.
- Calling a method on a null String → NPE. Put the constant first: `"X".equals(s)`.
- Comparing two `StringBuilder`s with `equals` (compares references).
- Using `String` to hold passwords (immutable, stays in memory until GC; `char[]` can be wiped).

### Every-corner checklist (run through it before you say "done")
- **Null:** `null + "!"` is `"null!"` (no exception), but `"a".concat(null)`, `s.length()` and `s.equals(...)` on a null `s` throw an NPE. `"text".equals(s)` and `Objects.equals(a, b)` are null-safe. `String.valueOf((Object) null)` is `"null"`.
- **Empty and blank:** `"".isEmpty()` is true, while `"   ".isEmpty()` is false and `"   ".isBlank()` is true. `"abc".indexOf("")` is 0 and `contains("")` is true.
- **`substring` bounds:** `substring(begin, end)` excludes `end`. `"hello".substring(5)` is `""` (legal), but `substring(3, 2)` throws `StringIndexOutOfBoundsException`.
- **Regex surprises:** `replaceAll(".", "-")` replaces **every** character, because `.` means "any character". `replace(".", "-")` is literal. `$` and `\\` in a replacement string are special, so use `Matcher.quoteReplacement` or plain `replace`.
- **Numbers as text:** `"10".compareTo("9")` is negative (−8), because comparison is character by character. Parse numbers before you compare them.
- **Case and locale:** `"TITLE".toLowerCase()` in a Turkish locale gives `"tıtle"` (a dotless ı). Use `toLowerCase(Locale.ROOT)` for keys, file names and protocol words.
- **Unicode:** an emoji is 2 `char`s: `"😀".length()` is 2. `charAt` can split it in half, so use `codePointCount` and `codePoints()` for real character counts. (`StringBuilder.reverse` keeps such pairs together.)
- **`char` maths:** `'a' + 'b'` is the int 195, not `"ab"`. Start with `""` or use `String.valueOf(char)`.
- **Immutability bugs:** `s.toUpperCase();` without assigning the result changes nothing.
- **`trim` vs `strip`:** `trim()` removes only characters ≤ U+0020, while `strip()` also removes Unicode blanks such as the em space (U+2003).
- **Joining nothing:** `String.join(",", emptyList)` is `""`, and `"ab".repeat(0)` is `""`.

- **Not found is −1:** `indexOf` and `lastIndexOf` return −1 when the text is missing. Check for it before you use the result in `substring`, or you get an exception.
- **`split` drops empty pieces at the end:** `"a,b,,".split(",")` has 2 parts, but `",a".split(",")` has 2 parts with an empty first one. Pass `-1` as the limit (`split(",", -1)`) to keep the trailing empties. `"".split(",")` has 1 part: the empty string.
- **Letter maths only works for the letters you planned for:** `freq[c - 'a']` crashes on `'A'` (index −32) or a space. Lower-case first, and skip anything that is not `a` to `z`.
- **`charAt(length())` throws:** the last valid index is `length() - 1`. An empty String has no `charAt(0)`.
- **`StringBuilder` is not a String:** `sb.equals("abc")` is false, even when `sb` holds `abc`. Call `toString()` first.

## 13. Interview questions with answers
> **In one line:** short questions an interviewer asks about strings, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Why is String immutable?** Pool sharing, security, thread safety, cached hash code for map keys, safe class loading.
2. **What is the String pool?** A heap area storing one shared instance per distinct literal so identical literals reuse the same object.
3. **`==` vs `equals()` for Strings?** `==` compares references; `equals` compares characters.
4. **How many objects in `String s = new String("abc");`?** Up to two: the pooled literal (if not already there) and the heap object.
5. **String vs StringBuilder vs StringBuffer?** Immutable vs mutable unsynchronized vs mutable synchronized. Use StringBuilder for building strings in one thread.
6. **What does `intern()` do?** Returns the pooled copy of the string, adding it to the pool if absent.
7. **Is `String` thread-safe?** Yes, because it's immutable.
8. **Why is `String` a popular `HashMap` key?** Immutable (hash never changes) and its hash is cached.
9. **Why is `char[]` preferred for passwords?** You can overwrite it after use; a String stays in memory (possibly in the pool) until garbage collected and can leak via heap dumps or logs.
10. **What does `"a" + 1 + 2` give vs `1 + 2 + "a"`?** `"a12"` vs `"3a"` (left to right).
11. **Is `String` final? Why?** Yes, so no subclass can break immutability.
12. **What happens on `"abc".substring(1, 5)`?** `StringIndexOutOfBoundsException` (end > length).
13. **Can you compare StringBuilders with equals?** No, `StringBuilder` doesn't override `equals`. Compare `sb1.toString().equals(sb2.toString())` or `sb1.compareTo(sb2) == 0` (Java 11+).
14. **What are Compact Strings?** Java 9+ optimization storing Latin-1 strings in a `byte[]` with 1 byte per char.

15. **How do you count how many times each character appears?** For `a` to `z`, an `int[26]` with `freq[c - 'a']++`, O(n) time and O(1) space. For any characters, a `HashMap<Character, Integer>`.
16. **How do you reverse the words in a sentence, not the letters?** `trim().split("\\s+")`, then join the parts from last to first with a space. O(n) time and O(n) space.
17. **What is the time of `s.indexOf(t)`?** O(n × m) in the worst case for the simple scan the JDK uses (n = text length, m = pattern length). Fast in practice for short patterns.
18. **Why does `new StringBuilder(10_000)` help?** It starts with room for 10,000 characters, so the buffer never has to grow and copy while you append.

## 14. Scenario-based questions
> **In one line:** real work situations where strings decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A report generator builds a 50 MB CSV with `csv += row + "\n"` in a loop over 200,000 rows and takes minutes. Fix it.**
   Use a `StringBuilder` (with an initial capacity) or better, stream rows straight to a `BufferedWriter` so the whole file never sits in memory.
2. **A login check `if (inputRole == "ADMIN")` works in unit tests but fails in production. Why?**
   In tests both were literals (same pooled object), so `==` was true. In production the role comes from a DB/HTTP request (a new object), so `==` is false. Use `"ADMIN".equals(inputRole)`.
3. **You need to extract the timestamp, level and logger from WildFly lines like `2026-12-01 10:15:32,481 ERROR [com.app.DmsUpload] (default task-12) Upload failed`. How?**
   For simple fixed formats, `indexOf`/`substring` or `split(" ", 4)` (limit keeps the message intact). For robustness, a precompiled `Pattern` like `^(\S+ \S+) (\w+)\s+\[([^\]]+)\]`. Compile the regex once outside the loop.
4. **A heap dump of a WildFly server shows millions of duplicate String objects like "UPLOADED", "PENDING". How can you reduce memory?**
   Use enums or constants for fixed values, intern repeated values that come from parsing, or enable G1's `-XX:+UseStringDeduplication`.
5. **A CSV parser using `line.split("|")` returns every character separately. Why?**
   `|` is a regex OR meaning "empty or empty", so it splits between every character. Use `split("\\|")` or `Pattern.quote("|")`.
6. **Security review flags `String password` in your login service. What's the concern and the fix?**
   Strings are immutable and may linger in memory and heap dumps; use `char[]` and clear it (`Arrays.fill(pw, '\0')`) after use, and never log it.

## 15. Practice tasks
> **In one line:** problems to solve on your own so that strings becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Reverse each word of a sentence but keep word order ("hello world" → "olleh dlrow").
2. Count the occurrences of each character in a string (use `int[256]` or a map).
3. Check if two strings are anagrams (ignore spaces and case).
4. Find the first non-repeating character in a string.
5. Compress a string: "aaabbc" → "a3b2c1" using `StringBuilder`.
6. From a log line, extract the level and the text inside `[ ]`.
7. Prove the pool to yourself: test `==` on literals, `new String`, concatenation of constants vs variables, and `intern()`.

## 15b. How it works inside (built-ins used in this note)
> **In one line:** `hashCode`, `equals`, `compareTo`, `indexOf` and `StringBuilder` growth, rewritten and tested against the JDK.
>
> **Picture:** taking the back off a watch to see the gears.

_Added 2 Dec 2026. "Inside" code is simplified, but the idea matches the real JDK 21 source._

### What a `String` object really looks like
```java
public final class String {                 // final: nobody can make a changeable subclass
    private final byte[] value;             // the characters, stored as bytes
    private final byte coder;               // 0 = LATIN1 (1 byte per char), 1 = UTF16 (2 bytes per char)
    private int hash;                       // cached hashCode, 0 until first computed
    private boolean hashIsZero;             // true if the real hash happens to be 0 (Java 13+)
}
```
**Picture:** a String is a **laminated card**. The letters are printed and sealed in plastic (`private final byte[]`, never handed out, never changed). Any "change" means printing a brand-new card.
- **Compact Strings (Java 9+):** if every character fits in Latin-1 (English letters, digits, most symbols), each char takes **1 byte**. One Tamil or emoji character switches the whole String to UTF-16 (2 bytes per char).
- `length()` = `value.length >> coder` (bytes divided by 1 or 2). O(1).
- `charAt(i)`: checks bounds, then reads `value[i]` (Latin-1) or the two bytes at `2i` (UTF-16). O(1).

### The String pool (`"hello"` literals and `intern()`)
**Picture:** a school lost-and-found shelf with **one copy** of each word. When the compiler sees the literal `"hello"`, the JVM checks the shelf. If `"hello"` is already there, you get that same copy. If not, it's put on the shelf first.
- Inside the JVM the pool is a **hash table** called the `StringTable` (written in C++, living in the normal heap since Java 7).
- A literal is loaded with the bytecode `ldc "hello"`. The first time it runs, the JVM looks it up in the StringTable (O(length) to hash it) and remembers the answer, so the next time it's O(1).
- `s.intern()`: look up `s` in the StringTable; if present return the pooled one, otherwise add `s` itself and return it. O(length).
- `"hel" + "lo"` is folded **by the compiler** into `"hello"` (both are constants), so it's the pooled object. `part + "lo"` with a non-final variable is built at **runtime**, so it's a new object.
- Table size can be tuned with `-XX:StringTableSize=` and inspected with `jcmd <pid> VM.stringtable`.

### `new String("hello")`
```java
public String(String original) {        // simplified
    this.value = original.value;        // share the SAME sealed byte array (safe: it never changes)
    this.coder = original.coder;        // same encoding
    this.hash = original.hash;          // copy the cached hash too
}
```
So `new String("hello")` creates a **new String object** (a new reference, so `==` is false), but it doesn't even copy the characters. That's why it's almost always pointless to write.

### `hashCode()`: the 31 formula and caching
```java
public int hashCode() {  // String's own hashCode, simplified
    int h = hash;                                 // already computed?
    if (h == 0 && !hashIsZero) {                  // no: compute it now
        for (int i = 0; i < length(); i++) {  // for every character
            h = 31 * h + charAt(i);               // s[0]*31^(n-1) + s[1]*31^(n-2) + ... + s[n-1]
        }
        if (h == 0) hashIsZero = true;            // remember "the real answer is 0"
        else hash = h;                            // cache it for next time
    }
    return h;  // the cached or freshly computed hash
}
```
- First call O(n), every later call **O(1)**. This only works because the String can never change.
- Why 31? It's an odd prime (fewer patterns colliding), and `31 * h` = `(h << 5) - h`, which CPUs do very fast.
- Example: `"ab".hashCode()` = 97 × 31 + 98 = **3105**. Overflow just wraps around, which is fine for a hash.
- Famous collision: `"Aa"` and `"BB"` both have hash **2112**. Unequal objects can share a hash; `equals` breaks the tie.

### `equals`, `equalsIgnoreCase`, `compareTo`
- `equals`: same reference → `true`; not a String → `false`; different `coder` or length → `false`; otherwise compare the byte arrays (vectorized). O(n), stops at the first difference.
- `equalsIgnoreCase`: same lengths, then compares char by char after `Character.toUpperCase` (and then `toLowerCase`, for some odd alphabets). O(n).
- `compareTo`:
```java
int lim = Math.min(len1, len2);                // compare only up to the shorter length
for (int k = 0; k < lim; k++) {  // walk the common part
    char c1 = charAt(k), c2 = other.charAt(k);  // the k-th character of each
    if (c1 != c2) return c1 - c2;              // first different letter decides: 'a' - 'b' = -1
}
return len1 - len2;                            // all equal so far: the shorter one comes first
```
So `"apple".compareTo("banana")` = `'a' - 'b'` = **−1**, and `"app".compareTo("apple")` = 3 − 5 = **−2**. Subtracting chars is safe here because chars are 0 to 65,535 (no overflow), unlike subtracting ints in a comparator.

### `trim()` vs `strip()`, `isEmpty()` vs `isBlank()`
- `trim()` removes every character with code **≤ 32** (space, tab, newline, other control characters) from both ends.
- `strip()` (Java 11) removes **Unicode whitespace** using `Character.isWhitespace`, so it also removes things like the "ideographic space" U+3000. Note: it does **not** treat the no-break space U+00A0 as whitespace.
- Both walk in from each end until a non-space character, then return `substring(start, end)`. If nothing was removed, they return **the same object**, with no copy. O(n).
- `isEmpty()` = `length() == 0` (O(1)). `isBlank()` = "every character is whitespace" (O(n)).

### `substring(begin, end)`
```java
public String substring(int begin, int end) {  // the text from begin up to (not including) end
    checkBoundsBeginEnd(begin, end, length());   // StringIndexOutOfBoundsException if wrong
    if (begin == 0 && end == length()) return this; // whole string: no copy needed
    return new String(Arrays.copyOfRange(value, begin, end)); // copy just that slice (Latin-1 case)
}
```
- **O(k)** time and space for a slice of length k. Before Java 7u6 it shared the big array (O(1)) but could leak memory: a 10-character substring kept a 10 MB log line alive.

### `toUpperCase()` / `toLowerCase()`
First scans for the first character that actually changes. If none does, it returns **the same String** (no copy). Otherwise it makes a new array and converts the rest. O(n). Uses the default **Locale**, which causes the famous **Turkish i bug**: in Turkish, `"title".toUpperCase()` becomes `"TİTLE"` (dotted İ). For IDs, keys and log levels, use `toUpperCase(Locale.ROOT)`.

### `replace(CharSequence target, CharSequence replacement)`
Finds each match with `indexOf`, copies the pieces between matches plus the replacement into one new array. If there's no match, returns `this`. O(n + matches × replacement length). Plain text, **no regex** (unlike `replaceAll`, which compiles a regex).

### `toCharArray()`, `String.valueOf(...)`, `new String(char[])`
- `toCharArray()` always returns a **new** `char[]` copy (O(n)), so changing it can't hurt the String.
- `new String(char[])` copies the chars **in** (O(n)), and compresses to Latin-1 if possible. That copy is what keeps Strings immutable: you can't keep a secret handle on its array.
- `String.valueOf(42)` calls `Integer.toString(42)` (Day 2, 14b). `String.valueOf(obj)` returns `"null"` for `null`, otherwise `obj.toString()`.

### String `+` and `"%s".formatted(...)`
- Since Java 9, `a + b + c` in one expression becomes a single `invokedynamic` call to `StringConcatFactory`, which works out the exact final length, allocates once, and copies every part once: O(total length).
- `s += x` in a loop is a **new** concatenation every round, copying everything so far → O(n²) total.
- `"User %s uploaded %d files".formatted(...)` is the same as `String.format(...)`: it parses the format string with a regex-like scanner every call, so it's several times slower than `+`. Fine for messages, not for hot loops.

### `StringBuilder`: the growing whiteboard
```java
class StringBuilder {                            // really AbstractStringBuilder
    byte[] value = new byte[16];                 // default capacity 16 (Latin-1)
    int count = 0;                               // how many characters are actually used

    StringBuilder append(String s) {  // add s at the end
        ensureCapacity(count + s.length());      // make room if needed
        s.getBytes(value, count);                // copy s's characters to the end
        count += s.length();                     // more characters used now
        return this;                             // return the SAME builder → chaining works
    }

    void ensureCapacity(int needed) {  // grow the array when it is too small
        if (needed > value.length) {             // full?
            int newCap = value.length * 2 + 2;   // grow to 2 × old + 2
            if (newCap < needed) newCap = needed; // still too small? take exactly what's needed
            value = Arrays.copyOf(value, newCap); // new bigger array, copy the old contents
        }
    }

    public String toString() {  // freeze the builder into a String
        return new String(value, 0, count);      // copies the used part into a NEW immutable String
    }
}
```
- **Picture:** a whiteboard. You can write, erase and rewrite on it. When it's full, you buy one twice as big and copy everything over.
- `append`: **amortized O(1)** per character (doubling means copies are rare: 16 → 34 → 70 → 142 ...).
- `insert(0, x)`, `deleteCharAt(0)`, `delete`, `replace`: shift the rest of the array with `System.arraycopy`, so **O(n)**. Inserting at the front in a loop is O(n²)!
- `reverse()`: swaps from both ends toward the middle, O(n), and then fixes **surrogate pairs** (emoji made of two chars) so they don't end up backwards.
- `setCharAt`, `charAt`, `length`: O(1).
- `toString()`: O(n) copy. Call it once at the end, not in a loop.
- `StringBuffer` is the same code with `synchronized` on every method (a lock per call).

### Text blocks `"""..."""`
Processed entirely **by the compiler**: it removes the common leading indentation (based on the least-indented line, including the closing `"""`), strips trailing spaces from each line, turns line endings into `\n`, and then handles escapes. At runtime it's just a normal String literal in the pool. Zero runtime cost.

### `Character.isDigit`, `isLetter`, `isWhitespace`
For characters below 256 (Latin-1) they look up a small precomputed table of flags: O(1). Above that they use Unicode data tables. Note: `Character.isDigit('٣')` (Arabic-Indic three) is `true`, so for "is this an ASCII digit" in parsers, check `c >= '0' && c <= '9'`.

### Run it yourself: `Day9Inside.java`
Simple versions of `hashCode`, `compareTo` and `indexOf`, checked against the JDK on 100,000 random strings, plus the String pool, immutability and `+=` traps.

**New words:** the **String pool** is a shared shelf where Java keeps one copy of each text literal, so `"dms"` written twice is the same object. **Immutable** means the object can never change after it's made: "changing" methods return a new String. **`intern()`** means "give me the pooled copy of this text".
```java
import java.util.*;                                         // Random

public class Day9Inside {                                   // simple versions of String methods, checked against the JDK
    static int myHashCode(String s) {                       // s[0]*31^(n-1) + ... + s[n-1]
        int h = 0;                                          // start at 0 (so "" has hash 0)
        for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i); // Horner's rule; overflow just wraps
        return h;                                           // may be negative after wrapping
    }

    static int myCompareTo(String a, String b) {            // dictionary order by char codes
        int n = Math.min(a.length(), b.length());           // compare the common part
        for (int i = 0; i < n; i++)                         // left to right
            if (a.charAt(i) != b.charAt(i)) return a.charAt(i) - b.charAt(i); // first difference decides
        return a.length() - b.length();                     // one is a prefix of the other: shorter first
    }

    static int myIndexOf(String s, String t) {              // naive search: O(n*m) in the worst case
        for (int i = 0; i + t.length() <= s.length(); i++) { // every possible start
            int j = 0;                                      // matched so far
            while (j < t.length() && s.charAt(i + j) == t.charAt(j)) j++; // extend the match
            if (j == t.length()) return i;                  // full match
        }
        return -1;                                          // nowhere
    }

    public static void main(String[] args) {  // the program starts here
        Random rnd = new Random(9);                         // fixed seed
        int bad = 0;                                        // disagreements with the JDK
        for (int t = 0; t < 100_000; t++) {                 // random short strings
            String a = word(rnd, 6), b = word(rnd, 3);      // a text and a small pattern
            if (myHashCode(a) != a.hashCode()) bad++;       // hash must match
            if (Integer.signum(myCompareTo(a, b)) != Integer.signum(a.compareTo(b))) bad++; // order must match
            if (myIndexOf(a, b) != a.indexOf(b)) bad++;     // search must match
        }
        System.out.println("mismatches: " + bad);           // expect 0

        String lit1 = "dms", lit2 = "dms";                  // literals share ONE pooled object
        String built = new String("dms");                   // new always makes a separate object
        String joined = "d" + "ms";                         // constant expression: joined at compile time, pooled
        String part = "d"; String runtime = part + "ms";    // joined at run time: a new object
        System.out.println((lit1 == lit2) + " " + (lit1 == built) + " " + (lit1 == joined) + " " + (lit1 == runtime) + " " + (lit1 == runtime.intern()));  // true false true false true
        System.out.println(lit1.equals(built) + " " + lit1.equals(runtime)); // equals compares text: true true

        System.out.println("".hashCode() + " " + "polygenelubricants".hashCode()); // 0, and a famous MIN_VALUE hash
        System.out.println("apple".compareTo("Apple") + " " + "app".compareTo("apple") + " " + "B".compareTo("a")); // 32, -2, -31

        String s = "report";                                // strings are immutable
        s.toUpperCase();                                    // returns a NEW string, which we throw away
        System.out.println(s + " " + s.toUpperCase());      // report REPORT
        System.out.println("abcdef".substring(2, 4) + " [" + "abc".substring(3) + "] " + "  ".isBlank() + " " + "  ".isEmpty()); // cd [] true false

        int n = 20_000;                                     // pieces to join
        long t0 = System.nanoTime();                        // clock
        String slow = "";                                   // += in a loop copies the whole string every time
        for (int i = 0; i < n; i++) slow += "x";            // O(n^2) characters copied in total
        long t1 = System.nanoTime();                        // middle
        StringBuilder sb = new StringBuilder();             // one growing buffer
        for (int i = 0; i < n; i++) sb.append("x");         // O(n) total
        long t2 = System.nanoTime();                        // end
        System.out.println(slow.equals(sb.toString()) + ", += slower than StringBuilder: " + ((t1 - t0) > (t2 - t1)));  // true, then whether += was slower (the timing line prints true)
    }

    static String word(Random rnd, int max) {               // random text over a small alphabet
        StringBuilder sb = new StringBuilder();             // build it
        int len = rnd.nextInt(max + 1);                     // length 0..max
        for (int i = 0; i < len; i++) sb.append("abAB".charAt(rnd.nextInt(4))); // upper and lower case
        return sb.toString();                               // done
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
mismatches: 0
true false true false true
true true
0 -2147483648
32 -2 -31
report REPORT
cd [] true false
true, += slower than StringBuilder: true
```
**What the output teaches:**
- `lit1 == lit2` is true (same pooled object), and so is `lit1 == joined`: `"d" + "ms"` is joined by the **compiler**. `new String("dms")` and the run-time join `part + "ms"` are separate objects, so `==` is false, although `intern()` brings back the pooled one. **Always compare text with `equals`.**
- The hash formula can wrap around: `"polygenelubricants".hashCode()` is exactly `Integer.MIN_VALUE`. Code like `Math.abs(s.hashCode()) % buckets` breaks on it (the result is still negative); use `Math.floorMod(s.hashCode(), buckets)`.
- `compareTo` returns the **difference** of the first differing chars (`'a'` − `'A'` = 32), or the difference in length when one string is a prefix of the other (`"app"` vs `"apple"` = −2). Only the sign is guaranteed to mean anything.
- `s.toUpperCase()` on its own line does nothing useful: the result was thrown away and `s` is unchanged.
- `substring(3)` on `"abc"` is the empty string (not an error); `substring(4)` would throw. `isBlank()` is true for spaces only, while `isEmpty()` needs length 0.
- Building a string with `+=` in a loop copies everything each time (O(n²)); `StringBuilder` is O(n).

## 15c. Corrections and precision notes
> **In one line:** corrections and exact facts about strings.
>
> **Picture:** a red-pen correction in the margin.

- **Section 11, `hashCode` caching:** before Java 13, a String whose real hash was **0** recomputed it every single call (the cache used 0 to mean "not computed yet"). Java 13 added the `hashIsZero` flag. "O(n) once, then O(1)" is now true for every String.
- **Section 9, `isAnagram`:** the `int[26]` version assumes **lowercase a to z only**. An uppercase letter gives `'A' - 'a'` = −32 → `ArrayIndexOutOfBoundsException`. For mixed input, lowercase first with `toLowerCase(Locale.ROOT)`, or use `int[128]` indexed by the char itself.
- **Section 5, `toLowerCase()` / `toUpperCase()`:** these depend on the default Locale. For case-insensitive checks on IDs and log levels, prefer `equalsIgnoreCase` or `toUpperCase(Locale.ROOT)` (see 15b, Turkish i).
- **Section 3, "new String creates up to two objects":** correct, and to be precise, the new String **shares** the literal's internal byte array (see 15b), so only the small String object itself is new.

## 15d. More scenario-based questions
> **In one line:** real work situations where strings decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A HashMap keyed by customer codes is very slow, and a profiler shows thousands of keys in one bucket. The codes are 2-letter pairs like `"Aa"`, `"BB"`, `"AaAa"`, `"BBBB"`. What's going on?**
   Those strings have identical `hashCode`s (`"Aa"` and `"BB"` both hash to 2112, and combinations of them collide too), so they all land in the same bucket. Since Java 8 a big bucket becomes a tree (O(log n)), but the real fix is a better key (add a prefix or use a different ID). This is also how "hash flooding" attacks work.
8. **On a Turkish customer's server, `if (level.toLowerCase().equals("info"))` fails for the level `"INFO"`. Why?**
   In the Turkish locale, `"I".toLowerCase()` is the dotless `ı`, so you get `"ınfo"`. Use `"INFO".equalsIgnoreCase(level)` or `level.toLowerCase(Locale.ROOT)`.
9. **A log formatter builds each line with `sb.insert(0, part)` for 50 parts and is surprisingly slow on huge lines. Why?**
   Every `insert(0, ...)` shifts all existing characters to the right: O(n) each, O(n²) total. Append parts in the right order instead, or collect them in a list and join once.
10. **A memory leak investigation finds thousands of 10 MB `byte[]` arrays held by tiny Strings, in an app still running on Java 6. Explain.**
   In Java 6, `substring` shared the parent's big array, so a 10-character substring kept the whole 10 MB line alive. Java 7u6+ copies the slice. On old JVMs the fix was `new String(line.substring(a, b))`.

**Practice:** solve [day-09-practice-problems.md](day-09-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15e. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small String jobs that print every step, so you can watch the characters being compared.
>
> **Picture:** a slow-motion replay of a cricket shot: you see every movement that was too fast to notice live.

Each trace prints the values after every step. Follow along with a pencil and check that you would have written the same lines.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Palindrome check with two pointers | Only 3 comparisons for 7 letters; the middle letter is never compared |
| 2 | Anagram check with 26 counters | Counters go up and down; at the end every counter is back to 0 |
| 3 | `StringBuilder` growing | 16 → 34 → 70 → 142: each growth is "2 × old + 2", so growing is rare |
| 4 | `compareTo` letter by letter | The first different letter decides; the answer is the difference of the codes |
| 5 | `hashCode` of `"abc"` | The formula `h = 31 * h + c`, one character at a time |
| 6 | What `split(",")` returns | Empty pieces at the end are dropped unless you pass `-1` |

```java
import java.util.Arrays;                                        // toString for the split results

public class Day9Trace {                                        // prints each step of the String jobs in this note
    public static void main(String[] args) {                    // run every trace
        System.out.println("Trace 1: is \"racecar\" a palindrome?"); // heading
        String s = "racecar";                                   // the word
        int i = 0, j = s.length() - 1;                          // one pointer at each end
        while (i < j) {                                         // until they meet
            System.out.println("  i=" + i + " '" + s.charAt(i) + "'  j=" + j + " '" + s.charAt(j) + "'  " + (s.charAt(i) == s.charAt(j) ? "match" : "MISMATCH")); // compare
            if (s.charAt(i) != s.charAt(j)) break;              // stop at the first mismatch
            i++; j--;                                           // move inward
        }
        System.out.println("  stopped with i=" + i + " j=" + j + ": palindrome = " + (i >= j)); // result
        System.out.println("Trace 2: anagram counters for \"listen\" vs \"silent\""); // heading
        String a = "listen", b = "silent";                      // the two words
        int[] freq = new int[26];                               // one counter per letter
        for (int k = 0; k < a.length(); k++) {                  // walk both words together
            freq[a.charAt(k) - 'a']++;                          // a letter from a adds one
            freq[b.charAt(k) - 'a']--;                          // a letter from b takes one away
            StringBuilder nz = new StringBuilder();             // show only the counters that are not 0
            for (int c = 0; c < 26; c++) if (freq[c] != 0) nz.append((char) ('a' + c)).append('=').append(freq[c]).append(' '); // collect
            System.out.println("  k=" + k + " +" + a.charAt(k) + " -" + b.charAt(k) + "  non-zero: " + (nz.length() == 0 ? "(none)" : nz.toString().trim())); // one step
        }
        System.out.println("Trace 3: StringBuilder capacity as it grows"); // heading
        StringBuilder sb = new StringBuilder();                 // starts with room for 16
        int last = sb.capacity();                               // remember the capacity
        System.out.println("  length 0, capacity " + last);     // start
        for (int k = 1; k <= 100; k++) {                        // add 100 characters
            sb.append('x');                                     // one more character
            if (sb.capacity() != last) {                        // it just grew
                System.out.println("  length " + k + ": grew from " + last + " to " + sb.capacity() + " (2 x old + 2)"); // show
                last = sb.capacity();                           // remember the new capacity
            }
        }
        System.out.println("Trace 4: \"apple\".compareTo(\"apply\")"); // heading
        String p = "apple", q = "apply";                        // differ only at the end
        for (int k = 0; k < Math.min(p.length(), q.length()); k++) { // walk the common part
            char c1 = p.charAt(k), c2 = q.charAt(k);            // the k-th letters
            System.out.println("  k=" + k + " '" + c1 + "' vs '" + c2 + "'" + (c1 == c2 ? " same" : " differ: " + (int) c1 + " - " + (int) c2 + " = " + (c1 - c2))); // compare
            if (c1 != c2) break;                                // the first difference decides
        }
        System.out.println("  compareTo gives " + p.compareTo(q) + "; \"10\".compareTo(\"9\") gives " + "10".compareTo("9")); // results
        System.out.println("Trace 5: hashCode of \"abc\" with h = 31 * h + c"); // heading
        int h = 0;                                              // start at 0
        for (char c : "abc".toCharArray()) {                    // each character
            System.out.println("  h = 31 * " + h + " + " + (int) c + " ('" + c + "') = " + (31 * h + c)); // one step
            h = 31 * h + c;                                     // the formula
        }
        System.out.println("  JDK says " + "abc".hashCode());   // same number
        System.out.println("Trace 6: what split really returns"); // heading
        String[] inputs = {"a,b,,", ",a", "", "a,,b"};          // tricky inputs
        for (String in : inputs) {                              // each input
            System.out.println("  \"" + in + "\".split(\",\") = " + Arrays.toString(in.split(",")) + " length " + in.split(",").length + "; with -1: " + Arrays.toString(in.split(",", -1))); // compare
        }
    }
}
```
```text
Trace 1: is "racecar" a palindrome?
  i=0 'r'  j=6 'r'  match
  i=1 'a'  j=5 'a'  match
  i=2 'c'  j=4 'c'  match
  stopped with i=3 j=3: palindrome = true
Trace 2: anagram counters for "listen" vs "silent"
  k=0 +l -s  non-zero: l=1 s=-1
  k=1 +i -i  non-zero: l=1 s=-1
  k=2 +s -l  non-zero: (none)
  k=3 +t -e  non-zero: e=-1 t=1
  k=4 +e -n  non-zero: n=-1 t=1
  k=5 +n -t  non-zero: (none)
Trace 3: StringBuilder capacity as it grows
  length 0, capacity 16
  length 17: grew from 16 to 34 (2 x old + 2)
  length 35: grew from 34 to 70 (2 x old + 2)
  length 71: grew from 70 to 142 (2 x old + 2)
Trace 4: "apple".compareTo("apply")
  k=0 'a' vs 'a' same
  k=1 'p' vs 'p' same
  k=2 'p' vs 'p' same
  k=3 'l' vs 'l' same
  k=4 'e' vs 'y' differ: 101 - 121 = -20
  compareTo gives -20; "10".compareTo("9") gives -8
Trace 5: hashCode of "abc" with h = 31 * h + c
  h = 31 * 0 + 97 ('a') = 97
  h = 31 * 97 + 98 ('b') = 3105
  h = 31 * 3105 + 99 ('c') = 96354
  JDK says 96354
Trace 6: what split really returns
  "a,b,,".split(",") = [a, b] length 2; with -1: [a, b, , ]
  ",a".split(",") = [, a] length 2; with -1: [, a]
  "".split(",") = [] length 1; with -1: []
  "a,,b".split(",") = [a, , b] length 3; with -1: [a, , b]
```
**What to notice:**
- In Trace 2, the counters were not all 0 in the middle (after `k=0`, `l=1 s=-1`). Only the final state matters.
- In Trace 3, adding 100 characters caused only 3 grow-and-copy steps. That is why `append` is O(1) on average (amortized).
- In Trace 6, `"".split(",")` prints as `[]` but has length 1: the one part is the empty string.

## 15f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each String method from this note as a few lines of plain Java, with its cost, checked against the real one.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `s.charAt(i)` | the character at index i | read slot i of the internal array | O(1) | O(1) |
| `s.length()` | number of `char`s | a stored field | O(1) | O(1) |
| `s.indexOf(t)` | first position of t, or −1 | try every start, compare letter by letter | O(n × m) worst | O(1) |
| `s.contains(t)` | is t inside s? | `indexOf(t) >= 0` | O(n × m) worst | O(1) |
| `s.equals(t)` / `equalsIgnoreCase` | same text? | length check, then letter by letter (upper-casing both for the second) | O(n) | O(1) |
| `s.compareTo(t)` | dictionary order | first different letter decides; else the shorter comes first | O(min(n, m)) | O(1) |
| `s.substring(b, e)` | characters b..e−1 as a new String | copy that part | O(e − b) | O(e − b) |
| `s.trim()` | drop spaces at both ends | move two pointers inward past characters ≤ `' '` | O(n) | O(n) for the result |
| `s.toUpperCase(Locale.ROOT)` | capital letters | `'a'..'z'` minus 32, into a new array | O(n) | O(n) |
| `s.replace(a, b)` | every literal a becomes b | find, copy the part before, add b, repeat | O(n × m) worst | O(n) |
| `s.split(",")` | the parts between commas | cut at each comma; drop empty parts at the end | O(n) | O(n) |
| `s.hashCode()` | a number for the text | `h = 31 * h + c` over all characters, cached | O(n) first time, O(1) after | O(1) |
| `s.repeat(n)` | s written n times | append s n times | O(n × length) | O(n × length) |
| `sb.append(x)` / `sb.reverse()` | add at the end / flip in place | copy into free slots; two-pointer swap | O(1) amortized per char / O(n) | O(1) |

The program writes each one by hand and checks it against the JDK on 50,000 random strings, many of them empty or full of spaces and commas.

```java
import java.util.*;                                             // Random, List, ArrayList, Locale

public class Day9Builtins {                                     // hand-made versions of the String methods in this note, checked against the JDK
    static int myIndexOf(String s, String t) {                  // String.indexOf: try every start position
        for (int i = 0; i + t.length() <= s.length(); i++) {    // every place t could begin
            int k = 0;                                          // how many characters matched
            while (k < t.length() && s.charAt(i + k) == t.charAt(k)) k++; // extend the match
            if (k == t.length()) return i;                      // all of t matched here
        }
        return -1;                                              // nowhere
    }
    static boolean myEqualsIgnoreCase(String a, String b) {     // equalsIgnoreCase for plain English letters
        if (a.length() != b.length()) return false;             // different lengths: no
        for (int i = 0; i < a.length(); i++) {                  // each position
            char x = a.charAt(i), y = b.charAt(i);              // the two characters
            if (x != y && Character.toUpperCase(x) != Character.toUpperCase(y)) return false; // still different after upper-casing
        }
        return true;                                            // all positions matched
    }
    static int myCompareTo(String a, String b) {                // compareTo
        int lim = Math.min(a.length(), b.length());             // the common part
        for (int k = 0; k < lim; k++) if (a.charAt(k) != b.charAt(k)) return a.charAt(k) - b.charAt(k); // first difference decides
        return a.length() - b.length();                         // one is a prefix of the other: shorter comes first
    }
    static String myTrim(String s) {                            // trim: drop characters <= ' ' at both ends
        int lo = 0, hi = s.length();                            // the window to keep
        while (lo < hi && s.charAt(lo) <= ' ') lo++;            // skip from the left
        while (hi > lo && s.charAt(hi - 1) <= ' ') hi--;        // skip from the right
        return s.substring(lo, hi);                             // the middle part
    }
    static String myUpper(String s) {                           // toUpperCase(Locale.ROOT) for a..z only
        char[] c = s.toCharArray();                             // a changeable copy
        for (int i = 0; i < c.length; i++) if (c[i] >= 'a' && c[i] <= 'z') c[i] -= 32; // 'a' (97) -> 'A' (65)
        return new String(c);                                   // a new String
    }
    static String myReplace(String s, String from, String to) { // replace (literal, every match, left to right)
        StringBuilder sb = new StringBuilder();                 // the result
        int i = 0, at;                                          // read position, next match
        while ((at = s.indexOf(from, i)) >= 0) {                // another match
            sb.append(s, i, at).append(to);                     // the part before it, then the replacement
            i = at + from.length();                             // continue after the match
        }
        return sb.append(s.substring(i)).toString();            // the tail
    }
    static List<String> mySplit(String s, char d) {             // split on one ordinary character, like split(",")
        List<String> out = new ArrayList<>();                   // the parts
        int st = 0;                                             // start of the current part
        for (int i = 0; i <= s.length(); i++) {                 // one step past the end closes the last part
            if (i == s.length() || s.charAt(i) == d) { out.add(s.substring(st, i)); st = i + 1; } // cut here
        }
        if (s.isEmpty()) return out;                            // "" stays as one empty part
        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1); // drop trailing empties
        return out;                                             // the parts
    }
    static int myHash(String s) { int h = 0; for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i); return h; } // hashCode
    static String myRepeat(String s, int n) { StringBuilder sb = new StringBuilder(s.length() * n); for (int i = 0; i < n; i++) sb.append(s); return sb.toString(); } // repeat
    public static void main(String[] args) {                    // compare each hand version with the JDK one
        Random r = new Random(9);                               // fixed seed
        String alpha = "abAB, x";                               // a small alphabet so matches and edge cases happen often
        int bad = 0;                                            // mismatches
        for (int t = 0; t < 50000; t++) {                       // many random strings
            String s = rnd(r, alpha, r.nextInt(12)), u = rnd(r, alpha, r.nextInt(3)); // a text and a short pattern
            if (s.indexOf(u) != myIndexOf(s, u)) bad++;         // compare indexOf
            if (s.equalsIgnoreCase(u) != myEqualsIgnoreCase(s, u)) bad++; // compare equalsIgnoreCase
            if (Integer.signum(s.compareTo(u)) != Integer.signum(myCompareTo(s, u)) || s.compareTo(u) != myCompareTo(s, u)) bad++; // compare compareTo
            if (!s.trim().equals(myTrim(s))) bad++;             // compare trim
            if (!s.toUpperCase(Locale.ROOT).equals(myUpper(s))) bad++; // compare upper case
            if (!u.isEmpty() && !s.replace(u, "#").equals(myReplace(s, u, "#"))) bad++; // compare replace
            if (!Arrays.asList(s.split(",")).equals(mySplit(s, ','))) bad++; // compare split
            if (s.hashCode() != myHash(s)) bad++;               // compare hashCode
            int n = r.nextInt(4);                               // repeat count 0..3
            if (!s.repeat(n).equals(myRepeat(s, n))) bad++;     // compare repeat
        }
        System.out.println("random checks: 50000 rounds, mismatches = " + bad); // expect 0
        System.out.println("\"\".indexOf(\"\") = " + "".indexOf("") + ", \"abc\".indexOf(\"\") = " + "abc".indexOf("") + ", \"abc\".indexOf(\"z\") = " + "abc".indexOf("z")); // edge cases
        System.out.println("\"ab\".compareTo(\"abc\") = " + "ab".compareTo("abc") + " (shorter prefix comes first)"); // prefix rule
        System.out.println("\"a.b.c\".replace(\".\", \"-\") = " + "a.b.c".replace(".", "-") + ", replaceAll(\".\", \"-\") = " + "a.b.c".replaceAll(".", "-")); // literal vs regex
        System.out.println("\"polygenelubricants\".hashCode() = " + "polygenelubricants".hashCode() + " (a hash can be negative)"); // overflow in the formula
    }
    static String rnd(Random r, String alpha, int len) {        // a random string from the alphabet
        StringBuilder sb = new StringBuilder();                 // build it
        for (int i = 0; i < len; i++) sb.append(alpha.charAt(r.nextInt(alpha.length()))); // one random character
        return sb.toString();                                   // the string
    }
}
```
```text
random checks: 50000 rounds, mismatches = 0
"".indexOf("") = 0, "abc".indexOf("") = 0, "abc".indexOf("z") = -1
"ab".compareTo("abc") = -1 (shorter prefix comes first)
"a.b.c".replace(".", "-") = a-b-c, replaceAll(".", "-") = -----
"polygenelubricants".hashCode() = -2147483648 (a hash can be negative)
```
**What to notice:**
- Zero mismatches, including empty strings and patterns.
- An empty pattern is found at index 0, even inside an empty string.
- `replace` is literal, while `replaceAll` uses a regex where `.` means "any character", so every character became `-`.
- A hash code can be negative (here it is exactly `Integer.MIN_VALUE`), because `31 * h` overflows. Never use `Math.abs(hash) % n` as an index: `Math.abs(MIN_VALUE)` is still negative. Use `Math.floorMod(hash, n)`.

## 15g. Sharpening pass (added 9 Dec 2026, every output checked on JDK 21)
> **In one line:** more traps, interview questions, scenarios and memory tricks about Strings, each one run on a real JVM.
>
> **Picture:** a second walk around a house you already know, this time with a torch, looking in the corners.

### Tricky edge cases (each line was run on JDK 21)
| Code | Result | Why |
|---|---|---|
| `char[] cs = {'h','i'}; cs.toString()` | something like `[C@1b6d3586` | Arrays do not override `toString`. Use `String.valueOf(cs)` or `new String(cs)` to get `hi`. |
| `"ERROR here".matches("ERROR")` | `false` | `matches` must match the **whole** String, as if the pattern had `^` and `$`. `"ERROR here".matches("ERROR.*")` is `true`. |
| `"abc".contains(null)` | `NullPointerException` | `contains` needs a real String. Check for null first. |
| `switch (lvl)` when `lvl` is `null` | `NullPointerException` | A switch on a String calls `lvl.hashCode()` first. Guard with `if (lvl == null)` (or, in Java 21, add `case null`). |
| `String x = "a"; (x + "b") == "ab"` | `false` | `x` is a variable, so the join happens at runtime and makes a new object. |
| `final String fx = "a"; (fx + "b") == "ab"` | `true` | `fx` is a compile-time constant, so the compiler joins it into the literal `"ab"`, which is in the pool. |
| `"l1\nl2\r\nl3".lines().count()` | `3` | `lines()` (Java 11+) understands `\n`, `\r\n` and `\r`. Handy for log text copied from Windows. |
| `"abc".chars().sum()` | `294` | `chars()` gives **ints** (97 + 98 + 99), not chars. Cast with `(char) c` to print letters. |
| `sb.append('a' + 'b')` | appends `195` | `'a' + 'b'` is int maths before `append` sees it. Append them one at a time. |
| `new StringJoiner(", ", "[", "]")` with `setEmptyValue("EMPTY")` and nothing added | `EMPTY` | Without `setEmptyValue` it prints `[]`. |
| `"\u2003x\u2003".trim()` vs `.strip()` | trim leaves the em spaces, strip removes them | `trim` only removes characters up to U+0020. |
| `"ERROR a ERROR b".indexOf("ERROR", 1)` | `8` | The second argument says where to **start** looking. A loop of `indexOf(word, pos + 1)` counts every match. |
| `"apple".compareToIgnoreCase("APPLE")` | `0` | 0 means "equal" for every `compareTo` style method. |

### Memory tricks
- **"Literal lives in the Pool, `new` lives on its own."** Two literals with the same text share one object. `new String` always gets a fresh one.
- **"final + literal = glued by the compiler."** If every piece is a literal or a `final` literal, the result is in the pool. One plain variable and it is a new object.
- **"Strings never change their mind."** Every method gives a **new** String. No assignment, no change.
- **"`replace` is plain, `replaceAll` is regex."** The longer name is the one that needs escaping.
- **"`matches` is greedy for the whole line."** It is a full-match test, not a "contains" test.
- **"Builder is fast and alone, Buffer is slow and shared."** StringBuilder for one thread, StringBuffer (synchronized) only if many threads share it.

### More interview questions with answers
19. **How does a `switch` on a String work inside?** The compiler turns it into a switch on `hashCode()`, then an `equals` check inside each case (because different strings can share a hash). That is why a `null` String throws an NPE.
20. **What is the difference between `String.join` and `StringJoiner`?** `String.join(", ", list)` joins a ready list in one call. `StringJoiner` lets you add pieces one at a time and set a prefix, suffix and empty value. `Collectors.joining` uses a StringJoiner inside.
21. **Why does `"ERROR here".matches("ERROR")` return false?** `matches` checks the whole String against the regex. Use `contains("ERROR")`, or `Pattern.compile("ERROR").matcher(s).find()` for a partial regex match.
22. **What does `chars()` return?** An `IntStream` of the UTF-16 code units. Each item is an int, so `(char)` cast it to see the letter. For emoji and other characters outside the basic range, use `codePoints()`.
23. **How do you print a `char[]` correctly?** `System.out.println(cs)` works (there is a special `println(char[])` method), but `"" + cs` or `cs.toString()` prints the `[C@...` address. Use `String.valueOf(cs)` when joining with other text.
24. **Is `s1 + s2` always slow?** No. A single `a + b + c` in one line is fine (since Java 9 the compiler uses `invokedynamic` with `StringConcatFactory`, which sizes the result once). Only `+=` **inside a loop** is O(n²).

### More scenario-based questions with model answers
11. **A production log file has 10 million lines. How would you count the ERROR lines without running out of memory?**
    Read it **one line at a time** with a `BufferedReader` (or `Files.lines` in a try-with-resources), never `Files.readAllLines`, which loads all 10 million Strings at once. Check the level **in its column**, not with `contains("ERROR")`, because a WARN line can have the word ERROR in its message. Count with a `long`. Time O(total characters), memory O(one line). Tested version:
    ```java
    long errors = 0;
    Map<String, Integer> perLogger = new HashMap<>();
    try (BufferedReader r = Files.newBufferedReader(Path.of("server.log"))) {
        String line;
        while ((line = r.readLine()) != null) {
            int lvlStart = line.indexOf(' ', line.indexOf(' ') + 1) + 1; // skip date and time
            if (line.startsWith("ERROR", lvlStart)) {                     // look only at the level column
                errors++;
                int open = line.indexOf('[', lvlStart), close = line.indexOf(']', open);
                if (open >= 0 && close > open)                            // the logger name inside [ ]
                    perLogger.merge(line.substring(open + 1, close), 1, Integer::sum);
            }
        }
    }
    ```
    On a 4-line sample with 2 real ERROR lines and 1 WARN line whose message says "ERROR", this printed `errors=2 {com.app.DmsUpload=2}`. `contains("ERROR")` would have said 3.
12. **Your service logs `"Status: " + status` and the log shows `Status: null`, but nothing crashed. Later `status.equals("DONE")` throws an NPE. Why the difference?**
    String `+` turns `null` into the text `"null"` safely. Calling a method on `null` throws. Write `"DONE".equals(status)`, and find out why `status` was null in the first place.
13. **A config value `"INFO "` (with a trailing space, from a properties file) never matches `case "INFO":` in your switch. What do you check?**
    Print it with brackets (`"[" + v + "]"`) to see hidden spaces, then `strip()` it before the switch. Also check for a null value (switch NPE) and case (`toUpperCase(Locale.ROOT)`).
14. **A code review flags `if (line.matches(".*ERROR.*"))` inside a loop over a big log. What's wrong?**
    `String.matches` compiles a new regex on every call, and the `.*` at both ends makes it scan the whole line anyway. Use `line.contains("ERROR")` (or a column check as in scenario 11), or compile one `Pattern` outside the loop.

### Common confusions to keep apart
- `isEmpty()` (length is 0) vs `isBlank()` (only blanks): `"  ".isEmpty()` is false, `"  ".isBlank()` is true.
- `trim()` vs `strip()`: strip also removes Unicode blanks.
- `contains` (plain text, anywhere) vs `matches` (regex, whole String) vs `Matcher.find` (regex, anywhere).
- `String.valueOf(cs)` (the letters) vs `cs.toString()` (an address).

## 16. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- String = immutable, final class; every "change" returns a new String: store the result.
- Literals live in the String pool and are shared; `new String` creates a separate object; `intern()` returns the pooled copy.
- Compare with `equals` (constant first for null safety), never `==`.
- Immutable because of pool, security, thread safety, cached hash, class loading.
- `+=` in loops is O(n²) → `StringBuilder` (fast, unsynchronized) / `StringBuffer` (synchronized).
- `split` takes a regex: escape `.` and `|`. `substring(begin, end)` end-exclusive.
- `int[26]` frequency array for letter-counting problems.
- `matches` = whole-String regex; `contains` = plain text anywhere. `final` + literal pieces are joined by the compiler and pooled. Read big logs line by line, never all at once.

**Next:** Classes and objects, the heart of Java: blueprints and the things built from them.
