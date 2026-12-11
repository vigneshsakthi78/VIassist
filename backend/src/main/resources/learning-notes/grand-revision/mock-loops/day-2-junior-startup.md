# Mock loop Day 2: junior engineer, startup style

**Level:** fresher to 1 to 2 years. **Company style:** a fast-growing product startup: practical problems, "how would this break in production?", and interviewers who care that you can ship. **Format:** six rounds of 45 to 60 minutes. Back to the [mock loops index](INDEX.md).

Cover the "You" lines, answer out loud, compare, and score with each rubric. Names are placeholders.

## Before the loop
> **In one line:** what changes from Day 1: every round has a "what breaks?" follow-up.
>
> **Picture:** a test drive: the car must start, and also brake when a child runs out.

| Round | Focus today | Warm-up |
|---|---|---|
| DSA | sliding window, sorting with intervals | [Sliding window](../../java-dsa/day-15-sliding-window.md), [intervals](../../java-dsa/day-39-intervals-sweep-line.md) |
| LLD | state machines | [Vending machine](../../low-level-design/day-12-vending-machine.md) |
| System design | rate limiting | [Rate limiting](../../system-design/day-07-rate-limiting.md) |
| Spring and backend | validation and error responses | [Validation and errors](../../backend/day-13-validation-and-errors.md) |
| SQL | HAVING and anti-joins | [Joins and subqueries](../../backend/day-02-joins-and-subqueries.md) |
| Behavioral | learning fast, mistakes | [STAR bank](../../interview-kit/03-star-behavioral-bank.md) |

## Round 1: DSA (60 minutes)
> **In one line:** longest substring without repeats (sliding window), then merging intervals.
>
> **Picture:** a caterpillar crawling along a string: the head moves forward, the tail catches up.

**Interviewer:** Find the length of the longest substring without repeating characters. `"abcabcbb"` gives 3 (`"abc"`).

**You:** Questions: can the string be empty, and is it ASCII or any Unicode? I will assume any `char` and allow empty, which gives 0.

**You:** Brute force checks every substring, O(n³) or O(n²) with a set. Better: a sliding window [left, right]. I move right one step at a time; if the new character already appears inside the window, I jump left to just after its last position. A map from character to last index makes each step O(1), so O(n) total.

**Interviewer:** Why "jump left to max(left, last + 1)" and not just "last + 1"?

**You:** Because the last occurrence may be to the left of the window already, for example in `"abba"`: at the second `a`, its last index is 0 but left is already 2. Moving left back to 1 would re-include the second `b`.

```java
import java.util.HashMap; // char -> last index
import java.util.Map; // map interface

public class LongestUnique { // round 1: sliding window
    static int longest(String s) { // O(n) time, O(alphabet) space
        Map<Character, Integer> last = new HashMap<>(); // last position of each character
        int best = 0, left = 0; // best length so far, window start
        for (int right = 0; right < s.length(); right++) { // grow the window to the right
            char c = s.charAt(right); // the new character
            Integer prev = last.get(c); // where we saw it last
            if (prev != null) left = Math.max(left, prev + 1); // never move left backwards ("abba")
            last.put(c, right); // update its last position
            best = Math.max(best, right - left + 1); // window length
        }
        return best; // answer
    }
    public static void main(String[] args) { // tests
        for (String t : new String[]{"abcabcbb", "bbbbb", "pwwkew", "", "abba", "dvdf"}) System.out.println(t + " -> " + longest(t)); // 3 1 3 0 2 3
    }
}
```

Output:

```text
abcabcbb -> 3
bbbbb -> 1
pwwkew -> 3
 -> 0
abba -> 2
dvdf -> 3
```

**Interviewer:** Follow-up: merge overlapping intervals, like meeting times `[[1,3],[2,6],[8,10]]` into `[[1,6],[8,10]]`.

**You:** Sort by start, O(n log n). Then walk once: if the next interval starts at or before the end of the last merged one, extend the end with max; otherwise start a new merged interval. Do `[1,4]` and `[4,5]` touch? I will treat them as overlapping, but I would confirm that with you.

