# Day R12: Dynamic Queries and Caching in JPA

**Track:** Fullstack roadmap, backend gaps (Month 3). Practice: [day-R12-practice.md](day-R12-practice.md). Previous: [day-R11-hibernate-mapping-in-depth.md](day-R11-hibernate-mapping-in-depth.md). Backend index: [INDEX-backend.md](INDEX-backend.md).

**What this day fixes (from [../roadmap-coverage.md](../roadmap-coverage.md), M8):** Criteria API (Missing), Specification API (Missing), custom repositories with fragments and an `Impl` class (Missing), second-level cache and query cache (Missing).

**How this was checked:** every *Real output* block came from a real Spring Boot **3.5.16** app with **Spring Data JPA 3.5.13**, **Hibernate ORM 6.6.53**, **hibernate-jcache** with **Ehcache 3.10.9** (jakarta classifier) and **H2**, built with Maven 3.9.9 and run on **JDK 21.0.13** on the box (`/tmp/rb/r12`, removed afterwards). SQL lines are Hibernate's own log. The full run printed the same md5 (`a86a7f05…`) on 3 runs. Anything not run says **from memory, not run on the box**.

**One-line summary of the day:** build a query from whatever filters the user filled in (Criteria API, or Specifications on top of it), add hand-written methods to a Spring Data repository (fragments), and cache rows across sessions (second-level cache) or whole query results (query cache), knowing exactly when each one goes stale.

**Test data used in every run:** 3 ports (`INMAA` Chennai IN, `INNSA` Nhava Sheva IN, `SGSIN` Singapore SG) and 6 voyages:

| id | vessel | status | teu | destination |
|---|---|---|---|---|
| 1 | Ever Given | SAILING | 20124 | SGSIN |
| 2 | MSC Irina | SAILING | 24346 | INMAA |
| 3 | Maersk Kendal | PLANNED | 6500 | INNSA |
| 4 | APL Raffles | ARRIVED | 9200 | INMAA |
| 5 | ONE Apus | CANCELLED | 14000 | SGSIN |
| 6 | Seaspan Ganges | SAILING | 4250 | INMAA |

---

## Contents
1. The problem: a search screen with optional filters
2. Criteria API: the building blocks
3. Criteria API in practice (real runs): dynamic WHERE, paging, joins, DTOs, subqueries, group by
4. Spring Data Specifications (real runs)
5. Custom repository fragments (real run)
6. Second-level cache: what, where, how (real runs)
7. Query cache (real runs), including the N+1 trap and what Hibernate 6.5+ changed
8. Built-in explained: `LinkedHashMap` as an LRU cache
9. Common mistakes and gotchas
10. Interview Q&A
11. Scenario questions
12. Revision summary

---

## 1. The problem

**One line:** a screen has 6 optional filters; you need one query whose WHERE clause contains only the filters the user filled in.

**Analogy:** ordering a dosa: the base is fixed, toppings are optional. You don't want 2⁶ = 64 menu items (one per topping combination); you want one order slip where you tick the toppings you want.

**Three bad ways and one good way:**
- One `@Query` per combination: 64 methods. No.
- One JPQL with `(:status is null or v.status = :status)` for every filter: works, but the database gets a messy predicate that often blocks index use, and you can't add joins only when needed.
- Gluing JPQL strings with `+`: easy to break and, if user text slips in, open to injection.
- **Good:** build the query as objects, adding predicates only when a filter is present: the **Criteria API**, or Spring Data **Specifications**, which are small reusable Criteria pieces. (Querydsl and jOOQ are third-party alternatives, not covered here.)

## 2. Criteria API: the building blocks

**One line:** the Criteria API is JPQL written as Java method calls, so the compiler checks the structure and you can add parts conditionally.

**Analogy:** LEGO for queries: `CriteriaBuilder` is the box of bricks, `CriteriaQuery` the baseplate, `Root` the first brick (the FROM), `Predicate`s the bricks you click on only if you need them.

**Terms (all in `jakarta.persistence.criteria`):**
- **`CriteriaBuilder` (cb):** factory for everything: `cb.equal`, `cb.like`, `cb.ge`, `cb.and`, `cb.or`, `cb.count`, `cb.avg`, `cb.construct`, `cb.desc`... Get it from `em.getCriteriaBuilder()`.
- **`CriteriaQuery<T>`:** the query; `T` is the result type. Has `select`, `where`, `orderBy`, `groupBy`, `having`, `distinct`, `subquery`.
- **`Root<X>`:** the FROM entity (`q.from(Voyage.class)`), also a `Path` you navigate: `root.get("teu")`.
- **`Path<Y>`:** an attribute reference like `v.teu` or `v.destination.country`.
- **`Join<X,Y>`:** `root.join("destination")` = an SQL JOIN (inner by default, `JoinType.LEFT` for outer). `root.fetch(...)` = JOIN FETCH (loads the association too).
- **`Predicate`:** a boolean condition. `where(Predicate...)` ANDs them.
- **`Expression<T>`:** anything with a value: a path, a function (`cb.lower(...)`), a literal, a subquery.
- **`Subquery<T>`:** a nested query usable as an expression.
- **`Tuple`:** a row of several values when you select more than one thing (`cb.createTupleQuery()`).
- **Static metamodel:** generated classes like `Voyage_` with fields `Voyage_.teu`, so you write `root.get(Voyage_.teu)` instead of the string `"teu"` and a typo becomes a compile error. Generated by the annotation processor `org.hibernate.orm:hibernate-jpamodelgen` (from memory, not run on the box; this day uses strings).

