# Python Day 6: Modules, Packages, venv, pip and pyproject.toml

**Goal:** organise Python code into modules and packages the way you organise Java into classes and packages, understand what `import` really does, and learn the project tooling a Java developer needs: virtual environments (a per-project dependency folder), pip (the installer), requirements files, and `pyproject.toml` (the Python `pom.xml`). Every shell command and config file for venv, pip and packaging is **shown, not run**: nothing is installed or downloaded.

**Facts used today (from official docs, read without saving):**
- **Python tutorial, Modules:** a module is a `.py` file; a module's code runs once, on first import, and is cached in `sys.modules`; a package is a directory, usually with `__init__.py`; `python -m pkg` runs `pkg/__main__.py`; `sys.path` lists the folders searched for imports.
- **Python docs, venv:** `python3 -m venv DIR` creates a virtual environment with its own `site-packages`; inside it `sys.prefix` differs from `sys.base_prefix`; activating only changes PATH for the shell.
- **Python Packaging User Guide, Writing your pyproject.toml:** a `pyproject.toml` can hold four tables: `[build-system]` (strongly recommended; names the build backend), `[project]` (name, version, dependencies, requires-python, optional dependencies, scripts), `[dependency-groups]` (development-only groups such as test and lint) and `[tool]` (settings for tools like mypy); `license` is an SPDX expression such as `"MIT"`. The guide also documents a `pylock.toml` lock file format.
- **Python docs, tomllib:** since Python 3.11 the standard library can read (not write) TOML.

**How this note was verified:** every Python block was run with python3 (standard library only); blocks that build packages write only inside a `tempfile.TemporaryDirectory()` that they delete. Bash blocks are marked `# not run` and were not executed; TOML and text files are shown for reading. Every Java equivalent was compiled with JDK 21.

**Read this with:** [Cloud Day 1](../cloud-devops/day-01-linux-essentials.md) for how builds and environments fit into delivery.

## 1. A module is a file; import brings it in
> **In one line:** every .py file is a module; import runs it once and gives you its names.
>
> **Picture:** a toolbox on a shelf: the first time you need it you carry it over and open it; after that it stays open on the bench.

Java imports only make names visible; the class loads lazily. Python `import` actually **runs** the module file the first time and caches the module object in `sys.modules`. The forms: `import math` (use `math.sqrt`), `from math import sqrt` (use `sqrt`), `import numpy as np` (an alias, which Java does not have).

**Python:**

```python
import math
from math import sqrt as root
from collections import Counter
import sys
print(math.sqrt(16), root(25), Counter("aab")["a"])
print("math" in sys.modules, type(math).__name__, math.__name__)
import math as m2
print(m2 is math)          # the cached module object
```

**Output:**

```text
4.0 5.0 2
True module math
True
```

**Java equivalent:**

```java
// import java.util.Map; makes a name visible; nothing runs until a class is used // the Java idea
double r = Math.sqrt(16); // java.lang is imported automatically
Map<String, Integer> counts = new HashMap<>(); // from java.util.*
System.out.println(r + " " + counts.isEmpty()); // 4.0 true
```

## 2. Packages: folders of modules
> **In one line:** a package is a directory of modules, usually with an __init__.py that runs when the package is imported.
>
> **Picture:** a filing cabinet (package) with drawers (sub-packages) and folders (modules).

This block builds a tiny package in a temporary folder, adds the folder to `sys.path` (the Python classpath) and imports it. Notice that `__init__.py` runs once, and that a relative import (`from .money import fmt`) refers to a sibling module, like same-package access in Java.

**Python:**

```python
import sys, tempfile, pathlib, importlib
with tempfile.TemporaryDirectory() as d:
    pkg = pathlib.Path(d) / "shop"
    (pkg / "billing").mkdir(parents=True)
    (pkg / "__init__.py").write_text('print("init shop")\nVERSION = "1.0"\n')
    (pkg / "billing" / "__init__.py").write_text("")
    (pkg / "billing" / "money.py").write_text("def fmt(x):\n    return f'Rs {x:,.2f}'\n")
    (pkg / "billing" / "invoice.py").write_text("from .money import fmt\ndef total(items):\n    return fmt(sum(items))\n")
    sys.path.insert(0, d)
    import shop
    from shop.billing.invoice import total
    import shop.billing.money
    print(shop.VERSION, total([1200, 34.5]))
    print(sorted(k for k in sys.modules if k.startswith("shop")))
    sys.path.remove(d)
```

**Output:**

```text
init shop
1.0 Rs 1,234.50
['shop', 'shop.billing', 'shop.billing.invoice', 'shop.billing.money']
```

**Java equivalent:**

