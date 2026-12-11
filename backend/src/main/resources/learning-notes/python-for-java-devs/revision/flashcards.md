# Python for Java Developers: Flashcards (all 10 days)

**How to use:** read the question, answer out loud, then open the answer. Mark misses and repeat them tomorrow (spaced repetition). Answers are inside ▶ **Answer** arrows.

_Built from the interview sections of the ten day notes plus seven Java-to-Python translation cards per day._

**Total cards: 150**

## Day 1: Syntax and Types Compared with Java
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-01-syntax-and-types.md](../day-01-syntax-and-types.md)_

**1. What is -7 // 2 in Python and -7 / 2 in Java, and why do they differ?**
<details><summary>Answer</summary>

Python gives -4 because // floors toward minus infinity; Java gives -3 because integer division truncates toward zero. Math.floorDiv gives the Python answer in Java.

</details>

**2. Can a Python int overflow?**
<details><summary>Answer</summary>

No. Python int has unlimited precision; it only gets slower and uses more memory as it grows. Floats can still overflow to inf.

</details>

**3. What is the difference between == and is?**
<details><summary>Answer</summary>

== compares values through __eq__ (Java equals); is compares identity (Java ==). Use is for None.

</details>

**4. Which values are false in an if?**
<details><summary>Answer</summary>

None, False, numeric zeros, and empty sequences and collections such as "", [], {}, set() and range(0).

</details>

**5. What does round(2.5) return?**
<details><summary>Answer</summary>

2, because round uses round-half-to-even. Java Math.round(2.5) returns 3.

</details>

**6. How do you swap two variables?**
<details><summary>Answer</summary>

a, b = b, a. The right side builds a tuple first, then unpacks it.

</details>

**7. How do you write a main method?**
<details><summary>Answer</summary>

Put code under if __name__ == "__main__": so it runs when the file is executed but not when imported.

</details>

**8. Why is bool("False") True?**
<details><summary>Answer</summary>

Because the string is not empty; truthiness of a string only checks emptiness.

</details>

**9. What replaces Java's braces and semicolons?**
<details><summary>Answer</summary>

Indentation (4 spaces by convention) marks blocks; a newline ends a statement. A colon opens a block: `if x > 0:`.

</details>

**10. How do you declare a variable and its type?**
<details><summary>Answer</summary>

Just assign: `count = 0`. Names have no type, values do. Optional hints (`count: int = 0`) are not enforced at run time. Java: `int count = 0;` is checked by javac.

</details>

**11. What are Python's &&, || and ! ?**
<details><summary>Answer</summary>

`and`, `or`, `not`. They short-circuit and return one of the operands (`"" or "x"` is `"x"`), not always a bool.

</details>

**12. How do f-strings compare with String.format?**
<details><summary>Answer</summary>

`f"{name} has {n:,} items, {ratio:.2%}"` puts expressions inside braces with format specs; Java needs `String.format("%s has %,d items", name, n)`.

</details>

**13. What is None and how do you test for it?**
<details><summary>Answer</summary>

The single "no value" object, like null. Test with `x is None`, never `x == None`.

</details>

**14. Is there a char type?**
<details><summary>Answer</summary>

No: a character is a string of length 1. `ord("a")` is 97 and `chr(97)` is "a", like `(int) 'a'` in Java.

</details>

**15. What is the ternary operator?**
<details><summary>Answer</summary>

`a if cond else b`. Java: `cond ? a : b`.

</details>

## Day 2: Collections (list, dict, set, tuple) with Internals and Big-O
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-02-collections.md](../day-02-collections.md)_

**16. Why is list.append O(1) when the list sometimes has to grow?**
<details><summary>Answer</summary>

It over-allocates spare capacity, so copying happens rarely; spread over all appends the cost is constant (amortised O(1)), as with ArrayList.

</details>

**17. Why does a dict keep insertion order?**
<details><summary>Answer</summary>

Since 3.6 CPython stores entries in a dense array in insertion order plus a sparse index table; 3.7 made the order a language guarantee.

</details>

**18. Why can a list not be a dict key?**
<details><summary>Answer</summary>

Keys must be hashable and their hash must not change; a list is mutable, so it has no __hash__. Use a tuple.

</details>

**19. How do you build a max-heap with heapq?**
<details><summary>Answer</summary>

Push negated numbers and negate again when popping, or push (-priority, item) tuples.

</details>

