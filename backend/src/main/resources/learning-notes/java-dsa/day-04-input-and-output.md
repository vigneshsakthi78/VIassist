# Day 4: Input and Output (Scanner, BufferedReader, printf)

## 1. Simple explanation
> **In one line:** input is data coming into the program (the keyboard, a file), and output is data going out (the screen, a file).
>
> **Picture:** a shop counter: customers hand things in through one window (input), and the shop passes receipts out through another (output).

So far our programs only *talked* (output). Today they learn to *listen* (input). **Input** is data going into the program (what you type, a file, a network message). **Output** is data coming out (text on screen, a file, a log line).

**Child-level picture:** a vending machine. You press buttons and put in coins (input), the machine thinks, and a snack drops out (output). `Scanner` is the machine's button panel: it reads what you type on the keyboard.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Stream** | A flow of data, like water through a pipe, one piece after another |
| **`System.in`** | The standard input stream: the keyboard by default |
| **`System.out`** | The standard output stream: the screen/console |
| **`System.err`** | The standard error stream, for error messages |
| **`Scanner`** | A class in `java.util` that reads input and splits it into pieces (tokens) |
| **Token** | One "word" of input, separated by whitespace (spaces, tabs, new lines) |
| **Delimiter** | The separator between tokens (whitespace by default) |
| **Buffer** | A temporary waiting area where input sits until the program reads it |
| **`import`** | A line telling the compiler where to find a class from another package |
| **EOF** | End Of File: no more input left |
| **Whitespace** | Any "blank" character: space, tab, new line (example: `" \t\n"`) |
| **Line ending** | The invisible character(s) that end a line: `\n` on Linux, `\r\n` on Windows (example: a Windows file line is `abc\r\n`) |
| **Encoding** | The rule that turns characters into bytes (UTF-8 is the usual one) (example: `é` is 2 bytes in UTF-8) |
| **Locale** | The country and language settings that change how numbers are written (example: 3,5 is three and a half in Germany) |

### More words used in this note
Every other word that appears below, explained the first time you might need it.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Standard input (stdin)** | The input a program gets when it starts: the keyboard, a pasted box on a contest site, or a file redirected with `<` | `java Main < input.txt` |
| **Token** (again) | One piece of input between blanks; `nextInt()` reads one token | `5 7` has two tokens |
| **`InputMismatchException`** | Thrown when the next token is not the type you asked for | `nextInt()` on `abc` |
| **`NoSuchElementException`** | Thrown when there is no input left at all | `nextInt()` after the last number |
| **Checked exception** | An exception the compiler forces you to catch or declare with `throws` | `IOException` from `readLine()` |
| **`BufferedReader`** | A reader that pulls in a big chunk (8192 characters) at a time and hands out lines | `br.readLine()` |
| **`StringTokenizer`** | An old, fast class that splits a line into words on blanks | `st.nextToken()` |
| **Regular expression (regex)** | A tiny pattern language for matching text; `split` and `Scanner` use it | `"\\s+"` = one or more blanks |
| **Try-with-resources** | `try (X x = ...) { }`: Java calls `x.close()` at the end, even after an error | `try (BufferedReader br = ...)` |
| **Flush** | Push text waiting in a buffer out to the screen or file now | `out.flush()` |
| **Format specifier** | A `%` code in `printf` saying how to show a value | `%5d`, `%-10s`, `%,d`, `%.2f` |
| **Redirect** | Sending a program's output to a file instead of the screen | `java Main > out.txt` |

## 3. Your first Scanner program
> **In one line:** create one `Scanner` on `System.in`, then call `nextInt()`, `nextLine()` and so on to read pieces of input.
>
> **Picture:** a waiter who takes your order one item at a time.

```java
import java.util.Scanner;                     // not run on this page (it needs typed input, checked separately with sample input); Scanner lives in java.util, so import it

public class AddTwo {  // the program: add two typed numbers
    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner(System.in);  // create a Scanner that reads the keyboard
        System.out.print("First number: ");   // ask (print keeps the cursor on the same line)
        int a = sc.nextInt();                 // wait for the user to type a whole number
        System.out.print("Second number: ");  // ask for the second number
        int b = sc.nextInt();                 // read the second number
        System.out.println("Sum = " + (a + b)); // brackets so it adds, not joins
        sc.close();                           // done reading: close the Scanner
    }
}
```
Typing `5` then `7` prints `Sum = 12`.

## 4. Scanner methods you must know
> **In one line:** `next()` reads one word, `nextInt()` one number, `nextLine()` the rest of the line, and `hasNextX()` peeks without reading.
>
> **Picture:** a ticket roll: `next()` tears off one ticket, and `hasNext()` just looks to see whether one is left.

| Method | Reads | Example input → value |
|--------|-------|-----------------------|
| `nextInt()` | next token as `int` | `42` → 42 |
| `nextLong()` | next token as `long` | |
| `nextDouble()` | next token as `double` | `3.5` → 3.5 |
| `nextBoolean()` | `true`/`false` | |
| `next()` | next token (one word) as `String` | `Vignesh Sakthi` → `"Vignesh"` |
| `nextLine()` | the rest of the current line, including spaces | `Vignesh Sakthi` → `"Vignesh Sakthi"` |
| `next().charAt(0)` | one character (there is no `nextChar()`) | `y` → 'y' |
| `hasNextInt()` / `hasNext()` / `hasNextLine()` | `true` if such input is waiting | used for validation and loops |

## 5. The famous `nextInt()` + `nextLine()` trap
> **In one line:** `nextInt()` leaves the Enter key (`\n`) behind, so the next `nextLine()` reads an empty line.
>
> **Picture:** taking a sandwich out of its box and leaving the napkin behind: the next person who reaches into the box gets only the napkin.

`nextInt()` reads the number but **leaves the Enter key (`\n`) in the buffer**. The next `nextLine()` sees that leftover Enter and returns an empty string immediately.

**Picture:** you take a sweet from a box, but leave the wrapper behind. The next person reaching in grabs the empty wrapper.

```java
import java.util.Scanner;  // not run on this page (it needs typed input, checked separately with sample input); Scanner lives in java.util

public class TrapDemo {  // the program: shows the nextInt + nextLine trap
    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner(System.in);  // a reader connected to the typed input
        int age = sc.nextInt();        // user types "5" + Enter; Enter stays in the buffer
        int id = sc.nextInt();         // reads "7" (nextInt skips leading whitespace, so it's fine)
        sc.nextLine();                 // FIX: swallow the leftover Enter
        String name = sc.nextLine();   // now really reads the next line: "Vignesh"
        System.out.println(age + " " + id + " " + name);  // prints 5 7 Vignesh for the input 5 7, then Vignesh
    }
}
```
Other fix: read every line with `nextLine()` and convert: `int age = Integer.parseInt(sc.nextLine().trim());`.

**Dry run: the input `25⏎Vignesh⏎` (⏎ is the Enter key, `\n`)**

