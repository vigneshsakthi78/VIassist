# System Design Day 82: A Music Streaming Service, like Spotify (the system behind "press play and hear the song at once, on any phone, online or on a plane": a catalog of 100 million tracks in four encodings that is only 1.6 PB, an edge network that sends 4.3 Tbit/s to 28 million people listening at once, a player that fetches the next song before you need it, play events that become royalty payments, and licences that let downloaded music play offline; 200 million daily users; caching 10-second chunks instead of whole files cut origin traffic by 28–29% at the same cache size; prefetching the next track took the median start from 118.6 ms to 5.0 ms; a click farm of 200 accounts earned 14.1 times more under pro-rata royalties than under user-centric ones)

**Goal:**
- Design a music streaming service: the **catalog** (ingesting tracks from labels, encoding them, rights per country), **playback** (getting audio to the player fast and smoothly), the **edge** (CDN and caching), **offline** downloads, the **play events** that count streams, and the **royalties** paid from them; plus search, playlists and libraries at a sketch level.
- Know the trade-offs: whole files against chunks at the edge, prefetching against wasted bytes, bitrate tiers against network quality, one global catalog against per-country rights, pro-rata against user-centric payouts, licence lifetimes against users on planes.
- Ready for: "Design Spotify", "How does a music player start a song instantly?", "How do you count streams for royalties?", "How do offline downloads work?", "How do you stop stream fraud?", "How is music different from video streaming?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real music service, CDN, label or listener data was involved: sizes, habits, popularity laws and latencies are assumptions fed to arithmetic or to seeded simulations. What I say about real products (Spotify, its history of peer-to-peer delivery, Ogg Vorbis and AAC encodings, royalty models, DRM) is as I know it.
- `MusicEstimates` and `MusicSim` print the same output every run: the same md5 on 6 runs (`d6a40b3f` and `0f8a9015`), and the pasted outputs are a 7th.
- `MusicBench` counts real CSV play events in memory three ways; its times are ranges over 7 runs (6 before the build plus the one pasted). Its counts are the same on every run.
- **The simulations (`MusicSim`):**
  - **A, an edge cache:** 300,000 tracks (a scaled-down edge) of 210 s at 160 kbit/s (4.2 MB), popularity Zipf-like with exponent 0.9, 1,500,000 plays. A play lasts: 25% are skipped within 30 s, 60% play to the end, 15% stop somewhere after 30 s. The LRU cache holds a fixed number of bytes and stores either whole files (a miss fetches all 4.2 MB) or 10-second chunks of 200 KB.
  - **B, time to first sound:** 400,000 track starts in sessions of 15 starts on average; 70% of starts inside a session are the next track in the queue, 30% are a jump (search, a tap on another song). Fetching the first 2 s (40 KB) costs a round trip (median 30 ms, σ 0.5), the transfer (bandwidth median 10 Mbit/s, σ 0.8) and, on an edge miss, an origin fetch (median 120 ms, σ 0.4); the edge hit rate for a first chunk is A's at a 5% cache. A prefetched start costs 5 ms.
  - **C, royalties:** 100,000 listeners whose monthly hours are lognormal (median 30 h, σ 1.0, at most 720), 5 genres of 2,000 artists each with Zipf popularity, 70% of each listener's plays from a favourite genre; listeners above 100 hours a month favour genre 0 (sleep and ambient playlists). Plus 200 bot accounts that play one artist 24 hours a day. Everyone pays $10, of which 70% is paid out.
  - **D, offline licences:** 1,000,000 devices over 90 days; 70% are online on 90% of days, 20% on 20%, 10% on 2%; a licence lasts 30 days and is renewed whenever the device is online and the licence is at least 7 days old.
- **What I changed after a run:** the first version of B counted a prefetch as wasted twice when a session ended (once at the end of the track and again at the next start), which reported 41–42% wasted; the fixed count is 35%.
- **What the runs showed:**
  - **Sizing:** 200,000,000 daily users listening 100 minutes are 5.7 billion track plays a day, 13.9 million listeners at once on average and 27.8 million at peak; at 154.8 kbit/s on average that is 4.30 Tbit/s and 23.2 PB a day. The whole catalog, 100,000,000 tracks in four encodings, is 1.58 PB: a day of egress is 15 times the catalog.
  - **Edge:** at the same cache size, chunks and whole files had nearly the same byte hit rate (53.4% at a 5% cache), but whole files fetched 0.65 KB from the origin for every KB served against 0.47 for chunks, because a skipped song still pulled the whole file.
  - **Start:** with no prefetch the median start was 118.6 ms and the 99th percentile 390.6 ms; prefetching when a track starts made 65.2% of starts instant and the median 5.0 ms, at the price of 35% of prefetches never used.
  - **Royalties:** the bots made 2.8% of all plays and got $19,776 under pro-rata against $1,400 (their own fees) under user-centric; the sleep genre, favoured by heavy listeners, got 34.5% of the money pro-rata against 14.0% user-centric.
  - **Offline:** 101,988 licence renewals a day for a million devices, and 10.2% of devices lost offline playback at least once in 90 days.
  - **Timed:** counting plays with the 30-second rule took 234.5–272.8 ns an event with `String.split` and a `HashMap`, and 78.2–90.6 ns with hand parsing and a primitive table: a fraction of one core for the 211,640 events a second at peak. Counting is cheap; deciding what counts is the hard part.
- It builds on Day 20 (video streaming), Day 33 (CDN), Day 47 (like and view counters), Day 54 (recommendations), Day 17 (payments), Day 48 (search), Day 81 (photo sharing: the same edge arithmetic) and Day 78 (secrets and keys).

---

## 1. The problem
> **In one line:** let anyone press play on any of 100 million songs and hear it within a blink, keep playing through tunnels and on planes, and pay the right people for every play that counts.
>
> **Picture:** a city's radio station that has every record ever made, a courier on every street corner with copies of the popular ones, a jukebox in every pocket that already has the next record cued, and an accountant who reads the play log and writes the cheques.

