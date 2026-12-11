# System Design Day 23: Design a web crawler (requirements, estimates, data model, high-level design, URL normalisation, the seen-URL set with a measured Bloom filter, the URL frontier with priority and per-host politeness, robots.txt matching, fetching and DNS, near-duplicate detection with SimHash, recrawl and freshness, crawler traps, scaling across machines, failures)

**Goal:**
- Design a crawler that downloads about **1 billion pages a day**, never hammers a website, respects robots.txt, skips URLs and pages it has already seen, and keeps popular pages fresh.
- Understand the three hard parts: the **frontier** (what to fetch next, without breaking politeness), **deduplication** (of URLs and of content), and **traps** (sites that generate infinite URLs).
- Size it with numbers and answer the follow-ups: one huge site, JavaScript pages, a worker crash, a site that asks you to slow down.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 with fixed inputs or fixed random seeds, and the real outputs are pasted under it: the estimates, URL normalisation with `java.net.URI`, a Bloom filter whose false-positive rate was measured on 1,000,000 unseen URLs and compared with the formula, a FIFO vs polite frontier on 2,000 URLs, a robots.txt matcher, and SimHash distances for pages with 0-20% of words changed.
- Rules quoted from memory, not re-read online today: robots.txt matching from RFC 9309 (2022) as I know it (most specific = longest matching rule wins; Allow wins a tie; `*` and `$` wildcards); the Mercator crawler's front and back queues (Heydon and Najork, 1999); SimHash for near-duplicates with a 3-bit threshold on 64-bit fingerprints (Manku, Jain and Das Sarma, 2007).

---

## 1. The problem
> **In one line:** start from some seed URLs, download pages, pull out their links, and keep going, politely, without fetching the same thing twice.
>
> **Picture:** a librarian copying every book in a huge city. She follows each book's "see also" list to find more books, never borrows two books from the same small shop in the same minute, and doesn't copy a book she already has.

Why it's hard:
- The web is huge and keeps changing, so you can never finish; you must **choose** what to fetch next.
- Each page has ~50 links, and most of them point to pages you've already seen: the "seen?" check runs hundreds of thousands of times a second.
- Websites are run by people with small servers: fetching too fast from one site is rude and gets you blocked.
- Many URLs are different spellings of the same page, and many pages are copies of each other.
- Some sites create **infinite URLs** (calendars, session ids), which can trap a naive crawler forever.

## 2. Key definitions
> **In one line:** the words this day uses, in plain language.
>
> **Picture:** the sticker sheet before a craft lesson.

| Term | Meaning in plain words |
|---|---|
| Seed URLs | The starting list (popular sites, sitemaps, submitted URLs). |
| Frontier | The to-do list of URLs waiting to be fetched, with priorities. |
| Politeness | Not sending a host more requests than it can comfortably take (e.g. one at a time, with a delay). |
| robots.txt | A file at `/robots.txt` where a site says which paths crawlers may fetch. |
| Crawl-delay | A non-standard robots.txt line asking for seconds between requests; some crawlers honour it. |
| URL normalisation | Rewriting a URL into one standard spelling so duplicates look identical. |
| Seen-URL set | Every URL ever added to the frontier, to avoid adding it again. |
| Bloom filter | A bit array that answers "definitely new" or "probably seen" using a few bits per URL. |
| Near-duplicate | A page almost identical to another (same article, different ad or date). |
| SimHash | A fingerprint where similar texts get fingerprints that differ in only a few bits. |
| Hamming distance | The number of bit positions where two fingerprints differ. |
| Crawler trap | A site structure that produces endless new URLs. |
| Recrawl | Fetching a known page again to see if it changed. |
| Sitemap | An XML file where a site lists its URLs and when they changed. |

## 3. Step 1: requirements
> **In one line:** agree on scale, politeness and freshness before drawing boxes.
>
> **Picture:** asking "how many books, how fast, and which shops say no?" before hiring helpers.

Functional:
- Crawl HTML pages starting from seeds; extract links and add new ones.
- Respect robots.txt and a per-host rate limit.
- Store the page content and metadata for a downstream indexer.
- Avoid duplicate URLs and near-duplicate content.
- Recrawl pages, more often for pages that change often or matter more.

Non-functional:
- ~1 billion pages/day; scalable by adding machines.
- Polite: never more than one request at a time per host by default, with a delay.
- Robust: bad HTML, slow servers, huge files, redirects, traps and crashes must not stop the crawl.
- Extensible: later add images, PDFs, JavaScript rendering.

Out of scope (say so): building the search index and ranking.

## 4. Step 2: estimates
> **In one line:** turn assumptions into fetches per second, bandwidth and storage.
>
> **Picture:** counting books per day before buying shelves.

