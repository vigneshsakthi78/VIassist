# Day R11: Hibernate Mapping in Depth

**Track:** Fullstack roadmap, backend gaps (Month 3: Hibernate, Security, microservices). Practice: [day-R11-practice.md](day-R11-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).

**What this day fixes (from [../roadmap-coverage.md](../roadmap-coverage.md), M8):** Hibernate architecture (Partly), cascade types and orphanRemoval (Partly), inheritance mapping (Missing), composite primary keys (Missing), entity auditing with `@CreatedDate` and Envers (Missing).

**How this was checked:** every block marked *Real output* came from a real Spring Boot **3.5.16** app with **Hibernate ORM 6.6.53.Final**, **Hibernate Envers 6.6.53**, Spring Data JPA and an in-memory **H2** database, built with Maven 3.9.9 and run on **JDK 21.0.13** on the box (in `/tmp/rb/r11`, removed afterwards). SQL is Hibernate's own log (`logging.level.org.hibernate.SQL=DEBUG`), pasted exactly; when only some lines of a long log are shown, the text says "excerpt". The whole run printed the same md5 (`e544d447…`) on 3 runs. Anything not run says **from memory, not run on the box**.

**One-line summary of the day:** Hibernate keeps a to-do list of SQL in memory and writes it at flush; cascade decides which neighbours get the same operation; inheritance has three table layouts; composite keys need a proper `equals/hashCode`; auditing records who changed what and when.

---

## Contents
1. Hibernate architecture: SessionFactory, Session, persistence context, ActionQueue
2. Write-behind and flush order (real run)
3. Cascade types
4. orphanRemoval vs CascadeType.REMOVE (real runs)
5. Inheritance mapping: `@MappedSuperclass` and the three strategies (real SQL)
6. Composite primary keys: `@EmbeddedId` and `@IdClass`
7. Auditing part 1: Spring Data `@CreatedDate`, `@CreatedBy`, `AuditorAware`
8. Auditing part 2: Hibernate Envers
9. How `HashSet` uses your key's `equals/hashCode` (built-in explained)
10. Common mistakes and gotchas
11. Interview Q&A
12. Scenario questions
13. Revision summary

---

## 1. Hibernate architecture

**One line:** one heavy, shared factory (SessionFactory) hands out cheap, short-lived workers (Session), and each worker keeps a notebook of the objects it touched (persistence context) plus a to-do list of SQL (ActionQueue).

**Analogy: a port office.** The *port authority* (SessionFactory) is built once: it knows every berth, every rule, every form (your mapping metadata). Each *shift clerk* (Session) works one shift (one transaction or request). The clerk has a *register* of every ship currently in their care (persistence context, also called the first-level cache) and an *outbox tray* of letters still to post (ActionQueue). At the end of the shift (flush/commit), the clerk posts the letters in a fixed order.

**Terms:**
- **JPA (Jakarta Persistence API):** the standard, a set of interfaces and annotations (`jakarta.persistence.*`). It has no code that talks to a database by itself.
- **Hibernate ORM:** an implementation of JPA (the one Spring Boot uses by default). ORM = Object-Relational Mapping: turning Java objects into table rows and back.
- **EntityManagerFactory (JPA) = SessionFactory (Hibernate):** built once at startup. Thread-safe. Holds the metamodel (what every entity looks like), the SQL dialect, the connection provider (HikariCP in Boot), the second-level cache (Day R12). Expensive to build: Spring Boot builds it once.
- **EntityManager (JPA) = Session (Hibernate):** cheap, **not thread-safe**, one per transaction/request. In Spring you get a *shared proxy* that routes to the Session bound to the current transaction.
- **Persistence context:** the Session's map of `(entity class, id) -> managed object`, plus a snapshot of each object's loaded state (used by dirty checking). Same id inside one Session gives the same Java object (`==`).
- **ActionQueue:** the Session's list of pending SQL actions (insertions, updates, deletions, collection changes, orphan removals). Executed at flush.
- **Flush:** writing the pending SQL to the database (still inside the transaction; commit comes after).
- **Dirty checking:** at flush, compare each managed object's current fields with its snapshot; any difference becomes an UPDATE.
- **Write-behind:** delaying SQL until flush instead of running it at each method call.

**The picture (draw this in interviews):**

```text
            startup (once)                                 per request / transaction
 ┌─────────────────────────────────┐        ┌─────────────────────────────────────────────┐
 │ SessionFactory (EntityManager-  │ opens  │ Session (EntityManager)                     │
 │ Factory)                        │──────▶ │  ├─ persistence context: (Class,id) -> obj  │
 │  ├─ metamodel (17 entities)     │        │  │    + loaded-state snapshots              │
 │  ├─ Dialect (H2 / PostgreSQL)   │        │  ├─ ActionQueue: inserts, updates, deletes  │
 │  ├─ ConnectionProvider (Hikari) │        │  └─ JDBC connection (borrowed from pool)    │
 │  └─ 2nd-level cache (optional)  │        └─────────────────────────────────────────────┘
 └─────────────────────────────────┘                    │ flush()
                                                        ▼
                                              JDBC PreparedStatements → database
```

**Real output (section A1):** in Spring both objects you get are proxies, but they unwrap to the Hibernate types:

```text
=== A1 SessionFactory/Session are the Hibernate types behind EMF/EM ===
emf.unwrap(SessionFactory) is a SessionFactory: true, entities known to the metamodel: 17
em.unwrap(Session) is a Session: true, flush mode: AUTO
```

