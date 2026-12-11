# Python Day 10: numpy and pandas Concepts for AI Work (with Pure-Python Versions That Run)

**Goal:** understand the two libraries every Python AI codebase imports first, numpy (fast typed arrays, vectorised maths, broadcasting) and pandas (tables called DataFrames with grouping, joins and missing-value handling), well enough to read and write them on the job. Neither library is installed here and nothing is downloaded, so every numpy and pandas block is **marked not run**; next to each one is a pure-Python version that runs, prints real output, and shows exactly what the library computes. The Java equivalent sits next to each idea too.

**Facts used today (from official docs, read without saving):**
- **NumPy manual (v2.5), Broadcasting:** shapes are compared from the trailing (rightmost) dimension leftwards; two dimensions are compatible when they are equal or one of them is 1; missing dimensions count as 1; otherwise NumPy raises `ValueError: operands could not be broadcast together`; broadcasting loops in C and avoids copying the smaller array.
- **NumPy manual, random generator:** `np.random.default_rng(seed)` is the recommended way to make reproducible random numbers.
- **NumPy manual, data types:** arrays have a fixed `dtype` such as `int64` or `float32`; fixed-size integer arithmetic can overflow and wrap, unlike Python's unlimited `int`.
- **pandas documentation (3.1.2) and the 3.0 release notes:** a DataFrame is a table of labelled columns (each a Series); since pandas 3.0, Copy-on-Write is the default, so any indexing result behaves as a copy (changing it never changes the original), and a dedicated `str` dtype is used for text columns by default.

**How this note was verified:** every pure-Python block was run with python3 (standard library only) and its real output is shown. numpy and pandas blocks start with `# not run` and were not executed; their comments describe what the libraries return according to the docs, and the pure-Python block next to each one computes the same values. Every Java equivalent was compiled with JDK 21.

**Read this with:** [AI Day 5](../ai-engineering/day-05-embeddings-and-similarity.md) (embeddings and similarity), [AI Day 6](../ai-engineering/day-06-vector-databases-and-ann.md) (vector databases).

## 1. Why numpy exists: lists of objects versus typed arrays
> **In one line:** a Python list stores pointers to separate number objects; a numpy array stores raw numbers side by side with one type, like a Java double[] versus a List<Double>.
>
> **Picture:** a box of loose, individually wrapped sweets (list) versus a sheet of chocolate squares (array).

Every Python int is a full object (about 28 bytes) plus an 8-byte pointer in the list. A typed array stores 8 bytes per number. The standard-library `array` module shows the memory difference; numpy adds fast maths on top, with loops in C instead of Python.

**Python:**

```python
import sys
from array import array
n = 100_000
as_list = list(range(n))
as_array = array("q", range(n))          # q = signed 64-bit, like numpy int64 or Java long[]
list_bytes = sys.getsizeof(as_list) + sum(sys.getsizeof(x) for x in as_list)
print("list of int objects, bytes per number:", round(list_bytes / n, 1))
print("typed array, bytes per number:", round(sys.getsizeof(as_array) / n, 1))
print(as_array[:3], as_array.itemsize, as_array.typecode)
```

**Output:**

```text
list of int objects, bytes per number: 36.0
typed array, bytes per number: 8.2
array('q', [0, 1, 2]) 8 q
```

**Java equivalent:**

```java
long[] asArray = new long[100_000]; // 8 bytes per number, contiguous
List<Long> asList = new ArrayList<>(); // a reference per element plus a boxed Long object
for (int i = 0; i < 100_000; i++) { asArray[i] = i; asList.add((long) i); } // fill both
System.out.println(asArray.length + " " + asList.size()); // 100000 100000
```

```python
# not run: requires numpy (third-party)
import numpy as np
a = np.arange(100_000, dtype=np.int64)     # one block of 800,000 bytes
print(a.nbytes, a.dtype, a.shape)          # 800000 int64 (100000,)
print((a * 2 + 1)[:3])                      # vectorised: [1 3 5], the loop runs in C
```

## 2. Shapes, axes and the 2D picture
> **In one line:** a numpy array has a shape tuple such as (rows, cols); axis 0 runs down the rows and axis 1 across the columns.
>
> **Picture:** a spreadsheet: shape is (number of rows, number of columns); axis 0 is "down", axis 1 is "across".

In pure Python a matrix is a list of rows. `len(m)` is the row count and `len(m[0])` the column count. Summing "along axis 0" collapses the rows and gives one total per column, which is `zip(*m)` in pure Python. This axis wording confuses everyone at first; say "the axis that disappears".

**Python:**

```python
m = [[1, 2, 3],
     [4, 5, 6]]
shape = (len(m), len(m[0]))
col_sums = [sum(col) for col in zip(*m)]        # numpy: m.sum(axis=0)
row_sums = [sum(row) for row in m]              # numpy: m.sum(axis=1)
transposed = [list(c) for c in zip(*m)]         # numpy: m.T
flat = [x for row in m for x in row]            # numpy: m.ravel()
reshaped = [flat[i:i + 2] for i in range(0, len(flat), 2)]   # numpy: m.reshape(3, 2)
print(shape, col_sums, row_sums)
print(transposed, reshaped)
```

**Output:**

```text
(2, 3) [5, 7, 9] [6, 15]
[[1, 4], [2, 5], [3, 6]] [[1, 2], [3, 4], [5, 6]]
```

**Java equivalent:**

```java
int[][] m = {{1, 2, 3}, {4, 5, 6}}; // rows of columns
int[] colSums = new int[3]; // one total per column (axis 0 disappears)
for (int[] row : m) for (int c = 0; c < 3; c++) colSums[c] += row[c]; // add down the rows
System.out.println(m.length + "x" + m[0].length + " " + Arrays.toString(colSums)); // 2x3 [5, 7, 9]
```

```python
# not run: requires numpy
import numpy as np
m = np.array([[1, 2, 3], [4, 5, 6]])
print(m.shape, m.sum(axis=0), m.sum(axis=1))   # (2, 3) [5 7 9] [ 6 15]
print(m.T.shape, m.reshape(3, 2).tolist())     # (3, 2) [[1, 2], [3, 4], [5, 6]]
```

## 3. Vectorised arithmetic and broadcasting
> **In one line:** numpy applies + - * / to whole arrays element by element, and broadcasting stretches size-1 dimensions so a row or a scalar combines with a whole matrix.
>
> **Picture:** a stamp the width of one row, pressed onto every row of the sheet.

`m + v` with `m` of shape (2, 3) and `v` of shape (3,) adds `v` to every row. The rule from the docs: line up shapes from the right; each pair must be equal or contain a 1. The pure-Python function below implements that rule for shapes and then does the arithmetic with modulo indexing, which is what "stretching a 1" means.

**Python:**

