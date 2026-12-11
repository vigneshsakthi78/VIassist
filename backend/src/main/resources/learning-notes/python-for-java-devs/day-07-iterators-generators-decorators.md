# Python Day 7: Iterators, Generators and Decorators

**Goal:** understand how a for loop really works (the iterator protocol), write lazy sequences with `yield` in a few lines instead of a Java `Iterator` class, build stream-like pipelines with generators and `itertools`, and write decorators, Python's lightweight answer to the cross-cutting concerns that Java handles with annotations and Spring AOP.

**Facts used today (from official docs, read without saving):**
- **Python docs, Iterator types and the glossary:** an iterable has `__iter__` returning an iterator; an iterator has `__next__` and raises `StopIteration` when done; an iterator's `__iter__` returns itself, so it can be used only once.
- **Python reference, yield expressions:** a function containing `yield` is a generator function; calling it returns a generator without running the body; `yield from` delegates to another iterable; `send()` resumes the generator with a value.
- **Python docs, itertools:** `groupby` groups consecutive equal keys only, so sort first when you want one group per key; `islice` slices any iterator lazily; `pairwise` (3.10+) and `batched` (3.12+) give adjacent pairs and fixed-size tuples.
- **Python glossary, decorator, and functools.wraps:** `@d` above a def means `f = d(f)`; `wraps` copies the name, docstring and other metadata of the wrapped function to the wrapper.

**How this note was verified:** every Python block was run with python3 and its real output is shown. Timings are never printed (they change every run); call counts and sizes are printed instead. Every Java equivalent was compiled with JDK 21.

**Read this with:** [Java Day 17](../java-dsa/day-17-stacks-and-queues.md) (stacks and queues, for the traversal examples).

## 1. What a for loop really does
> **In one line:** for calls iter() once to get an iterator, then next() until StopIteration.
>
> **Picture:** a ticket dispenser: you ask for the next ticket until the machine says "no more".

Java for-each calls `iterator()` then `hasNext()` and `next()`. Python has no `hasNext`: `next()` either returns an item or raises `StopIteration`, which the for loop catches for you. `next(it, default)` returns the default instead of raising.

**Python:**

```python
nums = [10, 20]
it = iter(nums)
print(next(it), next(it))
try:
    next(it)
except StopIteration:
    print("StopIteration: the loop ends here")
print(next(iter([]), "empty"))
it = iter(nums)
while True:            # what for x in nums does underneath
    try:
        x = next(it)
    except StopIteration:
        break
    print("got", x)
```

**Output:**

```text
10 20
StopIteration: the loop ends here
empty
got 10
got 20
```

**Java equivalent:**

```java
List<Integer> nums = List.of(10, 20); // an Iterable
Iterator<Integer> it = nums.iterator(); // like iter(nums)
while (it.hasNext()) System.out.println("got " + it.next()); // what for-each does underneath
try { it.next(); } catch (NoSuchElementException e) { System.out.println("NoSuchElementException"); } // like StopIteration
```

## 2. A custom iterator class
> **In one line:** __iter__ returns the iterator and __next__ returns the next item or raises StopIteration.
>
> **Picture:** a countdown clock that remembers where it is between ticks.

This is the long way, the same shape as a Java class implementing `Iterator<T>`. Section 4 shows the short way with `yield`.

**Python:**

```python
class Countdown:
    def __init__(self, start):
        self.n = start
    def __iter__(self):
        return self
    def __next__(self):
        if self.n <= 0:
            raise StopIteration
        self.n -= 1
        return self.n + 1
print(list(Countdown(3)))
c = Countdown(2)
print(list(c), list(c))      # an iterator is used up after one pass
```

**Output:**

```text
[3, 2, 1]
[2, 1] []
```

**Java equivalent:**

```java
static class Countdown implements Iterator<Integer> { // the Java version
    int n; Countdown(int start) { n = start; } // state
    public boolean hasNext() { return n > 0; } // Java asks first
    public Integer next() { if (n <= 0) throw new NoSuchElementException(); return n--; } // then takes
} // end Countdown
```

## 3. Iterable versus iterator: the one-pass trap
> **In one line:** a list is iterable many times; an iterator (or generator) is consumed after one pass.
>
> **Picture:** a book (read it again any time) versus a radio broadcast (miss it and it is gone).

Functions that loop over their input twice break silently when given a generator: the second loop sees nothing. Convert with `list(...)` if you need two passes, or make your class return a fresh iterator from `__iter__`.

**Python:**

