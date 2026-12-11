# Backend Day 14: JPA, Hibernate and Transactions (entities, the persistence context, flushing, lazy loading, N+1, @Transactional, propagation, rollback rules, optimistic locking)

**Goal:**
- Know what JPA and Hibernate do between your Java objects and the SQL: entity states, the persistence context (first-level cache), dirty checking, **when** SQL is sent (flush) and **in what order**.
- Understand lazy loading, `LazyInitializationException` and the **N+1 query problem**, and fix N+1 three ways (join fetch, entity graphs, batch fetching), counting the queries yourself.
- Use `@Transactional` correctly: which exceptions roll back, what each **propagation** does, why `UnexpectedRollbackException` happens, where `REQUIRES_NEW` exhausts a pool, and the proxy traps from Day 12.
- Protect concurrent updates with optimistic locking (`@Version`).

**How this was verified, honestly:**
- **Spring, Spring Data JPA and Hibernate are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework`, `jakarta.persistence` or `org.hibernate` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Spring Framework 7.1 reference ("Transaction Management": rolling back, propagation, `@Transactional` settings; read on 4 Dec 2026), the Jakarta Persistence specification's defaults, and Hibernate's documented behaviour (flush order, fetching, batch fetching).
- What *was* run with JDK 21: a small ORM written for this note (identity map, snapshot dirty checking, flush ordering, lazy collections, batch fetching) and a small transaction manager (a `ThreadLocal` current transaction, rollback rules, all seven propagations, savepoints). Both send **real SQL to a real SQLite database** through the teaching JDBC driver from [Day 5](day-05-jdbc.md) (`jdbc-lab/MiniSqlite.java`), so every query count, commit and rollback below actually happened. In total, 6 programs were run and their real output is pasted under them; 4 Spring snippets are marked not run. The programs that need a file database create it in a temporary folder and delete it in `finally`.

---

## 1. Simple explanation
> **In one line:** JPA lets you work with Java objects while Hibernate quietly writes the SQL, remembering every object it loaded so it can notice your changes and save them when the transaction commits.
>
> **Picture:** a careful librarian with a desk. Every book you ask for is placed on the desk (loaded once, then handed to you again from the desk), she photocopies each page when you take it, and at closing time she compares your book with the photocopy and files only the pages you changed.

Without JPA you write `SELECT`, read columns, build objects, and later write `UPDATE ... SET status = ? WHERE id = ?` yourself (Day 5). With JPA:

- You annotate a class with `@Entity`, and Hibernate knows its table and columns.
- `repository.findById(42)` runs the `SELECT` and gives you an `Order` object.
- You call `order.setStatus("PAID")`, and you **don't call save**. At commit, Hibernate compares the object with the copy it kept and sends the `UPDATE` itself.
- `@Transactional` on a service method opens a transaction before the method and commits it afterwards, or rolls it back if a runtime exception escapes.

Two things make this convenient and dangerous at the same time: SQL runs **later** than the line that caused it (at flush), and related objects are loaded **lazily**, on first access, which can quietly turn one query into hundreds.

## 2. Key definitions
> **In one line:** the vocabulary of object-relational mapping: what an entity is, the four states it can be in, the desk that holds managed objects, and the transaction words Spring uses.
>
> **Picture:** the librarian's glossary pinned to her desk.

- **JPA (Jakarta Persistence):** the standard API (`jakarta.persistence`: `@Entity`, `EntityManager`, JPQL). **Hibernate** is the implementation Spring Boot uses by default. **Spring Data JPA** adds repository interfaces on top.
- **Entity:** a class mapped to a table, with an `@Id`. An instance corresponds to one row.
- **`EntityManager` (Hibernate `Session`):** the object you use to load, save and query entities. In Spring, one is bound to each transaction.
- **Persistence context (first-level cache):** the set of entities an `EntityManager` currently manages, keyed by type and id. Loading the same id twice returns **the same object**, with no second query.
- **Entity states:**
  - **transient (new):** created with `new`, unknown to JPA;
  - **managed:** in the persistence context, so changes are tracked;
  - **detached:** was managed, but the context closed or it was evicted, so changes are ignored;
  - **removed:** scheduled for `DELETE` at flush.
- **Dirty checking:** at flush, Hibernate compares each managed entity with the snapshot taken when it was loaded and writes an `UPDATE` for each changed one.
- **Flush:** sending the pending SQL (`INSERT`/`UPDATE`/`DELETE`) to the database. It happens before commit, before a query that may need the pending changes (`FlushModeType.AUTO`), or when you call `flush()`. Flushing is not committing.
- **Fetch type:** `EAGER` (load the related data with the owner) or `LAZY` (load it on first access). JPA defaults: `@ManyToOne` and `@OneToOne` are EAGER; `@OneToMany` and `@ManyToMany` are LAZY.
- **Lazy proxy / lazy collection:** a placeholder that runs a query the first time you touch it; touching it after the context is closed throws `LazyInitializationException`.
- **N+1 problem:** one query for N parents, then one more query per parent for its children: N+1 round trips where 1 or 2 would do.
- **Transaction:** a unit of work that commits entirely or not at all (Day 4). **Physical** transaction: the real database transaction on one connection. **Logical** transaction: Spring's scope for one `@Transactional` method, which may join a physical one.
- **Propagation:** what a `@Transactional` method does when a transaction already exists (join it, start a new one, use a savepoint, refuse...).
- **Rollback rules:** which exceptions make Spring roll back. By default `RuntimeException` and `Error` do; checked exceptions don't.
- **Rollback-only:** a flag on a transaction meaning "this can only end in a rollback"; committing it throws `UnexpectedRollbackException`.
- **Optimistic locking:** a `@Version` column checked in `UPDATE ... WHERE id = ? AND version = ?`. Zero rows updated means someone else changed the row first.

## 3. JPA in a real Spring Boot application (not run: Spring isn't installed)
> **In one line:** add `spring-boot-starter-data-jpa` and a driver, annotate entities, declare a repository interface, and put `@Transactional` on service methods; Boot configures the `DataSource`, Hibernate and the transaction manager.
>
> **Picture:** the library already has shelves, a librarian and opening hours; you only fill in the catalogue cards.

```xml
<!-- pom.xml: the starter and a driver (the versions come from Boot's parent) -->
<dependency>
    <groupId>org.springframework.boot</groupId>                    <!-- Boot -->
    <artifactId>spring-boot-starter-data-jpa</artifactId>         <!-- Hibernate + Spring Data JPA + HikariCP -->
</dependency>
<dependency>
    <groupId>org.postgresql</groupId>                              <!-- the database driver -->
    <artifactId>postgresql</artifactId>                            <!-- PostgreSQL -->
    <scope>runtime</scope>                                         <!-- needed only when running -->
</dependency>
```

```properties
# application.properties
spring.datasource.url=jdbc:postgresql://localhost:5432/shop
spring.datasource.username=shop
spring.datasource.password=${DB_PASSWORD}
# never let Hibernate change a production schema; use Flyway or Liquibase
spring.jpa.hibernate.ddl-auto=validate
# true by default (Boot logs a warning): keeps the EntityManager open during view rendering
spring.jpa.open-in-view=false
# load lazy associations of up to 16 parents in one query (fixes many N+1 cases)
spring.jpa.properties.hibernate.default_batch_fetch_size=16
# see the SQL and the bound values while learning
logging.level.org.hibernate.SQL=debug
logging.level.org.hibernate.orm.jdbc.bind=trace
```

The entities:

```java
// not run
@Entity                                                                         // a mapped class
@Table(name = "orders")                                                         // "order" is a reserved word in SQL
public class Order {                                                            // one row of orders
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)                     // the database assigns the id
    private Long id;                                                            // primary key
    @ManyToOne(fetch = FetchType.LAZY, optional = false)                        // EAGER by default: make it LAZY
    @JoinColumn(name = "customer_id")                                           // the foreign key column
    private Customer customer;                                                  // the owner side of the relation
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true) // LAZY by default
    private List<OrderLine> lines = new ArrayList<>();                          // the inverse side
    private String status;                                                      // a plain column
    @Version                                                                    // optimistic locking
    private long version;                                                       // incremented on every update
    protected Order() {}                                                        // JPA needs a no-arg constructor
    public void addLine(OrderLine line) { lines.add(line); line.setOrder(this); } // keep both sides in sync
    public void pay() { this.status = "PAID"; }                                 // no save(): dirty checking writes it
    // getters omitted
}                                                                               // end Order
```

The repository and the service:

```java
// not run
public interface OrderRepository extends JpaRepository<Order, Long> {          // Spring Data generates the class
    List<Order> findByStatusOrderByIdDesc(String status);                       // a derived query from the method name
    @Query("select distinct o from Order o join fetch o.lines where o.customer.id = :cid") // JPQL with a fetch join
    List<Order> findWithLines(@Param("cid") long customerId);                   // orders and their lines in one query
    @EntityGraph(attributePaths = "customer")                                   // fetch customer with the orders
    List<Order> findByStatus(String status);                                    // same idea, declared with a graph
}                                                                               // end OrderRepository

@Service                                                                        // a bean
public class OrderService {                                                     // where transactions belong
    private final OrderRepository orders;                                       // injected
    public OrderService(OrderRepository orders) { this.orders = orders; }       // constructor injection

