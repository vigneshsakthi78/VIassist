# Day 2: Variables and Data Types

## 1. Simple explanation
> **In one line:** a variable is a labelled box, and its type says what kind of thing the box may hold.
>
> **Picture:** labelled jars in a kitchen: a jar marked "sugar" holds sugar, and a tiny jar cannot hold a whole melon.

A **variable** is a labeled box that holds one value. The label is the variable's **name**, the thing inside is its **value**, and the **data type** says what kind of thing the box is allowed to hold.

**Child-level picture:** in a kitchen you have jars. One jar is labeled "Sugar" and only sugar goes in it. Another is labeled "Eggs" and only holds whole eggs. You can't pour water into the egg tray. Java works the same way: a box made for whole numbers (`int`) can't hold text.

```java
int age = 25;            // a box named age, made for whole numbers, holding 25
String name = "Vignesh"; // a box named name, made for text, holding "Vignesh"
age = 26;                // put a new value in the same box (the old 25 is gone)
System.out.println(name + " is " + age); // Vignesh is 26
```

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Declaration** | Creating the box: `int age;` |
| **Initialization** | Putting the first value in: `age = 25;` |
| **Assignment** | Putting any value in, using `=` (it means "store", not "equals") |
| **Literal** | A fixed value written directly in code: `25`, `"hi"`, `'A'`, `true` |
| **Data type** | The kind of value: whole number, decimal, character, true/false, text... |
| **Primitive type** | One of 8 basic built-in types that hold the value directly |
| **Reference type** | A type whose variable holds an *address* (reference) of an object, e.g. `String`, arrays, your classes |
| **Statically typed** | Every variable's type is fixed at compile time and can't change later |
| **Constant** | A variable that can't be changed after it is set, marked `final` |
| **Scope** | The region of code where a variable can be used (between its `{ }`) |
| **Overflow** | A result too big for its type wraps round to the other end of the range (example: `Integer.MAX_VALUE + 1` is `-2147483648`) |
| **Truncate** | Cut off the part after the decimal point, without rounding (example: `(int) 9.99` is `9`; `(int) -2.9` is `-2`) |
| **NaN** | "Not a Number": the double result of an undefined sum like `0.0 / 0.0` (example: `Double.isNaN(0.0 / 0.0)` is `true`) |

### More words used in this note
Every other word that appears below, explained the first time you might need it.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Bit / byte** | A bit is one 0-or-1 switch; a byte is 8 bits | a `byte` variable is 8 switches |
| **Range** | The smallest and biggest value a type can hold | `byte`: −128 to 127 |
| **Two's complement** | How Java stores negative whole numbers: the top bit means "negative", so adding 1 to the biggest value lands on the smallest | `(byte) 128` is −128 |
| **Widening** | Moving a value into a bigger type; automatic | `long l = 5;` |
| **Narrowing** | Moving a value into a smaller type; needs a cast and may lose data | `(byte) 300` is 44 |
| **Cast** | Writing the target type in brackets to force a conversion | `(int) 9.99` is 9 |
| **Promotion** | In arithmetic, `byte`, `short` and `char` are turned into `int` first | `byte + byte` is an `int` |
| **Wrapper class** | An object version of a primitive | `Integer` for `int`, `Character` for `char` |
| **Autoboxing / unboxing** | Java turning a primitive into its wrapper object and back, automatically | `Integer x = 5;` / `int y = x;` |
| **Integer cache** | The ready-made `Integer` objects for −128..127 that `Integer.valueOf` hands out again and again | `Integer a = 100, b = 100; a == b` is `true` |
| **Immutable** | Cannot be changed after it is made; "changes" create a new object | `String` |
| **String pool** | A shared store of string literals, so the same literal is one object | `"hi" == "hi"` is `true` |
| **`BigDecimal`** | A class for exact decimal numbers, used for money | `new BigDecimal("0.1")` |
| **Floating point** | How `float` and `double` store decimals in binary, with a limited number of digits | `0.1 + 0.2` is `0.30000000000000004` |
| **`NumberFormatException`** | The error thrown when text is not a valid number | `Integer.parseInt("12a")` |
| **Hexadecimal / octal / binary literal** | Numbers written in base 16 (`0x`), base 8 (leading `0`), or base 2 (`0b`) | `0xFF` = 255, `017` = 15, `0b101` = 5 |
| **Infer** | Work out by itself; `var` lets the compiler infer the type | `var n = 10;` is an `int` |

## 3. Declaring and naming variables
> **In one line:** write the type, a name, and optionally `=` with a first value; names follow strict rules and the camelCase habit.
>
> **Picture:** writing a name tag before putting things into a new storage box.

```java
int count;                  // declaration only
count = 10;                 // initialization
int total = 100;            // declare + initialize in one line
int a = 1, b = 2, c = 3;    // several of the same type in one line
final double PI = 3.14159;  // final = constant, can never be reassigned
var city = "Chennai";       // Java 10+: compiler infers the type (String here)
System.out.println(count + total + a + b + c + " " + PI + " " + city);  // prints 116 3.14159 Chennai (the five ints add first)
```

**Naming rules (compiler enforces):**
- Can contain letters, digits, `_` and `$`; cannot start with a digit (`2count` ❌).
- Cannot be a keyword (`int`, `class`, `for`...). `_` alone is not allowed as a name since Java 9.
- Case-sensitive: `total` and `Total` are different boxes.

**Naming conventions (team rules, interviewers notice):**
- Variables and methods: `camelCase` → `errorCount`, `serverName`.
- Constants: `UPPER_SNAKE_CASE` → `MAX_RETRIES`.
- Classes: `PascalCase` → `LogParser`.
- Use meaningful names: `errorCount` beats `ec` or `x`.

## 4. The 8 primitive types (must memorize)
> **In one line:** Java has exactly 8 built-in value types; each has a fixed size and range.
>
> **Picture:** eight cup sizes in a coffee shop, from an espresso cup (`byte`) to a big jug (`long`, `double`). Pour too much into a small cup and it spills (overflow).

| Type | Holds | Size | Range | Default (fields) | Example |
|------|-------|------|-------|------------------|---------|
| `byte` | whole number | 1 byte (8 bits) | -128 to 127 | 0 | `byte b = 100;` |
| `short` | whole number | 2 bytes | -32,768 to 32,767 | 0 | `short s = 30000;` |
| `int` | whole number | 4 bytes | about ±2.1 billion (-2³¹ to 2³¹-1) | 0 | `int i = 2_000_000;` |
| `long` | whole number | 8 bytes | about ±9.2 × 10¹⁸ (-2⁶³ to 2⁶³-1) | 0L | `long l = 9_000_000_000L;` |
| `float` | decimal | 4 bytes | ~6-7 significant digits | 0.0f | `float f = 3.14f;` |
| `double` | decimal | 8 bytes | ~15-16 significant digits | 0.0 | `double d = 3.14159;` |
| `char` | one character (Unicode) | 2 bytes | 0 to 65,535 ('\u0000' to '\uffff') | '\u0000' | `char c = 'A';` |
| `boolean` | true/false | JVM-dependent (often 1 byte) | `true` or `false` | false | `boolean ok = true;` |

Memory trick for the number sizes: **"1-2-4-8"** for `byte-short-int-long`, and **"4-8"** for `float-double`.

Why the range of a `byte` is -128 to 127: 8 bits give 2⁸ = 256 patterns. Half are used for negatives, one for zero, the rest for positives, so 128 negatives, zero, and 127 positives. This "two's complement" layout is why the negative side is one bigger.

```java
System.out.println(Integer.MAX_VALUE); // 2147483647
System.out.println(Integer.MIN_VALUE); // -2147483648
System.out.println(Long.MAX_VALUE);    // 9223372036854775807
System.out.println(Byte.MIN_VALUE + " to " + Byte.MAX_VALUE); // -128 to 127
System.out.println((int) Character.MAX_VALUE); // 65535
```

