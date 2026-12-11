# Day 6: Loops (for, while, do-while, for-each, break, continue)

## 1. Simple explanation
> **In one line:** a loop repeats a block of code while a condition stays true.
>
> **Picture:** running laps of a track: you keep going round until the coach blows the whistle.

A **loop** repeats a block of code again and again, as long as a condition stays true. Instead of writing `println` 100 times, you write it once inside a loop that runs 100 times.

**Child-level picture:** a teacher says "run around the playground until the bell rings". You don't need a new instruction for each lap. You keep running (repeat) and check the bell (condition) after each lap. When the bell rings (condition becomes false), you stop.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Loop** | Code that repeats |
| **Iteration** | One single round of the loop |
| **Loop variable / counter** | A variable that tracks which round we're on (`i`) |
| **Condition** | Checked every round; the loop continues while it's true |
| **Update** | The step that changes the counter (`i++`) so the loop eventually ends |
| **Infinite loop** | A loop whose condition never becomes false |
| **`break`** | Leave the loop immediately |
| **`continue`** | Skip the rest of this round, go to the next round |
| **Nested loop** | A loop inside another loop |
| **Off-by-one error** | Running one time too many or too few (`<=` vs `<`) |
| **Iterator** | An object that walks through a collection one element at a time (`hasNext()`, `next()`) (example: a for-each over a `List` uses one secretly) |
| **Loop invariant** | A fact that is true before and after every round of a loop (example: "`sum` holds the total of the first `i` numbers") |
| **Accumulator** | A variable that collects a running result across rounds (example: `sum += x`) |

### More words used in this note
Every other word that appears below, explained the first time you might need it.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Loop header** | The first line of a loop, with its start, condition and update | `for (int i = 0; i < 5; i++)` |
| **Loop body** | The lines inside the loop's `{ }` that repeat | `System.out.println(i);` |
| **`i++` / `i--`** | Add 1 to i / take 1 away from i | after `i++`, 4 becomes 5 |
| **`i += 2`, `i *= 2`** | Short for `i = i + 2` and `i = i * 2` | doubling: 1, 2, 4, 8 |
| **`%` (remainder)** | What is left after dividing | `7 % 2` is 1, so 7 is odd |
| **Integer division** | Dividing two ints drops the fraction | `4821 / 10` is 482 |
| **Label** | A name followed by `:` placed before a loop, so `break` or `continue` can name that loop | `outer: for (...)` |
| **Collection** | An object that holds many values, such as a `List` | `List.of("a", "b")` |
| **`ArrayList`** | A list that can grow and shrink, backed by an array | `list.add(5)` |
| **`ConcurrentModificationException`** | The error a for-each throws when the list was changed behind its back | removing inside for-each |
| **`modCount`** | A hidden counter inside a list that goes up on every add or remove; the iterator compares it | how the iterator notices a change |
| **Overflow** | A number too big for its type wraps around to a negative value | `Integer.MAX_VALUE + 1` is `Integer.MIN_VALUE` |
| **Busy-wait** | A loop that keeps checking without pausing, burning a CPU core | `while (!ready()) { }` |
| **Format specifier** | A placeholder in `printf` that says how to print a value | `%3d` prints an int at least 3 characters wide |
| **`StringBuilder`** | A changeable text buffer; adding to it does not copy everything each time | `sb.append("* ")` |
| **Logarithm (log₂ n)** | How many times you can halve n (or double 1) before reaching n | log₂ 16 = 4 |

## 3. `for` loop: when you know how many times
> **In one line:** `for (start; condition; update)` is the loop to use when you know how many rounds you need.
>
> **Picture:** climbing exactly 10 stairs while counting them one by one.

```java
for (int i = 1; i <= 5; i++) {           // start; condition; update
    System.out.println("Lap " + i);      // body runs 5 times: i = 1, 2, 3, 4, 5
}
```
How it runs, step by step:
1. **Init** `int i = 1` runs once.
2. **Check** `i <= 5`. If false, the loop ends.
3. **Body** runs.
4. **Update** `i++`, then back to step 2.

```java
for (int i = 10; i >= 0; i -= 2) System.out.print(i + " "); // counting down by 2: 10 8 6 4 2 0
System.out.println();  // end the line of numbers
for (int i = 0, j = 5; i < j; i++, j--) {                     // two variables moving toward each other
    System.out.print("(" + i + "," + j + ") ");                // (0,5) (1,4) (2,3)
}
System.out.println();  // end the line of pairs
int total = 0;  // running total starts at 0
for (int n = 1; n <= 100; n++) total += n;                    // sum 1..100
System.out.println(total);                                    // 5050 (Gauss: n(n+1)/2)
```

**Dry run: `int sum = 0; for (int i = 1; i <= 4; i++) sum += i;`**

| Round | `i` at the start | Condition `i <= 4` | `sum` after the body | `i` after `i++` |
|---|---|---|---|---|
| 1 | 1 | true | 1 | 2 |
| 2 | 2 | true | 3 | 3 |
| 3 | 3 | true | 6 | 4 |
| 4 | 4 | true | 10 | 5 |
| stop | 5 | **false** | 10 (final) | the loop ends; `i` no longer exists |

The condition is checked **4 + 1 = 5 times**: once per round, plus the final failing check.

## 4. `while` loop: when you don't know how many times
> **In one line:** `while (condition)` repeats as long as the condition is true, possibly zero times.
>
> **Picture:** stirring the soup while it is still too thick: you might not need to stir at all.

