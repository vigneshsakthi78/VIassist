# System Design Day 60: A Real-Time Multiplayer Game Server (an authoritative server that runs the game in fixed ticks; what 100 players at 30 Hz cost in bandwidth, from 120,000 bytes a second per client down to 4,728; client-side prediction, where snapping to the server's state corrected the player 4,026 times in 6,000 ticks while replaying unacknowledged inputs corrected only the 84 real pushes; an interpolation buffer, which with 0–60 ms of jitter and 5% loss interpolated 39.1% of frames at 50 ms of delay and 95.5% at 100 ms; lag compensation, which turned 5–7% hits into 100% and also let 2.2–5.4% of hits land on players already behind cover; and what collision checks cost per tick, timed)

**Goal:**
- Design the server side of a fast online game (a shooter or a battle royale): players send inputs, a server decides what happens, and every player sees a smooth, fair, nearly current world over the internet's latency, jitter and loss.
- Know the choices that matter: **who decides** (an authoritative server, not the clients), **the tick** (a fixed simulation rate and its time budget), **what is sent** (snapshots, delta compression, quantisation, interest management), **UDP over TCP**, **client-side prediction and reconciliation**, **entity interpolation**, **lag compensation** and its unfairness, **spatial partitioning** to keep a tick inside its budget, and **the fleet** of match servers around it.
- Ready for: "Design the backend for a 100-player battle royale", "Why does my character snap back?", "Why do other players look like they teleport?", "I was shot after I got behind a wall. Why?", "TCP or UDP for a game?", "How many servers for 400,000 concurrent players?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Player counts, sizes and rates in the estimates are assumptions. What I say about real engines (Valve's Source, Quake, Overwatch, Unreal) is as I know it from their public write-ups; none of them was run today.
- `GameEstimates` and `Netcode` print the same output every run: the same md5 on 6 runs (`e89a5b3c` and `fb62fa33`), and the pasted output is a 7th. `Netcode` is a seeded simulation of one dimension of movement, not a real network or game.
- `TickCost` times real collision checks on this box; its ranges come from 7 runs (6 before the build plus the one pasted).
- It builds on [Day 46](day-46-game-matchmaking.md) (matchmaking hands a match to a server), [Day 25](day-25-proximity-service.md) (spatial grids) and [Day 39](day-39-live-comments-reactions.md) (fan-out to many connected clients).
- **Things I changed after a run:**
  - My first lag-compensation run had the target moving at 0.3 units a millisecond, so it crossed the 15-unit cover zone faster than any delay, and "hits behind cover" stayed at about 11% whatever the latency. Rewinding by the exact delay was also 100% by construction. I slowed the target to 0.05 units a millisecond, made the hitbox 1.5 units, kept the server's history only at its 30 Hz ticks, and added a rewind whose latency estimate is off by up to 50 ms.
  - My first `TickCost` printed "about 0 ms" as the naive estimate for 64,000 entities (the value was never filled in); it now scales the 16,000-entity time by (64,000 / 16,000)².
  - The 40-byte entity in `GameEstimates` now lists the entity id that makes up the 40 bytes.
  - While tracing the practice set's lag-compensation examples I found that `GameEstimates` and this lesson said the server rewinds "140 ms" (one-way latency plus the buffer). The shooter saw the world 140 ms before firing, but the shot takes another 40 ms to arrive, so from its arrival the rewind is 180 ms: the round trip plus the buffer. `Netcode` already rewound by that; the text now says so.
- **What the runs showed:**
  - **Bandwidth is shaped, not bought:** sending every player's raw state to everyone at 30 Hz is 120,000 B/s per client; quantising, sending only what changed, and only nearby players brings it to 4,728 B/s (38 kbit/s), and a 400,000-player region to 15.1 Gbit/s.
  - **Prediction needs reconciliation:** without prediction a player sees their own move a full round trip late (6 ticks); predicting and snapping to each snapshot corrected the player 4,026 times in 6,000 ticks; predicting and replaying unacknowledged inputs corrected only the 84 real pushes.
  - **Interpolation buys smoothness with delay:** with 0–60 ms of jitter and 5% loss, a 50 ms buffer interpolated 39.1% of frames, 100 ms 95.5%, 150 ms 99.6%; extrapolated frames were 3 to 4 times further off.
  - **Lag compensation is a trade:** without it 5.1–6.5% of perfectly aimed shots hit; rewinding hit 100% with the latency known and 62.5–63.9% with it off by up to 50 ms, and 2.23% (10 ms one way) to 5.35% (150 ms) of hits landed on a target already behind cover.
  - **A tick must fit its budget:** naive pair checks took 73.47–82.12 ms for 16,000 entities, over two 30 Hz ticks; a uniform grid took 0.838–0.962 ms, and 8.464–9.297 ms for 64,000.

