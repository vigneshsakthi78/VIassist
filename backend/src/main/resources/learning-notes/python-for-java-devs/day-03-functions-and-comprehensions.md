# Python Day 3: Functions, *args and **kwargs, Lambdas and Comprehensions

**Goal:** write Python functions the way a Java developer writes methods, then go further: default and keyword arguments, variable arguments, functions as values, closures, lambdas, comprehensions that replace most streams, and the standard helpers (any, all, zip, sorted with key, functools).

**Facts used today (from official docs, read without saving):**
- **Python tutorial, More on Defining Functions:** default values are evaluated once, when the function is defined, so a mutable default (a list or dict) is shared between calls; parameters before `/` are positional-only and after `*` are keyword-only; `*args` collects extra positional arguments into a tuple and `**kwargs` collects extra keyword arguments into a dict.
- **Python tutorial, Data Structures:** list comprehensions build lists from a for clause and optional if clauses; dict and set comprehensions work the same way; a generator expression in parentheses produces items lazily.
- **Python docs, functools:** `lru_cache` and `cache` memoize a function; `partial` fixes some arguments; `reduce` folds an iterable from the left.
- **Python docs, sys.getrecursionlimit:** the default limit is 1000 frames in CPython.

**How this note was verified:** every Python block was run with python3 (standard library only) and its real output is shown. Every Java equivalent was compiled with JDK 21.

**Read this with:** [Java Day 7](../java-dsa/day-07-methods.md) (Java methods), [Java Day 18](../java-dsa/day-18-recursion.md) (recursion).

## 1. def: a function without a class
> **In one line:** Python functions live at the top level of a module; there is no static method boilerplate and no return type.
>
> **Picture:** a kitchen gadget you can pick up from the drawer, instead of a tool bolted to one workbench.

`def name(params):` then an indented body. No return type, no access modifier. A function without `return` returns `None`. There is no overloading: defining the same name twice replaces the first one. Use default values or `*args` instead of overloads.

**Python:**

```python
def area(w, h=None):
    if h is None:
        h = w            # a square: replaces an overload
    return w * h
print(area(3), area(3, 4))
def area(w):             # redefining replaces the old one
    return w * w
try:
    area(3, 4)
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
9 12
TypeError: area() takes 1 positional argument but 2 were given
```

**Java equivalent:**

```java
static int area(int w) { return w * w; } // overload 1
static int area(int w, int h) { return w * h; } // overload 2: Java picks by parameter types
static void demo() { // a caller
    System.out.println(area(3) + " " + area(3, 4)); // 9 12
} // end demo
```

## 2. Default and keyword arguments
> **In one line:** callers can name arguments in any order and skip the ones with defaults.
>
> **Picture:** ordering coffee by saying "large, oat milk" instead of filling every box on a form.

Keyword arguments make calls self-explaining: `connect(host="db", timeout=5)`. Positional arguments must come before keyword ones. Java has no named arguments; it uses builders or overloads to get the same effect.

**Python:**

```python
def connect(host, port=5432, timeout=10, ssl=False):
    return f"{host}:{port} timeout={timeout} ssl={ssl}"
print(connect("db"))
print(connect("db", timeout=3))
print(connect(port=6543, host="replica", ssl=True))
```

**Output:**

```text
db:5432 timeout=10 ssl=False
db:5432 timeout=3 ssl=False
replica:6543 timeout=10 ssl=True
```

**Java equivalent:**

```java
record Conn(String host, int port, int timeout, boolean ssl) { // the settings
    static Builder builder(String host) { return new Builder(host); } // start a builder
} // end Conn
static class Builder { // Java's stand-in for keyword arguments
    String host; int port = 5432; int timeout = 10; boolean ssl; // defaults
    Builder(String host) { this.host = host; } // required part
    Builder timeout(int t) { timeout = t; return this; } // a named setting
    Conn build() { return new Conn(host, port, timeout, ssl); } // finish
} // end Builder
```

## 3. The mutable default trap
> **In one line:** a default value is created once when def runs, so a list default is shared by every call.
>
> **Picture:** a shared notepad left at a hotel desk: every guest writes on the same page.

This is the most famous Python bug. Use `None` as the default and create the list inside. Java has no equivalent bug because Java has no default arguments.

**Python:**

```python
def add_bad(item, bucket=[]):
    bucket.append(item)
    return bucket
print(add_bad(1), add_bad(2))
def add_good(item, bucket=None):
    if bucket is None:
        bucket = []
    bucket.append(item)
    return bucket
print(add_good(1), add_good(2))
```

**Output:**

```text
[1, 2] [1, 2]
[1] [2]
```

**Java equivalent:**

```java
static List<Integer> addGood(int item) { return addGood(item, new ArrayList<>()); } // a fresh list per call
static List<Integer> addGood(int item, List<Integer> bucket) { // caller-supplied list
    bucket.add(item); // add
    return bucket; // the same list back
} // end addGood
```

