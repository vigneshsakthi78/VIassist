# Dev Essentials Day 18: Elasticsearch as a working tool (the inverted index and analyzers, mappings, the query DSL, BM25 scoring with explain, aggregations, pagination, bulk and refresh, shards and cluster health, reindex with aliases, slow queries and profile, the Java client and Spring Data)

**Goal:**
- Understand **what Elasticsearch stores**: an **inverted index** built by an **analyzer**, so you can predict which query finds which document.
- Write **mappings** on purpose: `text` vs `keyword`, multi-fields, dates and numbers, `dynamic: strict`, and know that a field's type **can't be changed** in place.
- Use the **query DSL** like a senior: `match` vs `term`, `bool` with `must` / `filter` / `should` / `must_not`, phrase, fuzzy, prefix and wildcard, and read a **BM25** score with the **explain API**.
- Build **aggregations** (terms, date histogram, cardinality, sum/avg) and know why a terms aggregation can be **wrong**.
- Page through results correctly: `from`/`size` and the 10,000 limit, **`search_after` + point in time (PIT)**.
- Index fast and safely: **bulk**, **refresh** and near real-time search, optimistic concurrency with `if_seq_no`.
- Run a cluster: **shards and replicas**, **green / yellow / red**, allocation explain, **routing**, **reindex behind an alias**, **slow log** and **profile**.
- Call it from **Java**: the official `elasticsearch-java` client (and what it does underneath with plain HTTP), plus **Spring Data Elasticsearch**.
- Ready for: "What is an inverted index?", "text vs keyword?", "match vs term?", "Why doesn't my term query find anything?", "filter vs query context?", "How is the score calculated?", "Why do scores change between runs or shards?", "How do you paginate deep?", "What does yellow/red mean and what do you do?", "How do you change a mapping in production?", "Why is my search slow?", "How many shards should an index have?".

**How this relates to the others:** you **use Elasticsearch at Solverminds** (MACK-DMS document search), so today is the "why does it behave like that" day for a tool you already touch. [Day 10](day-10-sql-tuning-with-explain.md) read MySQL `EXPLAIN`; the `profile` API in Section 12 is Elasticsearch's version. [Day 15](day-15-mongodb.md) and [Day 17](day-17-cassandra.md) spread data by hashing a key; Elasticsearch routes documents to shards the same way (Section 10). The [system design track](../system-design/INDEX.md) designs search systems at a high level; today you watch a real 3-node cluster. Day 19 starts the security block (OWASP Top 10).

**How this was verified, honestly:**
- **A real cluster:** **Elasticsearch 9.6.0** (the official `elasticsearch-9.6.0-linux-x86_64.tar.gz`, SHA-512 checked, with its bundled JDK), **3 nodes on 127.0.0.1** (HTTP ports 9200–9202, transport 9300–9302), **security switched off** because it was loopback only (production keeps security on, Section 17), ML off to save memory, 512 MB heap each, data under `/tmp`, everything stopped and deleted afterwards. Lucene version reported: **10.5.2**.
- `eslab.py` (the official Python client **elasticsearch 9.6.0** in a throwaway `/tmp` virtual environment): 11 sections (cluster, shards and yellow, analyzers, mappings, near real-time and versions and bulk, queries, BM25 explain and shard-local scores, aggregations, pagination, routing, reindex with an alias swap). Same output on **6 runs (md5 `72b9387b`)**.
- `eslab2.py`: 4 more sections (profile API, the search slow log, the missing ICU plugin, a **real RED index** after killing a node and getting it back). Same output on **6 runs (md5 `d5f989a4`)** after two fixes (below).
- `EsJavaLab.java`: the same cluster from Java two ways, the **JDK `HttpClient`** with raw JSON and the **official `elasticsearch-java` 9.6.0 client** (jars from Maven Central). Same output on **6 runs (md5 `5eaa67eb`)**.
- `MiniES.java` (JDK only, about 80 lines): Elasticsearch's **document routing hash** (Murmur3 over the UTF-16 bytes of `_id`) and Lucene's **BM25** including the one-byte **field-length encoding**. `xcheck.py` compared it with the **real cluster** and with an **independent plain-Python model**: **3,000 random `_id`s (2,973 non-ASCII, 2,161 with an emoji) × 5 shard counts = 15,000 shard placements, 0 differ** (MiniES vs real, Python vs real), and **2,000 match queries over 300 documents: 0 differ in the top-10 ids and order, 19,700 scores compared, all 19,700 bit-exact** (MiniES vs real, Python vs real, MiniES vs Python). Test of the test: with every 100th MiniES answer spoiled, it counted **exactly 150 and 20**. A second seed (77): again **0 / 0 / 0, 19,750 scores bit-exact**.
- **Practice:** 12 problems; the 6 Java solutions match the independent Python on **6,000 random inputs (0 mismatches)**, C1, C2, C3 and C6 also match the **real cluster** (bool query, `_analyze`, fuzzy query, `date_histogram`) on **1,000 inputs each, 0 differ**; planted bugs caught **44 / 225 / 53 / 390 / 169 / 274**, each equal to its Python bug model (500/500).
- **Fixes after a run (disclosed):** the first `eslab.py` run (`try1`) differed from the second in four places: (1) the two rejected documents had **auto-generated ids** inside the error message, so I gave them fixed ids; (2) the terms-aggregation-on-text error printed only the outer `search_phase_execution_exception: all shards failed`, so I print the **root cause** instead; (3) my parsing of the `_shard` string left a stray `]` (`'1]'`), fixed; (4) I reworded two labels (the 12.7 line and the wildcard pattern). After that, 6 runs were identical. `eslab2.py` needed two fixes: the slow-log line count grew run after run (2, then 3: the log file outlives a run), so it now counts only the lines its own query adds; and the RED section's hit count changed between runs (17, 21, 22 of 30) because which shard sits on the killed node varies, so it now prints whether hits = 30 minus that shard's documents (True on every run). After that, 6 runs were identical (md5 `d5f989a4`). The Java lab was re-run once more at the end: same md5.
- **From memory, not run on the box:** Spring Data Elasticsearch (Section 16), the ICU and other analysis plugins' output (the plugin was not installed; Section 14 shows the real error), multi-cluster features (cross-cluster search, snapshots to S3), ILM and data streams beyond the definitions, Kibana, security setup, and the sizing rules of thumb in Section 17. Version-specific details from memory are marked.

---

## 1. Words you need today
> **In one line:** Elasticsearch is a search engine server; it stores JSON documents and finds them by words, numbers and dates very fast.
>
> **Picture:** a huge library with a back-of-the-book index for every word in every book.

- **Elasticsearch (ES):** a server (written in Java, built on the **Lucene** library) that stores JSON documents and searches them. You talk to it with HTTP + JSON (the **REST API**).
- **Lucene:** the Java search library inside ES that builds and reads the index files. ES adds the distribution: shards, replicas, a cluster, the REST API.
- **Document:** one JSON object, like one row. Has an **`_id`** and a **`_source`** (the original JSON as you sent it).
- **Index (noun):** a named collection of documents, like a table (`dms-docs`). **To index (verb):** to store a document.
- **Field:** one key of the JSON (`title`, `vessel`).
- **Mapping:** the schema of an index: which type each field has and how it is analysed.
- **Inverted index:** a map from each **term** to the list of documents that contain it (**posting list**). "Inverted" because a normal file maps document → words.
- **Term / token:** one unit in the index after analysis (`certificate`, `chennai`).
- **Analyzer:** the pipeline that turns text into terms: **character filters** (change characters) → **tokenizer** (cut into tokens) → **token filters** (lowercase, stop words, stemming, synonyms).
- **Stemming:** cutting a word to its root (`certificates` → `certif` in the English analyzer).
- **Shard:** one Lucene index; an ES index is split into **primary shards**. **Replica:** a copy of a primary on another node.
- **Node:** one ES process. **Cluster:** nodes with the same `cluster.name` that work together. **Master node:** the node that manages the cluster state (index list, mappings, which shard is where).
- **Segment:** an immutable file group inside a shard; new documents go into new segments, which are **merged** later.
- **Refresh:** making recently indexed documents **visible to search** by opening a new segment (default every 1 second). **Near real-time (NRT):** search sees a write after the next refresh, not instantly.
- **Relevance score (`_score`):** how well a document matches; ES uses **BM25** by default.
- **Query context vs filter context:** in query context a clause **scores**; in filter context it only says yes/no (and can be cached).
- **Aggregation:** a computed summary over the matching documents (counts per type, averages, histograms), like SQL `GROUP BY`.
- **Doc values:** a column-oriented on-disk copy of a field's values (for `keyword`, numbers, dates) used for **sorting and aggregations**.
- **Alias:** a second name pointing at one or more indices, switchable atomically.
- **PIT (point in time):** a frozen view of an index for consistent paging.

## 2. Why Elasticsearch, and when not
> **In one line:** use it for **full-text search, filtering + facets, and log/metric analytics**; don't use it as your only source of truth for money or orders.
>
> **Picture:** the library index is fantastic for finding books, but you don't keep the only copy of the book in the index.

- **Good at:** "find documents containing these words, ranked", typo tolerance, autocomplete, filters and counts at the same time (the left-side filters on a shopping site), logs (the "E" of ELK), geo queries, vector search.
- **Not good at:** transactions across documents (no multi-document ACID), joins (only limited `nested`/`join`), strong read-after-write (NRT, Section 5), being the **primary database** for business records (keep MySQL as the truth, copy to ES).
- **Typical setup at work (MACK-DMS-like):** MySQL/Oracle holds the document metadata; a sync job (or Kafka, Day 16) indexes them into ES; the UI searches ES, then opens the record from the database by id.
- **Alternatives:** OpenSearch (the AWS fork of ES 7.10, almost the same API), Solr (also Lucene), PostgreSQL full-text search for small needs, Meilisearch/Typesense for simple product search (from memory).

## 3. The inverted index and analyzers (Section 3 of the output)
> **In one line:** at index time the analyzer turns text into terms and ES stores term → documents; at search time the query text goes through the **same** analyzer and ES looks the terms up.
>
> **Picture:** the index at the back of a textbook: "Chennai ... pages 3, 8".

**Dry run: build the inverted index by hand** for three titles with the standard analyzer:
1. Doc 1 `Safety Management Certificate` → tokens `safety`, `management`, `certificate`.
2. Doc 2 `Certificate of Registry` → `certificate`, `of`, `registry`.
3. Doc 3 `Crew List for Chennai port call` → `crew`, `list`, `for`, `chennai`, `port`, `call`.
4. Inverted index (sorted terms, each with a posting list): `call → [3]`, `certificate → [1, 2]`, `chennai → [3]`, `crew → [3]`, ... `safety → [1]`.
5. Query `match title "Certificate"`: analyse → `certificate` → posting list `[1, 2]` → hits 1 and 2. **No document was scanned.**
6. Query `safety AND certificate` → intersect `[1]` and `[1, 2]` → `[1]` (practice C1 builds exactly this).

**What each built-in analyzer did with one real MACK-DMS-style title** (real output):
```
  standard: ['dms', '1001', 'certificates', 'of', 'registry', 'm.v', 'chennai', 'star', 'são', 'paulo', '2026', '12', '09']
   english: ['dm', '1001', 'certif', 'registri', 'm.v', 'chennai', 'star', 'são', 'paulo', '2026', '12', '09']
   keyword: ['DMS-1001: Certificates of Registry, M.V. Chennai Star (São Paulo) 2026-12-09']
whitespace: ['DMS-1001:', 'Certificates', 'of', 'Registry,', 'M.V.', 'Chennai', 'Star', '(São', 'Paulo)', '2026-12-09']
    simple: ['dms', 'certificates', 'of', 'registry', 'm', 'v', 'chennai', 'star', 'são', 'paulo']
```
- **standard** (the default for `text`): Unicode word rules, lowercase, **no stemming, no stop words** (since ES 5). Note `DMS-1001` became two terms `dms` and `1001` (so a search for `DMS-1001` as a phrase works, but a `term` query for `dms-1001` finds nothing), and `M.V.` became `m.v`.
- **english:** adds stop words (`of` gone) and the Porter stemmer: `certificates` → `certif`, `registry` → `registri`, and **`dms` → `dm`** (a surprising stem: the stemmer thinks the `s` is a plural). Stems are not words; they only need to match each other.
- **keyword:** the whole string is **one term**, unchanged. For ids, codes, status values, exact filters, sorting and aggregations.
- **whitespace:** cuts only on spaces, keeps case and punctuation (`Registry,` with the comma). Rarely what you want for user text.
- **simple:** cuts on anything that is not a letter, lowercases; **numbers disappear** (`1001`, `2026` gone). A trap for document numbers.

**Custom analyzers you will build** (real output):
```
  folding: ['sao', 'paulo', 'unicode']           ← tokenizer standard + filters lowercase, asciifolding
edge_ngram: ['Ch', 'Che', 'Chen', 'Chenn']       ← edge_ngram tokenizer, min 2, max 5: the basis of search-as-you-type
     Tamil: ['சென்னை', 'துறைமுகம்', 'சான்றிதழ்']    ← standard analyzer on Tamil
```
- **asciifolding** removes accents so `Sao` finds `São`. Put it in **both** index and search analyzers (the default: the same analyzer is used for both).
- **edge_ngram** at **index time only** (set `search_analyzer` to `standard`), otherwise the query `chen` is also cut into `ch`, `che` and matches everything starting with `ch`. Note the real output kept capitals: the tokenizer alone doesn't lowercase; add the `lowercase` filter. Practice C2 builds this analyzer and was compared with the real `_analyze` on 1,000 inputs.
- **Tamil caveats:** the standard tokenizer keeps Tamil words whole, **including combining vowel signs** (real: `கொச்சி-துறைமுகம் 2026` → `கொச்சி`, `துறைமுகம்`, `2026`, Section 14), and lowercasing does nothing to Tamil. But there is **no built-in Tamil stemmer** in ES (from memory: the built-in language analyzers include Hindi, Bengali and others, not Tamil), so `சான்றிதழ்` (certificate) and `சான்றிதழ்கள்` (certificates) are **different terms**. Options: an n-gram sub-field, a synonym list, or the **ICU plugin** (`analysis-icu`: better Unicode segmentation and normalisation). On this box ICU was **not installed** and the real error was `failed to find global tokenizer under [icu_tokenizer]` (Section 14); installing it is `bin/elasticsearch-plugin install analysis-icu` on every node plus a restart (from memory). Transliterated search (`chennai` finding `சென்னை`) needs a synonym list or a separate transliterated field; no analyzer does that for you.
- **Test any analyzer** with `GET /_analyze` or `GET /my-index/_analyze?field=title` before you rely on it. This is the number-one debugging step for "why didn't it match?".