---

## 1. The problem
> **In one line:** many players, each 20 to 150 ms away, must share one consistent world that feels instant to each of them.
>
> **Picture:** a referee on a pitch, with every player watching through a slightly delayed video feed.

A match has up to 100 players. Each presses keys and moves the mouse; each expects their character to respond at once, other players to move smoothly, and shots that looked like hits to be hits. Between them is the internet: tens to hundreds of milliseconds each way, varying from packet to packet (jitter), with some packets lost. And some players will cheat if the system trusts them.

## 2. Key definitions
> **In one line:** the words of game networking.
>
> **Picture:** the referee's rulebook.

- **Authoritative server:** the server runs the real simulation; clients send only inputs, and what the server says happened is what happened. It is the main defence against cheating, as clients can't simply claim a position or a hit.
- **Tick (tick rate):** one fixed simulation step; 30 Hz means one step every 33.3 ms. As I know them, Valve's competitive servers run at 64 or 128 Hz, and large battle royales lower (20–30 Hz).
- **Snapshot:** the server's state of the world (or the part one client needs) at a tick. **Delta compression:** sending only what changed since a snapshot the client acknowledged. **Quantisation:** sending a value with fewer bits (a position to 1/16 of a unit in 16 bits instead of a 32-bit float).
- **Interest management (area of interest, AOI):** sending each client only the entities it can see or hear.
- **Client-side prediction:** the client applies its own input at once without waiting for the server. **Reconciliation:** when a snapshot arrives, the client takes the server's state and re-applies the inputs the server hasn't processed yet.
- **Entity interpolation:** showing other players a fixed time (**the interpolation delay**) in the past, between two snapshots already received. **Extrapolation (dead reckoning):** guessing forward from the last snapshot when no later one has arrived.
- **Lag compensation (rewind):** when a shot arrives, the server checks it against where targets were at the moment the shooter saw them.
- **RTT:** round-trip time. **Jitter:** variation in one-way delay.

## 3. Step 1: requirements
> **In one line:** a fair, smooth game at a fixed tick for 100 players a match, in every region, without trusting clients.
>
> **Picture:** the referee's contract.

**Functional:**
- Accept a match from matchmaking (Day 46), start a server for it, let its players connect, run the match, report results and shut down.
- Run movement, physics, shooting and game rules on the server; accept only inputs from clients.
- Keep each client's view current enough to play: own movement instant, others smooth, hits fair.
- Reconnect a dropped player into the running match.

**Non-functional:**
- A fixed tick (30 Hz here) that never overruns its 33.3 ms budget, even in a busy fight.
- Bandwidth per client under about 100 kbit/s (mobile and poor connections included).
- Players placed on a server with an RTT under about 100 ms; regions near players.
- A crashed match server loses one match, never more; the fleet scales with peak concurrent players.

## 4. Step 2: estimates
> **In one line:** bandwidth falls by a factor of 25 through quantising, deltas and interest; the fleet is sized by matches, not requests.
>
> **Picture:** the referee's budget sheet.

```java
public class GameEstimates {                                                    // sizing a 100-player match server: every input is an assumption written here
    public static void main(String[] a) {
        int players = 100, hz = 30, full = 40, quant = 14; double changing = 0.35; int aoi = 24, header = 28 + 12;   // bytes: full entity state, quantised state; IPv4+UDP 28 + our header 12
        System.out.println("-- one match: 100 players, server tick 30 Hz, an entity is 40 bytes raw (id, 3 floats position, 3 velocity, yaw, pitch, flags) or 14 bytes quantised --");
        double rawPer = (double) players * full * hz, raw = rawPer * players;
        System.out.printf("everything to everyone: %,.0f B/s per client (%,.0f kbit/s), %,.1f MB/s out of the server%n", rawPer, rawPer * 8 / 1000, raw / 1e6);
        double q = (double) players * quant * hz;
        System.out.printf("quantised: %,.0f B/s per client%n", q);
        double d = players * changing * quant * hz;
        System.out.printf("quantised + only the %.0f%% of entities that changed: %,.0f B/s per client%n", changing * 100, d);
        double i = aoi * changing * quant * hz + header * hz;
        System.out.printf("+ only the %d entities near the player, + %d bytes of headers a packet: %,.0f B/s per client (%,.0f kbit/s), %,.2f MB/s out of the server%n", aoi, header, i, i * 8 / 1000, i * players / 1e6);
        System.out.println("-- a region: 400,000 players online at peak, matches of 100, 3 matches per 8-core server (one core each, plus headroom) --");
        int online = 400_000; double matches = online / 100.0, servers = Math.ceil(matches / 3);
        System.out.printf("%,.0f matches, %,.0f servers; egress %,.1f Gbit/s for the region%n", matches, servers, i * online * 8 / 1e9);
        System.out.println("-- the time budget of one tick at 30 Hz --");
        double tick = 1000.0 / hz; double sim = 9, net = 3, slack = tick - sim - net;
        System.out.printf("%.1f ms per tick: simulation %.0f ms, packing and sending %.0f ms, %.1f ms of slack (%.0f%%) for spikes%n", tick, sim, net, slack, 100 * slack / tick);
        System.out.println("-- what a player feels: 40 ms one way to the server, 100 ms interpolation delay for other players --");
        int ow = 40, interp = 100;
        System.out.printf("own movement with prediction: 0 ms; without: %d ms round trip + up to %.0f ms waiting for a tick%n", 2 * ow, tick);
        System.out.printf("other players are shown %d ms in the past (%d ms of travel + %d ms of buffer); a shot arrives %d ms after it is fired, so the server rewinds %d ms (the round trip + the buffer)%n", ow + interp, ow, interp, ow, 2 * ow + interp);
    }
}
```

