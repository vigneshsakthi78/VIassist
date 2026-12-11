# Mock loop Day 3: SDE-1, e-commerce style

**Level:** SDE-1 (1 to 3 years). **Company style:** a large e-commerce company: two coding problems in the DSA round, a design round grounded in their domain (carts, catalogs, search), and a backend round that digs into JPA and transactions. **Format:** six rounds of 60 minutes. Back to the [mock loops index](INDEX.md).

Cover the "You" lines, answer out loud, compare, and score with each rubric. Names are placeholders.

## Before the loop
> **In one line:** SDE-1 loops expect working code fast and one level deeper in every follow-up.
>
> **Picture:** moving from the practice ground to a real match: the same skills, less time.

| Round | Focus today | Warm-up |
|---|---|---|
| DSA | heaps, LRU cache | [Heaps](../../java-dsa/day-24-heaps-priority-queue.md), [LRU and LFU](../../low-level-design/day-10-lru-lfu-cache.md) |
| LLD | pricing rules with strategies | [Design patterns](../../low-level-design/day-03-design-patterns-for-lld.md) |
| System design | catalog and search | [Search autocomplete](../../system-design/day-18-search-autocomplete.md), [caching](../../system-design/day-03-caching.md) |
| Spring and backend | JPA N+1, proxies and @Transactional | [JPA and transactions](../../backend/day-14-jpa-and-transactions.md), [beans and proxies](../../backend/day-12-beans-and-proxies.md) |
| SQL | window functions | [SQL problem bank](../../backend/sql-problem-bank/INDEX.md) |
| Behavioral | ownership and deadlines | [STAR bank](../../interview-kit/03-star-behavioral-bank.md) |

## Round 1: DSA (60 minutes)
> **In one line:** top-k with a size-k heap, then an O(1) LRU cache.
>
> **Picture:** a shop window that shows only the k best sellers, and a desk that keeps the most recently used files on top.

**Interviewer:** Given the product ids viewed today, return the k most viewed products.

**You:** Count with a HashMap in O(n). Then either sort all distinct ids, O(m log m), or keep a min-heap of size k, O(m log k), which is better when k is small. For ties, I will break by smaller id so the output is deterministic. Is that acceptable?

**Interviewer:** Yes. Code the heap version.

```java
import java.util.*; // HashMap, PriorityQueue, List

public class TopK { // round 1a: top-k frequent
    static List<Integer> topK(int[] views, int k) { // O(n + m log k)
        Map<Integer, Integer> count = new HashMap<>(); // id -> views
        for (int id : views) count.merge(id, 1, Integer::sum); // count each view
        Comparator<Integer> worstFirst = Comparator.<Integer>comparingInt(count::get).thenComparing(Comparator.reverseOrder()); // fewest views, then larger id, at the top
        PriorityQueue<Integer> heap = new PriorityQueue<>(worstFirst); // min-heap of the current best k
        for (int id : count.keySet()) { heap.add(id); if (heap.size() > k) heap.poll(); } // drop the worst when over k
        List<Integer> out = new ArrayList<>(heap); // the k best, in heap order
        out.sort(worstFirst.reversed()); // most viewed first, ties by smaller id
        return out; // answer
    }
    public static void main(String[] args) { // tests
        System.out.println(topK(new int[]{7, 3, 7, 9, 3, 7, 1, 9, 9, 2}, 2)); // 7 and 9 have 3 views: [7, 9]
        System.out.println(topK(new int[]{5, 5, 4}, 5)); // k larger than distinct ids: [5, 4]
    }
}
```

Output:

```text
[7, 9]
[5, 4]
```

**Interviewer:** Second problem: implement an LRU cache with get and put in O(1).

**You:** A HashMap gives O(1) lookup; a doubly linked list keeps the use order, with the most recent at the head. On get, move the node to the head; on put, insert at the head and evict the tail when over capacity. In Java, `LinkedHashMap` with access order does exactly this, but I will write the list myself since that is what you want to see, and mention the shortcut.

