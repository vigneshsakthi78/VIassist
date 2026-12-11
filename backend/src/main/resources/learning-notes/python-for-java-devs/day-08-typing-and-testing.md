# Python Day 8: Type Hints and Testing (unittest runs here, pytest is shown)

**Goal:** add Java-like type information to Python with hints (generics, Optional, Protocol, TypedDict), understand that hints are checked by tools, not by the interpreter, and test your code the Python way: the standard-library `unittest` (JUnit's cousin, runnable here), `unittest.mock` (Mockito's cousin), `doctest`, and the hugely popular third-party `pytest` (shown, **not run**, because it is not installed and nothing is downloaded).

**Facts used today (from official docs, read without saving):**
- **Python docs, typing:** the runtime does not enforce annotations; they are for type checkers, IDEs and linters; `X | Y` unions work since 3.10; `Protocol` gives structural subtyping; since 3.12 generics can be written as `def first[T](xs: list[T]) -> T` and `class Box[T]:`, and `type Alias = ...` declares an alias.
- **Python docs, unittest:** test methods start with `test`; `setUp` and `tearDown` run around each test; `subTest` reports each parameter set separately; `assertRaises` works as a context manager.
- **Python docs, unittest.mock:** `Mock` records calls; `assert_called_once_with` checks them; `patch` replaces an object for the duration of a with block or a decorated test; `side_effect` can raise or return a sequence.
- **pytest documentation:** tests are plain functions using the plain `assert` statement, which pytest rewrites to show both sides on failure; fixtures are requested by naming them as parameters; `@pytest.mark.parametrize` runs a test once per parameter set; `pytest.raises` checks exceptions; `tmp_path` gives a temporary directory; shared fixtures live in `conftest.py`.

**How this note was verified:** every runnable Python block was run with python3 and its real output is shown. Test runs print counts, never timings, because timings change on every run. Blocks starting with `# not run` (pytest and mypy) were not executed. Every Java equivalent was compiled with JDK 21 (JUnit and Mockito code is shown as `// not run` text because those libraries are not on this box).

**Read this with:** [Backend Day 10](../backend/day-10-spring-mvc-flow.md) for testing in a Spring service.

## 1. Type hints: annotations that the interpreter ignores
> **In one line:** you write types after a colon and the return type after an arrow; Python stores them but never checks them at run time.
>
> **Picture:** speed-limit signs: they tell everyone the rule, but only a traffic camera (the type checker) enforces it.

In Java the compiler rejects `int x = "a"`. In Python `x: int = "a"` runs fine; a tool like mypy or pyright reports it before you run. Hints still pay off at once: IDE completion, documentation and catching bugs in CI.

**Python:**

```python
def area(width: float, height: float) -> float:
    return width * height
x: int = "not an int"           # runs: hints are not enforced
print(area(2, 3.5), x)
print(area.__annotations__)
print(area("ab", 2))           # also runs: str * int repeats the string
```

**Output:**

```text
7.0 not an int
{'width': <class 'float'>, 'height': <class 'float'>, 'return': <class 'float'>}
abab
```

**Java equivalent:**

```java
static double area(double width, double height) { return width * height; } // checked by the compiler
static void demo() { // a caller
    // int x = "not an int"; // does not compile: incompatible types
    System.out.println(area(2, 3.5)); // 7.0
} // end demo
```

## 2. Collections, Optional and unions
> **In one line:** list[int], dict[str, int], tuple[int, str], X | None and Optional[X] describe container contents and nullable values.
>
> **Picture:** labels on storage boxes saying what kind of thing goes inside.

Since 3.9 you write the built-in names directly: `list[int]`, not `typing.List[int]`. `str | None` (3.10+) is the same as `Optional[str]`, the Python way of saying "may be null". `tuple[int, ...]` means any length; `tuple[int, str]` means exactly two items.

**Python:**

```python
from typing import Optional
def find(users: dict[str, int], name: str) -> int | None:
    return users.get(name)
def first_word(text: Optional[str]) -> str:
    if text is None:
        return ""
    return text.split()[0]
pair: tuple[int, str] = (1, "a")
many: tuple[int, ...] = (1, 2, 3)
print(find({"anu": 25}, "anu"), find({}, "x"), first_word(None), first_word("hi there"))
print(pair, many)
```

**Output:**

```text
25 None  hi
(1, 'a') (1, 2, 3)
```

**Java equivalent:**

```java
static Optional<Integer> find(Map<String, Integer> users, String name) { return Optional.ofNullable(users.get(name)); } // Optional for "maybe"
static String firstWord(String text) { return text == null ? "" : text.split(" ")[0]; } // null check
record Pair(int a, String b) {} // a fixed two-item tuple
```

## 3. Abstract collection types: program to the interface
> **In one line:** accept Iterable, Sequence or Mapping from collections.abc and return concrete types, like accepting List and returning ArrayList in Java.
>
> **Picture:** a socket that accepts any plug of the right shape, not only one brand.

`Iterable[int]` accepts lists, tuples, sets and generators. `Sequence` adds indexing and `len`. `Mapping` is a read-only dict view. `Callable[[int], str]` is a function type, like `Function<Integer, String>`.

**Python:**

