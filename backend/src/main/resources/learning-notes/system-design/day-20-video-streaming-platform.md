# System Design Day 20: Design a video streaming platform like YouTube or Netflix (requirements, estimates, API, data model, high-level design, resumable uploads, the transcoding pipeline with chunks and a bitrate ladder, HLS/DASH segments and manifests, adaptive bitrate on the player, CDN caching and popularity, view counting at scale, metadata and search, storage tiers, live streaming differences, failures and costs)

**Goal:**
- Design the system end to end: a creator uploads a 2 GB file on a shaky connection, minutes later millions of people watch it on phones and TVs, each at the best quality their network allows, with almost no buffering.
- Understand the three hard parts: **turning one upload into many streamable files fast** (chunked parallel transcoding), **delivering petabytes cheaply** (CDN, popularity, storage tiers), and **playing smoothly on changing networks** (segments + adaptive bitrate).
- Size it with numbers, and answer the classic follow-ups: view counts on a viral video, resumable uploads, live vs on-demand, cost.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs (random ones use a fixed seed), with the real outputs pasted under it: the estimates, an adaptive-bitrate player on a bandwidth trace, chunked transcoding on N workers, an LRU edge cache under Zipf popularity, sharded batched view counters and a resumable upload with a dropped connection.
- Product facts are stated as I know them from the public specs and docs, not re-read online today: HLS (RFC 8216, playlists `.m3u8` listing media segments, a master playlist listing variants with `BANDWIDTH` and `RESOLUTION`; Apple's HLS authoring guidance recommends about 6-second segments), MPEG-DASH (an MPD manifest), CMAF (a common fragmented-MP4 segment format both can use), and the tus resumable upload protocol (`Upload-Offset`, `HEAD` to ask the server's offset). "500 hours of video uploaded per minute" is a widely cited YouTube figure used only as an assumption; all other traffic numbers are assumptions stated where used.

---

## 1. The problem
> **In one line:** let creators upload videos, process them into many qualities, and let viewers search and stream them smoothly on any device and network, at a cost the business can survive.
>
> **Picture:** a film studio and a pizza chain in one: the studio turns raw footage into neat reels in several sizes (transcoding), and pizza shops in every neighbourhood (CDN edges) keep the popular reels ready so nobody waits for delivery from the head office (origin).

Why it's hard: video is **huge** (one hour of 1080p is about 2–3 GB), viewers are **everywhere** (latency and bandwidth vary per user and per minute), popularity is **extremely skewed** (a few videos get most views; most videos get almost none), and storage and bandwidth are **the main cost** of the whole company.

## 2. Key definitions
> **In one line:** the video vocabulary interviewers expect you to use correctly.
>
> **Picture:** the label maker in the studio.

| Term | Meaning in plain words |
|---|---|
| Codec | The compression method for video/audio (H.264/AVC, H.265/HEVC, VP9, AV1; AAC/Opus for audio). Newer codecs = smaller files, more CPU to encode. |
| Container | The file format that holds encoded streams (MP4, fragmented MP4, WebM, MPEG-TS). |
| Bitrate | Bits per second of video; higher = better quality and bigger files (e.g. 5 Mbps for 1080p). |
| Rendition | One encoded version of a video at a given resolution and bitrate (720p @ 2.8 Mbps). |
| Bitrate ladder | The list of renditions produced for each video. |
| Transcoding | Decoding the upload and re-encoding it into each rendition. |
| Segment (chunk) | A few seconds of one rendition as its own small file, so players can switch quality between segments. |
| Manifest / playlist | A text file listing the renditions and their segments (HLS `.m3u8`, DASH `.mpd`). |
| HLS / DASH | The two main HTTP streaming protocols: plain HTTP GETs of manifests and segments. |
| ABR (adaptive bitrate) | The player choosing which rendition to fetch next based on measured throughput and its buffer. |
| Buffer | Seconds of video downloaded but not yet played; when it hits 0, playback **stalls** (rebuffering). |
| CDN / edge | Servers near users that cache segments; the **origin** is the master copy in object storage. |
| Hit ratio | Fraction of requests the edge answers from its cache. |
| Zipf distribution | "The k-th most popular item gets about 1/k of the top item's views": extreme skew. |
| Object storage | S3/GCS-style storage for blobs: cheap, durable, accessed by key over HTTP. |
| Resumable upload | An upload protocol where the client can continue from the last byte the server stored after a failure. |
| DRM | Digital rights management: encrypts segments; licenses (Widevine, FairPlay, PlayReady) let a player decrypt. |
| Time to first frame | Time from pressing play to the first picture; a key quality metric with rebuffer ratio. |

## 3. Step 1: requirements
> **In one line:** agree on what's in scope and the numbers that drive the design before drawing boxes.
>
> **Picture:** the order form before the kitchen starts cooking.

