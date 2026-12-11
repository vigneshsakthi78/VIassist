# System Design Day 39: Design Live Comments and Reactions for a Huge Live Stream, Like YouTube Live Chat, Facebook Live or a Cricket Final on Hotstar (requirements, estimates for 25 million viewers: 20,833 comments and 500,000 reactions a second in, and why "every comment to every viewer" would be 5 × 10^11 messages a second, sampling the firehose: first-come-first-shown showed only bots in a simulation, picking random distinct users cut bots to 1.3%, placing viewers on gateways by video cut internal fan-out 47.7×, relay trees, counting 32 million taps with `LongAdder` and local batches instead of one hot counter, and reconnect storms where retrying every second without jitter took 499 s to bring back a million viewers and spreading the first try took 53.4 s)

**Goal:**
- Design the chat box and the floating hearts next to a live video, for one stream with tens of millions of viewers and for thousands of small streams at the same time.
- Explain the hard parts: **you can't send every comment to every viewer** (so you choose what to show), **one stream is a giant hot key** (so counting and fan-out must be split), **millions of open connections** (so gateways are the core of the system), and **mass reconnects after a failure** (so clients must back off with jitter).
- Ready for: "Design YouTube Live chat", "Design Facebook Live reactions", "How do you push messages to 10 million WebSockets?", "What do you do when comments come faster than anyone can read?", "How do you count likes on one hot item?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries, on an 8-core Linux box.
- `LiveEstimates`, `Sampling`, `Fanout` and `Reconnect` are deterministic (fixed seeds, no clocks): each printed the same output on 3 runs (same md5). They are **simulations with made-up but stated numbers** (traffic mix, gateway capacity, send costs, accept rate). Their outputs are exact for those assumptions; use them for directions and ratios, not as real-world rates.
- `Reactions` measures real time on real threads, so **its numbers change on every run**. The ranges in §10 cover 7 runs (6 earlier runs plus the pasted one); read the ratios.
- How YouTube, Facebook, Twitch and Hotstar actually build their chat is described **as I know it from public talks and blog posts, not run here**; the 25 million figure is roughly the concurrency Hotstar reported for big cricket matches, as I know it.
- One correction made while building it: the first `Reconnect` table printed `-0.1 s` for a policy that never finished; it now prints `>600 s` and how many clients got in by then.

---

## 1. The problem
> **In one line:** let millions of people watching the same live video send comments and reactions, and show everyone a lively, fair, fast slice of them within a second or two.
>
> **Picture:** a stadium where 25 million fans shout at once. Nobody can hear everyone, so a few announcers read out a handful of shouts every second, and a big screen shows how loud each section is cheering.

- **Comments:** short texts tied to one live stream; shown in a scrolling box, newest at the bottom.
- **Reactions:** taps (heart, laugh, wow…) that appear as floating icons and a running count.
- **Two very different scales:** most streams have a handful of viewers; a few have millions. The design must handle both without special-casing every stream by hand.
- **It's ephemeral:** a comment matters for seconds. Missing a few is fine; showing them 30 s late is not.

## 2. Key definitions
> **In one line:** the vocabulary of live chat.
>
> **Picture:** the stadium's control room labels.

| Term | Meaning |
|---|---|
| Live stream / room | one video and its chat; all viewers of it share one comment stream |
| WebSocket | a long-lived two-way connection between browser/app and server; the server can push at any time |
| Gateway (edge / connection server) | a server that holds many WebSocket connections and pushes messages down them |
| Fan-out | copying one message to many receivers |
| Subscription | "gateway G has viewers of stream S", so S's messages must reach G |
| Firehose | the full, unsampled stream of incoming comments |
| Sampling | choosing which comments to show when there are more than people can read |
| Batching | sending several comments or a second's worth of reaction counts in one frame |
| Hot key | one item (a stream, a counter) that receives a huge share of the traffic |
| Local aggregation | summing on each gateway first and sending only the sum upward |
| Jitter | a random delay added so clients don't all act at the same instant |
| Thundering herd / reconnect storm | many clients reconnecting at once after a failure, overloading the servers |
| Sequence number (seq) | a per-stream counter on each shown batch, so clients can spot gaps and resume |
| Local echo | showing your own comment on your screen at once, even if it isn't picked for everyone |

## 3. Step 1: requirements
> **In one line:** deliver a readable, fair, fresh chat and accurate-enough reaction counts, at any audience size.
>
> **Picture:** the announcers' rule card: read a few, read them fast, don't let the loudest drown everyone.