**20. What is the cost of x in list versus x in set?**
<details><summary>Answer</summary>

O(n) for a list (scan); O(1) on average for a set (hash lookup).

</details>

**21. How would you replace TreeMap.floorKey?**
<details><summary>Answer</summary>

Keep a sorted list and use bisect_right(a, x) - 1; the insert is O(n), so it suits read-heavy data.

</details>

**22. What does [[0] * 3] * 3 create?**
<details><summary>Answer</summary>

A list with three references to the same inner list; changing one row changes all three.

</details>

**23. Why does sorted() accept a key and not a comparator?**
<details><summary>Answer</summary>

Keys are computed once per item and compared with normal ordering; functools.cmp_to_key exists for old-style comparators.

</details>

**24. Java ArrayList, HashMap, HashSet: what are the Python names?**
<details><summary>Answer</summary>

`list`, `dict`, `set`. Literals: `[1, 2]`, `{"a": 1}`, `{1, 2}`; note `{}` is an empty dict, the empty set is `set()`.

</details>

**25. What is a tuple for?**
<details><summary>Answer</summary>

An immutable sequence, used for fixed records and as dict keys: `point = (3, 4)`. Java has no built-in tuple; you would write a record.

</details>

**26. How do you count things quickly?**
<details><summary>Answer</summary>

`collections.Counter(words).most_common(3)`. Java: `groupingBy(w -> w, counting())` then sort.

</details>

**27. What replaces ArrayDeque?**
<details><summary>Answer</summary>

`collections.deque`: O(1) append and pop at both ends. `list.pop(0)` is O(n), a classic slowdown.

</details>

**28. What does slicing a[1:4] cost and return?**
<details><summary>Answer</summary>

A new list (a copy) of 3 elements: O(k). Java `subList` returns a view instead.

</details>

**29. How do you get a default for a missing key?**
<details><summary>Answer</summary>

`d.get(k, 0)` or `collections.defaultdict(int)`. Java: `getOrDefault`, `computeIfAbsent`.

</details>

**30. What is the Big-O of dict get, set add and list insert(0, x)?**
<details><summary>Answer</summary>

Average O(1), average O(1), and O(n), since every element shifts.

</details>

## Day 3: Functions, *args and **kwargs, Lambdas and Comprehensions
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-03-functions-and-comprehensions.md](../day-03-functions-and-comprehensions.md)_

**31. Why is a mutable default argument dangerous?**
<details><summary>Answer</summary>

Defaults are evaluated once when def runs, so every call shares the same list or dict. Use None and create the object inside.

</details>

**32. What are *args and **kwargs?**
<details><summary>Answer</summary>

*args collects extra positional arguments into a tuple; **kwargs collects extra keyword arguments into a dict. In a call, * and ** spread them back out.

</details>

**33. Why do lambdas made in a loop all return the same value?**
<details><summary>Answer</summary>

Closures look up the loop variable when called, after the loop ended. Bind the value with a default argument or a factory function.

</details>

**34. List comprehension or map and filter?**
<details><summary>Answer</summary>

Comprehensions are the idiomatic choice and usually clearer; map is fine with an existing function such as map(int, parts).

</details>

**35. What does nonlocal do?**
<details><summary>Answer</summary>

It lets a nested function assign to a variable of the enclosing function instead of creating a new local.

</details>

**36. How do you memoize in Python?**
<details><summary>Answer</summary>

functools.lru_cache or functools.cache on a function with hashable arguments.

</details>

**37. What is the recursion limit?**
<details><summary>Answer</summary>

About 1000 frames by default in CPython (sys.getrecursionlimit); deep recursion should be turned into a loop.

</details>

**38. Does Python support overloading?**
<details><summary>Answer</summary>

Not by signature; the last definition wins. functools.singledispatch dispatches on the first argument type if you need it.

</details>

**39. How do you define a function with a default argument?**
<details><summary>Answer</summary>

`def greet(name, greeting="Hello"):`. Java uses overloading instead of defaults.

</details>

**40. What is a keyword-only parameter?**
<details><summary>Answer</summary>

Anything after `*` in the signature must be passed by name: `def connect(host, *, timeout=5)`. It makes call sites readable.

</details>

**41. What does a lambda allow and forbid?**
<details><summary>Answer</summary>

A single expression only, no statements: `key=lambda p: p.age`. Java lambdas can have block bodies.

</details>

**42. What does a list comprehension replace in Java?**
<details><summary>Answer</summary>

