# Day 5: Making Decisions (if, else, switch)

## 1. Simple explanation
> **In one line:** `if` and `switch` let a program choose which steps to run, based on a true/false question.
>
> **Picture:** a railway point: the train (the program) goes down one track or the other, depending on how the lever is set (the condition).

Programs often need to choose: "if it's raining, take an umbrella, otherwise wear sunglasses". In Java, `if` / `else` and `switch` let the program pick which lines to run based on a **condition** (a question whose answer is `true` or `false`).

**Child-level picture:** a road with a fork. A signboard asks "Are you going to school?" Yes → go left. No → go right. The program reaches the fork, checks the sign (condition), and takes one road only.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Condition** | An expression that is `true` or `false`: `age >= 18` |
| **Branch** | One of the possible paths the code can take |
| **Block** | Lines grouped inside `{ }` that run together |
| **Control flow** | The order in which statements actually run |
| **Nested** | One `if` placed inside another |
| **Guard clause** | An early `return` that handles a bad case first, so the main code isn't deeply nested |
| **Fall-through** | In an old-style `switch`, running into the next `case` because there was no `break` |
| **Switch expression** | Java 14+ `switch` that *returns a value*, using `->` arrows |
| **Exhaustive** | Covers every possible value, so no input is left without a branch (example: an enum switch expression with all three levels) |
| **Guard (`when`)** | An extra condition attached to a pattern case (example: `case Integer i when i > 40 ->`) |
| **Short-circuit** | Stopping the evaluation of a condition as soon as the answer is known (example: in `s != null && s.isEmpty()`, a `null` s stops the check at the first part) |

### More words used in this note
Every other word that appears below, explained the first time you might need it.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Statement** | One complete instruction; it does something but gives no value back | `System.out.println("hi");` |
| **Expression** | A piece of code that produces a value | `marks >= 40` gives `true` or `false` |
| **`boolean`** | The type with only two values, `true` and `false` | `boolean isAdmin = false;` |
| **Relational operator** | Compares two values and gives a boolean: `<`, `<=`, `>`, `>=`, `==`, `!=` | `age >= 18` |
| **Logical operator** | Joins booleans: `&&` (and), `!` (not), and the "or" operator (two vertical bars) | `loggedIn && isAdmin` |
| **Ternary operator `? :`** | A one-line if-else that gives a value: `condition ? valueIfTrue : valueIfFalse` | `days == 30 ? "medium" : "long"` |
| **Scope** | The region of code where a variable exists; a variable made inside `{ }` disappears at `}` | a variable declared inside an `if` block can't be used after it |
| **Literal** | A value written directly in the code | `38`, `"ERROR"`, `'a'`, `true` |
| **Compile-time constant** | A value the compiler already knows before the program runs; case labels must be these | `case 3:`, `case "WARN":` |
| **Enum** | A type with a fixed list of named values | `enum Status { STARTED, RUNNING, FAILED }` |
| **Ordinal** | An enum value's position in its list, starting at 0 | `Status.FAILED.ordinal()` is 2 |
| **Wrapper class** | An object version of a primitive: `Integer` for `int`, `Boolean` for `boolean` | `Integer n = 5;` |
| **Autoboxing / unboxing** | Java turning a primitive into its wrapper (boxing) or back (unboxing) automatically | `if (flag)` unboxes a `Boolean flag` |
| **`null`** | "No object at all"; calling a method on it throws `NullPointerException` | `String s = null; s.length();` crashes |
| **Hash code** | A number computed from an object's contents, used to find things fast | `"WARN".hashCode()` is 2656902 |
| **Collision** | Two different values that get the same hash code | `"Aa"` and `"BB"` both hash to 2112 |
| **Locale** | Language and country rules for text, such as how to upper-case a letter | `Locale.ROOT` means "fixed, language-neutral rules" |
| **Pattern** | In a pattern switch, a test of the object's type that also gives it a name | `case Integer i ->` |
| **Dominated label** | A case that can never run because an earlier, broader case already catches everything it would | `case Integer i` before `case Integer i when i > 40` |
| **Jump table** | A lookup array of code addresses, so the program jumps straight to the right case (`tableswitch`) | cases 1, 2, 3, 4 |
| **`lookupswitch`** | A sorted list of case values that is searched (binary search) when the values are far apart | cases 1, 100, 5000 |
| **Bytecode** | The instructions `javac` produces and the JVM runs | `tableswitch` is one bytecode instruction |

## 3. `if`, `if-else`, `else-if` ladder
> **In one line:** Java checks the conditions from top to bottom and runs the first branch that is true, and only that one.
>
> **Picture:** a hotel lift that stops at the first floor where someone pressed the button.

```java
int temperature = 38;  // today's temperature in °C
if (temperature > 35) {                 // only runs when the condition is true
    System.out.println("Very hot, drink water");  // the action for a hot day
}

int marks = 67;  // marks out of 100
if (marks >= 40) {                      // two-way choice
    System.out.println("Pass");  // runs when marks >= 40 is true
} else {  // otherwise...
    System.out.println("Fail");  // ...runs when the condition is false
}

if (marks >= 90) {                      // ladder: checked top to bottom, first true branch wins
    System.out.println("Grade A");  // 90 or more
} else if (marks >= 75) {  // checked only if the line above was false
    System.out.println("Grade B");  // 75 to 89
} else if (marks >= 60) {  // checked only if both lines above were false
    System.out.println("Grade C");      // 67 lands here; the rest are skipped
} else {  // none of the above was true
    System.out.println("Grade D");      // runs only if nothing above was true
}
```
**Order matters:** if you checked `marks >= 60` first, a 95 would get "C". Put the most specific/strict condition first.

**Dry run: grade ladder with `score = 85`** (strictest condition first)

| Step | Condition | Result | Action |
|---|---|---|---|
| 1 | `score >= 90` | false | try the next |
| 2 | `score >= 80` | **true** | grade = "B", skip the rest |
| 3 | `score >= 60` | not checked | |

