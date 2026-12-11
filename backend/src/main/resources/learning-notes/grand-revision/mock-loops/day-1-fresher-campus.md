# Mock loop Day 1: fresher, campus-drive style

**Level:** fresher (0 to 1 year). **Company style:** a large IT services or product company hiring from campus: friendly interviewers, fundamentals first, one easy coding problem with a follow-up, and a lot of "explain what you wrote". **Format:** six rounds, about 45 minutes each, as one long day. Back to the [mock loops index](INDEX.md).

How to use this page: cover the "You" lines, read the interviewer's line, answer out loud, then compare. Score yourself with each round's rubric and fill in the scorecard at the end. Company names are placeholders.

## Before the loop
> **In one line:** what a fresher loop checks and how to warm up.
>
> **Picture:** a sports day: the events are simple, the judges watch your form.

| Round | What they really test at this level | Warm-up (10 minutes) |
|---|---|---|
| DSA | can you turn a clear problem into correct code and test it | [Java DSA stack day](../../java-dsa/day-17-stacks-and-queues.md) and hash map cards |
| LLD | can you find classes and responsibilities | [LLD Day 1](../../low-level-design/day-01-approach-an-lld-round.md) checklist |
| System design | do you know what a client, server, database and cache are | [System design Day 1](../../system-design/day-01-interview-approach-and-estimation.md) |
| Spring and backend | layers, dependency injection, HTTP basics | [Backend Day 9](../../backend/day-09-spring-boot-ioc-di.md) |
| SQL | SELECT, WHERE, JOIN, GROUP BY | [Backend Day 1](../../backend/day-01-sql-basics.md) |
| Behavioral | a clear introduction and one project story | [Introduce yourself](../../interview-kit/01-introduce-yourself.md) |

## Round 1: DSA (45 minutes)
> **In one line:** balanced brackets with a stack, then two-sum with a hash map.
>
> **Picture:** a pile of plates: the last plate you put on is the first you take off.

**Interviewer:** Hi! Let's start with a classic. Given a string with only the characters `()[]{}`, tell me whether the brackets are balanced. For example `"([]{})"` is valid and `"(]"` is not.

**You:** Let me confirm the rules: every opening bracket must be closed by the same type, in the right order, and an empty string counts as valid? And the input has only bracket characters?

**Interviewer:** Yes to all three.

**You:** A brute-force idea is to keep deleting adjacent pairs like `()` until nothing changes. That is O(n²). The better idea: the most recent unclosed bracket must be closed first, which is last-in first-out, so I use a stack. Push opening brackets; on a closing bracket, the top of the stack must be its partner. At the end the stack must be empty. That is O(n) time and O(n) space.

**Interviewer:** Good. Go ahead and code it, and test it with a few cases.

```java
import java.util.ArrayDeque; // a fast stack (better than the old Stack class)
import java.util.Deque; // the interface for the stack

public class Brackets { // round 1: balanced brackets
    static boolean isValid(String s) { // O(n) time, O(n) space
        Deque<Character> stack = new ArrayDeque<>(); // unclosed opening brackets
        for (char c : s.toCharArray()) { // look at each character once
            if (c == '(' || c == '[' || c == '{') stack.push(c); // remember an opening bracket
            else { // a closing bracket
                if (stack.isEmpty()) return false; // nothing to close: invalid
                char open = stack.pop(); // the most recent unclosed bracket
                if (c == ')' && open != '(' || c == ']' && open != '[' || c == '}' && open != '{') return false; // wrong partner
            }
        }
        return stack.isEmpty(); // leftover openings mean invalid
    }
    public static void main(String[] args) { // tests, including edge cases
        String[] tests = {"([]{})", "(]", "", "(((", "())", "{[()()]}"}; // normal, wrong pair, empty, only open, extra close, nested
        for (String t : tests) System.out.println("\"" + t + "\" -> " + isValid(t)); // print each verdict
    }
}
```

Output:

```text
"([]{})" -> true
"(]" -> false
"" -> true
"(((" -> false
"())" -> false
"{[()()]}" -> true
```

