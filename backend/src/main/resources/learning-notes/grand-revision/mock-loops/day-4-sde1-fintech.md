# Mock loop Day 4: SDE-1 moving to SDE-2, fintech style

**Level:** 2 to 4 years. **Company style:** a payments or fintech company: correctness over cleverness, money in integers, idempotency everywhere, and interviewers who ask "what if this request arrives twice?". **Format:** six rounds of 60 minutes. Back to the [mock loops index](INDEX.md).

Cover the "You" lines, answer out loud, compare, and score with each rubric. Names are placeholders.

## Before the loop
> **In one line:** fintech loops reward precise thinking about failure, retries and money.
>
> **Picture:** a bank vault: every coin counted twice and every door logged.

| Round | Focus today | Warm-up |
|---|---|---|
| DSA | graph traversal and topological sort | [Graphs](../../java-dsa/day-25-graphs-basics.md), [topological sort](../../java-dsa/day-26-topological-sort.md) |
| LLD | expense sharing | [Splitwise](../../low-level-design/day-08-splitwise.md) |
| System design | payments | [Payment system](../../system-design/day-17-payment-system.md) |
| Spring and backend | idempotency, optimistic locking, isolation | [Transactions and isolation](../../backend/day-04-transactions-and-isolation.md) |
| SQL | self-joins and ranking | [Joins and subqueries](../../backend/day-02-joins-and-subqueries.md) |
| Behavioral | disagreement and incidents | [STAR bank](../../interview-kit/03-star-behavioral-bank.md) |

## Round 1: DSA (60 minutes)
> **In one line:** counting islands with BFS, then course order with Kahn's topological sort.
>
> **Picture:** spilling ink on a map: each new spill colours one whole island.

**Interviewer:** A grid of 1s (land) and 0s (water). Count the islands, where land connects up, down, left and right.

**You:** Each unvisited land cell starts a new island; I flood-fill from it with BFS and mark every reached cell, so each cell is processed once: O(rows x cols) time. I use BFS with an explicit queue instead of recursion, because a 1000 by 1000 grid of land would overflow the call stack with recursive DFS. Can I modify the grid to mark visited cells?

**Interviewer:** Better not; the caller still needs it.

**You:** Then a separate boolean visited array.

```java
import java.util.ArrayDeque; // BFS queue

public class Islands { // round 1a: count islands with BFS
    static int count(int[][] g) { // O(R x C) time and space
        int R = g.length, C = R == 0 ? 0 : g[0].length, islands = 0; // sizes and answer
        boolean[][] seen = new boolean[R][C]; // do not modify the caller's grid
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}; // four neighbours
        for (int r = 0; r < R; r++) for (int c = 0; c < C; c++) { // every cell
            if (g[r][c] != 1 || seen[r][c]) continue; // water or already counted
            islands++; seen[r][c] = true; // a new island starts here
            ArrayDeque<int[]> q = new ArrayDeque<>(); q.add(new int[]{r, c}); // BFS from it
            while (!q.isEmpty()) { // flood fill
                int[] cur = q.poll(); // next cell
                for (int[] d : dirs) { // its neighbours
                    int nr = cur[0] + d[0], nc = cur[1] + d[1]; // neighbour position
                    if (nr >= 0 && nr < R && nc >= 0 && nc < C && g[nr][nc] == 1 && !seen[nr][nc]) { seen[nr][nc] = true; q.add(new int[]{nr, nc}); } // mark when enqueued
                }
            }
        }
        return islands; // answer
    }
    public static void main(String[] args) { // tests
        System.out.println(count(new int[][]{{1, 1, 0, 0}, {1, 0, 0, 1}, {0, 0, 1, 1}, {1, 0, 0, 0}})); // 3
        System.out.println(count(new int[][]{})); // empty grid: 0
        int[][] big = new int[1000][1000]; for (int[] row : big) java.util.Arrays.fill(row, 1); // one giant island
        System.out.println(count(big)); // 1, and no stack overflow
    }
}
```

Output:

```text
3
0
1
```

**Interviewer:** Follow-up: there are n courses and prerequisite pairs [a, b] meaning b before a. Return a valid order, or an empty list if impossible.

