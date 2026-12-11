# Day 3: Operators

## 1. Simple explanation
> **In one line:** operators are the action symbols (`+`, `==`, `&&`, `?:`) that turn values into new values.
>
> **Picture:** the buttons on a calculator: the numbers are the values, and the buttons decide what happens to them.

An **operator** is a symbol that does something to values, like `+` adds and `>` compares. The values it works on are called **operands**. In `5 + 3`, the operator is `+` and the operands are `5` and `3`.

**Child-level picture:** operators are the buttons on a calculator. `+ - × ÷` do maths, and there are extra buttons for "is this bigger?" and "are both true?". Java has all of them, plus some special ones.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Operator** | A symbol that performs an action: `+`, `==`, `&&` |
| **Operand** | A value the operator acts on |
| **Expression** | Any combination that produces a value: `a + b * 2` |
| **Unary / binary / ternary** | Operator taking 1 / 2 / 3 operands: `-x`, `a + b`, `c ? a : b` |
| **Precedence** | Which operator goes first (like BODMAS in school maths) |
| **Associativity** | Direction when precedence is equal: left-to-right for most, right-to-left for `=` |
| **Short-circuit** | Stopping early when the answer is already known (`&&`, `\|\|`) |
| **Side effect** | An expression that also changes something, like `i++` changing `i` |
| **Truncation towards zero** | Integer division drops the fraction, moving the result towards 0 (example: `-7 / 2` is `-3`, not `-4`) |
| **Bit** | One binary digit, 0 or 1. An `int` is 32 bits (example: 5 is `101` in binary) |
| **Two's complement** | The way Java stores negative integers: flip all the bits and add 1 (example: `~5` is `-6`, because `~x = -x - 1`) |

### More words used in this note
Every other word that appears below, explained the first time you might need it.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Dividend / divisor** | In `a / b`, `a` is the dividend (what is shared) and `b` the divisor (how many shares) | in `17 / 5`, 17 is the dividend |
| **Quotient / remainder** | The whole result of a division, and what is left over | `17 / 5` = 3, `17 % 5` = 2 |
| **Modulus (`%`)** | The remainder operator | `10 % 3` is 1 |
| **Compound assignment** | An operator like `+=` that does the maths and stores the result back, with a hidden cast | `x += 5` |
| **Pre / post increment** | `++x` adds first and gives the new value; `x++` gives the old value, then adds | `int b = i++;` |
| **Relational operator** | Compares two values and gives a `boolean` | `a < b` |
| **Logical operator** | Joins booleans: `&&` (and), `!` (not), and the "or" operator (two vertical bars) | `ok && ready` |
| **Bitwise operator** | Works on each bit separately: `&`, `^`, `~`, and the single vertical bar for OR | `6 & 3` is 2 |
| **Shift** | Slides all bits left or right: `<<`, `>>` (keeps the sign), `>>>` (fills with zeros) | `1 << 3` is 8 |
| **Mask** | A number used with `&` to keep only some bits | `x & 0xFF` keeps the last 8 bits |
| **Floor / ceiling** | Rounding down (toward minus infinity) / up (toward plus infinity) | floor(−3.5) = −4, ceil(−3.5) = −3 |
| **Pattern matching (`instanceof`)** | Testing a type and naming the cast value in one step (Java 16+) | `if (o instanceof String s)` |
| **Comparator** | A rule that says which of two things comes first, by returning a negative number, 0 or a positive number | `Integer.compare(a, b)` |

## 3. Arithmetic operators
> **In one line:** `+ - * / %` work like school maths, except that `int / int` throws away the fraction and `%` keeps the sign of the left side.
>
> **Picture:** sharing 7 sweets between 2 children: each gets 3 (`7 / 2`), and 1 is left over (`7 % 2`).

```java
int a = 17, b = 5;  // two whole numbers to try every operator on
System.out.println(a + b);   // 22  addition
System.out.println(a - b);   // 12  subtraction
System.out.println(a * b);   // 85  multiplication
System.out.println(a / b);   // 3   integer division drops the decimal part
System.out.println(a % b);   // 2   modulus = remainder of 17 / 5
System.out.println(a / 5.0); // 3.4 one double operand -> decimal division
System.out.println(-17 % 5); // -2  remainder takes the sign of the LEFT operand
System.out.println(-17 / 5); // -3  integer division truncates toward zero
```
**Uses of `%` you'll see constantly:**
- Even/odd: `n % 2 == 0` means even.
- Last digit: `1234 % 10` → 4. Drop last digit: `1234 / 10` → 123.
- Wrap around (circular): `(index + 1) % size` goes back to 0 after the last slot.

**Division by zero:**
```java
System.out.println(10.0 / 0);   // Infinity (floating point doesn't throw)
System.out.println(0.0 / 0);    // NaN = "Not a Number"
try {  // try the risky division
    System.out.println(10 / 0); // integers throw
} catch (ArithmeticException e) {  // int division by zero always throws
    System.out.println("ArithmeticException: " + e.getMessage()); // expected exception: / by zero
}
```

## 4. Assignment and compound assignment
> **In one line:** `=` stores a value, and `x += 5` is short for `x = (type of x)(x + 5)`.
>
> **Picture:** topping up a piggy bank: you add to what is already inside instead of emptying it first.

```java
int x = 10;     // = stores 10 in x
x += 5;         // x = x + 5  -> 15
x -= 3;         // x = x - 3  -> 12
x *= 2;         // x = x * 2  -> 24
x /= 5;         // x = x / 5  -> 4
x %= 3;         // x = x % 3  -> 1
System.out.println(x);  // prints 1
byte small = 10;  // a byte holds -128..127
small += 300;   // compiles: compound ops include a hidden cast to byte (value wraps to 54)
System.out.println(small);  // prints 54 (310 - 256)
```

## 5. Increment and decrement (interview favourite)
> **In one line:** `x++` hands out the old value and then adds 1; `++x` adds 1 first and then hands out the new value.
>
> **Picture:** a ticket counter: `x++` gives you ticket 5 and then turns the display to 6; `++x` turns the display to 6 first and gives you ticket 6.

- `++x` (**pre**-increment): add 1 first, then use the new value.
- `x++` (**post**-increment): use the current value first, then add 1.

