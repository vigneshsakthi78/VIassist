# Python Day 5: Errors, Files and Context Managers

**Goal:** handle errors the Python way (try, except, else, finally, raise, custom exceptions and chaining, EAFP), read and write text, CSV and JSON files with `open` and `pathlib`, and write context managers, the Python version of try-with-resources.

**Facts used today (from official docs, read without saving):**
- **Python tutorial, Errors and Exceptions:** the `else` clause of a try runs only if no exception was raised; `finally` always runs; `raise ... from exc` sets the cause, shown as "The above exception was the direct cause"; since 3.11, `ExceptionGroup` and `except*` handle several exceptions at once.
- **Python docs, Built-in Exceptions:** user exceptions should derive from `Exception`, not `BaseException`; `KeyboardInterrupt` and `SystemExit` derive from `BaseException` so `except Exception` does not swallow them; `OSError` is the base of `FileNotFoundError` and `PermissionError`.
- **Python docs, open() and pathlib:** text mode decodes with an encoding that defaults to the locale, so pass `encoding="utf-8"` explicitly; `Path.read_text` and `Path.write_text` open and close the file for you.
- **Python docs, contextlib and the with statement:** `with` calls `__enter__` and `__exit__`; if `__exit__` returns a true value the exception is suppressed; `@contextmanager` builds a context manager from a generator; `ExitStack` manages a dynamic number of them.
- **Python docs, csv and json:** open CSV files with `newline=""`; `json.dumps` and `json.loads` convert between Python objects and JSON text.

**How this note was verified:** every Python block was run with python3 and its real output is shown. File examples write only inside a `tempfile.TemporaryDirectory()`, which the block itself deletes at the end. Every Java equivalent was compiled with JDK 21.

**Read this with:** [Backend Day 1](../backend/day-01-sql-basics.md) for where file and JSON handling shows up in services.

## 1. try, except, else, finally
> **In one line:** except is catch, finally is finally, and else runs only when the try block raised nothing.
>
> **Picture:** a safety net (except), a "well done" sticker for a clean jump (else), and a mat you always roll up afterwards (finally).

Put only the risky line inside `try`; code that should run only on success goes in `else`, so its own errors are not caught by mistake. Java has no `else` on try.

**Python:**

```python
def divide(a, b):
    try:
        q = a / b
    except ZeroDivisionError as e:
        print("error:", e)
        return None
    else:
        print("ok:", q)
        return q
    finally:
        print("finally runs either way")
divide(6, 3)
divide(1, 0)
```

**Output:**

```text
ok: 2.0
finally runs either way
error: division by zero
finally runs either way
```

**Java equivalent:**

```java
static Double divide(double a, double b) { // Java version
    try { // risky part
        if (b == 0) throw new ArithmeticException("division by zero"); // doubles do not throw on their own
        double q = a / b; System.out.println("ok: " + q); return q; // success path inside try
    } catch (ArithmeticException e) { // like except
        System.out.println("error: " + e.getMessage()); return null; // failure path
    } finally { System.out.println("finally runs either way"); } // always
} // end divide
```

## 2. The exception map from Java to Python
> **In one line:** most Java exceptions have a close Python cousin, and Python has no checked exceptions.
>
> **Picture:** a phrasebook for the same complaints in two languages.

| Java | Python | Typical cause |
|---|---|---|
| IllegalArgumentException | ValueError | right type, bad value: int("x") |
| ClassCastException, wrong type | TypeError | "a" + 1, calling with wrong arguments |
| NullPointerException | AttributeError on None, or TypeError | None.upper() |
| ArrayIndexOutOfBoundsException | IndexError | a[10] on a short list |
| map.get returns null (no exception) | KeyError | d["missing"] |
| ArithmeticException | ZeroDivisionError | 1 / 0 (also 1.0 / 0, unlike Java doubles) |
| IOException | OSError | disk and network problems |
| FileNotFoundException | FileNotFoundError | open("nope.txt") |
| UnsupportedOperationException | NotImplementedError | an unfinished method |
| IllegalStateException | RuntimeError (or a custom class) | wrong order of calls |
| StackOverflowError | RecursionError | deep recursion |
| NoSuchElementException from an iterator | StopIteration | next() on an empty iterator |

Python has no `throws` clause and no checked exceptions: any function can raise anything, so read the docs and test the failure paths.

## 3. raise, custom exceptions and chaining
> **In one line:** raise throws; a custom exception is a small class that extends Exception; raise ... from keeps the original cause.
>
> **Picture:** a complaint form that staples the original receipt to it.

Define a small hierarchy for your domain, like Java custom exceptions. Use `raise NewError(...) from e` when translating a low-level error, like `new ServiceException(msg, cause)`. `raise` alone inside `except` re-raises the current exception unchanged.

**Python:**