- **What users do:** search, browse and press play; listen to albums, playlists and radio-like mixes; skip a lot; like songs; build playlists; download for offline; switch between phone, laptop, car and speaker.
- **What the system stores:** the audio of each track in several encodings, the catalog metadata (artists, albums, credits, rights by country, release dates), users' libraries and playlists, and an enormous log of play events.
- **What makes it hard:** start-up time (people notice a quarter of a second), the long tail of a huge catalog, constant skips, mobile networks, licences that differ by country and expire, and money that depends on counting plays correctly and resisting fraud.
- **How it differs from video (Day 20):** audio is small (160 kbit/s against several Mbit/s), so the catalog fits in a few petabytes and phones can cache hours of it; tracks are short, so starts and skips are far more frequent than for films; and the money follows each play, not a subscription alone.
- **Out of scope today:** the recommendation models (Day 54), podcasts and video podcasts, live audio rooms, the ad-supported tier's ad server (Day 65).

## 2. Key definitions
> **In one line:** encoding and bitrate, chunk, edge cache, prefetch, gapless playback, play event and stream, the 30-second rule, pro-rata and user-centric royalties, DRM licence, territory rights.
>
> **Picture:** the labels on the station's record sleeves and ledgers.

- **Encoding, bitrate:** a compressed audio format at a target rate: here 24 kbit/s (a data-saver), 96 (low), 160 (normal) and 320 kbit/s (very high). As I know it, Spotify has used Ogg Vorbis and AAC, and more recently lossless for some tiers.
- **Chunk:** a fixed piece of a track's file (10 s, 200 KB here) fetched with an HTTP range request; the unit the edge caches and the player buffers.
- **Edge cache (CDN PoP):** servers near listeners that keep popular chunks; the **origin** is object storage behind them.
- **Prefetch:** fetching the start of the next track in the queue before the current one ends, so it starts at once.
- **Gapless playback:** one track flows into the next without silence, which needs the next track's first audio already decoded.
- **Play event, stream:** the log record of what was played and for how long; a **stream** is a play that counts for royalties.
- **The 30-second rule:** the common industry convention, as I know it, that a play counts as a stream once at least 30 s have been played.
- **Pro-rata royalties:** all the money in a month is pooled and split by each rights holder's share of all streams. **User-centric:** each subscriber's money is split by that subscriber's own listening.
- **DRM licence:** a key, encrypted for one device, that lets it decrypt downloaded tracks until an expiry; the player must come online to renew it.
- **Territory rights:** which tracks may be played in which countries, from which date, under which label agreement; they change daily.

## 3. Step 1: requirements
> **In one line:** start fast, never stutter, work offline, respect rights by country, and count every stream once and only once.
>
> **Picture:** the station's promise card.

- **Functional:**
  - Play any licensed track in the listener's country, at a quality the network can carry; seek; skip; gapless albums.
  - Search and browse; libraries, likes and playlists, shared and collaborative.
  - Download playlists and albums for offline listening on a few devices per account.
  - Continue on another device ("Connect"): the state of the queue follows the user.
  - Count streams per track, per country and per day, and produce monthly royalty statements per rights holder.
- **Non-functional:**
  - **Start time:** median under about 250 ms from press to sound, much less for the next track in a queue.
  - **Smoothness:** almost no rebuffering; quality steps down before the buffer runs dry.
  - **Availability:** playback keeps working when parts of the backend are down (cached metadata, cached audio, offline licences).
  - **Correctness of money:** every stream counted once, auditable, with fraud removed before payouts.
  - **Scale:** 200 million daily users, 28 million at once at peak, 100 million tracks.

## 4. Step 2: estimates
> **In one line:** listening hours give plays, listeners at once and egress; the catalog is small; play events are many but small.
>
> **Picture:** the station manager's notebook.

```java
public class MusicEstimates {                                                    // back-of-the-envelope sizing for a music streaming service; every input is an assumption
    public static void main(String[] a) {
        long dau = 200_000_000L, minutes = 100, trackSec = 210; double peak = 2.0;
        double streams = dau * minutes * 60.0 / trackSec;                        // plays a day if every play were a whole track
        double concAvg = dau * minutes / 1440.0, concPeak = concAvg * peak;
        System.out.printf("listening: %,d daily users x %d minutes = %,.0f track plays a day of %d s each (%,.0f a second on average); %,.0f listeners at once on average, %,.0f at a %.0fx peak%n",
            dau, minutes, streams, trackSec, streams / 86_400, concAvg, concPeak, peak);
        int[] kbps = {24, 96, 160, 320}; double[] mix = {0.05, 0.35, 0.45, 0.15};
        double avgKbps = 0; for (int i = 0; i < 4; i++) avgKbps += kbps[i] * mix[i];
        System.out.printf("bitrate mix 24/96/160/320 kbit/s at 5/35/45/15%%: %.1f kbit/s on average; egress at peak %,.2f Tbit/s; %,.1f PB a day%n",
            avgKbps, concPeak * avgKbps / 1e9, concAvg * avgKbps * 1000 / 8 * 86_400 / 1e15);
        long tracks = 100_000_000L; double perTrack = trackSec * (24 + 96 + 160 + 320) * 1000 / 8.0;
        System.out.printf("catalog: %,d tracks x 4 encodings = %,.2f MB a track, %,.2f PB in all, %,.2f PB stored 3 times; new tracks at 100,000 a day add %,.1f TB a day%n",
            tracks, perTrack / 1e6, tracks * perTrack / 1e15, tracks * perTrack * 3 / 1e15, 100_000 * perTrack / 1e12);
        System.out.printf("so one day of egress is %.0f times the whole catalog: the problem is delivery, not storage%n", concAvg * avgKbps * 1000 / 8 * 86_400 / (tracks * perTrack));
        double events = streams * 1.6;                                           // a play makes start, progress and end events; skips make fewer, so 1.6 on average
        System.out.printf("play events at 1.6 a play, 200 bytes each: %,.0f a day, %,.0f a second at peak, %,.0f GB a day, %,.1f TB a year%n",
            events, events / 86_400 * peak, events * 200 / 1e9, events * 200 * 365 / 1e12);
        double month = streams * 30; long subs = 120_000_000L; double fee = 10, pool = subs * fee * 0.70;
        System.out.printf("royalties: %,.0f plays a month; %,d subscribers x $%.0f x 70%% paid out = $%,.0f a month, $%.5f a play on average (pro-rata)%n",
            month, subs, fee, pool, pool / month);
        long playlists = 5_000_000_000L, plRow = 2_000;
        System.out.printf("playlists: %,d at %,d bytes each (about 30 track ids, a name and an owner) = %,.0f TB; libraries and likes are rows of the same size order%n", playlists, plRow, playlists * plRow / 1e12);
        long searchPerUser = 3;
        System.out.printf("search: %d queries a user a day = %,d a day, %,.0f a second at peak%n", searchPerUser, dau * searchPerUser, dau * searchPerUser / 86_400.0 * peak);
    }
}
```