    @Transactional                                                              // begin before, commit after
    public void pay(long id) {                                                  // a write use case
        Order o = orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id)); // SELECT
        o.pay();                                                                // only changes the object
    }                                                                           // commit: flush sends the UPDATE

    @Transactional(readOnly = true)                                             // a read use case
    public List<OrderView> recent() {                                           // returns DTOs, not entities
        return orders.findByStatusOrderByIdDesc("PAID").stream().map(OrderView::from).toList(); // mapped inside the transaction
    }                                                                           // end recent
}                                                                               // end OrderService
```

What to notice:
- **`pay` never calls `save`.** The entity is managed, so the change is found by dirty checking at commit.
- **`@ManyToOne` is made `LAZY`** because the JPA default (EAGER) loads the customer with every order, even when you don't need it, and can't be turned off per query.
- **`open-in-view=false`:** with the default `true`, lazy loading still works in the controller and in JSON serialisation, which hides N+1 queries and holds a database connection for the whole request.
- **The read method returns DTOs** built inside the transaction, so nothing lazy escapes to the web layer.

## 4. How it works inside: the persistence context, dirty checking and entity states
> **In one line:** the `EntityManager` keeps a map from id to object plus a snapshot of each object's values; `find` checks the map first, and at flush every managed object is compared with its snapshot to decide which `UPDATE`s to send.
>
> **Picture:** the librarian's desk again: a book already on the desk is handed over without a trip to the shelves, and the photocopy shows exactly which pages you scribbled on.

The program below is a tiny `EntityManager` for one entity, `Order`, sending real SQL to SQLite through the Day 5 teaching driver. Every statement it sends is printed, so you can see exactly when SQL happens. Ids come from a counter, as with `GenerationType.SEQUENCE` (Hibernate's pooled optimizer hands out ids in blocks, so it rarely needs a query); that lets the `INSERT` wait until flush.

To run it from the `backend` folder: `javac -d out jdbc-lab/MiniSqlite.java PersistenceContext.java && java -cp out:jdbc-lab PersistenceContext`.

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // maps and lists

public class PersistenceContext {                                               // a tiny EntityManager over real SQL
    static Connection con;                                                      // one connection = one transaction at a time
    static int statements = 0;                                                  // SQL statements sent

    static class Order {                                                        // the entity
        Long id; String status; long total;                                     // columns
        Order(Long id, String status, long total) { this.id = id; this.status = status; this.total = total; } // constructor
        public String toString() { return "Order#" + id + "(" + status + ", " + total + ")"; } // for printing
    }                                                                           // end Order

    static void sql(String text, Object... params) throws SQLException {       // send one statement and print it
        statements++;                                                           // count it
        System.out.println("    SQL " + text + "  " + Arrays.toString(params)); // what Hibernate would log
        try (PreparedStatement ps = con.prepareStatement(text)) {               // prepare
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]); // bind
            ps.executeUpdate();                                                 // run
        }                                                                       // close
    }                                                                           // end sql

    static class EntityManager {                                                // the persistence context
        final Map<Long, Order> managed = new LinkedHashMap<>();                 // id -> the one object for that row
        final Map<Long, List<Object>> snapshot = new HashMap<>();               // id -> values when loaded
        final List<Order> toInsert = new ArrayList<>(), toDelete = new ArrayList<>(); // pending actions
        long nextId = 100;                                                      // a sequence block
        boolean open = true;                                                    // closed contexts can't load

        Order find(long id) throws SQLException {                               // em.find(Order.class, id)
            if (!open) throw new IllegalStateException("EntityManager is closed"); // like Hibernate
            if (managed.containsKey(id)) return managed.get(id);                // first-level cache: no SQL
            statements++;                                                       // a query
            System.out.println("    SQL SELECT id, status, total FROM orders WHERE id = ?  [" + id + "]"); // print it
            try (PreparedStatement ps = con.prepareStatement("SELECT id, status, total FROM orders WHERE id = ?")) { // the query
                ps.setLong(1, id);                                              // bind
                try (ResultSet rs = ps.executeQuery()) {                        // run
                    if (!rs.next()) return null;                                // no such row
                    Order o = new Order(rs.getLong(1), rs.getString(2), rs.getLong(3)); // build the object
                    managed.put(id, o);                                         // now managed
                    snapshot.put(id, List.of(o.status, o.total));               // remember the loaded values
                    return o;                                                   // hand it out
                }                                                               // close result
            }                                                                   // close statement
        }                                                                       // end find

        void persist(Order o) { o.id = nextId++; toInsert.add(o); managed.put(o.id, o); } // transient -> managed; INSERT waits
        void remove(Order o) { toDelete.add(o); }                               // managed -> removed; DELETE waits

        void flush() throws SQLException {                                      // send pending SQL, in Hibernate's order
            for (Order o : toInsert) {                                          // 1. inserts
                sql("INSERT INTO orders (id, status, total) VALUES (?, ?, ?)", o.id, o.status, o.total); // the row
                snapshot.put(o.id, List.of(o.status, o.total));                 // now it has a snapshot
            }                                                                   // end inserts
            for (Order o : managed.values())                                    // 2. updates, by dirty checking
                if (!toDelete.contains(o) && !snapshot.get(o.id).equals(List.of(o.status, o.total))) { // changed since loaded
                    sql("UPDATE orders SET status = ?, total = ? WHERE id = ?", o.status, o.total, o.id); // all columns, like Hibernate's default
                    snapshot.put(o.id, List.of(o.status, o.total));             // new baseline
                }                                                               // end dirty check
            for (Order o : toDelete) { sql("DELETE FROM orders WHERE id = ?", o.id); managed.remove(o.id); snapshot.remove(o.id); } // 3. deletes last
            toInsert.clear(); toDelete.clear();                                 // nothing pending
        }                                                                       // end flush

        void commit() throws SQLException { flush(); con.commit(); System.out.println("    COMMIT"); } // flush, then commit
        void close() { managed.clear(); snapshot.clear(); open = false; }       // every object becomes detached
    }                                                                           // end EntityManager

    static String table() throws SQLException {                                 // what the database really holds
        StringJoiner j = new StringJoiner(", ");                                // rows
        try (Statement s = con.createStatement(); ResultSet rs = s.executeQuery("SELECT id, status, total FROM orders ORDER BY id")) { // plain JDBC
            while (rs.next()) j.add(rs.getLong(1) + ":" + rs.getString(2) + ":" + rs.getLong(3)); // id:status:total
        }                                                                       // close
        return "[" + j + "]";                                                   // the table
    }                                                                           // end table

    public static void main(String[] args) throws Exception {                   // entry point
        con = DriverManager.getConnection("jdbc:minisqlite::memory:");          // a fresh in-memory database
        try (Statement s = con.createStatement()) {                             // set up
            s.executeUpdate("CREATE TABLE orders (id INTEGER PRIMARY KEY, status TEXT NOT NULL, total INTEGER NOT NULL)"); // the table
            s.executeUpdate("INSERT INTO orders VALUES (1, 'NEW', 500), (2, 'NEW', 300)"); // two rows
        }                                                                       // close
        con.setAutoCommit(false);                                               // manual transactions from here
        EntityManager em = new EntityManager();                                 // one persistence context
        System.out.println("1. find(1) twice");                                 // the first-level cache
        Order a = em.find(1), b = em.find(1);                                   // second call: no SQL
        System.out.println("   same object: " + (a == b) + ", statements so far: " + statements); // identity
        System.out.println("2. a.status = PAID, no save(), commit");            // dirty checking
        a.status = "PAID";                                                      // only the object changes
        em.commit();                                                            // flush finds the change
        System.out.println("3. commit again with no changes");                  // nothing dirty
        em.commit();                                                            // only COMMIT
        System.out.println("4. persist a new order, remove order 2, change and undo a.total, commit"); // three kinds of change
        em.persist(new Order(null, "NEW", 900));                                // transient -> managed
        em.remove(em.find(2));                                                  // load, then schedule a DELETE
        a.total = 999; a.total = 500;                                           // changed back: not dirty
        em.commit();                                                            // INSERT, then DELETE; no UPDATE
        System.out.println("5. close the context, then change a detached object"); // detached
        em.close();                                                             // a is detached now
        a.status = "REFUNDED";                                                  // nobody is watching
        EntityManager em2 = new EntityManager();                                // a new context
        System.out.println("   new context loads: " + em2.find(1) + "; a says " + a.status); // the change was never saved
        em2.commit();                                                           // nothing to flush
        System.out.println("table: " + table() + ", statements: " + statements); // the truth
        con.close();                                                            // done
    }                                                                           // end main
}                                                                               // end class
```

```text
1. find(1) twice
    SQL SELECT id, status, total FROM orders WHERE id = ?  [1]
   same object: true, statements so far: 1
2. a.status = PAID, no save(), commit
    SQL UPDATE orders SET status = ?, total = ? WHERE id = ?  [PAID, 500, 1]
    COMMIT
3. commit again with no changes
    COMMIT
4. persist a new order, remove order 2, change and undo a.total, commit
    SQL SELECT id, status, total FROM orders WHERE id = ?  [2]
    SQL INSERT INTO orders (id, status, total) VALUES (?, ?, ?)  [100, NEW, 900]
    SQL DELETE FROM orders WHERE id = ?  [2]
    COMMIT
5. close the context, then change a detached object
    SQL SELECT id, status, total FROM orders WHERE id = ?  [1]
   new context loads: Order#1(PAID, 500); a says REFUNDED
    COMMIT
table: [1:PAID:500, 100:NEW:900], statements: 6
```

**Dry run 1: the persistence context after each step**

| Step | `managed` (id → object) | Snapshot differs? | SQL at the next flush |
|---|---|---|---|
| `find(1)` | 1 → `Order#1(NEW, 500)` | no | none |
| `find(1)` again | unchanged (cache hit) | no | none |
| `a.status = "PAID"` | 1 → `(PAID, 500)` | yes: `NEW` → `PAID` | `UPDATE ... WHERE id = 1` |
| after commit | snapshot of 1 is now `(PAID, 500)` | no | none |
| `persist(new)` | adds 100 → `(NEW, 900)` | (no snapshot yet: pending insert) | `INSERT` id 100 |
| `remove(find(2))` | adds 2 → `(NEW, 300)`, also in `toDelete` | skipped | `DELETE ... WHERE id = 2` |
| `a.total = 999; a.total = 500` | 1 → `(PAID, 500)` | no: equal to the snapshot again | none for 1 |
| `close()` | empty: `a` is detached | | changes to `a` are lost |

Real Hibernate does the same with more machinery: snapshots per entity (unless the session or query is read-only, which skips them and saves memory), an `UPDATE` of **all** columns by default (`@DynamicUpdate` writes only changed ones), and `merge(detached)` to copy a detached object's state onto a managed one, which costs a `SELECT` if the row isn't loaded.

## 5. When SQL is sent (flush) and in what order
> **In one line:** pending SQL is sent at commit, before a query that might read the pending changes, or on `flush()`; and Hibernate sends all inserts before all deletes, so deleting a row and inserting a replacement with the same unique value in one transaction fails.
>
> **Picture:** the librarian files returns in a fixed order, new books first and withdrawals last, so a new book with the same shelf number as one being withdrawn finds the shelf still occupied.

Hibernate's flush order (its `ActionQueue`): orphan removals, entity **inserts**, entity **updates**, collection element changes, and entity **deletes** last. The order you called the methods in doesn't matter.

The trap, on real SQLite with a `UNIQUE` email:

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // lists

public class FlushOrder {                                                       // inserts before deletes, always
    static Connection con;                                                      // the connection

    static void send(String sql, Object... p) throws SQLException {             // run and print one statement
        System.out.println("    SQL " + sql + "  " + Arrays.toString(p));       // the log line
        try (PreparedStatement ps = con.prepareStatement(sql)) {                // prepare
            for (int i = 0; i < p.length; i++) ps.setObject(i + 1, p[i]);       // bind
            ps.executeUpdate();                                                 // run
        }                                                                       // close
    }                                                                           // end send

    record Action(String kind, String sql, Object[] params) {}                  // a queued statement

    static void flush(List<Action> queue) throws SQLException {                 // Hibernate's order, not call order
        for (String kind : List.of("insert", "update", "delete"))               // inserts, updates, deletes
            for (Action a : queue) if (a.kind().equals(kind)) send(a.sql(), a.params()); // each action of that kind
        queue.clear();                                                          // nothing pending
    }                                                                           // end flush

    static void replaceCustomer(boolean flushAfterRemove) throws SQLException { // remove Ana, add Ana2 with the same email
        List<Action> queue = new ArrayList<>();                                 // the action queue
        try {                                                                   // the transaction
            queue.add(new Action("delete", "DELETE FROM customers WHERE id = ?", new Object[]{1})); // em.remove(ana)
            if (flushAfterRemove) flush(queue);                                 // the fix: em.flush() here
            queue.add(new Action("insert", "INSERT INTO customers (id, email) VALUES (?, ?)", new Object[]{2, "ana@shop.in"})); // em.persist(ana2)
            flush(queue);                                                       // at commit
            con.commit(); System.out.println("    COMMIT");                     // success
        } catch (SQLException e) {                                              // the unique constraint
            System.out.println("    " + e.getClass().getSimpleName() + ": " + e.getMessage()); // what you'd see wrapped in a ConstraintViolationException
            con.rollback(); System.out.println("    ROLLBACK");                 // nothing changed
        }                                                                       // end try
    }                                                                           // end replaceCustomer

    public static void main(String[] args) throws Exception {                   // entry point
        con = DriverManager.getConnection("jdbc:minisqlite::memory:");          // fresh database
        try (Statement s = con.createStatement()) {                             // set up
            s.executeUpdate("CREATE TABLE customers (id INTEGER PRIMARY KEY, email TEXT NOT NULL UNIQUE)"); // a unique email
            s.executeUpdate("INSERT INTO customers VALUES (1, 'ana@shop.in')"); // Ana
        }                                                                       // close
        con.setAutoCommit(false);                                               // manual transactions
        System.out.println("remove then persist, one flush at commit:");        // the trap
        replaceCustomer(false);                                                 // fails
        System.out.println("remove, flush(), then persist:");                   // the fix
        replaceCustomer(true);                                                  // works
        try (Statement s = con.createStatement(); ResultSet rs = s.executeQuery("SELECT id, email FROM customers")) { // the result
            while (rs.next()) System.out.println("row: " + rs.getInt(1) + " " + rs.getString(2)); // one row
        }                                                                       // close
        con.close();                                                            // done
    }                                                                           // end main
}                                                                               // end class
```

```text
remove then persist, one flush at commit:
    SQL INSERT INTO customers (id, email) VALUES (?, ?)  [2, ana@shop.in]
    SQLIntegrityConstraintViolationException: UNIQUE constraint failed: customers.email
    ROLLBACK
remove, flush(), then persist:
    SQL DELETE FROM customers WHERE id = ?  [1]
    SQL INSERT INTO customers (id, email) VALUES (?, ?)  [2, ana@shop.in]
    COMMIT
