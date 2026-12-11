# Backend Day 23: Spring Data JPA deep dive (fetch plans and the N+1 problem in every form, `JOIN FETCH`, entity graphs, batch fetching, paging with collections, the Cartesian-product trap, projections, bulk updates, optimistic and pessimistic locking, lock timeouts, deadlocks and `SKIP LOCKED`)

**Goal:**
- Look at any JPA screen or endpoint and say exactly how many SQL queries it sends and how many rows come back, before running it.
- Pick the right fetch plan for each use case: lazy plus batch fetching, `JOIN FETCH`, an entity graph or a DTO projection, and know the trap each one has.
- Stop two users from overwriting each other's changes with optimistic locking (`@Version`) and a retry, or with pessimistic locking (`SELECT ... FOR UPDATE`) and a timeout, and choose between them.
- Explain deadlocks, lock ordering and `SKIP LOCKED` job queues in an interview, with numbers.

**How this was verified, honestly:**
- **Spring Boot, Hibernate and a database server are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework`, `jakarta.persistence` or `org.hibernate` starts with `// not run`; it was written to match the Spring Data JPA reference ("JPA Query Methods", "Locking", "Entity Graphs", "Projections") and the Hibernate ORM 6/7 User Guide ("Fetching", "Batch fetching", "Locking") as I know them, and was not re-read online today.
- What *was* run with JDK 21 on 5 Dec 2026: six plain-Java models of the mechanisms, each counting queries and rows: lazy vs `JOIN FETCH` vs batch fetching, paging with a collection fetch vs two-step paging, the Cartesian product of two collections, optimistic locking with 8 real threads with and without retry, a real two-thread deadlock with a lock timeout and the lock-ordering fix, `FOR UPDATE` vs `SKIP LOCKED` for a job queue, and a bulk update leaving the persistence context stale. Every program's real output is pasted under it. Thread programs can print different conflict counts on your machine; the invariants (no lost updates, who the victim is) are the same.
- Builds on [Day 14](day-14-jpa-and-transactions.md) (persistence context, dirty checking, first look at N+1 and `@Version`) and [Day 4](day-04-transactions-and-isolation.md) (isolation levels).

---

## 1. Simple explanation
> **In one line:** JPA turns your object graph into SQL, and today is about controlling *how much* SQL it sends (fetch plans) and *what happens when two people change the same row* (locking).
>
> **Picture:** a library with a helpful clerk. If you ask "give me 100 books" and then, for each book, "and its author", the clerk walks to the shelves 101 times (N+1). Smarter: "give me the 100 books *with* their authors" (one trip) or "give me the authors of these 10 books at once" (one trip per 10). And when two readers want to correct the same catalogue card, the clerk either checks a version number on the card (optimistic) or hands out the card to one reader at a time (pessimistic).

Two big ideas:
1. **Fetching:** every relationship (`@ManyToOne`, `@OneToMany`, ...) has a *fetch type* (lazy or eager), but the *fetch plan* of a single query can override it: `JOIN FETCH`, an entity graph, batch fetching or a projection. The default plan is rarely right for a list screen.
2. **Locking:** the database protects single statements, but a read-modify-write that spans two statements (read stock, then write stock − 1) can lose updates. You protect it with a version check (optimistic) or a row lock (pessimistic).

## 2. Key definitions
> **In one line:** the words you'll use when reading SQL logs and discussing locks.
>
> **Picture:** the label on every drawer in the library's back office.

| Term | Meaning in plain words |
|---|---|
| Fetch type | The default for one relationship: `LAZY` (load when first touched) or `EAGER` (load with the owner). `@ManyToOne`/`@OneToOne` default to EAGER, `@OneToMany`/`@ManyToMany` to LAZY. |
| Fetch plan | What one specific query loads: decided by `JOIN FETCH`, entity graphs, batch size and projections. |
| N+1 problem | 1 query for N parents, then 1 more query per parent for its children: N+1 round trips. |
| Round trip | One request to the database and its answer; each costs network time (often 0.5–2 ms) even if the query is instant. |
| Lazy proxy | A stand-in object (a generated subclass) or a collection wrapper (`PersistentBag`, `PersistentSet`) that runs SQL the first time you touch it. |
| `JOIN FETCH` | JPQL that joins a relationship *and* fills it in the same query. |
| Entity graph | A named list of relationships to load for one query (`@EntityGraph(attributePaths = ...)`), without writing JPQL. |
| Batch fetching | When one lazy proxy initialises, Hibernate loads up to B others of the same kind with one `IN (...)` query. |
| Bag | Hibernate's name for a `List` collection with no order column: duplicates allowed, no index. |
| Cartesian product | Every row of one set paired with every row of another: 20 lines × 30 payments = 600 rows. |
| Projection | Reading only some columns into a DTO or interface instead of whole managed entities. |
| Persistence context | The per-transaction map of id → managed entity (first-level cache) from Day 14. |
| Bulk update | A JPQL/SQL `UPDATE`/`DELETE` that changes many rows at once and *bypasses* the persistence context. |
| Lost update | Two transactions read the same value, both write; the first write is silently overwritten. |
| Optimistic locking | Assume conflicts are rare: check a version on write (`WHERE version = ?`), fail if it changed. |
| Pessimistic locking | Lock the row when reading (`SELECT ... FOR UPDATE`) so others wait. |
| Lock timeout | How long a transaction waits for a row lock before giving up. |
| Deadlock | Two transactions each hold a lock the other needs; the database kills one (the *victim*). |
| `SKIP LOCKED` | "Give me matching rows, but skip ones someone else has locked"; perfect for job queues. |
| Open Session in View (OSIV) | Keeping the persistence context open until the web response is written, so lazy loading works in controllers and views. |

## 3. Fetch plans and locks in a real Spring Boot project (not run)
> **In one line:** the annotations and properties you will actually type, one per technique.
>
> **Picture:** the clerk's order forms: "with authors", "authors in batches", "just titles", "lock this card".