A stream of `filter` and `map` collected to a list: `[x * x for x in xs if x % 2 == 0]`.

</details>

**43. How do you write a closure that changes an outer variable?**
<details><summary>Answer</summary>

Declare `nonlocal count` in the inner function. Java lambdas can only capture effectively final variables.

</details>

**44. What do any() and all() return for an empty iterable?**
<details><summary>Answer</summary>

`any([])` is False and `all([])` is True, like `anyMatch` and `allMatch` on an empty stream.

</details>

**45. How do you memoise a recursive function?**
<details><summary>Answer</summary>

Decorate it with `@functools.lru_cache(maxsize=None)` (or `@cache`); arguments must be hashable.

</details>

## Day 4: OOP, Dataclasses and Dunder Methods
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-04-oop-dataclasses-dunders.md](../day-04-oop-dataclasses-dunders.md)_

**46. What is self?**
<details><summary>Answer</summary>

The instance, passed explicitly as the first parameter of every instance method; Java passes this implicitly.

</details>

**47. Does Python have private members?**
<details><summary>Answer</summary>

No; a single underscore is a convention and a double underscore triggers name mangling, which avoids clashes but is not security.

</details>

**48. What happens if you define __eq__ but not __hash__?**
<details><summary>Answer</summary>

Python sets __hash__ to None, so instances cannot go in sets or be dict keys. Define __hash__ from the same fields or use a frozen dataclass.

</details>

**49. Difference between __repr__ and __str__?**
<details><summary>Answer</summary>

__repr__ is the unambiguous developer view, used by containers and the console; __str__ is the user view used by print; str falls back to repr.

</details>

**50. classmethod versus staticmethod?**
<details><summary>Answer</summary>

A classmethod receives the class and suits factories that work for subclasses; a staticmethod receives nothing and is just a namespaced function.

</details>

**51. What is the MRO?**
<details><summary>Answer</summary>

The method resolution order, a linearisation of the class hierarchy (C3) that decides which parent method is used in multiple inheritance; see Class.__mro__.

</details>

**52. Dataclass versus Java record?**
<details><summary>Answer</summary>

Both generate constructor, equality and text form. A dataclass is mutable unless frozen=True, can have defaults, can exclude fields from comparison, and can add ordering with order=True.

</details>

**53. Why is a mutable class attribute dangerous?**
<details><summary>Answer</summary>

It is shared by every instance, so appending through one object changes it for all, like a static list.

</details>

**54. Where is the constructor and what is self?**
<details><summary>Answer</summary>

`__init__(self, ...)` initialises a new object; `self` is the explicit `this`, passed automatically.

</details>

**55. How do you make a field private?**
<details><summary>Answer</summary>

By convention only: `_name` means internal; `__name` is name-mangled. There is no enforced `private`.

</details>

**56. What does @dataclass generate?**
<details><summary>Answer</summary>

`__init__`, `__repr__` and `__eq__` (plus ordering with `order=True` and hashing with `frozen=True`): close to a Java record.

</details>

**57. Which dunder methods match toString, equals and hashCode?**
<details><summary>Answer</summary>

`__repr__` or `__str__`, `__eq__`, `__hash__`. Defining `__eq__` alone sets `__hash__` to None.

</details>

**58. How do you write a getter without changing callers?**
<details><summary>Answer</summary>

`@property def balance(self): return self._balance`; callers keep writing `acct.balance`.

</details>

**59. What are interfaces in Python?**
<details><summary>Answer</summary>

Abstract base classes (`abc.ABC` with `@abstractmethod`) or structural `typing.Protocol`, which needs no `implements`.

</details>

**60. What is the difference between @staticmethod and @classmethod?**
<details><summary>Answer</summary>

A staticmethod is a plain function in the class namespace; a classmethod receives the class (`cls`), which makes alternative constructors work with subclasses.

</details>

## Day 5: Errors, Files and Context Managers
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-05-errors-files-context-managers.md](../day-05-errors-files-context-managers.md)_

**61. What does else do in a try statement?**
<details><summary>Answer</summary>

It runs only when the try block raised no exception, before finally; it keeps success-only code out of the try.

</details>

**62. Why not use a bare except?**
<details><summary>Answer</summary>

It also catches KeyboardInterrupt and SystemExit and hides bugs; catch Exception or, better, specific types.

</details>

**63. What is EAFP?**
<details><summary>Answer</summary>