```python
from collections.abc import Iterable, Sequence, Mapping, Callable
def total(xs: Iterable[int]) -> int:
    return sum(xs)
def middle(xs: Sequence[str]) -> str:
    return xs[len(xs) // 2]
def apply(f: Callable[[int], str], x: int) -> str:
    return f(x)
def keys_upper(m: Mapping[str, int]) -> list[str]:
    return sorted(k.upper() for k in m)
print(total([1, 2]), total({3, 4}), total(x for x in range(4)))
print(middle(["a", "b", "c"]), middle("xyz"), apply(hex, 255), keys_upper({"b": 1, "a": 2}))
```

**Output:**

```text
3 7 6
b y 0xff ['A', 'B']
```

**Java equivalent:**

```java
static int total(Iterable<Integer> xs) { int s = 0; for (int x : xs) s += x; return s; } // any Iterable
static String middle(List<String> xs) { return xs.get(xs.size() / 2); } // indexable
static String apply(Function<Integer, String> f, int x) { return f.apply(x); } // a function type
```

## 4. Generics: TypeVar and the 3.12 syntax
> **In one line:** a type parameter links input and output types, like <T> in Java; Python 3.12 added square-bracket syntax for it.
>
> **Picture:** a parcel locker whose label says "whatever you put in, you get the same thing back".

Old style: `T = TypeVar("T")` then `def first(xs: list[T]) -> T`. New style (3.12+): `def first[T](xs: list[T]) -> T` and `class Box[T]:`. Bounds work like Java's `<T extends Comparable<T>>`. There is no type erasure problem at run time because nothing is checked at run time at all.

**Python:**

```python
from typing import TypeVar
T = TypeVar("T")
def first_old(xs: list[T]) -> T:
    return xs[0]
def first[U](xs: list[U]) -> U:
    return xs[0]
class Box[V]:
    def __init__(self, item: V) -> None:
        self.item = item
    def get(self) -> V:
        return self.item
def biggest[N: (int, float)](a: N, b: N) -> N:
    return a if a >= b else b
print(first_old([3, 4]), first(["x"]), Box(42).get(), biggest(2.5, 1.5))
print(first.__type_params__, Box.__type_params__)
```

**Output:**

```text
3 x 42 2.5
(U,) (V,)
```

**Java equivalent:**

```java
static <T> T first(List<T> xs) { return xs.get(0); } // a generic method
static class Box<V> { final V item; Box(V item) { this.item = item; } V get() { return item; } } // a generic class
static <N extends Comparable<N>> N biggest(N a, N b) { return a.compareTo(b) >= 0 ? a : b; } // a bounded type parameter
```

## 5. Protocol: interfaces without implements
> **In one line:** a Protocol lists required methods; any class that has them matches, with no declaration, which is structural typing.
>
> **Picture:** a job advert that lists skills, not diplomas: anyone who can do the work qualifies.

Java interfaces are nominal: a class must say `implements Closeable`. Python protocols are structural: the type checker accepts any object with a matching `close()` method. `@runtime_checkable` also allows `isinstance` checks (method names only, not signatures).

**Python:**

```python
from typing import Protocol, runtime_checkable
@runtime_checkable
class Closeable(Protocol):
    def close(self) -> None: ...
class File:
    def close(self) -> None:
        print("file closed")
class Socket:
    def close(self) -> None:
        print("socket closed")
class Pen:
    def write(self) -> None: ...
def shutdown(things: list[Closeable]) -> None:
    for t in things:
        t.close()
shutdown([File(), Socket()])
print(isinstance(File(), Closeable), isinstance(Pen(), Closeable))
```

**Output:**

```text
file closed
socket closed
True False
```

**Java equivalent:**

```java
interface Closeable { void close(); } // nominal: classes must declare it
static class FileRes implements Closeable { public void close() { System.out.println("file closed"); } } // declares implements
static void shutdown(List<Closeable> things) { for (Closeable t : things) t.close(); } // only declared implementers fit
```

## 6. TypedDict, Literal, Final and NewType
> **In one line:** TypedDict types the keys of a plain dict, Literal limits a value to fixed options, Final marks a constant, and NewType makes a distinct name for an existing type.
>
> **Picture:** a form with labelled fields (TypedDict), a tick-box with three options (Literal), a sealed value (Final), and a coloured ticket that is still paper (NewType).

These help when data arrives as JSON dicts, a very common case in AI and web code. At run time a TypedDict is just a dict and a NewType value is just the base type; only the type checker sees the difference.

**Python:**

```python
from typing import TypedDict, Literal, Final, NewType, NotRequired
class User(TypedDict):
    id: int
    name: str
    email: NotRequired[str]
Mode = Literal["read", "write"]
MAX_USERS: Final = 100
UserId = NewType("UserId", int)
def open_db(mode: Mode) -> str:
    return f"opened for {mode}"
u: User = {"id": 1, "name": "anu"}
uid = UserId(42)
print(u, type(u).__name__, open_db("read"), MAX_USERS, uid, type(uid).__name__)
```

**Output:**

```text
{'id': 1, 'name': 'anu'} dict opened for read 100 42 int
```

**Java equivalent:**

```java
record User(int id, String name, Optional<String> email) {} // a record instead of a typed dict
enum Mode { READ, WRITE } // Literal options become an enum
static final int MAX_USERS = 100; // Final
record UserId(int value) {} // a wrapper type, like NewType but real at run time
```