**How it runs (one line):** Hibernate turns the Criteria tree into its SQM (semantic query model), the same tree a JPQL string is parsed into, and then into SQL. So Criteria and JPQL produce the same SQL; Criteria only skips the string parsing.

## 3. Criteria API in practice

### 3.1 Dynamic WHERE + ORDER BY + paging

```java
static List<Voyage> search(EntityManager em, String nameLike, Collection<Status> statuses, Integer minTeu, int page, int size) {
  CriteriaBuilder cb = em.getCriteriaBuilder();
  CriteriaQuery<Voyage> q = cb.createQuery(Voyage.class);
  Root<Voyage> v = q.from(Voyage.class);
  List<Predicate> where = new ArrayList<>();
  if (nameLike != null) where.add(cb.like(cb.lower(v.get("vesselName")), "%" + nameLike.toLowerCase() + "%"));
  if (statuses != null && !statuses.isEmpty()) where.add(v.get("status").in(statuses));
  if (minTeu != null) where.add(cb.ge(v.get("teu"), minTeu));
  q.select(v).where(where.toArray(Predicate[]::new)).orderBy(cb.desc(v.get("teu")), cb.asc(v.get("id")));
  return em.createQuery(q).setFirstResult(page * size).setMaxResults(size).getResultList();
}
```

**Real output (C1):**

```text
-- filters: name~'a', status in (SAILING,PLANNED), page 0 size 2
select v1_0.id,v1_0.destination_code,v1_0.eta,v1_0.status,v1_0.teu,v1_0.vessel_name from voyage v1_0 where lower(v1_0.vessel_name) like ? escape '' and v1_0.status in (?,?) order by v1_0.teu desc,v1_0.id offset ? rows fetch first ? rows only
-- [MSC Irina/SAILING/24346, Maersk Kendal/PLANNED/6500]
-- filters: only minTeu=10000, page 1 size 2
select v1_0.id,v1_0.destination_code,v1_0.eta,v1_0.status,v1_0.teu,v1_0.vessel_name from voyage v1_0 where v1_0.teu>=? order by v1_0.teu desc,v1_0.id offset ? rows fetch first ? rows only
-- [ONE Apus/CANCELLED/14000]
-- no filters at all, page 0 size 3
select v1_0.id,v1_0.destination_code,v1_0.eta,v1_0.status,v1_0.teu,v1_0.vessel_name from voyage v1_0 order by v1_0.teu desc,v1_0.id offset ? rows fetch first ? rows only
-- [MSC Irina/SAILING/24346, Ever Given/SAILING/20124, ONE Apus/CANCELLED/14000]
```

**Dry run of the first call:**
1. `nameLike = "a"` → add `lower(vessel_name) like '%a%'`.
2. `statuses = [SAILING, PLANNED]` → add `status in (?,?)`.
3. `minTeu = null` → nothing added.
4. `where(p1, p2)` → `p1 AND p2`. Check each row: Ever Given (SAILING, but no letter `a` in "ever given") ✗; MSC Irina (SAILING, "irin**a**") ✓; Maersk Kendal (PLANNED) ✓; APL Raffles (has `a`, but ARRIVED) ✗; ONE Apus (CANCELLED) ✗; Seaspan Ganges (SAILING) ✓.
5. Order by teu desc: MSC Irina 24346, Maersk Kendal 6500, Seaspan Ganges 4250.
6. Page 0, size 2 → offset 0, take 2 → `[MSC Irina, Maersk Kendal]`, matching the real output. Page 1 would hold only Seaspan Ganges.

Notes:
- Every value became a `?` bind parameter, including the `like` pattern: no SQL injection, and the database can reuse the plan.
- Empty `where()` → no WHERE clause at all (third call).
- Paging rendered as `offset ? rows fetch first ? rows only` on H2. Each Hibernate dialect renders its own syntax (MySQL uses `limit`); only the H2 form was run here.
- Always add a unique tie-breaker to ORDER BY (`id`) when paging, or rows with equal `teu` can jump between pages.

### 3.2 Join + DTO projection with `construct`

```java
record VoyageView(String vesselName, String portName, int teu) {}

CriteriaQuery<VoyageView> q = cb.createQuery(VoyageView.class);
Root<Voyage> v = q.from(Voyage.class);
Join<Voyage, Port> p = v.join("destination");
q.select(cb.construct(VoyageView.class, v.get("vesselName"), p.get("name"), v.get("teu")))
 .where(cb.equal(p.get("country"), "IN")).orderBy(cb.asc(v.get("vesselName")));
```