**Interviewer:** Nice. What if the string can also contain letters, like `"a(b)c"`?

**You:** Then I skip every character that is not a bracket: only the `else` branch needs a check that `c` is one of `)]}`. Complexity stays O(n).

**Interviewer:** Follow-up: given an int array and a target, return the indices of two numbers that add up to the target.

**You:** Brute force checks every pair, O(n²). Better: walk once and keep a HashMap from value to index. For each number x, if `target - x` is already in the map, I have the pair. O(n) time, O(n) space. I check the map before inserting x, so the same element is not used twice.

```java
import java.util.Arrays; // for printing arrays
import java.util.HashMap; // value -> index
import java.util.Map; // the map interface

public class TwoSum { // follow-up: two sum
    static int[] twoSum(int[] nums, int target) { // O(n) time, O(n) space
        Map<Integer, Integer> seen = new HashMap<>(); // numbers seen so far and their index
        for (int i = 0; i < nums.length; i++) { // one pass
            Integer j = seen.get(target - nums[i]); // the partner we need
            if (j != null) return new int[]{j, i}; // found: earlier index first
            seen.put(nums[i], i); // insert after the check so i is not paired with itself
        }
        return new int[0]; // no pair
    }
    public static void main(String[] args) { // tests
        System.out.println(Arrays.toString(twoSum(new int[]{2, 7, 11, 15}, 9))); // [0, 1]
        System.out.println(Arrays.toString(twoSum(new int[]{3, 3}, 6))); // duplicates: [0, 1]
        System.out.println(Arrays.toString(twoSum(new int[]{1, 2}, 7))); // none: []
    }
}
```

Output:

```text
[0, 1]
[0, 1]
[]
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Understanding | starts coding without asking anything | asks one or two questions | confirms rules, empty input and character set |
| Approach | only brute force | gets the stack idea with hints | states brute force, then the stack, with Big-O |
| Code | does not compile or misses the empty-stack check | works with one bug fixed after testing | clean, correct first time, good names |
| Testing | no tests | tests the given examples | adds empty, only-open and extra-close cases |
| Communication | silent | explains when asked | thinks aloud throughout |

At fresher level, a correct O(n) solution with your own edge-case tests is a strong hire signal even if it took a hint.

## Round 2: LLD (45 minutes)
> **In one line:** a small library: find the classes, put the rules in one place, and show it running.
>
> **Picture:** a librarian's desk: books and members come and go, the rules stay at the desk.

**Interviewer:** Design the classes for a small library system: members borrow books, there is a limit of 3 books per member, and a book can be borrowed by one member at a time.

**You:** Before I draw classes, a few questions. Do we track copies, so one title can have several copies? Are there due dates and fines? Do we need search?

**Interviewer:** Keep it simple: each book is one physical copy, a due date of 14 days, no fines, no search.

**You:** Then the nouns are Book, Member, Loan and Library. Verbs: borrow and return. Responsibilities: `Book` knows its id, title and whether it is available; `Member` knows its id and how many books it has; `Loan` links a book and a member with a due date; `Library` is the service that enforces the rules, so the rules live in one place. I will make the limit a constant and throw a clear exception when a rule is broken.

**Interviewer:** Why not put `borrow()` inside `Member`?

**You:** Because borrowing changes three objects: the member, the book and the list of loans. Putting it in `Library` keeps each class small and makes it easy to add rules later, such as "no borrowing with an overdue book". That is the single responsibility principle.

```java
import java.time.LocalDate; // due dates
import java.util.ArrayList; // the list of loans
import java.util.HashMap; // id lookups
import java.util.List; // list interface
import java.util.Map; // map interface