```java
import java.util.ArrayList; // result list
import java.util.Arrays; // sorting and printing
import java.util.List; // list interface

public class MergeIntervals { // follow-up: merge intervals
    static int[][] merge(int[][] in) { // O(n log n) for the sort
        int[][] a = in.clone(); // do not reorder the caller's array
        Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); // by start time (compare avoids overflow)
        List<int[]> out = new ArrayList<>(); // merged intervals
        for (int[] cur : a) { // one pass
            if (!out.isEmpty() && cur[0] <= out.get(out.size() - 1)[1]) out.get(out.size() - 1)[1] = Math.max(out.get(out.size() - 1)[1], cur[1]); // overlap: extend
            else out.add(new int[]{cur[0], cur[1]}); // gap: new interval (copy, do not alias input)
        }
        return out.toArray(new int[0][]); // back to an array
    }
    public static void main(String[] args) { // tests
        System.out.println(Arrays.deepToString(merge(new int[][]{{1, 3}, {2, 6}, {8, 10}}))); // [[1, 6], [8, 10]]
        System.out.println(Arrays.deepToString(merge(new int[][]{{1, 4}, {4, 5}}))); // touching: [[1, 5]]
        System.out.println(Arrays.deepToString(merge(new int[][]{{5, 7}, {1, 10}, {2, 3}}))); // contained: [[1, 10]]
    }
}
```

Output:

```text
[[1, 6], [8, 10]]
[[1, 5]]
[[1, 10]]
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Pattern recognition | brute force only | finds sliding window with a hint | names the window and the "jump left" idea unprompted |
| Edge cases | misses empty and "abba" | handles empty | explains why max(left, ...) is needed |
| Code | off-by-one errors | correct after a test | correct first time |
| Complexity | unknown | states O(n) | states time and space for both problems |
| Follow-up | stuck | solves with hints | sorts, merges, asks about touching intervals |

## Round 2: LLD (60 minutes)
> **In one line:** a vending machine as a state machine, with greedy change and a payment extension.
>
> **Picture:** a turnstile: coin in unlocks it, a push locks it again; anything else is ignored.

**Interviewer:** Design a vending machine: insert coins, pick a product, get the product and change. It should refuse to sell if the product is out of stock or the money is not enough.

**You:** The behaviour depends on where we are in the flow, so I will model it as a state machine with states IDLE, HAS_MONEY and DISPENSING, and the events insertCoin, select and cancel. Each state allows some events and rejects others with a clear error. Inventory is a map from slot to product and count.

**Interviewer:** How do you compute change?

**You:** Greedy with Indian coin values 10, 5, 2, 1 is optimal because the denominations are canonical. If the machine has limited coins I would need a small dynamic programming step, but I will assume unlimited coins first and say so.

```java
import java.util.ArrayList; // change coins
import java.util.LinkedHashMap; // stock in insertion order
import java.util.List; // list interface
import java.util.Map; // map interface