**Real output (C2):**

```text
select v1_0.vessel_name,d1_0.name,v1_0.teu from voyage v1_0 join port d1_0 on d1_0.code=v1_0.destination_code where d1_0.country=? order by 1
-- VoyageView[vesselName=APL Raffles, portName=Chennai, teu=9200]
-- VoyageView[vesselName=MSC Irina, portName=Chennai, teu=24346]
-- VoyageView[vesselName=Maersk Kendal, portName=Nhava Sheva, teu=6500]
-- VoyageView[vesselName=Seaspan Ganges, portName=Chennai, teu=4250]
```

Only the 3 needed columns are selected, and the result objects are not managed entities (no dirty checking, no persistence-context memory). Best choice for read-only screens and reports. A Java `record` works as the DTO.

### 3.3 Subquery

```java
CriteriaQuery<String> q = cb.createQuery(String.class);
Root<Voyage> v = q.from(Voyage.class);
Subquery<Double> avg = q.subquery(Double.class);
Root<Voyage> v2 = avg.from(Voyage.class);
avg.select(cb.avg(v2.get("teu")));
q.select(v.get("vesselName")).where(cb.gt(v.get("teu"), avg)).orderBy(cb.asc(v.get("vesselName")));
```

**Real output (C3):**

```text
select v1_0.vessel_name from voyage v1_0 where v1_0.teu>(select avg(cast(v2_0.teu as float(53))) from voyage v2_0) order by 1
-- [Ever Given, MSC Irina, ONE Apus]
```

Check by hand: average = (20124 + 24346 + 6500 + 9200 + 14000 + 4250) / 6 = 78420 / 6 = 13070. Above it: 20124, 24346, 14000 → Ever Given, MSC Irina, ONE Apus. Correct.

### 3.4 Tuple + GROUP BY

Shown in section 5 (the custom repository method uses it). `cb.createTupleQuery()`, `q.multiselect(a.alias("s"), cb.count(v).alias("n"))`, `t.get("s", Status.class)`.

### 3.5 Bulk update/delete

`CriteriaUpdate<Voyage> u = cb.createCriteriaUpdate(Voyage.class); u.set("status", Status.CANCELLED).where(...); em.createQuery(u).executeUpdate();` One SQL statement; skips the persistence context, cascades, auditing listeners, and **clears second-level cache regions** (section 6) (from memory, not run on the box).

**Criteria vs JPQL (interview line):** JPQL is easier to read for fixed queries; Criteria is better when the shape changes at runtime. Both compile to the same SQL.

## 4. Spring Data Specifications

**One line:** a `Specification<T>` is one reusable filter ("status is X") written as a tiny Criteria lambda; you combine them with and/or/not and pass the result to the repository.

**Analogy:** filter chips on a shopping site. Each chip is one condition; you can switch any combination on, and the site builds the query.

**Terms:**
- **`Specification<T>`:** a functional interface with one method `Predicate toPredicate(Root<T> root, CriteriaQuery<?> query, CriteriaBuilder cb)`. **Returning `null` means "no condition"**: that filter is skipped.
- **`JpaSpecificationExecutor<T>`:** add it to your repository interface to get `findAll(spec)`, `findAll(spec, Sort)`, `findAll(spec, Pageable)`, `findOne(spec)`, `count(spec)`, `exists(spec)`, `delete(spec)`, and `findBy(spec, query -> ...)` for projections.
- **Combinators:** `a.and(b)`, `a.or(b)`, static `Specification.not(a)`, `Specification.allOf(list)` (AND), `Specification.anyOf(list)` (OR), `Specification.where(a)` (start a chain).

```java
interface VoyageRepo extends JpaRepository<Voyage, Long>, JpaSpecificationExecutor<Voyage>, VoyageRepoCustom {}

final class VoyageSpecs {
  static Specification<Voyage> hasStatus(Status s) {
    return (root, query, cb) -> s == null ? null : cb.equal(root.get("status"), s);   // null = "no filter"
  }
  static Specification<Voyage> minTeu(Integer teu) {
    return (root, query, cb) -> teu == null ? null : cb.ge(root.get("teu"), teu);
  }
  static Specification<Voyage> toCountry(String country) {
    return (root, query, cb) -> {
      if (country == null) return null;
      Join<Voyage, Port> p = root.join("destination");
      return cb.equal(p.get("country"), country);
    };
  }
  static Specification<Voyage> etaBefore(LocalDate d) {
    return (root, query, cb) -> d == null ? null : cb.lessThan(root.get("eta"), d);
  }
}
```

**Real output (S1): four specs, two of them with null input:**

```java
Specification<Voyage> spec = Specification.allOf(
    VoyageSpecs.hasStatus(Status.SAILING), VoyageSpecs.minTeu(5000), VoyageSpecs.toCountry(null), VoyageSpecs.etaBefore(null));
voyages.findAll(spec, Sort.by("vesselName"));
```