Wrong order: `score >= 60 ? "C" : score >= 80 ? "B" : "A"` gives **"C"** for 85, because the broad condition wins first.

## 4. Nested if and guard clauses
> **In one line:** deal with the bad cases first and `return` early (guard clauses), so the main path stays flat and readable.
>
> **Picture:** an airport: check passport, then ticket, then bag, sending people away at each check instead of opening doors inside doors.

```java
boolean loggedIn = true;  // the user has signed in
boolean isAdmin = false;  // but is not an admin
if (loggedIn) {                          // nested: an if inside an if
    if (isAdmin) {  // inner question, asked only for logged-in users
        System.out.println("Admin panel");  // logged in and admin
    } else {  // logged in but not admin
        System.out.println("User dashboard");  // normal user page
    }
} else {  // not logged in at all
    System.out.println("Please log in");  // ask them to sign in
}
// Same logic, flatter and easier to read using && and early exits:
if (!loggedIn) System.out.println("Please log in");  // bad case first
else if (isAdmin) System.out.println("Admin panel");  // then the special case
else System.out.println("User dashboard");  // everything else
```
In methods, prefer **guard clauses**:
```java
public class Guard {  // a small runnable demo of guard clauses
    static String process(String fileName) {  // returns a message instead of nesting ifs
        if (fileName == null) return "error: no file";            // handle bad case first, leave early
        if (!fileName.endsWith(".pdf")) return "error: not a PDF";  // second guard: wrong file type
        return "processing " + fileName;                           // happy path stays un-nested
    }
    public static void main(String[] args) {  // program starts here
        System.out.println(process(null));  // no file: first guard fires
        System.out.println(process("invoice.txt"));  // wrong type: second guard fires
        System.out.println(process("invoice.pdf"));  // passes both guards: happy path
    }
}
```

## 5. Braces and the dangling-else trap
> **In one line:** always use `{ }`: without them only one statement belongs to the `if`, and `else` attaches to the nearest `if`.
>
> **Picture:** a gate that only lets the first person in the queue through: everyone after them is outside, even if they look like part of the group.

Without `{ }`, `if` controls **only the next one statement**.
```java
int x = 5;  // a small number
if (x > 10)  // no braces: only the NEXT statement belongs to this if
    System.out.println("big");  // skipped because 5 > 10 is false
    System.out.println("this ALWAYS prints, indentation lies!"); // not part of the if
int a = 5, b = 1;  // two test values
if (a > 3)  // outer if, no braces
    if (b > 3)  // inner if, no braces
        System.out.println("both big");  // skipped because b > 3 is false
else                                     // belongs to the NEAREST if (b > 3), not a > 3
    System.out.println("dangling else runs: a>3 but b<=3");  // printed: the else paired with the inner if
```
Rule: always use braces, even for one line.

## 6. Classic `switch` statement
> **In one line:** `switch` jumps straight to the matching `case`, and without `break` it keeps running into the next cases.
>
> **Picture:** a lift that opens at your floor but, without a `break`, keeps stopping at every floor below too.

Use `switch` when one value is compared against many fixed options.
```java
int day = 3;  // 3 means Wednesday here
switch (day) {                              // value being checked
    case 1:  // compared with day: 1 == 3? no
        System.out.println("Monday");  // not reached
        break;                              // leave the switch
    case 2:  // 2 == 3? no
        System.out.println("Tuesday");  // not reached
        break;  // not reached
    case 3:  // 3 == 3? yes, jump here
        System.out.println("Wednesday");    // 3 matches here
        break;  // leave the switch now
    case 6:  // no statements and no break: falls into case 7
    case 7:                                 // grouping: 6 and 7 share code
        System.out.println("Weekend");  // shared by 6 and 7
        break;  // leave the switch
    default:                                // like the final else
        System.out.println("Another weekday");  // any other number
}
```
**Fall-through** (forgetting `break`):
```java
int level = 2;  // the value we switch on
switch (level) {  // jump to the matching case
    case 1: System.out.println("level 1");  // 1 is not 2: skipped
    case 2: System.out.println("level 2");  // match: starts here...
    case 3: System.out.println("level 3");  // ...and falls into the next case too!
    default: System.out.println("default"); // ...and this one
}
```
Prints `level 2`, `level 3`, `default`.

**Allowed switch types:** `byte`, `short`, `char`, `int` (and their wrappers), `String` (Java 7+), `enum`, and since Java 21 any object type with **pattern matching**. **Not allowed** (classic): `long`, `float`, `double`, `boolean`. Case labels must be compile-time constants and unique.

**Dry run: classic switch with `day = 2` and a missing `break`**

```java
switch (day) {  // in this dry run day = 2
    case 1: System.out.println("Mon");  // 1 is not 2: skipped
    case 2: System.out.println("Tue");      // jumps here
    case 3: System.out.println("Wed"); break;  // reached by fall-through: prints Wed, then break leaves
    default: System.out.println("Other");  // not reached: the break above left the switch
}
```

| Step | Line | Matches? | Printed | Why it continues |
|---|---|---|---|---|
| 1 | `case 1:` | no, skipped | | jump target is `case 2` |
| 2 | `case 2:` | **yes** | `Tue` | no `break` |
| 3 | `case 3:` | (not checked again) | `Wed` | fall-through runs the next case's code |
| 4 | `break;` | | | leaves the switch, so `default` is not run |

## 7. Modern switch (Java 14+): arrows and expressions
> **In one line:** arrow cases (`->`) never fall through, and a switch expression hands back a value.
>
> **Picture:** a vending machine: press B2 and exactly one snack comes out, nothing else.

