# System Design Day 96: A Live Video Streaming Platform, like Twitch, YouTube Live or Kick (a streamer pushes one video feed to an **ingest** server; **transcoders** turn it into a ladder of qualities in real time; a **packager** cuts it into short HLS segments or even shorter LL-HLS **parts**; a **CDN** delivers each new chunk to up to millions of viewers within a second or two; and each viewer's player picks a quality while staying close to the live edge)

**Goal:**
- Design live streaming end to end: ingest (RTMP, SRT or WebRTC/WHIP), real-time transcoding into a bitrate ladder, packaging into segments and parts, a live playlist that grows every few seconds, CDN delivery with shields and **request collapsing**, a player with adaptive bitrate (ABR) and a **latency target**, chat, and recording for replays.
- Know where latency comes from and how to cut it: encoder delay, waiting for a chunk to finish, CDN propagation and the player's **hold-back** (it starts 3 chunks behind the newest one); why 6 s segments give about 20 s of latency and 0.33 s parts about 2 s; and what lower latency costs (more requests, smaller buffers, more stalls).
- Know the numbers: ingest and egress bandwidth, real-time encodes and GPUs, requests per second, origin load with and without shields, archive storage, chat fan-out.
- Ready for: "Design Twitch", "Design live streaming for a sports event with 10 million viewers", "How do you get latency under 3 seconds?", "Why doesn't the origin melt when a new segment is published?", "What happens when a viewer's bandwidth drops?", "Live vs on-demand, what changes?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real streaming system was involved: the sizes and rates are my assumptions, the simulations are seeded models, and what I say about Twitch, YouTube, Apple's LL-HLS specification, CMAF, SRT, WebRTC and CDNs is as I know them.
- `LiveEstimates` and `LiveSim` print the same output every run: the same md5 on 6 runs (`e75a90cf` and `16a6bab6`), and the pasted outputs are a 7th.
- `LiveBench` times a real multithreaded edge cache two ways; its numbers are ranges over 7 runs (6 before the build plus the one pasted), each run printing two 2-second measurements of each.
- **The simulations (`LiveSim`), with their checks:**
  - **1, latency:** a frame captured at time t is in chunk ⌊t / d⌋; the chunk is playable 0.7 s after it ends (0.5 s encode and package, 0.2 s CDN); a player joining at a random moment starts 3 chunks behind the newest playable one. 20,000 random joins per row (seed 96); the simulated average must be within 5% of the formula 0.7 + d/2 + 3d.
  - **2, CDN fan-out (seed 7):** 1,000,000 viewers of one channel spread unevenly over 50 edges ask for a new segment within 1 s or within 20 ms of it being published; an edge miss takes 110 ms to the origin, or 30 ms to a shield plus 80 ms from the shield to the origin.
  - **3, live ABR (trace seed 42):** a 2 s-segment player on a per-second bandwidth trace (a random walk over 1–12 Mbps with rare deep dips), choosing the highest rung of a 0.4–6 Mbps ladder below 80% of a smoothed throughput estimate (the lowest rung if less than 1 s is buffered). It can only download a segment once it exists. With catch-up on, it plays at 1.1× while more than 0.5 s behind its target and more than 1 s is buffered.
  - **The checks (2,000 random cases, seeds 96,000 to 97,999, spread by a large odd multiplier):** each case runs an ABR session with random segment length, target and catch-up, and checks that no segment was fetched before it existed, the buffer never went negative, played + stalled − catch-up gain = wall time, the latency change equals stalls minus catch-up gain, and the downloaded bits equal the bandwidth integral over the download intervals (computed a second way); it also counts edge misses for a random burst two ways (a sorted scan and an event queue) and checks that a random join's latency lies between 3 and 4 chunks plus delays.
  - **7 planted bugs** must each fail a check.
- **What I changed after a run:**
  - The first compile failed (a misnamed record field), and I removed two leftover no-op lines from the simulator before the first run.
  - `LiveEstimates` first assumed 2,000 watched channels per edge, which made the origin load without shields (25 Tbps) larger than the total egress (19.2 Tbps), which can't be right; I changed it to 300 (3,000 viewers per edge, mostly on popular channels). I also changed its request count to include the playlist reload for normal segments too, to match the simulation's per-viewer count; the LL-HLS ratio became 6× instead of 12×. Both changes were before the md5 runs.
  - After writing the practice set, I corrected one sentence in section 12: it gave latency − (encode + CDN + one chunk) as the most a player can buffer, but that is the least of the cap; the most is latency − (encode + CDN), right after a chunk appears (practice C4 computes the range). No program changed.
- **What the runs showed:**
  - **Sizing:** 600 Gbps of ingest; 120,000 real-time encodes, about 9,000 GPUs with headroom; 19.2 Tbps of egress at 6 million viewers; 6 million requests a second with 2 s segments and 36 million with 0.333 s parts; 3,780 Gbps of origin load without shields and 38 Gbps with 20; about 109 PB for 14 days of past broadcasts.
  - **Latency:** 6 s segments 21.7 s on average, 2 s segments 7.7 s, 1 s segments 4.2 s, LL-HLS parts of 0.333 s 1.87 s; the simulated averages matched the formula.
  - **Fan-out:** without collapsing, 110,258 origin requests for one segment when requests spread over 1 s and all 1,000,000 when they arrive within 20 ms; with collapsing at the edges, 50 (one per edge); with a shield that also collapses, **1**.
  - **Live ABR:** without catch-up every stall stays in the latency for good: all four targets (3, 5, 8, 12 s) ended 24.7 s behind live. With 1.1× catch-up they ended 10.0–12.4 s behind, but stalled more (46.0 s against 20.7 s at a 3 s target), because playing faster drains a buffer that the live edge keeps small.
  - **Timed collapsing:** with 8 threads hitting one edge, a naive check-then-fetch cache made 7.90–7.92 origin fetches per segment, a collapsing cache 0.99; both served 20.7–23.3 and 19.5–24.1 million requests a second from memory.