```python
def stats(xs):
    total = sum(xs)
    count = sum(1 for _ in xs)     # a second pass
    return total, count
print(stats([1, 2, 3]))
print(stats(x for x in [1, 2, 3]))      # second pass sees nothing
class Range3:
    def __iter__(self):
        return iter([0, 1, 2])         # a fresh iterator each time
r = Range3()
print(list(r), list(r))
```

**Output:**

```text
(6, 3)
(6, 0)
[0, 1, 2] [0, 1, 2]
```

**Java equivalent:**

```java
Stream<Integer> s = Stream.of(1, 2, 3); // streams are single-use too
System.out.println(s.mapToInt(Integer::intValue).sum()); // 6
try { s.count(); } catch (IllegalStateException e) { System.out.println("IllegalStateException"); } // Java fails loudly; Python silently gives nothing
```

## 4. Generators: yield makes an iterator for you
> **In one line:** a function with yield returns a generator; each next() runs the body until the next yield and pauses there.
>
> **Picture:** a bookmark in a recipe: you stop after each step and pick up exactly where you left off.

Calling a generator function runs nothing yet. Local variables survive between yields. When the function returns, the generator raises `StopIteration`. Five lines of Python replace a whole Java `Iterator` class with its `hasNext` bookkeeping.

**Python:**

```python
def countdown(n):
    print("starting")
    while n > 0:
        yield n
        n -= 1
    print("finished")
g = countdown(2)
print(type(g).__name__)
print(next(g))
print(next(g))
print(next(g, "done"))
```

**Output:**

```text
generator
starting
2
1
finished
done
```

**Java equivalent:**

```java
static Iterator<Integer> countdown(int start) { // Java has no yield for iterators
    return new Iterator<>() { // an anonymous class keeps the state
        int n = start; // survives between calls
        public boolean hasNext() { return n > 0; } // check
        public Integer next() { return n--; } // produce
    }; // end anonymous class
} // end countdown
```

## 5. Lazy pipelines: generators as streams
> **In one line:** chaining generators processes one item at a time through every stage, so memory stays flat even for huge or endless inputs.
>
> **Picture:** an assembly line: each worker hands one part to the next, nobody stacks up a warehouse of half-made parts.

This is exactly how Java streams work: lazy, element by element. `itertools.count()` is an endless source; `islice` takes the first n. The print statements show the interleaving: each item flows through all stages before the next one starts.

**Python:**

```python
from itertools import count, islice
def numbers():
    for n in count(1):
        print("  produce", n)
        yield n
def evens(xs):
    return (x for x in xs if x % 2 == 0)
def squares(xs):
    for x in xs:
        yield x * x
print(list(islice(squares(evens(numbers())), 2)))
```

**Output:**

```text
  produce 1
  produce 2
  produce 3
  produce 4
[4, 16]
```

**Java equivalent:**

```java
System.out.println(Stream.iterate(1, n -> n + 1) // endless source, like count(1)
    .peek(n -> System.out.println("  produce " + n)) // shows the laziness
    .filter(n -> n % 2 == 0).map(n -> n * n) // evens, then squares
    .limit(2).toList()); // like islice(..., 2): [4, 16]
```

## 6. yield from and recursive generators
> **In one line:** yield from hands over to another iterable, which makes recursive traversals short.
>
> **Picture:** a relay runner passing the baton to a teammate and waiting until the teammate finishes.

A tree walk in a Java iterator needs an explicit stack. A recursive generator yields its own value, then `yield from` each child walk. For very deep trees, remember the recursion limit (Day 3) and switch to an explicit stack.

**Python:**

```python
tree = ("root", [("a", [("a1", []), ("a2", [])]), ("b", [])])
def preorder(node):
    value, children = node
    yield value
    for child in children:
        yield from preorder(child)
print(list(preorder(tree)))
def flatten(items):
    for x in items:
        if isinstance(x, list):
            yield from flatten(x)
        else:
            yield x
print(list(flatten([1, [2, [3, 4]], 5])))
```

**Output:**

```text
['root', 'a', 'a1', 'a2', 'b']
[1, 2, 3, 4, 5]
```

**Java equivalent:**

```java
record Node(String value, List<Node> children) {} // a tree node
static List<String> preorder(Node root) { // explicit stack instead of yield from
    List<String> out = new ArrayList<>(); Deque<Node> st = new ArrayDeque<>(List.of(root)); // start
    while (!st.isEmpty()) { Node n = st.pop(); out.add(n.value()); // visit
        for (int i = n.children().size() - 1; i >= 0; i--) st.push(n.children().get(i)); } // children in order
    return out; // preorder
} // end preorder
```