## 4. *args and **kwargs
> **In one line:** *args gathers extra positional arguments into a tuple and **kwargs gathers extra named ones into a dict.
>
> **Picture:** a mail sorter with one tray for unlabelled letters and one rack of labelled pigeonholes.

`*args` is Java varargs (`int... nums`). `**kwargs` has no Java equivalent; the closest is passing a `Map<String, Object>`. A bare `*` makes the following parameters keyword-only; a `/` makes the earlier ones positional-only. The order is: positional, `*args`, keyword-only, `**kwargs`.

**Python:**

```python
def total(*nums):
    return sum(nums)
print(total(), total(1, 2, 3))
def tag(name, *classes, **attrs):
    extra = " ".join(f'{k}="{v}"' for k, v in attrs.items())
    return f"<{name} class='{' '.join(classes)}' {extra}>"
print(tag("div", "card", "big", id="x", role="note"))
def move(x, y, /, *, speed=1):
    return (x * speed, y * speed)
print(move(1, 2, speed=3))
try:
    move(x=1, y=2)
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
0 6
<div class='card big' id="x" role="note">
(3, 6)
TypeError: move() got some positional-only arguments passed as keyword arguments: 'x, y'
```

**Java equivalent:**

```java
static int total(int... nums) { return Arrays.stream(nums).sum(); } // varargs
static String tag(String name, Map<String, String> attrs, String... classes) { // a map for named extras
    return "<" + name + " class='" + String.join(" ", classes) + "' " + attrs + ">"; // build the tag
} // end tag
```

## 5. Unpacking arguments into a call
> **In one line:** a star in a call spreads a list into positional arguments, and two stars spread a dict into keyword arguments.
>
> **Picture:** emptying a bag of ingredients straight into the mixing bowl instead of handing them over one by one.

`f(*[1, 2])` is `f(1, 2)`; `f(**{{"a": 1}})` is `f(a=1)`. `zip(*matrix)` uses this to transpose a matrix. Java needs explicit indexing or reflection.

**Python:**

```python
def point(x, y, z=0):
    return (x, y, z)
coords = [1, 2]
opts = {"z": 9}
print(point(*coords), point(*coords, **opts))
m = [[1, 2, 3], [4, 5, 6]]
print(list(zip(*m)))
print(*[1, 2, 3], sep=" | ")
```

**Output:**

```text
(1, 2, 0) (1, 2, 9)
[(1, 4), (2, 5), (3, 6)]
1 | 2 | 3
```

**Java equivalent:**

```java
int[][] m = {{1, 2, 3}, {4, 5, 6}}; // a 2 by 3 matrix
int[][] t = new int[3][2]; // transpose by hand
for (int r = 0; r < 2; r++) for (int c = 0; c < 3; c++) t[c][r] = m[r][c]; // swap indexes
System.out.println(Arrays.deepToString(t)); // [[1, 4], [2, 5], [3, 6]]
```

## 6. Scope: local, enclosing, global, built-in
> **In one line:** Python looks names up in four rings, LEGB, and needs nonlocal or global to assign to an outer name.
>
> **Picture:** looking for keys: first your pocket, then the room, then the house, then the street.

Reading an outer name is fine. Assigning to it inside a function creates a new local, unless you declare `nonlocal` (enclosing function) or `global` (module). Java lambdas can only capture effectively final locals, which is why Java code uses an `AtomicInteger` or a one-element array for counters.

**Python:**

```python
count = 0
def bump():
    global count
    count += 1
bump(); bump(); print(count)
def make_counter():
    n = 0
    def inc():
        nonlocal n
        n += 1
        return n
    return inc
c = make_counter()
print(c(), c(), c())
def broken():
    try:
        total += 1
    except UnboundLocalError as e:
        print("UnboundLocalError:", e)
total = 5
broken()
```

**Output:**

```text
2
1 2 3
UnboundLocalError: cannot access local variable 'total' where it is not associated with a value
```

**Java equivalent:**

```java
static Supplier<Integer> makeCounter() { // a closure in Java
    AtomicInteger n = new AtomicInteger(); // captured variables must be effectively final
    return n::incrementAndGet; // the object inside can still change
} // end makeCounter
static void demo() { // a caller
    Supplier<Integer> c = makeCounter(); // a new counter
    System.out.println(c.get() + " " + c.get() + " " + c.get()); // 1 2 3
} // end demo
```

(`java.util.concurrent.atomic.AtomicInteger` is the class used; the compile check imports it.)

## 7. Functions are values
> **In one line:** a Python function is an object: store it in a variable, a list or a dict, and pass it to other functions.
>
> **Picture:** a remote control you can hand to someone else, who presses the button later.

Java needs a functional interface (`Function<T, R>`, `BiFunction`, `Supplier`) to hold behaviour. Python just uses the function name without parentheses. A dict of functions replaces a `switch` or a strategy pattern.