## 7. Reading hints at run time
> **In one line:** typing.get_type_hints returns the hints as objects, which is how libraries such as dataclasses, FastAPI and pydantic turn hints into behaviour.
>
> **Picture:** reading the labels on the boxes to decide which shelf they go on.

Python itself ignores hints, but libraries read them. Day 9 shows FastAPI and pydantic using hints to validate requests. Here a tiny validator checks simple types by reading the hints, which is roughly what those libraries do (with far more care).

**Python:**

```python
from typing import get_type_hints
def create_user(name: str, age: int, admin: bool = False) -> dict:
    return {"name": name, "age": age, "admin": admin}
def validated(func):
    hints = get_type_hints(func)
    def wrapper(**kwargs):
        for k, v in kwargs.items():
            if type(v) is not hints[k]:
                raise TypeError(f"{k} must be {hints[k].__name__}, got {type(v).__name__}")
        return func(**kwargs)
    return wrapper
safe = validated(create_user)
print(get_type_hints(create_user))
print(safe(name="anu", age=25))
try:
    safe(name="bala", age="25")
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
{'name': <class 'str'>, 'age': <class 'int'>, 'admin': <class 'bool'>, 'return': <class 'dict'>}
{'name': 'anu', 'age': 25, 'admin': False}
TypeError: age must be int, got str
```

**Java equivalent:**

```java
static Map<String, Object> createUser(String name, int age, boolean admin) { // Java checks types at compile time
    return Map.of("name", name, "age", age, "admin", admin); // no run-time validation needed for types
} // end createUser
```

## 8. Static checkers: mypy and pyright (shown, not run)
> **In one line:** a type checker reads your hints and reports mismatches before the code runs, like javac but optional.
>
> **Picture:** a proof-reader who marks errors before the letter is posted.

```bash
# not run: mypy and pyright are third-party tools and are not installed here
python -m pip install mypy          # install the checker into the venv
mypy src/                           # check a package
mypy --strict src/                  # require hints everywhere, the closest to javac strictness
pyright src/                        # another checker, used by VS Code Pylance
```

Typical mypy report for the line `x: int = "not an int"` (the message format, shown for reading):

```text
app.py:4: error: Incompatible types in assignment (expression has type "str", variable has type "int")  [assignment]
Found 1 error in 1 file (checked 1 source file)
```

## 9. unittest: JUnit in the standard library
> **In one line:** subclass unittest.TestCase, name methods test_*, use self.assertEqual and friends, and run them with a test runner.
>
> **Picture:** a JUnit class wearing a Python shirt.

`setUp` is `@BeforeEach`, `tearDown` is `@AfterEach`, `setUpClass` is `@BeforeAll`. Normally you run `python -m unittest` from the command line; here the tests are loaded and run in the same block, printing counts instead of the runner's timing line.

**Python:**

```python
import unittest, io
def slugify(s: str) -> str:
    if not s.strip():
        raise ValueError("empty title")
    return "-".join(s.lower().split())
class SlugTests(unittest.TestCase):
    def setUp(self):
        self.title = "Hello Python World"
    def test_basic(self):
        self.assertEqual(slugify(self.title), "hello-python-world")
    def test_spaces(self):
        self.assertEqual(slugify("  a   b "), "a-b")
    def test_empty_raises(self):
        with self.assertRaises(ValueError):
            slugify("   ")
    def test_wrong_on_purpose(self):
        self.assertEqual(slugify("A B"), "a_b")
suite = unittest.defaultTestLoader.loadTestsFromTestCase(SlugTests)
result = unittest.TextTestRunner(stream=io.StringIO(), verbosity=0).run(suite)
print("ran", result.testsRun, "failures", len(result.failures), "errors", len(result.errors))
print(result.failures[0][0].id().split(".")[-1])
print([l for l in result.failures[0][1].splitlines() if l.startswith("AssertionError")][0])
```

**Output:**

```text
ran 4 failures 1 errors 0
test_wrong_on_purpose
AssertionError: 'a-b' != 'a_b'
```

**Java equivalent:**

```java
// not run: JUnit 5 is a library, not part of the JDK // shown for comparison
class SlugTests { // a JUnit 5 test class
    String title; // fixture
    @BeforeEach void setUp() { title = "Hello Python World"; } // like setUp
    @Test void basic() { assertEquals("hello-python-world", Slug.slugify(title)); } // like test_basic
    @Test void emptyRaises() { assertThrows(IllegalArgumentException.class, () -> Slug.slugify("   ")); } // like assertRaises
} // end SlugTests
```

## 10. subTest: one test, many cases
> **In one line:** subTest runs a block once per parameter set and reports each failing case separately, like JUnit @ParameterizedTest.
>
> **Picture:** one exam paper with numbered questions, each marked separately.

Without `subTest`, the first failing case stops the loop and hides the rest. pytest's `parametrize` (section 13) does the same with less code.

**Python:**

