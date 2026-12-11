# System Design Day 83: A Video Conferencing Service, like Zoom or Google Meet (the system behind "click the link and see everyone live": 26 million people in meetings at once at peak, media servers that forward about 35 Tbit/s without ever decoding a frame, cameras that send three sizes of the same picture so each viewer gets the one their network can carry, a jitter buffer that trades a few tens of milliseconds for smooth speech, and media servers placed near people and chained across regions; in a 6-person gallery, one 720p stream to everyone congested 73.9% of receivers, simulcast 5.6% at more than twice the 180p-only picture quality; an adaptive jitter buffer matched a fixed 60 ms buffer's lateness on good calls 26 ms sooner and concealed 2.17% of packets instead of 3.72% on bad ones; cascading one media server per region cut the worst pair from 280 ms to 150 ms one way)

**Goal:**
- Design a video meeting service: **signalling** (joining, who is in the meeting, rights such as host and mute), **media** (audio and video from every camera to every screen, live), the **media servers** that route it, **network adaptation** (bandwidth, loss, jitter), **placement** across regions, plus recording, chat, screen sharing and large webinars at a sketch level.
- Know the trade-offs: mesh against a forwarding server (SFU) against a mixing server (MCU); one stream against simulcast and layered video; a small jitter buffer against a safe one; one media server per meeting against a cascade; UDP against TCP and TURN relays; server-side features against end-to-end encryption.
- Ready for: "Design Zoom", "Design Google Meet", "Why not peer-to-peer?", "What is an SFU?", "How does it adapt to a bad network?", "Why does audio matter more than video?", "How do you handle a meeting across continents?", "How do you record a meeting?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real meeting service, network or user data was involved: sizes, habits, bitrates, delays and round trips are assumptions fed to arithmetic or to seeded simulations. What I say about real products and standards (Zoom, Google Meet, WebRTC, RTP, Opus, simulcast and SVC, ICE, STUN and TURN, SRTP, SFrame, ITU-T G.114) is as I know it.
- `ConfEstimates` and `ConfSim` print the same output every run: the same md5 on 6 runs (`368c7d2e` and `892a59e2`), and the pasted outputs are a 7th.
- `ConfBench` times three ways of sending one packet to 24 receivers; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulations (`ConfSim`):**
  - **A, topologies:** arithmetic per meeting size, everyone's camera on: mesh (every camera sends to every other person), SFU (each camera sends simulcast 0.15 + 0.5 + 1.5 Mbit/s once; the server forwards one layer to each viewer: 720p if one other tile, 360p for 2–4, 180p beyond; at most 25 tiles), MCU (the server decodes everyone and encodes one 1.5 Mbit/s mix per person).
  - **B, simulcast:** 20,000 receivers in 6-person galleries (5 tiles), with a true downlink drawn lognormal (median 4 Mbit/s, σ 1.0) and a server-side estimate of it that is off by a lognormal factor (σ 0.2). A receiver is congested when what it is sent exceeds its true downlink. Three policies: one 720p stream to everyone, one 180p stream to everyone, simulcast with the highest layer whose 5 tiles fit in 80% of the estimate.
  - **C, jitter buffer:** 400 one-minute audio streams, a packet every 20 ms. One-way delay = a per-call base of 30–70 ms + lognormal jitter (median 2–20 ms depending on the call, σ 0.8) + a 0.5 s burst of extra queueing (up to 80 ms) with probability 0.2% per packet; 1% lost. A packet arriving after its playout time is late and concealed. Fixed buffers of 10–160 ms against an adaptive one that once a second sets its target to the 97th (or 99.5th) percentile of the last 5 s above the minimum, and grows at once after a late packet. Mouth-to-ear adds 40 ms for capture, encoding, decoding and playing.
  - **D, placement:** 20,000 meetings of 2–12 people; each person is from the meeting's home region with probability 0.85, otherwise from a region drawn by weight (us-east 30%, europe 25%, us-west 15%, india 15%, singapore 10%, sydney 5%); assumed round trips between regions; 10 ms from a person to their nearest region. Three choices: one SFU in the first joiner's region, one SFU in the region with the lowest mean delay over all pairs, or one SFU per region chained together.
- **What I changed after a run:** the first adaptive jitter buffer looked no better than a fixed one, because every call had the same jitter, so one fixed size was right for all of them; real calls differ (wired against bad Wi-Fi), so C now draws the jitter per call and reports good and bad calls apart, and the adaptive buffer now grows at once after a late packet, as real ones do. The first "best single region" minimised the worst pair, which made the mean worse than the first joiner's region; it now minimises the mean. I also raised the home-region share from 70% to 85%, because with 70% four meetings in five spanned regions, which is more than I think is realistic. The first timed version copied but didn't encrypt, which hid the real per-receiver cost; encryption is now timed too.
- **What the runs showed:**
  - **Sizing:** 300 million daily participants at 50 minutes each are 26.0 million people in meetings at peak in 4.3 million meetings; the SFUs receive 34.4 Tbit/s and send 35.5 Tbit/s, about 7,100 media servers at 5 Gbit/s of egress each. Pausing simulcast layers nobody watches cuts ingress by 79%.
  - **Topologies:** a mesh asks each camera to upload 10.5 Mbit/s in an 8-person meeting and 46.5 in a 32-person one; an SFU keeps every upload at 2.15 Mbit/s and every download under 4 Mbit/s; an MCU sends 1.5 Mbit/s each way but must decode and encode every stream.
  - **Simulcast:** one 720p stream to all congested 73.9% of receivers; one 180p stream 4.8% at the lowest quality (0.95); simulcast 5.6% at mean quality 1.72.
  - **Jitter buffer:** a fixed 10 ms buffer concealed 18.66% of packets, 80 ms 0.72%; the adaptive p97 buffer concealed 1.69% at 151.4 ms mouth-to-ear on average, and on good calls matched a fixed 60 ms buffer's 1.28% late at 125.6 ms instead of 151.9 ms.
  - **Placement:** a cascade of one SFU per region gave the lowest mean (35.7 ms one way) and cut the worst pair from 280 ms to 150 ms; the first joiner's region was worst on average (47.8 ms).
  - **Timed:** sending one 1,200-byte packet to a receiver took 163.8–180.2 ns to allocate and copy, 4.2–4.4 ns to rewrite only the header, and 476.4–491.3 ns to encrypt it again with AES-128-GCM; at peak that is about 1,762–1,817 cores of encryption across 7,100 servers, so the per-packet cost of the kernel and the network card, not the forwarding logic, is what sizes a media server.
- It builds on Day 12 (chat: the same kind of WebSocket signalling), Day 20 (video streaming: the opposite trade of latency against buffering), Day 21 (collaborative editing: the other live-together system), Day 33 (CDN), Day 38 (leases for owning a meeting), Day 39 (live comments: fan-out to big audiences), Day 63 (health checks for media servers), Day 78 (keys) and Day 82 (music streaming: buffering as the start-time trade).

---

## 1. The problem
> **In one line:** let a few people (or a few thousand) talk and see each other live, with speech under about 150 ms from mouth to ear, on any network, from any continent.
>
> **Picture:** a round table where every guest has a microphone and a camera, a switchboard operator who passes every voice and face to every other guest without stopping to look at them, and couriers who run the switchboard's copies between cities.

- **What users do:** click a link or a calendar invite; wait in a lobby; turn camera and microphone on and off; talk; share a screen; chat; raise hands; switch between gallery and speaker view; record; join from a phone on a train or a meeting room with ten people.
- **What the system stores:** almost nothing of the media unless recording: meeting definitions, who may join, who is in it now, chat messages, recordings and transcripts. The media itself is live and thrown away after forwarding.
- **What makes it hard:** latency (you cannot buffer seconds like video streaming), every-to-every traffic that grows with the square of the meeting size, networks that drop, delay and reorder packets differently for every person, firewalls that block UDP, and very large spikes on the hour when meetings start.
- **How it differs from video streaming (Day 20):** streaming buffers 10–30 s and can retry with TCP; a meeting has about 150 ms in total for capture, network, buffering and playback, so it uses UDP, accepts loss and conceals it, and adapts every second. And every viewer is also a sender.
- **Out of scope today:** the codecs themselves, noise suppression and virtual backgrounds (on the device), the calendar, phone dial-in gateways in detail.