```java
String level = "ERROR";  // the value to route
switch (level) {                               // arrow form: no fall-through, no break needed
    case "INFO", "DEBUG" -> System.out.println("ignore");  // two labels share one arrow; no fall-through
    case "WARN" -> System.out.println("watch");  // exactly one label
    case "ERROR", "FATAL" -> System.out.println("alert the team");  // this one matches "ERROR"
    default -> System.out.println("unknown level");  // anything else
}
int month = 2;  // February
int days = switch (month) {                    // switch EXPRESSION: produces a value
    case 4, 6, 9, 11 -> 30;  // the arrow's value becomes the result
    case 2 -> 28;  // February (ignoring leap years here)
    default -> 31;  // every other month
};
System.out.println("days = " + days);  // prints days = 28
String size = switch (days) {  // a switch expression that produces a String
    case 28 -> "short";  // 28 days
    default -> {                               // a block needs 'yield' to give back the value
        String s = days == 30 ? "medium" : "long";  // a block may contain normal statements
        yield s;  // yield hands the value back to the switch expression
    }
};
System.out.println(size);  // prints short
```
A switch *expression* must be **exhaustive**: every possible value must be covered (usually via `default`), otherwise it won't compile.

## 8. Pattern matching switch (Java 21)
> **In one line:** since Java 21, `switch` can branch on the object's type and on extra `when` conditions.
>
> **Picture:** a parcel-sorting machine that looks at the shape of each parcel (its type) and its weight (the `when` guard).

```java
Object value = 42;  // the static type is Object, the real object is an Integer
String described = switch (value) {  // pattern switch: tests the real type
    case null -> "nothing";                          // switch can now handle null explicitly
    case Integer i when i > 100 -> "big number " + i; // 'when' adds an extra condition (guard)
    case Integer i -> "number " + i;  // matches: binds i to the Integer 42
    case String s -> "text of length " + s.length();  // only for Strings
    default -> "something else";  // required: Object has endless other types
};
System.out.println(described);                        // number 42
```

## 9. Enum with switch (preview of Day 10+)
> **In one line:** switching on an enum lists a fixed set of named values, and the compiler can tell you when you forgot one.
>
> **Picture:** a traffic light with exactly three colours: your code must say what to do for each one.

```java
public class EnumSwitch {  // a runnable enum switch
    enum Status { STARTED, RUNNING, FAILED }              // a fixed set of named values
    public static void main(String[] args) {  // program starts here
        Status s = Status.FAILED;  // pick one constant
        String action = switch (s) {                      // exhaustive: all 3 covered, no default needed
            case STARTED -> "wait";  // one arm per constant
            case RUNNING -> "monitor";  // no default needed when every constant is covered
            case FAILED -> "restart";  // our value lands here
        };
        System.out.println(action);                       // restart
    }
}
```

## 10. if-else vs switch: which one?
> **In one line:** use `switch` for one value against many fixed options, and `if` for ranges and mixed conditions.
>
> **Picture:** a menu with numbered dishes (`switch`) versus a doctor asking several different questions (`if`).

| Use `if-else` when | Use `switch` when |
|---|---|
| Conditions are ranges (`marks >= 90`) | Comparing one value to fixed constants |
| Conditions involve different variables | Many options (5+) of the same variable |
| Complex boolean logic (`a && !b`) | Mapping a value to a result (switch expression) |

Performance: for many integer cases the compiler can generate a jump table (`tableswitch`), close to O(1). An if-else ladder checks conditions one by one, O(k) for k conditions. For a handful of branches the difference is negligible; choose whatever reads best.

## 11. Time and space complexity
> **In one line:** how much time and memory each if-else and switch operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

A single decision is **O(1)**. A ladder of *k* conditions is **O(k)** in the worst case (checked in order), which is still constant for a fixed program. Decisions add no extra memory: **O(1)** space.

## 12. Common mistakes
> **In one line:** the bugs people really make with if-else and switch, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Missing `break` in a classic switch → unexpected fall-through.
- Using `==` to compare Strings in `if` (use `.equals`, or `"ERROR".equals(level)` which is also null-safe). `switch` on a String uses `equals` internally, but throws `NullPointerException` if the value is `null` (unless you add `case null` in Java 21+).
- No braces, then adding a second line that is silently outside the `if`.
- Writing `if (x > 10); { ... }`: the `;` ends the if, so the block always runs.
- Wrong order in an else-if ladder (broad condition first).
- Floating-point equality in a condition (`if (total == 0.3)`).

### Every-corner checklist (run through it before you say "done")
- **Null in conditions:** `Boolean flag = null; if (flag)` throws a `NullPointerException` (unboxing). A switch on a `null` String, Integer or enum throws an NPE even when there is a `default`. Only `case null` (Java 21+) handles it.
- **Assignment in a condition:** `if (b = true)` compiles for a `boolean` and is always true. `if (x = 5)` doesn't compile for an `int`.
- **Strings:** `new String("ERROR") == "ERROR"` is `false`. Use `"ERROR".equals(s)`, which is also safe when `s` is `null`.
- **Which types `switch` accepts:** `int`, `char`, `byte`, `short` (and their wrappers), `String` and enums. A classic `switch` doesn't accept `long`, `float`, `double` or `boolean` (Java 21 pattern switches accept any object type). Case labels must be compile-time constants and can't repeat.
- **`default` placement:** `default` can be written first, but it still runs only when nothing matches. Without `break`, it also falls through into the cases below it.
- **Several labels in one case:** `case 'a', 'b' ->` (Java 14+). With the old style, stack them: `case 'a': case 'b':`.
- **Exhaustiveness:** a switch *expression* must cover every value (add `default`, or list every enum constant). A switch *statement* may skip some, silently.
- **Pattern order:** a broad pattern (`case Integer i`) before a narrower guarded one (`case Integer i when i > 40`) is a compile error ("dominated"). Put the specific case first.
- **Floating-point conditions:** `0.1 + 0.2 == 0.3` is `false`. Compare with a tolerance: `Math.abs(a - b) < 1e-9`.
- **Ranges are inclusive or exclusive on purpose:** decide whether 60 is a pass (`>=`) or not (`>`), and test the exact boundary values (59, 60, 61). Off-by-one bugs live at boundaries.

