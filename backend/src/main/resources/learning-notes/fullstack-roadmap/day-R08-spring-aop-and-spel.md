# Day R8: Spring AOP for Real, plus SpEL

**Track:** Fullstack roadmap, backend gaps (Month 3: Spring internals). Practice: [day-R08-practice.md](day-R08-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).

**What this day fixes (from [../roadmap-coverage.md](../roadmap-coverage.md), M6, 3 × Partly):**
- `@Aspect`, pointcut expressions, the five advice types, and an `@Around` logging annotation.
- Aspect ordering, and what proxies can't advise (self-invocation, final, static, private; JDK vs CGLIB).
- SpEL on its own, in `@Value`, in `@Cacheable` (key, condition, unless) and in `@PreAuthorize`/`@PostAuthorize`.

**How this was checked:** two real Spring Boot **3.5.16** apps (Spring Framework 6.2.19, AspectJ weaver 1.9.25.1, Spring Security 6.5.11 method security, jars from Maven Central), built with Maven 3.9.9 and run on JDK 21.0.13 in `/tmp/rb/r08` (removed afterwards). Each app was run twice with identical md5s (AOP demo `60af659dc1272418c5f07a1463136f7f`, SpEL demo `e63c144059891b3c48d5ae9cedad1d4d`). Anything not run says **from memory, not run on the box**.

**One-line summary of the day:** Spring AOP wraps your bean in a **proxy**. Calls that come in *through the proxy* pass through a chain of advice sorted by aspect `@Order` and advice type. Calls that never touch the proxy (`this.m()`, final, static and private methods) are silently not advised. SpEL is a small expression language Spring evaluates at runtime for `#{...}`, cache keys and security rules.

---

## Contents
1. Words you need first
2. The demo app (real)
3. The five advice types and their order (real output, success and exception)
4. A custom `@LogExecutionTime` annotation with `@Around` (real)
5. Pointcut expressions cheat sheet (real where marked)
6. Ordering several aspects: `@Order` (real)
7. JDK proxy vs CGLIB proxy (real class names)
8. What proxies can't advise (real: self-invocation, final, static, private)
9. Built-in explained: how a proxy runs the advice chain (simple equivalent code)
10. SpEL on its own (real)
11. SpEL in `@Value` (real, including a real startup failure)
12. SpEL in `@Cacheable` (real hit/miss counts and a proxy-field trap)
13. SpEL in `@PreAuthorize` / `@PostAuthorize` (real allow/deny)
14. Common mistakes and gotchas
15. Interview Q&A
16. Scenario questions
17. Revision summary

---

## 1. Words you need first

**One line:** AOP puts the code that is the same everywhere (logging, timing, security, transactions) in one place and lets Spring weave it around your methods.