**Python:**

```python
def double(x): return x * 2
def square(x): return x * x
ops = {"double": double, "square": square, "neg": lambda x: -x}
for name in ["double", "square", "neg"]:
    print(name, ops[name](7))
def apply_twice(f, x):
    return f(f(x))
print(apply_twice(square, 3), double.__name__)
```

**Output:**

```text
double 14
square 49
neg -7
81 double
```

**Java equivalent:**

```java
Map<String, Function<Integer, Integer>> ops = new LinkedHashMap<>(); // name to behaviour
ops.put("double", x -> x * 2); ops.put("square", x -> x * x); ops.put("neg", x -> -x); // three strategies
for (var e : ops.entrySet()) System.out.println(e.getKey() + " " + e.getValue().apply(7)); // call each
Function<Integer, Integer> sq = ops.get("square"); // pull one out
System.out.println(sq.andThen(sq).apply(3)); // 81, apply_twice
```

## 8. lambda and the late-binding trap
> **In one line:** a lambda is a one-expression anonymous function; closures look up loop variables when called, not when created.
>
> **Picture:** sticky notes that say "the number on the board", not the number written when you stuck them.

A Python lambda can hold only one expression, no statements. Inside a loop, every lambda sees the final value of the loop variable, because it reads the variable at call time. Bind the current value with a default argument `lambda x, i=i: ...`. Java avoids this because captured variables must be effectively final, so each loop pass captures its own copy.

**Python:**

```python
fs = [lambda x: x * i for i in range(3)]
print([f(10) for f in fs])            # all use i = 2
fs = [lambda x, i=i: x * i for i in range(3)]
print([f(10) for f in fs])            # 0, 10, 20
pairs = [(1, "b"), (2, "a")]
print(sorted(pairs, key=lambda p: p[1]))
```

**Output:**

```text
[20, 20, 20]
[0, 10, 20]
[(2, 'a'), (1, 'b')]
```

**Java equivalent:**

```java
List<Function<Integer, Integer>> fs = new ArrayList<>(); // a list of lambdas
for (int i = 0; i < 3; i++) { final int k = i; fs.add(x -> x * k); } // each pass captures its own k
System.out.println(fs.stream().map(f -> f.apply(10)).toList()); // [0, 10, 20]
```

## 9. List comprehensions: the everyday stream
> **In one line:** [expr for x in items if cond] replaces most stream().filter().map().collect() chains.
>
> **Picture:** a sieve and a stamp in one go: shake out what you do not want, stamp the rest.

Read a comprehension left to right as "give me expr, for each x, if cond". Two `for` clauses flatten (Java `flatMap`); the first `for` is the outer loop. A conditional expression in the expr part (`a if c else b`) transforms instead of filtering. Keep them short; use a loop when it needs more than one line of logic.

**Python:**

```python
nums = [1, 2, 3, 4, 5, 6]
print([n * n for n in nums if n % 2 == 0])
print(["even" if n % 2 == 0 else "odd" for n in nums[:3]])
grid = [[1, 2], [3, 4], [5]]
print([x for row in grid for x in row])
print([(r, c) for r in range(2) for c in range(2)])
```

**Output:**

```text
[4, 16, 36]
['odd', 'even', 'odd']
[1, 2, 3, 4, 5]
[(0, 0), (0, 1), (1, 0), (1, 1)]
```

**Java equivalent:**

```java
List<Integer> nums = List.of(1, 2, 3, 4, 5, 6); // input
System.out.println(nums.stream().filter(n -> n % 2 == 0).map(n -> n * n).toList()); // [4, 16, 36]
List<List<Integer>> grid = List.of(List.of(1, 2), List.of(3, 4), List.of(5)); // nested lists
System.out.println(grid.stream().flatMap(List::stream).toList()); // [1, 2, 3, 4, 5]
```

## 10. dict and set comprehensions
> **In one line:** curly braces with key: value build a dict; curly braces with one expression build a set.
>
> **Picture:** the same sieve, but the results land in labelled drawers or a bag of unique items.

`{{k: v for ...}}` replaces `Collectors.toMap`; `{{x for ...}}` replaces `Collectors.toSet`. Later keys overwrite earlier ones silently (Java `toMap` throws on duplicates unless you pass a merge function).

**Python:**

```python
words = ["apple", "kiwi", "fig", "banana"]
lengths = {w: len(w) for w in words}
print(lengths)
print(sorted({len(w) for w in words}))
inv = {v: k for k, v in {"a": 1, "b": 1}.items()}
print(inv)
```

**Output:**

```text
{'apple': 5, 'kiwi': 4, 'fig': 3, 'banana': 6}
[3, 4, 5, 6]
{1: 'b'}
```

**Java equivalent:**