```java
// not run: needs Spring Boot, Spring Data JPA and Hibernate
@Entity
public class PurchaseOrder {                                                  // the parent
    @Id @GeneratedValue Long id;                                              // primary key
    @Version Long version;                                                    // optimistic lock column, Hibernate increments it on every update
    @ManyToOne(fetch = FetchType.LAZY) Customer customer;                     // override the EAGER default: always do this
    @OneToMany(mappedBy = "order") @BatchSize(size = 50)                      // lazy by default; load 50 orders' lines per query
    Set<OrderLine> lines = new HashSet<>();                                   // a Set, not a List, if you may fetch two collections
    @OneToMany(mappedBy = "order") Set<Payment> payments = new HashSet<>();   // second collection
}

public interface OrderRepository extends JpaRepository<PurchaseOrder, Long> {
    @Query("select distinct o from PurchaseOrder o join fetch o.lines where o.customer.id = :cid") // one query, lines filled
    List<PurchaseOrder> findWithLines(Long cid);

    @EntityGraph(attributePaths = { "customer", "lines" })                     // same idea without JPQL (type FETCH by default)
    List<PurchaseOrder> findByStatus(String status);

    @Query("select o.id from PurchaseOrder o where o.status = :s order by o.id") // step 1 of paging: ids only
    Page<Long> findIdsByStatus(String s, Pageable page);
    @Query("select distinct o from PurchaseOrder o join fetch o.lines where o.id in :ids order by o.id") // step 2: children for those ids
    List<PurchaseOrder> findWithLinesByIds(List<Long> ids);

    record OrderSummary(Long id, String customerName, long lineCount) {}       // a DTO projection
    @Query("select new com.shop.OrderRepository.OrderSummary(o.id, c.name, count(l)) " +
           "from PurchaseOrder o join o.customer c left join o.lines l group by o.id, c.name")
    List<OrderSummary> summaries();                                           // no entities, no dirty checking, no lazy traps

    @Modifying(clearAutomatically = true, flushAutomatically = true)          // flush pending changes, then clear the stale context
    @Query("update Product p set p.price = p.price * 1.1 where p.category = :c")
    int raisePrices(String c);

    @Lock(LockModeType.PESSIMISTIC_WRITE)                                     // SELECT ... FOR UPDATE
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000")) // wait at most 3 s (dialect permitting)
    Optional<Account> findForUpdateById(Long id);
}

@Service
class StockService {
    @Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 3) // retry OUTSIDE the transaction
    @Transactional                                                            // each attempt gets a fresh transaction and a fresh read
    public void buy(long productId) {
        Product p = products.findById(productId).orElseThrow();               // SELECT ... (reads version 7)
        if (p.getStock() == 0) throw new SoldOutException();                  // business rule
        p.setStock(p.getStock() - 1);                                         // dirty checking: UPDATE ... SET stock=?, version=8 WHERE id=? AND version=7
    }
}
```

```properties
# not run: application.properties
spring.jpa.open-in-view=false                                               # Boot's default is true (with a startup warning); turn it off
spring.jpa.properties.hibernate.default_batch_fetch_size=50                 # batch fetching for every lazy association
spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch=true # make the in-memory paging trap an error
spring.jpa.properties.hibernate.generate_statistics=true                    # logs query counts per session (dev only)
logging.level.org.hibernate.SQL=debug                                       # see every statement
```

Two rules hide in that snippet:
- `@Retryable` must wrap the `@Transactional` method from **outside** (a different proxy order or a caller bean); retrying *inside* a failed transaction reuses the stale entity and a rollback-only transaction.
- `distinct` in `join fetch` queries: in Hibernate 6+ the parent de-duplication happens automatically in memory, so `distinct` is no longer needed for that; it's harmless and still documents intent.

## 4. How it works inside: counting queries for four fetch plans
> **In one line:** lazy = 1 + N queries, `JOIN FETCH` = 1 query with one row per child, batch fetching = 1 + ⌈N / B⌉ queries; paging a collection fetch reads *everything* and slices in memory.
>
> **Picture:** 100 shopping trips for 100 items, one trip with a huge trolley, or 10 trips with a basket that holds 10.

How a lazy collection works inside Hibernate: the field holds a `PersistentSet`/`PersistentBag` wrapper. Its methods (`size()`, `iterator()`, ...) first call `initialize()`, which, if the session is still open, runs `select ... from order_lines where order_id = ?`, fills the wrapper and marks it initialised. If the session is closed you get `LazyInitializationException`. With batch fetching, `initialize()` looks in the persistence context for up to B−1 *other uninitialised* collections of the same role and loads all of them with one `where order_id in (?, ?, ...)`.

The model below has 100 orders with 3 lines each and counts round trips and rows exactly as those strategies would.