**You:** That is a topological sort. Kahn's algorithm: count incoming edges, start with all courses that have none, repeatedly take one, append it to the order, and decrement its neighbours. If the order has fewer than n courses, there is a cycle. O(V + E).

```java
import java.util.*; // lists and queues

public class CourseOrder { // round 1b: Kahn's topological sort
    static List<Integer> order(int n, int[][] pre) { // O(V + E)
        List<List<Integer>> adj = new ArrayList<>(); for (int i = 0; i < n; i++) adj.add(new ArrayList<>()); // adjacency lists
        int[] indeg = new int[n]; // incoming edges per course
        for (int[] p : pre) { adj.get(p[1]).add(p[0]); indeg[p[0]]++; } // edge b -> a
        ArrayDeque<Integer> ready = new ArrayDeque<>(); // courses with no unmet prerequisite
        for (int i = 0; i < n; i++) if (indeg[i] == 0) ready.add(i); // start set
        List<Integer> out = new ArrayList<>(); // the order
        while (!ready.isEmpty()) { int c = ready.poll(); out.add(c); for (int nx : adj.get(c)) if (--indeg[nx] == 0) ready.add(nx); } // take, then release neighbours
        return out.size() == n ? out : List.of(); // fewer than n means a cycle
    }
    public static void main(String[] args) { // tests
        System.out.println(order(4, new int[][]{{1, 0}, {2, 0}, {3, 1}, {3, 2}})); // [0, 1, 2, 3]
        System.out.println(order(2, new int[][]{{0, 1}, {1, 0}})); // cycle: []
    }
}
```

Output:

```text
[0, 1, 2, 3]
[]
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Traversal | wrong neighbours or double counting | correct DFS | BFS or iterative DFS with a reason (stack depth) |
| Input safety | mutates input silently | asks | asks and uses a visited array |
| Topological sort | unknown | DFS order with help | Kahn with cycle detection |
| Complexity | unclear | one correct | both correct with V and E |
| Testing | none | given examples | empty, cycle and large inputs |

## Round 2: LLD (60 minutes)
> **In one line:** expense splitting with exact paise, net balances and greedy settlement.
>
> **Picture:** friends after a trip emptying their wallets onto a table and squaring up in as few hand-overs as possible.

**Interviewer:** Design the core of an expense-sharing app: a group adds expenses, split equally or by exact amounts, and the app shows who owes whom with as few payments as possible.

**You:** Money in paise as long. An expense has a payer, an amount and a split strategy that returns each member's share; the shares must add up exactly to the amount, so with an equal split of 100 paise among 3 people the remainder (1 paisa) goes to the first members in a fixed order. Balances are one number per person: positive means they are owed money. To settle with few payments, I repeatedly match the biggest creditor with the biggest debtor, which needs at most n - 1 payments. Finding the true minimum is NP-hard, so greedy is the standard answer.

```java
import java.util.*; // maps, lists, priority queues