- **`==` on wrapper objects:** `Integer a = 128, b = 128; if (a == b)` is `false` because only -128..127 are cached. Compare values with `a.equals(b)` or unbox to `int` first (proved in section 15e).
- **`char` vs `String` labels:** `switch (c)` on a `char` needs `case 'A':` (single quotes). `case "A":` is a compile error.
- **Integer division inside a condition:** `if (passed / total > 0.5)` with two `int`s does integer division first, so 3 / 4 is 0 and the test is false. Write `passed * 2 > total` or cast to `double`.
- **`Math.abs` is not always positive:** `Math.abs(Integer.MIN_VALUE)` is still negative, so `if (Math.abs(x) >= 0)` is not always true (proved in section 15e).
- **Nested ternaries:** `a ? b : c ? d : e` is legal but hard to read; past two levels, use an if-else ladder or a switch.
- **Very long ladders:** if the same variable is compared with 5+ constants, a switch (or a `Map` lookup) is clearer and harder to get wrong.

## 13. Interview questions with answers
> **In one line:** short questions an interviewer asks about if-else and switch, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Can `switch` work with `String`? With `long`?** String yes (Java 7+). `long`, `float`, `double`, `boolean` no (except via pattern matching on boxed objects in Java 21).
2. **What is fall-through?** Without `break`, execution continues into the following cases. Arrow-form cases (`->`) never fall through.
3. **Is `default` mandatory?** In a switch statement no. In a switch expression the cases must be exhaustive, which usually means a `default` (not needed for enums/sealed types when every value is covered).
4. **What is `yield`?** It returns a value from a block inside a switch expression.
5. **What happens when you switch on a `null` String?** `NullPointerException` (unless `case null` is present, Java 21+).
6. **Can two cases have the same value?** No, compile error (duplicate case label).
7. **Difference between switch statement and switch expression?** A statement performs actions; an expression evaluates to a value and must be exhaustive.
8. **What is a dangling else?** An ambiguous `else` after nested ifs without braces; Java attaches it to the nearest `if`.
9. **Why write `"ERROR".equals(level)` instead of `level.equals("ERROR")`?** It's null-safe: if `level` is null it returns false instead of throwing NPE.
10. **Can the `default` case be written first?** Yes, its position doesn't matter; it runs only when nothing else matches (but in a classic switch, fall-through from it still applies).

11. **What does "short-circuit" mean for `&&`?** If the left side is `false`, the right side is never evaluated, so `s != null && s.length() > 3` is safe even when `s` is null (traced in section 15d).
12. **Why can't a classic `switch` take a `long`?** The bytecode switch instructions (`tableswitch`, `lookupswitch`) work on `int` keys; `byte`, `short` and `char` widen to `int`, but a `long` could not fit without losing information.
13. **What is the difference between `if (a = b)` and `if (a == b)`?** `=` assigns and gives the assigned value; it only compiles when `a` and `b` are `boolean`, and then it is a bug. `==` compares.
14. **How would you replace a 20-case switch that maps codes to messages?** A `Map<Integer, String>` lookup with `getOrDefault`: data instead of code, easy to extend, and O(1) on average.

## 14. Scenario-based questions
> **In one line:** real work situations where if-else and switch decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A log-level filter written as an old switch alerts on-call for WARN messages too. The code has `case "WARN": count++; case "ERROR": alert();`. Why?**
   Missing `break` after the WARN case causes fall-through into ERROR. Add `break` or use arrow-form cases.
2. **A user's discount code works in testing but causes `NullPointerException` in production at `switch (code)`. Why and fix?**
   Some requests have no code, so `code` is `null`. Check `if (code == null)` before the switch, or use Java 21 `case null ->`.
3. **You're mapping HTTP status codes from a WildFly access log to categories (2xx success, 4xx client error, 5xx server error). switch or if?**
   It's range-based, so `if-else` (`status >= 500`), or a switch on `status / 100` (`case 2 -> "success"; case 4 -> ...; case 5 -> ...`).
4. **A grading function gives everyone above 40 the grade "Pass" even if they scored 95, though there is a branch for distinction. What's likely wrong?**
   The ladder checks `marks >= 40` before `marks >= 75`. Reorder from most restrictive to least restrictive.
5. **Code review: a deeply nested 6-level if/else validates an upload request. How do you improve it?**
   Use guard clauses: check each invalid case first and return/throw early; the happy path stays at the left margin. Consider extracting each check into a method.
6. **A product adds a new enum value `ARCHIVED` to `DocumentStatus`. How can switch help you find every place that needs updating?**
   Use switch *expressions* without `default` over the enum. They must be exhaustive, so adding a value causes compile errors exactly where handling is missing.

## 15. Practice tasks
> **In one line:** problems to solve on your own so that if-else and switch becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Read a number and print whether it's positive, negative or zero.
2. Read three numbers and print the largest (with if-else, then with nested ternary).
3. Read a year and print whether it's a leap year.
4. Read a month number (1-12) and print its name with a switch expression; print "invalid" otherwise.
5. Given an HTTP status code, print "success", "redirect", "client error" or "server error" using `switch (code / 100)`.
6. Simple calculator: read two numbers and an operator (`+ - * /`) and print the result with a switch; handle division by zero.

## 15b. How it works inside (built-ins used in this note)
> **In one line:** a String `switch` is compiled into a `hashCode` jump followed by `equals`, and you can write the same thing by hand.
>
> **Picture:** a library that finds the right shelf by a number on the spine (the hash) and then reads the title to be sure (`equals`).

_Added 2 Dec 2026. The code is simplified but follows the real JDK logic._

#### How `switch` on an `int` runs: `tableswitch` vs `lookupswitch`
**Picture:** a `tableswitch` is a row of numbered lockers, so you walk straight to locker 3. A `lookupswitch` is a sorted phone book, so you search it.
- When the case values are **dense** (1, 2, 3, 4...), javac emits `tableswitch`: an array of jump addresses indexed by `value - min`. That's **O(1)**.
- When they're **sparse** (1, 100, 5000), it emits `lookupswitch`: sorted keys, binary searched, **O(log k)**.
- An if-else ladder is O(k) checks in order. In practice the JIT optimizes all of these, so pick what reads best.
```java
// tableswitch idea
int[] jump = {L1, L2, L3, L4};                    // one slot per case value 1..4
if (v < 1 || v > 4) goto DEFAULT;                 // outside the table
goto jump[v - 1];                                 // straight to the right code
```