**Literal rules:**
```java
long big = 3_000_000_000L; // L suffix needed: without it, 3000000000 is an int literal and too big
float price = 9.99f;        // f suffix needed: a decimal literal is a double by default
int million = 1_000_000;    // underscores are allowed for readability (Java 7+)
int hex = 0xFF;             // hexadecimal (255)
int bin = 0b1010;           // binary (10)
int oct = 017;              // octal, leading zero! (15) - a classic trap
char letter = 65;           // a char is a number underneath: 65 is 'A'
System.out.println(big + " " + price + " " + million + " " + hex + " " + bin + " " + oct + " " + letter);  // prints 3000000000 9.99 1000000 255 10 15 A
```

**Defaults:** fields (variables in a class) get the default values in the table. **Local variables** (inside a method) get **no default**; using one before assigning it is a compile error ("variable might not have been initialized").

## 5. Primitive vs reference types
> **In one line:** a primitive box holds the value itself; a reference box holds the address of an object somewhere else.
>
> **Picture:** a wallet with cash in it (primitive) versus a wallet with a locker key in it (reference): two keys can open the same locker.

| | Primitive | Reference |
|---|---|---|
| Stores | the actual value | the address of an object |
| Examples | `int`, `double`, `char`, `boolean` | `String`, `Integer`, arrays, `ArrayList`, your classes |
| Can be `null`? | No | Yes |
| Where (simplified) | local primitives live on the **stack** | the object lives on the **heap**, the variable holds a pointer to it |
| Default (as field) | 0 / 0.0 / false / '\u0000' | `null` |
| Has methods? | No | Yes (`name.length()`) |

**Picture:** a primitive variable is a box with the toy inside. A reference variable is a box with a *note* inside that says where the toy is kept (on the heap). Two reference variables can hold notes pointing to the same toy.

## 6. Type casting (converting between types)
> **In one line:** going to a bigger type happens automatically; going to a smaller type needs a cast and can cut the value.
>
> **Picture:** pouring water from a small glass into a bucket is always safe; pouring a bucket into a small glass needs care, and some water is lost.

**Widening (automatic, safe):** small box into bigger box. No data is lost.
`byte → short → int → long → float → double`, and `char → int`.

**Narrowing (manual, may lose data):** bigger into smaller. You must write the target type in brackets; this is a **cast**.

```java
int i = 100;  // an int to start with
long l = i;            // widening: automatic
double d = l;          // widening: automatic -> 100.0
double price = 99.99;  // a double with a decimal part
int rupees = (int) price;   // narrowing: decimal part is CUT (truncated), not rounded -> 99
int big = 300;  // too big for a byte (max 127)
byte small = (byte) big;    // overflow: 300 doesn't fit, wraps around -> 44 (300 - 256)
char ch = 'A';  // a char is a number underneath
int code = ch;              // char to int: 65
char next = (char) (ch + 1); // int back to char: 'B'
long rounded = Math.round(99.99); // proper rounding -> 100
System.out.println(rupees + " " + small + " " + code + " " + next + " " + rounded + " " + d);  // prints 99 44 65 B 100 100.0
```

**Type promotion in expressions:** in arithmetic, `byte`, `short` and `char` are first promoted to `int`. So:
```java
byte a = 10, b = 20;  // two small bytes
// byte c = a + b;       // does not compile: a + b is an int
byte c = (byte) (a + b);  // fix with a cast
a += 5;                   // compound assignment hides an automatic cast, so this compiles
int x = 7 / 2;            // int / int = int -> 3 (decimal part dropped)
double y = 7 / 2;         // still 3.0! division happened in int first
double z = 7 / 2.0;       // one double makes it double division -> 3.5
System.out.println(c + " " + a + " " + x + " " + y + " " + z);  // prints 30 15 3 3.0 3.5
```

**Overflow:** when an `int` goes past its max it silently wraps to negative. Java does not warn you.
```java
int max = Integer.MAX_VALUE;  // the biggest int, 2147483647
System.out.println(max + 1);              // -2147483648 (wrapped!)
System.out.println((long) max + 1);       // 2147483648 (widen first, then add)
// Math.addExact(max, 1);                 // would throw ArithmeticException instead of wrapping
```

**Floating-point surprise:**
```java
System.out.println(0.1 + 0.2);            // 0.30000000000000004 (binary can't store 0.1 exactly)
System.out.println(0.1 + 0.2 == 0.3);     // false
java.math.BigDecimal a = new java.math.BigDecimal("0.1"); // use BigDecimal for money
java.math.BigDecimal b = new java.math.BigDecimal("0.2");  // built from text, so exactly 0.2
System.out.println(a.add(b));             // 0.3 exactly
```

**Dry run: watching an `int` overflow and a narrowing cast, step by step**

| Step | Expression | Exact value | Fits in `int`? | What Java stores |
|---|---|---|---|---|
| 1 | `30 * 24` | 720 | yes | 720 |
| 2 | `720 * 60` | 43,200 | yes | 43,200 |
| 3 | `43,200 * 60` | 2,592,000 | yes | 2,592,000 |
| 4 | `2,592,000 * 1000` | 2,592,000,000 | **no** (max 2,147,483,647) | 2,592,000,000 − 2³² = **−1,702,967,296** |
| fix | `30L * 24 * 60 * 60 * 1000` | 2,592,000,000 | `long`, yes | 2,592,000,000 |

| Cast | Rule | Result |
|---|---|---|
| `(byte) 200` | keep the low 8 bits: 200 − 256 | **−56** |
| `(short) 70000` | 70000 − 65536 | **4464** |
| `(int) -2.9` | drop the fraction (towards zero) | **−2** |
| `(int) 1e20` | too big: clamps to the largest int | **2147483647** |
| `(int) Double.NaN` | NaN becomes 0 | **0** |

## 7. Wrapper classes
> **In one line:** each primitive has an object twin (`int` ↔ `Integer`) so it can live in collections and be `null`.
>
> **Picture:** a gift box around a toy: same toy inside, but now it can go on the shelf of boxes (a collection), and a box can also be empty (`null`).

Every primitive has a matching class called a **wrapper**, which "wraps" the value inside an object.

| Primitive | Wrapper |
|-----------|---------|
| `byte` | `Byte` |
| `short` | `Short` |
| `int` | `Integer` ← different name |
| `long` | `Long` |
| `float` | `Float` |
| `double` | `Double` |
| `char` | `Character` ← different name |
| `boolean` | `Boolean` |

**Why wrappers exist:**
1. Collections (`ArrayList`, `HashMap`) can only store objects, not primitives: `ArrayList<Integer>`, never `ArrayList<int>`.
2. They can be `null` (useful for "no value yet", e.g. a database column that is empty).
3. They carry useful helper methods: `Integer.parseInt("42")`, `Integer.MAX_VALUE`, `Character.isDigit('5')`.

**Autoboxing and unboxing:** Java converts automatically.
```java
Integer boxed = 42;                // autoboxing: int -> Integer
int unboxed = boxed;               // unboxing: Integer -> int
int parsed = Integer.parseInt("123");      // String -> int
double dd = Double.parseDouble("3.5");     // String -> double
String s = String.valueOf(99);             // int -> String
String s2 = Integer.toString(99);          // another way
Integer v = Integer.valueOf("77");         // String -> Integer (object)
System.out.println(boxed + unboxed + parsed + " " + dd + " " + s + s2 + " " + v);  // prints 207 3.5 9999 77 (42 + 42 + 123 add first)
System.out.println(Character.isLetter('a') + " " + Character.toUpperCase('a')); // true A
```

**Integer cache trap (very popular interview question):**
```java
Integer a = 127, b = 127;  // both inside the cache -128..127
System.out.println(a == b);       // true: values -128..127 are cached, same object
Integer c = 128, d = 128;  // both outside the cache
System.out.println(c == d);       // false: outside cache, two different objects
System.out.println(c.equals(d));  // true: equals compares the VALUE
```
Rule: compare wrapper objects with `.equals()`, never `==`.