`AUTO` flush mode means: Hibernate flushes before commit, and also before a query whose result could be affected by pending changes.

**Entity lifecycle in one line each** (covered in backend/day-14, repeated here because cascade depends on it):
- **Transient:** `new Order()`; Hibernate doesn't know it.
- **Managed (persistent):** in the persistence context; changes are tracked.
- **Detached:** was managed, the Session closed (or `detach/clear`); changes are not tracked.
- **Removed:** scheduled for DELETE at flush.

## 2. Write-behind and flush order (real run)

**One line:** you call `remove`, then change a field, then `persist`, but Hibernate writes INSERTs first, then UPDATEs, then DELETEs.

**Analogy:** the clerk sorts the outbox by type before posting: all "new registrations" first, then "corrections", then "deregistrations". This order avoids most foreign-key errors (a child row can't be inserted before its parent, and a parent can't be deleted before its children are gone).

**Real output (section A2).** Two rows exist (`OLD`, `KEEP`). In a new transaction the code calls `remove(OLD)`, then `KEEP.sku = "CHANGED"`, then `persist(NEW)`:

```text
-- calling remove(OLD), then setSku on KEEP, then persist(NEW)
select ci1_0.id,c1_0.id,ci1_0.sku from cart_item ci1_0 left join carts c1_0 on c1_0.id=ci1_0.cart_id where ci1_0.id=?
select ci1_0.id,c1_0.id,ci1_0.sku from cart_item ci1_0 left join carts c1_0 on c1_0.id=ci1_0.cart_id where ci1_0.id=?
-- no DML SQL yet (write-behind). ActionQueue holds: insertions=1 deletions=1 (the update is found by dirty checking AT flush time)
-- now flushing:
insert into cart_item (cart_id,sku,id) values (?,?,?)
update cart_item set cart_id=?,sku=? where id=?
delete from cart_item where id=?
```

**Dry run, step by step:**

| Step | Call | Persistence context | ActionQueue | SQL sent |
|---|---|---|---|---|
| 1 | `find(OLD)` | OLD (snapshot sku=OLD) | empty | SELECT |
| 2 | `remove(OLD)` | OLD marked removed | deletions=[OLD] | none |
| 3 | `find(KEEP)`, `sku="CHANGED"` | KEEP (snapshot sku=KEEP, now CHANGED) | deletions=[OLD] | SELECT |
| 4 | `persist(NEW)` | NEW managed, id taken from the pooled sequence range | insertions=[NEW], deletions=[OLD] | none (id came from memory, see below) |
| 5 | `flush()` | dirty check finds KEEP changed → update queued | inserts, updates, deletes | INSERT, UPDATE, DELETE |

Notes from the real run:
- Step 4 sent no `select next value for cart_item_seq`: the pooled optimizer had already reserved a block of ids earlier (Practice P6 measures exactly when it calls the sequence).
- The UPDATE sets **all** columns (`cart_id=?,sku=?`), not only the changed one. Hibernate pre-builds one UPDATE per entity at startup. `@DynamicUpdate` makes it generate an UPDATE with only the changed columns at runtime (from memory, not run on the box).
- The real full order of `ActionQueue.executeActions()` in Hibernate 6 is (from the Hibernate source, from memory, not run on the box): orphan removals, entity insertions, entity updates, collection queued ops, collection removals, collection updates, collection recreations, entity deletions.

**Surprise found by running (Practice P1):** if you `persist` a new entity and then `remove` it in the same transaction (sequence ids), Hibernate 6.6.53 still sends the INSERT and then the DELETE. And if you change a field after `persist`, it sends INSERT and then an UPDATE. I first guessed "persist then remove sends nothing"; 300 random sequences on real Hibernate proved that wrong (43 of them disagreed with my first guess), and the model was corrected.

## 3. Cascade types

**One line:** cascade = "when I do X to the parent, also do X to the children reachable through this field".

**Analogy:** registering a ship automatically registers its lifeboats (cascade PERSIST). Scrapping the ship scraps its lifeboats (cascade REMOVE). But registering a ship does not register the port it visits (no cascade on that link).

**Terms:** `CascadeType` values in JPA:

| Type | Parent call that propagates | Typical use |
|---|---|---|
| `PERSIST` | `em.persist(parent)` | create order + lines together |
| `MERGE` | `em.merge(parent)` | save a detached DTO-built graph |
| `REMOVE` | `em.remove(parent)` | delete order → delete lines |
| `REFRESH` | `em.refresh(parent)` | reload the graph from DB |
| `DETACH` | `em.detach(parent)` | stop tracking the graph |
| `ALL` | all of the above | true parent-child ("composition") |

Spring Data's `repository.save(e)` calls `persist` for a new entity and `merge` for an existing one, so `PERSIST` and `MERGE` matter most.

**Rule of thumb:** put cascade only on `@OneToMany` / `@OneToOne` from an aggregate root to the parts it owns. **Never** cascade REMOVE (or ALL) on `@ManyToOne` / `@ManyToMany`: deleting one order line would delete the shared product or customer.

**Real output (B1): `cascade = ALL` on `PurchaseOrder.lines`, one `persist(order)`:**

```text
select next value for orders_seq
select next value for order_line_seq
select next value for order_line_seq
insert into orders (customer,id) values (?,?)
insert into order_line (order_id,qty,sku,id) values (?,?,?,?)
insert into order_line (order_id,qty,sku,id) values (?,?,?,?)
```

The mapping that produced it:

```java
@Entity @Table(name = "orders")
class PurchaseOrder {
  @Id @GeneratedValue Long id;
  String customer;
  @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
  List<OrderLine> lines = new ArrayList<>();
  void addLine(OrderLine l) { lines.add(l); l.order = this; }       // keep BOTH sides in sync
  void removeLine(OrderLine l) { lines.remove(l); l.order = null; }
}
@Entity
class OrderLine {
  @Id @GeneratedValue Long id;
  String sku; int qty;
  @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "order_id") PurchaseOrder order; // owning side
}
```

**Terms:** **owning side** = the side whose field holds the foreign key column (`OrderLine.order`, with `@JoinColumn`). **Inverse side** = the side with `mappedBy` (`PurchaseOrder.lines`). Hibernate writes the FK **only from the owning side**.

**Real output (B4): no cascade and a link to an unsaved object.** A managed `CartItem` points at a `new Cart()` that was never persisted, and `CartItem.cart` has no cascade:

```text
caught: org.hibernate.TransientObjectException: persistent instance references an unsaved transient instance of 'rb.Cart' (save the transient instance before flushing)
```

Fix: `persist` the Cart first, or add `cascade = PERSIST` where it makes sense.

**How cascade walks (simple equivalent code, Practice P2 runs it):** a breadth-first search over fields whose cascade set contains the operation. Time O(V + E) for V entities and E associations, space O(V).

```java
Set<Object> seen = new HashSet<>(); Deque<Object> q = new ArrayDeque<>(List.of(root)); seen.add(root);
while (!q.isEmpty()) {
  Object e = q.poll(); apply(op, e);
  for (Association a : associationsOf(e))
    if (a.cascades(op)) for (Object child : a.values(e)) if (seen.add(child)) q.add(child);
}
```

`seen` matters: graphs can have cycles (order → line → order).

## 4. orphanRemoval vs CascadeType.REMOVE

**One line:** REMOVE deletes children when the **parent** is deleted; orphanRemoval also deletes a child the moment it is **taken out of the collection**.

**Analogy:** REMOVE = "when the ship is scrapped, scrap the lifeboats". orphanRemoval = "a lifeboat that no ship owns any more is scrapped too".

**Real output (B2): `orphanRemoval = true`, `order.removeLine(first)`:**

```text
select po1_0.id,po1_0.customer from orders po1_0 where po1_0.id=?
select l1_0.order_id,l1_0.id,l1_0.qty,l1_0.sku from order_line l1_0 where l1_0.order_id=?
delete from order_line where id=?
```

**Real output (B3): `em.remove(order)` with cascade REMOVE: children first, then parent:**

```text
delete from order_line where id=?
delete from orders where id=?
```

Note: one `delete ... where id=?` per child. For 10,000 lines that is 10,000 statements (batched if `hibernate.jdbc.batch_size` is set). For bulk deletes, a JPQL `delete from OrderLine l where l.order.id = :id` is one statement, but it skips cascade, lifecycle callbacks and Envers.

**Real output (B5): no orphanRemoval, `cart.items.clear()` on the inverse side:**

```text
-- items before: 1
-- flushing after items.clear():
select c1_0.id from carts c1_0 where c1_0.id=?
select i1_0.cart_id,i1_0.id,i1_0.sku from cart_item i1_0 where i1_0.cart_id=?
-- items after reload: 1
```

No UPDATE, no DELETE. The two SELECTs are the reload after `em.clear()`. Why nothing was written: `items` is the inverse (`mappedBy`) side, and Hibernate only writes the FK from the owning side (`CartItem.cart`). The item still points to the cart. This is the classic "I removed it from the list but it's still in the DB" bug.

**Decision table (Practice P3 is built from it):**

| Mapping | You remove a child from the collection | You delete the parent |
|---|---|---|
| inverse side, no orphanRemoval | nothing in DB (unless you also set `child.parent = null`, then UPDATE fk = null) | FK error, unless children are deleted first |
| `cascade = REMOVE` only | nothing (same as above) | children deleted, then parent |
| `orphanRemoval = true` | child DELETEd | children deleted, then parent (orphanRemoval implies remove-on-parent-delete) |

**Gotcha:** with `orphanRemoval = true`, never replace the collection (`order.setLines(new ArrayList<>())`). Hibernate tracks *its own* collection object (a `PersistentBag`); swapping it gives `HibernateException: A collection with cascade="all-delete-orphan" was no longer referenced by the owning entity instance` (from memory, not run on the box). Use `lines.clear()` and `lines.addAll(...)`.

## 5. Inheritance mapping

**One line:** a Java class hierarchy can be stored as one wide table, one table per class joined by id, or one full table per concrete class.

**Analogy:** a shipping company files its vessels. Option 1: one big register with a "type" column and blank cells for fields that don't apply (SINGLE_TABLE). Option 2: a main register for common facts, plus a separate register per vessel type linked by the same number (JOINED). Option 3: a completely separate register per type, each repeating the common columns (TABLE_PER_CLASS).

**Terms:**
- **`@MappedSuperclass`:** a parent class that is **not** an entity; it only donates its fields/columns to each child entity's own table. You can't query it (`from AuditedBase` fails). Used in section 7 for audit columns.
- **Discriminator column:** a column that says which subclass a row is (`vessel_type = 'TANKER'`).
- **Polymorphic query:** a query on the parent type that returns child objects (`from Vessel` returns `ContainerShip` and `Tanker`).

### 5.1 SINGLE_TABLE (the default)