```python
def broadcast_shape(sa, sb):
    a, b = (1,) * (len(sb) - len(sa)) + tuple(sa), (1,) * (len(sa) - len(sb)) + tuple(sb)
    out = []
    for x, y in zip(a, b):
        if x != y and 1 not in (x, y):
            raise ValueError(f"operands could not be broadcast together with shapes {sa} {sb}")
        out.append(max(x, y))
    return tuple(out)
def add_2d(m, v):                    # m: rows x cols, v: 1 x cols or rows x 1, both as lists of lists
    r, c = broadcast_shape((len(m), len(m[0])), (len(v), len(v[0])))
    return [[m[i % len(m)][j % len(m[0])] + v[i % len(v)][j % len(v[0])] for j in range(c)] for i in range(r)]
print(broadcast_shape((256, 256, 3), (3,)), broadcast_shape((8, 1, 6, 1), (7, 1, 5)))
m = [[0, 0, 0], [10, 10, 10], [20, 20, 20]]
print(add_2d(m, [[1, 2, 3]]))          # a row added to every row
print(add_2d(m, [[100], [200], [300]]))  # a column added to every column
try:
    broadcast_shape((4, 3), (4,))
except ValueError as e:
    print("ValueError:", e)
```

**Output:**

```text
(256, 256, 3) (8, 7, 6, 5)
[[1, 2, 3], [11, 12, 13], [21, 22, 23]]
[[100, 100, 100], [210, 210, 210], [320, 320, 320]]
ValueError: operands could not be broadcast together with shapes (4, 3) (4,)
```

**Java equivalent:**

```java
static int[][] addRow(int[][] m, int[] v) { // Java has no broadcasting: write the loop
    int[][] out = new int[m.length][m[0].length]; // result
    for (int i = 0; i < m.length; i++) for (int j = 0; j < m[0].length; j++) out[i][j] = m[i][j] + v[j]; // v repeats on every row
    return out; // stretched sum
} // end addRow
```

```python
# not run: requires numpy
import numpy as np
m = np.array([[0, 0, 0], [10, 10, 10], [20, 20, 20]])
print(m + np.array([1, 2, 3]))             # [[ 1  2  3] [11 12 13] [21 22 23]]
print(m + np.array([[100], [200], [300]])) # column vector, shape (3, 1), stretched across
print(m * 2 - 1)                           # a scalar broadcasts to every cell
np.zeros((4, 3)) + np.zeros(4)             # ValueError: operands could not be broadcast together with shapes (4,3) (4,)
```

## 4. Indexing, slicing and boolean masks
> **In one line:** numpy slices rows and columns in one bracket, and a boolean array (a mask) picks the matching elements.
>
> **Picture:** a stencil laid over the sheet: only the holes show through.

`a[a > 0]` keeps positive values; `m[:, 1]` is column 1; `m[1:, :2]` is a block. A numpy slice is a **view** that shares memory with the original (Java: a `subList` view), while a mask selection makes a copy. Pure Python slices of lists always copy.

**Python:**

```python
a = [3, -1, 4, -1, 5]
mask = [x > 0 for x in a]                       # numpy: a > 0
print(mask, [x for x, keep in zip(a, mask) if keep])   # numpy: a[a > 0]
print([x if x > 0 else 0 for x in a])           # numpy: np.where(a > 0, a, 0)
m = [[1, 2, 3], [4, 5, 6], [7, 8, 9]]
print([row[1] for row in m])                    # numpy: m[:, 1]
print([row[:2] for row in m[1:]])               # numpy: m[1:, :2]
print(sum(1 for x in a if x < 0))               # numpy: (a < 0).sum()
```

**Output:**

```text
[True, False, True, False, True] [3, 4, 5]
[3, 0, 4, 0, 5]
[2, 5, 8]
[[4, 5], [7, 8]]
2
```

**Java equivalent:**

```java
int[] a = {3, -1, 4, -1, 5}; // data
System.out.println(Arrays.toString(Arrays.stream(a).filter(x -> x > 0).toArray())); // like a[a > 0]
System.out.println(Arrays.toString(Arrays.stream(a).map(x -> x > 0 ? x : 0).toArray())); // like np.where
List<Integer> view = new ArrayList<>(List.of(1, 2, 3)).subList(0, 2); // a view, like a numpy slice
System.out.println(view); // [1, 2]
```

```python
# not run: requires numpy
import numpy as np
a = np.array([3, -1, 4, -1, 5])
print(a[a > 0], np.where(a > 0, a, 0), (a < 0).sum())   # [3 4 5] [3 0 4 0 5] 2
m = np.arange(1, 10).reshape(3, 3)
col = m[:, 1]          # a view: [2 5 8]
col[0] = 99            # also changes m[0, 1], because views share memory
print(m[0, 1])         # 99
```

## 5. Dot products, norms and cosine similarity: the heart of embeddings
> **In one line:** an embedding is a vector of floats; similarity search compares vectors with dot products and cosine similarity, which numpy computes for thousands of vectors in one matrix multiply.
>
> **Picture:** comparing the direction two arrows point, regardless of their length.

cosine(a, b) = dot(a, b) / (|a| |b|). With vectors normalised to length 1, cosine equals the dot product, so a whole search is one matrix-vector product `docs @ query` followed by "top k". The pure-Python version below does exactly that for a tiny 3-dimensional example.

**Python:**

```python
import math, heapq
def dot(a, b): return sum(x * y for x, y in zip(a, b))
def norm(a): return math.sqrt(dot(a, a))
def cosine(a, b):
    na, nb = norm(a), norm(b)
    return 0.0 if na == 0 or nb == 0 else dot(a, b) / (na * nb)
docs = {"leave policy": [0.9, 0.1, 0.0], "wfh rules": [0.2, 0.9, 0.1], "payroll": [0.1, 0.2, 0.9]}
query = [0.8, 0.3, 0.0]
scores = {name: round(cosine(v, query), 4) for name, v in docs.items()}
print(scores)
print(heapq.nlargest(2, scores, key=scores.get))
unit = {k: [x / norm(v) for x in v] for k, v in docs.items()}
q = [x / norm(query) for x in query]
print({k: round(dot(v, q), 4) for k, v in unit.items()} == scores)
```

**Output:**

```text
{'leave policy': 0.9694, 'wfh rules': 0.5427, 'payroll': 0.1767}
['leave policy', 'wfh rules']
True
```

**Java equivalent:**

```java
static double cosine(double[] a, double[] b) { // the same maths in Java
    double dot = 0, na = 0, nb = 0; // accumulators
    for (int i = 0; i < a.length; i++) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; } // one pass
    return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb)); // cosine
} // end cosine
```

```python
# not run: requires numpy
import numpy as np
docs = np.array([[0.9, 0.1, 0.0], [0.2, 0.9, 0.1], [0.1, 0.2, 0.9]])   # shape (3, 3): one row per document
query = np.array([0.8, 0.3, 0.0])
docs_n = docs / np.linalg.norm(docs, axis=1, keepdims=True)           # normalise every row (broadcasting)
q_n = query / np.linalg.norm(query)
scores = docs_n @ q_n                                                  # all cosines in one matrix-vector product
top2 = np.argsort(-scores)[:2]                                         # indexes of the two best documents
print(np.round(scores, 4), top2)                                       # [0.9694 0.5427 0.1767] [0 1]
```