## 7. send, return values and generator state
> **In one line:** send() pushes a value into a paused generator, and a return value travels inside StopIteration.
>
> **Picture:** a walkie-talkie: the generator talks with yield and listens with send.

This two-way form was the basis of early coroutines; today `async`/`await` (Day 9) covers that use. It is still handy for running averages and simple state machines. Prime the generator with `next(g)` before the first `send`.

**Python:**

```python
def running_avg():
    total = count = 0
    avg = None
    while True:
        x = yield avg
        if x is None:
            return count
        total += x; count += 1
        avg = total / count
g = running_avg()
next(g)
print(g.send(10), g.send(20), g.send(60))
try:
    g.send(None)
except StopIteration as e:
    print("returned", e.value)
```

**Output:**

```text
10.0 15.0 30.0
returned 3
```

**Java equivalent:**

```java
static class RunningAvg { // a plain object holds the state in Java
    double total; int count; // state between calls
    double add(double x) { total += x; count++; return total / count; } // like send
} // end RunningAvg
```

## 8. itertools: the standard toolbox for iterators
> **In one line:** itertools gives fast, lazy building blocks: chain, islice, groupby, product, permutations, combinations, accumulate, pairwise and batched.
>
> **Picture:** a set of LEGO connectors for any sequence.

Most of these exist in Java only as hand-written loops or third-party libraries (Guava). `groupby` only groups **consecutive** equal keys, so sort first when you want one group per key; this is the classic trap.

**Python:**

```python
from itertools import chain, groupby, product, permutations, combinations, accumulate, pairwise, batched, zip_longest, takewhile
print(list(chain([1, 2], (3,), "ab")))
print([(k, len(list(g))) for k, g in groupby("aabccca")])
print([(k, len(list(g))) for k, g in groupby(sorted("aabccca"))])
print(list(product("ab", [0, 1])))
print(len(list(permutations(range(4)))), list(combinations("abc", 2)))
print(list(accumulate([1, 2, 3, 4])), list(pairwise([1, 4, 9])))
print(list(batched(range(7), 3)))
print(list(zip_longest("ab", [1, 2, 3], fillvalue="-")))
print(list(takewhile(lambda x: x < 3, [1, 2, 5, 1])))
```

**Output:**

```text
[1, 2, 3, 'a', 'b']
[('a', 2), ('b', 1), ('c', 3), ('a', 1)]
[('a', 3), ('b', 1), ('c', 3)]
[('a', 0), ('a', 1), ('b', 0), ('b', 1)]
24 [('a', 'b'), ('a', 'c'), ('b', 'c')]
[1, 3, 6, 10] [(1, 4), (4, 9)]
[(0, 1, 2), (3, 4, 5), (6,)]
[('a', 1), ('b', 2), ('-', 3)]
[1, 2]
```

**Java equivalent:**

```java
List<Integer> a = List.of(1, 2), b = List.of(3); // two lists
System.out.println(Stream.concat(a.stream(), b.stream()).toList()); // chain
System.out.println(IntStream.range(0, 7).boxed().collect(Collectors.groupingBy(i -> i / 3)).values()); // batched by hand
System.out.println(Stream.of(1, 2, 5, 1).takeWhile(x -> x < 3).toList()); // takewhile exists in Java 9+
```

## 9. Decorators: functions that wrap functions
> **In one line:** @decorator above a def replaces the function with decorator(function), usually a wrapper that adds behaviour before and after.
>
> **Picture:** gift wrapping: the present is unchanged, but there is a layer around it that does something when opened.

`@log` on `def add` is exactly `add = log(add)`. Java gets similar effects with annotations processed by frameworks (Spring AOP proxies for `@Transactional`, `@Cacheable`), or by hand-written wrapper classes. Python needs no framework: a decorator is just a function.

**Python:**

```python
def log(func):
    def wrapper(*args, **kwargs):
        print(f"calling {func.__name__}{args}")
        result = func(*args, **kwargs)
        print(f"{func.__name__} returned {result}")
        return result
    return wrapper
@log
def add(a, b):
    return a + b
add(2, 3)
def mul(a, b): return a * b
mul = log(mul)          # the same thing without the @ syntax
mul(4, 5)
```

**Output:**

```text
calling add(2, 3)
add returned 5
calling mul(4, 5)
mul returned 20
```

**Java equivalent:**

```java
static <A, B, R> BiFunction<A, B, R> log(String name, BiFunction<A, B, R> f) { // a wrapper by hand
    return (a, b) -> { // the wrapper
        System.out.println("calling " + name + "(" + a + ", " + b + ")"); // before
        R r = f.apply(a, b); System.out.println(name + " returned " + r); return r; // call and after
    }; // end wrapper
} // end log
```