**Null unboxing trap:**
```java
Integer count = null;          // e.g. a value missing from a map or DB
try {  // try the risky line
    int n = count;             // unboxing null -> NullPointerException
} catch (NullPointerException e) {  // Java throws when it unboxes null
    System.out.println("NPE: cannot unbox null"); // expected exception
}
```

## 8. String basics
> **In one line:** a String is an unchangeable piece of text, compared with `.equals`, never with `==`.
>
> **Picture:** a printed sticker: you cannot change a letter on it, you print a new sticker.

`String` is a **class** (reference type), not a primitive, but Java gives it special treatment so it feels simple. Day 9 goes deep; here are the basics.

```java
String first = "Vignesh";                 // a String literal
String full = first + " S";               // + joins (concatenates) strings
System.out.println(full.length());        // 9 characters
System.out.println(full.charAt(0));       // 'V' (positions start at 0)
System.out.println(full.toUpperCase());   // VIGNESH S
System.out.println(full.contains("nesh")); // true
System.out.println("Count: " + 5 + 5);    // Count: 55 (left to right: text + 5 = text, then + 5)
System.out.println("Count: " + (5 + 5));  // Count: 10 (brackets first)
System.out.println(5 + 5 + " items");     // 10 items (number addition happens first)
String a = "hi";  // a literal: shared from the string pool
String b = new String("hi");  // new always makes a fresh object
System.out.println(a == b);               // false: different objects
System.out.println(a.equals(b));          // true: same text. ALWAYS use equals for Strings
```
`char` vs `String`: `'A'` (single quotes) is one character, a primitive. `"A"` (double quotes) is a String object of length 1.

## 9. Scope (where a variable lives)
> **In one line:** a variable lives only between the `{ }` where it was declared.
>
> **Picture:** a hotel room key that only works on its own floor.

```java
int outer = 1;                 // visible in the whole method from here on
{
    int inner = 2;             // only visible inside these braces
    System.out.println(outer + inner); // 3
}
// System.out.println(inner);  // does not compile: inner is out of scope here
for (int i = 0; i < 2; i++) {  // i only exists inside the loop
    System.out.println("i = " + i);  // prints i = 0, then i = 1
}
```

## 10. Time and space complexity
> **In one line:** how much time and memory each variables and types operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

Reading or writing a variable is **O(1)** time (constant, instant). Each primitive takes a fixed amount of memory (its size from the table), so a handful of variables is **O(1)** space. Choosing `long` over `int` doubles the memory per value, which matters when you store millions of them (e.g. an array of 10 million timestamps: 40 MB as `int`, 80 MB as `long`).

## 11. Common mistakes
> **In one line:** the bugs people really make with variables and types, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Using a local variable before giving it a value (compile error).
- Forgetting `L` on big long literals or `f` on float literals.
- Expecting `(int) 9.99` to round to 10 (it truncates to 9).
- Expecting `7 / 2` to be 3.5 (integer division gives 3).
- Comparing Strings or wrapper objects with `==` instead of `.equals()`.
- Using `double` for money (use `BigDecimal` or store paise/cents in a `long`).
- Unboxing a `null` wrapper → `NullPointerException`.
- Ignoring overflow when multiplying ints (e.g. `int ms = days * 24 * 60 * 60 * 1000;` overflows after ~24 days; use `long` and `24L`).
- `017` is octal 15, not seventeen.