## 6. Softmax and numerical stability
> **In one line:** softmax turns scores into probabilities; subtract the maximum score first, or large scores overflow exp.
>
> **Picture:** measuring everyone's height from the tallest person down, so the numbers stay small.

Model logits can be large. `exp(1000)` overflows a float. Since softmax(x) = softmax(x - c) for any constant c, subtracting `max(x)` keeps every exponent at most 0. numpy code does the same: `e = np.exp(x - x.max())`.

**Python:**

```python
import math
def softmax_naive(xs):
    e = [math.exp(x) for x in xs]
    s = sum(e)
    return [v / s for v in e]
def softmax(xs):
    m = max(xs)
    e = [math.exp(x - m) for x in xs]
    s = sum(e)
    return [v / s for v in e]
print([round(p, 4) for p in softmax([2.0, 1.0, 0.1])])
print([round(p, 4) for p in softmax([1000.0, 999.0, 998.1])])
try:
    softmax_naive([1000.0, 999.0])
except OverflowError as e:
    print("OverflowError:", e)
```

**Output:**

```text
[0.659, 0.2424, 0.0986]
[0.659, 0.2424, 0.0986]
OverflowError: math range error
```

**Java equivalent:**

```java
static double[] softmax(double[] xs) { // stable version in Java
    double m = Arrays.stream(xs).max().orElse(0); // the largest score
    double[] e = Arrays.stream(xs).map(x -> Math.exp(x - m)).toArray(); // exponents at most 0
    double s = Arrays.stream(e).sum(); // normaliser
    return Arrays.stream(e).map(v -> v / s).toArray(); // probabilities
} // end softmax
```

Note: Java `Math.exp(1000)` returns `Infinity` instead of throwing, and `Infinity / Infinity` is `NaN`, so the Java naive version fails silently rather than loudly.

## 7. dtypes: fixed-size numbers bring back Java's overflow
> **In one line:** numpy integers have a fixed size and wrap on overflow like Java ints, and float32 halves memory at the cost of precision.
>
> **Picture:** switching from the unlimited odometer back to the old one that rolls over.

Python `int` never overflows (Day 1), but `np.int32` and `np.int64` arrays do, silently. Embeddings are often stored as `float32` to halve memory; that keeps about 7 significant digits. The pure-Python block uses `struct` to round a number through 32-bit float, and the Day 1 wrap formula for 32-bit ints.

**Python:**

```python
import struct
def to_float32(x):
    return struct.unpack("f", struct.pack("f", x))[0]
def wrap_int32(x):
    return (x + 2**31) % 2**32 - 2**31
print(to_float32(0.1), to_float32(16_777_217.0))
print(wrap_int32(2_147_483_647 + 1), wrap_int32(50_000 * 50_000))
dims, vectors = 1536, 1_000_000
print("float64 GB:", dims * vectors * 8 / 1e9, "| float32 GB:", dims * vectors * 4 / 1e9)
```

**Output:**

```text
0.10000000149011612 16777216.0
-2147483648 -1794967296
float64 GB: 12.288 | float32 GB: 6.144
```

**Java equivalent:**

```java
System.out.println((float) 0.1 + " " + (double) (float) 0.1); // 0.1 0.10000000149011612
System.out.println((float) 16_777_217.0); // 1.6777216E7: float32 loses the last digit
System.out.println(50_000 * 50_000); // -1794967296: int overflow, same as np.int32
```

```python
# not run: requires numpy
import numpy as np
a = np.array([2_147_483_647], dtype=np.int32)
print(a + 1)                                   # [-2147483648]: wraps silently, like Java
print(np.array([0.1], dtype=np.float32)[0])    # 0.1 is shown, but the stored value is 0.10000000149...
emb = np.zeros((1_000_000, 1536), dtype=np.float32)
print(emb.nbytes / 1e9)                        # 6.144 GB instead of 12.288 GB for float64
```

## 8. Random numbers and reproducibility
> **In one line:** seed a generator object so experiments repeat exactly; numpy uses np.random.default_rng(seed), the standard library uses random.Random(seed).
>
> **Picture:** shuffling a deck in exactly the same way every time because you wrote down the shuffle.

Train/test splits, sampling and initial weights must be reproducible to compare experiments. Use a generator object rather than the global functions, so separate parts of a program do not disturb each other. Java: `new Random(42)` or `RandomGenerator`.

**Python:**

```python
import random
rng = random.Random(42)
data = list(range(10))
rng.shuffle(data)
split = int(len(data) * 0.8)
train, test = data[:split], data[split:]
print(train, test)
rng2 = random.Random(42)
again = list(range(10)); rng2.shuffle(again)
print(again == train + test)
```

**Output:**

```text
[7, 3, 2, 8, 5, 6, 9, 4] [0, 1]
True
```

**Java equivalent:**

```java
Random rng = new Random(42); // a seeded generator
List<Integer> data = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)); // data
Collections.shuffle(data, rng); // reproducible shuffle (a different sequence from Python's)
System.out.println(data.subList(0, 8) + " " + data.subList(8, 10)); // train and test
```

```python
# not run: requires numpy
import numpy as np
rng = np.random.default_rng(42)            # the recommended generator API
idx = rng.permutation(10)                  # a shuffled index array
train, test = idx[:8], idx[8:]
noise = rng.normal(0.0, 1.0, size=(2, 3))  # 2 x 3 samples from a normal distribution
```

## 9. pandas DataFrame: a table of named columns
> **In one line:** a DataFrame is like a list of records stored column by column; you select columns, filter rows with masks and add computed columns.
>
> **Picture:** a spreadsheet you drive with code instead of the mouse.

The pure-Python equivalent of a small DataFrame is a list of dicts, read with `csv.DictReader`. Filtering is a comprehension; a new column is a key added to every dict. In Java you would use a list of records and streams (or a library such as Tablesaw).

**Python:**

```python
import csv, io
text = """name,dept,salary,joined
Anu,eng,120,2021
Bala,eng,95,2023
Cara,sales,70,2020
Dev,sales,88,2022
"""
rows = list(csv.DictReader(io.StringIO(text)))
for r in rows:
    r["salary"] = int(r["salary"]); r["joined"] = int(r["joined"])
print(len(rows), list(rows[0]))                                   # df.shape[0], df.columns
print([r["name"] for r in rows if r["dept"] == "eng" and r["salary"] > 100])   # df[mask]["name"]
for r in rows:
    r["bonus"] = round(r["salary"] * 0.1, 1)                      # df["bonus"] = df["salary"] * 0.1
print(sorted(rows, key=lambda r: -r["salary"])[0]["name"], rows[1]["bonus"])  # df.sort_values(...)
```

**Output:**

```text
4 ['name', 'dept', 'salary', 'joined']
['Anu']
Anu 9.5
```

**Java equivalent:**

```java
record Emp(String name, String dept, int salary, int joined) {} // one row
List<Emp> rows = List.of(new Emp("Anu", "eng", 120, 2021), new Emp("Bala", "eng", 95, 2023), new Emp("Cara", "sales", 70, 2020), new Emp("Dev", "sales", 88, 2022)); // the table
System.out.println(rows.stream().filter(e -> e.dept().equals("eng") && e.salary() > 100).map(Emp::name).toList()); // [Anu]
```