## 10. functools.wraps: keep the original name and docstring
> **In one line:** without wraps, every decorated function is called "wrapper"; @wraps(func) copies the metadata across.
>
> **Picture:** a name badge moved from the person to the coat they are wearing.

Debuggers, logs, `help()` and frameworks such as FastAPI and pytest read `__name__`, `__doc__` and the signature, so always use `@functools.wraps` in your decorators.

**Python:**

```python
import functools
def plain(func):
    def wrapper(*a, **k):
        return func(*a, **k)
    return wrapper
def proper(func):
    @functools.wraps(func)
    def wrapper(*a, **k):
        return func(*a, **k)
    return wrapper
@plain
def f():
    """Docs for f."""
@proper
def g():
    """Docs for g."""
print(f.__name__, f.__doc__)
print(g.__name__, g.__doc__, g.__wrapped__.__name__)
```

**Output:**

```text
wrapper None
g Docs for g. g
```

**Java equivalent:**

```java
// Java proxies keep the method name because they wrap at the method level, not by replacing a variable. // the difference
static String describe(java.lang.reflect.Method m) { return m.getName(); } // reflection still sees the original name
```

## 11. Decorators with arguments
> **In one line:** a decorator that takes settings is a function that returns a decorator, which then returns the wrapper: three levels.
>
> **Picture:** a sign-maker who first asks what text you want, then makes the sign, then hangs it.

`@retry(times=3)` calls `retry(times=3)` first, which returns the real decorator. Java annotations carry settings the same way (`@Retryable(maxAttempts = 3)`), but need a framework to act on them.

**Python:**

```python
import functools
def retry(times, exceptions=(Exception,)):
    def decorator(func):
        @functools.wraps(func)
        def wrapper(*args, **kwargs):
            for attempt in range(1, times + 1):
                try:
                    return func(*args, **kwargs)
                except exceptions as e:
                    print(f"attempt {attempt} failed: {e}")
            raise RuntimeError(f"{func.__name__} failed {times} times")
        return wrapper
    return decorator
calls = {"n": 0}
@retry(times=3, exceptions=(ConnectionError,))
def flaky():
    calls["n"] += 1
    if calls["n"] < 3:
        raise ConnectionError("timeout")
    return "ok"
print(flaky(), calls["n"])
```

**Output:**

```text
attempt 1 failed: timeout
attempt 2 failed: timeout
ok 3
```

**Java equivalent:**

```java
static <T> T retry(int times, Supplier<T> call) { // a helper method instead of an annotation
    for (int attempt = 1; attempt <= times; attempt++) { // each attempt
        try { return call.get(); } // success
        catch (RuntimeException e) { System.out.println("attempt " + attempt + " failed: " + e.getMessage()); } // log and retry
    } // end loop
    throw new IllegalStateException("failed " + times + " times"); // give up
} // end retry
```

## 12. Practical decorators: counting, caching and access checks
> **In one line:** the common real-world decorators add metrics, memoization, validation or permission checks without touching the function body.
>
> **Picture:** airport security lanes that every passenger passes through, whatever their destination.

Decorators can keep state on the wrapper (`wrapper.calls`). Order matters when stacking: the decorator nearest the def wraps first, and the top one runs first on each call.

**Python:**

```python
import functools
def count_calls(func):
    @functools.wraps(func)
    def wrapper(*a, **k):
        wrapper.calls += 1
        return func(*a, **k)
    wrapper.calls = 0
    return wrapper
def require_role(role):
    def deco(func):
        @functools.wraps(func)
        def wrapper(user, *a, **k):
            if role not in user["roles"]:
                raise PermissionError(f"{user['name']} needs {role}")
            return func(user, *a, **k)
        return wrapper
    return deco
@count_calls
def fib(n):
    return n if n < 2 else fib(n - 1) + fib(n - 2)
print(fib(15), fib.calls)
@require_role("admin")
def delete_all(user):
    return "deleted"
print(delete_all({"name": "anu", "roles": ["admin"]}))
try:
    delete_all({"name": "bala", "roles": []})
except PermissionError as e:
    print("PermissionError:", e)
```

**Output:**

```text
610 1973
deleted
PermissionError: bala needs admin
```

**Java equivalent:**

```java
static int calls = 0; // a static counter
static int fib(int n) { calls++; return n < 2 ? n : fib(n - 1) + fib(n - 2); } // counting inside the method itself
static String deleteAll(Set<String> roles) { // the check written inline
    if (!roles.contains("admin")) throw new SecurityException("needs admin"); // Spring Security would use @PreAuthorize
    return "deleted"; // the real work
} // end deleteAll
```