```java
public class CrawlerEstimates {                                          // back-of-envelope; every input is an assumption printed with it
    public static void main(String[] args) {
        double pagesPerDay = 1e9, avgPageKB = 100, compress = 0.25, keepMonths = 12, avgLinks = 50;
        double perSec = pagesPerDay / 86_400, peak = perSec * 2;
        System.out.printf("pages: %,.0f/s average, %,.0f/s peak (2x)%n", perSec, peak);
        System.out.printf("download bandwidth: %,.0f MB/s average = %.1f Gbit/s%n", perSec * avgPageKB / 1000, perSec * avgPageKB * 8 / 1e6);
        System.out.printf("raw HTML per day: %,.0f TB; compressed (x%.2f), one copy per page, refreshed monthly: %,.0f TB for 30 days; with %d months of history %,.1f PB%n", pagesPerDay * avgPageKB / 1e9, compress, pagesPerDay * 30 * avgPageKB * compress / 1e9, (int) keepMonths, pagesPerDay * 30 * avgPageKB * compress * keepMonths / 1e12);
        System.out.printf("links discovered: %,.0f/s -> most are already seen; the seen-URL check runs %,.0f times a second%n", perSec * avgLinks, perSec * avgLinks);
        double urls = 10e9, bytesPerUrl = 100, bitsPerUrlBloom = 9.6;  // ~1% false positives at ~9.6 bits per entry (standard formula)
        System.out.printf("seen-URL set for %,.0f URLs: exact %,.0f GB (100 B each) vs Bloom filter %,.1f GB at about 1%% false positives%n", urls, urls * bytesPerUrl / 1e9, urls * bitsPerUrlBloom / 8 / 1e9);
        double fetchSec = 0.5, connectionsPerWorker = 500;               // average fetch time, concurrent fetches per worker machine
        double inFlight = peak * fetchSec;
        System.out.printf("fetches in flight at peak (Little's law, 0.5 s each): %,.0f -> %,.0f worker machines at %.0f concurrent fetches each%n", inFlight, Math.ceil(inFlight / connectionsPerWorker), connectionsPerWorker);
    }
}
```

Real output (JDK 21):

```text
pages: 11,574/s average, 23,148/s peak (2x)
download bandwidth: 1,157 MB/s average = 9.3 Gbit/s
raw HTML per day: 100 TB; compressed (x0.25), one copy per page, refreshed monthly: 750 TB for 30 days; with 12 months of history 9.0 PB
links discovered: 578,704/s -> most are already seen; the seen-URL check runs 578,704 times a second
seen-URL set for 10,000,000,000 URLs: exact 1,000 GB (100 B each) vs Bloom filter 12.0 GB at about 1% false positives
fetches in flight at peak (Little's law, 0.5 s each): 11,574 -> 24 worker machines at 500 concurrent fetches each
```

What the numbers say:
- ~12,000 fetches/s on average and ~9 Gbit/s of download bandwidth: a fleet, not one machine, mainly because of **connections** and **parsing**, not CPU for maths.
- ~580,000 link checks per second: the seen-URL test must be in memory and sharded.
- An exact set of 10 B URLs is ~1 TB; a Bloom filter at ~1% false positives is ~12 GB (fits in RAM across a few machines). A 1% false positive means 1% of new URLs are wrongly skipped: acceptable for a crawler, which can't fetch everything anyway.
- Fetches are slow (network), so each worker keeps hundreds of fetches in flight (async I/O or virtual threads); Little's law gives the count.

## 5. Step 3: the API
> **In one line:** a crawler is mostly a pipeline; its "API" is how you feed it and how others read its output.
>
> **Picture:** the in-tray and out-tray on the librarian's desk.

```text
POST /v1/seeds          {urls:[...], priority}                 -> 202   (or submit a sitemap URL)
GET  /v1/urls/{hash}    -> {url, lastFetched, status, contentHash, nextFetch}
GET  /v1/hosts/{host}   -> {robotsFetchedAt, delayMs, errorsLastHour, paused}
PUT  /v1/hosts/{host}   {delayMs | paused}                     -> 204   (ops can slow down or stop a host)
Output: topic "crawled-pages" {url, fetchedAt, httpStatus, contentRef, outLinks[], simhash}
```

## 6. Step 4: the data model
> **In one line:** URL records, host records, the frontier, and page blobs.
>
> **Picture:** a card catalogue, a list of shops with their rules, the to-do tray, and the copies on shelves.

| Store | Key | Contents |
|---|---|---|
| URL table (wide-column DB, e.g. Bigtable/Cassandra style) | hash(normalised URL) | url, firstSeen, lastFetched, httpStatus, contentHash, simhash, changeRate, nextFetch, depth |
| Host table | host | robots.txt (parsed) + fetch time, delay, error counts, paused flag, IP |
| Seen-URL Bloom filters | shard by hash(URL) | bit arrays, rebuilt from the URL table if lost |
| Frontier | per worker shard | priority queues + per-host queues (memory, spilling to disk/Kafka) |
| Content store (object storage) | contentHash | compressed HTML (identical pages stored once) |
| Output stream (Kafka) | url hash | crawled-page events for the indexer |

## 7. Step 5: the high-level design
> **In one line:** frontier → fetchers → parser → dedup → back into the frontier, with robots and DNS caches on the side.
>
> **Picture:** a loop on a conveyor belt: pick a URL, fetch, read, find new links, put the new ones back on the belt.

```text
 seeds/sitemaps ──> URL Frontier (priority queues → per-host queues → "next allowed time" heap)
                         │  pick a URL whose host is ready
                         v
            Fetcher workers ──(DNS cache, robots cache, async HTTP, timeouts, size limits)──> raw page
                         │
                         v
            Parser: HTML → text + links ──> content dedup (exact hash, SimHash) ──> content store + "crawled-pages" topic
                         │ links
                         v
            URL filter: normalise, robots check, trap rules, seen-URL Bloom filter ──> new URLs ──> Frontier
            Recrawl scheduler: reads URL table, puts due pages back into the Frontier
```

Sharding: assign each **host** to one worker shard (hash(host) mod shards), so one place owns that host's queue and politeness timer. Links for other hosts are sent to their owning shard.

## 8. Deep dive: URL normalisation
> **In one line:** turn every spelling of a URL into one standard form before checking "seen?".
>
> **Picture:** writing every book title in the same style (all capitals, no "The") before looking it up in the catalogue.