row: 2 ana@shop.in
```

Better than an explicit `flush()`: don't delete and re-insert at all; **update** the existing row, which is one statement and keeps its id.

When a flush happens with Hibernate's default `FlushMode.AUTO`:
- **At commit**, always.
- **Before a JPQL/HQL query** whose tables have pending changes, so the query sees your own unsaved changes. (Native SQL queries are harder for Hibernate to analyse; give them the affected tables or flush yourself.)
- **When you call `flush()`** (or Spring Data's `saveAndFlush`). Use it to surface constraint violations at a known point, for example inside a `try` that maps them to a 409.
- **Not** on `find` by id: that's answered from the persistence context or a plain `SELECT`.

With `@Transactional(readOnly = true)`, Spring sets Hibernate's flush mode to `MANUAL`, so nothing is flushed at all, and changes to entities in a read-only method are silently dropped.

## 6. Lazy loading, proxies and `LazyInitializationException`
> **In one line:** a lazy association is a placeholder that runs a query the first time you touch it, which only works while the persistence context is open; touch it after the transaction ends and Hibernate throws `LazyInitializationException`.
>
> **Picture:** a library slip saying "volume 2 is in the basement": a librarian fetches it when you ask, but after closing time there's nobody to go downstairs.

How Hibernate does it:
- **A lazy `@ManyToOne`** is a generated subclass proxy (the Day 12 technique) holding only the id. `order.getCustomer().getId()` needs no query; `order.getCustomer().getName()` runs one.
- **A lazy collection** (`@OneToMany`) is a `PersistentBag`/`PersistentSet` wrapper that runs its query on the first `size()`, iteration or `get`.
- **After the session closes**, initialising one throws `LazyInitializationException: failed to lazily initialize a collection of role: com.shop.Customer.orders: could not initialize proxy - no Session` (for a collection).

The fixes, best first:
1. **Fetch what the use case needs in the query** (join fetch, entity graph; section 7), inside the transaction.
2. **Return DTOs from the service**, mapped inside the transaction, so no entity leaves it.
3. **Batch fetching** (`default_batch_fetch_size`) so unavoidable lazy loads come in groups.

And what not to do:
- **`spring.jpa.open-in-view=true`** (Boot's default, with a startup warning) keeps the session open until the response is written, so lazy loading "works" in controllers and JSON serialisation. It hides N+1 queries and holds a connection for the whole request.
- **`FetchType.EAGER` everywhere** loads data no one asked for on every query and can't be undone per query.
- **`hibernate.enable_lazy_load_no_trans=true`** opens a new connection and transaction for each lazy load: N+1 with extra cost.

## 7. The N+1 problem, counted on a real database
> **In one line:** loading N parents and then touching each one's lazy children sends 1 + N queries; a join fetch sends 1, and batch fetching sends 1 + ⌈N / batch size⌉.
>
> **Picture:** fetching ten basement volumes with ten separate trips, versus one trolley trip, versus three trips with a basket that holds four.

The program builds 10 customers with 1 to 3 orders each in SQLite, then loads them in four ways with lazy collections written like Hibernate's. It counts every statement sent:

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // collections
import java.util.function.*;                                                    // the loader callback

public class NPlusOne {                                                         // four ways to load customers and their orders
    static Connection con;                                                      // the connection
    static int queries;                                                         // statements sent in the current scenario
    static boolean sessionOpen;                                                 // is the persistence context open?

    static class LazyInitializationException extends RuntimeException {         // Hibernate's exception
        LazyInitializationException(String m) { super(m); }                     // with its message
    }                                                                           // end LazyInitializationException

    static class LazyList extends AbstractList<String> {                        // like Hibernate's PersistentBag
        final Supplier<List<String>> loader; List<String> data;                 // how to load, and the loaded data
        LazyList(Supplier<List<String>> loader) { this.loader = loader; }       // not loaded yet
        List<String> init() {                                                   // load on first touch
            if (data == null) {                                                 // not initialised
                if (!sessionOpen) throw new LazyInitializationException("failed to lazily initialize a collection of role: Customer.orders: could not initialize proxy - no Session"); // too late
                data = loader.get();                                            // run the query now
            }                                                                   // end if
            return data;                                                        // the elements
        }                                                                       // end init
        public String get(int i) { return init().get(i); }                      // touching it loads it
        public int size() { return init().size(); }                             // so does size()
    }                                                                           // end LazyList

    record Customer(long id, String name, List<String> orders) {}               // the entity (orders may be lazy)

    static List<Object[]> query(String sql, Object... p) {                      // run a SELECT, count it
        queries++;                                                              // one round trip
        try (PreparedStatement ps = con.prepareStatement(sql)) {                // prepare
            for (int i = 0; i < p.length; i++) ps.setObject(i + 1, p[i]);       // bind
            List<Object[]> rows = new ArrayList<>();                            // the result
            try (ResultSet rs = ps.executeQuery()) {                            // run
                int n = rs.getMetaData().getColumnCount();                      // columns
                while (rs.next()) { Object[] r = new Object[n]; for (int i = 0; i < n; i++) r[i] = rs.getObject(i + 1); rows.add(r); } // copy each row
            }                                                                   // close result
            return rows;                                                        // done
        } catch (SQLException e) { throw new RuntimeException(e); }             // keep the demo short
    }                                                                           // end query

    static List<Customer> lazy() {                                              // the default mapping
        List<Customer> out = new ArrayList<>();                                 // customers
        for (Object[] r : query("SELECT id, name FROM customers ORDER BY id")) { // 1 query for the parents
            long id = ((Number) r[0]).longValue();                              // the id
            out.add(new Customer(id, (String) r[1], new LazyList(() ->          // a lazy collection per customer
                query("SELECT code FROM orders WHERE customer_id = ? ORDER BY id", id).stream().map(x -> (String) x[0]).toList()))); // 1 query each, later
        }                                                                       // end loop
        return out;                                                             // nothing loaded yet
    }                                                                           // end lazy

    static List<Customer> joinFetch() {                                         // select c from Customer c join fetch c.orders
        Map<Long, Customer> byId = new LinkedHashMap<>();                       // de-duplicate parents
        List<Object[]> rows = query("SELECT c.id, c.name, o.code FROM customers c JOIN orders o ON o.customer_id = c.id ORDER BY c.id, o.id"); // 1 query
        for (Object[] r : rows)                                                 // one row per order
            byId.computeIfAbsent(((Number) r[0]).longValue(), id -> new Customer(id, (String) r[1], new ArrayList<>())).orders().add((String) r[2]); // group
        System.out.println("   (join returned " + rows.size() + " rows for " + byId.size() + " customers)"); // the duplication cost
        return new ArrayList<>(byId.values());                                  // already loaded
    }                                                                           // end joinFetch

    static List<Customer> batch(int size) {                                     // @BatchSize / default_batch_fetch_size
        List<Customer> out = new ArrayList<>();                                 // customers
        Map<Long, List<String>> loaded = new HashMap<>();                       // filled a batch at a time
        List<Object[]> parents = query("SELECT id, name FROM customers ORDER BY id"); // 1 query for the parents
        List<Long> ids = new ArrayList<>();                                     // all parent ids, in order
        for (Object[] r : parents) ids.add(((Number) r[0]).longValue());        // collect them
        for (int k = 0; k < ids.size(); k++) {                                  // build the customers
            long id = ids.get(k); int start = k;                                // this customer and where its batch would start
            out.add(new Customer(id, (String) parents.get(k)[1], new LazyList(() -> { // lazy, but loads a batch of neighbours
                if (!loaded.containsKey(id)) {                                  // not loaded by an earlier batch
                    List<Long> group = ids.subList(start, Math.min(start + size, ids.size())); // this id and the next ones
                    String marks = String.join(", ", Collections.nCopies(group.size(), "?")); // IN (?, ?, ...)
                    for (Long g : group) loaded.put(g, new ArrayList<>());      // empty lists for the whole batch
                    for (Object[] r : query("SELECT customer_id, code FROM orders WHERE customer_id IN (" + marks + ") ORDER BY id", group.toArray())) // 1 query per batch
                        loaded.get(((Number) r[0]).longValue()).add((String) r[1]); // distribute
                }                                                               // end if
                return loaded.get(id);                                          // this customer's orders
            })));                                                               // end lazy list
        }                                                                       // end loop
        return out;                                                             // nothing loaded yet
    }                                                                           // end batch

    static void scenario(String name, Supplier<List<Customer>> load) {          // run one strategy and count
        queries = 0; sessionOpen = true;                                        // the transaction starts
        List<Customer> cs = load.get();                                         // load the parents
        int orders = 0;                                                         // touch every collection
        for (Customer c : cs) orders += c.orders().size();                      // the loop that triggers lazy loads
        sessionOpen = false;                                                    // the transaction ends
        System.out.printf("%-26s %2d customers, %2d orders, %2d queries%n", name, cs.size(), orders, queries); // the cost
    }                                                                           // end scenario

    public static void main(String[] args) throws Exception {                   // entry point
        con = DriverManager.getConnection("jdbc:minisqlite::memory:");          // fresh database
        try (Statement s = con.createStatement()) {                             // set up
            s.executeUpdate("CREATE TABLE customers (id INTEGER PRIMARY KEY, name TEXT)"); // parents
            s.executeUpdate("CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER REFERENCES customers(id), code TEXT)"); // children
            int oid = 1;                                                        // order ids
            for (int c = 1; c <= 10; c++) {                                     // 10 customers
                s.executeUpdate("INSERT INTO customers VALUES (" + c + ", 'c" + c + "')"); // the customer
                for (int k = 0; k < c % 3 + 1; k++, oid++) s.executeUpdate("INSERT INTO orders VALUES (" + oid + ", " + c + ", 'O" + oid + "')"); // 1 to 3 orders
            }                                                                   // end customers
        }                                                                       // close
        scenario("lazy (N+1)", NPlusOne::lazy);                                 // 1 + 10
        scenario("join fetch", NPlusOne::joinFetch);                            // 1
        scenario("batch fetch, size 4", () -> batch(4));                        // 1 + 3
        scenario("batch fetch, size 16", () -> batch(16));                      // 1 + 1
        queries = 0; sessionOpen = true;                                        // one more transaction
        List<Customer> cs = lazy();                                             // load lazily
        sessionOpen = false;                                                    // return from the @Transactional method
        try { cs.get(0).orders().size(); }                                      // touch it in the "controller"
        catch (LazyInitializationException e) { System.out.println("after the transaction: " + e.getClass().getSimpleName() + ": " + e.getMessage()); } // the classic error
        con.close();                                                            // done
    }                                                                           // end main
}                                                                               // end class
```

```text
lazy (N+1)                 10 customers, 20 orders, 11 queries
   (join returned 20 rows for 10 customers)
join fetch                 10 customers, 20 orders,  1 queries
batch fetch, size 4        10 customers, 20 orders,  4 queries
batch fetch, size 16       10 customers, 20 orders,  2 queries
after the transaction: LazyInitializationException: failed to lazily initialize a collection of role: Customer.orders: could not initialize proxy - no Session
```

What the counts mean in production: each query is a network round trip (often 0.5 to 2 ms within a data centre) plus its own work, so a page listing 50 customers costs 51 round trips with lazy loading and 1 to 5 with the fixes. The join also shows its own cost: **20 rows came back for 10 customers**, because each customer's columns repeat once per order. Joining two collections multiplies the rows (10 orders × 5 addresses = 50 rows per customer), which is why Hibernate refuses to join-fetch two `List`s at once (`MultipleBagFetchException`).

**Dry run 2: batch fetch, size 4, the first touch of each customer's orders**

| Touch | Already loaded? | Query sent | Customers loaded by it | Queries so far |
|---|---|---|---|---|
| c1 | no | `... IN (?, ?, ?, ?)` with 1, 2, 3, 4 | c1 to c4 | 2 (1 for the parents) |
| c2, c3, c4 | yes | none | | 2 |
| c5 | no | `IN` with 5, 6, 7, 8 | c5 to c8 | 3 |
| c6 to c8 | yes | none | | 3 |
| c9 | no | `IN` with 9, 10 (only 2 left) | c9, c10 | 4 |
| c10 | yes | none | | 4 |

Hibernate's real batch loader picks the batch from the uninitialised proxies of the same role in the persistence context, not strictly "the next ones in the list", but the count works out the same here: ⌈10 / 4⌉ = 3 extra queries.

## 8. Choosing a fetch plan, and the traps around it
> **In one line:** map associations LAZY, then fetch per use case: join fetch or an entity graph for one collection, batch fetching as the safety net, DTO projections for read-only screens, and never paginate a collection join.
>
> **Picture:** a shopping list per errand, instead of buying the whole shop every time "just in case".

| Need | Tool | Watch out for |
|---|---|---|
| Orders with their customer (to-one) | `join fetch o.customer` or `@EntityGraph(attributePaths = "customer")` | none: to-one joins don't duplicate rows |
| A customer with their orders (one collection) | `join fetch c.orders` | duplicated parent rows (Hibernate 6+ de-duplicates the entities automatically) |
| Two collections | fetch one by join, the other with batch fetching, or two queries | `MultipleBagFetchException` for two `List`s; using `Set` hides it but returns a Cartesian product |
| A page of parents with their children | page the parent ids first, then fetch the children with `WHERE parent_id IN (...)` | `join fetch` + `Pageable` makes Hibernate load **all** rows and page in memory (warning `HHH90003004`) |
| A read-only screen | a DTO projection: `select new com.shop.OrderView(o.id, c.name) from Order o join o.customer c`, or an interface projection | nothing to dirty-check, no lazy proxies, only the needed columns |
| A safety net everywhere | `spring.jpa.properties.hibernate.default_batch_fetch_size=16` | it reduces N+1 to N/16+1, but the query count still grows with N |