```java
// File shop/billing/Invoice.java starts with: package shop.billing; // folders match packages
// and uses: import static shop.billing.Money.fmt; // a static import, like from .money import fmt
static String fmt(double x) { return String.format("Rs %,.2f", x); } // Money.fmt
static String total(double... items) { return fmt(Arrays.stream(items).sum()); } // Invoice.total
```

## 3. sys.path: the Python classpath
> **In one line:** Python finds modules by searching the folders in sys.path in order: the script folder first, then the standard library, then site-packages.
>
> **Picture:** a list of shops you visit in order until one has the item.

A file named like a standard module (for example your own `random.py` next to your script) shadows the real one, a classic beginner bug. Java has the same idea with classpath order, but packages with reversed domain names make clashes rare.

**Python:**

```python
import sys, json
print(type(sys.path).__name__, len(sys.path) > 0)
print(json.__file__.endswith("json/__init__.py"))
print(sys.prefix == sys.base_prefix)    # True means: not inside a virtual environment
```

**Output:**

```text
list True
True
True
```

**Java equivalent:**

```java
String cp = System.getProperty("java.class.path"); // the classpath string
System.out.println(cp != null); // true
```

## 4. What runs on import, and the main guard again
> **In one line:** top-level code in a module runs on first import, so keep it to definitions and guard scripts with if __name__ == "__main__".
>
> **Picture:** a shop that should only open its doors when the owner arrives, not every time a delivery truck checks the address.

When imported, `__name__` is the module's dotted name; when run directly, it is `"__main__"`. Side effects at import time (connecting to a database, reading big files) slow every importer and make tests painful; put them in functions.

**Python:**

```python
import sys, tempfile, pathlib
with tempfile.TemporaryDirectory() as d:
    p = pathlib.Path(d) / "tool.py"
    p.write_text("print('module name:', __name__)\nif __name__ == '__main__':\n    print('running as a script')\n")
    sys.path.insert(0, d)
    import tool
    import tool          # second import: nothing printed, cached
    sys.path.remove(d)
```

**Output:**

```text
module name: tool
```

**Java equivalent:**

```java
// Java runs static initialisers once, when the class is first used. // the closest idea
static int loads = 0; // counts initialisations
static { loads++; } // a static block runs once per class load
```

## 5. Public names, __all__ and underscores
> **In one line:** there is no public keyword: names without a leading underscore are public by convention, and __all__ lists what from x import * exports.
>
> **Picture:** a shop window: the items on display (public) versus the stock room (underscore).

`from module import *` is discouraged because it hides where names come from. `__all__` documents the public API. A leading underscore marks internal helpers.

**Python:**

```python
import sys, tempfile, pathlib
with tempfile.TemporaryDirectory() as d:
    (pathlib.Path(d) / "api.py").write_text("__all__ = ['area']\ndef area(r):\n    return 3 * r * r\ndef _helper():\n    return 'internal'\ndef other():\n    return 'not exported'\n")
    sys.path.insert(0, d)
    ns = {}
    exec("from api import *", ns)
    print(sorted(k for k in ns if not k.startswith("__")))
    import api
    print(api._helper(), api.other())     # still reachable: only a convention
    sys.path.remove(d)
```

**Output:**

```text
['area']
internal not exported
```

**Java equivalent:**

```java
// Java: public, package-private and private are enforced by the compiler. // the difference
public static int area(int r) { return 3 * r * r; } // exported
private static String helper() { return "internal"; } // hidden
```

## 6. Circular imports
> **In one line:** two modules that import each other at the top can fail with a partially initialised module; move the import into a function or restructure.
>
> **Picture:** two people each waiting for the other to go through the door first.

Java resolves circular class references at compile time, so cycles are legal there. In Python, module A starts running, imports B, B imports A, and gets A half-built, without the names defined later in A. Fixes: move shared code to a third module, import inside the function that needs it, or import the module (not the name).

**Python:**

```python
import sys, tempfile, pathlib
with tempfile.TemporaryDirectory() as d:
    root = pathlib.Path(d)
    (root / "a_mod.py").write_text("from b_mod import b_func\ndef a_func():\n    return 'a'\n")
    (root / "b_mod.py").write_text("from a_mod import a_func\ndef b_func():\n    return 'b'\n")
    sys.path.insert(0, d)
    try:
        import a_mod
    except ImportError as e:
        print("ImportError:", str(e).split(" (")[0])
    (root / "b_mod.py").write_text("def b_func():\n    from a_mod import a_func\n    return 'b+' + a_func()\n")
    for k in ["a_mod", "b_mod"]:
        sys.modules.pop(k, None)
    import a_mod, b_mod
    print(b_mod.b_func())
    sys.path.remove(d)
```

**Output:**

```text
ImportError: cannot import name 'a_func' from partially initialized module 'a_mod'
b+a
```