**Picture:** pre = "eat the sweet, then show me the empty hand". Post = "show me the sweet, then eat it".
```java
int i = 5;  // start at 5
int a = ++i;   // i becomes 6, then a = 6
int b = i++;   // b = 6 (old value), then i becomes 7
System.out.println(a + " " + b + " " + i); // 6 6 7
int j = 5;  // start again at 5
j = j++;       // trap: j++ returns 5, then j becomes 6, then the assignment puts 5 back
System.out.println(j); // 5
int k = 1;  // start at 1
int r = k++ + ++k; // 1 + 3 (k: 1 -> 2 after k++, then ++k -> 3)
System.out.println(r + " " + k); // 4 3
```
Rule for real code: use `i++` alone on its own line or in a `for` loop; don't mix it into complex expressions.

**Dry run: `int k = 5; k = k++ + ++k;`** (the operands are worked out left to right)

| Step | Piece evaluated | Value used | `k` afterwards |
|---|---|---|---|
| 1 | `k++` | 5 (the old value) | 6 |
| 2 | `++k` | 7 (add first, then use) | 7 |
| 3 | `5 + 7` | 12 | 7 |
| 4 | `k = 12` | | **12** |

Same idea: `int j = 0; j = j++;` reads 0, bumps `j` to 1, then stores the old 0 back. So `j` stays **0**.

## 6. Relational (comparison) operators
> **In one line:** comparisons give `true` or `false`; for objects, `==` asks "same object?", not "same contents?".
>
> **Picture:** two people with identical shirts: same contents (`equals`), but not the same person (`==`).

They compare two values and always give a `boolean` (`true`/`false`).
```java
int p = 10, q = 20;  // two numbers to compare
System.out.println(p == q);  // false  equal to (two = signs!)
System.out.println(p != q);  // true   not equal
System.out.println(p > q);   // false
System.out.println(p < q);   // true
System.out.println(p >= 10); // true
System.out.println(p <= 9);  // false
```
`=` stores, `==` compares. For objects (`String`, `Integer`), `==` checks "same object?", `.equals()` checks "same content?".

## 7. Logical operators
> **In one line:** `&&` and `||` combine true/false values and stop as soon as the answer is known.
>
> **Picture:** a bouncer checking "ticket AND ID": no ticket, so he doesn't bother looking at the ID.

| Operator | Name | True when | Analogy |
|---|---|---|---|
| `&&` | AND | both sides true | "I'll go out if it's sunny AND I'm free" |
| `\|\|` | OR | at least one side true | "I'm happy with tea OR coffee" |
| `!` | NOT | flips true/false | "NOT raining" |

**Short-circuit:** `&&` stops if the left side is false (answer must be false). `||` stops if the left side is true. This protects you from crashes:
```java
String name = null;  // no text at all
if (name != null && name.length() > 3) {   // right side never runs when name is null: safe
    System.out.println("long name");  // not reached when name is null
}
System.out.println("no crash");  // the program carries on safely
int calls = 0;  // counts how often the right side runs
boolean result = false & (++calls > 0);    // single & evaluates BOTH sides (no short-circuit)
System.out.println(result + " calls=" + calls); // false calls=1
boolean result2 = false && (++calls > 0);  // && skips the right side
System.out.println(result2 + " calls=" + calls); // false calls=1 (unchanged)
```

**Dry run: `if (s != null && s.length() > 3)` with `s = null`**

| Step | Check | Value | What happens next |
|---|---|---|---|
| 1 | `s != null` | `false` | `&&` already knows the answer is `false` |
| 2 | `s.length() > 3` | **not evaluated** | no `NullPointerException` |
| with `&` | both sides always run | | `s.length()` throws an NPE |

## 8. Ternary operator
> **In one line:** `condition ? a : b` is a one-line if-else that produces a value.
>
> **Picture:** a fork in the road with a sign: yes, go left (a); no, go right (b).

A one-line if/else: `condition ? valueIfTrue : valueIfFalse`.
```java
int marks = 72;  // the marks to grade
String result = marks >= 40 ? "Pass" : "Fail";  // Pass
int errors = 0;  // no errors so far
String label = errors == 0 ? "healthy" : errors < 5 ? "warning" : "critical"; // nested (keep it rare)
System.out.println(result + " " + label);  // prints Pass healthy
int max = 8 > 3 ? 8 : 3;                         // pick the larger value
System.out.println(max);  // prints 8
```

## 9. Bitwise and shift operators
> **In one line:** bitwise operators work on the individual 0/1 switches inside a number.
>
> **Picture:** a row of light switches: `&` keeps lights that are on in both rows, `|` in either row, `^` in exactly one, and shifts slide the whole row along.