```java
List<String> words = List.of("apple", "kiwi", "fig", "banana"); // input
Map<String, Integer> lengths = words.stream().collect(Collectors.toMap(w -> w, String::length, (a, b) -> b, LinkedHashMap::new)); // keep order
System.out.println(lengths); // {apple=5, kiwi=4, fig=3, banana=6}
Set<Integer> sizes = words.stream().map(String::length).collect(Collectors.toCollection(TreeSet::new)); // sorted set
System.out.println(sizes); // [3, 4, 5, 6]
```

## 11. Generator expressions: lazy comprehensions
> **In one line:** parentheses instead of brackets give a lazy stream that produces one item at a time.
>
> **Picture:** a tap instead of a bucket: water flows only while you hold the glass under it.

`sum(x * x for x in range(10**6))` never builds a million-item list. A generator can be consumed only once. Day 7 covers generators fully. This matches Java streams, which are also lazy and single-use.

**Python:**

```python
import sys
squares_list = [x * x for x in range(1000)]
squares_gen = (x * x for x in range(1000))
print(sum(squares_gen), sys.getsizeof(squares_list) > sys.getsizeof(squares_gen))
print(sum(squares_gen))   # already used up: 0
```

**Output:**

```text
332833500 True
0
```

**Java equivalent:**

```java
Stream<Integer> s = IntStream.range(0, 1000).map(x -> x * x).boxed(); // lazy and single-use
System.out.println(s.mapToInt(Integer::intValue).sum()); // 332833500
// s.count(); // IllegalStateException: stream has already been operated upon
```

## 12. Built-in helpers: any, all, zip, enumerate, min, max, sum
> **In one line:** a small set of built-ins replaces most loops with counters and flags.
>
> **Picture:** a Swiss army knife that lives in your pocket, no import needed.

`any` and `all` short-circuit like `anyMatch` and `allMatch`. `min` and `max` take `key=` and `default=` (for empty input). `zip` stops at the shortest input; pass `strict=True` to raise an error when lengths differ.

**Python:**

```python
nums = [3, -1, 4]
print(any(n < 0 for n in nums), all(n < 10 for n in nums))
words = ["kiwi", "fig", "banana"]
print(min(words, key=len), max(words, key=len), max([], default=None))
print(sum([0.5, 0.25]), sum([[1], [2]], []))
try:
    list(zip([1, 2], [3], strict=True))
except ValueError as e:
    print("ValueError:", e)
```

**Output:**

```text
True True
fig banana None
0.75 [1, 2]
ValueError: zip() argument 2 is shorter than argument 1
```

**Java equivalent:**

```java
List<Integer> nums = List.of(3, -1, 4); // input
System.out.println(nums.stream().anyMatch(n -> n < 0) + " " + nums.stream().allMatch(n -> n < 10)); // true true
List<String> words = List.of("kiwi", "fig", "banana"); // words
System.out.println(words.stream().min(Comparator.comparingInt(String::length)).orElse(null)); // fig
```

## 13. functools: lru_cache, partial and reduce
> **In one line:** lru_cache memoizes a function in one line, partial fixes some arguments, reduce folds a list.
>
> **Picture:** a cheat sheet that remembers every answer you have already worked out.

`@lru_cache(maxsize=None)` (or `@cache`) turns an exponential recursion into a linear one, like a `HashMap` memo in Java. Arguments must be hashable. `partial(pow, exp=2)` creates a new function with `exp` fixed. `reduce(f, items, start)` is `stream().reduce(start, f)`.

**Python:**

```python
from functools import lru_cache, partial, reduce
calls = 0
@lru_cache(maxsize=None)
def fib(n):
    global calls
    calls += 1
    return n if n < 2 else fib(n - 1) + fib(n - 2)
print(fib(80), calls)
square = partial(pow, exp=2)
print(square(9))
print(reduce(lambda acc, x: acc * x, [1, 2, 3, 4], 1))
```

**Output:**

```text
23416728348467685 81
81
24
```

**Java equivalent:**

```java
static Map<Integer, Long> memo = new HashMap<>(); // a hand-written cache
static long fib(int n) { // memoized Fibonacci
    if (n < 2) return n; // base cases
    Long hit = memo.get(n); if (hit != null) return hit; // cache hit
    long v = fib(n - 1) + fib(n - 2); // compute once
    memo.put(n, v); return v; // store and return
} // end fib
```

## 14. Recursion depth
> **In one line:** CPython stops recursion at about 1000 frames by default, far below a typical Java stack, so deep recursion should become a loop.
>
> **Picture:** a staircase with a locked door on floor 1000.

`RecursionError` is the Python `StackOverflowError`, and it comes much earlier. `sys.setrecursionlimit` can raise it, but very deep recursion can still crash the interpreter. For DFS on big inputs, use an explicit stack (a list).

**Python:**

