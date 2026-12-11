# Flashcards (cumulative)

**How to use:** Read the question, say your answer out loud (or write it), then open the answer. Mark the ones you missed and come back to them tomorrow. That's called *spaced repetition*: your brain remembers best when it almost forgets.

Answers are hidden inside ▶ **Answer** arrows. Click them to open (works in GitHub, VS Code preview, Obsidian). In a plain text editor you'll see the answer directly below the question.

_Built from the interview sections of every day note, plus the internals notes and practice sets. This file is rebuilt and extended as new notes are added._

**Total cards: 939**


## Day 1: What is a Program? (Java Basics)  
> **In one line:** question-and-answer cards for "Day 1: What is a Program? (Java Basics)": say the answer out loud, then open it.
>
> **Picture:** a robot following a recipe card step by step.

_Source: `day-01-what-is-a-program.md`_

**1. Is Java platform independent?**
<details><summary>Answer</summary>

Yes, compiled bytecode runs on any JVM. The JVM itself is platform-specific.

</details>

**2. Difference between JDK, JRE and JVM?**
<details><summary>Answer</summary>

JDK builds, JRE runs, JVM executes bytecode.

</details>

**3. Why is `main` static?**
<details><summary>Answer</summary>

So the JVM can call it without creating an object of the class first.

</details>

**4. Can we overload `main`?**
<details><summary>Answer</summary>

Yes, but the JVM only calls `public static void main(String[] args)`.

</details>

**5. What happens if `main` isn't `public`?**
<details><summary>Answer</summary>

It compiles, but at runtime the JVM reports that the main method was not found. *(Update: true for the classic launcher up to Java 21 without preview features. From Java 25, the launcher also accepts non-public and instance `main` methods (JEP 512). In an interview, give the classic answer and mention this change.)*

</details>

**6. Is Java 100% object-oriented?**
<details><summary>Answer</summary>

No, because it has primitive types such as `int` and `char` that aren't objects.

</details>

**7. What is bytecode?**
<details><summary>Answer</summary>

An intermediate, platform-neutral instruction set in `.class` files that the JVM understands.

</details>

**8. What is the JIT compiler?**
<details><summary>Answer</summary>

Part of the JVM that compiles frequently run bytecode into native code to improve performance.

</details>

**9. Can a file have more than one class?**
<details><summary>Answer</summary>

Yes, but only one can be `public`, and the file must be named after it.

</details>

**10. Is Java compiled or interpreted?**
<details><summary>Answer</summary>

Both. `javac` compiles source to bytecode; the JVM interprets bytecode and the JIT compiles hot parts to native code.

</details>

**11. What does `System.out.println` mean, word by word?**
<details><summary>Answer</summary>

`System` is a final class in `java.lang`, `out` is a `public static final PrintStream` field of it, and `println` is a method of `PrintStream`.

</details>

**12. Can a Java file have no public class?**
<details><summary>Answer</summary>

Yes. Then the file can have any name, and the compiler creates one `.class` file per class.

</details>

**13. What is the garbage collector?**
<details><summary>Answer</summary>

A JVM component that automatically reclaims memory from objects that are no longer reachable.

</details>

**14. Which package is imported automatically?**
<details><summary>Answer</summary>

`java.lang` (that is why `System` and `String` work without an `import`).

</details>

**15. What is the difference between `print` and `println`?**
<details><summary>Answer</summary>

`println` adds a line break after the text; `print` does not.

</details>

## Day 2: Variables and Data Types  
> **In one line:** question-and-answer cards for "Day 2: Variables and Data Types": say the answer out loud, then open it.
>
> **Picture:** labelled boxes of different sizes on a shelf.

_Source: `day-02-variables-and-data-types.md`_

**16. How many primitive types does Java have? Name them.**
<details><summary>Answer</summary>

Eight: `byte, short, int, long, float, double, char, boolean`.

</details>

**17. Size of `char` in Java and why?**
<details><summary>Answer</summary>

2 bytes, because Java uses Unicode (UTF-16 code units), not 1-byte ASCII like C.

</details>

**18. Default value of a local variable?**
<details><summary>Answer</summary>

None. Locals must be assigned before use. Fields get defaults (0, false, null...).

</details>

**19. Difference between `int` and `Integer`?**
<details><summary>Answer</summary>

`int` is a primitive holding a value, can't be null, no methods. `Integer` is a wrapper object, can be null, usable in collections, has helper methods.

</details>

**20. What is autoboxing?**
<details><summary>Answer</summary>

Automatic conversion from primitive to its wrapper (`int` → `Integer`); unboxing is the reverse.

</details>

**21. Why does `Integer a=127,b=127; a==b` give true but 128 gives false?**
<details><summary>Answer</summary>

`Integer.valueOf` caches -128 to 127, so those return the same object; 128 creates new objects, and `==` compares references.

</details>

**22. Widening vs narrowing?**
<details><summary>Answer</summary>

Widening goes to a larger type automatically and safely; narrowing goes to a smaller type, needs an explicit cast, and may lose data.

</details>

**23. What is `(byte) 130`?**
<details><summary>Answer</summary>

-126. 130 − 256 = −126 (wraps around).

</details>

**24. Why is `0.1 + 0.2 != 0.3`?**
<details><summary>Answer</summary>

Binary floating point can't represent 0.1 exactly; use `BigDecimal` for exact decimals.

</details>

**25. Is `String` a primitive?**
<details><summary>Answer</summary>

No, it's a class in `java.lang`, a reference type, immutable.

</details>

**26. What does `var` do? Is Java dynamically typed now?**
<details><summary>Answer</summary>

`var` lets the compiler infer the type of a local variable at compile time. The type is still fixed; Java stays statically typed. `var` only works for local variables with an initializer.

</details>

**27. What is `final` on a variable?**
<details><summary>Answer</summary>

It can be assigned only once. For a reference, the reference can't change, but the object it points to can still be modified.

</details>

**28. Result of `byte b = 10; b = b + 1;`?**
<details><summary>Answer</summary>

Compile error (`b + 1` is `int`). `b += 1;` or `b++` compile because they include an implicit cast.

</details>

**29. What is the max value of `int` and what happens if you add 1?**
<details><summary>Answer</summary>

2,147,483,647; adding 1 overflows to -2,147,483,648 silently.

</details>

## Day 2 practice-set lessons  
> **In one line:** question-and-answer cards for "Day 2 practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** a cook re-tasting a dish after the recipe test.

_Source: `day-02-practice-problems.md`_

**30. Why does `(long) (a + b)` still overflow but `(long) a + b` doesn't?**
<details><summary>Answer</summary>

Brackets run first: in `(long)(a + b)` the int addition overflows before the cast. In `(long) a + b` the cast happens first, so the addition is done in `long`.

</details>

**31. `long ms = days * 24 * 60 * 60 * 1000;` is wrong for 30 days. Why?**
<details><summary>Answer</summary>

The right side is computed entirely in `int` and overflows. The type of the box on the left doesn't matter. Fix it with `days * 24L * ...`.

</details>

**32. How do you get the last digit of a number and remove it?**
<details><summary>Answer</summary>

`n % 10` gives the last digit; `n / 10` removes it.

</details>

**33. Convert seconds to h/m/s?**
<details><summary>Answer</summary>

`h = t / 3600; m = (t % 3600) / 60; s = t % 60;`

</details>

**34. What does `"Trap: " + 'a' + 1` print, and what about `'a' + 1`?**
<details><summary>Answer</summary>

`Trap: a1` (String joining goes left to right). `'a' + 1` alone is the int `98`.

</details>

**35. Swap without temp: what's the catch with the XOR swap?**
<details><summary>Answer</summary>

If both names point to the same memory (e.g. `arr[i]` and `arr[j]` with i == j), it sets the value to 0. The `+`/`-` swap can overflow intermediate values. In real code, use a temp.

</details>

**36. How does `Scanner.nextInt()` work inside, and why is it slow?**
<details><summary>Answer</summary>

It skips whitespace, reads a token, and parses its digits (`result = result*10 + digit`). It uses regex matching inside, so it's slow for 10⁵+ inputs; use `BufferedReader` + `Integer.parseInt`.

</details>

**37. How do you print a literal `%` with `printf`?**
<details><summary>Answer</summary>

Write `%%`.

</details>

## Day 3: Operators  
> **In one line:** question-and-answer cards for "Day 3: Operators": say the answer out loud, then open it.
>
> **Picture:** a calculator's buttons, each doing one job.

_Source: `day-03-operators.md`_

**38. Difference between `i++` and `++i`?**
<details><summary>Answer</summary>

Pre-increment changes first then returns the new value; post-increment returns the old value then changes.

</details>

**39. What does `int i = 5; i = i++;` leave in `i`?**
<details><summary>Answer</summary>

5. The old value is returned and assigned back over the increment.

</details>

**40. `&` vs `&&`?**
<details><summary>Answer</summary>

`&&` is logical AND with short-circuit. `&` evaluates both sides (and is also bitwise AND on integers).

</details>

**41. What is short-circuit evaluation and why does it matter?**
<details><summary>Answer</summary>

The right side is skipped when the left decides the result. It prevents errors like calling a method on `null` in `obj != null && obj.isValid()`.

</details>

**42. `>>` vs `>>>`?**
<details><summary>Answer</summary>

`>>` is arithmetic shift keeping the sign; `>>>` is logical shift filling with zeros.

</details>

**43. What is `10 % 3`, `-10 % 3`, `10 % -3`?**
<details><summary>Answer</summary>

1, -1, 1. Sign follows the dividend (left operand).

</details>

**44. What does `5 / 0` and `5.0 / 0` give?**
<details><summary>Answer</summary>

`ArithmeticException` for ints; `Infinity` for doubles.

</details>

**45. How to check if a number is a power of two?**
<details><summary>Answer</summary>

`n > 0 && (n & (n - 1)) == 0`.

</details>

**46. What is the ternary operator?**
<details><summary>Answer</summary>

`cond ? a : b`, an expression that returns one of two values.

</details>

**47. How do you swap two ints without a temp variable?**
<details><summary>Answer</summary>

`a = a ^ b; b = a ^ b; a = a ^ b;` (or `a = a + b; b = a - b; a = a - b;`, which can overflow). In real code just use a temp variable.

</details>

**48. Why `(low + high) >>> 1` in binary search?**
<details><summary>Answer</summary>

`low + high` can overflow `int`; the unsigned shift still gives the correct middle. `low + (high - low) / 2` also works.

</details>

**49. Is `x += 1.5` valid when `x` is an `int`?**
<details><summary>Answer</summary>

Yes, compound assignment casts back to `int` (truncates), so `x = x + 1.5` fails but `x += 1.5` compiles.

</details>

## Day 3 practice-set lessons  
> **In one line:** question-and-answer cards for "Day 3 practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** the calculator again, after a tricky homework sheet.

_Source: `day-03-practice-problems.md`_

**50. Why is `n % 2 == 1` a bug for odd checks?**
<details><summary>Answer</summary>

For negative odd n, `n % 2` is −1. Use `n % 2 != 0` or `(n & 1) == 1`.

</details>

**51. How do you turn bit k on, off, flip it, and test it?**
<details><summary>Answer</summary>

mask = `1 << k`. On: `f | mask`. Off: `f & ~mask`. Flip: `f ^ mask`. Test: `(f & mask) != 0`.

</details>

**52. What does `Math.abs(Integer.MIN_VALUE)` return?**
<details><summary>Answer</summary>

−2147483648 (it overflows). Use `Math.absExact` or `Math.floorMod` for safe indexes.

</details>

**53. `Math.floorMod(-7, 3)` vs `-7 % 3`?**
<details><summary>Answer</summary>

2 vs −1. floorMod always gives 0..n−1 for positive n.

</details>

**54. Why is `(low + high) / 2` dangerous?**
<details><summary>Answer</summary>

The sum can overflow int. Use `low + (high - low) / 2` or `(low + high) >>> 1`.

</details>

**55. What does `Math.pow` return and why is it slow?**
<details><summary>Answer</summary>

A double. It supports any real exponent (via exp/log maths). For integer powers use `x * x` or fast exponentiation, which is O(log b).

</details>

## Day 4: Input and Output (Scanner, BufferedReader, printf)  
> **In one line:** question-and-answer cards for "Day 4: Input and Output (Scanner, BufferedReader, printf)": say the answer out loud, then open it.
>
> **Picture:** a letterbox (input) and a printer (output).

_Source: `day-04-input-and-output.md`_

**56. Which package is `Scanner` in?**
<details><summary>Answer</summary>

`java.util`.

</details>

**57. Difference between `next()` and `nextLine()`?**
<details><summary>Answer</summary>

`next()` reads one token up to whitespace; `nextLine()` reads the rest of the line including spaces and consumes the newline.

</details>

**58. Why does `nextLine()` return empty after `nextInt()`?**
<details><summary>Answer</summary>

`nextInt()` leaves the newline in the buffer; `nextLine()` reads up to it. Fix with an extra `nextLine()` or parse lines yourself.

</details>

**59. Scanner vs BufferedReader?**
<details><summary>Answer</summary>

Scanner parses types but is slower and not synchronized; BufferedReader is faster, buffered, synchronized, reads Strings and throws `IOException`.

</details>

**60. What does `readLine()` return at end of file?**
<details><summary>Answer</summary>

`null`.

</details>

**61. What exception does `nextInt()` throw on "abc"?**
<details><summary>Answer</summary>

`InputMismatchException`. On no input at all: `NoSuchElementException`.

</details>

**62. What is try-with-resources?**
<details><summary>Answer</summary>

A `try (Resource r = ...)` block that automatically calls `close()` on the resource at the end, even if an exception occurs. The resource must implement `AutoCloseable`.

</details>

**63. Difference between `System.out` and `System.err`?**
<details><summary>Answer</summary>

Both are `PrintStream`s; `out` is for normal output, `err` for errors. They can be redirected separately and `err` is typically unbuffered (shows immediately).

</details>

**64. What does `%n` do in printf, and why prefer it to `\n`?**
<details><summary>Answer</summary>

Inserts the platform's line separator (`\r\n` on Windows, `\n` on Linux).

</details>

**65. How to read input until EOF?**
<details><summary>Answer</summary>

`while (sc.hasNext())` or `while ((line = br.readLine()) != null)`.

</details>

## Day 4 practice-set lessons  
> **In one line:** question-and-answer cards for "Day 4 practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** practice posting letters in the right slots.

_Source: `day-04-practice-problems.md`_

**66. How does `BufferedReader` make reading fast?**
<details><summary>Answer</summary>

It reads 8192 characters per system call into a buffer and hands out lines from memory.

</details>

**67. Why is Scanner slower than BufferedReader + StringTokenizer?**
<details><summary>Answer</summary>

Each `nextX()` runs a regex match plus locale-aware parsing on every token.

</details>

**68. What must you do when `hasNextInt()` is false inside a read loop?**
<details><summary>Answer</summary>

Consume the bad token with `next()`, or the loop sees it forever.

</details>

**69. `%-10s`, `%10.2f`, `%,d`, `%05d` mean?**
<details><summary>Answer</summary>

Left-align in 10 · width 10 with 2 decimals · thousands separators · zero-pad to 5.

</details>

**70. Why print once from a StringBuilder instead of many `println` calls?**
<details><summary>Answer</summary>

Each println locks and may flush the stream. One big write is much faster for 10⁵+ lines.

</details>

## Day 5: Making Decisions (if, else, switch)  
> **In one line:** question-and-answer cards for "Day 5: Making Decisions (if, else, switch)": say the answer out loud, then open it.
>
> **Picture:** a fork in the road with signposts.

_Source: `day-05-if-else-and-switch.md`_

**71. Can `switch` work with `String`? With `long`?**
<details><summary>Answer</summary>

String yes (Java 7+). `long`, `float`, `double`, `boolean` no (except via pattern matching on boxed objects in Java 21).

</details>

**72. What is fall-through?**
<details><summary>Answer</summary>

Without `break`, execution continues into the following cases. Arrow-form cases (`->`) never fall through.

</details>

**73. Is `default` mandatory?**
<details><summary>Answer</summary>

In a switch statement no. In a switch expression the cases must be exhaustive, which usually means a `default` (not needed for enums/sealed types when every value is covered).

</details>

**74. What is `yield`?**
<details><summary>Answer</summary>

It returns a value from a block inside a switch expression.

</details>

**75. What happens when you switch on a `null` String?**
<details><summary>Answer</summary>

`NullPointerException` (unless `case null` is present, Java 21+).

</details>

**76. Can two cases have the same value?**
<details><summary>Answer</summary>

No, compile error (duplicate case label).

</details>

**77. Difference between switch statement and switch expression?**
<details><summary>Answer</summary>

A statement performs actions; an expression evaluates to a value and must be exhaustive.

</details>

**78. What is a dangling else?**
<details><summary>Answer</summary>

An ambiguous `else` after nested ifs without braces; Java attaches it to the nearest `if`.

</details>

**79. Why write `"ERROR".equals(level)` instead of `level.equals("ERROR")`?**
<details><summary>Answer</summary>

It's null-safe: if `level` is null it returns false instead of throwing NPE.

</details>

**80. Can the `default` case be written first?**
<details><summary>Answer</summary>

Yes, its position doesn't matter; it runs only when nothing else matches (but in a classic switch, fall-through from it still applies).

</details>

## Day 5 practice-set lessons  
> **In one line:** question-and-answer cards for "Day 5 practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** practice at the crossroads, choosing the right path.

_Source: `day-05-practice-problems.md`_

**81. How does a switch on String work inside?**
<details><summary>Answer</summary>

