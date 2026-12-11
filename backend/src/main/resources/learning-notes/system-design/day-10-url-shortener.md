# System Design Day 10: Design a URL shortener (requirements, estimates, API, data model, short-code generation with base62, counters and hashing, collision maths, hiding sequential ids, the redirect path with caching, 301 vs 302, storage and sharding, custom aliases and expiry, click analytics, abuse and security, failure modes)

**Goal:**
- Walk through a complete design the way an interview expects: requirements, estimates, API, data model, high-level design, deep dives, trade-offs.
- Understand every choice inside the short-code generator (base62, counters handed out in ranges, hashing and its collision maths, making ids unguessable), with each one built in Java.
- Get the read path right: caching hot links, choosing 301 or 302, and counting clicks without slowing redirects.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, base62 values, collision counts and cache hit ratios were recomputed in Python.
- Facts were read from **RFC 9110** on 5 Dec 2026 (IST): 301 means the resource "has been assigned a new permanent URI" and "a 301 response is heuristically cacheable" (browsers may cache it without being told to); 302 means it "resides temporarily under a different URI" and the client "ought to continue to use the target URI for future requests"; 307 and 308 are the temporary and permanent versions that forbid changing POST to GET. The **Redis HyperLogLog documentation** gives "up to 12 KB of memory" and "a standard error rate of 0.81%". The design itself follows the method from Day 1 and the building blocks from Days 2–9; nothing here describes how any particular company actually built its shortener.

---

## 1. The problem
> **In one line:** turn a long URL into a short code (`sho.rt/aZ3kQ9x`) that redirects to it, for billions of links and many thousands of redirects per second, with clicks counted.
>
> **Picture:** a cloakroom: you hand in a long coat and get a small numbered ticket; anyone with the ticket gets the same coat back instantly.

Why it's a classic: it's small enough to finish in 45 minutes, yet it touches id generation, encoding, key-value storage, caching, read-heavy scaling, HTTP semantics, analytics pipelines and abuse prevention.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the labels on the cloakroom's shelves.

| Term | Meaning in plain words |
|---|---|
| Long URL | The original address the user wants to share. |
| Short code | The few characters after the domain (`aZ3kQ9x`), the key of everything. |
| Base62 | Writing a number with 62 symbols (0–9, a–z, A–Z) so it's short and URL-safe. |
| Redirect | An HTTP response (301/302/307/308) with a `Location` header telling the browser where to go. |
| Custom alias | A code chosen by the user (`sho.rt/diwali-sale`). |
| Expiry | A time after which the link stops working. |
| Click event | A record of one redirect (time, code, country, device, referrer) for analytics. |
| Hot link | A link getting a large share of traffic (a viral post). |

## 3. Step 1: requirements
> **In one line:** agree on what to build (shorten, redirect, custom aliases, expiry, analytics) and how well (fast redirects, very high availability, unguessable codes), and say what's out of scope.
>
> **Picture:** agreeing the menu and opening hours before designing the kitchen.

**Functional:**
1. Create a short link for a long URL; optionally with a custom alias and an expiry date.
2. Redirect a short code to its long URL.
3. Show click counts over time per link (by day, country, device, referrer).
4. Users can list and delete their links.

**Non-functional:**
- **Read-heavy:** about 100 redirects per link created.
- **Redirects fast:** p99 under 50 ms at the server (the user is waiting to see a page).
- **Highly available for redirects:** 99.99%; a broken link on a printed poster can't be fixed. Creating links can tolerate slightly less.
- **Durable:** a created link must never be lost or point somewhere else.
- **Codes should be short and not guessable** in sequence (privacy of unlisted links).

**Out of scope (say so):** link previews, QR codes, A/B routing, billing.

## 4. Step 2: estimates
> **In one line:** 100 million new links a month and 100 reads per write means about 40 writes and 3,900 redirects per second on average, 3 TB of links over five years, and a cache of a few tens of GB; small numbers, except for availability and hot links.
>
> **Picture:** a back-of-the-envelope check that the kitchen needs one oven, not fifty.

Assumptions: 100 million new links per month, read:write = 100:1, peak = 3 × average, 500 bytes per link record (long URLs average a few hundred bytes plus metadata), keep links 5 years, cache the hottest 20% of a day's redirect traffic, click events of 100 bytes.

```java
public class Estimate {                                                         // URL shortener back-of-the-envelope numbers
    public static void main(String[] args) {                                    // assumptions in the text above
        double month = 30 * 24 * 3600.0;                                        // seconds in 30 days: 2,592,000
        double writes = 100e6 / month, reads = writes * 100;                    // per second, average
        System.out.printf("writes %.1f/s avg, %.0f/s peak; redirects %,.0f/s avg, %,.0f/s peak%n", writes, writes * 3, reads, reads * 3); // traffic
        double links = 100e6 * 12 * 5;                                          // links after 5 years
        System.out.printf("links after 5 years: %,.0f; storage %.1f TB (x3 replicas: %.1f TB)%n", links, links * 500 / 1e12, links * 500 * 3 / 1e12); // storage
        double perDay = 100e6 * 100 / 30;                                       // redirects per day
        System.out.printf("redirects per day %,.0f; cache for 20%% of them at 500 B: %.1f GB%n", perDay, perDay * 0.2 * 500 / 1e9); // cache
        System.out.printf("click events: %.1f TB per month at 100 B each%n", 100e6 * 100 * 100 / 1e12); // analytics volume
        for (int len = 6; len <= 8; len++)                                      // how long must codes be?
            System.out.printf("%d base62 characters: %,.0f codes (%,.0f years at 100M/month)%n", len, Math.pow(62, len), Math.pow(62, len) / 100e6 / 12); // code space
    }                                                                           // end main
}                                                                               // end class
```