**Java equivalent:**

```java
// In Java two classes may reference each other freely: // compile-time linking
static class A { static String a() { return "a" + B.b(); } } // A uses B
static class B { static String b() { return "b"; } static String useA() { return A.a(); } } // B uses A
```

## 7. The standard library a Java developer reaches for
> **In one line:** Python ships "batteries included": most everyday Java libraries have a standard-library cousin.
>
> **Picture:** a furnished flat: the kitchen already has pans, you only buy special ones.

| Need | Python module | Java equivalent |
|---|---|---|
| dates and times | datetime, zoneinfo | java.time |
| JSON | json | Jackson (library) |
| regular expressions | re | java.util.regex |
| paths and files | pathlib, shutil | java.nio.file |
| logging | logging | SLF4J with Logback (library) |
| command-line arguments | argparse | picocli (library) |
| unit tests | unittest (pytest is third-party) | JUnit (library) |
| threads and pools | threading, concurrent.futures | java.util.concurrent |
| async I/O | asyncio | CompletableFuture, virtual threads |
| HTTP client | urllib.request (requests and httpx are third-party) | java.net.http.HttpClient |
| exact decimals | decimal, fractions | BigDecimal |
| statistics | statistics | none built in |
| running commands | subprocess | ProcessBuilder |
| TOML reading | tomllib (3.11+) | none built in |
| SQLite | sqlite3 | JDBC plus a driver |

## 8. Running packages and reading arguments
> **In one line:** python -m pkg runs a package's __main__.py, and argparse turns command-line arguments into an object.
>
> **Picture:** a front door (the __main__ module) and a receptionist who checks the visitor's form (argparse).

`python -m http.server` and `python -m venv` are standard-library tools run this way. argparse gives typed options, defaults and `--help` for free. Here the arguments are passed as a list so the block runs without a real command line.

**Python:**

```python
import argparse
p = argparse.ArgumentParser(prog="report", description="Make a sales report")
p.add_argument("region")
p.add_argument("--days", type=int, default=7)
p.add_argument("--verbose", action="store_true")
args = p.parse_args(["south", "--days", "30"])
print(args.region, args.days, args.verbose)
print(p.format_usage().strip())
```

**Output:**

```text
south 30 False
usage: report [-h] [--days DAYS] [--verbose] region
```

**Java equivalent:**

```java
public static void main(String[] args) { // parse by hand without a library
    String region = args.length > 0 ? args[0] : "south"; // the positional argument
    int days = 7; boolean verbose = false; // defaults
    for (int i = 1; i < args.length; i++) { if (args[i].equals("--days")) days = Integer.parseInt(args[++i]); else if (args[i].equals("--verbose")) verbose = true; } // options
    System.out.println(region + " " + days + " " + verbose); // south 30 false
} // end main
```

## 9. Virtual environments: a dependency folder per project
> **In one line:** a venv is a folder with its own Python and site-packages, so two projects can use different library versions; Maven gets the same effect with a shared ~/.m2 cache plus per-project classpaths.
>
> **Picture:** each project gets its own toolbox instead of everyone sharing one messy garage.

Without a venv, `pip install` writes into one shared place, and project A upgrading a library can break project B. Many Linux distributions now block that on the system Python ("externally managed environment"), which is a strong hint to use a venv. These commands are **shown, not run**:

```bash
# not run: creates folders and changes the shell; shown for learning only
python3 -m venv .venv                  # create the environment in the folder .venv
source .venv/bin/activate              # Linux and macOS: put .venv/bin first on PATH
# .venv\Scripts\activate              # Windows PowerShell equivalent
python -c "import sys; print(sys.prefix)"   # now points inside .venv
deactivate                             # back to the normal PATH
rm -rf .venv                           # a venv is disposable: delete and recreate any time
```

You can check from code whether you are inside a venv, and this part runs:

```python
import sys
in_venv = sys.prefix != sys.base_prefix
print("inside a virtual environment:", in_venv)
```

**Output:**

```text
inside a virtual environment: False
```

Java comparison:

```java
// Maven keeps one cache (~/.m2) but builds a separate classpath per project, so versions never clash. // the Java idea
// The JDK itself is chosen per project with JAVA_HOME or a toolchain, like choosing which python3 creates the venv. // version per project
String javaHome = System.getProperty("java.home"); // the running JDK
System.out.println(javaHome != null); // true
```

## 10. pip: installing packages
> **In one line:** pip installs packages from PyPI (the Python Maven Central) into the active environment.
>
> **Picture:** a delivery van that only delivers to the toolbox you are standing next to.