```python
class AppError(Exception):
    """Base for this app's errors."""
class NotFound(AppError):
    def __init__(self, key):
        super().__init__(f"no item {key!r}")
        self.key = key
def load(key, store):
    try:
        return store[key]
    except KeyError as e:
        raise NotFound(key) from e
try:
    load("x", {})
except AppError as e:
    print(type(e).__name__, e, e.key, type(e.__cause__).__name__)
```

**Output:**

```text
NotFound no item 'x' x KeyError
```

**Java equivalent:**

```java
class AppError extends RuntimeException { AppError(String m, Throwable c) { super(m, c); } } // unchecked base
class NotFound extends AppError { // a specific error
    final String key; // extra data
    NotFound(String key, Throwable cause) { super("no item '" + key + "'", cause); this.key = key; } // keep the cause
} // end NotFound
```

## 4. Catching several types and the order of except blocks
> **In one line:** except (A, B) catches either; the first matching block wins, so put specific types before general ones.
>
> **Picture:** a row of sieves from fine to coarse; if the coarse one is first, nothing reaches the fine ones.

`except Exception` catches almost everything but not `KeyboardInterrupt` or `SystemExit`. A bare `except:` catches even those; avoid it. Catch the narrowest type you can handle.

**Python:**

```python
def parse(s):
    try:
        return 10 // int(s)
    except (ValueError, ZeroDivisionError) as e:
        return f"bad input: {type(e).__name__}"
    except Exception as e:
        return f"unexpected: {e}"
print(parse("5"), parse("x"), parse("0"), parse(None))
print(issubclass(KeyboardInterrupt, Exception), issubclass(FileNotFoundError, OSError))
```

**Output:**

```text
2 bad input: ValueError bad input: ZeroDivisionError unexpected: int() argument must be a string, a bytes-like object or a real number, not 'NoneType'
False True
```

**Java equivalent:**

```java
static String parse(String s) { // multi-catch
    try { return String.valueOf(10 / Integer.parseInt(s)); } // risky
    catch (NumberFormatException | ArithmeticException e) { return "bad input: " + e.getClass().getSimpleName(); } // either type
    catch (Exception e) { return "unexpected: " + e; } // general last
} // end parse
```

## 5. EAFP versus LBYL
> **In one line:** Python prefers "easier to ask forgiveness than permission": try the operation and handle the exception, instead of checking first.
>
> **Picture:** walking through a door and apologising if it was private, instead of reading every sign first.

Java style checks first (look before you leap): `if (map.containsKey(k))`. Python style tries and catches `KeyError`. EAFP avoids race conditions (a file deleted between the check and the open) and double lookups. Use LBYL when failure is common and exceptions would be slow, or when the check is clearer.

**Python:**

```python
config = {"port": "8080"}
# LBYL
if "port" in config and config["port"].isdigit():
    print(int(config["port"]))
# EAFP
try:
    print(int(config["timeout"]))
except (KeyError, ValueError):
    print("using default timeout 30")
```

**Output:**

```text
8080
using default timeout 30
```

**Java equivalent:**

```java
Map<String, String> config = Map.of("port", "8080"); // settings
String t = config.get("timeout"); // Java style: check for null first
System.out.println(t == null ? "using default timeout 30" : t); // LBYL is the Java habit
```

## 6. Tracebacks and logging an exception
> **In one line:** the traceback module formats the stack trace; logging.exception logs it with the message.
>
> **Picture:** a black box recorder you read after the crash.

`traceback.format_exc()` returns the current trace as text (Java: `e.printStackTrace()` or a logger with the exception). In services, use `logging.exception("msg")` inside `except` to include the trace automatically.

**Python:**

```python
import traceback, logging, io
def inner(): return {}["k"]
def outer(): return inner()
try:
    outer()
except KeyError:
    lines = traceback.format_exc().strip().splitlines()
    print(lines[0]); print(lines[-1])
buf = io.StringIO()
logging.basicConfig(stream=buf, level=logging.INFO, format="%(levelname)s %(message)s")
try:
    1 / 0
except ZeroDivisionError:
    logging.exception("division failed")
print(buf.getvalue().splitlines()[0], "| trace lines:", len(buf.getvalue().splitlines()) > 2)
```

**Output:**

```text
Traceback (most recent call last):
KeyError: 'k'
ERROR division failed | trace lines: True
```

**Java equivalent:**

```java
static final java.util.logging.Logger LOG = java.util.logging.Logger.getLogger("app"); // a JDK logger
static void demo() { // a caller
    try { int x = 1 / 0; } // throws
    catch (ArithmeticException e) { LOG.log(java.util.logging.Level.SEVERE, "division failed", e); } // logs message plus trace
} // end demo
```

## 7. Exception groups (3.11+)
> **In one line:** ExceptionGroup carries several exceptions at once, and except* handles each kind separately.
>
> **Picture:** one envelope with several complaint letters, each routed to its own desk.

Concurrent code (Day 9 `asyncio.TaskGroup`) can fail in several places at once. Java has `addSuppressed` for a similar but simpler idea.

**Python:**