```python
# not run: requires pandas
import pandas as pd
df = pd.read_csv("employees.csv")                       # or pd.read_csv(io.StringIO(text))
print(df.shape, list(df.columns))                       # (4, 4) ['name', 'dept', 'salary', 'joined']
print(df[(df["dept"] == "eng") & (df["salary"] > 100)]["name"].tolist())   # ['Anu']: note & and brackets, not "and"
df["bonus"] = df["salary"] * 0.1                        # a vectorised new column
print(df.sort_values("salary", ascending=False).iloc[0]["name"])           # 'Anu'
print(df.loc[df["name"] == "Bala", "bonus"].item())     # 9.5
```

## 10. groupby and aggregation
> **In one line:** groupby splits rows by a key, applies an aggregate to each group and combines the results, the same idea as SQL GROUP BY and Collectors.groupingBy.
>
> **Picture:** sorting receipts into piles by shop, then adding up each pile.

`df.groupby("dept")["salary"].agg(["count", "mean", "max"])` is one line in pandas. The pure-Python version uses `defaultdict(list)`. Sort keys first if you want a stable report.

**Python:**

```python
from collections import defaultdict
from statistics import mean
rows = [("eng", 120), ("eng", 95), ("sales", 70), ("sales", 88), ("hr", 60)]
groups = defaultdict(list)
for dept, salary in rows:
    groups[dept].append(salary)
for dept in sorted(groups):
    s = groups[dept]
    print(dept, len(s), round(mean(s), 1), max(s))
```

**Output:**

```text
eng 2 107.5 120
hr 1 60 60
sales 2 79 88
```

**Java equivalent:**

```java
record Row(String dept, int salary) {} // a row
List<Row> rows = List.of(new Row("eng", 120), new Row("eng", 95), new Row("sales", 70), new Row("sales", 88), new Row("hr", 60)); // data
Map<String, IntSummaryStatistics> g = rows.stream().collect(Collectors.groupingBy(Row::dept, TreeMap::new, Collectors.summarizingInt(Row::salary))); // count, avg, max in one go
g.forEach((d, st) -> System.out.println(d + " " + st.getCount() + " " + st.getAverage() + " " + st.getMax())); // report
```

```python
# not run: requires pandas
import pandas as pd
df = pd.DataFrame({"dept": ["eng", "eng", "sales", "sales", "hr"], "salary": [120, 95, 70, 88, 60]})
print(df.groupby("dept")["salary"].agg(["count", "mean", "max"]))
#        count   mean  max
# dept
# eng        2  107.5  120
# hr         1   60.0   60
# sales      2   79.0   88
```

## 11. merge: joining tables
> **In one line:** pd.merge joins two DataFrames on key columns like SQL JOIN; how="left" keeps every left row and fills missing matches with NaN.
>
> **Picture:** matching guest names on the invitation list with the RSVP cards.

A left join repeats a left row once per matching right row and keeps unmatched left rows with empty values. The pure-Python version builds an index (a dict of lists) on the right table first, which is a hash join, the same plan a database uses.

**Python:**

```python
from collections import defaultdict
users = [(1, "anu"), (2, "bala"), (3, "cara")]
orders = [(1, 250), (3, 40), (1, 75), (4, 10)]
index = defaultdict(list)
for uid, amount in orders:
    index[uid].append(amount)
left = [(uid, name, amt) for uid, name in users for amt in (index[uid] or [None])]
inner = [(uid, name, amt) for uid, name in users for amt in index[uid]]
print(left)
print(inner)
```

**Output:**

```text
[(1, 'anu', 250), (1, 'anu', 75), (2, 'bala', None), (3, 'cara', 40)]
[(1, 'anu', 250), (1, 'anu', 75), (3, 'cara', 40)]
```

**Java equivalent:**

```java
record User(int id, String name) {} // left table
record Order(int userId, int amount) {} // right table
Map<Integer, List<Integer>> index = new HashMap<>(); // hash join index
for (Order o : List.of(new Order(1, 250), new Order(3, 40), new Order(1, 75))) index.computeIfAbsent(o.userId(), k -> new ArrayList<>()).add(o.amount()); // build
for (User u : List.of(new User(1, "anu"), new User(2, "bala"))) System.out.println(u.name() + " " + index.getOrDefault(u.id(), List.of())); // probe
```

```python
# not run: requires pandas
import pandas as pd
users = pd.DataFrame({"id": [1, 2, 3], "name": ["anu", "bala", "cara"]})
orders = pd.DataFrame({"id": [1, 3, 1, 4], "amount": [250, 40, 75, 10]})
print(pd.merge(users, orders, on="id", how="left"))    # bala gets NaN; anu appears twice
print(pd.merge(users, orders, on="id", how="inner"))   # only matching rows
```

## 12. Missing values: None, NaN, fillna and dropna
> **In one line:** pandas marks missing numbers as NaN, which is not equal to itself; fillna, ffill and dropna replace or remove them.
>
> **Picture:** empty seats in a cinema: count them, fill them from the waiting list, or close the row.

`float("nan") == float("nan")` is `False`, so never test missing values with `==`; use `math.isnan` (pandas: `isna()`). Forward fill copies the last known value down (good for sensor readings); filling with the mean is common for features; dropping rows loses data.

**Python:**

```python
import math
from statistics import mean
nan = float("nan")
print(nan == nan, math.isnan(nan))
readings = [21.0, None, None, 23.5, None, 22.0]
ffill, last = [], None
for x in readings:
    last = x if x is not None else last
    ffill.append(last)
known = [x for x in readings if x is not None]
filled_mean = [x if x is not None else round(mean(known), 2) for x in readings]
dropped = [x for x in readings if x is not None]
print(ffill)
print(filled_mean)
print(dropped, sum(x is None for x in readings))
```

**Output:**

```text
False True
[21.0, 21.0, 21.0, 23.5, 23.5, 22.0]
[21.0, 22.17, 22.17, 23.5, 22.17, 22.0]
[21.0, 23.5, 22.0] 3
```

**Java equivalent:**

```java
double nan = Double.NaN; // Java has the same NaN rule
System.out.println((nan == nan) + " " + Double.isNaN(nan)); // false true
List<Double> readings = Arrays.asList(21.0, null, null, 23.5); // null as missing
Double last = null; List<Double> ffill = new ArrayList<>(); // forward fill by hand
for (Double x : readings) { if (x != null) last = x; ffill.add(last); } // carry the last value
System.out.println(ffill); // [21.0, 21.0, 21.0, 23.5]
```

```python
# not run: requires pandas
import pandas as pd
s = pd.Series([21.0, None, None, 23.5, None, 22.0])     # None becomes NaN in a float column
print(s.isna().sum())                                  # 3
print(s.ffill().tolist())                              # [21.0, 21.0, 21.0, 23.5, 23.5, 22.0]
print(s.fillna(s.mean()).round(2).tolist())            # mean of the known values fills the gaps
print(s.dropna().tolist())                             # [21.0, 23.5, 22.0]
```