```text
select v1_0.id,v1_0.destination_code,v1_0.eta,v1_0.status,v1_0.teu,v1_0.vessel_name from voyage v1_0 where v1_0.status=? and v1_0.teu>=? order by v1_0.vessel_name
-- [Ever Given/SAILING/20124, MSC Irina/SAILING/24346]
```

The two null specs vanished, and so did the join: `toCountry(null)` returned before calling `root.join`, so no JOIN was added. Rule: **create joins only inside the non-null branch.**

**Real output (S2): join + NOT + Pageable:**

```java
Specification<Voyage> spec = VoyageSpecs.toCountry("IN").and(Specification.not(VoyageSpecs.hasStatus(Status.CANCELLED)));
Page<Voyage> pg = voyages.findAll(spec, PageRequest.of(0, 2, Sort.by(Sort.Direction.DESC, "teu")));
```

```text
select v1_0.id,v1_0.destination_code,v1_0.eta,v1_0.status,v1_0.teu,v1_0.vessel_name from voyage v1_0 join port d1_0 on d1_0.code=v1_0.destination_code where d1_0.country=? and v1_0.status<>? order by v1_0.teu desc offset ? rows fetch first ? rows only
select count(v1_0.id) from voyage v1_0 join port d1_0 on d1_0.code=v1_0.destination_code where d1_0.country=? and v1_0.status<>?
-- page content=[MSC Irina/SAILING/24346, APL Raffles/ARRIVED/9200] totalElements=4 totalPages=2
```