public class VendingDemo { // round 2: state machine
    enum State { IDLE, HAS_MONEY } // DISPENSING is instant in this demo, so it is not a separate state
    record Product(String name, int price) {} // price in rupees
    static class Machine { // the vending machine
        State state = State.IDLE; int balance = 0; // current state and inserted money
        final Map<String, Product> slots = new LinkedHashMap<>(); // slot -> product
        final Map<String, Integer> stock = new LinkedHashMap<>(); // slot -> count
        void load(String slot, Product p, int n) { slots.put(slot, p); stock.put(slot, n); } // refill
        void insert(int coin) { // event: a coin
            if (coin != 1 && coin != 2 && coin != 5 && coin != 10) throw new IllegalArgumentException("unknown coin " + coin); // reject fake coins
            balance += coin; state = State.HAS_MONEY; // any state -> HAS_MONEY
        }
        String select(String slot) { // event: choose a product
            if (state != State.HAS_MONEY) throw new IllegalStateException("insert money first"); // wrong state
            Product p = slots.get(slot); // look up the product
            if (p == null || stock.get(slot) == 0) return "sold out, balance " + balance; // stay in HAS_MONEY
            if (balance < p.price()) return "need " + (p.price() - balance) + " more"; // stay in HAS_MONEY
            stock.merge(slot, -1, Integer::sum); // dispense one unit
            List<Integer> change = change(balance - p.price()); // greedy change
            balance = 0; state = State.IDLE; // back to idle
            return "dispense " + p.name() + ", change " + change; // result
        }
        List<Integer> cancel() { List<Integer> c = change(balance); balance = 0; state = State.IDLE; return c; } // refund everything
        static List<Integer> change(int amount) { // greedy is optimal for 10, 5, 2, 1
            List<Integer> out = new ArrayList<>(); // coins to return
            for (int coin : new int[]{10, 5, 2, 1}) while (amount >= coin) { out.add(coin); amount -= coin; } // biggest coin first
            return out; // the coins
        }
    }
    public static void main(String[] args) { // scenario
        Machine m = new Machine(); // a new machine
        m.load("A1", new Product("Chips", 20), 1); m.load("A2", new Product("Juice", 35), 5); // two products
        try { m.select("A1"); } catch (IllegalStateException e) { System.out.println(e.getMessage()); } // no money yet
        m.insert(10); System.out.println(m.select("A1")); // need 10 more
        m.insert(10); m.insert(5); m.insert(2); System.out.println(m.select("A1")); // chips plus 7 change
        m.insert(10); m.insert(10); System.out.println(m.select("A1")); // sold out
        System.out.println("refund " + m.cancel() + ", state " + m.state); // [10, 10], IDLE
    }
}
```

Output:

```text
insert money first
need 10 more
dispense Chips, change [5, 2]
sold out, balance 20
refund [10, 10], state IDLE
```

**Interviewer:** The machine now accepts cards too. What changes?

**You:** Payment becomes an interface, `PaymentMethod` with `authorize(amount)`, implemented by `CashPayment` and `CardPayment`. The state machine stays the same; only the HAS_MONEY state is entered when a payment is authorised instead of when a coin arrives. If states grow, I would move each state into its own class (the state pattern) so each class handles its own events.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Modelling | if-else soup | some states | explicit states and events, illegal events rejected |
| Change algorithm | wrong | greedy without justification | greedy with a note on canonical coins and limited coins |
| Edge cases | none | sold out or short money | sold out, short money, cancel, fake coin |
| Extensibility | rewrite needed | adds a flag | payment interface or the state pattern |
| Code | does not run | runs with fixes | runs, small methods, clear names |

## Round 3: System design (60 minutes)
> **In one line:** a token-bucket rate limiter shared across servers, with failure handling.
>
> **Picture:** a ticket dispenser that adds one ticket every few seconds; no ticket, no entry.

**Interviewer:** Our public API is getting abused. Design a rate limiter: each API key gets 100 requests per minute.

**You:** Questions first: is it per key only, or also per IP? Should a burst be allowed, say 100 requests in one second? How many servers sit behind the load balancer?

**Interviewer:** Per key, short bursts are fine, and we have 10 API servers.

**You:** Then I suggest a token bucket per key: capacity 100, refilled at 100 per 60 seconds. A request takes one token or is rejected with HTTP 429 and a `Retry-After` header. Because there are 10 servers, the bucket state must be shared, so I keep it in Redis and update it atomically with a small Lua script, or the counters would be wrong when two servers handle the same key at the same moment.

**Interviewer:** Show me the token bucket logic.

```python
class TokenBucket:
    def __init__(self, capacity, refill_per_sec):
        self.capacity, self.rate = capacity, refill_per_sec
        self.tokens, self.last = capacity, 0.0
    def allow(self, now):
        self.tokens = min(self.capacity, self.tokens + (now - self.last) * self.rate)
        self.last = now
        if self.tokens >= 1:
            self.tokens -= 1
            return True
        return False