**A custom analyzer in the mapping** (the shape; the lab's `xc-bm25` index uses a smaller one):
```json
PUT /dms-docs-v3
{ "settings": { "analysis": {
    "filter":   { "dms_syn": { "type": "synonym_graph", "synonyms": ["cert, certificate", "mv, motor vessel"] } },
    "analyzer": { "dms_text":  { "type": "custom", "tokenizer": "standard", "filter": ["lowercase", "asciifolding"] },
                  "dms_query": { "type": "custom", "tokenizer": "standard", "filter": ["lowercase", "asciifolding", "dms_syn"] } } } },
  "mappings": { "properties": { "title": { "type": "text", "analyzer": "dms_text", "search_analyzer": "dms_query" } } } }
```
Synonyms at **search time** (`synonym_graph` in the search analyzer) can be changed by reloading the analyzer without reindexing; synonyms at index time need a reindex (from memory).

## 4. Mappings: dynamic, explicit, strict (Section 4 of the output)
> **In one line:** a mapping decides how each field is indexed; ES guesses one if you don't give it, the guess is often wrong, and **you can't change a field's type later** without reindexing.
>
> **Picture:** the shelves of the library are built the first time a book of that kind arrives; rebuilding a shelf means moving every book.

**What dynamic mapping guessed** from one document (real):
```
  code: text + keyword (keyword, ignore_above 256)      ← "0042" became TEXT, not a number (good, keeps the leading zeros)
  docId: text + keyword (keyword, ignore_above 256)
  issued: date                                          ← "2026-12-01" detected as a date
  ok: boolean
  score: float                                          ← 4.5 became float (not double)
  size: long                                            ← 12 became long
  tags: text + keyword (keyword, ignore_above 256)      ← an array is just more values of the same field
  vessel: text + keyword (keyword, ignore_above 256)
```
- Every string got **two** indexings: `text` (analysed, for full-text) and a **multi-field** `.keyword` (exact, for filters/sort/aggregations), and strings longer than 256 characters are **not indexed** in `.keyword` (`ignore_above`). This doubles the index for every string: in production **write the mapping yourself**.

**Then I sent wrong types** (real):
```
  rejected {'size': 'twelve'} -> 400 document_parsing_exception: ... failed to parse field [size] of type [long] ...
  rejected {'issued': 'last week'} -> 400 document_parsing_exception: ... failed to parse field [issued] of type [date] ...
  accepted {'size': 12.7}
  size after 12.7 was accepted: long (the field stays long)
  hits for size >= 12.5: 0 | for size == 12: ['1', '4'] | _source of doc 4: {'size': 12.7}
  change size to keyword -> 400 illegal_argument_exception: mapper [size] cannot be changed from type [long] to [keyword]
  strict index, unknown field -> 400 strict_dynamic_mapping_exception: ... dynamic introduction of [colour] within [_doc] is not allowed
```
- **The silent trap:** `12.7` into a `long` field was **accepted** and **indexed as 12** (truncated), while `_source` still shows 12.7. So `size >= 12.5` finds nothing and `size == 12` finds it. What you see in the document is not what was indexed. Fix: map it as `scaled_float`/`double`, or set `"coerce": false` to reject it (from memory).
- **Types are fixed:** adding a new field is fine; changing an existing field's type is refused. The cure is a **new index + reindex + alias swap** (Section 11).
- **`dynamic: strict`** rejects unknown fields (good for a contract like MACK-DMS metadata); `dynamic: false` keeps them in `_source` but doesn't index them; `runtime` makes them runtime fields (from memory).
- **The core field types:** `text` (full-text), `keyword` (exact, sortable), `long`/`integer`/`short`/`byte`/`double`/`float`/`scaled_float`, `date` (stored as epoch milliseconds in UTC), `boolean`, `ip`, `geo_point`, `object` (flattened into `a.b` fields), `nested` (each array element kept as its own hidden document, so `{name, rank}` pairs don't mix), `flattened`, `dense_vector` (for vector search, Day 7).
- **The `object` array trap (from memory, a classic interview question):** `crew: [{name: "Ravi", rank: "Master"}, {name: "Arun", rank: "Cook"}]` as `object` is stored as `crew.name: [Ravi, Arun]`, `crew.rank: [Master, Cook]`, so `name = Ravi AND rank = Cook` **matches**. Map `crew` as `nested` and use a `nested` query.
- **Mapping explosion:** dynamic mapping on user-supplied keys (like a map of custom attributes) creates thousands of fields; the default limit `index.mapping.total_fields.limit` is 1,000 (from memory). Use `flattened` or a key/value `nested` pattern.

## 5. Near real-time, versions and bulk (Section 5 of the output)
> **In one line:** a write is **durable** when ES says OK (it's in the translog), but **searchable** only after the next refresh; `GET` by id sees it at once.
>
> **Picture:** a letter handed to the post office is safe, but it appears in the "received" list only when the clerk updates the board every second.

Real output (the index had `refresh_interval: -1`, refresh switched off, so I control it):
```
indexed: result created | _version 1 | _seq_no 0 | _primary_term 1
search before refresh: 0 hits | GET by id: True
search after refresh: 1 hit
update with the right if_seq_no: result updated | _seq_no 1
update with the OLD if_seq_no -> 409 version_conflict_engine_exception: [d1]: version conflict, required seqNo [0], primary term [1]
bulk of 4: ok 2 | failed: [('b1', 409, 'version_conflict_engine_exception'), ('zz', 404, 'document_missing_exception')]
```
**Dry run of the write path:**
1. The client sends the document to any node (the **coordinating node**).
2. It computes the shard (Section 10) and forwards to the node holding the **primary** of that shard.
3. The primary writes it to an in-memory buffer **and the translog** (a write-ahead log on disk, fsynced per request by default), then sends it to every in-sync replica.
4. When the replicas confirm, the client gets `201 created`. **Durable now.**
5. Up to 1 s later a **refresh** turns the buffer into a new searchable segment. **Searchable now.**
6. Later, a **flush** does a Lucene commit and trims the translog; **merges** combine small segments in the background.

- **`GET /index/_doc/id` is real-time** (it reads the latest version, refreshing if needed), search is not. Tests that index then immediately search are flaky for this reason: use `refresh=wait_for` on the write in tests (or `refresh=true`, which is expensive in production).
- **Optimistic concurrency:** every write gets a **`_seq_no`** and **`_primary_term`**. Send them back as `if_seq_no` / `if_primary_term`; if someone else wrote in between, you get **409** instead of silently overwriting. (The old `version` parameter is for external versions.) Same idea as JPA `@Version`.
- **Bulk:** one HTTP request with many actions (`index`, `create`, `update`, `delete`) in **NDJSON** (one JSON per line, and the body **must end with a newline**: the Java lab got `400 illegal_argument_exception` without it). **A bulk request is not a transaction:** above, 2 actions succeeded and 2 failed (`create` on an existing id → 409, `update` of a missing doc → 404), and the HTTP status was still 200. **Always check `errors: true` and each item's status.** Production bulk loaders that ignore item errors lose data silently.
- **Fast bulk loading checklist:** batches of about 5–15 MB (measure), several parallel clients, `refresh_interval: -1` and `number_of_replicas: 0` during the initial load, then set them back (from memory; measure on your own hardware). Retry 429 (`es_rejected_execution_exception`: the write queue is full) with backoff.

## 6. The query DSL (Section 6 of the output)
> **In one line:** **`match`** analyses your text and searches `text` fields; **`term`** looks up the exact term and belongs on `keyword`, numbers and dates; **`bool`** combines clauses.
>
> **Picture:** `match` is asking the librarian "books about certificates"; `term` is reading the exact label on the shelf.

The 8 test documents (title, type, vessel, issued, pages): 1 `Safety Management Certificate` CERT Chennai Star, 2 `Certificate of Registry` CERT Kaveri, 3 `Crew List for Chennai port call` LOG, 4 `International Load Line Certificate` CERT Nilgiri, 5 `Oil Record Book Part I` LOG, 6 `Safety Equipment Survey report` SURVEY, 7 `certificate of class` CERT Nilgiri, 8 `Port State Control inspection, Chennai` SURVEY. Real output:
```
match title 'certificate': [('1', 0.7802), ('2', 0.7802), ('7', 0.7802), ('4', 0.7018)]
term title 'Certificate' (text field, not analysed at query time): []
term title 'certificate' (lowercase, as indexed): ['1', '2', '7', '4']
term title.raw 'Certificate of Registry' (exact keyword): ['2']
match_phrase 'safety certificate': [] | 'safety management certificate': ['1']
match operator and 'safety certificate': ['1']
fuzzy 'certficate' (a typo): ['1', '2', '7', '4']
prefix vessel MV K: ['2', '5', '8'] | wildcard title *ertif*: ['1', '2', '4', '7']
bool must+filter+must_not+should: [('1', 1.7247), ('4', 0.7018)]
only filter (no scoring): [('3', 0.0), ('5', 0.0)]
highlight: [['Port State Control inspection, <em>Chennai</em>'], ['Crew List for <em>Chennai</em> port call']]
```
- **The most common ES bug in the world:** `term` on a `text` field with capitals → **0 hits**, because the index holds `certificate` (lowercased) and `term` does not analyse `Certificate`. Use `match` on `text`, `term` on `keyword`.
- **`match`** = analyse, then an OR of the terms (default `operator: or`); `operator: and` requires all terms; `minimum_should_match: "75%"` is in between.
- **`match_phrase`** needs the terms **next to each other in order** (positions are stored); `safety certificate` doesn't match `Safety Management Certificate` (a word in between) unless you add `slop: 1`.
- **`fuzzy` / `fuzziness: AUTO`:** allows edits (practice C3: AUTO = 0 edits for 1–2 letters, 1 for 3–5, 2 for 6+; a transposition counts as one edit). `certficate` (one letter missing) still found all four. Practice C3 matched the real fuzzy query on 1,000 inputs.
- **`prefix` on keyword** `MV K` found the Kaveri docs. **`wildcard` with a leading `*`** works but must walk the whole term dictionary: slow on big indices (Section 12 shows it rewritten to a constant-score query). For "contains" search use n-grams or the `wildcard` field type (from memory).
- **`bool`:**
  - `must`: must match **and scores**.
  - `filter`: must match, **no score**, cacheable. Put every yes/no condition here (type, dates, status, tenant).
  - `should`: optional; **adds score** if it matches (when there is a `must`/`filter`). With no `must`/`filter`, at least one `should` must match.
  - `must_not`: excluded, no score.
  - Real: `must` certificate + `filter` CERT and issued ≥ 2026-10-01 + `must_not` Kaveri + `should` Chennai Star → doc 1 got 0.7802 + 0.9445 (the should bonus) = **1.7247**, doc 4 kept 0.7018. Doc 2 (Kaveri) and doc 7 (September) were removed.
  - **Only filters → every score is 0.0** (the real output). Sort by a field instead.
- **Highlight** returns the matching fragments with `<em>` tags; escape the rest of the text before putting it in HTML (Day 19, XSS).
- **Other queries to know:** `multi_match` (one text over several fields, with `^3` boosts like `title^3`), `query_string` / `simple_query_string` (user syntax `"a b" -c`; prefer `simple_query_string` because the other throws on bad syntax), `range`, `exists`, `terms` (any of a list), `ids`, `nested`, `function_score` (boost by recency or popularity), `knn` (vectors).

## 7. Relevance: BM25 with the explain API (Section 7 of the output)
> **In one line:** score = **how rare the word is** (idf) × **how often it appears in this field, adjusted for field length** (tf), summed over the query words.
>
> **Picture:** finding "chennai" in a 3-word title is strong evidence; finding "the" in a 300-page book is not.

The real `explain` for doc 2 (`Certificate of Registry`) and the query `certificate`:
```
0.780193 weight(title:certificate in 1) [PerFieldSimilarity], result of:
  0.780193 score(freq=1.0), computed as boost * idf * tf from:
    2.2 boost
    0.693147 idf, computed as log(1 + (N - n + 0.5) / (n + 0.5)) from:
      4 n, number of documents containing term
      8 N, total number of documents with field
    0.511628 tf, computed as freq / (freq + k1 * (1 - b + b * dl / avgdl)) from:
      1.0 freq, occurrences of term within document
      1.2 k1, term saturation parameter
      0.75 b, length normalization parameter
      3.0 dl, length of field
      4.125 avgdl, average length of field
```
**Dry run by hand:**
1. **idf:** N = 8 documents, n = 4 contain `certificate`. idf = ln(1 + (8 − 4 + 0.5) / (4 + 0.5)) = ln(1 + 4.5/4.5) = ln 2 = **0.693147**.
2. **tf:** freq = 1, dl = 3 words, avgdl = 33/8 = 4.125. Length part: 1 − 0.75 + 0.75 × 3/4.125 = 0.25 + 0.545455 = 0.795455. Times k1: 1.2 × 0.795455 = 0.954545. tf = 1 / (1 + 0.954545) = **0.511628**.
3. **boost 2.2:** this is **k1 + 1** = 2.2. Lucene's own BM25 dropped that constant factor; Elasticsearch keeps it for backward compatibility (its "legacy BM25" factor; MiniES reproduces it), so ES scores are 2.2 × Lucene's.
4. Score = 2.2 × 0.693147 × 0.511628 = **0.780193**. Docs 1 and 7 also have 3 words → same score. Doc 4 has 5 words → dl/avgdl bigger → **0.7018**, lower.
- **k1 = 1.2** controls saturation (the 2nd and 3rd occurrence add less and less), **b = 0.75** controls length normalisation (b = 0: length ignored). Both can be set per field with a custom `similarity`.
- **Field length is stored in one byte**, so long fields are rounded (real MiniES output: length 100 → read back as **96**, 150 → 144, 1000 → 984; up to 40 exact). That's why two documents of slightly different length can get identical scores. `xcheck.py` reproduced 19,700 real scores bit-exactly only after copying this encoding.
- **Why scores differ between shards** (real, 14 docs in 3 shards, query `cert`):
```
query_then_fetch: one-word doc 0: [1.0286] | the 5 two-word docs: [0.61, 0.61, 0.61, 0.7583, 0.7583]
dfs_query_then_fetch: one-word doc 0: [0.9371] | the 5 two-word docs: [0.7005, 0.7005, 0.7005, 0.7005, 0.7005]
```
  The five 2-word docs are identical in shape but got **two different scores**: each shard computes idf from **its own** documents (`query_then_fetch`, the default). With `dfs_query_then_fetch` ES first collects global term statistics, and all five are equal (0.7005). With lots of data per shard the difference becomes tiny; with small or uneven shards (and tests!) it surprises people. Replicas can also differ slightly (deleted documents not yet merged), so the same query can rank differently on primary and replica; `preference=<user id>` keeps one user on the same copies (from memory).
- **`explain: true`** on a search (or `GET /index/_explain/id`) prints this tree for each hit: the answer to "why is this document first?".

## 8. Aggregations (Section 8 of the output)
> **In one line:** aggregations are `GROUP BY` over the documents matching the query, computed in the same request.
>
> **Picture:** the filter panel on a shopping site that shows "Brand: Samsung (42)".

Real output:
```
terms type + sum pages: [('CERT', 4, 24.0), ('LOG', 2, 41.0), ('SURVEY', 2, 34.0)]
per month: [('2026-09', 1), ('2026-10', 1), ('2026-11', 1), ('2026-12', 5)]
distinct vessels (cardinality, approximate): 3 | avg pages: 12.375 | docs with >= 10 pages: 3
terms agg on a text field -> illegal_argument_exception: Fielddata is disabled on [title] in [dms-docs-v1]. Text fields are not optimised for operations that require per-document field data like aggregations
```
- **Bucket aggregations** make groups (`terms`, `date_histogram`, `range`, `filter`, `histogram`); **metric aggregations** compute numbers (`sum`, `avg`, `min`, `max`, `cardinality`, `percentiles`, `top_hits`); they nest (sum of pages **per** type above). **Pipeline aggregations** work on other aggregations' output (`derivative`, `bucket_sort`).
- **Aggregate on `keyword`, numbers and dates** (they have doc values). On `text` the real error says fielddata is disabled: use the `.keyword` sub-field. Turning on `fielddata` for a text field loads every term into the heap: a famous way to crash a node.
- **`size: 0`** when you only need the aggregations (no hits fetched).
- **`terms` can be inexact on multiple shards:** each shard sends only its top `shard_size` terms (default `size × 1.5 + 10`), the coordinator adds them up. A term that is second on every shard but never in any shard's top list can be missing or undercounted. Practice C5 builds the case (`cert=40 WRONG (true top: survey=64)`). ES reports `doc_count_error_upper_bound`; raise `shard_size`, or use one shard, or a `composite` aggregation to page through **all** buckets exactly.
- **`cardinality` is approximate** (HyperLogLog++), exact below `precision_threshold` (default 3,000, from memory). Fine for dashboards, not for billing.
- **`date_histogram` and time zones:** dates are stored in UTC; daily buckets are UTC days unless you pass `time_zone: "+05:30"` (or `Asia/Kolkata`). An IST user at 1 AM on 9 Dec sees their document counted on 8 Dec without it. Practice C6 builds this and matched the real `date_histogram` on 1,000 inputs.

## 9. Pagination (Section 9 of the output)
> **In one line:** `from`/`size` is fine for the first pages; for deep pages or exports use **`search_after` with a point in time**.
>
> **Picture:** to show page 1,000 with from/size, every shard must line up its best 10,010 results and the coordinator must sort them all; search_after just says "continue after this one".

Real output:
```
from 10000 -> Result window is too large, from + size must be less than or equal to: [10000] but was [10010]. See the scroll api for a
search_after + PIT, 3 per page, newest first: [['8', '6', '5'], ['3', '2', '1'], ['4', '7']]
```
- **`index.max_result_window` = 10,000** by default: `from + size` above it is rejected. Raising it moves the problem to the heap. Cost of page p with from/size: each of S shards collects `from + size` hits, the coordinator sorts `S × (from + size)` (practice C4: 3 shards, page 3 of 2 per page → 18 hits sorted).
- **`search_after`:** sort by something unique (here `issued desc` plus the PIT tiebreaker `_shard_doc`), pass the last hit's `sort` values to get the next page. Cost is the same for every page. You can't jump to page 57 (fine for "load more" and exports).
- **PIT (point in time):** `POST /index/_pit?keep_alive=1m` returns an id; searches with `pit` see the index **as it was**, so pages don't skip or repeat documents while new data arrives. **Close it** when done (it holds old segments open).
- **`scroll`:** the older way to export everything; still works, but the docs now recommend `search_after` + PIT (from memory).
- **UI design answer:** show "page 1..10" with from/size, and say "refine your search" beyond that (Google does the same).

## 10. Shards, replicas, routing and cluster health (Sections 1, 2 and 10 of the output)
> **In one line:** an index is split into **primary shards** (fixed at creation), each copied to **replicas** on other nodes; a document goes to `shard = hash(_routing) mod number_of_primary_shards`, where `_routing` defaults to `_id`.
>
> **Picture:** a big library split across 3 buildings, with a photocopy of every section kept in a different building.

Real output:
```
status green | nodes 3 | data nodes 3
roles of n1: {'name': 'n1', 'node.role': 'cdfhilmrstw'}
dms-docs (3 primaries, 1 replica): [('0', 'p', 'STARTED'), ('0', 'r', 'STARTED'), ('1', 'p', 'STARTED'), ('1', 'r', 'STARTED'), ('2', 'p', 'STARTED'), ('2', 'r', 'STARTED')]
index with 3 replicas on 3 nodes: status yellow | active shards 3 | unassigned 1
why: no - ['same_shard']
6 docs with routing MV-Kaveri: shards searched 1 | hits 6 | on shard ['1']
GET d0 without its routing: False | with routing: True
routing_num_shards in the metadata: 768 (9.x indices route with floorMod(hash, 3) anyway; see Section 13)
```
- **Node roles** `cdfhilmrstw`: every role on every node (fine for a lab). In production: 3 dedicated **master-eligible** nodes (m), data nodes (d, or tiered `h`ot/`w`arm/`c`old/`f`rozen), maybe coordinating-only nodes (from memory).
- **Health colours:**
  - **green:** every primary and every replica is assigned.
  - **yellow:** all **primaries** assigned, some **replicas** not. Searches and writes work; you have less redundancy. Real: 1 primary + 3 replicas need 4 nodes; with 3 nodes one replica stays unassigned, and `allocation_explain` says decider **`same_shard`**: ES never puts two copies of a shard on one node. The classic single-node yellow (every index with `number_of_replicas: 1` on a 1-node dev cluster) is the same thing: harmless on a laptop, set replicas to 0 there.
  - **red:** at least one **primary** is unassigned: some data is unavailable. Section 15 shows a real red index.
- **The 3-step triage for yellow/red** (from the real APIs used here): `GET _cluster/health?level=indices` (which index), `GET _cat/shards?v&h=index,shard,prirep,state,unassigned.reason` (which shard and why), `GET _cluster/allocation/explain` (the decider that says no: disk watermark, same_shard, a filter, a missing node). Common causes: a node down, **disk above the high watermark (90% by default, from memory)**, an allocation filter, too many shards per node.
- **Routing:** `shard = floorMod(murmur3(_routing), number_of_primary_shards)`. `MiniES` computes Murmur3 over the **UTF-16** bytes of the string (not UTF-8: Tamil and emoji ids hash differently than you might think) and matched the real `_shard` for **15,000 placements, 0 differ**, across 1, 2, 3, 5 and 7 shards. On this 9.6.0 cluster plain `floorMod(hash, shards)` matched every placement even though the metadata shows `routing_num_shards: 768` (which older versions used for the split API with a "routing factor"); treat the exact formula as version-specific.
- **Custom routing** (`routing=MV-Kaveri`): all 6 docs landed on **one shard**, and a search with the same routing touched **1 shard** instead of 3. Great for "per-tenant" or "per-vessel" data. Costs: you must send the routing on **every** GET/update/delete (the real `GET d0` without routing → not found), and one huge tenant makes a **hot shard**.
- **Why primaries are fixed:** the formula uses the shard count, so changing it would move every document. To change: `_split` (multiply), `_shrink` (divide) or reindex into a new index.

## 11. Reindex behind an alias (Section 11 of the output)
> **In one line:** never let the application use the real index name; point an **alias** at it, so a mapping change is "create v2, reindex, swap the alias atomically".
>
> **Picture:** customers write to "the post office box", not to a specific building; when you move buildings you change only the sign.

Real output:
```
reindex: total 8 | created 8 | failures []
v1 match 'certificates': []                                          ← v1 uses the standard analyzer: 'certificates' ≠ 'certificate'
after the atomic alias swap, v2 (english analyzer, stemming) match 'certificates': ['2', '7', '1', '4']
alias now points to: ['dms-docs-v2']
```
**Steps (the production runbook):**
1. Create `dms-docs-v2` with the new mapping (here: the `english` analyzer).
2. `POST _reindex {source: v1, dest: v2}` (for big indices: `wait_for_completion=false` and poll the task; `slices=auto` to parallelise).
3. Catch up writes that arrived during the reindex: dual-write from the application, or re-run the sync from your database for the changed window (ES doesn't do this for you).
4. `POST _aliases` with `remove v1` + `add v2` **in one request**: atomic, no moment with zero indices.
5. Keep v1 for a while for rollback, then delete it.

## 12. Slow queries: profile and the slow log (Sections 12 and 13 of the output)
> **In one line:** `profile: true` shows which Lucene queries ran and where time went; the **slow log** records queries above a threshold in production.
>
> **Picture:** profile is the stopwatch you hold for one run; the slow log is a speed camera that is always on.

Real output (5,000 documents):
```
=== 12. Profile API: what Lucene really ran ===
ConstantScoreQuery: ConstantScore((#type:CERT #IndexOrDocValuesQuery(indexQuery=pages:[10 TO 2147483647], dvQu
  BooleanQuery: (#type:CERT #IndexOrDocValuesQuery(indexQuery=pages:[10 TO 2147483647], dvQuery=pages:[10 
    TermQuery: type:CERT
    IndexOrDocValuesQuery: IndexOrDocValuesQuery(indexQuery=pages:[10 TO 2147483647], dvQuery=pages:[10 TO 2147483647
    TermQuery: title:safety
    TermQuery: title:certificate
hits 1333 | breakdown keys include: ['advance', 'build_scorer', 'compute_max_score', 'count_weight', 'create_weight', 'into_bit_set', 'match', 'next_doc']
leading-wildcard query is rewritten to: ConstantScoreQuery | hits 5000

=== 13. The search slow log (threshold 0ms so every query is logged) ===
slow log lines added by our query: 1 | fields: ['elasticsearch.slowlog.message', 'elasticsearch.slowlog.search_type', 'elasticsearch.slowlog.source', 'elasticsearch.slowlog.stats', 'elasticsearch.slowlog.took', 'elasticsearch.slowlog.took_millis']
```
- My `bool` with a `must` match and two filters was rewritten into Lucene queries: `TermQuery type:CERT`, an **`IndexOrDocValuesQuery`** for the range (Lucene picks either the points index or doc values per segment, whichever is cheaper), and one `TermQuery` per analysed word. The breakdown gives nanoseconds per phase (`create_weight`, `build_scorer`, `next_doc`, `advance`, `match`, `score`); I didn't paste the timings because they change on every run.
- The leading wildcard `*tif*` became a constant-score query that matched all 5,000 docs: it walked the whole term dictionary. On millions of terms that's the slow query you're looking for.
- **The slow log** (`index.search.slowlog.threshold.query.warn: 2s`, `info: 1s` ...) writes JSON lines to `<cluster>_index_search_slowlog.json` with `took`, the query `source` and stats. I set the threshold to 0 ms to force one line, then removed the setting.
- **The usual slow-query causes:** leading wildcards / regex, `query_string` with many terms, deep pagination, big `terms` aggregations on high-cardinality fields, `script` queries, scoring when a filter would do, too many small shards (each costs a thread), heavy `nested`, missing `size: 0` on aggregation-only requests, `fielddata` on text, a cold cache after a restart.
- **Also check:** `GET _nodes/hot_threads`, `GET _cat/thread_pool/search?v` (rejections), `GET _tasks?actions=*search*&detailed` (and cancel a runaway task), and the `_cat/indices` sizes.

## 13. The lab: MiniES (JDK only)
> **In one line:** about 80 lines that reproduce the two formulas you can't see from outside: which shard a document goes to, and the BM25 score.
>
> **Picture:** taking the lid off the calculator to see the circuit.

**Built-in APIs used inside, and what they do:**
- `String.getBytes(StandardCharsets.UTF_16LE)`: encodes each `char` (UTF-16 code unit) as 2 bytes, low byte first. O(n) time and space. ES hashes the routing string this way.
- `Integer.rotateLeft(x, r)`: `(x << r) | (x >>> (32 - r))`, O(1). The Murmur3 mixing step.
- `Math.floorMod(h, n)`: like `%` but never negative: `((h % n) + n) % n`. O(1). A negative hash with `%` would give a negative shard number.
- `TreeMap` / `HashMap.merge`: the postings and the score accumulation, O(log n) / O(1) average per call.
- **Float arithmetic on purpose:** Lucene computes in `float` (32-bit); doing it in `double` gives scores that differ in the last digits. Bit-exact matching needed `float` in the same order of operations.

```java
import java.nio.charset.StandardCharsets;
import java.util.*;

// MiniES: two things Elasticsearch does inside, on the JDK only.
//  1. shardFor(_id or routing, shards): murmur3 x86 32-bit over the UTF-16 code units, then floorMod (indices created on 9.x)
//  2. an inverted index with Lucene's BM25 (k1 = 1.2, b = 0.75, Elasticsearch's (k1 + 1) boost, document lengths stored in ONE byte)
public class MiniES {
    // ---------- 1. routing ----------
    static int murmur3x86(byte[] d) {
        final int c1 = 0xcc9e2d51, c2 = 0x1b873593; int h = 0, n = d.length, i = 0;
        for (; i + 4 <= n; i += 4) {
            int k = (d[i] & 0xff) | (d[i + 1] & 0xff) << 8 | (d[i + 2] & 0xff) << 16 | (d[i + 3] & 0xff) << 24;   // little-endian
            k *= c1; k = Integer.rotateLeft(k, 15); k *= c2; h ^= k; h = Integer.rotateLeft(h, 13); h = h * 5 + 0xe6546b64;
        }
        int k = 0;
        for (int j = n - 1; j >= i; j--) k = (k << 8) | (d[j] & 0xff);
        if (n > i) { k *= c1; k = Integer.rotateLeft(k, 15); k *= c2; h ^= k; }
        h ^= n; h ^= h >>> 16; h *= 0x85ebca6b; h ^= h >>> 13; h *= 0xc2b2ae35; h ^= h >>> 16;
        return h;
    }
    static int routingHash(String routing) {                    // each char -> 2 bytes, low byte first (NOT UTF-8)
        byte[] b = new byte[routing.length() * 2];
        for (int i = 0; i < routing.length(); i++) { char c = routing.charAt(i); b[2 * i] = (byte) c; b[2 * i + 1] = (byte) (c >>> 8); }
        return murmur3x86(b);
    }
    static int shardFor(String routing, int shards) { return Math.floorMod(routingHash(routing), shards); }

    // ---------- 2. BM25 ----------
    // Lucene's SmallFloat.intToByte4 / byte4ToInt: lengths 0-23 exact, then 4 significant bits (so 150 is stored as 144)
    static int longToInt4(long i) { int bits = 64 - Long.numberOfLeadingZeros(i); if (bits < 4) return (int) i; int sh = bits - 4; return (int) ((i >>> sh) & 7) | (sh + 1) << 3; }
    static long int4ToLong(int i) { long bits = i & 7; int sh = (i >>> 3) - 1; return sh == -1 ? bits : (bits | 8) << sh; }
    static final int FREE = 255 - longToInt4(Integer.MAX_VALUE);           // 24
    static int encodeLength(int len) { return len < FREE ? len : FREE + longToInt4(len - FREE); }
    static int decodeLength(int b) { return b < FREE ? b : (int) (FREE + int4ToLong(b - FREE)); }

    final List<List<String>> docs = new ArrayList<>();
    final Map<String, Map<Integer, Integer>> postings = new HashMap<>();   // term -> (doc -> term frequency)
    long totalTerms;
    void add(String text) {
        List<String> toks = new ArrayList<>();
        for (String t : text.split("\\s+")) if (!t.isEmpty()) toks.add(t.toLowerCase(Locale.ROOT));   // whitespace tokenizer + lowercase filter
        int id = docs.size(); docs.add(toks); totalTerms += toks.size();
        for (String t : toks) postings.computeIfAbsent(t, x -> new HashMap<>()).merge(id, 1, Integer::sum);
    }
    // match query, OR of the query's tokens
    // returns "id:score" sorted by score desc, then doc id
    List<String> search(String q, int size) {
        int n = docs.size(); float k1 = 1.2f, b = 0.75f, avgdl = (float) (totalTerms / (double) n);
        float[] cache = new float[256];
        for (int i = 0; i < 256; i++) cache[i] = 1f / (k1 * ((1 - b) + b * decodeLength(i) / avgdl));
        Map<Integer, Double> score = new HashMap<>();
        Map<String, Integer> terms = new LinkedHashMap<>();                 // a repeated query term becomes ONE clause with boost = its count
        for (String t : q.toLowerCase(Locale.ROOT).split("\\s+")) terms.merge(t, 1, Integer::sum);
        for (var qt : terms.entrySet()) {
            Map<Integer, Integer> p = postings.get(qt.getKey()); if (p == null) continue;
            float idf = (float) Math.log(1 + (n - p.size() + 0.5D) / (p.size() + 0.5D));
            float w = (qt.getValue() * (1f + k1)) * idf;                     // boost x Elasticsearch's LegacyBM25 factor (1 + k1), then x idf
            for (var e : p.entrySet()) {
                float ni = cache[encodeLength(docs.get(e.getKey()).size())];
                float s = w - w / (1f + e.getValue() * ni);
                score.merge(e.getKey(), (double) s, Double::sum);             // clause scores summed as a double
            }
        }
        List<Map.Entry<Integer, Double>> hits = new ArrayList<>(score.entrySet());
        hits.sort((x, y) -> { int c = Float.compare(y.getValue().floatValue(), x.getValue().floatValue()); return c != 0 ? c : Integer.compare(x.getKey(), y.getKey()); });
        List<String> out = new ArrayList<>();
        for (var h : hits.subList(0, Math.min(size, hits.size()))) out.add(h.getKey() + ":" + h.getValue().floatValue());
        return out;
    }

    public static void main(String[] args) {
        for (String id : List.of("DMS-1001", "DMS-1002", "சென்னை", "🚢"))
            System.out.println("shard of _id " + id + " with 3 shards: " + shardFor(id, 3) + "  (hash " + routingHash(id) + ")");
        for (int len : List.of(5, 23, 24, 25, 40, 100, 150, 1000)) System.out.println("field length " + len + " is stored as byte " + encodeLength(len) + " and read back as " + decodeLength(encodeLength(len)));
        MiniES es = new MiniES();
        es.add("certificate of registry MV Chennai Star"); es.add("safety certificate"); es.add("crew list"); es.add("certificate certificate certificate of class for a very long survey report with many words");
        System.out.println("match 'certificate': " + es.search("certificate", 10));
        System.out.println("match 'safety certificate': " + es.search("safety certificate", 10));
    }
}
```
Real output (`java MiniES.java`):
```
shard of _id DMS-1001 with 3 shards: 1  (hash -1674308807)
shard of _id DMS-1002 with 3 shards: 1  (hash -720209516)
shard of _id சென்னை with 3 shards: 1  (hash -2051162168)
shard of _id 🚢 with 3 shards: 0  (hash 2057788380)
field length 5 is stored as byte 5 and read back as 5
field length 23 is stored as byte 23 and read back as 23
field length 24 is stored as byte 24 and read back as 24
field length 25 is stored as byte 25 and read back as 25
field length 40 is stored as byte 40 and read back as 40
field length 100 is stored as byte 57 and read back as 96
field length 150 is stored as byte 63 and read back as 144
field length 1000 is stored as byte 87 and read back as 984
match 'certificate': [1:0.49042803, 3:0.43593606, 0:0.35667494]
match 'safety certificate': [1:2.1458907, 3:0.43593606, 0:0.35667494]
```
- Doc 3 (`certificate` ×3 in a 14-word field) beats doc 0 (×1 in 6 words), but by much less than 3×: **tf saturation**. Doc 1 (`safety certificate`, 2 words) wins: short field.
- Same output on 6 runs (md5 `6d8cef7c`).

**The cross-check `xcheck.py`** (MiniES vs the real cluster vs an independent Python model):
```python
# Independent check of MiniES.java (JDK only) against the REAL Elasticsearch 9.6.0 cluster and a plain-Python model.
#  part 1: 3,000 _ids (ASCII, Tamil, accented, emoji) x 5 shard counts -> the shard (the real _shard of each hit, Python model, MiniES)
#  part 2: 300 documents, 2,000 match queries on one shard -> the hits, their BM25 scores and the top-10 order
# usage: python xcheck.py [damage] [seed]   ("damage" spoils every 100th MiniES answer: the check must count exactly those)
import sys, random, subprocess, os, struct, math
from elasticsearch import Elasticsearch, helpers
seed = int(sys.argv[2]) if len(sys.argv) > 2 else 2818; R = random.Random(seed); damage = len(sys.argv) > 1 and sys.argv[1] == 'damage'
HERE = os.path.dirname(os.path.abspath(__file__))

# ---- the plain-Python model (written separately from the Java; same rules) ----
M = 0xffffffff
def rot(x, r): return ((x << r) | (x >> (32 - r))) & M
def py_hash(s):
    d = s.encode('utf-16-le'); c1, c2 = 0xcc9e2d51, 0x1b873593; h = 0; n = len(d)
    for i in range(0, n - n % 4, 4):
        k = int.from_bytes(d[i:i + 4], 'little'); k = rot(k * c1 & M, 15) * c2 & M; h = (rot(h ^ k, 13) * 5 + 0xe6546b64) & M
    t = d[n - n % 4:]
    if t: k = int.from_bytes(t, 'little'); h ^= rot(k * c1 & M, 15) * c2 & M
    h ^= n; h ^= h >> 16; h = h * 0x85ebca6b & M; h ^= h >> 13; h = h * 0xc2b2ae35 & M; h ^= h >> 16
    return h - (1 << 32) if h >> 31 else h
def py_shard(s, n): return py_hash(s) % n          # Python's % is a floor modulo, like Math.floorMod
f32 = lambda x: struct.unpack('f', struct.pack('f', x))[0]
def l2i4(i):
    nb = i.bit_length()
    return i if nb < 4 else ((i >> (nb - 4)) & 7) | ((nb - 3) << 3)
def i4l(i): return (i & 7) if (i >> 3) == 0 else ((i & 7) | 8) << ((i >> 3) - 1)
FREE = 255 - l2i4(2**31 - 1)
enc = lambda n: n if n < FREE else FREE + l2i4(n - FREE)
dec = lambda b: b if b < FREE else FREE + i4l(b - FREE)
def py_search(docs, q, size):
    N = len(docs); avg = f32(sum(map(len, docs)) / N); k1, b = f32(1.2), f32(0.75)
    sc = {}
    toks = q.lower().split()
    for t in dict.fromkeys(toks):                    # Lucene merges repeated SHOULD clauses into one with boost = count
        has = [i for i, d in enumerate(docs) if t in d]
        if not has: continue
        idf = f32(math.log(1 + (N - len(has) + 0.5) / (len(has) + 0.5))); w = f32(f32(toks.count(t) * f32(1 + k1)) * idf)
        for i in has:
            ni = f32(1 / f32(k1 * f32(f32(1 - b) + f32(f32(b * dec(enc(len(docs[i])))) / avg))))
            sc[i] = sc.get(i, 0.0) + f32(w - f32(w / f32(1 + f32(docs[i].count(t) * ni))))
    top = sorted(sc.items(), key=lambda x: (-f32(x[1]), x[0]))[:size]
    return ' '.join(f'{i}:{f32(s)!r}' for i, s in top) or '-'

# ---- the inputs ----
ALPH = ['abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_', 'அஆஇஈஉஊஎஏகசடதநபமயரலவழளறன்ாிீுூெேை', 'éüñçàöÅØß', '🚢⚓🌊中文']
ids = set()
while len(ids) < 3000: ids.add(''.join(R.choice(R.choice(ALPH)) for _ in range(R.randint(1, 30))))
ids = sorted(ids); R.shuffle(ids); SHARDS = [1, 2, 3, 5, 7]
V = ['ship', 'cert', 'vessel', 'port', 'chennai', 'survey', 'log', 'class', 'flag', 'crew', 'safety', 'engine', 'Kochi', 'IMO']
docs = [[R.choice(V[:R.randint(2, len(V))]) for _ in range(R.choice([1, 2, 3, 5, 10, 23, 24, 25, 26, 40, 41, 100, 150, 300]))] for _ in range(300)]
queries = [' '.join(R.choice(V + ['missing', 'SHIP', 'Cert']) for _ in range(R.randint(1, 4))) for _ in range(2000)]

# ---- MiniES ----
lines = [f'S {n} {i.encode().hex()}' for n in SHARDS for i in ids] + ['D ' + ' '.join(d) for d in docs] + [f'Q 10 {q}' for q in queries]
subprocess.run(['javac', '-d', '/tmp/d18cls', 'MiniES.java', 'XRun.java'], cwd=HERE, check=True)
mk = subprocess.run(['java', '-cp', '/tmp/d18cls', 'XRun'], input='\n'.join(lines) + '\n', capture_output=True, text=True, check=True).stdout.split('\n')[:-1]
assert len(mk) == len(lines)
mk_s = mk[:len(SHARDS) * len(ids)]; mk_q = mk[len(SHARDS) * len(ids) + len(docs):]
if damage: mk_s = [x + '!' if i % 100 == 0 else x for i, x in enumerate(mk_s)]; mk_q = [x + '!' if i % 100 == 0 else x for i, x in enumerate(mk_q)]

# ---- the real cluster ----
es = Elasticsearch('http://127.0.0.1:9200')
real_s = []
for n in SHARDS:
    ix = f'xc-route-{n}'; es.options(ignore_status=404).indices.delete(index=ix)
    es.indices.create(index=ix, settings={'number_of_shards': n, 'number_of_replicas': 0})
    helpers.bulk(es, ({'_index': ix, '_id': i, '_source': {}} for i in ids), refresh=True)
    hits = es.search(index=ix, size=len(ids), explain=True, query={'match_all': {}})['hits']['hits']
    where = {h['_id']: h['_shard'].rsplit('[', 1)[1].rstrip(']') for h in hits}; real_s += [where[i] for i in ids]
    es.indices.delete(index=ix)
es.options(ignore_status=404).indices.delete(index='xc-bm25')
es.indices.create(index='xc-bm25', settings={'number_of_shards': 1, 'number_of_replicas': 0, 'analysis': {'analyzer': {'ws': {'type': 'custom', 'tokenizer': 'whitespace', 'filter': ['lowercase']}}}},
                  mappings={'properties': {'body': {'type': 'text', 'analyzer': 'ws'}}})
helpers.bulk(es, ({'_index': 'xc-bm25', '_id': str(i), '_source': {'body': ' '.join(d)}} for i, d in enumerate(docs)), refresh=True)
es.indices.forcemerge(index='xc-bm25', max_num_segments=1); es.indices.refresh(index='xc-bm25')
real_q = []
for q in queries:
    hits = es.search(index='xc-bm25', size=10, query={'match': {'body': q}})['hits']['hits']
    real_q.append(' '.join(f"{h['_id']}:{f32(h['_score'])!r}" for h in hits) or '-')
es.indices.delete(index='xc-bm25')
docs_l = [[t.lower() for t in d] for d in docs]; V_l = [v.lower() for v in V]
py_s = [str(py_shard(i, n)) for n in SHARDS for i in ids]; py_q = [py_search(docs_l, q, 10) for q in queries]

def cmp(name, a, b): print(f'{name}: {sum(x != y for x, y in zip(a, b))} differ (of {len(a)})')
def parse(x): return [] if x in ('-', '-!') else [(p.split(':')[0], f32(float(p.split(':')[1].rstrip('!')))) for p in x.split(' ')]
def cmp_q(name, a, b):
    ids_d = sum([i for i, _ in parse(x)] != [i for i, _ in parse(y)] or x.endswith('!') for x, y in zip(a, b))
    pairs = [(s, t) for x, y in zip(a, b) if [i for i, _ in parse(x)] == [i for i, _ in parse(y)] for (_, s), (_, t) in zip(parse(x), parse(y))]
    exact = sum(s == t for s, t in pairs); ulp = max((abs(s - t) / max(abs(t), 1e-30) for s, t in pairs), default=0)
    print(f'{name}: top-10 ids or order differ on {ids_d} of {len(a)} queries; {len(pairs)} scores compared, {exact} bit-exact, largest relative difference {ulp:.1e}')
print(f'seed {seed}: {len(ids)} ids ({sum(any(ord(c) > 127 for c in i) for i in ids)} non-ASCII, {sum(any(ord(c) > 0xffff for c in i) for i in ids)} with an emoji or other surrogate pair) x shards {SHARDS}; {len(docs)} docs, {len(queries)} queries')
cmp('routing MiniES vs REAL _shard', mk_s, real_s); cmp('routing Python model vs REAL _shard', py_s, real_s)
cmp_q('BM25 MiniES vs REAL', mk_q, real_q); cmp_q('BM25 Python model vs REAL', py_q, real_q); cmp_q('BM25 MiniES vs Python model', mk_q, py_q)
```
Real result (seed 2818, then the damage test, then seed 77):
```
seed 2818: 3000 ids (2973 non-ASCII, 2161 with an emoji or other surrogate pair) x shards [1, 2, 3, 5, 7]; 300 docs, 2000 queries
routing MiniES vs REAL _shard: 0 differ (of 15000)
routing Python model vs REAL _shard: 0 differ (of 15000)
BM25 MiniES vs REAL: top-10 ids or order differ on 0 of 2000 queries; 19700 scores compared, 19700 bit-exact, largest relative difference 0.0e+00
BM25 Python model vs REAL: top-10 ids or order differ on 0 of 2000 queries; 19700 scores compared, 19700 bit-exact, largest relative difference 0.0e+00
BM25 MiniES vs Python model: top-10 ids or order differ on 0 of 2000 queries; 19700 scores compared, 19700 bit-exact, largest relative difference 0.0e+00
--- damage (every 100th MiniES answer spoiled) ---
seed 2818: 3000 ids (2973 non-ASCII, 2161 with an emoji or other surrogate pair) x shards [1, 2, 3, 5, 7]; 300 docs, 2000 queries
routing MiniES vs REAL _shard: 150 differ (of 15000)
routing Python model vs REAL _shard: 0 differ (of 15000)
BM25 MiniES vs REAL: top-10 ids or order differ on 20 of 2000 queries; 19700 scores compared, 19700 bit-exact, largest relative difference 0.0e+00
BM25 Python model vs REAL: top-10 ids or order differ on 0 of 2000 queries; 19700 scores compared, 19700 bit-exact, largest relative difference 0.0e+00
BM25 MiniES vs Python model: top-10 ids or order differ on 20 of 2000 queries; 19700 scores compared, 19700 bit-exact, largest relative difference 0.0e+00
--- seed 77 ---
seed 77: 3000 ids (2967 non-ASCII, 2186 with an emoji or other surrogate pair) x shards [1, 2, 3, 5, 7]; 300 docs, 2000 queries
routing MiniES vs REAL _shard: 0 differ (of 15000)
routing Python model vs REAL _shard: 0 differ (of 15000)
BM25 MiniES vs REAL: top-10 ids or order differ on 0 of 2000 queries; 19750 scores compared, 19750 bit-exact, largest relative difference 0.0e+00
BM25 Python model vs REAL: top-10 ids or order differ on 0 of 2000 queries; 19750 scores compared, 19750 bit-exact, largest relative difference 0.0e+00
BM25 MiniES vs Python model: top-10 ids or order differ on 0 of 2000 queries; 19750 scores compared, 19750 bit-exact, largest relative difference 0.0e+00
```

## 14. The real-cluster lab (`cluster.sh` + `eslab.py` + `eslab2.py`)
```bash
#!/bin/bash
# start / stop a throwaway 3-node Elasticsearch 9.6.0 cluster for D18 on 127.0.0.1 (HTTP 9200-9202, transport 9300-9302), data under /tmp/d18e/nN
# security is switched OFF for this loopback-only lab (production: keep the default, security ON with TLS and passwords); ML off to save memory
set -e
B=/tmp/d18e; E=$B/elasticsearch-9.6.0
if [ "$1" = stop ]; then for n in 1 2 3; do [ -f $B/n$n/pid ] && kill $(cat $B/n$n/pid) 2>/dev/null || true; done; exit 0; fi
for n in 1 2 3; do
  D=$B/n$n; mkdir -p $D/data $D/logs; rm -rf $D/config; cp -r $E/config $D/config
  cat >> $D/config/elasticsearch.yml <<YML
cluster.name: d18
node.name: n$n
path.data: $D/data
path.logs: $D/logs
network.host: 127.0.0.1
http.port: 920$((n-1))
transport.port: 930$((n-1))
discovery.seed_hosts: ["127.0.0.1:9300", "127.0.0.1:9301", "127.0.0.1:9302"]
cluster.initial_master_nodes: ["n1", "n2", "n3"]
xpack.security.enabled: false
xpack.ml.enabled: false
YML
  ES_PATH_CONF=$D/config ES_JAVA_OPTS="-Xms512m -Xmx512m" $E/bin/elasticsearch -d -p $D/pid > $D/start.out 2>&1
done
for i in $(seq 1 120); do curl -s 127.0.0.1:9200/_cluster/health 2>/dev/null | grep -q '"number_of_nodes":3' && break; sleep 2; done
curl -s '127.0.0.1:9200/_cat/nodes?h=name,ip,node.role&s=name'
```
```python
# Dev Essentials Day 18 lab: a REAL 3-node Elasticsearch 9.6.0 cluster on 127.0.0.1 (security off, loopback only), driven with the
# official Python client elasticsearch 9.6.0. Everything printed is deterministic (fixed data, no timings, no node ids), so 6 runs give the same md5.
import time, json
from elasticsearch import Elasticsearch, helpers, ApiError, ConflictError, NotFoundError, BadRequestError
es = Elasticsearch('http://127.0.0.1:9200')
def sec(t): print(f'\n=== {t} ===')
def err(e): return f"{e.status_code} {e.body['error']['type']}: {e.body['error'].get('reason', '')[:150]}"
for ix in ['dms-docs', 'dms-docs-v1', 'dms-docs-v2', 'yellow', 'dyn', 'strict', 'nrt', 'idf', 'rt']: es.options(ignore_status=404).indices.delete(index=ix)
es.options(ignore_status=404).indices.delete_alias(index='*', name='dms')
def green(ix):
    es.cluster.health(index=ix, wait_for_status='green', timeout='60s')

sec('1. The cluster')
info = es.info(); print('version', info['version']['number'], '| lucene', info['version']['lucene_version'])
h = es.cluster.health(wait_for_nodes='3'); print('status', h['status'], '| nodes', h['number_of_nodes'], '| data nodes', h['number_of_data_nodes'])
print('roles of n1:', es.cat.nodes(h='name,node.role', s='name', format='json')[0])

sec('2. Shards and replicas, green and yellow')
es.indices.create(index='dms-docs', settings={'number_of_shards': 3, 'number_of_replicas': 1})
green('dms-docs')
sh = es.cat.shards(index='dms-docs', format='json', h='shard,prirep,state')
print('dms-docs (3 primaries, 1 replica):', sorted((s['shard'], s['prirep'], s['state']) for s in sh))
es.indices.create(index='yellow', settings={'number_of_shards': 1, 'number_of_replicas': 3})
time.sleep(2)
hy = es.cluster.health(index='yellow'); print('index with 3 replicas on 3 nodes: status', hy['status'], '| active shards', hy['active_shards'], '| unassigned', hy['unassigned_shards'])
ex = es.cluster.allocation_explain(index='yellow', shard=0, primary=False)
print('why:', ex['can_allocate'], '-', sorted({d['decider'] for n in ex['node_allocation_decisions'] for d in n['deciders']}))
es.indices.delete(index='yellow')

sec('3. Analysis: what goes into the inverted index')
text = 'DMS-1001: Certificates of Registry, M.V. Chennai Star (São Paulo) 2026-12-09'
for an in ['standard', 'english', 'keyword', 'whitespace', 'simple']:
    print(f'{an:>10}:', [t['token'] for t in es.indices.analyze(analyzer=an, text=text)['tokens']])
print('  folding:', [t['token'] for t in es.indices.analyze(tokenizer='standard', filter=['lowercase', 'asciifolding'], text='São Paulo Ünïcode')['tokens']])
print('edge_ngram:', [t['token'] for t in es.indices.analyze(tokenizer={'type': 'edge_ngram', 'min_gram': 2, 'max_gram': 5, 'token_chars': ['letter', 'digit']}, text='Chennai')['tokens']])
print('     Tamil:', [t['token'] for t in es.indices.analyze(analyzer='standard', text='சென்னை துறைமுகம் சான்றிதழ்')['tokens']])

sec('4. Mappings: dynamic, explicit, strict')
es.index(index='dyn', id='1', document={'docId': 'DMS-1001', 'vessel': 'MV Chennai Star', 'issued': '2026-12-01', 'size': 12, 'score': 4.5, 'ok': True, 'code': '0042', 'tags': ['cert', 'flag']})
m = es.indices.get_mapping(index='dyn')['dyn']['mappings']['properties']
for f in sorted(m): print(f'  {f}: {m[f]["type"]}' + (f' + {list(m[f]["fields"])[0]} ({m[f]["fields"]["keyword"]["type"]}, ignore_above {m[f]["fields"]["keyword"]["ignore_above"]})' if 'fields' in m[f] else ''))
for n, doc in enumerate([{'size': 'twelve'}, {'issued': 'last week'}, {'size': 12.7}], 2):
    try: es.index(index='dyn', id=str(n), document=doc); print('  accepted', doc)
    except BadRequestError as e: print('  rejected', doc, '->', err(e))
print('  size after 12.7 was accepted:', es.indices.get_mapping(index='dyn')['dyn']['mappings']['properties']['size']['type'], '(the field stays long)')
es.indices.refresh(index='dyn')
print('  hits for size >= 12.5:', es.search(index='dyn', query={'range': {'size': {'gte': 12.5}}})['hits']['total']['value'], '| for size == 12:', sorted(h['_id'] for h in es.search(index='dyn', query={'term': {'size': 12}})['hits']['hits']), '| _source of doc 4:', es.get(index='dyn', id='4')['_source'])
try: es.indices.put_mapping(index='dyn', properties={'size': {'type': 'keyword'}})
except BadRequestError as e: print('  change size to keyword ->', err(e))
es.indices.create(index='strict', mappings={'dynamic': 'strict', 'properties': {'docId': {'type': 'keyword'}, 'title': {'type': 'text'}}})
try: es.index(index='strict', document={'docId': 'X', 'title': 'ok', 'colour': 'red'})
except BadRequestError as e: print('  strict index, unknown field ->', err(e))

sec('5. Near real-time, versions, bulk')
es.indices.create(index='nrt', settings={'refresh_interval': '-1', 'number_of_shards': 1, 'number_of_replicas': 0})
r = es.index(index='nrt', id='d1', document={'title': 'safety certificate'})
print('indexed: result', r['result'], '| _version', r['_version'], '| _seq_no', r['_seq_no'], '| _primary_term', r['_primary_term'])
print('search before refresh:', es.search(index='nrt', query={'match': {'title': 'safety'}})['hits']['total']['value'], 'hits | GET by id:', es.get(index='nrt', id='d1')['found'])
es.indices.refresh(index='nrt'); print('search after refresh:', es.search(index='nrt', query={'match': {'title': 'safety'}})['hits']['total']['value'], 'hit')
r2 = es.index(index='nrt', id='d1', document={'title': 'safety certificate v2'}, if_seq_no=r['_seq_no'], if_primary_term=r['_primary_term'])
print('update with the right if_seq_no: result', r2['result'], '| _seq_no', r2['_seq_no'])
try: es.index(index='nrt', id='d1', document={'title': 'stale writer'}, if_seq_no=r['_seq_no'], if_primary_term=r['_primary_term'])
except ConflictError as e: print('update with the OLD if_seq_no ->', err(e).split(', current document')[0])
ok, errors = helpers.bulk(es, [{'_index': 'nrt', '_id': 'b1', '_source': {'n': 1}}, {'_index': 'nrt', '_id': 'b2', '_op_type': 'create', '_source': {'n': 2}},
                               {'_index': 'nrt', '_id': 'b1', '_op_type': 'create', '_source': {'n': 3}}, {'_index': 'nrt', '_id': 'zz', '_op_type': 'update', 'doc': {'n': 4}}], raise_on_error=False)
print('bulk of 4: ok', ok, '| failed:', [(list(x.values())[0]['_id'], list(x.values())[0]['status'], list(x.values())[0]['error']['type']) for x in errors])

sec('6. Queries')
docs = [('1', 'Safety Management Certificate', 'CERT', 'MV Chennai Star', '2026-11-03', 12), ('2', 'Certificate of Registry', 'CERT', 'MV Kaveri', '2026-12-01', 3),
        ('3', 'Crew List for Chennai port call', 'LOG', 'MV Chennai Star', '2026-12-05', 1), ('4', 'International Load Line Certificate', 'CERT', 'MV Nilgiri', '2026-10-20', 7),
        ('5', 'Oil Record Book Part I', 'LOG', 'MV Kaveri', '2026-12-07', 40), ('6', 'Safety Equipment Survey report', 'SURVEY', 'MV Chennai Star', '2026-12-08', 25),
        ('7', 'certificate of class', 'CERT', 'MV Nilgiri', '2026-09-15', 2), ('8', 'Port State Control inspection, Chennai', 'SURVEY', 'MV Kaveri', '2026-12-09', 9)]
es.indices.delete(index='dms-docs')
es.indices.create(index='dms-docs-v1', settings={'number_of_shards': 1, 'number_of_replicas': 1},
                  mappings={'properties': {'title': {'type': 'text', 'fields': {'raw': {'type': 'keyword'}}}, 'type': {'type': 'keyword'}, 'vessel': {'type': 'keyword'},
                                           'issued': {'type': 'date'}, 'pages': {'type': 'integer'}}})
es.indices.put_alias(index='dms-docs-v1', name='dms')
helpers.bulk(es, ({'_index': 'dms', '_id': d[0], '_source': dict(zip(['title', 'type', 'vessel', 'issued', 'pages'], d[1:]))} for d in docs), refresh=True)
green('dms-docs-v1')
def ids(q, **kw): return [h['_id'] for h in es.search(index='dms', query=q, size=20, **kw)['hits']['hits']]
def scored(q): return [(h['_id'], round(h['_score'], 4)) for h in es.search(index='dms', query=q, size=20)['hits']['hits']]
print("match title 'certificate':", scored({'match': {'title': 'certificate'}}))
print("term title 'Certificate' (text field, not analysed at query time):", ids({'term': {'title': 'Certificate'}}))
print("term title 'certificate' (lowercase, as indexed):", ids({'term': {'title': 'certificate'}}))
print("term title.raw 'Certificate of Registry' (exact keyword):", ids({'term': {'title.raw': 'Certificate of Registry'}}))
print("match_phrase 'safety certificate':", ids({'match_phrase': {'title': 'safety certificate'}}), "| 'safety management certificate':", ids({'match_phrase': {'title': 'safety management certificate'}}))
print("match operator and 'safety certificate':", ids({'match': {'title': {'query': 'safety certificate', 'operator': 'and'}}}))
print("fuzzy 'certficate' (a typo):", ids({'match': {'title': {'query': 'certficate', 'fuzziness': 'AUTO'}}}))
print('prefix vessel MV K:', ids({'prefix': {'vessel': 'MV K'}}), '| wildcard title *ertif*:', ids({'wildcard': {'title': '*ertif*'}}))
b = {'bool': {'must': [{'match': {'title': 'certificate'}}], 'filter': [{'term': {'type': 'CERT'}}, {'range': {'issued': {'gte': '2026-10-01'}}}], 'must_not': [{'term': {'vessel': 'MV Kaveri'}}],
              'should': [{'term': {'vessel': 'MV Chennai Star'}}]}}
print('bool must+filter+must_not+should:', scored(b))
print('only filter (no scoring):', scored({'bool': {'filter': [{'term': {'type': 'LOG'}}]}}))
r = es.search(index='dms', query={'match': {'title': 'chennai'}}, highlight={'fields': {'title': {}}}); print('highlight:', [h['highlight']['title'] for h in r['hits']['hits']])

sec('7. Relevance: BM25, and why scores differ between shards')
e = es.explain(index='dms', id='2', query={'match': {'title': 'certificate'}})['explanation']
def walk(x, d=0):
    print('  ' * d + f"{round(x['value'], 6)} {x['description'][:70]}")
    for y in x.get('details', []): walk(y, d + 1)
walk(e)
es.indices.create(index='idf', settings={'number_of_shards': 3, 'number_of_replicas': 0})
helpers.bulk(es, ({'_index': 'idf', '_id': str(i), '_source': {'t': t}} for i, t in enumerate(['cert'] * 1 + ['cert log'] * 3 + ['log'] * 8 + ['cert survey'] * 2)), refresh=True)
for st in ['query_then_fetch', 'dfs_query_then_fetch']:
    print(f'{st}: one-word doc 0:', [round(h['_score'], 4) for h in es.search(index='idf', search_type=st, query={'match': {'t': 'cert'}}, size=20)['hits']['hits'] if h['_id'] == '0'],
          '| the 5 two-word docs:', sorted(round(h['_score'], 4) for h in es.search(index='idf', search_type=st, query={'match': {'t': 'cert'}}, size=20)['hits']['hits'] if h['_id'] != '0'))

sec('8. Aggregations')
r = es.search(index='dms', size=0, aggs={'by_type': {'terms': {'field': 'type'}, 'aggs': {'pages': {'sum': {'field': 'pages'}}}},
                                         'per_month': {'date_histogram': {'field': 'issued', 'calendar_interval': 'month', 'format': 'yyyy-MM'}},
                                         'vessels': {'cardinality': {'field': 'vessel'}}, 'avg_pages': {'avg': {'field': 'pages'}},
                                         'big': {'filter': {'range': {'pages': {'gte': 10}}}}})['aggregations']
print('terms type + sum pages:', [(b['key'], b['doc_count'], b['pages']['value']) for b in r['by_type']['buckets']])
print('per month:', [(b['key_as_string'], b['doc_count']) for b in r['per_month']['buckets']])
print('distinct vessels (cardinality, approximate):', r['vessels']['value'], '| avg pages:', r['avg_pages']['value'], '| docs with >= 10 pages:', r['big']['doc_count'])
try: es.search(index='dms', size=0, aggs={'t': {'terms': {'field': 'title'}}})
except BadRequestError as e: print('terms agg on a text field ->', e.body['error']['root_cause'][0]['type'] + ':', e.body['error']['root_cause'][0]['reason'][:150])

sec('9. Pagination')
try: es.search(index='dms', from_=10000, size=10, query={'match_all': {}})
except BadRequestError as e: print('from 10000 ->', e.body['error']['root_cause'][0]['reason'][:120])
pit = es.open_point_in_time(index='dms', keep_alive='1m')['id']; pages = []; after = None
while True:
    r = es.search(size=3, pit={'id': pit, 'keep_alive': '1m'}, sort=[{'issued': 'desc'}, {'_shard_doc': 'asc'}], query={'match_all': {}}, **({'search_after': after} if after else {}))
    hs = r['hits']['hits']
    if not hs: break
    pages.append([h['_id'] for h in hs]); after = hs[-1]['sort']
es.close_point_in_time(id=pit); print('search_after + PIT, 3 per page, newest first:', pages)

sec('10. Routing')
es.indices.create(index='rt', settings={'number_of_shards': 3, 'number_of_replicas': 0})
for i in range(6): es.index(index='rt', id=f'd{i}', routing='MV-Kaveri', document={'n': i})
es.index(index='rt', id='x', document={'n': 99}); es.indices.refresh(index='rt')
r = es.search(index='rt', routing='MV-Kaveri', query={'match_all': {}}, size=20, explain=True)
print('6 docs with routing MV-Kaveri: shards searched', r['_shards']['total'], '| hits', r['hits']['total']['value'], '| on shard', sorted({h['_shard'].rsplit('[', 1)[1].rstrip(']') for h in r['hits']['hits']}))
print('GET d0 without its routing:', es.options(ignore_status=404).get(index='rt', id='d0')['found'], '| with routing:', es.get(index='rt', id='d0', routing='MV-Kaveri')['found'])
md = es.cluster.state(metric='metadata', index='rt')['metadata']['indices']['rt']; print('routing_num_shards in the metadata:', md['routing_num_shards'], '(9.x indices route with floorMod(hash, 3) anyway; see Section 13)')

sec('11. Reindex behind an alias (a mapping change with no downtime)')
es.indices.create(index='dms-docs-v2', settings={'number_of_shards': 1, 'number_of_replicas': 1},
                  mappings={'properties': {'title': {'type': 'text', 'analyzer': 'english', 'fields': {'raw': {'type': 'keyword'}}}, 'type': {'type': 'keyword'}, 'vessel': {'type': 'keyword'}, 'issued': {'type': 'date'}, 'pages': {'type': 'integer'}}})
r = es.reindex(source={'index': 'dms-docs-v1'}, dest={'index': 'dms-docs-v2'}, refresh=True); print('reindex: total', r['total'], '| created', r['created'], '| failures', r['failures'])
green('dms-docs-v2')
print("v1 match 'certificates':", ids({'match': {'title': 'certificates'}}))
es.indices.update_aliases(actions=[{'remove': {'index': 'dms-docs-v1', 'alias': 'dms'}}, {'add': {'index': 'dms-docs-v2', 'alias': 'dms'}}])
print("after the atomic alias swap, v2 (english analyzer, stemming) match 'certificates':", ids({'match': {'title': 'certificates'}}))
print('alias now points to:', sorted(es.indices.get_alias(name='dms')))
for ix in ['dms-docs-v1', 'dms-docs-v2', 'dyn', 'strict', 'nrt', 'idf', 'rt']: es.indices.delete(index=ix)
```
The full output of `eslab.py` (md5 `72b9387b`, 6 runs):
```
=== 1. The cluster ===
version 9.6.0 | lucene 10.5.2
status green | nodes 3 | data nodes 3
roles of n1: {'name': 'n1', 'node.role': 'cdfhilmrstw'}

=== 2. Shards and replicas, green and yellow ===
dms-docs (3 primaries, 1 replica): [('0', 'p', 'STARTED'), ('0', 'r', 'STARTED'), ('1', 'p', 'STARTED'), ('1', 'r', 'STARTED'), ('2', 'p', 'STARTED'), ('2', 'r', 'STARTED')]
index with 3 replicas on 3 nodes: status yellow | active shards 3 | unassigned 1
why: no - ['same_shard']

=== 3. Analysis: what goes into the inverted index ===
  standard: ['dms', '1001', 'certificates', 'of', 'registry', 'm.v', 'chennai', 'star', 'são', 'paulo', '2026', '12', '09']
   english: ['dm', '1001', 'certif', 'registri', 'm.v', 'chennai', 'star', 'são', 'paulo', '2026', '12', '09']
   keyword: ['DMS-1001: Certificates of Registry, M.V. Chennai Star (São Paulo) 2026-12-09']
whitespace: ['DMS-1001:', 'Certificates', 'of', 'Registry,', 'M.V.', 'Chennai', 'Star', '(São', 'Paulo)', '2026-12-09']
    simple: ['dms', 'certificates', 'of', 'registry', 'm', 'v', 'chennai', 'star', 'são', 'paulo']
  folding: ['sao', 'paulo', 'unicode']
edge_ngram: ['Ch', 'Che', 'Chen', 'Chenn']
     Tamil: ['சென்னை', 'துறைமுகம்', 'சான்றிதழ்']

=== 4. Mappings: dynamic, explicit, strict ===
  code: text + keyword (keyword, ignore_above 256)
  docId: text + keyword (keyword, ignore_above 256)
  issued: date
  ok: boolean
  score: float
  size: long
  tags: text + keyword (keyword, ignore_above 256)
  vessel: text + keyword (keyword, ignore_above 256)
  rejected {'size': 'twelve'} -> 400 document_parsing_exception: [1:9] failed to parse field [size] of type [long] in document with id '2'. Preview of field's value: 'twelve'
  rejected {'issued': 'last week'} -> 400 document_parsing_exception: [1:11] failed to parse field [issued] of type [date] in document with id '3'. Preview of field's value: 'last week'
  accepted {'size': 12.7}
  size after 12.7 was accepted: long (the field stays long)
  hits for size >= 12.5: 0 | for size == 12: ['1', '4'] | _source of doc 4: {'size': 12.7}
  change size to keyword -> 400 illegal_argument_exception: mapper [size] cannot be changed from type [long] to [keyword]
  strict index, unknown field -> 400 strict_dynamic_mapping_exception: [1:36] mapping set to strict, dynamic introduction of [colour] within [_doc] is not allowed

=== 5. Near real-time, versions, bulk ===
indexed: result created | _version 1 | _seq_no 0 | _primary_term 1
search before refresh: 0 hits | GET by id: True
search after refresh: 1 hit
update with the right if_seq_no: result updated | _seq_no 1
update with the OLD if_seq_no -> 409 version_conflict_engine_exception: [d1]: version conflict, required seqNo [0], primary term [1]. current document has seqNo [1] and primary term [1]
bulk of 4: ok 2 | failed: [('b1', 409, 'version_conflict_engine_exception'), ('zz', 404, 'document_missing_exception')]

=== 6. Queries ===
match title 'certificate': [('1', 0.7802), ('2', 0.7802), ('7', 0.7802), ('4', 0.7018)]
term title 'Certificate' (text field, not analysed at query time): []
term title 'certificate' (lowercase, as indexed): ['1', '2', '7', '4']
term title.raw 'Certificate of Registry' (exact keyword): ['2']
match_phrase 'safety certificate': [] | 'safety management certificate': ['1']
match operator and 'safety certificate': ['1']
fuzzy 'certficate' (a typo): ['1', '2', '7', '4']
prefix vessel MV K: ['2', '5', '8'] | wildcard title *ertif*: ['1', '2', '4', '7']
bool must+filter+must_not+should: [('1', 1.7247), ('4', 0.7018)]
only filter (no scoring): [('3', 0.0), ('5', 0.0)]
highlight: [['Port State Control inspection, <em>Chennai</em>'], ['Crew List for <em>Chennai</em> port call']]

=== 7. Relevance: BM25, and why scores differ between shards ===
0.780193 weight(title:certificate in 1) [PerFieldSimilarity], result of:
  0.780193 score(freq=1.0), computed as boost * idf * tf from:
    2.2 boost
    0.693147 idf, computed as log(1 + (N - n + 0.5) / (n + 0.5)) from:
      4 n, number of documents containing term
      8 N, total number of documents with field
    0.511628 tf, computed as freq / (freq + k1 * (1 - b + b * dl / avgdl)) from:
      1.0 freq, occurrences of term within document
      1.2 k1, term saturation parameter
      0.75 b, length normalization parameter
      3.0 dl, length of field
      4.125 avgdl, average length of field
query_then_fetch: one-word doc 0: [1.0286] | the 5 two-word docs: [0.61, 0.61, 0.61, 0.7583, 0.7583]
dfs_query_then_fetch: one-word doc 0: [0.9371] | the 5 two-word docs: [0.7005, 0.7005, 0.7005, 0.7005, 0.7005]

=== 8. Aggregations ===
terms type + sum pages: [('CERT', 4, 24.0), ('LOG', 2, 41.0), ('SURVEY', 2, 34.0)]
per month: [('2026-09', 1), ('2026-10', 1), ('2026-11', 1), ('2026-12', 5)]
distinct vessels (cardinality, approximate): 3 | avg pages: 12.375 | docs with >= 10 pages: 3
terms agg on a text field -> illegal_argument_exception: Fielddata is disabled on [title] in [dms-docs-v1]. Text fields are not optimised for operations that require per-document field data like aggregations

=== 9. Pagination ===
from 10000 -> Result window is too large, from + size must be less than or equal to: [10000] but was [10010]. See the scroll api for a
search_after + PIT, 3 per page, newest first: [['8', '6', '5'], ['3', '2', '1'], ['4', '7']]

=== 10. Routing ===
6 docs with routing MV-Kaveri: shards searched 1 | hits 6 | on shard ['1']
GET d0 without its routing: False | with routing: True
routing_num_shards in the metadata: 768 (9.x indices route with floorMod(hash, 3) anyway; see Section 13)

=== 11. Reindex behind an alias (a mapping change with no downtime) ===
reindex: total 8 | created 8 | failures []
v1 match 'certificates': []
after the atomic alias swap, v2 (english analyzer, stemming) match 'certificates': ['2', '7', '1', '4']
alias now points to: ['dms-docs-v2']
```
```python
# Dev Essentials Day 18 lab part 2 (REAL 3-node ES 9.6.0 on 127.0.0.1): profile API, the search slow log, a RED index when a node dies,
# and what happens when you ask for a plugin analyzer (ICU) that is not installed. Deterministic prints only (no timings, no node ids).
import time, json, glob, os, subprocess
from elasticsearch import Elasticsearch, helpers, ApiError
es = Elasticsearch('http://127.0.0.1:9200')
def sec(t): print(f'\n=== {t} ===')
for ix in ['prof', 'red']: es.options(ignore_status=404).indices.delete(index=ix)
es.indices.create(index='prof', settings={'number_of_shards': 1, 'number_of_replicas': 0}, mappings={'properties': {'title': {'type': 'text'}, 'type': {'type': 'keyword'}, 'pages': {'type': 'integer'}}})
helpers.bulk(es, ({'_index': 'prof', '_id': str(i), '_source': {'title': f'certificate {"safety" if i % 3 == 0 else "crew"} doc {i}', 'type': ['CERT', 'LOG', 'SURVEY'][i % 3], 'pages': i % 50}} for i in range(5000)), refresh=True)

sec('12. Profile API: what Lucene really ran')
r = es.search(index='prof', profile=True, size=0, query={'bool': {'must': [{'match': {'title': 'safety certificate'}}], 'filter': [{'term': {'type': 'CERT'}}, {'range': {'pages': {'gte': 10}}}]}})
def walk(q, d=0):
    print('  ' * d + f"{q['type']}: {q['description'][:90]}")
    for c in q.get('children', []): walk(c, d + 1)
for q in r['profile']['shards'][0]['searches'][0]['query']: walk(q)
print('hits', r['hits']['total']['value'], '| breakdown keys include:', sorted(k for k in r['profile']['shards'][0]['searches'][0]['query'][0]['breakdown'] if not k.endswith('_count'))[:8])
r = es.search(index='prof', profile=True, size=0, query={'wildcard': {'title': {'value': '*tif*'}}})
print('leading-wildcard query is rewritten to:', r['profile']['shards'][0]['searches'][0]['query'][0]['type'], '| hits', r['hits']['total']['value'])

sec('13. The search slow log (threshold 0ms so every query is logged)')
es.indices.put_settings(index='prof', settings={'index.search.slowlog.threshold.query.warn': '0ms', 'index.search.slowlog.include.user': False})
def marked(): return [l for f in glob.glob('/tmp/d18e/n*/logs/d18_index_search_slowlog.json') for l in open(f) if 'slowlogmarker' in l]
before = len(marked())                      # the log files outlive one run, so count only the lines this run adds
es.search(index='prof', query={'match': {'title': 'slowlogmarker'}})
time.sleep(3)
lines = marked()[before:]
print('slow log lines added by our query:', len(lines), '| fields:', sorted(k for k in json.loads(lines[0]) if k.startswith('elasticsearch.slowlog'))[:6] if lines else '-')
es.indices.put_settings(index='prof', settings={'index.search.slowlog.threshold.query.warn': None})

sec('14. Plugin analyzers: ICU is not bundled')
try: es.indices.analyze(tokenizer='icu_tokenizer', text='சென்னை துறைமுகம்')
except ApiError as e: print('icu_tokenizer ->', e.status_code, e.body['error']['type'], '|', e.body['error']['reason'][:80])
print('standard on Tamil with a combining vowel sign:', [t['token'] for t in es.indices.analyze(analyzer='standard', text='கொச்சி-துறைமுகம் 2026')['tokens']])

sec('15. A RED index: a node dies and its primaries had no replica')
es.indices.create(index='red', settings={'number_of_shards': 3, 'number_of_replicas': 0, 'index.routing.allocation.total_shards_per_node': 1})
es.cluster.health(index='red', wait_for_status='green', timeout='60s')
helpers.bulk(es, ({'_index': 'red', '_id': str(i), '_source': {'n': i}} for i in range(30)), refresh=True)
lost = sum(int(x['docs']) for x in es.cat.shards(index='red', format='json', h='node,docs') if x['node'] == 'n3')   # which shard n3 holds varies per run
pid = int(open('/tmp/d18e/n3/pid').read()); os.kill(pid, 15)
for _ in range(60):
    time.sleep(2)
    try:
        h = es.cluster.health(index='red')
        if h['number_of_nodes'] == 2 and h['status'] == 'red': break
    except Exception: pass
print('after stopping node n3: index status', h['status'], '| nodes', h['number_of_nodes'], '| active primaries', h['active_primary_shards'], 'of 3')
r = es.search(index='red', size=0, allow_partial_search_results=True); print('search with partial results allowed: shards total', r['_shards']['total'], 'successful', r['_shards']['successful'], 'failed', r['_shards']['failed'], '| hits = 30 minus the docs of the shard on n3:', r['hits']['total']['value'] == 30 - lost, '(fewer than 30:', r['hits']['total']['value'] < 30, ')')
try: es.search(index='red', size=0, allow_partial_search_results=False)
except ApiError as e: print('partial results NOT allowed ->', e.status_code, e.body['error']['type'])
ex = es.cluster.allocation_explain(index='red', shard=[s for s in range(3) if s not in {int(x['shard']) for x in es.cat.shards(index='red', format='json') if x['state'] == 'STARTED'}][0], primary=True)
print('allocation explain:', ex['can_allocate'], '|', ex['allocate_explanation'][:110])
subprocess.run('cd /tmp && ES_PATH_CONF=/tmp/d18e/n3/config ES_JAVA_OPTS="-Xms512m -Xmx512m" /tmp/d18e/elasticsearch-9.6.0/bin/elasticsearch -d -p /tmp/d18e/n3/pid > /tmp/d18e/n3/start.out 2>&1', shell=True, check=True)
h = es.cluster.health(index='red', wait_for_status='green', timeout='120s'); print('after restarting n3: status', h['status'], '| nodes', h['number_of_nodes'], '| docs', es.count(index='red')['count'])
for ix in ['prof', 'red']: es.indices.delete(index=ix)
```
The full output of `eslab2.py` (md5 `d5f989a4`, 6 runs):
```
=== 12. Profile API: what Lucene really ran ===
ConstantScoreQuery: ConstantScore((#type:CERT #IndexOrDocValuesQuery(indexQuery=pages:[10 TO 2147483647], dvQu
  BooleanQuery: (#type:CERT #IndexOrDocValuesQuery(indexQuery=pages:[10 TO 2147483647], dvQuery=pages:[10 
    TermQuery: type:CERT
    IndexOrDocValuesQuery: IndexOrDocValuesQuery(indexQuery=pages:[10 TO 2147483647], dvQuery=pages:[10 TO 2147483647
    TermQuery: title:safety
    TermQuery: title:certificate
hits 1333 | breakdown keys include: ['advance', 'build_scorer', 'compute_max_score', 'count_weight', 'create_weight', 'into_bit_set', 'match', 'next_doc']
leading-wildcard query is rewritten to: ConstantScoreQuery | hits 5000

=== 13. The search slow log (threshold 0ms so every query is logged) ===
slow log lines added by our query: 1 | fields: ['elasticsearch.slowlog.message', 'elasticsearch.slowlog.search_type', 'elasticsearch.slowlog.source', 'elasticsearch.slowlog.stats', 'elasticsearch.slowlog.took', 'elasticsearch.slowlog.took_millis']

=== 14. Plugin analyzers: ICU is not bundled ===
icu_tokenizer -> 400 illegal_argument_exception | failed to find global tokenizer under [icu_tokenizer]
standard on Tamil with a combining vowel sign: ['கொச்சி', 'துறைமுகம்', '2026']

=== 15. A RED index: a node dies and its primaries had no replica ===
after stopping node n3: index status red | nodes 2 | active primaries 2 of 3
search with partial results allowed: shards total 3 successful 2 failed 1 | hits = 30 minus the docs of the shard on n3: True (fewer than 30: True )
partial results NOT allowed -> 503 search_phase_execution_exception
allocation explain: no_valid_shard_copy | Elasticsearch can't allocate this shard because there are no copies of its data in the cluster. Elasticsearch 
after restarting n3: status green | nodes 3 | docs 30
```
- **Section 15, a real RED index:** an index with 3 primaries and **0 replicas**, one shard per node. I killed node n3: health went **red**, **2 of 3 primaries** active. A search with `allow_partial_search_results=true` (the default) returned **fewer than 30 documents with `_shards.failed: 1`** (exactly 30 minus the documents of n3's shard; in separate runs that was 21, 17 and 22, because which shard n3 holds varies): the application got **incomplete results with HTTP 200**. Check `_shards.failed` in your code, or set `allow_partial_search_results=false` (real: then a **503**). `allocation_explain` said `no_valid_shard_copy`: no copy exists anywhere, so ES can't help; only the node coming back (or a snapshot restore) can. After restarting n3: **green, 30 docs**. Lesson: **replicas ≥ 1 in production**.

## 15. Java: plain HTTP and the official client (`EsJavaLab.java`)
> **In one line:** every client is "HTTP + JSON" underneath; the official `elasticsearch-java` client adds typed builders, JSON mapping to your classes and typed exceptions.
>
> **Picture:** you can post a letter by hand or use a courier app that fills the form for you; the letter is the same.

```java
// Day 18 Java lab: talk to the real 3-node ES 9.6.0 cluster two ways.
// Part 1: plain JDK HttpClient + JSON strings (what every client does underneath).
// Part 2: the official elasticsearch-java 9.6.0 client (typed builders, Rest5Client transport, Jackson mapping).
import java.net.URI;
import java.net.http.*;
import java.util.*;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch._types.aggregations.StringTermsBucket;
import co.elastic.clients.elasticsearch.core.*;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import org.apache.hc.core5.http.HttpHost;

public class EsJavaLab {
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static String call(String method, String path, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:9200" + path)).header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return r.statusCode() + " " + r.body();
    }
    static String pick(String json, String key) { // tiny helper: first "key":value
        int i = json.indexOf("\"" + key + "\":"); if (i < 0) return "?";
        int s = i + key.length() + 3, e = s;
        if (json.charAt(s) == '"') { e = json.indexOf('"', s + 1); return json.substring(s + 1, e); }
        while (e < json.length() && ",}]".indexOf(json.charAt(e)) < 0) e++;
        return json.substring(s, e);
    }
    public record Doc(String title, String tag, double price) {}

    public static void main(String[] a) throws Exception {
        System.out.println("== Part 1: JDK HttpClient ==");
        call("DELETE", "/jlab", null); call("DELETE", "/jlab2", null);
        String r = call("PUT", "/jlab", "{\"settings\":{\"number_of_shards\":3,\"number_of_replicas\":0},"
            + "\"mappings\":{\"properties\":{\"title\":{\"type\":\"text\"},\"tag\":{\"type\":\"keyword\"},\"price\":{\"type\":\"double\"}}}}");
        System.out.println("create index -> " + r.substring(0, 3) + " acknowledged=" + pick(r, "acknowledged"));
        StringBuilder bulk = new StringBuilder();
        String[][] docs = {{"1","vessel crew certificate","crew","10"},{"2","crew change at port","crew","25"},{"3","port clearance documents","port","40"},
                           {"4","engine log certificate","engine","15"},{"5","vessel engine maintenance","engine","60"},{"6","crew wages report","crew","5"}};
        for (String[] d : docs) bulk.append("{\"index\":{\"_index\":\"jlab\",\"_id\":\"").append(d[0]).append("\"}}\n")
            .append("{\"title\":\"").append(d[1]).append("\",\"tag\":\"").append(d[2]).append("\",\"price\":").append(d[3]).append("}\n");
        HttpRequest br = HttpRequest.newBuilder(URI.create("http://127.0.0.1:9200/_bulk?refresh=wait_for"))
            .header("Content-Type", "application/x-ndjson").POST(HttpRequest.BodyPublishers.ofString(bulk.toString())).build();
        String bres = HTTP.send(br, HttpResponse.BodyHandlers.ofString()).body();
        System.out.println("bulk 6 docs -> errors=" + pick(bres, "errors") + " (bulk body must be NDJSON and end with a newline)");
        HttpRequest bad = HttpRequest.newBuilder(URI.create("http://127.0.0.1:9200/_bulk"))
            .header("Content-Type", "application/x-ndjson").POST(HttpRequest.BodyPublishers.ofString("{\"index\":{\"_index\":\"jlab\",\"_id\":\"9\"}}\n{\"title\":\"x\"}")).build();
        HttpResponse<String> badr = HTTP.send(bad, HttpResponse.BodyHandlers.ofString());
        System.out.println("bulk without final newline -> " + badr.statusCode() + " " + pick(badr.body(), "type"));
        r = call("POST", "/jlab/_search", "{\"query\":{\"match\":{\"title\":\"crew certificate\"}},\"_source\":false,\"size\":10}");
        List<String> ids = new ArrayList<>(); int p = 0;
        while ((p = r.indexOf("\"_id\":\"", p)) >= 0) { p += 7; ids.add(r.substring(p, r.indexOf('"', p))); }
        System.out.println("match 'crew certificate' -> total=" + pick(r, "value") + " ids in score order " + ids);
        r = call("GET", "/jlab/_doc/42", null);
        System.out.println("GET missing doc -> " + r.substring(0, 3) + " found=" + pick(r, "found"));

        System.out.println("== Part 2: official elasticsearch-java client ==");
        Rest5Client low = Rest5Client.builder(new HttpHost("http", "127.0.0.1", 9200)).build();
        try (ElasticsearchClient es = new ElasticsearchClient(new Rest5ClientTransport(low, new JacksonJsonpMapper()))) {
            System.out.println("cluster version " + es.info().version().number());
            IndexResponse ir = es.index(i -> i.index("jlab").id("7").document(new Doc("crew certificate renewal", "crew", 30)).refresh(Refresh.WaitFor));
            System.out.println("index id 7 -> result=" + ir.result() + " version=" + ir.version());
            GetResponse<Doc> g = es.get(x -> x.index("jlab").id("7"), Doc.class);
            System.out.println("get id 7 -> " + g.source());
            SearchResponse<Doc> sr = es.search(s -> s.index("jlab").size(3)
                    .query(q -> q.bool(b -> b.must(m -> m.match(t -> t.field("title").query("crew")))
                                             .filter(f -> f.range(rg -> rg.number(n -> n.field("price").lte(26.0))))))
                    .aggregations("by_tag", ag -> ag.terms(t -> t.field("tag"))), Doc.class);
            List<String> sid = new ArrayList<>(); for (Hit<Doc> h : sr.hits().hits()) sid.add(h.id());
            Collections.sort(sid);
            System.out.println("crew AND price<=26 -> total=" + sr.hits().total().value() + " ids(sorted)=" + sid);
            for (StringTermsBucket b : sr.aggregations().get("by_tag").sterms().buckets().array())
                System.out.println("  by_tag " + b.key().stringValue() + "=" + b.docCount());
            long seq = g.seqNo(), term = g.primaryTerm();
            es.index(i -> i.index("jlab").id("7").document(new Doc("crew certificate renewal", "crew", 31)).ifSeqNo(seq).ifPrimaryTerm(term));
            System.out.println("update with fresh if_seq_no -> ok");
            try {
                es.index(i -> i.index("jlab").id("7").document(new Doc("stale writer", "crew", 99)).ifSeqNo(seq).ifPrimaryTerm(term));
                System.out.println("stale write accepted?!");
            } catch (ElasticsearchException e) {
                System.out.println("stale if_seq_no -> status " + e.status() + " " + e.error().type());
            }
            try {
                es.search(s -> s.index("jlab").aggregations("t", ag -> ag.terms(t -> t.field("title"))), Doc.class);
            } catch (ElasticsearchException e) {
                String rc = e.error().rootCause().isEmpty() ? e.error().type() : e.error().rootCause().get(0).type();
                System.out.println("terms agg on text field -> status " + e.status() + " root_cause " + rc);
            }
            try {
                es.get(x -> x.index("nope_index").id("1"), Doc.class);
            } catch (ElasticsearchException e) {
                System.out.println("get on missing index -> status " + e.status() + " " + e.error().type());
            }
            System.out.println("delete index -> acknowledged=" + es.indices().delete(d -> d.index("jlab")).acknowledged());
        }
    }
}
```
Real output (6 runs, md5 `5eaa67eb`):
```
== Part 1: JDK HttpClient ==
create index -> 200 acknowledged=true
bulk 6 docs -> errors=false (bulk body must be NDJSON and end with a newline)
bulk without final newline -> 400 illegal_argument_exception
match 'crew certificate' -> total=4 ids in score order [1, 4, 6, 2]
GET missing doc -> 404 found=false
== Part 2: official elasticsearch-java client ==
cluster version 9.6.0
index id 7 -> result=Created version=1
get id 7 -> Doc[title=crew certificate renewal, tag=crew, price=30.0]
crew AND price<=26 -> total=3 ids(sorted)=[1, 2, 6]
  by_tag crew=3
update with fresh if_seq_no -> ok
stale if_seq_no -> status 409 version_conflict_engine_exception
terms agg on text field -> status 400 root_cause illegal_argument_exception
get on missing index -> status 404 index_not_found_exception
delete index -> acknowledged=true
```
- **Client facts (9.x):** `ElasticsearchClient` over a transport (`Rest5ClientTransport` with the new `Rest5Client` on Apache HttpClient 5 in 9.x; 8.x used `RestClientTransport` with the low-level `RestClient`) and a JSON mapper (`JacksonJsonpMapper`). Errors come as **`ElasticsearchException`** with `status()` and `error().type()`: the lab caught 409, 400 and 404 that way. A bulk response does **not** throw for item failures: check `errors()` and each item.
- **One client per application** (it is thread-safe and holds a connection pool); close it at shutdown.
- **The old `RestHighLevelClient`** was deprecated in 7.15 and removed from 8.x (from memory); old Solverminds-era code may still use it, and the **Java API client** is the migration target.

## 16. Spring Data Elasticsearch (from memory, not run on the box)
> **In one line:** annotate a class with `@Document`, extend `ElasticsearchRepository`, and Spring writes the simple queries for you; drop to `ElasticsearchOperations` / the native client for anything real.

```java
@Document(indexName = "dms")                         // use the ALIAS name, not dms-docs-v1
@Setting(settingPath = "es/settings.json")           // custom analyzers
public class DmsDoc {
    @Id private String id;
    @Field(type = FieldType.Text, analyzer = "english") @MultiField(...) private String title;   // or a @MultiField with a keyword sub-field
    @Field(type = FieldType.Keyword) private String type;
    @Field(type = FieldType.Keyword) private String vessel;
    @Field(type = FieldType.Date, format = DateFormat.date) private LocalDate issued;
    @Field(type = FieldType.Integer) private int pages;
    @Version private Long version;                    // optimistic locking (seq_no/primary_term under the hood in recent versions)
}
public interface DmsRepo extends ElasticsearchRepository<DmsDoc, String> {
    List<DmsDoc> findByTypeAndVessel(String type, String vessel);           // derived query -> bool of term clauses
    Page<DmsDoc> findByTitle(String text, Pageable p);                      // match on title, from/size paging
    @Query("{\"bool\":{\"must\":[{\"match\":{\"title\":\"?0\"}}],\"filter\":[{\"term\":{\"type\":\"?1\"}}]}}")
    List<DmsDoc> search(String text, String type);
}
```
- `spring.elasticsearch.uris=http://localhost:9200` (plus username/password/SSL in production).
- **Traps:** automatic index creation with Spring's guessed mapping at startup (set `createIndex = false` and manage mappings yourself), derived queries that generate `term` where you wanted `match`, `Pageable` deep pages hitting the 10,000 limit, and the Spring Data version having to match the server's major version (check the compatibility table).
- **Testing:** **Testcontainers** `ElasticsearchContainer` with the same version as production; index with `refresh=wait_for` (Section 5) before asserting.

## 17. Operations you will meet at work (from memory, not run on the box except where marked)
- **Shard sizing:** aim for roughly **10–50 GB per shard** and keep the shard count per node modest (old guidance: under 20 shards per GB of heap); too many small shards waste heap and threads (practice A2). Daily indices of 200 MB each with 5 shards each is the classic over-sharding mistake.
- **Time-series data (logs):** **data streams + ILM** (index lifecycle management): roll over at a size/age, move to warm/cold, delete after N days, instead of one giant index.
- **Heap:** ≤ 50% of RAM and below ~31 GB (compressed object pointers); the other half is filesystem cache, which Lucene relies on. (The lab used 512 MB per node.)
- **Disk watermarks:** low 85%, high 90%, flood stage 95%: at flood stage indices become **read-only** (`index.blocks.read_only_allow_delete`), and writes fail with `cluster_block_exception` until you free space (recent versions remove the block automatically when space comes back).
- **Security:** on by default since 8.0 (TLS + users). The lab switched it off only because it was loopback. Never expose 9200 to the internet: open clusters get wiped by ransom bots.
- **Snapshots:** the only real backup (`_snapshot` to S3/NFS); replicas are not backups (a bad delete is replicated).
- **Version upgrades:** rolling upgrades within a major; indices created two majors back must be reindexed (the real `minimum_index_compatibility_version` on 9.6.0 was **8.0.0**: a 7.x index can't be opened on 9.x).
- **Common production issues and the first command:**
  - "Search can't find a document I just saved" → refresh (Section 5) or an analyzer mismatch (`_analyze`).
  - "Results differ between refreshes" → shard-local idf / replicas (Section 7), use `preference`.
  - Cluster yellow/red → Section 10 triage, then disk and node status.
  - `429 es_rejected_execution_exception` → back off; too many parallel bulk/search requests or hot shards.
  - `circuit_breaking_exception` (data too large) → a huge aggregation or `fielddata`; reduce `size`, use `composite`.
  - Heap pressure / long GC → too many shards, big aggregations, fielddata.
  - `mapper_parsing_exception` / `document_parsing_exception` → the type trap (Section 4); `illegal_argument_exception: Limit of total fields` → mapping explosion.
  - Slow search → Section 12.
  - `version_conflict_engine_exception` in update_by_query or concurrent updates → retry with fresh seq_no or `conflicts=proceed`.

## 18. Common mistakes
1. `term` query on a `text` field (0 hits), or `match` on a `keyword` field expecting partial matches.
2. Relying on dynamic mapping in production (every string twice, `0042`-style codes as text is fine but numbers in strings become text, 12.7 into long).
3. Searching right after indexing in tests without `refresh=wait_for`.
4. Ignoring per-item errors in a bulk response.
5. Deep pagination with `from`/`size`, or raising `max_result_window` to 1,000,000.
6. Using `text` fields for sorting or aggregations (fielddata).
7. Too many shards (one per day per tenant) or one gigantic shard.
8. The app writing to the concrete index name instead of an alias, so a mapping change needs downtime.
9. `number_of_replicas: 0` in production (Section 15: real red, partial results with HTTP 200).
10. Not checking `_shards.failed` in search responses.
11. Using ES as the only copy of business data.
12. Leading wildcards for "contains" search on big indices.
13. Forgetting `time_zone` on date histograms for IST users.
14. Exposing 9200 without security.
15. Expecting a `terms` aggregation over many shards to be exact.

## 19. Every-corner checklist
- [ ] I can draw an inverted index for three short documents and answer AND/OR/NOT from posting lists.
- [ ] I know what standard / english / keyword / whitespace / simple analyzers do to `DMS-1001` and `Certificates`.
- [ ] I can write a custom analyzer (asciifolding, edge n-grams with a separate search analyzer, synonyms) and test it with `_analyze`.
- [ ] I know the Tamil limitations (no stemmer, ICU plugin, transliteration needs synonyms).
- [ ] I write explicit mappings with `text` + `keyword` multi-fields, `dynamic: strict`, `nested` where pairs matter.
- [ ] I know the 12.7-into-long trap and that types can't change.
- [ ] I can explain durable vs searchable (translog vs refresh) and use `if_seq_no`.
- [ ] I check bulk item errors.
- [ ] match vs term vs match_phrase vs fuzzy vs prefix/wildcard; bool must/filter/should/must_not.
- [ ] I can compute a BM25 score from an explain tree (idf, tf, k1, b, the 2.2 boost, quantised length).
- [ ] I know why scores differ across shards and what `dfs_query_then_fetch` and `preference` do.
- [ ] Aggregations: terms (inexact on shards), date_histogram with time_zone, cardinality approximate, size 0.
- [ ] Pagination: 10,000 limit, search_after + PIT.
- [ ] Health colours, allocation explain, same_shard, red with no replica, partial results.
- [ ] Routing formula, custom routing and hot shards.
- [ ] Reindex + atomic alias swap runbook.
- [ ] Profile API and the slow log.
- [ ] Java API client: builders, exceptions, one client per app; Spring Data `@Document` and its traps.

## 20. Interview questions with answers
1. **What is an inverted index?** A map from each term to the sorted list of documents containing it (with frequencies and positions). A search looks terms up instead of scanning documents; AND/OR become intersections/unions of posting lists.
2. **text vs keyword?** `text` is analysed into terms (full-text search, scoring); `keyword` is stored as one exact term with doc values (filters, sorting, aggregations). Strings often need both (multi-field).
3. **match vs term?** `match` analyses the query with the field's analyzer; `term` doesn't. `term` on a text field with capitals finds nothing.
4. **Query vs filter context?** Query clauses compute a score; filter clauses only include/exclude, are cached and faster. Put exact conditions in `filter`.
5. **How is the score computed?** BM25: per query term, idf (rarer = higher) × a saturating tf normalised by field length (k1 = 1.2, b = 0.75), summed; ES multiplies by k1+1 = 2.2. The explain API shows the numbers.
6. **Why are scores different for identical documents?** idf is per shard by default (and replicas can differ in deleted docs); use `dfs_query_then_fetch`, more data per shard, or `preference`. Also field length is stored in one byte, so lengths are rounded.
7. **How do you paginate 1 million results?** `search_after` with a PIT, sorted by a unique key; not `from`/`size` (limit 10,000, cost grows with depth).
8. **Yellow vs red?** Yellow: replicas unassigned, data complete. Red: a primary unassigned, some data missing; searches may return partial results with `_shards.failed > 0`. Use `allocation/explain`.
9. **How do you change a field's type in production?** New index with the new mapping, `_reindex`, catch up recent writes, atomic alias swap, keep the old index for rollback.
10. **How many shards?** Enough that each is about 10–50 GB, considering growth; primaries are fixed at creation (split/shrink/reindex to change). Too many small shards waste resources.
11. **Why is a search slow?** Profile it; check leading wildcards, deep paging, heavy aggregations, scripts, too many shards, cold caches, thread-pool rejections, hot threads.
12. **Is Elasticsearch a database?** It stores data durably (translog, replicas), but has no multi-document transactions and search is near real-time; keep the source of truth elsewhere and treat ES as a rebuildable index.
13. **What is a refresh and a flush?** Refresh makes new docs searchable (new segment, default 1 s); flush commits segments to disk and trims the translog.
14. **How does ES decide the shard?** `floorMod(murmur3(_routing), primaries)`, `_routing` = `_id` by default; custom routing keeps related docs together but risks hot shards.
15. **nested vs object?** Object arrays are flattened, so field values from different elements mix; nested stores each element as a hidden document so queries match within one element (more expensive).

## 21. Scenario-based questions
1. **A user saves a MACK-DMS document and the search page doesn't show it for a second.** NRT: the refresh hasn't happened. Options: show the saved record from the database directly, use `refresh=wait_for` on that one save (slower write), or tell the UI to re-query. Don't set the refresh interval to 1 ms.
2. **Searching `DMS-1001` returns DMS-1002 too.** The standard analyzer split it into `dms` + `1001`; `match` ORs the terms and `dms` matches everything. Add a `keyword` sub-field for exact ids and query it with `term` (or `match_phrase`).
3. **After a mapping change in staging, the production search for "certificates" still misses "Certificate".** Production still uses the standard analyzer (no stemming). Build v2 with the english analyzer, reindex, swap the alias (Section 11's real output shows the before/after).
4. **The cluster turned yellow after adding a node.** Shards are relocating, or a replica can't be placed (disk watermark, allocation filter). Run allocation explain; usually it turns green by itself after relocation.
5. **The cluster is red after a disk failure on a node and the index had no replicas.** No valid copy: restore the index from a snapshot (or re-index from the database). Then set replicas ≥ 1. Meanwhile check that the app isn't silently showing partial results.
6. **Export of all 3 million documents times out at page 1,000.** Switch to `search_after` + PIT, in batches of 1,000–10,000, with a unique sort; or run a `scroll`/`_reindex` to a file-friendly target.
7. **The "documents per type" counts in the dashboard are slightly off.** `terms` aggregation over many shards with a small `shard_size`; check `doc_count_error_upper_bound`, raise `shard_size`, or use a composite aggregation.
8. **The daily report counts IST documents on the wrong day.** Add `time_zone: "Asia/Kolkata"` to the date_histogram.
9. **Bulk indexing nightly loses ~0.1% of documents and no one noticed.** The job ignores item errors (mapping errors, 429s). Log and retry failed items; fix the mapping; alert on `errors: true`.
10. **CPU spikes when users type in the search box.** Every keystroke runs a leading-wildcard or fuzzy query. Use an edge n-gram field (or `search_as_you_type` / completion suggester), debounce in the UI, and cache.
11. **One tenant's searches are slow, others fine.** Custom routing put that big tenant on one hot shard. Give big tenants their own index, or use routing partitions (`routing_partition_size`, from memory).
12. **A Tamil search for "சான்றிதழ்கள்" misses documents with "சான்றிதழ்".** No Tamil stemmer: add an edge n-gram sub-field or a synonym list, or the ICU plugin for normalisation; test with `_analyze`.

## 22. Practice tasks
- Practice set: [day-18-practice-problems.md](day-18-practice-problems.md) (3 estimates, 3 design questions, 6 Java problems: boolean search on an inverted index, an autocomplete analyzer, fuzzy AUTO, from/size vs search_after, the inexact terms aggregation, a time-zoned date histogram).
- On your work cluster (read-only!): run `GET _cluster/health`, `GET _cat/indices?v&s=store.size:desc`, `GET <index>/_mapping`, and `GET <index>/_analyze` on a real document number. Find one `text` field without a `keyword` sub-field that someone sorts on.

## 23. Quick revision
- Inverted index: term → posting list; analyzer = char filters → tokenizer → token filters; the same analyzer at index and search time (unless you set `search_analyzer`).
- `text` (analysed) vs `keyword` (exact, doc values); explicit mappings; types can't change; 12.7 into long is indexed as 12.
- Durable at OK (translog), searchable after refresh (1 s); GET by id is real-time; `if_seq_no` for optimistic locking; bulk items fail individually.
- `match` vs `term`; bool must (score) / filter (no score, cached) / should (bonus) / must_not.
- BM25 = 2.2 × idf × tf; idf = ln(1 + (N − n + 0.5)/(n + 0.5)); tf = f/(f + 1.2 × (0.25 + 0.75 × dl/avgdl)); per-shard idf; lengths quantised.
- Aggregations on keyword/number/date; terms is approximate across shards; cardinality is approximate; time_zone for days.
- Pagination: from+size ≤ 10,000; search_after + PIT for deep pages.
- shard = floorMod(murmur3(_routing), primaries); green/yellow/red; replicas never on the same node as their primary; red with no replica → partial results with HTTP 200.
- Mapping change = new index + reindex + atomic alias swap.
- Slow: profile, slow log, hot threads, avoid leading wildcards and deep paging.
- Java: `elasticsearch-java` (typed, `ElasticsearchException`), one client per app; Spring Data `@Document` on the alias, own your mappings.
