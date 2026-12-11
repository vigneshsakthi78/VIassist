# System Design Day 1: How to approach a system design interview, and back-of-envelope estimation (the 45-minute plan, requirements, powers of two, latency numbers, QPS, storage, bandwidth, servers, cache memory, error bars)

**Goal:**
- Know exactly what to do in the first minute, the tenth minute and the last minute of a system design interview, so you never freeze in front of an empty whiteboard.
- Ask the right questions to turn a vague prompt ("design Instagram") into a small list of functional and non-functional requirements.
- Turn those requirements into numbers in under five minutes: requests per second, peak load, storage, bandwidth, number of servers and cache memory.
- Use the numbers to make decisions (one database or many? cache or not? CDN or not?), which is the whole point of estimating.

**How this was verified, honestly:**
- System design is mostly reasoning, so most of this note is plain words, tables and pictures. Every number in it was computed by a program, not typed by hand.
- The latency table is Jeff Dean's and Peter Norvig's "Latency Comparison Numbers (~2012)", read from the public gist (github.com/jboner, gist 2841832) on 4 Dec 2026. The numbers are old; modern hardware is faster, but the *ratios* (memory ≪ SSD ≪ network ≪ disk seek ≪ another continent) still hold, and that is what estimation needs.
- What was run with JDK 21: a powers-of-two and units table, a latency-ratio program, a QPS calculator, a storage calculator, a bandwidth and server-count calculator, a cache-memory calculator, a full photo-app estimate, and an "error bars" program that shows how guesses multiply. Every program's real output is pasted under it.
- Server capacities such as "one app server handles about 1,000 simple requests per second" are **assumptions you state out loud in the interview**, not facts. They are marked as assumptions every time.

---

## 1. Simple explanation
> **In one line:** a system design interview is a friendly planning meeting where you turn a vague product idea into boxes, arrows and numbers, out loud, in about 45 minutes.
>
> **Picture:** an architect meeting a family who says "we want a house": the architect asks how many people, what budget and which city before drawing a single wall.

In a coding interview there is one right answer and the computer checks it. In a system design interview there is **no single right answer**. The interviewer wants to see how you think:
- Do you **ask questions** before drawing, or do you start drawing a random architecture?
- Do you use **numbers** to make decisions, or just say "we'll add a cache" because it sounds good?
- Can you explain **trade-offs**: what you gain and what you pay for each choice?
- Can you **go deep** on one hard part when asked (for example: how exactly do we make short URLs unique?).
- Do you **communicate**: talk while you draw, check in with the interviewer, keep an eye on the clock?

Back-of-envelope estimation is the "numbers" part. It means quick, rough arithmetic with round numbers, the kind you can do on the back of an envelope. Nobody expects exact answers. A good estimate is **within a factor of 10** of the truth, and that is enough to tell "one server is fine" from "we need a hundred servers and sharding".

## 2. Key definitions
> **In one line:** the words interviewers use, each in plain language.
>
> **Picture:** a phrasebook for a country you're about to visit.

| Term | Meaning in plain words |
|---|---|
| Functional requirement | What the system does: "users can post a photo", "users see a feed". |
| Non-functional requirement | How well it does it: fast (latency), always up (availability), never loses data (durability), handles growth (scalability), correct (consistency). |
| DAU / MAU | Daily / monthly active users: people who use the product at least once that day / month. |
| QPS / RPS | Queries (requests) per second: how many requests arrive each second. |
| Average vs peak | Average spreads the day's traffic evenly; peak is the busiest moment (often 2× to 10× the average). Systems must survive the peak. |
| Read/write ratio | How many reads per write. A feed is read-heavy (100:1); a logging system is write-heavy. |
| Latency | How long one request takes. Usually quoted as percentiles: p50 (typical), p99 (1 in 100 is slower). |
| Throughput | How much work per second the system completes. |
| Availability | Fraction of time the system works: 99.9% ("three nines") allows about 8.8 hours of downtime a year. |
| Durability | Once saved, data is not lost (even if machines die). |
| Bandwidth | Bytes per second over the network: QPS × bytes per request. |
| Back-of-envelope estimate | Rough arithmetic with round numbers and stated assumptions, accurate to about ×10. |
| Order of magnitude | The power of ten: 3,000 and 8,000 are the same order (thousands); 300 is one order lower. |
| Headroom | Spare capacity you plan for, so a spike or a dead server doesn't break the system. |
| Bottleneck | The first part that runs out of capacity as load grows. |
| Trade-off | Getting something (speed) by paying something else (consistency, cost, complexity). |

## 3. The 45-minute plan
> **In one line:** the same seven steps every time, with a rough time budget, so you cover everything and still have time to go deep.
>
> **Picture:** a cooking show with a timer: prep, cook, plate, taste, and the host keeps talking the whole time.

| Step | What you do | Minutes (of 45) | What the interviewer is checking |
|---|---|---|---|
| 1. Requirements | Ask questions; write 3–5 functional and 3–5 non-functional requirements; agree what is out of scope. | 5 | Do you clarify before building? |
| 2. Estimation | DAU → QPS (average and peak), storage, bandwidth; only the numbers that will change a decision. | 5 | Can you size things? Do numbers drive choices? |
| 3. API | The main endpoints or calls: method, path, inputs, outputs. | 3–5 | Is the contract clear and minimal? |
| 4. Data model | The main tables or objects, their keys, and which database type fits. | 3–5 | Do you understand data and access patterns? |
| 5. High-level design | Boxes and arrows: client, load balancer, services, cache, database, queue, storage. Walk one request through it. | 10 | Can you assemble a working system? |
| 6. Deep dives | Two or three hard parts in detail (the ones the interviewer cares about, or the riskiest ones). | 10–15 | Depth: real mechanisms, not buzzwords. |
| 7. Wrap-up | Bottlenecks, failure modes, trade-offs, what you'd do with more time. | 3–5 | Self-awareness and judgement. |

Habits that make the plan work:
- **Talk all the time.** Silence looks like being stuck. Say what you're thinking: "I'm going to assume reads are 100 times more common than writes; does that sound right?"
- **Write things down** where the interviewer can see them: requirements, numbers, the API. You will point back at them later.
- **Check in** after each step: "Does this cover what you had in mind, or should I focus somewhere else?" The interviewer often has a deep dive in mind; let them steer.
- **Start simple, then scale.** Draw the design that works for 1,000 users first, then find what breaks at 100 million and fix that. This is easier to explain and shows *why* each extra box exists.
- **Watch the clock.** If you're at minute 20 and haven't drawn a box, cut the estimation short.

## 4. Step 1: Requirements
> **In one line:** turn a one-line prompt into a short written list of what the system must do, how well, and what you are not building.
>
> **Picture:** a waiter repeating your order back to you before going to the kitchen.

**Questions that almost always help** (pick the ones that matter for this prompt):