```python
def run_all():
    raise ExceptionGroup("batch failed", [ValueError("bad row 3"), KeyError("id"), ValueError("bad row 9")])
try:
    run_all()
except* ValueError as g:
    print("value errors:", [str(e) for e in g.exceptions])
except* KeyError as g:
    print("key errors:", len(g.exceptions))
```

**Output:**

```text
value errors: ['bad row 3', 'bad row 9']
key errors: 1
```

**Java equivalent:**

```java
Exception main = new Exception("batch failed"); // one exception
main.addSuppressed(new IllegalArgumentException("bad row 3")); // attach others
main.addSuppressed(new IllegalArgumentException("bad row 9")); // attach more
System.out.println(main.getSuppressed().length); // 2
```

## 8. Reading and writing text files
> **In one line:** open(path, mode, encoding="utf-8") inside with; iterate the file to read line by line.
>
> **Picture:** borrowing a library book: the with block checks it out and returns it automatically.

Modes: `"r"` read, `"w"` overwrite, `"a"` append, `"x"` create only, add `"b"` for bytes. Iterating a file yields lines with their `\n`; use `rstrip("\n")`. Always pass `encoding="utf-8"` because the default depends on the machine.

**Python:**

```python
import tempfile, os
with tempfile.TemporaryDirectory() as d:
    path = os.path.join(d, "notes.txt")
    with open(path, "w", encoding="utf-8") as f:
        f.write("first line\n")
        f.writelines(["second\n", "third\n"])
    with open(path, "a", encoding="utf-8") as f:
        print("fourth", file=f)
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            print(n, line.rstrip("\n"))
    with open(path, encoding="utf-8") as f:
        print(f.read().count("\n"), f.closed)
    print(f.closed)
```

**Output:**

```text
1 first line
2 second
3 third
4 fourth
4 False
True
```

**Java equivalent:**

```java
Path dir = Files.createTempDirectory("notes"); // a scratch folder
Path path = dir.resolve("notes.txt"); // the file
Files.writeString(path, "first line\nsecond\nthird\n"); // write, UTF-8 by default since JDK 18
Files.writeString(path, "fourth\n", StandardOpenOption.APPEND); // append
try (BufferedReader r = Files.newBufferedReader(path)) { // try-with-resources, like with
    String line; int n = 0; // counters
    while ((line = r.readLine()) != null) System.out.println(++n + " " + line); // line by line
} // closed here
Files.delete(path); Files.delete(dir); // clean up
```

## 9. pathlib: paths as objects
> **In one line:** pathlib.Path joins with /, reads and writes in one call, and lists files with glob; it is java.nio.file.Path.
>
> **Picture:** a GPS address object instead of a hand-written street string.

`Path("a") / "b" / "c.txt"` joins portably. `.name`, `.stem`, `.suffix`, `.parent` split a path. `read_text`, `write_text`, `exists`, `mkdir(parents=True, exist_ok=True)`, `glob("*.csv")` and `iterdir()` cover most needs.

**Python:**

```python
from pathlib import Path
import tempfile
with tempfile.TemporaryDirectory() as d:
    root = Path(d)
    (root / "data" / "2026").mkdir(parents=True, exist_ok=True)
    p = root / "data" / "2026" / "sales.csv"
    p.write_text("a,b\n1,2\n", encoding="utf-8")
    (root / "data" / "readme.md").write_text("hi", encoding="utf-8")
    print(p.name, p.stem, p.suffix, p.parent.name, p.exists())
    print(p.read_text(encoding="utf-8").splitlines())
    print(sorted(x.name for x in (root / "data").rglob("*.*")))
```

**Output:**

```text
sales.csv sales .csv 2026 True
['a,b', '1,2']
['readme.md', 'sales.csv']
```

**Java equivalent:**

```java
Path root = Files.createTempDirectory("pl"); // scratch folder
Path p = root.resolve("data").resolve("2026").resolve("sales.csv"); // like root / "data" / ...
Files.createDirectories(p.getParent()); // mkdir(parents=True, exist_ok=True)
Files.writeString(p, "a,b\n1,2\n"); // write_text
System.out.println(p.getFileName() + " " + p.getParent().getFileName() + " " + Files.exists(p)); // parts
try (Stream<Path> s = Files.walk(root)) { System.out.println(s.filter(Files::isRegularFile).count()); } // like rglob
```

## 10. CSV and JSON with the standard library
> **In one line:** csv handles quotes and commas inside fields; json converts dicts and lists to text and back.
>
> **Picture:** a customs officer who knows the exact rules for packing and unpacking each crate.

Never split CSV lines on `","` yourself: a quoted field can contain commas. `csv.DictReader` yields one dict per row. `json.loads` turns JSON into dicts, lists, str, int, float, bool and None; `json.dumps(obj, indent=2, sort_keys=True)` writes it. Java usually needs a library (Jackson, OpenCSV) for both.

**Python:**