```java
import java.util.HashMap; // key -> node
import java.util.Map; // map interface

public class Lru { // round 1b: LRU cache, O(1) get and put
    static class Node { int key, val; Node prev, next; Node(int k, int v) { key = k; val = v; } } // list node
    final int cap; final Map<Integer, Node> map = new HashMap<>(); // capacity and index
    final Node head = new Node(0, 0), tail = new Node(0, 0); // sentinels: no null checks at the ends
    Lru(int cap) { this.cap = cap; head.next = tail; tail.prev = head; } // empty list
    void unlink(Node n) { n.prev.next = n.next; n.next.prev = n.prev; } // remove from the list
    void addFront(Node n) { n.next = head.next; n.prev = head; head.next.prev = n; head.next = n; } // most recent at the front
    int get(int key) { // O(1)
        Node n = map.get(key); if (n == null) return -1; // miss
        unlink(n); addFront(n); return n.val; // mark as most recently used
    }
    void put(int key, int val) { // O(1)
        Node n = map.get(key); // existing?
        if (n != null) { n.val = val; unlink(n); addFront(n); return; } // update and refresh
        if (map.size() == cap) { Node lru = tail.prev; unlink(lru); map.remove(lru.key); } // evict the least recently used
        n = new Node(key, val); addFront(n); map.put(key, n); // insert new
    }
    public static void main(String[] args) { // the classic test sequence
        Lru c = new Lru(2); // capacity 2
        c.put(1, 1); c.put(2, 2); System.out.print(c.get(1) + " "); // 1, and 1 becomes most recent
        c.put(3, 3); System.out.print(c.get(2) + " "); // 2 was evicted: -1
        c.put(4, 4); System.out.println(c.get(1) + " " + c.get(3) + " " + c.get(4)); // 1 evicted: -1 3 4
    }
}
```

Output:

```text
1 -1 -1 3 4
```

**Interviewer:** How would you make it thread-safe?

**You:** The simplest correct answer is one lock around get and put, because even get changes the list. For high concurrency I would use an existing cache library such as Caffeine, which uses striped buffers and approximate LRU to avoid one hot lock.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Problem 1 | sorts without counting or wrong ties | HashMap plus sort | HashMap plus a size-k heap with deterministic ties |
| Problem 2 | O(n) get | LinkedHashMap only | own map plus doubly linked list with sentinels, and knows the shortcut |
| Speed | finishes one problem | both with help | both in time with tests |
| Complexity | unclear | correct for one | correct for both, compares heap and sort |
| Concurrency follow-up | no idea | synchronized | explains why get mutates, and the library option |

## Round 2: LLD (60 minutes)
> **In one line:** cart pricing with item and cart rules as strategies, integer money and a breakdown.
>
> **Picture:** a cashier with a stack of coupon cards: each card knows its own rule.

**Interviewer:** Design the pricing part of a shopping cart. We have coupons like "10 percent off up to 200 rupees", "buy 2 get 1 free on pens", and "flat 100 off above 1000". Marketing adds new rule types every month.

**You:** Questions: can several offers apply at once, or only the best one? Are prices in paise? Does an offer apply before or after tax?

**Interviewer:** Item-level offers stack; then at most one cart-level coupon, the best one. Prices are in paise, tax is out of scope.

**You:** So two kinds of rule: `ItemRule` changes the line totals, `CartRule` gives a discount on the subtotal. Each rule is a class behind an interface (strategy), so a new rule type is a new class and the cart code never changes (open/closed). The pricing engine applies all item rules, then picks the cart rule with the biggest discount, and returns a breakdown so the UI can show "you saved".