```text
writes 38.6/s avg, 116/s peak; redirects 3,858/s avg, 11,574/s peak
links after 5 years: 6,000,000,000; storage 3.0 TB (x3 replicas: 9.0 TB)
redirects per day 333,333,333; cache for 20% of them at 500 B: 33.3 GB
click events: 1.0 TB per month at 100 B each
6 base62 characters: 56,800,235,584 codes (47 years at 100M/month)
7 base62 characters: 3,521,614,606,208 codes (2,935 years at 100M/month)
8 base62 characters: 218,340,105,584,896 codes (181,950 years at 100M/month)
```

What the numbers decide:
- **Traffic is modest**: a few servers handle it; the hard parts are availability, latency and hot links, not raw volume.
- **3 TB of data** fits in a sharded key-value store or even a handful of database shards; replicate for durability.
- **A ~33 GB cache** fits in a small Redis cluster, and most redirects will be cache hits.
- **7 characters** gives 3.5 trillion codes, enough for nearly 3,000 years at this rate; 6 characters would run out in 47 years and leave little room for the sparse, unguessable codes of section 9.

## 5. Step 3: the API
> **In one line:** one POST to create, one GET that redirects, plus endpoints to read stats and manage links, all authenticated except the redirect.
>
> **Picture:** a ticket desk with a "hand in" window, a "collect" window, and an office for the owner's paperwork.

```text
POST   /v1/links            {"long_url": "...", "alias": "diwali-sale"?, "expires_at": "2027-01-31T00:00:00Z"?}
       -> 201 {"code": "aZ3kQ9x", "short_url": "https://sho.rt/aZ3kQ9x", ...}
       (Idempotency-Key header supported; 409 if the alias is taken; 422 for invalid or blocked URLs)
GET    /{code}              -> 302 Location: <long_url>   (404 if unknown, 410 Gone if expired or deleted)
GET    /v1/links/{code}/stats?from=2026-12-01&to=2026-12-05&group_by=day,country
GET    /v1/links?cursor=... -> the caller's links, newest first (cursor pagination, Day 8)
DELETE /v1/links/{code}
```

Notes: the redirect lives on the bare domain (`sho.rt/{code}`), outside `/v1`, because short URLs printed on posters can never change. Create, stats and delete need an API key or user login; the redirect is public and rate-limited per IP (Day 7).

## 6. Step 4: the data model
> **In one line:** one main table keyed by the short code (a perfect fit for a key-value store), a per-user index for listing, and click data kept separately in an analytics store.
>
> **Picture:** the cloakroom ledger (ticket → coat) plus a separate book per customer listing their tickets.

| Table | Key | Columns | Access pattern |
|---|---|---|---|
| `links` | `code` | long_url, owner_id, created_at, expires_at, status (active, deleted, blocked) | Get by code (every redirect); put if absent (create) |
| `links_by_owner` | (owner_id, created_at, code) | – | List a user's links, newest first |
| `click_counts` | (code, hour) | count, by country, by device | Stats queries |
| `click_events` (raw) | – | time, code, country, device, referrer | Append-only, in object storage / an analytics database |

Why a key-value store (DynamoDB, Cassandra, or sharded MySQL/PostgreSQL keyed by code): every hot query is "get by code", there are no joins, and it shards trivially by code. A relational database is perfectly fine at this size too; the key point is that the redirect path is a single-key lookup.

## 7. Step 5: the high-level design
> **In one line:** a write path (API servers → id generator → links store) and a read path (edge → redirect servers → cache → store), with click events going to a queue and an analytics pipeline off the critical path.
>
> **Picture:** a cloakroom with a quiet "hand in" counter, a very busy "collect" counter backed by a shelf of the most popular coats, and a clerk who writes down every collection later.

```text
                  create                                   redirect
 client ──► LB ──► API service ──► ID generator        client ──► CDN / edge ──► LB ──► Redirect service
                       │          (ranges, sec. 8)                                         │   │
                       ▼                                                        cache hit ◄─┘   │ miss
                 links store (sharded by code, 3 replicas) ◄────────────────────────────────────┘
                                                                                    │
                                              click event (async) ──► queue (Kafka) ──► stream aggregator ──► click_counts
                                                                                    └──► raw events in object storage
```

- **Redirect service:** stateless; looks up the code in Redis (cache-aside, Day 3), falls back to the store, returns the redirect, and emits a click event to a local buffer that ships to Kafka. It never waits on analytics.
- **API service:** validates and checks URLs (section 13), gets a code, writes the link with "put if absent", writes the owner index.
- **ID generator:** hands out unique numbers (section 8).
- **Links store:** sharded by code, replicated 3 ways; reads at the redirect path can use replicas because links almost never change.
- **Analytics:** a stream job aggregates clicks per code per hour; raw events land in object storage for deeper queries.

## 8. Deep dive: short codes from a counter (base62 and ranges)
> **In one line:** give every new link a unique number and write it in base62; to avoid one counter becoming a bottleneck, each server grabs a block of 1,000 numbers at a time from a central counter and hands them out locally.
>
> **Picture:** a ticket roll at a deli: each counter clerk takes a whole roll of 1,000 tickets from the manager, so they don't have to ask for every single ticket.

**Base62** writes a number with digits 0–9, a–z, A–Z, like ordinary decimal but with 62 symbols. Seven characters cover 62^7 ≈ 3.5 trillion numbers.