public class SplitDemo { // round 2: expense sharing
    interface Split { Map<String, Long> shares(long amount, List<String> members); } // strategy
    static class Equal implements Split { // equal split with exact remainder handling
        public Map<String, Long> shares(long amount, List<String> m) { // amount in paise
            Map<String, Long> out = new LinkedHashMap<>(); long base = amount / m.size(), rest = amount % m.size(); // base share and leftover paise
            for (int i = 0; i < m.size(); i++) out.put(m.get(i), base + (i < rest ? 1 : 0)); // first "rest" members pay one paisa more
            return out; // sums exactly to amount
        }
    }
    record Exact(Map<String, Long> parts) implements Split { // exact amounts per person
        public Map<String, Long> shares(long amount, List<String> m) { // validate the total
            if (parts.values().stream().mapToLong(Long::longValue).sum() != amount) throw new IllegalArgumentException("parts do not add up"); // reject bad input
            return parts; // as given
        }
    }
    final Map<String, Long> balance = new TreeMap<>(); // person -> net (positive = is owed)
    void add(String payer, long amount, List<String> members, Split s) { // record an expense
        balance.merge(payer, amount, Long::sum); // payer paid the whole amount
        s.shares(amount, members).forEach((p, share) -> balance.merge(p, -share, Long::sum)); // each owes their share
    }
    List<String> settle() { // greedy: biggest debtor pays biggest creditor
        PriorityQueue<long[]> cred = new PriorityQueue<>((a, b) -> Long.compare(b[1], a[1])), debt = new PriorityQueue<>((a, b) -> Long.compare(b[1], a[1])); // max-heaps
        List<String> names = new ArrayList<>(balance.keySet()); // index -> name
        for (int i = 0; i < names.size(); i++) { long v = balance.get(names.get(i)); if (v > 0) cred.add(new long[]{i, v}); else if (v < 0) debt.add(new long[]{i, -v}); } // split by sign
        List<String> pays = new ArrayList<>(); // the payments
        while (!cred.isEmpty()) { // until everyone is settled
            long[] c = cred.poll(), d = debt.poll(); long x = Math.min(c[1], d[1]); // match the two biggest
            pays.add(names.get((int) d[0]) + " pays " + names.get((int) c[0]) + " " + x / 100.0); // record it
            if (c[1] > x) cred.add(new long[]{c[0], c[1] - x}); if (d[1] > x) debt.add(new long[]{d[0], d[1] - x}); // put back what is left
        }
        return pays; // at most n - 1 payments
    }
    public static void main(String[] args) { // a weekend trip
        SplitDemo g = new SplitDemo(); List<String> all = List.of("asha", "bea", "ravi"); // three friends
        g.add("asha", 300000, all, new Equal()); // hotel 3000.00, equal
        g.add("bea", 100, all, new Equal()); // 1 rupee tip: 34 + 33 + 33 paise
        g.add("ravi", 90000, List.of("asha", "ravi"), new Exact(Map.of("asha", 60000L, "ravi", 30000L))); // taxi, exact
        System.out.println(g.balance + " sum=" + g.balance.values().stream().mapToLong(Long::longValue).sum()); // balances add up to zero
        g.settle().forEach(System.out::println); // who pays whom
    }
}
```

Output:

```text
{asha=139966, bea=-99933, ravi=-40033} sum=0
bea pays asha 999.33
ravi pays asha 400.33
```

**Interviewer:** Two people add expenses to the same group at the same time. What can go wrong?

**You:** If balances are stored and updated with read-modify-write, one update can be lost. I would store expenses as an append-only list (the source of truth) and compute balances from them, or update balances with atomic increments in the database inside the same transaction as the expense insert. The append-only list also gives an audit trail, which a money app needs anyway.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Money handling | doubles | long paise | long paise and exact remainder distribution |
| Abstractions | if-else per split type | split interface | strategy with validation and a balance model |
| Settlement | pairwise debts | nets balances | greedy max-heap matching, knows minimum is NP-hard |
| Invariants | not checked | mentions | shows balances sum to zero |
| Concurrency | not considered | mentions locks | append-only expenses or atomic updates with audit trail |

## Round 3: System design (60 minutes)
> **In one line:** a payment flow with idempotency keys, a pending state, a double-entry ledger and reconciliation.
>
> **Picture:** a notary: every deal written twice in ink, in two books that must always agree.

**Interviewer:** Design a payment service: merchants call us to charge a customer's card through an external payment provider.

**You:** The key requirements are: never charge twice, never lose a payment, and always be able to explain every rupee. So: an idempotency key on every request, a payment state machine (CREATED, AUTHORISED, CAPTURED, FAILED, REFUNDED), a double-entry ledger, and reconciliation with the provider's reports.

**Interviewer:** Walk me through a charge where our call to the provider times out.

**You:** We stored the payment as CREATED with the idempotency key before calling out. A timeout means "unknown", not "failed": the provider may have charged the card. We mark it PENDING and ask the provider for the status using our own reference, which we sent with the request, by polling with backoff or waiting for their webhook. Only then do we move to AUTHORISED or FAILED. If the merchant retries meanwhile with the same key, they get the current status, not a second charge.

**Interviewer:** What is a double-entry ledger and why?

**You:** Every movement is recorded as entries that sum to zero: debit one account, credit another. The sum over all accounts is always zero, so a bug that creates or loses money shows up immediately. Entries are append-only; corrections are new entries, never updates.

```python
from collections import defaultdict
ledger = []
def post(txn, *entries):
    assert sum(amount for _, amount in entries) == 0, "unbalanced transaction"
    ledger.extend((txn, account, amount) for account, amount in entries)
