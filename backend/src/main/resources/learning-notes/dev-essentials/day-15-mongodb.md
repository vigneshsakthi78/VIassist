# Dev Essentials Day 15: MongoDB (the document model, schema design with embed vs reference, indexes and explain(), the aggregation pipeline, transactions, replica sets, sharding, and the Java driver with Spring Data MongoDB)

**Goal:**
- Understand **how MongoDB stores and finds data**: documents in BSON, collections without a fixed schema, and queries whose rules for **arrays, null and missing fields** surprise SQL developers.
- Design schemas the MongoDB way: **embed** what you read together, **reference** what grows without limit or is shared, and design **for the queries**, not for the entities.
- Read **`explain()`** like a senior: `COLLSCAN` vs `IXSCAN`, keys examined vs documents examined vs returned, in-memory `SORT`, covered queries, and the **ESR rule** (Equality, Sort, Range) for compound indexes.
- Use the **aggregation pipeline** (`$match`, `$group`, `$unwind`, `$lookup`, `$facet`, `$bucket`, `$setWindowFields`).
- Know **transactions, replica sets** (write concern, read preference, elections, the oplog), **change streams** and **sharding** (shard keys, targeted vs scatter-gather queries, chunks).
- Write it in **Java**: the sync driver, builders, records with codecs, bulk writes, `withTransaction`, and what **Spring Data MongoDB** adds.
- Ready for: "SQL vs MongoDB?", "Embed or reference?", "How do you index this query?", "What does explain show?", "What is the ESR rule?", "Does MongoDB support transactions?", "What happens when the primary dies?", "w:1 vs w:majority?", "How do you choose a shard key?", "Why is `{a: {$gt: 3, $lt: 6}}` matching the wrong documents?".

**How this relates to the others:** [Day 10](day-10-sql-tuning-with-explain.md) taught B+tree indexes and `EXPLAIN` in MySQL; MongoDB indexes are B-trees too, so most of that carries over. [Day 11](day-11-sql-window-functions-and-advanced-queries.md) has the window functions that `$setWindowFields` copies. The [system design track](../system-design/INDEX.md) covers replication, consistency and sharding in theory; today you watch them on a real cluster. Day 16 (Kafka) and Day 17 (Cassandra) continue the "other data tools" block.

**How this was verified, honestly:**
- **A real server:** **MongoDB 8.0.4** Community (the official `mongodb-linux-x86_64-debian12-8.0.4.tgz` from fastdl.mongodb.org, run on this Debian 13 box), bound to `127.0.0.1` only, data under `/tmp`, everything stopped and deleted afterwards. I ran **a 3-member replica set** (`rs0`) **and a sharded cluster** (a config server, 2 shards, a `mongos` router), 8 processes in all, with `cluster.sh`.
- `mongolab.py` (**pymongo 4.20.2** in a throwaway `/tmp` virtual environment): 9 sections against the real servers (BSON, query traps, updates, 20,000-document index and `explain()` experiments, aggregation, transactions, write concerns and a **real failover**, change streams, sharding). Same output on 6 runs (md5 `81c36362`); the pasted output is a 7th run. It prints no timings and no ObjectId values, so it repeats.
- `MongoJavaLab.java`: the **real Java driver mongodb-driver-sync 5.17.0** (the latest on Maven Central on 9 Dec 2026, with `bson`, `mongodb-driver-core` and `bson-record-codec` 5.17.0, fetched with `curl` because the box has no Maven) against the real replica set. Same output on 6 runs (md5 `2c4fdb63`).
- `MiniMongo.java`: **a tiny query matcher and sorter written by hand on the JDK only** (a 30-line JSON parser, BSON comparison order, path resolution through arrays, 12 operators, array sort keys), to show what the server does inside.
- **Independent check** (`xcheck.py`, seed 2515): **200 random documents** full of traps (mixed types, null, missing fields, arrays of scalars, arrays of sub-documents, empty arrays) and **3,000 random filters with random sorts**, answered three ways: **MiniMongo**, the **real MongoDB 8.0.4**, and a **plain-Python model**: **0 differ** in any pair (about 150,000 `_id`s compared in order). A second seed (77) also gave 0. A test of the test spoils 30 answers and the check counts exactly **30**.
- **Not run on the box, from memory:** Spring Data MongoDB and Spring Boot settings, MongoDB Atlas, Compass and `mongosh` (the tarball has no shell; I used pymongo instead), Atlas Search, time-series and capped collections in depth, the `$jsonSchema` validator output, and version history. Those parts are labelled.
- **What I changed after a run, disclosed:**
  - The first cross-check showed **182** differences, all for "sort by `_id`": my harness sent the sort `[(_id, -1), (_id, 1)]` (my tie-breaker repeated the key), and the server used only one of them. I fixed the harness (no tie-breaker when sorting by `_id`).
  - The second run showed **26** differences: I had assumed that a path through an **empty array** (`items.qty` when `items: []`) gives "missing", so `{items.qty: null}` matched. The real server says **an empty array gives no value at all**, so it does **not** match null. Fixed in MiniMongo and the Python model.
  - MiniMongo then **crashed** (an `IndexOutOfBoundsException` inside the sort) when a sort path gave no value at all; I now treat that as null, which is what the server does.
  - I then added the path `a.x` (a field inside an array of **scalars**), and **16** queries differed: I had made scalar elements give "missing"; the real server gives **no value** for them (only sub-document elements are walked into). Fixed; then **0** differences on both seeds.
  - `mongolab.py` first printed the ping reply with cluster timestamps, the shard that held the unsharded data was chosen at random (so the per-shard counts changed between runs), and three lines were confusing (a partial-index probe that printed nothing, a shard-key update that I expected to fail but which succeeded, a transaction demo with a meaningless message). I pinned the primary shard (`primaryShard: 'sha'`), printed what really happened in each case, and only then took the 6-run md5. The Java lab's first run printed the ping reply with timestamps too; it now prints only `ok`.

---

## 1. Words you need today
> **In one line:** MongoDB stores **documents** (JSON-like records with nested objects and arrays) in **collections**, finds them with **indexes**, copies them to other servers with a **replica set**, and splits them across servers with **sharding**.
>
> **Picture:** a filing cabinet where each folder (document) holds everything about one vessel call, including its list of papers, instead of spreading it over five tables you must join again.

- **Document:** one record, a set of `field: value` pairs, where a value may be a number, string, boolean, null, date, ObjectId, a nested document or an array. Like a row, but it can nest.
- **Collection:** a group of documents (like a table) with **no fixed schema** unless you add a validator.
- **Database:** a group of collections. **Namespace:** `database.collection`, e.g. `d15.docs`.
- **BSON (Binary JSON):** the binary format MongoDB stores and sends. It has more types than JSON (int32, int64, double, decimal128, date, ObjectId, binary) and starts with its total length in 4 bytes. A document may be at most **16 MB**.
- **`_id`:** the required primary key of every document; unique in its collection; if you don't give one, the driver creates an **ObjectId**.
- **ObjectId:** a 12-byte id: 4 bytes of creation time (seconds), 5 random bytes per process, 3 bytes of a counter. So ids made later are (nearly always) larger.
- **Embedding:** putting related data inside the document (a vessel call with its array of documents). **Referencing:** storing the other document's `_id` and fetching it separately (or with `$lookup`).
- **Index:** a sorted B-tree of field values pointing to documents. **Compound index:** on several fields in order. **Multikey index:** an index on an array field (one key per element).
- **Query planner:** the part of the server that picks an index for a query. **`explain()`:** shows the chosen plan and, with `executionStats`, how much work it did.
- **COLLSCAN:** read every document. **IXSCAN:** walk an index range. **FETCH:** load the documents the index pointed to. **SORT:** sort in memory. **PROJECTION_COVERED:** the answer came from the index alone.
- **Aggregation pipeline:** a list of stages (`$match`, `$group`, ...) each transforming a stream of documents; MongoDB's `GROUP BY`, `JOIN` and more.
- **Replica set:** a group of `mongod` servers with the same data: one **primary** takes writes, **secondaries** copy it; if the primary fails, the others **elect** a new one.
- **Oplog (operations log):** a special capped collection on each member listing every change; secondaries replay it.
- **Write concern (`w`):** how many members must have the write before the server says "ok": `w: 1` (the primary), `w: "majority"`, or a number. **Read concern:** how committed the data you read must be (`local`, `majority`, `snapshot`). **Read preference:** which member you read from (`primary`, `secondary`, `nearest`, ...).
- **Transaction:** several reads and writes that commit or abort together (multi-document since 4.0 on replica sets, 4.2 on sharded clusters).
- **Change stream:** a live feed of changes to a collection, read from the oplog, resumable with a **resume token**.
- **Sharding:** splitting a collection across **shards** (each one a replica set) by a **shard key**. **Chunk / range:** a contiguous slice of shard-key values living on one shard. **`mongos`:** the router your application connects to. **Config servers:** hold the metadata (which chunk lives where). **Balancer:** moves chunks to even the shards out.
- **Targeted query:** the router can send it to one shard (the filter has the shard key). **Scatter-gather (broadcast):** it must ask every shard.
- **Collation:** rules for comparing strings (case, accents, language), e.g. strength 2 = ignore case.

## 2. Why MongoDB, and when not
> **In one line:** choose MongoDB when your data is naturally a nested object read and written as a whole, and its shape varies; choose a relational database when you need many-to-many joins, strict constraints and ad-hoc reporting across everything.
>
> **Picture:** a lunch box packed per person (document) vs a canteen with separate trays of rice, curry and curd (tables) you combine at the counter (join).

| Question | MongoDB | MySQL / PostgreSQL |
|---|---|---|
| Data shape | nested, varies per record (vessel call with its documents, product catalogue with different attributes) | flat, regular, many relationships |
| Reads | "give me this whole thing by id" is one document read | joins rebuild the thing from rows |
| Schema changes | add a field any time; old documents simply lack it | `ALTER TABLE` (fast for some changes in MySQL 8, slow for others) |
| Joins | `$lookup` exists but is slower and limited; design to avoid it | the core strength |
| Transactions | yes (4.0+), but a design that needs them everywhere is a smell | the default |
| Scale out | built-in sharding | mostly scale up, or shard by hand / Vitess / Citus |
| Constraints | unique indexes and validators only; no foreign keys | foreign keys, CHECK, NOT NULL |

- Real uses: product catalogues, content and CMS, user profiles and settings, IoT and event data, logs, mobile back ends, document metadata with varying attributes (a DMS where each document type has its own fields is a classic fit).
- When it hurts: accounting ledgers with many cross-entity constraints, heavy ad-hoc reporting with joins across 10 entities, data that is truly relational (many-to-many everywhere).
- Interview line: "I choose the database from the **access patterns**: if each request reads one aggregate by key and the shape varies, a document store fits; if requests join and constrain across entities, relational."

## 3. Documents and BSON (run on the real server, Section 1 of the output)
> **In one line:** a document is a typed, ordered, nested map, stored as BSON with a 4-byte length in front; numbers of different types compare by value; at most 16 MB.
>
> **Picture:** a parcel with its weight written on the outside first (the length), so the postman knows how much to pick up before opening it.

- BSON layout: `int32 total length`, then for each field `1 type byte + field name + 0 byte + value`, then a final `0` byte. The lab's 6-field vessel document is **124 bytes**, and its first 4 bytes are `7c000000` = 124 little-endian.
- **Dry run: BSON size of `{_id: 1, v: "MSC ANNA"}`** (the Java lab prints 30):
  1. Length prefix: 4 bytes.
  2. `_id` as int32: type 1 + `"_id"` 3 + terminator 1 + value 4 = 9.
  3. `v` as string: type 1 + `"v"` 1 + terminator 1 + string length 4 + `"MSC ANNA"` 8 + its terminator 1 = 16.
  4. End of document: 1.
  5. Total: 4 + 9 + 16 + 1 = **30**. Field names are stored in **every** document, so long names cost space on every record (one reason teams use short names in huge collections).
- `_id` comes first; other fields keep the order you wrote them (`['_id', 'z', 'a', 'm']` in the lab). Field order matters for **whole-document equality** and for sub-document equality (`{a:1, b:2}` ≠ `{b:2, a:1}` as values).
- Numbers: `{v: 1}` matched int32 `1`, double `1.0`, int64 `1` and decimal128 `1` (all **numbers compare by value**), not the string `"1"`. For money, use **Decimal128** (Java `BigDecimal` maps to it), never double.
- The 16 MB limit: the driver refused a 17 MB document before sending (`DocumentTooLarge`). Big files go to **GridFS** (splits files into 255 KB chunks, from memory) or better, to S3 with a reference.
- Dates: store real BSON dates (`java.util.Date` / `Instant`), always UTC, not strings: strings sort wrongly across formats and can't use date operators.

## 4. Schema design: embed vs reference
> **In one line:** **embed** what is read together and bounded in size; **reference** what is shared, huge, unbounded or updated independently; and shape documents around your most frequent queries.
>
> **Picture:** a passport (embedded photo and details, read together, always) vs a library card that points to books (referenced, shared by many readers, thousands of them).

**The rules, with examples from a DMS (document management) system:**

| Relationship | Choose | Example |
|---|---|---|
| one-to-few, read together | **embed** | a vessel call with its 3–10 port stops |
| one-to-many, bounded (hundreds) | embed, or an array of references | a bill of lading with its 50 container numbers |
| one-to-very-many / unbounded | **reference from the child** (the child stores the parent id) | a vessel with millions of document-audit events: each event has `vesselId` |
| many-to-many | arrays of references on one or both sides | documents and tags, users and groups |
| data shared and updated on its own | reference | a customer's address used by 10,000 shipments |
| data that must show the value **at the time** | embed a copy (snapshot) | the customer name printed on an invoice |