```java
public class Base62 {                                                           // number <-> short code
    static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"; // 62 symbols, index = value

    static String encode(long n) {                                              // number -> code
        if (n == 0) return "0";                                                 // special case
        StringBuilder sb = new StringBuilder();                                 // digits, least significant first
        while (n > 0) { sb.append(ALPHABET.charAt((int) (n % 62))); n /= 62; }  // repeated division by 62
        return sb.reverse().toString();                                         // most significant first
    }                                                                           // end encode

    static long decode(String code) {                                           // code -> number
        long n = 0;                                                             // accumulate
        for (char c : code.toCharArray()) n = n * 62 + ALPHABET.indexOf(c);     // shift left one base62 digit, add this one
        return n;                                                               // the number
    }                                                                           // end decode

    public static void main(String[] args) {                                    // a few values
        for (long n : new long[]{0, 61, 62, 11_157, 3_521_614_606_207L}) {       // small, edge and largest 7-character values
            String c = encode(n);                                               // to base62
            System.out.println(n + " -> " + c + " -> " + decode(c));            // and back
        }                                                                       // end values
    }                                                                           // end main
}                                                                               // end class
```

```text
0 -> 0 -> 0
61 -> Z -> 61
62 -> 10 -> 62
11157 -> 2TX -> 11157
3521614606207 -> ZZZZZZZ -> 3521614606207
```

**Dry run of encode(11,157):**

| Step | n | n % 62 | Symbol | n / 62 |
|---|---|---|---|---|
| 1 | 11,157 | 59 | `X` (36 + 23) | 179 |
| 2 | 179 | 55 | `T` (36 + 19) | 2 |
| 3 | 2 | 2 | `2` | 0 |
| Reverse | | | `2TX` | |

Decoding goes the other way: 2 × 62² + 55 × 62 + 59 = 7,688 + 3,410 + 59 = 11,157.

**Where do the numbers come from?** A single database sequence would work at 40 writes per second, but it's a single point of failure and a round trip per link. Instead, a small **range allocator** (a row in a strongly consistent store, or ZooKeeper/etcd) hands out blocks: each API server atomically takes the next 1,000 numbers and serves them from memory.

```java
import java.util.*;                                                             // maps and lists

public class RangeAllocator {                                                   // central counter handing out blocks of ids
    static class Base62 {                                                       // the encoder from the previous program, nested so this file runs alone
        static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"; // 62 symbols
        static String encode(long n) { StringBuilder sb = new StringBuilder(); do { sb.append(ALPHABET.charAt((int) (n % 62))); n /= 62; } while (n > 0); return sb.reverse().toString(); } // repeated division
        static long decode(String c) { long n = 0; for (char ch : c.toCharArray()) n = n * 62 + ALPHABET.indexOf(ch); return n; } // repeated multiplication
    }                                                                           // end Base62

    static long nextBlockStart = 1_000_000;                                     // the shared counter (one row, updated atomically)
    static final int BLOCK = 1_000;                                             // ids per block

    static synchronized long[] takeBlock() {                                    // atomic "read and add BLOCK"
        long start = nextBlockStart; nextBlockStart += BLOCK;                   // reserve [start, start + BLOCK)
        return new long[]{start, start + BLOCK};                                // the block
    }                                                                           // end takeBlock

    static class Server {                                                       // an API server with a local block
        final String name; long next, end;                                      // its current position and the end of its block
        Server(String name) { this.name = name; long[] b = takeBlock(); next = b[0]; end = b[1]; } // grab a block at start-up
        long newId() {                                                          // an id for a new link, no network call
            if (next == end) { long[] b = takeBlock(); next = b[0]; end = b[1]; System.out.println("  " + name + " takes block " + b[0] + ".." + (b[1] - 1)); } // refill
            return next++;                                                      // hand out the next number
        }                                                                       // end newId
    }                                                                           // end Server

    public static void main(String[] args) {                                    // three servers creating links
        Server a = new Server("A"), b = new Server("B");                        // A gets 1,000,000.., B gets 1,001,000..
        Set<Long> seen = new HashSet<>(); int dup = 0;                          // check for duplicates
        for (int i = 0; i < 1_500; i++) { if (!seen.add(a.newId())) dup++; if (!seen.add(b.newId())) dup++; } // each makes 1,500 links
        System.out.println("A crashes with " + (a.end - a.next) + " unused ids in its block (lost: gaps are fine)"); // a crash wastes the rest of the block
        Server c = new Server("C");                                             // a replacement server
        if (!seen.add(c.newId())) dup++;                                        // its first id
        System.out.println("ids issued " + seen.size() + ", duplicates " + dup + ", C's first id " + (c.next - 1) + " = code " + Base62.encode(c.next - 1)); // unique, never reused
    }                                                                           // end main
}                                                                               // end class
```

```text
  A takes block 1002000..1002999
  B takes block 1003000..1003999
A crashes with 500 unused ids in its block (lost: gaps are fine)
ids issued 3001, duplicates 0, C's first id 1004000 = code 4dby
```

**Dry run:**

| Event | Shared counter before | Block handed out | Shared counter after |
|---|---|---|---|
| A starts | 1,000,000 | A: 1,000,000–1,000,999 | 1,001,000 |
| B starts | 1,001,000 | B: 1,001,000–1,001,999 | 1,002,000 |
| A uses up its block | 1,002,000 | A: 1,002,000–1,002,999 | 1,003,000 |
| B uses up its block | 1,003,000 | B: 1,003,000–1,003,999 | 1,004,000 |
| A crashes after 500 of its second block | – | 500 ids never used | – |
| C starts | 1,004,000 | C: 1,004,000–1,004,999 | 1,005,000 |

The central counter is touched once per 1,000 links (0.04 times per second here), so it can be a simple, strongly consistent row with replicas. A crash only leaves a gap.