```java
import java.util.*;                                                          // lists and maps

public class FetchPlans {                                                    // N+1, JOIN FETCH, batch fetching and paging, counted
    record OrderRow(long id, String customer) {}                             // a row of the orders table
    record LineRow(long id, long orderId, String product) {}                 // a row of the order_lines table

    static final List<OrderRow> ORDERS = new ArrayList<>();                  // the "database"
    static final List<LineRow> LINES = new ArrayList<>();                    // child table
    static int queries = 0, rowsRead = 0;                                    // what the database did

    static List<LineRow> linesWhereOrderIn(Collection<Long> ids) {           // SELECT * FROM order_lines WHERE order_id IN (...)
        queries++;                                                           // one round trip
        List<LineRow> out = new ArrayList<>();                               // result rows
        for (LineRow l : LINES) if (ids.contains(l.orderId())) out.add(l);   // filter
        rowsRead += out.size(); return out;                                  // count rows sent back
    }
    static List<OrderRow> allOrders() { queries++; rowsRead += ORDERS.size(); return ORDERS; } // SELECT * FROM orders

    static void reset() { queries = 0; rowsRead = 0; }                       // new experiment

    // 1) lazy collection: each order's lines load on first touch -> 1 + N queries
    static int lazy() {                                                      // returns total lines seen
        reset(); int total = 0;                                              // counters
        for (OrderRow o : allOrders())                                       // query 1
            total += linesWhereOrderIn(List.of(o.id())).size();              // queries 2..N+1 (the proxy initialises)
        return total;                                                        // business result
    }
    // 2) JOIN FETCH: one query, one row per (order, line); parents repeat
    static int joinFetch() {                                                 // SELECT o, l FROM orders o JOIN lines l
        reset(); queries++;                                                  // a single round trip
        Map<Long, List<LineRow>> byOrder = new LinkedHashMap<>();            // de-duplicate parents in memory
        for (OrderRow o : ORDERS) for (LineRow l : LINES)                    // the join
            if (l.orderId() == o.id()) { rowsRead++; byOrder.computeIfAbsent(o.id(), k -> new ArrayList<>()).add(l); } // one row per pair
        int total = 0; for (List<LineRow> ls : byOrder.values()) total += ls.size(); // business result
        return total;                                                        // same answer as lazy()
    }
    // 3) batch fetching (@BatchSize / default_batch_fetch_size = B): 1 + ceil(N / B) queries
    static int batch(int b) {                                                // B ids per IN list
        reset(); List<OrderRow> os = allOrders(); int total = 0;             // query 1
        for (int i = 0; i < os.size(); i += b) {                             // one query per chunk of B parents
            List<Long> ids = new ArrayList<>();                              // the IN list
            for (int j = i; j < Math.min(i + b, os.size()); j++) ids.add(os.get(j).id()); // chunk
            total += linesWhereOrderIn(ids).size();                          // one round trip for the whole chunk
        }
        return total;                                                        // business result
    }
    // 4) paging with a collection fetch: Hibernate must read ALL joined rows, then slice in memory
    static List<Long> pageWithFetchJoin(int page, int size) {                // what HHH90003004 warns about
        reset(); queries++;                                                  // one query with no LIMIT
        LinkedHashSet<Long> parents = new LinkedHashSet<>();                 // distinct orders, in order
        for (OrderRow o : ORDERS) for (LineRow l : LINES) if (l.orderId() == o.id()) { rowsRead++; parents.add(o.id()); } // every row comes back
        return new ArrayList<>(parents).subList(page * size, Math.min(parents.size(), (page + 1) * size)); // sliced in memory
    }
    // 5) the fix: page the parent ids with LIMIT, then fetch only those parents' lines
    static List<Long> pageTwoStep(int page, int size) {                      // ids first, then children
        reset(); queries++;                                                  // SELECT id FROM orders ORDER BY id LIMIT ? OFFSET ?
        List<Long> ids = new ArrayList<>();                                  // page of ids
        for (int i = page * size; i < Math.min(ORDERS.size(), (page + 1) * size); i++) ids.add(ORDERS.get(i).id()); // LIMIT/OFFSET
        rowsRead += ids.size(); linesWhereOrderIn(ids);                      // second query: lines for those ids only
        return ids;                                                          // same page as above
    }

    public static void main(String[] args) {                                 // the experiment
        for (long o = 1; o <= 100; o++) {                                    // 100 orders
            ORDERS.add(new OrderRow(o, "c" + o));                            // parent
            for (int k = 0; k < 3; k++) LINES.add(new LineRow(o * 10 + k, o, "p" + k)); // 3 lines each
        }
        System.out.println("lazy        lines=" + lazy() + " queries=" + queries + " rows=" + rowsRead);
        System.out.println("join fetch  lines=" + joinFetch() + " queries=" + queries + " rows=" + rowsRead);
        System.out.println("batch 10    lines=" + batch(10) + " queries=" + queries + " rows=" + rowsRead);
        System.out.println("batch 16    lines=" + batch(16) + " queries=" + queries + " rows=" + rowsRead);
        System.out.println("page 2 fetch-join " + pageWithFetchJoin(2, 5) + " queries=" + queries + " rows=" + rowsRead);
        System.out.println("page 2 two-step   " + pageTwoStep(2, 5) + " queries=" + queries + " rows=" + rowsRead);
    }
}
```

Real output (JDK 21):

```text
lazy        lines=300 queries=101 rows=400
join fetch  lines=300 queries=1 rows=300
batch 10    lines=300 queries=11 rows=400
batch 16    lines=300 queries=8 rows=400
page 2 fetch-join [11, 12, 13, 14, 15] queries=1 rows=300
page 2 two-step   [11, 12, 13, 14, 15] queries=2 rows=20
```

**Dry run (batch 16):**

| Step | SQL | Queries so far | Rows so far |
|---|---|---|---|
| 1 | `select * from orders` | 1 | 100 |
| 2 | first touch of order 1's lines → `in (1..16)` | 2 | 148 |
| 3 | touch order 17 → `in (17..32)` | 3 | 196 |
| ... | 6 chunks of 16, then one of 4 (`97..100`) | 8 | 400 |

⌈100 / 16⌉ = 7 chunk queries + 1 = **8**. With B = 10 it's 10 + 1 = **11**. Lazy without batching is 100 + 1 = **101**.

**Time and space:** with round trip time r, lazy costs about (N + 1)·r; batch costs (⌈N/B⌉ + 1)·r; `JOIN FETCH` costs 1·r but sends N × children rows, each repeating the parent's columns. Memory is the same for all three (the entities end up loaded); the difference is round trips and duplicated bytes.

**Paging:** `JOIN FETCH` plus `Pageable` can't use SQL `LIMIT` (a limit would cut through one order's lines), so Hibernate fetches all 300 rows and slices the page in memory, logging *HHH90003004: firstResult/maxResults specified with collection fetch; applying in memory*. On a table with a million orders this is an outage. The two-step version reads 5 ids, then 15 lines: 20 rows instead of 300.