| Step | Call | Reads | Waiting in the buffer afterwards | Variable gets |
|---|---|---|---|---|
| 0 | (start) | | `25⏎Vignesh⏎` | |
| 1 | `nextInt()` | `25` | `⏎Vignesh⏎` | `age = 25` |
| 2 | `nextLine()` | up to the first `⏎` | `Vignesh⏎` | `name = ""` (the trap!) |
| fix | one extra `nextLine()` after step 1 | the leftover `⏎` | `Vignesh⏎` | then `name = "Vignesh"` |

## 6. Validating input (never trust the user)
> **In one line:** check that the input is the right type and in range before you use it, and skip the bad token.
>
> **Picture:** a security guard who checks every ID card at the door instead of trusting everyone.

```java
import java.util.Scanner;  // not run on this page (it needs typed input, checked separately with sample input); Scanner lives in java.util

public class SafeRead {  // the program: keeps asking until a number arrives
    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner(System.in);  // a reader connected to the typed input
        System.out.print("Enter a number: ");  // ask once
        while (!sc.hasNextInt()) {             // is the next token a valid int?
            String bad = sc.next();            // no: take the bad token out of the buffer
            System.out.print(bad + " is not a number, try again: ");  // complain and ask again
        }
        int n = sc.nextInt();                  // safe now
        System.out.println("You typed " + n);  // the first valid number
    }
}
```
Without the check, typing `abc` throws `InputMismatchException`. If input ends (EOF) before a token arrives, `nextInt()` throws `NoSuchElementException`.

## 7. Reading many values (common in coding tests)
> **In one line:** read a count first and loop, or loop until the input runs out (EOF).
>
> **Picture:** unloading a lorry: either the delivery note says "10 boxes", or you keep unloading until the lorry is empty.

```java
import java.util.Scanner;  // Scanner lives in java.util

public class ReadArray {  // the program: read a count, then that many numbers
    public static void main(String[] args) {  // the program starts here
        Scanner sc = new Scanner("4\n10 20 30 40");   // Scanner can read from a String too (handy for testing)
        int n = sc.nextInt();                         // first: how many numbers
        int[] nums = new int[n];                      // make room for n numbers
        int sum = 0;  // the running total
        for (int i = 0; i < n; i++) {                 // read them one by one
            nums[i] = sc.nextInt();  // read the next number into its slot
            sum += nums[i];  // add it to the total
        }
        System.out.println("Sum = " + sum);           // Sum = 100
        Scanner lines = new Scanner("line one\nline two");  // a Scanner over a two-line String
        while (lines.hasNextLine()) {                 // read until there is no more input (EOF)
            System.out.println("> " + lines.nextLine());  // prints > line one, then > line two
        }
    }
}
```

## 8. BufferedReader: the faster way
> **In one line:** `BufferedReader.readLine()` plus `StringTokenizer` reads big inputs 5 to 10 times faster than `Scanner`.
>
> **Picture:** carrying water with a big bucket instead of a teaspoon: fewer trips to the tap.

`Scanner` is easy but slow on huge input (it uses regular expressions to parse). For large input (competitive programming, big log files), use `BufferedReader`, which reads big chunks into memory at once.

```java
import java.io.BufferedReader;  // reads big chunks of text
import java.io.IOException;  // the checked exception readLine may throw
import java.io.InputStreamReader;  // turns the byte stream System.in into characters
import java.io.StringReader;  // reads from a String (for this demo)
import java.util.StringTokenizer;  // splits a line into words

public class FastRead {  // the program: fast reading
    public static void main(String[] args) throws IOException {  // readLine may throw IOException
        // in real use: new BufferedReader(new InputStreamReader(System.in))
        BufferedReader br = new BufferedReader(new StringReader("3\n5 8 13"));  // pretend input: a count line, then the numbers
        int n = Integer.parseInt(br.readLine().trim());          // readLine always returns a String (or null at EOF)
        StringTokenizer st = new StringTokenizer(br.readLine()); // split the line into tokens
        long sum = 0;  // long, so a big total cannot overflow
        for (int i = 0; i < n; i++) {  // one round per number
            sum += Integer.parseInt(st.nextToken());             // convert each token
        }
        System.out.println(sum);                                 // 26
        BufferedReader keyboard = new BufferedReader(new InputStreamReader(System.in)); // wraps System.in
        System.out.println("first stdin line: " + keyboard.readLine());  // prints null when nothing is typed (EOF)
    }
}
```
| | `Scanner` | `BufferedReader` |
|---|---|---|
| Speed | slower (regex parsing) | much faster (buffer of 8 KB chars by default) |
| Parsing | built-in `nextInt()` etc. | reads only Strings; you parse |
| Exceptions | unchecked (`InputMismatchException`) | `readLine()` throws checked `IOException` |
| Thread-safe | no | yes (methods are synchronized) |
| Use | small input, learning, simple tools | big input, files, coding contests |

**Dry run: reading `3⏎10 20 30⏎` with `readLine` + `StringTokenizer`**

| Step | Code | Value |
|---|---|---|
| 1 | `int n = Integer.parseInt(br.readLine().trim())` | `"3"` → 3 |
| 2 | `st = new StringTokenizer(br.readLine())` | tokens `10`, `20`, `30` |
| 3 | loop i = 0: `Integer.parseInt(st.nextToken())` | 10, sum = 10 |
| 4 | i = 1 | 20, sum = 30 |
| 5 | i = 2 | 30, sum = 60 |
| 6 | the next `br.readLine()` | `null` = EOF (end of input) |

## 9. Reading a file (preview of log processing)
> **In one line:** open the file with try-with-resources and read it line by line, so even a huge log never has to fit in memory.
>
> **Picture:** reading a long book one page at a time instead of trying to hold every page in your hands at once.

```java
import java.io.BufferedReader;  // not run on this page (it writes /tmp/demo-server.log, outside these notes; checked separately with the path moved into a scratch folder); reads a file line by line
import java.io.IOException;  // the checked exception for file problems
import java.nio.file.Files;  // helper methods for files
import java.nio.file.Path;  // a file path
import java.util.List;  // the lines to write

public class CountErrors {  // the program: count ERROR lines in a log
    public static void main(String[] args) throws IOException {  // file methods may throw IOException
        Path log = Path.of("/tmp/demo-server.log");                     // where the file is
        Files.write(log, List.of(                                        // create a tiny sample log for the demo
            "2026-12-01 10:00:01,100 INFO  [org.jboss.as] WildFly started",  // an INFO line
            "2026-12-01 10:00:05,220 ERROR [com.app.Dms] Upload failed",  // an ERROR line
            "2026-12-01 10:00:09,310 ERROR [com.app.Dms] Timeout"));  // another ERROR line
        int errors = 0;  // the counter
        try (BufferedReader br = Files.newBufferedReader(log)) {        // try-with-resources closes the file automatically
            String line;  // holds one line at a time
            while ((line = br.readLine()) != null) {                    // null means end of file
                if (line.contains(" ERROR ")) errors++;                 // count error lines
            }
        }
        System.out.println("ERROR lines: " + errors);                   // ERROR lines: 2
    }
}
```
Reading line by line keeps memory use tiny even for a 5 GB `server.log`, because only one line is held at a time. `Files.readAllLines` would load the whole file into memory.