Real output (JDK 21):

```text
-- one match: 100 players, server tick 30 Hz, an entity is 40 bytes raw (id, 3 floats position, 3 velocity, yaw, pitch, flags) or 14 bytes quantised --
everything to everyone: 120,000 B/s per client (960 kbit/s), 12.0 MB/s out of the server
quantised: 42,000 B/s per client
quantised + only the 35% of entities that changed: 14,700 B/s per client
+ only the 24 entities near the player, + 40 bytes of headers a packet: 4,728 B/s per client (38 kbit/s), 0.47 MB/s out of the server
-- a region: 400,000 players online at peak, matches of 100, 3 matches per 8-core server (one core each, plus headroom) --
4,000 matches, 1,334 servers; egress 15.1 Gbit/s for the region
-- the time budget of one tick at 30 Hz --
33.3 ms per tick: simulation 9 ms, packing and sending 3 ms, 21.3 ms of slack (64%) for spikes
-- what a player feels: 40 ms one way to the server, 100 ms interpolation delay for other players --
own movement with prediction: 0 ms; without: 80 ms round trip + up to 33 ms waiting for a tick
other players are shown 140 ms in the past (40 ms of travel + 100 ms of buffer); a shot arrives 40 ms after it is fired, so the server rewinds 180 ms (the round trip + the buffer)
```

What the numbers say:
- **Raw state to everyone is a megabit per client:** 100 players × 40 bytes × 30 Hz = 120,000 B/s; the server would send 12.0 MB/s for one match.
- **Quantising** (the id in 2 bytes, position in 3 × 16 bits, velocity in 3 × 8 bits, yaw, pitch and flags in a byte each: 14 bytes) cuts it to 42,000 B/s; **sending only the 35% that changed** to 14,700 B/s; **only the 24 nearby players**, with 40 bytes of headers a packet, to 4,728 B/s, 38 kbit/s. Each step is a factor; together they are 25 times less.
- **The fleet:** 400,000 players at peak are 4,000 matches; at an assumed 3 matches per 8-core server, 1,334 servers, sending 15.1 Gbit/s.
- **The tick budget:** at 30 Hz, 33.3 ms; with an assumed 9 ms of simulation and 3 ms of sending, 64% is slack for fights and garbage collection.
- **Delay:** with prediction the player's own moves are instant; other players are shown 140 ms in the past (40 ms of travel and 100 ms of buffer), and a shot, arriving 40 ms after it was fired, is checked 180 ms back: the round trip plus the buffer.

## 5. Step 3: the API (the protocol)
> **In one line:** inputs up, snapshots down, over UDP, each numbered and acknowledged.
>
> **Picture:** the player's shouted commands and the referee's scoreboard.

- **Control plane (HTTPS):** `POST /matches` (matchmaking asks the fleet for a server: returns `{address, port, matchId, joinToken}`), `GET /matches/{id}`, `POST /matches/{id}/result` (the server reports at the end).
- **Game protocol (UDP, own reliability layer):**
  - `connect {joinToken}` → `welcome {playerId, tickRate, serverTick}`.
  - Client → server, every client frame or tick: `input {seq, tick, buttons, aimYaw, aimPitch, lastSnapshotAck}`. Each packet repeats the last few inputs, so one lost packet loses nothing.
  - Server → client, every tick: `snapshot {tick, baseTick, lastInputSeq, entities: delta from baseTick}`. `baseTick` is a snapshot the client acknowledged; `lastInputSeq` tells the client which of its inputs are included.
  - Reliable messages (chat, a kill, the end of the match) ride in the same packets, resent until acknowledged.