post("pay-1 captured", ("customer:asha", -50_000), ("merchant:m1", 48_500), ("revenue:fees", 1_500))
post("pay-1 refund part", ("merchant:m1", -10_000), ("customer:asha", 10_000))
balances = defaultdict(int)
for _, account, amount in ledger:
    balances[account] += amount
print(dict(balances), "total =", sum(balances.values()))
try:
    post("bad", ("customer:asha", -100), ("merchant:m1", 90))
except AssertionError as e:
    print("rejected:", e)
```

Output:

```text
{'customer:asha': -40000, 'merchant:m1': 38500, 'revenue:fees': 1500} total = 0
rejected: unbalanced transaction
```

**Interviewer:** And reconciliation?

**You:** Every day the provider sends a settlement file. A job matches each line to our ledger by provider reference and amount and flags three kinds of break: in their file but not ours (we missed a webhook), ours but not theirs (we think it succeeded but it did not), and amount mismatches. Breaks go to a queue for automatic retry of status checks, then to humans.

**Interviewer:** How does the merchant learn the final result?

**You:** We send our own webhooks, signed with an HMAC so merchants can verify them, retried with exponential backoff, and each with an event id so merchants can de-duplicate. Merchants can also poll `GET /payments/{id}`.

```text
Merchant -> API (idempotency key) -> Payments DB: payment CREATED
Payments service -> Provider (our reference) --timeout--> PENDING -> status poll / provider webhook
Provider result -> state AUTHORISED/CAPTURED/FAILED -> Ledger (double entry, append-only) -> Outbox -> merchant webhooks (HMAC, retries)
Daily: provider settlement file -> Reconciliation job -> breaks queue -> auto re-check -> ops
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Idempotency | not mentioned | idempotency key | key stored before the call, same answer on retry |
| Unknown outcomes | treats timeout as failure | retries the charge | PENDING plus status check with our reference |
| Ledger | balance column updates | transaction log | double entry, append-only, sums to zero |
| Reconciliation | not mentioned | mentioned | three break types and how they are handled |
| Merchant integration | none | webhooks | signed, retried, de-duplicated webhooks plus polling |

## Round 4: Spring and backend deep dive (60 minutes)
> **In one line:** idempotency keys, optimistic locking with @Version and isolation levels.
>
> **Picture:** a library card stamped with a version number: if the stamp changed since you looked, start again.

**Interviewer:** How would you implement an `Idempotency-Key` header for `POST /transfers` in a Spring service?

**You:** A table `idempotency_keys(key, request_hash, status, response_code, response_body, created_at)` with a primary key on `key`. On a request, I insert the key with status IN_PROGRESS inside a transaction. If the insert fails with a duplicate, I read the row: if completed and the request hash matches, return the stored response; if the hash differs, 422; if still in progress, 409. After the transfer, store the response in the same transaction as the business change. Keys expire after, say, 24 hours.

**Interviewer:** Two transfers debit the same account at the same moment. How do you avoid a lost update?

**You:** Either pessimistic locking (`SELECT ... FOR UPDATE`) or optimistic locking with a `@Version` column: the update includes `WHERE version = ?`, and if zero rows change, JPA throws `OptimisticLockException` and we retry. Optimistic is better when conflicts are rare. Or a single atomic statement: `UPDATE accounts SET balance = balance - ? WHERE id = ? AND balance >= ?`.

```java
// not run: needs Spring Data JPA
@Entity // a bank account row
class Account { // JPA entity
    @Id Long id; // primary key
    long balancePaise; // money as a long
    @Version long version; // JPA adds "and version = ?" to every update
}
@Service // business layer
class TransferService { // retries on optimistic conflicts
    @Retryable(retryFor = OptimisticLockingFailureException.class, maxAttempts = 3) // spring-retry: try again on a conflict
    @Transactional // one transaction per attempt
    public void debit(long accountId, long amount) { // the business method
        Account a = repo.findById(accountId).orElseThrow(); // read with its version
        if (a.balancePaise < amount) throw new InsufficientFunds(accountId); // business rule
        a.balancePaise -= amount; // change in memory; flushed at commit with the version check
    }
}
```