```java
@Entity @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@DiscriminatorColumn(name = "vessel_type")
abstract class Vessel { @Id @GeneratedValue Long id; String name; }
@Entity @DiscriminatorValue("CONTAINER") class ContainerShip extends Vessel { Integer teu; }
@Entity @DiscriminatorValue("TANKER")    class Tanker extends Vessel { Double capacityBarrels; }
```

**Real output (DDL excerpt, then C1):**

```text
create table vessel (capacity_barrels float(53), teu integer, id bigint not null, vessel_type varchar(31) not null, name varchar(255), primary key (id))
insert into vessel (name,teu,vessel_type,id) values (?,?,'CONTAINER',?)
insert into vessel (name,capacity_barrels,vessel_type,id) values (?,?,'TANKER',?)
select v1_0.id,v1_0.vessel_type,v1_0.name,v1_0.teu,v1_0.capacity_barrels from vessel v1_0 order by v1_0.id
-- got ContainerShip Ever Given
-- got Tanker Seawise
select cs1_0.id,cs1_0.name,cs1_0.teu from vessel cs1_0 where cs1_0.vessel_type='CONTAINER'
```

- One table, one INSERT, polymorphic query with **no joins**: the fastest reads.
- Cost: subclass columns (`teu`, `capacity_barrels`) must be **nullable** (a Tanker row has no TEU), so the database can't enforce "a container ship must have teu". Use Bean Validation or a CHECK constraint.
- A query on one subclass adds `where vessel_type='CONTAINER'`.

### 5.2 JOINED

```java
@Entity @Inheritance(strategy = InheritanceType.JOINED)
abstract class Payment { @Id @GeneratedValue Long id; double amount; }
@Entity class CardPayment extends Payment { String last4; }
@Entity class UpiPayment  extends Payment { String vpa; }
```

**Real output (DDL excerpt, then C2):**

```text
create table payment (amount float(53) not null, id bigint not null, primary key (id))
create table card_payment (id bigint not null, last4 varchar(255), primary key (id))
create table upi_payment (id bigint not null, vpa varchar(255), primary key (id))
alter table if exists card_payment add constraint FKj4yrj0k4nt3m0efcym09h3s3p foreign key (id) references payment
insert into payment (amount,id) values (?,?)
insert into card_payment (last4,id) values (?,?)
insert into payment (amount,id) values (?,?)
insert into upi_payment (vpa,id) values (?,?)
select p1_0.id,case when p1_1.id is not null then 1 when p1_2.id is not null then 2 end,p1_0.amount,p1_1.last4,p1_2.vpa from payment p1_0 left join card_payment p1_1 on p1_0.id=p1_1.id left join upi_payment p1_2 on p1_0.id=p1_2.id
-- got CardPayment 500.0
-- got UpiPayment 99.0
```

- Normalized, subclass columns can be NOT NULL, FK from child table to parent table.
- Cost: **two INSERTs per object**, and a polymorphic query does **one LEFT JOIN per subclass**; the `case when ... then 1` is Hibernate working out the subclass with no discriminator column. With 10 subclasses that's 10 joins.

### 5.3 TABLE_PER_CLASS

```java
@Entity @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
abstract class Notice { @Id @GeneratedValue(strategy = GenerationType.SEQUENCE) Long id; String text; }
@Entity class EmailNotice extends Notice { String toAddress; }
@Entity class SmsNotice   extends Notice { String phone; }
```

**Real output (C3):**

```text
insert into email_notice (text,to_address,id) values (?,?,?)
insert into sms_notice (text,phone,id) values (?,?,?)
select n1_0.id,n1_0.clazz_,n1_0.text,n1_0.to_address,n1_0.phone from (select id, text, to_address, null as phone, 1 as clazz_ from email_notice union all select id, text, null as to_address, phone, 2 as clazz_ from sms_notice) n1_0
-- got EmailNotice id=1
-- got SmsNotice id=2
```