```python
import csv, io, json
text = 'name,city,amount\n"Rao, K",Chennai,120\nMeena,Pune,80\n'
rows = list(csv.DictReader(io.StringIO(text)))
print(rows[0]["name"], sum(int(r["amount"]) for r in rows))
print(text.splitlines()[1].split(","))       # naive split breaks the name
out = io.StringIO()
w = csv.writer(out, lineterminator="\n")
w.writerow(["id", "note"]); w.writerow([1, 'says "hi", then leaves'])
print(out.getvalue(), end="")
doc = json.loads('{"user": {"id": 7, "tags": ["a", "b"], "active": true, "manager": null}}')
print(doc["user"]["tags"], doc["user"]["active"], doc["user"]["manager"])
print(json.dumps({"b": 1, "a": [1, 2]}, sort_keys=True))
```

**Output:**

```text
Rao, K 200
['"Rao', ' K"', 'Chennai', '120']
id,note
1,"says ""hi"", then leaves"
['a', 'b'] True None
{"a": [1, 2], "b": 1}
```

**Java equivalent:**

```java
String line = "\"Rao, K\",Chennai,120"; // a quoted CSV field
System.out.println(Arrays.toString(line.split(","))); // naive split breaks it into 4 parts
// Real Java code uses a library such as Jackson for JSON and a CSV parser for CSV; the JDK has neither built in.
Map<String, Object> doc = Map.of("b", 1, "a", List.of(1, 2)); // a JSON-like map
System.out.println(doc.get("a")); // [1, 2]
```

## 11. Context managers: with is try-with-resources
> **In one line:** any object with __enter__ and __exit__ works in a with block; __exit__ always runs and can decide whether to swallow the exception.
>
> **Picture:** a hotel key card: the room unlocks on entry and locks itself when you leave, even if you leave in a hurry.

`__enter__` returns the object bound by `as`. `__exit__(exc_type, exc, tb)` receives the exception (or three Nones). Returning `True` suppresses it; returning `False` or `None` lets it propagate. Java `AutoCloseable.close()` cannot suppress the exception.

**Python:**

```python
class Resource:
    def __init__(self, name):
        self.name = name
    def __enter__(self):
        print("open", self.name)
        return self
    def __exit__(self, exc_type, exc, tb):
        print("close", self.name, "error:", exc_type.__name__ if exc_type else None)
        return exc_type is KeyError       # swallow only KeyError
with Resource("db") as r:
    print("using", r.name)
with Resource("cache"):
    {}["missing"]
print("KeyError was suppressed")
try:
    with Resource("file"):
        1 / 0
except ZeroDivisionError:
    print("ZeroDivisionError propagated")
```

**Output:**

```text
open db
using db
close db error: None
open cache
close cache error: KeyError
KeyError was suppressed
open file
close file error: ZeroDivisionError
ZeroDivisionError propagated
```

**Java equivalent:**

```java
static class Resource implements AutoCloseable { // try-with-resources needs AutoCloseable
    final String name; Resource(String n) { name = n; System.out.println("open " + n); } // open on creation
    @Override public void close() { System.out.println("close " + name); } // always called
} // end Resource
static void demo() { // a caller
    try (Resource r = new Resource("db")) { System.out.println("using " + r.name); } // closed automatically
} // end demo
```

## 12. contextlib: @contextmanager, suppress and ExitStack
> **In one line:** @contextmanager turns a generator with one yield into a context manager; suppress ignores chosen exceptions; ExitStack handles a variable number of resources.
>
> **Picture:** a sandwich: the code before yield is the top slice, your block is the filling, the code after is the bottom slice.

Put cleanup after `yield` inside `try`/`finally` so it runs on errors too. `ExitStack` is like a list of try-with-resources whose length you only know at run time.

**Python:**

```python
from contextlib import contextmanager, suppress, ExitStack
@contextmanager
def tag(name):
    print(f"<{name}>")
    try:
        yield name
    finally:
        print(f"</{name}>")
with tag("b") as t:
    print("bold text in", t)
with suppress(FileNotFoundError):
    open("not-here.txt")
print("missing file ignored")
with ExitStack() as stack:
    names = [stack.enter_context(tag(n)) for n in ["html", "body"]]
    print("inside", names)
```

**Output:**

```text
<b>
bold text in b
</b>
missing file ignored
<html>
<body>
inside ['html', 'body']
</body>
</html>
```

**Java equivalent:**

```java
static void demo() throws Exception { // several resources in one try
    try (AutoCloseable a = () -> System.out.println("</html>"); AutoCloseable b = () -> System.out.println("</body>")) { // closed in reverse order
        System.out.println("inside"); // the block
    } // b closes first, then a
} // end demo
```

## 13. A practical context manager: rollback on error
> **In one line:** a with block can snapshot state on entry and restore it if the block fails, like a database transaction.
>
> **Picture:** a "save game" point: if you lose, you reload from it.