```python
import sys
print(sys.getrecursionlimit())
def depth(n):
    return 0 if n == 0 else 1 + depth(n - 1)
print(depth(900))
try:
    depth(5000)
except RecursionError as e:
    print("RecursionError:", str(e)[:40])
def depth_loop(n):
    count = 0
    while n:
        n -= 1; count += 1
    return count
print(depth_loop(5000))
```

**Output:**

```text
1000
900
RecursionError: maximum recursion depth exceeded
5000
```

**Java equivalent:**

```java
static int depth(int n) { return n == 0 ? 0 : 1 + depth(n - 1); } // fine for thousands of frames
static void demo() { // a caller
    System.out.println(depth(5000)); // usually works with the default stack
    try { depth(10_000_000); } catch (StackOverflowError e) { System.out.println("StackOverflowError"); } // too deep
} // end demo
```

## 15. Docstrings and type hints (preview)
> **In one line:** a string at the top of a function documents it, and hints describe types without enforcing them.
>
> **Picture:** a label on a jar: it tells you what should be inside, but does not stop someone putting salt in the sugar jar.

The first string in a function is its docstring, readable with `help()` or `f.__doc__` (the Python Javadoc). Hints like `def f(x: int) -> str` are ignored at run time; tools like mypy check them (Day 8).

**Python:**

```python
def greet(name: str, times: int = 1) -> str:
    """Return the greeting repeated `times` times."""
    return " ".join([f"hi {name}"] * times)
print(greet("anu", 2))
print(greet.__doc__)
print(greet(5))       # hints are not enforced
```

**Output:**

```text
hi anu hi anu
Return the greeting repeated `times` times.
hi 5
```

**Java equivalent:**

```java
/** Return the greeting repeated times times. */ // Javadoc is the docstring
static String greet(String name, int times) { // types are enforced by the compiler
    return String.join(" ", Collections.nCopies(times, "hi " + name)); // repeat
} // end greet
```

## 16. Inside CPython: how a call binds arguments to parameters
> **In one line:** a call fills parameters in a fixed order: positional arguments first, then keywords, then *args and **kwargs collect the rest, then defaults fill any gaps; any mismatch is a TypeError.
>
> **Picture:** seating guests at a dinner: first by ticket number, then by name card, then the overflow table, then empty seats get a default guest.

The interpreter does this binding for every call (Java does it at compile time with overloading). The function below re-implements the rules on a simplified signature, and `inspect.signature(...).bind` checks the answer, because `inspect` uses the same rules as the interpreter. Big-O: binding is O(number of arguments); keyword lookup uses a small dict.

**Python:**

```python
import inspect
def bind(params, defaults, args, kwargs, star_args=None, star_kwargs=None):
    bound, args = {}, list(args)
    for p in params:
        if args:
            bound[p] = args.pop(0)
    if args:
        if not star_args:
            raise TypeError("too many positional arguments")
        bound[star_args] = tuple(args)
    elif star_args:
        bound[star_args] = ()
    extra = {}
    for k, v in kwargs.items():
        if k in params:
            if k in bound:
                raise TypeError(f"multiple values for argument {k!r}")
            bound[k] = v
        elif star_kwargs:
            extra[k] = v
        else:
            raise TypeError(f"unexpected keyword argument {k!r}")
    if star_kwargs:
        bound[star_kwargs] = extra
    for p in params:
        if p not in bound:
            if p not in defaults:
                raise TypeError(f"missing required argument {p!r}")
            bound[p] = defaults[p]
    return bound
def f(a, b, c=3, *rest, **opts):
    pass
for args, kwargs in [((1, 2), {}), ((1, 2, 4, 5, 6), {"x": 9}), ((1,), {"b": 2, "c": 7})]:
    mine = bind(["a", "b", "c"], {"c": 3}, args, kwargs, "rest", "opts")
    real = inspect.signature(f).bind(*args, **kwargs); real.apply_defaults()
    print(mine, mine == dict(real.arguments))
try:
    bind(["a", "b", "c"], {"c": 3}, (1, 2), {"a": 5}, "rest", "opts")
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
{'a': 1, 'b': 2, 'rest': (), 'opts': {}, 'c': 3} True
{'a': 1, 'b': 2, 'c': 4, 'rest': (5, 6), 'opts': {'x': 9}} True
{'a': 1, 'rest': (), 'b': 2, 'c': 7, 'opts': {}} True
TypeError: multiple values for argument 'a'
```

**Java equivalent:**

```java
static String f(int a, int b) { return f(a, b, 3); } // Java simulates a default with an overload
static String f(int a, int b, int c, int... rest) { return a + " " + b + " " + c + " " + rest.length; } // varargs collect the rest
static void demo() { System.out.println(f(1, 2) + " | " + f(1, 2, 4, 5, 6)); } // 1 2 3 0 | 1 2 4 2
```