- One INSERT per object, each table complete; queries on one subclass are simple.
- Cost: polymorphic queries become a **UNION ALL** over every table (slow, can't use one index), and ids must be unique **across** tables, so `IDENTITY` doesn't work (each table would count from 1). That's why `GenerationType.SEQUENCE` is used: both tables share `notice_seq` (ids 1 and 2 above).

### 5.4 Choosing

| | SINGLE_TABLE | JOINED | TABLE_PER_CLASS |
|---|---|---|---|
| Tables | 1 | 1 + number of subclasses | number of concrete classes |
| INSERT per object | 1 | 2 (depth of the hierarchy) | 1 |
| Polymorphic read | 1 table, no join | LEFT JOIN per subclass | UNION ALL |
| NOT NULL on subclass fields | no | yes | yes |
| Good for | few subclasses, mostly polymorphic reads (default choice) | many subclass fields, integrity matters | rarely queried polymorphically |

**Interview line:** "Default to SINGLE_TABLE; move to JOINED when subclass columns are many or must be NOT NULL; avoid TABLE_PER_CLASS if you query the parent type. If you never query the parent type, you don't need inheritance at all: use `@MappedSuperclass`."

## 6. Composite primary keys

**One line:** when a row is identified by two or more columns together (voyage number + leg number), you map the key as a small class.

**Analogy:** a seat on a train is not "seat 12", it's "coach S4, seat 12". Neither part alone identifies it.

**Terms:**
- **Composite key:** a primary key made of several columns.
- **`@Embeddable` + `@EmbeddedId`:** the key is a separate object stored as a field `id` of the entity.
- **`@IdClass`:** the key columns are ordinary fields on the entity, marked `@Id` each; a separate class with the same field names is used for `find`.
- Both key classes must be `Serializable`, have a no-arg constructor, and implement `equals` and `hashCode` using **all** key fields. A Java `record` gives you correct equals/hashCode for free; Hibernate 6 supports records as `@Embeddable`/`@IdClass` (from memory, not run on the box; this run used plain classes).

### 6.1 `@EmbeddedId`

```java
@Embeddable
class LegId implements Serializable {
  String voyageNo; int legNo;
  LegId() {} LegId(String v, int l) { voyageNo = v; legNo = l; }
  @Override public boolean equals(Object o) {
    return o instanceof LegId x && legNo == x.legNo && voyageNo.equals(x.voyageNo);
  }
  @Override public int hashCode() { return Objects.hash(voyageNo, legNo); }
}
@Entity class VoyageLeg extends AuditedBase {
  @EmbeddedId LegId id; String fromPort; String toPort;
}
```

**Real output (DDL excerpt and D1):**

```text
create table voyage_leg (leg_no integer not null, created_at timestamp(6) with time zone, updated_at timestamp(6) with time zone, created_by varchar(255), from_port varchar(255), to_port varchar(255), updated_by varchar(255), voyage_no varchar(255) not null, primary key (leg_no, voyage_no))
select vl1_0.leg_no,vl1_0.voyage_no,vl1_0.created_at,vl1_0.created_by,vl1_0.from_port,vl1_0.to_port,vl1_0.updated_at,vl1_0.updated_by from voyage_leg vl1_0 where (vl1_0.leg_no,vl1_0.voyage_no) in ((?,?))
-- found V001/2 SGSIN->CNSHA createdBy=vicky createdAt set=true updatedBy=vicky
```

Two things to notice:
- Hibernate ordered the primary key columns **alphabetically** (`leg_no, voyage_no`), not in field order. For a real schema you want the most selective/most queried column first (an index on `(voyage_no, leg_no)` serves "all legs of V001"; `(leg_no, voyage_no)` doesn't). Write the DDL yourself with Flyway/Liquibase in production, don't rely on `ddl-auto`.
- `find` becomes a row-value `in ((?,?))` predicate.

### 6.2 `@IdClass`

```java
class BerthSlotKey implements Serializable { String port; int berth; /* equals, hashCode on both */ }
@Entity @IdClass(BerthSlotKey.class)
class BerthSlot { @Id String port; @Id int berth; String vessel; }
```

**Real output (D2):**

```text
insert into berth_slot (vessel,berth,port) values (?,?,?)
select bs1_0.berth,bs1_0.port,bs1_0.vessel from berth_slot bs1_0 where (bs1_0.berth,bs1_0.port) in ((?,?))
-- found vessel Ever Given
```

| | `@EmbeddedId` | `@IdClass` |
|---|---|---|
| JPQL | `where l.id.voyageNo = :v` | `where b.port = :p` (flatter) |
| Key as one object | yes, `leg.id` | no, rebuild it for `find` |
| Reuse the key in other entities | easy | duplicate fields |
| Relationship as part of key | `@MapsId` | `@Id @ManyToOne` |

Spring Data: `interface VoyageLegRepo extends JpaRepository<VoyageLeg, LegId>` (the ID type is the key class).

**Surrogate vs natural key:** many teams avoid composite keys: add a `Long id` surrogate key and a **unique constraint** on `(voyage_no, leg_no)`. Simpler joins, simpler URLs, simpler caching. Use composite keys for legacy schemas and pure join tables.

## 7. Auditing part 1: Spring Data auditing

**One line:** Spring Data fills `createdAt / updatedAt / createdBy / updatedBy` for you just before INSERT and UPDATE.

**Analogy:** a stamp machine at the office door that stamps date and clerk name on every new or edited form.

**Terms:**
- **`@EnableJpaAuditing`:** switches the feature on.
- **`AuditingEntityListener`:** a JPA entity listener that runs on `@PrePersist` / `@PreUpdate` and sets the fields.
- **`AuditorAware<T>`:** your bean that answers "who is the current user?" (in a real app: from `SecurityContextHolder`).
- **`@CreatedDate`, `@LastModifiedDate`, `@CreatedBy`, `@LastModifiedBy`:** the marker annotations, in package `org.springframework.data.annotation`.

```java
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
abstract class AuditedBase {
  @CreatedDate Instant createdAt;
  @LastModifiedDate Instant updatedAt;
  @CreatedBy String createdBy;
  @LastModifiedBy String updatedBy;
}

@SpringBootApplication @EnableJpaAuditing
public class App {
  static String currentUser = "vicky";
  @Bean AuditorAware<String> auditor() { return () -> Optional.of(currentUser); }
  // real app: () -> Optional.ofNullable(SecurityContextHolder.getContext().getAuthentication()).map(Authentication::getName)
}
```

**Real output (D1, then the user changes to `anita` and edits the leg):**

```text
-- found V001/2 SGSIN->CNSHA createdBy=vicky createdAt set=true updatedBy=vicky
update voyage_leg set created_at=?,created_by=?,from_port=?,to_port=?,updated_at=?,updated_by=? where leg_no=? and voyage_no=?
-- after update createdBy=vicky updatedBy=anita updatedAt moved=true
```

- On INSERT, both `created*` and `lastModified*` are set (`updatedBy=vicky` right after creation). That's the default (`modifyOnCreate = true`).
- On UPDATE, only `lastModified*` changes; `createdBy` stays `vicky`.
- **Real gotcha I hit while building this:** `import org.springframework.data.annotation.*;` together with `import jakarta.persistence.*;` doesn't compile: both packages have an `Id` annotation. The real compiler error was `reference to Id is ambiguous ... both class org.springframework.data.annotation.Id ... and class jakarta.persistence.Id ... match`. Fix: import the four Spring annotations by name.
- Spring Data auditing only works through JPA lifecycle events: bulk JPQL `update ... set` and native SQL skip it.
- It stores the **latest** values only. For full history you need Envers.

## 8. Auditing part 2: Hibernate Envers

**One line:** Envers copies every version of an audited row into a history table, grouped by revision numbers, so you can ask "what did this row look like at revision 1?".

**Analogy:** Git for table rows. Each transaction that changes audited entities is one commit (revision); the `_AUD` table is the log.

**Terms:**
- **`@Audited`:** marks an entity (or field) for history.
- **Revision:** one number per transaction that changed audited data, stored in `REVINFO` (`rev`, `revtstmp` timestamp).
- **`<entity>_AUD` table:** all audited columns + `rev` + `revtype`.
- **`revtype`:** `0 = ADD`, `1 = MOD`, `2 = DEL`.
- **`AuditReader`:** the query API (`AuditReaderFactory.get(em)`).

Setup: add `org.hibernate.orm:hibernate-envers` (version managed by Spring Boot); that's all. Mapping: `@Entity @Audited class Tariff { @Id Long id; String code; double rate; }`.

**Real output (DDL excerpt):**

```text
create table revinfo (rev integer generated by default as identity, revtstmp bigint, primary key (rev))
create table tariff_aud (rate float(53), rev integer not null, revtype tinyint, id bigint not null, code varchar(255), primary key (rev, id))
alter table if exists tariff_aud add constraint FKskt5hg54a382j8oyy51psms5k foreign key (rev) references revinfo
```

Note that `tariff_aud` has a composite key `(rev, id)` (section 6 in real life).

**Real output (E1): three transactions: insert rate 100, update to 120, delete:**

```text
insert into tariff (code,rate,id) values (?,?,?)
insert into revinfo (revtstmp,rev) values (?,default)
insert into tariff_aud (revtype,code,rate,rev,id) values (?,?,?,?,?)
select t1_0.id,t1_0.code,t1_0.rate from tariff t1_0 where t1_0.id=?
update tariff set code=?,rate=? where id=?
insert into revinfo (revtstmp,rev) values (?,default)
insert into tariff_aud (revtype,code,rate,rev,id) values (?,?,?,?,?)
select t1_0.id,t1_0.code,t1_0.rate from tariff t1_0 where t1_0.id=?
delete from tariff where id=?
insert into revinfo (revtstmp,rev) values (?,default)
insert into tariff_aud (revtype,code,rate,rev,id) values (?,?,?,?,?)
select ta1_0.rev from tariff_aud ta1_0,revinfo dre1_0 where ta1_0.id=? and ta1_0.rev=dre1_0.rev order by ta1_0.rev
-- revisions of Tariff 1: [1, 2, 3]
select ta1_0.rev,ta1_0.id,ta1_0.revtype,ta1_0.code,ta1_0.rate,dre1_0.rev,dre1_0.revtstmp from tariff_aud ta1_0,revinfo dre1_0 where ta1_0.id=? and ta1_0.rev=dre1_0.rev order by ta1_0.rev
-- rev 1 type=ADD rate=100.0
-- rev 2 type=MOD rate=120.0
-- rev 3 type=DEL rate=0.0
-- as of rev 1: rate=100.0
```

The code for the queries:

```java
AuditReader r = AuditReaderFactory.get(em);
List<Number> revs = r.getRevisions(Tariff.class, 1L);                    // [1, 2, 3]
List<Object[]> rows = r.createQuery().forRevisionsOfEntity(Tariff.class, false, true)
    .add(AuditEntity.id().eq(1L)).getResultList();                     // [entity, DefaultRevisionEntity, RevisionType]
Tariff atRev1 = r.find(Tariff.class, 1L, 1);                            // state as of revision 1
```

**Dry run of `find(Tariff, 1, rev=2)`:** Envers looks for the row of id 1 with the **largest rev ≤ 2** (rev 2, MOD, rate 120) and returns it; if that row is a DEL, the entity didn't exist at that revision, so `null`. This is a floor lookup: Practice P5 implements it with `TreeMap.floorEntry`, O(log n).

**Two real surprises:**
1. `rev 3 type=DEL rate=0.0`: by default Envers stores **only the id** for a delete; the other columns are null in `tariff_aud`, and `rate` shows `0.0` because the Java field is a primitive `double`. Set `spring.jpa.properties.org.hibernate.envers.store_data_at_delete=true` if you need the last values on the DEL row (from memory, not run on the box).
2. Every audited transaction costs **two extra INSERTs** (revinfo + one per changed entity in `_aud`). It's write amplification: audit what you must, not everything.

**Who made the change?** `REVINFO` has no user column. Add a custom revision entity (from memory, not run on the box):

```java
@Entity @RevisionEntity(UserRevisionListener.class)
class UserRevision extends DefaultRevisionEntity { String username; }
class UserRevisionListener implements RevisionListener {
  public void newRevision(Object rev) { ((UserRevision) rev).username = currentUserName(); }
}
```

**Spring Data auditing vs Envers:**

| | Spring Data auditing | Envers |
|---|---|---|
| Stores | latest created/modified by/at, in the same row | every version, in `_AUD` tables |
| Cost | none extra | +1 revinfo insert per tx, +1 `_aud` insert per changed entity |
| Answers | "who last changed it?" | "what was it on 1 March?", "show the diff" |
| Spring Data support | built in | `spring-data-envers` + `RevisionRepository` (from memory, not run on the box) |

## 9. Built-in explained: how `HashSet` uses your key's `equals/hashCode`

**Why it matters here:** the persistence context is a hash map keyed by `(entity class, id)`. With a composite key, **your** `equals/hashCode` decide whether two keys are the same row.

**Simple equivalent code** (the real `java.util.HashMap` adds treeified bins for long chains and resizing):

```java
class TinyHashSet<K> {
  Object[][] buckets = new Object[16][];
  int size;
  boolean add(K k) {
    int b = (k.hashCode() & 0x7fffffff) % buckets.length;            // 1) hashCode picks the bucket
    Object[] chain = buckets[b] == null ? new Object[0] : buckets[b];
    for (Object x : chain) if (x.equals(k)) return false;              // 2) equals decides "same"
    buckets[b] = Arrays.copyOf(chain, chain.length + 1);
    buckets[b][chain.length] = k; size++;
    return true;
  }
}
```

**Complexity:** O(1) average for add/contains when hashCode spreads well; O(n) worst case if every key lands in one bucket (a constant hashCode); real HashMap turns long chains into red-black trees, so its worst case is O(log n). Space O(n).

**What goes wrong (Practice P4 measures it):**
- No `equals/hashCode` at all: identity is used, so `new LegId("V001",1)` twice counts as **two different keys**. In Hibernate this can mean the same row loaded twice or `find` missing the cache.
- `equals` using only `voyageNo`: legs 1 and 2 of V001 count as **one** key: wrong rows returned.
- A mutable key used after being put in a set: the hash changes, so the set can't find it any more. Keys must be immutable.

## 10. Common mistakes and gotchas

1. **Cascade REMOVE/ALL on `@ManyToOne` or `@ManyToMany`:** deletes shared rows (the customer, the product). Cascade only from root to owned parts.
2. **Updating only the inverse side:** `cart.items.remove(item)` without `item.cart = null` (and without orphanRemoval) writes nothing (real B5). Use helper methods `addX/removeX` that set both sides.
3. **Replacing a collection with `orphanRemoval = true`:** `setLines(new ArrayList<>())` throws; mutate the existing list.
4. **Expecting SQL at `persist()`:** SQL waits for flush (real A2). A constraint violation shows up at flush/commit, not at the line that caused it. Call `flush()` in tests when you want the error at a known spot.
5. **`IDENTITY` ids disable JDBC insert batching** (Hibernate must run each INSERT immediately to learn the id) and can't be used with TABLE_PER_CLASS. Prefer `SEQUENCE` with the pooled optimizer on PostgreSQL/Oracle.
6. **SINGLE_TABLE and NOT NULL:** subclass columns are nullable; enforce rules with validation or CHECK constraints.
7. **JOINED with many subclasses:** every polymorphic query joins all of them (real C2 shows 2 LEFT JOINs for 2 subclasses).
8. **Composite key without equals/hashCode, or with mutable fields.**
9. **Relying on `ddl-auto` for key column order** (real: `primary key (leg_no, voyage_no)`, alphabetical).
10. **Bulk JPQL/native updates skip cascade, auditing listeners and Envers.** They also leave the persistence context stale: use `@Modifying(clearAutomatically = true)` in Spring Data.
11. **Import clash:** `org.springframework.data.annotation.*` with `jakarta.persistence.*` → `reference to Id is ambiguous` (real compile error).
12. **Envers DEL rows hold only the id** by default (real `rate=0.0`).
13. **`@MappedSuperclass` is not queryable** and can't be the target of an association; use an `@Entity` with `@Inheritance` if you need `from Base`.
14. **persist then remove in one transaction still sends INSERT and DELETE** (real, Practice P1). Don't rely on Hibernate "cancelling" work.

## 11. Interview Q&A

**Q1. What is the difference between SessionFactory and Session?**
SessionFactory: one per database, thread-safe, expensive, built at startup, holds mapping metadata, dialect, connection provider and the second-level cache. Session: one per transaction/request, not thread-safe, cheap, holds the persistence context (first-level cache) and the ActionQueue. JPA names: EntityManagerFactory and EntityManager.

**Q2. What is the ActionQueue and in what order does it execute?**
The Session's list of pending SQL actions. At flush: orphan removals, inserts, updates, collection changes, then deletes. So INSERT before UPDATE before DELETE regardless of call order (shown in a real run). Updates are not queued at the setter call; dirty checking discovers them at flush.

**Q3. orphanRemoval vs CascadeType.REMOVE?**
REMOVE propagates `em.remove(parent)` to children. orphanRemoval additionally deletes a child that is removed from the parent's collection or whose one-to-one link is set to null. orphanRemoval implies delete-on-parent-delete for that association.

**Q4. Which inheritance strategy would you choose and why?**
SINGLE_TABLE by default (one table, no joins, fastest polymorphic queries; cost: nullable subclass columns). JOINED when subclasses have many fields or need NOT NULL and FK integrity (cost: extra INSERT and a join per subclass). TABLE_PER_CLASS rarely (UNION ALL for polymorphic queries, no IDENTITY ids). If you never query the parent, use `@MappedSuperclass`.

**Q5. `@EmbeddedId` vs `@IdClass`?**
Both map a composite key. `@EmbeddedId` keeps the key as one object field (`leg.id.voyageNo`); `@IdClass` keeps the key fields flat on the entity and uses a separate class only for lookups. Both key classes need `Serializable`, a no-arg constructor and equals/hashCode over all key fields.

**Q6. Why must composite key classes implement equals/hashCode?**
The persistence context and second-level cache are hash maps keyed by id. Without equals/hashCode, two key objects with the same values are different keys: duplicate managed instances, cache misses, broken `Set` membership.

**Q7. How does Spring Data JPA auditing work?**
`@EnableJpaAuditing` + `@EntityListeners(AuditingEntityListener.class)`; on `@PrePersist`/`@PreUpdate` the listener sets `@CreatedDate/@LastModifiedDate` from a clock and `@CreatedBy/@LastModifiedBy` from your `AuditorAware` bean (usually the Spring Security principal).

**Q8. How does Envers store history?**
Per audited entity a `_AUD` table with the audited columns plus `rev` and `revtype` (0 add, 1 mod, 2 del); a `REVINFO` table with one row per transaction (rev number and timestamp). Query with `AuditReader`: `getRevisions`, `find(class, id, rev)`, `forRevisionsOfEntity`.

**Q9. What happens if a managed entity references a transient one at flush?**
`TransientObjectException: persistent instance references an unsaved transient instance` (real run). Either persist the referenced object or cascade PERSIST on that association.

**Q10. Is `CascadeType.ALL` on `@OneToMany` always fine?**
Only when the children are truly owned (composition: order lines, voyage legs). For shared or independently managed entities, cascade REMOVE deletes data you didn't mean to; cascade MERGE can overwrite other people's changes with stale detached data.

**Q11. Does persisting and then removing a new entity in the same transaction produce any SQL?**
On Hibernate 6.6.53 with sequence ids, yes: an INSERT and then a DELETE (verified on 300 random operation sequences). The insert action is not cancelled.

**Q12. How do you add "who changed it" to Envers?**
A custom `@RevisionEntity` extending `DefaultRevisionEntity` with a `username` field and a `RevisionListener` that fills it from the security context.

## 12. Scenario questions

**S1. "We removed an item from the order's list in the UI, saved, and it's still in the DB."**
The list is the inverse (`mappedBy`) side and there's no orphanRemoval. Either add `orphanRemoval = true` (if items can't live without the order) or set `item.order = null` on the owning side (if items can exist alone). Show the B5 run: no SQL is written.

**S2. "Deleting one OrderLine deleted the Product for everyone."**
`@ManyToOne(cascade = CascadeType.ALL) Product product` on OrderLine. Remove the cascade; products are shared, not owned.

**S3. "The vessel list screen got slow after we added 8 new vessel types."**
The hierarchy is JOINED: every polymorphic query now LEFT JOINs 10 tables. Options: switch to SINGLE_TABLE (data migration), or query concrete subclasses, or project only the parent columns with a DTO query on the parent table.

**S4. Legacy table `voyage_leg (voyage_no, leg_no, ...)` with no id column. Map it.**
`@Embeddable LegId(voyageNo, legNo)` with equals/hashCode on both, `@EmbeddedId LegId id`, repository `JpaRepository<VoyageLeg, LegId>`. Check the real index column order matches the queries.

**S5. Compliance asks: "show the tariff rate that was valid on 1 March and who changed it."**
Envers on `Tariff` with a custom revision entity holding the username; query `AuditReader.find(Tariff.class, id, date)` (Envers resolves the revision for a date) or `forRevisionsOfEntity` with a timestamp filter. Spring Data auditing alone can't answer it: it keeps only the latest change.

**S6. "Our nightly import of 200,000 rows takes 40 minutes."**
Check the id strategy (IDENTITY disables batching), set `hibernate.jdbc.batch_size`, `order_inserts=true`, flush and clear every N rows, and avoid auditing/cascade on the import path or use plain JDBC batch (backend/day-05 §9).

## 13. Revision summary

- **Architecture:** SessionFactory (once, thread-safe) → Session (per tx) → persistence context (id map + snapshots) + ActionQueue (pending SQL). JPA names: EMF / EM.
- **Flush order:** inserts, updates, deletes, whatever order you called them (real). Updates come from dirty checking at flush. persist+remove still sends INSERT+DELETE (real).
- **Cascade:** PERSIST, MERGE, REMOVE, REFRESH, DETACH, ALL. Only from parent to owned children. Missing cascade on a link to a new object → `TransientObjectException` (real).
- **orphanRemoval:** removing from the collection = DELETE (real). Without it, changing only the inverse side writes nothing (real).
- **Inheritance:** SINGLE_TABLE = 1 table, discriminator, nullable subclass columns, no joins. JOINED = table per class, FK on id, 2 inserts, LEFT JOIN per subclass. TABLE_PER_CLASS = full table per concrete class, UNION ALL, no IDENTITY. `@MappedSuperclass` = shared columns, not an entity.
- **Composite keys:** `@EmbeddedId` (key object) or `@IdClass` (flat fields); Serializable, no-arg constructor, equals/hashCode on all fields, immutable. Watch the generated PK column order (alphabetical, real).
- **Spring Data auditing:** `@EnableJpaAuditing`, `AuditingEntityListener`, `AuditorAware`; latest values only; skipped by bulk updates.
- **Envers:** `@Audited`, `_AUD` + `REVINFO`, revtype 0/1/2, `AuditReader`; DEL rows keep only the id by default (real); +2 inserts per audited transaction.
