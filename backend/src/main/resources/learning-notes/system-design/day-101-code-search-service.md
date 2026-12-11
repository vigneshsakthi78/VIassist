# System Design Day 101: A Code Search Service, like GitHub code search, Sourcegraph or Google's old Code Search (let developers search **every line of code in millions of repositories** by **exact text or regular expression**, get **every matching line** back in well under a second, and see a file's new content **within minutes of a push**; never miss a match, never show a line that doesn't match, and never show a deleted file)

**Goal:**
- Design code search end to end: **content-addressed blobs** (a file copied into a thousand forks is indexed once), a **trigram index** (every three-character sequence → the documents that contain it), a **query planner** that turns a regular expression into an AND/OR of trigrams, **candidate verification** with a real regex engine, **base + delta segments** for freshness, a **live path map** so deleted and edited files disappear at once, sharding with **fan-out to every shard**, and ranking with an early stop after the first page.
- Understand why an ordinary search engine (Day 48's word index) is the wrong tool: code is searched by **substrings and punctuation** (`.get(`, `->`, `TODO(`), case matters sometimes, regular expressions are common, and a "word" can be `getUserById2`.
- Know the numbers: tens of terabytes of unique code, an index about half the size of the content, a CPU budget of tens of core-milliseconds per query per shard, and what scanning, regexes, index building and posting-list intersection cost in Java.
- Ready for: "Design GitHub code search", "How do you search with a regex across 10 TB?", "What is a trigram index?", "How do you keep the index fresh after a push?", "Why not Elasticsearch?", "What do you do with a query like `a.*b`?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real code search system or repository was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The corpus in the simulation is generated: Java-like lines built from a vocabulary of 2,000 made-up words with a skewed frequency, in 60 repositories, a quarter of which are forks.
  - What I say about named companies and tools is as I know it from their public writing.
- `CodeSearchEstimates` and `CodeSearchSim` print the same output every run: the same md5 on 6 runs (`a6e6dcb3` and `46d508db`), and the pasted outputs are a 7th run.
- `CodeSearchBench` times scanning, index building, intersection and postings decoding (best of 5 inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`CodeSearchSim`), with its checks:** 4 seeded worlds. Each has about 1,300 files (about 1.2 MB) in 60 repositories, then 10 days of changes: 3% of files edited, 1% added and 0.5% deleted each day. The index is rebuilt in full on day 6; on the other days new content goes to a **delta segment**. Each day 40 queries of 8 kinds: literals, case-insensitive literals, 2-character literals, `a.*b` regexes, alternations `(x|y)z`, an optional character `ab?c`, a digit class `word[0-9]`, and absent strings.
  - **The truth:** every query is also answered by brute force, a regex scan of every line of every live file. The service's answer (every `path:line`) must be **exactly** that list: nothing missed, nothing false, no duplicates.
  - **10 planted bugs** must each fail that check.
  - The queries are small syntax trees that the program builds, not regex text it parses; the Java regex given to `java.util.regex` is generated from the same tree.
- **What I changed after a run:**
  - **The first corpus was too uniform.** I built identifiers from 32 fixed words, so almost every query matched a large share of files (candidates 32% to 98% of documents per query type). I switched to 2,000 made-up words with a skewed frequency. The same run showed "106%" candidates for full scans: the denominator was the live documents, while a full scan covers every indexed document, including old versions still in the base segment. The denominator is now the indexed documents.
  - **The first version was too slow** (more than 4 minutes, and I stopped it before the bug runs finished). It split every file into lines on every query, and every full scan built a set of all postings. Lines are now split once per document and each segment keeps a list of its documents. I also made the corpus smaller (90 → 60 repositories, shorter files), used 40 queries a day instead of 60 and 3 extra worlds instead of 4, and computed the brute-force truth once per world, because it doesn't depend on the bugs. The run takes about 30 s.
  - **`LAST_TRIGRAM_DROPPED` was first caught by 0 queries.** The index then covered the whole file, so the dropped trigram was always the file's last one, which includes the final newline, and no query contains a newline. Matches never cross lines, so I changed the design to index each line separately (no trigram spans a newline), and the bug now drops the last trigram of every line: 47,667 missed lines.
  - **Alternation queries first found almost nothing** (7 matching lines in 35 queries), because I joined two random words. They are now built from an identifier on a real line: `(prefix|other word)rest`.

## 1. The problem
> **In one line:** find every line, in every file of every repository, that matches a string or a regular expression, fast enough to feel instant, without reading all the code for each query.
>
> **Picture:** a library with 20 billion pages. Reading every page for each question takes days. So you keep a card for every three-letter combination ("ret", "etu", "tur") listing the pages that contain it. To find "return", you take the cards for "ret", "etu", "tur" and "urn", keep only the pages on all four, and read just those pages to be sure.

**Who uses it and how:**
- A developer looks for every caller of `deprecatedPaymentApi(` across the company before deleting it.
- A security engineer searches for `AKIA[0-9A-Z]{16}` (a leaked cloud key pattern) across every repository.
- Someone wants an example of how others use `CompletableFuture.allOf(` with `orTimeout`.

**What makes it different from web search:**
- **Exactness:** the answer is every match, not "the best ten pages". Missing a caller can break production; showing a non-match wastes time.
- **Substrings and symbols:** `->`, `::`, `.get(`, `i++)` matter. Splitting text into words throws them away.
- **Regular expressions** are first-class.
- **Duplication:** forks, vendored libraries and copied files mean the same content appears in many places.
- **Change:** code changes with every push, and people expect to find what they pushed minutes ago.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Blob** | One file content, identified by its hash (Git already does this: a blob SHA). Many paths in many repositories can point to the same blob. |
| **Content addressing / dedup** | Store and index each blob once, and keep a separate map from (repository, path) to blob. |
| **Trigram** | Three consecutive characters, e.g. `ret`, `et `, `t;`. A literal of length n contains n − 2 trigrams. |
| **Trigram index** | trigram → sorted list of blob ids that contain it (a **posting list**). An inverted index over trigrams instead of words. |
| **Query plan** | The trigram condition a query implies: an AND of terms, each an OR of literals, each literal an AND of its trigrams. A query with no usable literal of length ≥ 3 has **no** condition: full scan. |
| **Candidates** | The blobs that satisfy the plan. A **superset** of the real matches: the index can say "maybe", never "yes". |
| **Verification** | Running the real regex on the candidates' lines. It removes false candidates. |
| **Segment** | An immutable piece of the index. A large **base** segment from the last full build, plus small **delta** segments for content added since. |
| **Live path map** | (repository, path) → blob for what is in the repositories **now**. Results are expanded through it, so a blob no live file points to is never shown. |
| **Tombstone** | A record that a file was deleted (or a blob is no longer referenced), applied before the next rebuild removes it physically. |
| **Fan-out** | Sending one query to every shard, because any shard can hold matches. |
| **Galloping (exponential) search** | Intersecting a short list with a long one by jumping ahead 1, 2, 4, 8… positions and then binary searching, instead of walking the long list. |

## 3. Step 1: requirements
**Functional:**
- Search by literal (case-sensitive or not) and by regular expression, across all repositories or restricted by repository, path, language or organisation.
- Return every matching line with its path and line number, a few lines of context, and the total count; page through results.
- Respect permissions: private repositories only for people who can read them.
- New and changed content searchable within minutes of a push; deleted files and old versions never shown.

**Non-functional:**
- **Exact:** no missed and no false matches for the indexed content. This is the property the simulation checks.
- **Latency:** p50 under 200 ms and p99 under 1–2 s for normal queries.
- **Freshness:** a push visible in under 5 minutes.
- **Cost:** index plus content around the size of the unique content, not many times it.
- **Protection:** expensive queries (no trigrams, catastrophic regexes) must not take the fleet down.

**Out of scope today:** semantic or AI search, symbol navigation ("go to definition"), and searching every branch and every commit (history multiplies the size; mention it as an extension).

## 4. Step 2: estimates
> **In one line:** about 27 TB of unique code after removing copies; the index and content fit on a few dozen hosts, but every query visits every shard, so each shard gets only tens of core-milliseconds per query, and the trigram filter must cut the data to read by a factor of about a million.
>
> **Picture:** a city-wide search party: every district (shard) must search its part for every request, so each district gets only a few seconds per request.

```java
// Back-of-the-envelope numbers for a code search service over public repositories. Every input is an assumption, printed with its result.
public class CodeSearchEstimates {
    static String f(double x) { return String.format("%,.0f", x); }
    static String g(double x) { return String.format("%,.1f", x); }
    public static void main(String[] a) {
        double repos = 50e6, filesPerRepo = 400, avgFile = 4_000;            // default branches only
        double files = repos * filesPerRepo, raw = files * avgFile;
        System.out.println("== corpus ==");
        System.out.println("files: " + f(repos) + " repos x " + f(filesPerRepo) + " files = " + f(files) + " files; x " + f(avgFile) + " bytes = " + g(raw / 1e12) + " TB raw");
        double skipped = 0.15, dup = 0.60;
        double kept = raw * (1 - skipped), unique = kept * (1 - dup);
        System.out.println("skip binaries, files over 1 MB and vendored folders (assume " + f(skipped * 100) + "% of bytes): " + g(kept / 1e12) + " TB; content-addressed, so copies and forks are stored once (assume " + f(dup * 100) + "% duplicate bytes): " + g(unique / 1e12) + " TB unique");
        double uniqueDocs = files * (1 - dup);
        System.out.println("unique documents: about " + g(uniqueDocs / 1e9) + " billion (same duplicate share as bytes)");
        double indexRatio = 0.5, contentRatio = 0.35, stored = unique * (indexRatio + contentRatio);
        System.out.println("stored per copy: trigram index " + indexRatio + " x content + compressed content " + contentRatio + " x = " + g(stored / 1e12) + " TB");
        double perHost = 1.5e12, replicas = 2; int shards = (int) Math.ceil(stored / perHost);
        System.out.println("shards: " + g(stored / 1e12) + " TB / 1.5 TB of NVMe per host = " + shards + " shard hosts; x " + (int) replicas + " replicas = " + (int) (shards * replicas) + " hosts");
        double contentPerShard = unique / shards;
        System.out.println("unique content per shard: " + g(contentPerShard / 1e12) + " TB (" + g(uniqueDocs / shards / 1e6) + " million documents)");
        System.out.println("== queries ==");
        double users = 2e6, perUser = 15, qpd = users * perUser, avg = qpd / 86_400, peak = avg * 4;
        System.out.println(f(users) + " daily searchers x " + f(perUser) + " queries = " + f(qpd) + "/day = " + f(avg) + "/s average, " + f(peak) + "/s at a 4x peak");
        System.out.println("every query goes to every shard (any file can match): " + f(peak * shards) + " shard requests/s; per replica " + f(peak / replicas) + "/s");
        double cores = 32, coreMsPerQuery = cores * 1000 / (peak / replicas);
        System.out.println("CPU budget: " + (int) cores + " cores per host / " + f(peak / replicas) + " queries/s = " + g(coreMsPerQuery) + " core-ms per query per shard");
        double regexScan = 200e6;                                           // bytes/s per core for line-by-line regex verification (assumed; section 11 measures it)
        double maxBytes = coreMsPerQuery / 1000 * regexScan, frac = maxBytes / contentPerShard;
        System.out.println("verification at an assumed 200 MB/s per core can read " + g(maxBytes / 1e6) + " MB per query per shard = " + String.format("%.6f", frac * 100) + "% of the shard's content");
        System.out.println("so the trigram filter (and stopping after the first page of results) must leave at most that fraction of candidates for an average query");
        double fullScan = unique / (regexScan * cores * shards);
        System.out.println("a query with no usable trigram (\"ab\", or \".*\"): " + g(unique / 1e12) + " TB / (200 MB/s x " + (int) cores + " cores x " + shards + " hosts) = " + f(fullScan) + " s of the whole fleet -> refuse it unless it is scoped to a repository");
        double perRepo = unique / repos;
        System.out.println("scoped to one repository: about " + f(perRepo / 1e3) + " KB of unique content -> " + g(perRepo / regexScan * 1000) + " ms");
        System.out.println("== indexing ==");
        double pushes = 5e6, filesPerPush = 6, newBytes = pushes * filesPerPush * avgFile;
        System.out.println(f(pushes) + " pushes/day x " + (int) filesPerPush + " changed files x " + f(avgFile) + " bytes = " + g(newBytes / 1e9) + " GB/day = " + g(newBytes / 86_400 / 1e6) + " MB/s of new content");
        double buildSpeed = 20e6;                                           // bytes/s per core to extract and sort trigrams (assumed; section 11 measures it)
        System.out.println("at an assumed 20 MB/s per core, the stream of changes needs " + g(newBytes / 86_400 / buildSpeed) + " core(s); a full rebuild of " + g(unique / 1e12) + " TB needs " + f(unique / buildSpeed / 3600) + " core-hours ("
            + f(unique / buildSpeed / 3600 / 1000 * 60) + " minutes on 1,000 cores)");
        double trigramsAscii = Math.pow(95, 3);
        System.out.println("distinct trigrams: at most 95^3 = " + f(trigramsAscii) + " for printable ASCII; the commonest (like \"ret\") appear in most documents: a bitmap of " + g(uniqueDocs / shards / 8 / 1e6) + " MB per shard each");
    }
}
```

Real output (JDK 21):

```text
== corpus ==
files: 50,000,000 repos x 400 files = 20,000,000,000 files; x 4,000 bytes = 80.0 TB raw
skip binaries, files over 1 MB and vendored folders (assume 15% of bytes): 68.0 TB; content-addressed, so copies and forks are stored once (assume 60% duplicate bytes): 27.2 TB unique
unique documents: about 8.0 billion (same duplicate share as bytes)
stored per copy: trigram index 0.5 x content + compressed content 0.35 x = 23.1 TB
shards: 23.1 TB / 1.5 TB of NVMe per host = 16 shard hosts; x 2 replicas = 32 hosts
unique content per shard: 1.7 TB (500.0 million documents)
== queries ==
2,000,000 daily searchers x 15 queries = 30,000,000/day = 347/s average, 1,389/s at a 4x peak
every query goes to every shard (any file can match): 22,222 shard requests/s; per replica 694/s
CPU budget: 32 cores per host / 694 queries/s = 46.1 core-ms per query per shard
verification at an assumed 200 MB/s per core can read 9.2 MB per query per shard = 0.000542% of the shard's content
so the trigram filter (and stopping after the first page of results) must leave at most that fraction of candidates for an average query
a query with no usable trigram ("ab", or ".*"): 27.2 TB / (200 MB/s x 32 cores x 16 hosts) = 266 s of the whole fleet -> refuse it unless it is scoped to a repository
scoped to one repository: about 544 KB of unique content -> 2.7 ms
== indexing ==
5,000,000 pushes/day x 6 changed files x 4,000 bytes = 120.0 GB/day = 1.4 MB/s of new content
at an assumed 20 MB/s per core, the stream of changes needs 0.1 core(s); a full rebuild of 27.2 TB needs 378 core-hours (23 minutes on 1,000 cores)
distinct trigrams: at most 95^3 = 857,375 for printable ASCII; the commonest (like "ret") appear in most documents: a bitmap of 62.5 MB per shard each
```

- **Dedup matters most:** 68 TB becomes 27 TB with my assumed 60% of copies. The simulation's small corpus had 19.5% identical files (a quarter of its repositories are forks with 10% of files changed); real forks and vendored code push the share much higher (an assumption I didn't check).
- **Index size:** the simulation measured postings at 2.13 × content as plain `int[]` and 0.54 × after delta + varint compression (section 9); a real index also stores positions or line offsets, so I assumed 0.5 × for the index alone.
- **The CPU budget is the real constraint:** 46 core-ms per query per shard means verification can read about 9 MB per query per shard, about 0.0005% of the shard's content. That is why ranking with an early stop matters: most people look at the first page, so a shard can stop after finding enough good matches.
- **Queries with no trigram cost minutes of the whole fleet:** refuse them unless scoped to a repository (2.7 ms there).
- **Indexing is cheap; freshness is the hard part:** 1.4 MB/s of new content needs a fraction of a core, but getting it searchable in minutes needs delta segments (section 10).

