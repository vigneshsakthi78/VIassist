# Backend Day 17: Testing Spring Boot (JUnit, AssertJ, Mockito, test slices, `@SpringBootTest`, context caching, MockMvc, `@DataJpaTest`, Testcontainers, flaky tests, coverage and mutation testing)

**Goal:**
- Know what each kind of test proves (unit, slice, integration, end-to-end) and pick the cheapest one that catches the bug you fear.
- Understand the machinery instead of memorising annotations: how JUnit finds and runs tests, how a mock records and answers calls, how Spring builds and **caches** test contexts, and what each slice (`@WebMvcTest`, `@DataJpaTest`) loads.
- Write tests that stay green for the right reasons: no shared state, no real clock, no sleeps, no hidden rollbacks that skip commit-time errors.
- Measure test quality honestly: line coverage, branch coverage, and mutation testing.

**How this was verified, honestly:**
- **Spring Boot, JUnit, Mockito, AssertJ and Testcontainers are not installed on this machine, and nothing was downloaded (Docker isn't available either).** Every snippet that imports `org.springframework`, `org.junit`, `org.mockito`, `org.assertj` or `org.testcontainers` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Spring Boot 4 reference ("Testing": test-scope dependencies, "Testing Spring Boot Applications", "Testcontainers"), the Spring Framework 7 reference ("Context Caching", `@MockitoBean`, MockMvc), and the JUnit user guide, read on 4 Dec 2026.
- What *was* run with JDK 21 (10 programs; the 6 Spring, JUnit and Testcontainers snippets are marked not run): a mini JUnit runner built with reflection and our own annotations, a fluent assertion library, a mini Mockito built on `java.lang.reflect.Proxy` (stubbing, verification, argument capture, strict stubs), a context-cache simulation, a handler tested both in-process and over a real HTTP server bound to 127.0.0.1, transaction-per-test rollback on real SQLite (including a deferred constraint that only fails at commit), a fixed `Clock` and an Awaitility-style poller, and a small mutation-testing tool. Every program's real output is pasted under it.

---

## 1. Simple explanation
> **In one line:** a test is a small program that runs your code with known inputs and fails loudly when the output isn't what you expected; the art is choosing *how much* of the application each test starts.
>
> **Picture:** checking a car: you test the brake pads on a bench (unit test), the whole braking system on a lift (slice test), and finally drive it round the block (integration test). You do many bench checks and few drives.

Without tests, every change is a gamble and every release needs someone to click through the app by hand. With tests:
- **Unit tests** call one class directly, with its collaborators replaced by fakes or mocks. They run in milliseconds and pinpoint the broken line.
- **Slice tests** start just one layer of Spring: `@WebMvcTest` loads controllers, JSON and security without services or a database; `@DataJpaTest` loads JPA and repositories against a database without the web layer.
- **Integration tests** (`@SpringBootTest`) start the whole application, often with a real database in a container, to prove the pieces fit: configuration, transactions, SQL, serialisation.
- **End-to-end tests** drive the deployed system from outside, like a user. They're slow and brittle, so keep them few.

The usual shape is a **pyramid**: many unit tests, fewer slice tests, a handful of integration tests, very few end-to-end tests. Every test has the same three steps, **Arrange, Act, Assert** (or *given, when, then*).

## 2. Key definitions
> **In one line:** these words come up in every testing discussion and interview; know exactly what each one means.
>
> **Picture:** the labels on a toolbox's drawers: you reach for the right tool faster when you know which drawer it's in.

| Term | Meaning |
|---|---|
| **JUnit (Jupiter)** | The test framework: `@Test`, `@BeforeEach`, `@AfterEach`, `@BeforeAll`, `@ParameterizedTest`, assertions. Spring Boot 4 ships JUnit 6, which keeps the Jupiter API of JUnit 5 |
| **AssertJ** | Fluent assertions: `assertThat(total).isEqualByComparingTo("499.00")`, `assertThat(list).extracting(Order::id).containsExactly(1, 2)` |
| **Test double** | Anything standing in for a real collaborator: dummy, stub, fake, spy or mock |
| **Stub** | Returns canned answers (`when(repo.findById(1)).thenReturn(Optional.of(order))`) |
| **Mock** | A stub that also records calls so you can **verify** interactions (`verify(mailer).send(any())`) |
| **Spy** | Wraps a real object: real methods run unless stubbed, and calls are recorded |
| **Fake** | A working lightweight implementation, such as an in-memory repository |
| **Mockito** | The mocking library: `mock()`, `when().thenReturn()`, `verify()`, `ArgumentCaptor`, `@Mock`, `@InjectMocks` |
| **`@MockitoBean`** | Spring Framework's replacement for Boot's old `@MockBean`: puts a Mockito mock into the test's `ApplicationContext` |
| **Test slice** | A `@...Test` annotation that starts only the beans for one layer (`@WebMvcTest`, `@DataJpaTest`, `@JsonTest`, `@RestClientTest`, `@JdbcTest`) |
| **`@SpringBootTest`** | Starts the full application context; with `webEnvironment = RANDOM_PORT` also a real server |
| **Context caching** | Spring keeps started test contexts in a static cache (32 by default, LRU) and reuses one for every test class with the same configuration key |
| **MockMvc / `MockMvcTester`** | Calls the `DispatcherServlet` with fake HTTP requests, in-process, with no network |
| **Testcontainers** | Starts real services (PostgreSQL, Kafka, Redis) in Docker for a test; `@ServiceConnection` wires their URLs into Spring |
| **Flaky test** | A test that sometimes passes and sometimes fails without a code change |
| **Coverage** | Which lines or branches the tests executed (JaCoCo); says nothing about whether results were checked |
| **Mutation testing** | Deliberately breaking the code (PIT) to see whether some test fails; a surviving mutant shows a weak test |

## 3. Testing in a real Spring Boot 4 project (not run)
> **In one line:** one test starter brings the libraries; you write plain unit tests for logic, slice tests for the web and data layers, and a few `@SpringBootTest` integration tests against real infrastructure.
>
> **Picture:** a kitchen's quality checks: taste each sauce on its own, check each station's plates, then run a full service rehearsal before opening night.

```xml
<!-- not run: test dependencies in pom.xml -->
<dependency>                                                              <!-- JUnit, AssertJ, Hamcrest, Mockito, JSONassert, JsonPath, Awaitility, Spring Test, Boot Test -->
    <groupId>org.springframework.boot</groupId>                           <!-- Boot's own group -->
    <artifactId>spring-boot-starter-test</artifactId>                     <!-- the one test starter -->
    <scope>test</scope>                                                   <!-- never shipped in the jar -->
</dependency>
<dependency>                                                              <!-- real databases in Docker for integration tests -->
    <groupId>org.springframework.boot</groupId>                           <!-- Boot's Testcontainers support -->
    <artifactId>spring-boot-testcontainers</artifactId>                   <!-- @ServiceConnection -->
    <scope>test</scope>                                                   <!-- test only -->
</dependency>
<dependency>                                                              <!-- the PostgreSQL container module -->
    <groupId>org.testcontainers</groupId>                                 <!-- Testcontainers' group -->
    <artifactId>testcontainers-postgresql</artifactId>                    <!-- PostgreSQLContainer -->
    <scope>test</scope>                                                   <!-- test only -->
</dependency>
```

**A plain unit test with Mockito** (no Spring at all; this is most of your tests):

```java
@ExtendWith(MockitoExtension.class)                                             // not run: Mockito creates the @Mock fields
class OrderServiceTest {                                                        // one class under test
    @Mock OrderRepository orders;                                               // a mock collaborator
    @Mock PaymentClient payments;                                               // another one
    @InjectMocks OrderService service;                                          // built with the mocks above

    @Test void placesOrderAndCharges() {                                        // one behaviour per test
        when(orders.save(any())).thenAnswer(inv -> inv.getArgument(0));         // given: save returns what it got
        when(payments.charge("asha", new BigDecimal("499.00"))).thenReturn("pay-1"); // given: payment succeeds
        Order o = service.place("asha", new BigDecimal("499.00"));              // when
        assertThat(o.status()).isEqualTo(Status.PAID);                          // then: the result
        verify(payments).charge("asha", new BigDecimal("499.00"));              // then: the interaction happened once
    }                                                                           // end test

    @Test void doesNotSaveWhenPaymentFails() {                                  // the failure path matters as much
        when(payments.charge(any(), any())).thenThrow(new PaymentDeclined("card")); // given: decline
        assertThatThrownBy(() -> service.place("asha", BigDecimal.TEN)).isInstanceOf(PaymentDeclined.class); // then: it propagates
        verify(orders, never()).save(any());                                    // and nothing was stored
    }                                                                           // end test
}                                                                               // end class
```

**A web slice test** (controllers, JSON, validation, `@ControllerAdvice`, security; services mocked):

```java
@WebMvcTest(OrderController.class)                                              // not run: org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
class OrderControllerTest {                                                     // only the web layer starts
    @Autowired MockMvcTester mvc;                                               // AssertJ-flavoured MockMvc
    @MockitoBean OrderService service;                                          // a mock bean in the context

    @Test @WithMockUser void returns404ProblemForMissingOrder() {               // a logged-in user
        when(service.find(42L)).thenThrow(new OrderNotFound(42L));              // given
        assertThat(mvc.get().uri("/api/orders/42"))                             // when
            .hasStatus(404)                                                     // then: the status
            .bodyJson().extractingPath("$.title").isEqualTo("Order not found"); // and the ProblemDetail body
    }                                                                           // end test

    @Test @WithMockUser void rejectsInvalidBodyWith400() {                      // validation is part of the web layer
        assertThat(mvc.post().uri("/api/orders").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"qty\":0}")) // when
            .hasStatus(400);                                                    // then: @Valid rejected it
        verifyNoInteractions(service);                                          // the service was never called
    }                                                                           // end test
}                                                                               // end class
```

**A data slice test and a full integration test:**

```java
@DataJpaTest                                                                    // not run: JPA + repositories; each test rolls back
@AutoConfigureTestDatabase(replace = Replace.NONE)                              // keep the container database, don't swap in an embedded one
@Testcontainers                                                                 // start @Container fields
class OrderRepositoryTest {                                                     // repository queries against real PostgreSQL
    @Container @ServiceConnection static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17"); // URL, user and password wired in automatically
    @Autowired OrderRepository repo;                                            // the real repository
    @Autowired TestEntityManager em;                                            // persist test data and flush

    @Test void findsOpenOrdersNewestFirst() {                                   // a derived or @Query method
        em.persist(new Order("asha", Status.OPEN)); em.persist(new Order("asha", Status.PAID)); em.flush(); // given
        assertThat(repo.findByCustomerAndStatusOrderByCreatedAtDesc("asha", Status.OPEN)).hasSize(1); // then
    }                                                                           // end test
}                                                                               // end class

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)     // not run: the whole app on a random port
@AutoConfigureRestTestClient                                                    // a RestTestClient pointed at that port
@Testcontainers                                                                 // real infrastructure
class CheckoutIT {                                                              // a few of these, not hundreds
    @Container @ServiceConnection static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17"); // shared by the class
    @Autowired RestTestClient client;                                           // real HTTP calls

    @Test void checkoutCommitsOrder() {                                         // through every layer
        client.post().uri("/api/orders").contentType(MediaType.APPLICATION_JSON).body("{\"sku\":\"BOOK-1\",\"qty\":1}") // a real request
              .exchange().expectStatus().isCreated();                           // real status, real commit
    }                                                                           // end test
}                                                                               // end class
```

Notes on these snippets:
- In Boot 4 the slice annotations moved into per-technology modules: `@WebMvcTest` is in `spring-boot-webmvc-test` (package `org.springframework.boot.webmvc.test.autoconfigure`), `@DataJpaTest` in `spring-boot-data-jpa-test`, `@AutoConfigureTestDatabase` in `org.springframework.boot.jdbc.test.autoconfigure`. `spring-boot-starter-test` brings in the general modules and the focused test modules your application needs.
- `@MockitoBean` and `@MockitoSpyBean` (from Spring Framework, `org.springframework.test.context.bean.override.mockito`) replace Boot's deprecated `@MockBean` and `@SpyBean`.
- `MockMvcTester` (Spring Framework 6.2+) wraps MockMvc with AssertJ; classic `MockMvc` with `andExpect(status().isOk())` still works.

## 4. How it works inside: a test runner in 70 lines
> **In one line:** JUnit finds methods marked `@Test` by reflection, creates a **new instance of the test class for every test**, runs `@BeforeEach`, the test and `@AfterEach` (even after a failure), and reports each result; `@BeforeAll` runs once, on a static method.
>
> **Picture:** an exam hall where every candidate gets a fresh desk and fresh paper; only the notice board on the wall (a static field) is shared by everyone.

The program defines its own `@Test`, `@BeforeEach`, `@AfterEach`, `@BeforeAll` and `@Disabled` and runs a test class with them, exactly the way the JUnit engine does (sorting methods by name for a repeatable order; JUnit's default order is deterministic but deliberately not obvious):

```java
import java.lang.annotation.*;                                                  // our own annotations
import java.lang.reflect.*;                                                     // finding and calling methods
import java.util.*;                                                             // collections

public class MiniJUnit {                                                        // what the JUnit engine does
    @Retention(RetentionPolicy.RUNTIME) @interface Test {}                      // marks a test
    @Retention(RetentionPolicy.RUNTIME) @interface BeforeEach {}                // before every test
    @Retention(RetentionPolicy.RUNTIME) @interface AfterEach {}                 // after every test, even failed ones
    @Retention(RetentionPolicy.RUNTIME) @interface BeforeAll {}                 // once, static
    @Retention(RetentionPolicy.RUNTIME) @interface Disabled {}                  // skipped

    public static class CartTest {                                              // a test class written by a user
        static List<String> sharedLog = new ArrayList<>();                      // static: shared by ALL tests (a trap)
        List<String> cart;                                                      // instance field: fresh per test
        int setUpCalls;                                                         // counts @BeforeEach calls on THIS instance

        @BeforeAll public static void startOnce() { System.out.println("  @BeforeAll (once)"); } // e.g. start a container
        @BeforeEach public void setUp() { cart = new ArrayList<>(); setUpCalls++; } // fresh fixture
        @AfterEach public void tearDown() { System.out.println("    @AfterEach after " + cart); } // clean-up runs regardless

        @Test public void a_addsItem() { cart.add("book"); sharedLog.add("a"); check(cart.size() == 1, "size should be 1"); } // passes
        @Test public void b_fieldIsFresh() { check(setUpCalls == 1, "setUpCalls was " + setUpCalls); } // passes: new instance each time
        @Test public void c_staticLeaks() { check(sharedLog.isEmpty(), "sharedLog should be empty but was " + sharedLog); } // fails: a_ wrote to it
        @Test public void d_throws() { throw new IllegalStateException("database not reachable"); } // an unexpected exception
        @Test @Disabled public void e_notYet() { check(false, "never runs"); } // skipped
    }                                                                           // end CartTest

    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); } // the simplest assertion

    static void run(Class<?> c) throws Exception {                              // the engine
        Method[] ms = c.getDeclaredMethods();                                   // all methods, by reflection
        Arrays.sort(ms, Comparator.comparing(Method::getName));                 // a repeatable order
        for (Method m : ms) if (m.isAnnotationPresent(BeforeAll.class)) m.invoke(null); // static, once
        int passed = 0, failed = 0, skipped = 0;                                // the summary
        for (Method m : ms) {                                                   // each candidate
            if (!m.isAnnotationPresent(Test.class)) continue;                   // not a test
            if (m.isAnnotationPresent(Disabled.class)) { skipped++; System.out.println("  SKIPPED " + m.getName()); continue; } // disabled
            Object instance = c.getDeclaredConstructor().newInstance();         // NEW instance for every test
            String result = "PASSED";                                           // optimistic
            try {                                                               // run the test with its fixtures
                for (Method b : ms) if (b.isAnnotationPresent(BeforeEach.class)) b.invoke(instance); // arrange
                m.invoke(instance);                                             // act + assert
            } catch (InvocationTargetException e) {                             // the test threw
                Throwable t = e.getCause();                                     // the real exception
                result = "FAILED  " + t.getClass().getSimpleName() + ": " + t.getMessage(); // assertion or error
            } finally {                                                         // always clean up
                for (Method a : ms) if (a.isAnnotationPresent(AfterEach.class)) a.invoke(instance); // tear down
            }                                                                   // end try
            if (result.equals("PASSED")) passed++; else failed++;               // count
            System.out.println("  " + (result.equals("PASSED") ? "PASSED  " + m.getName() : result + "  <- " + m.getName())); // report
        }                                                                       // end tests
        System.out.println("tests: " + passed + " passed, " + failed + " failed, " + skipped + " skipped"); // summary
    }                                                                           // end run

    public static void main(String[] args) throws Exception {                   // entry point
        run(CartTest.class);                                                    // like ./mvnw test
    }                                                                           // end main
}                                                                               // end class
```

```text
  @BeforeAll (once)
    @AfterEach after [book]
  PASSED  a_addsItem
    @AfterEach after []
  PASSED  b_fieldIsFresh
    @AfterEach after []
  FAILED  AssertionError: sharedLog should be empty but was [a]  <- c_staticLeaks
    @AfterEach after []
  FAILED  IllegalStateException: database not reachable  <- d_throws
  SKIPPED e_notYet
tests: 2 passed, 2 failed, 1 skipped
```

**Dry run** of `b_fieldIsFresh`:

| Step | What the engine does | State |
|---|---|---|
| 1 | `new CartTest()` | a brand-new object: `cart = null`, `setUpCalls = 0` (the object used by `a_addsItem` is gone) |
| 2 | call `setUp()` | `cart = []`, `setUpCalls = 1` |
| 3 | call `b_fieldIsFresh()` | `setUpCalls == 1` → no exception → PASSED |
| 4 | call `tearDown()` (in `finally`) | prints `@AfterEach after []` |
| 5 | `sharedLog` (static) | still `[a]` from the first test: that's why `c_staticLeaks` fails |

Lessons you'll use daily: instance fields are safe because every test gets its own object; **static fields, singletons, databases and Spring contexts are shared**, and they cause order-dependent failures. `@AfterEach` runs even after a failure, so clean-up belongs there. `@TestInstance(Lifecycle.PER_CLASS)` switches to one instance per class (and allows non-static `@BeforeAll`), at the price of shared fields.

## 5. Assertions that explain failures, and parameterized tests
> **In one line:** a good assertion says what was expected and what actually happened in its message; AssertJ's fluent style reads like a sentence, and parameterized tests run the same check over a table of inputs.
>
> **Picture:** a teacher who writes "expected 42, you wrote 24" in the margin instead of just a red cross.

A small fluent library shows how AssertJ messages are built, plus the trap that catches everyone with money: `BigDecimal.equals` compares the **scale** too.

```java
import java.math.BigDecimal;                                                    // money
import java.util.*;                                                             // collections
import java.util.function.*;                                                    // lambdas

public class FluentAsserts {                                                    // AssertJ in miniature
    record ObjAssert(Object actual) {                                           // assertThat(object)
        ObjAssert isEqualTo(Object expected) {                                  // uses equals()
            if (!Objects.equals(actual, expected)) throw new AssertionError("expected: " + expected + " but was: " + actual); // clear message
            return this;                                                        // chainable
        }                                                                       // end isEqualTo
        ObjAssert isEqualByComparingTo(String expected) {                       // uses compareTo(): ignores scale
            if (((BigDecimal) actual).compareTo(new BigDecimal(expected)) != 0) throw new AssertionError("expected: " + expected + " (by compareTo) but was: " + actual); // numeric comparison
            return this;                                                        // chainable
        }                                                                       // end isEqualByComparingTo
        ObjAssert containsExactly(Object... items) {                            // order and content
            if (!actual.equals(List.of(items))) throw new AssertionError("expected exactly: " + List.of(items) + " but was: " + actual); // list message
            return this;                                                        // chainable
        }                                                                       // end containsExactly
    }                                                                           // end ObjAssert

    static ObjAssert assertThat(Object actual) { return new ObjAssert(actual); } // the entry point

    static void assertThatThrownBy(Runnable r, Class<?> type, String msgPart) { // assertThatThrownBy(...).isInstanceOf(...).hasMessageContaining(...)
        try { r.run(); } catch (Throwable t) {                                  // run the code
            if (!type.isInstance(t) || !t.getMessage().contains(msgPart)) throw new AssertionError("expected " + type.getSimpleName() + " containing '" + msgPart + "' but got " + t); // wrong exception
            return;                                                             // as expected
        }                                                                       // end catch
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown"); // no exception at all
    }                                                                           // end assertThatThrownBy

    static void test(String name, Runnable body) {                              // tiny runner
        try { body.run(); System.out.println("PASS " + name); }                 // green
        catch (AssertionError e) { System.out.println("FAIL " + name + " -> " + e.getMessage()); } // red, with the message
    }                                                                           // end test

    static BigDecimal total(List<BigDecimal> prices) { return prices.stream().reduce(BigDecimal.ZERO, BigDecimal::add); } // code under test

    public static void main(String[] args) {                                    // entry point
        BigDecimal t = total(List.of(new BigDecimal("199.5"), new BigDecimal("299.50"))); // scale 2 result: 499.00
        test("total isEqualTo 499.0", () -> assertThat(t).isEqualTo(new BigDecimal("499.0"))); // fails: 499.00 vs 499.0
        test("total isEqualByComparingTo 499", () -> assertThat(t).isEqualByComparingTo("499")); // passes: same number
        test("ids containsExactly 1,2,3", () -> assertThat(List.of(1, 3, 2)).containsExactly(1, 2, 3)); // order matters
        test("negative qty throws", () -> assertThatThrownBy(() -> { throw new IllegalArgumentException("qty must be positive"); }, IllegalArgumentException.class, "positive")); // passes
        test("no exception", () -> assertThatThrownBy(() -> {}, IllegalArgumentException.class, "x")); // fails: nothing thrown
        String[][] rows = {{"1", "free"}, {"499", "free"}, {"500", "free"}, {"501", "49"}}; // @CsvSource-style table: order total -> shipping
        Function<Integer, String> shipping = amount -> amount < 500 ? "free" : "49"; // code under test (with a boundary bug)
        for (String[] r : rows) test("shipping(" + r[0] + ") = " + r[1], () -> assertThat(shipping.apply(Integer.parseInt(r[0]))).isEqualTo(r[1])); // one result per row
    }                                                                           // end main
}                                                                               // end class
```

```text
FAIL total isEqualTo 499.0 -> expected: 499.0 but was: 499.00
PASS total isEqualByComparingTo 499
FAIL ids containsExactly 1,2,3 -> expected exactly: [1, 2, 3] but was: [1, 3, 2]
PASS negative qty throws
FAIL no exception -> expected IllegalArgumentException but nothing was thrown
PASS shipping(1) = free
PASS shipping(499) = free
FAIL shipping(500) = free -> expected: free but was: 49
PASS shipping(501) = 49
```

The parameterized rows found the boundary bug (500 should still ship free: the rule was "up to 500"). In real JUnit:

```java
@ParameterizedTest(name = "shipping({0}) = {1}")                               // not run: one test per row, named in the report
@CsvSource({"1, free", "499, free", "500, free", "501, 49"})                   // the table, boundaries included
void shipping(int amount, String expected) {                                    // arguments converted from the CSV
    assertThat(pricing.shipping(amount)).isEqualTo(expected);                   // AssertJ
}                                                                               // end test
```

Other sources: `@ValueSource(ints = {...})`, `@EnumSource`, `@MethodSource("cases")` for objects. Always include the **boundaries** (0, 1, the limit, limit + 1) and empty and null inputs.

## 6. Test doubles and a Mockito built from a proxy
> **In one line:** a mock is a dynamic proxy that records every call and answers from a table of stubs; `when(mock.find(7))` works because the call to `find(7)` happens first, is recorded as the "last call", and `when` then attaches the answer to it.
>
> **Picture:** a stand-in actor at rehearsal who says exactly the lines you hand them and keeps a notebook of every line anyone spoke to them.

```java
import java.lang.reflect.*;                                                     // Proxy
import java.util.*;                                                             // collections

public class MiniMockito {                                                      // how mock(), when(), verify() and captors work
    record Call(Object mock, String method, List<Object> args) {}               // one recorded invocation
    static final List<Call> calls = new ArrayList<>();                          // every call on every mock
    static final Map<Call, Object> stubs = new LinkedHashMap<>();               // call -> answer (or exception)
    static final Set<Call> usedStubs = new HashSet<>();                         // stubs that were hit
    static Call lastCall;                                                       // the trick behind when(...)
    static Object verifying; static int wantedTimes;                            // pending verify(mock, n)

    static Object defaultFor(Class<?> r) {                                      // Mockito's RETURNS_DEFAULTS
        if (r == boolean.class) return false;                                   // false
        if (r == int.class) return 0;                                           // zero
        if (r == Optional.class) return Optional.empty();                       // empty Optional, not null
        if (r == List.class) return List.of();                                  // empty collection, not null
        return null;                                                            // everything else
    }                                                                           // end defaultFor

    @SuppressWarnings("unchecked")                                              // Proxy returns Object
    static <T> T mock(Class<T> type) {                                          // mock(OrderRepo.class)
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> { // every call lands here
            if (m.getName().equals("equals")) return p == a[0];                 // identity, so records can compare mocks
            if (m.getName().equals("hashCode")) return System.identityHashCode(p); // identity hash
            if (m.getName().equals("toString")) return "mock(" + type.getSimpleName() + ")"; // readable
            Call c = new Call(p, m.getName(), a == null ? List.of() : List.of(a)); // this invocation
            if (verifying == p) {                                               // verify(mock, n).method(args)
                verifying = null;                                               // one check per verify()
                long n = calls.stream().filter(c::equals).count();              // how often it really happened
                if (n != wantedTimes) throw new AssertionError("wanted " + wantedTimes + " call(s) of " + c.method() + c.args() + " but there were " + n + "; calls: " + calls.stream().filter(x -> x.mock() == p).map(x -> x.method() + x.args()).toList()); // explain
                return defaultFor(m.getReturnType());                           // value is ignored
            }                                                                   // end verification
            calls.add(c); lastCall = c;                                         // record it
            if (stubs.containsKey(c)) {                                         // stubbed?
                usedStubs.add(c);                                               // mark as used
                Object ans = stubs.get(c);                                      // the canned answer
                if (ans instanceof Throwable t) throw t;                        // thenThrow
                return ans;                                                     // thenReturn
            }                                                                   // end stubbed
            return defaultFor(m.getReturnType());                               // unstubbed: a harmless default
        });                                                                     // end proxy
    }                                                                           // end mock

    record Stubbing(Call call) {                                                // what when() returns
        void thenReturn(Object v) { stubs.put(call, v); }                       // canned value
        void thenThrow(Throwable t) { stubs.put(call, t); }                     // canned exception
    }                                                                           // end Stubbing
    static Stubbing when(Object ignored) { calls.remove(lastCall); return new Stubbing(lastCall); } // the call already happened; un-record it
    static <T> T verify(T mock, int times) { verifying = mock; wantedTimes = times; return mock; } // the next call on mock is a check
    static List<List<Object>> captured(Object mock, String method) {            // ArgumentCaptor
        return calls.stream().filter(c -> c.mock() == mock && c.method().equals(method)).map(Call::args).toList(); // every argument list
    }                                                                           // end captured
    static void reset() { calls.clear(); stubs.clear(); usedStubs.clear(); }    // fresh state per test

    interface OrderRepo { Optional<String> findStatus(long id); void save(long id, String status); } // collaborator 1
    interface Mailer { boolean send(String to, String text); }                  // collaborator 2
    record OrderService(OrderRepo repo, Mailer mailer) {                        // the class under test
        String cancel(long id, String user) {                                   // business logic
            String st = repo.findStatus(id).orElseThrow(() -> new IllegalArgumentException("no order " + id)); // must exist
            if (st.equals("SHIPPED")) return "too late";                        // rule
            repo.save(id, "CANCELLED");                                         // state change
            mailer.send(user, "Order " + id + " cancelled");                    // side effect
            return "cancelled";                                                 // result
        }                                                                       // end cancel
    }                                                                           // end OrderService

    public static void main(String[] args) {                                    // four tests
        OrderRepo repo = mock(OrderRepo.class); Mailer mailer = mock(Mailer.class); // the doubles
        OrderService svc = new OrderService(repo, mailer);                      // like @InjectMocks
        when(repo.findStatus(7)).thenReturn(Optional.of("OPEN"));               // given order 7 is open
        when(repo.findStatus(9)).thenReturn(Optional.of("PAID"));               // a stub this test never uses
        System.out.println("1 result: " + svc.cancel(7, "asha"));               // when
        verify(repo, 1).save(7L, "CANCELLED");                                  // then: saved once
        verify(mailer, 1).send("asha", "Order 7 cancelled");                    // then: mailed once
        System.out.println("1 mail args captured: " + captured(mailer, "send")); // ArgumentCaptor
        System.out.println("1 unused stubs (strict stubs would fail the test): " + stubs.keySet().stream().filter(s -> !usedStubs.contains(s)).map(s -> s.method() + s.args()).toList()); // UnnecessaryStubbingException
        try { verify(mailer, 1).send("asha", "Order 7 canceled"); } catch (AssertionError e) { System.out.println("1 typo in verify -> " + e.getMessage()); } // a failing verification
        reset();                                                                // test 2
        try { svc.cancel(8, "asha"); } catch (IllegalArgumentException e) { System.out.println("2 unstubbed find -> Optional.empty() -> " + e.getMessage()); } // defaults
        verify(repo, 0).save(8L, "CANCELLED");                                  // never saved
        System.out.println("2 save never called: verified");                    // passed
        reset();                                                                // test 3
        when(repo.findStatus(5)).thenThrow(new IllegalStateException("db down")); // simulate a failure that's hard to cause for real
        try { svc.cancel(5, "asha"); } catch (IllegalStateException e) { System.out.println("3 thenThrow -> " + e.getMessage() + ", mails sent: " + captured(mailer, "send").size()); } // propagated, no mail
    }                                                                           // end main
}                                                                               // end class
```

```text
1 result: cancelled
1 mail args captured: [[asha, Order 7 cancelled]]
1 unused stubs (strict stubs would fail the test): [findStatus[9]]
1 typo in verify -> wanted 1 call(s) of send[asha, Order 7 canceled] but there were 0; calls: [send[asha, Order 7 cancelled]]
2 unstubbed find -> Optional.empty() -> no order 8
2 save never called: verified
3 thenThrow -> db down, mails sent: 0
```

What real Mockito adds on top of the same idea:
- **Argument matchers**: `when(repo.findStatus(anyLong()))`, `verify(mailer).send(eq("asha"), contains("cancelled"))`. If one argument uses a matcher, all must (`InvalidUseOfMatchersException`).
- **Verification modes**: `times(2)`, `never()`, `atLeastOnce()`, `verifyNoMoreInteractions(mock)` (use sparingly: it makes tests brittle).
- **`ArgumentCaptor`**: `ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class); verify(mailer).send(eq("asha"), text.capture()); assertThat(text.getValue()).contains("7");`
- **Strict stubs**: with `MockitoExtension` (the default strictness), an unused stub fails the test with `UnnecessaryStubbingException`. It keeps tests honest after refactoring.
- **Spies** (`spy(realObject)`, `@Spy`, `@MockitoSpyBean`): real methods run unless stubbed; stub them with `doReturn(x).when(spy).method()` so the real method isn't called while stubbing.
- **Limits**: Mockito's inline mock maker (the default since Mockito 5) can mock final classes and static methods (`mockStatic`), but needing to is usually a design smell.

**When to mock and when not to:** mock what crosses a boundary you don't want in a unit test (HTTP clients, message brokers, the clock, email). Don't mock value objects, simple collaborators or the class under test, and prefer a real database (Testcontainers) to mocking repositories when the SQL is what you need to test. Don't mock types you don't own in detail: wrap them in your own small interface and mock that.

## 7. The Spring TestContext framework and context caching
> **In one line:** a Spring test asks the TestContext framework for an `ApplicationContext`; the framework builds a key from the test's configuration (classes, profiles, properties, `@MockitoBean`s, ...), starts a context only for a key it hasn't seen, and caches it for every later test class with the same key.
>
> **Picture:** a hotel that keeps rooms made up for returning guests: a guest asking for exactly the same room setup walks straight in; "the same, but with one extra pillow" means a whole new room has to be prepared.

How `@SpringBootTest` finds your configuration: it searches **upwards** from the test's package for a class annotated `@SpringBootApplication` or `@SpringBootConfiguration`, then builds the context from it. Keep tests in the same package tree as the main class.

The cache key is built from `@ContextConfiguration` classes and locations, initializers, **context customizers** (which include `@DynamicPropertySource`, `@MockitoBean`, `@MockitoSpyBean`, `@TestBean` and Boot's test features), `@ActiveProfiles`, `@TestPropertySource` and `@WebAppConfiguration`. The cache holds 32 contexts by default (`spring.test.context.cache.maxSize`) and evicts the least recently used. `@DirtiesContext` closes a context after the test class, so the next class must start it again.

The simulation runs a suite of eight test classes through that cache (size 3 here, to show eviction), then the same suite after moving the extra mock and property into one shared base class:

```java
import java.util.*;                                                             // collections

public class ContextCache {                                                     // the TestContext framework's static cache
    record TestClass(String name, String key, double startSeconds, boolean dirties) {} // a test class and its context key

    static double runSuite(List<TestClass> suite, int maxSize) {                // run every class in order
        LinkedHashMap<String, Integer> cache = new LinkedHashMap<>(16, 0.75f, true); // access-ordered: LRU first
        int started = 0; double seconds = 0;                                    // counters
        for (TestClass t : suite) {                                             // each test class
            String what;                                                        // what happened
            if (cache.containsKey(t.key())) what = "reused context #" + cache.get(t.key()); // same key: free
            else {                                                              // a new key
                cache.put(t.key(), ++started); seconds += t.startSeconds();     // start it (slow)
                what = "STARTED context #" + started + " (" + t.startSeconds() + " s)"; // report
                if (cache.size() > maxSize) {                                   // too many contexts
                    String eldest = cache.keySet().iterator().next();           // least recently used
                    what += ", evicted #" + cache.remove(eldest);               // closed
                }                                                               // end eviction
            }                                                                   // end new key
            if (t.dirties()) what += ", then closed by @DirtiesContext";        // gone after this class
            System.out.printf("  %-22s %-62s %s%n", t.name(), t.key(), what);   // one line
            if (t.dirties()) cache.remove(t.key());                             // next user must start it again
        }                                                                       // end suite
        System.out.printf("  contexts started: %d, startup time: %.1f s%n", started, seconds); // the cost
        return seconds;                                                         // for comparison
    }                                                                           // end runSuite

    public static void main(String[] args) {                                    // entry point
        String full = "full|profile=test|props={}|mocks={}";                    // the common integration-test setup
        List<TestClass> suite = List.of(                                        // as found in many projects
            new TestClass("OrderControllerTest", "webmvc[OrderController]|mocks={OrderService}", 1.5, false),     // a web slice
            new TestClass("CheckoutIT", full, 6.0, false),                      // full context
            new TestClass("RefundIT", full, 6.0, false),                        // same key
            new TestClass("ReportIT", "full|profile=test|props={report.enabled=true}|mocks={}", 6.0, false), // one extra property
            new TestClass("EmailIT", "full|profile=test|props={}|mocks={Mailer}", 6.0, false),               // one extra @MockitoBean
            new TestClass("InventoryIT", full, 6.0, true),                      // @DirtiesContext "to be safe"
            new TestClass("AuditIT", full, 6.0, false),                         // must start again
            new TestClass("OrderControllerTest2", "webmvc[OrderController]|mocks={OrderService}", 1.5, false)); // evicted earlier?
        System.out.println("suite as written:");                                // before
        double before = runSuite(suite, 3);                                     // run it
        String shared = "full|profile=test|props={report.enabled=true}|mocks={Mailer}"; // one base class for every IT
        List<TestClass> fixed = new ArrayList<>();                              // after
        for (TestClass t : suite) fixed.add(t.name().endsWith("IT") ? new TestClass(t.name(), shared, 6.0, false) : t); // same key, no @DirtiesContext
        System.out.println("after a shared base class and no @DirtiesContext:"); // after
        double after = runSuite(fixed, 3);                                      // run it
        System.out.printf("saved %.1f s of context startup%n", before - after); // the gain
    }                                                                           // end main
}                                                                               // end class
```

```text
suite as written:
  OrderControllerTest    webmvc[OrderController]|mocks={OrderService}                   STARTED context #1 (1.5 s)
  CheckoutIT             full|profile=test|props={}|mocks={}                            STARTED context #2 (6.0 s)
  RefundIT               full|profile=test|props={}|mocks={}                            reused context #2
  ReportIT               full|profile=test|props={report.enabled=true}|mocks={}         STARTED context #3 (6.0 s)
  EmailIT                full|profile=test|props={}|mocks={Mailer}                      STARTED context #4 (6.0 s), evicted #1
  InventoryIT            full|profile=test|props={}|mocks={}                            reused context #2, then closed by @DirtiesContext
  AuditIT                full|profile=test|props={}|mocks={}                            STARTED context #5 (6.0 s)
  OrderControllerTest2   webmvc[OrderController]|mocks={OrderService}                   STARTED context #6 (1.5 s), evicted #3
  contexts started: 6, startup time: 27.0 s
after a shared base class and no @DirtiesContext:
  OrderControllerTest    webmvc[OrderController]|mocks={OrderService}                   STARTED context #1 (1.5 s)
  CheckoutIT             full|profile=test|props={report.enabled=true}|mocks={Mailer}   STARTED context #2 (6.0 s)
  RefundIT               full|profile=test|props={report.enabled=true}|mocks={Mailer}   reused context #2
  ReportIT               full|profile=test|props={report.enabled=true}|mocks={Mailer}   reused context #2
  EmailIT                full|profile=test|props={report.enabled=true}|mocks={Mailer}   reused context #2
  InventoryIT            full|profile=test|props={report.enabled=true}|mocks={Mailer}   reused context #2
  AuditIT                full|profile=test|props={report.enabled=true}|mocks={Mailer}   reused context #2
  OrderControllerTest2   webmvc[OrderController]|mocks={OrderService}                   reused context #1
  contexts started: 2, startup time: 7.5 s
saved 19.5 s of context startup
```

**Dry run** of the first suite (cache size 3; the list is ordered from least to most recently used):

| Class | Key seen before? | Cache after (LRU → MRU) | Cost |
|---|---|---|---|
| OrderControllerTest | no | #1 | 1.5 s |
| CheckoutIT | no | #1, #2 | 6.0 s |
| RefundIT | yes (#2) | #1, #2 | 0 |
| ReportIT | no (one extra property) | #1, #2, #3 | 6.0 s |
| EmailIT | no (one extra mock) | #2, #3, #4 (4 entries > 3, so #1 is evicted) | 6.0 s |
| InventoryIT | yes (#2), then `@DirtiesContext` | #3, #4 (#2 closed) | 0 |
| AuditIT | no longer cached | #3, #4, #5 | 6.0 s |
| OrderControllerTest2 | evicted earlier | #4, #5, #6 (#3 evicted) | 1.5 s |

How to keep the cache effective:
- Put shared integration-test configuration (`@SpringBootTest`, profiles, containers, `@MockitoBean`s that most tests need) in **one abstract base class** or a meta-annotation, so most classes produce the same key.
- Avoid `@DirtiesContext` unless a test really breaks the context (for example by changing a singleton bean's state); fix the leak instead.
- Every distinct `@MockitoBean` combination, `@TestPropertySource` value or profile is a new context. Prefer slices with mocks for focused tests, and few, uniform `@SpringBootTest` classes.
- Spring's debug log for `org.springframework.test.context.cache` prints cache statistics (hits, misses, size), so you can count contexts.

## 8. Test slices: what each one loads
> **In one line:** a slice starts only the auto-configuration and beans for one layer, so it's fast and focused; anything else the layer needs must be supplied, usually as a `@MockitoBean`.
>
> **Picture:** testing a car's dashboard on a bench: the gauges and wiring are real, the engine is replaced by a signal generator.

| Slice (Boot 4 module) | Loads | Doesn't load | Typical use |
|---|---|---|---|
| `@WebMvcTest` (`spring-boot-webmvc-test`) | MVC infrastructure, `@Controller`, `@ControllerAdvice`, `@JacksonComponent`, `Converter`, `GenericConverter`, `Filter`, `HandlerInterceptor`, `WebMvcConfigurer`, `WebMvcRegistrations`, `HandlerMethodArgumentResolver`; security; `MockMvc`/`MockMvcTester` | `@Service`, `@Repository`, other `@Component`s, `@ConfigurationProperties` beans | Status codes, JSON shape, validation, error bodies, security rules |
| `@DataJpaTest` (`spring-boot-data-jpa-test`) | JPA, `@Entity` classes, Spring Data repositories, `TestEntityManager`, an embedded database if one is on the classpath; each test is transactional and **rolls back** | Web layer, services, other components | Queries, mappings, constraints, fetch plans |
| `@JdbcTest` | `DataSource`, `JdbcTemplate`/`JdbcClient`, transactions | JPA, web | Plain SQL code |
| `@JsonTest` | Jackson and `JacksonTester` | Everything else | Serialisation of DTOs (dates, money, enums) |
| `@RestClientTest` (`spring-boot-restclient-test`) | `RestClient.Builder`, `MockRestServiceServer` | Everything else | Your HTTP client code against a fake server |
| `@SpringBootTest` | The whole application | Nothing | Wiring, transactions across layers, end-to-end flows |

The most common slice failure is a bean the slice didn't load. The simulation applies `@WebMvcTest`'s include rules to a small application and resolves constructor dependencies:

```java
import java.util.*;                                                             // collections

public class SliceLoading {                                                     // which beans a slice loads, and what's missing
    record Bean(String name, String kind, List<String> deps) {}                 // a class found by component scanning
    static final List<Bean> APP = List.of(                                      // the application
        new Bean("OrderController", "controller", List.of("OrderService")),     // @RestController
        new Bean("PaymentController", "controller", List.of("PaymentService")), // another @RestController
        new Bean("ApiErrors", "controllerAdvice", List.of()),                   // @RestControllerAdvice
        new Bean("MoneyJson", "jacksonComponent", List.of()),                   // @JacksonComponent
        new Bean("AuditFilter", "filter", List.of("AuditLog")),                 // a servlet Filter bean
        new Bean("OrderService", "service", List.of("OrderRepository", "PaymentClient")), // @Service
        new Bean("PaymentService", "service", List.of("PaymentClient")),        // @Service
        new Bean("OrderRepository", "repository", List.of()),                   // a Spring Data JPA repository
        new Bean("PaymentClient", "component", List.of()),                      // @Component
        new Bean("AuditLog", "component", List.of()));                          // @Component
    static final Set<String> WEBMVC = Set.of("controller", "controllerAdvice", "jacksonComponent", "filter"); // @WebMvcTest include filter (subset)

    static void start(String label, String slice, Set<String> controllers, Set<String> mocks) { // build one test context
        List<String> loaded = new ArrayList<>(), problems = new ArrayList<>();  // results
        for (Bean b : APP) {                                                    // component scan with the slice's filter
            boolean in = switch (slice) {                                       // include rules
                case "webmvc" -> WEBMVC.contains(b.kind()) && (!b.kind().equals("controller") || controllers.isEmpty() || controllers.contains(b.name())); // controllers= narrows
                case "datajpa" -> b.kind().equals("repository");                // repositories only
                default -> true;                                                // @SpringBootTest: everything
            };                                                                  // end rules
            if (in) loaded.add(b.name());                                       // in the context
        }                                                                       // end scan
        Set<String> available = new HashSet<>(loaded); available.addAll(mocks); // real beans + @MockitoBean mocks
        for (Bean b : APP)                                                      // constructor injection
            if (loaded.contains(b.name()))                                      // only loaded beans are created
                for (String d : b.deps())                                       // each dependency
                    if (!available.contains(d)) problems.add("NoSuchBeanDefinitionException: no bean of type " + d + " (needed by " + b.name() + ")"); // the classic failure
        System.out.println(label);                                              // which test
        System.out.println("  loaded: " + loaded + (mocks.isEmpty() ? "" : " + mocks " + new TreeSet<>(mocks))); // what started
        System.out.println(problems.isEmpty() ? "  context started" : "  FAILED: " + String.join("; ", problems)); // outcome
    }                                                                           // end start

    public static void main(String[] args) {                                    // entry point
        start("@WebMvcTest (no arguments, no mocks)", "webmvc", Set.of(), Set.of()); // every controller, nothing mocked
        start("@WebMvcTest(OrderController.class) + @MockitoBean OrderService", "webmvc", Set.of("OrderController"), Set.of("OrderService")); // forgot the filter's dependency
        start("@WebMvcTest(OrderController.class) + @MockitoBean OrderService, AuditLog", "webmvc", Set.of("OrderController"), Set.of("OrderService", "AuditLog")); // fixed
        start("@DataJpaTest", "datajpa", Set.of(), Set.of());                   // repositories only
        start("@SpringBootTest", "full", Set.of(), Set.of());                   // everything, nothing missing
    }                                                                           // end main
}                                                                               // end class
```

```text
@WebMvcTest (no arguments, no mocks)
  loaded: [OrderController, PaymentController, ApiErrors, MoneyJson, AuditFilter]
  FAILED: NoSuchBeanDefinitionException: no bean of type OrderService (needed by OrderController); NoSuchBeanDefinitionException: no bean of type PaymentService (needed by PaymentController); NoSuchBeanDefinitionException: no bean of type AuditLog (needed by AuditFilter)
@WebMvcTest(OrderController.class) + @MockitoBean OrderService
  loaded: [OrderController, ApiErrors, MoneyJson, AuditFilter] + mocks [OrderService]
  FAILED: NoSuchBeanDefinitionException: no bean of type AuditLog (needed by AuditFilter)
@WebMvcTest(OrderController.class) + @MockitoBean OrderService, AuditLog
  loaded: [OrderController, ApiErrors, MoneyJson, AuditFilter] + mocks [AuditLog, OrderService]
  context started
@DataJpaTest
  loaded: [OrderRepository]
  context started
@SpringBootTest
  loaded: [OrderController, PaymentController, ApiErrors, MoneyJson, AuditFilter, OrderService, PaymentService, OrderRepository, PaymentClient, AuditLog]
  context started
```

Two lessons: `@WebMvcTest` without `controllers` loads **every** controller (so you must mock every controller's dependencies), and filters and other web components come along with *their* dependencies too. Name the controller under test, and mock what the web layer needs.

## 9. Web tests: MockMvc in-process vs a real server
> **In one line:** MockMvc calls the `DispatcherServlet` directly with a fake request in the test's own thread, which is fast and sees the same transaction; `RANDOM_PORT` starts a real server and sends real HTTP, which tests the full stack but runs the request in another thread.
>
> **Picture:** rehearsing a play by reading the lines across a table (MockMvc) versus a dress rehearsal on the real stage with the curtain and lights (a real server).

The program tests the same tiny application both ways: once by calling its handler directly with a fake request, once over HTTP through the JDK's server bound to 127.0.0.1 on a port the OS picks (stopped in `finally`):

```java
import com.sun.net.httpserver.HttpServer;                                       // the JDK's HTTP server
import java.net.*;                                                              // addresses and URIs
import java.net.http.*;                                                         // the JDK's HTTP client
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.*;                                                             // collections

public class InProcessVsHttp {                                                  // one app, two ways to test it
    record Req(String method, String path, String body) {}                      // what MockMvc builds
    record Res(int status, String contentType, String body) {}                  // what MockMvc returns
    static final Map<Long, String> ORDERS = new HashMap<>(Map.of(7L, "OPEN"));  // the "database"

    static Res handle(Req r) {                                                  // the application (our DispatcherServlet)
        if (r.method().equals("GET") && r.path().matches("/api/orders/\\d+")) { // GET /api/orders/{id}
            long id = Long.parseLong(r.path().substring(12));                   // path variable
            String st = ORDERS.get(id);                                         // look up
            return st == null ? new Res(404, "application/problem+json", "{\"title\":\"Order not found\",\"status\":404}") // ProblemDetail
                              : new Res(200, "application/json", "{\"id\":" + id + ",\"status\":\"" + st + "\"}"); // the order
        }                                                                       // end GET
        if (r.method().equals("POST") && r.path().equals("/api/orders")) {      // POST /api/orders
            if (!r.body().matches("\\{\"qty\":[1-9]\\d*}")) return new Res(400, "application/problem+json", "{\"title\":\"Invalid request\",\"status\":400}"); // validation
            long id = ORDERS.size() + 7;                                        // next id
            ORDERS.put(id, "OPEN");                                             // store
            return new Res(201, "application/json", "{\"id\":" + id + "}");     // created
        }                                                                       // end POST
        return new Res(404, "application/problem+json", "{\"title\":\"No handler\",\"status\":404}"); // no route
    }                                                                           // end handle

    static void expect(String how, Res res, int status, String bodyPart) {      // the shared assertions
        boolean ok = res.status() == status && res.body().contains(bodyPart);   // status and body
        System.out.printf("  %-9s %-4s %d %-26s %s%n", how, ok ? "PASS" : "FAIL", res.status(), res.contentType(), res.body()); // report
    }                                                                           // end expect

    public static void main(String[] args) throws Exception {                   // entry point
        List<Object[]> cases = List.of(new Object[]{new Req("GET", "/api/orders/7", ""), 200, "OPEN"}, // found
                new Object[]{new Req("GET", "/api/orders/42", ""), 404, "not found"},                  // missing
                new Object[]{new Req("POST", "/api/orders", "{\"qty\":0}"), 400, "Invalid"});           // validation
        System.out.println("in-process (like MockMvc): no port, same thread");  // style 1
        for (Object[] c : cases) expect("in-proc", handle((Req) c[0]), (int) c[1], (String) c[2]); // direct calls
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // 127.0.0.1, port chosen by the OS
        server.createContext("/", ex -> {                                       // adapt HTTP to our handler
            Res res = handle(new Req(ex.getRequestMethod(), ex.getRequestURI().getPath(), new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))); // call the app
            byte[] b = res.body().getBytes(StandardCharsets.UTF_8);             // body bytes
            ex.getResponseHeaders().add("Content-Type", res.contentType());     // real header
            ex.sendResponseHeaders(res.status(), b.length);                     // real status line
            ex.getResponseBody().write(b); ex.close();                          // send and finish
        });                                                                     // end context
        server.start();                                                         // listening on loopback only
        try {                                                                   // always stop the server
            HttpClient client = HttpClient.newHttpClient();                     // a real client
            String base = "http://127.0.0.1:" + server.getAddress().getPort();  // the random port
            System.out.println("over HTTP (like RANDOM_PORT): real socket on 127.0.0.1, server thread"); // style 2
            for (Object[] c : cases) {                                          // the same cases
                Req q = (Req) c[0];                                             // request
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + q.path())); // real request
                HttpResponse<String> r = client.send(q.method().equals("GET") ? b.GET().build() : b.POST(HttpRequest.BodyPublishers.ofString(q.body())).build(), HttpResponse.BodyHandlers.ofString()); // send it
                expect("http", new Res(r.statusCode(), r.headers().firstValue("Content-Type").orElse("-"), r.body()), (int) c[1], (String) c[2]); // same assertions
            }                                                                   // end cases
        } finally {                                                             // clean up
            server.stop(0);                                                     // stop listening
            System.out.println("server stopped");                               // nothing left running
        }                                                                       // end try
    }                                                                           // end main
}                                                                               // end class
```

```text
in-process (like MockMvc): no port, same thread
  in-proc   PASS 200 application/json           {"id":7,"status":"OPEN"}
  in-proc   PASS 404 application/problem+json   {"title":"Order not found","status":404}
  in-proc   PASS 400 application/problem+json   {"title":"Invalid request","status":400}
over HTTP (like RANDOM_PORT): real socket on 127.0.0.1, server thread
  http      PASS 200 application/json           {"id":7,"status":"OPEN"}
  http      PASS 404 application/problem+json   {"title":"Order not found","status":404}
  http      PASS 400 application/problem+json   {"title":"Invalid request","status":400}
server stopped
```

What changes between the two in a Spring application:

| | MockMvc / `MockMvcTester` | `RANDOM_PORT` + `RestTestClient` |
|---|---|---|
| Server | None; `DispatcherServlet` called directly | Real embedded Tomcat or Jetty |
| Speed | Fast | Slower (real sockets, real server) |
| Thread | The test's thread | A server thread |
| `@Transactional` on the test | Wraps the request: changes roll back | **Doesn't apply** to the server thread: data is committed and must be cleaned up |
| What it misses | Container-level behaviour: real error pages, servlet container filters, HTTP/1.1 details, compression | Nothing in your app |
| Good for | Most controller tests | A few end-to-end checks |

## 10. Data tests: rollback per test, and the bugs rollback hides
> **In one line:** `@DataJpaTest` (and any `@Transactional` test) wraps each test in a transaction and rolls it back, which keeps tests independent; but a test that never commits never sees errors that only appear at flush or commit time.
>
> **Picture:** practising a speech in an empty room and then shredding the notes: perfect for trying again, but you never find out that the projector at the real venue won't connect.

The program runs three "tests" on real SQLite through the teaching driver, each in its own transaction. The `orders` table has a **deferred** foreign key, which (like `DEFERRABLE INITIALLY DEFERRED` constraints in PostgreSQL, or JPA inserts that are only flushed at commit) is checked at `COMMIT`, not at `INSERT`:

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // collections

public class RollbackPerTest {                                                  // what @DataJpaTest does around each test
    static Connection con;                                                      // one connection, like the test's DataSource
    interface Body { void run() throws SQLException; }                          // a test body

    static long count(String table) throws SQLException {                       // a quick query
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) { rs.next(); return rs.getLong(1); } // one number
    }                                                                           // end count

    static void exec(String sql) throws SQLException { try (Statement st = con.createStatement()) { st.executeUpdate(sql); } } // run a statement

    static void test(String name, boolean commit, Body body) {                  // one test in its own transaction
        try {                                                                   // run it
            con.setAutoCommit(false);                                           // the test-managed transaction begins
            body.run();                                                         // the test
            if (commit) con.commit(); else con.rollback();                      // @Commit vs the default rollback
            System.out.println("PASS " + name + (commit ? " (committed)" : " (rolled back)")); // green
        } catch (SQLException | AssertionError e) {                             // red
            System.out.println("FAIL " + name + " -> " + e.getMessage());       // why
            try { con.rollback(); } catch (SQLException ignored) { }            // leave a clean database
        }                                                                       // end try
    }                                                                           // end test

    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); } // assertion

    public static void main(String[] args) throws Exception {                   // entry point
        con = DriverManager.getConnection("jdbc:minisqlite::memory:");          // real SQLite
        exec("PRAGMA foreign_keys = ON");                                       // SQLite checks foreign keys only when asked
        exec("CREATE TABLE customers (id INTEGER PRIMARY KEY, email TEXT NOT NULL UNIQUE)"); // parent
        exec("CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER NOT NULL REFERENCES customers(id) DEFERRABLE INITIALLY DEFERRED)"); // checked at COMMIT
        test("createsCustomer", false, () -> {                                  // test 1
            exec("INSERT INTO customers VALUES (1, 'asha@shop.in')");           // arrange + act
            check(count("customers") == 1, "expected 1 customer");              // assert inside the transaction
        });                                                                     // end test 1
        System.out.println("  customers after test 1: " + count("customers"));  // rolled back: 0
        test("emailIsUnique", false, () -> {                                    // test 2 starts from a clean table
            exec("INSERT INTO customers VALUES (1, 'asha@shop.in')");           // would clash if test 1 had leaked
            try { exec("INSERT INTO customers VALUES (2, 'asha@shop.in')"); check(false, "duplicate accepted"); } // immediate constraint
            catch (SQLException e) { check(e.getMessage().contains("UNIQUE"), "wrong error: " + e.getMessage()); } // rejected at INSERT
        });                                                                     // end test 2
        Body orphan = () -> {                                                   // test 3's body: an order for a customer that doesn't exist
            exec("INSERT INTO orders VALUES (10, 99)");                         // accepted for now: the check is deferred
            check(count("orders") == 1, "expected 1 order");                    // looks fine inside the transaction
        };                                                                      // end body
        test("ordersNeedACustomer (default rollback)", false, orphan);          // the bug is invisible
        test("ordersNeedACustomer (committed)", true, orphan);                  // the bug appears at COMMIT
        System.out.println("  orders after both: " + count("orders"));          // nothing leaked
        con.close();                                                            // done
    }                                                                           // end main
}                                                                               // end class
```

```text
PASS createsCustomer (rolled back)
  customers after test 1: 0
PASS emailIsUnique (rolled back)
PASS ordersNeedACustomer (default rollback) (rolled back)
FAIL ordersNeedACustomer (committed) -> FOREIGN KEY constraint failed
  orders after both: 0
```

The same blind spot exists in JPA tests: until the persistence context **flushes**, Hibernate hasn't sent the `INSERT` at all, so unique constraints, foreign keys, column lengths and triggers aren't checked, and a rolled-back test can pass with an entity the database would reject. The fixes:
- Call `em.flush()` (or `repository.saveAndFlush(...)`, or `TestEntityManager.flush()`) before asserting, so SQL actually runs inside the test.
- For behaviour that depends on commit (deferred constraints, `@TransactionalEventListener(AFTER_COMMIT)`, `REQUIRES_NEW`, other threads seeing the data), write a test without the test-managed transaction (`@Transactional(propagation = NOT_SUPPORTED)` on the class, or `@Commit`) and clean up explicitly.
- Remember the opposite trap too: a `@Transactional` test keeps the persistence context open, so **lazy loading works in the test but throws `LazyInitializationException` in production** (Day 14). Assert on what the service returns after its own transaction has ended.

## 11. Testcontainers: real infrastructure in tests
> **In one line:** Testcontainers starts a real PostgreSQL, Kafka or Redis in Docker for the test run, and Spring Boot's `@ServiceConnection` points your application at it, so tests use the same database engine as production instead of an imitation.
>
> **Picture:** a flight simulator built from the real aircraft's cockpit instead of a cardboard copy: the switches behave exactly as they will in the air.

```java
@Testcontainers                                                                 // not run: JUnit extension that starts and stops @Container fields
@SpringBootTest                                                                 // the whole application
abstract class IntegrationTestBase {                                            // shared by every *IT class: one container, one cached context
    @Container @ServiceConnection                                               // Boot reads the container's URL, user and password
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17"); // static: one container for the class (and the shared context)
    @Container @ServiceConnection                                               // a second service, wired the same way
    static KafkaContainer kafka = new KafkaContainer("apache/kafka-native:4.1.0"); // a real broker
}                                                                               // end base class

class CheckoutIT extends IntegrationTestBase {                                  // inherits the containers and the context key
    @Autowired OrderRepository orders;                                          // real repository, real PostgreSQL
    @Test void storesOrder() { /* ... */ }                                      // real SQL, real constraints
}                                                                               // end class
```

Before `@ServiceConnection`, the same wiring was done by hand with `@DynamicPropertySource`:

```java
@DynamicPropertySource                                                          // not run: properties computed after the container started
static void props(DynamicPropertyRegistry r) {                                  // part of the context cache key
    r.add("spring.datasource.url", postgres::getJdbcUrl);                       // jdbc:postgresql://localhost:<random port>/test
    r.add("spring.datasource.username", postgres::getUsername);                 // generated credentials
    r.add("spring.datasource.password", postgres::getPassword);                 // generated credentials
}                                                                               // end props
```

**Why not H2 in PostgreSQL mode?** It's fast and needs no Docker, but it isn't PostgreSQL: different SQL for upserts (`ON CONFLICT`), JSON (`jsonb`), sequences and identity columns, locking (`SELECT ... FOR UPDATE SKIP LOCKED`), case and collation rules, and error messages. Tests pass on H2 and the query fails in production. Use H2 (or SQLite, as these notes do) for learning and unit-style repository tests only; use a container of the production engine for anything that matters.

Practical rules:
- Containers need Docker (or a compatible runtime) on the developer machine and in CI.
- Start each container **once** per test class (static field) or per suite (a shared base class or a singleton started in a static block), not per test.
- Keep the container configuration identical across classes, or each variant becomes a new context **and** new containers.
- Migrations (Flyway or Liquibase) run against the container at startup, so the schema is tested too.
- Testcontainers' optional reuse mode keeps containers alive between local runs; never rely on it in CI.

## 12. Flaky tests: time, waiting, randomness and locale
> **In one line:** a test is flaky when its result depends on something it doesn't control: the clock, thread timing, random numbers, test order, the machine's time zone or locale, or shared data. Control each input instead of retrying.
>
> **Picture:** a recipe that says "bake until it looks done": it works in your oven and burns in everyone else's.

```java
import java.time.*;                                                             // Clock, Instant, Duration
import java.util.*;                                                             // Random, Locale
import java.util.concurrent.atomic.AtomicBoolean;                               // a flag set by another thread
import java.util.function.BooleanSupplier;                                      // the condition to wait for

public class FlakyFixes {                                                       // four classic causes and their fixes
    record Coupon(Instant created) {                                            // a coupon valid for 24 hours
        boolean expiredNow() { return Instant.now().isAfter(created.plus(Duration.ofHours(24))); } // hidden input: the real clock
        boolean expired(Clock clock) { return Instant.now(clock).isAfter(created.plus(Duration.ofHours(24))); } // the clock is a parameter
    }                                                                           // end Coupon

    static boolean awaitTrue(BooleanSupplier cond, Duration timeout) throws InterruptedException { // what Awaitility does
        long deadline = System.nanoTime() + timeout.toNanos();                  // give up after the timeout
        while (System.nanoTime() < deadline) {                                  // poll
            if (cond.getAsBoolean()) return true;                               // done as soon as it's true
            Thread.sleep(10);                                                   // short pause between checks
        }                                                                       // end poll
        return cond.getAsBoolean();                                             // one last look
    }                                                                           // end awaitTrue

    public static void main(String[] args) throws Exception {                   // entry point
        Instant created = Instant.parse("2026-12-04T10:00:00Z");                // fixed test data
        Clock at23h = Clock.fixed(created.plus(Duration.ofHours(23)), ZoneOffset.UTC); // a frozen clock, 23 h later
        Clock at25h = Clock.offset(at23h, Duration.ofHours(2));                 // and 25 h later
        System.out.println("1 clock: expired at 23h = " + new Coupon(created).expired(at23h) + ", at 25h = " + new Coupon(created).expired(at25h)); // same answer every run
        System.out.println("1 with Instant.now(): the answer flips at " + created.plus(Duration.ofHours(24)) + ", so the same test passes today and fails tomorrow"); // expiredNow() depends on the day it runs
        AtomicBoolean done = new AtomicBoolean();                               // set by background work
        Thread worker = new Thread(() -> { try { Thread.sleep(300); } catch (InterruptedException e) { return; } done.set(true); }); // async job taking ~300 ms
        worker.start();                                                         // like @Async or a message listener
        Thread.sleep(20);                                                       // the flaky way: guess a delay
        System.out.println("2 sleep(20) then check: done = " + done.get() + " (fails, or passes on a slow day if the sleep is longer)"); // timing guess
        System.out.println("2 poll up to 5 s: done = " + awaitTrue(done::get, Duration.ofSeconds(5))); // waits only as long as needed
        worker.join();                                                          // tidy up
        Random seeded = new Random(42);                                         // a fixed seed
        System.out.println("3 seeded random: " + seeded.nextInt(100) + ", " + seeded.nextInt(100) + ", " + seeded.nextInt(100) + " (the same on every run)"); // reproducible
        System.out.println("4 locale: " + String.format(Locale.GERMANY, "%.2f", 1234.5) + " vs " + String.format(Locale.ROOT, "%.2f", 1234.5) + " (String.format without a locale depends on the machine)"); // comma vs dot
    }                                                                           // end main
}                                                                               // end class
```

```text
1 clock: expired at 23h = false, at 25h = true
1 with Instant.now(): the answer flips at 2026-12-05T10:00:00Z, so the same test passes today and fails tomorrow
2 sleep(20) then check: done = false (fails, or passes on a slow day if the sleep is longer)
2 poll up to 5 s: done = true
3 seeded random: 30, 63, 48 (the same on every run)
4 locale: 1234,50 vs 1234.50 (String.format without a locale depends on the machine)
```

The rules behind those lines:
1. **Time:** inject a `java.time.Clock` bean (`Clock.systemUTC()` in production, `Clock.fixed(...)` in tests). Never call `LocalDate.now()` without a clock in code you want to test, and never assert on "now".
2. **Waiting:** never `Thread.sleep` a guessed amount; poll for the condition with a timeout (Awaitility: `await().atMost(Duration.ofSeconds(5)).until(() -> repo.count() == 1)`), or make the async part synchronous in tests (a direct `TaskExecutor`).
3. **Randomness:** seed it, or inject the random source. Property-based tests print their seed on failure so you can replay it.
4. **Locale and time zone:** pass `Locale.ROOT` and explicit zones; CI machines often run in UTC with English locales, developer laptops don't.
5. **Order and shared state:** every test creates its own data (unique ids or emails), cleans up or rolls back, and never depends on another test having run. JUnit's `@TestMethodOrder` exists, but needing it is a smell.
6. **Ports and files:** use random ports (`RANDOM_PORT`, port 0) and temporary directories (`@TempDir`).
7. **Retries hide bugs.** Quarantine a flaky test, find the uncontrolled input, fix it.

## 13. Coverage vs mutation testing
> **In one line:** coverage shows which lines and branches ran during tests, not whether any assertion would notice a mistake; mutation testing makes small deliberate mistakes and counts how many your tests catch.
>
> **Picture:** a security guard who walked past every door (100% coverage) but never tried a handle; mutation testing is the inspector who unlocks a door and checks whether the guard notices.

The program measures line and branch coverage of a shipping-fee function for a weak and a strong test suite, then runs four mutants against each suite (the way PIT does for Java):

```java
import java.util.*;                                                             // collections

public class CoverageVsMutation {                                               // why 100% line coverage isn't enough
    interface Fee { int of(int total, boolean member); }                        // the function under test
    static final Set<String> hit = new TreeSet<>();                             // coverage probes reached

    static int original(int total, boolean member) {                            // free shipping for members or totals of 500 and up
        hit.add("line1");                                                       // probe: the if line
        hit.add(member ? "member=T" : "member=F");                              // branch probe 1
        if (!member) hit.add(total >= 500 ? "total>=500=T" : "total>=500=F");   // branch probe 2 (only evaluated when not a member)
        if (member || total >= 500) { hit.add("line2"); return 0; }             // free
        hit.add("line3"); return 49;                                            // paid
    }                                                                           // end original

    static final Map<String, Fee> MUTANTS = new LinkedHashMap<>();              // small deliberate bugs
    static {                                                                    // the mutation operators PIT applies
        MUTANTS.put(">= becomes >", (t, m) -> m || t > 500 ? 0 : 49);           // boundary change
        MUTANTS.put("|| becomes &&", (t, m) -> m && t >= 500 ? 0 : 49);         // logic change
        MUTANTS.put("return 0 becomes 1", (t, m) -> m || t >= 500 ? 1 : 49);    // return value change
        MUTANTS.put("member ignored", (t, m) -> t >= 500 ? 0 : 49);             // condition removed
    }                                                                           // end mutants

    static void evaluate(String name, int[][] cases) {                          // run a suite: {total, member, expected}
        hit.clear();                                                            // fresh coverage
        for (int[] c : cases) if (original(c[0], c[1] == 1) != c[2]) System.out.println("  the suite fails on the original!"); // sanity
        long lines = hit.stream().filter(h -> h.startsWith("line")).count();    // lines reached
        long branches = hit.stream().filter(h -> h.contains("=")).count();      // branch outcomes reached
        System.out.println(name + ": line coverage " + lines + "/3, branch coverage " + branches + "/4 " + hit); // coverage report
        int killed = 0;                                                         // mutation score
        for (Map.Entry<String, Fee> m : MUTANTS.entrySet()) {                   // each mutant
            boolean caught = Arrays.stream(cases).anyMatch(c -> m.getValue().of(c[0], c[1] == 1) != c[2]); // does any test fail?
            killed += caught ? 1 : 0;                                           // count kills
            System.out.println("  mutant '" + m.getKey() + "': " + (caught ? "killed" : "SURVIVED")); // per mutant
        }                                                                       // end mutants
        System.out.println("  mutation score " + killed + "/" + MUTANTS.size()); // the honest measure
    }                                                                           // end evaluate

    public static void main(String[] args) {                                    // entry point
        evaluate("weak suite {100,no}->49 {600,no}->0", new int[][]{{100, 0, 49}, {600, 0, 0}}); // every line runs
        evaluate("strong suite adds {500,no}->0 {100,yes}->0", new int[][]{{100, 0, 49}, {600, 0, 0}, {500, 0, 0}, {100, 1, 0}}); // boundary and member
    }                                                                           // end main
}                                                                               // end class
```

```text
weak suite {100,no}->49 {600,no}->0: line coverage 3/3, branch coverage 3/4 [line1, line2, line3, member=F, total>=500=F, total>=500=T]
  mutant '>= becomes >': SURVIVED
  mutant '|| becomes &&': killed
  mutant 'return 0 becomes 1': killed
  mutant 'member ignored': SURVIVED
  mutation score 2/4
strong suite adds {500,no}->0 {100,yes}->0: line coverage 3/3, branch coverage 4/4 [line1, line2, line3, member=F, member=T, total>=500=F, total>=500=T]
  mutant '>= becomes >': killed
  mutant '|| becomes &&': killed
  mutant 'return 0 becomes 1': killed
  mutant 'member ignored': killed
  mutation score 4/4
```

The weak suite already had **100% line coverage**, yet two of four bugs survived: nobody tested the boundary (500) or a member. Branch coverage hinted at the gap (3/4); the mutation score named the missing tests exactly. In real projects: JaCoCo reports line and branch coverage (use it to find untested code, not as a target to game); PIT (`pitest-maven`) runs mutation testing on the classes you choose, usually the core domain logic. A sensible bar is "every business rule has a test that fails when the rule is broken", which is what mutation testing measures.

## 14. A testing strategy for a Spring Boot service
> **In one line:** test each rule at the lowest level that can see it, keep test data explicit and unique, name tests after behaviour, and spend integration tests on the seams where bugs really hide: SQL, transactions, serialisation, security and configuration.
>
> **Picture:** a building inspector who checks wiring in each room, the fuse box once, and switches every light on at the end, not one who rebuilds the house to test a socket.

| What can break | Cheapest test that catches it |
|---|---|
| A business rule (discounts, state transitions, limits) | Unit test of the domain class or service, collaborators mocked or faked |
| Status codes, validation, JSON shape, error bodies | `@WebMvcTest` with `MockMvcTester` |
| Who may call what (401, 403, ownership) | `@WebMvcTest` with `spring-security-test`, plus service-level `@PreAuthorize` tests |
| A query, mapping, constraint or N+1 | `@DataJpaTest` against a Testcontainers database, with `flush()` |
| JSON details (dates, money, unknown fields) | `@JsonTest` |
| Your HTTP client's requests and error handling | `@RestClientTest` with `MockRestServiceServer`, or WireMock |
| Wiring, profiles, transactions across layers, migrations | A few `@SpringBootTest` integration tests with containers |
| The API contract with another team | Contract tests (Spring Cloud Contract, Pact) or an OpenAPI diff in CI |

**Test data:** each test builds the data it needs, with defaults for everything it doesn't care about and **unique** values where the database demands uniqueness. A builder keeps that short:

```java
import java.util.concurrent.atomic.AtomicInteger;                               // unique suffixes

public class TestDataBuilder {                                                  // explicit, unique test data
    record Customer(String email, String tier, int creditLimit) {}              // a domain object
    static final AtomicInteger SEQ = new AtomicInteger();                       // shared counter: unique, not shared data

    static class CustomerBuilder {                                              // aCustomer().withTier("GOLD").build()
        private String email = "user" + SEQ.incrementAndGet() + "@test.in";     // unique by default: no UNIQUE clashes between tests
        private String tier = "STANDARD";                                       // a sensible default
        private int creditLimit = 10_000;                                       // a sensible default
        CustomerBuilder withTier(String t) { tier = t; return this; }           // only what the test cares about
        CustomerBuilder withCreditLimit(int c) { creditLimit = c; return this; } // explicit
        Customer build() { return new Customer(email, tier, creditLimit); }     // the object
    }                                                                           // end builder

    static CustomerBuilder aCustomer() { return new CustomerBuilder(); }        // reads like a sentence

    public static void main(String[] args) {                                    // entry point
        Customer gold = aCustomer().withTier("GOLD").build();                   // this test is about tiers
        Customer poor = aCustomer().withCreditLimit(0).build();                 // this one is about credit
        Customer any = aCustomer().build();                                     // this one doesn't care
        System.out.println(gold);                                               // unique email, chosen tier
        System.out.println(poor);                                               // unique email, chosen limit
        System.out.println(any);                                                // all defaults
    }                                                                           // end main
}                                                                               // end class
```

```text
Customer[email=user1@test.in, tier=GOLD, creditLimit=10000]
Customer[email=user2@test.in, tier=STANDARD, creditLimit=0]
Customer[email=user3@test.in, tier=STANDARD, creditLimit=10000]
```

**Naming and shape:** name tests after behaviour, not methods: `cancellingAShippedOrderIsRefused()` or `@DisplayName("cancelling a shipped order is refused")`. Keep one behaviour per test with Arrange, Act, Assert visible; a reader should understand the rule from the test alone. When a test fails, its name and assertion message should tell you what broke without opening the code.

**Speed:** a fast suite gets run. Most tests should be plain unit tests (no Spring context), slices should share contexts, and integration tests should share containers. Run unit tests on every save, the full suite on every push.

## 15. Common mistakes
> **In one line:** these are the testing errors seen most in code reviews and slow, flaky CI pipelines.
>
> **Picture:** the potholes on the road to a trustworthy test suite.

1. **`@SpringBootTest` for everything.** Each test starts the whole application; the suite takes ten minutes, so people stop running it. Use unit tests and slices.
2. **Every class with its own `@MockitoBean` mix or properties**, plus `@DirtiesContext` "to be safe": dozens of contexts. Share a base configuration.
3. **Mocking everything, including the class under test's own logic or simple value objects**, and verifying every call: tests that break on every refactoring and prove nothing about behaviour. Assert on results and on the few interactions that matter (an email sent, a payment requested).
4. **Asserting nothing** (or only `assertNotNull`), which gives coverage without checking. Mutation testing exposes it.
5. **Rolled-back JPA tests without `flush()`**: constraint violations never reach the database (section 10).
6. **Lazy loading that works only because the test is `@Transactional`.**
7. **H2 instead of the production database**, so queries that use PostgreSQL features pass in tests and fail in production.
8. **`Thread.sleep` in tests**, the real clock, unseeded randomness, the machine's locale or time zone.
9. **Tests that depend on each other**, or on data left by earlier tests (fixed ids, a shared user).
10. **Testing only the happy path.** The bugs are in the 400, 404, 409, timeout and retry paths.
11. **Testing Spring instead of your code**, for example asserting that `@Autowired` works, or re-testing Spring Data's `save`.
12. **Ignoring a flaky test with `@Disabled` and forgetting it**, or adding automatic retries that hide a real race condition.
13. **Using `RANDOM_PORT` with a `@Transactional` test** and expecting the server's changes to roll back.

## 16. Every-corner checklist
> **In one line:** tick these before calling a feature tested.
>
> **Picture:** the pre-flight card again: short, boring, and it catches what memory misses.

- [ ] Every business rule has a unit test that fails when the rule is broken, including boundaries (0, 1, limit, limit + 1) and empty and null inputs.
- [ ] Every endpoint has slice tests for success, validation failure (400), not found (404), conflicts (409) and its security rules (401, 403, someone else's data).
- [ ] Repository queries are tested against the production database engine (Testcontainers), with `flush()` before assertions.
- [ ] At least one integration test per critical flow commits for real and checks the database afterwards.
- [ ] No test uses the real clock, `Thread.sleep`, unseeded randomness, the default locale or a fixed port.
- [ ] Each test creates its own data and leaves nothing behind (rollback or explicit clean-up).
- [ ] Test classes share contexts: one integration base class, no needless `@DirtiesContext`, few distinct `@MockitoBean` sets.
- [ ] Mocks only at boundaries; verification only for interactions that matter; strict stubs on.
- [ ] Async code is tested with polling (Awaitility) or a synchronous executor.
- [ ] HTTP clients are tested against a fake server for timeouts, 4xx and 5xx responses.
- [ ] Coverage is read for gaps, branch coverage included; core logic has been through mutation testing at least once.
- [ ] The suite runs in CI on every push, and unit tests run in seconds.

## 17. Interview questions with answers
> **In one line:** testing questions check that you can choose the right level of test, explain what Spring does when a test starts, and keep a suite fast and trustworthy.
>
> **Picture:** explaining a car's quality checks to an inspector: which check runs where, why, and what it would miss.

1. **Unit, slice and integration tests: what's the difference?** A unit test calls one class directly with fake collaborators and no Spring context; milliseconds each. A slice test starts one layer of Spring (`@WebMvcTest`, `@DataJpaTest`); seconds per context. An integration test (`@SpringBootTest`) starts the whole application, usually with real infrastructure; it proves the pieces fit. Use many unit tests, fewer slices, few integration tests.
2. **Mock vs stub vs spy vs fake?** A stub returns canned answers; a mock also records calls so you can verify interactions; a spy wraps a real object and records calls, running real methods unless stubbed; a fake is a working lightweight implementation (an in-memory repository).
3. **How does `when(mock.find(1)).thenReturn(x)` work?** The mock is a proxy. Calling `mock.find(1)` records that invocation as the "last call" and returns a default; `when(...)` takes that last call and `thenReturn` attaches the answer to it. That's also why `when(spy.method())` calls the real method, and why you use `doReturn(x).when(spy).method()` for spies.
4. **`@Mock` vs `@MockitoBean`?** `@Mock` (Mockito) creates a mock in a plain unit test with `MockitoExtension`. `@MockitoBean` (Spring Framework, replacing Boot's deprecated `@MockBean`) puts a mock *into the Spring context*, replacing or adding a bean. It's part of the context cache key, so different sets create different contexts.
5. **What does `@WebMvcTest` load?** The MVC infrastructure plus `@Controller`, `@ControllerAdvice`, `@JacksonComponent`, `Converter`, `GenericConverter`, `Filter`, `HandlerInterceptor`, `WebMvcConfigurer`, `WebMvcRegistrations` and `HandlerMethodArgumentResolver` beans, and security. Not `@Service`, `@Repository` or other components: supply those as `@MockitoBean`s. Name the controller (`@WebMvcTest(OrderController.class)`) to avoid loading all of them.
6. **What does `@DataJpaTest` do?** It configures JPA, entities and repositories (and an embedded database if one is on the classpath, unless `@AutoConfigureTestDatabase(replace = NONE)`), and makes each test transactional with rollback at the end. Use `TestEntityManager` to set up data and `flush()` before asserting.
7. **How does Spring speed up a suite with many `@SpringBootTest` classes?** The TestContext framework caches contexts in a static cache keyed by the configuration (classes, profiles, properties, context customizers including `@MockitoBean` and `@DynamicPropertySource`); classes with the same key reuse one context. The cache holds 32 by default (LRU). `@DirtiesContext` and differing configurations defeat it.
8. **Why might a test pass but the same code fail in production?** It ran in a rolled-back transaction and never flushed (constraints unchecked), lazy loading worked inside the test transaction, H2 accepted SQL that PostgreSQL rejects, mocks returned data the real dependency never would, or the test used a different configuration or profile.
9. **MockMvc vs `RANDOM_PORT`?** MockMvc calls the `DispatcherServlet` in the test thread without a server: fast, and a `@Transactional` test rolls back its changes. `RANDOM_PORT` starts a real server and sends HTTP from another thread: tests the full stack, but changes are committed, so clean up explicitly.
10. **What is Testcontainers and why use it?** A library that starts real services in Docker during tests. With Spring Boot's `@ServiceConnection`, the application connects to them automatically. Tests then exercise the same database engine, broker and cache as production, including migrations.
11. **How do you test code that uses the current time?** Inject a `java.time.Clock` and use `Instant.now(clock)` and `LocalDate.now(clock)`; tests pass `Clock.fixed(...)` or `Clock.offset(...)`. Never assert against the real "now".
12. **How do you test asynchronous code?** Poll for the expected outcome with a timeout (Awaitility), or replace the executor with a synchronous one in tests. Never `Thread.sleep` a guessed delay.
13. **What makes tests flaky, and how do you fix them?** Uncontrolled inputs: time, thread timing, randomness, test order, shared data, ports, locale and time zone, external services. Control each one (inject the clock, poll, seed, isolate data, random ports, explicit locale, fakes or containers). Don't hide flakiness with retries.
14. **Is 100% coverage a good goal?** No. Coverage shows what ran, not what was checked; tests without meaningful assertions reach 100%. Use coverage (especially branch coverage) to find untested code, and mutation testing to see whether tests notice deliberate bugs.
15. **What should a good unit test look like?** One behaviour, a name that states it, Arrange-Act-Assert visible, only the data it needs (builders with defaults), assertions on results with clear messages, mocks only at boundaries, fast and independent.
16. **How do you test a REST client that calls another service?** `@RestClientTest` with `MockRestServiceServer` (or WireMock) to check the requests you send and your handling of 4xx, 5xx, timeouts and malformed responses; contract tests to make sure both sides agree on the API.

## 18. Scenario-based questions
> **In one line:** testing problems from real teams, and the first thing to check.
>
> **Picture:** the CI pipeline's incident log: what failed, why, and what changed.

1. **The test suite takes 25 minutes and developers have stopped running it locally.** Count contexts (enable debug logging for `org.springframework.test.context.cache`). Typical causes: many `@SpringBootTest` classes with different `@MockitoBean` sets or properties, and `@DirtiesContext`. Move most tests to unit tests or slices, give integration tests one base class, share containers, and run unit tests separately from integration tests.
2. **A repository test passes, but in production the insert fails with a unique-constraint violation.** The test persisted an entity, asserted, and rolled back without flushing, so the `INSERT` never ran. Add `flush()` (or `saveAndFlush`), and run repository tests against the real database engine.
3. **A test passes on the developer's laptop and fails in CI around midnight.** It uses the real clock or the default time zone (the laptop is in IST, CI in UTC; dates differ near midnight). Inject a `Clock`, use explicit zones, and assert with fixed instants.
4. **`@WebMvcTest` fails with `NoSuchBeanDefinitionException: OrderService` after someone added a new controller.** Without `controllers=`, the slice loads every controller, and the new one needs a service that isn't mocked. Name the controller under test, or add the missing `@MockitoBean`.
5. **An integration test with `RANDOM_PORT` leaves orders in the database that break other tests.** The test's `@Transactional` doesn't cover the server thread, so the data was committed. Clean up in `@AfterEach` (or with `@Sql`), use unique data per test, or test through MockMvc if a real server isn't needed.
6. **A test that checks an email is sent after an order fails about once in twenty runs.** The email is sent asynchronously and the test sleeps 200 ms. Use Awaitility (`await().atMost(5, SECONDS).untilAsserted(...)`), or a synchronous executor in tests.
7. **A service test passes, but production throws `LazyInitializationException` in the controller.** The test is `@Transactional`, so the session stays open while the test reads lazy fields. Remove the test transaction for that test, and fetch what the response needs inside the service (join fetch or a DTO projection).
8. **Coverage is 92%, yet a pricing bug reached production.** The tests executed the pricing code but never asserted the boundary that broke. Add boundary tests (parameterized), run mutation testing on the pricing module, and review tests for assertions, not just coverage.
9. **After a refactoring that didn't change behaviour, 40 tests fail.** They mock internal collaborators and verify every call (`verifyNoMoreInteractions`), so they test the implementation rather than the behaviour. Rewrite them to assert outcomes, mock only boundaries, and use fakes where convenient.
10. **Tests pass with H2, but the native query with `ON CONFLICT DO UPDATE` fails in production on PostgreSQL** (or the reverse: it fails in H2 and someone rewrote it badly). Test against PostgreSQL with Testcontainers; keep H2 only where SQL compatibility doesn't matter.
11. **Every test class that uses Testcontainers starts its own PostgreSQL, and CI runs out of memory.** Containers are declared per class. Fix: one shared container in a base class or `@TestConfiguration` with `@ServiceConnection`, started once for the JVM. Prevent: count containers in CI logs.
12. **A test passes when run alone in the IDE but fails in the full Maven build.** Shared state (a static cache, a system property, data left by another test) or a different working directory/locale in the build. Run the suite in the same order as Maven to find the polluter, then isolate the state. Prevent: reset shared state in `@BeforeEach` and never depend on test order.

## 19. Practice tasks
> **In one line:** the practice set turns today's testing machinery into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** a mechanic's apprentice practising on the training rig before touching a customer's car.

The [Day 17 practice set](day-17-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on random inputs.

Extensions you can run with only the JDK:
1. Add `@ParameterizedTest` with a CSV source to section 4's runner: one result line per row, named after the arguments.
2. Give section 6's mini Mockito argument matchers (`any()`, `eq(x)`) and a `times`/`never`/`atLeast` verification mode, and report "wanted but not invoked" vs "too many invocations".
3. Extend section 7's simulation to print the cache contents after every class, then rerun the suite with cache sizes 1, 2 and 32 and compare the number of context startups.
4. Make section 10 use a savepoint per test inside one outer transaction (a nested-test pattern), and show why `RELEASE` vs `ROLLBACK TO` matters.
5. Add a fifth mutation operator to section 13 (negate the condition) and a property-based test that tries 1,000 random totals against a simple reference implementation.

## 20. Quick revision
> **In one line:** many fast unit tests, focused slices, few integration tests on real infrastructure; mocks at boundaries only; shared contexts; control time, waiting, randomness and data; flush before trusting a rolled-back test; measure with branches and mutants, not lines.
>
> **Picture:** the inspector's pocket card: bench checks, lift checks, one road test, and a reminder to check the brakes, not just the paint.

- **JUnit:** new instance per test; `@BeforeEach`/`@AfterEach` around each test (after runs even on failure); static state is shared; Boot 4 ships JUnit 6 with the Jupiter API.
- **AssertJ:** `assertThat(x)...`; `isEqualByComparingTo` for `BigDecimal`; `assertThatThrownBy`.
- **Mockito:** `mock`/`@Mock`, `when().thenReturn()`, `verify()`, `ArgumentCaptor`, strict stubs; `doReturn` for spies; mock boundaries only.
- **Spring:** `@MockitoBean` replaces `@MockBean`; context cache key includes mocks, profiles and properties (32 contexts, LRU); avoid `@DirtiesContext`.
- **Slices:** `@WebMvcTest(Controller.class)` + `MockMvcTester` + mocks; `@DataJpaTest` rolls back, so `flush()`; `@JsonTest`; `@RestClientTest`.
- **Integration:** `@SpringBootTest`, `RANDOM_PORT` + `RestTestClient` (commits for real), Testcontainers + `@ServiceConnection`, one base class.
- **Flaky:** inject `Clock`, poll with Awaitility, seed randomness, explicit locale and zone, unique data, random ports.
- **Quality:** coverage finds gaps; mutation testing measures whether tests notice bugs.

---

**Next:** [Day 17 practice problems](day-17-practice-problems.md), then [Day 18: Actuator, logging and metrics](day-18-actuator-logging.md): health checks, SLF4J and Logback, structured logs, Micrometer metrics and tracing.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 17's numbers matched the references (context cache of 32, LRU; `MockMvcTester` since 6.2; Mockito 5's inline mock maker; JUnit 6 with Boot 4); the audit adds testing corners and a run of the context cache that shows why one stray `@MockitoBean` slows a suite.
>
> **Picture:** a hotel with a few rooms already made up: guests who want the standard room walk straight in; a guest who asks for one different pillow needs a whole new room made up.

**More corners:**
- **Every distinct set of `@MockitoBean`/`@MockitoSpyBean` fields** (Spring Framework 6.2+, replacing Boot's deprecated `@MockBean`) is part of the context cache key, so two test classes that mock different beans can't share a context.
- **`@DirtiesContext`** removes the context from the cache after the class (or method), forcing the next user to start a new one; use it only when a test really corrupts shared state.
- **Cache size:** `spring.test.context.cache.maxSize` (default 32) set as a JVM or `spring.properties` property; log `org.springframework.test.context.cache` at DEBUG to see hit and miss statistics.
- **Rolled-back tests and `@Transactional`:** the test-managed transaction wraps the test method only; code that runs in another thread (`@Async`, a `CompletableFuture`, the server thread of `RANDOM_PORT` tests) doesn't see or join it, so its writes are not rolled back.
- **`@SpringBootTest(webEnvironment = RANDOM_PORT)`** starts a real server; requests from `TestRestTemplate`/`RestTestClient` run on server threads, which is why a test-level `@Transactional` doesn't roll their data back.
- **JUnit 5/6 runs test methods in a deterministic but intentionally non-obvious order** (`MethodOrderer.Default`); tests that pass only in source order depend on each other.
- **`@ParameterizedTest` with `@CsvSource`** trims unquoted values and treats an empty unquoted value as `null` (use `''` for an empty string).

**Internals, run on JDK 21:** a test-context cache with room for 3 contexts (the real default is 32, LRU), fed by six test classes in the order the build runs them.

```java
import java.util.*;                                                             // LinkedHashMap, List

public class ContextCache {                                                     // LRU cache of started application contexts
    public static void main(String[] args) {                                    // entry point
        int max = 3;                                                            // small cache to make eviction visible
        LinkedHashMap<String, Boolean> cache = new LinkedHashMap<>(16, 0.75f, true) { // access order = LRU
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> e) { return size() > max; } // evict least recently used
        };
        String[][] classes = {{"OrderApiTest", "app"}, {"PaymentApiTest", "app"}, {"OrderRepoTest", "jpa-slice"}, // same key shares a context
                              {"RefundTest", "app+mock(PaymentGateway)"}, {"ReportTest", "app+profile(report)"}, {"CustomerApiTest", "app"}}; // more classes
        int starts = 0;                                                         // contexts started (the slow part)
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Test class | Cache key | Hit? | Cache after (LRU first) |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        for (String[] c : classes) {                                            // run each class
            boolean hit = cache.containsKey(c[1]);                              // look before touching (containsKey doesn't reorder)
            if (hit) cache.get(c[1]); else { cache.put(c[1], true); starts++; } // get() refreshes recency; put() starts a context
            System.out.println("| " + c[0] + " | " + c[1] + " | " + (hit ? "hit" : "miss, start") + " | " + cache.keySet() + " |"); // one row
        }
        System.out.println("contexts started: " + starts + " for " + classes.length + " test classes"); // the cost
    }
}
```

```text
== DR1
| Test class | Cache key | Hit? | Cache after (LRU first) |
|---|---|---|---|
| OrderApiTest | app | miss, start | [app] |
| PaymentApiTest | app | hit | [app] |
| OrderRepoTest | jpa-slice | miss, start | [app, jpa-slice] |
| RefundTest | app+mock(PaymentGateway) | miss, start | [app, jpa-slice, app+mock(PaymentGateway)] |
| ReportTest | app+profile(report) | miss, start | [jpa-slice, app+mock(PaymentGateway), app+profile(report)] |
| CustomerApiTest | app | miss, start | [app+mock(PaymentGateway), app+profile(report), app] |
contexts started: 5 for 6 test classes
```

**Dry run 3: six test classes through a 3-slot context cache** (copied from the output above)

| Test class | Cache key | Hit? | Cache after (LRU first) |
|---|---|---|---|
| OrderApiTest | app | miss, start | [app] |
| PaymentApiTest | app | hit | [app] |
| OrderRepoTest | jpa-slice | miss, start | [app, jpa-slice] |
| RefundTest | app+mock(PaymentGateway) | miss, start | [app, jpa-slice, app+mock(PaymentGateway)] |
| ReportTest | app+profile(report) | miss, start | [jpa-slice, app+mock(PaymentGateway), app+profile(report)] |
| CustomerApiTest | app | miss, start | [app+mock(PaymentGateway), app+profile(report), app] |

Reading it: the first two classes share the plain `app` context. A test that mocks one bean and a test with an extra profile each need their own context, and with only three slots the shared `app` context gets evicted, so `CustomerApiTest` pays a full startup again. With 32 slots the eviction wouldn't happen here, but each new key still costs a startup (often seconds), so a suite with 40 slightly different configurations both starts 40 contexts and keeps evicting. Group mocks into a few shared base configurations.

**More scenarios:**
13. **A suite went from 3 to 11 minutes after a refactor, and the logs show "Spring Boot" banners 25 times.** Each test class mocks a slightly different set of beans, creating 25 cache keys. Move common `@MockitoBean`s into a shared base class or test configuration so classes share contexts.
14. **Data written by a `RANDOM_PORT` test leaks into the next test, though the class is `@Transactional`.** The request ran on a server thread outside the test's transaction. Clean up explicitly (truncate tables in `@AfterEach`) or use `MockMvc`, which runs in the test thread.