- **Why UDP:** a lost TCP segment holds back everything behind it until it is resent (head-of-line blocking), and an old position is worthless once a newer one exists. UDP lets the game drop stale data and resend only what must arrive. QUIC or WebRTC data channels give the same choice in a browser, as I know them.

## 6. Step 4: the data model
> **In one line:** the match lives in the server's memory; only results and player state outside a match go to databases.
>
> **Picture:** the referee's notebook against the league's records.

- **In memory, per match:** entities (`id, position, velocity, yaw, pitch, health, flags`), a ring buffer of the last second of world states (for lag compensation and for deltas against acknowledged snapshots), each client's input queue and acknowledged snapshot.
- **Fleet store (a small key-value store):** `server -> {region, address, capacity, matches, lastHeartbeat}`, `match -> server`.
- **Durable (a database):** profiles, inventories, match results, ranks; written at the end of a match, never per tick.
- **Replays (object storage):** the inputs and snapshots of a match, if kept, written as one file afterwards.

## 7. Step 5: the high-level design
> **In one line:** matchmaking asks a fleet manager for a server; players talk straight to it over UDP; results go back at the end.
>
> **Picture:** the league office, the referee, and the pitch.

```text
 players ──HTTPS──> lobby / matchmaking (Day 46) ──> fleet manager ──> picks a server in the region
    │                                                     │  (heartbeats, capacity, autoscaling)
    │  UDP: inputs up, snapshots down                     ▼
    └──────────────────────────────────────────> match server process (one per match, one core)
                                                     │ fixed tick: read inputs → simulate → check collisions,
                                                     │ hits (with rewind) → build per-client deltas → send
                                                     ▼ at the end
                                    results queue ──> stats, ranks, inventories (databases)
```

- **One process per match, pinned to a core:** a crash or a slow tick affects one match; a server machine runs several.
- **Fleet manager:** keeps a buffer of warm, empty servers per region so a match starts in seconds; scales machines with concurrent players (Agones on Kubernetes or Amazon GameLift do this, as I know them).
- **Relays or DDoS protection** in front of match servers hide their addresses; a match server's address is otherwise a target.
- **The tick loop:** gather the inputs that have arrived, run one fixed step, record the state in the history ring, then build and send each client's snapshot.

## 8. Deep dive: client-side prediction and reconciliation
> **In one line:** apply your own input now, and when the server's answer arrives, take its state and replay the inputs it hasn't seen yet.
>
> **Picture:** writing down your moves on a scratch pad while the referee's decision is in the post; when it arrives, copy the referee's position and redo the moves since.