```java
import java.util.*; // List, Map, Comparator

public class PricingDemo { // round 2: pricing rules as strategies
    record Line(String sku, int unitPaise, int qty) {} // a cart line
    record Applied(String rule, int savedPaise) {} // one line of the breakdown
    interface ItemRule { int discount(Line l); String name(); } // works on one line
    interface CartRule { int discount(int subtotal); String name(); } // works on the subtotal
    record BuyXGetY(String sku, int x, int y) implements ItemRule { // buy x get y free
        public int discount(Line l) { return l.sku().equals(sku) ? (l.qty() / (x + y)) * y * l.unitPaise() : 0; } // free units times price
        public String name() { return "buy " + x + " get " + y + " on " + sku; } // label
    }
    record PercentCapped(int percent, int capPaise) implements CartRule { // 10 percent up to a cap
        public int discount(int s) { return Math.min(s * percent / 100, capPaise); } // integer paise
        public String name() { return percent + "% off up to " + capPaise / 100; } // label
    }
    record FlatAbove(int offPaise, int minPaise) implements CartRule { // flat off above a minimum
        public int discount(int s) { return s >= minPaise ? offPaise : 0; } // only above the minimum
        public String name() { return "flat " + offPaise / 100 + " above " + minPaise / 100; } // label
    }
    static int price(List<Line> cart, List<ItemRule> items, List<CartRule> carts, List<Applied> out) { // returns the payable total
        int subtotal = 0; // after item rules
        for (Line l : cart) { // each line
            int lineTotal = l.unitPaise() * l.qty(); // gross
            for (ItemRule r : items) { int d = r.discount(l); if (d > 0) { lineTotal -= d; out.add(new Applied(r.name(), d)); } } // stack item rules
            subtotal += lineTotal; // add the line
        }
        final int sub = subtotal; // for the lambda
        Optional<CartRule> best = carts.stream().filter(r -> r.discount(sub) > 0).max(Comparator.comparingInt(r -> r.discount(sub))); // best single coupon
        if (best.isPresent()) { int d = best.get().discount(sub); out.add(new Applied(best.get().name(), d)); subtotal -= d; } // apply it
        return subtotal; // payable
    }
    public static void main(String[] args) { // a sample cart
        List<Line> cart = List.of(new Line("PEN", 2000, 7), new Line("BAG", 150000, 1)); // 7 pens and a bag
        List<ItemRule> items = List.of(new BuyXGetY("PEN", 2, 1)); // pens offer
        List<CartRule> carts = List.of(new PercentCapped(10, 20000), new FlatAbove(10000, 100000)); // two coupons
        List<Applied> applied = new ArrayList<>(); // breakdown
        int total = price(cart, items, carts, applied); // run the engine
        applied.forEach(a -> System.out.println(a.rule() + ": -" + a.savedPaise() / 100.0)); // what was saved
        System.out.println("pay " + total / 100.0); // final amount
    }
}
```

Output:

```text
buy 2 get 1 on PEN: -40.0
10% off up to 200: -160.0
pay 1440.0
```

**Interviewer:** Marketing now wants rule priorities and "this coupon cannot combine with sale items". How does the design cope?

**You:** Each rule gets a `priority` and an `eligible(Line)` check, and the engine sorts rules by priority. "Not with sale items" becomes an eligibility check that skips lines with a sale flag. If the rules become very dynamic, the next step is to load rule parameters from a database or a rules engine, but the interfaces stay the same.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Requirements | none | asks about stacking | asks about stacking, money units and tax |
| Abstraction | switch on rule type | one interface | item and cart rules, open for new types |
| Correctness | floating-point money | integer money, one bug | integer paise, correct offers, best-coupon choice |
| Explainability | just a number | a total | a breakdown the UI can show |
| Evolution | rewrite | adds flags | priorities and eligibility without changing the engine |

## Round 3: System design (60 minutes)
> **In one line:** catalog as the source of truth, a search index fed by an outbox, and careful caching.
>
> **Picture:** a warehouse ledger and a shop-front display: the display is copied from the ledger and checked at the till.

**Interviewer:** Design the product catalog and search for our site: 50 million products, about 20,000 searches per second at peak, sellers update prices and stock all the time.

**You:** Let me split it. The catalog is the source of truth: products, prices, stock, owned by a relational database or a document store, written by sellers. Search is a read-optimised copy in a search engine such as Elasticsearch or OpenSearch, built for text matching, filters and facets. Keeping them separate lets each scale on its own.

**You:** Quick numbers to size things:

```python
products, doc_kb = 50_000_000, 4
print(f"search index size: {products * doc_kb / 1024 / 1024:.0f} GB before replicas")
peak_qps, per_node_qps = 20_000, 1_500
print(f"search nodes needed at peak: {-(-peak_qps // per_node_qps)} (plus replicas for failover)")
updates_per_day = 200_000_000
print(f"average catalog updates per second: {updates_per_day / 86_400:.0f}")
```

Output:

```text
search index size: 191 GB before replicas
search nodes needed at peak: 14 (plus replicas for failover)
average catalog updates per second: 2315
```