Checks the condition **before** each round. May run zero times.
```java
int number = 4821;  // the number whose digits we count
int digits = 0;  // how many digits so far
while (number > 0) {         // keep going while there are digits left
    number = number / 10;    // chop off the last digit
    digits++;                // count it
}
System.out.println("Digits: " + digits);   // 4

int balance = 1000;  // starting money
int months = 0;  // months counted so far
while (balance < 2000) {                   // how long until money doubles at 10% per month?
    balance += balance / 10;  // add 10% (integer division drops the paise)
    months++;  // one more month passed
}
System.out.println(months + " months");    // 8 months
```

## 5. `do-while` loop: run at least once
> **In one line:** `do { } while (condition);` always runs the body at least once, and checks afterwards.
>
> **Picture:** tasting the soup before deciding whether to add more salt: you always take at least one taste.

Checks the condition **after** each round, so the body always runs at least once. Perfect for menus ("show the menu, then ask whether to continue").
```java
int attempts = 0;  // tries so far
do {  // do: run the body first, ask later
    attempts++;                                      // body runs first...
    System.out.println("Attempt " + attempts);  // show which try this is
} while (attempts < 3);                              // ...condition checked after. Note the ; at the end
int x = 100;  // already bigger than 10
do {  // the body still runs once
    System.out.println("Runs once even though x > 10"); // condition false from the start, still runs once
} while (x < 10);  // false at once, so the loop ends after one run
```

## 6. Enhanced `for` (for-each)
> **In one line:** `for (int x : arr)` visits every element in order, without an index.
>
> **Picture:** a teacher handing a sheet to every student in the row without needing to know their seat numbers.

Walks through every element of an array or collection, without an index.
```java
String[] servers = {"mack-dms", "mack-ship", "nfr"};  // three server names
for (String s : servers) {                 // "for each String s in servers"
    System.out.println("Checking " + s);  // runs once per name
}
int[] marks = {70, 85, 90};  // three marks
for (int m : marks) {  // m receives a COPY of each mark
    m = m + 5;                             // changes only the local copy, NOT the array
}
System.out.println(marks[0]);              // still 70
```
For-each limitations: no index, can't modify primitive elements, can't go backwards, and removing items from a list while for-each-ing throws `ConcurrentModificationException` (use an `Iterator` or `removeIf`).

## 7. `break` and `continue`
> **In one line:** `break` leaves the loop now; `continue` skips to the next round; a label lets you leave an outer loop.
>
> **Picture:** reading a stack of mail: `continue` means "junk, skip to the next letter", and `break` means "found the bill, stop reading".

```java
for (int i = 1; i <= 10; i++) {  // i = 1..10
    if (i % 2 == 0) continue;     // skip even numbers: jump to the next round
    if (i > 7) break;             // stop the whole loop once i passes 7
    System.out.print(i + " ");    // 1 3 5 7
}
System.out.println();  // end the line
String[] lines = {"INFO ok", "WARN slow", "ERROR db down", "INFO later"};  // four log lines
for (String line : lines) {  // each line in order
    if (line.startsWith("ERROR")) {  // the first ERROR line?
        System.out.println("First error: " + line); // found what we need...
        break;                                     // ...no need to read further
    }
}
```

**Labeled break/continue** (exit an outer loop from inside an inner one):
```java
int[][] grid = {{1, 2, 3}, {4, 99, 6}, {7, 8, 9}};  // a 3 x 3 table
outer:                                         // a label names the outer loop
for (int r = 0; r < grid.length; r++) {  // each row
    for (int c = 0; c < grid[r].length; c++) {  // each column in that row
        if (grid[r][c] == 99) {  // the value we are hunting
            System.out.println("Found 99 at row " + r + ", col " + c);  // report where it was found
            break outer;                       // leaves BOTH loops
        }
    }
}
```

**Dry run: a labelled loop**

```java
outer:  // label for the outer loop (no braces on purpose, to show the label)
for (int i = 0; i < 3; i++)  // outer loop: i = 0, 1, 2
    for (int j = 0; j < 3; j++) {  // inner loop: j = 0, 1, 2
        if (j == 1) continue outer;   // jump to the outer loop's next i
        if (i == 2) break outer;      // leave both loops
        System.out.print(i + "" + j + " ");  // prints only when j == 0 and i < 2
    }
```

| i | j | Check | Action | Printed so far |
|---|---|---|---|---|
| 0 | 0 | neither | print | `00` |
| 0 | 1 | `j == 1` | `continue outer`, so i = 1 | `00` |
| 1 | 0 | neither | print | `00 10` |
| 1 | 1 | `j == 1` | `continue outer`, so i = 2 | `00 10` |
| 2 | 0 | `i == 2` | `break outer`: done | **`00 10`** |

## 8. Nested loops and patterns
> **In one line:** a loop inside a loop runs the inner loop completely for every round of the outer one.
>
> **Picture:** a clock: the minute hand goes all the way round (inner loop) for every single step of the hour hand (outer loop).

The inner loop runs completely for **each** round of the outer loop.
```java
for (int row = 1; row <= 4; row++) {          // 4 rows
    for (int star = 1; star <= row; star++) { // row 1 has 1 star, row 2 has 2...
        System.out.print("* ");  // one star
    }
    System.out.println();                     // new line after each row
}
for (int i = 1; i <= 3; i++) {                // multiplication table 1..3
    for (int j = 1; j <= 3; j++) {  // columns 1..3
        System.out.printf("%3d", i * j);  // each product right-aligned in 3 spaces
    }
    System.out.println();  // end the row
}
```
Output:
```
*
* *
* * *
* * * *
  1  2  3
  2  4  6
  3  6  9
```

## 9. Infinite loops
> **In one line:** a loop that never ends is a bug, unless it is a server loop with a deliberate way out.
>
> **Picture:** a dog chasing its own tail.