```python
import unittest, io
def is_even(n: int) -> bool:
    return n % 2 == 0 if n != 4 else False      # a planted bug at 4
class EvenTests(unittest.TestCase):
    def test_many(self):
        for n, want in [(0, True), (1, False), (4, True), (7, False), (10, True)]:
            with self.subTest(n=n):
                self.assertEqual(is_even(n), want)
suite = unittest.defaultTestLoader.loadTestsFromTestCase(EvenTests)
result = unittest.TextTestRunner(stream=io.StringIO()).run(suite)
print("failing cases:", [str(t._subDescription()) for t, _ in result.failures])
```

**Output:**

```text
failing cases: ['(n=4)']
```

**Java equivalent:**

```java
// not run: needs JUnit 5 params // shown for comparison
@ParameterizedTest // one run per row
@CsvSource({"0,true", "1,false", "4,true", "7,false"}) // the cases
void isEven(int n, boolean want) { assertEquals(want, Num.isEven(n)); } // each row reported separately
```

## 11. unittest.mock: Mockito in the standard library
> **In one line:** Mock objects record how they were called; patch swaps a real dependency for a mock inside a with block.
>
> **Picture:** a stunt double who stands in for the actor and writes down every move.

`Mock().method.return_value = x` is `when(mock.method()).thenReturn(x)`. `assert_called_once_with` is `verify(mock).method(args)`. `side_effect` raises an exception or returns values in turn. `patch("module.name")` replaces the name where it is looked up.

**Python:**

```python
from unittest.mock import Mock, patch
import random
class WeatherService:
    def __init__(self, client):
        self.client = client
    def describe(self, city: str) -> str:
        data = self.client.get(f"/weather/{city}")
        return f"{city}: {data['temp']} C"
client = Mock()
client.get.return_value = {"temp": 31}
svc = WeatherService(client)
print(svc.describe("Chennai"))
client.get.assert_called_once_with("/weather/Chennai")
client.get.side_effect = TimeoutError("slow")
try:
    svc.describe("Pune")
except TimeoutError as e:
    print("TimeoutError:", e, "| calls:", client.get.call_count)
original = random.randint
with patch("random.randint", return_value=4):
    print("dice:", random.randint(1, 6), random.randint == original)
print("patch undone:", random.randint == original)
```

**Output:**

```text
Chennai: 31 C
TimeoutError: slow | calls: 2
dice: 4 False
patch undone: True
```

**Java equivalent:**

```java
// not run: Mockito is a library // shown for comparison
HttpClient client = mock(HttpClient.class); // create the mock
when(client.get("/weather/Chennai")).thenReturn(Map.of("temp", 31)); // stub
assertEquals("Chennai: 31 C", new WeatherService(client).describe("Chennai")); // exercise
verify(client).get("/weather/Chennai"); // like assert_called_once_with
```

## 12. doctest: examples in the docstring are tests
> **In one line:** doctest finds lines starting with >>> in docstrings, runs them and compares the printed result.
>
> **Picture:** a recipe whose photo is checked against the real dish every time.

Great for small pure functions and for keeping documentation honest. Java has no built-in equivalent.

**Python:**

```python
import doctest
def clamp(x: int, lo: int, hi: int) -> int:
    """Limit x to the range [lo, hi].

    >>> clamp(5, 0, 10)
    5
    >>> clamp(-3, 0, 10)
    0
    >>> clamp(99, 0, 10)
    10
    """
    return max(lo, min(x, hi))
results = doctest.testmod()
print(results)
```

**Output:**

```text
TestResults(failed=0, attempted=3)
```

**Java equivalent:**

```java
/** Limit x to the range [lo, hi]. Example: clamp(99, 0, 10) returns 10. */ // Javadoc examples are not executed
static int clamp(int x, int lo, int hi) { return Math.max(lo, Math.min(x, hi)); } // the same function
```

## 13. pytest: the tool most Python teams use (shown, not run)
> **In one line:** pytest runs plain functions with plain assert, injects fixtures by parameter name, and parametrizes with a decorator.
>
> **Picture:** unittest without the paperwork.

pytest is third-party, so these blocks are **not run**. Compare the amount of ceremony with section 9.

```python
# not run: requires pytest (third-party); file tests/test_slug.py
import pytest
from app.text import slugify

def test_basic():
    assert slugify("Hello Python World") == "hello-python-world"   # plain assert

@pytest.mark.parametrize("raw, want", [("a b", "a-b"), ("  x  ", "x"), ("A  B", "a-b")])
def test_many(raw, want):                                           # one test per tuple
    assert slugify(raw) == want

def test_empty_raises():
    with pytest.raises(ValueError, match="empty"):                 # like assertThrows
        slugify("   ")
```

```python
# not run: requires pytest; file tests/conftest.py holds shared fixtures
import pytest

@pytest.fixture
def repo(tmp_path):                       # tmp_path is a built-in fixture: a fresh folder
    path = tmp_path / "data.json"
    path.write_text("[]")
    yield path                            # code after yield is the teardown
    # nothing to clean: pytest removes tmp_path for you

def test_repo_starts_empty(repo):         # asking for "repo" by name injects the fixture
    assert repo.read_text() == "[]"
```

```bash
# not run: pytest and pytest-cov are not installed here
python -m pytest                     # discover tests/test_*.py and run them
python -m pytest -k slug -x -q       # only tests matching "slug", stop at first failure, quiet
python -m pytest --cov=app           # coverage, with the pytest-cov plugin
```

