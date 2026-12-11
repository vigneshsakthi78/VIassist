# Backend Day 38: Regular expressions in Java in depth (Pattern and Matcher, matches vs find vs lookingAt, groups and named groups, `$` in replacements, split's dropped empty strings, greedy vs lazy vs possessive, anchors and flags, Unicode digits and letters, lookarounds and backreferences, catastrophic backtracking measured on JDK 21: `(a+)+b` stays flat but `(a+)+b\1`, `(a+?)+?b` and `(a{1,30}){1,30}b` grow about 2x per extra character, a StackOverflowError from `(a|aa)*c`, a log parser with a precompiled pattern)

**Goal:**
- Read and write the regular expressions that backends use every day (validation, parsing logs and headers, routing, search and replace) and know the Java API's traps.
- Know why some patterns take seconds on short inputs (catastrophic backtracking, "ReDoS"), how to spot them, and how to write patterns that can't blow up.
- Ready for: "What is the difference between `matches()` and `find()`?", "Why did `split` lose my empty fields?", "Why did `replaceAll` throw on a price?", "A request with a long header took 30 seconds", "How do you validate user input with a regex safely?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries.
- `RegexBasics`, `Quantifiers` and `LogParser` printed the same output on 3 repeated runs (same md5).
- `Backtracking` **measures time**, so its numbers change every run and depend on the machine. I report only how the times **grow** and ranges across my runs, never a fixed timing. What it shows about which patterns stay fast is from these runs on this JDK; other JDK versions can behave differently.
- Why some nested patterns stay fast on JDK 21 is explained **as I know it** (an optimisation in the engine, §6); I didn't read the JDK source for this lesson.
- Builds on backend [Day 13](day-13-validation-and-errors.md) (validation), [Day 18](day-18-actuator-logging.md) (logs), [Day 29](day-29-resilience-patterns.md) (timeouts) and [Day 36](day-36-full-text-search.md) (tokenising text).

---

## 1. Simple explanation
> **In one line:** a regular expression is a tiny pattern language that describes what a piece of text looks like, and Java's engine tries to fit the pattern onto the text, backing up and retrying when a guess fails.
>
> **Picture:** a stencil you slide along a line of letters; where the holes line up, it's a match. Some stencils have bendy parts that can stretch, and the engine tries every stretch until one fits.

- **Compile once, use many times:** `Pattern.compile` turns the pattern into a small program; `matcher(text)` runs it on one text.
- **Three questions you can ask:** does the whole text fit (`matches`), does it fit at the start (`lookingAt`), or where does it fit anywhere (`find`, repeatedly)?
- **Java's engine backtracks:** when a guess fails, it goes back and tries another. Usually that is fast; with some nested patterns the number of guesses explodes, and one request can keep a CPU busy for seconds.

## 2. Key definitions
> **In one line:** the vocabulary of regular expressions.
>
> **Picture:** the legend printed under a map.

| Term | Meaning |
|---|---|
| Pattern | the compiled regular expression; immutable and safe to share between threads |
| Matcher | one run of a pattern over one text; keeps position and groups; **not** thread-safe |
| Character class | `[abc]`, `[^<]`, `\d`, `\w`, `\s`, `.`: one character from a set |
| Quantifier | `*` (0+), `+` (1+), `?` (0 or 1), `{m,n}`; **greedy** by default (take as much as possible) |
| Lazy quantifier | `*?`, `+?`: take as little as possible, then grow |
| Possessive quantifier | `*+`, `++`: take as much as possible and **never give back** |
| Atomic group | `(?>...)`: once matched, the engine won't backtrack into it |
| Group | `(...)` captures; `(?:...)` doesn't; `(?<name>...)` captures by name |
| Backreference | `\1`, `\k<name>`: the same text a group matched earlier |
| Anchor | `^`, `$`, `\b` (word boundary), `\A`, `\z`: match a position, not a character |
| Lookaround | `(?=...)`, `(?!...)`, `(?<=...)`, `(?<!...)`: check what's ahead or behind without consuming it |
| Flag | `CASE_INSENSITIVE` (`(?i)`), `MULTILINE` (`(?m)`), `DOTALL` (`(?s)`), `UNICODE_CASE` (`(?u)`), `UNICODE_CHARACTER_CLASS` (`(?U)`) |
| Backtracking | going back to an earlier choice when the rest of the pattern fails |
| ReDoS | "regular expression denial of service": input crafted so matching takes exponential time |