## 13. Big files: chunks and copy semantics
> **In one line:** process large CSVs in chunks so memory stays bounded, and remember that since pandas 3 every selection behaves like a copy.
>
> **Picture:** eating an elephant one bite at a time.

`pd.read_csv(path, chunksize=100_000)` yields DataFrames of 100,000 rows; aggregate each chunk and combine. The pure-Python version is a generator over `csv.reader` (Day 7). In pandas 3, `sub = df[df.x > 0]; sub["y"] = 1` never changes `df` (Copy-on-Write), which removes the old "SettingWithCopyWarning" confusion.

**Python:**

```python
import csv, io
from itertools import islice
def chunks(reader, size):
    while True:
        block = list(islice(reader, size))
        if not block:
            return
        yield block
text = "amount\n" + "\n".join(str(i) for i in range(1, 11)) + "\n"
reader = csv.reader(io.StringIO(text)); next(reader)
partials = [sum(int(r[0]) for r in block) for block in chunks(reader, 4)]
print(partials, sum(partials))
```

**Output:**

```text
[10, 26, 19] 55
```

**Java equivalent:**

```java
static long sumInChunks(BufferedReader in, int size) throws IOException { // bounded memory
    long total = 0; List<String> block = new ArrayList<>(); in.readLine(); // skip the header
    for (String line; (line = in.readLine()) != null; ) { block.add(line); if (block.size() == size) { total += block.stream().mapToLong(Long::parseLong).sum(); block.clear(); } } // full chunk
    return total + block.stream().mapToLong(Long::parseLong).sum(); // the last partial chunk
} // end sumInChunks
```

```python
# not run: requires pandas and a real file
import pandas as pd
total = 0
for chunk in pd.read_csv("big.csv", chunksize=100_000):   # each chunk is a DataFrame
    total += chunk["amount"].sum()
print(total)
```

## 14. Everyday AI data tasks in pure Python
> **In one line:** min-max scaling, z-scores, one-hot encoding and classification metrics are a few lines each, and knowing them makes the library versions obvious.
>
> **Picture:** learning to cook the dish by hand before buying the machine.

scikit-learn and pandas wrap these (`MinMaxScaler`, `StandardScaler`, `pd.get_dummies`, `precision_score`), but interviewers often ask for the formulas. Precision = TP / (TP + FP); recall = TP / (TP + FN); F1 is their harmonic mean.

**Python:**

```python
from statistics import mean, pstdev
from fractions import Fraction
xs = [10, 20, 30, 50]
lo, hi = min(xs), max(xs)
print([round((x - lo) / (hi - lo), 3) for x in xs])                  # min-max to [0, 1]
mu, sd = mean(xs), pstdev(xs)
print([round((x - mu) / sd, 3) for x in xs])                          # z-scores
cats = ["red", "green", "red", "blue"]
vocab = sorted(set(cats))
print(vocab, [[int(c == v) for v in vocab] for c in cats])            # one-hot
y_true = [1, 0, 1, 1, 0, 1]
y_pred = [1, 1, 0, 1, 0, 1]
tp = sum(t == p == 1 for t, p in zip(y_true, y_pred))
fp = sum(t == 0 and p == 1 for t, p in zip(y_true, y_pred))
fn = sum(t == 1 and p == 0 for t, p in zip(y_true, y_pred))
precision, recall = Fraction(tp, tp + fp), Fraction(tp, tp + fn)
f1 = 2 * precision * recall / (precision + recall)
print(tp, fp, fn, precision, recall, f1, round(float(f1), 3))
```

**Output:**

```text
[0.0, 0.25, 0.5, 1.0]
[-1.183, -0.507, 0.169, 1.521]
['blue', 'green', 'red'] [[0, 0, 1], [0, 1, 0], [0, 0, 1], [1, 0, 0]]
3 1 1 3/4 3/4 3/4 0.75
```

**Java equivalent:**

```java
static double[] minMax(double[] xs) { // scaling in Java
    double lo = Arrays.stream(xs).min().orElse(0), hi = Arrays.stream(xs).max().orElse(1); // range
    return Arrays.stream(xs).map(x -> (x - lo) / (hi - lo)).toArray(); // scale to [0, 1]
} // end minMax
static double f1(int tp, int fp, int fn) { double p = (double) tp / (tp + fp), r = (double) tp / (tp + fn); return 2 * p * r / (p + r); } // F1
```

## 15. The Java side of the same work
> **In one line:** Java can do all of this, but the Python ecosystem is where models, notebooks and most AI examples live; know both maps.
>
> **Picture:** two workshops: one with every specialist tool on the wall, one where you often make the tool first.

| Task | Python | Java |
|---|---|---|
| typed arrays and maths | numpy | primitive arrays, the Vector API (incubator), ND4J |
| tables | pandas, polars | Tablesaw, streams over records |
| classic machine learning | scikit-learn | Tribuo, Smile, Weka |
| deep learning | PyTorch, JAX | DJL (Deep Java Library), ONNX Runtime |
| embeddings and LLM calls | provider SDKs, LangChain, LlamaIndex | Spring AI, LangChain4j, provider SDKs |
| notebooks | Jupyter | Jupyter with a Java kernel, rarely used |
| serving | FastAPI (Day 9) | Spring Boot |

## 16. Inside numpy: an array is a flat buffer plus shape and strides
> **In one line:** a numpy array is one contiguous block of fixed-size numbers plus a shape and strides (how many elements to jump per axis); indexing is arithmetic, and transpose or slicing just changes strides without copying.
>
> **Picture:** a long egg tray read row by row: the tray never moves, only the rule for counting along it changes.

numpy itself is not installed on this machine, so the block re-creates the idea in pure Python with element strides (real numpy uses byte strides: 8 bytes per float64). Big-O: element access O(number of axes), transpose O(1) (a new view), `copy()` O(n). Java has no built-in n-dimensional array; `double[][]` is an array of separate row arrays, which is why numpy-style code in Java usually flattens into one `double[]` by hand.

**Python:**

```python
class NDArray:
    def __init__(self, buf, shape, strides=None, offset=0):
        self.buf, self.shape, self.offset = buf, tuple(shape), offset
        self.strides = tuple(strides) if strides else tuple(self._c_strides(shape))
    @staticmethod
    def _c_strides(shape):
        out, step = [], 1
        for n in reversed(shape):
            out.append(step); step *= n
        return list(reversed(out))
    def index(self, *idx):
        return self.offset + sum(i * s for i, s in zip(idx, self.strides))
    def __getitem__(self, idx):
        return self.buf[self.index(*idx)]
    @property
    def T(self):
        return NDArray(self.buf, self.shape[::-1], self.strides[::-1], self.offset)
    def row(self, r):
        return NDArray(self.buf, self.shape[1:], self.strides[1:], self.index(r, 0))
    def tolist(self):
        if len(self.shape) == 1:
            return [self.buf[self.offset + i * self.strides[0]] for i in range(self.shape[0])]
        return [[self[r, c] for c in range(self.shape[1])] for r in range(self.shape[0])]
a = NDArray(list(range(6)), (2, 3))
print(a.shape, a.strides, a.tolist())
t = a.T
print(t.shape, t.strides, t.tolist(), t.buf is a.buf)
r = a.row(1)
a.buf[4] = 99
print(r.tolist(), "<- a view sees the change")
```