```java
int tries = 0;  // how many rounds ran
while (true) {                 // intentionally infinite: e.g. a server waiting for requests
    tries++;  // count this round
    if (tries == 3) break;     // must have a way out
}
System.out.println("stopped after " + tries);  // prints stopped after 3
// for (;;) { }                // another way to write an infinite loop
// Accidental: for (int i = 0; i < 10; i--) -> i goes down forever (well, until int overflow)
```

## 10. Choosing the right loop
> **In one line:** count known → `for`; condition only → `while`; at least once → `do-while`; every element → for-each.
>
> **Picture:** choosing the right vehicle: a bus for a fixed route, a taxi when you don't know how far you'll go.

| Loop | Best when | Runs at least once? |
|------|-----------|---------------------|
| `for` | count is known (`n` times, array indexes) | no |
| `while` | stop depends on a condition (read until EOF, until found) | no |
| `do-while` | must run once first (menus, retry-then-check) | yes |
| for-each | visit every element, index not needed | no |

## 11. Time and space complexity (loops are where Big-O begins)
> **In one line:** how much time and memory each loops operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Code shape | Time |
|---|---|
| One loop over *n* items | **O(n)** |
| Two separate loops over *n* | O(n) + O(n) = **O(n)** |
| Loop inside a loop, both *n* | **O(n²)** |
| Inner loop runs `j < i` (triangle) | n(n−1)/2 → still **O(n²)** |
| Counter doubles/halves each round (`i *= 2`, `n /= 10`) | **O(log n)** |
| Loop *n* times with an O(log n) step inside | **O(n log n)** |

Loops usually need **O(1)** extra space (just the counter) unless they build a new collection.

```java
int n = 16, steps = 0;  // n and a step counter
for (int i = 1; i < n; i *= 2) steps++;   // i = 1, 2, 4, 8 -> 4 steps = log2(16)
System.out.println("log steps: " + steps);  // prints log steps: 4
```

## 12. Common mistakes
> **In one line:** the bugs people really make with loops, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Off-by-one: `i <= arr.length` instead of `i < arr.length` → `ArrayIndexOutOfBoundsException`.
- Forgetting the update in a `while` loop → infinite loop.
- `;` right after the loop header: `for (int i = 0; i < 5; i++);` runs an empty body 5 times.
- Modifying a collection while iterating with for-each.
- Using `i` (loop variable) outside the loop where it doesn't exist.
- Comparing with `==` on doubles as a loop condition (`for (double d = 0; d != 1.0; d += 0.1)` never ends!).
- String concatenation with `+` inside big loops (use `StringBuilder`, Day 9).

### Every-corner checklist (run through it before you say "done")
- **Zero rounds:** a `for` or `while` whose condition is false at the start runs 0 times, and a for-each over an empty array runs 0 times. Always ask "what if n = 0?".
- **Off-by-one:** `for (int i = 10; i >= 0; i--)` runs **11** times. Count with "last − first + 1".
- **A counter that can never reach the limit:** `for (byte b = 0; b < 200; b++)` never ends, because a byte wraps from 127 to −128. `for (int i = ...; i <= Integer.MAX_VALUE; i++)` never ends either, because `i` wraps after MAX_VALUE. Use a wider type or `<`.
- **Overflow inside the body:** `sum += i * i` for i up to 100,000 gives 18,104,913,692,784 instead of 333,338,333,350,000, because `i * i` is worked out in `int` (it overflows after i = 46,340) before it's added to the long. Write `(long) i * i`.
- **For-each gives you a copy of each primitive:** `for (int x : nums) x *= 10;` doesn't change the array. Use an index loop to modify it.
- **Removing while looping:** the forward loop `for (i = 0; ...) if (odd) list.remove(i);` on `[1, 3, 5, 2]` leaves `[3, 2]`, because each removal shifts the next element into the slot you just checked. Loop backwards, use `removeIf`, or use `Iterator.remove()`. In a for-each, removal throws `ConcurrentModificationException`, except when you remove the second-to-last element, which silently ends the loop.
- **`list.remove(1)` vs `list.remove(Integer.valueOf(1))`:** the first removes **index** 1, the second removes the **value** 1.
- **Several loop variables:** `for (int i = 0, j = n - 1; i < j; i++, j--)` is legal and is the two-pointer shape (Day 14).
- **Floating-point counters:** `for (double d = 0; d != 1.0; d += 0.1)` never ends. Count with an int and compute `d = i / 10.0`.
- **`do-while` needs a `;`** after `while (...)`, and its body always runs once, even when the condition is false from the start.

- **`continue` in a `while` loop can skip the update:** `while (i < 10) { if (i % 2 == 0) continue; i++; }` never ends once i is even, because `i++` is skipped. In a `for` loop the update still runs after `continue`.
- **`break` inside a `switch` inside a loop** leaves only the switch, not the loop. Use a label (`break outer;`) to leave the loop.
- **Changing the loop variable inside the body** (`i += 2` inside a `for` that also does `i++`) makes the round count hard to predict; change it in one place only.
- **`i++` vs `++i` in the update part** makes no difference there; it only matters when the value is used in the same expression.
- **Looping over characters:** `for (char c = 'a'; c <= 'z'; c++)` works because a `char` is a small number.
- **The same variable name in an inner loop** (`for (int i...) { for (int i...) }`) is a compile error; use `j` for the inner loop.