- `Page` needs the total, so Spring Data ran a second `select count(...)` with the same WHERE.
- **But not always:** Spring Data skips the count when it can work the total out (first page not full, or a last page that isn't full). Practice P2 states the exact rule; it was checked against real Spring Data for all 64 combinations of page size 1..8 and page 0..7: 0 mismatches.
- Real gotcha I hit: in Spring Data 3.5, `not` is a **static** method. `spec.not()` fails to compile (`method not in interface Specification<T> cannot be applied to given types ... found: no arguments`). Write `Specification.not(spec)`.

**Real output (S3): OR:**

```text
select v1_0.id,v1_0.destination_code,v1_0.eta,v1_0.status,v1_0.teu,v1_0.vessel_name from voyage v1_0 where v1_0.status=? or v1_0.eta<? order by v1_0.id
-- [APL Raffles/ARRIVED/9200, Seaspan Ganges/SAILING/4250]
```

**How null combining works (simple equivalent code; Practice P1 checks it against real Spring Data on 300 random filter sets, 0 mismatches):**

```java
static Spec compose(Spec a, Spec b, boolean and) {    // the rule in Spring Data's SpecificationComposition
  return () -> {
    Pred x = a.toPredicate(), y = b.toPredicate();
    if (x == null) return y;            // a skipped -> just b
    if (y == null) return x;            // b skipped -> just a
    return and ? cb.and(x, y) : cb.or(x, y);
  };
}
```

Surprise worth remembering: `anyOf(nullSpec, nullSpec)` has **no** predicate, so it returns **every row**, not zero rows. An OR of "nothing" behaves as "no filter". If "no filter chosen" should mean "show nothing", handle it before calling the repository.

**Fetch joins inside a Specification:** with `findAll(spec, pageable)` the same `toPredicate` also runs for the count query, and a `root.fetch(...)` there fails because a count query has no entity to fetch into. Guard it: `if (Long.class != query.getResultType()) root.fetch("destination");` (from memory, not run on the box).

## 5. Custom repository fragments

**One line:** when a derived query, `@Query` or Specification isn't enough, write a normal class with your own code and Spring Data mixes it into the repository.

**Analogy:** a standard car (Spring Data repository) plus an after-market part you fitted yourself (the fragment). From outside it's still one car.

**How:**
1. An interface with your methods: `interface VoyageRepoCustom { Map<Status, Long> countByStatus(); }`
2. A class named **interface name + `Impl`** in a scanned package: `class VoyageRepoCustomImpl implements VoyageRepoCustom`. It's a normal Spring bean: inject `EntityManager`, `JdbcTemplate`, anything.
3. The repository extends both: `interface VoyageRepo extends JpaRepository<Voyage, Long>, JpaSpecificationExecutor<Voyage>, VoyageRepoCustom {}`.

```java
class VoyageRepoCustomImpl implements VoyageRepoCustom {
  @PersistenceContext EntityManager em;
  @Override public Map<Status, Long> countByStatus() {
    CriteriaBuilder cb = em.getCriteriaBuilder();
    CriteriaQuery<Tuple> q = cb.createTupleQuery();
    Root<Voyage> v = q.from(Voyage.class);
    q.multiselect(v.get("status").alias("s"), cb.count(v).alias("n")).groupBy(v.get("status")).orderBy(cb.asc(v.get("status")));
    Map<Status, Long> out = new LinkedHashMap<>();
    for (Tuple t : em.createQuery(q).getResultList()) out.put(t.get("s", Status.class), t.get("n", Long.class));
    return out;
  }
}
```

**Real output (F1):**

```text
select v1_0.status c0,count(v1_0.id) c1 from voyage v1_0 group by c0 order by 1
-- {ARRIVED=1, CANCELLED=1, PLANNED=1, SAILING=3}
-- repository proxy class implements VoyageRepoCustom: true
```

**How Spring wires it (one paragraph):** at startup Spring Data builds a JDK proxy for `VoyageRepo`. For each method it decides who answers: a fragment implementation (found by the `Impl` postfix, configurable with `@EnableJpaRepositories(repositoryImplementationPostfix = ...)`), the base class `SimpleJpaRepository` (CRUD, Specifications), or a generated query (derived or `@Query`). Fragments win over the base class, so a fragment can even override `save` (from memory, not run on the box). Fragments can be shared by many repositories (`interface Auditable<T> { ... }` with one `AuditableImpl`).

**Use a fragment for:** bulk JDBC work, complex Criteria, calling stored procedures, vendor-specific SQL (`SKIP LOCKED` queues), mixing JPA with `JdbcTemplate`.

## 6. Second-level cache (L2)

**One line:** a cache shared by **all** sessions of one SessionFactory that keeps entity data by id, so a second session can get the row without SQL.

**Analogy:** the first-level cache is the papers on one clerk's desk (gone when the shift ends). The second-level cache is the shared filing cabinet in the office: every clerk checks it before calling the archive (the database). If someone changes the archive behind the office's back, the cabinet is wrong until it's cleared.

**Terms:**
- **First-level cache:** the persistence context, one per Session, always on (Day R11).
- **Second-level cache:** optional, per SessionFactory (per JVM, or clustered with a distributed provider). Stores the **disassembled state** (an array of column values) per id, not your Java objects.
- **Region:** a named cache area, by default one per entity class (`rb.Port`), per collection role, plus query results and update timestamps.
- **Provider / RegionFactory:** the cache library. Here: JCache (JSR-107) API with Ehcache 3 behind it (`hibernate.cache.region.factory_class=jcache`). Others: Infinispan, Hazelcast, Caffeine via its JCache adapter.
- **Concurrency strategy** (`@Cache(usage = ...)`):
  - `READ_ONLY`: data never changes (country list); updating such an entity throws.
  - `NONSTRICT_READ_WRITE`: no locks; after a write the entry is invalidated; a short stale window is possible.
  - `READ_WRITE`: soft locks during a write so other sessions don't read a half-committed value; the usual choice for data that changes rarely.
  - `TRANSACTIONAL`: needs a JTA-aware cache (Infinispan in a JTA app server).
- **Hit / miss / put:** found in cache / not found / stored after a DB load.

**Setup (what this day ran):**

```xml
<dependency><groupId>org.hibernate.orm</groupId><artifactId>hibernate-jcache</artifactId></dependency>
<dependency><groupId>org.ehcache</groupId><artifactId>ehcache</artifactId><classifier>jakarta</classifier></dependency>
```

```properties
spring.jpa.properties.hibernate.cache.use_second_level_cache=true
spring.jpa.properties.hibernate.cache.use_query_cache=true
spring.jpa.properties.hibernate.cache.region.factory_class=jcache
spring.jpa.properties.hibernate.javax.cache.missing_cache_strategy=create
spring.jpa.properties.hibernate.generate_statistics=true
```

```java
@Entity @Cache(usage = CacheConcurrencyStrategy.READ_WRITE)   // org.hibernate.annotations.Cache
class Port { @Id String code; String name; String country; }
```

`missing_cache_strategy=create` lets Hibernate create regions with default settings; in production you configure size and time-to-live per region in an `ehcache.xml` (from memory, not run on the box). The default `shared-cache-mode` is `ENABLE_SELECTIVE`: only entities with `@Cache`/`@Cacheable` are cached.

**Real output (L1): the same Port in two sessions:**

```text
select p1_0.code,p1_0.country,p1_0.name from port p1_0 where p1_0.code=?
-- session 1: Chennai
-- session 2: Chennai
-- stats: L2 hits=1 misses=1 puts=1 entity loads from DB=1
```

**Dry run:** session 1: persistence context empty → L2 lookup `rb.Port#INMAA` → miss → SELECT → put into L2 → return. Session 2: persistence context empty (new session) → L2 lookup → **hit** → build a Port from the cached values → no SQL.

**Real output (L2): an update through Hibernate keeps L2 correct:**

```text
update port set country=?,name=? where code=?
-- next session reads: Chennai Port
-- stats: L2 hits=1 misses=0
```

With READ_WRITE, Hibernate locks the entry at flush and writes the new state into the cache after commit.

**Real output (L3): another program updates the table with plain JDBC:**

```text
-- JDBC rows updated: 1
-- Hibernate reads: Chennai Port   <- STALE, from L2
select p1_0.code,p1_0.country,p1_0.name from port p1_0 where p1_0.code=?
-- after evict(Port, INMAA): MAA (renamed by another app)
```

**This is the biggest L2 risk.** Hibernate only knows about changes made through Hibernate in this JVM (or through a clustered cache). A DBA's script, another microservice, a stored procedure, or a second app instance with its own local Ehcache → stale reads until eviction or expiry. Fixes: cache only data that one app owns; set a time-to-live; evict on events (`emf.getCache().evict(Port.class, id)`); use a clustered provider for multi-instance apps.

**Real output (L4): a native UPDATE through Hibernate on an unrelated table:**

```text
-- SGSIN in cache before: true
update voyage set teu = teu + 1 where id < 0
-- native update on table voyage, rows=0
-- SGSIN in cache after native update of an UNRELATED table: false
...
update voyage set teu = teu + 1 where id < 0
-- SGSIN in cache after native update with addSynchronizedEntityClass(Voyage): true
```

(Excerpt: the `select` that re-cached SGSIN between the two updates is left out.) Hibernate can't parse native SQL to know which tables it touches, so it plays safe and **clears the whole second-level cache**, even though the update touched 0 rows of a different table. Tell it what the query touches with `NativeQuery.addSynchronizedEntityClass(Voyage.class)` (or `addSynchronizedQuerySpace("voyage")`) and only that region is invalidated.

**Collection cache (one line):** `@Cache` on a `@OneToMany` field caches the list of child ids for each parent; the children themselves must also be cached, or each id becomes a separate SELECT (from memory, not run on the box).

**When L2 is worth it:** read-mostly reference data (ports, currencies, tariffs, configuration), read far more often than written, owned by this app. **Not** for: rapidly changing rows (more invalidation than hits), huge tables, data that other systems update.

## 7. Query cache

**One line:** caches the **result of a query** (for exact JPQL + parameter values), and throws it away whenever any table the query reads is written through Hibernate.

**Analogy:** a "frequently asked questions" sheet. The answer to "which Indian ports do we serve?" is kept, but the sheet is torn up as soon as anyone edits the ports register.

**Terms:**
- **Query results region:** key = SQL + parameter values + paging; value = the result rows (ids or full data, see "layout").
- **Update timestamps region (`UpdateTimestampsCache`):** for each table, the time of the last write through Hibernate. A cached result is used only if it is **newer than the last write to every table the query reads** (its *query spaces*).
- Turn on with `hibernate.cache.use_query_cache=true` and mark each query: `.setHint("org.hibernate.cacheable", true)`, or `@QueryHints(@QueryHint(name = "org.hibernate.cacheable", value = "true"))` on a Spring Data method.

**Real output (Q1):**

```text
select p1_0.code from port p1_0 where p1_0.country=? order by p1_0.code
-- run 1: [INMAA, INNSA]
-- run 2: [INMAA, INNSA]
-- stats: query cache hits=1 misses=1 puts=1
insert into port (country,name,code) values (?,?,?)
select p1_0.code from port p1_0 where p1_0.country=? order by p1_0.code
-- after inserting INCCU: [INCCU, INMAA, INNSA]
-- stats: query cache hits=1 misses=2 puts=2
```

**Dry run:** run 1: miss → SQL → store result with time t1. Run 2: same query + same parameter → result time t1 is newer than the last write to `port` → hit, no SQL. Insert INCCU: `port` timestamp becomes t3 > t1. Run 3: the cached result is older than the table's last write → stale → SQL → new result stored. Note: the insert of a port **with a different country** would also invalidate it: invalidation is per table, not per row. Practice P4 models this and was checked against real Hibernate on 200 random query/write sequences: 0 mismatches.

**The classic N+1 trap, and what Hibernate 6.5+ changed (real Q2).** `Berth` is **not** in the second-level cache. Run the same cacheable `from Berth` twice:

Default settings (Hibernate 6.6.53):
```text
-- run 1:
select b1_0.id,b1_0.name from berth b1_0 order by b1_0.id
-- got 3 berths: [B1, B2, B3]
-- run 2:
-- got 3 berths: [B1, B2, B3]
```

With `hibernate.cache.query_cache_layout=SHALLOW` (the old Hibernate 5 behaviour):
```text
-- run 1:
select b1_0.id,b1_0.name from berth b1_0 order by b1_0.id
-- got 3 berths: [B1, B2, B3]
-- run 2:
select b1_0.id,b1_0.name from berth b1_0 where b1_0.id=?
select b1_0.id,b1_0.name from berth b1_0 where b1_0.id=?
select b1_0.id,b1_0.name from berth b1_0 where b1_0.id=?
-- got 3 berths: [B1, B2, B3]
```

- **SHALLOW** layout stores only the **ids** of entity results. On a hit, Hibernate loads each entity by id: from L2 if the entity is cached, otherwise **one SELECT per row**. A "cached" query that returns 500 rows = 500 SELECTs: slower than no cache at all.
- Since Hibernate 6.5 the default layout (`AUTO`) stores **full row data** for entities that aren't in L2, and ids for those that are (as I remember the docs; the two runs above show the effect). Many blog posts and interview answers still describe the Hibernate 5 behaviour, so mention both.

**When the query cache is worth it:** the same query with the same parameters runs very often, the tables it reads are rarely written, and the result is small. Otherwise every write to the table throws the results away, and you pay to store them for nothing. Spring's `@Cacheable` on a service method (with Redis) is often simpler and lets you control eviction yourself.

## 8. Built-in explained: `LinkedHashMap` as an LRU cache

**Why it's here:** cache regions have a maximum size, and "least recently used" (LRU) is the classic eviction rule. Ehcache's own eviction is more elaborate (from memory, not run on the box); `LinkedHashMap` shows the idea and is what you'd write in an interview.

**How `LinkedHashMap` works inside:** it's a `HashMap` (array of buckets → O(1) lookup) where every entry also has `before`/`after` pointers forming a **doubly linked list**. With `accessOrder = true`, every `get` or `put` of an existing key moves that entry to the tail. The head is the least recently used. After each insertion it calls `removeEldestEntry(head)`; return `true` to delete the head.

```java
class Lru<K, V> extends LinkedHashMap<K, V> {
  private final int cap;
  Lru(int cap) { super(16, 0.75f, true); this.cap = cap; }        // true = access order
  @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > cap; }
}
```

**Simple equivalent without LinkedHashMap** (what the class does for you):

```java
class Node { String key; Node prev, next; }
Map<String, Node> map = new HashMap<>(); Node head = new Node(), tail = new Node(); // sentinels, head.next = oldest
// get(k): n = map.get(k); if n != null -> unlink(n); linkBeforeTail(n)        O(1)
// put(k): n = new Node(k); map.put(k, n); linkBeforeTail(n);
//         if map.size() > cap -> old = head.next; unlink(old); map.remove(old.key)  O(1)
```

**Complexity:** `get`, `put`, eviction O(1) average; space O(capacity). Practice P3 uses it. Gotcha: with the default `accessOrder = false` the order is insertion order, so you get FIFO, not LRU (Practice P3's mutant 4 is exactly that bug, and the tests caught it).

## 9. Common mistakes and gotchas

1. **Joins in a Specification outside the null check:** an inner join filters rows even when the filter is off. Create joins only when needed (real S1 shows no join for `toCountry(null)`).
2. **`anyOf` of all-null specs returns everything** (checked on real Spring Data, Practice P1).
3. **`spec.not()` doesn't compile in Spring Data 3.5**; it's `Specification.not(spec)` (real compile error).
4. **Fetch join in a Specification used with `Pageable`** breaks the count query; guard with `query.getResultType()`.
5. **Paging without a unique ORDER BY tie-breaker** → duplicate or missing rows across pages.
6. **Paging + collection fetch join** → Hibernate paginates in memory with a warning (backend/day-23 covered it; the fix is two queries: ids page, then fetch by ids).
7. **Counting costs:** `Page` runs `select count(*)`; on big tables use `Slice` (no count, it fetches size+1 rows to know if there's a next page).
8. **Assuming L2 sees all changes:** JDBC/other apps/other instances make it stale (real L3).
9. **Native updates clear the whole L2** unless you add synchronized entity classes or query spaces (real L4).
10. **Query cache with frequently written tables** = constant invalidation (real Q1 shows one insert invalidating it).
11. **The SHALLOW query cache N+1** (real Q2 with `SHALLOW`).
12. **Caching mutable, frequently updated entities** with READ_WRITE: lock traffic and invalidation; usually not worth it.
13. **Reading fields of a lazy proxy directly** (`voyage.destination.country` where the fields are accessed without getters): the proxy's own fields are empty. In one of my checker programs this printed `null` for every country (real); `Hibernate.unproxy(...)` or calling getters fixes it. Entities used with lazy proxies should be read through getters.
14. **`org.hibernate.annotations.Cache` vs Spring's `@Cacheable`:** different things. The first is Hibernate L2 for entities; the second is Spring's method-result cache.

## 10. Interview Q&A

**Q1. Why use the Criteria API instead of JPQL?**
When the query's shape depends on runtime input (optional filters, optional joins, dynamic sort). It's type-checked (fully with the static metamodel), avoids string concatenation, and every value is a bind parameter. For fixed queries JPQL is more readable. Both turn into the same SQM tree and SQL in Hibernate 6.

**Q2. What is a Specification and how do you combine them?**
A functional interface `toPredicate(root, query, cb)` returning a `Predicate`, or `null` for "no condition". Combine with `and`, `or`, `Specification.not`, `allOf`, `anyOf`; pass to `JpaSpecificationExecutor.findAll(spec, pageable)`. Null predicates are skipped, so optional filters are trivial.

**Q3. How does Spring Data run `findAll(spec, pageable)`?**
Builds a Criteria query from the spec, adds sort and offset/limit, runs it; then, unless the total can be deduced from a short first or last page, runs a count query with the same predicate.

**Q4. How do you add a custom method to a Spring Data repository?**
A fragment interface, an implementation class named `<Fragment>Impl`, and the repository interface extends the fragment. Spring Data's proxy routes those methods to your bean.

**Q5. First-level vs second-level cache?**
First-level: the persistence context, per Session, always on, guarantees one object per id in a session. Second-level: optional, per SessionFactory, shared across sessions, stores disassembled state, needs a provider and per-entity opt-in, can be stale if the DB is changed outside Hibernate.

**Q6. Name the L2 concurrency strategies.**
READ_ONLY, NONSTRICT_READ_WRITE, READ_WRITE (soft locks; the common choice), TRANSACTIONAL (JTA).

**Q7. How does the query cache know a result is stale?**
The update timestamps region stores, per table, the last write through Hibernate. A cached result is used only if it was stored after the last write to every table in its query spaces. Writes outside Hibernate are invisible to it.

**Q8. What is the query-cache N+1 problem?**
With the SHALLOW layout (Hibernate 5, and optional in 6), the cache stores only ids; on a hit, each entity is loaded by id, one SELECT per row if the entity isn't in L2. Fix: cache the entity too, or (Hibernate 6.5+) the default layout stores full data for uncached entities.

**Q9. Your app runs on 4 pods with a local Ehcache L2. Problem?**
Each pod has its own cache; a write on pod 1 updates only pod 1's cache. Pods 2–4 serve stale data until expiry. Use a clustered/distributed provider (Infinispan, Hazelcast), keep L2 only for read-only data, or rely on short TTLs.

**Q10. A native SQL update ran and suddenly the cache hit ratio dropped to zero. Why?**
Hibernate clears all L2 regions for a native mutation it can't analyse (real L4). Add `addSynchronizedEntityClass` / `addSynchronizedQuerySpace`.

**Q11. When would you not use the second-level cache?**
Data written often, data changed by other systems, large tables with random access, or when correctness must be immediate. Prefer indexes and good queries first; cache last.

## 11. Scenario questions

**S1. A "search voyages" endpoint takes 8 optional query parameters plus paging and sort.**
`VoyageSpecs` with one null-safe method per filter, `Specification.allOf(...)`, `repo.findAll(spec, pageable)`. Return a DTO page (projection) for the list. If counting is slow, return a `Slice` and show "next" instead of "page 3 of 120".

**S2. The port master table is read on every booking request (thousands per minute) and edited twice a month through the admin screen of the same app.**
Perfect for L2: `@Cache(READ_WRITE)` on `Port`, Ehcache region with a few thousand entries and a TTL of a few hours as a safety net. If the app runs on many pods, use a TTL or a distributed cache, or evict on an admin-change event published to all pods.

**S3. After enabling the query cache on the "all berths" list, the page got slower.**
Likely SHALLOW layout (or Hibernate 5) and `Berth` not cached → one SELECT per row on every hit (real Q2). Cache `Berth` in L2 or use the full layout; or drop the query cache and use Spring `@Cacheable` on the service method.

**S4. A nightly stored procedure updates tariffs; users see yesterday's rates until noon.**
Tariffs are L2-cached and the procedure bypasses Hibernate (real L3 pattern). After the batch, evict the region (`emf.getCache().evict(Tariff.class)`) via an admin endpoint/scheduler, or set a TTL shorter than the acceptable staleness.

**S5. You need a repository method using PostgreSQL `FOR UPDATE SKIP LOCKED` to pick jobs from a queue table.**
A fragment `JobRepoCustom.claimNext(int n)` with `JobRepoCustomImpl` running a native query (with `addSynchronizedEntityClass(Job.class)` if it updates) inside a transaction.

## 12. Revision summary

- **Criteria API:** `CriteriaBuilder` → `CriteriaQuery<T>` → `Root` → `Predicate`s added only for present filters; `construct` for DTOs, `subquery`, tuple + `groupBy`; same SQL as JPQL; values become bind parameters (real).
- **Specifications:** `toPredicate(root, query, cb)`, `null` = skip; `and/or`, static `not`, `allOf/anyOf`; `JpaSpecificationExecutor`; Pageable adds a count query unless a short first/last page gives the total (real, 64/64 cases); `anyOf` of nothing = all rows (real).
- **Fragments:** `XCustom` + `XCustomImpl` + repository extends `XCustom`; proxy routes calls (real).
- **L2 cache:** per SessionFactory, opt-in `@Cache`, provider via JCache (Ehcache 3), strategies READ_ONLY / NONSTRICT_READ_WRITE / READ_WRITE / TRANSACTIONAL; hit after first load (real); updates via Hibernate keep it right (real); JDBC/other apps make it stale (real); native updates clear everything unless synchronized (real).
- **Query cache:** per query + parameters, invalidated by any Hibernate write to a read table (real); SHALLOW layout = N+1 on hits for uncached entities (real); Hibernate 6.5+ default stores full data for those.
- **LRU:** `LinkedHashMap(accessOrder=true)` + `removeEldestEntry`, O(1).