```java
import java.net.URI;                                                     // parses and resolves URLs (RFC 3986)
import java.util.*;                                                      // Arrays, TreeSet

public class UrlNormalizer {                                            // many spellings of one page -> one canonical URL, so it's fetched once
    static String normalize(String base, String href) {
        URI u = URI.create(base).resolve(href.trim()).normalize();      // resolve relative links, remove "." and ".." segments
        String scheme = u.getScheme().toLowerCase(Locale.ROOT), host = u.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("www.")) host = host.substring(4);          // a site policy, not a standard: only if the site serves the same pages
        int port = u.getPort();
        boolean defaultPort = port == -1 || (scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443);
        String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
        String query = "";
        if (u.getRawQuery() != null) {
            TreeSet<String> kept = new TreeSet<>();                      // sorted, so ?b=2&a=1 equals ?a=1&b=2
            for (String p : u.getRawQuery().split("&")) if (!p.isEmpty() && !p.startsWith("utm_") && !p.startsWith("sessionid=")) kept.add(p);
            if (!kept.isEmpty()) query = "?" + String.join("&", kept);
        }
        return scheme + "://" + host + (defaultPort ? "" : ":" + port) + path + query; // the #fragment is dropped: same document
    }
    public static void main(String[] args) {
        String base = "https://Example.com/shop/shoes/index.html";
        String[] hrefs = {"../shoes/red.html", "HTTPS://www.EXAMPLE.com:443/shop/shoes/red.html#reviews", "/shop/./shoes/red.html?utm_source=mail",
                          "red.html", "https://example.com/shop/shoes/red.html?b=2&a=1", "https://example.com/shop/shoes/red.html?a=1&b=2&sessionid=XYZ", "http://example.com:8080/"};
        Set<String> unique = new LinkedHashSet<>();
        for (String h : hrefs) { String n = normalize(base, h); unique.add(n); System.out.printf("%-60s -> %s%n", h, n); }
        System.out.println(hrefs.length + " links, " + unique.size() + " distinct pages to fetch");
    }
}
```

Real output (JDK 21):

```text
../shoes/red.html                                            -> https://example.com/shop/shoes/red.html
HTTPS://www.EXAMPLE.com:443/shop/shoes/red.html#reviews      -> https://example.com/shop/shoes/red.html
/shop/./shoes/red.html?utm_source=mail                       -> https://example.com/shop/shoes/red.html
red.html                                                     -> https://example.com/shop/shoes/red.html
https://example.com/shop/shoes/red.html?b=2&a=1              -> https://example.com/shop/shoes/red.html?a=1&b=2
https://example.com/shop/shoes/red.html?a=1&b=2&sessionid=XYZ -> https://example.com/shop/shoes/red.html?a=1&b=2
http://example.com:8080/                                     -> http://example.com:8080/
7 links, 3 distinct pages to fetch
```

Rules used:
- Resolve relative links against the page URL (`URI.resolve`), remove `.` and `..` segments (`normalize`).
- Lower-case the scheme and host (paths are case-sensitive, so keep them as they are).
- Drop the default port (`:80` for http, `:443` for https) and the `#fragment` (same document).
- Sort query parameters; drop known tracking and session parameters (`utm_*`, `sessionid`).
- Site-specific rules (like treating `www.` as the same host) only when you've checked the site serves the same pages; learn them per host from duplicate content.

## 9. Deep dive: the seen-URL set and Bloom filters
> **In one line:** a Bloom filter remembers billions of URLs in a few bits each; it never forgets a URL it saw, but now and then says "seen" for a new one.
>
> **Picture:** a wall of light switches. Each URL flips on k switches chosen by k hash functions. If any of a new URL's switches is off, it's definitely new; if all are on, it's probably seen (other URLs might have flipped them).

```java
import java.util.*;                                                      // BitSet, HashSet, Random

public class SeenUrlBloom {                                             // "have we seen this URL?" in ~10 bits per URL, with a measured false-positive rate
    final BitSet bits; final int m, k;
    SeenUrlBloom(int m, int k) { this.m = m; this.k = k; bits = new BitSet(m); }
    static long mix(long z) { z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL; z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L; return z ^ (z >>> 33); }
    int[] positions(String url) {                                       // k positions from two hashes: h1 + i*h2 (double hashing)
        long h = mix(url.hashCode() * 0x9E3779B97F4A7C15L + url.length()), h1 = h, h2 = mix(h) | 1;
        int[] p = new int[k]; for (int i = 0; i < k; i++) p[i] = (int) Math.floorMod(h1 + i * h2, (long) m); return p;
    }
    void add(String url) { for (int p : positions(url)) bits.set(p); }
    boolean mightContain(String url) { for (int p : positions(url)) if (!bits.get(p)) return false; return true; } // "no" is always right

    public static void main(String[] args) {
        int n = 1_000_000; boolean missedAny = false;
        System.out.println("bits/URL  k  measured false positives  formula (1 - e^(-kn/m))^k   memory");
        for (int[] cfg : new int[][]{{5, 3}, {10, 7}, {15, 10}}) {
            int m = cfg[0] * n, k = cfg[1]; SeenUrlBloom b = new SeenUrlBloom(m, k);
            for (int i = 0; i < n; i++) b.add("https://site" + (i % 5000) + ".com/page/" + i);
            int fp = 0, tests = 1_000_000; boolean missed = false;
            for (int i = 0; i < tests; i++) if (b.mightContain("https://other" + (i % 5000) + ".org/item/" + i)) fp++;   // URLs never added
            for (int i = 0; i < n; i += 997) if (!b.mightContain("https://site" + (i % 5000) + ".com/page/" + i)) missed = true;
            double formula = Math.pow(1 - Math.exp(-(double) k * n / m), k);
            System.out.printf("%8d %2d  %22.3f%%  %26.3f%%   %.1f MB%s%n", cfg[0], k, 100.0 * fp / tests, 100 * formula, m / 8e6, missed ? "  MISSED AN ADDED URL" : ""); missedAny |= missed;
        }
        System.out.println(missedAny ? "an added URL was reported as new: BUG" : "checked 1,004 added URLs per run: none reported as new (no false negatives)");
    }
}
```