## 13. Stacking decorators and decorating classes
> **In one line:** stacked decorators apply bottom-up; a class decorator receives the class and can add to it.
>
> **Picture:** putting on a shirt, then a jumper, then a coat; you take them off in reverse.

`@a @b def f` means `f = a(b(f))`. `@dataclass` is a class decorator; you can write your own, for example to register classes in a plugin table (Java would use classpath scanning or a ServiceLoader).

**Python:**

```python
def tag(name):
    def deco(func):
        def wrapper():
            return f"<{name}>{func()}</{name}>"
        return wrapper
    return deco
@tag("b")
@tag("i")
def hello():
    return "hi"
print(hello())
REGISTRY = {}
def register(cls):
    REGISTRY[cls.__name__.lower()] = cls
    return cls
@register
class CsvExporter: pass
@register
class JsonExporter: pass
print(sorted(REGISTRY))
```

**Output:**

```text
<b><i>hi</i></b>
['csvexporter', 'jsonexporter']
```

**Java equivalent:**

```java
interface Exporter {} // plugins implement this
static final Map<String, Supplier<Exporter>> REGISTRY = new TreeMap<>(); // a manual registry
static { REGISTRY.put("csvexporter", () -> new Exporter() {}); REGISTRY.put("jsonexporter", () -> new Exporter() {}); } // Java registers explicitly or via ServiceLoader
```

## 14. Memory: list versus generator
> **In one line:** a list holds every item at once; a generator holds only its current state, so its size does not grow with the data.
>
> **Picture:** a printed phone book versus a phone operator who looks up one number at a time.

Use generators for big files, database cursors and long pipelines. Use a list when you need indexing, `len`, or several passes.

**Python:**

```python
import sys
big_list = [x for x in range(100_000)]
big_gen = (x for x in range(100_000))
print(sys.getsizeof(big_list) > 100_000, sys.getsizeof(big_gen) < 500)
print(sum(big_gen) == sum(big_list))
```

**Output:**

```text
True True
True
```

**Java equivalent:**

```java
IntStream lazy = IntStream.range(0, 100_000); // nothing materialised yet
System.out.println(lazy.asLongStream().sum()); // 4999950000
```

## 15. Inside CPython: what a for loop compiles to
> **In one line:** for x in xs becomes: get an iterator with iter(xs), then call next() until it raises StopIteration; the bytecode has GET_ITER and FOR_ITER for exactly these two steps.
>
> **Picture:** a ticket machine: take a number once, then keep pressing "next" until it says "no more".

Java's enhanced `for` compiles to `iterator()`, `hasNext()` and `next()`; Python folds `hasNext` into `next` raising `StopIteration`. The block shows the opcodes the compiler produces and a hand-written loop that behaves the same, including on a custom iterator.

**Python:**

```python
import dis
def loop(xs):
    total = 0
    for x in xs:
        total += x
    return total
ops = [i.opname for i in dis.get_instructions(loop)]
print([op for op in ops if op in ("GET_ITER", "FOR_ITER", "END_FOR")])
def manual_loop(xs):
    total = 0
    it = iter(xs)
    while True:
        try:
            x = next(it)
        except StopIteration:
            break
        total += x
    return total
class Countdown:
    def __init__(self, n): self.n = n
    def __iter__(self): return self
    def __next__(self):
        if self.n == 0:
            raise StopIteration
        self.n -= 1
        return self.n + 1
print(loop([1, 2, 3]), manual_loop([1, 2, 3]), loop(Countdown(4)), manual_loop(Countdown(4)))
```

**Output:**

```text
['GET_ITER', 'FOR_ITER', 'END_FOR']
6 6 10 10
```

**Java equivalent:**

```java
Iterator<Integer> it = List.of(1, 2, 3).iterator(); // what the enhanced for does
int total = 0; // accumulator
while (it.hasNext()) total += it.next(); // hasNext plus next instead of StopIteration
System.out.println(total); // 6
```

## 16. Inside CPython: a generator is a paused frame
> **In one line:** calling a generator function runs nothing; it returns an object holding a frame (local variables plus the position); each next() resumes the frame until the next yield, so a generator is a state machine the compiler writes for you.
>
> **Picture:** a bookmark in a book: you can stop reading at any page and pick up exactly there.