Real output (JDK 21):

```text
listening: 200,000,000 daily users x 100 minutes = 5,714,285,714 track plays a day of 210 s each (66,138 a second on average); 13,888,889 listeners at once on average, 27,777,778 at a 2x peak
bitrate mix 24/96/160/320 kbit/s at 5/35/45/15%: 154.8 kbit/s on average; egress at peak 4.30 Tbit/s; 23.2 PB a day
catalog: 100,000,000 tracks x 4 encodings = 15.75 MB a track, 1.58 PB in all, 4.73 PB stored 3 times; new tracks at 100,000 a day add 1.6 TB a day
so one day of egress is 15 times the whole catalog: the problem is delivery, not storage
play events at 1.6 a play, 200 bytes each: 9,142,857,143 a day, 211,640 a second at peak, 1,829 GB a day, 667.4 TB a year
royalties: 171,428,571,429 plays a month; 120,000,000 subscribers x $10 x 70% paid out = $840,000,000 a month, $0.00490 a play on average (pro-rata)
playlists: 5,000,000,000 at 2,000 bytes each (about 30 track ids, a name and an owner) = 10 TB; libraries and likes are rows of the same size order
search: 3 queries a user a day = 600,000,000 a day, 13,889 a second at peak
```

- **Delivery dominates:** 4.30 Tbit/s at peak and 23.2 PB a day, against a 1.58 PB catalog. The edge, not storage, is the cost and the engineering.
- **Plays are frequent:** 66,138 track starts a second on average, each a chance to be slow; this is why start time gets more attention than in video.
- **Events are a big-data pipeline, not a database:** 9.1 billion events a day (1.8 TB) go to a log, then to batch and streaming jobs.
- **The money per play is tiny:** $0.0049 a play on average under these assumptions, so a fraud of a few percent of plays is real money, and counting rules matter.
- **Metadata is small:** 10 TB of playlists, which a sharded database handles easily.

## 5. Step 3: the API
> **In one line:** a handful of calls: what to play and where its bytes are, the bytes themselves from the edge, events back, and the library.
>
> **Picture:** the counter, the courier's door and the post box for play reports.

```text
GET  /v1/tracks/{id}/playback?country=IN&quality=normal     -> { fileId, codec, bitrate, sizeBytes, chunkSize, cdnUrls[] (signed, short-lived), keyId, gain }
GET  https://edge.example/audio/{fileId}   Range: bytes=0-204799   -> 206 Partial Content (encrypted audio)
POST /v1/licences   { deviceId, keyIds[] }                       -> { licence (encrypted for the device), expiresAt }
POST /v1/events     [ { eventId, deviceId, trackId, fileId, startedAt, msPlayed, reason: "trackdone|skip|...", offline: bool } ... ]   -> 202
GET  /v1/me/playlists?cursor=...                                -> { items[], nextCursor }
PUT  /v1/playlists/{id}/tracks   { snapshotId, ops: [ { insert|remove|move ... } ] }   -> { snapshotId }
GET  /v1/search?q=...&types=track,artist,album                  -> results
```

- **Playback and bytes are separate:** the backend decides what may be played and returns signed edge URLs; the bytes never pass through API servers.
- **Range requests:** the player asks for the first chunk, then the next ones ahead of the play position, and can seek by asking for a later range.
- **Events are batched and idempotent:** an `eventId` per event lets the pipeline drop duplicates when a phone retries after being offline for a week.
- **Playlists use a snapshot id:** edits name the version they were made on, so two collaborators' edits are merged or rejected, not silently lost.

## 6. Step 4: the data model
> **In one line:** the catalog and rights in a few databases, audio files in object storage by content id, libraries sharded by user, and events in a log.
>
> **Picture:** the record library's index cards, the vault, the listeners' shelves and the play ledger.

```text
track      (trackId, isrc, title, artistIds[], albumId, durationMs, explicit, ...)
file       (fileId, trackId, codec, bitrate, sizeBytes, contentHash)      -- object storage key = fileId
rights     (trackId, territory, availableFrom, availableTo, labelId, ...)  -- read on every playback request; cached
playlist   (playlistId, ownerId, name, snapshotId, trackIds[], collaborative)   -- sharded by playlistId
library    (userId, itemType, itemId, addedAt)                             -- sharded by userId
event log  (eventId, deviceId, userId, trackId, msPlayed, country, startedAt, offline, ...)   -- append-only, partitioned by day
streams    (day, trackId, country, streams, msPlayed)                      -- the counted result, from the log
statement  (month, rightsHolderId, territory, streams, amount)            -- royalty output, audited
```

- **The catalog is read-mostly and global;** rights change daily and are cached per region with a short lifetime.
- **Audio files are immutable;** a re-master is a new `fileId`, so edge copies never need purging.
- **The event log is the source of truth for money;** the stream counts and statements are derived from it and can be recomputed.

## 7. Step 5: the high-level design
> **In one line:** ingest and encode once, serve from edges, decide playback centrally, log every event, and compute money in batch.
>
> **Picture:** the record press, the couriers, the station's switchboard and the accountant's office.

```text
labels -> ingestion (validate, encode 4 bitrates, loudness, fingerprint) -> object storage (origin) ----+
                                                                                                        v
player -- playback API (rights, quality, signed URLs, keys) --> edges / CDN (chunk cache) <--- shield <--- origin
  |  \-- licences (DRM keys for offline)
  \---- events (batched, idempotent) --> log (Kafka-like) --> stream counting (streaming + daily batch) --> fraud filter --> royalties (monthly)
                                                         \--> recommendations, charts, artist dashboards
library / playlists service (sharded DB) <-- player;  search index <-- catalog
```