`Netcode` part A moves a player along a line: each tick an input of −1, 0 or +1, with a one-way latency of 3 ticks. The server applies an input when it arrives and, with probability 1% a tick, pushes the player by 3 units (an explosion the client couldn't know about). Each snapshot carries the position and the last input included.

```text
```text
-- A. prediction: one-way latency 3 ticks, the server pushes the player with probability 1% a tick --
  no prediction                      own input shows after 6 ticks (a full round trip), corrections 0
  predict, snap to server            own input shows after 0 ticks, corrections 4,026 (total distance 5,508)
  predict + replay unacked inputs    own input shows after 0 ticks, corrections 84 (total distance 252)
  (the server pushed the player 84 times in 6,000 ticks)
-- B. interpolation: snapshots every 50 ms, 40 ms one way, frames every 16 ms over 2 minutes --
  jitter 0-0 ms, loss 0%:
    delay   0 ms: interpolated   0.0% of frames (mean error 0.00), extrapolated 100.0% (mean error 0.66)
    delay  50 ms: interpolated 100.0% of frames (mean error 0.14), extrapolated   0.0% (mean error 0.00)
    delay 100 ms: interpolated 100.0% of frames (mean error 0.14), extrapolated   0.0% (mean error 0.00)
    delay 150 ms: interpolated 100.0% of frames (mean error 0.14), extrapolated   0.0% (mean error 0.00)
  jitter 0-30 ms, loss 0%:
    delay   0 ms: interpolated   0.0% of frames (mean error 0.00), extrapolated 100.0% (mean error 1.26)
    delay  50 ms: interpolated  69.7% of frames (mean error 0.15), extrapolated  30.3% (mean error 0.20)
    delay 100 ms: interpolated 100.0% of frames (mean error 0.14), extrapolated   0.0% (mean error 0.00)
    delay 150 ms: interpolated 100.0% of frames (mean error 0.14), extrapolated   0.0% (mean error 0.00)
  jitter 0-60 ms, loss 5%:
    delay   0 ms: interpolated   0.0% of frames (mean error 0.00), extrapolated 100.0% (mean error 2.29)
    delay  50 ms: interpolated  39.1% of frames (mean error 0.17), extrapolated  60.9% (mean error 0.69)
    delay 100 ms: interpolated  95.5% of frames (mean error 0.18), extrapolated   4.5% (mean error 0.54)
    delay 150 ms: interpolated  99.6% of frames (mean error 0.18), extrapolated   0.4% (mean error 0.58)
  jitter 0-60 ms, loss 20%:
    delay   0 ms: interpolated   0.0% of frames (mean error 0.00), extrapolated 100.0% (mean error 3.16)
    delay  50 ms: interpolated  32.8% of frames (mean error 0.22), extrapolated  67.2% (mean error 1.32)
    delay 100 ms: interpolated  85.4% of frames (mean error 0.29), extrapolated  14.6% (mean error 1.17)
    delay 150 ms: interpolated  97.3% of frames (mean error 0.34), extrapolated   2.7% (mean error 1.23)
-- C. lag compensation, 100 ms interpolation delay, a shot every 97 ms for 10 minutes --
  target strafes at 0.05 units/ms (50 units/s), hitbox radius 1.5 units, cover is x > 45; the shooter aims exactly at what it sees
    one way  10 ms: no rewind hits   6.5%; rewind hits 100.0% (latency known),  63.9% (latency off by up to 50 ms); 2.23% of rewind hits land on a target already behind cover
    one way  40 ms: no rewind hits   6.3%; rewind hits 100.0% (latency known),  63.8% (latency off by up to 50 ms); 3.05% of rewind hits land on a target already behind cover
    one way  80 ms: no rewind hits   5.6%; rewind hits 100.0% (latency known),  62.5% (latency off by up to 50 ms); 3.87% of rewind hits land on a target already behind cover
    one way 150 ms: no rewind hits   5.1%; rewind hits 100.0% (latency known),  63.3% (latency off by up to 50 ms); 5.35% of rewind hits land on a target already behind cover
```
```

- **No prediction:** every input shows after 6 ticks, a full round trip. At 60 ticks a second that is 100 ms of input lag on every key press, which players notice at once.
- **Predict, then snap to each snapshot:** the input shows at once, but each snapshot is 3 ticks old and lacks the 3 inputs still in flight, so the client jumped back 4,026 times in 6,000 ticks, 5,508 units in total. This is the "rubber-banding" of a naive implementation.
- **Predict and replay unacknowledged inputs:** start from the server's state and re-apply every input after the snapshot's `lastInputSeq`. The client was corrected only 84 times, once for each of the 84 pushes, by 3 units each (252 in total). Corrections now mean "the server knew something you didn't", which is the only case they should.
- **Predict only what the client can know:** movement and its own weapon's animation. The server still decides hits and deaths. In a real game, small corrections are smoothed over a few frames instead of snapped.
- **The simulation must be the same code on both sides** (same fixed step, same physics), or every replay drifts and the client is corrected all the time.

## 9. Deep dive: showing other players (interpolation)
> **In one line:** draw other players a little in the past, between two snapshots you already have, so jitter and loss don't show.
>
> **Picture:** a film shown with a 100 ms delay so that a late frame is always in hand before it is needed.

`Netcode` part B: a remote player moves on a smooth curve; the server sends a snapshot every 50 ms; each takes 40 ms plus random jitter to arrive, and some are lost. The client draws a frame every 16 ms at "now minus 40 ms minus the interpolation delay" on the server's clock. If it has snapshots on both sides of that time, it interpolates; if not, it extrapolates from the newest two. Its output is part B of the block in section 8.

- **With no buffer (delay 0)** every frame is extrapolated: the newest snapshot is always older than the time being drawn. The mean error was 0.66 with a perfect network and 3.16 with jitter and 20% loss.
- **The buffer must cover the snapshot interval plus jitter:** with no jitter, 50 ms (one interval) interpolated 100% of frames; with 0–30 ms jitter, 50 ms managed 69.7% and 100 ms 100%; with 0–60 ms and 5% loss, 39.1% at 50 ms, 95.5% at 100 ms, 99.6% at 150 ms.
- **Loss needs more:** at 20% loss, 100 ms interpolated 85.4% and 150 ms 97.3%; a lost snapshot leaves a 100 ms gap.
- **Interpolated frames are close; extrapolated ones are further off:** with a buffer, interpolated frames were off by 0.14 to 0.34 on average and extrapolated ones by 0.20 to 1.32 (3 to 4 times as far at 5% loss, up to 6 times at 20%). Extrapolation is where players "teleport" when it is corrected.
- **The cost is delay:** others are seen 140 ms in the past at 40 ms one way and a 100 ms buffer. As I know it, Source's default interpolation delay is 100 ms (`cl_interp` 0.1), and many games adapt the buffer to measured jitter.

## 10. Deep dive: lag compensation and its price
> **In one line:** check a shot against where the target was when the shooter saw it; this makes aiming honest and sometimes kills players who have already reached cover.
>
> **Picture:** the referee rewinds the video to the moment the striker kicked.

`Netcode` part C (output in section 8): a target strafes along a line at 50 units a second, turning at random; the shooter sees it 100 ms of interpolation plus one-way latency in the past and aims exactly at what it sees. The server keeps positions at its 30 Hz ticks and interpolates between them when rewinding. A shot every 97 ms for 10 minutes; a hit is within 1.5 units.

- **Without rewinding,** 5.1–6.5% of perfectly aimed shots hit (mostly when the target happened to turn back or stood at a wall): players would have to lead every target by an amount that changes with their ping.
- **Rewinding from the shot's arrival by the round trip plus the interpolation delay** hit 100%: the server reconstructs what the shooter saw, and storing only ticks and interpolating between them was close enough.
- **The latency estimate matters:** off by up to 50 ms, rewinding hit 62.5–63.9%. Real servers know the client's interpolation delay and measure RTT continuously, and some clients send the tick they were showing with each shot, as I know it.
- **The price is paid by the target:** 2.23% of rewound hits at 10 ms one way, rising to 5.35% at 150 ms, landed on a target that, on the server, was already behind cover. The higher the shooter's ping, the further back the server rewinds. Games cap the rewind (as I know it, Source's `sv_maxunlag` defaults to 1 second, and many games use far less) and place players by ping to limit it.
- **It also opens a cheat:** a client that lies about its delay gets a longer rewind; cap it and compare it with the measured RTT.