Two more traps:
- **`@ManyToOne` defaults to EAGER.** Every query for orders then also loads customers, by a join or by one extra query per distinct customer (N+1 again, from a query that didn't ask for customers). Write `fetch = FetchType.LAZY` on every to-one association.
- **`toString`, `equals`/`hashCode` or JSON serialisation touching lazy fields.** Logging an entity can trigger queries or throw `LazyInitializationException`. Exclude associations from `toString` and serialise DTOs, not entities.

## 9. What `@Transactional` really does: the interceptor and the rollback rules
> **In one line:** a proxy around your bean asks the transaction manager for a transaction, calls your method, then commits, unless an exception that matches the rollback rules escaped (by default `RuntimeException` or `Error`), in which case it rolls back and rethrows.
>
> **Picture:** a notary who opens the register before you sign, and at the end either stamps it or tears the page out, depending on how you left the room.

What Spring's `TransactionInterceptor` does for each call through the proxy (Day 12 explained the proxy itself):
1. Read the method's `@Transactional` attributes: propagation, isolation, timeout, `readOnly`, rollback rules.
2. Ask the `PlatformTransactionManager` (`JpaTransactionManager` with JPA, `DataSourceTransactionManager` with plain JDBC) for a transaction **according to the propagation**. A new physical transaction takes a connection from the pool, calls `setAutoCommit(false)`, and binds the connection (and the `EntityManager`) to the current thread.
3. Call your method.
4. If it returned normally: commit (which flushes first with JPA). If it threw: check the rollback rules; roll back on a match, otherwise **commit anyway**; then rethrow.
5. Unbind and return the connection to the pool.

The rollback rules (Spring Framework 7.1 reference, "Rolling Back a Declarative Transaction"):

| Thrown | Default | Change it with |
|---|---|---|
| `RuntimeException` and subclasses (`IllegalStateException`, `DataAccessException`, your `OrderNotFoundException`) | **rollback** | `noRollbackFor = ...` |
| `Error` | **rollback** | |
| A checked `Exception` (`IOException`, your `PaymentDeclinedException extends Exception`) | **commit** | `rollbackFor = Exception.class`, or since 6.2 globally `@EnableTransactionManagement(rollbackOn = RollbackOn.ALL_EXCEPTIONS)` |
| An exception you catch inside the method | nothing: the interceptor never sees it | rethrow, or call `TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()` |

A rule `rollbackFor = C.class` matches C and its subclasses. The older `rollbackForClassName = "..."` matches a **substring** of the class name, so `"Exception"` matches nearly everything; prefer the class form.

Other attributes, briefly:
- **`readOnly = true`**: Spring tells Hibernate not to flush or keep snapshots and passes a read-only hint to the connection (some drivers and routing data sources use it to send reads to a replica).
- **`timeout = 5`**: the transaction is marked to fail after 5 seconds (checked when statements run; Hibernate sets a JDBC query timeout).
- **`isolation = Isolation.REPEATABLE_READ`**: sets the connection's isolation level for a new transaction (Day 4); a joining method inherits the outer one's.
- **`@Transactional` on a class** applies to every method, including protected and package-private ones with class-based proxies (Spring 6.0+); a method-level annotation overrides it.

## 10. Propagation: what happens when a transactional method calls another
> **In one line:** `REQUIRED` joins the caller's transaction, so one failure dooms both; `REQUIRES_NEW` suspends it and uses a second connection that commits on its own; `NESTED` uses a savepoint, so the inner part can roll back alone.
>
> **Picture:** joining a friend's restaurant bill (one bill, one card declined ruins it), opening your own separate bill, or tearing off a strip of the shared bill and paying it separately if needed.

| Propagation | A transaction exists | None exists |
|---|---|---|
| `REQUIRED` (default) | join it (same connection) | start one |
| `REQUIRES_NEW` | suspend it, start a new one on **another connection** | start one |
| `NESTED` | set a savepoint in it (JDBC savepoints; with JPA, the persistence context is not rolled back) | start one |
| `SUPPORTS` | join it | run without one |
| `MANDATORY` | join it | throw `IllegalTransactionStateException` |
| `NOT_SUPPORTED` | suspend it, run without one | run without one |
| `NEVER` | throw `IllegalTransactionStateException` | run without one |

The program implements all seven with a `ThreadLocal` current transaction, savepoints and suspension, the way Spring's `AbstractPlatformTransactionManager` does. It runs eight scenarios against a SQLite **file** (so a second connection sees the same database) and shows what's left in the table after each one. SQLite allows only one writer at a time, so in the `REQUIRES_NEW` scenarios the inner transaction writes before the outer one does; PostgreSQL or MySQL don't need that ordering unless both touch the same rows.

```java
import java.nio.file.*;                                                         // the temp database file
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // lists

public class Propagations {                                                     // a mini PlatformTransactionManager
    enum Propagation { REQUIRED, REQUIRES_NEW, NESTED, SUPPORTS, MANDATORY, NOT_SUPPORTED, NEVER } // Spring's seven
    static class IllegalTransactionStateException extends RuntimeException { IllegalTransactionStateException(String m) { super(m); } } // Spring's names
    static class UnexpectedRollbackException extends RuntimeException { UnexpectedRollbackException(String m) { super(m); } } // for rollback-only
    static class PaymentDeclinedException extends Exception { PaymentDeclinedException() { super("card declined"); } } // a checked exception
    interface Work { void run() throws Exception; }                             // a method body

    static class Tx { final int no; final Connection con; boolean rollbackOnly; Tx(int no, Connection con) { this.no = no; this.con = con; } } // one physical transaction
    static final ThreadLocal<Tx> CURRENT = new ThreadLocal<>();                 // bound to the thread, like TransactionSynchronizationManager
    static String url; static int txCount = 0; static String indent = "";       // database, numbering, log indentation

    static void log(String s) { System.out.println(indent + s); }               // indented log line
    static Tx begin() throws SQLException {                                     // a new physical transaction
        Connection c = DriverManager.getConnection(url); c.setAutoCommit(false); // from the "pool"
        Tx t = new Tx(++txCount, c); log("begin tx" + t.no + " (new connection)"); return t; // log it
    }                                                                           // end begin
    static boolean rollbackOn(Throwable e, List<Class<?>> rollbackFor) {        // the rollback rules
        if (e instanceof RuntimeException || e instanceof Error) return true;   // the default
        for (Class<?> c : rollbackFor) if (c.isInstance(e)) return true;        // rollbackFor = ... (subclasses too)
        return false;                                                           // checked: commit
    }                                                                           // end rollbackOn

    static void insert(String name) throws SQLException {                       // a repository call
        Tx t = CURRENT.get();                                                   // the bound transaction, if any
        Connection c = t != null ? t.con : DriverManager.getConnection(url);    // none: a fresh autocommit connection
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO events (name) VALUES (?)")) { ps.setString(1, name); ps.executeUpdate(); } // write
        log("insert '" + name + "'" + (t != null ? " in tx" + t.no : " (no transaction: autocommit)")); // where it went
        if (t == null) c.close();                                               // close the one-off connection
    }                                                                           // end insert

    static void tx(String method, Propagation p, List<Class<?>> rollbackFor, Work body) throws Exception { // the interceptor
        Tx existing = CURRENT.get(), mine = null; Savepoint sp = null; boolean suspended = false; // what we start or join
        log(method + " [" + p + "]");                                           // the call
        indent += "  ";                                                         // nested log lines
        try {                                                                   // decide by propagation
            switch (p) {                                                        // Spring's rules
                case REQUIRED -> { if (existing == null) mine = begin(); else log("join tx" + existing.no); } // join or start
                case REQUIRES_NEW -> { if (existing != null) { log("suspend tx" + existing.no); suspended = true; } mine = begin(); } // always new
                case NESTED -> { if (existing == null) mine = begin(); else { sp = existing.con.setSavepoint(); log("savepoint in tx" + existing.no); } } // savepoint
                case SUPPORTS -> { if (existing != null) log("join tx" + existing.no); else log("no transaction"); } // either way
                case MANDATORY -> { if (existing == null) throw new IllegalTransactionStateException("No existing transaction found for transaction marked with propagation 'mandatory'"); log("join tx" + existing.no); } // must exist
                case NOT_SUPPORTED -> { if (existing != null) { log("suspend tx" + existing.no); suspended = true; } } // run without
                case NEVER -> { if (existing != null) throw new IllegalTransactionStateException("Existing transaction found for transaction marked with propagation 'never'"); log("no transaction"); } // must not exist
            }                                                                   // end switch
            CURRENT.set(mine != null ? mine : suspended ? null : existing);     // what the body sees
            try { body.run(); }                                                 // the method
            catch (Throwable e) {                                               // something escaped
                boolean rb = rollbackOn(e, rollbackFor);                        // match the rules
                log(e.getClass().getSimpleName() + " escaped -> " + (rb ? "rollback rule matches" : "no rollback rule: commit anyway")); // decision
                if (rb && mine != null) { mine.con.rollback(); log("rollback tx" + mine.no); mine = close(mine); } // our own: roll back
                else if (rb && sp != null) { existing.con.rollback(sp); log("rollback to savepoint in tx" + existing.no); sp = null; } // nested: partial
                else if (rb && existing != null && !suspended) { existing.rollbackOnly = true; log("mark tx" + existing.no + " rollback-only"); } // participating: doom it
                else if (!rb && mine != null) { mine.con.commit(); log("commit tx" + mine.no); } // no rule matched: commit, then rethrow
                else if (!rb && sp != null) { existing.con.releaseSavepoint(sp); log("release savepoint"); } // nested, no rule: keep the work
                throw e;                                                        // always rethrow
            }                                                                   // end catch
            if (sp != null) { existing.con.releaseSavepoint(sp); log("release savepoint"); } // nested success
            if (mine != null) {                                                 // we own a physical transaction: finish it
                if (mine.rollbackOnly) { mine.con.rollback(); log("rollback tx" + mine.no + " (it was marked rollback-only)"); // someone inside failed
                    throw new UnexpectedRollbackException("Transaction silently rolled back because it has been marked as rollback-only"); } // tell the caller
                mine.con.commit(); log("commit tx" + mine.no);                  // success
            }                                                                   // end finish
        } finally {                                                             // always
            if (mine != null) close(mine);                                      // return the connection
            CURRENT.set(existing);                                              // resume the caller's transaction
            if (suspended) log("resume tx" + existing.no);                      // say so
            indent = indent.substring(2);                                       // back out
        }                                                                       // end finally
    }                                                                           // end tx
    static Tx close(Tx t) throws SQLException { if (!t.con.isClosed()) t.con.close(); return null; } // release a connection

    static void scenario(String title, Work w) throws Exception {               // run one and show the table
        try (Connection c = DriverManager.getConnection(url); Statement s = c.createStatement()) { s.executeUpdate("DELETE FROM events"); } // empty table
        System.out.println("== " + title);                                      // heading
        try { w.run(); } catch (Exception e) { System.out.println("caller got " + e.getClass().getSimpleName() + ": " + e.getMessage()); } // what the caller sees
        List<String> rows = new ArrayList<>();                                  // what was really saved
        try (Connection c = DriverManager.getConnection(url); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT name FROM events ORDER BY rowid")) { while (rs.next()) rows.add(rs.getString(1)); } // read it
        System.out.println("table: " + rows);                                   // the result
    }                                                                           // end scenario

    public static void main(String[] args) throws Exception {                   // entry point
        Path dir = Files.createTempDirectory("tx-demo");                        // a private folder
        url = "jdbc:minisqlite:" + dir.resolve("shop.db") + "?busy_timeout=0";  // a file shared by all connections
        try {                                                                   // the demo
            try (Connection c = DriverManager.getConnection(url); Statement s = c.createStatement()) { s.executeUpdate("CREATE TABLE events (name TEXT)"); } // schema
            List<Class<?>> none = List.of();                                    // default rules
            scenario("1. checked exception, default rules", () -> tx("pay", Propagation.REQUIRED, none, () -> { insert("payment attempt"); throw new PaymentDeclinedException(); })); // commits!
            scenario("2. checked exception, rollbackFor = Exception.class", () -> tx("pay", Propagation.REQUIRED, List.of(Exception.class), () -> { insert("payment attempt"); throw new PaymentDeclinedException(); })); // rolls back
            scenario("3. inner REQUIRED fails, outer catches it", () -> tx("placeOrder", Propagation.REQUIRED, none, () -> { // the classic surprise
                insert("order");                                                // outer work
                try { tx("reserveStock", Propagation.REQUIRED, none, () -> { insert("reservation"); throw new IllegalStateException("out of stock"); }); } // inner fails
                catch (IllegalStateException e) { log("placeOrder caught: " + e.getMessage()); } })); // "handled"... but tx is doomed
            scenario("4. same, but inner is NESTED", () -> tx("placeOrder", Propagation.REQUIRED, none, () -> { // savepoint instead
                insert("order");                                                // outer work
                try { tx("reserveStock", Propagation.NESTED, none, () -> { insert("reservation"); throw new IllegalStateException("out of stock"); }); } // inner fails
                catch (IllegalStateException e) { log("placeOrder caught: " + e.getMessage()); } })); // outer can still commit
            scenario("5. REQUIRES_NEW audit survives the outer rollback", () -> tx("placeOrder", Propagation.REQUIRED, none, () -> { // independent commit
                tx("audit", Propagation.REQUIRES_NEW, none, () -> insert("audit: order attempted")); // its own connection
                insert("order");                                                // outer work
                throw new IllegalStateException("payment service down"); }));   // outer fails
            scenario("6. MANDATORY without a transaction", () -> tx("reserveStock", Propagation.MANDATORY, none, () -> insert("reservation"))); // refused
            scenario("7. NEVER inside a transaction", () -> tx("placeOrder", Propagation.REQUIRED, none, () -> tx("report", Propagation.NEVER, none, () -> insert("report")))); // refused, and the outer rolls back
            scenario("8. NOT_SUPPORTED inside a transaction", () -> tx("placeOrder", Propagation.REQUIRED, none, () -> { // suspend, autocommit
                tx("logVisit", Propagation.NOT_SUPPORTED, none, () -> insert("visit")); // outside any transaction
                insert("order"); throw new IllegalStateException("boom"); }));  // outer rolls back
        } finally {                                                             // clean up the temp folder
            try (var files = Files.walk(dir)) { files.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); } // delete files, then the folder
            System.out.println("temp database deleted: " + !Files.exists(dir)); // proof
        }                                                                       // end finally
    }                                                                           // end main
}                                                                               // end class
```

```text
== 1. checked exception, default rules
pay [REQUIRED]
  begin tx1 (new connection)
  insert 'payment attempt' in tx1
  PaymentDeclinedException escaped -> no rollback rule: commit anyway
  commit tx1
caller got PaymentDeclinedException: card declined
table: [payment attempt]
== 2. checked exception, rollbackFor = Exception.class
pay [REQUIRED]
  begin tx2 (new connection)
  insert 'payment attempt' in tx2
  PaymentDeclinedException escaped -> rollback rule matches
  rollback tx2
caller got PaymentDeclinedException: card declined
table: []
== 3. inner REQUIRED fails, outer catches it
placeOrder [REQUIRED]
  begin tx3 (new connection)
  insert 'order' in tx3
  reserveStock [REQUIRED]
    join tx3
    insert 'reservation' in tx3
    IllegalStateException escaped -> rollback rule matches
    mark tx3 rollback-only
  placeOrder caught: out of stock
  rollback tx3 (it was marked rollback-only)
caller got UnexpectedRollbackException: Transaction silently rolled back because it has been marked as rollback-only
table: []
== 4. same, but inner is NESTED
placeOrder [REQUIRED]
  begin tx4 (new connection)
  insert 'order' in tx4
  reserveStock [NESTED]
    savepoint in tx4
    insert 'reservation' in tx4
    IllegalStateException escaped -> rollback rule matches
    rollback to savepoint in tx4
  placeOrder caught: out of stock
  commit tx4
table: [order]
== 5. REQUIRES_NEW audit survives the outer rollback
placeOrder [REQUIRED]
  begin tx5 (new connection)
  audit [REQUIRES_NEW]
    suspend tx5
    begin tx6 (new connection)
    insert 'audit: order attempted' in tx6
    commit tx6
    resume tx5
  insert 'order' in tx5
  IllegalStateException escaped -> rollback rule matches
  rollback tx5
caller got IllegalStateException: payment service down
table: [audit: order attempted]
== 6. MANDATORY without a transaction
reserveStock [MANDATORY]
caller got IllegalTransactionStateException: No existing transaction found for transaction marked with propagation 'mandatory'
table: []
== 7. NEVER inside a transaction
placeOrder [REQUIRED]
  begin tx7 (new connection)
  report [NEVER]
  IllegalTransactionStateException escaped -> rollback rule matches
  rollback tx7
caller got IllegalTransactionStateException: Existing transaction found for transaction marked with propagation 'never'
table: []
== 8. NOT_SUPPORTED inside a transaction
placeOrder [REQUIRED]
  begin tx8 (new connection)
  logVisit [NOT_SUPPORTED]
    suspend tx8
    insert 'visit' (no transaction: autocommit)
    resume tx8
  insert 'order' in tx8
  IllegalStateException escaped -> rollback rule matches
  rollback tx8
caller got IllegalStateException: boom
table: [visit]
temp database deleted: true
```

What the eight results teach:
1. **A checked exception commits** whatever was written before it, and the caller still gets the exception. A "payment attempt" row is saved even though the method failed. Use `rollbackFor`, or make business exceptions unchecked.
2. **`rollbackFor = Exception.class`** makes the checked exception roll back.
3. **Catching an inner `REQUIRED` failure doesn't save the transaction.** The inner scope already marked the shared physical transaction rollback-only, so the outer commit becomes a rollback, and Spring throws `UnexpectedRollbackException` so the caller isn't told "done" when nothing was saved.
4. **`NESTED` rolls back only to the savepoint**, so the outer work commits. It needs JDBC savepoints (`DataSourceTransactionManager`); with JPA the database part rolls back but entities already in the persistence context keep their changes, so redesign instead of relying on it.
5. **`REQUIRES_NEW` commits on its own connection** and survives the outer rollback: right for audit logs and "attempt" records.
6. and 7. **`MANDATORY` and `NEVER` are guards** that fail fast when the caller's transaction situation is wrong.
8. **`NOT_SUPPORTED` suspends the transaction**, so its write autocommits and survives.

**Dry run 3: scenario 3, the shared transaction's state**

| Step | Logical scope | Physical tx3 | `rollbackOnly` | Table (as tx3 sees it) |
|---|---|---|---|---|
| `placeOrder` starts | outer, new | begun on connection A | false | [] |
| `insert 'order'` | outer | uses A | false | [order] |
| `reserveStock` starts | inner, joins | same A | false | [order] |
| `insert 'reservation'` | inner | uses A | false | [order, reservation] |
| `IllegalStateException` escapes inner | inner ends | still open (not the inner scope's to end) | **true** | [order, reservation] |
| `placeOrder` catches it, returns normally | outer ends | outer owns it: wants to commit, sees the flag | true | |
| finish | | **rollback** | | [] (committed nothing) |
| caller | | | | gets `UnexpectedRollbackException` |

**The `REQUIRES_NEW` connection-pool trap.** The outer transaction keeps its connection while the inner one takes a second. With a pool of 10 connections and 10 concurrent requests, every request holds one connection and waits for a second that never comes: all threads block until the pool's timeout (HikariCP's default `connectionTimeout` is 30 seconds), then fail with "Connection is not available, request timed out". Spring's documentation says not to use `REQUIRES_NEW` unless the pool is larger than the number of concurrent threads by at least one. Keep `REQUIRES_NEW` rare and short, or move the independent work (audit, outbox) outside the outer transaction.

## 11. Optimistic locking with `@Version`: no lost updates
> **In one line:** with a `@Version` column, every `UPDATE` says `WHERE id = ? AND version = ?` and increments the version; if another transaction changed the row first, zero rows match and Hibernate throws instead of silently overwriting.
>
> **Picture:** a shared document with a revision number: you may save only if the revision is still the one you opened; otherwise you're told to reload.

Without a version, two users who load the same order and both save cause a **lost update**: the second save overwrites the first without anyone noticing. The program shows the lost update, then the same race with a version check and a retry, on real SQLite with two connections:

```java
import java.nio.file.*;                                                         // temp folder
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // comparator

public class OptimisticLock {                                                   // lost update vs @Version
    static String url;                                                          // shared database file

    static class OptimisticLockException extends RuntimeException { OptimisticLockException(String m) { super(m); } } // JPA's exception

    static long[] load(Connection c, int id) throws SQLException {              // SELECT total, version
        try (PreparedStatement ps = c.prepareStatement("SELECT total, version FROM orders WHERE id = ?")) { // the read
            ps.setInt(1, id); try (ResultSet rs = ps.executeQuery()) { rs.next(); return new long[]{rs.getLong(1), rs.getLong(2)}; } // total, version
        }                                                                       // close
    }                                                                           // end load

    static void saveNoVersion(Connection c, int id, long total) throws SQLException { // what an entity without @Version does
        try (PreparedStatement ps = c.prepareStatement("UPDATE orders SET total = ? WHERE id = ?")) { ps.setLong(1, total); ps.setInt(2, id); ps.executeUpdate(); } // blind overwrite
    }                                                                           // end saveNoVersion

    static void saveVersioned(Connection c, int id, long total, long version) throws SQLException { // what Hibernate does with @Version
        try (PreparedStatement ps = c.prepareStatement("UPDATE orders SET total = ?, version = ? WHERE id = ? AND version = ?")) { // checked update
            ps.setLong(1, total); ps.setLong(2, version + 1); ps.setInt(3, id); ps.setLong(4, version); // new version, old version
            if (ps.executeUpdate() == 0) throw new OptimisticLockException("Row was updated or deleted by another transaction: Order#" + id + " (expected version " + version + ")"); // someone was faster
        }                                                                       // close
    }                                                                           // end saveVersioned

    static long total(int id) throws SQLException { try (Connection c = DriverManager.getConnection(url)) { return load(c, id)[0]; } } // a fresh read

    public static void main(String[] args) throws Exception {                   // entry point
        Path dir = Files.createTempDirectory("lock-demo");                      // private folder
        url = "jdbc:minisqlite:" + dir.resolve("shop.db") + "?busy_timeout=0";  // a file both users share
        try (Connection setup = DriverManager.getConnection(url); Statement s = setup.createStatement(); // the schema
             Connection ana = DriverManager.getConnection(url); Connection bo = DriverManager.getConnection(url)) { // two users, two connections
            s.executeUpdate("CREATE TABLE orders (id INTEGER PRIMARY KEY, total INTEGER, version INTEGER)"); // with a version column
            s.executeUpdate("INSERT INTO orders VALUES (1, 1000, 0), (2, 1000, 0)"); // two identical orders
            long[] a = load(ana, 1), b = load(bo, 1);                           // both read total 1000
            saveNoVersion(ana, 1, a[0] + 100);                                  // Ana adds a 100 item
            saveNoVersion(bo, 1, b[0] - 50);                                    // Bo applies a 50 discount to what he read
            System.out.println("without @Version: total = " + total(1) + " (expected 1050: Ana's +100 is lost)"); // the lost update
            a = load(ana, 2); b = load(bo, 2);                                  // both read total 1000, version 0
            saveVersioned(ana, 2, a[0] + 100, a[1]);                            // Ana wins: version 0 -> 1
            System.out.println("with @Version: Ana saved, version now " + load(ana, 2)[1]); // her save
            for (int attempt = 1; ; attempt++) {                                // Bo's save, retried like @Retryable would
                try {                                                           // one attempt
                    saveVersioned(bo, 2, b[0] - 50, b[1]);                      // with the version he read
                    System.out.println("  attempt " + attempt + ": saved");     // success
                    break;                                                      // done
                } catch (OptimisticLockException e) {                           // stale data
                    System.out.println("  attempt " + attempt + ": " + e.getMessage()); // the conflict
                    b = load(bo, 2);                                            // reload: total 1100, version 1
                }                                                               // end try
            }                                                                   // end retry
            System.out.println("with @Version: total = " + total(2) + " (both changes kept)"); // 1100 - 50
        } finally {                                                             // clean up
            try (var files = Files.walk(dir)) { files.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); } // delete files, then the folder
        }                                                                       // end finally
    }                                                                           // end main
}                                                                               // end class
```

```text
without @Version: total = 950 (expected 1050: Ana's +100 is lost)
with @Version: Ana saved, version now 1
  attempt 1: Row was updated or deleted by another transaction: Order#2 (expected version 0)
  attempt 2: saved
with @Version: total = 1050 (both changes kept)
```

In Spring the exception arrives as `ObjectOptimisticLockingFailureException` (a `DataAccessException`, so it rolls back). The usual handling:
- **Retry the whole transaction** for automatic operations (re-read, re-apply, save), a few times at most. Spring Framework 7's `@Retryable` (or Spring Retry) wraps the transactional method from outside, so each attempt gets a fresh transaction.
- **Return 409 Conflict** for user edits (Day 13), ideally with the version sent to the client as an `ETag` and checked with `If-Match` (Day 7).
- **Pessimistic locking** (`@Lock(LockModeType.PESSIMISTIC_WRITE)` → `SELECT ... FOR UPDATE`) blocks other writers instead of failing them. Use it for short, hot rows such as a stock counter, with a lock timeout, and expect deadlocks if two transactions lock rows in different orders.

## 12. Where transactions belong, and how long they last
> **In one line:** put `@Transactional` on service methods that form one business operation, keep them short, and never wait on a network call while holding a database transaction.
>
> **Picture:** a bank teller's window: you step up with your paperwork ready; you don't hold the window while you phone your accountant.

The rules:
- **Service layer, not controllers or repositories.** One use case = one transaction. Spring Data repository methods already run in their own transaction (read-only for finders), so a service calling two repository methods **without** `@Transactional` commits twice: half the work can survive a failure.
- **Short.** A transaction holds a pooled connection and row locks until it ends. A 2-second HTTP call to a payment provider inside it holds both for 2 seconds; with a 10-connection pool, 5 such requests per second exhaust it.
- **Remote calls outside.** Call the payment API before the transaction (and record the result), or after commit using `@TransactionalEventListener(phase = AFTER_COMMIT)` (Day 19) or the outbox pattern (Day 20), so you never send an email for an order that then rolled back.
- **Don't swallow exceptions** you want to roll back on, and don't catch an inner `REQUIRED` failure expecting the outer work to commit (section 10).
- **Async work runs in another thread with no transaction.** `@Async` methods and `CompletableFuture` tasks don't see the caller's transaction or its uncommitted data.

```java
// not run
@Service                                                                        // a bean
public class CheckoutService {                                                  // one use case
    private final PaymentClient payments; private final OrderRepository orders; private final ApplicationEventPublisher events; // collaborators
    public CheckoutService(PaymentClient p, OrderRepository o, ApplicationEventPublisher e) { payments = p; orders = o; events = e; } // injected

    public OrderView checkout(CheckoutRequest req) {                            // NOT transactional: it calls the network
        PaymentResult paid = payments.charge(req.card(), req.amount());         // seconds, outside any transaction
        return saveOrder(req, paid);                                            // a call to another bean would be better (self-invocation!)
    }                                                                           // end checkout

    @Transactional                                                              // milliseconds: just the database work
    public OrderView saveOrder(CheckoutRequest req, PaymentResult paid) {       // must be called through the proxy
        Order o = orders.save(Order.paid(req, paid.reference()));               // INSERT at flush
        events.publishEvent(new OrderPaid(o.getId()));                          // delivered AFTER_COMMIT to listeners
        return OrderView.from(o);                                               // a DTO
    }                                                                           // end saveOrder
}                                                                               // end CheckoutService
```

As the comment says, `checkout` calling `saveOrder` on `this` skips the proxy (the Day 12 self-invocation trap). In real code, put `saveOrder` in a separate `OrderWriter` bean, or use `TransactionTemplate` inside `checkout`.

## 13. How it works inside: how Spring Data turns a method name into a query
> **In one line:** Spring Data creates a JDK proxy for your repository interface and, at startup, parses each method name (`findBy`, properties joined by `And`/`Or`, operator keywords, `OrderBy`) into a query, failing startup if a property doesn't exist.
>
> **Picture:** a clerk who reads your request form's title, "find orders by status and total greater than, newest first", and writes the database query from it.

The program implements a useful subset of the parser (subject, `Top`/`First`, property paths including nested ones like `CustomerCity`, the common operator keywords, `IgnoreCase`, `OrderBy`) and puts it behind a real `java.lang.reflect.Proxy`, as Spring Data does:

```java
import java.lang.reflect.*;                                                     // Proxy
import java.util.*;                                                             // maps and lists

public class DerivedQueries {                                                   // method name -> JPQL
    static final Map<String, Map<String, String>> MODEL = Map.of(               // entity -> property -> type
        "Order", Map.of("id", "Long", "status", "String", "total", "Long", "createdAt", "Instant", "customer", "Customer"), // the root
        "Customer", Map.of("id", "Long", "name", "String", "city", "String"));  // a related entity
    static final String[][] OPS = {                                             // keyword suffix -> JPQL template (longest first)
        {"IsNotNull", "%s is not null"}, {"IsNull", "%s is null"}, {"GreaterThanEqual", "%s >= ?"}, {"GreaterThan", "%s > ?"}, // null checks, comparisons
        {"LessThanEqual", "%s <= ?"}, {"LessThan", "%s < ?"}, {"Between", "%s between ? and ?"}, {"NotIn", "%s not in ?"}, // more
        {"In", "%s in ?"}, {"StartingWith", "%s like ?"}, {"EndingWith", "%s like ?"}, {"Containing", "%s like ?"}, {"Like", "%s like ?"}, // text (Spring adds the % to the value)
        {"True", "%s = true"}, {"False", "%s = false"}, {"Not", "%s <> ?"}};    // booleans, inequality

    static String path(String camel, String type) {                             // CustomerCity -> customer.city (Spring tries the whole, then splits from the right)
        String whole = Character.toLowerCase(camel.charAt(0)) + camel.substring(1); // as one property
        if (MODEL.get(type).containsKey(whole)) return whole;                   // found as is
        for (int i = camel.length() - 1; i > 0; i--)                            // split points, right to left
            if (Character.isUpperCase(camel.charAt(i))) {                       // at a capital letter
                String head = Character.toLowerCase(camel.charAt(0)) + camel.substring(1, i); // the left part
                String sub = MODEL.get(type).get(head);                         // its type
                if (sub != null && MODEL.containsKey(sub)) return head + "." + path(camel.substring(i), sub); // an entity: go deeper
            }                                                                   // end split
        throw new IllegalArgumentException("No property '" + whole + "' found for type '" + type + "'"); // Spring Data's PropertyReferenceException
    }                                                                           // end path

    static String toJpql(String method) {                                       // the parser
        String m = method; String select = "select o from Order o";             // defaults
        String limit = "";                                                      // Top/First
        java.util.regex.Matcher sub = java.util.regex.Pattern.compile("^(find|read|get|query|count|exists|delete)(?:(?:Top|First)(\\d*))?(Distinct)?By(.*)$").matcher(m); // the subject
        if (!sub.matches()) throw new IllegalArgumentException("not a derived query: " + method); // e.g. "search(...)"
        if (sub.group(1).equals("count")) select = "select count(o) from Order o"; // countBy
        if (sub.group(1).equals("exists")) { select = "select o.id from Order o"; limit = " [limit 1: true if a row comes back]"; } // existsBy
        if (sub.group(1).equals("delete")) limit = " [then em.remove() each result]"; // deleteBy loads the entities first
        if (sub.group(3) != null) select = select.replace("select o", "select distinct o"); // Distinct
        if (sub.group(2) != null) limit = " [limit " + (sub.group(2).isEmpty() ? "1" : sub.group(2)) + "]"; // Top3, First
        String rest = sub.group(4), order = "";                                 // the predicate and ordering
        int ob = rest.indexOf("OrderBy");                                       // ordering part
        if (ob >= 0) {                                                          // there is one
            List<String> parts = new ArrayList<>();                             // each sort property
            for (String s : rest.substring(ob + 7).split("(?<=Asc|Desc)(?=[A-Z])")) { // OrderByStatusAscIdDesc
                boolean desc = s.endsWith("Desc");                              // direction
                String prop = s.replaceAll("(Asc|Desc)$", "");                  // the property
                parts.add("o." + path(prop, "Order") + (desc ? " desc" : " asc")); // one sort key
            }                                                                   // end sort keys
            order = " order by " + String.join(", ", parts);                    // the clause
            rest = rest.substring(0, ob);                                       // the predicate
        }                                                                       // end ordering
        List<String> ors = new ArrayList<>(), notes = new ArrayList<>(); int param = 0; // OR groups, LIKE notes, parameter numbering
        for (String orPart : rest.split("Or(?=[A-Z])")) {                       // split on Or
            List<String> ands = new ArrayList<>();                              // AND terms
            for (String term : orPart.split("And(?=[A-Z])")) {                  // split on And
                boolean ic = term.endsWith("IgnoreCase"); if (ic) term = term.substring(0, term.length() - 10); // IgnoreCase
                String tpl = "%s = ?";                                          // default: equals
                String kw = "";                                                 // the operator keyword found
                for (String[] op : OPS) if (term.endsWith(op[0]) && term.length() > op[0].length()) { tpl = op[1]; kw = op[0]; term = term.substring(0, term.length() - op[0].length()); break; } // operator keyword
                String p = "o." + path(term, "Order");                          // the property path
                if (ic) p = "upper(" + p + ")";                                 // case-insensitive
                String jp = String.format(tpl, p);                              // fill the property
                java.util.regex.Matcher q = java.util.regex.Pattern.compile("\\?").matcher(jp); StringBuilder sb = new StringBuilder(); // each bare ?
                while (q.find()) q.appendReplacement(sb, "?" + (++param));     // becomes ?1, ?2, ...
                jp = q.appendTail(sb).toString();                              // the numbered term
                if (kw.equals("StartingWith")) notes.add("?" + param + " = value + '%'"); // how Spring binds it
                if (kw.equals("EndingWith")) notes.add("?" + param + " = '%' + value"); // suffix match
                if (kw.equals("Containing")) notes.add("?" + param + " = '%' + value + '%'"); // substring match
                if (ic) jp = jp.replaceAll("\\?(\\d+)", "upper(?$1)");          // upper(?1)
                ands.add(jp);                                                   // one term
            }                                                                   // end ands
            ors.add(String.join(" and ", ands));                                // one OR group
        }                                                                       // end ors
        return select + " where " + String.join(" or ", ors) + order + limit + (notes.isEmpty() ? "" : " {" + String.join("; ", notes) + "}"); // the query
    }                                                                           // end toJpql

    interface OrderRepository {                                                 // what you would write
        List<Object> findByStatusAndTotalGreaterThanOrderByIdDesc(String s, long t); // two terms, ordering
        List<Object> findTop3ByCustomerCityIgnoreCaseOrderByCreatedAtDesc(String city); // nested path, top 3
        long countByStatusIn(List<String> statuses);                            // count
        List<Object> findByCreatedAtBetweenOrCustomerNameStartingWith(Object from, Object to, String prefix); // OR, two parameters
        List<Object> findByCustomerIsNull();                                    // no parameter
    }                                                                           // end OrderRepository

    public static void main(String[] args) throws Exception {                   // entry point
        OrderRepository repo = (OrderRepository) Proxy.newProxyInstance(OrderRepository.class.getClassLoader(), // a JDK proxy, like Spring Data's
            new Class<?>[]{OrderRepository.class}, (proxy, method, a) -> {      // every call lands here
                System.out.println(method.getName() + "\n  -> " + toJpql(method.getName())); // the derived query
                return method.getReturnType() == long.class ? 0L : List.of();   // a dummy result
            });                                                                 // end proxy
        repo.findByStatusAndTotalGreaterThanOrderByIdDesc("PAID", 500);         // call through the proxy
        repo.findTop3ByCustomerCityIgnoreCaseOrderByCreatedAtDesc("chennai");   // nested path
        repo.countByStatusIn(List.of("NEW", "PAID"));                           // count
        repo.findByCreatedAtBetweenOrCustomerNameStartingWith(null, null, "A"); // OR
        repo.findByCustomerIsNull();                                            // no parameters
        System.out.println("existsByStatus\n  -> " + toJpql("existsByStatus")); // exists
        for (String bad : List.of("findByStatuz", "findByCustomerZip"))         // typos: startup failures in Spring
            try { toJpql(bad); } catch (IllegalArgumentException e) { System.out.println(bad + "\n  -> " + e.getMessage()); } // the error
    }                                                                           // end main
}                                                                               // end class
```

```text
findByStatusAndTotalGreaterThanOrderByIdDesc
  -> select o from Order o where o.status = ?1 and o.total > ?2 order by o.id desc
findTop3ByCustomerCityIgnoreCaseOrderByCreatedAtDesc
  -> select o from Order o where upper(o.customer.city) = upper(?1) order by o.createdAt desc [limit 3]
countByStatusIn
  -> select count(o) from Order o where o.status in ?1
findByCreatedAtBetweenOrCustomerNameStartingWith
  -> select o from Order o where o.createdAt between ?1 and ?2 or o.customer.name like ?3 {?3 = value + '%'}
findByCustomerIsNull
  -> select o from Order o where o.customer is null
existsByStatus
  -> select o.id from Order o where o.status = ?1 [limit 1: true if a row comes back]
findByStatuz
  -> No property 'statuz' found for type 'Order'
findByCustomerZip
  -> No property 'zip' found for type 'Customer'
```

The real parser (`PartTree` in Spring Data Commons) supports more keywords (`Exists`, `Near`, `Within`, `Regex`, `Empty`, `Before`/`After`, ...), uses `_` to force a split in a property path, and checks the parameter count. The important consequences:
- **A typo fails at startup** with `No property 'statuz' found for type 'Order'`, not at the first call. That's a good reason to prefer derived queries for simple cases.
- **Long names become unreadable** past two or three conditions. Switch to `@Query` with JPQL, a `Specification`, or Querydsl.
- **`deleteBy...` loads the entities and removes them one by one** (so cascades and callbacks run): N `DELETE` statements. For bulk deletes, use a `@Modifying @Query("delete from Order o where ...")`, which skips the persistence context.

## 14. Seeing the SQL and testing persistence code
> **In one line:** turn on SQL logging while developing, assert query counts in tests so N+1 can't come back, and test repositories against the same database engine you run in production.
>
> **Picture:** a flight recorder for every query, and a rule that the black box is checked after every test flight.

Ways to see what Hibernate sends:
- **`logging.level.org.hibernate.SQL=debug`** prints each statement (better than `spring.jpa.show-sql=true`, which writes to stdout and bypasses the logger). Add `logging.level.org.hibernate.orm.jdbc.bind=trace` for bound values.
- **`spring.jpa.properties.hibernate.generate_statistics=true`** logs a summary per session (statements, entities loaded, flushes). Use it in tests, not in production.
- **A datasource proxy** (for example `datasource-proxy`) counts statements per request or per test.

A repository slice test (not run):

```java
// not run
@DataJpaTest                                                                    // JPA beans only; each test runs in a transaction that rolls back
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)    // don't swap in an embedded database
@Testcontainers                                                                 // start real PostgreSQL in Docker (Day 17)
class OrderRepositoryTest {                                                     // the slice
    @Container @ServiceConnection                                               // Boot wires the container's URL
    static PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:17"); // the same engine as production

    @Autowired OrderRepository orders;                                          // the real repository
    @Autowired TestEntityManager em;                                            // persist fixtures, flush, clear
    @Autowired EntityManagerFactory emf;                                        // for Hibernate statistics

    @Test                                                                       // one case
    void findWithLinesUsesOneQuery() {                                          // guards against N+1
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();    // needs generate_statistics=true
        em.persistAndFlush(TestData.customerWithOrders(3));                     // INSERTs
        em.clear();                                                             // empty the persistence context, or nothing is loaded from the database
        stats.clear();                                                          // count from here
        List<Order> result = orders.findWithLines(1L);                          // the query under test
        result.forEach(o -> o.getLines().size());                               // touch the lazy data
        assertThat(stats.getPrepareStatementCount()).isEqualTo(1);              // one query, not 1 + N
    }                                                                           // end test
}                                                                               // end class
```

Two testing traps:
- **The test transaction rolls back at the end and never commits**, so flush-time failures (constraints, `@Version` checks) may never run unless you call `flush()`, and `AFTER_COMMIT` listeners never fire.
- **Without `em.clear()`, a "load" returns the object you just saved** from the persistence context, so lazy-loading and mapping bugs stay hidden.

## 15. Common mistakes
> **In one line:** most JPA bugs are SQL you didn't see (N+1, eager loading, flush order), changes that never reach the database (detached objects, read-only transactions, missing proxies), and transactions that roll back when you didn't expect, or don't when you did.
>
> **Picture:** a librarian who files everything at closing time: helpful, until you forget she exists.

| Mistake | What goes wrong | Fix |
|---|---|---|
| Looping over parents and touching a lazy collection | 1 + N queries (section 7) | Join fetch / `@EntityGraph`, batch fetching, or a DTO query |
| Leaving `@ManyToOne` at its EAGER default | Every order query also loads customers, often by N extra queries | `fetch = FetchType.LAZY` on every to-one |
| Relying on `open-in-view=true` | Lazy loads from controllers and JSON, a connection held per request | `spring.jpa.open-in-view=false`; fetch in the service; return DTOs |
| Returning entities from controllers | `LazyInitializationException`, infinite JSON recursion, leaked fields | DTOs mapped inside the transaction |
| `join fetch` on a collection with `Pageable` | All rows loaded and paged in memory (`HHH90003004`) | Page the ids first, then fetch children with `IN` |
| Join-fetching two `List` collections | `MultipleBagFetchException` (or a Cartesian product with `Set`) | One join fetch plus batch fetching, or two queries |
| Calling `save()` on a managed entity "to be safe" | Harmless but misleading; with `merge` on detached objects, an extra `SELECT` | Change the managed object; call `save` only for new entities |
| Modifying entities in a `readOnly = true` method | Changes are silently not flushed | A read-write transaction for writes |
| Deleting and re-inserting a row with the same unique key | Inserts flush before deletes: unique violation | Update the row instead, or `flush()` after the delete |
| A checked exception escaping a `@Transactional` method | The work before it **commits** | `rollbackFor = Exception.class`, unchecked business exceptions, or 6.2's `rollbackOn = ALL_EXCEPTIONS` |
| Catching an exception thrown by an inner `REQUIRED` method | `UnexpectedRollbackException` at the outer commit | Let it propagate, use `NESTED` (JDBC), or validate before calling |
| `@Transactional` on a `private` method, a self-call, or a `new` object | No transaction at all (Day 12) | A public or protected method on another bean, called through the proxy |
| An HTTP call inside a transaction | Connection and locks held for seconds; pool exhaustion | Call remote services before, or after commit (events, outbox) |
| `REQUIRES_NEW` in a hot path with a small pool | Threads deadlock waiting for a second connection | Pool > concurrent threads + 1, or move the work out |
| No `@Version` on entities edited by several users | Lost updates, silently | `@Version` + 409 or retry |
| `GenerationType.IDENTITY` for bulk inserts | Hibernate must insert immediately to learn each id, so JDBC batching is disabled | `SEQUENCE` with a pooled optimizer + `hibernate.jdbc.batch_size` |
| `spring.jpa.hibernate.ddl-auto=update` in production | Unreviewed schema changes, never drops or renames safely | `validate` + Flyway or Liquibase migrations |
| `equals`/`hashCode` on a generated id, or including lazy fields | Entities change hash after persist; lazy loads in `HashSet`s | Use a natural key, or id-based equals with a constant `hashCode` |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check mappings, fetch plans, transactions, locking, schema and tests before persistence code goes to review.
>
> **Picture:** the librarian's closing checklist: every shelf, every slip, every lock.

- [ ] **Mappings:** every to-one association is `LAZY`; collections are `LAZY` (the default) and initialised to empty; both sides of bidirectional relations are kept in sync by helper methods; `cascade` and `orphanRemoval` only on true parent-child relations.
- [ ] **Ids:** `SEQUENCE` (pooled) where inserts are frequent; `IDENTITY` accepted knowingly; `equals`/`hashCode` safe across persist.
- [ ] **Fetch plan per use case:** each list screen has a measured query count; join fetch or entity graphs for what it shows; `default_batch_fetch_size` set as a safety net; no collection fetch with paging.
- [ ] **Read paths:** read-only screens use DTO projections or `readOnly = true`; nothing lazy reaches controllers; `open-in-view=false`.
- [ ] **Transactions:** one `@Transactional` per use case on a service method called through the proxy; no remote calls inside; rollback rules cover checked exceptions where needed; no catching of inner `REQUIRED` failures.
- [ ] **Propagation:** `REQUIRES_NEW` only where independent commits are required, short, and with the pool sized for it; `NESTED` only with JDBC.
- [ ] **Concurrency:** `@Version` on entities that several actors edit; 409 or a bounded retry on `ObjectOptimisticLockingFailureException`; pessimistic locks short, ordered and with timeouts.
- [ ] **Flush surprises:** constraint violations surfaced with `flush()` where they must map to 409; no delete-then-insert of the same unique key.
- [ ] **Schema:** `ddl-auto=validate`; migrations reviewed; indexes for every foreign key and every `WHERE`/`ORDER BY` you added (Day 3).
- [ ] **Observability:** SQL logging in development; statement counts asserted in tests for key queries; slow query logging in production (Day 18).
- [ ] **Tests:** `@DataJpaTest` against the production engine (Testcontainers); `em.flush()` and `em.clear()` used so tests hit the database; one full `@SpringBootTest` for the transaction boundaries.

## 17. Interview questions with answers
> **In one line:** JPA questions check that you know entity states, the persistence context, flushing, lazy loading and N+1; transaction questions check rollback rules, propagation and the proxy traps.
>
> **Picture:** walking an interviewer through one day of the librarian's desk, from the first request to closing time.

1. **What's the difference between JPA, Hibernate and Spring Data JPA?** JPA is the standard API and annotations; Hibernate is an implementation of it (Boot's default); Spring Data JPA generates repository implementations on top of JPA (derived queries, paging, `@Query`).
2. **What are the entity states?** Transient (new, unknown to JPA), managed (in a persistence context; changes tracked), detached (was managed, context closed; changes ignored until `merge`), removed (scheduled for `DELETE` at flush).
3. **What is the persistence context, and what does it give you?** A per-transaction map of managed entities by id: repeated loads return the same object without SQL (identity and a first-level cache), and it enables dirty checking and write-behind (SQL sent at flush).
4. **Why don't you need to call `save()` after changing a loaded entity?** It's managed, so at flush Hibernate compares it with the snapshot taken at load time and issues the `UPDATE` itself.
5. **When does Hibernate flush?** Before commit, before a JPQL query that touches tables with pending changes (`AUTO` mode), and on explicit `flush()`. It sends inserts, then updates, then deletes, regardless of call order. Flushing is not committing.
6. **What is the N+1 problem, and how do you fix it?** One query for N parents plus one per parent for a lazy association. Fix with a join fetch or `@EntityGraph` for the use case, batch fetching (`@BatchSize`, `default_batch_fetch_size`) as a safety net, or a DTO projection; detect it with SQL logging or statement counts in tests.
7. **What causes `LazyInitializationException`?** Touching an uninitialised lazy association after the session/transaction closed (typically in a controller or JSON serialisation). Fetch what you need in the service, or map to DTOs inside the transaction; don't rely on open-in-view or `enable_lazy_load_no_trans`.
8. **What are the default fetch types?** `@ManyToOne` and `@OneToOne`: EAGER; `@OneToMany` and `@ManyToMany`: LAZY. Best practice: make everything LAZY and fetch per query.
9. **`persist` vs `merge`?** `persist` makes a new object managed (the `INSERT` follows at flush, or immediately with `IDENTITY`). `merge` copies a detached object's state onto a managed instance (loading it first if needed) and returns that instance; the argument stays detached. Spring Data's `save` calls `persist` for new entities (null id or null version) and `merge` otherwise.
10. **Which exceptions roll back a `@Transactional` method?** `RuntimeException` and `Error` by default; checked exceptions commit unless `rollbackFor` says otherwise (or `rollbackOn = ALL_EXCEPTIONS` since Spring 6.2). Exceptions caught inside the method don't count.
11. **Explain `REQUIRED`, `REQUIRES_NEW` and `NESTED`.** `REQUIRED` joins the existing transaction or starts one: one physical transaction, so an inner failure marks it rollback-only. `REQUIRES_NEW` suspends the caller's transaction and runs on a new connection that commits independently (beware pool exhaustion). `NESTED` creates a savepoint in the existing transaction so the inner part can roll back alone (JDBC only).
12. **What is `UnexpectedRollbackException`?** The outer `REQUIRED` scope tried to commit a transaction that an inner scope had marked rollback-only (for example because the caller caught the inner exception). Spring rolls back and throws it so the caller doesn't believe the work was committed.
13. **Why might `@Transactional` have no effect?** Self-invocation (a `this` call bypasses the proxy), a `private` or `final` method, an object created with `new`, the exception being caught, a checked exception, or a missing transaction manager for the resource you use.
14. **What does `readOnly = true` do?** It's a hint: Spring sets Hibernate's flush mode to `MANUAL` and makes the session read-only (no snapshots, less memory), and marks the JDBC connection read-only, which some setups use to route to replicas. Writes made in such a method are not flushed.
15. **What is optimistic locking, and when would you use pessimistic locking instead?** A `@Version` column checked in each `UPDATE`; a conflict throws `OptimisticLockException` instead of silently overwriting. Good for low-contention edits (retry or 409). Pessimistic locking (`SELECT ... FOR UPDATE` via `@Lock(PESSIMISTIC_WRITE)`) blocks competing writers; use it for short updates to hot rows, with timeouts and a consistent lock order.
16. **Why shouldn't you make an HTTP call inside a transaction?** The transaction holds a pooled connection and locks for the call's whole duration, so slow partners exhaust the pool and block other writers; and if the transaction then rolls back, the external effect (a charge, an email) can't be undone. Call before, or after commit.