## 3. The API: matches, find, groups, replace and split
> **In one line:** pick the right question, read groups by name, and remember that replacements and split have their own rules.
>
> **Picture:** three ways to check a word in a sentence: is it the whole sentence, does the sentence start with it, or where does it appear.

```java
import java.util.*; import java.util.regex.*;

// matches vs find vs lookingAt, groups and named groups, replaceAll with $ references, and split's quirks.
public class RegexBasics {
    public static void main(String[] a) {
        Pattern p = Pattern.compile("\\d+");
        for (String s : new String[]{"123", "abc123", "123abc"}) {
            Matcher m = p.matcher(s);
            System.out.printf("%-7s matches=%-5b lookingAt=%-5b find=%b%n", s, m.matches(), p.matcher(s).lookingAt(), p.matcher(s).find());
        }
        Matcher m = Pattern.compile("(?<user>[a-z]+)@(?<host>[a-z.]+)").matcher("mail asha@example.com and bala@test.in now");
        while (m.find()) System.out.println("found '" + m.group() + "' at " + m.start() + "-" + m.end() + ": user=" + m.group("user") + " host=" + m.group(2) + " groups=" + m.groupCount());
        System.out.println("swap with $2 $1      : " + "2026-12-06".replaceAll("(\\d+)-(\\d+)-(\\d+)", "$3/$2/$1"));
        try { System.out.println("price.replaceAll    : " + "cost: X".replaceAll("X", "$5")); } catch (RuntimeException e) { System.out.println("replacement \"$5\"   : " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        System.out.println("quoteReplacement    : " + "cost: X".replaceAll("X", Matcher.quoteReplacement("$5")));
        System.out.println("replace (no regex)  : " + "a.b.c".replace(".", "-") + "   replaceAll(\".\") : " + "a.b.c".replaceAll(".", "-"));
        System.out.println("split \"a,b,,c,,\"    : " + Arrays.toString("a,b,,c,,".split(",")) + " length " + "a,b,,c,,".split(",").length);
        System.out.println("split with limit -1 : " + Arrays.toString("a,b,,c,,".split(",", -1)));
        System.out.println("split \",a\"          : " + Arrays.toString(",a".split(",")) + "   split \"\" : " + Arrays.toString("".split(",")) + " length " + "".split(",").length);
        System.out.println("split on \"|\"        : " + Arrays.toString("a|b".split("|")) + "   on \"\\\\|\" : " + Arrays.toString("a|b".split("\\|")) + "   Pattern.quote : " + Arrays.toString("a|b".split(Pattern.quote("|"))));
        System.out.println("split on \"\\\\s+\"     : " + Arrays.toString("  two  words ".split("\\s+")) + "   after trim : " + Arrays.toString("  two  words ".trim().split("\\s+")));
    }
}
```

Real output (JDK 21):

```text
123     matches=true  lookingAt=true  find=true
abc123  matches=false lookingAt=false find=true
123abc  matches=false lookingAt=true  find=true
found 'asha@example.com' at 5-21: user=asha host=example.com groups=2
found 'bala@test.in' at 26-38: user=bala host=test.in groups=2
swap with $2 $1      : 06/12/2026
replacement "$5"   : IndexOutOfBoundsException: No group 5
quoteReplacement    : cost: $5
replace (no regex)  : a-b-c   replaceAll(".") : -----
split "a,b,,c,,"    : [a, b, , c] length 4
split with limit -1 : [a, b, , c, , ]
split ",a"          : [, a]   split "" : [] length 1
split on "|"        : [a, |, b]   on "\\|" : [a, b]   Pattern.quote : [a, b]
split on "\\s+"     : [, two, words]   after trim : [two, words]
```

