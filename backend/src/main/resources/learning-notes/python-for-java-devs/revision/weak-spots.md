# Python for Java Developers: Weak Spots

**Goal:** the fourteen places where Java instincts give the wrong Python answer, each with a runnable demo of the trap, the fix, and the Java behaviour next to it. Read this the night before an interview.

**Verified:** every Python block was run with python3 (standard library only) and the real output is shown; every Java block was compiled with JDK 21.

## How to use this page
> **In one line:** predict the output of each demo before reading it, then say the fix out loud.
>
> **Picture:** a list of potholes on your daily road, with where each one is.

- Each section: the trap in one line, a demo, the fix, and the Java behaviour.
- If you predicted wrong, go back to the day note linked in the section text.
- Come back after each quiz and add a tick next to the ones you got right.

## 1. Integer division and modulo round differently
> **In one line:** Python // floors towards minus infinity and % follows the divisor's sign; Java truncates towards zero.
>
> **Picture:** two clocks that disagree only before midnight.

Day 1. Matters for negative indexes, bucketing and time arithmetic.

**Python:**

```python
import math
print(-7 // 2, -7 % 2, int(-7 / 2), math.fmod(-7, 2))
```

**Output:**

```text
-4 1 -3 -1.0
```

**Java equivalent:**

```java
System.out.println(-7 / 2 + " " + -7 % 2 + " " + Math.floorDiv(-7, 2) + " " + Math.floorMod(-7, 2)); // -3 -1 -4 1
```

## 2. round() is banker's rounding
> **In one line:** round(2.5) is 2 and round(3.5) is 4: ties go to the even neighbour.
>
> **Picture:** a referee who settles every tie by a fixed coin.

Day 1. Use decimal.Decimal with ROUND_HALF_UP for money.

**Python:**

```python
from decimal import Decimal, ROUND_HALF_UP
print(round(2.5), round(3.5), round(0.125, 2))
print(Decimal("2.5").quantize(Decimal("1"), rounding=ROUND_HALF_UP))
```

**Output:**

```text
2 4 0.12
3
```

**Java equivalent:**

```java
System.out.println(Math.round(2.5) + " " + Math.round(3.5) + " " + new BigDecimal("2.5").setScale(0, RoundingMode.HALF_EVEN)); // 3 4 2
```

## 3. Truthiness
> **In one line:** empty containers, 0, "" and None are false; every other string, including "False", is true.
>
> **Picture:** a door that opens for anyone carrying anything.

Day 1. Write `if x is None` when you mean missing, and `if not items` when you mean empty.

**Python:**

```python
for v in [0, 0.0, "", "0", "False", [], [0], None]:
    print(repr(v), bool(v))
```

**Output:**

```text
0 False
0.0 False
'' False
'0' True
'False' True
[] False
[0] True
None False
```

**Java equivalent:**

```java
String s = "False"; // Java never converts strings or numbers to boolean
System.out.println(Boolean.parseBoolean(s) + " " + s.isEmpty()); // false false
```

## 4. Shared references: [[0] * n] * m and aliasing
> **In one line:** multiplying a list copies references, so every row is the same list; assignment never copies.
>
> **Picture:** three doors that all open onto the same room.

Day 2. Build rows with a comprehension; copy with list(x), x[:] or copy.deepcopy.

**Python:**

```python
grid = [[0] * 2] * 2
grid[0][0] = 9
print(grid)
a = [1, 2]
b = a
b.append(3)
print(a, a is b, a is list(a))
```

**Output:**

```text
[[9, 0], [9, 0]]
[1, 2, 3] True False
```

**Java equivalent:**

```java
int[][] grid = new int[2][2]; // Java allocates separate rows
grid[0][0] = 9; // only one row changes
System.out.println(Arrays.deepToString(grid)); // [[9, 0], [0, 0]]
```

## 5. list.pop(0) and x in list are O(n)
> **In one line:** a list is an array; removing from the front shifts everything and membership scans.
>
> **Picture:** taking the bottom plate out of a stack.

Day 2. Use collections.deque for queues and a set for membership.

**Python:**

```python
from collections import deque
import timeit
q = deque(range(5)); q.popleft(); q.append(5)
print(q)
big = list(range(100_000)); s = set(big)
print(timeit.timeit(lambda: 99_999 in s, number=200) < timeit.timeit(lambda: 99_999 in big, number=200))
```

