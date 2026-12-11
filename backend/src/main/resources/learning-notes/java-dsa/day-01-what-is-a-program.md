# Day 1: What is a Program? (Java Basics)

> **Sharpened on 1 Dec 2026:** added a key-words glossary, a "story" of how Java runs, a line-by-line walk-through, escape characters, compile-time vs runtime errors, command-line arguments, notes on newer Java versions (Java 11 single-file run, Java 21/25 simpler `main`), more interview and scenario questions, and memory tricks. Nothing from the original was removed.

## 1. Simple explanation
> **In one line:** a program is a recipe of exact steps, and Java is the language we write that recipe in.
>
> **Picture:** a very obedient robot cook: it follows your recipe word for word, and it never guesses a missing step.

A **program** is a list of instructions for a computer, like a recipe for a cook. The computer follows the steps exactly, in order. **Java** is a programming language: the words and rules we use to write those instructions.

**Child-level picture:** imagine a robot that only understands one language and does *exactly* what you write, nothing more and nothing less. If you write "walk 3 steps, turn left", it does that. If you forget a step, it does not guess. A computer is that robot, and Java is one of the languages it can be taught.

## 1b. Key words (define every term)
> **In one line:** the words every later day uses, each in plain English.
>
> **Picture:** the labels on the buttons of a new washing machine: learn them once, and every wash after that is easy.

| Word | Plain meaning |
|------|---------------|
| **Code / source code** | The instructions you type, in a language humans can read (`Hello.java`) |
| **Statement** | One instruction, one sentence of the recipe. In Java most end with `;` |
| **Compiler** | A translator that turns your code into a form the machine side understands |
| **Bytecode** | The translated form (`.class` file). Not human-friendly, but not tied to one OS either |
| **JVM** | The "player" that runs bytecode, like a music player plays an MP3 |
| **Class** | A named container for code. Every Java program lives inside at least one class |
| **Method** | A named block of steps inside a class (like `main`). Called a "function" in other languages |
| **Syntax** | The grammar rules of the language (where `;` and `{ }` go) |
| **Bug** | A mistake in the program |
| **Output** | What the program shows or produces (text on screen, a file) |
| **Source file** | The `.java` text file you type (example: `Hello.java`) |
| **Exit code** | The number a program hands back to the operating system when it ends: 0 means OK, anything else means a failure (example: an uncaught exception ends `java` with exit code 1) |
| **Standard output / standard error** | Two separate text channels a program writes to: normal messages and error messages (example: `System.out` and `System.err`) |
| **Stack trace** | The list of method calls that were running when an error happened, newest first (example: `at Hello.main(Hello.java:5)`) |

### More words used in this note
Every other word that appears below, explained the first time you might need it.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **JDK** | Java Development Kit: the full toolbox for *making* Java programs (compiler, tools, plus everything needed to run them) | `javac` and `java` both come with the JDK |
| **JRE** | Java Runtime Environment: just enough to *run* Java programs, no compiler | a server that only runs a finished `.jar` |
| **JIT (Just-In-Time compiler)** | Part of the JVM that turns often-used bytecode into fast machine code while the program runs | a loop that runs a million times gets compiled to native code |
| **WORA** | "Write Once, Run Anywhere": one `.class` file runs on every operating system that has a JVM | the same `Hello.class` on Windows and Linux |
| **Entry point** | The first method the JVM calls when your program starts | `main` |
| **Argument / `args`** | Extra words typed after the class name when you start a program; Java gives them to `main` as a `String[]` | `java Greet Vignesh` makes `args[0]` = `"Vignesh"` |
| **Array** | A fixed-size row of boxes holding values of one type, numbered from 0 | `args[0]` is the first box |
| **Exception** | An error object thrown while the program runs; if nobody catches it, the program stops with a stack trace | `ArrayIndexOutOfBoundsException` |
| **`PrintStream`** | The Java class that knows how to turn values into text and write them out; `System.out` is one | `System.out.println(5)` |
| **Overload** | Several methods with the same name but different parameter types; the compiler picks one from the argument's type | `println(int)`, `println(String)`, `println(char[])` |
| **Format specifier** | A placeholder inside a `printf` pattern that says how to show one value | `%d` (whole number), `%s` (text), `%.2f` (2 decimals), `%n` (line end) |
| **Escape character** | A backslash pair inside text that stands for a special character | `\n` = new line, `\t` = tab, `\"` = a quote |
| **Unicode escape** | `\u` followed by 4 hex digits, for any character; the compiler replaces these *first*, even inside comments | `\u0041` is `A` |
| **Line separator** | The character(s) that end a line on this operating system: `\n` on Linux/Mac, `\r\n` on Windows | what `println` and `%n` add |
| **Class file version** | A number inside every `.class` file saying which Java made it; an older JVM refuses newer numbers | 65 = Java 21 |
| **Garbage collector (GC)** | The part of the JVM that frees memory used by objects nobody can reach any more | you never call `free` in Java |
| **Package** | A named folder of related classes; `java.lang` is imported automatically | `java.util.Scanner` lives in package `java.util` |
| **Javadoc** | A `/** ... */` comment that a tool turns into web-page documentation | the docs for `String` are Javadoc |

## 2. How Java runs (interview favourite)
> **In one line:** you write `.java`, `javac` translates it into bytecode (`.class`), and the JVM on each computer runs that bytecode.
>
> **Picture:** a letter translated once into sign language. Every country has its own interpreter (a JVM), so the same letter is understood everywhere.

1. You write source code in a file `Hello.java`.
2. The **compiler** (`javac`) turns it into **bytecode** (`Hello.class`).
3. The **JVM** (Java Virtual Machine) runs the bytecode on any operating system.

This is why Java is called **"Write Once, Run Anywhere" (WORA)**: the same `.class` file runs on Windows, Linux or Mac, as long as a JVM is installed.

**Story version:** you write a letter in English (`.java`). A translator (`javac`) rewrites it in a universal sign language (bytecode, `.class`). Every country has a local interpreter (the JVM for Windows, for Linux, for Mac) who understands that sign language. So one letter works everywhere, as long as there is an interpreter.

| Term | What it is | Contains |
|------|-----------|----------|
| **JVM** | Java Virtual Machine, runs bytecode | Class loader, bytecode verifier, interpreter, JIT compiler, garbage collector |
| **JRE** | Java Runtime Environment, needed to *run* Java | JVM + core libraries |
| **JDK** | Java Development Kit, needed to *write and build* Java | JRE + compiler (`javac`) + tools (`javadoc`, `jar`, debugger) |

Easy memory: **JDK ⊃ JRE ⊃ JVM**.

**JIT (Just-In-Time) compiler:** the JVM notices code that runs often ("hot" code) and compiles it into fast native machine code while the program runs.