## 5. Choosing a fetch plan
> **In one line:** default every relationship to LAZY, set a global batch size, and pick `JOIN FETCH`/entity graph or a projection per use case.
>
> **Picture:** a set menu by default, and you order extras per table.

| Use case | Best plan | Why | Trap |
|---|---|---|---|
| Load one aggregate to change it (order + lines) | `JOIN FETCH` or entity graph | one query, managed entities for dirty checking | fetching two collections |
| List screen with paging | two-step: page ids, then fetch | real `LIMIT` in SQL | forgetting `order by` in both steps |
| Read-only report or API listing | DTO projection | only needed columns, no persistence-context cost | projections can't be modified and saved |
| Many parents, children sometimes touched | lazy + `default_batch_fetch_size` | safety net: 1 + ⌈N/B⌉ | still several queries; not a substitute for a plan |
| `@ManyToOne` always needed (order → customer) | `JOIN FETCH` / graph | joins are cheap for to-one | EAGER default triggers N+1 on JPQL queries |

**Why EAGER to-one still causes N+1:** `em.find()` can join an EAGER association, but a JPQL query like `select o from PurchaseOrder o` is translated literally; afterwards Hibernate must honour EAGER, so it issues one extra select per distinct customer. That's why the snippet sets `fetch = LAZY` on every `@ManyToOne` and fetches explicitly.