- **`matches()` needs the whole text, `lookingAt()` only the start, `find()` anywhere** and can be called again for the next match. `String.matches(re)` is `matches()`, so `"abc123".matches("\\d+")` is false.
- **Groups:** `group()` is the whole match, `group(1)` or `group("user")` a part; `start()`/`end()` give positions. Named groups survive edits to the pattern better than numbers.
- **`$` and `\` are special in replacements:** `"$5"` means "group 5", and it threw `IndexOutOfBoundsException: No group 5`. Wrap user text with `Matcher.quoteReplacement` (or use `String.replace`, which takes no regex at all). `replaceAll(".", "-")` replaced **every** character, because `.` is a regex.
- **`split` drops trailing empty strings:** `"a,b,,c,,".split(",")` gave 4 parts, not 6; `split(",", -1)` keeps them. A leading separator gives a leading `""`. `"".split(",")` gave one element, the empty string.
- **`split("|")` split between every character**, because `|` means "or" (an empty pattern on either side). Escape it (`"\\|"`) or use `Pattern.quote`.
- **`"  two  words ".split("\\s+")`** gave a leading `""`; trim first.

## 4. Quantifiers, anchors and flags
> **In one line:** greedy takes the most, lazy the least, possessive the most without giving back; anchors and flags decide what `^`, `$`, `.` and `\d` mean.
>
> **Picture:** three children eating from a bag of sweets: one grabs all of them and hands some back if asked, one takes one at a time, one grabs all and won't hand any back.

```java
import java.util.regex.*;