**Extra detail for interviews:**
- **Class loader** loads `.class` files into memory when they are first needed.
- **Bytecode verifier** checks the bytecode is safe (no illegal memory access) before it runs.
- **Garbage collector (GC)** automatically frees memory of objects nobody uses any more, so you never call `free()` like in C.
- Since **Java 11**, Oracle and most vendors no longer ship a separate JRE download; you install a JDK (or build a trimmed runtime with `jlink`). The JRE *concept* is still asked in interviews.
- The **JVM is platform-dependent** (there is a different JVM for each OS), the **bytecode is platform-independent**. This pair is the real answer to "how is Java platform independent?"

**Dry run: what happens to `Hello.java`, step by step**

| Step | Command or actor | Input | Output | What can go wrong |
|---|---|---|---|---|
| 1 | You (an editor) | your typing | `Hello.java` | the file name differs from `public class Hello` |
| 2 | `javac Hello.java` | `Hello.java` | `Hello.class` (bytecode) | a compile-time error, so no `.class` is made |
| 3 | `java Hello` starts the JVM | the class name `Hello` | a running JVM | "Could not find or load main class": wrong folder, name or package |
| 4 | Class loader + verifier | `Hello.class` | the class in memory, checked as safe | `UnsupportedClassVersionError`: built by a newer JDK |
| 5 | JVM calls `main(args)` | the command-line words | your program runs | "Main method not found": wrong signature |
| 6 | Interpreter, then the JIT for hot code | bytecode | output on the screen | runtime exceptions (exit code 1) |
| 7 | `main` returns | | the JVM exits with code 0 | non-daemon threads still running keep the JVM alive |

## 3. Your first program
> **In one line:** one class with one `main` method that prints one line is the smallest complete Java program.
>
> **Picture:** the first sentence a child learns to write: tiny, but it has a capital letter, a full stop and the right order, like a real sentence.

```java
public class Hello {                          // a class named Hello; file must be Hello.java
    public static void main(String[] args) {  // entry point: the JVM starts here
        System.out.println("Hi, I am Vignesh!"); // print a line on the screen
    }
}
```
Compile and run:
```
javac Hello.java   // creates Hello.class (bytecode)
java Hello         // JVM runs it
```
Shortcut since **Java 11**: `java Hello.java` compiles in memory and runs a single-file program in one step (no `.class` file is left behind). Handy for quick experiments.

**Line-by-line walk-through:**
- `public class Hello {` opens a box named `Hello`. Everything between `{` and the matching `}` is inside it.
- `public static void main(String[] args) {` is the front door. The JVM always enters through this door.
- `System.out.println("Hi, I am Vignesh!");` asks Java's built-in screen printer to show the text. Text in double quotes is called a **String**.
- The two `}` close the method, then the class. Every `{` needs a partner `}`.

## 4. Every word of `public static void main(String[] args)`
> **In one line:** `public static void main(String[] args)` is the exact "front door" the JVM looks for when the program starts.
>
> **Picture:** a shop whose front door must have exactly this sign above it. Change one word, and the delivery driver (the JVM) cannot find the entrance.

| Word | Meaning |
|------|---------|
| `public` | Anyone can call it, so the JVM can reach it from outside the class |
| `static` | Belongs to the class itself, so the JVM can call it without creating an object |
| `void` | Returns nothing |
| `main` | The special name the JVM looks for |
| `String[] args` | Command-line arguments passed when running the program |

**Using `args`:** running `java Greet Vignesh Chennai` puts `"Vignesh"` in `args[0]` and `"Chennai"` in `args[1]`.
```java
public class Greet {  // the whole program: Greet
    public static void main(String[] args) {  // the program starts here
        System.out.println("Number of arguments: " + args.length); // how many words were passed
        if (args.length > 0) {                                    // only read args[0] if it exists
            System.out.println("Hello, " + args[0]);              // first argument
        }
    }
}
```
Valid alternative forms: `String args[]`, `String... args`, `final String[] args`, and the parameter name can be anything (`String[] a`). Order of `public static` can be swapped (`static public`).

**Newer Java (good to know, 2026 interviews):** Java 21 previewed, and **Java 25 (LTS, Sept 2025) made final**, "compact source files and instance main methods" (JEP 512). There you can write just `void main() { IO.println("Hi"); }` with no class line, no `public`, no `static`, no `args`. Most company code (and WildFly apps on Java 8/11/17) still uses the classic form, so learn the classic form first and mention the new one as a bonus.

## 5. Printing
> **In one line:** `println` prints and moves to a new line, `print` stays on the line, and `printf` fills a template.
>
> **Picture:** a typewriter: `print` types, `println` types and then pushes the carriage to the next line, and `printf` is a form you fill in.

```java
System.out.println("Hello");   // prints and moves to a new line
System.out.print("Hello ");    // prints, stays on the same line
System.out.printf("Age: %d%n", 25); // formatted printing
```
`System` is a class, `out` is a static `PrintStream` object inside it, `println` is a method on that object.

**Common `printf` format codes:** `%d` whole number, `%f` decimal (`%.2f` two decimals), `%s` text, `%c` one character, `%b` true/false, `%n` new line (works on every OS).

**Escape characters** (a backslash gives the next letter a special meaning):
```java
System.out.println("Line1\nLine2");     // \n  new line
System.out.println("Name:\tVignesh");   // \t  tab space
System.out.println("He said \"hi\"");   // \"  a double quote inside text
System.out.println("C:\\logs\\server"); // \\  a single backslash
System.err.println("Something failed"); // System.err: the error stream, often shown in red
```
`System.err` is a separate output stream for errors. On a server, standard output and error output can be redirected to different log files.

**Dry run: how Java reads `"Sum: " + 1 + 2`** (the `+` signs are worked out left to right)

| Step | Expression so far | Rule used | Value |
|---|---|---|---|
| 1 | `"Sum: " + 1` | String + number → join as text | `"Sum: 1"` |
| 2 | `"Sum: 1" + 2` | String + number → join as text | `"Sum: 12"` |
| fix | `"Sum: " + (1 + 2)` | the brackets are worked out first: 1 + 2 = 3 | `"Sum: 3"` |
| other order | `1 + 2 + " total"` | number + number first (3), then join | `"3 total"` |

## 6. Comments
> **In one line:** comments are notes for humans; the compiler throws them away.
>
> **Picture:** sticky notes on a recipe: the cook reads them, but they are not ingredients.

```java
// single-line comment
/* multi-line
   comment */  // the comment ends at */
/** Javadoc comment, used to generate documentation */
```
Comments are notes for humans. The compiler ignores them completely, so they never slow the program down.

## 7. Key features of Java
> **In one line:** Java is object-oriented, portable, safe, multithreaded and fast thanks to the JIT.
>
> **Picture:** a car sold with seat belts (safety), the same steering wheel in every country (portability) and a turbo that kicks in on the motorway (the JIT).

Object-oriented, platform independent (bytecode + JVM), robust (strong typing, exception handling, garbage collection), secure (no pointer arithmetic, bytecode verification), multithreaded, and high performance (JIT).