## 11. Deep dive: keeping the tick inside its budget (timed)
> **In one line:** checking every pair of entities grows as n², and a grid of cells cuts the work by one to two orders of magnitude.
>
> **Picture:** instead of every player asking every other "are we touching?", each looks only at the squares next to theirs.

Each tick the server must find which entities touch (collisions, explosions, who is in whose sight). `TickCost` moves n entities with radius 2 in a 2,000 × 2,000 world, then counts touching pairs both by checking every pair and with a uniform grid of 8-unit cells (each entity checks its own and the 8 neighbouring cells). It asserts that both counts agree, and reports the median of 15 ticks after 10 warm-up ticks.

```java
import java.util.*;

public class TickCost {                                                         // timed: one server tick = move every entity, then find touching pairs
    static float[] x, y, vx, vy; static final float W = 2000, R = 2;            // world 2,000 x 2,000, entity radius 2 (touch if centres are within 4)
    static void move() { for (int i = 0; i < x.length; i++) { x[i] += vx[i]; y[i] += vy[i]; if (x[i] < 0 || x[i] >= W) { vx[i] = -vx[i]; x[i] += 2 * vx[i]; } if (y[i] < 0 || y[i] >= W) { vy[i] = -vy[i]; y[i] += 2 * vy[i]; } } }
    static boolean touch(int i, int j) { float dx = x[i] - x[j], dy = y[i] - y[j]; return dx * dx + dy * dy <= 4 * R * R; }
    static int naive() { int n = x.length, c = 0; for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) if (touch(i, j)) c++; return c; }
    static int[] head, next; static final int CELL = 8, G = (int) (W / CELL);  // cells of 8 units: a touching pair is in the same or a neighbouring cell
    static int grid() {
        int n = x.length; if (head == null) { head = new int[G * G]; next = new int[n]; }
        Arrays.fill(head, -1);
        for (int i = 0; i < n; i++) { int c = cell(x[i]) * G + cell(y[i]); next[i] = head[c]; head[c] = i; }
        int cnt = 0;
        for (int i = 0; i < n; i++) {
            int cx = cell(x[i]), cy = cell(y[i]);
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) {
                int ax = cx + dx, ay = cy + dy; if (ax < 0 || ay < 0 || ax >= G || ay >= G) continue;
                for (int j = head[ax * G + ay]; j != -1; j = next[j]) if (j > i && touch(i, j)) cnt++;   // j > i counts each pair once
            }
        }
        return cnt;
    }
    static int cell(float v) { int c = (int) (v / CELL); return Math.min(G - 1, Math.max(0, c)); }
    static void init(int n, long seed) {
        Random r = new Random(seed); x = new float[n]; y = new float[n]; vx = new float[n]; vy = new float[n]; head = null;
        for (int i = 0; i < n; i++) { x[i] = r.nextFloat() * W; y[i] = r.nextFloat() * W; vx[i] = r.nextFloat() * 2 - 1; vy[i] = r.nextFloat() * 2 - 1; }
    }
    public static void main(String[] a) {
        System.out.println("-- ms per tick (median of 15 ticks after 10 warm-up ticks); the tick budget at 30 Hz is 33.3 ms --");
        double lastNaive = 0; int lastN = 0;
        System.out.println("entities | pairs touching | naive O(n^2) | grid | grid speed-up");
        for (int n : new int[]{1_000, 4_000, 16_000, 64_000}) {
            init(n, 6000 + n); int pairsN = -1, pairsG = -1; double[] tn = new double[15], tg = new double[15]; boolean doNaive = n <= 16_000;
            for (int k = 0; k < 25; k++) {
                move();
                long t0 = System.nanoTime(); int pn = doNaive ? naive() : -1; long t1 = System.nanoTime(); int pg = grid(); long t2 = System.nanoTime();
                if (doNaive && pn != pg) throw new AssertionError("grid " + pg + " != naive " + pn);
                if (k >= 10) { tn[k - 10] = (t1 - t0) / 1e6; tg[k - 10] = (t2 - t1) / 1e6; pairsN = pn; pairsG = pg; }
            }
            Arrays.sort(tn); Arrays.sort(tg);
            if (doNaive) { lastNaive = tn[7]; lastN = n; }
            if (doNaive) System.out.printf("%,8d | %,14d | %9.2f ms | %6.3f ms | %,.0fx%n", n, pairsG, tn[7], tg[7], tn[7] / tg[7]);
            else System.out.printf("%,8d | %,14d | %12s | %6.3f ms | (naive skipped: about %,.0f ms if it grew as n^2)%n", n, pairsG, "-", tg[7], lastNaive * ((double) n / lastN) * ((double) n / lastN));
        }
    }
}
```