This pattern appears in tests (temporary settings), in-memory caches and database sessions (`with session.begin():` in SQLAlchemy). Java Spring's `@Transactional` hides the same idea behind a proxy.

**Python:**

```python
class Transaction:
    def __init__(self, db):
        self.db = db
    def __enter__(self):
        self.snapshot = dict(self.db)
        return self.db
    def __exit__(self, exc_type, exc, tb):
        if exc_type:
            self.db.clear(); self.db.update(self.snapshot)
            print("rolled back:", exc)
        return exc_type is ValueError
db = {"a": 1}
with Transaction(db) as t:
    t["b"] = 2
with Transaction(db) as t:
    t["c"] = 3
    raise ValueError("bad value")
print(db)
```

**Output:**

```text
rolled back: bad value
{'a': 1, 'b': 2}
```

**Java equivalent:**

```java
static void transfer(Map<String, Integer> db, Runnable work) { // manual snapshot and restore
    Map<String, Integer> snapshot = new HashMap<>(db); // save point
    try { work.run(); } // the block
    catch (IllegalArgumentException e) { db.clear(); db.putAll(snapshot); System.out.println("rolled back: " + e.getMessage()); } // restore
} // end transfer
```

## 14. bytes versus str and encoding errors
> **In one line:** str is text, bytes is raw data; encode turns text into bytes and decode does the reverse with a named encoding.
>
> **Picture:** a letter (str) and the envelope of Morse code it was sent as (bytes).

Java `String` and `byte[]` with `getBytes(UTF_8)` and `new String(bytes, UTF_8)` are the same idea. Decoding with the wrong encoding raises `UnicodeDecodeError`; `errors="replace"` keeps going with a placeholder.

**Python:**

```python
s = "naïve ₹"
b = s.encode("utf-8")
print(b, len(s), len(b))
print(b.decode("utf-8"))
try:
    b.decode("ascii")
except UnicodeDecodeError as e:
    print("UnicodeDecodeError at byte", e.start)
print(b.decode("ascii", errors="replace"))
```

**Output:**

```text
b'na\xc3\xafve \xe2\x82\xb9' 7 10
naïve ₹
UnicodeDecodeError at byte 2
na��ve ���
```

**Java equivalent:**

```java
String s = "naïve ₹"; // text
byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8); // encode
System.out.println(s.length() + " " + b.length); // 7 10
System.out.println(new String(b, java.nio.charset.StandardCharsets.UTF_8)); // decode
```

## 15. assert
> **In one line:** assert checks an invariant and raises AssertionError; python -O removes asserts, so never use them for input validation.
>
> **Picture:** a smoke alarm you can unplug: great for catching mistakes, useless as a lock.

Java assertions are off by default (`-ea` turns them on); Python assertions are on by default (`-O` turns them off). Use `raise ValueError` for checks that must always run.

**Python:**

```python
def mean(xs):
    assert len(xs) > 0, "mean of empty list"
    return sum(xs) / len(xs)
print(mean([1, 2, 3]))
try:
    mean([])
except AssertionError as e:
    print("AssertionError:", e)
```

**Output:**

```text
2.0
AssertionError: mean of empty list
```

**Java equivalent:**

```java
static double mean(int[] xs) { // Java asserts need -ea
    assert xs.length > 0 : "mean of empty list"; // skipped unless enabled
    return Arrays.stream(xs).average().orElseThrow(); // throws on empty anyway
} // end mean
```

## 16. Inside CPython: what with really does
> **In one line:** a with block is a fixed expansion: call __enter__, run the body, and always call __exit__ with the exception (or three Nones); if __exit__ returns True the exception is swallowed.
>
> **Picture:** a hotel check-in desk that always runs check-out, and can decide to forgive damage.

The language reference defines `with` as roughly the code below. Java's try-with-resources has the same shape (`close()` in a hidden `finally`, suppressed exceptions attached), except that Python's `__exit__` can *swallow* an exception by returning True, which `contextlib.suppress` uses. Cost: two extra method calls; nothing else.

**Python:**

```python
class Resource:
    def __init__(self, name, swallow=False): self.name, self.swallow = name, swallow
    def __enter__(self):
        print("enter", self.name); return self
    def __exit__(self, exc_type, exc, tb):
        print("exit", self.name, exc_type.__name__ if exc_type else None)
        return self.swallow
def manual_with(mgr, body):
    value = mgr.__enter__()
    try:
        body(value)
    except BaseException as e:
        if not mgr.__exit__(type(e), e, e.__traceback__):
            raise
    else:
        mgr.__exit__(None, None, None)
def ok(r): print("body uses", r.name)
def boom(r): raise ValueError("bad row")
manual_with(Resource("db"), ok)
manual_with(Resource("quiet", swallow=True), boom)
try:
    with Resource("real"):
        boom(None)
except ValueError as e:
    print("propagated:", e)
```

**Output:**

```text
enter db
body uses db
exit db None
enter quiet
exit quiet ValueError
enter real
exit real ValueError
propagated: bad row
```