public class LibraryDemo { // round 2: a small library
    static class Book { // one physical copy
        final String id, title; boolean available = true; // identity, title and state
        Book(String id, String title) { this.id = id; this.title = title; } // constructor
    }
    static class Member { // a library member
        final String id; int borrowed = 0; // identity and current count
        Member(String id) { this.id = id; } // constructor
    }
    record Loan(Book book, Member member, LocalDate due) {} // links a book and a member
    static class Library { // the service that owns the rules
        static final int LIMIT = 3; // max books per member
        final Map<String, Book> books = new HashMap<>(); // books by id
        final List<Loan> loans = new ArrayList<>(); // active loans
        void add(Book b) { books.put(b.id, b); } // register a book
        Loan borrow(Member m, String bookId, LocalDate today) { // enforce the rules in one place
            Book b = books.get(bookId); // find the book
            if (b == null) throw new IllegalArgumentException("no such book " + bookId); // unknown id
            if (!b.available) throw new IllegalStateException(b.title + " is already borrowed"); // one borrower at a time
            if (m.borrowed >= LIMIT) throw new IllegalStateException(m.id + " already has " + LIMIT + " books"); // limit
            b.available = false; m.borrowed++; // update both objects
            Loan loan = new Loan(b, m, today.plusDays(14)); // 14-day loan
            loans.add(loan); // remember it
            return loan; // give it back to the caller
        }
        void giveBack(String bookId) { // return a book
            Loan loan = loans.stream().filter(l -> l.book().id.equals(bookId)).findFirst().orElseThrow(); // find the loan
            loans.remove(loan); loan.book().available = true; loan.member().borrowed--; // undo the three changes
        }
    }
    public static void main(String[] args) { // a short scenario
        Library lib = new Library(); // the service
        for (int i = 1; i <= 5; i++) lib.add(new Book("B" + i, "Title " + i)); // five books
        Member asha = new Member("asha"), ravi = new Member("ravi"); // two members
        LocalDate today = LocalDate.of(2026, 1, 1); // a fixed date so the output is repeatable
        System.out.println(lib.borrow(asha, "B1", today).due()); // 2026-01-15
        try { lib.borrow(ravi, "B1", today); } catch (IllegalStateException e) { System.out.println(e.getMessage()); } // already borrowed
        lib.borrow(asha, "B2", today); lib.borrow(asha, "B3", today); // asha reaches the limit
        try { lib.borrow(asha, "B4", today); } catch (IllegalStateException e) { System.out.println(e.getMessage()); } // limit hit
        lib.giveBack("B1"); // asha returns one book
        System.out.println(lib.borrow(ravi, "B1", today).member().id + " now has B1"); // ravi can borrow it
    }
}
```

Output:

```text
2026-01-15
Title 1 is already borrowed
asha already has 3 books
ravi now has B1
```

**Interviewer:** How would you add fines later?

**You:** Add a `returnedOn` date to the loan, and a `FinePolicy` interface with one method `amountFor(Loan, LocalDate)`. The library calls it on return. Different policies (students, staff) become different classes, which is the strategy pattern, and the library code does not change.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Requirements | jumps into code | asks about one detail | asks about copies, due dates and scope before designing |
| Classes and responsibilities | one big class | reasonable classes, some rules in the wrong place | clear nouns, rules in one service, explains why |
| Correctness | can borrow the same book twice | rules work but no errors for bad input | every rule enforced with a clear exception |
| Extensibility | no idea | adds fields when asked | proposes an interface (strategy) for fines |
| Code quality | public mutable everything, no names | readable | small methods, constants, records where they fit |

## Round 3: System design (45 minutes)
> **In one line:** the parts of a URL shortener, base-62 codes, a storage estimate and a cache.
>
> **Picture:** a cloakroom: hand in a coat, get a small ticket, swap the ticket back for the coat.

**Interviewer:** At a high level, how does a URL shortener like a "tiny link" service work? No need for huge scale; tell me the parts.

**You:** Two operations. Create: the client sends a long URL, the server makes a short code, stores code to URL in a database, and returns the short link. Redirect: a browser opens the short link, the server looks up the code and answers with an HTTP 301 or 302 redirect to the long URL.

**Interviewer:** How do you make the short code?

**You:** The simplest safe way is to take the database's auto-increment id and write it in base 62 (digits plus lower and upper case letters). Seven characters give 62⁷, about 3.5 trillion codes, and there are no collisions because ids are unique. A random code also works but then I must check for collisions.

**Interviewer:** Show me base 62 quickly, and estimate the storage for 100 million links.

**You:** Here is a small calculation; each row is a code, a long URL of about 100 bytes and a timestamp, so roughly 150 bytes with overhead.

```python
ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
def base62(n):
    if n == 0:
        return ALPHABET[0]
    out = []
    while n:
        n, r = divmod(n, 62)
        out.append(ALPHABET[r])
    return "".join(reversed(out))