Easier to ask forgiveness than permission: try the operation and handle the exception, instead of checking preconditions first.

</details>

**64. How does with work?**
<details><summary>Answer</summary>

It calls __enter__, runs the block, and always calls __exit__ with any exception; a true return from __exit__ suppresses it.

</details>

**65. What does raise X from e do?**
<details><summary>Answer</summary>

Sets X.__cause__ = e so the traceback shows both, like passing a cause to a Java exception constructor.

</details>

**66. Why pass encoding="utf-8" to open?**
<details><summary>Answer</summary>

The default text encoding depends on the platform locale; being explicit makes files portable.

</details>

**67. Does Python have checked exceptions?**
<details><summary>Answer</summary>

No; nothing forces callers to handle or declare them.

</details>

**68. When would you write a context manager?**
<details><summary>Answer</summary>

For anything with setup and guaranteed cleanup: locks, connections, temporary settings, timers, transactions.

</details>

**69. try/catch/finally in Python?**
<details><summary>Answer</summary>

`try:` / `except ValueError as e:` / `else:` (runs if no exception) / `finally:`.

</details>

**70. Are there checked exceptions?**
<details><summary>Answer</summary>

No. Nothing forces you to catch or declare; document what a function raises instead.

</details>

**71. How do you rethrow with a cause?**
<details><summary>Answer</summary>

`raise ConfigError("bad port") from e`, like `new ConfigError("bad port", e)` in Java.

</details>

**72. What replaces try-with-resources?**
<details><summary>Answer</summary>

The `with` statement: `with open(path) as f:` closes the file even if an exception happens.

</details>

**73. How do you write your own context manager quickly?**
<details><summary>Answer</summary>

`@contextlib.contextmanager` on a generator: setup, `yield`, teardown in `finally`.

</details>

**74. Why pass encoding="utf-8" to open()?**
<details><summary>Answer</summary>

Without it the default depends on the platform locale, so a file can read differently on another machine.

</details>

**75. How do you read a big file line by line?**
<details><summary>Answer</summary>

`for line in f:`: the file object is a lazy iterator, so memory stays small.

</details>

## Day 6: Modules, Packages, venv, pip and pyproject.toml
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-06-modules-venv-pip-pyproject.md](../day-06-modules-venv-pip-pyproject.md)_

**76. What happens when you import a module twice?**
<details><summary>Answer</summary>

The first import runs the module and caches it in sys.modules; later imports return the cached module without running it again.

</details>

**77. What is a virtual environment and why use one?**
<details><summary>Answer</summary>

A folder with its own interpreter link and site-packages, so each project has isolated dependency versions and you never modify the system Python.

</details>

**78. What is __init__.py for?**
<details><summary>Answer</summary>

It marks a directory as a regular package and runs when the package is imported; it can expose the package API.

</details>

**79. requirements.txt versus pyproject.toml?**
<details><summary>Answer</summary>

pyproject.toml declares the project and its abstract dependencies; requirements.txt (or a lock file) pins exact versions for a reproducible environment.

</details>

**80. How do you fix a circular import?**
<details><summary>Answer</summary>

Move shared code to a third module, import inside the function that needs it, or import the module rather than names from it.

</details>

**81. What does ~=2.1 mean?**
<details><summary>Answer</summary>

Compatible release: at least 2.1 and below 3.0.

</details>

**82. Why python -m pip instead of pip?**
<details><summary>Answer</summary>

It guarantees pip runs with the same interpreter, so packages land in the environment you expect.

</details>

**83. What is a wheel?**
<details><summary>Answer</summary>

A built distribution archive (.whl) that installs without a build step, the Python counterpart of a JAR.

</details>

**84. What is a module and a package?**
<details><summary>Answer</summary>

A module is one .py file; a package is a folder of modules (usually with `__init__.py`). Java: a class file and a package.

</details>

**85. What does if __name__ == "__main__": do?**
<details><summary>Answer</summary>

Runs code only when the file is executed directly, not when it is imported; it is where `main` goes.

</details>

**86. Why use a virtual environment?**
<details><summary>Answer</summary>

Each project gets its own installed packages, like a per-project Maven repository, so versions do not clash.

</details>

**87. What is pyproject.toml?**
<details><summary>Answer</summary>

The project file with `[build-system]`, `[project]` (name, version, dependencies) and `[tool.*]` sections: Python's pom.xml.

</details>

**88. What does ~=1.4 mean in a dependency?**
<details><summary>Answer</summary>