**Functional (in scope):**
1. Upload a video (large files, unreliable networks), with title, description, tags, thumbnail.
2. Process it into multiple renditions and segments; show status (`processing`, `ready`, `failed`).
3. Watch: start fast, adapt quality, seek anywhere, resume where you left off.
4. Video page: metadata, view count, likes, comments (comments only lightly covered).
5. Search by title/tags; a home feed of recommendations (treated as a separate service).

**Non-functional:**
- **Availability over consistency** for watching: a stale view count is fine; an unplayable video is not.
- **Low startup time** (< 2 s) and **low rebuffer ratio** (< 1% of watch time).
- **Durability**: an accepted upload must never be lost (11 nines in object storage).
- **Cost efficiency**: bandwidth and storage dominate cost; design to minimise origin egress and stored bytes.
- **Scale**: hundreds of millions of daily viewers, hundreds of hours uploaded per minute.

**Out of scope (say so):** ads, monetisation, the recommendation model itself, copyright matching (mention Content ID-style fingerprinting as a pipeline step), live streaming (covered as a difference in §15).

## 4. Step 2: estimates
> **In one line:** storage grows by petabytes per day and peak egress is tens of terabits per second, so the CDN and the bitrate ladder decide the cost.
>
> **Picture:** working out how many delivery vans the pizza chain needs on a Friday night.

Assumptions (stated aloud in the interview): 200 M daily viewers × 40 minutes; 500 hours uploaded per minute; a 5-rung ladder (5000, 2800, 1400, 800, 400 kbps); average delivered bitrate 2 Mbps; peak = 2 × average; 6-second segments; the CDN serves 95% of bytes.

```java
public class Estimates {                                                     // back-of-the-envelope numbers for a video platform
    public static void main(String[] args) {
        long dau = 200_000_000L;                                              // assumption: daily active viewers
        long minutesWatchedPerUser = 40;                                      // assumption: minutes watched per user per day
        long uploadHoursPerMinute = 500;                                      // commonly cited YouTube figure, used as an assumption
        int[] ladderKbps = { 5000, 2800, 1400, 800, 400 };                    // 1080p, 720p, 480p, 360p, 240p (assumed ladder)
        long ladderSum = 0; for (int k : ladderKbps) ladderSum += k;          // all renditions together
        long uploadSecondsPerDay = uploadHoursPerMinute * 3600 * 60 * 24;     // seconds of new video per day
        long storedBytesPerDay = uploadSecondsPerDay * ladderSum * 1000 / 8;  // every rendition stored once
        System.out.println("new video per day      = " + uploadHoursPerMinute * 60 * 24 + " hours");
        System.out.println("ladder total bitrate   = " + ladderSum + " kbps");
        System.out.println("storage per day (1x)   = " + storedBytesPerDay / 1_000_000_000_000L + " TB");
        System.out.println("storage per day (3x)   = " + storedBytesPerDay * 3 / 1_000_000_000_000L + " TB (3 replicas)");
        long watchSecondsPerDay = dau * minutesWatchedPerUser * 60;           // total viewing seconds
        long avgKbps = 2000;                                                  // assumption: average delivered bitrate
        long avgConcurrent = watchSecondsPerDay / 86_400;                     // viewers watching at an average moment
        long peakConcurrent = avgConcurrent * 2;                              // assumption: peak = 2x average
        System.out.println("avg concurrent viewers = " + avgConcurrent);
        System.out.println("peak egress            = " + peakConcurrent * avgKbps / 1_000_000_000L + " Tbps");
        long originPct = 5;                                                   // assumption: CDN serves 95%
        System.out.println("origin egress at 95% CDN hit = " + peakConcurrent * avgKbps * originPct / 100 / 1_000_000L + " Gbps");
        long segSec = 6;                                                      // HLS segment length
        System.out.println("segment requests/s at peak = " + peakConcurrent / segSec);
    }
}
```

Real output (JDK 21):

```text
new video per day      = 720000 hours
ladder total bitrate   = 10400 kbps
storage per day (1x)   = 3369 TB
storage per day (3x)   = 10108 TB (3 replicas)
avg concurrent viewers = 5555555
peak egress            = 22 Tbps
origin egress at 95% CDN hit = 1111 Gbps
segment requests/s at peak = 1851851
```

What the numbers say:
- **Storage:** ~3.4 PB per day of renditions (×3 with replication). Over a year that's over an exabyte, so **storage tiering** (hot SSD/standard, cold infrequent-access, archive for originals) and **not encoding every rung for every video** (encode low rungs first, high rungs only when a video gets views) matter.
- **Egress:** ~22 Tbps at peak. No origin can serve this; only a CDN with many edges (and ISP-embedded caches like Netflix Open Connect) can. Even at 95% hit ratio the origin still serves ~1.1 Tbps.
- **Requests:** ~1.85 M segment requests per second at peak, all cacheable HTTP GETs, which is why HTTP streaming won: ordinary CDNs and HTTP caches work for it.
- **Metadata** is tiny in comparison (a few KB per video), and reads of the video page (title, counts) are high QPS but cacheable.