print(base62(125), base62(1_000_000), len(base62(62 ** 7 - 1)))
links, bytes_per_row = 100_000_000, 150
print(f"storage: {links * bytes_per_row / 1e9:.0f} GB")
print(f"codes available with 7 characters: {62 ** 7:,}")
```

Output:

```text
21 4c92 7
storage: 15 GB
codes available with 7 characters: 3,521,614,606,208
```

**Interviewer:** Reads are much more common than writes. What would you add?

**You:** A cache such as Redis in front of the database for popular codes, because a code never changes once created. With a cache hit the redirect never touches the database. I would also use 302 if we need click analytics, because browsers cache 301 redirects and we would stop seeing the clicks.

**Interviewer:** What happens if two people shorten the same long URL?

**You:** With the id approach they get two different codes, which is fine and simpler. If the product wants the same code, I add a unique index on a hash of the long URL and look it up first.

```text
Client --POST /links {url}--> App server --INSERT--> Database (id, code, long_url, created_at)
Browser --GET /aZ3k9--> App server --GET code--> Cache --miss--> Database
                         App server <-- long_url --  (store in cache)
Browser <-- 302 Location: long_url --
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Basics | cannot say what the server and database do | describes create and redirect | explains create, redirect and the HTTP status codes |
| Key generation | no idea | random codes | base 62 of a unique id with collision reasoning |
| Estimation | no numbers | rough guess | quick, reasoned storage and key-space numbers |
| Read path | does not mention caching | adds a cache when asked | proposes a cache and explains why codes are cache-friendly |
| Trade-offs | none | mentions one | 301 versus 302, duplicate URLs, with reasons |

Freshers are not expected to shard databases; clear basics and one good trade-off are enough for a strong signal.

## Round 4: Spring and backend deep dive (45 minutes)
> **In one line:** dependency injection, the three layers, DTOs and HTTP status codes.
>
> **Picture:** a restaurant: the waiter (controller) takes the order, the chef (service) cooks, the store room (repository) supplies.

**Interviewer:** You've used Spring Boot in your project. What is dependency injection, in your own words?

**You:** Instead of a class creating the objects it needs with `new`, it declares them as constructor parameters, and the Spring container creates and passes them in. That makes classes easy to test, because in a test I can pass a fake, and easy to swap implementations.

**Interviewer:** Show me the typical layers for an endpoint `GET /customers/{id}`.

**You:** Controller for HTTP, service for business rules, repository for data access. Constructor injection, no field injection.

```java
// not run: needs Spring Boot on the classpath (shown to explain the layers)
@RestController // HTTP layer: turns requests into method calls and return values into JSON
@RequestMapping("/customers") // common path prefix
class CustomerController { // depends on the service, not on the database
    private final CustomerService service; // injected dependency
    CustomerController(CustomerService service) { this.service = service; } // constructor injection (no @Autowired needed)
    @GetMapping("/{id}") // GET /customers/42
    ResponseEntity<CustomerDto> get(@PathVariable long id) { // id comes from the URL
        return service.find(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build()); // 200 with body or 404
    }
}
@Service // business layer
class CustomerService { // rules live here
    private final CustomerRepository repo; // injected repository
    CustomerService(CustomerRepository repo) { this.repo = repo; } // constructor injection
    Optional<CustomerDto> find(long id) { return repo.findById(id).map(c -> new CustomerDto(c.getId(), c.getName())); } // entity -> DTO
}
interface CustomerRepository extends JpaRepository<Customer, Long> {} // data layer: Spring Data writes the implementation
record CustomerDto(long id, String name) {} // what the API returns
```

**Interviewer:** Why return a DTO and not the entity?

**You:** The entity is the database shape; it may have lazy relations that fail when serialised, or fields like a password hash we must not expose. A DTO is the API contract, so the database can change without breaking clients.