## 13. Interview questions with answers
> **In one line:** short questions an interviewer asks about loops, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Difference between `while` and `do-while`?** `while` checks first (may run zero times); `do-while` runs the body once before checking.
2. **`break` vs `continue`?** `break` exits the loop; `continue` skips to the next iteration.
3. **How to exit nested loops at once?** A labeled `break outer;`, a flag variable, or move the loops into a method and `return`.
4. **Can you modify the array element in for-each?** For primitives, no (you change a copy). For objects you can change their fields, but not replace the element.
5. **What is the time complexity of two nested loops of n?** O(n²). If the inner loop halves each time, O(n log n).
6. **How do you write an infinite loop?** `while (true)` or `for (;;)`.
7. **Which parts of a `for` header are optional?** All three: `for (;;)` is legal.
8. **What happens if you remove from an `ArrayList` inside for-each?** Usually `ConcurrentModificationException`. Use `iterator.remove()` or `list.removeIf(...)`.
9. **Why does `for (double d = 0; d != 1.0; d += 0.1)` never stop?** 0.1 isn't exact in binary, so `d` never equals 1.0 exactly. Use `<` or integer counters.
10. **Sum of 1..n without a loop?** `n * (n + 1) / 2` (O(1)); watch overflow, use `long`.

11. **Why is `continue` dangerous in a `while` loop?** If the update (`i++`) comes after the `continue`, it is skipped and the loop may never end; in a `for` loop the update always runs.
12. **What does `break` do inside a `switch` that sits inside a loop?** It leaves only the `switch`; the loop keeps going. Use a labelled `break` to leave the loop.
13. **How many times does `for (int i = 1; i < n; i *= 2)` run?** About log₂ n times (for n = 16: i = 1, 2, 4, 8, so 4 rounds), which is why it is O(log n).
14. **When would you choose `do-while`?** When the body must run at least once before the check, such as showing a menu and asking again until the choice is valid.

## 14. Scenario-based questions
> **In one line:** real work situations where loops decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A nightly job loops over 2 million document IDs and for each one loops over the full list of 2 million processed IDs to skip duplicates. It takes hours. Why and how do you fix it?**
   That's O(n²) ≈ 4 × 10¹² checks. Put processed IDs in a `HashSet` (O(1) lookup), making it O(n). (Hashing is covered on Day 15.)
2. **A WildFly health-check script loops `while (!serverReady())` and pins one CPU core at 100%. What's wrong?**
   It's a busy-wait loop. Add a sleep/backoff between checks (`Thread.sleep(2000)`), a maximum number of attempts, and a timeout so it can't loop forever.
3. **You scan a `server.log` to find the first `OutOfMemoryError` and the loop reads the whole 4 GB file even after finding it. Improve it.**
   `break` as soon as the first match is found. Reading stops early, best case O(1), not always O(n).
4. **A retry loop for calling a remote service sometimes retries forever when the service is down. How should retry loops look?**
   Bounded attempts (`for (int attempt = 1; attempt <= MAX; attempt++)`), exponential backoff (wait 1s, 2s, 4s...), and break on success; log and give up after MAX.
5. **A teammate's report prints 11 rows when there are only 10 records and then crashes. What do you check?**
   Off-by-one: the loop probably uses `i <= list.size()` instead of `<`.
6. **An interviewer asks you to print all pairs from an array of n items and then asks the complexity. What do you say?**
   Nested loops `i` from 0 and `j` from `i+1`: n(n−1)/2 pairs, so O(n²) time, O(1) extra space.

## 15. Practice tasks
> **In one line:** problems to solve on your own so that loops becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Print numbers 1 to 100, but "Fizz" for multiples of 3, "Buzz" for multiples of 5, "FizzBuzz" for both.
2. Reverse a number (1234 → 4321) and check if it's a palindrome.
3. Print the factorial of n (use `long`; when does it overflow?).
4. Print the first 15 Fibonacci numbers.
5. Check if a number is prime (loop only up to √n: why is that enough?).
6. Print a pyramid of stars of height 5.
7. Given an array of response times, print the count of values over 1000 and stop early at the first value over 10,000.

## 15b. How it works inside (built-ins used in this note)
> **In one line:** a for-each loop is turned into an `Iterator` loop by the compiler, and that is where `ConcurrentModificationException` comes from.
>
> **Picture:** a tour guide with a head-count clipboard: if someone joins or leaves the group without telling her, she stops the tour.

_Added 2 Dec 2026. The code is simplified but follows the real JDK logic._

#### for-each over an **array**
The compiler rewrites it into a plain index loop:
```java
for (int m : marks) { ... }                 // what you write
// what the compiler generates:
int[] tmp = marks;                          // copy the reference once
for (int i = 0; i < tmp.length; i++) {      // classic index loop
    int m = tmp[i];                         // m is a COPY of the element
    ...  // the loop body goes here
}
```
That's why `m = m + 5` doesn't change the array: you're changing the copy. O(n), with no extra memory.

#### for-each over a **collection** (`List`, `Set`...)
It becomes an `Iterator` loop:
```java
for (String s : list) { ... }               // what you write
Iterator<String> it = list.iterator();      // what the compiler generates
while (it.hasNext()) {                      // any more elements?
    String s = it.next();                   // take the next one
    ...  // the loop body goes here
}
```
`ArrayList`'s iterator remembers `modCount` (a counter of structural changes) when it's created. Each `next()` checks that the list's modCount hasn't changed; if it has, it throws `ConcurrentModificationException`. This is called "fail-fast." (Quirk: removing the **second-to-last** element doesn't throw, because `hasNext()` returns false first. Don't rely on it.)

#### `Iterator.remove()` / `List.removeIf(pred)`
`it.remove()` deletes the element just returned **and** updates the iterator's expected modCount, so no exception is thrown. `ArrayList.removeIf` marks the elements to delete in one pass, then shifts the survivors left once: O(n) total, versus O(n²) for many single `remove(i)` calls.