Memory trick: **"O P R S M H"** → "**O**ur **P**rogram **R**uns **S**afely on **M**any **H**osts".

## 7b. Compile-time errors vs runtime errors
> **In one line:** compile-time errors stop the translation; runtime errors happen while the program is running.
>
> **Picture:** a teacher catches a spelling mistake before you hand in the essay (compile time). The oven catching fire while you bake from a correct recipe is a runtime error.

| | Compile-time error | Runtime error (exception) |
|---|---|---|
| When | While `javac` translates | While the JVM is running the program |
| Example | Missing `;`, misspelled `Sytem` | Dividing by zero, reading `args[0]` when no argument was given |
| Result | No `.class` file is produced | Program crashes with a stack trace, unless the exception is handled |
| Analogy | Spelling mistake caught by a teacher before submitting | Recipe that reads fine but the oven catches fire while cooking |

Java's strong compiler catches many mistakes early, which is a big reason it is popular for large backend systems.

## 8. Common mistakes
> **In one line:** the bugs people really make with Java basics, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- File name differs from the public class name (`Hello.java` must hold `public class Hello`).
- Missing semicolon `;` at the end of a statement.
- Java is **case-sensitive**: `Main` and `main`, `System` and `system` are different.
- Writing `String args[]` is fine, but changing `main`'s signature (for example removing `static`) means the JVM can't start the program.
- Using single quotes for text: `'Hello'` is an error; single quotes are only for one character like `'A'`. Text needs double quotes.
- Mismatched braces `{ }`: every opening brace needs a closing one. Indent code so you can see the pairs.
- Running `java Hello.class` instead of `java Hello` (you give the class name, not the file name).

### Every-corner checklist (run through it before you say "done")
- **Empty input:** `args` is never `null` when the JVM starts your program, but it can be **empty** (length 0). Check `args.length` before you read `args[0]`.
- **`println(null)` does not compile:** the compiler cannot choose between `println(String)` and `println(char[])`. `String s = null; System.out.println(s);` compiles and prints `null`. `System.out.println((char[]) null)` throws a `NullPointerException`.
- **Wrong `printf` type:** `printf("%d", 2.5)` compiles but throws `IllegalFormatConversionException` at run time. A missing argument (`printf("%d %d", 1)`) throws `MissingFormatArgumentException`.
- **`\n` vs `%n`:** `\n` is always one line-feed character. `%n` (and `println`) use the operating system's line ending (`\r\n` on Windows). Prefer `%n` in `printf`.
- **Comments cannot nest:** `/* outer /* inner */ still here */` is a compile error, because the first `*/` ends the comment.
- **Unicode escapes in comments are not ignored:** `// \u000a System.out.println("hi");` actually runs, because the compiler turns `\u000a` into a real line break **before** it removes comments. It's a famous trick question.
- **Out and err are separate:** `System.out` and `System.err` are two streams, so their lines can appear out of order in a console or log. Don't rely on their relative order.
- **Exit codes:** returning normally from `main` gives exit code 0, an uncaught exception gives 1, and `System.exit(n)` gives n. `System.exit` also skips the rest of the program, including code after it in `main` (but shutdown hooks still run).
- **`main` can declare exceptions:** `public static void main(String[] args) throws Exception` is legal. An exception that escapes `main` prints a stack trace on `System.err`.
- **Two classes, one file:** only one can be `public`. `javac` still creates one `.class` file per class (and `Outer$Inner.class` for nested classes).