**Functional:**
- Post a comment to a live stream; see others' comments in near real time; see your own at once.
- Send reactions; see floating reactions and approximate totals.
- Moderation: block words and links, rate-limit users, ban and delete; deleted comments disappear for everyone.
- Late joiners see the last few comments; after the stream, comments can be replayed alongside the video (nice to have).
- Pinned and highlighted comments (host's, paid "super chats"), as I know these products.

**Non-functional:**
- **Latency:** comment visible to others within ~1–2 s; reactions within ~1–2 s.
- **Scale:** 25 million viewers on one stream; thousands of streams at once; millions of connections in total.
- **Availability over consistency:** losing or reordering a few comments is acceptable; the stream page must never fall over because the chat did.
- **Fairness and quality:** one user or bot farm must not take over what everyone sees.
- **Cost:** egress bandwidth and connections dominate; keep per-viewer traffic bounded.

## 4. Step 2: estimates
> **In one line:** the incoming load is modest; the outgoing fan-out is the monster, so cap what each viewer receives.
>
> **Picture:** 20,000 shouts a second is noisy but countable; repeating each shout to 25 million ears is impossible.

```java
// Back-of-envelope numbers for live comments and reactions on one huge live stream.
// Every input is an assumption stated here; change them and the program recomputes.
public class LiveEstimates {
    public static void main(String[] a) {
        double viewers = 25_000_000;          // peak concurrent viewers on one cricket final (assumed)
        double commenters = 0.05, perMin = 1;  // 5% of viewers send 1 comment a minute
        double reactors = 0.20, reactEvery = 10; // 20% tap a reaction once every 10 s
        double shown = 10;                     // a viewer can read about 10 comments a second at most
        double msgBytes = 200;                 // one comment on the wire, with ids and name
        double connsPerGateway = 100_000, kbPerConn = 20;

        double cps = viewers * commenters * perMin / 60, rps = viewers * reactors / reactEvery;
        System.out.printf("1) comments in: %,.0f viewers x %.0f%% x %.0f/min = %,.0f comments/s; reactions in: %,.0f/s%n", viewers, commenters * 100, perMin, cps, rps);
        System.out.printf("2) naive fan-out, every comment to every viewer: %,.0f x %,.0f = %.2e messages/s (impossible)%n", cps, viewers, cps * viewers);
        System.out.printf("   sampled to %.0f comments/s per viewer: %.2e messages/s, %.0f GB/s = %.0f Gbit/s at %.0f B each%n",
            shown, viewers * shown, viewers * shown * msgBytes / 1e9, viewers * shown * msgBytes * 8 / 1e9, msgBytes);
        System.out.printf("   batched once a second (one frame, ~10 comments, ~%.0f B compressed, assumed): %.0f GB/s = %.0f Gbit/s%n", 1_000.0, viewers * 1_000 / 1e9, viewers * 1_000 * 8 / 1e9);
        double gw = Math.ceil(viewers / connsPerGateway);
        System.out.printf("3) WebSocket gateways at %,.0f connections each: %.0f (plus ~50%% headroom = %.0f); memory per gateway at %.0f KB/conn = %.1f GB%n",
            connsPerGateway, gw, Math.ceil(gw * 1.5), kbPerConn, connsPerGateway * kbPerConn / 1e6);
        System.out.printf("4) reactions: one counter write per tap = %,.0f writes/s on ONE hot key; each gateway sums for 1 s and sends one update per reaction type (5 types): %,.0f writes/s%n", rps, gw * 5);
        double hours = 3, commentBytes = 300;
        System.out.printf("5) storing every comment for a %.0f h match: %,.0f comments x %.0f B = %.0f GB (fine for one cluster; replay and moderation need it)%n",
            hours, cps * hours * 3600, commentBytes, cps * hours * 3600 * commentBytes / 1e9);
        System.out.printf("6) if 10%% of gateways (%.0f) restart, %,.0f clients reconnect; spread over 30 s = %,.0f connects/s; all in 1 s = %,.0f%n",
            gw * 0.1, viewers * 0.1, viewers * 0.1 / 30, viewers * 0.1);
    }
}
```

Real output (JDK 21):

```text
1) comments in: 25,000,000 viewers x 5% x 1/min = 20,833 comments/s; reactions in: 500,000/s
2) naive fan-out, every comment to every viewer: 20,833 x 25,000,000 = 5.21e+11 messages/s (impossible)
   sampled to 10 comments/s per viewer: 2.50e+08 messages/s, 50 GB/s = 400 Gbit/s at 200 B each
   batched once a second (one frame, ~10 comments, ~1000 B compressed, assumed): 25 GB/s = 200 Gbit/s
3) WebSocket gateways at 100,000 connections each: 250 (plus ~50% headroom = 375); memory per gateway at 20 KB/conn = 2.0 GB
4) reactions: one counter write per tap = 500,000 writes/s on ONE hot key; each gateway sums for 1 s and sends one update per reaction type (5 types): 1,250 writes/s
5) storing every comment for a 3 h match: 225,000,000 comments x 300 B = 68 GB (fine for one cluster; replay and moderation need it)
6) if 10% of gateways (25) restart, 2,500,000 clients reconnect; spread over 30 s = 83,333 connects/s; all in 1 s = 2,500,000
```

- **Line 2 is the key insight:** all comments to all viewers is 5.21 × 10^11 messages a second. Capping each viewer at about 10 comments a second makes it 2.5 × 10^8, and batching them into one frame a second cuts bandwidth again (the 1,000 B frame size is an assumption).
- **Line 3:** a few hundred gateways for one giant stream; the connection count, not CPU, decides the fleet.
- **Line 4:** 500,000 reaction writes a second on one counter is a hot key no database likes; summing on the gateways first turns it into ~1,250 writes a second.
- **Line 6:** a failure that drops 10% of gateways sends 2.5 million reconnects; whether that arrives in 1 s or 30 s is decided by the client's retry code (§11).

## 5. Step 3: the API
> **In one line:** plain HTTP to send, one WebSocket per viewer to receive.
>
> **Picture:** a letterbox for shouting in, a loudspeaker for listening.

```text
POST /v1/streams/{streamId}/comments      {"text": "...", "clientMsgId": "uuid"}   -> 202 {"commentId": "...", "status": "accepted|held"}
POST /v1/streams/{streamId}/reactions     {"type": "heart"}                         -> 202 (or sent up the WebSocket, cheaper)
GET  wss://live.example.com/v1/streams/{streamId}/live?resumeFrom={seq}

server -> client frames (one per batch, ~1 per second):
{"t": "comments", "seq": 18234, "items": [{"id": "...", "user": "...", "text": "...", "ts": 1796551200123}, ...]}
{"t": "reactions", "window": "1796551200", "counts": {"heart": 81234, "wow": 3021}}
{"t": "delete", "ids": ["..."]}               // moderation tombstones
{"t": "pin", "item": {...}}
```

- `clientMsgId` makes a retried POST safe (the server de-duplicates).
- `202` with `held` lets moderation review a comment before others see it, while the author's own screen shows it at once (local echo).
- `resumeFrom` lets a reconnecting client ask for missed batches; the server answers from a short in-memory buffer or just carries on (§12).

## 6. Step 4: the data model
> **In one line:** keep the live path in memory and logs; write durable copies for replay and moderation, partitioned by stream and time.
>
> **Picture:** the announcers read from a whiteboard; a clerk copies everything into a book for later.

| Data | Where | Key | Notes |
|---|---|---|---|
| Comment log (firehose) | log/stream (Kafka-like) | partition by `streamId` | ordered per stream; feeds samplers, moderation, storage |
| Stored comments | wide-column store (Cassandra-like) | partition `(streamId, minuteBucket)`, cluster by `(ts, commentId)` | replay with the video, audit; buckets keep a giant stream's partition bounded |
| Shown batches | in memory on samplers, last ~2 minutes | `(streamId, seq)` | for `resumeFrom` and late joiners |
| Reaction counts | in memory + periodic snapshot | `(streamId, second, type)` | approximate, updated each second |
| Subscriptions | in memory on the pub/sub layer | `streamId → set of gateways` | rebuilt from gateways' reports if lost |
| Users, bans, mutes, word lists | relational DB + cache | `userId`, `streamId` | read on every comment, so cached |

## 7. Step 5: the high-level design
> **In one line:** comments flow in through a filter into a per-stream log, a sampler picks what everyone sees, a pub/sub layer carries it to the gateways that have viewers, and gateways push it down millions of sockets.
>
> **Picture:** shouts go to a desk, a moderator crosses out the rude ones, an announcer picks ten a second, and loudspeakers in every section repeat them.

```text
 viewers ──WebSocket──► Gateways (hold connections, know which streams their viewers watch)
    │                        ▲  push batches             │ local reaction sums (1/s)
    │ POST comment           │                           ▼
    ▼                    Pub/Sub or relay tree      Reaction aggregator (per stream)
 Comment API ─► Rate limit + fast filter ─► Comment log (partition = stream) ─► Sampler (per stream: picks ~10/s, assigns seq)
                         │                         │                              │
                         ▼                         ▼                              ▼
                    Async moderation (ML)    Comment store (replay)        Recent-batch buffer (resume)
                    -> delete tombstones
```

1. **Write path:** the API checks auth, rate limits and a fast filter (blocklist, links, repeats), then appends to the stream's log partition and returns 202. The author's app shows the comment immediately.
2. **Sampler:** one owner per stream (by partition) reads the log, drops what moderation flagged, **picks the comments to show** (§9) and emits one batch per second with a sequence number. Small streams: show everything.
3. **Fan-out:** the batch goes only to gateways that have viewers of that stream (§8), through pub/sub for normal streams or a relay tree for giant ones.
4. **Gateways** push the batch to each local viewer of the stream. A gateway knows its own `streamId → connections` map.
5. **Reactions:** gateways add up taps per stream and type for one second and send the sums to that stream's aggregator, which adds them and broadcasts totals once a second (§10).
6. **Moderation** runs asynchronously too; a late "delete" goes out as a tombstone frame so clients remove the comment.

## 8. Deep dive: fan-out and where viewers are placed
> **In one line:** a stream's messages must reach every gateway that has one of its viewers, so putting a stream's viewers on few gateways cuts internal traffic; giant streams need a relay tree.
>
> **Picture:** if all fans of one team sit in the same few sections, the announcer only needs those sections' loudspeakers.

```java
import java.util.*;

// Part 1: which gateways must receive a video's comment stream? Random placement vs video-affinity placement.
// Part 2: how long until the last gateway gets a message: one broker sending to all vs a relay tree.
public class Fanout {
    public static void main(String[] a) {
        int G = 400, CAPG = 5_000, VIDEOS = 10_000; long V = (long) G * CAPG * 9 / 10;   // 1.8M viewers, gateways 90% full
        double[] w = new double[VIDEOS]; double ws = 0; for (int i = 0; i < VIDEOS; i++) { w[i] = 1 / Math.pow(i + 1, 1.1); ws += w[i]; }
        int[] views = new int[VIDEOS]; long given = 0; for (int i = 0; i < VIDEOS; i++) { views[i] = (int) (V * w[i] / ws); given += views[i]; } views[0] += V - given;
        System.out.printf("Part 1: %,d viewers, %d gateways of %,d, %,d live videos with Zipf(1.1) popularity; biggest video %,d viewers, 1,000th %,d, last %,d%n", V, G, CAPG, VIDEOS, views[0], views[999], views[VIDEOS - 1]);
        // random: every viewer lands on a random gateway (respecting capacity)
        Random r = new Random(39); int[] load = new int[G]; long pairsRandom = 0; int maxGwRandom = 0;
        BitSet seen = new BitSet(G);
        for (int v = 0; v < VIDEOS; v++) {
            seen.clear();
            for (int k = 0; k < views[v]; k++) { int g; do g = r.nextInt(G); while (load[g] >= CAPG); load[g]++; seen.set(g); }
            pairsRandom += seen.cardinality(); maxGwRandom = Math.max(maxGwRandom, seen.cardinality());
        }
        // affinity: videos (biggest first) fill gateways in order; a video spills onto the next gateway when one is full
        int[] load2 = new int[G]; long pairsAff = 0; int maxGwAff = 0; int g = 0;
        for (int v = 0; v < VIDEOS; v++) {
            int left = views[v], used = 0;
            while (left > 0) { while (load2[g] >= CAPG) g = (g + 1) % G; int take = Math.min(left, CAPG - load2[g]); load2[g] += take; left -= take; used++; }
            pairsAff += used; maxGwAff = Math.max(maxGwAff, used);
        }
        int msgs = 10;   // each video's sampled stream: 10 batches a second
        System.out.printf("  random placement  : video->gateway subscriptions %,d, internal messages %,d/s, biggest video on %d gateways%n", pairsRandom, pairsRandom * msgs, maxGwRandom);
        System.out.printf("  affinity placement: video->gateway subscriptions %,d, internal messages %,d/s, biggest video on %d gateways%n", pairsAff, pairsAff * msgs, maxGwAff);
        System.out.printf("  -> affinity needs %.1fx fewer internal messages; the cost is uneven load when a video suddenly grows (rebalancing)%n", (double) pairsRandom / pairsAff);

        System.out.println("Part 2: time until the last gateway receives one batch (send cost 50 us per copy, 1 ms per network hop, assumed)");
        System.out.println("  gateways   flat (1 broker)   tree k=100   tree k=20   tree k=10");
        for (int gws : new int[]{400, 4_000, 40_000}) {
            StringBuilder sb = new StringBuilder(String.format("  %,8d", gws));
            for (int k : new int[]{Integer.MAX_VALUE, 100, 20, 10}) {
                int depth = 0; long reach = 1; while (reach < gws) { reach = (k == Integer.MAX_VALUE) ? gws : reach * k; depth++; }
                int perLevel = Math.min(k, gws);
                // each level: a node sends to up to k children one after another; the last child waits k sends + one hop
                double ms = 0; long nodes = 1;
                for (int d = 0; d < depth; d++) { long children = Math.min((long) gws, nodes * k); int fan = (int) Math.min(perLevel, (children + nodes - 1) / nodes); ms += fan * 0.05 + 1; nodes = children; }
                sb.append(String.format(k == Integer.MAX_VALUE ? "   %10.1f ms" : "  %8.1f ms", ms));
            }
            System.out.println(sb);
        }
    }
}
```

Real output (JDK 21):

```text
Part 1: 1,800,000 viewers, 400 gateways of 5,000, 10,000 live videos with Zipf(1.1) popularity; biggest video 277,558 viewers, 1,000th 136, last 10
  random placement  : video->gateway subscriptions 494,421, internal messages 4,944,210/s, biggest video on 400 gateways
  affinity placement: video->gateway subscriptions 10,357, internal messages 103,570/s, biggest video on 56 gateways
  -> affinity needs 47.7x fewer internal messages; the cost is uneven load when a video suddenly grows (rebalancing)
Part 2: time until the last gateway receives one batch (send cost 50 us per copy, 1 ms per network hop, assumed)
  gateways   flat (1 broker)   tree k=100   tree k=20   tree k=10
       400         21.0 ms       7.2 ms       4.0 ms       4.2 ms
     4,000        201.0 ms       9.0 ms       5.5 ms       5.7 ms
    40,000       2001.0 ms      13.2 ms       7.3 ms       7.2 ms
```

**What the run shows:**
- **Part 1:** with viewers on random gateways, the biggest stream (277,558 viewers) had viewers on **all 400** gateways, and the system needed 494,421 stream→gateway subscriptions: about **4.9 million internal messages a second** at 10 batches a second per stream. Placing viewers by stream (filling gateways stream by stream) needed only 10,357 subscriptions, **47.7× fewer**, and the biggest stream used 56 gateways (277,558 / 5,000 rounded up).
- The price of affinity: load is uneven when one stream suddenly grows (a wicket falls and a million people join), so you need spill-over to more gateways and rebalancing. Many designs use a **mix**: route by stream where possible (for example a consistent-hash on `streamId` choosing a group of gateways) and accept spreading for giant streams.
- **Part 2:** one broker sending a batch to 40,000 gateways one copy at a time takes **2,001 ms**, already too slow for a 1 s cycle. A relay tree (broker → relays → gateways) with 20 children per node reaches 40,000 gateways in **7.3 ms**. With 400 gateways, flat sending takes 21 ms, which is fine, so small systems don't need the tree. These times come from the assumed 50 µs per copy and 1 ms per hop.
- **Pull instead of push** (each gateway asks "anything new for stream S since seq N?" every second) also works and is simple to scale with caches, at the cost of up to one polling interval of extra delay, as I know some systems do it.

## 9. Deep dive: sampling the firehose
> **In one line:** when more comments arrive than anyone can read, pick a few per second, and pick by **user**, not by message, so the fastest and loudest senders don't take over.
>
> **Picture:** the announcer picks one shout from each of ten different fans, not ten shouts from the one fan with a megaphone.

```java
import java.util.*;

// Which comments get shown when thousands arrive per second but a viewer can read ~10?
// One video, 60 seconds. 50 bots send 20 comments/s each, arriving in the first 50 ms of every second
// (scripts are fast); 200 superfans send 1/s; 50,000 ordinary viewers each comment with probability 6% per
// second. The server picks 10 comments per second for the shared "shown" stream.
public class Sampling {
    record Msg(int user, int ms, int kind) {}       // kind 0 bot, 1 superfan, 2 ordinary
    static final int BOTS = 50, FANS = 200, ORD = 50_000, SHOW = 10, SECONDS = 60;

    public static void main(String[] a) {
        String[] names = {"FIFO (first 10 to arrive)", "random 10 of all messages", "random 10 distinct users", "per-user cap 1 per 30 s, then random", "cap + bots flagged by rate (>5/s)"};
        System.out.println("strategy                               bot share  superfan share  ordinary share  distinct users shown  ordinary posters shown");
        for (int s = 0; s < names.length; s++) {
            Random r = new Random(39);                 // same traffic for every strategy
            long[] byKind = new long[3]; Set<Integer> shownUsers = new HashSet<>(), ordPosters = new HashSet<>(), ordShown = new HashSet<>();
            Map<Integer, Integer> lastShown = new HashMap<>(); Map<Integer, Integer> rate = new HashMap<>();
            for (int sec = 0; sec < SECONDS; sec++) {
                List<Msg> in = new ArrayList<>();
                for (int b = 0; b < BOTS; b++) for (int k = 0; k < 20; k++) in.add(new Msg(b, r.nextInt(50), 0));
                for (int f = 0; f < FANS; f++) in.add(new Msg(BOTS + f, r.nextInt(1000), 1));
                for (int o = 0; o < ORD; o++) if (r.nextDouble() < 0.06) { in.add(new Msg(BOTS + FANS + o, r.nextInt(1000), 2)); ordPosters.add(BOTS + FANS + o); }
                in.sort(Comparator.comparingInt(Msg::ms));
                Random pick = new Random(1000L * s + sec);
                List<Msg> chosen = new ArrayList<>();
                rate.clear(); for (Msg m : in) rate.merge(m.user, 1, Integer::sum);
                switch (s) {
                    case 0 -> chosen.addAll(in.subList(0, SHOW));
                    case 1 -> { List<Msg> c = new ArrayList<>(in); Collections.shuffle(c, pick); chosen.addAll(c.subList(0, SHOW)); }
                    case 2 -> { Map<Integer, Msg> one = new LinkedHashMap<>(); for (Msg m : in) one.putIfAbsent(m.user, m);
                                List<Msg> c = new ArrayList<>(one.values()); Collections.shuffle(c, pick); chosen.addAll(c.subList(0, SHOW)); }
                    default -> { List<Msg> c = new ArrayList<>(); final int now = sec;
                                 for (Msg m : in) if (now - lastShown.getOrDefault(m.user, -1000) >= 30 && (s == 3 || rate.get(m.user) <= 5)) c.add(m);
                                 Collections.shuffle(c, pick);
                                 for (Msg m : c) { if (chosen.size() == SHOW) break; if (now - lastShown.getOrDefault(m.user, -1000) >= 30) { chosen.add(m); lastShown.put(m.user, now); } } }
                }
                for (Msg m : chosen) { byKind[m.kind]++; shownUsers.add(m.user); if (m.kind == 2) ordShown.add(m.user); }
            }
            long tot = byKind[0] + byKind[1] + byKind[2];
            System.out.printf("%-38s %8.1f%% %14.1f%% %14.1f%% %20d %13d of %,d%n", names[s], 100.0 * byKind[0] / tot, 100.0 * byKind[1] / tot, 100.0 * byKind[2] / tot, shownUsers.size(), ordShown.size(), ordPosters.size());
        }
        System.out.println("traffic per second: bots 1,000 msgs, superfans 200, ordinary ~3,000 (6% of 50,000); shown 10/s = 600 over 60 s");
    }
}
```

Real output (JDK 21):

```text
strategy                               bot share  superfan share  ordinary share  distinct users shown  ordinary posters shown
FIFO (first 10 to arrive)                 100.0%            0.0%            0.0%                   43             0 of 48,789
random 10 of all messages                  23.3%            4.5%           72.2%                  502           430 of 48,789
random 10 distinct users                    1.3%            4.2%           94.5%                  599           566 of 48,789
per-user cap 1 per 30 s, then random       11.2%            5.0%           83.8%                  582           503 of 48,789
cap + bots flagged by rate (>5/s)           0.0%            4.2%           95.8%                  597           573 of 48,789
traffic per second: bots 1,000 msgs, superfans 200, ordinary ~3,000 (6% of 50,000); shown 10/s = 600 over 60 s
```

**What the run shows:**
- **First-come-first-shown is the worst:** the 50 bots fire at the start of each second, so they took **100%** of what was shown, and none of the 48,789 ordinary viewers who commented were seen.
- **Random messages** sound fair, but bots send 1,000 of the ~4,200 messages a second, so they still got **23.3%**.
- **Random distinct users** (one message per user per second, then pick users at random) cut bots to **1.3%** and showed 599 different people in 600 slots.
- **An honest surprise:** a per-user cap of one shown comment per 30 s, picked from random messages, still gave bots **11.2%**: once a bot's 30 s were up it had 20 messages in the pool and was picked again at once. The cap limits each user but doesn't stop message-weighted picking from favouring heavy senders.
- **Cap + rate flagging** (users sending more than 5 messages a second are treated as bots) brought bots to **0%**. Real systems add spam models, account age, verified and paid comments, the host's friends, and language, as I know them.
- In every strategy except FIFO, superfans kept about 4–5%: fair for people who post every second.
- **Show everything below a threshold:** a stream with 50 comments a minute needs no sampling at all. Switch on sampling only when the rate passes what a person can read.

## 10. Deep dive: counting reactions on one hot stream
> **In one line:** don't make 500,000 updates a second to one shared counter; let each server (and each thread) count locally and add the sums once a second.
>
> **Picture:** each stadium section counts its own cheers on a clicker and shouts the total to the scoreboard once a second, instead of everyone running to the scoreboard.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// Counting reactions on one hot counter from many threads: 4,000,000 taps per thread.
// Times change on every run and every machine; read the ratios.
public class Reactions {
    static final int PER = 4_000_000;
    static long syncCount; static synchronized void syncInc() { syncCount++; }

    static long time(int threads, Runnable body) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(threads); CountDownLatch go = new CountDownLatch(1), done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) ex.submit(() -> { try { go.await(); body.run(); } catch (InterruptedException e) { } done.countDown(); });
        long s = System.nanoTime(); go.countDown(); done.await(); long ms = (System.nanoTime() - s) / 1_000_000; ex.shutdown(); return ms;
    }
    public static void main(String[] a) throws Exception {
        for (int warm = 0; warm < 2; warm++) {          // first pass warms up the JIT; only the second is printed
            if (warm == 1) System.out.println("threads  synchronized   AtomicLong   LongAdder   local batch of 1,000   (ms; counts checked)");
            for (int th : new int[]{1, 2, 4, 8}) {
                long want = (long) th * PER;
                syncCount = 0; long a1 = time(th, () -> { for (int i = 0; i < PER; i++) syncInc(); });
                AtomicLong al = new AtomicLong(); long a2 = time(th, () -> { for (int i = 0; i < PER; i++) al.incrementAndGet(); });
                LongAdder ad = new LongAdder(); long a3 = time(th, () -> { for (int i = 0; i < PER; i++) ad.increment(); });
                AtomicLong bt = new AtomicLong(); long a4 = time(th, () -> { long local = 0; for (int i = 0; i < PER; i++) { if (++local == 1_000) { bt.addAndGet(local); local = 0; } } bt.addAndGet(local); });
                boolean ok = syncCount == want && al.get() == want && ad.sum() == want && bt.get() == want;
                if (warm == 1) System.out.printf("%7d %12d %12d %11d %14d %22s%n", th, a1, a2, a3, a4, ok ? "all = " + String.format("%,d", want) : "COUNT WRONG");
            }
        }
    }
}
```

Real output (JDK 21):

```text
threads  synchronized   AtomicLong   LongAdder   local batch of 1,000   (ms; counts checked)
      1            9           19          33              1        all = 4,000,000
      2           57          103          33              1        all = 8,000,000
      4          287          233          35              1       all = 16,000,000
      8          954          508          41              2       all = 32,000,000