Compatible release: at least 1.4 and below 2.0 (>=1.4, ==1.*).

</details>

**89. Why are circular imports a problem?**
<details><summary>Answer</summary>

A module half-way through loading is seen by the other; names defined later are missing. Move shared code to a third module or import inside a function.

</details>

**90. Why should you not run pip with sudo?**
<details><summary>Answer</summary>

It changes the system Python that the operating system relies on; install into a venv instead.

</details>

## Day 7: Iterators, Generators and Decorators
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-07-iterators-generators-decorators.md](../day-07-iterators-generators-decorators.md)_

**91. What is the difference between an iterable and an iterator?**
<details><summary>Answer</summary>

An iterable returns a new iterator from __iter__ (a list); an iterator has __next__, returns itself from __iter__, and is used up after one pass.

</details>

**92. What does yield do?**
<details><summary>Answer</summary>

It makes the function a generator: calling it returns a generator object; each next() runs until the next yield, returns that value and pauses with local state intact.

</details>

**93. Generator expression versus list comprehension?**
<details><summary>Answer</summary>

A generator expression is lazy and uses constant memory but can be consumed once; a list comprehension builds the whole list immediately.

</details>

**94. Why does groupby give several groups for the same key?**
<details><summary>Answer</summary>

It groups only consecutive items with equal keys; sort by the same key first.

</details>

**95. What is a decorator?**
<details><summary>Answer</summary>

A callable that takes a function (or class) and returns a replacement, applied with @ syntax: @d def f is f = d(f).

</details>

**96. Why use functools.wraps?**
<details><summary>Answer</summary>

It copies __name__, __doc__, __wrapped__ and other metadata to the wrapper, so logs, help, and frameworks see the original function.

</details>

**97. How do you write a decorator with arguments?**
<details><summary>Answer</summary>

An outer function takes the arguments and returns the actual decorator, which returns the wrapper.

</details>

**98. In what order are stacked decorators applied?**
<details><summary>Answer</summary>

Bottom-up when defining (the one nearest the def wraps first); on each call the top wrapper runs first.

</details>

**99. What protocol does a for loop use?**
<details><summary>Answer</summary>

`iter(obj)` gives an iterator; `next(it)` returns items until it raises StopIteration. Java: `Iterable.iterator()`, `hasNext()`, `next()`.

</details>

**100. What does yield do?**
<details><summary>Answer</summary>

Turns a function into a generator that pauses at each yield and resumes on the next `next()`; values are produced lazily.

</details>

**101. Can you iterate a generator twice?**
<details><summary>Answer</summary>

No. It is exhausted after one pass; create a new one or store the values in a list.

</details>

**102. What is a decorator?**
<details><summary>Answer</summary>

A function that takes a function and returns a replacement; `@timed` above `def f` means `f = timed(f)`. Spring AOP does this with proxies.

</details>

**103. Why use functools.wraps in a decorator?**
<details><summary>Answer</summary>

It copies the name, docstring and signature onto the wrapper, so logs, help and frameworks see the original function.

</details>

**104. What does yield from do?**
<details><summary>Answer</summary>

Delegates to another iterable and yields all its items, which makes recursive generators short.

</details>

**105. Which itertools functions are most useful?**
<details><summary>Answer</summary>

`islice`, `chain`, `groupby` (on sorted data), `accumulate`, `product`, `permutations`, `combinations`.

</details>

## Day 8: Type Hints and Testing (unittest runs here, pytest is shown)
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-08-typing-and-testing.md](../day-08-typing-and-testing.md)_

**106. Are type hints enforced?**
<details><summary>Answer</summary>

No; Python stores them in __annotations__ but does not check them. Type checkers (mypy, pyright) and libraries that read hints (pydantic, FastAPI) use them.

</details>

**107. Optional[str] versus str | None?**
<details><summary>Answer</summary>

They are the same; | syntax is available since 3.10 and is the modern style.

</details>

**108. What is a Protocol?**
<details><summary>Answer</summary>

A class describing required methods for structural typing: any object with those methods satisfies it without inheriting from it.

</details>

**109. unittest or pytest?**
<details><summary>Answer</summary>

unittest is built in and JUnit-like; pytest is third-party, needs less code (plain assert, fixtures, parametrize) and is what most teams use. pytest can also run unittest tests.

</details>

**110. How do you mock a dependency?**
<details><summary>Answer</summary>