## 17. Inside CPython: closures are cells, and lru_cache is a dict plus a linked list
> **In one line:** an inner function keeps outer variables in "cell" objects shared with the outer scope; functools.lru_cache maps argument tuples to results and evicts the least recently used entry in O(1).
>
> **Picture:** a shared locker that both the parent and child functions have keys to; a cache is a notebook with the oldest page torn out when it is full.

`f.__closure__` shows the cells, and `nonlocal` writes into them. For the cache, CPython's `lru_cache` keeps a dict from the argument key to a node in a circular doubly linked list; a hit moves the node to the front, a miss inserts at the front and drops the tail when full. Below, the same design is built on an ordinary dict (dicts keep insertion order, so "move to the end" is pop and re-insert, O(1)) and compared with the real decorator's statistics.

| lru_cache operation | Cost |
|---|---|
| hit (key found) | O(1) plus hashing the arguments |
| miss with room | O(1) plus the function call |
| miss when full | O(1) eviction of the oldest entry |
| arguments must be | hashable (lists are not) |

**Python:**

```python
import functools
def counter():
    n = 0
    def inc():
        nonlocal n
        n += 1
        return n
    return inc
c = counter(); c(); c()
print(c.__closure__[0].cell_contents, c.__code__.co_freevars)
def my_lru(maxsize):
    def deco(fn):
        cache, stats = {}, {"hits": 0, "misses": 0}
        def wrapper(*args):
            if args in cache:
                stats["hits"] += 1
                value = cache.pop(args)
                cache[args] = value
                return value
            stats["misses"] += 1
            value = fn(*args)
            cache[args] = value
            if len(cache) > maxsize:
                del cache[next(iter(cache))]
            return value
        wrapper.stats = stats
        return wrapper
    return deco
@my_lru(maxsize=2)
def sq(x): return x * x
@functools.lru_cache(maxsize=2)
def sq2(x): return x * x
for x in (1, 2, 1, 3, 2, 1):
    sq(x); sq2(x)
info = sq2.cache_info()
print(sq.stats, (info.hits, info.misses))
```

**Output:**

```text
2 ('n',)
{'hits': 1, 'misses': 5} (1, 5)
```

**Java equivalent:**

```java
class Lru<K, V> extends LinkedHashMap<K, V> { // access-ordered LinkedHashMap is Java's LRU building block
    private final int max; // capacity
    Lru(int max) { super(16, 0.75f, true); this.max = max; } // true = access order
    @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > max; } // evict the least recently used
}
```

## 18. Dry runs: name lookup, defaults and memoised recursion
> **In one line:** three traces of the function rules that cause real bugs.
>
> **Picture:** following a parcel through each depot on its way.

**Dry run 1: LEGB lookup for the name x**

Python looks for a name in the Local scope, then Enclosing functions, then Global, then Built-in, and stops at the first hit. Whether a name is local is decided for the whole function at compile time: a function that assigns x anywhere treats every x in it as local (reading it before the assignment raises UnboundLocalError), so the two cases are written as two functions.

| where we read x | scope that answered | value |
|---|---|---|
| with_local() | L | local |
| without_local() | E | enclosing |
| module level | G | global |
| len (no definition) | B | True |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import builtins
x = "global"
def outer():
    x = "enclosing"
    def with_local():
        x = "local"
        return x
    def without_local():
        return x
    return with_local, without_local
with_local, without_local = outer()
print(f"with_local() ; L ; {with_local()}")
print(f"without_local() ; E ; {without_local()}")
print(f"module level ; G ; {x}")
print(f"len (no definition) ; B ; {len is builtins.len}")
```

**Output:**

```text
with_local() ; L ; local
without_local() ; E ; enclosing
module level ; G ; global
len (no definition) ; B ; True
```

**Dry run 2: a mutable default argument across calls**

The default list is created once, when `def` runs, and then shared by every call that does not pass its own list.

| call | returned | shared default afterwards |
|---|---|---|
| add(1) | [1] | [1] |
| add(2) | [1, 2] | [1, 2] |
| add(3, []) | [3] | [1, 2] |
| add(4) | [1, 2, 4] | [1, 2, 4] |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
def add(item, bucket=[]):
    bucket.append(item)
    return bucket
for call in ("add(1)", "add(2)", "add(3, [])", "add(4)"):
    result = eval(call)
    print(f"{call} ; {result} ; {add.__defaults__[0]}")
```

**Output:**

```text
add(1) ; [1] ; [1]
add(2) ; [1, 2] ; [1, 2]
add(3, []) ; [3] ; [1, 2]
add(4) ; [1, 2, 4] ; [1, 2, 4]
```

**Dry run 3: fib(5) with and without a cache**

Without a cache the same subproblems are solved again and again; with `lru_cache` each n is computed once.

| n | fib(n) | calls without cache | calls with cache |
|---|---|---|---|
| 5 | 5 | 15 | 6 |
| 10 | 55 | 177 | 11 |
| 20 | 6765 | 21891 | 21 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import functools
calls = {"plain": 0, "cached": 0}
def fib(n):
    calls["plain"] += 1
    return n if n < 2 else fib(n - 1) + fib(n - 2)