## 18. Scenario-based questions
> **In one line:** persistence and transaction problems from real projects, and the first thing to check.
>
> **Picture:** the library's incident book: what happened, where to look, what to change.

1. **The orders page takes 3 seconds and the database shows hundreds of tiny `SELECT ... FROM customers WHERE id = ?` per request.** N+1 from an EAGER (default) `@ManyToOne customer` or a lazy one touched in a loop. Confirm with SQL logging or statistics, make the association `LAZY`, fetch it in the list query (`join fetch o.customer` or `@EntityGraph`), set `default_batch_fetch_size`, and add a test that asserts the query count.
2. **After setting `spring.jpa.open-in-view=false`, several endpoints fail with `LazyInitializationException`.** Those endpoints relied on lazy loading during JSON serialisation. Map to DTOs inside the service's transaction, with the needed associations fetched by the query; don't turn open-in-view back on.
3. **A payment failure is logged, but the order row is still in the database.** `PaymentDeclinedException` is checked, so the transaction committed the order inserted before it. Add `rollbackFor = PaymentDeclinedException.class` (or make it unchecked, or set `rollbackOn = ALL_EXCEPTIONS`), and add a test that checks the table after the failure.
4. **Users report "Transaction silently rolled back because it has been marked as rollback-only" when one item in a cart is out of stock.** `placeOrder` catches the exception from `reserveStock`, which is `REQUIRED` and already doomed the shared transaction. Check stock before calling (no exception for an expected case), let the exception propagate to a 409, or isolate the step with `NESTED` (plain JDBC) or a separate transaction if its work may legitimately stand alone.
5. **Under load, all requests hang for 30 seconds and then fail with "Connection is not available, request timed out after 30000ms".** Look for `REQUIRES_NEW` (each request holds one connection and waits for a second) or long transactions doing remote calls. Thread dumps show threads waiting in `HikariPool.getConnection`. Remove `REQUIRES_NEW` from the hot path or size the pool above the concurrency, and move remote calls out of transactions.
6. **Two support agents edit the same order; one agent's change disappears.** Lost update: no `@Version`. Add a version column (and a migration), return 409 with the current state on `ObjectOptimisticLockingFailureException`, and send the version as an `ETag` so the client can use `If-Match`.
7. **A nightly import of 1 million rows takes hours and memory keeps growing.** The persistence context keeps every inserted entity, and `IDENTITY` ids disable batching. Use `SEQUENCE` ids with `hibernate.jdbc.batch_size=50` and `order_inserts=true`, `flush()` and `clear()` every batch, or use JDBC batch inserts (Day 5) for pure loads.
8. **A "replace the customer's address" feature fails with a unique-constraint error, but only when the new address is the same as the old one.** It deletes the old address entity and persists a new one in one transaction, and inserts flush before deletes. Update the existing row instead (or `flush()` after the removal).
9. **Changes to an entity are saved even though nobody called `save()`.** Inside a transaction, a managed entity is tracked and dirty-checked; the change is flushed at commit. Fix: if you didn't mean to change it, work on a DTO copy, or mark read methods `@Transactional(readOnly = true)`. Prevent: don't modify entities you only meant to read.
10. **`@Transactional` on a `private` method or a method called from the same class doesn't start a transaction.** Proxies only intercept calls that come from outside, and never `private` methods (since Spring 6.0 class-based proxies also handle `protected` and package-private methods; interface-based JDK proxies still need public interface methods). Fix: make it public (or protected with a CGLIB proxy) and call it from another bean. Prevent: put `@Transactional` on public service methods that are entry points.
11. **`findAll()` on a big table causes an `OutOfMemoryError`.** It loads every row into memory (plus the persistence context). Fix: page (`findAll(PageRequest.of(i, 500))`), stream with a `Stream<T>` in a read-only transaction, or use a projection and a batch job. Prevent: never call unbounded `findAll()` on growing tables; review queries with row counts in mind.
12. **A long transaction that calls a payment API holds database locks and connections for seconds, and other requests queue up.** Remote calls inside a transaction keep the connection busy. Fix: do the remote call outside the transaction (validate, call, then a short transaction to save the result), with an outbox or idempotency for consistency. Prevent: keep transactions short and free of network calls.