unittest.mock.Mock for injected objects, or patch("module.name") to replace a name where the code under test looks it up.

</details>

**111. What is a fixture in pytest?**
<details><summary>Answer</summary>

A function marked @pytest.fixture that provides setup (and teardown after yield); tests receive it by naming it as a parameter.

</details>

**112. How would you test without fixed examples?**
<details><summary>Answer</summary>

Property-based or random testing: generate inputs, compare against a slow reference or check invariants, and use planted bugs to prove the test can fail.

</details>

**113. Why is isinstance(True, int) True?**
<details><summary>Answer</summary>

bool is a subclass of int in Python, so code that validates ints must exclude bools explicitly when that matters.

</details>

**114. Are type hints checked at run time?**
<details><summary>Answer</summary>

No. A checker such as mypy or pyright reads them before running; Python ignores them when executing.

</details>

**115. How do you write "a list of ints or None"?**
<details><summary>Answer</summary>

`list[int] | None` (Python 3.10+). Java: `@Nullable List<Integer>`.

</details>

**116. What is a Protocol?**
<details><summary>Answer</summary>

A structural interface: any class with the right methods matches, with no `implements` declaration.

</details>

**117. unittest or pytest?**
<details><summary>Answer</summary>

unittest is in the standard library (JUnit-like classes); pytest is third-party, uses plain `assert` and fixtures, and is what most teams use.

</details>

**118. What is a fixture?**
<details><summary>Answer</summary>

Setup code a test asks for by parameter name in pytest (`def test_x(tmp_path)`), or `setUp`/`tearDown` in unittest, like JUnit `@BeforeEach`.

</details>

**119. How do you replace a dependency in a test?**
<details><summary>Answer</summary>

`unittest.mock.patch("module.name")` swaps it during the test, like Mockito with `@MockBean`.

</details>

**120. What does parametrize do?**
<details><summary>Answer</summary>

Runs one test function for several argument sets, like JUnit `@ParameterizedTest`.

</details>

## Day 9: Async Basics and FastAPI Concepts
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-09-async-and-fastapi.md](../day-09-async-and-fastapi.md)_

**121. What is the GIL and when does it matter?**
<details><summary>Answer</summary>

A lock in CPython that lets one thread run Python bytecode at a time; it limits CPU-bound threaded code, not I/O-bound code, because waiting releases it.

</details>

**122. asyncio versus threads?**
<details><summary>Answer</summary>

asyncio runs many coroutines on one thread with explicit await points, cheap and predictable for I/O; threads suit blocking libraries; neither speeds up CPU-bound Python.

</details>

**123. What happens if you call a blocking function inside async def?**
<details><summary>Answer</summary>

The event loop stops until it returns, so every other request and task waits; use an async library or asyncio.to_thread.

</details>

**124. gather versus TaskGroup?**
<details><summary>Answer</summary>

Both run tasks concurrently; TaskGroup (3.11+) cancels remaining tasks when one fails and raises an ExceptionGroup, giving structured concurrency.

</details>

**125. def or async def for a FastAPI endpoint?**
<details><summary>Answer</summary>

async def when you await async libraries; plain def when you call blocking libraries, which FastAPI then runs in a thread pool.

</details>

**126. How does FastAPI validate a request body?**
<details><summary>Answer</summary>

The parameter is a pydantic model; FastAPI parses the JSON into it, converting and validating by type hints and Field constraints, and returns 422 with all errors on failure.

</details>

**127. What is Depends?**
<details><summary>Answer</summary>

FastAPI dependency injection: a function whose result is passed into the endpoint; dependencies can depend on others and can yield for setup and teardown.

</details>

**128. How do you limit calls to a rate-limited API?**
<details><summary>Answer</summary>

A Semaphore for concurrency, a token bucket or sliding window for rate, timeouts per call, and retries with exponential backoff on 429 or 5xx.

</details>

**129. What does async def return when called?**
<details><summary>Answer</summary>

A coroutine object; nothing runs until it is awaited or scheduled on the event loop.

</details>

**130. gather or TaskGroup?**
<details><summary>Answer</summary>

Both run coroutines concurrently. TaskGroup (3.11+) cancels the siblings when one fails and raises an ExceptionGroup, which is safer.

</details>

**131. Why is time.sleep inside async code a bug?**
<details><summary>Answer</summary>

It blocks the only event-loop thread, so every other task stops; use `await asyncio.sleep` or `asyncio.to_thread`.