The block writes the state machine by hand (what the compiler effectively does), compares it with the real generator, and shows the four states reported by `inspect.getgeneratorstate`. Each `next()` is O(1) plus the work up to the next `yield`; memory is one frame, whatever the length of the sequence. Java has no built-in generators; you write an `Iterator` class with explicit state, exactly like `ManualGen`.

**Python:**

```python
import inspect
def evens_upto(n):
    i = 0
    while i <= n:
        yield i
        i += 2
class ManualGen:
    def __init__(self, n): self.n, self.i, self.state = n, 0, "start"
    def __iter__(self): return self
    def __next__(self):
        if self.state == "start":
            self.state = "loop"
        else:
            self.i += 2
        if self.i <= self.n:
            return self.i
        self.state = "done"
        raise StopIteration
print(list(evens_upto(7)), list(ManualGen(7)))
g = evens_upto(2)
states = [inspect.getgeneratorstate(g)]
next(g); states.append(inspect.getgeneratorstate(g)); states.append(g.gi_frame.f_locals["i"])
list(g); states.append(inspect.getgeneratorstate(g))
print(states)
```

**Output:**

```text
[0, 2, 4, 6] [0, 2, 4, 6]
['GEN_CREATED', 'GEN_SUSPENDED', 0, 'GEN_CLOSED']
```

**Java equivalent:**

```java
class Evens implements Iterator<Integer> { // the state machine Java makes you write
    private final int n; private int i = 0; Evens(int n) { this.n = n; } // state lives in fields
    public boolean hasNext() { return i <= n; } // more values?
    public Integer next() { int v = i; i += 2; return v; } // resume, produce, pause
}
```

## 17. Dry runs: a lazy pipeline, stacked decorators and send()
> **In one line:** three traces that show the order in which things really happen.
>
> **Picture:** a slow-motion replay of a relay handover.

**Dry run 1: items flow one at a time through a generator pipeline**

Each stage pulls one item from the stage before it; nothing is computed ahead. A Java `Stream` behaves the same way.

| stage | event |
|---|---|
| source | yields 1 |
| only_even | drops 1 |
| source | yields 2 |
| only_even | passes 2 |
| squared | yields 4 |
| caller | got 4 and stopped |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
log = []
def source():
    for x in [1, 2, 3, 4]:
        log.append(f"source ; yields {x}")
        yield x
def only_even(xs):
    for x in xs:
        if x % 2 == 0:
            log.append(f"only_even ; passes {x}")
            yield x
        else:
            log.append(f"only_even ; drops {x}")
def squared(xs):
    for x in xs:
        log.append(f"squared ; yields {x * x}")
        yield x * x
first = next(squared(only_even(source())))
log.append(f"caller ; got {first} and stopped")
print("\n".join(log))
```

**Output:**

```text
source ; yields 1
only_even ; drops 1
source ; yields 2
only_even ; passes 2
squared ; yields 4
caller ; got 4 and stopped
```

**Dry run 2: decorators apply bottom-up and run top-down**

`@a` above `@b` means `f = a(b(f))`: `b` wraps first, and at call time `a`'s wrapper runs first.

| phase | event |
|---|---|
| decorate | inner wraps work |
| decorate | outer wraps inner(work) |
| call | enter outer |
| call | enter inner |
| call | work runs |
| call | leave inner |
| call | leave outer |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
log = []
def tag(name):
    def deco(fn):
        log.append(f"decorate ; {name} wraps {fn.__name__}")
        def wrapper(*args):
            log.append(f"call ; enter {name}")
            result = fn(*args)
            log.append(f"call ; leave {name}")
            return result
        wrapper.__name__ = f"{name}({fn.__name__})"
        return wrapper
    return deco
@tag("outer")
@tag("inner")
def work():
    log.append("call ; work runs")
work()
print("\n".join(log))
```

**Output:**

```text
decorate ; inner wraps work
decorate ; outer wraps inner(work)
call ; enter outer
call ; enter inner
call ; work runs
call ; leave inner
call ; leave outer
```

**Dry run 3: send() passes a value into a paused generator**

The first `next()` runs up to the first `yield`; each `send(v)` resumes it with `v` as the value of that `yield` expression.

| call | value sent in | value yielded back |
|---|---|---|
| next(g) | - | None |
| g.send(10) | 10 | 10.0 |
| g.send(20) | 20 | 15.0 |
| g.send(60) | 60 | 30.0 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
def running_average():
    total, count, avg = 0, 0, None
    while True:
        value = yield avg
        total += value
        count += 1
        avg = total / count
g = running_average()
print(f"next(g) ; - ; {next(g)}")
for v in (10, 20, 60):
    print(f"g.send({v}) ; {v} ; {g.send(v)}")
