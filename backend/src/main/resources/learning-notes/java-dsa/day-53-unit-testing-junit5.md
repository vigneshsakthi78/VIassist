# Day 53: Unit Testing with JUnit 5 Basics (and a Hand-Made Test Harness)

**Goal:** write unit tests that catch real bugs: know what to test (boundaries, equivalence classes, error paths), how JUnit 5 organises tests (annotations, lifecycle, assertions, parameterized tests), how test doubles replace slow or unpredictable dependencies, and how a test framework works inside. JUnit is **not installed** on this box (no JUnit jar, no Maven or Gradle), and I didn't download it. So every runnable example uses a tiny hand-made harness of about 60 lines, which works the way JUnit does (annotations found by reflection, a fresh instance per test, assertion errors collected into a report), and each harness feature is shown next to its JUnit 5 equivalent.

---

## 1. Simple explanation
> **In one line:** a unit test is a small, fast, automatic program that calls one piece of your code with chosen inputs and checks the result, so that a mistake (now or after a future change) makes a test fail instead of a customer's request.
>
> **Picture:** a smoke detector for code. It costs a little to install, it stays silent while things are fine, and it shouts the moment something starts burning, long before the house is on fire.

Every good test has the same three steps, **Arrange, Act, Assert** (AAA):

```java
@Test                                                                  // JUnit 5: marks a test method
void lowerBoundFindsFirstOfDuplicates() {                              // the name says what is checked
    int[] a = {1, 3, 3, 3, 7};                                         // Arrange: the input
    int idx = Search.lowerBound(a, 3);                                 // Act: one call to the code under test
    assertEquals(1, idx);                                              // Assert: expected first, actual second
}
```

| Kind of test | Scope | Speed | Example |
|---|---|---|---|
| **Unit** | one class or method, dependencies replaced | milliseconds | `lowerBound` on arrays |
| **Integration** | several real parts together (DB, HTTP, files) | seconds | repository + real PostgreSQL in a container |
| **End-to-end** | the whole deployed system | minutes | a browser places an order on staging |

**The test pyramid:** many unit tests, fewer integration tests, very few end-to-end tests, because the lower layers are faster, more precise about what broke, and cheaper to keep green.

**FIRST**, the properties of good unit tests: **F**ast (thousands per minute), **I**ndependent (any order, any subset), **R**epeatable (same result every run: no real clock, network or randomness without a seed), **S**elf-validating (pass or fail, no reading logs), **T**imely (written with the code, not months later).

## 2. Key definitions
> **In one line:** the testing words used in this note, each in one sentence.
>
> **Picture:** a glossary at the start of a manual: read it once, come back when a word is unfamiliar.

- **System under test (SUT):** the class or method a test exercises.
- **Assertion:** a check that throws an error (`AssertionError` / `AssertionFailedError`) when the expected and actual values differ.
- **Test fixture:** the known state a test starts from (objects, data), usually built in `@BeforeEach`.
- **Test double:** any object standing in for a real dependency: a **dummy** (passed, never used), a **stub** (returns canned answers), a **fake** (a working light version, such as an in-memory repository), a **mock** (records calls so the test can verify them), a **spy** (a real object that also records calls).
- **Equivalence class:** a group of inputs the code should treat the same way; one test per class is usually enough.
- **Boundary value:** an input at the edge of a class (0, 1, max, max+1, empty, full), where bugs cluster.
- **Parameterized test:** one test method run with many input rows.
- **Regression test:** a test written for a bug that happened, so it can never come back silently.
- **Flaky test:** a test that sometimes passes and sometimes fails without any code change (time, order, threads, randomness).
- **Code coverage:** the share of lines or branches executed by the tests; necessary but not sufficient.
- **Mutation testing:** deliberately inserting small bugs (mutants) to see whether the tests catch ("kill") them.
- **Differential testing:** comparing an implementation against a simple, trusted one (a brute force) on many random inputs: how every practice set in these notes is verified.

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Annotation** | A label with `@` stuck on code; it does nothing by itself, but tools can read it | `@Test` |
| **Retention** | How long an annotation is kept: only in source, in the class file, or also at run time | `@Retention(RUNTIME)` |
| **Reflection** | A program looking at its own classes and methods while it runs, and calling them by name | `getDeclaredMethods()` |
| **Instance** | One object made from a class | `new LruCacheTest()` |
| **Fixture** | The things a test needs ready before it starts | a fresh cache in `@BeforeEach` |
| **Runner / engine** | The program that finds tests, runs them and counts passes and failures | JUnit Jupiter engine |
| **Launcher** | The part that starts the engine for Maven, Gradle or the IDE | JUnit Platform launcher |
| **Green / red** | All tests pass / at least one test fails | "the build is red" |
| **Delta (tolerance)** | How far apart two decimals may be and still count as equal | `1e-9` |
| **Seed** | The starting number of a random generator; the same seed gives the same "random" numbers | `new Random(42)` |
| **Shrinking** | Making a failing input smaller and smaller while it still fails | `[-11, -6, …]` → `[-10]` |
| **Brute force** | The slow but obviously correct way: try everything | check all pairs |
| **Invariant** | Something that must always be true | "the count equals the number of increments" |
| **Race** | Two threads touching the same data at once, so the result depends on luck | lost `n++` updates |
| **Latch** | A gate that holds threads until someone opens it | `CountDownLatch(1)` |
| **Mutant** | A copy of your code with one tiny bug planted on purpose | `<` changed to `<=` |
| **Equivalent mutant** | A planted change that doesn't change behaviour, so no test can catch it | `/ 2` vs `>>> 1` on non-negative numbers |
| **Dependency** | Something your class needs from outside | a mailer, a clock, a database |
| **Injection** | Handing a class its dependencies (usually through the constructor) instead of letting it `new` them | `new Checkout(gateway, mailer, clock)` |
| **Test-scoped** | A library used only to compile and run tests, never shipped | `<scope>test</scope>` |
| **Surefire / Failsafe** | Maven plugins that run unit tests / integration tests | `mvn test` / `mvn verify` |
| **Build agent** | The machine (often shared) where CI runs the build | a Jenkins worker |

## 3. A JUnit 5 test class, piece by piece
> **In one line:** JUnit 5 (the "Jupiter" API) finds methods annotated with `@Test`, creates a **new instance of the test class for every test method**, runs the `@BeforeEach` methods, the test, then the `@AfterEach` methods, and reports each test as passed, failed or skipped.
>
> **Picture:** a driving examiner with a checklist: before each candidate the car is reset (`@BeforeEach`), the candidate drives one test route (`@Test`), and the examiner writes pass or fail; one candidate's mistakes never carry over to the next.

```java
// JUnit 5 syntax: shown for reference (JUnit isn't installed on this box; section 4's harness runs the same tests)
import org.junit.jupiter.api.*;                                        // @Test, @BeforeEach, ...
import static org.junit.jupiter.api.Assertions.*;                      // assertEquals, assertThrows, ...
import org.junit.jupiter.params.ParameterizedTest;                     // parameterized tests are a separate package
import org.junit.jupiter.params.provider.CsvSource;                    // (artifact junit-jupiter-params, included in junit-jupiter)

class LruCacheTest {                                                   // package-private is enough in JUnit 5
    private LruCache<String, Integer> cache;                           // a fresh field for every test (new instance per test)

    @BeforeEach void setUp() { cache = new LruCache<>(2); }            // runs before EACH test: a clean fixture

    @Test @DisplayName("evicts the least recently used entry")          // a readable name in reports
    void evictsLeastRecentlyUsed() {                                   // not public, not static, returns void
        cache.put("a", 1); cache.put("b", 2);                          // Arrange
        cache.get("a");                                                // "a" becomes most recently used
        cache.put("c", 3);                                             // Act: over capacity
        assertAll(                                                     // check everything, report all failures
            () -> assertNull(cache.get("b")),                          // "b" was evicted
            () -> assertEquals(1, cache.get("a")),                     // "a" survived
            () -> assertEquals(3, cache.get("c")));                    // "c" is there
    }

    @Test void rejectsZeroCapacity() {                                 // error paths deserve tests too
        var ex = assertThrows(IllegalArgumentException.class, () -> new LruCache<>(0)); // returns the exception
        assertEquals("capacity must be positive", ex.getMessage());    // and its message can be checked
    }

    @ParameterizedTest                                                 // one method, many rows
    @CsvSource({"1, 1", "2, 2", "5, 2"})                               // puts, expected size
    void sizeNeverExceedsCapacity(int puts, int expected) {            // each CSV row becomes the arguments
        for (int i = 0; i < puts; i++) cache.put("k" + i, i);          // put several keys
        assertEquals(expected, cache.size());                          // capacity 2
    }
}
```

| Annotation / method | What it does | Hand-made harness equivalent (section 4) |
|---|---|---|
| `@Test` | marks a test method | our own `@Test` annotation, found by reflection |
| `@BeforeEach` / `@AfterEach` | run around every test | our `@BeforeEach` / `@AfterEach` |
| `@BeforeAll` / `@AfterAll` | run once per class (static methods by default) | code before/after the loop |
| `@DisplayName`, `@Nested`, `@Tag`, `@Disabled` | naming, grouping, filtering, skipping | method names; skipped by not annotating |
| `@ParameterizedTest` + `@ValueSource` / `@CsvSource` / `@MethodSource` | one test, many rows | a loop over rows inside one test |
| `@RepeatedTest(10)` | run a test 10 times | a loop |
| `@Timeout(1)` / `assertTimeout` | fail if too slow | measure `System.nanoTime()` and assert |
| `assertEquals(expected, actual)` | equality (with a `delta` for doubles) | `check.eq(expected, actual)` |
| `assertTrue`, `assertNull`, `assertSame`, `assertArrayEquals`, `assertIterableEquals` | other checks | `check.isTrue`, `check.arrEq` |
| `assertThrows(Type.class, executable)` | expects an exception, returns it | `check.throwsEx(Type.class, runnable)` |
| `assertAll(...)` | runs all checks, reports every failure | collect failures in a list |
| `assumeTrue(cond)` | skip (not fail) when a precondition is false | `return` early and count as skipped |

**Corners:**
- **New instance per test** is the default (`@TestInstance(Lifecycle.PER_METHOD)`), so instance fields never leak between tests; **static** fields do, and are a classic source of order-dependent tests.
- **Test methods don't have to be public** in JUnit 5 (they did in JUnit 4), but they can't be `private` or `static`, and must return `void`.
- **Argument order matters for messages:** `assertEquals(expected, actual)`. Swapping them gives a confusing "expected: <wrong> but was: <right>".
- **Doubles:** `assertEquals(0.3, 0.1 + 0.2)` fails; use `assertEquals(0.3, 0.1 + 0.2, 1e-9)`.
- **The order of test methods is deterministic but intentionally not obvious.** Never depend on it; `@TestMethodOrder` exists for rare cases.
- **JUnit 4 vs 5:** `@Before` → `@BeforeEach`, `@BeforeClass` → `@BeforeAll`, `@Test(expected = X.class)` → `assertThrows`, `@RunWith` → `@ExtendWith`, package `org.junit` → `org.junit.jupiter.api`.

## 4. A test harness in 60 lines (how JUnit works inside)
> **In one line:** a test framework is just a program that finds test methods (by annotation, via reflection), creates a fresh object for each, runs the setup methods and the test, treats any thrown `AssertionError` or exception as a failure, and prints a report; writing one yourself shows exactly what JUnit does for you.
>
> **Picture:** a quiz master with a stack of question cards: she picks up each card marked "question", resets the buzzer, reads it, notes right or wrong, and moves on even if a contestant gets one badly wrong.