**Output:**

```text
deque([1, 2, 3, 4, 5])
True
```

**Java equivalent:**

```java
Deque<Integer> q = new ArrayDeque<>(List.of(0, 1, 2)); // O(1) at both ends
q.pollFirst(); q.addLast(3); // like popleft and append
System.out.println(q); // [1, 2, 3]
```

## 6. Mutable default arguments
> **In one line:** a default value is created once when def runs, and shared by every call.
>
> **Picture:** a shared notebook left on the counter for every customer.

Day 3. Default to None and create the object inside.

**Python:**

```python
def bad(x, acc=[]):
    acc.append(x); return acc
def good(x, acc=None):
    acc = [] if acc is None else acc
    acc.append(x); return acc
print(bad(1), bad(2))
print(good(1), good(2))
```

**Output:**

```text
[1, 2] [1, 2]
[1] [2]
```

**Java equivalent:**

```java
static List<Integer> good(int x) { List<Integer> acc = new ArrayList<>(); acc.add(x); return acc; } // Java builds a new list per call; no defaults exist
```

## 7. Late-binding closures
> **In one line:** a lambda reads the variable when called, not when created.
>
> **Picture:** a note saying "look at the scoreboard" rather than the score itself.

Day 3. Bind with a default argument (lambda i=i: i) or functools.partial.

**Python:**

```python
fs = [lambda: i for i in range(3)]
gs = [lambda i=i: i for i in range(3)]
print([f() for f in fs], [g() for g in gs])
```

**Output:**

```text
[2, 2, 2] [0, 1, 2]
```

**Java equivalent:**

```java
List<Supplier<Integer>> fs = new ArrayList<>(); // Java forces effectively final captures
for (int i = 0; i < 3; i++) { int j = i; fs.add(() -> j); } // a copy per iteration
System.out.println(fs.stream().map(Supplier::get).toList()); // [0, 1, 2]
```

## 8. __eq__ without __hash__
> **In one line:** defining __eq__ sets __hash__ to None, so instances cannot go into sets or dict keys.
>
> **Picture:** changing the lock but forgetting to cut a matching key.

Day 4. Use @dataclass(frozen=True), or define both on the same fields.

**Python:**

```python
class P:
    def __init__(self, x): self.x = x
    def __eq__(self, o): return self.x == o.x
try:
    {P(1)}
except TypeError as e:
    print("TypeError:", e)
from dataclasses import dataclass
@dataclass(frozen=True)
class Q:
    x: int
print(len({Q(1), Q(1)}))
```

**Output:**

```text
TypeError: unhashable type: 'P'
1
```

**Java equivalent:**

```java
record Q(int x) {} // records generate equals and hashCode together
System.out.println(new HashSet<>(List.of(new Q(1))).contains(new Q(1))); // true
```

## 9. Bare except and swallowed errors
> **In one line:** except: catches everything, including KeyboardInterrupt and your own bugs.
>
> **Picture:** a fire blanket thrown over every alarm, real or not.

Day 5. Catch the narrowest exception; re-raise with raise ... from e.

**Python:**

```python
def to_int(s):
    try:
        return int(s)
    except ValueError:
        return None
print(to_int("12"), to_int("x"))
try:
    try:
        {}["k"]
    except KeyError as e:
        raise RuntimeError("config missing") from e
except RuntimeError as e:
    print(e, "| cause:", repr(e.__cause__))
```

**Output:**

```text
12 None
config missing | cause: KeyError('k')
```

**Java equivalent:**

```java
try { Integer.parseInt("x"); } catch (NumberFormatException e) { System.out.println("narrow catch: " + e.getMessage()); } // catch only what you expect
```

## 10. Removing while iterating
> **In one line:** Python does not throw ConcurrentModificationException for lists; it silently skips elements.
>
> **Picture:** counting people in a queue while some leave.

Days 2 and 3. Build a new list, or iterate over a copy.

**Python:**

```python
xs = [2, 4, 5, 6]
for x in xs:
    if x % 2 == 0:
        xs.remove(x)
print("buggy:", xs)
ys = [2, 4, 5, 6]
print("fixed:", [y for y in ys if y % 2])
```

**Output:**

```text
buggy: [4, 5]
fixed: [5]
```

**Java equivalent:**