Real output (JDK 21):

```text
-- ms per tick (median of 15 ticks after 10 warm-up ticks); the tick budget at 30 Hz is 33.3 ms --
entities | pairs touching | naive O(n^2) | grid | grid speed-up
   1,000 |             10 |      0.32 ms |  0.078 ms | 4x
   4,000 |             90 |      4.69 ms |  0.108 ms | 43x
  16,000 |          1,599 |     73.63 ms |  0.843 ms | 87x
  64,000 |         25,859 |            - |  8.583 ms | (naive skipped: about 1,178 ms if it grew as n^2)
```

What 7 runs showed:
- **Naive checks grow as n²:** 0.30–0.33 ms for 1,000 entities, 4.69–8.04 ms for 4,000, 73.47–82.12 ms for 16,000, more than two 33.3 ms ticks.
- **The grid grows far more slowly:** 0.076–0.091 ms, 0.108–0.163 ms, 0.838–0.962 ms, and 8.464–9.297 ms for 64,000 entities, where naive checks would take about 1,175–1,314 ms. From 16,000 to 64,000 it grew about 10 times, not 4: in a world of fixed size, four times the entities means four times as many neighbours to check in each cell (and 16 times the touching pairs). So the grid's work is roughly n × (1 + the entities in 9 cells), which stays small only while cells stay sparse; my guess is that cache misses on the larger arrays add to it.
- **The pair counts agree on every tick** (the program throws otherwise): 10, 90, 1,599 and 25,859 pairs, close to the n² / 2 × π × 4² / 2,000² that random placement predicts (about 1,600 for 16,000).
- **Interest management uses the same grid:** "which entities are near this player" is a lookup in neighbouring cells, the AOI of section 4.
- **The tick is the hard limit:** a tick that overruns delays every player's next snapshot. Keep allocation out of the loop (garbage-collection pauses), and measure the worst tick, not the average.

## 12. Cheating and trust
> **In one line:** never trust the client with anything it could profit from changing.
>
> **Picture:** the referee doesn't take the players' word for the score.

- **The server validates every input:** speed and acceleration limits, fire rates, line of sight for hits, reasonable view angles.
- **Don't send what the player can't see:** interest management also stops wall hacks from reading positions behind walls (send nothing, not hidden data).
- **Aim bots and macros** look like perfect inputs; they are caught statistically after the match or by client-side anti-cheat, not by the tick loop.
- **Rate-limit and authenticate** connections with the join token; drop packets from addresses not in the match.

## 13. Failures
> **In one line:** a match is cheap to lose and expensive to stall; design for fast detection and a clean end.
>
> **Picture:** what happens when the referee falls ill, a player's video freezes, or the floodlights fail.

| Failure | What happens | Design answer |
|---|---|---|
| Match server crashes | that match ends | one process per match; report the abandoned match; don't penalise the players |
| Tick overruns (a huge fight) | snapshots late, the game stutters | spatial grid, budgets per system, cap entities, profile the worst tick |
| A player's packets are lost for seconds | they freeze, then snap | input redundancy, extrapolate briefly, then show "connection problem"; let them reconnect into the match |
| High-ping player | others die behind cover (section 10) | ping-based placement, rewind cap |
| Region outage | new matches can't start there | matchmaking sends players to the next region, at higher ping |
| DDoS on a server address | the match is unplayable | relays or scrubbing in front of servers, addresses not exposed |
| Fleet manager down | no new matches | running matches carry on; manager replicated; warm buffer of idle servers |

