# System Design Day 108: A Malicious-URL Blocklist Service, like Google Safe Browsing (warn **billions of browsers** before they open a phishing or malware page, check every page **on the device in microseconds**, keep a list of millions of bad URLs up to date with **tiny diffs**, and never tell the server which pages the user visits)

**Goal:**
- Design the system end to end: a **feed** of bad URLs from crawlers, reports and partners, a **list builder** that turns them into **versions** of a sorted list of **4-byte hash prefixes**, an **update API** that sends each client a **diff** from its version to the newest with a **checksum**, a **client** that **canonicalises** every URL, builds its **expressions** (host suffixes × path prefixes), checks the prefixes locally, and only on a match asks a **full-hash API** for the full hashes of that prefix, with a **cache**.
- Understand the privacy trick: the client sends **only a 4-byte prefix**, which thousands of unrelated URLs share, so the server learns almost nothing about the visit; and why the client must **never block on a prefix match alone**.
- Understand the update protocol: removals as **indices** applied **before** additions, a **SHA-256 checksum of the whole sorted list** after every update, a **full reset** when the checksum fails or the client is too old, and a **minimum wait** between requests so a billion clients don't stampede.
- Know the numbers: 3 million entries are 12 MB as raw prefixes but **4.6 MB Rice-coded** (12.33 bits each, measured), 0.56% of safe visits match a prefix by luck, about 15,000 full-hash requests a second, about 830,000 update requests a second, and **full-list resets cost more bandwidth than all the diffs**.
- Ready for: "Design Google Safe Browsing", "How can a browser check URLs without sending them to Google?", "How do you ship a 3-million-entry list to a billion phones every 30 minutes?", "Why canonicalise URLs?", "What's a hash-prefix false positive?", "How would you design a phishing-link checker for an email product?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real blocklist service or browser was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The bad URLs (hosts like `bad17.test`, pages on `site123.example`), the clients and every visit in the simulation are generated from seeds; `.test`, `.example` and `.invalid` are reserved names that can't be real sites.
  - What I say about named systems (Google Safe Browsing's Update API v4: threat lists, `threatListUpdates.fetch`, `fullHashes.find`, minimum wait durations, Rice-Golomb encoded additions and removal indices, the SHA-256 checksum of the list, the canonicalisation and suffix/prefix expression rules, cache durations; its v5 real-time mode with hash prefixes through a privacy proxy; Microsoft SmartScreen) is as I know it from public documentation. I didn't call any of them; check current documentation before quoting details.
- `BlockEstimates` and `BlockSim` print the same output every run: the same md5 on 6 runs (`87e52d3b` and `0860fdf8`), and the pasted outputs are a 7th run.
- `BlockBench` times the client's pieces at the real size of 3 million prefixes (best of 5 or 7 rounds inside each run). Its timings are ranges over 7 runs (6 before the build plus the one pasted); its Rice size is the same in every run.
- **The simulation (`BlockSim`), with its checks:** a server starting with **10,000 bad expressions**, publishing a new list version every 6 hours (+50 added, 25 removed), keeping diffs for the last 8 versions, and **150 clients** over 30 days of hourly ticks: 60% almost always online, 30% online only 9:00–17:00, 10% away for 3–12 days. Each online hour a client asks for an update (at most once every 2 hours) and visits 1–3 URLs; 3% of visits go to listed URLs, written in disguised forms (upper case, ports, `/./`, `/zz/..`, `//`, a trailing dot, fragments); a quarter of visits are reloads of the previous page; 0.5% of diffs arrive cut short; and 2% of safe visits go to 8 safe hosts **I chose because their prefix collides with a listed one** (found by trying `safe0.example`, `safe1.example`, … until the first 4 bytes matched). Two worlds:
  1. **Normal:** as above.
  2. **Outbreak:** at hour 300 a phishing campaign adds **1,000 entries in one version**, and for 36 hours 10% of visits are to listed URLs.
  - **The checks:** no visit to a listed URL that the client's list already covered goes unblocked (**missed 0**); nothing is blocked that isn't listed (**false blocks 0**, allowing a block from a cached answer that was right when fetched); after every update the client's list **equals** the server's list of that version (**diverged 0**); every full reset has a known reason (initial, too old, a corrupted diff); no client asks again sooner than the minimum wait; and the server never receives more than 4 bytes of a hash (**privacy 0**).
  - **An independent check:** `xcheck.py` reads a dump of every list change, update, full-hash request and visit, **rebuilds every list version in Python** with `hashlib`, recomputes all 120 checksums, **canonicalises every visited URL with its own code**, rebuilds the expressions, and recounts every number the Java program counted, for all 22 runs (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - The first run crashed at version 0 (`Index 1 out of bounds for length 1`) when picking a recently added entry: the index was clamped to at least 1 instead of 0. Fixed.
  - In the second run, which passed, the full-hash cache was never used (0 hits) and `BLOCK_ON_PREFIX` was caught by a single natural collision. I added reloads (25% of visits) and the 8 colliding safe hosts so both features are exercised; the bug is now caught with thousands of false blocks.
  - That run took 145 s, so I made it faster without changing what it computes (applying a diff in one pass, sorting an `int[]` instead of a `TreeSet`, skipping the checksum hash when the list is equal to the server's list, which gives the same value) and then halved the list to 10,000 entries (+50/−25 per version) so the build stays under its 60-second limit. Every check passed and all 10 bugs were caught in every version of the program.
  - The estimate's first formula for Rice bits counted the stop bit twice (13.3 bits); the corrected 12.3 now matches the 12.33 bits `BlockBench` measures.

**What you'll be able to do after this:**
- Design a URL-reputation service that protects users without seeing their browsing.
- Explain canonicalisation, expressions, hash prefixes, false-positive matches and why the full-hash step exists.
- Design list updates for a billion clients: versions, diffs, checksums, resets, back-off.

---

## 1. The problem
A phishing page lives for a few hours: it copies a bank's login page, gets sent to a million people, and is taken down or moved by evening. The browser should show a red warning **before** the page loads. But the browser can't send every URL to a server (that would tell the server everything you read, and add a network round trip to every click), and it can't keep the full list of millions of URLs (too big, and it changes every few minutes). The service must answer "is this URL known bad?" **on the device**, in microseconds, with a list that is small, fresh and private.

> **Picture:** a nightclub bouncer with a printed sheet of the **first four letters** of every banned name. "Do you start with KRIS…?" Most people don't, and walk in at once. If you do, the bouncer phones head office and asks "read me every banned name that starts with KRIS" (head office never hears your full name), then checks you against that short list. Every few hours a courier brings a slip "cross out lines 4 and 90, add these 12", plus a code to confirm the sheet is now exactly right.

**How it works in one paragraph:** sources (crawlers that render pages, user reports, mail filters, partners) feed a **pipeline** that confirms bad URLs and writes them as **expressions** like `evil.test/` (a whole host) or `site.example/login/` (a directory). The **list builder** hashes each expression with SHA-256, keeps the first 4 bytes, sorts them, and publishes a **version** every few minutes. Each client keeps its version of the prefix list. Every 30 minutes or so it asks the **update API** "I'm at version 41"; the server answers with the removals (as positions in version 41's list) and the additions, plus the checksum of version 42. On every page load the client **canonicalises** the URL, builds up to 30 expressions, hashes them, and looks each prefix up in its list. No match (99.4% of visits): done, nothing sent. A match: it sends the 4-byte prefix to the **full-hash API**, gets back the full hashes listed under that prefix, and warns only if one of them equals its expression's full hash.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Canonical URL** | The one standard spelling of a URL: lower-case host, no port, no fragment, `.` and `..` resolved, `//` collapsed, no trailing dot |
| **Expression** | One host suffix + one path prefix of the canonical URL, like `bad7.test/` or `bad7.test/a/c/d.html`; listed entries are expressions |
| **Full hash** | SHA-256 of an expression: 32 bytes |
| **Hash prefix** | The first 4 bytes of the full hash; what the client stores |
| **Prefix match (hit)** | One of the URL's expressions has a prefix in the client's list; means "maybe bad", never "bad" |
| **Collision** | A prefix match where the full hash isn't listed: an unrelated expression shares the 4 bytes |
| **List version (state)** | A numbered snapshot of the sorted prefix list |
| **Diff** | The change from one version to another: removal indices + new prefixes |
| **Checksum** | SHA-256 of the whole sorted list; client and server compare it after every update |
| **Reset** | Throwing the local list away and downloading the full current list |
| **Minimum wait** | How long the server tells a client to wait before its next request |
| **Rice coding** | A compact way to write sorted numbers as gaps: the gap's high part in unary, its low k bits as they are |

## 3. Step 1: requirements
**Functional:**
- Clients (browsers, mail apps, OS download checkers) ask: is this URL (or this downloaded file's hash) on a list, and which threat type (phishing, malware, unwanted software)?
- Several lists by threat type and platform; a client chooses which lists it keeps.
- Publish additions within minutes of confirmation; remove entries when sites are cleaned (false positives must be removable fast too).
- A full-hash lookup that returns all listed hashes under a prefix, with how long the answer may be cached.
- A report path ("report a phishing page", "this warning is wrong") and an appeal path for site owners.

**Non-functional:**
- **Privacy:** the server must not learn the URLs a user visits. Prefix-only lookups, and no per-user identifiers in requests.
- **Latency:** the check must not slow the page: local and in microseconds; the network only for the rare prefix match, and the page can load in parallel while the answer comes.
- **Freshness:** a new phishing page should be on clients within an hour (better: minutes).
- **Small and cheap:** a few MB per list on a phone; diffs of a few KB; works on slow and metered networks.
- **Correctness of the local copy:** a client's list must be exactly the server's version, or reset.
- **Scale:** billions of clients; the update service must survive all of them waking up at once.

**Out of scope:** how pages are classified as phishing (Day 79's content moderation and Day 57's fraud detection cover classifiers), the crawler (Day 23), and the warning page's UX.

## 4. Step 2: estimates
> **In one line:** 3 million entries are 12 MB as 4-byte prefixes and 4.6 MB Rice-coded; 0.56% of safe visits match a prefix by chance, so the full-hash API sees about 15,000 requests a second; the update API sees about 830,000 requests a second, and full resets for devices that were away cost more bandwidth than all the diffs together.
>
> **Picture:** the capacity spreadsheet, with each assumption in its own cell.

```java
// Back-of-the-envelope sizing for a Safe Browsing-style malicious-URL blocklist service. Every input is an assumption.
public class BlockEstimates {
    public static void main(String[] args) {
        double devices = 3e9, entries = 3e6, prefixBytes = 4;
        System.out.printf("list: %,.0f unsafe expressions; %,.0f prefixes of %.0f bytes = %.0f MB raw on every device (full 32-byte hashes would be %.0f MB)%n", entries, entries, prefixBytes, entries * prefixBytes / 1e6, entries * 32 / 1e6);
        double gap = Math.pow(2, 32) / entries, k = Math.floor(Math.log(gap * Math.log(2)) / Math.log(2));   // Rice parameter ~ log2(mean gap x ln 2)
        double x = Math.pow(1 - 1 / gap, Math.pow(2, k)), bitsEach = k + 1 + x / (1 - x);                      // k low bits + 1 stop bit + expected quotient (geometric gaps)
        System.out.printf("sorted prefixes as Rice-coded gaps: mean gap %,.0f, k = %.0f, about %.1f bits each = %.1f MB (%.0f%% of raw)%n", gap, k, bitsEach, entries * bitsEach / 8 / 1e6, bitsEach / 32 * 100);
        double exprPerUrl = 8, chance = entries / Math.pow(2, 32);
        System.out.printf("chance one expression's prefix matches by luck: %,.0f / 2^32 = %.3f%%; with %.0f expressions per URL: %.2f%% of safe visits%n", entries, chance * 100, exprPerUrl, (1 - Math.pow(1 - chance, exprPerUrl)) * 100);
        double visits = 150, badShare = 1e-4, cacheHit = 0.5;
        double lookups = devices * visits, falseRate = 1 - Math.pow(1 - chance, exprPerUrl), req = lookups * (falseRate + badShare) * (1 - cacheHit);
        System.out.printf("local checks: %.0f visits a device a day = %,.0f a day (%,.0f/s), all on the device, nothing sent%n", visits, lookups, lookups / 86_400);
        System.out.printf("full-hash requests (prefix matches, %.0f%% answered by the local cache): %,.0f a day = %,.0f/s on average, %,.0f/s at a 3x peak%n", cacheHit * 100, req, req / 86_400, req / 86_400 * 3);
        double everyMin = 30, online = 0.5;
        double upd = devices * online * (24 * 60 / everyMin);
        System.out.printf("update requests: %.0f%% of devices online, one every %.0f minutes: %,.0f a day = %,.0f/s%n", online * 100, everyMin, upd, upd / 86_400);
        double addsDay = 40_000, remsDay = 30_000, a = addsDay * everyMin / 1440, rm = remsDay * everyMin / 1440;
        double addBits = Math.log(Math.pow(2, 32) / a) / Math.log(2) + 2, remBits = Math.log(entries / rm) / Math.log(2) + 2;   // Rice gaps: about log2(mean gap) + 2 bits
        double bytesUpd = (a * addBits + rm * remBits) / 8 + 100;
        System.out.printf("a 30-minute diff: %,.0f new prefixes (%.0f bits each) + %,.0f removal indices (%.0f bits each) + 100 bytes of headers = %,.0f bytes; all diffs: %.0f TB a day%n", a, addBits, rm, remBits, bytesUpd, upd * bytesUpd / 1e12);
        double resetShare = 0.03, fullMB = entries * bitsEach / 8 / 1e6;
        System.out.printf("full-list resets for devices that were away too long (%.0f%% of devices a day) at %.1f MB: %.0f TB a day, more than the diffs%n", resetShare * 100, fullMB, devices * resetShare * fullMB / 1e6);
        double usPerUpdate = 50;
        System.out.printf("update servers at %.0f us of CPU per request (diffs are precomputed and cached): %,.0f cores on average%n", usPerUpdate, upd / 86_400 * usPerUpdate / 1e6);
        double fullHashUs = 20;
        System.out.printf("full-hash servers at %.0f us per request (in-memory map prefix -> hashes): %.1f cores at peak - tiny; the updates are the real load%n", fullHashUs, req / 86_400 * 3 * fullHashUs / 1e6);
        System.out.printf("server-side table: %,.0f full hashes x 32 bytes + metadata ~ %.0f MB: fits in RAM on every server%n", entries, entries * 64 / 1e6);
    }
}
```

Real output (JDK 21):

```text
list: 3,000,000 unsafe expressions; 3,000,000 prefixes of 4 bytes = 12 MB raw on every device (full 32-byte hashes would be 96 MB)
sorted prefixes as Rice-coded gaps: mean gap 1,432, k = 9, about 12.3 bits each = 4.6 MB (39% of raw)
chance one expression's prefix matches by luck: 3,000,000 / 2^32 = 0.070%; with 8 expressions per URL: 0.56% of safe visits
local checks: 150 visits a device a day = 450,000,000,000 a day (5,208,333/s), all on the device, nothing sent
full-hash requests (prefix matches, 50% answered by the local cache): 1,276,716,053 a day = 14,777/s on average, 44,330/s at a 3x peak
update requests: 50% of devices online, one every 30 minutes: 72,000,000,000 a day = 833,333/s
a 30-minute diff: 833 new prefixes (24 bits each) + 625 removal indices (14 bits each) + 100 bytes of headers = 3,743 bytes; all diffs: 269 TB a day
full-list resets for devices that were away too long (3% of devices a day) at 4.6 MB: 416 TB a day, more than the diffs
update servers at 50 us of CPU per request (diffs are precomputed and cached): 42 cores on average
full-hash servers at 20 us per request (in-memory map prefix -> hashes): 0.9 cores at peak - tiny; the updates are the real load
server-side table: 3,000,000 full hashes x 32 bytes + metadata ~ 192 MB: fits in RAM on every server
```

- **List size:** 3 million expressions. Full SHA-256 hashes would be 96 MB per device; 4-byte prefixes are 12 MB; **Rice-coded** sorted prefixes are about **4.6 MB** (the gaps between 3 million random 32-bit numbers average 1,432, which takes about 12.3 bits instead of 32). `BlockBench` measured 12.33 bits per prefix.
- **Chance matches:** a random expression's prefix is in the list with probability 3,000,000 / 2^32 = 0.07%. A URL has about 8 expressions, so **0.56% of safe visits** match something by luck. That's why the full-hash step exists, and why 4 bytes are enough: shorter prefixes would match far more often, longer ones would make the list bigger.
- **Local checks:** 450 billion a day happen on devices, and none of them costs the server anything.
- **Full-hash requests:** with half the matches answered from the local cache, about 1.3 billion a day, **15,000 a second** (44,000 at peak). Each is a lookup in an in-memory map of 3 million entries: about one core at peak. Cheap.
- **Updates:** half of 3 billion devices online, one request every 30 minutes, is **833,000 requests a second**. A 30-minute diff is about 3.7 KB (new prefixes cost about 24 bits each because they are far apart; removal indices about 14 bits): **269 TB a day**.
- **Resets:** if 3% of devices a day have been away too long and download the full 4.6 MB list, that's **416 TB a day, more than all the diffs**. Keeping diffs for older versions (so returning devices get a diff, not a reset) is the biggest bandwidth lever. The simulation shows the same shape: 247 resets out of 39,833 updates moved twice as many bytes as 14,727 diffs.
- **Servers:** diffs are computed once per (old version, new version) pair and cached, so an update request is a cache read: about 42 cores of CPU on average. The real cost is bandwidth, served from CDN-like edges.

## 5. Step 3: the API
```text
POST /v4/threatListUpdates:fetch            client -> update API
  {"client": {"clientId": "chrome", "clientVersion": "131"},
   "listUpdateRequests": [{"threatType": "SOCIAL_ENGINEERING", "platformType": "ANY_PLATFORM",
                           "state": "<opaque version token>", "constraints": {"maxUpdateEntries": 2048, "supportedCompressions": ["RICE"]}}]}
  -> {"listUpdateResponses": [{"responseType": "PARTIAL_UPDATE" | "FULL_UPDATE",
        "removals": [{"riceIndices": {...}}], "additions": [{"riceHashes": {...}}],
        "newClientState": "<token>", "checksum": {"sha256": "..."}}],
      "minimumWaitDuration": "1800s"}

POST /v4/fullHashes:find                    only after a local prefix match
  {"clientStates": [...], "threatInfo": {"threatEntries": [{"hash": "<4-byte prefix, base64>"}], ...}}
  -> {"matches": [{"threat": {"hash": "<32-byte hash>"}, "threatType": "...", "cacheDuration": "300s"}],
      "negativeCacheDuration": "300s", "minimumWaitDuration": "0s"}
```
(The shape follows Safe Browsing's v4 Update API as I know it; check current documentation.)

- **The state is opaque:** the client doesn't interpret it; the server encodes the list version in it. That lets the server change its versioning without changing clients.
- **`FULL_UPDATE` vs `PARTIAL_UPDATE`:** the server decides. A client too old (its version's diff no longer kept) or unknown gets the full list.
- **`minimumWaitDuration`** is the server's brake: in an overload it says "come back in 2 hours" and a billion clients obey. A client that ignores it (`MIN_WAIT_IGNORED`) asked **134,365 times too early** in the simulation's two worlds.
- **Full-hash requests carry several prefixes** (all matched expressions of a page) and the client may add **random decoy prefixes** so the server can't tell which one is real.
- **Cache durations come from the server:** positive (how long "these are the full hashes" stays true) and negative (how long "nothing listed under this prefix" stays true).

## 6. Step 4: the data model
| Store | Key | Value | Size and notes |
|---|---|---|---|
| Entry table (source of truth) | expression, list | threat type, source, added time, removed time, evidence | tens of millions of rows with history; a relational or wide-column store |
| List versions | (list, version) | sorted prefixes (or a delta from the previous version), checksum | each version is about 12 MB raw; keep the last N in full and the deltas between them |
| Diff cache | (list, from version, to version) | Rice-coded removals + additions | built on demand or in advance for the newest version; served from edges |
| Full-hash index | prefix | list of (full hash, threat type) | 3 M entries ≈ 200 MB: in RAM on every full-hash server |
| Client (on the device) | list | sorted prefixes, version token, checksum | 4.6 MB Rice-coded on disk; an `int[]` (12 MB) or a decoded structure in memory |
| Client cache (on the device) | prefix | full hashes, expiry, list version | small; positive and negative entries |

- **The client's list is a sorted array, not a set:** a sorted `int[]` uses 4 bytes per prefix; a `HashSet<Integer>` would use about 13 times as much (section 11) for a lookup that takes about 200 ns instead of about 30–60 ns, which is irrelevant at a few lookups per page.
- **Sort order is unsigned.** Prefixes are 4 raw bytes compared as unsigned numbers. Java's `int` is signed, so the simulation stores each prefix with its top bit flipped (`p ^ 0x80000000`): then ordinary `int` order equals unsigned order and `Arrays.binarySearch` just works.
- **Removal indices refer to the old list:** "remove positions 4 and 90 of version 41". Indices are smaller to send than prefixes (14 bits vs 24 here), and they make the order of operations matter (section 8).

## 7. Step 5: the high-level design
```text
 sources: crawler that renders pages, user reports, mail filters, partner feeds
            v
 classification + human review ---> entry table (expression, threat type, added/removed)
            v
 list builder (every few minutes): canonical expressions -> SHA-256 -> 4-byte prefixes -> sorted
            |-> version N + checksum            |-> full-hash index (prefix -> full hashes), all regions
            v                                    v
 diff builder: N-k -> N for k = 1..K      full-hash API (stateless, in-memory)
            v                                    ^
 update API + CDN edges (cache the diffs)        | only on a local prefix match: 4-byte prefix (+ decoys)
            ^                                    |
            | every 30 min: "I'm at version 41"  |
 client (browser / mail app / OS):
   canonicalise URL -> up to 30 expressions -> SHA-256 -> prefix in local sorted list?
     no  -> load the page (99.4%)
     yes -> cache? else ask full-hash API -> full hash listed? -> red warning page
```

- **Everything heavy is precomputed:** the list builder runs once per version; the diff from every recent version to the newest is built once and cached at the edge, so an update request is a static-file fetch.
- **The full-hash API is tiny and stateless:** an in-memory map, replicated everywhere, answering in microseconds.
- **The client does the real work** (canonicalise, hash, look up) and keeps the privacy: the server sees "someone asked about prefix 09c88ee7", which matches thousands of possible expressions.
- **Two paths for freshness:** the list (minutes to an hour old) and, in newer designs, a real-time check of the prefixes against the server for URLs not covered by a local allow-list, sent through a proxy so the server doesn't see the IP address (Safe Browsing's v5 real-time mode, as I know it).

## 8. Deep dive: canonical URLs, expressions and hash prefixes
> **In one line:** the same page can be written a hundred ways, so canonicalise first; a list entry can cover a whole host or a directory, so check every host suffix × path prefix; compare full hashes, never only prefixes.

**Canonicalisation, in the simulation's order** (a simplified version of the published rules):
1. Drop the fragment (`#top`): it never reaches the server, so it can't change the page.
2. Drop the scheme (`http://`, `HTTP://`, `https://`).
3. Host: drop the port, lower-case it, collapse `..` to `.`, strip leading and trailing dots (`Bad7.Test.` → `bad7.test`).
4. Path: empty → `/`; collapse `//` to `/`; resolve `.` and `..` (Day 111's remove_dot_segments).
5. Keep the query as it is.

Real clients also percent-decode and re-encode repeatedly, turn numeric hosts (`0x7f.1`) into dotted IPs, and handle Unicode hosts (IDN); I left those out of the simulation.

**Expressions:** up to 5 hosts (the exact host plus suffixes made from its last 5 parts, never the bare TLD) × up to 6 paths (the exact path with the query, without it, `/`, and the first 3 directories). The section 9 output shows `HTTP://Login.Secure.Bad7.Test.:80/a/./b/../c//d.html?x=1#top` → `login.secure.bad7.test/a/c/d.html?x=1` → **15 expressions**, among them `bad7.test/` (the whole bad host) and `secure.bad7.test/a/` (a directory).

**Why each piece matters, from the simulation** (both worlds together):

| Planted bug | What it changes | Result |
|---|---|---|
| `NO_CANONICALIZE` | hashes the URL as typed (scheme removed, nothing else) | **5,325 missed** visits: `BAD7.TEST:80/./x` doesn't hash like `bad7.test/x` |
| `NO_HOST_SUFFIXES` | only the exact host | **2,240 missed**: `www.bad7.test` and `login.secure.bad7.test` escape a `bad7.test/` entry |
| `NO_PATH_PREFIXES` | only the exact path | **7,156 missed**: every page under a listed directory or host escapes |
| `PREFIX_FROM_LAST_BYTES` | client takes the last 4 bytes, server the first | **9,568 missed**: almost nothing matches; both sides must use the same bytes |
| `BLOCK_ON_PREFIX` | block on a prefix match, skip the full-hash check | **4,532 false blocks**: every visit to the 8 colliding safe hosts got a red page |

- **Prefixes only say "maybe".** 4 bytes are 4.3 billion values; with 3 million entries any expression has a 0.07% chance of matching by luck. A product that blocks on the prefix alone blocks 0.56% of safe visits: millions of wrong red pages a day. The full-hash step reduces that to essentially zero (SHA-256 collisions don't happen in practice).
- **The privacy argument:** a 4-byte prefix is shared by about 2^256 / 2^32 possible strings, and by many real URLs. Sending only the prefix (and decoys) leaks far less than the URL. `SENDS_FULL_HASH` sent the 32-byte hash: **10,855 requests** told the server exactly which expression was visited (a full hash of a known URL can be looked up in a table of hashes of popular URLs).
- **List entries are expressions, not URLs:** listing `evil.test/` covers every page of that host and every subdomain; listing `site.example/user123/` covers only that user's directory on a shared host. The list builder chooses the narrowest expression that covers the threat, so a shared hosting site isn't blocked whole.

## 9. The simulation: a normal month and an outbreak
> **In one line:** the correct client missed nothing its list covered, blocked nothing safe, kept its list identical to the server's after every one of about 40,000 updates, recovered from every cut-short diff with a reset, never sent more than 4 bytes; each of the 10 planted bugs fails a check.
>
> **Picture:** 150 laptops and phones living a month in fast-forward: some always on, some office-only, some on holiday, all browsing, some clicking phishing links, with an inspector checking every click and every list update.

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

// A malicious-URL blocklist service in the style of Safe Browsing's update protocol. The server publishes a new version of
// the list every 6 ticks (hours). Clients keep only the first 4 bytes of each entry's SHA-256 (a sorted prefix list),
// update it with diffs checked by a SHA-256 checksum, check every visited URL locally, and only when a prefix matches ask
// the server for the full hashes of that prefix, so the server never sees which URL the user visited.
public class BlockSim {
    enum Bug { NONE, NO_CANONICALIZE, NO_HOST_SUFFIXES, NO_PATH_PREFIXES, BLOCK_ON_PREFIX, PREFIX_FROM_LAST_BYTES,
               REMOVALS_AFTER_ADDITIONS, NO_CHECKSUM, OLD_STATE_GETS_DIFF, MIN_WAIT_IGNORED, SENDS_FULL_HASH }
    static Bug bug = Bug.NONE;
    static final int TICKS = 720, VERSION_EVERY = 6, KEEP = 8, MIN_WAIT = 2, CACHE_TTL = 3, CLIENTS = 150;

    // ---------- URLs: canonical form and the expressions to look up ----------
    static String canon(String raw) {
        String s = raw; int h = s.indexOf('#'); if (h >= 0) s = s.substring(0, h);
        String low = s.toLowerCase(Locale.ROOT);
        if (low.startsWith("http://")) s = s.substring(7); else if (low.startsWith("https://")) s = s.substring(8);
        int cut = s.length(); for (char c : new char[] { '/', '?' }) { int i = s.indexOf(c); if (i >= 0) cut = Math.min(cut, i); }
        String host = s.substring(0, cut), rest = s.substring(cut);
        int colon = host.indexOf(':'); if (colon >= 0) host = host.substring(0, colon);              // drop the port
        host = host.toLowerCase(Locale.ROOT).replaceAll("\\.{2,}", "."); while (host.startsWith(".")) host = host.substring(1); while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        String path = rest, query = null; int q = rest.indexOf('?'); if (q >= 0) { path = rest.substring(0, q); query = rest.substring(q + 1); }
        if (path.isEmpty()) path = "/";
        path = path.replaceAll("/{2,}", "/");
        path = dots(path);
        return host + path + (query == null ? "" : "?" + query);
    }
    static String dots(String in) {                                   // RFC 3986 remove_dot_segments for an absolute path
        StringBuilder out = new StringBuilder();
        while (!in.isEmpty()) {
            if (in.startsWith("/./")) in = in.substring(2); else if (in.equals("/.")) in = "/";
            else if (in.startsWith("/../") || in.equals("/..")) { in = in.length() == 3 ? "/" : in.substring(3); out.setLength(Math.max(out.lastIndexOf("/"), 0)); }
            else { int e = in.indexOf('/', 1); if (e < 0) e = in.length(); out.append(in, 0, e); in = in.substring(e); }
        }
        return out.toString();
    }
    // up to 5 host suffixes x up to 6 path prefixes = at most 30 expressions per URL
    static List<String> expressions(String canonUrl) {
        int sl = canonUrl.indexOf('/'); String host = canonUrl.substring(0, sl), pq = canonUrl.substring(sl);
        String path = pq, query = null; int q = pq.indexOf('?'); if (q >= 0) { path = pq.substring(0, q); query = pq.substring(q + 1); }
        List<String> hosts = new ArrayList<>(); hosts.add(host);
        if (bug != Bug.NO_HOST_SUFFIXES) { String[] c = host.split("\\."); for (int i = Math.max(1, c.length - 5); i < c.length - 1; i++) hosts.add(String.join(".", Arrays.copyOfRange(c, i, c.length))); }
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        if (query != null) paths.add(path + "?" + query);
        paths.add(path);
        if (bug != Bug.NO_PATH_PREFIXES) { paths.add("/"); int from = 1; for (int k = 0; k < 3; k++) { int e = path.indexOf('/', from); if (e < 0) break; paths.add(path.substring(0, e + 1)); from = e + 1; } }
        List<String> out = new ArrayList<>(); for (String hh : hosts) for (String p : paths) out.add(hh + p);
        return out;
    }

    // ---------- hashes: a prefix is the first 4 bytes of SHA-256, stored with the sign bit flipped so that int order = unsigned order ----------
    static final ThreadLocal<MessageDigest> SHA = ThreadLocal.withInitial(() -> { try { return MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new RuntimeException(e); } });
    static final Map<String, byte[]> FULL = new HashMap<>();
    static byte[] full(String expr) { return FULL.computeIfAbsent(expr, e -> SHA.get().digest(e.getBytes(StandardCharsets.UTF_8))); }
    static int prefix(byte[] h) { int o = bug == Bug.PREFIX_FROM_LAST_BYTES ? 28 : 0; return ((h[o] & 0xff) << 24 | (h[o + 1] & 0xff) << 16 | (h[o + 2] & 0xff) << 8 | (h[o + 3] & 0xff)) ^ 0x80000000; }
    static int serverPrefix(byte[] h) { return ((h[0] & 0xff) << 24 | (h[1] & 0xff) << 16 | (h[2] & 0xff) << 8 | (h[3] & 0xff)) ^ 0x80000000; }
    static String checksum(int[] list) {
        MessageDigest md = SHA.get(); byte[] b = new byte[4];
        for (int p : list) { int u = p ^ 0x80000000; b[0] = (byte) (u >>> 24); b[1] = (byte) (u >>> 16); b[2] = (byte) (u >>> 8); b[3] = (byte) u; md.update(b); }
        return HexFormat.of().formatHex(md.digest()).substring(0, 16);
    }

    // ---------- the server ----------
    static final class Server {
        final Map<String, int[]> life = new HashMap<>();             // expression -> {added version, removed version (MAX if alive)}
        final Map<Integer, List<String>> byPrefix = new HashMap<>();
        final List<String> alive = new ArrayList<>(); final Map<String, Integer> aliveIdx = new HashMap<>();
        final List<int[]> lists = new ArrayList<>(); final List<String> sums = new ArrayList<>();
        final Map<Long, int[][]> diffCache = new HashMap<>();
        final List<List<String>> addedIn = new ArrayList<>();
        int version = -1; long fullHashSeen, prefixRequests;
        void publish(List<String> adds, List<String> removes, PrintWriter dump) {
            version++;
            for (String e : removes) { life.get(e)[1] = version; int i = aliveIdx.remove(e); String last = alive.remove(alive.size() - 1); if (!last.equals(e)) { alive.set(i, last); aliveIdx.put(last, i); } }
            for (String e : adds) { life.put(e, new int[] { version, Integer.MAX_VALUE }); byPrefix.computeIfAbsent(serverPrefix(full(e)), k -> new ArrayList<>()).add(e); aliveIdx.put(e, alive.size()); alive.add(e); }
            addedIn.add(adds);
            int[] all = new int[alive.size()]; for (int i = 0; i < all.length; i++) all[i] = serverPrefix(full(alive.get(i)));
            Arrays.sort(all); int n = 0; for (int i = 0; i < all.length; i++) if (n == 0 || all[i] != all[n - 1]) all[n++] = all[i];   // sorted, no repeats
            int[] l = Arrays.copyOf(all, n); lists.add(l); sums.add(checksum(l));
            if (dump != null) { for (String e : adds) dump.println("+ " + version + " " + e); for (String e : removes) dump.println("- " + version + " " + e); dump.println("V " + version + " " + sums.get(version)); }
        }
        boolean badAt(String expr, int v) { int[] t = life.get(expr); return t != null && t[0] <= v && v < t[1]; }
        // a diff from version a to b: removal indices into list a, then the additions (both sorted)
        int[][] diff(int a, int b) {
            return diffCache.computeIfAbsent((long) a << 32 | b, k -> {
                int[] x = lists.get(a), y = lists.get(b); int i = 0, j = 0; int[] rem = new int[x.length], add = new int[y.length]; int nr = 0, na = 0;
                while (i < x.length || j < y.length) {
                    if (j == y.length || i < x.length && x[i] < y[j]) rem[nr++] = i++;
                    else if (i == x.length || y[j] < x[i]) add[na++] = y[j++];
                    else { i++; j++; }
                }
                return new int[][] { Arrays.copyOf(rem, nr), Arrays.copyOf(add, na) };
            });
        }
        Set<String> fullHashes(byte[] request) {                      // the client sends 4 bytes; anything longer is a privacy leak
            prefixRequests++; if (request.length > 4) fullHashSeen++;
            int p = ((request[0] & 0xff) << 24 | (request[1] & 0xff) << 16 | (request[2] & 0xff) << 8 | (request[3] & 0xff)) ^ 0x80000000;
            Set<String> out = new HashSet<>(); for (String e : byPrefix.getOrDefault(p, List.of())) if (badAt(e, version)) out.add(HexFormat.of().formatHex(full(e)));
            return out;
        }
    }

    // ---------- clients ----------
    record Cached(Set<String> hashes, int expires, int version) {}
    static final class Client {
        final int id, kind, offFrom, offTo; int version = -1; int[] list = new int[0]; int lastReq = -100;
        final Map<Integer, Cached> cache = new HashMap<>(); String lastRaw;
        Client(int id, int kind, int offFrom, int offTo) { this.id = id; this.kind = kind; this.offFrom = offFrom; this.offTo = offTo; }
        boolean online(int t, Random r) {
            if (kind == 0) return r.nextInt(10) < 9;
            if (kind == 1) { int hr = t % 24; return hr >= 9 && hr < 17; }
            return (t < offFrom || t >= offTo) && r.nextInt(10) < 8;
        }
    }
    static final class Stats { long visits, badVisits, blocked, missed, falseBlocks, staleMisses, prefixHits, collisionHits, cacheHits, fullReq,
        updates, diffs, resetsOld, resetsCorrupt, resetsOther, resetsInitial, corrupted, diverged, minWait, privacy, bytesDiff, bytesReset;
        boolean ok() { return missed + falseBlocks + diverged + resetsOther + minWait + privacy == 0; } }

    // same value as checksum(list); skips the hashing when the list is equal to the server's list of version v
    static String sumOf(Server s, int v, int[] list) { return Arrays.equals(list, s.lists.get(v)) ? s.sums.get(v) : checksum(list); }
    static int[] applyDiff(int[] list, int[] rem, int[] add) {
        if (bug == Bug.REMOVALS_AFTER_ADDITIONS) return removeIdx(merge(list, add), rem);
        int inside = 0; for (int x : rem) if (x < list.length) inside++;
        int[] o = new int[list.length - inside + add.length]; int i = 0, k = 0, j = 0, n = 0;   // one pass: skip removed indices, merge in additions
        while (i < list.length || j < add.length) {
            if (i < list.length && k < rem.length && rem[k] == i) { i++; k++; continue; }
            if (j == add.length || i < list.length && list[i] < add[j]) o[n++] = list[i++]; else o[n++] = add[j++];
        }
        return n == o.length ? o : Arrays.copyOf(o, n);
    }
    static int[] removeIdx(int[] l, int[] idx) { boolean[] gone = new boolean[l.length]; for (int i : idx) if (i < l.length) gone[i] = true; int[] o = new int[l.length]; int n = 0; for (int i = 0; i < l.length; i++) if (!gone[i]) o[n++] = l[i]; return Arrays.copyOf(o, n); }
    static int[] merge(int[] a, int[] b) { int[] o = new int[a.length + b.length]; int i = 0, j = 0, n = 0; while (i < a.length || j < b.length) o[n++] = j == b.length || i < a.length && a[i] < b[j] ? a[i++] : b[j++]; return o; }

    static Stats world(boolean outbreak, PrintWriter dump) {
        Random r = new Random(outbreak ? 10802 : 10801); FULL.clear();
        Server s = new Server(); int nextBad = 0;
        List<String> init = new ArrayList<>(); for (int i = 0; i < 10_000; i++) init.add(newExpr(r, nextBad++));
        s.publish(init, List.of(), dump);
        COLLIDE.computeIfAbsent(outbreak, k -> collisions(s.lists.get(0)));
        List<Client> cs = new ArrayList<>();
        for (int i = 0; i < CLIENTS; i++) { int k = i % 10 < 6 ? 0 : i % 10 < 9 ? 1 : 2; int from = 24 * (2 + r.nextInt(14)); cs.add(new Client(i, k, from, from + 24 * (3 + r.nextInt(10)))); }
        Stats st = new Stats();
        for (int t = 0; t < TICKS; t++) {
            if (t > 0 && t % VERSION_EVERY == 0) {
                List<String> adds = new ArrayList<>(); int n = outbreak && t == 300 ? 1000 : 50; for (int i = 0; i < n; i++) adds.add(newExpr(r, nextBad++));
                List<String> rem = new ArrayList<>(); Set<String> chosen = new HashSet<>(); while (rem.size() < 25) { String e = s.alive.get(r.nextInt(s.alive.size())); if (chosen.add(e)) rem.add(e); }
                s.publish(adds, rem, dump);
            }
            for (Client c : cs) {
                if (!c.online(t, r)) continue;
                // 1. update, at most once every MIN_WAIT ticks
                int wait = bug == Bug.MIN_WAIT_IGNORED ? 1 : MIN_WAIT;
                if (t - c.lastReq >= wait) {
                    if (t - c.lastReq < MIN_WAIT) st.minWait++;
                    c.lastReq = t; st.updates++; if (dump != null) dump.println("R " + t + " " + c.id);
                    if (c.version != s.version) update(s, c, r, st, t, dump);
                }
                // 2. browse
                int nv = 1 + r.nextInt(3);
                for (int k = 0; k < nv; k++) visit(s, c, r, st, t, outbreak, dump);
            }
        }
        return st;
    }
    static void update(Server s, Client c, Random r, Stats st, int t, PrintWriter dump) {
        int from = c.version, to = s.version; String why;
        boolean tooOld = from < 0 || from < to - KEEP + 1;
        if (tooOld && !(bug == Bug.OLD_STATE_GETS_DIFF && from >= 0)) {
            c.list = s.lists.get(to).clone(); c.version = to; st.bytesReset += 4L * c.list.length;
            if (from < 0) st.resetsInitial++; else st.resetsOld++; why = from < 0 ? "initial" : "old";
        } else {
            int base = tooOld ? to - KEEP + 1 : from;                     // the planted bug: pretend the client is at the oldest kept version
            int[][] d = s.diff(base, to); int[] add = d[1]; boolean corrupt = false;
            if (add.length > 0 && r.nextInt(200) == 0) { add = Arrays.copyOf(add, add.length - 1); corrupt = true; st.corrupted++; }   // 0.5%: a proxy cut the response short
            int[] next = applyDiff(c.list, d[0], add); st.diffs++; st.bytesDiff += 4L * add.length + 3L * d[0].length;
            if (bug != Bug.NO_CHECKSUM && !sumOf(s, to, next).equals(s.sums.get(to))) {
                c.list = s.lists.get(to).clone(); st.bytesReset += 4L * c.list.length;
                if (corrupt) st.resetsCorrupt++; else st.resetsOther++; why = corrupt ? "corrupt" : "other";
            } else { c.list = next; why = corrupt ? "corrupt-kept" : "diff"; }
            c.version = to;
        }
        if (!Arrays.equals(c.list, s.lists.get(c.version))) st.diverged++;
        if (dump != null) dump.println("U " + t + " " + c.id + " " + from + " " + to + " " + why + " " + sumOf(s, c.version, c.list));
    }
    // safe hosts "safe<i>.example" whose expression "safe<i>.example/" has the same 4-byte prefix as some listed expression
    static final Map<Boolean, List<String>> COLLIDE = new HashMap<>();
    static List<String> collisions(int[] list) {
        List<String> out = new ArrayList<>(); MessageDigest md = SHA.get();
        for (int i = 0; out.size() < 8; i++) { String host = "safe" + i + ".example"; if (Arrays.binarySearch(list, serverPrefix(md.digest((host + "/").getBytes(StandardCharsets.UTF_8)))) >= 0) out.add(host); }
        return out;
    }
    static final String[] TLD = { "example", "test", "invalid" };
    static String newExpr(Random r, int n) {
        int k = r.nextInt(4);
        if (k == 0) return "bad" + n + "." + TLD[r.nextInt(3)] + "/";                                   // a whole host
        if (k == 3) return "c" + n + ".sites." + TLD[r.nextInt(3)] + "/";                              // a host deeper in a shared domain
        String site = "site" + r.nextInt(5000) + ".example";
        if (k == 1) return site + "/x" + n + "/";                                                        // a directory
        return site + "/x" + n + "/y" + r.nextInt(9) + ".html";                                         // one page
    }
    static String rawFor(Random r, String expr) {                     // a URL a user might really visit that the expression covers
        int sl = expr.indexOf('/'); String host = expr.substring(0, sl), path = expr.substring(sl);
        if (path.equals("/")) { if (r.nextBoolean()) host = (r.nextBoolean() ? "www." : "login.secure.") + host; path = "/p" + r.nextInt(50) + "/q.html"; }
        else if (path.endsWith("/")) path = path + "page" + r.nextInt(9) + ".html";
        if (r.nextInt(3) == 0) path += "?id=" + r.nextInt(1000);
        return disguise(r, host, path);
    }
    static String disguise(Random r, String host, String path) {      // variations that canonicalisation must undo
        String scheme = r.nextBoolean() ? "http://" : "https://";
        if (r.nextInt(4) == 0) scheme = scheme.toUpperCase(Locale.ROOT);
        if (r.nextInt(4) == 0) host = host.toUpperCase(Locale.ROOT);
        if (r.nextInt(8) == 0) host = host + ".";
        if (r.nextInt(6) == 0) host = host + (scheme.toLowerCase().startsWith("https") ? ":443" : ":80");
        if (r.nextInt(6) == 0) path = "/zz/.." + path;
        if (r.nextInt(6) == 0) path = path.replaceFirst("/", "/./");
        if (r.nextInt(8) == 0) path = path.replaceFirst("/", "//");
        if (r.nextInt(5) == 0) path = path + "#frag";
        return scheme + host + path;
    }
    static void visit(Server s, Client c, Random r, Stats st, int t, boolean outbreak, PrintWriter dump) {
        String raw;
        if (c.lastRaw != null && r.nextInt(4) == 0) raw = c.lastRaw;            // a reload or a second visit to the same page
        else {
        double badShare = outbreak && t >= 300 && t < 336 ? 0.10 : 0.03;
        if (r.nextDouble() < badShare) {
            List<String> pool = s.alive; String e;
            if (r.nextBoolean()) { List<String> fresh = s.addedIn.get(Math.max(0, s.version - r.nextInt(4))); e = fresh.get(r.nextInt(fresh.size())); if (!s.badAt(e, s.version)) e = pool.get(r.nextInt(pool.size())); }
            else e = pool.get(r.nextInt(pool.size()));
            raw = rawFor(r, e);
        } else if (r.nextInt(50) == 0) { List<String> cl = COLLIDE.get(outbreak); raw = disguise(r, cl.get(r.nextInt(cl.size())), "/p" + r.nextInt(100) + "/a.html"); }   // a safe host whose prefix collides
        else raw = disguise(r, (r.nextInt(3) == 0 ? "www." : "") + "site" + r.nextInt(5000) + ".example", "/p" + r.nextInt(100) + "/a" + r.nextInt(30) + ".html" + (r.nextInt(4) == 0 ? "?q=" + r.nextInt(99) : ""));
        }
        c.lastRaw = raw;
        st.visits++;
        // the client's check
        String cu = bug == Bug.NO_CANONICALIZE ? raw.replaceFirst("(?i)^https?://", "") : canon(raw);
        if (bug == Bug.NO_CANONICALIZE && !cu.contains("/")) cu = cu + "/";
        boolean blocked = false, viaCache = false; int cacheVersion = -1; int hits = 0;
        for (String e : expressions(cu)) {
            byte[] h = full(e); int p = prefix(h);
            if (Arrays.binarySearch(c.list, p) < 0) continue;
            hits++;
            if (bug == Bug.BLOCK_ON_PREFIX) { blocked = true; break; }
            Cached ca = c.cache.get(p); Set<String> hashes;
            if (ca != null && ca.expires() > t && ca.version() >= c.version) { hashes = ca.hashes(); st.cacheHits++; viaCache = true; cacheVersion = ca.version(); }
            else {
                byte[] req = bug == Bug.SENDS_FULL_HASH ? h : Arrays.copyOf(h, 4);
                hashes = s.fullHashes(req); st.fullReq++; if (dump != null) dump.println("H " + t + " " + c.id + " " + HexFormat.of().formatHex(req)); c.cache.put(p, new Cached(hashes, t + CACHE_TTL, s.version));
            }
            if (hashes.contains(HexFormat.of().formatHex(h))) { blocked = true; break; }
        }
        // the truth, from the canonical URL (never from the client's possibly broken view)
        List<String> ex; { Bug b = bug; bug = Bug.NONE; ex = expressions(canon(raw)); bug = b; }
        boolean badNow = false, badClient = false, badCache = false;
        for (String e : ex) { badNow |= s.badAt(e, s.version); badClient |= c.version >= 0 && s.badAt(e, c.version); if (viaCache) badCache |= s.badAt(e, cacheVersion); }
        if (badNow) st.badVisits++;
        if (blocked) st.blocked++;
        if (hits > 0) st.prefixHits++;
        if (hits > 0 && !badClient) st.collisionHits++;
        if (!blocked && badNow && badClient) st.missed++;
        if (!blocked && badNow && !badClient) st.staleMisses++;
        if (blocked && !badNow && !(viaCache && badCache)) st.falseBlocks++;
        if (dump != null) dump.println("Q " + t + " " + c.id + " " + c.version + " " + (blocked ? 1 : 0) + " " + (viaCache ? cacheVersion : -1) + " " + raw);
        st.privacy = s.fullHashSeen;
    }

    public static void main(String[] args) throws IOException {
        String dumpDir = args.length > 0 ? args[0] : null;
        System.out.println("1. Canonicalisation and expressions");
        for (String u : new String[] { "HTTP://Login.Secure.Bad7.Test.:80/a/./b/../c//d.html?x=1#top", "https://site12.example/x5/" })
            System.out.println("   " + u + "\n     -> " + canon(u) + "\n     -> " + expressions(canon(u)).size() + " expressions: " + expressions(canon(u)));
        byte[] h = full("bad7.test/");
        System.out.printf("   SHA-256(\"bad7.test/\") = %s..., 4-byte prefix %08x%n", HexFormat.of().formatHex(h).substring(0, 16), serverPrefix(h) ^ 0x80000000);
        System.out.println("2. Worlds: 150 clients (60% always on, 30% office hours, 10% away 3-12 days), 30 days of hourly ticks, a new list version every 6 hours");
        Stats[] base = new Stats[2];
        for (int w = 0; w < 2; w++) {
            PrintWriter pw = dumpDir == null ? null : new PrintWriter(new BufferedWriter(new FileWriter(dumpDir + "/" + (w == 0 ? "normal" : "outbreak") + "-NONE.txt")));
            Stats st = base[w] = world(w == 1, pw); if (pw != null) { pw.println("C " + counts(st)); pw.close(); }
            System.out.printf("   %-8s visits %,d (to listed URLs %,d), blocked %,d; missed because the client's list was behind %,d%n", w == 0 ? "normal" : "outbreak", st.visits, st.badVisits, st.blocked, st.staleMisses);
            System.out.printf("            prefix matches %,d (of which collisions with no listed URL %,d), full-hash requests %,d, answered from cache %,d%n", st.prefixHits, st.collisionHits, st.fullReq, st.cacheHits);
            System.out.printf("            updates %,d: diffs %,d, resets %,d initial + %,d too old + %,d after a corrupted diff (%,d corrupted); bytes: diffs %,d KB, full lists %,d KB%n", st.updates, st.diffs, st.resetsInitial, st.resetsOld, st.resetsCorrupt, st.corrupted, st.bytesDiff / 1024, st.bytesReset / 1024);
            System.out.printf("            checks: missed %d, false blocks %d, lists diverged %d, unexplained resets %d, min-wait violations %d, full hashes seen by the server %d -> %s%n", st.missed, st.falseBlocks, st.diverged, st.resetsOther, st.minWait, st.privacy, st.ok() ? "pass" : "FAIL");
        }
        System.out.println("3. Planted bugs (each must fail a check in at least one world):");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; bug = b; long[] sum = new long[6]; int fails = 0;
            for (int w = 0; w < 2; w++) {
                PrintWriter pw = dumpDir == null ? null : new PrintWriter(new BufferedWriter(new FileWriter(dumpDir + "/" + (w == 0 ? "normal" : "outbreak") + "-" + b + ".txt")));
                Stats st = world(w == 1, pw); if (pw != null) { pw.println("C " + counts(st)); pw.close(); }
                sum[0] += st.missed; sum[1] += st.falseBlocks; sum[2] += st.diverged; sum[3] += st.resetsOther; sum[4] += st.minWait; sum[5] += st.privacy; if (!st.ok()) fails++;
            }
            caught += fails > 0 ? 1 : 0;
            System.out.printf("   %-24s worlds failing %d of 2: missed %,d, false blocks %,d, diverged %,d, unexplained resets %,d, min-wait %,d, privacy %,d%s%n", b, fails, sum[0], sum[1], sum[2], sum[3], sum[4], sum[5], fails > 0 ? "" : "  NOT CAUGHT");
        }
        bug = Bug.NONE;
        System.out.println("   " + caught + "/" + (Bug.values().length - 1) + " planted bugs caught");
    }
    static String counts(Stats s) { return s.visits + " " + s.blocked + " " + s.missed + " " + s.falseBlocks + " " + s.staleMisses + " " + s.diverged + " " + s.resetsOther + " " + s.minWait + " " + s.privacy + " " + s.updates; }
}
```

Real output (JDK 21):

```text
1. Canonicalisation and expressions
   HTTP://Login.Secure.Bad7.Test.:80/a/./b/../c//d.html?x=1#top
     -> login.secure.bad7.test/a/c/d.html?x=1
     -> 15 expressions: [login.secure.bad7.test/a/c/d.html?x=1, login.secure.bad7.test/a/c/d.html, login.secure.bad7.test/, login.secure.bad7.test/a/, login.secure.bad7.test/a/c/, secure.bad7.test/a/c/d.html?x=1, secure.bad7.test/a/c/d.html, secure.bad7.test/, secure.bad7.test/a/, secure.bad7.test/a/c/, bad7.test/a/c/d.html?x=1, bad7.test/a/c/d.html, bad7.test/, bad7.test/a/, bad7.test/a/c/]
   https://site12.example/x5/
     -> site12.example/x5/
     -> 2 expressions: [site12.example/x5/, site12.example/]
   SHA-256("bad7.test/") = 09c88ee7cbdd11f8..., 4-byte prefix 09c88ee7
2. Worlds: 150 clients (60% always on, 30% office hours, 10% away 3-12 days), 30 days of hourly ticks, a new list version every 6 hours
   normal   visits 151,809 (to listed URLs 4,593), blocked 4,558; missed because the client's list was behind 35
            prefix matches 7,085 (of which collisions with no listed URL 2,527), full-hash requests 5,437, answered from cache 1,648
            updates 39,833: diffs 14,727, resets 150 initial + 15 too old + 82 after a corrupted diff (82 corrupted); bytes: diffs 4,653 KB, full lists 10,220 KB
            checks: missed 0, false blocks 0, lists diverged 0, unexplained resets 0, min-wait violations 0, full hashes seen by the server 0 -> pass
   outbreak visits 151,197 (to listed URLs 5,062), blocked 5,010; missed because the client's list was behind 52
            prefix matches 7,015 (of which collisions with no listed URL 2,005), full-hash requests 5,418, answered from cache 1,597
            updates 39,738: diffs 14,695, resets 150 initial + 15 too old + 77 after a corrupted diff (77 corrupted); bytes: diffs 5,183 KB, full lists 10,214 KB
            checks: missed 0, false blocks 0, lists diverged 0, unexplained resets 0, min-wait violations 0, full hashes seen by the server 0 -> pass
3. Planted bugs (each must fail a check in at least one world):
   NO_CANONICALIZE          worlds failing 2 of 2: missed 5,325, false blocks 0, diverged 0, unexplained resets 0, min-wait 0, privacy 0
   NO_HOST_SUFFIXES         worlds failing 2 of 2: missed 2,240, false blocks 0, diverged 0, unexplained resets 0, min-wait 0, privacy 0
   NO_PATH_PREFIXES         worlds failing 2 of 2: missed 7,156, false blocks 0, diverged 0, unexplained resets 0, min-wait 0, privacy 0
   BLOCK_ON_PREFIX          worlds failing 2 of 2: missed 0, false blocks 4,532, diverged 0, unexplained resets 0, min-wait 0, privacy 0
   PREFIX_FROM_LAST_BYTES   worlds failing 2 of 2: missed 9,568, false blocks 0, diverged 0, unexplained resets 0, min-wait 0, privacy 0
   REMOVALS_AFTER_ADDITIONS worlds failing 2 of 2: missed 0, false blocks 0, diverged 0, unexplained resets 29,263, min-wait 0, privacy 0
   NO_CHECKSUM              worlds failing 2 of 2: missed 1, false blocks 0, diverged 6,955, unexplained resets 0, min-wait 0, privacy 0
   OLD_STATE_GETS_DIFF      worlds failing 2 of 2: missed 0, false blocks 0, diverged 0, unexplained resets 30, min-wait 0, privacy 0
   MIN_WAIT_IGNORED         worlds failing 2 of 2: missed 0, false blocks 0, diverged 0, unexplained resets 0, min-wait 134,365, privacy 0
   SENDS_FULL_HASH          worlds failing 2 of 2: missed 0, false blocks 0, diverged 0, unexplained resets 0, min-wait 0, privacy 10,855
   10/10 planted bugs caught
```

**What the output shows:**
- **Canonicalisation (top):** the messy URL becomes one canonical form with 15 expressions; `site12.example/x5/` has only 2 (the path is already a directory, so "exact path" and "first directory" are the same). The 4-byte prefix of `bad7.test/` is just the first 8 hex digits of its SHA-256.
- **Normal world:**
  - 151,809 visits, 4,593 to URLs listed at that moment; **4,558 blocked**.
  - The other **35** were "missed because the client's list was behind": the entry was added after the client's last update. That's not a bug; it's the price of updating every few hours, and the reason freshness matters. The check "missed 0" counts only misses of entries the client's own version contained.
  - 7,085 prefix matches: 2,527 were collisions (nearly all from the 8 planted colliding hosts and reloads of them); every one was cleared by the full-hash check. **1,648** matches were answered from the cache (mostly reloads), and 5,437 went to the server.
  - 39,833 update requests, 14,727 of which got a diff; the rest found the client already at the newest version (an empty answer). **82 diffs arrived cut short; every one failed the checksum and was repaired by a reset.** 15 resets were for clients back from 3–12 days away (more than 8 versions behind), 150 were first-time downloads.
  - **Bytes:** 4,653 KB of diffs vs **10,220 KB of full lists** for only 247 resets. Same lesson as the estimates: resets dominate.
- **Outbreak world:** the 1,000-entry version at hour 300 and the 10% bad share raised the stale misses to **52**: clients that hadn't fetched the new version yet. Shorter update intervals during an outbreak (the server can lower the minimum wait) shrink exactly this number.
- **The planted bugs, all caught:**
  - The five lookup bugs are in the table in section 8.
  - `REMOVALS_AFTER_ADDITIONS`: removal indices point into the **old** list; applied after the additions they hit the wrong positions. The checksum caught it every time: **29,263 resets** with no corruption to explain them.
  - `NO_CHECKSUM`: cut-short diffs were kept, so lists **diverged 6,955 times** (a broken list stays broken through later diffs), and 1 listed URL was missed because of it.
  - `OLD_STATE_GETS_DIFF`: a client too old for any kept diff got the oldest kept diff anyway; the checksum caught all **30**.
  - `MIN_WAIT_IGNORED`: 134,365 early requests; `SENDS_FULL_HASH`: 10,855 privacy leaks.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent check of BlockSim's dumps in Python: rebuilds every list version from the + / - lines, recomputes the 4-byte
# SHA-256 prefixes and the list checksums with hashlib, canonicalises every visited URL with its own code, rebuilds the
# expressions, recomputes what the right answer was, and recounts every number on the Java C line.
import sys, os, hashlib, re
from collections import Counter, defaultdict
from multiprocessing import Pool
VERSION_EVERY, MIN_WAIT = 6, 2

def canon(raw):
    s = raw.split('#', 1)[0]
    m = re.match(r'(?i)https?://', s)
    if m: s = s[m.end():]
    cut = min([i for i in (s.find('/'), s.find('?')) if i >= 0] or [len(s)])
    host, rest = s[:cut], s[cut:]
    host = host.split(':', 1)[0].lower()
    host = '.'.join(p for p in host.split('.') if p)          # drops empty labels: leading, trailing and repeated dots
    path, q, query = rest.partition('?')
    segs, out = [x for x in path.split('/')[1:]], []
    trail = False
    for i, g in enumerate(segs):
        last = i == len(segs) - 1
        if g == '' and not last: continue                      # "//" collapses
        if g == '.': trail = last; continue
        if g == '..':
            if out: out.pop()
            trail = last; continue
        out.append(g); trail = False
    p = '/' + '/'.join(x for x in out if x != '')
    if (trail or (segs and segs[-1] == '')) and not p.endswith('/'): p += '/'
    return host + p + ('?' + query if q else '')

def expressions(c):
    sl = c.index('/'); host, pq = c[:sl], c[sl:]
    path, q, query = pq.partition('?')
    labels = host.split('.')
    hosts = [host] + ['.'.join(labels[i:]) for i in range(max(1, len(labels) - 5), len(labels) - 1)]
    paths = []
    def add(x):
        if x not in paths: paths.append(x)
    if q: add(path + '?' + query)
    add(path); add('/')
    parts = path.split('/')                                    # '', 'a', 'c', 'd.html'
    for k in range(1, min(4, len(parts) - 1)): add('/'.join(parts[:k + 1]) + '/')
    return [h + p for h in hosts for p in paths]

PRE = {}
def pre(e):
    v = PRE.get(e)
    if v is None: v = PRE[e] = hashlib.sha256(e.encode()).digest()[:4]
    return v

def check(fn):
    life, bypre, sums, mine, cnt = {}, defaultdict(list), {}, {}, Counter()
    lastR, problems = {}, []
    c = Counter(); pendingH = []; exact = exact_ok = 0
    def bad(e, v):
        t = life.get(e); return t is not None and t[0] <= v < t[1]
    def inlist(p, v): return any(life[x][0] <= v < life[x][1] for x in bypre.get(p, ()))
    for line in open(fn):
        k, rest = line[0], line[2:].rstrip('\n')
        if k == '+':
            v, e = rest.split(' ', 1); v = int(v); life[e] = [v, 1 << 40]; bypre[pre(e)].append(e); cnt[pre(e)] += 1
        elif k == '-':
            v, e = rest.split(' ', 1); v = int(v); life[e][1] = v; cnt[pre(e)] -= 1
            if cnt[pre(e)] == 0: del cnt[pre(e)]
        elif k == 'V':
            v, s = rest.split(); v = int(v); sums[v] = s
            mine[v] = hashlib.sha256(b''.join(sorted(cnt))).hexdigest()[:16]
            if mine[v] != s: problems.append('checksum of version %d' % v)
        elif k == 'R':
            t, cl = map(int, rest.split()); c['updates'] += 1
            if cl in lastR and t - lastR[cl] < MIN_WAIT: c['minWait'] += 1
            lastR[cl] = t
        elif k == 'U':
            t, cl, a, b, why, s = rest.split(); b = int(b)
            if s != sums[b]: c['diverged'] += 1
            if why == 'other': c['resetsOther'] += 1
        elif k == 'H':
            t, cl, h = rest.split(); pendingH.append(h)
            if len(h) > 8: c['privacy'] += 1
        elif k == 'Q':
            t, cl, cv, blocked, cav, raw = rest.split(' ', 5); t, cv, blocked, cav = int(t), int(cv), int(blocked), int(cav)
            now = t // VERSION_EVERY; ex = expressions(canon(raw))
            badNow = any(bad(e, now) for e in ex); badCl = cv >= 0 and any(bad(e, cv) for e in ex)
            badCa = cav >= 0 and any(bad(e, cav) for e in ex)
            c['visits'] += 1; c['blocked'] += blocked
            if not blocked and badNow and badCl: c['missed'] += 1
            if not blocked and badNow and not badCl: c['staleMisses'] += 1
            if blocked and not badNow and not (cav >= 0 and badCa): c['falseBlocks'] += 1
            if 'NONE' in fn and cav < 0:                       # what a correct client must answer, without a cache
                exact += 1; want = any(inlist(pre(e), cv) and bad(e, now) for e in ex); exact_ok += want == bool(blocked)
            pendingH = []
        elif k == 'C':
            java = list(map(int, rest.split()))
    names = ['visits', 'blocked', 'missed', 'falseBlocks', 'staleMisses', 'diverged', 'resetsOther', 'minWait', 'privacy', 'updates']
    py = [c[n] for n in names]
    return os.path.basename(fn), py, java, problems, len(sums), exact, exact_ok

if __name__ == '__main__':
    d = sys.argv[1]; files = sorted(os.listdir(d), key=lambda f: (f.split('-')[1] != 'NONE.txt', f))
    with Pool(8) as pool: res = pool.map(check, [os.path.join(d, f) for f in files])
    allok = True
    for name, py, java, probs, nv, ex, exok in res:
        same = py == java and not probs and ex == exok; allok &= same
        print('%-34s versions %d, checksums recomputed %s, counts %s%s' % (name, nv, 'ok' if not probs else 'BAD ' + str(probs[:3]), 'equal' if py == java else 'DIFFER py=%s java=%s' % (py, java),
              ', correct-client answers (no cache) %d/%d' % (exok, ex) if ex else ''))
    print('files %d, all equal: %s' % (len(res), allok))
```

Output:

```text
normal-NONE.txt                    versions 120, checksums recomputed ok, counts equal, correct-client answers (no cache) 150161/150161
outbreak-NONE.txt                  versions 120, checksums recomputed ok, counts equal, correct-client answers (no cache) 149600/149600
normal-BLOCK_ON_PREFIX.txt         versions 120, checksums recomputed ok, counts equal
normal-MIN_WAIT_IGNORED.txt        versions 120, checksums recomputed ok, counts equal
normal-NO_CANONICALIZE.txt         versions 120, checksums recomputed ok, counts equal
normal-NO_CHECKSUM.txt             versions 120, checksums recomputed ok, counts equal
normal-NO_HOST_SUFFIXES.txt        versions 120, checksums recomputed ok, counts equal
normal-NO_PATH_PREFIXES.txt        versions 120, checksums recomputed ok, counts equal
normal-OLD_STATE_GETS_DIFF.txt     versions 120, checksums recomputed ok, counts equal
normal-PREFIX_FROM_LAST_BYTES.txt  versions 120, checksums recomputed ok, counts equal
normal-REMOVALS_AFTER_ADDITIONS.txt versions 120, checksums recomputed ok, counts equal
normal-SENDS_FULL_HASH.txt         versions 120, checksums recomputed ok, counts equal
outbreak-BLOCK_ON_PREFIX.txt       versions 120, checksums recomputed ok, counts equal
outbreak-MIN_WAIT_IGNORED.txt      versions 120, checksums recomputed ok, counts equal
outbreak-NO_CANONICALIZE.txt       versions 120, checksums recomputed ok, counts equal
outbreak-NO_CHECKSUM.txt           versions 120, checksums recomputed ok, counts equal
outbreak-NO_HOST_SUFFIXES.txt      versions 120, checksums recomputed ok, counts equal
outbreak-NO_PATH_PREFIXES.txt      versions 120, checksums recomputed ok, counts equal
outbreak-OLD_STATE_GETS_DIFF.txt   versions 120, checksums recomputed ok, counts equal
outbreak-PREFIX_FROM_LAST_BYTES.txt versions 120, checksums recomputed ok, counts equal
outbreak-REMOVALS_AFTER_ADDITIONS.txt versions 120, checksums recomputed ok, counts equal
outbreak-SENDS_FULL_HASH.txt       versions 120, checksums recomputed ok, counts equal
files 22, all equal: True
```

- From the dumps alone, Python rebuilt all **120 list versions** of each of the 22 runs and got **the same 120 checksums** with `hashlib`, so the prefix bytes, the unsigned sort order and the checksum format agree between two implementations.
- With its own canonicaliser (a segment stack, not Java's string loop) and its own expression builder, it recounted visits, blocks, misses, stale misses, false blocks, divergences, unexplained resets, early requests, privacy leaks and update requests: **all equal** in all 22 runs.
- For every visit of the two correct runs that didn't use the cache, it also recomputed what a correct client **must** answer (some expression's prefix is in the client's version and its full hash is listed now): **150,161 of 150,161** and **149,600 of 149,600** matched the Java client.

## 10. Deep dive: updates for a billion clients (versions, diffs, checksums, resets)
> **In one line:** send removals as indices into the old list and apply them before the additions; check a SHA-256 of the whole new list; on any mismatch, reset; keep diffs for older versions so returning devices don't need a reset; and let the server set the minimum wait.

**Applying a diff, step by step** (the simulation's `applyDiff`):
1. Old list (sorted): `[10, 20, 30, 40]`. Diff: removals `[1, 3]` (positions in the old list: 20 and 40), additions `[25, 50]`.
2. Remove first: `[10, 30]`. Then merge in the additions: `[10, 25, 30, 50]`.
3. Hash the new list; compare with the server's checksum for the new version. Equal: save the list and the new state. Different: discard and ask for a full update.

Doing it the other way round (merge `[25, 50]` first: `[10, 20, 25, 30, 40, 50]`, then remove positions 1 and 3: `[10, 25, 40, 50]`) removes 20 and 30 (30 should have stayed) and keeps 40 (which should have gone). That's `REMOVALS_AFTER_ADDITIONS`. Both orders give lists of the right length, so only a checksum notices.

- **Why the checksum covers the whole list,** not the diff: it catches every way a list can go wrong (a cut-short response, a bug in the client's merge, disk corruption, a diff applied to the wrong base) with one comparison. It costs about 27.8–29.0 ms for 12 MB in Java (section 11), once per update.
- **Resets are the safety net:** any doubt → full list. They are correct but expensive, so the protocol tries to avoid them: diffs for the last K versions, Rice coding, and caching.
- **Version tokens, not timestamps:** a client says "I have version 41", which the server maps to an exact list. "I updated at 10:00" would be ambiguous.
- **Minimum wait and back-off:** the server sets `minimumWaitDuration` in every response; on errors the client backs off exponentially with jitter (1, 2, 4… minutes, capped at a day). Without it, a server outage followed by recovery sees every client retry at once (a thundering herd, Day 40).
- **Outbreaks:** when a big campaign starts, the list builder can publish more often and the server can lower the minimum wait for a while; the outbreak world's 52 stale misses are what that buys back.
- **Rollout of a bad version:** a list version that blocks a popular site (a false positive on `bank.example/`) must be fixed in the next version quickly, and clients' caches must expire. Short positive cache durations and a fast "remove" path matter as much as fast adds.

## 11. Deep dive: the costs, timed
```java
import java.nio.charset.StandardCharsets;
import java.util.*;

// Times the client-side pieces of BlockSim on JDK 21 (best of several rounds inside one run), at the real size of 3,000,000 prefixes.
public class BlockBench {
    // Rice coding of the gaps between sorted unsigned prefixes: quotient in unary (q ones then a zero), then k low bits
    static long[] riceEncode(int[] sorted, int k, int[] bitsOut) {
        long[] w = new long[sorted.length / 2 + 16]; int pos = 0; long prev = 0;
        for (int p : sorted) {
            long u = (p ^ 0x80000000) & 0xffffffffL, g = u - prev; prev = u; long q = g >>> k;
            if ((pos + q + 1 + k) / 64 + 2 > w.length) w = Arrays.copyOf(w, w.length * 2);
            for (long i = 0; i < q; i++, pos++) w[pos >>> 6] |= 1L << (pos & 63);
            pos++;                                                               // the stop bit is a 0
            for (int b = k - 1; b >= 0; b--, pos++) if ((g >>> b & 1) != 0) w[pos >>> 6] |= 1L << (pos & 63);
        }
        bitsOut[0] = pos; return w;
    }
    static int[] riceDecode(long[] w, int n, int k) {
        int[] out = new int[n]; long pos = 0, prev = 0;
        for (int i = 0; i < n; i++) {
            long q = 0; while ((w[(int) (pos >>> 6)] >>> (pos & 63) & 1) != 0) { q++; pos++; } pos++;
            long r = 0; for (int b = 0; b < k; b++, pos++) r = r << 1 | (w[(int) (pos >>> 6)] >>> (pos & 63) & 1);
            prev += q << k | r; out[i] = (int) prev ^ 0x80000000;
        }
        return out;
    }
    public static void main(String[] args) {
        long sink = 0;
        SplittableRandom r = new SplittableRandom(108);
        // 1. canonicalise + expressions + SHA-256 prefixes of one URL
        String[] urls = new String[20_000];
        for (int i = 0; i < urls.length; i++) urls[i] = "HTTPS://WWW.Shop" + r.nextInt(1000) + ".Example.:443/a/./b/../c" + i + "//d.html?id=" + i + "#top";
        java.security.MessageDigest md; try { md = java.security.MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new RuntimeException(e); }
        double cu = Double.MAX_VALUE; long exprs = 0;
        for (int round = 0; round < 7; round++) {
            long t = System.nanoTime(); exprs = 0;
            for (String u : urls) for (String e : BlockSim.expressions(BlockSim.canon(u))) { sink += md.digest(e.getBytes(StandardCharsets.UTF_8))[0]; exprs++; }
            cu = Math.min(cu, (System.nanoTime() - t) / 1e3 / urls.length);
        }
        // 2. a list of 3,000,000 sorted prefixes: binary search vs HashSet<Integer>
        int n = 3_000_000; int[] all = new int[n]; for (int i = 0; i < n; i++) all[i] = r.nextInt();
        Arrays.sort(all); int m = 0; for (int i = 0; i < n; i++) if (m == 0 || all[i] != all[m - 1]) all[m++] = all[i]; int[] list = Arrays.copyOf(all, m);
        int[] probe = new int[1_000_000]; for (int i = 0; i < probe.length; i++) probe[i] = i % 2 == 0 ? list[r.nextInt(list.length)] : r.nextInt();
        double bs = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) { long t = System.nanoTime(); for (int p : probe) if (Arrays.binarySearch(list, p) >= 0) sink++; bs = Math.min(bs, (System.nanoTime() - t) / (double) probe.length); }
        HashSet<Integer> hs = new HashSet<>(); for (int p : list) hs.add(p);
        double hl = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) { long t = System.nanoTime(); for (int p : probe) if (hs.contains(p)) sink++; hl = Math.min(hl, (System.nanoTime() - t) / (double) probe.length); }
        // 3. checksum of the whole list, and applying one diff
        double ck = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) { long t = System.nanoTime(); sink += BlockSim.checksum(list).charAt(0); ck = Math.min(ck, (System.nanoTime() - t) / 1e6); }
        int[] rem = new int[625]; TreeSet<Integer> ri = new TreeSet<>(); while (ri.size() < 625) ri.add(r.nextInt(list.length)); int z = 0; for (int x : ri) rem[z++] = x;
        int[] add = new int[833]; for (int i = 0; i < add.length; i++) add[i] = r.nextInt(); Arrays.sort(add);
        double ap = Double.MAX_VALUE;
        for (int round = 0; round < 7; round++) { long t = System.nanoTime(); sink += BlockSim.applyDiff(list, rem, add).length; ap = Math.min(ap, (System.nanoTime() - t) / 1e6); }
        // 4. Rice coding
        int k = 9; int[] bits = new int[1]; long[] enc = null; double re = Double.MAX_VALUE, rd = Double.MAX_VALUE; int[] back = null;
        for (int round = 0; round < 5; round++) { long t = System.nanoTime(); enc = riceEncode(list, k, bits); re = Math.min(re, (System.nanoTime() - t) / 1e6); }
        for (int round = 0; round < 5; round++) { long t = System.nanoTime(); back = riceDecode(enc, list.length, k); rd = Math.min(rd, (System.nanoTime() - t) / 1e6); }
        System.out.printf("canonicalise + expressions + SHA-256 of one URL (%,d URLs, %.0f expressions each): %.2f us%n", urls.length, exprs / (double) urls.length, cu);
        System.out.printf("one lookup in %,d sorted prefixes: binary search %.0f ns, HashSet<Integer> %.0f ns (half the probes present)%n", list.length, bs, hl);
        System.out.printf("memory: int[] %.1f MB; HashSet<Integer> roughly %.0f MB (about 48-56 bytes per entry)%n", list.length * 4 / 1e6, list.length * 52 / 1e6);
        System.out.printf("SHA-256 checksum of the whole list (%.0f MB): %.1f ms%n", list.length * 4 / 1e6, ck);
        System.out.printf("apply one diff (625 removal indices + 833 additions) to the list: %.1f ms%n", ap);
        System.out.printf("Rice coding with k = %d: %,d bits = %.2f bits per prefix = %.2f MB; round trip equal: %b%n", k, bits[0], bits[0] / (double) list.length, bits[0] / 8e6, Arrays.equals(back, list));
        System.out.printf("Rice encode: %.0f ms, decode: %.0f ms%n", re, rd);
        System.out.println("(checksum " + (sink % 7 + 7) % 7 + ")");
    }
}
```

Real output (JDK 21):

```text
canonicalise + expressions + SHA-256 of one URL (20,000 URLs, 10 expressions each): 1.73 us
one lookup in 2,999,000 sorted prefixes: binary search 200 ns, HashSet<Integer> 28 ns (half the probes present)
memory: int[] 12.0 MB; HashSet<Integer> roughly 156 MB (about 48-56 bytes per entry)
SHA-256 checksum of the whole list (12 MB): 28.2 ms
apply one diff (625 removal indices + 833 additions) to the list: 4.0 ms
Rice coding with k = 9: 36,970,012 bits = 12.33 bits per prefix = 4.62 MB; round trip equal: true
Rice encode: 141 ms, decode: 63 ms
(checksum 0)
```

- Canonicalising a URL, building its 10 expressions and hashing them with SHA-256 takes **1.68–1.86 µs**. A page load takes hundreds of milliseconds; the check is invisible.
- One lookup in 2,999,000 sorted prefixes: **194–203 ns** by binary search, **27–57 ns** in a `HashSet<Integer>`. The set is faster but costs roughly 13 times the memory (my estimate of 48–56 bytes per boxed entry vs 4); at a few lookups per page the sorted array wins. (3,000,000 random 32-bit numbers had 1,000 repeats, which is why the list has 2,999,000: random 4-byte prefixes do collide with each other, about n² / 2^33 times.)
- The SHA-256 checksum of the 12 MB list: **27.8–29.0 ms**; applying a diff of 625 removals and 833 additions: **3.6–6.7 ms**. Both once per update, every 30 minutes.
- **Rice coding** with k = 9: **12.33 bits per prefix, 4.62 MB** for 3 million prefixes, and decoding gives back the same list. Encoding took **130–141 ms** and decoding **60–67 ms**, both once per reset.

**How Rice coding works, in one example:** sorted prefixes 1,000, 2,700, 3,100 have gaps 1,000, 1,700, 400. With k = 9 (512): 1,000 = 1 × 512 + 488 → unary `1` then stop `0`, then 488 in 9 bits; 1,700 = 3 × 512 + 164 → `1110` + 164 in 9 bits; 400 = 0 × 512 + 400 → `0` + 400 in 9 bits. Gaps near the average take about k + 2 bits instead of 32.

## 12. Deep dive: privacy and what the server can still learn
- **Prefix only:** the server sees 4 bytes that match many URLs; the client adds decoys and asks about all matching prefixes of a page together.
- **No identifiers:** requests carry no user id; cookies are not sent; the client state token is the same for every client at that version.
- **What still leaks:** the IP address and timing (a request for a prefix that only matches one popular site's page, at 9:00, from your IP). Newer designs send the real-time prefix checks through an **Oblivious HTTP relay**: the relay sees your IP but not the request, the server sees the request but not your IP (Safe Browsing v5's real-time mode, as I know it).
- **The full-URL alternative:** some systems (enterprise proxies, some reputation services) send the full URL for a better verdict on unknown pages. It's simpler and catches brand-new pages, but it's a privacy decision, made with the user's consent.
- **Popular-URL tables:** never send a full hash. A server (or anyone who sees the traffic) can hash the top billion URLs and reverse a 32-byte hash by lookup.

## 13. Failures
| Failure | What happens | Mitigation |
|---|---|---|
| Update API overloaded | clients can't refresh; lists go stale | diffs served from CDN edges as static files; the server raises the minimum wait; clients back off with jitter |
| A cut-short or corrupted diff | the client's list is wrong | checksum after every update; reset on mismatch (82 + 77 in the simulation, all repaired) |
| A client offline for weeks | its version's diff is gone | reset with the full list (15 per world); keep more old diffs if resets dominate bandwidth |
| A bad list version (false positive on a popular site) | millions of red pages | fast removal path, short positive cache durations, canary rollout of new versions, an allow-list of top sites checked before publishing |
| Full-hash API down | prefix matches can't be confirmed | fail open (load the page, maybe with a softer warning) or fail closed for high-confidence lists; never block on the prefix alone |
| Clock or version confusion | client applies a diff to the wrong base | the checksum catches it (`OLD_STATE_GETS_DIFF`, 30 caught) |
| An outbreak of new phishing pages | users visit pages added minutes ago | publish more often, lower the minimum wait, real-time checks for uncommon URLs |
| Attackers vary URLs to dodge the list | each victim gets a unique URL | list the host or directory expression, not the page; canonicalise; classify by content at the crawler |

## 14. Java built-ins used today, explained
| Built-in | What it does | Used for |
|---|---|---|
| `MessageDigest.getInstance("SHA-256")` | a thread-unsafe digest; `digest(bytes)` returns 32 bytes; `update` feeds bytes in pieces | full hashes, the list checksum |
| `ThreadLocal.withInitial(...)` | one object per thread, created on first use | one `MessageDigest` per thread |
| `HexFormat.of().formatHex(bytes)` | bytes to lowercase hex (Java 17+) | comparing full hashes, printing |
| `Arrays.binarySearch(int[], key)` | index if found, else `-(insertion point) - 1` | the local prefix lookup |
| `Arrays.sort(int[])` | sorts primitives in place (dual-pivot quicksort) | building a list version |
| `Arrays.equals(int[], int[])` | element-by-element equality | checking a client's list against the server's |
| `x ^ 0x80000000` | flips the sign bit, so signed `int` order equals unsigned order | storing 4-byte prefixes |
| `String.toLowerCase(Locale.ROOT)` | lower-cases without the user's locale (Turkish `I` stays `i`) | canonical hosts |
| `LinkedHashSet` | a set in insertion order | expressions without repeats, in a fixed order |
| `Random(seed)` | the same seed gives the same sequence | the deterministic simulation |

## 15. Common mistakes
- Hashing URLs as typed: upper case, ports, `/./`, `..`, `//` and fragments make the same page miss.
- Checking only the exact host and path: host and directory entries never match.
- Blocking on a prefix match without the full-hash check.
- Sending the full hash or the URL "to be sure": a privacy leak, reversible with a table of popular URLs.
- Applying additions before removals, or interpreting removal indices against the new list.
- No checksum, or a checksum of the diff instead of the resulting list.
- Comparing 4-byte prefixes as signed `int`s while the server sorts unsigned (binary search silently fails for prefixes ≥ 0x80000000).
- Ignoring the minimum wait, or retrying without back-off and jitter.
- Caching a full-hash answer forever, or using a cached negative answer after the list moved to a newer version that may contain the prefix.
- Listing a whole shared host (`sites.example/`) for one bad user directory.

## 16. Every-corner checklist
- [ ] Canonicalisation: fragment, scheme, port, case, dots in the host, `//`, `.` and `..`, percent-encoding, numeric IPs, IDN.
- [ ] Expressions: up to 5 hosts × 6 paths; never the bare TLD; query with and without.
- [ ] Prefix bytes: the first 4 bytes of SHA-256, compared unsigned, on both sides.
- [ ] Never block on a prefix; full-hash check with decoys; cache with server-given durations, tied to the list version.
- [ ] Diffs: removal indices into the old list, applied first; additions merged; checksum of the whole list.
- [ ] Resets on checksum mismatch, unknown or too-old state; count them; keep older diffs if they dominate bandwidth.
- [ ] Minimum wait obeyed; exponential back-off with jitter on errors.
- [ ] Rice coding for additions and removals; a cap on entries per response.
- [ ] Freshness monitoring: time from confirmation to the newest version, and to clients.
- [ ] False-positive handling: fast removal, allow-list of popular sites, appeals.
- [ ] Privacy: no ids, no full hashes, IP hidden for real-time checks.

## 17. Interview questions with answers
1. **How can a browser check URLs without telling Google what you visit?** It keeps a list of 4-byte prefixes of SHA-256 hashes of bad expressions and checks locally; only on a prefix match it sends that 4-byte prefix (plus decoys) and compares the returned full hashes locally.
2. **Why canonicalise?** One page has many spellings (case, ports, dots, slashes, fragments); without a canonical form the hashes differ. The simulation missed 5,325 bad visits without it.
3. **Why check several expressions per URL?** Entries can be whole hosts or directories. Checking only the exact URL missed 2,240 (hosts) and 7,156 (paths) visits.
4. **Why 4 bytes?** Small enough for the list (12 MB raw, 4.6 MB Rice-coded for 3 M entries), long enough that chance matches stay rare (0.07% per expression); the full-hash step removes those.
5. **What happens on a prefix match?** Check the cache; otherwise ask the full-hash API; warn only if a returned full hash equals the expression's.
6. **How do you send updates to a billion clients?** Versions; precomputed, Rice-coded diffs from recent versions served from edges; a checksum; resets when needed; a server-set minimum wait.
7. **Why removals as indices, and why before additions?** Indices are smaller than prefixes; they refer to the old list, so they must be applied before merging the additions (the wrong order caused 29,263 checksum failures).
8. **How do you know the client's list is right?** The SHA-256 of the whole sorted list must equal the server's checksum for that version; any mismatch means a reset.
9. **What dominates the bandwidth?** Full resets for devices that were away (416 TB vs 269 TB a day in the estimate; twice the diffs' bytes in the simulation).
10. **How would you catch brand-new phishing pages?** Publish versions more often, lower the minimum wait during outbreaks, and add a real-time prefix check (through a privacy relay) for URLs not on a local allow-list of common sites.

## 18. Scenario-based questions
1. **"Users report a red page on our bank's site, which is clean."** A list entry (maybe a too-broad host expression) or a cached positive answer. Remove the entry in the next version, keep cache durations short, add the bank to the pre-publish allow-list check.
2. **"After a client release, a third of phishing visits aren't blocked."** The new client probably compares prefixes as signed numbers or skipped some canonicalisation step. Compare its expressions and prefixes with a reference implementation on the test URLs (like the Python check here).
3. **"Our update servers fell over at 9:00 when everyone opened their laptops."** Serve diffs from the CDN as static files keyed by (from, to), raise the minimum wait, add jitter to the first request after start-up.
4. **"Checksum mismatches jumped from 0.5% to 30% overnight."** A diff-builder or client bug (order of operations, wrong base version), not network corruption; stop publishing, compare a client's list with the server's.
5. **"Bandwidth bills doubled; most bytes are full updates."** Clients return after more than K versions; keep diffs for more versions (or a weekly base + daily deltas), check the reset reasons.
6. **"An email product wants to check every link in every message."** Same design on the mail server: canonicalise, local prefix list, full-hash check; for links in mail, also re-check at click time because pages turn bad after delivery.

## 19. Practice tasks and quick revision
**Practice:** [day-108-practice-problems.md](day-108-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: canonicalising a URL, building the expressions, 4-byte prefixes and unsigned binary search, applying a diff with a checksum, Rice coding of sorted prefixes, and the full-hash cache rules.

**Tasks:**
1. Add a second list (malware) with its own versions, and request both in one update.
2. Add decoy prefixes to full-hash requests and measure how many distinct expressions the server's view is consistent with.
3. Replace the 8-version cut-off with "weekly base + diffs" and compare reset bytes for the travelling clients.
4. Add percent-decoding to canonicalisation (`%41` → `A`, repeated until stable) and planted URLs that need it.
5. Send prefixes of different lengths (4 bytes for most entries, longer for entries that collide with popular safe sites).

**Quick revision:**
- Canonicalise, then up to 5 hosts × 6 paths = up to 30 expressions.
- Prefix = first 4 bytes of SHA-256, sorted unsigned; a match means "maybe".
- Full-hash check with only the prefix sent; never block on the prefix.
- Diff = removal indices (old list, first) + additions; SHA-256 of the whole list; mismatch → reset.
- Minimum wait from the server; back off with jitter.
- Resets dominate bandwidth; Rice coding gets 32 bits down to about 12.
