# Python for Java Developers: Master Sheet

**Goal:** the whole ten-day bridge on a few pages: every Java idea with its Python equivalent, the cost to remember and the trap to avoid. Print it or keep it open while coding.

**Verified:** facts come from the day notes, which were checked against the official Python, packaging, FastAPI, NumPy and pandas documentation; the one runnable block below was run with python3.

## Day 1: syntax and types
> **In one line:** same ideas, fewer symbols, values carry the types.
>
> **Picture:** the same city with different street signs.

| Java | Python | Remember |
|---|---|---|
| int x = 5; | x = 5 | no declared type; hints optional |
| long overflow | int never overflows | numpy ints do overflow |
| a / b on ints | a // b floors | / always gives float |
| % sign of dividend | % sign of divisor | -7 % 2 == 1 |
| && or ! | and or not | return operands |
| cond ? a : b | a if cond else b | reads left to right |
| String.format | f"{x:.2f}" | expressions inside braces |
| null | None | test with is None |
| Math.round | round() | banker's rounding |
| main method | if __name__ == "__main__": | plus a main() function |

## Day 2: collections
> **In one line:** four built-ins cover nearly everything.
>
> **Picture:** a toolbox with four drawers.

| Java | Python | Remember |
|---|---|---|
| ArrayList | list | append O(1), insert(0) O(n) |
| HashMap | dict | keeps insertion order |
| HashSet | set | empty set is set() |
| record or Pair | tuple | immutable, hashable |
| ArrayDeque | collections.deque | popleft O(1) |
| PriorityQueue | heapq on a list | min-heap; negate for max |
| TreeMap | sorted list plus bisect | or sortedcontainers (third-party) |
| groupingBy counting | Counter | most_common(k) |
| computeIfAbsent | defaultdict | or setdefault |
| subList view | slice copy | a[i:j] copies |

## Day 3: functions
> **In one line:** functions are values; comprehensions replace most streams.
>
> **Picture:** a kitchen where every tool can be handed around.

| Java | Python | Remember |
|---|---|---|
| overloads | default and keyword arguments | defaults evaluated once |
| varargs | *args | a tuple |
| Map options | **kwargs | a dict |
| lambda with block body | lambda: one expression | use def for more |
| stream filter map | list comprehension | [f(x) for x in xs if p(x)] |
| Collectors.toMap | dict comprehension | {k: v for ...} |
| effectively final capture | closures with nonlocal | late binding trap |
| memo HashMap | functools.cache | hashable arguments |
| reduce | functools.reduce | prefer sum, max, any, all |

## Day 4: OOP
> **In one line:** less ceremony, more conventions.
>
> **Picture:** the same building with fewer locked doors.

| Java | Python | Remember |
|---|---|---|
| constructor | __init__(self) | self is explicit |
| private | _name convention | not enforced |
| record | @dataclass(frozen=True) | eq, hash, repr |
| toString | __repr__ and __str__ | repr for developers |
| equals hashCode | __eq__ and __hash__ | define both |
| compareTo | __lt__ or order=True | functools.total_ordering |
| getter | @property | call sites unchanged |
| interface | abc.ABC or typing.Protocol | Protocol is structural |
| static factory | @classmethod | works with subclasses |
| operator overloading (none) | __add__, __matmul__ ... | return NotImplemented for unknown types |

## Day 5: errors and files
> **In one line:** unchecked exceptions and with blocks.
>
> **Picture:** a workshop with a safety rule on every machine.

| Java | Python | Remember |
|---|---|---|
| try catch finally | try except else finally | else runs when no error |
| checked exceptions | none | document what you raise |
| new X(msg, cause) | raise X(msg) from e | keeps the chain |
| try-with-resources | with | __enter__ and __exit__ |
| AutoCloseable | contextlib.contextmanager | yield in try finally |
| Files.readAllLines | pathlib.Path.read_text | encoding="utf-8" |
| BufferedReader lines | for line in f | lazy |
| Jackson | json module | dumps and loads |
| OpenCSV | csv module | newline="" when writing |