**Patterns worth knowing (names from MongoDB's own material, from memory):**
- **Extended reference:** embed the few fields you always show (`customer: {_id, name}`) plus the id; accept that a name change needs a background update.
- **Subset:** embed the latest 20 comments, keep all comments in their own collection.
- **Bucket:** for time series, one document per sensor per hour holding an array of readings (fewer documents, smaller indexes). MongoDB 5.0+ has native **time-series collections** that do this for you.
- **Computed:** keep `docCount` up to date with `$inc` when adding a document, so you never count on the read path.
- **Outlier:** most vessels have 50 documents, one has 50,000: store the overflow in extra documents with a flag `hasMore: true`.
- **Schema versioning:** a `schemaVersion` field so code can read old and new shapes during a migration.
- **Polymorphic:** one collection, documents of different types with a `type` field (BL, IGM, invoice), common fields indexed.

**Anti-patterns:**
- **Unbounded arrays** (an array that grows forever): the document grows, every update rewrites more, and the 16 MB limit eventually breaks the write. Each array element is also an entry in every multikey index on it.
- **Joins everywhere with `$lookup`**: you rebuilt a relational schema in a store that joins poorly.
- **One collection per customer** or per day: thousands of collections cost files and indexes each (WiredTiger keeps a file per collection and per index).
- **Huge documents read for one field:** split rarely used heavy parts (an embedded PDF in base64!) into another collection.

**Dry run: designing for "show a vessel call with its documents and their status" (the screen opened 5,000 times a day):**
1. Access pattern 1: by `callId`, show the call header and all its documents (10–200). Access pattern 2: find documents pending approval for a user, across calls. Access pattern 3: full audit history of a document.
2. Embed the documents' summaries (`docId, type, status, uploadedAt`) in the call: pattern 1 is one read.
3. Keep the full document records (metadata, versions, file pointer) in `documents`, each with `callId`: pattern 2 is an index `{status: 1, approver: 1, uploadedAt: -1}` on `documents`.
4. Audit events in `audit` with `docId` (unbounded, append-only), index `{docId: 1, at: -1}`.
5. Cost: the status lives in two places. Update both in one transaction, or update `documents` and let a change stream refresh the summary (eventually consistent, simpler). Say which you chose and why.

**Validation (from memory, not run on the box):** a `$jsonSchema` validator on a collection rejects documents missing required fields or with wrong types (`validationLevel: strict|moderate`, `validationAction: error|warn`). Use it for invariants even in a "schemaless" store.

## 5. Queries: the rules that surprise SQL developers (all from the real server, Section 2 of the output)
> **In one line:** a condition on an array field matches if **any element** matches, **each operator may use a different element** unless you use `$elemMatch`, and `null` matches **missing** too.
>
> **Picture:** asking a class "is anyone taller than 150 cm and is anyone shorter than 120 cm?" (two different children may answer) vs "is there **one** child between 120 and 150 cm?" (`$elemMatch`).

1. **Range on an array:** `{scores: {$gt: 3, $lt: 6}}` matched documents **1, 2, 3**. Document 1 has `scores: [1, 9]`: 9 satisfies `$gt: 3` and 1 satisfies `$lt: 6`. `{scores: {$elemMatch: {$gt: 3, $lt: 6}}}` matched only **2**; document 3's `scores` is the scalar 5, and `$elemMatch` needs an array.
2. **Fields of array elements:** `{'items.sku': 'A', 'items.qty': 9}` matched 1 and 2 (document 1 has A in one item and 9 in another). `{items: {$elemMatch: {sku: 'A', qty: 9}}}` matched only 2. **Rule: whenever two conditions must hold for the same array element, use `$elemMatch`.**
3. **null vs missing:** `{eta: null}` matched 1, 2, 4, 5 (stored null **and** missing). `{eta: {$exists: false}}` gives only missing; `{eta: {$type: "null"}}` only a stored null; `{eta: {$ne: null}}` only real values.
4. **Arrays and equality:** `{tags: 'urgent'}` matches any element; `{tags: ['reefer', 'urgent']}` is **whole-array** equality and order matters (no match, the stored order is `['urgent', 'reefer']`); `$all` ignores order. `{tags: []}` and `{tags: {$size: 0}}` find empty arrays. `$size` takes only an exact number (no ranges; store a count field if you need `size > 5`).
5. **Array index in a path:** `{'items.0.qty': 9}` looks at the first item only.
6. **Case:** `{name: 'anna'}` is case-sensitive (binary comparison). Use a **collation** with strength 2 (and an index with the same collation), not a case-insensitive regex (`/^an/i` can't use the index well).
7. **Type bracketing:** `{scores: {$gt: "a"}}` never matches numbers: range operators compare only within one type group.
8. **Sorting arrays:** ascending sorts a document by its array's **smallest** element, descending by its **largest**; missing and null sort first (ascending). In the lab, ascending gave `[4, 5, 1, 2, 3]` and descending `[1, 2, 3, 4, 5]` (doc 1 `[1, 9]` is smallest ascending and largest descending).
9. **Projections:** `{items.sku: 1}` returns the array with only `sku` inside each element; `$slice` returns part of an array.
10. Found by the cross-check (Section 13): a path **through an empty array** or **through an array of scalars** gives **no value**, so `{'items.qty': null}` does **not** match `items: []`, while it does match `items: [{sku: 'A'}]` (an element with no `qty`).

**BSON comparison order** (used by sorts and comparisons across types), from the MongoDB manual, from memory: MinKey < Null < Numbers < Symbol, String < Object < Array < BinData < ObjectId < Boolean < Date < Timestamp < Regular Expression < MaxKey. The cross-check confirmed the part it tested: null/missing < numbers < strings < objects < arrays < booleans.

## 6. Updates and atomicity (Section 3 of the output)
> **In one line:** updates use operators (`$set`, `$inc`, `$push`, ...) and are **atomic per document**; design so that one business change touches one document, and you rarely need a transaction.
>
> **Picture:** writing on one page of a notebook with a pen: nobody can read the page half-written; changing two pages at once needs a different agreement (a transaction).

- `$set` to the same value: matched 1, **modified 0** (the server skips no-op writes; don't use `modifiedCount` to mean "found").
- `$inc`, `$push` with `$each` and `$slice: -2` (keep the last 2: a bounded array, the fix for unbounded growth), `$addToSet` (no duplicates).
- **Positional `$`:** updates the **first** element matched by the query. **`$[]`:** every element. **`$[d]` with `arrayFilters`:** every element matching a condition.
- `replace_one` replaces the whole document (only `_id` survives): sending a full object from a stale read **loses** other people's changes. Prefer `$set` of the changed fields.
- **Upsert:** update or insert if nothing matched; `$setOnInsert` sets fields only on insert. Two concurrent upserts with the same filter can both insert unless a **unique index** stops one (then retry).
- **Sequences:** `findOneAndUpdate({_id: 'docno'}, {$inc: {v: 1}}, upsert, AFTER)` gave 1, 2, 3: an atomic counter (one hot document: fine for hundreds per second, a bottleneck at tens of thousands).
- **Conditional update as a lock-free check-and-set:** 8 threads ran `update_one({_id: 'stock', v: {$gte: 1}}, {$inc: {v: -1}})` for the last item: **exactly 1 succeeded**, stock 0. The filter and the change are one atomic step. This is the MongoDB version of `UPDATE ... WHERE stock >= 1`, and of **optimistic locking** with a `version` field (`{_id, version: 7}` → `$set ..., $inc: {version: 1}`; 0 modified means someone else won).

## 7. Indexes and explain() (real numbers, Section 4 of the output)
> **In one line:** an index is a sorted B-tree; a good plan examines about as many keys as documents it returns, examines no extra documents, and has no in-memory SORT.
>
> **Picture:** the index at the back of a book: page numbers sorted by word; "keys examined" is how many index lines you read, "docs examined" how many pages you opened.

**The three numbers to read in `executionStats`:** `nReturned`, `totalKeysExamined`, `totalDocsExamined`. Ideal: all three about equal (or docs 0 for a covered query).

**Dry run: one query, three indexes** (`{vessel: 'V042', created: {$gte: 50000}}` on 20,000 documents, 49 results):

| Index | Plan | Keys | Docs | Why |
|---|---|---|---|---|
| none | COLLSCAN | 0 | 20,000 | read everything |
| `{vessel: 1}` | FETCH ← IXSCAN | 114 | 114 | all 114 V042 entries, then filter `created` on each fetched document |
| `{vessel: 1, created: 1}` | FETCH ← IXSCAN | 49 | 49 | the index range is exactly `vessel = V042, created ≥ 50000` |

**The ESR rule (Equality, Sort, Range)** for compound index field order. Query: `{status: 'NEW', amount: {$gt: 9000}}` sorted by `created: -1` (389 results):

| Index order | Plan | Keys examined | Why |
|---|---|---|---|
| status, amount, created (E, R, S) | FETCH ← **SORT** ← IXSCAN | 389 | the range on `amount` breaks the `created` order, so it must sort in memory |
| status, created, amount (E, S, R) | FETCH ← IXSCAN, **no SORT** | 3,925 | walks all `NEW` entries in `created` order, skipping keys outside the amount range |

- ESR is a rule of thumb: **E-S-R** removes the blocking sort (best when you `limit(20)` a page: it can stop after 20), **E-R-S** examines fewer keys when the range is very selective. Here the planner itself chose E-R-S (it races candidate plans on a trial run and keeps the one that produces results fastest; the winner is cached per query shape). With `limit(20)`, E-S-R would usually win. **Always check with explain on real data.**
- **Covered query:** `find({vessel: 'V042'}, {_id: 0, vessel: 1, created: 1})` with index `{vessel, created}` gave `PROJECTION_COVERED`, **docs examined 0**. Forget `_id: 0` and it must FETCH (114 docs), because `_id` isn't in that index. Covered queries also can't use multikey fields for coverage.
- **Multikey:** an index on `tags` is multikey (`isMultiKey: true`): one key per element. A compound index may have at most **one** array field per document (from memory: "cannot index parallel arrays").
- **Regex:** a prefix regex `^V04` used a tight range (1,028 keys for 1,027 docs); `/42/` had to scan **all 20,000 keys**. Case-insensitive regex can't use a range either.
- **`$ne` / `$nin`:** use the index but examine almost everything outside one value (7,996 keys): low selectivity, often no better than a scan.
- **Collation:** `cust: 'msc'` gave 5,087 binary matches and 10,028 with strength 2 (msc + MSC); the index with collation is used **only** by queries with the same collation (the lab's plain query fell back to COLLSCAN).
- **Partial index** (`amount` only where `status: 'REJ'`): used when the query includes `status: 'REJ'`; for a query without it the planner chose COLLSCAN: the index doesn't contain every document.
- **Unique index:** creating one on duplicate data fails (E11000 `DuplicateKey`); inserting a duplicate fails with code **11000**. A missing field is indexed as **null**, so **two documents without `docNo` collide**; the fix is a **partial unique index** (`partialFilterExpression: {docNo: {$exists: true}}`), shown working with 2 such documents. (A `sparse` index is the older way.)
- **TTL index:** `expireAfterSeconds: 3600` on a date field: a background task (every 60 s, from memory) deletes expired documents. Good for sessions and OTPs; deletion time is approximate.
- **In-memory SORT:** sorting 20,000 documents by an unindexed field gave `SORT ← COLLSCAN`; a blocking sort must fit in **100 MB** (from memory: `internalQueryMaxBlockingSortMemoryUsageBytes`) or spill to disk (`allowDiskUse`, default on since 6.0, from memory).
- Index costs: each index slows every insert and the updates of its fields, and uses RAM (keep the **working set**, the indexes and hot documents, in the WiredTiger cache). Find unused ones with `$indexStats` (from memory) before deleting; hide one first (`hideIndex`, 4.4+) to test the effect safely.
- Build indexes on a big live collection with care: since 4.2 builds hold an exclusive lock only at the start and end (from memory), but they still cost I/O; build in a quiet hour.

**Index internals and Java complexity:** a lookup is O(log n) to find the start of the range plus O(k) for k keys; WiredTiger uses B-trees with prefix compression for index keys. Compare with Java's `TreeMap.subMap(from, to)`: a red-black tree, O(log n + k). The planner's job is the same as MySQL's (Day 10), with a simpler cost model: it runs candidates for a trial and picks by real work done.

## 8. The aggregation pipeline (Section 5 of the output)
> **In one line:** documents flow through stages in order; filter early with `$match` (it can use an index only at the start), reshape with `$project`, group with `$group`, join with `$lookup`, and fork with `$facet`.
>
> **Picture:** a factory line: sort the raw material (match), cut it (unwind), put items into bins (group), label the bins (project).

| SQL | Aggregation |
|---|---|
| `WHERE` | `$match` |
| `SELECT cols, expressions` | `$project` / `$addFields` / `$set` |
| `GROUP BY ... SUM/COUNT/MAX` | `$group` with `$sum`, `$avg`, `$max`, `$push`, `$addToSet` |
| `HAVING` | `$match` after `$group` |
| `ORDER BY`, `LIMIT`, `OFFSET` | `$sort`, `$limit`, `$skip` |
| `JOIN` | `$lookup` (+ `$unwind`) |
| explode an array into rows | `$unwind` |
| `CASE WHEN` buckets | `$bucket` / `$bucketAuto` |
| window functions | `$setWindowFields` (5.0+) |
| several aggregates in one pass | `$facet` |
| `INSERT INTO ... SELECT` | `$out` / `$merge` |

- The lab: `NEW` 4,001 docs, `REJ` 3,994; the top tags after `$unwind`; `$lookup` to `vessels` then group by flag; `$facet` returned count, a status breakdown (`$sortByCount`) and the top 2 in one pass; `$bucket` by amount; a running total with `$setWindowFields` (8,567 → 11,514 → 18,150 → 21,371).
- **The optimiser reorders:** I wrote `$sort, $match, $limit` and the server ran `LIMIT ← FETCH ← IXSCAN`: it moved `$match` before `$sort` and used the `vessel` index. Still write `$match` first: it documents intent and not every case can be moved.
- Limits (from memory): each stage 100 MB RAM unless it spills (`allowDiskUse`, default since 6.0); the output document still ≤ 16 MB (`$push` of a million items into one group fails); `$lookup` runs a query per input document (index the `foreignField`!), and on sharded collections it has restrictions.
- **Dry run: what `$unwind` does.** `{_id: 7, tags: ['bl', 'haz']}` → `{_id: 7, tags: 'bl'}`, `{_id: 7, tags: 'haz'}`. Empty or missing arrays vanish unless `preserveNullAndEmptyArrays: true` (a classic "where did my documents go?" bug).

## 9. Transactions (Section 6 of the output)
> **In one line:** multi-document ACID transactions work on replica sets and sharded clusters, with snapshot isolation; they abort on write conflicts with a retryable label, and should be short.
>
> **Picture:** a bank teller who takes money out of one account and puts it into another behind a curtain: others see either before or after, never the middle.

- The lab: a transfer of 30 committed (A 70, B 30); a transfer of 500 raised "insufficient funds" inside the callback, and `with_transaction` **aborted** it (nothing changed).
- **Isolation:** inside the transaction A was 69, outside still 70 until commit (**snapshot isolation**, read your own writes).
- **Write conflict:** a second transaction writing the same document failed **at once** with `WriteConflict`, label `TransientTransactionError`: MongoDB doesn't wait for the lock like MySQL; the loser aborts and **retries the whole transaction**. `with_transaction` (Python) and `withTransaction` (Java) retry automatically on that label (up to 120 s in total, from memory) and retry the commit on `UnknownTransactionCommitResult`.
- A plain write to a document the transaction didn't touch went through; when the transaction aborted, only its own change was undone.
- Creating a collection inside a transaction works since 4.4.
- Rules (from memory): default maximum 60 s (`transactionLifetimeLimitSeconds`); keep them small (each holds a snapshot in the WiredTiger cache); a transaction needs a replica set (a standalone `mongod` can't do them, a common surprise in local development; run a single-member replica set). **Design so that most changes are single-document** and use transactions for the rare multi-document invariant.

## 10. Replica sets: write concern, read preference, failover, the oplog (Section 7 of the output)
> **In one line:** one primary takes writes and secondaries copy its oplog; `w: "majority"` waits until a majority has the write so it survives a failover; if the primary goes away, the others elect a new one in seconds and the driver retries.
>
> **Picture:** a head clerk (primary) writes every entry in the register (oplog), assistants copy it line by line; if the head clerk falls ill, the assistants vote for a new head.

- 3 members: 1 PRIMARY, 2 SECONDARY. An odd number of voting members (3, 5, 7) so a majority exists after one (or two) failures; use an **arbiter** only when you must (it votes but holds no data, and it weakens `majority` writes).
- **Write concern:**
  - `w: 1`: the primary has it. If the primary dies before a secondary copies it, the new primary doesn't have it and the old one **rolls it back** when it returns. Fast, can lose acknowledged writes.
  - `w: "majority"` (the default since 5.0, from memory): acknowledged writes survive any single failure in a 3-member set.
  - `w: 3` worked; **`w: 4` on 3 members** failed with `UnsatisfiableWriteConcern`, and the lab shows the write **still happened on the primary**: a write-concern error does **not** undo the write. Same with `wtimeout`: a timeout means "not confirmed yet", not "failed". Make writes **idempotent** so a retry is safe.
  - `j: true`: on disk in the journal.
- **Read preference:** `primary` (default, read your writes), `primaryPreferred`, `secondary`, `secondaryPreferred`, `nearest`. Secondary reads can be **stale** (replication lag): the lab waited until the secondary saw all 3 documents. Use secondaries for reports and analytics, not for "save then show".
- **Read concern:** `local` (default, may later roll back), `majority` (won't roll back), `snapshot` (transactions), `linearizable` (primary only, strongest, slowest). **Causal consistency** (a session option) gives read-your-writes even on secondaries.
- **The oplog entry of an update is a diff of the result:** `{'$v': 2, 'diff': {'u': {'name': 'NEWER'}}}`, and the `$inc` became `{'u': {'v': 0}}`, the **resulting value**. Oplog entries are **idempotent**: replaying one twice gives the same state, which is why `$inc` isn't stored as "add 1".
- **Failover, for real:** I stepped the primary down; a **different member** was elected within 15 seconds (an election usually takes a few seconds; `electionTimeoutMillis` is 10 s by default, from memory, for detecting a dead primary), and the **same client kept writing** without any code change: the driver's monitor found the new primary and sent the insert there (had the insert hit the old primary mid-switch, **retryable writes**, on by default, would have re-sent it once; the lab doesn't prove which of the two happened).
- Your code still needs: timeouts, an idempotent design, and to expect `NotWritablePrimary` / network errors during the switch for operations that aren't retryable (multi-document `updateMany` is not retryable, from memory).

## 11. Change streams (Section 8 of the output)
> **In one line:** subscribe to inserts, updates and deletes of a collection, in order, and resume after a crash from the last token.
>
> **Picture:** a newspaper subscription with numbered issues: if you go on holiday, you tell the office "send me everything after issue 1,204".

- The lab saw `insert` (with the full document), `update` (with `updatedFields: {st: 'OK'}`; the full document needs `fullDocument: 'updateLookup'` and is read **at event time**, so it may already be newer, or null after a delete), and `delete` (only the key).
- Store the **resume token** after processing each event (in the same database, ideally with the side effect); after a restart, `watch(resume_after=token)`. If the token has fallen off the oplog (the oplog is capped by size/time), you can't resume: size the oplog for your longest outage.
- Uses: refreshing a cache or a search index (Elasticsearch, Day 18), the **outbox pattern** (write the event in the same transaction as the data, a listener publishes it to Kafka, Day 16), audit trails. Needs a replica set.

## 12. Sharding (Section 9 of the output)
> **In one line:** a shard key splits a collection into ranges (chunks) spread over shards; queries with the shard key go to one shard, queries without it go to all; the shard key decides everything, so choose it from your queries.
>
> **Picture:** a post office sorting letters by PIN code into bags for different cities: a letter with a PIN goes straight to one bag; a letter with only a name must be looked for in every bag.

- **Hashed shard key** on `vesselId`: 10,000 sequential ids spread **5,008 / 4,992** over 2 shards. Equality on the key → `SINGLE_SHARD`; a **range** on a hashed key → `SHARD_MERGE` (both shards): hashing destroys order.
- **Ranged shard key** on `created`: all 10,000 sequential documents first landed on **one shard** (one chunk), the classic **monotonic shard key** problem (every new insert goes to the last chunk: a hot shard). After I split at 5,000 and moved the upper chunk: 5,000 / 5,000. A range inside one chunk → 1 shard; a range across the split → 2.
- A query **without** the shard key (`{created: 7}` on the hashed collection) → scatter-gather to all shards: fine at 2 shards, painful at 50.
- **Choosing a shard key:** high **cardinality** (many distinct values), low **frequency** (no value too common), **not monotonic** (or hashed), and present in most queries. A good compound key for a DMS: `{customerId: 1, docId: 1}` (queries are per customer; one huge customer can still be a hot spot) or hashed `docId` when most reads are by id.
- Since 4.2 a document's shard-key value can be changed (the lab's update succeeded as a retryable write); since 5.0 you can **reshard** (`reshardCollection`, from memory) and since 4.4 refine a key by adding a suffix field. Still, treat the key as hard to change.
- **Unique indexes** on a sharded collection must start with the shard key (the lab's attempt failed with `CannotCreateIndex`): the server can't check uniqueness across shards cheaply.
- Chunk/range size default 128 MB (from memory, since 6.0); the **balancer** moves ranges when shards differ by too much. `jumbo` chunks: a range that can't split because all its documents have the same key value (low cardinality).
- **Shard only when you must** (data or write load beyond one replica set; many teams run terabytes on one well-indexed replica set). Sharding adds the router, config servers and the shard-key constraints forever.

## 13. The lab: MiniMongo, a tiny query matcher in Java (JDK only)
> **In one line:** to really understand the query rules, implement them: parse JSON, compare BSON types, walk paths through arrays, apply operators element by element, compute array sort keys.
>
> **Picture:** taking a clock apart to see the gears.

What the code teaches, mapped to Section 5:
- `resolve(...)` walks `items.qty`: in a document take the field; in an array, a numeric part is an index, and every **sub-document** element is walked with the same part; scalars and empty arrays give **no value** (the rule the cross-check taught me).
- `fieldMatches(...)` applies **each operator separately** over all resolved values (`{$gt: 3, $lt: 6}` can use different elements), while `elemOk(...)` requires all conditions on **one** element (`$elemMatch`).
- `opMatches("$eq")` matches an array if the whole array equals or any element equals; `null` matches missing.
- `cmpOp(...)` does **type bracketing**; `compare(...)` is the BSON order; numbers compare as doubles (good enough for this data; the server compares int64 and decimal exactly).
- `sortKey(...)`: ascending uses the smallest element, descending the largest; empty array sorts before null.

**Java built-ins used, inside and their cost:**
- `LinkedHashMap` keeps insertion order with a doubly linked list through the hash entries (put/get O(1) average, iteration O(n) in insertion order); that is why the parsed document keeps its field order like BSON. Simple equivalent: a `HashMap` plus an `ArrayList` of keys.
- `ArrayList.sort(cmp)` is **TimSort**: stable, O(n log n) worst, O(n) on already sorted runs, O(n) extra memory. Stability keeps equal sort keys in their input order; I still break ties by `_id` explicitly, because the **server** gives no order guarantee between equal sort keys (always add a unique tie-breaker such as `_id` when you paginate).
- `String.split("\\.")`: a regex split for a one-char pattern takes a fast path (no `Pattern` compiled for single non-regex characters; `"\\."` is an escaped char so it qualifies), O(length).
- `Double.compare(a, b)`: handles `-0.0 < 0.0` and NaN; O(1).

```java
import java.util.*;
// MiniMongo: a tiny MongoDB query matcher and sorter on the JDK only (no driver), to see what the server does inside.
// stdin: line 1 = a JSON array of documents; then one JSON object per line: {"filter": {...}, "sort": ["field", 1 or -1]}.
// stdout: for each query line, the matching _ids in sort order (ties broken by _id), comma-separated, or "-" if none.
// Supported: implicit equality, $eq $ne $gt $gte $lt $lte $in $nin $exists $elemMatch $and $or, dotted paths, arrays.
public class MiniMongo {
    static final Object MISSING = new Object();                    // "no such field" is not the same as null

    // ---- a minimal JSON parser: objects keep key order (LinkedHashMap), numbers become Long or Double ----
    static String src; static int pos;
    static Object parse(String s) { src = s; pos = 0; return value(); }
    static Object value() {
        skip(); char c = src.charAt(pos);
        if (c == '{') { Map<String, Object> m = new LinkedHashMap<>(); pos++; skip();
            if (src.charAt(pos) == '}') { pos++; return m; }
            while (true) { skip(); String k = (String) value(); skip(); pos++; m.put(k, value()); skip(); if (src.charAt(pos++) == '}') return m; } }
        if (c == '[') { List<Object> l = new ArrayList<>(); pos++; skip();
            if (src.charAt(pos) == ']') { pos++; return l; }
            while (true) { l.add(value()); skip(); if (src.charAt(pos++) == ']') return l; } }
        if (c == '"') { int e = src.indexOf('"', pos + 1); String s = src.substring(pos + 1, e); pos = e + 1; return s; }   // test data has no escapes
        if (src.startsWith("true", pos)) { pos += 4; return true; }
        if (src.startsWith("false", pos)) { pos += 5; return false; }
        if (src.startsWith("null", pos)) { pos += 4; return null; }
        int st = pos; while (pos < src.length() && "+-.eE0123456789".indexOf(src.charAt(pos)) >= 0) pos++;
        String n = src.substring(st, pos); return n.contains(".") || n.contains("e") ? (Object) Double.parseDouble(n) : (Object) Long.parseLong(n);
    }
    static void skip() { while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++; }

    // ---- BSON comparison order (the subset used here): null/missing < numbers < strings < objects < arrays < booleans ----
    static int typeRank(Object v) {
        if (v == null || v == MISSING) return 1; if (v instanceof Number) return 2; if (v instanceof String) return 3;
        if (v instanceof Map) return 4; if (v instanceof List) return 5; return 6;              // Boolean
    }
    @SuppressWarnings("unchecked")
    static int compare(Object a, Object b) {
        int ra = typeRank(a), rb = typeRank(b); if (ra != rb) return Integer.compare(ra, rb);
        switch (ra) {
            case 1: return 0;
            case 2: return Double.compare(((Number) a).doubleValue(), ((Number) b).doubleValue());   // 1 == 1.0
            case 3: return ((String) a).compareTo((String) b);                                       // binary order, no collation
            case 6: return Boolean.compare((Boolean) a, (Boolean) b);                                 // false < true
            case 5: { List<Object> x = (List<Object>) a, y = (List<Object>) b;                        // element by element
                for (int i = 0; i < Math.min(x.size(), y.size()); i++) { int c = compare(x.get(i), y.get(i)); if (c != 0) return c; }
                return Integer.compare(x.size(), y.size()); }
            default: { Iterator<Map.Entry<String, Object>> x = ((Map<String, Object>) a).entrySet().iterator(), y = ((Map<String, Object>) b).entrySet().iterator();
                while (x.hasNext() && y.hasNext()) { var p = x.next(); var q = y.next();               // field by field, in stored order
                    int c = Integer.compare(typeRank(p.getValue()), typeRank(q.getValue())); if (c != 0) return c;
                    c = p.getKey().compareTo(q.getKey()); if (c != 0) return c; c = compare(p.getValue(), q.getValue()); if (c != 0) return c; }
                return Boolean.compare(x.hasNext(), y.hasNext()); }
        }
    }

    // ---- path resolution: "items.qty" walks into every element of an array of documents; "tags.0" is an array index ----
    @SuppressWarnings("unchecked")
    static void resolve(Object cur, String[] parts, int i, List<Object> out) {
        if (i == parts.length) { out.add(cur); return; }
        if (cur instanceof Map) { Map<String, Object> m = (Map<String, Object>) cur;
            resolve(m.containsKey(parts[i]) ? m.get(parts[i]) : MISSING, parts, i + 1, out); return; }   // a missing middle stays MISSING to the end
        if (cur instanceof List) { List<Object> l = (List<Object>) cur; boolean idx = parts[i].chars().allMatch(Character::isDigit);
            if (idx) { int k = Integer.parseInt(parts[i]); if (k < l.size()) resolve(l.get(k), parts, i + 1, out); }
            for (Object e : l) if (e instanceof Map) resolve(e, parts, i, out);    // same part, inside each sub-document; scalar elements and [] give NO value
            return; }
        out.add(MISSING);                                                                                  // walking into a scalar
    }
    static List<Object> values(Map<String, Object> doc, String path) { List<Object> o = new ArrayList<>(); resolve(doc, path.split("\\."), 0, o); return o; }

    // ---- one operator against one resolved value; arrays match if the whole array or any element matches ----
    @SuppressWarnings("unchecked")
    static boolean opMatches(String op, Object arg, Object v) {
        switch (op) {
            case "$eq": if (arg == null && v == MISSING) return true;
                if (v instanceof List) { if (arg instanceof List && compare(v, arg) == 0) return true;
                    for (Object e : (List<Object>) v) if (typeRank(e) == typeRank(arg) && compare(e, arg) == 0) return true; return false; }
                return typeRank(v) == typeRank(arg) && v != MISSING && compare(v, arg) == 0;
            case "$gt": case "$gte": case "$lt": case "$lte":
                if (v instanceof List) { for (Object e : (List<Object>) v) if (cmpOp(op, arg, e)) return true; return false; }
                return cmpOp(op, arg, v);
            case "$in": for (Object a : (List<Object>) arg) if (opMatches("$eq", a, v)) return true; return false;
            case "$elemMatch": if (!(v instanceof List)) return false;
                for (Object e : (List<Object>) v) if (elemOk((Map<String, Object>) arg, e)) return true; return false;
            default: throw new IllegalArgumentException(op);
        }
    }
    static boolean cmpOp(String op, Object arg, Object v) {          // type bracketing: {$gt: 5} never matches a string
        if (v == MISSING || typeRank(v) != typeRank(arg)) return false; int c = compare(v, arg);
        return op.equals("$gt") ? c > 0 : op.equals("$gte") ? c >= 0 : op.equals("$lt") ? c < 0 : c <= 0;
    }
    @SuppressWarnings("unchecked")
    static boolean elemOk(Map<String, Object> q, Object e) {          // $elemMatch: ALL conditions on the SAME element
        if (q.keySet().iterator().next().startsWith("$")) {           // {$gt: 2, $lt: 5}: operators on the element itself
            for (var c : q.entrySet()) if (!cmpOp(c.getKey(), c.getValue(), e) && !(c.getKey().equals("$eq") && opMatches("$eq", c.getValue(), e))) return false;
            return true; }
        return e instanceof Map && matches((Map<String, Object>) e, q); // {qty: {$gt: 2}, sku: "b"}: a query on a sub-document
    }
    @SuppressWarnings("unchecked")
    static boolean fieldMatches(Map<String, Object> doc, String path, Object cond) {
        List<Object> vs = values(doc, path);
        if (cond instanceof Map && !((Map<String, Object>) cond).isEmpty() && ((Map<String, Object>) cond).keySet().iterator().next().startsWith("$")) {
            for (var c : ((Map<String, Object>) cond).entrySet()) {   // each operator separately: {$gt: 2, $lt: 5} may use different elements
                String op = c.getKey(); Object a = c.getValue(); boolean ok;
                if (op.equals("$ne")) ok = vs.stream().noneMatch(v -> opMatches("$eq", a, v));
                else if (op.equals("$nin")) ok = vs.stream().noneMatch(v -> opMatches("$in", a, v));
                else if (op.equals("$exists")) ok = vs.stream().anyMatch(v -> v != MISSING) == (Boolean) a;
                else ok = vs.stream().anyMatch(v -> opMatches(op, a, v));
                if (!ok) return false; }
            return true; }
        return vs.stream().anyMatch(v -> opMatches("$eq", cond, v)); // {field: value} is {field: {$eq: value}}
    }
    @SuppressWarnings("unchecked")
    static boolean matches(Map<String, Object> doc, Map<String, Object> filter) {
        for (var f : filter.entrySet()) {
            if (f.getKey().equals("$and")) { for (Object q : (List<Object>) f.getValue()) if (!matches(doc, (Map<String, Object>) q)) return false; }
            else if (f.getKey().equals("$or")) { boolean any = false; for (Object q : (List<Object>) f.getValue()) any |= matches(doc, (Map<String, Object>) q); if (!any) return false; }
            else if (!fieldMatches(doc, f.getKey(), f.getValue())) return false; }
        return true;
    }

    // ---- sort key: ascending uses the SMALLEST element of an array, descending the LARGEST; missing sorts as null ----
    @SuppressWarnings("unchecked")
    static Object sortKey(Map<String, Object> doc, String path, int dir) {
        List<Object> flat = new ArrayList<>();
        for (Object v : values(doc, path)) {
            if (v instanceof List && !((List<Object>) v).isEmpty()) flat.addAll((List<Object>) v);
            else if (v instanceof List) flat.add(EMPTY); else flat.add(v == MISSING ? null : v); }
        if (flat.isEmpty()) flat.add(null);                           // the path found nothing (it went through an empty array): like missing
        Object best = flat.get(0);
        for (Object v : flat) { int c = sortCmp(v, best); if (dir > 0 ? c < 0 : c > 0) best = v; }
        return best;
    }
    static final Object EMPTY = new Object();                         // an empty array sorts before null
    static int sortCmp(Object a, Object b) { if (a == EMPTY || b == EMPTY) return a == b ? 0 : a == EMPTY ? -1 : 1; return compare(a, b); }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
        List<Object> docs = (List<Object>) parse(in.readLine()); StringBuilder out = new StringBuilder(); String line;
        while ((line = in.readLine()) != null) {
            Map<String, Object> q = (Map<String, Object>) parse(line); Map<String, Object> filter = (Map<String, Object>) q.get("filter");
            List<Object> sort = (List<Object>) q.get("sort"); String sf = (String) sort.get(0); int dir = ((Long) sort.get(1)).intValue();
            List<Map<String, Object>> hit = new ArrayList<>();
            for (Object d : docs) if (matches((Map<String, Object>) d, filter)) hit.add((Map<String, Object>) d);
            hit.sort((x, y) -> { int c = sortCmp(sortKey(x, sf, dir), sortKey(y, sf, dir)) * dir;
                return c != 0 ? c : Long.compare((Long) x.get("_id"), (Long) y.get("_id")); });
            StringJoiner j = new StringJoiner(","); for (var d : hit) j.add(String.valueOf(d.get("_id")));
            out.append(hit.isEmpty() ? "-" : j.toString()).append('\n'); }
        System.out.print(out);
    }
}
```

## 14. The real-server lab (pymongo)

```python
# Dev Essentials Day 15 lab: a REAL MongoDB 8.0.4 (3-member replica set rs0 + a 2-shard cluster behind mongos), driven with pymongo.
# Everything printed is deterministic (fixed data, no timings, no ObjectId values), so 6 runs give the same md5.
import random, time, bson, threading
from bson import ObjectId, Int64, Decimal128
from pymongo import MongoClient, ASCENDING, DESCENDING, ReturnDocument, WriteConcern, ReadPreference
from pymongo.errors import DuplicateKeyError, OperationFailure, DocumentTooLarge, WriteError, WTimeoutError
from pymongo.read_concern import ReadConcern
RS = 'mongodb://127.0.0.1:27117,127.0.0.1:27118,127.0.0.1:27119/?replicaSet=rs0'
cli = MongoClient(RS); db = cli.d15; cli.drop_database('d15')
def h(t): print(f'\n== {t} ==')
def stages(p, out=None):                       # every "stage" name in a plan tree, top-down
    out = [] if out is None else out
    if isinstance(p, dict):
        if 'stage' in p: out.append(p['stage'])
        for k, v in p.items():
            if k not in ('rejectedPlans',): stages(v, out)
    elif isinstance(p, list): [stages(x, out) for x in p]
    return out
def ex(coll, flt, sort=None, proj=None, hint=None):
    cur = coll.find(flt, proj)
    if sort: cur = cur.sort(sort)
    if hint: cur = cur.hint(hint)
    e = cur.explain(); s = e['executionStats']; wp = e['queryPlanner']['winningPlan']
    return f"plan {' <- '.join(dict.fromkeys(stages(wp.get('queryPlan', wp))))} | returned {s['nReturned']}, keys examined {s['totalKeysExamined']}, docs examined {s['totalDocsExamined']}"

h('1. Documents and BSON')
d = {'_id': 1, 'vessel': 'MSC ANNA', 'imo': 9876543, 'docs': ['BL', 'Manifest'], 'eta': None, 'port': {'code': 'INMAA', 'berth': 7}}
raw = bson.encode(d)
print('document', d); print('BSON bytes', len(raw), '| first 4 bytes (little-endian total length):', raw[:4].hex(), '=', int.from_bytes(raw[:4], 'little'))
oid = ObjectId(); print('ObjectId is', len(oid.binary), 'bytes:', '4 timestamp + 5 random + 3 counter; its time is within 60 s of now:', abs(oid.generation_time.timestamp() - time.time()) < 60)
a, b = ObjectId(), ObjectId(); print('two ObjectIds made one after another sort in creation order:', a < b)
r = db.ships.insert_one({'vessel': 'MSC ANNA'}); print('insert without _id -> the driver adds an ObjectId:', type(r.inserted_id).__name__)
db.ships.insert_one({'z': 1, 'a': 2, 'm': 3, '_id': 'k'}); print('field order is kept (except _id goes first):', list(db.ships.find_one({'_id': 'k'}).keys()))
try: db.ships.insert_one({'_id': 'big', 'blob': 'x' * (17 * 1024 * 1024)})
except DocumentTooLarge as e: print('a 17 MB document:', type(e).__name__, '(the 16 MB BSON limit is checked by the driver before sending)')
db.nums.insert_many([{'_id': 1, 'v': 1}, {'_id': 2, 'v': 1.0}, {'_id': 3, 'v': Int64(1)}, {'_id': 4, 'v': Decimal128('1')}, {'_id': 5, 'v': '1'}])
print('find {v: 1} across int32/double/int64/decimal/string:', [x['_id'] for x in db.nums.find({'v': 1})], '(numbers compare by value; the string "1" does not match)')
print('$type of each:', [(x['_id'], x['t']) for x in db.nums.aggregate([{'$project': {'t': {'$type': '$v'}}}, {'$sort': {'_id': 1}}])])

h('2. Query traps (the server, not a model)')
c = db.q; c.insert_many([
    {'_id': 1, 'scores': [1, 9], 'items': [{'sku': 'A', 'qty': 1}, {'sku': 'B', 'qty': 9}], 'eta': None},
    {'_id': 2, 'scores': [5], 'items': [{'sku': 'A', 'qty': 9}], 'tags': []},
    {'_id': 3, 'scores': 5, 'items': [], 'eta': '2026-12-10'},
    {'_id': 4, 'tags': ['urgent', 'reefer'], 'name': 'anna'},
    {'_id': 5, 'name': 'Anna', 'eta': None}])
q = lambda f, **k: [x['_id'] for x in c.find(f, **k).sort('_id')]
print('{scores: {$gt: 3, $lt: 6}}                ->', q({'scores': {'$gt': 3, '$lt': 6}}), '(doc 1: 9 > 3 and 1 < 6, DIFFERENT elements)')
print('{scores: {$elemMatch: {$gt: 3, $lt: 6}}}  ->', q({'scores': {'$elemMatch': {'$gt': 3, '$lt': 6}}}), '(one element must pass both; the scalar 5 in doc 3 is not an array)')
print("{'items.sku': 'A', 'items.qty': 9}        ->", q({'items.sku': 'A', 'items.qty': 9}), '(doc 1: A from one item, 9 from another)')
print("{items: {$elemMatch: {sku: 'A', qty: 9}}} ->", q({'items': {'$elemMatch': {'sku': 'A', 'qty': 9}}}))
print('{eta: null}                 ->', q({'eta': None}), '(null AND missing)')
print('{eta: {$exists: false}}     ->', q({'eta': {'$exists': False}}))
print('{eta: {$type: "null"}}      ->', q({'eta': {'$type': 'null'}}), '(only a stored null)')
print('{eta: {$ne: null}}          ->', q({'eta': {'$ne': None}}))
print("{tags: 'urgent'}            ->", q({'tags': 'urgent'}), '(an array matches if ANY element equals)')
print("{tags: ['reefer', 'urgent']} ->", q({'tags': ['reefer', 'urgent']}), '(whole-array equality: order matters)', '| $all ->', q({'tags': {'$all': ['reefer', 'urgent']}}))
print('{tags: {$size: 0}}          ->', q({'tags': {'$size': 0}}), '| {tags: []} ->', q({'tags': []}))
print("{'items.0.qty': 9}          ->", q({'items.0.qty': 9}), '(array index in a path)')
print("{name: 'anna'}              ->", q({'name': 'anna'}), '| with collation strength 2 ->', q({'name': 'anna'}, collation={'locale': 'en', 'strength': 2}))
print("{name: {$regex: '^an', $options: 'i'}} ->", q({'name': {'$regex': '^an', '$options': 'i'}}))
print('{scores: {$gt: "a"}}        ->', q({'scores': {'$gt': 'a'}}), '(type bracketing: a string bound never matches numbers)')
print('sort by scores ascending    ->', [x['_id'] for x in c.find().sort([('scores', 1), ('_id', 1)])], '(missing first; an array sorts by its smallest element)')
print('sort by scores descending   ->', [x['_id'] for x in c.find().sort([('scores', -1), ('_id', 1)])], '(an array sorts by its largest element)')
print('projection {items.sku: 1}   ->', c.find_one({'_id': 1}, {'items.sku': 1}))
print('projection {scores: {$slice: 1}} ->', c.find_one({'_id': 1}, {'scores': {'$slice': 1}, 'items': 0}))

h('3. Updates')
u = db.u; u.insert_one({'_id': 'V1', 'name': 'MSC ANNA', 'calls': 0, 'ports': ['INMAA'], 'docs': [{'t': 'BL', 'ok': False}, {'t': 'IGM', 'ok': False}]})
r = u.update_one({'_id': 'V1'}, {'$set': {'name': 'MSC ANNA'}}); print('$set to the same value: matched', r.matched_count, 'modified', r.modified_count)
r = u.update_one({'_id': 'V1'}, {'$inc': {'calls': 1}, '$push': {'ports': {'$each': ['SGSIN', 'AEJEA'], '$slice': -2}}, '$addToSet': {'tags': 'reefer'}})
print('$inc + $push $each $slice -2 + $addToSet:', u.find_one({'_id': 'V1'}, {'_id': 0, 'calls': 1, 'ports': 1, 'tags': 1}))
u.update_one({'_id': 'V1', 'docs.t': 'IGM'}, {'$set': {'docs.$.ok': True}}); print("positional $ (the first matched element):", u.find_one({'_id': 'V1'})['docs'])
u.update_one({'_id': 'V1'}, {'$set': {'docs.$[d].ok': 'checked'}}, array_filters=[{'d.ok': False}]); print('$[d] with arrayFilters d.ok = false:', u.find_one({'_id': 'V1'})['docs'])
u.replace_one({'_id': 'V1'}, {'name': 'only this'}); print('replace_one keeps only _id + the new fields:', u.find_one({'_id': 'V1'}))
try: u.update_one({'_id': 'V1'}, {'name': 'x'})
except ValueError as e: print('update_one without $ operators:', type(e).__name__, '-', str(e)[:40])
r = u.update_one({'_id': 'V2'}, {'$set': {'name': 'NEW'}, '$setOnInsert': {'created': 'now'}}, upsert=True); print('upsert of a missing _id: matched', r.matched_count, '| upserted id', r.upserted_id)
seq = db.counters
nxt = lambda: seq.find_one_and_update({'_id': 'docno'}, {'$inc': {'v': 1}}, upsert=True, return_document=ReturnDocument.AFTER)['v']
print('a sequence with findOneAndUpdate($inc, upsert, AFTER):', [nxt() for _ in range(3)])
hits = []; seq.insert_one({'_id': 'stock', 'v': 1})
def buy():
    r = seq.update_one({'_id': 'stock', 'v': {'$gte': 1}}, {'$inc': {'v': -1}}); hits.append(r.modified_count)
ts = [threading.Thread(target=buy) for _ in range(8)]; [t.start() for t in ts]; [t.join() for t in ts]
print('8 threads buy the last 1 item with a conditional update:', sum(hits), 'succeeded, stock', seq.find_one({'_id': 'stock'})['v'], '(the update of one document is atomic)')

h('4. Indexes and explain() on 20,000 documents')
R = random.Random(15); docs = db.docs
docs.insert_many([{'_id': i, 'status': R.choice(['NEW', 'OK', 'OK', 'OK', 'REJ']), 'vessel': f'V{R.randint(1, 200):03d}',
                   'amount': R.randint(1, 10_000), 'created': R.randint(0, 99_999), 'tags': R.sample(['bl', 'igm', 'reefer', 'haz', 'dg'], 2),
                   'cust': R.choice(['Maersk', 'msc', 'MSC', 'Cma'])} for i in range(20_000)])
F = {'vessel': 'V042', 'created': {'$gte': 50_000}}
print('no index        :', ex(docs, F))
docs.create_index([('vessel', 1)]); print('{vessel: 1}     :', ex(docs, F))
docs.create_index([('vessel', 1), ('created', 1)]); print('{vessel, created}:', ex(docs, F))
print('indexes now     :', sorted(docs.index_information()))
E = {'status': 'NEW', 'amount': {'$gt': 9_000}}; S = [('created', -1)]
docs.create_index([('status', 1), ('amount', 1), ('created', 1)], name='E_R_S')
print('E-R-S index, sort created:', ex(docs, E, S, hint='E_R_S'))
docs.create_index([('status', 1), ('created', 1), ('amount', 1)], name='E_S_R')
print('E-S-R index, sort created:', ex(docs, E, S, hint='E_S_R'))
print('planner choice  :', ex(docs, E, S))
print('covered query   :', ex(docs, {'vessel': 'V042'}, proj={'_id': 0, 'vessel': 1, 'created': 1}, hint=[('vessel', 1), ('created', 1)]))
print('not covered (_id is returned by default):', ex(docs, {'vessel': 'V042'}, proj={'vessel': 1, 'created': 1}, hint=[('vessel', 1), ('created', 1)]))
docs.create_index('tags'); print('multikey index on tags: isMultiKey', docs.find({'tags': 'haz'}).explain()['queryPlanner']['winningPlan'].get('queryPlan', docs.find({'tags': 'haz'}).explain()['queryPlanner']['winningPlan'])['inputStage'].get('isMultiKey'))
print('prefix regex /^V04/ :', ex(docs, {'vessel': {'$regex': '^V04'}}, hint=[('vessel', 1)]))
print('inner regex /42/    :', ex(docs, {'vessel': {'$regex': '42'}}, hint=[('vessel', 1)]))
print('$ne on an index     :', ex(docs, {'status': {'$ne': 'OK'}}, hint='E_R_S'))
docs.create_index('cust', collation={'locale': 'en', 'strength': 2}, name='cust_ci')
print("cust 'msc' without collation:", docs.count_documents({'cust': 'msc'}), '| with strength 2:', docs.count_documents({'cust': 'msc'}, collation={'locale': 'en', 'strength': 2}))
print('  plan without collation:', ex(docs, {'cust': 'msc'}).split(' |')[0], '(the index has a collation; the query has none, so it can\'t use it)')
docs.create_index('amount', partialFilterExpression={'status': 'REJ'}, name='rej_amount')
print('partial index, query has status REJ:', ex(docs, {'status': 'REJ', 'amount': {'$gt': 9_900}}, hint='rej_amount'))
print('partial index, query without status (planner):', ex(docs, {'amount': {'$gt': 9_900}}).split(' |')[0], '(the partial index can\'t answer it, so it is not a candidate)')
try: docs.create_index('vessel', unique=True, name='vessel_unique')
except OperationFailure as e: print('unique index on duplicate data: error code', e.code, e.details.get('codeName'))
db.uq.create_index('docNo', unique=True); db.uq.insert_one({'docNo': 'BL-1'})
try: db.uq.insert_one({'docNo': 'BL-1'})
except DuplicateKeyError as e: print('duplicate insert:', type(e).__name__, 'code', e.code)
db.uq.insert_one({'x': 1})
try: db.uq.insert_one({'x': 2})
except DuplicateKeyError as e: print('a 2nd document WITHOUT docNo also collides (missing is indexed as null): code', e.code)
db.uq2.create_index('docNo', unique=True, partialFilterExpression={'docNo': {'$exists': True}}); db.uq2.insert_many([{'x': 1}, {'x': 2}]); print('with a partial unique index, documents without docNo:', db.uq2.count_documents({}))
db.sess.create_index('at', expireAfterSeconds=3600); print('TTL index options:', {k: v for k, v in db.sess.index_information()['at_1'].items() if k != 'v'})
print('sort of all 20,000 by an unindexed field (amount):', ex(docs, {}, [('amount', 1)]).split(' |')[0], '(an in-memory sort; it must fit in 100 MB or spill to disk)')

h('5. The aggregation pipeline')
agg = lambda p: list(docs.aggregate(p))
print('$match + $group + $sort:', agg([{'$match': {'status': {'$ne': 'OK'}}}, {'$group': {'_id': '$status', 'n': {'$sum': 1}, 'total': {'$sum': '$amount'}, 'max': {'$max': '$amount'}}}, {'$sort': {'_id': 1}}]))
print('$unwind tags + count, top 3:', agg([{'$unwind': '$tags'}, {'$group': {'_id': '$tags', 'n': {'$sum': 1}}}, {'$sort': {'n': -1, '_id': 1}}, {'$limit': 3}]))
db.vessels.insert_many([{'_id': f'V{i:03d}', 'flag': ['IN', 'SG', 'PA'][i % 3]} for i in range(1, 201)])
print('$lookup vessel flag, sum per flag:', agg([{'$match': {'status': 'REJ'}}, {'$lookup': {'from': 'vessels', 'localField': 'vessel', 'foreignField': '_id', 'as': 'v'}},
       {'$unwind': '$v'}, {'$group': {'_id': '$v.flag', 'n': {'$sum': 1}}}, {'$sort': {'_id': 1}}]))
print('$facet:', agg([{'$match': {'vessel': 'V042'}}, {'$facet': {'count': [{'$count': 'n'}], 'byStatus': [{'$sortByCount': '$status'}], 'top': [{'$sort': {'amount': -1}}, {'$limit': 2}, {'$project': {'_id': 1, 'amount': 1}}]}}]))
print('$bucket amount:', agg([{'$bucket': {'groupBy': '$amount', 'boundaries': [1, 1001, 5001, 10_001], 'output': {'n': {'$sum': 1}}}}]))
print('$setWindowFields running total (V042, first 4 by created):', [(x['_id'], x['amount'], x['run']) for x in agg([{'$match': {'vessel': 'V042'}}, {'$sort': {'created': 1}}, {'$limit': 4},
       {'$setWindowFields': {'sortBy': {'created': 1}, 'output': {'run': {'$sum': '$amount', 'window': {'documents': ['unbounded', 'current']}}}}}])])
e = db.command('explain', {'aggregate': 'docs', 'pipeline': [{'$sort': {'created': 1}}, {'$match': {'vessel': 'V042'}}, {'$limit': 3}], 'cursor': {}}, verbosity='queryPlanner')
print('pipeline $sort,$match,$limit -> optimiser runs it as:', ' <- '.join(dict.fromkeys(stages(e))))

h('6. Multi-document transactions (replica set)')
acc = db.acc; acc.insert_many([{'_id': 'A', 'bal': 100}, {'_id': 'B', 'bal': 0}])
def transfer(s, amt):
    a = acc.find_one_and_update({'_id': 'A', 'bal': {'$gte': amt}}, {'$inc': {'bal': -amt}}, session=s)
    if a is None: raise ValueError('insufficient funds')
    acc.update_one({'_id': 'B'}, {'$inc': {'bal': amt}}, session=s)
with cli.start_session() as s: s.with_transaction(lambda s: transfer(s, 30))
print('commit 30:', list(acc.find().sort('_id')))
try:
    with cli.start_session() as s: s.with_transaction(lambda s: transfer(s, 500))
except ValueError as e: print('transfer 500 ->', e, '-> aborted:', list(acc.find().sort('_id')))
with cli.start_session() as s:
    s.start_transaction(); acc.update_one({'_id': 'A'}, {'$inc': {'bal': -1}}, session=s)
    print('inside the txn A =', acc.find_one({'_id': 'A'}, session=s)['bal'], '| outside A =', acc.find_one({'_id': 'A'})['bal'], '(not visible until commit)')
    s2 = cli.start_session(); s2.start_transaction()
    try: acc.update_one({'_id': 'A'}, {'$inc': {'bal': -5}}, session=s2)
    except OperationFailure as e: print('2nd txn writes the same doc:', e.details.get('codeName'), '| labels', sorted(e.details.get('errorLabels', [])))
    s2.abort_transaction(); s2.end_session(); s.commit_transaction()
print('after commit:', list(acc.find().sort('_id')))
with cli.start_session() as s:
    s.start_transaction(); acc.update_one({'_id': 'B'}, {'$inc': {'bal': 1}}, session=s)
    acc.update_one({'_id': 'A'}, {'$inc': {'bal': -1}})                 # a plain write, outside the txn, to a document the txn did not touch
    s.abort_transaction()
print('txn changed B, a plain write changed A, then the txn aborted:', list(acc.find().sort('_id')), '(A -1 kept, B +1 undone)')
try:
    with cli.start_session() as s:
        s.start_transaction(); db.brand_new.insert_one({'x': 1}, session=s); s.commit_transaction()
    print('creating a collection inside a transaction (allowed since 4.4):', db.brand_new.count_documents({}))
except OperationFailure as e: print('create in txn error', e.code)

h('7. Replica set: write concern, read preference, failover, oplog')
st = cli.admin.command('replSetGetStatus'); print('members:', len(st['members']), '| states:', sorted(m['stateStr'] for m in st['members']))
w = db.get_collection('wc', write_concern=WriteConcern(w='majority', wtimeout=5000)); w.insert_one({'_id': 1}); print('w: majority insert acknowledged')
w3 = db.get_collection('wc', write_concern=WriteConcern(w=3, wtimeout=5000)); w3.insert_one({'_id': 2}); print('w: 3 insert acknowledged')
try: db.get_collection('wc', write_concern=WriteConcern(w=4, wtimeout=2000)).insert_one({'_id': 3})
except OperationFailure as e: print('w: 4 on 3 members:', e.details.get('codeName') if e.details else type(e).__name__, '- but the write happened on the primary:', db.wc.find_one({'_id': 3}) is not None)
sec = db.get_collection('wc', read_preference=ReadPreference.SECONDARY)
for _ in range(50):
    if sec.count_documents({}) == 3: break
    time.sleep(0.1)
print('read from a secondary sees 3 docs (after replication):', sec.count_documents({}) == 3)
op = cli.local['oplog.rs']; db.u.update_one({'_id': 'V2'}, {'$set': {'name': 'NEWER'}})
e = op.find({'ns': 'd15.u', 'op': 'u'}).sort('$natural', -1).limit(1)[0]
print('oplog entry of that update:', {k: e[k] for k in ('op', 'ns', 'o2', 'o')}, '(a diff, not the command)')
e = op.find({'ns': 'd15.counters', 'op': 'u'}).sort('$natural', -1).limit(1)[0]; print('oplog of $inc:', e['o'], '(the RESULT value, so replaying it twice is safe: idempotent)')
prim = cli.admin.command('hello')['primary']; port = int(prim.split(':')[1])
MongoClient(f'mongodb://{prim}/?directConnection=true').admin.command('replSetStepDown', 60, force=True)
t0 = time.time()
while True:
    try:
        h2 = cli.admin.command('hello')
        if h2.get('primary') and h2['primary'] != prim: break
    except Exception: pass
    time.sleep(0.2)
print('stepped the primary down: a new primary was elected within 15 s:', time.time() - t0 < 15, '| it is a different member:', h2['primary'] != prim)
w.insert_one({'_id': 4}); print('the same client keeps writing after failover (retryable writes): docs =', w.count_documents({}))
MongoClient(f'mongodb://{prim}/?directConnection=true').admin.command('replSetFreeze', 0)

h('8. Change streams')
cs_coll = db.events; got = []
with cs_coll.watch(full_document='updateLookup') as stream:
    cs_coll.insert_one({'_id': 1, 'st': 'NEW'}); cs_coll.update_one({'_id': 1}, {'$set': {'st': 'OK'}}); cs_coll.delete_one({'_id': 1})
    while len(got) < 3:
        ch = stream.try_next()
        if ch: got.append((ch['operationType'], ch['documentKey'], ch.get('updateDescription', {}).get('updatedFields'), ch.get('fullDocument')))
    tok = stream.resume_token
for g in got: print('event', g)
print('a resume token is kept so a restarted listener continues from there:', isinstance(tok, dict) and '_data' in tok)

h('9. Sharding (mongos + 2 shards)')
mc = MongoClient('mongodb://127.0.0.1:27123'); mc.drop_database('d15s'); sdb = mc.d15s
mc.admin.command('enableSharding', 'd15s', primaryShard='sha')   # unsharded data and new ranged chunks start on sha
mc.admin.command('shardCollection', 'd15s.hashed', key={'vesselId': 'hashed'})
mc.admin.command('shardCollection', 'd15s.ranged', key={'created': 1})
sdb.hashed.insert_many([{'vesselId': i, 'created': i} for i in range(10_000)]); sdb.ranged.insert_many([{'vesselId': i, 'created': i} for i in range(10_000)])
for name in ('hashed', 'ranged'):
    counts = {s: MongoClient(f'mongodb://127.0.0.1:{p}/?directConnection=true').d15s[name].count_documents({}) for s, p in (('sha', 27121), ('shb', 27122))}
    print(f'{name}: documents per shard {counts}')
def sx(coll, f):
    e = coll.find(f).explain(); wp = e['queryPlanner']['winningPlan']
    return f"{wp['stage']}, shards asked: {len(wp.get('shards', []))}"
print('hashed, {vesselId: 7}        ->', sx(sdb.hashed, {'vesselId': 7}))
print('hashed, {vesselId: {$lt: 10}} ->', sx(sdb.hashed, {'vesselId': {'$lt': 10}}), '(a range on a hashed key goes everywhere)')
print('hashed, {created: 7}          ->', sx(sdb.hashed, {'created': 7}), '(no shard key: scatter-gather)')
print('ranged, {created: 7}          ->', sx(sdb.ranged, {'created': 7}))
mc.admin.command('split', 'd15s.ranged', middle={'created': 5000})
try: mc.admin.command('moveChunk', 'd15s.ranged', find={'created': 9999}, to='shb', _waitForDelete=True)
except OperationFailure as e: print('moveChunk', e.code)
counts = {s: MongoClient(f'mongodb://127.0.0.1:{p}/?directConnection=true').d15s.ranged.count_documents({}) for s, p in (('sha', 27121), ('shb', 27122))}
print('ranged after split at 5000 + moveChunk:', counts)
print('ranged, {created: {$gte: 6000, $lt: 6100}} ->', sx(sdb.ranged, {'created': {'$gte': 6000, '$lt': 6100}}))
print('ranged, {created: {$gte: 4990, $lt: 5010}} ->', sx(sdb.ranged, {'created': {'$gte': 4990, '$lt': 5010}}))
try: r = sdb.hashed.update_one({'created': 5}, {'$set': {'vesselId': 99_999}}); print('changing a shard key value (a retryable write, so allowed since 4.2): modified', r.modified_count, '| found by the new key:', sdb.hashed.count_documents({'vesselId': 99_999}))
except OperationFailure as e: print('changing the shard key value:', e.details.get('codeName'))
try: mc.admin.command('shardCollection', 'd15s.uniq2', key={'vesselId': 1}, unique=False); sdb.uniq2.create_index('docNo', unique=True)
except OperationFailure as e: print('a unique index not prefixed by the shard key on a sharded collection:', e.details.get('codeName'))
mc.drop_database('d15s'); cli.drop_database('d15'); print('\ncleaned up the lab databases')
```

The cluster script (`cluster.sh`):

```bash
#!/bin/bash
# start (or stop) the throwaway MongoDB 8.0.4 processes for D15, all on 127.0.0.1, data under /tmp/d15m
B=/tmp/d15m/mongodb-linux-x86_64-debian12-8.0.4/bin; D=/tmp/d15m; O="--bind_ip 127.0.0.1 --wiredTigerCacheSizeGB 0.25 --fork --quiet"
if [ "$1" = stop ]; then pkill -u box -f "$D/mongodb-linux"; while pgrep -u box -f "$D/mongodb-linux" >/dev/null; do sleep 1; done; exit 0; fi
for p in 27117 27118 27119; do mkdir -p $D/rs$p; $B/mongod $O --dbpath $D/rs$p --port $p --replSet rs0 --logpath $D/rs$p.log >/dev/null; done
mkdir -p $D/cfg $D/sha $D/shb
$B/mongod $O --configsvr --replSet cfg --dbpath $D/cfg --port 27120 --logpath $D/cfg.log >/dev/null
$B/mongod $O --shardsvr --replSet sha --dbpath $D/sha --port 27121 --logpath $D/sha.log >/dev/null
$B/mongod $O --shardsvr --replSet shb --dbpath $D/shb --port 27122 --logpath $D/shb.log >/dev/null
/tmp/d15venv/bin/python - <<'PY'
from pymongo import MongoClient; import time
def init(port, name, ports, cfg=False):
    c = MongoClient(f'mongodb://127.0.0.1:{port}/?directConnection=true')
    try: c.admin.command('replSetInitiate', {'_id': name, 'configsvr': cfg, 'members': [{'_id': i, 'host': f'127.0.0.1:{p}'} for i, p in enumerate(ports)]})
    except Exception as e: print(name, e)
init(27117, 'rs0', [27117, 27118, 27119]); init(27120, 'cfg', [27120], True); init(27121, 'sha', [27121]); init(27122, 'shb', [27122])
for port in (27117, 27120, 27121, 27122):
    c = MongoClient(f'mongodb://127.0.0.1:{port}/?directConnection=true')
    for _ in range(60):
        if c.admin.command('hello').get('isWritablePrimary'): break
        time.sleep(0.5)
print('replica sets ready')
PY
$B/mongos --bind_ip 127.0.0.1 --port 27123 --configdb cfg/127.0.0.1:27120 --fork --quiet --logpath $D/mongos.log >/dev/null
/tmp/d15venv/bin/python -c "
from pymongo import MongoClient; c=MongoClient('mongodb://127.0.0.1:27123')
for s in ('sha/127.0.0.1:27121','shb/127.0.0.1:27122'): c.admin.command('addShard', s)
print('shards', [s['_id'] for s in c.admin.command('listShards')['shards']])"
```

Real output (MongoDB 8.0.4, pymongo 4.20.2):

```text
== 1. Documents and BSON ==
document {'_id': 1, 'vessel': 'MSC ANNA', 'imo': 9876543, 'docs': ['BL', 'Manifest'], 'eta': None, 'port': {'code': 'INMAA', 'berth': 7}}
BSON bytes 124 | first 4 bytes (little-endian total length): 7c000000 = 124
ObjectId is 12 bytes: 4 timestamp + 5 random + 3 counter; its time is within 60 s of now: True
two ObjectIds made one after another sort in creation order: True
insert without _id -> the driver adds an ObjectId: ObjectId
field order is kept (except _id goes first): ['_id', 'z', 'a', 'm']
a 17 MB document: DocumentTooLarge (the 16 MB BSON limit is checked by the driver before sending)
find {v: 1} across int32/double/int64/decimal/string: [1, 2, 3, 4] (numbers compare by value; the string "1" does not match)
$type of each: [(1, 'int'), (2, 'double'), (3, 'long'), (4, 'decimal'), (5, 'string')]

== 2. Query traps (the server, not a model) ==
{scores: {$gt: 3, $lt: 6}}                -> [1, 2, 3] (doc 1: 9 > 3 and 1 < 6, DIFFERENT elements)
{scores: {$elemMatch: {$gt: 3, $lt: 6}}}  -> [2] (one element must pass both; the scalar 5 in doc 3 is not an array)
{'items.sku': 'A', 'items.qty': 9}        -> [1, 2] (doc 1: A from one item, 9 from another)
{items: {$elemMatch: {sku: 'A', qty: 9}}} -> [2]
{eta: null}                 -> [1, 2, 4, 5] (null AND missing)
{eta: {$exists: false}}     -> [2, 4]
{eta: {$type: "null"}}      -> [1, 5] (only a stored null)
{eta: {$ne: null}}          -> [3]
{tags: 'urgent'}            -> [4] (an array matches if ANY element equals)
{tags: ['reefer', 'urgent']} -> [] (whole-array equality: order matters) | $all -> [4]
{tags: {$size: 0}}          -> [2] | {tags: []} -> [2]
{'items.0.qty': 9}          -> [2] (array index in a path)
{name: 'anna'}              -> [4] | with collation strength 2 -> [4, 5]
{name: {$regex: '^an', $options: 'i'}} -> [4, 5]
{scores: {$gt: "a"}}        -> [] (type bracketing: a string bound never matches numbers)
sort by scores ascending    -> [4, 5, 1, 2, 3] (missing first; an array sorts by its smallest element)
sort by scores descending   -> [1, 2, 3, 4, 5] (an array sorts by its largest element)
projection {items.sku: 1}   -> {'_id': 1, 'items': [{'sku': 'A'}, {'sku': 'B'}]}
projection {scores: {$slice: 1}} -> {'_id': 1, 'scores': [1], 'eta': None}

== 3. Updates ==
$set to the same value: matched 1 modified 0
$inc + $push $each $slice -2 + $addToSet: {'calls': 1, 'ports': ['SGSIN', 'AEJEA'], 'tags': ['reefer']}
positional $ (the first matched element): [{'t': 'BL', 'ok': False}, {'t': 'IGM', 'ok': True}]
$[d] with arrayFilters d.ok = false: [{'t': 'BL', 'ok': 'checked'}, {'t': 'IGM', 'ok': True}]
replace_one keeps only _id + the new fields: {'_id': 'V1', 'name': 'only this'}
update_one without $ operators: ValueError - update only works with $ operators
upsert of a missing _id: matched 0 | upserted id V2
a sequence with findOneAndUpdate($inc, upsert, AFTER): [1, 2, 3]
8 threads buy the last 1 item with a conditional update: 1 succeeded, stock 0 (the update of one document is atomic)

== 4. Indexes and explain() on 20,000 documents ==
no index        : plan COLLSCAN | returned 49, keys examined 0, docs examined 20000
{vessel: 1}     : plan FETCH <- IXSCAN | returned 49, keys examined 114, docs examined 114
{vessel, created}: plan FETCH <- IXSCAN | returned 49, keys examined 49, docs examined 49
indexes now     : ['_id_', 'vessel_1', 'vessel_1_created_1']
E-R-S index, sort created: plan FETCH <- SORT <- IXSCAN | returned 389, keys examined 389, docs examined 389
E-S-R index, sort created: plan FETCH <- IXSCAN | returned 389, keys examined 3925, docs examined 389
planner choice  : plan FETCH <- SORT <- IXSCAN | returned 389, keys examined 389, docs examined 389
covered query   : plan PROJECTION_COVERED <- IXSCAN | returned 114, keys examined 114, docs examined 0
not covered (_id is returned by default): plan PROJECTION_SIMPLE <- FETCH <- IXSCAN | returned 114, keys examined 114, docs examined 114
multikey index on tags: isMultiKey True
prefix regex /^V04/ : plan FETCH <- IXSCAN | returned 1027, keys examined 1028, docs examined 1027
inner regex /42/    : plan FETCH <- IXSCAN | returned 204, keys examined 20000, docs examined 204
$ne on an index     : plan FETCH <- IXSCAN | returned 7995, keys examined 7996, docs examined 7995
cust 'msc' without collation: 5087 | with strength 2: 10028
  plan without collation: plan COLLSCAN (the index has a collation; the query has none, so it can't use it)
partial index, query has status REJ: plan FETCH <- IXSCAN | returned 48, keys examined 48, docs examined 48
partial index, query without status (planner): plan COLLSCAN (the partial index can't answer it, so it is not a candidate)
unique index on duplicate data: error code 11000 DuplicateKey
duplicate insert: DuplicateKeyError code 11000
a 2nd document WITHOUT docNo also collides (missing is indexed as null): code 11000
with a partial unique index, documents without docNo: 2
TTL index options: {'key': [('at', 1)], 'expireAfterSeconds': 3600}
sort of all 20,000 by an unindexed field (amount): plan SORT <- COLLSCAN (an in-memory sort; it must fit in 100 MB or spill to disk)

== 5. The aggregation pipeline ==
$match + $group + $sort: [{'_id': 'NEW', 'n': 4001, 'total': 20103796, 'max': 9994}, {'_id': 'REJ', 'n': 3994, 'total': 20304777, 'max': 9996}]
$unwind tags + count, top 3: [{'_id': 'dg', 'n': 8130}, {'_id': 'reefer', 'n': 8000}, {'_id': 'bl', 'n': 7984}]
$lookup vessel flag, sum per flag: [{'_id': 'IN', 'n': 1366}, {'_id': 'PA', 'n': 1345}, {'_id': 'SG', 'n': 1283}]
$facet: [{'count': [{'n': 114}], 'byStatus': [{'_id': 'OK', 'count': 72}, {'_id': 'NEW', 'count': 25}, {'_id': 'REJ', 'count': 17}], 'top': [{'_id': 3133, 'amount': 9847}, {'_id': 774, 'amount': 9819}]}]
$bucket amount: [{'_id': 1, 'n': 1968}, {'_id': 1001, 'n': 8035}, {'_id': 5001, 'n': 9997}]
$setWindowFields running total (V042, first 4 by created): [(3254, 8567, 8567), (18522, 2947, 11514), (19653, 6636, 18150), (2827, 3221, 21371)]
pipeline $sort,$match,$limit -> optimiser runs it as: LIMIT <- FETCH <- IXSCAN

== 6. Multi-document transactions (replica set) ==
commit 30: [{'_id': 'A', 'bal': 70}, {'_id': 'B', 'bal': 30}]
transfer 500 -> insufficient funds -> aborted: [{'_id': 'A', 'bal': 70}, {'_id': 'B', 'bal': 30}]
inside the txn A = 69 | outside A = 70 (not visible until commit)
2nd txn writes the same doc: WriteConflict | labels ['TransientTransactionError']
after commit: [{'_id': 'A', 'bal': 69}, {'_id': 'B', 'bal': 30}]
txn changed B, a plain write changed A, then the txn aborted: [{'_id': 'A', 'bal': 68}, {'_id': 'B', 'bal': 30}] (A -1 kept, B +1 undone)
creating a collection inside a transaction (allowed since 4.4): 1

== 7. Replica set: write concern, read preference, failover, oplog ==
members: 3 | states: ['PRIMARY', 'SECONDARY', 'SECONDARY']
w: majority insert acknowledged
w: 3 insert acknowledged
w: 4 on 3 members: UnsatisfiableWriteConcern - but the write happened on the primary: True
read from a secondary sees 3 docs (after replication): True
oplog entry of that update: {'op': 'u', 'ns': 'd15.u', 'o2': {'_id': 'V2'}, 'o': {'$v': 2, 'diff': {'u': {'name': 'NEWER'}}}} (a diff, not the command)
oplog of $inc: {'$v': 2, 'diff': {'u': {'v': 0}}} (the RESULT value, so replaying it twice is safe: idempotent)
stepped the primary down: a new primary was elected within 15 s: True | it is a different member: True
the same client keeps writing after failover (retryable writes): docs = 4

== 8. Change streams ==
event ('insert', {'_id': 1}, None, {'_id': 1, 'st': 'NEW'})
event ('update', {'_id': 1}, {'st': 'OK'}, None)
event ('delete', {'_id': 1}, None, None)
a resume token is kept so a restarted listener continues from there: True

== 9. Sharding (mongos + 2 shards) ==
hashed: documents per shard {'sha': 5008, 'shb': 4992}
ranged: documents per shard {'sha': 10000, 'shb': 0}
hashed, {vesselId: 7}        -> SINGLE_SHARD, shards asked: 1
hashed, {vesselId: {$lt: 10}} -> SHARD_MERGE, shards asked: 2 (a range on a hashed key goes everywhere)
hashed, {created: 7}          -> SHARD_MERGE, shards asked: 2 (no shard key: scatter-gather)
ranged, {created: 7}          -> SINGLE_SHARD, shards asked: 1
ranged after split at 5000 + moveChunk: {'sha': 5000, 'shb': 5000}
ranged, {created: {$gte: 6000, $lt: 6100}} -> SINGLE_SHARD, shards asked: 1
ranged, {created: {$gte: 4990, $lt: 5010}} -> SHARD_MERGE, shards asked: 2
changing a shard key value (a retryable write, so allowed since 4.2): modified 1 | found by the new key: 1
a unique index not prefixed by the shard key on a sharded collection: CannotCreateIndex

cleaned up the lab databases
```

## 15. The real Java driver (mongodb-driver-sync 5.17.0)
> **In one line:** one `MongoClient` per application (it holds the connection pools and monitors the cluster), typed collections with codecs, builders that are just BSON, sessions for transactions.
>
> **Picture:** one switchboard for the whole office, not a new telephone line for every call.

What to notice in the output below:
- **Defaults:** pool max **100**, min 0, `retryWrites` and `retryReads` **true**, read preference `primary`, write concern `{}` (= the server default, `majority` since 5.0), server selection timeout **30,000 ms** (a request waits up to 30 s for a usable server before failing: set it lower, e.g. 5 s, so outages fail fast).
- **Builders are BSON:** `Filters.and(...)` becomes `{"$and": [...]}`; `elemMatch(and(eq, eq))` becomes `$elemMatch` with an `$and`; **`and()` with no arguments** becomes `{"$and": []}`, which matches **everything** (a dynamic-filter bug that can turn `deleteMany(filter)` into "delete all"; guard empty filters).
- `countDocuments` runs an aggregation (exact, costs a scan or index walk); `estimatedDocumentCount` reads metadata (fast, ignores filters).
- **Records** with `@BsonId` map to `_id` through `bson-record-codec`.
- **Bulk writes:** with a duplicate at index 1, **ordered** stopped after inserting 1; **unordered** inserted the other 2 and reported the error. Unordered is faster (parallel on sharded clusters) when the writes are independent.
- `withTransaction` committed a transfer, and a body that threw rolled back (A stayed 60).
- **Cursors:** always close them (try-with-resources); an abandoned cursor holds server resources until a 10-minute timeout (from memory).

```java
import com.mongodb.*;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import org.bson.*;
import org.bson.codecs.configuration.CodecRegistries;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import java.util.*;
import static com.mongodb.client.model.Filters.*;
// Dev Essentials Day 15: the REAL MongoDB Java driver 5.17.0 (mongodb-driver-sync) against the real replica set rs0.
// Run: java -cp '/tmp/d15lib/*' MongoJavaLab.java   (no Spring here; Spring Data MongoDB sits on top of exactly these calls)
public class MongoJavaLab {
    public record Vessel(@BsonId String imo, String name, String flag, int calls) {}     // a record mapped by bson-record-codec
    static String js(Bson b) { return b.toBsonDocument(BsonDocument.class, MongoClientSettings.getDefaultCodecRegistry()).toJson(); }

    public static void main(String[] args) {
        String uri = "mongodb://127.0.0.1:27117,127.0.0.1:27118,127.0.0.1:27119/?replicaSet=rs0";
        MongoClientSettings st = MongoClientSettings.builder().applyConnectionString(new ConnectionString(uri)).build();
        System.out.println("== 1. Settings the driver gives you by default ==");
        System.out.println("pool max " + st.getConnectionPoolSettings().getMaxSize() + ", pool min " + st.getConnectionPoolSettings().getMinSize()
                + ", retryWrites " + st.getRetryWrites() + ", retryReads " + st.getRetryReads() + ", readPreference " + st.getReadPreference()
                + ", writeConcern " + st.getWriteConcern().asDocument().toJson() + ", server selection timeout " + st.getClusterSettings().getServerSelectionTimeout(java.util.concurrent.TimeUnit.MILLISECONDS) + " ms");
        try (MongoClient client = MongoClients.create(st)) {                               // ONE client per application: it owns the pools
            MongoDatabase db = client.getDatabase("d15j"); db.drop();
            System.out.println("ping -> ok " + db.runCommand(new Document("ping", 1)).get("ok"));

            System.out.println("\n== 2. Builders are just BSON documents ==");
            Bson f = and(eq("vessel", "V042"), gte("created", 50_000), in("status", List.of("NEW", "REJ")));
            System.out.println("filter     " + js(f));
            System.out.println("elemMatch  " + js(elemMatch("items", and(eq("sku", "A"), eq("qty", 9)))));
            System.out.println("update     " + js(Updates.combine(Updates.set("status", "OK"), Updates.inc("calls", 1), Updates.push("ports", "SGSIN"), Updates.currentDate("updatedAt"))));
            System.out.println("sort       " + js(Sorts.orderBy(Sorts.descending("created"), Sorts.ascending("_id"))));
            System.out.println("projection " + js(Projections.fields(Projections.include("vessel", "created"), Projections.excludeId())));
            System.out.println("group      " + js(Aggregates.group("$status", Accumulators.sum("n", 1), Accumulators.avg("avgAmount", "$amount"))));
            System.out.println("empty and() " + js(and()) + "  (careful: matches everything)");

            System.out.println("\n== 3. Documents: Document is a LinkedHashMap<String,Object> ==");
            MongoCollection<Document> docs = db.getCollection("docs");
            List<Document> batch = new ArrayList<>();
            for (int i = 0; i < 1000; i++) batch.add(new Document("_id", i).append("status", i % 5 == 0 ? "NEW" : "OK").append("vessel", "V" + (i % 20)).append("amount", (i * 37) % 1000));
            System.out.println("insertMany -> " + docs.insertMany(batch).getInsertedIds().size() + " ids; Document is a Map: " + (batch.get(0) instanceof Map));
            System.out.println("countDocuments(status NEW) = " + docs.countDocuments(eq("status", "NEW")) + ", estimatedDocumentCount = " + docs.estimatedDocumentCount() + " (metadata, no filter)");
            Document first = docs.find(eq("vessel", "V7")).sort(Sorts.descending("amount")).projection(Projections.include("amount")).first();
            System.out.println("find V7 top amount -> " + first.toJson() + " | getInteger(\"amount\") = " + first.getInteger("amount"));
            int seen = 0; try (MongoCursor<Document> cur = docs.find().batchSize(100).iterator()) { while (cur.hasNext()) { cur.next(); seen++; } }
            System.out.println("iterated a 1000-doc cursor in batches of 100: " + seen + " (always close cursors: try-with-resources)");
            RawBsonDocument raw = RawBsonDocument.parse(new Document("_id", 1).append("v", "MSC ANNA").toJson());
            System.out.println("BSON size of {_id: 1, v: 'MSC ANNA'} = " + raw.getByteBuffer().remaining() + " bytes");
            ObjectId a = new ObjectId(), b = new ObjectId();
            System.out.println("ObjectId: " + a.toByteArray().length + " bytes, hex length " + a.toHexString().length() + ", later id is greater: " + (b.compareTo(a) > 0));

            System.out.println("\n== 4. Records (POJOs) with a codec registry ==");
            var reg = CodecRegistries.fromRegistries(MongoClientSettings.getDefaultCodecRegistry(), CodecRegistries.fromProviders(new org.bson.codecs.record.RecordCodecProvider()));
            MongoCollection<Vessel> vessels = db.getCollection("vessels", Vessel.class).withCodecRegistry(reg);
            vessels.insertMany(List.of(new Vessel("9876543", "MSC ANNA", "PA", 3), new Vessel("9123456", "SCI CHENNAI", "IN", 7)));
            System.out.println("typed find -> " + vessels.find(eq("flag", "IN")).first());
            System.out.println("stored as  -> " + db.getCollection("vessels").find(eq("_id", "9123456")).first().toJson() + " (the @BsonId component became _id)");
            UpdateResult: {
                var r = vessels.updateOne(eq("_id", "9876543"), Updates.inc("calls", 1));
                System.out.println("updateOne inc -> matched " + r.getMatchedCount() + ", modified " + r.getModifiedCount());
                var after = vessels.findOneAndUpdate(eq("_id", "9876543"), Updates.inc("calls", 1), new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
                System.out.println("findOneAndUpdate AFTER -> " + after);
            }

            System.out.println("\n== 5. Indexes and explain from Java ==");
            System.out.println("createIndex -> " + docs.createIndex(Indexes.compoundIndex(Indexes.ascending("vessel"), Indexes.descending("amount"))));
            Document ex = docs.find(eq("vessel", "V7")).sort(Sorts.descending("amount")).explain(ExplainVerbosity.EXECUTION_STATS);
            Document es = ex.get("executionStats", Document.class);
            System.out.println("explain -> returned " + es.getInteger("nReturned") + ", keys " + es.getInteger("totalKeysExamined") + ", docs " + es.getInteger("totalDocsExamined") + ", plan has a SORT stage: " + ex.toJson().contains("\"stage\": \"SORT\"") + " (the index order is the sort)");
            try { db.getCollection("uq").createIndex(Indexes.ascending("docNo"), new IndexOptions().unique(true)); db.getCollection("uq").insertOne(new Document("docNo", "BL-1")); db.getCollection("uq").insertOne(new Document("docNo", "BL-1")); }
            catch (MongoWriteException e) { System.out.println("duplicate -> " + e.getClass().getSimpleName() + ", category " + e.getError().getCategory() + ", code " + e.getCode()); }

            System.out.println("\n== 6. Bulk writes: ordered vs unordered ==");
            MongoCollection<Document> bulk = db.getCollection("bulk"); bulk.insertOne(new Document("_id", 2));
            List<WriteModel<Document>> ops = List.of(new InsertOneModel<>(new Document("_id", 1)), new InsertOneModel<>(new Document("_id", 2)), new InsertOneModel<>(new Document("_id", 3)));
            for (boolean ordered : new boolean[]{true, false}) {
                bulk.deleteMany(ne("_id", 2));
                try { bulk.bulkWrite(ops, new BulkWriteOptions().ordered(ordered)); }
                catch (MongoBulkWriteException e) { System.out.println("ordered=" + ordered + ": inserted " + e.getWriteResult().getInsertedCount() + ", errors " + e.getWriteErrors().size() + " at index " + e.getWriteErrors().get(0).getIndex() + " -> collection has " + bulk.countDocuments() + " docs"); }
            }

            System.out.println("\n== 7. A transaction with ClientSession.withTransaction ==");
            MongoCollection<Document> acc = db.getCollection("acc"); acc.insertMany(List.of(new Document("_id", "A").append("bal", 100), new Document("_id", "B").append("bal", 0)));
            try (ClientSession s = client.startSession()) {
                String res = s.withTransaction(() -> {                                     // retries the body on TransientTransactionError
                    acc.updateOne(s, eq("_id", "A"), Updates.inc("bal", -40)); acc.updateOne(s, eq("_id", "B"), Updates.inc("bal", 40)); return "committed";
                }, TransactionOptions.builder().writeConcern(WriteConcern.MAJORITY).readConcern(ReadConcern.SNAPSHOT).build());
                System.out.println(res + " -> " + acc.find().sort(Sorts.ascending("_id")).into(new ArrayList<>()).stream().map(Document::toJson).toList());
            }
            try (ClientSession s = client.startSession()) {
                s.withTransaction(() -> { acc.updateOne(s, eq("_id", "A"), Updates.inc("bal", -1000)); if (acc.find(s, eq("_id", "A")).first().getInteger("bal") < 0) throw new IllegalStateException("negative balance"); return null; });
            } catch (IllegalStateException e) { System.out.println("body threw '" + e.getMessage() + "' -> aborted: A = " + acc.find(eq("_id", "A")).first().getInteger("bal")); }

            System.out.println("\n== 8. Aggregation from Java ==");
            List<Document> out = docs.aggregate(List.of(Aggregates.match(eq("status", "NEW")), Aggregates.group("$vessel", Accumulators.sum("n", 1), Accumulators.max("max", "$amount")),
                    Aggregates.sort(Sorts.orderBy(Sorts.descending("max"), Sorts.ascending("_id"))), Aggregates.limit(3))).into(new ArrayList<>());
            out.forEach(d -> System.out.println("  " + d.toJson()));
            db.drop(); System.out.println("\ndropped d15j");
        }
    }
}
```

Real output (JDK 21, driver 5.17.0; the driver's two "SLF4J not found" warnings go to stderr and are not shown):

```text
== 1. Settings the driver gives you by default ==
pool max 100, pool min 0, retryWrites true, retryReads true, readPreference primary, writeConcern {}, server selection timeout 30000 ms
ping -> ok 1.0

== 2. Builders are just BSON documents ==
filter     {"$and": [{"vessel": "V042"}, {"created": {"$gte": 50000}}, {"status": {"$in": ["NEW", "REJ"]}}]}
elemMatch  {"items": {"$elemMatch": {"$and": [{"sku": "A"}, {"qty": 9}]}}}
update     {"$set": {"status": "OK"}, "$inc": {"calls": 1}, "$push": {"ports": "SGSIN"}, "$currentDate": {"updatedAt": true}}
sort       {"created": -1, "_id": 1}
projection {"vessel": 1, "created": 1, "_id": 0}
group      {"$group": {"_id": "$status", "n": {"$sum": 1}, "avgAmount": {"$avg": "$amount"}}}
empty and() {"$and": []}  (careful: matches everything)

== 3. Documents: Document is a LinkedHashMap<String,Object> ==
insertMany -> 1000 ids; Document is a Map: true
countDocuments(status NEW) = 200, estimatedDocumentCount = 1000 (metadata, no filter)
find V7 top amount -> {"_id": 27, "amount": 999} | getInteger("amount") = 999
iterated a 1000-doc cursor in batches of 100: 1000 (always close cursors: try-with-resources)
BSON size of {_id: 1, v: 'MSC ANNA'} = 30 bytes
ObjectId: 12 bytes, hex length 24, later id is greater: true

== 4. Records (POJOs) with a codec registry ==
typed find -> Vessel[imo=9123456, name=SCI CHENNAI, flag=IN, calls=7]
stored as  -> {"_id": "9123456", "name": "SCI CHENNAI", "flag": "IN", "calls": 7} (the @BsonId component became _id)
updateOne inc -> matched 1, modified 1
findOneAndUpdate AFTER -> Vessel[imo=9876543, name=MSC ANNA, flag=PA, calls=5]

== 5. Indexes and explain from Java ==
createIndex -> vessel_1_amount_-1
explain -> returned 50, keys 50, docs 50, plan has a SORT stage: false (the index order is the sort)
duplicate -> MongoWriteException, category DUPLICATE_KEY, code 11000

== 6. Bulk writes: ordered vs unordered ==
ordered=true: inserted 1, errors 1 at index 1 -> collection has 2 docs
ordered=false: inserted 2, errors 1 at index 1 -> collection has 3 docs

== 7. A transaction with ClientSession.withTransaction ==
committed -> [{"_id": "A", "bal": 60}, {"_id": "B", "bal": 40}]
body threw 'negative balance' -> aborted: A = 60

== 8. Aggregation from Java ==
  {"_id": "V15", "n": 50, "max": 995}
  {"_id": "V10", "n": 50, "max": 990}
  {"_id": "V5", "n": 50, "max": 985}

dropped d15j
```

**What the driver does inside (from memory of its design, consistent with the output):** a background **monitor thread per server** sends `hello` every 10 s (heartbeat) and on errors, keeping a **topology description** (who is primary); each operation does **server selection** against it (read preference + latency window 15 ms), checks out a pooled connection, encodes the command to BSON with the **codec registry** (a `Codec<T>` per class: `encode(writer, value)`, `decode(reader)`, O(size of document)), sends an `OP_MSG`, decodes the reply. A retryable write that fails with a network or "not primary" error is re-selected and sent **once** more with the same transaction number, so the server applies it at most once.

## 16. Spring Data MongoDB (from memory, not run on the box)
> **In one line:** Spring Boot creates the `MongoClient` from `spring.data.mongodb.uri`, maps `@Document` classes, generates queries from repository method names, and gives you `MongoTemplate` for everything else.
>
> **Picture:** a ready-made kitchen on top of the same stove (the Java driver).

```java
// application.yml: spring.data.mongodb.uri: mongodb://user:pass@host1,host2,host3/dms?replicaSet=rs0&w=majority&retryWrites=true
@Document("documents")
@CompoundIndex(name = "status_approver_at", def = "{'status': 1, 'approver': 1, 'uploadedAt': -1}")
public class DmsDocument {
    @Id private String id;                         // maps to _id (ObjectId if the string is a valid hex id)
    @Indexed(unique = true) private String docNo;
    private String callId, status, approver;
    private Instant uploadedAt;
    @Version private Long version;                 // optimistic locking: save() fails with OptimisticLockingFailureException if stale
    private List<Tag> tags;                        // embedded sub-documents
}
public interface DmsDocumentRepository extends MongoRepository<DmsDocument, String> {
    List<DmsDocument> findByStatusAndApproverOrderByUploadedAtDesc(String status, String approver, Pageable page);
    @Query(value = "{ 'callId': ?0 }", fields = "{ 'docNo': 1, 'status': 1 }") List<DmsDocument> summaries(String callId);
    long countByStatus(String status);
}
@Service class ApprovalService {
    private final MongoTemplate mongo;
    ApprovalService(MongoTemplate mongo) { this.mongo = mongo; }
    @Transactional                                  // needs a MongoTransactionManager bean and a replica set
    public void approve(String docId, String user) {
        UpdateResult r = mongo.updateFirst(Query.query(Criteria.where("_id").is(docId).and("status").is("PENDING")),
                new Update().set("status", "APPROVED").set("approvedBy", user).currentDate("approvedAt"), DmsDocument.class);
        if (r.getModifiedCount() == 0) throw new IllegalStateException("not pending");   // the atomic check-and-set from Section 6
        mongo.insert(new AuditEvent(docId, "APPROVED", user), "audit");
    }
    public List<StatusCount> countsByStatus() {
        Aggregation a = Aggregation.newAggregation(Aggregation.match(Criteria.where("callId").exists(true)),
                Aggregation.group("status").count().as("n"), Aggregation.sort(Sort.Direction.DESC, "n"));
        return mongo.aggregate(a, "documents", StatusCount.class).getMappedResults();
    }
}
```

- **Index creation:** `spring.data.mongodb.auto-index-creation` is **false** by default since Spring Data 3.0 (from memory): annotations don't create indexes unless you enable it or create them yourself (migrations with **Mongock**, or a startup `IndexOperations` call). Many "why is it slow in production" stories start here.
- `save()` on an entity without `@Version` is a full **replace** (Section 6's lost-update risk). Prefer `MongoTemplate.updateFirst` with `$set` for partial changes.
- `@Transactional` needs `MongoTransactionManager` registered; without it the annotation silently does nothing for MongoDB.
- Derived queries are convenient but hide the query shape: log them (`logging.level.org.springframework.data.mongodb.core.MongoTemplate=DEBUG`) and check `explain()` for the important ones.
- `_class` field: Spring stores the Java class name in each document for polymorphism; configure a type mapper or alias with `@TypeAlias` so renaming a class doesn't break reading.
- Reactive: `ReactiveMongoRepository` and `ReactiveMongoTemplate` on the reactive streams driver fit WebFlux ([Day 14](day-14-spring-webflux-and-reactive-programming.md)).
- Testing: **Testcontainers** `MongoDBContainer` starts a real single-member replica set, so transactions work in tests (from memory); avoid embedded fakes.

## 17. Operations you will meet at work (from memory, not run on the box)
- **Atlas:** MongoDB's managed cloud service (AWS/GCP/Azure, including Mumbai and Singapore regions): backups, Performance Advisor (index suggestions), Atlas Search (Lucene), alerts.
- **Profiler and slow queries:** the log prints operations slower than 100 ms (`slowms`); `db.setProfilingLevel(1, {slowms: 50})` stores them in `system.profile`. Look for `COLLSCAN`, `planSummary`, `keysExamined` vs `nreturned`, and `hasSortStage`.
- **`currentOp` / `killOp`:** find and stop a runaway query.
- **Backups:** `mongodump`/`mongorestore` for small data; filesystem snapshots or Atlas backups (point in time) for real systems.
- **Security:** enable authentication (SCRAM), TLS, least-privilege roles per application user, bind to private addresses only (many breaches came from open, unauthenticated `mongod`s on the internet, the default before 3.6 bound to all interfaces). Beware **operator injection**: never build a filter from raw user JSON (`{"password": {"$ne": null}}` logs in as anyone); bind values into typed builders (OWASP, Day 19).
- **Connection storms:** each app instance has a pool (100 max by default); 50 pods × 100 = 5,000 possible connections per member. Set `maxPoolSize` deliberately.

## 18. The cross-check: MiniMongo vs the real MongoDB vs Python

```python
# Independent check of MiniMongo.java (JDK only) against the REAL MongoDB 8.0.4 server and a plain-Python model.
# 200 random documents (numbers, strings, null, booleans, arrays, arrays of sub-documents, missing fields),
# 3,000 random filters with a random sort; each answer is the ordered list of _ids.
# usage: python3 xcheck.py [damage] [seed]   ("damage" spoils every 100th MiniMongo answer: the check must count exactly those)
import json, random, subprocess, sys, functools
from pymongo import MongoClient
seed = int(sys.argv[2]) if len(sys.argv) > 2 else 2515; R = random.Random(seed); damage = len(sys.argv) > 1 and sys.argv[1] == 'damage'
NUM = [0, 1, 2, 2.5, 3, 4, 5]; STR = ['a', 'b', 'c', 'ab', 'B']
def scalar(): return R.choice(NUM + STR + [None, True, False])
def doc(i):
    d = {'_id': i}
    r = R.random()
    if r < .5: d['a'] = scalar()
    elif r < .85: d['a'] = [R.choice(NUM + STR + [None]) for _ in range(R.randint(0, 4))]
    if R.random() < .8: d['b'] = R.choice(NUM + STR + [None])
    if R.random() < .7: d['tags'] = R.sample(STR, R.randint(0, 3))
    if R.random() < .7: d['items'] = [{k: v for k, v in (('qty', R.randint(0, 5)), ('sku', R.choice(STR))) if R.random() < .85} for _ in range(R.randint(0, 3))]
    if R.random() < .6: d['n'] = {'x': R.choice(NUM + [None])} if R.random() < .9 else {}
    return d
DOCS = [doc(i) for i in range(200)]
PATHS = ['a', 'b', 'tags', 'items.qty', 'items.sku', 'n.x', 'tags.0', 'items', 'a.x']
def cond():
    p = R.choice(PATHS); k = R.random()
    if p == 'items' and k < .6:
        return {p: {'$elemMatch': {'qty': {R.choice(['$gt', '$lte']): R.randint(0, 5)}, 'sku': R.choice(STR)}}}
    if p == 'a' and k < .2:
        return {p: {'$elemMatch': {'$gt': R.choice([0, 1, 2]), '$lt': R.choice([3, 4, 5])}}}
    if k < .25: return {p: R.choice(NUM + STR + [None])}
    if k < .3: return {p: R.choice([[], ['a'], ['a', 'b'], [1, 2]])}
    if k < .55: return {p: {R.choice(['$gt', '$gte', '$lt', '$lte']): R.choice(NUM + STR)}}
    if k < .65: return {p: {'$gt': R.choice([0, 1, 2]), '$lt': R.choice([2, 3, 5])}}
    if k < .75: return {p: {R.choice(['$in', '$nin']): R.sample(NUM + STR + [None], R.randint(1, 3))}}
    if k < .85: return {p: {'$ne': R.choice(NUM + STR + [None])}}
    return {p: {'$exists': R.random() < .5}}
def filt():
    k = R.random()
    if k < .6: return cond()
    if k < .8: f = {}; [f.update(cond()) for _ in range(2)]; return f
    return {R.choice(['$and', '$or']): [cond() for _ in range(R.randint(1, 3))]}
QS = [{'filter': filt(), 'sort': [R.choice(['a', 'b', 'n.x', 'tags', 'items.qty', '_id']), R.choice([1, -1])]} for _ in range(3000)]

# ---- the plain-Python model (written separately from the Java; same rules) ----
MISS = object(); EMPTY = object()
def rank(v): return 1 if v is None or v is MISS else 6 if isinstance(v, bool) else 2 if isinstance(v, (int, float)) else 3 if isinstance(v, str) else 4 if isinstance(v, dict) else 5
def cmp(a, b):
    ra, rb = rank(a), rank(b)
    if ra != rb: return (ra > rb) - (ra < rb)
    if ra == 1: return 0
    if ra == 5:
        for x, y in zip(a, b):
            c = cmp(x, y)
            if c: return c
        return (len(a) > len(b)) - (len(a) < len(b))
    if ra == 4:
        for (k1, v1), (k2, v2) in zip(a.items(), b.items()):
            c = (rank(v1) > rank(v2)) - (rank(v1) < rank(v2)) or (k1 > k2) - (k1 < k2) or cmp(v1, v2)
            if c: return c
        return (len(a) > len(b)) - (len(a) < len(b))
    return (a > b) - (a < b)
def walk(v, parts):
    if not parts: return [v]
    if isinstance(v, dict): return walk(v.get(parts[0], MISS), parts[1:])
    if isinstance(v, list):
        out = []
        if parts[0].isdigit() and int(parts[0]) < len(v): out += walk(v[int(parts[0])], parts[1:])
        subs = [e for e in v if isinstance(e, dict)]
        for e in subs: out += walk(e, parts)
        return out
    return [MISS]
def eq(arg, v):
    if arg is None and v is MISS: return True
    if isinstance(v, list): return (isinstance(arg, list) and cmp(v, arg) == 0) or any(rank(e) == rank(arg) and cmp(e, arg) == 0 for e in v)
    return v is not MISS and rank(v) == rank(arg) and cmp(v, arg) == 0
OPS = {'$gt': lambda c: c > 0, '$gte': lambda c: c >= 0, '$lt': lambda c: c < 0, '$lte': lambda c: c <= 0}
def rng(op, arg, v): return v is not MISS and rank(v) == rank(arg) and OPS[op](cmp(v, arg))
def one(op, arg, v):
    if op == '$eq': return eq(arg, v)
    if op in OPS: return any(rng(op, arg, e) for e in v) if isinstance(v, list) else rng(op, arg, v)
    if op == '$in': return any(eq(a, v) for a in arg)
    if op == '$elemMatch':
        if not isinstance(v, list): return False
        if next(iter(arg)).startswith('$'): return any(all(rng(o, a, e) for o, a in arg.items()) for e in v)
        return any(isinstance(e, dict) and match(e, arg) for e in v)
def field(d, p, c):
    vs = walk(d, p.split('.'))
    if isinstance(c, dict) and c and next(iter(c)).startswith('$'):
        for op, a in c.items():
            if op == '$ne': ok = not any(eq(a, v) for v in vs)
            elif op == '$nin': ok = not any(one('$in', a, v) for v in vs)
            elif op == '$exists': ok = any(v is not MISS for v in vs) == a
            else: ok = any(one(op, a, v) for v in vs)
            if not ok: return False
        return True
    return any(eq(c, v) for v in vs)
def match(d, f):
    for k, c in f.items():
        if k == '$and' and not all(match(d, q) for q in c): return False
        if k == '$or' and not any(match(d, q) for q in c): return False
        if k not in ('$and', '$or') and not field(d, k, c): return False
    return True
def skey(d, p, s):
    flat = []
    for v in walk(d, p.split('.')):
        flat += v if isinstance(v, list) and v else [EMPTY] if isinstance(v, list) else [None if v is MISS else v]
    flat = flat or [None]
    def sc(a, b): return 0 if a is b is EMPTY else -1 if a is EMPTY else 1 if b is EMPTY else cmp(a, b)
    return functools.reduce(lambda best, v: v if (sc(v, best) < 0 if s > 0 else sc(v, best) > 0) else best, flat, flat[0]), sc
def py(q):
    p, s = q['sort']; hits = [d for d in DOCS if match(d, q['filter'])]
    def c(x, y):
        (kx, sc), (ky, _) = skey(x, p, s), skey(y, p, s); r = sc(kx, ky) * s
        return r or (x['_id'] > y['_id']) - (x['_id'] < y['_id'])
    return ','.join(str(d['_id']) for d in sorted(hits, key=functools.cmp_to_key(c))) or '-'

# ---- the real server ----
coll = MongoClient('mongodb://127.0.0.1:27117,127.0.0.1:27118,127.0.0.1:27119/?replicaSet=rs0').d15.xcheck
coll.drop(); coll.insert_many([dict(d) for d in DOCS])
def real(q):
    p, s = q['sort']; ids = [d['_id'] for d in coll.find(q['filter'], {'_id': 1}).sort([(p, s)] + ([('_id', 1)] if p != '_id' else []))]   # one sort key may appear only once
    return ','.join(map(str, ids)) or '-'
inp = json.dumps(DOCS) + '\n' + ''.join(json.dumps(q) + '\n' for q in QS)
java = subprocess.run(['java', '-cp', '/tmp/d15cls', 'MiniMongo'], input=inp, capture_output=True, text=True, check=True).stdout.split('\n')
if damage: java = [j + ',999' if i % 100 == 0 else j for i, j in enumerate(java)]
rl = [real(q) for q in QS]; pm = [py(q) for q in QS]
def diff(a, b, name):
    bad = [i for i in range(len(QS)) if a[i] != b[i]]
    print(f'{name}: {len(bad)} differ')
    for i in bad[:3]: print('   ', json.dumps(QS[i]), '|', a[i][:60], '|', b[i][:60])
    return len(bad)
print(f'seed {seed}: {len(DOCS)} documents, {len(QS)} queries ({sum(r != "-" for r in rl)} with at least one match, {sum(len(r.split(",")) for r in rl if r != "-")} _ids in total)')
diff(java, rl, 'MiniMongo vs REAL MongoDB 8.0.4'); diff(java, pm, 'MiniMongo vs Python model'); diff(rl, pm, 'REAL MongoDB vs Python model')
coll.drop()
```

Real output (seed 2515; then the test of the test; then seed 77):

```text
seed 2515: 200 documents, 3000 queries (1853 with at least one match, 149803 _ids in total)
MiniMongo vs REAL MongoDB 8.0.4: 0 differ
MiniMongo vs Python model: 0 differ
REAL MongoDB vs Python model: 0 differ

seed 2515: 200 documents, 3000 queries (1853 with at least one match, 149803 _ids in total)
MiniMongo vs REAL MongoDB 8.0.4: 30 differ
    {"filter": {"tags": {"$exists": false}}, "sort": ["tags", 1]} | 1,4,7,11,26,31,35,41,42,54,60,67,69,70,72,74,79,81,83,86,87, | 1,4,7,11,26,31,35,41,42,54,60,67,69,70,72,74,79,81,83,86,87,
    {"filter": {"$or": [{"a": {"$lt": 3}}, {"tags.0": {"$gt": 1, "$lt": 2}}]}, "sort": ["a", 1]} | 33,60,86,128,151,197,0,15,34,53,58,59,62,67,72,85,100,103,10 | 33,60,86,128,151,197,0,15,34,53,58,59,62,67,72,85,100,103,10
    {"filter": {"a": {"$gte": 3}, "a.x": {"$exists": true}}, "sort": ["a", 1]} | -,999 | -
MiniMongo vs Python model: 30 differ
    {"filter": {"tags": {"$exists": false}}, "sort": ["tags", 1]} | 1,4,7,11,26,31,35,41,42,54,60,67,69,70,72,74,79,81,83,86,87, | 1,4,7,11,26,31,35,41,42,54,60,67,69,70,72,74,79,81,83,86,87,
    {"filter": {"$or": [{"a": {"$lt": 3}}, {"tags.0": {"$gt": 1, "$lt": 2}}]}, "sort": ["a", 1]} | 33,60,86,128,151,197,0,15,34,53,58,59,62,67,72,85,100,103,10 | 33,60,86,128,151,197,0,15,34,53,58,59,62,67,72,85,100,103,10
    {"filter": {"a": {"$gte": 3}, "a.x": {"$exists": true}}, "sort": ["a", 1]} | -,999 | -
REAL MongoDB vs Python model: 0 differ

seed 77: 200 documents, 3000 queries (1836 with at least one match, 148593 _ids in total)
MiniMongo vs REAL MongoDB 8.0.4: 0 differ
MiniMongo vs Python model: 0 differ
REAL MongoDB vs Python model: 0 differ
```

## 19. Common mistakes
1. **Two conditions on one array element without `$elemMatch`**, so different elements satisfy them (Section 5).
2. **`{field: null}` thinking it means "is null"**: it also matches missing (use `$type: 'null'` or `$exists`).
3. **Unbounded arrays** in a document (audit events, comments), hitting the 16 MB limit and slowing every update.
4. **No index for the main query, or the wrong field order** (ignoring ESR), discovered only in production because auto-index creation was off.
5. **Forgetting `_id: 0`** and losing a covered query.
6. **Case-insensitive search with a regex** instead of a collation index.
7. **`replace`/`save` of a whole stale document**, losing concurrent changes; use `$set` or `@Version`.
8. **`w: 1` for important writes**, losing acknowledged data on failover; or treating a write-concern timeout as "not written".
9. **Reading from secondaries right after a write** and showing old data.
10. **Treating transactions as free**: long, wide transactions that conflict and retry; or using them on a standalone server in development and failing.
11. **A monotonic shard key** (`createdAt`, ObjectId) without hashing: one hot shard.
12. **Building filters from user input** (operator injection) or from an empty `and()` (matches everything).
13. **Storing money as double** and dates as strings.
14. **Creating a `MongoClient` per request** (connection storms, no pooling, slow).
15. **`$lookup` on a non-indexed `foreignField`**: one collection scan per input document.

## 20. Every-corner checklist
- [ ] I can explain BSON, `_id`, ObjectId's parts, and the 16 MB limit.
- [ ] I can decide embed vs reference for one-to-few, one-to-many, one-to-unbounded and many-to-many, and name 4 patterns (extended reference, subset, bucket, computed).
- [ ] I can predict `{a: {$gt: x, $lt: y}}` vs `$elemMatch` on arrays, and `null` vs missing vs `$exists` vs `$type`.
- [ ] I know whole-array equality vs element equality vs `$all`, `$size`, and array index paths.
- [ ] I can read `executionStats` (returned / keys / docs) and spot COLLSCAN, SORT, FETCH, PROJECTION_COVERED.
- [ ] I can order compound index fields by ESR and explain when E-R-S is better.
- [ ] I know multikey, partial, unique (and the missing-is-null trap), TTL, collation indexes.
- [ ] I can write `$match`/`$group`/`$unwind`/`$lookup`/`$facet` pipelines and know their memory limits.
- [ ] I can write an atomic check-and-set update and an optimistic-locking update.
- [ ] I know when transactions are needed, their isolation, WriteConflict + TransientTransactionError, and their limits.
- [ ] I can explain primary/secondary, elections, the oplog's idempotent diffs, write concern, read concern, read preference.
- [ ] I can explain change streams and resume tokens.
- [ ] I can choose a shard key and explain targeted vs scatter-gather and the monotonic-key problem.
- [ ] I can use the Java driver (one client, builders, codecs, bulk, sessions) and Spring Data (`@Document`, repositories, `MongoTemplate`, `@Version`, index creation off by default).

## 21. Interview questions with answers
1. **MongoDB vs a relational database?** Documents with nesting and flexible schemas, single-document atomicity, built-in replication and sharding; relational wins on joins, constraints and ad-hoc reporting. Choose by access patterns.
2. **Embed or reference?** Embed what's read together, bounded and owned; reference what's unbounded, shared or updated independently; duplicate a few fields (extended reference) when it saves a lookup on the hot path.
3. **What is the ESR rule?** Compound index fields in the order Equality, Sort, Range, so the index serves the equality, delivers the sort order without an in-memory sort, and bounds the range last. Verify with explain; a very selective range can make E-R-S better.
4. **How do you know a query is efficient?** `explain("executionStats")`: IXSCAN, `totalKeysExamined` ≈ `totalDocsExamined` ≈ `nReturned`, no SORT stage, or docs examined 0 for covered queries.
5. **What's a covered query?** All filtered and returned fields are in one index and `_id` is excluded (or in the index), so no document is fetched.
6. **Why does `{scores: {$gt: 3, $lt: 6}}` return `[1, 9]`?** Each condition can be satisfied by a different array element; use `$elemMatch` to force one element.
7. **Does MongoDB support transactions?** Yes, multi-document ACID since 4.0 (replica sets) and 4.2 (sharded), snapshot isolation, default 60 s limit, conflicts abort with a retryable label. Most designs should need them rarely.
8. **`w: 1` vs `w: majority`?** `w: 1` is acknowledged by the primary only and can be rolled back on failover; majority survives single failures. Majority is the default since 5.0.
9. **What happens when the primary dies?** Secondaries notice missed heartbeats (about 10 s), hold an election, a new primary takes writes in seconds; drivers rediscover it and retryable writes/reads retry once. Unreplicated `w: 1` writes on the old primary are rolled back.
10. **How do you choose a shard key?** High cardinality, even frequency, not monotonic (or hashed), present in most queries so they are targeted; consider a compound key; remember unique indexes must be prefixed by it.
11. **What is the oplog?** A capped collection of idempotent change records (diffs of results) that secondaries replay and change streams read.
12. **How do you avoid lost updates?** Partial updates with `$set`, atomic conditional updates, or a version field (optimistic locking, `@Version` in Spring Data).
13. **`countDocuments` vs `estimatedDocumentCount`?** Exact count with a filter (runs a query) vs metadata estimate without filter (fast).
14. **How do you paginate?** Avoid big `skip` (it walks all skipped entries); use **range pagination** on an indexed sort key: `find({created: {$lt: lastSeen}}).sort({created: -1}).limit(20)`, with `_id` as tie-breaker.
15. **How do you store files?** In S3 (or GridFS for some cases) with a reference and metadata in MongoDB, never base64 inside documents.

## 22. Scenario-based questions
1. **The documents list page became slow after data grew to 5 million.** Run explain on the exact query from the logs; probably COLLSCAN or an index on `status` only with an in-memory sort; add `{customerId: 1, status: 1, uploadedAt: -1}` (E, E, S), replace `skip` pagination with range pagination, check that the index was actually created (Spring's auto-index off).
2. **A vessel document hit 16 MB.** It embeds an ever-growing `events` array: move events to their own collection with `vesselId` and an index `{vesselId: 1, at: -1}`, keep only the latest 20 embedded with `$push` + `$slice: -20` (subset pattern), migrate in batches.
3. **Approvals sometimes double-approve.** Two users click at the same time; the code reads, checks status, then saves. Replace with one conditional update `{_id, status: 'PENDING'} → $set APPROVED` and check `modifiedCount`.
4. **After a failover, some "saved" documents vanished.** The app used `w: 1`; those writes were rolled back (they sit in the rollback folder of the old primary). Use `w: majority` (the default; check that someone hadn't overridden it) and idempotent retries.
5. **Users don't see the document they just uploaded.** Reads go to secondaries (`secondaryPreferred` in the connection string). Read from the primary for the post-write screen, or use causal consistency in a session.
6. **A sharded collection on `createdAt`: one shard at 90% CPU.** Monotonic key: all inserts hit the last chunk. Reshard (5.0+) to `{customerId: 1, createdAt: 1}` or hashed `_id`, depending on the main queries.
7. **Search by customer name must ignore case.** Create an index with collation `{locale: 'en', strength: 2}` and send the same collation with the query; don't use `/name/i`.
8. **A nightly report with `$lookup` takes hours.** The foreign field isn't indexed (one scan per input document): index it, `$match` and `$project` early, consider precomputing with `$merge` into a report collection, run on a secondary or an analytics node.
9. **Someone logged in with `{"password": {"$ne": null}}`.** The API passed raw JSON into the filter: validate types, bind values into builders (`eq("password", hashOf(input))`), and compare hashes in code, never in the query.
10. **The team wants to move a MySQL schema to MongoDB table by table.** Push back: model aggregates from the access patterns instead (embed order lines into orders), or the result is a slow relational database without joins.
11. **Kubernetes rollout: 60 pods × default pool 100.** Up to 6,000 connections per member; set `maxPoolSize` (e.g. 20) and `minPoolSize`, and watch `connections.current`.

## 23. Practice tasks
1. Draw the schema (with embed/reference decisions and indexes) for: vessel calls, documents, approvals, audit, customers.
2. For each of 5 queries from your own project, write the ideal compound index using ESR, then check it with explain on test data.
3. Rewrite a read-modify-write service method as a single conditional update.
4. Write the aggregation for "documents uploaded per customer per day in the last 30 days, with the 3 slowest approvals each".
5. Pick a shard key for a 2-billion-document audit collection and defend it.
6. Do the [practice set](day-15-practice-problems.md).

## 24. Quick revision
- Document = typed, ordered, nested; BSON with a length prefix; ≤ 16 MB; `_id` required; ObjectId = time + random + counter.
- Embed what's read together and bounded; reference what's unbounded or shared; avoid unbounded arrays.
- Arrays: any element matches; each operator may use a different element; `$elemMatch` for one element; `null` = null or missing; empty and scalar arrays give no value to a sub-path.
- explain: returned ≈ keys ≈ docs; no SORT; covered = docs 0 (exclude `_id`). ESR for compound indexes; check E-R-S when the range is selective.
- Partial unique index for optional unique fields; collation index for case-insensitive search; TTL for expiry.
- Aggregation: `$match` early, index `$lookup` foreign fields, 100 MB per stage, 16 MB per output document.
- Single-document updates are atomic: use conditional updates and `$inc`; transactions exist but keep them short and rare.
- Replica set: primary + secondaries, oplog of idempotent diffs, elections in seconds, `w: majority` default, write-concern errors don't undo writes.
- Sharding: shard key from queries; hashed for spread, ranged for range queries; monotonic keys create hot shards; unique indexes need the shard-key prefix.
- Java: one `MongoClient`; builders are BSON (empty `and()` matches all); bulk ordered vs unordered; `withTransaction` retries; Spring Data: `@Document`, repositories, `MongoTemplate`, `@Version`, index auto-creation off by default.