## 14. Java built-ins used today, explained
> **In one line:** every JDK class and method in today's programs.
>
> **Picture:** the labels in the referee's kit bag.

- `Random(seed)`, `nextInt`, `nextDouble`, `nextBoolean`, `nextFloat`: seeded inputs, pushes, jitter, loss and positions.
- `ArrayList`, `Arrays.fill`, `Arrays.sort`: received snapshots, the grid's cell heads, and sorting tick times for the median.
- `Math.sin`, `Math.abs`, `Math.floor`, `Math.ceil`, `Math.min`, `Math.max`: the remote player's path, errors, history lookups and cell clamping.
- `System.nanoTime()`: elapsed time per tick.
- `String.format` style `printf` with `%,d` and `%,.0f`: thousands separators.

## 15. Common mistakes
> **In one line:** the netcode bugs players notice.
>
> **Picture:** the referee's complaints box.

- Trusting the client's position or hit claims.
- Predicting without replaying unacknowledged inputs (constant rubber-banding).
- No interpolation buffer, or one shorter than the snapshot interval plus jitter.
- Running the simulation with a variable time step, so client and server diverge.
- Using TCP for state, so one lost packet stalls everything behind it.
- Sending every entity to every client (bandwidth and wall hacks).
- Checking all pairs each tick.
- Rewinding without a cap.

## 16. Every-corner checklist
> **In one line:** questions to answer before calling the design done.
>
> **Picture:** the inspector's list for the pitch.

- [ ] Who is authoritative for movement, hits and game state?
- [ ] What is the tick rate, and what is the worst-case tick time?
- [ ] What is sent each tick, how is it compressed, and what does a client get?
- [ ] How does the client predict, and how does it reconcile?
- [ ] What is the interpolation delay, and does it adapt to jitter?
- [ ] How are shots checked, with what rewind cap?
- [ ] What happens on loss, reconnect and server crash?
- [ ] How are servers placed, scaled and protected?

## 17. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the referee explaining the rules.

1. **Why an authoritative server?** Clients can't be trusted; the server's simulation is the truth and clients send only inputs.
2. **TCP or UDP?** UDP with your own acknowledgements; stale state should be dropped, not resent, and TCP's in-order delivery blocks behind a lost segment.
3. **Why does a character snap back?** Prediction without reconciliation, or a real misprediction (a push the client couldn't know); replay unacknowledged inputs (4,026 corrections against 84 here).
4. **Why are other players drawn in the past?** To interpolate between received snapshots; a buffer of about two snapshot intervals hides jitter and some loss.
5. **How are hits fair with latency?** Lag compensation: rewind targets to what the shooter saw, capped.
6. **How do you cut bandwidth?** Quantise, delta against acknowledged snapshots, send only nearby entities (25 times less here).
7. **How do you keep a tick on time?** Spatial partitioning, no allocation in the loop, budget each system, measure the worst tick.
8. **How do you scale to 400,000 players?** Match servers as isolated processes in regional fleets with warm spares (1,334 machines under today's assumptions).

## 18. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the referee's office.

- **Players complain they die behind walls.** High-ping shooters get long rewinds; lower the rewind cap, match by ping, check the latency estimate.
- **Characters jitter on mobile networks.** Measure jitter and loss; raise the interpolation delay adaptively; add input redundancy.
- **Big fights make the game stutter.** Profile the worst tick; find the n² system (collision, visibility, AOI); move it onto a grid; cap effects.
- **A cheat shows enemies through walls.** The server is sending positions of hidden players; filter by visibility.
- **A region's servers run out at peak.** Keep a larger warm buffer, scale on concurrent-player forecasts, and send overflow to the next region.

## 19. Practice tasks and quick revision
> **In one line:** the practice set has 3 estimates, 3 design questions with model answers and 6 Java problems on game networking; the revision list is six lines.
>
> **Picture:** a cue card for the interview.

Practice: [day-60-practice-problems.md](day-60-practice-problems.md).

Quick revision:
- Server authoritative, fixed tick, clients send inputs.
- UDP, sequenced inputs with redundancy, delta snapshots against acknowledged ones.
- Predict own movement; reconcile by replaying unacknowledged inputs.
- Interpolate others about two snapshot intervals in the past.
- Lag compensation with a cap; its price is shots behind cover.
- A grid keeps collisions and interest management near linear.