- It builds on Day 20 (video on demand: transcoding ladders, ABR, CDN), Day 33 (CDN), Day 3 (caching and stampedes), Day 39 (live comments and reactions: today's chat), Day 12 (chat) and Day 51 (load balancing).

---

## 1. The problem
> **In one line:** turn one person's camera into a stream that millions can watch a few seconds later, at a quality their connection can carry.
>
> **Picture:** a live TV studio feeding a nationwide chain of newsstands that each get a fresh page every two seconds; readers grab the newest page their bag can carry.

- **Who:** streamers (100,000 live at peak in today's assumptions) and viewers (6 million at peak; one channel can have 1–3 million during a big event).
- **What's different from on-demand video (Day 20):** the file doesn't exist yet. Every step must keep up in real time, the newest chunk is requested by everyone at once, and the player can't buffer ahead more than the live edge allows.
- **The core tension:** latency against smoothness. A big buffer hides network dips but puts viewers far behind; a small buffer keeps them close to live but stalls more.

## 2. Key definitions
> **In one line:** the words from camera to screen.
>
> **Picture:** the studio's glossary.

| Word | Meaning |
|---|---|
| **Ingest** | The server that receives the streamer's feed, usually over RTMP (TCP), SRT (UDP with retransmission) or WebRTC/WHIP |
| **Transcoding** | Decoding the source and encoding it again at several resolutions and bitrates in real time |
| **Bitrate ladder** | The set of qualities, e.g. 1080p60 6 Mbps, 720p60 3.5, 480p 1.8, 360p 0.9, 160p 0.4 |
| **GOP / keyframe** | A group of pictures that starts with a keyframe; segments must start on keyframes, so the encoder's keyframe interval must divide the segment length |
| **Segment** | A few seconds of video in its own file (HLS or DASH), e.g. 2 s |
| **Part (LL-HLS)** | A fraction of a segment (e.g. 0.333 s) published before the segment is finished, so players can fetch it sooner |
| **Live playlist / manifest** | The list of the newest segments (and parts), updated every chunk; players reload it |
| **Blocking playlist reload** | LL-HLS: the player asks for the playlist "as soon as part N exists", and the server holds the request until it does |
| **Hold-back** | How far behind the newest chunk a player starts: 3 target durations for HLS, at least 3 part durations for LL-HLS (as I know the specification) |
| **Glass-to-glass latency** | Time from the camera to the viewer's screen |
| **Origin / shield / edge** | The packager's storage; a regional cache in front of it; the CDN servers near viewers |
| **Request collapsing** | When many requests miss the cache for the same object at once, only one goes upstream; the rest wait for it |
| **ABR** | The player choosing which quality to fetch next from its throughput estimate and buffer |
| **Catch-up** | Playing slightly faster (e.g. 1.1×) to get back to the latency target after a stall |

## 3. Step 1: requirements
> **In one line:** live, watchable at any bandwidth, a few seconds behind, never down during the big event.
>
> **Picture:** the studio's contract with its viewers.

**Functional:**
1. Streamers go live with a stream key; viewers watch any live channel on web, mobile and TV.
2. Several qualities per channel and automatic switching.
3. Live chat per channel.
4. Past broadcasts (replays) available right after the stream, kept for 14 days; clips.
5. Viewer counts, follows and notifications when a channel goes live.

**Non-functional:**
- **Latency:** normal mode 5–10 s; low-latency mode about 2 s; interactive (co-streaming, auctions) under 1 s with WebRTC.
- **Scale:** 6 million concurrent viewers, 100,000 channels, one channel up to several million viewers.
- **Smoothness:** rebuffering under 1% of watch time for typical connections.
- **Availability:** the ingest and playback paths survive the loss of a server or a region; a streamer's feed reconnects without viewers losing the channel.
- **Cost:** egress is the biggest bill; transcoding is second.

**Out of scope (say so):** monetisation and ads, content moderation (Day 79), recommendation (Day 55), the details of video codecs.

## 4. Step 2: estimates
> **In one line:** ingest is small, egress is huge, requests multiply as chunks get shorter, and shields protect the origin.
>
> **Picture:** a funnel in reverse: one thin pipe in, a firehose out.

```java
public class LiveEstimates {                                                    // System design Day 96: sizing a Twitch-like live platform (assumptions in the comments)
    public static void main(String[] a) {
        long channels = 100_000;            // live channels at peak
        long viewers = 6_000_000;           // concurrent viewers at peak
        double ingestMbps = 6.0;            // one 1080p60 source stream
        double transcodedShare = 0.30;      // channels that get a full ladder; the rest are passed through at source quality
        double[] ladderMbps = {6.0, 3.5, 1.8, 0.9, 0.4};   // 1080p60 (the source, passed through), 720p60, 480p, 360p, 160p
        double avgViewMbps = 3.2;           // the mix viewers actually pull
        double segS = 2.0, partS = 0.333;   // segment and LL-HLS part durations
        double archiveDays = 14;            // past broadcasts kept

        System.out.println("== Ingest ==");
        double ingestGbps = channels * ingestMbps / 1000;
        System.out.printf("  %,d channels x %.1f Mbps = %,.0f Gbps into the ingest points%n", channels, ingestMbps, ingestGbps);
        System.out.println("\n== Transcoding ==");
        long tChannels = (long) (channels * transcodedShare); int renditions = ladderMbps.length - 1;   // the source rendition needs no encode
        System.out.printf("  %,d channels with a ladder x %d encoded renditions = %,d real-time encodes%n", tChannels, renditions, tChannels * renditions);
        double encodesPerGpu = 20;          // simultaneous real-time encodes per GPU, a planning figure
        System.out.printf("  at %.0f encodes per GPU: %,.0f GPUs, plus 50%% headroom for failover and spikes = %,.0f%n", encodesPerGpu, tChannels * renditions / encodesPerGpu, tChannels * renditions / encodesPerGpu * 1.5);
        System.out.println("\n== Delivery ==");
        double egressTbps = viewers * avgViewMbps / 1e6;
        System.out.printf("  %,d viewers x %.1f Mbps = %.1f Tbps from the CDN edges%n", viewers, avgViewMbps, egressTbps);
        double reqSeg = viewers * 2 / segS, reqLL = viewers * 2 / partS;   // one media request + one playlist reload per chunk
        System.out.printf("  requests (a chunk + a playlist reload each time): 2 s segments %,.0f/s; LL-HLS parts of %.3f s %,.0f/s (%.0fx)%n", reqSeg, partS, reqLL, reqLL / reqSeg);
        double ladderSum = 0; for (double m : ladderMbps) ladderSum += m;
        double originGbpsNoShield = 0;
        int edges = 2_000;                  // edge caches worldwide
        double activeChannelsPerEdge = 300;     // channels with viewers on a typical edge (3,000 viewers per edge, most on popular channels)
        originGbpsNoShield = edges * activeChannelsPerEdge * ladderSum / 2 / 1000;   // half the ladder watched per channel per edge
        System.out.printf("  origin load if every edge fetched each watched rendition once: %,d edges x %,.0f channels x %.2f Mbps = %,.0f Gbps%n", edges, activeChannelsPerEdge, ladderSum / 2, originGbpsNoShield);
        int shields = 20;
        System.out.printf("  with %d regional shields in between: %,.0f Gbps at the origin (%.0fx less)%n", shields, originGbpsNoShield * shields / edges, (double) edges / shields);
        System.out.println("\n== Storage for past broadcasts ==");
        double hoursPerDay = channels * 0.6 * 24;   // channels live 60% of the day on average at peak scale (a generous ceiling)
        double tbPerDay = hoursPerDay * 3600 * (ingestMbps + transcodedShare * (ladderSum - ladderMbps[0])) / 8 / 1e6;
        System.out.printf("  %,.0f stream-hours a day x (source + ladder share) = %,.0f TB/day; %.0f days kept = %,.0f PB, x1.5 for erasure coding = %,.0f PB%n", hoursPerDay, tbPerDay, archiveDays, tbPerDay * archiveDays / 1000, tbPerDay * archiveDays / 1000 * 1.5);
        System.out.println("\n== Chat ==");
        double msgsPerViewerMin = 0.2; long biggest = 300_000;
        System.out.printf("  %,d viewers x %.1f messages/min = %,.0f messages/s in; the biggest channel (%,d viewers, %,.0f msgs/s) fans out %,.0f deliveries/s%n", viewers, msgsPerViewerMin, viewers * msgsPerViewerMin / 60, biggest, biggest * msgsPerViewerMin / 60, biggest * msgsPerViewerMin / 60 * biggest);
    }
}
```

Real output (JDK 21):

```text
== Ingest ==
  100,000 channels x 6.0 Mbps = 600 Gbps into the ingest points

== Transcoding ==
  30,000 channels with a ladder x 4 encoded renditions = 120,000 real-time encodes
  at 20 encodes per GPU: 6,000 GPUs, plus 50% headroom for failover and spikes = 9,000

== Delivery ==
  6,000,000 viewers x 3.2 Mbps = 19.2 Tbps from the CDN edges
  requests (a chunk + a playlist reload each time): 2 s segments 6,000,000/s; LL-HLS parts of 0.333 s 36,036,036/s (6x)
  origin load if every edge fetched each watched rendition once: 2,000 edges x 300 channels x 6.30 Mbps = 3,780 Gbps
  with 20 regional shields in between: 38 Gbps at the origin (100x less)

== Storage for past broadcasts ==
  1,440,000 stream-hours a day x (source + ladder share) = 5,171 TB/day; 14 days kept = 72 PB, x1.5 for erasure coding = 109 PB

== Chat ==
  6,000,000 viewers x 0.2 messages/min = 20,000 messages/s in; the biggest channel (300,000 viewers, 1,000 msgs/s) fans out 300,000,000 deliveries/s
```

- **Ingest is only 600 Gbps,** spread over many points of presence; each stream is small.
- **Transcoding is the compute bill:** full ladders only for channels that need them (here 30%); the rest pass the source through, which is how large platforms keep costs sane (as I know them).
- **Egress dominates:** 19.2 Tbps at the peak; a CDN (own or bought) is not optional.
- **Shorter chunks multiply requests:** 6 million requests a second with 2 s segments, 36 million with 0.333 s parts (6×), all of them small.
- **Chat fan-out explodes in the biggest channels:** 1,000 messages a second to 300,000 viewers is 300 million deliveries a second; real systems sample, batch and rate-limit (Day 39).

## 5. Step 3: the API
> **In one line:** a stream key for the streamer, HTTP files for the viewers, WebSockets for chat.
>
> **Picture:** the studio's back door, front door and intercom.

```text
POST /v1/streams/key                         -> { streamKey, ingestUrls[] }          (rotate on leak)
RTMP/SRT  ingest.example.com/app/{streamKey}  -> the live feed (or WHIP: POST /whip with an SDP offer)
GET  /v1/channels/{id}/live                   -> { live, title, startedAt, playbackUrl, viewers }
GET  https://cdn.example.com/live/{channel}/master.m3u8              -> the ladder (one playlist per quality)
GET  https://cdn.example.com/live/{channel}/720p60/playlist.m3u8?_HLS_msn=1042&_HLS_part=3   -> blocks until that part exists (LL-HLS)
GET  https://cdn.example.com/live/{channel}/720p60/seg1042.m4s  /  .../seg1042.part3.m4s
WS   /v1/chat/{channel}                       -> send / receive messages
GET  /v1/videos/{broadcastId}/vod.m3u8        -> the replay (the same segments, a finished playlist)
```

Playback URLs are signed with a short expiry (or a token per session) so they can't be hot-linked forever.

## 6. Step 4: the data model
> **In one line:** small metadata in a database, video as files, chat as a stream.
>
> **Picture:** a ledger of who is on air, a warehouse of tapes, and a ticker of messages.

| Data | Store | Key fields |
|---|---|---|
| `channel` | SQL (or a distributed SQL database) | id, owner, stream key hash, settings (latency mode, ladder) |
| `broadcast` | SQL | id, channel, started_at, ended_at, ingest node, status |
| Live segments and parts | object storage or in-memory at the packager, short TTL; the CDN caches them | `live/{channel}/{rendition}/seg{n}.m4s` |
| Live playlist | in memory at the packager, regenerated every part | per channel and rendition |
| Replays | object storage, erasure coded, lifecycle-deleted after 14 days | the same segments, plus a finished playlist |
| Viewer counts | counters per edge aggregated every few seconds (Day 47) | channel → approximate count |
| Chat | a log per channel (Kafka-like) + fan-out servers (Day 39) | channel, user, text, time |

## 7. Step 5: the high-level design
> **In one line:** ingest → transcode → package → origin → shield → edge → player, with a control plane that knows where every stream is.
>
> **Picture:** a bottling line: one tank in, bottles of several sizes out, trucks to every shop.

```text
streamer --RTMP/SRT--> [ingest PoP] --> [transcoder pool: GPU, one job per channel] --> [packager: segments + parts + playlists]
                            |                                                                   |
                    [stream registry: channel -> ingest node, transcoder, packager]       [origin storage]
                                                                                                |
                                                                       [regional shields: collapse, cache 10-30 s]
                                                                                                |
viewers <--HTTPS-- [CDN edges: collapse, cache segments for minutes, playlists for ~1 part] <---+
viewers <--WS----- [chat fan-out servers] <-- [chat log per channel]
                   [recorder: copies segments to the replay store]   [viewer-count aggregator]
```

- **The control plane** assigns each new stream to an ingest node near the streamer and to a transcoder with free capacity, records it in a registry, and moves it on failure.
- **The data plane is pull-based** from the edge: viewers never talk to the transcoder or origin directly.

## 8. Deep dive: ingest, transcoding and packaging
> **In one line:** keep up in real time, align keyframes, and publish chunks the moment they're ready.
>
> **Picture:** a kitchen where every dish must leave within half a second of the order.

- **Ingest:** the streamer's app connects to the nearest point of presence (anycast or a geo-DNS answer); authentication by stream key. SRT survives lossy uplinks better than RTMP over TCP. Keep the connection's node sticky; if it dies, the app reconnects and the registry points the channel at the new node.
- **Transcoding:** one decode, several encodes (a ladder) per channel, on GPUs or dedicated encoder chips; must run at ≥ 1× real time or the stream falls behind. Keyframes every 2 s (or every part boundary group) so every rendition can switch at the same segment boundaries.
- **Packaging:** CMAF fragments (fMP4) serve both HLS and DASH; LL-HLS publishes parts of 0.2–0.5 s and advertises upcoming ones with preload hints so the player's request is already waiting.
- **Recording:** the same segments are copied to object storage; the replay is just a finished playlist over them, so it's available the moment the stream ends.
- **Back-pressure:** if a transcoder falls behind, drop renditions (keep the source and the lowest) rather than let latency grow.

## 9. The simulation: latency, fan-out and the live player
> **In one line:** part 1 measures where latency comes from, part 2 counts origin requests for one hot segment, part 3 plays a live stream on a bad network, part 4 checks it all.
>
> **Picture:** a stopwatch on the studio floor, a counter at the warehouse door, and a viewer on a train.

```java
import java.util.*;

public class LiveSim {                                                          // System design Day 96: latency, CDN fan-out and live ABR, simulated and checked
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final double ENC = 0.5, CDN = 0.2;                                    // encode + package delay, CDN propagation (seconds)

    // ================= 1. Glass-to-glass latency =================
    // A frame captured at wall time t is in chunk k = floor(t / d) (d = segment or part duration); the chunk is playable at (k + 1) d + ENC + CDN.
    // A player joining at J starts `hold` chunks behind the end of the playlist: at media time (m + 1 - hold) d, where m is the newest playable chunk.
    static double joinLatency(double J, double d, int hold) {
        long m = (long) Math.floor((J - ENC - CDN) / d) - 1;                    // newest chunk whose end + delays <= J
        if (bug("OFFBYONECHUNK")) m++;
        int h = bug("HOLDBACK2") ? hold - 1 : hold;
        return J - (m + 1 - h) * d;                                             // wall time minus the media time on screen
    }
    static double formula(double d, int hold) { return ENC + CDN + d / 2 + hold * d; }   // averaged over a uniform join time
    static String latencyTable(boolean print) {
        double[][] cases = {{6, 3}, {4, 3}, {2, 3}, {1, 3}, {0.5, 3}, {1.0 / 3, 3}};
        String[] names = {"HLS, 6 s segments", "HLS, 4 s segments", "HLS, 2 s segments", "HLS, 1 s segments", "LL-HLS, 0.5 s parts", "LL-HLS, 0.333 s parts"};
        Random r = new Random(96L * 0x9E3779B97F4A7C15L); StringBuilder bad = new StringBuilder();
        if (print) System.out.printf("  %-24s %8s %10s %10s %14s%n", "", "formula", "simulated", "min-max", "requests/s *");
        for (int i = 0; i < cases.length; i++) {
            double d = cases[i][0]; int hold = (int) cases[i][1]; double sum = 0, mn = 1e9, mx = 0; int n = 20_000;
            for (int k = 0; k < n; k++) { double J = 1000 + r.nextDouble() * 600; double L = joinLatency(J, d, hold); sum += L; mn = Math.min(mn, L); mx = Math.max(mx, L); }
            double avg = sum / n, f = formula(d, hold); if (Math.abs(avg - f) > 0.05 * d + 0.01) bad.append(names[i]).append(' ');
            double reqs = 2 / d;                                                // one media request + one playlist request per chunk
            if (print) System.out.printf("  %-24s %7.2fs %9.2fs %5.2f-%5.2fs %10.1f%n", names[i], f, avg, mn, mx, reqs);
        }
        return bad.toString();
    }

    // ================= 2. CDN fan-out for one hot channel =================
    // V viewers spread over E edges request a new segment at publish time + U(0, jitter). An edge miss costs `fetch` seconds.
    record Fan(long origin, long shieldReqs, long edgeMisses) {}
    static Fan fanOut(int viewers, int edges, double jitter, boolean collapseEdge, boolean shield, long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        List<List<Double>> arr = new ArrayList<>(); for (int e = 0; e < edges; e++) arr.add(new ArrayList<>());
        for (int v = 0; v < viewers; v++) { int e = (int) Math.min(edges - 1, Math.floor(edges * Math.pow(r.nextDouble(), 2))); arr.get(e).add(r.nextDouble() * jitter); }   // busy edges get more viewers
        double edgeFetch = shield ? 0.03 : 0.11;                               // edge -> shield 30 ms, or edge -> origin 110 ms
        List<Double> toShield = new ArrayList<>(); long misses = 0;
        for (List<Double> a : arr) {
            Collections.sort(a); double readyAt = Double.POSITIVE_INFINITY, inflightUntil = -1;
            for (double t : a) {
                if (t >= readyAt) continue;                                      // cached
                if (collapseEdge && t < inflightUntil) continue;                 // joins the fetch already in flight
                misses++; double done = t + edgeFetch;
                if (bug("EARLYHIT")) readyAt = Math.min(readyAt, t); else readyAt = Math.min(readyAt, done);
                inflightUntil = Math.max(inflightUntil, done); toShield.add(t);
            }
        }
        if (!shield) return new Fan(misses, 0, misses);
        Collections.sort(toShield); long origin = 0; double ready = Double.POSITIVE_INFINITY, inflight = -1;
        for (double t : toShield) { if (t >= ready) continue; if (!bug("SHIELDNOCOLLAPSE") && t < inflight) continue; origin++; ready = Math.min(ready, t + 0.08); inflight = Math.max(inflight, t + 0.08); }
        return new Fan(origin, toShield.size(), misses);
    }
    static long missesByEvents(List<Double> times, double fetch, boolean collapse) {   // the same edge, counted with an event queue
        PriorityQueue<double[]> q = new PriorityQueue<>(Comparator.<double[]>comparingDouble(x -> x[0]).thenComparingDouble(x -> x[1]));   // [time, kind] kind 0 = fetch done, 1 = request
        for (double t : times) q.add(new double[]{t, 1});
        boolean cached = false; int inflight = 0; long misses = 0;
        while (!q.isEmpty()) { double[] ev = q.poll();
            if (ev[1] == 0) { inflight--; cached = true; continue; }
            if (cached) continue; if (collapse && inflight > 0) continue;
            misses++; inflight++; q.add(new double[]{ev[0] + fetch, 0}); }
        return misses;
    }

    // ================= 3. Live ABR with a latency target =================
    static final double[] LADDER = {0.4, 0.9, 1.8, 3.5, 6.0};                  // Mbps
    static double[] trace(long seed, int seconds) {                             // bandwidth per second (Mbps): a Markov walk over levels with rare deep dips
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); double[] lv = {1.0, 2.0, 3.5, 5.0, 8.0, 12.0}; int s = 3; double[] bw = new double[seconds];
        for (int i = 0; i < seconds; i++) { double u = r.nextDouble(); if (u < 0.08) s = Math.max(0, s - 1); else if (u < 0.16) s = Math.min(lv.length - 1, s + 1); else if (u < 0.17) s = 0; bw[i] = lv[s] * (0.85 + 0.3 * r.nextDouble()); }
        return bw;
    }
    static double downloadEnd(double[] bw, double start, double megabits) {     // walk the per-second bandwidth until the bits are in
        double t = start, left = megabits;
        while (left > 1e-12) { int sec = (int) Math.floor(t); double rate = bw[Math.min(sec, bw.length - 1)]; double room = (sec + 1 - t) * rate;
            if (room >= left) { t += left / rate; left = 0; } else { left -= room; t = sec + 1; } }
        return t;
    }
    record Abr(double stall, double avgMbps, int switches, double startLat, double endLat, double maxLat, double gain, double played, double wall, double fetchedMedia, double minBuffer, boolean futureFetch, double bitsFetched, double bitsCheck) {}
    static Abr live(double[] bw, double seg, double target, boolean catchUp, int nseg) {
        double t0 = 20.0;                                                       // the player joins at wall time 20 s
        double startMedia = Math.floor((t0 - ENC - CDN - target) / seg) * seg;   // start `target` behind live, on a segment boundary
        int k = (int) Math.round(startMedia / seg); double now = t0, play = startMedia, bufEnd = startMedia, stall = 0, gain = 0, sumMbps = 0, est = 2.0, minBuf = 1e9, bits = 0, check = 0;
        int last = -1, switches = 0; double maxLat = 0; boolean future = false; double startLat = t0 - startMedia;
        for (int i = 0; i < nseg; i++, k++) {
            double avail = (k + 1) * seg + ENC + CDN;
            double start = bug("FETCHFUTURE") ? now : Math.max(now, avail);
            if (start < avail - 1e-9) future = true;
            double buf = bufEnd - play;
            int q = 0; for (int j = 0; j < LADDER.length; j++) if (LADDER[j] <= 0.8 * est) q = j;
            if (buf < 1.0) q = 0;                                               // nearly empty: lowest rendition
            if (last >= 0 && q != last) switches++; last = q;
            double mb = LADDER[q] * seg, end = downloadEnd(bw, start, mb); bits += mb;
            for (double s = start; s < end - 1e-12; ) { double nx = Math.min(end, Math.floor(s) + 1); check += (nx - s) * bw[Math.min((int) Math.floor(s), bw.length - 1)]; s = nx; }
            est = 0.7 * est + 0.3 * (mb / Math.max(1e-6, end - start));
            // play from `now` to `end`: rate 1 (or 1.1 when catching up), stalling when the buffer runs dry
            double tt = now;
            while (tt < end - 1e-12) {
                double b = bufEnd - play; minBuf = Math.min(minBuf, b);
                double lat = tt - play;
                double rate = catchUp && lat > target + 0.5 && b > 1.0 ? 1.1 : 1.0;
                if (b <= 1e-12) { stall += end - tt; if (bug("CATCHUPSTALL") && catchUp) gain += 0.1 * (end - tt); tt = end; break; }   // nothing to play until the download ends
                double dt = Math.min(end - tt, rate > 1 ? Math.min(b / rate, (lat - target) / (rate - 1)) : b / rate);
                if (rate > 1 && b - dt * rate < 1.0) dt = Math.max(1e-9, (b - 1.0) / rate);
                dt = Math.max(dt, 1e-9); dt = Math.min(dt, end - tt);
                play += dt * rate; if (rate > 1) gain += dt * (rate - 1); tt += dt;
            }
            now = end; bufEnd += seg; sumMbps += LADDER[q];
            maxLat = Math.max(maxLat, now - play);
        }
        double wall = now - t0, played = play - startMedia;
        double stallOut = bug("NOSTALLCOUNT") ? 0 : stall;
        return new Abr(stallOut, sumMbps / nseg, switches, startLat, now - play, maxLat, gain, played, wall, bufEnd - startMedia, minBuf, future, bits, check);
    }
    static String abrCheck(Abr a) {
        if (a.futureFetch()) return "fetched a segment before it existed";
        if (a.minBuffer() < -1e-6) return "buffer went negative";
        if (Math.abs(a.played() + a.stall() - a.gain() - a.wall()) > 1e-6) return "played + stalled - gained != wall time";   // media played = wall time - stalls + catch-up gain
        if (Math.abs(a.endLat() - (a.startLat() + a.stall() - a.gain())) > 1e-6) return "latency drift doesn't match stalls and catch-up";
        if (Math.abs(a.bitsFetched() - a.bitsCheck()) > 1e-6 * Math.max(1, a.bitsFetched())) return "downloaded bits != bandwidth integral";
        if (a.played() > a.fetchedMedia() + 1e-6) return "played more than downloaded";
        return null;
    }

    static int randomChecks() {
        int bad = 0;
        for (int s = 0; s < 2_000; s++) {
            Random r = new Random((96_000L + s) * 0x9E3779B97F4A7C15L);
            double seg = new double[]{1, 2, 4}[r.nextInt(3)], target = 2 + r.nextInt(10); boolean cu = r.nextBoolean();
            String e; try { e = abrCheck(live(trace(96_000 + s, 2_000), seg, target, cu, 40 + r.nextInt(60))); } catch (Throwable t) { e = t.toString(); }
            if (e == null) {                                                     // fan-out: the sorted scan must agree with the event queue on a few edges
                int v = 50 + r.nextInt(500); double jit = r.nextDouble(); boolean col = r.nextBoolean(); List<Double> times = new ArrayList<>(); Random q = new Random(s);
                for (int i = 0; i < v; i++) times.add(q.nextDouble() * jit);
                long scan; List<Double> sorted = new ArrayList<>(times); Collections.sort(sorted); { double readyAt = Double.POSITIVE_INFINITY, infl = -1; long m = 0;
                    for (double t : sorted) { if (t >= readyAt) continue; if (col && t < infl) continue; m++; double done = t + 0.11; readyAt = bug("EARLYHIT") ? Math.min(readyAt, t) : Math.min(readyAt, done); infl = Math.max(infl, done); } scan = m; }
                if (scan != missesByEvents(times, 0.11, col)) e = "fan-out counts differ";
                double J = 100 + r.nextDouble() * 50, d = seg, L = joinLatency(J, d, 3);
                if (L < ENC + CDN + 3 * d - 1e-9 || L > ENC + CDN + 4 * d + 1e-9) e = "join latency out of [3d, 4d] + delays";
            }
            if (e != null) bad++;
        }
        return bad;
    }

    public static void main(String[] a) {
        System.out.println("== 1. Glass-to-glass latency (encode 0.5 s + CDN 0.2 s + waiting for the chunk + 3 chunks of hold-back) ==");
        String lt = latencyTable(true);
        System.out.println("  * requests per viewer per second: one media chunk + one playlist reload per chunk");
        System.out.println("  simulated averages within 5% of the formula: " + (lt.isEmpty() ? "all 6" : "NOT: " + lt));
        System.out.println("\n== 2. CDN fan-out: 1,000,000 viewers of one channel, 50 edges, one new 2 s segment ==");
        String[][] modes = {{"no collapsing, no shield", "0", "0"}, {"collapsing at the edges", "1", "0"}, {"collapsing at edges + shield", "1", "1"}};
        for (double jit : new double[]{1.0, 0.02}) {
            System.out.println("  requests spread over " + (jit == 1.0 ? "1 s (players poll the playlist at random moments)" : "20 ms (LL-HLS blocking reloads all return at once)") + ":");
            for (String[] m : modes) { Fan f = fanOut(1_000_000, 50, jit, m[1].equals("1"), m[2].equals("1"), 7);
                System.out.printf("    %-30s edge misses %,9d   origin requests %,9d%s%n", m[0], f.edgeMisses(), f.origin(), m[2].equals("1") ? String.format("   (shield got %,d)", f.shieldReqs()) : ""); }
        }
        System.out.println("\n== 3. Live ABR: 2 s segments, the same 600 s bandwidth trace, different latency targets ==");
        double[] bw = trace(42, 2_000); double mean = 0; for (int i = 0; i < 600; i++) mean += bw[i] / 600;
        System.out.printf("  trace: mean %.2f Mbps over the first 600 s%n", mean);
        System.out.printf("  %-9s %-9s %9s %11s %9s %12s %10s %8s%n", "target", "catch-up", "stall s", "avg Mbps", "switches", "latency end", "max", "check");
        for (double tg : new double[]{3, 5, 8, 12}) for (boolean cu : new boolean[]{false, true}) {
            Abr r = live(bw, 2.0, tg, cu, 300); String c = abrCheck(r);
            System.out.printf("  %-9s %-9s %9.1f %11.2f %9d %11.1fs %9.1fs %8s%n", (int) tg + " s", cu ? "1.1x" : "off", r.stall(), r.avgMbps(), r.switches(), r.endLat(), r.maxLat(), c == null ? "ok" : c);
        }
        System.out.println("\n== 4. Random checks and planted bugs ==");
        System.out.println("  real design: " + randomChecks() + " of 2,000 random cases fail (ABR invariants, two fan-out counts, join latency bounds)");
        String[] bugs = {"HOLDBACK2", "OFFBYONECHUNK", "EARLYHIT", "SHIELDNOCOLLAPSE", "FETCHFUTURE", "NOSTALLCOUNT", "CATCHUPSTALL"};
        int caught = 0;
        for (String b : bugs) { BUGS.add(b); int rc = randomChecks(); String lt2 = latencyTable(false); Fan f = fanOut(1_000_000, 50, 1.0, true, true, 7); BUGS.clear();
            boolean shieldBad = f.origin() != 1; boolean c = rc > 0 || !lt2.isEmpty() || shieldBad; if (c) caught++;
            System.out.printf("  planted bug %-17s %,5d of 2,000 random cases, latency table %s, shield origin requests %d%n", b, rc, lt2.isEmpty() ? "ok" : "off", f.origin()); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. Glass-to-glass latency (encode 0.5 s + CDN 0.2 s + waiting for the chunk + 3 chunks of hold-back) ==
                            formula  simulated    min-max   requests/s *
  HLS, 6 s segments          21.70s     21.70s 18.70-24.70s        0.3
  HLS, 4 s segments          14.70s     14.70s 12.70-16.70s        0.5
  HLS, 2 s segments           7.70s      7.69s  6.70- 8.70s        1.0
  HLS, 1 s segments           4.20s      4.20s  3.70- 4.70s        2.0
  LL-HLS, 0.5 s parts         2.45s      2.45s  2.20- 2.70s        4.0
  LL-HLS, 0.333 s parts       1.87s      1.87s  1.70- 2.03s        6.0
  * requests per viewer per second: one media chunk + one playlist reload per chunk
  simulated averages within 5% of the formula: all 6

== 2. CDN fan-out: 1,000,000 viewers of one channel, 50 edges, one new 2 s segment ==
  requests spread over 1 s (players poll the playlist at random moments):
    no collapsing, no shield       edge misses   110,258   origin requests   110,258
    collapsing at the edges        edge misses        50   origin requests        50
    collapsing at edges + shield   edge misses        50   origin requests         1   (shield got 50)
  requests spread over 20 ms (LL-HLS blocking reloads all return at once):
    no collapsing, no shield       edge misses 1,000,000   origin requests 1,000,000
    collapsing at the edges        edge misses        50   origin requests        50
    collapsing at edges + shield   edge misses        50   origin requests         1   (shield got 50)

== 3. Live ABR: 2 s segments, the same 600 s bandwidth trace, different latency targets ==
  trace: mean 4.65 Mbps over the first 600 s
  target    catch-up    stall s    avg Mbps  switches  latency end        max    check
  3 s       off            20.7        2.81        42        24.7s      24.7s       ok
  3 s       1.1x           46.0        2.81        42        10.0s      24.7s       ok
  5 s       off            18.7        2.81        42        24.7s      24.7s       ok
  5 s       1.1x           21.5        2.81        42        10.2s      24.7s       ok
  8 s       off            14.7        2.80        41        24.7s      24.7s       ok
  8 s       1.1x           17.5        2.80        41        10.7s      24.7s       ok
  12 s      off            10.7        2.80        40        24.7s      24.7s       ok
  12 s      1.1x           13.4        2.80        40        12.4s      24.7s       ok

== 4. Random checks and planted bugs ==
  real design: 0 of 2,000 random cases fail (ABR invariants, two fan-out counts, join latency bounds)
  planted bug HOLDBACK2         2,000 of 2,000 random cases, latency table off, shield origin requests 1
  planted bug OFFBYONECHUNK     2,000 of 2,000 random cases, latency table off, shield origin requests 1
  planted bug EARLYHIT          1,035 of 2,000 random cases, latency table ok, shield origin requests 1
  planted bug SHIELDNOCOLLAPSE      0 of 2,000 random cases, latency table ok, shield origin requests 50
  planted bug FETCHFUTURE       1,999 of 2,000 random cases, latency table ok, shield origin requests 1
  planted bug NOSTALLCOUNT      2,000 of 2,000 random cases, latency table ok, shield origin requests 1
  planted bug CATCHUPSTALL        980 of 2,000 random cases, latency table ok, shield origin requests 1
  7/7 planted bugs caught
```

**Part 1, latency:**
- The formula is encode and CDN delay (0.7 s), plus half a chunk on average (the frame you see was captured somewhere inside its chunk, and you joined somewhere inside the newest one), plus the hold-back of 3 chunks: **0.7 + 3.5d**. The simulated averages matched it in all six rows, and the min–max columns show the spread of exactly one chunk.
- **Hold-back dominates** with long segments: 6 s segments give 21.7 s on average, of which 18 s is the hold-back.
- **Shorter chunks cost requests:** each chunk is one media request plus one playlist reload, so 0.333 s parts mean 6 requests per viewer per second against 1 for 2 s segments. They also mean less compression efficiency per file and more keyframes if parts had to start on them (LL-HLS parts don't need to, segments do).
- **Below about 1 s,** HTTP chunks stop making sense; WebRTC (UDP, no segments, the player plays frames as they arrive) is the tool, at a higher per-viewer cost.

## 10. Deep dive: CDN fan-out and request collapsing
> **In one line:** when a new segment appears, every viewer of the channel asks for it within a second; without collapsing that becomes a stampede on the origin.
>
> **Picture:** a newsstand where 20,000 people arrive within one second for today's paper; one clerk goes to the depot, everyone else waits for that clerk.

- **The numbers from part 2:** with requests spread over 1 s, each edge's misses are the requests that arrive during the 110 ms before the first fetch returns: 110,258 origin requests for one segment. With LL-HLS blocking reloads, all players are released at the same instant when a part appears, so all 1,000,000 requests arrive within 20 ms and **every one** misses.
- **Collapsing at the edge** turns each edge's burst into one request: 50. **A shield that also collapses** turns the edges' 50 into **1** origin request per segment per rendition, which is the property you need for a 10-million-viewer event.
- **Playlists:** cached for at most a part's duration; with blocking reloads the edge itself holds the request open and fans out the answer when the next part arrives.
- **Cache keys:** ignore viewer-specific query strings (tokens) in the cache key, or every viewer misses.
- **Multi-CDN** for the biggest events: steer by region and performance, with the same origin shield behind all of them.

## 11. Deep dive: request collapsing in code, timed
> **In one line:** a map from segment to an in-flight future: the first miss fetches, everyone else waits on the same future.
>
> **Picture:** one clerk's ticket on the hook; everyone else holds a copy of the same ticket.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;

public class LiveBench {                                                        // System design Day 96: an edge cache with and without request collapsing, 8 threads
    interface Edge { byte[] get(long seg) throws Exception; }
    static final AtomicLong originFetches = new AtomicLong();
    static byte[] origin(long seg) { originFetches.incrementAndGet(); LockSupport.parkNanos(2_000_000); return new byte[]{(byte) seg}; }   // a 2 ms origin round trip
    static final class Naive implements Edge {                                  // check, then fetch, then put: concurrent misses all go to the origin
        final ConcurrentHashMap<Long, byte[]> cache = new ConcurrentHashMap<>();
        public byte[] get(long seg) { byte[] v = cache.get(seg); if (v == null) { v = origin(seg); cache.put(seg, v); } return v; }
    }
    static final class Collapsing implements Edge {                             // one in-flight future per key: later misses wait on it
        final ConcurrentHashMap<Long, CompletableFuture<byte[]>> cache = new ConcurrentHashMap<>();
        public byte[] get(long seg) throws Exception {
            CompletableFuture<byte[]> f = cache.get(seg);
            if (f == null) { CompletableFuture<byte[]> mine = new CompletableFuture<>(); f = cache.putIfAbsent(seg, mine); if (f == null) { f = mine; try { mine.complete(origin(seg)); } catch (Throwable t) { cache.remove(seg, mine); mine.completeExceptionally(t); } } }
            return f.get();
        }
    }
    static String run(Edge e, int threads, long millis) throws Exception {
        originFetches.set(0); AtomicLong served = new AtomicLong(); AtomicLong latest = new AtomicLong(0); AtomicBoolean stop = new AtomicBoolean();
        Thread pub = new Thread(() -> { while (!stop.get()) { LockSupport.parkNanos(20_000_000); latest.incrementAndGet(); } });   // a new segment every 20 ms
        Thread[] ts = new Thread[threads];
        for (int i = 0; i < threads; i++) ts[i] = new Thread(() -> { try { while (!stop.get()) { e.get(latest.get()); served.incrementAndGet(); } } catch (Exception x) { throw new RuntimeException(x); } });
        pub.start(); for (Thread t : ts) t.start(); Thread.sleep(millis); stop.set(true); pub.join(); for (Thread t : ts) t.join();
        long segs = latest.get() + 1;
        return String.format("%,.0f requests/s, %.2f origin fetches per segment (%,d fetches, %,d segments)", served.get() / (millis / 1000.0), (double) originFetches.get() / segs, originFetches.get(), segs);
    }
    public static void main(String[] a) throws Exception {
        run(new Naive(), 8, 300); run(new Collapsing(), 8, 300);                // warm-up
        System.out.println("== One hot channel at one edge: 8 request threads, a new segment every 20 ms, 2 ms origin fetch, 2 s per run ==");
        for (int rep = 1; rep <= 2; rep++) {
            System.out.println("  run " + rep + ": naive       " + run(new Naive(), 8, 2_000));
            System.out.println("  run " + rep + ": collapsing  " + run(new Collapsing(), 8, 2_000));
        }
    }
}
```

Real output (JDK 21):

```text
== One hot channel at one edge: 8 request threads, a new segment every 20 ms, 2 ms origin fetch, 2 s per run ==
  run 1: naive       21,693,329 requests/s, 7.91 origin fetches per segment (799 fetches, 101 segments)
  run 1: collapsing  24,086,008 requests/s, 0.99 origin fetches per segment (100 fetches, 101 segments)
  run 2: naive       22,558,171 requests/s, 7.92 origin fetches per segment (800 fetches, 101 segments)
  run 2: collapsing  21,323,698 requests/s, 0.99 origin fetches per segment (100 fetches, 101 segments)
```

- **Naive check-then-fetch** (`get`; if missing, fetch and `put`): all 8 threads miss each new segment during the 2 ms fetch, so 7.90–7.92 origin fetches per segment.
- **Collapsing** (`putIfAbsent` of a `CompletableFuture`, then `get()` on whichever future won): 0.99 fetch per segment (the newest segment had just been published when the run stopped, so slightly under 1). On a failed fetch, remove the future so the next request retries instead of caching the error.
- **Throughput was similar** (20.7–23.3 against 19.5–24.1 million requests a second), because almost every request is a hit served from memory; collapsing costs nothing on the hit path and saves the origin on the miss path.
- `ConcurrentHashMap.computeIfAbsent` would also work, but it runs the fetch while holding the bin's lock, blocking other keys in the same bin for the whole fetch; putting a future in first and fetching outside the map avoids that.

## 12. Deep dive: the live player: ABR, stalls and catch-up
> **In one line:** a live player can't buffer more than its latency allows, so dips cause stalls, every stall adds latency, and only catching up brings it back.
>
> **Picture:** walking behind a parade at a fixed distance: if you stop to tie a shoe, you fall behind for good unless you walk a little faster afterwards.

- **The live edge caps the buffer:** the most that can be downloaded ahead is latency − (encode + CDN), right after a chunk appears, falling to latency − (encode + CDN + one chunk) just before the next (practice C4). A 3 s target leaves almost no buffer, so in part 3 it stalled 20.7 s over 600 s against 10.7 s for a 12 s target.
- **Without catch-up, stalls accumulate into latency:** every configuration ended 24.7 s behind live. Once a deep dip drains the buffer completely, the player can only fetch each new segment as it appears, so from then on it is exactly as far behind as the dip pushed it, whatever its target was.
- **With 1.1× catch-up** the players got back to 10.0–12.4 s, but stalled more (46.0 s at a 3 s target), because faster playback drains the small buffer. Real players catch up gently (1.03–1.1×), only with a healthy buffer, and may jump to the live edge after a long stall instead.
- **ABR for live** should be more conservative than for on-demand: switch down early (the buffer is small), switch up slowly, and prefer stable quality over chasing the throughput estimate. Every configuration here switched quality about 40 times in 300 segments, a sign that the simple 80%-of-throughput rule is too twitchy.
- **Choose the latency mode per channel:** chat-heavy streams want low latency; a sports broadcast to TVs on hotel Wi-Fi may prefer 10 s and no stalls.

## 13. Failures
> **In one line:** keep the stream alive through any single failure, and make the player ride out short gaps.
>
> **Picture:** the studio's emergency drills.

| Failure | What happens | Mitigation |
|---|---|---|
| Ingest node dies | The streamer's connection drops | The app reconnects (to another node via DNS/anycast); the registry moves the channel; players see a short gap, not an ended stream |
| Transcoder dies | The renditions stop | A standby picks up from the registry; pass the source through meanwhile; health checks per job |
| Packager or origin slow | Chunks arrive late; players stall | Two packagers per popular channel writing to two origins (redundant playlists); players switch playlists on errors |
| Shield region down | Edges miss | Fail over to another shield; origin capacity sized for a few shields at once |
| Edge stampede on a new segment | Origin overload | Collapsing at edge and shield (section 10) |
| Streamer's uplink degrades | Source bitrate drops or frames drop | SRT recovery; the ladder still serves lower renditions; tell the streamer to lower their bitrate |
| Viewer's network dips | Stalls | ABR down-switch, a buffer appropriate to the latency mode, catch-up afterwards |
| Huge event | Millions join in minutes | Pre-warm shields and edges, multi-CDN, a waiting room for the web front end (Day 90) |

## 14. Java built-ins used today, explained
> **In one line:** what the simulations and the cache use, and what each costs.
>
> **Picture:** the tools on the studio bench.

| Built-in | Use today | Cost |
|---|---|---|
| `ConcurrentHashMap.putIfAbsent` / `get` | the collapsing cache: at most one future per segment | `get` is lock-free; `putIfAbsent` locks one bin briefly |
| `CompletableFuture.complete` / `get` | one fetch result shared by every waiter | waiters park until `complete`; then all wake |
| `ConcurrentHashMap.computeIfAbsent` | not used: it holds the bin lock during the compute | fine for fast computes, risky for slow fetches |
| `LockSupport.parkNanos` | simulating a 2 ms origin round trip and a 20 ms publisher without busy-waiting | a system call; real time, so timings vary |
| `AtomicLong` / `AtomicBoolean` | counters and the stop flag shared by threads | a CAS or volatile access |
| `PriorityQueue<double[]>` | the event-queue count of edge misses (fetch completions before requests at the same time) | O(log n) per event |
| `Collections.sort` on `List<Double>` | sorting request times for the scan | O(n log n); boxing a million `Double`s is the slowest part of the simulation |
| `Random` with a spread seed | reproducible traces and arrivals | O(1) per number |

## 15. Common mistakes
> **In one line:** treating live like on-demand.
>
> **Picture:** a newspaper printed the next morning.

1. **Long segments for low latency:** 6 s segments mean about 20 s behind live, whatever else you do.
2. **No request collapsing:** every new segment becomes a stampede, worst with LL-HLS, where requests are synchronised.
3. **Caching playlists too long** (players see stale playlists and fall behind), or not at all (the origin gets every reload).
4. **Keyframe interval not matching the segment length:** segments can't start on keyframes, so quality switches glitch or segments grow.
5. **A big buffer target in low-latency mode:** impossible; the live edge caps it.
6. **No catch-up:** latency only grows during a session.
7. **Tokens in the cache key:** every viewer misses.
8. **Transcoding every channel's full ladder:** most channels have a handful of viewers; pass the source through.
9. **One packager per channel without redundancy:** its failure ends the stream for everyone.
10. **Chat delivered to every viewer of a huge channel unthrottled:** hundreds of millions of messages a second.

## 16. Every-corner checklist
> **In one line:** say these before you finish.
>
> **Picture:** the director's checklist before going on air.

- [ ] Ingest protocol(s), authentication, reconnect, nearest point of presence.
- [ ] Transcoding: which channels get a ladder, GPUs, real-time headroom, keyframe alignment.
- [ ] Segment and part durations from the latency target; hold-back.
- [ ] Playlist caching and blocking reloads.
- [ ] Edge and shield collapsing; one origin request per chunk per rendition.
- [ ] Player: ABR rules for live, buffer limited by latency, catch-up, jump to live after long stalls.
- [ ] Recording and replays; retention and deletion.
- [ ] Chat fan-out and rate limits; viewer counts.
- [ ] Failures of each hop; redundant packagers and origins for big channels.
- [ ] Costs: egress, transcoding, storage; multi-CDN for events.

## 17. Interview questions with answers
> **In one line:** 30-second answers.
>
> **Picture:** the producer's grilling.

1. **Where does live latency come from?** Encoding and packaging, waiting for a chunk to finish, CDN propagation, and the player's hold-back of about 3 chunks. Average ≈ delays + 3.5 × chunk duration: 21.7 s with 6 s segments, 1.87 s with 0.333 s parts in today's model.
2. **How does LL-HLS cut latency?** Parts of a few hundred milliseconds published before the segment ends, preload hints, and blocking playlist reloads so the player learns about a part the moment it exists.
3. **What does lower latency cost?** More requests (6× from 2 s segments to 0.333 s parts), a smaller buffer and so more stalls, and synchronised request bursts at the CDN.
4. **How do you protect the origin when a million people want the same new segment?** Request collapsing at each edge and at a shield tier: one origin request per segment per rendition (part 2: from 1,000,000 to 1).
5. **Why not transcode every stream into 5 qualities?** Cost: most channels have few viewers; transcode where viewers need it, pass the source through otherwise.
6. **How does the player choose quality?** From a smoothed throughput estimate and its buffer; for live, be conservative because the buffer is capped by the latency target.
7. **What happens after a stall?** The player is further behind live; without catch-up that stays forever (all targets ended at 24.7 s in part 3); with gentle speed-up or a jump to the live edge it recovers.
8. **When do you use WebRTC instead?** Under about 1 s of latency (co-streaming, auctions, betting): no segments, UDP, but per-viewer server work, so it's expensive at millions of viewers.
9. **How do replays work?** The packager's segments are copied to object storage; a finished playlist over them is the replay, available as soon as the stream ends.
10. **How do you handle an ingest server failure?** The streamer's app reconnects to another node; the registry re-points the channel; viewers see a brief gap.

## 18. Scenario-based questions
> **In one line:** what you'd do.
>
> **Picture:** the incident channel on finals night.

1. **"The final starts in an hour; we expect 8 million viewers on one channel."** Pre-warm shields and edges, verify collapsing at every tier, add a second CDN, run redundant packagers and origins, turn on a waiting room for the web front end, and scale chat with sampling.
2. **"Viewers complain they hear goals from their neighbours 20 seconds earlier."** You're on 6 s segments with normal hold-back; move to 2 s segments or LL-HLS parts (about 2 s), and enable catch-up.
3. **"After moving to LL-HLS, origin traffic tripled."** Requests are now synchronised by blocking reloads; check that edges and shields collapse requests for parts and playlists, and that cache keys exclude tokens.
4. **"Mobile viewers stall a lot in low-latency mode."** The live edge caps their buffer; offer a normal-latency mode by default on mobile, make ABR down-switch earlier, and catch up gently.
5. **"A transcoder region is out of GPUs during a spike."** Drop middle renditions first, pass the source through for new small channels, and spill jobs to another region (the ingest can forward the feed).
6. **"A streamer's replay is missing the last 10 minutes."** The recorder fell behind or the stream ended abruptly before the last segments were copied; record from the packager's output with acknowledgements and finish the playlist on reconnect timeout, not on disconnect.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-96-practice-problems.md](day-96-practice-problems.md): estimates (egress, transcoding, requests), three design exercises with model answers, and six Java problems (latency from chunk sizes, the newest playable chunk and hold-back, edge misses with and without collapsing, the live buffer cap, a simple live ABR session, and segment boundaries with keyframes).
- **Quick revision:**
  - Ingest → transcode (ladder) → package (segments, parts, playlists) → origin → shield → edge → player.
  - Latency ≈ encode + CDN + 3.5 × chunk: 6 s → 21.7 s, 2 s → 7.7 s, 0.333 s parts → 1.87 s.
  - Shorter chunks: more requests (2 per chunk per viewer), smaller buffers, synchronised bursts.
  - Collapse at the edge and the shield: one origin request per chunk per rendition.
  - The live edge caps the buffer; stalls add latency; catch-up (1.03–1.1×) or a jump brings it back.
  - Egress dominates cost; transcode only where viewers need it; replays are the same segments.