**Interviewer:** Show me the version check without JPA.

**You:** Here two "requests" read the same version; the second write is rejected and retried with fresh data.

```java
import java.util.concurrent.atomic.AtomicReference; // compare-and-set, like "WHERE version = ?"

public class OptimisticDemo { // optimistic locking in plain Java
    record Row(long balance, long version) {} // a row with a version column
    static final AtomicReference<Row> table = new AtomicReference<>(new Row(10_000, 1)); // one account
    static boolean update(Row seen, long newBalance) { // UPDATE ... SET balance=?, version=version+1 WHERE version=?
        return table.compareAndSet(seen, new Row(newBalance, seen.version() + 1)); // false means "0 rows updated"
    }
    public static void main(String[] args) { // two debits interleaved by hand
        Row a = table.get(), b = table.get(); // both requests read version 1
        System.out.println("A debit 3000: " + update(a, a.balance() - 3000)); // true, version becomes 2
        System.out.println("B debit 5000 with stale version: " + update(b, b.balance() - 5000)); // false: conflict detected
        Row fresh = table.get(); // B retries: re-read
        System.out.println("B retry: " + update(fresh, fresh.balance() - 5000) + ", now " + table.get()); // true: balance 2000, version 3
    }
}
```

Output:

```text
A debit 3000: true
B debit 5000 with stale version: false
B retry: true, now Row[balance=2000, version=3]
```

**Interviewer:** Which isolation level would you use, and what does READ COMMITTED not protect you from?

**You:** READ COMMITTED is the default in PostgreSQL and is fine with optimistic locking or atomic updates. It does not prevent lost updates from read-modify-write, non-repeatable reads, or phantoms. REPEATABLE READ or SERIALIZABLE prevent more but cause more aborts that must be retried.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Idempotency design | none | stores keys | stores key, hash and response; handles in-progress and mismatches |
| Concurrency control | synchronized in Java | one locking style | compares pessimistic, optimistic and atomic update |
| JPA details | unknown | @Version named | explains the generated WHERE clause and retries |
| Isolation | buzzwords | names levels | knows what READ COMMITTED allows |
| Production sense | none | some | key expiry, retries bounded, metrics on conflicts |

## Round 5: SQL (45 minutes)
> **In one line:** self-joins, proving a query with a wider filter, DENSE_RANK and percentage of total.
>
> **Picture:** an org chart laid next to a pay slip: compare each box with the box above it.

**Interviewer:** Using the `employees` table: who earns more than their manager?

**You:** A self-join: the table once as employee and once as manager, joined on `e.manager_id = m.id`.

```sql
-- db: shop
SELECT e.name AS employee, e.salary, m.name AS manager, m.salary AS manager_salary -- both sides
FROM employees e -- the employee
JOIN employees m ON m.id = e.manager_id -- their manager (the boss has none and drops out)
WHERE e.salary > m.salary; -- strictly more
```

Output:

```text
employee  salary  manager  manager_salary
--------  ------  -------  --------------
(no rows)
```

**Interviewer:** Hmm, that might return nothing here. Can you prove the query works?

**You:** I can widen it to "at least 60 percent of the manager's salary" to see real rows, then narrow it back. Testing a query on a case that returns rows is as important as testing code.

```sql
-- db: shop
SELECT e.name AS employee, e.salary, m.name AS manager, m.salary AS manager_salary -- both sides
FROM employees e JOIN employees m ON m.id = e.manager_id -- self-join
WHERE e.salary * 10 >= m.salary * 6 -- at least 60 percent, integer maths
ORDER BY e.salary DESC; -- highest first
```

Output:

```text
employee  salary  manager  manager_salary
--------  ------  -------  --------------
Vikram    180000  Lakshmi  300000
Sara      180000  Lakshmi  300000
```

**Interviewer:** Second-highest distinct salary in each department.

**You:** `DENSE_RANK` so equal salaries share a rank and the next distinct salary is rank 2. Departments with only one distinct salary return nothing, which I would confirm is expected.