Switch on `hashCode()` first, then confirm with `equals()`. A null String throws NPE (until Java 21's `case null`).

</details>

**82. tableswitch vs lookupswitch?**
<details><summary>Answer</summary>

Dense case values → jump table, O(1). Sparse values → sorted keys with binary search, O(log k).

</details>

**83. Why prefer `toUpperCase(Locale.ROOT)` for codes?**
<details><summary>Answer</summary>

Locale rules can change letters (Turkish dotted İ), so `"info".toUpperCase()` may not equal `"INFO"`.

</details>

**84. What is a guard clause?**
<details><summary>Answer</summary>

An early `if (...) return;` that handles a special case first, so the main logic stays un-nested.

</details>

**85. Why can a switch expression over an enum catch bugs?**
<details><summary>Answer</summary>

It must be exhaustive, so adding a new constant gives a compile error until it's handled.

</details>

## Day 6: Loops (for, while, do-while, for-each, break, continue)  
> **In one line:** question-and-answer cards for "Day 6: Loops (for, while, do-while, for-each, break, continue)": say the answer out loud, then open it.
>
> **Picture:** a running track: laps until the whistle.

_Source: `day-06-loops.md`_

**86. Difference between `while` and `do-while`?**
<details><summary>Answer</summary>

`while` checks first (may run zero times); `do-while` runs the body once before checking.

</details>

**87. `break` vs `continue`?**
<details><summary>Answer</summary>

`break` exits the loop; `continue` skips to the next iteration.

</details>

**88. How to exit nested loops at once?**
<details><summary>Answer</summary>

A labeled `break outer;`, a flag variable, or move the loops into a method and `return`.

</details>

**89. Can you modify the array element in for-each?**
<details><summary>Answer</summary>

For primitives, no (you change a copy). For objects you can change their fields, but not replace the element.

</details>

**90. What is the time complexity of two nested loops of n?**
<details><summary>Answer</summary>

O(n²). If the inner loop halves each time, O(n log n).

</details>

**91. How do you write an infinite loop?**
<details><summary>Answer</summary>

`while (true)` or `for (;;)`.

</details>

**92. Which parts of a `for` header are optional?**
<details><summary>Answer</summary>

All three: `for (;;)` is legal.

</details>

**93. What happens if you remove from an `ArrayList` inside for-each?**
<details><summary>Answer</summary>

Usually `ConcurrentModificationException`. Use `iterator.remove()` or `list.removeIf(...)`.

</details>

**94. Why does `for (double d = 0; d != 1.0; d += 0.1)` never stop?**
<details><summary>Answer</summary>

0.1 isn't exact in binary, so `d` never equals 1.0 exactly. Use `<` or integer counters.

</details>

**95. Sum of 1..n without a loop?**
<details><summary>Answer</summary>

`n * (n + 1) / 2` (O(1)); watch overflow, use `long`.

</details>

## Day 6 practice-set lessons  
> **In one line:** question-and-answer cards for "Day 6 practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** extra laps with a coach watching.

_Source: `day-06-practice-problems.md`_

**96. How is for-each over an array compiled?**
<details><summary>Answer</summary>

Into an index loop that copies each element into the loop variable. That's why changing the variable doesn't change the array.

</details>

**97. Why does removing inside a for-each over an ArrayList throw CME?**
<details><summary>Answer</summary>

The iterator checks `modCount` on every `next()`. A direct `list.remove` changes it. Use `it.remove()` or `removeIf`.

</details>

**98. Why only test divisors up to √n for primality?**
<details><summary>Answer</summary>

Divisors come in pairs d × (n/d). One of each pair is ≤ √n. That's O(√n).

</details>

**99. Euclid's GCD and its cost?**
<details><summary>Answer</summary>

gcd(a, b) = gcd(b, a % b) until b = 0. O(log min(a, b)) steps.

</details>

**100. How do you compute LCM safely?**
<details><summary>Answer</summary>

`a / gcd(a, b) * b`. Divide first, in `long`.

</details>

**101. Cost of `list.get(i)` in a loop on LinkedList?**
<details><summary>Answer</summary>

O(i) each, so O(n²) total. Iterate with for-each instead.

</details>

## Day 7: Methods (Functions)  
> **In one line:** question-and-answer cards for "Day 7: Methods (Functions)": say the answer out loud, then open it.
>
> **Picture:** a kitchen gadget: put things in, get a result out.

_Source: `day-07-methods.md`_

**102. Is Java pass-by-value or pass-by-reference?**
<details><summary>Answer</summary>

Always pass-by-value. For objects the value is a copy of the reference, so the object can be mutated but the caller's variable can't be re-pointed.

</details>

**103. What is method overloading?**
<details><summary>Answer</summary>

Same name, different parameter lists, resolved at compile time.

</details>

**104. Can we overload by return type only?**
<details><summary>Answer</summary>

No, the signature (name + parameter types) must differ.

</details>

**105. Can we overload `main`?**
<details><summary>Answer</summary>

Yes; the JVM only calls `public static void main(String[])`.

</details>

**106. Can a static method call a non-static method?**
<details><summary>Answer</summary>

Not directly; it needs an object: `new MyClass().method()`.

</details>

**107. What is the method signature?**
<details><summary>Answer</summary>

Name plus parameter types in order. Return type, parameter names and exceptions aren't part of it.

</details>

**108. What is varargs and its rules?**
<details><summary>Answer</summary>

`type... name` accepts zero or more arguments as an array; only one per method and it must be last.

</details>

**109. What causes `StackOverflowError`?**
<details><summary>Answer</summary>

Too-deep call stack, typically infinite or very deep recursion.

</details>

**110. Difference between parameter and argument?**
<details><summary>Answer</summary>

Parameter is in the definition; argument is the value given in the call.

</details>

**111. Overload resolution order?**
<details><summary>Answer</summary>

Exact match, then widening, then boxing/unboxing, then varargs.

</details>

**112. What does `Math.round(-2.5)` return?**
<details><summary>Answer</summary>

-2, because `round` is `floor(x + 0.5)`.

</details>

**113. Recursion vs iteration?**
<details><summary>Answer</summary>

Recursion is often cleaner for tree-like problems but uses O(depth) stack and risks overflow; iteration uses O(1) stack and is usually faster.

</details>

## Day 8: Arrays (Basics)  
> **In one line:** question-and-answer cards for "Day 8: Arrays (Basics)": say the answer out loud, then open it.
>
> **Picture:** a row of numbered lockers.

_Source: `day-08-arrays-basics.md`_

**114. Why is array access O(1)?**
<details><summary>Answer</summary>

Elements are contiguous and equal-sized, so the address of element i is computed directly: `base + i × size`.

</details>

**115. Can an array's size change?**
<details><summary>Answer</summary>

No. Create a new bigger array and copy (that's what `ArrayList` does).

</details>

**116. Default values in a new array?**
<details><summary>Answer</summary>

0 for numbers, `false` for boolean, `'\u0000'` for char, `null` for objects.

</details>

**117. `length` vs `length()` vs `size()`?**
<details><summary>Answer</summary>

Array field, String method, Collection method.

</details>

**118. Is an array an object in Java?**
<details><summary>Answer</summary>

Yes, it lives on the heap, has a `length` field, and inherits from `Object`.

</details>

**119. How to compare two arrays?**
<details><summary>Answer</summary>

`Arrays.equals(a, b)` (1D) or `Arrays.deepEquals` (nested).

</details>

**120. What's the difference between `clone()` and assignment?**
<details><summary>Answer</summary>

Assignment copies the reference; `clone()` creates a new array with copied elements (shallow).

</details>

**121. What is a jagged array?**
<details><summary>Answer</summary>

A 2D array whose rows have different lengths, possible because each row is a separate array.

</details>

**122. What exception for invalid index? Negative size?**
<details><summary>Answer</summary>

`ArrayIndexOutOfBoundsException`; `NegativeArraySizeException` for `new int[-1]`.

</details>

**123. Complexity of inserting at index 0?**
<details><summary>Answer</summary>

O(n): every element shifts one place right.

</details>

**124. Can you store different types in one array?**
<details><summary>Answer</summary>

Not in a typed array. `Object[]` can hold any objects, but you lose type safety. Storing a wrong subtype in an array can throw `ArrayStoreException`.

</details>

**125. How does `Arrays.sort` work?**
<details><summary>Answer</summary>

Primitives: dual-pivot quicksort, O(n log n) average. Objects: TimSort (stable merge-sort hybrid), O(n log n) worst case.

</details>

## Day 9: Strings in Depth (immutability, String pool, StringBuilder)  
> **In one line:** question-and-answer cards for "Day 9: Strings in Depth (immutability, String pool, StringBuilder)": say the answer out loud, then open it.
>
> **Picture:** a necklace of letter beads that cannot be restrung.

_Source: `day-09-strings-in-depth.md`_

**126. Why is String immutable?**
<details><summary>Answer</summary>

Pool sharing, security, thread safety, cached hash code for map keys, safe class loading.

</details>

**127. What is the String pool?**
<details><summary>Answer</summary>

A heap area storing one shared instance per distinct literal so identical literals reuse the same object.

</details>

**128. `==` vs `equals()` for Strings?**
<details><summary>Answer</summary>

`==` compares references; `equals` compares characters.

</details>

**129. How many objects in `String s = new String("abc");`?**
<details><summary>Answer</summary>

Up to two: the pooled literal (if not already there) and the heap object.

</details>

**130. String vs StringBuilder vs StringBuffer?**
<details><summary>Answer</summary>

Immutable vs mutable unsynchronized vs mutable synchronized. Use StringBuilder for building strings in one thread.

</details>

**131. What does `intern()` do?**
<details><summary>Answer</summary>

Returns the pooled copy of the string, adding it to the pool if absent.

</details>

**132. Is `String` thread-safe?**
<details><summary>Answer</summary>

Yes, because it's immutable.

</details>

**133. Why is `String` a popular `HashMap` key?**
<details><summary>Answer</summary>

Immutable (hash never changes) and its hash is cached.

</details>

**134. Why is `char[]` preferred for passwords?**
<details><summary>Answer</summary>

You can overwrite it after use; a String stays in memory (possibly in the pool) until garbage collected and can leak via heap dumps or logs.

</details>

**135. What does `"a" + 1 + 2` give vs `1 + 2 + "a"`?**
<details><summary>Answer</summary>

`"a12"` vs `"3a"` (left to right).

</details>

**136. Is `String` final? Why?**
<details><summary>Answer</summary>

Yes, so no subclass can break immutability.

</details>

**137. What happens on `"abc".substring(1, 5)`?**
<details><summary>Answer</summary>

`StringIndexOutOfBoundsException` (end > length).

</details>

**138. Can you compare StringBuilders with equals?**
<details><summary>Answer</summary>

No, `StringBuilder` doesn't override `equals`. Compare `sb1.toString().equals(sb2.toString())` or `sb1.compareTo(sb2) == 0` (Java 11+).

</details>

**139. What are Compact Strings?**
<details><summary>Answer</summary>

Java 9+ optimization storing Latin-1 strings in a `byte[]` with 1 byte per char.

</details>

## Day 10: Classes and Objects  
> **In one line:** question-and-answer cards for "Day 10: Classes and Objects": say the answer out loud, then open it.
>
> **Picture:** a cookie cutter (class) and the cookies (objects).

_Source: `day-10-classes-and-objects.md`_

**140. Class vs object?**
<details><summary>Answer</summary>

Class is the blueprint; object is a runtime instance on the heap.

</details>

**141. What is a constructor? Does it return anything?**
<details><summary>Answer</summary>

Special initializer called by `new`; no return type (it implicitly produces the new object).

</details>

**142. Default constructor?**
<details><summary>Answer</summary>

No-arg constructor the compiler adds only if you define none.

</details>

**143. `this` vs `this()`?**
<details><summary>Answer</summary>

`this` refers to the current object; `this()` calls another constructor of the same class (first line only).

</details>

**144. Can a constructor be private? Why?**
<details><summary>Answer</summary>

Yes: to prevent outside instantiation, for singletons, utility classes, or factory methods.

</details>

**145. Static vs instance variable?**
<details><summary>Answer</summary>

One shared copy per class vs one copy per object.

</details>

**146. Can a static method access instance variables?**
<details><summary>Answer</summary>

Not directly; there's no `this`. It needs an object reference.

</details>

**147. Why override `hashCode` when overriding `equals`?**
<details><summary>Answer</summary>

Hash-based collections use `hashCode` to find the bucket, then `equals`; equal objects must land in the same bucket.

</details>

**148. Where are objects stored? References?**
<details><summary>Answer</summary>

Objects on the heap; local references on the stack (fields that are references live inside their object on the heap).

</details>

**149. When is an object eligible for garbage collection?**
<details><summary>Answer</summary>

When no live thread can reach it through any chain of references.

</details>

**150. What is a record?**
<details><summary>Answer</summary>

A concise immutable data class (Java 16+) with generated constructor, accessors, `equals`, `hashCode`, `toString`.

</details>

**151. How to make a class immutable?**
<details><summary>Answer</summary>

final class, private final fields, no setters, defensive copies in and out.

</details>

**152. What's the default `toString()` output?**
<details><summary>Answer</summary>

`ClassName@hexHashCode`, e.g. `Point@1b6d3586`.

</details>

**153. Order of initialization?**
<details><summary>Answer</summary>

Static (once, parent first) → instance fields/blocks → constructor body, parent before child.

</details>

## Day 11: The Four Pillars of OOP  
> **In one line:** question-and-answer cards for "Day 11: The Four Pillars of OOP": say the answer out loud, then open it.
>
> **Picture:** four pillars holding up one roof.

_Source: `day-11-oop-pillars.md`_

**154. What are the four pillars of OOP?**
<details><summary>Answer</summary>

Encapsulation, inheritance, polymorphism, abstraction.

</details>

**155. Encapsulation vs abstraction?**
<details><summary>Answer</summary>

Encapsulation hides *data* (private fields + controlled access); abstraction hides *complexity* (exposes what, not how, via interfaces/abstract classes).

</details>

**156. Why doesn't Java support multiple inheritance of classes?**
<details><summary>Answer</summary>

To avoid the diamond problem's ambiguity. Interfaces provide multiple inheritance of type; if two default methods clash, the class must override and choose (`X.super.method()`).

</details>

**157. Overloading vs overriding?**
<details><summary>Answer</summary>

Overloading: same class (or subclass), different parameters, compile-time. Overriding: subclass, same signature, runtime.

</details>

**158. Can we override static methods? private? final?**
<details><summary>Answer</summary>

No. Static methods are hidden, private aren't visible, final are locked.

</details>

**159. Can a constructor be overridden?**
<details><summary>Answer</summary>

No, constructors aren't inherited. They can be overloaded.

</details>

**160. Abstract class vs interface, and when to use each?**
<details><summary>Answer</summary>

See table: abstract class for shared state/code in a family; interface for a capability contract across unrelated classes and for multiple inheritance of type.

</details>

**161. Can an abstract class have a constructor?**
<details><summary>Answer</summary>

Yes; it runs when a subclass object is created.

</details>

**162. Can an abstract class have zero abstract methods?**
<details><summary>Answer</summary>

Yes, to prevent direct instantiation.

</details>

**163. What is dynamic method dispatch?**
<details><summary>Answer</summary>

Runtime selection of the overridden method based on the actual object type through a parent reference.

</details>

**164. What is covariant return type?**
<details><summary>Answer</summary>

An overriding method may return a subtype of the parent's return type.

</details>

**165. What is a functional interface?**
<details><summary>Answer</summary>

An interface with exactly one abstract method (`Runnable`, `Comparator`); can be implemented with a lambda. `@FunctionalInterface` enforces it.

</details>

**166. Composition vs inheritance?**
<details><summary>Answer</summary>

HAS-A vs IS-A. Composition is more flexible and loosely coupled; prefer it unless there's a genuine IS-A relationship.

</details>

**167. What is `super`?**
<details><summary>Answer</summary>

Reference to the parent class part: call parent constructor/methods/fields.

</details>

**168. What happens if a class implements two interfaces with the same default method?**
<details><summary>Answer</summary>

Compile error unless the class overrides it; it may call `A.super.m()` to pick one.

</details>

## Day 12: Big-O Notation (Time and Space Complexity)  
> **In one line:** question-and-answer cards for "Day 12: Big-O Notation (Time and Space Complexity)": say the answer out loud, then open it.
>
> **Picture:** a stopwatch timing the same job for bigger crowds.

_Source: `day-12-big-o-notation.md`_

**169. What is Big-O?**
<details><summary>Answer</summary>

An upper bound on how an algorithm's running time or memory grows with input size, ignoring constants and lower-order terms.

</details>

**170. O(1) vs O(n) vs O(log n)?**
<details><summary>Answer</summary>

Constant regardless of n; grows proportionally to n; grows with the number of halvings of n.

</details>

**171. Big-O vs Big-Θ vs Big-Ω?**
<details><summary>Answer</summary>

Upper bound, tight bound, lower bound.

</details>

**172. Complexity of binary search and why?**
<details><summary>Answer</summary>

O(log n): each step halves the search space. Requires sorted data.

</details>

**173. Complexity of two nested loops where the inner runs from i to n?**
<details><summary>Answer</summary>

n(n+1)/2 → O(n²).

</details>

**174. What is amortized complexity? Example?**
<details><summary>Answer</summary>

Average cost per operation over a sequence: `ArrayList.add` is amortized O(1) even though resizing is O(n).

</details>

**175. Time and space of recursive Fibonacci?**
<details><summary>Answer</summary>

O(2ⁿ) time (roughly φⁿ ≈ 1.618ⁿ, tight), O(n) space (stack depth). With memoization/loop: O(n) time.

</details>

**176. Space complexity of merge sort vs quick sort?**
<details><summary>Answer</summary>

Merge sort O(n) extra; quick sort O(log n) average stack.

</details>

**177. Why drop constants?**
<details><summary>Answer</summary>

Big-O describes growth for large n; constants depend on hardware and implementation.

</details>

**178. Is O(log n) with base 2 different from base 10?**
<details><summary>Answer</summary>

No, they differ by a constant factor.

</details>

**179. Worst case of HashMap lookup?**
<details><summary>Answer</summary>

O(n) with all keys colliding before Java 8; O(log n) since Java 8 when a bucket is treeified (requires keys to be comparable for best results).

</details>

**180. What does "in-place" mean?**
<details><summary>Answer</summary>

Uses O(1) extra memory beyond the input.

</details>

## Day 13: Array Problem Patterns (prefix sum, Kadane, in-place tricks, rotation)  
> **In one line:** question-and-answer cards for "Day 13: Array Problem Patterns (prefix sum, Kadane, in-place tricks, rotation)": say the answer out loud, then open it.
>
> **Picture:** a toolbox of tricks for rows of numbers.

_Source: `day-13-array-problem-patterns.md`_

**181. What is a prefix sum and when do you use it?**
<details><summary>Answer</summary>

An array of running totals; use it for many range-sum queries on a static array: O(1) per query.

</details>

**182. Explain Kadane's algorithm.**
<details><summary>Answer</summary>

Track the max sum ending at each index (`max(a[i], cur + a[i])`) and the global max. O(n) time, O(1) space.

</details>

**183. Subarray vs subsequence?**
<details><summary>Answer</summary>

Subarray is contiguous; subsequence keeps order but may skip elements.

</details>

**184. How to rotate an array in O(1) extra space?**
<details><summary>Answer</summary>

Three reversals: whole, first k, rest (after `k %= n`).

</details>

**185. How to remove duplicates from a sorted array in place?**
<details><summary>Answer</summary>

Write pointer: copy when the value differs from the last kept one; return the new length.

</details>

**186. Find the missing number from 0..n?**
<details><summary>Answer</summary>

Expected sum minus actual sum (use `long`), or XOR all indexes and values.

</details>

**187. How would you handle 2D range sums?**
<details><summary>Answer</summary>

2D prefix: `P[i][j] = a[i-1][j-1] + P[i-1][j] + P[i][j-1] − P[i-1][j-1]`; query with inclusion-exclusion.

</details>

**188. Product of array except self without division?**
<details><summary>Answer</summary>

Prefix products from the left times suffix products from the right; O(n) time, O(1) extra besides output.

</details>

## Internals: split, contains, indexOf  
> **In one line:** question-and-answer cards for "Internals: split, contains, indexOf": say the answer out loud, then open it.
>
> **Picture:** three ways of finding a word in a long sentence.

_Source: `internals/split-contains-indexof.md`_

**189. How does `String.split("\\n")` work inside?**
<details><summary>Answer</summary>

For a single plain (or escaped) character it skips the regex engine: it loops with `indexOf`, copies each piece with `substring`, drops trailing empty strings, and returns a `String[]`. O(N) time, O(N) extra space. Other patterns go through `Pattern.compile(regex).split(this)`, which is slower.

</details>

**190. How is `contains` implemented?**
<details><summary>Answer</summary>

`indexOf(s) >= 0`.

</details>

**191. Worst-case cost of `indexOf(word)`?**
<details><summary>Answer</summary>

O(n × m) (try every start position, compare letter by letter). With a short fixed word it behaves like O(n). JDKs speed it up with CPU intrinsics.

</details>

**192. Why does `"a.b".split(".")` return an empty array?**
<details><summary>Answer</summary>

The argument is a regex and `.` matches any character, so every piece is empty and trailing empties are removed. Use `split("\\.")`.

</details>

**193. Is `substring` O(1)?**
<details><summary>Answer</summary>

No, not since Java 7u6. It copies the characters, so it's O(k) for length k.

</details>

**194. Best way to count ERROR lines in a 10 GB log?**
<details><summary>Answer</summary>

Stream it line by line (`BufferedReader.readLine` or `Files.lines(...).filter(...).count()`): O(N) time, O(1) memory relative to file size. Never `split` the whole file (OutOfMemoryError).

</details>


## Day 7 internals and practice-set lessons  
> **In one line:** question-and-answer cards for "Day 7 internals and practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** opening the back of a gadget from Day 7.

_Source: `day-07-methods.md (17b to 17d) and day-07-practice-problems.md`. Added 2 Dec 2026._

**195. What is stored in a stack frame?**
<details><summary>Answer</summary>

The method's parameters (copies of the arguments), its local variables, an operand stack (scratch pad for the JVM's maths), and the return address in the caller.

</details>

**196. Name the four bytecode call instructions and when each is used.**
<details><summary>Answer</summary>

`invokestatic` (static methods), `invokespecial` (constructors, private methods, `super.x()`), `invokevirtual` (normal instance methods, chosen at runtime by the object's class), `invokeinterface` (calls through an interface type).

</details>

**197. In which three phases does the compiler pick an overload?**
<details><summary>Answer</summary>

1) exact match or widening only, 2) allow boxing/unboxing, 3) allow varargs. It stops at the first phase that finds a match, then picks the most specific method.

</details>

**198. What does the compiler turn `sum(1, 2, 3)` into for `sum(int... xs)`?**
<details><summary>Answer</summary>

`sum(new int[]{1, 2, 3})`. And `sum()` becomes `sum(new int[0])`. So every varargs call allocates an array.

</details>

**199. What does `Math.abs(Integer.MIN_VALUE)` return, and why?**
<details><summary>Answer</summary>

−2,147,483,648 (still negative), because +2,147,483,648 doesn't fit in an `int`. Use `Math.absExact` or `Math.floorMod` for safe indexes.

</details>

**200. Why is `power(a, b/2) * power(a, b/2)` a bug in fast power?**
<details><summary>Answer</summary>

It calls the half problem twice, turning O(log b) back into O(b). Store it once in `half` and square it.

</details>

**201. How many calls does naive recursive `fib(n)` make, and what does memoization reduce it to?**
<details><summary>Answer</summary>

2·F(n+1) − 1 calls (242,785 for n = 25), growing like 1.618ⁿ. With a memo array: about 2n calls (49 for n = 25), O(n).

</details>

**202. What's the default thread stack size on 64-bit Linux and how do you change it?**
<details><summary>Answer</summary>

1 MB; change with `-Xss` (e.g. `-Xss2m`). Deep recursion that doesn't fit throws `StackOverflowError`.

</details>

## Day 8 internals and practice-set lessons  
> **In one line:** question-and-answer cards for "Day 8 internals and practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** looking inside the locker row from Day 8.

_Source: `day-08-arrays-basics.md (14b to 14d) and day-08-practice-problems.md`. Added 2 Dec 2026._

**203. What does `new int[n]` do inside the JVM?**
<details><summary>Answer</summary>

Checks n ≥ 0, reserves one block (a header with the length + n × 4 bytes), zero-fills it, and returns a reference. O(n) because of the zeroing.

</details>

**204. Which algorithm does `Arrays.sort(int[])` use, and is it stable?**
<details><summary>Answer</summary>

Dual-pivot quicksort (insertion sort for tiny ranges, run merging for nearly sorted data, heap sort fallback for bad cases). O(n log n), not stable (doesn't matter for primitives).

</details>

**205. Which algorithm does `Arrays.sort(Object[])` / `Collections.sort` use, and why?**
<details><summary>Answer</summary>

TimSort: finds sorted runs, extends short runs with binary insertion sort, merges them with galloping. O(n log n) worst, O(n) on sorted data, and **stable**, which matters for objects.

</details>

**206. What does `Arrays.binarySearch` return when the key is missing?**
<details><summary>Answer</summary>

`-(insertionPoint) - 1`. For `[1, 3, 5, 9]` and key 4 it returns −3. The −1 keeps "not found at 0" different from "found at 0".

</details>

**207. Why is `(a, b) -> b - a` a dangerous comparator?**
<details><summary>Answer</summary>

`b - a` can overflow for large values and flip the sign. Use `Integer.compare(b, a)` or `Comparator.reverseOrder()`.

</details>

**208. What does `println(new int[]{1,2})` print and why?**
<details><summary>Answer</summary>

Something like `[I@1b6d3586`: `Object.toString()` = class name (`[I` = int array) + `@` + hex identity hash. Use `Arrays.toString`.

</details>

**209. How does `ArrayList` grow?**
<details><summary>Answer</summary>

When full, to old + old/2 (1.5×) via `Arrays.copyOf`. Default capacity 10. Copies add up to O(n) over n adds, so `add` is amortized O(1).

</details>

**210. What's the bug in `Arrays.fill(grid, new int[4])` for a 2D array?**
<details><summary>Answer</summary>

Every row slot gets the **same** row array, so changing one row changes all. Create each row with its own `new int[4]`.

</details>

**211. How do you merge two sorted arrays in O(n + m)?**
<details><summary>Answer</summary>

Two indexes; repeatedly copy the smaller front element and advance that index; then copy whatever is left. Using `<=` keeps it stable.

</details>

## Day 9 internals and practice-set lessons  
> **In one line:** question-and-answer cards for "Day 9 internals and practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** looking inside the bead necklace from Day 9.

_Source: `day-09-strings-in-depth.md (15b to 15d) and day-09-practice-problems.md`. Added 2 Dec 2026._

**212. What fields does a `String` hold in JDK 9+?**
<details><summary>Answer</summary>

A `private final byte[] value`, a `coder` (LATIN1 = 1 byte per char, UTF16 = 2), and a cached `hash` (+ `hashIsZero` since Java 13).

</details>

**213. What is the String pool physically?**
<details><summary>Answer</summary>

A hash table in the JVM called the StringTable, living in the normal heap since Java 7. Literals are looked up there (via `ldc`); `intern()` adds to it.

</details>

**214. Write the `String.hashCode()` formula.**
<details><summary>Answer</summary>

h = 31·h + c for each char: s[0]·31^(n−1) + ... + s[n−1]. Computed once and cached. `"ab"` → 3105.

</details>

**215. Give a famous `hashCode` collision.**
<details><summary>Answer</summary>

`"Aa"` and `"BB"` both hash to 2112 (and so do `"AaAa"` / `"BBBB"`).

</details>

**216. What does `"apple".compareTo("banana")` return exactly?**
<details><summary>Answer</summary>

−1: the first differing characters decide, `'a' - 'b'`. If one string is a prefix of the other, the result is the length difference (`"app".compareTo("apple")` = −2).

</details>

**217. How does `StringBuilder` grow, and what costs O(n)?**
<details><summary>Answer</summary>

Default capacity 16; when full it grows to 2·old + 2 and copies. `append` is amortized O(1); `insert(0, ..)`, `delete`, `deleteCharAt(0)` shift characters: O(n). `toString()` copies: O(n).

</details>

**218. What is the Turkish i bug?**
<details><summary>Answer</summary>

With a Turkish default locale, `"I".toLowerCase()` is the dotless `ı` and `"i".toUpperCase()` is `İ`. Use `toUpperCase(Locale.ROOT)` or `equalsIgnoreCase` for IDs and keys.

</details>

**219. `trim()` vs `strip()`?**
<details><summary>Answer</summary>

`trim()` removes chars with code ≤ 32 from both ends. `strip()` removes Unicode whitespace (`Character.isWhitespace`). Both return the same object if nothing changes.

</details>

**220. How do you check if B is a rotation of A?**
<details><summary>Answer</summary>

Same length and `(A + A).contains(B)`.

</details>

**221. Why can't you compare version strings like `26.1.10` and `26.1.9` with `compareTo`?**
<details><summary>Answer</summary>

Text comparison goes character by character, so `'1' < '9'` makes 26.1.10 look smaller. Split on `\\.` and compare each part with `Integer.parseInt`, treating missing parts as 0.

</details>

## Day 10 internals and practice-set lessons  
> **In one line:** question-and-answer cards for "Day 10 internals and practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** the cookie cutter taken apart.

_Source: `day-10-classes-and-objects.md (17b to 17d) and day-10-practice-problems.md`. Added 2 Dec 2026._

**222. Which bytecode does `new Car()` compile to?**
<details><summary>Answer</summary>

`new Car` (allocate a zeroed object with header), `dup`, `invokespecial Car.<init>` (run the constructor), then store the reference.

</details>

**223. What is a TLAB, and why is `new` cheap?**
<details><summary>Answer</summary>

A Thread-Local Allocation Buffer: each thread's own chunk of heap. Allocation is a bump of a pointer, with no locking, often ~10 instructions.

</details>

**224. What's in an object header on 64-bit HotSpot?**
<details><summary>Answer</summary>

A mark word (8 bytes: identity hash, lock bits, GC age) + a class pointer (4 bytes with compressed class pointers). Total object size is rounded up to 8 bytes.

</details>

**225. Is the number in `Point@1b6d3586` the memory address?**
<details><summary>Answer</summary>

No. It's the identity hash code, generated on first request and stored in the header so it never changes when the GC moves the object.

</details>

**226. When does a `static {}` block run?**
<details><summary>Answer</summary>

Once, during class initialization (`<clinit>`), the first time the class is actively used. The JVM locks so only one thread runs it.

</details>

**227. How does the GC decide an object is garbage?**
<details><summary>Answer</summary>

It marks everything reachable from GC roots (live stack frames, static fields, threads). Anything unmarked is garbage, so unreachable cycles are collected too.

</details>

**228. Why can `Objects.hash(a, b, c)` be slow in hot code?**
<details><summary>Answer</summary>

It's varargs (allocates an `Object[]`) and boxes primitives on every call. Hand-write `31 * h + ...` in hot paths.

</details>

**229. Are records deeply immutable?**
<details><summary>Answer</summary>

No, only shallowly: the fields can't be reassigned, but a mutable `List` inside can still change. Copy in a compact constructor with `List.copyOf`.

</details>

**230. Why does a `HashSet` lose an object whose `hashCode` field changed after insertion?**
<details><summary>Answer</summary>

It sits in the bucket for its old hash; lookups go to the new hash's bucket. Never mutate fields used in `hashCode` while the object is in a hash collection.

</details>

## Day 11 internals and practice-set lessons  
> **In one line:** question-and-answer cards for "Day 11 internals and practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** the four pillars seen from inside.

_Source: `day-11-oop-pillars.md (14b to 14d) and day-11-practice-problems.md`. Added 2 Dec 2026._

**231. What is a vtable?**
<details><summary>Answer</summary>

A per-class table of method slots. A child copies its parent's table and replaces the slots it overrides. `invokevirtual` reads the object's class, then jumps to the slot: O(1).

</details>

**232. Monomorphic vs megamorphic call sites?**
<details><summary>Answer</summary>

Monomorphic: one receiver class seen, so the JIT inlines the method with a quick type check. Megamorphic: 3+ classes, so it falls back to a vtable/itable lookup.

</details>

**233. Why is `super.method()` not affected by overriding?**
<details><summary>Answer</summary>

It compiles to `invokespecial`, which calls exactly the parent's version without a vtable lookup.

</details>

**234. How does Java resolve two default methods with the same signature?**
<details><summary>Answer</summary>

1) a class method wins, 2) the more specific interface wins, 3) otherwise compile error: override it and pick with `A.super.m()`.

</details>

**235. What happens if a constructor calls an overridable method?**
<details><summary>Answer</summary>

The child's override runs before the child's field initializers, so it sees default values (e.g. `null`).

</details>

**236. How is a lambda implemented?**
<details><summary>Answer</summary>

The body becomes a private method; an `invokedynamic` + `LambdaMetafactory` creates a tiny class implementing the interface. Non-capturing lambdas are created once and reused.

</details>

**237. What's special about `List.of(...)`?**
<details><summary>Answer</summary>

Immutable (add/remove/set throw `UnsupportedOperationException`) and rejects `null`.

</details>

**238. In `Animal a = new Dog(); a.greet(other)`, what decides the overload and what decides the override?**
<details><summary>Answer</summary>

The overload is picked at compile time from the declared argument types; the override is picked at runtime from the object's class.

</details>

**239. Strategy vs Template Method?**
<details><summary>Answer</summary>

Strategy: pass the varying behaviour in as an object (often a lambda). Template Method: a `final` parent method fixes the steps and calls `abstract` hooks the children fill in.

</details>

## Day 12 internals and practice-set lessons  
> **In one line:** question-and-answer cards for "Day 12 internals and practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** the stopwatch's gears.

_Source: `day-12-big-o-notation.md (15b to 15d) and day-12-practice-problems.md`. Added 2 Dec 2026._

**240. Why is `ArrayList.remove(0)` O(n)?**
<details><summary>Answer</summary>

It shifts all remaining elements left with `System.arraycopy`. Doing it n times is O(n²); use `ArrayDeque.pollFirst()`.

</details>

**241. How does `LinkedList.get(i)` work?**
<details><summary>Answer</summary>

It walks node by node from whichever end is closer: O(n), with cache misses on every hop.

</details>

**242. How is `ArrayDeque` built?**
<details><summary>Answer</summary>

A circular array with `head` and `tail` indexes that wrap around. Both ends are O(1) amortized; no `null` elements allowed.

</details>

**243. How is a `PriorityQueue` stored, and what does each operation cost?**
<details><summary>Answer</summary>

A binary heap in an array (children of i at 2i+1 and 2i+2). `peek` O(1), `offer`/`poll` O(log n), `contains`/`remove(Object)` O(n).

</details>

**244. How do you keep the top k largest of n items efficiently?**
<details><summary>Answer</summary>

A min-heap of size k: offer each item, poll when size > k. O(n log k) time, O(k) memory.

</details>

**245. `nanoTime` vs `currentTimeMillis` for measuring time?**
<details><summary>Answer</summary>

`nanoTime` is monotonic and meant for durations. `currentTimeMillis` is the wall clock and can jump. Use JMH for real benchmarks (JIT warm-up, dead code).

</details>

**246. What is binary search "on the answer"?**
<details><summary>Answer</summary>

When a yes/no condition flips once (e.g. r² ≤ n), binary search the value range instead of an array: integer square root in ~30 steps.

</details>

**247. Why is the sliding-window deque solution O(n) even with a `while` inside a `for`?**
<details><summary>Answer</summary>

Each element is added once and removed at most once, so total work is O(n): amortized analysis.

</details>

**248. How does the Sieve of Eratosthenes work, and its cost?**
<details><summary>Answer</summary>

Cross out multiples of each prime p starting at p², for p up to √N. O(N log log N) time, O(N) memory.

</details>

## Day 13 internals and practice-set lessons  
> **In one line:** question-and-answer cards for "Day 13 internals and practice-set lessons": say the answer out loud, then open it.
>
> **Picture:** the array toolbox, opened up.

_Source: `day-13-array-problem-patterns.md (14b to 14d) and day-13-practice-problems.md`. Added 2 Dec 2026._

**249. Why are single-pass array loops so fast on real hardware?**
<details><summary>Answer</summary>

Arrays are contiguous, so each 64-byte cache line brings 16 ints at once and the CPU prefetches the next. The JIT also removes bounds checks and can use SIMD.

</details>

**250. What two traps come with `Integer.MAX_VALUE`/`MIN_VALUE` as sentinels?**
<details><summary>Answer</summary>

`MAX_VALUE + 1` wraps to `MIN_VALUE`, and `-MIN_VALUE` is still `MIN_VALUE`. Don't do maths on a sentinel; start from `a[0]` when you can.

</details>

**251. How does `Collections.rotate` work?**
<details><summary>Answer</summary>

`distance %= size`, then cycle-juggling (each element moved once) for random-access/small lists, or the three-reversal trick for big linked lists. O(n), O(1) extra.

</details>

**252. How do you find the missing number in 0..n with XOR?**
<details><summary>Answer</summary>

XOR all indexes 0..n and all values; pairs cancel (`x ^ x = 0`), leaving the missing number. No overflow possible.

</details>

**253. How does Boyer–Moore majority voting work?**
<details><summary>Answer</summary>

Keep a candidate and a count: same value +1, different −1, count 0 → new candidate. Then verify the candidate in a second pass. O(n), O(1).

</details>

**254. Explain the Dutch national flag algorithm for 0/1/2.**
<details><summary>Answer</summary>