#### `String.startsWith(prefix)`
```java
if (prefix.length() > length()) return false;           // too short
for (int i = 0; i < prefix.length(); i++)              // compare the front only
    if (charAt(i) != prefix.charAt(i)) return false;  // first different character: not a prefix
return true;  // the whole prefix matched
```
O(k) for a prefix of length k, **regardless of the string's length**. That's cheaper than `contains` when you know where the word is.

#### `Math.multiplyExact(long a, long b)`
It uses `Math.multiplyHigh` (or a division check) to see whether the true product needs more than 64 bits, and throws `ArithmeticException` if so. O(1).

#### `"*".repeat(k)` (Java 11)
It allocates the final array of length `k × len` once, then copies the pattern in doubling chunks (1, 2, 4, 8 copies...). O(k × len) time, a single allocation.

#### Run it yourself: `Day6Inside.java`
A runnable check of everything in this section: the for-each rewrite, the fail-fast iterator (including its quirk), safe removal, and simple `startsWith` and `repeat` compared with the JDK on 200,000 random cases.
```java
import java.util.*;                                         // ArrayList, Iterator, List

public class Day6Inside {                                   // what for-each, startsWith and repeat do inside
    static boolean myStartsWith(String s, String prefix) {  // compare only the front
        if (prefix.length() > s.length()) return false;     // prefix longer than the text: impossible
        for (int i = 0; i < prefix.length(); i++)           // walk the prefix only
            if (s.charAt(i) != prefix.charAt(i)) return false; // first difference: not a prefix
        return true;                                        // every prefix char matched
    }

    static String myRepeat(String p, int k) {               // p written k times, with doubling copies
        if (k == 0 || p.isEmpty()) return "";               // nothing to build
        char[] out = new char[p.length() * k];              // one allocation of the final size
        p.getChars(0, p.length(), out, 0);                  // first copy
        int filled = p.length();                            // chars written so far
        while (filled < out.length) {                       // until full
            int n = Math.min(filled, out.length - filled);  // copy what we have, but not past the end
            System.arraycopy(out, 0, out, filled, n);       // 1 copy -> 2 -> 4 -> 8 ...
            filled += n;                                    // grown
        }
        return new String(out);                             // freeze into a String
    }

    static String tryRemoveDuringForEach(String victim) {   // remove inside for-each and report what happens
        List<String> list = new ArrayList<>(List.of("a", "b", "c", "d")); // a fresh, changeable list
        try {  // code that might throw
            for (String s : list)                           // really an Iterator loop
                if (s.equals(victim)) list.remove(s);       // structural change behind the iterator's back
            return "no exception, list=" + list;            // the loop ended quietly
        } catch (ConcurrentModificationException e) {       // the iterator noticed modCount changed
            return "ConcurrentModificationException";       // the usual outcome
        }
    }

    public static void main(String[] args) {  // the program starts here
        int[] marks = {50, 60, 70};                         // an array
        for (int m : marks) m = m + 5;                      // changes the copy only
        System.out.println(Arrays.toString(marks));         // [50, 60, 70], unchanged
        int[] tmp = marks;                                  // what the compiler generates...
        for (int i = 0; i < tmp.length; i++) {              // ...a plain index loop
            int m = tmp[i];                                 // m is a copy
            tmp[i] = m + 5;                                 // writing through the index DOES change it
        }
        System.out.println(Arrays.toString(marks));         // [55, 65, 75]

        for (String v : List.of("a", "b", "c", "d"))        // remove each element in turn
            System.out.println("remove " + v + ": " + tryRemoveDuringForEach(v)); // only "c" (second-to-last) is quiet

        List<Integer> nums = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6)); // numbers to filter
        Iterator<Integer> it = nums.iterator();             // explicit iterator
        while (it.hasNext())                                // any left?
            if (it.next() % 2 == 0) it.remove();            // safe removal: the iterator updates its expected count
        System.out.println(nums);                           // [1, 3, 5]

        int bad = 0;                                        // disagreements with the JDK
        Random rnd = new Random(5);                         // fixed seed
        for (int t = 0; t < 200_000; t++) {                 // random strings over a tiny alphabet
            String s = randomWord(rnd, rnd.nextInt(6));     // text, length 0..5
            String p = randomWord(rnd, rnd.nextInt(4));     // prefix, length 0..3
            if (myStartsWith(s, p) != s.startsWith(p)) bad++; // must agree
            int k = rnd.nextInt(10);                        // repeat count 0..9
            if (!myRepeat(p, k).equals(p.repeat(k))) bad++; // must agree
        }
        System.out.println("mismatches: " + bad);           // expect 0

        List<Integer> big1 = new ArrayList<>(), big2;       // timing: removeIf vs remove(i)
        for (int i = 0; i < 200_000; i++) big1.add(i);      // 200,000 numbers
        big2 = new ArrayList<>(big1);                       // identical copy
        long t0 = System.nanoTime();                        // start the clock
        for (int i = big1.size() - 1; i >= 0; i--)          // backwards so indexes stay valid
            if (big1.get(i) % 2 == 0) big1.remove(i);       // each remove shifts the tail: O(n) each
        long t1 = System.nanoTime();                        // middle
        big2.removeIf(x -> x % 2 == 0);                     // one pass plus one shift
        long t2 = System.nanoTime();                        // end
        System.out.println(big1.equals(big2) + " remove(i): " + (t1 - t0) / 1_000_000 + " ms, removeIf: " + (t2 - t1) / 1_000_000 + " ms");  // same result, very different time
    }

    static String randomWord(Random rnd, int len) {         // letters from {a, b}
        StringBuilder sb = new StringBuilder();             // build it up
        for (int i = 0; i < len; i++) sb.append((char) ('a' + rnd.nextInt(2))); // a or b
        return sb.toString();                               // done
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
[50, 60, 70]
[55, 65, 75]
remove a: ConcurrentModificationException
remove b: ConcurrentModificationException
remove c: no exception, list=[a, b, d]
remove d: ConcurrentModificationException
[1, 3, 5]
mismatches: 0
true remove(i): 326 ms, removeIf: 8 ms
```
**What the output teaches:**
- Removing **"c"** (the second-to-last element) ends the loop quietly. After the removal the size is 3 and the iterator's cursor is 3, so `hasNext()` says false and `next()` never gets a chance to check. Removing the **last** element ("d") *does* throw: the size drops to 3 while the cursor is 4, so `hasNext()` (which tests `cursor != size`) says true and `next()` spots the change.
- Removing every even number from 200,000 items took 326 ms with `remove(i)` and 8 ms with `removeIf` on the box. Each `remove(i)` shifts the whole tail (O(n) per call, O(n²) total). `removeIf` marks the elements, then shifts once (O(n)). Your timings will differ, but the gap will be just as large.