b = TokenBucket(capacity=5, refill_per_sec=5 / 60)
burst = [b.allow(0.0) for _ in range(7)]
print("burst of 7 at t=0:", burst)
print("t=12s:", b.allow(12.0), "t=13s:", b.allow(13.0))
print("t=60s tokens before the call:", round(min(5, b.tokens + (60 - b.last) * b.rate), 2))
```

Output:

```text
burst of 7 at t=0: [True, True, True, True, True, False, False]
t=12s: True t=13s: False
t=60s tokens before the call: 4.0
```

**Interviewer:** What if Redis is down?

**You:** That is a product decision: fail open (allow the request, risk abuse) or fail closed (reject, risk an outage for good users). For a public API I would usually fail open with a local in-memory limiter per server as a fallback, set to 100 divided by 10 servers, and alert on it.

**Interviewer:** Where does the limiter run?

**You:** At the API gateway if we have one, so the services never see the abusive traffic; otherwise as a filter at the start of each request. Responses also carry `X-RateLimit-Remaining` so well-behaved clients can slow down.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Requirements | none asked | asks about limits | asks about keys, bursts and the number of servers |
| Algorithm | fixed counter only | names token bucket | explains token bucket versus fixed and sliding windows |
| Distributed state | per-server memory only | mentions Redis | atomic update in Redis and why races happen |
| Failure handling | not considered | mentions it | fail open or closed as a deliberate choice with fallback |
| API behaviour | no status code | 429 | 429, Retry-After and remaining-quota headers |

## Round 4: Spring and backend deep dive (60 minutes)
> **In one line:** Bean Validation, a global error handler with ProblemDetail, and duplicate checks.
>
> **Picture:** a bouncer with a checklist at the door, who tells you every problem at once.

**Interviewer:** A client sends `POST /signup` with a JSON body. How do you validate it in Spring Boot, and what does the client get back when it is invalid?

**You:** Annotate a request record with Bean Validation constraints and put `@Valid` on the controller parameter. Spring throws `MethodArgumentNotValidException`; a `@RestControllerAdvice` turns it into a 400 response with a `ProblemDetail` body (RFC 9457) that lists each field error, so clients get one consistent error shape.

```java
// not run: needs Spring Boot (spring-boot-starter-web and spring-boot-starter-validation)
record SignupRequest( // the request body
    @NotBlank @Email String email, // required and well-formed
    @NotBlank @Size(min = 12, max = 128) String password, // length rules
    @Min(18) int age) {} // business rule
@RestController // HTTP layer
class SignupController { // one endpoint
    @PostMapping("/signup") // POST /signup
    ResponseEntity<Void> signup(@Valid @RequestBody SignupRequest req) { // @Valid triggers validation before the method runs
        return ResponseEntity.created(URI.create("/users/123")).build(); // 201 with Location (placeholder id)
    }
}
@RestControllerAdvice // applies to every controller
class ApiErrors { // one place for error responses
    @ExceptionHandler(MethodArgumentNotValidException.class) // invalid body
    ProblemDetail invalid(MethodArgumentNotValidException ex) { // build an RFC 9457 body
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "request has invalid fields"); // 400
        pd.setProperty("errors", ex.getFieldErrors().stream().map(f -> Map.of("field", f.getField(), "message", f.getDefaultMessage())).toList()); // field list
        return pd; // serialised as application/problem+json
    }
}
```

**Interviewer:** Can you show the same idea without Spring, so I can see the logic?

**You:** Sure: validation is a list of rules, each producing a field error; the error body collects them.

```java
import java.util.ArrayList; // error list
import java.util.List; // list interface