</details>

**132. How do you limit concurrent calls to an API?**
<details><summary>Answer</summary>

An `asyncio.Semaphore(n)` around each call, like a Java Semaphore around a thread pool.

</details>

**133. Should a FastAPI endpoint be def or async def?**
<details><summary>Answer</summary>

async def only if everything inside is awaited; a plain def runs in a threadpool and is safe for blocking libraries. FastAPI's docs say "if you just don't know, use normal def".

</details>

**134. What does Depends() do?**
<details><summary>Answer</summary>

Declares a dependency that FastAPI calls and injects per request, cached within the request, similar to Spring injection but per call.

</details>

**135. What gives FastAPI request validation?**
<details><summary>Answer</summary>

Pydantic models from type hints: a wrong type returns 422 with details; Spring uses @Valid with Bean Validation.

</details>

## Day 10: numpy and pandas Concepts for AI Work (with Pure-Python Versions That Run)
> **In one line:** 15 cards: the interview questions of the note plus the Java-to-Python translations you need daily.
>
> **Picture:** a stack of index cards with Java on the front of your mind and Python on the back.

_Source: [day-10-numpy-pandas-for-ai.md](../day-10-numpy-pandas-for-ai.md)_

**136. Why is numpy faster than a Python list?**
<details><summary>Answer</summary>

It stores typed values contiguously and runs loops in compiled C code; a list stores pointers to separate objects and loops in the interpreter.

</details>

**137. Explain broadcasting.**
<details><summary>Answer</summary>

Shapes are compared from the right; dimensions must be equal or 1, and size-1 (or missing) dimensions are stretched without copying, so a row can be added to every row of a matrix.

</details>

**138. How do you compute cosine similarity for many vectors at once?**
<details><summary>Answer</summary>

Normalise rows to unit length, then one matrix-vector product gives all cosines; take the top k with argsort or argpartition.

</details>

**139. Why subtract the maximum in softmax?**
<details><summary>Answer</summary>

softmax is unchanged by subtracting a constant, and it keeps exponents at most 0, avoiding overflow.

</details>

**140. What is a DataFrame?**
<details><summary>Answer</summary>

A table of named columns, each a typed Series sharing one row index, with vectorised operations, grouping, joins and missing-value handling.

</details>

**141. How do you handle missing values?**
<details><summary>Answer</summary>

Detect with isna; then drop, forward-fill, fill with a statistic, or interpolate, depending on what the gap means; never compare to NaN with ==.

</details>

**142. View or copy?**
<details><summary>Answer</summary>

numpy basic slices are views sharing memory; boolean or fancy indexing makes copies; in pandas 3 every selection behaves as a copy because of Copy-on-Write.

</details>

**143. float32 or float64 for embeddings?**
<details><summary>Answer</summary>

float32 halves memory and is precise enough for similarity search; keep float64 for numerically sensitive calculations.

</details>

**144. Why is numpy fast?**
<details><summary>Answer</summary>

Typed values stored contiguously, with loops in compiled C instead of the interpreter.

</details>

**145. State the broadcasting rule.**
<details><summary>Answer</summary>

Compare shapes from the right; each pair must be equal or contain a 1; missing dimensions count as 1.

</details>

**146. What does axis=0 mean in a sum?**
<details><summary>Answer</summary>

Sum down the rows: the row axis disappears and you get one value per column.

</details>

**147. How do you find the 5 most similar embeddings?**
<details><summary>Answer</summary>

Normalise, compute `docs @ q`, then take the top 5 with argsort or argpartition.

</details>

**148. Why subtract the max in softmax?**
<details><summary>Answer</summary>

softmax is unchanged by a constant shift, and it prevents exp overflow.

</details>

**149. What is a pandas left join?**
<details><summary>Answer</summary>

`pd.merge(a, b, on="id", how="left")`: every left row kept, NaN where nothing matched, repeated for multiple matches.

</details>

**150. What changed in pandas 3 about copies?**
<details><summary>Answer</summary>

Copy-on-Write is default: any selection behaves like a copy, so changing it never changes the original DataFrame.

</details>

## After the cards
> **In one line:** turn misses into practice.
>
> **Picture:** a coach circling the drills you fumbled.

Missed a card? Re-read that section of the day note, then solve one problem from that day's practice set. Weak areas are collected in [weak spots](weak-spots.md); the full plan is in the [revision plan](revision-plan.md).