// greedy, lazy and possessive quantifiers; anchors and flags.
public class Quantifiers {
    static String all(String re, String s, int flags) { Matcher m = Pattern.compile(re, flags).matcher(s); StringBuilder b = new StringBuilder(); while (m.find()) b.append(b.length() > 0 ? " | " : "").append(m.group().replace("\n", "\\n")); return b.length() == 0 ? "(no match)" : b.toString(); }
    public static void main(String[] a) {
        String html = "<b>x</b><b>y</b>";
        System.out.println("greedy     <b>.*</b>   : " + all("<b>.*</b>", html, 0));
        System.out.println("lazy       <b>.*?</b>  : " + all("<b>.*?</b>", html, 0));
        System.out.println("negated    <b>[^<]*</b>: " + all("<b>[^<]*</b>", html, 0));
        System.out.println("possessive a*+a on aaa : " + all("a*+a", "aaa", 0) + "   greedy a*a: " + all("a*a", "aaa", 0));
        String text = "first line\nsecond line";
        System.out.println("^\\w+ default           : " + all("^\\w+", text, 0));
        System.out.println("^\\w+ MULTILINE         : " + all("^\\w+", text, Pattern.MULTILINE));
        System.out.println("first.*line default    : " + all("first.*line", text, 0));
        System.out.println("first.*line DOTALL     : " + all("first.*line", text, Pattern.DOTALL));
        System.out.println("\\d+ on \"12 ٣٤ ३५\"        : " + all("\\d+", "12 ٣٤ ३५", 0) + "   with UNICODE_CHARACTER_CLASS: " + all("\\d+", "12 ٣٤ ३५", Pattern.UNICODE_CHARACTER_CLASS));
        System.out.println("\\w+ on \"café naïve\"     : " + all("\\w+", "café naïve", 0) + "   with UNICODE_CHARACTER_CLASS: " + all("\\w+", "café naïve", Pattern.UNICODE_CHARACTER_CLASS));
        System.out.println("(?i)straße vs STRASSE  : " + Pattern.compile("(?i)straße").matcher("STRASSE").matches() + "   (?i)ÉTÉ vs été: " + Pattern.compile("(?i)ÉTÉ").matcher("été").matches() + "   (?iu)ÉTÉ vs été: " + Pattern.compile("(?iu)ÉTÉ").matcher("été").matches());
        System.out.println("\\bcat\\b in concat cat  : " + all("\\bcat\\b", "concat cat category", 0));
        System.out.println("lookahead password     : " + Pattern.matches("(?=.*\\d)(?=.*[A-Z])(?=.*[a-z]).{8,}", "Secret123") + " " + Pattern.matches("(?=.*\\d)(?=.*[A-Z])(?=.*[a-z]).{8,}", "secret123"));
        System.out.println("lookbehind amounts     : " + all("(?<=₹)\\d+", "₹250 and $90 and ₹1200", 0));
        System.out.println("negative lookahead     : " + all("\\b(?!test)\\w+\\.java\\b", "Main.java testFoo.java Util.java", 0));
        System.out.println("backreference doubles  : " + all("\\b(\\w+) \\1\\b", "this is is a test test case", 0));
    }
}
```

Real output (JDK 21):

```text
greedy     <b>.*</b>   : <b>x</b><b>y</b>
lazy       <b>.*?</b>  : <b>x</b> | <b>y</b>
negated    <b>[^<]*</b>: <b>x</b> | <b>y</b>
possessive a*+a on aaa : (no match)   greedy a*a: aaa
^\w+ default           : first
^\w+ MULTILINE         : first | second
first.*line default    : first line
first.*line DOTALL     : first line\nsecond line
\d+ on "12 ٣٤ ३५"        : 12   with UNICODE_CHARACTER_CLASS: 12 | ٣٤ | ३५
\w+ on "café naïve"     : caf | na | ve   with UNICODE_CHARACTER_CLASS: café | naïve
(?i)straße vs STRASSE  : false   (?i)ÉTÉ vs été: false   (?iu)ÉTÉ vs été: true
\bcat\b in concat cat  : cat
lookahead password     : true false
lookbehind amounts     : 250 | 1200
negative lookahead     : Main.java | Util.java
backreference doubles  : is is | test test
```

- **Greedy `.*` overshoots:** `<b>.*</b>` matched from the first `<b>` to the **last** `</b>`. Lazy `.*?` and the negated class `[^<]*` both stopped at the first one; the negated class is usually faster and clearer.
- **Possessive `a*+a` failed on `aaa`:** `a*+` took all three a's and refused to give one back for the final `a`. Possessive quantifiers and atomic groups are how you tell the engine "don't retry here" (§6).
- **`^` and `$`** mean the start and end of the whole text unless `MULTILINE` is on; **`.`** doesn't match a newline unless `DOTALL` is on.
- **`\d` and `\w` are ASCII by default:** Arabic-Indic `٣٤` and Devanagari `३५` digits, and `é`, `ï`, matched only with `UNICODE_CHARACTER_CLASS`. That's usually what you want for validation (an ID field shouldn't accept `३५`), and what you don't want for searching names.
- **Case-insensitive is ASCII-only by default:** `(?i)ÉTÉ` didn't match `été` until `UNICODE_CASE` (`(?iu)`). `(?i)straße` didn't match `STRASSE`, and in a separate check `(?iu)straße` didn't either (it did match `STRAẞE`, with the capital `ẞ`): the engine compares one character with one character, and `ß` → `SS` is one to two, as I know it. Normalise such text before matching if it matters.
- **Lookarounds check without consuming:** three lookaheads enforce "a digit, an upper-case letter, a lower-case letter, 8+ characters" in one pattern; `(?<=₹)\d+` took only amounts after the rupee sign; `(?!test)` skipped test files. **Backreferences** found repeated words.

## 5. A real use: parsing log lines
> **In one line:** one precompiled, anchored pattern with named groups and bounded parts, plus a length check before matching.
>
> **Picture:** a mail sorter with one slot shaped exactly like a valid letter; anything bent or too long goes into the reject tray.

```java
import java.util.*; import java.util.regex.*;