## 5. Step 3: the API
> **In one line:** uploads are resumable sessions; playback is plain GETs of a manifest and segments from the CDN; everything else is ordinary REST.
>
> **Picture:** the order counter (API) and the shelves of the take-away fridge (CDN).

```text
POST   /v1/uploads                       {filename, size, contentType} -> 201 {uploadId, uploadUrl}
HEAD   /v1/uploads/{id}                   -> 200 Upload-Offset: 47185920      (how much the server has)
PATCH  /v1/uploads/{id}  Upload-Offset: 47185920, body = next bytes -> 204 Upload-Offset: 78643200
POST   /v1/videos                         {uploadId, title, description, tags, visibility} -> 202 {videoId, status:"processing"}
GET    /v1/videos/{id}                    -> {title, status, durationSec, renditions, manifestUrl, viewCount, likeCount}
GET    https://cdn.example.com/v/{id}/master.m3u8      -> list of variants (BANDWIDTH, RESOLUTION, URI)
GET    https://cdn.example.com/v/{id}/720p/index.m3u8  -> list of segments
GET    https://cdn.example.com/v/{id}/720p/seg_00042.m4s -> 6 s of video
POST   /v1/videos/{id}/views              {sessionId, watchedSec, position}  -> 202  (batched, at-least-once)
GET    /v1/search?q=...&cursor=...        -> results page
```

Notes: uploads often go **directly to object storage** with a pre-signed URL (the API server only signs), so gigabytes never pass through your app servers. Playback URLs are signed or tokenised (expiring) so links can't be hot-linked forever.

## 6. Step 4: the data model
> **In one line:** metadata in a sharded database keyed by video id, files in object storage keyed by path, counters in a separate fast store.
>
> **Picture:** the catalogue card, the warehouse shelf and the tally counter are three different things.

| Store | Data | Why this store |
|---|---|---|
| SQL or wide-column, sharded by `video_id` | `videos(video_id, owner_id, title, description, status, duration_sec, created_at, visibility)`, `renditions(video_id, name, codec, bitrate, width, height, manifest_key)` | strongly consistent per video; status transitions need transactions |
| Object storage | `originals/{video_id}/source.mp4`, `v/{video_id}/{rendition}/seg_NNNNN.m4s`, manifests, thumbnails | cheap, durable, HTTP-accessible origin for the CDN |
| Counter store (Redis/Cassandra counters) + batch to warehouse | `views(video_id, shard) → n`, likes | hot writes on viral videos (§12) |
| Search index (Elasticsearch/OpenSearch) | title, tags, description, channel, popularity | full-text search, updated from change events |
| Watch history (wide-column, by `user_id`) | `(user_id, video_id) → position, updated_at` | resume playback, recommendations input |

## 7. Step 5: the high-level design
> **In one line:** an upload path (API → object storage → event → transcoding workers → segments + manifests → `ready`) and a watch path (player → CDN edge → origin on miss), with metadata, counters and search on the side.
>
> **Picture:** the studio's back door (raw footage in) and the shop window (reels out).

```text
UPLOAD PATH
 creator ──(1) POST /uploads──▶ API ──signs URL──▶ creator
 creator ──(2) resumable PUT/PATCH chunks──────────▶ Object storage: originals/
 Object storage ──(3) "upload complete" event──▶ Queue (Kafka/SQS)
 Queue ──▶ Orchestrator: split into chunks (GOP-aligned), fan out jobs
          ──▶ Transcode workers (thousands, spot/preemptible VMs or GPUs)
              each job: (chunk, rendition) → encoded chunk
          ◀── all jobs done: stitch/segment, write manifests, thumbnails, (DRM encrypt)
 Orchestrator ──(4) status=ready──▶ Metadata DB ──change event──▶ Search index, notifications

WATCH PATH
 player ──GET /videos/{id}──▶ API ──▶ Metadata DB (cached)            → manifestUrl (signed)
 player ──GET master.m3u8, segments──▶ CDN edge ──miss──▶ shield/regional cache ──miss──▶ Object storage (origin)
 player ──POST /views (batched)──▶ Ingest ──▶ Kafka ──▶ counter aggregation ──▶ counter store / warehouse
```

Key choices to say out loud: **object storage is the origin** (no custom file servers), **the CDN does almost all delivery**, **transcoding is an asynchronous, idempotent job pipeline**, and **the player, not the server, decides quality**.

## 8. Deep dive: resumable uploads
> **In one line:** the server remembers how many bytes it has durably stored; after any failure the client asks for that offset and continues from there.
>
> **Picture:** a bookmark in a book you're copying by hand: if you're interrupted, you restart from the bookmark, not page 1.