**Interviewer:** What HTTP status codes would you use for create, not found and bad input?

**You:** 201 Created with a `Location` header for create, 404 Not Found when the id does not exist, and 400 Bad Request for invalid input. 500 only for bugs on our side.

**Interviewer:** Last one: what does `@SpringBootApplication` do?

**You:** It combines `@Configuration`, `@EnableAutoConfiguration` and `@ComponentScan`: it marks the main class as a configuration, turns on auto-configuration based on the jars on the classpath, and scans its package and sub-packages for components.

```java
public class LayersWithoutSpring { // the same idea in plain Java: injection is just passing objects in
    interface Repo { String nameOf(long id); } // the dependency, as an interface
    static class Service { // depends on Repo, does not create it
        private final Repo repo; // injected
        Service(Repo repo) { this.repo = repo; } // constructor injection
        String greet(long id) { String n = repo.nameOf(id); return n == null ? "not found" : "hello " + n; } // a business rule
    }
    public static void main(String[] args) { // a test with a fake repository
        Repo fake = id -> id == 1 ? "Asha" : null; // a lambda fake, no database needed
        Service s = new Service(fake); // we play the container's role
        System.out.println(s.greet(1) + " | " + s.greet(2)); // hello Asha | not found
    }
}
```

Output:

```text
hello Asha | not found
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Dependency injection | only "it uses @Autowired" | correct definition | definition plus why it helps testing, with an example |
| Layers | everything in the controller | three layers named | three layers with clear responsibilities and a DTO |
| HTTP | only 200 and 500 | knows 200, 404, 400 | adds 201 with Location and explains when 500 is right |
| Spring basics | cannot explain annotations | knows what @RestController does | explains @SpringBootApplication and auto-configuration |
| Clarity | buzzwords | mostly clear | short, plain explanations with examples |

## Round 5: SQL (45 minutes)
> **In one line:** GROUP BY, a LEFT JOIN that keeps guest orders, and the NOT IN trap.
>
> **Picture:** a spreadsheet with filters: group, total and match rows across sheets.

**Interviewer:** We have a small shop database: `customers`, `orders`, `order_items` and `products`. First: list each city and how many customers live there, most customers first. Ignore unknown cities.

**You:** GROUP BY city with COUNT, filter NULL cities with WHERE before grouping, and sort by the count descending, then by city so ties are stable.

```sql
-- db: shop
SELECT city, COUNT(*) AS customers -- one row per city
FROM customers -- all customers
WHERE city IS NOT NULL -- ignore unknown cities (NULL never equals anything)
GROUP BY city -- one group per city
ORDER BY customers DESC, city; -- most first, ties by name
```

Output:

```text
city       customers
---------  ---------
Chennai    3
Bengaluru  2
Delhi      1
Mumbai     1
```

**Interviewer:** Now show each paid or shipped order with the customer's name and the order total in rupees. Guest orders should appear too.

**You:** The total is the sum of qty times unit price over the order's items, so I join `order_items` and group by order. For guests, `customer_id` is NULL, so I need a LEFT JOIN to customers, otherwise the guest order disappears. Prices are in paise, so I divide by 100.0.

```sql
-- db: shop
SELECT o.id, COALESCE(c.name, '(guest)') AS customer, -- show guests clearly
       SUM(oi.qty * oi.unit_price_cents) / 100.0 AS total_rupees -- paise to rupees
