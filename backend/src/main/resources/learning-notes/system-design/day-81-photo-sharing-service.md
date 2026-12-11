# System Design Day 81: A Photo Sharing Service, like Instagram (the system behind "post a photo, and your followers see it in seconds": direct uploads to object storage, a resize pipeline that makes four sizes of every photo, a CDN that serves 1.7 million views a second, storage tiers for the billions of old photos nobody looks at, and a celebrity post that must not knock over the origin; 100 million uploads a day from 500 million daily users; a burst that kept photos invisible for 6.5 minutes with 12 workers; a CDN edge that lost about 30% of its hits when clients asked for four sizes instead of one; 3,000 requests to the origin for one photo with no request coalescing, against 1 with a shield)

**Goal:**
- Design a photo sharing service: **uploading** photos, **processing** them into the sizes clients need, **storing** originals and renditions for years, **serving** them through a CDN, and the **metadata** (photo rows, captions, likes, follows) that feeds and profiles read.
- Know the trade-offs: uploads through the API servers vs straight to object storage, one processing job a photo vs the small sizes first, many sizes vs few, request coalescing and a shield tier, hot vs cold storage, replication vs erasure coding, deleting a photo when copies sit in caches.
- Ready for: "Design Instagram", "Design a photo upload and serving pipeline", "How do you serve images at scale?", "What happens when a celebrity posts?", "How do you store 100 PB of photos cheaply?", "What happens when a user deletes a photo?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real photo service, CDN or user data was involved: volumes, sizes, popularity laws and latencies are assumptions fed to arithmetic or to seeded simulations. What I say about real products (Instagram, Facebook's Haystack and f4 papers, CDNs, S3) is as I know it.
- `PhotoEstimates` and `PhotoSim` print the same output every run: the same md5 on 6 runs (`f5b46fd0` and `9f95cb2b`), and the pasted outputs are a 7th.
- `PhotoBench` does real image work with the JDK's `ImageIO` and `Graphics2D` on one synthetic 12-megapixel picture; its times are ranges over 7 runs (6 before the build plus the one pasted). The byte counts are the same on every run.
- **The simulations (`PhotoSim`):**
  - **A, the resize pipeline:** 2 hours of uploads at 20 a second, 60 a second for 10 minutes after the first hour (a scaled-down region; 168,224 uploads). A photo costs a decode (median 110 ms) and four sizes (medians 20, 30, 60 and 100 ms), each lognormal with σ = 0.3. Either one job does all of it, or a high-priority job makes the two small sizes and a low-priority job decodes again and makes the two big ones.
  - **B, a CDN edge:** 2,000,000 photos whose popularity follows a Zipf-like law (photo k is asked for in proportion to 1/k^0.8), 10,000,000 requests, and an LRU cache that holds a fixed number of bytes. Either every client asks for the 640 px size (120 KB), or they ask for 1080, 640, 320 and 150 px (300, 120, 40 and 10 KB) 20%, 60%, 15% and 5% of the time.
  - **C, storage tiers:** 5 years of uploads growing 30% a year; a photo's views at age d days fall as (1 + d)^−1.5. This is arithmetic, not random.
  - **D, a celebrity post:** 50 edge PoPs, each receiving 400 requests a second for one new photo for 10 seconds; a cache fill takes 150 ms straight to the origin, or 30 ms to a shield cache plus 120 ms from the shield to the origin.
- **What I changed after a run:** the first `PhotoBench` made each size from the 12 MP original, which cost about as much for the 150 px size as for the 1080 px one; I added the chained pipeline (each size from the one before) that section 12 compares. The first synthetic picture had almost no texture and gave a 2 MB original; I raised its noise so the original is 5.6 MB, closer to a phone photo. The small sizes are still much smaller than real ones (1,979 bytes at 150 px), because the noise averages away when the picture shrinks, so the estimates keep their assumed sizes.
- **What the runs showed:**
  - **Sizing:** 100,000,000 uploads a day are 3,472 a second at a 3× peak and 10.4 GB a second of uploads; a year is 109.5 PB of originals and 17.2 PB of renditions, 380.0 PB of disk stored 3 times or 177.3 PB with 10+4 erasure coding. 50,000,000,000 views a day are 1,736,111 a second at peak, 208 GB a second of egress; at a 95% CDN hit rate the origin still serves 10.4 GB a second.
  - **Resize pipeline:** with 12 workers, one job a photo left the 99th percentile upload waiting 392.72 s before anything was visible; making the small sizes first in a priority queue kept that at 0.36 s with the same 12 workers, but the big sizes then waited 1,030.50 s at the 99th percentile, and decoding twice cost 34% more CPU (75,632 against 56,271 CPU-seconds). 24 workers kept one job a photo at 0.50 s.
  - **CDN:** an edge holding 5% of the 640 px set hit 39.5% of requests when all clients asked for 640 px, and 27.5% when they asked for four sizes; at 20% it was 60.0% against 42.1%.
  - **Tiers:** photos younger than 30 days were 2.92% of the bytes and got 89.17% of the reads. Moving everything older to storage at a fifth of the price cut the storage bill to 22.3% of all-hot, while 10.8% of reads came from the cold tier.
  - **Celebrity post:** 199,587 requests in 10 seconds; with no coalescing 3,000 went to the origin, with coalescing at each PoP 50, and with a coalescing shield 1.
  - **Timed:** decoding the 5.6 MB original took 96–108 ms; making the 1080 px size from it took 34–36 ms and encoding it 9 ms. Making all four sizes from the original cost 256–280 ms a photo; chaining them cost 149–166 ms, which is 517–576 cores at the peak of 3,472 uploads a second.
- It builds on Day 15 (file storage: chunks and resumable uploads), Day 13 (news feed: fan-out), Day 33 (CDN), Day 61 (object storage), Day 32 (unique ids), Day 47 (like and view counters), Day 79 (content moderation) and backend Day 59 (backpressure).

---

## 1. The problem
> **In one line:** let anyone post a photo from a phone on a bad network and have it show, sharp and fast, in the feeds of everyone who follows them, for years, at a cost per photo of a fraction of a cent.
>
> **Picture:** a huge photo lab: a counter where people hand in films, a darkroom that prints each one in four sizes, a shop window on every high street showing the popular prints, and a warehouse in the countryside full of old negatives.

- **What users do:** take or pick a photo, edit it (crop, filter), add a caption and tags, post; scroll a feed of photos from accounts they follow; open a profile grid; like and comment; delete their own photos.
- **What the system stores:** the original upload, several renditions per photo, metadata (owner, time, caption, location, sizes, state), and the social graph and counters that the feed and profile pages read.
- **What makes it hard:** the bytes (hundreds of terabytes a day), uploads from phones on poor networks, the CPU to make every size, a read rate thousands of times the write rate, a few photos that everyone opens at once, and old photos that are rarely read but must never be lost.
- **Out of scope today:** the feed's ranking and fan-out in depth (Day 13 and Day 55), search (Day 48), messaging (Day 12), video (Day 20).