## 10. Output in detail
> **In one line:** `printf` and `String.format` fill a template with width, alignment, padding and decimal places.
>
> **Picture:** a printed form with boxes of fixed width: you write each value into its box.

```java
String name = "MACK-DMS";  // text
int docs = 1532;  // a whole number
double ms = 87.456;  // a decimal
System.out.println(name + " processed " + docs);           // concatenation
System.out.printf("%s processed %d docs in %.2f ms%n", name, docs, ms); // formatted
System.out.printf("|%-10s|%6d|%n", "left", 42);            // %-10s: left-align in 10 chars, %6d: right-align in 6
System.out.printf("%,d%n", 1234567);                       // 1,234,567 thousands separator
System.out.printf("%05d%n", 42);                           // 00042 zero padding
String msg = String.format("Took %.1f s", 2.345);          // same formatting, but returns a String
System.out.println(msg);  // prints Took 2.3 s
StringBuilder out = new StringBuilder();                   // fast way to build big output
for (int i = 1; i <= 3; i++) out.append(i).append('\n');   // collect first...
System.out.print(out);                                     // ...print once (much faster in big loops)
```

## 11. Closing resources
> **In one line:** close files and readers when you're done, ideally with try-with-resources, but don't close `System.in` while you still need it.
>
> **Picture:** turning off the tap after filling a glass, but not shutting the building's main water valve.

- A `Scanner` or reader holds a resource (file handle, stream). Close it when done, ideally with **try-with-resources**: `try (Scanner sc = new Scanner(file)) { ... }`.
- **Careful:** closing a `Scanner` that wraps `System.in` also closes `System.in`. After that, no part of the program can read the keyboard again. Create one `Scanner(System.in)` for the whole program and close it at the very end (or never, for `System.in`).

## 12. Time and space complexity
> **In one line:** how much time and memory each input and output operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

- Reading *n* numbers: **O(n)** time. Storing them in an array: **O(n)** space. Processing line by line without storing: **O(1)** extra space.
- `Scanner` and `BufferedReader` have the same Big-O, but `BufferedReader` has a much smaller constant factor, often 5 to 10× faster on a million numbers. Printing a million lines with `println` each is slow; build with `StringBuilder` and print once.

## 13. Common mistakes
> **In one line:** the bugs people really make with input and output, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Forgetting `import java.util.Scanner;`.
- The `nextInt()` then `nextLine()` empty-string trap.
- Creating a new `Scanner(System.in)` inside a loop or in many methods.
- Closing a `Scanner(System.in)` and then trying to read again (`NoSuchElementException`).
- Using `next()` when the input has spaces ("Vignesh Sakthi" → only "Vignesh").
- Not handling `NumberFormatException` when parsing text from files or users.
- Using `Files.readAllLines` on a multi-GB log file → `OutOfMemoryError`.