## 15c. Corrections and precision notes
> **In one line:** small corrections and exact facts about loop behaviour.
>
> **Picture:** a red-pen correction in the margin of the notes.

- Section 9 says `for (int i = 0; i < 10; i--)` goes down "forever (well, until int overflow)". To be exact: `i` keeps decreasing until it passes `Integer.MIN_VALUE`, then wraps to `Integer.MAX_VALUE`, which is **not** `< 10`, so the loop ends after about 2.1 billion rounds. That's still a bug, just not truly infinite.
- Section 6 says removing from a list during for-each "throws `ConcurrentModificationException`". That's usually true, but removing the **second-to-last** element ends the loop quietly instead (see 15b). Either way, use `removeIf` or `Iterator.remove()`.

## 15d. More scenario-based questions
> **In one line:** real work situations where loops decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A health-check loop `while (!service.isUp()) { }` pins one CPU core at 100% during deployments. Fix it.**
   It's a busy-wait. Sleep between checks (`Thread.sleep(500)`), add a maximum number of attempts or a deadline, and log each failure.
8. **A loop over 100,000 orders with `for (int i = 0; i < orders.size(); i++) orders.get(i)` takes minutes. `orders` turned out to be a `LinkedList`. Why?**
   `LinkedList.get(i)` walks from the head every time, so that's O(n²). Use for-each (an iterator) or switch to `ArrayList`.
9. **A batch loop processes 1 million records and builds a report with `report += line + "\n"`. It slows down more and more. Why?**
   Each `+=` copies the whole report String, so the total is O(n²) characters copied. Use one `StringBuilder`.
10. **A retry loop `for (int i = 0; i <= MAX_RETRIES; i++)` makes 4 attempts when `MAX_RETRIES = 3`. Is that a bug?**
    It depends on the meaning: 1 try plus 3 retries = 4 is correct, but if MAX means total attempts, use `<`. Name variables so the meaning is clear (`maxAttempts`), and test the boundary.