## 5. Step 3: the API
```http
GET /search/code?q=deprecatedPaymentApi%28&type=literal&case=sensitive&repo=org/*&lang=java&page=1&per_page=50
200 OK
{
  "query": "deprecatedPaymentApi(", "total": 1834, "total_exact": true, "took_ms": 142,
  "results": [
    { "repo": "acme/billing", "path": "src/main/java/acme/Pay.java", "blob": "9f2c…", "line": 118,
      "text": "        return deprecatedPaymentApi(order, retry);", "context": { "before": ["…"], "after": ["…"] } }
  ],
  "next_page": "eyJzaGFyZCI6MTIsImJsb2IiOjQ0MjF9"
}

GET /search/code?q=/AKIA[0-9A-Z]{16}/&type=regex
400 Bad Request   { "error": "query_too_broad", "hint": "add a literal of at least 3 characters or restrict to a repository" }
```
- `type=regex` uses a restricted syntax (RE2-style: no backreferences, so matching is linear time).
- `total_exact: false` when shards stopped early; show "about 1,800".
- The page cursor encodes where each shard stopped, so page 2 doesn't recompute page 1.
- Indexing is internal: `POST /index/push {repo, before, after}` from the Git server's push hook (or a queue of push events).

## 6. Step 4: the data model
| Store | Key → value | Notes |
|---|---|---|
| **Blob store** | blob SHA → content (compressed) | Immutable; verification and snippets read it. Often co-located with the shard that indexes the blob. |
| **Trigram index segments** | trigram → posting list of blob ids (delta + varint), per segment | Immutable files, memory-mapped; base + deltas. |
| **Path map** | (repo id, path) → blob SHA, plus language and size | Changes with every push; small rows; a key-value store or a table. |
| **Blob → paths** | blob SHA → list of (repo, path) | The reverse map, needed to expand a matching blob into results. Derived from the path map. |
| **Repository metadata** | repo id → name, visibility, stars, default branch, last indexed commit | For filters, permissions and ranking. |
| **Index catalogue** | shard → list of segments (base, deltas) with their blob ranges and versions | What a shard should be serving. |