### Every-corner checklist (run through it before you say "done")
- **Empty input:** `new Scanner("").nextInt()` throws `NoSuchElementException`, and a word where a number should be throws `InputMismatchException`. `br.readLine()` returns `null` at EOF, so `br.readLine().trim()` then throws an NPE. Check for `null` first.
- **The bad-token infinite loop:** `while (!sc.hasNextInt()) { System.out.println("again"); }` loops forever, because the bad token is never consumed. Call `sc.next()` inside the loop to throw it away.
- **Windows line endings:** a file written on Windows has `\r\n`. `readLine()` removes both, but if you split the raw text on `\n` yourself, `Integer.parseInt("12\r")` throws `NumberFormatException`. Call `strip()` first.
- **`split` traps:** `" a b".split(" ")` gives `["", "a", "b"]` (an empty first piece). `"a,b,,".split(",")` drops the trailing empty pieces (`[a, b]`), and `split(",", -1)` keeps them. `"a|b".split("|")` splits between every character, because `|` is a regex symbol: use `split("\\|")`. `"".split(",")` gives one empty string, not zero pieces.
- **Locale:** in a German locale, `Scanner.nextDouble()` expects `3,5`, not `3.5`. In the US locale, `hasNextInt()` accepts `1,000` as 1000 (group separators). Use `sc.useLocale(Locale.ROOT)` for machine-made input.
- **Rounding in `printf`:** `%.2f` rounds half-up from the shortest decimal form of the double: `2.675` → `2.68`, `1.005` → `1.01`, `0.5` with `%.0f` → `1`. (C's printf gives `2.67` and `1.00` here.)
- **Forgetting to flush:** a `PrintWriter` or `BufferedWriter` that is never flushed or closed may print **nothing**. Call `out.flush()` (or close it) at the end of `main`.
- **Encoding:** since Java 18 the default charset is UTF-8 everywhere. Older JVMs used the operating system's charset, so non-English text could turn into `?`. Pass `StandardCharsets.UTF_8` explicitly when you read files.
- **One Scanner only:** two `Scanner`s on `System.in` both buffer ahead, so the second can miss input that the first already pulled in.
- **Big files:** `Files.readAllLines` loads everything into memory. For multi-GB logs use `Files.lines` (in try-with-resources) or a `BufferedReader` loop.

- **`hasNextInt()` skips more than letters:** `4.5` is not an int either, so the validation loop must throw away every bad token with `next()` (traced in section 16d).
- **`readLine()` keeps empty lines and removes `\r\n`:** `"a\r\nb\n\nc"` gives `a`, `b`, an empty line, `c`, then `null`. Code that stops at the first empty line stops too early.
- **`String.lines()` (Java 11) also splits on a lone `\r`:** old Mac files end lines with `\r` only; `lines()` handles all three endings and never returns an empty last line.
- **`strip()` does not remove the no-break space `\u00a0`:** Java does not count it as whitespace. Text copied from web pages often has it; replace it explicitly (`s.replace('\u00a0', ' ')`).
- **`%,d` uses the locale:** in the ROOT or US locale 1234567 prints `1,234,567`; in Germany it prints `1.234.567`; in India's `en-IN` locale, Java 21 still groups by 3 by default.
- **`split(" ")` vs `trim().split("\\s+")`:** `"  a  b ".split(" ")` gives `["", "", "a", "", "b"]`; `strip().split("\\s+")` gives `["a", "b"]`. `StringTokenizer` gives `a`, `b` without any regex.

## 14. Interview questions with answers
> **In one line:** short questions an interviewer asks about input and output, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Which package is `Scanner` in?** `java.util`.
2. **Difference between `next()` and `nextLine()`?** `next()` reads one token up to whitespace; `nextLine()` reads the rest of the line including spaces and consumes the newline.
3. **Why does `nextLine()` return empty after `nextInt()`?** `nextInt()` leaves the newline in the buffer; `nextLine()` reads up to it. Fix with an extra `nextLine()` or parse lines yourself.
4. **Scanner vs BufferedReader?** Scanner parses types but is slower and not synchronized; BufferedReader is faster, buffered, synchronized, reads Strings and throws `IOException`.
5. **What does `readLine()` return at end of file?** `null`.
6. **What exception does `nextInt()` throw on "abc"?** `InputMismatchException`. On no input at all: `NoSuchElementException`.
7. **What is try-with-resources?** A `try (Resource r = ...)` block that automatically calls `close()` on the resource at the end, even if an exception occurs. The resource must implement `AutoCloseable`.
8. **Difference between `System.out` and `System.err`?** Both are `PrintStream`s; `out` is for normal output, `err` for errors. They can be redirected separately and `err` is typically unbuffered (shows immediately).
9. **What does `%n` do in printf, and why prefer it to `\n`?** Inserts the platform's line separator (`\r\n` on Windows, `\n` on Linux).
10. **How to read input until EOF?** `while (sc.hasNext())` or `while ((line = br.readLine()) != null)`.

11. **What does `hasNextInt()` do with the token it checks?** Nothing: it only looks. The token stays in the buffer until `nextInt()` or `next()` takes it, which is why a validation loop must call `next()` on bad tokens.
12. **What happens if you call `nextInt()` when the input is `4.5`?** `InputMismatchException`, and `4.5` is still waiting. `nextDouble()` would read it.
13. **What does `readLine()` do with `\r\n`?** It removes both, so the returned line never ends with `\r`. Splitting raw text on `\n` yourself keeps the `\r`.
14. **What is the default buffer size of `BufferedReader`?** 8192 characters. You can pass another size to the constructor, but the default is fine for almost everything.
15. **Why is `Scanner` slower than `BufferedReader`?** It matches every token against regular expressions (and is locale-aware); `BufferedReader` just copies characters until a line break.
16. **Does closing a `Scanner` close the stream under it?** Yes. That is why closing a `Scanner(System.in)` makes the keyboard unreadable for the rest of the program (section 16d proves it with a test stream).
17. **What is the difference between `PrintWriter` and `PrintStream`?** Both have `print`, `println` and `printf`. `PrintWriter` writes characters and does not flush on every line by default, so it is faster for big outputs; `System.out` is a `PrintStream`.
18. **How do you read a whole file into one String in modern Java?** `Files.readString(path)` (Java 11). For big files, prefer reading line by line.
19. **Why does `"a|b".split("|")` not give `[a, b]`?** `split` takes a regular expression, and `|` means "or" with empty sides, so it splits between every character. Use `split("\\|")` or `Pattern.quote("|")`.
20. **What does `System.out.printf("%5.1f", 3.14159)` print?** `  3.1`: 5 characters wide, 1 decimal, padded on the left.
21. **How do you read input until EOF with `BufferedReader` and with `Scanner`?** `while ((line = br.readLine()) != null)` and `while (sc.hasNextLine())` (or `hasNext()` for tokens).
22. **What are the time and space costs of reading n numbers with `BufferedReader` + `StringTokenizer`?** O(total characters) time; O(1) extra space if you process each number at once, O(n) if you store them in an array.

## 15. Scenario-based questions
> **In one line:** real work situations where input and output decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A coding test times out on reading 10⁶ numbers with Scanner even though your algorithm is O(n). What do you change?**
   Switch to `BufferedReader` + `StringTokenizer` (or `split`) for input and build output in a `StringBuilder`, printing once.
2. **A WildFly batch job reading a 6 GB `server.log` with `Files.readAllLines` dies with `java.lang.OutOfMemoryError: Java heap space`. Fix it.**
   Stream the file line by line (`BufferedReader.readLine()` or `Files.lines(path)` inside try-with-resources), keeping only counters or the lines you need, so memory stays O(1).
3. **A user form asks age then full name, and the name always comes out blank. What happened?**
   Classic `nextInt()` leaves the newline; the following `nextLine()` reads an empty line. Add `sc.nextLine()` after `nextInt()`, or read everything with `nextLine()` and parse.
4. **After a helper method closes its `Scanner(System.in)`, the main menu crashes with `NoSuchElementException`. Why?**
   Closing that Scanner closed `System.in` itself, which can't be reopened. Share one Scanner for the whole app and close it only at the end.
5. **A log parser crashes with `NumberFormatException: For input string: "1532ms"`. How do you make it robust?**
   Clean the text before parsing (strip the `ms` suffix, `trim()` spaces), wrap `Integer.parseInt` in try/catch, log and skip the bad line instead of killing the whole job.
6. **A service leaks file handles and eventually fails with "Too many open files". What's the likely code smell?**
   Readers/streams opened without being closed, especially when an exception occurs. Use try-with-resources so `close()` always runs.

## 16. Practice tasks
> **In one line:** problems to solve on your own so that input and output becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Ask for name (full name with spaces), age and salary, then print one formatted line with `printf` (salary with 2 decimals).
2. Read *n*, then *n* numbers, print their sum, smallest and largest.
3. Keep reading numbers until the user types `0`, then print the average.
4. Rewrite task 2 with `BufferedReader` + `StringTokenizer`.
5. Create a small text file with 5 log lines (INFO/WARN/ERROR) and count each level.

## 16b. How it works inside (built-ins used in this note)
> **In one line:** `Scanner`, `readLine` and `printf` are ordinary Java code inside the JDK, and you can rebuild simple versions.
>
> **Picture:** opening a vending machine to see the coil that pushes your snack out.

_Added 2 Dec 2026. The code is simplified but follows the real JDK logic._

#### `BufferedReader.readLine()`
**Picture:** instead of walking to the shop for every single grape, you bring home a whole bunch (8192 characters) and eat from the bowl.
```java
char[] buf = new char[8192];        // the bowl
int pos = 0, len = 0;               // where we are in the bowl, how full it is
String readLine() {  // returns one line, or null at the end
    StringBuilder sb = new StringBuilder();       // the line being built
    while (true) {  // until a line break or the end
        if (pos == len) {                         // bowl empty?
            len = in.read(buf, 0, buf.length);    // refill it in ONE big system call
            pos = 0;  // start reading the bowl from the front
            if (len == -1) return sb.length() == 0 ? null : sb.toString(); // end of input
        }
        char c = buf[pos++];                      // take one character
        if (c == '\n') return sb.toString();      // end of line: return it (without \n)
        if (c != '\r') sb.append(c);              // keep everything else (skip Windows \r)
    }
}
```
- O(L) for a line of length L. Few system calls, which is why it's fast. The buffer is O(1) (fixed 8 KB).

#### `StringTokenizer.nextToken()`
Skips delimiter characters (space, tab, newline by default), then collects characters until the next delimiter, and returns `substring(start, end)`. No regex, so it's faster than `split`. O(token length).

#### `Scanner.nextInt()` / `hasNextInt()`
Scanner also uses a buffer, but every `nextInt()` runs a **regex** match to check that the token looks like an integer (handling signs, group separators, and locale), then parses it. `hasNextInt()` does the same match and caches the result **without** consuming the token. That regex work is the constant factor that makes it 5 to 10× slower.

#### `System.out.printf(...)` / `String.format(...)`
Both use `java.util.Formatter`. It scans the format string; plain characters are copied, and each `%[flags][width][.precision]conversion` is parsed and the next argument is formatted. `%,d` inserts the locale's grouping separator every 3 digits. Cost: O(output length), plus parsing the format **every call**, so in a hot loop `StringBuilder.append` is faster.

#### `StringBuilder.append(...)` and `toString()`
A growable `char`/`byte` array. When it's full, it allocates about double the size and copies over, so appends are **amortized O(1)**. `toString()` copies once, O(n).

#### `String.trim()` vs `strip()`
`trim()` removes characters with code ≤ 32 (space, tab, newline) from both ends. `strip()` (Java 11) removes Unicode whitespace too. Both are O(n), and both return the same object if there's nothing to remove.

#### `Files.lines(path)` (preview)
It returns a **lazy** stream backed by a BufferedReader. Lines are read only as the stream pulls them, so `Files.lines(p).filter(...).count()` uses O(1) memory. Close it (try-with-resources), or the file handle leaks.

#### Run it yourself: `Day4Inside.java`
Toy versions of `readLine()` and `StringTokenizer`, checked against the JDK on 2,000 random messy texts (spaces, tabs, `\n`, `\r`). After that come the Scanner, `trim`/`strip`, `StringBuilder` growth, and `printf` gotchas, all shown live.

**New words:** a **buffer** is a box of characters read from the input in one big gulp, so the program doesn't go back to the operating system for every single character (that trip is slow). A **token** is one "word" of input with the separators removed. A **delimiter** is the separator itself (space, tab, newline).
```java
import java.io.*;                                           // Reader, StringReader, BufferedReader
import java.util.*;                                         // StringTokenizer, Scanner, Random, Locale

public class Day4Inside {                                   // simple versions of the Day 4 input/output tools
    static class MyLineReader {                             // a tiny BufferedReader.readLine()
        private final Reader in;                            // where characters come from
        private final char[] buf = new char[8];             // small buffer (the real one has 8192 chars)
        private int pos = 0, len = 0;                       // next char to hand out, chars in the buffer
        private boolean skipLF = false;                     // just ended a line at '\r'? then a following '\n' belongs to it
        MyLineReader(Reader in) { this.in = in; }           // remember the source

        private int nextChar() throws IOException {          // one char, refilling the buffer when empty
            if (pos == len) {                               // buffer used up
                len = in.read(buf, 0, buf.length);          // one bulk read fills it again
                pos = 0;                                    // start from the front
                if (len <= 0) { len = 0; return -1; }       // -1 means end of input (stay empty)
            }
            return buf[pos++];                              // hand out the next char
        }

        String readLine() throws IOException {               // chars up to '\n', without the '\n'
            StringBuilder sb = new StringBuilder();         // the line so far
            int c = nextChar();                             // first char
            if (skipLF && c == '\n') c = nextChar();        // "\r\n" is ONE line ending: skip its '\n'
            skipLF = false;                                 // the flag is used up
            if (c == -1) return null;                       // nothing left at all: null, like the JDK
            while (c != -1 && c != '\n' && c != '\r') {    // a line ends at '\n', '\r' or end of input
                sb.append((char) c);                        // ordinary character
                c = nextChar();                             // next char
            }
            if (c == '\r') skipLF = true;                   // maybe the start of "\r\n"
            return sb.toString();                           // the finished line
        }
    }

    static List<String> myTokens(String line) {             // what StringTokenizer does with default delimiters
        List<String> out = new ArrayList<>();               // the pieces
        int i = 0, n = line.length();                       // position and length
        while (i < n) {                                     // scan the whole line
            while (i < n && " \t\n\r\f".indexOf(line.charAt(i)) >= 0) i++; // skip delimiters
            int start = i;                                  // a token begins here
            while (i < n && " \t\n\r\f".indexOf(line.charAt(i)) < 0) i++;  // walk to its end
            if (start < i) out.add(line.substring(start, i)); // keep non-empty pieces only
        }
        return out;                                         // e.g. "  a  b " -> [a, b]
    }

    public static void main(String[] args) throws IOException {  // run the checks
        Random rnd = new Random(4);                         // fixed seed
        int bad = 0;                                        // disagreements with the JDK
        for (int t = 0; t < 2000; t++) {                    // 2000 random texts
            StringBuilder text = new StringBuilder();       // build a messy input
            int len = rnd.nextInt(60);                      // up to 60 chars
            for (int i = 0; i < len; i++) text.append(" ab\t\n\r1".charAt(rnd.nextInt(7))); // spaces, tabs, newlines, \r
            String s = text.toString();                     // the input
            BufferedReader real = new BufferedReader(new StringReader(s)); // the JDK reader
            MyLineReader mine = new MyLineReader(new StringReader(s));     // ours
            while (true) {                                  // compare line by line
                String a = real.readLine(), b = mine.readLine(); // one line from each
                if (!Objects.equals(a, b)) { bad++; break; } // must match, including the final null
                if (a == null) break;                        // both finished
                StringTokenizer st = new StringTokenizer(a); // JDK tokens of this line
                List<String> jdk = new ArrayList<>();       // collect them
                while (st.hasMoreTokens()) jdk.add(st.nextToken()); // every token
                if (!jdk.equals(myTokens(a))) bad++;        // ours must match
            }
        }
        System.out.println("mismatches: " + bad);           // expect 0

        Scanner sc = new Scanner("12 abc 1,000 3.5 2147483648").useLocale(Locale.US); // tricky tokens
        while (sc.hasNext()) {                              // look at each token
            if (sc.hasNextInt()) System.out.println("int   -> " + sc.nextInt()); // accepted as int
            else System.out.println("skip  -> " + sc.next());                     // rejected, must be consumed
        }

        String padded = "\u2003 hello \u2003";              // \u2003 is a wide Unicode space
        System.out.println("[" + padded.trim() + "] vs [" + padded.strip() + "]"); // trim keeps it, strip removes it

        StringBuilder sb = new StringBuilder();             // starts with room for 16 chars
        int lastCap = sb.capacity();                        // remember the capacity
        System.out.print("capacity: " + lastCap);           // 16
        for (int i = 0; i < 200; i++) {                     // append 200 chars
            sb.append('x');                                 // one more char
            if (sb.capacity() != lastCap) { lastCap = sb.capacity(); System.out.print(" -> " + lastCap); } // show each growth
        }
        System.out.println();                               // end the line
        System.out.println(String.format("[%5d][%-5d][%05d][%,d][%.2f]", 42, 42, 42, 1234567, 2.345)); // printf widths
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
mismatches: 0
int   -> 12
skip  -> abc
int   -> 1000
skip  -> 3.5
skip  -> 2147483648
[  hello  ] vs [hello]
capacity: 16 -> 34 -> 70 -> 142 -> 286
[   42][42   ][00042][1,234,567][2.35]
```
**What the output teaches:**
- A line can end with `\n` (Linux), `\r\n` (Windows) or a lone `\r` (old Mac). `readLine` handles all three and never returns the line-ending characters. At the end of input it returns `null`, which is why the loop is `while ((line = br.readLine()) != null)`.
- `hasNextInt()` accepted `1,000` as 1000: Scanner understands the **thousands separator of its locale**. It rejected `3.5` and `2147483648` (too big for int). A rejected token stays in the Scanner until you call `next()`; forget that and the loop spins forever.
- `trim()` removes only characters with code ≤ 32 (`' '`), so the wide Unicode space `\u2003` survives. `strip()` (Java 11) removes every Unicode whitespace character.
- `StringBuilder` grows to **old × 2 + 2** (16 → 34 → 70 → 142 → 286). Each growth copies the array, but the doubling makes `append` O(1) on average. If you know the final size, pass it in: `new StringBuilder(1_000_000)`.
- `%5d` pads on the left, `%-5d` pads on the right, `%05d` pads with zeros, `%,d` adds separators, and `%.2f` rounds half-up on the decimal form (2.345 → 2.35).

## 16c. More scenario-based questions
> **In one line:** real work situations where input and output decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A contest solution reads 10⁶ numbers with `Scanner` and gets Time Limit Exceeded. You switch to `BufferedReader` but still use `line.split(" ")` on a 10⁶-number line. Is that fine?**
   Mostly, yes. It's far faster than Scanner, but `split` uses some regex machinery and creates an array of 10⁶ Strings. `StringTokenizer` (or a hand-written parser that reads bytes) is faster and lighter.
8. **A Windows-generated CSV parsed on Linux gives `NumberFormatException: For input string: "2048\r"`. Why?**
   Windows lines end in `\r\n`. `readLine()` strips both, but if the file is read another way (or split on `"\n"`), the `\r` stays attached. Call `.trim()` (or `.strip()`) before parsing.
9. **A report job prints 500,000 lines with `System.out.println` and takes minutes when redirected to a file. Quick fix?**
   Build the output in a `StringBuilder` (or wrap `System.out` in a `BufferedWriter`/`PrintWriter`) and write once or in large chunks.
10. **A service reads a config file with `new Scanner(new File(path))` but never closes it. It works for days and then fails with "Too many open files". Fix it.**
    Use `try (Scanner sc = new Scanner(new File(path))) { ... }` so `close()` always runs, even if an exception is thrown.

11. **A CSV export from a web form fails to parse `"1 234"` as a number even after `strip()`. The space looks normal. What is going on?**
    It is probably a no-break space (`\u00a0`), which Java does not treat as whitespace. Remove it explicitly (`s.replace("\u00a0", "")`), and validate with a clear error message.
12. **A German colleague runs your tool and `nextDouble()` throws `InputMismatchException` on `3.5`. Fix it for everyone.**
    The default locale expects `3,5`. Call `sc.useLocale(Locale.ROOT)` (or `Locale.US`) right after creating the Scanner for machine-made input.
13. **A log file parsed with `line.split(" ")` gives wrong columns when some lines have two spaces between fields. Fix it.**
    `split(" ")` creates empty pieces for double spaces. Use `line.strip().split("\\s+")`, or `StringTokenizer`.
14. **A contest problem gives "the input ends at EOF" with no count line. Your loop `for (int i = 0; i < n; i++)` cannot work. What do you write?**
    `while ((line = br.readLine()) != null)` (or `while (sc.hasNextInt())`), processing each value as it arrives.
15. **A report program writes with a `PrintWriter` and the output file is empty. The code has no exceptions. Why?**
    The writer was never flushed or closed, so the text stayed in its buffer when the program ended. Use try-with-resources or call `flush()`/`close()` at the end.
16. **A command-line tool prints progress with `System.out.print("\r" + percent + "%")` and it works in a terminal, but the log file in CI is full of strange characters. What is happening?**
    `\r` moves the cursor back to the start of the line in a terminal, but a log file just stores the character. Print progress on new lines (or less often) when the output is not a terminal; `System.console() == null` is a simple check up to JDK 21.

**Practice:** solve [day-04-practice-problems.md](day-04-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 16d. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small experiments that print what Scanner, BufferedReader, split and printf really do with tricky input.
>
> **Picture:** watching a parcel go through a sorting machine through a glass window.

Eight small experiments that show what Java's readers and printers really do. Guess first (the table), then read the output below the program.

| Trace | Question to answer first | Answer |
|---|---|---|
| 1 | `nextInt()`, then `nextLine()` on `25⏎Vignesh⏎`? | 25, then an empty line |
| 2 | `next()` vs `nextLine()` on `Vignesh Sakthi`? | `Vignesh` vs the whole line |
| 3 | which tokens does the validation loop skip in `abc 4.5 x 42`? | `abc`, `4.5`, `x` |
| 4 | how many lines in `a\r\nb\n\nc`? | 4 (one is empty) |
| 5 | `"  a  b ".split(" ")`? | `["", "", "a", "", "b"]` |
| 6 | `%5d`, `%-5d`, `%05d`, `%,d`, `%.2f` on 42, 1234567, 2.345? | `   42`, `42   `, `00042`, `1,234,567`, `2.35` |
| 7 | `3,5` read as a double in Germany and in ROOT? | 3.5, and not a double |
| 8 | does closing a Scanner close the stream under it? | yes |

```java
import java.io.*;                                              // readers and streams
import java.util.*;                                            // Scanner, StringTokenizer, Locale

public class Day4Trace {                                       // eight small input/output experiments, printed step by step
    static String show(String s) { return s.replace("\r", "\\r").replace("\n", "\\n"); } // make line breaks visible

    public static void main(String[] args) throws IOException { // the eight traces
        System.out.println("1. the nextInt + nextLine trap on \"25\\nVignesh\\n\":"); // the famous trap
        Scanner sc = new Scanner("25\nVignesh\n");             // the typed input, as a String
        int age = sc.nextInt();                                // reads 25, stops before the line break
        String rest = sc.nextLine();                           // reads up to that line break: nothing
        String name = sc.nextLine();                           // now the real next line
        System.out.println("   age = " + age + ", first nextLine = [" + rest + "], second nextLine = [" + name + "]"); // [] then [Vignesh]

        System.out.println("2. next vs nextLine on \"Vignesh Sakthi\":"); // one word vs the whole line
        System.out.println("   next() = [" + new Scanner("Vignesh Sakthi").next() + "], nextLine() = [" + new Scanner("Vignesh Sakthi").nextLine() + "]"); // [Vignesh] vs [Vignesh Sakthi]

        System.out.println("3. hasNextInt skipping bad tokens in \"abc 4.5 x 42\":"); // validation loop
        Scanner v = new Scanner("abc 4.5 x 42");               // three bad tokens, then a number
        while (!v.hasNextInt()) System.out.println("   skip [" + v.next() + "]"); // consume each bad token
        System.out.println("   got " + v.nextInt());           // 42

        System.out.println("4. readLine on \"a\\r\\nb\\n\\nc\" (a Windows line, an empty line, no final break):"); // line endings
        BufferedReader br = new BufferedReader(new StringReader("a\r\nb\n\nc")); // pretend file
        String line; int n = 0;                                // current line and a counter
        while ((line = br.readLine()) != null) System.out.println("   line " + (++n) + " = [" + line + "]"); // \r\n removed, empty line kept
        System.out.println("   then readLine() = " + br.readLine()); // null at the end

        System.out.println("5. splitting \"  a  b \":");      // tokenizer vs split
        StringTokenizer st = new StringTokenizer("  a  b ");   // skips runs of blanks
        List<String> toks = new ArrayList<>(); while (st.hasMoreTokens()) toks.add(st.nextToken()); // collect tokens
        System.out.println("   StringTokenizer " + toks + ", split(\" \") " + Arrays.toString("  a  b ".split(" ")) + ", strip().split(\"\\\\s+\") " + Arrays.toString("  a  b ".strip().split("\\s+"))); // empty pieces only with split(" ")

        System.out.println("6. printf boxes:");                // widths
        System.out.printf("   [%5d][%-5d][%05d][%,d][%.2f][%8.3f]%n", 42, 42, 42, 1234567, 2.345, Math.PI); // each box

        System.out.println("7. the same text \"3,5\" in two locales:"); // locale
        Scanner de = new Scanner("3,5").useLocale(Locale.GERMANY); // comma is the decimal mark
        Scanner root = new Scanner("3,5").useLocale(Locale.ROOT);  // comma is not a decimal mark
        System.out.println("   GERMANY hasNextDouble = " + de.hasNextDouble() + " -> " + de.nextDouble() + ", ROOT hasNextDouble = " + root.hasNextDouble()); // true 3.5, false

        System.out.println("8. closing a Scanner closes what it reads:"); // why not to close Scanner(System.in) early
        boolean[] closed = {false};                            // set when the stream is closed
        InputStream fake = new ByteArrayInputStream("7".getBytes()) { @Override public void close() { closed[0] = true; } }; // stands in for System.in
        Scanner s2 = new Scanner(fake); s2.nextInt(); s2.close(); // read, then close the Scanner
        System.out.println("   underlying stream closed: " + closed[0]); // true: System.in would be gone too
    }
}
```
```text
1. the nextInt + nextLine trap on "25\nVignesh\n":
   age = 25, first nextLine = [], second nextLine = [Vignesh]
2. next vs nextLine on "Vignesh Sakthi":
   next() = [Vignesh], nextLine() = [Vignesh Sakthi]
3. hasNextInt skipping bad tokens in "abc 4.5 x 42":
   skip [abc]
   skip [4.5]
   skip [x]
   got 42
4. readLine on "a\r\nb\n\nc" (a Windows line, an empty line, no final break):
   line 1 = [a]
   line 2 = [b]
   line 3 = []
   line 4 = [c]
   then readLine() = null
5. splitting "  a  b ":
   StringTokenizer [a, b], split(" ") [, , a, , b], strip().split("\\s+") [a, b]
6. printf boxes:
   [   42][42   ][00042][1,234,567][2.35][   3.142]
7. the same text "3,5" in two locales:
   GERMANY hasNextDouble = true -> 3.5, ROOT hasNextDouble = false
8. closing a Scanner closes what it reads:
   underlying stream closed: true
```
**What the output teaches:**
- `nextInt()` stops right after the digits, so the next `nextLine()` returns the empty rest of that line.
- `hasNextInt()` only peeks; the loop must consume each bad token, including decimals like `4.5`.
- `readLine()` hides the difference between `\n` and `\r\n`, keeps empty lines, and returns `null` at the end.
- `split(" ")` makes empty pieces for every extra blank; split on `\\s+` after `strip()`, or use `StringTokenizer`.
- The locale decides what a decimal number looks like; use `Locale.ROOT` for machine-made input.
- Closing a `Scanner` closes the stream under it, so never close a `Scanner(System.in)` before the program ends.

## 16e. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six text helpers used around input and output rewritten as short loops, each compared with the JDK on 500 random texts.
>
> **Picture:** copying a stencil by hand: if your copy matches the stencil every time, you know how it is cut.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `s.split(" ")` | pieces between separators; empty pieces at the end are dropped | cut at every separator, then remove empty pieces from the end | O(n) | O(n) |
| `s.split(",", -1)` | the same, but keeps empty pieces at the end | cut at every separator, keep everything | O(n) | O(n) |
| `s.lines()` (Java 11) | lines split on `\n`, `\r\n` or `\r` | walk the text, end a line at each break, skip `\n` after `\r` | O(n) | O(n) |
| `String.format("%,d", v)` | digits in groups of three | a comma before every group of 3 counted from the right | O(digits) | O(digits) |
| `String.join(sep, parts)` | parts with a separator between | a `StringBuilder`, adding `sep` before every part except the first | O(total length) | O(total length) |
| `s.strip()` (Java 11) | removes Unicode whitespace at both ends | move two pointers inward while `Character.isWhitespace` | O(n) | O(n) |

Each plain version is compared with the JDK on 500 random texts (fixed seed). (The regex-based `split` is checked only for one-character separators that are not regex symbols.)

```java
import java.util.*;                                            // Random, lists

public class Day4Builtins {                                    // six text helpers used for input/output, rebuilt and checked 500 times each
    static Random rnd = new Random(404);                       // fixed seed: same output every run
    static int ok;                                             // agreements in the current check
    static String rndText(String alphabet, int max) { StringBuilder b = new StringBuilder(); for (int i = rnd.nextInt(max + 1); i > 0; i--) b.append(alphabet.charAt(rnd.nextInt(alphabet.length()))); return b.toString(); } // random text

    static List<String> mySplit(String s, char sep, boolean keepTrailing) { // String.split for a one-character, non-regex separator
        List<String> out = new ArrayList<>(); int start = 0;   // the pieces, and where the current piece starts
        for (int i = 0; i <= s.length(); i++) if (i == s.length() || s.charAt(i) == sep) { out.add(s.substring(start, i)); start = i + 1; } // cut at every separator
        if (!keepTrailing) while (out.size() > 1 && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1); // limit 0: drop empty pieces at the end
        if (!keepTrailing && out.size() == 1 && out.get(0).isEmpty() && !s.isEmpty()) out.clear(); // a text made only of separators gives no pieces
        return out;                                            // the pieces
    }
    static List<String> myLines(String s) {                    // String.lines(): split on \n, \r\n or \r; no empty last line
        List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder(); // the lines and the one being built
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); // walk the text
            if (c == '\n' || c == '\r') { out.add(cur.toString()); cur.setLength(0); if (c == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') i++; } // a line ends here
            else cur.append(c); }                              // part of the line
        if (cur.length() > 0) out.add(cur.toString()); return out; } // the last line, if it has text
    static String myGroup(long v) {                            // %,d in the ROOT locale
        String d = v == Long.MIN_VALUE ? "9223372036854775808" : String.valueOf(Math.abs(v)); // the digits (Math.abs(MIN_VALUE) stays negative, so write them out)
        StringBuilder b = new StringBuilder();                 // the grouped text
        for (int i = 0; i < d.length(); i++) { if (i > 0 && (d.length() - i) % 3 == 0) b.append(','); b.append(d.charAt(i)); } // a comma before every group of 3 from the right
        return (v < 0 ? "-" : "") + b; }                       // put the sign back
    static String myJoin(String sep, List<String> parts) { StringBuilder b = new StringBuilder(); for (int i = 0; i < parts.size(); i++) { if (i > 0) b.append(sep); b.append(parts.get(i)); } return b.toString(); } // String.join
    static String myStrip(String s) { int a = 0, z = s.length(); while (a < z && Character.isWhitespace(s.charAt(a))) a++; while (z > a && Character.isWhitespace(s.charAt(z - 1))) z--; return s.substring(a, z); } // String.strip
    static void report(String name) { System.out.printf("%-48s %d/500%n", name, ok); ok = 0; } // one line per check

    public static void main(String[] args) {                   // the six checks
        for (int i = 0; i < 500; i++) { String s = rndText("ab ", 8); if (mySplit(s, ' ', false).equals(Arrays.asList(s.split(" ")))) ok++; } report("split(\" \") (empty pieces, trailing dropped)"); // compare with the JDK
        for (int i = 0; i < 500; i++) { String s = rndText("x,", 8); if (mySplit(s, ',', true).equals(Arrays.asList(s.split(",", -1)))) ok++; } report("split(\",\", -1) (keeps trailing pieces)"); // compare with the JDK
        for (int i = 0; i < 500; i++) { String s = rndText("ab\r\n", 10); if (myLines(s).equals(s.lines().toList())) ok++; } report("String.lines() (\\n, \\r\\n and \\r)"); // compare with the JDK
        for (int i = 0; i < 500; i++) { long v = i == 0 ? Long.MIN_VALUE : rnd.nextBoolean() ? rnd.nextLong() : rnd.nextInt(2_000_001) - 1_000_000; if (myGroup(v).equals(String.format(Locale.ROOT, "%,d", v))) ok++; } report("%,d thousands separators"); // compare with the JDK
        for (int i = 0; i < 500; i++) { List<String> p = new ArrayList<>(); for (int k = rnd.nextInt(5); k > 0; k--) p.add(rndText("abc", 3)); String sep = rndText(", ", 2); if (myJoin(sep, p).equals(String.join(sep, p))) ok++; } report("String.join"); // compare with the JDK
        for (int i = 0; i < 500; i++) { String s = rndText("a \t\n\u2003\u00a0", 8); if (myStrip(s).equals(s.strip())) ok++; } report("String.strip (Unicode whitespace)"); // compare with the JDK
        System.out.println("note: \"\\u00a0x\".strip() keeps the no-break space: [" + "\u00a0x".strip().length() + " chars]"); // NBSP is not whitespace for Java
    }
}
```
```text
split(" ") (empty pieces, trailing dropped)      500/500
split(",", -1) (keeps trailing pieces)           500/500
String.lines() (\n, \r\n and \r)                 500/500
%,d thousands separators                         500/500
String.join                                      500/500
String.strip (Unicode whitespace)                500/500
note: "\u00a0x".strip() keeps the no-break space: [2 chars]
```
**What the output teaches:**
- `split` with the default limit drops empty pieces only at the end; empty pieces at the start and in the middle stay. A text made only of separators gives zero pieces, and an empty text gives one empty piece.
- `split(",", -1)` keeps every piece, which is what CSV parsing usually needs.
- `lines()` treats `\r\n` as one break, so Windows files work without extra code.
- `strip()` uses `Character.isWhitespace`, which includes the wide space `\u2003` but not the no-break space `\u00a0`.

## 17. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- `import java.util.Scanner; Scanner sc = new Scanner(System.in);`
- `nextInt/nextDouble/next` read tokens; `nextLine` reads whole lines.
- After `nextInt()`, call `nextLine()` once before reading a line.
- Validate with `hasNextInt()`. Bad token → `InputMismatchException`.
- Big input → `BufferedReader` (`readLine()` returns `null` at EOF) + `StringTokenizer`.
- Close resources with try-with-resources; don't close `System.in` early.
- `printf`: `%d %s %.2f %n %-10s %,d %05d`; `String.format` returns the text.

**Next:** If-else and switch, so the program can make decisions.

## 18. Teaching log
> **In one line:** a short record of when this note was taught and changed.
>
> **Picture:** the stamp in a library book that shows when it went out.

- **Taught 4 Dec 2026 (daily lesson, ~30 min):** focus on `Scanner` basics (`nextInt`, `next`, `nextLine`) and the `nextInt()` + `nextLine()` trap. Reviewed first: Day 3 Increment Detective (`i = 3` gives `13 2 4`) and the 0% conversion scenario. Still open from earlier: Day 2 Problems 2 and 3, Day 3 Problems 1 and 3 (no code received yet). Homework set: Practice Problem 1 (Full Name and Age) and Problem 3 (Sum, Min, Max). Scenario asked: a helper method closes its own `Scanner(System.in)` and the main menu then crashes with `NoSuchElementException` (answer in section 15, question 4).
- **Top-up 4 Dec 2026:** added the simplified `nextInt()` code below.

### `Scanner.nextInt()`, as simple equivalent code
```java
int nextInt() {
    skipWhitespace();                         // jump over spaces, tabs and Enter keys (\n)
    String token = readUntilWhitespace();     // collect characters until the next blank, e.g. "42"
    if (!token.matches("[-+]?\\d+")) {        // real Scanner uses a bigger, locale-aware regex
        throw new InputMismatchException();   // "abc" lands here, and the token stays unread
    }
    return Integer.parseInt(token);           // turn "42" into the number 42
}                                             // NOTE: the Enter AFTER the token is never touched
```
- **Why the trap happens:** the last comment line. `nextInt()` stops right after the digits, so the `\n` is still waiting, and `nextLine()` reads "everything up to the next `\n`", which is nothing.
- **Time:** O(length of the token), plus the regex check, which is the constant factor that makes `Scanner` slower than `BufferedReader`. **Space:** O(length of the token).
