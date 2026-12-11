# Master flashcard deck (all tracks)

**2928 cards** from the 9 flashcard files of every track (2959 cards before merging; 31 repeated questions were merged into one card, keeping every different answer). Cards follow the study path in the [README](../README.md): Java DSA, backend (with the SQL problem bank), system design, AI engineering, cloud and DevOps, low-level design, Python, frontend.

Every card carries an id (G0001 and up), its track and day, and its review session. Study one session per day and review it on the days shown in the [spaced-repetition schedule](spaced-repetition-schedule.md); tick your progress on the [printable tracker](progress-tracker.md). Back to the [grand revision index](INDEX.md).

**How to use a card:** read the question, answer out loud, open the answer, and mark it "got it" or "missed". Missed cards come back the next day, whatever the schedule says.

## Cards per track
> **In one line:** how the deck is split across the study path.
>
> **Picture:** the contents page of a thick revision book.

| Step | Track | Cards | Sessions | Source |
|---|---|---|---|---|
| 1 | Java DSA | 930 | 1 to 20 | [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md) |
| 2 | Backend | 448 | 21 to 31 | [backend/revision/flashcards.md](../backend/revision/flashcards.md) |
| 2 | Backend SQL bank | 111 | 32 to 34 | [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md) |
| 3 | System design | 299 | 35 to 41 | [system-design/revision/flashcards.md](../system-design/revision/flashcards.md) |
| 4 | AI engineering | 209 | 42 to 46 | [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md) |
| 5 | Cloud and DevOps | 207 | 47 to 51 | [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md) |
| 6 | Low-level design | 441 | 52 to 60 | [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md) |
| 6b | Python for Java devs | 144 | 61 to 64 | [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md) |
| 6c | Frontend for backend devs | 139 | 65 to 67 | [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md) |
| | **Total** | **2928** | **67** | |


## Step 1: Java DSA (930 cards)
> **In one line:** every Java DSA card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### Day 1: What is a Program? (Java Basics)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 1_

**G0001. Is Java platform independent?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

Yes, compiled bytecode runs on any JVM. The JVM itself is platform-specific.

</details>

**G0002. Difference between JDK, JRE and JVM?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

JDK builds, JRE runs, JVM executes bytecode.

</details>

**G0003. Why is `main` static?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

So the JVM can call it without creating an object of the class first.

</details>

**G0004. Can we overload `main`?**  
`Java DSA · Day 1` · session 1 · also in: Java DSA · Day 7
<details><summary>Answer</summary>

Yes, but the JVM only calls `public static void main(String[] args)`.

**Also answered in Java DSA · Day 7:**

Yes; the JVM only calls `public static void main(String[])`.

</details>

**G0005. What happens if `main` isn't `public`?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

It compiles, but at runtime the JVM reports that the main method was not found. *(Update: true for the classic launcher up to Java 21 without preview features. From Java 25, the launcher also accepts non-public and instance `main` methods (JEP 512). In an interview, give the classic answer and mention this change.)*

</details>

**G0006. Is Java 100% object-oriented?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

No, because it has primitive types such as `int` and `char` that aren't objects.

</details>

**G0007. What is bytecode?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

An intermediate, platform-neutral instruction set in `.class` files that the JVM understands.

</details>

**G0008. What is the JIT compiler?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

Part of the JVM that compiles frequently run bytecode into native code to improve performance.

</details>

**G0009. Can a file have more than one class?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

Yes, but only one can be `public`, and the file must be named after it.

</details>

**G0010. Is Java compiled or interpreted?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

Both. `javac` compiles source to bytecode; the JVM interprets bytecode and the JIT compiles hot parts to native code.

</details>

**G0011. What does `System.out.println` mean, word by word?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

`System` is a final class in `java.lang`, `out` is a `public static final PrintStream` field of it, and `println` is a method of `PrintStream`.

</details>

**G0012. Can a Java file have no public class?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

Yes. Then the file can have any name, and the compiler creates one `.class` file per class.

</details>

**G0013. What is the garbage collector?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

A JVM component that automatically reclaims memory from objects that are no longer reachable.

</details>

**G0014. Which package is imported automatically?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

`java.lang` (that is why `System` and `String` work without an `import`).

</details>

**G0015. What is the difference between `print` and `println`?**  
`Java DSA · Day 1` · session 1
<details><summary>Answer</summary>

`println` adds a line break after the text; `print` does not.

</details>


### Day 2: Variables and Data Types

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 1_

**G0016. (Variables and Data Types) How many primitive types does Java have? Name them.**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

Eight: `byte, short, int, long, float, double, char, boolean`.

</details>

**G0017. Size of `char` in Java and why?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

2 bytes, because Java uses Unicode (UTF-16 code units), not 1-byte ASCII like C.

</details>

**G0018. Default value of a local variable?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

None. Locals must be assigned before use. Fields get defaults (0, false, null...).

</details>

**G0019. Difference between `int` and `Integer`?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

`int` is a primitive holding a value, can't be null, no methods. `Integer` is a wrapper object, can be null, usable in collections, has helper methods.

</details>

**G0020. What is autoboxing?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

Automatic conversion from primitive to its wrapper (`int` → `Integer`); unboxing is the reverse.

</details>

**G0021. Why does `Integer a=127,b=127; a==b` give true but 128 gives false?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

`Integer.valueOf` caches -128 to 127, so those return the same object; 128 creates new objects, and `==` compares references.

</details>

**G0022. Widening vs narrowing?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

Widening goes to a larger type automatically and safely; narrowing goes to a smaller type, needs an explicit cast, and may lose data.

</details>

**G0023. What is `(byte) 130`?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

-126. 130 − 256 = −126 (wraps around).

</details>

**G0024. Why is `0.1 + 0.2 != 0.3`?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

Binary floating point can't represent 0.1 exactly; use `BigDecimal` for exact decimals.

</details>

**G0025. Is `String` a primitive?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

No, it's a class in `java.lang`, a reference type, immutable.

</details>

**G0026. What does `var` do? Is Java dynamically typed now?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

`var` lets the compiler infer the type of a local variable at compile time. The type is still fixed; Java stays statically typed. `var` only works for local variables with an initializer.

</details>

**G0027. What is `final` on a variable?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

It can be assigned only once. For a reference, the reference can't change, but the object it points to can still be modified.

</details>

**G0028. Result of `byte b = 10; b = b + 1;`?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

Compile error (`b + 1` is `int`). `b += 1;` or `b++` compile because they include an implicit cast.

</details>

**G0029. What is the max value of `int` and what happens if you add 1?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

2,147,483,647; adding 1 overflows to -2,147,483,648 silently.

</details>


### Day 2 practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 1_

**G0030. Why does `(long) (a + b)` still overflow but `(long) a + b` doesn't?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

Brackets run first: in `(long)(a + b)` the int addition overflows before the cast. In `(long) a + b` the cast happens first, so the addition is done in `long`.

</details>

**G0031. `long ms = days * 24 * 60 * 60 * 1000;` is wrong for 30 days. Why?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

The right side is computed entirely in `int` and overflows. The type of the box on the left doesn't matter. Fix it with `days * 24L * ...`.

</details>

**G0032. (Day 2 practice-set lessons) How do you get the last digit of a number and remove it?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

`n % 10` gives the last digit; `n / 10` removes it.

</details>

**G0033. Convert seconds to h/m/s?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

`h = t / 3600; m = (t % 3600) / 60; s = t % 60;`

</details>

**G0034. What does `"Trap: " + 'a' + 1` print, and what about `'a' + 1`?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

`Trap: a1` (String joining goes left to right). `'a' + 1` alone is the int `98`.

</details>

**G0035. Swap without temp: what's the catch with the XOR swap?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

If both names point to the same memory (e.g. `arr[i]` and `arr[j]` with i == j), it sets the value to 0. The `+`/`-` swap can overflow intermediate values. In real code, use a temp.

</details>

**G0036. (Day 2 practice-set lessons) How does `Scanner.nextInt()` work inside, and why is it slow?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

It skips whitespace, reads a token, and parses its digits (`result = result*10 + digit`). It uses regex matching inside, so it's slow for 10⁵+ inputs; use `BufferedReader` + `Integer.parseInt`.

</details>

**G0037. How do you print a literal `%` with `printf`?**  
`Java DSA · Day 2` · session 1
<details><summary>Answer</summary>

Write `%%`.

</details>


### Day 3: Operators

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 1_

**G0038. Difference between `i++` and `++i`?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

Pre-increment changes first then returns the new value; post-increment returns the old value then changes.

</details>

**G0039. What does `int i = 5; i = i++;` leave in `i`?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

5. The old value is returned and assigned back over the increment.

</details>

**G0040. `&` vs `&&`?**  
`Java DSA · Day 3` · session 1 · also in: Java DSA · Day 3, Java DSA · Day 35
<details><summary>Answer</summary>

`&&` is logical AND with short-circuit. `&` evaluates both sides (and is also bitwise AND on integers).

**Also answered in Java DSA · Day 3:**

`>>` is arithmetic shift keeping the sign; `>>>` is logical shift filling with zeros.

**Also answered in Java DSA · Day 35:**

`>>` copies the sign bit (−16 >> 2 = −4); `>>>` fills with zeros (−16 >>> 28 = 15).

</details>

**G0041. (Operators) What is short-circuit evaluation and why does it matter?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

The right side is skipped when the left decides the result. It prevents errors like calling a method on `null` in `obj != null && obj.isValid()`.

</details>

**G0042. What is `10 % 3`, `-10 % 3`, `10 % -3`?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

1, -1, 1. Sign follows the dividend (left operand).

</details>

**G0043. What does `5 / 0` and `5.0 / 0` give?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

`ArithmeticException` for ints; `Infinity` for doubles.

</details>

**G0044. How to check if a number is a power of two?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

`n > 0 && (n & (n - 1)) == 0`.

</details>

**G0045. What is the ternary operator?**  
`Java DSA · Day 3` · session 1 · also in: Python for Java devs · Day 1
<details><summary>Answer</summary>

`cond ? a : b`, an expression that returns one of two values.

**Also answered in Python for Java devs · Day 1:**

`a if cond else b`. Java: `cond ? a : b`.

</details>

**G0046. How do you swap two ints without a temp variable?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

`a = a ^ b; b = a ^ b; a = a ^ b;` (or `a = a + b; b = a - b; a = a - b;`, which can overflow). In real code just use a temp variable.

</details>

**G0047. Why `(low + high) >>> 1` in binary search?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

`low + high` can overflow `int`; the unsigned shift still gives the correct middle. `low + (high - low) / 2` also works.

</details>

**G0048. Is `x += 1.5` valid when `x` is an `int`?**  
`Java DSA · Day 3` · session 1
<details><summary>Answer</summary>

Yes, compound assignment casts back to `int` (truncates), so `x = x + 1.5` fails but `x += 1.5` compiles.

</details>


### Day 3 practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 2_

**G0049. Why is `n % 2 == 1` a bug for odd checks?**  
`Java DSA · Day 3` · session 2
<details><summary>Answer</summary>

For negative odd n, `n % 2` is −1. Use `n % 2 != 0` or `(n & 1) == 1`.

</details>

**G0050. (Day 3 practice-set lessons) How do you turn bit k on, off, flip it, and test it?**  
`Java DSA · Day 3` · session 2
<details><summary>Answer</summary>

mask = `1 << k`. On: `f | mask`. Off: `f & ~mask`. Flip: `f ^ mask`. Test: `(f & mask) != 0`.

</details>

**G0051. What does `Math.abs(Integer.MIN_VALUE)` return?**  
`Java DSA · Day 3` · session 2
<details><summary>Answer</summary>

−2147483648 (it overflows). Use `Math.absExact` or `Math.floorMod` for safe indexes.

</details>

**G0052. `Math.floorMod(-7, 3)` vs `-7 % 3`?**  
`Java DSA · Day 3` · session 2
<details><summary>Answer</summary>

2 vs −1. floorMod always gives 0..n−1 for positive n.

</details>

**G0053. Why is `(low + high) / 2` dangerous?**  
`Java DSA · Day 3` · session 2
<details><summary>Answer</summary>

The sum can overflow int. Use `low + (high - low) / 2` or `(low + high) >>> 1`.

</details>

**G0054. (Day 3 practice-set lessons) What does `Math.pow` return and why is it slow?**  
`Java DSA · Day 3` · session 2
<details><summary>Answer</summary>

A double. It supports any real exponent (via exp/log maths). For integer powers use `x * x` or fast exponentiation, which is O(log b).

</details>


### Day 4: Input and Output (Scanner, BufferedReader, printf)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 2_

**G0055. Which package is `Scanner` in?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

`java.util`.

</details>

**G0056. Difference between `next()` and `nextLine()`?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

`next()` reads one token up to whitespace; `nextLine()` reads the rest of the line including spaces and consumes the newline.

</details>

**G0057. Why does `nextLine()` return empty after `nextInt()`?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

`nextInt()` leaves the newline in the buffer; `nextLine()` reads up to it. Fix with an extra `nextLine()` or parse lines yourself.

</details>

**G0058. Scanner vs BufferedReader?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

Scanner parses types but is slower and not synchronized; BufferedReader is faster, buffered, synchronized, reads Strings and throws `IOException`.

</details>

**G0059. What does `readLine()` return at end of file?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

`null`.

</details>

**G0060. What exception does `nextInt()` throw on "abc"?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

`InputMismatchException`. On no input at all: `NoSuchElementException`.

</details>

**G0061. What is try-with-resources?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

A `try (Resource r = ...)` block that automatically calls `close()` on the resource at the end, even if an exception occurs. The resource must implement `AutoCloseable`.

</details>

**G0062. Difference between `System.out` and `System.err`?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

Both are `PrintStream`s; `out` is for normal output, `err` for errors. They can be redirected separately and `err` is typically unbuffered (shows immediately).

</details>

**G0063. (Input and Output (Scanner, BufferedReader, printf)) What does `%n` do in printf, and why prefer it to `\n`?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

Inserts the platform's line separator (`\r\n` on Windows, `\n` on Linux).

</details>

**G0064. How to read input until EOF?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

`while (sc.hasNext())` or `while ((line = br.readLine()) != null)`.

</details>


### Day 4 practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 2_

**G0065. How does `BufferedReader` make reading fast?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

It reads 8192 characters per system call into a buffer and hands out lines from memory.

</details>

**G0066. Why is Scanner slower than BufferedReader + StringTokenizer?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

Each `nextX()` runs a regex match plus locale-aware parsing on every token.

</details>

**G0067. What must you do when `hasNextInt()` is false inside a read loop?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

Consume the bad token with `next()`, or the loop sees it forever.

</details>

**G0068. `%-10s`, `%10.2f`, `%,d`, `%05d` mean?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

Left-align in 10 · width 10 with 2 decimals · thousands separators · zero-pad to 5.

</details>

**G0069. Why print once from a StringBuilder instead of many `println` calls?**  
`Java DSA · Day 4` · session 2
<details><summary>Answer</summary>

Each println locks and may flush the stream. One big write is much faster for 10⁵+ lines.

</details>


### Day 5: Making Decisions (if, else, switch)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 2_

**G0070. Can `switch` work with `String`? With `long`?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

String yes (Java 7+). `long`, `float`, `double`, `boolean` no (except via pattern matching on boxed objects in Java 21).

</details>

**G0071. What is fall-through?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

Without `break`, execution continues into the following cases. Arrow-form cases (`->`) never fall through.

</details>

**G0072. Is `default` mandatory?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

In a switch statement no. In a switch expression the cases must be exhaustive, which usually means a `default` (not needed for enums/sealed types when every value is covered).

</details>

**G0073. What is `yield`?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

It returns a value from a block inside a switch expression.

</details>

**G0074. What happens when you switch on a `null` String?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

`NullPointerException` (unless `case null` is present, Java 21+).

</details>

**G0075. Can two cases have the same value?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

No, compile error (duplicate case label).

</details>

**G0076. Difference between switch statement and switch expression?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

A statement performs actions; an expression evaluates to a value and must be exhaustive.

</details>

**G0077. What is a dangling else?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

An ambiguous `else` after nested ifs without braces; Java attaches it to the nearest `if`.

</details>

**G0078. Why write `"ERROR".equals(level)` instead of `level.equals("ERROR")`?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

It's null-safe: if `level` is null it returns false instead of throwing NPE.

</details>

**G0079. Can the `default` case be written first?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

Yes, its position doesn't matter; it runs only when nothing else matches (but in a classic switch, fall-through from it still applies).

</details>


### Day 5 practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 2_

**G0080. How does a switch on String work inside?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

Switch on `hashCode()` first, then confirm with `equals()`. A null String throws NPE (until Java 21's `case null`).

</details>

**G0081. tableswitch vs lookupswitch?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

Dense case values → jump table, O(1). Sparse values → sorted keys with binary search, O(log k).

</details>

**G0082. Why prefer `toUpperCase(Locale.ROOT)` for codes?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

Locale rules can change letters (Turkish dotted İ), so `"info".toUpperCase()` may not equal `"INFO"`.

</details>

**G0083. What is a guard clause?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

An early `if (...) return;` that handles a special case first, so the main logic stays un-nested.

</details>

**G0084. Why can a switch expression over an enum catch bugs?**  
`Java DSA · Day 5` · session 2
<details><summary>Answer</summary>

It must be exhaustive, so adding a new constant gives a compile error until it's handled.

</details>


### Day 6: Loops (for, while, do-while, for-each, break, continue)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 2_

**G0085. Difference between `while` and `do-while`?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

`while` checks first (may run zero times); `do-while` runs the body once before checking.

</details>

**G0086. `break` vs `continue`?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

`break` exits the loop; `continue` skips to the next iteration.

</details>

**G0087. How to exit nested loops at once?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

A labeled `break outer;`, a flag variable, or move the loops into a method and `return`.

</details>

**G0088. Can you modify the array element in for-each?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

For primitives, no (you change a copy). For objects you can change their fields, but not replace the element.

</details>

**G0089. What is the time complexity of two nested loops of n?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

O(n²). If the inner loop halves each time, O(n log n).

</details>

**G0090. How do you write an infinite loop?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

`while (true)` or `for (;;)`.

</details>

**G0091. Which parts of a `for` header are optional?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

All three: `for (;;)` is legal.

</details>

**G0092. What happens if you remove from an `ArrayList` inside for-each?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

Usually `ConcurrentModificationException`. Use `iterator.remove()` or `list.removeIf(...)`.

</details>

**G0093. Why does `for (double d = 0; d != 1.0; d += 0.1)` never stop?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

0.1 isn't exact in binary, so `d` never equals 1.0 exactly. Use `<` or integer counters.

</details>

**G0094. Sum of 1..n without a loop?**  
`Java DSA · Day 6` · session 2
<details><summary>Answer</summary>

`n * (n + 1) / 2` (O(1)); watch overflow, use `long`.

</details>


### Day 6 practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 3_

**G0095. How is for-each over an array compiled?**  
`Java DSA · Day 6` · session 3
<details><summary>Answer</summary>

Into an index loop that copies each element into the loop variable. That's why changing the variable doesn't change the array.

</details>

**G0096. Why does removing inside a for-each over an ArrayList throw CME?**  
`Java DSA · Day 6` · session 3
<details><summary>Answer</summary>

The iterator checks `modCount` on every `next()`. A direct `list.remove` changes it. Use `it.remove()` or `removeIf`.

</details>

**G0097. Why only test divisors up to √n for primality?**  
`Java DSA · Day 6` · session 3
<details><summary>Answer</summary>

Divisors come in pairs d × (n/d). One of each pair is ≤ √n. That's O(√n).

</details>

**G0098. Euclid's GCD and its cost?**  
`Java DSA · Day 6` · session 3
<details><summary>Answer</summary>

gcd(a, b) = gcd(b, a % b) until b = 0. O(log min(a, b)) steps.

</details>

**G0099. How do you compute LCM safely?**  
`Java DSA · Day 6` · session 3
<details><summary>Answer</summary>

`a / gcd(a, b) * b`. Divide first, in `long`.

</details>

**G0100. Cost of `list.get(i)` in a loop on LinkedList?**  
`Java DSA · Day 6` · session 3
<details><summary>Answer</summary>

O(i) each, so O(n²) total. Iterate with for-each instead.

</details>


### Day 7: Methods (Functions)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 3_

**G0101. Is Java pass-by-value or pass-by-reference?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Always pass-by-value. For objects the value is a copy of the reference, so the object can be mutated but the caller's variable can't be re-pointed.

</details>

**G0102. What is method overloading?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Same name, different parameter lists, resolved at compile time.

</details>

**G0103. Can we overload by return type only?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

No, the signature (name + parameter types) must differ.

</details>

**G0104. Can a static method call a non-static method?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Not directly; it needs an object: `new MyClass().method()`.

</details>

**G0105. What is the method signature?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Name plus parameter types in order. Return type, parameter names and exceptions aren't part of it.

</details>

**G0106. What is varargs and its rules?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

`type... name` accepts zero or more arguments as an array; only one per method and it must be last.

</details>

**G0107. What causes `StackOverflowError`?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Too-deep call stack, typically infinite or very deep recursion.

</details>

**G0108. Difference between parameter and argument?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Parameter is in the definition; argument is the value given in the call.

</details>

**G0109. Overload resolution order?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Exact match, then widening, then boxing/unboxing, then varargs.

</details>

**G0110. What does `Math.round(-2.5)` return?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

-2, because `round` is `floor(x + 0.5)`.

</details>

**G0111. Recursion vs iteration?**  
`Java DSA · Day 7` · session 3
<details><summary>Answer</summary>

Recursion is often cleaner for tree-like problems but uses O(depth) stack and risks overflow; iteration uses O(1) stack and is usually faster.

</details>


### Day 8: Arrays (Basics)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 3_

**G0112. Why is array access O(1)?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

Elements are contiguous and equal-sized, so the address of element i is computed directly: `base + i × size`.

</details>

**G0113. Can an array's size change?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

No. Create a new bigger array and copy (that's what `ArrayList` does).

</details>

**G0114. Default values in a new array?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

0 for numbers, `false` for boolean, `'\u0000'` for char, `null` for objects.

</details>

**G0115. `length` vs `length()` vs `size()`?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

Array field, String method, Collection method.

</details>

**G0116. Is an array an object in Java?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

Yes, it lives on the heap, has a `length` field, and inherits from `Object`.

</details>

**G0117. How to compare two arrays?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

`Arrays.equals(a, b)` (1D) or `Arrays.deepEquals` (nested).

</details>

**G0118. What's the difference between `clone()` and assignment?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

Assignment copies the reference; `clone()` creates a new array with copied elements (shallow).

</details>

**G0119. What is a jagged array?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

A 2D array whose rows have different lengths, possible because each row is a separate array.

</details>

**G0120. What exception for invalid index? Negative size?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

`ArrayIndexOutOfBoundsException`; `NegativeArraySizeException` for `new int[-1]`.

</details>

**G0121. Complexity of inserting at index 0?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

O(n): every element shifts one place right.

</details>

**G0122. Can you store different types in one array?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

Not in a typed array. `Object[]` can hold any objects, but you lose type safety. Storing a wrong subtype in an array can throw `ArrayStoreException`.

</details>

**G0123. How does `Arrays.sort` work?**  
`Java DSA · Day 8` · session 3
<details><summary>Answer</summary>

Primitives: dual-pivot quicksort, O(n log n) average. Objects: TimSort (stable merge-sort hybrid), O(n log n) worst case.

</details>


### Day 9: Strings in Depth (immutability, String pool, StringBuilder)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 3_

**G0124. Why is String immutable?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Pool sharing, security, thread safety, cached hash code for map keys, safe class loading.

</details>

**G0125. What is the String pool?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

A heap area storing one shared instance per distinct literal so identical literals reuse the same object.

</details>

**G0126. `==` vs `equals()` for Strings?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

`==` compares references; `equals` compares characters.

</details>

**G0127. How many objects in `String s = new String("abc");`?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Up to two: the pooled literal (if not already there) and the heap object.

</details>

**G0128. String vs StringBuilder vs StringBuffer?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Immutable vs mutable unsynchronized vs mutable synchronized. Use StringBuilder for building strings in one thread.

</details>

**G0129. What does `intern()` do?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Returns the pooled copy of the string, adding it to the pool if absent.

</details>

**G0130. Is `String` thread-safe?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Yes, because it's immutable.

</details>

**G0131. Why is `String` a popular `HashMap` key?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Immutable (hash never changes) and its hash is cached.

</details>

**G0132. Why is `char[]` preferred for passwords?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

You can overwrite it after use; a String stays in memory (possibly in the pool) until garbage collected and can leak via heap dumps or logs.

</details>

**G0133. What does `"a" + 1 + 2` give vs `1 + 2 + "a"`?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

`"a12"` vs `"3a"` (left to right).

</details>

**G0134. Is `String` final? Why?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Yes, so no subclass can break immutability.

</details>

**G0135. What happens on `"abc".substring(1, 5)`?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

`StringIndexOutOfBoundsException` (end > length).

</details>

**G0136. Can you compare StringBuilders with equals?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

No, `StringBuilder` doesn't override `equals`. Compare `sb1.toString().equals(sb2.toString())` or `sb1.compareTo(sb2) == 0` (Java 11+).

</details>

**G0137. What are Compact Strings?**  
`Java DSA · Day 9` · session 3
<details><summary>Answer</summary>

Java 9+ optimization storing Latin-1 strings in a `byte[]` with 1 byte per char.

</details>


### Day 10: Classes and Objects

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 4_

**G0138. Class vs object?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

Class is the blueprint; object is a runtime instance on the heap.

</details>

**G0139. (Classes and Objects) What is a constructor? Does it return anything?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

Special initializer called by `new`; no return type (it implicitly produces the new object).

</details>

**G0140. Default constructor?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

No-arg constructor the compiler adds only if you define none.

</details>

**G0141. (Classes and Objects) `this` vs `this()`?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

`this` refers to the current object; `this()` calls another constructor of the same class (first line only).

</details>

**G0142. Can a constructor be private? Why?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

Yes: to prevent outside instantiation, for singletons, utility classes, or factory methods.

</details>

**G0143. Static vs instance variable?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

One shared copy per class vs one copy per object.

</details>

**G0144. Can a static method access instance variables?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

Not directly; there's no `this`. It needs an object reference.

</details>

**G0145. Why override `hashCode` when overriding `equals`?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

Hash-based collections use `hashCode` to find the bucket, then `equals`; equal objects must land in the same bucket.

</details>

**G0146. Where are objects stored? References?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

Objects on the heap; local references on the stack (fields that are references live inside their object on the heap).

</details>

**G0147. When is an object eligible for garbage collection?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

When no live thread can reach it through any chain of references.

</details>

**G0148. What is a record?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

A concise immutable data class (Java 16+) with generated constructor, accessors, `equals`, `hashCode`, `toString`.

</details>

**G0149. How to make a class immutable?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

final class, private final fields, no setters, defensive copies in and out.

</details>

**G0150. What's the default `toString()` output?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

`ClassName@hexHashCode`, e.g. `Point@1b6d3586`.

</details>

**G0151. Order of initialization?**  
`Java DSA · Day 10` · session 4
<details><summary>Answer</summary>

Static (once, parent first) → instance fields/blocks → constructor body, parent before child.

</details>


### Day 11: The Four Pillars of OOP

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 4_

**G0152. What are the four pillars of OOP?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Encapsulation, inheritance, polymorphism, abstraction.

</details>

**G0153. Encapsulation vs abstraction?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Encapsulation hides *data* (private fields + controlled access); abstraction hides *complexity* (exposes what, not how, via interfaces/abstract classes).

</details>

**G0154. Why doesn't Java support multiple inheritance of classes?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

To avoid the diamond problem's ambiguity. Interfaces provide multiple inheritance of type; if two default methods clash, the class must override and choose (`X.super.method()`).

</details>

**G0155. Overloading vs overriding?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Overloading: same class (or subclass), different parameters, compile-time. Overriding: subclass, same signature, runtime.

</details>

**G0156. Can we override static methods? private? final?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

No. Static methods are hidden, private aren't visible, final are locked.

</details>

**G0157. Can a constructor be overridden?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

No, constructors aren't inherited. They can be overloaded.

</details>

**G0158. Abstract class vs interface, and when to use each?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

See table: abstract class for shared state/code in a family; interface for a capability contract across unrelated classes and for multiple inheritance of type.

</details>

**G0159. Can an abstract class have a constructor?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Yes; it runs when a subclass object is created.

</details>

**G0160. Can an abstract class have zero abstract methods?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Yes, to prevent direct instantiation.

</details>

**G0161. What is dynamic method dispatch?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Runtime selection of the overridden method based on the actual object type through a parent reference.

</details>

**G0162. What is covariant return type?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

An overriding method may return a subtype of the parent's return type.

</details>

**G0163. What is a functional interface?**  
`Java DSA · Day 11` · session 4 · also in: Java DSA · Day 45
<details><summary>Answer</summary>

An interface with exactly one abstract method (`Runnable`, `Comparator`); can be implemented with a lambda. `@FunctionalInterface` enforces it.

**Also answered in Java DSA · Day 45:**

An interface with exactly one abstract method (default, static and Object's public methods don't count). `@FunctionalInterface` makes the compiler check it.

</details>

**G0164. Composition vs inheritance?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

HAS-A vs IS-A. Composition is more flexible and loosely coupled; prefer it unless there's a genuine IS-A relationship.

</details>

**G0165. What is `super`?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Reference to the parent class part: call parent constructor/methods/fields.

</details>

**G0166. What happens if a class implements two interfaces with the same default method?**  
`Java DSA · Day 11` · session 4
<details><summary>Answer</summary>

Compile error unless the class overrides it; it may call `A.super.m()` to pick one.

</details>


### Day 12: Big-O Notation (Time and Space Complexity)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 4_

**G0167. What is Big-O?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

An upper bound on how an algorithm's running time or memory grows with input size, ignoring constants and lower-order terms.

</details>

**G0168. O(1) vs O(n) vs O(log n)?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

Constant regardless of n; grows proportionally to n; grows with the number of halvings of n.

</details>

**G0169. Big-O vs Big-Θ vs Big-Ω?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

Upper bound, tight bound, lower bound.

</details>

**G0170. Complexity of binary search and why?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

O(log n): each step halves the search space. Requires sorted data.

</details>

**G0171. Complexity of two nested loops where the inner runs from i to n?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

n(n+1)/2 → O(n²).

</details>

**G0172. What is amortized complexity? Example?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

Average cost per operation over a sequence: `ArrayList.add` is amortized O(1) even though resizing is O(n).

</details>

**G0173. Time and space of recursive Fibonacci?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

O(2ⁿ) time (roughly φⁿ ≈ 1.618ⁿ, tight), O(n) space (stack depth). With memoization/loop: O(n) time.

</details>

**G0174. Space complexity of merge sort vs quick sort?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

Merge sort O(n) extra; quick sort O(log n) average stack.

</details>

**G0175. Why drop constants?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

Big-O describes growth for large n; constants depend on hardware and implementation.

</details>

**G0176. Is O(log n) with base 2 different from base 10?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

No, they differ by a constant factor.

</details>

**G0177. Worst case of HashMap lookup?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

O(n) with all keys colliding before Java 8; O(log n) since Java 8 when a bucket is treeified (requires keys to be comparable for best results).

</details>

**G0178. What does "in-place" mean?**  
`Java DSA · Day 12` · session 4
<details><summary>Answer</summary>

Uses O(1) extra memory beyond the input.

</details>


### Day 13: Array Problem Patterns (prefix sum, Kadane, in-place tricks, rotation)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 5_

**G0179. (Array Problem Patterns (prefix sum, Kadane, in-place tricks,) What is a prefix sum and when do you use it?**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

An array of running totals; use it for many range-sum queries on a static array: O(1) per query.

</details>

**G0180. Explain Kadane's algorithm.**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

Track the max sum ending at each index (`max(a[i], cur + a[i])`) and the global max. O(n) time, O(1) space.

</details>

**G0181. Subarray vs subsequence?**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

Subarray is contiguous; subsequence keeps order but may skip elements.

</details>

**G0182. How to rotate an array in O(1) extra space?**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

Three reversals: whole, first k, rest (after `k %= n`).

</details>

**G0183. How to remove duplicates from a sorted array in place?**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

Write pointer: copy when the value differs from the last kept one; return the new length.

</details>

**G0184. Find the missing number from 0..n?**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

Expected sum minus actual sum (use `long`), or XOR all indexes and values.

</details>

**G0185. How would you handle 2D range sums?**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

2D prefix: `P[i][j] = a[i-1][j-1] + P[i-1][j] + P[i][j-1] − P[i-1][j-1]`; query with inclusion-exclusion.

</details>

**G0186. Product of array except self without division?**  
`Java DSA · Day 13` · session 5
<details><summary>Answer</summary>

Prefix products from the left times suffix products from the right; O(n) time, O(1) extra besides output.

</details>


### Internals: split, contains, indexOf

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 5_

**G0187. How does `String.split("\\n")` work inside?**  
`Java DSA · Internals: split, contains, indexOf` · session 5
<details><summary>Answer</summary>

For a single plain (or escaped) character it skips the regex engine: it loops with `indexOf`, copies each piece with `substring`, drops trailing empty strings, and returns a `String[]`. O(N) time, O(N) extra space. Other patterns go through `Pattern.compile(regex).split(this)`, which is slower.

</details>

**G0188. How is `contains` implemented?**  
`Java DSA · Internals: split, contains, indexOf` · session 5
<details><summary>Answer</summary>

`indexOf(s) >= 0`.

</details>

**G0189. Worst-case cost of `indexOf(word)`?**  
`Java DSA · Internals: split, contains, indexOf` · session 5
<details><summary>Answer</summary>

O(n × m) (try every start position, compare letter by letter). With a short fixed word it behaves like O(n). JDKs speed it up with CPU intrinsics.

</details>

**G0190. Why does `"a.b".split(".")` return an empty array?**  
`Java DSA · Internals: split, contains, indexOf` · session 5
<details><summary>Answer</summary>

The argument is a regex and `.` matches any character, so every piece is empty and trailing empties are removed. Use `split("\\.")`.

</details>

**G0191. Is `substring` O(1)?**  
`Java DSA · Internals: split, contains, indexOf` · session 5
<details><summary>Answer</summary>

No, not since Java 7u6. It copies the characters, so it's O(k) for length k.

</details>

**G0192. Best way to count ERROR lines in a 10 GB log?**  
`Java DSA · Internals: split, contains, indexOf` · session 5
<details><summary>Answer</summary>

Stream it line by line (`BufferedReader.readLine` or `Files.lines(...).filter(...).count()`): O(N) time, O(1) memory relative to file size. Never `split` the whole file (OutOfMemoryError).

</details>


### Day 7 internals and practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 5_

**G0193. What is stored in a stack frame?**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

The method's parameters (copies of the arguments), its local variables, an operand stack (scratch pad for the JVM's maths), and the return address in the caller.

</details>

**G0194. Name the four bytecode call instructions and when each is used.**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

`invokestatic` (static methods), `invokespecial` (constructors, private methods, `super.x()`), `invokevirtual` (normal instance methods, chosen at runtime by the object's class), `invokeinterface` (calls through an interface type).

</details>

**G0195. In which three phases does the compiler pick an overload?**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

1) exact match or widening only, 2) allow boxing/unboxing, 3) allow varargs. It stops at the first phase that finds a match, then picks the most specific method.

</details>

**G0196. What does the compiler turn `sum(1, 2, 3)` into for `sum(int... xs)`?**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

`sum(new int[]{1, 2, 3})`. And `sum()` becomes `sum(new int[0])`. So every varargs call allocates an array.

</details>

**G0197. What does `Math.abs(Integer.MIN_VALUE)` return, and why?**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

−2,147,483,648 (still negative), because +2,147,483,648 doesn't fit in an `int`. Use `Math.absExact` or `Math.floorMod` for safe indexes.

</details>

**G0198. Why is `power(a, b/2) * power(a, b/2)` a bug in fast power?**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

It calls the half problem twice, turning O(log b) back into O(b). Store it once in `half` and square it.

</details>

**G0199. (Day 7 internals and practice-set lessons) How many calls does naive recursive `fib(n)` make, and what does memoization reduce it to?**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

2·F(n+1) − 1 calls (242,785 for n = 25), growing like 1.618ⁿ. With a memo array: about 2n calls (49 for n = 25), O(n).

</details>

**G0200. (Day 7 internals and practice-set lessons) What's the default thread stack size on 64-bit Linux and how do you change it?**  
`Java DSA · Day 7` · session 5
<details><summary>Answer</summary>

1 MB; change with `-Xss` (e.g. `-Xss2m`). Deep recursion that doesn't fit throws `StackOverflowError`.

</details>


### Day 8 internals and practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 5_

**G0201. What does `new int[n]` do inside the JVM?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

Checks n ≥ 0, reserves one block (a header with the length + n × 4 bytes), zero-fills it, and returns a reference. O(n) because of the zeroing.

</details>

**G0202. (Day 8 internals and practice-set lessons) Which algorithm does `Arrays.sort(int[])` use, and is it stable?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

Dual-pivot quicksort (insertion sort for tiny ranges, run merging for nearly sorted data, heap sort fallback for bad cases). O(n log n), not stable (doesn't matter for primitives).

</details>

**G0203. Which algorithm does `Arrays.sort(Object[])` / `Collections.sort` use, and why?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

TimSort: finds sorted runs, extends short runs with binary insertion sort, merges them with galloping. O(n log n) worst, O(n) on sorted data, and **stable**, which matters for objects.

</details>

**G0204. What does `Arrays.binarySearch` return when the key is missing?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

`-(insertionPoint) - 1`. For `[1, 3, 5, 9]` and key 4 it returns −3. The −1 keeps "not found at 0" different from "found at 0".

</details>

**G0205. Why is `(a, b) -> b - a` a dangerous comparator?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

`b - a` can overflow for large values and flip the sign. Use `Integer.compare(b, a)` or `Comparator.reverseOrder()`.

</details>

**G0206. What does `println(new int[]{1,2})` print and why?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

Something like `[I@1b6d3586`: `Object.toString()` = class name (`[I` = int array) + `@` + hex identity hash. Use `Arrays.toString`.

</details>

**G0207. How does `ArrayList` grow?**  
`Java DSA · Day 8` · session 5 · also in: Java DSA · Day 44
<details><summary>Answer</summary>

When full, to old + old/2 (1.5×) via `Arrays.copyOf`. Default capacity 10. Copies add up to O(n) over n adds, so `add` is amortized O(1).

**Also answered in Java DSA · Day 44:**

Empty until the first add, then 10 slots, then old + old/2 each time it's full (10, 15, 22, 33, 49, 73, ...), copying with Arrays.copyOf.

</details>

**G0208. What's the bug in `Arrays.fill(grid, new int[4])` for a 2D array?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

Every row slot gets the **same** row array, so changing one row changes all. Create each row with its own `new int[4]`.

</details>

**G0209. How do you merge two sorted arrays in O(n + m)?**  
`Java DSA · Day 8` · session 5
<details><summary>Answer</summary>

Two indexes; repeatedly copy the smaller front element and advance that index; then copy whatever is left. Using `<=` keeps it stable.

</details>


### Day 9 internals and practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 5_

**G0210. What fields does a `String` hold in JDK 9+?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

A `private final byte[] value`, a `coder` (LATIN1 = 1 byte per char, UTF16 = 2), and a cached `hash` (+ `hashIsZero` since Java 13).

</details>

**G0211. What is the String pool physically?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

A hash table in the JVM called the StringTable, living in the normal heap since Java 7. Literals are looked up there (via `ldc`); `intern()` adds to it.

</details>

**G0212. Write the `String.hashCode()` formula.**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

h = 31·h + c for each char: s[0]·31^(n−1) + ... + s[n−1]. Computed once and cached. `"ab"` → 3105.

</details>

**G0213. Give a famous `hashCode` collision.**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

`"Aa"` and `"BB"` both hash to 2112 (and so do `"AaAa"` / `"BBBB"`).

</details>

**G0214. What does `"apple".compareTo("banana")` return exactly?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

−1: the first differing characters decide, `'a' - 'b'`. If one string is a prefix of the other, the result is the length difference (`"app".compareTo("apple")` = −2).

</details>

**G0215. How does `StringBuilder` grow, and what costs O(n)?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

Default capacity 16; when full it grows to 2·old + 2 and copies. `append` is amortized O(1); `insert(0, ..)`, `delete`, `deleteCharAt(0)` shift characters: O(n). `toString()` copies: O(n).

</details>

**G0216. What is the Turkish i bug?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

With a Turkish default locale, `"I".toLowerCase()` is the dotless `ı` and `"i".toUpperCase()` is `İ`. Use `toUpperCase(Locale.ROOT)` or `equalsIgnoreCase` for IDs and keys.

</details>

**G0217. `trim()` vs `strip()`?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

`trim()` removes chars with code ≤ 32 from both ends. `strip()` removes Unicode whitespace (`Character.isWhitespace`). Both return the same object if nothing changes.

</details>

**G0218. How do you check if B is a rotation of A?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

Same length and `(A + A).contains(B)`.

</details>

**G0219. Why can't you compare version strings like `26.1.10` and `26.1.9` with `compareTo`?**  
`Java DSA · Day 9` · session 5
<details><summary>Answer</summary>

Text comparison goes character by character, so `'1' < '9'` makes 26.1.10 look smaller. Split on `\\.` and compare each part with `Integer.parseInt`, treating missing parts as 0.

</details>


### Day 10 internals and practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 6_

**G0220. Which bytecode does `new Car()` compile to?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

`new Car` (allocate a zeroed object with header), `dup`, `invokespecial Car.<init>` (run the constructor), then store the reference.

</details>

**G0221. What is a TLAB, and why is `new` cheap?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

A Thread-Local Allocation Buffer: each thread's own chunk of heap. Allocation is a bump of a pointer, with no locking, often ~10 instructions.

</details>

**G0222. What's in an object header on 64-bit HotSpot?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

A mark word (8 bytes: identity hash, lock bits, GC age) + a class pointer (4 bytes with compressed class pointers). Total object size is rounded up to 8 bytes.

</details>

**G0223. Is the number in `Point@1b6d3586` the memory address?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

No. It's the identity hash code, generated on first request and stored in the header so it never changes when the GC moves the object.

</details>

**G0224. When does a `static {}` block run?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

Once, during class initialization (`<clinit>`), the first time the class is actively used. The JVM locks so only one thread runs it.

</details>

**G0225. How does the GC decide an object is garbage?**  
`Java DSA · Day 10` · session 6 · also in: Java DSA · Day 49
<details><summary>Answer</summary>

It marks everything reachable from GC roots (live stack frames, static fields, threads). Anything unmarked is garbage, so unreachable cycles are collected too.

**Also answered in Java DSA · Day 49:**

It is not reachable from any GC root (stack locals, static fields, JNI refs, live threads). Unreachable cycles are garbage too: Java doesn't count references.

</details>

**G0226. Why can `Objects.hash(a, b, c)` be slow in hot code?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

It's varargs (allocates an `Object[]`) and boxes primitives on every call. Hand-write `31 * h + ...` in hot paths.

</details>

**G0227. Are records deeply immutable?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

No, only shallowly: the fields can't be reassigned, but a mutable `List` inside can still change. Copy in a compact constructor with `List.copyOf`.

</details>

**G0228. Why does a `HashSet` lose an object whose `hashCode` field changed after insertion?**  
`Java DSA · Day 10` · session 6
<details><summary>Answer</summary>

It sits in the bucket for its old hash; lookups go to the new hash's bucket. Never mutate fields used in `hashCode` while the object is in a hash collection.

</details>


### Day 11 internals and practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 6_

**G0229. What is a vtable?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

A per-class table of method slots. A child copies its parent's table and replaces the slots it overrides. `invokevirtual` reads the object's class, then jumps to the slot: O(1).

</details>

**G0230. Monomorphic vs megamorphic call sites?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

Monomorphic: one receiver class seen, so the JIT inlines the method with a quick type check. Megamorphic: 3+ classes, so it falls back to a vtable/itable lookup.

</details>

**G0231. Why is `super.method()` not affected by overriding?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

It compiles to `invokespecial`, which calls exactly the parent's version without a vtable lookup.

</details>

**G0232. How does Java resolve two default methods with the same signature?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

1) a class method wins, 2) the more specific interface wins, 3) otherwise compile error: override it and pick with `A.super.m()`.

</details>

**G0233. What happens if a constructor calls an overridable method?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

The child's override runs before the child's field initializers, so it sees default values (e.g. `null`).

</details>

**G0234. How is a lambda implemented?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

The body becomes a private method; an `invokedynamic` + `LambdaMetafactory` creates a tiny class implementing the interface. Non-capturing lambdas are created once and reused.

</details>

**G0235. What's special about `List.of(...)`?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

Immutable (add/remove/set throw `UnsupportedOperationException`) and rejects `null`.

</details>

**G0236. In `Animal a = new Dog(); a.greet(other)`, what decides the overload and what decides the override?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

The overload is picked at compile time from the declared argument types; the override is picked at runtime from the object's class.

</details>

**G0237. Strategy vs Template Method?**  
`Java DSA · Day 11` · session 6
<details><summary>Answer</summary>

Strategy: pass the varying behaviour in as an object (often a lambda). Template Method: a `final` parent method fixes the steps and calls `abstract` hooks the children fill in.

</details>


### Day 12 internals and practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 6_

**G0238. Why is `ArrayList.remove(0)` O(n)?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

It shifts all remaining elements left with `System.arraycopy`. Doing it n times is O(n²); use `ArrayDeque.pollFirst()`.

</details>

**G0239. How does `LinkedList.get(i)` work?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

It walks node by node from whichever end is closer: O(n), with cache misses on every hop.

</details>

**G0240. How is `ArrayDeque` built?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

A circular array with `head` and `tail` indexes that wrap around. Both ends are O(1) amortized; no `null` elements allowed.

</details>

**G0241. How is a `PriorityQueue` stored, and what does each operation cost?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

A binary heap in an array (children of i at 2i+1 and 2i+2). `peek` O(1), `offer`/`poll` O(log n), `contains`/`remove(Object)` O(n).

</details>

**G0242. How do you keep the top k largest of n items efficiently?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

A min-heap of size k: offer each item, poll when size > k. O(n log k) time, O(k) memory.

</details>

**G0243. `nanoTime` vs `currentTimeMillis` for measuring time?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

`nanoTime` is monotonic and meant for durations. `currentTimeMillis` is the wall clock and can jump. Use JMH for real benchmarks (JIT warm-up, dead code).

</details>

**G0244. What is binary search "on the answer"?**  
`Java DSA · Day 12` · session 6 · also in: Java DSA · Day 20
<details><summary>Answer</summary>

When a yes/no condition flips once (e.g. r² ≤ n), binary search the value range instead of an array: integer square root in ~30 steps.

**Also answered in Java DSA · Day 20:**

Search the answer value with a monotonic feasibility check `ok(t)`: O(check × log range).

</details>

**G0245. Why is the sliding-window deque solution O(n) even with a `while` inside a `for`?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

Each element is added once and removed at most once, so total work is O(n): amortized analysis.

</details>

**G0246. How does the Sieve of Eratosthenes work, and its cost?**  
`Java DSA · Day 12` · session 6
<details><summary>Answer</summary>

Cross out multiples of each prime p starting at p², for p up to √N. O(N log log N) time, O(N) memory.

</details>


### Day 13 internals and practice-set lessons

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 6_

**G0247. Why are single-pass array loops so fast on real hardware?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

Arrays are contiguous, so each 64-byte cache line brings 16 ints at once and the CPU prefetches the next. The JIT also removes bounds checks and can use SIMD.

</details>

**G0248. What two traps come with `Integer.MAX_VALUE`/`MIN_VALUE` as sentinels?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

`MAX_VALUE + 1` wraps to `MIN_VALUE`, and `-MIN_VALUE` is still `MIN_VALUE`. Don't do maths on a sentinel; start from `a[0]` when you can.

</details>

**G0249. How does `Collections.rotate` work?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

`distance %= size`, then cycle-juggling (each element moved once) for random-access/small lists, or the three-reversal trick for big linked lists. O(n), O(1) extra.

</details>

**G0250. How do you find the missing number in 0..n with XOR?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

XOR all indexes 0..n and all values; pairs cancel (`x ^ x = 0`), leaving the missing number. No overflow possible.

</details>

**G0251. How does Boyer–Moore majority voting work?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

Keep a candidate and a count: same value +1, different −1, count 0 → new candidate. Then verify the candidate in a second pass. O(n), O(1).

</details>

**G0252. Explain the Dutch national flag algorithm for 0/1/2.**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

Pointers `low`, `mid`, `high`. 0 → swap with low, low++ and mid++. 1 → mid++. 2 → swap with high, high-- (don't move mid). One pass, O(1) space.

</details>

**G0253. How do you get the maximum circular subarray sum?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

max(normal Kadane, total − minimum subarray sum), except when all values are negative: then just Kadane.

</details>

**G0254. 2D prefix sum formulas?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

Build: P[i][j] = a[i][j] + P[i−1][j] + P[i][j−1] − P[i−1][j−1]. Query: P[r2][c2] − P[r1−1][c2] − P[r2][c1−1] + P[r1−1][c1−1].

</details>

**G0255. Product of array except self in O(n) without division?**  
`Java DSA · Day 13` · session 6
<details><summary>Answer</summary>

Left pass stores the product of everything before i; right pass multiplies in a running product of everything after i.

</details>


### Day 14: Two Pointers (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 6_

**G0256. What is the two-pointer technique, in one sentence?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

Two indexes moving through the data under a rule so each step throws away candidates: one O(n) pass instead of O(n²) nested loops.

</details>

**G0257. Why does pair-sum with opposite-end pointers need a sorted array?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

"Sum too small → left++" is only safe because every value further right is bigger. Without order, moving a pointer could skip the answer.

</details>

**G0258. Pair-sum loop condition: `left < right` or `left <= right`?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

`left < right`. With `<=`, the two pointers can sit on the same element and pair it with itself.

</details>

**G0259. Why `(long) a[l] + a[r]` and not `(long)(a[l] + a[r])`?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

The first casts before adding (64-bit add). The second adds in 32 bits first, overflows, then widens the already-wrong result.

</details>

**G0260. Slow/fast pointer invariant?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

`a[0..slow-1]` is the finished answer; `slow` is the next write slot; `fast` reads every element.

</details>

**G0261. Keep each value at most twice in a sorted array: the condition?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

Keep `a[fast]` if `slow < 2 || a[fast] != a[slow - 2]`. Compare with what's been kept, not what's been read.

</details>

**G0262. How is 3Sum O(n²)?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

Sort once, then for each first element run an O(n) opposite-end pair search; skip equal neighbours to avoid duplicate triplets.

</details>

**G0263. Container with most water: which wall moves and why?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

The shorter one. It limits the height; moving the taller wall only loses width and can never beat the current area.

</details>

**G0264. Count pairs with sum ≤ B in a sorted array in O(n)?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

If `a[l] + a[r] ≤ B`, add `r − l` (a[l] pairs with all of l+1..r) and `l++`; else `r--`.

</details>

**G0265. Squares of a sorted array in O(n)?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

The largest square is at one of the two ends: compare them and fill the result from the back.

</details>

**G0266. Almost-palindrome (delete at most one char) in O(n)?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

Walk in while chars match; at the first mismatch check whether s[l+1..r] or s[l..r-1] is a palindrome.

</details>

**G0267. Intersection of two sorted lists without a HashSet?**  
`Java DSA · Day 14` · session 6
<details><summary>Answer</summary>

One pointer each: equal → record and move both; otherwise move the smaller one. O(n + m), O(1) extra.

</details>


### Day 15: Sliding Window (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 7_

**G0268. Fixed-size window update rule?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

`sum += a[r]; sum -= a[r - k];`: one element in on the right, one out on the left.

</details>

**G0269. Variable-window template?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

For each right: add a[right]; while the window is invalid, remove a[left] and left++; then update the answer.

</details>

**G0270. Why is grow-and-shrink O(n) despite the inner while loop?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

`left` only moves forward, at most n times in total, so the inner loop runs at most n times over the whole run.

</details>

**G0271. Longest vs shortest window: where do you measure?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

Longest: after the shrink loop (window is valid). Shortest: inside the shrink loop, while the window is still valid.

</details>

**G0272. Why does "shrink while sum ≥ S" need positive numbers?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

With negatives, removing an element can increase the sum, so the window rule is no longer monotonic. Use prefix sums + HashMap.

</details>

**G0273. How do you count subarrays with at most K distinct?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

For each right, shrink until distinct ≤ K, then add `right − left + 1` (every start from left to right works).

</details>

**G0274. Exactly K distinct subarrays?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

`atMost(K) − atMost(K − 1)`.

</details>

**G0275. Sliding window maximum in O(n)?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

Deque of indexes with decreasing values: drop expired indexes from the front, smaller-or-equal values from the back; the front is the max.

</details>

**G0276. Why store indexes, not values, in the monotonic deque?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

So you can tell when the front has fallen out of the window (`index ≤ i − k`).

</details>

**G0277. `int[128]` vs `HashMap<Character,Integer>` for window counts?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

Same Big-O, but the array is one direct memory access with no boxing or hashing: usually several times faster.

</details>

**G0278. Longest repeating character replacement: when is a window fixable?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

When `length − maxFreq ≤ k`. maxFreq never needs to decrease, because only a higher maxFreq can produce a longer answer.

</details>

**G0279. ArrayDeque internals?**  
`Java DSA · Day 15` · session 7
<details><summary>Answer</summary>

A circular Object[] with head and tail indexes; grows when full; all end operations amortized O(1); no nulls allowed.

</details>


### Day 16: Hashing, HashMap and HashSet (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 7_

**G0280. HashMap put, step by step?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

hashCode() → spread `h ^ (h >>> 16)` → index `(n − 1) & hash` → walk the bucket comparing hash then equals → replace or append at tail → treeify if long → resize if size > threshold.

</details>

**G0281. Default HashMap capacity, load factor, first resize?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

16 buckets, 0.75, threshold 12, so the table doubles when the 13th entry is added.

</details>

**G0282. Why is HashMap capacity always a power of two?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

So the index is a fast bit-mask `(n − 1) & hash` (never negative), and a resize can split each bucket with one bit test `hash & oldCap`.

</details>

**G0283. Why does HashMap spread the hash with `h ^ (h >>> 16)`?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

Only the low bits pick the bucket; mixing in the high bits stops keys that differ only in high bits from piling into one bucket.

</details>

**G0284. When does a bucket become a tree?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

When its chain grows past 8 nodes and the table has at least 64 buckets (otherwise it resizes instead). It turns back into a list at 6 or fewer.

</details>

**G0285. What does treeification protect against?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

Hash-flooding: many keys with the same hash. A bucket lookup becomes O(log n) instead of O(n).

</details>

**G0286. Where does HashMap keep a null key?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

Hash 0, bucket 0. HashMap allows one null key; Hashtable and ConcurrentHashMap allow none.

</details>

**G0287. equals/hashCode contract?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

Equal objects must have equal hash codes; equal hash codes don't imply equal objects; use the same fields in both, and don't mutate them while the object is a key.

</details>

**G0288. (Hashing, HashMap and HashSet (note, internals and practice s) What happens if you change a key after putting it in a HashSet?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

Its hashCode changes, so lookups search the wrong bucket: contains returns false and the entry leaks.

</details>

**G0289. How is HashSet implemented?**  
`Java DSA · Day 16` · session 7 · also in: Java DSA · Day 44
<details><summary>Answer</summary>

A HashMap whose keys are the set elements and whose values are one shared dummy object (PRESENT).

**Also answered in Java DSA · Day 44:**

As a HashMap whose keys are the elements and whose values are one shared dummy object.

</details>

**G0290. `new HashMap<>(1000)`: how many entries before a resize?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

It makes 1024 buckets, threshold 768. For 1000 entries without resizing use `HashMap.newHashMap(1000)` (Java 19+).

</details>

**G0291. Subarray sum = K with negatives?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

Prefix sum + HashMap of prefix counts starting {0:1}; for each prefix p add count[p − K]. O(n).

</details>

**G0292. How does ConcurrentHashMap stay fast?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

CAS to fill empty buckets, `synchronized` on the bucket's first node only for busy buckets, lock-free reads, and shared resizing. No nulls.

</details>

**G0293. HashMap vs LinkedHashMap vs TreeMap?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

No order, O(1) avg; insertion/access order, O(1) avg (LRU cache); sorted keys, O(log n), red-black tree.

</details>

**G0294. LRU cache in a few lines of Java?**  
`Java DSA · Day 16` · session 7
<details><summary>Answer</summary>

`new LinkedHashMap<>(16, 0.75f, true)` (access order) and override `removeEldestEntry` to return `size() > capacity`.

</details>


### Day 1: Printing practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 7_

**G0295. `print` vs `println`?**  
`Java DSA · Day 1` · session 7
<details><summary>Answer</summary>

`print` stays on the same line; `println` prints, then moves to a new line.

</details>

**G0296. How do you print a double quote and a backslash inside a String?**  
`Java DSA · Day 1` · session 7
<details><summary>Answer</summary>

`\"` for a quote and `\\` for one backslash. `"C:\logs"` doesn't compile (illegal escape `\l`).

</details>

**G0297. (Printing practice set) What does `"1 + 2 = " + 1 + 2` give, and how do you fix it?**  
`Java DSA · Day 1` · session 7
<details><summary>Answer</summary>

`"1 + 2 = 12"` (left-to-right joining). Use brackets: `"1 + 2 = " + (1 + 2)`.

</details>

**G0298. `printf("%d", 25.0)`: compile error or runtime error?**  
`Java DSA · Day 1` · session 7
<details><summary>Answer</summary>

Runtime: `IllegalFormatConversionException` (`%d` needs a whole number). Use `%.2f` for doubles.

</details>

**G0299. `%-8s` and `%5d` in printf?**  
`Java DSA · Day 1` · session 7
<details><summary>Answer</summary>

Text left-aligned in 8 characters; whole number right-aligned in 5.

</details>

**G0300. Integer `7 / 0` vs `7.0 / 0`?**  
`Java DSA · Day 1` · session 7
<details><summary>Answer</summary>

`7 / 0` throws `ArithmeticException` at runtime; `7.0 / 0` prints `Infinity`.

</details>


### Day 17: Stacks and Queues (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 7_

**G0301. Which class should you use for a stack or a queue in Java?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

`Deque<T> x = new ArrayDeque<>()`: `push/pop/peek` for a stack, `offer/poll/peek` for a queue.

</details>

**G0302. Why is `java.util.Stack` legacy?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

It extends `Vector`: every method is synchronized, it exposes index methods that break LIFO, and its own docs recommend `Deque`/`ArrayDeque`.

</details>

**G0303. `poll()` vs `remove()` on an empty queue?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

`poll` returns null; `remove` throws `NoSuchElementException` (same pair: `peek`/`element`, `offer`/`add`).

</details>

**G0304. How does ArrayDeque get O(1) at both ends?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

It's a circular array with head and tail indexes that wrap around; nothing is shifted. It grows (copying) only when full.

</details>

**G0305. ArrayDeque growth and nulls?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

Starts with 17 slots, grows by old+2 while under 64, then by 50%. Nulls are not allowed (null marks an empty slot).

</details>

**G0306. `Stack` vs `ArrayDeque` print order for push 1, 2, 3?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

`Stack` prints `[1, 2, 3]` (bottom first); `ArrayDeque` prints `[3, 2, 1]` (top first).

</details>

**G0307. Queue from two stacks: complexity?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

Amortized O(1): each element is moved from `in` to `out` once, only when `out` is empty.

</details>

**G0308. Min stack in O(1)?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

Store the minimum-so-far with each pushed value (or a parallel min stack).

</details>

**G0309. What is a monotonic stack used for?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

Next/previous greater or smaller element, daily temperatures, stock span, largest rectangle in a histogram: O(n) total.

</details>

**G0310. Is PriorityQueue FIFO?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

No. It's a binary heap: `poll` returns the smallest element; offer/poll O(log n); iteration isn't sorted.

</details>

**G0311. Thread-safe queue for producer/consumer?**  
`Java DSA · Day 17` · session 7
<details><summary>Answer</summary>

A `BlockingQueue` (`ArrayBlockingQueue`, `LinkedBlockingQueue`): `put` and `take` wait instead of failing.

</details>


### Day 18: Recursion (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 8_

**G0312. The three-question recipe for recursion?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

1) Base case and its answer. 2) Build my answer from the answer of a smaller input (trust it). 3) Does every call get closer to the base case?

</details>

**G0313. Space cost of recursion?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

O(maximum depth × frame size), even with no arrays.

</details>

**G0314. Default thread stack size and rough depth limit?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

About 1 MB on 64-bit Linux/Windows (`-Xss1m`): roughly 10⁴ to 5 × 10⁴ frames, depending on frame size and JIT.

</details>

**G0315. Is StackOverflowError caught by `catch (Exception e)`?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

No. It's an `Error`, not an `Exception`.

</details>

**G0316. Does Java do tail-call optimisation?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

No. Every recursive call uses a frame; convert deep linear recursion to a loop.

</details>

**G0317. Naive Fibonacci cost and fix?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

About 2ⁿ (≈1.618ⁿ) calls; memoize or go bottom-up for O(n).

</details>

**G0318. Backtracking template?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

Choose → recurse → un-choose; save a copy of the current answer at the base case.

</details>

**G0319. Why pass indexes instead of `substring` in recursion?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

Each `substring` copies characters, turning O(n) recursion into O(n²) time and memory.

</details>

**G0320. Fixes for StackOverflowError, in order?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

Fix the base case; convert to a loop; use an explicit ArrayDeque stack; run in a thread with a bigger stack; raise -Xss.

</details>

**G0321. Work before vs after the recursive call?**  
`Java DSA · Day 18` · session 8
<details><summary>Answer</summary>

Before: happens in calling order (countdown). After: happens in reverse order (binary digits, unwinding).

</details>


### Day 19: Sorting (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 8_

**G0322. Which O(n²) sort is unstable and why?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

Selection sort: its long-distance swap can jump an element over an equal one.

</details>

**G0323. Why is insertion sort used inside Java's fast sorts?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

For tiny or nearly sorted pieces it has the lowest overhead (O(n) when nearly sorted).

</details>

**G0324. Merge sort: time, space, stable?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

O(n log n) always, O(n) extra space, stable (ties taken from the left half).

</details>

**G0325. Quicksort worst case and the three safeguards?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

O(n²) with extreme pivots; random pivot, 3-way partition for duplicates, recurse on the smaller side.

</details>

**G0326. What does `Arrays.sort(int[])` use?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

Dual-pivot quicksort with insertion sort for small parts, run merging for nearly sorted input, and a heap sort fallback (O(n log n) worst case since JDK 14).

</details>

**G0327. What do `Collections.sort` / `List.sort` / `Arrays.sort(Object[])` use?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

TimSort: stable, adaptive merge sort; O(n) on sorted input, O(n log n) worst, up to n/2 extra references.

</details>

**G0328. Why different sorts for primitives and objects?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

Objects need stability and have expensive comparisons; primitives don't need stability and in-place quicksort is faster and leaner.

</details>

**G0329. "Comparison method violates its general contract!" means?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

TimSort found an inconsistent comparator (overflowing subtraction, non-transitive, random). Fix the comparator.

</details>

**G0330. (Sorting (note, internals and practice set)) Lower bound for comparison sorting, and how to beat it?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

About n log₂ n comparisons (log₂ n!). Counting/radix sort avoid comparisons: O(n + k).

</details>

**G0331. Count inversions in O(n log n)?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

Merge sort: when taking from the right half, add `mid − i + 1`.

</details>

**G0332. Merge intervals recipe?**  
`Java DSA · Day 19` · session 8
<details><summary>Answer</summary>

Sort by start; extend the current block while `start ≤ currentEnd` using `max`; otherwise start a new block.

</details>


### Day 20: Binary Search (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 8_

**G0333. What does binary search need?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

Sorted or monotonic data and O(1) random access. O(log n) time, O(1) space.

</details>

**G0334. Safe way to compute mid?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

`lo + (hi - lo) / 2` or `(lo + hi) >>> 1`; `(lo + hi) / 2` can overflow.

</details>

**G0335. Lower-bound template?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

`lo = 0, hi = n; while (lo < hi) { mid; if (a[mid] >= x) hi = mid; else lo = mid + 1; } return lo;`

</details>

**G0336. Count of x in a sorted array?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

`upperBound(x) − lowerBound(x)`; range [L, R] is `upperBound(R) − lowerBound(L)`.

</details>

**G0337. `Arrays.binarySearch` on a missing key, and with duplicates?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

Returns `-(insertionPoint) − 1`; with duplicates it returns any matching index.

</details>

**G0338. When must mid round up?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

When the loop uses `lo = mid` (searching the last true): `mid = lo + (hi − lo + 1) / 2`, or it loops forever.

</details>

**G0339. Search a rotated sorted array?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

At each mid one half is sorted; go there if the target is within its endpoints, else go to the other half.

</details>

**G0340. Why is `Collections.binarySearch` slow on a LinkedList?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

No O(1) access by index, so every probe walks the nodes: O(n) per search.

</details>

**G0341. Bisection on reals: how do you stop?**  
`Java DSA · Day 20` · session 8
<details><summary>Answer</summary>

A fixed number of halvings (60 to 100), not `while (hi − lo > eps)`.

</details>


### Day 21: Linked Lists (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 8_

**G0342. Array vs linked list in one line each?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

Array: O(1) index, O(n) middle insert, compact and cache-friendly. Linked list: O(n) index, O(1) insert/delete at a held node, about 24 extra bytes per node.

</details>

**G0343. Iterative reverse: the four lines inside the loop?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

`next = cur.next; cur.next = prev; prev = cur; cur = next;` and return `prev`. O(n) time, O(1) space.

</details>

**G0344. Why avoid the recursive reverse on production data?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

One stack frame per node. On the box JDK 21, 20,000 nodes worked and 50,000 threw `StackOverflowError`. Java has no tail-call optimisation.

</details>

**G0345. What problem does a dummy node solve?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

The head can change (insert at front, delete the head, merge, remove-from-end). With a dummy before it, the head is "just another next"; return `dummy.next`.

</details>

**G0346. (Linked Lists (note, internals and practice set)) Slow/fast loop condition, and which middle does it return?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

`while (fast != null && fast.next != null)`; starting both at the head gives the **second** middle for even lengths.

</details>

**G0347. Floyd's cycle start: after slow and fast meet, what next?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

Put one pointer at the head; move it and slow one step at a time; they meet at the loop's entrance (because a = kL − b).

</details>

**G0348. Remove the n-th from the end in one pass?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

Both pointers at a dummy; move fast n steps; move both until `fast.next == null`; then `slow.next = slow.next.next`.

</details>

**G0349. Merge two sorted lists: time, extra space, and the stability detail?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

O(n + m) time, O(1) extra space (re-link with dummy + tail). Use `<=` so ties keep the first list first.

</details>

**G0350. Remove all nodes equal to v: what's the classic bug?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

Moving `prev` forward right after a deletion. Then two matches in a row leave the second one. Only move `prev` when you keep the node.

</details>

**G0351. Doubly linked insert between a and b: how many links change?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

Four: `n.prev = a; n.next = b; a.next = n; b.prev = n;` (set the new node's own links first). Removal changes two.

</details>

**G0352. How do you print a circular linked list?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

`do { print(p); p = p.next; } while (p != start);`. `while (p != null)` never ends.

</details>

**G0353. `java.util.LinkedList` internals in one line?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

Doubly linked, `first`/`last`/`size`, no sentinels; ends O(1); `get(i)` walks from the nearer end (O(n)); allows null; implements List and Deque.

</details>

**G0354. Why is `for (i...) list.get(i)` on a LinkedList O(n²), and the fix?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

Every `get(i)` walks up to n/2 nodes again. Use for-each / an iterator (O(n)), or check `instanceof RandomAccess`.

</details>

**G0355. Which LinkedList operations are O(1) through a `ListIterator`?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

`next`, `previous`, `remove`, `add`, `set`: the iterator already stands at the node. `list.listIterator(i)` itself costs O(i).

</details>

**G0356. Why can `list.remove(x)` inside a for-each "work" in a test?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

If x was the second-to-last element, `hasNext()` becomes false and the loop ends without the `modCount` check, silently skipping the last element. Use `removeIf` or `it.remove()`.

</details>

**G0357. LRU cache in O(1): which two structures and why does the node store its key?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

HashMap key → node, plus a doubly linked list in recency order with sentinels. When evicting `tail.prev`, you need its key to remove it from the map.

</details>

**G0358. Add two numbers stored least-significant-first: loop condition?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

`while (a != null || b != null || carry != 0)`. The carry check creates the extra digit in 99 + 1 = 100.

</details>

**G0359. Josephus with a circular list: how do you avoid walking k steps when k is 10⁹?**  
`Java DSA · Day 21` · session 8
<details><summary>Answer</summary>

With `left` nodes in the ring, walk `(k − 1) % left` steps; full laps change nothing.

</details>


### Day 22: Binary Trees (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 9_

**G0360. How many edges does a tree with n nodes have, and why?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

n − 1: every node except the root has exactly one edge up to its parent.

</details>

**G0361. Preorder, inorder, postorder: the order of N, L, R?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

Pre = N L R (visit on the way down), in = L N R (between the sides), post = L R N (on the way up).

</details>

**G0362. Which traversal do you use to delete or free a tree, or to compute folder sizes?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

Postorder: children are finished before their parent.

</details>

**G0363. Iterative inorder in one line?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

"Slide left pushing every node, pop and visit, then go to the right child", while `cur != null || !stack.isEmpty()`.

</details>

**G0364. Why take `int size = q.size()` before the loop in level-order BFS?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

It freezes how many nodes belong to the current level before their children are added to the same queue.

</details>

**G0365. Why can't you `offer(null)` into an `ArrayDeque`?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

`ArrayDeque` uses `null` to mean "empty cell", so `offer(null)` throws `NullPointerException`. Check children before adding them.

</details>

**G0366. Height and diameter in one pass?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

`height(n) = 1 + max(l, r)`; at each node update `best = max(best, l + r)` (edges). O(n). Calling `height` separately from every node is O(n²) on a chain.

</details>

**G0367. Min depth: why is `1 + min(left, right)` wrong?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

A missing child returns 0, so a node with only one child looks like a leaf. Only real leaves count; BFS that stops at the first leaf is simplest.

</details>

**G0368. Right side view: what's the classic wrong answer?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

Always walking right. A left child is visible when nothing is to its right on that level; take the last node of each BFS level.

</details>

**G0369. When must you avoid recursion on trees?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

When the tree can be deep (skewed, chains, parsed input). Use your own `ArrayDeque` stack or BFS; the default stack overflows after roughly 10⁴ to 5 × 10⁴ frames.

</details>

**G0370. How do you get postorder results (subtree sums) without recursion?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

Record a BFS order, then process it in reverse: every child comes before its parent, so `total[parent] += total[child]` works.

</details>

**G0371. Level-order input with `-1` for null: what is never written?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

The children of a missing node. Once a slot is `-1`, that node has no slots of its own; trailing `-1`s can be dropped.

</details>

**G0372. Symmetric tree check?**  
`Java DSA · Day 22` · session 9
<details><summary>Answer</summary>

`mirrorOf(a, b)`: both null → true; one null or values differ → false; else `mirrorOf(a.left, b.right) && mirrorOf(a.right, b.left)`.

</details>


### Day 23: Binary Search Trees and TreeMap (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 9_

**G0373. State the BST property precisely.**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

For every node, all keys in its left subtree are smaller and all keys in its right subtree are bigger (not just its direct children).

</details>

**G0374. What does an inorder walk of a BST give?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

The keys in sorted order.

</details>

**G0375. Cost of search/insert/delete in a BST, and the worst case?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

O(h). Balanced h ≈ log₂ n; sorted inserts make a chain with h = n (measured: 50,000 sorted inserts took about 2.1 s and the recursive version threw `StackOverflowError`; `TreeMap` took 15 ms).

</details>

**G0376. The three delete cases?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

Leaf: remove. One child: the child takes its place. Two children: copy the in-order successor (leftmost of the right subtree), then delete the successor.

</details>

**G0377. Why does delete return a node?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

So the caller can re-link: `node.left = delete(node.left, x)`. The removed node's replacement (a child or null) flows back up, and the root can change.

</details>

**G0378. How do you validate a BST, and what's the trap?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

Pass a `(lo, hi)` window down, or check that inorder is strictly increasing. Checking only parent–child pairs misses a deep node on the wrong side of an ancestor. Use `long` bounds so `Integer.MAX_VALUE` works.

</details>

**G0379. Floor(x) walk in plain words?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

Key ≤ x: remember it and go right (maybe a bigger one fits). Key > x: go left. The last remembered key is the floor.

</details>

**G0380. LCA in a BST?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

From the root: both keys smaller → left, both bigger → right, otherwise this node. O(h), O(1) space.

</details>

**G0381. K-th smallest in O(h) instead of O(h + k)?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

Store subtree sizes. With `L = size(left)`: k = L + 1 → this node; k ≤ L → go left; else go right with k − L − 1.

</details>

**G0382. What is a `TreeMap` inside?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

A red-black tree: nodes with key, value, left, right, parent and a colour. The colour rules keep the height ≤ 2·log₂(n+1), so get/put/remove/floorKey are O(log n).

</details>

**G0383. Does `TreeMap` use `equals` and `hashCode`?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

No. It only uses `compareTo` / the `Comparator`; `compare == 0` means "same key". A case-insensitive `TreeSet` keeps only one of "bob" and "BOB".

</details>

**G0384. What does `floorKey` return when nothing qualifies, and what's the trap?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

`null`. Assigning it to an `int` throws `NullPointerException` on unboxing.

</details>

**G0385. Is `headMap(k)` a copy? Is k included?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

A live view, O(1) to create; changes go both ways. `headMap(k)` excludes k, `tailMap(k)` includes it. `view.size()` is O(k).

</details>

**G0386. How is `TreeSet` built?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

A `TreeMap<E, Object>` where every value is a dummy `PRESENT` object.

</details>

**G0387. Booking API: detect an overlap for [s, e) with a `TreeMap<start, end>`?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

Check only `floorEntry(s)` (clash if its end > s) and `ceilingEntry(s)` (clash if its start < e). O(log n).

</details>

**G0388. HashMap vs TreeMap in one line each?**  
`Java DSA · Day 23` · session 9
<details><summary>Answer</summary>

HashMap: O(1) average, no order, `hashCode`/`equals`, one null key allowed. TreeMap: O(log n), sorted, floor/ceiling/range views, `compareTo`, no null keys.

</details>


### Day 24: Heaps and PriorityQueue (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 9_

**G0389. The two rules of a binary min-heap?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Shape: a complete binary tree (levels full, the last one filled from the left). Order: every parent ≤ its children, so the minimum is at the root.

</details>

**G0390. Index formulas for a 0-based heap array?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Children of i: `2i + 1` and `2i + 2`. Parent of i: `(i − 1) / 2`. Indexes `n/2` and above are leaves.

</details>

**G0391. How does `offer` work inside?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Write the element at index `size`, then siftUp: while its parent is bigger, pull the parent down and move up. O(log n).

</details>

**G0392. How does `poll` work inside?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Save the root, move the last element to the root, then siftDown towards the **smaller** child until it is ≤ both children. O(log n).

</details>

**G0393. Why is heapify O(n)?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

It sifts down from the last parent to the root; half the nodes are leaves, a quarter move at most 1 level, an eighth at most 2... The sum is about n. Measured: about 2 comparisons per element against about 18 for one-by-one offers on 10⁶ worst-case items.

</details>

**G0394. Which `PriorityQueue` operations are O(n)?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

`remove(Object)` and `contains` (linear search), iteration and `toString`. `new PriorityQueue<>(collection)` is O(n) too, but that's fast: it heapifies.

</details>

**G0395. Is `System.out.println(pq)` sorted?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

No, it prints the internal array (heap order). Only repeated `poll` gives sorted order.

</details>

**G0396. Top-K largest: which heap and what size?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

A **min**-heap of size k; when it grows to k + 1, poll the smallest. The root is the k-th largest. O(n log k) time, O(k) space.

</details>

**G0397. Merge k sorted lists?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Heap of the k fronts `{value, list, index}`; poll the smallest, output it, push the next element of the same list. O(N log k).

</details>

**G0398. Running median?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Max-heap `low` for the smaller half, min-heap `high` for the bigger half, `low` holds at most one extra. Median = `low.peek()` or the average of both tops.

</details>

**G0399. Why not `(a, b) -> b - a` for a max-heap?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Subtraction overflows (e.g. with `Integer.MIN_VALUE`), which breaks the order silently. Use `Collections.reverseOrder()` or `Integer.compare(b, a)`.

</details>

**G0400. Is a `PriorityQueue` stable for equal priorities?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

No. Add a tie-breaker such as a creation time or a sequence number.

</details>

**G0401. Default capacity and growth of `PriorityQueue`?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

11 slots. Grows by old + 2 while under 64 slots (about double), then by 50%. Pass an initial capacity if you know the size.

</details>

**G0402. (Heaps and PriorityQueue (note, internals and practice set)) What happens if you change an element's priority while it's in the heap?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

The heap silently becomes wrong. Remove, update, re-add; or use lazy deletion.

</details>

**G0403. Heap vs `TreeMap` for a scheduler?**  
`Java DSA · Day 24` · session 9
<details><summary>Answer</summary>

Heap: O(1) peek, O(log n) add/poll, compact array, O(n) arbitrary removal. `TreeMap`: O(log n) for everything including arbitrary removal, both ends and floor/ceiling, about 40 bytes per entry.

</details>


### Day 25: Graphs (note, internals and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 10_

**G0404. Adjacency list vs adjacency matrix: memory and edge check?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

List: O(V + E) memory, edge check O(degree). Matrix: O(V²) memory, edge check O(1). Real graphs are sparse, so default to the list.

</details>

**G0405. Time of BFS/DFS with an adjacency list?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

O(V + E): every vertex is processed once and every edge examined once per direction.

</details>

**G0406. Why does BFS give shortest paths in unweighted graphs?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

The FIFO queue processes vertices in order of distance, so the first discovery of a vertex is along a shortest path.

</details>

**G0407. When must you mark a vertex as visited in BFS?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

When you **offer** it to the queue. Marking on poll lets the same vertex be queued many times (O(E) queue entries).

</details>

**G0408. How do you rebuild the shortest path after BFS?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Store `parent[v] = u` on discovery, walk back from the target to the source, then reverse.

</details>

**G0409. How do you count connected components?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Loop over every vertex; each unvisited one starts a new BFS/DFS and adds one to the count. O(V + E) in total.

</details>

**G0410. Undirected cycle check?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

During BFS/DFS, a visited neighbour that isn't the vertex you came from means a cycle (assuming no repeated edges). Alternative: a component with k vertices and ≥ k edges.

</details>

**G0411. Directed cycle check?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Three colours: white, grey (on the current path), black (done). An edge to a grey vertex is a cycle. "Already visited" alone is not enough.

</details>

**G0412. What is multi-source BFS?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Put all sources in the queue at distance 0 before starting; one pass gives each vertex its distance to the nearest source (rotting oranges, malware spread).

</details>

**G0413. Grid BFS essentials?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Direction arrays `DR = {-1,1,0,0}`, `DC = {0,0,-1,1}`; check bounds before reading the cell; mark cells when queued.

</details>

**G0414. How do you check if a graph is bipartite?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

BFS colouring: neighbours get the opposite colour; a neighbour with the same colour means an odd cycle, so not bipartite.

</details>

**G0415. Why avoid recursive DFS on real graphs?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Depth = path length. On the box a recursive DFS down a 10,000-vertex chain threw `StackOverflowError` with the default stack. Use an own stack or BFS.

</details>

**G0416. What is a CSR (compact) adjacency list?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Prefix sums of degrees in `start[]` plus one `int[] to` with all neighbours: u's neighbours are `to[start[u] .. start[u+1]−1]`. No objects, cache-friendly.

</details>

**G0417. "Friends of friends" in graph terms?**  
`Java DSA · Day 25` · session 10
<details><summary>Answer</summary>

Vertices at BFS distance exactly 2; count how many distance-1 vertices lead to each to rank by mutual friends.

</details>


### Day 26: Topological Sort (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 10_

**G0418. What is a topological order, and when does one exist?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

A list of all vertices where every edge u → v has u before v. It exists exactly when the directed graph has no cycle (a DAG).

</details>

**G0419. Kahn's algorithm in four steps?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

Count in-degrees; queue every vertex with in-degree 0; pop one, output it, decrement its neighbours' in-degrees; queue any that reach 0. O(V + E).

</details>

**G0420. How does Kahn's algorithm detect a cycle?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

If it outputs fewer than V vertices, the rest are on a cycle or wait for one.

</details>

**G0421. DFS topological sort?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

Record each vertex when its DFS call finishes, then reverse the list. An edge to a grey vertex means a cycle.

</details>

**G0422. How do you get the dictionary-smallest topological order?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

Kahn's algorithm with a `PriorityQueue` instead of a FIFO queue. O((V + E) log V).

</details>

**G0423. Minimum number of semesters / parallel stages?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

Run Kahn's algorithm in rounds (size snapshot); the number of rounds = the number of vertices on the longest chain.

</details>

**G0424. Earliest finish of a pipeline with durations?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

In topological order: `start[v] = max(start[u] + dur[u])` over prerequisites u; answer = max of `start[v] + dur[v]`. The chain that achieves it is the critical path.

</details>

**G0425. When is the topological order unique?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

When Kahn's ready queue never holds more than one vertex (equivalently, consecutive vertices in the order are joined by edges).

</details>

**G0426. Count paths from s to t in a DAG?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

`ways[s] = 1`, then in topological order `ways[v] += ways[u]` for each edge u → v. Start Kahn from all sources so every vertex is processed.

</details>

**G0427. Alien dictionary: where do the letter rules come from?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

From each pair of neighbouring words: the first differing position gives "letter a before letter b". A word followed by its own proper prefix is invalid.

</details>

**G0428. Safe states (every run ends at a final state)?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

Reverse the edges and run Kahn's algorithm from the out-degree-0 states; a state becomes safe when all its outgoing transitions lead to safe states.

</details>

**G0429. Longest path: hard or easy?**  
`Java DSA · Day 26` · session 10
<details><summary>Answer</summary>

NP-hard on general graphs, but O(V + E) on a DAG with DP in topological order.

</details>


### Day 27: Weighted Shortest Paths (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 10_

**G0430. What does "relax an edge u → v with weight w" mean?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

If `dist[u] + w < dist[v]`, set `dist[v] = dist[u] + w` (and `parent[v] = u`).

</details>

**G0431. Dijkstra in one sentence?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

Repeatedly pop the unfinished vertex with the smallest distance from a min-heap and relax its edges; with weights ≥ 0, a vertex is final when popped.

</details>

**G0432. Why lazy deletion in Java?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

`PriorityQueue` has no decrease-key and `remove(Object)` is O(n). So push a new entry on each improvement and skip entries with `d > dist[u]` when popped.

</details>

**G0433. Dijkstra's time with a binary heap?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

O((V + E) log V). The heap holds at most E entries, and log E ≤ 2 log V.

</details>

**G0434. Why does Dijkstra fail with negative edges?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

It assumes a popped vertex is final, but a later negative edge could reach it more cheaply. Use Bellman–Ford, or the DAG method if there are no cycles.

</details>

**G0435. 0-1 BFS?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

For weights 0 and 1: an `ArrayDeque`, with 0-edges added with `addFirst` and 1-edges with `addLast`. O(V + E).

</details>

**G0436. Bellman–Ford: how many rounds, and how do you detect a negative cycle?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

V − 1 rounds over all edges (a shortest path has at most V − 1 edges). If a V-th pass still improves something, a negative cycle is reachable.

</details>

**G0437. Cheapest path with at most K edges?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

Bellman–Ford for exactly K rounds, each reading from a copy of the previous round's array.

</details>

**G0438. Shortest path in a DAG with negative weights?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

Relax the edges in topological order. O(V + E).

</details>

**G0439. Counting shortest paths?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

With `ways[]` beside `dist[]`: on a strictly better distance replace (`ways[v] = ways[u]`), on an equal distance add. Needs weights ≥ 1 for a safe pop order.

</details>

**G0440. Is edge (u, v, w) on some shortest s–t path?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

Yes iff `ds[u] + w + dt[v] == ds[t]` (either direction for undirected), with Dijkstra from s and from t.

</details>

**G0441. Why `INF = Long.MAX_VALUE / 4` and `Long.compare`?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

`MAX_VALUE + w` wraps to a negative number, and `(int) (a - b)` on longs can flip the sign. Both silently break the ordering.

</details>

**G0442. Minimum-effort path (cost = worst step)?**  
`Java DSA · Day 27` · session 10
<details><summary>Answer</summary>

Dijkstra with `newCost = max(cost, step)`. It works because extending a route never lowers its cost.

</details>


### Day 28: Dynamic Programming from Zero (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 10_

**G0443. What two properties make DP useful?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

Optimal substructure (the answer is built from sub-answers) and overlapping subproblems (the same sub-answers are needed many times).

</details>

**G0444. The 5-step recipe?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

State in words → transition from the last choice → base cases → order of filling → which state is the answer. Time = states × work per state.

</details>

**G0445. Memoisation vs tabulation?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

Top-down recursion + cache (only needed states, but recursion depth) vs a bottom-up loop (no stack, easy space savings, usually faster).

</details>

**G0446. How many calls does naive fib(40) make? Memoised?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

331,160,281 vs 79 (measured on JDK 21).

</details>

**G0447. Climbing stairs (1 or 2): base case and transition?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

`dp[0] = 1`, `dp[i] = dp[i−1] + dp[i−2]`. Two variables are enough.

</details>

**G0448. House robber transition?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

`dp[i] = max(dp[i−1], dp[i−2] + a[i])` (skip or take). On a ring: solve without the first and without the last.

</details>

**G0449. Coin change (fewest coins)?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

`dp[0] = 0`, `dp[x] = 1 + min(dp[x − c])` over coins c ≤ x; INF = `Integer.MAX_VALUE / 2`. Greedy fails for {1, 3, 4} and amount 6.

</details>

**G0450. Counting combinations vs ordered sequences of coins?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

Coins in the outer loop → combinations. Amount in the outer loop → ordered sequences.

</details>

**G0451. Kadane's state and transition?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

Best sum ending at i: `end = max(a[i], end + a[i])`; answer = max over i. Start from `a[0]`, not 0.

</details>

**G0452. LIS with the "ends at i" state?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

`dp[i] = 1 + max(dp[j])` for j < i with `a[j] < a[i]`; answer = max of all dp. O(n²).

</details>

**G0453. Word break state?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

`ok[i]` = the first i characters split into words; `ok[0] = true`; `ok[i]` if some `ok[j]` and `s[j..i)` is a word.

</details>

**G0454. Decode ways transition?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

`dp[i] += dp[i−1]` if the last digit is 1..9; `dp[i] += dp[i−2]` if the last two digits are 10..26.

</details>

**G0455. Why not recurse inside `HashMap.computeIfAbsent`?**  
`Java DSA · Day 28` · session 10
<details><summary>Answer</summary>

Since JDK 9 it throws `ConcurrentModificationException` when the function modifies the map.

</details>


### Day 29: 2D Dynamic Programming (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 11_

**G0456. Grid path count (right/down) with blocked cells?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

`dp[r][c] = dp[r−1][c] + dp[r][c−1]`, blocked = 0, start = 1. One row of memory is enough.

</details>

**G0457. 0/1 knapsack recurrence?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

`dp[i][c] = max(dp[i−1][c], dp[i−1][c − w] + v)` when w ≤ c. O(n · W).

</details>

**G0458. 1D knapsack: which direction for the capacity loop?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

Downwards for 0/1 (each item once). Upwards gives the unbounded knapsack (items reused).

</details>

**G0459. Why is knapsack O(n · W) called pseudo-polynomial?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

W is a number, not an input size; it can be exponential in its number of digits.

</details>

**G0460. Subset sum / equal partition?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

Boolean knapsack: `can[0] = true`, `can[s] |= can[s − x]` with s downwards. Equal split needs an even total and `can[total / 2]`.

</details>

**G0461. Target sum with + and − signs?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

Count subsets with sum `(total + target) / 2` (0 if the parity is wrong or |target| > total).

</details>

**G0462. LCS recurrence?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

Match: `dp[i−1][j−1] + 1`; otherwise `max(dp[i−1][j], dp[i][j−1])`. Base row and column are 0.

</details>

**G0463. How do you print a diff from the LCS table?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

Walk back from (n, m): match → diagonal ("  "), left → added ("+ "), up → removed ("- "); reverse at the end.

</details>

**G0464. Edit distance recurrence and base cases?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

`dp[i][0] = i`, `dp[0][j] = j`; match → diagonal; else `1 + min(replace, delete, insert)`.

</details>

**G0465. Longest common substring vs subsequence?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

Substring: a mismatch resets to 0 and the answer is the maximum cell. Subsequence: `max(up, left)` and the answer is the corner.

</details>

**G0466. Longest palindromic subsequence?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

Interval DP: equal ends → `dp[i+1][j−1] + 2`, else `max(dp[i+1][j], dp[i][j−1])`; loop i down, j up.

</details>

**G0467. Memory of an n × m `int` table, and the fix?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

4 · n · m bytes (20,000² ≈ 1.6 GB). Two rows give O(m) for the value only (measured 2–3× faster too).

</details>

**G0468. What is `new int[3][]` in Java?**  
`Java DSA · Day 29` · session 11
<details><summary>Answer</summary>

An array of 3 null row references (a jagged array). Each row is created separately.

</details>


### Day 30: Greedy Algorithms (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 11_

**G0469. What makes a greedy algorithm correct?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

The greedy-choice property (some optimal answer starts with the greedy choice) plus optimal substructure. Prove it with an exchange or "stays ahead" argument.

</details>

**G0470. Exchange argument in one sentence?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

Take any optimal answer and swap its first choice for the greedy one; show it stays valid and no worse.

</details>

**G0471. Most non-overlapping intervals: sort by what?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

By end. Take each interval that starts at or after the last taken end. Fewest removals = n − kept.

</details>

**G0472. Merge intervals: sort by what, and the key line?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

By start; if `cur.start <= last.end`, set `last.end = max(last.end, cur.end)`; else start a new interval.

</details>

**G0473. Fewest points that stab all closed intervals?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

Sort by end; when an interval starts after the last point, put a new point at its end.

</details>

**G0474. Jump game II in O(n)?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

Track `curEnd` and `farthest`; at `i == curEnd`, hop and set `curEnd = farthest`.

</details>

**G0475. Gas station trick?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

If the tank goes negative after i, restart the candidate at i + 1; the answer exists iff total gas ≥ total cost.

</details>

**G0476. Fractional vs 0/1 knapsack?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

Fractional: greedy by value/weight is optimal. 0/1: greedy can fail (160 vs 220), so use DP.

</details>

**G0477. Huffman / cheapest merging?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

Repeatedly merge the two smallest with a min-heap; the total cost is the sum of the merge sums.

</details>

**G0478. Shortest job first minimises what?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

The total (and average) waiting time on one worker.

</details>

**G0479. Task scheduler with cooldown n?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

`max(t, (maxCnt − 1) · (n + 1) + numMax)`.

</details>

**G0480. How do you check a greedy rule quickly?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

Compare it with brute force on many small random inputs ("earliest start" failed 14% of the time, measured).

</details>

**G0481. Java's sorting algorithms?**  
`Java DSA · Day 30` · session 11
<details><summary>Answer</summary>

Dual-pivot quicksort for primitives (not stable); TimSort for objects (stable). `Integer[]` was about 4.5× slower than `int[]` for 10⁶ values.

</details>


### Day 31: Backtracking (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 11_

**G0482. (Backtracking (note and practice set)) The three moves of backtracking, and the fourth that makes it fast?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Choose, explore (recurse), unchoose (undo exactly the change). Plus pruning: stop as soon as the partial answer can't work.

</details>

**G0483. How many subsets, permutations and k-combinations of n items?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

2ⁿ, n!, C(n, k).

</details>

**G0484. Why `new ArrayList<>(path)` at the leaf?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

`path` is one object that keeps changing; without a copy every stored result is the same (finally empty) list.

</details>

**G0485. `List<Integer>.remove(x)` pitfall?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

An `int` argument calls `remove(int index)`. Undo with `remove(size() − 1)`, or remove a value with `remove(Integer.valueOf(x))`.

</details>

**G0486. Combinations instead of orderings?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Loop from a `start` index and recurse with i + 1 (or i, to allow reuse).

</details>

**G0487. Unique subsets / combinations when values repeat?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Sort; skip `a[i]` when `i > start && a[i] == a[i−1]`.

</details>

**G0488. Unique permutations when values repeat?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Sort; skip `a[i]` when `a[i] == a[i−1] && !used[i−1]`.

</details>

**G0489. Prune a sorted candidate list in combination sum?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

`break` once `c[i] > remain` (measured: 93,115 → 20,953 calls, same answers).

</details>

**G0490. N-Queens O(1) attack check?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Arrays for columns, `r + c` diagonals and `r − c + n − 1` diagonals (or three bitmasks).

</details>

**G0491. Generate balanced parentheses?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Add `(` while open < n; add `)` while close < open. Every leaf is valid.

</details>

**G0492. Word search: why restore the cell?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

"Used" means "on the current path"; other paths may need the cell.

</details>

**G0493. Partition into k equal sums: the three prunings?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Largest items first; skip a worker with the same load as the previous one; stop after failing on an empty worker.

</details>

**G0494. Backtracking or DP?**  
`Java DSA · Day 31` · session 11
<details><summary>Answer</summary>

Listing all solutions or no repeated subproblems → backtracking. Counting/optimising with repeated subproblems → DP.

</details>


### Day 32: Tries (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 11_

**G0495. What is a trie, and what does one lookup cost?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

A tree with one edge per character, where words with a shared prefix share nodes. Insert, search and startsWith cost O(L) for a word of length L, whatever the number of words.

</details>

**G0496. Why does search need an `end` flag?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

A path can exist without being a word: after inserting `order`, the path `ord` exists. Search returns `end[node]`; startsWith only needs the node to exist.

</details>

**G0497. How do you answer "how many words start with p"?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

Store `pass[node]` = words passing through it, increase it along every insert path, and read it at p's node (0 if p falls off).

</details>

**G0498. Why can 0 mean "no child" in an array trie?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

Node 0 is the root, and the root is never anyone's child.

</details>

**G0499. How big should the node arrays be?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

At most total input length + 1 nodes. Sum the lengths first. Each `int[26]` row is about 120 bytes with its header.

</details>

**G0500. Autocomplete: how do you get the 3 smallest words with a prefix?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

Walk to the prefix node, DFS children a→z, check the word end before the children, stop at 3.

</details>

**G0501. Replace a word by its shortest root?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

Walk the word through the trie of roots and stop at the first word end.

</details>

**G0502. Wildcard `.` search?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

A letter follows one edge; `.` tries every existing child (backtracking). At the end, check `end[node]`.

</details>

**G0503. Safe delete from a counted trie?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

First check the word is stored (`cnt > 0`), then decrease `pass` along the path and `cnt` at the end.

</details>

**G0504. Map Sum with overwrites?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

Keep the old value in a `HashMap` and add `new − old` to every node on the path.

</details>

**G0505. Maximum XOR pair?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

Binary trie, bit 30 down to 0. For each number, go to the opposite bit when it exists. O(31 · n).

</details>

**G0506. Why use a flat `int[]` for a binary trie?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

`int[N][2]` makes millions of tiny array objects. Flat with children at 2v and 2v + 1 was 0.21 s vs 0.70 s for 2 × 10⁵ numbers (measured).

</details>

**G0507. Count distinct substrings with a trie?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

Insert every suffix; every created node is a new substring. O(n²) nodes, fine for n ≤ 1,000.

</details>

**G0508. Word Search II: why a trie?**  
`Java DSA · Day 32` · session 11
<details><summary>Answer</summary>

One grid walk serves all words at once and stops as soon as no word continues; clear a word's marker when found so it's reported once.

</details>


### Day 33: Union-Find and Kruskal (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 12_

**G0509. What does Union-Find do?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Keeps disjoint groups. `find(x)` returns x's root (leader); `union(a, b)` merges two groups. Both near O(1) amortised.

</details>

**G0510. The two optimisations and what each gives?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Union by size/rank: depth ≤ log₂ n. Path compression: flattens walked paths. Together O(α(n)) amortised, α ≤ 4 in practice.

</details>

**G0511. How bad is the naive version (measured)?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

10⁵ random unions + finds: 2,578 parent steps per find, trees 10,206 deep, 3.5 s. With both tricks: 0.79 steps per find.

</details>

**G0512. How does DSU detect a cycle in an undirected graph?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

An edge whose ends already have the same root closes a cycle: `union` returns `false`.

</details>

**G0513. How do you count connected components with DSU?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Start at n and subtract one for every successful union.

</details>

**G0514. Why write `find` iteratively?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

A recursive `find` on a 100,000-node chain threw `StackOverflowError` (measured).

</details>

**G0515. Kruskal's algorithm?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Sort edges by weight; take each edge that joins two different groups; stop at n − 1 edges. O(E log E).

</details>

**G0516. Why is Kruskal's greedy choice correct?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Cut property: the lightest edge crossing any cut belongs to some MST.

</details>

**G0517. How do you make Kruskal's sort fast?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Pack `weight << 20 | index` into a `long[]` and sort primitives: 3–4× faster than `int[][]` with a comparator (measured).

</details>

**G0518. Kruskal or Prim for a complete graph of 2,000 points?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Prim with plain arrays: O(n²), no edge list. Kruskal would build and sort about 2 million edges.

</details>

**G0519. Can DSU delete an edge?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

No. Offline: reverse time so deletions become unions. Undo in LIFO order: rollback DSU without path compression.

</details>

**G0520. Accounts merge with DSU?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Records are elements; map each email to the first record that had it and union; group emails by root.

</details>

**G0521. Most stones removed (LC 947)?**  
`Java DSA · Day 33` · session 12
<details><summary>Answer</summary>

Union each stone's row with its column (columns offset); answer = n − number of groups among used ids.

</details>


### Day 34: Segment Trees and Fenwick Trees (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 12_

**G0522. When do you need a Fenwick or segment tree instead of prefix sums?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

When the array changes between range queries. Prefix sums need O(n) per update; the trees need O(log n) for both.

</details>

**G0523. What does `i & -i` give, and why?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

The lowest set bit of i. `-i` = `~i + 1` flips every bit above it. In a Fenwick tree it is the length of the block `tree[i]` covers.

</details>

**G0524. Fenwick `add` and `prefix` loops?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

`for (; i <= n; i += i & -i) t[i] += d;` and `for (; i > 0; i -= i & -i) s += t[i];`, 1-based.

</details>

**G0525. Range add, point query with one Fenwick tree?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

`add(l, d)`, `add(r + 1, -d)`; the value at i is `prefix(i)` (plus the starting value).

</details>

**G0526. Why can't a Fenwick tree do range minimum?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

A range needs `prefix(r) − prefix(l − 1)`; minimums can't be subtracted.

</details>

**G0527. Segment tree query cases?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

No overlap → neutral element. Fully inside → stored value. Partial → combine both children. O(log n) nodes.

</details>

**G0528. How big is a segment tree?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

Up to 4n slots recursive (node k, children 2k and 2k + 1); exactly 2n bottom-up (leaves at n..2n−1).

</details>

**G0529. Measured speed for 10⁶ updates and range sums?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

Fenwick 85 ms, iterative segment tree about 140 ms, recursive about 440 ms. Naive was 892 ms already at 10⁵.

</details>

**G0530. What is lazy propagation?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

For range updates: a fully covered node takes the update and remembers it as pending; it's pushed to the children only when they are visited.

</details>

**G0531. How do you count inversions with a Fenwick tree?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

Compress values; left to right, add `i − prefix(rank)` (earlier greater values), then `add(rank, 1)`.

</details>

**G0532. k-th smallest in a dynamic multiset?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

Fenwick of counts over values, then binary descent with power-of-two steps: skip a block while its count is < k.

</details>

**G0533. Node for "max subarray sum in a range"?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

Total, best prefix, best suffix, best inside; merge with `best = max(L.best, R.best, L.suf + R.pre)`, left to right.

</details>

**G0534. Fastest way to read millions of integers in Java?**  
`Java DSA · Day 34` · session 12
<details><summary>Answer</summary>

Fill your own `byte[]` buffer from `System.in` and parse digits: 30–35 ms for 2 × 10⁶ integers vs 209–232 ms `BufferedReader` vs 780–956 ms `Scanner` (measured).

</details>


### Day 35: Bit Manipulation (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 12_

**G0535. Set, clear, toggle and check bit i?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

`x | (1 << i)`, `x & ~(1 << i)`, `x ^ (1 << i)`, `(x >> i) & 1`.

</details>

**G0536. What do `x & -x` and `x & (x − 1)` do?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

The first keeps only the lowest set bit; the second removes it.

</details>

**G0537. Power-of-two test?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

`n > 0 && (n & (n − 1)) == 0`.

</details>

**G0538. One number appears once, the rest twice?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

XOR everything: pairs cancel. O(n), O(1) memory.

</details>

**G0539. Two numbers appear once, the rest twice?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

XOR all = x ^ y; take its lowest set bit; split the numbers by that bit and XOR each group.

</details>

**G0540. One number appears once, the rest three times?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

Count each of the 32 bits; positions with count % 3 ≠ 0 form the answer (bit 31 included).

</details>

**G0541. Total Hamming distance over all pairs?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

Per bit: ones × zeros; sum over bits. O(32 · n).

</details>

**G0542. Why is `1 << 32` equal to 1?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

`int` shift distances are taken mod 32 (mod 64 for `long`). Use `1L << k` for k ≥ 31.

</details>

**G0543. How fast is `Integer.bitCount`?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

One `popcnt` instruction: 49–65 ms for 10⁸ ints vs 1.3–1.6 s for loops (measured).

</details>

**G0544. `BitSet` vs `boolean[]` for 10⁸ flags?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

About 12 MB vs 100 MB; the `BitSet` sieve was also a bit faster (measured).

</details>

**G0545. Iterate all submasks of m?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

`for (s = m; s > 0; s = (s − 1) & m)`, then handle 0. Over all masks of n bits: O(3ⁿ).

</details>

**G0546. Bitmask DP: when and how big?**  
`Java DSA · Day 35` · session 12
<details><summary>Answer</summary>

State = set of used items for n ≤ about 20: TSP O(2ⁿ · n²), assignment O(2ⁿ · n) with the worker = `bitCount(mask)`.

</details>


### Day 36: String Algorithms (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 12_

**G0547. What is the worst case of `String.indexOf`, and why doesn't the JDK use KMP?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

O(n·m). Real patterns are short and real text rarely repeats, so a first-char scan plus CPU vector compares is faster in practice. Measured: 1.1 s on 1 MB of `a`s vs about 0.02 s for KMP, but `indexOf` wins on random text.

</details>

**G0548. Define the prefix function `pi[i]`.**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

The length of the longest proper prefix of `p[0..i]` that is also a suffix of it (the longest border). `pi[0] = 0`.

</details>

**G0549. Prefix function of `ababaca`?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

`0 0 1 2 3 0 1`.

</details>

**G0550. In KMP, what do you do after a full match?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

`k = pi[k − 1]`, not `k = 0`, so overlapping matches ("aa" in "aaa" → 0, 1) aren't missed.

</details>

**G0551. Why is KMP linear despite the inner `while`?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

k rises by at most 1 per text char; every fall back lowers it. Total fall backs ≤ total rises ≤ n: amortised O(n + m).

</details>

**G0552. What does `z[i]` store?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

The length of the longest substring starting at i that equals a prefix of the string.

</details>

**G0553. How do you search with the Z-function?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

Compute Z of `pattern + sep + text` (sep in neither string); every position with `z[i] == m` is a match.

</details>

**G0554. Rolling hash: how do you slide the window one step?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

`h = ((h − out · B^(m−1)) · B + in) mod M`, adding M before the final `% M` so it stays non-negative. O(1).

</details>

**G0555. Rabin–Karp: what happens on equal hashes?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

Confirm with a character compare (`regionMatches`). Collisions then cost time, never correctness.

</details>

**G0556. Hash of substring `s[l..r−1]` from prefix hashes?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

`(h[r] − h[l] · p[r − l]) mod M` (made non-negative). O(1) after O(n) setup.

</details>

**G0557. Smallest period of a string and the repetition test?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

`p = n − pi[n − 1]`; s is a whole repetition of its first p chars iff `n % p == 0` (and p < n for "two or more").

</details>

**G0558. Two different strings with the same `String.hashCode()`?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

`"Aa"` and `"BB"` (both 2112). Base 31 is fixed, so collisions are easy: never treat equal hashes as equal values.

</details>

**G0559. `regionMatches` vs `substring().equals()`?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

Same answer, but `regionMatches` compares in place; `substring` copies m chars into a new `String` first.

</details>

**G0560. How do you find the longest substring that appears twice?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

Binary search on the length L; for each L, hash all windows into a set and look for a repeat (confirm chars). O(n log n) expected.

</details>

**G0561. Which string algorithm suits a streamed input?**  
`Java DSA · Day 36` · session 12
<details><summary>Answer</summary>

KMP: the only state between characters is k, so chunks can be fed one by one (matches can span chunk boundaries).

</details>


### Mock Interview 1 and the Patterns Cheat Sheet

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 13_

**G0562. Reverse an int's digits without `long`: how do you detect overflow?**  
`Java DSA · Mock Interview 1 and the Patterns Cheat Sheet` · session 13
<details><summary>Answer</summary>

Before `rev = rev * 10 + d`, check `rev > MAX/10 || (rev == MAX/10 && d > 7)` and the mirror `rev < MIN/10 || (rev == MIN/10 && d < −8)`.

</details>

**G0563. Longest substring without repeats: why `left = Math.max(left, last[c])`?**  
`Java DSA · Mock Interview 1 and the Patterns Cheat Sheet` · session 13
<details><summary>Answer</summary>

The old copy of c may already be left of the window ("abba"); without `max`, `left` jumps backwards and the answer is too big.

</details>

**G0564. Rotated sorted array search: what's the key test?**  
`Java DSA · Mock Interview 1 and the Patterns Cheat Sheet` · session 13
<details><summary>Answer</summary>

One half around mid is always sorted (`a[lo] <= a[mid]` → left half). Check if the target is inside that half's range; else go to the other half. O(log n).

</details>

**G0565. Top k frequent with a heap: which word goes on top of the size-k min-heap?**  
`Java DSA · Mock Interview 1 and the Patterns Cheat Sheet` · session 13
<details><summary>Answer</summary>

The worst kept word: fewest occurrences, and on ties the later word alphabetically. Pop worst-first, then reverse.

</details>

**G0566. Multi-source BFS: when do you mark a cell visited?**  
`Java DSA · Mock Interview 1 and the Patterns Cheat Sheet` · session 13
<details><summary>Answer</summary>

When you push it, not when you poll it, or the same cell is queued many times.

</details>

**G0567. Constraint n ≤ 20 suggests what?**  
`Java DSA · Mock Interview 1 and the Patterns Cheat Sheet` · session 13
<details><summary>Answer</summary>

Exponential search is fine: backtracking or bitmask DP (O(2ⁿ · n)).

</details>

**G0568. Constraint n ≤ 10⁵ to 10⁶ suggests what?**  
`Java DSA · Mock Interview 1 and the Patterns Cheat Sheet` · session 13
<details><summary>Answer</summary>

O(n log n) or O(n): sort, heap, binary search, two pointers, sliding window, hashing.

</details>


### Day 37: Advanced Graphs (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 13_

**G0569. Floyd–Warshall recurrence and loop order?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

`d[i][j] = min(d[i][j], d[i][k] + d[k][j])` with **k as the outer loop**, then i, then j. O(V³) time, O(V²) space.

</details>

**G0570. Why must k be the outer loop in Floyd–Warshall?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Stage k means "stops allowed among the first k vertices". Every pair must finish stage k before stage k + 1 reads it. With k inside, measured 50 to 64% of cells came out wrong.

</details>

**G0571. How does Floyd–Warshall detect a negative cycle?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

After the run, some `d[i][i] < 0`. A negative self-loop counts too, so keep the minimum when loading edges onto `d[u][u]`.

</details>

**G0572. Why clamp at `-INF` when negative cycles are possible?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Around a negative cycle the values keep falling and can grow exponentially in size until they overflow. `Math.max(-INF, sum)` keeps them bounded.

</details>

**G0573. How do you rebuild a Floyd–Warshall path?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Keep `nxt[i][j]` = first hop. Direct edge: `nxt[u][v] = v`. When going through k improves i → j, set `nxt[i][j] = nxt[i][k]`. Walk `at = nxt[at][j]`.

</details>

**G0574. (Advanced Graphs (note and practice set)) What is transitive closure and how do you compute it for n ≤ 300?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

"Can i reach j at all?" for every pair. Floyd–Warshall on booleans: `reach[i][j] |= reach[i][k] && reach[k][j]`. O(n³), or n³/64 with `long` bitsets.

</details>

**G0575. Define `tin[u]` and `low[u]`.**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

`tin` = DFS discovery time. `low` = the smallest `tin` reachable from u's DFS subtree using tree edges down and at most one back edge.

</details>

**G0576. Bridge test vs cut-point test?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Tree edge p–v is a bridge if `low[v] > tin[p]`. Non-root p is a cut point if some child has `low[v] >= tin[p]`. Root: cut point only with 2+ DFS children.

</details>

**G0577. Why skip the parent **edge id** and not the parent vertex when finding bridges?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

With two parallel cables between u and v, the second one is a real back edge. Skipping the vertex would ignore it and wrongly report a bridge.

</details>

**G0578. How many groups appear when vertex u fails?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

`C − 1 + pieces[u]`, where pieces counts DFS children with `low[v] >= tin[u]`, plus 1 for the part above u if u isn't a root. An isolated vertex gives C − 1.

</details>

**G0579. Kosaraju's two passes?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Pass 1: DFS on G, record vertices by finish time. Pass 2: on the reversed graph, start DFS from the latest-finished unassigned vertex; each tree is one SCC. SCC ids come out in topological order of the condensation.

</details>

**G0580. Fewest edges to make a directed graph strongly connected?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

0 if it has one SCC; otherwise `max(sources, sinks)` of the condensation DAG.

</details>

**G0581. Who can reach every vertex in a directed graph?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Exactly the members of the single SCC with no incoming edge in the condensation. If two or more SCCs have no incoming edge, nobody can.

</details>

**G0582. How does 2-SAT use SCCs?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Each clause `a OR b` becomes `¬a → b` and `¬b → a`. Unsatisfiable iff x and ¬x share an SCC. Otherwise set x true when comp[x] comes later in topological order (bigger Kosaraju id) than comp[¬x].

</details>

**G0583. How do you avoid `StackOverflowError` in DFS on 10⁵ vertices?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Iterative DFS with your own stack and a per-vertex "next edge" pointer, or run the recursive DFS on `new Thread(null, task, "main", 1 << 28)` with a big stack.

</details>

**G0584. (Advanced Graphs (note and practice set)) What is CSR adjacency and why use it?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

Two arrays: `start[u]..start[u+1]` index into `to[]`. Built with a degree count and prefix sums. Uses 3 to 4 times less memory than `List<List<Integer>>` and no boxing.

</details>

**G0585. Why is `StreamTokenizer` safe for integers in CP?**  
`Java DSA · Day 37` · session 13
<details><summary>Answer</summary>

It reads each number as a `double`, exact for integers up to 2⁵³, so `(int) in.nval` is fine for int-sized inputs. It's several times faster than `Scanner`.

</details>


### Day 38: Monotonic Stack and Deque (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 13_

**G0586. What is a monotonic stack?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

A stack whose values always go one way from bottom to top. Falling → finds next/previous greater. Rising → finds next/previous smaller.

</details>

**G0587. The pop-while line for next greater element?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

`while (!st.isEmpty() && a[st.peek()] < a[i]) ans[st.pop()] = a[i]; st.push(i);`

</details>

**G0588. Why is a monotonic stack O(n) despite the nested while loop?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

Each index is pushed once and popped at most once, so all the pops together cost at most n (amortized O(1) per step).

</details>

**G0589. Next element vs previous element: where does each answer come from?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

Next: the new item that **causes** the pop. Previous: the item left on top **after** popping.

</details>

**G0590. Why store indexes rather than values on the stack?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

You can still read the value, and you also get distances (days to wait, spans, widths) and can tell when an index has left a window.

</details>

**G0591. How do you handle a circular array in next greater element?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

Loop i from 0 to 2n − 1 with `a[i % n]`, and push only during the first lap.

</details>

**G0592. Stock span formula?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

Pop while the top's price ≤ today's; span = i − top index, or i + 1 if the stack is empty.

</details>

**G0593. Largest rectangle in a histogram: width when bar j is popped by i?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

`i − left − 1`, where left is the index under j on the stack (or −1). Area = h[j] × width, in `long`. A height-0 sentinel at i = n flushes the stack.

</details>

**G0594. How do you turn "maximal rectangle of free cells" into histograms?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

For each row, `h[c] = free ? h[c] + 1 : 0`, then run largest rectangle on h. O(rows × cols).

</details>

**G0595. Sliding window maximum steps per element?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

Expire the front if `front <= i − k`; pop from the back while `a[back] <= a[i]`; push i; once i ≥ k − 1 the front is the window max. O(n) total.

</details>

**G0596. Why can a smaller, older value be dropped from the max-deque forever?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

The newer, bigger value stays in every future window at least as long, so the older one can never be the maximum again.

</details>

**G0597. Sum of subarray minimums: how are ties handled?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

left = distance to the previous **strictly** smaller, right = distance to the next smaller **or equal** (strict on one side, non-strict on the other), so each subarray is counted once. Sum `a[i] × left × right`.

</details>

**G0598. Remove k digits for the smallest number: idea?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

Increasing stack of digits; pop while k > 0 and top > new digit; drop leftover k from the end; strip leading zeros; empty means "0".

</details>

**G0599. Why prefer `ArrayDeque` over `java.util.Stack`?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

`Stack` extends `Vector`: synchronized on every call, allows index access, and iterates bottom to top. `ArrayDeque` is an unsynchronized circular array, faster, and iterates top to bottom.

</details>

**G0600. How does `ArrayDeque` give O(1) at both ends?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

A circular array with a head index: `addFirst` steps head back (wrapping), `addLast` writes after the tail. It grows by doubling (then 50%) when full, amortized O(1). It rejects `null`.

</details>

**G0601. Measured cost of `ArrayDeque<Integer>` vs an `int[]` stack for 10⁷ pushes and pops?**  
`Java DSA · Day 38` · session 13
<details><summary>Answer</summary>

About 376 ms vs 47 ms: boxing creates an `Integer` per value outside −128..127.

</details>


### Day 39: Intervals and Sweep Line (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 14_

**G0602. Overlap test for half-open intervals [s, e)?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

`a.s < b.e && b.s < a.e`. For closed intervals use `<=`.

</details>

**G0603. Merge intervals algorithm?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Sort by start; for each interval, if it starts at or before the last block's end, set `last.e = max(last.e, cur.e)`; otherwise start a new block. O(n log n).

</details>

**G0604. Why `Math.max` when extending a merged block?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

The next interval may sit entirely inside the current one ([1, 10] then [2, 3]); the end must stay 10.

</details>

**G0605. Insert interval into a sorted non-overlapping list?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Three phases: copy those ending before the new start, absorb all that overlap (min start, max end), copy the rest. O(n), no sort.

</details>

**G0606. Two ways to compute minimum meeting rooms?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

A min-heap of end times (reuse the room that frees first), or sort starts and ends separately and sweep. Both O(n log n); the sweep was 2.5× faster on 10⁶ meetings (no boxing).

</details>

**G0607. Tie rule in a meeting-room sweep with half-open meetings?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Process ends before starts at the same time, so back-to-back meetings share a room.

</details>

**G0608. How do you pack a sweep event into one `long`?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

`time * 2 + type` with end = 0 and start = 1. Sorting the `long[]` orders by time with ends first, no comparator or objects.

</details>

**G0609. Difference array update and read?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Update [l, r] by v: `diff[l] += v; diff[r + 1] -= v` (size n + 1). Read everything with one prefix sum. O(1) per update, offline only.

</details>

**G0610. Difference array for half-open trips [from, to)?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

`diff[from] += p; diff[to] -= p`. The passengers leave at `to` before new ones get in.

</details>

**G0611. What if coordinates go up to 10⁹?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Use a `TreeMap<time, change>` of events (equal times add up via `merge`) or coordinate compression.

</details>

**G0612. Online booking check with a `TreeMap<start, end>`?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Reject if `floorEntry(s)` ends after s or `ceilingEntry(s)` starts before e. O(log n) per booking.

</details>

**G0613. Max non-overlapping intervals: sort by what?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

By **end** time, then keep each interval that starts at or after the last kept end. Sorting by start is the classic wrong answer.

</details>

**G0614. Why never sort with `(a, b) -> a[0] - b[0]`?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

The subtraction overflows for far-apart values (2·10⁹ − (−2·10⁹) wraps negative) and the sort silently misorders or throws "Comparison method violates its general contract!". Use `Integer.compare` or `Comparator.comparingInt`.

</details>

**G0615. Is `Arrays.sort` stable?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

For objects yes (TimSort, O(n log n), O(n) extra). For primitives it uses Dual-Pivot Quicksort, not stable, which doesn't matter for plain numbers.

</details>

**G0616. How do you find free time common to everyone?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Put all busy intervals together, sort by start, track the furthest end; every start strictly greater than that end leaves a gap.

</details>

**G0617. Length covered by at least k intervals with coordinates to 10⁹?**  
`Java DSA · Day 39` · session 14
<details><summary>Answer</summary>

Sort 2n events; between consecutive positions the depth is constant; add `pos − prev` if depth ≥ k, **before** applying the event at pos.

</details>


### Day 40: Advanced DP Patterns (note and practice set)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 14_

**G0618. What is `tails[k]` in the O(n log n) LIS?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

The smallest possible last value of an increasing subsequence of length k + 1. It stays sorted.

</details>

**G0619. LIS update for each x?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Find the first tail ≥ x (lower bound) and replace it with x; if there is none, append. The final length is the answer.

</details>

**G0620. Is `tails` the LIS itself?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

No. For `[3, 4, 1]` it ends as `[1, 4]`, which isn't a subsequence. Store tail indexes and a parent per element to rebuild a real one.

</details>

**G0621. Longest non-decreasing subsequence: what changes?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Use upper bound (first tail > x) instead of lower bound.

</details>

**G0622. Russian doll envelopes trick?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Sort by width ascending and height **descending** for equal widths, then LIS on heights. The tie-break stops equal widths from nesting.

</details>

**G0623. Measured O(n²) vs O(n log n) LIS at n = 10⁵?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

13.8 s vs 19 ms.

</details>

**G0624. Interval DP: state, transition, fill order?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

`dp[i][j]` for a range; try every split k: `dp[i][k] + dp[k+1][j] + cost(i, k, j)`; fill by increasing length (or i descending, j ascending). Usually O(n³).

</details>

**G0625. Why choose the LAST balloon in burst balloons?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

If k is burst last in (i, j), its neighbours are then i and j, so the two sides are independent: `dp[i][j] = max(dp[i][k] + dp[k][j] + v[i]·v[k]·v[j])`.

</details>

**G0626. Cutting a stick: how do you keep the table small when L = 10⁹?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Work on sorted cut indexes with 0 and L added as walls: `dp[i][j]` over (m + 2)² index pairs, cost `c[j] − c[i]` per cut.

</details>

**G0627. Merging adjacent files vs merging any two files?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Adjacent only: interval DP with prefix sums, O(n³). Any two: greedy min-heap (Huffman), O(n log n).

</details>

**G0628. When is bitmask DP feasible?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

n ≤ about 20: 2²⁰ ≈ 10⁶ states × n transitions ≈ 2·10⁷. n = 30 would need 4 GB.

</details>

**G0629. Elevator rides state?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

For each set of people, the best pair (rides, weight in the last ride), compared rides first, then lighter last ride. O(2ⁿ · n).

</details>

**G0630. Assignment by bitmask DP: why no slot index in the state?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Slots are filled in order, so the next slot is `Integer.bitCount(mask)`.

</details>

**G0631. Total cost of enumerating all submasks of all masks?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

O(3ⁿ): each item is outside the mask, in the mask only, or in both mask and submask. Loop: `for (s = mask; s > 0; s = (s − 1) & mask)`.

</details>

**G0632. Tree DP without recursion?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Record a visit order with parents using an explicit stack, then process it in reverse (children before parents). If `parent[i] < i`, a loop from n down to 2 already works.

</details>

**G0633. House Robber III / office party states?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

`take[v] = val[v] + Σ skip[child]`, `skip[v] = Σ max(take[child], skip[child])`. Answer `max(take[root], skip[root])`.

</details>

**G0634. Rerooting formula for sum of distances?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

`ans[v] = ans[parent] − size[v] + (n − size[v])`, after a bottom-up pass for sizes and the root's answer.

</details>

**G0635. What does `Arrays.binarySearch` return?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

Some index of the key if present (not necessarily the first copy), otherwise `−(insertion point) − 1`.

</details>

**G0636. Why pack a DP state into a `long` key instead of a `String`?**  
`Java DSA · Day 40` · session 14
<details><summary>Answer</summary>

`(long) r << 32 | c` needs no string building per lookup; `r + "," + c` allocates on every call. An array is better still when states are dense.

</details>


### Mock Interview 3

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 14_

**G0637. Reverse a linked list in blocks of k: why a dummy node?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

The first block then has a "previous node" like every other block, so the head needs no special case.

</details>

**G0638. Top k frequent with a heap: which heap and which order?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

A min-heap of size k ordered worst-first (fewest occurrences, then the larger code on ties). Pop worst-first, then reverse for the output.

</details>

**G0639. Rotting oranges / infection spread: why one BFS with all sources?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

All infected cells start in the queue at minute 0; layers count minutes. Separate BFS runs would be O((r·c)²).

</details>

**G0640. Smallest-first topological order?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

Kahn's algorithm with a `PriorityQueue` instead of a queue. Sorting a normal topological order afterwards is wrong.

</details>

**G0641. Cheapest flight with at most k stops: why not plain Dijkstra?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

The cheapest path might use too many flights. Run Bellman–Ford for k + 1 rounds, each relaxing from a snapshot of the previous round.

</details>

**G0642. Decode ways recurrence?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

`ways(i) = (last digit ≠ 0 ? ways(i−1) : 0) + (last two digits in 10..26 ? ways(i−2) : 0)`, kept in two variables.

</details>

**G0643. Sum over all subarrays of (max − min) in O(n)?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

Σ max − Σ min, each by monotonic-stack contribution `a[j] × (j − left) × (i − j)` with ties strict on one side.

</details>

**G0644. My Calendar II (no triple booking) for q ≤ 1000?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

Keep accepted bookings and their pairwise overlaps (double-booked stretches). Reject if the new request overlaps any double stretch; otherwise add its overlaps with bookings to the double list.

</details>

**G0645. Fewest insertions to make a string a palindrome?**  
`Java DSA · Mock Interview 3` · session 14
<details><summary>Answer</summary>

Interval DP: equal ends → `dp[i+1][j−1]`, else `1 + min(dp[i+1][j], dp[i][j−1])`. Equals n − longest palindromic subsequence.

</details>


### Sharpening: Days 2, 3, 6 runnable internals

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 15_

**G0646. Why does `(long) Math.pow(9, 17)` give the wrong answer even though 9¹⁷ fits in a long?**  
`Java DSA · Sharpening: Days 2, 3, 6 runnable internals` · session 15
<details><summary>Answer</summary>

A double has only 53 bits of precision, so whole numbers above 2⁵³ (about 9 × 10¹⁵) can be rounded. `Math.pow(9, 17)` is off by 1. Use fast exponentiation with longs (or `BigInteger.pow`) for exact powers.

</details>

**G0647. Why is `(long) Math.floor(x + 0.5)` not a correct `Math.round`?**  
`Java DSA · Sharpening: Days 2, 3, 6 runnable internals` · session 15
<details><summary>Answer</summary>

`0.49999999999999994 + 0.5` rounds to exactly 1.0, giving 1 instead of 0, and above 2⁵² adding 0.5 itself rounds. The real `Math.round` works on the double's bits.

</details>

**G0648. Inside a for-each over an `ArrayList`, which removals throw `ConcurrentModificationException` and which don't?**  
`Java DSA · Sharpening: Days 2, 3, 6 runnable internals` · session 15
<details><summary>Answer</summary>

Removing the second-to-last element ends the loop quietly (cursor == size, so `hasNext()` is false). Removing any other element, including the last, throws on the next `next()`. Use `Iterator.remove()` or `removeIf`.

</details>

**G0649. How does a simple `parseInt` detect overflow without tricks?**  
`Java DSA · Sharpening: Days 2, 3, 6 runnable internals` · session 15
<details><summary>Answer</summary>

Accumulate in a `long` and stop once the value passes 2,147,483,648, then check the signed result fits in `int`. (The JDK instead accumulates negatively so it never needs a long.)

</details>

**G0650. (Sharpening: Days 2, 3, 6 runnable internals) `byte b = 10; b += 300;`: what is b, and why does it compile?**  
`Java DSA · Sharpening: Days 2, 3, 6 runnable internals` · session 15
<details><summary>Answer</summary>

54. Compound assignment hides a cast: `b = (byte)(b + 300)` = `(byte) 310` = 310 − 256.

</details>


### Day 41: math for interviews

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 15_

**G0651. Why write `lcm = a / gcd(a, b) * b` and not `a * b / gcd(a, b)`?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

`a * b` can overflow before the division. Dividing first keeps the intermediate value no bigger than the answer.

</details>

**G0652. Why is Euclid's gcd fast?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

Every two steps the larger number at least halves, so it takes O(log min(a, b)) steps.

</details>

**G0653. In the Sieve of Eratosthenes, why start crossing out at p·p, and why stop when p·p > n?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

Smaller multiples k·p with k < p were already crossed out by the prime factors of k. Any composite ≤ n has a prime factor ≤ √n.

</details>

**G0654. What does a smallest-prime-factor (SPF) sieve give you?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

spf[x] for every x ≤ n, so you can factorise any x ≤ n in O(log x) by dividing by spf[x] again and again.

</details>

**G0655. What is `-7 % 3` in Java, and how do you get the "clock" answer?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

−1 (the sign follows the dividend). `Math.floorMod(-7, 3)` gives 2.

</details>

**G0656. How do you compute a / b modulo a prime p?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

a · b^(p−2) mod p (Fermat's little theorem), valid when b is not a multiple of p.

</details>

**G0657. When does the Fermat inverse fail, and what do you use then?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

When the modulus is not prime (or b shares a factor with it). Use extended Euclid; an inverse exists only if gcd(b, m) = 1.

</details>

**G0658. How do you build all inverse factorials up to n in O(n)?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

invFact[n] = fact[n]^(p−2) once, then walk down: invFact[i−1] = invFact[i] · i mod p.

</details>

**G0659. Count the numbers in 1..30 divisible by 2, 3 or 5 with inclusion–exclusion.**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

15 + 10 + 6 − 5 − 3 − 2 + 1 = 22.

</details>

**G0660. How many trailing zeros does 100! have, and why count 5s instead of 2s?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

24 (100/5 + 100/25). Each zero needs a 2 and a 5, and there are always more 2s than 5s.

</details>

**G0661. Why compute Legendre's sum by dividing n again and again instead of looping over powers of p?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

The powers pⁱ overflow near 10¹⁸; repeated `n /= p` never does.

</details>


### Day 41 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 15_

**G0662. Fibonacci number 10¹⁸ mod 10⁹ + 7: which method?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

Fast doubling (F(2k) = F(k)(2F(k+1) − F(k)), F(2k+1) = F(k)² + F(k+1)²) or 2×2 matrix power: O(log n).

</details>

**G0663. N-th magical number (divisible by a or b): which method?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

Binary search on the answer x, counting x/a + x/b − x/lcm(a, b).

</details>

**G0664. Primes in a window [L, R] with R up to 10¹² and R − L ≤ 10⁶?**  
`Java DSA · Day 41` · session 15
<details><summary>Answer</summary>

Segmented sieve: sieve primes up to √R, then cross out their multiples inside the window, starting at max(p·p, first multiple ≥ L).

</details>


### Mock Interview 4

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 15_

**G0665. a^b mod 1337 where b is a 2000-digit string: what is the loop?**  
`Java DSA · Mock Interview 4` · session 15
<details><summary>Answer</summary>

For each digit d: result = result^10 · a^d (mod 1337). Do not parse b as a number.

</details>

**G0666. Pairs with (a[i] + a[j]) divisible by k, with negative values: what goes wrong with `%`?**  
`Java DSA · Mock Interview 4` · session 15
<details><summary>Answer</summary>

`-1 % 5` is −1, so its partner residue is never found. Use `Math.floorMod`, and look for (k − r) mod k among earlier values.

</details>

**G0667. Subarrays with sum divisible by k: what must the residue map start with?**  
`Java DSA · Mock Interview 4` · session 15
<details><summary>Answer</summary>

{0: 1}, so that subarrays starting at index 0 are counted.

</details>

**G0668. Largest group of numbers linked by a common factor > 1: why union primes instead of comparing pairs?**  
`Java DSA · Mock Interview 4` · session 15
<details><summary>Answer</summary>

Pairwise gcd is O(n²). Factorising each number with an SPF sieve and unioning its primes is almost linear.

</details>

**G0669. Trailing zeros of n! in base 12?**  
`Java DSA · Mock Interview 4` · session 15
<details><summary>Answer</summary>

12 = 2²·3, so the answer is min(v₂(n!) / 2, v₃(n!)). For n = 100: min(97 / 2, 48) = 48.

</details>

**G0670. Why must ugly-number pointers use separate `if`s, not `else if`?**  
`Java DSA · Mock Interview 4` · session 15
<details><summary>Answer</summary>

When two products tie (6 = 2·3 = 3·2), both pointers must move, or 6 appears twice.

</details>


### Day 42: exceptions

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 15_

**G0671. Which exceptions are checked?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

Every subclass of `Exception` that is not a subclass of `RuntimeException`. `RuntimeException` and `Error` (and their children) are unchecked.

</details>

**G0672. `try { return 1; } finally { return 2; }`: what is returned?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

2. A return (or throw) in finally replaces whatever the try or catch was doing, including a pending exception.

</details>

**G0673. `int x = 10; try { return x; } finally { x = 20; }`: what is returned?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

10. The return value is evaluated and saved before finally runs; only a mutable object's contents could still change.

</details>

**G0674. When does finally NOT run?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

When the JVM stops (`System.exit`, a crash, kill -9) or the thread never leaves the try (an infinite loop or deadlock).

</details>

**G0675. In try-with-resources, in what order are resources closed, and when?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

In reverse order of opening, right after the try body and before any catch or finally of that statement.

</details>

**G0676. The body throws B and close() throws C in try-with-resources. What does the caller see?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

B, with C in `B.getSuppressed()`. If the body succeeded, C itself is thrown.

</details>

**G0677. What happens with `try (Res r = null) { ... }`?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

The body runs and close() is simply skipped; there is no NullPointerException.

</details>

**G0678. Why must a custom exception have a `(String message, Throwable cause)` constructor?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

So translations can keep the original exception as the cause; otherwise its stack trace is lost.

</details>

**G0679. Is entering a try block expensive?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

No. It is only an entry in the method's exception table. Creating an exception is the costly part (fillInStackTrace is O(stack depth)).

</details>

**G0680. Why is finally's code repeated in the bytecode?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

javac copies the finally body into every exit path: the normal end, after each catch, and an "any" handler that rethrows.

</details>

**G0681. What does `Integer.MIN_VALUE / -1` do?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

Returns `Integer.MIN_VALUE` (it wraps). Only integer division by zero throws `ArithmeticException`.

</details>

**G0682. Can an overriding method declare a broader checked exception?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

No. It may declare the same, narrower, fewer or no checked exceptions; unchecked ones are always allowed.

</details>

**G0683. Why do production logs sometimes show an NPE with no stack trace?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

HotSpot's OmitStackTraceInFastThrow reuses a preallocated exception after many throws from one place. Find the first occurrence or run with -XX:-OmitStackTraceInFastThrow.

</details>

**G0684. What must you do when catching InterruptedException?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

Restore the flag with `Thread.currentThread().interrupt()` (or rethrow), so code further up knows the thread was asked to stop.

</details>


### Day 42 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 15_

**G0685. An exception thrown at level 3 is caught at level 2. Does level 1's finally block run?**  
`Java DSA · Day 42` · session 15
<details><summary>Answer</summary>

Yes. After the catch, level 2 and then level 1 return normally, and finally runs on a normal exit too.

</details>


### Day 43: generics

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 16_

**G0686. Why is `List<Integer>` not a `List<Number>`?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

Generics are invariant. Otherwise you could add a Double through the `List<Number>` reference into a list of Integers.

</details>

**G0687. What does PECS stand for, and what is the classic example?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

Producer Extends, Consumer Super. `Collections.copy(List<? super T> dest, List<? extends T> src)`.

</details>

**G0688. What can you add to a `List<? extends Number>`?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

Nothing except `null`; it might really be a `List<Double>`. You can read Numbers from it.

</details>

**G0689. What can you read from a `List<? super Integer>`?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

Only `Object`. You can add Integers to it.

</details>

**G0690. What is type erasure?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

javac checks generic types, then replaces T by its first bound (or Object) and inserts casts; at run time `List<String>` and `List<Integer>` are the same class.

</details>

**G0691. Name four things erasure forbids.**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

`new T()`, `new T[n]` (and `new List<String>[n]`), `instanceof List<String>`, overloads with the same erasure; also static T fields, primitives as type arguments, and generic exception classes.

</details>

**G0692. What is a bridge method?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

A synthetic method javac adds so overriding survives erasure, e.g. `compareTo(Object)` that casts and calls `compareTo(Name)`.

</details>

**G0693. Why does `Collections.max` use `<T extends Comparable<? super T>>`?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

So classes that inherit compareTo from a parent qualify, e.g. java.sql.Timestamp, which is `Comparable<Date>`.

</details>

**G0694. Arrays vs generics when you store the wrong type?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

Arrays are covariant and throw ArrayStoreException at run time; generics are invariant and reject it at compile time.

</details>

**G0695. Where does a heap-polluted `List<String>` actually fail?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

At a later read, in the hidden checkcast, far from the bad write. `Collections.checkedList` makes it fail at the write.

</details>

**G0696. How do Jackson or Gson know the element type of `List<User>`?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

Generic types in declarations survive as signature metadata; a super type token (an anonymous subclass of `TypeReference<List<User>>`) records the full type.

</details>

**G0697. `list.remove(1)` on a `List<Integer>` removes what?**  
`Java DSA · Day 43` · session 16
<details><summary>Answer</summary>

The element at index 1 (`remove(int)` wins over boxing). Use `remove(Integer.valueOf(1))` to remove the value 1.

</details>


### Day 44: the Collections Framework

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 16_

**G0698. How does HashMap pick a bucket?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

hash = h ^ (h >>> 16) with h = key.hashCode(); index = hash & (capacity − 1). Capacity is always a power of two; a null key goes to bucket 0.

</details>

**G0699. When does a HashMap resize, and what are the defaults?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

When size exceeds capacity × load factor: 16 × 0.75 = 12, so the 13th entry doubles it to 32 (threshold 24), and so on. The table is created on the first put.

</details>

**G0700. When does a HashMap bucket become a tree?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

When its list reaches 8 entries and the table has at least 64 buckets (otherwise it resizes); it turns back into a list at 6.

</details>

**G0701. What breaks if you override equals but not hashCode?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

Equal objects land in different buckets, so `contains` fails and sets hold duplicates.

</details>

**G0702. What happens to a HashMap entry whose key is mutated after insertion?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

It stays in the bucket of the old hash, so get/contains/remove can't find it, yet it still counts in size(): a leak.

</details>

**G0703. Why can a TreeSet have fewer elements than a HashSet given the same input?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

TreeSet decides duplicates by compareTo/compare, HashSet by equals. BigDecimal 1.0 vs 1.00, or a case-insensitive comparator, give 0 for unequal objects.

</details>

**G0704. How does a fail-fast iterator detect modification?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

It saves modCount when created and checks it in every next(); a structural change made other than through the iterator throws ConcurrentModificationException.

</details>

**G0705. Why doesn't removing the second-to-last element in a for-each throw CME?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

After the removal cursor == size, so hasNext() (which doesn't check modCount) returns false and the loop ends, silently skipping the last element.

</details>

**G0706. What does `Arrays.asList(arr)` return?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

A fixed-size list view backed by the array: set writes through, add/remove throw UnsupportedOperationException; with an int[] it's a List<int[]> of size 1.

</details>

**G0707. `Collections.unmodifiableList(l)` vs `List.copyOf(l)`?**  
`Java DSA · Day 44` · session 16 · also in: Java DSA · Day 47
<details><summary>Answer</summary>

The first is a read-only view that still shows changes to l; the second is an immutable copy (and rejects nulls).

**Also answered in Java DSA · Day 47:**

The first is a read-only view that shows later changes to l (nulls allowed). `copyOf` is a frozen snapshot that rejects nulls (and returns the same object if l is already an unmodifiable List.of/copyOf list).

</details>

**G0708. Why does printing a PriorityQueue not show sorted order?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

It prints the heap array; only the head is guaranteed to be the smallest. Poll repeatedly for sorted order.

</details>

**G0709. Comparable vs Comparator?**  
`Java DSA · Day 44` · session 16
<details><summary>Answer</summary>

Comparable: the class's single natural order (compareTo, java.lang). Comparator: any number of external, chainable orders (compare, java.util).

</details>


### Day 45: lambdas and functional interfaces

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 16_

**G0710. Why does `var f = x -> x;` not compile?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

A lambda has no type of its own; it needs a target type (a functional interface) from the context, and `var` provides none ("cannot infer type").

</details>

**G0711. Why must captured local variables be effectively final?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

The lambda gets a copy of the value (it may run later or on another thread), so changing the variable would make the copy stale and invite data races.

</details>

**G0712. Name the four kinds of method references.**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

Static (`Integer::parseInt`), bound instance (`System.out::println`), unbound instance where the first parameter is the receiver (`String::length`), constructor (`ArrayList::new`).

</details>

**G0713. `f.andThen(g)` vs `f.compose(g)`?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

`andThen` runs f first: g(f(x)). `compose` runs g first: f(g(x)).

</details>

**G0714. (lambdas and functional interfaces) What does `this` mean inside a lambda vs inside an anonymous class?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

In a lambda, the enclosing object (a lambda has no `this` of its own). In an anonymous class, the anonymous object itself.

</details>

**G0715. How does javac compile a lambda?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

The body becomes a private (usually static) method and the expression becomes `invokedynamic`; at first run `LambdaMetafactory` spins a hidden class implementing the interface.

</details>

**G0716. Does evaluating a non-capturing lambda create a new object each time?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

No, in practice the same instance is reused. A capturing lambda creates a new object per evaluation (holding the captured values). Never rely on either with `==`.

</details>

**G0717. Why prefer `IntPredicate`/`ToIntFunction` over `Predicate<Integer>`/`Function<T, Integer>`?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

The generic ones box every int into an Integer; the primitive specialisations avoid the allocation and unboxing.

</details>

**G0718. `opt.orElse(load())` vs `opt.orElseGet(() -> load())`?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

`orElse` always runs `load()` (arguments are evaluated first); `orElseGet` runs the supplier only when the Optional is empty.

</details>

**G0719. How do you use a method that throws a checked exception inside `map`?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

Catch inside the lambda and rethrow unchecked (keep the cause, e.g. `UncheckedIOException`), write a throwing functional interface plus an adapter, or use a plain loop.

</details>

**G0720. What happens if you chain 10,000 `andThen` calls in a loop and call the result?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

Each link nests one call inside the next, so one call is 10,000 frames deep: `StackOverflowError` on a default stack (measured on JDK 21). Keep a list of steps and loop instead.

</details>

**G0721. Why does a method reference on a null object fail immediately?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

`obj::method` evaluates and null-checks the receiver when the reference is created, so it throws NPE right there; the lambda `() -> obj.method()` fails only when called.

</details>


### Day 45 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 16_

**G0722. (Day 45 practice set) Undo for a `set x` command has no arithmetic inverse. How does a lambda command handle it?**  
`Java DSA · Day 45` · session 16
<details><summary>Answer</summary>

The undo lambda captures the old value when the command is created: `long old = value; new Command(v -> x, v -> old)`.

</details>


### Day 46: the Streams API

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 16_

**G0723. Stream vs collection?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

A collection stores elements and is reusable. A stream stores nothing, describes a computation over a source, is lazy, single-use, and can be infinite.

</details>

**G0724. Intermediate vs terminal operations?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

Intermediate ones (`filter`, `map`, `sorted`) return a new stream and are lazy. A terminal one (`collect`, `count`, `forEach`, `reduce`, `findFirst`) produces a result and starts the whole pipeline.

</details>

**G0725. In what order does `Stream.of("a","bb","ccc").filter(len > 1).map(upper).findFirst()` run the lambdas?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

filter a, filter bb, map bb, then stop. Elements go through all stages one at a time, and findFirst cancels the source loop; "ccc" is never read.

</details>

**G0726. How is a stream pipeline built inside?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

Each intermediate call adds a stage object (a linked list from `ReferencePipeline$Head`). The terminal operation wraps a chain of `Sink`s and pushes each element from the source's Spliterator through it.

</details>

**G0727. Why is `sorted()` called a barrier?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

It must buffer every element before passing the first one on (O(n) memory, O(n log n) time), so it never finishes on an infinite stream and doesn't let `limit`/`findFirst` stop the source.

</details>

**G0728. What is the loop equivalent of `flatMap`, `distinct` and `groupingBy(f, counting())`?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

flatMap = a nested loop; distinct = `if (seen.add(x))`; groupingBy with counting = `map.merge(f(x), 1L, Long::sum)`.

</details>

**G0729. What does `toMap` do with duplicate keys and with null values?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

Duplicate key without a merge function: `IllegalStateException: Duplicate key K (attempted merging values A and B)`. A null value: `NullPointerException`.

</details>

**G0730. `partitioningBy` vs `groupingBy(x -> condition)`?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

`partitioningBy` always contains both `false` and `true` keys; `groupingBy` only has the keys that occurred.

</details>

**G0731. `Stream.toList()` vs `Collectors.toList()`?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

`toList()` is unmodifiable and allows nulls. `Collectors.toList()` promises no type or mutability (an `ArrayList` today); use `toCollection(ArrayList::new)` to modify.

</details>

**G0732. Why can `count()` skip your `peek` or `map`?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

Since Java 9, if the size is known (a SIZED source with no `filter`/`flatMap`), `count()` returns it without running the pipeline.

</details>

**G0733. What are the rules for a correct parallel `reduce`?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

An associative, stateless operator and a true identity (`op(identity, x) == x`). A fake identity is added once per chunk: `Stream.of(1,2,3,4).parallel().reduce(10, Integer::sum)` gave 50, not 20.

</details>

**G0734. Which thread pool do parallel streams use, and why does that matter?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

`ForkJoinPool.commonPool()` (cores − 1 workers plus the caller), shared by the whole JVM. Blocking work there starves every other parallel stream.

</details>

**G0735. What does `IntStream.of(Integer.MAX_VALUE, 1).sum()` return?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

`Integer.MIN_VALUE`: `IntStream.sum()` is int arithmetic and wraps. Use `asLongStream().sum()`.

</details>

**G0736. What do `allMatch`, `anyMatch` and `average()` return on an empty stream?**  
`Java DSA · Day 46` · session 16
<details><summary>Answer</summary>

`allMatch` true (and `noneMatch` true), `anyMatch` false, `average()` `OptionalDouble.empty`, `sum()` 0.

</details>


### Day 46 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 17_

**G0737. Does `stream.sorted().filter(p).sorted()` sort twice?**  
`Java DSA · Day 46` · session 17
<details><summary>Answer</summary>

No. The first sorted sets the pipeline's SORTED flag, filter keeps it, so the JDK skips the second sort (elements pass straight through). `map` would clear the flag.

</details>


### Day 47: Optional, immutability and records

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 17_

**G0738. Where should `Optional` be used, and where not?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

As the return type of a method that may have no result. Not for fields (not Serializable), parameters, collections, or `Optional<List>` (return an empty list).

</details>

**G0739. `Optional.of(x)` vs `Optional.ofNullable(x)`?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

`of` throws NPE immediately if x is null; `ofNullable` turns null into `Optional.empty()`.

</details>

**G0740. What does `Optional.of("a").map(s -> null)` return?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

`Optional.empty`: if the mapping function returns null, map gives an empty Optional.

</details>

**G0741. `map` vs `flatMap` on Optional?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

`map` wraps the function's result; `flatMap` is for functions that already return an Optional (otherwise you get `Optional<Optional<T>>`).

</details>

**G0742. What does `Optional.or(supplier)` do (Java 9)?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

If empty, it lazily asks the supplier for another Optional; if present, it returns itself without calling the supplier.

</details>

**G0743. Rules for an immutable class?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

No setters; final class; private final fields; defensive copies of mutable inputs and outputs; don't let `this` escape the constructor.

</details>

**G0744. Is `final List<String> list = new ArrayList<>()` immutable?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

No. `final` stops reassigning the variable; the list's contents can still change.

</details>

**G0745. What does javac generate for `record Point(int x, int y)`?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

A final class extending `java.lang.Record`, private final fields, a canonical constructor, accessors `x()`/`y()`, and equals/hashCode/toString implemented with invokedynamic and `ObjectMethods.bootstrap`.

</details>

**G0746. (Optional, immutability and records) What is a compact constructor and how does it normalise?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

A canonical constructor with no parameter list. You validate and may reassign the parameters (`value = value.trim()`); javac assigns the fields from them at the end. Assigning `this.value` there does not compile.

</details>

**G0747. What may a record not contain?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

Instance fields ("field declaration must be static") and an `extends` clause. Static fields, methods, interfaces and extra constructors that delegate to the canonical one are fine.

</details>

**G0748. Why are records only shallowly immutable, and what is the fix?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

A component like a List can still be changed by whoever holds it. Copy it in the compact constructor: `members = List.copyOf(members);`.

</details>

**G0749. What is the array-component trap in records?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

The generated equals compares array references, and toString prints `[I@…`. Override with `Arrays.equals`/`hashCode`/`toString`, or use a List.

</details>

**G0750. Why are immutable objects thread-safe without locks?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

Nothing can change after construction, and the memory model (JLS 17.5) guarantees every thread sees final fields fully initialised once construction finished, if `this` didn't escape.

</details>

**G0751. `Integer a = 128, b = 128; a == b`?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

false: `Integer.valueOf` caches only −128..127, so `==` compares different objects. Use `equals`.

</details>


### Day 47 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 17_

**G0752. (Day 47 practice set) A mutable HashSet element is renamed. When is it found under its new name?**  
`Java DSA · Day 47` · session 17
<details><summary>Answer</summary>

Only if the old and new names have the same hash: HashMap stores each entry's hash at insertion and checks it before equals. Under the old name it's never found (equals fails), but size still counts it.

</details>


### Day 48: concurrency basics

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 17_

**G0753. Why is `count++` not thread-safe?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

It is three steps (read, add, write). Two threads can read the same value, and one update is lost. Use `AtomicInteger`/`LongAdder` or a lock.

</details>

**G0754. Does `volatile` make `count++` safe?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

No. volatile gives visibility and ordering, not atomicity; a volatile counter still loses updates (shown on JDK 21).

</details>

**G0755. What does `synchronized` guarantee?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

Mutual exclusion on one monitor, and visibility: everything before an unlock is visible to the next thread that locks the same monitor.

</details>

**G0756. What does each form of `synchronized` lock?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

An instance method locks `this`; a static method locks the Class object; a block locks the given object. Different objects don't exclude each other.

</details>

**G0757. What can happen with a non-volatile `while (!stop)` loop?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

The JIT may hoist the read, so the loop never sees `stop = true` from another thread (it was still running 1 s later in the Day 48 program). Make the flag volatile.

</details>

**G0758. Name the six thread states.**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

NEW, RUNNABLE, BLOCKED (waiting for a monitor), WAITING (join/wait/park), TIMED_WAITING (sleep, timed join/wait), TERMINATED.

</details>

**G0759. `start()` vs `run()`?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

`start()` creates a new thread that calls run(); `run()` is a plain call on the current thread. A thread can be started only once (IllegalThreadStateException).

</details>

**G0760. Four conditions for deadlock, and the usual fix?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

Mutual exclusion, hold-and-wait, no preemption, circular wait. Fix: one global lock order (for example by id), or `tryLock` with a timeout.

</details>

**G0761. How does CAS-based `incrementAndGet` work?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

Loop: read old, compute old + 1, `compareAndSet(old, new)`; if another thread changed the value meanwhile, the CAS fails and it retries.

</details>

**G0762. What happens to an exception thrown inside a task passed to `submit`?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

It is stored in the Future. Nothing is printed; only `future.get()` reveals it, as an `ExecutionException` with the original as its cause.

</details>

**G0763. How does a `ThreadPoolExecutor` handle a new task?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

Below core size: new thread. Else: queue it. Queue full: new thread up to max. Still full: the rejection handler (Abort throws, CallerRuns runs it on the submitter). With an unbounded queue, max is never used.

</details>

**G0764. How does `ConcurrentHashMap.put` work in Java 8+?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

Spread the hash; CAS the node into an empty bin (no lock); if the bin is being moved, help the resize; otherwise `synchronized` on the bin's first node; treeify at 8; update the striped size counter.

</details>

**G0765. Is `ConcurrentHashMap.get` locked?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

No. It uses volatile reads of the table and nodes, and follows ForwardingNodes during a resize.

</details>

**G0766. Why does `ConcurrentHashMap` reject null keys and values?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

So `get` returning null unambiguously means "absent"; a separate containsKey check could race with other threads.

</details>

**G0767. (concurrency basics) What changed from Java 7's ConcurrentHashMap?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

Java 7 had 16 Segments, each with its own ReentrantLock. Java 8 locks single bins and uses CAS, so it scales further and uses less memory.

</details>

**G0768. Why doesn't `for (Future<Integer> f : pool.invokeAll(List.of(() -> 1)))` compile?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

With no target type, the lambdas infer `Callable<Object>`, giving `Future<Object>`. Put the tasks in a `List<Callable<Integer>>` variable first.

</details>


### Day 48 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 17_

**G0769. Why must `wait()` always be called inside a `while` loop?**  
`Java DSA · Day 48` · session 17
<details><summary>Answer</summary>

Wake-ups can be spurious, and `notifyAll` wakes threads whose condition is still false; the loop re-checks the condition before proceeding.

</details>


### Mock Interview 5 (Java core, Days 42 to 48)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 17_

**G0770. When does a ThreadPoolExecutor with core 2, max 10 and a bounded queue of 100 create its 3rd thread?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

Only when both core threads are busy AND the queue is full (the 103rd waiting task). Before that, tasks go into the queue.

</details>

**G0771. Why does `smallestK` take a `Comparator<? super T>` rather than a `Comparator<T>`?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

The comparator only consumes T values (PECS: consumer super), so a comparator of a supertype, such as `Comparator<Object>`, should also work.

</details>

**G0772. How do you find the k smallest of n items in O(n log k)?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

Keep a max-heap of size k (the comparator reversed); add each item and poll when the size exceeds k; sort the k survivors at the end.

</details>

**G0773. Which two TreeMap calls check a new half-open booking [s, e) against existing ones?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

`floorEntry(s)` must end ≤ s, and `ceilingKey(s)` must be ≥ e. Only these two neighbours can overlap, because accepted bookings never overlap each other.

</details>

**G0774. How do you count revenue per product inside each region in one stream pass?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

`groupingBy(Sale::region, groupingBy(Sale::product, summingLong(Sale::revenue)))`: the inner collector decides what each group becomes.

</details>

**G0775. Why does `parse` return `Optional<Version>` rather than throwing or returning null?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

"Invalid" becomes part of the type; the caller must handle it (e.g. `ifPresentOrElse`), and there is no null to forget to check.

</details>

**G0776. Why does a TreeSet of versions treat `01.2.3` and `1.2.3` as one element?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

TreeSet uses `compareTo` for equality, and both parse to the same numbers, so compareTo returns 0.

</details>

**G0777. (Mock Interview 5 (Java core, Days 42 to 48)) Why is `int[] hist` with `hist[d]++` from several threads wrong, and what replaces it?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

`++` is read-add-write, so updates are lost. Use `AtomicLongArray.incrementAndGet(d)`, or per-thread arrays merged at the end.

</details>

**G0778. (Mock Interview 5 (Java core, Days 42 to 48)) Two records `record Arr(int[] a)` are made from equal arrays. Are they equal?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

No: the generated equals compares array components by reference. Copy defensively and override equals/hashCode with `Arrays.equals`/`Arrays.hashCode`, or use `List.copyOf`.

</details>

**G0779. (Mock Interview 5 (Java core, Days 42 to 48)) `try { return 1; } finally { return 2; }` returns what, and why is it dangerous?**  
`Java DSA · Mock Interview 5 (Java core, Days 42 to 48)` · session 17
<details><summary>Answer</summary>

2. A return in finally replaces the earlier result and silently discards any exception thrown in try.

</details>


### Quiz 4 Dec (d): Java core, Days 42 to 48

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 18_

**G0780. (Quiz 4 Dec (d): Java core, Days 42 to 48) `String ns = null; Supplier<Integer> r = ns::length;` — when does it throw?**  
`Java DSA · Quiz 4 Dec (d): Java core, Days 42 to 48` · session 18
<details><summary>Answer</summary>

Immediately, on that line: a bound method reference evaluates its receiver when it is created. `() -> ns.length()` throws only when called.

</details>

**G0781. In a for-each over ["a", "b", "c"], `remove("b")` runs. What happens?**  
`Java DSA · Quiz 4 Dec (d): Java core, Days 42 to 48` · session 18
<details><summary>Answer</summary>

No exception: the size drops to 2, `hasNext()` returns false, and "c" is skipped. Fail-fast is best-effort.

</details>

**G0782. (Quiz 4 Dec (d): Java core, Days 42 to 48) What do `peek` before `sorted()` and `peek` after it see when the pipeline ends with `findFirst()`?**  
`Java DSA · Quiz 4 Dec (d): Java core, Days 42 to 48` · session 18
<details><summary>Answer</summary>

Before: every element (sorted is a stateful barrier). After: only the first element, because findFirst short-circuits.

</details>

**G0783. What does `Optional.of("x").map(s -> null)` give?**  
`Java DSA · Quiz 4 Dec (d): Java core, Days 42 to 48` · session 18
<details><summary>Answer</summary>

`Optional.empty()`: map wraps the result with `ofNullable`.

</details>

**G0784. Can a record's compact constructor change a component value?**  
`Java DSA · Quiz 4 Dec (d): Java core, Days 42 to 48` · session 18
<details><summary>Answer</summary>

Yes, by reassigning the parameter (e.g. `if (x < 0) x = 0;`); the field is assigned from it at the end. You cannot assign `this.x` there.

</details>

**G0785. `Collections.unmodifiableList(base)` vs `List.copyOf(base)` after `base.add(3)`?**  
`Java DSA · Quiz 4 Dec (d): Java core, Days 42 to 48` · session 18
<details><summary>Answer</summary>

The view shows the new element (it follows base); the copy does not.

</details>

**G0786. Why don't `void m(List<String>)` and `void m(List<Integer>)` compile together?**  
`Java DSA · Quiz 4 Dec (d): Java core, Days 42 to 48` · session 18
<details><summary>Answer</summary>

Name clash: both erase to `m(List)`.

</details>


### Day 49: JVM memory and garbage collection

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 18_

**G0787. What lives on a thread's stack, and what lives on the heap?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

The stack holds one frame per active call: local primitives, local references, parameters. Every object and array (including fields and static values) lives on the shared heap.

</details>

**G0788. (JVM memory and garbage collection) What replaced PermGen, and where does it live?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Metaspace (Java 8+), in native memory, unlimited by default. A classloader leak gives `OutOfMemoryError: Metaspace`.

</details>

**G0789. How big are `new Object()`, `Integer`, `Long` and `String` (without its array) on a 64-bit JVM?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

16, 16, 24 and 24 bytes (12-byte header + fields, padded to 8), measured with a class histogram on JDK 21.

</details>

**G0790. Why is `class PLI { long x; int y; }` the same size as `class PL { long x; }`?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

The long can't start at offset 12 (not 8-aligned), so the int fills the gap at 12–15; both are 24 bytes.

</details>

**G0791. Explain the young generation in three steps.**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

New objects go into Eden; a young GC copies the live ones to a Survivor space (age + 1) and empties Eden; objects that reach the tenuring threshold (max 15) are promoted to Old.

</details>

**G0792. Why are short-lived objects cheap to collect?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

A copying young GC only touches live objects; dead ones in Eden are reclaimed without being visited.

</details>

**G0793. G1 vs ZGC in one sentence each?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

G1 (the default) splits the heap into regions, aims for a pause target (200 ms) and collects the most-garbage regions first; ZGC does marking and compaction concurrently with pauses under 1 ms.

</details>

**G0794. When does the JVM pick Serial GC instead of G1?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

When it sees fewer than 2 CPUs or less than about 1.8 GB of RAM (not a "server-class machine"), which is common in small containers.

</details>

**G0795. Soft vs weak reference?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

A soft reference is cleared only under memory pressure; a weak one at the next GC that finds it only weakly reachable.

</details>

**G0796. Name five common Java memory leaks.**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Growing static collections, ThreadLocals in pooled threads without `remove()`, unregistered listeners, classloader leaks on redeploy, unclosed resources (also mutable HashMap keys, inner classes holding their outer object).

</details>

**G0797. What is the sign of a leak in a GC log?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

The heap used **after** each full or mixed GC (the floor) keeps rising over hours; a sawtooth that returns to the same floor is healthy.

</details>

**G0798. Name four OutOfMemoryError messages and the memory each points to.**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Java heap space (heap), Metaspace (class metadata), unable to create native thread (OS threads), direct buffer memory (off-heap NIO buffers); also GC overhead limit exceeded and Requested array size exceeds VM limit.

</details>

**G0799. A pod is OOMKilled (exit 137) with no Java error. Why?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

The process exceeded the container limit: heap plus non-heap memory (metaspace, stacks, code cache, direct buffers) was more than the limit. Leave about 25 % headroom (`-XX:MaxRAMPercentage=75`).

</details>

**G0800. Shallow vs retained size?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Shallow: the object's own bytes. Retained: everything that would be freed if it were collected (it plus what only it keeps alive).

</details>

**G0801. How do you find a memory leak?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Confirm the rising floor in GC logs, take a heap dump (`jcmd <pid> GC.heap_dump` or HeapDumpOnOutOfMemoryError), open it in Eclipse MAT, read the dominator tree and the leak suspects, follow the path to GC roots, fix the holder.

</details>

**G0802. In a thread dump, how do you see who blocks whom?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Match the address in one thread's `- waiting to lock <0x…>` with another thread's `- locked <0x…>`. Take three dumps 5 to 10 seconds apart.

</details>

**G0803. Why does a 1 MB array waste space in a heap with 1 MB G1 regions?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

It's humongous (at least half a region), and 1 MB plus the 16-byte header needs two regions; Day 49's program fitted only 15 such arrays in a 32 MB heap.

</details>


### Day 49 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 18_

**G0804. How do you compute retained size without building a dominator tree?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

For each live object v, re-run the mark phase without entering v; retained(v) = live bytes − live bytes without v. O(n · (n + m)).

</details>

**G0805. Why parse GC pause durations into integer microseconds?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Summing doubles prints values like 182.58499999; integers keep the sum exact.

</details>

**G0806. Why must the mark phase or a tree walk use an explicit stack when input controls the depth?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

The default 1 MB stack holds only about 22,000 small frames; a 10⁶-node chain overflows recursion, while an `ArrayDeque` lives on the heap.

</details>

**G0807. What JDK 21 message replaced `Direct buffer memory`?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

`Cannot reserve N bytes of direct buffer memory (allocated: …, limit: …)`. Match on "direct buffer memory", not the whole line.

</details>

**G0808. How do two class histograms reveal a leak?**  
`Java DSA · Day 49` · session 18
<details><summary>Answer</summary>

Diff them under the same load: the class whose bytes keep growing (e.g. +5000 Session instances in 30 minutes) is the suspect; then find its path to GC roots in a heap dump.

</details>


### Day 50: Java I/O and NIO

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 18_

**G0809. Byte streams vs character streams?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

`InputStream`/`OutputStream` move raw bytes (any data); `Reader`/`Writer` move chars and need a charset. `InputStreamReader`/`OutputStreamWriter` bridge them.

</details>

**G0810. Why is unbuffered `FileInputStream.read()` slow?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

Each call is a system call into the kernel. A buffer (8,192 bytes/chars) turns thousands of calls into one; Day 50 measured more than 10× per byte.

</details>

**G0811. What is Java's default charset, and why name one anyway?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

UTF-8 since Java 18 (JEP 400); before, the OS locale. Naming it makes behaviour identical on every machine and version.

</details>

**G0812. Why does `é` turn into `Ã©`?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

Its UTF-8 bytes C3 A9 were decoded as ISO-8859-1/Windows-1252, where each byte is one character.

</details>

**G0813. `Files.readAllLines` vs `InputStreamReader` on a byte that is invalid UTF-8?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

`Files` methods decode strictly and throw `MalformedInputException` (`Files.lines` wraps it in `UncheckedIOException`); `InputStreamReader`/`FileReader` replace it with U+FFFD.

</details>

**G0814. What happens if a `BufferedWriter` is never flushed or closed?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

The buffered data never reaches the file (0 bytes on disk in Day 50's program) and the handle leaks.

</details>

**G0815. Which `Files` methods return streams that must be closed?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

`Files.lines`, `Files.list`, `Files.walk`, `Files.find` (and `newDirectoryStream`): each holds an open handle.

</details>

**G0816. How do you read a 10 GB log?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

Stream it: `Files.newBufferedReader` + `readLine()` loop (or `Files.lines` in try-with-resources), keep aggregates only; never `readAllLines`.

</details>

**G0817. How do you get the last N lines of a huge file?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

`RandomAccessFile`/`FileChannel`: seek near the end and read blocks backwards until N newlines are found (Day 50 read 204 bytes of 40 MB).

</details>

**G0818. Why count log entries, not lines?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

Stack-trace lines belong to the entry above them; an entry starts with a timestamp. Counting lines inflates errors by the stack depth.

</details>

**G0819. What does `ByteBuffer.flip()` do?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

limit = position, position = 0: switches from filling to draining. `compact()` keeps unread bytes and switches back; `clear()` resets without erasing.

</details>

**G0820. (Java I/O and NIO) How do you replace a file so readers never see it half-written?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

Write a temp file in the same folder, close it, then `Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING)`.

</details>

**G0821. What does `read(byte[] buf)` guarantee?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

Only that it reads at least 1 byte (or returns −1 at EOF); it may fill part of the array. Loop, or use `readNBytes`/`readFully`.

</details>

**G0822. Why is `ObjectInputStream` on untrusted data dangerous?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

Deserialization can instantiate attacker-chosen classes (gadget chains → remote code execution). Prefer JSON/protobuf or use `ObjectInputFilter`.

</details>

**G0823. How do you stop path traversal in a download endpoint?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

`base.resolve(name).normalize()`, then require `resolved.startsWith(base)` (Path's component-wise check, not String's).

</details>

**G0824. Why might a log tailer stop seeing new lines after midnight?**  
`Java DSA · Day 50` · session 18
<details><summary>Answer</summary>

The log was rotated (renamed); the tailer still reads the old file through its open handle. Detect rotation (size shrank or `fileKey()` changed) and re-open by name.

</details>


### Day 50 practice set

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 19_

**G0825. When does `BufferedInputStream.read(byte[])` bypass its buffer?**  
`Java DSA · Day 50` · session 19
<details><summary>Answer</summary>

When the buffer is empty and the request is at least the buffer size: it reads directly into your array (no extra copy).

</details>

**G0826. How does a lenient UTF-8 decoder handle `E2 82 41`?**  
`Java DSA · Day 50` · session 19
<details><summary>Answer</summary>

One U+FFFD for the maximal invalid subpart `E2 82`, then `A`: the byte that broke the sequence starts the next one.

</details>

**G0827. Why can size-only rotation detection lose data?**  
`Java DSA · Day 50` · session 19
<details><summary>Answer</summary>

If the new file grows past the old offset before the next poll, the size never looks smaller: the tailer skips the start of the new file and the old file's unread tail.

</details>

**G0828. Why is `"/srv/uploads2".startsWith("/srv/uploads")` a security bug?**  
`Java DSA · Day 50` · session 19
<details><summary>Answer</summary>

String prefix ≠ folder containment. `Path.startsWith` compares whole name components and rejects it.

</details>

**G0829. How do you split a big text file among threads without splitting lines?**  
`Java DSA · Day 50` · session 19
<details><summary>Answer</summary>

Split by byte ranges; each worker skips to the first line start in its range and finishes its last line past the range end, so every line is processed exactly once.

</details>


### Day 51: SOLID and design patterns

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 19_

**G0830. SOLID in one breath?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Single responsibility (one reason to change), open/closed (extend without editing), Liskov substitution (subtypes keep the base's promises), interface segregation (small client-specific interfaces), dependency inversion (depend on abstractions, inject details).

</details>

**G0831. What does the open/closed principle look like in Java code?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

A `switch` on a type code replaced by an interface plus a registry (`Map<String, Strategy>`): a new variant is a new entry or class, and existing code is untouched.

</details>

**G0832. Why does `Square extends Rectangle` break LSP?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Callers of Rectangle expect `setW(5); setH(4)` to give area 20; a Square that keeps sides equal gives 16. The subclass broke a promise (postcondition) of the base.

</details>

**G0833. The LSP contract rules for an override?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Require no more (preconditions equal or weaker), promise no less (postconditions equal or stronger), and throw no new exceptions (an `UnsupportedOperationException` override is the everyday violation).

</details>

**G0834. Five ways to write a singleton?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Eager static final field; lazy `synchronized` getter; double-checked locking with a `volatile` field; the holder class (initialisation-on-demand); a one-constant `enum`.

</details>

**G0835. Why does double-checked locking need `volatile`?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Without it the reference can be published before the constructor's writes are visible, so a thread that skips the lock can see a half-built object. `volatile` adds the happens-before edge.

</details>

**G0836. Why is the holder idiom lazy and thread-safe without locks?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

The nested `Holder` class is initialised only on first active use (the `get()` call), and the JVM runs class initialisation once, under its own lock.

</details>

**G0837. How can a singleton be broken, and the defences?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Reflection (`setAccessible` + `newInstance`): guard in the constructor or use an enum. Serialization: `readResolve()` or an enum. Cloning: don't implement Cloneable. Several classloaders: each gets its own instance.

</details>

**G0838. What happens if you reflectively create an enum constant?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

`IllegalArgumentException: Cannot reflectively create enum objects`: the JVM refuses before any constructor runs (Day 51 program, part 2c).

</details>

**G0839. Why do two WARs on one WildFly see different "singleton" caches?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

A singleton is one per class per classloader. Each deployment loads the class in its own classloader, so each has its own static instance.

</details>

**G0840. Advantages of static factory methods over constructors?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

They have names (`ofSeconds`), can return a subtype, a cached instance (`Integer.valueOf` for −128..127) or an `Optional`, and needn't create a new object.

</details>

**G0841. When should you use a builder?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Four or more parameters, several optional, or cross-field validation. It gives named, order-free construction and validates once in `build()`. Not for two or three required fields.

</details>

**G0842. Strategy vs State?**  
`Java DSA · Day 51` · session 19 · also in: Low-level design · Day 3
<details><summary>Answer</summary>

Same shape. In Strategy the caller chooses the algorithm; in State the object switches its own behaviour as its internal state changes.

**Also answered in Low-level design · Day 3:**

Both delegate to an interface. Strategy is chosen by the client and rarely changes itself; state objects change the context's state as part of their behaviour.

</details>

**G0843. What goes wrong when a listener unsubscribes during notification from an `ArrayList`?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

The fail-fast iterator throws ConcurrentModificationException on the next `next()`, or, if `cursor == size` after the removal, the loop ends quietly and skips the last listener. `CopyOnWriteArrayList` iterates a snapshot and is safe.

</details>

**G0844. Observer pitfalls besides concurrent modification?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Leaks from forgotten listeners (Day 49), a slow or throwing listener blocking the rest, re-entrant events, and hidden control flow. Unsubscribe in close, isolate exceptions, go async for slow work.

</details>

**G0845. Decorator vs inheritance? Decorator vs Proxy?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Decorators wrap at run time and combine freely (no class per combination). A proxy has the same shape but controls access (lazy loading, remote, security, transactions).

</details>

**G0846. Why does decorator order matter? Give an example.**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Each layer sees only what passes through it. `Logged(Cached(db))` logs every call (5 of 5); `Cached(Logged(db))` logs only cache misses (2 of 5).

</details>

**G0847. Why does `@Transactional` do nothing when a method calls another method of the same class?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

The call goes through `this`, not through Spring's proxy (decorator) around the bean, so no transaction advice runs.

</details>

**G0848. Name design patterns in the JDK.**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

Singleton `Runtime`; factory `List.of`, `Calendar.getInstance`; builder `StringBuilder`, `HttpClient.newBuilder`; strategy `Comparator`; observer `PropertyChangeListener`, `Flow`; decorator `java.io` streams; template method `AbstractList`; adapter `InputStreamReader`; proxy `java.lang.reflect.Proxy`.

</details>

**G0849. What is LCOM4?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

A cohesion measure: the number of groups of methods connected by shared fields or calls. Above 1 means separate responsibilities in one class (an SRP smell).

</details>

**G0850. What is module instability I, and the stable-dependencies rule?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

I = Ce/(Ca+Ce) (outgoing over total couplings). Depend only on modules at least as stable as yourself (I(v) ≤ I(u)); stable modules should be abstract.

</details>

**G0851. When should you NOT use a pattern?**  
`Java DSA · Day 51` · session 19
<details><summary>Answer</summary>

When it doesn't remove a current pain: two stable branches, one implementation, two or three fields. Every pattern adds indirection; follow the rule of three and YAGNI.

</details>


### Day 52: Modern Java 17–21

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 19_

**G0852. Does `var` make Java dynamically typed?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

No. The compiler infers one fixed static type at compile time. Only for local variables with an initialiser (not fields, parameters, return types, `null` or a bare lambda).

</details>

**G0853. What does `var list = new ArrayList<>();` infer?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

`ArrayList<Object>`: the diamond has nothing to infer from. Always give the type argument with `var`.

</details>

**G0854. What type is `true ? 'a' : 0`? And `true ? 'a' : 70000`?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

`char` (an int constant that fits in char keeps the narrow type); `int` (70000 doesn't fit). JLS 15.25, checked with jshell.

</details>

**G0855. Switch expression vs statement?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

An expression yields a value, uses `->` (no fall-through) or `yield` in blocks, and must be exhaustive. Statements with `:` fall through without `break`.

</details>

**G0856. Why leave out `default` in a switch over an enum or sealed type?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

Then the compiler reports every switch that misses a new constant or subtype. At run time an unknown constant throws `MatchException` (Java 21).

</details>

**G0857. How does a text block decide its indentation?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

It removes the smallest indentation among non-blank lines and the closing `"""` line, strips trailing spaces (`\s` keeps one), normalises line endings to `\n`, then processes escapes. `\` at a line end joins lines.

</details>

**G0858. What is a sealed class, and what must its subclasses declare?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

A class or interface that `permits` a fixed list of subtypes. Each subtype is `final` (records already are), `sealed` (continues the closed list) or `non-sealed` (open again), in the same package or module.

</details>

**G0859. Where is a pattern binding like `s` in `o instanceof String s` in scope?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

Only where the match is certain: the true branch, the right side of `&&`, and after `if (!(o instanceof String s)) return;`. Not in `else` or after `||`.

</details>

**G0860. What does pattern matching for switch add in Java 21?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

Type and record patterns as labels, `when` guards, `case null`, dominance checks and exhaustiveness over sealed types. Compiled to `invokedynamic typeSwitch` + `tableswitch`.

</details>

**G0861. What is a dominated case label?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

One that can never match because an earlier one always matches first, e.g. `case CharSequence cs` before `case String s`, an unguarded case before a guarded one of the same type, or anything after `default`. It's a compile error.

</details>

**G0862. What happens to null in a pattern switch?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

Without `case null` it throws NPE. `case null, default ->` handles both. A guard that is the constant `true` counts as no guard.

</details>

**G0863. How do record patterns treat null components?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

A nested record pattern never matches null; a nested type pattern matches null only if it covers the component's declared type (or is `var`). `Line(Point(var x, var y), Point to)` matches a null `to` but not a null `from`.

</details>

**G0864. Are unnamed patterns `_` usable in Java 21?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

Only with `--enable-preview` (unnamed variables are a preview feature in 21, final in 22). Name unused components in Java 21 production code.

</details>

**G0865. What is a virtual thread?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

A `Thread` scheduled by the JVM on a few carrier threads (a ForkJoinPool, one per core). On blocking I/O it unmounts (its stack moves to the heap), so millions can exist. Always a daemon.

</details>

**G0866. Virtual vs platform threads in Day 52's measurement?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

10,000 virtual threads each sleeping 100 ms took about 150 ms; 200 platform threads needed about 1 s for just 2,000 such tasks.

</details>

**G0867. What is pinning, and the fix?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

In Java 21–23 a virtual thread blocking inside `synchronized` (or native code) keeps its carrier. 64 tasks × 100 ms took 800 ms on 8 carriers vs 100 ms with `ReentrantLock`. Detect with `-Djdk.tracePinnedThreads=short` (reason:MONITOR) or JFR; fixed in JDK 24.

</details>

**G0868. Should virtual threads be pooled? How do you limit load?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

No: one per task (`newVirtualThreadPerTaskExecutor`). Limit the scarce resource instead: a `Semaphore`, the connection pool size, a rate limiter.

</details>

**G0869. When do virtual threads NOT help?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

CPU-bound work (no waiting to hide), long loops that never block, and heavy ThreadLocal caches (one copy per thread × millions).

</details>

**G0870. `Stream.toList()` vs `Collectors.toList()` vs `List.of`?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

`toList()` is unmodifiable but allows nulls; `Collectors.toList()` is an ArrayList in practice; `List.of`/`List.copyOf` are immutable and reject nulls, even in `contains(null)`.

</details>

**G0871. `put` vs `putLast` on a LinkedHashMap with an existing key?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

`put` keeps the key's position; `putLast`/`putFirst` (Java 21) move it. On the `reversed()` view, `putFirst` = the map's `putLast`, and a plain `put` of a new key still appends at the map's end.

</details>

**G0872. How do records compare double components?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

Like `Double.compare` (by bits): `new R(NaN).equals(new R(NaN))` is true and `new R(0.0).equals(new R(-0.0))` is false, the opposite of `==`.

</details>

**G0873. What do helpful NPE messages show, and how to get variable names?**  
`Java DSA · Day 52` · session 19
<details><summary>Answer</summary>

The exact failing access, e.g. `Cannot invoke "Customer.name()" because the return value of "Order.customer()" is null`. Locals show as `<local4>` unless compiled with `-g`.

</details>


### Day 53: Unit testing with JUnit 5

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 20_

**G0874. What does FIRST stand for in unit testing?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Fast, Isolated (independent), Repeatable, Self-validating (asserts, no human check), Timely.

</details>

**G0875. What is Arrange–Act–Assert?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Set up the objects and inputs, call the one behaviour under test, then check the result. One behaviour per test, with a name that says behaviour and condition.

</details>

**G0876. Why does JUnit 5 create a new instance of the test class for every test?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

So instance fields can't carry state between tests. Static fields still can, which is a classic source of order-dependent tests.

</details>

**G0877. `@BeforeEach` vs `@BeforeAll`?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

`@BeforeEach` runs before every test on the fresh instance; `@BeforeAll` runs once per class and must be static, unless the class uses `@TestInstance(PER_CLASS)`.

</details>

**G0878. If `@BeforeEach` throws, what happens to the test and to `@AfterEach`?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

The test is reported as failed and its body is not run; `@AfterEach` still runs, like a `finally` block.

</details>

**G0879. How do you test that a method throws?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

`var e = assertThrows(IllegalArgumentException.class, () -> parse("x"));` then check `e.getMessage()`. Name the most specific type: subclasses also pass.

</details>

**G0880. Why does `assertEquals(0.3, 0.1 + 0.2)` fail, and what's the fix?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

`0.1 + 0.2` is 0.30000000000000004. Use the delta overload: `assertEquals(0.3, 0.1 + 0.2, 1e-9)`.

</details>

**G0881. Stub vs mock vs fake vs spy?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Stub: canned answers. Mock: also records calls so you can verify them. Fake: a working light implementation (in-memory repository). Spy: wraps a real object and records or overrides some calls.

</details>

**G0882. How do you make code that uses the current time testable?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Inject a `java.time.Clock` and use `Clock.fixed(...)` (or `Clock.offset`) in tests; never call `now()` without a clock in logic you test.

</details>

**G0883. What does `@CsvSource` do with `apple, ` and with `apple, ''`?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

An empty unquoted value is `null`; `''` is the empty string. Unquoted whitespace is trimmed; quoted values keep commas and spaces.

</details>

**G0884. What is differential testing?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Compare the real solution with a slow trusted brute force on many seeded random small inputs, smallest sizes first, and print the seed and the failing input.

</details>

**G0885. Why print the seed of a random test?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

`java.util.Random` is a fully specified 48-bit LCG: the same seed gives the same cases on every JVM, so a failure can be replayed exactly.

</details>

**G0886. Line coverage vs branch coverage vs mutation score?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Lines executed; both outcomes of each condition; the share of deliberately planted bugs (mutants) that some test catches. Only the last measures whether tests check anything.

</details>

**G0887. What is an equivalent mutant?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

A change that doesn't alter behaviour, e.g. `(lo + hi) / 2` vs `>>> 1` with non-negative indices. No test can kill it; it's not a missing test.

</details>

**G0888. In section 13, how many lowerBound mutants did one typical test kill vs the boundary table?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

3 of 5 vs 4 of 5. The `hi = a.length - 1` mutant survives a typical test and dies on "x larger than every element"; the `/2` mutant is equivalent.

</details>

**G0889. (Unit testing with JUnit 5) What makes a test flaky, and how do you start fixing it?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Shared static state and order, time, unseeded randomness, sleeps, races, external services. Reproduce it: run it alone, change the order, fix the seed, repeat it.

</details>

**G0890. What is a victim and a polluter?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

A victim passes alone but fails after another test; the polluter is the earlier test whose leftover state breaks it. Find it by running each earlier test paired with the victim.

</details>

**G0891. How do you test concurrent code without `Thread.sleep`?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Start all threads together with a `CountDownLatch`, hammer the shared object, join, then assert invariants; repeat. Wait on latches or futures with timeouts.

</details>

**G0892. Which classes does Maven Surefire run by default?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

Names matching `Test*`, `*Test`, `*Tests` or `*TestCase`. A class named `OrderValidatorCheck` silently never runs.

</details>

**G0893. What do you need for JUnit 5 in Gradle?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

`testImplementation 'org.junit.jupiter:junit-jupiter:<version>'` plus `test { useJUnitPlatform() }`; without that line Gradle finds no JUnit 5 tests.

</details>

**G0894. Failure vs error in a Surefire report?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

A failure is a failed assertion; an error is an unexpected exception. Both fail the build; skipped tests don't.

</details>

**G0895. JUnit 4 → JUnit 5 annotation names?**  
`Java DSA · Day 53` · session 20
<details><summary>Answer</summary>

`@Before` → `@BeforeEach`, `@BeforeClass` → `@BeforeAll`, `@Test(expected = …)` → `assertThrows`, `@RunWith` → `@ExtendWith`, `org.junit` → `org.junit.jupiter.api`.

</details>


### Mock Interview 6 and quiz 4 Dec (e) (Java in production, Days 49 to 53)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 20_

**G0896. A JVM with `-Xmx2g` in a 2 GiB container is killed with exit code 137 and no OutOfMemoryError. Why?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

137 = 128 + SIGKILL (9): the kernel's OOM killer. `-Xmx` limits only the heap; metaspace, thread stacks, code cache, GC structures and direct buffers come on top. Leave head-room (e.g. `-XX:MaxRAMPercentage=75`).

</details>

**G0897. How do you detect a leak from GC logs without being fooled by the saw-tooth?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

Watch the floor: the minimum heap-after-GC over the last w collections (a sliding-window minimum with a monotonic deque). A rising floor means live data keeps growing.

</details>

**G0898. Does a weak reference keep its target alive during a GC?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

No. Marking follows strong references only; a weakly reachable object is collected and `get()` returns null afterwards (a `WeakHashMap` drops the entry).

</details>

**G0899. How does a size-based rolling appender rotate?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

Before a write that wouldn't fit (and only if the current file isn't empty): delete `.K`, rename `.i` → `.i+1` from the top, `app.log` → `app.log.1`, start an empty `app.log`.

</details>

**G0900. (Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day) Why must a Delete command store what it removed?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

Its undo has to restore exactly that text; recomputing it later is impossible because the document has changed.

</details>

**G0901. Why write a state machine as a switch expression over an enum without `default`?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

Adding a state then breaks compilation until its transitions are decided; a `default` would silently swallow the new state.

</details>

**G0902. In a simplifier over a sealed `Expr`, why simplify children before applying rules?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

So rules can cascade: `(* 1 x)` becomes `x` first, and then a parent rule can see `x`.

</details>

**G0903. What is the one certain sign that a test is flaky?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

Both a pass and a fail on the same commit: the code didn't change, the result did.

</details>

**G0904. How does a golden-file diff stay minimal?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

It keeps the longest common subsequence of lines unchanged and prints the rest as `-` and `+` lines, walking the LCS table with a fixed tie rule.

</details>

**G0905. What does `catch (Exception e)` do with a StackOverflowError?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

Nothing: it's an `Error`, not an `Exception`, so it isn't caught and the thread dies with the stack trace.

</details>

**G0906. (Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day) How many bytes does a file hold if you `write("hello")` to a BufferedWriter and never close it?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

0. The text stays in the 8 KB buffer and the JVM doesn't flush writers at exit. Use try-with-resources.

</details>

**G0907. `class S { static S INSTANCE = new S(); static int count = 0; S() { count++; } }`: what is `S.count`?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

0. Static initialisers run in source order, so `count = 0` runs after the constructor set it to 1.

</details>

**G0908. What does `Map.of("fee", a, "fee", b)` do?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

Throws `IllegalArgumentException: duplicate key: fee` at run time (in a static initialiser: `ExceptionInInitializerError`).

</details>

**G0909. What do `o instanceof Box(String s)` and `o instanceof Box(var v)` give for `record Box(Object v)` holding null?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

false and true. A nested type pattern that doesn't cover the component type never matches null; `var` always matches.

</details>

**G0910. What's wrong with `abs(x) { if (x < 0) x = -x; return x; }` even at 100% line coverage?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

`abs(Integer.MIN_VALUE)` returns -2147483648 (overflow), and a single negative test gives only 50% branch coverage.

</details>

**G0911. After a JUnit 4 → 5 migration the report says `Tests run: 0`. Two likely causes?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

An old Surefire (before 2.22), JUnit 4 imports without the vintage engine, classes not named `*Test`, or only `junit-jupiter-api` without an engine.

</details>

**G0912. On JDK 21, `LocalDate.now(Clock.fixed(Instant.parse("2026-12-31T20:00:00Z"), ZoneId.of("Asia/Kolkata")))` gives?**  
`Java DSA · Mock Interview 6 and quiz 4 Dec (e) (Java in production, Day` · session 20
<details><summary>Answer</summary>

2027-01-01 (UTC is still 2026-12-31). The clock's zone decides the date: test around midnight and year end.

</details>


### Audit fixes (5 Dec 2026)

_Source: [java-dsa/revision/flashcards.md](../java-dsa/revision/flashcards.md), session 20_

**G0913. (Audit fixes (5 Dec 2026)) How many entries does a HashMap bucket hold when it turns into a red-black tree, and what else must be true?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

It treeifies when the **9th** entry joins a bucket that already holds 8, and only if the table has at least 64 buckets; with a smaller table the map doubles instead (so with the default 16 buckets the first tree appears later, at entry 11 of that bucket, Day 44 trace 3).

</details>

**G0914. From which n does `int` arithmetic `n * (n + 1) / 2` overflow?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

From n = **46,341**: the product 46,341 × 46,342 passes 2³¹ − 1 before the division, so the result is negative (checked: −1,073,716,337). The sum itself would still fit until 65,535. Write `(long) n * (n + 1) / 2`.

</details>

**G0915. Bitmask DP over all subsets of n = 30 items with two `int` arrays: how much memory?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

About **8 GB**: 2³⁰ cells × 4 bytes = 4 GB per array, two arrays = 8 GB (Day 40). So n ≈ 20 to 25 is the practical limit.

</details>

**G0916. Since which JUnit version can `@CsvSource` take its rows as a text block (`textBlock = """..."""`)?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

Since **JUnit 5.8.1**. Inside a text block, a line whose very first character is `#` is a comment line (Day 53).

</details>

**G0917. How does `ArrayDeque` grow on JDK 21?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

Its array starts at 17 slots (16 + 1). While it is smaller than 64 it roughly doubles (old + old + 2: 17 → 36 → 74); from 64 on it grows by 50% (74 → 111 → 166). Checked with JDK 21 by reading the internal array size.

</details>

**G0918. Can `Arrays.sort(int[])` ever take O(n²) time on JDK 21?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

No. It is dual-pivot quicksort, and since JDK 14 it switches to **heapsort** when the recursion gets too deep, so the worst case is O(n log n) (Day 30).

</details>

**G0919. Where do the values of static fields live in HotSpot, and since when?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

On the heap, inside the class's `Class` object, since **Java 7** (not Java 8, as many blogs say). Java 8 only replaced PermGen with Metaspace for class metadata (Day 49).

</details>

**G0920. Does `x instanceof List<String>` compile?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

Not when `x` is an `Object` (the type argument is erased). Since **Java 16** it does compile when `x` is already a `Collection<String>`, because then the check is safe (checked on JDK 21).

</details>

**G0921. `treeSet.stream().sorted()` on a `TreeSet` with natural order: how many comparisons does `sorted()` make?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

**Zero.** The stream is already flagged SORTED in natural order, so `sorted()` is skipped (checked: 0 `compareTo` calls, against 49 for the same items from an `ArrayList`). With a custom comparator it sorts again.

</details>

**G0922. What happens when a `Collectors.toMap` value function returns `null`?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

`NullPointerException`, with or without a merge function (checked on JDK 21). Use `groupingBy`, filter nulls first, or collect into a `HashMap` yourself.

</details>

**G0923. How does `Math.multiplyExact(long, long)` detect overflow?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

It multiplies, and when either number is big it **divides back** to check the result, with a special case for `Long.MIN_VALUE × −1`; on overflow it throws `ArithmeticException`. The JIT usually replaces it with a CPU overflow flag check (Day 41).

</details>

**G0924. Does `Files.lines(p).parallel()` split the file for parallel work?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

Since JDK 9, yes for a normal file in UTF-8, US-ASCII or ISO-8859-1: it maps the file and splits at a line break. With other charsets it splits poorly (Day 50).

</details>

**G0925. On JDK 21, what does `System.console()` return when output is piped or the program runs in an IDE?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

`null` (checked with output redirected). From JDK 22 it may return a `Console` even then, so newer code checks `isTerminal()` (Day 50).

</details>

**G0926. A Gradle 9 project with `junit-jupiter` runs no tests. Which dependency is missing?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

`testRuntimeOnly 'org.junit.platform:junit-platform-launcher'`. Gradle's current docs list it next to `junit-jupiter` (Day 53).

</details>

**G0927. Which Java version does JUnit 6 need?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

**Java 17 or newer** to run the tests, though it can test code compiled for older Java. The Jupiter API and package names are unchanged (Day 53).

</details>

**G0928. In a `@CsvSource` text block, when is a line a comment?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

When `#` is its very **first** character. A `#` later in the line is ordinary data (Day 53 practice, Problem 6).

</details>

**G0929. What does `System.out.printf("%.2f", 1.005)` print, given that 1.005 is stored as 1.00499999…?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

`1.01`. The formatter rounds the shortest decimal form of the double (`1.005`, the same digits `Double.toString` gives) half up, not the long binary value (checked on JDK 21; `%.2f` of 0.125 prints 0.13).

</details>

**G0930. (Audit fixes (5 Dec 2026)) A file has a missing `;` on one line and a misspelled `Sytem.out` on another. Why does javac report them in two separate rounds?**  
`Java DSA · Audit fixes (5 Dec 2026)` · session 20
<details><summary>Answer</summary>

javac stops after **parsing** errors (like `';' expected`) and checks names only once the whole file parses. So the first round shows only the missing `;`; after you fix it, the second round shows `package Sytem does not exist` (checked on JDK 21, Day 1 practice, Problem 6).

</details>


## Step 2: Backend (448 cards)
> **In one line:** every Backend card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### Backend Day 1: SQL basics

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 21_

**G0931. In what order does a SELECT logically run?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

FROM → WHERE → GROUP BY → HAVING → SELECT → DISTINCT → ORDER BY → LIMIT. That's why a SELECT alias works in ORDER BY but not (portably) in WHERE.

</details>

**G0932. `WHERE` vs `HAVING`?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

WHERE filters rows before grouping and can't use aggregates; HAVING filters groups after aggregation. Put plain-column conditions in WHERE so fewer rows get grouped.

</details>

**G0933. Why does `WHERE city = NULL` return no rows, and no error?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

Any comparison with NULL is unknown, and WHERE keeps only true rows. Use `city IS NULL`.

</details>

**G0934. 8 customers, 3 in Chennai; `WHERE city <> 'Chennai'` returns 4. Why not 5?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

One customer has a NULL city: `NULL <> 'Chennai'` is unknown, so that row is dropped too. Add `OR city IS NULL` if it should count.

</details>

**G0935. `COUNT(*)` vs `COUNT(col)` vs `COUNT(DISTINCT col)`?**  
`Backend · Day 1` · session 21 · also in: Backend SQL bank · Concept cards
<details><summary>Answer</summary>

Rows; rows where col is not NULL; distinct non-NULL values. On `products.category` in the shop DB: 10, 9, 4.

**Also answered in Backend SQL bank · Concept cards:**

All rows; non-NULL values; distinct non-NULL values.

</details>

**G0936. What do `COUNT(*)`, `SUM(x)` and `MAX(x)` return on zero rows?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

0, NULL, NULL (one row, because there's no GROUP BY). Use `COALESCE(SUM(x), 0)` when you need 0.

</details>

**G0937. What does `AVG(col)` divide by when col has NULLs?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

By the number of non-NULL values. If NULL should mean 0, use `AVG(COALESCE(col, 0))`.

</details>

**G0938. What does GROUP BY do with NULL keys?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

All NULLs form one group (GROUP BY, DISTINCT and UNION treat NULLs as not distinct), even though `NULL = NULL` is unknown in WHERE.

</details>

**G0939. Why does `SELECT category, name, MAX(price) FROM products GROUP BY category` fail on PostgreSQL?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

`name` is neither grouped nor aggregated, so it has no single value per group. SQLite allows it (and picks the row with the MAX for a lone MAX/MIN); PostgreSQL, Oracle, SQL Server and MySQL with ONLY_FULL_GROUP_BY reject it.

</details>

**G0940. `a = 1 OR b = 2 AND c = 3` means?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

`a = 1 OR (b = 2 AND c = 3)`, because AND binds tighter. Bracket every OR mixed with AND.

</details>

**G0941. Is `BETWEEN 10 AND 20` inclusive?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

Yes, both ends: `>= 10 AND <= 20`. On timestamps use a half-open range (`>= '2025-09-01' AND < '2025-10-01'`) so the last day's afternoon isn't lost.

</details>

**G0942. What is `5 / 2` in SQLite and PostgreSQL, and in MySQL?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

2 (integer division) in SQLite, PostgreSQL and SQL Server; 2.5000 in MySQL (2.5 in Oracle). Write `5 / 2.0` or CAST for a fraction.

</details>

**G0943. Where do NULLs sort in `ORDER BY col ASC`?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

First in SQLite and MySQL, last in PostgreSQL and Oracle. Say it explicitly with `NULLS FIRST/LAST` where supported.

</details>

**G0944. Why must a paged query's ORDER BY end with a unique column?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

Tied rows can come back in a different order on each request, so a row can appear on two pages or on none. Add the primary key as the last sort key.

</details>

**G0945. How do you count several statuses in one row per group?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

Conditional aggregation: `SUM(CASE WHEN status = 'paid' THEN 1 ELSE 0 END)`, or `COUNT(*) FILTER (WHERE status = 'paid')` on PostgreSQL/SQLite.

</details>

**G0946. What does `CASE` return when no WHEN matches and there's no ELSE?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

NULL. The first matching WHEN wins, so put the most specific condition first.

</details>

**G0947. Second-highest salary, handling ties?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

`SELECT MAX(salary) FROM employees WHERE salary < (SELECT MAX(salary) FROM employees)`, or `SELECT DISTINCT salary … ORDER BY salary DESC LIMIT 1 OFFSET 1`.

</details>

**G0948. Why is `x NOT IN (1, NULL)` never true?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

It means `x <> 1 AND x <> NULL`; the second part is unknown, so the whole condition is never true.

</details>

**G0949. Why store money as integer cents (or DECIMAL), not REAL/DOUBLE?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

Binary floating point can't represent most decimal amounts exactly (0.1 + 0.2 ≠ 0.3), so sums drift. Integer minor units or DECIMAL(p, s) are exact.

</details>

**G0950. Why prefer filtering and grouping in SQL over loading rows and using Java streams?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

The database sends back only the few result rows instead of the whole table, can use indexes, and avoids memory blow-ups in the JVM.

</details>

**G0951. How do you get page n of size s?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

`ORDER BY <stable keys> LIMIT s OFFSET (n - 1) * s`. Deep OFFSETs are slow; keyset paging (`WHERE id > :last ORDER BY id LIMIT s`) scales.

</details>

**G0952. `SUM(qty) * unit_price` vs `SUM(qty * unit_price)` for revenue?**  
`Backend · Day 1` · session 21
<details><summary>Answer</summary>

Only `SUM(qty * unit_price)` is right when lines have different (discounted) prices; the other isn't even valid without grouping by unit_price.

</details>


### Backend Day 2: Joins and subqueries

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 21_

**G0953. INNER vs LEFT vs RIGHT vs FULL OUTER JOIN?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

INNER keeps matching pairs; LEFT keeps every left row (right columns NULL when unmatched); RIGHT is LEFT with the tables swapped; FULL keeps unmatched rows from both sides.

</details>

**G0954. Why does an inner join between orders and customers drop the guest order?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

Its customer_id is NULL, and `NULL = c.id` is never true, so it has no partner.

</details>

**G0955. After `customers LEFT JOIN orders`, why is `COUNT(*)` wrong for "orders per customer"?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

A customer with no orders still produces one padded row, so COUNT(*) says 1. Count the right table's key: `COUNT(o.id)`.

</details>

**G0956. Why does `LEFT JOIN orders o … WHERE o.status = 'paid'` lose customers?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

WHERE runs after the join; padded rows have `o.status` NULL, so they're dropped, turning it into an inner join. Put the condition in ON.

</details>

**G0957. Rule for where join conditions go?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

Conditions on the optional (right) table go in ON; conditions on the kept (left) table go in WHERE.

</details>

**G0958. Customers with no orders: three ways, and which one to avoid?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

`NOT EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = c.id)`; `LEFT JOIN … WHERE o.id IS NULL`; `NOT IN (SELECT customer_id …)`. Avoid NOT IN when the column can be NULL.

</details>

**G0959. Why does `id NOT IN (SELECT customer_id FROM orders)` return nothing in the shop DB?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

The guest order puts NULL in the list; `x <> NULL` is unknown, so NOT IN is never true.

</details>

**G0960. What is the fan-out problem?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

Joining a parent to two child tables (lines and payments) pairs every line with every payment, so SUMs are multiplied. Pre-aggregate each child in a subquery/CTE, then join.

</details>

**G0961. After joining orders to their lines, how do you count orders per customer?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

`COUNT(DISTINCT o.id)`, because each order now appears once per line.

</details>

**G0962. `IN` vs `EXISTS`?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

Both are semi-joins (each outer row at most once) and usually get the same plan; EXISTS stops at the first match. Their negations differ: NOT IN breaks on NULL, NOT EXISTS doesn't.

</details>

**G0963. What is a correlated subquery?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

A subquery that references the outer row, so it's logically re-evaluated per row, e.g. comparing a product with its own category's average.

</details>

**G0964. How do you list each employee's manager?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

Self join: `FROM employees e LEFT JOIN employees m ON m.id = e.manager_id`; LEFT keeps the top boss.

</details>

**G0965. How do you list unordered pairs of customers in the same city?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

`JOIN customers b ON b.city = a.city AND a.id < b.id`; `<` removes self-pairs and mirror duplicates.

</details>

**G0966. Top row per group, exactly one even with ties?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

`ROW_NUMBER() OVER (PARTITION BY g ORDER BY x DESC, id)` in a derived table or CTE, keep `rn = 1`. A join to `MAX` returns all ties and drops a NULL group.

</details>

**G0967. ROW_NUMBER vs RANK vs DENSE_RANK on salaries 300, 180, 180, 95?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

ROW_NUMBER 1,2,3,4 (ties in arbitrary order); RANK 1,2,2,4; DENSE_RANK 1,2,2,3.

</details>

**G0968. What does `WITH RECURSIVE` do?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

Runs the anchor query, then repeatedly runs the recursive part on the rows added last, until it adds nothing; used to walk hierarchies and graphs (guard against cycles).

</details>

**G0969. `UNION` vs `UNION ALL` vs `INTERSECT` vs `EXCEPT`?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

UNION ALL stacks all rows; UNION removes duplicates; INTERSECT keeps rows in both; EXCEPT keeps rows only in the first (Oracle: MINUS). Columns match by position.

</details>

**G0970. Nested loop vs hash vs sort-merge join?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

Nested loop: for each outer row find matches (fast with an index on the inner side). Hash: build a hash table on one side, probe with the other, O(n + m). Sort-merge: sort both by key, walk together.

</details>

**G0971. In SQLite's plan, what does `SEARCH c USING INTEGER PRIMARY KEY` mean in a join?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

An index nested loop: for each outer row, a B-tree lookup by primary key instead of a scan.

</details>

**G0972. (Joins and subqueries) Which database lacks FULL OUTER JOIN, and how do you emulate it?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

MySQL. `A LEFT JOIN B … UNION ALL` the B rows with no match (`B LEFT JOIN A … WHERE A.key IS NULL`).

</details>

**G0973. Why avoid NATURAL JOIN?**  
`Backend · Day 2` · session 21
<details><summary>Answer</summary>

It joins on every equally named column, so adding a column like created_at to both tables silently changes the join. Use explicit ON.

</details>


### Backend Day 3: Indexes and B-trees

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 22_

**G0974. (Indexes and B-trees) What is an index, in one sentence, and what does it cost?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

A separate sorted structure (a B+tree) of column values pointing back to rows, so lookups read 3–4 pages instead of the whole table; it costs storage and slows every insert, delete and update of indexed columns.

</details>

**G0975. Scan vs search in an SQLite plan?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

`SCAN t` reads every row; `SEARCH t USING INDEX i (col=?)` walks the B-tree to the first match and reads forward. `USING COVERING INDEX` means the table wasn't touched at all.

</details>

**G0976. Which conditions can a B-tree index serve?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

`=`, `<`, `>`, `BETWEEN`, `IN`, prefix `LIKE 'ab%'` (with a matching collation), `ORDER BY` and `MIN`/`MAX` on its columns, and join lookups.

</details>

**G0977. The leftmost-prefix rule?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

An index on (a, b, c) is sorted by a, then b, then c, so it seeks on a, (a, b) or (a, b, c), with a range allowed on the last column used, but not on b or c alone.

</details>

**G0978. How do you order the columns of a composite index?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

Equality columns first, then the range or ORDER BY column. Example: (status, order_date) for `status = ? AND order_date > ?`.

</details>

**G0979. What is a covering index?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

An index containing every column the query reads, so it's answered from the index alone (an index-only scan). PostgreSQL can add non-key columns with `INCLUDE`.

</details>

**G0980. What makes a condition non-sargable? Give three examples.**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

Anything that hides the bare column: `substr(order_date, 1, 7) = '2025-09'`, `lower(email) = ?`, `price * 1.18 > ?`, a leading wildcard `LIKE '%x'`, or a type conversion.

</details>

**G0981. Fix `WHERE substr(order_date, 1, 7) = '2025-11'`.**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

Use a half-open range on the bare column: `order_date >= '2025-11-01' AND order_date < '2025-12-01'`, or create an expression index on the substr.

</details>

**G0982. Why doesn't SQLite's `LIKE 'La%'` use a normal index?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

SQLite's LIKE is case-insensitive and the default index is binary (case-sensitive). Use `GLOB 'La*'`, the range `name >= 'La' AND name < 'Lb'`, or a `COLLATE NOCASE` index.

</details>

**G0983. Clustered vs secondary index?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

Clustered: the table rows themselves are stored in key order (InnoDB primary key, SQLite rowid), so there's only one. Secondary: a separate tree of key → row locator (rowid in SQLite, primary key in InnoDB, ctid in PostgreSQL).

</details>

**G0984. Does a unique index allow several NULLs?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

Yes in SQLite, PostgreSQL and MySQL, because NULLs aren't equal to each other. PostgreSQL 15+ can forbid it with `NULLS NOT DISTINCT`.

</details>

**G0985. Why might the planner ignore a perfectly good index?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

The condition matches a big fraction of rows (a scan is cheaper than many lookups), statistics are stale or average-only on skewed data, or the condition isn't sargable or isn't the leftmost prefix.

</details>

**G0986. What does `ANALYZE` do, and what went wrong with skewed status data in SQLite?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

It collects statistics for the planner. Without histograms (no STAT4), SQLite saw "100,000 rows per status on average" and scanned for the rare 'refunded' value too. A partial index `WHERE status = 'refunded'` fixed it.

</details>

**G0987. (Indexes and B-trees) Why is deep OFFSET slow, and what replaces it?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

OFFSET n must walk and discard n rows. Keyset pagination `WHERE (date, id) < (:last_date, :last_id) ORDER BY date DESC, id DESC LIMIT k` seeks straight to the page (about 5.7 ms vs 0.006 ms at offset 900,000 on 1M rows).

</details>

**G0988. Why B-trees and not binary trees for databases?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

Disks read whole pages. A B-tree packs hundreds of keys per page, so 1M keys need 3 levels instead of about 20 for a binary tree; levels ≈ log_fanout(N).

</details>

**G0989. B-tree vs B+tree?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

A B+tree keeps all entries in linked leaves and uses inner pages only to route, which gives higher fan-out and cheap range scans. Databases use B+trees.

</details>

**G0990. What happens when a leaf page overflows? And an inner page?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

A leaf splits in half and COPIES the first key of the right half up as a separator. An inner page splits and MOVES its middle key up. When the root splits, a new root is created: the tree grows only at the top, so all leaves stay at the same depth.

</details>

**G0991. Height of a packed B+tree with 100 entries per leaf and 200 children per inner page, for 4M and 5M keys?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

4,000,000 keys fit exactly in 3 levels (200 × 200 × 100). 5,000,000 needs 50,000 leaves → 250 → 2 → 1 = 4 levels.

</details>

**G0992. How full are leaves after sequential vs random inserts with a split-in-half rule?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

Sequential: about 50 % (each left half is never touched again). Random: about 70 % (ln 2 ≈ 69 %). Real engines special-case appends to keep them nearly full.

</details>

**G0993. Why are random UUID primary keys slow in InnoDB?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

The table is clustered by the primary key, so random keys insert into random pages: more page splits, half-empty pages and poor caching. Every secondary index also stores the long key. Prefer time-ordered ids (UUIDv7, ULID, sequences).

</details>

**G0994. How do you add an index to a busy PostgreSQL table safely?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

`CREATE INDEX CONCURRENTLY` (no write lock; slower; not inside a transaction block; check for an INVALID index if it fails). MySQL: online DDL; Oracle: `ONLINE`.

</details>

**G0995. What did dbstat show for a 1M-row SQLite index?**  
`Backend · Day 3` · session 22
<details><summary>Answer</summary>

3 levels: a root with 10 entries, 12 inner pages and 2,763 leaves of about 360 entries each (4 KB pages), so about 11 MB.

</details>


### Backend Day 4: Transactions, ACID and isolation

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 22_

**G0996. What does each letter of ACID promise?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Atomicity: all or nothing. Consistency: declared constraints hold after every transaction. Isolation: concurrent transactions don't see each other's partial work. Durability: committed data survives a crash.

</details>

**G0997. What's the default commit mode in most databases and in JDBC?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Autocommit: every statement is its own transaction unless you BEGIN (or call setAutoCommit(false) in JDBC). Oracle's SQL*Plus is the exception: it opens a transaction implicitly.

</details>

**G0998. A statement fails inside a transaction. What happens in SQLite/MySQL vs PostgreSQL?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

SQLite, MySQL and Oracle undo just that statement and keep the transaction open (you must ROLLBACK or fix it). PostgreSQL marks the whole transaction aborted and accepts only ROLLBACK or ROLLBACK TO SAVEPOINT.

</details>

**G0999. What does ROLLBACK TO SAVEPOINT s do?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

It undoes the work after the savepoint, keeps the earlier work and keeps the transaction open. RELEASE s forgets the savepoint. It's how "nested transactions" (Spring NESTED) work.

</details>

**G1000. SQLite consistency trap?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Foreign keys aren't enforced unless `PRAGMA foreign_keys = ON` is run on each connection.

</details>

**G1001. How is durability achieved?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Write-ahead logging: the log (WAL/redo) is fsynced before COMMIT returns; after a crash, recovery redoes committed work and undoes uncommitted work. SQLite's rollback journal restores the original pages from a "hot" journal.

</details>

**G1002. Name the five concurrency anomalies.**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Dirty read, non-repeatable read, phantom, lost update, write skew.

</details>

**G1003. Standard isolation levels and what each still allows?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Read Uncommitted: dirty reads. Read Committed: non-repeatable reads and phantoms. Repeatable Read: phantoms (in the standard). Serializable: nothing.

</details>

**G1004. Default isolation of PostgreSQL, MySQL InnoDB, Oracle and SQLite?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

PostgreSQL: Read Committed. MySQL InnoDB: Repeatable Read. Oracle: Read Committed. SQLite: Serializable (one writer at a time).

</details>

**G1005. Read Committed vs snapshot isolation in one sentence?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Read Committed shows the latest committed data at each statement; snapshot isolation shows the data committed before the transaction's first read, for the whole transaction.

</details>

**G1006. What is a lost update? Give the four fixes.**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Two read-modify-writes overwrite each other. Fixes: an atomic `SET x = x - 1 WHERE x >= 1` (check the row count), `SELECT … FOR UPDATE`, a version column with `WHERE version = ?`, or Serializable with retry.

</details>

**G1007. Optimistic vs pessimistic locking: when to use each?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Pessimistic (FOR UPDATE) locks before reading, so others wait; use it under high contention. Optimistic (a version check) doesn't lock and retries on 0 rows; use it when conflicts are rare or there's user think time (JPA @Version).

</details>

**G1008. (Transactions, ACID and isolation) What is write skew, and which levels allow it?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Two transactions read overlapping data and write different rows, together breaking a rule (two doctors go off call). Read Committed and snapshot isolation (PostgreSQL RR, Oracle Serializable) allow it; PostgreSQL SERIALIZABLE (SSI) and SQLite prevent it.

</details>

**G1009. Why must code using Serializable / Repeatable Read retry?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

The database aborts conflicting transactions (SQLSTATE 40001, SQLITE_BUSY_SNAPSHOT); the whole transaction must be re-run from its first read.

</details>

**G1010. What is MVCC?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Writers add new row versions; readers see the versions committed before their snapshot, so readers and writers don't block each other. Old versions are cleaned up later (PostgreSQL VACUUM, InnoDB undo purge).

</details>

**G1011. How does snapshot isolation stop a lost update?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

First-committer-wins (PostgreSQL: first-updater-wins). If a row you wrote was committed by someone else after your snapshot, your transaction is aborted.

</details>

**G1012. (Transactions, ACID and isolation) What is a deadlock, and how do you prevent it?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

A cycle of transactions each waiting for a lock another holds; the database aborts a victim. Prevent it by locking rows in one global order (for example by id), keeping transactions short and retrying victims.

</details>

**G1013. How does SQLite behave with two writers?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Only one writer at a time. A second BEGIN IMMEDIATE gets "database is locked" (SQLITE_BUSY), and a stale snapshot trying to write gets SQLITE_BUSY_SNAPSHOT. Use WAL, a busy timeout and BEGIN IMMEDIATE for read-then-write.

</details>

**G1014. What is SELECT … FOR UPDATE SKIP LOCKED for?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Work queues: each worker locks a different unclaimed row instead of waiting on rows other workers hold (PostgreSQL 9.5+, MySQL 8+, Oracle).

</details>

**G1015. How do you make a retried request safe?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Use an idempotency key from the client plus a unique constraint: `INSERT … ON CONFLICT (key) DO NOTHING` (PostgreSQL/SQLite) or INSERT IGNORE / ON DUPLICATE KEY (MySQL).

</details>

**G1016. Why keep external calls out of transactions?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

Locks and connections are held while waiting on the network, and an email or charge can't be rolled back. Commit first, then do side effects (an outbox table makes them reliable).

</details>

**G1017. How many sales were lost by naive read-then-write with 8 Java threads x 50,000?**  
`Backend · Day 4` · session 22
<details><summary>Answer</summary>

About 317,000–321,000 of 400,000 over three runs; the compareAndSet version check and synchronized versions both ended at exactly 0 stock.

</details>


### Backend Day 5: JDBC

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 23_

**G1018. What are the five steps of every JDBC call?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Connect (DriverManager or, in real services, a pooled DataSource) → prepare a statement → bind the values → execute → read the results and close everything, using try-with-resources.

</details>

**G1019. How does DriverManager find a driver without Class.forName?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Since JDBC 4, it uses ServiceLoader. Each driver jar lists its class in META-INF/services/java.sql.Driver, and DriverManager asks each driver whether it accepts the URL. "No suitable driver" means the jar is missing or the URL prefix is wrong.

</details>

**G1020. Why does a PreparedStatement stop SQL injection?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

The SQL text with `?` is fixed before any user data arrives. Values are sent separately and are always treated as data, never parsed as SQL, so `x' OR '1'='1` is just a strange name.

</details>

**G1021. Can you bind a table name, column name or ORDER BY direction with `?`**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

No. Placeholders are only for values. Identifiers must be picked from an allow-list in code (for example a switch from "price" to the column name), never concatenated from input.

</details>

**G1022. Are JDBC parameter and column indexes 0-based or 1-based?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

1-based: `setString(1, …)` binds the first `?`, and `getString(1)` reads the first column. Reading by label (`getString("name")`) is clearer.

</details>

**G1023. What does `rs.getInt("x")` return when x is SQL NULL?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

0, which is indistinguishable from a real 0. Call `rs.wasNull()` right after, or use `getObject("x", Integer.class)`, which returns null.

</details>

**G1024. How do you bind a NULL parameter?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

`ps.setNull(i, Types.INTEGER)` (or `setObject(i, null)`). And remember that `WHERE col = ?` with null matches nothing; use `IS NULL` or `IS NOT DISTINCT FROM`.

</details>

**G1025. (JDBC) What does executeUpdate return, and why check it?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

The number of rows changed. 0 means your WHERE matched nothing: wrong id, already deleted, or a stale version in optimistic locking. Ignoring it hides lost updates.

</details>

**G1026. How do you get an auto-generated id back after an INSERT?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Pass `Statement.RETURN_GENERATED_KEYS` to `prepareStatement` and read `ps.getGeneratedKeys()` after executing. PostgreSQL can also use `INSERT ... RETURNING id` with executeQuery.

</details>

**G1027. What's the standard transaction shape in JDBC?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

`c.setAutoCommit(false)`; do the work; `c.commit()`. In `catch`, call `c.rollback()` and rethrow. In `finally`, call `c.setAutoCommit(true)` (the pool may hand this connection to someone else next).

</details>

**G1028. Why roll back before restoring autocommit, not just call setAutoCommit(true)?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

The JDBC spec says turning autocommit back on mid-transaction commits the pending work. After an error that would save half a transaction. Roll back first.

</details>

**G1029. What happens to uncommitted work when a connection is closed?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

The spec leaves it to the driver. Most roll back (the teaching driver does), but Oracle commits. Never rely on it: commit or roll back explicitly.

</details>

**G1030. How do you undo only part of a JDBC transaction?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

`Savepoint sp = c.setSavepoint()`; later `c.rollback(sp)` undoes the work after it and keeps the earlier work and the transaction.

</details>

**G1031. (JDBC) Why is inserting 1,000 rows slow in autocommit mode, and what fixes it?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Each row is its own transaction with its own disk sync. One transaction plus `addBatch`/`executeBatch` fixes it. On this machine: 345–575 ms in autocommit vs 23–28 ms in one transaction.

</details>

**G1032. What does executeBatch return?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

An int[] with one row count per batched statement (or SUCCESS_NO_INFO = -2). If one fails, it throws BatchUpdateException; getUpdateCounts() shows what ran.

</details>

**G1033. How do you implement optimistic locking in JDBC?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Read the row with its version. `UPDATE ... SET ..., version = version + 1 WHERE id = ? AND version = ?`. If executeUpdate returns 0, someone changed it: re-read and retry (with a limit) or report a conflict.

</details>

**G1034. Which SQLException should a retry helper retry?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Transient failures: SQLState class 40 (40001 serialization failure, 40P01 deadlock in PostgreSQL) or SQLTransientException. Retry the whole transaction with a cap and backoff. Never retry constraint violations (class 23) or syntax errors (42).

</details>

**G1035. Why use a connection pool?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Opening a connection costs a network handshake, authentication and a server process or thread. A pool (HikariCP) keeps some open and lends them out. `close()` returns the connection to the pool instead of closing it.

</details>

**G1036. How big should a connection pool be?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Small. HikariCP's rule of thumb is about CPU cores × 2 + disks on the database side, often 10–20 for a whole service. A bigger pool only adds contention in the database.

</details>

**G1037. (JDBC) What is a connection leak and how do you catch it?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Borrowing a connection without closing it. After maximumPoolSize leaks, every request waits and times out. Use try-with-resources; Hikari's leakDetectionThreshold logs where the leaked connection was borrowed.

</details>

**G1038. What is the N+1 query problem?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

Loading a list with one query, then running one more query per row (for example customers, then orders per customer). The fix is one JOIN or one `IN (...)` query, then grouping in Java. ORMs cause it through lazy loading.

</details>

**G1039. What do Spring JdbcTemplate, JPA/Hibernate, jOOQ and MyBatis have in common?**  
`Backend · Day 5` · session 23
<details><summary>Answer</summary>

They all run on JDBC. They remove boilerplate (mapping, closing, exception translation), but the same rules about transactions, pools, NULLs and N+1 still apply underneath.

</details>


### Backend Day 6: How the web works

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 23_

**G1040. What are the parts of an HTTP/1.1 request and response?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

Request: a request line (method, target, version), `Name: value` headers, a blank line (CRLF CRLF), then an optional body. Response: a status line (version, code, reason), headers, a blank line, then the body. `Content-Length` counts body bytes.

</details>

**G1041. What do "safe" and "idempotent" mean, and which methods are which?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

Safe means no state change (GET, HEAD, OPTIONS). Idempotent means repeating it leaves the same state as doing it once (the safe ones plus PUT and DELETE). POST and PATCH aren't guaranteed idempotent.

</details>

**G1042. PUT vs POST vs PATCH?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

POST creates under a collection (the server picks the id) or triggers an action. PUT replaces the whole resource at a known URL (idempotent). PATCH changes some fields.

</details>

**G1043. Is DELETE idempotent if the second call returns 404?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

Yes. Idempotency is about the server's state, not the response: after one or two deletes the resource is gone either way.

</details>

**G1044. What should a successful POST that creates something return?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

201 Created with a `Location` header pointing to the new resource (e.g. `/tasks/8`), usually with the created representation or its id in the body.

</details>

**G1045. 401 vs 403?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

401: not authenticated (missing or bad credentials), sent with a `WWW-Authenticate` challenge. 403: authenticated, but not allowed; logging in again won't help.

</details>

**G1046. (How the web works) When do you use 405, and what must it include?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

When the URL exists but doesn't support the method. It must include an `Allow` header listing the supported methods.

</details>

**G1047. 400 vs 409 vs 422?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

400: a malformed request (bad JSON, wrong types). 422: well-formed but fails business validation (many APIs use 400 for both, consistently). 409: conflicts with the current state (a duplicate email, an invalid workflow step).

</details>

**G1048. (How the web works) What do 304 and 412 mean, and which headers trigger them?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

304 Not Modified: `If-None-Match` matched the current ETag on a GET, so the cached copy is still valid. 412 Precondition Failed: `If-Match` didn't match on a write, meaning someone else changed the resource (optimistic locking over HTTP).

</details>

**G1049. Does Java's HttpClient follow redirects by default?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

No. The default is `Redirect.NEVER`, so you get the 3xx with a `Location` header. Use `HttpClient.newBuilder().followRedirects(Redirect.NORMAL)`.

</details>

**G1050. What happens if a handler on the JDK's HttpServer throws without sending a response?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

The connection is dropped. The client got `IOException: HTTP/1.1 header parser received no bytes`, with no status code at all. Wrap handlers so unexpected errors become a generic 500.

</details>

**G1051. Why must Content-Length be computed from bytes?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

It counts bytes on the wire. `String.length()` counts UTF-16 units, so ₹ (3 UTF-8 bytes) or emoji (4 bytes, 2 chars) make it too small, and the body gets truncated.

</details>

**G1052. What do Accept, Content-Type, 406 and 415 have to do with each other?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

`Accept` lists the response types the client can read (with q weights); the server picks one and labels it with `Content-Type`. 406: it can't produce any acceptable type. 415: the request body's `Content-Type` isn't supported.

</details>

**G1053. Which Set-Cookie attributes should a session cookie have, and why?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

`HttpOnly` (scripts can't read it, so XSS can't steal it), `Secure` (HTTPS only), `SameSite=Lax/Strict` (not sent on cross-site requests, which blocks most CSRF), a narrow `Path` and a sensible `Max-Age`.

</details>

**G1054. (How the web works) What's in a JWT, and is it encrypted?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

`header.payload.signature`, each part base64url-encoded. The payload's claims (sub, exp, iss, aud…) are readable by anyone: a signed JWT isn't encrypted. The signature (HMAC or RSA/EC) only proves nobody changed it.

</details>

**G1055. How should a server verify a JWT?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

Check the algorithm against a fixed allow-list (reject `none` and unexpected algorithms), verify the signature in constant time, then check `exp`, `nbf`, `iss` and `aud`. Only then trust the claims.

</details>

**G1056. Cookies + sessions vs bearer JWTs: the key trade-offs?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

Sessions: easy instant logout, a server-side store, CSRF risk, and `HttpOnly` protects them. JWTs: stateless and verifiable anywhere, no CSRF from the header itself, hard to revoke, and risky in localStorage. Common pairing: a short access JWT plus a refresh token in an HttpOnly cookie.

</details>

**G1057. Does CORS protect an API?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

No. Browsers enforce it, to stop a page on another origin reading responses. Non-browser clients ignore it. Authenticate and authorise every request; answer preflight `OPTIONS` with an origin allow-list.

</details>

**G1058. Name five REST design rules.**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

Plural nouns for resources (`/tasks/7`); methods as verbs; query parameters for filters, sorting and paging (with a max limit); correct status codes with one error shape (problem+json); versioning (`/v1`) and only additive changes; idempotency keys for retried POSTs.

</details>

**G1059. Why does the server's thread model matter?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

Handlers mostly wait on databases and other services. Measured here, 20 requests that each take 100 ms needed 2.1 s on the JDK server's default single thread, 0.5 s on 4 threads and 0.11 s on virtual threads.

</details>

**G1060. HTTP/1.1 vs HTTP/2 vs HTTP/3 in one line each?**  
`Backend · Day 6` · session 23
<details><summary>Answer</summary>

1.1: text, one request at a time per connection. 2: binary frames, many streams over one TCP connection, compressed headers. 3: the same over QUIC (UDP) with TLS 1.3 built in, so one lost packet doesn't stall other streams.

</details>


### Backend Day 7: A mini REST API in plain Java

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 24_

**G1061. What does each of the three layers do, and what must each not know?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

Controller: HTTP in and out (path, method, headers, status, JSON text), no business rules. Service: the rules (validation, defaults, merging, versions), no HTTP. Repository: storing and finding objects, no rules and no HTTP. Wiring connects them through constructors (dependency injection).

</details>

**G1062. Why does `createContext("/tasks", handler)` need an exact path check inside the handler?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

The JDK's contexts are prefix matches: `/tasks`, `/tasks/7`, `/tasksx` and `/tasks/7/extra` all reach the handler. The controller must check the exact shape (e.g. `/tasks/[1-9][0-9]{0,17}`) and answer 404 otherwise.

</details>

**G1063. How does a hand-written JSON parser decide what comes next?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

By the first character at the cursor: `{` object, `[` array, `"` string, `-` or a digit number, `t`/`f`/`n` a literal; anything else is an error. Each kind has a function that consumes exactly its characters, and after the value only whitespace may remain.

</details>

**G1064. Name five things a strict JSON parser rejects.**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

Trailing commas, leading zeros (`01`), `1.` / `.5` / `1e`, raw control characters inside strings, unknown escapes like `\x`, single quotes, `NaN`/`Infinity`, junk after the value, and duplicate keys (a choice, for safety).

</details>

**G1065. Why reject duplicate JSON keys?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

The standard doesn't say which value wins and parsers differ (first vs last). If a gateway and a service disagree, `{"role":"user","role":"admin"}` can pass one check and be used differently by the other.

</details>

**G1066. Which characters must a JSON writer escape?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

`"` and `\`, plus every control character below 32 (`\n \r \t \b \f`, others as `\u00XX`). Everything else, including `/`, `é`, `₹` and emoji, may appear as is in UTF-8.

</details>

**G1067. Why collect all validation errors instead of throwing at the first?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

The client can fix everything in one round trip, and a fixed check order (unknown fields, then each field in order) makes the error list predictable for clients and tests.

</details>

**G1068. (A mini REST API in plain Java) What is problem+json, and which members does it have?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

RFC 9457's error format, sent as `application/problem+json`: `type` (a URL or `about:blank`), `title`, `status`, `detail`, `instance`, plus extensions such as our `errors` list of `{field, message}`.

</details>

**G1069. In what order does Day 7's API check a PUT, and why does the order matter?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

Media type (415), JSON syntax (400), If-Match shape (400), body is an object (400), field validation (400), task exists (404), version current (412). The order is part of the contract: a client with several problems always gets the same answer.

</details>

**G1070. PUT vs merge PATCH: what happens to a field you don't send, and to one you send as null?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

PUT: an unsent field resets to its default; `null` sets an optional field to null. Merge PATCH (RFC 7396): an unsent field is unchanged; `null` removes it (allowed for optional fields, an error for required ones like `title`).

</details>

**G1071. How do ETag and If-Match stop lost updates in the lab?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

Each task has a version, sent as `ETag: "vN"`. A client sends `If-Match: "vN"` with PUT/PATCH; the repository saves only if the stored version is still N (compare-and-set) and bumps it, otherwise it answers 412 with the current ETag.

</details>

**G1072. Why must HEAD and OPTIONS be handled, and how?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

HTTP requires HEAD wherever GET works: same status and headers, no body, and `Content-Length` showing the GET size. OPTIONS answers 204 with `Allow`. Day 7's first version returned 405 for HEAD; random testing found it.

</details>

**G1073. (A mini REST API in plain Java) How does keyset paging work in the lab, and why is it better than offset?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

`?after=N&limit=L` returns up to L tasks with id > N, plus `next` = the last id if more remain (null otherwise). Deleting or inserting rows between pages doesn't skip or repeat items, and in SQL `WHERE id > ? ORDER BY id LIMIT ?` stays fast at any depth.

</details>

**G1074. Why does `?after=+2` give 400?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

In a query string `+` means a space, so the value decodes to `" 2"`, which isn't a number. A literal plus must be sent as `%2B`.

</details>

**G1075. How do you limit the size of a request body safely?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

Read at most `MAX + 1` bytes (`readNBytes(MAX + 1)`). If you got more than MAX, answer 413. Never `readAllBytes()` on untrusted input.

</details>

**G1076. (A mini REST API in plain Java) What is model-based testing, and what did it check in Day 7?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

Writing an independent, simpler model of the rules (here in Python) and comparing it with the real system on random operation sequences. 20,696 random requests matched in status, headers and bodies, and it found the HEAD bug and a bug in the model itself.

</details>

**G1077. Why plant bugs (mutants) in code that already passes its tests?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

To prove the tests can fail. In Day 7, three of four mutants were caught at once; the fourth (PATCH ignoring null) was only caught after the random generator was improved.

</details>

**G1078. Why did every response with a body take ~45 ms on localhost?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

Nagle's algorithm held back the body (the second small write) until the headers were ACKed, and the client delayed its ACK by up to 40 ms. Bodyless 304s were fast. `-Dsun.net.httpserver.nodelay=true` (TCP_NODELAY) cut it to ~3 ms.

</details>

**G1079. What does an Idempotency-Key store remember, and what if the same key comes with a different body?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

The key, the request body (or its hash) and the response. The same key and body replay the stored response without creating anything; the same key with a different body is refused (422). Keys expire after a set time.

</details>

**G1080. What do 412 and 428 mean for updates?**  
`Backend · Day 7` · session 24
<details><summary>Answer</summary>

412 Precondition Failed: the `If-Match` tag didn't match the current version (or `If-None-Match: *` found an existing resource). 428 Precondition Required: the server insists on `If-Match` and the client didn't send one.

</details>


### Backend Day 8: Maven, Gradle and project structure

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 24_

**G1081. Which steps does a build tool automate that you'd otherwise do by hand?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Downloading dependencies (and their dependencies), compiling main and test code with the right classpaths, copying resources, running tests, packaging a jar or war, and installing or publishing it. Day 8's `BuildByHand` did these with `javac`, `jar` and `java` to show what's underneath.

</details>

**G1082. What is "convention over configuration" in a Maven or Gradle project?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

A standard layout that the tools assume without being told: `src/main/java`, `src/main/resources`, `src/test/java`, `src/test/resources`, and output in `target/` (Maven) or `build/` (Gradle). You configure only what differs.

</details>

**G1083. What are a dependency's coordinates, and where does `com.shop:shop-api:1.4.0` live in a repository?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

`groupId:artifactId:version` (optionally packaging and classifier). The groupId's dots become folders: `com/shop/shop-api/1.4.0/shop-api-1.4.0.jar` (with a classifier: `shop-api-1.4.0-sources.jar`).

</details>

**G1084. What does `1.4.0-SNAPSHOT` mean, and why must a release never depend on one?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

"The code that will become 1.4.0": its content changes on every build. A release that depends on it would give different code on different days for the same version number, so builds aren't repeatable.

</details>

**G1085. How does Maven order versions? Give three examples that text ordering gets wrong.**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Item by item: numbers numerically, qualifiers by rank alpha < beta < milestone < rc < snapshot < release < sp, unknown qualifiers after known ones, and a number beats a qualifier. Text gets `1.10` vs `1.9`, `1.0-alpha` vs `1.0-SNAPSHOT` (lower-case sorts after upper-case) and `1.0.1` vs `1.0-sp1` wrong.

</details>

**G1086. What does the version range `[1.0,2.0)` mean, and why do most teams avoid ranges?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

At least 1.0 and below 2.0. The resolved version depends on what's published on the day, so the same build can produce different results; teams pin exact versions instead.

</details>

**G1087. Name Maven's main scopes and where each puts a jar.**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

`compile` (default): compile, test and runtime classpaths, packaged. `provided`: compile and test only, expected from the runtime (e.g. the servlet API). `runtime`: test and runtime, not compile (e.g. a JDBC driver). `test`: test classpath only. Gradle's equivalents: `implementation`, `compileOnly`, `runtimeOnly`, `testImplementation`.

</details>

**G1088. Maven and Gradle meet two versions of the same library in a graph. Which does each pick?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Maven: the nearest to your project in the tree, ties broken by declaration order (and a losing version's own dependencies are not expanded). Gradle: the highest version requested anywhere, recomputed until nothing changes. The same graph can give different versions.

</details>

**G1089. How do you force a version of a transitive dependency?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Maven: declare it in `dependencyManagement` (or import a BOM), or declare it directly so it's nearest; exclusions remove a branch. Gradle: a constraint, a platform/BOM, or `strictly`. Then check the tree (`mvn dependency:tree`, `gradle dependencies`).

</details>

**G1090. What is a BOM?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

A "bill of materials": a POM that lists tested versions for a family of libraries (e.g. Spring Boot's or Jackson's). Importing it lets you declare those dependencies without versions, and they stay consistent with each other.

</details>

**G1091. What's the difference between a Maven phase and a goal?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

A phase is a named step in a fixed lifecycle (validate, compile, test, package, verify, install, deploy); a goal is real work done by a plugin (`compiler:compile`, `surefire:test`). Goals are bound to phases, and running a phase runs every earlier phase and their goals.

</details>

**G1092. What do `mvn install` and `mvn package install` run?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

`install` runs validate → compile → test → package → verify → install, with their bound goals, so tests run too. `package install` runs the prefix up to package, then the whole prefix up to install again, so packaging happens twice.

</details>

**G1093. How does Gradle decide the order of tasks?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Tasks declare dependencies, forming a directed acyclic graph; Gradle runs only the tasks needed for the requested one, each after its dependencies (a topological order). A cycle is reported as a circular dependency error.

</details>

**G1094. What makes a Gradle task "UP-TO-DATE"?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Its inputs (files, properties) and outputs are fingerprinted; if they match the previous run, the task is skipped. A change re-runs that task and, through its outputs, the tasks that depend on it, nothing else.

</details>

**G1095. Why does a reproducible jar need more than the same source code?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Jar entries store timestamps (and order), so two builds of the same code give different checksums. Fixing the entry date (e.g. `jar --date`, or `project.build.outputTimestamp` in Maven) and the order makes them byte-identical.

</details>

**G1096. What is a fat (uber) jar, and how does Spring Boot's differ from a shaded jar?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

A single jar with the app and all its dependencies. Shading unpacks every dependency's classes into one jar (clashing files must be merged). Spring Boot keeps dependency jars nested in `BOOT-INF/lib` and uses its own launcher class to load them, since the JDK can't load nested jars.

</details>

**G1097. Two jars on the classpath contain the same class. Which one is used?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

The first one in classpath order; later copies are silently shadowed. If the shadowed version is the one you compiled against, you get `NoSuchMethodError` or `NoSuchFieldError` at runtime.

</details>

**G1098. `NoClassDefFoundError` vs `ClassNotFoundException`: what's the difference?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

`ClassNotFoundException` is thrown when code asks for a class by name (`Class.forName`, a class loader) and it isn't found. `NoClassDefFoundError` is thrown when a class that was present at compile time is missing at runtime (or failed to initialise), e.g. a `provided` jar that isn't really provided.

</details>

**G1099. What does `java -cp lib/util.jar -jar app.jar` do with `lib/util.jar`?**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Ignores it. With `-jar`, the classpath is the jar plus its manifest's `Class-Path` entries; `-cp` and `CLASSPATH` are ignored. Use the manifest, a fat jar, or `java -cp app.jar:lib/util.jar Main`.

</details>

**G1100. Name three rules of the jar manifest format.**  
`Backend · Day 8` · session 24
<details><summary>Answer</summary>

Lines are at most 72 bytes; a longer value continues on the next line, which starts with one space; each attribute is `Name: value` with exactly `: ` between them (so `Main-Class:App` is ignored); sections after the main one start with `Name:`; attribute names are case-insensitive. The file should end with a newline.

</details>


### Backend Day 9: Spring Boot concepts, IoC and DI

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 25_

**G1101. What is inversion of control, and how is dependency injection related?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

IoC: the framework creates your objects and calls your code, instead of your code creating and calling everything. DI is how Spring does it: objects receive their dependencies (constructor, setter or field) from the container instead of creating them with `new`.

</details>

**G1102. What is a composition root, and do you need a container for DI?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

The one place (often `main`) where objects are created and wired together. No: manual constructor injection in `main` is DI too. A container helps when there are many objects, shared resources, lifecycles and cross-cutting behaviour such as transactions.

</details>

**G1103. What does `@SpringBootApplication` combine?**  
`Backend · Day 9` · session 25 · also in: Backend · Day 11
<details><summary>Answer</summary>

`@SpringBootConfiguration` (a `@Configuration`), `@EnableAutoConfiguration` (Boot's conditional configurations) and `@ComponentScan` (this class's package and all subpackages).

**Also answered in Backend · Day 11:**

`@SpringBootConfiguration` (a `@Configuration`), `@EnableAutoConfiguration` (load auto-configurations whose conditions match) and `@ComponentScan` (scan the main class's package and everything below it).

</details>

**G1104. What is a bean's default name?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

For a scanned class: its short name decapitalised (`OrderService` → `orderService`), except when the first two letters are capitals (`URLShortener` stays as it is); nested `Outer$Inner` → `outer.Inner`. For a `@Bean` method: the method name.

</details>

**G1105. In what order does the container create singletons?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

In registration order, each one after its constructor's dependencies: a depth-first walk in which a bean is finished only after everything it needs. Already-created beans are reused.

</details>

**G1106. Why is constructor injection preferred over field injection?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

Dependencies can't be forgotten, fields can be `final`, the object is never half-built, tests use plain `new` with fakes, cycles fail fast, and a long constructor shows a class doing too much. Field injection leaves `null`s when a test uses `new`.

</details>

**G1107. How does a container do field injection?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

With reflection: find fields marked `@Autowired`, call `Field.setAccessible(true)`, then `Field.set(bean, dependency)` after the constructor has run.

</details>

**G1108. Two beans implement `PaymentGateway`. How does Spring choose for `OrderService(PaymentGateway g)`?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

By type, then a `@Qualifier` narrows by name, then a single `@Primary` wins, then a bean whose name equals the parameter name (needs `-parameters`); otherwise startup fails with "required a single bean, but 2 were found". `List<PaymentGateway>` receives all of them.

</details>

**G1109. Singleton vs prototype scope?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

Singleton (default): one instance per container, created at startup, shared, so it must be stateless or thread-safe, and destroyed at shutdown. Prototype: a new instance for each injection or `getBean`, never destroyed by the container.

</details>

**G1110. (Spring Boot concepts, IoC and DI) What happens when a prototype is injected into a singleton, and how do you fix it?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

The singleton gets one instance at construction and keeps it for ever. Inject `ObjectProvider<T>` / `Provider<T>` and call it each time, use `@Lookup`, or a scoped proxy for request/session scope.

</details>

**G1111. How does a container detect a circular dependency?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

It keeps the set of beans currently being created; meeting one of them again while resolving dependencies is a cycle, and the set (in order) gives the path, e.g. `a -> b -> c -> a`. Without this, recursion ends in `StackOverflowError`.

</details>

**G1112. What does Spring Boot do with circular dependencies today?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

Constructor cycles always fail (`BeanCurrentlyInCreationException`, with a cycle diagram). Field/setter cycles fail too since Boot 2.6, unless `spring.main.allow-circular-references=true`. Fix the design: a third bean, events, or rarely `@Lazy`/`ObjectProvider`.

</details>

**G1113. Why does Spring subclass a `@Configuration` class?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

So that a `@Bean` method calling another `@Bean` method gets the existing singleton instead of running the method again (`proxyBeanMethods = true`, the default). With `false`, the inner call creates a second instance, so take dependencies as method parameters.

</details>

**G1114. List the bean lifecycle steps.**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

Constructor → field/setter injection → aware callbacks → `@PostConstruct` (in post-processors' before-init step) → `afterPropertiesSet`/init method → after-init post-processors (proxies) → in use → at shutdown `@PreDestroy`, `destroy()`, destroy method, in reverse creation order.

</details>

**G1115. Why doesn't `@Transactional` work on a method called from the same class?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

Transactions are added by a proxy around the bean. A call on `this` reaches the object directly and skips the proxy, so the inner method gets no transaction of its own (and `REQUIRES_NEW`, `@Async`, `@Cacheable` are ignored). `private` and `final` methods are never intercepted either.

</details>

**G1116. In what order does Spring Boot read configuration (the common sources)?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

Highest first: command-line arguments, Java system properties, OS environment variables, `application-{profile}.properties`, `application.properties`; files outside the jar beat files inside it. The first source that has a key wins.

</details>

**G1117. Which environment variable sets `shop.tax-rate`?**  
`Backend · Day 9` · session 25 · also in: Backend · Day 11
<details><summary>Answer</summary>

`SHOP_TAXRATE`: dots become `_`, dashes are removed, then upper-case. Boot also tries the legacy name `SHOP_TAX_RATE` (dashes as `_`), but only when `SHOP_TAXRATE` isn't set, and that name also means `shop.tax.rate`, so prefer `SHOP_TAXRATE`. List indexes become `_0_`-style segments (`MY_LIST_0_HOST`).

**Also answered in Backend · Day 11:**

`SHOP_TAXRATE`: dashes are removed and dots become underscores. `SHOP_TAX_RATE` is only a legacy fallback: it loses to `SHOP_TAXRATE` and also means `shop.tax.rate`.

</details>

**G1118. How do `${...}` placeholders work in Spring properties?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

`${key}` is replaced by the key's value (resolved recursively); `${key:default}` uses everything after the first colon if the key is missing; a missing key without a default fails startup with "Could not resolve placeholder"; a value referring back to itself is a circular-placeholder error.

</details>

**G1119. How does auto-configuration decide what to create?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

After your own configuration, Boot loads the auto-configurations listed in `META-INF/spring/...AutoConfiguration.imports` and applies each only if its conditions pass: `@ConditionalOnClass` (a jar is present), `@ConditionalOnMissingBean` (you haven't defined one), `@ConditionalOnBean`, `@ConditionalOnProperty`. `--debug` prints the report.

</details>

**G1120. (Spring Boot concepts, IoC and DI) What is a starter, and what changed with Spring Boot 4?**  
`Backend · Day 9` · session 25
<details><summary>Answer</summary>

A starter is a dependency (mostly a POM) bringing a tested set of libraries, such as `spring-boot-starter-web`. Boot 4 (November 2025, on Spring Framework 7) keeps the same container model; among other changes it splits Boot into smaller modules and moves to Jackson 3 (`tools.jackson`, a `JsonMapper` bean, `JsonMapperBuilderCustomizer`).

</details>


### Backend Day 10: the Spring MVC request flow

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 25_

**G1121. What is the `DispatcherServlet`?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

Spring MVC's front controller: the one servlet that receives every request, finds the handler (`HandlerMapping`), runs interceptors, calls the method through a `HandlerAdapter`, writes the result with a message converter, and resolves exceptions.

</details>

**G1122. List the steps of one request in Spring MVC, in order.**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

Container thread → filters → `DispatcherServlet` → handler mapping → interceptors' `preHandle` → argument resolution (+ validation) → controller method → return-value handling (converter by `Accept`) → `postHandle` → `afterCompletion` → filters → response.

</details>

**G1123. How does Spring pick between `/orders/new` and `/orders/{id}`?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

The most specific matching pattern wins: fewer URI variables (and wildcards) first, then the longer pattern counting each variable as one character. If the best two are still equal, "Ambiguous handler methods" → 500.

</details>

**G1124. 404 vs 405: which step decides, and what does 405 add?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

Both come from handler mapping: 404 when no pattern matches the path; 405 when the path matches but not the method, with an `Allow` header listing the supported methods.

</details>

**G1125. A request has both the wrong method and the wrong `Content-Type`. Which status?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

405. Among mappings whose path matched, Spring reports a method mismatch first, then `consumes` (415), then `produces` (406), then params (400).

</details>

**G1126. What happens to `@RequestParam(required = false) int page` when `page` is missing?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

`IllegalStateException` → 500, because `int` can't be null. Use `Integer`, `Optional<Integer>` or `defaultValue`. (An optional `boolean` becomes `false`.)

</details>

**G1127. Which strings convert to a `boolean` parameter, and is enum conversion case-sensitive?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

`true/on/yes/1` and `false/off/no/0`, any case. Enums use `Enum.valueOf`, so `paid` doesn't match `PAID` (400).

</details>

**G1128. What do `?tags=red,blue` and `?tags=red&tags=blue` give a `List<String> tags`? And a `String q` for `?q=a&q=b`?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

Both give `["red", "blue"]` (a single value is split at commas and trimmed; several values are kept as they are). `String q` gets `"a,b"`; an `int` takes the first value.

</details>

**G1129. (the Spring MVC request flow) How is the response's media type chosen, and when is it 406?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

From the `Accept` header (ordered by quality, then specificity) intersected with what the handler (`produces`) and the converters can write; the first compatible type wins. No overlap → 406.

</details>

**G1130. When does a request get 415?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

When the method consumes a body type (JSON) and the request's `Content-Type` is different or missing.

</details>

**G1131. What does `@Valid` on a `@RequestBody` do on failure, and which constraints accept `null`?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

Throws `MethodArgumentNotValidException` → 400, listing every violation. Every constraint except `@NotNull`, `@NotEmpty` and `@NotBlank` treats `null` as valid.

</details>

**G1132. In what order are exception handlers searched?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

The controller's own `@ExceptionHandler`s, then `@ControllerAdvice` beans in order (the first advice with any match wins; within one class the closest type wins), then `@ResponseStatus`/`ResponseStatusException`, then Spring's defaults (`DefaultHandlerExceptionResolver`); otherwise the container's `/error`.

</details>

**G1133. Why can an `@ExceptionHandler(Exception.class)` break your 400s?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

Advices run before Spring's default resolver, so type mismatches, unreadable JSON and wrong methods are caught and turned into your 500. Extend `ResponseEntityExceptionHandler` or enable problem details.

</details>

**G1134. What is `ProblemDetail`?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

Spring's RFC 9457 error body (`type`, `title`, `status`, `detail`, `instance`, extra properties), sent as `application/problem+json`.

</details>

**G1135. Interceptor order: `preHandle`, `postHandle`, `afterCompletion`?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

`preHandle` in order (false stops the chain); `postHandle` in reverse, only on success; `afterCompletion` in reverse, always, only for interceptors whose `preHandle` returned true. It gets the exception only if no resolver handled it.

</details>

**G1136. Filter vs interceptor?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

A filter is a servlet-container component around everything (static files, `/error`, security); an interceptor is Spring MVC's, inside the `DispatcherServlet`, and knows the chosen handler. Filter after-code needs `try/finally` to run on failures.

</details>

**G1137. Why must controllers be stateless?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

One controller instance serves all requests on many threads at once; a field holding request data is shared, so users can see each other's data under load.

</details>

**G1138. What do virtual threads change for a Spring MVC app?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

`spring.threads.virtual.enabled=true` runs each request on a virtual thread, so many requests can wait on I/O cheaply. They don't fix shared-state bugs, don't speed up CPU work, and don't add database connections (HikariCP's default pool is 10).

</details>

**G1139. How do you test a controller without a server?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

`@WebMvcTest(MyController.class)` with `MockMvc`/`MockMvcTester` and `@MockitoBean` for services: the real `DispatcherServlet`, no port. Boot 4 moved it to `spring-boot-webmvc-test`; `@MockBean` was removed.

</details>

**G1140. What happens to `/api/orders/` when the mapping is `/api/orders`, and to `GET /shop` with context path `/shop`?**  
`Backend · Day 10` · session 25
<details><summary>Answer</summary>

404 since Spring 6 (trailing-slash matching is off). `GET /shop` gets a 302 redirect to `/shop/` from Tomcat.

</details>


### Backend Day 11: Spring Boot project anatomy and configuration

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 26_

**G1141. Why should the main class sit in the root package?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

Component scanning starts at the main class's package, so classes in sibling or parent packages are not found.

</details>

**G1142. What is a starter, and which web starter does Boot 4 use?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

A dependency bundle with no code of its own that pulls in a technology and its auto-configuration. Boot 4 uses `spring-boot-starter-webmvc` (the old `spring-boot-starter-web` is deprecated) and has a matching test starter per technology, such as `spring-boot-starter-webmvc-test`.

</details>

**G1143. Name the top few configuration sources from highest to lowest priority.**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

Devtools global settings (when DevTools is active) → test properties (`@TestPropertySource`, `properties` on test annotations) → command-line arguments → `SPRING_APPLICATION_JSON` → servlet parameters → JNDI → Java system properties → OS environment variables → random values → config files → `@PropertySource` → defaults.

</details>

**G1144. In what order do the four config-file levels win?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

Lowest to highest: `application.properties` inside the jar < `application-{profile}` inside the jar < `application.properties` outside the jar < `application-{profile}` outside the jar. At the same level, `.properties` beats `.yml`.

</details>

**G1145. How does YAML become property keys?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

Nested keys are joined with dots (`shop: tax: rate:` → `shop.tax.rate`) and list items get indexes (`shop.admins[0]`).

</details>

**G1146. What does `on-profile: prod & !eu` mean, and what is wrong with `a & b | c`?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

The document applies when `prod` is active and `eu` is not. Mixing `&` and `|` without parentheses is a malformed expression; write `(a & b) | c`.

</details>

**G1147. In what order are profiles activated when you use include and groups?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

Included profiles first, then active ones; each profile's group members are expanded right after it, depth first; duplicates are skipped; if nothing is active the profile is `default`.

</details>

**G1148. Which settings are forbidden inside a profile-specific document?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

`spring.profiles.active`, `spring.profiles.include`, `spring.profiles.group` and `spring.profiles.default`; Boot fails at startup with `InvalidConfigDataPropertyException`.

</details>

**G1149. What does `#---` do in `application.properties`?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

It splits the file into several documents (like `---` in YAML); later documents override earlier ones when their `spring.config.activate.on-profile` matches.

</details>

**G1150. How is `30` parsed for a `Duration` property, and how is `1h30m`?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

`30` is 30 milliseconds (unless `@DurationUnit` says otherwise). `1h30m` is not the simple style; Boot's simple style takes one number and one unit (`90m`), and ISO style (`PT1H30M`) handles combinations.

</details>

**G1151. How is `10MB` parsed for a `DataSize` property?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

As 10 × 1024 × 1024 = 10,485,760 bytes: units are binary (B, KB, MB, GB, TB), and a bare number is bytes unless `@DataSizeUnit` says otherwise.

</details>

**G1152. What is relaxed binding?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

`shop.tax-rate`, `shop.taxRate`, `shop.tax_rate` and `SHOP_TAXRATE` all bind to the same property; kebab case is the recommended form in files.

</details>

**G1153. If a file has three list entries and an environment variable sets `shop.admins[0]`, what is bound?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

Only the environment's single entry: the highest source owns the whole list. Map entries, in contrast, merge key by key across sources.

</details>

**G1154. When should you use `@ConfigurationProperties` instead of `@Value`?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

For groups of related settings: it supports relaxed binding, nested objects, lists and maps, validation with `@Validated` and IDE metadata. `@Value` is for a single value and needs the exact key (and supports SpEL).

</details>

**G1155. What does `spring.config.location=a/,b/` vs `a/;b/` change?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

A comma separates location groups (a later group beats an earlier one). A semicolon keeps locations in one group, so profile files from both locations beat plain files from both.

</details>

**G1156. What is inside a Boot fat jar, and why doesn't `java -cp app.jar` work?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

`BOOT-INF/classes` (your classes), `BOOT-INF/lib` (dependency jars) and Boot's launcher at the root with `Main-Class` pointing to it. Plain `-cp` can't load jars nested inside a jar, so only `java -jar` (the launcher) works.

</details>

**G1157. (Spring Boot project anatomy and configuration) How do you see which value won and where it came from?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

`/actuator/env` lists property sources in priority order (values masked by default since Boot 3), and `/actuator/configprops` shows what each `@ConfigurationProperties` bean received.

</details>

**G1158. How should secrets reach a Boot application in production?**  
`Backend · Day 11` · session 26
<details><summary>Answer</summary>

Not in the jar: use environment variables, a mounted config tree (`spring.config.import=configtree:/run/secrets/`) or a secrets manager, and never commit them to `application.yml`.

</details>


### Backend Day 12: beans, scopes, lifecycle and proxies

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 26_

**G1159. What is a bean definition?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

The recipe for a bean: class or factory method, scope, dependencies, init and destroy methods, `primary`/`fallback` flags. Spring reads all definitions first and creates beans afterwards.

</details>

**G1160. How does Spring name a scanned class `com.shop.URLShortener`, and why?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

`URLShortener`: it uses `Introspector.decapitalize`, which keeps the name unchanged when the first two letters are capitals. `OrderService` becomes `orderService`; a nested `Config$Clocks` becomes `config.Clocks`.

</details>

**G1161. List the bean lifecycle steps in order.**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

Constructor → populate (fields/setters) → `setBeanName`, `setBeanClassLoader`, `setBeanFactory` → post-processors before init (`ApplicationContextAware`, then `@PostConstruct`) → `afterPropertiesSet` → custom init method → post-processors after init (proxies) → in use → `@PreDestroy` → `destroy()` → destroy method.

</details>

**G1162. Why can't a `@PostConstruct` method rely on its own bean's `@Transactional` methods?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

`@PostConstruct` runs on the raw object before `postProcessAfterInitialization` creates the proxy, so no transaction is applied. Use `ApplicationRunner` or an `ApplicationReadyEvent` listener.

</details>

**G1163. Which beans get a destroy method inferred?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

`@Bean` methods (default `(inferred)`): `close()` or `shutdown()` if public; and any bean that is `AutoCloseable` (or an `ExecutorService`), even a scanned one. Never for a `DisposableBean`. `@Bean(destroyMethod = "")` turns it off.

</details>

**G1164. What scopes exist, and which ones get destroy callbacks?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

Singleton, prototype, request, session, application (and websocket). All except prototype get destroy callbacks; the container forgets prototypes after handing them out.

</details>

**G1165. What is the prototype-in-singleton trap, and the fixes?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

The prototype is injected once, when the singleton is created, so it's shared. Fix with `ObjectProvider<T>.getObject()`, a `@Lookup` method, or a scoped proxy.

</details>

**G1166. In what order does Spring 6.2/7 choose among several candidates?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

Qualifier/type filter → a single `@Primary` (two primaries fail) → a single non-`@Fallback` bean → a bean named like the parameter → the lowest `@Priority` (a tie fails) → `NoUniqueBeanDefinitionException`.

</details>

**G1167. Does an optional injection point (`Optional<Clock>`) avoid `NoUniqueBeanDefinitionException`?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

No. It gives `null`/empty only when nothing matches; with two undecided candidates it still fails. Only collections and `ObjectProvider.getIfUnique` stay quiet.

</details>

**G1168. What are Spring's three singleton caches?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

`singletonObjects` (finished beans), `earlySingletonObjects` (early references already handed out), `singletonFactories` (functions that make an early reference, possibly an AOP proxy, for a constructed but unpopulated bean).

</details>

**G1169. Why can't constructor cycles be resolved?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

Neither bean can be constructed before the other exists, so there's no half-made object to hand out early. Only field/setter cycles can use early references.

</details>

**G1170. What does Boot do with circular dependencies by default?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

Since Boot 2.6, `spring.main.allow-circular-references=false`: any cycle fails at startup with the "form a cycle" report.

</details>

**G1171. What does "injected into other beans in its raw version" mean?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

In a cycle, another bean got the raw early reference, but a post-processor that can't create early proxies (such as the `@Async` one) wrapped the bean at the end, so two different objects would exist; Spring refuses.

</details>

**G1172. JDK dynamic proxy vs CGLIB proxy?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

JDK: implements the interfaces, so only interface methods are advised and the proxy isn't an instance of the class. CGLIB: a generated subclass, injectable by class, but `final`/`private`/`static` methods escape it and `final` classes can't be proxied. Boot defaults to CGLIB.

</details>

**G1173. Why does a `final` method on a CGLIB proxy sometimes throw `NullPointerException`?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

It isn't overridden, so it runs on the proxy object itself, whose fields were never set (proxies are created without running constructors).

</details>

**G1174. What is the self-invocation trap?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

`this.otherMethod()` inside a bean calls the real object, not the proxy, so the other method's `@Transactional`, `@Async`, `@Cacheable` or security annotations don't apply.

</details>

**G1175. Full vs lite `@Configuration`?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

Full (default `proxyBeanMethods = true`): a CGLIB subclass intercepts `@Bean` method calls and returns the container's singleton. Lite (`proxyBeanMethods = false` or `@Bean` in a `@Component`): a call creates a new object. Prefer `@Bean` method parameters.

</details>

**G1176. `BeanFactoryPostProcessor` vs `BeanPostProcessor`?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

The first edits bean definitions before any bean is created (placeholders, configuration parsing, conditions); the second handles each bean instance around initialization (injection, `@PostConstruct`, proxies).

</details>

**G1177. Why is `@ConditionalOnMissingBean` reliable on auto-configurations but not on your own configuration classes?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

Auto-configurations are processed after all user configuration, so the condition sees your beans; between your own classes the result depends on processing order.

</details>

**G1178. In what order does a context shut down?**  
`Backend · Day 12` · session 26
<details><summary>Answer</summary>

`SmartLifecycle` beans stop from the highest phase down (the web server first), then singletons are destroyed in reverse creation order, each one after the beans that depend on it.

</details>


### Backend Day 13: validation and global exception handling

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 26_

**G1179. (validation and global exception handling) Which constraints reject `null`, and which accept it?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

Only `@NotNull`, `@NotEmpty` and `@NotBlank` reject `null`. `@Size`, `@Pattern`, `@Email`, `@Min`, `@Max`, `@Positive` and the rest treat `null` as valid, so a required field needs one of the three as well.

</details>

**G1180. `@NotNull` vs `@NotEmpty` vs `@NotBlank` for the values `null`, `""` and `"  "`?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

`@NotNull`: only `null` fails. `@NotEmpty`: `null` and `""` fail. `@NotBlank`: all three fail (it trims first). `@NotBlank` works on text only; `@NotEmpty` also works on collections, maps and arrays.

</details>

**G1181. Does `@Pattern(regexp = "\\d+")` accept `"abc1"`?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

No. `@Pattern` uses `Matcher.matches()`, so the whole string must match. Write `.*\d+.*` if you really mean "contains digits".

</details>

**G1182. (validation and global exception handling) How do you make Spring validate a request body, and what happens when it's invalid?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

Add `spring-boot-starter-validation` and write `@Valid @RequestBody OrderDto dto`. An invalid body raises `MethodArgumentNotValidException`, which Spring turns into a 400.

</details>

**G1183. When are a nested object's constraints checked?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

Only when the field holding it has `@Valid` (or the type argument does: `List<@Valid Line>`). Container element constraints like `List<@NotBlank String>` run without `@Valid`. Paths look like `lines[1].quantity` and `tags[0].<list element>`.

</details>

**G1184. What is the Default-group trap?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

`@Validated(OnUpdate.class)` runs only `OnUpdate` constraints; constraints without `groups` belong to `Default` and are skipped. Fix it with `interface OnUpdate extends Default {}`, or validate both groups.

</details>

**G1185. What are the parts of a custom constraint?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

An annotation with `@Constraint(validatedBy = SkuValidator.class)` and the three required attributes `message`, `groups` and `payload`, plus a `ConstraintValidator<Sku, String>` whose `isValid` returns `true` for `null` (leave nulls to `@NotNull`). It must be stateless and thread-safe.

</details>

**G1186. How does a class-level (cross-field) constraint report on a specific field?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

In `isValid`, call `context.disableDefaultConstraintViolation()`, then `context.buildConstraintViolationWithTemplate(msg).addPropertyNode("to").addConstraintViolation()`. Otherwise the violation's path is empty: it belongs to the whole object.

</details>

**G1187. Which exception does Spring MVC 6.1+ raise for `list(@RequestParam @Min(1) int size)` with `size=0`?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

`HandlerMethodValidationException` (400) from built-in method validation, because a parameter carries a constraint. If the controller class has `@Validated`, an AOP proxy validates instead and raises `ConstraintViolationException`, which is a 500 unless you handle it.

</details>

**G1188. What happens before validation when the body is malformed JSON or `/orders/abc` is sent for a `long id`?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

Jackson fails first with `HttpMessageNotReadableException` (400); type conversion fails with `MethodArgumentTypeMismatchException` (400). Validation never runs, and the first failing parameter stops argument resolution.

</details>

**G1189. What is an RFC 9457 problem detail?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

A JSON error body sent as `application/problem+json` with the standard members `type` (default `about:blank`), `title`, `status`, `detail`, `instance`, plus any extension members such as `errors` or `traceId`. Spring models it as `ProblemDetail`.

</details>

**G1190. How do you get problem details for Spring MVC's own exceptions?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

Either set `spring.mvc.problemdetails.enabled=true`, or write a `@RestControllerAdvice` that extends `ResponseEntityExceptionHandler` and override the handlers you want to customise, such as `handleMethodArgumentNotValid`.

</details>

**G1191. Two `@ExceptionHandler` methods in one advice match the thrown exception. Which one runs?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

The one whose declared type is closest to the thrown exception's class (fewest superclass steps), as decided by `ExceptionDepthComparator`. If nothing matches the exception itself, Spring tries its cause chain.

</details>

**G1192. Two advice classes can both handle an exception. Which one wins?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

The first one in `@Order` order that has any matching handler, even if a later advice has a more specific one. Controller-local `@ExceptionHandler` methods are tried before any advice.

</details>

**G1193. (validation and global exception handling) What must a 500 response contain, and what must it never contain?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

A generic detail and a reference (trace or correlation id) that also appears in the server's log line. Never stack traces, SQL, class names, file paths, hostnames or secrets.

</details>

**G1194. (validation and global exception handling) What are Boot's `server.error.include-*` defaults, and should you change them in production?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

`include-message`, `include-binding-errors` and `include-stacktrace` are `never`, and `include-exception` is `false`. Keep them that way in production; they control Boot's `/error` page.

</details>

**G1195. Which log level for which error status?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

400 and 404 at DEBUG or INFO (client mistakes are normal); 401, 403 and 409 at WARN if spikes matter; every 5xx at ERROR with the stack trace. Log once, in the advice, with the correlation id from the MDC.

</details>

**G1196. Why must the MDC be cleared in `finally`?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

The MDC is a `ThreadLocal`. Pool threads are reused, so a leftover correlation id would be stamped on the next, unrelated request's log lines.

</details>

**G1197. Where does the text of `@Min(value = 1, message = "{order.quantity.min}")` come from?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

The key is looked up in the message files for the request's language (`Accept-Language`, falling back from `fr-CA` to `fr` to the default file). Boot's validator also reads Spring's `messages*.properties`. Then `{value}` is filled from the annotation. An unknown key stays visible as `{order.quantity.min}`.

</details>

**G1198. Which rules belong in annotations, and which in the service?**  
`Backend · Day 13` · session 26
<details><summary>Answer</summary>

Annotations handle the shape: required, length, format, ranges, cross-field date order. Rules that need the database or other services (stock, uniqueness, ownership) go in the service and raise business exceptions mapped to 409, 404 or 403.

</details>


### Backend Day 14: JPA, Hibernate and transactions

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 27_

**G1199. (JPA, Hibernate and transactions) What are the four entity states, and which methods move an entity between them?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Transient (`new`, not known to JPA), managed (in the persistence context, changes tracked), detached (was managed, context closed or `detach`/`clear`), removed (scheduled for DELETE). `persist` makes a transient entity managed; `remove` makes a managed one removed; commit, `clear` or `detach` make it detached; `merge` copies a detached object onto a managed copy and returns that copy.

</details>

**G1200. (JPA, Hibernate and transactions) What does `merge` return, and what is the classic bug with it?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

It returns a managed copy; the object you passed stays detached. Code that keeps changing the argument after `merge(order)` changes nothing in the database. Write `order = em.merge(order);` (Spring Data's `save` returns the merged copy for the same reason).

</details>

**G1201. What is dirty checking?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

When an entity is loaded, Hibernate keeps a snapshot of its field values. At flush it compares each managed entity with its snapshot and sends an UPDATE for each changed one. You never call `save` for a managed entity; setting a field inside a transaction is enough.

</details>

**G1202. When does Hibernate flush (send pending SQL)?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

At commit, when you call `flush()`, and with the default AUTO mode before a JPQL or native query whose tables have pending changes, so the query sees your own writes. `persist` alone usually sends nothing yet (except with `IDENTITY` ids, which need the INSERT to get the id).

</details>

**G1203. In what order does a flush send statements, and what trap follows?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Inserts, then updates, then deletes (plus collection changes in between), whatever order the code ran them. So deleting a row and inserting a new row with the same unique key fails with a constraint violation: the INSERT runs before the DELETE. Fix: call `flush()` after the delete, or update the existing row instead.

</details>

**G1204. (JPA, Hibernate and transactions) Why does `@ManyToOne` often cause N+1 queries even when you never touch it?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

`@ManyToOne` and `@OneToOne` are EAGER by default. Loading 100 orders with a JPQL query runs 1 query, then one query per distinct customer to fill the eager field. Make every to-one association `fetch = FetchType.LAZY` and fetch what each use case needs explicitly.

</details>

**G1205. (JPA, Hibernate and transactions) What is the N+1 problem, and four ways to fix it?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

One query loads N parents, then touching each parent's lazy association runs one query each: N+1 in total. Fixes: a fetch join (`join fetch`), `@EntityGraph(attributePaths = ...)` on the repository method, batch fetching (`@BatchSize` or `hibernate.default_batch_fetch_size`, about N/size extra queries), or a DTO projection that selects only the columns needed.

</details>

**G1206. What is the catch with `join fetch` on a collection plus pagination?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

The join returns one row per child, so `LIMIT` can't be applied in SQL; Hibernate warns (HHH90003004, "firstResult/maxResults specified with collection fetch; applying in memory") and pages in memory, or fails if `hibernate.query.fail_on_pagination_over_collection_fetch` is set. Page the parent ids first, then fetch their children in a second query.

</details>

**G1207. What causes `LazyInitializationException`, and what is the wrong fix?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Touching an uninitialised lazy proxy or collection after its persistence context has closed (usually after the `@Transactional` service method returned). The wrong fixes are switching to EAGER everywhere or relying on open-in-view (`spring.jpa.open-in-view`, on by default with a warning), which keeps a connection-holding session open during view rendering. Fetch what you need inside the transaction, or return a DTO.

</details>

**G1208. Does calling `getId()` on a lazy proxy run a query?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

No. The proxy already holds the id (it came from the foreign key), so `getId()` is free even after the session closed. Any other getter initialises the proxy and needs an open session.

</details>

**G1209. Which exceptions roll back a `@Transactional` method by default?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Unchecked ones: `RuntimeException` and `Error`. A checked exception (for example `IOException` or your own `extends Exception`) commits the work done so far. Use `rollbackFor = Exception.class` or make the exception unchecked; since Spring 6.2 `@EnableTransactionManagement(rollbackOn = ALL_EXCEPTIONS)` changes the default globally.

</details>

**G1210. How does Spring choose between several rollback rules?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Each rule (`rollbackFor`/`noRollbackFor`, by class or by name) is matched against the thrown exception and its superclasses; the rule whose type is closest to the thrown exception (smallest depth) wins. Name-based rules match by substring of the class name, so a short pattern can match more than you meant.

</details>

**G1211. What happens when an inner `REQUIRED` method throws and the outer method catches the exception?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

The inner method joined the outer transaction, so its failure marks the shared transaction rollback-only. The outer method carries on, and at commit Spring rolls back and throws `UnexpectedRollbackException`. Catching an exception does not undo the rollback-only mark.

</details>

**G1212. `REQUIRED` vs `REQUIRES_NEW` vs `NESTED`?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

`REQUIRED` (default) joins the current transaction or starts one. `REQUIRES_NEW` suspends the current one and runs in a separate physical transaction with its own connection, committing or rolling back independently. `NESTED` stays in the same transaction but sets a JDBC savepoint, so an inner failure rolls back only to the savepoint (it works with `DataSourceTransactionManager`; with `JpaTransactionManager` it is off by default, and the savepoint covers only the JDBC connection, not the entities the `EntityManager` has cached).

</details>

**G1213. Why can `REQUIRES_NEW` freeze an application under load?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Each request holds its outer connection while waiting for a second one for the inner transaction. If all pool connections are held by outer transactions, every thread waits forever (until the pool timeout). Size the pool above the number of concurrent threads (with one level of nesting, threads + 1 is enough to always make progress), or avoid `REQUIRES_NEW` on hot paths.

</details>

**G1214. Why does `@Transactional` on a private method or a self-call do nothing?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Transactions come from a proxy around the bean. A call from inside the same object (`this.save()`) never goes through the proxy, so no transaction starts. Private methods can't be proxied at all. (Since Spring 6.0, protected and package-private methods work with class-based proxies.) Move the method to another bean or call through the injected proxy.

</details>

**G1215. What does `@Transactional(readOnly = true)` really do?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

It is a hint: Spring sets the JDBC connection read-only where the driver supports it, and Hibernate sets the session's flush mode to manual and can skip dirty-checking snapshots, which saves memory and CPU. It does not stop you calling `save`. Replica-routing data sources can use the flag to send reads to a replica.

</details>

**G1216. How does optimistic locking with `@Version` prevent a lost update?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Each UPDATE becomes `... set total = ?, version = version + 1 where id = ? and version = ?`. If someone else saved first, the version no longer matches, zero rows are updated, and Hibernate throws `OptimisticLockException` (Spring: `ObjectOptimisticLockingFailureException`). The caller reloads and retries, or returns 409 Conflict. Without `@Version`, the last writer silently wins.

</details>

**G1217. Optimistic vs pessimistic locking: when do you use each?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

Optimistic (`@Version`): no locks held, conflicts are detected at write time; best when conflicts are rare and you can retry. Pessimistic (`@Lock(PESSIMISTIC_WRITE)`, which becomes `select ... for update`): the row is locked until commit; best for short, highly contended updates such as stock counters, at the cost of waiting and possible deadlocks.

</details>

**G1218. How does Spring Data turn `findTop3ByCustomerCityIgnoreCaseOrderByCreatedAtDesc` into a query, and when are errors found?**  
`Backend · Day 14` · session 27
<details><summary>Answer</summary>

It parses the method name: subject `findTop3By`, property path `customer.city` (split at capitals, resolved through the `Customer` entity), `IgnoreCase` → `upper(...) = upper(?1)`, then `order by createdAt desc` with a limit of 3. Name errors (for example `findByStatuz`) fail at startup with "No property 'statuz' found for type 'Order'", so the application doesn't start.

</details>


### Backend Day 15: REST API best practices

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 27_

**G1219. What is the difference between a safe and an idempotent HTTP method?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

Safe methods don't change server state (`GET`, `HEAD`, `OPTIONS`). Idempotent methods have the same effect whether sent once or many times (`PUT`, `DELETE`, plus the safe ones). `POST` is neither, and `PATCH` isn't guaranteed to be. A repeat may get a different status (`201` then `200`, `204` then `404`), but the server state must be the same.

</details>

**G1220. How does an `Idempotency-Key` make `POST /orders` safe to retry?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

The client sends a unique key per logical request. The server claims the key (a unique row) before doing the work, stores the response with a fingerprint of the body, and replays that response for a retry with the same key and body. A different body gives `409`, as does a retry while the first attempt is still running. Keys expire (often after 24 hours), and the key row commits in the same transaction as the order.

</details>

**G1221. When do you return 201, 202 and 204?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

`201 Created` after creating a resource, with a `Location` header pointing to it. `202 Accepted` when the work was queued, with a status URL to poll. `204 No Content` for success with nothing to return (`DELETE`, actions).

</details>

**G1222. 401 vs 403, and 409 vs 412 vs 428?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

`401`: not authenticated (send credentials). `403`: authenticated but not allowed. `409 Conflict`: the request clashes with the current state (duplicate, invalid transition). `412 Precondition Failed`: the `If-Match` ETag is no longer current. `428 Precondition Required`: the server demands `If-Match` and it was missing.

</details>

**G1223. Why shouldn't a controller accept or return JPA entities?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

Accepting them allows mass assignment: clients can set `role`, `price`, `credit`, even `id`. Returning them leaks fields such as password hashes, can trigger lazy loading or `LazyInitializationException` during serialisation, and turns the database schema into the public contract. Use request and response DTOs (records) per use case.

</details>

**G1224. Why can't a "copy non-null fields" PATCH handler clear a value?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

After binding into a DTO, `{"phone": null}` and `{}` both leave `phone` null, so the handler can't tell "clear it" from "leave it". JSON Merge Patch (RFC 7396) defines absent = keep, `null` = remove, objects merge recursively, arrays replace. Read the body as a JSON tree (or use three-state fields), merge, then validate the result.

</details>

**G1225. What are Spring Data's `Pageable` request parameters and defaults?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

`page` (0-based, default 0), `size` (default 20) and `sort=property,property(,asc|desc)(,ignorecase)`, repeatable. `@PageableDefault` changes the defaults, and `spring.data.web.pageable.max-page-size` caps `size` (Boot's default cap is 2000).

</details>

**G1226. Why does Spring Data recommend `PagedModel` over returning `Page`?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

`PageImpl` is a domain type whose JSON shape may change between versions; Spring Data logs a warning when you serialise it. `new PagedModel<>(page)`, or `@EnableSpringDataWebSupport(pageSerializationMode = VIA_DTO)` (Boot: `spring.data.web.pageable.serialization-mode=via-dto`), gives a stable `{"content": [...], "page": {size, number, totalElements, totalPages}}`.

</details>

**G1227. (REST API best practices) What goes wrong with offset pagination while data changes, and how does keyset pagination fix it?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

Offset counts positions in the current order, so a row inserted in front pushes an already-seen row onto the next page (a duplicate) and a deleted row pulls an unseen one back (a gap). Deep offsets also read and discard every skipped row. Keyset pagination asks for rows after the last one seen (`WHERE (created_at, id) < (?, ?) ORDER BY created_at DESC, id DESC LIMIT n`), which is stable and uses the index directly, but it can't jump to page N.

</details>

**G1228. `Page` vs `Slice` vs `Window` in Spring Data?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

`Page` runs an extra count query to know the totals. `Slice` fetches `size + 1` rows to know only whether there's a next page. `Window` with `ScrollPosition.keyset()` (Spring Data 3.1+) gives keyset scrolling.

</details>

**G1229. Is `?sort=` from Spring Data validated against your model?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

No. The Spring Data reference says `Sort.Order` property names are passed through as-is, and applications must verify them. Whitelist API names, map them to columns, reject the rest with `400`, and always append a unique tie-breaker such as `id`.

</details>

**G1230. How does Spring Framework 7 choose a handler for `API-Version: 1.3` among `@GetMapping`, `version = "1.1"`, `"1.2+"` and `"1.5"`?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

First the version must be supported (declared in a mapping or configured), or the request gets `400 InvalidApiVersionException`. Then the highest versioned mapping at or below 1.3 wins: `1.2+` (a baseline), which matches. For 1.5 the fixed `1.5` wins. For 1.6, `1.5` supersedes the rest but is fixed, so the request gets `400 NotAcceptableApiVersionException`. The unversioned method is the lowest-priority fallback.

</details>

**G1231. How do you configure API versioning in Spring Boot 4?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

With properties such as `spring.mvc.apiversion.use.header=API-Version` (or `use.query-parameter`, `use.path-segment`, `use.media-type-parameter`), `spring.mvc.apiversion.default`, `required`, `supported` and `detect-supported`, or by overriding `WebMvcConfigurer.configureApiVersioning`. A missing required version gets `400 MissingApiVersionException`.

</details>

**G1232. Which API changes are breaking?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

Removing or renaming a response field, changing a field's type, making a response field optional, adding a required request field, making an optional request field required, and changing status codes or error formats. Adding response fields, optional request fields and new endpoints is safe, provided clients ignore unknown fields.

</details>

**G1233. How do ETags stop lost updates and save bandwidth?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

The server sends `ETag: "v7"`. A `GET` with `If-None-Match: "v7"` gets `304 Not Modified` if nothing changed (weak comparison). A `PUT` with `If-Match: "v7"` gets `412` if someone saved a newer version (strong comparison). Requiring `If-Match` (`428`) stops clients from skipping the check. `If-Match: *` means "only if it exists", and `If-None-Match: *` on `PUT` means "create only".

</details>

**G1234. Where do you get OpenAPI docs for a Boot 4 application?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

Add springdoc-openapi 3.x (`springdoc-openapi-starter-webmvc-ui`). It generates the document at runtime from controllers, records and validation constraints: `/v3/api-docs` (JSON), `/v3/api-docs.yaml`, and Swagger UI at `/swagger-ui.html`. Use `io.swagger.v3.oas.annotations` (`@Operation`, `@ApiResponse`, `@Tag`) for what code can't express, and disable or protect it in production if the API isn't public.

</details>

**G1235. How should money, big ids and timestamps appear in JSON?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

Money as a decimal string with a currency (`"1499.50"`, `"INR"`) or as integer minor units, never as a double. 64-bit ids as strings, because JavaScript numbers lose precision above 2^53. Timestamps as ISO-8601 instants or offsets (`2026-12-04T15:00:00Z`), never as zone-less local times. Enums as strings.

</details>

**G1236. How does a token-bucket rate limiter work?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

A bucket holds up to C tokens and refills at R per second, computed lazily from the elapsed time. Each request takes a token, and an empty bucket means `429 Too Many Requests` with `Retry-After` in whole seconds, rounded up. It allows bursts up to C while capping the long-run rate at R. In production it runs at the gateway or through Bucket4j, keyed per client, with Redis shared across instances.

</details>

**G1237. How do you design an endpoint for work that takes minutes?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

`POST` answers `202 Accepted` with `Location: /jobs/{id}`. The work runs asynchronously, with its state in a table. Clients poll the status URL with back-off (or get a webhook), and the finished job points to the result. Holding a request open for minutes ties up server threads and hits load balancer timeouts.

</details>

**G1238. What does `PUT` do to fields the client leaves out?**  
`Backend · Day 15` · session 27
<details><summary>Answer</summary>

`PUT` replaces the whole representation, so omitted fields become empty or default. Clients must send the full resource (usually after a `GET`, with `If-Match`). For partial updates, use `PATCH` with merge patch or JSON Patch.

</details>


### Backend Day 16: Spring Security

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 28_

**G1239. How does a request reach Spring Security's filters?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

The servlet container calls `DelegatingFilterProxy`, which hands the request to the Spring bean `FilterChainProxy`. That bean picks the **first** `SecurityFilterChain` whose `securityMatcher` matches and runs its filters in order (CSRF, logout, authentication, `ExceptionTranslationFilter`, `AuthorizationFilter`), then clears the `SecurityContext`.

</details>

**G1240. Authentication vs authorization, and which status code does each failure give?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Authentication answers "who are you?" (credentials become an `Authentication` in the `SecurityContextHolder`); failing it gives 401. Authorization answers "may you do this?" (URL rules, `@PreAuthorize`, ownership checks); failing it as a known user gives 403.

</details>

**G1241. Which component turns exceptions into 401 and 403?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

`ExceptionTranslationFilter`. For an anonymous caller it calls the `AuthenticationEntryPoint` (401 or a redirect to the login page); for an authenticated caller it calls the `AccessDeniedHandler` (403).

</details>

**G1242. What happens during a username and password login?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

The filter builds an unauthenticated token and calls `AuthenticationManager` (`ProviderManager`) → `DaoAuthenticationProvider` → `UserDetailsService.loadUserByUsername` → `PasswordEncoder.matches`. On success the session id changes and the authenticated token is stored in the `SecurityContext`; every failure becomes "Bad credentials".

</details>

**G1243. How should passwords be stored, and what does `{bcrypt}` mean?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

With a slow, salted, adaptive hash (bcrypt, argon2, scrypt or PBKDF2) behind `DelegatingPasswordEncoder`. The `{id}` prefix names the algorithm, so old hashes keep working and are upgraded on the next successful login. Never use reversible encryption or fast hashes like SHA-256; bcrypt's default strength is 10.

</details>

**G1244. In what order are `authorizeHttpRequests` rules checked?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Top to bottom, and the first matching rule decides. Put specific matchers (`/api/admin/**`) before broad ones (`/api/**`) and finish with `anyRequest()`; Spring refuses rules after `anyRequest()`.

</details>

**G1245. `hasRole("ADMIN")` vs `hasAuthority("ADMIN")`?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

`hasRole("ADMIN")` checks for the authority `ROLE_ADMIN`; `hasAuthority("ADMIN")` checks the exact string. JWT scopes become `SCOPE_x` authorities, so they need `hasAuthority("SCOPE_x")`.

</details>

**G1246. (Spring Security) What is IDOR, and how do you prevent it?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Insecure direct object reference: an authenticated user changes an id in the URL and reads someone else's record, because only the URL was protected. Check ownership on every object access (best inside the query, `findByIdAndOwner`), answer 404 for others' records, and write negative tests.

</details>

**G1247. Why can `@PreAuthorize` fail to run?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Method security is a proxy: it needs `@EnableMethodSecurity`, and it doesn't see private methods or calls through `this` from the same class. Move the check to a public method on another bean or secure every entry point.

</details>

**G1248. Session vs JWT: what are the trade-offs?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

A session keeps state on the server behind an opaque cookie: instantly revocable, needs shared storage when scaled, needs CSRF protection. A JWT carries signed claims: stateless and verifiable anywhere, but valid until `exp` unless you keep a denylist, so keep it short-lived with refresh tokens.

</details>

**G1249. How is a JWT verified, in order?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Split into three parts; check that the header's `alg` is on your allowlist (refuse `none`); verify the signature; then check `exp` and `nbf` (with clock skew, 60 s by default in Spring), `iss` and `aud`. Only then trust the claims.

</details>

**G1250. Is a JWT's content secret?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

No. It is signed, not encrypted: the payload is base64url JSON that anyone holding the token can read. Never put secrets or sensitive personal data in it.

</details>

**G1251. What does Spring Boot do with `spring.security.oauth2.resourceserver.jwt.issuer-uri`?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

It discovers the issuer's metadata and JWKS keys, validates every bearer token's signature, timestamps and issuer, and maps the `scope`/`scp` claim to `SCOPE_` authorities. Add `audiences` to require your API's audience, and `authorities-claim-name` plus `authority-prefix` to map a roles claim.

</details>

**G1252. Authorization code + PKCE vs client credentials?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Code + PKCE is for users: the app redirects to the authorization server, the user logs in there, and the app exchanges a one-time code plus its PKCE verifier for tokens. Client credentials is for service-to-service calls with no user: the service authenticates as itself.

</details>

**G1253. When is CSRF protection needed?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Whenever the browser sends credentials automatically, as session or auth cookies (including a BFF). APIs that accept only `Authorization: Bearer` headers aren't exposed. `CsrfFilter` checks unsafe methods only, so never change state on GET. For SPAs, Spring Security 7 offers `csrf(c -> c.spa())`.

</details>

**G1254. (Spring Security) What does `SameSite` do, and does it replace CSRF tokens?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

It controls whether the browser sends a cookie on cross-site requests: `Strict` never, `Lax` only on top-level GET navigations, `None` always (and only with `Secure`). It's useful defence in depth but doesn't replace tokens: GETs under Lax, same-site subdomains and older browsers remain.

</details>

**G1255. (Spring Security) What is CORS, and why doesn't it secure an API?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

A browser rule: a script from origin A may read origin B's response only if B allows A (`Access-Control-Allow-Origin`), with an `OPTIONS` preflight for non-simple requests. curl and servers ignore it, so it only controls which web front ends can read responses. Authentication and authorization still do the protecting.

</details>

**G1256. Why do preflight requests fail with 401 after adding Spring Security, and what's the `*` trap?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

Preflights carry no credentials, so CORS must run in the security chain (`http.cors(...)` with a `CorsConfigurationSource`), not only in Spring MVC. `allowCredentials(true)` can't be combined with `allowedOrigins("*")`: list the origins or use `allowedOriginPatterns`.

</details>

**G1257. Which security headers does Spring add by default, and what should you add?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

`Cache-Control: no-cache, no-store, max-age=0, must-revalidate` (plus `Pragma` and `Expires`), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `X-XSS-Protection: 0`, and HSTS on HTTPS responses. Add a `Content-Security-Policy`.

</details>

**G1258. What's new in Spring Security 7?**  
`Backend · Day 16` · session 28
<details><summary>Answer</summary>

The lambda DSL only (`and()` removed), `authorizeHttpRequests` only, `PathPatternRequestMatcher` instead of the Ant and MVC matchers, built-in multi-factor authentication (`@EnableMultiFactorAuthentication`, `FactorGrantedAuthority`), `csrf().spa()`, and Spring Authorization Server merged into Spring Security; the OAuth 2.0 password grant is gone.

</details>


### Backend Day 17: Testing Spring Boot

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 28_

**G1259. (Testing Spring Boot) What is the test pyramid, and why does it matter in a Spring Boot project?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Many fast **unit tests** (plain Java, no Spring, milliseconds), fewer **slice tests** (`@WebMvcTest`, `@DataJpaTest`: part of the context), and a few **full tests** (`@SpringBootTest`, Testcontainers). Lower tests are fast and pinpoint failures; higher ones prove the wiring. Testing everything with `@SpringBootTest` makes the suite slow and failures vague.

</details>

**G1260. (Testing Spring Boot) In what order does JUnit Jupiter run lifecycle methods, and how many test-class instances does it create?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

`@BeforeAll` once, then for each test `@BeforeEach` → the test → `@AfterEach`, and finally `@AfterAll` once. By default a **new instance per test method** (so fields don't leak between tests); `@TestInstance(PER_CLASS)` uses one instance, which lets `@BeforeAll` be non-static but shares field state. If `@BeforeEach` fails, the test body is skipped but `@AfterEach` still runs.

</details>

**G1261. What is in `spring-boot-starter-test`?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

JUnit (the Jupiter API; JUnit 6 with Boot 4), Spring Test and Spring Boot Test, AssertJ, Hamcrest, Mockito, JSONassert, JsonPath and Awaitility. Testcontainers and `spring-security-test` are added separately.

</details>

**G1262. Mock vs stub vs spy vs fake?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

A **stub** returns canned answers; a **mock** also records calls so you can `verify` them; a **spy** wraps a real object and calls real methods unless stubbed; a **fake** is a working lightweight implementation (an in-memory repository). Prefer fakes and real objects for simple collaborators, and mocks at boundaries you don't own (payment gateways, clocks, email).

</details>

**G1263. What does a Mockito mock return for an unstubbed call, and which stub wins when several match?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Defaults: `null` for objects, 0/false for primitives, empty collections and `Optional.empty()`. The **most recently** declared matching stub wins. `thenReturn(a, b)` answers a, then b, then b forever.

</details>

**G1264. `@Mock` vs `@MockitoBean`?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

`@Mock` (with `MockitoExtension`) creates a mock in a plain unit test, without Spring. `@MockitoBean` (`org.springframework.test.context.bean.override.mockito`) replaces or adds a bean **in the Spring test context**; it replaced the deprecated `@MockBean`. It is part of the context-cache key, so different mock sets mean different contexts.

</details>

**G1265. (Testing Spring Boot) What does `@WebMvcTest` load and what doesn't it load?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Only the MVC layer: `@Controller`, `@ControllerAdvice`, Jackson components, `Converter`/`GenericConverter`, `Filter`, `HandlerInterceptor`, `WebMvcConfigurer`, `WebMvcRegistrations` and `HandlerMethodArgumentResolver` beans, plus `MockMvc`. Services and repositories aren't created, so each one a controller needs must be a `@MockitoBean`. `@WebMvcTest(OrderController.class)` narrows it to one controller. In Boot 4 it lives in `org.springframework.boot.webmvc.test.autoconfigure`.

</details>

**G1266. What does `@DataJpaTest` do by default?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Loads JPA entities, repositories, the `DataSource` and `EntityManager` (with `TestEntityManager`), but no services or controllers. It replaces the database with an embedded one unless you say `@AutoConfigureTestDatabase(replace = NONE)` or use `@ServiceConnection`, and each test is **transactional and rolled back** at the end.

</details>

**G1267. Why can a rolled-back `@DataJpaTest` pass while production fails?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Nothing is committed and maybe nothing is even flushed: JPA delays SQL until a flush, and deferred constraints are checked only at commit. Constraint violations, triggers and commit-time behaviour stay hidden. Call `flush()` (or `saveAndFlush`) in the test, and use a real database of the same kind as production.

</details>

**G1268. How does the Spring TestContext framework avoid starting a context for every test class?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

It caches application contexts by a key built from the configuration: locations, classes, initializers, context customizers (`@MockitoBean`, `@DynamicPropertySource`, `@TestBean`...), the loader, the parent, active profiles and `@TestPropertySource`. Equal keys share one context. The cache is LRU with a default maximum of 32 (`spring.test.context.cache.maxSize`).

</details>

**G1269. What breaks context caching in practice?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Every class with its own mix of `@MockitoBean`s, profiles or properties gets a different key and a new context, and `@DirtiesContext` throws a context away. Fix: put shared test configuration in a common base class or annotation, and use `@DirtiesContext` only when a test really corrupts the context.

</details>

**G1270. `MockMvc` vs a real HTTP test with `RANDOM_PORT`?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

`MockMvc` calls the `DispatcherServlet` in the same thread, with no network or server: fast, and `@Transactional` tests still roll back. `@SpringBootTest(webEnvironment = RANDOM_PORT)` starts a real server on a free port and sends real HTTP requests, so the server code runs in other threads: test transactions don't cover the server's work, and data must be cleaned up explicitly.

</details>

**G1271. What problem does Testcontainers solve, and what does `@ServiceConnection` add?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

It starts real dependencies (PostgreSQL, Kafka, Redis) in Docker for the test, so you test against the same engine as production instead of H2. `@ServiceConnection` on a `@Container` field lets Boot derive the connection properties (URL, user, password) from the container automatically, replacing a `@DynamicPropertySource` method.

</details>

**G1272. Name four common causes of flaky tests and the fix for each.**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

**Time** (`LocalDate.now()`): inject a `Clock`. **Async work** (`Thread.sleep`): poll with Awaitility. **Shared state between tests** (static fields, leftover rows): reset in `@BeforeEach` or roll back, and never depend on test order. **Unordered collections** (`HashMap`/`Set.of` iteration): sort or compare as sets. Also random ports and real networks.

</details>

**G1273. Why poll with Awaitility instead of `Thread.sleep`?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

A sleep is a guess: too short and it fails on a slow CI machine, too long and it wastes time every run. `await().atMost(5, SECONDS).until(...)` checks repeatedly, returns as soon as the condition holds, and fails with a clear `ConditionTimeoutException` only when it truly never happens.

</details>

**G1274. How do you test code that depends on the current date in a time zone?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Pass a `java.time.Clock` (bean in production, `Clock.fixed(instant, zone)` in tests) and an explicit `ZoneId` instead of calling `LocalDate.now()`. Test the edges: just before and after local midnight, a different offset from the machine's, and the exact expiry instant.

</details>

**G1275. In `@CsvSource`, what's the difference between `a, , ''` values?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Unquoted values are trimmed. An **empty unquoted** value becomes `null`; a quoted `''` becomes the **empty string**; `nullValues = "NIL"` makes that unquoted token `null` too. Use single quotes to keep commas or spaces inside a value.

</details>

**G1276. What is mutation testing, and why is line coverage not enough?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

A tool such as PIT makes small changes to the code (flip `>=` to `>`, change constants, swap returns) and reruns the tests; a **surviving** mutant shows behaviour no test checks. Coverage only proves a line ran, not that any assertion would notice it being wrong. Equivalent mutants (identical behaviour) can't be killed and are excluded.

</details>

**G1277. A test passes alone but fails in the full suite. How do you find the cause?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

Another test leaves state behind (a polluter): static fields, caches, committed rows, system properties, a mocked singleton. Run the victim after each earlier test on its own to find the polluter, then fix the isolation (reset in `@BeforeEach`/`@AfterEach`, roll back, use unique data) instead of fixing the order. A test that fails alone but passes in the suite secretly depends on another test's leftovers.

</details>

**G1278. What makes a good test, in one checklist?**  
`Backend · Day 17` · session 28
<details><summary>Answer</summary>

One behaviour per test with a name that says it; arrange-act-assert; tests the public behaviour, not private details; independent of order, time zone, clock and network; fast; deterministic data from builders; fails with a clear message (AssertJ); and checked for meaning, not just coverage.

</details>


### Backend Day 18: Actuator, logging and metrics

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 29_

**G1279. (Actuator, logging and metrics) What does Spring Boot Actuator expose over HTTP by default, and how do you change it?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Only `health` (over HTTP and JMX). Use `management.endpoints.web.exposure.include=health,info,prometheus` (or `*`) and `exclude` (which wins over include). Quote `"*"` in YAML. Every exposed endpoint is a potential leak, so expose the minimum and secure the rest.

</details>

**G1280. Exposure vs access for actuator endpoints?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Access (`management.endpoint.<id>.access` = `none`, `read-only`, `unrestricted`; `management.endpoints.access.default`; capped by `management.endpoints.access.max-permitted`) decides whether the endpoint exists and allows writes; inaccessible endpoints are removed. Exposure decides whether an accessible endpoint is reachable over HTTP or JMX. All endpoints are unrestricted by default except `shutdown` and `heapdump`.

</details>

**G1281. How do you secure actuator endpoints?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Expose few; put them on an internal management port (`management.server.port`); define a `SecurityFilterChain` with `securityMatcher(EndpointRequest.toAnyEndpoint())` and role rules. If Spring Security is present and you define no chain, Boot secures every actuator endpoint except `/health`. CSRF makes POSTs to `loggers`/`shutdown` fail with 403 under default security.

</details>

**G1282. How is the overall health status computed and mapped to HTTP?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Each `HealthIndicator` returns a status; the aggregator picks the first in the order DOWN, OUT_OF_SERVICE, UP, UNKNOWN (statuses it doesn't know are ignored; none known → UNKNOWN). DOWN and OUT_OF_SERVICE map to 503, everything else to 200. Custom statuses need `management.endpoint.health.status.order` and `...status.http-mapping.<status>`.

</details>

**G1283. Liveness vs readiness probes?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Liveness: "is the process healthy, or should Kubernetes restart it?" — must not depend on external systems. Readiness: "should traffic be sent here now?" — refusing during startup, warm-up and graceful shutdown, and may include dependencies this instance needs. Boot exposes them as `/actuator/health/liveness` and `/readiness` (and `/livez`, `/readyz` with `probes.add-additional-paths=true`).

</details>

**G1284. Why must the database never be in the liveness group?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

When the shared database goes down, every pod fails liveness and Kubernetes restarts all of them, repeatedly; recovery is slower and the restarted pods hammer the database when it returns. A database problem should at most make pods unready, never restart them.

</details>

**G1285. How do you write a custom health indicator, and what's its id?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

A bean implementing `HealthIndicator` (Boot 4 package `org.springframework.boot.health.contributor`) returning `Health.up()` or `Health.down().withDetail(...)`. The id is the bean name without the `HealthIndicator` suffix (`paymentGatewayHealthIndicator` → `paymentGateway`). Keep it fast with timeouts; Boot warns about indicators slower than 10 s.

</details>

**G1286. What do `show-details` and `show-components` control?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

How much of the health response is shown: `never` (default), `when-authorized` (users in `management.endpoint.health.roles`, or any authenticated user if no roles), `always`. Hiding details stops leaking connection strings and versions.

</details>

**G1287. SLF4J vs Logback, and what does Boot use by default?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

SLF4J is the logging API your code calls; Logback is the implementation Boot uses by default (with bridges routing JUL, Commons Logging and Log4j into it). Levels: TRACE < DEBUG < INFO < WARN < ERROR (OFF disables); Logback has no FATAL, Boot maps it to ERROR. Default root level INFO.

</details>

**G1288. How is a logger's effective level found, and what are log groups?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

From the nearest configured ancestor by whole dotted segments (`com.example` covers `com.example.orders.Api`), else `logging.level.root`. Groups set several loggers at once: `logging.group.tomcat=org.apache.catalina,...` then `logging.level.tomcat=trace`; predefined `web` and `sql` (`org.springframework.jdbc.core`, `org.hibernate.SQL`).

</details>

**G1289. Why use `{}` placeholders, and how do you log an exception?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

`log.debug("Order {}", order)` formats only if DEBUG is enabled; concatenation always builds the string. Pass the exception as the last argument, not consumed by a placeholder: `log.error("Payment {} failed", id, e)` prints the stack trace; `"... failed: {}", id, e` prints only `e.toString()`. Log once, where the error is handled.

</details>

**G1290. How does Boot write and rotate log files?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Console only by default. `logging.file.name` (wins) or `logging.file.path` enable a file; Logback rotates at `logging.logback.rollingpolicy.max-file-size` (10 MB) and keeps `max-history` (7) archives, with `total-size-cap` and `file-name-pattern`. Prefer `logback-spring.xml` for custom config (adds `<springProfile>`). In containers, log JSON to stdout.

</details>

**G1291. How do you change a log level in production without restarting?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

POST `{"configuredLevel":"DEBUG"}` to `/actuator/loggers/com.example.orders` (endpoint exposed and secured); POST `null` to reset. It affects one instance until restart; switch it back after diagnosing.

</details>

**G1292. What is the MDC, and what are its two classic bugs?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

A per-thread map (`ThreadLocal`) whose entries are added to every log line on that thread (traceId, userId). Bugs: (1) not clearing it in `finally` on pooled threads leaks one request's id into the next request's logs; (2) work on another thread (`@Async`, executors, `CompletableFuture`) starts without it unless a `TaskDecorator`/context propagation copies it.

</details>

**G1293. (Actuator, logging and metrics) Why structured (JSON) logging, and how do you turn it on in Boot?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Fields are queryable without fragile regexes, multi-line stack traces stay in one event, MDC entries and `addKeyValue` pairs become fields, and escaping prevents log injection. `logging.structured.format.console=ecs` (or `gelf`, `logstash`; also `.file`).

</details>

**G1294. Counter, gauge, timer, distribution summary?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Counter: only increases (events; read with `rate()`). Gauge: current value sampled on demand (queue size). Timer: count, total time and max of events, optionally histogram buckets. DistributionSummary: like a timer for non-time sizes (bytes, items). Register through the injected `MeterRegistry`, not static `Metrics`.

</details>

**G1295. (Actuator, logging and metrics) What is metric cardinality, and how do you keep it under control?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

The number of distinct tag-value combinations; each is a time series. Use bounded tags only (method, status, URI **template**, outcome, region); never user ids, order ids, raw paths or exception messages. Use `MeterFilter` or `management.metrics.enable.<prefix>=false` to drop meters; put high-cardinality detail in logs and traces.

</details>

**G1296. Why can't you average percentiles, and what do you do instead?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

A percentile describes one distribution; averaging two instances' p99s doesn't give the p99 of the combined traffic and hides the bad instance. Publish histogram buckets (`management.metrics.distribution.percentiles-histogram.<meter>=true`, SLO buckets with `slo`) and compute `histogram_quantile(0.99, sum by (le)(rate(..._bucket[5m])))`.

</details>

**G1297. How does Prometheus `rate()` handle an application restart?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

A counter value lower than the previous one is treated as a reset, and the new value counts as fresh increase, so the rate never goes negative. Timers expose `_count`, `_sum`, `_max` (and `_bucket`); mean latency = `rate(_sum)/rate(_count)`.

</details>

**G1298. How does distributed tracing work in Boot, and what's the default sampling?**  
`Backend · Day 18` · session 29
<details><summary>Answer</summary>

Micrometer Tracing (OpenTelemetry or Brave) creates spans for incoming and outgoing calls, propagates context in the W3C `traceparent` header (version-traceId-parentSpanId-flags), puts `traceId`/`spanId` in the MDC (logs show `[traceId-spanId]`) and exports spans (OTLP via `spring-boot-starter-opentelemetry`, Zipkin). Boot samples 10% by default (`management.tracing.sampling.probability`); the decision is made at the root and followed by children.

</details>


### Backend Day 19: Caching, scheduling, async and events

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 29_

**G1299. (Caching, scheduling, async and events) How does `@Cacheable` work, and what turns it on?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

`@EnableCaching` makes Spring wrap the bean in a proxy. On each call the proxy builds a key, looks in the named cache, and on a hit returns the stored value without running the method; on a miss it runs the method and stores the result (unless `unless` vetoes it). Calls from inside the same class skip the proxy and aren't cached.

</details>

**G1300. What is Spring's default cache key?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

`SimpleKeyGenerator`: no parameters → `SimpleKey.EMPTY`; one parameter → the parameter itself; several → a `SimpleKey` of all of them. The method name isn't included, so two methods sharing a cache name collide on equal keys. Use separate caches or an explicit `key`.

</details>

**G1301. `@Cacheable` vs `@CachePut` vs `@CacheEvict`?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

`@Cacheable` skips the method on a hit. `@CachePut` always runs the method and stores the result. `@CacheEvict` removes one key, or every entry with `allEntries = true`, after the method succeeds (or before it with `beforeInvocation = true`).

</details>

**G1302. `condition` vs `unless` on `@Cacheable`?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

`condition` is evaluated before the call; if false there's no lookup and no store. `unless` is evaluated after the call, can use `#result`, and only prevents storing. Without `unless = "#result == null"`, null results are cached and served as hits.

</details>

**G1303. Which cache provider does Spring Boot pick?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

With no `CacheManager` bean it checks, in order: Generic, JCache, Hazelcast, Infinispan, Couchbase, Redis, Caffeine, Cache2k, and finally Simple (an unbounded `ConcurrentHashMap`, not for production). `spring.cache.type` forces one; `none` disables caching.

</details>

**G1304. Caffeine or Redis for caching?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

Caffeine is in-process (nanosecond reads, bounded with `spring.cache.caffeine.spec=maximumSize=...,expireAfterWrite=...`) but each pod has its own copy. Redis is shared and survives restarts (`spring.cache.redis.time-to-live`) but costs a network hop and serialisation. Often a small local cache sits in front of Redis.

</details>

**G1305. `expireAfterWrite` vs `expireAfterAccess`?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

After write: the entry dies a fixed time after it was stored, however often it's read, which caps staleness. After access: it dies only after a period without reads, so hot entries can stay (and be stale) forever. `refreshAfterWrite` reloads in the background while serving the old value.

</details>

**G1306. (Caching, scheduling, async and events) What is a cache stampede, and how do you prevent it?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

When a hot key expires, all concurrent requests miss and recompute it at once. Prevent it with `@Cacheable(sync = true)` (one loader per key per JVM, the others wait), refresh-ahead, jittered TTLs, or a distributed lock around very expensive loads.

</details>

**G1307. How do you keep cached data consistent with the database?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

Evict on every write path (API, admin, imports, direct DB changes via messages), always keep a TTL as a safety net, prefer eviction to `@CachePut`, cache DTOs rather than entities, and with several pods use a shared cache or broadcast evictions. A slow reader can still put an old value back after an eviction (the stale-write race); a TTL or a delayed second eviction limits it.

</details>

**G1308. (Caching, scheduling, async and events) How does `@Async` work, and what may it return?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

`@EnableAsync` creates a proxy that submits the call to an executor and returns immediately. Return `void` (errors go to the `AsyncUncaughtExceptionHandler`) or `CompletableFuture`/`Future` (errors are stored in the future). Any other return type gives the caller `null`. Self-invocation and private methods run synchronously.

</details>

**G1309. Which executor runs `@Async` methods in Spring Boot 4?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

`@Async("name")` picks a bean; otherwise an `AsyncConfigurer`'s executor; otherwise Boot's `applicationTaskExecutor`: a `ThreadPoolTaskExecutor` (8 core threads, unbounded queue, names `task-N`), or a virtual-thread `SimpleAsyncTaskExecutor` when `spring.threads.virtual.enabled=true`. Defining your own `Executor` bean makes Boot's back off unless `spring.task.execution.mode=force`.

</details>

**G1310. In what order does a thread pool use core threads, the queue and max threads?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

New task: start a thread if below core size; else queue it if there's room; else start an extra thread if below max size; else reject (`TaskRejectedException` in Spring). With an unbounded queue the max size is never used, so set `spring.task.execution.pool.queue-capacity`.

</details>

**G1311. Does `@Async` code see the caller's transaction, MDC and logged-in user?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

No: all three are ThreadLocal-bound. The async method runs outside the caller's transaction (it may not even see uncommitted rows), without MDC values and without the security context unless you propagate them (`TaskDecorator`, `spring.task.execution.propagate-context`, `DelegatingSecurityContextAsyncTaskExecutor`). Pass ids as arguments and trigger after commit when needed.

</details>

**G1312. `fixedDelay` vs `fixedRate` vs `cron`?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

fixedDelay: start N after the previous run ends (good for polling). fixedRate: start every N from the previous start; late runs start back to back to catch up, without overlapping. cron: six fields with seconds first, evaluated in `zone` (or the server's zone); the next time is computed after the run completes, so missed slots are skipped. Default unit is milliseconds (`timeUnit` changes it).

</details>

**G1313. Why do my scheduled jobs delay each other?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

Boot's `ThreadPoolTaskScheduler` has one thread by default, so a long job blocks all others. Raise `spring.task.scheduling.pool.size`, or have long jobs hand their work to an executor. With virtual threads Boot uses a `SimpleAsyncTaskScheduler`, which ignores the pool settings.

</details>

**G1314. How do you make a `@Scheduled` job run once in a cluster?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

Every instance runs every scheduled method. Use a distributed lock such as ShedLock (`@SchedulerLock(name, lockAtMostFor, lockAtLeastFor)` with a shared lock table), a single dedicated runner, a Kubernetes CronJob, or clustered Quartz, and make the job idempotent anyway.

</details>

**G1315. How does a Spring cron expression treat day-of-month and day-of-week?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

Spring's `CronExpression` checks every field, so both must match: `0 0 0 13 * FRI` is only Friday the 13th (Unix cron would OR them). Days of week are 0–7 (0 and 7 are Sunday) or `MON`–`SUN`; macros like `@daily` and `@hourly` exist. Test with `CronExpression.parse(...).next(...)`.

</details>

**G1316. Are Spring application events synchronous?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

Yes by default: `publishEvent` calls matching listeners on the same thread, in `@Order` order, inside the publisher's transaction, and returns afterwards; a listener's exception propagates to the publisher and later listeners don't run. A listener's return value is published as a new event. `@Async` listeners run on an executor and their exceptions don't reach the publisher.

</details>

**G1317. What does `@TransactionalEventListener` do, and what if there's no transaction?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

It parks the listener until a transaction phase: AFTER_COMMIT (default), BEFORE_COMMIT (an exception rolls back), AFTER_ROLLBACK or AFTER_COMPLETION. After-phase exceptions are only logged. Published with no active transaction, the listener isn't called unless `fallbackExecution = true`. DB writes in it need `@Transactional(propagation = REQUIRES_NEW)` (Spring 6.1+ rejects plain `@Transactional` there).

</details>

**G1318. After-commit listener or transactional outbox?**  
`Backend · Day 19` · session 29
<details><summary>Answer</summary>

An after-commit listener runs only if the data committed, but its side effect is lost if the process dies between commit and listener, or if the listener fails. An outbox row written in the same transaction survives crashes and is published later by a relay (at least once), so receivers must be idempotent. Use the outbox for side effects that must happen.

</details>


### Backend Day 20: Microservices and messaging

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 30_

**G1319. What changes when a method call becomes a call to another service?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

It can be slow, fail, or succeed without you knowing (the response was lost), and there's no shared transaction. Design every call to be bounded (timeouts), careful (safe retries), self-protecting (breakers, bulkheads) and repeatable (idempotency).

</details>

**G1320. (Microservices and messaging) Connect timeout vs read timeout, and how do you set them in Boot 4?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Connect: the longest wait to open the TCP connection. Read/response: the longest wait for the answer. `spring.http.clients.connect-timeout`/`read-timeout` for every client; `spring.http.serviceclient.<group>.read-timeout` for one HTTP service group.

</details>

**G1321. What happens on the server when the client times out?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Usually nothing stops: the server keeps working and may complete the action (reserve stock, charge a card). A timeout only ends your wait, so non-idempotent calls need idempotency keys, and deadlines should travel with the request.

</details>

**G1322. What is a deadline budget?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

The edge sets a deadline; each hop uses `timeout = min(own default, remaining − margin)` and skips the call when nothing is left. Fixed per-hop timeouts can finish after the client has gone; a budget fails before the deadline instead.

</details>

**G1323. Which failures should be retried?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Transient ones: timeouts, connection resets, 502/503/504, and 429 after `Retry-After`, only on idempotent operations or with an idempotency key. Never 400/404/422 or validation errors; usually not 500 bugs.

</details>

**G1324. What are Spring Framework 7's `@Retryable` defaults?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Enabled by `@EnableResilientMethods`: any exception, `maxRetries = 3` (4 attempts), 1 s delay; `includes`/`excludes` also match nested causes; `multiplier`, `maxDelay` and `jitter` shape waits. The caller sees the last exception. Retry wraps `@Transactional`, so each attempt gets a new transaction.

</details>

**G1325. Why add jitter, and why retry at only one layer?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Without jitter, every client retries at the same instant and knocks the recovering service over again. Retries multiply across layers: 3 attempts at each of 3 layers is 27 calls per click. Retry close to the dependency; everyone else fails fast.

</details>

**G1326. Explain the circuit breaker's three states.**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

CLOSED records results in a sliding window and opens when, after `minimumNumberOfCalls`, the failure (or slow-call) rate is at or above the threshold. OPEN rejects calls at once for `waitDurationInOpenState`. HALF_OPEN lets a few trial calls through; their failure rate decides CLOSED or OPEN again.

</details>

**G1327. Resilience4j circuit breaker defaults?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

failureRateThreshold 50%, slidingWindowType COUNT_BASED, slidingWindowSize 100, minimumNumberOfCalls 100, waitDurationInOpenState 60 s, permittedNumberOfCallsInHalfOpenState 10, slowCallDurationThreshold 60 s with slowCallRateThreshold 100%. Too cautious for low-traffic dependencies, so tune them.

</details>

**G1328. What is a bulkhead, and how does `@ConcurrencyLimit` behave?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

A per-dependency cap on concurrent calls (semaphore or own pool), so one slow dependency can't take every thread. `@ConcurrencyLimit(n)` makes extra callers wait by default; a rejecting bulkhead returns a fallback at once, which keeps latency flat.

</details>

**G1329. How do idempotency keys work?**  
`Backend · Day 20` · session 30 · also in: System design · Day 8
<details><summary>Answer</summary>

The client creates one key per logical operation and sends it on every retry. The server claims it atomically (a unique key), does the work and stores the response; repeats get the stored response, the same key with a different body gets 422, and keys expire after a retention period.

**Also answered in System design · Day 8:**

The client sends a unique key per operation; the server claims it atomically, stores the first response, replays it for retries, rejects the key with different parameters (422), returns 409 while the first is running, and expires keys (Stripe: after at least 24 h).

</details>

**G1330. How does Kafka choose a partition for a keyed record?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

`toPositive(murmur2(keyBytes)) % numPartitions` (Kafka's `BuiltInPartitioner.partitionForKey`). The same key always goes to the same partition, which keeps its order; records without a key are spread by the sticky partitioner. Adding partitions moves most keys.

</details>

**G1331. What guarantees does Kafka give about order?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Only within one partition. To keep events for one order in order, key them by order id; adding partitions, mixed partitioners, retry topics and dead-lettering can still reorder events, so consumers should check state transitions.

</details>

**G1332. How does a consumer group divide the work?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Members with the same `group.id` share the partitions; each partition goes to exactly one member, and extra members sit idle. Different groups each get every message. Offsets are committed per group and partition; lag = log end − committed.

</details>

**G1333. (Microservices and messaging) What triggers a rebalance, and why does it cause duplicates?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

A member joining or leaving, missing heartbeats (`session.timeout.ms`), or not calling `poll()` within `max.poll.interval.ms` (300 s by default). The new owner resumes from the last committed offset, so records processed but not yet committed are delivered again.

</details>

**G1334. At-most-once vs at-least-once vs exactly-once?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

Commit before processing: a crash loses the record (at-most-once). Commit after: a crash repeats it (at-least-once, the normal choice; Spring's default `AckMode.BATCH` can repeat a whole batch). Kafka transactions give exactly-once only for Kafka-to-Kafka; external side effects need idempotent consumers.

</details>

**G1335. What does Spring Kafka's `DefaultErrorHandler` do by default?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

It seeks back and redelivers the failed record with `FixedBackOff(0, 9)` (10 attempts, no wait), then the default recoverer logs and skips it, so the record is lost. Fatal errors such as `DeserializationException` skip retries. The partition is blocked while retrying.

</details>

**G1336. How do you set up dead-letter handling?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

A `DefaultErrorHandler` bean with a `DeadLetterPublishingRecoverer` and a short back-off such as `FixedBackOff(1000, 2)`; records go to `<topic>-dlt` on the same partition with exception headers. Add `addNotRetryableExceptions(...)` for validation errors, an `ErrorHandlingDeserializer` for bad bytes, and alerts plus a replay tool.

</details>

**G1337. (Microservices and messaging) What is the transactional outbox, and why is it needed?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

`save(order); kafka.send(event)` can lose or invent events because the two writes don't share a transaction. Instead, write the event to an `outbox` table in the same transaction, and let a relay (polling or CDC) publish it at least once; consumers deduplicate by event id (the inbox).

</details>

**G1338. What is a saga, and what are the rules for compensations?**  
`Backend · Day 20` · session 30
<details><summary>Answer</summary>

A business transaction made of local steps across services; on failure, completed steps are undone in reverse order by compensating actions (refund, release stock). Compensations must be idempotent and retried, the saga state is persisted, and if one can't succeed the saga stops in a visible NEEDS_ATTENTION state. Orchestration uses one coordinator, choreography uses events.

</details>


### Backend Day 21: Docker and deployment

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 30_

**G1339. Why does the order of Dockerfile steps matter?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Each step's cache key includes the layer below it, so the first changed step and every step after it run again. Put rarely changing things (JRE, dependencies) first and the frequently changing application code last.

</details>

**G1340. (Docker and deployment) What layers does a Spring Boot layered jar have, and how do you extract them?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

`dependencies`, `spring-boot-loader`, `snapshot-dependencies`, `application` (least to most likely to change). Extract with `java -Djarmode=tools -jar app.jar extract --layers --destination extracted`, then `COPY` each folder in that order.

</details>

**G1341. Is a rebuilt layer always pushed again?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

No. Registries store layers by content digest; a `COPY` of unchanged files reproduces the same digest and isn't uploaded. `RUN` steps usually produce different bytes (timestamps, downloads), so they are pushed again.

</details>

**G1342. (Docker and deployment) You delete a secret file in a later Dockerfile step. Is it gone?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Only from the merged view. The earlier layer still contains it and anyone who pulls the image can extract it. Use BuildKit secret mounts (`RUN --mount=type=secret`) or a build stage that isn't shipped.

</details>

**G1343. What are buildpacks in Spring Boot?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

`mvn spring-boot:build-image` or `gradle bootBuildImage` builds an OCI image with Cloud Native Buildpacks: no Dockerfile, a layered image, a memory calculator for the JVM, and an easy base-image rebuild.

</details>

**G1344. Why is shell-form `ENTRYPOINT java -jar app.jar` a problem?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

The shell is PID 1 and doesn't forward SIGTERM to java, so Spring's graceful shutdown never runs; the kubelet waits the grace period and then SIGKILLs (exit 137). Use exec form `ENTRYPOINT ["java","-jar","app.jar"]` or `exec java ...` in a script.

</details>

**G1345. What do exit codes 143 and 137 mean?**  
`Backend · Day 21` · session 30 · also in: Cloud and DevOps · Day 1
<details><summary>Answer</summary>

128 + signal: 143 = SIGTERM (a normal stop, usually clean), 137 = SIGKILL (killed: grace period exceeded or the OOM killer). 137 with `OOMKilled` in `kubectl describe` means the container passed its memory limit.

**Also answered in Cloud and DevOps · Day 1:**

128 + signal: 143 = SIGTERM (15), 137 = SIGKILL (9), often the out-of-memory killer.

</details>

**G1346. How does graceful shutdown work in Spring Boot?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

On by default for embedded servers: on SIGTERM the server stops accepting new requests and waits for active ones, up to `spring.lifecycle.timeout-per-shutdown-phase` (default 30 s). `server.shutdown=immediate` turns it off.

</details>

**G1347. Why add a preStop sleep in Kubernetes?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Removing the pod from Service endpoints happens in parallel with SIGTERM. Without a short delay the app closes its listener while load balancers still send traffic, giving 502s/connection refused. `preStop: sleep` (or an exec sleep) keeps it serving for a few seconds.

</details>

**G1348. What must fit inside `terminationGracePeriodSeconds`?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

preStop time + Spring's shutdown phase timeout + closing resources. The default grace period is 30 s; after it the kubelet sends SIGKILL. So with a 10 s preStop and a 30 s phase timeout, raise the grace period to about 45 s.

</details>

**G1349. How much heap does the JVM take in a container by default?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

`MaxRAMPercentage` defaults to 25% of the container limit: 512 MB gives a 128 MB heap. Raise it (often 50–75%) but leave room for metaspace, thread stacks, code cache, direct buffers and GC overhead.

</details>

**G1350. Which garbage collector does the JVM choose in a small container?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

With fewer than 2 CPUs or less than about 1792 MB it isn't a 'server-class machine' and picks Serial GC; otherwise G1. Set `-XX:+UseG1GC` (or another collector) explicitly if you care.

</details>

**G1351. Liveness vs readiness vs startup probe?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Liveness: 'am I broken beyond repair?' (failure restarts the container). Readiness: 'can I take traffic now?' (failure removes the pod from endpoints). Startup: holds back the other probes until a slow start finishes.

</details>

**G1352. Why must liveness not check the database?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

If the database goes down, every pod fails liveness and gets restarted, which doesn't fix the database and adds a restart storm. Put external dependencies in readiness (or nowhere) and keep liveness about the app's own state.

</details>

**G1353. Which endpoints does Boot give for probes?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

`/actuator/health/liveness` and `/actuator/health/readiness` (enabled automatically on Kubernetes); `management.endpoint.health.probes.add-additional-paths=true` also serves `/livez` and `/readyz` on the main port.

</details>

**G1354. How does `SPRING_DATASOURCE_URL` map to a property?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Relaxed binding: dots become `_`, dashes are removed, letters uppercase, `[n]` becomes `_n`. So `spring.datasource.url` ← `SPRING_DATASOURCE_URL`, `my.list[0]` ← `MY_LIST_0`. A dash in the variable name doesn't bind. Lower-case names and the legacy form (`MY_PROP_NAME` for `my.prop-name`) also work, but only the documented form is the convention, and the legacy one loses to it.

</details>

**G1355. How do you mount Kubernetes secrets as Spring properties?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Mount the Secret as files and use `spring.config.import=optional:configtree:/etc/config/`: each file name becomes a property name and its content the value, so secrets don't appear in env dumps.

</details>

**G1356. maxSurge vs maxUnavailable?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

maxSurge: extra pods allowed above the replica count during a rollout (faster, needs spare capacity). maxUnavailable: pods allowed below it (saves resources, lowers capacity). `maxUnavailable: 0` keeps full capacity.

</details>

**G1357. How do you rename a column with zero downtime?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Expand/contract: add the new column (and write both), deploy code that reads the new one, backfill, and drop the old column only when no running or rollback version uses it. A one-step rename breaks the old pods mid-rollout.

</details>

**G1358. What is a canary release, and what makes its judgement trustworthy?**  
`Backend · Day 21` · session 30
<details><summary>Answer</summary>

Send a small share of traffic to the new version and compare it to the baseline on the same traffic. Wait for enough requests, compare error rate and latency with both relative and absolute thresholds, then promote step by step or roll back.

</details>


### Backend Day 22: master sheet and production scenarios

_Source: [backend/revision/flashcards.md](../backend/revision/flashcards.md), session 31_

**G1359. What are the five steps of the incident method?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Scope (what, who, since when), evidence (metrics → traces → logs → dumps), mitigate (roll back, flag off, shed load), fix the real cause, prevent (a test, an alert, a limit, a runbook). Ask "what changed?" first and look at saturation first.

</details>

**G1360. (master sheet and production scenarios) State Little's law and one way to use it.**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

In flight = arrival rate × time in the system (L = λW). 300 requests/s holding a connection for 20 ms keep 6 connections busy on average, so a pool of 10 leaves headroom for bursts.

</details>

**G1361. What is the throughput ceiling of a pool of 10 connections with 50 ms hold time?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

10 / 0.05 s = 200 requests per second. Above that the queue grows without limit until requests hit the 30 s `connection-timeout`.

</details>

**G1362. Why does latency explode near 100% utilisation even with no errors?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Queueing: when arrivals exceed capacity even briefly, a queue forms, and bursty traffic makes that happen long before average utilisation reaches 100%. Keep bottlenecks well below 100% at peak.

</details>

**G1363. How is a nearest-rank percentile computed?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Sort the n values and take the one at position ⌈p/100 × n⌉ (1-based). With fewer than 100 values, p99 is the maximum.

</details>

**G1364. Why can't you average p99s across pods?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Pods carry different traffic, so the mean of their p99s is neither the fleet's p99 nor a bound on it. Sum the histogram buckets first, then compute the percentile (`histogram_quantile` over `sum by (le)`).

</details>

**G1365. What is the tail at scale?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

A page that waits for n parallel calls is slow if any of them is: `1 − (1 − p)ⁿ`. Ten calls that are each slow 1% of the time make about 9.6% of pages slow.

</details>

**G1366. (master sheet and production scenarios) How does a slow dependency take down endpoints that never call it?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Each call holds a request thread while it waits. Without a timeout, all threads end up waiting for the slow dependency and every other request is rejected (a cascading failure).

</details>

**G1367. Timeout vs bulkhead vs circuit breaker in a cascade?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

A timeout limits how long each call holds a thread; a bulkhead limits how many threads can wait on one dependency; a circuit breaker stops calling it for a while so it can recover.

</details>

**G1368. What is an error budget for 99.9% over 30 days?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

0.1% of requests may fail: about 43 minutes of total outage, or 30,000 failures at 1,000,000 requests a day.

</details>

**G1369. What is the burn rate?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Current error rate divided by the allowed error rate. 0.1% errors at a 99.9% SLO is burn rate 1 (the budget lasts the window); 5% is burn rate 50 (gone in about 14 hours).

</details>

**G1370. Which burn-rate alerts does the SRE Workbook recommend?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Page at 2% of the budget in 1 hour (burn rate 14.4) or 5% in 6 hours (burn rate 6); ticket at 10% in 3 days (burn rate 1). Each long window has a short window 1/12 its length, and both must exceed the threshold.

</details>

**G1371. Why add a short window to a burn-rate alert?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

A long window keeps firing long after errors stop (up to an hour for a 1-hour window). Requiring the short window too makes the alert stop about 5 minutes after recovery.

</details>

**G1372. Why do fixed-interval retries make recovery worse?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

All clients fail together and retry together, so each wave hits the recovering server far above capacity, and overload makes it even less efficient. Exponential backoff alone keeps them in lockstep; jitter spreads them out.

</details>

**G1373. Why might scaling out the app make an incident worse?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

If the database is the bottleneck, more pods mean more connections and more concurrent queries against it. Find the saturated resource before scaling anything.

</details>

**G1374. Customers were charged twice after timeouts. What's the chain and the fix?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

The provider was slow, the client timed out and retried, and there was no idempotency key or unique constraint, so both captures succeeded. Fix: an idempotency key, a unique `(order_id, kind)` constraint, retries only on safe errors, reconciliation.

</details>

**G1375. Pods are `OOMKilled` after adding `@Cacheable`. Likely chain?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

No cache library, so Boot used the Simple cache (unbounded, no expiry), plus `-Xmx` equal to the container limit, so heap plus non-heap passes the limit. Fix: Caffeine with a size and TTL, `MaxRAMPercentage` about 70.

</details>

**G1376. Why should incident responders reach for feature flags first?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Turning a code path off takes seconds and needs no deploy or rollback, so users stop suffering while you investigate.

</details>

**G1377. What goes into a blameless postmortem?**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Timeline, impact, detection (how and how fast), the chain of causes (what allowed it, not who), what went well, and actions with owners and dates.

</details>

**G1378. Name five defaults that cause production surprises.**  
`Backend · Day 22` · session 31
<details><summary>Answer</summary>

Tomcat 200 threads; Hikari 10 connections with a 30 s wait; the Simple cache (unbounded); `@Async`'s unbounded queue; Kafka's error handler (10 attempts, then log); 30 s grace period; 25% heap.

</details>


## Step 2: Backend SQL bank (111 cards)
> **In one line:** every Backend SQL bank card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### Concept cards

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 32_

**G1379. What does `x NOT IN (1, NULL)` return?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

Unknown (treated as false) for every x, so no rows. Use NOT EXISTS.

</details>

**G1380. Order of logical query processing?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

FROM and JOIN, WHERE, GROUP BY, HAVING, window functions, SELECT, DISTINCT, ORDER BY, LIMIT.

</details>

**G1381. Where does a filter on the optional table of a LEFT JOIN go?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

In ON; in WHERE it removes the unmatched rows and turns the join into an inner join.

</details>

**G1382. ROW_NUMBER vs RANK vs DENSE_RANK on ties 100, 90, 90, 80?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

1, 2, 3, 4; 1, 2, 2, 4; 1, 2, 2, 3.

</details>

**G1383. Default window frame when there is an ORDER BY?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW, which includes peers with equal order values.

</details>

**G1384. Why can a window function not be filtered in WHERE?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

It is computed after WHERE; filter it in an outer query or CTE.

</details>

**G1385. How do set operations treat NULLs?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

As equal (not distinct), unlike `=`.

</details>

**G1386. What makes a predicate sargable?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

The bare indexed column compared with a value or range, no function or arithmetic on the column.

</details>

**G1387. Composite index column order for `a = ? AND b > ? ORDER BY b`?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

(a, b): equality first, then the range/sort column.

</details>

**G1388. Islands trick for consecutive values?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

value minus ROW_NUMBER() OVER (ORDER BY value) is constant inside each run.

</details>

**G1389. Two ranges [s1, e1] and [s2, e2] overlap when?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

s1 <= e2 AND s2 <= e1 (with open ends as far future).

</details>

**G1390. UNION vs UNION ALL?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

UNION removes duplicate rows (extra sort or hash); UNION ALL keeps all.

</details>

**G1391. Upsert syntax in SQLite/PostgreSQL, MySQL, Oracle?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

ON CONFLICT (key) DO UPDATE; ON DUPLICATE KEY UPDATE; MERGE.

</details>

**G1392. Oracle and empty strings?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

Oracle stores '' as NULL.

</details>

**G1393. Aggregate without GROUP BY on an empty table?**  
`Backend SQL bank · Concept cards` · session 32
<details><summary>Answer</summary>

One row: COUNT gives 0, SUM/AVG/MAX give NULL.

</details>


### Pattern 1: Filtering and sorting

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 32_

**G1394. (Easy). List the name and salary of everyone in the Sales department who earns at least 50,000. Show the highest salary first; for equal salaries, sort by name.**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: that is exactly what `WHERE dept = 'Sales' AND salary >= 50000` plus `ORDER BY salary DESC, name` says. The database does the reading and sorting for you.

Trap: Writing `salary > 50000` when the question says "at least".

Full problem: [1.1 Well-paid people in Sales](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-11-well-paid-people-in-sales-easy).

</details>

**G1395. (Easy). Show the id and name of every employee whose name starts with the letter A, whether written as 'A' or 'a'. Sort by name, then id.**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: `lower(name) LIKE 'a%'`: lower-casing the column makes the rule the same on every database, and `'a%'` means "a, then anything".

Trap: Relying on SQLite or MySQL ignoring case in `LIKE`: the same query on PostgreSQL or Oracle silently misses 'arun'.

Full problem: [1.2 Names that start with A, any capital letter](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-12-names-that-start-with-a-any-capital-letter-easy).

</details>

**G1396. (Easy). List the id and name of employees whose email is missing, in id order.**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: `WHERE email IS NULL`. Comparisons with NULL give UNKNOWN, and `WHERE` keeps only TRUE rows, so `email = NULL` returns nothing.

Trap: `= NULL` or `<> NULL`: both are UNKNOWN for every row.

Full problem: [1.3 Who has no email?](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-13-who-has-no-email-easy).

</details>

**G1397. (Medium). Show the id, name and hire date of everyone hired in calendar year 2023, oldest hire first (then id).**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: use a range: `hired >= '2023-01-01' AND hired < '2024-01-01'`. It gives the same rows as cutting out the year, but leaves the column untouched, so an index on `hired` can be used (the condition is *sargable*: Search ARGument ABLE).

Trap: `BETWEEN '2023-01-01' AND '2023-12-31'` on a timestamp column (misses times on the last day).

Full problem: [1.4 People hired in 2023](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-14-people-hired-in-2023-medium).

</details>

**G1398. (Medium). The screen shows 3 employees per page, ordered by salary (highest first) and then id. Return page 2: id, name and salary.**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: `ORDER BY salary DESC, id` makes the order unique (id breaks salary ties), then `LIMIT 3 OFFSET 3` skips page 1 and takes page 2.

Trap: Paging without a unique order (people appear on two pages or on none).

Full problem: [1.5 Page 2 of a sorted list](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-15-page-2-of-a-sorted-list-medium).

</details>

**G1399. (Medium). List id, name and dept sorted by department name, with employees who have no department at the end; inside a department sort by name, then id.**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: a `CASE` flag does the split inside `ORDER BY`: rows with flag 0 (have a department) come first, then flag 1 (NULL).

Trap: Assuming NULLs always sort last (true in PostgreSQL and Oracle ascending, false in MySQL and SQLite).

Full problem: [1.6 Unassigned people at the bottom](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-16-unassigned-people-at-the-bottom-medium).

</details>

**G1400. (Medium). List id and name of every employee who is not in Sales or Ops. People with no department count as "not in Sales or Ops". Order by id.**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: `WHERE dept IS NULL OR dept NOT IN ('Sales', 'Ops')`. The first part handles the unknowns explicitly; the second is the normal list test.

Trap: Forgetting that `NOT IN` is UNKNOWN for a NULL value.

Full problem: [1.7 Everyone outside Sales and Ops](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-17-everyone-outside-sales-and-ops-medium).

</details>

**G1401. (Hard). The list is ordered by salary (highest first), then id. The last row on the screen was salary 60,000, id 1. Return the next 3 rows (id, name, salary).**  
`Backend SQL bank · SQL pattern 1` · session 32
<details><summary>Answer</summary>

Approach: describe "after the bookmark" as a condition: lower salary, or same salary with a bigger id. With an index on (salary, id) the database jumps straight to the bookmark, so page 1,000 is as fast as page 2.

Trap: Using only the first sort column in the cursor, which skips or repeats rows with equal salaries.

Full problem: [1.8 Fast next page with a cursor (keyset paging)](../backend/sql-problem-bank/01-filtering-and-sorting.md#problem-18-fast-next-page-with-a-cursor-keyset-paging-hard).

</details>


### Pattern 2: Aggregation, GROUP BY and HAVING

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 32_

**G1402. (Easy). For each customer, show the number of orders and the total amount. If none of a customer's orders has an amount, the total should be empty (NULL). Order by customer.**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: `GROUP BY customer` builds the piles; `COUNT(*)` counts all rows in a pile; `SUM(amount)` adds the non-NULL amounts and is NULL for a pile with no amounts.

Trap: `COUNT(column)` when you meant "number of rows".

Full problem: [2.1 Orders and total per customer](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-21-orders-and-total-per-customer-easy).

</details>

**G1403. (Easy). List the customers who placed more than two orders, with their order count, alphabetically.**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: `GROUP BY customer HAVING COUNT(*) > 2`: the counting happens per group and `HAVING` keeps only big groups.

Trap: `WHERE COUNT(*) > 2` (an error: aggregates are not allowed in WHERE).

Full problem: [2.2 Customers with more than two orders](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-22-customers-with-more-than-two-orders-easy).

</details>

**G1404. (Medium). For each status, show the number of orders, the number of orders that have an amount, and the number of different customers. Order by status.**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: all three counts in one pass of `GROUP BY status`; each COUNT form answers a different question.

Trap: Believing `COUNT(col)` and `COUNT(*)` are the same.

Full problem: [2.3 Three kinds of COUNT per status](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-23-three-kinds-of-count-per-status-medium).

</details>

**G1405. (Medium). For each delivery city (treat unknown cities as one group), compute the average of the known order amounts. Show only groups whose average is at least 100. Order by city (the unknown group first).**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: `AVG(amount)` already ignores NULLs; `GROUP BY city` treats NULL cities as one group; `HAVING AVG(amount) >= 100` keeps the rich groups.

Trap: Replacing NULL with 0 inside AVG, which lowers the average.

Full problem: [2.4 Cities with a high average order](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-24-cities-with-a-high-average-order-medium).

</details>

**G1406. (Medium). For each customer show: how many orders are paid, how many are cancelled, and the total of paid amounts (0 if none). Order by customer.**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: one `GROUP BY customer` with three `CASE` expressions inside aggregates: one pass over the table, one row per customer.

Trap: `COUNT(CASE WHEN ... THEN 1 ELSE 0 END)`: COUNT counts non-NULL values, and 0 is not NULL; use `SUM`, or `COUNT(CASE WHEN ... THEN 1 END)` with no ELSE.

Full problem: [2.5 Paid and cancelled side by side](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-25-paid-and-cancelled-side-by-side-medium).

</details>

**G1407. (Medium). Which customers have only paid orders (no cancelled or pending ones)? Alphabetical.**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: count the non-paid orders per customer and keep customers where that count is 0. `WHERE` cannot do this, because it looks at one row at a time.

Trap: Filtering rows with WHERE, which answers "who has at least one paid order".

Full problem: [2.6 Customers whose every order is paid](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-26-customers-whose-every-order-is-paid-medium).

</details>

**G1408. (Hard). For each city (unknown cities as one group), show how many different customers ordered there and how many of them have a paid total of at least 150 in that city. Order by city.**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: a derived table (a subquery in `FROM`) gives one row per city and customer with the paid total; the outer query groups those rows by city.

Trap: Trying `SUM(SUM(...))` in one query (not allowed in SQLite or MySQL; Oracle allows nested aggregates only without other columns).

Full problem: [2.7 Big spenders per city (two levels of grouping)](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-27-big-spenders-per-city-two-levels-of-grouping-hard).

</details>

**G1409. (Hard). Which customer(s) have the highest total of paid amounts? Show the customer and the total; if several share the top total, show all of them alphabetically.**  
`Backend SQL bank · SQL pattern 2` · session 32
<details><summary>Answer</summary>

Approach: the same steps in SQL: the inner subquery computes the totals, `MAX` picks the top, and `HAVING` compares each group with it. Window functions (pattern 6) give another clean way with `RANK()`.

Trap: `LIMIT 1` when ties are possible (always ask "what about ties?").

Full problem: [2.8 Top spender, ties included](../backend/sql-problem-bank/02-aggregation-group-by-having.md#problem-28-top-spender-ties-included-hard).

</details>


### Pattern 3: Joins: inner, left, self, anti and semi

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 32_

**G1410. (Easy). List every order that belongs to a known customer: order id, customer name and amount, in order id order.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: `orders o JOIN customers c ON c.id = o.customer_id`: the database does the matching (with an index on `customers.id` it is a lookup, not a scan).

Trap: Forgetting the `ON` condition (a cross join: every order with every customer).

Full problem: [3.1 Orders with the customer name (inner join)](../backend/sql-problem-bank/03-joins.md#problem-31-orders-with-the-customer-name-inner-join-easy).

</details>

**G1411. (Easy). For every customer (including those who never ordered), show id, name and the number of orders. Order by id.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: `customers c LEFT JOIN orders o ON o.customer_id = c.id`, then `GROUP BY c.id, c.name` with `COUNT(o.id)`.

Trap: `COUNT(*)` after a left join.

Full problem: [3.2 Every customer and how many orders (left join)](../backend/sql-problem-bank/03-joins.md#problem-32-every-customer-and-how-many-orders-left-join-easy).

</details>

**G1412. (Medium). List id and name of customers who have no orders at all, by id.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: `NOT EXISTS` with a correlated subquery says exactly that, ignores NULLs in `orders.customer_id`, and most databases run it as an anti-join. `LEFT JOIN orders o ... WHERE o.id IS NULL` is the other correct form.

Trap: `NOT IN` over a column that can be NULL.

Full problem: [3.3 Customers who never ordered (anti-join)](../backend/sql-problem-bank/03-joins.md#problem-33-customers-who-never-ordered-anti-join-medium).

</details>

**G1413. (Medium). List id and name of customers who have at least one paid order over 100. Each customer once, by id.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: `EXISTS` stops at the first qualifying order and never duplicates the customer; `JOIN` + `DISTINCT` also works but does extra work and hides the intent.

Trap: Joining and then wondering why rows repeat.

Full problem: [3.4 Customers with a big paid order, listed once (semi-join)](../backend/sql-problem-bank/03-joins.md#problem-34-customers-with-a-big-paid-order-listed-once-semi-join-medium).

</details>

**G1414. (Medium). For every customer show their name and the name of the customer who referred them. If nobody referred them, or the referrer no longer exists, show NULL. Order by customer id.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: a self join with a left join: `c` is the customer, `r` is the referrer row.

Trap: Using the same alias twice or no aliases (ambiguous columns).

Full problem: [3.5 Who referred whom (self join)](../backend/sql-problem-bank/03-joins.md#problem-35-who-referred-whom-self-join-medium).

</details>

**G1415. (Medium). For every customer, show id, name, number of paid orders and paid total (0 when none). Order by id.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: put `o.status = 'paid'` in the `ON` clause, so only paid orders are attached; customers with none keep one NULL row and count 0.

Trap: Filtering the right table in `WHERE` after a left join.

Full problem: [3.6 Paid orders per customer: filter in ON, not in WHERE](../backend/sql-problem-bank/03-joins.md#problem-36-paid-orders-per-customer-filter-in-on-not-in-where-medium).

</details>

**G1416. (Hard). List every pair of different customers who live in the same (known) city, each pair once: first name, second name and city, with the smaller id first. Order by the first id, then the second.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: `customers a JOIN customers b ON a.city = b.city AND a.id < b.id`. NULL cities never match because `NULL = NULL` is unknown.

Trap: `<>` instead of `<` (duplicates).

Full problem: [3.7 Pairs of customers in the same city](../backend/sql-problem-bank/03-joins.md#problem-37-pairs-of-customers-in-the-same-city-hard).

</details>

**G1417. (Hard). Produce a data-quality report with two kinds of rows: 'customer without orders' (customer id) and 'order without customer' (order id: guest orders and orders pointing at a missing customer). Order by kind, then id.**  
`Backend SQL bank · SQL pattern 3` · session 32
<details><summary>Answer</summary>

Approach: two anti-joins, one per direction, each labelled with a constant `kind` column, combined with `UNION ALL` (no duplicates are possible because the kinds differ).

Trap: `NOT IN` against the customer ids when the left value can be NULL (`NULL NOT IN (...)` is unknown).

Full problem: [3.8 Mismatches on both sides (full outer join, portably)](../backend/sql-problem-bank/03-joins.md#problem-38-mismatches-on-both-sides-full-outer-join-portably-hard).

</details>


### Pattern 4: Subqueries and EXISTS

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 32_

**G1418. (Easy). List id, name and salary of employees who earn more than the average salary of all employees, by id.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: put the average query in brackets where the number would go; it runs once and its single value is compared with every row.

Trap: `WHERE salary > AVG(salary)` (aggregates are not allowed in WHERE).

Full problem: [4.1 Paid above the company average](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-41-paid-above-the-company-average-easy).

</details>

**G1419. (Easy). List id and name of employees whose department is named 'IT' or 'Ops', by id. Department ids can change, so do not type them in.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: let a subquery produce the ids; a join would also work, but `IN` cannot duplicate employees.

Trap: Hard-coding ids.

Full problem: [4.2 Employees in IT or Ops, by department name](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-42-employees-in-it-or-ops-by-department-name-easy).

</details>

**G1420. (Medium). List id, name and salary of employees who earn more than the average salary of their own department, by id. Employees without a department have no department average and are not listed.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: the correlated subquery does that lookup per row; the database usually computes it once per department, or turns it into a join with a grouped derived table.

Trap: Using the same alias inside and outside, so the "correlation" compares the inner table with itself.

Full problem: [4.3 Paid above their own department average (correlated subquery)](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-43-paid-above-their-own-department-average-correlated-subquery-medium).

</details>

**G1421. (Medium). List the id and name of departments that have no employees, by id.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: `NOT EXISTS` with a correlated subquery; it is not affected by Kiran's NULL dept_id.

Trap: `NOT IN` when the subquery column is nullable.

Full problem: [4.4 Departments with nobody in them](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-44-departments-with-nobody-in-them-medium).

</details>

**G1422. (Medium). List id and name of employees who are nobody's manager (no employee has them as manager_id), by id.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: `NOT EXISTS` asks "is there a report whose manager_id is my id?" and never compares with NULL.

Trap: `NOT IN` over a nullable column: the classic silent empty result.

Full problem: [4.5 Employees who manage nobody (the NOT IN trap)](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-45-employees-who-manage-nobody-the-not-in-trap-medium).

</details>

**G1423. (Medium). For each department, show the department name, employee name and salary of the highest-paid employee(s). Order by department name, then employee id.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: a correlated `MAX` subquery plus a join for the department name; ties stay because equality is tested per row.

Trap: Selecting a non-grouped column next to `MAX` and trusting the database to pick the right row (SQLite happens to; MySQL may pick any; PostgreSQL and Oracle refuse).

Full problem: [4.6 Top earner in each department, ties included](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-46-top-earner-in-each-department-ties-included-medium).

</details>

**G1424. (Hard). List id and name of employees (other than Asha, id 1) who work on every project that Asha works on, by id.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: the double `NOT EXISTS` (relational division). A counting version (join on Asha's projects and compare counts) also works, but gives a different answer when Asha has no projects.

Trap: Answering "at least one" instead of "all".

Full problem: [4.7 Works on every project Asha works on (relational division)](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-47-works-on-every-project-asha-works-on-relational-division-hard).

</details>

**G1425. (Hard). Return one row with one column `second_highest`: the second highest distinct salary, or NULL if there is no such salary.**  
`Backend SQL bank · SQL pattern 4` · session 32
<details><summary>Answer</summary>

Approach: `MAX` of salaries below the overall `MAX`. Because it is an aggregate without `GROUP BY`, it always returns exactly one row, with NULL when nothing qualifies, which is what the question wants.

Trap: `LIMIT 1 OFFSET 1` without `DISTINCT` (returns the top again when it is shared).

Full problem: [4.8 Second highest salary (NULL if there is none)](../backend/sql-problem-bank/04-subqueries-and-exists.md#problem-48-second-highest-salary-null-if-there-is-none-hard).

</details>


### Pattern 5: CTEs and recursive CTEs

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 33_

**G1426. (Easy). For each rep, total their sales. List rep_id, name and total for reps whose total is above the average of all rep totals, by rep_id. Ignore sales whose rep_id points to no employee.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: name the grouped result once with `WITH totals AS (...)` and read it twice.

Trap: Averaging raw sales instead of the per-rep totals.

Full problem: [5.1 Reps whose total beats the average rep total](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-51-reps-whose-total-beats-the-average-rep-total-easy).

</details>

**G1427. (Easy). Show every day from '2026-03-01' to '2026-03-07' with the total sold that day, 0 on days without sales, by day.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: a recursive CTE generates the days; `LEFT JOIN` the sales on the date and `COALESCE(SUM(...), 0)`.

Trap: Grouping the sales table directly (missing days).

Full problem: [5.2 Sales per day with zero for days without sales](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-52-sales-per-day-with-zero-for-days-without-sales-easy).

</details>

**G1428. (Medium). Starting from Esha (id 7), list her and every manager above her: level (0 for Esha, 1 for her manager, ...), id and name, by level.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: a recursive CTE: the anchor selects Esha with level 0, the recursive part joins `e.id = c.manager_id` and adds 1 to the level.

Trap: Joining in the wrong direction.

Full problem: [5.3 Esha's management chain, up to the top](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-53-eshas-management-chain-up-to-the-top-medium).

</details>

**G1429. (Medium). List everyone below Asha (id 1) at any level: depth (1 for direct reports), id and name, ordered by depth then id. Asha herself is not listed.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: recursive CTE downward; the anchor is the root, the recursive part finds direct reports of rows already in the CTE.

Trap: Joining `e.id = t.manager_id` (that walks up).

Full problem: [5.4 Everyone under Asha, with depth](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-54-everyone-under-asha-with-depth-medium).

</details>

**G1430. (Medium). For every employee, show id and the path of names from their top boss down to them, separated by ' > ' (for example 'Asha > Ravi > Dev'), by id.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: one recursive CTE from all roots downward, building the path as it goes; each employee appears exactly once because each has one manager.

Trap: Starting from everybody instead of from the roots.

Full problem: [5.5 Full path from the top for every employee](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-55-full-path-from-the-top-for-every-employee-medium).

</details>

**G1431. (Medium). Total sales per rep (ignoring unknown reps). For each region, list the rep(s) with the highest total: region, name and total, by region then rep id. Ties are all listed.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: two CTEs separated by a comma, then a join; each step can be run and checked on its own.

Trap: Comparing per-rep totals with a per-sale maximum.

Full problem: [5.6 Top rep per region, built from named steps](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-56-top-rep-per-region-built-from-named-steps-medium).

</details>

**G1432. (Hard). Links are one-way. List every node reachable from node 1 (including node 1), by node number. The links contain a cycle 1 → 2 → 3 → 1.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: a recursive CTE with `UNION`: the de-duplication plays the role of the visited set.

Trap: `UNION ALL` on cyclic data: an endless query (or a depth-limit error in MySQL).

Full problem: [5.7 Nodes reachable from node 1 in a graph with a cycle](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-57-nodes-reachable-from-node-1-in-a-graph-with-a-cycle-hard).

</details>

**G1433. (Hard). For every employee who has at least one report, show boss_id, name, team_size (everyone below them at any level) and team_salary (the sum of those people's salaries), by boss_id.**  
`Backend SQL bank · SQL pattern 5` · session 33
<details><summary>Answer</summary>

Approach: one recursive CTE builds the whole closure for all bosses at once; a join and a GROUP BY finish it.

Trap: Counting only direct reports.

Full problem: [5.8 Size and salary cost of every manager's whole team](../backend/sql-problem-bank/05-ctes-and-recursive-ctes.md#problem-58-size-and-salary-cost-of-every-managers-whole-team-hard).

</details>


### Pattern 6: Window functions

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 33_

**G1434. (Easy). For every sale show region, id, amount and its position rn inside its region (1 = biggest amount; equal amounts are broken by the smaller id first). Order by region, then rn.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: `ROW_NUMBER` with `PARTITION BY region` restarts the numbering in every region; the `ORDER BY` inside `OVER` decides who is first, and the tie-breaker `id` makes the numbering deterministic.

Trap: Leaving out the tie-breaker and getting different numbers on different runs.

Full problem: [6.1 Number the sales inside each region, biggest first](../backend/sql-problem-bank/06-window-functions.md#problem-61-number-the-sales-inside-each-region-biggest-first-easy).

</details>

**G1435. (Easy). For every sale show id, amount, rnk (RANK by amount, biggest first) and drnk (DENSE_RANK by amount). Order by amount descending, then id.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: two window functions over the same window.

Trap: Adding `id` to the window ORDER BY: then there are no ties and both become ROW_NUMBER.

Full problem: [6.2 RANK and DENSE_RANK side by side](../backend/sql-problem-bank/06-window-functions.md#problem-62-rank-and-denserank-side-by-side-easy).

</details>

**G1436. (Medium). Show the two biggest sales of each region (ties broken by smaller id): region, id, amount, ordered by region and position.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: `ROW_NUMBER` in a derived table (or CTE), then `WHERE rn <= 2` in the outer query.

Trap: Window function in WHERE (an error).

Full problem: [6.3 Top 2 sales per region (exactly 2)](../backend/sql-problem-bank/06-window-functions.md#problem-63-top-2-sales-per-region-exactly-2-medium).

</details>

**G1437. (Medium). For each region, list every sale whose amount is one of the two biggest distinct amounts in that region: region, id, amount, ordered by region, amount descending, id.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: `DENSE_RANK` per region in a derived table, filter `<= 2`.

Trap: Choosing RANK when the question says "distinct values".

Full problem: [6.4 Top 2 amounts per region, keeping ties](../backend/sql-problem-bank/06-window-functions.md#problem-64-top-2-amounts-per-region-keeping-ties-medium).

</details>

**G1438. (Medium). For every sale show region, day, id, amount and the running total of amount inside its region, in order of day then id. Order the output by region, day, id.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: a window `SUM` with an explicit `ROWS` frame and a unique order (day, id).

Trap: Relying on the default frame (`RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW`), which includes all peers with the same order value.

Full problem: [6.5 Running total per region](../backend/sql-problem-bank/06-window-functions.md#problem-65-running-total-per-region-medium).

</details>

**G1439. (Medium). For every sale show rep, day, id, amount, prev (the amount of the same rep's previous sale by day then id; NULL for their first) and change (amount minus prev). Order by rep, day, id.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: `LAG` once for prev; subtract for change (NULL minus anything is NULL, which is right for the first sale).

Trap: Wrong partition (comparing with another rep's sale).

Full problem: [6.6 Change from the previous sale of the same rep](../backend/sql-problem-bank/06-window-functions.md#problem-66-change-from-the-previous-sale-of-the-same-rep-medium).

</details>

**G1440. (Hard). Order all sales by day, then id. For every sale show id, day, amount and avg3: the average amount of this sale and up to two sales before it, rounded to 2 decimals. Order by day, id.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: one window `AVG` with a `ROWS` frame of three rows.

Trap: Confusing ROWS (count of rows) with RANGE (distance in the order value).

Full problem: [6.7 Three-sale moving average](../backend/sql-problem-bank/06-window-functions.md#problem-67-three-sale-moving-average-hard).

</details>

**G1441. (Hard). For every sale show id, region, amount and last_amount: the amount of the latest sale in the same region (latest by day, then id). Order by id.**  
`Backend SQL bank · SQL pattern 6` · session 33
<details><summary>Answer</summary>

Approach: `LAST_VALUE` with a frame covering the whole partition (or `FIRST_VALUE ... ORDER BY day DESC, id DESC`, which works with the default frame).

Trap: Trusting the default frame with LAST_VALUE or NTH_VALUE.

Full problem: [6.8 Latest amount of the region on every row (the LAST_VALUE trap)](../backend/sql-problem-bank/06-window-functions.md#problem-68-latest-amount-of-the-region-on-every-row-the-lastvalue-trap-hard).

</details>


### Pattern 7: NULL handling and CASE

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 33_

**G1442. (Easy). For each customer show id, name and contact: their email, or their phone if the email is NULL, or 'no contact' if both are NULL. Order by id.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: `COALESCE`, which is shorthand for that CASE.

Trap: `CASE WHEN email = NULL` (never true).

Full problem: [7.1 Best way to contact each customer](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-71-best-way-to-contact-each-customer-easy).

</details>

**G1443. (Easy). Show id, amount and size: 'small' when amount < 300, 'medium' when 300 to 799, 'large' when 800 or more. Order by id.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: one CASE, branches in increasing order; each later branch can rely on the earlier ones having failed.

Trap: Overlapping or wrongly ordered branches.

Full problem: [7.2 Label orders small, medium or large](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-72-label-orders-small-medium-or-large-easy).

</details>

**G1444. (Medium). For each customer_id in orders, show the total paid: the sum of amount minus discount, where a NULL discount means no discount. Order by customer_id.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: replace NULL by 0 inside the expression, then SUM.

Trap: Subtracting a nullable column directly.

Full problem: [7.3 Total paid per customer when discounts can be NULL](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-73-total-paid-per-customer-when-discounts-can-be-null-medium).

</details>

**G1445. (Medium). Show id, amount, qty and unit_price = amount / qty rounded to 2 decimals, using decimal (not integer) division, and NULL when qty is 0. Order by id.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: `NULLIF` makes the zero divisor NULL; `* 1.0` avoids integer division.

Trap: Integer division in SQLite and PostgreSQL (5 / 2 = 2).

Full problem: [7.4 Price per item without dividing by zero](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-74-price-per-item-without-dividing-by-zero-medium).

</details>

**G1446. (Medium). Return one row: missing_email, missing_phone, missing_city (number of NULLs in each column) and total_rows.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: one pass: `COUNT(*) - COUNT(col)` per column (or `SUM(CASE WHEN col IS NULL THEN 1 ELSE 0 END)`).

Trap: `= NULL` instead of `IS NULL`.

Full problem: [7.5 How many values are missing in each column](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-75-how-many-values-are-missing-in-each-column-medium).

</details>

**G1447. (Hard). List id and name of customers whose bill_city differs from city. A value versus NULL counts as different; NULL versus NULL counts as the same. Write it portably. Order by id.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: the three-case condition (portable), or the database's NULL-safe operator (`IS DISTINCT FROM`, `<=>`, `IS NOT`).

Trap: Plain `<>` silently skips every row with a NULL.

Full problem: [7.6 City and billing city differ (NULL-safe comparison)](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-76-city-and-billing-city-differ-null-safe-comparison-hard).

</details>

**G1448. (Hard). For every customer (including those with no orders) show id, name, save10 (orders with coupon SAVE10), new5 (orders with NEW5) and no_coupon (orders without a coupon). Order by id.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: one left join, one GROUP BY, three conditional counts. The no_coupon count must ignore the NULL row a left join makes for customers with no orders.

Trap: `ELSE 0` inside COUNT (use SUM if you want 1/0 style).

Full problem: [7.7 Coupon usage per customer as columns (CASE pivot)](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-77-coupon-usage-per-customer-as-columns-case-pivot-hard).

</details>

**G1449. (Hard). Which coupon code is used most? Show coupon and uses; list all codes tied for first; orders without a coupon do not count. Order by coupon.**  
`Backend SQL bank · SQL pattern 7` · session 33
<details><summary>Answer</summary>

Approach: filter NULLs in both places, group, and compare with the maximum count so ties stay.

Trap: Forgetting that GROUP BY makes a NULL group.

Full problem: [7.8 Most-used coupon, where "no coupon" is the biggest group](../backend/sql-problem-bank/07-null-handling-and-case.md#problem-78-most-used-coupon-where-no-coupon-is-the-biggest-group-hard).

</details>


### Pattern 8: Date and time problems

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 33_

**G1450. (Easy). For each month that has orders, show month ('YYYY-MM'), the number of orders and the total amount, by month.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: one key that sorts correctly as text: the first 7 characters of the ISO timestamp.

Trap: Grouping by month number alone (merges years).

Full problem: [8.1 Orders and revenue per month](../backend/sql-problem-bank/08-date-and-time.md#problem-81-orders-and-revenue-per-month-easy).

</details>

**G1451. (Easy). Today is 2026-03-15. List id and ordered_at of orders placed in the last 7 days counting today (2026-03-09 00:00 up to the end of 2026-03-15), by id.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: a half-open range on the raw column: start inclusive, the day after the end exclusive; no function touches the column.

Trap: `BETWEEN start AND end_date` on a timestamp (misses the last day after 00:00).

Full problem: [8.2 Orders in the last 7 days (today is 2026-03-15)](../backend/sql-problem-bank/08-date-and-time.md#problem-82-orders-in-the-last-7-days-today-is-2026-03-15-easy).

</details>

**G1452. (Medium). For every order show id and days: the number of calendar days from the order date to delivered_on (NULL if not delivered). Ignore the time of day. Order by id.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: both dates to day numbers, subtract; NULL delivered_on gives NULL automatically.

Trap: Subtracting day-of-month numbers.

Full problem: [8.3 Days from order to delivery](../backend/sql-problem-bank/08-date-and-time.md#problem-83-days-from-order-to-delivery-medium).

</details>

**G1453. (Medium). Show weekday number wd (0 = Sunday ... 6 = Saturday), day_name and the number of orders, for weekdays that have orders, by wd.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: weekday number as the group key (sorts Sunday..Saturday), a CASE for the name.

Trap: Assuming every database numbers weekdays the same way.

Full problem: [8.4 Orders per weekday](../backend/sql-problem-bank/08-date-and-time.md#problem-84-orders-per-weekday-medium).

</details>

**G1454. (Medium). Today is 2026-03-15. List id and customer of subscriptions active today: started on or before today and with end_on today or later, or no end. Order by id.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: the two-sided test with explicit NULL handling, brackets around the OR.

Trap: Forgetting the open end.

Full problem: [8.5 Subscriptions active today](../backend/sql-problem-bank/08-date-and-time.md#problem-85-subscriptions-active-today-medium).

</details>

**G1455. (Medium). Show hour ('00' to '23') and the number of orders placed in that hour of the day, for hours that have orders, by hour.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: extract the hour, group, count.

Trap: Wrong substring positions.

Full problem: [8.6 Busiest hours of the day](../backend/sql-problem-bank/08-date-and-time.md#problem-86-busiest-hours-of-the-day-medium).

</details>

**G1456. (Hard). For January to March 2026 show month, revenue (0 if none), prev (the previous month's revenue; NULL for January) and change (revenue minus prev). Order by month.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: recursive month calendar + monthly totals CTE + left join + LAG.

Trap: LAG over grouped rows with gaps: "previous row" is not "previous month".

Full problem: [8.7 Month-over-month revenue with empty months](../backend/sql-problem-bank/08-date-and-time.md#problem-87-month-over-month-revenue-with-empty-months-hard).

</details>

**G1457. (Hard). List pairs of subscriptions of the same customer whose date ranges overlap (sharing even one day counts; NULL end = open-ended): customer, first_id, second_id with first_id < second_id. Order by customer, first_id, second_id.**  
`Backend SQL bank · SQL pattern 8` · session 33
<details><summary>Answer</summary>

Approach: negate "no overlap": a ends before b starts, or b ends before a starts. That gives the two-comparison test.

Trap: Testing only "start inside the other range".

Full problem: [8.8 Overlapping subscriptions of the same customer](../backend/sql-problem-bank/08-date-and-time.md#problem-88-overlapping-subscriptions-of-the-same-customer-hard).

</details>


### Pattern 9: Set operations

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 33_

**G1458. (Easy). List each customer name that appears in jan or feb (or both), once, in name order.**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: `UNION` does the stacking and the de-duplication in one step.

Trap: Different column counts or incompatible types in the two SELECTs (an error).

Full problem: [9.1 Everyone who bought in January or February](../backend/sql-problem-bank/09-set-operations.md#problem-91-everyone-who-bought-in-january-or-february-easy).

</details>

**G1459. (Easy). For each name, show how many purchase rows it has in jan and feb together, in name order.**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: `UNION ALL` in a derived table, then GROUP BY.

Trap: UNION where every row counts.

Full problem: [9.2 Purchase rows per customer across both months](../backend/sql-problem-bank/09-set-operations.md#problem-92-purchase-rows-per-customer-across-both-months-easy).

</details>

**G1460. (Medium). List each (name, city) pair that appears in both jan and feb, once, ordered by name then city (NULL city first).**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: `INTERSECT`: duplicates removed, and NULLs compare as equal for this purpose.

Trap: Rewriting INTERSECT as a join and losing NULL rows.

Full problem: [9.3 Same customer and city in both months](../backend/sql-problem-bank/09-set-operations.md#problem-93-same-customer-and-city-in-both-months-medium).

</details>

**G1461. (Medium). How many distinct (name, city) pairs appear across jan and feb together? A NULL city is a valid pair value. Return one column, pairs.**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: `SELECT COUNT(*) FROM (... UNION ...) t`.

Trap: `COUNT(DISTINCT a || b)` with nullable columns.

Full problem: [9.4 How many distinct (name, city) pairs exist overall](../backend/sql-problem-bank/09-set-operations.md#problem-94-how-many-distinct-name-city-pairs-exist-overall-medium).

</details>

**G1462. (Medium). List each (name, city) pair that appears in jan but not in feb, once, ordered by name then city.**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: `EXCEPT`, which removes duplicates and handles NULLs.

Trap: Swapping the order of the operands.

Full problem: [9.5 January pairs missing in February](../backend/sql-problem-bank/09-set-operations.md#problem-95-january-pairs-missing-in-february-medium).

</details>

**G1463. (Medium). List (side, name, city) for pairs that appear in only one month, where side is 'jan only' or 'feb only'. Order by side, name, city.**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: two labelled EXCEPT results joined with UNION ALL; brackets (derived tables) keep the order of operations clear.

Trap: Relying on precedence without brackets (SQLite reads left to right; the standard binds INTERSECT tighter; EXCEPT and UNION are equal and left to right everywhere, and left to right here is wrong).

Full problem: [9.6 Pairs in exactly one of the two months](../backend/sql-problem-bank/09-set-operations.md#problem-96-pairs-in-exactly-one-of-the-two-months-medium).

</details>

**G1464. (Hard). Show every (name, city) whose number of rows differs between jan and feb, with jan_n and feb_n. Order by name, city. Equal counts are not shown.**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: UNION ALL with a source column, GROUP BY all compared columns, conditional counts, HAVING the counts differ.

Trap: Using EXCEPT for a reconciliation where duplicates matter.

Full problem: [9.7 Compare two tables row for row, counting duplicates](../backend/sql-problem-bank/09-set-operations.md#problem-97-compare-two-tables-row-for-row-counting-duplicates-hard).

</details>

**G1465. (Hard). For each (name, city) in both tables, show how many times it is common: the smaller of its row counts in jan and feb, as times. Order by name, city.**  
`Backend SQL bank · SQL pattern 9` · session 33
<details><summary>Answer</summary>

Approach: two grouped CTEs, a NULL-safe inner join, and a portable minimum.

Trap: Joining raw rows (3 x 2 = 6 matches) instead of counts.

Full problem: [9.8 INTERSECT ALL without INTERSECT ALL](../backend/sql-problem-bank/09-set-operations.md#problem-98-intersect-all-without-intersect-all-hard).

</details>


### Pattern 10: Gaps and islands

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 34_

**G1466. (Easy). Invoice numbers should be continuous. Show each missing range as gap_start and gap_end (inclusive), in order.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: one window: each row knows the next number; keep rows with a jump.

Trap: Off-by-one in the bounds.

Full problem: [10.1 Missing invoice numbers as ranges](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-101-missing-invoice-numbers-as-ranges-easy).

</details>

**G1467. (Medium). Show each run of consecutive invoice numbers as run_start, run_end and size, in order.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: the difference trick: one window, then GROUP BY the difference.

Trap: Using ROW_NUMBER over duplicates (the difference shifts).

Full problem: [10.2 Runs of consecutive invoice numbers](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-102-runs-of-consecutive-invoice-numbers-medium).

</details>

**G1468. (Medium). For each user, show every streak of consecutive login days: user_id, first_day, last_day and days. Several logins on one day count once. Order by user_id, first_day.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: distinct days, then the difference trick per user, then GROUP BY user and difference.

Trap: Skipping DISTINCT.

Full problem: [10.3 Login streaks per user](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-103-login-streaks-per-user-medium).

</details>

**G1469. (Medium). Show each block of adjacent free seats: block_start, block_end and size, ordered by block_start.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: filter, then the islands trick. Numbering before filtering gives one big block, because all seats are consecutive.

Trap: Numbering before filtering.

Full problem: [10.4 Blocks of free seats](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-104-blocks-of-free-seats-medium).

</details>

**G1470. (Medium). List user_id of users who logged in on at least 3 consecutive days, in order.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: `LAG(..., 2)` over distinct days; no grouping needed.

Trap: Counting logins instead of days.

Full problem: [10.5 Users with at least 3 consecutive login days](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-105-users-with-at-least-3-consecutive-login-days-medium).

</details>

**G1471. (Hard). The log has one row per checked day; some days were not checked (skipped day numbers do not break a run). Show each run of consecutive log rows with the same status: status, from_day, to_day, ordered by from_day.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: the two-row-number trick; group by status too, because different statuses can share a difference.

Trap: Grouping by grp without status.

Full problem: [10.6 Runs of the same status](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-106-runs-of-the-same-status-hard).

</details>

**G1472. (Hard). Merge meetings that overlap or touch (a meeting starting exactly when another ends is merged) into busy blocks: block_start and block_end, in order.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: a running MAX of end_min over earlier rows, a 0/1 flag, a running SUM as the block id, and MIN/MAX per block.

Trap: Comparing only with the previous row's end.

Full problem: [10.7 Merge overlapping meetings into busy blocks](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-107-merge-overlapping-meetings-into-busy-blocks-hard).

</details>

**G1473. (Hard). A new session starts when a user's click comes more than 30 minutes after their previous click (exactly 30 is the same session). Show user_id, session_no (1, 2, ... per user), first_min, last_min and events. Order by user_id, session_no.**  
`Backend SQL bank · SQL pattern 10` · session 34
<details><summary>Answer</summary>

Approach: LAG for the gap, CASE for the flag, running SUM for the number, GROUP BY to summarise.

Trap: Missing partition in either window.

Full problem: [10.8 Split clicks into sessions (30-minute gap)](../backend/sql-problem-bank/10-gaps-and-islands.md#problem-108-split-clicks-into-sessions-30-minute-gap-hard).

</details>


### Pattern 11: Data modification and upserts

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 34_

**G1474. (Easy). Increase the price by 5 for every product with fewer than 5 units in stock. Then show all products by id.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: one set-based UPDATE; run the WHERE as a SELECT first to see which rows it touches.

Trap: Running UPDATE without WHERE.

Full problem: [11.1 Raise the price of low-stock products](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-111-raise-the-price-of-low-stock-products-easy).

</details>

**G1475. (Easy). Delete every product that has no sale. Then show the remaining products by id. One sale has a NULL product_id.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: a correlated NOT EXISTS inside the DELETE; the outer table is referred to by its name.

Trap: NOT IN over a nullable column.

Full problem: [11.2 Delete products that never sold](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-112-delete-products-that-never-sold-easy).

</details>

**G1476. (Medium). Insert every feed item whose sku is not yet in products, with stock = qty and version = 1 (let the id be assigned). Existing skus are left alone. Then show sku, name, price, stock and version of all products by sku.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: one INSERT ... SELECT with NOT EXISTS on the business key; the unique constraint on sku is the safety net.

Trap: Inserting without the anti-join and hitting the unique constraint.

Full problem: [11.3 Add only the new items from a supplier feed](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-113-add-only-the-new-items-from-a-supplier-feed-medium).

</details>

**G1477. (Medium). Apply the whole feed: new skus are inserted (stock = qty, version 1); for existing skus set price to the feed price, add qty to stock and add 1 to version (keep the old name). Then show sku, name, price, stock and version by sku.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: one upsert statement. SQLite needs `WHERE true` after `INSERT ... SELECT` so the parser does not read `ON` as a join condition.

Trap: Confusing `excluded.x` (incoming) with `products.x` (current).

Full problem: [11.4 Upsert the supplier feed](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-114-upsert-the-supplier-feed-medium).

</details>

**G1478. (Medium). Subtract from each product's stock the total qty of its sales (products without sales keep their stock). Then show all products by id.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: a correlated scalar subquery in SET, protected by COALESCE (or `UPDATE ... FROM` a grouped derived table).

Trap: Forgetting that a scalar subquery over no rows is NULL.

Full problem: [11.5 Reduce stock by everything sold (correlated UPDATE)](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-115-reduce-stock-by-everything-sold-correlated-update-medium).

</details>

**G1479. (Hard). Emails that differ only in letter case are the same person. Delete duplicates, keeping the row with the smallest id for each email. Then show the remaining contacts by id.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: keep-list via GROUP BY and MIN; delete everything not on it. Equivalent: delete rows for which a smaller id with the same key exists.

Trap: Comparing emails case-sensitively.

Full problem: [11.6 Remove duplicate contacts, keep the oldest](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-116-remove-duplicate-contacts-keep-the-oldest-hard).

</details>

**G1480. (Hard). Move 300 from account 1 to account 2, but only if account 1 has at least 300 and both accounts exist; otherwise change nothing. Then show all accounts by id.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: a single UPDATE: CASE for the per-row change, and a WHERE that requires the guard. All subqueries see the table as it was before the statement started.

Trap: Two separate UPDATEs outside a transaction.

Full problem: [11.7 Transfer 300 only if the money is there](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-117-transfer-300-only-if-the-money-is-there-hard).

</details>

**G1481. (Hard). Each row in changes says "set new_price for sku, but only if its version is still expected_version". Apply the edits whose version matches (and add 1 to their version); stale edits change nothing. Then show sku, price and version of all products by sku.**  
`Backend SQL bank · SQL pattern 11` · session 34
<details><summary>Answer</summary>

Approach: one UPDATE: WHERE EXISTS with the version check, SET from the matching change, version + 1.

Trap: Updating without the version condition (lost update).

Full problem: [11.8 Apply edits only if nobody changed the row first (optimistic locking)](../backend/sql-problem-bank/11-data-modification-and-upserts.md#problem-118-apply-edits-only-if-nobody-changed-the-row-first-optimistic-locking-hard).

</details>


### Pattern 12: Query performance: plans, indexes and rewrites

_Source: [backend/sql-problem-bank/flashcards.md](../backend/sql-problem-bank/flashcards.md), session 34_

**G1482. (Easy). The query `SELECT id, amount FROM orders WHERE customer_id = 3 ORDER BY id` scans the whole table. Add the index that turns the scan into an index search, run the query, and show the plan.**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: a single-column index on customer_id. The rows come out of the index already in id order (each index entry carries the rowid), so no extra sort is needed.

Trap: Indexing every column "just in case".

Full problem: [12.1 Make "orders of one customer" use an index](../backend/sql-problem-bank/12-query-performance.md#problem-121-make-orders-of-one-customer-use-an-index-easy).

</details>

**G1483. (Medium). There is an index on created. The slow query is `WHERE substr(created, 1, 7) = '2026-03'`. Rewrite it so the index is used, returning id, created and amount of March 2026 orders ordered by created, id.**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: a half-open range on the raw column; the plan shows `SEARCH ... (created>? AND created<?)` and the rows come out in index order.

Trap: `YEAR(created) = 2026` style filters (MySQL) or `TRUNC(created) = ...` (Oracle) on indexed columns.

Full problem: [12.2 Rewrite a month filter so the index can be used (sargable)](../backend/sql-problem-bank/12-query-performance.md#problem-122-rewrite-a-month-filter-so-the-index-can-be-used-sargable-medium).

</details>

**G1484. (Medium). Make this fast with one index, with no full scan and no extra sort: paid orders created on or after 2026-03-01, newest last (id and created, ordered by created).**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: a composite index (status, created): jump to status = paid, read created from the start date onwards, already in order. It also covers the query (id is the rowid).

Trap: Range column first, equality second.

Full problem: [12.3 Pick the column order of a composite index](../backend/sql-problem-bank/12-query-performance.md#problem-123-pick-the-column-order-of-a-composite-index-medium).

</details>

**G1485. (Medium). Make the per-customer total report (customer_id, SUM(amount), grouped and ordered by customer_id) read only an index, with no temporary sort for the grouping.**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: index (customer_id, amount): already grouped by customer, and amount is in the index.

Trap: Assuming any index on the group column avoids reading the table.

Full problem: [12.4 A covering index for a grouped report](../backend/sql-problem-bank/12-query-performance.md#problem-124-a-covering-index-for-a-grouped-report-medium).

</details>

**G1486. (Hard). Return id, customer_id and status of orders that belong to customer 3 or are refunded, by id, using indexes for both conditions. Order 7 matches both conditions.**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: two single-column indexes; the planner searches each and merges the row ids (SQLite MULTI-INDEX OR, PostgreSQL BitmapOr, MySQL index_merge, Oracle OR-expansion).

Trap: UNION ALL rewrite without removing the overlap.

Full problem: [12.5 OR across two columns: indexes, and the UNION ALL duplicate trap](../backend/sql-problem-bank/12-query-performance.md#problem-125-or-across-two-columns-indexes-and-the-union-all-duplicate-trap-hard).

</details>

**G1487. (Hard). Show every customer with their number of orders (0 for none), by id, without a correlated subquery in the plan.**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: a grouped derived table left-joined to customers. On SQLite the plan shows MATERIALIZE plus a join; PostgreSQL would typically pick a hash join. Measure both: with a good index and few outer rows the correlated form can be just as fast.

Trap: COUNT(*) after a left join.

Full problem: [12.6 Replace a per-row subquery with one grouped join](../backend/sql-problem-bank/12-query-performance.md#problem-126-replace-a-per-row-subquery-with-one-grouped-join-hard).

</details>

**G1488. (Hard). Show the next page of paid orders after the last one the user saw (id 5): id and amount, 3 rows, by id. Use the index on status so the database jumps straight to the page.**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: keyset (seek) paging: `id > last_seen` with the same ORDER BY; the index on status (which carries the rowid) gives an exact starting point.

Trap: `>=` instead of `>`.

Full problem: [12.7 Keyset pagination instead of OFFSET](../backend/sql-problem-bank/12-query-performance.md#problem-127-keyset-pagination-instead-of-offset-hard).

</details>

**G1489. (Hard). List id and name of customers without any order, by id, so that each customer costs one index probe. orders.customer_id contains NULLs (guest orders).**  
`Backend SQL bank · SQL pattern 12` · session 34
<details><summary>Answer</summary>

Approach: NOT EXISTS plus an index on the foreign key column. The probe only needs the index (the rowid is in it), so SQLite reports a covering index.

Trap: NOT IN on a nullable column.

Full problem: [12.8 Fast and correct "customers with no orders"](../backend/sql-problem-bank/12-query-performance.md#problem-128-fast-and-correct-customers-with-no-orders-hard).

</details>


## Step 3: System design (299 cards)
> **In one line:** every System design card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### System Design Day 1: Interview approach and estimation

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 35_

**G1490. What are the seven steps of a system design interview, with rough minutes out of 45?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Requirements (5) → estimation (5) → API (3–5) → data model (3–5) → high-level design (10) → deep dives (10–15) → wrap-up: bottlenecks, failures, next steps (3–5).

</details>

**G1491. Functional vs non-functional requirements?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Functional = what users can do (verbs: post, follow, search). Non-functional = how well the system behaves (adjectives: fast, available, durable, consistent, scalable, cheap).

</details>

**G1492. How do you get average and peak QPS from DAU?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

DAU × actions per user per day ÷ 86,400 (≈ 100,000) = average; × a peak factor (2–3× normally, much more for events) = peak. Reads and writes separately.

</details>

**G1493. 1 million requests a day is about how many per second?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

About 12 per second (11.6). 1 billion a day ≈ 11,600 per second.

</details>

**G1494. Storage formula?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Items per day × bytes per item × days kept × copies. Metadata (rows) and blobs (photos, video) separately: database vs object storage.

</details>

**G1495. Server count formula?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

ceil(peak QPS ÷ (assumed capacity per server × target utilisation, e.g. 0.7)), then + at least one spare (N+1). Say the capacity is an assumption or comes from a load test.

</details>

**G1496. How do you size a cache quickly?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

80/20 rule: about 20% of a day's reads × entry size (an upper bound), then divide by usable memory per cache node.

</details>

**G1497. Name four latency numbers and what each justifies.**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Memory ~100 ns (in-process caching); datacenter round trip ~0.5 ms (a Redis call is cheap vs a disk read); disk seek ~10 ms (avoid random disk reads; sequential writes); cross-ocean round trip ~150 ms (CDNs, regions).

</details>

**G1498. Bytes vs bits in bandwidth?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Network links are in bits per second: multiply bytes by 8. 1 GB/s ≈ 8 Gbps.

</details>

**G1499. How accurate should an estimate be?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Within about ×10; design decisions change at orders of magnitude. Round numbers, units on everything, no false precision.

</details>

**G1500. An estimate multiplies three guesses that are each ×4 uncertain. What's the range, and what do you do?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Up to ×64. Ask first about the factor with the widest range (often DAU); use the geometric middle √(low × high).

</details>

**G1501. How do you say a trade-off well?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

"We chose X; we gain Y; we pay Z" (and how you limit Z).

</details>

**G1502. What do you put in the wrap-up?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Bottlenecks (hot shard, celebrity user, single primary), failure modes and their handling, and next steps (monitoring, multi-region, cost).

</details>

**G1503. Why does surviving a zone outage with 3 zones cost about 50% extra servers but 2 zones about 100%?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Losing one of Z zones leaves Z − 1, which must still hold the base fleet: per zone = ceil(base ÷ (Z − 1)), total = per zone × Z ≈ base × Z ÷ (Z − 1).

</details>

**G1504. Where do photos and videos go, and what does the database keep?**  
`System design · Day 1` · session 35
<details><summary>Answer</summary>

Object storage (S3-like) served through a CDN; the database keeps metadata and the object key or URL.

</details>


### System Design Day 2: Scalability basics

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 35_

**G1505. Vertical vs horizontal scaling: one advantage and one limit of each?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

Vertical (bigger machine): no code change, but there's a biggest machine and it's a single point of failure. Horizontal (more machines + LB): near-unlimited and fault-tolerant, but servers must be stateless and data must be shared or split.

</details>

**G1506. What does the Universal Scalability Law say?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

C(N) = N / (1 + α(N−1) + βN(N−1)). Contention α caps throughput at 1/α; coherency β makes it peak at √((1−α)/β) and then fall. Fix by removing sharing, not adding servers.

</details>

**G1507. Where can sessions live in a stateless design?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

A shared store (Redis), the database, or a signed client token (JWT/signed cookie). Sticky sessions are a stopgap.

</details>

**G1508. L4 vs L7 load balancer?**  
`System design · Day 2` · session 35 · also in: Cloud and DevOps · Day 3
<details><summary>Answer</summary>

L4 balances TCP connections by IP/port (fast, any protocol). L7 reads HTTP: path/host routing, TLS termination, retries, per-request balancing (needed for HTTP/2 and gRPC).

**Also answered in Cloud and DevOps · Day 3:**

L4 balances TCP/UDP connections by address and port; L7 understands HTTP, routes by path, host or header and usually terminates TLS.

</details>

**G1509. Why did round robin collapse in the simulation with one half-speed server?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

It kept sending 25% of traffic to a server that could handle only ~14%, so that server's queue grew without limit. Least connections and two choices saw the queue and sent less.

</details>

**G1510. How does nginx's smooth weighted round robin pick?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

Each round add every weight to its server's score, pick the highest (first on ties), subtract the total weight from the winner. Shares match weights and picks are spread out.

</details>

**G1511. Why does the power of two choices work so well?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

Comparing two random servers avoids the clumps of pure random: with 1,000 servers and 100,000 requests the busiest got 136 with one choice and 102 with two. It needs no global view.

</details>

**G1512. What are the AWS ALB health-check defaults?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

Interval 30 s, timeout 5 s, 2 consecutive failures → unhealthy, 5 consecutive successes → healthy. If all targets are unhealthy, it fails open.

</details>

**G1513. Liveness vs readiness?**  
`System design · Day 2` · session 35 · also in: System design · Day 9
<details><summary>Answer</summary>

Liveness: is the process alive (restart if not); no dependencies. Readiness: can it serve traffic now; must not fail every server when a shared dependency is slow.

**Also answered in System design · Day 9:**

Liveness: restart if stuck; never check dependencies. Readiness: remove from the load balancer when it can't serve (cold, disconnected, overloaded).

</details>

**G1514. What is draining (deregistration delay)?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

When removing a server, the LB stops new requests but lets in-flight ones finish (AWS default 300 s); the app shuts down gracefully.

</details>

**G1515. With `hash mod N`, how many keys move from N to N+1 servers?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

About N/(N+1) (80% for 4→5), versus the ideal 1/(N+1). Consistent hashing gets close to the ideal.

</details>

**G1516. Why does autoscaling still need headroom?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

Scalers react after the metric rises and new servers need minutes to warm up, so the spike hits the existing fleet first. Use minimums, scheduled scaling and load shedding.

</details>

**G1517. What is the scale cube?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

X: clone behind an LB; Y: split by function (services); Z: split by data (shards).

</details>

**G1518. How do you make the load balancer not a single point of failure?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

An active-standby pair sharing a virtual IP, several active LBs behind DNS, or a managed cloud LB.

</details>

**G1519. Worst-case time to remove a dead server with interval I, timeout T and DOWN failures?**  
`System design · Day 2` · session 35
<details><summary>Answer</summary>

About I + (DOWN − 1) × I + T: e.g. 30 + 30 + 5 = 65 s with ALB defaults. Passive checks and retries cover the gap.

</details>


### System Design Day 3: Caching

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 35_

**G1520. Cache-aside read and write, in two lines?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Read: cache → on a miss read the DB and set the key with a TTL. Write: update the DB, then delete the key (don't update it).

</details>

**G1521. Write-through vs write-around vs write-back?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Write-through: cache and DB together (fresh, slower writes). Write-around: DB only, cache fills on the next read (no pollution, miss after write). Write-back: cache now, DB later in batches (fast, coalesces writes, loses unflushed data if the cache dies).

</details>

**G1522. (Caching) What is the stale-set race in cache-aside, and how do leases fix it?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

A reader misses and reads the old value; a writer updates the DB and deletes the key; the reader then sets the old value. With leases, a miss gets a token, a delete invalidates it, and a set with an invalid token is ignored.

</details>

**G1523. How does an LRU cache achieve O(1) get and put?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

A hash map from key to node plus a doubly linked list in recency order: find via the map, move to front and evict from the tail in O(1). In Java: LinkedHashMap with accessOrder = true and removeEldestEntry.

</details>

**G1524. How does O(1) LFU work?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Count → ordered set of keys, plus the minimum count. A use moves a key to count + 1; evict the oldest key in the minimum count's set; a new key resets the minimum to 1.

</details>

**G1525. When does LRU lose to LFU, and when does LFU lose to LRU?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Scans flush LRU (one-off keys push hot ones out); shifting popularity hurts LFU (old keys keep high counts) unless counts decay. In the note's test, LFU fell to 1.1% after the shift.

</details>

**G1526. Redis's default eviction policy and how its LRU works?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

maxmemory-policy noeviction (writes fail when memory is full). Its LRU is approximate: it samples keys (maxmemory-samples 5) and evicts the oldest of the sample, with a candidate pool.

</details>

**G1527. How does the hit ratio change database load?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

DB load = traffic × (1 − hit ratio): 90% → 99% cuts it 10×. A cold cache sends 100% to the DB.

</details>

**G1528. Four ways to prevent a cache stampede?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Single flight (one rebuild per key, others wait), stale-while-revalidate (serve old value, refresh in background), probabilistic early refresh (XFetch), and TTL jitter against mass expiry.

</details>

**G1529. What's the XFetch rule?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Rebuild early if now − δ·β·ln(random) ≥ expiry (δ = rebuild time, β ≥ 1). With r requests per ms the refresh comes about δ·(ln(r·δ) + 0.58) before expiry on average.

</details>

**G1530. What is cache penetration, and the fixes?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Requests for keys that exist nowhere always miss and hit the DB. Negative caching with a short TTL, a Bloom filter of existing keys, input validation, rate limiting.

</details>

**G1531. How do you handle a hot key?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

A short-TTL in-process (L1) cache in each server, replicating the key across nodes with suffixes, or read replicas.

</details>

**G1532. Best way to invalidate static files on a CDN?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

Content-hashed file names (app.7d2e1.js) with long, immutable TTLs; short TTLs on the HTML that references them. Purges for things that must change at the same URL.

</details>

**G1533. Which Cache-Control for a personal page?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

private, no-store (never in shared caches). Public caching of personal pages leaks data between users.

</details>

**G1534. Why is max wait a bad metric for comparing single flight with no protection?**  
`System design · Day 3` · session 35
<details><summary>Answer</summary>

The first request to miss waits the full rebuild in both cases; compare total wait or rebuild count instead (Day 3 practice C4).

</details>


### System Design Day 4: Databases at scale

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 36_

**G1535. Replication vs sharding: what does each scale?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Replication (same data on many machines) gives availability and read capacity. Sharding (different data per machine) gives write capacity and storage. Big systems shard, then replicate each shard.

</details>

**G1536. Async vs semi-sync vs sync replication?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Async: ack at once; a failover loses writes the follower hadn't received. Semi-sync: ack after one follower has received and logged it; no confirmed loss, ~1 round trip. Sync: ack after the follower applies it; slowest and stalls if the follower is down.

</details>

**G1537. How many confirmed writes can async replication lose on failover?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

About write rate × lag: 8,000 writes/s × 200 ms = 1,600; at 5 s of lag, 40,000.

</details>

**G1538. A user edits her profile and sees the old one on refresh. Why and fix?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Her read went to a lagging replica. Read her own data from the leader for a window after her write (longer than the worst lag), or read from a replica only once it has replayed past her write.

</details>

**G1539. (Databases at scale) What are monotonic reads and how do you get them?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Time never goes backwards for a user (a comment doesn't appear then vanish). Pin each user to one replica, e.g. by hashing the user id.

</details>

**G1540. What are fencing tokens?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Each new leader gets a higher epoch number; storage remembers the highest seen and rejects writes with a lower one, so a paused old leader can't overwrite new data.

</details>

**G1541. Why don't read replicas scale writes?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Every replica must apply every write. In the Day 4 practice, each replica's 10,000 queries/s minus 2,000 applied writes leaves 8,000 for reads; at 7,000 writes and a 70% target, nothing is left.

</details>

**G1542. Range vs hash partitioning?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Range: ordered, cheap range scans, but sequential keys all hit the last shard. Hash: even spread, but range queries ask every shard.

</details>

**G1543. What makes a good shard key?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

High cardinality, even traffic (not just even data), present in the main queries so each hits one shard, and never changes.

</details>

**G1544. How do you handle one viral key that overloads its shard?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Cache it if it's read-hot; split it into sub-keys (key#0..key#15) if it's write-hot and gather on read. In the simulation, 30% traffic to one post made its shard 3.1× average; 16 sub-keys brought it to 1.6×.

</details>

**G1545. Why does scatter-gather get slow as shards grow?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

The query waits for the slowest shard: with a 1% slow chance per shard, 1 − 0.99^N queries are slow: about 10% at 10 shards and 63% at 100 (even the median is slow).

</details>

**G1546. Local vs global secondary index?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

Local: each shard indexes its own rows (one-shard writes, reads ask every shard). Global: the index is sharded by the indexed value (one-shard reads, writes touch two shards, usually async).

</details>

**G1547. How much moves when going from 4 to 5 servers with mod N vs consistent hashing?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

mod N about 80% (a key stays only if h mod 4 = h mod 5). A ring with virtual nodes moves about 20% (1/5), only to the new server.

</details>

**G1548. Why virtual nodes?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

One point per server leaves random, very uneven gaps (773 vs 69,622 keys in the demo). 100 points per server bring every server near the average and spread a new server's takeover across all old servers.

</details>

**G1549. Snowflake ID layout and limits?**  
`System design · Day 4` · session 36
<details><summary>Answer</summary>

41 bits of ms since a custom epoch (~69.7 years), 10 bits machine id (1,024), 12 bits sequence (4,096 per ms per machine). Wait for the next ms when the sequence runs out; refuse when the clock goes back.

</details>


### System Design Day 5: CAP, PACELC and consistency

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 36_

**G1550. State CAP correctly.**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

During a network partition, a replica that can't reach the others must either refuse (consistent) or answer from its own data (available). Partitions happen, so it's C or A during a partition, per operation. C means linearizable.

</details>

**G1551. What does PACELC add?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Else (no partition), choose Latency or Consistency on every request. Cassandra/Dynamo default PA/EL; Bigtable/HBase, VoltDB, single-leader SQL are PC/EC; MongoDB is described as PA/EC; PNUTS PC/EL.

</details>

**G1552. Name the consistency ladder, strongest first.**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Linearizable > sequential > causal > session guarantees (read-your-writes, monotonic reads) > eventual.

</details>

**G1553. What makes a history linearizable?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Some order of all operations, each placed at one instant inside its interval, respects real time and makes every read return the latest write. Once anyone has seen the new value, no later read may see the old one.

</details>

**G1554. (CAP, PACELC and consistency) What does R + W > N guarantee, and what doesn't it?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Read and write sets overlap, so a read reaches a replica with the latest acknowledged write (0 stale reads in the simulation). It doesn't give linearizability alone, prevent concurrent-write conflicts, or survive sloppy quorums.

</details>

**G1555. What does a write wait for with W acknowledgements?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

The W-th fastest replica: with replies at 2, 5, 9, 40, 120 ms, W=1 waits 2 ms, W=3 9 ms, W=5 120 ms (and fails if any is down).

</details>

**G1556. Why is last-write-wins risky?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

It silently drops concurrent writes, and with clock skew a write that really happened later can lose (a 50 ms fast clock dropped an update made 20 ms later).

</details>

**G1557. How do version vectors decide ordered vs concurrent?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Compare entry by entry (missing = 0): all of A ≤ B → A before B; some bigger on each side → concurrent (keep both or merge). Merge = entry-wise max, then the merging replica increments its own entry.

</details>

**G1558. (CAP, PACELC and consistency) What is a G-Counter, and why does it converge?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

One count per replica; a replica bumps only its own; merge = entry-wise max; value = sum. Merge is commutative, associative and idempotent, so any gossip order (even repeats) gives the same total. PN-Counter = two G-Counters (P − N).

</details>

**G1559. Why 3 or 5 consensus nodes, never 4?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

2f + 1 nodes tolerate f failures. 4 nodes still tolerate 1 (majority 3) but have more machines to fail: 99.94% vs 99.97% at 99% per node.

</details>

**G1560. Causal consistency in one example?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Everyone sees "Lost my dog" before "Found him!"; unrelated posts may appear in different orders. Writes carry their dependencies; replicas hold a write until its dependencies arrive.

</details>

**G1561. ACID C vs CAP C vs isolation?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

ACID C: invariants hold. CAP C: replicas behave like one up-to-date copy. Isolation: how concurrent transactions interfere. Strict serializability combines serializable transactions with real-time order.

</details>

**G1562. How do you make strong cross-region consistency affordable?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Pay the majority round trip once per user action: batch writes into one transaction (20 sequential 72 ms writes = 1.44 s; one transaction ≈ 72 ms).

</details>

**G1563. Is DynamoDB strongly consistent?**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Reads are eventually consistent by default; ConsistentRead=true on a table or local secondary index gives the latest data (twice the read cost); GSI and stream reads are always eventual.

</details>

**G1564. Pick consistency per feature for e-commerce.**  
`System design · Day 5` · session 36
<details><summary>Answer</summary>

Strong: payments, orders, stock reservation, unique usernames. Read-your-writes: own profile and cart. Causal: comments. Eventual: views, likes, reviews, recommendations.

</details>


### System Design Day 6: Message queues and event-driven design

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 36_

**G1565. (Message queues and event-driven design) What does a queue buy you, and what does it cost?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Decoupling, buffering spikes into a backlog instead of errors (30,000 rejections became a 15 s backlog), retries and fan-out. Costs: delay, duplicates, ordering questions, one more system.

</details>

**G1566. Queue vs log?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Queue (SQS, RabbitMQ): each message goes to one consumer and is deleted on ack; retries/DLQ built in. Log (Kafka): ordered per partition, retained (default 7 days), each consumer group reads everything and can replay.

</details>

**G1567. How does Kafka order messages?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Only within a partition. Same key → same partition (hash of key mod partitions), so one entity's events stay in order; no order across partitions.

</details>

**G1568. Why doesn't adding consumers always help?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

In a group, each partition is read by one consumer; consumers beyond the partition count sit idle. Parallelism = partitions.

</details>

**G1569. Commit before vs after processing?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Before = at-most-once (a crash skips the uncommitted batch). After = at-least-once (a crash replays everything since the last commit: committing every 3 gave 2 duplicates).

</details>

**G1570. What is "exactly-once" in practice?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Effectively once: at-least-once delivery plus idempotent processing, or Kafka transactions for read-process-write inside Kafka. External side effects still need idempotency keys.

</details>

**G1571. How do you make a consumer idempotent?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Insert the message id into a processed table (primary key) in the same transaction as the effect; skip if it exists. Or upserts / conditional writes; idempotency keys on external calls.

</details>

**G1572. What does Kafka's idempotent producer do?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Producer id + per-partition sequence numbers; the broker drops a retried send it has already appended. On by default (needs acks=all, also the default).

</details>

**G1573. Durable Kafka settings?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Replication factor 3, min.insync.replicas=2, acks=all: a write survives one broker failure.

</details>

**G1574. What problem does the outbox pattern solve?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Dual writes: "DB then publish" loses events on a crash, "publish then DB" invents phantoms. Write the row and an outbox event in one transaction; a relay publishes then marks; crashes cause duplicates only.

</details>

**G1575. How should retries work?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Bounded attempts with exponential backoff (base × 2^(r−1), capped) plus jitter, then a DLQ with alerts and replay. Never retry a poison message forever on an ordered partition (it blocks everything behind it).

</details>

**G1576. How long does a backlog take to clear?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Backlog ÷ (consume − produce). 30M messages with 10,000/s spare = 50 min; 20,000/s spare = 25 min. Keep headroom and retention > worst lag.

</details>

**G1577. SQS facts worth knowing?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Standard = at-least-once, best-effort order; FIFO = strict per message group, 300 API calls/s per action (3,000 msg/s batched) without high-throughput mode; visibility timeout default 30 s (max 12 h); retention 4 days default (max 14); 1 MiB messages.

</details>

**G1578. Event notification vs state transfer vs event sourcing vs CQRS?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Notification: "X changed" (consumers call back). State transfer: the event carries the data. Event sourcing: events are the source of truth; state = replay (+ snapshots). CQRS: separate write model and read views.

</details>

**G1579. What is a saga?**  
`System design · Day 6` · session 36
<details><summary>Answer</summary>

Local transactions per service with compensations on failure, run in reverse (payment fails → release stock → cancel order). Orchestrated or choreographed; every step idempotent.

</details>


### System Design Day 7: Rate limiting

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 37_

**G1580. Why rate limit?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

So one client, bug or attacker can't use up capacity everyone else needs; also to protect fragile dependencies, control cost and stop brute force.

</details>

**G1581. Where do you limit, and by what key?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

At several layers: edge (IP), gateway (API key or user), service (per endpoint), dependency (outbound). Key by IP before login, by user or API key after, plus a global cap per endpoint.

</details>

**G1582. (Rate limiting) Fixed window: how does it work, and what's its flaw?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

One counter per calendar window, reset at the boundary. Tiny and simple, but a client can send the limit at the end of one window and again at the start of the next: 2× the limit in a short span (10 in one second at a limit of 5 per second).

</details>

**G1583. Sliding window log?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Store the time of every allowed request; drop entries older than the window; allow if fewer than the limit remain. Exact, but memory grows with the limit (10M clients × 1,000 entries × 50 B ≈ 500 GB).

</details>

**G1584. Sliding window counter?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Two counts per client: estimate = previous × (share of previous window still inside) + current. Cloudflare's example: 42 × 0.75 + 18 = 49.5. Nearly exact (0.003% wrong decisions in their test), but fooled by bursts at the end of a window.

</details>

**G1585. Token bucket?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Up to B tokens, refilled at R per second; each request spends a token (or its cost). Bursts up to B, averages R. Worst minute at 1,000/min with B = 100: 1,100. Used by AWS API Gateway and most cloud APIs.

</details>

**G1586. Leaky bucket as a meter vs as a queue?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Meter: rejects requests that would overflow (same as a token bucket). Queue (nginx limit_req): delays requests so they leave at a fixed rate, rejecting only when the queue is full; `nodelay` serves accepted ones at once.

</details>

**G1587. Why must a shared counter be updated atomically?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Read-then-write from two servers lets both see room and both allow: 16 of 16 allowed with GET then SET vs exactly 10 with atomic INCR. Use INCR or a Lua script in Redis.

</details>

**G1588. Why not just split the limit across servers?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Traffic isn't even: with a 10 limit split over servers, the busy one rejects while others sit idle (local limits allowed only 6). Use a shared store, or local limits plus periodic sync.

</details>

**G1589. What should a rate-limited response look like?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

429 Too Many Requests with Retry-After, plus limit/remaining/reset headers. Don't cache 429s.

</details>

**G1590. Why jitter on retries?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Without it rejected clients return at the same instant: peak 1,000 retries in one slot vs 107 with full jitter.

</details>

**G1591. Fail open or fail closed?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

If the limiter store is down: most APIs fail open with a local fallback limit (availability first); security limits (login, OTP, payments) fail closed.

</details>

**G1592. Why isn't a rate limit enough?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

In flight = rate × latency. At 2,000/s, 50 ms latency means 100 in flight; 3 s means 6,000. Cap concurrency directly and shed load quickly.

</details>

**G1593. Quotas, cost-based limits, load shedding?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Quotas cap long periods (per day or month); cost-based limits charge expensive calls more tokens (search 5, read 1); load shedding drops the least important traffic first under overload.

</details>

**G1594. How do you protect a provider that allows 100 SMS per second?**  
`System design · Day 7` · session 37
<details><summary>Answer</summary>

Queue every message, send through one shared token bucket at 90/s, keep OTPs in a priority queue with reserved capacity, and slow down on 429s.

</details>


### System Design Day 8: API design, gateways and auth

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 37_

**G1595. Which HTTP methods are idempotent?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

GET, HEAD, OPTIONS (safe), PUT and DELETE (RFC 9110). POST isn't; PATCH isn't guaranteed.

</details>

**G1596. Offset vs cursor pagination?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Offset is simple but slow when deep (page 100,000 of 20 walks 2,000,000 rows) and shows duplicates when items arrive (8 and 7 twice). A cursor on a unique ordered key like (created_at, id) is stable and fast at any depth.

</details>

**G1597. Which API changes are safe?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Additive ones: new optional fields, parameters with defaults, new endpoints. Unsafe: removing/renaming fields, changing types or meaning, making fields required; new enum values are risky.

</details>

**G1598. REST vs gRPC vs GraphQL?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

REST for public/browser APIs and caching; gRPC (protobuf over HTTP/2) for internal low-latency calls (32 bytes of JSON became 10); GraphQL for varied clients needing different shapes, with N+1 and cost limits to manage.

</details>

**G1599. Why is protobuf small?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Field numbers instead of names, and varints (7 bits per byte): 150 is 96 01. Field numbers must never be reused.

</details>

**G1600. What is the N+1 problem?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

One query for a list, then one per item: 11 queries for 10 posts. Batch with a DataLoader or a join: 2 queries.

</details>

**G1601. What does an API gateway do?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

TLS, request ids, authentication, rate limiting, routing (longest prefix, whole path segments), timeouts, logs, metrics and traces. It should stay thin, with no business logic.

</details>

**G1602. Sessions vs JWTs?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Sessions: a random id plus a server store, instant revocation, one lookup (10M ≈ 2 GB). JWTs: verified locally, hard to revoke, bigger headers. The usual answer is short access JWTs plus rotating refresh tokens.

</details>

**G1603. How do you validate a JWT?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Pin the algorithm, verify the signature in constant time, then check exp (small leeway), iss and aud. Never trust the token's alg header; the payload is readable, so keep secrets out of it.

</details>

**G1604. HS256 vs RS256/ES256?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

HS256: every verifier holds the shared secret and could mint tokens. RS256/ES256: only the issuer has the private key; services verify with public keys from JWKS, rotated by kid.

</details>

**G1605. What does PKCE protect?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

A stolen authorization code: the app sends sha256(verifier) at login and must present the verifier to redeem the code. RFC 9700 says don't use the implicit flow, and never the password grant.

</details>

**G1606. How does refresh token rotation catch theft?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Each refresh spends the token and issues a new one; a spent token reappearing means two holders, so the server revokes the whole family (with a few seconds of grace for racing tabs).

</details>

**G1607. What is BOLA/IDOR?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Changing an object id to get someone else's data; it is OWASP's API1:2023. Check owner and tenant on every data access, ideally in the query, and return 404.

</details>

**G1608. How do services authenticate each other?**  
`System design · Day 8` · session 37
<details><summary>Answer</summary>

Mutual TLS (often via a service mesh) or client-credentials tokens, plus an allow-list of which service may call which.

</details>


### System Design Day 9: Observability and reliability

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 37_

**G1609. Metrics vs logs vs traces?**  
`System design · Day 9` · session 37 · also in: Cloud and DevOps · Day 12
<details><summary>Answer</summary>

Metrics: cheap numbers over time for dashboards and alerts (that). Traces: one request's spans across services (where). Logs: detailed structured events (why). Link them with trace and request ids.

**Also answered in Cloud and DevOps · Day 12:**

Metrics: cheap numbers over time for alerts and trends; logs: detailed events; traces: one request's path and timing across services.

</details>

**G1610. Why percentiles instead of the mean?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

Latency is skewed: the mean was 60 ms while p99 was 1,050 ms and 20 in 1,000 users waited about a second. Merge histograms; never average percentiles.

</details>

**G1611. What does fan-out do to tail latency?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

The request waits for the slowest server: 1 − (1 − p)^N. 1-in-100 slow at 100 servers → 63% slow; 1-in-10,000 at 2,000 servers → 18%.

</details>

**G1612. How do you find where a request's time went?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

A distributed trace: spans with parent ids, propagated via traceparent. Walk the critical path backwards (promo was 330 of 480 ms); parallel work that finished early doesn't matter.

</details>

**G1613. SLI vs SLO vs SLA?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

SLI = good ÷ total events measured near users; SLO = internal target (99.9% over 30 days); SLA = contract with penalties, looser than the SLO.

</details>

**G1614. What do common SLOs allow?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

Per 30 days: 99% 7.2 h, 99.9% 43.2 min, 99.95% 21.6 min, 99.99% 4.32 min, 99.999% 26 s. Dependencies multiply: ten at 99.9% in series give 99.0%.

</details>

**G1615. How should you alert on an SLO?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

Burn rates: page at 14.4× over 1 h confirmed by 5 m (2% of budget), 6× over 6 h confirmed by 30 m (5%), ticket at 1× over 3 d (10%). The naive 0.1%/5 m rule fired on 5,758 of 5,760 minutes in a slow leak.

</details>

**G1616. How do you set timeouts?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

From measured latency (just above p99.9), short connect timeouts, a propagated deadline, and outer timeouts longer than inner timeout × retries.

</details>

**G1617. Why are retries dangerous, and what's the fix?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

They multiply per layer: 3 attempts × 3 layers = 27× load, and 54 s worst waits. Retry at one layer with backoff, jitter and a ~10% retry budget (1.33×), only for idempotent calls and retryable errors.

</details>

**G1618. How does a circuit breaker work?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

Closed: count failures in a window; at the threshold → open: fail fast with a fallback; after a wait → half-open: a few trials; success closes, failure re-opens. In the demo only 6 of 14 outage calls hit the dependency.

</details>

**G1619. What is a bulkhead?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

Separate pools per dependency or priority. A hung recommendations service made a shared pool reject 21 of 40 payments; with 10 + 10 pools, none were rejected. Size = rps × timeout.

</details>

**G1620. What are hedged requests?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

After about p95, send a copy to another replica, take the first answer and cancel the other. 2% extra load cut p99.9 from 1,000 to 40 ms (the paper: 1,800 → 74 ms). Idempotent reads only; not during overload.

</details>

**G1621. Graceful degradation and load shedding?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

Serve a reduced answer when parts fail (popular items instead of recommendations); under overload reject low-priority work early with 503 + Retry-After, keeping checkout and login.

</details>

**G1622. What makes a good postmortem?**  
`System design · Day 9` · session 37
<details><summary>Answer</summary>

Blameless; impact, timeline, root and contributing causes, what went well or badly, and owned, dated action items. During the incident, mitigate first (rollback, flag, failover).

</details>


### System Design Day 10: Design a URL shortener

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 38_

**G1623. What are the key requirements of a URL shortener?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Shorten (optional alias and expiry), redirect, analytics, list/delete. Read-heavy (~100:1), redirects fast (p99 < 50 ms) and very available (99.99%), links durable, codes not guessable.

</details>

**G1624. (Design a URL shortener) What do the estimates look like at 100M links a month?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

~39 writes/s, ~3,900 redirects/s (×3 at peak), 6B links = 3 TB over 5 years, ~33 GB cache, 1 TB of click events a month.

</details>

**G1625. How long should codes be?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

7 base62 characters = 3.5 trillion codes (thousands of years at 100M/month); 6 characters = 56.8 billion (47 years).

</details>

**G1626. How does base62 work?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Repeated division by 62 using 0-9, a-z, A-Z: 11,157 → 2TX (2×62² + 55×62 + 59).

</details>

**G1627. How do you hand out unique ids without a bottleneck?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

A range allocator: each server atomically takes a block (1,000 ids) from a consistent counter and serves from memory; crashes only leave gaps.

</details>

**G1628. Why not use a truncated hash of the URL?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Collisions: about n²/2N, so ~142,000 at a billion links. You need insert-if-absent with salted retries, and identical URLs share a code.

</details>

**G1629. How do you stop codes from being guessable?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Scramble the counter with a reversible permutation (multiply by A coprime with 62⁷, mod 62⁷), or use random codes with an existence check; long random codes for private links.

</details>

**G1630. 301 or 302?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

302/307 for analytics and editable links; 301/308 are cached by browsers (RFC 9110: heuristically cacheable). With 301 only 3 of 15 clicks were counted and edits never arrived.

</details>

**G1631. How is the redirect path made fast?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

In-process cache + Redis (cache-aside, TTL) + read replicas; negative caching for unknown codes; hot keys absorbed locally. 5% of links cached served 59% of redirects in the demo.

</details>

**G1632. How are clicks counted?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Async events → Kafka → stream aggregation per code per window (batching cut writes to 21% here); HyperLogLog for unique visitors (12 KB, 0.81% error).

</details>

**G1633. How are custom aliases handled?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Conditional insert (insert-if-absent) in the same table as generated codes; 409 if taken; reserved words; a format that can't clash.

</details>

**G1634. How do expiry and deletion work?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Check expires_at on read (410 Gone), clean up in the background, never reuse codes.

</details>

**G1635. How do you prevent abuse?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

URL validation, safe-browsing checks at creation and periodically, creation rate limits, quick blocking with cache purge, preview pages, 404 rate limits against enumeration.

</details>

**G1636. What must survive failures?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Redirects: they need only a read of an immutable record, so serve from caches and replicas in every region; buffer analytics; servers keep id blocks if the allocator is down.

</details>

**G1637. How do you go multi-region?**  
`System design · Day 10` · session 38
<details><summary>Answer</summary>

Replicate immutable links asynchronously everywhere, give each region its own id ranges, route to the nearest healthy region, and fall back to the home region for brand-new links.

</details>


### System Design Day 11: Design a rate limiter service

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 38_

**G1638. What are the key requirements of a rate limiter service?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

Decide per request in about a millisecond, rules by any descriptor managed without deploys, several limits per request, millions of checks per second, accuracy within a few percent, and never take the APIs down (fail open with local fallbacks).

</details>

**G1639. (Design a rate limiter service) What do the estimates look like at 1 million requests per second with 2 limits each?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

2 million counter updates per second, about 40 Redis primaries at 50% load (2 with leases of 20); 20 million keys × 128 B ≈ 2.6 GB. Operations, not memory, are the cost.

</details>

**G1640. What is "two-stage" rate limiting?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

A local token bucket in each gateway absorbs big bursts for free, then a global service (Redis-backed) does the precise per-tenant limits. Envoy describes exactly this setup.

</details>

**G1641. Library, sidecar or central service?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

A library has no extra hop but must exist in every language; a sidecar/gateway filter is language-independent; a central service puts the logic in one place but adds ~0.3 ms and a critical dependency.

</details>

**G1642. Which rule applies when several match?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

The most specific one (most pinned descriptor values), ties broken by priority: a per-key override beats a plan rule, which beats the default.

</details>

**G1643. Why check all of a request's limits in one Redis script?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

It halves (or better) the round trips and makes the decision atomic, so no tokens leak when one limit rejects. In Redis Cluster the keys need a shared hash tag so they're in one slot.

</details>

**G1644. How do you handle one huge tenant whose key overloads a shard?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

Split its limit into sub-keys on different shards (5.42× → 1.47× the average shard load in the note), lease tokens to cut its calls, and let local limiters absorb its excess.

</details>

**G1645. (Design a rate limiter service) What is token leasing, and what does it cost?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

A gateway takes a batch of tokens and spends them locally, cutting central calls by the batch size; tokens stranded on quiet gateways mean busy ones get rejected (only 78 of 100 admitted with leases of 25).

</details>

**G1646. How do you make leasing fairer?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

Lease sizes proportional to each gateway's recent rate, short lease lifetimes (unused tokens expire or return), smaller leases as the budget runs low, and no leases for small tenants.

</details>

**G1647. How do you enforce one limit across several regions?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

Usually per region (cheap, documented). Otherwise demand-based shares rebalanced every second (short for one second after each shift), or a central count with seconds of lag for quotas.

</details>

**G1648. What should happen when Redis is down?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

After a 2–5 ms timeout, fall back to local limits (limit ÷ gateways); fail closed only for security limits such as logins; circuit breaker around Redis; alert on fallback mode.

</details>

**G1649. How do you launch a new limit safely?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

Shadow mode (evaluate and log would-be rejections without enforcing), review who would be hit, enforce for a small slice, then all; keep a kill switch and versioned, validated rule snapshots.

</details>

**G1650. What does a rate-limited client receive?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

429 with Retry-After, plus limit/remaining/reset headers; documented limits per plan; a usage dashboard.

</details>

**G1651. Why are per-tenant limits not enough?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

Many tenants within their limits can still overload the fleet together; add load shedders that reserve capacity for critical requests and drop low-priority traffic first, plus concurrency limits on expensive endpoints.

</details>

**G1652. How do quotas for billing differ from rate limits?**  
`System design · Day 11` · session 38
<details><summary>Answer</summary>

Rate limits can be approximate and live in Redis; billable quotas need an exact, durable count (a deduplicated usage pipeline), with the hard stop enforced from a cached quota state that lags by seconds.

</details>


### System Design Day 12: Design a chat app

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 38_

**G1653. What are the key requirements of a chat app?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

One-to-one and group messages, media, receipts, presence, typing, multi-device, offline delivery; under a second end to end, ordered per conversation, nothing lost or shown twice; end-to-end encryption.

</details>

**G1654. (Design a chat app) What do the estimates look like at 500 million daily users sending 40 messages each?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

20 billion messages a day (231,481/s average, 694,444/s peak), ~2 million deliveries/s, 150 million connections on ~300 gateways at 500,000 each, 6 TB/day if history is kept, 5 million heartbeats/s.

</details>

**G1655. Why persistent connections instead of polling?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

The server must push at any moment; polling wastes millions of empty requests and adds delay. Use WebSocket/MQTT/TCP with heartbeats only when idle.

</details>

**G1656. What does the session registry do?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

Maps each user to their devices' gateways (with a TTL refreshed by heartbeats) so the chat service can forward messages; stale entries just mean the message waits for sync.

</details>

**G1657. Why store before forwarding?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

So an acknowledged message is never lost: live forwarding is only a fast path; anything missed arrives through sync from the store.

</details>

**G1658. How do you order messages in a conversation?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

A per-conversation sequence number from one owner (consistent hashing or an atomic counter), in arrival order. Timestamps from different servers can be skewed (a 40 ms skew put a reply before its question).

</details>

**G1659. (Design a chat app) What are Snowflake ids, and what are they good for?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

41 bits of milliseconds, 10 bits of machine id, 12 bits of sequence: unique, roughly time-sorted ids without coordination (4,096 per ms per machine, ~69.7 years). Good for ids, not for strict ordering.

</details>

**G1660. How do you show each message exactly once?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

At-least-once delivery with retries plus deduplication: the server dedupes by (sender device, client message id); devices drop seqs they already have.

</details>

**G1661. What do ✓, ✓✓ and blue ticks mean?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

✓ stored by the server; ✓✓ delivered to every recipient (in a group: every member); blue = read by every recipient. The server keeps per-member maximum positions.

</details>

**G1662. How does multi-device sync work?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

Each device keeps a cursor per conversation; on reconnect it syncs everything after its cursors in pages; live pushes out of order are held until gaps fill.

</details>

**G1663. Fan-out on write or read for groups?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

Small groups: either. Big channels: one log per channel read with cursors (100,000 copies of a 300-byte message is 30 MB); live frames only to online members; pushes only for mentions.

</details>

**G1664. How do you partition message storage?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

By (conversation, time bucket), clustered by seq, in a wide-column store; choose bucket size per conversation; coalesce identical reads to survive announcement storms (Discord).

</details>

**G1665. How do you implement presence cheaply?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

Heartbeats with a timeout, stored in memory with TTLs; send changes only to subscribers looking at that user (23 million events/s broadcast vs ~463,000 with subscriptions).

</details>

**G1666. How does end-to-end encryption change the design?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

Server routes ciphertext; keys via prekeys (Signal protocol: X3DH + Double Ratchet); sender keys for groups; each device is encrypted for; pushes carry no plaintext; no server search.

</details>

**G1667. What happens when a gateway crashes?**  
`System design · Day 12` · session 38
<details><summary>Answer</summary>

Its devices reconnect elsewhere with jittered backoff and sync from cursors; registry entries expire; nothing is lost because messages were stored first.

</details>


### System Design Day 13: Design a news feed

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 39_

**G1668. What are the key requirements of a news feed?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Post, follow, latest-first and ranked home feeds with counts and recommendations; p99 under ~300 ms; a few seconds of staleness is fine; reads far outnumber writes.

</details>

**G1669. (Design a news feed) What do the estimates look like at 300 million daily users?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

34,722 feed reads/s (104,167 peak), 1,736 posts/s, 347,222 fan-out inserts/s at 200 followers, feed cache 300M × 800 × 20 B = 4.8 TB (14.4 TB with replicas).

</details>

**G1670. (Design a news feed) What is fan-out on write, and what does it cost?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Inserting each new post id into every follower's cached feed: reads become one lookup, but writes multiply by follower count (20 million for one celebrity post).

</details>

**G1671. (Design a news feed) What is fan-out on read, and what does it cost?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Building the feed at read time from every followee's timeline: no write amplification, but ~180 lookups per feed load (6 million/s in the note's model).

</details>

**G1672. What is the hybrid approach?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Push for ordinary authors, pull for authors with huge followings, merge at read time; skip inactive users. Celebrities were a third of pushed inserts in the model.

</details>

**G1673. Why can a celebrity's post take minutes to arrive?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

31 million inserts at 240,000/s spare capacity is over 2 minutes, and later posts queue behind it (Twitter: up to 5 minutes; replies before originals). Fix: pull, separate queues, active followers first.

</details>

**G1674. What does Twitter's home timeline cache store?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

A Redis list per user, capped at 800 entries of (post id, author id, 4 bytes of flags), replicated 3 times; fan-out pipelined 4,000 destinations at a time.

</details>

**G1675. How does a feed read work?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Cached ids + followed celebrities' recent posts + recommendations → k-way merge newest-first, dedupe, filter deleted/blocked/muted → rank → batched hydration → page with cursor.

</details>

**G1676. How does feed ranking work?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Candidate sourcing → light ranker → heavy model predicting engagement probabilities → weighted sum (Twitter April 2023: reply 13.5, report −369, negative feedback −74) → diversity and freshness rules.

</details>

**G1677. Why do negative weights matter in ranking?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Without them engagement-bait wins; in the note's example rage bait had the most replies and clicks but sank to −0.916 because of its 5% hide and 0.4% report predictions.

</details>

**G1678. How do you paginate a ranked feed?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Store the session's ranked ids (a snapshot) and page through it; offset paging over a re-ranked list repeated a whole page and lost a post. Latest-first feeds use a `before=<id>` cursor.

</details>

**G1679. How do you delete a post from every feed quickly?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Tombstone it in the post store and cache; feeds hold ids and hydrate through the cache, so it vanishes at once; ids are cleaned from lists lazily.

</details>

**G1680. How do you count likes on a viral post?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

The (post, user) like set is the truth (idempotent); the displayed count comes from sharded counters (20 shards at 2,500/s each for 50,000 likes/s) or batched increments, cached and rounded.

</details>

**G1681. What do you do for users who return after months?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Their feed wasn't kept; rebuild it by pulling from followees on the first visit (with request coalescing), then push again while they're active.

</details>

**G1682. What is the fallback when ranking is slow?**  
`System design · Day 13` · session 39
<details><summary>Answer</summary>

Time out within the latency budget and serve the latest-first feed from the cache; a slightly worse feed beats an error.

</details>


### System Design Day 14: Design a notification system

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 39_

**G1683. What are the key requirements of a notification system?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Push, email, SMS and in-app; preferences per category and channel, quiet hours, caps, templates and languages; codes in under 2 seconds; never duplicated by our retries; campaigns isolated from transactional traffic; full delivery tracking; about a billion a day.

</details>

**G1684. (Design a notification system) What do the estimates look like at a billion notifications a day?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

11,574/s average, 57,870/s peak; a 100-million campaign in an hour adds 27,778/s; SMS at 2% costs $200,000/day vs $20,000 for all email; delivery log with status events about 81 TB for 90 days.

</details>

**G1685. What is the flow of one notification?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

API (idempotency key) → store and queue → router (suppression, opt-outs, quiet hours, caps, render) → per-channel, per-priority queues → channel workers → APNs/FCM/email/SMS providers → status events to the tracking store.

</details>

**G1686. In what order does the preference router check things?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Security bypass → suppression list → opt-out → quiet hours in the user's own time zone → frequency cap; held notifications are re-checked (preferences and expiry) when released.

</details>

**G1687. Why store a time-zone name rather than an offset?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Offsets change with daylight saving, on different dates in different countries; a zone name like America/New_York gives the right local time on any date.

</details>

**G1688. How do you stop duplicates?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Idempotency keys at the API kept longer than any upstream retry; a short content window (user, template, entity) for different producers; workers record "sent" per delivery id before acking; `expires_at` drops very late replays.

</details>

**G1689. How does aggregation work for likes?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

The first like notifies at once and opens a window; later likes are collected and sent as one plural-safe summary when it closes; collapse ids make the phone replace rather than stack; low-priority categories go into digests.

</details>

**G1690. How do you keep login codes fast during a campaign?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Separate queues and workers per priority and channel, so P0 waits about 1 ms instead of behind 100,000 campaign messages (95 seconds in the note); P0 is rate-limited; campaigns are throttled at the source.

</details>

**G1691. How do you classify provider replies?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Success; permanent failure (bad number, 400, APNs 410 Unregistered → delete token, hard bounce → suppress) never retried; temporary failure (5xx, 429) retried with exponential back-off and jitter, then a delay queue and a dead-letter queue.

</details>

**G1692. What does a circuit breaker do for providers?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

After several consecutive failures it stops calling the provider and sends via a backup for a cool-off period; then one probe either closes it (provider healthy) or re-opens it at once.

</details>

**G1693. How do you send a 100-million-user campaign?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Scheduled jobs per time zone at 10:00 local, each spread over a window, audience resolved per batch through the router, with a kill switch; peak drops from 27,778/s to 5,556/s in the note's example.

</details>

**G1694. What are the key APNs and FCM limits?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Payloads 4,096 bytes (APNs VoIP 5,120); apns-collapse-id up to 64 bytes; APNs priority 10/5/1 and one stored notification per app while offline; FCM TTL up to 4 weeks (the default) and at most 4 collapse keys per device.

</details>

**G1695. What does Gmail require of bulk senders (5,000+ a day, since February 2024)?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

SPF, DKIM and DMARC; spam rate under 0.3% (aim for under 0.1%); one-click unsubscribe for marketing mail, honoured within 48 hours.

</details>

**G1696. How are SMS messages charged?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Per part: 160 GSM-7 characters in one message or 153 per part when split; any Unicode character (one emoji) switches to 70, or 67 per part, often doubling the cost.

</details>

**G1697. How do tracking and multi-region work?**  
`System design · Day 14` · session 39
<details><summary>Answer</summary>

Status events (accepted, held, sent, delivered, opened, failed) go to a stream and are written off the hot path with 90-day expiry; users have home regions, and dedupe and sent records are replicated so failover doesn't resend.

</details>


### System Design Day 15: Design file storage and sync

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 39_

**G1698. What are the key requirements of file storage and sync?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Upload and download any size (resumable), folders, sync across devices including offline edits, sharing by person or link, versions and restore; changes visible within seconds; never lose data; low cost per byte; hundreds of millions of users.

</details>

**G1699. (Design file storage and sync) What do the estimates look like at 500 million users with 10 GB each?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

5 EB logical, 4 EB after 20% dedupe; 12 EB of disk with 3 copies vs 6 EB with erasure coding; 400 TB/day uploaded (37 Gbit/s average, 111 peak); 5,787 file changes/s; 1 trillion 4 MB blocks with a 64 TB index; 750 TB of metadata.

</details>

**G1700. How does an upload work?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Split into 4 MB blocks, SHA-256 each, ask which hashes the server lacks, upload only those (the server re-hashes), then commit the blocklist with the base revision; blocks are stored before the commit, and the commit makes the version visible.

</details>

**G1701. How does Dropbox compute a file's content hash?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Split into 4 MB (4,194,304-byte) blocks, SHA-256 each block, concatenate the binary hashes, and SHA-256 the result.

</details>

**G1702. Why content-defined chunking?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Fixed blocks shift after an insertion so every block looks new; cutting where a rolling hash hits a target keeps boundaries with the content, so only nearby chunks change (1 new instead of 9 in the note).

</details>

**G1703. How do resumable uploads work, and what are the real limits?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

An upload session tracks received parts; after a drop the client asks what arrived and sends only the rest. Dropbox: 150 MB per request, 350 GB per file, sessions last 48 hours. S3 multipart: up to 10,000 parts of 5 MiB to 5 GiB, objects up to 48.8 TiB.

</details>

**G1704. How do devices sync?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Each namespace has a journal with increasing sequence numbers; a device keeps a cursor, asks for changes after it in pages (final state per path), downloads missing blocks, and long-polls to learn when to ask again; a cursor older than the trimmed journal gets a reset and full re-list.

</details>

**G1705. How are conflicts resolved?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Commits carry a base revision and the server does compare-and-set; a stale edit becomes a conflicted copy, identical content is a no-op, and a delete based on an old revision is rejected.

</details>

**G1706. Why put a namespace's files, versions and journal on one shard?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

A commit (new version, journal entry, latest pointer) becomes one local transaction, and the journal has one clear order without global coordination.

</details>

**G1707. How do permissions work on a folder tree?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Grants on folders are inherited; the effective level is the strongest grant on the item or any ancestor (direct or via a group), or a valid unexpired link; path matching must respect folder boundaries (/teamwork is not under /team).

</details>

**G1708. Why are shared folders separate namespaces?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Each member mounts the namespace in their tree; membership with a role answers most permission checks in one lookup, and the namespace has its own journal for sync.

</details>

**G1709. Replication or erasure coding?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Three copies: 3× space, survive 2 losses, cheap rebuilds; RS(6,3): 1.5× space, survive 3 losses, rebuild reads 6 pieces. Hot new data replicated, cold data erasure-coded; $360 million a year saved in the 4 EB example.

</details>

**G1710. How are deleted files and old versions cleaned up?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Deletes and edits create revisions; old revisions expire after the retention period; a garbage collector frees blocks no longer referenced by any revision, after a grace period for in-progress uploads.

</details>

**G1711. What is the risk of cross-user deduplication?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

An instant upload reveals that someone else already stores that file; limit dedupe to one user or team, or always upload.

</details>

**G1712. What happens during failures?**  
`System design · Day 15` · session 39
<details><summary>Answer</summary>

Clients keep working offline and retry; blocks are immutable so replicating them is safe; metadata shards fail over to replicas continuing the journal's sequence; if notifications fail, devices fall back to polling.

</details>


### System Design Day 16: Design a ride-sharing service

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 40_

**G1713. What are the key requirements of a ride-sharing service?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Request a ride, see nearby cars and an upfront price, match within seconds, live tracking, trip states, payment and ratings; never two trips per driver; partitioned city by city; 25 million trips a day.

</details>

**G1714. (Design a ride-sharing service) What do the estimates look like?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

1.5 million drivers reporting every 4 s = 375,000 updates/s at peak (37.5 MB/s); 289 requests/s average, 868 at peak; 8,681 ETAs/s; 300 MB of live state; 1.3 TB/day of location history.

</details>

**G1715. Where do live driver locations live, and why?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

In memory, sharded by city and cell, newest reading only; they're stale in seconds, so a database would waste 375,000 writes a second; every ping also goes to Kafka for history.

</details>

**G1716. How do you search a grid for the n nearest drivers?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Search the rider's cell, then rings of cells; stop only when the n-th best distance is at most k × cell size (the nearest point of ring k + 1); then re-rank by road ETA.

</details>

**G1717. Why hexagons (H3)?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

All 6 neighbours are equidistant, rings approximate circles; 16 resolutions with 7 children per cell; 64-bit ids; res 9 cells are 0.105 km² with neighbours about 350 m apart; a k-ring has 1 + 3k(k + 1) cells; 12 pentagons per resolution.

</details>

**G1718. Greedy or batched matching?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Greedy gives each request its nearest free driver; batching a second or two and minimising total ETA serves everyone better (11 vs 15 total minutes, worst wait 5 vs 8 in the note); solved with the Hungarian algorithm or min-cost flow.

</details>

**G1719. How do you handle out-of-order location updates?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Compare the reading's timestamp with the stored one and ignore anything not newer; arrival order doesn't matter.

</details>

**G1720. How do you drop drivers whose app died?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

A staleness cut-off: drivers not heard from for 30 seconds are excluded; apps send heartbeats even when stationary.

</details>

**G1721. How do offers work?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

One driver at a time with a 15-second timeout; decline moves on at once, silence or a late reply at the timeout; drivers holding another offer or trip are skipped; widen the search when candidates run out.

</details>

**G1722. How do you stop one driver getting two trips?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Hold the driver while an offer is pending, and assign with a compare-and-set: update the driver's trip only if it is still empty and the offer is still theirs.

</details>

**G1723. How does surge pricing work?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Per area (H3 res 7 or 8) per minute, demand ÷ supply sets a target multiplier, smoothed toward it, smoothed across neighbours, capped, and locked into the rider's quote.

</details>

**G1724. Why ETA rather than straight-line distance?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Roads, rivers and one-way streets: the driver 0.4 km away was 15 minutes away and the one 1.5 km away was 4 in the note; use shortest paths on a road graph with live weights.

</details>

**G1725. How do routing engines answer thousands of ETAs a second?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

Precomputed shortcuts (contraction hierarchies) or partitions, plus many-to-one searches from the rider instead of one query per driver (6 vs 40 cores in the practice set).

</details>

**G1726. How is the system partitioned?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

By city (or region in a big city): gateways, live state, matching and surge run together with a standby data centre; trips are in a replicated database.

</details>

**G1727. How do you make trips and payments safe to retry?**  
`System design · Day 16` · session 40
<details><summary>Answer</summary>

An idempotency key on the ride request, conditional transitions for every trip action, and the trip id as the payment's idempotency key.

</details>


### System Design Day 17: Design a payment system

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 40_

**G1728. What are the key requirements of a payment system?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Charge exactly once, never lose or create money, refunds, payouts and many currencies, full audit, and correctness over availability; 50 million payments a day.

</details>

**G1729. (Design a payment system) What do the estimates look like?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

579 payments/s average and 5,787 at peak, 17,361 PSP calls/s with retries; 200 million ledger lines a day (40 GB, 102 TB over 7 years); a 0.01% error on $2 billion a day is $200,000 a day.

</details>

**G1730. How does an idempotency key stop double charges?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

The first request with a key is stored with its response; a retry with the same key and body gets the saved response, a retry while it's running gets 409, and the same key with a different body gets 422.

</details>

**G1731. (Design a payment system) How long does Stripe keep idempotency keys, and how long can they be?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Keys can be up to 255 characters and may be pruned once they're at least 24 hours old; after that a reused key counts as new.

</details>

**G1732. What do you do when the PSP call times out?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

The outcome is unknown: mark the payment "processing", then retry with the same idempotency key or query the PSP by reference; never tell the user it failed.

</details>

**G1733. What is a double-entry ledger?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Every transaction debits and credits accounts by equal amounts so its legs sum to zero; lines are append-only, corrections are new transactions, and balances are derived from lines.

</details>

**G1734. What is authorise and capture, and how long does a hold last?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Authorisation reserves money and capture takes it. With Stripe, online holds usually last 7 days (Visa merchant-initiated 4 days 18 hours); in person, Visa 4 days 18 hours and Mastercard, Amex and Discover 2 days.

</details>

**G1735. What is daily reconciliation?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Matching our ledger against the PSP's settlement file and the bank's deposits by reference; breaks are timing, missing, duplicate, wrong amount or unknown to us, and each becomes a case.

</details>

**G1736. How do you handle PSP webhooks?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Verify the signature, deduplicate by event id, apply only forward state moves, return 200 quickly; Stripe retries for up to 3 days and doesn't guarantee order.

</details>

**G1737. What is the outbox pattern?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Write the event to an outbox table in the same transaction as the state change; a relay publishes it to Kafka; consumers deduplicate by event id.

</details>

**G1738. How should money be stored?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

As 64-bit integers in the currency's minor unit with the currency code (USD 2 digits, JPY 0, BHD 3); never floating point (ten 0.10s sum to 0.9999999999999999).

</details>

**G1739. How do you split $100 three ways?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Largest remainder: floor each share and give the leftover cents to the largest remainders, ties by position: 3334, 3333, 3333.

</details>

**G1740. How do refunds and chargebacks work in the ledger?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Both are new reversing transactions; refunds are limited to captured minus earlier refunds, and chargebacks take money back from the seller's balance plus a fee.

</details>

**G1741. How do you keep card numbers safe?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

Hosted fields or the PSP's SDK send card numbers straight to the PSP, and we store only tokens, which keeps our servers out of most PCI DSS scope.

</details>

**G1742. When must you not fail over to another PSP?**  
`System design · Day 17` · session 40
<details><summary>Answer</summary>

When the first attempt's outcome is unknown: it may have succeeded, so failing over could charge twice; fail over only new payments.

</details>


### System Design Day 18: Design search autocomplete

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 40_

**G1743. What are the key requirements of search autocomplete?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Top 5 to 10 completions per keystroke within about 100 ms end to end, trends within minutes, policy filtering, language and region, optional personalisation and typo tolerance; degrade quietly.

</details>

**G1744. (Design search autocomplete) What do the estimates look like?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

1 billion searches a day × 6 requests = 69,444/s average and 138,889/s at peak; the index is at most about 14 GB (fits in memory); 50 GB of query logs a day.

</details>

**G1745. Which data structure answers a prefix fastest?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

A trie with the top-k completions cached at every node: walk one step per typed letter and read the node's list.

</details>

**G1746. How are the top-k lists built?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Bottom-up: each node keeps the best k of its own query plus its children's lists; anything off a child's list is beaten by k queries in that child.

</details>

**G1747. What's the sorted-list alternative?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Keep queries sorted; a prefix's completions form one range found by two binary searches; cheap for long prefixes, so cache answers for short ones.

</details>

**G1748. How do you rank by what's popular now?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Decayed counts: each search's weight halves every half-life (a 3-hour half-life put "final score" ahead of "weather" despite 1,800 vs 2,400 raw searches); count distinct users.

</details>

**G1749. How do trends appear within minutes?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

A streaming job keeps a small trending layer per prefix and region, updated every minute and merged with the main index using a boost.

</details>

**G1750. How is a new index rolled out?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Built offline as an immutable snapshot, checked, versioned, loaded beside the old one and switched atomically; rollback is switching back.

</details>

**G1751. Where are blocked suggestions filtered?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

At build time and again at serve time, after merging the layers, matching normalised text and close variations.

</details>

**G1752. How would you shard the index?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Usually not at all (full copies plus replicas); otherwise by language and region, then prefix ranges cut by measured traffic, not equal letter ranges (37 vs 11 in the example).

</details>

**G1753. What does the client do to cut load?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Debounce 100 to 200 ms, cache answers by prefix, drop stale replies, and let a CDN serve public answers (9 keystrokes became 2 requests and 1 cache hit).

</details>

**G1754. How do you tolerate typos?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Allow one edit after 3 or more letters (Elasticsearch's default fuzzy minimum is 3), measured against the closest prefix of each candidate, with exact matches ranked first.

</details>

**G1755. What does Elasticsearch say about its completion suggester?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

It's optimised for speed with in-memory structures that are costly to build, returns 5 suggestions by default, and works best on a single-shard index.

</details>

**G1756. What inputs does Google list for its predictions?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

The query's language and location, trending interest, and your past searches; policy-breaking predictions and close variations are removed.

</details>

**G1757. How do you protect privacy in suggestions?**  
`System design · Day 18` · session 40
<details><summary>Answer</summary>

Only suggest queries searched by many distinct users, keep personalised answers out of shared caches, and let users delete their history.

</details>


### System Design Day 19: Design a distributed job scheduler

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 41_

**G1758. What are the key requirements of a distributed job scheduler?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Cron (with time zone), interval and one-off jobs, started within seconds; retries with back-off; policies for missed and overlapping runs; history; at-least-once runs made safe by idempotency; 700 million runs a day.

</details>

**G1759. (Design a distributed job scheduler) What do the estimates look like?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

700 million runs a day = 8,102/s average; without jitter 2.9 million runs land in second 0 of an hour (48,611/s if spread over a minute); 50 GB of job definitions; 140 GB of run history a day.

</details>

**G1760. How do schedulers find due jobs?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Each job stores `next_run_at`, indexed or in minute buckets; every tick each shard's owner reads due rows up to a batch, creates runs, enqueues them and sets the next time.

</details>

**G1761. What two knobs cause lateness?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Batch size (capacity: batch 1 left jobs 18 s late) and tick length (granularity: a 10 s tick still left 9 s; a 1 s tick removed it).

</details>

**G1762. How is the next fire time computed?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

From the scheduled time, not from "now", in the job's own time zone, with a rule for local times skipped or repeated by daylight saving.

</details>

**G1763. (Design a distributed job scheduler) What is a lease, and how does it relate to SQS?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Time a worker may hold a run before others can take it; heartbeats extend it. SQS's visibility timeout is the same idea: 30 s by default, extendable up to 12 hours from first receipt.

</details>

**G1764. Why fencing tokens?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

A worker can stall past its lease without knowing; each new lease has a higher token, and writes with an old token are rejected where the effect happens.

</details>

**G1765. What are the missed-run policies?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Catch up (rate-limited), run only the latest, or skip anything older than a deadline; Kubernetes starts only the most recent run after more than 100 missed schedules.

</details>

**G1766. What are the overlap policies, and their failure modes?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Allow (runs pile up), Forbid (runs silently dropped), Replace (a job longer than its interval never finishes); Kubernetes' default is Allow.

</details>

**G1767. How do you handle the top-of-the-hour herd?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Stable jitter from a hash of the job id within a window, odd minutes, workers scaled for the peak, and per-tenant quotas.

</details>

**G1768. What retry schedule is sensible?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Exponential back-off with a cap and jitter (30, 60, 120, 240, 480, 600 s), a maximum number of attempts, then a dead-letter queue and an alert.

</details>

**G1769. Can a scheduler guarantee exactly-once?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

No: at-least-once delivery plus once-only effects, using the unique run key (job id, scheduled time) as the idempotency key downstream; Kubernetes also asks for idempotent Jobs.

</details>

**G1770. How do you keep schedulers highly available?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

One owner per shard via a lease in etcd or ZooKeeper; a new owner continues from `next_run_at`; unique run keys absorb overlap at handover.

</details>

**G1771. How does a scheduler avoid clock problems?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

Use the database's time or a synchronised clock with a margin, store each job's time zone, and alert on lateness; Kubernetes' missed-times warning suggests checking clock skew.

</details>

**G1772. How do dependencies work?**  
`System design · Day 19` · session 41
<details><summary>Answer</summary>

A workflow is a DAG; a task's run is created when all parents' runs for the same logical date succeed; failures block children and alert.

</details>


### Mocks: web crawler, video streaming, ticket booking, monitoring

_Source: [system-design/revision/flashcards.md](../system-design/revision/flashcards.md), session 41_

**G1773. Why does a crawler keep one queue per host?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

So each host is fetched politely (for example once a second) without a big site blocking the others; a heap of next-allowed times picks the host that is ready soonest. In Mock 1, 12 URLs from 3 hosts finished at 5 s instead of 9 s.

</details>

**G1774. How do robots.txt rules decide between Allow and Disallow (RFC 9309)?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

The most specific match (the rule with the most octets) wins; if an allow and a disallow rule are equivalent, allow should win; no matching rule means allowed.

</details>

**G1775. What must a crawler do when robots.txt returns a 5xx error?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

Treat it as complete disallow (RFC 9309) and back off; cache a fetched robots.txt for no more than 24 hours unless it is unreachable.

</details>

**G1776. How much memory does a Bloom filter need for 10 billion URLs at 1% false positives?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

About 9.6 bits per item, so roughly 12 GB with 7 hash functions, versus 80 GB for 8-byte hashes.

</details>

**G1777. How is a one-hour video transcoded in minutes?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

Split it at key frames into chunks and encode every chunk at every rung in parallel: 5,400 tasks over 200 workers took 162 s instead of 540 minutes, with low rungs first so it is watchable sooner.

</details>

**G1778. What segment length and key-frame interval does Apple's HLS authoring spec recommend?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

Target durations should be 6 seconds, and key frames (IDRs) should be present every two seconds; every video segment must start with an IDR frame.

</details>

**G1779. How does adaptive bitrate playback choose a rung?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

From measured throughput with a safety margin and the buffer level: pick the highest rung under about 80% of throughput and step down when the buffer is thin. In Mock 2 it stalled 5.4 s against 57.9 s for always-top-quality.

</details>

**G1780. What protects an origin when a video goes viral?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

CDN edges plus a mid-tier shield cache with request coalescing, so each segment is fetched from the origin once per tier, not once per edge miss.

</details>

**G1781. How do you make sure a seat is never sold twice?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

Conditional writes in the database: hold only if the seat is free or its hold has expired, and sell only if the hold is still yours and unexpired; check the affected row count.

</details>

**G1782. In what order should a ticket purchase touch payment?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

Hold the seats, authorise the card, sell (conditional write), then capture; if the sale fails, void the authorisation.

</details>

**G1783. How does a waiting room decide how fast to admit people?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

By checkout capacity using Little's law: 20,000 checkout slots ÷ 4 minutes each = about 83 people a second; positions beyond the remaining orders are told early that tickets will likely be gone.

</details>

**G1784. (Mocks: web crawler, video streaming, ticket booking, monitor) What is metric cardinality and why does it matter?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

The number of distinct series: the product of label values. 400,000 series became 400 billion when a user_id label with a million values was added, which no store can hold.

</details>

**G1785. How do you combine average latency from two servers?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

Weight by request count: keep sum and count and divide at query time. Averaging the averages gave 250 ms instead of the true 130 ms.

</details>

**G1786. What do Prometheus's `for` and `keep_firing_for` clauses do?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

`for` keeps a new alert pending until the condition has held for that long; `keep_firing_for` keeps it firing for a while after the condition was last met, to stop flapping. In Mock 4 they turned 4 pages into 1.

</details>

**G1787. (Mocks: web crawler, video streaming, ticket booking, monitor) How much space does Prometheus use per sample, and how does it store recent data?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

About 1–2 bytes per sample on average; recent samples sit in an in-memory head block protected by a write-ahead log, cut into two-hour blocks that are later compacted. Retention defaults to 15 days.

</details>

**G1788. How do you watch the monitoring system itself?**  
`System design · Mocks: web crawler, video streaming, ticket booking, monitor` · session 41
<details><summary>Answer</summary>

Run it on separate infrastructure, add a small independent meta-monitor, and a dead man's switch alert that pages when it stops firing.

</details>


## Step 4: AI engineering (209 cards)
> **In one line:** every AI engineering card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### AI Engineering Day 1: What AI, ML and LLMs are

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 42_

**G1789. How do AI, ML, deep learning and LLMs relate?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Circles inside circles: AI is any "smart" behaviour; ML is AI that learns from examples; deep learning is ML with many-layer neural networks; LLMs are deep learning models for text that predict the next token.

</details>

**G1790. What is a model's "parameters"?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

The numbers inside the model that training adjusts. A 7B model has about 7 billion; at 16 bits each that is 14 GB of weights.

</details>

**G1791. Training vs inference?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Training adjusts the parameters from data: rare, slow, very expensive, done by providers. Inference uses the fixed parameters to answer each request: what an API call pays for, per token.

</details>

**G1792. What does one gradient-descent step do?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Compute the error on the examples, work out which way each parameter should move to reduce it (the gradient), and move each a small step (the learning rate) that way. In Day 1, one step took w from 0 to 1.75 and b from 0 to 0.6.

</details>

**G1793. What happens if the learning rate is too big?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

The parameters overshoot and the loss grows every step (divergence); too small and training crawls.

</details>

**G1794. How much memory do a model's weights need?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Parameters × bytes per parameter: 4 (fp32), 2 (fp16), 1 (int8), 0.5 (int4). A 7B model: 28 / 14 / 7 / 3.5 GB.

</details>

**G1795. What are the rough compute rules for training and inference?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Training ≈ 6 × parameters × training tokens operations; generating one token ≈ 2 × parameters operations (approximations).

</details>

**G1796. What is a token, and the English rule of thumb?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

The unit an LLM reads and writes: a word, part of a word, a character or punctuation. In English 1 token ≈ 4 characters ≈ ¾ of a word; 100 tokens ≈ 75 words (OpenAI Help Center).

</details>

**G1797. Why can the same text have different token counts?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Each model family has its own tokenizer and vocabulary; spaces and capitals change tokens too; other languages and code use more tokens per word. Anthropic's newer tokenizer makes about 30% more tokens than its older one.

</details>

**G1798. What is a context window?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

The most tokens one request can hold, input plus output: the model's working memory, not its knowledge. The maximum output is a separate limit.

</details>

**G1799. How do you keep a long chat inside the window?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Keep the system prompt and the newest turns that fit after reserving room for the answer, stopping at the first older turn that doesn't fit; summarise or store older facts separately.

</details>

**G1800. What do pretraining, fine-tuning and RLHF each do?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Pretraining teaches next-token prediction on a huge corpus (a base model that continues text); fine-tuning on examples and RLHF on human rankings turn it into an assistant that follows instructions.

</details>

**G1801. What is a knowledge cutoff?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

The date the training data ends; later facts must be given in the prompt (for example by retrieval).

</details>

**G1802. Is an LLM deterministic at temperature 0?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

No. Anthropic's glossary says results are not fully deterministic even at temperature 0, so tests should check properties, not exact text.

</details>

**G1803. Why are reasoning-model bills higher than the visible answer suggests?**  
`AI engineering · Day 1` · session 42
<details><summary>Answer</summary>

Their hidden reasoning tokens count as output tokens and are billed as output.

</details>


### AI Engineering Day 2: How LLMs generate text

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 42_

**G1804. Describe the generation loop in one sentence.**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

Score every token in the vocabulary, turn scores into probabilities with softmax, pick one token, append it to the input, and repeat until a stop sequence, the end token or the token limit.

</details>

**G1805. What is the softmax formula?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

p_i = e^(z_i) ÷ Σ e^(z_j). Subtract the largest logit first so nothing overflows; the result is the same.

</details>

**G1806. A logit gap of 2 means what probability ratio?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

e² ≈ 7.4 times. With logits 4.0, 2.0, 1.5, −1.0 the top token gets 0.8169.

</details>

**G1807. What does temperature do mathematically?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

Divides every logit by T before softmax. T < 1 sharpens (safer, more repetitive), T > 1 flattens (varied, more errors), T = 0 means greedy.

</details>

**G1808. What is OpenAI's temperature range and default?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

0 to 2, default 1. Change temperature or top_p, not both.

</details>

**G1809. Top-k vs top-p?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

Top-k keeps a fixed number of the most likely tokens. Top-p keeps the smallest set whose probability reaches p, so it shrinks when the model is confident and grows when it's unsure.

</details>

**G1810. Why does greedy decoding repeat itself?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

The same context always gives the same top token, so a loop like "the cat ate the cat ate…" never breaks. Penalties or sampling help.

</details>

**G1811. How does sampling pick a token?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

Draw a uniform random number and walk the cumulative probabilities until passing it; each token wins in proportion to its probability.

</details>

**G1812. Is temperature 0 or a seed fully deterministic on a hosted API?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

No. Providers say output can still vary; seeds are best effort. Test properties, not exact text, and store outputs you must replay.

</details>

**G1813. What does finish_reason "length" mean?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

The token limit cut the answer off. Never parse it as complete (half a JSON object won't parse); raise the limit, shorten the format or continue.

</details>

**G1814. Name the main finish_reason values.**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

stop (end token or stop sequence), length (token limit), content_filter (withheld), tool_calls (the model wants a tool run).

</details>

**G1815. Why check stop sequences on the text, not per token?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

A stop sequence can span tokens ("\n" + "City"). And if two complete together, cut at the earliest position.

</details>

**G1816. What do logprobs tell you?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

How sure the model was about each token: −0.01 ≈ 99%, −2.3 ≈ 10%. Useful for flagging low-confidence fields.

</details>

**G1817. What does frequency_penalty do?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

Lowers the scores of tokens that already appeared, in proportion to how often, to reduce repetition. Range −2 to 2.

</details>

**G1818. Does a lower temperature make answers more correct?**  
`AI engineering · Day 2` · session 42
<details><summary>Answer</summary>

More consistent, not more correct: if the most likely answer is wrong, T = 0 gives it every time. Grounding and validation improve correctness.

</details>


### AI Engineering Day 3: Prompt engineering

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 42_

**G1819. What do developer/system, user and assistant messages carry?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Developer (system on older models): the app's instructions. User: the person's input. Assistant: the model's earlier replies, resent as history, because the model remembers nothing between calls.

</details>

**G1820. Name the six parts of a good prompt.**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Role, task, context, rules (including what to do when unsure), output format, and examples when helpful.

</details>

**G1821. What is an escape hatch in a prompt?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

An allowed answer for inputs that fit nothing, like the label `other` or "I don't know", so the model doesn't force a bad fit.

</details>

**G1822. Zero-shot vs few-shot?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Zero-shot gives instructions only; few-shot adds worked examples. Examples teach format and tricky cases but cost tokens on every call.

</details>

**G1823. What is dynamic few-shot?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Keeping a bank of labelled examples and putting only the k most similar to the current input into the prompt.

</details>

**G1824. Why use Matcher.quoteReplacement when filling templates?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

A `$` or `\` in the value would otherwise be read as a group reference or escape, throwing an error or corrupting the prompt.

</details>

**G1825. JSON mode vs Structured Outputs?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

JSON mode guarantees valid JSON only (and you must mention JSON in the prompt). Structured Outputs guarantees the reply matches your schema. OpenAI recommends Structured Outputs.

</details>

**G1826. With Structured Outputs, what must your code still handle?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Refusals, cut-off replies (`length` / incomplete), API errors, and business rules the schema can't express (totals, dates, ids).

</details>

**G1827. What is prompt injection, direct and indirect?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Input that overrides your instructions. Direct: in the user's message. Indirect: hidden in content the model reads (web pages, emails, files, RAG documents). OWASP LLM01.

</details>

**G1828. Why aren't phrase filters enough against injection?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

They miss translated, encoded (Base64) or split attacks and block innocent text. They're tripwires, not walls.

</details>

**G1829. What is the strongest defence against prompt injection?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Limit what the model can do in code: least privilege with the user's identity from the session, human approval for risky actions, and output validation.

</details>

**G1830. Where should a tool's customer id come from?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

The login session, never the prompt or the model's arguments alone.

</details>

**G1831. Should the system prompt hold secrets?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

No. Assume it can leak; keep keys, internal URLs and other users' data out of it.

</details>

**G1832. How do you test a prompt change?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

Run old and new on a fixed test set with automatic checks, including attack cases; compare; roll out behind a flag; log the prompt version per call.

</details>

**G1833. When should you ask for step-by-step reasoning?**  
`AI engineering · Day 3` · session 42
<details><summary>Answer</summary>

For multi-step maths or logic. Keep the final answer parseable, and remember reasoning tokens are billed.

</details>


### AI Engineering Day 4: Calling LLM APIs from Java

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 43_

**G1834. What does a chat completion request contain?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

POST with `Authorization: Bearer <key>` and JSON: model, messages with roles, and settings (temperature, max tokens, response format, stream).

</details>

**G1835. Which three things do you read from every response?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

The content, `finish_reason` (is it complete?) and `usage` (tokens for logging and cost).

</details>

**G1836. What does a streamed response look like?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

Server-sent events: `data: {chunk with a delta}` lines separated by blank lines, `:` comment keep-alives, ending with `data: [DONE]`. Usage arrives in a final chunk if you ask for it.

</details>

**G1837. Why stream?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

Users see words after the time to first token instead of waiting for the full answer; total time is the same.

</details>

**G1838. How do you compute the cost of a call?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

Uncached input × input price + cached input × cached price + output × output price, all per million tokens.

</details>

**G1839. Which errors do you retry?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

429 rate limits, 5xx such as 503 overload, and timeouts only for idempotent requests.

</details>

**G1840. Which errors must never be retried?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

400, 401, 403, 404 and quota or billing errors: the same request fails again or needs a person.

</details>

**G1841. What is exponential backoff with full jitter?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

Wait a random time between 0 and min(cap, base × 2^(attempt−1)); honour Retry-After as a minimum when present; cap attempts and total time.

</details>

**G1842. Why add jitter?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

Without it, many clients retry at the same instant and fail together again (a retry storm).

</details>

**G1843. What are RPM and TPM, and what counts?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

Requests and tokens per minute per org/project and model; failed requests count, and the token estimate uses the larger of max_tokens and the request's estimated tokens.

</details>

**G1844. Why set max_tokens close to the real answer length?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

It caps runaway answers and frees rate-limit room: 2,000 + 300 instead of 2,000 + 1,000 tokens gives 30% more requests per minute.

</details>

**G1845. Where do API keys live?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

In a secret store on the backend, never in code, browsers or logs; rotated and scoped.

</details>

**G1846. What timeouts does an LLM call need?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

Connect (a few seconds), request (sized to answer length) and, for streams, an idle timeout between chunks.

</details>

**G1847. What is Little's law used for here?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

In-flight calls = rate × duration (20/s × 6 s = 120), which sizes thread pools and bulkheads.

</details>

**G1848. Why hide the provider behind your own interface?**  
`AI engineering · Day 4` · session 43
<details><summary>Answer</summary>

To swap models or providers via config, add logging and limits in one place, and test adapters separately.

</details>


### AI Engineering Day 5: Embeddings and vector similarity

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 43_

**G1849. What is an embedding?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

A fixed-length vector of numbers from an embedding model that represents a text's meaning; related texts get nearby vectors.

</details>

**G1850. What is the cosine similarity formula?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

cos = (a · b) ÷ (|a| × |b|). 1 = same direction, 0 = unrelated, −1 = opposite. It ignores length.

</details>

**G1851. When does cosine equal the dot product?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

When both vectors are normalised to length 1; then distance gives the same ranking too (d² = 2 − 2cos).

</details>

**G1852. Why does bag of words fail on "Refund my order" vs "I want my money back"?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

It only counts exact words; the two share none, so similarity is 0 even though they mean the same.

</details>

**G1853. What is TF-IDF?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

count in the document × ln(N ÷ df). Words in every document weigh 0; rare repeated words weigh most.

</details>

**G1854. When is keyword search better than embeddings?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

For exact identifiers: order numbers, error codes, product names. Hybrid search combines both.

</details>

**G1855. Describe semantic search in four steps.**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

Embed documents once and store; embed the query with the same model; compute similarity with stored vectors; return the top k.

</details>

**G1856. Can you mix vectors from two embedding models?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

No. Each model has its own space; switching models means re-embedding everything.

</details>

**G1857. How big are OpenAI's current embeddings by default?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

1,536 numbers for text-embedding-3-small and 3,072 for -3-large; `dimensions` can shorten them. Max input 8,192 tokens.

</details>

**G1858. How do you estimate vector storage?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

Count × dimensions × bytes per number: 1M × 1,536 × 4 ≈ 6.1 GB raw, plus index overhead.

</details>

**G1859. What must you do after slicing a vector shorter yourself?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

Normalise it again (or ask the API for fewer dimensions).

</details>

**G1860. Why is brute-force search slow at scale?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

One dot product per stored vector: 1M × 1,536 ≈ 1.5 billion multiply-adds per query.

</details>

**G1861. Is a cosine score a probability?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

No. It ranks; thresholds must be tuned per model on labelled data, and scores aren't comparable across models.

</details>

**G1862. Where are embeddings weak?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

Negation, exact identifiers, very short texts, and "similar" isn't "correct".

</details>

**G1863. How do you check two vectors are near-duplicates exactly with integers?**  
`AI engineering · Day 5` · session 43
<details><summary>Answer</summary>

Require dot ≥ 0 and dot² × 10000 ≥ t² × |a|² × |b|² for a threshold of t%; squaring hides the sign, so check it first.

</details>


### AI Engineering Day 6: Vector databases and ANN search

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 43_

**G1864. Why do vector databases use ANN instead of exact search?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

Exact search compares with every vector, too slow at millions; ANN checks a promising subset in milliseconds and may miss a few neighbours.

</details>

**G1865. What is recall@k?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

True top-k found ÷ k, measured against exact search on test queries.

</details>

**G1866. How does IVF search?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

Vectors are clustered into lists; the query searches only the `probes` nearest lists. Border points can be missed; probes = lists is exact.

</details>

**G1867. How does HNSW search?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

A layered neighbour graph: long jumps on top layers, then a greedy walk on the bottom layer keeping an ef-sized candidate list.

</details>

**G1868. Why does a bigger ef_search improve recall?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

The search keeps more alternatives, so it can escape dead ends; it costs more expansions (slower).

</details>

**G1869. HNSW vs IVFFlat?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

HNSW: better speed–recall, no training, slower builds, more memory. IVFFlat: faster builds, less memory, needs data first, lower recall.

</details>

**G1870. pgvector HNSW defaults?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

m = 16, ef_construction = 64, hnsw.ef_search = 40.

</details>

**G1871. IVFFlat starting points in pgvector?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

lists = rows ÷ 1000 up to 1M rows, √rows above; probes ≈ √lists; build after loading data.

</details>

**G1872. Name pgvector's distance operators.**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

`<->` L2, `<#>` negative inner product, `<=>` cosine distance, `<+>` L1.

</details>

**G1873. How do you get cosine similarity from `<=>`?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

1 − (embedding <=> query).

</details>

**G1874. Why might an index not be used?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

Operator class mismatch (cosine index, L2 query) or no ORDER BY … LIMIT.

</details>

**G1875. Why do filters starve ANN results?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

The filter runs after ~ef_search candidates: 10% selectivity × 40 ≈ 4 rows.

</details>

**G1876. Fixes for selective filters?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

Iterative index scans, higher ef_search, filter-first exact search, partial indexes, partitioning.

</details>

**G1877. Dimension limits for pgvector indexes?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

`vector` up to 2,000 dimensions, `halfvec` up to 4,000.

</details>

**G1878. Where must the tenant filter come from?**  
`AI engineering · Day 6` · session 43
<details><summary>Answer</summary>

The authenticated session in code, never the user's text or the model.

</details>


### AI Engineering Day 7: RAG end to end

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 44_

**G1879. What is RAG?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Retrieval-augmented generation: at question time, retrieve relevant chunks of your own documents and put them in the prompt so the model answers from them with citations.

</details>

**G1880. What are the two halves of a RAG system?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Indexing (parse, chunk, embed, store with metadata) and answering (embed question, retrieve with filters, threshold, grounded prompt, generate, check citations).

</details>

**G1881. Why not put all documents in the prompt?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Context limits, cost and latency grow with tokens, long contexts are used less reliably, and per-user permissions can't be enforced.

</details>

**G1882. What is chunk overlap for?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Repeating a few words between neighbouring chunks so a fact crossing a boundary appears whole in at least one chunk.

</details>

**G1883. Size 8, overlap 2: how far apart do chunks start?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

6 words (size − overlap).

</details>

**G1884. How many 500-token chunks with 100 overlap does a 3,000-token document give?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

8 (starts 0, 400, …, 2,800).

</details>

**G1885. Where must the permission filter be applied?**  
`AI engineering · Day 7` · session 44 · also in: AI engineering · Day 14
<details><summary>Answer</summary>

At retrieval time, from the logged-in user's session, so forbidden chunks are never scored, sent or cited.

**Also answered in AI engineering · Day 14:**

In the retrieval query, built from the session, before ranking, never in the prompt.

</details>

**G1886. How do you stop answers to questions the documents don't cover?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

A relevance score threshold, an "I don't know" phrase in the prompt rules, and checking citations afterwards.

</details>

**G1887. What order goes into a grounded prompt?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Rules first, then numbered labelled sources in delimiters (marked as data), best first within a token budget, then the question.

</details>

**G1888. Why only whole chunks under the budget?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

A cut chunk may lose the very sentence that answers the question and can't be cited cleanly.

</details>

**G1889. What does a cheap citation check verify?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Each claim cites a source id that was sent, and that source contains at least half the claim's key words.

</details>

**G1890. Why is word overlap not proof of support?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

It can't see negation, changed numbers or meaning; use an LLM judge for stronger checks.

</details>

**G1891. What must happen when a document is deleted?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Delete all its chunks from the index immediately so it stops being quoted.

</details>

**G1892. Why prepend title and heading to chunks?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

So each chunk makes sense alone ("it must be approved" becomes "Expense policy > Approvals: it must be approved").

</details>

**G1893. What is indirect prompt injection in RAG?**  
`AI engineering · Day 7` · session 44
<details><summary>Answer</summary>

Instructions hidden in retrieved documents; treat source text as data, label it, and restrict who can edit indexed sources.

</details>


### AI Engineering Day 8: RAG quality

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 44_

**G1894. What is the RAG triad?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Context relevance (right chunks retrieved), groundedness (answer sticks to them), answer relevance (answers the question asked).

</details>

**G1895. What is a golden set?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Real test questions with labelled relevant documents and reference answers, including unanswerable ones, versioned.

</details>

**G1896. Hit rate@k vs recall@k?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Hit rate: share of questions with at least one relevant chunk in the top k. Recall: share of all relevant chunks found in the top k.

</details>

**G1897. What is MRR?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Mean reciprocal rank: the average of 1 ÷ rank of the first relevant result (0 if none).

</details>

**G1898. First relevant chunk at rank 2: reciprocal rank?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

0.5.

</details>

**G1899. Why measure retrieval before tuning the prompt?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

If the right chunk isn't retrieved, no prompt or model change can produce a grounded answer.

</details>

**G1900. Name three cheap hallucination checks.**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Claim not covered by any source sentence, numbers that differ from the source, flipped negation.

</details>

**G1901. What does BM25's IDF do?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Gives rare words more weight: ln(1 + (N − n + 0.5) ÷ (n + 0.5)).

</details>

**G1902. What do k1 and b control in BM25?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

k1: how quickly repeated words saturate; b: how strongly long documents are penalised.

</details>

**G1903. Why hybrid search?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Keywords find exact codes and names; vectors find meaning and synonyms; together they raise recall.

</details>

**G1904. RRF formula and default constant?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

Sum over lists of 1 ÷ (k + rank), rank from 1; k = 60 by default in Elasticsearch.

</details>

**G1905. Why RRF instead of adding scores?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

BM25 and cosine scores have different scales; RRF uses only ranks and needs no tuning.

</details>

**G1906. What does a reranker do?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

A slower, precise model (cross-encoder) re-scores the top 20–100 candidates so the best few go into the prompt.

</details>

**G1907. Recall@50 high but recall@5 low: what helps?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

A reranker: the right chunk is found but ranked too low.

</details>

**G1908. Why read regressions, not just averages?**  
`AI engineering · Day 8` · session 44
<details><summary>Answer</summary>

A better average can hide important questions that broke.

</details>


### AI Engineering Day 9: Spring AI concepts

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 44_

**G1909. ChatModel vs ChatClient?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

ChatModel is the low-level provider interface (Prompt in, ChatResponse out); ChatClient is the fluent high-level API with defaults, advisors, tools and entity conversion.

</details>

**G1910. When does a ChatClient request actually reach the model?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

At content(), chatResponse(), entity() or responseEntity(); call() only selects synchronous mode.

</details>

**G1911. What is an advisor?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

An interceptor around each model call that can change the request, call the next advisor, and inspect or change the response.

</details>

**G1912. How are advisors ordered?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

By getOrder(): lower values run first on the request and last on the response, like a stack.

</details>

**G1913. Why put the memory advisor before the RAG advisor?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

So retrieval can use the conversation history (for follow-up questions).

</details>

**G1914. What must every call using a memory advisor pass?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

The conversation id parameter (MemoryAdvisor.CONVERSATION_ID); there is no default.

</details>

**G1915. MessageWindowChatMemory default window and eviction rule?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

20 messages; system messages kept; whole turns evicted, oldest first.

</details>

**G1916. SearchRequest defaults?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

topK 4 and similarity threshold 0.0 (accept all); optional filter expression.

</details>

**G1917. Example portable filter expression?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

tenant == 'acme' && year >= 2024 (values from the session, never from user text).

</details>

**G1918. QuestionAnswerAdvisor vs RetrievalAugmentationAdvisor?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

QA: one vector search plus a template. RAA: modular (query transformers, retriever, augmenter); refuses on empty context by default.

</details>

**G1919. What does entity(Ticket.class) do?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

Adds JSON-schema format instructions from the type to the prompt and converts the reply into the object; still validate it.

</details>

**G1920. Why not keep chat memory in memory in production?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

It's lost on restart and not shared across instances; use the JDBC (or another persistent) repository.

</details>

**G1921. What does streaming need in Spring AI?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

The reactive stack (WebFlux); stream().content() returns a Flux of text.

</details>

**G1922. How do you unit-test Spring AI code?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

With a fake ChatModel returning fixed replies; run the golden set against the real model separately.

</details>

**G1923. Blocking calls: 50 rps × 4 s latency = ?**  
`AI engineering · Day 9` · session 44
<details><summary>Answer</summary>

200 requests in flight (Little's law): consider virtual threads or the reactive stack.

</details>


### AI Engineering Day 10: Tool calling and agents

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 45_

**G1924. What is tool calling?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

The model replies with a request to call a described function with arguments; your app runs it and sends the result back.

</details>

**G1925. Who executes a tool?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Your application; the model only requests it and never gets direct access to your APIs.

</details>

**G1926. What does a tool definition contain?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Name, description and a JSON schema of parameters.

</details>

**G1927. What is an agent?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

A model in a loop choosing tools step by step until it can answer or a limit is reached.

</details>

**G1928. Name four agent loop guards.**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Step limit, time limit, token budget, repeat-failing-call guard (plus a safe fallback).

</details>

**G1929. Which tool errors go back to the model?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Fixable ones (bad format, not found, denied) as short actionable messages; outages and bugs are handled in code.

</details>

**G1930. Spring AI default for tool exceptions?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

RuntimeException messages go back to the model; checked exceptions are re-thrown.

</details>

**G1931. Where must user and tenant ids for tools come from?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

The session (ToolContext), never from the model's arguments.

</details>

**G1932. What is OWASP LLM06?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Excessive agency: too many tools, too much functionality or permission, too much autonomy.

</details>

**G1933. How do you make a refund tool safe?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Ownership check, cap at order total, idempotency key, auto limit with human approval above it, daily cap.

</details>

**G1934. When prefer a workflow over an agent?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

When the steps are known in advance: cheaper, faster, predictable, testable.

</details>

**G1935. What are parallel tool calls?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Several independent calls in one turn, run concurrently; latency ≈ the slowest call.

</details>

**G1936. Why do agent costs grow quickly?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Each step re-sends the whole conversation, so total input grows roughly with the square of the steps.

</details>

**G1937. 98% per step over 10 steps?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

0.98^10 ≈ 81.7% chance of no failed step.

</details>

**G1938. How do you evaluate an agent?**  
`AI engineering · Day 10` · session 45
<details><summary>Answer</summary>

Outcome plus trajectory: right tools, valid arguments, sensible order, no forbidden actions, within budget.

</details>


### AI Engineering Day 11: MCP basics

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 45_

**G1939. What is MCP?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

An open protocol, based on JSON-RPC 2.0, that standardises how AI applications connect to tools, data and prompt templates offered by separate servers.

</details>

**G1940. Which problem does MCP solve?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

N apps × M systems custom integrations become N + M pieces: each app speaks MCP once and each system gets one server.

</details>

**G1941. Host, client and server?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

The host is the AI application; it holds one client per connection; each client talks to one server.

</details>

**G1942. Who controls tools, resources and prompts?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Tools are model-controlled, resources are application-driven, prompts are user-controlled.

</details>

**G1943. Which methods list and call tools?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

tools/list returns names, descriptions and input schemas; tools/call sends a name and arguments.

</details>

**G1944. Protocol error or tool execution error: unknown tool name?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Protocol error (JSON-RPC error such as -32602).

</details>

**G1945. Protocol error or tool execution error: an invalid date the model can fix?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Tool execution error: a result with isError true and an actionable message.

</details>

**G1946. How does the stdio transport frame messages?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

The host starts the server as a subprocess; one JSON-RPC message per line on stdin/stdout; logs go to stderr.

</details>

**G1947. How does Streamable HTTP work?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Each client message is an HTTP POST to one MCP endpoint; the server replies with JSON or an SSE stream.

</details>

**G1948. How are versions negotiated in the 2026-07-28 revision?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Each request carries its version in _meta; an unsupported version gets error -32022 with the supported list; the client retries with a mutual version.

</details>

**G1949. What did older revisions use instead?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

An initialize handshake at the start of the connection (legacy).

</details>

**G1950. What is tool poisoning?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Hidden instructions in a tool's description or metadata that try to steer the model; descriptions are untrusted.

</details>

**G1951. How do you handle two servers that both offer search?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Disambiguate the names (for example prefix with the server) and show the server in approval prompts.

</details>

**G1952. Does MCP enforce security itself?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

No. Hosts and servers must enforce consent, least privilege, approval and access control.

</details>

**G1953. How do you expose a Spring method as an MCP tool?**  
`AI engineering · Day 11` · session 45
<details><summary>Answer</summary>

Annotate a bean method with @McpTool (and parameters with @McpToolParam) using the Spring AI MCP server starter.

</details>


### AI Engineering Day 12: Guardrails, security and production

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 45_

**G1954. Name the OWASP Top 10 for LLM Applications 2025.**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

Prompt injection, sensitive information disclosure, supply chain, data and model poisoning, improper output handling, excessive agency, system prompt leakage, vector and embedding weaknesses, misinformation, unbounded consumption.

</details>

**G1955. What is a guardrail?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

A check in code around the model: on input, on untrusted content, on output, on actions and on usage limits.

</details>

**G1956. Direct vs indirect prompt injection?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

Direct comes from the user's message; indirect is hidden in content the model reads, such as documents, web pages or tool results.

</details>

**G1957. Can prompt injection be fully prevented?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

No known fool-proof method; limit the damage with least privilege, code-enforced policies, output validation and approval.

</details>

**G1958. Why normalise input before phrase checks?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

To catch case, spacing and leetspeak variants such as "Ign0re   prev1ous".

</details>

**G1959. How do you include retrieved text safely in a prompt?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

Wrap it in markers as data, escape characters that could close the markers, flag suspicious text, and never let it decide actions.

</details>

**G1960. Why use the Luhn check when redacting cards?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

So random long numbers like order ids aren't redacted as cards.

</details>

**G1961. Where must PII always be redacted?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

In logs and traces; ideally before the model too when it doesn't need the value.

</details>

**G1962. What is improper output handling?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

Using model output downstream without validation or encoding, causing XSS, SQL injection or command execution.

</details>

**G1963. Why remove images to unknown hosts from model output?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

The browser fetches image URLs automatically, which can send conversation data to an attacker.

</details>

**G1964. What is a canary in a system prompt?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

A random marker whose appearance in output reveals that the system prompt is leaking.

</details>

**G1965. What is denial of wallet?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

Abuse that runs up your pay-per-token bill; stop it with size limits, rate limits, quotas and spend alerts.

</details>

**G1966. How does a token bucket work?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

It holds up to a capacity of tokens, refills at a steady rate, and each request takes its tokens or is rejected.

</details>

**G1967. Name four ways to cut LLM cost.**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

Shorter prompts, prompt caching, response caching and routing simple requests to smaller models.

</details>

**G1968. How do you bound worst-case latency?**  
`AI engineering · Day 12` · session 45
<details><summary>Answer</summary>

A timeout on each model call with a fallback (another model, cached or canned answer), plus streaming for perceived speed.

</details>


### AI Engineering Day 13: Fine-tuning vs RAG vs prompting

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 46_

**G1969. What does each lever change?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Prompting changes the instructions, RAG changes the knowledge seen at answer time, fine-tuning changes the model's weights.

</details>

**G1970. (Fine-tuning vs RAG vs prompting) Knowledge problem or behaviour problem: answers must reflect this week's price list?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Knowledge: use RAG or a live tool, not fine-tuning.

</details>

**G1971. Knowledge problem or behaviour problem: answers must always be valid JSON in a strict format?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Behaviour: prompting and structured output first, fine-tuning only if that still fails.

</details>

**G1972. What is the first step before choosing any lever?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Build an evaluation set from real traffic and measure a baseline.

</details>

**G1973. What is the cost of few-shot examples?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Their tokens are sent on every request, so each example must earn its place in the evaluation.

</details>

**G1974. Why not fine-tune on company documents?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Facts go stale, it can't cite, it can't respect permissions, recall is unreliable, and deletion needs retraining.

</details>

**G1975. Name four checks on fine-tuning data.**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Duplicates, output format matching production, labels in the allowed set, and no overlap with the test set.

</details>

**G1976. What is train/test leakage?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Test examples that also appear in training, making scores look better than real-world accuracy.

</details>

**G1977. SFT vs DPO?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

SFT learns from ideal answers; DPO learns from a preferred and a rejected answer for the same input.

</details>

**G1978. What is LoRA?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Parameter-efficient fine-tuning that trains small added weight matrices instead of all weights.

</details>

**G1979. What is distillation?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Training a small model on a large model's outputs to make it good at one task.

</details>

**G1980. How do you compute fine-tuning break-even?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

One-off cost divided by the saving per request, rounded up.

</details>

**G1981. What is overfitting?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Perfect on training data but fooled on new data because the model learned coincidences.

</details>

**G1982. How do you choose between options?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

Same evaluation set; apply quality and latency gates; choose the cheapest option that passes.

</details>

**G1983. Why are small evaluation sets risky?**  
`AI engineering · Day 13` · session 46
<details><summary>Answer</summary>

At 90% on 200 cases the margin is about plus or minus 4 points, so small differences are noise.

</details>


### AI Engineering Day 14: AI feature system design

_Source: [ai-engineering/revision/flashcards.md](../ai-engineering/revision/flashcards.md), session 46_

**G1984. What do you do before drawing boxes in an AI design?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Agree requirements and turn traffic into tokens, cost, storage and a latency budget.

</details>

**G1985. What are the two pipelines of a docs chatbot?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Ingestion (fetch, parse, chunk, embed, upsert, delete) and the query pipeline that answers each question.

</details>

**G1986. How does ingestion find what to re-embed?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Content hashes per document: new and changed are re-chunked and embedded, deleted ones are removed.

</details>

**G1987. Why replace a changed document's chunks atomically?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

So a question never sees both the old and new versions, or neither.

</details>

**G1988. Why rewrite follow-up questions?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

"What about laptops?" alone retrieves nothing useful; a stand-alone question carries the context.

</details>

**G1989. Why hybrid search for support docs?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Vectors catch paraphrases; keywords catch product codes and error messages; RRF combines them.

</details>

**G1990. When should the bot hand over to a human?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

When the customer asks, on sensitive topics, and after repeated weak answers, with a summary.

</details>

**G1991. What is an evidence threshold?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

A check that retrieval found strong enough sources before generating; otherwise clarify or hand over.

</details>

**G1992. What must an answer cache key include?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

The normalised question plus audience, language and document version.

</details>

**G1993. Why not answer order questions from the document index?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Personal data needs authenticated, narrow tools with the customer id from the session.

</details>

**G1994. Name four online quality signals.**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Thumbs up/down, handover rate, "I don't know" rate and sampled groundedness checks.

</details>

**G1995. What blocks a bad prompt or model change before release?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

A golden evaluation set run in CI as a gate.

</details>

**G1996. What does the bot do when the model provider is down?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Fall back to another model, then a search mode with article links, then static FAQ links and a contact form.

</details>

**G1997. In what order do you present the design in an interview?**  
`AI engineering · Day 14` · session 46
<details><summary>Answer</summary>

Requirements and numbers, architecture, ingestion, query pipeline and answer policy, guardrails, evaluation, scaling and cost.

</details>


## Step 5: Cloud and DevOps (207 cards)
> **In one line:** every Cloud and DevOps card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### Cloud and DevOps Day 1: Linux essentials

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 47_

**G1998. Which folders hold configuration, logs and installed apps on a typical Linux server?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

`/etc` for configuration, `/var/log` for logs, `/opt` or `/srv` for apps (plus `/tmp` for scratch and `/home` for users).

</details>

**G1999. What do the three octal digits in `chmod 640` mean?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

Owner rw (4+2), group r (4), others nothing; r = 4, w = 2, x = 1.

</details>

**G2000. (Linux essentials) Why can you list a folder but not open the files in it?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

You have `r` on the folder (list names) but not `x` (enter and reach the files).

</details>

**G2001. What modes does umask 022 give new files and folders?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

644 for files (666 minus 022) and 755 for folders (777 minus 022).

</details>

**G2002. SIGTERM vs SIGKILL?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

SIGTERM (15) is a polite request the app can catch and clean up after; SIGKILL (9) can't be caught and ends the process at once.

</details>

**G2003. What does Spring Boot do on SIGTERM?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

Graceful shutdown: stop accepting new requests, let running ones finish within `spring.lifecycle.timeout-per-shutdown-phase` (30 s by default), then close resources.

</details>

**G2004. Why must the service manager's stop timeout be longer than Spring's shutdown phase?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

Otherwise the manager sends SIGKILL in the middle of the graceful shutdown and cuts requests the app would have finished.

</details>

**G2005. What does "Address already in use" mean and how do you investigate?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

Another process listens on that address and port; `ss -ltnp 'sport = :8080'` shows its PID, then stop exactly that PID (SIGTERM first) or change the port.

</details>

**G2006. What's the difference between binding 127.0.0.1 and 0.0.0.0?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

127.0.0.1 accepts connections only from the same machine; 0.0.0.0 accepts them on every IPv4 address of the machine.

</details>

**G2007. How do you count and rank values in a log column?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

`awk '{print $1}' log | sort | uniq -c | sort -rn`; `uniq` only merges neighbours, so sort first.

</details>

**G2008. What are systemd's default `Restart=`, `RestartSec=` and start limit?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

`Restart=no`, `RestartSec=100ms`, and at most 5 starts in 10 s before the unit is marked failed.

</details>

**G2009. Why add `SuccessExitStatus=143` to a Spring Boot unit?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

A JVM stopped by SIGTERM exits with 143; this makes systemd treat a normal stop as clean.

</details>

**G2010. What does `set -euo pipefail` do in a script?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

Stops on any failing command (-e), on unset variables (-u), and on a failure anywhere in a pipeline (pipefail).

</details>

**G2011. The disk is "full" after you deleted a big log. Why?**  
`Cloud and DevOps · Day 1` · session 47
<details><summary>Answer</summary>

A process still has the deleted file open, so the space isn't freed until it closes it; truncate logs instead of deleting them.

</details>


### Cloud and DevOps Day 2: Git deep dive

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 47_

**G2012. What is a blob's id made from?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

The SHA-1 of `blob <size in bytes>`, a zero byte, and the file's bytes; the file name isn't part of it.

</details>

**G2013. What's inside a tree object?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

One entry per item in a folder: mode, name and the id of a blob or sub-tree, sorted by name.

</details>

**G2014. What does a commit object contain?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

The root tree id, parent commit ids, author and committer with timestamps, and the message.

</details>

**G2015. Why can't history be changed quietly in Git?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

Changing one byte changes the blob id, which changes every tree above it, the commit id, and every later commit.

</details>

**G2016. What is a branch on disk?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

A small file under `.git/refs/heads` holding one commit id.

</details>

**G2017. What is a detached HEAD?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

HEAD holding a commit id directly instead of naming a branch; new commits there belong to no branch.

</details>

**G2018. When is a merge a fast-forward?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

When your branch is an ancestor of the one you merge: Git just moves the pointer, no merge commit.

</details>

**G2019. What is the merge base?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

The best common ancestor of the two branch tips; a three-way merge compares both sides against it.

</details>

**G2020. What does rebase do to commit ids?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

It replays your commits on a new base, creating new commits with new ids.

</details>

**G2021. What is the golden rule of rebasing?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

Never rebase commits that others already have; on shared branches merge or revert instead.

</details>

**G2022. Why use `--force-with-lease` instead of `--force`?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

It refuses to overwrite the remote branch if someone else pushed since your last fetch.

</details>

**G2023. When does a merge conflict happen?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

When both sides changed the same lines differently compared with the merge base.

</details>

**G2024. reset --soft, --mixed, --hard?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

All move the branch back; soft keeps changes staged, mixed keeps them as edits, hard throws them away.

</details>

**G2025. How do you undo a commit that's already pushed?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

`git revert <id>`: a new commit that undoes it, without rewriting history.

</details>

**G2026. How many tests does `git bisect` need for 1,000 commits?**  
`Cloud and DevOps · Day 2` · session 47
<details><summary>Answer</summary>

About log₂(1,000) ≈ 10.

</details>


### Cloud and DevOps Day 3: Networking for developers

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 47_

**G2027. What does a cold HTTPS request pay for that a warm one doesn't?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

DNS (if not cached), the TCP handshake (1 RTT) and the TLS handshake (1 RTT for TLS 1.3, 2 for TLS 1.2); a reused connection pays only the request round trip.

</details>

**G2028. How many addresses does a /24 have, and a /16?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

2^8 = 256 and 2^16 = 65,536.

</details>

**G2029. Which IPv4 ranges are private (RFC 1918)?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

10.0.0.0/8, 172.16.0.0/12 (to 172.31.255.255) and 192.168.0.0/16.

</details>

**G2030. What does a DNS TTL control?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

How many seconds resolvers may cache the answer; a change is seen everywhere only after the old TTL expires.

</details>

**G2031. What should you do with DNS TTLs before a migration?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

Lower them (e.g. to 60 s) a day before, switch, then raise them again.

</details>

**G2032. How long does the JVM cache DNS answers by default?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

30 s for successful lookups (no security manager) and 10 s for failed ones.

</details>

**G2033. TCP vs UDP in one line each?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

TCP: connection, reliable ordered byte stream; UDP: independent datagrams, no connection, no delivery guarantee.

</details>

**G2034. What is an ephemeral port?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

The temporary local port the OS picks for an outgoing connection; Linux uses 32768–60999 by default.

</details>

**G2035. Connection refused vs connect timed out?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

Refused: the host answered but nothing listens on the port; timed out: no answer, usually a firewall dropping packets or a dead host.

</details>

**G2036. What does a TLS client check on a certificate?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

The hostname is in its names, every certificate in the chain is within its dates, each is signed by the next, and the chain ends at a trusted root.

</details>

**G2037. Why must every client have connect and read timeouts?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

Without them one slow or silent dependency holds threads forever and the whole service stops responding.

</details>

**G2038. How do you size a connection pool?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

Little's law: connections in use = requests per second × time each holds a connection; add headroom and respect the database's limit.

</details>

**G2039. What do 502, 503 and 504 from a proxy usually mean?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

502: the upstream broke the connection or sent garbage; 503: no healthy upstream or load shedding; 504: the upstream was too slow.

</details>

**G2040. Why prefer least outstanding requests over round robin?**  
`Cloud and DevOps · Day 3` · session 47
<details><summary>Answer</summary>

It stops sending requests to a slow server because that server's outstanding count stays high.

</details>


### Cloud and DevOps Day 4: Docker fundamentals

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 48_

**G2041. Image vs container?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

An image is a read-only stack of layers plus settings; a container is a process started from an image with its own writable layer on top.

</details>

**G2042. (Docker fundamentals) What is a layer and how is it named?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

A tar of the filesystem changes one build step made, named by the SHA-256 of its bytes; identical layers are stored and transferred once.

</details>

**G2043. Does `RUN rm big.tar` in a later step make the image smaller?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

No: it only adds a whiteout; the bytes stay in the earlier layer. Delete in the same RUN or use a multi-stage build.

</details>

**G2044. When does Docker re-run a build step?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

When the step or anything before it changed (for COPY, the copied files' contents); the first changed step and every step after it re-run.

</details>

**G2045. What order should a Spring Boot Dockerfile copy things in?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

pom.xml, then download dependencies, then src, then package, so code changes don't re-download dependencies.

</details>

**G2046. What are Spring Boot's four default jar layers?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

dependencies, spring-boot-loader, snapshot-dependencies and application, copied in that order.

</details>

**G2047. How do you extract the layers?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

`java -Djarmode=tools -jar app.jar extract --layers --destination extracted`.

</details>

**G2048. Why use a multi-stage build?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

Build with Maven and a JDK in one stage and ship only a JRE plus the app in the last: smaller, safer, faster to pull.

</details>

**G2049. ENTRYPOINT vs CMD?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

ENTRYPOINT is the program; CMD gives default arguments that `docker run image args` replace.

</details>

**G2050. Why use the exec form of ENTRYPOINT?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

The shell form runs under /bin/sh -c, which doesn't pass signals, so Java never gets SIGTERM and every stop ends in SIGKILL.

</details>

**G2051. What does `docker stop` do?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

Sends SIGTERM to process 1, then SIGKILL after the grace period (10 s by default for Linux containers; change with --time or --stop-timeout).

</details>

**G2052. Exit codes 137 and 143?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

137 = 128 + 9, killed by SIGKILL (grace period over or OOM killer); 143 = 128 + 15, ended by SIGTERM.

</details>

**G2053. How big is the JVM's default max heap in a container?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

MaxRAMPercentage = 25% of the container's memory limit (UseContainerSupport is on by default).

</details>

**G2054. Java heap space OutOfMemoryError vs OOMKilled?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

The first is the heap full inside a running JVM; OOMKilled means heap plus non-heap passed the container limit and the kernel killed the process with no log.

</details>

**G2055. Why deploy by version tag or digest, not latest?**  
`Cloud and DevOps · Day 4` · session 48
<details><summary>Answer</summary>

Tags like latest move; a version, commit tag or sha256 digest always means the same image, so you know what runs and can roll back.

</details>


### Cloud and DevOps Day 5: Docker Compose, volumes, networking and image security

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 48_

**G2056. How do services in a Compose project find each other?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

Compose creates <project>_default and every service resolves the others by service name through Docker's internal DNS.

</details>

**G2057. What does localhost mean inside a container?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

That container itself, so `localhost:5432` from the app doesn't reach the db service; use `db:5432`.

</details>

**G2058. Does a container need `ports:` to be reached by another container?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

No: containers on a shared network use the container port directly; `ports:` only opens a host port.

</details>

**G2059. What are the three depends_on conditions?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

service_started (container started), service_healthy (health check passed), service_completed_successfully (exited with 0).

</details>

**G2060. Docker HEALTHCHECK defaults?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

Interval 30 s, timeout 30 s, start period 0 s, start interval 5 s, retries 3; failures in the start period don't count.

</details>

**G2061. What survives `docker compose down`?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

Named volumes and external resources; containers and the default network are removed. `down -v` also deletes named volumes.

</details>

**G2062. Why do anonymous volumes "lose" data?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

They get random names, so the next `up` after `down` creates new ones instead of reattaching the old ones.

</details>

**G2063. Named volume vs bind mount?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

A named volume is Docker-managed and outlives containers; a bind mount maps a host folder and depends on its path and permissions.

</details>

**G2064. ${VAR:-d} vs ${VAR-d}?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

:- uses d if VAR is unset or empty; - uses d only if VAR is unset.

</details>

**G2065. Which wins: a shell variable or .env?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

The shell variable; .env feeds interpolation only and is the fallback.

</details>

**G2066. Where do Compose secrets appear in the container?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

As files at /run/secrets/<name>; Spring can read them with `spring.config.import=optional:configtree:/run/secrets/`.

</details>

**G2067. Name the main container hardening settings.**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

Non-root user, read_only with tmpfs, cap_drop ALL, no-new-privileges, memory and pid limits, no privileged mode, no Docker socket.

</details>

**G2068. Why pin images by digest?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

A tag can be moved; a digest is the SHA-256 of the content, so you run exactly the image you tested.

</details>

**G2069. What should a CI scan gate fail on?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

Fixable CRITICAL and HIGH findings; track the rest with owners and review dates.

</details>

**G2070. Why compare versions numerically?**  
`Cloud and DevOps · Day 5` · session 48
<details><summary>Answer</summary>

As strings 2.9.10 looks newer than 2.10.1, which would hide a vulnerable library.

</details>


### Cloud and DevOps Day 6: Kubernetes core

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 48_

**G2071. What does "desired state" mean in Kubernetes?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

You store what you want (e.g. 3 replicas) in the API server; controllers keep reconciling the actual state until it matches.

</details>

**G2072. What happens when you delete a pod owned by a ReplicaSet?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

The ReplicaSet creates a replacement; to remove it, change the Deployment's replicas.

</details>

**G2073. What is a Pod?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

One or more containers sharing an IP, ports and volumes, scheduled together; disposable, never created bare in production.

</details>

**G2074. Name the six label selector forms.**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

k=v, k!=v (missing counts as different), k in (a,b), k notin (a,b) (missing counts), k (exists), !k (doesn't exist).

</details>

**G2075. Deployment vs ReplicaSet?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

A ReplicaSet keeps N pods of one template; a Deployment creates a ReplicaSet per template version and moves pods between them for rollouts and rollbacks.

</details>

**G2076. maxSurge and maxUnavailable defaults and rounding?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

Both 25%; surge rounds up, unavailable rounds down (so 3 replicas allow 1 extra and 0 unavailable).

</details>

**G2077. How many old ReplicaSets does a Deployment keep?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

revisionHistoryLimit, 10 by default.

</details>

**G2078. What does a Service do?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

Gives a stable virtual IP and DNS name to the ready pods matching its selector and spreads connections across them.

</details>

**G2079. port vs targetPort?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

port is what clients call on the Service; targetPort is the container's port the traffic is sent to.

</details>

**G2080. Service types?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

ClusterIP (inside, default), NodePort (30000–32767 on every node), LoadBalancer (cloud LB), headless (pod IPs), ExternalName (CNAME).

</details>

**G2081. Full DNS name of a Service?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

name.namespace.svc.cluster.local (short name works within the same namespace).

</details>

**G2082. How does Ingress Prefix matching work?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

Element by element on /: /foo/bar matches /foo/bar/baz but not /foo/barbaz; longest match wins, then Exact over Prefix.

</details>

**G2083. How do pods see ConfigMap changes?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

Env vars only after a restart; mounted files eventually; subPath mounts never.

</details>

**G2084. Are Secrets encrypted?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

Not by default: base64 in etcd, unencrypted; use encryption at rest, RBAC and an external secret manager.

</details>

**G2085. Why prefer `kubectl apply` of files in Git over `kubectl scale` or `set image`?**  
`Cloud and DevOps · Day 6` · session 48
<details><summary>Answer</summary>

The next apply of the file silently reverts imperative changes; Git stays the single truth.

</details>


### Cloud and DevOps Day 7: Kubernetes in production

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 49_

**G2086. Startup vs readiness vs liveness probe?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

Startup: finished starting (others wait); readiness: should get traffic (failure removes from endpoints); liveness: stuck (failure restarts).

</details>

**G2087. Probe defaults?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

periodSeconds 10, timeoutSeconds 1, failureThreshold 3, successThreshold 1, initialDelaySeconds 0.

</details>

**G2088. Why must liveness never check the database?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

A database blip would restart every pod at once and turn a small outage into a big one.

</details>

**G2089. How does a startup probe help a slow starter?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

It gives a big budget (period × threshold) only to startup; liveness doesn't count misses until it passes.

</details>

**G2090. Requests vs limits?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

Requests are reserved for scheduling; limits cap usage: CPU is throttled, memory over the limit is OOMKilled (137).

</details>

**G2091. QoS classes?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

Guaranteed (requests = limits everywhere), Burstable (some set), BestEffort (none); BestEffort is evicted first.

</details>

**G2092. HPA formula?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

desired = ceil(current × currentMetric ÷ target), skipped within a 0.1 tolerance, clamped to min/max.

</details>

**G2093. How does the HPA scale down?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

It uses the highest recommendation from the last 300 s (stabilisation window); scale-up has no window.

</details>

**G2094. CPU utilisation in an HPA is relative to what?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

The pods' CPU requests, so requests must be set.

</details>

**G2095. What happens to a rollout whose new pods never become ready?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

It stalls with old pods serving; after progressDeadlineSeconds (600) it's marked failed; roll back.

</details>

**G2096. Why a preStop sleep?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

Endpoint removal and SIGTERM happen at the same time; sleeping 5–10 s lets traffic stop arriving before the app stops accepting.

</details>

**G2097. Default termination grace period?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

30 seconds; it must cover preStop plus the app's shutdown.

</details>

**G2098. CrashLoopBackOff back-off?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

10 s, 20 s, 40 s … capped at 300 s; reset after 10 minutes of running fine.

</details>

**G2099. First commands for a crash loop?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

kubectl logs <pod> --previous and kubectl describe pod (exit code, reason, events).

</details>

**G2100. What does a PodDisruptionBudget protect against?**  
`Cloud and DevOps · Day 7` · session 49
<details><summary>Answer</summary>

Voluntary disruptions (drains, upgrades) taking too many pods at once; not node crashes.

</details>


### Cloud and DevOps Day 8: CI/CD

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 49_

**G2101. CI vs continuous delivery vs continuous deployment?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

CI builds and tests every change; delivery keeps every change releasable with a manual go; deployment releases every passing change automatically.

</details>

**G2102. What sets a parallel pipeline's duration?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

The critical path: the longest chain of dependent jobs; speeding up jobs off it gains nothing.

</details>

**G2103. How does GitHub Actions pick a cache?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

Exact key first; otherwise the newest entry matching the key as a prefix, then each restore key in order; a new entry is saved under the exact key after a miss or partial restore.

</details>

**G2104. What should a Maven cache key contain?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

OS, tool and `hashFiles('**/pom.xml')`; cache `~/.m2/repository`, not `target/`.

</details>

**G2105. When are unused GitHub Actions caches evicted?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

After 7 days without access, and when the repository goes over its cache limit (10 GB by default).

</details>

**G2106. Typical testing gates?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

All tests pass, coverage floor and maximum drop, no fixable CRITICAL/HIGH vulnerabilities, static-analysis findings, smoke tests after deploy.

</details>

**G2107. Why build once and promote?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

Production then runs exactly the image that passed every test; rebuilding can change dependencies or base images.

</details>

**G2108. How should images be tagged for deploys?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

By commit SHA (or version), deployed by digest; never `latest`.

</details>

**G2109. Jenkins `post` conditions?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

always, success, failure, unstable, changed, fixed, regression, aborted, cleanup (among others).

</details>

**G2110. Rolling vs blue-green vs canary?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

Rolling replaces pods gradually; blue-green switches all traffic to a fully started copy; canary shifts growing traffic while comparing metrics and rolls back automatically.

</details>

**G2111. Canary abort rule from the note?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

Abort when the canary error rate is above ratio × baseline and above an absolute floor; otherwise continue to the next step.

</details>

**G2112. How do pipelines get cloud access safely?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

OIDC federation to a short-lived, scoped role (`id-token: write`), not stored access keys.

</details>

**G2113. Three GitHub Actions hardening steps?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

Read-only default `permissions`, actions pinned to commit SHAs, no secrets for fork pull requests (beware `pull_request_target`).

</details>

**G2114. What does a `concurrency` group do?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

Only one run per group at a time; others queue, or older ones are cancelled with `cancel-in-progress`.

</details>

**G2115. The four DORA metrics?**  
`Cloud and DevOps · Day 8` · session 49
<details><summary>Answer</summary>

Deployment frequency, lead time for changes, change failure rate, time to restore service.

</details>


### Cloud and DevOps Day 9: Cloud fundamentals with AWS

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 49_

**G2116. Region vs Availability Zone?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

A Region is a geographic area; AZs are isolated data centres inside it with separate power and networking, joined by fast private links.

</details>

**G2117. How do parallel copies and series components combine?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

Parallel copies multiply unavailability (1 - (1 - a)^n); components in series multiply availability.

</details>

**G2118. Shared responsibility in one sentence?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

AWS secures the cloud (facilities, hardware, hypervisor, managed internals); you secure what's in it (data, IAM, network rules, EC2 OS, configuration).

</details>

**G2119. IAM evaluation order?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

Default deny; an explicit Deny in any applicable policy wins; otherwise an applicable Allow grants access.

</details>

**G2120. Which ARN does s3:ListBucket need?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

The bucket ARN (`arn:aws:s3:::bucket`); object actions such as GetObject use `arn:aws:s3:::bucket/*`.

</details>

**G2121. User vs role?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

A user has long-term credentials; a role is assumed and gives temporary STS credentials; workloads and CI should use roles.

</details>

**G2122. Subnet size limits and reserved addresses?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

/16 to /28; the first four and the last address of each subnet are reserved (5 in total).

</details>

**G2123. What makes a subnet public?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

Its route table sends 0.0.0.0/0 to an internet gateway; private subnets go out through a NAT gateway, if at all.

</details>

**G2124. Security group vs network ACL?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

Security groups are stateful allow-lists on interfaces; NACLs are stateless, numbered allow and deny rules on subnets, lowest number first.

</details>

**G2125. EC2 purchase options?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

On-Demand, Savings Plans or Reserved Instances (1 or 3 year commitment), and Spot (cheap, two-minute interruption notice).

</details>

**G2126. S3 consistency and upload size?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

Strong read-after-write for PUT and DELETE of objects; one PUT up to 5 GB, multipart upload for larger objects.

</details>

**G2127. RDS Multi-AZ vs read replica?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

Multi-AZ: synchronous standby for automatic failover, serves no traffic; read replica: asynchronous copy for reads, can lag.

</details>

**G2128. Instances per AZ to survive losing one of n AZs?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

ceil(need ÷ (n - 1)) per AZ; for 12: 12 each over 2 AZs (24), 6 each over 3 (18).

</details>

**G2129. How does a Spring Boot app get AWS credentials?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

From its compute role (instance profile, task role, Pod Identity or IRSA) through the SDK's default credentials provider chain.

</details>

**G2130. The six Well-Architected pillars?**  
`Cloud and DevOps · Day 9` · session 49
<details><summary>Answer</summary>

Operational excellence, security, reliability, performance efficiency, cost optimization, sustainability.

</details>


### Cloud and DevOps Day 10: Serverless and managed services

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 50_

**G2131. What is a Lambda cold start?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Creating a new execution environment: loading code, starting the runtime and running init code before the first request.

</details>

**G2132. How many requests does one Lambda execution environment handle at once?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

One; overlapping requests need separate environments.

</details>

**G2133. Lambda memory, timeout and payload limits?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

128 MB to 10,240 MB; timeout default 3 s, up to 1,800 s; 6 MB each way synchronous, 1 MB asynchronous.

</details>

**G2134. Lambda concurrency formula and default limit?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Requests per second × duration in seconds; 1,000 per Region by default, shared by all functions.

</details>

**G2135. How do you cut Java cold starts on Lambda?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

SnapStart, init work outside the handler, fewer beans, more memory, provisioned concurrency for hot paths.

</details>

**G2136. SQS visibility timeout default and maximum?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

30 seconds default, up to 12 hours.

</details>

**G2137. SQS retention and message size?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

4 days by default, up to 14 days; messages up to 1 MiB.

</details>

**G2138. Standard vs FIFO queue?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Standard: at-least-once, best-effort order, huge throughput. FIFO: strict order per group, exactly-once processing, limited throughput.

</details>

**G2139. When does a message go to the dead-letter queue?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

After it has been received maxReceiveCount times without being deleted.

</details>

**G2140. Why must queue consumers be idempotent?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Delivery is at least once and slow processing past the visibility timeout causes redelivery, so the same message can be handled twice.

</details>

**G2141. SNS vs SQS?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

SNS pushes each message to every subscriber (fan-out, filter policies); SQS holds messages for one consumer to pull and delete.

</details>

**G2142. API Gateway REST limits to remember?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Integration timeout 29 s by default, 10 MB payload, 10,000 rps default account throttle, token bucket throttling with 429s.

</details>

**G2143. How should work longer than 29 seconds be exposed?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Asynchronously: return 202 with a job id, queue the work, let the client poll or get a callback.

</details>

**G2144. How should an SQS visibility timeout relate to a Lambda consumer's timeout?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Well above it (several times), so messages aren't redelivered while a batch is still running.

</details>

**G2145. When are containers better than Lambda?**  
`Cloud and DevOps · Day 10` · session 50
<details><summary>Answer</summary>

Steady high traffic, strict latency without cold starts, work over 30 minutes, heavy pooled database access, existing Spring platforms.

</details>


### Cloud and DevOps Day 11: Infrastructure as code with Terraform

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 50_

**G2146. Declarative vs imperative infrastructure?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

Declarative describes the end state and the tool computes the steps (idempotent); imperative lists steps that may break when rerun.

</details>

**G2147. What does Terraform state hold?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

Bindings from resource addresses to real object IDs and their last known attributes, plus outputs and dependencies.

</details>

**G2148. Why is state sensitive?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

It stores attribute values, including secrets, in plain text.

</details>

**G2149. How is state locking enabled on the S3 backend today?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

`use_lockfile = true`; DynamoDB-based locking is deprecated.

</details>

**G2150. What does terraform plan do by default?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

Refreshes state from real objects, compares with configuration and lists actions without changing anything.

</details>

**G2151. Plan symbols?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

`+` create, `~` update in place, `-/+` replace (destroy and create), `-` destroy.

</details>

**G2152. How is a replacement counted in the plan summary?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

As one to add and one to destroy.

</details>

**G2153. What does -detailed-exitcode return?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

0 no changes, 1 error, 2 changes present.

</details>

**G2154. Why save a plan with -out?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

So apply performs exactly the reviewed changes.

</details>

**G2155. count vs for_each?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

count addresses by index (removing a middle item shifts later ones); for_each addresses by key (only the removed item changes).

</details>

**G2156. How do you rename or refactor addresses without recreating resources?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

`moved` blocks (or `terraform state mv`).

</details>

**G2157. How do you bring an existing resource under Terraform?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

A matching resource block plus an `import` block with the real ID, then plan until clean.

</details>

**G2158. What does create_before_destroy do?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

Creates the replacement first, then destroys the old object, avoiding downtime (names must be unique).

</details>

**G2159. Does prevent_destroy protect against deleting the resource block?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

No; removing the configuration destroys it anyway, so add cloud-side deletion protection too.

</details>

**G2160. How should Terraform run in CI?**  
`Cloud and DevOps · Day 11` · session 50
<details><summary>Answer</summary>

PR: fmt, validate, scan, plan posted; merge: plan -out, approval, apply the saved plan with an OIDC role; nightly drift plan.

</details>


### Cloud and DevOps Day 12: Observability in the cloud

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 50_

**G2161. The four golden signals?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

Latency, traffic, errors, saturation.

</details>

**G2162. RED and USE?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

RED for request services: rate, errors, duration. USE for resources: utilisation, saturation, errors.

</details>

**G2163. Prometheus metric types?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

Counter (only up, resets on restart), gauge (any value), histogram (cumulative buckets plus _sum and _count), summary (client-side quantiles, not aggregatable).

</details>

**G2164. How does Prometheus collect metrics?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

It pulls (scrapes) HTTP endpoints such as /actuator/prometheus; pushing goes through a gateway.

</details>

**G2165. Why rate() before sum()?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

rate() handles counter resets per series; summing raw counters first mixes resets and breaks the result.

</details>

**G2166. How does histogram_quantile estimate a percentile?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

Finds the bucket containing the rank and interpolates linearly inside it; in the +Inf bucket it returns the highest finite bound.

</details>

**G2167. What is cardinality?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

The number of unique label combinations; each is a time series, so unbounded labels like user IDs explode storage and cost.

</details>

**G2168. What does a W3C traceparent header contain?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

Version, a 16-byte trace ID, the 8-byte parent span ID, and flags (sampled).

</details>

**G2169. What is self time in a trace?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

A span's duration minus its children's; where the time is actually spent.

</details>

**G2170. What does the OpenTelemetry Collector do?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

Receives telemetry (OTLP and others), processes it (batching, attributes, scrubbing, sampling) and exports it to backends.

</details>

**G2171. Head vs tail sampling?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

Head decides at the start (cheap, blind to errors); tail decides after the trace ends (keeps errors and slow traces, needs buffering).

</details>

**G2172. How big is a 99.9% error budget over 30 days?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

0.1%, about 43.2 minutes of total outage.

</details>

**G2173. SRE workbook burn-rate starting points?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

Page at 14.4 over 1 h (with a 5 m short window) and 6 over 6 h; ticket at 1 over 3 days.

</details>

**G2174. How do you enable JSON logs in Spring Boot?**  
`Cloud and DevOps · Day 12` · session 50
<details><summary>Answer</summary>

`logging.structured.format.console` set to `ecs`, `gelf` or `logstash`.

</details>


### Cloud and DevOps Day 13: Cloud cost, security and reliability

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 51_

**G2175. Biggest quick wins on a cloud bill?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Turn idle and non-production resources off outside hours, rightsize from metrics, VPC endpoints instead of NAT for AWS traffic, retention on logs and snapshots; commit only after that.

</details>

**G2176. How much should a Savings Plan cover?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Only the steady baseline: a committed unit pays off only if it is used in more of the hours than the discounted price ratio.

</details>

**G2177. What notice does a Spot Instance get?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

A two-minute interruption notice before it is stopped or terminated.

</details>

**G2178. What must you do before tags show up in billing?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Activate them as cost allocation tags.

</details>

**G2179. What can AWS Budgets alert on?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Actual and forecasted spend against a threshold.

</details>

**G2180. Why use an S3 gateway endpoint?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

S3 traffic stays off the NAT gateway, avoiding its per-GB processing charge; gateway endpoints have no additional charge.

</details>

**G2181. Name the Well-Architected security design principles.**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Strong identity foundation, traceability, security at all layers, protect data in transit and at rest, keep people away from data, prepare for security events.

</details>

**G2182. Why roles instead of access keys?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Roles give short-lived credentials that rotate automatically; keys are long-lived and leak through code, logs and laptops.

</details>

**G2183. How do you shrink an over-broad role?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Use IAM last-accessed data or Access Analyzer policy generation from CloudTrail activity, remove unused actions (destructive and `iam:` first), and check for rare jobs.

</details>

**G2184. What is envelope encryption?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

A data key encrypts the data; a KMS key encrypts the data key, which is stored beside the data.

</details>

**G2185. Why add jitter to backoff?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Without it, clients that failed together retry together and overload the recovering service again.

</details>

**G2186. How do retries multiply across layers?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Each layer multiplies the calls below it: 3 layers with 1 call plus 2 retries each give up to 27 calls per request.

</details>

**G2187. Circuit breaker states?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Closed (calls pass, failures counted), open (fail fast for a wait time), half-open (a trial call: success closes, failure re-opens).

</details>

**G2188. RTO vs RPO?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

RTO is the maximum acceptable downtime; RPO is the maximum acceptable time since the last recovery point (data loss).

</details>

**G2189. The four DR strategies?**  
`Cloud and DevOps · Day 13` · session 51
<details><summary>Answer</summary>

Backup and restore, pilot light, warm standby, multi-site active/active, from cheapest and slowest to most expensive and fastest.

</details>


### Cloud and DevOps Day 14: Deploying a Spring Boot service end to end

_Source: [cloud-devops/revision/flashcards.md](../cloud-devops/revision/flashcards.md), session 51_

**G2190. Which Spring Boot property source wins?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Later sources override earlier ones: config files (profile over default, outside the jar over inside), then OS environment variables, system properties, SPRING_APPLICATION_JSON, command-line arguments.

</details>

**G2191. How do you turn a property name into an environment variable?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Replace dots with underscores, remove dashes, upper-case: `spring.main.log-startup-info` becomes `SPRING_MAIN_LOGSTARTUPINFO`.

</details>

**G2192. Where are Spring Boot's Kubernetes probes?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

`/actuator/health/liveness` and `/actuator/health/readiness` (health groups), ideally on a separate management port.

</details>

**G2193. What goes in liveness, and what doesn't?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Only the app's own health; never external dependencies like the database, or one blip restarts every pod.

</details>

**G2194. The shutdown budget?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

`preStop` sleep + Spring's `timeout-per-shutdown-phase` + JVM exit time must fit in `terminationGracePeriodSeconds` (default 30 s).

</details>

**G2195. Is graceful shutdown on by default in Spring Boot?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Yes, for Tomcat, Jetty and Reactor Netty; set the timeout with `spring.lifecycle.timeout-per-shutdown-phase`.

</details>

**G2196. Spring Boot's default jar layers, in order?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

dependencies, spring-boot-loader, snapshot-dependencies, application; extract with `java -Djarmode=tools -jar app.jar extract --layers`.

</details>

**G2197. How do pods get AWS permissions without keys?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

EKS Pod Identity (or IRSA): the service account maps to a narrow IAM role with short-lived credentials.

</details>

**G2198. How do you size replicas?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Load-test one pod at the latency target, plan at about 70%, make it survive losing one AZ, then set HPA min and max.

</details>

**G2199. What is the connection budget?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

(HPA max + rollout surge) × pool size must fit the database's usable connections.

</details>

**G2200. Why GitOps for deployment?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Every deploy is a reviewed commit, the cluster is reconciled to Git, drift is reverted, rollback is `git revert`.

</details>

**G2201. What is expand and contract?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Add new schema first, deploy code that works with both, backfill, switch, and drop the old only after the rollback window.

</details>

**G2202. Why can't you rename a column in one release?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Old pods still running mid-rollout (or after a rollback) need the old column and fail.

</details>

**G2203. What makes a go-live NO-GO?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Any failed blocking item (SLO alerts, runbooks, load test, rollback, restore, on-call), or too many small gaps by the agreed rule.

</details>

**G2204. What's the day-2 first move after a bad deploy?**  
`Cloud and DevOps · Day 14` · session 51
<details><summary>Answer</summary>

Roll back through Git (revert the tag bump) or the canary abort, then investigate.

</details>


## Step 6: Low-level design (441 cards)
> **In one line:** every Low-level design card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### LLD Day 1: How to Approach an LLD (Machine Coding) Round

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 52_

**G2205. What is the difference between LLD and HLD?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

HLD picks servers, databases, queues and how they talk; LLD designs the classes, methods and data inside one service.

</details>

**G2206. What do you do in the first five minutes?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Ask about users, actions, rules, scale and concurrency, and write the agreed requirements plus what is out of scope.

</details>

**G2207. How do you find the classes?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Nouns with data become entities (records), verbs become methods, and rules that may change become interfaces.

</details>

**G2208. When do you use a record instead of a class?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

For immutable data with no behaviour beyond simple derived values: `Room`, `Booking`, `Money`.

</details>

**G2209. Should `Booking` hold a `Room` object or a room id?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

An id keeps records small and avoids stale copies; hold the object when you often need its fields and it never changes.

</details>

**G2210. When should a method throw, and when return `Optional`?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Throw for caller mistakes (invalid input); return `Optional` or a result for normal business outcomes ("no room").

</details>

**G2211. What is an invariant? Give one here.**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

A rule that must always hold: no two bookings of one room overlap. Only `BookingService.book` creates bookings, so it is enforced in one place.

</details>

**G2212. Why half-open intervals?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

`[start, end)` makes back-to-back meetings not clash and makes lengths simply `end - start`.

</details>

**G2213. How do you show extensibility?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Point to an interface (`RoomPicker`) and show that a new rule is a new class, with no change to the service.

</details>

**G2214. How do you test without JUnit in an interview?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

A `main` with named checks per requirement, printing pass/fail; mention that in real code these become JUnit tests.

</details>

**G2215. What is mutation testing?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Changing the code slightly on purpose; good tests fail. Tools such as PIT do it automatically in real projects.

</details>

**G2216. How do you manage time if you are behind?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Get one happy path working end to end, then add edge cases; say clearly what is left and how you would do it.

</details>

**G2217. How detailed should the class diagram be?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Main classes, key fields and methods, and relationships; skip getters and obvious details.

</details>

**G2218. How do you make the clash check faster?**  
`Low-level design · Day 1` · session 52
<details><summary>Answer</summary>

Keep bookings per room in a `TreeMap` by start time and check only the neighbours of the new interval: O(log n).

</details>


### LLD Day 2: OOP and SOLID Applied in an LLD Round

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 52_

**G2219. Explain SRP with a real example.**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

An `OrderManager` that prices, charges, saves and emails has four reasons to change; split it into a calculator, payment methods, a repository and a mailer, coordinated by a thin service.

</details>

**G2220. How does OCP show up in code?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

As an interface with several implementations chosen at run time; adding a feature adds a class instead of editing an `if`-chain.

</details>

**G2221. Give an LSP violation that compiles.**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

A wallet subclass that throws on low balance when the interface promises a `Declined` result; or `Square extends Rectangle`.

</details>

**G2222. (OOP and SOLID Applied in an LLD Round) What is ISP and why does it matter?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

Clients should not depend on methods they do not use; fat interfaces force fake implementations that throw.

</details>

**G2223. DIP vs dependency injection?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

DIP is the principle (depend on abstractions); injection is the technique (pass the dependency in).

</details>

**G2224. Composition or inheritance for payment methods with cashback?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

Composition: a `PaymentMethod` plus a `DiscountRule` (or a decorator), not a subclass per combination.

</details>

**G2225. Why make `Item` a record?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

It is immutable data with value equality; its compact constructor validates once.

</details>

**G2226. How do you stop callers adding items after payment?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

Keep the list private, expose a read-only view, and check status inside `add`.

</details>

**G2227. Why use a sealed interface for the payment result?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

The compiler checks that the `switch` handles every case, and the type documents that "declined" is normal.

</details>

**G2228. Where do you create the concrete objects?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

In one place, the composition root (`main`, a factory, or a DI container).

</details>

**G2229. How do you test a service that sends emails?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

Inject a recording fake and assert on what it recorded.

</details>

**G2230. When is an interface overkill?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

When there is one implementation, no fake needed for tests, and no change expected.

</details>

**G2231. What does "closed for modification" really mean?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

Existing, tested code does not need edits for the new feature; it does not mean the code can never change.

</details>

**G2232. What is a fragile base class?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

A parent whose internal change breaks subclasses that depended on its behaviour.

</details>

**G2233. How does SOLID relate to design patterns?**  
`Low-level design · Day 2` · session 52
<details><summary>Answer</summary>

Patterns are ready-made applications of SOLID: strategy (OCP, DIP), adapter (ISP), decorator (OCP, SRP).

</details>


### LLD Day 3: Design Patterns for LLD Rounds (and When to Use Each)

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 52_

**G2234. Factory vs builder?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

A factory chooses *which* class to create; a builder controls *how* one complex object is assembled and validated.

</details>

**G2235. Why is an enum the best singleton in Java?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

The JVM guarantees one instance, thread-safe creation, and protection against reflection and serialization copies.

</details>

**G2236. Decorator vs inheritance?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Decorators combine at run time in any order; inheritance would need a subclass per combination.

</details>

**G2237. Observer: push or pull?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Push sends the changed data to listeners (`changed(o, from, to)`); pull sends a signal and listeners read what they need. Push is simpler; pull avoids sending large data.

</details>

**G2238. How do you avoid `ConcurrentModificationException` in an observer?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Iterate over a copy (`List.copyOf`) or use `CopyOnWriteArrayList`.

</details>

**G2239. Where does chain of responsibility appear in real Java frameworks?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Servlet filters, Spring Security filter chains, logging handlers.

</details>

**G2240. How would you add redo to the command example?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

A redo stack: undo pushes the command there, redo pops and re-executes, any new command clears it.

</details>

**G2241. When would you use an enum instead of state classes?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

When states have no behaviour and transitions fit in a table.

</details>

**G2242. What is the risk of a singleton in tests?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Shared state leaks between tests; ids and caches depend on test order.

</details>

**G2243. What pattern is `Comparator` in `list.sort(cmp)`?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Strategy: the sorting algorithm is fixed, the comparison is pluggable.

</details>

**G2244. What pattern is `java.io.BufferedInputStream`?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Decorator: it wraps any `InputStream` and adds buffering.

</details>

**G2245. What pattern is `Runnable` submitted to an executor?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Command: an action packaged as an object to run later.

</details>

**G2246. How do you make a builder enforce required fields at compile time?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

A step builder: each step returns an interface that only offers the next required step.

</details>

**G2247. Which pattern for "send email, SMS and push when an order ships"?**  
`Low-level design · Day 3` · session 52
<details><summary>Answer</summary>

Observer, with one listener per channel.

</details>


### LLD Day 4: UML and Modelling Relationships

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 53_

**G2248. Aggregation vs composition?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Both are "has-a". In composition the whole creates and owns the parts and they die with it; in aggregation parts exist independently and can be shared or moved.

</details>

**G2249. Association vs dependency?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Association is a lasting reference (a field); dependency is temporary use (a parameter or local).

</details>

**G2250. How do you show an interface in a class diagram?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

`<<interface>>` on the class, and a dashed line with a hollow triangle from the implementer.

</details>

**G2251. What does `0..*` mean?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Zero or more; `1..*` means at least one.

</details>

**G2252. How do you implement many-to-many in Java?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Collections on both sides kept in sync by one method, or a link (association) class stored on both sides or in a registry.

</details>

**G2253. When do you need an association class?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

When the link has its own data, such as a grade, a date or a quantity.

</details>

**G2254. How do you enforce composition in Java?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Private constructor for the part, created only by the owner, final back-reference, no public way to move it.

</details>

**G2255. Why prefer one-directional associations?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Fewer references to keep consistent and fewer cycles.

</details>

**G2256. What is a sequence diagram used for in an interview?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

To explain the order of calls in a use case and to find missing methods or classes.

</details>

**G2257. What does a state diagram add?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

It lists every allowed transition, which turns directly into tests for allowed and forbidden moves.

</details>

**G2258. Is `Car` → `Wheel` composition or aggregation?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

It depends on the requirements: in a car-rental system wheels are part of the car (composition); in a tyre-shop system wheels move between cars (aggregation).

</details>

**G2259. What does the `#` symbol mean?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Protected visibility.

</details>

**G2260. How do you show a static method?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Underlined in classic UML; in mermaid, a `$` after the method.

</details>

**G2261. What does navigability mean?**  
`Low-level design · Day 4` · session 53
<details><summary>Answer</summary>

Which object can reach the other; an arrowhead shows the direction you can traverse.

</details>


### LLD Day 5: Concurrency in LLD (Thread-Safe Designs, Locks, Booking Races)

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 53_

**G2262. What is a race condition?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

A bug where the result depends on thread timing, such as two threads both seeing a seat as free.

</details>

**G2263. `synchronized` vs `ReentrantLock`?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Both give mutual exclusion and visibility. `ReentrantLock` adds `tryLock` with timeouts, interruptible waits, fairness and multiple conditions; it needs `unlock()` in `finally`.

</details>

**G2264. How do you avoid deadlock when booking several seats?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Lock them in a global order (sorted seat ids), or use one coarse lock, or `tryLock` with timeout and retry.

</details>

**G2265. (Concurrency in LLD (Thread-Safe Designs, Locks, Booking Race) What is CAS and when is it better than a lock?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

An atomic "set if unchanged"; better for single-variable updates under contention because threads never block.

</details>

**G2266. Why is `count++` not thread-safe even with `volatile`?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

It is three steps (read, add, write); `volatile` gives visibility, not atomicity. Use `AtomicInteger` or a lock.

</details>

**G2267. Is `ConcurrentHashMap` enough to make booking safe?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Only if the whole check-and-act is one atomic call (`putIfAbsent`, `compute`); separate `get` and `put` still race.

</details>

**G2268. What does a `CountDownLatch` do in a test?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Holds many threads at a starting line and releases them together to maximise contention.

</details>

**G2269. How do you make a race reproducible in a test?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Insert a hook in the gap and make both threads meet at a `CyclicBarrier` there.

</details>

**G2270. Coarse or fine-grained locks?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Start coarse for correctness; go finer (per seat, per show) when contention is measured or expected.

</details>

**G2271. How do you handle the same booking race across many servers?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

A database unique constraint, `SELECT FOR UPDATE`, or an optimistic `version` column; Java locks only cover one JVM.

</details>

**G2272. What is a read-write lock good for?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Many concurrent readers and rare writers, such as a seat map that is viewed far more than booked.

</details>

**G2273. What is lock contention?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Threads waiting for the same lock; it lowers throughput and shows up as idle CPU with slow requests.

</details>

**G2274. Why unlock in reverse order?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Not required for correctness, but it mirrors acquisition and keeps nested code clear; ordering *acquisition* is what prevents deadlock.

</details>

**G2275. What happens if a thread is interrupted while waiting in `tryLock`?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

It throws `InterruptedException`; restore the flag with `Thread.currentThread().interrupt()` and stop.

</details>

**G2276. Optimistic vs pessimistic locking?**  
`Low-level design · Day 5` · session 53
<details><summary>Answer</summary>

Pessimistic locks first and blocks others; optimistic proceeds and checks a version at write time, retrying on conflict. Optimistic wins when conflicts are rare.

</details>


### LLD Day 6: Design a Parking Lot

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 53_

**G2277. Why is `ParkingLot` a facade?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Gates need two calls; the facade hides spots, tickets, strategy and fees, and enforces invariants in one place.

</details>

**G2278. Why not a subclass per spot type?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Spots differ only by data (size), not behaviour; one class with an enum avoids duplicated code.

</details>

**G2279. How is the spot chosen?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

A `SpotStrategy`; today nearest floor, then smallest fitting size, then id.

</details>

**G2280. How do you add a new vehicle type, like an electric scooter?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Add it to the enum; the exhaustive `switch` in `fits` will not compile until its rule is added.

</details>

**G2281. How is the fee computed?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Started hours with ceiling division `(m + 59) / 60`, minimum one, times a per-type rate in paise.

</details>

**G2282. What if the lot is full?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

`park` returns `Optional.empty()`; the gate shows "full"; it is not exceptional.

</details>

**G2283. How do you stop a ticket being used twice?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Remove it from `active` on exit; a second exit finds nothing and throws.

</details>

**G2284. (Design a Parking Lot) How do you make it thread-safe?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Make choose-and-occupy atomic with one lock; scale with per-floor locks or atomic free-spot queues.

</details>

**G2285. How would you find a free spot in O(1)?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Keep a queue (or `TreeSet` by order) of free spots per size and floor; take from the first non-empty queue.

</details>

**G2286. How do you test fees without waiting hours?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Pass time in, or inject a `java.time.Clock`.

</details>

**G2287. Where would payments go?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

At exit, call a `PaymentMethod` before opening the barrier; keep the ticket active if payment fails.

</details>

**G2288. How would you show free spots per floor on a display?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Observers notified on each park/unpark, or query `freeBySize` per floor.

</details>

**G2289. Why record `type` on the ticket?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

The fee depends on it, and the exit gate should not need the vehicle again.

</details>

**G2290. Why store the spot id in the ticket instead of the `Spot`?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Tickets are immutable records that can be printed or stored; the lot looks up the spot.

</details>

**G2291. Why is a charger a flag and not a new `SpotSize`?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Size decides *what fits*; a charger is a feature. Mixing them would need sizes like `MEDIUM_EV`, `LARGE_EV`.

</details>

**G2292. Why change the `FeePolicy` signature for passes?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

The fee now depends on the plate; hiding a registry lookup elsewhere would be a hidden dependency.

</details>

**G2293. What if a pass holder loses the ticket?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

`lostTicket` uses the same fee policy, so the pass makes the fee 0 and only the penalty applies; decide with the business whether passes waive the penalty.

</details>

**G2294. Can someone exploit `lostTicket`?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Only for a plate currently inside; add camera checks and ID for the car owner.

</details>

**G2295. How do you test the floor board without a real display?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

A listener that records calls, as in the test "floor board hears each change".

</details>

**G2296. What happens if a board listener throws?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Today it would break `park`; production code catches and logs listener errors, or dispatches asynchronously.

</details>

**G2297. How do you keep EVs from hogging chargers after charging?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

An idle fee after the charge finishes, through a fee decorator that reads charger data.

</details>

**G2298. How do you add reservations without breaking the strategy?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

The strategy skips reserved spots unless the plate matches; tests cover "reserved for me" and "reserved for someone else".

</details>

**G2299. (Design a Parking Lot) Which of these changes touched `ParkingLot` itself?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Lost ticket and boards (new behaviour in the facade); EV spots and passes did not.

</details>

**G2300. How do you make lost-ticket lookup O(1)?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

A plate → ticket map maintained with the id map under the same lock.

</details>

**G2301. Where would you put the night rate's time zone?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

In the fee policy's constructor (`ZoneId`), injected from configuration.

</details>

**G2302. What would you test first after adding payments?**  
`Low-level design · Day 6` · session 53
<details><summary>Answer</summary>

Declined payment keeps the ticket active and the barrier closed; a retry with a card succeeds once.

</details>


### LLD Day 7: Design an Elevator System

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 54_

**G2303. Hall call vs car call?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

A hall call has a direction and needs a car chosen; a car call is a destination inside a specific car.

</details>

**G2304. Which movement algorithm and why?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

LOOK: it does not reverse while stops remain ahead, avoiding zig-zag and starvation, and it does not waste trips to the shaft end like SCAN.

</details>

**G2305. How do you choose which car answers?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

A cost function: travel distance, with a detour cost for cars moving away; ties by id.

</details>

**G2306. Why a `TreeSet` for stops?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Sorted, no duplicates, and `higher`/`lower` find the next stop in each direction in O(log n).

</details>

**G2307. How do you test elevator behaviour without waiting?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

A tick-based simulation; tests call `tick()` and check positions and the arrival log.

</details>

**G2308. What state does a car have?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Floor, direction, door state and stops; with more features, a state pattern (moving, doors open, maintenance, fire service).

</details>

**G2309. How would you add a capacity limit?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Track load; when full, ignore hall calls (the dispatcher skips the car) but keep car calls so people can get out.

</details>

**G2310. How do you avoid starvation?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

LOOK guarantees each stop is reached within one sweep; for hall calls, add waiting-time to the cost.

</details>

**G2311. (Design an Elevator System) Where do patterns appear?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Strategy (dispatcher), state (car modes), observer (displays), command (button presses queued).

</details>

**G2312. (Design an Elevator System) How do you make it thread-safe?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

A lock around controller methods, or per-car request queues with one thread per car.

</details>

**G2313. (Design an Elevator System) What if a car breaks while it has stops?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Mark it out of service and re-dispatch its hall-call stops to other cars; car calls are lost (passengers re-press).

</details>

**G2314. How would you show the wait time on a landing?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

The chosen car's cost in ticks times the tick duration.

</details>

**G2315. Why log arrivals instead of printing?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Tests compare the log; printing would make the output depend on timing.

</details>

**G2316. Why does a hall call at the car's current floor cost 0?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

The car is already there; the next tick opens the doors.

</details>

**G2317. Why mark the car out of service before re-dispatching?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Otherwise the dispatcher might pick the same car for its own orphaned stops.

</details>

**G2318. What happens to passengers inside a car sent to maintenance?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

In reality it finishes its car calls first; model that with a DRAINING state before OUT_OF_SERVICE.

</details>

**G2319. Why still accept car calls in a full car?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

People inside must get out; refusing would trap them.

</details>

**G2320. How would you test fire mode timing?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Count ticks until all cars are idle at floor 0, as the demo does.

</details>

**G2321. Should fire mode use the state pattern?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Yes once modes have different rules for calls, doors and movement; an enum suffices while only calls are blocked.

</details>

**G2322. What if a car is in maintenance during a fire?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

It stays where it is; the recall only adds stop 0 for working cars.

</details>

**G2323. How is destination dispatch better?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Fewer stops per trip by grouping passengers, at the cost of a more complex cost function.

</details>

**G2324. How do you avoid a thundering herd after fire reset?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Calls were refused during the fire, so there is no backlog; passengers press again.

</details>

**G2325. How do you add load in kilograms?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Store weight per boarding event; `full()` compares kilograms with the rated load.

</details>

**G2326. (Design an Elevator System) Which classes changed for these requests?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

The car (flags, load) and the building (mode, eligibility); the movement rule did not change.

</details>

**G2327. What metric shows a better dispatcher?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

Average and maximum waiting time per hall call in a replayed traffic pattern.

</details>

**G2328. How would you make maintenance reversible?**  
`Low-level design · Day 7` · session 54
<details><summary>Answer</summary>

`returnToService(id)` sets the flag back; the car becomes eligible on the next hall call.

</details>


### LLD Day 8: Design Splitwise (Expense Sharing)

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 54_

**G2329. Why a strategy for split types?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Each type validates and computes differently; new types (shares, adjustments) are new classes.

</details>

**G2330. How do you handle Rs 100 split three ways?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Integer paise: 34, 33, 33, with a stated rule for who gets leftover paise.

</details>

**G2331. How are balances stored?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

A map from ordered pair to amount, with only one direction per pair after netting.

</details>

**G2332. What does simplify debts do?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Finds transfers that give everyone the same net with fewer payments; greedy largest-creditor/largest-debtor gives at most n−1.

</details>

**G2333. Is greedy optimal?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Not always; the true minimum is NP-hard, but greedy is simple, fast and usually close.

</details>

**G2334. How do you check correctness of simplify?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Apply the transfers to the nets and check every net becomes zero, with transfers only from debtors to creditors.

</details>

**G2335. Why are net balances guaranteed to sum to zero?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Every debt subtracts from one person and adds to another by the same amount.

</details>

**G2336. How do you delete an expense?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Apply its shares in reverse (creditor owes debtors), which netting turns back into the original state.

</details>

**G2337. How would groups work?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

A group owns its member list and expenses; balances can be per group or global across groups.

</details>

**G2338. (Design Splitwise (Expense Sharing)) How do you make it thread-safe?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

One lock (or transaction) per expense update, because several pairwise debts change together.

</details>

**G2339. Why record expenses if you already have balances?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

History, editing, auditing and recomputing balances after a bug.

</details>

**G2340. Where can precision still go wrong?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Percent splits with fractional percents, and currency conversion; use basis points or `BigDecimal` with a stated rounding mode.

</details>

**G2341. How do you show "you owe" and "you are owed" for one user?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Scan pairs where the user is debtor or creditor, or keep per-user indexes.

</details>

**G2342. What if a user leaves the group with a balance?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Block leaving until settled, or transfer the balance to a settlement record.

</details>

**G2343. Why store computed shares on the expense?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Deleting or auditing must reverse exactly what was applied, even if the split code changes later.

</details>

**G2344. Why should leftover paise skip weight-0 users?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

A weight of 0 means "pays nothing"; giving them a paisa breaks that promise.

</details>

**G2345. How do you show a user's total across groups?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Sum their pair balances in every group, grouped by currency.

</details>

**G2346. Can a retry with the same id but a different amount happen?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

It indicates a client bug; return the stored expense and log a warning, or reject with a conflict error.

</details>

**G2347. What is the database version of netting?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

A row per ordered pair with a signed amount, or two rows updated together in one transaction.

</details>

**G2348. How would you test delete thoroughly?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Add a random sequence of expenses, delete a random subset, and compare with a ledger built only from the remaining expenses.

</details>

**G2349. Why not delete by removing debts directly?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Later expenses may have netted against them; reversing via netting keeps the arithmetic correct.

</details>

**G2350. How would group simplification interact with groups?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Run it on the group's nets only; cross-group simplification needs user consent.

</details>

**G2351. (Design Splitwise (Expense Sharing)) Which patterns appear?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Strategy (splits), factory (split by type), command-like events (add, delete) for the activity feed.

</details>

**G2352. Where is the lock now?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

On the ledger; with groups, a lock per group allows parallel updates in different groups.

</details>

**G2353. What new validation did groups add?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Payer and participants must be members.

</details>

**G2354. How do you migrate old data to groups?**  
`Low-level design · Day 8` · session 54
<details><summary>Answer</summary>

Put existing expenses into a default "non-group" group, keeping keys unique.

</details>


### LLD Day 9: Design BookMyShow Seat Booking (with Concurrency)

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 55_

**G2355. Why hold seats before payment?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Payment takes time; without a hold, the seat could be sold to someone else while the first user pays.

</details>

**G2356. How do you stop double booking?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Make "check all seats free + mark held" atomic: a per-show lock in one JVM, a conditional update or unique constraint in a database.

</details>

**G2357. Why a lock per show, not per seat?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

A multi-seat hold needs all its seats at once; per-show locking is simple and avoids deadlock; per-seat locks would need ordered locking (Day 5).

</details>

**G2358. How are holds released?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

On expiry (lazy check plus an optional sweeper), on payment decline, or on explicit cancel.

</details>

**G2359. What if two confirms for one hold arrive together?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

`ConcurrentHashMap.remove` lets only one take the hold; the other gets "already used".

</details>

**G2360. Why not hold the lock during payment?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

It would block the whole show for seconds; use a payment-in-progress state instead.

</details>

**G2361. How do you scale to a big release with millions of users?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Shard by show, keep seat maps in Redis with per-seat atomic operations, queue users in a virtual waiting room, and rate-limit.

</details>

**G2362. How would you test expiry?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Pass time in (or inject a `Clock`) and test minute 9 vs minute 10.

</details>

**G2363. How do you price seats?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Category price today; a `PricingStrategy` for dynamic pricing.

</details>

**G2364. What is the refund policy?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Full refund here; a strategy based on time before the show in the practice set.

</details>

**G2365. What happens if the server crashes after charging but before booking?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Store a payment record first; a reconciliation job books or refunds based on the gateway's status (idempotent with the hold id as the payment reference).

</details>

**G2366. How do you show live seat maps to thousands of viewers?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Read from a cache updated on each state change, pushed over WebSockets; reads do not take the show lock.

</details>

**G2367. Why `Optional.empty()` for a taken seat instead of an exception?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

It is a normal outcome the UI must handle ("seat just taken").

</details>

**G2368. How do you avoid lost ids under concurrency?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

`AtomicInteger` or database sequences.

</details>

**G2369. Why compute the price at hold time?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

The user must pay the price they saw; demand may change while they pay.

</details>

**G2370. Should held seats count towards demand?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Either choice is fine if stated; counting them reacts faster but can be gamed by holding seats.

</details>

**G2371. Why undo the tentative hold instead of checking first?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Checking the gap rule needs the map *as it would be*; tentative marking under the lock is the simplest correct way.

</details>

**G2372. What stops PAYING seats being locked forever?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

A PAYING timeout plus reconciliation with the gateway's payment status.

</details>

**G2373. How do you test the payment-in-progress race without threads?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Use a fake gateway that performs the competing action inside `charge`, as the test does.

</details>

**G2374. Where do coupons go in the flow?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

At confirm, before charging; store the applied discount on the booking for refunds.

</details>

**G2375. How do refunds interact with coupons?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Refund what was actually paid; the coupon may or may not be restored, by policy.

</details>

**G2376. What metric tells you the waiting room is working?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Booking-service latency and error rate stay flat while arrivals spike.

</details>

**G2377. Why must a coupon's use count be atomic?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Two users could both see "1 use left" and both redeem it.

</details>

**G2378. (Design BookMyShow Seat Booking (with Concurrency)) Which classes changed for these requests?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

The show (states, gap rule, payment steps) and two new strategies; the search and catalogue did not change.

</details>

**G2379. What happens to a waitlisted user who does not respond?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Their special hold expires and the seats go to the next user or back to general sale.

</details>

**G2380. How do you handle partial cancellation (cancel 1 of 3 seats)?**  
`Low-level design · Day 9` · session 55
<details><summary>Answer</summary>

Release only that seat, refund its share by the policy, and keep the booking with fewer seats; check the gap rule again if required.

</details>


### LLD Day 10: Design an LRU/LFU Cache Library

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 55_

**G2381. Why separate the cache from the eviction policy?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Strategy pattern: the cache's bookkeeping stays the same; policies can be swapped or added.

</details>

**G2382. How is LRU O(1)?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Hash map to find the node, doubly linked list to move it or drop the tail.

</details>

**G2383. How is LFU O(1)?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Buckets by count with recency order, plus the minimum count.

</details>

**G2384. LRU vs LFU?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

LRU suits recency-heavy access; LFU suits stable popularity. Scans hurt LRU; old favourites hurt LFU.

</details>

**G2385. Why must `get` be synchronized?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

It changes the policy's lists; concurrent reads would corrupt them.

</details>

**G2386. What does `LinkedHashMap` give you?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Access-order iteration and `removeEldestEntry`: a ready LRU map.

</details>

**G2387. How do you test an eviction policy?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Exact sequences with known victims, ties, updates, removes, and invariant checks.

</details>

**G2388. What is a cache stampede?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Many threads miss the same key and all load it; fix with per-key single-flight loading.

</details>

**G2389. How do you add TTL?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Store expiry per entry; treat expired as a miss; remove lazily or with a sweeper.

</details>

**G2390. (Design an LRU/LFU Cache Library) What is the hit ratio and why track it?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Hits over all lookups; it tells you whether the cache is useful and sized well.

</details>

**G2391. Why reject null values?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

`get` returning `Optional.empty()` must mean "missing"; null values would be ambiguous.

</details>

**G2392. How would you limit by memory instead of count?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

A weigher per entry and a total weight; evict until it fits.

</details>

**G2393. What is W-TinyLFU?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Caffeine's policy: a small LRU window plus a frequency sketch to admit only items likely to be reused.

</details>

**G2394. Why listeners on eviction?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

To close resources, write back dirty data, or record metrics.

</details>

**G2395. Why inject the clock for TTL?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Tests can move time instantly and check exact boundaries.

</details>

**G2396. Lazy expiry or a sweeper?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Lazy is simple and exact for reads; a sweeper frees memory for keys nobody reads again. Use both.

</details>

**G2397. Why remove a failed future?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Otherwise every later caller gets the cached failure forever.

</details>

**G2398. What does `CompletableFuture.join` do on failure?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Throws a `CompletionException` wrapping the cause.

</details>

**G2399. Can single-flight deadlock?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

If a loader calls `getOrLoad` for the same key recursively; guard against recursive loads.

</details>

**G2400. Should TTL reset on read?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

"Expire after write" vs "expire after access" are both valid; sessions often use access-based expiry.

</details>

**G2401. How does FIFO compare with LRU on hit ratio?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Usually lower, but cheaper and with no read-side locking.

</details>

**G2402. How do you test write-through ordering?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

A fake repository that fails, then check that the cache did not change.

</details>

**G2403. What is the danger of invalidation races?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

A stale value can be re-inserted after invalidation; use versions or delete-after-commit with short TTLs.

</details>

**G2404. How do segments affect eviction?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Each segment evicts independently; a hot segment may evict while others have room.

</details>

**G2405. Why is `LongAdder` good for counters?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Many threads increment separate cells; summing is rare, so contention is low.

</details>

**G2406. What does an admission filter protect against?**  
`Low-level design · Day 10` · session 55
<details><summary>Answer</summary>

Scans and one-hit wonders evicting genuinely popular entries.

</details>


### LLD Day 11: Design a Rate Limiter Library

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 56_

**G2407. Which algorithm would you choose for an API?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Token bucket: tiny state, allows reasonable bursts, steady average rate.

</details>

**G2408. What is the fixed-window problem?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Up to twice the limit can pass in a short span across the boundary.

</details>

**G2409. (Design a Rate Limiter Library) How does the sliding log fix it?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

It counts requests in the last `windowMs` from *now*, so no span exceeds the limit.

</details>

**G2410. Why not always use the sliding log?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Memory grows with the limit per key; for large limits use the sliding window counter.

</details>

**G2411. How do you keep token refills exact?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Integer micro-tokens and computing refills from elapsed time, never rounding per call.

</details>

**G2412. (Design a Rate Limiter Library) How do you make it thread-safe?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Atomic state creation per key and a per-key lock (or CAS on an immutable state).

</details>

**G2413. How do you rate-limit across many servers?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Shared state in Redis with an atomic script per key, or local limits with a share of the global budget.

</details>

**G2414. What should the client see when rejected?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

HTTP 429 with `Retry-After`.

</details>

**G2415. How do you clean up state for millions of IPs?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Store states in a cache with TTL; idle keys disappear.

</details>

**G2416. What is a template method here?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

`PerKeyLimiter.tryAcquire` fixes the steps; subclasses fill in `fresh` and `decide`.

</details>

**G2417. How do you test a rate limiter without sleeping?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Pass times as numbers; tests jump the clock.

</details>

**G2418. Token bucket vs leaky bucket?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Token bucket allows bursts up to capacity; leaky bucket queues and outputs at a constant rate.

</details>

**G2419. How do you combine per-second and per-day limits?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Check all, and consume from all only if all allow.

</details>

**G2420. Where should the limiter run?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

At the edge (API gateway) for cheap rejection, plus inside services for internal protection.

</details>

**G2421. Why can the sliding counter allow slightly more than the limit?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

It assumes the previous window's requests were spread evenly; a burst at the end of the previous window is under-counted.

</details>

**G2422. Why round the retry hint up?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Rounding down makes clients retry too early and get rejected again.

</details>

**G2423. Where do plan limits live?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

In configuration or a database, cached in memory, so they change without a deploy.

</details>

**G2424. What is the bug in partial consumption?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Rejected requests still eat into other budgets, so legitimate requests later get blocked.

</details>

**G2425. Why use a Lua script with Redis?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Several commands run atomically, so two gateways cannot both take the last token.

</details>

**G2426. How do you handle Redis being down?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Fail open (allow) for availability or fail closed (reject) for protection; decide per endpoint.

</details>

**G2427. Can idle-key cleanup reset someone's limit early?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

For windows and buckets, an idle key's state would be "fresh" anyway; only very long windows need care.

</details>

**G2428. What happens with a cost larger than the capacity?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

It can never succeed; reject it with a clear error.

</details>

**G2429. Leaky bucket or token bucket for a payment API?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Token bucket with small bursts; a queue adds latency that payment clients may time out on.

</details>

**G2430. How would you test the distributed version?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Run several limiter instances against one Redis and check that the total allowed equals the limit.

</details>

**G2431. Why put the allow-list in a decorator?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

It keeps the algorithm untouched and makes exemptions explicit and testable.

</details>

**G2432. What does a heavy-hitter list help with?**  
`Low-level design · Day 11` · session 56
<details><summary>Answer</summary>

Finding abusive clients or misconfigured integrations quickly.

</details>


### LLD Day 12: Design a Vending Machine (State Pattern)

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 56_

**G2433. Why the state pattern here?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Every button behaves differently per state; one class per state avoids scattered `if` chains and makes new states cheap.

</details>

**G2434. Who owns the data, the machine or the states?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

The machine (context); states are stateless behaviour objects, so they can even be shared singletons.

</details>

**G2435. Who performs transitions?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Here the machine's helpers set the next state; alternatively each state returns the next state. Pick one and be consistent.

</details>

**G2436. Why is greedy change wrong here?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

With limited coin counts, the largest coin can block a valid answer (6 with {5×1, 2×3}).

</details>

**G2437. What if exact change is impossible?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Abort before changing anything and refund all inserted coins.

</details>

**G2438. Why keep inserted coins in escrow?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

So cancel returns the same coins and the coin box only changes on a successful sale.

</details>

**G2439. How do you guarantee no money is lost?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Atomic sale: check everything first, then apply all changes; tests compare the coin box before and after.

</details>

**G2440. How would you add card payment?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

A `PaymentPending` state; the gateway's callback moves to dispensing or back to idle.

</details>

**G2441. How do you handle a dispensing motor failure?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

A `Dispensing` state; on failure, refund and move to `Broken` until the operator fixes it.

</details>

**G2442. Can a customer change their choice?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Yes, while in HAS_MONEY the money is kept after any refusal.

</details>

**G2443. How do you add an "exact change only" light?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Before accepting a note, check whether common prices could still be changed with the current coin box.

</details>

**G2444. Where is the Open/Closed principle visible?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

New states and payment types are new classes; existing states stay untouched.

</details>

**G2445. Enum-based state machine or classes?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

An enum with abstract methods works for small fixed machines; classes are better when states need dependencies or data.

</details>

**G2446. (Design a Vending Machine (State Pattern)) How would you test it?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

One test per cell of the state table, plus change-making edge cases and atomicity checks; mutants prove the tests catch bugs.

</details>

**G2447. Why does only `HasMoney` react to ticks?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Only that state holds customer money; the state pattern keeps the rule in one place.

</details>

**G2448. Why pass `now` instead of calling the system clock?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Tests become instant and exact, including boundaries.

</details>

**G2449. What if the card callback never comes?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

A timeout in `CardPending` queries the gateway; if unpaid, return to IDLE.

</details>

**G2450. Why check stock before charging the card?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

So we never charge for an item we cannot give.

</details>

**G2451. What makes the callback idempotent?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

The payment id plus the state change after dispensing; repeats find IDLE and are ignored.

</details>

**G2452. Where should the low-stock notification go?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

In the single method that decreases stock, after the decrement.

</details>

**G2453. Observer pitfalls?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

A slow or failing listener blocks the sale; call listeners asynchronously or catch their errors.

</details>

**G2454. How do you add a "Broken" state?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

A new class refusing customer buttons; operator reset leads back to IDLE.

</details>

**G2455. How do you test multi-item checkout atomicity?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Make one item sold out and verify nothing dispensed and money returned.

</details>

**G2456. Why an outbox for fleet events?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Network drops; the outbox stores events until they are delivered.

</details>

**G2457. What does reconciliation catch?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Money leaks such as change not deducted or refunds counted twice.

</details>

**G2458. Enum states or classes for CardPending?**  
`Low-level design · Day 12` · session 56
<details><summary>Answer</summary>

Classes, because the state carries data (product code and payment id).

</details>


### LLD Day 13: Design a Library Management System

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 57_

**G2459. Why separate `Book` and `Copy`?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Searching and reserving work on titles; lending, fines and loss work on physical copies.

</details>

**G2460. Where do the rules live?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

In the facade's methods (or services behind it); entities hold data and simple state.

</details>

**G2461. Why a `FinePolicy` interface?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Fine rules change (member type, holidays); the strategy pattern isolates them.

</details>

**G2462. How is the due-date boundary handled?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

`daysBetween(due, returned)`; only positive values are charged.

</details>

**G2463. Why a FIFO queue for reservations?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Fairness: first to ask is first served.

</details>

**G2464. What happens when a reserved copy is returned?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

It goes ON_HOLD for the queue head until `holdUntil`.

</details>

**G2465. How do holds expire?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

A daily job releases holds past their date to the next reserver or the shelf.

</details>

**G2466. How do you stop two desks lending the last copy?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Per-title lock or a conditional database update.

</details>

**G2467. How would you add renewals?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Allowed if nobody is waiting and the member has no fines; new due date from today or from the old due date (decide).

</details>

**G2468. (Design a Library Management System) What is a facade and why use it?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

One simple entry point hiding the catalogue, loans and reservations; clients stay simple.

</details>

**G2469. How do you make search fast for a big catalogue?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

An inverted index (word → titles) or a search engine; here a simple scan.

</details>

**G2470. How would you add notifications?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Observer events (`HoldReady`, `DueSoon`, `Overdue`) consumed by email or SMS senders.

</details>

**G2471. What about a lost book?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Mark `LOST`, close the loan, charge a replacement fee, remove from available copies.

</details>

**G2472. (Design a Library Management System) How do you test it?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Fixed dates, boundary cases (due date, hold end), and mutants for each rule.

</details>

**G2473. Why compute the new due date from the old one?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

So early renewal does not shorten the loan.

</details>

**G2474. Why refuse renewal when someone waits?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Fairness: the reserver would otherwise wait indefinitely.

</details>

**G2475. Why put plan numbers in data?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

New plans need no code changes (open/closed).

</details>

**G2476. What if a member changes plan mid-loan?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Keep existing due dates; new rules apply to new loans and renewals.

</details>

**G2477. Why an observer for notifications?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

The library should not know about email or SMS; senders subscribe.

</details>

**G2478. How do you avoid duplicate overdue notices?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

A flag per loan (or a "last notified" date) checked by the daily job.

</details>

**G2479. What if the notifier fails?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Retry from an outbox; never roll back the return because a text failed.

</details>

**G2480. How do you test the daily job?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Call it with fixed dates and count events.

</details>

**G2481. Should renewal be allowed with unpaid fines?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

A policy choice; often no. Put it in the plan.

</details>

**G2482. What is the risk of the inverted index?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

It must be updated on every add, edit and delete.

</details>

**G2483. How do you handle a copy returned at the wrong branch?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Accept it, then transfer or keep based on demand.

</details>

**G2484. What does an e-book change in the model?**  
`Low-level design · Day 13` · session 57
<details><summary>Answer</summary>

Copies become licences; no physical holds or fines.

</details>


### LLD Day 14: Design Snake and Ladder

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 57_

**G2485. What are the main classes?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Board, Dice (strategy), Player, Game, and a Turn record for the log.

</details>

**G2486. Why a map for jumps?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

O(1) lookup by cell and no `if` chains; snakes and ladders are just jumps with a direction.

</details>

**G2487. Why forbid chains?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

One move = at most one jump keeps the rules clear and prevents infinite loops.

</details>

**G2488. How do you test a random game?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Inject `FixedDice`; for random games, seed the generator.

</details>

**G2489. What is the overshoot rule?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Stay put if the roll goes past the end; some variants bounce back.

</details>

**G2490. How do you represent turn order?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

A queue: take the front player, move, put them at the back.

</details>

**G2491. How would you add an extra turn on six?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Do not rotate when the rule is on and the roll is six.

</details>

**G2492. How do you stop after a win?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Store the winner and throw (or return a status) on further turns.

</details>

**G2493. What patterns did you use?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Strategy (dice, rules), builder-style board setup, and a simple state (playing or finished).

</details>

**G2494. How would you support 2nd and 3rd places?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Remove finished players from the queue and record the finishing order.

</details>

**G2495. Can the game loop forever?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

With snakes it can in theory, but each turn makes progress with positive probability; for simulations, cap the number of turns.

</details>

**G2496. How do you make the board configurable?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Load size and jumps from a file or JSON and validate on build.

</details>

**G2497. What would change for an online version?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

A server-side game object, per-game single-thread processing, and turn validation by player id.

</details>

**G2498. What does a good machine-coding submission include?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Clear classes, validation, a runnable demo, and tests for every rule.

</details>

**G2499. Why is the overshoot rule a strategy?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Variants change one decision; the turn loop stays the same.

</details>

**G2500. Where does the jump happen relative to the bounce?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

After it, on the final cell.

</details>

**G2501. What state does the three-sixes rule need?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

The streak count and the start position, both reset when the turn passes.

</details>

**G2502. What if a player wins on a six?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

They finish; the streak resets; the next player rolls.

</details>

**G2503. How do you end a game with places?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

When one player remains, rank them last.

</details>

**G2504. How do you test rule variants?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Scripted dice with hand-computed expectations, plus a mutant per rule.

</details>

**G2505. How would you add doubles with two dice?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Expose both faces; the extra-turn rule checks equality.

</details>

**G2506. Why store the seed and roll count in a save file?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

To replay the same random sequence after loading.

</details>

**G2507. How does undo work?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Command pattern: each turn stores enough to restore the previous state.

</details>

**G2508. How do you prevent double rolls online?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Command ids and turn ownership checks on the server.

</details>

**G2509. How would you check a board is "fun"?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Simulate many games and look at average length and spread.

</details>

**G2510. What breaks if two threads play turns on one game?**  
`Low-level design · Day 14` · session 57
<details><summary>Answer</summary>

Positions and the queue can be corrupted; one thread per game avoids it.

</details>


### LLD Day 15: Design Tic-Tac-Toe and Chess Move Validation

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 58_

**G2511. How do you check a tic-tac-toe win in O(1)?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Running sums per row, column and diagonal; check only the four lines through the last move.

</details>

**G2512. How do you detect a draw?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Count moves; when it reaches N² without a win, it is a draw.

</details>

**G2513. How would you model chess pieces?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

An enum (or class hierarchy) where each kind implements its movement pattern; the board answers questions like "is the path clear?".

</details>

**G2514. Enum with methods or a class hierarchy?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Enum is compact for a fixed set; classes help when pieces carry state (has moved, for castling).

</details>

**G2515. What is the difference between pseudo-legal and legal?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Legal also requires your own king to be safe afterwards.

</details>

**G2516. How do you check for pins?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Make the move, test whether your king is attacked, unmake it.

</details>

**G2517. Why are pawn attacks special?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Pawns move straight but attack diagonally, so attacked-square checks must use the diagonal rule.

</details>

**G2518. How do you check that a sliding path is clear?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Step from source to target with the sign of the difference and check each square in between.

</details>

**G2519. How do you detect checkmate?**  
`Low-level design · Day 15` · session 58 · also in: Low-level design · Day 15
<details><summary>Answer</summary>

No legal moves while in check: try every move of every piece.

**Also answered in Low-level design · Day 15:**

No legal moves for the side to move, and its king is in check.

</details>

**G2520. How would you add castling?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Track whether king and rook have moved; require empty squares and no attacked squares on the king's path.

</details>

**G2521. How would you support undo?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Store each move with the captured piece and special flags; reverse it.

</details>

**G2522. How would you test chess rules?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Small custom positions per rule (pins, blocks, captures) plus known games; mutants for each rule.

</details>

**G2523. What is a bitboard?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

A 64-bit number per piece type; fast move generation with bit operations, used by chess engines.

</details>

**G2524. How would you scale an online chess service?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Each game is a small state machine processed on one thread; games are sharded across servers.

</details>

**G2525. Why is stalemate different?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

No legal moves but not in check: the game is a draw.

</details>

**G2526. What must be true to castle?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

King and rook unmoved, empty squares between, king not in, through or into check.

</details>

**G2527. Why track a moved set instead of current squares?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

A piece that moved and came back has lost its castling right.

</details>

**G2528. When is en passant allowed?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Only immediately after the opponent's double step, onto the passed-over square.

</details>

**G2529. Why must make–unmake restore the en passant square?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Otherwise testing a move would change future rules.

</details>

**G2530. How do you handle promotion choice in an API?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

An optional parameter, defaulting to a queen.

</details>

**G2531. How would you speed up move generation?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Generate moves per piece pattern instead of all 4096 pairs; bitboards for engines.

</details>

**G2532. How do you implement threefold repetition?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Hash positions including side to move, castling rights and en passant square; count occurrences.

</details>

**G2533. How do you undo a castling move?**  
`Low-level design · Day 15` · session 58
<details><summary>Answer</summary>

Store a flag in the move record and move the rook back too.

</details>


### LLD Day 16: Design a Logger Framework

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 58_

**G2534. What are the main components?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Logger (whether), Appender (where), Formatter (how), LogManager (registry and configuration).

</details>

**G2535. How does level inheritance work?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

A logger without its own level uses the nearest ancestor's; computed on each call so changes apply at once.

</details>

**G2536. Why use a `Supplier<String>`?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

The message is built only when the level is enabled, saving CPU and garbage.

</details>

**G2537. What is additivity?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Sending a record to ancestors' appenders as well; turn it off for a separate audit log.

</details>

**G2538. (Design a Logger Framework) Which patterns appear?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Singleton/registry (manager), strategy (formatter), decorator (async appender), chain of responsibility (walking up the tree), observer-like fan-out to appenders.

</details>

**G2539. How do you make logging thread-safe?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Concurrent registry, copy-on-write appender lists, synchronized or single-writer output.

</details>

**G2540. Why an async appender?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Disk or network writes are slow; callers should not wait for them.

</details>

**G2541. What happens when the async queue is full?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Choose: drop and count, block, or drop low levels only. Never grow without bound.

</details>

**G2542. How do you avoid losing logs on shutdown?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

`close()` drains the queue; register a shutdown hook.

</details>

**G2543. What if an appender throws?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Catch, count, maybe report to stderr; never propagate to the caller.

</details>

**G2544. How do you add a request id to every line?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

MDC: a thread-local map copied into each record; clear it at the end of the request.

</details>

**G2545. Why do libraries use a facade like SLF4J?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Application and libraries share one API while the backend is chosen once.

</details>

**G2546. How would you rotate files?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

A rolling appender closes the current file at a size or time boundary and opens a new one, deleting the oldest.

</details>

**G2547. How do you test a logger?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

In-memory appenders, a fixed clock, and checks on exact lines; a multi-threaded stress test for safety.

</details>

**G2548. What is MDC?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

A per-thread map of context (request id, user id) added to each log record.

</details>

**G2549. Why snapshot the MDC?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Async appenders format later; the context must be the one at log time.

</details>

**G2550. Why clear MDC in `finally`?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Thread pools reuse threads; stale ids would appear in other requests.

</details>

**G2551. How do you pass MDC to another thread?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Copy it when submitting the task and set it inside the task.

</details>

**G2552. When do you roll a file?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Before writing a line that would exceed the size or when the time period changes.

</details>

**G2553. What does retention protect against?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Filling the disk.

</details>

**G2554. Why JSON logs?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Machines can search fields (level, request id) without fragile regexes.

</details>

**G2555. What is log injection?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

User input containing newlines or quotes that forges extra log lines or fields; escaping stops it.

</details>

**G2556. How do you hot-reload levels?**  
`Low-level design · Day 16` · session 58
<details><summary>Answer</summary>

Watch the config file and set logger levels; lookup-based inheritance applies them immediately.

</details>


### LLD Day 17: Design a Pub-Sub Message Queue

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 59_

**G2557. Why partitions?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

They let many consumers read in parallel while keeping order inside each partition.

</details>

**G2558. How do you keep events for one user in order?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Use the user id as the key; all its events go to one partition.

</details>

**G2559. What is a consumer group?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Consumers sharing a topic's partitions; each partition has one owner in the group.

</details>

**G2560. How is pub-sub different from a queue here?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Different groups each get all messages; members of one group split them.

</details>

**G2561. (Design a Pub-Sub Message Queue) What is an offset and who stores it?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

A position in a partition; the broker stores the committed offset per group and partition.

</details>

**G2562. At-least-once vs at-most-once?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Commit after processing (may repeat) vs before (may lose).

</details>

**G2563. How do you handle duplicates with at-least-once?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Idempotent consumers: dedupe by message id or use upserts.

</details>

**G2564. What triggers a rebalance?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

A consumer joining, leaving, crashing (missed heartbeats), or partitions being added.

</details>

**G2565. What if there are more consumers than partitions?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

The extras are idle; add partitions to scale.

</details>

**G2566. Pull or push?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Pull gives back-pressure and replay; push gives lower latency but needs flow control.

</details>

**G2567. How would you implement retention?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Delete old segments by age or size; consumers behind the log start skip ahead.

</details>

**G2568. What is a dead-letter queue?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

A topic for messages that keep failing, so they do not block the partition.

</details>

**G2569. How does exactly-once work in Kafka?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Idempotent producers plus transactions that commit outputs and offsets together.

</details>

**G2570. Why does adding partitions break key ordering?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

`hash(key) mod N` changes when N changes, so a key can move partitions.

</details>

**G2571. Why do we need a DLQ?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

To stop one bad message from blocking a partition while keeping it for later analysis.

</details>

**G2572. When should a message go to the DLQ?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

After a bounded number of retries for errors that are unlikely to fix themselves.

</details>

**G2573. Why keep offsets unchanged after deletion?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Committed offsets would point at the wrong messages otherwise.

</details>

**G2574. What should happen to a consumer behind the log start?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Jump to the start and alert, because data was lost to it.

</details>

**G2575. How do you replay yesterday's events?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Seek the group to a timestamp, if retention still holds them.

</details>

**G2576. What is a zombie consumer?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

One that lost its partitions (paused, partitioned network) but still tries to commit.

</details>

**G2577. How do generations fix zombies?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Each rebalance bumps the number; old numbers are rejected.

</details>

**G2578. How would you implement delayed retries?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

Retry topics per delay or a timer wheel; republish when due.

</details>

**G2579. Why not priorities inside one partition?**  
`Low-level design · Day 17` · session 59
<details><summary>Answer</summary>

It breaks the append-only log model; use separate topics.

</details>


### LLD Day 18: Design an ATM

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 59_

**G2580. Which patterns fit an ATM?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

State (session), chain of responsibility (cassettes), command (transaction types), singleton-ish bank client, observer (low-cash alerts).

</details>

**G2581. Why plan cash before debiting?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

So the customer is never charged for cash the machine cannot give.

</details>

**G2582. Why is greedy not enough?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

With limited notes, taking the largest note can make the rest impossible; backtracking tries fewer large notes.

</details>

**G2583. How do you stop overdrafts with joint accounts?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Check and debit atomically under a per-account lock or a conditional database update.

</details>

**G2584. Where should the daily limit be enforced?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

At the bank, per account, not per machine, because the user can use several ATMs.

</details>

**G2585. What happens if the dispenser jams after the debit?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Reverse the debit (compensation) and mark the machine out of service.

</details>

**G2586. How do you handle a network timeout during withdrawal?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Retry with the same transaction id; the bank applies it once (idempotency).

</details>

**G2587. Why retain the card after 3 wrong PINs?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

To stop guessing attacks; the count lives with the account so it works across machines.

</details>

**G2588. How would you add deposits?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

A deposit transaction, a note counter, and credit only after counting succeeds.

</details>

**G2589. How do you keep the ATM class small?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Separate state handling, cash planning and bank communication into collaborators.

</details>

**G2590. (Design an ATM) How do you test it?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

One test per state transition and rule, cash-combination edge cases, and concurrency tests with forced races.

</details>

**G2591. Why print verdicts only for mutants here?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Thread timing can change how many tests fail; whether a mutant is killed is stable.

</details>

**G2592. What does `synchronized` on the ATM protect?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

The session state and cassette counts of that machine.

</details>

**G2593. How would you support different currencies or note sets?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

The dispenser is built from a list of cassettes; configuration decides them.

</details>

**G2594. Why must the bank, not the ATM, decide the reversal amount?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

The bank's record is the source of truth; trusting the caller could create money.

</details>

**G2595. How do you make a withdrawal safe to retry?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

A unique transaction id; the bank stores and replays results.

</details>

**G2596. Why include the machine id in the transaction id?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Sequence numbers restart per machine; without the prefix two machines collide.

</details>

**G2597. What happens if the reversal itself fails?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Retry it (it is idempotent) and log for reconciliation.

</details>

**G2598. How do deposits differ from withdrawals?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Money flows in; count and verify first; credit may be delayed.

</details>

**G2599. What does the timeout protect against?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Abandoned sessions where someone else could use the card.

</details>

**G2600. How would you test the jam path?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Inject a hardware stub that fails.

</details>

**G2601. How do you avoid deadlocks in transfers?**  
`Low-level design · Day 18` · session 59
<details><summary>Answer</summary>

Lock accounts in a fixed order.

</details>


### LLD Day 19: Design a Food Delivery Order Flow (Swiggy-Style)

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 60_

**G2602. Why one restaurant per cart?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

One kitchen, one pickup, one rider; mixing makes delivery and refunds complicated.

</details>

**G2603. Why store money in paise?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Integers are exact; floating-point sums drift.

</details>

**G2604. Where do status rules live?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

In a transition table checked by one `move` method.

</details>

**G2605. When do you assign the rider?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

At acceptance, so travel overlaps cooking; some apps wait until food is nearly ready.

</details>

**G2606. How do you choose a rider?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Nearest free rider here; real systems score distance, rating, current load and direction.

</details>

**G2607. How do you avoid assigning one rider twice?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Choose and claim atomically.

</details>

**G2608. What if no rider is free?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Queue the order and assign when one is released, oldest first.

</details>

**G2609. How are refunds decided?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

By status: full before cooking, partial or none after (policy object).

</details>

**G2610. (Design a Food Delivery Order Flow (Swiggy-Style)) Which patterns appear?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

State (table), strategy (coupons, pricing, assignment), observer (notifications), facade (platform).

</details>

**G2611. Why price at checkout and store the bill?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

The customer agreed to that amount; later changes must not affect it.

</details>

**G2612. How would you add surge pricing?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

A fee strategy using current demand and free riders in the area.

</details>

**G2613. How do you notify the customer reliably?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Publish status events to a queue (Day 17); notification services consume them.

</details>

**G2614. How do you handle a rider rejecting an order?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Free them, exclude them for this order, and re-run assignment.

</details>

**G2615. How do you scale assignment?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Partition by geography (city/zone); one dispatcher per zone owns its riders and queue.

</details>

**G2616. How would you compute surge?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Demand (waiting + new orders) over supply (free riders) per zone, mapped to capped tiers.

</details>

**G2617. Why cap surge?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Fairness, regulation, and customer trust.

</details>

**G2618. Why freeze the fee at checkout?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

The customer agreed to it.

</details>

**G2619. Who decides refunds?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

A policy object based on status and reason.

</details>

**G2620. Why remember who rejected an order?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

To avoid offering it to them again.

</details>

**G2621. Should a rejecting rider be blocked?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

No; free them for other orders, track rates separately.

</details>

**G2622. What if all riders reject?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

The order waits; consider raising the rider's payout.

</details>

**G2623. How do you test surge?**  
`Low-level design · Day 19` · session 60
<details><summary>Answer</summary>

Construct states with exact waiting and free counts; check boundaries.

</details>


### LLD Day 20: Design an In-Memory Key-Value Store with TTL

_Source: [low-level-design/revision/flashcards.md](../low-level-design/revision/flashcards.md), session 60_

**G2624. How do you implement TTL?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Store a deadline per key; treat `now >= deadline` as missing.

</details>

**G2625. Lazy or active expiry?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Both: lazy keeps reads correct; active frees memory for untouched keys.

</details>

**G2626. How does the sweeper find due keys quickly?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

A min-heap ordered by deadline; pop while the top is due.

</details>

**G2627. (Design an In-Memory Key-Value Store with TTL) What is a stale reminder and how do you handle it?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

A heap entry for an older version of a key; compare versions and skip it.

</details>

**G2628. How does Redis expire keys actively?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

It samples random keys with TTLs several times a second and deletes expired ones, repeating if many were expired.

</details>

**G2629. What happens to the TTL when you overwrite a key?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

In Redis, plain `SET` clears it; `INCR` and similar commands keep it.

</details>

**G2630. How do you make `INCR` thread-safe?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Do the read and write in one atomic step: `compute`, a lock, or a single-threaded event loop.

</details>

**G2631. Why are entries immutable?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Readers see either the old or the new entry, never a mix.

</details>

**G2632. What does `TTL` return for missing keys?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

−2; for keys without expiry −1.

</details>

**G2633. How would you add a memory limit?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Track size and recency; evict by LRU/LFU or only among keys with TTLs (Redis policies).

</details>

**G2634. How would you persist the store?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Append-only log of writes (replay on start) or periodic snapshots, or both.

</details>

**G2635. Why inject a clock?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Exact, fast, deterministic tests of expiry.

</details>

**G2636. (Design an In-Memory Key-Value Store with TTL) How is this different from a cache library (Day 10)?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

A store is the source of truth with commands and TTL; a cache sits in front of something slower and evicts freely.

</details>

**G2637. (Design an In-Memory Key-Value Store with TTL) How would you scale it?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Shard keys across nodes with consistent hashing; replicate each shard.

</details>

**G2638. How do you find the least recently used key in O(1)?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

A hash map plus a doubly linked list; `LinkedHashMap` with access order is exactly that.

</details>

**G2639. Why remove expired keys before evicting live ones?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

They are already dead, so removing them loses nothing.

</details>

**G2640. What makes EXEC atomic?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Commands run one at a time; nothing else can run between the queued commands.

</details>

**G2641. Why is WATCH called optimistic?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

It assumes no conflict, checks at the end, and retries if wrong, instead of locking up front.

</details>

**G2642. Why log absolute deadlines?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

A relative TTL restarts on every replay and keys never die.

</details>

**G2643. Why log evictions?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

So the replayed data matches what clients saw.

</details>

**G2644. How do you stop the log growing forever?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Rewrite it with only the live keys.

</details>

**G2645. What is lost if the process dies?**  
`Low-level design · Day 20` · session 60
<details><summary>Answer</summary>

Up to the last flush; with "every second" flushing, about one second of writes.

</details>


## Step 6b: Python for Java devs (144 cards)
> **In one line:** every Python for Java devs card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### Day 1: Syntax and Types Compared with Java

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 61_

**G2646. What is -7 // 2 in Python and -7 / 2 in Java, and why do they differ?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

Python gives -4 because // floors toward minus infinity; Java gives -3 because integer division truncates toward zero. Math.floorDiv gives the Python answer in Java.

</details>

**G2647. Can a Python int overflow?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

No. Python int has unlimited precision; it only gets slower and uses more memory as it grows. Floats can still overflow to inf.

</details>

**G2648. What is the difference between == and is?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

== compares values through __eq__ (Java equals); is compares identity (Java ==). Use is for None.

</details>

**G2649. Which values are false in an if?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

None, False, numeric zeros, and empty sequences and collections such as "", [], {}, set() and range(0).

</details>

**G2650. What does round(2.5) return?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

2, because round uses round-half-to-even. Java Math.round(2.5) returns 3.

</details>

**G2651. How do you swap two variables?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

a, b = b, a. The right side builds a tuple first, then unpacks it.

</details>

**G2652. How do you write a main method?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

Put code under if __name__ == "__main__": so it runs when the file is executed but not when imported.

</details>

**G2653. Why is bool("False") True?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

Because the string is not empty; truthiness of a string only checks emptiness.

</details>

**G2654. What replaces Java's braces and semicolons?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

Indentation (4 spaces by convention) marks blocks; a newline ends a statement. A colon opens a block: `if x > 0:`.

</details>

**G2655. How do you declare a variable and its type?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

Just assign: `count = 0`. Names have no type, values do. Optional hints (`count: int = 0`) are not enforced at run time. Java: `int count = 0;` is checked by javac.

</details>

**G2656. What are Python's &&, || and ! ?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

`and`, `or`, `not`. They short-circuit and return one of the operands (`"" or "x"` is `"x"`), not always a bool.

</details>

**G2657. How do f-strings compare with String.format?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

`f"{name} has {n:,} items, {ratio:.2%}"` puts expressions inside braces with format specs; Java needs `String.format("%s has %,d items", name, n)`.

</details>

**G2658. What is None and how do you test for it?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

The single "no value" object, like null. Test with `x is None`, never `x == None`.

</details>

**G2659. Is there a char type?**  
`Python for Java devs · Day 1` · session 61
<details><summary>Answer</summary>

No: a character is a string of length 1. `ord("a")` is 97 and `chr(97)` is "a", like `(int) 'a'` in Java.

</details>


### Day 2: Collections (list, dict, set, tuple) with Internals and Big-O

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 61_

**G2660. Why is list.append O(1) when the list sometimes has to grow?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

It over-allocates spare capacity, so copying happens rarely; spread over all appends the cost is constant (amortised O(1)), as with ArrayList.

</details>

**G2661. Why does a dict keep insertion order?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

Since 3.6 CPython stores entries in a dense array in insertion order plus a sparse index table; 3.7 made the order a language guarantee.

</details>

**G2662. Why can a list not be a dict key?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

Keys must be hashable and their hash must not change; a list is mutable, so it has no __hash__. Use a tuple.

</details>

**G2663. How do you build a max-heap with heapq?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

Push negated numbers and negate again when popping, or push (-priority, item) tuples.

</details>

**G2664. What is the cost of x in list versus x in set?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

O(n) for a list (scan); O(1) on average for a set (hash lookup).

</details>

**G2665. How would you replace TreeMap.floorKey?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

Keep a sorted list and use bisect_right(a, x) - 1; the insert is O(n), so it suits read-heavy data.

</details>

**G2666. What does [[0] * 3] * 3 create?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

A list with three references to the same inner list; changing one row changes all three.

</details>

**G2667. Why does sorted() accept a key and not a comparator?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

Keys are computed once per item and compared with normal ordering; functools.cmp_to_key exists for old-style comparators.

</details>

**G2668. Java ArrayList, HashMap, HashSet: what are the Python names?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

`list`, `dict`, `set`. Literals: `[1, 2]`, `{"a": 1}`, `{1, 2}`; note `{}` is an empty dict, the empty set is `set()`.

</details>

**G2669. What is a tuple for?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

An immutable sequence, used for fixed records and as dict keys: `point = (3, 4)`. Java has no built-in tuple; you would write a record.

</details>

**G2670. How do you count things quickly?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

`collections.Counter(words).most_common(3)`. Java: `groupingBy(w -> w, counting())` then sort.

</details>

**G2671. What replaces ArrayDeque?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

`collections.deque`: O(1) append and pop at both ends. `list.pop(0)` is O(n), a classic slowdown.

</details>

**G2672. What does slicing a[1:4] cost and return?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

A new list (a copy) of 3 elements: O(k). Java `subList` returns a view instead.

</details>

**G2673. How do you get a default for a missing key?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

`d.get(k, 0)` or `collections.defaultdict(int)`. Java: `getOrDefault`, `computeIfAbsent`.

</details>

**G2674. What is the Big-O of dict get, set add and list insert(0, x)?**  
`Python for Java devs · Day 2` · session 61
<details><summary>Answer</summary>

Average O(1), average O(1), and O(n), since every element shifts.

</details>


### Day 3: Functions, *args and **kwargs, Lambdas and Comprehensions

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 61_

**G2675. Why is a mutable default argument dangerous?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

Defaults are evaluated once when def runs, so every call shares the same list or dict. Use None and create the object inside.

</details>

**G2676. What are *args and **kwargs?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

*args collects extra positional arguments into a tuple; **kwargs collects extra keyword arguments into a dict. In a call, * and ** spread them back out.

</details>

**G2677. Why do lambdas made in a loop all return the same value?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

Closures look up the loop variable when called, after the loop ended. Bind the value with a default argument or a factory function.

</details>

**G2678. List comprehension or map and filter?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

Comprehensions are the idiomatic choice and usually clearer; map is fine with an existing function such as map(int, parts).

</details>

**G2679. What does nonlocal do?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

It lets a nested function assign to a variable of the enclosing function instead of creating a new local.

</details>

**G2680. How do you memoize in Python?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

functools.lru_cache or functools.cache on a function with hashable arguments.

</details>

**G2681. What is the recursion limit?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

About 1000 frames by default in CPython (sys.getrecursionlimit); deep recursion should be turned into a loop.

</details>

**G2682. Does Python support overloading?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

Not by signature; the last definition wins. functools.singledispatch dispatches on the first argument type if you need it.

</details>

**G2683. How do you define a function with a default argument?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

`def greet(name, greeting="Hello"):`. Java uses overloading instead of defaults.

</details>

**G2684. What is a keyword-only parameter?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

Anything after `*` in the signature must be passed by name: `def connect(host, *, timeout=5)`. It makes call sites readable.

</details>

**G2685. What does a lambda allow and forbid?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

A single expression only, no statements: `key=lambda p: p.age`. Java lambdas can have block bodies.

</details>

**G2686. What does a list comprehension replace in Java?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

A stream of `filter` and `map` collected to a list: `[x * x for x in xs if x % 2 == 0]`.

</details>

**G2687. How do you write a closure that changes an outer variable?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

Declare `nonlocal count` in the inner function. Java lambdas can only capture effectively final variables.

</details>

**G2688. What do any() and all() return for an empty iterable?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

`any([])` is False and `all([])` is True, like `anyMatch` and `allMatch` on an empty stream.

</details>

**G2689. How do you memoise a recursive function?**  
`Python for Java devs · Day 3` · session 61
<details><summary>Answer</summary>

Decorate it with `@functools.lru_cache(maxsize=None)` (or `@cache`); arguments must be hashable.

</details>


### Day 4: OOP, Dataclasses and Dunder Methods

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 62_

**G2690. What is self?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

The instance, passed explicitly as the first parameter of every instance method; Java passes this implicitly.

</details>

**G2691. Does Python have private members?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

No; a single underscore is a convention and a double underscore triggers name mangling, which avoids clashes but is not security.

</details>

**G2692. What happens if you define __eq__ but not __hash__?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

Python sets __hash__ to None, so instances cannot go in sets or be dict keys. Define __hash__ from the same fields or use a frozen dataclass.

</details>

**G2693. Difference between __repr__ and __str__?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

__repr__ is the unambiguous developer view, used by containers and the console; __str__ is the user view used by print; str falls back to repr.

</details>

**G2694. classmethod versus staticmethod?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

A classmethod receives the class and suits factories that work for subclasses; a staticmethod receives nothing and is just a namespaced function.

</details>

**G2695. What is the MRO?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

The method resolution order, a linearisation of the class hierarchy (C3) that decides which parent method is used in multiple inheritance; see Class.__mro__.

</details>

**G2696. Dataclass versus Java record?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

Both generate constructor, equality and text form. A dataclass is mutable unless frozen=True, can have defaults, can exclude fields from comparison, and can add ordering with order=True.

</details>

**G2697. Why is a mutable class attribute dangerous?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

It is shared by every instance, so appending through one object changes it for all, like a static list.

</details>

**G2698. Where is the constructor and what is self?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

`__init__(self, ...)` initialises a new object; `self` is the explicit `this`, passed automatically.

</details>

**G2699. How do you make a field private?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

By convention only: `_name` means internal; `__name` is name-mangled. There is no enforced `private`.

</details>

**G2700. What does @dataclass generate?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

`__init__`, `__repr__` and `__eq__` (plus ordering with `order=True` and hashing with `frozen=True`): close to a Java record.

</details>

**G2701. Which dunder methods match toString, equals and hashCode?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

`__repr__` or `__str__`, `__eq__`, `__hash__`. Defining `__eq__` alone sets `__hash__` to None.

</details>

**G2702. How do you write a getter without changing callers?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

`@property def balance(self): return self._balance`; callers keep writing `acct.balance`.

</details>

**G2703. What are interfaces in Python?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

Abstract base classes (`abc.ABC` with `@abstractmethod`) or structural `typing.Protocol`, which needs no `implements`.

</details>

**G2704. What is the difference between @staticmethod and @classmethod?**  
`Python for Java devs · Day 4` · session 62
<details><summary>Answer</summary>

A staticmethod is a plain function in the class namespace; a classmethod receives the class (`cls`), which makes alternative constructors work with subclasses.

</details>


### Day 5: Errors, Files and Context Managers

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 62_

**G2705. What does else do in a try statement?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

It runs only when the try block raised no exception, before finally; it keeps success-only code out of the try.

</details>

**G2706. Why not use a bare except?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

It also catches KeyboardInterrupt and SystemExit and hides bugs; catch Exception or, better, specific types.

</details>

**G2707. What is EAFP?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

Easier to ask forgiveness than permission: try the operation and handle the exception, instead of checking preconditions first.

</details>

**G2708. How does with work?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

It calls __enter__, runs the block, and always calls __exit__ with any exception; a true return from __exit__ suppresses it.

</details>

**G2709. What does raise X from e do?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

Sets X.__cause__ = e so the traceback shows both, like passing a cause to a Java exception constructor.

</details>

**G2710. Why pass encoding="utf-8" to open?**  
`Python for Java devs · Day 5` · session 62 · also in: Python for Java devs · Day 5
<details><summary>Answer</summary>

The default text encoding depends on the platform locale; being explicit makes files portable.

**Also answered in Python for Java devs · Day 5:**

Without it the default depends on the platform locale, so a file can read differently on another machine.

</details>

**G2711. Does Python have checked exceptions?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

No; nothing forces callers to handle or declare them.

</details>

**G2712. When would you write a context manager?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

For anything with setup and guaranteed cleanup: locks, connections, temporary settings, timers, transactions.

</details>

**G2713. try/catch/finally in Python?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

`try:` / `except ValueError as e:` / `else:` (runs if no exception) / `finally:`.

</details>

**G2714. Are there checked exceptions?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

No. Nothing forces you to catch or declare; document what a function raises instead.

</details>

**G2715. How do you rethrow with a cause?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

`raise ConfigError("bad port") from e`, like `new ConfigError("bad port", e)` in Java.

</details>

**G2716. What replaces try-with-resources?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

The `with` statement: `with open(path) as f:` closes the file even if an exception happens.

</details>

**G2717. How do you write your own context manager quickly?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

`@contextlib.contextmanager` on a generator: setup, `yield`, teardown in `finally`.

</details>

**G2718. How do you read a big file line by line?**  
`Python for Java devs · Day 5` · session 62
<details><summary>Answer</summary>

`for line in f:`: the file object is a lazy iterator, so memory stays small.

</details>


### Day 6: Modules, Packages, venv, pip and pyproject.toml

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 62_

**G2719. What happens when you import a module twice?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

The first import runs the module and caches it in sys.modules; later imports return the cached module without running it again.

</details>

**G2720. What is a virtual environment and why use one?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

A folder with its own interpreter link and site-packages, so each project has isolated dependency versions and you never modify the system Python.

</details>

**G2721. What is __init__.py for?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

It marks a directory as a regular package and runs when the package is imported; it can expose the package API.

</details>

**G2722. requirements.txt versus pyproject.toml?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

pyproject.toml declares the project and its abstract dependencies; requirements.txt (or a lock file) pins exact versions for a reproducible environment.

</details>

**G2723. How do you fix a circular import?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

Move shared code to a third module, import inside the function that needs it, or import the module rather than names from it.

</details>

**G2724. What does ~=2.1 mean?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

Compatible release: at least 2.1 and below 3.0.

</details>

**G2725. Why python -m pip instead of pip?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

It guarantees pip runs with the same interpreter, so packages land in the environment you expect.

</details>

**G2726. What is a wheel?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

A built distribution archive (.whl) that installs without a build step, the Python counterpart of a JAR.

</details>

**G2727. What is a module and a package?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

A module is one .py file; a package is a folder of modules (usually with `__init__.py`). Java: a class file and a package.

</details>

**G2728. What does if __name__ == "__main__": do?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

Runs code only when the file is executed directly, not when it is imported; it is where `main` goes.

</details>

**G2729. Why use a virtual environment?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

Each project gets its own installed packages, like a per-project Maven repository, so versions do not clash.

</details>

**G2730. What is pyproject.toml?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

The project file with `[build-system]`, `[project]` (name, version, dependencies) and `[tool.*]` sections: Python's pom.xml.

</details>

**G2731. What does ~=1.4 mean in a dependency?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

Compatible release: at least 1.4 and below 2.0 (>=1.4, ==1.*).

</details>

**G2732. Why are circular imports a problem?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

A module half-way through loading is seen by the other; names defined later are missing. Move shared code to a third module or import inside a function.

</details>

**G2733. Why should you not run pip with sudo?**  
`Python for Java devs · Day 6` · session 62
<details><summary>Answer</summary>

It changes the system Python that the operating system relies on; install into a venv instead.

</details>


### Day 7: Iterators, Generators and Decorators

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 63_

**G2734. What is the difference between an iterable and an iterator?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

An iterable returns a new iterator from __iter__ (a list); an iterator has __next__, returns itself from __iter__, and is used up after one pass.

</details>

**G2735. What does yield do?**  
`Python for Java devs · Day 7` · session 63 · also in: Python for Java devs · Day 7
<details><summary>Answer</summary>

It makes the function a generator: calling it returns a generator object; each next() runs until the next yield, returns that value and pauses with local state intact.

**Also answered in Python for Java devs · Day 7:**

Turns a function into a generator that pauses at each yield and resumes on the next `next()`; values are produced lazily.

</details>

**G2736. Generator expression versus list comprehension?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

A generator expression is lazy and uses constant memory but can be consumed once; a list comprehension builds the whole list immediately.

</details>

**G2737. Why does groupby give several groups for the same key?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

It groups only consecutive items with equal keys; sort by the same key first.

</details>

**G2738. What is a decorator?**  
`Python for Java devs · Day 7` · session 63 · also in: Python for Java devs · Day 7
<details><summary>Answer</summary>

A callable that takes a function (or class) and returns a replacement, applied with @ syntax: @d def f is f = d(f).

**Also answered in Python for Java devs · Day 7:**

A function that takes a function and returns a replacement; `@timed` above `def f` means `f = timed(f)`. Spring AOP does this with proxies.

</details>

**G2739. Why use functools.wraps?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

It copies __name__, __doc__, __wrapped__ and other metadata to the wrapper, so logs, help, and frameworks see the original function.

</details>

**G2740. How do you write a decorator with arguments?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

An outer function takes the arguments and returns the actual decorator, which returns the wrapper.

</details>

**G2741. In what order are stacked decorators applied?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

Bottom-up when defining (the one nearest the def wraps first); on each call the top wrapper runs first.

</details>

**G2742. What protocol does a for loop use?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

`iter(obj)` gives an iterator; `next(it)` returns items until it raises StopIteration. Java: `Iterable.iterator()`, `hasNext()`, `next()`.

</details>

**G2743. Can you iterate a generator twice?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

No. It is exhausted after one pass; create a new one or store the values in a list.

</details>

**G2744. Why use functools.wraps in a decorator?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

It copies the name, docstring and signature onto the wrapper, so logs, help and frameworks see the original function.

</details>

**G2745. What does yield from do?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

Delegates to another iterable and yields all its items, which makes recursive generators short.

</details>

**G2746. Which itertools functions are most useful?**  
`Python for Java devs · Day 7` · session 63
<details><summary>Answer</summary>

`islice`, `chain`, `groupby` (on sorted data), `accumulate`, `product`, `permutations`, `combinations`.

</details>


### Day 8: Type Hints and Testing (unittest runs here, pytest is shown)

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 63_

**G2747. Are type hints enforced?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

No; Python stores them in __annotations__ but does not check them. Type checkers (mypy, pyright) and libraries that read hints (pydantic, FastAPI) use them.

</details>

**G2748. Optional[str] versus str | None?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

They are the same; | syntax is available since 3.10 and is the modern style.

</details>

**G2749. What is a Protocol?**  
`Python for Java devs · Day 8` · session 63 · also in: Python for Java devs · Day 8
<details><summary>Answer</summary>

A class describing required methods for structural typing: any object with those methods satisfies it without inheriting from it.

**Also answered in Python for Java devs · Day 8:**

A structural interface: any class with the right methods matches, with no `implements` declaration.

</details>

**G2750. unittest or pytest?**  
`Python for Java devs · Day 8` · session 63 · also in: Python for Java devs · Day 8
<details><summary>Answer</summary>

unittest is built in and JUnit-like; pytest is third-party, needs less code (plain assert, fixtures, parametrize) and is what most teams use. pytest can also run unittest tests.

**Also answered in Python for Java devs · Day 8:**

unittest is in the standard library (JUnit-like classes); pytest is third-party, uses plain `assert` and fixtures, and is what most teams use.

</details>

**G2751. How do you mock a dependency?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

unittest.mock.Mock for injected objects, or patch("module.name") to replace a name where the code under test looks it up.

</details>

**G2752. What is a fixture in pytest?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

A function marked @pytest.fixture that provides setup (and teardown after yield); tests receive it by naming it as a parameter.

</details>

**G2753. How would you test without fixed examples?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

Property-based or random testing: generate inputs, compare against a slow reference or check invariants, and use planted bugs to prove the test can fail.

</details>

**G2754. Why is isinstance(True, int) True?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

bool is a subclass of int in Python, so code that validates ints must exclude bools explicitly when that matters.

</details>

**G2755. Are type hints checked at run time?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

No. A checker such as mypy or pyright reads them before running; Python ignores them when executing.

</details>

**G2756. How do you write "a list of ints or None"?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

`list[int] | None` (Python 3.10+). Java: `@Nullable List<Integer>`.

</details>

**G2757. What is a fixture?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

Setup code a test asks for by parameter name in pytest (`def test_x(tmp_path)`), or `setUp`/`tearDown` in unittest, like JUnit `@BeforeEach`.

</details>

**G2758. How do you replace a dependency in a test?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

`unittest.mock.patch("module.name")` swaps it during the test, like Mockito with `@MockBean`.

</details>

**G2759. What does parametrize do?**  
`Python for Java devs · Day 8` · session 63
<details><summary>Answer</summary>

Runs one test function for several argument sets, like JUnit `@ParameterizedTest`.

</details>


### Day 9: Async Basics and FastAPI Concepts

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 63_

**G2760. What is the GIL and when does it matter?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

A lock in CPython that lets one thread run Python bytecode at a time; it limits CPU-bound threaded code, not I/O-bound code, because waiting releases it.

</details>

**G2761. asyncio versus threads?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

asyncio runs many coroutines on one thread with explicit await points, cheap and predictable for I/O; threads suit blocking libraries; neither speeds up CPU-bound Python.

</details>

**G2762. What happens if you call a blocking function inside async def?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

The event loop stops until it returns, so every other request and task waits; use an async library or asyncio.to_thread.

</details>

**G2763. gather versus TaskGroup?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

Both run tasks concurrently; TaskGroup (3.11+) cancels remaining tasks when one fails and raises an ExceptionGroup, giving structured concurrency.

</details>

**G2764. def or async def for a FastAPI endpoint?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

async def when you await async libraries; plain def when you call blocking libraries, which FastAPI then runs in a thread pool.

</details>

**G2765. How does FastAPI validate a request body?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

The parameter is a pydantic model; FastAPI parses the JSON into it, converting and validating by type hints and Field constraints, and returns 422 with all errors on failure.

</details>

**G2766. What is Depends?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

FastAPI dependency injection: a function whose result is passed into the endpoint; dependencies can depend on others and can yield for setup and teardown.

</details>

**G2767. How do you limit calls to a rate-limited API?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

A Semaphore for concurrency, a token bucket or sliding window for rate, timeouts per call, and retries with exponential backoff on 429 or 5xx.

</details>

**G2768. What does async def return when called?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

A coroutine object; nothing runs until it is awaited or scheduled on the event loop.

</details>

**G2769. gather or TaskGroup?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

Both run coroutines concurrently. TaskGroup (3.11+) cancels the siblings when one fails and raises an ExceptionGroup, which is safer.

</details>

**G2770. Why is time.sleep inside async code a bug?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

It blocks the only event-loop thread, so every other task stops; use `await asyncio.sleep` or `asyncio.to_thread`.

</details>

**G2771. How do you limit concurrent calls to an API?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

An `asyncio.Semaphore(n)` around each call, like a Java Semaphore around a thread pool.

</details>

**G2772. Should a FastAPI endpoint be def or async def?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

async def only if everything inside is awaited; a plain def runs in a threadpool and is safe for blocking libraries. FastAPI's docs say "if you just don't know, use normal def".

</details>

**G2773. What does Depends() do?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

Declares a dependency that FastAPI calls and injects per request, cached within the request, similar to Spring injection but per call.

</details>

**G2774. What gives FastAPI request validation?**  
`Python for Java devs · Day 9` · session 63
<details><summary>Answer</summary>

Pydantic models from type hints: a wrong type returns 422 with details; Spring uses @Valid with Bean Validation.

</details>


### Day 10: numpy and pandas Concepts for AI Work (with Pure-Python Versions That Run)

_Source: [python-for-java-devs/revision/flashcards.md](../python-for-java-devs/revision/flashcards.md), session 64_

**G2775. Why is numpy faster than a Python list?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

It stores typed values contiguously and runs loops in compiled C code; a list stores pointers to separate objects and loops in the interpreter.

</details>

**G2776. Explain broadcasting.**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Shapes are compared from the right; dimensions must be equal or 1, and size-1 (or missing) dimensions are stretched without copying, so a row can be added to every row of a matrix.

</details>

**G2777. How do you compute cosine similarity for many vectors at once?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Normalise rows to unit length, then one matrix-vector product gives all cosines; take the top k with argsort or argpartition.

</details>

**G2778. Why subtract the maximum in softmax?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

softmax is unchanged by subtracting a constant, and it keeps exponents at most 0, avoiding overflow.

</details>

**G2779. What is a DataFrame?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

A table of named columns, each a typed Series sharing one row index, with vectorised operations, grouping, joins and missing-value handling.

</details>

**G2780. How do you handle missing values?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Detect with isna; then drop, forward-fill, fill with a statistic, or interpolate, depending on what the gap means; never compare to NaN with ==.

</details>

**G2781. View or copy?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

numpy basic slices are views sharing memory; boolean or fancy indexing makes copies; in pandas 3 every selection behaves as a copy because of Copy-on-Write.

</details>

**G2782. float32 or float64 for embeddings?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

float32 halves memory and is precise enough for similarity search; keep float64 for numerically sensitive calculations.

</details>

**G2783. Why is numpy fast?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Typed values stored contiguously, with loops in compiled C instead of the interpreter.

</details>

**G2784. State the broadcasting rule.**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Compare shapes from the right; each pair must be equal or contain a 1; missing dimensions count as 1.

</details>

**G2785. What does axis=0 mean in a sum?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Sum down the rows: the row axis disappears and you get one value per column.

</details>

**G2786. How do you find the 5 most similar embeddings?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Normalise, compute `docs @ q`, then take the top 5 with argsort or argpartition.

</details>

**G2787. Why subtract the max in softmax?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

softmax is unchanged by a constant shift, and it prevents exp overflow.

</details>

**G2788. What is a pandas left join?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

`pd.merge(a, b, on="id", how="left")`: every left row kept, NaN where nothing matched, repeated for multiple matches.

</details>

**G2789. What changed in pandas 3 about copies?**  
`Python for Java devs · Day 10` · session 64
<details><summary>Answer</summary>

Copy-on-Write is default: any selection behaves like a copy, so changing it never changes the original DataFrame.

</details>


## Step 6c: Frontend for backend devs (139 cards)
> **In one line:** every Frontend for backend devs card in day order, tagged with its day and review session.
>
> **Picture:** one drawer of a card-index cabinet, sorted front to back.


### Day 1: How the Browser Works (HTML, CSS, DOM, Rendering, the Request Lifecycle)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 65_

**G2790. What happens when you type a URL and press Enter?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

URL parsing, DNS, TCP and TLS, an HTTP request with cookies, the server response, HTML parsing into the DOM, CSS into the CSSOM, render tree, layout, paint, composite; scripts and images load along the way.

</details>

**G2791. What is the DOM?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

The tree of objects the browser builds from HTML; JavaScript reads and changes it, and changes trigger layout and paint.

</details>

**G2792. What is the difference between display:none and visibility:hidden?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

display:none removes the element from the render tree and layout; visibility:hidden keeps its space but draws nothing.

</details>

**G2793. defer versus async?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

Both download without blocking the parser; defer runs after parsing in document order, async runs as soon as it arrives in any order.

</details>

**G2794. What is an origin?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

Scheme, host and port together; the same-origin policy isolates pages and is relaxed only by CORS.

</details>

**G2795. What is a reflow and how do you avoid unnecessary ones?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

Recomputing layout; batch DOM writes, avoid reading layout properties between writes, and animate transform and opacity.

</details>

**G2796. How does event delegation work?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

Events bubble, so one listener on a parent can handle events from all its children by checking event.target.

</details>

**G2797. How do HTTP caching headers affect a frontend deploy?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

Hashed asset names can be cached for a year; index.html must be revalidated so it points at the new hashes.

</details>

**G2798. What happens between typing a URL and seeing a page, in five steps?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

DNS lookup, TCP and TLS connection, HTTP request and response, parsing HTML into the DOM (fetching CSS and scripts), then style, layout, paint and composite.

</details>

**G2799. What is the DOM, in Java terms?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

A live tree of node objects built from the HTML, like a parsed org.w3c.dom.Document that JavaScript can read and change; changes are re-rendered on screen.

</details>

**G2800. Why does a script tag in the head slow the first paint, and what fixes it?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

A classic script blocks HTML parsing while it downloads and runs; add defer (or type="module", which defers by default) so parsing continues.

</details>

**G2801. What is the difference between layout (reflow) and paint?**  
`Frontend for backend devs · Day 1` · session 65
<details><summary>Answer</summary>

Layout computes sizes and positions of boxes; paint fills in pixels. Changing width triggers layout, changing colour only paint, and transform or opacity often only compositing.

</details>


### Day 2: HTML and Accessibility Essentials

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 65_

**G2802. Why use semantic HTML?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

Elements carry meaning and behaviour: keyboard support, roles for screen readers, structure for search engines, and less code.

</details>

**G2803. div with onclick or button?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

button: focusable, Enter and Space work, announced as a button; the div needs tabindex, key handling and a role to match.

</details>

**G2804. What is the first rule of ARIA?**  
`Frontend for backend devs · Day 2` · session 65 · also in: Frontend for backend devs · Day 2
<details><summary>Answer</summary>

Do not use ARIA when a native element provides the semantics and behaviour.

**Also answered in Frontend for backend devs · Day 2:**

Do not use ARIA if a native HTML element already has the semantics you need; ARIA changes what is announced, not behaviour.

</details>

**G2805. How does a screen reader know what an input is?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

Its accessible name: aria-labelledby, aria-label, an associated label, then weaker fallbacks.

</details>

**G2806. What is the WCAG AA contrast requirement?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

4.5:1 for normal text, 3:1 for large text and for UI components.

</details>

**G2807. alt="" versus no alt?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

alt="" marks a decorative image to skip; a missing alt is an error and readers may announce the file name.

</details>

**G2808. What does tabindex="-1" do?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

Makes an element focusable by script but removes it from the Tab sequence.

</details>

**G2809. How do you prevent XSS when showing user text?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

Escape it, or use textContent or framework bindings; never put user text into innerHTML.

</details>

**G2810. What is semantic HTML and why does a backend developer care?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

Elements that say what content is (header, nav, main, button, table) instead of generic div; screen readers, search engines and tests rely on it, as an API relies on correct status codes.

</details>

**G2811. Why is a div with a click handler not a button?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

It is not focusable, not announced as a button and does not react to Enter or Space; a real button gets all of that for free.

</details>

**G2812. How do you label a form input properly?**  
`Frontend for backend devs · Day 2` · session 65
<details><summary>Answer</summary>

A label element with for matching the input id (or wrapping the input); placeholder text is not a label.

</details>


### Day 3: CSS Layout (Box Model, Flexbox, Grid, Responsive Design)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 65_

**G2813. Explain the box model.**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

Content, padding, border, margin; with content-box, width is the content only; with border-box it includes padding and border.

</details>

**G2814. Flexbox or grid?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

Flexbox for one direction (toolbars, rows of items); grid for two dimensions (page shells, galleries); they combine well.

</details>

**G2815. How do you centre a div?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

On the parent: display:flex with justify-content and align-items center, or display:grid with place-items:center.

</details>

**G2816. What does flex: 1 mean?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

flex-grow 1, flex-shrink 1, flex-basis 0, so siblings with flex: 1 share space equally.

</details>

**G2817. What is an fr?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

A share of the space left in the grid container after fixed tracks and gaps.

</details>

**G2818. What is mobile-first?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

Base styles for small screens, then min-width media queries that add layout for larger screens.

</details>

**G2819. Why does z-index not work?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

The element is not positioned, or it is inside a stacking context whose own order is lower.

</details>

**G2820. em versus rem?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

em is relative to the element font size and compounds when nested; rem is relative to the root font size.

</details>

**G2821. What does box-sizing: border-box change?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

width and height include padding and border, so a 200px box stays 200px wide after adding padding; most projects set it on every element.

</details>

**G2822. Flexbox or grid: when do you use which?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

Flexbox for one dimension (a row of buttons, a navbar); grid for two dimensions (page layout, card grids with aligned rows and columns).

</details>

**G2823. How does CSS decide which rule wins?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

Importance, then specificity (inline style, ids, classes and attributes, elements), then source order: the later rule wins among equals.

</details>

**G2824. What does mobile-first responsive CSS mean?**  
`Frontend for backend devs · Day 3` · session 65
<details><summary>Answer</summary>

Write the base styles for small screens, then add min-width media queries that adjust the layout for wider screens.

</details>


### Day 4: JavaScript Core for Java Developers (Types, Equality Traps, Scope, Closures, this)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 65_

**G2825. == versus ===?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

=== compares type and value without conversion; == converts types first; always use === (x == null is the one accepted shortcut).

</details>

**G2826. null versus undefined?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

undefined means a value was never assigned; null is an explicit "no value"; typeof null is "object" for historical reasons.

</details>

**G2827. What is a closure?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

A function together with the variables of the scope where it was created, which it keeps access to after that scope ends.

</details>

**G2828. let, const, var?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

let and const are block-scoped (const cannot be reassigned); var is function-scoped and hoisted; avoid var.

</details>

**G2829. How is this determined?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

By the call: obj.f() sets this to obj, a plain call leaves it undefined in strict mode, new sets a new object, bind fixes it, and arrow functions use the outer this.

</details>

**G2830. Why is 0.1 + 0.2 not 0.3?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

Numbers are binary IEEE 754 doubles, which cannot represent 0.1 exactly; Java doubles behave the same.

</details>

**G2831. What is hoisting?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

Declarations are processed before code runs: function declarations are fully available, var is undefined until assigned, and let and const are in the temporal dead zone.

</details>

**G2832. How do you deep-copy an object?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

structuredClone (or a library); spread and Object.assign copy one level only.

</details>

**G2833. Name three JavaScript values that are falsy but are not false.**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

Any three of 0, -0, 0n, "" (empty string), null, undefined and NaN. Empty arrays and objects are truthy.

</details>

**G2834. Why does 0.1 + 0.2 !== 0.3, and what do you use for money?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

Numbers are IEEE-754 doubles, exactly like Java double; use integer minor units (paise, cents) or a decimal library, and send money as strings in JSON.

</details>

**G2835. let, const or var?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

const by default, let when you must reassign, never var: var is function-scoped and hoisted, which causes the classic loop-closure bug.

</details>

**G2836. What does this refer to inside an arrow function?**  
`Frontend for backend devs · Day 4` · session 65
<details><summary>Answer</summary>

The this of the surrounding code: arrow functions do not have their own this, which makes them safe for callbacks.

</details>


### Day 5: Asynchronous JavaScript (Event Loop, Promises, async/await, fetch)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 66_

**G2837. What is the event loop?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

The loop that runs one task at a time on the main thread, draining all microtasks after each task, so callbacks run when the stack is empty.

</details>

**G2838. Microtask versus task?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

Microtasks (promise callbacks, queueMicrotask) run right after the current task, all of them; tasks (timers, I/O, events) run one per loop turn.

</details>

**G2839. Why does setTimeout(fn, 0) not run immediately?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

It queues a task, which runs only after the current code and all microtasks finish; browsers also clamp nested timers.

</details>

**G2840. Promise.all versus allSettled?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

all rejects as soon as one input rejects; allSettled always fulfils with a status for every input.

</details>

**G2841. Does fetch reject on a 500?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

No. It rejects only on network errors or abort; check response.ok or response.status.

</details>

**G2842. How do you cancel a fetch?**  
`Frontend for backend devs · Day 5` · session 66 · also in: Frontend for backend devs · Day 5
<details><summary>Answer</summary>

Pass signal from an AbortController and call abort(), or use AbortSignal.timeout(ms).

**Also answered in Frontend for backend devs · Day 5:**

Pass the signal of an AbortController and call abort(); AbortSignal.timeout(ms) gives a timeout signal.

</details>

**G2843. async/await versus then?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

Same promises underneath; await reads sequentially and lets try/catch handle errors, then is useful for small chains.

</details>

**G2844. How is this different from Java threads?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

JavaScript code never runs in parallel on the main thread; waiting is done by the runtime, not by blocked threads, so there are no locks but long code blocks everything.

</details>

**G2845. Order these: synchronous code, a promise callback, a setTimeout(0) callback.**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

Synchronous code first, then microtasks (promise callbacks), then the next macrotask (the timer).

</details>

**G2846. What is the difference between Promise.all and Promise.allSettled?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

all rejects as soon as one promise rejects; allSettled waits for all and reports each result, like collecting every CompletableFuture outcome.

</details>

**G2847. Does fetch reject on a 404 or 500?**  
`Frontend for backend devs · Day 5` · session 66
<details><summary>Answer</summary>

No. It resolves with a Response whose ok is false; only network failures (and aborts) reject.

</details>


### Day 6: TypeScript for Java Developers (Types, Interfaces, Generics, Narrowing)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 66_

**G2848. interface versus type?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

Both describe shapes; interfaces can be reopened and extended with extends; type aliases can also name unions, tuples and computed types. Pick one style per codebase.

</details>

**G2849. any versus unknown?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

any disables checking; unknown accepts anything but must be narrowed before use, so it is the safe choice for untrusted data.

</details>

**G2850. What is structural typing?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

Compatibility is decided by the members a value has, not by declared names; Java is nominal.

</details>

**G2851. What is a discriminated union?**  
`Frontend for backend devs · Day 6` · session 66 · also in: Frontend for backend devs · Day 6
<details><summary>Answer</summary>

A union whose members share a literal field (kind or type); checking it narrows to one member.

**Also answered in Frontend for backend devs · Day 6:**

A union of object types that share a literal field such as kind or status, so a switch on that field narrows to one member, like a sealed interface with records.

</details>

**G2852. What does never mean?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

A type with no values: the result of a function that always throws, or what is left after all cases are handled.

</details>

**G2853. Why can TypeScript not check API responses?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

Types are erased at compile time; runtime data must be checked with code such as type guards or a schema library.

</details>

**G2854. What does strict mode turn on?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

strictNullChecks, noImplicitAny, strictFunctionTypes and other checks; it should be on for all new code.

</details>

**G2855. as versus satisfies?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

as overrides the inferred type without checking; satisfies validates against a type and keeps the precise inferred type.

</details>

**G2856. Structural or nominal typing: which does TypeScript use?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

Structural: any value with the right shape fits a type, even without implements. Java is nominal.

</details>

**G2857. What is the difference between unknown and any?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

any switches checking off; unknown accepts anything but forces you to narrow before use, so it is the safe choice for parsed JSON.

</details>

**G2858. Do TypeScript types exist at run time?**  
`Frontend for backend devs · Day 6` · session 66
<details><summary>Answer</summary>

No. They are erased, so incoming data must be validated at run time (with a schema or hand-written checks) before trusting a type.

</details>


### Day 7: React Fundamentals (Components, Props, State, Rendering)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 66_

**G2859. What is JSX?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

Syntax that compiles to function calls creating element objects; it is not HTML and not a template language.

</details>

**G2860. Props versus state?**  
`Frontend for backend devs · Day 7` · session 66 · also in: Frontend for backend devs · Day 7
<details><summary>Answer</summary>

Props are read-only inputs from the parent; state is data the component owns and changes with a setter, which triggers a re-render.

**Also answered in Frontend for backend devs · Day 7:**

Props are inputs passed by the parent and read-only; state is data the component owns and changes with a setter, which triggers a re-render.

</details>

**G2861. What triggers a re-render?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

A state change in the component (compared with Object.is), a re-render of its parent, or a context change.

</details>

**G2862. Why are keys needed?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

So React can match list items between renders and keep their state and DOM nodes; they must be stable and unique among siblings.

</details>

**G2863. What is the virtual DOM?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

The tree of plain element objects React builds on each render; React compares it with the previous one and applies minimal DOM changes.

</details>

**G2864. Why must state be immutable?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

React detects changes by reference; a mutated object is the same reference, so React skips the update and memoised children see stale data.

</details>

**G2865. What does lifting state up mean?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

Moving shared state to the closest common ancestor and passing values and callbacks down.

</details>

**G2866. Is setState synchronous?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

No; it queues an update and React batches updates in an event into one re-render; the variable in the current render does not change.

</details>

**G2867. What is a React component, in Java terms?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

A function from props to a description of UI (JSX), closer to a pure template method than to a stateful object.

</details>

**G2868. Why do list items need a key?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

So React can match items between renders; use a stable id, not the array index, or state moves to the wrong row when the list changes.

</details>

**G2869. Why must state be updated immutably?**  
`Frontend for backend devs · Day 7` · session 66
<details><summary>Answer</summary>

React compares old and new state by reference; mutating an array in place keeps the same reference, so React may skip the re-render.

</details>


### Day 8: React Hooks (useState, useEffect, useRef, useMemo, useReducer, useContext, Custom Hooks, Common Bugs)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 66_

**G2870. What are the rules of hooks?**  
`Frontend for backend devs · Day 8` · session 66 · also in: Frontend for backend devs · Day 8
<details><summary>Answer</summary>

Call hooks only at the top level of components or custom hooks, in the same order every render; never in conditions, loops or callbacks.

**Also answered in Frontend for backend devs · Day 8:**

Call hooks only at the top level of a component or custom hook, never in loops, conditions or nested functions, so the call order is the same every render.

</details>

**G2871. When does useEffect run?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

After the render is committed: after every render without a dependency array, once with [], or when a dependency changes by Object.is.

</details>

**G2872. What is the cleanup function for?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

Undoing the effect (unsubscribe, clear timers, abort requests) before the next run and on unmount.

</details>

**G2873. useMemo versus useCallback?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

useMemo caches a computed value; useCallback caches a function; both keep the old result while dependencies are unchanged.

</details>

**G2874. useRef versus useState?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

Both persist between renders; changing state re-renders, changing ref.current does not.

</details>

**G2875. What is a stale closure?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

A callback that captured values from an old render, such as an interval created with [] that keeps reading the first count.

</details>

**G2876. When use useReducer?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

When state has several related parts or transitions depend on the event type; the reducer is pure and testable.

</details>

**G2877. Why does my effect run twice?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

Strict Mode in development mounts, unmounts and mounts again to check cleanups; production runs it once.

</details>

**G2878. What do the dependencies of useEffect mean?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

The effect re-runs after a render in which any listed value changed; an empty array means after the first render only; no array means after every render.

</details>

**G2879. What is a stale closure in a hook?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

A callback that captured state from an earlier render and keeps using the old value; fix with the functional updater or correct dependencies.

</details>

**G2880. When do you reach for useRef?**  
`Frontend for backend devs · Day 8` · session 66
<details><summary>Answer</summary>

For a mutable value that must survive renders without causing one (a timer id, the previous value) or for a reference to a DOM element.

</details>


### Day 9: Forms, Routing and State Management

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 67_

**G2881. Controlled versus uncontrolled components?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

Controlled inputs take value from state and report changes with onChange; uncontrolled inputs keep their own value, read with FormData or a ref.

</details>

**G2882. How does client-side routing work?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

The router matches the URL to a route, renders it, and changes the URL with history.pushState; popstate handles back and forward.

</details>

**G2883. Why does a refresh on a deep link 404?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

The server has no file at that path; it must return index.html for non-API routes so the client router can take over.

</details>

**G2884. Where should state live?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

In the smallest scope that works: component, common parent, URL, server cache or global store; derive everything else.

</details>

**G2885. Context versus Redux or Zustand?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

Context passes values down; with a reducer it is enough for small global state. Stores add selectors (fewer re-renders), devtools and middleware.

</details>

**G2886. What is server state?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

Data owned by the backend; manage it with a cache library that handles loading, staleness, refetching and invalidation.

</details>

**G2887. What is an optimistic update?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

Showing the expected result before the server confirms, and rolling back if the request fails.

</details>

**G2888. Is client-side validation enough?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

No. It is for user experience; the server must validate again because requests can be crafted by hand.

</details>

**G2889. Controlled or uncontrolled input?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

Controlled: React state holds the value and onChange updates it (easy validation); uncontrolled: the DOM holds it and you read it on submit (less code).

</details>

**G2890. Where do you validate a form?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

In the browser for fast feedback and on the server for security; the server is the source of truth and its 400 errors must be shown next to fields.

</details>

**G2891. What is client-side routing?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

Changing the URL with the History API and rendering a different component without a full page load; the server must return index.html for those URLs.

</details>

**G2892. When do you need a global state library?**  
`Frontend for backend devs · Day 9` · session 67
<details><summary>Answer</summary>

Only when many distant components share state that props and context make awkward; server data usually belongs in a query cache instead.

</details>


### Day 10: Calling a Spring Boot API (CORS, JWT Storage Trade-offs, CSRF, Error Handling)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 67_

**G2893. What is CORS and who enforces it?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

A header-based protocol that lets a server allow other origins to read its responses; the browser enforces it, not the server.

</details>

**G2894. When is a preflight sent?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

For methods other than GET, HEAD and POST, for non-safelisted headers such as Authorization, or for content types other than form, multipart and text/plain.

</details>

**G2895. Why can credentials not be used with Access-Control-Allow-Origin: *?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

Browsers require an explicit origin for credentialed requests so a server cannot accidentally share user data with every site.

</details>

**G2896. Where should a JWT be stored?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

It is a trade-off: localStorage is exposed to XSS; HttpOnly cookies resist XSS theft but need CSRF protection; memory plus a refresh cookie is a common balance.

</details>

**G2897. What is CSRF and how does Spring prevent it?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

Another site making the browser send authenticated requests; Spring requires a token the attacker cannot read, sent in a header or parameter.

</details>

**G2898. Session versus JWT?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

Sessions are server-side state with an opaque cookie and easy revocation; JWTs are self-contained and stateless but hard to revoke before expiry.

</details>

**G2899. How do you avoid CORS entirely?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

Serve the app and the API from one origin: a dev proxy in development and same-origin hosting or a reverse proxy in production.

</details>

**G2900. How should the client handle a 401?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

Try one shared token refresh and retry; if that fails, send the user to login and return to the original page afterwards.

</details>

**G2901. Who enforces CORS?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

The browser. The server only sends headers; curl and Postman ignore CORS.

</details>

**G2902. Why is a JWT payload not secret?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

It is only base64url-encoded; anyone holding the token can read it. The signature prevents changes, not reading.

</details>

**G2903. What does SameSite=Lax do?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

It stops the browser from sending the cookie on most cross-site sub-requests (fetch, images, forms that POST) while still sending it on top-level link navigation.

</details>

**G2904. Why share one refresh promise between parallel 401s?**  
`Frontend for backend devs · Day 10` · session 67
<details><summary>Answer</summary>

So only one refresh call happens; with rotating refresh tokens parallel refreshes would invalidate each other and log the user out.

</details>


### Day 11: Testing and Build Tools (npm, Vite, Linting, Vitest; Shown, Not Run)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 67_

**G2905. What is the difference between dependencies and devDependencies?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

Dependencies are needed at run time and bundled for the browser; devDependencies are build and test tools. It is close to Maven's compile versus test or provided scopes.

</details>

**G2906. Why commit package-lock.json, and when do you use npm ci?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

The lockfile pins the exact tree so every install is identical; npm ci installs exactly that, from scratch, and fails if it is out of date, which is what CI needs.

</details>

**G2907. What does ^1.4.2 allow? And ^0.4.2?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

^1.4.2 allows >=1.4.2 <2.0.0; ^0.4.2 allows only >=0.4.2 <0.5.0, because the caret keeps the left-most non-zero part fixed.

</details>

**G2908. What does Vite do differently in dev and build?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

In dev it serves native ES modules with hot module replacement and no bundling; in build it bundles with Rollup, tree-shakes, minifies and writes content-hashed files to dist.

</details>

**G2909. What is tree shaking and what defeats it?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

Dropping exports that are never imported, based on static import and export statements; CommonJS modules, side effects at module level and namespace imports of huge libraries defeat it.

</details>

**G2910. How do you keep secrets out of a frontend?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

You cannot hide anything that ships to the browser; keep secrets on the server and expose only public values through VITE_ variables.

</details>

**G2911. How do you test a component that calls an API?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

Inject or mock the client (vi.fn or MSW), render with Testing Library, act like a user, and assert on what appears on screen and on what the mock received.

</details>

**G2912. Why is tsc --noEmit needed if Vite compiles TypeScript?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

Vite only removes types for speed; tsc is the only step that checks them.

</details>

**G2913. What is the frontend equivalent of mvn verify?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

A script chain: npm ci, then lint, tsc --noEmit, the tests and the build, usually as separate CI steps.

</details>

**G2914. Why can a VITE_ variable never hold a secret?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

Vite pastes its value into the JavaScript bundle at build time, and anyone can download the bundle.

</details>

**G2915. What is hot module replacement?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

The dev server swaps an edited module in the running page without a full reload, keeping state where possible.

</details>

**G2916. What is the test pyramid for a frontend?**  
`Frontend for backend devs · Day 11` · session 67
<details><summary>Answer</summary>

Many unit tests, a good number of component tests, a few contract tests and a handful of end-to-end tests.

</details>


### Day 12: A Full-Stack Mini Project (a React UI for the URL Shortener)

_Source: [frontend-for-backend-devs/revision/flashcards.md](../frontend-for-backend-devs/revision/flashcards.md), session 67_

**G2917. Walk me through the architecture.**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

A React and TypeScript single-page app built with Vite, served as static files by the Spring Boot service that also exposes the REST API and the redirect endpoint; PostgreSQL stores links and Redis caches lookups. In development Vite proxies /api to Spring, so there is one origin and no CORS.

</details>

**G2918. How does the frontend handle errors?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

One fetch wrapper turns non-2xx responses into an ApiError with the problem+json body and Retry-After; a table maps 400 to the URL field, 409 to the alias field, 429 to a countdown and 5xx to a retry banner.

</details>

**G2919. How did you avoid duplicate links from double clicks?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

The form is a reducer whose submit action is ignored while a request is in flight, and the button is disabled; late responses are ignored unless the form is still submitting.

</details>

**G2920. How do short codes and app routes coexist?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

App route names are reserved words that cannot be aliases, Spring forwards only those routes to index.html, everything under /api and /assets has its own handler, and any other single segment is treated as a code.

</details>

**G2921. Where is the API key kept?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

Users type it when they delete; it is held in memory for the session and never stored in localStorage or built into the bundle.

</details>

**G2922. How is it tested?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

Unit tests for the validator and reducer, component tests with a mocked client, MockMvc tests on the Spring side for the same contract, and one Playwright test that creates and follows a link against the real jar.

</details>

**G2923. What would you do next?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

Generate the TypeScript types from the OpenAPI document, add an expiry date picker with time-zone handling, and add a small dashboard that polls click counts.

</details>

**G2924. Why does a single-page app need SPA forwarding on the server?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

Deep links such as /stats/abc are client routes; after a refresh the server must answer with index.html instead of 404.

</details>

**G2925. Why reserve app route names in a URL shortener?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

Otherwise someone can create an alias such as stats that captures the app route.

</details>

**G2926. Optimistic update: what must you add?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

A rollback when the server call fails, restoring the item at its original position.

</details>

**G2927. Why mirror the Java DTOs as TypeScript types?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

So the compiler checks every use of the API data in the UI; generating them from OpenAPI keeps both sides in sync.

</details>

**G2928. What cache headers does the packaged app need?**  
`Frontend for backend devs · Day 12` · session 67
<details><summary>Answer</summary>

Immutable, one-year caching for content-hashed assets and no-cache for index.html.

</details>