**Shard key:** by **blob id** (hash), not by repository. Duplicated content then lives on one shard, shards stay even (a huge monorepo doesn't make a hot shard), and a push touches only the shards of its changed blobs. The price: every query fans out to every shard. Sharding by repository would let repository-scoped queries hit one shard, but global queries fan out anyway and shard sizes become very uneven.

## 7. Step 5: the high-level design
```text
 push ──► Git servers ──push event──► Index queue ──► Indexers ──► delta segment ──► Shard servers (base + deltas, mmap)
                │                                        │                              ▲
                │                                        └──► path map / blob→paths ─────┤
                └──► blob store (by SHA) ◄─────────────────────────────── snippets ───────┤
                                                                                         │
 user ──► API gateway (auth, limits) ──► Query service: parse → plan → fan-out ──────────┘
                                              ◄── per-shard top-k + counts ── merge, rank, page
```
- **Query service:** parses the query, rejects or scopes ones without trigrams, computes the plan once, sends it to every shard with the filters and permissions (allowed repository set or a visibility rule), merges the shards' ranked partial results.
- **Shard server:** evaluates the plan on its segments (posting-list intersections and unions), verifies candidates in rank order, expands matching blobs to live paths that pass the filters, stops at the page size plus a margin, returns lines and a count (exact or estimated).
- **Indexers:** for each push, list the changed paths (`git diff --name-only before after`), read new blobs, skip binaries and huge files, write a new delta segment every minute or so, and update the path map. A background job merges deltas into a new base.

## 8. Deep dive: the trigram index and query planning
> **In one line:** a literal needs all of its trigrams; `.*`, optional parts and character classes break a literal into separate pieces; an alternation becomes an OR; and anything shorter than three characters gives no condition at all.
>
> **Picture:** a search warrant listing which index cards must all be present; the lawyer (the regex engine) still checks each page in court.

**Planning examples** (the rules the simulation implements):

| Query | Plan | Why |
|---|---|---|
| `getUser(` | `get` ∧ `etU` ∧ `tUs` ∧ `Use` ∧ `ser` ∧ `er(` | a literal needs all its trigrams |
| `return.*Total` | (trigrams of `return`) ∧ (trigrams of `Total`) | `.*` splits the literal; both pieces must be present on the line |
| `(fetch\|load)User` | (`fetch` ∨ `load`) ∧ `User` | an alternation is an OR; each branch needs its own trigrams |
| `colou?r` | `col` ∧ `olo` | `u?` splits the run: `colo` and `r`; `r` is too short |
| `count[0-9]` | trigrams of `count` | a class gives no trigram (Russ Cox's version expands small classes into ORs) |
| `ab` | none → full scan | fewer than three characters |
| `(?i)Retry` | trigrams of `retry` in a lower-cased index | case-folded index; verification applies the real case rule |

- **Case:** index lower-cased text. A case-sensitive query uses the lower-cased trigrams too (still a superset) and verification checks the case. The simulation's `CASE_SENSITIVE_INDEX` bug indexes raw text but looks up lower-cased trigrams: 67,192 missed lines.
- **Superset rule:** every step of planning must only ever **weaken** the condition (more candidates), never strengthen it. Treating `x?` as a required `x` (`OPTIONAL_AS_LITERAL`) or an alternation as an AND (`ALT_AS_AND`) strengthens it, and matches disappear without any error.
- **Execution:** intersect the shortest posting lists first; use galloping when one list is much shorter (section 11: 1,000 × 10,000,000 in 0.29–0.32 ms instead of 3.73–4.01 ms). Unions merge.
- **Line boundaries:** matches are per line, so the simulation indexes trigrams within lines only. That also makes the index slightly smaller.

## 9. The simulation: exact results under forks, edits, deletes and deltas
> **In one line:** across 4 worlds and 1,600 queries of 8 kinds, the index + verification answer equals a brute-force regex scan line for line; each of 10 planted bugs breaks that, most of them silently (missed lines, no errors).
>
> **Picture:** an auditor re-reading every page by hand after each search and comparing lists.

```java
import java.util.*;
import java.util.regex.*;

// A code search service in miniature: content-addressed blobs (forks share them), a trigram index (base + delta + live path map),
// queries as small syntax trees -> a trigram plan (AND / OR) -> candidates -> regex verification line by line.
// Every query's result is compared with a brute-force regex scan of the live files. Deterministic (seeded).
public class CodeSearchSim {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- the corpus ----------
    static final String[] SYL = {"ka", "lo", "mer", "tri", "zen", "pa", "dor", "vi", "qu", "sel", "ton", "ra", "mi", "fex", "gor", "ul", "bin", "cha", "dex", "en",
        "ho", "jun", "kel", "lum", "nor", "op", "pri", "sto", "tal", "ver", "wex", "yo", "zu", "ash", "bel", "cor", "dra", "fin", "gal", "hex"};
    static final String[] PARTS = new String[2000];                // the vocabulary: 2,000 made-up words, used with a skewed (Zipf-like) frequency
    static {
        Random v = new Random(7); Set<String> seen = new LinkedHashSet<>();
        while (seen.size() < PARTS.length) { int n = 2 + v.nextInt(2); StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append(SYL[v.nextInt(SYL.length)]); seen.add(sb.toString()); }
        seen.toArray(PARTS);
    }
    static String word(Random r) { return PARTS[(int) (Math.pow(r.nextDouble(), 2.5) * PARTS.length)]; }
    static final String[] TYPES = {"int", "long", "String", "boolean", "List<String>", "Map<String, Integer>", "Optional<User>", "double"};
    static String ident(Random r, boolean upperFirst) {
        int n = 1 + r.nextInt(3); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) { String p = word(r); sb.append(i == 0 && !upperFirst ? p : Character.toUpperCase(p.charAt(0)) + p.substring(1)); }
        if (r.nextInt(6) == 0) sb.append(r.nextInt(100));
        return sb.toString();
    }
    static String line(Random r) {
        switch (r.nextInt(10)) {
            case 0: return "public " + TYPES[r.nextInt(TYPES.length)] + " " + ident(r, false) + "(" + TYPES[r.nextInt(TYPES.length)] + " " + ident(r, false) + ") {";
            case 1: return "    return " + ident(r, false) + " + " + ident(r, false) + ";";
            case 2: return "    // TODO " + word(r) + " " + word(r) + " before release";
            case 3: return "    " + TYPES[r.nextInt(TYPES.length)] + " " + ident(r, false) + " = " + ident(r, false) + "." + ident(r, false) + "();";
            case 4: return "    if (" + ident(r, false) + " > " + r.nextInt(1000) + ") throw new " + ident(r, true) + "Exception(\"" + word(r) + " failed\");";
            case 5: return "    log.info(\"" + ident(r, false) + "={}\", " + ident(r, false) + ");";
            case 6: return "import com.example." + word(r) + "." + ident(r, true) + ";";
            case 7: return "    private static final int " + ident(r, false).toUpperCase() + "_MAX = " + r.nextInt(10000) + ";";
            case 8: return "    }";
            default: return "    String url = \"https://api.example.com/v" + (1 + r.nextInt(3)) + "/" + word(r) + "\";";
        }
    }
    static String file(Random r) { int n = 6 + r.nextInt(25); StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) sb.append(line(r)).append('\n'); return sb.toString(); }

    // ---------- the index ----------
    static int tri(char a, char b, char c) { return (a & 0xff) << 16 | (b & 0xff) << 8 | (c & 0xff); }
    static final class Segment {                                   // an immutable index segment: trigram -> sorted blob ids
        final Map<Integer, int[]> post = new HashMap<>(); long postings; final int[] all;   // all = every blob id in the segment, for full scans
        Segment(Map<Integer, String> blobs) {
            Map<Integer, List<Integer>> tmp = new HashMap<>();
            List<Integer> ids = new ArrayList<>(blobs.keySet()); Collections.sort(ids); all = ids.stream().mapToInt(Integer::intValue).toArray();
            for (int id : ids) {
                String s = blobs.get(id), t = bug("CASE_SENSITIVE_INDEX") ? s : s.toLowerCase(Locale.ROOT);
                Set<Integer> seen = new HashSet<>();
                for (String ln : t.split("\n")) {                  // matches never cross a line, so no trigram spans a newline
                    int end = bug("LAST_TRIGRAM_DROPPED") ? ln.length() - 3 : ln.length() - 2;
                    for (int i = 0; i < end; i++) seen.add(tri(ln.charAt(i), ln.charAt(i + 1), ln.charAt(i + 2)));
                }
                for (int g : seen) tmp.computeIfAbsent(g, k -> new ArrayList<>()).add(id);
            }
            for (var e : tmp.entrySet()) { int[] a = e.getValue().stream().mapToInt(Integer::intValue).toArray(); post.put(e.getKey(), a); postings += a.length; }
        }
        int[] get(int g) { return post.getOrDefault(g, new int[0]); }
    }
    static int[] intersect(int[] a, int[] b) {
        int[] out = new int[Math.min(a.length, b.length)]; int i = 0, j = 0, k = 0;
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { out[k++] = a[i]; i++; j++; }
            else if (bug("INTERSECT_SKIP")) { i++; j++; }
            else if (a[i] < b[j]) i++; else j++;
        }
        return Arrays.copyOf(out, k);
    }
    static int[] union(int[] a, int[] b) {
        int[] out = new int[a.length + b.length]; int i = 0, j = 0, k = 0;
        while (i < a.length || j < b.length) {
            if (j == b.length || (i < a.length && a[i] < b[j])) out[k++] = a[i++];
            else if (i == a.length || b[j] < a[i]) out[k++] = b[j++];
            else { out[k++] = a[i]; i++; j++; }
        }
        return Arrays.copyOf(out, k);
    }

    // ---------- queries: tiny syntax trees ----------
    record Atom(char kind, String s, List<String> alts) {}       // L literal, S .*, O optional char, C [0-9], A (alt|alt)
    record Query(String type, List<Atom> atoms, boolean ci) {
        String regex() {
            StringBuilder sb = new StringBuilder(ci ? "(?i)" : "");
            for (Atom a : atoms) switch (a.kind()) {
                case 'L' -> sb.append(Pattern.quote(a.s()));
                case 'S' -> sb.append(".*");
                case 'O' -> sb.append(Pattern.quote(a.s())).append('?');
                case 'C' -> sb.append("[0-9]");
                default -> { StringJoiner j = new StringJoiner("|", "(?:", ")"); for (String x : a.alts()) j.add(Pattern.quote(x)); sb.append(j); }
            }
            return sb.toString();
        }
    }
    // plan: a list of AND terms; each term is an OR of literal strings (each string = AND of its trigrams). Empty plan = no constraint.
    static List<List<String>> plan(Query q) {
        List<List<String>> terms = new ArrayList<>(); StringBuilder run = new StringBuilder();
        Runnable flush = () -> { if (run.length() >= 3) terms.add(List.of(run.toString())); run.setLength(0); };
        for (Atom a : q.atoms()) {
            switch (a.kind()) {
                case 'L' -> run.append(a.s());
                case 'O' -> { if (bug("OPTIONAL_AS_LITERAL")) run.append(a.s()); else flush.run(); }
                case 'A' -> {
                    flush.run();
                    if (bug("ALT_AS_AND")) { for (String x : a.alts()) if (x.length() >= 3) terms.add(List.of(x)); }
                    else if (a.alts().stream().allMatch(x -> x.length() >= 3)) terms.add(a.alts());
                }
                default -> flush.run();
            }
        }
        flush.run();
        return terms;
    }
    static int[] lookup(String lit, List<Segment> segs) {          // blobs that contain every trigram of lit, over all segments
        String t = lit.toLowerCase(Locale.ROOT); int[] acc = null;
        for (Segment seg : segs) {
            int[] s = null;
            for (int i = 0; i + 3 <= t.length(); i++) { int[] p = seg.get(tri(t.charAt(i), t.charAt(i + 1), t.charAt(i + 2))); s = s == null ? p : intersect(s, p); if (s.length == 0) break; }
            acc = acc == null ? s : union(acc, s);
        }
        return acc;
    }

    // ---------- the service state ----------
    static final class Service {
        final Map<String, Integer> blobOf = new HashMap<>();         // content -> blob id (content addressing)
        final List<String> blobText = new ArrayList<>(); final List<String[]> blobLines = new ArrayList<>();
        final TreeMap<String, Integer> live = new TreeMap<>();      // path -> blob id (what is in the repos now)
        Segment base; Segment delta; int baseUpTo;                   // blobs < baseUpTo are in base; the rest in delta
        Map<Integer, List<String>> snapshotPaths = new HashMap<>(); // blob -> paths at the last full build (for the STALE_PATHS bug)
        int blob(String content) { return blobOf.computeIfAbsent(content, c -> { blobText.add(c); blobLines.add(c.split("\n", -1)); return blobText.size() - 1; }); }
        void rebuild() {
            Map<Integer, String> m = new HashMap<>(); Set<Integer> used = new HashSet<>(live.values());
            for (int id : used) m.put(id, blobText.get(id));
            base = new Segment(m); baseUpTo = blobText.size(); delta = new Segment(Map.of());
            snapshotPaths = new HashMap<>(); for (var e : live.entrySet()) snapshotPaths.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        }
        void refreshDelta() {                                       // new blobs since the last rebuild go to a small delta segment
            Map<Integer, String> m = new HashMap<>(); Set<Integer> used = new HashSet<>(live.values());
            for (int id : used) if (id >= baseUpTo) m.put(id, blobText.get(id));
            delta = new Segment(m);
        }
        Map<Integer, List<String>> pathsByBlob() { Map<Integer, List<String>> m = new HashMap<>(); for (var e : live.entrySet()) m.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey()); return m; }
    }
    static int candidatesLast, fullScans;
    static List<String> search(Service sv, Query q, Map<Integer, List<String>> paths) {
        List<Segment> segs = bug("DELTA_IGNORED") ? List.of(sv.base) : List.of(sv.base, sv.delta);
        List<List<String>> p = plan(q); int[] cand = null;
        for (List<String> term : p) {
            int[] t = null; for (String lit : term) { int[] x = lookup(lit, segs); t = t == null ? x : union(t, x); }
            cand = cand == null ? t : intersect(cand, t);
        }
        if (cand == null) {                                         // no trigram constraint: scan every indexed blob
            fullScans++;
            if (bug("SHORT_QUERY_NOTHING")) cand = new int[0];
            else { cand = new int[0]; for (Segment s : segs) cand = union(cand, s.all); }
        }
        candidatesLast = cand.length;
        Pattern pat = Pattern.compile(q.regex()); Matcher m = pat.matcher("");
        String longest = q.atoms().stream().filter(a -> a.kind() == 'L').map(Atom::s).max(Comparator.comparingInt(String::length)).orElse("");
        List<String> out = new ArrayList<>();
        for (int id : cand) {
            List<String> ps = bug("STALE_PATHS") ? sv.snapshotPaths.getOrDefault(id, paths.getOrDefault(id, List.of())) : paths.getOrDefault(id, List.of());
            if (ps.isEmpty()) continue;                             // an old blob that no live file points to any more
            String[] lines = sv.blobLines.get(id); List<Integer> hits = new ArrayList<>();
            for (int i = 0; i < lines.length; i++) {
                boolean ok = bug("LITERAL_ONLY_VERIFY") ? lines[i].contains(longest) : m.reset(lines[i]).find();
                if (ok) hits.add(i + 1);
            }
            if (hits.isEmpty()) continue;
            for (String path : bug("FIRST_PATH_ONLY") ? ps.subList(0, 1) : ps) for (int h : hits) out.add(path + ":" + h);
        }
        Collections.sort(out);
        return out;
    }
    static List<String> brute(Service sv, Query q) {                // the truth: scan every live file line by line
        Matcher m = Pattern.compile(q.regex()).matcher(""); List<String> out = new ArrayList<>();
        for (var e : sv.live.entrySet()) {
            String[] lines = sv.blobLines.get(e.getValue());
            for (int i = 0; i < lines.length; i++) if (m.reset(lines[i]).find()) out.add(e.getKey() + ":" + (i + 1));
        }
        Collections.sort(out);
        return out;
    }

    // ---------- query generator ----------
    static Query genQuery(Random r, Service sv, List<String> paths) {
        String text = sv.blobText.get(sv.live.get(paths.get(r.nextInt(paths.size()))));
        String[] lines = text.split("\n"); String ln = lines[r.nextInt(lines.length)].strip();
        while (ln.length() < 6) ln = lines[r.nextInt(lines.length)].strip() + " x" + ln;
        int k = r.nextInt(100);
        if (k < 30) { int a = r.nextInt(ln.length() - 3), b = Math.min(ln.length(), a + 3 + r.nextInt(18)); return new Query("literal", List.of(new Atom('L', ln.substring(a, b), null)), false); }
        if (k < 42) { int a = r.nextInt(ln.length() - 3), b = Math.min(ln.length(), a + 4 + r.nextInt(10)); String s = ln.substring(a, b);
            StringBuilder t = new StringBuilder(); for (char c : s.toCharArray()) t.append(r.nextBoolean() ? Character.toUpperCase(c) : Character.toLowerCase(c));
            return new Query("case-insensitive", List.of(new Atom('L', t.toString(), null)), true); }
        if (k < 50) { int a = r.nextInt(ln.length() - 2); return new Query("short (2 chars)", List.of(new Atom('L', ln.substring(a, a + 2), null)), false); }
        if (k < 64) { String[] w = ln.split("[^A-Za-z]+"); List<String> ws = new ArrayList<>(); for (String x : w) if (x.length() >= 3) ws.add(x);
            if (ws.size() >= 2) { int i = r.nextInt(ws.size() - 1); return new Query("regex a.*b", List.of(new Atom('L', ws.get(i), null), new Atom('S', null, null), new Atom('L', ws.get(i + 1 + r.nextInt(ws.size() - i - 1)), null)), false); } }
        if (k < 76) { List<String> ts = new ArrayList<>(); for (String x : ln.split("[^A-Za-z]+")) if (x.length() >= 6) ts.add(x);
            if (!ts.isEmpty()) { String tk = ts.get(r.nextInt(ts.size())); int i = 3 + r.nextInt(tk.length() - 5);   // (prefix|other word) + rest of the identifier
                List<String> alts = r.nextBoolean() ? List.of(tk.substring(0, i), word(r)) : List.of(word(r), tk.substring(0, i));
                return new Query("alternation", List.of(new Atom('A', null, alts), new Atom('L', tk.substring(i), null)), false); } }
        if (k < 86) { String w = word(r); int i = 1 + r.nextInt(w.length() - 2);
            return new Query("optional char", List.of(new Atom('L', w.substring(0, i), null), new Atom('O', w.substring(i, i + 1), null), new Atom('L', w.substring(i + 1), null)), false); }
        if (k < 93) { String w = word(r); return new Query("digit class", List.of(new Atom('L', w, null), new Atom('C', null, null)), false); }
        String miss = ""; for (int i = 0; i < 8; i++) miss += (char) ('a' + r.nextInt(26));
        return new Query("absent", List.of(new Atom('L', miss, null)), false);
    }

    // ---------- one world ----------
    static String fmt(long x) { return String.format("%,d", x); }
    static final Map<Long, List<List<String>>> TRUTH = new HashMap<>();
    static long[] world(long seed, boolean print) {               // returns {queries, results, missed, false, failingQueries}
        Random r = new Random(seed); Service sv = new Service();
        int repos = 60; List<List<String>> repoPaths = new ArrayList<>();
        for (int i = 0; i < repos; i++) {
            List<String> ps = new ArrayList<>();
            if (i >= 10 && r.nextInt(4) == 0) {                     // a fork: copy another repo, then change a few files
                int src = r.nextInt(i);
                for (String p : repoPaths.get(src)) { String np = "repo" + i + p.substring(p.indexOf('/')); String c = sv.blobText.get(sv.live.get(p)); if (r.nextInt(10) == 0) c = c + line(r) + "\n"; sv.live.put(np, sv.blob(c)); ps.add(np); }
            } else {
                int n = 8 + r.nextInt(30);
                for (int f = 0; f < n; f++) { String p = "repo" + i + "/src/" + ident(r, true) + f + ".java"; sv.live.put(p, sv.blob(file(r))); ps.add(p); }
            }
            repoPaths.add(ps);
        }
        sv.rebuild();
        long files0 = sv.live.size(), blobs0 = new HashSet<>(sv.live.values()).size(), bytesFiles = 0, bytesBlobs = 0;
        for (int id : sv.live.values()) bytesFiles += sv.blobText.get(id).length();
        for (int id : new HashSet<>(sv.live.values())) bytesBlobs += sv.blobText.get(id).length();
        if (print) {
            System.out.println("corpus: " + repos + " repos, " + fmt(files0) + " files, " + fmt(bytesFiles) + " bytes; distinct contents (blobs) " + fmt(blobs0) + " = " + fmt(bytesBlobs) + " bytes ("
                + String.format("%.1f", 100.0 * (files0 - blobs0) / files0) + "% of files are exact copies, mostly in forks)");
            long varint = 0; for (int[] a : sv.base.post.values()) { int prev = -1; for (int x : a) { int d = x - prev; prev = x; varint += d < 128 ? 1 : d < 16384 ? 2 : 3; } }
            System.out.println("index: " + fmt(sv.base.post.size()) + " distinct trigrams, " + fmt(sv.base.postings) + " postings; as int[] " + fmt(sv.base.postings * 4) + " bytes (" + String.format("%.2f", sv.base.postings * 4.0 / bytesBlobs)
                + " x content), delta + varint " + fmt(varint) + " bytes (" + String.format("%.2f", (double) varint / bytesBlobs) + " x content)");
        }
        long nq = 0, nres = 0, missed = 0, fals = 0, failingQ = 0; Map<String, long[]> byType = new TreeMap<>(); long totalCand = 0, totalCandMatched = 0;
        for (int day = 1; day <= 10; day++) {
            List<String> paths = new ArrayList<>(sv.live.keySet());
            int edits = paths.size() * 3 / 100, adds = paths.size() / 100, dels = paths.size() / 200;
            for (int e = 0; e < edits; e++) { String p = paths.get(r.nextInt(paths.size())); if (!sv.live.containsKey(p)) continue; String c = sv.blobText.get(sv.live.get(p)); String[] ls = c.split("\n"); ls[r.nextInt(ls.length)] = line(r); sv.live.put(p, sv.blob(String.join("\n", ls) + "\n")); }
            for (int e = 0; e < adds; e++) sv.live.put("repo" + r.nextInt(repos) + "/src/New" + ident(r, true) + day + "_" + e + ".java", sv.blob(file(r)));
            for (int e = 0; e < dels; e++) { String p = paths.get(r.nextInt(paths.size())); sv.live.remove(p); }
            if (day == 6) sv.rebuild(); else sv.refreshDelta();     // a full rebuild on day 6, deltas on the other days
            paths = new ArrayList<>(sv.live.keySet()); Map<Integer, List<String>> pb = sv.pathsByBlob();
            for (int qi = 0; qi < 40; qi++) {
                Query q = genQuery(r, sv, paths);
                List<String> got = search(sv, q, pb);
                List<List<String>> cache = TRUTH.computeIfAbsent(seed, k -> new ArrayList<>()); int idx = (day - 1) * 40 + qi;
                if (cache.size() <= idx) cache.add(brute(sv, q));        // the truth doesn't depend on the bugs, so it is computed once per world
                List<String> want = cache.get(idx);
                nq++; nres += want.size();
                Set<String> g = new HashSet<>(got), w = new HashSet<>(want); long mi = 0, fa = 0;
                for (String x : want) if (!g.contains(x)) mi++;
                for (String x : got) if (!w.contains(x)) fa++;
                if (got.size() != new HashSet<>(got).size()) fa += got.size() - g.size();
                missed += mi; fals += fa; if (mi + fa > 0) failingQ++;
                long[] bt = byType.computeIfAbsent(q.type(), t -> new long[4]); bt[0]++; bt[1] += candidatesLast; bt[2] += want.size(); bt[3] += sv.base.all.length + sv.delta.all.length;
                totalCand += candidatesLast; totalCandMatched += want.stream().map(x -> x.substring(0, x.lastIndexOf(':'))).map(sv.live::get).distinct().count();
            }
        }
        if (print) {
            System.out.println("10 days of changes (3% of files edited, 1% added, 0.5% deleted per day; full rebuild on day 6, a delta segment on the others), 40 queries a day:");
            for (var e : byType.entrySet()) { long[] b = e.getValue(); System.out.printf("  %-17s %3d queries, candidates %5.1f%% of indexed blobs on average, matching lines %s%n", e.getKey(), b[0], 100.0 * b[1] / b[3], fmt(b[2])); }
            System.out.println("candidate blobs " + fmt(totalCand) + ", of which contained a match " + fmt(totalCandMatched) + " (" + String.format("%.1f", 100.0 * totalCandMatched / totalCand) + "%); full scans (no trigram to use) " + fullScans);
        }
        return new long[]{nq, nres, missed, fals, failingQ};
    }
    public static void main(String[] a) {
        System.out.println("== world 1 in detail (seed 101) ==");
        long[] w = world(101, true);
        System.out.println("correct: " + fmt(w[0]) + " queries, " + fmt(w[1]) + " matching lines; missed " + w[2] + ", false " + w[3] + ", failing queries " + w[4]);
        long q = 0, res = 0, mi = 0, fa = 0, fq = 0;
        for (int s = 102; s <= 104; s++) { long[] x = world(s, false); q += x[0]; res += x[1]; mi += x[2]; fa += x[3]; fq += x[4]; }
        System.out.println("worlds 2-4 (seeds 102-104): " + fmt(q) + " queries, " + fmt(res) + " matching lines; missed " + mi + ", false " + fa + ", failing queries " + fq);
        System.out.println("== planted bugs (world 1 and 2 each) ==");
        String[] bugs = {"LITERAL_ONLY_VERIFY", "CASE_SENSITIVE_INDEX", "SHORT_QUERY_NOTHING", "LAST_TRIGRAM_DROPPED", "ALT_AS_AND", "OPTIONAL_AS_LITERAL", "INTERSECT_SKIP", "FIRST_PATH_ONLY", "STALE_PATHS", "DELTA_IGNORED"};
        int caught = 0;
        for (String b : bugs) {
            BUGS.clear(); BUGS.add(b); long m2 = 0, f2 = 0, q2 = 0;
            for (int s = 101; s <= 102; s++) { long[] x = world(s, false); m2 += x[2]; f2 += x[3]; q2 += x[4]; }
            BUGS.clear(); if (m2 + f2 > 0) caught++;
            System.out.printf("%-21s missed %s, false %s, failing queries %s of 800%n", b, fmt(m2), fmt(f2), fmt(q2));
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== world 1 in detail (seed 101) ==
corpus: 60 repos, 1,302 files, 1,181,576 bytes; distinct contents (blobs) 1,048 = 948,962 bytes (19.5% of files are exact copies, mostly in forks)
index: 6,202 distinct trigrams, 504,240 postings; as int[] 2,016,960 bytes (2.13 x content), delta + varint 512,335 bytes (0.54 x content)
10 days of changes (3% of files edited, 1% added, 0.5% deleted per day; full rebuild on day 6, a delta segment on the others), 40 queries a day:
  absent             21 queries, candidates   0.0% of indexed blobs on average, matching lines 0
  alternation        41 queries, candidates  41.9% of indexed blobs on average, matching lines 50,794
  case-insensitive   36 queries, candidates  41.6% of indexed blobs on average, matching lines 38,254
  digit class        37 queries, candidates  14.8% of indexed blobs on average, matching lines 235
  literal           112 queries, candidates  18.4% of indexed blobs on average, matching lines 55,724
  optional char      50 queries, candidates  47.3% of indexed blobs on average, matching lines 12,959
  regex a.*b         60 queries, candidates  28.3% of indexed blobs on average, matching lines 42,455
  short (2 chars)    43 queries, candidates 100.0% of indexed blobs on average, matching lines 139,438
candidate blobs 174,538, of which contained a match 112,454 (64.4%); full scans (no trigram to use) 48
correct: 400 queries, 339,859 matching lines; missed 0, false 0, failing queries 0
worlds 2-4 (seeds 102-104): 1,200 queries, 1,051,846 matching lines; missed 0, false 0, failing queries 0
== planted bugs (world 1 and 2 each) ==
LITERAL_ONLY_VERIFY   missed 72,717, false 187,539, failing queries 313 of 800
CASE_SENSITIVE_INDEX  missed 67,192, false 0, failing queries 221 of 800
SHORT_QUERY_NOTHING   missed 268,070, false 0, failing queries 83 of 800
LAST_TRIGRAM_DROPPED  missed 47,667, false 0, failing queries 71 of 800
ALT_AS_AND            missed 102,489, false 0, failing queries 79 of 800
OPTIONAL_AS_LITERAL   missed 1,198, false 0, failing queries 11 of 800
INTERSECT_SKIP        missed 334,222, false 0, failing queries 563 of 800
FIRST_PATH_ONLY       missed 104,412, false 0, failing queries 485 of 800
STALE_PATHS           missed 0, false 61,346, failing queries 406 of 800
DELTA_IGNORED         missed 71,328, false 0, failing queries 428 of 800
10/10 planted bugs caught
```

**What the output shows:**
- **Corpus and index:** 1,302 files but 1,048 distinct contents: 19.5% of files are copies (forks), indexed once. 6,202 distinct trigrams and 504,240 postings: as plain `int[]` 2.13 × the content, with delta + varint encoding 0.54 ×.
- **Selectivity by query kind:** absent strings give 0 candidates (the index alone answers them); literals 18.4% of documents on average and case-insensitive ones 41.6% (my vocabulary is small and repetitive; real identifiers are far rarer); `a.*b` 28.3%; optional characters 47.3% (splitting short words leaves pieces under three characters); 2-character queries 100%: a full scan every time, 48 of them in world 1. Only 64.4% of candidate documents had a match: the index is a filter, not an answer.
- **Correct:** 0 missed, 0 false, 0 failing queries in all four worlds, including the days with a delta segment and the rebuild on day 6.
- **Planted bugs** (worlds 1 and 2, 800 queries):
  - **`LITERAL_ONLY_VERIFY`:** "verify" by checking only the longest literal: false lines for `a.*b` and optional queries, missed lines for case-insensitive ones.
  - **`CASE_SENSITIVE_INDEX`**, **`ALT_AS_AND`**, **`OPTIONAL_AS_LITERAL`:** plans that are too strict: matches silently missing. `OPTIONAL_AS_LITERAL` failed only 11 of 800 queries; a bug like that survives a small test set.
  - **`SHORT_QUERY_NOTHING`:** no trigram → no candidates instead of a full scan (or an error message): 268,070 lines missed in 83 queries. If you refuse such queries, say so; don't return an empty list.
  - **`LAST_TRIGRAM_DROPPED`:** an off-by-one in the indexer: lines whose match ends at the end of the line disappear.
  - **`INTERSECT_SKIP`:** a merge that advances both lists on a mismatch: the worst bug here (563 of 800 queries).
  - **`FIRST_PATH_ONLY`:** dedup done wrong: a blob shared by forks shows only its first path.
  - **`STALE_PATHS`:** expanding blobs through the paths recorded at the last full build: deleted files and old versions of edited files come back (61,346 false lines). The only bug here that shows **false** results instead of missing ones.
  - **`DELTA_IGNORED`:** querying only the base segment: everything added or edited since the last rebuild is invisible.

## 10. Deep dive: freshness with base and delta segments
> **In one line:** never rewrite the big index for a push; write a small new segment, search base and deltas together, use the live path map to hide old versions, and merge in the background.
>
> **Picture:** a printed encyclopedia plus a thin monthly supplement, and an errata sheet that says which old articles no longer apply.

- **Write path:** push → changed paths → new blobs (most edits create a new blob; the old one stays in the base segment) → append to a delta segment every 30–60 s → update the path map (the new blob for the path, the deleted path removed).
- **Read path:** plan → candidates from **every** segment (`DELTA_IGNORED` shows what happens if one is forgotten) → for each candidate blob, the **live** paths that point to it → verify and return. A blob with no live path is skipped, which is how edits and deletes take effect at once without touching the base segment.
- **Merging:** when deltas grow (say 5% of the base) or nightly, build a new base from live blobs only, swap it in atomically (the catalogue points to the new list of segments), delete old segments after in-flight queries finish. The simulation rebuilds on day 6.
- **Old blobs cost space until the merge:** a frequently edited file leaves many dead versions in the base; they still appear as candidates (wasted verification) but never as results.
- **Ordering:** the path map update must not become visible before the delta segment that contains the new blob, or there is a window where the path points to a blob no segment indexes (the file is briefly unsearchable). Publish the segment first, then the path map change.

## 11. Deep dive: the costs, timed
> **In one line:** a literal scan runs at about 2 GB/s per core, a regex at 150–950 MB/s, a case-insensitive regex at about 250 MB/s; building trigrams runs at about 20–25 MB/s per core; galloping beats merging by an order of magnitude when one list is short, and loses when both are long.
>
> **Picture:** reading a book looking for one word is fast; checking every sentence against a complicated rule is slow; the index decides how many books you have to open.

```java
import java.util.*;
import java.util.regex.*;

// Costs behind code search, measured: scanning text (indexOf vs regex), building trigrams, intersecting posting lists, decoding compressed postings.
public class CodeSearchBench {
    static volatile long sink;
    static double best(int reps, Runnable r) { double b = 1e18; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    static int gallop(int[] big, int from, int key) {               // first index >= from with big[i] >= key, by doubling steps then binary search
        int step = 1, lo = from, hi = from;
        while (hi < big.length && big[hi] < key) { lo = hi + 1; hi = from + step; step <<= 1; }
        hi = Math.min(hi, big.length);
        int i = Arrays.binarySearch(big, lo, hi, key); return i >= 0 ? i : -i - 1;
    }
    public static void main(String[] a) {
        Random r = new Random(1011); List<String> lines = new ArrayList<>(); long bytes = 0;
        while (bytes < 32_000_000) { for (String l : CodeSearchSim.file(r).split("\n")) { lines.add(l); bytes += l.length() + 1; } }
        String[] L = lines.toArray(new String[0]); double mb = bytes / 1e6;
        String rare = null; for (int i = 0; rare == null; i++) for (String t : L[i * 997 % L.length].split("[^A-Za-z]+")) if (t.length() >= 12) { rare = t; break; }
        final String lit = rare; long cnt = 0; for (String l : L) if (l.contains(lit)) cnt++;
        System.out.printf("corpus: %,d lines, %.1f MB of generated Java-like code; the literal \"%s\" is on %,d lines%n", L.length, mb, lit, cnt);
        System.out.println("== 1. verifying: scan every line (best of 5) ==");
        Pattern pq = Pattern.compile(Pattern.quote(lit)), pi = Pattern.compile("(?i)" + Pattern.quote(lit)), pab = Pattern.compile("return.*Total"), pcls = Pattern.compile("[A-Z][a-z]+[0-9]{2}\\(");
        Map<String, Runnable> S = new LinkedHashMap<>();
        S.put("String.contains(literal)", () -> { long c = 0; for (String l : L) if (l.contains(lit)) c++; sink = c; });
        S.put("Pattern literal, find() per line", () -> { long c = 0; Matcher m = pq.matcher(""); for (String l : L) if (m.reset(l).find()) c++; sink = c; });
        S.put("Pattern (?i) literal", () -> { long c = 0; Matcher m = pi.matcher(""); for (String l : L) if (m.reset(l).find()) c++; sink = c; });
        S.put("Pattern return.*Total", () -> { long c = 0; Matcher m = pab.matcher(""); for (String l : L) if (m.reset(l).find()) c++; sink = c; });
        S.put("Pattern [A-Z][a-z]+[0-9]{2}\\(", () -> { long c = 0; Matcher m = pcls.matcher(""); for (String l : L) if (m.reset(l).find()) c++; sink = c; });
        for (int w = 0; w < 2; w++) for (Runnable x : S.values()) x.run();
        for (var e : S.entrySet()) { double t = best(5, e.getValue()); System.out.printf("  %-34s %8.1f ms  %6.0f MB/s%n", e.getKey(), t, mb / t * 1000); }
        System.out.println("== 2. indexing: trigrams of every line, deduplicated per 40-line document ==");
        Runnable build = () -> {
            long postings = 0; int[] buf = new int[8192];
            for (int d = 0; d < L.length; d += 40) {
                int n = 0;
                for (int k = d; k < Math.min(L.length, d + 40); k++) { String s = L[k]; for (int i = 0; i + 2 < s.length(); i++) { if (n == buf.length) buf = Arrays.copyOf(buf, n * 2);
                    buf[n++] = (Character.toLowerCase(s.charAt(i)) & 0xff) << 16 | (Character.toLowerCase(s.charAt(i + 1)) & 0xff) << 8 | (Character.toLowerCase(s.charAt(i + 2)) & 0xff); } }
                Arrays.sort(buf, 0, n); int u = 0; for (int i = 0; i < n; i++) if (i == 0 || buf[i] != buf[i - 1]) u++; postings += u;
            }
            sink = postings;
        };
        for (int w = 0; w < 2; w++) build.run();
        double tb = best(5, build); System.out.printf("  extract + sort + dedupe: %.1f ms, %.0f MB/s per core; postings %,d%n", tb, mb / tb * 1000, sink);
        System.out.println("== 3. intersecting two sorted posting lists ==");
        Random q = new Random(5);
        int[] big = new int[10_000_000]; { int v = 0; for (int i = 0; i < big.length; i++) { v += 1 + q.nextInt(3); big[i] = v; } }
        int[] mid = new int[1_000_000]; { int v = 0; for (int i = 0; i < mid.length; i++) { v += 1 + q.nextInt(39); mid[i] = v; } }
        int[] small = new int[1_000]; { for (int i = 0; i < small.length; i++) small[i] = big[q.nextInt(big.length)]; Arrays.sort(small); }
        int[][] sm = {small, mid};
        for (int[] s : sm) {
            Runnable merge = () -> { int i = 0, j = 0, c = 0; while (i < s.length && j < big.length) { if (s[i] == big[j]) { c++; i++; j++; } else if (s[i] < big[j]) i++; else j++; } sink = c; };
            Runnable gal = () -> { int j = 0, c = 0; for (int x : s) { j = gallop(big, j, x); if (j >= big.length) break; if (big[j] == x) c++; } sink = c; };
            for (int w = 0; w < 3; w++) { merge.run(); gal.run(); }
            double tm = best(5, merge); long c1 = sink; double tg = best(5, gal); long c2 = sink;
            System.out.printf("  %,d x %,d: merge %.3f ms, galloping %.3f ms (both find %,d / %,d)%n", s.length, big.length, tm, tg, c1, c2);
        }
        System.out.println("== 4. reading postings: int[] vs delta + varint bytes ==");
        byte[] enc = new byte[big.length * 3]; int len = 0; { int prev = 0; for (int x : big) { int d = x - prev; prev = x; while (d >= 128) { enc[len++] = (byte) (d | 128); d >>>= 7; } enc[len++] = (byte) d; } }
        final int encLen = len; final byte[] E = enc;
        Runnable rInt = () -> { long s = 0; for (int x : big) s += x; sink = s; };
        Runnable rVar = () -> { long s = 0; int prev = 0, p = 0; while (p < encLen) { int d = 0, sh = 0, b; do { b = E[p++]; d |= (b & 127) << sh; sh += 7; } while (b < 0); prev += d; s += prev; } sink = s; };
        for (int w = 0; w < 3; w++) { rInt.run(); rVar.run(); }
        double ti = best(5, rInt); long s1 = sink; double tv = best(5, rVar); long s2 = sink;
        System.out.printf("  %,d postings: int[] %,d bytes %.1f ms; varint %,d bytes %.1f ms; same sum %b%n", big.length, big.length * 4L, ti, encLen, tv, s1 == s2);
    }
}
```

Real output (JDK 21):

```text
corpus: 632,475 lines, 32.0 MB of generated Java-like code; the literal "finquQupapri" is on 4 lines
== 1. verifying: scan every line (best of 5) ==
  String.contains(literal)               12.9 ms    2476 MB/s
  Pattern literal, find() per line       34.7 ms     921 MB/s
  Pattern (?i) literal                  131.0 ms     244 MB/s
  Pattern return.*Total                  66.1 ms     484 MB/s
  Pattern [A-Z][a-z]+[0-9]{2}\(         182.3 ms     175 MB/s
== 2. indexing: trigrams of every line, deduplicated per 40-line document ==
  extract + sort + dedupe: 1342.1 ms, 24 MB/s per core; postings 12,926,790
== 3. intersecting two sorted posting lists ==
  1,000 x 10,000,000: merge 3.828 ms, galloping 0.286 ms (both find 1,000 / 1,000)
  1,000,000 x 10,000,000: merge 14.949 ms, galloping 22.363 ms (both find 499,678 / 499,678)
== 4. reading postings: int[] vs delta + varint bytes ==
  10,000,000 postings: int[] 40,000,000 bytes 1.2 ms; varint 10,000,000 bytes 3.9 ms; same sum true
```

- **Scanning 32 MB:** `String.contains` 12.4–19.6 ms (1635–2588 MB/s), a quoted literal through `Pattern` 34.1–40.9 ms (783–940 MB/s), the same with `(?i)` 127.9–137.9 ms (232–250 MB/s), `return.*Total` 62.6–69.0 ms (464–511 MB/s), `[A-Z][a-z]+[0-9]{2}\(` 182.3–210.5 ms (152–175 MB/s). The estimate assumed 200 MB/s for verification; that is about right for regexes with classes and case folding, pessimistic for literals.
- **Indexing:** extracting, sorting and de-duplicating the trigrams of 40-line documents took 1342–1438 ms, 22–24 MB/s per core, close to the 20 MB/s the estimate assumed.
- **Intersection:** 1,000 × 10,000,000: merge 3.73–4.01 ms, galloping 0.29–0.32 ms. 1,000,000 × 10,000,000: merge 14.9–16.9 ms, galloping 22.4–23.4 ms. Choose by the ratio of lengths (Lucene and most engines use skip lists or galloping for this, as I know it).
- **Compressed postings:** delta + varint used a quarter of the bytes (10 MB instead of 40 MB) and summing them took 3.9–4.2 ms instead of 1.2–1.7 ms for the `int[]` (which the JIT vectorises). Fewer bytes means more of the index stays in memory, which matters more than the decoding time.

## 12. Deep dive: sharding, fan-out, ranking and permissions
- **Fan-out to every shard** is inherent: any shard may hold matches. Keep the shard count moderate (dozens, not thousands), use replicas for throughput, and cut tail latency with **hedged requests** (send to a second replica if the first hasn't answered in p95 time).
- **Ranking:** order candidates by a static score before verifying (repository popularity, recently changed, file kind: source before tests before generated or vendored code, shorter paths), then exact-case and whole-identifier matches first. Verifying in rank order lets a shard stop after enough results; counts become estimates (`total_exact: false`).
- **Permissions:** most code is private. Index public and private blobs in the same shards, but filter by the caller's allowed repositories **before** returning anything. Precompute per user a set (or bitmap) of readable repository ids, cache it, and pass it with the query. A shared blob in a public fork and a private repository is returned only with the paths the caller may see.
- **Protecting the fleet:** a per-query CPU budget on each shard (stop and report partial results), limits on regex size, RE2-style engines (no catastrophic backtracking; `java.util.regex` backtracks, which is why real systems use RE2 or their own automata), rate limits per user, and refusing unscoped no-trigram queries.

## 13. Failures
| Failure | What happens | Mitigation |
|---|---|---|
| A shard is slow or down | The query waits for the slowest shard | Replicas, hedged requests, a deadline; return partial results marked incomplete |
| The indexer falls behind (a push storm, a giant monorepo commit) | New code is not searchable | Queue with backpressure; prioritise small pushes; show "index updated N minutes ago" per repository |
| Path map updated before the delta segment | The new version is briefly unsearchable | Publish segment first, then the path map |
| A delta segment is lost | Recent edits unsearchable until the next rebuild | Segments built from a durable queue position; rebuild deltas from the queue |
| A pathological regex (`(a+)+b`) | One query burns a core | RE2-style matching (linear time), size limits, per-query CPU budget |
| A huge generated file (minified JS, lock files) | Bloats the index, floods results | Skip by size and by patterns; index but rank low |
| Merge (rebuild) runs out of disk | Old and new base both on disk | Capacity for 2 × base per shard; merge one shard at a time |
| Permission change (repository made private) | Its code must disappear from others' results at once | Permission check at query time, not baked into the index |

## 14. Java built-ins used today, explained
| Built-in | What it does | Cost |
|---|---|---|
| `String.contains` / `indexOf` | Literal search, vectorised intrinsics in modern JDKs (as I know it) | about 2 GB/s here |
| `Pattern.compile` / `Matcher.reset(line).find()` | Backtracking regex; reusing one `Matcher` avoids allocation per line | 150–950 MB/s here, depends on the pattern |
| `Pattern.quote(s)` | Wraps a literal in `\Q…\E` so `(`, `.` and `+` are not special | O(n) |
| `(?i)` flag | Case-insensitive matching (ASCII unless `UNICODE_CASE`) | about 3–4× a plain literal here |
| `String.toLowerCase(Locale.ROOT)` | Case folding for the index; `ROOT` avoids the Turkish dotless-i surprise | O(n) |
| `Arrays.sort(int[], from, to)` | Dual-pivot quicksort for primitives; used to dedupe trigrams per document | O(n log n) |
| `Arrays.binarySearch(a, from, to, key)` | The second half of galloping; returns `-(insertion point) - 1` when absent | O(log n) |
| `HashMap<Integer, int[]>` | Trigram → posting list in the simulation; boxing keys costs memory (a real index uses a sorted array or a perfect hash) | O(1) average |
| `TreeMap<String, Integer>` | The live path map, sorted so results come out in path order | O(log n) |
| `String.split("\n", -1)` | Splits a blob into lines; `-1` keeps trailing empty strings so line numbers stay right | O(n), allocates |

## 15. Common mistakes
1. **Using a word-based full-text engine** for code: `.get(`, `->` and `i++)` vanish in tokenisation, and substrings inside identifiers can't be found.
2. **Strengthening the plan:** treating `x?`, `x*`, `(a|b)` or a character class as required text. Results silently go missing (`OPTIONAL_AS_LITERAL`, `ALT_AS_AND`).
3. **Trusting candidates:** the index only says "maybe". Skipping or weakening verification (`LITERAL_ONLY_VERIFY`) returns wrong lines.
4. **Returning nothing for short queries** instead of a full scan or a clear error (`SHORT_QUERY_NOTHING`).
5. **Indexing per file path instead of per blob:** forks multiply the index; or deduplicating but then showing only one path (`FIRST_PATH_ONLY`).
6. **Hiding deletes with stale metadata:** expanding blobs via paths recorded at build time (`STALE_PATHS`).
7. **Forgetting delta segments** in some query path (a count endpoint, an export) (`DELTA_IGNORED`).
8. **Case handling on one side only** (`CASE_SENSITIVE_INDEX`).
9. **A backtracking regex engine on untrusted patterns** without limits.
10. **Sharding by repository** and then discovering one monorepo is a quarter of a shard's load.

## 16. Every-corner checklist
| Situation | Expected behaviour |
|---|---|
| Query `ab` across all repositories | Refused with a hint, or allowed only when scoped; never an empty "no results" |
| Query that matches nothing (`zqxjvkwy`) | Answered from the index alone: some trigram has an empty posting list |
| `a.*b` where `a` and `b` are on different lines | No match (line-based), even though the file has both |
| Same file in 1,000 forks | Indexed once; results list the paths the caller may see, collapsed per repository in the UI |
| File edited | Old line gone and new line found right after the delta publishes |
| File deleted | Gone at once (path map), physically removed at the next merge |
| Repository made private | Gone from other users' results at once (query-time permission) |
| Match at the very end of a line | Found (the last trigram of the line is indexed) |
| `(?i)` query | Lower-cased trigrams, case-insensitive verification |
| Regex with backtracking blow-up | Bounded by the engine or the CPU budget |
| Non-ASCII identifiers | Trigrams over bytes or code points, consistently on both sides |
| Shard timeout | Partial results flagged, never presented as complete |

## 17. Interview questions with answers
1. **How does a trigram index answer a regex query?** Turn the regex into a boolean condition over trigrams that every match must satisfy (literals need all their trigrams, alternations become ORs, `.*` and classes split literals), evaluate it with posting lists to get candidates, then run the real regex on candidate lines.
2. **Why trigrams and not words or bigrams?** Code needs substrings and punctuation; bigrams are too common to filter (a few thousand distinct, each in most files); 4-grams make the index much larger and leave 3-character literals unindexed. Trigrams are the usual compromise (Google Code Search, Zoekt, as I know it).
3. **Why can the index have false positives but not false negatives?** It records which trigrams occur, not where; a document with all trigrams of `return` may still not contain `return`. Verification fixes false positives; nothing could fix a false negative, so the plan must never be too strict.
4. **How do you handle forks and copies?** Content addressing: index each blob once; a path map links (repo, path) to blob; results expand a matching blob into all visible paths.
5. **How do you make a push searchable in minutes?** Small immutable delta segments, published every minute; query base and deltas together; the live path map hides old versions and deletions; merge in the background.
6. **How do you shard?** By blob id: even shards, dedup stays local, a push touches few shards. Every query fans out to all shards; use replicas and hedging for tail latency.
7. **What about queries with no trigrams?** Refuse unscoped ones, or run them only inside one repository; never return an empty list as if there were no matches.
8. **How do you rank?** Static score (repository popularity, file kind, path), then match quality; verify in rank order so shards can stop early.
9. **How do you protect against expensive regexes?** A linear-time engine (RE2-style), size limits, per-query CPU budgets, rate limits.
10. **Why not Elasticsearch?** Its default analysers split into words; an n-gram analyser can emulate trigrams, but positions, regex verification and blob dedup still have to be built around it, and the index gets large. Purpose-built engines (Zoekt, GitHub's own) exist for this reason, as I know it.
11. **How big is the index?** Here the postings were 0.54 × the content compressed; with positions and content itself, plan for about 1 × the unique content.
12. **How do permissions work with shared blobs?** Filter paths by the caller's readable repositories at query time; a blob's existence is never revealed through a path the caller can't read.

## 18. Scenario-based questions
1. **"Searching `(?i)retry` finds nothing in a file that clearly contains `Retry`."** Case folding is applied on one side only: the index stores raw text and the planner lower-cases (the simulation's `CASE_SENSITIVE_INDEX`). Fold at indexing time, re-index, and add a test with mixed-case content.
2. **"After a developer deletes a file with a leaked key, search still shows it."** Results are expanded through stale paths (`STALE_PATHS`) or the delete didn't reach the path map. Expand through the live path map; for secrets, also purge the blob from the blob store and snippets cache, and rotate the key anyway (it is still in Git history).
3. **"p99 latency jumped from 800 ms to 6 s on Monday morning."** One shard is slow (merge running, a hot replica, GC). Fan-out makes the slowest shard the query's latency. Hedge requests, move merges off peak, check the shard's posting cache hit rate.
4. **"A monorepo push with 40,000 changed files delayed everyone's freshness by 30 minutes."** Split indexing work by blob, not by push; give small pushes priority; process the monorepo's push in parallel chunks.
5. **"A user's query `.*` took down a shard."** No trigrams and a full scan of the whole shard. Refuse unscoped no-trigram queries in the query service, before fan-out.
6. **"Results for a popular library show 3,000 identical lines from forks."** Collapse by blob in the UI ("also in 2,999 forks"), and rank the canonical repository first.

## 19. Practice tasks and quick revision
**Practice:** [day-101-practice-problems.md](day-101-practice-problems.md) has 6 problems (C1–C6): extract trigrams and build posting lists, plan a query into AND/OR terms, intersect posting lists by merging and galloping, run candidates and verification for literals, expand blobs through a live path map with tombstones, and estimate shard counts and CPU budgets. Each is checked against an independent Python model.

**Tasks:**
1. Extend the planner to expand a small character class (`[ab]c`) into an OR of literals (`ac` ∨ `bc`) and measure the candidate reduction.
2. Add positions to the index (trigram → (blob, offset)) and check that the trigrams of a literal appear at consecutive offsets; compare index size and candidate counts.
3. Implement a hedged fan-out: 16 shards with random latency, a second request after p95; measure p99 with and without.
4. Add per-user permissions to the simulation and check that no result ever shows a private path to an outsider.
5. Write a regex that makes `java.util.regex` take seconds on a 30-character line, then cap it with a CPU budget per query.

**Quick revision:**
- Blob = content by hash; path map = (repo, path) → blob; index each blob once.
- Trigram index: trigram → sorted blob ids. Plan: literals need all trigrams; `.*`, `?`, classes split; alternation = OR; < 3 chars = no condition.
- Candidates are a superset; verification with the real regex makes results exact.
- Freshness: base + delta segments, live path map hides old versions, background merge.
- Shard by blob id; every query fans out; replicas + hedging; rank and stop early.
- Measured: literal scan about 2 GB/s, regex 150–950 MB/s, trigram build about 20–25 MB/s per core, galloping ≫ merge when one list is short.