```java
import java.util.*;                                                          // lists

public class ResumableUpload {                                               // tus/GCS-style resumable upload: the server tracks the offset
    static long serverOffset = 0;                                            // bytes the server has durably stored
    static long put(long offset, long len, boolean dropMidway) {             // PATCH /uploads/{id} with Upload-Offset
        if (offset != serverOffset) return -409;                             // client and server disagree: client must ask (HEAD) first
        long stored = dropMidway ? len / 2 : len;                            // connection dies halfway: only part is stored
        serverOffset += stored; return serverOffset;                         // new offset
    }
    public static void main(String[] args) {
        long size = 100, chunk = 30, clientOffset = 0; int attempt = 0;      // a 100 MB file in 30 MB chunks
        while (clientOffset < size) {                                        // upload loop
            attempt++; long len = Math.min(chunk, size - clientOffset);      // next chunk
            boolean drop = attempt == 2;                                     // the second request fails halfway
            long r = put(clientOffset, len, drop);                           // send it
            if (drop) { System.out.println("attempt " + attempt + ": network error after " + (r - clientOffset) + " MB; HEAD says offset=" + serverOffset); clientOffset = serverOffset; continue; } // resume from the server's offset
            System.out.println("attempt " + attempt + ": sent " + len + " MB, server offset=" + r); clientOffset = r;
        }
        System.out.println("complete: " + serverOffset + " MB in " + attempt + " requests, re-sent 0 MB of stored data");
    }
}
```

Real output (JDK 21):

```text
attempt 1: sent 30 MB, server offset=30
attempt 2: network error after 15 MB; HEAD says offset=45
attempt 3: sent 30 MB, server offset=75
attempt 4: sent 25 MB, server offset=100
complete: 100 MB in 4 requests, re-sent 0 MB of stored data
```

- The second request died halfway: the server had stored 15 of its 30 MB. The client asked (`HEAD`) and resumed at 45 MB, re-sending nothing the server already had.
- If the client sends the wrong offset, the server answers `409 Conflict`, and the client must ask again. This is what tus, Google Cloud Storage resumable uploads and S3 multipart uploads (parts + `CompleteMultipartUpload`) all provide in different shapes.
- **Validation** after upload: check the file really is video (probe with ffprobe), size and duration limits, virus/malware scan; a content-hash lets you detect re-uploads of the same file.

## 9. Deep dive: the transcoding pipeline
> **In one line:** split the video into chunks at keyframes, transcode every (chunk × rendition) job in parallel on many workers, then assemble; wall-clock time drops from hours to about the time of one chunk.
>
> **Picture:** a book translated by 50 translators at once, one chapter each, instead of one translator for the whole book.

Encoding cost model in the program: 2 seconds of CPU per second of video per rendition (an assumption; real numbers depend on codec, preset and hardware: AV1 is far slower than H.264).

```java
import java.util.*;                                                          // priority queue

public class TranscodeChunks {                                               // split the upload into chunks, transcode in parallel
    static long makespan(int[] chunkSec, int workers, int renditions, int secPerSecPerRendition) { // greedy: next job to the first free worker
        PriorityQueue<Long> free = new PriorityQueue<>(); for (int w = 0; w < workers; w++) free.add(0L); // when each worker is free
        long end = 0;                                                        // when the last job finishes
        for (int r = 0; r < renditions; r++) for (int c : chunkSec) {        // one job per (chunk, rendition)
            long start = free.poll(), done = start + (long) c * secPerSecPerRendition; // job cost proportional to chunk length
            free.add(done); end = Math.max(end, done);                       // worker busy until done
        }
        return end;                                                          // total wall-clock time
    }
    public static void main(String[] args) {
        int videoSec = 600, ladder = 5, cost = 2;                            // 10-minute video, 5 renditions, 2 s of work per second of video per rendition
        System.out.println("one worker, whole file : " + makespan(new int[] { videoSec }, 1, ladder, cost) + " s");
        for (int chunk : new int[] { 60, 10 }) {                             // chunk sizes in seconds
            int[] cs = new int[videoSec / chunk]; Arrays.fill(cs, chunk);    // equal chunks
            for (int w : new int[] { 10, 50, 300 }) System.out.println(chunk + "s chunks, " + w + " workers: " + makespan(cs, w, ladder, cost) + " s");
        }
    }
}
```

Real output (JDK 21):

```text
one worker, whole file : 6000 s
60s chunks, 10 workers: 600 s
60s chunks, 50 workers: 120 s
60s chunks, 300 workers: 120 s
10s chunks, 10 workers: 600 s
10s chunks, 50 workers: 120 s
10s chunks, 300 workers: 20 s
```