### Every-corner checklist (run through it before you say "done")
- **Overflow is silent:** `int` maths wraps without any error. `Math.abs(Integer.MIN_VALUE)` and `-Integer.MIN_VALUE` are both still `-2147483648`. Use `long`, or `Math.addExact` / `Math.multiplyExact`, which throw on overflow.
- **Compound assignment hides a cast:** `byte b = 10; b = b + 1;` does not compile, but `b += 300;` compiles and quietly stores `(byte) 310` = **54**.
- **Double→int casts never throw:** `(int) Double.NaN` is 0, `(int) 1e20` is `Integer.MAX_VALUE`, and `(int) -2.9` is −2 (towards zero, not down).
- **NaN and −0.0:** `nan == nan` is `false` (use `Double.isNaN`), but `Double.valueOf(nan).equals(nan)` is `true`. `0.0 == -0.0` is `true`, yet `1 / 0.0` is `Infinity` and `1 / -0.0` is `-Infinity`. Dividing an `int` by 0 throws `ArithmeticException`, but dividing a `double` by 0 does not.
- **`Double.MIN_VALUE` is positive:** it is the smallest positive double (about 4.9 × 10⁻³²⁴), not the most negative one. For "very negative" use `-Double.MAX_VALUE` or `Double.NEGATIVE_INFINITY`.
- **`char` is an unsigned number (0..65535):** `'a' + 1` is the int `98`, `(char) ('a' + 1)` is `'b'`, and `c++` on a char gives `'b'`. `'A' + 'B' + ""` is `"131"`, but `"" + 'A' + 'B'` is `"AB"`.
- **The wrapper cache also applies to `Long`, `Short`, `Byte` and `Character`:** `Long x = 127L, y = 127L; x == y` is `true`, but for 128 it is `false`. Always use `.equals`. `Integer.valueOf(5).equals(5L)` is `false` (Integer vs Long).
- **Parsing:** `Integer.parseInt(" 5")` throws `NumberFormatException` (call `trim()` or `strip()` first). `"+5"` and `"-0"` parse fine. `parseInt("2147483648")` throws, because it doesn't fit.
- **`float` precision:** a float holds about 7 significant digits, so `float f = 16777217;` stores 16777216. `0.1 + 0.2 == 0.3` is `false` for doubles. (For floats it happens to be `true`, which is no reason to trust it.) Compare decimals with a tolerance, or use `BigDecimal`.
- **`var`:** `var x = 10;` is an `int` and `var y = 10L;` is a `long`. `var` needs a value (`var z;` doesn't compile) and works only for local variables.
- **Locals have no default value:** reading an uninitialised local is a compile error, while fields default to 0, `false` or `null`.

- **`(byte) 200` is −56:** narrowing keeps only the lowest 8 bits (`11001000`), and a top bit of 1 means negative: 200 − 256 = −56 (proved bit by bit in section 14e).
- **The cast can come too late:** `(double) (7 / 2)` is `3.0` because the division already happened in `int`; `(double) 7 / 2` is `3.5`.
- **`char` with `++` and `+=` stays a `char`:** `char c = 'A'; c++; c += 2;` gives `'D'`, but `c + 1` is the `int` 69.
- **Widening to `float` can change the number:** `float f = 16_777_217;` stores 16,777,216, with no cast and no warning (checked 500 times in 14f).
- **`Integer.toHexString(-1)` is `ffffffff`:** negatives are shown as their unsigned bit pattern, not with a minus sign.
- **`javac -Xlint:all` warns about hidden casts (JDK 20+):** `b += 300` on a `byte` compiles, but the `lossy-conversions` lint flags it as "possibly lossy".
- **`Long` literals and `int` maths:** `long ms = 30 * 24 * 60 * 60 * 1000;` is already wrong before it reaches `long` (−1,702,967,296); one `L` on the first number fixes it.

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about variables and types, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **How many primitive types does Java have? Name them.** Eight: `byte, short, int, long, float, double, char, boolean`.
2. **Size of `char` in Java and why?** 2 bytes, because Java uses Unicode (UTF-16 code units), not 1-byte ASCII like C.
3. **Default value of a local variable?** None. Locals must be assigned before use. Fields get defaults (0, false, null...).
4. **Difference between `int` and `Integer`?** `int` is a primitive holding a value, can't be null, no methods. `Integer` is a wrapper object, can be null, usable in collections, has helper methods.
5. **What is autoboxing?** Automatic conversion from primitive to its wrapper (`int` → `Integer`); unboxing is the reverse.
6. **Why does `Integer a=127,b=127; a==b` give true but 128 gives false?** `Integer.valueOf` caches -128 to 127, so those return the same object; 128 creates new objects, and `==` compares references.
7. **Widening vs narrowing?** Widening goes to a larger type automatically and safely; narrowing goes to a smaller type, needs an explicit cast, and may lose data.
8. **What is `(byte) 130`?** -126. 130 − 256 = −126 (wraps around).
9. **Why is `0.1 + 0.2 != 0.3`?** Binary floating point can't represent 0.1 exactly; use `BigDecimal` for exact decimals.
10. **Is `String` a primitive?** No, it's a class in `java.lang`, a reference type, immutable.
11. **What does `var` do? Is Java dynamically typed now?** `var` lets the compiler infer the type of a local variable at compile time. The type is still fixed; Java stays statically typed. `var` only works for local variables with an initializer.
12. **What is `final` on a variable?** It can be assigned only once. For a reference, the reference can't change, but the object it points to can still be modified.
13. **Result of `byte b = 10; b = b + 1;`?** Compile error (`b + 1` is `int`). `b += 1;` or `b++` compile because they include an implicit cast.
14. **What is the max value of `int` and what happens if you add 1?** 2,147,483,647; adding 1 overflows to -2,147,483,648 silently.

15. **What is `(byte) 200` and why?** −56. Only the lowest 8 bits `11001000` are kept; with the top bit set, the value is 200 − 256.
16. **What does `(int) Double.NaN` give, and `(int) 1e20`?** 0 and `Integer.MAX_VALUE` (2,147,483,647). A double-to-int cast never throws; it saturates at the ends of the range.
17. **Why is `0.1 + 0.2 == 0.3` false but `0.5 + 0.25 == 0.75` true?** 0.5 and 0.25 are powers of two and are stored exactly; 0.1 and 0.2 are endless fractions in binary and are rounded.
18. **What is the difference between `Double.compare(0.0, -0.0)` and `0.0 == -0.0`?** `==` says they are equal; `Double.compare` (and `Double.equals`) treats −0.0 as smaller, so it returns 1. Likewise `NaN == NaN` is false but `Double.valueOf(NaN).equals(NaN)` is true.
19. **How much memory does an `Integer` take compared with an `int`?** An `int` is 4 bytes. An `Integer` object is usually 16 bytes on a 64-bit JVM with compressed pointers (12-byte header + 4-byte value), plus a 4-byte reference to it. So a `List<Integer>` of a million numbers uses about 5 times the memory of an `int[]`.
20. **Can the Integer cache be made bigger?** Yes, the upper end with `-XX:AutoBoxCacheMax=<n>` (or `java.lang.Integer.IntegerCache.high`). The range −128..127 is the minimum the language guarantees, which is exactly why `==` on wrappers is never safe.
21. **Why does `"" + 'A' + 'B'` give `AB` but `'A' + 'B' + ""` give `131`?** `+` is left to right: in the first, the String comes first and every `char` is joined as a letter; in the second, the two chars are added as numbers (65 + 66) first.
22. **Why must a `long` literal above 2,147,483,647 have an `L`?** Without it, the number is an `int` literal, and the compiler rejects it as "integer number too large" before it ever reaches the `long` variable.
23. **What is the default type of `5` and of `5.0`?** `int` and `double`. That is why `float f = 5.0;` does not compile and needs `5.0f`.
24. **Is `var` allowed for fields, parameters or return types?** No. Only for local variables with an initialiser (and in `for` loops and lambda parameters). `var x = null;` does not compile either: there is no type to infer.
25. **Time and space: what does converting an `int` to a String cost?** O(digits) time, at most 11 characters for an `int`, so effectively O(1); the result is a new String object.
26. **What is printed by `System.out.println(1_0 + 0_10)`?** 18. Underscores are just spacing, so `1_0` is 10; `0_10` starts with 0, so it is octal 10 = 8.

## 13. Scenario-based questions
> **In one line:** real work situations where variables and types decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A report counts bytes transferred per day and suddenly shows a negative total. What happened?**
   The total was stored in an `int` and overflowed past ~2.1 GB. Use `long` (and `Math.addExact` if you want an exception on overflow instead of silent wrap).
2. **You parse a WildFly `server.log` line like `2026-12-01 10:15:32,481 ERROR [..] took 1532 ms` and need the number 1532. Which type and how?**
   Extract the text `"1532"` and convert with `Integer.parseInt` (or `Long.parseLong` if durations can be huge). Wrap it in try/catch for `NumberFormatException` because log lines can be malformed.
3. **An invoice total shows ₹99.99999999 instead of ₹100.00. Why, and how do you fix it?**
   `double` arithmetic has binary rounding errors. Use `BigDecimal` with a `String` constructor and `setScale(2, RoundingMode.HALF_UP)`, or store amounts in paise as `long`.
4. **A colleague's code `if (order.getQuantity() == otherOrder.getQuantity())` passes tests (small numbers) but fails in production for big orders. Why?**
   `getQuantity()` returns `Integer`. Values -128..127 come from a cache so `==` works by luck; larger values are different objects. Use `.equals()` or `Objects.equals()`, or compare unboxed `int` values.
5. **A service crashes with `NullPointerException` on the line `int retries = config.get("retries");`. The map clearly exists. What's wrong?**
   The key is missing, so `get` returns `null`, and unboxing `null` into `int` throws NPE. Use `getOrDefault("retries", 3)` or check for null.
6. **A timeout computed as `int timeoutMs = days * 24 * 60 * 60 * 1000;` works for 1 day but is negative for 30 days. Fix it.**
   The multiplication overflows `int`. Write `long timeoutMs = days * 24L * 60 * 60 * 1000;` so the arithmetic happens in `long` from the start.

## 14. Practice tasks
> **In one line:** problems to solve on your own so that variables and types becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Declare one variable of each primitive type, print all of them, and print `MIN_VALUE`/`MAX_VALUE` of each number wrapper.
2. Convert `"250"` and `"3.75"` from text to numbers, add them, and print the result.
3. Predict, then check: `(int) 3.99`, `(byte) 200`, `(char) 98`, `10 / 4`, `10 / 4.0`, `"a" + 1 + 2`, `1 + 2 + "a"`.
4. Store the number of milliseconds in 30 days correctly.
5. Write a tiny program that has a `final int MAX_ERRORS = 5;` and an `errorCount` variable; print whether the count exceeded the limit.

## 14b. How it works inside (built-ins used in this note)
> **In one line:** autoboxing, parsing and rounding are ordinary method calls inside the JDK, and you can rewrite each one.
>
> **Picture:** opening the back of a clock to see the gears that move the hands.

_Added 2 Dec 2026. "Inside" code is simplified, but the idea matches the real JDK source._

### Autoboxing → `Integer.valueOf(int)`, unboxing → `intValue()`
**Picture:** autoboxing is putting a toy into a gift box. Java does it for you without saying so. The compiler secretly rewrites your code:
```java
Integer boxed = 42;          // what you write
Integer boxed = Integer.valueOf(42);   // what the compiler actually produces
int n = boxed;               // what you write
int n = boxed.intValue();    // what the compiler produces (NPE here if boxed is null!)
```
And `valueOf` is where the famous cache lives:
```java
public static Integer valueOf(int i) {                  // simplified JDK code
    if (i >= -128 && i <= 127)                          // small, popular numbers...
        return IntegerCache.cache[i + 128];             // ...hand back a ready-made shared box
    return new Integer(i);                              // otherwise make a brand-new box
}
```
- Time O(1), space O(1) per call (a new 16-byte object when outside the cache).
- The cache (256 objects) is built once when the class loads. Its upper limit can be raised with the JVM flag `-XX:AutoBoxCacheMax=<n>`, which is another reason never to rely on `==`.
- `Byte`, `Short`, `Long`, and `Character` (0 to 127) cache too. `Boolean` has just `TRUE`/`FALSE`. **`Float` and `Double` have no cache.**

### `Integer.parseInt(String)`
```java
static int parseInt(String s) {                     // simplified
    if (s == null || s.isEmpty()) throw new NumberFormatException(); // nothing to read
    int i = 0; boolean negative = false;            // position, sign
    if (s.charAt(0) == '-' || s.charAt(0) == '+') { // optional sign in front
        negative = s.charAt(0) == '-'; i++;         // remember it, skip it
    }
    int result = 0;                                 // number built so far
    for (; i < s.length(); i++) {                   // each character left to right
        int digit = s.charAt(i) - '0';              // '7' - '0' = 7 (char codes 55 - 48)
        if (digit < 0 || digit > 9) throw new NumberFormatException(); // not a digit
        result = result * 10 + digit;               // shift one place left, add the digit
        // the real code also checks here that result hasn't passed int's range
    }
    return negative ? -result : result;             // put the sign back
}
```
- Time O(k) for k characters, space O(1).
- Gotchas: `" 42"` (a space) throws, so call `.trim()` first. `"2147483648"` throws (too big for int). `"1_000"` throws (underscores only work in source code literals).

### `Integer.toString(int)` / `String.valueOf(int)`
`String.valueOf(99)` just calls `Integer.toString(99)`, which peels off digits from the right:
```java
char[] buf = new char[11];               // the longest int, "-2147483648", has 11 chars
int pos = buf.length;                    // fill from the right end
int n = Math.abs(value);                 // work with the positive part (real code handles MIN_VALUE)
do {  // at least one round, so 0 still gives "0"
    buf[--pos] = (char) ('0' + n % 10);  // last digit → its character
    n /= 10;                             // chop that digit off
} while (n > 0);  // stop when no digits are left
if (value < 0) buf[--pos] = '-';         // add the minus sign
return new String(buf, pos, buf.length - pos); // the filled part only
```
- Time O(d), where d = number of digits (at most 10), so effectively O(1). Space: one small String.

### `Math.round(double)` vs cast `(int)`
```java
long round(double x) { return (long) Math.floor(x + 0.5); } // the idea: add half, then cut down
```
- `Math.round(2.5)` = 3, `Math.round(-2.5)` = **−2** (it rounds half *up*, toward positive infinity). `(int) -2.5` = −2 (a cast just chops toward zero).
- `Math.round(double)` returns a **long**; `Math.round(float)` returns an **int**. `Math.floor`/`Math.ceil` return a **double** (`Math.floor(2.7)` = `2.0`).
- O(1) time and space.

### `Math.addExact(a, b)`: overflow detection
```java
static int addExact(int x, int y) {  // the JDK idea, in plain code
    int r = x + y;                               // may wrap around
    if (((x ^ r) & (y ^ r)) < 0)                 // sign of result differs from BOTH inputs?
        throw new ArithmeticException("integer overflow"); // then it wrapped
    return r;  // no wrap: the true sum
}
```
**Why that works:** two positives can only give a negative (or two negatives a positive) if they wrapped. XOR of two numbers is negative exactly when their signs differ. O(1). There's also `multiplyExact`, `subtractExact`, and `toIntExact(long)`.

### `new BigDecimal("0.1").add(...)`
A BigDecimal stores an **unscaled whole number** plus a **scale** (how many digits sit after the dot): `0.1` = 1 with scale 1, `12.50` = 1250 with scale 2. Adding lines up the scales and adds the whole numbers exactly, like adding paise instead of rupees. No binary fractions, so no rounding errors.
- Time O(digits) per operation, much slower than `double`, but exact.
- Trap: `new BigDecimal(0.1)` (a double, not a String) captures the binary error: `0.1000000000000000055511151231257827...`. Use the String constructor or `BigDecimal.valueOf(0.1)`.
- Trap: `new BigDecimal("2.0").equals(new BigDecimal("2.00"))` is **false** (different scales). Compare values with `compareTo(...) == 0`.

### `Character.toUpperCase('a')`, `Character.isDigit('5')`
For plain English letters it's simple maths on the code: `'a'` (97) − 32 = `'A'` (65). The real methods look the character up in Unicode tables, so they also work for letters like `'é'`. O(1).

### Run it yourself: `Day2Inside.java`
All five "inside" versions above, as one program you can run. It checks each against the real JDK on a million random values (expect `mismatches: 0`) and then shows the rounding traps. javac prints a deprecation note for `new Integer(...)`; that's expected, because the real JDK is the only place that should build boxes by hand.
```java
import java.util.Random;                                   // random test values

public class Day2Inside {                                   // simple versions of Day 2 built-ins, checked against the JDK
    static final Integer[] CACHE = new Integer[256];        // our own box cache for -128..127
    static {                                                // runs once when the class loads
        for (int i = 0; i < 256; i++) CACHE[i] = new Integer(i - 128); // build every small box up front
    }

    @SuppressWarnings("removal")                            // new Integer(...) is deprecated, used only to show the idea
    static Integer myValueOf(int i) {                        // what autoboxing calls
        if (i >= -128 && i <= 127) return CACHE[i + 128];   // small number: hand back the shared box
        return new Integer(i);                              // big number: make a fresh box
    }

    static int myParseInt(String s) {                        // text to int, with the range check
        if (s == null || s.isEmpty()) throw new NumberFormatException("empty"); // nothing to read
        int i = 0; boolean neg = false;                     // position and sign
        if (s.charAt(0) == '-' || s.charAt(0) == '+') {     // optional sign
            neg = s.charAt(0) == '-'; i++;                  // remember it and skip it
            if (s.length() == 1) throw new NumberFormatException("sign only"); // "-" alone is not a number
        }
        long result = 0;                                    // long so we can spot overflow before it happens
        for (; i < s.length(); i++) {                       // each character left to right
            int d = s.charAt(i) - '0';                      // character code to digit value
            if (d < 0 || d > 9) throw new NumberFormatException("bad char"); // not a digit
            result = result * 10 + d;                       // shift left one place, add the digit
            if (result > 2147483648L) throw new NumberFormatException("too big"); // past every int, stop early
        }
        if (neg) result = -result;                          // put the sign back
        if (result < Integer.MIN_VALUE || result > Integer.MAX_VALUE) throw new NumberFormatException("range"); // e.g. +2147483648
        return (int) result;                                // safe now
    }

    static String myToString(int value) {                    // int to text, peeling digits from the right
        char[] buf = new char[11];                          // "-2147483648" is the longest, 11 chars
        int pos = buf.length;                               // fill from the right end
        long n = Math.abs((long) value);                    // long, so MIN_VALUE does not overflow
        do {                                                // at least once, so 0 prints "0"
            buf[--pos] = (char) ('0' + n % 10);             // last digit to its character
            n /= 10;                                        // chop that digit off
        } while (n > 0);                                    // until no digits are left
        if (value < 0) buf[--pos] = '-';                    // minus sign in front
        return new String(buf, pos, buf.length - pos);      // only the filled part
    }

    static long myRound(double x) { return (long) Math.floor(x + 0.5); } // the textbook idea: add half, cut down

    static int myAddExact(int x, int y) {                    // add, but complain about wrap-around
        int r = x + y;                                      // may wrap
        if (((x ^ r) & (y ^ r)) < 0) throw new ArithmeticException("integer overflow"); // sign differs from both inputs
        return r;                                           // no wrap
    }

    public static void main(String[] args) {  // run the checks
        System.out.println(myValueOf(127) == myValueOf(127)); // same cached box: true
        System.out.println(myValueOf(128) == myValueOf(128)); // two fresh boxes: false
        Integer a = 127, b = 127, c = 128, d = 128;          // real autoboxing
        System.out.println((a == b) + " " + (c == d));        // the JDK agrees: true false

        Random rnd = new Random(7);                          // fixed seed so the run repeats
        int bad = 0;                                         // count disagreements
        for (int t = 0; t < 1_000_000; t++) {                // a million random ints
            int v = rnd.nextInt();                           // any int, negative too
            String s = Integer.toString(v);                  // the JDK's text
            if (!myToString(v).equals(s)) bad++;             // our text must match
            if (myParseInt(s) != v) bad++;                   // and parse back to the same number
            int w = rnd.nextInt();                           // a second operand
            boolean jdkThrows = false, mineThrows = false;   // did each version detect overflow?
            try { Math.addExact(v, w); } catch (ArithmeticException e) { jdkThrows = true; }  // does the JDK detect overflow?
            try { myAddExact(v, w); } catch (ArithmeticException e) { mineThrows = true; }  // does our version agree?
            if (jdkThrows != mineThrows) bad++;              // must agree every time
        }
        String[] edge = {"-2147483648", "2147483647", "2147483648", "+7", "-", "", " 42", "1_000", "007"}; // tricky inputs
        for (String s : edge) {                              // compare JDK and ours on each
            String jdk, mine;                                // results as text
            try { jdk = "" + Integer.parseInt(s); } catch (NumberFormatException e) { jdk = "NFE"; }  // the JDK answer, or NFE
            try { mine = "" + myParseInt(s); } catch (NumberFormatException e) { mine = "NFE"; }  // our answer, or NFE
            if (!jdk.equals(mine)) bad++;                    // must agree
            System.out.print("[" + s + "]=" + jdk + " ");    // show the JDK answer
        }
        System.out.println();  // end the edge-case line
        System.out.println("mismatches: " + bad);            // expect 0

        double[] r = {2.5, -2.5, 2.4999, 0.49999999999999994, 4503599627370497.0}; // rounding traps
        for (double x : r)                                   // compare the textbook idea with the JDK
            System.out.println(x + " -> Math.round=" + Math.round(x) + " floor(x+0.5)=" + myRound(x));  // the two answers side by side
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
true
false
true false
[-2147483648]=-2147483648 [2147483647]=2147483647 [2147483648]=NFE [+7]=7 [-]=NFE []=NFE [ 42]=NFE [1_000]=NFE [007]=7 
mismatches: 0
2.5 -> Math.round=3 floor(x+0.5)=3
-2.5 -> Math.round=-2 floor(x+0.5)=-2
2.4999 -> Math.round=2 floor(x+0.5)=2
0.49999999999999994 -> Math.round=0 floor(x+0.5)=1
4.503599627370497E15 -> Math.round=4503599627370497 floor(x+0.5)=4503599627370498
```
**What the last lines teach:**
- `0.49999999999999994 + 0.5` is exactly `1.0` in double arithmetic (the sum rounds up), so the textbook "add half and floor" gives 1. Since Java 7, `Math.round` handles this case and returns 0.
- Above 2⁵² every double is a whole number and the gap between doubles is 1 or more, so `x + 0.5` itself gets rounded and the trick goes wrong again. The real `Math.round` works on the bits of the double instead of adding 0.5.
- `myParseInt` adds up the digits in a `long` and stops once the value passes 2,147,483,648. That gives the same range check as the JDK (which uses negative accumulation to avoid needing a long) without the hard-to-read trick.

## 14c. Correction and extra precision note
> **In one line:** a correction and the exact rules behind decimal precision.
>
> **Picture:** a red-pen note in the margin that says "careful, this line is subtly wrong; here is the exact version".

- **Widening isn't always lossless.** `int → float`, `long → float`, and `long → double` are automatic, but they can lose precision, because a float keeps only about 7 significant digits:
```java
int big = 123_456_789;           // 9 significant digits
float f = big;                   // automatic widening, no cast needed...
System.out.println((int) f);     // ...but prints 123456792 (precision lost!)
```
So the rule is: widening never loses the **size** (magnitude), but going to `float`/`double` can lose the **last digits**.

## 14d. More scenario-based questions
> **In one line:** real work situations where variables and types decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A ticket ID like `"00123"` is stored in an `int` and later shown as `123`. Support can't find the ticket. What went wrong?**
   Leading zeros aren't part of a number. IDs, phone numbers, PIN codes, and vessel codes are *labels*, not quantities, so store them as `String`. Rule of thumb: if you'd never do maths on it, it's not a number.
8. **A download size of 3.5 GB stored as `int bytes` shows a negative number. The developer changes it to `long bytes = (long) (count * chunkSize);` but it's still negative. Why?**
   The multiplication `count * chunkSize` is still done in `int` inside the brackets. Cast one operand first: `(long) count * chunkSize`.
9. **`double total = 0; for 10 times: total += 0.1;` then `if (total == 1.0)` is false. How do you fix the comparison?**
   Never compare doubles with `==`. Use a tolerance: `Math.abs(total - 1.0) < 1e-9`. Or use `BigDecimal`, or count in whole units (e.g. paise in a `long`).
10. **An API returns `Integer retryCount`, sometimes `null`. `int retries = api.getRetryCount();` crashes in production but never in tests. Why?**
   Unboxing `null` throws `NullPointerException`. Tests always had a value. Fix it with `Integer r = api.getRetryCount(); int retries = (r != null) ? r : 3;` or `Objects.requireNonNullElse(r, 3)`.

11. **A sensor sends temperatures as signed bytes. A value of 200 arrives as −56 in the Java service. Is the data corrupted?**
    No. The same 8 bits mean 200 when read as unsigned and −56 as a signed `byte`. Convert with `Byte.toUnsignedInt(b)` (or `b & 0xFF`) when the protocol says the byte is unsigned.
12. **A dashboard shows 123,456,792 users, but the database says 123,456,789. The value passes through a `float` in one helper method. Explain.**
    A `float` keeps only 24 bits of precision (about 7 digits), so 123,456,789 is rounded to the nearest float, 123,456,792. Use `int`, `long` or `double` for counts.
13. **A batch job uses `Map<String, Integer>` counts and compares `if (counts.get(a) == counts.get(b))`. It works in tests (small counts) and fails in production. Why?**
    `==` compares the two `Integer` objects; only values −128..127 come from the cache. Use `Objects.equals(counts.get(a), counts.get(b))` or `.equals` after a null check.
14. **A colleague writes `long fileSize = Integer.MAX_VALUE + 1;` to test big files and gets −2147483648. Fix it.**
    The addition happens in `int` before the result is widened. Write `Integer.MAX_VALUE + 1L` (or `(long) Integer.MAX_VALUE + 1`).
15. **A pricing service stores `0.1` in a `double`, multiplies by 3 and prints `0.30000000000000004` on the invoice. Give two correct fixes.**
    Use `BigDecimal` built from the String `"0.1"` (and `setScale(2, RoundingMode.HALF_UP)` for display), or store whole paise in a `long` (10 paise × 3 = 30 paise) and format only when printing.
16. **A memory profile shows 400 MB of `Integer` objects from a list of 20 million IDs. What would you change?**
    Store them in an `int[]` (about 80 MB) or a primitive-collection library instead of `List<Integer>`, which pays an object header and a reference per number (see question 19).

**Practice:** solve [day-02-practice-problems.md](day-02-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14e. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small experiments that print what Java really stores when numbers overflow, get cast, boxed, or rounded.
>
> **Picture:** a magnifying glass over the jars: you see exactly what ended up inside each one.

Eight small experiments that show, with real JDK 21 output, the type rules in this note. Guess first (the table), then read the output below the program.

| Trace | Question to answer first | Answer |
|---|---|---|
| 1 | what comes after 2147483647? | −2147483648 |
| 2 | `(byte) 300` and `(byte) 200`? | 44 and −56 |
| 3 | `a / b`, `(double) a / b`, `(double) (a / b)` for 7 and 2? | 3.0, 3.5, 3.0 |
| 4 | for which values is `p == q` true for two `Integer`s? | −128..127 only |
| 5 | `'A'`, then `c++` and `c += 2`? | `D` |
| 6 | does 16777217 survive a trip through `float`? | no, it becomes 16777216 |
| 7 | is ten times 0.1 equal to 1.0? | no: 0.9999999999999999 |
| 8 | what does unboxing a missing map value do? | `NullPointerException` |

```java
import java.util.*;                                            // Map, HashMap

public class Day2Trace {                                       // eight small experiments with types, printed step by step
    static String bits(int v, int n) {                         // the lowest n bits of v, as 0s and 1s
        String s = Integer.toBinaryString(v);                  // all bits without leading zeros
        s = "0".repeat(Math.max(0, 32 - s.length())) + s;      // pad to 32 bits
        return s.substring(32 - n);                            // keep the last n
    }

    public static void main(String[] args) {                   // the eight traces
        System.out.println("1. counting past the top of an int:"); // overflow
        int x = Integer.MAX_VALUE - 2;                         // start 3 below the top
        for (int step = 1; step <= 4; step++) {                // four additions of 1
            x = x + 1;                                         // may wrap
            System.out.println("   step " + step + ": " + x);  // watch it jump to negative
        }

        System.out.println("2. (byte) 300 keeps the lowest 8 bits:"); // narrowing
        System.out.println("   300 = " + bits(300, 16) + ", low 8 bits " + bits(300, 8) + " = " + (byte) 300); // 44
        System.out.println("   200 = " + bits(200, 16) + ", low 8 bits " + bits(200, 8) + " = " + (byte) 200 + " (top bit 1 means negative)"); // -56

        System.out.println("3. where the division happens:");  // promotion
        int a = 7, b = 2;                                      // two ints
        double d1 = a / b;                                     // int division first, then widened
        double d2 = (double) a / b;                            // a is a double before dividing
        double d3 = (double) (a / b);                          // the cast comes too late
        System.out.println("   a / b -> " + d1 + "   (double) a / b -> " + d2 + "   (double) (a / b) -> " + d3); // 3.0 3.5 3.0

        System.out.println("4. the Integer cache:");           // boxing identity
        for (int v : new int[]{-129, -128, 127, 128}) {        // the edges of the cache
            Integer p = v, q = v;                              // two autoboxed copies
            System.out.println("   " + v + ": p == q is " + (p == q) + ", p.equals(q) is " + p.equals(q)); // same object only inside -128..127
        }

        System.out.println("5. char arithmetic:");             // chars are numbers
        char c = 'A';                                          // code 65
        c++;                                                   // ++ keeps the char type: 'B'
        c += 2;                                                // compound assignment casts back: 'D'
        System.out.println("   after c++ and c += 2: " + c + " (code " + (int) c + "), 'A' + 1 = " + ('A' + 1) + ", (char) ('A' + 1) = " + (char) ('A' + 1)); // D 68 66 B

        System.out.println("6. float keeps about 7 digits:");  // precision of widening
        for (int v : new int[]{16_777_215, 16_777_216, 16_777_217, 123_456_789}) { // around 2^24
            float f = v;                                       // automatic widening, no cast
            System.out.println("   " + v + " -> float -> back to int: " + (int) f + (v == (int) f ? "" : "   (changed!)")); // the last digits may change
        }

        System.out.println("7. adding 0.1 ten times:");        // binary decimals
        double total = 0;                                      // the running sum
        for (int i = 1; i <= 10; i++) { total += 0.1; if (i % 3 == 0 || i == 10) System.out.println("   after " + i + ": " + total); } // tiny errors pile up
        System.out.println("   total == 1.0 ? " + (total == 1.0) + ", close enough ? " + (Math.abs(total - 1.0) < 1e-9)); // compare with a tolerance

        System.out.println("8. unboxing null:");               // NPE
        Map<String, Integer> cfg = new HashMap<>();            // a config map without the key
        Integer boxed = cfg.get("retries");                    // null: the key is missing
        try { int r = boxed; System.out.println("   " + r); }  // unboxing calls boxed.intValue()
        catch (NullPointerException e) { System.out.println("   NullPointerException; getOrDefault gives " + cfg.getOrDefault("retries", 3)); } // the safe way
    }
}
```
```text
1. counting past the top of an int:
   step 1: 2147483646
   step 2: 2147483647
   step 3: -2147483648
   step 4: -2147483647
2. (byte) 300 keeps the lowest 8 bits:
   300 = 0000000100101100, low 8 bits 00101100 = 44
   200 = 0000000011001000, low 8 bits 11001000 = -56 (top bit 1 means negative)
3. where the division happens:
   a / b -> 3.0   (double) a / b -> 3.5   (double) (a / b) -> 3.0
4. the Integer cache:
   -129: p == q is false, p.equals(q) is true
   -128: p == q is true, p.equals(q) is true
   127: p == q is true, p.equals(q) is true
   128: p == q is false, p.equals(q) is true
5. char arithmetic:
   after c++ and c += 2: D (code 68), 'A' + 1 = 66, (char) ('A' + 1) = B
6. float keeps about 7 digits:
   16777215 -> float -> back to int: 16777215
   16777216 -> float -> back to int: 16777216
   16777217 -> float -> back to int: 16777216   (changed!)
   123456789 -> float -> back to int: 123456792   (changed!)
7. adding 0.1 ten times:
   after 3: 0.30000000000000004
   after 6: 0.6
   after 9: 0.8999999999999999
   after 10: 0.9999999999999999
   total == 1.0 ? false, close enough ? true
8. unboxing null:
   NullPointerException; getOrDefault gives 3
```
**What the output teaches:**
- Overflow never warns: the step after the biggest `int` is the smallest one.
- A narrowing cast keeps the low bits, and the top kept bit decides the sign.
- A cast only affects what is right after it; `(double) (a / b)` is too late.
- The Integer cache covers exactly −128..127, so `==` on wrappers "works" only for small numbers.
- `float` silently rounds big `int`s; `double` sums of 0.1 drift, so compare with a tolerance.
- A missing map value is `null`, and unboxing it throws; use `getOrDefault`.

## 14f. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six type conversions rewritten as short plain code, each compared with real Java on 500 inputs.
>
> **Picture:** a recipe card for each machine in the kitchen: follow the card by hand and you get the same dish.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `(byte) v`, `(short) v`, `(char) v` | narrowing casts | keep the low 8 or 16 bits (`v & 0xFF`), subtract 256 or 65536 if the top bit is set (not for `char`) | O(1) | O(1) |
| `(int) d` | double to int | NaN → 0, too big → `MAX_VALUE`, too small → `MIN_VALUE`, else drop the fraction toward zero | O(1) | O(1) |
| `float f = intValue` | widening that may round | keep the top 24 significant bits, round half to even | O(1) | O(1) |
| `Integer.toHexString(v)` | base-16 text, unsigned | take 4 bits at a time with `& 15`, shift with `>>>` | O(8) = O(1) | O(1) |
| `Double.equals` | object equality for doubles | like `==`, except NaN equals NaN and 0.0 differs from −0.0 | O(1) | O(1) |
| `b += x` on a `byte` | compound assignment | `b = (byte) (b + x)` | O(1) | O(1) |

Each plain version is compared with the real behaviour on 500 inputs (fixed seed), including the edge values listed in the code.

```java
import java.util.*;                                            // Random

public class Day2Builtins {                                    // six type conversions rebuilt in plain code, 500 checks each
    static Random rnd = new Random(202);                       // fixed seed: same output every run
    static int ok;                                             // agreements in the current check

    static int myToByte(int v) { int low = v & 0xFF; return low >= 128 ? low - 256 : low; } // keep 8 bits; top bit set = negative
    static int myToShort(int v) { int low = v & 0xFFFF; return low >= 32768 ? low - 65536 : low; } // keep 16 bits
    static int myToChar(int v) { return v & 0xFFFF; }          // 16 bits, never negative
    static int myD2I(double d) {                               // (int) d, the JLS rules
        if (Double.isNaN(d)) return 0;                         // NaN becomes 0
        if (d >= Integer.MAX_VALUE) return Integer.MAX_VALUE;  // too big: stick at the top
        if (d <= Integer.MIN_VALUE) return Integer.MIN_VALUE;  // too small: stick at the bottom
        long whole = (long) Math.abs(d);                       // drop the fraction of the size
        return (int) (d < 0 ? -whole : whole);                 // put the sign back: toward zero
    }
    static float myI2F(int v) {                                // int -> float: round to 24 significant bits, ties to even
        if (v == 0) return 0f;                                 // nothing to round
        long a = Math.abs((long) v); int len = 64 - Long.numberOfLeadingZeros(a); // how many bits the number needs
        if (len > 24) { int drop = len - 24; long keep = a >> drop, rest = a & ((1L << drop) - 1), half = 1L << (drop - 1); // split off the extra bits
            if (rest > half || (rest == half && (keep & 1) == 1)) keep++; a = keep << drop; } // round half to even
        return (float) (v < 0 ? -a : a);                       // exact now: a fits in 24 bits
    }
    static String myHex(int v) {                               // Integer.toHexString: 4 bits per digit, unsigned
        if (v == 0) return "0"; StringBuilder b = new StringBuilder(); // the digits, collected backwards
        for (int u = v; u != 0; u >>>= 4) b.append("0123456789abcdef".charAt(u & 15)); // >>> brings in zeros, so negatives end too
        return b.reverse().toString();                         // most significant digit first
    }
    static boolean myDoubleEquals(double a, double b) {        // Double.valueOf(a).equals(b): compares the bit patterns
        if (Double.isNaN(a) && Double.isNaN(b)) return true;   // every NaN equals every NaN here
        if (a == 0 && b == 0) return (1 / a > 0) == (1 / b > 0); // 0.0 and -0.0 are different here
        return a == b;                                         // otherwise the normal comparison
    }
    static void report(String name) { System.out.printf("%-48s %d/500%n", name, ok); ok = 0; } // one line per check

    public static void main(String[] args) {                   // the six checks
        for (int i = 0; i < 500; i++) { int v = i < 4 ? new int[]{127, 128, -129, 300}[i] : rnd.nextInt(); if (myToByte(v) == (byte) v && myToShort(v) == (short) v && myToChar(v) == (char) v) ok++; } report("(byte), (short), (char) casts = keep the low bits"); // compare with the real Java result
        double[] special = {Double.NaN, 1e20, -1e20, 2.9, -2.9, 2147483647.5, -2147483648.9, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.0}; // the edge values
        for (int i = 0; i < 500; i++) { double d = i < special.length ? special[i] : (rnd.nextDouble() - 0.5) * Math.pow(10, rnd.nextInt(12)); if (myD2I(d) == (int) d) ok++; } report("(int) double: toward zero, NaN 0, saturates"); // compare with the real Java result
        for (int i = 0; i < 500; i++) { int v = i < 3 ? new int[]{16_777_217, 123_456_789, Integer.MIN_VALUE}[i] : rnd.nextInt() >> rnd.nextInt(16); float real = v; if (myI2F(v) == real) ok++; } report("int -> float widening rounds to 24 bits"); // compare with the real Java result
        for (int i = 0; i < 500; i++) { int v = i < 3 ? new int[]{0, -1, Integer.MIN_VALUE}[i] : rnd.nextInt(); if (myHex(v).equals(Integer.toHexString(v))) ok++; } report("Integer.toHexString (negatives as unsigned)"); // compare with the real Java result
        double[] pool = {0.0, -0.0, Double.NaN, 1.0, -1.0, 0.1 + 0.2, 0.3, Double.POSITIVE_INFINITY}; // values with surprising rules
        for (int i = 0; i < 500; i++) { double a = pool[rnd.nextInt(pool.length)], b = pool[rnd.nextInt(pool.length)]; if (myDoubleEquals(a, b) == Double.valueOf(a).equals(b)) ok++; } report("Double.equals vs == (NaN and -0.0)"); // compare with the real Java result
        for (int i = 0; i < 500; i++) { byte b = (byte) rnd.nextInt(); int add = rnd.nextInt(1000) - 500; byte real = b; real += add; if (real == myToByte(b + add)) ok++; } report("b += x on a byte = (byte) (b + x)"); // compare with the real Java result
    }
}
```
```text
(byte), (short), (char) casts = keep the low bits 500/500
(int) double: toward zero, NaN 0, saturates      500/500
int -> float widening rounds to 24 bits          500/500
Integer.toHexString (negatives as unsigned)      500/500
Double.equals vs == (NaN and -0.0)               500/500
b += x on a byte = (byte) (b + x)                500/500
```
**What the output teaches:**
- Every narrowing cast is "keep the low bits"; there is no rounding and no error.
- A double-to-int cast has four rules (NaN, too big, too small, toward zero), and none of them throws.
- `int` → `float` is automatic but rounds to 24 bits, half to even: that is where 16777217 → 16777216 comes from.
- `Double.equals` and `==` disagree on exactly two kinds of value: NaN and −0.0. Collections (`HashSet<Double>`, `HashMap` keys) use `equals`.
- `b += x` hides a cast. Compiling with `-Xlint:all` on JDK 21 prints a `lossy-conversions` warning for line 44 of this program, which is exactly the point of check 6.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Variable = labeled box; type = what kind of thing it holds; `=` means store.
- 8 primitives: byte(1) short(2) int(4) long(8) float(4) double(8) char(2) boolean.
- Locals have no defaults; fields do.
- Widening is automatic; narrowing needs a cast and may truncate/overflow.
- `int / int` = int. One `double` makes it decimal division.
- Wrappers: Integer, Character are the odd names; autoboxing/unboxing; cache -128..127; compare with `.equals()`.
- Unboxing `null` → NPE. Money → `BigDecimal`.
- `String` is a reference type; compare with `.equals()`.

**Next:** Operators, the tools that do maths and comparisons on these boxes.

---

## How it works inside: Scanner and String + int (added in the Day 2 redo lesson)
> **In one line:** `Scanner` cuts the input into words at spaces, and `"text" + number` builds a new String with a StringBuilder.
>
> **Picture:** a ticket checker who tears a long roll of tickets at every gap (the spaces), one ticket at a time.

### Scanner.next() and Scanner.nextInt()
- `Scanner` reads the input through a buffer. It skips whitespace (spaces, tabs, newlines), then collects characters until the next whitespace. That chunk is called a **token**.
- `next()` returns the token as a String.
- `nextInt()` takes the same token and turns it into a number, the way `Integer.parseInt` does. If the token isn't a number, it throws `InputMismatchException`.

Simple equivalent of `nextInt()` on a token:
```java
static int myParseInt(String token) {        // e.g. "28"
    int result = 0;                           // start at zero
    boolean negative = token.charAt(0) == '-';// is there a minus sign?
    int i = negative ? 1 : 0;                 // skip the sign if present
    for (; i < token.length(); i++) {         // look at each character
        int digit = token.charAt(i) - '0';    // '2' - '0' = 2
        result = result * 10 + digit;         // shift left one place, add the digit
    }
    return negative ? -result : result;       // put the sign back
}
```
- Time: O(k), where k is the token length. Space: O(k) for the token String.
- A common mistake: calling `nextInt()` and then `nextLine()`. The leftover newline makes `nextLine()` return an empty string.
- In CP, Scanner is slow for very large input. `BufferedReader` + `StringTokenizer` is faster.

### String + int concatenation
- `"Hi " + name + ", age " + age` gets compiled into one string-building step. Since Java 9 that's `StringConcatFactory` (invokedynamic); before that it was a `StringBuilder` chain. `age` becomes text through the same logic as `String.valueOf(int)`.
- Simple equivalent:
```java
StringBuilder sb = new StringBuilder();   // an empty, growable text box
sb.append("Hi ").append(name);            // add the pieces one by one
sb.append(", age ").append(age);          // append(int) writes the digits
String s = sb.toString();                 // freeze the result into a String
```
- Time and space: O(n), where n is the length of the final string.
- The trap: `+` runs left to right. `"Next year " + age + 1` gives `"Next year 281"`, because the left side is already a String. Writing `(age + 1)` adds the numbers first, giving 29.
- In a loop, `s = s + x` builds a new String every time, which is O(n²) overall. Use a `StringBuilder` instead.