Pointers `low`, `mid`, `high`. 0 → swap with low, low++ and mid++. 1 → mid++. 2 → swap with high, high-- (don't move mid). One pass, O(1) space.

</details>

**255. How do you get the maximum circular subarray sum?**
<details><summary>Answer</summary>

max(normal Kadane, total − minimum subarray sum), except when all values are negative: then just Kadane.

</details>

**256. 2D prefix sum formulas?**
<details><summary>Answer</summary>

Build: P[i][j] = a[i][j] + P[i−1][j] + P[i][j−1] − P[i−1][j−1]. Query: P[r2][c2] − P[r1−1][c2] − P[r2][c1−1] + P[r1−1][c1−1].

</details>

**257. Product of array except self in O(n) without division?**
<details><summary>Answer</summary>

Left pass stores the product of everything before i; right pass multiplies in a running product of everything after i.

</details>

## Day 14: Two Pointers (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 14: Two Pointers (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** two people walking towards each other along a bench.

_Source: `day-14-two-pointers.md and day-14-practice-problems.md`. Added 2 Dec 2026._

**258. What is the two-pointer technique, in one sentence?**
<details><summary>Answer</summary>

Two indexes moving through the data under a rule so each step throws away candidates: one O(n) pass instead of O(n²) nested loops.

</details>

**259. Why does pair-sum with opposite-end pointers need a sorted array?**
<details><summary>Answer</summary>

"Sum too small → left++" is only safe because every value further right is bigger. Without order, moving a pointer could skip the answer.

</details>

**260. Pair-sum loop condition: `left < right` or `left <= right`?**
<details><summary>Answer</summary>

`left < right`. With `<=`, the two pointers can sit on the same element and pair it with itself.

</details>

**261. Why `(long) a[l] + a[r]` and not `(long)(a[l] + a[r])`?**
<details><summary>Answer</summary>

The first casts before adding (64-bit add). The second adds in 32 bits first, overflows, then widens the already-wrong result.

</details>

**262. Slow/fast pointer invariant?**
<details><summary>Answer</summary>

`a[0..slow-1]` is the finished answer; `slow` is the next write slot; `fast` reads every element.

</details>

**263. Keep each value at most twice in a sorted array: the condition?**
<details><summary>Answer</summary>

Keep `a[fast]` if `slow < 2 || a[fast] != a[slow - 2]`. Compare with what's been kept, not what's been read.

</details>

**264. How is 3Sum O(n²)?**
<details><summary>Answer</summary>

Sort once, then for each first element run an O(n) opposite-end pair search; skip equal neighbours to avoid duplicate triplets.

</details>

**265. Container with most water: which wall moves and why?**
<details><summary>Answer</summary>

The shorter one. It limits the height; moving the taller wall only loses width and can never beat the current area.

</details>

**266. Count pairs with sum ≤ B in a sorted array in O(n)?**
<details><summary>Answer</summary>

If `a[l] + a[r] ≤ B`, add `r − l` (a[l] pairs with all of l+1..r) and `l++`; else `r--`.

</details>

**267. Squares of a sorted array in O(n)?**
<details><summary>Answer</summary>

The largest square is at one of the two ends: compare them and fill the result from the back.

</details>

**268. Almost-palindrome (delete at most one char) in O(n)?**
<details><summary>Answer</summary>

Walk in while chars match; at the first mismatch check whether s[l+1..r] or s[l..r-1] is a palindrome.

</details>

**269. Intersection of two sorted lists without a HashSet?**
<details><summary>Answer</summary>

One pointer each: equal → record and move both; otherwise move the smaller one. O(n + m), O(1) extra.

</details>



## Day 15: Sliding Window (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 15: Sliding Window (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a magnifying glass sliding along a line of text.

_Source: `day-15-sliding-window.md and day-15-practice-problems.md`. Added 2 Dec 2026._

**270. Fixed-size window update rule?**
<details><summary>Answer</summary>

`sum += a[r]; sum -= a[r - k];`: one element in on the right, one out on the left.

</details>

**271. Variable-window template?**
<details><summary>Answer</summary>

For each right: add a[right]; while the window is invalid, remove a[left] and left++; then update the answer.

</details>

**272. Why is grow-and-shrink O(n) despite the inner while loop?**
<details><summary>Answer</summary>

`left` only moves forward, at most n times in total, so the inner loop runs at most n times over the whole run.

</details>

**273. Longest vs shortest window: where do you measure?**
<details><summary>Answer</summary>

Longest: after the shrink loop (window is valid). Shortest: inside the shrink loop, while the window is still valid.

</details>

**274. Why does "shrink while sum ≥ S" need positive numbers?**
<details><summary>Answer</summary>

With negatives, removing an element can increase the sum, so the window rule is no longer monotonic. Use prefix sums + HashMap.

</details>

**275. How do you count subarrays with at most K distinct?**
<details><summary>Answer</summary>

For each right, shrink until distinct ≤ K, then add `right − left + 1` (every start from left to right works).

</details>

**276. Exactly K distinct subarrays?**
<details><summary>Answer</summary>

`atMost(K) − atMost(K − 1)`.

</details>

**277. Sliding window maximum in O(n)?**
<details><summary>Answer</summary>

Deque of indexes with decreasing values: drop expired indexes from the front, smaller-or-equal values from the back; the front is the max.

</details>

**278. Why store indexes, not values, in the monotonic deque?**
<details><summary>Answer</summary>

So you can tell when the front has fallen out of the window (`index ≤ i − k`).

</details>

**279. `int[128]` vs `HashMap<Character,Integer>` for window counts?**
<details><summary>Answer</summary>

Same Big-O, but the array is one direct memory access with no boxing or hashing: usually several times faster.

</details>

**280. Longest repeating character replacement: when is a window fixable?**
<details><summary>Answer</summary>

When `length − maxFreq ≤ k`. maxFreq never needs to decrease, because only a higher maxFreq can produce a longer answer.

</details>

**281. ArrayDeque internals?**
<details><summary>Answer</summary>

A circular Object[] with head and tail indexes; grows when full; all end operations amortized O(1); no nulls allowed.

</details>



## Day 16: Hashing, HashMap and HashSet (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 16: Hashing, HashMap and HashSet (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a coat check: hand in a ticket, get the coat back instantly.

_Source: `day-16-hashing-hashmap-hashset.md and day-16-practice-problems.md`. Added 2 Dec 2026._

**282. HashMap put, step by step?**
<details><summary>Answer</summary>

hashCode() → spread `h ^ (h >>> 16)` → index `(n − 1) & hash` → walk the bucket comparing hash then equals → replace or append at tail → treeify if long → resize if size > threshold.

</details>

**283. Default HashMap capacity, load factor, first resize?**
<details><summary>Answer</summary>

16 buckets, 0.75, threshold 12, so the table doubles when the 13th entry is added.

</details>

**284. Why is HashMap capacity always a power of two?**
<details><summary>Answer</summary>

So the index is a fast bit-mask `(n − 1) & hash` (never negative), and a resize can split each bucket with one bit test `hash & oldCap`.

</details>

**285. Why does HashMap spread the hash with `h ^ (h >>> 16)`?**
<details><summary>Answer</summary>

Only the low bits pick the bucket; mixing in the high bits stops keys that differ only in high bits from piling into one bucket.

</details>

**286. When does a bucket become a tree?**
<details><summary>Answer</summary>

When its chain grows past 8 nodes and the table has at least 64 buckets (otherwise it resizes instead). It turns back into a list at 6 or fewer.

</details>

**287. What does treeification protect against?**
<details><summary>Answer</summary>

Hash-flooding: many keys with the same hash. A bucket lookup becomes O(log n) instead of O(n).

</details>

**288. Where does HashMap keep a null key?**
<details><summary>Answer</summary>

Hash 0, bucket 0. HashMap allows one null key; Hashtable and ConcurrentHashMap allow none.

</details>

**289. equals/hashCode contract?**
<details><summary>Answer</summary>

Equal objects must have equal hash codes; equal hash codes don't imply equal objects; use the same fields in both, and don't mutate them while the object is a key.

</details>

**290. What happens if you change a key after putting it in a HashSet?**
<details><summary>Answer</summary>

Its hashCode changes, so lookups search the wrong bucket: contains returns false and the entry leaks.

</details>

**291. How is HashSet implemented?**
<details><summary>Answer</summary>

A HashMap whose keys are the set elements and whose values are one shared dummy object (PRESENT).

</details>

**292. `new HashMap<>(1000)`: how many entries before a resize?**
<details><summary>Answer</summary>

It makes 1024 buckets, threshold 768. For 1000 entries without resizing use `HashMap.newHashMap(1000)` (Java 19+).

</details>

**293. Subarray sum = K with negatives?**
<details><summary>Answer</summary>

Prefix sum + HashMap of prefix counts starting {0:1}; for each prefix p add count[p − K]. O(n).

</details>

**294. How does ConcurrentHashMap stay fast?**
<details><summary>Answer</summary>

CAS to fill empty buckets, `synchronized` on the bucket's first node only for busy buckets, lock-free reads, and shared resizing. No nulls.

</details>

**295. HashMap vs LinkedHashMap vs TreeMap?**
<details><summary>Answer</summary>

No order, O(1) avg; insertion/access order, O(1) avg (LRU cache); sorted keys, O(log n), red-black tree.

</details>

**296. LRU cache in a few lines of Java?**
<details><summary>Answer</summary>

`new LinkedHashMap<>(16, 0.75f, true)` (access order) and override `removeEldestEntry` to return `size() > capacity`.

</details>

## Day 1: Printing practice set  
> **In one line:** question-and-answer cards for "Day 1: Printing practice set": say the answer out loud, then open it.
>
> **Picture:** a printer's first test page.

_Source: `day-01-practice-problems.md`. Added 2 Dec 2026._

**297. `print` vs `println`?**
<details><summary>Answer</summary>

`print` stays on the same line; `println` prints, then moves to a new line.

</details>

**298. How do you print a double quote and a backslash inside a String?**
<details><summary>Answer</summary>

`\"` for a quote and `\\` for one backslash. `"C:\logs"` doesn't compile (illegal escape `\l`).

</details>

**299. What does `"1 + 2 = " + 1 + 2` give, and how do you fix it?**
<details><summary>Answer</summary>

`"1 + 2 = 12"` (left-to-right joining). Use brackets: `"1 + 2 = " + (1 + 2)`.

</details>

**300. `printf("%d", 25.0)`: compile error or runtime error?**
<details><summary>Answer</summary>

Runtime: `IllegalFormatConversionException` (`%d` needs a whole number). Use `%.2f` for doubles.

</details>

**301. `%-8s` and `%5d` in printf?**
<details><summary>Answer</summary>

Text left-aligned in 8 characters; whole number right-aligned in 5.

</details>

**302. Integer `7 / 0` vs `7.0 / 0`?**
<details><summary>Answer</summary>

`7 / 0` throws `ArithmeticException` at runtime; `7.0 / 0` prints `Infinity`.

</details>



## Day 17: Stacks and Queues (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 17: Stacks and Queues (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a pile of plates and a queue at a ticket window.

_Source: `day-17-stacks-and-queues.md and day-17-practice-problems.md`. Added 2 Dec 2026._

**303. Which class should you use for a stack or a queue in Java?**
<details><summary>Answer</summary>

`Deque<T> x = new ArrayDeque<>()`: `push/pop/peek` for a stack, `offer/poll/peek` for a queue.

</details>

**304. Why is `java.util.Stack` legacy?**
<details><summary>Answer</summary>

It extends `Vector`: every method is synchronized, it exposes index methods that break LIFO, and its own docs recommend `Deque`/`ArrayDeque`.

</details>

**305. `poll()` vs `remove()` on an empty queue?**
<details><summary>Answer</summary>

`poll` returns null; `remove` throws `NoSuchElementException` (same pair: `peek`/`element`, `offer`/`add`).

</details>

**306. How does ArrayDeque get O(1) at both ends?**
<details><summary>Answer</summary>

It's a circular array with head and tail indexes that wrap around; nothing is shifted. It grows (copying) only when full.

</details>

**307. ArrayDeque growth and nulls?**
<details><summary>Answer</summary>

Starts with 17 slots, grows by old+2 while under 64, then by 50%. Nulls are not allowed (null marks an empty slot).

</details>

**308. `Stack` vs `ArrayDeque` print order for push 1, 2, 3?**
<details><summary>Answer</summary>

`Stack` prints `[1, 2, 3]` (bottom first); `ArrayDeque` prints `[3, 2, 1]` (top first).

</details>

**309. Queue from two stacks: complexity?**
<details><summary>Answer</summary>

Amortized O(1): each element is moved from `in` to `out` once, only when `out` is empty.

</details>

**310. Min stack in O(1)?**
<details><summary>Answer</summary>

Store the minimum-so-far with each pushed value (or a parallel min stack).

</details>

**311. What is a monotonic stack used for?**
<details><summary>Answer</summary>

Next/previous greater or smaller element, daily temperatures, stock span, largest rectangle in a histogram: O(n) total.

</details>

**312. Is PriorityQueue FIFO?**
<details><summary>Answer</summary>

No. It's a binary heap: `poll` returns the smallest element; offer/poll O(log n); iteration isn't sorted.

</details>

**313. Thread-safe queue for producer/consumer?**
<details><summary>Answer</summary>

A `BlockingQueue` (`ArrayBlockingQueue`, `LinkedBlockingQueue`): `put` and `take` wait instead of failing.

</details>



## Day 18: Recursion (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 18: Recursion (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a set of nesting dolls.

_Source: `day-18-recursion.md and day-18-practice-problems.md`. Added 2 Dec 2026._

**314. The three-question recipe for recursion?**
<details><summary>Answer</summary>

1) Base case and its answer. 2) Build my answer from the answer of a smaller input (trust it). 3) Does every call get closer to the base case?

</details>

**315. Space cost of recursion?**
<details><summary>Answer</summary>

O(maximum depth × frame size), even with no arrays.

</details>

**316. Default thread stack size and rough depth limit?**
<details><summary>Answer</summary>

About 1 MB on 64-bit Linux/Windows (`-Xss1m`): roughly 10⁴ to 5 × 10⁴ frames, depending on frame size and JIT.

</details>

**317. Is StackOverflowError caught by `catch (Exception e)`?**
<details><summary>Answer</summary>

No. It's an `Error`, not an `Exception`.

</details>

**318. Does Java do tail-call optimisation?**
<details><summary>Answer</summary>

No. Every recursive call uses a frame; convert deep linear recursion to a loop.

</details>

**319. Naive Fibonacci cost and fix?**
<details><summary>Answer</summary>

About 2ⁿ (≈1.618ⁿ) calls; memoize or go bottom-up for O(n).

</details>

**320. Backtracking template?**
<details><summary>Answer</summary>

Choose → recurse → un-choose; save a copy of the current answer at the base case.

</details>

**321. Why pass indexes instead of `substring` in recursion?**
<details><summary>Answer</summary>

Each `substring` copies characters, turning O(n) recursion into O(n²) time and memory.

</details>

**322. Fixes for StackOverflowError, in order?**
<details><summary>Answer</summary>

Fix the base case; convert to a loop; use an explicit ArrayDeque stack; run in a thread with a bigger stack; raise -Xss.

</details>

**323. Work before vs after the recursive call?**
<details><summary>Answer</summary>

Before: happens in calling order (countdown). After: happens in reverse order (binary digits, unwinding).

</details>



## Day 19: Sorting (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 19: Sorting (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** lining up children by height.

_Source: `day-19-sorting.md and day-19-practice-problems.md`. Added 2 Dec 2026._

**324. Which O(n²) sort is unstable and why?**
<details><summary>Answer</summary>

Selection sort: its long-distance swap can jump an element over an equal one.

</details>

**325. Why is insertion sort used inside Java's fast sorts?**
<details><summary>Answer</summary>

For tiny or nearly sorted pieces it has the lowest overhead (O(n) when nearly sorted).

</details>

**326. Merge sort: time, space, stable?**
<details><summary>Answer</summary>

O(n log n) always, O(n) extra space, stable (ties taken from the left half).

</details>

**327. Quicksort worst case and the three safeguards?**
<details><summary>Answer</summary>

O(n²) with extreme pivots; random pivot, 3-way partition for duplicates, recurse on the smaller side.

</details>

**328. What does `Arrays.sort(int[])` use?**
<details><summary>Answer</summary>

Dual-pivot quicksort with insertion sort for small parts, run merging for nearly sorted input, and a heap sort fallback (O(n log n) worst case since JDK 14).

</details>

**329. What do `Collections.sort` / `List.sort` / `Arrays.sort(Object[])` use?**
<details><summary>Answer</summary>

TimSort: stable, adaptive merge sort; O(n) on sorted input, O(n log n) worst, up to n/2 extra references.

</details>

**330. Why different sorts for primitives and objects?**
<details><summary>Answer</summary>

Objects need stability and have expensive comparisons; primitives don't need stability and in-place quicksort is faster and leaner.

</details>

**331. "Comparison method violates its general contract!" means?**
<details><summary>Answer</summary>

TimSort found an inconsistent comparator (overflowing subtraction, non-transitive, random). Fix the comparator.

</details>

**332. Lower bound for comparison sorting, and how to beat it?**
<details><summary>Answer</summary>

About n log₂ n comparisons (log₂ n!). Counting/radix sort avoid comparisons: O(n + k).

</details>

**333. Count inversions in O(n log n)?**
<details><summary>Answer</summary>

Merge sort: when taking from the right half, add `mid − i + 1`.

</details>

**334. Merge intervals recipe?**
<details><summary>Answer</summary>

Sort by start; extend the current block while `start ≤ currentEnd` using `max`; otherwise start a new block.

</details>



## Day 20: Binary Search (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 20: Binary Search (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** guessing a number with "higher" or "lower".

_Source: `day-20-binary-search.md and day-20-practice-problems.md`. Added 2 Dec 2026._

**335. What does binary search need?**
<details><summary>Answer</summary>

Sorted or monotonic data and O(1) random access. O(log n) time, O(1) space.

</details>

**336. Safe way to compute mid?**
<details><summary>Answer</summary>

`lo + (hi - lo) / 2` or `(lo + hi) >>> 1`; `(lo + hi) / 2` can overflow.

</details>

**337. Lower-bound template?**
<details><summary>Answer</summary>

`lo = 0, hi = n; while (lo < hi) { mid; if (a[mid] >= x) hi = mid; else lo = mid + 1; } return lo;`

</details>

**338. Count of x in a sorted array?**
<details><summary>Answer</summary>

`upperBound(x) − lowerBound(x)`; range [L, R] is `upperBound(R) − lowerBound(L)`.

</details>

**339. `Arrays.binarySearch` on a missing key, and with duplicates?**
<details><summary>Answer</summary>

Returns `-(insertionPoint) − 1`; with duplicates it returns any matching index.

</details>

**340. When must mid round up?**
<details><summary>Answer</summary>

When the loop uses `lo = mid` (searching the last true): `mid = lo + (hi − lo + 1) / 2`, or it loops forever.

</details>

**341. What is binary search on the answer?**
<details><summary>Answer</summary>

Search the answer value with a monotonic feasibility check `ok(t)`: O(check × log range).

</details>

**342. Search a rotated sorted array?**
<details><summary>Answer</summary>

At each mid one half is sorted; go there if the target is within its endpoints, else go to the other half.

</details>

**343. Why is `Collections.binarySearch` slow on a LinkedList?**
<details><summary>Answer</summary>

No O(1) access by index, so every probe walks the nodes: O(n) per search.

</details>

**344. Bisection on reals: how do you stop?**
<details><summary>Answer</summary>

A fixed number of halvings (60 to 100), not `while (hi − lo > eps)`.

</details>

## Day 21: Linked Lists (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 21: Linked Lists (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a train of carriages joined by hooks.

_Source: `day-21-linked-lists.md and day-21-practice-problems.md`. Added 3 Dec 2026._

**345. Array vs linked list in one line each?**
<details><summary>Answer</summary>

Array: O(1) index, O(n) middle insert, compact and cache-friendly. Linked list: O(n) index, O(1) insert/delete at a held node, about 24 extra bytes per node.

</details>

**346. Iterative reverse: the four lines inside the loop?**
<details><summary>Answer</summary>

`next = cur.next; cur.next = prev; prev = cur; cur = next;` and return `prev`. O(n) time, O(1) space.

</details>

**347. Why avoid the recursive reverse on production data?**
<details><summary>Answer</summary>

One stack frame per node. On the box JDK 21, 20,000 nodes worked and 50,000 threw `StackOverflowError`. Java has no tail-call optimisation.

</details>

**348. What problem does a dummy node solve?**
<details><summary>Answer</summary>

The head can change (insert at front, delete the head, merge, remove-from-end). With a dummy before it, the head is "just another next"; return `dummy.next`.

</details>

**349. Slow/fast loop condition, and which middle does it return?**
<details><summary>Answer</summary>

`while (fast != null && fast.next != null)`; starting both at the head gives the **second** middle for even lengths.

</details>

**350. Floyd's cycle start: after slow and fast meet, what next?**
<details><summary>Answer</summary>

Put one pointer at the head; move it and slow one step at a time; they meet at the loop's entrance (because a = kL − b).

</details>

**351. Remove the n-th from the end in one pass?**
<details><summary>Answer</summary>

Both pointers at a dummy; move fast n steps; move both until `fast.next == null`; then `slow.next = slow.next.next`.

</details>

**352. Merge two sorted lists: time, extra space, and the stability detail?**
<details><summary>Answer</summary>

O(n + m) time, O(1) extra space (re-link with dummy + tail). Use `<=` so ties keep the first list first.

</details>

**353. Remove all nodes equal to v: what's the classic bug?**
<details><summary>Answer</summary>

Moving `prev` forward right after a deletion. Then two matches in a row leave the second one. Only move `prev` when you keep the node.

</details>

**354. Doubly linked insert between a and b: how many links change?**
<details><summary>Answer</summary>