Real output (JDK 21):

```text
bits/URL  k  measured false positives  formula (1 - e^(-kn/m))^k   memory
       5  3                   9.111%                       9.185%   0.6 MB
      10  7                   0.823%                       0.819%   1.3 MB
      15 10                   0.073%                       0.074%   1.9 MB
checked 1,004 added URLs per run: none reported as new (no false negatives)
```

What it shows:
- The measured false-positive rate matched the formula (1 − e^(−kn/m))^k within a few hundredths of a percent.
- ~10 bits per URL with k = 7 gives under 1%; 15 bits gives under 0.1%. The best k is about (m/n) × ln 2.
- It never forgets: a URL it added is always reported as seen.
- It can't delete. Keep the URL table as the source of truth, and rebuild the filter (or use one filter per time period) when it gets too full.
- Shard it by URL hash: each shard holds its slice of the bits, and the check is one network call per batch of links.

## 10. Deep dive: the frontier: priority and politeness
> **In one line:** keep URLs in priority queues, but feed them into one queue per host, and let a host be fetched again only after its delay has passed.
>
> **Picture:** a ticket counter where each shop has its own line, and a big clock board shows when each shop may be visited next; helpers always go to the shop whose time comes up first.

Mercator-style design:
- **Front queues (priority):** URLs are sorted into, say, 10 priority levels (PageRank-like score, freshness need, depth). A selector takes more often from the high levels.
- **Back queues (politeness):** one FIFO per host (a worker owns many hosts). A **min-heap of (next allowed time, host)** says which host can be fetched next.
- After fetching from host h at time t, push h back with `t + delay(h)`. The delay can be fixed (1 s), from Crawl-delay, or **adaptive** (e.g. 10 × the last response time, so slow servers get fewer requests).

A naive FIFO frontier vs a polite one on the same 2,000 URLs (half on one big site):

```java
import java.util.*;                                                      // ArrayDeque, HashMap, PriorityQueue

public class PoliteFrontier {                                           // FIFO frontier vs per-host queues with a "next allowed time" heap (Mercator style)
    record Stats(long finishMs, int violations, int maxPerSecondOneHost) {}

    static List<String> discovered(Random r) {                          // 2,000 URLs; half of them on one big site (that's how link discovery looks)
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) urls.add(r.nextDouble() < 0.5 ? "bigshop.com" : "site" + r.nextInt(200) + ".com");
        return urls;
    }
    static Stats stats(List<long[]> fetches, Map<Integer, String> hostOf, long delay) { // fetches: {start, urlIndex}
        Map<String, Long> last = new HashMap<>(); int bad = 0, maxSec = 0; long end = 0;
        fetches.sort(Comparator.comparingLong(f -> f[0]));
        Map<String, ArrayDeque<Long>> window = new HashMap<>();
        for (long[] f : fetches) {
            String h = hostOf.get((int) f[1]); Long l = last.get(h);
            if (l != null && f[0] - l < delay) bad++;                  // started sooner than the politeness delay after the previous fetch
            last.put(h, f[0]); end = Math.max(end, f[0] + 200);
            ArrayDeque<Long> w = window.computeIfAbsent(h, k -> new ArrayDeque<>()); w.add(f[0]);
            while (w.peekFirst() <= f[0] - 1000) w.pollFirst(); maxSec = Math.max(maxSec, w.size());
        }
        return new Stats(end, bad, maxSec);
    }
    public static void main(String[] args) {
        int workers = 50; long fetchMs = 200, delay = 1_000;              // each fetch takes 200 ms; at most one request per host per second
        List<String> urls = discovered(new Random(23)); Map<Integer, String> hostOf = new HashMap<>();
        for (int i = 0; i < urls.size(); i++) hostOf.put(i, urls.get(i));

        // 1. naive FIFO: every free worker takes the next URL, whatever its host
        PriorityQueue<Long> free = new PriorityQueue<>(); for (int i = 0; i < workers; i++) free.add(0L);
        List<long[]> naive = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++) { long t = free.poll(); naive.add(new long[]{t, i}); free.add(t + fetchMs); }

        // 2. polite: one FIFO queue per host + a min-heap of (next allowed time, host)
        Map<String, ArrayDeque<Integer>> perHost = new LinkedHashMap<>();
        for (int i = 0; i < urls.size(); i++) perHost.computeIfAbsent(urls.get(i), k -> new ArrayDeque<>()).add(i);
        PriorityQueue<Object[]> ready = new PriorityQueue<>(Comparator.comparingLong((Object[] o) -> (long) o[0]).thenComparing(o -> (String) o[1]));
        for (String h : perHost.keySet()) ready.add(new Object[]{0L, h});
        PriorityQueue<Long> free2 = new PriorityQueue<>(); for (int i = 0; i < workers; i++) free2.add(0L);
        List<long[]> polite = new ArrayList<>();
        while (!ready.isEmpty()) {
            Object[] top = ready.poll(); String h = (String) top[1];
            long t = Math.max(free2.poll(), (long) top[0]);              // a worker and the host must both be ready
            int url = perHost.get(h).poll(); polite.add(new long[]{t, url}); free2.add(t + fetchMs);
            if (!perHost.get(h).isEmpty()) ready.add(new Object[]{t + delay, h}); // this host may be fetched again only after the delay
        }
        Stats a = stats(naive, hostOf, delay), b = stats(polite, hostOf, delay);
        System.out.printf("%,d URLs, %d workers, 200 ms per fetch, 1 request/s per host allowed; %d URLs are on bigshop.com%n", urls.size(), workers, urls.stream().filter("bigshop.com"::equals).count());
        System.out.printf("FIFO frontier : done in %5.1f s, politeness violations %4d, worst host got %3d requests in one second%n", a.finishMs() / 1000.0, a.violations(), a.maxPerSecondOneHost());
        System.out.printf("polite        : done in %5.1f s, politeness violations %4d, worst host got %3d requests in one second%n", b.finishMs() / 1000.0, b.violations(), b.maxPerSecondOneHost());
        long others = 0; for (long[] f : polite) if (!hostOf.get((int) f[1]).equals("bigshop.com")) others = Math.max(others, f[0] + fetchMs);
        System.out.printf("polite: the 200 small sites were all done after %.1f s; bigshop.com alone needs about one URL per second%n", others / 1000.0);
    }
}
```