```bash
# not run: these commands download and install packages
python -m pip install requests                 # newest version from PyPI
python -m pip install "fastapi>=0.110,<1"      # a version range
python -m pip install -r requirements.txt      # everything listed in a file
python -m pip install -e .                     # editable install of the current project
python -m pip list                             # what is installed
python -m pip freeze > requirements.txt        # exact versions, a poor man's lock file
python -m pip uninstall requests               # remove a package
```

Use `python -m pip` rather than plain `pip`, so pip belongs to the same Python you are running. Version specifiers compared with Maven:

| Python specifier | Meaning | Maven equivalent |
|---|---|---|
| ==2.1.0 | exactly this version | 2.1.0 (a soft requirement in Maven) or [2.1.0] |
| >=2.1 | this or newer | [2.1,) |
| >=2.1,<3 | from 2.1 up to but not including 3 | [2.1,3) |
| ~=2.1 | compatible release: >=2.1 and <3.0 | [2.1,3.0) |
| ~=2.1.4 | >=2.1.4 and <2.2 | [2.1.4,2.2) |
| !=2.2.0 | anything except 2.2.0 | no direct equivalent |

## 11. pyproject.toml: the Python pom.xml
> **In one line:** one TOML file names the project, its dependencies, the Python versions it supports, its command-line scripts and the build backend.
>
> **Picture:** a pom.xml written in a friendlier notation.

Below is a small `pyproject.toml` for an AI service. It is shown as text, not built. The Python block after it parses the same text with the standard-library `tomllib`, which runs without installing anything.

**Python:**

```python
import tomllib
text = """
[build-system]
requires = ["hatchling"]
build-backend = "hatchling.build"

[project]
name = "doc-assistant"
version = "0.3.0"
description = "Answer questions over internal documents"
requires-python = ">=3.12"
license = "MIT"
dependencies = [
  "fastapi>=0.110",
  "httpx>=0.27",
  "pydantic>=2",
]

[project.optional-dependencies]
ml = ["numpy>=2", "pandas>=2"]

[project.scripts]
doc-assistant = "doc_assistant.cli:main"

[dependency-groups]
test = ["pytest>=8"]
lint = ["ruff", "mypy"]

[tool.pytest.ini_options]
testpaths = ["tests"]
"""
cfg = tomllib.loads(text)
proj = cfg["project"]
print(proj["name"], proj["version"], proj["requires-python"])
print([d.split(">")[0] for d in proj["dependencies"]])
print(cfg["build-system"]["build-backend"], list(cfg["dependency-groups"]))
```

**Output:**

```text
doc-assistant 0.3.0 >=3.12
['fastapi', 'httpx', 'pydantic']
hatchling.build ['test', 'lint']
```

**Java equivalent:**

```java
// The same facts in a pom.xml: // a comparison
// groupId and artifactId and version  ->  [project] name and version // identity
// dependencies with scope compile      ->  [project] dependencies // runtime libraries
// dependencies with scope test         ->  [dependency-groups] test // dev only
// maven-compiler-plugin release 21     ->  requires-python // language level
// maven-jar-plugin Main-Class          ->  [project.scripts] // entry point
String artifact = "doc-assistant"; // the name
System.out.println(artifact); // doc-assistant
```

## 12. Project layout: src layout versus Maven layout
> **In one line:** the recommended Python layout puts the package under src/ and tests beside it, much like Maven's src/main and src/test.
>
> **Picture:** two houses with the same rooms, just labelled differently.

```text
doc-assistant/                      java equivalent
  pyproject.toml                    pom.xml
  README.md                         README.md
  src/
    doc_assistant/                  src/main/java/com/acme/docassistant/
      __init__.py
      api.py                        ApiController.java
      retrieval.py                  RetrievalService.java
      cli.py                        Main.java
  tests/                            src/test/java/...
    test_retrieval.py               RetrievalServiceTest.java
  .venv/                            (no equivalent; ~/.m2 is shared)
```

Project names use dashes (`doc-assistant`); import names use underscores (`doc_assistant`) because a dash is not valid in a Python identifier.

## 13. Lock files and modern tools
> **In one line:** requirements files pin what pip installs; tools such as pip-tools, Poetry and uv add proper lock files and faster resolution.
>
> **Picture:** a shopping list (pyproject) versus the till receipt with exact brands and sizes (lock file).

| Tool or file | What it does | Java analogy |
|---|---|---|
| requirements.txt | a flat list of pins, often from pip freeze | a hand-maintained list of exact versions |
| pip-tools (pip-compile) | turns loose requirements into a fully pinned file | dependency locking plugins |
| Poetry | project manager with its own lock file | Gradle with lock files |
| uv | a fast installer and project manager with a lock file | Maven plus a resolver, much faster |
| pylock.toml | a standard lock file format described in the packaging guide | no single Java standard |
| wheel (.whl) | a built, installable package archive | a JAR |
| sdist (.tar.gz) | a source archive that may need building | a sources JAR that must be compiled |
| PyPI | the public package index | Maven Central |