public class ValidateDemo { // the logic behind @Valid plus @RestControllerAdvice
    record SignupRequest(String email, String password, int age) {} // the body
    record FieldError(String field, String message) {} // one problem
    static List<FieldError> validate(SignupRequest r) { // run every rule, collect all errors
        List<FieldError> errs = new ArrayList<>(); // not just the first one
        if (r.email() == null || !r.email().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) errs.add(new FieldError("email", "must be a well-formed email address")); // @Email (simplified)
        if (r.password() == null || r.password().length() < 12) errs.add(new FieldError("password", "size must be between 12 and 128")); // @Size
        if (r.age() < 18) errs.add(new FieldError("age", "must be greater than or equal to 18")); // @Min
        return errs; // empty means valid
    }
    public static void main(String[] args) { // two requests
        System.out.println(validate(new SignupRequest("asha@example.com", "correct-horse-battery", 25))); // []
        List<FieldError> e = validate(new SignupRequest("not-an-email", "short", 16)); // three problems
        System.out.println("status 400, " + e.size() + " errors"); // what the client sees
        e.forEach(f -> System.out.println("  " + f.field() + ": " + f.message())); // the field list
    }
}
```

Output:

```text
[]
status 400, 3 errors
  email: must be a well-formed email address
  password: size must be between 12 and 128
  age: must be greater than or equal to 18
```

**Interviewer:** Where should "email already registered" be checked?

**You:** In the service, against the database, because annotations cannot see the database. The database also needs a unique index on email, because two requests can pass the check at the same time; the service maps the duplicate-key error to 409 Conflict.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Validation | manual ifs in the controller | Bean Validation annotations | annotations plus service-level checks, with reasons |
| Error format | stack trace or plain text | a JSON error | ProblemDetail with a field list, consistent everywhere |
| Status codes | always 500 | 400 | 400, 409 and 201 used correctly |
| Race awareness | none | mentions duplicates | unique index plus 409 mapping |
| Explanation | magic | knows what @Valid does | can show the logic without the framework |

## Round 5: SQL (45 minutes)
> **In one line:** HAVING, NULL groups and an anti-join with a condition.
>
> **Picture:** sorting receipts into envelopes, then throwing away thin envelopes.

**Interviewer:** Using the shop database: which customers have placed at least two orders that were not cancelled? Show the count.

**You:** Filter cancelled orders in WHERE (before grouping), group by customer, and keep groups with HAVING COUNT(*) >= 2 (after grouping). Guest orders have no customer, so the inner join drops them, which is what we want here.

```sql
-- db: shop
SELECT c.name, COUNT(*) AS orders -- one row per customer
FROM orders o -- every order
JOIN customers c ON c.id = o.customer_id -- guests drop out (no customer)
WHERE o.status <> 'cancelled' -- row filter, before grouping
GROUP BY c.id, c.name -- one group per customer
HAVING COUNT(*) >= 2 -- group filter, after grouping
ORDER BY orders DESC, c.name; -- most orders first
```

Output:

```text
name  orders
----  ------
Asha  3
Ravi  2
```

**Interviewer:** Revenue per category from non-cancelled orders, including products without a category.

**You:** Join items to products and orders, group by category, and show NULL as "(none)". GROUP BY puts all NULL categories into one group.

```sql
-- db: shop
SELECT COALESCE(p.category, '(none)') AS category, -- label the NULL group
       SUM(oi.qty * oi.unit_price_cents) / 100.0 AS revenue_rupees -- charged price, not list price
FROM order_items oi -- every sold line
JOIN products p ON p.id = oi.product_id -- for the category
JOIN orders o ON o.id = oi.order_id -- for the status
WHERE o.status <> 'cancelled' -- only real sales
GROUP BY p.category -- NULLs form one group
ORDER BY revenue_rupees DESC; -- biggest first
```

Output:

```text
category     revenue_rupees
-----------  --------------
Electronics  159444.0
Furniture    29000.0
Stationery   2185.0
(none)       1999.0
```

**Interviewer:** Which products have never been sold in a non-cancelled order?

**You:** An anti-join with the status condition inside the subquery. Here only the Mug appears: the Desk was in cancelled order 4 but was also sold in paid order 5. Keeping the condition inside the subquery is what makes a product whose only sale was cancelled show up as unsold; putting it in the outer WHERE would be wrong.

```sql
-- db: shop
SELECT p.name -- unsold products
FROM products p -- all products
WHERE NOT EXISTS ( -- no real sale exists
  SELECT 1 FROM order_items oi JOIN orders o ON o.id = oi.order_id -- items with their order
  WHERE oi.product_id = p.id AND o.status <> 'cancelled') -- for this product, not cancelled