| About | Questions to ask |
|---|---|
| Users and scale | How many users (DAU)? Growing how fast? Global or one country? |
| Core features | What are the 2–3 features that matter most? What can we skip today? |
| Usage pattern | Read-heavy or write-heavy? What does a typical user do per day? Are there spikes (a sale, a match, New Year's Eve)? |
| Data | How big is one item (a tweet, a photo, a video)? How long do we keep it? Can it be deleted or edited? |
| Latency | How fast must the main action feel? (Under 200 ms for a page; a few seconds for an upload is fine.) |
| Consistency | Is it OK if a new post appears a few seconds late for some users? Is it OK to show a slightly stale like count? Money and stock counts usually must be exact. |
| Availability | Is it worse to be down or to be wrong? (A feed should stay up; a bank transfer should rather fail than be wrong.) |
| Clients | Mobile, web, other services? |

**Example:** the prompt is "Design Instagram". After five minutes of questions you write:

| Kind | Requirement |
|---|---|
| Functional | Users can upload a photo with a caption. |
| Functional | Users can follow other users. |
| Functional | Users see a home feed of recent photos from people they follow, newest first. |
| Out of scope | Stories, direct messages, video, ads, search (say so out loud). |
| Non-functional | 500 million DAU, global. |
| Non-functional | The feed loads in under 200 ms at p99; uploads may take a few seconds. |
| Non-functional | Highly available; a new photo may appear in followers' feeds a few seconds late (eventual consistency is OK). |
| Non-functional | Photos are never lost once the upload succeeds (durability). |

Why this matters: every later decision points back here. "Eventual consistency is OK" lets you use caches and async fan-out. "Photos are never lost" means replicated object storage. "Feed under 200 ms" means precomputed feeds or heavy caching. Without the list, those choices look random.

**Functional vs non-functional, quick test:** if it's a verb the user does ("post", "follow", "search"), it's functional. If it's an adjective about the system ("fast", "available", "consistent", "durable", "cheap"), it's non-functional.

## 5. Step 2: Estimation basics: units and powers of two
> **In one line:** use powers of ten for speed (a thousand, a million, a billion), remember that 1 day ≈ 100,000 seconds, and write a unit next to every number.
>
> **Picture:** a cook who measures in cups, not milligrams: close enough for soup.

Computers count in powers of two (2^10 = 1,024), but for estimates the round power of ten is close enough. The program shows how close.

```java
public class Units {                                                            // powers of two vs powers of ten, and per-day to per-second
    public static void main(String[] args) {                                    // print both tables
        String[] names = {"KB, thousand", "MB, million", "GB, billion", "TB, trillion", "PB, quadrillion"}; // unit names
        for (int i = 1; i <= 5; i++) {                                          // 2^10 up to 2^50
            long two = 1L << (10 * i);                                          // the exact power of two
            long ten = (long) Math.pow(10, 3 * i);                              // the round power of ten
            System.out.printf("2^%d = %,d vs 10^%d (%s): %.1f%% bigger%n", 10 * i, two, 3 * i, names[i - 1], 100.0 * (two - ten) / ten); // how far apart
        }                                                                       // end powers
        long day = 24L * 60 * 60;                                               // seconds in one day
        System.out.printf("seconds per day = %,d (round it to 100,000)%n", day); // 86,400
        for (long perDay : new long[]{1_000_000L, 10_000_000L, 100_000_000L, 1_000_000_000L}) { // common daily volumes
            System.out.printf("%,d per day = %,.1f per second (quick way: %,d)%n", perDay, (double) perDay / day, perDay / 100_000); // exact vs quick
        }                                                                       // end volumes
    }                                                                           // end main
}                                                                               // end class
```

```text
2^10 = 1,024 vs 10^3 (KB, thousand): 2.4% bigger
2^20 = 1,048,576 vs 10^6 (MB, million): 4.9% bigger
2^30 = 1,073,741,824 vs 10^9 (GB, billion): 7.4% bigger
2^40 = 1,099,511,627,776 vs 10^12 (TB, trillion): 10.0% bigger
2^50 = 1,125,899,906,842,624 vs 10^15 (PB, quadrillion): 12.6% bigger
seconds per day = 86,400 (round it to 100,000)
1,000,000 per day = 11.6 per second (quick way: 10)
10,000,000 per day = 115.7 per second (quick way: 100)
100,000,000 per day = 1,157.4 per second (quick way: 1,000)
1,000,000,000 per day = 11,574.1 per second (quick way: 10,000)
```

What to remember:
- **The units ladder:** thousand (KB) → million (MB) → billion (GB) → trillion (TB) → quadrillion (PB). Each step is ×1,000.
- **Powers of two are only a little bigger** (2.4% at KB, 12.6% at PB). In an estimate that is noise; ignore it. (Strictly, 1,024 bytes is a KiB and 1,000 bytes is a KB. Cloud bills and disks use KB = 1,000; memory sizes use KiB. Interviews don't care.)
- **1 day ≈ 100,000 seconds** (really 86,400, so the quick answer is about 14% low). "1 million a day is about 12 a second" is worth memorising.
- **Handy sizes** (assumptions; say them out loud): a character of text 1 byte (ASCII) to 4 bytes (UTF-8 emoji), a tweet-sized text row about 300 bytes to 1 KB with metadata, a user row about 1 KB, a compressed photo about 200 KB to 2 MB, a minute of HD video about 50–100 MB.

## 6. Latency numbers every engineer should know
> **In one line:** memory is fast, SSD is slower, a network round trip in the same building is slower still, a disk seek is slow, and crossing an ocean is the slowest; design so the common path avoids the slow ones.
>
> **Picture:** fetching something from your desk drawer, the next room, the shop down the road, another town, and another country.

The classic table (~2012) is old, but the ratios still guide design. The program prints each line and how many times slower it is than reading main memory.

```java
public class Latency {                                                          // the classic latency table and its ratios
    public static void main(String[] args) {                                    // print the table
        String[] what = {"L1 cache reference", "Main memory reference", "Compress 1 KB (Zippy)", "Send 1 KB over 1 Gbps", "Read 4 KB randomly from SSD", "Read 1 MB sequentially from memory", "Round trip in the same datacenter", "Read 1 MB sequentially from SSD", "Disk seek", "Read 1 MB sequentially from disk", "Packet California-Netherlands-California"}; // operations
        double[] ns = {0.5, 100, 3_000, 10_000, 150_000, 250_000, 500_000, 1_000_000, 10_000_000, 20_000_000, 150_000_000}; // nanoseconds, from the gist
        for (int i = 0; i < what.length; i++) {                                 // each operation
            String human = ns[i] < 1_000 ? ns[i] + " ns" : ns[i] < 1_000_000 ? (ns[i] / 1_000) + " us" : (ns[i] / 1_000_000) + " ms"; // readable unit
            String ratio = ns[i] < 100 ? String.format("%.3f", ns[i] / 100) : String.format("%,.0f", ns[i] / 100); // keep small ratios visible
            System.out.printf("%-42s %10s  = %s x memory%n", what[i], human, ratio); // ratio to a memory read
        }                                                                       // end table
        System.out.printf("Memory reads in one datacenter round trip: %,.0f%n", 500_000 / 100.0); // why caching in-process beats a network call
        System.out.printf("Datacenter round trips in one cross-ocean round trip: %,.0f%n", 150_000_000 / 500_000.0); // why CDNs and nearby regions matter
        System.out.printf("Disk seeks per second (one disk, random reads): %,.0f%n", 1e9 / 10_000_000); // why random disk reads are a bottleneck
    }                                                                           // end main
}                                                                               // end class
```

```text
L1 cache reference                             0.5 ns  = 0.005 x memory
Main memory reference                        100.0 ns  = 1 x memory
Compress 1 KB (Zippy)                          3.0 us  = 30 x memory
Send 1 KB over 1 Gbps                         10.0 us  = 100 x memory
Read 4 KB randomly from SSD                  150.0 us  = 1,500 x memory
Read 1 MB sequentially from memory           250.0 us  = 2,500 x memory
Round trip in the same datacenter            500.0 us  = 5,000 x memory
Read 1 MB sequentially from SSD                1.0 ms  = 10,000 x memory
Disk seek                                     10.0 ms  = 100,000 x memory
Read 1 MB sequentially from disk              20.0 ms  = 200,000 x memory
Packet California-Netherlands-California     150.0 ms  = 1,500,000 x memory
Memory reads in one datacenter round trip: 5,000
Datacenter round trips in one cross-ocean round trip: 300
Disk seeks per second (one disk, random reads): 100
```

What the numbers mean for design:
- **A network call to a cache (Redis) in the same datacenter costs about one round trip (~0.5 ms)**; a database query adds disk or index work on top. That is why "read from cache" turns a 5–20 ms read into ~1 ms.
- **Crossing an ocean costs ~150 ms per round trip**, and a fresh HTTPS connection needs several round trips. That is why you put static files on a CDN close to users and run services in several regions.
- **A spinning disk does about 100 random reads per second.** Any design that needs one random disk read per request needs caching, SSDs or many disks.
- **Sequential is much faster than random:** reading 1 MB sequentially from disk takes 20 ms, the same as two random seeks. That is why logs, Kafka and LSM-tree databases write sequentially.
- **Compression is cheap compared with the network:** compressing 1 KB (3 µs) costs less than sending it (10 µs at 1 Gbps), so compressing large responses usually pays.

## 7. Estimating traffic: from users to requests per second
> **In one line:** requests per second = daily users × actions per user per day ÷ 86,400, then multiply by a peak factor, and do reads and writes separately.
>
> **Picture:** counting how many customers a shop gets per minute from how many come per day, then planning for the Saturday rush.

The method:
1. **DAU** (given or assumed).
2. **Actions per user per day**, separately for writes (post, upload) and reads (view feed, open a page).
3. **Average QPS** = DAU × actions ÷ 86,400.
4. **Peak QPS** = average × peak factor. If nobody gives you one, assume **2× to 3×** for a normal daily curve, more for events (a ticket sale can be 100×).
5. **Read:write ratio** = read QPS ÷ write QPS. It tells you whether to optimise for reads (caches, replicas) or writes (partitioning, queues).

```java
public class Qps {                                                              // daily users to requests per second
    static void estimate(String name, long dau, double writesPerUser, double readsPerUser, double peak) { // one product
        double day = 86_400;                                                    // seconds per day
        double w = dau * writesPerUser / day, r = dau * readsPerUser / day;     // average writes and reads per second
        System.out.printf("%s: writes avg %,.0f/s peak %,.0f/s | reads avg %,.0f/s peak %,.0f/s | read:write = %.0f:1%n", name, w, w * peak, r, r * peak, r / w); // summary
    }                                                                           // end estimate

    public static void main(String[] args) {                                    // three products
        estimate("Photo app (10M DAU)", 10_000_000L, 2, 100, 3);               // 2 posts and 100 photo views per user per day
        estimate("Chat app (50M DAU)", 50_000_000L, 40, 40, 2);                // every message written once and read about once
        estimate("URL shortener (100M new links/day)", 100_000_000L, 1, 10, 3); // treat each new link as one 'user action'; 10 clicks per link
    }                                                                           // end main
}                                                                               // end class
```

```text
Photo app (10M DAU): writes avg 231/s peak 694/s | reads avg 11,574/s peak 34,722/s | read:write = 50:1
Chat app (50M DAU): writes avg 23,148/s peak 46,296/s | reads avg 23,148/s peak 46,296/s | read:write = 1:1
URL shortener (100M new links/day): writes avg 1,157/s peak 3,472/s | reads avg 11,574/s peak 34,722/s | read:write = 10:1
```

**Dry run: the photo app** (10M DAU, 2 uploads and 100 views per user per day, peak ×3):

| Step | Working | Result |
|---|---|---|
| Uploads per day | 10,000,000 × 2 | 20,000,000 |
| Average write QPS | 20,000,000 ÷ 86,400 | ≈ 231/s |
| Peak write QPS | 231 × 3 | ≈ 694/s |
| Views per day | 10,000,000 × 100 | 1,000,000,000 |
| Average read QPS | 1,000,000,000 ÷ 86,400 | ≈ 11,574/s |
| Peak read QPS | 11,574 × 3 | ≈ 34,722/s |
| Read:write | 11,574 ÷ 231 | 50:1, read-heavy, so caches and a CDN pay off |

Quick mental version: 1 billion views ÷ 100,000 s = 10,000/s; peak ×3 = 30,000/s. Close enough to make the same decisions.

What the numbers decide:
- **Under ~1,000 writes/s:** one well-tuned relational primary can usually keep up (an assumption that depends on the work per write; say it out loud).
- **Tens of thousands of reads/s:** don't send them all to one database; use caching and read replicas.
- **Hundreds of thousands of writes/s:** you need partitioning (sharding) or a write-optimised store (Day 4).

## 8. Estimating storage
> **In one line:** storage = new items per day × size per item × days kept × copies, and you estimate small rows and big files separately because they live in different places.
>
> **Picture:** working out how many shelves a library needs: books per year × thickness × years, then doubled for the backup library.

The method:
1. **Items per day** (from the write QPS step).
2. **Size per item**, split into **metadata** (a row: ids, text, timestamps; bytes to a few KB) and **blobs** (photos, videos, files: KB to GB). Metadata goes to a database; blobs go to object storage (like Amazon S3) and are served through a CDN.
3. **Retention:** how long you keep it (forever usually means "plan for 5 or 10 years").
4. **Copies:** databases usually keep 3 replicas; object storage often uses erasure coding (about 1.5× raw size instead of 3×). If unsure, say "×3 for replication" and move on.

```java
public class Storage {                                                          // items per day to total storage
    static String human(double bytes) {                                         // print bytes with decimal units
        String[] u = {"B", "KB", "MB", "GB", "TB", "PB", "EB"};                 // each step is x1,000
        int i = 0;                                                              // unit index
        while (bytes >= 1000 && i < u.length - 1) { bytes /= 1000; i++; }       // climb the ladder
        return String.format("%.1f %s", bytes, u[i]);                           // one decimal
    }                                                                           // end human

    static void estimate(String name, double perDay, double bytesEach, int years, int copies) { // one kind of data
        double day = perDay * bytesEach, raw = day * 365 * years;               // per day, then over the retention period
        System.out.printf("%-30s %s/day, %s in %d years, %s with x%d copies%n", name, human(day), human(raw), years, human(raw * copies), copies); // summary
    }                                                                           // end estimate

    public static void main(String[] args) {                                    // the photo app and a URL shortener
        estimate("Photo metadata (1 KB rows)", 20_000_000, 1_000, 5, 3);      // 20M uploads a day
        estimate("Photo files (500 KB each)", 20_000_000, 500_000, 5, 3);     // the blobs dominate
        estimate("Short links (500 B rows)", 100_000_000, 500, 5, 3);         // 100M new links a day
    }                                                                           // end main
}                                                                               // end class
```

```text
Photo metadata (1 KB rows)     20.0 GB/day, 36.5 TB in 5 years, 109.5 TB with x3 copies
Photo files (500 KB each)      10.0 TB/day, 18.3 PB in 5 years, 54.8 PB with x3 copies
Short links (500 B rows)       50.0 GB/day, 91.3 TB in 5 years, 273.8 TB with x3 copies
```

What the numbers decide:
- **Photo metadata: ~110 TB in 5 years with copies.** Too big for one database server's disk to be comfortable, so plan to **shard** by user id (Day 4), or use a database built to spread data across machines.
- **Photo files: tens of petabytes.** Only object storage (S3, GCS, Azure Blob) is sensible; never put blobs in a relational database.
- **Short links: ~270 TB with copies.** Small rows, but 180 billion of them in 5 years; a sharded key-value store fits.
- The blob number is ~500× the metadata number. In most media products, **storage cost is the blobs**; in most social products, **request load is the metadata**.

## 9. Estimating bandwidth and the number of servers
> **In one line:** bandwidth = peak requests per second × bytes per request; servers = peak requests per second ÷ (what one server handles × a target utilisation), rounded up, plus a spare.
>
> **Picture:** a motorway: lanes needed = cars per hour at rush hour ÷ cars one lane carries, and you never plan to run every lane at 100%.

- **Ingress** (data coming in) is driven by uploads; **egress** (data going out) by reads. Egress is usually much larger and costs money, which is why big files go through a CDN.
- Convert bytes per second to bits per second (×8) when comparing with network links (a server's network card is often 10 or 25 Gbps).
- **Servers:** take an *assumed* capacity per server (for example "a stateless API server handles about 1,000 simple requests per second"; say this is an assumption), plan for **60–70% utilisation** so spikes and slow requests have room, round up, then add at least one spare so losing a server (or deploying) doesn't overload the rest (**N+1**).

```java
public class Servers {                                                          // bandwidth and server count
    public static void main(String[] args) {                                    // the photo app at peak
        double peakUploads = 694, uploadBytes = 500_000;                        // peak writes per second, bytes per photo
        double peakViews = 34_722, viewBytes = 200_000;                         // peak reads per second, bytes per feed image
        double in = peakUploads * uploadBytes, out = peakViews * viewBytes;     // bytes per second each way
        System.out.printf("ingress %.0f MB/s = %.1f Gbps%n", in / 1e6, in * 8 / 1e9); // uploads
        System.out.printf("egress  %.0f MB/s = %.1f Gbps%n", out / 1e6, out * 8 / 1e9); // downloads: CDN territory
        double perServer = 1_000, target = 0.7;                                 // assumption: 1,000 req/s per API server, run at 70%
        int servers = (int) Math.ceil(peakViews / (perServer * target));        // enough servers at the target load
        System.out.printf("API servers: ceil(%,.0f / (%,.0f x %.1f)) = %d, plus 1 spare = %d%n", peakViews, perServer, target, servers, servers + 1); // N+1
        System.out.printf("one server down: the other %d run at %.0f%% (target %.0f%%)%n", servers, 100 * peakViews / (servers * perServer), target * 100); // the check
    }                                                                           // end main
}                                                                               // end class
```

```text
ingress 347 MB/s = 2.8 Gbps
egress  6944 MB/s = 55.6 Gbps
API servers: ceil(34,722 / (1,000 x 0.7)) = 50, plus 1 spare = 51
one server down: the other 50 run at 69% (target 70%)
```

What the numbers decide:
- **~56 Gbps of image egress at peak** is far beyond a few servers' network cards and expensive from one region. A CDN serves most of it from caches near users; the origin only sees cache misses.
- **About 50 API servers at peak.** Stateless servers behind a load balancer (Day 2) scale by adding more; autoscaling handles the daily curve.
- The last line is the honest check: with one server gone, the rest are still at about 69% of capacity, under the 70% target. Plan the spare, then check it.

## 10. Estimating cache memory
> **In one line:** a small fraction of items gets most of the reads (the 80/20 rule), so cache that hot fraction: memory ≈ hot items × size per item.
>
> **Picture:** a corner shop keeps the 20 most popular products by the till and the rest in the stockroom.

Usage is very uneven: a few photos, links or products get most of the views. A common interview rule of thumb is "**cache 20% of a day's reads**". It overestimates (many of those reads hit the same item), which is fine: it gives an upper bound.

```java
public class CacheSize {                                                        // memory needed for the hot set
    static void estimate(String name, double readsPerDay, double hotShare, double bytesEach) { // one cache
        double bytes = readsPerDay * hotShare * bytesEach;                      // hot reads times entry size
        System.out.printf("%-34s %.0f GB; at 64 GB usable per cache node: %d node(s) (plus replicas)%n", name, bytes / 1e9, (int) Math.ceil(bytes / 64e9)); // nodes needed
    }                                                                           // end estimate

    public static void main(String[] args) {                                    // three caches
        estimate("Short links: 1B clicks, 20%, 500 B", 1e9, 0.2, 500);          // classic URL shortener
        estimate("Feed entries: 4B reads, 20%, 1 KB", 4e9, 0.2, 1_000);         // a social feed's hot posts
        estimate("Sessions: 10M users, 100%, 2 KB", 10e6, 1.0, 2_000);          // every active session, not a hot share
    }                                                                           // end main
}                                                                               // end class
```

```text
Short links: 1B clicks, 20%, 500 B 100 GB; at 64 GB usable per cache node: 2 node(s) (plus replicas)
Feed entries: 4B reads, 20%, 1 KB  800 GB; at 64 GB usable per cache node: 13 node(s) (plus replicas)
Sessions: 10M users, 100%, 2 KB    20 GB; at 64 GB usable per cache node: 1 node(s) (plus replicas)
```

What the numbers decide: 100 GB to 800 GB fits in a handful of cache nodes (an assumption: 64 GB usable per node). If the answer were 50 TB, you'd rethink: cache only ids instead of full objects, cache fewer days, or accept more misses.

## 11. A complete worked estimate: a Twitter-like service
> **In one line:** the whole estimate in one go, each number followed by the decision it drives, in about five minutes.
>
> **Picture:** a quick budget for a wedding: guests, food per guest, venue size, and what each number rules out.

**Assumptions** (say them, write them, ask if they sound right): 200 million DAU; each user posts 2 tweets and loads the home timeline 20 times a day; peak is 3× average; a tweet row is about 300 bytes; 10% of tweets carry a 1 MB photo; a timeline page shows 20 tweets; keep everything 5 years with 3 copies; an API server handles 1,000 requests per second at 70% target utilisation.

```java
public class TwitterEstimate {                                                  // the whole estimate with decisions
    public static void main(String[] args) {                                    // step by step
        double dau = 200e6, day = 86_400, peak = 3;                             // users, seconds per day, peak factor
        double tweets = dau * 2, wQps = tweets / day;                           // writes
        double loads = dau * 20, rQps = loads / day;                            // timeline reads
        System.out.printf("1. tweets/day %,.0f -> write QPS avg %,.0f, peak %,.0f%n", tweets, wQps, wQps * peak); // writes
        System.out.printf("2. timeline loads/day %,.0f -> read QPS avg %,.0f, peak %,.0f (read:write %.0f:1)%n", loads, rQps, rQps * peak, rQps / wQps); // reads
        double text = tweets * 300;                                             // bytes of tweet rows per day
        System.out.printf("3. tweet rows %.0f GB/day -> %.0f TB in 5 years x3 copies%n", text / 1e9, text * 365 * 5 * 3 / 1e12); // metadata
        double media = tweets * 0.10 * 1e6;                                     // bytes of photos per day
        System.out.printf("4. media %.0f TB/day -> %.0f PB in 5 years (before copies)%n", media / 1e12, media * 365 * 5 / 1e15); // blobs
        double egress = rQps * peak * 20 * 300;                                 // timeline text bytes per second at peak
        System.out.printf("5. timeline text egress at peak %.0f MB/s = %.1f Gbps (media goes through the CDN)%n", egress / 1e6, egress * 8 / 1e9); // bandwidth
        int servers = (int) Math.ceil(rQps * peak / (1_000 * 0.7));             // API servers for reads
        System.out.printf("6. API servers for timeline reads: %d (+1 spare)%n", servers); // fleet size
        System.out.printf("7. cache one day of tweet rows: %.0f GB -> fits in RAM on a few nodes%n", text / 1e9); // hot set
    }                                                                           // end main
}                                                                               // end class
```

```text
1. tweets/day 400,000,000 -> write QPS avg 4,630, peak 13,889
2. timeline loads/day 4,000,000,000 -> read QPS avg 46,296, peak 138,889 (read:write 10:1)
3. tweet rows 120 GB/day -> 657 TB in 5 years x3 copies
4. media 40 TB/day -> 73 PB in 5 years (before copies)
5. timeline text egress at peak 833 MB/s = 6.7 Gbps (media goes through the CDN)
6. API servers for timeline reads: 199 (+1 spare)
7. cache one day of tweet rows: 120 GB -> fits in RAM on a few nodes
```

**The decisions, in the order you'd say them:**

| Number | Decision it drives |
|---|---|
| ~14,000 writes/s at peak | More than one comfortable relational primary for writes, so shard tweets by tweet id or user id, or use a distributed database. |
| ~139,000 reads/s at peak, read:write 10:1 | Never compute timelines from scratch per read; precompute timelines (fan-out on write, Day 13) and cache them. |
| ~660 TB of tweet rows | Spread across many machines (sharding); old tweets could move to cheaper storage. |
| ~40 TB of media a day | Object storage plus a CDN; the database stores only the media's URL. |
| ~6.7 Gbps of timeline text | Fine for a fleet of servers; compress responses. |
| ~200 API servers | Stateless services behind load balancers, autoscaled. |
| ~120 GB hot tweets | Fits in a cache cluster; cache tweets by id and timelines by user id. |

## 12. Error bars: how guesses multiply, and which question to ask
> **In one line:** every assumption is a range, ranges multiply, so find the assumption with the widest range and ask about that one first.
>
> **Picture:** three wobbly table legs: the table wobbles most because of the wobbliest leg, so fix that one first.

An estimate is a product of guesses. If each guess could be 4× off, three of them together could be 64× off. That sounds bad, but it tells you something useful: the answer's middle is the product of each range's middle (on a log scale, the **geometric mean** √(low × high)), and the widest range dominates.

```java
public class ErrorBars {                                                        // interval arithmetic for an estimate
    public static void main(String[] args) {                                    // storage per day = users x posts x size
        String[] name = {"DAU", "posts per user per day", "bytes per post"};    // the three guesses
        double[] lo = {2e6, 1, 500}, hi = {50e6, 4, 2_000};                     // low and high for each
        double low = 1, high = 1, mid = 1, totalLog = 0;                        // running products
        for (int i = 0; i < 3; i++) {                                           // multiply the ranges
            low *= lo[i]; high *= hi[i]; mid *= Math.sqrt(lo[i] * hi[i]);       // ends and geometric middle
            totalLog += Math.log(hi[i] / lo[i]);                                // width on a log scale
        }                                                                       // end multiply
        System.out.printf("storage per day: low %.0f GB, middle %.0f GB, high %.0f GB (x%.0f range)%n", low / 1e9, mid / 1e9, high / 1e9, high / low); // the spread
        for (int i = 0; i < 3; i++) {                                           // which guess matters most
            System.out.printf("  %-24s x%-4.0f range -> %.0f%% of the uncertainty%n", name[i], hi[i] / lo[i], 100 * Math.log(hi[i] / lo[i]) / totalLog); // share on a log scale
        }                                                                       // end shares
    }                                                                           // end main
}                                                                               // end class
```

```text
storage per day: low 1 GB, middle 20 GB, high 400 GB (x400 range)
  DAU                      x25   range -> 54% of the uncertainty
  posts per user per day   x4    range -> 23% of the uncertainty
  bytes per post           x4    range -> 23% of the uncertainty
```

Lessons:
- **The middle is about 20 GB a day**, and the truth is very likely between 1 GB and 400 GB. Either way the design is the same (one database for a while, then shard), so the estimate did its job.
- **DAU causes more than half the uncertainty**, so "How many daily users should I design for?" is the best first question. Asking about post size first would barely help.
- When the range of answers spans a design boundary (for example "fits on one machine" vs "needs sharding"), say so: "If it's 2 million users we can start with one database; at 50 million we'd shard from day one. Which should I design for?"

## 13. Steps 3 and 4: the API and the data model
> **In one line:** write the 3–5 calls that cover the functional requirements, then the 2–4 tables or objects they read and write, with their keys and the access pattern that picks the database.
>
> **Picture:** a restaurant's menu (the API) and its pantry shelves (the data model): the menu decides what the shelves must hold and how fast you must reach it.

**API:** one line per functional requirement, REST style is fine (gRPC or GraphQL only if it matters). Include inputs, outputs and the important details: paging, idempotency keys for writes that might be retried, and auth.

```text
POST /v1/photos            {caption, image upload id}   -> 201 {photoId, url}   (Idempotency-Key header)
POST /v1/users/{id}/follow                               -> 204
GET  /v1/feed?cursor=...&limit=20                        -> 200 {items[], nextCursor}
```

**Data model:** for each table say the primary key and the main query.

| Table | Key | Main query | Database type and why |
|---|---|---|---|
| users | user_id | get by id | relational: small, needs uniqueness (username, email) |
| photos | photo_id (time-sortable id) | get by id; list by user newest first | sharded relational or wide-column, partitioned by user_id |
| follows | (follower_id, followee_id) | who does X follow? who follows X? | two copies keyed each way, or a graph-friendly key-value store |
| feeds | user_id → list of photo_ids | read a user's feed | cache (Redis lists) rebuilt from photos and follows |
| photo files | object key | get bytes | object storage + CDN, never the database |

Rules of thumb for picking a database (more on Day 4):
- **Relational (PostgreSQL, MySQL):** relationships, transactions, unique constraints, ad-hoc queries; the safe default.
- **Key-value (Redis, DynamoDB):** get/put by key at huge scale; caches, sessions, counters.
- **Wide-column (Cassandra, Bigtable):** huge write volume, queries known in advance (by partition key, sorted by time).
- **Document (MongoDB):** flexible nested records read as a whole.
- **Search index (Elasticsearch, OpenSearch):** full-text search and filters, fed from the main database.
- **Object storage (S3):** large files.

## 14. Step 5: the high-level design, and the standard building blocks
> **In one line:** connect a small set of standard boxes, then walk one write and one read through them, naming what each box does.
>
> **Picture:** a city map with the same kinds of buildings everywhere: post office, warehouse, shops, roads; you only choose where to put them.

```text
 client (app / browser)
   |  DNS: name -> nearest region
   v
 CDN (static files, images) ----miss----> object storage (S3)
   |
   v
 load balancer --> API servers (stateless, many) --> cache (Redis)
                         |                              |
                         |                         miss v
                         |---------------------> database (primary + replicas, sharded)
                         |
                         +--> message queue (Kafka) --> workers (fan-out, thumbnails, notifications)
```

| Block | What it does | Day |
|---|---|---|
| DNS | Turns a name into an IP; can send users to the nearest region. | 2 |
| CDN | Serves static files and media from servers near users. | 3 |
| Load balancer | Spreads requests over servers, removes dead ones. | 2 |
| Stateless API servers | Run the business logic; any server can handle any request, so add more to scale. | 2 |
| Cache | Keeps hot data in memory; cuts latency and database load. | 3 |
| Database | The source of truth; replicated for safety and reads, sharded for size. | 4 |
| Message queue / log | Decouples slow work from the request; absorbs spikes. | 6 |
| Workers | Process queued work in the background. | 6 |
| Object storage | Stores large files durably and cheaply. | 15 |
| Rate limiter, API gateway | Protect services; auth, routing, quotas. | 7, 8 |
| Monitoring | Metrics, logs, traces, alerts. | 9 |

**Walk two requests through it** (this is where you show the design works):
- *Upload:* the client asks the API for an upload URL → uploads the photo straight to object storage → tells the API "done" → the API writes the photo row to the database → puts a "new photo" event on the queue → workers make thumbnails and push the photo id into followers' cached feeds.
- *Read the feed:* the client calls `GET /feed` → the load balancer picks any API server → the server reads the feed list from the cache (hit, ~1 ms) → fetches photo details by id (cache, then database on a miss) → returns ids and CDN URLs → the client loads images from the CDN.

## 15. Steps 6 and 7: deep dives, trade-offs and the wrap-up
> **In one line:** go deep on the two or three hardest parts with real mechanisms, say what each choice costs, and finish by naming the bottlenecks and what you'd improve.
>
> **Picture:** a car inspection: after the quick look at the whole car, the mechanic lifts it up and checks the brakes and the engine in detail.

**Choosing deep dives:** pick the part that is unique to this product (the feed for Instagram, ID generation for a URL shortener, ordering for chat, exactly-once for payments) or the part the numbers say will break first. If the interviewer points somewhere, go there.

**Saying a trade-off well** has three parts: *what we chose*, *what we gain*, *what we pay*. Example: "We fan out on write: each new post is pushed into followers' feeds. We gain fast feed reads, which matter because reads are 50× writes. We pay with write amplification for users with millions of followers, so for those we switch to fan-out on read."

**Common trade-offs you'll name again and again:**

| Choice | You gain | You pay |
|---|---|---|
| Cache | Speed, less database load | Staleness, invalidation bugs, more parts |
| Replicas | Read capacity, availability | Replication lag (stale reads) |
| Sharding | Write capacity, storage | Cross-shard queries and transactions get hard |
| Async (queue) | Fast responses, spike absorption | Eventual consistency, retries and duplicates |
| Strong consistency | Correctness | Higher latency, lower availability during partitions |
| Denormalisation | Fast reads | Duplicate data to keep in sync |
| SQL | Transactions, flexible queries | Harder to scale writes horizontally |
| NoSQL | Easy horizontal scale | Fewer guarantees, queries fixed by the key design |

**The wrap-up** (last 3–5 minutes): name the **bottlenecks** (the hottest shard, the celebrity user, the single primary), the **failure modes** (cache down, a region down, the queue backing up) and what handles them, and **what you'd do next** (monitoring, multi-region, cost). This shows judgement, and interviewers remember the ending.

**What interviewers usually score** (the exact rubric differs by company; these themes are common):

| Area | Strong signal |
|---|---|
| Problem exploration | Clarifies requirements and scope before designing. |
| Design | A working end-to-end design; every box has a reason. |
| Depth | Real mechanisms in the deep dives (how a cache is invalidated, how a shard key is chosen). |
| Trade-offs | Names alternatives and their costs; decisions follow from requirements and numbers. |
| Communication | Talks through choices, checks in, uses the whiteboard clearly, manages time. |

## 16. How it works inside: numbers that carry their units
> **In one line:** most estimation mistakes are unit mistakes (per day vs per second, bytes vs bits, a rate added to a total), so let the units cancel and refuse to add different units.
>
> **Picture:** a chemistry teacher who makes you write "grams" and "litres" on every line, so a wrong formula shows up as nonsense units.

This small class does what you should do on paper: multiply values, add up unit powers, cancel them, and refuse to add a rate to a total.

```java
import java.util.*;                                                             // TreeMap keeps unit names sorted

public class Qty {                                                              // a number that carries its units
    final double v; final TreeMap<String, Integer> u;                           // value and unit powers, e.g. {bytes=1, day=-1}
    Qty(double v, TreeMap<String, Integer> u) { this.v = v; this.u = u; }      // plain constructor

    static Qty of(double v, String... units) {                                  // "bytes" multiplies, "/day" divides
        TreeMap<String, Integer> m = new TreeMap<>();                           // unit powers
        for (String s : units) m.merge(s.replace("/", ""), s.startsWith("/") ? -1 : 1, Integer::sum); // add each unit's power
        m.values().removeIf(p -> p == 0);                                       // tidy up
        return new Qty(v, m);                                                   // done
    }                                                                           // end of

    Qty times(Qty o) {                                                          // multiply values, add powers
        TreeMap<String, Integer> m = new TreeMap<>(u);                          // copy our units
        o.u.forEach((k, p) -> m.merge(k, p, Integer::sum));                     // add the other's powers
        m.values().removeIf(p -> p == 0);                                       // units that cancel disappear
        return new Qty(v * o.v, m);                                             // the product
    }                                                                           // end times

    Qty plus(Qty o) {                                                           // only the same units can be added
        if (!u.equals(o.u)) throw new IllegalArgumentException("cannot add " + this + " and " + o); // the unit check
        return new Qty(v + o.v, u);                                             // the sum
    }                                                                           // end plus

    public String toString() {                                                  // like "20,000 bytes/day"
        StringBuilder top = new StringBuilder(), bottom = new StringBuilder();  // numerator and denominator
        u.forEach((k, p) -> { StringBuilder b = p > 0 ? top : bottom; for (int i = 0; i < Math.abs(p); i++) b.append(b.length() > 0 ? "*" : "").append(k); }); // write each unit
        return String.format("%,.0f %s%s", v, top.length() > 0 ? top : "1", bottom.length() > 0 ? "/" + bottom : ""); // value and units
    }                                                                           // end toString

    public static void main(String[] args) {                                    // a storage estimate with units
        Qty users = Qty.of(10e6, "users");                                      // 10 million users
        Qty posts = Qty.of(2, "posts", "/users", "/day");                       // 2 posts per user per day
        Qty size = Qty.of(1_000, "bytes", "/posts");                            // 1 KB per post
        Qty perDay = users.times(posts).times(size);                            // users cancel, posts cancel
        System.out.println("per day: " + perDay);                               // bytes/day
        System.out.println("5 years: " + perDay.times(Qty.of(365 * 5, "day"))); // day cancels: bytes
        System.out.println("per second: " + perDay.times(Qty.of(1 / 86_400.0, "day", "/s"))); // 1 day = 86,400 s
        try { perDay.plus(Qty.of(5e9, "bytes")); }                              // adding a rate to a total: a classic slip
        catch (IllegalArgumentException e) { System.out.println("caught: " + e.getMessage()); } // the unit check fires
    }                                                                           // end main
}                                                                               // end class
```

```text
per day: 20,000,000,000 bytes/day
5 years: 36,500,000,000,000 bytes
per second: 231,481 bytes/s
caught: cannot add 20,000,000,000 bytes/day and 5,000,000,000 bytes
```

**Dry run of the units** for `users × posts × size`:

| Step | Value | Unit powers | Printed unit |
|---|---|---|---|
| users | 10,000,000 | users¹ | users |
| × posts | 20,000,000 | users¹ posts¹ users⁻¹ day⁻¹ → posts¹ day⁻¹ | posts/day |
| × size | 20,000,000,000 | posts¹ day⁻¹ bytes¹ posts⁻¹ → bytes¹ day⁻¹ | bytes/day |
| × 1,825 days | 36,500,000,000,000 | bytes¹ day⁻¹ day¹ → bytes¹ | bytes |

On paper, do the same: write the units next to each number and cross them out. If you end up with "bytes·day" when you wanted bytes, you multiplied where you should have divided.

## 17. Common mistakes
> **In one line:** the slips that cost points: designing before asking, numbers that drive nothing, and buzzwords without mechanisms.
>
> **Picture:** a list of potholes on your route to work, so you steer around them.

1. **Drawing before asking.** Five minutes of questions save you from designing the wrong system.
2. **Estimating everything.** Only estimate numbers that change a decision. "Bandwidth is 2 Gbps" is useless unless you say what it decides (a CDN or not).
3. **Forgetting the peak.** Average QPS hides the Monday 9 AM spike; size for the peak.
4. **Mixing units:** per day vs per second (×86,400), bytes vs bits (×8), KB vs MB (×1,000), monthly vs daily users.
5. **False precision.** "11,574.07 QPS" sounds silly; "about 12,000" is better.
6. **Putting blobs in the database.** Photos and videos go to object storage; the database keeps the URL.
7. **One database for everything forever.** Say when it stops being enough (writes, storage or reads) and what you do then.
8. **Buzzwords without mechanisms.** "We'll use Kafka" is weak; "a Kafka topic partitioned by user id, so one user's events stay in order" is strong.
9. **Over-engineering for day one.** Starting with 15 microservices for 1,000 users. Start simple, then scale on purpose.
10. **Ignoring failure.** Every box can die. Say what happens when the cache, a database replica or a whole region is down.
11. **Silence.** Long pauses look like being stuck; think out loud.
12. **Not checking in.** The interviewer may want a deep dive somewhere else; ask.
13. **Running out of time** before the deep dive, by spending 20 minutes on requirements and estimates.

## 18. Every-corner checklist
> **In one line:** tick every box before you say "that's my design".
>
> **Picture:** a pilot's pre-flight checklist: boring, quick and it catches the one thing you forgot.

- [ ] Functional requirements written (3–5), and what's out of scope said out loud.
- [ ] Non-functional requirements written: scale (DAU), latency target, availability, consistency, durability.
- [ ] Read/write ratio stated.
- [ ] Average and **peak** QPS for reads and writes.
- [ ] Storage split into metadata and blobs, with retention and copies.
- [ ] Bandwidth (egress especially) and whether it needs a CDN.
- [ ] Server count with an assumed per-server capacity, a target utilisation and N+1.
- [ ] Cache size from a hot-set fraction.
- [ ] Each number followed by the decision it drives.
- [ ] Units written on every number; per day vs per second checked.
- [ ] API: the main calls, paging, idempotency keys for retried writes, auth.
- [ ] Data model: primary keys, main queries, the database type with a reason.
- [ ] High-level diagram; one write and one read walked through it.
- [ ] Two or three deep dives on the hardest or most unique parts.
- [ ] Trade-offs said as "chose, gain, pay".
- [ ] Bottlenecks, failure modes and what you'd do next.
- [ ] Checked in with the interviewer after each step; watched the clock.

## 19. Interview questions with answers
> **In one line:** the questions about the interview itself and about estimation, with short answers you can say out loud.
>
> **Picture:** flashcards on the bus before the interview.

1. **What is the first thing you do in a system design interview?** Clarify requirements: ask about users, scale, core features, and non-functional needs (latency, availability, consistency), then write down a short list and confirm it.
2. **Why estimate at all?** To make decisions with numbers: whether one database is enough, whether you need a cache, a CDN, sharding or a queue. An estimate that drives no decision is wasted time.
3. **How do you get QPS from DAU?** DAU × actions per user per day ÷ 86,400 (≈ 100,000), then × a peak factor (2–3× normally). Do reads and writes separately.
4. **How many seconds are in a day, and what's the quick rule?** 86,400; use 100,000 for speed. 1 million per day ≈ 12 per second.
5. **How do you estimate storage?** Items per day × size × retention days × copies, with metadata and blobs separately (database vs object storage).
6. **How do you estimate the number of servers?** Peak QPS ÷ (assumed capacity per server × target utilisation, e.g. 70%), rounded up, plus at least one spare (N+1). Say the capacity is an assumption.
7. **How do you size a cache?** Use the 80/20 rule: cache roughly 20% of a day's reads × entry size, which is an upper bound. Then count nodes from usable memory per node.
8. **Why are latency numbers useful?** They show what to avoid on the hot path: memory ≈ 100 ns, a datacenter round trip ≈ 0.5 ms, a disk seek ≈ 10 ms, a cross-ocean round trip ≈ 150 ms. They justify caches, CDNs, sequential writes and regions.
9. **What's the difference between functional and non-functional requirements?** Functional: what users can do (post, follow). Non-functional: how well the system behaves (fast, available, durable, consistent, scalable).
10. **What if the interviewer gives no numbers?** Propose reasonable ones and ask: "I'll assume 10 million DAU; does that sound right?" Never stall waiting for numbers.
11. **How accurate does an estimate have to be?** Within a factor of about 10 is enough, because design choices change at orders of magnitude, not at 20%.
12. **How do you choose what to deep-dive into?** The part unique to this product, the part the numbers say breaks first, or wherever the interviewer points.
13. **How do you end the interview?** Summarise the design in a few sentences, then name bottlenecks, failure modes and next steps (monitoring, multi-region, cost).
14. **What's a good way to state a trade-off?** "We chose X; we gain Y; we pay Z, and here's how we limit Z."

## 20. Scenario-based questions
> **In one line:** real moments from interviews and planning meetings, each with what to do and why.
>
> **Picture:** a flight simulator: practise the engine fire on the ground, not in the air.

1. **The prompt is just "Design YouTube" and the interviewer goes quiet.** Don't start drawing. Ask 4–5 questions (DAU, upload vs watch features, video length, global?, latency targets), propose the core features (upload, watch, maybe search), say what's out of scope (comments, recommendations), and confirm. The silence is a test of whether you clarify.
2. **You're 20 minutes in and still estimating.** Stop and say so: "I'll keep the remaining numbers rough so we have time for the design." Jump to the API and the diagram. A finished design with rough numbers beats perfect numbers and no design.
3. **Your QPS comes out as 11,574,074 per second for a 10M-DAU app.** That's a unit slip (you probably forgot to divide by 86,400, or used per-hour as per-second). Sanity-check: 10M users can't make more than a few thousand requests per second on average unless each makes hundreds of thousands a day. Recompute with units written down.
4. **The interviewer says "Don't worry about scale, just make it work."** Then design the simple version (one server, one database), explain it clearly, and add a short "if it grows" note at the end. Don't fight the brief with a 20-box design.
5. **The interviewer says "Your design uses a single PostgreSQL; won't that fall over?"** Answer with numbers: "Writes are about 700/s at peak, which one primary can handle; reads are 35,000/s, which is why reads go through the cache and two replicas. At 10× growth I'd shard by user id." Numbers turn a challenge into a strength.
6. **A product manager asks: "Can our one server handle Black Friday?"** Estimate: last year's peak requests per second × expected growth × safety margin, against the server's measured capacity at 70% utilisation (from a load test, not a guess). If it doesn't fit, options: scale out behind a load balancer, cache the hottest pages, queue the slow work, rate-limit non-critical traffic.
7. **Two estimates disagree by 50×.** Find the widest assumption (usually DAU or actions per user) and settle it first. If both answers lead to the same design, move on; if they cross a design boundary, ask which one to design for.
8. **The interviewer asks for an exact number you don't know (for example "how many IOPS does an SSD do?").** Give a rough range and say how you'd verify: "Tens of thousands to hundreds of thousands of random reads per second for a modern SSD; I'd check the spec sheet or measure with a benchmark." Honesty plus a range beats a made-up exact figure.
9. **You realise halfway through that your data model can't answer one of the required queries.** Say so and fix it openly: "I notice 'who follows X' would need a full scan; I'll add a second table keyed by followee." Catching your own mistake is a positive signal.
10. **The interviewer keeps asking "what if it fails?"** They want failure thinking. For each box: what happens when it dies (cache: fall back to the database with rate limiting; replica: route reads elsewhere; primary: fail over; queue: producers buffer or reject), and how you'd detect it (health checks, alerts).
11. **You're asked to design something you've never heard of (for example "a system for drone deliveries").** Use the same seven steps. Requirements reveal it's like ride sharing (matching, live location, dispatch). Map it to building blocks you know.
12. **The estimate says the cache needs 50 TB of memory.** Rethink: cache only the hot fraction, cache ids instead of whole objects, shorten the time window, or accept a lower hit rate and size the database for it. Say which you'd pick and why.
13. **The interviewer pushes for strong consistency everywhere.** Ask which data needs it (money, inventory, unique usernames) and which doesn't (likes, view counts, feeds). Strong consistency everywhere costs latency and availability; apply it where being wrong is expensive.
14. **The storage estimate is dominated by video, but you've spent all your time on the database.** Move the big files to object storage plus a CDN, say the database only stores metadata and URLs, and spend a minute on the upload path (resumable uploads, transcoding workers).

## 21. Practice tasks
> **In one line:** do these on paper first, then compare with the practice set's worked answers.
>
> **Picture:** a gym plan: a few short exercises every day beat one long session a month.

1. Estimate peak read and write QPS for a news site with 30M DAU, 15 article views and 0.1 comments per user per day (peak ×4).
2. Estimate 10 years of storage for a chat app: 50M DAU, 40 messages of 100 bytes each per user per day, 3 copies. Then add 5% of messages carrying a 300 KB photo.
3. How many API servers for 120,000 peak requests per second at 1,500 requests per second per server and 65% target utilisation? Add N+1.
4. A video site serves 2 million concurrent viewers at 5 Mbps each. What is the egress, and why does that force a CDN?
5. Write the seven steps of the 45-minute plan from memory with their minutes.
6. Pick any app on your phone and write its requirements list (3 functional, 4 non-functional, 2 out of scope).
7. Do the full set in [day-01-practice-problems.md](day-01-practice-problems.md): three estimates, two designs with model answers, five Java simulations.

## 22. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the summary card you read on the way to the interview.

- **Seven steps:** requirements (5 min) → estimation (5) → API (3–5) → data model (3–5) → high-level design (10) → deep dives (10–15) → wrap-up (3–5). Talk, write, check in, watch the clock.
- **Requirements:** functional = verbs users do; non-functional = adjectives (fast, available, durable, consistent, scalable). Say what's out of scope.
- **Units:** ×1,000 per step (KB, MB, GB, TB, PB); 2^10 ≈ 10^3; 1 day = 86,400 s ≈ 10^5 s; 1M/day ≈ 12/s; bits = bytes × 8.
- **Latency:** memory 100 ns; SSD random 4 KB 150 µs; datacenter round trip 0.5 ms; disk seek 10 ms; cross-ocean 150 ms.
- **QPS** = DAU × actions ÷ 86,400; peak = ×2–3 (more for events). Reads and writes separately; the ratio picks caches vs partitioning.
- **Storage** = items/day × size × days × copies; metadata in a database, blobs in object storage.
- **Bandwidth** = QPS × size (×8 for bits); big egress → CDN.
- **Servers** = ceil(peak ÷ (capacity × 0.6–0.7)) + 1; capacity is an assumption.
- **Cache** ≈ 20% of daily reads × entry size (upper bound).
- **Error bars:** ranges multiply; ask about the widest assumption first; ×10 accuracy is enough.
- **Trade-off sentence:** chose X, gain Y, pay Z.
- **Wrap-up:** bottlenecks, failure modes, next steps.

---

**Next:** [Day 1 practice](day-01-practice-problems.md), then [Day 2: Scalability basics](day-02-scalability-basics.md).