```bash
# not run: examples of the tools above; each downloads packages
pip-compile requirements.in -o requirements.txt     # pip-tools: pin everything
uv venv && uv pip install -r requirements.txt      # uv: create a venv and install fast
uv lock                                             # uv: write a lock file for the project
python -m build                                     # build a wheel and sdist into dist/
```

## 14. Reading installed package metadata
> **In one line:** importlib.metadata reports which distributions are installed and their versions, without importing them.
>
> **Picture:** reading the labels on the boxes in the store room without opening them.

This is how a program checks a library version at run time (Java: `Package.getImplementationVersion()` or a properties file in the JAR). A package that is not installed raises `PackageNotFoundError`.

**Python:**

```python
from importlib import metadata
try:
    metadata.version("surely-not-installed-xyz")
except metadata.PackageNotFoundError as e:
    print("PackageNotFoundError:", e)
import sys
print(sys.version_info >= (3, 11), sys.version_info[:2] >= (3, 12))
```

**Output:**

```text
PackageNotFoundError: No package metadata was found for surely-not-installed-xyz
True True
```

**Java equivalent:**

```java
String v = Runtime.version().feature() + ""; // the Java version, like sys.version_info
System.out.println(Integer.parseInt(v) >= 21); // true on JDK 21
```

## 15. Inside CPython: import checks a cache, then finds, loads and runs the file once
> **In one line:** import first looks in sys.modules; on a miss it asks each finder on sys.meta_path for a spec, creates a module object, runs the file's code inside it, and caches it, so the module body runs only once per process.
>
> **Picture:** a library that checks the shelf of books already on loan to you before ordering one from the warehouse.

This is why module-level code is a singleton in practice and why a second `import` is almost free. The block below is a simple equivalent written with a dict as the "file system": `my_import` follows the same steps (cache, find, create, register, execute). Registering the module in the cache *before* running its code is what lets circular imports work at all (see the dry run).

| Step | Cost |
|---|---|
| `import m` when already imported | O(1) dict lookup in `sys.modules` |
| first import | search each `sys.path` entry, read or reuse the cached `.pyc`, run the module body |
| `from m import x` | an import plus one attribute read; it copies the binding |
| `importlib.reload(m)` | runs the body again in the same module object |

**Python:**

```python
import types
FILES = {"config": "print('  running config body')\nDEBUG = True\n", "app": "import_ = None\nprint('  running app body')\n"}
CACHE = {}
def my_import(name):
    if name in CACHE:
        return CACHE[name]
    if name not in FILES:
        raise ModuleNotFoundError(name)
    module = types.ModuleType(name)
    CACHE[name] = module
    exec(FILES[name], module.__dict__)
    return module
print("first import:")
c1 = my_import("config")
print("second import:")
c2 = my_import("config")
print(c1 is c2, c1.DEBUG)
try:
    my_import("missing")
except ModuleNotFoundError as e:
    print("ModuleNotFoundError:", e)
```

**Output:**

```text
first import:
  running config body
second import:
True True
ModuleNotFoundError: missing
```

**Java equivalent:**

```java
// Java: a class is loaded and its static initialiser runs once per class loader
static class Config { static final boolean DEBUG; static { System.out.println("  running config body"); DEBUG = true; } } // runs on first use only
static void demo() { System.out.println(Config.DEBUG + " " + Config.DEBUG); } // the body prints once
```

## 16. Inside CPython: a real finder and loader on sys.meta_path
> **In one line:** the import machinery is pluggable: a finder answers "can you provide this module?" with a spec, and a loader runs its code; packaging tools, zip imports and test frameworks use the same hook.
>
> **Picture:** adding a new supplier to the library's list of warehouses.

Java's equivalent is a custom `ClassLoader`. The block registers a finder that serves modules from a dictionary of source strings and then uses the ordinary `import` statement, so everything after the setup is the real machinery. The same finder is reused in the dry runs below.

**Python:**

```python
import sys, importlib.abc, importlib.util
SOURCES = {}
class DictFinder(importlib.abc.MetaPathFinder, importlib.abc.Loader):
    def find_spec(self, name, path, target=None):
        return importlib.util.spec_from_loader(name, self) if name in SOURCES else None
    def exec_module(self, module):
        exec(SOURCES[module.__name__], module.__dict__)
sys.meta_path.insert(0, DictFinder())
SOURCES["greet"] = "def hello(name):\n    return 'hello ' + name\n"
import greet
print(greet.hello("asha"), greet.__spec__.loader.__class__.__name__, "greet" in sys.modules)
print([type(f).__name__ for f in sys.meta_path][:4])
```

**Output:**

