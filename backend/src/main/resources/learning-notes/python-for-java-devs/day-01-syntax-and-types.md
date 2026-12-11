# Python Day 1: Syntax and Types Compared with Java

**Goal:** read and write everyday Python as a Java developer: running a file, variables without declarations, numbers that never overflow, the division traps, truthiness, None, strings, comparisons, if, loops and conversions. Every Python idea sits next to its Java equivalent.

**Facts used today (from official docs, read without saving):**
- **python.org downloads page:** active releases are 3.15 (newest, bugfix), 3.14 (bugfix), and 3.13 down to 3.11 (security fixes only); 3.10 reached end of life on 2026-10-01. This box has Python 3.13, so every runnable block here uses features available in 3.13.
- **Python docs, Built-in Types:** an object is false if it is `None`, `False`, a numeric zero, or an empty sequence or collection; `x or y` and `x and y` return one of their operands, not always a bool; comparisons can be chained, `x < y <= z` means `x < y and y <= z` with `y` evaluated once; `is` tests object identity.
- **Python docs, Built-in Types (numeric):** integers have unlimited precision; `//` is floor division (rounds toward minus infinity) and `%` takes the sign of the divisor; `round()` rounds halves to the even neighbour.

**How to run:** save any Python block as `x.py` and run `python3 x.py`. Java blocks marked as runnable are one file: `java X.java` with JDK 21.

**How this note was verified:** every Python block was run with python3 (standard library only) and its real output is printed under it. Every Java equivalent was compiled with JDK 21, and the one full Java program was run, with its real output shown.

**Read this with:** [Java Day 2](../java-dsa/day-02-variables-and-data-types.md) (Java variables and types), [Java Day 3](../java-dsa/day-03-operators.md) (Java operators), [Java Day 6](../java-dsa/day-06-loops.md) (Java loops).

## 1. The big picture: Python versus Java in one table
> **In one line:** Python is dynamically typed, interpreted from source, and uses indentation instead of braces; Java is statically typed, compiled to bytecode, and uses braces.
>
> **Picture:** Java is a contract signed before work starts; Python is a handshake where you check things as you go.

| Topic | Java | Python |
|---|---|---|
| Run a program | javac then java (or java X.java) | python3 x.py |
| Entry point | public static void main(String[] args) | top of the file runs; guard with if __name__ == "__main__" |
| Blocks | braces { } | a colon and 4 spaces of indentation |
| Statement end | semicolon | end of line |
| Types | declared, checked at compile time | attached to values, checked at run time |
| Integer size | int 32-bit, long 64-bit, they overflow | int is unlimited, never overflows |
| Null | null | None |
| Booleans | true, false, &&, the double-bar or, ! | True, False, and, or, not |
| Characters | char is its own type | no char: a one-letter str |
| Comments | // and /* */ | # and docstrings |

## 2. Running a file and the main guard
> **In one line:** Python runs a file from top to bottom; the main guard stops code from running when the file is imported.
>
> **Picture:** a recipe card that cooks when you read it aloud, unless you only borrow one step from it.

In Java, nothing runs until the JVM calls `main`. In Python, every top-level line runs when the file runs. The special name `__name__` is `"__main__"` only when the file is run directly, not when another file imports it. That `if` is the Python version of `main`.

**Python:**

```python
def greet(name):
    return "Hello, " + name

if __name__ == "__main__":
    print(greet("Vignesh"))
    print(__name__)
```

**Output:**

```text
Hello, Vignesh
__main__
```

**Java equivalent:**

```java
class Greeter { // Java wraps everything in a type
    static String greet(String name) { return "Hello, " + name; } // a static method
    public static void main(String[] args) { // the JVM calls main
        System.out.println(greet("Vignesh")); // prints the greeting
    } // end of main
} // end of class
```

## 3. Variables: names that point to objects
> **In one line:** a Python variable is a name tag stuck on an object; the object has the type, not the name.
>
> **Picture:** luggage tags: you can move a tag from a suitcase to a backpack, but the suitcase stays a suitcase.

No declaration, no type keyword. `x = 5` makes an int object and sticks the name `x` on it. Later `x = "five"` moves the tag to a str object. Java's `var` looks similar but is still fixed at compile time: `var x = 5; x = "five";` does not compile. Use `type(x)` to see the type of the object right now.

**Python:**

```python
x = 5
print(type(x).__name__, x)
x = "five"
print(type(x).__name__, x)
a = b = [1, 2]      # two names, one list
b.append(3)
print(a)            # a sees the change: same object
```

**Output:**

```text
int 5
str five
[1, 2, 3]
```

**Java equivalent:**

```java
var x = 5; // the type int is fixed at compile time
// x = "five"; // would not compile: incompatible types
List<Integer> a = new ArrayList<>(List.of(1, 2)); // one list
List<Integer> b = a; // two references, one object, same as Python
b.add(3); // change through b
System.out.println(a); // [1, 2, 3]
```