**Java equivalent:**

```java
static class Res implements AutoCloseable { // close() is Java's __exit__
    final String name; Res(String n) { name = n; System.out.println("enter " + n); } // the constructor plays __enter__
    public void close() { System.out.println("exit " + name); } // always runs; cannot swallow the exception
}
static void demo() { try (Res r = new Res("db")) { System.out.println("body uses " + r.name); } } // enter db, body uses db, exit db
```

## 17. Inside CPython: how except clauses are matched, and exception chaining
> **In one line:** except clauses are tested top to bottom with isinstance against the exception class hierarchy; raising inside except sets __context__, and raise ... from sets __cause__.
>
> **Picture:** a sorting office where each parcel goes to the first counter whose label fits, and every new parcel carries a note about the one that caused it.

The hierarchy matters: `except Exception` catches `ValueError` because `ValueError` is a subclass, so put specific clauses first (Java refuses to compile the wrong order; Python silently never reaches the later clause). The code walks the MRO of a few exceptions and shows both kinds of chaining.

| Clause | Catches |
|---|---|
| `except KeyError` | only KeyError (and subclasses) |
| `except LookupError` | KeyError and IndexError |
| `except Exception` | almost everything, but not KeyboardInterrupt or SystemExit |
| `except BaseException` | everything; rarely right |

**Python:**

```python
for exc in (KeyError, IndexError, ZeroDivisionError, KeyboardInterrupt):
    print(exc.__name__, [c.__name__ for c in exc.__mro__[1:-1]])
def handler(exc):
    try:
        raise exc
    except LookupError:
        return "LookupError clause"
    except Exception:
        return "Exception clause"
print(handler(KeyError("k")), "|", handler(ZeroDivisionError()))
try:
    try:
        {}["id"]
    except KeyError as e:
        raise ValueError("bad config") from e
except ValueError as e:
    print(repr(e.__cause__), e.__suppress_context__)
try:
    try:
        1 / 0
    except ZeroDivisionError:
        raise RuntimeError("while handling")
except RuntimeError as e:
    print(repr(e.__context__), e.__cause__)
```

**Output:**

```text
KeyError ['LookupError', 'Exception', 'BaseException']
IndexError ['LookupError', 'Exception', 'BaseException']
ZeroDivisionError ['ArithmeticError', 'Exception', 'BaseException']
KeyboardInterrupt ['BaseException']
LookupError clause | Exception clause
KeyError('id') True
ZeroDivisionError('division by zero') None
```

**Java equivalent:**

```java
try { // Java: the cause is passed to the constructor
    try { Map.of().get("id").toString(); } catch (NullPointerException e) { throw new IllegalStateException("bad config", e); } // explicit chaining
} catch (IllegalStateException e) { System.out.println(e.getCause().getClass().getSimpleName()); } // NullPointerException
```

## 18. Dry runs: try with finally, return overriding and ExitStack
> **In one line:** three traces of control flow that surprise Java developers.
>
> **Picture:** tracing a river through all its branches.

**Dry run 1: which blocks run for each outcome**

The `else` block runs only when the `try` body did not raise; `finally` always runs.

| outcome | blocks executed |
|---|---|
| ok | try -> else -> finally |
| raise | try -> except -> finally |
| return | try -> (return value captured) -> finally runs before leaving |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
def run(action):
    path = []
    try:
        path.append("try")
        if action == "raise":
            raise ValueError
        if action == "return":
            return path + ["(return)"]
    except ValueError:
        path.append("except")
    else:
        path.append("else")
    finally:
        path.append("finally")
    return path
for action in ("ok", "raise"):
    print(f"{action} ; {' -> '.join(run(action))}")
print(f"return ; try -> (return value captured) -> finally runs before leaving")
```

**Output:**

```text
ok ; try -> else -> finally
raise ; try -> except -> finally
return ; try -> (return value captured) -> finally runs before leaving
```

**Dry run 2: a return in finally wins**

A `return` inside `finally` replaces the pending return value and even swallows an exception (Python 3.14 warns about it; avoid it).

| call | result | meaning |
|---|---|---|
| f('return') | from finally | try value replaced |
| f('raise') | from finally | exception swallowed |
| g() | from try | finally without return keeps the value |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
def f(kind):
    try:
        if kind == "raise":
            raise ValueError("lost")
        return "from try"
    finally:
        if kind != "plain":
            return "from finally"
def g():
    try:
        return "from try"
    finally:
        pass
for kind in ("return", "raise"):
    print(f"f({kind!r}) ; {f(kind)} ; {'exception swallowed' if kind == 'raise' else 'try value replaced'}")
print(f"g() ; {g()} ; finally without return keeps the value")
```

**Output:**

```text
f('return') ; from finally ; try value replaced
f('raise') ; from finally ; exception swallowed
g() ; from try ; finally without return keeps the value
```

**Dry run 3: ExitStack closes in reverse order**