## Day 6: modules and packaging
> **In one line:** files are modules, folders are packages, venvs isolate.
>
> **Picture:** a library with one shelf per project.

| Java | Python | Remember |
|---|---|---|
| package | folder with modules | __init__.py optional but common |
| import a class | from pkg.mod import Name | module runs once |
| pom.xml | pyproject.toml | [project] dependencies |
| Maven local repo | venv | one per project |
| mvn install | pip install -e . | inside the venv only |
| version ranges | specifiers ~= >= == | ~=1.4 means >=1.4,<2 |
| lock file | pylock.toml or tool locks | reproducible installs |
| circular dependency | circular import | move shared code out |

## Day 7: iterators, generators, decorators
> **In one line:** laziness and wrapping without frameworks.
>
> **Picture:** a conveyor belt and gift wrap.

| Java | Python | Remember |
|---|---|---|
| Iterator hasNext next | __iter__ and __next__ | StopIteration ends |
| Stream.generate | generator with yield | single-use |
| Stream.limit | itertools.islice | lazy |
| flatMap | yield from or chain | flatten lazily |
| AOP advice | decorator | f = deco(f) |
| annotation with args | decorator factory | three nested defs |
| proxy keeps name | functools.wraps | always use it |

## Day 8: typing and testing
> **In one line:** hints for tools, tests for truth.
>
> **Picture:** a sign on the door plus a guard who checks.

| Java | Python | Remember |
|---|---|---|
| List<Integer> | list[int] | not enforced at run time |
| @Nullable T | Optional[T], or T union None | written with the bar operator in 3.10+ |
| generic class | class Box[T] (3.12+) or TypeVar | checker only |
| interface | Protocol | structural |
| javac errors | mypy or pyright | run in CI |
| JUnit class | unittest.TestCase | standard library |
| JUnit 5 style | pytest with plain assert | third-party |
| @ParameterizedTest | pytest.mark.parametrize or subTest | one case per input |
| Mockito | unittest.mock | patch where looked up |

## Day 9: async and FastAPI
> **In one line:** one thread, many waiting tasks; Spring ideas in decorator form.
>
> **Picture:** one waiter serving many tables.

| Java | Python | Remember |
|---|---|---|
| CompletableFuture | coroutine plus Task | nothing runs until awaited |
| allOf | gather or TaskGroup | TaskGroup cancels siblings |
| orTimeout | asyncio.timeout | 3.11+ |
| Semaphore | asyncio.Semaphore | limit concurrent calls |
| BlockingQueue | asyncio.Queue | not thread-safe |
| blocking call | asyncio.to_thread | never time.sleep in async |
| @RestController | FastAPI app with @app.get | fastapi dev or fastapi run |
| @Valid DTO | Pydantic model | 422 on bad input |
| @Autowired | Depends | per request, cached |
| Swagger UI | /docs | from /openapi.json |

## Day 10: numpy and pandas
> **In one line:** arrays and tables instead of loops.
>
> **Picture:** a spreadsheet driven by code.

| Java | Python | Remember |
|---|---|---|
| double[] | np.ndarray | typed, contiguous |
| nested loops | vectorised ops | loops run in C |
| no equivalent | broadcasting | trailing dims equal or 1 |
| loop dot product | a @ b | cosine after normalising |
| Math.exp overflow | subtract max in softmax | stable |
| new Random(42) | np.random.default_rng(42) | reproducible |
| List of records | DataFrame | columns are Series |
| groupingBy | df.groupby().agg() | count, mean, max |
| HashMap join | pd.merge(how="left") | NaN for no match |
| null checks | isna, fillna, ffill | NaN != NaN |
| subList view | pandas 3 Copy-on-Write | selections act as copies |

## Ten-second self-test
> **In one line:** run this and explain every value.
>
> **Picture:** a pocket mirror before the meeting.

```python
from collections import Counter
print(-7 // 2, round(2.5), bool("0"), [x * x for x in range(4) if x % 2], Counter("abca").most_common(1), [1, 2][::-1])
```

**Output:**

```text
-4 2 True [1, 9] [('a', 2)] [2, 1]
```

Back to the [revision plan](revision-plan.md).