```java
List<Integer> xs = new ArrayList<>(List.of(2, 4, 5, 6)); // Java: use removeIf
xs.removeIf(x -> x % 2 == 0); // safe removal
System.out.println(xs); // [5]
```

## 11. Generators are single-use
> **In one line:** a generator is exhausted after one pass; the second pass is silently empty.
>
> **Picture:** a ticket roll: once torn off, the tickets are gone.

Day 7. Store a list when you need two passes, or make a function that returns a fresh generator.

**Python:**

```python
g = (x * x for x in range(3))
print(sum(g), sum(g))
squares = lambda: (x * x for x in range(3))
print(sum(squares()), sum(squares()))
```

**Output:**

```text
5 0
5 5
```

**Java equivalent:**

```java
Stream<Integer> s = Stream.of(1, 2, 3); // Java streams are single-use too
s.count(); // first use
try { s.count(); } catch (IllegalStateException e) { System.out.println("stream reused: " + e.getMessage()); } // Java throws instead
```

## 12. Type hints are not enforced
> **In one line:** hints document intent; only a checker or a library like pydantic acts on them.
>
> **Picture:** a "please wipe your feet" sign with no doorman.

Day 8. Run mypy or pyright in CI; validate input at boundaries.

**Python:**

```python
def double(n: int) -> int:
    return n * 2
print(double("ab"), double([1]))
```

**Output:**

```text
abab [1, 1]
```

**Java equivalent:**

```java
static int twice(int n) { return n * 2; } // javac rejects twice("ab") at compile time
```

## 13. Blocking calls inside async code
> **In one line:** time.sleep or a blocking driver freezes the single event-loop thread.
>
> **Picture:** one waiter who stops to watch a kettle boil.

Day 9. await asyncio.sleep, use async libraries, or asyncio.to_thread for blocking ones.

**Python:**

```python
import asyncio, time
async def blocking(): time.sleep(0.05)
async def friendly(): await asyncio.sleep(0.05)
async def timed(f):
    t = time.perf_counter(); await asyncio.gather(*(f() for _ in range(4))); return time.perf_counter() - t
async def main():
    print("blocking overlapped:", await timed(blocking) < 0.1)
    print("friendly overlapped:", await timed(friendly) < 0.1)
asyncio.run(main())
```

**Output:**

```text
blocking overlapped: False
friendly overlapped: True
```

**Java equivalent:**

```java
try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) { // blocking is fine on virtual threads
    for (int i = 0; i < 4; i++) ex.submit(() -> { Thread.sleep(50); return 0; }); // they overlap
} // waits for all
```

## 14. NaN and float32 surprises in data code
> **In one line:** NaN is not equal to itself, and float32 keeps about 7 digits.
>
> **Picture:** a blank form field that does not even match another blank.

Day 10. Use isnan or isna; choose dtypes on purpose. Note the third value below: list.count checks identity before equality, so it finds the very same NaN object. Containers can hide the rule, which is why you test with isnan and never by comparing.

**Python:**

```python
import math, struct
nan = float("nan")
print(nan == nan, math.isnan(nan), [1.0, nan].count(nan))
print(struct.unpack("f", struct.pack("f", 16_777_217.0))[0])
```

**Output:**

```text
False True 1
16777216.0
```

**Java equivalent:**

```java
System.out.println((Double.NaN == Double.NaN) + " " + (float) 16_777_217.0); // false 1.6777216E7
```

## Score yourself
> **In one line:** tick the spots you predicted correctly.
>
> **Picture:** a pilot's checklist before take-off.

| Spot | Day | Predicted right? |
|---|---|---|
| Integer division and modulo round differently | 1 |   |
| round() is banker's rounding | 1 |   |
| Truthiness | 1 |   |
| Shared references: [[0] * n] * m and aliasing | 2 |   |
| list.pop(0) and x in list are O(n) | 2 |   |
| Mutable default arguments | 3 |   |
| Late-binding closures | 3 |   |
| __eq__ without __hash__ | 4 |   |
| Bare except and swallowed errors | 5 |   |
| Removing while iterating | 2 and 3 |   |
| Generators are single-use | 7 |   |
| Type hints are not enforced | 8 |   |
| Blocking calls inside async code | 9 |   |
| NaN and float32 surprises in data code | 10 |   |

Back to the [revision plan](revision-plan.md) or the [flashcards](flashcards.md).