**Practice:** solve [day-06-practice-problems.md](day-06-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15e. Step-by-step loop traces you can run (verified on JDK 21)
> **In one line:** seven small loops that print their state after every round, so you can watch the counter change.
>
> **Picture:** a step counter on your wrist: after every lap it shows the new total.

Seven loops that print their state after every round. Trace each one on paper first (the table below), then compare with the real output.

| Trace | Question to answer first | Answer |
|---|---|---|
| 1 | how many rounds for 4821? | 4 (482, 48, 4, 0) |
| 2 | balance after month 7? | 1948, still below 2000, so month 8 is needed |
| 3 | which numbers print? | 1, 3, 5, 7; the loop stops at 9 |
| 4 | what prints before `break outer`? | `00` and `10` |
| 5 | how often does the do-while body run? | once |
| 6 | how many inner rounds in total for 3 rows? | 1 + 2 + 3 = 6 |
| 7 | how many doublings below 16? | 4 |

```java
public class Day6Trace {                                       // prints every round of six loops
    public static void main(String[] args) {                   // run all traces
        System.out.println("1) count the digits of 4821");     // trace 1: while
        int number = 4821, digits = 0;                         // input and counter
        while (number > 0) {                                   // test before each round
            number = number / 10; digits++;                    // drop the last digit, count it
            System.out.println("  round " + digits + ": number = " + number); // state after the round
        }
        System.out.println("  digits = " + digits);            // 4
        System.out.println("2) money doubling at 10% a month"); // trace 2: while with integer division
        int balance = 1000, months = 0;                        // start values
        while (balance < 2000) {                               // stop once doubled
            balance += balance / 10; months++;                 // add 10% (rounded down), count the month
            System.out.println("  month " + months + ": balance = " + balance); // state
        }
        System.out.println("3) continue and break");           // trace 3
        for (int i = 1; i <= 10; i++) {                        // i = 1..10
            if (i % 2 == 0) { System.out.println("  i = " + i + ": even, continue"); continue; } // skip evens
            if (i > 7) { System.out.println("  i = " + i + ": > 7, break"); break; }            // stop
            System.out.println("  i = " + i + ": printed");    // the body's real work
        }
        System.out.println("4) labelled continue and break");  // trace 4
        outer:                                                 // label for the outer loop
        for (int i = 0; i < 3; i++) {                          // i = 0, 1, 2
            for (int j = 0; j < 3; j++) {                      // j = 0, 1, 2
                if (j == 1) { System.out.println("  i=" + i + " j=1: continue outer"); continue outer; } // next i
                if (i == 2) { System.out.println("  i=2 j=" + j + ": break outer"); break outer; }       // leave both
                System.out.println("  i=" + i + " j=" + j + ": printed " + i + "" + j); // the body
            }
        }
        System.out.println("5) do-while with a false condition"); // trace 5
        int x = 100, runs = 0;                                 // condition x < 10 is false from the start
        do { runs++; System.out.println("  body ran, runs = " + runs); } while (x < 10); // tested after the body
        System.out.println("6) nested loops: a triangle");     // trace 6
        for (int row = 1; row <= 3; row++) {                   // 3 rows
            StringBuilder line = new StringBuilder();          // build the row
            for (int star = 1; star <= row; star++) line.append("* "); // row stars
            System.out.println("  row " + row + " (" + row + " inner rounds): " + line.toString().trim()); // the row
        }
        System.out.println("7) counting rounds of i *= 2 below 16"); // trace 7: logarithmic
        int steps = 0;                                         // rounds
        for (int i = 1; i < 16; i *= 2) { steps++; System.out.println("  i = " + i + " -> step " + steps); } // 1, 2, 4, 8
    }
}
```
```text
1) count the digits of 4821
  round 1: number = 482
  round 2: number = 48
  round 3: number = 4
  round 4: number = 0
  digits = 4
2) money doubling at 10% a month
  month 1: balance = 1100
  month 2: balance = 1210
  month 3: balance = 1331
  month 4: balance = 1464
  month 5: balance = 1610
  month 6: balance = 1771
  month 7: balance = 1948
  month 8: balance = 2142
3) continue and break
  i = 1: printed
  i = 2: even, continue
  i = 3: printed
  i = 4: even, continue
  i = 5: printed
  i = 6: even, continue
  i = 7: printed
  i = 8: even, continue
  i = 9: > 7, break
4) labelled continue and break
  i=0 j=0: printed 00
  i=0 j=1: continue outer
  i=1 j=0: printed 10
  i=1 j=1: continue outer
  i=2 j=0: break outer
5) do-while with a false condition
  body ran, runs = 1
6) nested loops: a triangle
  row 1 (1 inner rounds): *
  row 2 (2 inner rounds): * *
  row 3 (3 inner rounds): * * *
7) counting rounds of i *= 2 below 16
  i = 1 -> step 1
  i = 2 -> step 2
  i = 4 -> step 3
  i = 8 -> step 4
```
**What each trace teaches:**
1. The `while` test runs **before** each round; when number reaches 0 the test fails and the loop ends.
2. `balance / 10` is integer division, so 1331 / 10 adds 133, not 133.1; that is why the answer is 8 months, not exactly 7.27.
3. `continue` skips to the next round (the update `i++` still runs in a `for`); `break` ends the whole loop.
4. `continue outer` jumps to the outer loop's next round; `break outer` leaves both loops.
5. A `do-while` body always runs once, because the test comes after it.
6. Nested loops multiply: row r has r inner rounds, so n rows cost 1 + 2 + … + n = n(n + 1)/2 rounds, which is O(n²).
7. Doubling reaches 16 in 4 steps: loops that double or halve are O(log n).

## 15f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used today, written as a few lines of plain Java, with its cost.
>
> **Picture:** opening a toolbox and finding that every power tool is just a simple hand tool with a motor.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `System.out.print(x)` / `println(x)` | writes x (println adds a newline) | turn x into text, write each character | O(length) | O(length) |
| `System.out.printf("%3d", v)` | v right-aligned in at least 3 characters | spaces in front of the digits up to width 3 (program below) | O(digits) | O(digits) |
| `s.startsWith(p)` | does s begin with p? | compare the first `p.length()` characters (section 15b) | O(length of p) | O(1) |
| `Arrays.toString(a)` | `[1, 2, 3]` text for an array | a `StringBuilder` with brackets and commas (program below) | O(n) | O(n) |
| `List.of(...)` | a fixed, unchangeable list | an array wrapped so that `add` and `remove` throw | O(n) | O(n) |
| `list.iterator()`, `hasNext()`, `next()` | walk a list one element at a time | an index plus "is index < size?" plus "return element, index++" | O(1) each | O(1) |
| `it.remove()` | removes the element just returned | `list.remove(index - 1)` and fix the expected count | O(n) for `ArrayList` (shifts the tail) | O(1) |
| `list.remove(i)` | removes by position | shift every later element one slot left | O(n − i) | O(1) |
| `list.removeIf(test)` | removes every matching element | one pass that packs the kept elements to the front, then cut the tail (program below) | O(n) | O(1) |
| `Math.min(a, b)` | the smaller value | `a <= b ? a : b` | O(1) | O(1) |
| `System.nanoTime()` | a clock reading for measuring durations | asks the operating system's high-resolution timer | O(1) | O(1) |
| `s.repeat(k)` | s written k times | copy, then double the copied part (section 15b) | O(length × k) | O(length × k) |

The hand-made versions below are compared with the JDK on 20,000 random cases, and three surprises are shown.

```java
import java.util.*;                                            // Arrays, List, ArrayList, Iterator, Random

public class Day6Builtins {                                    // hand-made versions of the built-ins used on Day 6
    static String myToString(int[] a) {                        // Arrays.toString(int[])
        if (a == null) return "null";                          // the JDK prints null
        StringBuilder sb = new StringBuilder("[");             // opening bracket
        for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(", "); sb.append(a[i]); } // comma-separated
        return sb.append(']').toString();                      // closing bracket
    }
    static String myPad3(int v) {                              // String.format("%3d", v)
        String s = String.valueOf(v);                          // the digits
        return " ".repeat(Math.max(0, 3 - s.length())) + s;    // spaces in front up to width 3
    }
    static void myRemoveIf(List<Integer> list) {               // list.removeIf(x -> x % 2 == 0), one pass
        int w = 0;                                             // next slot to keep an element in
        for (int r = 0; r < list.size(); r++)                  // read every element once
            if (list.get(r) % 2 != 0) list.set(w++, list.get(r)); // keep odd numbers, packed to the front
        while (list.size() > w) list.remove(list.size() - 1);  // drop the leftover tail (cheap: from the end)
    }
    static int myMin(int a, int b) { return a <= b ? a : b; }  // Math.min for ints
    public static void main(String[] args) {                   // compare with the JDK
        Random r = new Random(6); int bad = 0;                 // fixed seed, mismatch counter
        for (int t = 0; t < 20_000; t++) {                     // random cases
            int[] a = new int[r.nextInt(6)];                   // length 0..5
            for (int i = 0; i < a.length; i++) a[i] = r.nextInt(2001) - 1000; // values -1000..1000
            if (!myToString(a).equals(Arrays.toString(a))) bad++; // toString
            int v = r.nextInt(20001) - 10000;                  // a number for padding
            if (!myPad3(v).equals(String.format("%3d", v))) bad++; // width-3 formatting
            List<Integer> l1 = new ArrayList<>(), l2;          // two equal lists
            for (int x : a) l1.add(x);                         // copy the values in
            l2 = new ArrayList<>(l1);                          // identical copy
            myRemoveIf(l1); l2.removeIf(x -> x % 2 == 0);      // both remove even numbers
            if (!l1.equals(l2)) bad++;                         // must agree
            int p = r.nextInt(), q = r.nextInt();              // any two ints
            if (myMin(p, q) != Math.min(p, q)) bad++;          // min
        }
        System.out.println("mismatches: " + bad);              // expect 0
        List<String> fixed = List.of("a", "b");                // List.of gives an unchangeable list
        try { fixed.add("c"); } catch (UnsupportedOperationException e) { System.out.println("List.of(...).add -> UnsupportedOperationException"); } // cannot grow
        Iterator<String> it = new ArrayList<>(fixed).iterator(); // an iterator over a changeable copy
        System.out.println(it.hasNext() + " " + it.next() + " " + it.next() + " " + it.hasNext()); // true a b false
        try { it.next(); } catch (NoSuchElementException e) { System.out.println("next() past the end -> NoSuchElementException"); } // no more elements
        System.out.println("[" + String.format("%3d", 7) + "][" + String.format("%3d", 1234) + "]"); // width is a minimum, never cuts
    }
}
```
```text
mismatches: 0
List.of(...).add -> UnsupportedOperationException
true a b false
next() past the end -> NoSuchElementException
[  7][1234]
```
**What the output teaches:**
- `Arrays.toString`, `%3d`, `removeIf` and `Math.min` are short loops you could write yourself; the program proves the simple versions give the same answers.
- `List.of(...)` lists cannot change: `add` throws `UnsupportedOperationException`. Copy into `new ArrayList<>(...)` first if you need to change it.
- An iterator answers `hasNext()` with `false` at the end, and `next()` past the end throws `NoSuchElementException`.
- `%3d` is a **minimum** width: `1234` is printed in full, never cut.

## 16. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- `for` (count known), `while` (condition, may run 0 times), `do-while` (runs ≥ 1 time, ends with `;`), for-each (every element, no index).
- `break` exits; `continue` skips this round; labels exit outer loops.
- Watch off-by-one: arrays go `0` to `length - 1`, so use `i < length`.
- One loop O(n); nested O(n²); doubling/halving O(log n).
- Every loop needs a way to end; bounded retries with backoff in real systems.

**Next:** Methods, the way to name and reuse a block of code.

## 17. Live lesson recap (taught 2026-12-06)
> **In one line:** today's 30-minute live lesson walked through one idea, a loop is "repeat while the condition is true", using a for loop and a while loop on the same digit problem.

**Homework still open before this lesson:** Day 4 (Problem 1 Full Name and Age, Problem 3 Sum, Min, Max) and Day 5 (Grade Card, Days in a Month, and the WARN fall-through scenario). Review these first when Vignesh pastes code.

**Model answer for the Day 5 scenario (switch fall-through):** `case "WARN": count++;` has no `break`, so after counting a WARN the code falls through into `case "ERROR": alert();` and pages on-call. Fix: add `break;` after `count++`, or use the arrow form `case "WARN" -> count++; case "ERROR" -> alert();`, which never falls through.

**Taught today**
1. The three parts of a `for` loop (start; check; update) as a "lap counter on a running track".
2. Dry run of `for (int i = 1; i <= 5; i++) sum += i;` row by row (i, sum): (1,1) (2,3) (3,6) (4,10) (5,15), then i = 6 fails the check.
3. `while` for "unknown number of rounds": counting digits of 4096 with `n /= 10` until `n == 0` (rounds: 409, 40, 4, 0 → 4 digits). Edge case: n = 0 has 1 digit, so a plain while loop prints 0 unless handled (do-while fixes it).
4. Off-by-one rule: `i < n` runs n times from 0; `i <= n` runs n times from 1. Mixing them gives one round too many or too few.
5. Complexity: one loop over n items is O(n) time; a loop that divides by 10 runs about log₁₀(n) rounds, O(log n); O(1) extra space for both.

**Practice set for today:** Problem 1 (Sum 1 to N, loop vs formula) and Problem 3 (Reverse and Palindrome Number) from `day-06-practice-problems.md`.

**Scenario asked today:** a WildFly health-check script uses `while (!serverReady()) { }` and pins one CPU core at 100% for minutes, and when the server never starts the script never ends. Model answer: it is a busy-wait. Sleep between checks (`Thread.sleep(2000)`), cap the attempts with a bounded `for (int attempt = 1; attempt <= 30; attempt++)`, `break` on success, and log a clear failure after the last attempt; optionally grow the wait (2s, 4s, 8s) as backoff.