Four: `n.prev = a; n.next = b; a.next = n; b.prev = n;` (set the new node's own links first). Removal changes two.

</details>

**355. How do you print a circular linked list?**
<details><summary>Answer</summary>

`do { print(p); p = p.next; } while (p != start);`. `while (p != null)` never ends.

</details>

**356. `java.util.LinkedList` internals in one line?**
<details><summary>Answer</summary>

Doubly linked, `first`/`last`/`size`, no sentinels; ends O(1); `get(i)` walks from the nearer end (O(n)); allows null; implements List and Deque.

</details>

**357. Why is `for (i...) list.get(i)` on a LinkedList O(n²), and the fix?**
<details><summary>Answer</summary>

Every `get(i)` walks up to n/2 nodes again. Use for-each / an iterator (O(n)), or check `instanceof RandomAccess`.

</details>

**358. Which LinkedList operations are O(1) through a `ListIterator`?**
<details><summary>Answer</summary>

`next`, `previous`, `remove`, `add`, `set`: the iterator already stands at the node. `list.listIterator(i)` itself costs O(i).

</details>

**359. Why can `list.remove(x)` inside a for-each "work" in a test?**
<details><summary>Answer</summary>

If x was the second-to-last element, `hasNext()` becomes false and the loop ends without the `modCount` check, silently skipping the last element. Use `removeIf` or `it.remove()`.

</details>

**360. LRU cache in O(1): which two structures and why does the node store its key?**
<details><summary>Answer</summary>

HashMap key → node, plus a doubly linked list in recency order with sentinels. When evicting `tail.prev`, you need its key to remove it from the map.

</details>

**361. Add two numbers stored least-significant-first: loop condition?**
<details><summary>Answer</summary>

`while (a != null || b != null || carry != 0)`. The carry check creates the extra digit in 99 + 1 = 100.

</details>

**362. Josephus with a circular list: how do you avoid walking k steps when k is 10⁹?**
<details><summary>Answer</summary>

With `left` nodes in the ring, walk `(k − 1) % left` steps; full laps change nothing.

</details>

## Day 22: Binary Trees (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 22: Binary Trees (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a family tree.

_Source: `day-22-trees-basics.md and day-22-practice-problems.md`. Added 4 Dec 2026._

**363. How many edges does a tree with n nodes have, and why?**
<details><summary>Answer</summary>

n − 1: every node except the root has exactly one edge up to its parent.

</details>

**364. Preorder, inorder, postorder: the order of N, L, R?**
<details><summary>Answer</summary>

Pre = N L R (visit on the way down), in = L N R (between the sides), post = L R N (on the way up).

</details>

**365. Which traversal do you use to delete or free a tree, or to compute folder sizes?**
<details><summary>Answer</summary>

Postorder: children are finished before their parent.

</details>

**366. Iterative inorder in one line?**
<details><summary>Answer</summary>

"Slide left pushing every node, pop and visit, then go to the right child", while `cur != null || !stack.isEmpty()`.

</details>

**367. Why take `int size = q.size()` before the loop in level-order BFS?**
<details><summary>Answer</summary>

It freezes how many nodes belong to the current level before their children are added to the same queue.

</details>

**368. Why can't you `offer(null)` into an `ArrayDeque`?**
<details><summary>Answer</summary>

`ArrayDeque` uses `null` to mean "empty cell", so `offer(null)` throws `NullPointerException`. Check children before adding them.

</details>

**369. Height and diameter in one pass?**
<details><summary>Answer</summary>

`height(n) = 1 + max(l, r)`; at each node update `best = max(best, l + r)` (edges). O(n). Calling `height` separately from every node is O(n²) on a chain.

</details>

**370. Min depth: why is `1 + min(left, right)` wrong?**
<details><summary>Answer</summary>

A missing child returns 0, so a node with only one child looks like a leaf. Only real leaves count; BFS that stops at the first leaf is simplest.

</details>

**371. Right side view: what's the classic wrong answer?**
<details><summary>Answer</summary>

Always walking right. A left child is visible when nothing is to its right on that level; take the last node of each BFS level.

</details>

**372. When must you avoid recursion on trees?**
<details><summary>Answer</summary>

When the tree can be deep (skewed, chains, parsed input). Use your own `ArrayDeque` stack or BFS; the default stack overflows after roughly 10⁴ to 5 × 10⁴ frames.

</details>

**373. How do you get postorder results (subtree sums) without recursion?**
<details><summary>Answer</summary>

Record a BFS order, then process it in reverse: every child comes before its parent, so `total[parent] += total[child]` works.

</details>

**374. Level-order input with `-1` for null: what is never written?**
<details><summary>Answer</summary>

The children of a missing node. Once a slot is `-1`, that node has no slots of its own; trailing `-1`s can be dropped.

</details>

**375. Symmetric tree check?**
<details><summary>Answer</summary>

`mirrorOf(a, b)`: both null → true; one null or values differ → false; else `mirrorOf(a.left, b.right) && mirrorOf(a.right, b.left)`.

</details>

## Day 23: Binary Search Trees and TreeMap (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 23: Binary Search Trees and TreeMap (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a dictionary where every page tells you to go left or right.

_Source: `day-23-binary-search-tree.md and day-23-practice-problems.md`. Added 4 Dec 2026._

**376. State the BST property precisely.**
<details><summary>Answer</summary>

For every node, all keys in its left subtree are smaller and all keys in its right subtree are bigger (not just its direct children).

</details>

**377. What does an inorder walk of a BST give?**
<details><summary>Answer</summary>

The keys in sorted order.

</details>

**378. Cost of search/insert/delete in a BST, and the worst case?**
<details><summary>Answer</summary>

O(h). Balanced h ≈ log₂ n; sorted inserts make a chain with h = n (measured: 50,000 sorted inserts took about 2.1 s and the recursive version threw `StackOverflowError`; `TreeMap` took 15 ms).

</details>

**379. The three delete cases?**
<details><summary>Answer</summary>

Leaf: remove. One child: the child takes its place. Two children: copy the in-order successor (leftmost of the right subtree), then delete the successor.

</details>

**380. Why does delete return a node?**
<details><summary>Answer</summary>

So the caller can re-link: `node.left = delete(node.left, x)`. The removed node's replacement (a child or null) flows back up, and the root can change.

</details>

**381. How do you validate a BST, and what's the trap?**
<details><summary>Answer</summary>

Pass a `(lo, hi)` window down, or check that inorder is strictly increasing. Checking only parent–child pairs misses a deep node on the wrong side of an ancestor. Use `long` bounds so `Integer.MAX_VALUE` works.

</details>

**382. Floor(x) walk in plain words?**
<details><summary>Answer</summary>

Key ≤ x: remember it and go right (maybe a bigger one fits). Key > x: go left. The last remembered key is the floor.

</details>

**383. LCA in a BST?**
<details><summary>Answer</summary>

From the root: both keys smaller → left, both bigger → right, otherwise this node. O(h), O(1) space.

</details>

**384. K-th smallest in O(h) instead of O(h + k)?**
<details><summary>Answer</summary>

Store subtree sizes. With `L = size(left)`: k = L + 1 → this node; k ≤ L → go left; else go right with k − L − 1.

</details>

**385. What is a `TreeMap` inside?**
<details><summary>Answer</summary>

A red-black tree: nodes with key, value, left, right, parent and a colour. The colour rules keep the height ≤ 2·log₂(n+1), so get/put/remove/floorKey are O(log n).

</details>

**386. Does `TreeMap` use `equals` and `hashCode`?**
<details><summary>Answer</summary>

No. It only uses `compareTo` / the `Comparator`; `compare == 0` means "same key". A case-insensitive `TreeSet` keeps only one of "bob" and "BOB".

</details>

**387. What does `floorKey` return when nothing qualifies, and what's the trap?**
<details><summary>Answer</summary>

`null`. Assigning it to an `int` throws `NullPointerException` on unboxing.

</details>

**388. Is `headMap(k)` a copy? Is k included?**
<details><summary>Answer</summary>

A live view, O(1) to create; changes go both ways. `headMap(k)` excludes k, `tailMap(k)` includes it. `view.size()` is O(k).

</details>

**389. How is `TreeSet` built?**
<details><summary>Answer</summary>

A `TreeMap<E, Object>` where every value is a dummy `PRESENT` object.

</details>

**390. Booking API: detect an overlap for [s, e) with a `TreeMap<start, end>`?**
<details><summary>Answer</summary>

Check only `floorEntry(s)` (clash if its end > s) and `ceilingEntry(s)` (clash if its start < e). O(log n).

</details>

**391. HashMap vs TreeMap in one line each?**
<details><summary>Answer</summary>

HashMap: O(1) average, no order, `hashCode`/`equals`, one null key allowed. TreeMap: O(log n), sorted, floor/ceiling/range views, `compareTo`, no null keys.

</details>

## Day 24: Heaps and PriorityQueue (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 24: Heaps and PriorityQueue (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a pile where the smallest stone always sits on top.

_Source: `day-24-heaps-priority-queue.md and day-24-practice-problems.md`. Added 4 Dec 2026._

**392. The two rules of a binary min-heap?**
<details><summary>Answer</summary>

Shape: a complete binary tree (levels full, the last one filled from the left). Order: every parent ≤ its children, so the minimum is at the root.

</details>

**393. Index formulas for a 0-based heap array?**
<details><summary>Answer</summary>

Children of i: `2i + 1` and `2i + 2`. Parent of i: `(i − 1) / 2`. Indexes `n/2` and above are leaves.

</details>

**394. How does `offer` work inside?**
<details><summary>Answer</summary>

Write the element at index `size`, then siftUp: while its parent is bigger, pull the parent down and move up. O(log n).

</details>

**395. How does `poll` work inside?**
<details><summary>Answer</summary>

Save the root, move the last element to the root, then siftDown towards the **smaller** child until it is ≤ both children. O(log n).

</details>

**396. Why is heapify O(n)?**
<details><summary>Answer</summary>

It sifts down from the last parent to the root; half the nodes are leaves, a quarter move at most 1 level, an eighth at most 2... The sum is about n. Measured: about 2 comparisons per element against about 18 for one-by-one offers on 10⁶ worst-case items.

</details>

**397. Which `PriorityQueue` operations are O(n)?**
<details><summary>Answer</summary>

`remove(Object)` and `contains` (linear search), iteration and `toString`. `new PriorityQueue<>(collection)` is O(n) too, but that's fast: it heapifies.

</details>

**398. Is `System.out.println(pq)` sorted?**
<details><summary>Answer</summary>

No, it prints the internal array (heap order). Only repeated `poll` gives sorted order.

</details>

**399. Top-K largest: which heap and what size?**
<details><summary>Answer</summary>

A **min**-heap of size k; when it grows to k + 1, poll the smallest. The root is the k-th largest. O(n log k) time, O(k) space.

</details>

**400. Merge k sorted lists?**
<details><summary>Answer</summary>

Heap of the k fronts `{value, list, index}`; poll the smallest, output it, push the next element of the same list. O(N log k).

</details>

**401. Running median?**
<details><summary>Answer</summary>

Max-heap `low` for the smaller half, min-heap `high` for the bigger half, `low` holds at most one extra. Median = `low.peek()` or the average of both tops.

</details>

**402. Why not `(a, b) -> b - a` for a max-heap?**
<details><summary>Answer</summary>

Subtraction overflows (e.g. with `Integer.MIN_VALUE`), which breaks the order silently. Use `Collections.reverseOrder()` or `Integer.compare(b, a)`.

</details>

**403. Is a `PriorityQueue` stable for equal priorities?**
<details><summary>Answer</summary>

No. Add a tie-breaker such as a creation time or a sequence number.

</details>

**404. Default capacity and growth of `PriorityQueue`?**
<details><summary>Answer</summary>

11 slots. Grows by old + 2 while under 64 slots (about double), then by 50%. Pass an initial capacity if you know the size.

</details>

**405. What happens if you change an element's priority while it's in the heap?**
<details><summary>Answer</summary>

The heap silently becomes wrong. Remove, update, re-add; or use lazy deletion.

</details>

**406. Heap vs `TreeMap` for a scheduler?**
<details><summary>Answer</summary>

Heap: O(1) peek, O(log n) add/poll, compact array, O(n) arbitrary removal. `TreeMap`: O(log n) for everything including arbitrary removal, both ends and floor/ceiling, about 40 bytes per entry.

</details>

## Day 25: Graphs (note, internals and practice set)  
> **In one line:** question-and-answer cards for "Day 25: Graphs (note, internals and practice set)": say the answer out loud, then open it.
>
> **Picture:** a map of towns joined by roads.

_Source: `day-25-graphs-basics.md and day-25-practice-problems.md`. Added 4 Dec 2026._

**407. Adjacency list vs adjacency matrix: memory and edge check?**
<details><summary>Answer</summary>

List: O(V + E) memory, edge check O(degree). Matrix: O(V²) memory, edge check O(1). Real graphs are sparse, so default to the list.

</details>

**408. Time of BFS/DFS with an adjacency list?**
<details><summary>Answer</summary>

O(V + E): every vertex is processed once and every edge examined once per direction.

</details>

**409. Why does BFS give shortest paths in unweighted graphs?**
<details><summary>Answer</summary>

The FIFO queue processes vertices in order of distance, so the first discovery of a vertex is along a shortest path.

</details>

**410. When must you mark a vertex as visited in BFS?**
<details><summary>Answer</summary>

When you **offer** it to the queue. Marking on poll lets the same vertex be queued many times (O(E) queue entries).

</details>

**411. How do you rebuild the shortest path after BFS?**
<details><summary>Answer</summary>

Store `parent[v] = u` on discovery, walk back from the target to the source, then reverse.

</details>

**412. How do you count connected components?**
<details><summary>Answer</summary>

Loop over every vertex; each unvisited one starts a new BFS/DFS and adds one to the count. O(V + E) in total.

</details>

**413. Undirected cycle check?**
<details><summary>Answer</summary>

During BFS/DFS, a visited neighbour that isn't the vertex you came from means a cycle (assuming no repeated edges). Alternative: a component with k vertices and ≥ k edges.

</details>

**414. Directed cycle check?**
<details><summary>Answer</summary>

Three colours: white, grey (on the current path), black (done). An edge to a grey vertex is a cycle. "Already visited" alone is not enough.

</details>

**415. What is multi-source BFS?**
<details><summary>Answer</summary>

Put all sources in the queue at distance 0 before starting; one pass gives each vertex its distance to the nearest source (rotting oranges, malware spread).

</details>

**416. Grid BFS essentials?**
<details><summary>Answer</summary>

Direction arrays `DR = {-1,1,0,0}`, `DC = {0,0,-1,1}`; check bounds before reading the cell; mark cells when queued.

</details>

**417. How do you check if a graph is bipartite?**
<details><summary>Answer</summary>

BFS colouring: neighbours get the opposite colour; a neighbour with the same colour means an odd cycle, so not bipartite.

</details>

**418. Why avoid recursive DFS on real graphs?**
<details><summary>Answer</summary>

Depth = path length. On the box a recursive DFS down a 10,000-vertex chain threw `StackOverflowError` with the default stack. Use an own stack or BFS.

</details>

**419. What is a CSR (compact) adjacency list?**
<details><summary>Answer</summary>

Prefix sums of degrees in `start[]` plus one `int[] to` with all neighbours: u's neighbours are `to[start[u] .. start[u+1]−1]`. No objects, cache-friendly.

</details>

**420. "Friends of friends" in graph terms?**
<details><summary>Answer</summary>

Vertices at BFS distance exactly 2; count how many distance-1 vertices lead to each to rank by mutual friends.

</details>

## Day 26: Topological Sort (note and practice set)  
> **In one line:** question-and-answer cards for "Day 26: Topological Sort (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** getting dressed: socks before shoes.

_Source: `day-26-topological-sort.md and day-26-practice-problems.md`. Added 4 Dec 2026._

**421. What is a topological order, and when does one exist?**
<details><summary>Answer</summary>

A list of all vertices where every edge u → v has u before v. It exists exactly when the directed graph has no cycle (a DAG).

</details>

**422. Kahn's algorithm in four steps?**
<details><summary>Answer</summary>

Count in-degrees; queue every vertex with in-degree 0; pop one, output it, decrement its neighbours' in-degrees; queue any that reach 0. O(V + E).

</details>

**423. How does Kahn's algorithm detect a cycle?**
<details><summary>Answer</summary>

If it outputs fewer than V vertices, the rest are on a cycle or wait for one.

</details>

**424. DFS topological sort?**
<details><summary>Answer</summary>

Record each vertex when its DFS call finishes, then reverse the list. An edge to a grey vertex means a cycle.

</details>

**425. How do you get the dictionary-smallest topological order?**
<details><summary>Answer</summary>

Kahn's algorithm with a `PriorityQueue` instead of a FIFO queue. O((V + E) log V).

</details>

**426. Minimum number of semesters / parallel stages?**
<details><summary>Answer</summary>

Run Kahn's algorithm in rounds (size snapshot); the number of rounds = the number of vertices on the longest chain.

</details>

**427. Earliest finish of a pipeline with durations?**
<details><summary>Answer</summary>

In topological order: `start[v] = max(start[u] + dur[u])` over prerequisites u; answer = max of `start[v] + dur[v]`. The chain that achieves it is the critical path.

</details>

**428. When is the topological order unique?**
<details><summary>Answer</summary>

When Kahn's ready queue never holds more than one vertex (equivalently, consecutive vertices in the order are joined by edges).

</details>

**429. Count paths from s to t in a DAG?**
<details><summary>Answer</summary>

`ways[s] = 1`, then in topological order `ways[v] += ways[u]` for each edge u → v. Start Kahn from all sources so every vertex is processed.

</details>

**430. Alien dictionary: where do the letter rules come from?**
<details><summary>Answer</summary>

From each pair of neighbouring words: the first differing position gives "letter a before letter b". A word followed by its own proper prefix is invalid.

</details>

**431. Safe states (every run ends at a final state)?**
<details><summary>Answer</summary>

Reverse the edges and run Kahn's algorithm from the out-degree-0 states; a state becomes safe when all its outgoing transitions lead to safe states.

</details>

**432. Longest path: hard or easy?**
<details><summary>Answer</summary>

NP-hard on general graphs, but O(V + E) on a DAG with DP in topological order.

</details>

## Day 27: Weighted Shortest Paths (note and practice set)  
> **In one line:** question-and-answer cards for "Day 27: Weighted Shortest Paths (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a road map with distances on every road.

_Source: `day-27-shortest-paths.md and day-27-practice-problems.md`. Added 4 Dec 2026._

**433. What does "relax an edge u → v with weight w" mean?**
<details><summary>Answer</summary>

If `dist[u] + w < dist[v]`, set `dist[v] = dist[u] + w` (and `parent[v] = u`).

</details>

**434. Dijkstra in one sentence?**
<details><summary>Answer</summary>

Repeatedly pop the unfinished vertex with the smallest distance from a min-heap and relax its edges; with weights ≥ 0, a vertex is final when popped.

</details>

**435. Why lazy deletion in Java?**
<details><summary>Answer</summary>

`PriorityQueue` has no decrease-key and `remove(Object)` is O(n). So push a new entry on each improvement and skip entries with `d > dist[u]` when popped.

</details>

**436. Dijkstra's time with a binary heap?**
<details><summary>Answer</summary>

O((V + E) log V). The heap holds at most E entries, and log E ≤ 2 log V.

</details>

**437. Why does Dijkstra fail with negative edges?**
<details><summary>Answer</summary>

It assumes a popped vertex is final, but a later negative edge could reach it more cheaply. Use Bellman–Ford, or the DAG method if there are no cycles.

</details>

**438. 0-1 BFS?**
<details><summary>Answer</summary>

For weights 0 and 1: an `ArrayDeque`, with 0-edges added with `addFirst` and 1-edges with `addLast`. O(V + E).

</details>

**439. Bellman–Ford: how many rounds, and how do you detect a negative cycle?**
<details><summary>Answer</summary>

V − 1 rounds over all edges (a shortest path has at most V − 1 edges). If a V-th pass still improves something, a negative cycle is reachable.

</details>

**440. Cheapest path with at most K edges?**
<details><summary>Answer</summary>

Bellman–Ford for exactly K rounds, each reading from a copy of the previous round's array.

</details>

**441. Shortest path in a DAG with negative weights?**
<details><summary>Answer</summary>

Relax the edges in topological order. O(V + E).

</details>

**442. Counting shortest paths?**
<details><summary>Answer</summary>

With `ways[]` beside `dist[]`: on a strictly better distance replace (`ways[v] = ways[u]`), on an equal distance add. Needs weights ≥ 1 for a safe pop order.

</details>

**443. Is edge (u, v, w) on some shortest s–t path?**
<details><summary>Answer</summary>

Yes iff `ds[u] + w + dt[v] == ds[t]` (either direction for undirected), with Dijkstra from s and from t.

</details>

**444. Why `INF = Long.MAX_VALUE / 4` and `Long.compare`?**
<details><summary>Answer</summary>

`MAX_VALUE + w` wraps to a negative number, and `(int) (a - b)` on longs can flip the sign. Both silently break the ordering.

</details>

**445. Minimum-effort path (cost = worst step)?**
<details><summary>Answer</summary>

Dijkstra with `newCost = max(cost, step)`. It works because extending a route never lowers its cost.

</details>

## Day 28: Dynamic Programming from Zero (note and practice set)  
> **In one line:** question-and-answer cards for "Day 28: Dynamic Programming from Zero (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a notebook of answers you never work out twice.

_Source: `day-28-dp-intro.md and day-28-practice-problems.md`. Added 4 Dec 2026._

**446. What two properties make DP useful?**
<details><summary>Answer</summary>

Optimal substructure (the answer is built from sub-answers) and overlapping subproblems (the same sub-answers are needed many times).

</details>

**447. The 5-step recipe?**
<details><summary>Answer</summary>

State in words → transition from the last choice → base cases → order of filling → which state is the answer. Time = states × work per state.

</details>

**448. Memoisation vs tabulation?**
<details><summary>Answer</summary>

Top-down recursion + cache (only needed states, but recursion depth) vs a bottom-up loop (no stack, easy space savings, usually faster).

</details>

**449. How many calls does naive fib(40) make? Memoised?**
<details><summary>Answer</summary>

331,160,281 vs 79 (measured on JDK 21).

</details>

**450. Climbing stairs (1 or 2): base case and transition?**
<details><summary>Answer</summary>

`dp[0] = 1`, `dp[i] = dp[i−1] + dp[i−2]`. Two variables are enough.

</details>

**451. House robber transition?**
<details><summary>Answer</summary>

`dp[i] = max(dp[i−1], dp[i−2] + a[i])` (skip or take). On a ring: solve without the first and without the last.

</details>

**452. Coin change (fewest coins)?**
<details><summary>Answer</summary>

`dp[0] = 0`, `dp[x] = 1 + min(dp[x − c])` over coins c ≤ x; INF = `Integer.MAX_VALUE / 2`. Greedy fails for {1, 3, 4} and amount 6.

</details>

**453. Counting combinations vs ordered sequences of coins?**
<details><summary>Answer</summary>

Coins in the outer loop → combinations. Amount in the outer loop → ordered sequences.

</details>

**454. Kadane's state and transition?**
<details><summary>Answer</summary>

Best sum ending at i: `end = max(a[i], end + a[i])`; answer = max over i. Start from `a[0]`, not 0.

</details>

**455. LIS with the "ends at i" state?**
<details><summary>Answer</summary>

`dp[i] = 1 + max(dp[j])` for j < i with `a[j] < a[i]`; answer = max of all dp. O(n²).

</details>

**456. Word break state?**
<details><summary>Answer</summary>

`ok[i]` = the first i characters split into words; `ok[0] = true`; `ok[i]` if some `ok[j]` and `s[j..i)` is a word.

</details>

**457. Decode ways transition?**
<details><summary>Answer</summary>

`dp[i] += dp[i−1]` if the last digit is 1..9; `dp[i] += dp[i−2]` if the last two digits are 10..26.

</details>

**458. Why not recurse inside `HashMap.computeIfAbsent`?**
<details><summary>Answer</summary>

Since JDK 9 it throws `ConcurrentModificationException` when the function modifies the map.

</details>

## Day 29: 2D Dynamic Programming (note and practice set)  
> **In one line:** question-and-answer cards for "Day 29: 2D Dynamic Programming (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a grid of answers filled row by row.

_Source: `day-29-dp-2d.md and day-29-practice-problems.md`. Added 4 Dec 2026._

**459. Grid path count (right/down) with blocked cells?**
<details><summary>Answer</summary>

`dp[r][c] = dp[r−1][c] + dp[r][c−1]`, blocked = 0, start = 1. One row of memory is enough.

</details>

**460. 0/1 knapsack recurrence?**
<details><summary>Answer</summary>

`dp[i][c] = max(dp[i−1][c], dp[i−1][c − w] + v)` when w ≤ c. O(n · W).

</details>

**461. 1D knapsack: which direction for the capacity loop?**
<details><summary>Answer</summary>

Downwards for 0/1 (each item once). Upwards gives the unbounded knapsack (items reused).

</details>

**462. Why is knapsack O(n · W) called pseudo-polynomial?**
<details><summary>Answer</summary>

W is a number, not an input size; it can be exponential in its number of digits.

</details>

**463. Subset sum / equal partition?**
<details><summary>Answer</summary>

Boolean knapsack: `can[0] = true`, `can[s] |= can[s − x]` with s downwards. Equal split needs an even total and `can[total / 2]`.

</details>

**464. Target sum with + and − signs?**
<details><summary>Answer</summary>

Count subsets with sum `(total + target) / 2` (0 if the parity is wrong or |target| > total).

</details>

**465. LCS recurrence?**
<details><summary>Answer</summary>

Match: `dp[i−1][j−1] + 1`; otherwise `max(dp[i−1][j], dp[i][j−1])`. Base row and column are 0.

</details>

**466. How do you print a diff from the LCS table?**
<details><summary>Answer</summary>

Walk back from (n, m): match → diagonal ("  "), left → added ("+ "), up → removed ("- "); reverse at the end.

</details>

**467. Edit distance recurrence and base cases?**
<details><summary>Answer</summary>

`dp[i][0] = i`, `dp[0][j] = j`; match → diagonal; else `1 + min(replace, delete, insert)`.

</details>

**468. Longest common substring vs subsequence?**
<details><summary>Answer</summary>

Substring: a mismatch resets to 0 and the answer is the maximum cell. Subsequence: `max(up, left)` and the answer is the corner.

</details>

**469. Longest palindromic subsequence?**
<details><summary>Answer</summary>

Interval DP: equal ends → `dp[i+1][j−1] + 2`, else `max(dp[i+1][j], dp[i][j−1])`; loop i down, j up.

</details>

**470. Memory of an n × m `int` table, and the fix?**
<details><summary>Answer</summary>

4 · n · m bytes (20,000² ≈ 1.6 GB). Two rows give O(m) for the value only (measured 2–3× faster too).

</details>

**471. What is `new int[3][]` in Java?**
<details><summary>Answer</summary>

An array of 3 null row references (a jagged array). Each row is created separately.

</details>

## Day 30: Greedy Algorithms (note and practice set)  
> **In one line:** question-and-answer cards for "Day 30: Greedy Algorithms (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** always grabbing the biggest coin first.

_Source: `day-30-greedy.md and day-30-practice-problems.md`. Added 4 Dec 2026._

**472. What makes a greedy algorithm correct?**
<details><summary>Answer</summary>

The greedy-choice property (some optimal answer starts with the greedy choice) plus optimal substructure. Prove it with an exchange or "stays ahead" argument.

</details>

**473. Exchange argument in one sentence?**
<details><summary>Answer</summary>

Take any optimal answer and swap its first choice for the greedy one; show it stays valid and no worse.

</details>

**474. Most non-overlapping intervals: sort by what?**
<details><summary>Answer</summary>

By end. Take each interval that starts at or after the last taken end. Fewest removals = n − kept.

</details>

**475. Merge intervals: sort by what, and the key line?**
<details><summary>Answer</summary>

By start; if `cur.start <= last.end`, set `last.end = max(last.end, cur.end)`; else start a new interval.

</details>

**476. Fewest points that stab all closed intervals?**
<details><summary>Answer</summary>

Sort by end; when an interval starts after the last point, put a new point at its end.

</details>

**477. Jump game II in O(n)?**
<details><summary>Answer</summary>

Track `curEnd` and `farthest`; at `i == curEnd`, hop and set `curEnd = farthest`.

</details>

**478. Gas station trick?**
<details><summary>Answer</summary>

If the tank goes negative after i, restart the candidate at i + 1; the answer exists iff total gas ≥ total cost.

</details>

**479. Fractional vs 0/1 knapsack?**
<details><summary>Answer</summary>

Fractional: greedy by value/weight is optimal. 0/1: greedy can fail (160 vs 220), so use DP.

</details>

**480. Huffman / cheapest merging?**
<details><summary>Answer</summary>

Repeatedly merge the two smallest with a min-heap; the total cost is the sum of the merge sums.

</details>

**481. Shortest job first minimises what?**
<details><summary>Answer</summary>

The total (and average) waiting time on one worker.

</details>

**482. Task scheduler with cooldown n?**
<details><summary>Answer</summary>

`max(t, (maxCnt − 1) · (n + 1) + numMax)`.

</details>

**483. How do you check a greedy rule quickly?**
<details><summary>Answer</summary>

Compare it with brute force on many small random inputs ("earliest start" failed 14% of the time, measured).

</details>

**484. Java's sorting algorithms?**
<details><summary>Answer</summary>

Dual-pivot quicksort for primitives (not stable); TimSort for objects (stable). `Integer[]` was about 4.5× slower than `int[]` for 10⁶ values.

</details>

## Day 31: Backtracking (note and practice set)  
> **In one line:** question-and-answer cards for "Day 31: Backtracking (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** exploring a maze and stepping back from dead ends.

_Source: `day-31-backtracking.md and day-31-practice-problems.md`. Added 4 Dec 2026._

**485. The three moves of backtracking, and the fourth that makes it fast?**
<details><summary>Answer</summary>

Choose, explore (recurse), unchoose (undo exactly the change). Plus pruning: stop as soon as the partial answer can't work.

</details>

**486. How many subsets, permutations and k-combinations of n items?**
<details><summary>Answer</summary>

2ⁿ, n!, C(n, k).

</details>

**487. Why `new ArrayList<>(path)` at the leaf?**
<details><summary>Answer</summary>

`path` is one object that keeps changing; without a copy every stored result is the same (finally empty) list.

</details>

**488. `List<Integer>.remove(x)` pitfall?**
<details><summary>Answer</summary>

An `int` argument calls `remove(int index)`. Undo with `remove(size() − 1)`, or remove a value with `remove(Integer.valueOf(x))`.

</details>

**489. Combinations instead of orderings?**
<details><summary>Answer</summary>

Loop from a `start` index and recurse with i + 1 (or i, to allow reuse).

</details>

**490. Unique subsets / combinations when values repeat?**
<details><summary>Answer</summary>

Sort; skip `a[i]` when `i > start && a[i] == a[i−1]`.

</details>

**491. Unique permutations when values repeat?**
<details><summary>Answer</summary>

Sort; skip `a[i]` when `a[i] == a[i−1] && !used[i−1]`.

</details>

**492. Prune a sorted candidate list in combination sum?**
<details><summary>Answer</summary>

`break` once `c[i] > remain` (measured: 93,115 → 20,953 calls, same answers).

</details>

**493. N-Queens O(1) attack check?**
<details><summary>Answer</summary>

Arrays for columns, `r + c` diagonals and `r − c + n − 1` diagonals (or three bitmasks).

</details>

**494. Generate balanced parentheses?**
<details><summary>Answer</summary>

Add `(` while open < n; add `)` while close < open. Every leaf is valid.

</details>

**495. Word search: why restore the cell?**
<details><summary>Answer</summary>

"Used" means "on the current path"; other paths may need the cell.

</details>

**496. Partition into k equal sums: the three prunings?**
<details><summary>Answer</summary>

Largest items first; skip a worker with the same load as the previous one; stop after failing on an empty worker.

</details>

**497. Backtracking or DP?**
<details><summary>Answer</summary>

Listing all solutions or no repeated subproblems → backtracking. Counting/optimising with repeated subproblems → DP.

</details>

## Day 32: Tries (note and practice set)  
> **In one line:** question-and-answer cards for "Day 32: Tries (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a tree of letters where words share their beginnings.

_Source: [day-32-tries.md](../day-32-tries.md) and [day-32-practice-problems.md](../day-32-practice-problems.md). Added 4 Dec 2026._

**498. What is a trie, and what does one lookup cost?**
<details><summary>Answer</summary>

A tree with one edge per character, where words with a shared prefix share nodes. Insert, search and startsWith cost O(L) for a word of length L, whatever the number of words.

</details>

**499. Why does search need an `end` flag?**
<details><summary>Answer</summary>

A path can exist without being a word: after inserting `order`, the path `ord` exists. Search returns `end[node]`; startsWith only needs the node to exist.

</details>

**500. How do you answer "how many words start with p"?**
<details><summary>Answer</summary>

Store `pass[node]` = words passing through it, increase it along every insert path, and read it at p's node (0 if p falls off).

</details>

**501. Why can 0 mean "no child" in an array trie?**
<details><summary>Answer</summary>

Node 0 is the root, and the root is never anyone's child.

</details>

**502. How big should the node arrays be?**
<details><summary>Answer</summary>

At most total input length + 1 nodes. Sum the lengths first. Each `int[26]` row is about 120 bytes with its header.

</details>

**503. Autocomplete: how do you get the 3 smallest words with a prefix?**
<details><summary>Answer</summary>

Walk to the prefix node, DFS children a→z, check the word end before the children, stop at 3.

</details>

**504. Replace a word by its shortest root?**
<details><summary>Answer</summary>

Walk the word through the trie of roots and stop at the first word end.

</details>

**505. Wildcard `.` search?**
<details><summary>Answer</summary>

A letter follows one edge; `.` tries every existing child (backtracking). At the end, check `end[node]`.

</details>

**506. Safe delete from a counted trie?**
<details><summary>Answer</summary>

First check the word is stored (`cnt > 0`), then decrease `pass` along the path and `cnt` at the end.

</details>

**507. Map Sum with overwrites?**
<details><summary>Answer</summary>

Keep the old value in a `HashMap` and add `new − old` to every node on the path.

</details>

**508. Maximum XOR pair?**
<details><summary>Answer</summary>

Binary trie, bit 30 down to 0. For each number, go to the opposite bit when it exists. O(31 · n).

</details>

**509. Why use a flat `int[]` for a binary trie?**
<details><summary>Answer</summary>

`int[N][2]` makes millions of tiny array objects. Flat with children at 2v and 2v + 1 was 0.21 s vs 0.70 s for 2 × 10⁵ numbers (measured).

</details>

**510. Count distinct substrings with a trie?**
<details><summary>Answer</summary>

Insert every suffix; every created node is a new substring. O(n²) nodes, fine for n ≤ 1,000.

</details>

**511. Word Search II: why a trie?**
<details><summary>Answer</summary>

One grid walk serves all words at once and stops as soon as no word continues; clear a word's marker when found so it's reported once.

</details>

## Day 33: Union-Find and Kruskal (note and practice set)  
> **In one line:** question-and-answer cards for "Day 33: Union-Find and Kruskal (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** clubs merging under one president.

_Source: [day-33-union-find.md](../day-33-union-find.md) and [day-33-practice-problems.md](../day-33-practice-problems.md). Added 4 Dec 2026._

**512. What does Union-Find do?**
<details><summary>Answer</summary>

Keeps disjoint groups. `find(x)` returns x's root (leader); `union(a, b)` merges two groups. Both near O(1) amortised.

</details>

**513. The two optimisations and what each gives?**
<details><summary>Answer</summary>

Union by size/rank: depth ≤ log₂ n. Path compression: flattens walked paths. Together O(α(n)) amortised, α ≤ 4 in practice.

</details>

**514. How bad is the naive version (measured)?**
<details><summary>Answer</summary>

10⁵ random unions + finds: 2,578 parent steps per find, trees 10,206 deep, 3.5 s. With both tricks: 0.79 steps per find.

</details>

**515. How does DSU detect a cycle in an undirected graph?**
<details><summary>Answer</summary>

An edge whose ends already have the same root closes a cycle: `union` returns `false`.

</details>

**516. How do you count connected components with DSU?**
<details><summary>Answer</summary>

Start at n and subtract one for every successful union.

</details>

**517. Why write `find` iteratively?**
<details><summary>Answer</summary>

A recursive `find` on a 100,000-node chain threw `StackOverflowError` (measured).

</details>

**518. Kruskal's algorithm?**
<details><summary>Answer</summary>

Sort edges by weight; take each edge that joins two different groups; stop at n − 1 edges. O(E log E).

</details>

**519. Why is Kruskal's greedy choice correct?**
<details><summary>Answer</summary>

Cut property: the lightest edge crossing any cut belongs to some MST.

</details>

**520. How do you make Kruskal's sort fast?**
<details><summary>Answer</summary>

Pack `weight << 20 | index` into a `long[]` and sort primitives: 3–4× faster than `int[][]` with a comparator (measured).

</details>

**521. Kruskal or Prim for a complete graph of 2,000 points?**
<details><summary>Answer</summary>

Prim with plain arrays: O(n²), no edge list. Kruskal would build and sort about 2 million edges.

</details>

**522. Can DSU delete an edge?**
<details><summary>Answer</summary>

No. Offline: reverse time so deletions become unions. Undo in LIFO order: rollback DSU without path compression.

</details>

**523. Accounts merge with DSU?**
<details><summary>Answer</summary>

Records are elements; map each email to the first record that had it and union; group emails by root.

</details>

**524. Most stones removed (LC 947)?**
<details><summary>Answer</summary>

Union each stone's row with its column (columns offset); answer = n − number of groups among used ids.

</details>

## Day 34: Segment Trees and Fenwick Trees (note and practice set)  
> **In one line:** question-and-answer cards for "Day 34: Segment Trees and Fenwick Trees (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a scoreboard that sums any range of rounds fast.

_Source: [day-34-segment-fenwick.md](../day-34-segment-fenwick.md) and [day-34-practice-problems.md](../day-34-practice-problems.md). Added 4 Dec 2026._

**525. When do you need a Fenwick or segment tree instead of prefix sums?**
<details><summary>Answer</summary>

When the array changes between range queries. Prefix sums need O(n) per update; the trees need O(log n) for both.

</details>

**526. What does `i & -i` give, and why?**
<details><summary>Answer</summary>

The lowest set bit of i. `-i` = `~i + 1` flips every bit above it. In a Fenwick tree it is the length of the block `tree[i]` covers.

</details>

**527. Fenwick `add` and `prefix` loops?**
<details><summary>Answer</summary>

`for (; i <= n; i += i & -i) t[i] += d;` and `for (; i > 0; i -= i & -i) s += t[i];`, 1-based.

</details>

**528. Range add, point query with one Fenwick tree?**
<details><summary>Answer</summary>

`add(l, d)`, `add(r + 1, -d)`; the value at i is `prefix(i)` (plus the starting value).

</details>

**529. Why can't a Fenwick tree do range minimum?**
<details><summary>Answer</summary>

A range needs `prefix(r) − prefix(l − 1)`; minimums can't be subtracted.

</details>

**530. Segment tree query cases?**
<details><summary>Answer</summary>

No overlap → neutral element. Fully inside → stored value. Partial → combine both children. O(log n) nodes.

</details>

**531. How big is a segment tree?**
<details><summary>Answer</summary>

Up to 4n slots recursive (node k, children 2k and 2k + 1); exactly 2n bottom-up (leaves at n..2n−1).

</details>

**532. Measured speed for 10⁶ updates and range sums?**
<details><summary>Answer</summary>

Fenwick 85 ms, iterative segment tree about 140 ms, recursive about 440 ms. Naive was 892 ms already at 10⁵.

</details>

**533. What is lazy propagation?**
<details><summary>Answer</summary>

For range updates: a fully covered node takes the update and remembers it as pending; it's pushed to the children only when they are visited.

</details>

**534. How do you count inversions with a Fenwick tree?**
<details><summary>Answer</summary>

Compress values; left to right, add `i − prefix(rank)` (earlier greater values), then `add(rank, 1)`.

</details>

**535. k-th smallest in a dynamic multiset?**
<details><summary>Answer</summary>

Fenwick of counts over values, then binary descent with power-of-two steps: skip a block while its count is < k.

</details>

**536. Node for "max subarray sum in a range"?**
<details><summary>Answer</summary>

Total, best prefix, best suffix, best inside; merge with `best = max(L.best, R.best, L.suf + R.pre)`, left to right.

</details>

**537. Fastest way to read millions of integers in Java?**
<details><summary>Answer</summary>

Fill your own `byte[]` buffer from `System.in` and parse digits: 30–35 ms for 2 × 10⁶ integers vs 209–232 ms `BufferedReader` vs 780–956 ms `Scanner` (measured).

</details>

## Day 35: Bit Manipulation (note and practice set)  
> **In one line:** question-and-answer cards for "Day 35: Bit Manipulation (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a row of light switches.

_Source: [day-35-bit-manipulation.md](../day-35-bit-manipulation.md) and [day-35-practice-problems.md](../day-35-practice-problems.md). Added 4 Dec 2026._

**538. Set, clear, toggle and check bit i?**
<details><summary>Answer</summary>

`x | (1 << i)`, `x & ~(1 << i)`, `x ^ (1 << i)`, `(x >> i) & 1`.

</details>

**539. What do `x & -x` and `x & (x − 1)` do?**
<details><summary>Answer</summary>

The first keeps only the lowest set bit; the second removes it.

</details>

**540. Power-of-two test?**
<details><summary>Answer</summary>

`n > 0 && (n & (n − 1)) == 0`.

</details>

**541. One number appears once, the rest twice?**
<details><summary>Answer</summary>

XOR everything: pairs cancel. O(n), O(1) memory.

</details>

**542. Two numbers appear once, the rest twice?**
<details><summary>Answer</summary>

XOR all = x ^ y; take its lowest set bit; split the numbers by that bit and XOR each group.

</details>

**543. One number appears once, the rest three times?**
<details><summary>Answer</summary>

Count each of the 32 bits; positions with count % 3 ≠ 0 form the answer (bit 31 included).

</details>

**544. Total Hamming distance over all pairs?**
<details><summary>Answer</summary>

Per bit: ones × zeros; sum over bits. O(32 · n).

</details>

**545. Why is `1 << 32` equal to 1?**
<details><summary>Answer</summary>

`int` shift distances are taken mod 32 (mod 64 for `long`). Use `1L << k` for k ≥ 31.

</details>

**546. `>>` vs `>>>`?**
<details><summary>Answer</summary>

`>>` copies the sign bit (−16 >> 2 = −4); `>>>` fills with zeros (−16 >>> 28 = 15).

</details>

**547. How fast is `Integer.bitCount`?**
<details><summary>Answer</summary>

One `popcnt` instruction: 49–65 ms for 10⁸ ints vs 1.3–1.6 s for loops (measured).

</details>

**548. `BitSet` vs `boolean[]` for 10⁸ flags?**
<details><summary>Answer</summary>

About 12 MB vs 100 MB; the `BitSet` sieve was also a bit faster (measured).

</details>

**549. Iterate all submasks of m?**
<details><summary>Answer</summary>

`for (s = m; s > 0; s = (s − 1) & m)`, then handle 0. Over all masks of n bits: O(3ⁿ).

</details>

**550. Bitmask DP: when and how big?**
<details><summary>Answer</summary>

State = set of used items for n ≤ about 20: TSP O(2ⁿ · n²), assignment O(2ⁿ · n) with the worker = `bitCount(mask)`.

</details>

## Day 36: String Algorithms (note and practice set)  
> **In one line:** question-and-answer cards for "Day 36: String Algorithms (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** finding a word inside a book quickly.

_Source: `day-36-string-algorithms.md`, `day-36-practice-problems.md`_

**551. What is the worst case of `String.indexOf`, and why doesn't the JDK use KMP?**
<details><summary>Answer</summary>

O(n·m). Real patterns are short and real text rarely repeats, so a first-char scan plus CPU vector compares is faster in practice. Measured: 1.1 s on 1 MB of `a`s vs about 0.02 s for KMP, but `indexOf` wins on random text.

</details>

**552. Define the prefix function `pi[i]`.**
<details><summary>Answer</summary>

The length of the longest proper prefix of `p[0..i]` that is also a suffix of it (the longest border). `pi[0] = 0`.

</details>

**553. Prefix function of `ababaca`?**
<details><summary>Answer</summary>

`0 0 1 2 3 0 1`.

</details>

**554. In KMP, what do you do after a full match?**
<details><summary>Answer</summary>

`k = pi[k − 1]`, not `k = 0`, so overlapping matches ("aa" in "aaa" → 0, 1) aren't missed.

</details>

**555. Why is KMP linear despite the inner `while`?**
<details><summary>Answer</summary>

k rises by at most 1 per text char; every fall back lowers it. Total fall backs ≤ total rises ≤ n: amortised O(n + m).

</details>

**556. What does `z[i]` store?**
<details><summary>Answer</summary>

The length of the longest substring starting at i that equals a prefix of the string.

</details>

**557. How do you search with the Z-function?**
<details><summary>Answer</summary>

Compute Z of `pattern + sep + text` (sep in neither string); every position with `z[i] == m` is a match.

</details>

**558. Rolling hash: how do you slide the window one step?**
<details><summary>Answer</summary>

`h = ((h − out · B^(m−1)) · B + in) mod M`, adding M before the final `% M` so it stays non-negative. O(1).

</details>

**559. Rabin–Karp: what happens on equal hashes?**
<details><summary>Answer</summary>

Confirm with a character compare (`regionMatches`). Collisions then cost time, never correctness.

</details>

**560. Hash of substring `s[l..r−1]` from prefix hashes?**
<details><summary>Answer</summary>

`(h[r] − h[l] · p[r − l]) mod M` (made non-negative). O(1) after O(n) setup.

</details>

**561. Smallest period of a string and the repetition test?**
<details><summary>Answer</summary>

`p = n − pi[n − 1]`; s is a whole repetition of its first p chars iff `n % p == 0` (and p < n for "two or more").

</details>

**562. Two different strings with the same `String.hashCode()`?**
<details><summary>Answer</summary>

`"Aa"` and `"BB"` (both 2112). Base 31 is fixed, so collisions are easy: never treat equal hashes as equal values.

</details>

**563. `regionMatches` vs `substring().equals()`?**
<details><summary>Answer</summary>

Same answer, but `regionMatches` compares in place; `substring` copies m chars into a new `String` first.

</details>

**564. How do you find the longest substring that appears twice?**
<details><summary>Answer</summary>

Binary search on the length L; for each L, hash all windows into a set and look for a repeat (confirm chars). O(n log n) expected.

</details>

**565. Which string algorithm suits a streamed input?**
<details><summary>Answer</summary>

KMP: the only state between characters is k, so chunks can be fed one by one (matches can span chunk boundaries).

</details>

## Mock Interview 1 and the Patterns Cheat Sheet  
> **In one line:** question-and-answer cards for "Mock Interview 1 and the Patterns Cheat Sheet": say the answer out loud, then open it.
>
> **Picture:** a practice exam with a cheat sheet beside it.

_Source: `revision/mock-interview-1.md`, `revision/patterns-cheatsheet.md`_

**566. Reverse an int's digits without `long`: how do you detect overflow?**
<details><summary>Answer</summary>

Before `rev = rev * 10 + d`, check `rev > MAX/10 || (rev == MAX/10 && d > 7)` and the mirror `rev < MIN/10 || (rev == MIN/10 && d < −8)`.

</details>

**567. Longest substring without repeats: why `left = Math.max(left, last[c])`?**
<details><summary>Answer</summary>

The old copy of c may already be left of the window ("abba"); without `max`, `left` jumps backwards and the answer is too big.

</details>

**568. Rotated sorted array search: what's the key test?**
<details><summary>Answer</summary>

One half around mid is always sorted (`a[lo] <= a[mid]` → left half). Check if the target is inside that half's range; else go to the other half. O(log n).

</details>

**569. Top k frequent with a heap: which word goes on top of the size-k min-heap?**
<details><summary>Answer</summary>

The worst kept word: fewest occurrences, and on ties the later word alphabetically. Pop worst-first, then reverse.

</details>

**570. Multi-source BFS: when do you mark a cell visited?**
<details><summary>Answer</summary>

When you push it, not when you poll it, or the same cell is queued many times.

</details>

**571. Constraint n ≤ 20 suggests what?**
<details><summary>Answer</summary>

Exponential search is fine: backtracking or bitmask DP (O(2ⁿ · n)).

</details>

**572. Constraint n ≤ 10⁵ to 10⁶ suggests what?**
<details><summary>Answer</summary>

O(n log n) or O(n): sort, heap, binary search, two pointers, sliding window, hashing.

</details>

## Day 37: Advanced Graphs (note and practice set)  
> **In one line:** question-and-answer cards for "Day 37: Advanced Graphs (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a city map with one-way streets and bridges.

_Source: `day-37-advanced-graphs.md`, `day-37-practice-problems.md`_

**573. Floyd–Warshall recurrence and loop order?**
<details><summary>Answer</summary>

`d[i][j] = min(d[i][j], d[i][k] + d[k][j])` with **k as the outer loop**, then i, then j. O(V³) time, O(V²) space.

</details>

**574. Why must k be the outer loop in Floyd–Warshall?**
<details><summary>Answer</summary>

Stage k means "stops allowed among the first k vertices". Every pair must finish stage k before stage k + 1 reads it. With k inside, measured 50 to 64% of cells came out wrong.

</details>

**575. How does Floyd–Warshall detect a negative cycle?**
<details><summary>Answer</summary>

After the run, some `d[i][i] < 0`. A negative self-loop counts too, so keep the minimum when loading edges onto `d[u][u]`.

</details>

**576. Why clamp at `-INF` when negative cycles are possible?**
<details><summary>Answer</summary>

Around a negative cycle the values keep falling and can grow exponentially in size until they overflow. `Math.max(-INF, sum)` keeps them bounded.

</details>

**577. How do you rebuild a Floyd–Warshall path?**
<details><summary>Answer</summary>

Keep `nxt[i][j]` = first hop. Direct edge: `nxt[u][v] = v`. When going through k improves i → j, set `nxt[i][j] = nxt[i][k]`. Walk `at = nxt[at][j]`.

</details>

**578. What is transitive closure and how do you compute it for n ≤ 300?**
<details><summary>Answer</summary>

"Can i reach j at all?" for every pair. Floyd–Warshall on booleans: `reach[i][j] |= reach[i][k] && reach[k][j]`. O(n³), or n³/64 with `long` bitsets.

</details>

**579. Define `tin[u]` and `low[u]`.**
<details><summary>Answer</summary>

`tin` = DFS discovery time. `low` = the smallest `tin` reachable from u's DFS subtree using tree edges down and at most one back edge.

</details>

**580. Bridge test vs cut-point test?**
<details><summary>Answer</summary>

Tree edge p–v is a bridge if `low[v] > tin[p]`. Non-root p is a cut point if some child has `low[v] >= tin[p]`. Root: cut point only with 2+ DFS children.

</details>

**581. Why skip the parent **edge id** and not the parent vertex when finding bridges?**
<details><summary>Answer</summary>

With two parallel cables between u and v, the second one is a real back edge. Skipping the vertex would ignore it and wrongly report a bridge.

</details>

**582. How many groups appear when vertex u fails?**
<details><summary>Answer</summary>

`C − 1 + pieces[u]`, where pieces counts DFS children with `low[v] >= tin[u]`, plus 1 for the part above u if u isn't a root. An isolated vertex gives C − 1.

</details>

**583. Kosaraju's two passes?**
<details><summary>Answer</summary>

Pass 1: DFS on G, record vertices by finish time. Pass 2: on the reversed graph, start DFS from the latest-finished unassigned vertex; each tree is one SCC. SCC ids come out in topological order of the condensation.

</details>

**584. Fewest edges to make a directed graph strongly connected?**
<details><summary>Answer</summary>

0 if it has one SCC; otherwise `max(sources, sinks)` of the condensation DAG.

</details>

**585. Who can reach every vertex in a directed graph?**
<details><summary>Answer</summary>

Exactly the members of the single SCC with no incoming edge in the condensation. If two or more SCCs have no incoming edge, nobody can.

</details>

**586. How does 2-SAT use SCCs?**
<details><summary>Answer</summary>

Each clause `a OR b` becomes `¬a → b` and `¬b → a`. Unsatisfiable iff x and ¬x share an SCC. Otherwise set x true when comp[x] comes later in topological order (bigger Kosaraju id) than comp[¬x].

</details>

**587. How do you avoid `StackOverflowError` in DFS on 10⁵ vertices?**
<details><summary>Answer</summary>

Iterative DFS with your own stack and a per-vertex "next edge" pointer, or run the recursive DFS on `new Thread(null, task, "main", 1 << 28)` with a big stack.

</details>

**588. What is CSR adjacency and why use it?**
<details><summary>Answer</summary>

Two arrays: `start[u]..start[u+1]` index into `to[]`. Built with a degree count and prefix sums. Uses 3 to 4 times less memory than `List<List<Integer>>` and no boxing.

</details>

**589. Why is `StreamTokenizer` safe for integers in CP?**
<details><summary>Answer</summary>

It reads each number as a `double`, exact for integers up to 2⁵³, so `(int) in.nval` is fine for int-sized inputs. It's several times faster than `Scanner`.

</details>


## Day 38: Monotonic Stack and Deque (note and practice set)  
> **In one line:** question-and-answer cards for "Day 38: Monotonic Stack and Deque (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** a queue where taller people send shorter ones home.

_Source: `day-38-monotonic-stack-deque.md`, `day-38-practice-problems.md`_

**590. What is a monotonic stack?**
<details><summary>Answer</summary>

A stack whose values always go one way from bottom to top. Falling → finds next/previous greater. Rising → finds next/previous smaller.

</details>

**591. The pop-while line for next greater element?**
<details><summary>Answer</summary>

`while (!st.isEmpty() && a[st.peek()] < a[i]) ans[st.pop()] = a[i]; st.push(i);`

</details>

**592. Why is a monotonic stack O(n) despite the nested while loop?**
<details><summary>Answer</summary>

Each index is pushed once and popped at most once, so all the pops together cost at most n (amortized O(1) per step).

</details>

**593. Next element vs previous element: where does each answer come from?**
<details><summary>Answer</summary>

Next: the new item that **causes** the pop. Previous: the item left on top **after** popping.

</details>

**594. Why store indexes rather than values on the stack?**
<details><summary>Answer</summary>

You can still read the value, and you also get distances (days to wait, spans, widths) and can tell when an index has left a window.

</details>

**595. How do you handle a circular array in next greater element?**
<details><summary>Answer</summary>

Loop i from 0 to 2n − 1 with `a[i % n]`, and push only during the first lap.

</details>

**596. Stock span formula?**
<details><summary>Answer</summary>

Pop while the top's price ≤ today's; span = i − top index, or i + 1 if the stack is empty.

</details>

**597. Largest rectangle in a histogram: width when bar j is popped by i?**
<details><summary>Answer</summary>

`i − left − 1`, where left is the index under j on the stack (or −1). Area = h[j] × width, in `long`. A height-0 sentinel at i = n flushes the stack.

</details>

**598. How do you turn "maximal rectangle of free cells" into histograms?**
<details><summary>Answer</summary>

For each row, `h[c] = free ? h[c] + 1 : 0`, then run largest rectangle on h. O(rows × cols).

</details>

**599. Sliding window maximum steps per element?**
<details><summary>Answer</summary>

Expire the front if `front <= i − k`; pop from the back while `a[back] <= a[i]`; push i; once i ≥ k − 1 the front is the window max. O(n) total.

</details>

**600. Why can a smaller, older value be dropped from the max-deque forever?**
<details><summary>Answer</summary>

The newer, bigger value stays in every future window at least as long, so the older one can never be the maximum again.

</details>

**601. Sum of subarray minimums: how are ties handled?**
<details><summary>Answer</summary>

left = distance to the previous **strictly** smaller, right = distance to the next smaller **or equal** (strict on one side, non-strict on the other), so each subarray is counted once. Sum `a[i] × left × right`.

</details>

**602. Remove k digits for the smallest number: idea?**
<details><summary>Answer</summary>

Increasing stack of digits; pop while k > 0 and top > new digit; drop leftover k from the end; strip leading zeros; empty means "0".

</details>

**603. Why prefer `ArrayDeque` over `java.util.Stack`?**
<details><summary>Answer</summary>

`Stack` extends `Vector`: synchronized on every call, allows index access, and iterates bottom to top. `ArrayDeque` is an unsynchronized circular array, faster, and iterates top to bottom.

</details>

**604. How does `ArrayDeque` give O(1) at both ends?**
<details><summary>Answer</summary>

A circular array with a head index: `addFirst` steps head back (wrapping), `addLast` writes after the tail. It grows by doubling (then 50%) when full, amortized O(1). It rejects `null`.

</details>

**605. Measured cost of `ArrayDeque<Integer>` vs an `int[]` stack for 10⁷ pushes and pops?**
<details><summary>Answer</summary>

About 376 ms vs 47 ms: boxing creates an `Integer` per value outside −128..127.

</details>


## Day 39: Intervals and Sweep Line (note and practice set)  
> **In one line:** question-and-answer cards for "Day 39: Intervals and Sweep Line (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** meetings on a timeline.

_Source: `day-39-intervals-sweep-line.md`, `day-39-practice-problems.md`_

**606. Overlap test for half-open intervals [s, e)?**
<details><summary>Answer</summary>

`a.s < b.e && b.s < a.e`. For closed intervals use `<=`.

</details>

**607. Merge intervals algorithm?**
<details><summary>Answer</summary>

Sort by start; for each interval, if it starts at or before the last block's end, set `last.e = max(last.e, cur.e)`; otherwise start a new block. O(n log n).

</details>

**608. Why `Math.max` when extending a merged block?**
<details><summary>Answer</summary>

The next interval may sit entirely inside the current one ([1, 10] then [2, 3]); the end must stay 10.

</details>

**609. Insert interval into a sorted non-overlapping list?**
<details><summary>Answer</summary>

Three phases: copy those ending before the new start, absorb all that overlap (min start, max end), copy the rest. O(n), no sort.

</details>

**610. Two ways to compute minimum meeting rooms?**
<details><summary>Answer</summary>

A min-heap of end times (reuse the room that frees first), or sort starts and ends separately and sweep. Both O(n log n); the sweep was 2.5× faster on 10⁶ meetings (no boxing).

</details>

**611. Tie rule in a meeting-room sweep with half-open meetings?**
<details><summary>Answer</summary>

Process ends before starts at the same time, so back-to-back meetings share a room.

</details>

**612. How do you pack a sweep event into one `long`?**
<details><summary>Answer</summary>

`time * 2 + type` with end = 0 and start = 1. Sorting the `long[]` orders by time with ends first, no comparator or objects.

</details>

**613. Difference array update and read?**
<details><summary>Answer</summary>

Update [l, r] by v: `diff[l] += v; diff[r + 1] -= v` (size n + 1). Read everything with one prefix sum. O(1) per update, offline only.

</details>

**614. Difference array for half-open trips [from, to)?**
<details><summary>Answer</summary>

`diff[from] += p; diff[to] -= p`. The passengers leave at `to` before new ones get in.

</details>

**615. What if coordinates go up to 10⁹?**
<details><summary>Answer</summary>

Use a `TreeMap<time, change>` of events (equal times add up via `merge`) or coordinate compression.

</details>

**616. Online booking check with a `TreeMap<start, end>`?**
<details><summary>Answer</summary>

Reject if `floorEntry(s)` ends after s or `ceilingEntry(s)` starts before e. O(log n) per booking.

</details>

**617. Max non-overlapping intervals: sort by what?**
<details><summary>Answer</summary>

By **end** time, then keep each interval that starts at or after the last kept end. Sorting by start is the classic wrong answer.

</details>

**618. Why never sort with `(a, b) -> a[0] - b[0]`?**
<details><summary>Answer</summary>

The subtraction overflows for far-apart values (2·10⁹ − (−2·10⁹) wraps negative) and the sort silently misorders or throws "Comparison method violates its general contract!". Use `Integer.compare` or `Comparator.comparingInt`.

</details>

**619. Is `Arrays.sort` stable?**
<details><summary>Answer</summary>

For objects yes (TimSort, O(n log n), O(n) extra). For primitives it uses Dual-Pivot Quicksort, not stable, which doesn't matter for plain numbers.

</details>

**620. How do you find free time common to everyone?**
<details><summary>Answer</summary>

Put all busy intervals together, sort by start, track the furthest end; every start strictly greater than that end leaves a gap.

</details>

**621. Length covered by at least k intervals with coordinates to 10⁹?**
<details><summary>Answer</summary>

Sort 2n events; between consecutive positions the depth is constant; add `pos − prev` if depth ≥ k, **before** applying the event at pos.

</details>


## Day 40: Advanced DP Patterns (note and practice set)  
> **In one line:** question-and-answer cards for "Day 40: Advanced DP Patterns (note and practice set)": say the answer out loud, then open it.
>
> **Picture:** bigger puzzles built from smaller solved pieces.

_Source: `day-40-advanced-dp.md`, `day-40-practice-problems.md`_

**622. What is `tails[k]` in the O(n log n) LIS?**
<details><summary>Answer</summary>

The smallest possible last value of an increasing subsequence of length k + 1. It stays sorted.

</details>

**623. LIS update for each x?**
<details><summary>Answer</summary>

Find the first tail ≥ x (lower bound) and replace it with x; if there is none, append. The final length is the answer.

</details>

**624. Is `tails` the LIS itself?**
<details><summary>Answer</summary>

No. For `[3, 4, 1]` it ends as `[1, 4]`, which isn't a subsequence. Store tail indexes and a parent per element to rebuild a real one.

</details>

**625. Longest non-decreasing subsequence: what changes?**
<details><summary>Answer</summary>

Use upper bound (first tail > x) instead of lower bound.

</details>

**626. Russian doll envelopes trick?**
<details><summary>Answer</summary>

Sort by width ascending and height **descending** for equal widths, then LIS on heights. The tie-break stops equal widths from nesting.

</details>

**627. Measured O(n²) vs O(n log n) LIS at n = 10⁵?**
<details><summary>Answer</summary>

13.8 s vs 19 ms.

</details>

**628. Interval DP: state, transition, fill order?**
<details><summary>Answer</summary>

`dp[i][j]` for a range; try every split k: `dp[i][k] + dp[k+1][j] + cost(i, k, j)`; fill by increasing length (or i descending, j ascending). Usually O(n³).

</details>

**629. Why choose the LAST balloon in burst balloons?**
<details><summary>Answer</summary>

If k is burst last in (i, j), its neighbours are then i and j, so the two sides are independent: `dp[i][j] = max(dp[i][k] + dp[k][j] + v[i]·v[k]·v[j])`.

</details>

**630. Cutting a stick: how do you keep the table small when L = 10⁹?**
<details><summary>Answer</summary>

Work on sorted cut indexes with 0 and L added as walls: `dp[i][j]` over (m + 2)² index pairs, cost `c[j] − c[i]` per cut.

</details>

**631. Merging adjacent files vs merging any two files?**
<details><summary>Answer</summary>

Adjacent only: interval DP with prefix sums, O(n³). Any two: greedy min-heap (Huffman), O(n log n).

</details>

**632. When is bitmask DP feasible?**
<details><summary>Answer</summary>

n ≤ about 20: 2²⁰ ≈ 10⁶ states × n transitions ≈ 2·10⁷. n = 30 would need 4 GB.

</details>

**633. Elevator rides state?**
<details><summary>Answer</summary>

For each set of people, the best pair (rides, weight in the last ride), compared rides first, then lighter last ride. O(2ⁿ · n).

</details>

**634. Assignment by bitmask DP: why no slot index in the state?**
<details><summary>Answer</summary>

Slots are filled in order, so the next slot is `Integer.bitCount(mask)`.

</details>

**635. Total cost of enumerating all submasks of all masks?**
<details><summary>Answer</summary>

O(3ⁿ): each item is outside the mask, in the mask only, or in both mask and submask. Loop: `for (s = mask; s > 0; s = (s − 1) & mask)`.

</details>

**636. Tree DP without recursion?**
<details><summary>Answer</summary>

Record a visit order with parents using an explicit stack, then process it in reverse (children before parents). If `parent[i] < i`, a loop from n down to 2 already works.

</details>

**637. House Robber III / office party states?**
<details><summary>Answer</summary>

`take[v] = val[v] + Σ skip[child]`, `skip[v] = Σ max(take[child], skip[child])`. Answer `max(take[root], skip[root])`.

</details>

**638. Rerooting formula for sum of distances?**
<details><summary>Answer</summary>

`ans[v] = ans[parent] − size[v] + (n − size[v])`, after a bottom-up pass for sizes and the root's answer.

</details>

**639. What does `Arrays.binarySearch` return?**
<details><summary>Answer</summary>

Some index of the key if present (not necessarily the first copy), otherwise `−(insertion point) − 1`.

</details>

**640. Why pack a DP state into a `long` key instead of a `String`?**
<details><summary>Answer</summary>

`(long) r << 32 | c` needs no string building per lookup; `r + "," + c` allocates on every call. An array is better still when states are dense.

</details>


## Mock Interview 3  
> **In one line:** question-and-answer cards for "Mock Interview 3": say the answer out loud, then open it.
>
> **Picture:** a second practice exam.

_Source: `revision/mock-interview-3.md`_

**641. Reverse a linked list in blocks of k: why a dummy node?**
<details><summary>Answer</summary>

The first block then has a "previous node" like every other block, so the head needs no special case.

</details>

**642. Top k frequent with a heap: which heap and which order?**
<details><summary>Answer</summary>

A min-heap of size k ordered worst-first (fewest occurrences, then the larger code on ties). Pop worst-first, then reverse for the output.

</details>

**643. Rotting oranges / infection spread: why one BFS with all sources?**
<details><summary>Answer</summary>

All infected cells start in the queue at minute 0; layers count minutes. Separate BFS runs would be O((r·c)²).

</details>

**644. Smallest-first topological order?**
<details><summary>Answer</summary>

Kahn's algorithm with a `PriorityQueue` instead of a queue. Sorting a normal topological order afterwards is wrong.

</details>

**645. Cheapest flight with at most k stops: why not plain Dijkstra?**
<details><summary>Answer</summary>

The cheapest path might use too many flights. Run Bellman–Ford for k + 1 rounds, each relaxing from a snapshot of the previous round.

</details>

**646. Decode ways recurrence?**
<details><summary>Answer</summary>

`ways(i) = (last digit ≠ 0 ? ways(i−1) : 0) + (last two digits in 10..26 ? ways(i−2) : 0)`, kept in two variables.

</details>

**647. Sum over all subarrays of (max − min) in O(n)?**
<details><summary>Answer</summary>

Σ max − Σ min, each by monotonic-stack contribution `a[j] × (j − left) × (i − j)` with ties strict on one side.

</details>

**648. My Calendar II (no triple booking) for q ≤ 1000?**
<details><summary>Answer</summary>

Keep accepted bookings and their pairwise overlaps (double-booked stretches). Reject if the new request overlaps any double stretch; otherwise add its overlaps with bookings to the double list.

</details>

**649. Fewest insertions to make a string a palindrome?**
<details><summary>Answer</summary>

Interval DP: equal ends → `dp[i+1][j−1]`, else `1 + min(dp[i+1][j], dp[i][j−1])`. Equals n − longest palindromic subsequence.

</details>

## Sharpening: Days 2, 3, 6 runnable internals  
> **In one line:** question-and-answer cards for "Sharpening: Days 2, 3, 6 runnable internals": say the answer out loud, then open it.
>
> **Picture:** three gadgets opened up with screwdrivers.

_Source: day-02 §14b, day-03 §16b, day-06 §15b (programs added 4 Dec)_

**650. Why does `(long) Math.pow(9, 17)` give the wrong answer even though 9¹⁷ fits in a long?**
<details><summary>Answer</summary>

A double has only 53 bits of precision, so whole numbers above 2⁵³ (about 9 × 10¹⁵) can be rounded. `Math.pow(9, 17)` is off by 1. Use fast exponentiation with longs (or `BigInteger.pow`) for exact powers.

</details>

**651. Why is `(long) Math.floor(x + 0.5)` not a correct `Math.round`?**
<details><summary>Answer</summary>

`0.49999999999999994 + 0.5` rounds to exactly 1.0, giving 1 instead of 0, and above 2⁵² adding 0.5 itself rounds. The real `Math.round` works on the double's bits.

</details>

**652. Inside a for-each over an `ArrayList`, which removals throw `ConcurrentModificationException` and which don't?**
<details><summary>Answer</summary>

Removing the second-to-last element ends the loop quietly (cursor == size, so `hasNext()` is false). Removing any other element, including the last, throws on the next `next()`. Use `Iterator.remove()` or `removeIf`.

</details>

**653. How does a simple `parseInt` detect overflow without tricks?**
<details><summary>Answer</summary>

Accumulate in a `long` and stop once the value passes 2,147,483,648, then check the signed result fits in `int`. (The JDK instead accumulates negatively so it never needs a long.)

</details>

**654. `byte b = 10; b += 300;`: what is b, and why does it compile?**
<details><summary>Answer</summary>

54. Compound assignment hides a cast: `b = (byte)(b + 300)` = `(byte) 310` = 310 − 256.

</details>

## Day 41: math for interviews  
> **In one line:** question-and-answer cards for "Day 41: math for interviews": say the answer out loud, then open it.
>
> **Picture:** a calculator for clocks and remainders.

_Source: day-41-math-for-interviews.md_

**655. Why write `lcm = a / gcd(a, b) * b` and not `a * b / gcd(a, b)`?**
<details><summary>Answer</summary>

`a * b` can overflow before the division. Dividing first keeps the intermediate value no bigger than the answer.

</details>

**656. Why is Euclid's gcd fast?**
<details><summary>Answer</summary>

Every two steps the larger number at least halves, so it takes O(log min(a, b)) steps.

</details>

**657. In the Sieve of Eratosthenes, why start crossing out at p·p, and why stop when p·p > n?**
<details><summary>Answer</summary>

Smaller multiples k·p with k < p were already crossed out by the prime factors of k. Any composite ≤ n has a prime factor ≤ √n.

</details>

**658. What does a smallest-prime-factor (SPF) sieve give you?**
<details><summary>Answer</summary>

spf[x] for every x ≤ n, so you can factorise any x ≤ n in O(log x) by dividing by spf[x] again and again.

</details>

**659. What is `-7 % 3` in Java, and how do you get the "clock" answer?**
<details><summary>Answer</summary>

−1 (the sign follows the dividend). `Math.floorMod(-7, 3)` gives 2.

</details>

**660. How do you compute a / b modulo a prime p?**
<details><summary>Answer</summary>

a · b^(p−2) mod p (Fermat's little theorem), valid when b is not a multiple of p.

</details>

**661. When does the Fermat inverse fail, and what do you use then?**
<details><summary>Answer</summary>

When the modulus is not prime (or b shares a factor with it). Use extended Euclid; an inverse exists only if gcd(b, m) = 1.

</details>

**662. How do you build all inverse factorials up to n in O(n)?**
<details><summary>Answer</summary>

invFact[n] = fact[n]^(p−2) once, then walk down: invFact[i−1] = invFact[i] · i mod p.

</details>

**663. Count the numbers in 1..30 divisible by 2, 3 or 5 with inclusion–exclusion.**
<details><summary>Answer</summary>

15 + 10 + 6 − 5 − 3 − 2 + 1 = 22.

</details>

**664. How many trailing zeros does 100! have, and why count 5s instead of 2s?**
<details><summary>Answer</summary>

24 (100/5 + 100/25). Each zero needs a 2 and a 5, and there are always more 2s than 5s.

</details>

**665. Why compute Legendre's sum by dividing n again and again instead of looping over powers of p?**
<details><summary>Answer</summary>

The powers pⁱ overflow near 10¹⁸; repeated `n /= p` never does.

</details>


## Day 41 practice set  
> **In one line:** question-and-answer cards for "Day 41 practice set": say the answer out loud, then open it.
>
> **Picture:** more practice with remainders.

_Source: day-41-practice-problems.md_

**666. Fibonacci number 10¹⁸ mod 10⁹ + 7: which method?**
<details><summary>Answer</summary>

Fast doubling (F(2k) = F(k)(2F(k+1) − F(k)), F(2k+1) = F(k)² + F(k+1)²) or 2×2 matrix power: O(log n).

</details>

**667. N-th magical number (divisible by a or b): which method?**
<details><summary>Answer</summary>

Binary search on the answer x, counting x/a + x/b − x/lcm(a, b).

</details>

**668. Primes in a window [L, R] with R up to 10¹² and R − L ≤ 10⁶?**
<details><summary>Answer</summary>

Segmented sieve: sieve primes up to √R, then cross out their multiples inside the window, starting at max(p·p, first multiple ≥ L).

</details>


## Mock Interview 4  
> **In one line:** question-and-answer cards for "Mock Interview 4": say the answer out loud, then open it.
>
> **Picture:** a third practice exam.

_Source: revision/mock-interview-4.md_

**669. a^b mod 1337 where b is a 2000-digit string: what is the loop?**
<details><summary>Answer</summary>

For each digit d: result = result^10 · a^d (mod 1337). Do not parse b as a number.

</details>

**670. Pairs with (a[i] + a[j]) divisible by k, with negative values: what goes wrong with `%`?**
<details><summary>Answer</summary>

`-1 % 5` is −1, so its partner residue is never found. Use `Math.floorMod`, and look for (k − r) mod k among earlier values.

</details>

**671. Subarrays with sum divisible by k: what must the residue map start with?**
<details><summary>Answer</summary>

{0: 1}, so that subarrays starting at index 0 are counted.

</details>

**672. Largest group of numbers linked by a common factor > 1: why union primes instead of comparing pairs?**
<details><summary>Answer</summary>

Pairwise gcd is O(n²). Factorising each number with an SPF sieve and unioning its primes is almost linear.

</details>

**673. Trailing zeros of n! in base 12?**
<details><summary>Answer</summary>

12 = 2²·3, so the answer is min(v₂(n!) / 2, v₃(n!)). For n = 100: min(97 / 2, 48) = 48.

</details>

**674. Why must ugly-number pointers use separate `if`s, not `else if`?**
<details><summary>Answer</summary>

When two products tie (6 = 2·3 = 3·2), both pointers must move, or 6 appears twice.

</details>

## Day 42: exceptions  
> **In one line:** question-and-answer cards for "Day 42: exceptions": say the answer out loud, then open it.
>
> **Picture:** a safety net under a tightrope.

_Source: day-42-exceptions.md_

**675. Which exceptions are checked?**
<details><summary>Answer</summary>

Every subclass of `Exception` that is not a subclass of `RuntimeException`. `RuntimeException` and `Error` (and their children) are unchecked.

</details>

**676. `try { return 1; } finally { return 2; }`: what is returned?**
<details><summary>Answer</summary>

2. A return (or throw) in finally replaces whatever the try or catch was doing, including a pending exception.

</details>

**677. `int x = 10; try { return x; } finally { x = 20; }`: what is returned?**
<details><summary>Answer</summary>

10. The return value is evaluated and saved before finally runs; only a mutable object's contents could still change.

</details>

**678. When does finally NOT run?**
<details><summary>Answer</summary>

When the JVM stops (`System.exit`, a crash, kill -9) or the thread never leaves the try (an infinite loop or deadlock).

</details>

**679. In try-with-resources, in what order are resources closed, and when?**
<details><summary>Answer</summary>

In reverse order of opening, right after the try body and before any catch or finally of that statement.

</details>

**680. The body throws B and close() throws C in try-with-resources. What does the caller see?**
<details><summary>Answer</summary>

B, with C in `B.getSuppressed()`. If the body succeeded, C itself is thrown.

</details>

**681. What happens with `try (Res r = null) { ... }`?**
<details><summary>Answer</summary>

The body runs and close() is simply skipped; there is no NullPointerException.

</details>

**682. Why must a custom exception have a `(String message, Throwable cause)` constructor?**
<details><summary>Answer</summary>

So translations can keep the original exception as the cause; otherwise its stack trace is lost.

</details>

**683. Is entering a try block expensive?**
<details><summary>Answer</summary>

No. It is only an entry in the method's exception table. Creating an exception is the costly part (fillInStackTrace is O(stack depth)).

</details>

**684. Why is finally's code repeated in the bytecode?**
<details><summary>Answer</summary>

javac copies the finally body into every exit path: the normal end, after each catch, and an "any" handler that rethrows.

</details>

**685. What does `Integer.MIN_VALUE / -1` do?**
<details><summary>Answer</summary>

Returns `Integer.MIN_VALUE` (it wraps). Only integer division by zero throws `ArithmeticException`.

</details>

**686. Can an overriding method declare a broader checked exception?**
<details><summary>Answer</summary>

No. It may declare the same, narrower, fewer or no checked exceptions; unchecked ones are always allowed.

</details>

**687. Why do production logs sometimes show an NPE with no stack trace?**
<details><summary>Answer</summary>

HotSpot's OmitStackTraceInFastThrow reuses a preallocated exception after many throws from one place. Find the first occurrence or run with -XX:-OmitStackTraceInFastThrow.

</details>

**688. What must you do when catching InterruptedException?**
<details><summary>Answer</summary>

Restore the flag with `Thread.currentThread().interrupt()` (or rethrow), so code further up knows the thread was asked to stop.

</details>

## Day 42 practice set  
> **In one line:** question-and-answer cards for "Day 42 practice set": say the answer out loud, then open it.
>
> **Picture:** practice falling into the safety net.

_Source: day-42-practice-problems.md_

**689. An exception thrown at level 3 is caught at level 2. Does level 1's finally block run?**
<details><summary>Answer</summary>

Yes. After the catch, level 2 and then level 1 return normally, and finally runs on a normal exit too.

</details>

## Day 43: generics  
> **In one line:** question-and-answer cards for "Day 43: generics": say the answer out loud, then open it.
>
> **Picture:** a lunch box that says what it holds.

_Source: day-43-generics.md_

**690. Why is `List<Integer>` not a `List<Number>`?**
<details><summary>Answer</summary>

Generics are invariant. Otherwise you could add a Double through the `List<Number>` reference into a list of Integers.

</details>

**691. What does PECS stand for, and what is the classic example?**
<details><summary>Answer</summary>

Producer Extends, Consumer Super. `Collections.copy(List<? super T> dest, List<? extends T> src)`.

</details>

**692. What can you add to a `List<? extends Number>`?**
<details><summary>Answer</summary>

Nothing except `null`; it might really be a `List<Double>`. You can read Numbers from it.

</details>

**693. What can you read from a `List<? super Integer>`?**
<details><summary>Answer</summary>

Only `Object`. You can add Integers to it.

</details>

**694. What is type erasure?**
<details><summary>Answer</summary>

javac checks generic types, then replaces T by its first bound (or Object) and inserts casts; at run time `List<String>` and `List<Integer>` are the same class.

</details>

**695. Name four things erasure forbids.**
<details><summary>Answer</summary>

`new T()`, `new T[n]` (and `new List<String>[n]`), `instanceof List<String>`, overloads with the same erasure; also static T fields, primitives as type arguments, and generic exception classes.

</details>

**696. What is a bridge method?**
<details><summary>Answer</summary>

A synthetic method javac adds so overriding survives erasure, e.g. `compareTo(Object)` that casts and calls `compareTo(Name)`.

</details>

**697. Why does `Collections.max` use `<T extends Comparable<? super T>>`?**
<details><summary>Answer</summary>

So classes that inherit compareTo from a parent qualify, e.g. java.sql.Timestamp, which is `Comparable<Date>`.

</details>

**698. Arrays vs generics when you store the wrong type?**
<details><summary>Answer</summary>

Arrays are covariant and throw ArrayStoreException at run time; generics are invariant and reject it at compile time.

</details>

**699. Where does a heap-polluted `List<String>` actually fail?**
<details><summary>Answer</summary>

At a later read, in the hidden checkcast, far from the bad write. `Collections.checkedList` makes it fail at the write.

</details>

**700. How do Jackson or Gson know the element type of `List<User>`?**
<details><summary>Answer</summary>

Generic types in declarations survive as signature metadata; a super type token (an anonymous subclass of `TypeReference<List<User>>`) records the full type.

</details>

**701. `list.remove(1)` on a `List<Integer>` removes what?**
<details><summary>Answer</summary>

The element at index 1 (`remove(int)` wins over boxing). Use `remove(Integer.valueOf(1))` to remove the value 1.

</details>

## Day 44: the Collections Framework  
> **In one line:** question-and-answer cards for "Day 44: the Collections Framework": say the answer out loud, then open it.
>
> **Picture:** a toolbox with drawers, bins and labelled boxes.

_Source: day-44-collections-framework.md_

**702. How does HashMap pick a bucket?**
<details><summary>Answer</summary>

hash = h ^ (h >>> 16) with h = key.hashCode(); index = hash & (capacity − 1). Capacity is always a power of two; a null key goes to bucket 0.

</details>

**703. When does a HashMap resize, and what are the defaults?**
<details><summary>Answer</summary>

When size exceeds capacity × load factor: 16 × 0.75 = 12, so the 13th entry doubles it to 32 (threshold 24), and so on. The table is created on the first put.

</details>

**704. When does a HashMap bucket become a tree?**
<details><summary>Answer</summary>

When its list reaches 8 entries and the table has at least 64 buckets (otherwise it resizes); it turns back into a list at 6.

</details>

**705. How does ArrayList grow?**
<details><summary>Answer</summary>

Empty until the first add, then 10 slots, then old + old/2 each time it's full (10, 15, 22, 33, 49, 73, ...), copying with Arrays.copyOf.

</details>

**706. What breaks if you override equals but not hashCode?**
<details><summary>Answer</summary>

Equal objects land in different buckets, so `contains` fails and sets hold duplicates.

</details>

**707. What happens to a HashMap entry whose key is mutated after insertion?**
<details><summary>Answer</summary>

It stays in the bucket of the old hash, so get/contains/remove can't find it, yet it still counts in size(): a leak.

</details>

**708. Why can a TreeSet have fewer elements than a HashSet given the same input?**
<details><summary>Answer</summary>

TreeSet decides duplicates by compareTo/compare, HashSet by equals. BigDecimal 1.0 vs 1.00, or a case-insensitive comparator, give 0 for unequal objects.

</details>

**709. How does a fail-fast iterator detect modification?**
<details><summary>Answer</summary>

It saves modCount when created and checks it in every next(); a structural change made other than through the iterator throws ConcurrentModificationException.

</details>

**710. Why doesn't removing the second-to-last element in a for-each throw CME?**
<details><summary>Answer</summary>

After the removal cursor == size, so hasNext() (which doesn't check modCount) returns false and the loop ends, silently skipping the last element.

</details>

**711. What does `Arrays.asList(arr)` return?**
<details><summary>Answer</summary>

A fixed-size list view backed by the array: set writes through, add/remove throw UnsupportedOperationException; with an int[] it's a List<int[]> of size 1.

</details>

**712. `Collections.unmodifiableList(l)` vs `List.copyOf(l)`?**
<details><summary>Answer</summary>

The first is a read-only view that still shows changes to l; the second is an immutable copy (and rejects nulls).

</details>

**713. Why does printing a PriorityQueue not show sorted order?**
<details><summary>Answer</summary>

It prints the heap array; only the head is guaranteed to be the smallest. Poll repeatedly for sorted order.

</details>

**714. How is HashSet implemented?**
<details><summary>Answer</summary>

As a HashMap whose keys are the elements and whose values are one shared dummy object.

</details>

**715. Comparable vs Comparator?**
<details><summary>Answer</summary>

Comparable: the class's single natural order (compareTo, java.lang). Comparator: any number of external, chainable orders (compare, java.util).

</details>

## Day 45: lambdas and functional interfaces  
> **In one line:** question-and-answer cards for "Day 45: lambdas and functional interfaces": say the answer out loud, then open it.
>
> **Picture:** a short note that says what to do.

_Source: day-45-lambdas-functional-interfaces.md_

**716. What is a functional interface?**
<details><summary>Answer</summary>

An interface with exactly one abstract method (default, static and Object's public methods don't count). `@FunctionalInterface` makes the compiler check it.

</details>

**717. Why does `var f = x -> x;` not compile?**
<details><summary>Answer</summary>

A lambda has no type of its own; it needs a target type (a functional interface) from the context, and `var` provides none ("cannot infer type").

</details>

**718. Why must captured local variables be effectively final?**
<details><summary>Answer</summary>

The lambda gets a copy of the value (it may run later or on another thread), so changing the variable would make the copy stale and invite data races.

</details>

**719. Name the four kinds of method references.**
<details><summary>Answer</summary>

Static (`Integer::parseInt`), bound instance (`System.out::println`), unbound instance where the first parameter is the receiver (`String::length`), constructor (`ArrayList::new`).

</details>

**720. `f.andThen(g)` vs `f.compose(g)`?**
<details><summary>Answer</summary>

`andThen` runs f first: g(f(x)). `compose` runs g first: f(g(x)).

</details>

**721. What does `this` mean inside a lambda vs inside an anonymous class?**
<details><summary>Answer</summary>

In a lambda, the enclosing object (a lambda has no `this` of its own). In an anonymous class, the anonymous object itself.

</details>

**722. How does javac compile a lambda?**
<details><summary>Answer</summary>

The body becomes a private (usually static) method and the expression becomes `invokedynamic`; at first run `LambdaMetafactory` spins a hidden class implementing the interface.

</details>

**723. Does evaluating a non-capturing lambda create a new object each time?**
<details><summary>Answer</summary>

No, in practice the same instance is reused. A capturing lambda creates a new object per evaluation (holding the captured values). Never rely on either with `==`.

</details>

**724. Why prefer `IntPredicate`/`ToIntFunction` over `Predicate<Integer>`/`Function<T, Integer>`?**
<details><summary>Answer</summary>

The generic ones box every int into an Integer; the primitive specialisations avoid the allocation and unboxing.

</details>

**725. `opt.orElse(load())` vs `opt.orElseGet(() -> load())`?**
<details><summary>Answer</summary>

`orElse` always runs `load()` (arguments are evaluated first); `orElseGet` runs the supplier only when the Optional is empty.

</details>

**726. How do you use a method that throws a checked exception inside `map`?**
<details><summary>Answer</summary>

Catch inside the lambda and rethrow unchecked (keep the cause, e.g. `UncheckedIOException`), write a throwing functional interface plus an adapter, or use a plain loop.

</details>

**727. What happens if you chain 10,000 `andThen` calls in a loop and call the result?**
<details><summary>Answer</summary>

Each link nests one call inside the next, so one call is 10,000 frames deep: `StackOverflowError` on a default stack (measured on JDK 21). Keep a list of steps and loop instead.

</details>

**728. Why does a method reference on a null object fail immediately?**
<details><summary>Answer</summary>

`obj::method` evaluates and null-checks the receiver when the reference is created, so it throws NPE right there; the lambda `() -> obj.method()` fails only when called.

</details>


## Day 45 practice set  
> **In one line:** question-and-answer cards for "Day 45 practice set": say the answer out loud, then open it.
>
> **Picture:** more practice writing short notes.

_Source: day-45-practice-problems.md_

**729. Undo for a `set x` command has no arithmetic inverse. How does a lambda command handle it?**
<details><summary>Answer</summary>

The undo lambda captures the old value when the command is created: `long old = value; new Command(v -> x, v -> old)`.

</details>

## Day 46: the Streams API  
> **In one line:** question-and-answer cards for "Day 46: the Streams API": say the answer out loud, then open it.
>
> **Picture:** water flowing through a line of filters.

_Source: day-46-streams-api.md_

**730. Stream vs collection?**
<details><summary>Answer</summary>

A collection stores elements and is reusable. A stream stores nothing, describes a computation over a source, is lazy, single-use, and can be infinite.

</details>

**731. Intermediate vs terminal operations?**
<details><summary>Answer</summary>

Intermediate ones (`filter`, `map`, `sorted`) return a new stream and are lazy. A terminal one (`collect`, `count`, `forEach`, `reduce`, `findFirst`) produces a result and starts the whole pipeline.

</details>

**732. In what order does `Stream.of("a","bb","ccc").filter(len > 1).map(upper).findFirst()` run the lambdas?**
<details><summary>Answer</summary>

filter a, filter bb, map bb, then stop. Elements go through all stages one at a time, and findFirst cancels the source loop; "ccc" is never read.

</details>

**733. How is a stream pipeline built inside?**
<details><summary>Answer</summary>

Each intermediate call adds a stage object (a linked list from `ReferencePipeline$Head`). The terminal operation wraps a chain of `Sink`s and pushes each element from the source's Spliterator through it.

</details>

**734. Why is `sorted()` called a barrier?**
<details><summary>Answer</summary>

It must buffer every element before passing the first one on (O(n) memory, O(n log n) time), so it never finishes on an infinite stream and doesn't let `limit`/`findFirst` stop the source.

</details>

**735. What is the loop equivalent of `flatMap`, `distinct` and `groupingBy(f, counting())`?**
<details><summary>Answer</summary>

flatMap = a nested loop; distinct = `if (seen.add(x))`; groupingBy with counting = `map.merge(f(x), 1L, Long::sum)`.

</details>

**736. What does `toMap` do with duplicate keys and with null values?**
<details><summary>Answer</summary>

Duplicate key without a merge function: `IllegalStateException: Duplicate key K (attempted merging values A and B)`. A null value: `NullPointerException`.

</details>

**737. `partitioningBy` vs `groupingBy(x -> condition)`?**
<details><summary>Answer</summary>

`partitioningBy` always contains both `false` and `true` keys; `groupingBy` only has the keys that occurred.

</details>

**738. `Stream.toList()` vs `Collectors.toList()`?**
<details><summary>Answer</summary>

`toList()` is unmodifiable and allows nulls. `Collectors.toList()` promises no type or mutability (an `ArrayList` today); use `toCollection(ArrayList::new)` to modify.

</details>

**739. Why can `count()` skip your `peek` or `map`?**
<details><summary>Answer</summary>

Since Java 9, if the size is known (a SIZED source with no `filter`/`flatMap`), `count()` returns it without running the pipeline.

</details>

**740. What are the rules for a correct parallel `reduce`?**
<details><summary>Answer</summary>

An associative, stateless operator and a true identity (`op(identity, x) == x`). A fake identity is added once per chunk: `Stream.of(1,2,3,4).parallel().reduce(10, Integer::sum)` gave 50, not 20.

</details>

**741. Which thread pool do parallel streams use, and why does that matter?**
<details><summary>Answer</summary>

`ForkJoinPool.commonPool()` (cores − 1 workers plus the caller), shared by the whole JVM. Blocking work there starves every other parallel stream.

</details>

**742. What does `IntStream.of(Integer.MAX_VALUE, 1).sum()` return?**
<details><summary>Answer</summary>

`Integer.MIN_VALUE`: `IntStream.sum()` is int arithmetic and wraps. Use `asLongStream().sum()`.

</details>

**743. What do `allMatch`, `anyMatch` and `average()` return on an empty stream?**
<details><summary>Answer</summary>

`allMatch` true (and `noneMatch` true), `anyMatch` false, `average()` `OptionalDouble.empty`, `sum()` 0.

</details>


## Day 46 practice set  
> **In one line:** question-and-answer cards for "Day 46 practice set": say the answer out loud, then open it.
>
> **Picture:** more practice with water filters.

_Source: day-46-practice-problems.md_

**744. Does `stream.sorted().filter(p).sorted()` sort twice?**
<details><summary>Answer</summary>

No. The first sorted sets the pipeline's SORTED flag, filter keeps it, so the JDK skips the second sort (elements pass straight through). `map` would clear the flag.

</details>

## Day 47: Optional, immutability and records  
> **In one line:** question-and-answer cards for "Day 47: Optional, immutability and records": say the answer out loud, then open it.
>
> **Picture:** a gift box that may be empty.

_Source: day-47-optional-immutability-records.md_

**745. Where should `Optional` be used, and where not?**
<details><summary>Answer</summary>

As the return type of a method that may have no result. Not for fields (not Serializable), parameters, collections, or `Optional<List>` (return an empty list).

</details>

**746. `Optional.of(x)` vs `Optional.ofNullable(x)`?**
<details><summary>Answer</summary>

`of` throws NPE immediately if x is null; `ofNullable` turns null into `Optional.empty()`.

</details>

**747. What does `Optional.of("a").map(s -> null)` return?**
<details><summary>Answer</summary>

`Optional.empty`: if the mapping function returns null, map gives an empty Optional.

</details>

**748. `map` vs `flatMap` on Optional?**
<details><summary>Answer</summary>

`map` wraps the function's result; `flatMap` is for functions that already return an Optional (otherwise you get `Optional<Optional<T>>`).

</details>

**749. What does `Optional.or(supplier)` do (Java 9)?**
<details><summary>Answer</summary>

If empty, it lazily asks the supplier for another Optional; if present, it returns itself without calling the supplier.

</details>

**750. Rules for an immutable class?**
<details><summary>Answer</summary>

No setters; final class; private final fields; defensive copies of mutable inputs and outputs; don't let `this` escape the constructor.

</details>

**751. Is `final List<String> list = new ArrayList<>()` immutable?**
<details><summary>Answer</summary>

No. `final` stops reassigning the variable; the list's contents can still change.

</details>

**752. `Collections.unmodifiableList(l)` vs `List.copyOf(l)`?**
<details><summary>Answer</summary>

The first is a read-only view that shows later changes to l (nulls allowed). `copyOf` is a frozen snapshot that rejects nulls (and returns the same object if l is already an unmodifiable List.of/copyOf list).

</details>

**753. What does javac generate for `record Point(int x, int y)`?**
<details><summary>Answer</summary>

A final class extending `java.lang.Record`, private final fields, a canonical constructor, accessors `x()`/`y()`, and equals/hashCode/toString implemented with invokedynamic and `ObjectMethods.bootstrap`.

</details>

**754. What is a compact constructor and how does it normalise?**
<details><summary>Answer</summary>

A canonical constructor with no parameter list. You validate and may reassign the parameters (`value = value.trim()`); javac assigns the fields from them at the end. Assigning `this.value` there does not compile.

</details>

**755. What may a record not contain?**
<details><summary>Answer</summary>

Instance fields ("field declaration must be static") and an `extends` clause. Static fields, methods, interfaces and extra constructors that delegate to the canonical one are fine.

</details>

**756. Why are records only shallowly immutable, and what is the fix?**
<details><summary>Answer</summary>

A component like a List can still be changed by whoever holds it. Copy it in the compact constructor: `members = List.copyOf(members);`.

</details>

**757. What is the array-component trap in records?**
<details><summary>Answer</summary>

The generated equals compares array references, and toString prints `[I@…`. Override with `Arrays.equals`/`hashCode`/`toString`, or use a List.

</details>

**758. Why are immutable objects thread-safe without locks?**
<details><summary>Answer</summary>

Nothing can change after construction, and the memory model (JLS 17.5) guarantees every thread sees final fields fully initialised once construction finished, if `this` didn't escape.

</details>

**759. `Integer a = 128, b = 128; a == b`?**
<details><summary>Answer</summary>

false: `Integer.valueOf` caches only −128..127, so `==` compares different objects. Use `equals`.

</details>


## Day 47 practice set  
> **In one line:** question-and-answer cards for "Day 47 practice set": say the answer out loud, then open it.
>
> **Picture:** more practice with possibly-empty boxes.

_Source: day-47-practice-problems.md_

**760. A mutable HashSet element is renamed. When is it found under its new name?**
<details><summary>Answer</summary>

Only if the old and new names have the same hash: HashMap stores each entry's hash at insertion and checks it before equals. Under the old name it's never found (equals fails), but size still counts it.

</details>

## Day 48: concurrency basics  
> **In one line:** question-and-answer cards for "Day 48: concurrency basics": say the answer out loud, then open it.
>
> **Picture:** several cooks sharing one kitchen.

_Source: day-48-concurrency-basics.md_

**761. Why is `count++` not thread-safe?**
<details><summary>Answer</summary>

It is three steps (read, add, write). Two threads can read the same value, and one update is lost. Use `AtomicInteger`/`LongAdder` or a lock.

</details>

**762. Does `volatile` make `count++` safe?**
<details><summary>Answer</summary>

No. volatile gives visibility and ordering, not atomicity; a volatile counter still loses updates (shown on JDK 21).

</details>

**763. What does `synchronized` guarantee?**
<details><summary>Answer</summary>

Mutual exclusion on one monitor, and visibility: everything before an unlock is visible to the next thread that locks the same monitor.

</details>

**764. What does each form of `synchronized` lock?**
<details><summary>Answer</summary>

An instance method locks `this`; a static method locks the Class object; a block locks the given object. Different objects don't exclude each other.

</details>

**765. What can happen with a non-volatile `while (!stop)` loop?**
<details><summary>Answer</summary>

The JIT may hoist the read, so the loop never sees `stop = true` from another thread (it was still running 1 s later in the Day 48 program). Make the flag volatile.

</details>

**766. Name the six thread states.**
<details><summary>Answer</summary>

NEW, RUNNABLE, BLOCKED (waiting for a monitor), WAITING (join/wait/park), TIMED_WAITING (sleep, timed join/wait), TERMINATED.

</details>

**767. `start()` vs `run()`?**
<details><summary>Answer</summary>

`start()` creates a new thread that calls run(); `run()` is a plain call on the current thread. A thread can be started only once (IllegalThreadStateException).

</details>

**768. Four conditions for deadlock, and the usual fix?**
<details><summary>Answer</summary>

Mutual exclusion, hold-and-wait, no preemption, circular wait. Fix: one global lock order (for example by id), or `tryLock` with a timeout.

</details>

**769. How does CAS-based `incrementAndGet` work?**
<details><summary>Answer</summary>

Loop: read old, compute old + 1, `compareAndSet(old, new)`; if another thread changed the value meanwhile, the CAS fails and it retries.

</details>

**770. What happens to an exception thrown inside a task passed to `submit`?**
<details><summary>Answer</summary>

It is stored in the Future. Nothing is printed; only `future.get()` reveals it, as an `ExecutionException` with the original as its cause.

</details>

**771. How does a `ThreadPoolExecutor` handle a new task?**
<details><summary>Answer</summary>

Below core size: new thread. Else: queue it. Queue full: new thread up to max. Still full: the rejection handler (Abort throws, CallerRuns runs it on the submitter). With an unbounded queue, max is never used.

</details>

**772. How does `ConcurrentHashMap.put` work in Java 8+?**
<details><summary>Answer</summary>

Spread the hash; CAS the node into an empty bin (no lock); if the bin is being moved, help the resize; otherwise `synchronized` on the bin's first node; treeify at 8; update the striped size counter.

</details>

**773. Is `ConcurrentHashMap.get` locked?**
<details><summary>Answer</summary>

No. It uses volatile reads of the table and nodes, and follows ForwardingNodes during a resize.

</details>

**774. Why does `ConcurrentHashMap` reject null keys and values?**
<details><summary>Answer</summary>

So `get` returning null unambiguously means "absent"; a separate containsKey check could race with other threads.

</details>

**775. What changed from Java 7's ConcurrentHashMap?**
<details><summary>Answer</summary>

Java 7 had 16 Segments, each with its own ReentrantLock. Java 8 locks single bins and uses CAS, so it scales further and uses less memory.

</details>

**776. Why doesn't `for (Future<Integer> f : pool.invokeAll(List.of(() -> 1)))` compile?**
<details><summary>Answer</summary>

With no target type, the lambdas infer `Callable<Object>`, giving `Future<Object>`. Put the tasks in a `List<Callable<Integer>>` variable first.

</details>


## Day 48 practice set  
> **In one line:** question-and-answer cards for "Day 48 practice set": say the answer out loud, then open it.
>
> **Picture:** more practice with shared kitchens.

_Source: day-48-practice-problems.md_

**777. Why must `wait()` always be called inside a `while` loop?**
<details><summary>Answer</summary>

Wake-ups can be spurious, and `notifyAll` wakes threads whose condition is still false; the loop re-checks the condition before proceeding.

</details>

## Mock Interview 5 (Java core, Days 42 to 48)  
> **In one line:** question-and-answer cards for "Mock Interview 5 (Java core, Days 42 to 48)": say the answer out loud, then open it.
>
> **Picture:** a fourth practice exam on Java core.

_Source: revision/mock-interview-5.md_

**778. When does a ThreadPoolExecutor with core 2, max 10 and a bounded queue of 100 create its 3rd thread?**
<details><summary>Answer</summary>

Only when both core threads are busy AND the queue is full (the 103rd waiting task). Before that, tasks go into the queue.

</details>

**779. Why does `smallestK` take a `Comparator<? super T>` rather than a `Comparator<T>`?**
<details><summary>Answer</summary>

The comparator only consumes T values (PECS: consumer super), so a comparator of a supertype, such as `Comparator<Object>`, should also work.

</details>

**780. How do you find the k smallest of n items in O(n log k)?**
<details><summary>Answer</summary>

Keep a max-heap of size k (the comparator reversed); add each item and poll when the size exceeds k; sort the k survivors at the end.

</details>

**781. Which two TreeMap calls check a new half-open booking [s, e) against existing ones?**
<details><summary>Answer</summary>

`floorEntry(s)` must end ≤ s, and `ceilingKey(s)` must be ≥ e. Only these two neighbours can overlap, because accepted bookings never overlap each other.

</details>

**782. How do you count revenue per product inside each region in one stream pass?**
<details><summary>Answer</summary>

`groupingBy(Sale::region, groupingBy(Sale::product, summingLong(Sale::revenue)))`: the inner collector decides what each group becomes.

</details>

**783. Why does `parse` return `Optional<Version>` rather than throwing or returning null?**
<details><summary>Answer</summary>

"Invalid" becomes part of the type; the caller must handle it (e.g. `ifPresentOrElse`), and there is no null to forget to check.

</details>

**784. Why does a TreeSet of versions treat `01.2.3` and `1.2.3` as one element?**
<details><summary>Answer</summary>

TreeSet uses `compareTo` for equality, and both parse to the same numbers, so compareTo returns 0.

</details>

**785. Why is `int[] hist` with `hist[d]++` from several threads wrong, and what replaces it?**
<details><summary>Answer</summary>

`++` is read-add-write, so updates are lost. Use `AtomicLongArray.incrementAndGet(d)`, or per-thread arrays merged at the end.

</details>

**786. Two records `record Arr(int[] a)` are made from equal arrays. Are they equal?**
<details><summary>Answer</summary>

No: the generated equals compares array components by reference. Copy defensively and override equals/hashCode with `Arrays.equals`/`Arrays.hashCode`, or use `List.copyOf`.

</details>

**787. `try { return 1; } finally { return 2; }` returns what, and why is it dangerous?**
<details><summary>Answer</summary>

2. A return in finally replaces the earlier result and silently discards any exception thrown in try.

</details>


## Quiz 4 Dec (d): Java core, Days 42 to 48  
> **In one line:** question-and-answer cards for "Quiz 4 Dec (d): Java core, Days 42 to 48": say the answer out loud, then open it.
>
> **Picture:** a quick quiz on Java core.

_Source: revision/quiz-2026-12-04d.md_

**788. `String ns = null; Supplier<Integer> r = ns::length;` — when does it throw?**
<details><summary>Answer</summary>

Immediately, on that line: a bound method reference evaluates its receiver when it is created. `() -> ns.length()` throws only when called.

</details>

**789. In a for-each over ["a", "b", "c"], `remove("b")` runs. What happens?**
<details><summary>Answer</summary>

No exception: the size drops to 2, `hasNext()` returns false, and "c" is skipped. Fail-fast is best-effort.

</details>

**790. What do `peek` before `sorted()` and `peek` after it see when the pipeline ends with `findFirst()`?**
<details><summary>Answer</summary>

Before: every element (sorted is a stateful barrier). After: only the first element, because findFirst short-circuits.

</details>

**791. What does `Optional.of("x").map(s -> null)` give?**
<details><summary>Answer</summary>

`Optional.empty()`: map wraps the result with `ofNullable`.

</details>

**792. Can a record's compact constructor change a component value?**
<details><summary>Answer</summary>

Yes, by reassigning the parameter (e.g. `if (x < 0) x = 0;`); the field is assigned from it at the end. You cannot assign `this.x` there.

</details>

**793. `Collections.unmodifiableList(base)` vs `List.copyOf(base)` after `base.add(3)`?**
<details><summary>Answer</summary>

The view shows the new element (it follows base); the copy does not.

</details>

**794. Why don't `void m(List<String>)` and `void m(List<Integer>)` compile together?**
<details><summary>Answer</summary>

Name clash: both erase to `m(List)`.

</details>

## Day 49: JVM memory and garbage collection  
> **In one line:** question-and-answer cards for "Day 49: JVM memory and garbage collection": say the answer out loud, then open it.
>
> **Picture:** a house with rooms (memory areas) and a cleaner (GC).

_Source: day-49-jvm-memory-gc.md_

**795. What lives on a thread's stack, and what lives on the heap?**
<details><summary>Answer</summary>

The stack holds one frame per active call: local primitives, local references, parameters. Every object and array (including fields and static values) lives on the shared heap.

</details>

**796. What replaced PermGen, and where does it live?**
<details><summary>Answer</summary>

Metaspace (Java 8+), in native memory, unlimited by default. A classloader leak gives `OutOfMemoryError: Metaspace`.

</details>

**797. How big are `new Object()`, `Integer`, `Long` and `String` (without its array) on a 64-bit JVM?**
<details><summary>Answer</summary>

16, 16, 24 and 24 bytes (12-byte header + fields, padded to 8), measured with a class histogram on JDK 21.

</details>

**798. Why is `class PLI { long x; int y; }` the same size as `class PL { long x; }`?**
<details><summary>Answer</summary>

The long can't start at offset 12 (not 8-aligned), so the int fills the gap at 12–15; both are 24 bytes.

</details>

**799. How does the GC decide an object is garbage?**
<details><summary>Answer</summary>

It is not reachable from any GC root (stack locals, static fields, JNI refs, live threads). Unreachable cycles are garbage too: Java doesn't count references.

</details>

**800. Explain the young generation in three steps.**
<details><summary>Answer</summary>

New objects go into Eden; a young GC copies the live ones to a Survivor space (age + 1) and empties Eden; objects that reach the tenuring threshold (max 15) are promoted to Old.

</details>

**801. Why are short-lived objects cheap to collect?**
<details><summary>Answer</summary>

A copying young GC only touches live objects; dead ones in Eden are reclaimed without being visited.

</details>

**802. G1 vs ZGC in one sentence each?**
<details><summary>Answer</summary>

G1 (the default) splits the heap into regions, aims for a pause target (200 ms) and collects the most-garbage regions first; ZGC does marking and compaction concurrently with pauses under 1 ms.

</details>

**803. When does the JVM pick Serial GC instead of G1?**
<details><summary>Answer</summary>

When it sees fewer than 2 CPUs or less than about 1.8 GB of RAM (not a "server-class machine"), which is common in small containers.

</details>

**804. Soft vs weak reference?**
<details><summary>Answer</summary>

A soft reference is cleared only under memory pressure; a weak one at the next GC that finds it only weakly reachable.

</details>

**805. Name five common Java memory leaks.**
<details><summary>Answer</summary>

Growing static collections, ThreadLocals in pooled threads without `remove()`, unregistered listeners, classloader leaks on redeploy, unclosed resources (also mutable HashMap keys, inner classes holding their outer object).

</details>

**806. What is the sign of a leak in a GC log?**
<details><summary>Answer</summary>

The heap used **after** each full or mixed GC (the floor) keeps rising over hours; a sawtooth that returns to the same floor is healthy.

</details>

**807. Name four OutOfMemoryError messages and the memory each points to.**
<details><summary>Answer</summary>

Java heap space (heap), Metaspace (class metadata), unable to create native thread (OS threads), direct buffer memory (off-heap NIO buffers); also GC overhead limit exceeded and Requested array size exceeds VM limit.

</details>

**808. A pod is OOMKilled (exit 137) with no Java error. Why?**
<details><summary>Answer</summary>

The process exceeded the container limit: heap plus non-heap memory (metaspace, stacks, code cache, direct buffers) was more than the limit. Leave about 25 % headroom (`-XX:MaxRAMPercentage=75`).

</details>

**809. Shallow vs retained size?**
<details><summary>Answer</summary>

Shallow: the object's own bytes. Retained: everything that would be freed if it were collected (it plus what only it keeps alive).

</details>

**810. How do you find a memory leak?**
<details><summary>Answer</summary>

Confirm the rising floor in GC logs, take a heap dump (`jcmd <pid> GC.heap_dump` or HeapDumpOnOutOfMemoryError), open it in Eclipse MAT, read the dominator tree and the leak suspects, follow the path to GC roots, fix the holder.

</details>

**811. In a thread dump, how do you see who blocks whom?**
<details><summary>Answer</summary>

Match the address in one thread's `- waiting to lock <0x…>` with another thread's `- locked <0x…>`. Take three dumps 5 to 10 seconds apart.

</details>

**812. Why does a 1 MB array waste space in a heap with 1 MB G1 regions?**
<details><summary>Answer</summary>

It's humongous (at least half a region), and 1 MB plus the 16-byte header needs two regions; Day 49's program fitted only 15 such arrays in a 32 MB heap.

</details>


## Day 49 practice set  
> **In one line:** question-and-answer cards for "Day 49 practice set": say the answer out loud, then open it.
>
> **Picture:** practice tidying the house.

_Source: day-49-practice-problems.md_

**813. How do you compute retained size without building a dominator tree?**
<details><summary>Answer</summary>

For each live object v, re-run the mark phase without entering v; retained(v) = live bytes − live bytes without v. O(n · (n + m)).

</details>

**814. Why parse GC pause durations into integer microseconds?**
<details><summary>Answer</summary>

Summing doubles prints values like 182.58499999; integers keep the sum exact.

</details>

**815. Why must the mark phase or a tree walk use an explicit stack when input controls the depth?**
<details><summary>Answer</summary>

The default 1 MB stack holds only about 22,000 small frames; a 10⁶-node chain overflows recursion, while an `ArrayDeque` lives on the heap.

</details>

**816. What JDK 21 message replaced `Direct buffer memory`?**
<details><summary>Answer</summary>

`Cannot reserve N bytes of direct buffer memory (allocated: …, limit: …)`. Match on "direct buffer memory", not the whole line.

</details>

**817. How do two class histograms reveal a leak?**
<details><summary>Answer</summary>

Diff them under the same load: the class whose bytes keep growing (e.g. +5000 Session instances in 30 minutes) is the suspect; then find its path to GC roots in a heap dump.

</details>

## Day 50: Java I/O and NIO  
> **In one line:** question-and-answer cards for "Day 50: Java I/O and NIO": say the answer out loud, then open it.
>
> **Picture:** pipes carrying water in and out of files.

_Source: day-50-java-io-nio.md_

**818. Byte streams vs character streams?**
<details><summary>Answer</summary>

`InputStream`/`OutputStream` move raw bytes (any data); `Reader`/`Writer` move chars and need a charset. `InputStreamReader`/`OutputStreamWriter` bridge them.

</details>

**819. Why is unbuffered `FileInputStream.read()` slow?**
<details><summary>Answer</summary>

Each call is a system call into the kernel. A buffer (8,192 bytes/chars) turns thousands of calls into one; Day 50 measured more than 10× per byte.

</details>

**820. What is Java's default charset, and why name one anyway?**
<details><summary>Answer</summary>

UTF-8 since Java 18 (JEP 400); before, the OS locale. Naming it makes behaviour identical on every machine and version.

</details>

**821. Why does `é` turn into `Ã©`?**
<details><summary>Answer</summary>

Its UTF-8 bytes C3 A9 were decoded as ISO-8859-1/Windows-1252, where each byte is one character.

</details>

**822. `Files.readAllLines` vs `InputStreamReader` on a byte that is invalid UTF-8?**
<details><summary>Answer</summary>

`Files` methods decode strictly and throw `MalformedInputException` (`Files.lines` wraps it in `UncheckedIOException`); `InputStreamReader`/`FileReader` replace it with U+FFFD.

</details>

**823. What happens if a `BufferedWriter` is never flushed or closed?**
<details><summary>Answer</summary>

The buffered data never reaches the file (0 bytes on disk in Day 50's program) and the handle leaks.

</details>

**824. Which `Files` methods return streams that must be closed?**
<details><summary>Answer</summary>

`Files.lines`, `Files.list`, `Files.walk`, `Files.find` (and `newDirectoryStream`): each holds an open handle.

</details>

**825. How do you read a 10 GB log?**
<details><summary>Answer</summary>

Stream it: `Files.newBufferedReader` + `readLine()` loop (or `Files.lines` in try-with-resources), keep aggregates only; never `readAllLines`.

</details>

**826. How do you get the last N lines of a huge file?**
<details><summary>Answer</summary>

`RandomAccessFile`/`FileChannel`: seek near the end and read blocks backwards until N newlines are found (Day 50 read 204 bytes of 40 MB).

</details>

**827. Why count log entries, not lines?**
<details><summary>Answer</summary>

Stack-trace lines belong to the entry above them; an entry starts with a timestamp. Counting lines inflates errors by the stack depth.

</details>

**828. What does `ByteBuffer.flip()` do?**
<details><summary>Answer</summary>

limit = position, position = 0: switches from filling to draining. `compact()` keeps unread bytes and switches back; `clear()` resets without erasing.

</details>

**829. How do you replace a file so readers never see it half-written?**
<details><summary>Answer</summary>

Write a temp file in the same folder, close it, then `Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING)`.

</details>

**830. What does `read(byte[] buf)` guarantee?**
<details><summary>Answer</summary>

Only that it reads at least 1 byte (or returns −1 at EOF); it may fill part of the array. Loop, or use `readNBytes`/`readFully`.

</details>

**831. Why is `ObjectInputStream` on untrusted data dangerous?**
<details><summary>Answer</summary>

Deserialization can instantiate attacker-chosen classes (gadget chains → remote code execution). Prefer JSON/protobuf or use `ObjectInputFilter`.

</details>

**832. How do you stop path traversal in a download endpoint?**
<details><summary>Answer</summary>

`base.resolve(name).normalize()`, then require `resolved.startsWith(base)` (Path's component-wise check, not String's).

</details>

**833. Why might a log tailer stop seeing new lines after midnight?**
<details><summary>Answer</summary>

The log was rotated (renamed); the tailer still reads the old file through its open handle. Detect rotation (size shrank or `fileKey()` changed) and re-open by name.

</details>


## Day 50 practice set  
> **In one line:** question-and-answer cards for "Day 50 practice set": say the answer out loud, then open it.
>
> **Picture:** practice with the pipes.

_Source: day-50-practice-problems.md_

**834. When does `BufferedInputStream.read(byte[])` bypass its buffer?**
<details><summary>Answer</summary>

When the buffer is empty and the request is at least the buffer size: it reads directly into your array (no extra copy).

</details>

**835. How does a lenient UTF-8 decoder handle `E2 82 41`?**
<details><summary>Answer</summary>

One U+FFFD for the maximal invalid subpart `E2 82`, then `A`: the byte that broke the sequence starts the next one.

</details>

**836. Why can size-only rotation detection lose data?**
<details><summary>Answer</summary>

If the new file grows past the old offset before the next poll, the size never looks smaller: the tailer skips the start of the new file and the old file's unread tail.

</details>

**837. Why is `"/srv/uploads2".startsWith("/srv/uploads")` a security bug?**
<details><summary>Answer</summary>

String prefix ≠ folder containment. `Path.startsWith` compares whole name components and rejects it.

</details>

**838. How do you split a big text file among threads without splitting lines?**
<details><summary>Answer</summary>

Split by byte ranges; each worker skips to the first line start in its range and finishes its last line past the range end, so every line is processed exactly once.

</details>

## Day 51: SOLID and design patterns  
> **In one line:** question-and-answer cards for "Day 51: SOLID and design patterns": say the answer out loud, then open it.
>
> **Picture:** building plans with standard shapes.

_Source: day-51-solid-design-patterns.md_

**839. SOLID in one breath?**
<details><summary>Answer</summary>

Single responsibility (one reason to change), open/closed (extend without editing), Liskov substitution (subtypes keep the base's promises), interface segregation (small client-specific interfaces), dependency inversion (depend on abstractions, inject details).

</details>

**840. What does the open/closed principle look like in Java code?**
<details><summary>Answer</summary>

A `switch` on a type code replaced by an interface plus a registry (`Map<String, Strategy>`): a new variant is a new entry or class, and existing code is untouched.

</details>

**841. Why does `Square extends Rectangle` break LSP?**
<details><summary>Answer</summary>

Callers of Rectangle expect `setW(5); setH(4)` to give area 20; a Square that keeps sides equal gives 16. The subclass broke a promise (postcondition) of the base.

</details>

**842. The LSP contract rules for an override?**
<details><summary>Answer</summary>

Require no more (preconditions equal or weaker), promise no less (postconditions equal or stronger), and throw no new exceptions (an `UnsupportedOperationException` override is the everyday violation).

</details>

**843. Five ways to write a singleton?**
<details><summary>Answer</summary>

Eager static final field; lazy `synchronized` getter; double-checked locking with a `volatile` field; the holder class (initialisation-on-demand); a one-constant `enum`.

</details>

**844. Why does double-checked locking need `volatile`?**
<details><summary>Answer</summary>

Without it the reference can be published before the constructor's writes are visible, so a thread that skips the lock can see a half-built object. `volatile` adds the happens-before edge.

</details>

**845. Why is the holder idiom lazy and thread-safe without locks?**
<details><summary>Answer</summary>

The nested `Holder` class is initialised only on first active use (the `get()` call), and the JVM runs class initialisation once, under its own lock.

</details>

**846. How can a singleton be broken, and the defences?**
<details><summary>Answer</summary>

Reflection (`setAccessible` + `newInstance`): guard in the constructor or use an enum. Serialization: `readResolve()` or an enum. Cloning: don't implement Cloneable. Several classloaders: each gets its own instance.

</details>

**847. What happens if you reflectively create an enum constant?**
<details><summary>Answer</summary>

`IllegalArgumentException: Cannot reflectively create enum objects`: the JVM refuses before any constructor runs (Day 51 program, part 2c).

</details>

**848. Why do two WARs on one WildFly see different "singleton" caches?**
<details><summary>Answer</summary>

A singleton is one per class per classloader. Each deployment loads the class in its own classloader, so each has its own static instance.

</details>

**849. Advantages of static factory methods over constructors?**
<details><summary>Answer</summary>

They have names (`ofSeconds`), can return a subtype, a cached instance (`Integer.valueOf` for −128..127) or an `Optional`, and needn't create a new object.

</details>

**850. When should you use a builder?**
<details><summary>Answer</summary>

Four or more parameters, several optional, or cross-field validation. It gives named, order-free construction and validates once in `build()`. Not for two or three required fields.

</details>

**851. Strategy vs State?**
<details><summary>Answer</summary>

Same shape. In Strategy the caller chooses the algorithm; in State the object switches its own behaviour as its internal state changes.

</details>

**852. What goes wrong when a listener unsubscribes during notification from an `ArrayList`?**
<details><summary>Answer</summary>

The fail-fast iterator throws ConcurrentModificationException on the next `next()`, or, if `cursor == size` after the removal, the loop ends quietly and skips the last listener. `CopyOnWriteArrayList` iterates a snapshot and is safe.

</details>

**853. Observer pitfalls besides concurrent modification?**
<details><summary>Answer</summary>

Leaks from forgotten listeners (Day 49), a slow or throwing listener blocking the rest, re-entrant events, and hidden control flow. Unsubscribe in close, isolate exceptions, go async for slow work.

</details>

**854. Decorator vs inheritance? Decorator vs Proxy?**
<details><summary>Answer</summary>

Decorators wrap at run time and combine freely (no class per combination). A proxy has the same shape but controls access (lazy loading, remote, security, transactions).

</details>

**855. Why does decorator order matter? Give an example.**
<details><summary>Answer</summary>

Each layer sees only what passes through it. `Logged(Cached(db))` logs every call (5 of 5); `Cached(Logged(db))` logs only cache misses (2 of 5).

</details>

**856. Why does `@Transactional` do nothing when a method calls another method of the same class?**
<details><summary>Answer</summary>

The call goes through `this`, not through Spring's proxy (decorator) around the bean, so no transaction advice runs.

</details>

**857. Name design patterns in the JDK.**
<details><summary>Answer</summary>

Singleton `Runtime`; factory `List.of`, `Calendar.getInstance`; builder `StringBuilder`, `HttpClient.newBuilder`; strategy `Comparator`; observer `PropertyChangeListener`, `Flow`; decorator `java.io` streams; template method `AbstractList`; adapter `InputStreamReader`; proxy `java.lang.reflect.Proxy`.

</details>

**858. What is LCOM4?**
<details><summary>Answer</summary>

A cohesion measure: the number of groups of methods connected by shared fields or calls. Above 1 means separate responsibilities in one class (an SRP smell).

</details>

**859. What is module instability I, and the stable-dependencies rule?**
<details><summary>Answer</summary>

I = Ce/(Ca+Ce) (outgoing over total couplings). Depend only on modules at least as stable as yourself (I(v) ≤ I(u)); stable modules should be abstract.

</details>

**860. When should you NOT use a pattern?**
<details><summary>Answer</summary>

When it doesn't remove a current pain: two stable branches, one implementation, two or three fields. Every pattern adds indirection; follow the rule of three and YAGNI.

</details>

## Day 52: Modern Java 17–21  
> **In one line:** question-and-answer cards for "Day 52: Modern Java 17–21": say the answer out loud, then open it.
>
> **Picture:** a new set of tools from the latest Java toolbox.

_Source: day-52-modern-java.md_

**861. Does `var` make Java dynamically typed?**
<details><summary>Answer</summary>

No. The compiler infers one fixed static type at compile time. Only for local variables with an initialiser (not fields, parameters, return types, `null` or a bare lambda).

</details>

**862. What does `var list = new ArrayList<>();` infer?**
<details><summary>Answer</summary>

`ArrayList<Object>`: the diamond has nothing to infer from. Always give the type argument with `var`.

</details>

**863. What type is `true ? 'a' : 0`? And `true ? 'a' : 70000`?**
<details><summary>Answer</summary>

`char` (an int constant that fits in char keeps the narrow type); `int` (70000 doesn't fit). JLS 15.25, checked with jshell.

</details>

**864. Switch expression vs statement?**
<details><summary>Answer</summary>

An expression yields a value, uses `->` (no fall-through) or `yield` in blocks, and must be exhaustive. Statements with `:` fall through without `break`.

</details>

**865. Why leave out `default` in a switch over an enum or sealed type?**
<details><summary>Answer</summary>

Then the compiler reports every switch that misses a new constant or subtype. At run time an unknown constant throws `MatchException` (Java 21).

</details>

**866. How does a text block decide its indentation?**
<details><summary>Answer</summary>

It removes the smallest indentation among non-blank lines and the closing `"""` line, strips trailing spaces (`\s` keeps one), normalises line endings to `\n`, then processes escapes. `\` at a line end joins lines.

</details>

**867. What is a sealed class, and what must its subclasses declare?**
<details><summary>Answer</summary>

A class or interface that `permits` a fixed list of subtypes. Each subtype is `final` (records already are), `sealed` (continues the closed list) or `non-sealed` (open again), in the same package or module.

</details>

**868. Where is a pattern binding like `s` in `o instanceof String s` in scope?**
<details><summary>Answer</summary>

Only where the match is certain: the true branch, the right side of `&&`, and after `if (!(o instanceof String s)) return;`. Not in `else` or after `||`.

</details>

**869. What does pattern matching for switch add in Java 21?**
<details><summary>Answer</summary>

Type and record patterns as labels, `when` guards, `case null`, dominance checks and exhaustiveness over sealed types. Compiled to `invokedynamic typeSwitch` + `tableswitch`.

</details>

**870. What is a dominated case label?**
<details><summary>Answer</summary>

One that can never match because an earlier one always matches first, e.g. `case CharSequence cs` before `case String s`, an unguarded case before a guarded one of the same type, or anything after `default`. It's a compile error.

</details>

**871. What happens to null in a pattern switch?**
<details><summary>Answer</summary>

Without `case null` it throws NPE. `case null, default ->` handles both. A guard that is the constant `true` counts as no guard.

</details>

**872. How do record patterns treat null components?**
<details><summary>Answer</summary>

A nested record pattern never matches null; a nested type pattern matches null only if it covers the component's declared type (or is `var`). `Line(Point(var x, var y), Point to)` matches a null `to` but not a null `from`.

</details>

**873. Are unnamed patterns `_` usable in Java 21?**
<details><summary>Answer</summary>

Only with `--enable-preview` (unnamed variables are a preview feature in 21, final in 22). Name unused components in Java 21 production code.

</details>

**874. What is a virtual thread?**
<details><summary>Answer</summary>

A `Thread` scheduled by the JVM on a few carrier threads (a ForkJoinPool, one per core). On blocking I/O it unmounts (its stack moves to the heap), so millions can exist. Always a daemon.

</details>

**875. Virtual vs platform threads in Day 52's measurement?**
<details><summary>Answer</summary>

10,000 virtual threads each sleeping 100 ms took about 150 ms; 200 platform threads needed about 1 s for just 2,000 such tasks.

</details>

**876. What is pinning, and the fix?**
<details><summary>Answer</summary>

In Java 21–23 a virtual thread blocking inside `synchronized` (or native code) keeps its carrier. 64 tasks × 100 ms took 800 ms on 8 carriers vs 100 ms with `ReentrantLock`. Detect with `-Djdk.tracePinnedThreads=short` (reason:MONITOR) or JFR; fixed in JDK 24.

</details>

**877. Should virtual threads be pooled? How do you limit load?**
<details><summary>Answer</summary>

No: one per task (`newVirtualThreadPerTaskExecutor`). Limit the scarce resource instead: a `Semaphore`, the connection pool size, a rate limiter.

</details>

**878. When do virtual threads NOT help?**
<details><summary>Answer</summary>

CPU-bound work (no waiting to hide), long loops that never block, and heavy ThreadLocal caches (one copy per thread × millions).

</details>

**879. `Stream.toList()` vs `Collectors.toList()` vs `List.of`?**
<details><summary>Answer</summary>

`toList()` is unmodifiable but allows nulls; `Collectors.toList()` is an ArrayList in practice; `List.of`/`List.copyOf` are immutable and reject nulls, even in `contains(null)`.

</details>

**880. `put` vs `putLast` on a LinkedHashMap with an existing key?**
<details><summary>Answer</summary>

`put` keeps the key's position; `putLast`/`putFirst` (Java 21) move it. On the `reversed()` view, `putFirst` = the map's `putLast`, and a plain `put` of a new key still appends at the map's end.

</details>

**881. How do records compare double components?**
<details><summary>Answer</summary>

Like `Double.compare` (by bits): `new R(NaN).equals(new R(NaN))` is true and `new R(0.0).equals(new R(-0.0))` is false, the opposite of `==`.

</details>

**882. What do helpful NPE messages show, and how to get variable names?**
<details><summary>Answer</summary>

The exact failing access, e.g. `Cannot invoke "Customer.name()" because the return value of "Order.customer()" is null`. Locals show as `<local4>` unless compiled with `-g`.

</details>

## Day 53: Unit testing with JUnit 5  
> **In one line:** question-and-answer cards for "Day 53: Unit testing with JUnit 5": say the answer out loud, then open it.
>
> **Picture:** a test kitchen tasting every dish before serving.

_Source: day-53-unit-testing-junit5.md_

**883. What does FIRST stand for in unit testing?**
<details><summary>Answer</summary>

Fast, Isolated (independent), Repeatable, Self-validating (asserts, no human check), Timely.

</details>

**884. What is Arrange–Act–Assert?**
<details><summary>Answer</summary>

Set up the objects and inputs, call the one behaviour under test, then check the result. One behaviour per test, with a name that says behaviour and condition.

</details>

**885. Why does JUnit 5 create a new instance of the test class for every test?**
<details><summary>Answer</summary>

So instance fields can't carry state between tests. Static fields still can, which is a classic source of order-dependent tests.

</details>

**886. `@BeforeEach` vs `@BeforeAll`?**
<details><summary>Answer</summary>

`@BeforeEach` runs before every test on the fresh instance; `@BeforeAll` runs once per class and must be static, unless the class uses `@TestInstance(PER_CLASS)`.

</details>

**887. If `@BeforeEach` throws, what happens to the test and to `@AfterEach`?**
<details><summary>Answer</summary>

The test is reported as failed and its body is not run; `@AfterEach` still runs, like a `finally` block.

</details>

**888. How do you test that a method throws?**
<details><summary>Answer</summary>

`var e = assertThrows(IllegalArgumentException.class, () -> parse("x"));` then check `e.getMessage()`. Name the most specific type: subclasses also pass.

</details>

**889. Why does `assertEquals(0.3, 0.1 + 0.2)` fail, and what's the fix?**
<details><summary>Answer</summary>

`0.1 + 0.2` is 0.30000000000000004. Use the delta overload: `assertEquals(0.3, 0.1 + 0.2, 1e-9)`.

</details>

**890. Stub vs mock vs fake vs spy?**
<details><summary>Answer</summary>

Stub: canned answers. Mock: also records calls so you can verify them. Fake: a working light implementation (in-memory repository). Spy: wraps a real object and records or overrides some calls.

</details>

**891. How do you make code that uses the current time testable?**
<details><summary>Answer</summary>

Inject a `java.time.Clock` and use `Clock.fixed(...)` (or `Clock.offset`) in tests; never call `now()` without a clock in logic you test.

</details>

**892. What does `@CsvSource` do with `apple, ` and with `apple, ''`?**
<details><summary>Answer</summary>

An empty unquoted value is `null`; `''` is the empty string. Unquoted whitespace is trimmed; quoted values keep commas and spaces.

</details>

**893. What is differential testing?**
<details><summary>Answer</summary>

Compare the real solution with a slow trusted brute force on many seeded random small inputs, smallest sizes first, and print the seed and the failing input.

</details>

**894. Why print the seed of a random test?**
<details><summary>Answer</summary>

`java.util.Random` is a fully specified 48-bit LCG: the same seed gives the same cases on every JVM, so a failure can be replayed exactly.

</details>

**895. Line coverage vs branch coverage vs mutation score?**
<details><summary>Answer</summary>

Lines executed; both outcomes of each condition; the share of deliberately planted bugs (mutants) that some test catches. Only the last measures whether tests check anything.

</details>

**896. What is an equivalent mutant?**
<details><summary>Answer</summary>

A change that doesn't alter behaviour, e.g. `(lo + hi) / 2` vs `>>> 1` with non-negative indices. No test can kill it; it's not a missing test.

</details>

**897. In section 13, how many lowerBound mutants did one typical test kill vs the boundary table?**
<details><summary>Answer</summary>

3 of 5 vs 4 of 5. The `hi = a.length - 1` mutant survives a typical test and dies on "x larger than every element"; the `/2` mutant is equivalent.

</details>

**898. What makes a test flaky, and how do you start fixing it?**
<details><summary>Answer</summary>

Shared static state and order, time, unseeded randomness, sleeps, races, external services. Reproduce it: run it alone, change the order, fix the seed, repeat it.

</details>

**899. What is a victim and a polluter?**
<details><summary>Answer</summary>

A victim passes alone but fails after another test; the polluter is the earlier test whose leftover state breaks it. Find it by running each earlier test paired with the victim.

</details>

**900. How do you test concurrent code without `Thread.sleep`?**
<details><summary>Answer</summary>

Start all threads together with a `CountDownLatch`, hammer the shared object, join, then assert invariants; repeat. Wait on latches or futures with timeouts.

</details>

**901. Which classes does Maven Surefire run by default?**
<details><summary>Answer</summary>

Names matching `Test*`, `*Test`, `*Tests` or `*TestCase`. A class named `OrderValidatorCheck` silently never runs.

</details>

**902. What do you need for JUnit 5 in Gradle?**
<details><summary>Answer</summary>

`testImplementation 'org.junit.jupiter:junit-jupiter:<version>'` plus `test { useJUnitPlatform() }`; without that line Gradle finds no JUnit 5 tests.

</details>

**903. Failure vs error in a Surefire report?**
<details><summary>Answer</summary>

A failure is a failed assertion; an error is an unexpected exception. Both fail the build; skipped tests don't.

</details>

**904. JUnit 4 → JUnit 5 annotation names?**
<details><summary>Answer</summary>

`@Before` → `@BeforeEach`, `@BeforeClass` → `@BeforeAll`, `@Test(expected = …)` → `assertThrows`, `@RunWith` → `@ExtendWith`, `org.junit` → `org.junit.jupiter.api`.

</details>

## Mock Interview 6 and quiz 4 Dec (e) (Java in production, Days 49 to 53)  
> **In one line:** question-and-answer cards for "Mock Interview 6 and quiz 4 Dec (e) (Java in production, Days 49 to 53)": say the answer out loud, then open it.
>
> **Picture:** a fifth practice exam on Java in production.

_Source: revision/mock-interview-6.md_

**905. A JVM with `-Xmx2g` in a 2 GiB container is killed with exit code 137 and no OutOfMemoryError. Why?**
<details><summary>Answer</summary>

137 = 128 + SIGKILL (9): the kernel's OOM killer. `-Xmx` limits only the heap; metaspace, thread stacks, code cache, GC structures and direct buffers come on top. Leave head-room (e.g. `-XX:MaxRAMPercentage=75`).

</details>

**906. How do you detect a leak from GC logs without being fooled by the saw-tooth?**
<details><summary>Answer</summary>

Watch the floor: the minimum heap-after-GC over the last w collections (a sliding-window minimum with a monotonic deque). A rising floor means live data keeps growing.

</details>

**907. Does a weak reference keep its target alive during a GC?**
<details><summary>Answer</summary>

No. Marking follows strong references only; a weakly reachable object is collected and `get()` returns null afterwards (a `WeakHashMap` drops the entry).

</details>

**908. How does a size-based rolling appender rotate?**
<details><summary>Answer</summary>

Before a write that wouldn't fit (and only if the current file isn't empty): delete `.K`, rename `.i` → `.i+1` from the top, `app.log` → `app.log.1`, start an empty `app.log`.

</details>

**909. Why must a Delete command store what it removed?**
<details><summary>Answer</summary>

Its undo has to restore exactly that text; recomputing it later is impossible because the document has changed.

</details>

**910. Why write a state machine as a switch expression over an enum without `default`?**
<details><summary>Answer</summary>

Adding a state then breaks compilation until its transitions are decided; a `default` would silently swallow the new state.

</details>

**911. In a simplifier over a sealed `Expr`, why simplify children before applying rules?**
<details><summary>Answer</summary>

So rules can cascade: `(* 1 x)` becomes `x` first, and then a parent rule can see `x`.

</details>

**912. What is the one certain sign that a test is flaky?**
<details><summary>Answer</summary>

Both a pass and a fail on the same commit: the code didn't change, the result did.

</details>

**913. How does a golden-file diff stay minimal?**
<details><summary>Answer</summary>

It keeps the longest common subsequence of lines unchanged and prints the rest as `-` and `+` lines, walking the LCS table with a fixed tie rule.

</details>

**914. What does `catch (Exception e)` do with a StackOverflowError?**
<details><summary>Answer</summary>

Nothing: it's an `Error`, not an `Exception`, so it isn't caught and the thread dies with the stack trace.

</details>

**915. How many bytes does a file hold if you `write("hello")` to a BufferedWriter and never close it?**
<details><summary>Answer</summary>

0. The text stays in the 8 KB buffer and the JVM doesn't flush writers at exit. Use try-with-resources.

</details>

**916. `class S { static S INSTANCE = new S(); static int count = 0; S() { count++; } }`: what is `S.count`?**
<details><summary>Answer</summary>

0. Static initialisers run in source order, so `count = 0` runs after the constructor set it to 1.

</details>

**917. What does `Map.of("fee", a, "fee", b)` do?**
<details><summary>Answer</summary>

Throws `IllegalArgumentException: duplicate key: fee` at run time (in a static initialiser: `ExceptionInInitializerError`).

</details>

**918. What do `o instanceof Box(String s)` and `o instanceof Box(var v)` give for `record Box(Object v)` holding null?**
<details><summary>Answer</summary>

false and true. A nested type pattern that doesn't cover the component type never matches null; `var` always matches.

</details>

**919. What's wrong with `abs(x) { if (x < 0) x = -x; return x; }` even at 100% line coverage?**
<details><summary>Answer</summary>

`abs(Integer.MIN_VALUE)` returns -2147483648 (overflow), and a single negative test gives only 50% branch coverage.

</details>

**920. After a JUnit 4 → 5 migration the report says `Tests run: 0`. Two likely causes?**
<details><summary>Answer</summary>

An old Surefire (before 2.22), JUnit 4 imports without the vintage engine, classes not named `*Test`, or only `junit-jupiter-api` without an engine.

</details>

**921. On JDK 21, `LocalDate.now(Clock.fixed(Instant.parse("2026-12-31T20:00:00Z"), ZoneId.of("Asia/Kolkata")))` gives?**
<details><summary>Answer</summary>

2027-01-01 (UTC is still 2026-12-31). The clock's zone decides the date: test around midnight and year end.

</details>

## Audit fixes (5 Dec 2026)
> **In one line:** cards for the facts that were corrected or sharpened in the 5 Dec 2026 audit, each checked on JDK 21 or in the official docs.
>
> **Picture:** a corrections slip stapled to the back of the textbook.

_Source: the 5 Dec 2026 audit of the java-dsa notes._

**922. How many entries does a HashMap bucket hold when it turns into a red-black tree, and what else must be true?**
<details><summary>Answer</summary>

It treeifies when the **9th** entry joins a bucket that already holds 8, and only if the table has at least 64 buckets; with a smaller table the map doubles instead (so with the default 16 buckets the first tree appears later, at entry 11 of that bucket, Day 44 trace 3).

</details>

**923. From which n does `int` arithmetic `n * (n + 1) / 2` overflow?**
<details><summary>Answer</summary>

From n = **46,341**: the product 46,341 × 46,342 passes 2³¹ − 1 before the division, so the result is negative (checked: −1,073,716,337). The sum itself would still fit until 65,535. Write `(long) n * (n + 1) / 2`.

</details>

**924. Bitmask DP over all subsets of n = 30 items with two `int` arrays: how much memory?**
<details><summary>Answer</summary>

About **8 GB**: 2³⁰ cells × 4 bytes = 4 GB per array, two arrays = 8 GB (Day 40). So n ≈ 20 to 25 is the practical limit.

</details>

**925. Since which JUnit version can `@CsvSource` take its rows as a text block (`textBlock = """..."""`)?**
<details><summary>Answer</summary>

Since **JUnit 5.8.1**. Inside a text block, a line whose very first character is `#` is a comment line (Day 53).

</details>

**926. How does `ArrayDeque` grow on JDK 21?**
<details><summary>Answer</summary>

Its array starts at 17 slots (16 + 1). While it is smaller than 64 it roughly doubles (old + old + 2: 17 → 36 → 74); from 64 on it grows by 50% (74 → 111 → 166). Checked with JDK 21 by reading the internal array size.

</details>

**927. Can `Arrays.sort(int[])` ever take O(n²) time on JDK 21?**
<details><summary>Answer</summary>

No. It is dual-pivot quicksort, and since JDK 14 it switches to **heapsort** when the recursion gets too deep, so the worst case is O(n log n) (Day 30).

</details>

**928. Where do the values of static fields live in HotSpot, and since when?**
<details><summary>Answer</summary>

On the heap, inside the class's `Class` object, since **Java 7** (not Java 8, as many blogs say). Java 8 only replaced PermGen with Metaspace for class metadata (Day 49).

</details>

**929. Does `x instanceof List<String>` compile?**
<details><summary>Answer</summary>

Not when `x` is an `Object` (the type argument is erased). Since **Java 16** it does compile when `x` is already a `Collection<String>`, because then the check is safe (checked on JDK 21).

</details>

**930. `treeSet.stream().sorted()` on a `TreeSet` with natural order: how many comparisons does `sorted()` make?**
<details><summary>Answer</summary>

**Zero.** The stream is already flagged SORTED in natural order, so `sorted()` is skipped (checked: 0 `compareTo` calls, against 49 for the same items from an `ArrayList`). With a custom comparator it sorts again.

</details>

**931. What happens when a `Collectors.toMap` value function returns `null`?**
<details><summary>Answer</summary>

`NullPointerException`, with or without a merge function (checked on JDK 21). Use `groupingBy`, filter nulls first, or collect into a `HashMap` yourself.

</details>

**932. How does `Math.multiplyExact(long, long)` detect overflow?**
<details><summary>Answer</summary>

It multiplies, and when either number is big it **divides back** to check the result, with a special case for `Long.MIN_VALUE × −1`; on overflow it throws `ArithmeticException`. The JIT usually replaces it with a CPU overflow flag check (Day 41).

</details>

**933. Does `Files.lines(p).parallel()` split the file for parallel work?**
<details><summary>Answer</summary>

Since JDK 9, yes for a normal file in UTF-8, US-ASCII or ISO-8859-1: it maps the file and splits at a line break. With other charsets it splits poorly (Day 50).

</details>

**934. On JDK 21, what does `System.console()` return when output is piped or the program runs in an IDE?**
<details><summary>Answer</summary>

`null` (checked with output redirected). From JDK 22 it may return a `Console` even then, so newer code checks `isTerminal()` (Day 50).

</details>

**935. A Gradle 9 project with `junit-jupiter` runs no tests. Which dependency is missing?**
<details><summary>Answer</summary>

`testRuntimeOnly 'org.junit.platform:junit-platform-launcher'`. Gradle's current docs list it next to `junit-jupiter` (Day 53).

</details>

**936. Which Java version does JUnit 6 need?**
<details><summary>Answer</summary>

**Java 17 or newer** to run the tests, though it can test code compiled for older Java. The Jupiter API and package names are unchanged (Day 53).

</details>

**937. In a `@CsvSource` text block, when is a line a comment?**
<details><summary>Answer</summary>

When `#` is its very **first** character. A `#` later in the line is ordinary data (Day 53 practice, Problem 6).

</details>

**938. What does `System.out.printf("%.2f", 1.005)` print, given that 1.005 is stored as 1.00499999…?**
<details><summary>Answer</summary>

`1.01`. The formatter rounds the shortest decimal form of the double (`1.005`, the same digits `Double.toString` gives) half up, not the long binary value (checked on JDK 21; `%.2f` of 0.125 prints 0.13).

</details>

**939. A file has a missing `;` on one line and a misspelled `Sytem.out` on another. Why does javac report them in two separate rounds?**
<details><summary>Answer</summary>

javac stops after **parsing** errors (like `';' expected`) and checks names only once the whole file parses. So the first round shows only the missing `;`; after you fix it, the second round shows `package Sytem does not exist` (checked on JDK 21, Day 1 practice, Problem 6).

</details>

## Sharpening pass (9 Dec 2026)
> **In one line:** cards from the 9 Dec sharpening of Day 9 (Strings) and the 9 Dec quiz, each checked on JDK 21.
>
> **Picture:** a fresh page clipped to the Strings chapter.

_Source: day-09-strings-in-depth.md section 15g and quiz-2026-12-09.md._

**940. What does `cs.toString()` give for a `char[] cs = {'h','i'}`, and how do you get `hi`?**
<details><summary>Answer</summary>

Something like `[C@1b6d3586` (arrays do not override `toString`). Use `String.valueOf(cs)` or `new String(cs)` (Day 9, 15g).

</details>

**941. Why is `"ERROR here".matches("ERROR")` false?**
<details><summary>Answer</summary>

`matches` must match the **whole** String. Use `contains("ERROR")`, `"ERROR.*"`, or `Matcher.find()` for a partial match (Day 9, 15g).

</details>

**942. What happens on `switch (s)` when `s` is null, and why?**
<details><summary>Answer</summary>

`NullPointerException`, because a String switch calls `s.hashCode()` first. Guard it, or use `case null` in Java 21 (Day 9, 15g).

</details>

**943. `final String fx = "a";` Is `(fx + "b") == "ab"` true? And with a non-final `x`?**
<details><summary>Answer</summary>

With `final`: **true** (compile-time constant, joined by the compiler and pooled). Non-final: **false** (joined at runtime, new object) (Day 9, 15g).

</details>

**944. What does `"abc".chars().sum()` print?**
<details><summary>Answer</summary>

`294`. `chars()` is an `IntStream` of ints (97 + 98 + 99). Cast with `(char)` to see letters (Day 9, 15g).

</details>

**945. How do you count ERROR lines in a 10-million-line log without running out of memory?**
<details><summary>Answer</summary>

Read line by line with a `BufferedReader` or `Files.lines` in try-with-resources (never `readAllLines`), check the level **column** rather than `contains("ERROR")`, and count in a `long`. Memory is O(one line) (Day 9, 15g scenario 11).

</details>

**946. Why is `line.matches(".*ERROR.*")` in a big loop a code-review problem?**
<details><summary>Answer</summary>

`String.matches` compiles a new regex every call. Use `contains`, a column check, or one precompiled `Pattern` (Day 9, 15g).

</details>

**947. A user types `28` then Enter; `nextInt()` then `nextLine()` gives an empty name. Why?**
<details><summary>Answer</summary>

`nextInt()` leaves the `\n` behind and `nextLine()` reads it. Add an extra `nextLine()` or read lines and `parseInt` (Day 4, quiz 9 Dec).

</details>