```text
hello asha DictFinder True
['DictFinder', 'type', 'type', 'type']
```

**Java equivalent:**

```java
ClassLoader loader = new ClassLoader(ClassLoader.getSystemClassLoader()) {}; // a custom loader delegates to its parent first
System.out.println(loader.getParent() == ClassLoader.getSystemClassLoader()); // true
```

## 17. Dry runs: a circular import, the sys.path search and reload
> **In one line:** three traces run through the real import machinery with modules served from memory.
>
> **Picture:** following a relay race baton from runner to runner.

**Dry run 1: a imports b, and b imports a back**

`a` is registered in `sys.modules` before its body runs, so when `b` imports `a` it gets the half-finished module: names defined above the `import b` line exist, later ones do not yet.

| module | moment | what it sees |
|---|---|---|
| a | start | - |
| b | sees a.X | 1, a.Y: missing |
| a | end | X and Y defined |
| main | after import a | a.Y = 2 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import sys, importlib.abc, importlib.util
SOURCES = {}
class DictFinder(importlib.abc.MetaPathFinder, importlib.abc.Loader):
    def find_spec(self, name, path, target=None):
        return importlib.util.spec_from_loader(name, self) if name in SOURCES else None
    def exec_module(self, module):
        exec(SOURCES[module.__name__], module.__dict__)
sys.meta_path.insert(0, DictFinder())
SOURCES["a"] = "print('a ; start ; -')\nX = 1\nimport b\nY = 2\nprint('a ; end ; X and Y defined')\n"
SOURCES["b"] = "import a\nprint('b ; sees a.X ; ' + str(getattr(a, 'X', 'missing')) + ', a.Y: ' + str(getattr(a, 'Y', 'missing')))\n"
import a
print(f"main ; after import a ; a.Y = {a.Y}")
```

**Output:**

```text
a ; start ; -
b ; sees a.X ; 1, a.Y: missing
a ; end ; X and Y defined
main ; after import a ; a.Y = 2
```

**Dry run 2: which sys.path entry provides a module**

Entries are searched in order and the first match wins, like the classpath. A local file named like a standard module shadows it.

| statement | found in | note |
|---|---|---|
| import app | /project | ok |
| import json | /project | shadows the standard library! |
| import requests | /project/.venv/lib/site-packages | ok |
| import os | /usr/lib/python3.13 | ok |
| import numpy | nowhere | ModuleNotFoundError |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
path = ["/project", "/project/.venv/lib/site-packages", "/usr/lib/python3.13"]
disk = {"/project": {"app", "json"}, "/project/.venv/lib/site-packages": {"requests", "app"}, "/usr/lib/python3.13": {"json", "os"}}
for name in ("app", "json", "requests", "os", "numpy"):
    hit = next((p for p in path if name in disk[p]), None)
    print(f"import {name} ; {hit or 'nowhere'} ; {'shadows the standard library!' if name == 'json' and hit == '/project' else ('ModuleNotFoundError' if hit is None else 'ok')}")
```

**Output:**

```text
import app ; /project ; ok
import json ; /project ; shadows the standard library!
import requests ; /project/.venv/lib/site-packages ; ok
import os ; /usr/lib/python3.13 ; ok
import numpy ; nowhere ; ModuleNotFoundError
```

**Dry run 3: import twice, then reload**

The body runs on the first import and on every `importlib.reload`, never on a plain second import. Names bound with `from m import x` keep the old object after a reload.

| statement | times the body ran | value seen |
|---|---|---|
| import counter | 1 | 1 |
| import counter again | 1 | 1 |
| importlib.reload(counter) | 2 | module 2, copied name 1 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import sys, importlib.abc, importlib.util
SOURCES = {}
class DictFinder(importlib.abc.MetaPathFinder, importlib.abc.Loader):
    def find_spec(self, name, path, target=None):
        return importlib.util.spec_from_loader(name, self) if name in SOURCES else None
    def exec_module(self, module):
        exec(SOURCES[module.__name__], module.__dict__)