**Output:**

```text
(2, 3) (3, 1) [[0, 1, 2], [3, 4, 5]]
(3, 2) (1, 3) [[0, 3], [1, 4], [2, 5]] True
[3, 99, 5] <- a view sees the change
```

**Java equivalent:**

```java
double[] buf = {0, 1, 2, 3, 4, 5}; int rows = 2, cols = 3; // one flat block, row-major
int r = 1, c = 2; // element a[1][2]
System.out.println(buf[r * cols + c] + " " + buf[c * cols + r % cols]); // 5.0 and a transposed read by swapping the roles
```

Because a slice or transpose is a view, writing through it changes the original array; call `.copy()` when you need independence (the same rule as `List.subList` in Java).

## 17. Inside numpy: the broadcasting rule as code
> **In one line:** to combine two shapes, line them up from the right; each pair of sizes must be equal or one of them must be 1, and a size-1 axis is stretched (with a stride of 0, so nothing is copied).
>
> **Picture:** fitting two combs together: teeth must match, or one comb has a single wide tooth that covers all the others.

The function below implements the rule exactly as the numpy documentation states it and then performs an element-wise add with stretched axes, in pure Python. In Java you write the nested loops and the index arithmetic yourself.

**Python:**

```python
def broadcast_shape(a, b):
    out = []
    for x, y in zip(reversed((1,) * (len(b) - len(a)) + tuple(a)), reversed((1,) * (len(a) - len(b)) + tuple(b))):
        if x != y and 1 not in (x, y):
            raise ValueError(f"shapes {a} and {b} are not compatible")
        out.append(max(x, y))
    return tuple(reversed(out))
def add(a, ashape, b, bshape):
    shape = broadcast_shape(ashape, bshape)
    def at(data, s, r, c):
        rr = 0 if s[0] == 1 else r
        cc = 0 if s[1] == 1 else c
        return data[rr][cc]
    return [[at(a, ashape, r, c) + at(b, bshape, r, c) for c in range(shape[1])] for r in range(shape[0])]
for pair in [((3, 1), (1, 4)), ((2, 3), (3,)), ((4, 3), (4, 1)), ((2, 3), (2,))]:
    try:
        print(pair, "->", broadcast_shape(*pair))
    except ValueError as e:
        print(pair, "->", e)
col = [[0], [10], [20]]
row = [[1, 2, 3, 4]]
print(add(col, (3, 1), row, (1, 4)))
```

**Output:**

```text
((3, 1), (1, 4)) -> (3, 4)
((2, 3), (3,)) -> (2, 3)
((4, 3), (4, 1)) -> (4, 3)
((2, 3), (2,)) -> shapes (2, 3) and (2,) are not compatible
[[1, 2, 3, 4], [11, 12, 13, 14], [21, 22, 23, 24]]
```

**Java equivalent:**

```java
int[] col = {0, 10, 20}, row = {1, 2, 3, 4}; // shapes (3,1) and (1,4)
int[][] out = new int[3][4]; // the broadcast shape (3,4)
for (int r = 0; r < 3; r++) for (int c = 0; c < 4; c++) out[r][c] = col[r] + row[c]; // explicit loops do the stretching
System.out.println(Arrays.deepToString(out)); // [[1, 2, 3, 4], [11, 12, 13, 14], [21, 22, 23, 24]]
```

## 18. Inside pandas: groupby is hash aggregation, merge is a hash join
> **In one line:** groupby puts each row's key into a hash table of running aggregates (one pass, O(n)); merge builds a hash table on one table's key and probes it with the other (O(n + m)), the same algorithms a database uses.
>
> **Picture:** sorting letters into pigeonholes by postcode, then matching two piles of letters through those pigeonholes.

pandas (also not installed here) implements these in optimised C, but the algorithms are the classic join and aggregation algorithms from [Backend Day 2](../backend/day-02-joins-and-subqueries.md). The block compares both with slow, obviously correct versions.

| Operation | Algorithm | Cost |
|---|---|---|
| `df.groupby(k).agg(sum)` | hash aggregation | O(n) |
| `pd.merge(a, b, on=k)` | hash join (build on one side, probe with the other) | O(n + m + output) |
| nested-loop join (what to avoid) | compare every pair | O(n x m) |
| `sort_values` | sort | O(n log n) |

**Python:**

```python
from collections import defaultdict
orders = [("asha", 120), ("ravi", 80), ("asha", 30), ("bea", 50), ("ravi", 20)]
cities = [("asha", "Chennai"), ("ravi", "Pune"), ("zoe", "Delhi")]
def group_sum(rows):
    acc = defaultdict(int)
    for k, v in rows:
        acc[k] += v
    return dict(acc)
def hash_join(left, right):
    table = defaultdict(list)
    for k, city in right:
        table[k].append(city)
    return [(k, v, city) for k, v in left for city in table.get(k, [])]
def nested_join(left, right):
    return [(k, v, city) for k, v in left for k2, city in right if k == k2]
print(group_sum(orders))
print({k: sum(v for k2, v in orders if k2 == k) for k, _ in orders} == group_sum(orders))
print(hash_join(orders, cities))
print(hash_join(orders, cities) == nested_join(orders, cities))
```

**Output:**

```text
{'asha': 150, 'ravi': 100, 'bea': 50}
True
[('asha', 120, 'Chennai'), ('ravi', 80, 'Pune'), ('asha', 30, 'Chennai'), ('ravi', 20, 'Pune')]
True
```

**Java equivalent:**

```java
record Sale(String who, int amount) {} // one row
List<Sale> sales = List.of(new Sale("asha", 120), new Sale("ravi", 80), new Sale("asha", 30)); // a small table
Map<String, Integer> totals = new TreeMap<>(); // the hash-aggregation table (sorted for printing)
for (Sale s : sales) totals.merge(s.who(), s.amount(), Integer::sum); // one pass, O(n)
System.out.println(totals); // {asha=150, ravi=80}
```

## 19. Dry runs: offsets, broadcasting shapes and a hash join
> **In one line:** three traces generated by running the pure-Python versions.
>
> **Picture:** a ruler laid along a tape measure, one mark at a time.

**Dry run 1: element offsets in a 2 x 3 array and its transpose**

Offset = row x stride0 + col x stride1. The transpose swaps the strides, so the same buffer is read in a different order.

| element of the transpose | arithmetic | offset in the buffer | same element of a |
|---|---|---|---|
| T[0,0] | 0*1 + 0*3 | 0 | a[0,0] = 0 |
| T[0,1] | 0*1 + 1*3 | 3 | a[1,0] = 3 |
| T[1,0] | 1*1 + 0*3 | 1 | a[0,1] = 1 |
| T[1,1] | 1*1 + 1*3 | 4 | a[1,1] = 4 |
| T[2,0] | 2*1 + 0*3 | 2 | a[0,2] = 2 |
| T[2,1] | 2*1 + 1*3 | 5 | a[1,2] = 5 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
shape, strides = (2, 3), (3, 1)
tshape, tstrides = (3, 2), (1, 3)
for r in range(tshape[0]):
    for c in range(tshape[1]):
        off = r * tstrides[0] + c * tstrides[1]
        print(f"T[{r},{c}] ; {r}*{tstrides[0]} + {c}*{tstrides[1]} ; {off} ; a[{c},{r}] = {c * strides[0] + r * strides[1]}")