**Dry run (10 s chunks, 300 workers):** 600 / 10 = 60 chunks × 5 renditions = 300 jobs; each job takes 10 × 2 = 20 s; 300 workers run all 300 jobs at once → **20 s** wall clock, versus 6,000 s for one worker on the whole file. With 60 s chunks there are only 10 chunks × 5 = 50 jobs of 120 s each: 50 workers already finish in 120 s, and 300 workers can't help (only 50 jobs exist). **Parallelism is limited by the number of jobs**, so smaller chunks help until per-job overhead (download, startup, keyframe alignment, quality at boundaries) dominates.

Pipeline rules:
- **A DAG, not a script:** validate → split → transcode (fan-out) → assemble/segment → thumbnails, captions, fingerprinting (parallel) → DRM → publish. An orchestrator (Temporal, Step Functions, a custom one over Day 19's scheduler) tracks each step.
- **Idempotent jobs** keyed by `(video_id, chunk, rendition, pipeline_version)`; outputs written to deterministic paths, so a retried job overwrites the same object.
- **Chunk at GOP boundaries** (a GOP is a group of pictures starting with a keyframe) so chunks decode independently.
- **Prioritise:** encode a fast low rung first so the video becomes watchable quickly; add higher rungs and better codecs (VP9/AV1) later, and only for videos that get views (*per-title* or *popularity-based* encoding).
- **Cost:** spot/preemptible instances are fine because jobs are short and retryable.

## 10. Deep dive: segments, manifests and adaptive bitrate
> **In one line:** each rendition is cut into small segments listed in a manifest; the player measures throughput and its buffer and picks the rendition for the next segment.
>
> **Picture:** a car's automatic gearbox: it shifts down on hills (slow network) and up on the motorway, a gear at a time, between segments.

A master playlist (HLS) looks like:

```text
#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
1080p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720
720p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
360p/index.m3u8
```

The player below uses 4 s segments and a ladder of 400–5000 kbps. The *throughput* rule picks the highest rendition under 80% of a smoothed throughput estimate; the *buffer-aware* rule also drops to the lowest rung whenever the buffer is under 8 s. The network trace is a train going into a tunnel (6000 → 1200 → 700 kbps → back).

```java
import java.util.*;                                                          // arrays

public class AbrSimulator {                                                  // adaptive bitrate: throughput rule + buffer rule
    static final int[] LADDER = { 400, 800, 1400, 2800, 5000 };              // kbps renditions
    static final int SEG = 4;                                                // seconds of video per segment

    static int pick(double tputKbps, double buffer, boolean bufferAware) {   // highest rendition we can afford
        double safe = tputKbps * 0.8;                                        // 20% safety margin on the measured throughput
        if (bufferAware && buffer < 8) safe = Math.min(safe, LADDER[0]);     // buffer low: protect playback, go lowest
        int best = 0; for (int i = 0; i < LADDER.length; i++) if (LADDER[i] <= safe) best = i; // highest that fits
        return best;                                                         // index into the ladder
    }
    static void play(int[] bandwidth, boolean bufferAware) {                 // bandwidth per segment download, kbps
        double buffer = 0, tput = 1000; int stalls = 0; double stallSec = 0; StringBuilder q = new StringBuilder(); // player state
        for (int s = 0; s < bandwidth.length; s++) {                         // one segment at a time
            int r = pick(tput, buffer, bufferAware);                         // choose quality
            double dl = (double) LADDER[r] * SEG / bandwidth[s];             // download time in seconds
            if (dl > buffer && s > 0) { stalls++; stallSec += dl - buffer; buffer = 0; } else buffer = Math.max(0, buffer - dl); // playback drains while downloading
            buffer += SEG;                                                   // the new segment is buffered
            tput = 0.5 * tput + 0.5 * bandwidth[s];                          // smoothed throughput estimate (EWMA)
            q.append(LADDER[r] / 100).append(' ');                           // quality in hundreds of kbps
        }
        System.out.printf("%-14s stalls=%d stallSec=%.1f quality(x100kbps)= %s%n", bufferAware ? "throughput+buf" : "throughput", stalls, stallSec, q.toString().trim());
    }
    public static void main(String[] args) {
        int[] net = { 6000, 6000, 6000, 6000, 1200, 700, 700, 700, 3000, 6000, 6000, 6000 }; // a train going into a tunnel
        play(net, false); play(net, true);                                   // compare
    }
}
```

Real output (JDK 21):

```text
throughput     stalls=3 stallSec=7.5 quality(x100kbps)= 8 28 28 28 28 14 14 8 8 14 28 28
throughput+buf stalls=0 stallSec=0.0 quality(x100kbps)= 4 4 4 28 28 14 4 4 4 14 28 28
```

- The throughput-only player keeps fetching 2800 kbps after the network drops (its estimate is smoothed and lags), so its buffer drains and it **stalls 3 times (7.5 s)**.
- The buffer-aware player starts low (fast start), climbs when the buffer is healthy, and drops early when the buffer runs low: **0 stalls**. Real players (BOLA, hybrid rules in dash.js/ExoPlayer/hls.js) combine both signals.
- **Segment length trade-off:** short segments (2 s) switch faster and start faster, but mean more requests and less efficient compression; long (10 s) the opposite. About 4–6 s is common for on-demand.
- **Seeking** = fetch the segment containing that time; **resume** = watch history position.

## 11. Deep dive: CDN caching and popularity
> **In one line:** popularity is so skewed that caching a small fraction of videos at the edge serves most requests, but the long tail still needs the origin, a shield tier and storage tiers.
>
> **Picture:** a corner shop stocks the 100 best-selling items and still covers most customers' baskets.

The program draws 200,000 requests from 10,000 videos with Zipf popularity (s = 1, fixed seed) and replays them against an LRU edge cache of different sizes.

```java
import java.util.*;                                                          // LinkedHashMap as an LRU

public class CdnLru {                                                        // edge cache hit ratio under Zipf-like popularity
    public static void main(String[] args) {
        int videos = 10_000; double s = 1.0; Random rnd = new Random(42);    // catalogue size, Zipf exponent, fixed seed
        double[] cdf = new double[videos]; double sum = 0;                   // popularity: video k has weight 1/k^s
        for (int k = 0; k < videos; k++) { sum += 1 / Math.pow(k + 1, s); cdf[k] = sum; }
        int[] reqs = new int[200_000];                                       // the request trace
        for (int i = 0; i < reqs.length; i++) { int idx = Arrays.binarySearch(cdf, rnd.nextDouble() * sum); reqs[i] = idx < 0 ? -idx - 1 : idx; }
        for (int cap : new int[] { 10, 100, 1000, 5000 }) {                  // cache size in videos
            LinkedHashMap<Integer, Boolean> lru = new LinkedHashMap<>(16, 0.75f, true) { // access order = LRU
                protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) { return size() > cap; } };
            int hits = 0; for (int v : reqs) { if (lru.get(v) != null) hits++; else lru.put(v, true); } // get refreshes recency
            System.out.printf("cache %5d videos (%4.1f%% of catalogue): hit ratio %.1f%%%n", cap, 100.0 * cap / videos, 100.0 * hits / reqs.length);
        }
    }
}
```

Real output (JDK 21):

```text
cache    10 videos ( 0.1% of catalogue): hit ratio 13.0%
cache   100 videos ( 1.0% of catalogue): hit ratio 39.1%
cache  1000 videos (10.0% of catalogue): hit ratio 67.4%
cache  5000 videos (50.0% of catalogue): hit ratio 88.7%
```

- 1% of the catalogue at the edge gives ~39% hits, 10% gives ~67%: big wins from little space, but with diminishing returns. Real hit ratios are higher because one video is thousands of segments requested in order and caches are measured in bytes; the shape of the curve is the point.
- **Shield / mid-tier cache:** edges miss to a regional cache, not the origin, so the origin sees one request per region instead of one per edge.
- **Prefetch / push** popular new releases (Netflix fills ISP caches overnight); **request collapsing** at the edge so 10,000 simultaneous misses for a viral segment become one origin fetch (the stampede from Day 3).
- **Storage tiers:** hot (recent and popular), infrequent-access (old), archive (originals kept for re-encoding with new codecs). A lifecycle job moves objects by last-access age.
- **Multi-CDN:** route users to the cheapest/fastest CDN per region using real-user measurements; signed URLs work across CDNs.

## 12. Deep dive: counting views at scale
> **In one line:** never `UPDATE videos SET views = views + 1` per view; collect events in a log, aggregate in memory over sharded counters, and write in batches; the count is eventually consistent.
>
> **Picture:** a stadium counts entries at 16 gates and adds the gate totals every few minutes instead of everyone shouting at one counter.

```java
import java.util.*;                                                          // maps

public class ViewCounter {                                                   // counting views without a hot row
    public static void main(String[] args) {
        int views = 1_000_000, shards = 16, flushEvery = 1000;               // one viral video, 16 counter shards, flush in batches
        long[] shard = new long[shards]; Random rnd = new Random(7);         // in-memory shard counters
        long dbWritesNaive = views, dbWritesBatched = 0; long[] pending = new long[shards]; // naive: one UPDATE per view
        for (int i = 0; i < views; i++) {                                    // each view event
            int sh = rnd.nextInt(shards); pending[sh]++;                     // random shard spreads the load
            if (pending[sh] == flushEvery) { shard[sh] += pending[sh]; pending[sh] = 0; dbWritesBatched++; } // one UPDATE ... SET n = n + 1000
        }
        for (int sh = 0; sh < shards; sh++) if (pending[sh] > 0) { shard[sh] += pending[sh]; pending[sh] = 0; dbWritesBatched++; } // final flush
        long total = 0; for (long c : shard) total += c;                     // read = sum of shards
        System.out.println("total views      = " + total);
        System.out.println("db writes naive  = " + dbWritesNaive + " (all on one row)");
        System.out.println("db writes batched= " + dbWritesBatched + " (spread over " + shards + " rows)");
    }
}
```

Real output (JDK 21):

```text
total views      = 1000000
db writes naive  = 1000000 (all on one row)
db writes batched= 1008 (spread over 16 rows)
```

- One million views become ~1,008 batched writes over 16 rows instead of a million writes on one hot row.
- **What counts as a view** is a business rule (watched ≥ N seconds, one per session per time window, bot filtering); apply it in the stream processor, dedupe with `(session_id, video_id)` within a window.
- At-least-once delivery from the log means duplicates are possible: dedupe by event id, or accept small over-counting for display and compute exact numbers in the warehouse (batch) for payments to creators.
- Displayed count can lag by seconds or minutes; YouTube famously froze counts while verifying spikes.

## 13. Deep dive: metadata, search and the video page
> **In one line:** the video page is a read-heavy, cacheable aggregation of metadata, counters and recommendations; search is a separate index fed by events.
>
> **Picture:** the shop window display is rebuilt from the stock room, not the stock room itself.

- Metadata DB sharded by `video_id`; a cache (Redis) in front with TTL plus invalidation on update (Day 3 patterns).
- Status machine: `uploading → processing → ready | failed | blocked`; transitions are idempotent and written by the orchestrator.
- Search index updated asynchronously from change events (outbox, Day 20 backend), so a new video appears in search seconds later.
- Thumbnails are small images served by the CDN; A/B testing thumbnails is a product feature worth a sentence.
- Comments: a separate service sharded by `video_id`, paginated by time, with heavy caching for viral videos.

## 14. Deep dive: reliability, security and cost
> **In one line:** design every step to be retried safely, protect content with signed URLs and DRM, and treat bandwidth and storage as the bill to minimise.
>
> **Picture:** the studio keeps the master tapes safe, the shops lock the fridge, and the accountant watches the delivery bill.

- **Failures:** a transcode worker dies → job lease expires and another worker retries (Day 19). A CDN region fails → DNS/anycast steers users elsewhere; players retry a segment from another CDN URL listed in the manifest. Origin bucket region outage → replicated bucket in another region.
- **Security:** signed, expiring playback URLs or tokens; DRM for premium content (keys from a license server, segments encrypted with AES); rate-limit APIs; scan uploads; geo-restrictions at the edge.
- **Cost levers:** better codecs (AV1/VP9 save 30–50% bandwidth vs H.264 at equal quality, at much higher encode cost, so only for popular videos), per-title encoding (fewer bits for simple content like slides), deleting unused rungs, storage tiers, ISP-embedded caches.
- **Observability:** player-side metrics (startup time, rebuffer ratio, average bitrate, errors) sent as beacons, broken down by CDN, ISP, device and region.

## 15. Live streaming: what changes
> **In one line:** live has no time to transcode a whole file, so ingest (RTMP/SRT/WebRTC) is transcoded on the fly into very short segments, and latency becomes the main metric.
>
> **Picture:** a live cricket broadcast versus a recorded film: the kitchen cooks while you eat.

- Ingest server per stream, real-time transcoders (one per rendition), segments of 1–2 s, manifests updated continuously; Low-Latency HLS / chunked CMAF reduce latency to ~2–5 s; WebRTC for sub-second interaction.
- The CDN caches manifests for only a second or so; request collapsing is essential when millions request the same new segment at the same moment.
- DVR window = keep the last N minutes of segments; record to VOD afterwards through the normal pipeline.

## 16. Common mistakes
> **In one line:** what makes interviewers frown.
>
> **Picture:** potholes on the studio road.

1. Streaming the whole MP4 from app servers instead of object storage + CDN.
2. Uploads through the API servers (gigabytes in your JVM heap) instead of pre-signed direct uploads.
3. Transcoding the whole file on one machine: hours of delay; no chunking.
4. Server-side quality choice; the player must adapt.
5. One row `views = views + 1` per view on a viral video.
6. Forgetting the long tail: assuming everything is cached.
7. No idempotency in the pipeline: retries create duplicate renditions or half-written manifests.
8. Ignoring cost: encoding every video in every codec at every rung.
9. Treating view counts as strongly consistent.
10. No player metrics: you can't see buffering in server logs.

## 17. Every-corner checklist
> **In one line:** tick these before you say "that's my design".
>
> **Picture:** the pre-flight list.

- [ ] Requirements, scale numbers and what's out of scope stated.
- [ ] Estimates for storage/day, peak egress, segment QPS.
- [ ] Resumable, direct-to-storage upload; validation and scanning.
- [ ] Chunked, parallel, idempotent transcoding DAG; low rung first.
- [ ] Bitrate ladder, segments, manifests (HLS/DASH, CMAF).
- [ ] Player-side ABR with throughput and buffer; segment length trade-off.
- [ ] CDN with shield tier, request collapsing, signed URLs, multi-CDN.
- [ ] Storage tiers and lifecycle; originals kept for re-encoding.
- [ ] View counting via events, sharded counters, batching, dedupe.
- [ ] Metadata DB sharding, cache, search index fed by events.
- [ ] Failures at each step and how they're retried; player metrics.
- [ ] Live streaming differences if asked.

## 18. Interview questions with answers
> **In one line:** crisp answers you can say in under a minute.
>
> **Picture:** the flash cards.

1. **Why HTTP streaming (HLS/DASH) instead of a custom protocol?** Segments are ordinary cacheable files, so any CDN and HTTP cache can deliver them, firewalls allow them, and the client controls quality.
2. **How does the player pick quality?** It estimates throughput from recent segment downloads and checks its buffer; it picks the highest rendition that fits with a safety margin, dropping early when the buffer is low.
3. **How do you make transcoding fast?** Split at keyframes into chunks and transcode (chunk × rendition) jobs in parallel; publish a low rung first.
4. **How do you handle a 4 GB upload on mobile?** Resumable upload sessions directly to object storage; the client resumes from the server's offset.
5. **How do you count views on a viral video?** Log events, aggregate in a stream processor into sharded counters, write in batches; the displayed count is eventually consistent.
6. **What decides the cost?** Egress bandwidth and storage; levers are CDN hit ratio, codecs, per-title encoding, storage tiers.
7. **What happens on a CDN miss?** The edge asks a regional shield cache, which asks the origin (object storage); request collapsing prevents a stampede.
8. **How are videos protected?** Signed expiring URLs, DRM-encrypted segments with a license server, geo rules at the edge.
9. **Segment length?** 4–6 s for on-demand (balance of requests, compression and switching), 1–2 s or partial segments for low-latency live.
10. **How is live different?** Real-time transcoding, short segments, constantly updating manifests, latency as the key metric.

## 19. Scenario-based questions
> **In one line:** production situations; answer with signal → cause → fix.
>
> **Picture:** the on-call notebook.

1. **Rebuffer ratio doubles in one country only.** Break player metrics down by CDN and ISP; one CDN's region is congested. Shift traffic to another CDN for that region (multi-CDN steering).
2. **A celebrity video gets 10 M views in 10 minutes; the origin bucket throttles.** Edges all miss on new segments at once. Request collapsing at the edges and the shield tier; pre-warm caches for scheduled premieres.
3. **New uploads take 40 minutes to become watchable.** Workers are busy with high-rung AV1 encodes of old videos. Separate priority queues: first low rung of new uploads first; backfill later.
4. **Storage bill grows 30% a month.** Lifecycle policy missing; every rung kept hot forever. Move old renditions to infrequent access, delete rungs nobody watches (regenerate on demand from originals), archive originals.
5. **View counts jump backwards for a minute.** Two aggregation jobs wrote absolute values from different windows. Make writes increments with idempotent batch ids, or single writer per counter shard.
6. **Users on 3G see a long black screen before playback.** First segment is a 1080p rung chosen from an optimistic default. Start at a low rung (or use connection type hints) and climb.
7. **A transcode job is retried and the manifest lists a segment twice.** Non-idempotent assembly. Write segments to deterministic paths and write the manifest once, atomically, after all jobs succeed.
8. **Leaked links to premium videos are shared on forums.** Unsigned permanent URLs. Short-lived signed URLs/tokens bound to the session; DRM for premium.

## 20. Practice tasks
> **In one line:** the 12-problem set is [day-20-practice-problems.md](day-20-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- 3 estimation exercises, 3 design exercises with model answers, 6 Java simulations (bitrate ladder storage, ABR choices, chunked transcoding time, LRU hit ratio, batched counters, resumable upload offsets).

## 21. Quick revision
> **In one line:** the whole design on one screen.
>
> **Picture:** the sticky note.

- Upload: pre-signed, resumable, direct to object storage → event → pipeline.
- Pipeline: validate → split at keyframes → parallel (chunk × rendition) jobs → segments + manifests → ready. Idempotent, low rung first.
- Playback: manifest + segments over HTTP from the CDN; the player's ABR picks quality using throughput and buffer.
- Delivery: CDN + shield + request collapsing; origin = object storage; storage tiers; multi-CDN.
- Counters: events → stream aggregation → sharded batched writes; eventually consistent.
- Numbers: ~3.4 PB/day of renditions, ~22 Tbps peak egress, ~1.9 M segment requests/s (with today's assumptions).