## 9. Deep dive: hashing instead, and hiding sequential ids
> **In one line:** hashing the long URL avoids a counter but truncated hashes collide (the birthday problem says often), so you must check and retry; with a counter, scramble the number with a reversible permutation so codes aren't sequential and guessable.
>
> **Picture:** giving coats tickets by the first letters of the owner's name (clashes are certain at scale) vs numbered tickets shuffled so nobody can guess the next one.

**Hashing:** code = first 7 base62 characters of SHA-256(long URL). The same URL always gets the same code (free de-duplication), but different URLs collide. With n links in a space of N codes, expected colliding pairs ≈ n² / 2N. The program measures it on a deliberately small space (4 characters, 14.8 million codes) with 20,000 URLs, then computes the real-size numbers.

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.security.MessageDigest;                                             // SHA-256
import java.util.*;                                                             // sets

public class HashCollisions {                                                   // truncated hashes collide sooner than you think
    static long hashToNumber(String url, long space) throws Exception {         // SHA-256, first 8 bytes as a number, reduced to the code space
        byte[] h = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8)); // 32-byte hash
        long x = 0; for (int i = 0; i < 8; i++) x = (x << 8) | (h[i] & 0xFF);   // first 8 bytes
        return Long.remainderUnsigned(x, space);                                // as an index into the code space
    }                                                                           // end hashToNumber

    public static void main(String[] args) throws Exception {                   // measure, then calculate
        long space4 = 62L * 62 * 62 * 62; int n = 20_000;                       // 4 base62 characters; 20,000 URLs
        Set<Long> used = new HashSet<>(); int collisions = 0;                   // codes taken so far
        for (int i = 0; i < n; i++) if (!used.add(hashToNumber("https://example.com/item/" + i, space4))) collisions++; // a taken code = collision
        System.out.printf("4 chars (%,d codes), %,d URLs: %d collisions measured, %.1f expected (n^2/2N)%n", space4, n, collisions, (double) n * n / (2.0 * space4)); // measured vs formula
        double space7 = Math.pow(62, 7);                                        // the real code space
        for (double links : new double[]{1e6, 1e9, 6e9})                        // growing link counts
            System.out.printf("7 chars, %,.0f links: about %,.1f collisions expected%n", links, links * links / (2 * space7)); // n^2 / 2N
    }                                                                           // end main
}                                                                               // end class
```

```text
4 chars (14,776,336 codes), 20,000 URLs: 17 collisions measured, 13.5 expected (n^2/2N)
7 chars, 1,000,000 links: about 0.1 collisions expected
7 chars, 1,000,000,000 links: about 141,980.3 collisions expected
7 chars, 6,000,000,000 links: about 5,111,291.8 collisions expected
```

17 measured against 13.5 predicted: the formula gives the average, and a real run scatters around it. At billions of links, collisions are certain, so a hash scheme must **insert-if-absent and, on a clash, re-hash with a salt** (`url + "#1"`) and try again; each retry is another round trip. It also leaks that two people shortened the same URL, and two users with the same URL share a code, so they can't have separate analytics or expiry (append the user id to the hash input if that matters).

**Hiding sequential ids:** counter codes come out in order (`4dby`, `4dbz`, `4dbA`, …), so anyone can walk through recent links, some of which were meant to be shared privately. Scramble the number with a **bijection** on the code space before encoding: multiplying by a constant A that shares no factor with 62^7 (so not divisible by 2 or 31) and taking the remainder is reversible, so codes stay unique.

```java
import java.math.BigInteger;                                                    // exact big multiplication

public class IdObfuscation {                                                    // sequential ids -> scattered codes, reversibly
    static class Base62 {                                                       // the encoder from the previous program, nested so this file runs alone
        static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"; // 62 symbols
        static String encode(long n) { StringBuilder sb = new StringBuilder(); do { sb.append(ALPHABET.charAt((int) (n % 62))); n /= 62; } while (n > 0); return sb.reverse().toString(); } // repeated division
        static long decode(String c) { long n = 0; for (char ch : c.toCharArray()) n = n * 62 + ALPHABET.indexOf(ch); return n; } // repeated multiplication
    }                                                                           // end Base62

    static final BigInteger M = BigInteger.valueOf(62).pow(7);                  // the 7-character code space
    static final BigInteger A = BigInteger.valueOf(1_580_030_173_457L);         // odd, not divisible by 31: coprime with 62^7
    static final BigInteger A_INV = A.modInverse(M);                            // the multiplier that undoes A

    static String code(long id) {                                               // id -> scrambled 7-character code
        long x = BigInteger.valueOf(id).multiply(A).mod(M).longValue();         // permute within the code space
        String c = Base62.encode(x);                                            // to base62
        return "0".repeat(7 - c.length()) + c;                                  // pad to 7 characters
    }                                                                           // end code

    static long id(String code) {                                               // code -> original id
        return BigInteger.valueOf(Base62.decode(code)).multiply(A_INV).mod(M).longValue(); // undo the permutation
    }                                                                           // end id