| JUnit 5 | unittest | pytest |
|---|---|---|
| @Test method | def test_x(self) in a TestCase | def test_x() function |
| assertEquals(a, b) | self.assertEqual(a, b) | assert a == b |
| assertThrows | with self.assertRaises(E): | with pytest.raises(E): |
| @BeforeEach | setUp | a fixture |
| @BeforeAll | setUpClass | a fixture with scope="session" or "module" |
| @ParameterizedTest | subTest in a loop | @pytest.mark.parametrize |
| @TempDir | tempfile in setUp | tmp_path fixture |
| Mockito | unittest.mock | unittest.mock, or the monkeypatch fixture |
| @Disabled | @unittest.skip | @pytest.mark.skip |

## 14. Random testing against a brute force
> **In one line:** generate many random inputs, compare a fast solution with an obviously correct slow one, and plant bugs to prove the test can fail; this is how every practice set in this track is verified.
>
> **Picture:** checking a new calculator against an abacus on a thousand random sums.

Property-based testing libraries (Hypothesis in Python, jqwik in Java) automate this and shrink failures to the smallest example. The hand-written version below needs only `random`.

**Python:**

```python
import random
def fast_max_subarray(a: list[int]) -> int:
    best = cur = a[0]
    for x in a[1:]:
        cur = max(x, cur + x)
        best = max(best, cur)
    return best
def brute(a: list[int]) -> int:
    return max(sum(a[i:j]) for i in range(len(a)) for j in range(i + 1, len(a) + 1))
rng = random.Random(42)
cases = [[rng.randint(-5, 5) for _ in range(rng.randint(1, 8))] for _ in range(500)]
print("mismatches:", sum(fast_max_subarray(c) != brute(c) for c in cases))
def mutant(a):                        # planted bug: never restart the running sum
    best = cur = a[0]
    for x in a[1:]:
        cur = cur + x
        best = max(best, cur)
    return best
first_bad = next(c for c in cases if mutant(c) != brute(c))
print("mutant caught on", first_bad)
```

**Output:**

```text
mismatches: 0
mutant caught on [-5, -1]
```

**Java equivalent:**

```java
static int kadane(int[] a) { int best = a[0], cur = a[0]; for (int i = 1; i < a.length; i++) { cur = Math.max(a[i], cur + a[i]); best = Math.max(best, cur); } return best; } // fast
static int brute(int[] a) { int best = Integer.MIN_VALUE; for (int i = 0; i < a.length; i++) { int s = 0; for (int j = i; j < a.length; j++) { s += a[j]; best = Math.max(best, s); } } return best; } // slow but obvious
```

## 15. Inside CPython: annotations are just data you can read
> **In one line:** type hints are stored in __annotations__ and never checked by the interpreter; typing.get_type_hints resolves them, and generic aliases such as list[int] expose __origin__ and __args__, which is how libraries like pydantic validate data.
>
> **Picture:** labels on boxes that nobody checks unless an inspector is hired.

The block writes a tiny run-time validator that walks the hints of a dataclass (supporting `int`, `str`, `float`, `list[...]` and `X | None`), the core idea behind pydantic and FastAPI. Cost: O(size of the data). Java's generics are erased too, but field types are known to the compiler and to reflection (`Field.getGenericType`).

**Python:**

```python
import typing, types
from dataclasses import dataclass, fields
def check(value, hint, path="value"):
    origin, args = typing.get_origin(hint), typing.get_args(hint)
    if origin in (typing.Union, types.UnionType):
        errors = [check(value, a, path) for a in args]
        return [] if any(e == [] for e in errors) else [f"{path}: {value!r} matches none of {args}"]
    if origin is list:
        if not isinstance(value, list):
            return [f"{path}: expected list, got {type(value).__name__}"]
        return [e for i, v in enumerate(value) for e in check(v, args[0], f"{path}[{i}]")]
    if hint is type(None):
        return [] if value is None else [f"{path}: expected None"]
    if hint is float and isinstance(value, int) and not isinstance(value, bool):
        return []
    return [] if isinstance(value, hint) and not (hint is int and isinstance(value, bool)) else [f"{path}: expected {hint.__name__}, got {type(value).__name__}"]
@dataclass
class Order:
    id: int
    items: list[str]
    discount: float | None = None
def validate(cls, data):
    hints = typing.get_type_hints(cls)
    return [e for f in fields(cls) for e in check(data.get(f.name), hints[f.name], f.name)]
print(typing.get_type_hints(Order)["items"], list[str].__origin__, list[str].__args__)
print(validate(Order, {"id": 7, "items": ["a", "b"], "discount": 5}))
print(validate(Order, {"id": "7", "items": ["a", 3], "discount": None}))
print(Order(id="not checked", items=None))
```

**Output:**

```text
list[str] <class 'list'> (<class 'str'>,)
[]
['id: expected int, got str', 'items[1]: expected str, got int']
Order(id='not checked', items=None, discount=None)
```

**Java equivalent:**

```java
record Order(int id, List<String> items, Double discount) {} // field types are checked by javac
static void demo() throws Exception { System.out.println(Order.class.getRecordComponents()[1].getGenericType()); } // java.util.List<java.lang.String>
```