`contextlib.ExitStack` lets you open a variable number of resources; they close last-in, first-out, like nested try-with-resources.

| step | event |
|---|---|
| 1 | open a |
| 2 | open b |
| 3 | open c |
| 4 | work |
| 5 | close c |
| 6 | close b |
| 7 | close a |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
from contextlib import ExitStack, contextmanager
log = []
@contextmanager
def res(name):
    log.append("open " + name)
    try:
        yield name
    finally:
        log.append("close " + name)
with ExitStack() as stack:
    for n in ("a", "b", "c"):
        stack.enter_context(res(n))
    log.append("work")
for i, step in enumerate(log, 1):
    print(f"{i} ; {step}")
```

**Output:**

```text
1 ; open a
2 ; open b
3 ; open c
4 ; work
5 ; close c
6 ; close b
7 ; close a
```

```java
try (AutoCloseable a = () -> System.out.println("close a"); AutoCloseable b = () -> System.out.println("close b")) { // two resources
    System.out.println("work"); // body
} // prints work, close b, close a
```

## 19. More corners of errors and files
> **In one line:** eight details that matter in production code.
>
> **Picture:** the small switches on the back of a server.

**A bare except also catches KeyboardInterrupt**

Catch `Exception`, not everything.

```python
print(issubclass(KeyboardInterrupt, Exception), issubclass(KeyboardInterrupt, BaseException))
```

**Output:**

```text
False True
```

**Exception notes add context without wrapping (3.11+)**

`e.add_note(...)` attaches extra lines that appear in the traceback.

```python
try:
    try:
        int("x")
    except ValueError as e:
        e.add_note("while parsing row 7")
        raise
except ValueError as e:
    print(e, e.__notes__)
```

**Output:**

```text
invalid literal for int() with base 10: 'x' ['while parsing row 7']
```

**Opening a file without an encoding depends on the platform**

Always pass `encoding="utf-8"` for text files (Java's default became UTF-8 in JDK 18).

```python
import io
buf = io.BytesIO("naïve café".encode("utf-8"))
print(io.TextIOWrapper(buf, encoding="utf-8").read())
print("naïve".encode("utf-8"), "naïve".encode("latin-1"))
```

**Output:**

```text
naïve café
b'na\xc3\xafve' b'na\xefve'
```

**Text mode translates newlines**

Reading converts `\r\n` to `\n` by default; pass `newline=""` for the csv module.

```python
import io
print(repr(io.StringIO("a\r\nb\r\n", newline=None).read()), repr(io.StringIO("a\r\nb", newline="").read()))
```

**Output:**

```text
'a\nb\n' 'a\r\nb'
```

**Iterating a file reads line by line lazily**

Memory stays small even for huge files; `readlines()` loads everything.

```python
import io
f = io.StringIO("one\ntwo\nthree\n")
for n, line in enumerate(f, 1):
    print(n, line.rstrip("\n"))
```

**Output:**

```text
1 one
2 two
3 three
```

**json cannot encode sets, datetimes or Decimals by default**

Pass `default=` to convert them, like a Jackson serializer.

```python
import json, datetime, decimal
data = {"tags": {"b", "a"}, "at": datetime.date(2030, 1, 15), "price": decimal.Decimal("9.99")}
def enc(o):
    if isinstance(o, set): return sorted(o)
    if isinstance(o, (datetime.date, decimal.Decimal)): return str(o)
    raise TypeError(type(o))