@functools.lru_cache(maxsize=None)
def fibc(n):
    calls["cached"] += 1
    return n if n < 2 else fibc(n - 1) + fibc(n - 2)
for n in (5, 10, 20):
    calls = {"plain": 0, "cached": 0}; fibc.cache_clear()
    print(f"{n} ; {fib(n)} ; {calls['plain']} ; {fibc(n) and calls['cached']}")
```

**Output:**

```text
5 ; 5 ; 15 ; 6
10 ; 55 ; 177 ; 11
20 ; 6765 ; 21891 ; 21
```

```java
Map<Integer, Long> memo = new HashMap<>(); // a hand-made memo table
Function<Integer, Long>[] fib = new Function[1]; // recursion through an array slot
fib[0] = n -> n < 2 ? n : memo.computeIfAbsent(n, k -> fib[0].apply(k - 1) + fib[0].apply(k - 2)); // careful: computeIfAbsent must not modify the map recursively for large n
System.out.println(fib[0].apply(10)); // 55
```

## 19. More corners of functions
> **In one line:** eight details that interviewers like to ask about.
>
> **Picture:** the hidden levers under a desk.

**Positional-only and keyword-only parameters**

`/` ends positional-only parameters and `*` starts keyword-only ones; built-ins such as `len(obj, /)` use them.

```python
def connect(host, port=5432, /, *, timeout=5):
    return f"{host}:{port} timeout={timeout}"
print(connect("db", timeout=1))
try:
    connect(host="db")
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
db:5432 timeout=1
TypeError: connect() got some positional-only arguments passed as keyword arguments: 'host'
```

**Functions are objects with attributes**

You can read their name, defaults and annotations, and even attach data.

```python
def greet(name: str, punct: str = "!") -> str:
    return "Hi " + name + punct
greet.calls = 0
print(greet.__name__, greet.__defaults__, greet.__annotations__, greet.calls)
```

**Output:**

```text
greet ('!',) {'name': <class 'str'>, 'punct': <class 'str'>, 'return': <class 'str'>} 0
```

**A function without return returns None**

There is no `void`; forgetting `return` is a common bug in helpers.

```python
def double(xs):
    [x * 2 for x in xs]
print(double([1, 2]))
```

**Output:**

```text
None
```

**global is needed to rebind a module variable**

Reading works without it; assigning creates a local unless you declare `global`.

```python
count = 0
def bump():
    global count
    count += 1
bump(); bump()
print(count)
```

**Output:**

```text
2
```

**Late binding in a loop of lambdas, and the default-argument fix**

Closures capture variables, not values.

```python
late = [lambda: i for i in range(3)]
fixed = [lambda i=i: i for i in range(3)]
print([f() for f in late], [f() for f in fixed])
```

**Output:**

```text
[2, 2, 2] [0, 1, 2]
```

**sorted with key and a tuple for tie-breaks**

Return a tuple from the key function: Python compares tuples left to right, like `Comparator.comparing(...).thenComparing(...)`.

```python
words = ["bb", "a", "ccc", "aa", "b"]
print(sorted(words, key=lambda w: (len(w), w)), sorted(words, key=lambda w: (-len(w), w)))
```

**Output:**

```text
['a', 'b', 'aa', 'bb', 'ccc'] ['ccc', 'aa', 'bb', 'a', 'b']
```

**Recursion limit is about 1000 by default**

Deep recursion raises RecursionError; prefer loops for deep structures.

```python
import sys
def depth(n):
    return 0 if n == 0 else 1 + depth(n - 1)
print(sys.getrecursionlimit() >= 1000, depth(900))
try:
    depth(10 ** 5)
except RecursionError:
    print("RecursionError")