## 4. Integers never overflow
> **In one line:** Python int grows as big as memory allows, so the Java overflow bugs disappear, but the speed cost of huge numbers is real.
>
> **Picture:** an odometer with as many wheels as you need, instead of one that rolls back to zero.

Java `int` wraps at 2,147,483,647 and `long` at about 9.2 × 10^18. Python `int` has unlimited precision, so `2 ** 100` is exact. In interviews this means you do not need `long` or `BigInteger`, but if a problem asks for the answer "modulo 1,000,000,007" you should still take `%` as you go, to keep numbers small and fast.

**Python:**

```python
big = 2 ** 100
print(big)
print(2147483647 + 1)           # no wrap
print(len(str(2 ** 1000)))      # digits in 2^1000
print((10 ** 20) % 1_000_000_007)
```

**Output:**

```text
1267650600228229401496703205376
2147483648
302
4900
```

**Java equivalent:**

```java
int i = Integer.MAX_VALUE; // 2147483647
System.out.println(i + 1); // -2147483648: it wraps
BigInteger big = BigInteger.TWO.pow(100); // exact, but verbose
System.out.println(big); // 1267650600228229401496703205376
long m = 1_000_000_007L; // the usual modulus
System.out.println(BigInteger.TEN.pow(20).mod(BigInteger.valueOf(m))); // same answer as Python
```

## 5. Division: /, // and % (the number one trap)
> **In one line:** in Python / always gives a float, // floors toward minus infinity, and % has the sign of the divisor; Java truncates toward zero.
>
> **Picture:** Python rounds down the stairs, always toward the basement; Java walks toward the ground floor (zero) from either side.

For positive numbers both languages agree. For negatives they differ: Java `-7 / 2` is `-3` and `-7 % 2` is `-1`; Python `-7 // 2` is `-4` and `-7 % 2` is `1`. Python's rule keeps `a == (a // b) * b + a % b` and makes `%` perfect for wrapping indexes (a clock, a circular array). To get Java's truncation in Python, use `int(a / b)` for small numbers or `math.trunc`, or the exact helper in the practice set.

**Python:**

```python
print(7 / 2, 7 // 2, 7 % 2)
print(-7 / 2, -7 // 2, -7 % 2)
print(7 // -2, 7 % -2)
print((3 - 5) % 12)        # wrap on a clock: 10
import math
print(math.trunc(-7 / 2))  # Java-style -3
```

**Output:**

```text
3.5 3 1
-3.5 -4 1
-4 -1
10
-3
```

**Java equivalent:**

```java
System.out.println(7 / 2 + " " + 7 % 2); // 3 1
System.out.println(-7 / 2 + " " + -7 % 2); // -3 -1: truncates toward zero
System.out.println(Math.floorDiv(-7, 2) + " " + Math.floorMod(-7, 2)); // -4 1: Python style
System.out.println(Math.floorMod(3 - 5, 12)); // 10, the clock wrap
```

## 6. Floats and rounding
> **In one line:** Python float is a Java double; round() rounds halves to even, unlike Math.round.
>
> **Picture:** a cashier who splits ties fairly: half the time up, half the time down.