```sql
-- db: shop
SELECT dept, salary -- second-highest distinct salary
FROM (SELECT dept, salary, DENSE_RANK() OVER (PARTITION BY dept ORDER BY salary DESC) AS dr -- ties share a rank
      FROM employees) -- ranked
WHERE dr = 2 -- the next distinct value
GROUP BY dept, salary -- one row even if several people share it
ORDER BY dept; -- by department
```

Output:

```text
dept         salary
-----------  ------
Engineering  180000
Support      70000
```

**Interviewer:** Each department's share of the total payroll, as a percentage.

**You:** A window `SUM(SUM(salary)) OVER ()` gives the grand total next to each group total.

```sql
-- db: shop
SELECT dept, SUM(salary) AS payroll, -- per department
       ROUND(100.0 * SUM(salary) / SUM(SUM(salary)) OVER (), 1) AS pct -- share of the grand total
FROM employees -- all staff
GROUP BY dept -- one row per department
ORDER BY payroll DESC; -- biggest first
```

Output:

```text
dept         payroll  pct
-----------  -------  ----
Engineering  755000   67.4
Support      255000   22.8
Sales        110000   9.8
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Self-joins | cannot alias | correct | correct and notices the top boss drops out |
| Testing queries | trusts empty output | checks manually | widens the condition to prove the query |
| Ranking | LIMIT 1 OFFSET 1 globally | RANK | DENSE_RANK per department with tie reasoning |
| Window over aggregates | subqueries only | works | SUM(SUM()) OVER () explained |
| Precision | integer division bugs | fixed when shown | 100.0 and ROUND used deliberately |

## Round 6: Behavioral (45 minutes)
> **In one line:** disagreeing with a senior using data, an incident with a blameless postmortem, and staying calm.
>
> **Picture:** a ship's officer in a storm: steady the ship first, then find the leak, then write the log.

**Interviewer:** Tell me about a time you disagreed with a senior engineer.

**You:** **Situation:** at [Company C], a senior engineer proposed caching account balances in Redis to speed up the dashboard. **Task:** I worried about showing wrong balances in a money app. **Action:** I asked for 15 minutes, wrote down the risk (stale balances after transfers, cache and database out of sync on failures) and measured the slow query: it lacked an index on (account_id, created_at). I proposed adding the index first and caching only the non-money widgets. **Result:** the index alone took the page from 1.8 s to 220 ms; we never needed the balance cache. The senior engineer and I still review each other's designs.

**Interviewer:** Describe a production incident you were part of.

**You:** **Situation:** one evening, card payments started failing for about 8 percent of users. **Task:** I was on call. **Action:** I checked the dashboards, saw failures only on one provider, and switched traffic to the backup provider using our feature flag within 12 minutes. Then I found that the provider had rotated a TLS certificate and our trust store was out of date. Next day I wrote a blameless postmortem with three actions: certificate expiry alerts, a runbook for provider failover, and an automated test of the backup path every week. **Result:** about [N] failed payments, all retried successfully by users; the same issue has not recurred.

**Interviewer:** How do you work under pressure?

**You:** I first stabilise (stop the bleeding), then communicate on a fixed rhythm, for example every 20 minutes in the incident channel, then fix the root cause when things are calm. Writing a short timeline as I go keeps me calm and makes the postmortem easy.

**Interviewer:** Questions for me?

**You:** "How does the team do postmortems: are they blameless, and do the actions get done?" and "How much of the roadmap is reliability work?"

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Disagreement | avoids conflict or wins by authority | states their view | data, a smaller alternative, relationship preserved |
| Incident handling | heroics without structure | fixed it | mitigate first, root cause later, blameless postmortem with actions |
| Composure | panics | okay | clear rhythm for communication |
| Impact | no numbers | some | numbers before and after |
| Culture questions | none | generic | about postmortems and reliability |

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

**Bar for SDE-1 to SDE-2:** 21 out of 30 or more with no round below 2; at fintech companies a weak system design or idempotency answer usually decides the loop.

A single round averaging below 2 is usually a "no hire" whatever the total, because loops look for a red flag as much as for strengths. Write down the lowest signal of the day and practise it before the next mock.