```

**What the runs show (7 runs, each thread doing 4,000,000 increments; all counts were correct):**
- **One thread:** `synchronized` 9–10 ms, `AtomicLong` 18–19 ms, `LongAdder` 32–33 ms. With no contention the lock is cheap.
- **8 threads on one counter:** `synchronized` 708–1,343 ms and `AtomicLong` 457–510 ms, both far slower than one thread, because every increment fights over the same memory (one cache line moving between cores). `LongAdder` stayed at 34–50 ms: it keeps several cells and adds them up only when you ask for the sum.
- **Local batches** (count in a local variable, add to the shared counter every 1,000) took 1–2 ms for 32 million taps. This is the same idea as gateway aggregation, one level down.
- **The system version:** each gateway sums taps per stream and type for one second, sends one small message to the stream's aggregator, which adds them up and broadcasts the totals once a second. 500,000 taps a second become about 1,250 messages a second (§4).
- **Accuracy:** counts are approximate in the moment; if a gateway dies, at most its last second of taps is lost. For likes that must be exact (a vote), write each tap to a log and count from it later.
- **Floating hearts don't need every tap:** the client animates "about this many hearts" from the per-second totals, and shows its own taps at once.

## 11. Deep dive: reconnect storms
> **In one line:** after a failure, a million clients reconnecting at the same instant can keep the fleet down; exponential backoff with jitter and a spread first attempt bring them back near the best possible speed.
>
> **Picture:** after a power cut, if everyone switches on their kettle at the same second the fuse blows again; if each waits a random few seconds, the lights stay on.

```java
import java.util.*;