Real output (JDK 21):

```text
2,000 URLs, 50 workers, 200 ms per fetch, 1 request/s per host allowed; 989 URLs are on bigshop.com
FIFO frontier : done in   8.0 s, politeness violations 1404, worst host got 138 requests in one second
polite        : done in 988.2 s, politeness violations    0, worst host got   1 requests in one second
polite: the 200 small sites were all done after 12.6 s; bigshop.com alone needs about one URL per second
```

Dry run:
- **FIFO:** 50 workers grab the next 50 URLs; about half are bigshop.com, so bigshop gets ~25 parallel requests, up to 138 in one second: this is how crawlers get blocked (or take a small site down).
- **Polite:** bigshop.com is fetched exactly once per second; the 200 small sites are finished in ~13 s because workers spend their time on hosts that are ready.
- The crawl of the big site takes ~989 s. That's the point: **a host's crawl time is its URL count × delay**, no matter how many workers you add. Big sites get a larger allowance only if they agree (higher limits, or sitemaps telling you what changed).

## 11. Deep dive: robots.txt
> **In one line:** fetch `/robots.txt` per host, cache it (about a day), pick the group for your user agent, and use the most specific matching rule.
>
> **Picture:** the sign on the shop door: "Visitors welcome, but not in the storeroom."

```java
import java.util.*;                                                      // List, ArrayList
import java.util.regex.Pattern;

public class RobotsTxt {                                                // robots.txt rules as RFC 9309 describes them (as I know it): longest match wins, Allow wins a tie
    record Rule(boolean allow, String pattern, Pattern regex) {}
    final Map<String, List<Rule>> groups = new LinkedHashMap<>();       // user-agent (lower case) -> rules

    RobotsTxt(String text) {
        List<String> agents = new ArrayList<>(); boolean lastWasAgent = false;
        for (String raw : text.split("\n")) {
            String line = raw.replaceAll("#.*", "").trim(); if (line.isEmpty()) continue;
            int c = line.indexOf(':'); if (c < 0) continue;
            String key = line.substring(0, c).trim().toLowerCase(), val = line.substring(c + 1).trim();
            if (key.equals("user-agent")) { if (!lastWasAgent) agents = new ArrayList<>(); agents.add(val.toLowerCase()); groups.putIfAbsent(val.toLowerCase(), new ArrayList<>()); lastWasAgent = true; }
            else if (key.equals("allow") || key.equals("disallow")) {
                lastWasAgent = false;
                if (val.isEmpty()) continue;                            // "Disallow:" with nothing = no rule
                Rule r = new Rule(key.equals("allow"), val, toRegex(val));
                for (String a : agents) groups.get(a).add(r);
            } else lastWasAgent = false;
        }
    }
    static Pattern toRegex(String p) {                                  // '*' = any characters, a final '$' = end of the path
        boolean end = p.endsWith("$"); String body = end ? p.substring(0, p.length() - 1) : p;
        StringBuilder sb = new StringBuilder();
        for (String part : body.split("\\*", -1)) { if (sb.length() > 0) sb.append(".*"); sb.append(Pattern.quote(part)); }
        return Pattern.compile(sb + (end ? "$" : ".*"));
    }
    boolean allowed(String agent, String path) {
        List<Rule> rules = groups.getOrDefault(agent.toLowerCase(), groups.getOrDefault("*", List.of())); // own group, else '*', else allow all
        Rule best = null;
        for (Rule r : rules) if (r.regex().matcher(path).matches()) {
            if (best == null || r.pattern().length() > best.pattern().length() || (r.pattern().length() == best.pattern().length() && r.allow())) best = r;
        }
        return best == null || best.allow();
    }
    public static void main(String[] args) {
        String txt = """
            User-agent: *
            Disallow: /cart
            Disallow: /search
            Allow: /search/about
            Disallow: /*.pdf$
            Disallow: /private/
            Allow: /private/press/

            User-agent: badbot
            Disallow: /
            """;
        RobotsTxt r = new RobotsTxt(txt);
        String[][] checks = {{"mybot", "/shoes/red"}, {"mybot", "/cart/checkout"}, {"mybot", "/search?q=shoes"}, {"mybot", "/search/about"},
                             {"mybot", "/docs/manual.pdf"}, {"mybot", "/docs/manual.pdf?v=2"}, {"mybot", "/private/salaries"}, {"mybot", "/private/press/launch"}, {"BadBot", "/shoes/red"}};
        for (String[] c : checks) System.out.printf("%-7s %-24s %s%n", c[0], c[1], r.allowed(c[0], c[1]) ? "allowed" : "blocked");
    }
}
```

Real output (JDK 21):

```text
mybot   /shoes/red               allowed
mybot   /cart/checkout           blocked
mybot   /search?q=shoes          blocked
mybot   /search/about            allowed
mybot   /docs/manual.pdf         blocked
mybot   /docs/manual.pdf?v=2     allowed
mybot   /private/salaries        blocked
mybot   /private/press/launch    allowed
BadBot  /shoes/red               blocked
```