```

**Output:**

```text
next(g) ; - ; None
g.send(10) ; 10 ; 10.0
g.send(20) ; 20 ; 15.0
g.send(60) ; 60 ; 30.0
```

```java
Stream.of(1, 2, 3, 4).peek(x -> System.out.println("source " + x)).filter(x -> x % 2 == 0).map(x -> x * x).findFirst(); // lazy, like the generator pipeline
System.out.println("done"); // source 1, source 2, done
```

## 18. More corners of iterators, generators and decorators
> **In one line:** eight behaviours that turn into bugs when forgotten.
>
> **Picture:** the safety notes printed on a power tool.

**A generator can be consumed only once**

The second pass sees nothing, silently.

```python
squares = (x * x for x in range(3))
print(sum(squares), sum(squares))
```

**Output:**

```text
5 0
```

**zip stops at the shortest input unless strict=True**

Silent truncation hides data bugs (3.10+ has `strict`).

```python
print(list(zip([1, 2, 3], "ab")))
try:
    list(zip([1, 2, 3], "ab", strict=True))
except ValueError as e:
    print("ValueError:", e)
```

**Output:**

```text
[(1, 'a'), (2, 'b')]
ValueError: zip() argument 2 is shorter than argument 1
```

**A generator's return value travels in StopIteration.value**

`yield from` returns it to the caller.

```python
def gen():
    yield 1
    return "summary"
def outer():
    result = yield from gen()
    yield result
print(list(outer()))
```

**Output:**

```text
[1, 'summary']
```

**iter(callable, sentinel) calls until a sentinel appears**

Handy for reading fixed-size chunks.

```python
import io
f = io.BytesIO(b"abcdefg")
print(list(iter(lambda: f.read(3), b"")))
```

**Output:**

```text
[b'abc', b'def', b'g']
```

**close() runs the generator's finally block**

Cleanup in generators works like try-with-resources when the consumer stops early.

```python
def lines():
    try:
        yield "a"; yield "b"
    finally:
        print("cleanup ran")
g = lines(); print(next(g)); g.close()
```

**Output:**

```text
a
cleanup ran
```

**Decorators run at import time**

The decorator body runs when `def` executes, not when the function is called; registries rely on this.

```python
REGISTRY = {}
def route(path):
    def deco(fn):
        REGISTRY[path] = fn.__name__
        return fn
    return deco
@route("/health")
def health(): return "ok"
print(REGISTRY)
```

**Output:**

```text
{'/health': 'health'}
```

**functools.wraps keeps the name, docstring and __wrapped__**

Without it, every decorated function is called `wrapper`.

```python
import functools
def plain(fn):
    def wrapper(*a): return fn(*a)
    return wrapper
def kept(fn):
    @functools.wraps(fn)
    def wrapper(*a): return fn(*a)
    return wrapper
@plain
def f(): "docs"
@kept
def g(): "docs"
print(f.__name__, g.__name__, g.__doc__, g.__wrapped__.__name__)
```

**Output:**

```text
wrapper g docs g
```

**The first iterable of a generator expression is evaluated immediately**

Later parts are evaluated lazily, so errors appear at different times.

```python
data = [1, 2]
gen = (x for x in data)
data = [9, 9]
print(list(gen))
try:
    g2 = (x for x in 5)
except TypeError as e:
    print("TypeError at creation:", e)