```

**Output:**

```text
True 900
RecursionError
```

**functools.partial fixes some arguments**

Like a Java lambda that calls a method with some arguments filled in.

```python
from functools import partial
power = lambda base, exp: base ** exp
square = partial(power, exp=2)
print(square(7), square.keywords)
```

**Output:**

```text
49 {'exp': 2}
```

**Java equivalent of partial application:**

```java
BiFunction<Integer, Integer, Integer> power = (b, e) -> (int) Math.pow(b, e); // two arguments
Function<Integer, Integer> square = b -> power.apply(b, 2); // fix the exponent
System.out.println(square.apply(7)); // 49
```

## 20. Java habits that bite with functions
> **In one line:** the same ideas, different edges.
>
> **Picture:** a new car with the indicator stalk on the other side.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| overloading methods | the last def wins | defaults, keyword arguments or *args |
| new ArrayList<>() as a default | bucket=[] is shared | bucket=None, then create inside |
| captured variable is a fresh copy | closures read the variable later | bind with i=i in the lambda |
| multi-line lambdas | a lambda holds one expression | write a def |
| counter++ inside a lambda | cannot assign in a lambda | nonlocal in a nested def |
| streams everywhere | comprehensions are clearer | [f(x) for x in xs if p(x)] |
| deep recursion is fine | RecursionError near 1000 | explicit stack |
| return type checked | hints are not enforced | run mypy (Day 8) |
| Collectors.toMap throws on duplicate keys | dict comprehension overwrites silently | check duplicates yourself if they matter |
| reusing a Stream throws | a used generator silently gives nothing | rebuild it or use a list |
| method references String::length | pass len or str.lower directly | key=len |
| Optional for missing results | functions return None | check with is None |

## 21. Scenarios: which function feature?
> **In one line:** twenty everyday situations.
>
> **Picture:** picking the right kitchen tool for each job.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | An API call needs 6 optional settings | keyword arguments with defaults | a builder |
| 2 | A logging helper takes any number of values | def log(*parts, sep=" ") | String... parts |
| 3 | Forward all arguments to another function | def wrapper(*args, **kwargs): return f(*args, **kwargs) | not possible generically; write each overload |
| 4 | Pick an operation by name from user input | dict of functions | Map<String, Function> |
| 5 | Expensive pure recursive function | @lru_cache | HashMap memo |
| 6 | Square every even number | list comprehension with if | filter then map |
| 7 | Flatten a list of lists | [x for row in grid for x in row] | flatMap |
| 8 | Build a lookup from id to object | {o.id: o for o in objs} | Collectors.toMap |
| 9 | Sum a million squares without memory | sum(x * x for x in range(n)) | IntStream.range().map().sum() |
| 10 | Callbacks made in a loop all print the last value | bind with a default argument | effectively final copy |
| 11 | A function must take only keyword arguments for clarity | put * before them | a parameter object |
| 12 | DFS over 100,000 nodes | iterative with a list as a stack | recursion or an ArrayDeque |
| 13 | A helper keeps returning a list that grows between calls | use None as the default and create the list inside | Java never shares default values |
| 14 | A recursive function is called with the same inputs many times | functools.lru_cache or cache | a HashMap memo by hand |
| 15 | lru_cache raises TypeError: unhashable type list | pass a tuple instead of a list | any object works as a HashMap key |
| 16 | A function must accept options that callers name explicitly | keyword-only parameters after * | a builder object |
| 17 | Callbacks created in a loop all see the last value | bind the value with a default argument or functools.partial | effectively final copies |
| 18 | A module-level counter does not change inside a function | declare global, or better, return the new value | static fields |
| 19 | A tree walk hits RecursionError on deep input | use an explicit stack | increasing -Xss |
| 20 | Sort by length, then alphabetically | key=lambda w: (len(w), w) | Comparator.comparingInt(...).thenComparing(...) |

## 22. Interview questions on today
> **In one line:** checks on the traps interviewers love.
>
> **Picture:** a pop quiz after a cooking class.

**Q1. Why is a mutable default argument dangerous?**

<details><summary>Answer</summary>

Defaults are evaluated once when def runs, so every call shares the same list or dict. Use None and create the object inside.

</details>

**Q2. What are *args and **kwargs?**

<details><summary>Answer</summary>

*args collects extra positional arguments into a tuple; **kwargs collects extra keyword arguments into a dict. In a call, * and ** spread them back out.

</details>

**Q3. Why do lambdas made in a loop all return the same value?**

<details><summary>Answer</summary>

Closures look up the loop variable when called, after the loop ended. Bind the value with a default argument or a factory function.

</details>

**Q4. List comprehension or map and filter?**

<details><summary>Answer</summary>

Comprehensions are the idiomatic choice and usually clearer; map is fine with an existing function such as map(int, parts).

</details>

**Q5. What does nonlocal do?**

<details><summary>Answer</summary>

It lets a nested function assign to a variable of the enclosing function instead of creating a new local.

</details>

**Q6. How do you memoize in Python?**

<details><summary>Answer</summary>

functools.lru_cache or functools.cache on a function with hashable arguments.

</details>

**Q7. What is the recursion limit?**

<details><summary>Answer</summary>

About 1000 frames by default in CPython (sys.getrecursionlimit); deep recursion should be turned into a loop.

</details>

**Q8. Does Python support overloading?**

<details><summary>Answer</summary>

Not by signature; the last definition wins. functools.singledispatch dispatches on the first argument type if you need it.

</details>

## 23. What to practise next
> **In one line:** solve the Day 3 set, then move to classes.
>
> **Picture:** warm up the new muscles before adding weight.

Practice set: [Day 3 practice problems](day-03-practice-problems.md). Previous: [Day 2](day-02-collections.md). Next: [Day 4: OOP](day-04-oop-dataclasses-dunders.md). Track index: [INDEX](INDEX.md).