    public static void main(String[] args) {                                    // consecutive ids
        for (long i = 1_004_000; i < 1_004_005; i++) {                          // five links in a row
            String c = code(i);                                                 // scrambled
            System.out.println(i + " -> plain " + Base62.encode(i) + "   scrambled " + c + " -> back to " + id(c)); // compare
        }                                                                       // end ids
    }                                                                           // end main
}                                                                               // end class
```

```text
1004000 -> plain 4dby   scrambled 4wyhwOI -> back to 1004000
1004001 -> plain 4dbz   scrambled wle37d7 -> back to 1004001
1004002 -> plain 4dbA   scrambled Y9TOHBw -> back to 1004002
1004003 -> plain 4dbB   scrambled pYzAhZV -> back to 1004003
1004004 -> plain 4dbC   scrambled RNflSok -> back to 1004004
```

This is obfuscation, not security: someone who collects many codes could work out A. For real secrecy, use a keyed block cipher over the code space (format-preserving encryption) or plain random codes with an insert-if-absent check. For an unlisted-document link that must not be found, use long random codes (10+ characters) rather than 7.

| Scheme | Unique without checks? | Guessable? | Same URL, same code? | Cost |
|---|---|---|---|---|
| Counter + base62 | yes | yes (sequential) | no | a range allocator |
| Counter + permutation | yes | hard for casual users | no | one multiplication |
| Hash of URL | no: check and retry | no | yes | retries grow with size |
| Random code | no: check and retry | no | no | rare retries at low fill |

## 10. Deep dive: the redirect path and caching
> **In one line:** link popularity is extremely skewed, so a small cache of the hottest codes absorbs most redirects; cache-aside with a TTL, plus caching "not found" briefly, keeps the store quiet.
>
> **Picture:** the cloakroom keeps the coats of tonight's regulars on a rail by the counter; only rare ones need a trip to the back.

The redirect path: edge/CDN (optional) → redirect server → in-process cache (a few thousand hottest codes) → Redis → links store. The program sends 200,000 redirects over 10,000 links whose popularity follows a Zipf-like curve (link *i* is requested in proportion to 1/(i+1)), and measures LRU hit ratios for different cache sizes.

```java
import java.util.*;                                                             // LinkedHashMap, arrays

public class RedirectCache {                                                    // how much of the traffic a small LRU cache absorbs
    static long seed = 42;                                                      // deterministic random numbers
    static long next() { seed = seed * 6364136223846793005L + 1442695040888963407L; return seed >>> 33; } // 64-bit LCG, top 31 bits