```

**Output:**

```text
[1, 2]
TypeError at creation: 'int' object is not iterable
```

**Java equivalent of the one-pass rule:**

```java
Stream<Integer> s = Stream.of(1, 2, 3); // a stream is also single use
System.out.println(s.mapToInt(x -> x * x).sum()); // 14
try { s.count(); } catch (IllegalStateException e) { System.out.println("already consumed"); } // Java throws instead of returning nothing
```

## 19. Java habits that bite with iterators and decorators
> **In one line:** the familiar instincts that go wrong here.
>
> **Picture:** a familiar road with one new roundabout.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| implement Iterator with hasNext | long and error-prone | write a generator with yield |
| reusing a stream throws | a used generator silently yields nothing | list() it if you need two passes |
| grouping with groupingBy | groupby only groups neighbours | sort by the same key first, or use a dict |
| annotations need a framework | decorators are plain functions | write the wrapper yourself |
| proxy keeps method names | a wrapper hides the name | functools.wraps |
| @Retryable(maxAttempts = 3) | decorator arguments need a factory level | def retry(times): def deco(f): ... |
| order of annotations rarely matters | decorator order matters | remember: bottom one wraps first |
| collect to a list by default | you lose laziness | keep generators until the end |
| a for loop with an index | manual counters | enumerate, zip, itertools |
| Guava for permutations and products | third-party in Java | itertools in the standard library |
| infinite loops need a break flag | endless generators are normal | islice or takewhile to stop |
| calling a method runs it | calling a generator function runs nothing yet | iterate or call next() |

## 20. Scenarios: what would you do?
> **In one line:** twenty situations.
>
> **Picture:** a toolbelt check before climbing the ladder.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | Process a 10 GB log line by line | generator pipeline over the open file | Files.lines stream |
| 2 | Read paged API results as one sequence | a generator that yields items and fetches the next page when needed | a custom Iterator or Spliterator |
| 3 | First 10 primes from an endless source | islice(primes(), 10) | Stream.iterate().filter().limit(10) |
| 4 | Count runs of equal letters | groupby on the string | a manual loop |
| 5 | Every pair of items | combinations(items, 2) | two nested loops |
| 6 | Send rows to a database 500 at a time | batched(rows, 500) | a manual counter or Guava partition |
| 7 | Retry a flaky network call | @retry(times=3) decorator | Spring Retry or a helper method |
| 8 | Measure how often a function is called | a counting decorator | Micrometer counter via AOP |
| 9 | Permission check on many handlers | @require_role decorator | @PreAuthorize |
| 10 | Register plugin classes automatically | class decorator adding to a registry | ServiceLoader or classpath scanning |
| 11 | Walk a nested folder tree | recursive generator with yield from (or Path.rglob) | Files.walk |
| 12 | Running average of a stream of numbers | a generator with send, or a small class | an accumulator object |
| 13 | A report shows zeros the second time it is computed | the generator was already consumed; make a list or recreate it | streams throw on reuse |
| 14 | Two lists of different length are zipped and data disappears | zip(..., strict=True) | manual index loops |
| 15 | A file handle stays open when a loop breaks early | use with inside the generator; close() runs finally | try-with-resources |
| 16 | A decorated function shows up as wrapper in logs | functools.wraps | proxies hide the target class |
| 17 | A route decorator registers nothing | the module was never imported | component scanning missed a package |
| 18 | Need a sliding window over a stream | collections.deque(maxlen=k) or itertools.pairwise for pairs | a ring buffer |
| 19 | Need the first 10 matches from a huge file | itertools.islice over a generator | Stream.limit |
| 20 | A coroutine-style accumulator is needed | a generator with send() | an object with a method |

## 21. Interview questions on today
> **In one line:** favourite Python interview topics.
>
> **Picture:** a quick drill at the whiteboard.

**Q1. What is the difference between an iterable and an iterator?**

<details><summary>Answer</summary>

An iterable returns a new iterator from __iter__ (a list); an iterator has __next__, returns itself from __iter__, and is used up after one pass.

</details>

**Q2. What does yield do?**

<details><summary>Answer</summary>

It makes the function a generator: calling it returns a generator object; each next() runs until the next yield, returns that value and pauses with local state intact.

</details>

**Q3. Generator expression versus list comprehension?**

<details><summary>Answer</summary>

A generator expression is lazy and uses constant memory but can be consumed once; a list comprehension builds the whole list immediately.

</details>

**Q4. Why does groupby give several groups for the same key?**

<details><summary>Answer</summary>

It groups only consecutive items with equal keys; sort by the same key first.

</details>

**Q5. What is a decorator?**

<details><summary>Answer</summary>

A callable that takes a function (or class) and returns a replacement, applied with @ syntax: @d def f is f = d(f).

</details>

**Q6. Why use functools.wraps?**

<details><summary>Answer</summary>

It copies __name__, __doc__, __wrapped__ and other metadata to the wrapper, so logs, help, and frameworks see the original function.

</details>

**Q7. How do you write a decorator with arguments?**

<details><summary>Answer</summary>

An outer function takes the arguments and returns the actual decorator, which returns the wrapper.

</details>

**Q8. In what order are stacked decorators applied?**

<details><summary>Answer</summary>

Bottom-up when defining (the one nearest the def wraps first); on each call the top wrapper runs first.

</details>

## 22. What to practise next
> **In one line:** solve the Day 7 set, then typing and testing.
>
> **Picture:** oil the conveyor belt before turning it on.

Practice set: [Day 7 practice problems](day-07-practice-problems.md). Previous: [Day 6](day-06-modules-venv-pip-pyproject.md). Next: [Day 8: typing and testing](day-08-typing-and-testing.md). Track index: [INDEX](INDEX.md).