**`@EntityGraph` types:** `FETCH` (Spring Data's default): listed attributes are eager, everything else is treated as lazy. `LOAD`: listed attributes eager, the rest keep their mapped fetch type.

## 6. Two collections at once: the Cartesian product and `MultipleBagFetchException`
> **In one line:** joining two child collections in one query returns lines × payments rows per order, so never `JOIN FETCH` two collections; Hibernate even refuses for two `List`s ("cannot simultaneously fetch multiple bags").
>
> **Picture:** writing every shirt with every pair of trousers on a list just to know which shirts and trousers you own.

```java
import java.util.*;                                                          // lists, sets

public class CartesianBags {                                                 // why fetching two collections at once explodes
    public static void main(String[] args) {                                 // one order, 4 lines, 3 payments
        List<String> lines = List.of("L1", "L2", "L3", "L4");                // first child collection
        List<String> payments = List.of("P1", "P2", "P3");                   // second child collection
        int rows = 0;                                                        // rows the SQL join returns
        List<String> bagLines = new ArrayList<>(), bagPays = new ArrayList<>(); // List = "bag": keeps duplicates
        Set<String> setLines = new LinkedHashSet<>(), setPays = new LinkedHashSet<>(); // Set de-duplicates
        for (String l : lines) for (String p : payments) {                   // o JOIN lines JOIN payments = every pair
            rows++;                                                          // one result row per pair
            bagLines.add(l); bagPays.add(p);                                 // what a naive List mapping would build
            setLines.add(l); setPays.add(p);                                 // what a Set mapping builds
        }
        System.out.println("rows returned = " + rows + " (4 x 3)");
        System.out.println("List lines = " + bagLines.size() + " " + bagLines);
        System.out.println("Set  lines = " + setLines.size() + " " + setLines);
        System.out.println("Set  pays  = " + setPays.size() + " " + setPays);
        int big = 0; for (int i = 0; i < 50; i++) big += 20 * 30;            // 50 orders, 20 lines, 30 payments each
        System.out.println("50 orders x 20 lines x 30 payments -> rows = " + big + " instead of " + (50 * (20 + 30)));
    }
}
```

Real output (JDK 21):

```text
rows returned = 12 (4 x 3)
List lines = 12 [L1, L1, L1, L2, L2, L2, L3, L3, L3, L4, L4, L4]
Set  lines = 4 [L1, L2, L3, L4]
Set  pays  = 3 [P1, P2, P3]
50 orders x 20 lines x 30 payments -> rows = 30000 instead of 2500
```

With `List` (a bag) each line appears 3 times because Hibernate can't tell duplicates from real repeats, so it throws `MultipleBagFetchException` rather than return wrong data. With `Set` it de-duplicates, so the *objects* look right, but the database still sent 12 rows, and the explosion grows multiplicatively: 50 orders × 20 lines × 30 payments = 30,000 rows instead of 2,500.

**Fix:** fetch one collection with `JOIN FETCH`, then the second in a separate query for the same ids (Hibernate puts both into the same managed entities), or rely on batch fetching for the second. Two queries, 50 × 20 + 50 × 30 = 2,500 rows.

## 7. Projections and bulk updates
> **In one line:** read-only screens should read DTOs, and bulk `UPDATE`s go straight to the database, so the persistence context must be cleared afterwards.
>
> **Picture:** a photocopy of the page you need instead of borrowing the whole book; and if someone repaints the shelves overnight, your photo of them is out of date.

Projections: interface-based (`interface OrderView { Long getId(); String getCustomerName(); }`) or class/record-based (`select new ...`). Spring Data builds a proxy or calls the constructor; the result isn't managed, so there are no lazy loads, no dirty checking and no flush cost. Choose this for list APIs and exports.

Bulk updates: `@Modifying @Query("update ...")` runs one SQL statement. Managed entities already in the persistence context don't know about it:

```java
import java.util.*;                                                          // maps

public class BulkUpdateStale {                                               // @Modifying bulk updates skip the persistence context
    static final Map<Long, Integer> DB = new HashMap<>(Map.of(1L, 100));     // product 1 costs 100 in the database
    static final Map<Long, int[]> CONTEXT = new HashMap<>();                 // the persistence context: id -> managed entity (price)
    static int find(long id) { return CONTEXT.computeIfAbsent(id, k -> new int[] { DB.get(k) })[0]; } // em.find: context first, DB on miss
    static int bulkRaise(int pct, boolean clearAutomatically) {             // UPDATE Product p SET p.price = p.price * ...
        int n = 0; for (Map.Entry<Long, Integer> e : DB.entrySet()) { e.setValue(e.getValue() * (100 + pct) / 100); n++; } // straight to SQL
        if (clearAutomatically) CONTEXT.clear();                             // @Modifying(clearAutomatically = true)
        return n;                                                            // rows updated
    }
    public static void main(String[] args) {
        System.out.println("before: " + find(1));                            // loads 100 into the context
        bulkRaise(10, false);                                                // DB is now 110
        System.out.println("after bulk, same tx, no clear: " + find(1) + " (database has " + DB.get(1L) + ")"); // stale!
        CONTEXT.clear(); DB.put(1L, 100);                                    // start again
        find(1); bulkRaise(10, true);                                        // this time clear the context
        System.out.println("after bulk, clearAutomatically: " + find(1));    // fresh read
    }
}
```

Real output (JDK 21):

```text
before: 100
after bulk, same tx, no clear: 100 (database has 110)
after bulk, clearAutomatically: 110
```

- `clearAutomatically = true` clears the context after the update (any unflushed changes are lost, so...)
- `flushAutomatically = true` flushes pending changes *before* the update.
- A bulk update also doesn't increment `@Version` unless you write `set p.version = p.version + 1` (or use `update versioned` in HQL), and it skips entity lifecycle callbacks (`@PreUpdate`) and cascades.

## 8. Lost updates and optimistic locking
> **In one line:** add a `@Version` column; every update becomes `UPDATE ... WHERE id = ? AND version = ?`, and 0 updated rows means someone else won, so you retry with a fresh read.
>
> **Picture:** a shared notebook with a page number stamp; you write only if the stamp is still the one you saw.

Inside Hibernate: at flush, the dirty entity's `UPDATE` includes `version = version + 1` in `SET` and `version = ?` (the value read) in `WHERE`. If the JDBC update count is 0, Hibernate throws `StaleObjectStateException`, which JPA wraps as `OptimisticLockException` and Spring translates to `ObjectOptimisticLockingFailureException`. The whole transaction is rolled back.

The model: 300 items in stock, 8 threads each try 50 purchases (400 attempts). Every write is a compare-and-set on the version.

```java
import java.util.concurrent.*;                                               // threads and latches
import java.util.concurrent.atomic.*;                                        // counters

public class OptimisticRetry {                                               // @Version: UPDATE ... WHERE version = ?, plus a retry loop
    static final class Row { int stock; int version; }                       // one product row
    static final Row ROW = new Row();                                        // the "database" row
    static final AtomicInteger conflicts = new AtomicInteger();              // how many times version check failed

    static synchronized int[] select() { return new int[] { ROW.stock, ROW.version }; } // SELECT stock, version (a snapshot)
    static synchronized int update(int newStock, int expectedVersion) {      // UPDATE p SET stock=?, version=version+1 WHERE id=? AND version=?
        if (ROW.version != expectedVersion) return 0;                        // someone committed first: 0 rows updated
        ROW.stock = newStock; ROW.version++; return 1;                       // 1 row updated
    }
    static boolean buyOnce(boolean retry) {                                  // one "transaction" that buys 1 item
        for (int attempt = 1; ; attempt++) {                                 // retry loop (what @Retryable would do)
            int[] snap = select();                                           // read stock and version
            if (snap[0] == 0) return false;                                  // sold out
            Thread.yield();                                                  // widen the race window
            if (update(snap[0] - 1, snap[1]) == 1) return true;              // success
            conflicts.incrementAndGet();                                     // ObjectOptimisticLockingFailureException in Spring
            if (!retry || attempt == 5) return false;                        // give up
        }
    }
    static void run(boolean retry) throws Exception {                        // 8 buyers x 50 attempts on 300 items
        ROW.stock = 300; ROW.version = 0; conflicts.set(0);                  // reset
        AtomicInteger sold = new AtomicInteger();                            // successful purchases
        ExecutorService pool = Executors.newFixedThreadPool(8); CountDownLatch go = new CountDownLatch(1); // start together
        for (int t = 0; t < 8; t++) pool.submit(() -> { go.await(); for (int i = 0; i < 50; i++) if (buyOnce(retry)) sold.incrementAndGet(); return null; });
        go.countDown(); pool.shutdown(); pool.awaitTermination(30, TimeUnit.SECONDS); // wait for all buyers
        System.out.println((retry ? "with retry   " : "no retry     ") + "sold=" + sold + " stock=" + ROW.stock
            + " sold+stock=" + (sold.get() + ROW.stock) + " lostUpdates=" + (sold.get() + ROW.stock != 300) + " conflicts>0=" + (conflicts.get() > 0));
    }
    public static void main(String[] args) throws Exception { run(false); run(true); } // compare
}
```

Real output (JDK 21):

```text
no retry     sold=300 stock=0 sold+stock=300 lostUpdates=false conflicts>0=true
with retry   sold=300 stock=0 sold+stock=300 lostUpdates=false conflicts>0=true
```

- **No retry:** no lost update (sold + stock is always 300), but many buyers get an error even though stock was available.
- **With retry (max 5 attempts):** all 300 items sold, stock 0, conflicts happened but were absorbed.
- Without `@Version` at all, both writers would succeed and `sold + stock` would exceed 300: that's the lost update.

**Equivalent simple code** of what the version check does, and its cost:

```java
// the essence of a versioned update: O(1) per row, no lock held between read and write
int rows = jdbc.update("update product set stock = ?, version = version + 1 where id = ? and version = ?", newStock, id, readVersion);
if (rows == 0) throw new OptimisticLockException();                          // someone committed in between
```

**When optimistic is right:** conflicts are rare (edit a profile, update an order), transactions may span user think-time (the version travels in the form or in an `If-Match` ETag, Day 15). **When it's wrong:** a hot row everyone updates at once (flash-sale stock): retries pile up; use a pessimistic lock, an atomic `UPDATE stock = stock - 1 WHERE stock > 0`, or a queue.

## 9. Pessimistic locking, lock timeouts and deadlocks
> **In one line:** `PESSIMISTIC_WRITE` becomes `SELECT ... FOR UPDATE`; others wait until you commit, up to a timeout; two transactions locking rows in opposite order deadlock, and the fix is a global lock order.
>
> **Picture:** two people in a narrow corridor, each waiting for the other to step back; agree that the person going north always steps aside.

| JPA lock mode | Typical SQL (PostgreSQL / MySQL) | Meaning |
|---|---|---|
| `PESSIMISTIC_READ` | `FOR SHARE` / `FOR SHARE` (`LOCK IN SHARE MODE` in older MySQL) | others may read-lock, nobody may write |
| `PESSIMISTIC_WRITE` | `FOR UPDATE` | exclusive: others wait to lock or write |
| `PESSIMISTIC_FORCE_INCREMENT` | `FOR UPDATE` + version increment | lock and bump `@Version` |
| `OPTIMISTIC_FORCE_INCREMENT` | none at read, version bump at commit | mark the aggregate changed even if only children changed |

Lock timeouts: the JPA hint `jakarta.persistence.lock.timeout` (ms) maps to `FOR UPDATE NOWAIT` for 0, `SKIP LOCKED` for −2 in Hibernate, and otherwise to the dialect's wait clause where one exists (Oracle `FOR UPDATE WAIT n`). PostgreSQL and MySQL have no per-statement wait time, so check what your dialect does with the hint and set it at session level if needed: PostgreSQL `SET LOCAL lock_timeout = '3s'` (default 0 = wait forever), MySQL InnoDB `innodb_lock_wait_timeout` (default 50 s). Databases also detect deadlock cycles themselves and abort one transaction (PostgreSQL after `deadlock_timeout`, 1 s by default; InnoDB immediately). In Spring you see `PessimisticLockingFailureException` / `CannotAcquireLockException`.

The model uses one `ReentrantLock` per account row and `tryLock(timeout)` as the lock wait; a latch makes both transactions hold their first row before asking for the second, so the deadlock really happens every run.

```java
import java.util.*;                                                          // maps
import java.util.concurrent.*;                                               // latches, executors
import java.util.concurrent.locks.*;                                         // ReentrantLock = a row lock

public class DeadlockOrdering {                                              // SELECT ... FOR UPDATE on two rows in opposite order
    static final Map<String, ReentrantLock> ROW_LOCKS = Map.of("A", new ReentrantLock(), "B", new ReentrantLock()); // one lock per account row

    static String transfer(String name, String first, String second, long waitMs, CountDownLatch bothHoldFirst) throws Exception {
        ReentrantLock l1 = ROW_LOCKS.get(first), l2 = ROW_LOCKS.get(second);    // the two rows
        l1.lock();                                                           // FOR UPDATE on the first row
        try {
            if (bothHoldFirst != null) { bothHoldFirst.countDown(); bothHoldFirst.await(); } // make sure the other side also holds its first row
            if (!l2.tryLock(waitMs, TimeUnit.MILLISECONDS))                  // innodb_lock_wait_timeout / lock_timeout
                return name + " ROLLED BACK: waited " + waitMs + "ms for row " + second; // the victim
            try { return name + " committed (locked " + first + " then " + second + ")"; } finally { l2.unlock(); } // got both rows
        } finally { l1.unlock(); }                                           // commit/rollback releases locks
    }
    static void round(String title, String[] t1, String[] t2) throws Exception { // run two transfers at the same time
        CountDownLatch latch = t1[0].equals(t2[0]) ? null : new CountDownLatch(2); // only force overlap when the first rows differ
        ExecutorService pool = Executors.newFixedThreadPool(2);              // two transactions
        Future<String> f1 = pool.submit(() -> transfer("T1", t1[0], t1[1], 2000, latch)); // patient
        Future<String> f2 = pool.submit(() -> transfer("T2", t2[0], t2[1], 200, latch));  // impatient: becomes the victim
        String r1 = f1.get(), r2 = f2.get(); pool.shutdown();                // results
        System.out.println(title); System.out.println("  " + r1); System.out.println("  " + r2);
    }
    static String[] ordered(String a, String b) { return a.compareTo(b) < 0 ? new String[] { a, b } : new String[] { b, a }; } // lock in id order
    public static void main(String[] args) throws Exception {
        round("opposite order (A->B and B->A):", new String[] { "A", "B" }, new String[] { "B", "A" }); // classic deadlock
        round("fixed: always lock the smaller id first:", ordered("A", "B"), ordered("B", "A"));       // no cycle possible
    }
}
```

Real output (JDK 21):

```text
opposite order (A->B and B->A):
  T1 committed (locked A then B)
  T2 ROLLED BACK: waited 200ms for row A
fixed: always lock the smaller id first:
  T1 committed (locked A then B)
  T2 committed (locked A then B)
```

**Dry run:**

| Time | T1 (A→B, waits 2000 ms) | T2 (B→A, waits 200 ms) |
|---|---|---|
| t0 | locks A | locks B |
| t1 | asks for B (held by T2) | asks for A (held by T1) |
| t0+200 ms | still waiting | gives up, rolls back, releases B |
| next | gets B, commits | (Spring retries or returns 409/503) |

**Fix:** sort the ids and lock in that order (`select ... where id in (:a, :b) order by id for update`). A cycle needs someone to hold a "bigger" lock while waiting for a "smaller" one, which ordering makes impossible.

## 10. `SKIP LOCKED`: many workers on one job table
> **In one line:** `SELECT ... FOR UPDATE SKIP LOCKED LIMIT n` lets each worker grab different rows instantly instead of queueing behind the first worker.
>
> **Picture:** a buffet where you skip the dish someone is serving themselves instead of waiting behind them.

```java
import java.util.*;                                                          // lists and sets

public class SkipLocked {                                                    // a job table polled by 3 workers at once
    public static void main(String[] args) {
        List<Integer> jobs = new ArrayList<>(); for (int i = 1; i <= 9; i++) jobs.add(i); // 9 pending jobs, ordered by id
        Set<Integer> locked = new HashSet<>();                               // rows locked by open transactions
        String[] workers = { "W1", "W2", "W3" };                             // they poll at the same moment
        System.out.println("FOR UPDATE (no SKIP LOCKED), LIMIT 3:");
        for (String w : workers) {                                           // each worker in turn
            List<Integer> got = new ArrayList<>();                           // rows it gets
            for (int j : jobs) { if (got.size() == 3) break; if (locked.contains(j)) { got = null; break; } got.add(j); } // hits a locked row: waits
            if (got == null) System.out.println("  " + w + " BLOCKS on job 1, waiting for W1 to commit");
            else { locked.addAll(got); System.out.println("  " + w + " locks " + got); }
        }
        locked.clear();                                                      // new experiment
        System.out.println("FOR UPDATE SKIP LOCKED, LIMIT 3:");
        for (String w : workers) {                                           // each worker in turn
            List<Integer> got = new ArrayList<>();                           // rows it gets
            for (int j : jobs) { if (got.size() == 3) break; if (!locked.contains(j)) got.add(j); } // locked rows are skipped, not waited for
            locked.addAll(got); System.out.println("  " + w + " locks " + got);
        }
    }
}
```

Real output (JDK 21):

```text
FOR UPDATE (no SKIP LOCKED), LIMIT 3:
  W1 locks [1, 2, 3]
  W2 BLOCKS on job 1, waiting for W1 to commit
  W3 BLOCKS on job 1, waiting for W1 to commit
FOR UPDATE SKIP LOCKED, LIMIT 3:
  W1 locks [1, 2, 3]
  W2 locks [4, 5, 6]
  W3 locks [7, 8, 9]
```

In Spring Data: `@Lock(PESSIMISTIC_WRITE)` plus `@QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))` on a query with a `Limit`/`Pageable`, or a native query `... for update skip locked`. Supported by PostgreSQL 9.5+, MySQL 8.0+, Oracle. Use it for outbox relays (Day 20), email queues and schedulers (Day 19). It is deliberately *inconsistent* (you don't see locked rows), which is fine for a queue and wrong for a report.

## 11. Open Session in View and other production corners
> **In one line:** OSIV hides N+1 queries in your JSON serializer and holds a connection for the whole request, so turn it off and fetch what the response needs inside the service.
>
> **Picture:** leaving the library door open while you read at home, so the clerk can't go to lunch.

- Boot enables `spring.jpa.open-in-view` by default and logs a warning. With it on, Jackson serialising `order.getLines()` in the controller triggers lazy loads after the service returned, and the DB connection is held until the response is written. With it off, you get `LazyInitializationException`, which tells you to fix the fetch plan.
- `@Transactional(readOnly = true)` on read services: Spring sets the JDBC connection read-only and Hibernate sets flush mode to MANUAL and can skip dirty-checking snapshots, saving memory and CPU on big reads.
- Large reads: stream with `Stream<T>` + `@QueryHints(HINT_FETCH_SIZE)` inside a transaction, and `em.clear()` (or `detach`) every few thousand entities so the persistence context doesn't grow without bound.
- `saveAll` and inserts: `GenerationType.IDENTITY` disables JDBC insert batching in Hibernate (it needs each id right away); use `SEQUENCE` with `allocationSize` and `hibernate.jdbc.batch_size` for bulk inserts.
- `equals`/`hashCode` on entities: never include lazy collections; base it on a business key or the id with care (a new entity has no id yet).
- Second-level cache (Ehcache/JCache, region per entity) and query cache: helpful for read-mostly reference data; dangerous with bulk updates from other apps.

## 12. Common mistakes
> **In one line:** almost every JPA incident is one of these.
>
> **Picture:** the pothole map of the road you drive every day.

1. Leaving `@ManyToOne` EAGER and getting one extra query per distinct parent on every JPQL list query.
2. `JOIN FETCH` + `Pageable`: in-memory paging of the whole table (HHH90003004).
3. `JOIN FETCH` of two collections: `MultipleBagFetchException` with `List`, a silent Cartesian product with `Set`.
4. Relying on OSIV, so N+1 queries run during JSON serialisation and the connection pool drains (Day 22's pool math).
5. Bulk `@Modifying` update followed by reading stale managed entities; forgetting that bulk updates don't bump `@Version`.
6. Catching `OptimisticLockException` *inside* the transaction and continuing; the transaction is already marked rollback-only.
7. `@Retryable` placed so that the retry happens inside the same transaction.
8. Using optimistic locking on a hot counter; thousands of retries per second.
9. Pessimistic locks with no timeout; a stuck transaction freezes every request for that row (MySQL waits 50 s by default).
10. Locking rows in request order (A then B, B then A) and getting deadlocks under load.
11. Treating `findAll()` as cheap on a table that grows; always page or stream.
12. `GenerationType.IDENTITY` for bulk inserts and wondering why batching doesn't happen.

## 13. Every-corner checklist
> **In one line:** run through this before saying an endpoint's persistence is done.
>
> **Picture:** a pilot's pre-flight list.

- [ ] SQL logging or statistics on in a test: I know the exact query count for this endpoint with 1, 10 and 1000 rows.
- [ ] Every to-one association is LAZY; the use case fetches what it needs explicitly.
- [ ] `default_batch_fetch_size` set (e.g. 16–100) as a safety net.
- [ ] No `JOIN FETCH` of two collections; no collection fetch with paging (`fail_on_pagination_over_collection_fetch=true`).
- [ ] List and export endpoints use projections.
- [ ] OSIV off; DTOs built inside the transaction.
- [ ] Aggregates edited by users have `@Version`; conflicts return 409 (or retry when safe).
- [ ] Hot rows: atomic SQL update, pessimistic lock with timeout, or a queue.
- [ ] Multi-row locks taken in a fixed order; lock timeout set.
- [ ] Job tables use `SKIP LOCKED`.
- [ ] Bulk updates clear the context and handle versions and callbacks consciously.
- [ ] A test asserts the query count (e.g. Hibernate `Statistics.getPrepareStatementCount()`), so N+1 can't come back silently.

## 14. Interview questions with answers
> **In one line:** short, precise answers with a number in them.
>
> **Picture:** flash cards you can say in 30 seconds each.

1. **What is the N+1 problem and how do you detect it?** One query for N parents and one per parent for a lazy relationship. Detect it with SQL logs or Hibernate statistics in a test that loads, say, 50 rows and asserts the statement count.
2. **Three ways to fix N+1?** `JOIN FETCH`/entity graph (1 query), batch fetching (1 + ⌈N/B⌉), DTO projection (1 query, no entities).
3. **Why is `JOIN FETCH` with pagination dangerous?** SQL `LIMIT` can't apply to parents when rows are parent × child, so Hibernate loads everything and pages in memory. Page ids first, then fetch.
4. **What is `MultipleBagFetchException`?** Hibernate refusing to fetch two `List` collections in one query, because the Cartesian product would duplicate elements. Fetch one per query or use `Set` (still a big product).
5. **FETCH vs LOAD entity graph?** FETCH: only the graph's attributes are eager. LOAD: graph attributes eager, others keep their mapping default.
6. **How does `@Version` work?** Update adds `version = version + 1` and `where version = ?`; zero rows updated → `OptimisticLockException`, rolled back.
7. **Optimistic vs pessimistic?** Optimistic: no locks, conflicts detected at commit, best for rare conflicts and long user think-time. Pessimistic: row lock at read, others wait, best for short hot transactions.
8. **How do you avoid deadlocks?** Lock in a consistent order, keep transactions short, set lock timeouts, and retry the victim.
9. **What does `SKIP LOCKED` do and when would you use it?** Returns only rows not locked by others; worker queues and outbox relays.
10. **Why turn off OSIV?** It hides lazy loads in the view layer and holds a connection per request until the response is written.
11. **What's wrong with a bulk update in the middle of a transaction?** The persistence context still holds old values; clear it (and flush before).
12. **Why does IDENTITY break insert batching?** Hibernate must execute each insert immediately to learn the generated id.

## 15. Scenario-based questions
> **In one line:** production stories; answer with what you'd check first and the fix.
>
> **Picture:** a ward round: symptom, test, treatment.

1. **"The orders page takes 4 s for big customers, 50 ms for new ones."** Check the SQL log for a query per order (N+1 on lines or customer). Fix: two-step paging + `JOIN FETCH`, or batch size; add a query-count test.
2. **After a release, memory spikes and GC pauses on `/orders?page=0&size=20`.** The new query added `join fetch o.lines` to a `Page` query; Hibernate loads all orders in memory (HHH90003004 in logs). Fix: page ids first; enable `fail_on_pagination_over_collection_fetch`.
3. **Two support agents edit the same ticket; one's change vanishes.** Lost update. Add `@Version`, send the version (ETag) to the client, return 409 with the current state on conflict.
4. **Flash sale: 30% of purchases fail with `ObjectOptimisticLockingFailureException`.** Hot row with optimistic locking. Switch to `update product set stock = stock - 1 where id = ? and stock > 0` (check update count), or a pessimistic lock with timeout, or reserve stock via a queue.
5. **Nightly batch transfers between accounts hits "Deadlock found when trying to get lock" a few times a night.** Transfers lock rows in request order. Sort account ids before locking; retry deadlock victims (Spring's `CannotAcquireLockException`/`DeadlockLoserDataAccessException`) with backoff.
6. **Three email-worker pods process each email three times.** They select pending rows without locking. Use `for update skip locked limit n`, mark rows in-progress in the same transaction, commit, then send (and make sends idempotent).
7. **A price change made by a bulk job doesn't show in the same request's response.** Stale persistence context: `@Modifying(clearAutomatically = true, flushAutomatically = true)`.
8. **The DB connection pool is exhausted only on the reports endpoint, with OSIV on.** Each request holds a connection while Jackson walks lazy collections. Turn OSIV off, use projections, and measure pool usage (Day 22).
9. **Importing 1 million rows with `saveAll` takes an hour.** IDENTITY ids, no batching, a growing persistence context. Use SEQUENCE with allocation size, `jdbc.batch_size=50`, flush+clear every batch, or plain JDBC batch/`COPY`.
10. **A user gets a 30 s hang, then 500, when editing an invoice someone else has open.** A pessimistic lock held across a slow call. Never hold row locks across remote calls; set lock timeout to a few seconds; consider optimistic locking.

## 16. Practice tasks
> **In one line:** the 12-problem set for today is [day-23-practice-problems.md](day-23-practice-problems.md).
>
> **Picture:** the driving test after the lessons.

- Predict queries and rows for fetch plans, design a fix from a SQL log, model optimistic retries and deadlocks, and review repository code.

## 17. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the sticky note on your monitor.

- Lazy: 1 + N. `JOIN FETCH`: 1 query, parent × child rows. Batch B: 1 + ⌈N/B⌉. Projection: 1 query, only needed columns.
- To-one: mark LAZY. To-many: never fetch two at once. Paging: ids first.
- OSIV off. Bulk update: flush before, clear after, versions not bumped.
- `@Version`: `where version = ?`, 0 rows → conflict → retry outside the transaction or 409.
- Pessimistic: `FOR UPDATE`, timeout, consistent lock order. Queues: `SKIP LOCKED`.
- Prove it with a query-count test.