## 19. Practice tasks
> **In one line:** the practice set turns today's persistence and transaction rules into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** a trainee librarian working through the tricky requests before the first busy Saturday.

The [Day 14 practice set](day-14-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on 500 random inputs.

Extensions you can run with only the JDK and the teaching driver:
1. Add a lazy `@ManyToOne`-style proxy to section 4's `EntityManager`: `getCustomer()` returns an object whose `getId()` needs no query but whose `getName()` does, and count the queries for a list of 10 orders with 3 distinct customers.
2. Extend section 7 with an entity graph for two levels (customers → orders → lines) and show the row explosion of joining both versus join + batch fetching.
3. Add `timeout` to section 10's transaction manager: record the start time and fail the next statement after the deadline with a `TransactionTimedOutException`.
4. Run section 11's race with 4 virtual threads, each adding 10 to the same order 25 times with retry, and show the final total is exactly 1000 more; then remove the version check and measure how much is lost.

## 20. Quick revision
> **In one line:** keep associations lazy and fetch per use case, let dirty checking write your changes, know when flush happens, and put short `@Transactional` boundaries on service methods with rollback rules and propagation you can explain.
>
> **Picture:** the librarian's desk card: lazy shelves, a trolley for each request, photocopies for every book, and a closing routine.

- **States:** transient → `persist` → managed → (close) → detached → `merge` → managed; `remove` → removed → `DELETE` at flush.
- **Persistence context:** same id → same object, no second query; dirty checking against snapshots at flush; no `save()` needed for managed entities.
- **Flush:** before commit, before overlapping JPQL queries, on `flush()`; inserts → updates → deletes; `readOnly` → `MANUAL`, nothing flushed.
- **Fetching:** to-one EAGER and to-many LAZY by default; make everything LAZY. N+1 = 1 + N; join fetch = 1; batch size B = 1 + ⌈N/B⌉. No collection fetch with paging; no two bag fetches.
- **Lazy errors:** `LazyInitializationException` after the transaction; fix by fetching in the service and returning DTOs; `open-in-view=false`.
- **Rollback rules:** `RuntimeException`/`Error` roll back; checked exceptions commit; `rollbackFor` or 6.2's `rollbackOn = ALL_EXCEPTIONS`; caught exceptions don't count.
- **Propagation:** `REQUIRED` joins (inner failure → rollback-only → `UnexpectedRollbackException`); `REQUIRES_NEW` suspends and uses a second connection (pool!); `NESTED` = savepoint (JDBC); `MANDATORY`/`NEVER` guard; `SUPPORTS`/`NOT_SUPPORTED` run with or without.
- **Locking:** `@Version` → `WHERE version = ?` → conflict exception → retry or 409; pessimistic `FOR UPDATE` for short hot rows.
- **Boundaries:** service layer, short, no remote calls inside, called through the proxy.

---

**Next:** [Day 14 practice problems](day-14-practice-problems.md), then [Day 15: REST API best practices](day-15-rest-best-practices.md): DTOs and mapping, pagination and sorting, versioning, and documenting the API with OpenAPI.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit fixed a scenario that said proxies intercept only public methods (Spring 6.0+ class-based proxies also advise protected and package-private ones, as section 6 says) and adds id-generation corners with a round-trip count.
>
> **Picture:** a ticket counter: asking the office for each ticket number one by one, or taking a roll of 50 numbered tickets and coming back when it runs out.

**Fixed in this audit:** scenario 10 said "proxies only intercept public calls". The Spring Framework reference: since 6.0, protected and package-visible methods are transactional on class-based (CGLIB) proxies; interface-based proxies still need public interface methods, and `private` methods and self-calls are never intercepted.

**More corners:**
- **`GenerationType.IDENTITY` disables JDBC insert batching** in Hibernate: it must run each `INSERT` immediately to learn the id. Use `SEQUENCE` for bulk inserts.
- **Sequence allocation:** `@SequenceGenerator` defaults to `allocationSize = 50`, and Hibernate's pooled optimizer hands out 50 ids per `nextval`. The database sequence must use the same `INCREMENT BY 50`, or Hibernate stops at startup (`hibernate.id.sequence.increment_size_mismatch_strategy` defaults to `EXCEPTION`); other writers using the sequence must respect the same blocks.
- **`GenerationType.AUTO` in Hibernate 6+** picks a sequence named `<entity>_SEQ` with increment 50 on databases that have sequences; older schemas built for Hibernate 5's shared `hibernate_sequence` need explicit mapping.
- **Batching is off unless you set it:** `spring.jpa.properties.hibernate.jdbc.batch_size=50` (plus `hibernate.order_inserts=true` and `order_updates=true` so statements for the same table group together).
- **`saveAll` on a new entity with a set id** calls `merge`, which first `SELECT`s each row to decide insert vs update; implement `Persistable<ID>.isNew()` or use a `@Version` field to skip that.
- **Flush order:** Hibernate's action queue runs inserts, then updates, then collection changes, then deletes. Deleting a row and inserting another with the same unique key in one transaction fails with a constraint violation unless you `flush()` after the delete.
- **`@Version` with a bulk JPQL `UPDATE`** doesn't increment the version automatically; add `version = version + 1` yourself (or use `UPDATE VERSIONED` in HQL).

**Internals, run on JDK 21:** statements sent to insert 1,000 new orders with batching set to 50, under three id strategies (a model of what Hibernate sends; each `nextval` and each batch is one round trip).

```java
public class IdStrategies {                                                     // round trips per id-generation strategy
    public static void main(String[] args) {                                    // entry point
        int rows = 1000, batch = 50;                                            // orders to insert, hibernate.jdbc.batch_size
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Strategy | Id fetches | Insert round trips | Total round trips |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        int identityInserts = rows;                                             // IDENTITY: no batching, one INSERT ... RETURNING per row
        System.out.println("| IDENTITY | 0 (returned by each insert) | " + identityInserts + " | " + identityInserts + " |"); // row 1
        int seq1Fetch = rows, seq1Ins = (rows + batch - 1) / batch;             // SEQUENCE allocationSize 1: nextval per row, batched inserts
        System.out.println("| SEQUENCE, allocationSize 1 | " + seq1Fetch + " | " + seq1Ins + " | " + (seq1Fetch + seq1Ins) + " |"); // row 2
        int alloc = 50, seq50Fetch = (rows + alloc - 1) / alloc, seq50Ins = (rows + batch - 1) / batch; // pooled: one nextval per 50 ids
        System.out.println("| SEQUENCE, allocationSize 50 (default) | " + seq50Fetch + " | " + seq50Ins + " | " + (seq50Fetch + seq50Ins) + " |"); // row 3
    }
}
```

```text
== DR1
| Strategy | Id fetches | Insert round trips | Total round trips |
|---|---|---|---|
| IDENTITY | 0 (returned by each insert) | 1000 | 1000 |
| SEQUENCE, allocationSize 1 | 1000 | 20 | 1020 |
| SEQUENCE, allocationSize 50 (default) | 20 | 20 | 40 |
```

**Dry run 4: round trips to insert 1,000 orders** (copied from the output above)

| Strategy | Id fetches | Insert round trips | Total round trips |
|---|---|---|---|
| IDENTITY | 0 (returned by each insert) | 1000 | 1000 |
| SEQUENCE, allocationSize 1 | 1000 | 20 | 1020 |
| SEQUENCE, allocationSize 50 (default) | 20 | 20 | 40 |

Reading it: `IDENTITY` costs a round trip per row because batching is impossible. A sequence with allocation size 1 batches the inserts but pays a `nextval` per row. The default pooled sequence needs only 20 fetches and 20 batches, 25 times fewer round trips than `IDENTITY`. The price: ids have gaps (a restart throws away the unused part of the block), which is fine for surrogate keys.

**Dry run 5: delete then re-insert the same unique email in one transaction**

| Code order | Action queue at flush | SQL order | Result |
|---|---|---|---|
| `remove(oldUser)`, `persist(newUser)` (same email) | delete queued, insert queued | `INSERT` first, `DELETE` last | unique violation |
| `remove(oldUser)`, `flush()`, `persist(newUser)` | delete flushed first | `DELETE`, then `INSERT` | works |

**More scenarios:**
13. **A nightly import of 200,000 rows with `saveAll` takes 40 minutes.** Entities use `IDENTITY` and `batch_size` isn't set, so every row is a separate round trip. Switch to a pooled sequence, set `hibernate.jdbc.batch_size`, flush and clear every batch, and keep the persistence context small.
14. **"Replace the user's address" fails with a unique-constraint error though the old row is deleted first in the code.** Hibernate flushes inserts before deletes. Flush after the delete, or update the existing row instead of delete-and-insert.