## 16. Inside unittest: discovery, ordering and the run loop
> **In one line:** unittest finds TestCase subclasses, collects methods whose names start with test, sorts them by name, and runs each in a fresh instance with setUp before and tearDown after, recording errors and failures separately.
>
> **Picture:** a referee with a printed fixture list, who resets the pitch before every match.

JUnit 5 does the same with reflection and annotations, but its method order is deliberately unspecified; unittest's alphabetical order is documented, which is why `test_10` runs before `test_2`. The mini runner below re-implements the loop and compares its counts with the real `unittest` runner.

| unittest term | Meaning | JUnit 5 |
|---|---|---|
| failure | an assert method failed | assertion failure |
| error | any other exception | test error |
| `setUp` / `tearDown` | around every test | `@BeforeEach` / `@AfterEach` |
| `setUpClass` | once per class | `@BeforeAll` |

**Python:**

```python
import unittest, io
class CalcTest(unittest.TestCase):
    def setUp(self): self.log = ["setUp"]
    def test_2_add(self): self.assertEqual(1 + 1, 2)
    def test_10_div(self): self.assertEqual(1 / 0, 0)
    def test_3_fails(self): self.assertEqual(2 * 2, 5)
def mini_run(case):
    names = sorted(n for n in dir(case) if n.startswith("test"))
    result = {"run": 0, "failures": [], "errors": []}
    for name in names:
        t = case(name)
        result["run"] += 1
        try:
            t.setUp()
            getattr(t, name)()
        except AssertionError:
            result["failures"].append(name)
        except Exception:
            result["errors"].append(name)
        finally:
            t.tearDown()
    return names, result
names, mine = mini_run(CalcTest)
real = unittest.TextTestRunner(stream=io.StringIO()).run(unittest.defaultTestLoader.loadTestsFromTestCase(CalcTest))
print(names)
print(mine["run"], mine["failures"], mine["errors"])
print(real.testsRun, [t.id().split(".")[-1] for t, _ in real.failures], [t.id().split(".")[-1] for t, _ in real.errors])
```

**Output:**

```text
['test_10_div', 'test_2_add', 'test_3_fails']
3 ['test_3_fails'] ['test_10_div']
3 ['test_3_fails'] ['test_10_div']
```

**Java equivalent:**

```java
// JUnit 5 finds @Test methods by reflection; the hand-written equivalent:
java.lang.reflect.Method[] ms = String.class.getMethods(); // reflection lists methods
long n = Arrays.stream(ms).filter(m -> m.getName().startsWith("is")).count(); // filter by name, like unittest's "test" prefix
System.out.println(n > 0); // true
```

## 17. Dry runs: fixture order, a mock with side effects and subTest
> **In one line:** three traces of what the test framework does around your code.
>
> **Picture:** a stage manager's cue sheet for one performance.

**Dry run 1: setUpClass, setUp, tests and tearDown in order**

The real unittest runner, recording each hook as it fires. Note the alphabetical order of the two tests.

| hook | when |
|---|---|
| setUpClass | once, before all tests |
| setUp | before test_a |
| test_a | body |
| tearDown | after test_a |
| setUp | before test_b |
| test_b | body |
| tearDown | after test_b |
| tearDownClass | once, after all tests |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import unittest, io
EVENTS = []
class T(unittest.TestCase):
    @classmethod
    def setUpClass(cls): EVENTS.append("setUpClass ; once, before all tests")
    @classmethod
    def tearDownClass(cls): EVENTS.append("tearDownClass ; once, after all tests")
    def setUp(self): EVENTS.append(f"setUp ; before {self._testMethodName}")
    def tearDown(self): EVENTS.append(f"tearDown ; after {self._testMethodName}")
    def test_b(self): EVENTS.append("test_b ; body")
    def test_a(self): EVENTS.append("test_a ; body")
unittest.TextTestRunner(stream=io.StringIO()).run(unittest.defaultTestLoader.loadTestsFromTestCase(T))
print("\n".join(EVENTS))
```

**Output:**

```text
setUpClass ; once, before all tests
setUp ; before test_a
test_a ; body
tearDown ; after test_a
setUp ; before test_b
test_b ; body
tearDown ; after test_b
tearDownClass ; once, after all tests
```

**Dry run 2: a Mock with a side_effect list**

Each call returns the next item of `side_effect`; an exception instance in the list is raised instead. `call_args_list` records every call.

| call | outcome | call_count |
|---|---|---|
| fetch(1) | returned {'id': 1} | 1 |
| fetch(2) | raised TimeoutError(slow) | 2 |
| fetch(3) | returned {'id': 3} | 3 |
| call_args_list | [(1,), (2,), (3,)] | - |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
from unittest.mock import Mock
fetch = Mock(side_effect=[{"id": 1}, TimeoutError("slow"), {"id": 3}])
for i in (1, 2, 3):
    try:
        print(f"fetch({i}) ; returned {fetch(i)} ; {fetch.call_count}")
    except TimeoutError as e:
        print(f"fetch({i}) ; raised TimeoutError({e}) ; {fetch.call_count}")
print(f"call_args_list ; {[c.args for c in fetch.call_args_list]} ; -")
```

**Output:**