| Word | Plain meaning |
|---|---|
| **Cross-cutting concern** | something many classes need, such as logging, security, transactions, metrics or retries |
| **Aspect** | a class holding that concern (`@Aspect`) |
| **Join point** | a point where advice can run. In Spring AOP it's always **a method execution on a Spring bean** |
| **Pointcut** | an expression choosing join points, e.g. `execution(* demo.BookingService.book(..))` |
| **Advice** | the code that runs at the chosen join points: `@Before`, `@After`, `@AfterReturning`, `@AfterThrowing`, `@Around` |
| **Advisor** | one pointcut + one advice (Spring's internal unit) |
| **Proxy** | an object Spring puts in front of your bean. Callers get the proxy, and the proxy runs the advice and then calls the real bean (the **target**) |
| **Weaving** | joining aspects with code. Spring AOP weaves at **runtime with proxies**. AspectJ can weave at compile time or class-load time (more powerful, more setup) |
| **SpEL** | Spring Expression Language: `#{...}` in annotations, plus a parser API |

**Analogy:** a company **receptionist** (the proxy) sits in front of a manager (the target bean). Every visitor from outside signs the register (logging), shows an ID (security) and gets timed (metrics), and only then meets the manager. If the manager talks to himself in his own office (self-invocation), the receptionist never knows.

`@Transactional`, `@Cacheable`, `@Async`, `@Retryable` and `@PreAuthorize` are **all** implemented with this same proxy mechanism. So everything on this page applies to them too.

---

## 2. The demo app (real)

```xml
<parent>spring-boot-starter-parent 3.5.16</parent>
<dependency>spring-boot-starter-aop</dependency>      <!-- spring-aop + aspectjweaver; auto-enables @EnableAspectJAutoProxy -->
<dependency>spring-boot-starter-cache</dependency>
<dependency>spring-security-config</dependency> + <dependency>spring-security-core</dependency>
```
(In Spring Boot 4 this starter was renamed `spring-boot-starter-aspectj`. That's from memory, not run on the box; we used 3.5.16.)

```java
@Service
public class BookingService {
  public String book(String vessel) { Log.add("book(" + vessel + ")"); if (vessel.isEmpty()) throw new IllegalArgumentException("no vessel"); return "B-" + vessel; }
  @LogExecutionTime("slowReport")
  public int report(int n) { ... }
  public String outer() { Log.add("outer"); return inner(); }     // self-invocation
  public String inner() { Log.add("inner"); return "x"; }
  public final String finalMethod() { ... }
  String packagePrivate() { ... }
}
```
`Log` is a simple list that every piece of code appends to. Each scenario prints it joined with `->`.

---

## 3. The five advice types and their order (real output, success and exception)

**One line:** `@Around` wraps everything, `@Before` runs before, `@AfterReturning` only on success, `@AfterThrowing` only on exception, and `@After` always (like `finally`).

```java
@Aspect @Component @Order(1)
public class TraceAspect {
  @Pointcut("execution(* demo.BookingService.book(..))") void booking() {}       // reusable named pointcut

  @Around("booking()") public Object around(ProceedingJoinPoint pjp) throws Throwable {
    Log.add("T.around-before");
    try { Object r = pjp.proceed(); Log.add("T.around-after(" + r + ")"); return r; }
    catch (Throwable t) { Log.add("T.around-caught(" + t.getMessage() + ")"); throw t; }
  }
  @Before("booking() && args(vessel)") public void before(JoinPoint jp, String vessel) { Log.add("T.before(" + vessel + ")"); }
  @After("booking()") public void after() { Log.add("T.after"); }
  @AfterReturning(pointcut = "booking()", returning = "r") public void ret(Object r) { Log.add("T.afterReturning(" + r + ")"); }
  @AfterThrowing(pointcut = "booking()", throwing = "e") public void thr(Exception e) { Log.add("T.afterThrowing(" + e.getClass().getSimpleName() + ")"); }
}
@Aspect @Component @Order(2)
public class SecurityAuditAspect {
  @Around("execution(* demo.BookingService.book(..))") public Object around(ProceedingJoinPoint pjp) throws Throwable {
    Log.add("S.around-before"); try { return pjp.proceed(); } finally { Log.add("S.around-after"); }
  }
}
```

**Real output:**
```text
1 success: T.around-before -> T.before(V7) -> S.around-before -> book(V7) -> S.around-after -> T.afterReturning(B-V7) -> T.after -> T.around-after(B-V7)
caller got: java.lang.IllegalArgumentException: no vessel
2 exception: T.around-before -> T.before() -> S.around-before -> book() -> S.around-after -> T.afterThrowing(IllegalArgumentException) -> T.after -> T.around-caught(no vessel)
```

**Dry run (think of nested boxes, outermost first):**
```text
T.around  ┐                                   ← @Order(1) aspect = outer box
  T.before│                                   ← inside one aspect: Around, Before, After, AfterReturning, AfterThrowing (outer → inner)
  T.after │ (finally)
    T.afterReturning / T.afterThrowing
      S.around ┐                              ← @Order(2) aspect = inner box
        book() │
```
- On the way **in**, the outer boxes run first: T.around → T.before → S.around → book.
- On the way **out**, the inner boxes finish first: S.around-after → T.afterReturning → T.after → T.around-after.
- The precedence inside one aspect has been the order above since Spring 5.2.7 (from memory of the release notes). The real output confirms that `afterReturning` runs **before** `after` inside the same aspect.
- `args(vessel)` **binds** the method argument to the advice parameter. `returning = "r"` and `throwing = "e"` bind the result and the exception.
- `@AfterThrowing` does **not** swallow the exception: the caller still got it. Only `@Around` can swallow it or change it, by not rethrowing.

| Advice | Runs | Can change the result? | Can stop the call? |
|---|---|---|---|
| `@Before` | before | no | only by throwing |
| `@AfterReturning` | after success | no (it can read it; to change it use `@Around`) | no |
| `@AfterThrowing` | after an exception | can't swallow it (it can throw a different one) | no |
| `@After` | always (finally) | no | no |
| `@Around` | wraps the call | **yes** | **yes** (don't call `proceed()`) |

---

## 4. A custom `@LogExecutionTime` annotation with `@Around` (real)

**One line:** create an annotation, then write a pointcut `@annotation(...)` that binds it, so the advice can read its attributes.

```java
@Target(ElementType.METHOD) @Retention(RetentionPolicy.RUNTIME)   // RUNTIME is required, or AOP can't see it
public @interface LogExecutionTime { String value() default ""; }

@Aspect @Component
public class TimingAspect {
  @Around("@annotation(let)")
  public Object time(ProceedingJoinPoint pjp, LogExecutionTime let) throws Throwable {
    long t0 = System.nanoTime();
    try { return pjp.proceed(); }
    finally { Log.add("TIMED " + pjp.getSignature().toShortString() + " label=" + let.value() + " args=" + Arrays.toString(pjp.getArgs()) + " ..."); }
  }
}
```
**Real output:**
```text
3 custom annotation: report -> TIMED BookingService.report(..) label=slowReport args=[1000] tookMicros>0=true
```
In production you'd log `(System.nanoTime() - t0) / 1_000_000` ms, or better, record a Micrometer `Timer`. Spring's own `@Timed`/`@Observed` do exactly this (from memory, not run on the box).

---

## 5. Pointcut expressions cheat sheet (real where marked)

**One line:** `execution(...)` matches method signatures. `within`, `@within`, `@annotation`, `args` and `bean` narrow it down. Combine them with `&&`, `||` and `!`.

```text
execution( modifiers?  return-type  declaring-type?.method-name(params)  throws? )
execution( public      *            com.sm.mack..*Service.find*(..)            )
```
| Piece | Meaning |
|---|---|
| `*` | any one thing (a type, a name, or part of a name: `find*`) |
| `..` in a package | this package and **all sub-packages** (`com.sm.mack..`) |
| `(..)` | any parameters; `()` none; `(*)` exactly one; `(String,..)` a String first, then anything |

| Pointcut | Matches |
|---|---|
| `execution(* demo.BookingService.book(..))` | that method (real, section 3) |
| `within(demo.BookingService)` | every method of that class |
| `@annotation(demo.LogExecutionTime)` | methods carrying the annotation (real, section 4) |
| `@within(org.springframework.stereotype.Service)` | all methods in classes annotated `@Service` |
| `args(String)` / `args(vessel)` | runtime argument types / bind the argument (real) |
| `bean(jdkPortRepository)` | a bean by **name** (Spring-only designator, real below) |
| `this(Type)` / `target(Type)` | the proxy / the target is an instance of Type |

**Real output of a combined pointcut** `within(demo.BookingService) && !execution(* book(..)) && !@annotation(demo.LogExecutionTime)` and `bean(jdkPortRepository)`:
```text
4 self-invocation: ANY outer -> outer -> inner
6 package-private method: ANY packagePrivate -> packagePrivate
7 bean() pointcut on interface-based bean: REPO find -> find(INMAA)
```
(Why there's no `ANY inner` is explained in section 8.)

**Tip:** put shared pointcuts in one class (`public class Pointcuts { @Pointcut("within(com.sm..service..*)") public void services() {} }`) and refer to them as `Pointcuts.services()`.

---

## 6. Ordering several aspects: `@Order` (real)

**One line:** a **lower** `@Order` value means **higher** precedence, which means the **outer** box. It runs first on the way in and last on the way out.

In the real output of section 3, `TraceAspect` has `@Order(1)` and `SecurityAuditAspect` has `@Order(2)`: T's around starts first and ends last.

- With **no** `@Order` (or the same value), the order between aspects is undefined. Don't rely on it.
- Typical production order:
  1. Security
  2. Retries (`@Retryable`), outside the transaction
  3. `@Transactional` (inside the retry, so each retry is a fresh transaction)
  4. Logging and metrics

  The `@Transactional` advisor's order defaults to `Ordered.LOWEST_PRECEDENCE` (innermost), and you can change it with `@EnableTransactionManagement(order = ...)` (from memory, not run on the box).
- Practice P1 is an order simulator, checked against **1,200 real Spring calls** with random orders and advice sets.

---

## 7. JDK proxy vs CGLIB proxy (real class names)

**One line:** a JDK dynamic proxy implements the bean's **interfaces**. A CGLIB proxy is a generated **subclass**. Spring Boot uses CGLIB by default, even for beans with interfaces.

**Real output (Spring Boot default):**
```text
BookingService bean class: demo.BookingService$$SpringCGLIB$$0 cglib=true
PortRepository bean class: demo.JdkPortRepository$$SpringCGLIB$$0 jdkProxy=false
```
**Real output with `--spring.aop.proxy-target-class=false`:**
```text
BookingService bean class: demo.BookingService$$SpringCGLIB$$0 cglib=true     ← no interface, so CGLIB anyway
PortRepository bean class: jdk.proxy2.$Proxy47 jdkProxy=true                  ← has an interface, so JDK proxy
```

| | JDK dynamic proxy | CGLIB (subclass) |
|---|---|---|
| Needs | an interface | a non-final class with a usable constructor |
| Proxy type | implements the interfaces only | extends the class |
| Inject as the concrete class | **fails** (it's only the interface type) | works |
| Final methods | not an issue (interface calls) | **cannot be intercepted** |
| Spring Boot default | used only if `spring.aop.proxy-target-class=false` | **default** (`true`) |

**Why Boot defaults to CGLIB:** so that `@Autowired JdkPortRepository repo` (the class type) doesn't explode with "bean is of type $Proxy47". That's the most common surprise with JDK proxies.

---

## 8. What proxies can't advise (real: self-invocation, final, static, private)

**One line:** only calls that **enter through the proxy** and hit a method the proxy can **override** are advised.

**Real output (CGLIB, the default):**
```text
4 self-invocation: ANY outer -> outer -> inner          ← outer() advised, inner() called via this: NOT advised
5 final method: finalMethod                             ← NOT advised (CGLIB can't override final)
6 package-private method: ANY packagePrivate -> packagePrivate   ← advised! (CGLIB overrides package-private methods too, caller in the same package)
```

**Practice P2 is built from a real table of 34 cases**, run with both proxy types. Here is a summary:

| Call | CGLIB | JDK proxy |
|---|---|---|
| public method, called from another bean | advised | advised if declared in the interface, otherwise the method isn't even callable on the proxy |
| `public final` method | **not** | **advised** if declared in the interface (the JDK proxy calls it through the interface) |
| protected / package-private | advised | not callable |
| static | not | not |
| private | not | not |
| `this.method()` from inside the bean | **not** (any kind) | **not** |
| through a self-injected proxy (`@Autowired @Lazy Api self; self.m()`) | advised | advised (interface methods) |

**Self-invocation, step by step:**
1. The caller calls `proxy.outer()`. The proxy runs the advice, then calls `target.outer()`.
2. Inside `outer()`, `inner()` means `this.inner()`. Here `this` is the **target**, not the proxy, so there is no advice.
3. This is exactly why `@Transactional` on a method called from the same class "does nothing".

**Fixes for self-invocation:**
1. Move the method to another bean (cleanest).
2. Inject yourself lazily: `@Autowired @Lazy MyService self;` then `self.inner()` (real: advised).
3. `AopContext.currentProxy()` with `@EnableAspectJAutoProxy(exposeProxy = true)` (from memory, not run on the box).
4. AspectJ compile-time or load-time weaving: no proxy at all (from memory).

**A hidden CGLIB danger with final methods (the NPE itself is from memory, not run on the box; the underlying effect, the proxy's own fields staying empty, is real in section 12):** a final method runs **on the proxy object itself**, and the proxy's own fields were never initialised by your constructor or injection. So a final method that reads an injected field can throw `NullPointerException` even though "the bean is configured". Section 12 shows the same effect with a field read.

---

## 9. Built-in explained: how a proxy runs the advice chain (simple equivalent code)

**One line:** the proxy holds a sorted list of interceptors, and `proceed()` simply moves to the next one. When the list runs out, it calls the real method by reflection.

```java
// a simplified ReflectiveMethodInvocation (Spring's real class has the same idea)
final class Invocation {
  final Object target; final Method method; final Object[] args;
  final List<MethodInterceptor> chain; int index = -1;          // sorted: by @Order, then Around, Before, After, AfterReturning, AfterThrowing

  Object proceed() throws Throwable {
    if (++index == chain.size()) return method.invoke(target, args);   // end of chain: the real method
    return chain.get(index).invoke(this);                              // each interceptor calls proceed() itself
  }
}
// how each advice type becomes an interceptor
MethodInterceptor before         = inv -> { adviceBefore();  return inv.proceed(); };
MethodInterceptor after          = inv -> { try { return inv.proceed(); } finally { adviceAfter(); } };
MethodInterceptor afterReturning = inv -> { Object r = inv.proceed(); adviceReturning(r); return r; };
MethodInterceptor afterThrowing  = inv -> { try { return inv.proceed(); } catch (Throwable t) { adviceThrowing(t); throw t; } };
MethodInterceptor around         = inv -> aroundAdvice(new ProceedingJoinPoint(inv));   // the user's code decides when to proceed()
```
- **Complexity:** each call costs O(number of matching advisors). Spring caches the matching chain **per method** after the first call, so pointcut matching isn't redone on every call (from memory of `AdvisedSupport.getInterceptorsAndDynamicInterceptionAdvice` caching).
- **Who creates the proxy:** a `BeanPostProcessor` (`AnnotationAwareAspectJAutoProxyCreator`) after the bean is initialised. It checks every advisor's pointcut against the bean's methods, and if any match, it returns a proxy instead of the bean.
- **JDK proxy internals:** `Proxy.newProxyInstance(loader, interfaces, handler)` generates a class `$ProxyNN` whose every method calls `handler.invoke(proxy, method, args)`. CGLIB generates a subclass whose overridden methods call an interceptor.

---

## 10. SpEL on its own (real)

**One line:** `new SpelExpressionParser().parseExpression("...").getValue(context)` evaluates an expression against variables (`#name`) and a root object.

**Real output:**
```text
  2 + 3 * 4  =>  14
  'chennai'.toUpperCase()  =>  CHENNAI
  10 > 3 and 'a' matches '[a-z]'  =>  true
  #fleet.size()  =>  3
  #fleet.?[teu > 15000].![name]  =>  [Maersk A, MSC B]           ← selection ?[...] then projection ![...]
  #fleet.^[teu > 15000].name  =>  Maersk A                       ← ^[...] first match ($[...] = last)
  #fleet.![teu]  =>  [18000, 23000, 12000]
  #fleet.![teu].stream().mapToInt(x -> x).sum()  =>  SpelParseException: ... EL1042E: Problem parsing right operand   ← no Java lambdas in SpEL
  #v.next?.name  =>  null                                         ← safe navigation ?.
  #v.next?.name ?: 'no next'  =>  no next                         ← Elvis ?:
  #v.teu > 1000 ? 'big' : 'small'  =>  small
  T(java.time.Duration).ofMinutes(90).toString()  =>  PT1H30M     ← T(...) = a type, for static methods
  {1,2,3}.size()  =>  3                                           ← inline list
  {'a':1,'b':2}['b']  =>  2                                       ← inline map + indexer
  new java.lang.StringBuilder('ab').reverse().toString()  =>  ba
  template: Vessel Maersk A carries 18000 TEU                     ← TemplateParserContext: text with #{...} parts
  root object: teu * 2 on MSC B => 46000                          ← plain names resolve against the root object
```

| Syntax | Meaning |
|---|---|
| `#var` | a variable set with `ctx.setVariable` (in annotations: method parameters `#code`, `#p0`, `#result`) |
| `name` | a property of the root object (getter or record accessor) |
| `@beanName` | a Spring bean (in a bean-aware context) |
| `T(Type)` | a class, for static calls and constants |
| `?.` `?:` | safe navigation, Elvis |
| `.?[cond]` `.![expr]` `.^[ ]` `.$[ ]` | select, project, first, last |
| `matches` | regex |

**Security: never evaluate user input with `StandardEvaluationContext`.** Real output with `SimpleEvaluationContext.forReadOnlyDataBinding()`:
```text
  T(java.lang.Runtime).getRuntime()  =>  SpelEvaluationException: EL1005E: Type cannot be found 'java.lang.Runtime'
  new java.io.File('/tmp').exists()  =>  SpelEvaluationException: EL1002E: Constructor call: No suitable constructor found ...
  1 + 1  =>  2
```
With a full `StandardEvaluationContext`, `T(java.lang.Runtime).getRuntime().exec(...)` would run any command. That's how several real "SpEL injection" CVEs happened (from memory, not run on the box).

---

## 11. SpEL in `@Value` (real, including a real startup failure)

**One line:** `${...}` is a **property placeholder** (resolved first, from `application.properties`, env vars and so on). `#{...}` is **SpEL** (evaluated after). They can be combined.

```java
@Value("${app.greeting}")                         String greeting;      // property
@Value("${app.missing:fallback}")                 String withDefault;   // default after ':'
@Value("#{'${app.ports}'.split(',')}")            List<String> ports;   // placeholder inside a SpEL string literal
@Value("#{T(java.lang.Math).max(3, 7) * 2}")      int math;
@Value("#{portCatalog.class.simpleName}")         String beanRef;       // bean by name
@Value("#{systemProperties['user.timezone'] ?: 'unset'}") String tz;
```
**Real output:**
```text
  greeting=Hello withDefault=fallback ports=[CHENNAI, SINGAPORE, ROTTERDAM] math=14 beanRef=PortCatalog$$SpringCGLIB$$0 tz=Etc/UTC
```
(`beanRef` shows that the `portCatalog` bean is a CGLIB proxy because of `@Cacheable`.)

**Real failure** (I wrote `@Value("#{${app.ports}.length}")` on purpose, without quotes around the placeholder):
```text
Error creating bean with name 'valueHolder': Unsatisfied dependency expressed through field 'broken': Expression parsing failed
Caused by: org.springframework.expression.spel.SpelParseException: Expression [CHENNAI,SINGAPORE,ROTTERDAM.length] @7: EL1041E: After parsing a valid expression, there is still more data in the expression: 'comma(,)'
```
**Dry run:** the placeholder is replaced first, as plain text, so SpEL sees `CHENNAI,SINGAPORE,ROTTERDAM.length`, which isn't a valid expression. The whole application **failed to start**. Always wrap the placeholder in quotes: `'${app.ports}'`.

For structured config, prefer `@ConfigurationProperties` (type-safe, validated, IDE metadata: Day R9) over long `@Value` SpEL chains.

---

## 12. SpEL in `@Cacheable` (real hit/miss counts and a proxy-field trap)

```java
@Cacheable(cacheNames = "ports", key = "#code.toUpperCase()", condition = "#code.length() == 5", unless = "#result == null")
public String lookup(String code) { dbCalls++; return code.startsWith("X") ? null : "Port " + code.toUpperCase(); }
@CacheEvict(cacheNames = "ports", key = "#p0.toUpperCase()")
public void evict(String code) {}
```
- `key`: the cache key. Here `inmaa` and `INMAA` share one entry.
- `condition`: evaluated **before** the call. If false, the cache isn't used at all.
- `unless`: evaluated **after** the call, so it can use `#result`. If true, the result isn't stored.
- `#p0` / `#a0` = the first parameter by position. Parameter names like `#code` need `-parameters` at compile time, which the Spring Boot parent POM sets.

**Real output:**
```text
  lookup(inmaa) = Port INMAA   getDbCalls()=1 (field on proxy=0)    ← miss → stored under key INMAA
  lookup(INMAA) = Port INMAA   getDbCalls()=1 (field on proxy=0)    ← hit (same key)
  lookup(inmaa) = Port INMAA   getDbCalls()=1 (field on proxy=0)    ← hit
  lookup(sgsin) = Port SGSIN   getDbCalls()=2 (field on proxy=0)    ← miss
  lookup(XXXXX) = null   getDbCalls()=3 (field on proxy=0)          ← unless #result == null → not stored
  lookup(XXXXX) = null   getDbCalls()=4 (field on proxy=0)          ← so it's called again
  lookup(nl) = Port NL   getDbCalls()=5 (field on proxy=0)          ← condition false (length 2) → cache bypassed
  lookup(nl) = Port NL   getDbCalls()=6 (field on proxy=0)
  after evict: lookup(INMAA) = Port INMAA   getDbCalls()=7 (field on proxy=0)   ← evicted → miss
```

**Disclosed: a real trap I hit while writing this.** My first version printed `pc.dbCalls` (reading the public field directly) and showed `dbCalls=0` on **every** line, which looked as if the method never ran. The bean reference `pc` is the **CGLIB proxy**, and a field read doesn't go through any method, so it reads the proxy object's own copy of the field, which is never touched. The real counter lives in the target. Calling the getter goes through the proxy to the target and shows the real count. Both are printed above. **Lesson: never access fields of a Spring bean from outside. Use methods.**

---

## 13. SpEL in `@PreAuthorize` / `@PostAuthorize` (real allow/deny)

```java
@EnableMethodSecurity                                          // Spring Security 6: enables @PreAuthorize/@PostAuthorize
@PreAuthorize("hasRole('ADMIN')")                                          public String deleteVoyage(long id)
@PreAuthorize("#owner == authentication.name or hasRole('ADMIN')")         public String viewInvoice(String owner)
@PostAuthorize("returnObject.startsWith(authentication.name)")             public String loadDoc(String name)
@PreAuthorize("@portRules.canEdit(#port, authentication)")                 public String editPort(String port)   // custom bean = ABAC rule
```
The test set the `SecurityContext` by hand (`UsernamePasswordAuthenticationToken.authenticated(user, "x", roles)`). There was no web layer.

**Real output:**
```text
  vicky USER deleteVoyage(7) -> DENIED (AuthorizationDeniedException)
  vicky USER viewInvoice(vicky) -> invoice of vicky
  vicky USER viewInvoice(ravi) -> DENIED (AuthorizationDeniedException)
  vicky USER loadDoc(vicky) -> vicky-doc
  vicky USER loadDoc(ravi) -> DENIED (AuthorizationDeniedException)    ← method RAN, then the result was checked
  vicky USER editPort(INMAA) -> edited INMAA
  vicky USER editPort(SGSIN) -> DENIED (AuthorizationDeniedException)
  boss ADMIN deleteVoyage(7) -> deleted 7
  boss ADMIN viewInvoice(ravi) -> invoice of ravi
```
- `hasRole('ADMIN')` checks for the authority `ROLE_ADMIN` (the prefix is added for you). `hasAuthority('ROLE_ADMIN')` is the explicit form.
- `@PostAuthorize` runs the method **first**, so never use it on methods with side effects (a delete would already have happened).
- `@portRules.canEdit(...)` moves complex rules into a testable bean. R13 compares RBAC with ABAC in detail.
- These annotations are **proxies too**, so self-invocation skips the security check. That's a real security hole if a public unsecured method calls a secured one in the same class.

---

## 14. Common mistakes and gotchas

1. **Self-invocation**: `this.m()` skips every proxy feature (`@Transactional`, `@Cacheable`, `@Async`, `@PreAuthorize`, custom aspects).
2. **Final methods/classes with CGLIB**: not advised, and a final method runs on the proxy with uninitialised fields.
3. **Reading bean fields from outside**: you read the proxy's copy (real: 0 vs 7).
4. Annotation without `@Retention(RUNTIME)`: the pointcut never matches.
5. Aspect class not a bean (forgot `@Component`): the aspect never runs. There's no error.
6. Pointcut too broad (`execution(* *(..))`): it proxies every bean, including Spring's own. Startup gets slow and strange errors appear. Restrict it with `within(com.sm..*)`.
7. `@Around` that forgets `return pjp.proceed()`: the method returns `null`, or the method isn't called at all.
8. `@Around` that catches and doesn't rethrow: errors are silently swallowed and transactions don't roll back.
9. Expecting order without `@Order`.
10. `@Value("#{${list}...}")` without quotes: startup fails (real).
11. SpEL on user input with `StandardEvaluationContext`: remote code execution.
12. `@PostAuthorize` on a method with side effects.
13. Injecting the concrete class when JDK proxies are on (`proxy-target-class=false`): the bean has the wrong type.

---

## 15. Interview Q&A

**Q1. What is AOP and what is it used for?** Separating cross-cutting concerns (logging, security, transactions, metrics, retries) from business code by weaving advice around join points.

**Q2. Spring AOP vs AspectJ?** Spring AOP uses runtime proxies, works only on Spring bean method executions, and is simple. AspectJ weaves bytecode (at compile or load time), can advise fields, constructors, private, static and self-calls, but needs a compiler or agent.

**Q3. Name the advice types and their order.** Around, Before, After (finally), AfterReturning, AfterThrowing. Inside one aspect, the precedence is in that order (outer → inner). Between aspects, a lower `@Order` is the outer one. On the way out the order is reversed (real output in section 3).

**Q4. JDK dynamic proxy vs CGLIB?** JDK proxies implement interfaces. CGLIB subclasses the class. Spring Boot defaults to CGLIB (`spring.aop.proxy-target-class=true`).

**Q5. Why doesn't `@Transactional` work when I call the method from the same class?** Self-invocation goes through `this`, not the proxy. Move the method to another bean or inject a self-proxy.

**Q6. Can Spring AOP advise private, static or final methods?** No, none of them (real table). One exception: a `final` method declared in an interface **is** advised through a JDK proxy, because the proxy calls it via the interface.

**Q7. How do you write a custom annotation-driven aspect?** Write an annotation with `RUNTIME` retention, then `@Around("@annotation(ann)")` with a parameter of the annotation type to read its attributes.

**Q8. What is a pointcut expression? Explain `execution(* com.x..*Service.find*(..))`.** Any return type, any class ending in `Service` in `com.x` or its sub-packages, methods starting with `find`, any parameters.

**Q9. What are `${}` and `#{}` in `@Value`?** `${}` is a property placeholder (resolved first). `#{}` is a SpEL expression (evaluated next). Combine them with quotes: `#{'${a}'.split(',')}`.

**Q10. `condition` vs `unless` in `@Cacheable`?** `condition` is checked before the call (if false, no caching at all). `unless` is checked after the call with `#result` (if true, the result isn't stored).

**Q11. How does `@PreAuthorize` work?** A method-security interceptor on the proxy evaluates the SpEL expression with `authentication`, the method arguments and beans, and throws `AuthorizationDeniedException` when it's false.

**Q12. What is SpEL injection and how do you prevent it?** Evaluating attacker-controlled text with a full context lets it call `T(Runtime)`. Never evaluate user input, or use `SimpleEvaluationContext` (real: types and constructors were blocked).

---

## 16. Scenario questions

**S1. "Audit logging should record who changed every voyage: service methods only, not repositories."** Use a custom `@Audited` annotation plus an `@Around("@annotation(a)")` aspect. Read the user from the `SecurityContext`, log after a successful `proceed()`, and give it `@Order` after security.

**S2. "We added `@Cacheable` but the DB is still hit every time."** Check: the call is a self-invocation; the bean is final; there's no `@EnableCaching`; the key differs per call (e.g. an object without `equals`/`hashCode`); `condition` is false; `unless` is true; the cache manager isn't configured.

**S3. "After adding an aspect, a final method throws NPE on an injected field."** CGLIB can't override the final method, so it runs on the proxy instance whose fields are null. Remove `final`, or keep that method off the proxied class.

**S4. "Transaction doesn't roll back when the logging aspect is on."** The aspect's `@Around` catches the exception and returns normally, so the transaction interceptor sees success. Rethrow it. Also check the order: if logging is inside the transaction, the transaction only sees what logging lets through.

**S5. "Retry + transaction: the retry doesn't help."** The retry is inside the transaction (same failed transaction). Put the retry outside: a lower `@Order` for the retry, or call a separate transactional bean from the retrying method.

**S6. "A user can see other users' invoices through a new endpoint."** The new endpoint calls the secured method through `this.`. Move the check, or call it through the bean.

---

## 17. Revision summary

- A proxy sits in front of the bean. Only calls through the proxy are advised.
- Advice order (real): T.around → T.before → S.around → method → S.around-after → T.afterReturning → T.after → T.around-after. Lower `@Order` = outer box. Inside an aspect: Around, Before, After, AfterReturning, AfterThrowing.
- `@AfterThrowing` can't swallow an exception, while `@Around` can (be careful).
- Custom annotation: `RUNTIME` retention plus `@Around("@annotation(x)")`.
- Designators: `execution`, `within`, `@annotation`, `@within`, `args`, `bean`, `this`, `target`. `..` means sub-packages or any parameters.
- Boot defaults to CGLIB (`$$SpringCGLIB$$0`). `proxy-target-class=false` gives JDK proxies (`$Proxy47`) for beans with interfaces.
- Not advised: `this.m()`, final (CGLIB), static, private. Package-private and protected **are** advised by CGLIB.
- Proxy field reads see the proxy's copy (real 0 vs 7).
- SpEL: `#var`, `T()`, `@bean`, `?.`, `?:`, `.?[ ]`, `.![ ]`, no lambdas. `SimpleEvaluationContext` for untrusted input.
- `@Value`: `${}` first, then `#{}`. Quote placeholders inside SpEL.
- `@Cacheable`: `key`, `condition` (before), `unless` (after, `#result`).
- `@PreAuthorize`/`@PostAuthorize`: `hasRole`, `authentication.name`, `#param`, `@bean.method(...)`. Post runs the method first.