    public static void main(String[] args) {                                    // 10,000 links, 200,000 redirects
        int links = 10_000; long[] cum = new long[links]; long total = 0;       // cumulative popularity weights
        for (int i = 0; i < links; i++) { total += 1_000_000 / (i + 1); cum[i] = total; } // link i has weight 1,000,000 / (i + 1)
        int[] reqs = new int[200_000];                                          // the request stream
        for (int r = 0; r < reqs.length; r++) {                                 // draw each request
            long x = next() % total; int i = Arrays.binarySearch(cum, x + 1);   // pick a weight position
            reqs[r] = i >= 0 ? i : -i - 1;                                      // the link whose range contains it
        }                                                                       // end draws
        for (int size : new int[]{100, 500, 1_000, 2_000}) {                    // cache sizes
            LinkedHashMap<Integer, Boolean> lru = new LinkedHashMap<>(16, 0.75f, true) { // access order = LRU
                protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) { return size() > size; } // evict beyond capacity
            };                                                                  // end cache
            int hits = 0;                                                       // count hits
            for (int code : reqs) { if (lru.get(code) != null) hits++; else lru.put(code, true); } // cache-aside: miss loads it
            System.out.printf("cache of %,5d links (%4.1f%% of all): hit ratio %.1f%%%n", size, 100.0 * size / links, 100.0 * hits / reqs.length); // result
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
cache of   100 links ( 1.0% of all): hit ratio 39.3%
cache of   500 links ( 5.0% of all): hit ratio 58.8%
cache of 1,000 links (10.0% of all): hit ratio 67.6%
cache of 2,000 links (20.0% of all): hit ratio 76.7%
```

Caching 5% of the links served 59% of redirects, and 20% served 77%, from a cache that would be a few kilobytes here. In production the long tail is much longer (billions of links), but traffic is also more skewed (a viral link can get millions of clicks an hour), so tens of GB of Redis plus a small in-process cache does the job. Details:
- **TTL** of hours to a day, and **delete the cache entry on update or deletion** (and accept a short delay, or publish invalidations).
- **Negative caching:** cache "this code doesn't exist" for a minute, so scanners trying random codes don't all hit the store.
- **Hot keys:** one viral code gets the same Redis node hammered; the in-process cache on every redirect server absorbs it (Day 3, Day 4's hot shard).
- **Expiry check on read:** if `expires_at` has passed, return 410 even if the entry is cached.

## 11. Deep dive: 301 or 302?
> **In one line:** a 301 (permanent) may be cached by browsers, so repeat clicks never reach you (faster, cheaper, but invisible to analytics and impossible to change); a 302 (temporary) brings every click back to you, so it's the usual choice when you count clicks or allow edits.
>
> **Picture:** giving someone the house's new address once (they never ask again) vs asking them to call reception every time (you always know they came).

```java
import java.util.*;                                                             // maps

public class BrowserCache {                                                     // what 301 vs 302 does to analytics and edits
    static int serverHits; static String target = "https://shop.example/sale-v1"; // requests the shortener saw; where the link points

    static String click(Map<String, String> browserCache, String code, int status) { // one click in one browser
        if (status == 301 && browserCache.containsKey(code)) return browserCache.get(code); // a cached permanent redirect: no request is sent
        serverHits++;                                                           // the shortener sees this click
        if (status == 301) browserCache.put(code, target);                      // 301 is heuristically cacheable: the browser keeps it
        return target;                                                          // where the user lands
    }                                                                           // end click

    static void run(int status) {                                               // 3 users, 5 clicks each, then the owner edits the link
        serverHits = 0; target = "https://shop.example/sale-v1";                // reset
        List<Map<String, String>> browsers = List.of(new HashMap<>(), new HashMap<>(), new HashMap<>()); // three browsers
        for (Map<String, String> b : browsers) for (int i = 0; i < 5; i++) click(b, "aZ3kQ9x", status); // 15 clicks in total
        int before = serverHits;                                                // clicks counted
        target = "https://shop.example/sale-v2";                                // the owner changes the destination
        String landed = click(browsers.get(0), "aZ3kQ9x", status);              // user 1 clicks again
        System.out.println(status + ": clicks counted " + before + " of 15; after the edit user 1 lands on " + landed); // result
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare
        run(301);                                                               // permanent
        run(302);                                                               // temporary
    }                                                                           // end main
}                                                                               // end class
```

```text
301: clicks counted 3 of 15; after the edit user 1 lands on https://shop.example/sale-v1
302: clicks counted 15 of 15; after the edit user 1 lands on https://shop.example/sale-v2
```

**Dry run for 301, user 1:**

| Click | Cached in browser? | Request reaches the shortener? | Counted | Lands on |
|---|---|---|---|---|
| 1 | no | yes; browser stores the redirect | 1 | sale-v1 |
| 2–5 | yes | no | 1 | sale-v1 |
| After the edit | yes | no | 1 | **sale-v1 (stale)** |

With 302 every click is a request: all 15 counted, and the edit takes effect at once. Choices in practice: 302 (or 307) with `Cache-Control: private, max-age=0` for analytics and editable links; 301/308 with a long `max-age` for permanent vanity links where speed and cost matter more than counts. A middle path: 302 with a short `max-age` (say 5 minutes), accepting slightly undercounted repeat clicks.

## 12. Deep dive: storage, sharding, custom aliases and expiry
> **In one line:** shard the links table by a hash of the code across replicated nodes; claim custom aliases with a conditional "insert if absent"; expire links lazily on read and clean them up in the background.
>
> **Picture:** cloakroom shelves numbered by ticket, a "reserved" sign that only the first person can hang on a hook, and a cleaner who clears abandoned coats at night.

**Sharding:** partition by hash of the code (consistent hashing or many virtual partitions, Day 4) so load spreads evenly even though counter-based codes are sequential. 3 TB over, say, 12 primary shards is 250 GB each, with 2 replicas per shard. Redirects read from replicas (links almost never change; a just-created link might lag a few milliseconds, so the create response's own redirect test, or the first few seconds, can read the primary).

**Custom aliases:** the user picks `diwali-sale`. Claim it with a conditional write (`PutItem ... attribute_not_exists(code)` in DynamoDB, `INSERT ... ON CONFLICT DO NOTHING` in PostgreSQL); if it fails, return 409. Keep aliases and generated codes in the same table so they can never clash: generated codes are exactly 7 base62 characters, and aliases must be a different length or contain a `-`, or the generator skips codes that exist. Reserve words (`api`, `login`, `admin`, rude words, brand names).

**Expiry and deletion:** store `expires_at`; the redirect path checks it (410 Gone). A background job (or the store's TTL feature) deletes expired rows later. Deleted codes are **never reused**: a reused code would send old posters and emails to someone else's page.

**Idempotent creation:** clients retry after timeouts; with an `Idempotency-Key`, a retried create returns the same code instead of making two links (Day 8).

## 13. Deep dive: click analytics without slowing redirects
> **In one line:** the redirect server fires a click event into a local buffer and a queue and returns immediately; a stream job aggregates per code per hour in small batches, so millions of clicks become a few thousand counter updates.
>
> **Picture:** the cloakroom attendant drops a tally mark in a box with every coat; a clerk empties the box every ten seconds and updates the ledger once per ticket, not once per mark.

Event: `{code, ts, ip_hash, country, device, referrer_domain}` (hash or drop IPs for privacy). Pipeline: redirect server → local buffer → Kafka (partitioned by code) → stream aggregator (Flink, Kafka Streams, or a simple consumer) → `click_counts` rows per (code, hour) plus raw events to object storage. Exactly-once counts aren't needed: at-least-once with idempotent batch updates (Day 6) is plenty for analytics.

```java
import java.util.*;                                                             // maps and sets

public class ClickAggregator {                                                  // per-event writes vs 10-second batches
    public static void main(String[] args) {                                    // one hour of clicks
        int events = 100_000; Map<Integer, Long> totals = new TreeMap<>();      // clicks per code over the hour
        long batchedWrites = 0; Set<Integer> window = new HashSet<>(); long windowStart = 0; // codes touched in the current 10 s window
        for (int j = 0; j < events; j++) {                                      // events spread evenly over 3,600 s
            long t = j * 36L;                                                   // event time in ms
            int code = (j % 7 == 0) ? j % 1_000 : j % 20;                       // 20 hot codes get most clicks; 1,000 codes in total
            totals.merge(code, 1L, Long::sum);                                  // the aggregate
            if (t - windowStart >= 10_000) { batchedWrites += window.size(); window.clear(); windowStart = t - t % 10_000; } // flush: one write per code touched
            window.add(code);                                                   // remember the code for this window
        }                                                                       // end events
        batchedWrites += window.size();                                         // final flush
        long top = totals.values().stream().sorted(Comparator.reverseOrder()).limit(20).mapToLong(Long::longValue).sum(); // clicks on the 20 busiest codes
        System.out.printf("events %,d; per-event counter writes %,d; batched writes %,d (%.1f%% of events)%n", events, events, batchedWrites, 100.0 * batchedWrites / events); // write reduction
        System.out.printf("codes clicked %d; the top 20 got %.1f%% of clicks%n", totals.size(), 100.0 * top / events); // skew
    }                                                                           // end main
}                                                                               // end class
```

```text
events 100,000; per-event counter writes 100,000; batched writes 21,200 (21.2% of events)
codes clicked 1000; the top 20 got 86.0% of clicks
```

Batching turns 100,000 writes into a fraction of that, and the saving grows with skew and traffic: a viral link's 50,000 clicks in ten seconds become one counter update. Unique visitors are counted approximately with HyperLogLog (Redis `PFADD`/`PFCOUNT`, about 12 KB per counter with roughly 0.81% standard error) rather than storing every visitor.

## 14. Deep dive: abuse and security
> **In one line:** shorteners are used to hide phishing and malware links, so check URLs at creation and on click, rate-limit creation, make codes unguessable where privacy matters, and be able to block a link everywhere within minutes.
>
> **Picture:** a cloakroom that refuses suspicious packages, limits how many tickets one person can take, and can recall a coat that turns out to be dangerous.

- **At creation:** validate the URL (scheme http/https only, length cap such as 2,048 characters, no `javascript:` or `data:`), check it against malware/phishing lists (for example Google Safe Browsing), block shortening other shorteners' links (redirect chains hide destinations), and rate-limit per account and IP (Day 7).
- **On click:** re-check periodically (a page can turn malicious later); a **block** sets status `blocked` and purges caches; show an interstitial warning for suspicious links.
- **Enumeration:** scrambled or random codes (section 9), rate limits on 404s per IP, negative caching.
- **Open redirect abuse:** your domain lends credibility to the destination; preview pages (`sho.rt/aZ3kQ9x+`) let users see where a link goes.
- **Privacy:** hash IPs, keep raw events for a limited time, let owners see only aggregates.

## 15. Failure modes, bottlenecks and going multi-region
> **In one line:** keep redirects working even when creation, analytics or a region fails: redirects only need a read of an immutable record, so serve them from replicas and caches in every region.
>
> **Picture:** every branch of a library keeps a copy of the catalogue, so lending works even if head office is closed.

| Failure | Effect | Mitigation |
|---|---|---|
| Range allocator down | New links can't get ids | Servers hold a block of 1,000 (more at start-up); the allocator is replicated (Raft/etcd) |
| Redis down | All reads go to the store | Store sized for cache-miss load; in-process cache; circuit breaker to the store (Day 9) |
| A store shard's primary fails | Writes to that shard pause | Automatic failover to a replica; redirects keep reading replicas |
| Kafka down | Click events can't be shipped | Local buffer on disk; drop analytics before ever failing a redirect |
| Whole region down | Users there lose service | Multi-region: links replicated asynchronously to every region; DNS/anycast sends users to a healthy region |
| Viral link | One hot key | In-process caches, CDN caching for 302s with short `max-age` |

**Multi-region:** links are written once and never changed, which makes replication easy: write in the user's home region, replicate asynchronously to all regions; a link may take a second to work everywhere (a brand-new link read in another region can fall back to the home region on a miss). Ids must stay unique across regions: give each region its own ranges from the allocator (or a region prefix bit).

## 16. Common mistakes
> **In one line:** the usual slips are a single counter or database on the hot path, ignoring collisions, sequential guessable codes, 301s when analytics matter, and analytics written synchronously.
>
> **Picture:** a cloakroom where one manager must approve every ticket, tickets are numbered so anyone can claim the next coat, and the clerk updates the ledger while the customer waits.

1. **Skipping estimates**, then over-engineering (it's ~4,000 redirects per second, not millions).
2. **A database auto-increment on every create**, or one global counter without ranges.
3. **Truncated hashes without a collision check** (141,980 expected collisions at a billion links).
4. **Sequential codes** for links that should be private.
5. **301 with analytics**: repeat clicks vanish, and edits never reach cached browsers.
6. **Writing click counts synchronously** in the redirect path.
7. **No negative caching**, so scanners hammer the store with random codes.
8. **Reusing deleted or expired codes.**
9. **Aliases and generated codes in different namespaces** that can clash.
10. **No URL safety checks**, making the domain a phishing tool.
11. **Treating creation and redirect availability the same**: redirects need far more nines.
12. **Forgetting multi-region id uniqueness.**

## 17. Every-corner checklist
> **In one line:** questions to answer before you call the shortener designed.
>
> **Picture:** a pilot's walk-around before take-off.

- [ ] Requirements: custom aliases, expiry, analytics, edit/delete, private links? Read:write ratio and SLOs for redirect vs create?
- [ ] Estimates: writes/s, redirects/s with peak, storage over the retention period, cache size, code length?
- [ ] API: create (idempotent, alias, expiry), redirect (status code, 404/410), stats, list (cursor), delete?
- [ ] Code generation: counter ranges, hash + retry, or random; scrambling; length; reserved words?
- [ ] Data model: links by code, owner index, click aggregates, raw events?
- [ ] Storage: sharded by code hash, replicated, conditional inserts for aliases, never reuse codes?
- [ ] Redirect path: in-process cache + Redis + replicas; TTL, invalidation, negative caching, hot keys?
- [ ] 301 vs 302 (or 307/308) and `Cache-Control` matched to analytics and edit needs?
- [ ] Analytics: async events, batching, at-least-once with idempotent updates, HyperLogLog for uniques, privacy?
- [ ] Abuse: URL validation, safe-browsing checks, creation rate limits, blocking and purging, previews?
- [ ] Failures: allocator, cache, store, queue, region; redirects must survive all of them?
- [ ] Multi-region: async replication of immutable links, per-region id ranges?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How long should codes be?**
62^7 ≈ 3.5 trillion; at 100 million links a month that's thousands of years, with room to scatter codes. Six characters (56.8 billion) would last 47 years at that rate.

**Q2. How do you generate unique codes at scale?**
A counter with range allocation (each server takes 1,000 ids at a time from a consistent store) plus base62, optionally scrambled with a reversible permutation. Alternatives: hash or random codes with insert-if-absent and retry.

**Q3. Why not just hash the URL?**
Truncated hashes collide (about n²/2N: 141,980 at a billion links), so you need check-and-retry; and identical URLs from different users share a code, which breaks per-user analytics and expiry.

**Q4. 301 or 302?**
302 (or 307) when you count clicks or allow edits; 301/308 when the redirect is permanent and you want browsers to cache it. RFC 9110 makes 301 heuristically cacheable.

**Q5. How do you make redirects fast?**
Cache-aside with an in-process cache and Redis in front of a sharded store, negative caching for unknown codes, read replicas, and analytics off the critical path.

**Q6. How do you count clicks?**
Emit an event per redirect asynchronously to a queue; a stream job aggregates per code per hour in batches; HyperLogLog for unique visitors; raw events to object storage.

**Q7. How do you support custom aliases?**
Conditional insert into the same table as generated codes (409 if taken), a reserved-word list, and a format that can't clash with generated codes.

**Q8. Which database?**
Any store that does fast single-key reads and conditional writes and shards by key: DynamoDB, Cassandra, or sharded PostgreSQL/MySQL. ~3 TB over five years is modest.

**Q9. How do you stop abuse?**
URL validation and safe-browsing checks at creation and periodically, creation rate limits, block and purge on reports, preview pages, scrambled codes and 404 rate limits against enumeration.

**Q10. What happens if the id allocator is down?**
Servers keep serving from their current blocks (and can pre-fetch a spare block); the allocator itself is a small replicated, consensus-backed service. Redirects are unaffected.

**Q11. How do you go multi-region?**
Links are immutable, so replicate them asynchronously to all regions; give each region its own id ranges; route users to the nearest healthy region; on a miss for a brand-new link, check the home region.

**Q12. How would you handle one link getting a million clicks a minute?**
In-process caches on every redirect server (or a CDN with short `max-age`), so the hot key never reaches Redis or the store; batched analytics so its counter is updated once per window.

## 19. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for link trouble.

1. **A researcher found they can enumerate recent private links.** Sequential codes; scramble with a permutation or switch to random codes, longer codes for private links, rate-limit 404s.
2. **Marketing says click counts dropped 60% after a change.** Someone switched to 301; browsers now cache redirects. Go back to 302 with `max-age=0`.
3. **A user changed a link's destination but some people still reach the old page.** Cached 301s in browsers (can't be recalled) or stale cache entries; use 302, invalidate caches on update.
4. **One celebrity tweet sends a million clicks a minute to one code.** Hot key; in-process caches, CDN caching with short TTL, batched analytics.
5. **Bots try millions of random codes per hour.** Negative caching, 404 rate limits per IP and network, CAPTCHA or blocks at the edge.
6. **Phishing emails use your domain.** Safe-browsing checks at creation and periodically, abuse reporting, quick blocking with cache purge, interstitial warnings.
7. **The analytics cluster is down for an hour.** Redirects must keep working; events buffer locally and in Kafka, and aggregates catch up afterwards.
8. **A new region must serve users with low latency.** Replicate links asynchronously, give the region its own id ranges, route by latency, fall back to the home region on misses for new links.
9. **Two users ask for the alias `sale` at the same moment.** Conditional insert: exactly one wins, the other gets 409.
10. **A bug reused deleted codes.** Old posters now point to new pages; never reuse codes; mark deleted rows as tombstones.
11. **The id counter row became a bottleneck during a bulk import.** Bigger blocks for bulk clients, or a separate range for the importer.
12. **Legal asks for click data to be deleted after 90 days.** Hash IPs, keep raw events with a 90-day lifecycle rule, keep only aggregates longer.
13. **Redis memory is full and hit ratio dropped.** Check TTLs and key sizes; LRU eviction; store only code → URL in the cache, not whole records.
14. **A customer wants links that expire after 10 clicks.** A per-link counter decremented atomically on redirect (in Redis with a script, or the store's conditional update); the redirect path now writes, so keep this feature to those links only.

## 20. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `Estimate`, change the read ratio to 1,000:1 and the record size to 1 KB. What changes in the design?
2. In `Base62`, encode 62^7 (one past the largest 7-character value). How long is the code?
3. In `RangeAllocator`, make the block size 10. How often is the shared counter touched for 3,000 links?
4. In `HashCollisions`, use 5 characters and 100,000 URLs. Compare measured and expected collisions.
5. In `IdObfuscation`, try A = 62. What goes wrong, and why?
6. In `RedirectCache`, make weights 1,000,000/(i+1)² (more skew). How do hit ratios change?
7. In `BrowserCache`, model a 302 with a 5-minute `max-age`. How many clicks are counted if each user clicks 5 times within a minute?
8. In `ClickAggregator`, flush every 60 seconds. How many writes now?
9. Practice set: `day-10-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole design in a few lines.
>
> **Picture:** the back of a postcard.

- Requirements: shorten, redirect, aliases, expiry, analytics; redirects need 99.99% and low latency; read-heavy (100:1).
- Estimates: ~39 writes/s, ~3,900 redirects/s (×3 peak), 3 TB over 5 years, ~33 GB cache, 7 base62 characters (3.5 trillion codes).
- API: POST /v1/links (idempotent), GET /{code} → 302, stats, list, delete.
- Codes: counter ranges (1,000 at a time) + base62 (11,157 → 2TX), scrambled with a reversible multiplication; hashes collide (n²/2N).
- Redirect path: in-process cache + Redis + replicas; negative caching; hot keys absorbed locally.
- 302 for analytics and edits; 301 is cached by browsers (3 of 15 clicks counted).
- Analytics: async events → Kafka → batched aggregates (21% of the writes here); HyperLogLog for uniques.
- Abuse: validation, safe-browsing checks, rate limits, blocking; never reuse codes.
- Failures: redirects survive allocator, cache, queue and region failures; links replicate easily because they're immutable.

---

**Next:** [Day 11: design a rate limiter service](day-11-rate-limiter-service.md): turning Day 7's algorithms into a distributed, multi-tenant service.