## 2. Key definitions
> **In one line:** original, rendition, presigned upload, resumable upload, processing pipeline, CDN edge and PoP, shield (origin shield), request coalescing, hit rate, hot and cold tier, erasure coding, tombstone.
>
> **Picture:** the labels on the lab's trays and shelves.

- **Original:** the file the user uploaded, kept so that new sizes or formats can be made later.
- **Rendition (variant, derivative):** a resized and re-encoded copy for one use: 1080 px for full screen, 640 px for the feed, 320 px for the profile grid, 150 px for thumbnails and notifications.
- **Presigned upload URL:** a short-lived URL, signed by the service, that lets one client write one object straight into object storage without going through the API servers.
- **Resumable upload:** an upload split into parts, so a dropped connection resends only the missing parts (Day 15).
- **Processing pipeline:** the workers that validate, decode, strip location metadata, resize, re-encode and record each new photo.
- **CDN edge, PoP:** a point of presence near users that caches responses; the **origin** is the service that owns the bytes.
- **Shield (origin shield, mid-tier cache):** one cache layer between the edges and the origin, so many edges that miss make one request to the origin.
- **Request coalescing (collapsed forwarding):** while a cache is fetching an object, it holds other requests for the same object instead of forwarding them.
- **Hit rate:** the share of requests (or of bytes, the byte hit rate) served from cache.
- **Hot and cold tier:** fast storage for recently and often read photos; cheaper, slower storage for the rest.
- **Erasure coding:** storing data as k data pieces plus m parity pieces (10+4 here), any k of which rebuild the data, at (k+m)/k times the size instead of 3 times for three copies.
- **Tombstone:** a marker that a photo was deleted, so readers and caches stop serving it before the bytes are gone.

## 3. Step 1: requirements
> **In one line:** never lose an upload, show it to followers within seconds, serve every view fast from near the user, and keep years of photos at a low cost per byte.
>
> **Picture:** the lab's promise card on the counter.

- **Functional:**
  - Upload a photo with a caption; resumable on bad networks; the post appears in the uploader's profile at once and in followers' feeds within seconds.
  - Serve each photo in the size the client needs, for any screen.
  - Profile grid, feed, likes, comments, counts (Day 47).
  - Delete a photo: it stops being served everywhere quickly, and the bytes are removed within a stated time.
  - Private accounts: only approved followers can see the photos.