```

**Output:**

```text
T[0,0] ; 0*1 + 0*3 ; 0 ; a[0,0] = 0
T[0,1] ; 0*1 + 1*3 ; 3 ; a[1,0] = 3
T[1,0] ; 1*1 + 0*3 ; 1 ; a[0,1] = 1
T[1,1] ; 1*1 + 1*3 ; 4 ; a[1,1] = 4
T[2,0] ; 2*1 + 0*3 ; 2 ; a[0,2] = 2
T[2,1] ; 2*1 + 1*3 ; 5 ; a[1,2] = 5
```

**Dry run 2: broadcasting shapes, axis by axis from the right**

Each line compares one pair of axis sizes.

| shapes | axis | sizes | verdict |
|---|---|---|---|
| (3, 1) with (1, 4) | axis 1 | 1 vs 4 | stretch the 1 |
| (3, 1) with (1, 4) | axis 0 | 3 vs 1 | stretch the 1 |
| (2, 3) with (3,) | axis 1 | 3 vs 3 | equal |
| (2, 3) with (3,) | axis 0 | 2 vs 1 | stretch the 1 |
| (2, 3) with (2,) | axis 1 | 3 vs 2 | ERROR: incompatible |
| (2, 3) with (2,) | axis 0 | 2 vs 1 | stretch the 1 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
pairs = [((3, 1), (1, 4)), ((2, 3), (3,)), ((2, 3), (2,))]
for a, b in pairs:
    n = max(len(a), len(b))
    pa, pb = (1,) * (n - len(a)) + a, (1,) * (n - len(b)) + b
    for axis in range(n - 1, -1, -1):
        x, y = pa[axis], pb[axis]
        verdict = "equal" if x == y else ("stretch the 1" if 1 in (x, y) else "ERROR: incompatible")
        print(f"{a} with {b} ; axis {axis} ; {x} vs {y} ; {verdict}")
```

**Output:**

```text
(3, 1) with (1, 4) ; axis 1 ; 1 vs 4 ; stretch the 1
(3, 1) with (1, 4) ; axis 0 ; 3 vs 1 ; stretch the 1
(2, 3) with (3,) ; axis 1 ; 3 vs 3 ; equal
(2, 3) with (3,) ; axis 0 ; 2 vs 1 ; stretch the 1
(2, 3) with (2,) ; axis 1 ; 3 vs 2 ; ERROR: incompatible
(2, 3) with (2,) ; axis 0 ; 2 vs 1 ; stretch the 1
```

**Dry run 3: build and probe in a hash join**

Build a table on the smaller input (cities), then stream the larger input (orders) through it.

| phase | key | table or lookup | output |
|---|---|---|---|
| build | asha | table now {'asha': ['Chennai']} | - |
| build | ravi | table now {'asha': ['Chennai'], 'ravi': ['Pune']} | - |
| probe | asha | ['Chennai'] | [('asha', 120, 'Chennai')] |
| probe | ravi | ['Pune'] | [('ravi', 80, 'Pune')] |
| probe | asha | ['Chennai'] | [('asha', 30, 'Chennai')] |
| probe | bea | no match | dropped (inner join) |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
from collections import defaultdict
orders = [("asha", 120), ("ravi", 80), ("asha", 30), ("bea", 50)]
cities = [("asha", "Chennai"), ("ravi", "Pune")]
table = defaultdict(list)
for k, city in cities:
    table[k].append(city)
    print(f"build ; {k} ; table now {dict(table)} ; -")
for k, v in orders:
    hits = table.get(k, [])
    print(f"probe ; {k} ; {hits or 'no match'} ; {[(k, v, c) for c in hits] or 'dropped (inner join)'}")
```

**Output:**

```text
build ; asha ; table now {'asha': ['Chennai']} ; -
build ; ravi ; table now {'asha': ['Chennai'], 'ravi': ['Pune']} ; -
probe ; asha ; ['Chennai'] ; [('asha', 120, 'Chennai')]
probe ; ravi ; ['Pune'] ; [('ravi', 80, 'Pune')]
probe ; asha ; ['Chennai'] ; [('asha', 30, 'Chennai')]
probe ; bea ; no match ; dropped (inner join)
```

```java
Map<String, String> table = new HashMap<>(Map.of("asha", "Chennai", "ravi", "Pune")); // build side
String[] probe = {"asha", "bea"}; // probe side
for (String k : probe) System.out.println(k + " -> " + table.getOrDefault(k, "no match")); // asha -> Chennai, bea -> no match
```

## 20. More corners of numeric and table work
> **In one line:** eight details that make AI data code wrong without crashing.
>
> **Picture:** the calibration sticker on a lab instrument.

**Fixed-size integers wrap around**

numpy `int32` behaves like Java `int`; this pure-Python function shows the wrap that numpy would produce.

```python
def as_int32(x):
    return (x + 2 ** 31) % 2 ** 32 - 2 ** 31
print(as_int32(2 ** 31 - 1 + 1), as_int32(3_000_000_000), 2 ** 31 - 1 + 1)
```

**Output:**

```text
-2147483648 -1294967296 2147483648
```

**float32 keeps about 7 significant digits**

Embeddings are often float32; tiny differences are normal. `struct` shows the rounding.

```python
import struct
to_f32 = lambda x: struct.unpack("f", struct.pack("f", x))[0]
print(to_f32(0.1), to_f32(16_777_217.0), to_f32(1 / 3) == 1 / 3)
```

**Output:**

```text
0.10000000149011612 16777216.0 False
```

**NaN poisons sums; skip it explicitly**

pandas skips NaN by default in `sum()`, numpy does not.

```python
import math
xs = [1.0, float("nan"), 2.0]
print(sum(xs), sum(x for x in xs if not math.isnan(x)), math.fsum([0.1] * 10), sum([0.1] * 10))
```

**Output:**

```text
nan 3.0 1.0 1.0
```

**The mean of nothing is undefined**

`statistics.mean([])` raises; numpy returns NaN with a warning.

```python
import statistics
try:
    statistics.mean([])
except statistics.StatisticsError as e:
    print("StatisticsError:", e)
```

**Output:**

```text
StatisticsError: mean requires at least one data point
```

**argmax returns the first maximum**

Ties go to the lowest index, which matters for "predicted class" code.

```python
scores = [0.2, 0.7, 0.7, 0.1]
print(max(range(len(scores)), key=scores.__getitem__))
```

**Output:**

```text
1
```

**Cosine similarity of a zero vector divides by zero**

Guard it; empty or all-zero embeddings happen with bad input.

```python
import math
def cosine(a, b):
    na, nb = math.sqrt(sum(x * x for x in a)), math.sqrt(sum(x * x for x in b))
    return 0.0 if na == 0 or nb == 0 else sum(x * y for x, y in zip(a, b)) / (na * nb)