How the pieces map to JUnit:
- **`@Test` and `@BeforeEach`** are our own annotations with `@Retention(RUNTIME)`, so reflection can see them at run time (JUnit's are declared the same way).
- **`run(Class)`** plays the role of JUnit's engine: `getDeclaredMethods()`, a new instance per test, setup first, then the test.
- **`Method.invoke` wraps whatever the test throws in an `InvocationTargetException`**; the cause is the real `AssertionError` (JUnit's `AssertionFailedError` extends it).
- **The non-zero return value** plays the role of Maven/Gradle failing the build when any test fails.

The tests below exercise solutions from earlier days: `lowerBound` (Day 20), balanced brackets (Day 17), interval merging (Day 39) and an LRU cache (Days 21 and 44). One test is deliberately wrong, to show a failure report.

```java
import java.lang.annotation.*;                                       // to declare our own annotations
import java.lang.reflect.*;                                          // to find and call test methods
import java.util.*;                                                  // lists, maps, arrays

public class MiniJUnit {                                             // one file, everything nested inside
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface Test { }       // like org.junit.jupiter.api.Test
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface BeforeEach { } // like @BeforeEach

    static final class Check {                                       // our Assertions class
        static void eq(Object expected, Object actual) {             // assertEquals(expected, actual)
            if (!Objects.equals(expected, actual)) throw new AssertionError("expected: <" + expected + "> but was: <" + actual + ">"); // JUnit-style message
        }
        static void isTrue(boolean cond, String msg) { if (!cond) throw new AssertionError(msg); } // assertTrue(cond, message)
        static void arrEq(int[] expected, int[] actual) {            // assertArrayEquals
            if (!Arrays.equals(expected, actual)) throw new AssertionError("expected: " + Arrays.toString(expected) + " but was: " + Arrays.toString(actual)); // contents, not identity
        }
        static <T extends Throwable> T throwsEx(Class<T> type, Runnable body) { // assertThrows(type, executable)
            try { body.run(); } catch (Throwable t) {                // run the code
                if (type.isInstance(t)) return type.cast(t);         // the expected exception: hand it back
                throw new AssertionError("expected " + type.getSimpleName() + " but got " + t); // a different exception
            }
            throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown"); // no exception at all
        }
    }

    static int run(Class<?> testClass) throws Exception {            // the runner: like JUnit's engine, very small
        int passed = 0, failed = 0;                                  // counters
        Method[] methods = testClass.getDeclaredMethods();           // every method of the class
        Arrays.sort(methods, Comparator.comparing(Method::getName)); // a deterministic order (JUnit's is deterministic too)
        for (Method m : methods) {                                   // each candidate
            if (!m.isAnnotationPresent(Test.class)) continue;        // only @Test methods
            Object instance = testClass.getDeclaredConstructor().newInstance(); // a NEW instance per test
            try {                                                    // the test may throw
                for (Method b : methods) if (b.isAnnotationPresent(BeforeEach.class)) b.invoke(instance); // fixtures first
                m.invoke(instance);                                  // the test itself
                passed++; System.out.println("  PASS " + m.getName()); // no exception = pass
            } catch (InvocationTargetException e) {                  // the test (or a fixture) threw
                failed++; System.out.println("  FAIL " + m.getName() + ": " + e.getCause().getMessage()); // report and carry on
            }
        }
        System.out.println("  " + passed + " passed, " + failed + " failed"); // the summary line
        return failed;                                               // non-zero means a red build
    }

    // ----- code under test: solutions from earlier days -----
    static int lowerBound(int[] a, int x) {                          // first index with a[i] >= x (Day 20 binary search)
        int lo = 0, hi = a.length;                                   // half-open range [lo, hi)
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (a[mid] < x) lo = mid + 1; else hi = mid; } // shrink
        return lo;                                                   // a.length if every element is smaller
    }
    static boolean balanced(String s) {                              // valid parentheses with a stack (Day 17)
        Deque<Character> st = new ArrayDeque<>();                    // open brackets
        for (char c : s.toCharArray()) {                             // scan
            if ("([{".indexOf(c) >= 0) st.push(c);                   // remember an opener
            else if (st.isEmpty() || "([{".indexOf(st.pop()) != ")]}".indexOf(c)) return false; // wrong or missing opener
        }
        return st.isEmpty();                                         // nothing left open
    }
    static int[][] merge(int[][] iv) {                               // merge overlapping intervals (Day 39)
        int[][] a = iv.clone(); Arrays.sort(a, Comparator.comparingInt(x -> x[0])); // sort a copy by start
        List<int[]> out = new ArrayList<>();                         // merged result
        for (int[] x : a) {                                          // sweep
            if (!out.isEmpty() && out.get(out.size() - 1)[1] >= x[0]) out.get(out.size() - 1)[1] = Math.max(out.get(out.size() - 1)[1], x[1]); // overlap: extend
            else out.add(new int[] {x[0], x[1]});                    // gap: start a new interval
        }
        return out.toArray(new int[0][]);                            // as an array
    }
    static final class Lru<K, V> extends LinkedHashMap<K, V> {       // LRU cache on LinkedHashMap (Days 21 and 44)
        private final int cap;                                       // capacity
        Lru(int cap) { super(16, 0.75f, true); if (cap <= 0) throw new IllegalArgumentException("capacity must be positive"); this.cap = cap; } // access order
        @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > cap; } // evict when over capacity
    }

    // ----- the tests -----
    public static class DsaTests {                                   // the test class: one method per test
        Lru<String, Integer> cache;                                  // fixture
        @BeforeEach void setUp() { cache = new Lru<>(2); }           // fresh for each test

        @Test void lowerBoundBoundaries() {                          // one equivalence class per row (section 5)
            int[] a = {1, 3, 3, 3, 7};                               // duplicates in the middle
            int[][] rows = {{0, 0}, {1, 0}, {2, 1}, {3, 1}, {7, 4}, {8, 5}}; // {x, expected}: below, first, between, duplicates, last, above
            for (int[] r : rows) Check.eq(r[1], lowerBound(a, r[0])); // a "parameterized" loop
            Check.eq(0, lowerBound(new int[0], 5));                  // empty array
        }
        @Test void balancedCases() {                                 // true and false classes
            for (String s : List.of("", "()", "([]{})", "((()))")) Check.isTrue(balanced(s), "should be balanced: " + s); // valid inputs
            for (String s : List.of("(", ")", "(]", "([)]", "())(")) Check.isTrue(!balanced(s), "should be unbalanced: " + s); // invalid inputs
        }
        @Test void mergeTouchingAndNested() {                        // touching and nested intervals are the corners
            int[][] got = merge(new int[][] {{5, 6}, {1, 3}, {3, 4}, {2, 2}}); // unsorted, touching [1,3]+[3,4], nested [2,2]
            Check.eq(2, got.length); Check.arrEq(new int[] {1, 4}, got[0]); Check.arrEq(new int[] {5, 6}, got[1]); // expected merge
        }
        @Test void lruEvictsLeastRecentlyUsed() {                    // behaviour over several calls
            cache.put("a", 1); cache.put("b", 2); cache.get("a"); cache.put("c", 3); // touch a, then overflow
            Check.eq(null, cache.get("b")); Check.eq(1, cache.get("a")); Check.eq(3, cache.get("c")); // b evicted
        }
        @Test void lruRejectsZeroCapacity() {                        // the error path
            IllegalArgumentException ex = Check.throwsEx(IllegalArgumentException.class, () -> new Lru<String, Integer>(0)); // must throw
            Check.eq("capacity must be positive", ex.getMessage());  // with a clear message
        }
        @Test void fixtureIsFresh() { Check.eq(0, cache.size()); cache.put("x", 1); } // passes in any order: new instance + @BeforeEach
        @Test void deliberatelyWrong() { Check.eq(4, lowerBound(new int[] {1, 2, 3}, 9)); } // shows what a failure looks like (expected 3)
    }

    public static void main(String[] args) throws Exception {        // the demo driver
        System.out.println("DsaTests:");                             // header
        int failures = run(DsaTests.class);                          // run every @Test
        System.out.println("exit code would be " + (failures == 0 ? 0 : 1)); // what a build tool does with the result
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
DsaTests:
  PASS balancedCases
  FAIL deliberatelyWrong: expected: <4> but was: <3>
  PASS fixtureIsFresh
  PASS lowerBoundBoundaries
  PASS lruEvictsLeastRecentlyUsed
  PASS lruRejectsZeroCapacity
  PASS mergeTouchingAndNested
  6 passed, 1 failed
exit code would be 1
```

What the output shows:
- **Six tests passed and one failed**, and the failure didn't stop the others: each test is isolated.
- **The failure message** follows JUnit's format, `expected: <4> but was: <3>`, which is why the expected value must come first.
- **`fixtureIsFresh` passes even though it runs after tests that filled the cache:** a new instance plus `@BeforeEach` gives every test a clean fixture.
- **"exit code would be 1"**: one red test makes the whole build red. That's the point: nobody can merge a regression without noticing.

**JUnit equivalents of the harness code:** `Check.eq` → `assertEquals`, `Check.isTrue(c, msg)` → `assertTrue(c, msg)`, `Check.arrEq` → `assertArrayEquals`, `Check.throwsEx` → `assertThrows`, the loop over `rows` → `@ParameterizedTest @CsvSource`, `run(...)` → the JUnit Platform launcher started by Maven Surefire or Gradle's `test` task.

## 5. What to test: equivalence classes and boundaries
> **In one line:** split the inputs into groups the code should treat alike (equivalence classes), test one typical value from each, then test the edges of every group (boundary values), because off-by-one bugs live at the edges.
>
> **Picture:** testing a lift's weight limit of 600 kg: you don't try every weight; you try 300 (fine), 599, 600 (still fine), 601 (alarm) and 0 (empty), and you've covered almost every way it can go wrong.

**Dry run: designing the `lowerBound(a, x)` tests** for `a = {1, 3, 3, 3, 7}`

| Class | x | Expected | Why this value |
|---|---|---|---|
| smaller than everything | 0 | 0 | the left edge: the loop must stop at index 0 |
| equal to the first element | 1 | 0 | boundary: `<` vs `<=` mistakes show here |
| between two elements | 2 | 1 | a value not present |
| equal to a run of duplicates | 3 | 1 | must return the **first** 3, not any 3 |
| equal to the last element | 7 | 4 | the right edge |
| larger than everything | 8 | 5 | returns `a.length`: callers must handle it |
| empty array | 5 | 0 | `hi = 0`, the loop never runs |

Seven rows, and each one targets a different way the code could be wrong. The harness test in section 4 checks all of them.

| Input type | Classes and boundaries to cover |
|---|---|
| integers | negative, 0, positive; min, min+1, max−1, max; `Integer.MIN_VALUE`/`MAX_VALUE` when overflow is possible |
| arrays / lists | empty, one element, two elements, all equal, sorted, reverse sorted, duplicates, very large |
| strings | empty, one character, spaces only, Unicode (é, emoji = 2 chars), very long |
| collections of intervals | touching (`[1,3]` and `[3,4]`), nested, identical, disjoint, unsorted |
| graphs | single node, disconnected, self-loop, cycle, multiple edges |
| objects | `null` arguments, optional fields missing, invalid states rejected |
| time | midnight, month end, leap day, daylight-saving change, time zones (Asia/Kolkata has none, other zones do) |
| concurrency | one thread, many threads, cancellation, timeout |

**Corners:**
- **Test the error paths:** invalid input should throw the documented exception with a useful message (`assertThrows`).
- **One logical behaviour per test**, named after it (`returnsFirstIndexOfDuplicates`), so a failing name explains the bug without opening the code.
- **Don't test private methods directly;** test them through the public behaviour. If that feels impossible, the class probably does too much (SRP, Day 51).
- **Don't re-implement the algorithm in the test** to compute the expected value; use hand-checked examples or a much simpler (brute-force) method.

## 6. Testing earlier DSA solutions, and differential testing
> **In one line:** for an algorithm, combine a few hand-checked examples (they document the behaviour) with a randomized comparison against a slow but obviously correct brute force (it finds the cases you didn't think of).
>
> **Picture:** checking a new calculator: you try a few sums you know by heart, then let a machine feed it thousands of random sums and compare with an old calculator you trust.

| Earlier problem | Hand-written cases that matter | Brute force for random testing |
|---|---|---|
| Binary search / lower bound (Day 20) | empty, missing below/above, duplicates | linear scan |
| Two Sum (Days 14 and 16) | negatives, the same value twice, no answer | all pairs O(n²) |
| Sliding window maximum (Days 15 and 38) | k = 1, k = n, decreasing input | max of each window |
| Merge intervals (Day 39) | touching, nested, unsorted | mark covered points on a small range |
| LRU cache (Days 21, 44) | capacity 1, `get` refreshes order, updating an existing key | a list moved by hand |
| Dijkstra (Day 27) | unreachable nodes, zero-weight edges, parallel edges | Bellman–Ford |
| Knapsack / DP (Days 28–29) | capacity 0, item heavier than capacity | try all subsets (n ≤ 15) |
| Topological sort (Day 26) | a cycle, several valid orders | check the property: every edge u → v has u before v |

**Property-based checks** test a rule instead of one answer: "the output of `sort` is ordered and is a permutation of the input", "`decode(encode(x)) == x`", "a topological order puts every edge forward". They are the right tool when many outputs are valid.

**Corners:**
- **Seed the random generator** (`new Random(42)`) and print the seed of a failing case, so it can be replayed; a test that fails once and can't be reproduced is useless.
- **Keep random inputs small** (n ≤ 8, values ≤ 10): small cases hit the corners more often and a failure is readable. Then shrink a failing case to the smallest one that still fails (practice problem 4 automates this).
- **Every bug found becomes a fixed regression test** with the shrunk input.

## 7. Exceptions, floating point and time limits
> **In one line:** check that bad input fails *the right way* (`assertThrows` returning the exception for further checks), compare doubles with a tolerance, and put a time limit on code that could hang.
>
> **Picture:** a fire drill checks not just that the alarm rings, but that it rings for the right reason and that everyone is out within three minutes.

```java
// JUnit 5 syntax
var ex = assertThrows(IllegalArgumentException.class, () -> account.withdraw(-5)); // passes only for this type (or a subtype)
assertTrue(ex.getMessage().contains("negative"));                     // check the message too
assertDoesNotThrow(() -> account.withdraw(5));                         // the happy path doesn't throw
assertEquals(0.3, 0.1 + 0.2, 1e-9);                                    // delta for doubles: 0.1 + 0.2 = 0.30000000000000004
assertTimeoutPreemptively(Duration.ofSeconds(1), () -> solver.solve(big)); // aborts if it runs too long
@Test @Timeout(2) void finishesQuickly() { solver.solve(big); }         // the same as an annotation
```

**Corners:**
- **`assertThrows` matches subtypes:** `assertThrows(RuntimeException.class, ...)` also passes for an `IllegalArgumentException`. Use the most specific type you promise.
- **Don't catch-and-ignore in tests** (`try { ... } catch (Exception e) { }`): it turns failures into passes. Let unexpected exceptions propagate; JUnit reports them as errors.
- **Never compare floating point with `==`** in tests or code; use a delta (absolute or relative) chosen from the problem's precision, or `BigDecimal` for money (Day 2).
- **`assertTimeout` vs `assertTimeoutPreemptively`:** the first waits for the code to finish and then fails if it was slow; the second runs it in another thread and abandons it at the deadline (careful with `ThreadLocal`-based transactions).

## 8. Test doubles: stubs, fakes, mocks and spies
> **In one line:** replace dependencies that are slow, unpredictable or have side effects (database, HTTP, clock, email) with stand-ins you control; this only works if the class receives its dependencies through its constructor (dependency inversion, Day 51).
>
> **Picture:** a flight simulator: pilots practise engine failures safely because the "engine" is a program the instructor controls, not a real one.

```java
interface PaymentGateway { boolean charge(String card, long cents); }  // the dependency, as an interface
interface Mailer { void send(String to, String text); }                // a side effect we don't want in tests
final class Checkout {                                                 // the SUT
    private final PaymentGateway gateway; private final Mailer mailer; private final Clock clock; // all injected
    Checkout(PaymentGateway g, Mailer m, Clock c) { gateway = g; mailer = m; clock = c; } // constructor injection
    String pay(String user, String card, long cents) {                 // the behaviour under test
        if (!gateway.charge(card, cents)) return "DECLINED";           // depends on the gateway's answer
        mailer.send(user, "Paid " + cents + " at " + clock.instant()); // side effect with a timestamp
        return "PAID";                                                 // success
    }
}

PaymentGateway alwaysOk = (card, cents) -> true;                       // STUB: a canned answer
List<String> sent = new ArrayList<>();                                 // what the mock records
Mailer recording = (to, text) -> sent.add(to + ": " + text);           // MOCK (hand-made): records calls for verification
Clock fixed = Clock.fixed(Instant.parse("2026-12-04T09:30:00Z"), ZoneOffset.UTC); // FAKE clock: time is now repeatable
String result = new Checkout(alwaysOk, recording, fixed).pay("asha", "4111", 500); // act
// assert: result is "PAID" and sent == ["asha: Paid 500 at 2026-12-04T09:30:00Z"]
```

| Double | What it does | Hand-made | Mockito equivalent |
|---|---|---|---|
| Dummy | fills a parameter, never used | `null` or any object | `mock(X.class)` |
| Stub | returns canned answers | a lambda returning a constant | `when(g.charge(any(), anyLong())).thenReturn(true)` |
| Fake | a real but light implementation | `HashMap`-backed repository, `Clock.fixed` | (write it yourself) |
| Mock | records calls; the test verifies them | a lambda appending to a list | `verify(mailer).send(eq("asha"), anyString())`, `verify(m, never()).send(any(), any())` |
| Spy | a real object that also records calls | a decorator around the real one (Day 51) | `spy(realObject)` |

**Corners:**
- **`new` inside the class kills testability:** `private final Mailer mailer = new SmtpMailer();` can't be replaced. Inject it (Spring does this for you).
- **Time and randomness are dependencies too:** inject `java.time.Clock` (`Clock.fixed` / `Clock.offset` in tests) and a seeded `Random` or a `Supplier<UUID>`.
- **Don't mock what you don't own** too eagerly (JDBC, HTTP clients): prefer a fake or an integration test for that boundary, and mock your own interface around it.
- **Over-mocking** (verifying every internal call) makes tests break on every refactoring even when behaviour is unchanged. Verify outcomes and important side effects, not implementation steps.
- **Mockito setup in JUnit 5:** `@ExtendWith(MockitoExtension.class)`, fields with `@Mock`, the SUT with `@InjectMocks`; strict stubs report stubbings that the test never used.

## 9. Test lifecycle and isolation
> **In one line:** JUnit runs `@BeforeAll` once, then for **each** test a new instance, `@BeforeEach`, the test and `@AfterEach`, then `@AfterAll` once; tests must pass in any order and any subset, so nothing may leak through static fields, files, system properties or the database.
>
> **Picture:** hotel rooms: each guest (test) gets a freshly cleaned room (fixture); if housekeeping (setup) skips a room, the next guest finds someone else's mess and blames the hotel.

**Dry run: lifecycle of a class with two tests**

| Step | Call | Instance |
|---|---|---|
| 1 | `@BeforeAll static init()` | (none: static) |
| 2 | constructor | #1 |
| 3 | `@BeforeEach setUp()` | #1 |
| 4 | `@Test testA()` | #1 |
| 5 | `@AfterEach tearDown()` | #1 |
| 6 | constructor | #2 (a new one) |
| 7 | `@BeforeEach setUp()` | #2 |
| 8 | `@Test testB()` | #2 |
| 9 | `@AfterEach tearDown()` | #2 |
| 10 | `@AfterAll static done()` | (none) |

Section 13 prints this exact sequence from the hand-made runner.

**Corners:**
- **`@AfterEach` runs even when the test fails**: clean up there (delete temp files, close connections), not at the end of the test body.
- **Static caches and singletons leak state between tests** (Day 51): reset them in `@BeforeEach`, or better, inject them.
- **Temp files:** JUnit's `@TempDir Path dir` gives each test a fresh directory and deletes it afterwards.
- **Order-dependent tests** pass in the IDE (one order) and fail on the build server (another order, or a subset). Practice problem 5 finds them.
- **`@TestInstance(Lifecycle.PER_CLASS)`** reuses one instance for all tests (and allows non-static `@BeforeAll`); use it only when setup is expensive and the state is read-only.

## 10. Parameterized and table-driven tests
> **In one line:** when the same behaviour must hold for many inputs, write one test method and feed it a table of rows, so adding a case is one line and the report shows each row separately.
>
> **Picture:** a teacher grading with an answer key: one marking procedure, many answer sheets.

```java
// JUnit 5 syntax (junit-jupiter-params)
@ParameterizedTest(name = "lowerBound({0}) = {1}")                     // each row named in the report
@CsvSource({"0, 0", "1, 0", "2, 1", "3, 1", "7, 4", "8, 5"})           // the section 5 table
void lowerBoundRows(int x, int expected) { assertEquals(expected, lowerBound(A, x)); } // one row per call

@ParameterizedTest @ValueSource(strings = {"", "()", "([]{})"})        // a single column
void balancedInputs(String s) { assertTrue(balanced(s)); }             // runs 3 times

@ParameterizedTest @MethodSource("randomCases")                        // rows produced by code
void matchesBruteForce(int[] a, int x) { assertEquals(linear(a, x), lowerBound(a, x)); } // differential test
static Stream<Arguments> randomCases() { var r = new Random(42); return Stream.generate(() -> Arguments.of(randomSorted(r), r.nextInt(10))).limit(200); } // 200 seeded cases
```

**`@CsvSource` rules worth knowing** (JUnit 5 defaults): the delimiter is `,`; surrounding whitespace is trimmed; the quote character is `'`, so `'a, b'` is one value; `''` is an empty string; an **empty unquoted value is `null`**. `textBlock = """ ... """` (JUnit 5.8.1+) lets you write the table as a text block (Day 52).

**Corners:**
- **Each row is a separate test in the report**, so one failing row doesn't hide the others (unlike a plain loop that stops at the first failure, as the hand-made version does).
- **Arguments are converted automatically** from strings to `int`, `long`, enums, `LocalDate`, etc.
- **Don't put logic in the table** (`expected = x * 2`): the table is the specification, written by hand.

## 11. Testing concurrent code (the basics)
> **In one line:** a passing concurrency test proves little (the bad interleaving may simply not have happened), so make races likely (many threads, many repetitions, a start latch), check invariants afterwards, and prefer designs that are easy to test (immutable data, confined state).
>
> **Picture:** testing a door lock by having 50 people try the handle at the same moment, 1,000 times, rather than one person once.

```java
int threads = 8, perThread = 100_000;                                  // enough work to overlap
Counter c = new Counter();                                             // the SUT
CountDownLatch start = new CountDownLatch(1);                          // all threads begin together
try (var pool = Executors.newFixedThreadPool(threads)) {               // Java 19+: close() waits
    for (int t = 0; t < threads; t++) pool.submit(() -> { start.await(); for (int i = 0; i < perThread; i++) c.increment(); return null; }); // race
    start.countDown();                                                 // go
}
assertEquals(threads * perThread, c.get());                            // fails for a plain count++ (Day 48), passes for AtomicLong
```

**Corners:**
- **A race test can pass by luck;** repeat it (`@RepeatedTest(20)`), and use tools (thread sanitizers, jcstress for the JVM memory model) for serious work.
- **Never use `Thread.sleep` to wait for a result**: it's slow and flaky. Wait on a latch, a `Future.get(timeout)`, or poll with a deadline (Awaitility).
- **Test the logic single-threaded first;** test thread safety separately.

## 12. Coverage and mutation testing
> **In one line:** coverage tells you which code your tests *executed*; mutation testing tells you whether they would *notice* if that code were wrong, which is what you really want to know.
>
> **Picture:** a security guard who walks past every door (coverage) vs one who actually tries every handle (mutation testing).

| Measure | Counts | Tool | Limit |
|---|---|---|---|
| Line coverage | lines executed at least once | JaCoCo (Maven/Gradle plugin, IntelliJ) | a line can run with no assertion checking it |
| Branch coverage | both outcomes of every `if`/loop condition | JaCoCo | still says nothing about the values checked |
| Mutation score | mutants killed / mutants created | PIT (pitest) | slower; some mutants are equivalent (can't be killed) |

**Typical mutants** (what PIT does to your bytecode): `<` → `<=`, `+` → `-`, `return x` → `return 0`, negate a condition, remove a method call. A test suite "kills" a mutant if at least one test fails on it. Section 13 runs a hand-made mutation test on `lowerBound`: the boundary tests from section 5 kill the mutants that a single "typical" test misses.

**Dry run: the mutant `hi = a.length - 1` against two tests** (`a = {1, 3, 3, 3, 7}`)

| Step | Test `x = 3` (typical), mutant | Test `x = 8` (above all), mutant | Test `x = 8`, real code |
|---|---|---|---|
| start | lo 0, hi 4 | lo 0, hi 4 | lo 0, hi 5 |
| 1 | mid 2, a=3 not < 3 → hi 2 | mid 2, a=3 < 8 → lo 3 | mid 2, a=3 < 8 → lo 3 |
| 2 | mid 1, a=3 not < 3 → hi 1 | mid 3, a=3 < 8 → lo 4 | mid 4, a=7 < 8 → lo 5 |
| 3 | mid 0, a=1 < 3 → lo 1 | lo = hi = 4, stop | lo = hi = 5, stop |
| result | 1 = expected 1 → **mutant survives** | 4 ≠ expected 5 → **mutant killed** | 5 ✓ |

The typical test can't see the bug, because the mutant only differs when the answer is "past the end". Only a boundary test kills it.

**Corners:**
- **100% coverage with no assertions is possible**, and worthless. Coverage is a floor (find untested code), not a goal.
- **Aim for meaningful branch coverage of business logic** (pricing, permissions, state transitions); don't chase coverage of getters and generated code.
- **A surviving mutant** means either a missing test (add one at that boundary) or an equivalent mutant (the change doesn't alter behaviour, e.g. `>>> 1` vs `/ 2` on non-negative numbers).

## 13. How it works inside: lifecycle, differential and mutation testing, doubles, order and races
> **In one line:** the program below extends the harness with `@BeforeAll`/`@AfterAll`/`@AfterEach` and runs the experiments that sections 6 to 12 describe: the exact lifecycle order, a seeded differential test that finds a bug's smallest failing input, a hand-made mutation test comparing a weak and a boundary test suite, stubs/mocks/fake clock, order-dependent tests caused by a static field, a race that a concurrency test catches, and the floating-point trap.
>
> **Picture:** a crash-test lab: instead of trusting that the car is safe, you deliberately crash it in controlled ways and measure what happens.

What happens underneath:
- **`finally` around the test** is why `@AfterEach` runs even when the test fails (JUnit does the same).
- **The differential test** walks sizes 0, 1, 2, … with a fixed seed, so the first failure is also a smallest one and can be replayed exactly.
- **Mutants are just alternative implementations;** PIT creates them by rewriting bytecode, here they are written by hand. A mutant that loops forever is cut off after 100 steps, the way a test timeout would.
- **The race** comes from `n++` being three steps (read, add, write; Day 48), while `AtomicLong` uses a CPU compare-and-swap.

```java
import java.lang.annotation.*;                                       // our annotations
import java.lang.reflect.*;                                          // reflection-based runner
import java.time.*;                                                  // Clock, Instant
import java.util.*;                                                  // collections, Random
import java.util.concurrent.*;                                       // executors, latch
import java.util.concurrent.atomic.*;                                // AtomicLong
import java.util.function.*;                                         // BiFunction

public class TestingInside {                                         // one file, everything nested inside
    @Retention(RetentionPolicy.RUNTIME) @interface Test { }          // marks tests
    @Retention(RetentionPolicy.RUNTIME) @interface BeforeEach { }    // runs before each test
    @Retention(RetentionPolicy.RUNTIME) @interface AfterEach { }     // runs after each test
    @Retention(RetentionPolicy.RUNTIME) @interface BeforeAll { }     // static, once before all
    @Retention(RetentionPolicy.RUNTIME) @interface AfterAll { }      // static, once after all

    static final List<String> trace = new ArrayList<>();             // what the runner did, in order

    static List<String> runAll(Class<?> c, List<String> order) throws Exception { // runs tests in the given order, returns failures
        List<String> failures = new ArrayList<>();                   // failing test names
        for (Method m : c.getDeclaredMethods()) if (m.isAnnotationPresent(BeforeAll.class)) m.invoke(null); // static setup once
        for (String name : order) {                                  // each test, in the requested order
            Object inst = c.getDeclaredConstructor().newInstance();  // a new instance per test
            try {                                                    // the test may throw
                for (Method m : c.getDeclaredMethods()) if (m.isAnnotationPresent(BeforeEach.class)) m.invoke(inst); // setup
                c.getDeclaredMethod(name).invoke(inst);              // the test
            } catch (InvocationTargetException e) { failures.add(name + " (" + e.getCause().getMessage() + ")"); } // record the failure
            finally { for (Method m : c.getDeclaredMethods()) if (m.isAnnotationPresent(AfterEach.class)) m.invoke(inst); } // teardown ALWAYS runs
        }
        for (Method m : c.getDeclaredMethods()) if (m.isAnnotationPresent(AfterAll.class)) m.invoke(null); // static teardown once
        return failures;                                             // empty = green
    }

    public static class Lifecycle {                                  // part 1: the dry run of section 9
        static int instances = 0; final int id = ++instances;        // numbers each new instance
        public Lifecycle() { trace.add("constructor #" + id); }      // visible construction
        @BeforeAll static void init() { trace.add("@BeforeAll"); }   // once
        @BeforeEach void setUp() { trace.add("@BeforeEach #" + id); } // before each test
        @Test void testA() { trace.add("testA #" + id); }            // first test
        @Test void testB() { trace.add("testB #" + id); throw new AssertionError("boom"); } // fails, yet @AfterEach still runs
        @AfterEach void tearDown() { trace.add("@AfterEach #" + id); } // after each test
        @AfterAll static void done() { trace.add("@AfterAll"); }     // once
    }

    public static class Leaky {                                      // part 5: tests sharing static state
        static List<String> registry = new ArrayList<>();            // a static "singleton" registry (Day 51)
        @Test void registersUser() { registry.add("asha"); if (registry.size() != 1) throw new AssertionError("size " + registry.size()); } // assumes empty
        @Test void startsEmpty() { if (!registry.isEmpty()) throw new AssertionError("registry not empty: " + registry); } // assumes empty
    }

    static int lowerBound(int[] a, int x) {                          // the code under test (Day 20)
        int lo = 0, hi = a.length;                                   // [lo, hi)
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (a[mid] < x) lo = mid + 1; else hi = mid; } // binary search
        return lo;                                                   // first index with a[i] >= x
    }
    static int linear(int[] a, int x) { int i = 0; while (i < a.length && a[i] < x) i++; return i; } // the trusted brute force

    static int buggyLowerBound(int[] a, int x) {                     // a plausible bug: closed range with hi = a.length - 1
        int lo = 0, hi = a.length - 1;                               // forgets the "past the end" answer
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (a[mid] < x) lo = mid + 1; else hi = mid; } // same loop
        return lo;                                                   // wrong when x is larger than everything
    }

    interface Search { int find(int[] a, int x); }                   // a mutant is just another implementation
    static Search mutant(int kind) {                                 // hand-made mutation operators
        return (a, x) -> {                                           // the mutant, as a lambda
            int lo = 0, hi = kind == 3 ? a.length - 1 : a.length, steps = 0; // mutant 3: hi = a.length - 1
            while (lo < hi) {                                        // the loop
                if (++steps > 100) return -999;                      // a hang counts as a failure (like a test timeout)
                int mid = kind == 4 ? (lo + hi) / 2 : (lo + hi) >>> 1; // mutant 4: /2 instead of >>>1 (equivalent here)
                boolean goRight = kind == 1 ? a[mid] <= x : a[mid] < x; // mutant 1: < becomes <=
                if (goRight) lo = kind == 2 ? mid : mid + 1; else hi = mid; // mutant 2: mid + 1 becomes mid
            }
            return kind == 5 ? Math.max(0, lo - 1) : lo;             // mutant 5: off-by-one on return
        };
    }
    static boolean suitePasses(Search s, int[][] rows, int[] arr) {  // run a table of {x, expected} rows
        for (int[] r : rows) if (s.find(arr, r[0]) != r[1]) return false; // any wrong row fails the suite
        return true;                                                 // all rows right
    }

    interface PaymentGateway { boolean charge(String card, long cents); } // dependencies of Checkout
    interface Mailer { void send(String to, String text); }          // a side effect
    record Checkout(PaymentGateway gateway, Mailer mailer, Clock clock) { // the SUT, dependencies injected
        String pay(String user, String card, long cents) {           // behaviour under test
            if (!gateway.charge(card, cents)) return "DECLINED";     // ask the gateway
            mailer.send(user, "Paid " + cents + " at " + clock.instant()); // e-mail with a timestamp
            return "PAID";                                           // success
        }
    }

    static final class Counter { long n; void inc() { n++; } }       // not thread-safe (Day 48)

    public static void main(String[] args) throws Exception {        // the demo driver
        runAll(Lifecycle.class, List.of("testA", "testB"));          // a fixed order for the demo
        System.out.println("1. lifecycle: " + String.join(" -> ", trace)); // matches the dry run of section 9

        Random rnd = new Random(42); int cases = 0; String firstBug = null; // seeded: failures can be replayed
        for (int n = 0; n <= 8 && firstBug == null; n++)             // small sizes first: the first failure is already small
            for (int t = 0; t < 1000; t++) {                         // many random arrays per size
                int[] a = rnd.ints(n, 0, 6).sorted().toArray(); int x = rnd.nextInt(8); cases++; // sorted input, small values
                if (lowerBound(a, x) != linear(a, x)) throw new AssertionError("real bug: " + Arrays.toString(a) + " x=" + x); // the real code must agree
                if (firstBug == null && buggyLowerBound(a, x) != linear(a, x)) firstBug = Arrays.toString(a) + " x=" + x + " expected " + linear(a, x) + " got " + buggyLowerBound(a, x); // first failure of the buggy one
            }
        System.out.println("2. differential test (seed 42): lowerBound agreed with the brute force on " + cases + " cases; the buggy version first failed on " + firstBug); // smallest failing case

        int[] arr = {1, 3, 3, 3, 7};                                 // the section 5 array
        int[][] weak = {{3, 1}};                                     // one "typical" test
        int[][] strong = {{0, 0}, {1, 0}, {2, 1}, {3, 1}, {7, 4}, {8, 5}}; // the boundary table
        StringBuilder mut = new StringBuilder(); int killedWeak = 0, killedStrong = 0; // results
        String[] names = {"", "< to <=", "mid+1 to mid", "hi=len-1", "/2 for >>>1", "return lo-1"}; // what each mutant changes
        for (int k = 1; k <= 5; k++) {                               // each mutant
            boolean kw = !suitePasses(mutant(k), weak, arr), ks = !suitePasses(mutant(k), strong, arr) || !suitePasses(mutant(k), new int[][] {{5, 0}}, new int[0]); // killed = some test fails
            if (kw) killedWeak++; if (ks) killedStrong++;            // count kills
            mut.append(names[k]).append(kw ? " killed" : " SURVIVED").append('/').append(ks ? "killed" : "SURVIVED").append("; "); // weak/strong verdicts
        }
        System.out.println("3. mutation testing (weak suite/boundary suite): " + mut + "score " + killedWeak + "/5 vs " + killedStrong + "/5"); // the boundary suite kills more

        List<String> sent = new ArrayList<>();                       // the hand-made mock's record
        Mailer mock = (to, text) -> sent.add(to + ": " + text);      // records every call
        Clock fixed = Clock.fixed(Instant.parse("2026-12-04T09:30:00Z"), ZoneOffset.UTC); // a fake, repeatable clock
        String ok = new Checkout((c, cents) -> true, mock, fixed).pay("asha", "4111", 500); // stub: approve
        String declined = new Checkout((c, cents) -> false, mock, fixed).pay("ravi", "4000", 900); // stub: decline
        System.out.println("4. test doubles: " + ok + ", " + declined + ", mails sent " + sent + " (exactly one: the declined payment sent none)"); // verify outcomes and side effects

        Leaky.registry.clear(); List<String> f1 = runAll(Leaky.class, List.of("startsEmpty", "registersUser")); // one order
        Leaky.registry.clear(); List<String> f2 = runAll(Leaky.class, List.of("registersUser", "startsEmpty")); // the other order
        System.out.println("5. order dependence: order A failures " + f1 + "; order B failures " + f2); // same tests, different results

        Counter plain = new Counter(); AtomicLong atomic = new AtomicLong(); // two counters
        CountDownLatch start = new CountDownLatch(1);                // start all threads together
        try (var pool = Executors.newFixedThreadPool(8)) {           // 8 threads
            for (int t = 0; t < 8; t++) pool.submit(() -> { start.await(); for (int i = 0; i < 100_000; i++) { plain.inc(); atomic.incrementAndGet(); } return null; }); // race
            start.countDown();                                       // go
        }
        System.out.println("6. concurrency test, expected 800000: plain counter " + (plain.n == 800_000 ? "passed (by luck)" : "FAILED, lost " + (800_000 - plain.n) + " updates") + "; AtomicLong " + atomic.get()); // the race shows up

        boolean exact = 0.1 + 0.2 == 0.3, close = Math.abs(0.1 + 0.2 - 0.3) < 1e-9; // == vs delta
        System.out.println("7. doubles: 0.1 + 0.2 == 0.3 is " + exact + ", within 1e-9 is " + close + "; assertThrows-style check of a subtype: " + (new IllegalArgumentException() instanceof RuntimeException)); // why assertEquals needs a delta
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. lifecycle: @BeforeAll -> constructor #1 -> @BeforeEach #1 -> testA #1 -> @AfterEach #1 -> constructor #2 -> @BeforeEach #2 -> testB #2 -> @AfterEach #2 -> @AfterAll
2. differential test (seed 42): lowerBound agreed with the brute force on 2000 cases; the buggy version first failed on [2] x=4 expected 1 got 0
3. mutation testing (weak suite/boundary suite): < to <= killed/killed; mid+1 to mid killed/killed; hi=len-1 SURVIVED/killed; /2 for >>>1 SURVIVED/SURVIVED; return lo-1 killed/killed; score 3/5 vs 4/5
4. test doubles: PAID, DECLINED, mails sent [asha: Paid 500 at 2026-12-04T09:30:00Z] (exactly one: the declined payment sent none)
5. order dependence: order A failures []; order B failures [startsEmpty (registry not empty: [asha])]
6. concurrency test, expected 800000: plain counter FAILED, lost 241833 updates; AtomicLong 800000
7. doubles: 0.1 + 0.2 == 0.3 is false, within 1e-9 is true; assertThrows-style check of a subtype: true
```

What the output shows:
- **Part 1:** exactly the dry run of section 9: one `@BeforeAll`, a new instance (#1, #2) per test, `@AfterEach` even after `testB` failed, one `@AfterAll`.
- **Part 2:** the real `lowerBound` agreed with the linear brute force on every case; the buggy closed-range version failed first on the tiny input `[2]` with `x = 4` (expected 1, got 0): the "larger than everything" boundary from section 5, found automatically.
- **Part 3:** the single typical test killed 3 of 5 mutants, the boundary table 4 of 5. The `hi = len − 1` mutant survives a typical test and dies on the "larger than everything" row. The `/2` mutant survives everything because it is **equivalent** (indices are never negative, so `(lo + hi) / 2 == (lo + hi) >>> 1` here; only overflow at huge sizes would tell them apart).
- **Part 4:** the stubbed gateway decided the path, the hand-made mock recorded exactly one e-mail (the declined payment sent none), and the fixed clock made the timestamp repeatable.
- **Part 5:** the same two tests pass in one order and fail in the other, because a static list leaks between them. That's the classic "green locally, red on the build server".
- **Part 6:** the plain counter lost a large number of the 800,000 updates (the exact number varies per run; it can, rarely, pass by luck), while `AtomicLong` was exact.
- **Part 7:** `0.1 + 0.2 == 0.3` is false, so `assertEquals` on doubles needs a delta; and a subtype exception satisfies a check for its supertype, which is why `assertThrows` should name the most specific type.

## 14. Using real JUnit 5 in a project (Maven, Gradle, IDE)
> **In one line:** in a real project you don't write the harness; you add the `junit-jupiter` dependency, put tests in `src/test/java`, and let Maven Surefire, Gradle or the IDE run them, while the ideas from sections 4 to 13 stay exactly the same.
>
> **Picture:** sections 4 and 13 were building a bicycle to understand how it works; this section is buying one from the shop.

JUnit isn't installed on this box, so nothing in this section was run here; it's the standard setup you'll meet at work.

Maven (`pom.xml`): one test-scoped dependency; Surefire finds and runs the tests during `mvn test`:

```xml
<dependency>
  <groupId>org.junit.jupiter</groupId>
  <artifactId>junit-jupiter</artifactId>   <!-- API + parameterized tests + engine -->
  <version>5.10.2</version>               <!-- any current 5.x; often managed by a BOM or the parent POM -->
  <scope>test</scope>                      <!-- never shipped in the WAR/JAR -->
</dependency>
```

**Versions in December 2026:** the newest release is **JUnit 6** (6.1.3 when this was checked on docs.junit.org). It keeps the same Jupiter API and package names (`org.junit.jupiter.api`), so everything in this note works unchanged, but it needs **Java 17 or newer** to run the tests (it can still test code compiled for older Java). Projects on JUnit 5.x (like the 5.10.2 above) are still very common.

Gradle (`build.gradle`):

```text
dependencies {
    testImplementation 'org.junit.jupiter:junit-jupiter:5.10.2'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'   // current Gradle docs list this line too; Gradle 9 needs it
}
test { useJUnitPlatform() }        // without this line Gradle finds no JUnit 5 tests
```

| Task | Maven | Gradle |
|---|---|---|
| Run all unit tests | `mvn test` | `./gradlew test` |
| One class | `mvn -Dtest=LruCacheTest test` | `./gradlew test --tests '*LruCacheTest'` |
| One method | `mvn -Dtest=LruCacheTest#evictsLeastRecentlyUsed test` | `./gradlew test --tests '*LruCacheTest.evictsLeastRecentlyUsed'` |
| Reports | `target/surefire-reports/` (XML read by Jenkins and others) | `build/reports/tests/test/index.html` |
| Integration tests | Failsafe plugin, classes named `*IT` (`mvn verify`) | a separate source set or task |
| Skip tests (avoid!) | `-DskipTests` | `-x test` |

Things that trip people up:
- **Surefire only picks up classes named** `Test*`, `*Test`, `*Tests` or `*TestCase` by default. A class called `LruCacheCheck` is silently never run.
- **Very old Surefire versions** (before 2.22) don't know the JUnit Platform and run zero tests without complaining; keep the plugin current.
- **Mixing JUnit 4 and 5 imports** (`org.junit.Test` vs `org.junit.jupiter.api.Test`) in one class: the "wrong" tests silently don't run. JUnit 4 tests need the Vintage engine to run on the JUnit 5 platform (the Vintage engine is deprecated in JUnit 6: use it only while migrating).
- **Mockito:** add `mockito-core` (and `mockito-junit-jupiter` for `@ExtendWith(MockitoExtension.class)`), test-scoped.

A few JUnit 5 features that the harness didn't imitate, worth knowing by name:

| Feature | What it does |
|---|---|
| `assertAll(...)` | runs several assertions and reports **all** failures, not just the first |
| `@DisplayName("evicts the oldest key")` | a readable name in reports |
| `@Nested` | an inner (non-static) class grouping tests that share a setup ("when the cache is full…") |
| `@Disabled("JIRA-123")` | skips a test, visibly, with a reason |
| `@Tag("slow")` | lets the build include or exclude groups of tests |
| `assumeTrue(cond)` | aborts (skips) the test instead of failing it when an assumption doesn't hold, e.g. "only on Linux" |
| `@TempDir Path dir` | a fresh temporary folder per test, deleted afterwards: ideal for Day 50 file I/O code |
| `@RepeatedTest(100)` | runs a test many times, useful for hunting flaky behaviour |

## 15. Common mistakes
> **In one line:** the testing mistakes that make suites slow, flaky or useless, and that reviewers and interviewers look for.
>
> **Picture:** smoke detectors without batteries: they hang on the ceiling looking reassuring and protect nothing.

1. **Tests with no assertion** (they call the code and pass whatever it does), or that print results for a human to check.
2. **Only the happy path:** no empty input, single element, duplicates, "not found", negative or overflow cases (section 5).
3. **`assertEquals(actual, expected)`**: the arguments swapped, so the failure message lies about which value was wrong.
4. **`assertEquals` on doubles without a delta**, or on arrays (compares references; use `assertArrayEquals`).
5. **Shared mutable state:** static fields or a shared object changed by tests, so results depend on the order (section 13, part 5).
6. **Real time, randomness and network inside unit tests:** `LocalDate.now()`, unseeded `Random`, a real HTTP call. Inject a `Clock`, seed the generator, stub the client.
7. **`Thread.sleep` to "wait" for async work**: slow and flaky. Wait on a latch or future with a timeout.
8. **Over-mocking:** mocking value objects, collections or the class under test itself; verifying every internal call, so any refactor breaks the test.
9. **Catching the exception yourself** with `try { …; } catch (Exception e) { }` and no `fail()`: the test passes when nothing is thrown.
10. **`assertThrows(Exception.class, …)`** too broad: an unrelated NPE also passes. Name the specific type and check the message.
11. **Testing private methods by reflection** instead of through the public behaviour that uses them.
12. **Chasing 100% coverage** with assertion-free tests, instead of asking whether the tests would catch a bug (mutation score).
13. **Ignoring or `@Disabled`-ing a flaky test forever** instead of finding the cause (shared state, time, ordering, a race).
14. **Huge test methods testing ten things**, so the first failure hides the other nine and the name says nothing.

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write a test class or review one.
>
> **Picture:** a pilot's checklist: boring, quick, and the reason the plane lands.

| Corner | What to check | Example |
|---|---|---|
| **Assertion** | Every test asserts something specific; expected value first | `assertEquals(4, lowerBound(a, 7))` |
| **Empty and one** | Empty input, a single element, all elements equal | `[]`, `[5]`, `[3,3,3]` |
| **Boundaries** | Smallest, largest, just below and just above each limit | `x` below all, equal to first, above all |
| **Not found** | The "absent" answer and its convention | `-1`, `Optional.empty()`, insertion point |
| **Errors** | Invalid input throws the documented exception with a useful message | `assertThrows(IllegalArgumentException.class, …)` |
| **Big and overflow** | Large `n` within the time limit; values near `Integer.MAX_VALUE` | `assertTimeout`, `long` sums |
| **Doubles** | Compared with a delta | `assertEquals(0.3, x, 1e-9)` |
| **Isolation** | No static state, no order dependence; a fresh fixture per test | `@BeforeEach` builds the object |
| **Determinism** | No real clock, unseeded randomness, network or sleeps | `Clock.fixed`, `new Random(42)` |
| **Doubles (test)** | Stubs for queries, mocks only for important side effects | verify the e-mail, not every getter |
| **Differential** | A brute force and a seeded random loop for tricky algorithms | Two Sum vs O(n²) |
| **Names** | The name says the behaviour and the condition | `returnsLengthWhenXIsLargerThanAll` |
| **Speed** | The unit suite runs in seconds | nothing above ~100 ms per test |

### More corners (checked in the runnable sections below)
- **Arrays compare by identity with `equals`:** `a.equals(b)` and `Objects.equals(a, b)` are false for two arrays with the same contents; only `Arrays.equals` (JUnit: `assertArrayEquals`) looks inside (18b, trace 1; 18c).
- **Boxed doubles compare bits:** `Double.valueOf(NaN).equals(NaN)` is true while `NaN == NaN` is false, and `0.0 == -0.0` is true while the boxed `equals` says false. Know which one your assertion uses (18b, trace 1).
- **An annotation without `@Retention(RUNTIME)` is invisible to a runner:** the default (`CLASS`) keeps it in the class file, but `isAnnotationPresent` says false. A home-made `@Test` without it runs zero tests silently (18b, trace 2).
- **`Method.invoke` wraps the test's exception** in `InvocationTargetException`; report `getCause()`, not the wrapper (18b, trace 3).
- **`getDeclaredMethods()` promises no order:** a runner sorts or orders them itself; a test suite must never depend on that order (18b, trace 3).
- **`ThreadLocalRandom` can't be seeded** (`setSeed` throws `UnsupportedOperationException`): code that should be testable with replayable randomness must take a `Random` (or a `RandomGenerator`) as a dependency (18b, trace 4).
- **The same instant has different dates in different zones:** 31 December 20:00 UTC is already 1 January 2027 in Asia/Kolkata, so a "this year" calculation flips. Fix the clock *and* the zone in tests (18b, trace 5).
- **The first random failure is usually big; shrink it** before turning it into a regression test (18b, trace 6).
- **A catch-and-ignore test passes even when nothing is thrown;** the old pattern needs `fail()` after the call, and `assertThrows` does both jobs (18b, trace 7).
- **One leaky static field made 5 of 6 test orders fail;** a reset before each test made all 6 pass (18b, trace 8).
- **`new Random(seed)` is a fully specified algorithm,** so the same seed gives the same numbers on every JVM, and `Collections.shuffle(list, new Random(seed))` gives the same order: good for replaying "random order" runs (18c).
- **Gradle's current docs add `testRuntimeOnly 'org.junit.platform:junit-platform-launcher'`** next to `junit-jupiter` (section 14); without it, newer Gradle versions can't start the tests.

## 17. Interview questions with answers
> **In one line:** the unit-testing questions that come up in Java interviews, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What makes a good unit test?** FIRST: fast, isolated (independent), repeatable, self-validating (asserts, no human check), timely. It tests one behaviour, follows Arrange–Act–Assert, and its name says what broke.
2. **What's the difference between `@BeforeEach` and `@BeforeAll`?** `@BeforeEach` runs before every test on the fresh instance; `@BeforeAll` runs once per class and must be `static` (unless the class uses `@TestInstance(PER_CLASS)`). Expensive, read-only setup goes in `@BeforeAll`; anything a test can change goes in `@BeforeEach`.
3. **Why does JUnit create a new instance for each test?** So instance fields can't carry state from one test to another; it's what makes tests independent of order.
4. **How do you test that a method throws?** `var e = assertThrows(IllegalArgumentException.class, () -> parse("x"));` then assert on `e.getMessage()`. Use the most specific type, because subclasses also pass.
5. **Stub vs mock vs fake vs spy?** A stub returns canned answers; a mock also records calls so you can verify interactions; a fake is a working lightweight implementation (in-memory repository); a spy wraps a real object and records or overrides some calls.
6. **When would you not use a mock?** For value objects, collections, simple pure code, and the class under test. Mock at boundaries you don't own or that are slow (payment gateway, mail server, clock), and prefer fakes when the behaviour matters.
7. **How do you test code that uses the current time?** Inject a `java.time.Clock` and pass `Clock.fixed(...)` in tests (or `Clock.offset` to move time forward); never call `LocalDateTime.now()` without a clock in logic that needs testing.
8. **What are parameterized tests?** One test method run with many inputs: `@ParameterizedTest` with `@ValueSource`, `@CsvSource`, `@MethodSource` or `@EnumSource`. They turn an equivalence-class table into code.
9. **Is 100% line coverage enough?** No. Coverage shows what ran, not what was checked; a test without assertions gives coverage. Mutation testing (PIT) changes the code and checks that some test fails, which measures the tests' power.
10. **How do you test a sorting or searching algorithm thoroughly?** Hand-picked boundary cases, plus a differential test: thousands of seeded random small inputs compared with a brute force or the JDK (`Arrays.sort`), printing the seed and the smallest failing case.
11. **How do you test concurrent code?** Start many threads at once with a `CountDownLatch`, hammer the shared object, assert invariants (counts, no duplicates) after joining, and repeat; for deeper guarantees, use stress tools such as jcstress. Never rely on `Thread.sleep`.
12. **What is a flaky test and how do you fix one?** A test that sometimes passes and sometimes fails without code changes. Usual causes: shared state and test order, time, randomness, async waits, races, external services. Reproduce it (repeat, fix the seed, change the order), then remove the cause.

13. **Why must a custom test annotation have `@Retention(RUNTIME)`?** A runner finds tests with reflection while the program runs. The default retention keeps annotations only in the class file, so reflection would see nothing and zero tests would run, without any error.
14. **Your hand-made runner prints "InvocationTargetException" for every failure. What's wrong?** `Method.invoke` wraps whatever the test threw. Unwrap it with `getCause()` to show the real `AssertionError` or exception.
15. **Is JUnit 5's test method order alphabetical?** No. By default it's deterministic but intentionally not obvious. If order really matters (rarely, e.g. a slow integration flow), use `@TestMethodOrder` with `OrderAnnotation` and `@Order`. Better: make tests independent.
16. **How would you make a randomized test reproducible?** Use a seeded `Random`, print the seed in the failure message, and accept a seed from a system property so a failing run can be replayed exactly.
17. **What is shrinking, and why bother?** Reducing a failing input to the smallest one that still fails. A 3-element failing case explains the bug at a glance; a 500-element one doesn't. Property-testing libraries (jqwik for JUnit 5) shrink automatically.
18. **What does `assertEquals(0.3, 0.1 + 0.2)` do in JUnit 5?** It fails: 0.1 + 0.2 is 0.30000000000000004. Use the overload with a delta: `assertEquals(0.3, 0.1 + 0.2, 1e-9)`.
19. **How do you compare two lists, two arrays, and two maps in assertions?** Lists and maps: `assertEquals` (their `equals` compares contents). Arrays: `assertArrayEquals`, because an array's `equals` is identity.
20. **What's the difference between `assertTimeout` and `assertTimeoutPreemptively`?** The first runs the code in the same thread and fails after it finishes if it took too long. The second runs it in another thread and stops waiting at the deadline. Code that uses `ThreadLocal` (such as Spring transactions) can misbehave in that other thread.
21. **What is `@TempDir`, and why is it better than `/tmp/test.txt`?** A fresh directory per test (or per class), deleted afterwards. Fixed paths collide when builds run in parallel on one agent and leave junk behind.
22. **When would you use `@Nested`?** To group tests that share a situation ("when the cache is full") with their own `@BeforeEach`, so reports read like a specification.
23. **Can JUnit 5 run JUnit 4 tests?** Yes, through the Vintage engine on the JUnit Platform. JUnit 6 deprecates Vintage, so treat it as a migration aid only.
24. **What changed in JUnit 6 for a team on JUnit 5?** The Jupiter API and packages stay the same, but JUnit 6 needs Java 17 or newer to run tests. Teams on Java 11 stay on JUnit 5.x; others can bump the version (usually through the BOM) and fix any deprecated APIs.

## 18. Scenario-based questions
> **In one line:** real work situations where tests caught, missed or caused a problem, and what you'd say in an interview.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **The build is green locally but a test fails on Jenkins about one run in five.** The likely causes are order dependence (a static cache or singleton filled by another test), time zones or the clock, or a race. Run the class alone and the suite in a different order, look for `static` state, inject a `Clock`, and replace sleeps with latches. Section 13 part 5 shows the order version.
2. **A production bug: `binarySearch` returned the wrong index for a value larger than every element, although "all tests passed".** The tests only covered typical values. Add the boundary rows (below all, equal to first and last, above all, empty array) and a seeded differential test against a linear scan; the "above all" row kills that mutant (section 13, part 3).
3. **A refactoring of the checkout service broke 40 tests although the behaviour didn't change.** The tests verified internal calls on mocks (`verify(repo).findById(...)` for every lookup). Keep mocks for outcomes that matter (a payment charged, an e-mail sent), use fakes or real objects for the rest, and assert on results.
4. **A test for an invoice due date fails every year at the end of December.** The code calls `LocalDate.now()`, and the test computes the expected value the same way (or assumes a year length). Inject a `Clock`, fix the date in the test, and add explicit cases for year end and 29 February.
5. **Coverage is 92%, yet a pricing bug slipped through.** The covering tests had no assertions on the price, only on "no exception". Run PIT on the pricing package; surviving mutants show exactly which conditions no test checks.
6. **A new developer's test class `OrderValidatorCheck` "passes" in CI, but it obviously asserts something false.** Surefire never ran it: the name doesn't match `*Test`. Rename it (or configure includes), and confirm in the report that the test count went up.
7. **A test that writes a file to `/tmp/report.csv` fails when two builds run on the same agent.** Both builds share the path. Use `@TempDir` (a fresh folder per test) and never fixed paths or the user's home directory.
8. **A WildFly service's unit tests take 12 minutes because each one boots the container and a database.** Those are integration tests. Move business logic behind interfaces, test it with plain JUnit and fakes in milliseconds, and keep a small set of container tests (Arquillian or Testcontainers) running under Failsafe in a separate stage.

9. **A colleague wrote a home-made `@Check` annotation and a runner, and the CI says "0 tests run, build green".** The annotation has no `@Retention(RUNTIME)`, so reflection never sees it. Add the retention, and make the build fail when zero tests run.
10. **A report generator's test passes in Bengaluru but fails on the US build server every New Year's Eve.** It uses `LocalDate.now()` in the server's zone. Inject a `Clock`, and in the test fix both the instant and the zone (`Clock.fixed(instant, ZoneId.of("Asia/Kolkata"))`), with explicit cases around midnight on 31 December.
11. **A randomized test failed once in CI and never again.** It used an unseeded `Random`. Switch to a seed that's printed on failure (or taken from a property), replay it, shrink the input, and add the shrunk case as a fixed regression test.
12. **After moving to Gradle 9, `./gradlew test` fails before running any test, complaining that it can't find the JUnit Platform launcher.** Add `testRuntimeOnly 'org.junit.platform:junit-platform-launcher'` next to `junit-jupiter`, as the Gradle docs show (not run here).
13. **A legacy WildFly module has JUnit 4 tests, and new tests are written in JUnit 5. Half the tests stop running after the upgrade.** The JUnit 4 tests need the Vintage engine on the test runtime path. Add it as a temporary step, then migrate (`@Before` → `@BeforeEach`, `@Test(expected=…)` → `assertThrows`, `@RunWith` → `@ExtendWith`).
14. **A mutation run on the pricing package shows a surviving mutant `>=` → `>` on a discount threshold.** No test uses an amount exactly at the threshold. Add the boundary row (amount = threshold), and check that the mutant now dies.
## 18b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small programs that show, on the real JDK, the facts tests depend on: equality, retention, reflection, seeds, clocks, shrinking, exception checks and test order.
>
> **Picture:** a science-class experiment sheet: do it, write down what happened, and see that the textbook was right.

Eight small runs that check this note's claims on the real JDK 21, using only the JDK (no JUnit). They print what "equal" means for arrays and doubles, which annotations a runner can see, how `Method.invoke` reports a failure, seeded and unseedable randomness, a year-end date bug found with a fixed `Clock`, shrinking a failing random input, exception checks that lie, and every order of three tests that share a static list. Nothing is written to disk. The output was the same in two runs.

```java
import java.lang.annotation.*;                                 // our own annotations
import java.lang.reflect.*;                                    // Method, InvocationTargetException
import java.time.*;                                            // Clock, Instant, LocalDate
import java.util.*;                                            // collections, Random
import java.util.concurrent.*;                                 // executors, futures
import java.util.concurrent.atomic.*;                          // AtomicLong
import java.util.function.*;                                   // Predicate

public class Day53Trace {                                      // eight small runs that check the note's claims on JDK 21
    @Retention(RetentionPolicy.RUNTIME) @interface Seen { }    // visible to reflection
    @Retention(RetentionPolicy.CLASS) @interface Hidden { }    // kept in the class file, not visible at run time
    static class Sample {                                      // a class to inspect
        @Seen @Hidden void both() { }                          // carries both annotations
        @Seen void ok() { }                                    // a passing "test"
        @Seen void bad() { throw new IllegalStateException("broken"); } // a throwing "test"
        private void secret() { }                              // a private method
        static String helper() { return "static ok"; }        // a static method
    }
    static class Reg {                                         // tests sharing static state
        static List<String> users = new ArrayList<>();         // leaks between tests
        static boolean addAsha() { users.add("asha"); return users.size() == 1; } // assumes empty
        static boolean empty() { return users.isEmpty(); }     // assumes empty
        static boolean addRavi() { users.add("ravi"); return users.contains("ravi"); } // doesn't care
    }
    static int maxBuggy(List<Integer> a) { int m = 0; for (int x : a) m = Math.max(m, x); return m; } // bug: starts at 0, wrong when all values are negative

    public static void main(String[] args) throws Exception {  // runs the eight traces
        // trace 1: what "equal" means for arrays and doubles
        int[] a = {1, 2}, b = {1, 2};                          // same contents, two objects
        System.out.println("1. a.equals(b)=" + a.equals(b) + " Objects.equals=" + Objects.equals(a, b) + " Arrays.equals=" + Arrays.equals(a, b)); // only Arrays.equals looks inside
        System.out.println("   0.1+0.2=" + (0.1 + 0.2) + " ==0.3:" + (0.1 + 0.2 == 0.3) + " within 1e-9:" + (Math.abs(0.1 + 0.2 - 0.3) <= 1e-9)); // needs a delta
        System.out.println("   NaN==NaN:" + (Double.NaN == Double.NaN) + " Double.valueOf(NaN).equals(NaN):" + Double.valueOf(Double.NaN).equals(Double.NaN) + " 0.0==-0.0:" + (0.0 == -0.0) + " Double.valueOf(0.0).equals(-0.0):" + Double.valueOf(0.0).equals(-0.0)); // boxed equals compares bits

        // trace 2: retention decides what a runner can see
        Method both = Sample.class.getDeclaredMethod("both");  // the annotated method
        System.out.println("2. RUNTIME annotation seen: " + both.isAnnotationPresent(Seen.class) + ", CLASS annotation seen: " + both.isAnnotationPresent(Hidden.class)); // only RUNTIME survives

        // trace 3: Method.invoke wraps what the test throws
        Object inst = new Sample();                            // an instance
        try { Sample.class.getDeclaredMethod("bad").invoke(inst); } catch (InvocationTargetException e) { System.out.println("3. invoke threw " + e.getClass().getSimpleName() + ", cause " + e.getCause()); } // the real error is the cause
        System.out.println("   static method with a null instance: " + Sample.class.getDeclaredMethod("helper").invoke(null)); // static methods need no instance
        System.out.println("   private method is private: " + Modifier.isPrivate(Sample.class.getDeclaredMethod("secret").getModifiers()) + "; declared methods come in no promised order, so runners sort them"); // JUnit's default order is deterministic but not alphabetical

        // trace 4: a seed makes randomness repeatable; ThreadLocalRandom can't be seeded
        Random r1 = new Random(42), r2 = new Random(42); StringBuilder s1 = new StringBuilder(), s2 = new StringBuilder(); // two generators, same seed
        for (int i = 0; i < 6; i++) { s1.append(r1.nextInt(10)).append(' '); s2.append(r2.nextInt(10)).append(' '); } // six numbers each
        System.out.println("4. seed 42 twice: [" + s1.toString().trim() + "] [" + s2.toString().trim() + "] same=" + s1.toString().equals(s2.toString())); // identical
        try { ThreadLocalRandom.current().setSeed(42); } catch (UnsupportedOperationException e) { System.out.println("   ThreadLocalRandom.setSeed: UnsupportedOperationException"); } // can't replay it

        // trace 5: the year-end bug that a fixed Clock finds
        Clock lateUtc = Clock.fixed(Instant.parse("2026-12-31T20:00:00Z"), ZoneOffset.UTC); // 8 PM UTC on 31 December
        Clock india = lateUtc.withZone(ZoneId.of("Asia/Kolkata")); // the same instant seen in India
        System.out.println("5. same instant: UTC date " + LocalDate.now(lateUtc) + ", Asia/Kolkata date " + LocalDate.now(india) + ", year " + LocalDate.now(lateUtc).getYear() + " vs " + LocalDate.now(india).getYear()); // a date, or even a year, depends on the zone
        Clock later = Clock.offset(lateUtc, Duration.ofDays(60));  // move time forward without waiting
        System.out.println("   Clock.offset +60 days: " + LocalDate.now(later) + " (2027 is not a leap year, so 1 March comes after 28 February)"); // controlled time travel

        // trace 6: shrink a failing random input to the smallest one
        Random rnd = new Random(7); List<Integer> fail = null; int tries = 0; // seeded search
        while (fail == null) { tries++; List<Integer> c = new ArrayList<>(); int n = 1 + rnd.nextInt(8); for (int i = 0; i < n; i++) c.add(rnd.nextInt(21) - 15); if (maxBuggy(c) != Collections.max(c)) fail = c; } // random until the bug shows
        System.out.print("6. first failing input after " + tries + " tries: " + fail); // probably long
        boolean shrunk = true; while (shrunk) { shrunk = false; for (int i = 0; i < fail.size() && fail.size() > 1; i++) { List<Integer> c = new ArrayList<>(fail); c.remove(i); if (maxBuggy(c) != Collections.max(c)) { fail = c; shrunk = true; break; } } } // drop one element while it still fails
        System.out.println(" -> shrunk to " + fail + " (expected " + Collections.max(fail) + ", got " + maxBuggy(fail) + ")"); // one negative number

        // trace 7: exception checks that lie and checks that don't
        Runnable throwsIae = () -> { throw new IllegalArgumentException("negative"); }, quiet = () -> { }; // two bodies
        boolean caughtAsRuntime = false; try { throwsIae.run(); } catch (RuntimeException e) { caughtAsRuntime = true; } // a supertype check
        boolean swallowed = true; try { quiet.run(); } catch (Exception e) { } // catch-and-ignore with no fail(): "passes" whatever happens
        String withFail; try { quiet.run(); withFail = "FAIL: expected IllegalArgumentException"; } catch (IllegalArgumentException e) { withFail = "pass"; } // the correct old-style pattern
        System.out.println("7. IAE caught as RuntimeException: " + caughtAsRuntime + "; catch-and-ignore test passed when nothing was thrown: " + swallowed + "; try/fail pattern says: " + withFail); // why assertThrows exists

        // trace 8: order dependence, every order of three tests
        String[][] orders = {{"addAsha", "empty", "addRavi"}, {"addAsha", "addRavi", "empty"}, {"empty", "addAsha", "addRavi"}, {"empty", "addRavi", "addAsha"}, {"addRavi", "addAsha", "empty"}, {"addRavi", "empty", "addAsha"}}; int bad = 0; // all six orders
        StringBuilder rep = new StringBuilder(); for (String[] o : orders) { Reg.users.clear(); List<String> f = new ArrayList<>(); for (String t : o) if (!(boolean) Reg.class.getDeclaredMethod(t).invoke(null)) f.add(t); if (!f.isEmpty()) bad++; rep.append(String.join(",", o)).append(f.isEmpty() ? " ok" : " FAIL" + f).append("; "); } // run each order
        System.out.println("8. " + bad + " of 6 orders fail: " + rep.toString().trim()); // only orders that start with the right test pass
        System.out.println("   with a reset before each test (like @BeforeEach): " + resetEach(orders) + " of 6 orders fail"); // isolation fixes it
    }
    static int resetEach(String[][] orders) throws Exception { int bad = 0; for (String[] o : orders) { boolean failed = false; for (String t : o) { Reg.users.clear(); if (!(boolean) Reg.class.getDeclaredMethod(t).invoke(null)) failed = true; } if (failed) bad++; } return bad; } // a fresh fixture per test
}
```
```text
1. a.equals(b)=false Objects.equals=false Arrays.equals=true
   0.1+0.2=0.30000000000000004 ==0.3:false within 1e-9:true
   NaN==NaN:false Double.valueOf(NaN).equals(NaN):true 0.0==-0.0:true Double.valueOf(0.0).equals(-0.0):false
2. RUNTIME annotation seen: true, CLASS annotation seen: false
3. invoke threw InvocationTargetException, cause java.lang.IllegalStateException: broken
   static method with a null instance: static ok
   private method is private: true; declared methods come in no promised order, so runners sort them
4. seed 42 twice: [0 3 8 4 0 5] [0 3 8 4 0 5] same=true
   ThreadLocalRandom.setSeed: UnsupportedOperationException
5. same instant: UTC date 2026-12-31, Asia/Kolkata date 2027-01-01, year 2026 vs 2027
   Clock.offset +60 days: 2027-03-01 (2027 is not a leap year, so 1 March comes after 28 February)
6. first failing input after 6 tries: [-11, -6, -12, -1, -4, -10] -> shrunk to [-10] (expected -10, got 0)
7. IAE caught as RuntimeException: true; catch-and-ignore test passed when nothing was thrown: true; try/fail pattern says: FAIL: expected IllegalArgumentException
8. 5 of 6 orders fail: addAsha,empty,addRavi FAIL[empty]; addAsha,addRavi,empty FAIL[empty]; empty,addAsha,addRavi ok; empty,addRavi,addAsha FAIL[addAsha]; addRavi,addAsha,empty FAIL[addAsha, empty]; addRavi,empty,addAsha FAIL[empty, addAsha];
   with a reset before each test (like @BeforeEach): 0 of 6 orders fail
```
**What to notice:**
- Trace 1: only `Arrays.equals` compares contents; the boxed `Double.equals` treats `NaN` as equal to itself and `0.0` as different from `-0.0`, the opposite of `==`.
- Trace 2: the `CLASS`-retention annotation was invisible, which is why a home-made `@Test` needs `RUNTIME`.
- Trace 3: the real error arrived as the *cause* of an `InvocationTargetException`.
- Trace 4: seed 42 gave `0 3 8 4 0 5` both times; `ThreadLocalRandom` refused a seed.
- Trace 5: one instant, two dates and two years: 2026-12-31 in UTC, 2027-01-01 in Asia/Kolkata. `Clock.offset` jumped 60 days without waiting.
- Trace 6: the first failing input had six negative numbers; shrinking left one, `[-10]`, which explains the bug (the maximum starts at 0).
- Trace 7: the catch-and-ignore "test" passed when nothing was thrown; the try/fail pattern reported the failure.
- Trace 8: a static list made 5 of 6 orders fail; resetting it before each test made all 6 pass.
## 18c. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six JDK helpers that assertions and random tests rely on, written by hand and compared with the real ones on 500 random inputs each.
>
> **Picture:** taking a toy apart and building it again to see it still works the same.

Tests lean on a few JDK helpers more than on anything else. Here are six of them written as plain code and compared with the JDK on 500 random cases each: `Arrays.equals` (what `assertArrayEquals` checks), `Objects.equals` (what `assertEquals` uses for objects), `Double.compare` (the bit rule for `NaN` and `-0.0`), `java.util.Random`'s documented generator (why a seed replays exactly), `Collections.shuffle` with a seeded `Random` (replayable test orders), and `String.compareTo` (how a runner sorts names). It takes well under a second.

```java
import java.util.*;                                            // Random, Arrays, Collections, Objects

public class Day53Builtins {                                   // six JDK helpers that tests rely on, rebuilt and compared 500 times each
    static Random rnd = new Random(53);                        // fixed seed
    static int ok;                                             // agreements for the current check

    static boolean myArrEq(int[] a, int[] b) {                 // Arrays.equals(int[], int[])
        if (a == b) return true; if (a == null || b == null) return false; if (a.length != b.length) return false; // same object, nulls, lengths
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false; return true; } // element by element
    static boolean myObjEq(Object a, Object b) { return a == b || (a != null && a.equals(b)); } // Objects.equals
    static int myCompare(double x, double y) {                 // Double.compare
        if (x < y) return -1; if (x > y) return 1;             // ordinary numbers
        long bx = Double.doubleToLongBits(x), by = Double.doubleToLongBits(y); // every NaN becomes one bit pattern
        return bx == by ? 0 : bx < by ? -1 : 1; }              // -0.0 < 0.0, NaN greater than everything
    static final class MyRandom {                              // java.util.Random's documented algorithm
        long seed;                                             // 48-bit state
        MyRandom(long s) { seed = (s ^ 0x5DEECE66DL) & ((1L << 48) - 1); } // scramble the seed
        int next(int bits) { seed = (seed * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1); return (int) (seed >>> (48 - bits)); } // linear congruential step
        int nextInt(int bound) {                               // uniform in [0, bound)
            int r = next(31), m = bound - 1;                   // 31 random bits
            if ((bound & m) == 0) return (int) ((bound * (long) r) >> 31); // a power of two: take the high bits
            for (int u = r; u - (r = u % bound) + m < 0; u = next(31)) { } return r; } } // reject the uneven top part
    static void myShuffle(List<Integer> l, MyRandom r) { for (int i = l.size(); i > 1; i--) Collections.swap(l, i - 1, r.nextInt(i)); } // Collections.shuffle (Fisher-Yates from the end)
    static int myCompareTo(String a, String b) {               // String.compareTo
        int n = Math.min(a.length(), b.length());              // common part
        for (int i = 0; i < n; i++) if (a.charAt(i) != b.charAt(i)) return a.charAt(i) - b.charAt(i); // first different char (UTF-16 unit)
        return a.length() - b.length(); }                      // a prefix comes first

    static int[] arr() { if (rnd.nextInt(10) == 0) return null; int[] a = new int[rnd.nextInt(4)]; for (int i = 0; i < a.length; i++) a[i] = rnd.nextInt(3); return a; } // small arrays, sometimes null
    static double dbl() { double[] v = {0.0, -0.0, Double.NaN, Double.longBitsToDouble(0x7ff8000000000005L), 1.0, -1.0, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MIN_VALUE}; return v[rnd.nextInt(v.length)]; } // tricky doubles
    static String str() { StringBuilder b = new StringBuilder(); int n = rnd.nextInt(4); for (int i = 0; i < n; i++) b.append("aBé😀".charAt(rnd.nextInt(5))); return b.toString(); } // includes a surrogate half
    static void report(String name) { System.out.printf("%-48s %d/500%n", name, ok); ok = 0; } // one line per check

    public static void main(String[] args) {                   // the six checks
        for (int i = 0; i < 500; i++) { int[] a = arr(), b = rnd.nextBoolean() ? a : arr(); if (myArrEq(a, b) == Arrays.equals(a, b)) ok++; } report("Arrays.equals(int[], int[])"); // same object or new arrays
        for (int i = 0; i < 500; i++) { Object a = rnd.nextInt(5) == 0 ? null : (Object) rnd.nextInt(3), b = rnd.nextInt(5) == 0 ? null : (rnd.nextBoolean() ? (Object) rnd.nextInt(3) : (Object) (long) rnd.nextInt(3)); if (myObjEq(a, b) == Objects.equals(a, b)) ok++; } report("Objects.equals (Integer 1 is not Long 1)"); // mixed boxes and nulls
        for (int i = 0; i < 500; i++) { double x = dbl(), y = dbl(); if (myCompare(x, y) == Integer.signum(Double.compare(x, y))) ok++; } report("Double.compare (NaN, -0.0, infinities)"); // sign of the result
        for (int i = 0; i < 500; i++) { long s = rnd.nextLong(); int bound = 1 + rnd.nextInt(rnd.nextBoolean() ? 64 : Integer.MAX_VALUE); Random real = new Random(s); MyRandom mine = new MyRandom(s); boolean same = true; for (int k = 0; k < 20; k++) same &= real.nextInt(bound) == mine.nextInt(bound); if (same) ok++; } report("new Random(seed).nextInt(bound), 20 draws"); // same seed, same numbers
        for (int i = 0; i < 500; i++) { long s = rnd.nextLong(); List<Integer> a = new ArrayList<>(), b; for (int k = rnd.nextInt(10); k > 0; k--) a.add(k); b = new ArrayList<>(a); Collections.shuffle(a, new Random(s)); myShuffle(b, new MyRandom(s)); if (a.equals(b)) ok++; } report("Collections.shuffle(list, new Random(seed))"); // seeded test orders
        for (int i = 0; i < 500; i++) { String a = str(), b = str(); if (myCompareTo(a, b) == a.compareTo(b)) ok++; } report("String.compareTo (sorting test names)"); // exact value, not just the sign
    }
}
```
```text
Arrays.equals(int[], int[])                      500/500
Objects.equals (Integer 1 is not Long 1)         500/500
Double.compare (NaN, -0.0, infinities)           500/500
new Random(seed).nextInt(bound), 20 draws        500/500
Collections.shuffle(list, new Random(seed))      500/500
String.compareTo (sorting test names)            500/500
```
| Built-in | Inside | Time | Space |
|---|---|---|---|
| `Arrays.equals(int[], int[])` | same object? nulls? lengths? then element by element (the JDK uses a vectorised mismatch) | O(n) | O(1) |
| `Objects.equals(a, b)` | `a == b`, else `a != null && a.equals(b)`; an `Integer` never equals a `Long` | O(equals) | O(1) |
| `Double.compare(x, y)` | `<` and `>` first; if neither, compare `doubleToLongBits` (all NaNs alike, `-0.0` below `0.0`) | O(1) | O(1) |
| `new Random(seed).nextInt(bound)` | 48-bit linear congruential generator `seed = seed * 0x5DEECE66D + 0xB`; rejection keeps it fair | O(1) expected | O(1) |
| `Collections.shuffle(list, rnd)` | Fisher–Yates from the end: swap position i−1 with a random index below i | O(n) | O(1) (O(n) for non-random-access lists) |
| `String.compareTo` | the first different UTF-16 unit decides, else the shorter string first | O(n) | O(1) |

**Why it matters:** an assertion is only as good as its idea of "equal", and a random test is only useful if a seed replays it. These six are exactly those two ideas.

## 19. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that turn testing from an afterthought into a habit.
>
> **Picture:** learning to swim: reading about strokes helps, but only getting into the water makes it stick.

1. Take your Day 20 binary search solutions (lower bound, upper bound, search in rotated array) and write an equivalence-class table and a boundary test for each row.
2. Write a seeded differential tester for LeetCode 1 (Two Sum), 3 (Longest Substring Without Repeating Characters) and 56 (Merge Intervals) against brute forces; print the seed and the smallest failing input when one fails.
3. Plant five bugs by hand in your Day 21 LRU cache (off-by-one capacity, not moving on `get`, wrong eviction end, …) and check that your tests kill all of them.
4. Extend the section 4 harness with `@BeforeAll`/`@AfterAll`, a timeout per test, and a summary that lists failure messages.
5. Write a `Checkout` (or `OrderService`) with an injected gateway, mailer and `Clock`; test it with a stub, a hand-made mock and a fake repository, then sketch the same tests in Mockito syntax.
6. Write a concurrency test that reliably shows the race in an unsynchronised counter, then make it pass with `AtomicLong` and with `synchronized`.
7. If you have a Maven project at work, run `mvn test`, open `target/surefire-reports`, and find the slowest test class.
8. The [Day 53 practice set](day-53-practice-problems.md): 10 problems that simulate the machinery behind test runners and test design.

## 20. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Good tests:** FIRST; Arrange–Act–Assert; one behaviour per test; expected value first; a name that says behaviour and condition.
- **JUnit 5:** `@Test`, `@BeforeEach`/`@AfterEach` (per test, new instance each time), `@BeforeAll`/`@AfterAll` (static, once), `@ParameterizedTest` + sources, `@Nested`, `@DisplayName`, `@Disabled`, `@Tag`, `@TempDir`.
- **Assertions:** `assertEquals(expected, actual[, delta])`, `assertArrayEquals`, `assertTrue`, `assertThrows` (specific type, check the message), `assertTimeout`, `assertAll`.
- **What to test:** equivalence classes and boundaries: empty, one, all equal, below/at/above limits, not found, invalid, huge.
- **DSA trick:** differential testing against a brute force with a printed seed, smallest inputs first.
- **Doubles:** stub (answers), mock (verifies calls), fake (working light version), spy (wraps real); inject a `Clock`; don't over-mock.
- **Quality of tests:** coverage = what ran; mutation score = what the tests would catch; equivalent mutants can't be killed.
- **Flaky tests:** shared static state, order, time, randomness, sleeps, races, external services.
- **Build:** `junit-jupiter` test-scoped; Surefire runs `*Test` classes in `mvn test`; Gradle needs `useJUnitPlatform()`; integration tests go under Failsafe (`*IT`).

---

**Next:** [Day 53 practice problems](day-53-practice-problems.md), then [Mock interview 6](revision/mock-interview-6.md).