sys.meta_path.insert(0, DictFinder())
import importlib
SOURCES["counter"] = "import builtins\nbuiltins.RUNS = getattr(builtins, 'RUNS', 0) + 1\nVALUE = builtins.RUNS\n"
import builtins
import counter
print(f"import counter ; {builtins.RUNS} ; {counter.VALUE}")
import counter
print(f"import counter again ; {builtins.RUNS} ; {counter.VALUE}")
from counter import VALUE
importlib.reload(counter)
print(f"importlib.reload(counter) ; {builtins.RUNS} ; module {counter.VALUE}, copied name {VALUE}")
```

**Output:**

```text
import counter ; 1 ; 1
import counter again ; 1 ; 1
importlib.reload(counter) ; 2 ; module 2, copied name 1
```

```java
// Java has no reload; a new ClassLoader must load the class again, giving a different Class object
Class<?> a = String.class, b = Class.forName("java.lang.String"); // same loader, same class
System.out.println(a == b); // true
```

## 18. More corners of modules and packaging
> **In one line:** eight details that cause "works on my machine" bugs.
>
> **Picture:** the labels on the back of a shipping container.

**__name__ is "__main__" only for the file you run**

Imported modules see their own name; that is what the main guard tests.

```python
import sys, importlib.abc, importlib.util
SOURCES = {}
class DictFinder(importlib.abc.MetaPathFinder, importlib.abc.Loader):
    def find_spec(self, name, path, target=None):
        return importlib.util.spec_from_loader(name, self) if name in SOURCES else None
    def exec_module(self, module):
        exec(SOURCES[module.__name__], module.__dict__)
sys.meta_path.insert(0, DictFinder())
SOURCES["tool"] = "WHO = __name__\n"
import tool
print(__name__, tool.WHO)
```

**Output:**

```text
__main__ tool
```

**from m import * respects __all__**

Only the listed names are copied; without `__all__`, names starting with `_` are skipped.

```python
import sys, importlib.abc, importlib.util
SOURCES = {}
class DictFinder(importlib.abc.MetaPathFinder, importlib.abc.Loader):
    def find_spec(self, name, path, target=None):
        return importlib.util.spec_from_loader(name, self) if name in SOURCES else None
    def exec_module(self, module):
        exec(SOURCES[module.__name__], module.__dict__)