print(round(cosine([1, 2], [2, 4]), 6), cosine([0, 0], [1, 1]))
```

**Output:**

```text
1.0 0.0
```

**Integer division of a mean truncates in Java but not in Python**

`/` always gives a float; Java needs a cast.

```python
print(sum([1, 2]) / 2, sum([1, 2]) // 2)
```

**Output:**

```text
1.5 1
```

**Sorting with ties keeps the original order**

Python's sort is stable, so top-k with ties is reproducible.

```python
docs = [("d1", 0.9), ("d2", 0.8), ("d3", 0.9)]
print(sorted(docs, key=lambda d: -d[1]))
```

**Output:**

```text
[('d1', 0.9), ('d3', 0.9), ('d2', 0.8)]
```

**Java equivalent of the int32 wrap:**

```java
int x = Integer.MAX_VALUE; // 2^31 - 1
System.out.println((x + 1) + " " + (int) 3_000_000_000L); // -2147483648 -1294967296
```

## 21. Java habits that bite with numpy and pandas
> **In one line:** loop-by-loop thinking is the main thing to unlearn.
>
> **Picture:** rowing a boat with a motor attached.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| loop over every element | Python loops are slow; numpy is fast | vectorise: whole-array operations |
| && and the double-bar or in filters | pandas masks need & and the bar, with brackets | (df.a > 1) & (df.b < 2) |
| ints never surprise you after Day 1 | numpy int32 and int64 wrap | choose dtypes on purpose |
| subList is a view, copy is explicit | numpy slices are views; pandas 3 selections act as copies | know which library you are in |
| null checks with == | NaN != NaN | isna(), math.isnan |
| index loops for i in range | iterrows is slow and loses dtypes | vectorised columns, or itertuples if you must loop |
| shape bugs found by the compiler | broadcasting may silently stretch | assert shapes, print .shape often |
| axis words like row and column | axis=0 means down the rows | think "the axis that disappears" |
| Random without a seed | experiments cannot be repeated | default_rng(seed) everywhere |
| double everywhere | float32 halves memory for embeddings | float32 for storage, float64 for sensitive maths |
| load the whole file | out of memory on big CSVs | chunksize or a columnar format such as Parquet |
| softmax straight from the formula | overflow or NaN | subtract the maximum first |

## 22. Scenarios: what would you do?
> **In one line:** twenty AI data situations.
>
> **Picture:** a data kitchen with twelve orders on the rail.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | Find the 5 most similar documents to a query embedding | normalise, docs @ q, argsort or argpartition | loop with a min-heap of size 5 |
| 2 | Scale every feature column to [0, 1] | (X - X.min(0)) / (X.max(0) - X.min(0)) with broadcasting | two passes per column |
| 3 | Store 1 million 1536-dimension embeddings in memory | float32 array, about 6 GB | float[] arrays or off-heap buffers |
| 4 | Average salary per department | df.groupby("dept")["salary"].mean() | groupingBy with averagingInt |
| 5 | Attach customer names to orders | pd.merge(orders, customers, on="id", how="left") | a HashMap join |
| 6 | Sensor data has gaps | ffill for short gaps, interpolate or drop for long ones | carry the last value in a loop |
| 7 | A 20 GB CSV | read in chunks, or convert to Parquet | BufferedReader streaming |
| 8 | Model scores of 1000 and 999 give NaN probabilities | stable softmax: subtract the max | the same fix |
| 9 | Reproducible train/test split | rng = np.random.default_rng(42); rng.permutation(n) | new Random(42) and shuffle |
| 10 | Category column for a model | pd.get_dummies (one-hot) | manual mapping to indexes |
| 11 | Evaluate a classifier | precision, recall and F1 from TP, FP, FN | the same formulas |
| 12 | Shapes (4, 3) and (4,) refuse to add | reshape to (4, 1) so the 1 can stretch | explicit loops |
| 13 | A sum over int32 counts becomes negative | use int64 (or plain Python int) for totals | int overflow in Java |
| 14 | Changing a slice changes the original array | call .copy() when you need an independent array | List.subList views |
| 15 | Shapes (2, 3) and (2,) refuse to add | reshape to (2, 1) so the trailing axes line up | manual index loops |
| 16 | A merge of two tables is very slow in a loop | use a dict as a hash index (or pd.merge) | a HashMap join instead of nested loops |
| 17 | An average is NaN | drop or fill missing values first | null handling in streams |
| 18 | Similarity search returns NaN for some documents | guard zero-norm vectors | division by zero checks |
| 19 | Embeddings from two runs differ in the 7th digit | float32 precision; compare with a tolerance | float versus double |
| 20 | Top-k results change order between runs with ties | a stable sort plus a secondary key such as id | Comparator.thenComparing |

## 23. Interview questions on today
> **In one line:** data questions asked of backend engineers moving into AI.
>
> **Picture:** a whiteboard session with the data scientist.

**Q1. Why is numpy faster than a Python list?**

<details><summary>Answer</summary>

It stores typed values contiguously and runs loops in compiled C code; a list stores pointers to separate objects and loops in the interpreter.

</details>

**Q2. Explain broadcasting.**

<details><summary>Answer</summary>

Shapes are compared from the right; dimensions must be equal or 1, and size-1 (or missing) dimensions are stretched without copying, so a row can be added to every row of a matrix.

</details>

**Q3. How do you compute cosine similarity for many vectors at once?**

<details><summary>Answer</summary>

Normalise rows to unit length, then one matrix-vector product gives all cosines; take the top k with argsort or argpartition.

</details>

**Q4. Why subtract the maximum in softmax?**

<details><summary>Answer</summary>

softmax is unchanged by subtracting a constant, and it keeps exponents at most 0, avoiding overflow.

</details>

**Q5. What is a DataFrame?**

<details><summary>Answer</summary>

A table of named columns, each a typed Series sharing one row index, with vectorised operations, grouping, joins and missing-value handling.

</details>

**Q6. How do you handle missing values?**

<details><summary>Answer</summary>

Detect with isna; then drop, forward-fill, fill with a statistic, or interpolate, depending on what the gap means; never compare to NaN with ==.

</details>

**Q7. View or copy?**

<details><summary>Answer</summary>

numpy basic slices are views sharing memory; boolean or fancy indexing makes copies; in pandas 3 every selection behaves as a copy because of Copy-on-Write.

</details>

**Q8. float32 or float64 for embeddings?**

<details><summary>Answer</summary>

float32 halves memory and is precise enough for similarity search; keep float64 for numerically sensitive calculations.

</details>

## 24. What to practise next
> **In one line:** solve the Day 10 set, then the revision folder.
>
> **Picture:** the last training session before match day.

Practice set: [Day 10 practice problems](day-10-practice-problems.md). Previous: [Day 9](day-09-async-and-fastapi.md). Revision: [revision plan](revision/revision-plan.md). Track index: [INDEX](INDEX.md).