```text
fetch(1) ; returned {'id': 1} ; 1
fetch(2) ; raised TimeoutError(slow) ; 2
fetch(3) ; returned {'id': 3} ; 3
call_args_list ; [(1,), (2,), (3,)] ; -
```

**Dry run 3: subTest keeps going after a failing case**

Without `subTest` the first failing input stops the test; with it, each failing input is reported separately.

| input | outcome | still checked? |
|---|---|---|
| n=2 | passes | checked |
| n=4 | fails | checked |
| n=6 | passes | checked |
| n=8 | passes | checked |
| result | testsRun=1, failures=1 | all four inputs were tried |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import unittest, io
def is_even(n): return n % 2 == 0 if n != 4 else False
class T(unittest.TestCase):
    def test_even(self):
        for n in (2, 4, 6, 8):
            with self.subTest(n=n):
                self.assertTrue(is_even(n))
r = unittest.TextTestRunner(stream=io.StringIO()).run(unittest.defaultTestLoader.loadTestsFromTestCase(T))
for n in (2, 4, 6, 8):
    print(f"n={n} ; {'fails' if not is_even(n) else 'passes'} ; checked")
print(f"result ; testsRun={r.testsRun}, failures={len(r.failures)} ; all four inputs were tried")
```

**Output:**

```text
n=2 ; passes ; checked
n=4 ; fails ; checked
n=6 ; passes ; checked
n=8 ; passes ; checked
result ; testsRun=1, failures=1 ; all four inputs were tried
```

```java
// JUnit 5: @ParameterizedTest @ValueSource(ints = {2, 4, 6, 8}) reports each input separately, like subTest
int[] inputs = {2, 4, 6, 8}; // the same four inputs
System.out.println(Arrays.stream(inputs).filter(n -> n % 2 != 0).count()); // 0
```

## 18. More corners of typing and testing
> **In one line:** eight details that make tests lie or types mislead.
>
> **Picture:** the fine print on a warranty.

**Hints are never enforced at run time**

A function annotated `-> int` can return a string; only a static checker (mypy) or your own validation notices.

```python
def double(x: int) -> int:
    return x * 2
print(double("ab"), double.__annotations__)
```

**Output:**

```text
abab {'x': <class 'int'>, 'return': <class 'int'>}
```

**Optional[int] and int | None are the same type**

Both mean "may be None"; neither means "optional argument".

```python
from typing import Optional
print(Optional[int] == (int | None), int | None)
```

**Output:**

```text
True int | None
```

**TypedDict is a plain dict at run time**

It helps the type checker only.

```python
from typing import TypedDict
class User(TypedDict):
    name: str
    age: int
u = User(name="asha", age="not checked")
print(type(u).__name__, u)
```

**Output:**

```text
dict {'name': 'asha', 'age': 'not checked'}
```

**Compare floats in tests with assertAlmostEqual**

0.1 + 0.2 is not exactly 0.3; JUnit uses a delta for the same reason.

```python
import unittest
t = unittest.TestCase()
t.assertAlmostEqual(0.1 + 0.2, 0.3, places=9)
try:
    t.assertEqual(0.1 + 0.2, 0.3)
except AssertionError as e:
    print("assertEqual fails:", e)
```

**Output:**

```text
assertEqual fails: 0.30000000000000004 != 0.3
```

**A plain Mock accepts any call; autospec checks the signature**

`create_autospec` catches calls that the real object would reject.

```python
from unittest.mock import Mock, create_autospec
def send(to, body): pass
loose = Mock(); loose(1, 2, 3, wrong=True)
strict = create_autospec(send)
try:
    strict(1, 2, 3)
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
TypeError: too many positional arguments
```

**patch where the name is used, not where it is defined**

A module that did `from time import time` keeps its own reference.

```python
import time, types
from unittest.mock import patch
mod = types.ModuleType("svc")
exec("from time import time\ndef now(): return time()", mod.__dict__)
with patch("time.time", return_value=0):
    print("patched time.time:", mod.now() != 0)
with patch.object(mod, "time", return_value=0):
    print("patched svc.time:", mod.now())
```

**Output:**

```text
patched time.time: True
patched svc.time: 0
```

**assertRaises works as a context manager and keeps the exception**

Like `assertThrows` returning the exception in JUnit 5.

```python
import unittest
t = unittest.TestCase()
with t.assertRaises(ZeroDivisionError) as ctx:
    1 / 0
print(type(ctx.exception).__name__, ctx.exception)
```

**Output:**

```text
ZeroDivisionError division by zero
```

**doctest compares printed text exactly**

A trailing space or a different dict order fails the example.

```python
import doctest
def add(a, b):
    """
    >>> add(2, 3)
    5
    """
    return a + b