Rules (RFC 9309 as I know it):
- Use the group whose `User-agent` matches your crawler's name; otherwise the `*` group.
- The **longest** matching rule wins; on a tie, **Allow** wins. So `Allow: /search/about` beats `Disallow: /search`, and `Allow: /private/press/` beats `Disallow: /private/`.
- `*` matches any characters; `$` at the end means "the path ends here", so `/*.pdf$` blocks `/docs/manual.pdf` but not `/docs/manual.pdf?v=2`.
- If robots.txt returns 404, everything is allowed; if it returns a server error (5xx) or times out, treat the whole site as **disallowed** for a while (the RFC says so, as I recall).
- Cache it (the RFC suggests not longer than 24 hours, as I recall) in the host table.

## 12. Deep dive: fetching, DNS and rendering
> **In one line:** fetching is mostly waiting, so make it asynchronous, put limits on everything, and cache DNS.
>
> **Picture:** a helper who sends many letters at once and handles replies as they arrive, instead of waiting at the postbox for each one.

- **Async I/O** (or virtual threads, Backend Day 26): hundreds of fetches in flight per machine.
- **Limits:** connect timeout (~5 s), total timeout (~30 s), max body size (e.g. 10 MB), max redirects (~5), only `text/html` (and chosen types).
- **DNS:** resolving every URL would overload resolvers and add ~tens of ms; cache per host (respecting TTL) in the host table or a local resolver.
- **Conditional GET:** send `If-Modified-Since` / `If-None-Match` on recrawls; `304 Not Modified` saves bandwidth.
- **JavaScript pages:** some content appears only after scripts run. Rendering with a headless browser costs ~10-100× more CPU than parsing HTML, so render only hosts that need it (detected by "empty" HTML with heavy scripts).
- **HTTP status handling:** 301 → store the target as the canonical URL; 404/410 → mark gone; 429/503 → slow down the host (raise its delay, respect `Retry-After`).

## 13. Deep dive: near-duplicate content with SimHash
> **In one line:** exact hashes catch identical pages; SimHash catches pages that differ only in a date, an ad, or a few words.
>
> **Picture:** two photos of the same street taken a minute apart: not identical pixels, but clearly the same scene.

```java
import java.util.*;                                                      // HashMap, List

public class SimHashDedup {                                             // near-duplicate pages: similar text -> 64-bit fingerprints that differ in few bits
    static long hash64(String s) {                                      // FNV-1a 64-bit, then a final mix
        long h = 0xcbf29ce484222325L; for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; }
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; return h;
    }
    static long simhash(String text) {
        String[] w = text.toLowerCase().split("\\W+"); int[] v = new int[64];
        for (int i = 0; i + 2 < w.length; i++) {                        // 3-word shingles: "the red shoe", "red shoe is", ...
            long h = hash64(w[i] + " " + w[i + 1] + " " + w[i + 2]);
            for (int b = 0; b < 64; b++) v[b] += ((h >>> b) & 1) == 1 ? 1 : -1;   // each shingle votes on every bit
        }
        long f = 0; for (int b = 0; b < 64; b++) if (v[b] > 0) f |= 1L << b; return f;
    }
    static String[] VOCAB = ("shoe run mesh sole red blue light grip road sock heel size order free return day price fast "
        + "cotton shirt fit collar wash office trouser wool blend soft warm cool summer winter sale gift box new model old firm").split(" ");
    static List<String> words(Random r, int n) { List<String> w = new ArrayList<>(); for (int i = 0; i < n; i++) w.add(VOCAB[r.nextInt(VOCAB.length)]); return w; }
    static List<String> changed(List<String> base, double share, Random r) {   // replace a share of the words at random places
        List<String> w = new ArrayList<>(base); for (int i = 0; i < w.size(); i++) if (r.nextDouble() < share) w.set(i, VOCAB[r.nextInt(VOCAB.length)]); return w;
    }
    public static void main(String[] args) {
        Random r = new Random(23); List<String> base = words(r, 2_000);  // a 2,000-word page
        Map<String, List<String>> pages = new LinkedHashMap<>();
        pages.put("exact copy", base);
        pages.put("0.2% of words changed (a date)", changed(base, 0.002, new Random(1)));
        pages.put("1% of words changed", changed(base, 0.01, new Random(2)));
        List<String> ad = new ArrayList<>(base); ad.addAll(words(new Random(3), 40)); pages.put("40-word ad block appended", ad);
        pages.put("5% of words changed", changed(base, 0.05, new Random(4)));
        pages.put("20% of words changed", changed(base, 0.20, new Random(5)));
        pages.put("a different page", words(new Random(6), 2_000));
        long f0 = simhash(String.join(" ", base));
        System.out.println("Hamming distance between 64-bit fingerprints (<= 3 = near-duplicate, the threshold used for web pages in Google's 2007 paper, as I recall):");
        for (var e : pages.entrySet()) {
            int d = Long.bitCount(f0 ^ simhash(String.join(" ", e.getValue())));
            System.out.printf("  %-34s %2d  %s%n", e.getKey(), d, d <= 3 ? "near-duplicate: skip storing/indexing" : "different");
        }
    }
}
```

Real output (JDK 21):

```text
Hamming distance between 64-bit fingerprints (<= 3 = near-duplicate, the threshold used for web pages in Google's 2007 paper, as I recall):
  exact copy                          0  near-duplicate: skip storing/indexing
  0.2% of words changed (a date)      3  near-duplicate: skip storing/indexing
  1% of words changed                 3  near-duplicate: skip storing/indexing
  40-word ad block appended           4  different
  5% of words changed                 6  different
  20% of words changed               15  different
  a different page                   27  different
```