`0.1 + 0.2` is not exactly `0.3` in either language. Python `round(2.5)` is `2` and `round(3.5)` is `4` (banker's rounding); Java `Math.round(2.5)` is `3`. For money use `decimal.Decimal` (Java `BigDecimal`). Compare floats with `math.isclose`.

**Python:**

```python
print(0.1 + 0.2)
print(round(2.5), round(3.5), round(-2.5))
import math
print(math.isclose(0.1 + 0.2, 0.3))
from decimal import Decimal
print(Decimal("0.10") + Decimal("0.20"))
print(math.floor(2.5 + 0.5))   # Java Math.round style for positives
```

**Output:**

```text
0.30000000000000004
2 4 -2
True
0.30
3
```

**Java equivalent:**

```java
System.out.println(0.1 + 0.2); // 0.30000000000000004
System.out.println(Math.round(2.5) + " " + Math.round(3.5) + " " + Math.round(-2.5)); // 3 4 -2
System.out.println(Math.abs(0.1 + 0.2 - 0.3) < 1e-9); // the usual epsilon check
System.out.println(new BigDecimal("0.10").add(new BigDecimal("0.20"))); // 0.30
```

## 7. Booleans and truthiness
> **In one line:** any Python value can stand in an if: empty and zero mean false, everything else means true.
>
> **Picture:** a box test: an empty box is "no", a box with anything in it, even a zero card, is "yes".

Java `if` needs a real boolean. Python accepts anything: `0`, `0.0`, `""`, `[]`, `{{}}`, `set()` and `None` are false. A list holding `0`, like `[0]`, is true because it is not empty. `and` / `or` return one of their operands, which gives the idiom `name = given or "guest"`. Watch out: `or` also replaces a valid `0`.

**Python:**

```python
for v in [0, 1, "", "a", [], [0], None, 0.0]:
    print(repr(v), bool(v))
name = "" or "guest"
print(name)
count = 0 or 10       # trap: a real 0 is replaced
print(count)
```

**Output:**

```text
0 False
1 True
'' False
'a' True
[] False
[0] True
None False
0.0 False
guest
10
```

**Java equivalent:**

```java
String given = ""; // Java has no truthiness
String name = (given == null || given.isEmpty()) ? "guest" : given; // spell it out
System.out.println(name); // guest
List<Integer> items = List.of(); // an empty list
if (!items.isEmpty()) { System.out.println("has items"); } // must call isEmpty()
```

## 8. None versus null
> **In one line:** None is a single object, so compare it with is, not ==.
>
> **Picture:** there is exactly one empty chair in the hall; ask "is this that chair?", not "does it look like it?".

Python has one `None` object. Write `x is None`, never `x == None`, because a class can override `==`. Calling a method on `None` raises `AttributeError` (the Python `NullPointerException`). Functions with no `return` give back `None`.

**Python:**

```python
def nothing():
    pass
r = nothing()
print(r, r is None)
try:
    None.upper()
except AttributeError as e:
    print("AttributeError:", e)
```

**Output:**

```text
None True
AttributeError: 'NoneType' object has no attribute 'upper'
```

**Java equivalent:**

```java
String r = null; // a null reference
System.out.println(r == null); // true
try { r.toUpperCase(); } // throws
catch (NullPointerException e) { System.out.println("NPE"); } // the Java version
```

## 9. Strings: immutable, sliceable, no char type
> **In one line:** Python strings are immutable like Java strings, but you index, slice and format them with much shorter syntax.
>
> **Picture:** a necklace of beads you can look at and copy parts of, but never restring in place.

Single and double quotes are the same. `s[i]` gives a one-letter string; negative indexes count from the end. Slicing `s[a:b]` is `substring(a, b)`; `s[::-1]` reverses. f-strings replace `String.format`. Use `"".join(parts)` instead of `+` in a loop (the Python `StringBuilder`). `ord` and `chr` convert to and from code points.

**Python:**

```python
s = "interview"
print(s[0], s[-1], s[2:5], s[::-1], len(s))
print(s.upper(), s.find("view"), "view" in s)
n, score = "Vignesh", 91.456
print(f"{n} scored {score:.1f}")
print(ord("a"), chr(98))
print("-".join(["a", "b", "c"]))
```

**Output:**

```text
i w ter weivretni 9
INTERVIEW 5 True
Vignesh scored 91.5
97 b
a-b-c
```

**Java equivalent:**

```java
String s = "interview"; // immutable in both languages
System.out.println(s.charAt(0) + " " + s.charAt(s.length() - 1) + " " + s.substring(2, 5)); // i w ter
System.out.println(new StringBuilder(s).reverse() + " " + s.length()); // weivretni 9
System.out.println(String.format("%s scored %.1f", "Vignesh", 91.456)); // f-string equivalent
System.out.println((int) 'a' + " " + (char) 98); // 97 b
System.out.println(String.join("-", List.of("a", "b", "c"))); // a-b-c
```

## 10. Equality: == versus is
> **In one line:** Python == is Java equals(); Python is is Java ==.
>
> **Picture:** two printed copies of the same book are equal; only one physical copy is that copy.

This is reversed from what Java habits suggest. `==` compares values (calls `__eq__`), so `"ab" == "a" + "b"` is reliably true; no `.equals` needed. `is` compares identity. Use `is` only for `None`, `True`, `False` and sentinels.

**Python:**

```python
a = [1, 2]
b = [1, 2]
print(a == b, a is b)
c = a
print(c is a)
x = "".join(["a", "b"])
print(x == "ab")
```

**Output:**

```text
True False
True
True
```

**Java equivalent:**

```java
List<Integer> a = new ArrayList<>(List.of(1, 2)); // first list
List<Integer> b = new ArrayList<>(List.of(1, 2)); // second list, same values
System.out.println(a.equals(b) + " " + (a == b)); // true false
String x = String.join("", "a", "b"); // built at run time
System.out.println(x.equals("ab") + " " + (x == "ab")); // true false: the classic Java bug
```

## 11. if, elif, else and the conditional expression
> **In one line:** indentation makes the block; elif replaces else if; the ternary reads x if cond else y.
>
> **Picture:** a hallway with doors: check each door in order and walk through the first one that is open.

There is no `switch` before Python 3.10; since 3.10 there is `match` (structural pattern matching), shown here because it maps to the Java 21 pattern switch. Chained comparisons like `0 <= x < 10` replace `x >= 0 && x < 10`.

**Python:**

```python
def grade(x):
    if x >= 90:
        return "A"
    elif x >= 75:
        return "B"
    else:
        return "C"
print(grade(95), grade(80), grade(10))
x = 7
print("small" if 0 <= x < 10 else "big")
def kind(v):
    match v:
        case 0:
            return "zero"
        case int():
            return "int"
        case str():
            return "text"
        case _:
            return "other"
print(kind(0), kind(5), kind("a"), kind(2.0))
```

**Output:**

```text
A B C
small
zero int text other
```

**Java equivalent:**

```java
static String grade(int x) { // same logic in Java
    if (x >= 90) return "A"; // first door
    else if (x >= 75) return "B"; // second door
    else return "C"; // otherwise
} // end grade
static String kind(Object v) { // Java 21 pattern switch
    return switch (v) { // like Python match
        case Integer i when i == 0 -> "zero"; // a guarded case
        case Integer i -> "int"; // a type pattern
        case String s -> "text"; // another type pattern
        default -> "other"; // like case _
    }; // end switch
} // end kind
```

## 12. Loops: for over things, range, while, and for-else
> **In one line:** Python for walks over items; range gives numbers; there is no classic three-part for and no do-while.
>
> **Picture:** a conveyor belt that hands you each item, instead of a counter you move yourself.

`for i in range(n)` is `for (int i = 0; i < n; i++)`. `range(a, b, step)` stops before `b`. Use `enumerate` for index plus value, `zip` to walk two lists together, `reversed` to go backwards. The `else` on a loop runs only if no `break` happened: handy for search loops.

**Python:**

```python
for i in range(3):
    print("i =", i)
for i, ch in enumerate("ab"):
    print(i, ch)
for x, y in zip([1, 2, 3], "xyz"):
    print(x, y)
print(list(range(10, 0, -3)))
for n in [4, 6, 9]:
    if n % 2 == 1:
        print("first odd:", n)
        break
else:
    print("no odd numbers")
n = 0
while n < 3:
    n += 1       # no n++ in Python
print(n)
```

**Output:**

```text
i = 0
i = 1
i = 2
0 a
1 b
1 x
2 y
3 z
[10, 7, 4, 1]
first odd: 9
3
```

**Java equivalent:**

```java
for (int i = 0; i < 3; i++) System.out.println("i = " + i); // range(3)
String s = "ab"; // enumerate equivalent
for (int i = 0; i < s.length(); i++) System.out.println(i + " " + s.charAt(i)); // index plus value
for (int i = 10; i > 0; i -= 3) System.out.print(i + " "); // range(10, 0, -3)
boolean found = false; // Java needs a flag for for-else
for (int n : new int[] {4, 6, 9}) { if (n % 2 == 1) { found = true; break; } } // search
if (!found) System.out.println("no odd numbers"); // the else part
```

## 13. Conversions and input
> **In one line:** int(), float(), str() and bool() convert; reading input uses input() or sys.stdin, which is faster for big inputs.
>
> **Picture:** currency exchange counters: each one changes one kind of money into another, and refuses fake notes.

`int("42")` is `Integer.parseInt`. `int("3.5")` raises `ValueError` (like `NumberFormatException`). `bool("False")` is `True` because the string is not empty. For competitive programming, read all input at once with `sys.stdin.read().split()`, the Python version of a fast `BufferedReader`. Below, `io.StringIO` stands in for the keyboard so the block runs without typing.

**Python:**

```python
print(int("42") + 1, float("2.5"), str(7) + "!")
print(int("ff", 16), int(3.99), int(-3.99))
print(bool("False"), bool(""))
try:
    int("3.5")
except ValueError as e:
    print("ValueError:", e)
import io, sys
sys.stdin = io.StringIO("3\n10 20 30\n")
data = sys.stdin.read().split()
n = int(data[0]); nums = list(map(int, data[1:1 + n]))
print(n, sum(nums))
```

**Output:**

```text
43 2.5 7!
255 3 -3
True False
ValueError: invalid literal for int() with base 10: '3.5'
3 60
```

**Java equivalent:**

```java
System.out.println(Integer.parseInt("42") + 1); // 43
System.out.println(Integer.parseInt("ff", 16) + " " + (int) 3.99 + " " + (int) -3.99); // 255 3 -3
try { Integer.parseInt("3.5"); } // throws
catch (NumberFormatException e) { System.out.println("NumberFormatException"); } // like ValueError
BufferedReader in = new BufferedReader(new StringReader("3\n10 20 30\n")); // fast input
int n = Integer.parseInt(in.readLine().trim()); // first line
int sum = Arrays.stream(in.readLine().split(" ")).mapToInt(Integer::parseInt).sum(); // second line
System.out.println(n + " " + sum); // 3 60
```

## 14. Multiple assignment, swapping and unpacking
> **In one line:** Python assigns several names in one line, which makes swaps and returning two values trivial.
>
> **Picture:** two people swapping seats at the same moment, with no spare chair needed.

`a, b = b, a` swaps without a temp variable. A function can `return q, r` (a tuple) and the caller unpacks it. A star collects the rest: `first, *rest = items`. Java needs a temp variable, or a record to return two values.

**Python:**

```python
a, b = 1, 2
a, b = b, a
print(a, b)
q, r = divmod(17, 5)
print(q, r)
first, *rest = [10, 20, 30]
print(first, rest)
```

**Output:**

```text
2 1
3 2
10 [20, 30]
```

**Java equivalent:**

```java
int a = 1, b = 2; // two ints
int tmp = a; a = b; b = tmp; // swap needs a temp
System.out.println(a + " " + b); // 2 1
record QR(int q, int r) {} // a record to return two values
QR qr = new QR(17 / 5, 17 % 5); // like divmod for positives
System.out.println(qr.q() + " " + qr.r()); // 3 2
```

## 15. A full Java program that shows the same traps
> **In one line:** one runnable Java file prints the Java side of the division, rounding and overflow traps, so you can compare it with the Python outputs above.
>
> **Picture:** a side-by-side taste test: same recipe, two kitchens.

```java
public class Traps { // run with: java Traps.java
    public static void main(String[] args) { // entry point
        System.out.println(-7 / 2 + " " + -7 % 2); // Java truncates toward zero
        System.out.println(Math.floorDiv(-7, 2) + " " + Math.floorMod(-7, 2)); // Python style
        System.out.println(Math.round(2.5) + " " + Math.round(-2.5)); // half up, not half even
        System.out.println(Integer.MAX_VALUE + 1); // overflow wraps
        System.out.println(Long.MAX_VALUE + 1); // long wraps too
        String x = String.join("", "a", "b"); // built at run time
        System.out.println((x == "ab") + " " + x.equals("ab")); // identity versus value
    } // end main
} // end class
```

**Output:**

```text
-3 -1
-4 1
3 -2
-2147483648
-9223372036854775808
false true
```

The Python lines that match: `-7 // 2` is `-4`, `-7 % 2` is `1`, `round(2.5)` is `2`, `2147483647 + 1` is `2147483648`, and `x == "ab"` is `True`.

## 16. Inside CPython: how an int grows without overflowing
> **In one line:** a Python int is a sign plus an array of 30-bit "digits"; arithmetic works digit by digit with carries, so numbers only get longer, never wrap around.
>
> **Picture:** an odometer that adds a new wheel on the left whenever it runs out, instead of rolling back to zero.

CPython (the standard interpreter) stores an `int` as a small header plus a variable-length array of digits in base 2^30 on 64-bit builds (`sys.int_info.bits_per_digit`). Adding two ints walks both digit arrays with a carry, exactly like long addition on paper. That is why ints never overflow, and also why a huge int costs more memory and time. The block below writes the same algorithm in plain Python and checks it against the built-in `+`.

| Operation on n-digit ints | Cost | Why |
|---|---|---|
| `a + b`, `a - b` | O(n) | one pass over the digits with a carry |
| `a * b` (large) | about O(n^1.58) | Karatsuba multiplication above a size threshold |
| `str(a)` for huge a | worse than linear | base conversion; Python limits it to 4300 digits by default |
| small int (one digit) | O(1) | one digit, plus the small-int cache below |

**Python:**

```python
import sys
BASE = 2 ** 30
def to_digits(n):                      # least significant digit first, like CPython
    ds = []
    while True:
        n, r = divmod(n, BASE)
        ds.append(r)
        if n == 0:
            return ds
def add_digits(a, b):
    out, carry = [], 0
    for i in range(max(len(a), len(b))):
        s = (a[i] if i < len(a) else 0) + (b[i] if i < len(b) else 0) + carry
        out.append(s % BASE)
        carry = s // BASE
    if carry:
        out.append(carry)
    return out
def from_digits(ds):
    return sum(d * BASE ** i for i, d in enumerate(ds))
x, y = 2 ** 64 - 1, 12345678901234567890
print(sys.int_info.bits_per_digit, to_digits(2 ** 30), len(to_digits(x)))
print(from_digits(add_digits(to_digits(x), to_digits(y))) == x + y)
print([sys.getsizeof(v) for v in (1, 2 ** 30, 2 ** 60, 2 ** 90)])
```

**Output:**

```text
30 [0, 1] 3
True
[28, 32, 36, 40]
```

**Java equivalent:**

```java
java.math.BigInteger x = java.math.BigInteger.TWO.pow(64).subtract(java.math.BigInteger.ONE); // Java needs BigInteger for this
System.out.println(x.add(new java.math.BigInteger("12345678901234567890")).bitLength()); // BigInteger stores an int[] of 32-bit words
long wraps = Long.MAX_VALUE + 1; // primitives silently wrap
System.out.println(wraps); // -9223372036854775808
```

Each extra 30 bits of magnitude costs 4 more bytes, which is the size pattern the last line prints. Java's `long` is fixed at 64 bits and wraps; `BigInteger` is the Java counterpart of every Python `int`.

## 17. Inside CPython: the small-int cache and string interning
> **In one line:** CPython pre-creates the ints from -5 to 256 and reuses them, and it interns many short strings, so `is` sometimes says True by accident; never rely on it.
>
> **Picture:** a cloakroom that keeps a fixed set of popular coats on hangers for everyone, and hands out new coats for everything else.

This is the same trap as Java's `Integer` cache (-128 to 127 with `Integer.valueOf`): `==` on boxed values works for small numbers and fails for big ones. In Python, `is` compares identity and `==` compares value, so use `==` for numbers and strings and `is` only for `None`, `True` and `False`. The block builds the numbers at run time with `int("...")`, because constants written in one line of source can be shared by the compiler and would hide the effect.

**Python:**

```python
import sys
a, b = int("256"), int("256")
c, d = int("257"), int("257")
print(a is b, c is d, c == d)
s1 = "".join(["hello", "_", "world"])
s2 = "hello_world"
print(s1 == s2, s1 is s2, sys.intern(s1) is sys.intern(s2))
CACHE = {i: i for i in range(-5, 257)}  # what the cache is, in spirit: one shared object per small value
def small_int(n):
    return CACHE.get(n, n)
print(len(CACHE), small_int(-5), small_int(300))
```

**Output:**

```text
True False True
True False True
262 -5 300
```

**Java equivalent:**

```java
Integer a = 127, b = 127, c = 128, d = 128; // autoboxing uses Integer.valueOf
System.out.println((a == b) + " " + (c == d) + " " + c.equals(d)); // true false true
String s1 = new StringBuilder("hello_").append("world").toString(), s2 = "hello_world"; // built at run time
System.out.println((s1 == s2) + " " + (s1.intern() == s2)); // false true
```

## 18. Dry runs: division, for-else and chained comparisons
> **In one line:** three step-by-step traces of the rules Java developers most often get wrong.
>
> **Picture:** replaying a match in slow motion to see exactly where the goal came from.

**Dry run 1: floor division and modulo with negative numbers**

Python picks q = floor(a / b) and then r = a - b * q, so r always has the sign of b. Java truncates toward zero instead.

| a | b | a / b | floor | a - b * floor | matches // and % | Java a / b |
|---|---|---|---|---|---|---|
| 7 | 2 | 3.5 | 3 | 7 - (2) * (3) = 1 | True | 3 |
| -7 | 2 | -3.5 | -4 | -7 - (2) * (-4) = 1 | True | -3 |
| 7 | -2 | -3.5 | -4 | 7 - (-2) * (-4) = -1 | True | -3 |
| -7 | -2 | 3.5 | 3 | -7 - (-2) * (3) = -1 | True | 3 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import math
for a, b in [(7, 2), (-7, 2), (7, -2), (-7, -2)]:
    q = math.floor(a / b)
    print(f"{a} ; {b} ; {a / b} ; {q} ; {a} - ({b}) * ({q}) = {a - b * q} ; {a // b == q and a % b == a - b * q} ; {int(a / b)}")
```

**Output:**

```text
7 ; 2 ; 3.5 ; 3 ; 7 - (2) * (3) = 1 ; True ; 3
-7 ; 2 ; -3.5 ; -4 ; -7 - (2) * (-4) = 1 ; True ; -3
7 ; -2 ; -3.5 ; -4 ; 7 - (-2) * (-4) = -1 ; True ; -3
-7 ; -2 ; 3.5 ; 3 ; -7 - (-2) * (3) = -1 ; True ; 3
```

**Dry run 2: for-else searching a list**

The `else` of a loop runs only when the loop finished without `break`. Read it as "no break".

| target | step | item | action |
|---|---|---|---|
| 7 | i=0 | x=3 | keep going |
| 7 | i=1 | x=5 | keep going |
| 7 | i=2 | x=7 | break |
| 4 | i=0 | x=3 | keep going |
| 4 | i=1 | x=5 | keep going |
| 4 | end | - | else runs: not found |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
def find(xs, target):
    for i, x in enumerate(xs):
        if x == target:
            print(f"{target} ; i={i} ; x={x} ; break")
            break
        print(f"{target} ; i={i} ; x={x} ; keep going")
    else:
        print(f"{target} ; end ; - ; else runs: not found")
find([3, 5, 7, 9], 7)
find([3, 5], 4)
```

**Output:**

```text
7 ; i=0 ; x=3 ; keep going
7 ; i=1 ; x=5 ; keep going
7 ; i=2 ; x=7 ; break
4 ; i=0 ; x=3 ; keep going
4 ; i=1 ; x=5 ; keep going
4 ; end ; - ; else runs: not found
```

**Dry run 3: how 1 < x < 10 is evaluated**

Python rewrites `a < b < c` as `a < b and b < c`, evaluating `b` once and stopping at the first False. Java rejects `1 < x < 10` at compile time.

| expression or event | first test | second test | result |
|---|---|---|---|
| evaluate x | 5 | - | - |
| 1 < 5 < 10 | True | True | True |
| evaluate x | 0 | - | - |
| 1 < 0 < 10 | False | skipped | False |
| evaluate x | 12 | - | - |
| 1 < 12 < 10 | True | False | False |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
def x_val(v):
    print(f"evaluate x ; {v} ; - ; -")
    return v
for v in (5, 0, 12):
    first = 1 < v
    second = v < 10 if first else None
    print(f"1 < {v} < 10 ; {first} ; {second if first else 'skipped'} ; {1 < x_val(v) < 10}")
```

**Output:**

```text
evaluate x ; 5 ; - ; -
1 < 5 < 10 ; True ; True ; True
evaluate x ; 0 ; - ; -
1 < 0 < 10 ; False ; skipped ; False
evaluate x ; 12 ; - ; -
1 < 12 < 10 ; True ; False ; False
```

```java
int x = 5; // Java needs two comparisons joined by &&
System.out.println(1 < x && x < 10); // true
System.out.println(-7 / 2 + " " + -7 % 2 + " " + Math.floorDiv(-7, 2) + " " + Math.floorMod(-7, 2)); // -3 -1 -4 1
```

## 19. More corners of the basics
> **In one line:** ten small behaviours that surprise people who learned Java first.
>
> **Picture:** the small print at the bottom of a contract.

**round() uses banker's rounding, and floats are binary**

Halfway cases round to the nearest even number, and 2.675 is really 2.67499999... in binary. Java's `Math.round` rounds half up; use `decimal.Decimal` (like `BigDecimal`) for money.

```python
from decimal import Decimal, ROUND_HALF_UP
print(round(0.5), round(1.5), round(2.5), round(2.675, 2))
print(Decimal("2.675").quantize(Decimal("0.01"), rounding=ROUND_HALF_UP))
```

**Output:**

```text
0 2 2 2.67
2.68
```

**bool is a subclass of int**

`True` is 1 and `False` is 0 in arithmetic, so `sum` can count matches. In Java, boolean and int never mix.

```python
print(True + True, isinstance(True, int), sum(x > 2 for x in [1, 3, 5]))
print({1: "int", True: "bool"})
```

**Output:**

```text
2 True 2
{1: 'bool'}
```

**int() parses bases and underscores**

Like `Integer.parseInt(s, radix)`, plus underscores as digit separators (also allowed in literals: `1_000_000`).

```python
print(int("ff", 16), int("0x1F", 16), int("1_000"), int("  42\n"), 0b101, 0o17)
```

**Output:**

```text
255 31 1000 42 5 15
```

**Strings repeat and compare by code point**

`"ab" * 3` repeats; uppercase letters sort before lowercase because their code points are smaller.

```python
print("ab" * 3, "Z" < "a", sorted(["b", "A", "a", "B"]), sorted(["b", "A", "a", "B"], key=str.lower))
```

**Output:**

```text
ababab True ['A', 'B', 'a', 'b'] ['A', 'a', 'b', 'B']
```

**NaN is not equal to itself; -0.0 equals 0.0**

Same IEEE-754 rules as Java's double. Use `math.isnan`.

```python
import math
nan = float("nan")
print(nan == nan, math.isnan(nan), -0.0 == 0.0, math.copysign(1, -0.0))
```

**Output:**

```text
False True True -1.0
```

**The walrus operator assigns inside an expression**

`:=` (3.8+) is handy in loops that read until empty, like Java's `while ((line = r.readLine()) != null)`.

```python
data = iter(["a", "b", ""])
while (line := next(data)) != "":
    print("read", line)
```

**Output:**

```text
read a
read b
```

**Chained == and mixed types**

`a == b == c` means `a == b and b == c`; comparing different types with `<` raises TypeError instead of comparing strings.

```python
print(1 == 1.0 == True)
try:
    print(1 < "2")
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
True
TypeError: '<' not supported between instances of 'int' and 'str'
```

**divmod and pow with a modulus**

Two results in one call, and fast modular exponentiation (the `BigInteger.modPow` of Python).

```python
print(divmod(-7, 2), pow(2, 10), pow(3, 200, 1000), pow(3, -1, 7))
```

**Output:**

```text
(-4, 1) 1024 1 5
```

**Strings are immutable, so += in a loop builds new strings**

CPython sometimes optimises `s += x` in place, but do not rely on it; `"".join(parts)` is the `StringBuilder` of Python.

```python
parts = []
for i in range(5):
    parts.append(str(i))
print("".join(parts), "-".join(["a", "b", "c"]))
```

**Output:**

```text
01234 a-b-c
```

**print has sep and end**

No `printf` needed for simple layouts.

```python
print("a", "b", "c", sep=", ", end=" |\n")
print(f"{3.14159:.2f} {42:05d} {'left':<6}| {1234567:,}")
```

**Output:**

```text
a, b, c |
3.14 00042 left  | 1,234,567
```

**Java equivalent of the money rule:**

```java
java.math.BigDecimal v = new java.math.BigDecimal("2.675").setScale(2, java.math.RoundingMode.HALF_UP); // decimal arithmetic
System.out.println(v + " " + Math.round(2.5)); // 2.68 3
```

## 20. Java habits that bite in Python
> **In one line:** most early Python bugs come from typing Java by reflex.
>
> **Picture:** driving in a country where they drive on the other side: your hands know the old way.

| Java habit | What happens in Python | Do this instead |
|---|---|---|
| i++ | SyntaxError | i += 1 |
| x == null | works but is the wrong style; a custom __eq__ can lie | x is None |
| s1.equals(s2) | AttributeError: str has no equals | s1 == s2 |
| && and the double-bar or | SyntaxError | and, or, not |
| true and false | NameError | True, False |
| a / b for int division | gives a float | a // b, and mind negatives |
| -7 % 3 is negative | Python gives 2 | expect the sign of the divisor |
| Math.round(x) | round(x) halves to even | math.floor(x + 0.5) for half up |
| for (int i = 0; ...) | no such syntax | for i in range(n) |
| braces for blocks | SyntaxError | colon and indentation |
| string += in a loop | slow for big loops | "".join(parts) |
| checking list.size() == 0 | works, but wordy | if not items |

## 21. Scenarios: what would you do?
> **In one line:** twenty-one everyday situations, each answered the Python way with the Java reflex that causes trouble.
>
> **Picture:** a driving test with twelve corners: each one has a right line to take.

| # | Situation | Python answer | Java reflex to avoid |
|---|---|---|---|
| 1 | An index must wrap around a circular array of size n going backwards | i = (i - 1) % n works for negatives | adding n before % out of fear of negatives |
| 2 | A factorial of 50 is needed exactly | math.factorial(50), int never overflows | reaching for BigInteger |
| 3 | Average of a list of ints must be a decimal | sum(xs) / len(xs) already gives a float | casting to double |
| 4 | A config value may be missing (None) or empty | if value is None: handle missing; then if not value: handle empty | value == null |
| 5 | A count of 0 must be kept, not replaced by a default | count if count is not None else 10 | count or 10, which replaces 0 |
| 6 | Money 0.10 + 0.20 must print 0.30 | Decimal("0.10") + Decimal("0.20") | float arithmetic |
| 7 | A score 2.5 must round up as in the Java system | math.floor(x + 0.5) | round(x), which gives 2 |
| 8 | Two strings built at run time must be compared | s1 == s2 | is, which checks identity |
| 9 | Read 200,000 numbers fast in a contest | sys.stdin.read().split() once | input() in a loop |
| 10 | Return a quotient and a remainder | return q, r and unpack | a holder class |
| 11 | Check 0 <= x < n | chained comparison 0 <= x < n | x >= 0 and x < n (fine, but longer) |
| 12 | A file must run tests only when run directly | if __name__ == "__main__": | top-level test code that also runs on import |
| 13 | Search a list and report when nothing matched | for ... else | a found flag |
| 14 | Totals in a report are off by a cent | use Decimal with quantize and ROUND_HALF_UP | double arithmetic and Math.round |
| 15 | A counter compared with is fails for 1000 but works for 10 | compare numbers with == | trusting == on Integer objects |
| 16 | A factorial of 1000 is needed exactly | plain int; it grows as needed | BigInteger everywhere |
| 17 | A loop must report "not found" after scanning | for ... else | a boolean found flag |
| 18 | Checking that a value is in a range | 0 <= x < n | x >= 0 && x < n |
| 19 | Parsing hex colour codes from CSS | int(code[1:], 16) | Integer.parseInt(code.substring(1), 16) |
| 20 | Sorting names case-insensitively | sorted(names, key=str.lower) | String.CASE_INSENSITIVE_ORDER |
| 21 | Joining 100,000 strings in a loop | collect in a list and "".join | StringBuilder |

## 22. Interview questions on today
> **In one line:** short questions that test whether the Java-to-Python switch is real.
>
> **Picture:** a sparring round before the real fight.

**Q1. What is -7 // 2 in Python and -7 / 2 in Java, and why do they differ?**

<details><summary>Answer</summary>

Python gives -4 because // floors toward minus infinity; Java gives -3 because integer division truncates toward zero. Math.floorDiv gives the Python answer in Java.

</details>

**Q2. Can a Python int overflow?**

<details><summary>Answer</summary>

No. Python int has unlimited precision; it only gets slower and uses more memory as it grows. Floats can still overflow to inf.

</details>

**Q3. What is the difference between == and is?**

<details><summary>Answer</summary>

== compares values through __eq__ (Java equals); is compares identity (Java ==). Use is for None.

</details>

**Q4. Which values are false in an if?**

<details><summary>Answer</summary>

None, False, numeric zeros, and empty sequences and collections such as "", [], {}, set() and range(0).

</details>

**Q5. What does round(2.5) return?**

<details><summary>Answer</summary>

2, because round uses round-half-to-even. Java Math.round(2.5) returns 3.

</details>

**Q6. How do you swap two variables?**

<details><summary>Answer</summary>

a, b = b, a. The right side builds a tuple first, then unpacks it.

</details>

**Q7. How do you write a main method?**

<details><summary>Answer</summary>

Put code under if __name__ == "__main__": so it runs when the file is executed but not when imported.

</details>

**Q8. Why is bool("False") True?**

<details><summary>Answer</summary>

Because the string is not empty; truthiness of a string only checks emptiness.

</details>

## 23. What to practise next
> **In one line:** solve the Day 1 set, then move to collections.
>
> **Picture:** finish the warm-up laps before the sprint.

Practice set: [Day 1 practice problems](day-01-practice-problems.md). Next: [Day 2: collections](day-02-collections.md). Track index: [INDEX](INDEX.md).