// Parsing access-log lines with one precompiled pattern: named groups, anchors, a length limit, and counting by status.
public class LogParser {
    static final Pattern LINE = Pattern.compile(
        "^(?<ip>\\d{1,3}(?:\\.\\d{1,3}){3}) \\[(?<ts>[^\\]]{1,40})\\] \"(?<method>GET|POST|PUT|DELETE) (?<path>/[^\\s\"]{0,200}) HTTP/1\\.[01]\" (?<status>[1-5]\\d\\d) (?<ms>\\d{1,6})$");
    static final int MAX_LINE = 512;                                              // refuse long lines before the regex sees them
    public static void main(String[] a) {
        String[] lines = {
            "10.0.0.7 [06/Dec/2026:10:00:01 +0530] \"GET /api/orders?id=42 HTTP/1.1\" 200 35",
            "10.0.0.8 [06/Dec/2026:10:00:02 +0530] \"POST /api/orders HTTP/1.1\" 201 120",
            "10.0.0.7 [06/Dec/2026:10:00:03 +0530] \"GET /api/orders/42 HTTP/1.0\" 404 3",
            "10.0.0.9 [06/Dec/2026:10:00:04 +0530] \"PATCH /api/orders/42 HTTP/1.1\" 200 9",
            "10.0.0.9 [06/Dec/2026:10:00:05 +0530] \"GET /health HTTP/1.1\" 200 1 extra",
            "10.0.0.7 [06/Dec/2026:10:00:06 +0530] \"GET /api/orders HTTP/1.1\" 503 2004",
            "10.0.0.1 [x] \"GET /" + "a".repeat(600) + " HTTP/1.1\" 200 1",
        };
        Map<String, Integer> byStatus = new TreeMap<>(); Map<String, Integer> slowest = new TreeMap<>(); int bad = 0, tooLong = 0;
        for (String l : lines) {
            if (l.length() > MAX_LINE) { tooLong++; continue; }
            Matcher m = LINE.matcher(l);
            if (!m.matches()) { bad++; System.out.println("rejected: " + l); continue; }
            byStatus.merge(m.group("status"), 1, Integer::sum);
            slowest.merge(m.group("path").replaceAll("\\?.*$", "").replaceAll("/\\d+(?=/|$)", "/{id}"), Integer.parseInt(m.group("ms")), Math::max);
        }
        System.out.println("by status: " + byStatus + "   rejected: " + bad + "   too long: " + tooLong);
        System.out.println("slowest per route (ids folded): " + slowest);
    }
}
```

Real output (JDK 21):

```text
rejected: 10.0.0.9 [06/Dec/2026:10:00:04 +0530] "PATCH /api/orders/42 HTTP/1.1" 200 9
rejected: 10.0.0.9 [06/Dec/2026:10:00:05 +0530] "GET /health HTTP/1.1" 200 1 extra
by status: {200=1, 201=1, 404=1, 503=1}   rejected: 2   too long: 1
slowest per route (ids folded): {/api/orders=2004, /api/orders/{id}=3}
```

- **Precompile** in a `static final Pattern` (thread-safe); create a `Matcher` per line (not thread-safe, cheap).
- **Anchor both ends** (`^...$` with `matches()`), so `200 1 extra` is rejected instead of half-matched.
- **Bound every repeat** (`{1,3}`, `{0,200}`, `{1,6}`) and **check the length first** (512 here): a 600-character path never reaches the regex.
- **Normalise for grouping:** `?query` removed and numeric ids folded into `{id}` with a lookahead (`/\d+(?=/|$)`), so `/api/orders/42` and `/api/orders/7` count as one route.
- **Unknown methods are rejected** (`PATCH` here) because the alternation lists the allowed ones; decide whether that's what you want.

## 6. Catastrophic backtracking (ReDoS), measured on JDK 21
> **In one line:** nested repeats that can split the same text in many ways make a failing match try every split; on JDK 21 some of these are optimised away, others still blow up, so don't rely on the engine and write patterns that can't explode.
>
> **Picture:** trying to share 20 sweets between any number of children in every possible way before admitting there's no chocolate in the bag.

```java
import java.util.regex.*;