**Interviewer:** How do updates reach the search index?

**You:** The catalog service writes to its database and, in the same transaction, to an outbox table; a relay publishes those rows to a message queue such as Kafka, and an indexer consumes them and updates the search engine. Change data capture on the database log is the alternative. Search is then eventually consistent, a few seconds behind, which is fine for listings. Stock and price are re-checked against the catalog when the user opens the product page and at checkout, so a stale index never makes us sell at the wrong price.

**Interviewer:** Where do you cache?

**You:** Product pages: a CDN for images, and Redis for product details with a short TTL plus invalidation on update events. Search results: a short cache for popular queries like "iphone", maybe 30 seconds, because the long tail of queries does not repeat. I avoid caching stock for long.

**Interviewer:** How do you paginate search results?

**You:** Offset pagination gets slow and inconsistent for deep pages, so I return a cursor (the sort values of the last item, a "search after" token). Most users never go past page 3, so I also cap the depth.

```text
Seller -> Catalog API -> Catalog DB (+ outbox) -> Kafka -> Indexer -> Search cluster (shards + replicas)
Shopper -> CDN -> API gateway -> Search API -> Search cluster
                                -> Product API -> Redis -> Catalog DB   (price and stock re-checked)
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Decomposition | one database for everything | separates search | source of truth versus read-optimised index, with reasons |
| Estimation | none | rough | index size, nodes and update rate |
| Data sync | dual writes from the app | a queue | outbox or CDC, eventual consistency and re-checks at checkout |
| Caching | cache everything forever | Redis for products | CDN, Redis with invalidation, short query cache, no long stock cache |
| Details | none | pagination mentioned | cursor pagination and depth caps |

## Round 4: Spring and backend deep dive (60 minutes)
> **In one line:** the N+1 problem, the proxy behind @Transactional and rollback rules.
>
> **Picture:** a receptionist who only greets people coming through the front door, not those already inside.

**Interviewer:** An endpoint lists 50 orders with their items and it fires 51 SQL queries. What is happening?

**You:** The N+1 problem: one query loads the orders, then each `order.getItems()` triggers a lazy load. Fixes: a fetch join (`JOIN FETCH`), an `@EntityGraph`, or batch fetching so items load in a few `IN (...)` queries. For read-only screens a DTO projection query is often best.

```java
// not run: needs Spring Data JPA and a database
interface OrderRepository extends JpaRepository<Order, Long> { // Spring Data repository
    @Query("select distinct o from Order o join fetch o.items where o.customerId = :cid") // one query loads orders and items
    List<Order> findWithItems(@Param("cid") long customerId); // fixes N+1 for this use case
    @EntityGraph(attributePaths = "items") // the same, declared instead of written in JPQL
    List<Order> findByStatus(String status); // derived query plus a fetch plan
}
```

**Interviewer:** Another bug: a method annotated `@Transactional` is called from another method in the same class and no transaction starts. Why?

**You:** Spring implements `@Transactional` with a proxy around the bean. Calls from outside go through the proxy, which starts the transaction. A call from inside the same object uses `this`, which is the real object, so the proxy is skipped. Fixes: move the method to another bean, or inject the bean into itself, or use `TransactionTemplate`. I can show the effect with a plain JDK proxy.

```java
import java.lang.reflect.Proxy; // the JDK dynamic proxy, the same idea Spring uses for interfaces