## 2. Key definitions
> **In one line:** signalling and media, RTP, SFU and MCU, simulcast and SVC, jitter and the jitter buffer, packet loss concealment, ICE, STUN and TURN, bandwidth estimation, active speaker, cascading.
>
> **Picture:** the labels on the switchboard.

- **Signalling:** the control messages (join, leave, mute, who is speaking, which streams to send) over a persistent connection such as a WebSocket. **Media:** the audio and video packets themselves, over UDP when possible.
- **RTP, RTCP:** the Real-time Transport Protocol carries media in packets with a sequence number, a timestamp and a stream id (SSRC); RTCP carries receiver reports (loss, jitter) and feedback such as "resend this" (NACK) and "send a key frame" (PLI).
- **SRTP, DTLS-SRTP:** RTP encrypted with keys agreed per connection; in an SFU the encryption is hop by hop, so the server can read headers (and, without extra end-to-end encryption, the media).
- **Mesh:** every participant sends its streams directly to every other participant.
- **SFU (selective forwarding unit):** a server that receives each stream once and forwards copies to each receiver, choosing which streams and which layer each one gets, without decoding. **MCU (multipoint control unit):** a server that decodes everyone, mixes one picture and one sound per receiver and encodes it again.
- **Simulcast:** the camera encodes the same video at several sizes (here 180p, 360p, 720p) and sends all of them; the SFU forwards one to each viewer. **SVC (scalable video coding):** one stream in layers, where higher layers add detail on top of lower ones; the SFU drops layers instead of switching streams.
- **Jitter:** variation in packet delay. **Jitter buffer:** the receiver holds packets for a short time so it can play them at an even pace; packets later than their playout time are discarded.
- **Packet loss concealment (PLC):** the decoder fills a missing 20 ms of audio with a plausible guess; **FEC (forward error correction)** sends extra data so a lost packet can be rebuilt; **NACK** asks for a resend when there is time.
- **ICE, STUN, TURN:** how two endpoints find a working path through NAT and firewalls: STUN tells a device its public address, TURN relays media through a server when nothing else works, and ICE tries the candidates in order.
- **Bandwidth estimation:** the sender and the SFU estimate the available bitrate from delay growth and loss (as I know it, Google's congestion control in WebRTC does this from delay gradients) and adjust what is sent.
- **Active speaker:** the participant with the loudest recent audio, from audio level fields in packet headers; it decides the big tile and which audio streams to forward.
- **Cascading:** SFUs in different regions forward streams to each other, so each person connects to a nearby server.

## 3. Step 1: requirements
> **In one line:** join in seconds, talk with low delay, survive bad networks, scale from 2 to thousands, keep meetings private.
>
> **Picture:** the operator's promise card.

- **Functional:**
  - Create and schedule meetings; join by link or id with a passcode, lobby and host controls (admit, mute, remove, lock).
  - Audio, video and screen sharing to everyone; gallery and speaker views; chat, reactions, raised hands.
  - Recording to the cloud, with transcripts; live captions.
  - Large meetings (hundreds) and webinars (a few panellists, thousands watching).
  - Join from browsers, apps, meeting room systems and phones (dial-in).
- **Non-functional:**
  - **Latency:** mouth-to-ear under about 150 ms one way (ITU-T G.114's guideline, as I know it); up to 300 ms is usable, beyond that people talk over each other.
  - **Join time:** a few seconds from click to seeing people.
  - **Adaptation:** keep audio going at almost any cost; drop video quality, then video, before audio.
  - **Scale:** tens of millions at once, with peaks on the hour and half-hour.
  - **Availability:** a media server failure moves its meetings to another server within seconds; signalling and media fail separately.
  - **Privacy:** encrypted in transit always; end-to-end encryption as an option, at the cost of server-side features.

## 4. Step 2: estimates
> **In one line:** participant-minutes give people at once; meeting sizes give streams; the egress of the media servers is the cost.
>
> **Picture:** the operator's notebook.

```java
public class ConfEstimates {                                                    // back-of-envelope sizing for a video meeting service; every input is an assumption
    public static void main(String[] a) {
        double dailyParticipants = 300e6, minutesEach = 50, peak = 2.5;
        double partMin = dailyParticipants * minutesEach, avgConc = partMin / 1440, peakConc = avgConc * peak;
        System.out.printf("participants: %.0f million a day x %.0f min = %.1f billion participant-minutes; %.1f million in meetings at once on average, %.1f million at peak (x%.1f)%n",
            dailyParticipants / 1e6, minutesEach, partMin / 1e9, avgConc / 1e6, peakConc / 1e6, peak);
        int[] lo = { 2, 3, 6, 11, 26 }, hi = { 2, 5, 10, 25, 100 }; double[] share = { 0.40, 0.35, 0.15, 0.08, 0.02 };   // share of meetings by size band
        double camOn = 0.6, audio = 0.032, l180 = 0.15, l360 = 0.5, l720 = 1.5, simul = l180 + l360 + l720;
        double meetings = 0, people = 0, up = 0, upPaused = 0, down = 0;
        System.out.println("per meeting size (camera on for 60%; each camera sends simulcast 0.15 + 0.5 + 1.5 Mbit/s; up to 25 tiles: 1 other at 720p, 2-4 at 360p, more at 180p):");
        for (int b = 0; b < lo.length; b++) {
            double n = (lo[b] + hi[b]) / 2.0, vis = Math.min(25, n - 1), layer = vis <= 1 ? l720 : vis <= 4 ? l360 : l180;
            double perUp = camOn * simul + audio, perDown = vis * camOn * layer + Math.min(3, n - 1) * audio;   // the SFU forwards at most 3 loudest audio streams
            double mesh = (n - 1) * (camOn > 0 ? l720 : 0) + (n - 1) * audio;
            meetings += share[b]; people += share[b] * n; up += share[b] * n * perUp; upPaused += share[b] * n * (camOn * layer + audio); down += share[b] * n * perDown;
            System.out.printf("  %3d-%-3d people (%2.0f%% of meetings): up %.2f Mbit/s, down %.2f Mbit/s per person; a mesh would need %.1f Mbit/s up from each camera%n", lo[b], hi[b], share[b] * 100, perUp, perDown, mesh);
        }
        double avgSize = people / meetings, upPer = up / people, downPer = down / people;
        double ingress = peakConc * upPer / 1e6, egress = peakConc * downPer / 1e6;      // Tbit/s
        System.out.printf("average meeting %.2f people; per participant on average up %.2f Mbit/s, down %.2f Mbit/s%n", avgSize, upPer, downPer);
        System.out.printf("at peak: %.1f million meetings at once; SFU ingress %.1f Tbit/s, egress %.1f Tbit/s%n", peakConc / avgSize / 1e6, ingress, egress);
        double perServer = 10 * 0.5;                                              // a 10 Gbit/s NIC at 50% (headroom for spikes and failover)
        System.out.printf("media servers at %.0f Gbit/s of egress each: %,.0f; ingress on the same NICs is another %.0f%% of egress%n", perServer, egress * 1000 / perServer, 100 * ingress / egress);
        System.out.printf("if senders pause the layers nobody watches: up %.2f Mbit/s per participant, ingress %.1f Tbit/s (%.0f%% less)%n", upPaused / people, peakConc * upPaused / people / 1e6, 100 * (1 - upPaused / up));
        double recShare = 0.10, recRate = 1.0;                                    // 10% of meeting-minutes recorded as one 1 Mbit/s composite
        double recBytes = partMin / avgSize * recShare * 60 * recRate * 1e6 / 8;
        System.out.printf("recordings: %.0f%% of meeting-minutes at %.1f Mbit/s = %.2f PB a day, %.0f PB a year%n", recShare * 100, recRate, recBytes / 1e15, recBytes * 365 / 1e15);
        double joinsPerSec = dailyParticipants * 2.0 / 86400 * peak;              // 2 meetings a day each
        System.out.printf("signalling: %.0f joins a second at peak (2 meetings a participant a day); each join is a few HTTPS and WebSocket messages, tiny next to media%n", joinsPerSec);
        System.out.printf("mesh for a 10-person meeting: each camera uploads 9 x 1.5 = %.1f Mbit/s, and each phone decodes 9 streams; an SFU needs %.2f Mbit/s up%n", 9 * l720, camOn * simul + audio);
        System.out.printf("one 720p stream for a 6-person gallery: 5 x 1.5 = %.1f Mbit/s down; 5 tiles at 180p: %.2f Mbit/s%n", 5 * l720, 5 * l180);
    }
}
```

Real output (JDK 21):

```text
participants: 300 million a day x 50 min = 15.0 billion participant-minutes; 10.4 million in meetings at once on average, 26.0 million at peak (x2.5)
per meeting size (camera on for 60%; each camera sends simulcast 0.15 + 0.5 + 1.5 Mbit/s; up to 25 tiles: 1 other at 720p, 2-4 at 360p, more at 180p):
    2-2   people (40% of meetings): up 1.32 Mbit/s, down 0.93 Mbit/s per person; a mesh would need 1.5 Mbit/s up from each camera
    3-5   people (35% of meetings): up 1.32 Mbit/s, down 1.00 Mbit/s per person; a mesh would need 4.6 Mbit/s up from each camera
    6-10  people (15% of meetings): up 1.32 Mbit/s, down 0.73 Mbit/s per person; a mesh would need 10.7 Mbit/s up from each camera
   11-25  people ( 8% of meetings): up 1.32 Mbit/s, down 1.63 Mbit/s per person; a mesh would need 26.0 Mbit/s up from each camera
   26-100 people ( 2% of meetings): up 1.32 Mbit/s, down 2.35 Mbit/s per person; a mesh would need 95.0 Mbit/s up from each camera
average meeting 6.10 people; per participant on average up 1.32 Mbit/s, down 1.36 Mbit/s
at peak: 4.3 million meetings at once; SFU ingress 34.4 Tbit/s, egress 35.5 Tbit/s
media servers at 5 Gbit/s of egress each: 7,094; ingress on the same NICs is another 97% of egress
if senders pause the layers nobody watches: up 0.28 Mbit/s per participant, ingress 7.2 Tbit/s (79% less)
recordings: 10% of meeting-minutes at 1.0 Mbit/s = 1.84 PB a day, 673 PB a year
signalling: 17361 joins a second at peak (2 meetings a participant a day); each join is a few HTTPS and WebSocket messages, tiny next to media
mesh for a 10-person meeting: each camera uploads 9 x 1.5 = 13.5 Mbit/s, and each phone decodes 9 streams; an SFU needs 1.32 Mbit/s up
one 720p stream for a 6-person gallery: 5 x 1.5 = 7.5 Mbit/s down; 5 tiles at 180p: 0.75 Mbit/s
```

- **Media dominates:** 35.5 Tbit/s out of the SFUs at peak, about 7,100 servers at 5 Gbit/s each, plus headroom per region. Signalling is 17,361 joins a second at peak, a few messages each: small.
- **Simulcast doubles ingress unless layers are paused:** cameras send all three layers (2.15 Mbit/s with the camera on), so ingress equals egress; telling senders to stop the layers nobody watches (in a 2-person call nobody needs 180p) cuts ingress by 79%. Real clients and SFUs do this, as I know it.
- **Mesh dies at about 4–5 people:** each camera would upload 4.6 Mbit/s in a 4-person call and 10.7 in a 6–10-person one, more than many home and mobile uplinks; phones would also decode every stream.
- **The gallery decides the download:** 5 tiles at 720p are 7.5 Mbit/s, at 180p 0.75; tiles are small, so small layers look fine.
- **Recordings are the storage:** 10% of meeting-minutes at 1 Mbit/s are 1.84 PB a day; retention policies and expiry matter more than the media servers' disks, which hold nothing.

## 5. Step 3: the API
> **In one line:** REST for meetings and recordings; a WebSocket for signalling; RTP over UDP for media.
>
> **Picture:** the operator's three telephones: booking, the table plan, and the voices.

- **Meetings (REST):**
  - `POST /meetings {topic, start, settings}` returns `{meetingId, joinUrl, passcode}`.
  - `GET /meetings/{id}`, `PATCH /meetings/{id}`, `DELETE /meetings/{id}`.
  - `POST /meetings/{id}/join {passcode, displayName}` returns `{joinToken, signallingUrl}`: a short-lived signed token naming the user, the meeting and their role, plus the address of the signalling server for this meeting.
- **Signalling (WebSocket, JSON messages):**
  - Client to server: `join {joinToken, capabilities}`, `offer/answer` (or the platform's own session description), `subscribe {streams, maxLayer}`, `mute {kind}`, `raiseHand`, `chat {text, clientMsgId}`, `leave`.
  - Server to client: `joined {participants, mediaServer, iceServers}`, `participantJoined/Left`, `trackPublished/Unpublished`, `activeSpeaker {id}`, `layerChanged`, `muteRequest`, `chat`, `recordingStarted`, `moveToServer {mediaServer}` (failover).
- **Media:** RTP/RTCP over UDP (DTLS-SRTP encrypted) to the assigned SFU, falling back to TCP or TLS on port 443 through a TURN relay when UDP is blocked.
- **Recordings:** `GET /meetings/{id}/recordings` returns signed URLs to files on object storage and their transcripts.
- **Rate and abuse:** joins are rate-limited per meeting id (stops id guessing); passcodes and waiting rooms by default.

## 6. Step 4: the data model
> **In one line:** durable meeting records; live state in memory on the servers that own each meeting; recordings on object storage.
>
> **Picture:** the booking ledger, the table plan on the operator's desk, and the tape archive.

- **meetings** (durable, sharded by meeting id): `meeting_id, host_id, topic, start, recurrence, passcode_hash, settings (waiting room, e2ee, recording), created_at`.
- **meeting_instances** (durable): `instance_id, meeting_id, started_at, ended_at, region, peak_participants`: one per time the meeting actually ran.
- **live session state** (in memory on the meeting's signalling server, replicated to a standby): participants (`participant_id, user_id, role, muted, hand_raised, joined_at, media_server, published tracks`), active speaker, recording state. It is lost-and-rebuilt state: clients rejoin with their tokens if it is lost.
- **media server state** (in memory, per SFU): for each stream, its SSRCs and layers; for each receiver, its subscriptions, chosen layers, bandwidth estimate, sequence number rewriting and retransmission buffer (the last second or so of packets).
- **meeting directory** (a small replicated store with leases, Day 38 style): `instance_id → signalling server, media servers by region`; a join looks up or creates the entry.
- **chat** (durable, Day 12's model): `instance_id, seq, sender, text, client_msg_id`.
- **recordings** (object storage plus metadata): `recording_id, instance_id, kind (composite, audio, per-speaker), url, duration, size, expires_at`, and transcripts.
- **usage events** (a log): joins, leaves, minutes, quality reports for billing, support and capacity planning.

## 7. Step 5: the high-level design
> **In one line:** a global front door assigns each meeting a signalling server and nearby media servers; clients send media to their SFU over UDP; SFUs forward, adapt and cascade; recorders are just another subscriber.
>
> **Picture:** the booking office, the table-plan desk, switchboards in every city, and a stenographer who listens on one extra line.

- **Join path:**
  1. The client calls the meetings API (any region) with the link; it checks the passcode and role and returns a join token.
  2. The meeting directory says which signalling server owns this meeting instance; if none, the region of the first joiner picks one (with leases, so two regions don't both start it).
  3. The client opens a WebSocket to it; the signalling server assigns a media server: one in the meeting's region, or, for a meeting spread over regions, one near this client that cascades to the others.
  4. ICE finds a path to the media server (directly over UDP, or through TURN on 443); DTLS agrees keys; media flows.
- **Media path:** each camera sends simulcast (or SVC) and audio to its SFU; the SFU forwards to each receiver the streams it subscribed to, at the layer its bandwidth estimate allows; audio of the loudest few speakers only; RTCP feedback goes both ways.
- **Adaptation:** receivers report loss and delay; the SFU estimates each receiver's bandwidth, switches layers at key frames, and tells senders which layers are wanted, so unwatched layers are paused.
- **Cascading:** when people are in several regions, each region's SFU receives its local streams and forwards one copy of each to the other regions' SFUs over a private backbone.
- **Recording and captions:** a recorder joins as a hidden participant, subscribes to everything, mixes and encodes, and writes to object storage; speech-to-text subscribes to the audio.
- **Webinars:** panellists are on SFUs; viewers beyond a few hundred watch a mixed stream over low-latency HLS or a tree of SFUs; questions go through signalling.
- **Capacity:** media servers are bare metal or large VMs with fast NICs in many regions, placed close to users; the directory spreads new meetings by load.

## 8. Deep dive: mesh, SFU or MCU, and simulcast
> **In one line:** forward, don't mix, and let each viewer get the size of picture its network can carry.
>
> **Picture:** an operator who hands every guest the version of each face that fits their table: big for a guest with room, a thumbnail for a crowded one.

```java
import java.util.*;

public class ConfSim {                                                          // seeded simulations; every number in them is an assumption, not a measurement
    static double lognormal(SplittableRandom r, double median, double sigma) { return median * Math.exp(sigma * gauss(r)); }
    static double gauss(SplittableRandom r) {                                    // Box-Muller from two uniforms, so the stream is the same on every JDK
        double u = 1 - r.nextDouble(), v = r.nextDouble();
        return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * v);
    }

    // A. who sends and receives what, per meeting size, for mesh, SFU and MCU
    static void topologies() {
        System.out.println("A. per person, camera on for everyone, 720p = 1.5 Mbit/s, simulcast 0.15/0.5/1.5, MCU composite 1.5 Mbit/s:");
        System.out.println("   size | mesh up  down  decodes | SFU up  down  decodes | MCU up  down  decodes | server work");
        for (int n : new int[] { 2, 4, 8, 16, 32 }) {
            int others = n - 1, vis = Math.min(25, others);
            double layer = vis <= 1 ? 1.5 : vis <= 4 ? 0.5 : 0.15;
            double meshUp = others * 1.5, meshDown = others * 1.5;
            double sfuUp = 2.15, sfuDown = vis * layer;
            System.out.printf("   %4d | %6.1f %5.1f %5d   | %6.2f %5.2f %5d   | %6.1f %5.1f %5d   | SFU forwards %d streams; MCU decodes %d and encodes %d%n",
                n, meshUp, meshDown, others, sfuUp, sfuDown, vis, 1.5, 1.5, 1, n * vis, n, n);
        }
    }

    // B. what each receiver gets in a 6-person gallery (5 tiles), by its downlink
    static void simulcast() {
        SplittableRandom r = new SplittableRandom(83);
        int N = 20000, tiles = 5; double[] layers = { 0.15, 0.5, 1.5 };
        int[] congested = new int[3]; double[] quality = new double[3]; int[] picked = new int[3];
        for (int i = 0; i < N; i++) {
            double bw = lognormal(r, 4.0, 1.0);                                 // the receiver's true downlink in Mbit/s
            double est = bw * lognormal(r, 1.0, 0.2);                           // the SFU's bandwidth estimate: off by about 20%
            // policy 0: one 720p stream from each sender to everyone
            if (tiles * 1.5 > bw) congested[0]++; else quality[0] += 3;
            // policy 1: one 180p stream to everyone
            if (tiles * 0.15 > bw) congested[1]++; else quality[1] += 1;
            // policy 2: simulcast, the SFU picks the highest layer whose 5 tiles fit in 80% of its estimate
            int l = 0; for (int k = 2; k >= 0; k--) if (tiles * layers[k] <= 0.8 * est) { l = k; break; }
            picked[l]++;
            if (tiles * layers[l] > bw) congested[2]++; else quality[2] += l + 1;
        }
        String[] name = { "one 720p stream to all", "one 180p stream to all", "simulcast, chosen per receiver" };
        System.out.println("B. 20,000 receivers in 6-person galleries, downlink median 4 Mbit/s (lognormal, sigma 1.0); quality 180p=1, 360p=2, 720p=3, 0 when congested:");
        for (int p = 0; p < 3; p++)
            System.out.printf("   %-32s congested %5.1f%%   mean quality %.2f%n", name[p], 100.0 * congested[p] / N, quality[p] / N);
        System.out.printf("   simulcast picks: 180p %.1f%%, 360p %.1f%%, 720p %.1f%%%n", 100.0 * picked[0] / N, 100.0 * picked[1] / N, 100.0 * picked[2] / N);
    }

    // C. jitter buffer: fixed sizes against an adaptive target, on the same packet traces
    static void jitter() {
        int calls = 400, pkts = 3000;                                            // 400 one-minute audio streams, a packet every 20 ms
        double[][] delay = new double[calls][pkts]; boolean[][] lost = new boolean[calls][pkts]; jitOf = new double[calls];
        SplittableRandom r = new SplittableRandom(8383);
        for (int c = 0; c < calls; c++) {
            double base = 30 + 40 * r.nextDouble(), u = r.nextDouble(), jit = 2 + 18 * u * u; int spike = 0; jitOf[c] = jit;   // calls differ: wired ones jitter 2 ms, bad Wi-Fi 20 ms
            for (int i = 0; i < pkts; i++) {
                if (spike == 0 && r.nextDouble() < 0.002) spike = 25;              // a 0.5 s burst of extra queueing now and then
                double extra = spike > 0 ? 80 * spike / 25.0 : 0; if (spike > 0) spike--;
                delay[c][i] = base + lognormal(r, jit, 0.8) + extra;
                lost[c][i] = r.nextDouble() < 0.01;
            }
        }
        System.out.println("C. jitter buffer, 400 one-minute streams: one-way delay 30-70 ms + jitter (median 2-20 ms by call) + rare 0.5 s bursts of up to 80 ms; 1% lost:");
        System.out.println("   buffer            late    buffering  mouth-to-ear | calls with jitter < 5 ms: late  mouth-to-ear | > 12 ms: late  mouth-to-ear");
        for (int B : new int[] { 10, 20, 40, 60, 80, 160 }) report("fixed " + B + " ms", delay, lost, B, false);
        report("adaptive p97", delay, lost, 0.97, true);
        report("adaptive p99.5", delay, lost, 0.995, true);
    }

    static double[] jitOf;
    static void report(String name, double[][] delay, boolean[][] lost, double param, boolean adaptive) {
        long late = 0, got = 0; double buf = 0, m2e = 0; long[] gl = new long[2], gg = new long[2]; double[] gm = new double[2];
        for (int c = 0; c < delay.length; c++) {
            double[] d = delay[c]; int n = d.length;
            double first = d[0];                                                 // the playout clock starts from the first packet's delay
            double target = 40;                                                  // adaptive: start at 40 ms, then follow the recent spread
            for (int i = 0; i < n; i++) {
                if (adaptive && i % 50 == 0 && i >= 50) {                         // once a second (in a pause between words), look at the last 5 s
                    int from = Math.max(0, i - 250); double min = 1e9;
                    double[] w = new double[i - from]; int k = 0;
                    for (int j = from; j < i; j++) if (!lost[c][j]) { w[k++] = d[j]; min = Math.min(min, d[j]); }
                    double[] s = Arrays.copyOf(w, k); Arrays.sort(s);
                    double q = s[(int) (param * (k - 1))];
                    first = min; target = Math.max(10, q - min);
                }
                double playoutDelay = first + (adaptive ? target : param);       // this packet is played at send time + playoutDelay
                if (lost[c][i]) continue;
                got++; int g = jitOf[c] < 5 ? 0 : jitOf[c] > 12 ? 1 : -1; if (g >= 0) { gg[g]++; gm[g] += playoutDelay + 40; }
                if (d[i] > playoutDelay) { late++; if (g >= 0) gl[g]++; if (adaptive) target = d[i] - first + 5; }   // grow at once after a late packet, shrink only once a second
                buf += playoutDelay - first;                                       // what the buffer adds on top of the reference delay
                m2e += playoutDelay + 20 + 20;                                   // plus about 20 ms to capture and encode and 20 ms to decode and play
            }
        }
        System.out.printf("   %-16s %6.2f%%   %5.1f ms    %5.1f ms   |                     %6.2f%%  %5.1f ms     |        %6.2f%%  %5.1f ms%n", name, 100.0 * late / got, buf / got, m2e / got,
            100.0 * gl[0] / gg[0], gm[0] / gg[0], 100.0 * gl[1] / gg[1], gm[1] / gg[1]);
    }

    // D. where the SFU sits: one region for everyone, or one per region in a cascade
    static final String[] REG = { "us-east", "us-west", "europe", "india", "singapore", "sydney" };
    static final int[][] RTT = {                                                 // assumed round trips between regions, ms
        { 0, 65, 80, 200, 220, 200 }, { 65, 0, 140, 230, 170, 150 }, { 80, 140, 0, 120, 160, 260 },
        { 200, 230, 120, 0, 60, 150 }, { 220, 170, 160, 60, 0, 95 }, { 200, 150, 260, 150, 95, 0 } };
    static void placement() {
        SplittableRandom r = new SplittableRandom(838);
        double[] weight = { 0.30, 0.15, 0.25, 0.15, 0.10, 0.05 };
        int meetings = 20000, access = 10;                                       // each person is 10 ms one way from the nearest region
        String[] name = { "SFU where the first person joined", "SFU in the best single region", "one SFU per region, cascaded" };
        double[] sum = new double[3], worst = new double[3]; long[] over = new long[3]; long pairs = 0; double interRegion = 0, intraMeetings = 0; int multi = 0;
        for (int m = 0; m < meetings; m++) {
            int n = 2 + r.nextInt(11), home = pick(r, weight);
            int[] p = new int[n];
            for (int i = 0; i < n; i++) p[i] = r.nextDouble() < 0.85 ? home : pick(r, weight);
            int first = p[0];
            int best = 0; double bestSum = 1e18;                                // the region with the lowest mean delay over all pairs
            for (int s = 0; s < REG.length; s++) {
                double tot = 0;
                for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) if (i != j) tot += path(p[i], s, p[j], access);
                if (tot < bestSum) { bestSum = tot; best = s; }
            }
            Set<Integer> regions = new HashSet<>(); for (int x : p) regions.add(x);
            if (regions.size() > 1) multi++;
            interRegion += regions.size() - 1;                                    // a cascade sends each stream once to each other region
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) if (i != j) {
                double[] t = { path(p[i], first, p[j], access), path(p[i], best, p[j], access),
                    access + RTT[p[i]][p[j]] / 2.0 + access };
                for (int k = 0; k < 3; k++) { sum[k] += t[k]; if (t[k] > 150 - 40 - 60) over[k]++; worst[k] = Math.max(worst[k], t[k]); }
                pairs++;
            }
        }
        System.out.println("D. 20,000 meetings of 2-12 people, 85% of each from the meeting's home region; network one way between two people (budget 50 ms = 150 ms mouth-to-ear - 40 codec - 60 jitter buffer):");
        for (int k = 0; k < 3; k++) System.out.printf("   %-36s mean %5.1f ms   pairs over 50 ms %5.1f%%   worst %5.1f ms%n", name[k], sum[k] / pairs, 100.0 * over[k] / pairs, worst[k]);
        System.out.printf("   %.1f%% of meetings span two or more regions; the cascade sends each stream to %.2f other regions on average%n", 100.0 * multi / meetings, interRegion / meetings);
    }
    static double path(int a, int s, int b, int access) { return access + RTT[a][s] / 2.0 + RTT[s][b] / 2.0 + access; }
    static int pick(SplittableRandom r, double[] w) { double x = r.nextDouble(), c = 0; for (int i = 0; i < w.length; i++) { c += w[i]; if (x < c) return i; } return w.length - 1; }

    public static void main(String[] a) { topologies(); simulcast(); jitter(); placement(); }
}
```

Real output (JDK 21):

```text
A. per person, camera on for everyone, 720p = 1.5 Mbit/s, simulcast 0.15/0.5/1.5, MCU composite 1.5 Mbit/s:
   size | mesh up  down  decodes | SFU up  down  decodes | MCU up  down  decodes | server work
      2 |    1.5   1.5     1   |   2.15  1.50     1   |    1.5   1.5     1   | SFU forwards 2 streams; MCU decodes 2 and encodes 2
      4 |    4.5   4.5     3   |   2.15  1.50     3   |    1.5   1.5     1   | SFU forwards 12 streams; MCU decodes 4 and encodes 4
      8 |   10.5  10.5     7   |   2.15  1.05     7   |    1.5   1.5     1   | SFU forwards 56 streams; MCU decodes 8 and encodes 8
     16 |   22.5  22.5    15   |   2.15  2.25    15   |    1.5   1.5     1   | SFU forwards 240 streams; MCU decodes 16 and encodes 16
     32 |   46.5  46.5    31   |   2.15  3.75    25   |    1.5   1.5     1   | SFU forwards 800 streams; MCU decodes 32 and encodes 32
B. 20,000 receivers in 6-person galleries, downlink median 4 Mbit/s (lognormal, sigma 1.0); quality 180p=1, 360p=2, 720p=3, 0 when congested:
   one 720p stream to all           congested  73.9%   mean quality 0.78
   one 180p stream to all           congested   4.8%   mean quality 0.95
   simulcast, chosen per receiver   congested   5.6%   mean quality 1.72
   simulcast picks: 180p 40.5%, 360p 39.8%, 720p 19.7%
C. jitter buffer, 400 one-minute streams: one-way delay 30-70 ms + jitter (median 2-20 ms by call) + rare 0.5 s bursts of up to 80 ms; 1% lost:
   buffer            late    buffering  mouth-to-ear | calls with jitter < 5 ms: late  mouth-to-ear | > 12 ms: late  mouth-to-ear
   fixed 10 ms       18.66%    10.0 ms    110.0 ms   |                       7.32%  101.9 ms     |         30.80%  120.2 ms
   fixed 20 ms       10.14%    20.0 ms    120.0 ms   |                       4.09%  111.9 ms     |         18.35%  130.2 ms
   fixed 40 ms        4.48%    40.0 ms    140.0 ms   |                       2.45%  131.9 ms     |          7.83%  150.2 ms
   fixed 60 ms        2.14%    60.0 ms    160.0 ms   |                       1.28%  151.9 ms     |          3.72%  170.2 ms
   fixed 80 ms        0.72%    80.0 ms    180.0 ms   |                       0.16%  171.9 ms     |          1.71%  190.2 ms
   fixed 160 ms       0.05%   160.0 ms    260.0 ms   |                       0.00%  251.9 ms     |          0.15%  270.2 ms
   adaptive p97       1.69%    61.0 ms    151.4 ms   |                       1.29%  125.6 ms     |          2.17%  185.5 ms
   adaptive p99.5     0.90%    73.7 ms    164.1 ms   |                       0.75%  133.1 ms     |          1.07%  206.1 ms
D. 20,000 meetings of 2-12 people, 85% of each from the meeting's home region; network one way between two people (budget 50 ms = 150 ms mouth-to-ear - 40 codec - 60 jitter buffer):
   SFU where the first person joined    mean  47.8 ms   pairs over 50 ms  28.9%   worst 280.0 ms
   SFU in the best single region        mean  37.0 ms   pairs over 50 ms  21.9%   worst 280.0 ms
   one SFU per region, cascaded         mean  35.7 ms   pairs over 50 ms  21.5%   worst 150.0 ms
   56.2% of meetings span two or more regions; the cascade sends each stream to 0.76 other regions on average
```

- **Mesh is right only for two (A):** at 2 people every topology sends 1.5 Mbit/s each way; at 8 a mesh uploads 10.5 Mbit/s from every camera and decodes 7 streams; at 32, 46.5. Many products still use peer-to-peer for one-to-one calls, as I know it, and switch to a server when a third person joins.
- **The SFU keeps every upload fixed:** 2.15 Mbit/s with three layers, however big the meeting; downloads stay at 1–4 Mbit/s because big galleries use small layers. Its own work grows with the square of the meeting size (800 forwarded streams at 32 people), but forwarding is cheap (section 12).
- **The MCU is cheapest on the network and dearest in compute:** one stream each way, but decoding 32 videos and encoding 32 mixes per meeting is far more CPU than forwarding, it adds a decode-encode delay, and everyone gets the same layout. It survives for phone dial-in and legacy room systems.
- **Simulcast (B):** sending one 720p stream to everyone congested 73.9% of receivers (5 tiles need 7.5 Mbit/s); sending only 180p congested 4.8% but at the lowest quality; simulcast chosen per receiver congested 5.6% (the 4.8% whose downlink can't carry even 180p, plus a few whose estimate was too high) at a mean quality of 1.72, with 40.5% at 180p, 39.8% at 360p and 19.7% at 720p.
- **Estimates are wrong sometimes:** the 0.8 headroom absorbs most of a 20% error. A real SFU also probes before switching up, switches up slowly and down quickly, and only at key frames, so the picture doesn't flicker.
- **SVC instead of simulcast:** one stream with layers (VP9 and AV1 support it); the sender encodes once and the SFU drops layers. As I know it, Google Meet uses SVC with VP9 and AV1 where it can.

## 9. Deep dive: the jitter buffer and the audio path
> **In one line:** hold each packet just long enough that almost none arrive too late, and size that per call and per second.
>
> **Picture:** a stenographer who reads out letters at an even pace, and waits a little for the ones the post delivers late.

- **The trade (C):** a fixed 10 ms buffer concealed 18.66% of packets; 40 ms 4.48%; 80 ms 0.72%; 160 ms 0.05%, at 260 ms mouth-to-ear, over the 150 ms guideline. There is no safe fixed size: the right one depends on the call.
- **Per call:** on good calls (jitter under 5 ms) the adaptive p97 buffer gave 1.29% late at 125.6 ms mouth-to-ear, the same lateness as a fixed 60 ms buffer (1.28%) 26 ms sooner; on bad calls (jitter over 12 ms) it gave 2.17% at 185.5 ms, against 3.72% for a fixed 60 ms buffer at 170.2 ms and 1.71% for 80 ms at 190.2 ms. The adaptive p99.5 buffer was safer (0.90% late overall) and slower (164.1 ms).
- **How it adapts:** grow at once after a late packet; shrink slowly, in pauses between words, by playing silence a little faster (time stretching); as I know it, WebRTC's NetEq does this.
- **Concealment:** Opus's PLC covers a lost 20 ms frame well, two or three in a row badly; in-band FEC, or sending each audio frame twice on very lossy links (audio is only 32 kbit/s), protects speech cheaply.
- **Audio first:** audio is small, so it gets priority on every hop, its own FEC and redundancy, and the SFU forwards only the 3 loudest speakers' audio (level fields in the RTP header extension tell it who is loud without decoding).
- **Echo and noise:** echo cancellation and noise suppression run on the device; they are why headphones matter less than they used to.

## 10. Deep dive: network adaptation and getting through firewalls
> **In one line:** estimate bandwidth continuously, send what fits, recover from loss in the cheapest way the delay allows, and fall back to TCP on 443 only when UDP is blocked.
>
> **Picture:** the operator listening to each line's hiss and speaking slower and more simply on the bad ones.

- **Bandwidth estimation:** sender side from RTCP feedback (delay growth means a queue is building; loss means it overflowed); the SFU estimates per receiver too, and chooses layers (practice C6 is a loss-based controller).
- **Loss recovery, by delay budget:** NACK and resend when the round trip is short (one RTT fits in the jitter buffer); FEC when it isn't; for video, ask for a key frame (PLI) when a reference frame is lost, and limit how often.
- **Priorities when bandwidth falls:** screen share and audio first; then the active speaker's video; then gallery tiles at lower layers; then pause video tiles and show avatars.
- **Sequence rewriting:** when the SFU switches a receiver from one simulcast layer to another, it rewrites sequence numbers and timestamps so the receiver sees one continuous stream (practice C3 does the unwrapping the other way).
- **NAT and firewalls:** ICE tries UDP directly to the media server's public address first (servers have public IPs, so STUN-style discovery is simple); if UDP is blocked, TCP, then TLS on 443 through a TURN relay; corporate networks often force the last, at a latency and loss-recovery cost, because TCP retransmits stale packets.
- **Mobile:** a network change (Wi-Fi to cellular) changes the client's address; ICE restarts and the media server accepts the new path for the same session without a rejoin.

## 11. Deep dive: placing media servers and cascading across regions
> **In one line:** put each person on a nearby SFU and connect the SFUs, so the long hop happens once on a backbone instead of twice on the public internet.
>
> **Picture:** switchboards in every city, joined by trunk lines, instead of one switchboard everyone calls long distance.

- **The run (D):** an SFU in the first joiner's region gave 47.8 ms mean one-way network delay, with 28.9% of pairs over the 50 ms network budget; the best single region 37.0 ms and 21.9%; one SFU per region, cascaded, 35.7 ms and 21.5%. The worst pair fell from 280 ms to 150 ms, because a single SFU makes two people far from it both pay the long hop.
- **The budget:** 150 ms mouth-to-ear minus about 40 ms for capture, encoding and decoding and about 60 ms of jitter buffer leaves about 50 ms of network. Within a continent that is easy; across continents nothing fits, so the aim is to not make it worse than the direct path.
- **Cost:** in the run, 56.2% of meetings spanned two or more regions and the cascade sent each stream to 0.76 other regions on average: backbone traffic that a single SFU would not have, but on a private network rather than the public internet.
- **Choosing a server:** at join, by the client's region and server load; for a growing meeting, add an SFU in a new region when someone joins from it. The directory holds the meeting's servers.
- **Failover:** if an SFU dies, the signalling server sends `moveToServer`; clients reconnect with ICE and resend key frames; a few seconds of frozen video and a short gap in audio. Signalling servers keep a standby with the live state.
- **Load:** meetings start on the hour, so join spikes of several times the average; keep headroom and spread a big meeting over several SFUs (each SFU takes some senders and they cascade within a region).

## 12. Deep dive: the cost of forwarding a packet, timed
> **In one line:** rewriting a header costs a few nanoseconds; encrypting each copy for its receiver costs hundreds; the kernel and the network card are what size a media server.
>
> **Picture:** the operator's three jobs for each copy: write a new address label, photocopy the letter, seal it in that guest's own envelope.

```java
import java.nio.ByteBuffer;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class ConfBench {                                                        // timed: the SFU's inner loop, one incoming packet out to many receivers
    static final int PKT = 1200, HDR = 12;
    static long sink;

    // copy: a whole new packet per receiver, then rewrite its sequence number and SSRC
    static void copyAll(byte[] in, int[] ssrc, short[] seq, int receivers) {
        for (int r = 0; r < receivers; r++) {
            byte[] out = Arrays.copyOf(in, PKT);
            int s = ++seq[r];
            out[2] = (byte) (s >>> 8); out[3] = (byte) s;
            ByteBuffer.wrap(out, 8, 4).putInt(ssrc[r]);
            sink += out[r % PKT];
        }
    }

    // header only: rewrite a 12-byte header per receiver and share the read-only payload (as a gathering write would)
    static void headerOnly(byte[] in, byte[][] hdr, int[] ssrc, short[] seq, int receivers) {
        for (int r = 0; r < receivers; r++) {
            byte[] h = hdr[r];
            System.arraycopy(in, 0, h, 0, HDR);
            int s = ++seq[r];
            h[2] = (byte) (s >>> 8); h[3] = (byte) s;
            h[8] = (byte) (ssrc[r] >>> 24); h[9] = (byte) (ssrc[r] >>> 16); h[10] = (byte) (ssrc[r] >>> 8); h[11] = (byte) ssrc[r];
            sink += h[r % HDR] + in[HDR + r];
        }
    }

    // encrypt: what hop-by-hop SRTP really asks for, the payload sealed again with each receiver's own key (AES-128-GCM)
    static void encryptAll(byte[] in, Cipher[] c, SecretKeySpec[] key, byte[] iv, byte[] out, short[] seq, int receivers) throws Exception {
        for (int r = 0; r < receivers; r++) {
            int s = ++seq[r];
            iv[10] = (byte) (s >>> 8); iv[11] = (byte) s; iv[0] = (byte) r; iv[1]++;
            c[r].init(Cipher.ENCRYPT_MODE, key[r], new GCMParameterSpec(128, iv));
            c[r].updateAAD(in, 0, HDR);
            int n = c[r].doFinal(in, HDR, PKT - HDR, out, HDR);
            sink += n + out[HDR + r];
        }
    }

    public static void main(String[] a) throws Exception {
        byte[] in = new byte[PKT]; for (int i = 0; i < PKT; i++) in[i] = (byte) (i * 31);
        int R = 24, packets = 200_000;
        int[] ssrc = new int[R]; short[] seq = new short[R]; byte[][] hdr = new byte[R][HDR];
        for (int i = 0; i < R; i++) ssrc[i] = 0x1000 + i;
        double copyNs = 0, hdrNs = 0;
        for (int round = 0; round < 8; round++) {                                // 8 rounds; the first 3 warm up the JIT and are not counted
            long t0 = System.nanoTime();
            for (int p = 0; p < packets; p++) { in[5] = (byte) p; copyAll(in, ssrc, seq, R); }
            long t1 = System.nanoTime();
            for (int p = 0; p < packets; p++) { in[5] = (byte) p; headerOnly(in, hdr, ssrc, seq, R); }
            long t2 = System.nanoTime();
            if (round >= 3) { copyNs += (t1 - t0) / (double) (packets * R); hdrNs += (t2 - t1) / (double) (packets * R); }
        }
        copyNs /= 5; hdrNs /= 5;
        Cipher[] c = new Cipher[R]; SecretKeySpec[] key = new SecretKeySpec[R]; byte[] iv = new byte[12], out = new byte[PKT + 16];
        for (int i = 0; i < R; i++) { byte[] k = new byte[16]; Arrays.fill(k, (byte) (i + 1)); key[i] = new SecretKeySpec(k, "AES"); c[i] = Cipher.getInstance("AES/GCM/NoPadding"); }
        double encNs = 0; int encPackets = 20_000;
        for (int round = 0; round < 8; round++) {
            long t0 = System.nanoTime();
            for (int p = 0; p < encPackets; p++) { in[5] = (byte) p; encryptAll(in, c, key, iv, out, seq, R); }
            long t1 = System.nanoTime();
            if (round >= 3) encNs += (t1 - t0) / (double) (encPackets * R);
        }
        encNs /= 5;
        System.out.printf("allocate and copy the whole packet: %.1f ns per packet per receiver%n", copyNs);
        System.out.printf("rewrite the header only: %.1f ns per packet per receiver%n", hdrNs);
        System.out.printf("encrypt the payload again with AES-128-GCM: %.1f ns per packet per receiver%n", encNs);
        double pktPerSec = 35.5e12 / 8 / PKT;                                      // the peak egress from ConfEstimates in 1,200-byte packets
        System.out.printf("peak egress 35.5 Tbit/s = %.2f billion packets a second: %,.0f cores to copy, %,.0f to rewrite headers, %,.0f to encrypt (before the kernel and the NIC)%n",
            pktPerSec / 1e9, pktPerSec * copyNs / 1e9, pktPerSec * hdrNs / 1e9, pktPerSec * encNs / 1e9);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
allocate and copy the whole packet: 180.2 ns per packet per receiver
rewrite the header only: 4.2 ns per packet per receiver
encrypt the payload again with AES-128-GCM: 489.4 ns per packet per receiver
peak egress 35.5 Tbit/s = 3.70 billion packets a second: 666 cores to copy, 15 to rewrite headers, 1,810 to encrypt (before the kernel and the NIC)
```

- **Over 7 runs:** for each of 24 receivers of a 1,200-byte packet, allocating and copying it took 163.8–180.2 ns, rewriting only its 12-byte header 4.2–4.4 ns, and encrypting it again with AES-128-GCM (`javax.crypto`, with a fresh nonce each time) 476.4–491.3 ns.
- **What that means at peak:** 3.70 billion packets a second leave the SFUs at 35.5 Tbit/s; header rewriting alone is about 15–16 cores; copying about 606–666 cores; encryption about 1,762–1,817 cores, spread over 7,100 servers, which is a fraction of a core each. So the per-packet cost of sending (a system call or a kernel bypass path, the NIC's packet rate) decides how many receivers one server can feed, not the forwarding code.
- **Why encrypt per receiver:** SRTP is hop by hop with keys per connection, so each copy is sealed again; this is also why the server can read the media unless end-to-end encryption is added (section 13).
- **Copying is probably mostly allocation:** I didn't time a copy into a reused buffer, but a 1,200-byte memory copy should take tens of nanoseconds, so most of the time is likely allocating and collecting a new array per copy. Real SFUs (in C++, Go or Rust, as I know it) use pooled buffers and gather writes.

## 13. Recording, chat, webinars, end-to-end encryption and failures
> **In one line:** everything extra is either a subscriber to the media or a message over signalling; end-to-end encryption turns server features off.
>
> **Picture:** the stenographer, the note passed under the table, the gallery above the stage, and sealed envelopes the operator can't open.

- **Recording:** a recorder service joins as a hidden subscriber in the meeting's region, mixes the active speaker or a gallery, encodes about 1 Mbit/s, uploads chunks to object storage as it goes (a recorder crash loses seconds, not the meeting), and transcribes the audio afterwards. Local recording stays on the host's device.
- **Chat:** messages go over the signalling WebSocket with client ids for deduplication and a sequence per meeting (Day 12); persistent chat channels are a separate chat system.
- **Webinars and very large meetings:** a few panellists on SFUs; thousands of viewers watching a composited stream through a CDN with a few seconds of delay, or a tree of SFUs for under a second; raising a hand promotes a viewer to panellist.
- **End-to-end encryption:** each sender encrypts frames with keys only the participants hold (SFrame in WebRTC, as I know it; Zoom shipped its own E2EE in 2020 after buying Keybase); the SFU still forwards using headers, but cloud recording, live captions and phone dial-in stop working.
- **Failures:**
  - **A media server dies:** clients move to another (section 11); a few seconds of gap.
  - **A signalling server dies:** the standby takes over with the live state; clients reconnect their WebSockets; media keeps flowing meanwhile.
  - **A region fails:** new joins go to the next region; meetings in progress move, with a longer gap.
  - **The meetings API is down:** meetings already running continue, because media and signalling don't depend on it.
- **Abuse:** random meeting ids and passcodes by default, waiting rooms, rate-limited joins per id, host controls to remove and lock.

## 14. Java built-ins used today, explained
> **In one line:** the random numbers, arrays, byte buffers and ciphers the programs used.
>
> **Picture:** the operator's toolbox.

- **`SplittableRandom(seed)`:** a fast seeded generator; `ConfSim` draws its Gaussians by Box–Muller from two `nextDouble()` calls, so every number is the same on every run.
- **Lognormal draws:** `median × exp(σ × gaussian)`, for bandwidths, jitter and estimate errors.
- **`Arrays.copyOf` and `Arrays.sort`:** copy a window of delays and sort it to read a percentile (`s[(int) (p × (k − 1))]`).
- **`System.arraycopy`:** the fast path for copying a header into a reused array.
- **`ByteBuffer.wrap(array, offset, length).putInt(x)`:** writes a big-endian int into a byte array, as network headers are.
- **Bit shifts into bytes:** `(byte) (x >>> 8)` and friends write 16- and 32-bit fields by hand, the same bytes `ByteBuffer` writes.
- **`javax.crypto.Cipher` with `"AES/GCM/NoPadding"`:** authenticated encryption; `GCMParameterSpec(128, iv)` sets a 128-bit tag and the nonce, which must never repeat with the same key; `updateAAD` covers the header without encrypting it; `doFinal(in, off, len, out, outOff)` writes ciphertext and tag into an existing array.
- **`HashSet<Integer>`:** counts the distinct regions in a meeting.

## 15. Common mistakes
> **In one line:** each of these appears in the outputs above.
>
> **Picture:** the operator's list of things never to do again.

1. **Proposing a mesh for group calls:** 10.5 Mbit/s up from every camera at 8 people.
2. **Mixing on the server (MCU) for every meeting:** decoding and encoding every stream costs far more than forwarding and adds delay.
3. **One video stream for everyone:** 73.9% of receivers congested in the run; use simulcast or SVC and choose per receiver.
4. **Sending all simulcast layers all the time:** ingress equals egress; pausing unwatched layers saved 79%.
5. **TCP for media by default:** a retransmitted old packet is useless after its playout time and blocks the new ones; UDP with concealment, TCP only as a fallback.
6. **One fixed jitter buffer size:** either 18.66% broken audio at 10 ms or 260 ms mouth-to-ear at 160 ms; adapt per call.
7. **Putting the SFU where the first person joined:** the worst mean in the run; place per region and cascade.
8. **Treating video and audio equally under congestion:** audio first; video can freeze, speech must not.
9. **Storing media "just in case":** only recordings are stored, and they are petabytes a day; keep retention short.
10. **Promising server features with end-to-end encryption:** recording, captions and dial-in need the server to read the media.

## 16. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the operator's opening checklist.

- [ ] Signalling (WebSocket) apart from media (RTP over UDP); join tokens short-lived and signed.
- [ ] SFU for groups; peer-to-peer at most for two; MCU only for dial-in and legacy rooms.
- [ ] Simulcast or SVC; layer chosen per receiver from its bandwidth estimate; unwatched layers paused.
- [ ] Audio first: priority, FEC or redundancy, loudest three forwarded, PLC.
- [ ] Adaptive jitter buffer; latency budget written down (about 150 ms mouth-to-ear).
- [ ] NACK, FEC and key frame requests by delay budget; sequence rewriting at layer switches.
- [ ] ICE with UDP first, TCP and TLS on 443 through TURN as fallbacks; ICE restart on network change.
- [ ] Media servers in many regions; cascading for spread meetings; a directory with leases.
- [ ] Failover for media and signalling servers; meetings survive the meetings API being down.
- [ ] Recording as a subscriber, chunked uploads, retention; captions as a subscriber.
- [ ] Encryption hop by hop always; end-to-end as an option, with its trade-offs stated.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the operator's FAQ.

1. **Why not peer-to-peer?** Upload grows with the meeting: 10.5 Mbit/s from every camera at 8 people, and every phone decodes every stream. Fine for two, not for groups.
2. **SFU or MCU?** SFU: forwards without decoding, cheap, flexible layouts, lower delay; MCU: one stream per client but heavy compute, an extra decode-encode delay and one layout. SFUs win except for dial-in and old room systems.
3. **What is simulcast?** The camera encodes 2–3 sizes; the SFU forwards to each receiver the size its network can carry. In the run, 5.6% congested against 73.9% with one 720p stream.
4. **How does it adapt to a bad network?** Bandwidth estimation from delay and loss; lower layers, then fewer videos, audio protected; NACK, FEC and key frame requests.
5. **Why UDP?** Late data is useless; UDP lets the receiver skip and conceal instead of waiting for TCP to retransmit. TCP and TLS on 443 through TURN only when UDP is blocked.
6. **What is a jitter buffer and how big is it?** A short wait so packets play evenly; adaptive per call, tens of milliseconds; fixed sizes are either broken or slow.
7. **How do you handle a meeting across continents?** An SFU near each person and SFUs cascaded over a backbone: in the run, the worst pair fell from 280 to 150 ms one way.
8. **How big is it?** 26 million people at once at peak, about 35 Tbit/s out of about 7,100 media servers; signalling is small.
9. **How do you record?** A hidden subscriber that mixes, encodes and uploads chunks; transcripts afterwards; not with end-to-end encryption.
10. **How does end-to-end encryption work with an SFU?** Senders encrypt frames with participants' keys (SFrame); the SFU forwards by headers; server-side recording and captions stop.

## 18. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the operator's incident log.

1. **"My voice sounds robotic."** Concealed packets: check loss and late packets in the receiver's stats, the jitter buffer size, and whether audio FEC or redundancy is on.
2. **"Video is blurry for one person only."** Their bandwidth estimate or downlink: check the layer the SFU picked for them and its estimate history; a TURN-over-TCP path is a common cause.
3. **"There is a one-second delay in our call between London and Sydney."** Check where the SFU is: a single SFU far from both, or a TCP fallback; cascade per region.
4. **"Everyone's video froze for five seconds at 10:00."** A media server failover or an overloaded server at the hour's join spike; check server load and `moveToServer` events.
5. **"Calls fail at one customer's offices."** UDP blocked: confirm TURN on 443 works and is near them; check proxy and TLS inspection rules.
6. **"Ingress bandwidth doubled after a release."** Simulcast layers no longer paused; check the sender's layer flags against what receivers subscribe to.
7. **"Recordings are missing the last minutes."** The recorder uploads in chunks; check whether the last chunk was flushed when the meeting ended or the recorder crashed.
8. **"Audio echoes in a meeting room."** Two devices in one room with microphones on; the device's echo cancellation can't see the other; detect co-located devices by audio fingerprint and mute one.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the operator trainee's first week and pocket card.

- **Practice:** [Day 83 practice problems](day-83-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (choosing a simulcast layer with hysteresis, playing out a jitter buffer, unwrapping 16-bit RTP sequence numbers and counting losses, choosing the active speaker, placing an SFU for a meeting, and a loss-based bandwidth controller).
- **Quick revision:**
  - Signalling over a WebSocket; media over UDP to an SFU.
  - Mesh for two at most; SFU for groups; MCU for dial-in.
  - Simulcast or SVC, chosen per receiver; pause unwatched layers.
  - About 150 ms mouth-to-ear; adaptive jitter buffer; audio first.
  - Nearby SFUs, cascaded across regions; failover in seconds.
  - Recording and captions are subscribers; end-to-end encryption turns them off.