// Catastrophic backtracking on JDK 21: which nested loops still blow up on "aaa...a!" (no match), and which don't.
// Times are measured, so they change from run to run and machine to machine; look at how they GROW with n.
public class Backtracking {
    static double ms(Pattern p, String s) { long t = System.nanoTime(); if (p.matcher(s).matches()) throw new AssertionError(); return (System.nanoTime() - t) / 1e6; }
    public static void main(String[] args) {
        String[] res = {"(a+)+b", "(a+)+b\\1", "(a+?)+?b", "(a{1,30}){1,30}b", "a+b", "(?>a+)+b"};
        Pattern[] ps = new Pattern[res.length]; for (int i = 0; i < res.length; i++) ps[i] = Pattern.compile(res[i]);
        for (int w = 0; w < 3; w++) for (Pattern p : ps) ms(p, "a".repeat(12) + "!");                // a little JIT warm-up
        StringBuilder h = new StringBuilder(" n "); for (String r : res) h.append(String.format("%18s", r)); System.out.println(h + "   (milliseconds)");
        for (int n = 14; n <= 24; n += 2) {
            StringBuilder b = new StringBuilder(String.format("%2d ", n)); String s = "a".repeat(n) + "!";
            for (Pattern p : ps) b.append(String.format("%18.3f", ms(p, s)));
            System.out.println(b);
        }
        System.out.printf("a+b on 100,000 a's: %.2f ms (one pass)%n", ms(ps[4], "a".repeat(100_000) + "!"));
        try { Pattern.compile("(a|aa)*c").matcher("a".repeat(20_000) + "b").matches(); System.out.println("(a|aa)*c on 20,000 a's: finished"); }
        catch (StackOverflowError e) { System.out.println("(a|aa)*c on 20,000 a's: StackOverflowError (each repetition of the group goes one level deeper)"); }
    }
}
```

Real output (JDK 21):

```text
 n             (a+)+b          (a+)+b\1          (a+?)+?b  (a{1,30}){1,30}b               a+b          (?>a+)+b   (milliseconds)