public class SelfInvocation { // why @Transactional is skipped on internal calls
    interface OrderService { void placeOrder(); void saveAudit(); } // the bean's interface
    static class RealService implements OrderService { // the target object
        public void placeOrder() { System.out.println("placeOrder body"); saveAudit(); } // internal call goes to this, not the proxy
        public void saveAudit() { System.out.println("saveAudit body"); } // imagine @Transactional here
    }
    public static void main(String[] args) { // wrap the target like Spring does
        OrderService target = new RealService(); // the real bean
        OrderService proxy = (OrderService) Proxy.newProxyInstance(OrderService.class.getClassLoader(), new Class<?>[]{OrderService.class}, // build the proxy
            (p, method, a) -> { System.out.println("[proxy] begin tx for " + method.getName()); Object r = method.invoke(target, a); System.out.println("[proxy] commit " + method.getName()); return r; }); // the "transaction" advice
        proxy.placeOrder(); // saveAudit runs without its own begin/commit
        System.out.println("---"); // separator
        proxy.saveAudit(); // called through the proxy: advice runs
    }
}
```

Output:

```text
[proxy] begin tx for placeOrder
placeOrder body
saveAudit body
[proxy] commit placeOrder
---
[proxy] begin tx for saveAudit
saveAudit body
[proxy] commit saveAudit
```

**Interviewer:** What does `@Transactional(readOnly = true)` give you, and what does `rollbackFor` change?

**You:** readOnly lets Hibernate skip dirty checking and lets some drivers route to a replica; it is a hint, not a security barrier. By default Spring rolls back only on unchecked exceptions and errors; `rollbackFor = Exception.class` also rolls back on checked exceptions.

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| N+1 | unknown | names it | names it and gives fetch join, entity graph, batch and DTO options |
| Proxies | magic | knows a proxy exists | explains self-invocation and shows or describes the proxy |
| Transactions | thinks every exception rolls back | knows the default | readOnly and rollbackFor explained precisely |
| Debugging approach | guesses | turns on SQL logging | SQL logs plus query counts in tests |
| Trade-offs | one fix for all | two fixes | chooses per use case |

## Round 5: SQL (60 minutes)
> **In one line:** ranking within groups, running totals and top-one-per-group with window functions.
>
> **Picture:** a leaderboard per sports house, plus a running score that grows match by match.

**Interviewer:** Rank products by revenue within each category (non-cancelled orders), showing the rank.

**You:** Aggregate revenue per product first, then a window function: `RANK() OVER (PARTITION BY category ORDER BY revenue DESC)`. Window functions run after GROUP BY, so I can use the aggregate inside the window.

```sql
-- db: shop
SELECT COALESCE(p.category, '(none)') AS category, p.name, -- category and product
       SUM(oi.qty * oi.unit_price_cents) / 100.0 AS revenue, -- per product
       RANK() OVER (PARTITION BY p.category ORDER BY SUM(oi.qty * oi.unit_price_cents) DESC) AS rnk -- rank inside the category
FROM order_items oi -- sold lines
JOIN orders o ON o.id = oi.order_id AND o.status <> 'cancelled' -- only real sales
JOIN products p ON p.id = oi.product_id -- product details
GROUP BY p.id -- one row per product
ORDER BY category, rnk; -- grouped and ranked
```

Output:

```text
category     name      revenue   rnk
-----------  --------  --------  ---
(none)       Lamp      1999.0    1
Electronics  Laptop    108000.0  1
Electronics  Monitor   45000.0   2
Electronics  Keyboard  4497.0    3
Electronics  Mouse     1947.0    4
Furniture    Chair     17000.0   1
Furniture    Desk      12000.0   2
Stationery   Notebook  1485.0    1
Stationery   Pen       700.0     2
```

**Interviewer:** Now a running total of spend per customer over time.

**You:** `SUM(...) OVER (PARTITION BY customer ORDER BY date ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW)`. I compute the order totals in a CTE first.

```sql
-- db: shop
WITH totals AS ( -- one row per non-cancelled order with its amount
  SELECT o.id, o.customer_id, o.order_date, SUM(oi.qty * oi.unit_price_cents) / 100.0 AS amount -- order total
  FROM orders o JOIN order_items oi ON oi.order_id = o.id -- orders with lines
  WHERE o.status <> 'cancelled' AND o.customer_id IS NOT NULL -- skip cancelled and guests
  GROUP BY o.id) -- per order