sys.meta_path.insert(0, DictFinder())
SOURCES["shapes"] = "__all__ = ['area']\ndef area(r): return 3 * r * r\ndef helper(): pass\n"
from shapes import *
print("area" in dir(), "helper" in dir())
```

**Output:**

```text
True False
```

**importlib.import_module loads by a string name**

Like `Class.forName`, for plugins chosen at run time.

```python
import importlib
mod = importlib.import_module("json")
print(mod.dumps({"plugin": "json"}), importlib.import_module("os.path").basename("/a/b.txt"))
```

**Output:**

```text
{"plugin": "json"} b.txt
```

**Compiled bytecode is cached per interpreter version**

`__pycache__/module.cpython-313.pyc` lets the next import skip compiling; the tag changes with the version.

```python
import sys, importlib.util
print(sys.implementation.cache_tag, importlib.util.cache_from_source("/app/util.py"))
```

**Output:**

```text
cpython-313 /app/__pycache__/util.cpython-313.pyc
```

**python -m puts the current folder on sys.path; python path/to/file.py puts the file's folder**

This explains imports that work one way and fail the other.

```python
import subprocess, sys
r = subprocess.run([sys.executable, "-c", "import sys; print(repr(sys.path[0]))"], capture_output=True, text=True)
print("with -c the first entry is", r.stdout.strip())
```

**Output:**

```text
with -c the first entry is ''
```

**Relative imports only work inside a package**

`from . import x` in a script run directly fails because it has no parent package.

```python
import subprocess, sys
r = subprocess.run([sys.executable, "-c", "from . import x"], capture_output=True, text=True)
print(r.stderr.strip().splitlines()[-1])
```

**Output:**

```text
ImportError: attempted relative import with no known parent package
```

**Standard-library modules have a known list**

`sys.stdlib_module_names` helps you avoid naming your file `json.py` or `random.py`.

```python
import sys
print(all(m in sys.stdlib_module_names for m in ("json", "random", "asyncio")), "requests" in sys.stdlib_module_names)
```

**Output:**

```text
True False
```

**A module object is just a namespace you can inspect**

`vars(module)` is its dict; `module.__file__` shows where it came from (built-ins have none).

```python
import json, sys
print(type(json).__name__, json.__name__, hasattr(sys, "__file__"), "dumps" in vars(json))
```

**Output:**

```text
module json False True
```

**Java equivalent of loading by name:**

```java
Class<?> cls = Class.forName("java.util.ArrayList"); // load a class from a string
Object list = cls.getDeclaredConstructor().newInstance(); // create an instance reflectively
System.out.println(list.getClass().getSimpleName()); // ArrayList
```

## 19. Java habits that bite with modules and packaging
> **In one line:** the Java packaging reflexes that go wrong in Python.
>
> **Picture:** bringing a power plug from another country.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| one class per file | modules can hold many classes and functions | group related code in one module |
| deep package trees com.acme.x.y | long imports, no benefit | flat, short package names |
| global ~/.m2 is safe | global pip installs clash | one venv per project |
| import only declares names | import runs the module | no side effects at module top level |
| circular references are fine | circular imports can fail | restructure or import inside functions |
| naming a file Random.java is fine | random.py shadows the standard module | avoid standard module names |
| mvn dependency:tree | pip has no built-in tree | pip show, or a tool such as pipdeptree |
| test scope dependencies | one dependency list by default | [dependency-groups] or optional dependencies |
| public static void main | any module can be a script | if __name__ == "__main__" and [project.scripts] |
| dashes are fine in artifactId | dashes are not valid in import names | project-name on PyPI, project_name in code |
| pip install in CI without pins | tomorrow's build differs | pin with a lock file |
| sudo for installs | breaks the system Python | venv, never sudo pip |

## 20. Scenarios: what would you do?
> **In one line:** twenty packaging and module situations.
>
> **Picture:** a checklist before moving a project to a new laptop.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | Two projects need different FastAPI versions | a venv per project | separate Maven projects |
| 2 | A teammate cannot reproduce your bug | share a lock file or pip freeze output | share the exact pom and dependency tree |
| 3 | A module prints on import | move the code under the main guard or into a function | remove side effects from static blocks |
| 4 | ImportError: partially initialized module | break the circular import | not an issue in Java |
| 5 | Your random.py breaks the standard random | rename the file | avoid clashing class names |
| 6 | Ship a CLI command with the package | [project.scripts] | an executable JAR with Main-Class |
| 7 | Test-only dependencies | [dependency-groups] test | <scope>test</scope> |
| 8 | Support only Python 3.12 and newer | requires-python = ">=3.12" | maven.compiler.release |
| 9 | Optional heavy ML libraries | [project.optional-dependencies] ml | optional dependencies or profiles |
| 10 | Install your own project while editing it | pip install -e . | mvn install, then depend on the snapshot |
| 11 | Check a library version at run time | importlib.metadata.version | Package.getImplementationVersion |
| 12 | CI must be fast and reproducible | a lock file and a cached venv or uv | cached ~/.m2 and pinned versions |
| 13 | import json returns your own file | rename the local json.py (it shadows the standard library) | a duplicate class on the classpath |
| 14 | A name imported from a module is None or missing at start-up | break the circular import or import inside the function | static initialisation order problems |
| 15 | A config change is not picked up in a long-running process | restart; importlib.reload is for experiments only | class reloading tools |
| 16 | A script works with python -m pkg.tool but not python pkg/tool.py | run modules with -m from the project root | running classes with the right classpath |
| 17 | Plugins are chosen from a config file | importlib.import_module(name) | Class.forName plus reflection |
| 18 | from m import x shows an old value after m changes it | import m and read m.x | copying a static field into a local |
| 19 | Startup is slow because of heavy imports | import lazily inside the functions that need them | lazy holder classes |
| 20 | Need to know if a name is a standard module | check sys.stdlib_module_names | checking the JDK module list |

## 21. Interview questions on today
> **In one line:** packaging questions come up in every Python backend interview.
>
> **Picture:** a quick check before boarding.

**Q1. What happens when you import a module twice?**

<details><summary>Answer</summary>

The first import runs the module and caches it in sys.modules; later imports return the cached module without running it again.

</details>

**Q2. What is a virtual environment and why use one?**

<details><summary>Answer</summary>

A folder with its own interpreter link and site-packages, so each project has isolated dependency versions and you never modify the system Python.

</details>

**Q3. What is __init__.py for?**

<details><summary>Answer</summary>

It marks a directory as a regular package and runs when the package is imported; it can expose the package API.

</details>

**Q4. requirements.txt versus pyproject.toml?**

<details><summary>Answer</summary>

pyproject.toml declares the project and its abstract dependencies; requirements.txt (or a lock file) pins exact versions for a reproducible environment.

</details>

**Q5. How do you fix a circular import?**

<details><summary>Answer</summary>

Move shared code to a third module, import inside the function that needs it, or import the module rather than names from it.

</details>

**Q6. What does ~=2.1 mean?**

<details><summary>Answer</summary>

Compatible release: at least 2.1 and below 3.0.

</details>

**Q7. Why python -m pip instead of pip?**

<details><summary>Answer</summary>

It guarantees pip runs with the same interpreter, so packages land in the environment you expect.

</details>

**Q8. What is a wheel?**

<details><summary>Answer</summary>

A built distribution archive (.whl) that installs without a build step, the Python counterpart of a JAR.

</details>

## 22. What to practise next
> **In one line:** solve the Day 6 set, then iterators, generators and decorators.
>
> **Picture:** pack the toolbox, label it, then start the real work.

Practice set: [Day 6 practice problems](day-06-practice-problems.md). Previous: [Day 5](day-05-errors-files-context-managers.md). Next: [Day 7: iterators, generators and decorators](day-07-iterators-generators-decorators.md). Track index: [INDEX](INDEX.md).