14              0.060             4.355             4.737             0.262             0.003             0.015
16              0.024             0.951             2.127             0.960             0.002             0.007
18              0.012             3.761             4.022             3.723             0.002             0.012
20              0.014            14.065            15.598            14.892             0.003             0.017
22              0.021            55.746            63.840            59.772             0.003             0.005
24              0.020           236.142           250.997           238.085             0.003             0.037
a+b on 100,000 a's: 0.80 ms (one pass)
(a|aa)*c on 20,000 a's: StackOverflowError (each repetition of the group goes one level deeper)
```

- **`(a+)+b` stayed flat** (under 0.1 ms up to n = 24) in every run. This is the textbook example of exponential backtracking, and on old Java versions it was exponential, as I know it. Since JDK 9, the engine (as I know it) remembers positions where a greedy group loop has already failed and skips retrying them.
- **But the same idea with small changes still exploded:** adding a backreference (`(a+)+b\1`), making the loops lazy (`(a+?)+?b`), or using counted loops (`(a{1,30}){1,30}b`). The times grew about **4x for every 2 extra characters** (about 2x per character) from n = 18 on; at n = 24 they were 215–257 ms across my runs. In one probe run while writing this (n = 28, times vary), these three took 3.7–4.3 seconds, `(?:a|a){1,40}b` took 11 seconds, and `(.*a){12}` and `(\d+)*\1x` took 1.1 and 5.9 seconds. A 40-character header would take far longer than any request timeout.
- **The fixes stayed flat:** `a+b` (say the same thing without nesting) and the atomic `(?>a+)+b` (no backtracking into the inner group). `a+b` on 100,000 a's took well under 10 ms in every run.
- **Deep alternation can overflow the stack:** `(a|aa)*c` on 20,000 a's threw `StackOverflowError`, because each repetition of the group goes one level deeper in the engine's recursion. On a server thread that's a 500, or worse a crashed worker, depending on what catches it.
- **How to spot a dangerous pattern:** a repeat inside a repeat (`(x+)+`, `(x*)*`, `(x|y)+` where x and y can match the same text), or two adjacent repeats that can match the same characters (`\d+\d+`, `.*,.*,`), **followed by something that can fail**.
- **Defences:** rewrite without nesting; use possessive or atomic groups; bound lengths and repeats; limit input size before matching; for untrusted patterns (users typing their own regex), use an engine with linear-time matching such as RE2/J (as I know it; not run here), or run matching with a time limit (a `CharSequence` wrapper that checks a deadline in `charAt` is a known trick, as I know it).

## 7. Spring and the wider stack (as I know them, not run)
> **In one line:** regexes hide in annotations, routes and configs; the same rules apply.
>
> **Picture:** stencils glued inside other machines.

- **Bean Validation `@Pattern(regexp = "...")`** uses `matches()` semantics (the whole value); keep the pattern bounded and add `@Size` so long input is rejected first.
- **Spring MVC path variables** with patterns, such as `/{id:\d+}`, route by regex; keep them simple.
- **Log tooling** (Logstash grok, Fluent Bit) is regex underneath; the same catastrophic patterns hurt there, often in a pipeline everyone shares.
- **Databases** have regex operators (`~` in PostgreSQL, `REGEXP` in MySQL); they don't use normal B-tree indexes for regex search, as I know it. Prefer `LIKE 'prefix%'` with an index, or full-text search ([Day 36](day-36-full-text-search.md)).
- **WAFs and API gateways** run regex rules on every request; one bad rule can slow every request (well-known outages have come from exactly this, as I know it).

## 8. Java built-ins used today, explained
> **In one line:** what each call does and what to watch.
>
> **Picture:** the stencil maker's tool rack.

| Built-in | What it does | Watch out |
|---|---|---|
| `Pattern.compile(re, flags)` | parses the pattern into a node graph | costly-ish: compile once, keep it `static final` |
| `String.matches`, `replaceAll`, `split(re)` | compile the pattern on **every** call (`split` has a fast path for one plain character, as I know it) | in hot loops, use a precompiled `Pattern` |
| `Matcher.matches / lookingAt / find` | whole text / prefix / next match | `find()` continues from the last match |
| `group(n)`, `group(name)`, `start()`, `end()` | what the last match captured | throws if there was no match |
| `Matcher.replaceAll(Function<MatchResult,String>)` | computes each replacement in code | avoids `$` escaping problems |
| `Matcher.quoteReplacement(s)` | escapes `$` and `\` in replacement text | use for any user-supplied replacement |
| `Pattern.quote(s)` | treats `s` as literal text (`\Q...\E`) | use for user-supplied search text |
| `String.split(re, limit)` | `limit` 0 drops trailing empties; negative keeps them | `"".split(",")` gives `[""]` |
| `Pattern.splitAsStream`, `Matcher.results()` | streams of parts and matches | lazy; fine for big texts |
| `UNICODE_CHARACTER_CLASS`, `UNICODE_CASE` | Unicode meanings for `\d \w \b` and case folding | slower, as I know it; turn on only when needed |
| `(?>...)`, `*+`, `++` | atomic groups and possessive quantifiers | change what matches (`a*+a` never matches) |

## 9. Common mistakes
> **In one line:** what bites people in production.
>
> **Picture:** stencils with holes in the wrong place.

1. `matches()` when you meant `find()`, or `find()` without anchors when validating (so `abc123xyz` passes a "digits" check).
2. Passing user text into `replaceAll` as the replacement (`$` and `\` blow up) or into `split`/`matches` as the pattern (`.`, `|`, `(` mean something).
3. Forgetting that `split` drops trailing empty fields (a CSV row loses its last empty columns).
4. Greedy `.*` across delimiters, matching from the first tag to the last.
5. Nested repeats on untrusted input (ReDoS), and trusting the engine's optimisation instead of rewriting.
6. Compiling patterns inside a hot loop via `String.matches`.
7. Sharing a `Matcher` between threads.
8. Assuming `\d` means any digit, or `(?i)` handles every language.
9. Parsing HTML, JSON or e-mail addresses fully with one regex; use a parser, and a simple sanity regex plus a confirmation e-mail.
10. Unbounded repeats and no length limit on validation patterns.

## 10. Every-corner checklist
> **In one line:** test these before trusting a pattern.
>
> **Picture:** the stencil inspector's sheet.

- Empty input; input that is only separators; leading and trailing separators.
- Text that matches only at the start, only at the end, only in the middle (anchoring).
- Special characters in user input: `. | ( ) [ ] { } * + ? ^ $ \` and in replacements `$ \`.
- Newlines in the text (`^`, `$`, `.`).
- Non-ASCII letters and digits; case-insensitive matching with accented letters.
- A long input that almost matches and then fails at the end (the ReDoS shape), timed at a few lengths.
- A very long input (stack depth).
- Many threads using one `Pattern` (fine) and one `Matcher` (not fine).

## 11. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **`matches` vs `find` vs `lookingAt`?** Whole text, anywhere (repeatable), prefix.
2. **Is `Pattern` thread-safe?** Yes, it's immutable; `Matcher` isn't, so create one per use.
3. **Greedy vs lazy vs possessive?** Most then give back; least then grow; most and never give back.
4. **Why did `split` lose fields?** Trailing empty strings are removed with the default limit 0; use `-1`.
5. **What is catastrophic backtracking?** A failing match that tries exponentially many ways to split the input among nested repeats.
6. **How do you prevent ReDoS?** No nested or overlapping repeats; possessive or atomic groups; bounded repeats; length limits; a linear-time engine for untrusted patterns; timeouts.
7. **What are lookarounds for?** Conditions on the surroundings without consuming text: password rules, "numbers after ₹", "not followed by".
8. **How do you insert user text into a pattern or replacement?** `Pattern.quote` and `Matcher.quoteReplacement`.
9. **Why is `String.matches` slow in a loop?** It compiles the pattern every call.
10. **Does `\d` match `३`?** Not by default; with `UNICODE_CHARACTER_CLASS` it does.
11. **Validate an e-mail address with a regex?** Only a light check (something@something.something, bounded length); real validation is sending a confirmation.
12. **Does Java guarantee linear-time matching?** No; it's a backtracking engine. Some patterns are optimised on recent JDKs, but others still blow up (§6).

## 12. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the incident board.

1. **CPU at 100 % after a release; thread dumps show `java.util.regex.Pattern$...` frames.** A new or changed pattern backtracks on some input: find it in the dump, reproduce with growing inputs, rewrite it (no nesting, possessive/atomic), and add a length limit.
2. **A CSV import silently drops the last columns of some rows.** `split(",")` removed trailing empty fields: use `split(",", -1)` or a CSV parser (quoted commas need one anyway).
3. **A price update fails with "No group 5".** User text containing `$5` went into `replaceAll`: use `Matcher.quoteReplacement` or `replace`.
4. **Search by a user's text returns everything for the input `.`.** The text went into a pattern unescaped: `Pattern.quote`.
5. **Hindi users can't enter their pin code typed in Devanagari digits.** Decide: normalise digits to ASCII before validating (often better), or use `UNICODE_CHARACTER_CLASS`.
6. **A gateway rule makes every request slower.** A regex in the WAF or route rules: measure it on long inputs, simplify, and add an input-size limit before it.
7. **Users can define their own alert patterns.** Never run them on the request thread with the default engine: a linear-time engine, length limits, and a time budget.

## 13. Practice tasks and quick revision
> **In one line:** do the practice set, then keep this card.
>
> **Picture:** the stencil on the fridge.

**Practice:** [Day 38 practice problems](day-38-practice-problems.md): 12 problems, each implementing a piece of regex behaviour or a regex-shaped parser by hand.

**Quick revision:**
- Compile once (`static final Pattern`); one `Matcher` per use.
- `matches` whole, `lookingAt` prefix, `find` anywhere.
- Replacements: `$n` and `\` are special → `quoteReplacement`; patterns from users → `Pattern.quote`.
- `split` drops trailing empties (limit −1 keeps them); `split("|")` splits everywhere.
- Greedy / lazy / possessive; `[^<]*` beats `.*?` for delimiters.
- `^ $` per line only with `MULTILINE`; `.` and newlines only with `DOTALL`; `\d \w` ASCII unless `UNICODE_CHARACTER_CLASS`; `(?i)` ASCII unless `UNICODE_CASE`.
- ReDoS: nested or overlapping repeats + a failing tail. On JDK 21 `(a+)+b` was flat, but `(a+)+b\1`, `(a+?)+?b` and `(a{1,30}){1,30}b` doubled per extra character. Rewrite, go atomic or possessive, bound lengths.