FROM orders o -- every order
LEFT JOIN customers c ON c.id = o.customer_id -- keep guest orders (customer_id is NULL)
JOIN order_items oi ON oi.order_id = o.id -- the lines of each order
WHERE o.status IN ('paid', 'shipped') -- skip cancelled orders
GROUP BY o.id, c.name -- one row per order
ORDER BY o.id; -- in order number order
```

Output:

```text
id  customer  total_rupees
--  --------  ------------
1   Asha      55998.0
2   Ravi      1998.0
3   Asha      1390.0
5   John      29000.0
6   Karthik   30000.0
7   Ravi      495.0
8   Divya     2199.0
9   Priya     450.0
10  Meena     68000.0
11  Asha      2998.0
12  (guest)   100.0
```

**Interviewer:** Last: which customers have never placed an order?

**You:** An anti-join: LEFT JOIN orders and keep rows where the order side is NULL. `NOT EXISTS` works too. I avoid `NOT IN` on a column that can be NULL, because `customer_id` has a NULL for the guest order and `NOT IN` would return nothing.

```sql
-- db: shop
SELECT c.name -- customers with no orders
FROM customers c -- start from all customers
WHERE NOT EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = c.id); -- no matching order
```

Output:

```text
name
----
Arun
```

```sql
-- db: shop
SELECT COUNT(*) AS rows_returned -- the NOT IN trap: orders.customer_id contains a NULL
FROM customers -- all customers
WHERE id NOT IN (SELECT customer_id FROM orders); -- x NOT IN (..., NULL) is never true
```

Output:

```text
rows_returned
-------------
0
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| SELECT and GROUP BY | cannot group | correct with small fixes | correct first time, explains WHERE versus HAVING |
| Joins | uses an inner join and loses guests | fixes it when asked | chooses LEFT JOIN up front and says why |
| NULL handling | unaware | knows IS NULL | explains the NOT IN trap and COALESCE |
| Money and types | ignores units | notices paise | converts with 100.0 and mentions integer money |
| Readability | one long line | aliases | aliases, clear column names, ordered output |

## Round 6: Behavioral (30 minutes)
> **In one line:** a two-minute introduction, a bug story and a disagreement story in STAR form.
>
> **Picture:** a short film of your work: a scene, a problem, what you did, how it ended.

**Interviewer:** Tell me about yourself.

**You:** I am [Your Name], a final-year computer science student at [College]. I enjoy backend work: in my final project I built a [project placeholder: for example an event booking API] in Java and Spring Boot with MySQL, used by about [N] students in our college fest. I also practise data structures daily and have solved about [N] problems. I am looking for a role where I can build reliable services and learn from experienced engineers.

**Interviewer:** What was the hardest bug in that project?

**You:** (STAR) **Situation:** two days before the fest, some users got two tickets for one booking. **Task:** I owned the booking API, so I had to find and fix it. **Action:** I reproduced it by sending the same request twice quickly; the button sent duplicate requests and the API had no protection. I added a unique constraint on (user, event) in the database and handled the duplicate-key error by returning the existing booking, and the frontend disabled the button after a click. **Result:** no duplicates during the fest, and I learned to make write APIs safe to retry.

**Interviewer:** Tell me about a time you disagreed with a teammate.

**You:** **Situation:** a teammate wanted to store passwords encrypted so we could show them to admins. **Task:** I believed that was unsafe. **Action:** I showed him the OWASP guidance, explained that passwords should be hashed with a slow algorithm like bcrypt, and suggested a "reset password" flow for admins instead. **Result:** we used bcrypt; he later added the reset flow himself. I learned to disagree with evidence, not opinions.

**Interviewer:** Why should we hire you?

**You:** I learn quickly and finish what I start: [one concrete proof, for example the project above shipped on time]. I write tests, I ask questions early, and I can explain my work clearly, which matters when joining a team.

**Interviewer:** Do you have any questions for me?

**You:** "What does a new engineer's first month look like on your team?" and "How do you review code here?"

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Introduction | reads the resume aloud | clear but generic | two minutes, one strong project, a clear goal |
| STAR structure | rambles | has a situation and result | crisp situation, task, action, result with numbers |
| Ownership | blames others | did their part | took responsibility and followed through |
| Learning | no reflection | one lesson | a specific lesson they now apply |
| Questions for them | none | salary only | thoughtful questions about the team and the work |

See the [STAR story bank](../../interview-kit/03-star-behavioral-bank.md) for more stories.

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

**Bar for a fresher:** 18 out of 30 or more with no round below 2 is a hire; 23 or more is a strong hire.

A single round averaging below 2 is usually a "no hire" whatever the total, because loops look for a red flag as much as for strengths. Write down the lowest signal of the day and practise it before the next mock.