// Reconnect storm: 1,000,000 viewers lose their gateway at t = 0 and reconnect to the rest of the fleet,
// which can accept 2,000 new connections per 100 ms tick (20,000/s, TLS handshakes cost CPU).
// When more clients try in a tick than it can accept, a random subset gets in; the rest are rejected and retry.
public class Reconnect {
    static final int N = 1_000_000, CAP = 2_000, MAXT = 6_000;   // 6,000 ticks = 600 s
    interface Policy { int firstTick(Random r); int nextWait(int attempt, Random r); }

    static String ts(int t) { return t < 0 ? "   >600 s" : String.format("%7.1f s", t / 10.0); }
    @SuppressWarnings("unchecked")
    public static void main(String[] a) {
        Object[][] pol = {
            {"retry every 1 s, no jitter", (Policy) new Policy() { public int firstTick(Random r) { return 0; } public int nextWait(int k, Random r) { return 10; } }},
            {"exponential 1,2,4..60 s, no jitter", new Policy() { public int firstTick(Random r) { return 0; } public int nextWait(int k, Random r) { return Math.min(600, 10 << Math.min(k - 1, 10)); } }},
            {"exponential + full jitter", new Policy() { public int firstTick(Random r) { return 0; } public int nextWait(int k, Random r) { return 1 + r.nextInt(Math.min(600, 10 << Math.min(k - 1, 10))); } }},
            {"spread first try over 0-50 s + full jitter", new Policy() { public int firstTick(Random r) { return r.nextInt(500); } public int nextWait(int k, Random r) { return 1 + r.nextInt(Math.min(600, 10 << Math.min(k - 1, 10))); } }},
        };
        System.out.println("policy                                       50% in    99% in   100% in   in by 600 s     attempts (wasted)    peak tries/tick");
        for (Object[] p : pol) {
            Policy po = (Policy) p[1]; Random r = new Random(2026);
            List<int[]>[] at = new List[MAXT + 700]; for (int i = 0; i < at.length; i++) at[i] = new ArrayList<>();
            for (int c = 0; c < N; c++) at[po.firstTick(r)].add(new int[]{c, 1});
            long attempts = 0; int connected = 0, peak = 0, t50 = -1, t99 = -1, t100 = -1;
            for (int t = 0; t < MAXT && connected < N; t++) {
                List<int[]> tries = at[t]; at[t] = null; attempts += tries.size(); peak = Math.max(peak, tries.size());
                Collections.shuffle(tries, r);
                int ok = Math.min(CAP, tries.size()); connected += ok;
                for (int i = ok; i < tries.size(); i++) { int[] c = tries.get(i); int nt = t + po.nextWait(c[1], r); c[1]++; at[nt].add(c); }
                if (t50 < 0 && connected >= N / 2) t50 = t; if (t99 < 0 && connected >= N * 99L / 100) t99 = t; if (connected == N) t100 = t;
            }
            System.out.printf("%-44s %s %s %s %,11d %,13d (%,d) %,10d%n", p[0], ts(t50), ts(t99), ts(t100), connected, attempts, attempts - N, peak);
        }
        System.out.println("best possible at 2,000 per tick: 50% at 25.0 s, 100% at 50.0 s, 1,000,000 attempts");
    }
}
```

Real output (JDK 21):

```text
policy                                       50% in    99% in   100% in   in by 600 s     attempts (wasted)    peak tries/tick
retry every 1 s, no jitter                     249.0 s   494.0 s   499.0 s   1,000,000   250,500,000 (249,500,000)  1,000,000
exponential 1,2,4..60 s, no jitter              >600 s    >600 s    >600 s      30,000    14,790,000 (13,790,000)  1,000,000
exponential + full jitter                       24.9 s    75.4 s    92.6 s   1,000,000     6,294,193 (5,294,193)  1,000,000
spread first try over 0-50 s + full jitter      25.0 s    49.5 s    53.4 s   1,000,000     1,057,529 (57,529)      2,256
best possible at 2,000 per tick: 50% at 25.0 s, 100% at 50.0 s, 1,000,000 attempts
```

**What the run shows** (the fleet accepts 2,000 new connections per 100 ms, so the best possible is all 1,000,000 back in 50 s):
- **Retry every 1 s without jitter:** everyone retries in the same 100 ms slot, so the servers use only 1 slot in 10. It took **499 s** to bring everyone back, with **249.5 million** wasted attempts (each one a TLS handshake that is thrown away).
- **Exponential backoff without jitter:** clients stay synchronised in waves; only **30,000** clients were back after 600 s. Backoff alone doesn't help if everyone backs off identically.
- **Exponential backoff with full jitter:** 99% back in 75.4 s, all in 92.6 s, 5.3 million wasted attempts. The first instant still had 1,000,000 tries at once.
- **Spread the first try over 0–50 s, plus jittered backoff:** all back in **53.4 s**, close to the 50 s floor, with only 57,529 wasted attempts and a peak of 2,256 tries per tick.
- **Also on the server side:** gateways should drain gracefully on deploys (tell clients "reconnect within N seconds, at a random time"), and the load balancer should limit new-connection rate per gateway. Mobile clients should also wait for the app to be in the foreground, as I know common practice.

## 12. Deep dive: ordering, gaps, late joiners and moderation (as I know them, not run)
> **In one line:** order and completeness are "best effort" for live chat; a sequence number per stream makes gaps visible, and moderation runs both before and after showing.
>
> **Picture:** the announcer numbers each batch; if you missed number 17, you can ask for it, but if it was long ago, you just carry on.

- **Order:** the sampler is the single writer per stream, so its `seq` gives a total order of shown batches. Comments from different users within a second have no "true" order anyway.
- **Gaps:** a client that sees seq 17 then 19 asks for 18 (`resumeFrom`), served from the sampler's 2-minute buffer. Older gaps are skipped; nobody wants five-minute-old chat.
- **Late joiners:** get the last N batches from the buffer, then live.
- **Duplicates:** `clientMsgId` on the write path; `seq` on the read path (clients drop a batch they already have).
- **Moderation before showing:** blocklists, link rules, rate limits, new-account limits, duplicate text, all fast enough to sit in the write path.
- **Moderation after showing:** slower ML models and user reports; deletion goes out as a tombstone, and stored copies are marked deleted.
- **The author's view:** local echo, so a user whose comment wasn't sampled still sees it; shadow-banned users see their own comments while nobody else does, as I know some platforms do.
- **Replay:** store comments with their offset into the video, so a recording can show them in time with playback.

## 13. Caching
> **In one line:** cache what every comment needs to check, and what every new viewer asks for first.
>
> **Picture:** the moderator's list of banned names taped to the desk, not fetched from the office for every shout.

- User profile, ban and mute status, stream settings, word lists: cached on the API servers with short TTLs and invalidation on change.
- Recent batches per stream: in memory on the sampler (and optionally replicated to the gateways) for late joiners and resumes.
- Reaction totals: the aggregator's in-memory values are the cache; snapshots go to storage every few seconds.

## 14. Failures
> **In one line:** every part can fail without taking the video down; the chat degrades instead of breaking.
>
> **Picture:** if one loudspeaker breaks, that section misses some shouts; the match goes on.

| Failure | Effect | Handling |
|---|---|---|
| A gateway dies | its viewers disconnect | clients reconnect with spread + jitter (§11) to other gateways; resume by `seq` |
| A sampler dies | that stream's chat pauses | a new owner takes the log partition (leader election, Day 38), resumes from the log offset |
| Pub/sub node dies | some gateways miss batches | redundant relays; gateways detect gaps by `seq` and re-subscribe |
| Aggregator dies | reaction totals freeze | gateways keep summing; a new aggregator starts from the last snapshot, counts slightly low |
| Moderation service slow | comments wait | fail open for trusted users, fail closed (hold) for new accounts |
| A sudden 10× spike (last over) | sampler and fan-out busy | sampling already caps output; shed reactions first, then comments, never the video |
| Comment store slow | replay data delayed | the live path doesn't wait on storage; the log buffers |

## 15. Java built-ins used today, explained
> **In one line:** every API used in the programs.
>
> **Picture:** the tools on the control-room desk.

| Built-in | What it does here |
|---|---|
| `Random(seed)`, `nextInt`, `nextDouble` | repeatable simulated traffic |
| `Collections.shuffle(list, random)` | random picks in `Sampling` and random winners in `Reconnect` |
| `LinkedHashMap.putIfAbsent` | first message per user, keeping arrival order |
| `BitSet` | which gateways a stream touches in `Fanout` |
| `List<int[]>[]` buckets by tick | a simple time wheel for scheduled retries |
| `ExecutorService`, `CountDownLatch` | start all threads together and wait for them in `Reactions` |
| `AtomicLong.incrementAndGet` / `addAndGet` | one shared counter with compare-and-set |
| `LongAdder.increment` / `sum` | a counter split into cells to avoid contention |
| `synchronized` method | a lock around the shared counter |
| `System.nanoTime()` | elapsed time for the benchmarks |
| `Math.pow` | the Zipf popularity weights |

## 16. Common mistakes
> **In one line:** the ways live chat falls over on the biggest day of the year.
>
> **Picture:** the stadium's worst match day.

1. **Broadcasting every comment to every viewer** of a giant stream.
2. **First-come-first-shown sampling,** which hands the chat to bots and scripts.
3. **Message-weighted random picks** with a per-user cap, which still favour heavy senders (§9).
4. **One database row per reaction counter** updated on every tap.
5. **Random placement of viewers** so every stream touches every gateway.
6. **One broker sending to tens of thousands of gateways** one after another.
7. **Clients that retry every second, or back off without jitter.**
8. **Making the video depend on the chat** (a chat outage breaks playback).
9. **Waiting for slow ML moderation** in the write path for everyone.
10. **No `seq`,** so clients can't detect gaps or duplicates.
11. **No local echo,** so users think their comment failed and post it five times.
12. **Storing comments in one partition per stream** with no time bucket (a hot, unbounded partition).

## 17. Every-corner checklist
> **In one line:** tick these before the final.
>
> **Picture:** the control room's pre-match checklist.

- [ ] Per-viewer output capped (about 10 comments a second) and batched; small streams show everything.
- [ ] Sampling picks by user, filters bots and spam, boosts host, paid and trusted comments.
- [ ] Viewers placed by stream where possible; relay tree or pull for giant streams.
- [ ] Reactions summed on gateways and aggregated per stream once a second; counters never a single hot row.
- [ ] Clients: spread first reconnect, exponential backoff with full jitter, resume by `seq`.
- [ ] Gateways drain gracefully; load balancer limits new connections per second.
- [ ] Write path: auth, rate limit, fast filters, idempotent `clientMsgId`, 202 + local echo.
- [ ] Async moderation with delete tombstones; author still sees held comments.
- [ ] Sampler ownership per stream with failover; 2-minute buffer for late joiners.
- [ ] Comments stored by `(stream, time bucket)` for replay and audit.
- [ ] Degrade order planned: reactions, then comments, never the video.
- [ ] Load-tested with a realistic spike (a wicket, a goal) and a gateway-fleet restart.

## 18. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **Why not send every comment to everyone?** 20,833 comments a second × 25 million viewers is 5 × 10^11 messages a second, and nobody can read more than a few a second anyway. Sample and cap.
2. **How do you choose which comments to show?** Pick by user (not by message), filter bots and spam, boost trusted and paid comments; in the simulation that took bots from 100% (FIFO) to 1.3%, and to 0% with rate flagging.
3. **How do you push to millions of clients?** WebSocket gateways each holding ~100,000 connections; a pub/sub layer or relay tree delivers each stream's batches only to gateways with its viewers.
4. **Why put a stream's viewers on the same gateways?** Fewer subscriptions: 47.7× fewer internal messages in the simulation; the cost is rebalancing when a stream grows.
5. **How do you count reactions on a hot stream?** Local aggregation per gateway per second, then a per-stream aggregator; inside a process, `LongAdder` or local batches instead of one `AtomicLong`.
6. **What happens when a gateway dies?** Its clients reconnect elsewhere with spread and jitter, and resume by sequence number; a few comments may be missed.
7. **Why jitter?** Without it, a million clients retry in the same instant; in the simulation, a fixed 1 s retry took 499 s instead of the 50 s floor.
8. **Do comments need total order?** Only per stream for what's shown; the sampler's sequence number gives that.
9. **Push or pull to gateways?** Push for low latency; pull with caching is simpler to scale for giant streams at the cost of a polling interval.
10. **How is moderation done without adding latency?** Fast checks in the write path, ML afterwards with delete tombstones; hold new accounts' comments.
11. **What's stored durably?** The comment log and a store partitioned by stream and time bucket for replay and audit; reaction totals as periodic snapshots.
12. **What degrades first under overload?** Reactions, then comment volume (stronger sampling); never the video stream itself.

## 19. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** the match-day incident log.

1. **During the final over, chat shows only "WIN BIG $$$" links.** FIFO sampling and fast bots. Switch to per-user sampling, rate-flag heavy senders, block links for new accounts.
2. **The pub/sub cluster's network saturates though comment volume is normal.** Viewers are spread randomly so every stream touches every gateway; route by stream and add relays for the giant stream.
3. **The reaction counter's database row is the top lock wait.** One write per tap; move to gateway aggregation and a per-second update.
4. **A deploy restarted 20% of gateways and the rest fell over.** Synchronised reconnects; add first-attempt spread, jittered backoff, graceful drain and a connection-rate limit.
5. **Users complain their comments "don't post".** They were accepted but not sampled; add local echo and maybe a "your comment was shown" indicator.
6. **Moderation latency spiked and chat froze for everyone.** ML was in the write path; move it async and keep only fast checks inline.
7. **A small stream suddenly goes viral (from 200 to 2 million viewers).** Affinity placement overloads its gateways; spill over to more gateways, switch the stream to the relay tree, and turn on sampling automatically above a rate.

## 20. Practice tasks
> **In one line:** do the practice set.
>
> **Picture:** match practice before the real game.

**Practice:** [Day 39 practice problems](day-39-practice-problems.md): 3 estimates, 3 designs with model answers (Twitch-style chat for many small streams, live polls/quiz for a TV show, moderation at scale) and 6 Java problems (per-user sampling with a cap, gateway-side reaction aggregation, a sequence-gap detector with resume, a relay-tree delivery time, a reconnect schedule with jitter, a sliding-window spam flagger), each checked against an independent Python version.

## 21. Quick revision
> **In one line:** the sticky note on the control-room monitor.
>
> **Picture:** five lines you'd say in the first minute of the interview.

- In is small, out is huge: cap each viewer at ~10 comments a second, batch once a second.
- Sample by user, not by message; filter bots; FIFO hands the chat to scripts.
- WebSocket gateways + pub/sub or relay tree; place viewers by stream to cut fan-out.
- Reactions: sum locally (gateway, thread), aggregate per stream once a second; `LongAdder` over one hot `AtomicLong`.
- Reconnects: spread the first try, exponential backoff with full jitter, resume by `seq`.
- Chat is best effort and never allowed to break the video.