ORDER BY p.name; -- alphabetical
```

Output:

```text
name
----
Mug
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| WHERE versus HAVING | confused | correct with a hint | explains row filter versus group filter |
| NULL groups | loses NULL categories | shows them | COALESCE label and explains NULL grouping |
| Business correctness | counts cancelled orders | excludes them in one query | consistently excludes them, uses charged prices |
| Anti-joins | NOT IN with NULL risk | LEFT JOIN IS NULL | NOT EXISTS with the condition in the right place |
| Speed | very slow | steady | fast and talks while typing |

## Round 6: Behavioral (30 minutes)
> **In one line:** learning fast, owning a mistake and handling unclear requirements.
>
> **Picture:** a new kitchen: you learn where everything is by cooking one simple dish first.

**Interviewer:** We use a stack you may not know. Tell me about a time you had to learn something new quickly.

**You:** **Situation:** in my internship at [Company A], our team moved a reporting job from cron scripts to a message queue, and I had never used one. **Task:** I had one week to build the consumer. **Action:** I read the official getting-started guide, built a tiny producer and consumer on my laptop on day one, wrote down three questions about retries and asked my mentor in a 15-minute call, then wrote the real consumer with tests for duplicate messages. **Result:** it shipped in six days and has processed [N] messages since; I also wrote a one-page guide that the next intern used.

**Interviewer:** Tell me about a mistake you made.

**You:** **Situation:** I ran a data clean-up script against the staging database, but my config pointed to production. **Task:** limit the damage. **Action:** it was a soft-delete flag, so nothing was lost; I told my lead within five minutes, we restored the flags from the audit table, and I added a confirmation prompt that prints the database host before any destructive script. **Result:** fixed in 30 minutes; the prompt became a team standard. I learned to tell people early and to make the safe path the default.

**Interviewer:** How do you handle unclear requirements?

**You:** I write down my understanding as a short list of assumptions and examples, and send it to the person who asked before I start, for example "a user with no orders sees an empty list, not an error, right?". It takes ten minutes and saves days.

**Interviewer:** Questions for me?

**You:** "What is the biggest technical problem the team is facing this quarter?" and "How do you decide what to build next?"

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Learning ability | vague | learned it eventually | a concrete plan: docs, a tiny prototype, targeted questions |
| Owning mistakes | no real mistake or blames others | admits it | told people fast, fixed it, prevented a repeat |
| Handling ambiguity | waits to be told | asks questions | writes assumptions and examples and confirms them |
| Impact | no outcome | outcome without numbers | outcome with numbers and a lasting improvement |
| Curiosity | no questions | generic questions | questions about the team's real problems |

## Scorecard and hiring decision
> **In one line:** add the six round averages; the bar depends on the level of this loop.
>
> **Picture:** a judge's score sheet with a pass line drawn on it.

| Round | Average signal score (1 to 5) | Your score |
|---|---|---|
| 1. DSA | | ____ |
| 2. LLD | | ____ |
| 3. System design | | ____ |
| 4. Spring and backend | | ____ |
| 5. SQL | | ____ |
| 6. Behavioral | | ____ |
| **Total (out of 30)** | | ____ |

**Bar for a junior engineer:** 19 out of 30 or more with no round below 2; startups weigh the "what breaks?" follow-ups heavily.

A single round averaging below 2 is usually a "no hire" whatever the total, because loops look for a red flag as much as for strengths. Write down the lowest signal of the day and practise it before the next mock.