How it works: split the text into 3-word shingles, hash each to 64 bits, and let every shingle vote +1 or −1 on each bit; the fingerprint keeps the bits with a positive total. Small text changes flip few votes, so few bits change.

What it shows:
- 0.2% and 1% word changes stayed within 3 bits: near-duplicates.
- An appended 40-word ad block (2% more words) landed at 4 bits: just outside the threshold. 5% changes → 6 bits; a different page → 27 bits (random fingerprints differ in about 32 bits on average).
- The threshold is a trade-off: 3 bits is strict (few false matches); larger catches more copies but merges pages that really differ. Many systems strip boilerplate (menus, ads) before fingerprinting, which makes the ad case a near-duplicate.
- Finding all fingerprints within 3 bits among billions: split the 64 bits into 4 blocks of 16; two fingerprints within 3 bits must match **exactly** on at least one block (pigeonhole), so index each block in a table and compare only candidates.

## 14. Deep dive: recrawl and freshness
> **In one line:** visit pages again at a rate that matches how often they change and how much they matter.
>
> **Picture:** checking the newspaper stand every morning but the encyclopaedia shelf once a year.

- Estimate each page's **change rate** from history: if 3 of the last 10 visits found a change, it changes about 30% of the interval; shorten the interval when it changed, lengthen it when it didn't (with min and max bounds).
- **Priority** = importance × staleness (time since last fetch ÷ expected change interval).
- Sitemaps with `lastmod`, RSS feeds and push protocols (like IndexNow, as I know it) tell you what changed without guessing.
- Budget: with 1 B fetches/day, every recrawl displaces a new page; split the budget (e.g. 70% recrawl, 30% discovery) and tune.

## 15. Deep dive: crawler traps, scaling and failures
> **In one line:** cap depth, URL length and per-host URL counts; shard by host; make every step restartable.
>
> **Picture:** a maze with a sign "infinite rooms ahead": the helper turns back after a set number of rooms.

Traps:
- Infinite calendars (`/calendar?month=2026-13`, ...), session ids in paths, endlessly deep links (`/a/b/a/b/a/b/...`), soft-404 pages that return 200 for everything.
- Defences: max URL length (~2,000 characters), max depth from the seed, max URLs per host per day, repeated path segments detection, and content dedup (trap pages are often near-identical).

Scaling:
- Shard frontier, politeness and robots data **by host**; shard the seen-URL filter **by URL hash**; route links in batches to the owning shard.
- Add shards with consistent hashing (Day 2) so few hosts move.

Failures:
- **Worker crash:** its frontier is checkpointed (or lives in Kafka/disk); another worker takes over its hosts; URLs being fetched are retried (fetching twice is harmless).
- **A host is down or slow:** back off exponentially and pause it after repeated errors; don't let it hold workers (timeouts).
- **Abuse complaints:** a kill switch per host (`paused`), a clear user agent with a contact URL.

## 16. Java built-ins used today, explained
> **In one line:** what each library call in the programs does inside, an equivalent hand-written version, and its cost.
>
> **Picture:** opening the toy to see the gears.

| Call | What it does inside | Equivalent code | Cost |
|---|---|---|---|
| `URI.create(s)` | parses scheme, authority (user, host, port), path, query, fragment per RFC 3986; throws on illegal characters | a hand-written state machine over the characters | O(length) |
| `base.resolve(ref)` | RFC 3986 reference resolution: an absolute ref wins; `/x` replaces the path; `x` replaces the last segment | merge paths by hand | O(length) |
| `uri.normalize()` | removes `.` segments and `x/..` pairs from the path | a stack of segments: push names, pop on `..` | O(length) |
| `toLowerCase(Locale.ROOT)` | lower-cases with fixed rules (no Turkish dotless-i surprise) | per-char mapping | O(length) |
| `BitSet.set / get` | a `long[]`; bit i is word `i >> 6`, mask `1L << i` | `words[i >>> 6] \|= 1L << i` | O(1) |
| `Long.bitCount(x)` | population count; JIT uses the CPU's `POPCNT` instruction when available | `while (x != 0) { x &= x - 1; c++; }` | O(1) |
| `Math.floorMod(a, m)` | remainder with the sign of m (never negative here) | `((a % m) + m) % m` | O(1) |
| `Pattern.quote(s)` | wraps s in `\Q...\E` so regex symbols are literal | escape each special character | O(length) |
| `Pattern.compile(...).matcher(p).matches()` | builds a regex engine (backtracking NFA); `matches` must cover the whole string | hand-written wildcard matcher with two pointers | compile O(pattern); match usually O(n), worst case exponential for nasty patterns |
| `PriorityQueue` with a comparator | binary heap in an array; `poll` O(log n) | sift up/down by hand | O(log n) |
| `String.split("\\W+")` | regex split on runs of non-word characters | scan characters, cut at non-letters/digits | O(length) |
| text block `"""` | a multi-line string literal; common leading spaces removed | `"line1\n" + "line2\n"` | compile time |

## 17. Common mistakes
> **In one line:** the traps that get a crawler blocked, stuck, or wasteful.
>
> **Picture:** the potholes on the road, painted bright yellow.

1. A single FIFO frontier with no per-host politeness (hammers big sites).
2. Ignoring robots.txt, or treating a 5xx robots.txt as "allow everything".
3. Checking "seen?" on raw URLs (fragments, tracking parameters, case) instead of normalised ones.
4. An exact in-memory set of all URLs on one machine.
5. Synchronous fetching with one thread per request and no timeouts.
6. No size, redirect or content-type limits (a 5 GB video download).
7. No DNS cache.
8. No trap defences (depth, URL length, per-host caps).
9. Storing identical pages many times instead of by content hash.
10. Recrawling everything at the same interval.
11. Sharding the frontier by URL instead of by host (politeness then needs cross-machine coordination).
12. No way for a site owner to contact you or for ops to pause a host.