- **Ingestion** turns a label's delivery (lossless audio plus metadata and rights) into the encodings, measures loudness so tracks play at the same level, and fingerprints the audio to catch duplicates and stolen uploads.
- **The playback API** is the only place that decides: is this track licensed here, for this account, at which quality, with which key. It is on the path of every play, so it is cached and spread across regions.
- **Edges** serve chunks; a shield in each region absorbs misses (Day 81's celebrity-post arithmetic applies to a new album at midnight).
- **Events** go into a log; the streaming job gives near-real-time counts for dashboards, the daily batch gives the counts that money is paid on.

## 8. Deep dive: the edge and the shape of a play
> **In one line:** a quarter of plays are skipped in 30 s, so cache chunks, not files, and keep the first chunks of everything popular.
>
> **Picture:** a courier who carries the first page of every popular score and fetches the rest only if the musician keeps playing.

```java
import java.util.*;

public class MusicSim {                                                          // seeded simulations for a music streaming service; every rate, size and habit is an assumption
    static double[] zipfCum(int n, double s) { double[] c = new double[n]; double acc = 0; for (int i = 0; i < n; i++) { acc += 1 / Math.pow(i + 1, s); c[i] = acc; } for (int i = 0; i < n; i++) c[i] /= acc; return c; }
    static int draw(double[] cum, Random r) { int i = Arrays.binarySearch(cum, r.nextDouble()); return i >= 0 ? i : Math.min(cum.length - 1, -i - 1); }
    static double pct(double[] v, double p) { double[] c = v.clone(); Arrays.sort(c); return c[(int) Math.min(c.length - 1, Math.floor(p * c.length))]; }
    static double ln(Random r, double median, double sigma) { return median * Math.exp(sigma * r.nextGaussian()); }
    static final int TRACK_S = 210, CHUNK_S = 10, CHUNKS = TRACK_S / CHUNK_S, CHUNK_KB = 200;   // 160 kbit/s = 20 KB a second
    static double listened(Random r) {                                          // seconds played: 25% skipped in the first 30 s, 60% played to the end, 15% stopped somewhere after 30 s
        double u = r.nextDouble();
        return u < 0.25 ? 1 + r.nextDouble() * 29 : u < 0.85 ? TRACK_S : 30 + r.nextDouble() * (TRACK_S - 30);
    }

    // ---------- A: an edge cache, whole files against 10-second chunks ----------
    static long[] edge(double[] cum, long capKB, boolean chunked, long seed, int plays) {
        Random r = new Random(seed); LinkedHashMap<Long, Integer> lru = new LinkedHashMap<>(1 << 16, 0.75f, true);
        long used = 0, servedKB = 0, hitKB = 0, originKB = 0, firstHits = 0;
        for (int p = 0; p < plays; p++) {
            int track = draw(cum, r); double sec = listened(r); int need = (int) Math.ceil(sec / CHUNK_S); servedKB += (long) need * CHUNK_KB;
            if (!chunked) {
                long key = track; int kb = CHUNKS * CHUNK_KB;
                if (lru.get(key) != null) { hitKB += (long) need * CHUNK_KB; firstHits++; continue; }
                originKB += kb; lru.put(key, kb); used += kb;                    // a miss fetches the whole file
            } else {
                for (int c = 0; c < need; c++) {
                    long key = (long) track * CHUNKS + c;
                    if (lru.get(key) != null) { hitKB += CHUNK_KB; if (c == 0) firstHits++; continue; }
                    originKB += CHUNK_KB; lru.put(key, CHUNK_KB); used += CHUNK_KB;
                }
            }
            for (Iterator<Map.Entry<Long, Integer>> it = lru.entrySet().iterator(); used > capKB && it.hasNext(); ) { used -= it.next().getValue(); it.remove(); }
        }
        return new long[] { servedKB, hitKB, originKB, firstHits };
    }

    // ---------- B: time to first sound, with and without prefetching the next track ----------
    static double fetchMs(Random r, double edgeHit) {                          // the first 2 s of audio (40 KB): a round trip, the transfer, and an origin fetch on a miss
        double rtt = ln(r, 30, 0.5), mbit = ln(r, 10, 0.8), ms = rtt + 40 * 8 / mbit;
        if (r.nextDouble() > edgeHit) ms += ln(r, 120, 0.4);
        return ms;
    }
    static double[] startup(int mode, long seed, int starts, double edgeHit) {   // mode 0: none; 1: prefetch the next track 30 s before the end; 2: as soon as a track starts
        Random r = new Random(seed); double[] lat = new double[starts]; boolean prefetched = false; long wasted = 0, fetched = 0, instant = 0;
        boolean newSession = true;
        for (int i = 0; i < starts; i++) {
            boolean next = !newSession && r.nextDouble() < 0.70;                // 70% of starts inside a session are the next track in the queue; 30% are a jump
            if (next && prefetched) { lat[i] = 5; instant++; }                  // decoding from memory: about 5 ms
            else { lat[i] = fetchMs(r, edgeHit) + 5; if (prefetched) wasted++; }
            double sec = listened(r); newSession = r.nextDouble() < 1.0 / 15;  // sessions of 15 starts on average
            prefetched = mode == 2 || (mode == 1 && sec >= TRACK_S - 30);
            if (prefetched) fetched++;                                          // a prefetch is wasted when the next start doesn't use it (a jump or a new session)
        }
        return new double[] { pct(lat, 0.5), pct(lat, 0.95), pct(lat, 0.99), instant * 100.0 / starts, fetched, wasted };
    }

    // ---------- C: royalties, pro-rata against user-centric, with a click farm ----------
    static void royalties() {
        Random r = new Random(823); int users = 100_000, bots = 200, genres = 5, perGenre = 2_000; double fee = 10 * 0.70;
        double[] cum = zipfCum(perGenre, 1.0); long[] plays = new long[genres * perGenre + 1]; double[] userCentric = new double[plays.length];
        long total = 0, top1 = 0; long[] userPlays = new long[users + bots];
        for (int u = 0; u < users + bots; u++) {
            boolean bot = u >= users; double hours = bot ? 720 : Math.min(720, ln(r, 30, 1.0));
            int fav = hours > 100 ? 0 : 1 + r.nextInt(genres - 1);              // heavy listeners favour genre 0 (sleep and ambient playlists left on all night)
            int n = (int) (hours * 3600 / TRACK_S); userPlays[u] = n; total += n;
            Map<Integer, Integer> mine = new HashMap<>();
            for (int k = 0; k < n; k++) {
                int a = bot ? genres * perGenre : (r.nextDouble() < 0.7 ? fav : r.nextInt(genres)) * perGenre + draw(cum, r);
                plays[a]++; mine.merge(a, 1, Integer::sum);
            }
            for (Map.Entry<Integer, Integer> e : mine.entrySet()) userCentric[e.getKey()] += fee * e.getValue() / n;
        }
        long[] sorted = userPlays.clone(); Arrays.sort(sorted); for (int i = 0; i < (users + bots) / 100; i++) top1 += sorted[sorted.length - 1 - i];
        double pool = fee * (users + bots);
        System.out.printf("  %,d listeners (median 30 hours a month) and %d bot accounts playing one artist all month: %,d plays; the top 1%% of accounts made %.1f%% of them; pool $%,.0f%n",
            users, bots, total, top1 * 100.0 / total, pool);
        double fraudPro = pool * plays[plays.length - 1] / total;
        System.out.printf("  the click-farm artist: %.1f%% of all plays; pro-rata pays it $%,.0f, user-centric $%,.0f (the bots' own fees), %.1f times less%n",
            plays[plays.length - 1] * 100.0 / total, fraudPro, userCentric[plays.length - 1], fraudPro / userCentric[plays.length - 1]);
        System.out.println("  genre   share of pro-rata   share of user-centric");
        for (int g = 0; g < genres; g++) {
            double pro = 0, uc = 0; for (int a = g * perGenre; a < (g + 1) * perGenre; a++) { pro += pool * plays[a] / total; uc += userCentric[a]; }
            System.out.printf("  %d%s         %5.1f%%              %5.1f%%%n", g, g == 0 ? " (sleep)" : "        ", pro * 100 / pool, uc * 100 / pool);
        }
    }

    // ---------- D: offline downloads and their licences ----------
    static void licences() {
        Random r = new Random(824); int devices = 1_000_000, days = 90, valid = 30, renewAfter = 7; long renewals = 0, lostAny = 0, lostDays = 0;
        for (int d = 0; d < devices; d++) {
            double u = r.nextDouble(), online = u < 0.70 ? 0.9 : u < 0.90 ? 0.2 : 0.02;   // 70% online most days, 20% now and then, 10% almost never
            int age = 0; boolean lost = false;
            for (int day = 0; day < days; day++) {
                if (r.nextDouble() < online && age >= renewAfter) { age = 0; renewals++; }   // online and the licence is a week old: renew
                else age++;
                if (age > valid) { lost = true; lostDays++; }
            }
            if (lost) lostAny++;
        }
        System.out.printf("  %,d devices, licences valid %d days, renewed when online and older than %d days: %,.0f renewals a day; %.1f%% of devices lost offline playback at least once in %d days (%.1f%% of device-days)%n",
            devices, valid, renewAfter, renewals / (double) days, lostAny * 100.0 / devices, days, lostDays * 100.0 / ((double) devices * days));
    }

    public static void main(String[] a) {
        System.out.println("== A. An edge cache: whole files against 10-second chunks (300,000 tracks, Zipf 0.9; 1,500,000 plays; 25% skipped in 30 s) ==");
        double[] cum = zipfCum(300_000, 0.9); long catKB = 300_000L * CHUNKS * CHUNK_KB; double chunk0 = 0;
        System.out.println("  cache (share of catalog)   byte hit: whole / chunks   origin KB per KB served: whole / chunks (chunks less)   first chunk hit: whole / chunks");
        for (double share : new double[] { 0.01, 0.05, 0.20 }) {
            long[] w = edge(cum, (long) (catKB * share), false, 821, 1_500_000), c = edge(cum, (long) (catKB * share), true, 821, 1_500_000);
            System.out.printf("  %4.0f%%                        %5.1f%% / %5.1f%%             %5.2f / %5.2f (%4.1f%%)                %5.1f%% / %5.1f%%%n", share * 100,
                w[1] * 100.0 / w[0], c[1] * 100.0 / c[0], w[2] / (double) w[0], c[2] / (double) c[0], 100 - 100.0 * (c[2] / (double) c[0]) / (w[2] / (double) w[0]), w[3] * 100.0 / 1_500_000, c[3] * 100.0 / 1_500_000);
            if (share == 0.05) chunk0 = c[3] / 1_500_000.0;
        }
        System.out.printf("%n== B. Time to first sound (400,000 starts; edge hit for the first chunk %.1f%%, from A at 5%%) ==%n", chunk0 * 100);
        String[] modes = { "no prefetch", "prefetch 30 s before the end", "prefetch when a track starts" };
        for (int m = 0; m < 3; m++) {
            double[] s = startup(m, 822, 400_000, chunk0);
            System.out.printf("  %-30s p50 %6.1f ms  p95 %6.1f ms  p99 %6.1f ms  instant %5.1f%%  prefetches %,.0f, wasted %,.0f (%.0f%%)%n", modes[m], s[0], s[1], s[2], s[3], s[4], s[5], s[4] == 0 ? 0 : s[5] * 100 / s[4]);
        }
        System.out.println("\n== C. Royalties: pro-rata against user-centric ==");
        royalties();
        System.out.println("\n== D. Offline downloads ==");
        licences();
    }
}
```

Real output (JDK 21):

```text
== A. An edge cache: whole files against 10-second chunks (300,000 tracks, Zipf 0.9; 1,500,000 plays; 25% skipped in 30 s) ==
  cache (share of catalog)   byte hit: whole / chunks   origin KB per KB served: whole / chunks (chunks less)   first chunk hit: whole / chunks
     1%                         36.9% /  37.0%              0.88 /  0.63 (28.8%)                 36.9% /  39.7%
     5%                         53.4% /  53.4%              0.65 /  0.47 (28.7%)                 53.4% /  56.7%
    20%                         70.9% /  70.6%              0.41 /  0.29 (27.9%)                 70.9% /  74.2%

== B. Time to first sound (400,000 starts; edge hit for the first chunk 56.7%, from A at 5%) ==
  no prefetch                    p50  118.6 ms  p95  297.7 ms  p99  390.6 ms  instant   0.0%  prefetches 0, wasted 0 (0%)
  prefetch 30 s before the end   p50   55.8 ms  p95  268.2 ms  p99  361.0 ms  instant  40.7%  prefetches 249,754, wasted 86,974 (35%)
  prefetch when a track starts   p50    5.0 ms  p95  233.5 ms  p99  329.1 ms  instant  65.2%  prefetches 400,000, wasted 139,051 (35%)

== C. Royalties: pro-rata against user-centric ==
  100,000 listeners (median 30 hours a month) and 200 bot accounts playing one artist all month: 87,546,574 plays; the top 1% of accounts made 10.4% of them; pool $701,400
  the click-farm artist: 2.8% of all plays; pro-rata pays it $19,776, user-centric $1,400 (the bots' own fees), 14.1 times less
  genre   share of pro-rata   share of user-centric
  0 (sleep)          34.5%               14.0%
  1                  15.5%               21.3%
  2                  15.7%               21.5%
  3                  15.8%               21.5%
  4                  15.7%               21.5%

== D. Offline downloads ==
  1,000,000 devices, licences valid 30 days, renewed when online and older than 7 days: 101,988 renewals a day; 10.2% of devices lost offline playback at least once in 90 days (3.7% of device-days)
```

- **Whole files and chunks hit about equally (A),** 36.9–37.0%, 53.4% and 70.6–70.9% of bytes at caches of 1%, 5% and 20% of the catalog. The difference is in what a miss costs: a whole-file cache pulled 0.88, 0.65 and 0.41 KB from the origin per KB served, against 0.63, 0.47 and 0.29 for chunks, because every skipped song still fetched all 4.2 MB. That is 27.9–28.8% less origin traffic for the same cache.
- **First chunks matter most:** the chunk cache hit the first chunk of a play 39.7%, 56.7% and 74.2% of the time, more than its byte hit rate, because every play needs the first chunk and only some need the last. A real edge can go further and keep first chunks longer than later ones (practice C2).
- **The head is small:** with Zipf 0.9, a cache holding 5% of the catalog serves over half the bytes; a phone that caches the songs its owner plays most serves many plays with no network at all.
- **Peer-to-peer:** as I know it, Spotify's early desktop client fetched much of its audio from other listeners' caches and dropped it around 2014, once CDN capacity became cheap enough. It is a good interview aside on how egress cost shaped the design.

## 9. Deep dive: starting a song in a blink
> **In one line:** prefetch the next track's first seconds while the current one plays, buffer enough to survive a tunnel, and step quality down before the buffer empties.
>
> **Picture:** the jukebox that already has the next record on a second turntable.

- **Prefetch wins the median (B):** no prefetch: median 118.6 ms, p99 390.6 ms. Prefetching 30 s before the end made 40.7% of starts instant (median 55.8 ms), but skipped songs never got there. Prefetching as soon as a track starts made 65.2% instant and the median 5.0 ms; the p99 stayed at 329.1 ms because jumps (searches, taps) can't be predicted.
- **The price:** 35% of prefetches were never used (a jump or the end of a session). At 40 KB each that is cheap; prefetching whole tracks would not be. Prefetch the first chunk early, the rest only when the current track is nearly done.
- **Jumps:** for search results and tapped tracks, the levers are a fast edge (first-chunk hit rate), a small first range so the first bytes arrive in one round trip, and starting at a low bitrate and switching up.
- **Buffering and quality:** keep 10–30 s ahead on a good network, more on a train; measure throughput per chunk and drop to 96 or 24 kbit/s before the buffer runs dry, as video players do (Day 20), but with much smaller steps.
- **Gapless:** decode the next track's start before the current one ends; this needs the prefetch anyway.
- **On the phone:** a disk cache of recently played chunks (a few GB) serves repeat listens with no network, which is why people's favourite songs start instantly even on a bad connection.

## 10. Deep dive: play events, counting streams and royalties
> **In one line:** log every event with an id, count streams in batch with clear rules, remove fraud, then split the money; the split rule changes who gets paid.
>
> **Picture:** the accountant reading the play log, crossing out the forged entries, and writing the cheques.

- **Events:** the player sends start, progress and end events with `msPlayed` and an `eventId`; offline plays are queued on the phone and sent later. The pipeline deduplicates by `eventId` (a phone that retries must not double-count), then applies the rules: at least 30 s, one stream per play, plays by rights territory.
- **Counting is cheap (section 12):** a fraction of a core counts the 211,640 events a second at peak; the work is in deduplication over days of late events, joins with the catalog and rights, and fraud detection.
- **Fraud:** click farms and bot accounts stream tracks on loop to collect payouts. Signals: accounts that play 24 hours a day, the same tracks in the same order, many accounts on few devices or IPs, payment cards shared across accounts, streams with no other activity. Real-time fraud scoring (Day 57) on the event stream, then a batch decision before payouts.
- **Pro-rata against user-centric (C):** the bots, 0.2% of accounts, made 2.8% of plays and got $19,776 pro-rata, 14.1 times the $1,400 user-centric would give them, which is only their own fees. Heavy listeners shape pro-rata too: the sleep genre, favoured by the heaviest listeners, got 34.5% of the money pro-rata against 14.0% user-centric. Pro-rata is simpler and is the industry default as I know it; user-centric is argued for as fairer to niche artists and more fraud-resistant.
- **Statements:** monthly, per rights holder and territory, recomputable from the log; corrections (late events, fraud found later) go into the next statement, never by editing the past.

## 11. Deep dive: offline downloads, licences and rights
> **In one line:** encrypted files on the phone, a licence that expires unless renewed, and rights checked at download and at renewal.
>
> **Picture:** a library book that locks itself if you don't visit the library for a month.

- **Downloads:** the same encrypted files as streaming, stored in the app's sandbox; the decryption keys come in a licence encrypted for the device (DRM).
- **Expiry and renewal (D):** a 30-day licence renewed when the device is online and the licence is a week old cost 101,988 renewals a day per million devices, and still 10.2% of devices lost offline playback at least once in 90 days, almost all from the 10% that are rarely online. Longer licences help travellers but keep access after a subscription ends; that is a product and label decision.
- **Rights changes:** a track withdrawn from a territory must stop playing; streaming checks rights on every playback request, downloads at renewal. The licence carries the track list it covers.
- **Device limits:** a few devices per account hold downloads; the licence service counts them.
- **Offline plays still count:** their events are queued and uploaded later with their original times, which is why the royalty batch must accept late events.

## 12. Deep dive: the cost of counting plays, timed
> **In one line:** parsing and counting a play event costs about 80 to 270 ns on one core, so a fraction of a core keeps up with the peak.
>
> **Picture:** the accountant's tally sheet: the counting is quick, reading the handwriting is what takes time.

```java
import java.util.*;

public class MusicBench {                                                        // timed: counting plays from raw play events (the 30-second rule) three ways
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    interface Job { double run(); }
    static double time(Job j) { double[] t = new double[5]; for (int rep = -2; rep < 5; rep++) { double x = j.run(); if (rep >= 0) t[rep] = x; } return median(t); }   // 2 untimed warm-ups, then 5 timed
    static final int N = 3_000_000;
    static String[] lines = new String[N];
    static long checksum(Map<Long, long[]> m) { long s = 0; for (Map.Entry<Long, long[]> e : m.entrySet()) s += e.getKey() * 31 + e.getValue()[0]; return s; }
    static long parse(String s, int from, int to) { long v = 0; for (int i = from; i < to; i++) v = v * 10 + (s.charAt(i) - '0'); return v; }

    static final class LongCounter {                                            // open addressing, linear probing, keys > 0
        long[] keys = new long[1 << 21], vals = new long[1 << 21]; int size;
        void add(long k) { int m = keys.length - 1, i = (int) (k * 0x9E3779B97F4A7C15L >>> 43) & m; while (keys[i] != 0 && keys[i] != k) i = (i + 1) & m; if (keys[i] == 0) { keys[i] = k; size++; } vals[i]++; }
        long checksum() { long s = 0; for (int i = 0; i < keys.length; i++) if (keys[i] != 0) s += keys[i] * 31 + vals[i]; return s; }
    }
    public static void main(String[] a) {
        SplittableRandom r = new SplittableRandom(82); int tracks = 1_000_000; double[] cum = new double[tracks]; double acc = 0;
        for (int i = 0; i < tracks; i++) { acc += 1 / Math.pow(i + 1, 0.9); cum[i] = acc; }
        long bytes = 0;
        for (int i = 0; i < N; i++) {
            int t = Arrays.binarySearch(cum, r.nextDouble() * acc); t = t >= 0 ? t : Math.min(tracks - 1, -t - 1);
            long ms = r.nextDouble() < 0.25 ? r.nextLong(1_000, 30_000) : r.nextLong(30_000, 240_000);
            lines[i] = (100_000_000L + r.nextLong(50_000_000)) + "," + (7_000_000_000L + t) + "," + ms + "," + (1_796_000_000_000L + i * 7L);
            bytes += lines[i].length() + 1;
        }
        long[] res = new long[6];
        double split = time(() -> { long t0 = System.nanoTime(); HashMap<Long, long[]> m = new HashMap<>();
            for (String l : lines) { String[] f = l.split(","); if (Long.parseLong(f[2]) >= 30_000) m.computeIfAbsent(Long.parseLong(f[1]), k -> new long[1])[0]++; }
            res[0] = m.size(); res[1] = checksum(m); return (System.nanoTime() - t0) / (double) N; });
        double hand = time(() -> { long t0 = System.nanoTime(); HashMap<Long, long[]> m = new HashMap<>();
            for (String l : lines) { int c1 = l.indexOf(','), c2 = l.indexOf(',', c1 + 1), c3 = l.indexOf(',', c2 + 1); if (parse(l, c2 + 1, c3) >= 30_000) m.computeIfAbsent(parse(l, c1 + 1, c2), k -> new long[1])[0]++; }
            res[2] = m.size(); res[3] = checksum(m); return (System.nanoTime() - t0) / (double) N; });
        double prim = time(() -> { long t0 = System.nanoTime(); LongCounter m = new LongCounter();
            for (String l : lines) { int c1 = l.indexOf(','), c2 = l.indexOf(',', c1 + 1), c3 = l.indexOf(',', c2 + 1); if (parse(l, c2 + 1, c3) >= 30_000) m.add(parse(l, c1 + 1, c2)); }
            res[4] = m.size; res[5] = m.checksum(); return (System.nanoTime() - t0) / (double) N; });
        if (res[0] != res[2] || res[2] != res[4] || res[1] != res[3] || res[3] != res[5]) throw new AssertionError("the three counts differ");
        System.out.printf("%,d play events (%,d bytes of CSV), %,d tracks with at least one counted play; the three ways agree%n", N, bytes, res[0]);
        System.out.printf("ns per event (median of 5): split + HashMap %.1f, hand parse + HashMap %.1f, hand parse + primitive table %.1f%n", split, hand, prim);
        System.out.printf("events a second on one core: %,.0f / %,.0f / %,.0f; cores for the 211,640 a second peak: %.2f / %.2f / %.2f%n",
            1e9 / split, 1e9 / hand, 1e9 / prim, 211_640 * split / 1e9, 211_640 * hand / 1e9, 211_640 * prim / 1e9);
    }
}
```

Real output (JDK 21):

```text
3,000,000 play events (124,266,780 bytes of CSV), 503,740 tracks with at least one counted play; the three ways agree
ns per event (median of 5): split + HashMap 264.1, hand parse + HashMap 125.9, hand parse + primitive table 80.2
events a second on one core: 3,786,069 / 7,939,974 / 12,469,992; cores for the 211,640 a second peak: 0.06 / 0.03 / 0.02
```

- **Over 7 runs:** `String.split` and a `HashMap<Long, long[]>`: 234.5–272.8 ns an event; hand parsing with `indexOf` and a digit loop: 113.6–156.7 ns; hand parsing and a primitive open-addressing table: 78.2–90.6 ns. All three gave the same counts.
- **What that means:** even the slowest way needs 0.05–0.06 cores for 211,640 events a second. The real pipeline costs are elsewhere: moving 1.8 TB a day, keeping state for deduplication across late events, joins and fraud models.
- **Where the time goes:** `split` builds an array of new strings for every line; hand parsing reads digits in place; the primitive table avoids a boxed `Long` and a `long[]` per track. The same lessons apply to any high-volume log job (backend Day 64).

## 13. Search, playlists, Connect, regions and failures
> **In one line:** search and libraries are standard services; the player must keep playing when they fail.
>
> **Picture:** what happens to the music when the station's phone lines go down.

- **Search:** an inverted index over titles, artists and lyrics with typo tolerance and popularity in ranking (Day 18 and Day 48), per language and territory.
- **Playlists:** documents of track ids with a snapshot id; collaborative edits as operations (insert, remove, move) applied to a snapshot, with conflicts resolved by rebasing on the newest one.
- **Connect:** the queue and play state live in a per-user session service that devices subscribe to over a persistent connection; one device plays, others control it.
- **Regions:** the catalog is replicated everywhere; libraries live in the user's home region; the playback API runs in every region with cached rights.
- **Failures:** if the playback API is down, a cached decision and an unexpired key keep cached and downloaded music playing; if events can't be sent, the phone keeps them; if an edge fails, the player retries another URL from the list. Degrade, don't stop.

## 14. Java built-ins used today, explained
> **In one line:** the collections, random numbers and parsing the programs used.
>
> **Picture:** the station's toolbox.

- **`LinkedHashMap(capacity, loadFactor, true)`:** access order, so iteration starts at the least recently used entry; with a byte budget it is the LRU cache of `MusicSim` A.
- **`Arrays.binarySearch` on a cumulative array:** draws a Zipf-distributed track in O(log n).
- **`Random(seed)` and `nextGaussian`:** the same seeded draws on every run; lognormal latencies are `median × exp(σ × gaussian)`.
- **`String.split`:** a regex-free fast path for a one-character separator, but still a new array and new strings per line.
- **`String.indexOf(char, from)` and `charAt`:** in-place parsing without allocation.
- **Open addressing with `long[]` keys and values:** a hash table with no boxing; a multiplicative hash (`k × 0x9E3779B97F4A7C15`, the golden ratio) spreads sequential ids.
- **`SplittableRandom`:** a fast, splittable generator for building test data.

## 15. Common mistakes
> **In one line:** each of these appears in the outputs above.
>
> **Picture:** the station's incident book.

1. **Caching whole files at the edge** (0.65 KB from the origin per KB served, against 0.47 for chunks, at a 5% cache).
2. **Prefetching whole next tracks** instead of their first chunk (35% of prefetches went unused).
3. **Prefetching only near the end of a track** (40.7% instant, against 65.2% when prefetching at the start).
4. **Counting a play twice when a phone retries** (no `eventId` deduplication).
5. **Paying out before fraud checks** (a 0.2% click farm took 2.8% of a pro-rata pool).
6. **Ignoring late offline events** in monthly statements.
7. **Licences that never expire,** or so short that travellers lose their music (10.2% of devices lost it once in 90 days with 30-day licences).
8. **Checking rights only at download time.**
9. **Optimizing the counting code while the pipeline's cost is in moving and deduplicating data** (a fraction of a core counts the peak).
10. **Sizing storage as the problem** when a day's egress is 15 times the catalog.

## 16. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the station manager's opening checklist.

- [ ] Encodings per track at a few bitrates; loudness normalized; immutable file ids.
- [ ] Playback API: rights by territory, account and quality; signed short-lived edge URLs; keys.
- [ ] Edge caches chunks; a shield per region; new-release warm-up.
- [ ] Player: first chunk of the next track prefetched; buffer 10–30 s; quality steps; gapless; a local cache.
- [ ] Events: batched, idempotent ids, offline queue, original timestamps.
- [ ] Counting: 30-second rule, deduplication, late events, territory; recomputable from the log.
- [ ] Fraud scoring before payouts; payouts monthly from audited statements.
- [ ] Offline: encrypted files, device licences with expiry and renewal, device limits, rights at renewal.
- [ ] Libraries and playlists sharded; snapshot ids for edits.
- [ ] Degrade: cached decisions and keys keep music playing during outages.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the station's FAQ.

1. **How is music streaming different from video?** Small files (a 1.58 PB catalog), short tracks with constant skips, so start time and prefetch matter most, and money follows each play.
2. **How does a song start instantly?** The player prefetches the next track's first chunk while the current one plays; for jumps, a small first range from a nearby edge, starting at a low bitrate.
3. **Chunks or whole files at the edge?** Chunks: about the same hit rate, but a skipped song doesn't pull the whole file; 28–29% less origin traffic in the run.
4. **How do you count streams?** Events with ids into a log; deduplicate; count plays of at least 30 s by day, track and territory in batch; streaming for dashboards; recompute from the log.
5. **How do you fight stream fraud?** Behavioural signals (24-hour accounts, loops, shared devices and cards), scoring on the event stream, and removal before payouts; user-centric payouts also cap a fraudster at its own fees.
6. **Pro-rata or user-centric?** Pro-rata pools everything by share of plays (simple, the default); user-centric splits each user's fee by their own plays (fairer to niche artists, fraud-resistant, harder to compute).
7. **How do offline downloads work?** Encrypted files plus a device licence that expires; the app renews it when online; rights are checked again at renewal.
8. **What if the backend is down?** Cached audio and unexpired keys keep playing; events wait on the phone; edges fail over.
9. **How big is the egress?** 4.30 Tbit/s at peak for 27.8 million listeners at 154.8 kbit/s on average, 23.2 PB a day.

## 18. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the station's incident log.

1. **"Songs take a second to start on the train."** Edge misses on first chunks or a large first range; check first-chunk hit rate, the first range size and the starting bitrate.
2. **"Origin egress doubled after a new album dropped."** No shield coalescing or a cold cache for the album; pre-warm the first chunks before release.
3. **"A new artist with no fans is in the global top 50."** A click farm; check accounts per device, 24-hour listeners and loops before the next payout.
4. **"Labels say our stream counts are 3% lower than theirs."** Late offline events not included, or deduplication too aggressive; reconcile from the log.
5. **"Users on long trips lost their downloads."** Licences expired; extend the lifetime or warn before expiry.
6. **"Mobile data use is up 30% after a player update."** Prefetching whole tracks instead of first chunks.
7. **"A track removed in Germany still plays there."** Rights cached too long, or a download licence not yet renewed.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the station trainee's first week and pocket card.

- **Practice:** [Day 82 practice problems](day-82-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (choosing a bitrate from measured throughput, an edge cache that keeps first chunks longer, a prefetch planner, counting streams with deduplication and the 30-second rule, pro-rata and user-centric payouts, and offline licence renewals).
- **Quick revision:**
  - Delivery, not storage: 4.3 Tbit/s against a 1.6 PB catalog.
  - Chunks at the edge; first chunks matter most; a shield per region.
  - Prefetch the next track's first chunk at the start; buffer; step quality down early.
  - Events with ids; 30-second rule; deduplicate; late events; fraud before money.
  - Pro-rata is simple; user-centric caps fraud; know both.
  - Offline: encrypted files, expiring device licences, rights at renewal.