- **Non-functional:**
  - **Durability:** an acknowledged upload is never lost (eleven nines is the usual object-storage target, as I know it).
  - **Read latency:** a feed image starts showing in a few hundred milliseconds on a phone; most bytes come from a nearby edge.
  - **Upload to visible:** a few seconds at the 99th percentile, including in bursts (New Year's Eve, a sports final).
  - **Scale:** 100,000,000 uploads and 50,000,000,000 views a day (section 4).
  - **Cost:** storage dominates; the design should keep the cost of a photo that nobody looks at small.
  - **Privacy:** location metadata stripped unless the user shares it; private photos not fetchable by guessable URLs.

## 4. Step 2: estimates
> **In one line:** reads are 500 times the writes, storage grows by about 127 PB a year, and even a 95% CDN hit rate leaves the origin serving 10 GB a second.
>
> **Picture:** the lab's capacity sheet.

```java
public class PhotoEstimates {                                                    // back-of-the-envelope sizing for a photo sharing service; every input is an assumption
    public static void main(String[] a) {
        long dau = 500_000_000L, uploads = 100_000_000L, peak = 3;
        long orig = 3_000_000, r1080 = 300_000, r640 = 120_000, r320 = 40_000, r150 = 10_000, derived = r1080 + r640 + r320 + r150;
        long upAvg = uploads / 86_400, upPeak = uploads * peak / 86_400;
        System.out.printf("uploads: %,d photos a day from %,d daily users (%,d a second on average, %,d at a peak of %dx)%n", uploads, dau, upAvg, upPeak, peak);
        System.out.printf("upload ingress at %,d MB an original: %,.1f GB a second at peak%n", orig / 1_000_000, upPeak * orig / 1e9);
        System.out.printf("new bytes a day: originals %,d TB, renditions (1080/640/320/150 px: %,d KB together) %,d TB; a year: %,.1f PB of originals, %,.1f PB of renditions%n",
            uploads * orig / 1_000_000_000_000L, derived / 1000, uploads * derived / 1_000_000_000_000L, uploads * orig * 365 / 1e15, uploads * derived * 365 / 1e15);
        double yearPB = uploads * (orig + derived) * 365 / 1e15;
        System.out.printf("a year's photos stored 3 times: %,.1f PB of disk; with 10+4 erasure coding (1.4x): %,.1f PB%n", yearPB * 3, yearPB * 1.4);
        long viewsPer = 100, views = dau * viewsPer, vAvg = views / 86_400, vPeak = views * peak / 86_400;
        System.out.printf("views: %,d photo views a day (%,d each), %,d a second on average, %,d at peak%n", views, viewsPer, vAvg, vPeak);
        System.out.printf("egress at peak, mostly 640 px (%,d KB): %,.0f GB a second = %,.1f Tbit/s; if the CDN serves 95%%: %,.1f GB a second from origin, at 99%%: %,.1f GB a second%n",
            r640 / 1000, vPeak * r640 / 1e9, vPeak * r640 * 8 / 1e12, vPeak * r640 * 0.05 / 1e9, vPeak * r640 * 0.01 / 1e9);
        double msPerPhoto = 200;
        System.out.printf("resizing at an assumed %.0f ms of CPU a photo (decode + 4 sizes): %,.0f cores at peak, %,.0f on average%n", msPerPhoto, upPeak * msPerPhoto / 1000, upAvg * msPerPhoto / 1000);
        long row = 500;
        System.out.printf("photo metadata at %d bytes a row: %,d GB a day, %,.1f TB a year; %,d new rows a second at peak%n", row, uploads * row / 1_000_000_000L, uploads * row * 365 / 1e12, upPeak);
        long followers = 200;
        System.out.printf("feed writes if every upload fans out to %d followers: %,d a day, %,d a second at peak%n", followers, uploads * followers, upPeak * followers);
    }
}
```

Real output (JDK 21):

```text
uploads: 100,000,000 photos a day from 500,000,000 daily users (1,157 a second on average, 3,472 at a peak of 3x)
upload ingress at 3 MB an original: 10.4 GB a second at peak
new bytes a day: originals 300 TB, renditions (1080/640/320/150 px: 470 KB together) 47 TB; a year: 109.5 PB of originals, 17.2 PB of renditions
a year's photos stored 3 times: 380.0 PB of disk; with 10+4 erasure coding (1.4x): 177.3 PB
views: 50,000,000,000 photo views a day (100 each), 578,703 a second on average, 1,736,111 at peak
egress at peak, mostly 640 px (120 KB): 208 GB a second = 1.7 Tbit/s; if the CDN serves 95%: 10.4 GB a second from origin, at 99%: 2.1 GB a second
resizing at an assumed 200 ms of CPU a photo (decode + 4 sizes): 694 cores at peak, 231 on average
photo metadata at 500 bytes a row: 50 GB a day, 18.3 TB a year; 3,472 new rows a second at peak
feed writes if every upload fans out to 200 followers: 20,000,000,000 a day, 694,400 a second at peak
```

- **Uploads are big but few:** 3,472 a second at peak is easy for the metadata store, but 10.4 GB a second of uploads should go straight to object storage, not through the API servers.
- **Originals dominate storage:** 300 TB a day of originals against 47 TB of renditions. Keeping the original is what allows a new format later (AVIF or WebP, for example) without asking users to upload again.
- **Erasure coding is worth it at this size:** 380.0 PB of disk for a year stored 3 times against 177.3 PB at 10+4; the cost is slower rebuilds and reads that touch many disks, so it suits colder data (section 10).
- **Egress is the reason for the CDN:** 208 GB a second at peak (about 1.7 Tbit/s). Each point of hit rate matters: from 95% to 99% cuts the origin's share from 10.4 to 2.1 GB a second.
- **Resizing needs hundreds of cores:** at an assumed 200 ms a photo, 694 cores at peak; section 12 measures 149–166 ms on this box when the sizes are chained and 256–280 ms when each is made from the original.
- **Fan-out on write would be 694,400 feed writes a second at peak:** the reason Day 13's hybrid fan-out exists; today's design hands the new photo id to that system.

## 5. Step 3: the API
> **In one line:** ask for an upload slot, send the bytes to storage, then create the post; read photos by id and size from the CDN.
>
> **Picture:** the lab counter's three forms: "I have a film", "here it is", "print it with this caption".

```text
POST /v1/uploads                {content_type, size_bytes, sha256}          -> {upload_id, parts: [{n, presigned_url}], expires_at}
PUT  <presigned_url>            (the bytes of one part, straight to object storage)          -> ETag
POST /v1/uploads/{id}/complete  {parts: [{n, etag}]}                                          -> {media_id, state: processing}
POST /v1/posts                  {media_ids, caption, location?, idempotency_key}              -> {post_id}   (visible to the author at once)
GET  /v1/posts/{id}                                                                          -> {author, caption, media: [{media_id, w, h, blurhash, urls: {1080, 640, 320, 150}}], counts}
GET  https://img.cdn.example/{media_id}/{size}.{fmt}?sig=..&exp=..   (from the CDN; signed for private accounts)
DELETE /v1/posts/{id}                                                                        -> 202 (tombstone now, bytes later)
Events: upload.completed -> processing -> media.ready -> post.published -> feed fan-out (Day 13), notifications (Day 14), moderation (Day 79)
```

- **Bytes never pass through the API tier:** the API signs a URL; the phone writes to object storage; `complete` checks the parts and starts processing.
- **`idempotency_key` on the post:** a phone that retries after a timeout doesn't create two posts.
- **URLs carry the size, and the client picks it:** a phone with a 1170 px wide screen asks for 1080 in the full view and 640 in the feed; the server never resizes on the read path in this design (section 8 discusses on-the-fly resizing).
- **A blurhash or a tiny preview in the post's JSON:** the client paints a blurred placeholder before any image byte arrives.

## 6. Step 4: the data model
> **In one line:** photo bytes in object storage under the media id, photo and post rows in a sharded database, and counters and feeds in their own systems.
>
> **Picture:** the warehouse shelves, the lab's order book and the notice board of likes.

- **Object storage keys:** `originals/{media_id}` and `renditions/{media_id}/{size}.{fmt}`; the media id is random or time-ordered (Day 32), never derived from a user name, so keys spread over storage partitions and can't be guessed.
- **`media(media_id, owner_id, state uploading|processing|ready|failed|deleted, width, height, sizes_ready, sha256, created_at, tier)`.**
- **`post(post_id, author_id, media_ids, caption, location, visibility, created_at, deleted_at)`:** sharded by `author_id`, so a profile grid is one shard's range scan by `created_at`.
- **`follow(follower_id, followee_id, created_at)`:** stored both ways, for "who do I follow" and "who follows me" (Day 35).
- **Counters (`likes`, `comments`, `views`) in a counter service (Day 47),** not as columns updated on every like.
- **Feeds** in the feed system (Day 13), holding post ids, not bytes.
- **Ids sortable by time (Day 32):** a profile's newest photos come first in key order, and the id tells roughly when a photo was taken, which the tiering job uses.

## 7. Step 5: the high-level design
> **In one line:** phones upload straight to object storage; a queue drives the resize workers; the post goes to the metadata store and the feed; views come from the CDN, through a shield, from storage.
>
> **Picture:** the counter, the darkroom, the shop windows and the warehouse, with a messenger between each.

```text
phone --(1) POST /uploads--> [API]--signs URLs
phone --(2) PUT parts-------------------------------> object storage: originals/  (hot tier)
phone --(3) complete, POST /posts--> [API] --> metadata DB (media, post)  --> upload.completed --> queue
                                                                                                      |
                              [resize workers: validate, strip EXIF, decode once, 150/320 first, then 640/1080]
                                    | writes renditions/ to object storage, marks sizes_ready, emits media.ready
                                    v
                    post.published --> feed fan-out (Day 13), notifications, moderation (Day 79)

viewer --> [CDN edge PoP, LRU] --miss--> [shield cache, coalescing] --miss--> [image origin: auth, read] --> object storage (hot, or cold after 30 days)
tiering job: renditions and originals older than 30 days --> erasure-coded cold tier; deletes: tombstone --> CDN purge --> storage delete
```

- **The upload path and the view path share only storage and ids:** a burst of uploads can't slow the CDN, and a viral photo can't slow uploads.
- **The queue absorbs bursts:** workers are sized for the normal peak, and a burst becomes a backlog with a priority order, not failed uploads (section 8).
- **The image origin is thin:** it checks the signature or permission, reads the object, and sets cache headers; it doesn't resize.
- **The shield** turns the misses of 50 PoPs into one request to the origin (section 9).

## 8. Deep dive: the upload path and the resize pipeline
> **In one line:** take the bytes straight into storage, then make the sizes that make the photo visible first, so a burst delays the big sizes, not the post.
>
> **Picture:** in the busy season, the darkroom prints the small proofs for every film first, so every customer sees something, and the big prints follow.

```java
import java.util.*;

public class PhotoSim {                                                          // seeded simulations for a photo sharing service; every rate and size is an assumption
    // ---------- A: the resize pipeline in an upload burst ----------
    record Job(int photo, boolean small, double arrive, double service) {}
    static double ln(Random r, double median, double sigma) { return median * Math.exp(sigma * r.nextGaussian()); }
    static double pct(double[] v, double p) { double[] c = v.clone(); Arrays.sort(c); return c[(int) Math.min(c.length - 1, Math.floor(p * c.length))]; }

    // split=false: one job a photo (decode + 4 sizes); split=true: a high-priority job (decode + 150 + 320) and a low-priority one (decode + 640 + 1080)
    static double[][] pipeline(int workers, boolean split, long seed) {
        Random r = new Random(seed);
        List<double[]> arrivals = new ArrayList<>();                            // {time}
        double t = 0;
        while (true) {
            double rate = (t >= 3600 && t < 4200) ? 60 : 20;                    // 20 uploads a second, 60 for 10 minutes from the 1-hour mark
            t += -Math.log(1 - r.nextDouble()) / rate;
            if (t >= 7200) break;
            arrivals.add(new double[]{t});
        }
        int n = arrivals.size();
        double[] firstVisible = new double[n], allSizes = new double[n];
        PriorityQueue<double[]> events = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Double.compare(x[0], y[0]) : Double.compare(x[1], y[1]));  // {time, kind 0 done / 1 arrival, photo, small}
        for (int i = 0; i < n; i++) events.add(new double[]{arrivals.get(i)[0], 1, i, 0});
        ArrayDeque<Job> hi = new ArrayDeque<>(), lo = new ArrayDeque<>();
        int free = workers; double busy = 0; int maxHi = 0, maxLo = 0;
        while (!events.isEmpty()) {
            double[] e = events.poll(); double now = e[0]; int p = (int) e[2];
            if (e[1] == 1) {
                double dec = ln(r, 0.11, 0.3), s150 = ln(r, 0.02, 0.3), s320 = ln(r, 0.03, 0.3), s640 = ln(r, 0.06, 0.3), s1080 = ln(r, 0.10, 0.3);
                if (split) { hi.add(new Job(p, true, now, dec + s150 + s320)); lo.add(new Job(p, false, now, ln(r, 0.11, 0.3) + s640 + s1080)); }
                else lo.add(new Job(p, false, now, dec + s150 + s320 + s640 + s1080));
            } else {
                free++;
                if (e[3] == 1) firstVisible[p] = now - arrivals.get(p)[0];
                else { allSizes[p] = now - arrivals.get(p)[0]; if (!split) firstVisible[p] = allSizes[p]; }
            }
            maxHi = Math.max(maxHi, hi.size()); maxLo = Math.max(maxLo, lo.size());
            while (free > 0 && (!hi.isEmpty() || !lo.isEmpty())) {
                Job j = !hi.isEmpty() ? hi.poll() : lo.poll();
                free--; busy += j.service();
                events.add(new double[]{now + j.service(), 0, j.photo(), j.small() ? 1 : 0});
            }
        }
        return new double[][]{firstVisible, allSizes, {n, busy, maxHi + maxLo}};
    }

    // ---------- B: a CDN edge as an LRU cache of bytes ----------
    static double[] zipfCum(int n, double s) { double[] c = new double[n]; double acc = 0; for (int i = 0; i < n; i++) { acc += 1 / Math.pow(i + 1, s); c[i] = acc; } for (int i = 0; i < n; i++) c[i] /= acc; return c; }
    static int draw(double[] cum, Random r) { int i = Arrays.binarySearch(cum, r.nextDouble()); return i >= 0 ? i : Math.min(cum.length - 1, -i - 1); }
    static final int[] SIZE_KB = {300, 120, 40, 10};                            // 1080, 640, 320, 150 px
    static double[] cdn(double[] cum, long capKB, boolean mixed, long seed, int reqs) {
        Random r = new Random(seed);
        LinkedHashMap<Long, Integer> lru = new LinkedHashMap<>(1 << 16, 0.75f, true);
        long used = 0, hits = 0, hitKB = 0, allKB = 0;
        for (int q = 0; q < reqs; q++) {
            int photo = draw(cum, r);
            int size = 1;                                                        // everyone asks for 640 px
            if (mixed) { double u = r.nextDouble(); size = u < 0.20 ? 0 : u < 0.80 ? 1 : u < 0.95 ? 2 : 3; }   // 20% 1080, 60% 640, 15% 320, 5% 150
            long key = (long) photo * 4 + size; int kb = SIZE_KB[size]; allKB += kb;
            if (lru.get(key) != null) { hits++; hitKB += kb; continue; }
            lru.put(key, kb); used += kb;
            Iterator<Map.Entry<Long, Integer>> it = lru.entrySet().iterator();
            while (used > capKB) { used -= it.next().getValue(); it.remove(); }
        }
        return new double[]{100.0 * hits / reqs, 100.0 * hitKB / allKB};
    }

    // ---------- D: a celebrity post hits 50 edge PoPs at once ----------
    // mode 0: every miss goes to the origin; 1: each PoP sends one fill and holds the rest; 2: as 1, through one shield that also coalesces
    static long[] herd(int mode, long seed) {
        Random r = new Random(seed);
        int pops = 50; double perPop = 400, popToOrigin = 0.150, popToShield = 0.030, shieldToOrigin = 0.120, horizon = 10;
        long origin = 0, shield = 0, waited = 0, total = 0; double shieldReady = Double.NaN;
        for (int p = 0; p < pops; p++) {
            double t = 0, ready = Double.NaN;
            while (true) {
                t += -Math.log(1 - r.nextDouble()) / perPop;
                if (t >= horizon) break;
                total++;
                if (!Double.isNaN(ready) && t >= ready) continue;                // cached at this PoP
                if (mode == 0) { origin++; if (Double.isNaN(ready)) ready = t + popToOrigin; continue; }
                if (!Double.isNaN(ready)) { waited++; continue; }                // a fill is in flight: wait for it
                if (mode == 1) { origin++; ready = t + popToOrigin; continue; }
                shield++;
                double atShield = t + popToShield;
                if (Double.isNaN(shieldReady)) { origin++; shieldReady = atShield + shieldToOrigin; }
                ready = Math.max(atShield, shieldReady) + popToShield;
            }
        }
        return new long[]{total, origin, shield, waited};
    }

    public static void main(String[] a) {
        System.out.println("A. resize workers in a 3x upload burst (20 uploads a second, 60 for 10 minutes; decode 110 ms, sizes 20/30/60/100 ms medians)");
        System.out.println("   workers  jobs                    first visible p50 / p99      all sizes p50 / p99        CPU-seconds  most jobs waiting");
        for (int w : new int[]{12, 16, 24}) for (boolean split : new boolean[]{false, true}) {
            double[][] o = pipeline(w, split, 81);
            System.out.printf("   %2d       %-22s  %8.2f s / %8.2f s       %8.2f s / %8.2f s     %,8.0f   %,6d%n", w, split ? "small first, then big" : "one job a photo",
                pct(o[0], 0.5), pct(o[0], 0.99), pct(o[1], 0.5), pct(o[1], 0.99), o[2][1], (long) o[2][2]);
        }
        System.out.printf("   uploads in the 2 hours: %,d%n", (long) pipeline(12, false, 81)[2][0]);

        System.out.println("B. one CDN edge, 2,000,000 photos with Zipf-like popularity (s = 0.8), 10,000,000 requests, an LRU cache of bytes");
        System.out.println("   cache (GB)   share of the 640 px set   all ask 640 px: hits / bytes     4 sizes asked: hits / bytes");
        double[] cum = zipfCum(2_000_000, 0.8);
        for (long gb : new long[]{2, 12, 48}) {
            double[] one = cdn(cum, gb * 1_000_000, false, 82, 10_000_000), mix = cdn(cum, gb * 1_000_000, true, 82, 10_000_000);
            System.out.printf("   %4d         %5.1f%%                    %5.1f%% / %5.1f%%                  %5.1f%% / %5.1f%%%n", gb, 100.0 * gb * 1_000_000 / (2_000_000L * 120), one[0], one[1], mix[0], mix[1]);
        }

        System.out.println("C. storage tiers: 5 years of uploads growing 30% a year; a photo's views at age d days fall as (1 + d)^-1.5");
        int days = 5 * 365; double g = Math.pow(1.30, 1 / 365.0);
        double[] up = new double[days], reads = new double[days]; double totUp = 0, totReads = 0;
        for (int d = 0; d < days; d++) { up[d] = Math.pow(g, -d); reads[d] = up[d] * Math.pow(1 + d, -1.5); totUp += up[d]; totReads += reads[d]; }   // d = age; younger days have more uploads
        System.out.println("   photos younger than   share of bytes   share of reads");
        for (int lim : new int[]{1, 7, 30, 90, 365}) {
            double b = 0, rr = 0; for (int d = 0; d < lim; d++) { b += up[d]; rr += reads[d]; }
            System.out.printf("   %4d days             %6.2f%%          %6.2f%%%n", lim, 100 * b / totUp, 100 * rr / totReads);
        }
        double b30 = 0, r30 = 0; for (int d = 0; d < 30; d++) { b30 += up[d]; r30 += reads[d]; }
        double hot = 20, cold = 4;                                               // dollars a TB-month, illustrative
        System.out.printf("   all bytes hot at $%.0f a TB-month vs cold after 30 days at $%.0f: %.1f%% of the cost; %.1f%% of reads then come from cold storage%n",
            hot, cold, 100 * (b30 * hot + (totUp - b30) * cold) / (totUp * hot), 100 * (totReads - r30) / totReads);

        System.out.println("D. a celebrity post: 50 PoPs, 400 requests a second each for 10 s; fill 150 ms to the origin, or 30 ms to a shield + 120 ms to the origin");
        String[] names = {"no coalescing", "coalescing at each PoP", "PoPs + a coalescing shield"};
        for (int m = 0; m < 3; m++) {
            long[] h = herd(m, 83);
            System.out.printf("   %-28s requests %,d   to the origin %,5d   to the shield %,3d   held waiting for a fill %,5d%n", names[m], h[0], h[1], h[2], h[3]);
        }
    }
}
```

Real output (JDK 21):

```text
A. resize workers in a 3x upload burst (20 uploads a second, 60 for 10 minutes; decode 110 ms, sizes 20/30/60/100 ms medians)
   workers  jobs                    first visible p50 / p99      all sizes p50 / p99        CPU-seconds  most jobs waiting
   12       one job a photo             0.37 s /   392.72 s           0.37 s /   392.72 s       56,271   14,522
   12       small first, then big       0.19 s /     0.36 s         182.45 s /  1030.50 s       75,632   31,933
   16       one job a photo             0.35 s /   147.41 s           0.35 s /   147.41 s       56,271    7,365
   16       small first, then big       0.17 s /     0.30 s           0.32 s /   514.47 s       75,632   23,442
   24       one job a photo             0.33 s /     0.50 s           0.33 s /     0.50 s       56,271       20
   24       small first, then big       0.17 s /     0.28 s           0.30 s /   104.43 s       75,632    6,414
   uploads in the 2 hours: 168,224
B. one CDN edge, 2,000,000 photos with Zipf-like popularity (s = 0.8), 10,000,000 requests, an LRU cache of bytes
   cache (GB)   share of the 640 px set   all ask 640 px: hits / bytes     4 sizes asked: hits / bytes
      2           0.8%                     22.4% /  22.4%                   15.2% /  15.2%
     12           5.0%                     39.5% /  39.5%                   27.5% /  27.4%
     48          20.0%                     60.0% /  60.0%                   42.1% /  41.9%
C. storage tiers: 5 years of uploads growing 30% a year; a photo's views at age d days fall as (1 + d)^-1.5
   photos younger than   share of bytes   share of reads
      1 days               0.10%           39.72%
      7 days               0.69%           74.71%
     30 days               2.92%           89.17%
     90 days               8.57%           94.99%
    365 days              31.58%           98.68%
   all bytes hot at $20 a TB-month vs cold after 30 days at $4: 22.3% of the cost; 10.8% of reads then come from cold storage
D. a celebrity post: 50 PoPs, 400 requests a second each for 10 s; fill 150 ms to the origin, or 30 ms to a shield + 120 ms to the origin
   no coalescing                requests 199,587   to the origin 3,000   to the shield   0   held waiting for a fill     0
   coalescing at each PoP       requests 199,587   to the origin    50   to the shield   0   held waiting for a fill 2,950
   PoPs + a coalescing shield   requests 199,587   to the origin     1   to the shield  50   held waiting for a fill 3,562
```

- **Direct-to-storage uploads:** presigned multipart URLs keep 10.4 GB a second of uploads off the API servers, and the parts make a dropped connection cheap (Day 15). The API stores the upload's checksum and checks it at `complete`.
- **One job a photo is fine until a burst:** with 24 workers the 99th percentile was 0.50 s, but with 16 it was 147.41 s and with 12 392.72 s, because the 10-minute burst at 3× needed more than the pool had, and every photo waited behind the backlog for all four of its sizes.
- **The small sizes first:** a high-priority job for 150 and 320 px kept the 99th percentile time to first visible at 0.36 s with 12 workers. The feed can show the 320 px size scaled up, or the blurhash, until the rest is ready, so the post appears at once.
- **The price:** the big sizes waited 1,030.50 s at the 99th percentile with 12 workers, and decoding twice cost 34% more CPU. Better: one worker decodes once, writes the small sizes, publishes, then makes the big ones from the decoded image or from the 1080 it just wrote (section 12's chain), so there's one decode and the small sizes still go first.
- **Autoscale on the queue's age, not its length:** the oldest waiting job's age is what users feel; add workers when it passes a few seconds. Scaling takes minutes, so the priority order is what carries the first minutes of a burst.
- **What a worker does, in order:** check the file really is an image (decode it; don't trust the extension), reject huge dimensions (a "decompression bomb"), strip EXIF location, apply the orientation flag, make the sizes, write them, mark `sizes_ready`, emit `media.ready`. A failure retries from the queue; every step can run twice safely because the outputs have fixed names.
- **On-the-fly resizing** (an image service that resizes on a CDN miss) avoids storing many sizes and allows any size, but puts a decode and resize on the read path of every miss; with a few fixed sizes and a 500:1 read-to-write ratio, resizing once on upload is cheaper, as I know common practice.

## 9. Deep dive: serving photos through the CDN
> **In one line:** a CDN only pays off with a high hit rate; fewer sizes, longer cache lifetimes, a shield and request coalescing are how you get it.
>
> **Picture:** the shop windows: a window can only show so many prints, and every print it lacks sends a runner to the warehouse.

- **Hit rate is the whole game:** an edge holding 0.8% of the 640 px set hit 22.4% of requests, 5% hit 39.5%, 20% hit 60.0%. Real edges do much better than this static Zipf model, because a feed concentrates views on the last day's photos (section 10 says 39.72% of reads go to photos less than a day old), but the shape holds: a bigger cache or fewer distinct objects.
- **Every extra size splits the cache:** with four sizes asked for, the same bytes of cache hit 27.5% instead of 39.5% at 5%, and 42.1% instead of 60.0% at 20%. Offer as few sizes as the clients need, and round each client's request to them; don't let clients ask for any width.
- **Formats multiply the sizes too:** serving AVIF to clients that support it and JPEG to the rest doubles the objects; the saving in bytes is often worth it, but measure the hit rate after.
- **Cache forever, change the URL instead:** a rendition's bytes never change, so `Cache-Control: public, max-age=31536000, immutable`, and a new edit gets a new media id or version in the URL.
- **A celebrity post is a thundering herd:** 50 PoPs × 400 requests a second for a photo nobody has cached. With no coalescing, every request that came during each PoP's 150 ms fill went to the origin: 3,000. Coalescing at each PoP made it one per PoP, 50, and held 2,950 requests until their PoP's fill returned. A shield that also coalesces made it 1 request to the origin and 50 to the shield, at the cost of a slower first fill (180 ms instead of 150 ms), so 3,562 requests waited.
- **Pre-warm the famous:** when an account with millions of followers posts, the pipeline can push the new sizes to the shield (or fetch them through it) before the fan-out tells followers, as I know some services do.
- **Private photos:** URLs signed with an expiry, checked at the edge; a guessable URL must never serve a private photo.

## 10. Deep dive: storage tiers and the long tail of old photos
> **In one line:** almost all reads go to new photos and almost all bytes are old photos, so keep the new ones hot and move the rest to cheaper, erasure-coded storage.
>
> **Picture:** the shop keeps this month's prints at the counter; the rest go to the countryside warehouse, still safe and still fetchable, only slower.

- **Reads are young, bytes are old:** with 5 years of uploads growing 30% a year and views falling as (1 + age)^−1.5, photos younger than 30 days were 2.92% of the bytes and got 89.17% of the reads; younger than a year, 31.58% of the bytes and 98.68% of the reads.
- **So tier by age:** moving everything older than 30 days to storage at a fifth of the price cut the storage bill to 22.3% of keeping it all hot, and only 10.8% of reads (before the CDN) then came from the cold tier. Facebook's Haystack (hot) and f4 (warm, erasure-coded) papers describe this split for their photos, as I know them.
- **Cold must still be online:** an old photo can go viral, and a profile grid shows old photos. "Cold" here means erasure-coded disks with slower reads, not tape; the CDN absorbs the rest. A photo that suddenly gets popular can be copied back to hot.
- **Tier originals harder than renditions:** the original is read only to make new sizes, so it can go cold after a day; the 640 px size is read most.
- **Erasure coding's cost:** 10+4 uses 1.4× instead of 3×, but a read touches the data pieces, a lost disk needs 10 pieces read to rebuild one, and a small object is padded; pack small photos into large volumes, as Haystack does, so each object is not a file of its own.
- **Sizes of the model, honestly:** the decay law and the growth rate are assumptions; measure the access log by age before choosing the threshold.

## 11. Deep dive: metadata, ids, feeds and counters
> **In one line:** the metadata is small next to the bytes but read on every screen; shard it by author, keep counts in a counter service, and let the feed system hold ids.
>
> **Picture:** the lab's order book, kept in several volumes by customer, with a separate tally board for likes.

- **Shard posts by author:** a profile grid is a range scan on one shard; a celebrity's posts all live on one shard, but posts are written rarely and read through caches, so that's acceptable; their *likes* are the hot part.
- **Time-sortable ids (Day 32):** a 64-bit id with a timestamp, a shard number and a sequence orders a profile by time without a separate index, and tells the tiering job each photo's age.
- **Counters elsewhere:** a like updates a sharded counter (Day 47), not the post row; a post with 10 million likes would otherwise make one row the hottest in the database.
- **The feed holds ids:** on `post.published`, the feed system fans out post ids (Day 13: push to most followers, pull for accounts with huge followings, because 694,400 writes a second at peak is what pushing everything would cost).
- **Read path of a feed screen:** feed ids → post rows (cache, batched by id) → counts (counter cache) → image URLs (CDN). Each step is batched; a screen should be a handful of calls, not one per photo.
- **Caches for metadata:** post rows are small and immutable except for edits and deletes; cache them by id with invalidation on edit and delete (Day 3).

## 12. Deep dive: the cost of resizing, timed
> **In one line:** decoding the big original is the largest single step, and making each size from the previous one, not from the original, cuts the resize cost several times.
>
> **Picture:** printing the small proof from the medium print instead of from the negative each time.

```java
import java.awt.*;
import java.awt.image.*;
import java.io.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.*;

public class PhotoBench {                                                        // real JDK image work for one upload: decode a 12 MP JPEG, make 4 sizes, encode each
    static BufferedImage synth(int w, int h) {                                   // smooth shapes plus mild seeded noise, so JPEG sizes look like a photo, not like flat colour
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Random r = new Random(81); int N = 61;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double u = x / (double) w, v = y / (double) h;
                int R = (int) (120 + 90 * Math.sin(6 * u + 2 * v) + r.nextInt(N) - N / 2);
                int G = (int) (110 + 80 * Math.cos(5 * v - 3 * u * v) + r.nextInt(N) - N / 2);
                int B = (int) (100 + 70 * Math.sin(9 * u * v + 1) + r.nextInt(N) - N / 2);
                row[x] = (clamp(R) << 16) | (clamp(G) << 8) | clamp(B);
            }
            im.setRGB(0, y, w, 1, row, 0, w);
        }
        return im;
    }
    static int clamp(int c) { return Math.max(0, Math.min(255, c)); }
    static byte[] jpeg(BufferedImage im, float q) throws IOException {
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT); p.setCompressionQuality(q);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ImageOutputStream os = ImageIO.createImageOutputStream(bos)) { w.setOutput(os); w.write(null, new IIOImage(im, null, null), p); }
        w.dispose();
        return bos.toByteArray();
    }
    static BufferedImage resize(BufferedImage src, int tw, Object hint) {
        int th = (int) Math.round(src.getHeight() * (double) tw / src.getWidth());
        BufferedImage dst = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, hint);
        g.drawImage(src, 0, 0, tw, th, null); g.dispose();
        return dst;
    }
    static BufferedImage stepDown(BufferedImage src, int tw) {                  // halve with bilinear until within 2x, then one last bilinear step: closer to an area average
        BufferedImage cur = src;
        while (cur.getWidth() / 2 >= tw) cur = resize(cur, cur.getWidth() / 2, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        return cur.getWidth() == tw ? cur : resize(cur, tw, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    }
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    static volatile long sink;

    public static void main(String[] args) throws Exception {
        ImageIO.setUseCache(false);
        int W = 4000, H = 3000, reps = 5;
        byte[] original = jpeg(synth(W, H), 0.9f);
        System.out.printf("original: %d x %d (12 MP), JPEG quality 0.9: %,d bytes%n", W, H, original.length);
        int[] widths = {1080, 640, 320, 150};
        for (int i = 0; i < 2; i++) { BufferedImage d = ImageIO.read(new ByteArrayInputStream(original)); for (int tw : widths) sink += jpeg(stepDown(d, tw), 0.8f).length; }   // warm-up
        double[] dec = new double[reps];
        BufferedImage decoded = null;
        for (int r = 0; r < reps; r++) { long t = System.nanoTime(); decoded = ImageIO.read(new ByteArrayInputStream(original)); dec[r] = (System.nanoTime() - t) / 1e6; }
        System.out.printf("decode the original        %7.1f ms (median of %d)%n", median(dec), reps);
        double total = median(dec);
        for (int tw : widths) {
            double[] rs = new double[reps], es = new double[reps], nn = new double[reps]; int len = 0;
            for (int r = 0; r < reps; r++) {
                long t = System.nanoTime(); BufferedImage s = stepDown(decoded, tw); rs[r] = (System.nanoTime() - t) / 1e6;
                t = System.nanoTime(); len = jpeg(s, 0.8f).length; es[r] = (System.nanoTime() - t) / 1e6;
                t = System.nanoTime(); BufferedImage n = resize(decoded, tw, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR); nn[r] = (System.nanoTime() - t) / 1e6; sink += n.getRGB(0, 0);
            }
            total += median(rs) + median(es);
            System.out.printf("%4d px wide: resize %6.1f ms (one nearest-neighbour step: %5.1f ms), encode q0.8 %5.1f ms, %,7d bytes%n", tw, median(rs), median(nn), median(es), len);
        }
        System.out.printf("one upload, decode + 4 sizes, each from the original: %.0f ms on one core%n", total);
        double[] ch = new double[reps]; int[] lens = new int[4];
        for (int r = 0; r < reps; r++) {                                         // chained: 1080 from the original, then each size from the one before
            long t = System.nanoTime(); BufferedImage cur = decoded;
            for (int i = 0; i < 4; i++) { cur = stepDown(cur, widths[i]); lens[i] = jpeg(cur, 0.8f).length; }
            ch[r] = (System.nanoTime() - t) / 1e6;
        }
        System.out.printf("chained (each size from the one before): 4 sizes %.0f ms, so decode + 4 sizes %.0f ms; bytes %,d / %,d / %,d / %,d%n", median(ch), median(ch) + median(dec), lens[0], lens[1], lens[2], lens[3]);
    }
}
```

Real output (JDK 21):

```text
original: 4000 x 3000 (12 MP), JPEG quality 0.9: 5,559,000 bytes
decode the original           95.8 ms (median of 5)
1080 px wide: resize   35.4 ms (one nearest-neighbour step:   1.6 ms), encode q0.8   9.0 ms,  93,563 bytes
 640 px wide: resize   36.4 ms (one nearest-neighbour step:   0.6 ms), encode q0.8   3.4 ms,  19,888 bytes
 320 px wide: resize   36.6 ms (one nearest-neighbour step:   0.3 ms), encode q0.8   1.2 ms,   4,615 bytes
 150 px wide: resize   39.0 ms (one nearest-neighbour step:   0.1 ms), encode q0.8   0.5 ms,   1,986 bytes
one upload, decode + 4 sizes, each from the original: 257 ms on one core
chained (each size from the one before): 4 sizes 57 ms, so decode + 4 sizes 153 ms; bytes 93,563 / 24,280 / 5,075 / 1,979
```

- **Over 7 runs, one thread, a 4000 × 3000 synthetic picture (5,559,000 bytes as JPEG at quality 0.9):**

  | Step | Time | Output bytes |
  |---|---|---|
  | decode the original | 96–108 ms | |
  | 1080 px from the original (halving steps, then bilinear) | 34–36 ms | |
  | 1080 px, one nearest-neighbour step | 1.3–1.6 ms | |
  | encode 1080 px at quality 0.8 | 9 ms | 93,563 |
  | decode + 4 sizes, each from the original | 256–280 ms | |
  | 4 sizes chained (each from the one before), resize + encode | 52–58 ms | 93,563 / 24,280 / 5,075 / 1,979 |
  | decode + 4 sizes chained | 149–166 ms | |

- **Decode once, chain the sizes:** resizing from the 12 MP original cost 34.5–58.9 ms a size over the 7 runs, whatever the target size, because the first halving step reads every pixel; chaining read the big image once. That made the photo cost 149–166 ms instead of 256–280 ms, which at 3,472 uploads a second is 517–576 cores instead of section 4's 694 at an assumed 200 ms.
- **Nearest-neighbour is fast and ugly:** one step took 1.3–1.6 ms for 1080 px, but it skips pixels, so fine patterns alias (moiré); a photo service uses a filtered resize. Native libraries (libvips, as I know it, streams the image in strips and is much faster than this) are what services use; the JDK is only the measuring stick here.
- **Chaining changes the pixels a little:** the 640 px size was 24,280 bytes chained against 19,888 from the original, because each step filters differently; check the quality of a chain before shipping it.
- **Encoding is cheap next to decoding:** 9 ms for 1080 px.
- **One machine's numbers:** another CPU, a real photo or a native library gives different numbers; the ratios are the point.

## 13. Privacy, deletion, moderation, regions and failures
> **In one line:** strip what leaks, make deletes reach every copy, check content before it spreads, and make every step safe to retry.
>
> **Picture:** the lab's rules: no addresses on prints, a recall list for withdrawn prints, an inspector at the door, and a spare darkroom.

- **EXIF and location:** phones write GPS coordinates into photos; strip them from every rendition (and keep the original private), unless the user chose to share a location, which is stored as metadata, not in the file.
- **Deletion reaches every copy:** mark the post deleted (a tombstone) so the API stops returning it at once; purge the URLs from the CDN (each size, each format); delete the renditions and the original from storage, then from the cold tier and backups within the stated time. Signed URLs with short expiries bound how long a cached private URL keeps working.
- **Moderation (Day 79):** run the classifiers and hash matching on the small size as soon as it's made, before fan-out for accounts with a bad record, and after for the rest; a removal is a delete.
- **Regions:** upload to the nearest region; replicate originals to a second region for disaster recovery; serve from any region through the CDN. Users' data may have to stay in their region, as the law requires.
- **Failures:**
  - **A worker dies mid-photo:** the job returns to the queue; outputs have fixed names, so a rerun overwrites the same objects.
  - **The upload completes but `complete` never arrives:** a sweeper deletes incomplete multipart uploads after a day (object stores have lifecycle rules for this).
  - **The resize queue backs up:** small sizes first keeps posts visible; alert on the oldest job's age; never drop uploads.
  - **A PoP or the shield fails:** traffic moves to the next PoP; a failed shield means misses go straight to the origin, so the origin must be sized for a shield outage at off-peak, or have a second shield.
  - **A cold-tier disk fails:** erasure coding rebuilds it from 10 of the 14 pieces.

## 14. Java built-ins used today, explained
> **In one line:** image decoding and encoding, a filtered resize, an LRU cache in one class, a discrete-event loop, and a skewed draw.
>
> **Picture:** the tools in the darkroom and the shop.

- **`ImageIO.read(InputStream)`:** decodes a JPEG (or PNG) into a `BufferedImage`; `ImageIO.setUseCache(false)` keeps it from writing temporary files.
- **`ImageWriter` with `ImageWriteParam.setCompressionQuality(0.8f)`:** writes a JPEG at a chosen quality; `ImageIO.write` alone uses the default quality.
- **`Graphics2D.drawImage(src, 0, 0, w, h, null)` with `RenderingHints.KEY_INTERPOLATION`:** resizes; `VALUE_INTERPOLATION_BILINEAR` filters, `VALUE_INTERPOLATION_NEAREST_NEIGHBOR` picks pixels. Halving repeatedly before the last step approximates an area average.
- **`-Djava.awt.headless=true`:** lets the imaging classes run on a server with no display.
- **`LinkedHashMap(capacity, 0.75f, true)`:** access order, so iteration starts at the least recently used entry; removing from the front of `entrySet().iterator()` evicts it (an LRU cache of bytes in a few lines).
- **`PriorityQueue<double[]>` of events:** the discrete-event loop: pop the earliest event, update the state, push the events it causes.
- **`Random.nextGaussian()`:** `median × exp(σ × gaussian)` draws a lognormal service time.
- **`Arrays.binarySearch` on cumulative weights:** draws a photo in proportion to its Zipf-like weight.

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the lab's complaints book.

1. **Uploading through the API servers:** 10.4 GB a second at peak through the tier that should answer in milliseconds.
2. **One processing job a photo with no priority:** 392.72 s before the 99th percentile post was visible in the burst with 12 workers.
3. **Small sizes first, with a second decode:** posts visible in 0.36 s, but 34% more CPU; decode once.
4. **Resizing every size from the original:** 34.5–58.9 ms a size in the runs, the 150 px as much as the 1080 px; chain them.
5. **Letting clients ask for any width:** every distinct size splits the cache; four sizes instead of one cost about 30% of the hits.
6. **No request coalescing:** 3,000 origin requests for one celebrity photo instead of 1.
7. **Keeping every byte hot:** 97% of the bytes got 10.8% of the reads; tiering cut the bill to 22.3%.
8. **Short cache lifetimes on immutable images:** caches refetch bytes that can't have changed; use immutable URLs and a year's `max-age`.
9. **Leaving EXIF location in served photos:** users' home addresses in every rendition.
10. **Deleting from storage only:** CDN copies keep serving a deleted photo until they expire.

## 16. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the lab manager's opening checklist.

- [ ] Presigned, resumable uploads straight to object storage; checksum checked on complete; incomplete uploads swept.
- [ ] Idempotent post creation; the author sees the post at once.
- [ ] Resize queue with the small sizes first and one decode; autoscale on the oldest job's age.
- [ ] Validate by decoding; limit dimensions; strip EXIF location; fix orientation.
- [ ] A few fixed sizes (and formats), immutable URLs, a year's cache lifetime.
- [ ] CDN with a shield and request coalescing; pre-warm for huge accounts.
- [ ] Signed, expiring URLs for private photos.
- [ ] Hot and cold tiers by age; erasure coding for cold; small objects packed into volumes.
- [ ] Posts sharded by author; time-sortable ids; counters and feeds in their own services.
- [ ] Deletes: tombstone, CDN purge, storage and backup deletion within a stated time.
- [ ] Moderation on the small size before or right after fan-out.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the lab's FAQ.

1. **How does an upload work?** The phone asks the API for presigned multipart URLs, writes the parts straight to object storage, then calls complete and creates the post; a queue starts processing.
2. **Why not resize on the fly?** It puts a decode and a resize on every CDN miss; with a few fixed sizes and 500 reads per write, resizing once at upload is cheaper. On-the-fly suits services with many sizes and few reads.
3. **How do you keep posts visible in an upload burst?** A priority queue: the small sizes for every photo first, the big sizes after; one decode per photo; autoscale on the oldest job's age.
4. **How do you serve 1.7 million views a second?** From CDN edges with a high hit rate: few sizes, immutable URLs, long lifetimes, a shield and coalescing; the origin serves only misses.
5. **What happens when a celebrity posts?** Thousands of edges miss at once; coalescing at each PoP and a coalescing shield turn that into one origin request (3,000 down to 1 in the run); pre-warm the shield for huge accounts.
6. **How do you store 100+ PB a year cheaply?** Tier by age: new photos hot, older ones on erasure-coded storage (1.4× instead of 3×), originals colder than renditions; in the model 30 days covered 89% of reads.
7. **How do you delete a photo?** A tombstone at once, CDN purges for each URL, then storage, cold tier and backups within a stated time; short-lived signed URLs for private photos.
8. **Where do likes live?** In a sharded counter service, not on the post row (Day 47).

## 18. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the lab's incident log.

1. **"On New Year's Eve, posts took minutes to appear."** The resize queue backed up: no priority for the small sizes, or autoscaling on queue length that reacted too late.
2. **"The origin's egress tripled after the app added WebP."** Two formats doubled the objects and halved the hit rate for each; check the hit rate per format and the shield.
3. **"A celebrity's post took the image origin down."** No coalescing at the edges or shield, or a new size was requested that no cache had.
4. **"Users can still see a photo they deleted."** CDN copies weren't purged, or a long-lived signed URL is still valid.
5. **"Storage costs grow faster than uploads."** Nothing is tiered, or the originals and every rendition are stored 3 times.
6. **"A user's home address leaked through a photo."** EXIF GPS left in a rendition or in a public original.
7. **"The resize workers crash on one user's uploads."** A decompression bomb (a small file with huge dimensions); check dimensions before decoding fully.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the lab trainee's first week and pocket card.

- **Practice:** [Day 81 practice problems](day-81-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (choosing the rendition for a screen, an LRU cache of bytes, coalescing requests during a fill, a two-queue resize scheduler, tiering by age, and deleting a photo from every copy).
- **Quick revision:**
  - Bytes straight to object storage; the API signs, checks and records.
  - Small sizes first, one decode, chain the sizes; autoscale on the oldest job.
  - Few sizes, immutable URLs, long lifetimes; a shield and coalescing.
  - New photos hot, old ones erasure-coded; originals colder than renditions.
  - Tombstone, purge, delete; strip EXIF.