Computers store numbers in **binary** (0s and 1s). Bitwise operators work on each bit.
```java
int a = 6;  // binary 0110
int b = 3;  // binary 0011
System.out.println(a & b);   // 2  (0010) AND: 1 only where both are 1
System.out.println(a | b);   // 7  (0111) OR: 1 where either is 1
System.out.println(a ^ b);   // 5  (0101) XOR: 1 where they differ
System.out.println(~a);      // -7 NOT: flips every bit (~x = -x - 1)
System.out.println(a << 1);  // 12 left shift by 1 = multiply by 2
System.out.println(a >> 1);  // 3  right shift by 1 = divide by 2 (keeps sign)
System.out.println(-8 >> 1); // -4 signed shift keeps the minus sign
System.out.println(-8 >>> 28); // 15 unsigned shift fills with 0s (result becomes positive)
System.out.println((5 & 1) == 1); // true: n & 1 checks odd, faster trick than % 2
```
**DSA tricks with bits (you'll use them later):**
- `x ^ x = 0` and `x ^ 0 = x` → XOR of all elements finds the one number that appears once.
- `(n & (n - 1)) == 0` → `n` is a power of two (for n > 0).
- `1 << k` → 2ᵏ.
- Middle index without overflow: `(low + high) >>> 1`.

## 10. `instanceof`
> **In one line:** `x instanceof Type` asks "can this object be treated as a Type?"; it is `false` for `null`.
>
> **Picture:** checking the label on a parcel before opening it.

Checks whether an object is of a certain type.
```java
Object o = "hello";  // an Object variable holding a String
System.out.println(o instanceof String);   // true
if (o instanceof String s) {               // Java 16+ pattern matching: test and cast in one step
    System.out.println(s.toUpperCase());   // HELLO
}
```

## 11. Precedence (who goes first)
> **In one line:** precedence decides which operator goes first; when unsure, add brackets.
>
> **Picture:** BODMAS from school maths: multiplication before addition, unless brackets say otherwise.

From highest to lowest (the ones you need):
1. `()` brackets, `[]`, `.`
2. Unary: `++ -- ! ~` and casts `(int)`
3. `* / %`
4. `+ -`
5. Shifts `<< >> >>>`
6. Relational `< > <= >= instanceof`
7. Equality `== !=`
8. Bitwise `&`, then `^`, then `|`
9. Logical `&&`, then `||`
10. Ternary `? :`
11. Assignment `= += -= ...` (right to left)

Memory trick: **"Unary Math Shifts, Compare, Equal, Bits, Logic, Ternary, Assign"** → "**U**ncle **M**ani **S**aw **C**ats **E**at **B**read, **L**ater **T**hey **A**te".
```java
System.out.println(2 + 3 * 4);       // 14, * before +
System.out.println((2 + 3) * 4);     // 20, brackets first
System.out.println(10 - 4 - 3);      // 3, left to right: (10-4)-3
int a, b, c;  // declared, not yet set
a = b = c = 7;                       // right to left: c=7, then b=7, then a=7
System.out.println(a + b + c);       // 21
System.out.println(true || false && false); // true: && binds tighter than ||
```
When unsure, add brackets. They cost nothing and make code clearer.

**Dry run: `1 + 2 + "3" + 4 + 5`** (`+` is left-associative: work left to right)

| Step | Left side | Right side | Kind of `+` | Result |
|---|---|---|---|---|
| 1 | `1` | `2` | number + number | `3` |
| 2 | `3` | `"3"` | number + String → join | `"33"` |
| 3 | `"33"` | `4` | String + number → join | `"334"` |
| 4 | `"334"` | `5` | String + number → join | **`"3345"`** |

## 12. Time and space complexity
> **In one line:** how much time and memory each operators operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

Every single operator is **O(1)** time and **O(1)** space. Bit operations and shifts are among the fastest things a CPU does. `Math.pow` is slower than a multiplication; `x * x` beats `Math.pow(x, 2)` in hot loops.

## 13. Common mistakes
> **In one line:** the bugs people really make with operators, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- `=` instead of `==` in a condition. (In Java `if (x = 5)` doesn't compile for `int`, but `if (flag = true)` compiles for `boolean` and is always true!)
- Integer division surprise: `5 / 2` is 2.
- Using `&` / `|` when you meant `&&` / `||` (no short-circuit → possible NPE).
- `j = j++` leaving `j` unchanged.
- Thinking `^` is "power". In Java `2 ^ 3` is XOR = 1. Power is `Math.pow(2, 3)`.
- Comparing doubles with `==` (use `Math.abs(a - b) < 1e-9`).
- Forgetting that `%` with negatives gives a negative result. For a safe positive index use `Math.floorMod(x, n)`.

### Every-corner checklist (run through it before you say "done")
- **Negative division:** `-7 / 2` is `-3` and `-7 % 2` is `-1` (truncated towards zero). For "round down" use `Math.floorDiv(-7, 2)` = `-4`, and for a non-negative remainder use `Math.floorMod(-7, 2)` = `1`.
- **`%` works on doubles:** `5.5 % 2` is `1.5` and `-5.5 % 2` is `-1.5`.
- **The one int division that overflows:** `Integer.MIN_VALUE / -1` is `Integer.MIN_VALUE` (the true answer, 2³¹, doesn't fit), and `Integer.MIN_VALUE % -1` is 0. Neither throws. Only division by zero throws.
- **Shift counts are masked:** an `int` shift uses only the low 5 bits of the count, so `1 << 32` is `1` and `1 << 33` is `2`. Use `1L << 32` for a long. `-16 >> 2` is `-4` (the sign is kept), and `-16 >>> 28` is `15` (zeros come in from the left).
- **`~x == -x - 1`:** `~5` is `-6` and `~(-1)` is `0`.
- **Ternary type surprises:** `true ? 1 : 2.0` prints `1.0` (both sides become double). `true ? 'x' : 0` prints `x`, but `true ? 'x' : i` with an int variable `i` prints `120`. `Integer x = null; int y = flag ? x : 0;` throws an NPE when `x` is unboxed.
- **`instanceof` and null:** `null instanceof String` is `false`, never an exception. So `if (o instanceof String s)` is also a null check.
- **Order of evaluation:** Java works out operands left to right. In `arr[j] = j = 1` (with `j = 0`), the index `0` is fixed first, so `arr[0]` becomes 1.
- **XOR swap trap:** `a ^= b; b ^= a; a ^= b;` zeroes the value when `a` and `b` are the same variable (or the same array slot): `p ^= p` makes `p` 0.
- **Overflow in the middle of a formula:** `(lo + hi) / 2` overflows for large values. Use `lo + (hi - lo) / 2` or `(lo + hi) >>> 1`.
- **Floating-point drift:** `0.1 * 3` is `0.30000000000000004` and `(int) (0.29 * 100)` is `28`. Round with `Math.round`, or use `BigDecimal` for money.

- **`i++ + i++ + ++i` with `i = 3` is 13:** 3 (then 4) + 4 (then 5) + 6. Java always works left to right and each `++` happens at once, so the answer is defined (unlike in C). Traced in section 16d.
- **`1 + 2 << 1` is 6, not 5:** `+` binds tighter than `<<`, so it is `3 << 1`. Shifts sit between `+`/`-` and the comparisons.
- **Comparing with subtraction breaks:** `return a - b;` in a comparator gives the wrong sign when `a - b` overflows (about 1 in 3 of the edge-heavy random pairs in section 16e). Use `Integer.compare(a, b)`.
- **`Math.ceilDiv` exists from Java 18:** `Math.ceilDiv(7, 2)` is 4, and `Math.ceilDiv(-7, 2)` is −3. Before Java 18, write `-Math.floorDiv(-a, b)` (careful: that overflows for `a = Integer.MIN_VALUE`).
- **`Integer.bitCount(-1)` is 32:** a negative number has its top bit set, so counting bits treats it as 32 unsigned bits.
- **`+=` on a `String`:** `s += 1 + 2` appends `"3"`, because the right side is worked out first (`s = s + (1 + 2)`), unlike `s = s + 1 + 2`, which appends `"12"`.

## 14. Interview questions with answers
> **In one line:** short questions an interviewer asks about operators, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Difference between `i++` and `++i`?** Pre-increment changes first then returns the new value; post-increment returns the old value then changes.
2. **What does `int i = 5; i = i++;` leave in `i`?** 5. The old value is returned and assigned back over the increment.
3. **`&` vs `&&`?** `&&` is logical AND with short-circuit. `&` evaluates both sides (and is also bitwise AND on integers).
4. **What is short-circuit evaluation and why does it matter?** The right side is skipped when the left decides the result. It prevents errors like calling a method on `null` in `obj != null && obj.isValid()`.
5. **`>>` vs `>>>`?** `>>` is arithmetic shift keeping the sign; `>>>` is logical shift filling with zeros.
6. **What is `10 % 3`, `-10 % 3`, `10 % -3`?** 1, -1, 1. Sign follows the dividend (left operand).
7. **What does `5 / 0` and `5.0 / 0` give?** `ArithmeticException` for ints; `Infinity` for doubles.
8. **How to check if a number is a power of two?** `n > 0 && (n & (n - 1)) == 0`.
9. **What is the ternary operator?** `cond ? a : b`, an expression that returns one of two values.
10. **How do you swap two ints without a temp variable?** `a = a ^ b; b = a ^ b; a = a ^ b;` (or `a = a + b; b = a - b; a = a - b;`, which can overflow). In real code just use a temp variable.
11. **Why `(low + high) >>> 1` in binary search?** `low + high` can overflow `int`; the unsigned shift still gives the correct middle. `low + (high - low) / 2` also works.
12. **Is `x += 1.5` valid when `x` is an `int`?** Yes, compound assignment casts back to `int` (truncates), so `x = x + 1.5` fails but `x += 1.5` compiles.

13. **What is `i++ + i++ + ++i` when `i = 3`, and what is `i` afterwards?** 13, and `i` is 6: 3 (i becomes 4) + 4 (i becomes 5) + 6 (i becomes 6 first).
14. **What is `true ? 1 : 2.0`?** `1.0`. When one branch is a `double`, the whole ternary is a `double`.
15. **Why can `Integer x = null; int y = flag ? x : 0;` throw?** One branch is an `int`, so the ternary's type is `int` and `x` is unboxed; unboxing `null` throws `NullPointerException`. Make the other branch an `Integer` too, or check for null first.
16. **What is `1 << 32` for an `int`?** 1. Only the low 5 bits of the shift count are used for an `int` (6 bits for a `long`), so 32 acts like 0.
17. **What is the difference between `Math.floorDiv(-7, 2)` and `-7 / 2`?** −4 and −3. `/` cuts toward zero; `floorDiv` rounds down.
18. **Why is `a - b` a dangerous comparator?** If `a` is large positive and `b` large negative, `a - b` overflows to a negative number and the order flips. `Integer.compare(a, b)` never overflows.
19. **How do you count the 1 bits in an int, and what is the cost?** `Integer.bitCount(v)`, or the loop `v &= v - 1; count++;`, which runs once per 1 bit: O(number of set bits), at most 32 rounds, O(1) space.
20. **What does `x & (x - 1)` do?** Clears the lowest 1 bit. If the result is 0 (and `x > 0`), `x` was a power of two.
21. **What does `x & -x` give?** The lowest 1 bit on its own (for 12, `1100`, it gives 4). Fenwick trees use it.
22. **Is `a = b = c = 7;` legal, and in which order does it run?** Yes. Assignment is right-associative: `c = 7` first, its value 7 is stored in `b`, then in `a`.
23. **What does `5.5 % 2` give?** `1.5`. `%` also works on doubles; the sign follows the left operand, so `-5.5 % 2` is `-1.5`.
24. **Which is faster, `n % 2 == 0` or `(n & 1) == 0`?** The JIT usually compiles both down to a couple of machine instructions, so pick the clearer one. Note that `n % 2 == 1` is wrong for negative odd numbers (−3 % 2 is −1), while `n % 2 != 0` and `(n & 1) == 1` are right.

## 15. Scenario-based questions
> **In one line:** real work situations where operators decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A log parser crashes with `NullPointerException` on `if (line.contains("ERROR") && line != null)`. Fix it.**
   Swap the order: `if (line != null && line.contains("ERROR"))`. `&&` checks left to right, so the null check must come first.
2. **You round-robin requests across 3 WildFly nodes with `nodes[counter % 3]`. After running for weeks it crashes with `ArrayIndexOutOfBoundsException: Index -2`. Why?**
   `counter` (an `int`) overflowed to negative, and `%` of a negative is negative. Use `Math.floorMod(counter, 3)`, a `long` counter, or `(counter & Integer.MAX_VALUE) % 3`.
3. **A retry check `if (retries = MAX)` doesn't compile in Java, but in a review you find `if (isDone = true)`. What's the bug?**
   It assigns `true` to `isDone` and the condition is always true. Write `if (isDone)`.
4. **Your average response time from `server.log` shows 1532 ms but the true average is 1532.67 ms. You wrote `double avg = totalMs / count;` where both are `long`. What's wrong?**
   `long / long` does integer division before the result is widened to double. Use `(double) totalMs / count`.
5. **An interviewer asks: given an array where every number appears twice except one, find the single one in O(n) time and O(1) space.**
   XOR all numbers: pairs cancel (`x ^ x = 0`), leaving the single number.
6. **You store feature flags for a user in one `int`, each bit being one permission (bit 0 = read, bit 1 = write, bit 2 = admin). How do you check, set and clear "write"?**
   Check: `(flags & (1 << 1)) != 0`. Set: `flags |= (1 << 1)`. Clear: `flags &= ~(1 << 1)`.

## 16. Practice tasks
> **In one line:** problems to solve on your own so that operators becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Read a 4-digit number (hard-code it for now) and print the sum of its digits using `%` and `/`.
2. Print whether a year is a leap year: divisible by 4 and not by 100, or divisible by 400. One expression with `&&`, `||`.
3. Predict, then check: `int i = 3; System.out.println(i++ + i++ + ++i);`
4. Find the single non-repeated number in `{4, 1, 2, 1, 2}` using XOR.
5. Using a ternary, print `"SLOW"` if a response time exceeds 1000 ms, else `"OK"`.

## 16b. How it works inside (built-ins used in this note)
> **In one line:** `Math.floorMod`, `Math.abs`, the shift and the overflow checks are tiny JDK methods you can rewrite and test yourself.
>
> **Picture:** taking the cover off a calculator to see the wires behind each button.

_Added 2 Dec 2026. The code is simplified but follows the real JDK logic._

#### `Math.floorMod(x, n)`
```java
static int floorMod(int x, int n) {  // the JDK idea, in plain code
    int r = x % n;                       // normal remainder, may be negative
    if ((r != 0) && ((r ^ n) < 0)) {     // remainder and n have different signs?
        r += n;                          // shift it into the 0..n-1 range
    }
    return r;  // always in 0..n-1 for a positive n
}
```
O(1) time and space. Its partner `Math.floorDiv(-7, 2)` = −4 (rounds **down**), while `-7 / 2` = −3 (rounds toward zero).

#### `Math.abs(x)`
```java
static int abs(int a) { return (a < 0) ? -a : a; }   // flip the sign if negative
```
**Trap:** `-Integer.MIN_VALUE` overflows back to itself, so `Math.abs(Integer.MIN_VALUE)` = **−2147483648**. Use `Math.absExact` (Java 15+) to get an exception instead. O(1).

#### `Math.max(a, b)`
`return (a >= b) ? a : b;`. It's literally a ternary. (The double version also handles `NaN` and `-0.0`.) O(1).

#### `Math.pow(a, b)`
Works for any real exponent (`Math.pow(2, 0.5)` = √2), so it can't just multiply in a loop. The idea is `aᵇ = e^(b · ln a)`, computed with careful floating-point maths (often a CPU intrinsic). It always returns a **double**, so `(int) Math.pow(10, 2)` is needed for an int.
- O(1), but many times slower than `x * x`.
- For whole-number powers, use **fast exponentiation**, which is O(log b) multiplications:
```java
long power(long a, int b) {           // a^b for b >= 0
    long result = 1;                  // anything to the power 0 is 1
    while (b > 0) {                   // until no exponent bits are left
        if ((b & 1) == 1) result *= a;// this bit of b is on, so multiply it in
        a *= a;                       // square the base: a, a², a⁴, a⁸...
        b >>= 1;                      // move to the next bit of b
    }
    return result;  // a to the power b
}
```

#### `Integer.toBinaryString(n)`
Peels bits from the right, the same way `Integer.toString` peels digits, but with `& 1` and `>>> 1` instead of `% 10` and `/ 10`:
```java
StringBuilder sb = new StringBuilder();      // collect bits
do {  // at least one round, so 0 gives "0"
    sb.append(n & 1);                        // last bit: 0 or 1
    n >>>= 1;                                // unsigned shift so negatives finish too
} while (n != 0);  // stop when no bits are left
return sb.reverse().toString();              // bits were collected backwards
```
O(32) = O(1). A negative number shows all 32 bits: `Integer.toBinaryString(-1)` = 32 ones. Related: `Integer.bitCount(n)` counts the 1-bits, `Integer.highestOneBit`, and `Integer.numberOfTrailingZeros`. All are O(1) (often a single CPU instruction).

#### Compound assignment `x += y`
The language spec says `x op= y` means `x = (TypeOfX) (x op y)`, and `x` is evaluated only once. That hidden cast is why `byte b = 10; b += 300;` compiles (and wraps to 54) while `b = b + 300;` doesn't.

#### Run it yourself: `Day3Inside.java`
The versions above, checked against the JDK. `floorMod`, `abs`, and `toBinaryString` are each compared on a million random inputs. `power` is compared with exact `BigInteger` maths for every base −9..9 and every exponent 0..18. Expect `mismatches: 0`.
```java
import java.math.BigInteger;                               // exact big numbers for checking
import java.util.Random;                                   // random test values

public class Day3Inside {                                   // simple versions of Day 3 built-ins, checked against the JDK
    static int myFloorMod(int x, int n) {                   // remainder that takes the sign of n
        int r = x % n;                                      // Java's % takes the sign of x
        if (r != 0 && (r ^ n) < 0) r += n;                  // signs differ: shift into range
        return r;                                           // now 0..n-1 for positive n
    }

    static int myAbs(int a) { return a < 0 ? -a : a; }      // flip negatives (MIN_VALUE stays negative!)

    static long myPower(long a, int b) {                    // a^b by repeated squaring, b >= 0
        long result = 1;                                    // a^0 = 1
        while (b > 0) {                                     // while exponent bits remain
            if ((b & 1) == 1) result *= a;                  // this bit is on: multiply in the current square
            a *= a;                                         // a, a^2, a^4, a^8 ...
            b >>= 1;                                        // next bit
        }
        return result;                                      // O(log b) multiplications
    }

    static String myBinary(int n) {                         // like Integer.toBinaryString
        StringBuilder sb = new StringBuilder();             // bits collected backwards
        do {                                                // at least once so 0 gives "0"
            sb.append(n & 1);                               // lowest bit
            n >>>= 1;                                       // unsigned shift: negatives also reach 0
        } while (n != 0);                                   // stop when no 1-bits remain
        return sb.reverse().toString();                     // flip into normal order
    }

    public static void main(String[] args) {  // run the checks
        Random rnd = new Random(3);                         // fixed seed
        int bad = 0;                                        // disagreements with the JDK
        for (int t = 0; t < 1_000_000; t++) {               // a million random checks
            int x = rnd.nextInt();                          // any int
            int n = rnd.nextInt(1000) + 1;                  // a positive divisor 1..1000
            if (rnd.nextBoolean()) n = -n;                  // sometimes negative too
            if (myFloorMod(x, n) != Math.floorMod(x, n)) bad++; // floorMod must match
            if (myAbs(x) != Math.abs(x)) bad++;             // abs must match
            if (!myBinary(x).equals(Integer.toBinaryString(x))) bad++; // binary text must match
        }
        for (int a = -9; a <= 9; a++)                        // small bases
            for (int b = 0; b <= 18; b++)                   // small exponents: 9^18 still fits in long
                if (myPower(a, b) != BigInteger.valueOf(a).pow(b).longValueExact()) bad++; // compare with exact maths
        System.out.println("mismatches: " + bad);           // expect 0

        System.out.println(-7 % 3 + " " + Math.floorMod(-7, 3)); // -1 vs 2
        System.out.println(-7 / 2 + " " + Math.floorDiv(-7, 2)); // -3 vs -4
        System.out.println(Math.abs(Integer.MIN_VALUE));    // still negative: -2147483648
        System.out.println(Integer.toBinaryString(-1).length()); // 32 ones
        System.out.println(myPower(9, 17) + " vs " + (long) Math.pow(9, 17)); // exact vs double: the double is off by 1
        System.out.println(myPower(3, 39) + " vs " + (long) Math.pow(3, 39)); // fits in long, but the double is off by 11
        byte bt = 10;                                       // a small byte
        bt += 300;                                          // hidden cast: (byte)(10 + 300) = (byte)310
        System.out.println(bt);                             // 310 - 256 = 54
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
mismatches: 0
-1 2
-3 -4
-2147483648
32
16677181699666569 vs 16677181699666568
4052555153018976267 vs 4052555153018976256
54
```
**What the output teaches:**
- `Math.pow(9, 17)` is off by 1, and `Math.pow(3, 39)` by 11, even though both answers fit in a `long`. A double holds only 53 bits of precision, so any whole number above 2⁵³ ≈ 9 × 10¹⁵ may be rounded. **For exact whole-number powers, use the squaring loop (or `BigInteger.pow`), never `(long) Math.pow`.**
- `byte bt = 10; bt += 300;` prints 54, because the hidden cast is `(byte) 310` and 310 − 256 = 54.

## 16c. More scenario-based questions
> **In one line:** real work situations where operators decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **`if (user != null & user.isActive())` passes every test. Is it safe?**
   No. `&` always runs both sides, so a null user throws `NullPointerException`. Use `&&`.
8. **`shards[key.hashCode() % 8]` sometimes throws `Index -3`. A teammate "fixes" it with `Math.abs(key.hashCode()) % 8`. Is that enough?**
   Almost. `Math.abs(Integer.MIN_VALUE)` is still negative, so one hash value in four billion still crashes. Use `Math.floorMod(hash, 8)` or `(hash & 0x7fffffff) % 8`.
9. **A metrics job computes `percent = part / total * 100` with ints and always gets 0 or 100. Fix it.**
   Integer division happens first. Write `part * 100.0 / total`. Multiply first, and make one operand a double.
10. **You need to check whether three conditions are true, but the second one calls a slow database method. How do you order them?**
   Put the cheap, most-likely-false checks first in an `&&` chain (or the most-likely-true first in `||`), so short-circuiting skips the slow call as often as possible.

11. **A leaderboard sorts players with `(a, b) -> b.score - a.score`. With very large and very negative scores, the order comes out wrong. Why, and what is the fix?**
    The subtraction overflows for big differences and the sign flips. Use `Comparator.comparingInt(Player::score).reversed()` or `Integer.compare(b.score, a.score)`.
12. **A pagination API computes the page count as `total / pageSize` and the last page of results is never shown. Fix it.**
    Integer division rounds down, so 101 items with 10 per page give 10 pages. Use `Math.ceilDiv(total, pageSize)` (Java 18+) or `(total + pageSize - 1) / pageSize` (watch for overflow near `Integer.MAX_VALUE`).
13. **A permissions field in the database is an `int` bit mask. A teammate checks admin rights with `if (flags & ADMIN == ADMIN)` and it does not compile. Why?**
    `==` binds tighter than `&`, so it reads `flags & (ADMIN == ADMIN)`, which mixes an `int` and a `boolean`. Write `(flags & ADMIN) == ADMIN` or `(flags & ADMIN) != 0`.
14. **A cron-like scheduler computes "minutes until the hour" as `(60 - minute) % 60` and gets negative numbers for bad input `minute = 75`. How do you make it always 0..59?**
    Validate the input, and use `Math.floorMod(60 - minute, 60)` so the result is never negative.
15. **A unit test passes on one developer's code `count = count++;` because the count is never checked. What does this line actually do?**
    Nothing useful: `count++` returns the old value, and the assignment puts that old value back. Write `count++;` on its own (or `count += 1;`).
16. **A hash-based shard picker uses `hash >> 28` to get a shard number 0..15, but sometimes gets negative shard numbers. Fix it.**
    `>>` keeps the sign, so negative hashes give negative numbers. Use `hash >>> 28` (zeros come in from the left, giving 0..15) or `Math.floorMod(hash, 16)`.

**Practice:** solve [day-03-practice-problems.md](day-03-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 16d. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small experiments that print what increments, short-circuits, precedence, shifts and ternaries really do.
>
> **Picture:** slow-motion replay in cricket: you see exactly which bail fell first.

Eight small experiments that print what each operator really does. Guess first (the table), then read the output below the program.

| Trace | Question to answer first | Answer |
|---|---|---|
| 1 | `k++ + ++k` with `k = 1`? | 1 + 3 = 4, k ends at 3 |
| 2 | `i++ + i++ + ++i` with `i = 3`? | 13, i ends at 6 |
| 3 | how many sides run for `&&`, `&`, `\|\|`-style OR and single-bar OR when the left side decides? | 1, 2, 1, 2 |
| 4 | `1 + 2 << 1`? | 6 |
| 5 | `arr[j] = j = 1` with `j = 0`: which slot changes? | `arr[0]` |
| 6 | `-7 / 3`, `-7 % 3`, `floorDiv`, `floorMod`? | −2, −1, −3, 2 |
| 7 | `1 << 32`? | 1 |
| 8 | `true ? 1 : 2.0`? | `1.0` |

```java
public class Day3Trace {                                       // eight small experiments with operators, printed step by step
    static int calls;                                          // how many times check() ran
    static boolean check(String name, boolean v) { calls++; System.out.print(name + " "); return v; } // prints its name when it runs

    public static void main(String[] args) {                   // the eight traces
        System.out.println("1. k++ + ++k with k = 1:");        // pre and post increment
        int k = 1;                                             // start
        int left = k++;                                        // hands out 1, then k becomes 2
        System.out.println("   k++ gives " + left + ", k is now " + k); // 1 and 2
        int right = ++k;                                       // k becomes 3, then hands out 3
        System.out.println("   ++k gives " + right + ", k is now " + k + ", sum " + (left + right)); // 3, 3, 4

        System.out.println("2. i++ + i++ + ++i with i = 3:");  // practice task 3
        int i = 3;                                             // start
        int r = i++ + i++ + ++i;                               // 3 (i->4) + 4 (i->5) + 6 (i->6)
        System.out.println("   3 + 4 + 6 = " + r + ", i ends at " + i); // 13 and 6

        System.out.println("3. which sides run?");             // short-circuit
        String[] ops = {"&&", "&", "||", "|"};                 // the four operators
        for (String op : ops) {                                // try each with a deciding left side
            calls = 0; System.out.print("   " + op + " runs: "); // reset the counter
            boolean leftVal = op.startsWith("&") ? false : true; // false decides AND, true decides OR
            boolean res = switch (op) { case "&&" -> check("L", leftVal) && check("R", true); case "&" -> check("L", leftVal) & check("R", true); // AND forms
                case "||" -> check("L", leftVal) || check("R", false); default -> check("L", leftVal) | check("R", false); }; // OR forms
            System.out.println("-> " + res + " (" + calls + " calls)"); // && and || skip R
        }

        System.out.println("4. precedence:");                  // who goes first
        System.out.println("   2 + 3 * 4 = " + (2 + 3 * 4) + ", 10 - 4 - 3 = " + (10 - 4 - 3) + ", 1 + 2 << 1 = " + (1 + 2 << 1) + ", 6 & 3 == 2 -> " + ((6 & 3) == 2)); // 14 3 6 true
        System.out.println("   true || false && false = " + (true || false && false) + ", (true || false) && false = " + ((true || false) && false)); // true false

        System.out.println("5. order of evaluation:");         // operands left to right
        int[] arr = new int[3]; int j = 0;                     // an array and an index
        arr[j] = j = 1;                                        // the index 0 is fixed before j changes
        System.out.println("   arr[j] = j = 1 with j = 0 -> arr = [" + arr[0] + ", " + arr[1] + ", " + arr[2] + "], j = " + j); // [1, 0, 0], 1

        System.out.println("6. negative division (x by 3):");  // / and % vs floorDiv and floorMod
        for (int x = -7; x <= 7; x += 7) System.out.println("   x = " + x + ": x / 3 = " + x / 3 + ", x % 3 = " + x % 3 + ", floorDiv = " + Math.floorDiv(x, 3) + ", floorMod = " + Math.floorMod(x, 3)); // the two differ only for negatives

        System.out.println("7. shifts:");                      // masking and sign
        System.out.println("   1 << 31 = " + (1 << 31) + ", 1 << 32 = " + (1 << 32) + ", 1 << 33 = " + (1 << 33) + ", 1L << 32 = " + (1L << 32)); // the count is taken mod 32 for int
        System.out.println("   -16 >> 2 = " + (-16 >> 2) + ", -16 >>> 28 = " + (-16 >>> 28) + ", -1 >>> 1 = " + (-1 >>> 1)); // sign kept vs zeros in

        System.out.println("8. ternary types:");               // both branches get one type
        int n = 0; Integer missing = null; boolean flag = true; // inputs
        System.out.println("   true ? 1 : 2.0 -> " + (flag ? 1 : 2.0) + ", true ? 'x' : 0 -> " + (flag ? 'x' : 0) + ", true ? 'x' : n -> " + (flag ? 'x' : n)); // 1.0 x 120
        try { int y = flag ? missing : 0; System.out.println(y); } // missing is unboxed because the other side is an int
        catch (NullPointerException e) { System.out.println("   flag ? missing : 0 with missing = null -> NullPointerException"); } // the hidden unboxing
    }
}
```
```text
1. k++ + ++k with k = 1:
   k++ gives 1, k is now 2
   ++k gives 3, k is now 3, sum 4
2. i++ + i++ + ++i with i = 3:
   3 + 4 + 6 = 13, i ends at 6
3. which sides run?
   && runs: L -> false (1 calls)
   & runs: L R -> false (2 calls)
   || runs: L -> true (1 calls)
   | runs: L R -> true (2 calls)
4. precedence:
   2 + 3 * 4 = 14, 10 - 4 - 3 = 3, 1 + 2 << 1 = 6, 6 & 3 == 2 -> true
   true || false && false = true, (true || false) && false = false
5. order of evaluation:
   arr[j] = j = 1 with j = 0 -> arr = [1, 0, 0], j = 1
6. negative division (x by 3):
   x = -7: x / 3 = -2, x % 3 = -1, floorDiv = -3, floorMod = 2
   x = 0: x / 3 = 0, x % 3 = 0, floorDiv = 0, floorMod = 0
   x = 7: x / 3 = 2, x % 3 = 1, floorDiv = 2, floorMod = 1
7. shifts:
   1 << 31 = -2147483648, 1 << 32 = 1, 1 << 33 = 2, 1L << 32 = 4294967296
   -16 >> 2 = -4, -16 >>> 28 = 15, -1 >>> 1 = 2147483647
8. ternary types:
   true ? 1 : 2.0 -> 1.0, true ? 'x' : 0 -> x, true ? 'x' : n -> 120
   flag ? missing : 0 with missing = null -> NullPointerException
```
**What the output teaches:**
- `x++` hands out the old value; `++x` the new one. Each happens the moment Java reaches it, left to right.
- `&&` and the double-bar OR skip the right side when the left side already decides; `&` and the single bar always run both.
- Shifts bind looser than `+`, and an `int` shift count is taken mod 32.
- Array indexes and other operands are fixed left to right *before* an assignment changes a variable.
- `/` and `%` cut toward zero; `floorDiv` and `floorMod` round down, which matters only for negatives.
- A ternary has one type for both branches, which can quietly turn a `char` into a number or unbox a `null`.

## 16e. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six operator helpers from Math and Integer rewritten as short plain code, each compared with the JDK on 500 inputs.
>
> **Picture:** checking a calculator by doing the same sums on paper.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `Math.floorDiv(x, y)` | division rounded down | `x / y`, minus 1 when the signs differ and there is a remainder | O(1) | O(1) |
| `Math.ceilDiv(x, y)` (Java 18+) | division rounded up | `x / y`, plus 1 when the signs match and there is a remainder | O(1) | O(1) |
| `Integer.bitCount(v)` | number of 1 bits | `v &= v - 1` until 0, counting rounds (the JDK uses a branch-free formula) | O(set bits) ≤ 32 | O(1) |
| `Integer.highestOneBit(v)` | the top 1 bit alone | double a power of two while it stays ≤ v | O(32) = O(1) | O(1) |
| `Math.multiplyExact(a, b)` | multiply or throw on overflow | multiply in `long` and check the result fits in `int` | O(1) | O(1) |
| `Integer.compare(a, b)` | −1, 0 or 1 | `a < b ? -1 : a == b ? 0 : 1` | O(1) | O(1) |

Each plain version is compared with the JDK on 500 inputs (fixed seed), with the edge values `MIN_VALUE` and `MAX_VALUE` appearing often.

```java
import java.util.*;                                            // Random

public class Day3Builtins {                                    // six operator helpers rebuilt in plain code, 500 checks each
    static Random rnd = new Random(303);                       // fixed seed: same output every run
    static int ok;                                             // agreements in the current check
    static int anyInt() { return switch (rnd.nextInt(5)) { case 0 -> Integer.MIN_VALUE + rnd.nextInt(2); case 1 -> Integer.MAX_VALUE - rnd.nextInt(2); case 2 -> rnd.nextInt(41) - 20; default -> rnd.nextInt(); }; } // edges often

    static int myFloorDiv(int x, int y) { int q = x / y; if ((x % y != 0) && ((x ^ y) < 0)) q--; return q; } // round down: fix the quotient when signs differ and there is a remainder
    static int myCeilDiv(int x, int y) { int q = x / y; if ((x % y != 0) && ((x ^ y) >= 0)) q++; return q; } // round up: fix it when signs match
    static int myBitCount(int v) { int c = 0; while (v != 0) { v &= v - 1; c++; } return c; } // each round clears the lowest 1 bit
    static int myHighestOneBit(int v) { if (v == 0) return 0; int h = 1; while ((v >>> 1) >= h && h != Integer.MIN_VALUE) h <<= 1; return h; } // the biggest power of two not above v (unsigned)
    static boolean myMulFits(int a, int b) { long p = (long) a * b; return p == (int) p; } // multiplyExact: does the true product fit?
    static int myCompare(int a, int b) { return a < b ? -1 : a == b ? 0 : 1; } // Integer.compare, the safe way to compare
    static void report(String name) { System.out.printf("%-48s %d/500%n", name, ok); ok = 0; } // one line per check

    public static void main(String[] args) {                   // the six checks
        for (int i = 0; i < 500; i++) { int x = anyInt(), y = anyInt(); if (y == 0) y = 3; if (myFloorDiv(x, y) == Math.floorDiv(x, y)) ok++; } report("Math.floorDiv (round down)"); // compare with the JDK
        for (int i = 0; i < 500; i++) { int x = anyInt(), y = anyInt(); if (y == 0) y = -3; if (myCeilDiv(x, y) == Math.ceilDiv(x, y)) ok++; } report("Math.ceilDiv (round up, Java 18+)"); // compare with the JDK
        for (int i = 0; i < 500; i++) { int v = anyInt(); if (myBitCount(v) == Integer.bitCount(v)) ok++; } report("Integer.bitCount (clear the lowest 1 bit)"); // compare with the JDK
        for (int i = 0; i < 500; i++) { int v = anyInt(); if (myHighestOneBit(v) == Integer.highestOneBit(v)) ok++; } report("Integer.highestOneBit"); // compare with the JDK
        for (int i = 0; i < 500; i++) { int a = anyInt() >> rnd.nextInt(20), b = anyInt() >> rnd.nextInt(20); boolean jdk = true; try { Math.multiplyExact(a, b); } catch (ArithmeticException e) { jdk = false; } if (myMulFits(a, b) == jdk) ok++; } report("Math.multiplyExact (does a * b fit?)"); // compare with the JDK
        int wrongSubtraction = 0;                              // how often the a - b comparator gets the sign wrong
        for (int i = 0; i < 500; i++) { int a = anyInt(), b = anyInt(); if (myCompare(a, b) == Integer.compare(a, b)) ok++; if (Integer.signum(a - b) != Integer.compare(a, b)) wrongSubtraction++; } report("Integer.compare"); // compare with the JDK
        System.out.println("comparing with a - b gave the wrong sign " + wrongSubtraction + " times out of 500 (overflow)"); // why comparators must not subtract
    }
}
```
```text
Math.floorDiv (round down)                       500/500
Math.ceilDiv (round up, Java 18+)                500/500
Integer.bitCount (clear the lowest 1 bit)        500/500
Integer.highestOneBit                            500/500
Math.multiplyExact (does a * b fit?)             500/500
Integer.compare                                  500/500
comparing with a - b gave the wrong sign 169 times out of 500 (overflow)
```
**What the output teaches:**
- `floorDiv` and `ceilDiv` are just `/` with a one-step fix for the remainder; the fix depends on whether the signs match.
- `v &= v - 1` removes one 1 bit per round, so counting bits takes at most 32 rounds.
- Overflow of `int * int` can be checked by doing the multiplication in `long`.
- Comparing with `a - b` gave the wrong sign in about a third of these edge-heavy pairs. Always use `Integer.compare` (or `Comparator.comparingInt`).

## 17. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Arithmetic `+ - * / %`; int/int truncates; `%` sign follows the left side.
- `x++` uses then adds; `++x` adds then uses; never write `x = x++`.
- `==` compares (references for objects); `=` stores.
- `&&`, `||` short-circuit; `&`, `|` don't.
- Ternary `c ? a : b`.
- Bits: `&`, `|`, `^`, `~`, `<<` (×2), `>>` (÷2, sign kept), `>>>` (zero fill). `^` is NOT power.
- Precedence: unary > `* / %` > `+ -` > shift > compare > equality > bitwise > `&&` > `||` > ternary > assignment. Use brackets.

**Next:** Input and output with `Scanner`, so the program can ask questions and read answers.

---

## Lesson log
> **In one line:** a short record of when this note was taught and changed.
>
> **Picture:** the logbook in a car: dates and what was done.

- **Taught 3 Dec 2026 (daily lesson, ~30 min):** focus on arithmetic, `%`, integer division and `++` / `--`. Homework set: Practice Problem 1 (Even or Odd, two ways) and Problem 3 (Increment Detective). Scenario asked: "a dashboard shows 0% conversion even though some users converted" (cause: `int` division `converted / visitors * 100`; fix: `converted * 100.0 / visitors`, or `100L * converted / visitors` for a whole-number percent, and guard `visitors == 0`).
- Still open from Day 2: Problem 2 (Swap three ways) and Problem 3 (Big Rectangle, `long` area).

### Extra scenario (added 3 Dec 2026)
**Q:** Your conversion-rate dashboard shows 0% for every day, but the database clearly has some conversions. The code is `int rate = converted / visitors * 100;`. What's wrong and how do you fix it?
**Model answer:** Both values are `int`, so `converted / visitors` is integer division. For 37 / 1000 it gives 0, and 0 × 100 is still 0. Multiply first and switch to decimal maths: `double rate = converted * 100.0 / visitors;`. If you need a whole number, `long rate = 100L * converted / visitors;` (the `long` stops overflow when counts are large). Also check `visitors == 0` first, because integer division by zero throws `ArithmeticException`, while double division gives `NaN` or `Infinity`, which looks broken on a dashboard. All of this is O(1).