print(json.dumps(data, default=enc, sort_keys=True))
```

**Output:**

```text
{"at": "2030-01-15", "price": "9.99", "tags": ["a", "b"]}
```

**pathlib joins with / and reads in one call**

No `Paths.get(...).resolve(...)` chains.

```python
from pathlib import PurePosixPath
p = PurePosixPath("/var/app") / "logs" / "app.log"
print(p, p.name, p.suffix, p.parent, p.with_suffix(".gz"))
```

**Output:**

```text
/var/app/logs/app.log app.log .log /var/app/logs /var/app/logs/app.gz
```

**assert disappears with python -O**

Never use assert to validate user input; raise an exception instead.

```python
import subprocess, sys
code = "assert False, 'checked'; print('assert skipped')"
r = subprocess.run([sys.executable, "-O", "-c", code], capture_output=True, text=True)
print(r.stdout.strip())
```

**Output:**

```text
assert skipped
```

**Java equivalent of the encoding rule:**

```java
byte[] bytes = "naïve café".getBytes(java.nio.charset.StandardCharsets.UTF_8); // always name the charset
System.out.println(new String(bytes, java.nio.charset.StandardCharsets.UTF_8).length()); // 10
```

## 20. Java habits that bite with errors and files
> **In one line:** old habits that cause leaks, silent failures or wrong text.
>
> **Picture:** locking the front door but leaving the window open.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| catch (Exception e) {} | bare except swallows Ctrl-C too | catch specific types; never bare except |
| checked exceptions remind you | nothing reminds you | read docs, test failure paths |
| new FileReader(path) and close() | forgetting close leaks handles | with open(...) |
| default UTF-8 (JDK 18+) | default encoding is the locale | encoding="utf-8" always |
| containsKey then get | double lookup | try d[k] except KeyError, or d.get |
| throw new X(msg, cause) | raise X(msg) loses the cause context label | raise X(msg) from e |
| split(",") for CSV | breaks on quoted commas | csv module |
| assert for validation | removed by -O | raise ValueError |
| e.printStackTrace() | print(e) shows only the message | logging.exception or traceback |
| return null on failure | callers forget to check None | raise a clear exception |
| 1.0 / 0 gives Infinity | ZeroDivisionError even for floats | catch it or check first |
| finally to close streams | works but noisy | context managers |

## 21. Scenarios: what would you do?
> **In one line:** twenty situations around errors and files.
>
> **Picture:** a fire drill: practise before the real alarm.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | Parse user input that may not be a number | try int(s) except ValueError | catch NumberFormatException |
| 2 | Translate a KeyError into a domain error | raise NotFound(k) from e | new NotFound(k, e) |
| 3 | Read a 2 GB log file | for line in open(...) streams line by line | BufferedReader.readLine loop |
| 4 | Write a report safely | write to a temp file, then os.replace | Files.move with ATOMIC_MOVE |
| 5 | Optional config file | with suppress(FileNotFoundError) | Files.exists check or catch |
| 6 | Quoted CSV with commas in names | csv.DictReader | a CSV library |
| 7 | Pretty JSON for a config dump | json.dumps(obj, indent=2, sort_keys=True) | Jackson with pretty printer |
| 8 | Several resources opened in a loop | ExitStack | nested try-with-resources |
| 9 | Restore state when a test fails midway | a context manager with rollback in __exit__ | try/finally or JUnit extensions |
| 10 | Log an unexpected error with trace | logging.exception("...") inside except | log.error("...", e) |
| 11 | Five parallel tasks fail in different ways | ExceptionGroup and except* | suppressed exceptions or CompletableFuture handling |
| 12 | Text with unknown encoding | decode with errors="replace" and log it | CharsetDecoder with REPLACE |
| 13 | Ctrl+C does not stop a script | replace bare except with except Exception | catch (Throwable t) |
| 14 | A finally block hides the real error | never return from finally | return in finally is also legal in Java and equally bad |
| 15 | The original error is lost when wrapping | raise NewError(...) from e | new Exception(msg, cause) |
| 16 | A CSV written on Windows has blank lines | open with newline="" | line separators handled by the writer |
| 17 | Text reads garbled on the server | pass encoding="utf-8" explicitly | relying on the default charset |
| 18 | Need to open a variable number of files safely | contextlib.ExitStack | nested try-with-resources |
| 19 | Input checks vanish in production | raise ValueError instead of assert | assert disabled by default in Java too |
| 20 | json.dumps fails on a datetime | default= converter or isoformat() | a Jackson JavaTimeModule |

## 22. Interview questions on today
> **In one line:** error-handling questions with crisp answers.
>
> **Picture:** a short drill with the fire marshal.

**Q1. What does else do in a try statement?**

<details><summary>Answer</summary>

It runs only when the try block raised no exception, before finally; it keeps success-only code out of the try.

</details>

**Q2. Why not use a bare except?**

<details><summary>Answer</summary>

It also catches KeyboardInterrupt and SystemExit and hides bugs; catch Exception or, better, specific types.

</details>

**Q3. What is EAFP?**

<details><summary>Answer</summary>

Easier to ask forgiveness than permission: try the operation and handle the exception, instead of checking preconditions first.

</details>

**Q4. How does with work?**

<details><summary>Answer</summary>

It calls __enter__, runs the block, and always calls __exit__ with any exception; a true return from __exit__ suppresses it.

</details>

**Q5. What does raise X from e do?**

<details><summary>Answer</summary>

Sets X.__cause__ = e so the traceback shows both, like passing a cause to a Java exception constructor.

</details>

**Q6. Why pass encoding="utf-8" to open?**

<details><summary>Answer</summary>

The default text encoding depends on the platform locale; being explicit makes files portable.

</details>

**Q7. Does Python have checked exceptions?**

<details><summary>Answer</summary>

No; nothing forces callers to handle or declare them.

</details>

**Q8. When would you write a context manager?**

<details><summary>Answer</summary>

For anything with setup and guaranteed cleanup: locks, connections, temporary settings, timers, transactions.

</details>

## 23. What to practise next
> **In one line:** solve the Day 5 set, then modules and packaging.
>
> **Picture:** test the smoke alarms before moving in.

Practice set: [Day 5 practice problems](day-05-practice-problems.md). Previous: [Day 4](day-04-oop-dataclasses-dunders.md). Next: [Day 6: modules, venv, pip and pyproject](day-06-modules-venv-pip-pyproject.md). Track index: [INDEX](INDEX.md).