## 18. Every-corner checklist
> **In one line:** tick these before you say "done" in an interview.
>
> **Picture:** the pilot's pre-flight card.

- [ ] Scale numbers: fetches/s, bandwidth, storage, link checks/s
- [ ] Frontier: priority + per-host queues + next-allowed-time heap
- [ ] Politeness: delay per host, adaptive to response time and 429/503
- [ ] robots.txt: cache, group choice, longest match, 5xx = disallow
- [ ] URL normalisation and the seen-URL Bloom filter (sharded)
- [ ] Fetching: async, timeouts, size/redirect limits, DNS cache, conditional GET
- [ ] Content dedup: exact hash + SimHash
- [ ] Recrawl policy by change rate and importance
- [ ] Traps: depth, URL length, per-host caps
- [ ] Sharding by host; checkpointed frontier; worker failover
- [ ] JavaScript rendering only where needed
- [ ] Ops: pause host, contact info in the user agent

## 19. Interview questions with answers
> **In one line:** short, confident answers to the usual questions.
>
> **Picture:** flash cards.

1. **BFS or DFS?** Neither purely: a priority frontier (importance, freshness) with per-host politeness. Pure DFS falls into traps; pure BFS ignores importance.
2. **How do you avoid hammering a site?** One queue per host, a heap of next-allowed times, a delay per host (fixed, Crawl-delay or adaptive), and backing off on 429/503.
3. **How do you check if a URL was seen?** Normalise, then a sharded Bloom filter (a few bits per URL, ~1% false positives), with the URL table as the source of truth.
4. **What about false positives?** About 1% of new URLs are skipped; acceptable since the crawl is never complete, and important URLs come back via sitemaps and other links.
5. **How do you detect duplicate content?** Exact hash for identical pages; SimHash (64-bit, ≤ 3 bits apart) for near-duplicates, found quickly with block-permuted tables.
6. **How does robots.txt matching work?** Most specific (longest) matching rule wins; Allow wins ties; `*` and `$` wildcards; cache for up to a day.
7. **How do you shard the crawler?** By host for the frontier and politeness; by URL hash for the seen set.
8. **How do you handle crawler traps?** Limits on depth, URL length and per-host URLs, repeated-segment detection, and content dedup.
9. **How do you keep pages fresh?** Recrawl intervals from the observed change rate and importance; sitemaps and conditional GET.
10. **How do you crawl JavaScript-heavy sites?** Render with headless browsers only for hosts that need it, in a separate, smaller pool.
11. **What happens if a worker dies?** Its hosts move to another worker; the frontier is checkpointed; in-flight URLs are retried (re-fetching is harmless).
12. **Why is DNS a concern?** 12,000 fetches/s would mean 12,000 lookups/s without caching; cache per host and respect TTLs.

## 20. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **A site owner complains your crawler sent 200 requests a second.** The frontier had no per-host limit (or several shards owned the same host). Shard by host and enforce the next-allowed-time heap; pause the host now.
2. **The crawler spends 30% of its budget on one site's calendar pages.** A trap. Add per-host daily caps and URL pattern rules, and detect near-duplicate pages.
3. **Index has the same article 40 times under different URLs.** Missing normalisation (tracking params) and no near-duplicate detection. Add both; honour `rel=canonical`.
4. **Fetch throughput dropped by half, CPU is idle.** DNS lookups or slow hosts are holding connections. Cache DNS, tighten timeouts, cap concurrent fetches per host.
5. **The seen-URL Bloom filter's false-positive rate crept up to 10%.** It's overfull (n far beyond design). Rebuild bigger from the URL table, or rotate per-period filters.
6. **A site's robots.txt timed out and the crawler fetched everything.** Wrong rule: a 5xx/timeout should mean "disallow for now". Fix the policy.
7. **Pages from a news site are a day stale.** Same recrawl interval for everything. Use change-rate scheduling and the site's sitemap/RSS.
8. **A worker crash lost a million queued URLs.** The frontier was only in memory. Checkpoint it or keep it in a durable queue per shard.

## 21. Practice tasks
> **In one line:** the 12-problem set is [day-23-practice-problems.md](day-23-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- 3 estimation exercises, 3 design exercises with model answers, 6 Java problems (resolving relative URLs, Bloom filter sizing, a polite fetch schedule, robots.txt decisions, SimHash distance, a recrawl interval rule), each checked against an independent Python version.

## 22. Quick revision
> **In one line:** the whole design on one screen.
>
> **Picture:** the sticky note.

- Loop: frontier → fetch → parse → dedup → filter → frontier.
- Frontier: priority front queues → per-host back queues → heap of next allowed time. Shard by host.
- Politeness: 1 request at a time per host, delay (fixed / Crawl-delay / 10× response time), back off on 429/503.
- robots.txt: longest match wins, Allow wins ties, `*`/`$`, 5xx = disallow, cache ≤ 1 day.
- Seen URLs: normalise, Bloom filter (~10 bits/URL ≈ 1%), sharded by URL hash.
- Content: exact hash + SimHash ≤ 3 bits.
- Fetch: async, timeouts, limits, DNS cache, conditional GET; render JS only where needed.
- Traps: depth, URL length, per-host caps. Recrawl by change rate × importance.
- Numbers (today's assumptions): ~12,000 pages/s, ~9 Gbit/s, ~580,000 link checks/s, 12 GB Bloom for 10 B URLs.