#### How `switch` on a `String` runs
The compiler turns it into **two** switches: first on `hashCode()`, then `equals()` to rule out collisions:
```java
String s = word.toUpperCase();                    // the value switched on
int idx = -1;                                     // which case matched
switch (s.hashCode()) {                           // int switch: fast
    case 66247144: if (s.equals("ERROR")) idx = 0; break; // hash match → confirm with equals
    case 2656902:  if (s.equals("WARN"))  idx = 1; break;  // "WARN".hashCode() is 2656902; equals() confirms the match
}
switch (idx) { case 0: ...; case 1: ...; default: ...; }  // the real case bodies
```
- Cost: O(L) to hash the string (cached after the first time) plus O(L) for `equals`. **Null → `NullPointerException`** because `hashCode()` is called on it.

#### How `switch` on an `enum` runs
Each enum constant has an `ordinal()` (0, 1, 2, ...). The compiler builds a small lookup array from ordinal to case number and does a `tableswitch` on it: O(1). That's also why the enum switch must use bare names (`case FAILED`, not `case Status.FAILED`, before Java 21).

#### Pattern-matching `switch` (Java 21)
It compiles to an `invokedynamic` call to `SwitchBootstraps.typeSwitch`, which checks the type labels **in order** (with `instanceof`) and returns the index of the first match; guards (`when`) are evaluated after. Order matters: put specific cases before general ones, or the compiler reports "dominated" labels.

#### `String.equals(other)`
```java
public boolean equals(Object o) {  // simplified idea of String.equals
    if (this == o) return true;                    // same object: done
    if (!(o instanceof String s)) return false;    // not a String at all
    if (length() != s.length()) return false;      // different lengths can't match
    for (int i = 0; i < length(); i++)             // compare character by character
        if (charAt(i) != s.charAt(i)) return false;  // first different character: not equal
    return true;  // every character matched
}
```
O(n) worst case, O(1) when the lengths differ. `equalsIgnoreCase` compares after converting each character's case.

#### `String.toUpperCase()`
It scans for the first character that needs changing. If none do, it returns **the same object** (no copy). Otherwise it builds a new String. O(n) time and space. Use `toUpperCase(Locale.ROOT)` for codes like log levels: in a Turkish locale, `"info".toUpperCase()` becomes `"İNFO"` (dotted capital I), which won't match `"INFO"`!

#### Run it yourself: `Day5Inside.java`
The ideas above as one program: a hand-made "switch on a String" built the way the compiler builds it (hash first, then `equals`), plus simple `equals` and `toUpperCase` checked against the JDK on 100,000 random words, plus the null and locale traps.

**New words:** a **hash code** is a number computed from the text, like a locker number; two different words can land on the same number, which is called a **collision**. An enum's **ordinal** is its position in the list (DEBUG = 0, INFO = 1, ...). **Fall-through** means that without `break`, a classic `case` keeps running into the next case's code.
```java
import java.util.*;                                         // Random, Locale

public class Day5Inside {                                   // what switch, equals and toUpperCase do inside
    static int myStringSwitch(String s) {                   // how the compiler rewrites switch on a String
        int h = s.hashCode();                               // step 1: switch on the int hash (fast jump)
        int idx = -1;                                       // which case matched, -1 = none
        switch (h) {                                        // jump by hash
            case 2112:                                      // "Aa" and "BB" BOTH have hash 2112!
                if (s.equals("Aa")) idx = 0;                // step 2: equals() confirms the real text
                else if (s.equals("BB")) idx = 1;           // same hash, different text
                break;                                      // leave the hash switch
            case 68933:                                     // hash of "ERR" = 69*31*31 + 82*31 + 82
                if (s.equals("ERR")) idx = 2;               // confirm
                break;                                      // leave
        }
        return idx;                                         // step 3: a second switch on idx runs the case body
    }

    static boolean myEquals(String a, Object o) {           // String.equals, simplified
        if (a == o) return true;                            // same object: equal for sure (fast path)
        if (!(o instanceof String b)) return false;         // null or not a String: never equal
        if (a.length() != b.length()) return false;         // different lengths: cheap early exit
        for (int i = 0; i < a.length(); i++)                // compare char by char
            if (a.charAt(i) != b.charAt(i)) return false;   // first difference decides
        return true;                                        // every char matched
    }

    static String myUpperAscii(String s) {                  // toUpperCase for plain English letters
        char[] c = s.toCharArray();                         // a copy we can change
        for (int i = 0; i < c.length; i++)                  // each character
            if (c[i] >= 'a' && c[i] <= 'z') c[i] -= 32;     // 'a' (97) - 32 = 'A' (65)
        return new String(c);                               // a NEW string; the old one is unchanged
    }

    enum Level { DEBUG, INFO, WARN, ERROR }                 // an enum: ordinal() is 0, 1, 2, 3

    public static void main(String[] args) {  // program starts here
        System.out.println("Aa".hashCode() + " " + "BB".hashCode()); // a hash collision: both 2112
        System.out.println(myStringSwitch("Aa") + " " + myStringSwitch("BB") + " " + myStringSwitch("ERR") + " " + myStringSwitch("x"));  // "Aa" and "BB" share a hashCode, equals() tells them apart

        Random rnd = new Random(5);                         // fixed seed
        int bad = 0;                                        // disagreements with the JDK
        for (int t = 0; t < 100_000; t++) {                 // random pairs of short words
            String a = word(rnd), b = rnd.nextInt(3) == 0 ? new String(a) : word(rnd); // sometimes equal text, different object
            if (myEquals(a, b) != a.equals(b)) bad++;       // equals must agree
            if (!myUpperAscii(a).equals(a.toUpperCase(Locale.ROOT))) bad++; // upper-casing must agree for ASCII
        }
        System.out.println("mismatches: " + bad);           // expect 0
        System.out.println(myEquals("hi", null) + " " + "hi".equals(null)); // null is never equal: false false

        System.out.println("title".toUpperCase(Locale.forLanguageTag("tr"))); // Turkish: dotted capital I
        System.out.println("title".toUpperCase(Locale.ROOT));                 // fixed rules: TITLE

        Level lv = Level.WARN;                              // an enum value
        switch (lv) {                                       // compiled as a switch on lv.ordinal()
            case WARN: System.out.println("watch");         // matches, prints watch
            case ERROR: System.out.println("page");         // no break above: FALLS THROUGH and prints page too
                break;                                      // stops here
            default: System.out.println("ignore");          // not reached
        }

        String missing = null;                              // no object
        try {  // try a classic switch with a null String
            switch (missing) { case "x": break; default: break; } // classic switch calls missing.hashCode()
        } catch (NullPointerException e) {  // the switch called hashCode() on null
            System.out.println("classic switch on null -> NullPointerException");  // report what happened
        }
        String result = switch (missing) {                  // Java 21 pattern switch
            case null -> "handled null";                    // an explicit null case
            default -> "other";                             // everything else
        };
        System.out.println(result);                         // handled null
    }

    static String word(Random rnd) {                        // random word of letters, digits and symbols
        StringBuilder sb = new StringBuilder();             // build it
        int len = rnd.nextInt(5);                           // length 0..4
        for (int i = 0; i < len; i++) sb.append("aZq1_ x".charAt(rnd.nextInt(7))); // pick one of 7 chars
        return sb.toString();                               // done
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
2112 2112
0 1 2 -1
mismatches: 0
false false
TİTLE
TITLE
watch
page
classic switch on null -> NullPointerException
handled null
```
**What the output teaches:**
- `"Aa"` and `"BB"` have the same hash code (2112). That's why the compiler's String switch **always** confirms with `equals` after jumping by hash. Never treat equal hash codes as proof of equal text.
- `equals(null)` is simply `false`. It never throws, because `null instanceof String` is false.
- In a Turkish locale, `"title".toUpperCase()` becomes `TİTLE` (capital I with a dot), so an `if (cmd.toUpperCase().equals("TITLE"))` check fails on a Turkish server. Use `toUpperCase(Locale.ROOT)` or `equalsIgnoreCase` for program keywords.
- With no `break` after `case WARN`, the code fell through and also printed `page`. Arrow cases (`case WARN ->`) never fall through.
- A classic `switch` on a null String throws `NullPointerException`, because it calls `hashCode()` first. Java 21's pattern switch can handle it with `case null`.