- **`"1" + 2 + 3` vs `1 + 2 + "3"`:** `+` works left to right. Once a `String` appears, everything after it is joined as text: `"1" + 2 + 3` is `"123"`, but `1 + 2 + "3"` is `"33"` (proved in section 9c, and 500 random chains in 9d).
- **`char + char` is a number:** `'a' + 'b' + "c"` is `"195c"` because two `char`s add as numbers (97 + 98) before any `String` appears. `"c" + 'a' + 'b'` is `"cab"`.
- **`%.2f` rounds the printed digits, not the hidden binary value:** `printf("%.2f", 1.005)` prints `1.01` even though the stored double is really 1.00499999..., because Java rounds the shortest decimal form half up (checked 500 times in 9d).
- **`%5d` is a minimum width, never a cut:** `printf("%3d", 12345)` prints all five digits.
- **`print` with no text:** `System.out.print()` does not compile (there is no empty `print`), but `System.out.println()` prints just a line break.
- **Printing an array:** `System.out.println(new int[]{1, 2})` prints something like `[I@1b6d3586` (type code and a hash), not the numbers. Use `java.util.Arrays.toString(arr)`.
- **A misspelled class gives a strange message:** `Sytem.out.println("x")` makes `javac` say `package Sytem does not exist`, because `Sytem.out` looks like "class `out` inside package `Sytem`" (real message in section 9c).
- **The file name rule only applies to public classes:** a file with `class A {}` (not public) can be called anything; a file with `public class B` must be `B.java`.
- **The classic launcher wants exactly `public static void main(String[])`:** `String... a` and `String args[]` are fine; an instance `main` or `int main` is not an entry point up to Java 21 (checked with reflection in section 9c; Java 25's JEP 512 relaxes this).

## 9. Interview questions with answers
> **In one line:** short questions an interviewer asks about Java basics, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Is Java platform independent?** Yes, compiled bytecode runs on any JVM. The JVM itself is platform-specific.
2. **Difference between JDK, JRE and JVM?** See the table above: JDK builds, JRE runs, JVM executes bytecode.
3. **Why is `main` static?** So the JVM can call it without creating an object of the class first.
4. **Can we overload `main`?** Yes, but the JVM only calls `public static void main(String[] args)`.
5. **What happens if `main` isn't `public`?** It compiles, but at runtime the JVM reports that the main method was not found. *(Update: true for the classic launcher up to Java 21 without preview features. From Java 25, the launcher also accepts non-public and instance `main` methods (JEP 512). In an interview, give the classic answer and mention this change.)*
6. **Is Java 100% object-oriented?** No, because it has primitive types such as `int` and `char` that aren't objects.
7. **What is bytecode?** An intermediate, platform-neutral instruction set in `.class` files that the JVM understands.
8. **What is the JIT compiler?** Part of the JVM that compiles frequently run bytecode into native code to improve performance.
9. **Can a file have more than one class?** Yes, but only one can be `public`, and the file must be named after it.
10. **Is Java compiled or interpreted?** Both. `javac` compiles source to bytecode; the JVM interprets bytecode and the JIT compiles hot parts to native code.
11. **What does `System.out.println` mean, word by word?** `System` is a final class in `java.lang`, `out` is a `public static final PrintStream` field of it, and `println` is a method of `PrintStream`.
12. **Can a Java file have no public class?** Yes. Then the file can have any name, and the compiler creates one `.class` file per class.
13. **What is the garbage collector?** A JVM component that automatically reclaims memory from objects that are no longer reachable.
14. **Which package is imported automatically?** `java.lang` (that is why `System` and `String` work without an `import`).
15. **What is the difference between `print` and `println`?** `println` adds a line break after the text; `print` does not.

16. **What does `"1" + 2 + 3` print, and what does `1 + 2 + "3"` print?** `123` and `33`. `+` is evaluated left to right; number + number adds, and anything + `String` joins as text.
17. **Why does `System.out.println(null)` not compile, while `String s = null; System.out.println(s);` prints `null`?** Plain `null` matches both `println(String)` and `println(char[])`, and neither is more specific, so the call is ambiguous. A typed `String` variable picks `println(String)`, which prints the word `null`.
18. **What is the difference between `\n` and `%n`?** `\n` is always one line-feed character. `%n` in `printf` (and `println`) uses the operating system's line separator, which is two characters (`\r\n`) on Windows.
19. **What happens with `printf("%d", 2.5)`?** It compiles but throws `IllegalFormatConversionException` at run time, because `%d` is only for whole numbers. Use `%f` or `%.1f`.
20. **Why does `// \u000a System.out.println("hi");` print `hi`?** The compiler replaces Unicode escapes before it looks for comments, so `\u000a` becomes a real line break and the `println` ends up on its own line, outside the comment.
21. **Which is the first step of running Java code: compiling or class loading?** Compiling (`javac` makes `.class` files). Then `java` starts a JVM, the class loader reads the `.class`, the verifier checks it, and only then `main` runs.
22. **What does `javac` produce for a file with three classes, one of them nested?** One `.class` per class, including `Outer$Inner.class` for the nested one.
23. **How do you check which Java version compiled a `.class` file?** `javap -v Hello.class` and read `major version` (65 = Java 21). The first bytes of the file are `CAFEBABE`, then minor and major version numbers.
24. **What does `--release 11` do on a Java 21 `javac`?** It compiles for Java 11: class version 55, and only Java 11's library is allowed, so the jar runs on a Java 11 JVM.
25. **Can a program run with no `main` method at all?** Not as a normal Java application started with `java ClassName` (up to Java 21). Servers like WildFly call your code through their own entry points (servlets, EJBs), and their own `main` lives in the server's jars.
26. **What is printed by `System.out.println('a' + 1)`?** `98`, because `char` + `int` is an `int`. `System.out.println((char) ('a' + 1))` prints `b`.
27. **Time and space of `System.out.println(s)` for a string of length n?** O(n) time to encode and copy the characters, plus the cost of the write itself (a system call when it flushes), and O(n) temporary space for the encoded bytes. That is why printing inside a big loop is slow.

## 9b. Scenario-based questions
> **In one line:** real work situations where Java basics decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **Your teammate says "it works on my machine but not on the server". Both have Java installed. What do you check first?**
   Check the Java version on both (`java -version`). Bytecode compiled with a newer JDK (for example Java 17) won't run on an older JVM (Java 8), and fails with `UnsupportedClassVersionError`.
2. **You run `java Hello` and get "Error: Could not find or load main class Hello". What went wrong?**
   Usually you're in the wrong folder, the class wasn't compiled (no `Hello.class`), the name's case differs (`hello` vs `Hello`), or the class sits in a package and needs its full name, like `java com.app.Hello`.
3. **A server only has the JRE installed, and you need to compile a quick fix on it. Can you?**
   No. The JRE can only run Java; compiling needs `javac`, which comes with the JDK. Compile elsewhere and copy the `.class` or `.jar`, or install the JDK.
4. **The app gets faster after running for a few minutes. Why?**
   The JIT compiler has turned frequently run ("hot") code into native machine code, so it executes faster than interpreted bytecode.
5. **You get "Error: Main method not found in class Hello". The method exists. What do you check?**
   Its exact signature: it must be `public static void main(String[] args)`. A missing `static`, a different return type, or a typo like `Main` causes this.
6. **The WildFly `server.log` shows `java.lang.UnsupportedClassVersionError: ... class file version 61.0, this version of the Java Runtime only recognizes class file versions up to 55.0` after a deployment. What does it mean and how do you fix it?**
   The `.war`/`.jar` was compiled for Java 17 (class version 61) but WildFly is running on Java 11 (55). Either run WildFly on Java 17+, or rebuild with `--release 11` (Maven: `<maven.compiler.release>11</maven.compiler.release>`). Version map to remember: 52 = Java 8, 55 = 11, 61 = 17, 65 = 21, 69 = 25.
7. **Your program prints messages, but in production nothing shows in the console and the ops team cannot find them. Why might that be?**
   On a server, `System.out` usually goes to a log file (for WildFly, console output is captured into `server.log`) or is discarded. Real backend code uses a logging framework (JBoss Logging, SLF4J/Logback, Log4j2) with levels like INFO, WARN, ERROR instead of `System.out.println`.
8. **An interviewer shows code that compiles fine but crashes with `ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0` on `args[0]`. Explain.**
   It is a runtime error: no command-line argument was passed, so `args` is an empty array. Check `args.length > 0` before reading it.
9. **A colleague's jar runs fine with `java -jar app.jar` on a laptop, but on the server it fails with `OutOfMemoryError: Java heap space` after loading a big report. Nothing else changed. What do you look at?**
   The JVM picks a default maximum heap from the machine's memory (about a quarter of RAM), and inside a container it uses the container's memory limit. The server or container probably has less memory than the laptop. Check with `java -XX:+PrintFlagsFinal -version | grep MaxHeapSize`, then set it explicitly (`-Xmx2g`) in the start script. If the report still needs more, stream it instead of loading it all at once.
10. **Your WildFly `server.log` shows a stack trace ending in `at com.example.Billing.main(Billing.java:42)`, but line 42 in your editor is a blank line. Why?**
   The running `.class` was compiled from a different version of the source than the one open in your editor. Line numbers in a stack trace come from the bytecode's line-number table, written at compile time. Rebuild and redeploy from the same commit, and check the deployed artifact's version (for example in `MANIFEST.MF`) before you debug.

11. **A report prints `Total: 1020` instead of `Total: 30` from `System.out.println("Total: " + a + b)` with `a = 10`, `b = 20`. Explain and fix.**
    The `String` comes first, so `a` and `b` are joined as text one after the other. Write `"Total: " + (a + b)`; the brackets make the addition happen first.
12. **An invoice prints `Amount: 1.01` for a value stored as `1.005`, but the finance team's calculation says 1.00. Who is right, and what should the code do?**
    Both are explaining real behaviour: the double 1.005 is really 1.00499999..., so exact rounding gives 1.00, while `printf("%.2f")` rounds the printed digits and shows 1.01. Money must not be stored in `double`: use `BigDecimal` (built from the string `"1.005"`) with an explicit rounding mode such as `RoundingMode.HALF_UP`.
13. **A colleague's log lines from `System.out` and `System.err` appear in the wrong order in the console. Is the program broken?**
    No. They are two separate streams with their own buffers, so the console can show them interleaved in any order. Use one logger (or one stream) when the order matters.
14. **A code review finds `// TODO \u000a deleteAllUsers();` in a file. Why is this dangerous?**
    The Unicode escape becomes a real line break before comments are removed, so `deleteAllUsers();` is real code that runs. Search the codebase for `\u000a` and `\u000d` in comments; some teams block them with a style checker.
15. **A deployment on the old Java 11 server fails with `UnsupportedClassVersionError ... class file version 65.0`. The developer built with JDK 21. What is the quickest correct fix without upgrading the server?**
    Rebuild with `javac --release 11` (Maven `<maven.compiler.release>11</maven.compiler.release>`). That makes version 55 class files and also stops the build if the code uses library methods newer than Java 11, which `-source/-target` alone would not catch.
16. **A batch job printing one line per record takes 40 minutes for 10 million records; without the prints it takes 2 minutes. What do you suggest?**
    Each `println` locks the stream and flushes, so 10 million small writes are slow. Print a progress line every 100,000 records, or collect output in a `StringBuilder` / `BufferedWriter` and write it in big pieces; in a server, use a logger at the right level.

## 9c. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small experiments that print what Java really does with printing, joining, errors, comments, arguments, main and class versions.
>
> **Picture:** a science lab: instead of believing the textbook, you do the experiment and look at the result yourself.

Eight small experiments that show, with real JDK 21 output, the things this note tells you. Guess each answer first (the table), then read the output below the program.

| Trace | Question to answer first | Answer |
|---|---|---|
| 1 | what does `println` show for `'A'`, `(int) 'A'`, a null `String`, and an `int[]`? | `A`, `65`, `null`, `[I@...` |
| 2 | `"1"+2+3`, `1+2+"3"`, `'a'+'b'+"c"`, `"c"+'a'+'b'`? | `123`, `33`, `195c`, `cab` |
| 3 | `printf("%d", 2.5)`? | throws `IllegalFormatConversionException` |
| 4 | what does `javac` say for six classic mistakes? | read the real messages |
| 5 | does code after `// \u000a` run? | yes |
| 6 | what happens to `args[0]` with no words typed? | `ArrayIndexOutOfBoundsException` |
| 7 | which `main` shapes are real entry points? | the three `public static void` ones |
| 8 | class version for `--release 8 / 11 / 17 / 21`? | 52, 55, 61, 65 |

The program writes small test classes into a scratch folder next to it, compiles them with the JDK's own compiler (`javax.tools`), and deletes the folder at the end.

```java
import java.io.*;                                              // ByteArrayOutputStream, PrintStream
import java.lang.reflect.*;                                    // Method, Modifier
import java.net.*;                                             // URLClassLoader
import java.nio.file.*;                                        // the scratch folder
import java.util.*;                                            // lists
import java.util.stream.*;                                     // Stream
import javax.tools.*;                                          // the compiler inside the JDK

public class Day1Trace {                                       // eight small runs that check Day 1's claims on JDK 21
    static Path dir;                                           // scratch folder made inside the current folder
    static String compile(String cls, String src, String... opts) throws IOException { // compile one file; return javac's first error, or "ok"
        Path f = dir.resolve(cls + ".java"); Files.writeString(f, src); JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); // write the source
        DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); StandardJavaFileManager fm = jc.getStandardFileManager(dc, null, null); // collect messages
        List<String> o = new ArrayList<>(List.of("-d", dir.toString(), "-proc:none", "-Xlint:none")); o.addAll(List.of(opts)); // options
        boolean ok = jc.getTask(new StringWriter(), fm, dc, o, null, fm.getJavaFileObjects(f)).call(); fm.close(); // compile
        if (ok) return "ok"; for (var d : dc.getDiagnostics()) if (d.getKind() == Diagnostic.Kind.ERROR) return d.getMessage(Locale.ROOT).split("\n")[0]; return "failed"; } // first error line
    static String runMain(String cls, String[] args) throws Exception { // run a compiled class's main and capture what it prints
        PrintStream old = System.out; ByteArrayOutputStream b = new ByteArrayOutputStream(); System.setOut(new PrintStream(b, true)); // swap standard output
        try (URLClassLoader cl = new URLClassLoader(new URL[]{dir.toUri().toURL()})) { cl.loadClass(cls).getMethod("main", String[].class).invoke(null, (Object) args); } // call main(args)
        catch (InvocationTargetException e) { System.out.print("threw " + e.getCause()); } // what main threw
        finally { System.setOut(old); } return b.toString().strip(); } // put standard output back
    static int major(String cls) throws IOException { byte[] c = Files.readAllBytes(dir.resolve(cls + ".class")); return ((c[6] & 0xff) << 8) | (c[7] & 0xff); } // bytes 6-7 of a class file

    public static void main(String[] args) throws Exception {  // runs the eight traces
        dir = Files.createTempDirectory(Path.of(""), "day1-trace-"); // scratch folder, deleted at the end
        try {                                                  // the scratch folder is removed in finally
            // trace 1: which println overload runs
            ByteArrayOutputStream b = new ByteArrayOutputStream(); PrintStream p = new PrintStream(b, true); // a PrintStream we can read back
            String nothing = null; p.println('A'); p.println((int) 'A'); p.println(new char[]{'h', 'i'}); p.println(nothing); // char, int, char[], null String
            System.out.println("1. " + b.toString().strip().replace(System.lineSeparator(), " | ") + " | int[] prints like " + new int[]{1}.toString().replaceAll("@.*", "@...")); // char[] prints its letters, int[] doesn't
            try { p.println((char[]) null); } catch (NullPointerException e) { System.out.println("   println((char[]) null): NullPointerException"); } // the char[] version can't print null

            // trace 2: + works left to right, and only joins text once a String is involved
            System.out.println("2. \"1\"+2+3=" + ("1" + 2 + 3) + "  1+2+\"3\"=" + (1 + 2 + "3") + "  'a'+'b'+\"c\"=" + ('a' + 'b' + "c") + "  \"c\"+'a'+'b'=" + ("c" + 'a' + 'b')); // 'a'+'b' is 97+98 = 195

            // trace 3: printf mistakes are found only at run time
            try { String.format("%d", 2.5); } catch (IllegalFormatConversionException e) { System.out.println("3. %d with 2.5: " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")"); } // wrong type
            try { String.format("%d %d", 1); } catch (MissingFormatArgumentException e) { System.out.println("   %d %d with one value: " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")"); } // missing value
            System.out.println("   [" + String.format(Locale.ROOT, "%5.2f|%-6s|%05d|%c|%b", 3.14159, "ab", 42, 'x', null) + "] \\n is 1 char, %n here is " + String.format("%n").length()); // widths, padding, null as %b

            // trace 4: real compile errors, word for word
            String[][] bad = {{"missing ;", "class A { void f() { int x = 1 } }"}, {"Sytem", "class A { void f() { Sytem.out.println(1); } }"}, // two classic typos
                {"println(null)", "class A { void f() { System.out.println(null); } }"}, {"nested comment", "class A { /* a /* b */ c */ }"}, // ambiguity and comments
                {"'Hello'", "class A { char c = 'Hello'; }"}, {"two public classes", "public class A { } public class B { }"}}; // quotes and file rules
            System.out.println("4. javac says:"); for (String[] t : bad) System.out.println("   " + t[0] + ": " + compile("A", t[1])); // first error each

            // trace 5: a Unicode escape inside a comment becomes real code
            compile("U", "public class U { public static void main(String[] a) { // \\u000a System.out.println(\"I ran from inside a comment\");\n } }"); // backslash-u-000a is turned into a line break before comments are removed
            System.out.println("5. " + runMain("U", new String[0])); // it prints

            // trace 6: args is never null, but it can be empty
            compile("Greet", "public class Greet { public static void main(String[] args) { System.out.print((args == null) + \" \" + args.length + \" \"); System.out.print(\"Hello, \" + args[0]); } }"); // reads args[0] without checking
            System.out.println("6. with \"Vignesh\": " + runMain("Greet", new String[]{"Vignesh"})); // normal
            System.out.println("   with no words: " + runMain("Greet", new String[0])); // empty array: crash

            // trace 7: which main methods the launcher can find (classic rules)
            String[] forms = {"public static void main(String[] a)", "public static void main(String... a)", "static public void main(String args[])", "public void main(String[] a)", "public static int main(String[] a)"}; // five forms
            System.out.println("7. classic launcher rule (public static void, one String[]):"); int k = 0; // check each form
            for (String f : forms) { String cls = "M" + k++; compile(cls, "public class " + cls + " { " + f + " { " + (f.contains("int") ? "return 0; " : "") + "} }"); // compile it
                try (URLClassLoader cl = new URLClassLoader(new URL[]{dir.toUri().toURL()})) { Method m = cl.loadClass(cls).getMethod("main", String[].class); int mod = m.getModifiers(); // find main(String[])
                    System.out.println("   " + f + " -> " + (Modifier.isPublic(mod) && Modifier.isStatic(mod) && m.getReturnType() == void.class ? "entry point" : "not an entry point")); } } // the check

            // trace 8: class-file version numbers
            String src = "public class V { }"; StringBuilder v = new StringBuilder(); for (String rel : new String[]{"8", "11", "17", "21"}) { compile("V", src, "--release", rel); v.append("Java ").append(rel).append(" = ").append(major("V")).append("  "); } // compile for each release
            System.out.println("8. class file versions: " + v.toString().trim()); // 52, 55, 61, 65
        } finally { try (Stream<Path> s = Files.walk(dir)) { s.sorted(Comparator.reverseOrder()).forEach(q -> q.toFile().delete()); } } // always clean up
        System.out.println("scratch folder removed: " + !Files.exists(dir)); // proof
    }
}
```
```text
1. A | 65 | hi | null | int[] prints like [I@...
   println((char[]) null): NullPointerException
2. "1"+2+3=123  1+2+"3"=33  'a'+'b'+"c"=195c  "c"+'a'+'b'=cab
3. %d with 2.5: IllegalFormatConversionException (d != java.lang.Double)
   %d %d with one value: MissingFormatArgumentException (Format specifier '%d')
   [ 3.14|ab    |00042|x|false] \n is 1 char, %n here is 1
4. javac says:
   missing ;: ';' expected
   Sytem: package Sytem does not exist
   println(null): reference to println is ambiguous
   nested comment: <identifier> expected
   'Hello': unclosed character literal
   two public classes: class B is public, should be declared in a file named B.java
5. I ran from inside a comment
6. with "Vignesh": false 1 Hello, Vignesh
   with no words: false 0 threw java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0
7. classic launcher rule (public static void, one String[]):
   public static void main(String[] a) -> entry point
   public static void main(String... a) -> entry point
   static public void main(String args[]) -> entry point
   public void main(String[] a) -> not an entry point
   public static int main(String[] a) -> not an entry point
8. class file versions: Java 8 = 52  Java 11 = 55  Java 17 = 61  Java 21 = 65
scratch folder removed: true
```
**What the output teaches:**
- `println` picks an overload by the argument's type: `char` prints a letter, `int` prints a number, and an array prints its type code and hash.
- `+` goes left to right, and the moment a `String` appears, the rest is joined as text.
- Wrong `printf` types are not caught by `javac`; they fail only when the line runs.
- A misspelled `System` gives `package Sytem does not exist`, not "cannot find symbol". Read the first error first; later ones are often caused by it.
- A Unicode escape inside a comment really is turned into a line break first.
- The class file version is the quickest way to tell which Java built a jar.

## 9d. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six printing helpers rewritten as short plain loops, each compared with the real Java built-in on 500 inputs.
>
> **Picture:** taking a toy car apart and building it again: if your copy drives exactly like the shop one, you understand how it works.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `Integer.toString(v)` (used by `println(int)`) | turns a number into its digits | take `% 10` repeatedly, collect digits backwards, add `-`, reverse | O(digits) | O(digits) |
| `+` on a `String` | joins text | left to right: add while both sides are numbers, join once a `String` appears | O(total length) | O(total length) |
| `%5s`, `%-5s`, `%05d` | pads to a minimum width | add spaces (or zeros after the sign) until the width is reached | O(width) | O(width) |
| `%.2f` | shows 2 decimals | `new BigDecimal(Double.toString(d)).setScale(2, HALF_UP)` | O(digits) | O(digits) |
| escape characters `\n \t \" \\` | stand for special characters | read a backslash, then turn the next letter into the real character | O(n) | O(n) |
| `println(Object o)` | prints any value and a line end | `String.valueOf(o) + System.lineSeparator()` | O(length) | O(length) |

Each simple version below is compared with the real built-in on 500 inputs (fixed random seed, so the output is the same every run). Check 2 really compiles 500 random `+` chains with `javac` and compares.

```java
import java.io.*;                                              // PrintStream, ByteArrayOutputStream
import java.math.*;                                            // BigDecimal for exact rounding
import java.nio.file.*;                                        // scratch folder for the generated class
import java.util.*;                                            // Random, lists
import java.util.stream.*;                                     // Stream
import javax.tools.*;                                          // the compiler, for check 2

public class Day1Builtins {                                    // six printing helpers rebuilt in plain code and compared 500 times each
    static Random rnd = new Random(101);                       // fixed seed
    static int ok;                                             // agreements for the current check

    static String myIntToString(int v) {                       // Integer.toString(int)
        if (v == 0) return "0"; StringBuilder b = new StringBuilder(); long x = v; boolean neg = x < 0; if (neg) x = -x; // long: -MIN_VALUE fits
        while (x > 0) { b.append((char) ('0' + x % 10)); x /= 10; } if (neg) b.append('-'); return b.reverse().toString(); } // digits come out backwards
    static String myPad(String s, int width, boolean left, char fill) { StringBuilder b = new StringBuilder(); for (int i = s.length(); i < width; i++) b.append(fill); return left ? s + b : b + s; } // %-Ns / %Ns / %0Nd
    static String myFixed2(double d) { return new BigDecimal(Double.toString(d)).setScale(2, RoundingMode.HALF_UP).toPlainString(); } // %.2f: Java rounds the SHORTEST decimal form (Double.toString) half up, not the exact binary value
    static String myEscapes(String s) { StringBuilder b = new StringBuilder(); for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c != '\\') { b.append(c); continue; } char d = s.charAt(++i); b.append(d == 'n' ? '\n' : d == 't' ? '\t' : d); } return b.toString(); } // \n \t \" \\
    static String myPrintln(Object o) { return String.valueOf(o) + System.lineSeparator(); } // println(Object) = valueOf + line end

    static void report(String name) { System.out.printf("%-52s %d/500%n", name, ok); ok = 0; } // one line per check

    public static void main(String[] args) throws Exception {  // the six checks
        for (int i = 0; i < 500; i++) { int v = i < 3 ? new int[]{0, Integer.MIN_VALUE, Integer.MAX_VALUE}[i] : rnd.nextInt(); if (myIntToString(v).equals(Integer.toString(v))) ok++; } report("Integer.toString (incl. MIN_VALUE)"); // what println(int) prints

        Path dir = Files.createTempDirectory(Path.of(""), "day1-builtins-"); // check 2 compiles 500 expressions once
        try {                                                  // the scratch folder is removed in finally
            String[] tok = {"1", "2", "\"a\"", "'b'", "3"}; String[][] ex = new String[500][]; StringBuilder src = new StringBuilder("public class E { public static String[] v() { return new String[] {\n"); // the generated class
            for (int i = 0; i < 500; i++) { ex[i] = new String[2 + rnd.nextInt(3)]; for (int j = 0; j < ex[i].length; j++) ex[i][j] = tok[rnd.nextInt(tok.length)]; src.append("\"\" + (").append(String.join(" + ", ex[i])).append("),\n"); } // a + chain each
            Files.writeString(dir.resolve("E.java"), src.append("}; } }\n").toString()); // write it
            if (ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", dir.toString(), dir.resolve("E.java").toString()) != 0) throw new IllegalStateException("compile failed"); // compile
            String[] real; try (var cl = new java.net.URLClassLoader(new java.net.URL[]{dir.toUri().toURL()})) { real = (String[]) cl.loadClass("E").getMethod("v").invoke(null); } // javac's answers
            for (int i = 0; i < 500; i++) { int type = 0; long num = 0; String text = ""; // type 1 = int, 2 = char not yet added, 3 = String
                for (String t : ex[i]) { boolean str = t.startsWith("\""), chr = t.startsWith("'"); String shown = str || chr ? t.substring(1, 2) : t; long val = chr ? t.charAt(1) : str ? 0 : Long.parseLong(t); // this token
                    if (type == 0) { type = str ? 3 : chr ? 2 : 1; num = val; text = shown; } // the first operand keeps its own type
                    else if (type == 3) text += shown;                 // after a String, everything joins as text (a char as its letter)
                    else if (str) { text = (type == 2 ? String.valueOf((char) num) : String.valueOf(num)) + shown; type = 3; } // number or char, then a String: join
                    else { num += val; type = 1; } }                   // char or int + char or int: arithmetic, the result is an int
                String mine = type == 3 ? text : type == 2 ? String.valueOf((char) num) : String.valueOf(num); if (mine.equals(real[i])) ok++; } // compare
        } finally { try (Stream<Path> s = Files.walk(dir)) { s.sorted(Comparator.reverseOrder()).forEach(q -> q.toFile().delete()); } } // clean up
        report("the + chain rule = javac's real result");       // left to right

        for (int i = 0; i < 500; i++) { String s = "ab".repeat(rnd.nextInt(3)) + (rnd.nextBoolean() ? "x" : ""); int w = rnd.nextInt(8); int n = rnd.nextInt(2000) - 1000; // text, width, number
            boolean same = myPad(s, w, false, ' ').equals(w == 0 ? s : String.format("%" + w + "s", s)) && myPad(s, w, true, ' ').equals(w == 0 ? s : String.format("%-" + w + "s", s)); // right and left alignment
            String z = n < 0 ? "-" + myPad(String.valueOf(-n), w - 1, false, '0') : myPad(String.valueOf(n), w, false, '0'); if (w > 0) same &= z.equals(String.format("%0" + w + "d", n)); // zero padding keeps the sign first
            if (same) ok++; } report("%Ns, %-Ns and %0Nd padding"); // count agreements

        for (int i = 0; i < 500; i++) { double d = rnd.nextInt(4) == 0 ? (rnd.nextInt(2000) + 0.5) / 100 : (rnd.nextDouble() - 0.5) * 1e4; String real = String.format(Locale.ROOT, "%.2f", d); String mine = myFixed2(d); if (mine.equals(real)) ok++; } report("%.2f rounding (shortest decimal, half up)"); // 1.005 prints 1.01 although it is really 1.00499...

        for (int i = 0; i < 500; i++) { StringBuilder s = new StringBuilder(); for (int j = rnd.nextInt(6); j > 0; j--) s.append(new String[]{"a", "\\n", "\\t", "\\\"", "\\\\", " "}[rnd.nextInt(6)]); if (myEscapes(s.toString()).equals(s.toString().translateEscapes())) ok++; } report("escape characters = String.translateEscapes"); // the real translator

        for (int i = 0; i < 500; i++) { Object o = switch (rnd.nextInt(5)) { case 0 -> null; case 1 -> rnd.nextInt(); case 2 -> "t" + rnd.nextInt(9); case 3 -> (char) ('A' + rnd.nextInt(26)); default -> new int[]{1}; }; // random objects
            ByteArrayOutputStream b = new ByteArrayOutputStream(); PrintStream p = new PrintStream(b, true); p.println(o); if (myPrintln(o).equals(b.toString())) ok++; } report("println(Object) = String.valueOf + line separator"); // the real PrintStream
    }
}
```
```text
Integer.toString (incl. MIN_VALUE)                   500/500
the + chain rule = javac's real result               500/500
%Ns, %-Ns and %0Nd padding                           500/500
%.2f rounding (shortest decimal, half up)            500/500
escape characters = String.translateEscapes          500/500
println(Object) = String.valueOf + line separator    500/500
```
**What the output teaches:**
- Printing a number is a short digit loop; `Integer.MIN_VALUE` needs a `long` because `-(-2147483648)` does not fit in an `int`.
- The `+` rule fits in a few lines: a `char` stays a letter only if a `String` is joined to it before any arithmetic.
- `%.2f` rounds what `Double.toString` would print, half up. That is why `1.005` shows as `1.01` here, while exact rounding of the stored binary value would give `1.00`.
- `println(x)` is really `print(String.valueOf(x))` plus the system line separator, so `null` prints as the word `null`.

## 10. Practice
> **In one line:** problems to solve on your own so that Java basics becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Run the program at https://onecompiler.com/java.
2. Print your name and favourite food on two separate lines.
3. Print them on the same line using `print`, then try `printf`.
4. Print a small box using escape characters, for example a tab-separated table of three server names and their status.
5. Deliberately remove a `;` and read the compiler error. Then fix it. Do the same with a missing `}`. Learning to read errors is half of programming.
6. Write `Greet.java` that prints `Hello, <name>` using `args[0]`, and prints `Hello, stranger` when no argument is given.

## 11. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Program = step-by-step instructions; Java = the language.
- `.java` → `javac` → `.class` bytecode → JVM runs it → WORA.
- JDK ⊃ JRE ⊃ JVM.
- `main` is the entry point: `public static void main(String[] args)`.
- Java is case-sensitive, and statements end with `;`.
- Bytecode is platform-independent; the JVM is platform-dependent.
- Compile-time errors stop `.class` creation; runtime errors crash a running program.
- `java.lang` is auto-imported; `System.out` = standard output, `System.err` = error output.
- Class file versions: 52 = Java 8, 55 = 11, 61 = 17, 65 = 21.

## How it works inside: System.out.println
> **In one line:** `System.out` is a `PrintStream` object, and `println` locks it, writes the text and a line separator, then flushes.
>
> **Picture:** a post-office counter with one clerk: people queue (the lock), the letter goes into a bag (the buffer), and the bag is sent (the flush).

- `System`: final class in java.lang (auto-imported).
- `out`: `public static final PrintStream`, wired to standard output by the JVM at startup.
- `println(String x)` (simplified):
```java
public void println(String x) {
    synchronized (this) {   // lock so lines from two threads don't mix
        print(x);           // write characters
        newLine();          // \n on Linux, \r\n on Windows
    }
}
public void print(String s) {
    if (s == null) s = "null"; // prints "null" instead of crashing
    write(s);                  // chars -> bytes (UTF-8) -> buffer -> OS console
}
```
- Complexity: O(n) for a string of length n.
- Interview: println in a huge loop is slow (lock + flush on each call) -> use StringBuilder and print once.
- `println(null)` doesn't compile (ambiguous between String and char[]); a null String variable prints "null".
- `printf` uses `Formatter` to parse the format string, so it's slower than println.
- How main is called: java launcher -> JVM starts -> class loader loads Hello.class -> JVM calls static main(String[]) without creating an object.

### Run it yourself: `Day1Inside.java`
A toy `println` you can run. It shows the lock, the `null` rule, the char-vs-int overloads, and the left-to-right `+` rule, and checks that its text is identical to what the real `PrintStream` writes.

**New words:** a **buffer** is a waiting area where text collects before it's sent out in one go, like a bucket you fill before carrying it. To **flush** is to empty that bucket to the screen now. **`synchronized`** puts a lock on the method so only one thread prints at a time, which keeps two threads' lines from getting mixed together.
```java
import java.io.ByteArrayOutputStream;                       // a byte bucket we can read back
import java.io.PrintStream;                                 // the class behind System.out
import java.nio.charset.StandardCharsets;                   // UTF-8 encoding

public class Day1Inside {                                   // a toy println, compared with the real one
    static final StringBuilder buffer = new StringBuilder(); // our "buffer": text waiting to be written

    static synchronized void myPrint(String s) {            // synchronized = one thread at a time (the lock)
        if (s == null) s = "null";                          // a null String prints the word null
        buffer.append(s);                                   // add the characters to the waiting area
    }

    static synchronized void myPrintln(String s) {          // print, then end the line
        myPrint(s);                                         // the text
        buffer.append(System.lineSeparator());              // "\n" on Linux, "\r\n" on Windows
    }

    static void myPrintln(Object o) {                       // the Object version
        myPrintln(String.valueOf(o));                       // valueOf turns null into "null", else calls toString()
    }

    public static void main(String[] args) {
        String nothing = null;                              // a String variable holding no object
        Object point = new int[]{1, 2};                     // an array has no nice toString

        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); // catch what the REAL println writes
        PrintStream real = new PrintStream(bytes, true, StandardCharsets.UTF_8); // same class as System.out
        real.println("Hello");                              // a normal line
        real.println(nothing);                              // null String: prints null
        real.println(42);                                   // int overload
        real.println('A');                                  // char overload prints the letter, not 65
        real.println((int) 'A');                            // cast to int prints 65
        real.println("1" + 2 + 3);                          // left to right: "12" then "123"
        real.println(1 + 2 + "3");                          // 1 + 2 = 3 first, then "33"

        myPrintln("Hello");                                 // same calls on our toy version
        myPrintln(nothing);
        myPrintln(String.valueOf(42));
        myPrintln(String.valueOf('A'));
        myPrintln(String.valueOf((int) 'A'));
        myPrintln("1" + 2 + 3);
        myPrintln(1 + 2 + "3");

        String realText = bytes.toString(StandardCharsets.UTF_8); // what the real one produced
        System.out.print(realText);                         // show it
        System.out.println("toy matches real: " + realText.equals(buffer.toString())); // expect true
        System.out.println("array toString: " + point.toString().startsWith("[I@")); // [I@1b6d3586 style: type + hash

        int n = 20_000;                                     // lines to print in the speed test
        PrintStream sink = new PrintStream(new ByteArrayOutputStream(), true); // autoflush = flush on every println
        long t0 = System.nanoTime();                        // start the clock
        for (int i = 0; i < n; i++) sink.println(i);        // one lock + one flush per line
        long t1 = System.nanoTime();                        // middle
        StringBuilder sb = new StringBuilder();             // build everything first
        for (int i = 0; i < n; i++) sb.append(i).append('\n'); // no lock, no flush
        sink.print(sb);                                     // one write at the end
        long t2 = System.nanoTime();                        // end
        System.out.println("println each line slower than one big print: " + ((t1 - t0) > (t2 - t1))); // usually true
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
Hello
null
42
A
65
123
33
toy matches real: true
array toString: true
println each line slower than one big print: true
```
**What the output teaches:**
- `println('A')` prints `A` (the char version), while `println((int) 'A')` prints `65`.
- `"1" + 2 + 3` is `123`, but `1 + 2 + "3"` is `33`. `+` works left to right, and it only becomes "join text" once a String is involved.
- Printing an array object gives `[I@...` (the type code `[I` means "int array", then a hash), not its contents. Use `Arrays.toString` (Day 8).
- Printing line by line with autoflush is slower than building one big string and printing it once. Exact timings vary from run to run, so the program prints only the true/false comparison.

---

**Next:** [Day 2, variables and data types](day-02-variables-and-data-types.md): the labeled boxes that hold values.