print(doctest.run_docstring_examples(add, {"add": add}) is None, doctest.testmod.__name__)
```

**Output:**

```text
True testmod
```

**Java equivalent of an almost-equal assertion:**

```java
double got = 0.1 + 0.2; // not exactly 0.3
System.out.println(Math.abs(got - 0.3) < 1e-9); // true: assertEquals(0.3, got, 1e-9)
```

## 19. Java habits that bite with types and tests
> **In one line:** what goes wrong when Java expectations meet Python tooling.
>
> **Picture:** expecting a referee in a friendly game.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| the compiler catches type errors | nothing checks hints at run time | run mypy or pyright in CI |
| List<Integer> in signatures | typing.List is old style | list[int] |
| Optional<T> objects | Optional[T] is only a hint meaning T or None | check is None |
| interfaces with implements | Protocol matches by shape | use Protocol for duck-typed parameters |
| JUnit and Mockito are separate libraries | unittest and mock are built in | start with the standard library, move to pytest |
| assertEquals(expected, actual) | unittest is assertEqual(first, second) | pytest: assert actual == expected |
| bool is not an int | bool is a subclass of int | check type(x) is int when it matters |
| mocks injected by a framework | patch replaces names where they are looked up | patch "module_under_test.name", not the original module |
| test classes required | pytest uses plain functions | functions plus fixtures |
| @BeforeEach for every fixture | fixtures are injected by name | small composable fixtures in conftest.py |
| timing-based assertions | flaky everywhere | assert on counts and outputs |
| casting to silence the compiler | typing.cast also only affects the checker | fix the real type |

## 20. Scenarios: what would you do?
> **In one line:** twenty testing and typing situations.
>
> **Picture:** a pre-flight checklist.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | A function may return nothing | annotate the return as Optional[X] and handle None | Optional<X> |
| 2 | Accept any iterable of numbers | Iterable[float] | Iterable<? extends Number> |
| 3 | Accept anything with a close() method | a Protocol | an interface the callers must implement |
| 4 | JSON payload with known keys | TypedDict, or a pydantic model (Day 9) | a record plus Jackson |
| 5 | Test one function with 20 input pairs | parametrize or subTest | @ParameterizedTest |
| 6 | Code calls an HTTP API | Mock the client or patch it | Mockito mock |
| 7 | Need a temporary folder in tests | tmp_path fixture or tempfile | @TempDir |
| 8 | Docs examples drift from the code | doctest | none built in |
| 9 | Hard-to-reason algorithm | random tests against a brute force plus planted bugs | jqwik or a hand-written loop |
| 10 | Team wants Java-like strictness | mypy --strict in CI | javac with -Werror |
| 11 | Shared setup for many tests | a fixture in conftest.py | a base class or extension |
| 12 | A flaky test depends on time | inject a clock or patch time functions | inject java.time.Clock |
| 13 | A function annotated -> int returns None in production | run mypy in CI and add a test for that path | javac would have refused |
| 14 | A test patches time.time but the code still sees the real clock | patch the name in the module under test | mocking a static method |
| 15 | A mocked method is called with the wrong arguments and the test passes | create_autospec or autospec=True | Mockito verifies signatures at compile time |
| 16 | test_10 runs before test_2 | unittest sorts by name; do not depend on order | JUnit order is unspecified too |
| 17 | One failing input hides the others | self.subTest or a parametrised pytest test | @ParameterizedTest |
| 18 | Float comparison fails by 0.0000001 | assertAlmostEqual or math.isclose | assertEquals with a delta |
| 19 | JSON input must match a dataclass | validate with get_type_hints or use pydantic | Jackson plus Bean Validation |
| 20 | Tests share state through a class attribute | build fresh state in setUp | @BeforeEach |

## 21. Interview questions on today
> **In one line:** typing and testing questions.
>
> **Picture:** a code-review conversation.

**Q1. Are type hints enforced?**

<details><summary>Answer</summary>

No; Python stores them in __annotations__ but does not check them. Type checkers (mypy, pyright) and libraries that read hints (pydantic, FastAPI) use them.

</details>

**Q2. Optional[str] versus str | None?**

<details><summary>Answer</summary>

They are the same; | syntax is available since 3.10 and is the modern style.

</details>

**Q3. What is a Protocol?**

<details><summary>Answer</summary>

A class describing required methods for structural typing: any object with those methods satisfies it without inheriting from it.

</details>

**Q4. unittest or pytest?**

<details><summary>Answer</summary>

unittest is built in and JUnit-like; pytest is third-party, needs less code (plain assert, fixtures, parametrize) and is what most teams use. pytest can also run unittest tests.

</details>

**Q5. How do you mock a dependency?**

<details><summary>Answer</summary>

unittest.mock.Mock for injected objects, or patch("module.name") to replace a name where the code under test looks it up.

</details>

**Q6. What is a fixture in pytest?**

<details><summary>Answer</summary>

A function marked @pytest.fixture that provides setup (and teardown after yield); tests receive it by naming it as a parameter.

</details>

**Q7. How would you test without fixed examples?**

<details><summary>Answer</summary>

Property-based or random testing: generate inputs, compare against a slow reference or check invariants, and use planted bugs to prove the test can fail.

</details>

**Q8. Why is isinstance(True, int) True?**

<details><summary>Answer</summary>

bool is a subclass of int in Python, so code that validates ints must exclude bools explicitly when that matters.

</details>

## 22. What to practise next
> **In one line:** solve the Day 8 set, then async and FastAPI concepts.
>
> **Picture:** check the brakes before the long drive.

Practice set: [Day 8 practice problems](day-08-practice-problems.md). Previous: [Day 7](day-07-iterators-generators-decorators.md). Next: [Day 9: async and FastAPI](day-09-async-and-fastapi.md). Track index: [INDEX](INDEX.md).