SELECT c.name, t.order_date, t.amount, -- each order
       SUM(t.amount) OVER (PARTITION BY t.customer_id ORDER BY t.order_date ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS running -- spend so far
FROM totals t JOIN customers c ON c.id = t.customer_id -- add names
WHERE c.name IN ('Asha', 'Ravi') -- two customers keep the output short
ORDER BY c.name, t.order_date; -- in time order
```

Output:

```text
name  order_date  amount   running
----  ----------  -------  -------
Asha  2025-08-01  55998.0  55998.0
Asha  2025-08-15  1390.0   57388.0
Asha  2025-12-01  2998.0   60386.0
Ravi  2025-08-03  1998.0   1998.0
Ravi  2025-10-05  495.0    2493.0
```

**Interviewer:** Last: the single most expensive item line per order (top 1 per group).

**You:** `ROW_NUMBER()` partitioned by order, ordered by line amount, and keep row 1. ROW_NUMBER gives exactly one row even with ties; RANK would keep ties.

```sql
-- db: shop
SELECT order_id, name, line_rupees -- the top line of each order
FROM (SELECT oi.order_id, p.name, oi.qty * oi.unit_price_cents / 100.0 AS line_rupees, -- each line
             ROW_NUMBER() OVER (PARTITION BY oi.order_id ORDER BY oi.qty * oi.unit_price_cents DESC, p.name) AS rn -- 1 = biggest line
      FROM order_items oi JOIN products p ON p.id = oi.product_id) -- lines with names
WHERE rn = 1 AND order_id <= 6 -- top line only, first six orders
ORDER BY order_id; -- by order
```

Output:

```text
order_id  name      line_rupees
--------  --------  -----------
1         Laptop    55000.0
2         Keyboard  1499.0
3         Notebook  990.0
4         Desk      12000.0
5         Chair     17000.0
6         Monitor   30000.0
```

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Window basics | cannot write OVER | writes it with help | PARTITION BY and ORDER BY used fluently |
| Aggregate plus window | errors | uses a subquery | knows windows run after GROUP BY |
| Frames | unknown | default frame | explicit ROWS frame and why |
| Ranking functions | confused | uses one | ROW_NUMBER versus RANK versus DENSE_RANK with ties |
| Structure | nested mess | subqueries | CTEs with clear names |

## Round 6: Behavioral (45 minutes)
> **In one line:** ownership beyond the job, a missed deadline handled well, and feedback.
>
> **Picture:** a relay runner who also checks the baton before the race starts.

**Interviewer:** Tell me about something you owned beyond your assigned work.

**You:** **Situation:** at [Company B] our nightly order-export job failed about twice a month and someone had to rerun it by hand. It was nobody's task. **Task:** I offered to fix it. **Action:** I collected six months of failures, found that 80 percent were timeouts to one partner API, added retries with backoff and made the export resumable from the last successful batch, and added an alert with a runbook link. **Result:** zero manual reruns in the following four months, and about [N] hours a month saved for the on-call engineer.

**Interviewer:** Tell me about a deadline you could not meet as planned.

**You:** **Situation:** a festival-sale feature had a fixed launch date, and two weeks before it we found the discount service could not handle the expected load. **Task:** I was the lead developer on the checkout side. **Action:** I listed the scope with the product manager and split it into must-have (correct prices at checkout) and nice-to-have (live "you save" badges on listings). We shipped the must-have with a precomputed price table and moved the badges to the next release. I told stakeholders a week ahead, not on launch day. **Result:** launch on time with no pricing incidents; badges followed two weeks later.

**Interviewer:** What is a piece of critical feedback you received?

**You:** My lead told me my pull requests were too big to review well. I started splitting work into small PRs with one purpose each, under about 300 lines, and writing a short "how to test" note. Review time dropped from days to hours, and I give the same advice to new joiners now.

**Interviewer:** Questions for me?

**You:** "How is on-call organised, and how many pages does the team get per week?" and "What would make someone in this role successful after six months?"

**Scoring rubric for this round** (score each signal 1, 3 or 5):

| Signal | 1: no hire | 3: lean hire | 5: strong hire |
|---|---|---|---|
| Ownership | only assigned work | helped when asked | spotted a problem, owned it end to end, measured the result |
| Prioritisation | worked overtime silently | cut scope late | cut scope early with stakeholders, protected correctness |
| Communication | surprised people | informed people | informed early with options |
| Growth | defensive about feedback | accepted it | changed a habit and can show the effect |
| Questions | none | generic | about on-call and success criteria |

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

**Bar for SDE-1:** 20 out of 30 or more with no round below 2; DSA and LLD must both be 3 or more.

A single round averaging below 2 is usually a "no hire" whatever the total, because loops look for a red flag as much as for strengths. Write down the lowest signal of the day and practise it before the next mock.