## 15c. More scenario-based questions
> **In one line:** real work situations where if-else and switch decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **An old classic `switch (status)` has no `default`. After a teammate adds the enum value `PAUSED`, paused jobs silently do nothing. How do you make the compiler catch this next time?**
   Use a switch **expression** over the enum with no `default`. It must be exhaustive, so a new constant is a compile error until someone handles it.
8. **`switch (request.getHeader("X-Env"))` throws `NullPointerException` when the header is missing. Fix it.**
   A String switch calls `hashCode()` on the value. Check for null first (`if (env == null) env = "prod";`), or in Java 21 add `case null ->`.
9. **A log router switches on `level.toUpperCase()`, and it works everywhere except one server in Istanbul, where `info` is never matched. Why?**
   The default locale is Turkish, so `"info".toUpperCase()` gives `"İNFO"` (dotted capital I). Use `toUpperCase(Locale.ROOT)` for machine-readable codes.
10. **A discount method has 6 levels of nested `if`. Every change breaks something. What's your refactor?**
    Guard clauses (early returns) for the special cases, then a flat ladder or a switch. For many rules, a lookup table (`Map`) or a strategy object per rule.

**Practice:** solve [day-05-practice-problems.md](day-05-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15d. Step-by-step dry runs you can run (verified on JDK 21)
> **In one line:** seven small traces that print every decision as it happens, so you can see exactly which test ran and which was skipped.
>
> **Picture:** a referee's notebook: every whistle is written down in order, so nobody has to guess what happened.

Read each trace in the output below the program, line by line, and compare it with the code.

```java
public class Day5Trace {                                       // prints each decision step by step
    static String grade(int marks) {                           // the ladder from section 3
        System.out.println("  marks = " + marks);              // the input
        if (marks >= 90) { System.out.println("  marks >= 90 ? true"); return "A"; } // first test
        System.out.println("  marks >= 90 ? false");           // first test failed
        if (marks >= 75) { System.out.println("  marks >= 75 ? true"); return "B"; } // second test
        System.out.println("  marks >= 75 ? false");           // second test failed
        if (marks >= 60) { System.out.println("  marks >= 60 ? true"); return "C"; } // third test
        System.out.println("  marks >= 60 ? false");           // third test failed
        return "D";                                            // nothing matched
    }
    static boolean longName(String s) {                        // short-circuit &&
        boolean first = s != null;                             // left side
        System.out.println("  s != null ? " + first);          // show it
        if (!first) { System.out.println("  right side skipped (no NullPointerException)"); return false; } // && stops here
        boolean second = s.length() > 3;                       // right side, only when s is not null
        System.out.println("  s.length() > 3 ? " + second);    // show it
        return second;                                         // the whole answer
    }
    static boolean leap(int y) {                               // leap-year ladder, strictest rule first
        if (y % 400 == 0) { System.out.println("  " + y + " % 400 == 0 -> leap"); return true; }      // every 400 years
        if (y % 100 == 0) { System.out.println("  " + y + " % 100 == 0 -> not leap"); return false; } // centuries are not
        if (y % 4 == 0) { System.out.println("  " + y + " % 4 == 0 -> leap"); return true; }          // every 4 years
        System.out.println("  " + y + " not divisible by 4 -> not leap"); return false;               // the rest
    }
    static String size(int days) {                             // switch expression with yield
        return switch (days) {                                 // produces a value
            case 28 -> { System.out.println("  case 28 matched"); yield "short"; } // arrow with a block
            default -> {                                       // anything else
                System.out.println("  default: days == 30 ? " + (days == 30)); // the inner test
                String s = days == 30 ? "medium" : "long";     // ternary picks one of two
                yield s;                                       // hand the value back
            }
        };
    }
    static String describe(Object v) {                         // pattern switch, cases tried top to bottom
        return switch (v) {                                    // Java 21
            case null -> "nothing";                            // tried first
            case Integer i when i > 100 -> "big number " + i;  // type AND guard must both hold
            case Integer i -> "number " + i;                   // any other Integer
            case String s -> "text of length " + s.length();   // Strings
            default -> "something else";                       // everything else
        };
    }
    public static void main(String[] args) {                   // run every trace
        System.out.println("1) grade ladder");                 // trace 1
        System.out.println("  result " + grade(67));           // 67 -> C
        System.out.println("2) short-circuit with null");      // trace 2
        System.out.println("  result " + longName(null));      // false, no crash
        System.out.println("3) short-circuit with \"Ravi\"");  // trace 3
        System.out.println("  result " + longName("Ravi"));    // true
        System.out.println("4) leap years");                   // trace 4
        for (int y : new int[]{2000, 1900, 2024, 2025}) leap(y); // one line each
        System.out.println("5) switch expression with yield"); // trace 5
        System.out.println("  result " + size(28));            // short
        System.out.println("  result " + size(30));            // medium
        System.out.println("  result " + size(31));            // long
        System.out.println("6) pattern switch order");         // trace 6
        for (Object v : new Object[]{null, 500, 42, "hello", 3.5}) System.out.println("  " + v + " -> " + describe(v)); // five inputs
        System.out.println("7) dangling else");                // trace 7
        int a = 5, b = 1;                                      // a > 3, b <= 3
        if (a > 3)                                             // true: go inside
            if (b > 3)                                         // false
                System.out.println("  both big");              // skipped
            else                                               // pairs with the NEAREST if (b > 3)
                System.out.println("  inner else ran: a > 3 but b <= 3"); // printed
    }
}
```
```text
1) grade ladder
  marks = 67
  marks >= 90 ? false
  marks >= 75 ? false
  marks >= 60 ? true
  result C
2) short-circuit with null
  s != null ? false
  right side skipped (no NullPointerException)
  result false
3) short-circuit with "Ravi"
  s != null ? true
  s.length() > 3 ? true
  result true
4) leap years
  2000 % 400 == 0 -> leap
  1900 % 100 == 0 -> not leap
  2024 % 4 == 0 -> leap
  2025 not divisible by 4 -> not leap
5) switch expression with yield
  case 28 matched
  result short
  default: days == 30 ? true
  result medium
  default: days == 30 ? false
  result long
6) pattern switch order
  null -> nothing
  500 -> big number 500
  42 -> number 42
  hello -> text of length 5
  3.5 -> something else
7) dangling else
  inner else ran: a > 3 but b <= 3
```
**What each trace teaches:**
1. The ladder stops at the **first** true test; 67 never reaches the `else`.
2. With `null`, `&&` stops after the left side, so `s.length()` never runs and nothing crashes.
3. With a real name both sides run, left to right.
4. The leap-year rules must go **strictest first**: 1900 is divisible by 4 but is caught earlier by the century rule.
5. A block arm needs `yield`; the ternary inside picks between two values.
6. `500` matches the guarded case, `42` fails the guard and falls to the next `Integer` case, `3.5` (a `Double`) reaches `default`.
7. The indentation of the `else` line does not matter: it belongs to the nearest `if`.

**The same seven traces as a hand dry run** (do it on paper first, then check against the output):

| Trace | Input | Tests evaluated, in order | Result |
|---|---|---|---|
| 1 | 67 | `>= 90` false, `>= 75` false, `>= 60` true | C |
| 2 | null | `s != null` false; right side skipped | false |
| 3 | "Ravi" | `s != null` true, `length() > 3` true (4 > 3) | true |
| 4 | 1900 | `% 400` no, `% 100` yes | not leap |
| 5 | 30 | `case 28` no, default: `days == 30` true | medium |
| 6 | 42 | `null` no, `Integer` and `> 100` no, `Integer` yes | number 42 |
| 7 | a = 5, b = 1 | `a > 3` true, `b > 3` false, nearest `else` | inner else |

## 15e. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used today, written as a few lines of plain Java, with how long it takes and how much memory it needs.
>
> **Picture:** opening a kitchen gadget's box and finding a simple knife and spoon inside that do the same job, only slower to use.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `System.out.println(x)` | turns x into text (`String.valueOf`) and writes it plus a newline | `String t = String.valueOf(x);` then write each character | O(length of the text) | O(length) for the text |
| `s.length()` | number of characters | reads a stored field, no counting | O(1) | O(1) |
| `s.equals(t)` | same characters in the same order? | loop comparing `charAt(i)` (section 15b) | O(n), O(1) if lengths differ | O(1) |
| `s.equalsIgnoreCase(t)` | equal after ignoring case | upper-case both characters, then compare (program below) | O(n) | O(1) |
| `s.endsWith(suffix)` | does s finish with suffix? | compare the last `suffix.length()` characters (program below) | O(length of suffix) | O(1) |
| `s.hashCode()` | a number from the text | `h = 31 * h + c` for each character (program below) | O(n) the first time, then cached O(1) | O(1) |
| `s.toUpperCase(Locale.ROOT)` | capital letters | change `'a'..'z'` by −32 into a new array (section 15b) | O(n) | O(n) new String (same object if nothing changes) |
| `Math.abs(x)` | distance from 0 | `x < 0 ? -x : x` | O(1) | O(1) |
| `Integer.valueOf(n)` (autoboxing) | an `Integer` object for n | return a cached object for −128..127, otherwise `new Integer(n)` | O(1) | O(1); none for cached values |
| `flag.booleanValue()` (unboxing) | the `boolean` inside a `Boolean` | return the stored field; throws `NullPointerException` if `flag` is null | O(1) | O(1) |
| `enumValue.ordinal()` | position in the enum list | return the stored index | O(1) | O(1) |

Run it yourself: the hand-made versions are compared with the JDK on 100,000 random inputs, and three traps are shown.

```java
import java.util.*;                                            // Random, Locale

public class Day5Builtins {                                    // hand-made versions of the built-ins used on Day 5
    static boolean myEndsWith(String s, String suffix) {       // String.endsWith
        int start = s.length() - suffix.length();              // where the suffix would begin
        if (start < 0) return false;                           // suffix longer than s
        for (int i = 0; i < suffix.length(); i++)              // compare the tail
            if (s.charAt(start + i) != suffix.charAt(i)) return false; // first difference
        return true;                                           // whole tail matched
    }
    static int myHash(String s) {                              // String.hashCode
        int h = 0;                                             // start at 0
        for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i); // h = 31*h + next char (int overflow wraps)
        return h;                                              // same formula as the JDK
    }
    static int myAbs(int x) {                                  // Math.abs(int)
        return x < 0 ? -x : x;                                 // note: -Integer.MIN_VALUE overflows back to MIN_VALUE
    }
    static boolean myEqualsIgnoreCaseAscii(String a, String b) { // equalsIgnoreCase for English letters
        if (a.length() != b.length()) return false;            // quick exit
        for (int i = 0; i < a.length(); i++) {                 // each position
            char x = a.charAt(i), y = b.charAt(i);             // the two characters
            if (x >= 'a' && x <= 'z') x -= 32;                 // upper-case x
            if (y >= 'a' && y <= 'z') y -= 32;                 // upper-case y
            if (x != y) return false;                          // still different
        }
        return true;                                           // all matched
    }
    static String word(Random r) {                             // random short word
        StringBuilder sb = new StringBuilder(); int n = r.nextInt(6); // up to 5 characters
        for (int i = 0; i < n; i++) sb.append("aAbB.pdf".charAt(r.nextInt(8))); // a small alphabet makes matches common
        return sb.toString();                                  // the word
    }
    public static void main(String[] args) {                   // compare with the JDK
        Random r = new Random(5); int bad = 0;                 // fixed seed, mismatch counter
        for (int t = 0; t < 100_000; t++) {                    // many random cases
            String a = word(r), b = word(r); int x = r.nextInt(); // random inputs
            if (myEndsWith(a, b) != a.endsWith(b)) bad++;      // endsWith
            if (myHash(a) != a.hashCode()) bad++;              // hashCode
            if (myAbs(x) != Math.abs(x)) bad++;                // abs
            if (myEqualsIgnoreCaseAscii(a, b) != a.equalsIgnoreCase(b)) bad++; // equalsIgnoreCase
        }
        System.out.println("mismatches: " + bad);              // expect 0
        System.out.println(Math.abs(Integer.MIN_VALUE));       // still negative: overflow
        Integer small1 = 127, small2 = 127, big1 = 128, big2 = 128; // autoboxing uses Integer.valueOf
        System.out.println((small1 == small2) + " " + (big1 == big2)); // cached -128..127: true false
        System.out.println(big1.equals(big2));                 // compare values with equals: true
        Boolean flag = null;                                   // a wrapper can be null
        try { if (flag) System.out.println("yes"); }           // unboxing calls flag.booleanValue()
        catch (NullPointerException e) { System.out.println("if (null Boolean) -> NullPointerException"); } // crash
    }
}
```
```text
mismatches: 0
-2147483648
true false
true
if (null Boolean) -> NullPointerException
```
**What the output teaches:**
- The four hand-made methods agree with the JDK on 100,000 random cases, so the "simple equivalent" column is honest.
- `Math.abs(Integer.MIN_VALUE)` is negative: there is no positive int big enough, so the minus sign overflows back. Guard against it when a condition depends on `abs`.
- `==` on two `Integer` objects compares **which object**, not the value: 127 comes from the cache (same object, `true`), 128 does not (`false`). Use `equals`.
- `if (flag)` with a `null` `Boolean` crashes, because Java silently calls `flag.booleanValue()`.

## 16. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- `if` → `else if` → `else`; first true branch wins; strictest condition first.
- Always use braces; `else` binds to the nearest `if`; no `;` after `if (...)`.
- Classic switch: `case X:` + `break`; missing break = fall-through; `default` = else.
- Switch types: int-like, char, String, enum (+ any type with Java 21 patterns). Not long/float/double/boolean.
- Arrow switch `->`: no fall-through; switch expression returns a value, must be exhaustive, `yield` in blocks.
- Strings: `"CONST".equals(var)` is null-safe.

**Next:** Loops, so the program can repeat work without copy-pasting.

---
## Teaching log
- **Taught 5 Dec 2026 (daily lesson, ~30 min):** focus on `if` / `else if` / `else` ladder (order from strictest to loosest), guard clauses, and the arrow `switch` expression (no fall-through, `case 4, 6, 9, 11 -> 30`). Built-ins explained: `String.equals` (null-safe `"CONST".equals(x)` form, O(n) char-by-char) and how `switch` on a String uses `hashCode()` then `equals()`. Reviewed first: Day 4 scenario (helper closing `Scanner(System.in)` closes `System.in` for good; share one Scanner). Still open, no code received: Day 2 Problems 2 and 3, Day 3 Problems 1 and 3, Day 4 Problems 1 and 3. Homework set: Day 5 Practice Problem 1 (Grade Card) and Problem 2 (Days in a Month, switch expression). Scenario asked: log-level counter alerts on WARN because `case "WARN": count++; case "ERROR": alert();` has no `break` (answer in section 14, question 1).
