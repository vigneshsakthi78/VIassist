# System Design Day 103: A Device Fleet With Over-the-Air Firmware Updates, like AWS IoT Core, Azure IoT Hub, or the updates on phones and cars (keep **millions of devices connected** through unreliable networks, know what each one **should** run and what it **does** run, and ship new firmware to all of them **without bricking any**, stopping a bad build after a handful of devices instead of a million)

**Goal:**
- Design the fleet end to end: **MQTT** connections with persistent sessions and **QoS 1**, a **device shadow** per device (desired state, reported state, a version number), **resumable chunked downloads** from a CDN with a **signed manifest** of per-chunk SHA-256 hashes, **A/B slots** with automatic rollback, **health-gated waves** (1%, 5%, 25%, 100%), and **reconnect storms** handled with a jittered first try and full-jitter backoff.
- Understand why "push the firmware to everyone" bricks fleets, why a delivered message can arrive twice or late and must carry a version, why a device must retry its report until it's acknowledged, why a dead device is the most dangerous failure for a health gate (it says nothing), and why the reconnect after an outage can take the brokers down a second time.
- Know the numbers: 20 to 30 broker nodes for 10 million devices, about 170,000 messages per second of telemetry, 320 TB for one full-image release (64 TB as deltas), 11 Gbps at the busiest wave, and what verifying images, updating shadows and picking wave members cost in Java.
- Ready for: "Design OTA updates for 10 million cars/meters/phones", "How does AWS IoT device shadow work?", "How do you roll out firmware safely?", "What happens when 10 million devices reconnect at once?", "MQTT QoS 0, 1, 2?", "How do you avoid bricking devices?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real IoT service, broker or device was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The devices, networks and failures in the simulation are generated from seeds.
  - What I say about named products (AWS IoT Core, Azure IoT Hub, Android A/B updates, Mender, RAUC) is as I know it from their public documentation; check the current documentation before quoting details.
- `FleetEstimates` and `FleetSim` print the same output every run: the same md5 on 6 runs (`8ef53a10` and `9ae54d28`), and the pasted outputs are a 7th run.
- `FleetBench` times image verification, shadow updates and wave selection (best of 5 inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`FleetSim`), with its checks:** 4 seeded worlds of 2,000 devices over 3 simulated days (one tick is a minute). Devices are always on, online 8 hours a day, flaky (toggling at random), or, in one world, away until the end. A server keeps a shadow per device and rolls firmware 2 out in waves of 1%, 5%, 25% and 100% (by a stable hash of the device id), each wave soaking at least 2 hours and waiting for 90% of its devices or 8 hours. Deltas to the device may arrive twice, and an old one may arrive late; reports from the device may be lost or arrive twice. Downloads are 128 chunks of 256 KB, some arriving corrupted. One world's build fails to boot on 90% of one hardware revision. For the last 12 hours everyone is online, so everything can settle. Then a separate **reconnect storm**: 2,000 devices lose the broker at once, and it accepts 50 connections a second.
  - **The checks are definitions, not "it looks fine":** no device bricked; every device runs exactly what the server wants; every shadow's reported version equals what the device runs; no chunk was downloaded twice; every device that got the update was inside its wave (rank below the wave's share of the fleet); the server's success and failure counts equal the true boots; a bad build is stopped within the first two waves and a good one is never stopped; after the storm every device is connected and the busiest second stays under a quarter of the fleet.
  - **An independent check:** `xcheck.py` reads every device's end state and every storm attempt from a dump mode of the same program and re-derives every check in Python, including the byte accounting (each device downloaded exactly 128 chunks plus one per corrupted chunk) and a replay of the storm under the broker's rule (the output is in section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - **In the first run, 2 of the 10 planted bugs were caught 0 times.** `STALE_DESIRED_APPLIED` never mattered because each device got exactly one delta, so there was nothing old to redeliver; I changed the "late copy" to be any earlier delta, redelivered at 0.2% to 0.5% per online minute (it had been 3% to 10% per delivery), which matters for devices that got an update and then a cancel. `DUP_REPORT_COUNTED` (the server counting a repeated report twice) never showed, because only failure counts were checked and the bad world had only 1 failure; I added a check on the success count, raised the failure rate on the bad revision from 50% to 90%, and raised that world's duplicate rate from 5% to 30% so repeated failure reports happen too. I also split a lost report into "lost on the way" and "arrived, but the acknowledgement was lost", which is how QoS 1 duplicates really happen, and added the server's count of repeated reports to the output.
  - **The storm's correct version failed my first threshold:** I'd required the busiest second to stay under 3× the broker's capacity, and it reached 209 attempts against a capacity of 50 (rejected devices retry within 2 seconds, and they pile up). That threshold was a guess, not a definition, so I changed it to "under a quarter of the fleet": jitter keeps the peak at 209, and without it all 2,000 hit the same second. I also lowered the capacity from 100 to 50 a second, because at 100 nobody was ever rejected and the backoff never ran.
  - **A bug in my own edit:** when I added the de-duplication bug switch, a trailing comment swallowed the rest of a line, so the server stopped recording reports; every world failed. I fixed the line before taking any numbers.
  - The dump first printed storm times to 3 decimals, which moved a few attempts into the neighbouring second in the Python replay; it now prints 9 decimals (the normal output is unchanged).

## 1. The problem
> **In one line:** millions of devices, each sometimes offline, each with one copy of its software in flash; you must always know what each runs, change it safely, and never turn one into a brick.
>
> **Picture:** a school sending a permission slip home with 2,000 children: some lose it, some bring it back twice, some are off sick for a week; and the slip says "replace the lock on your front door", so a wrong instruction locks people out of their homes.

A smart meter, a car, a doorbell, a payment terminal: each is a small computer that phones home. The company behind it needs to:
1. **Keep it connected** cheaply: a long-lived connection over a cellular or home network that drops often.
2. **Know its state:** what firmware, what configuration, when it was last seen.
3. **Change its state:** new configuration (a setting), new firmware (32 MB of code), a command (reboot).
4. **Do it safely at scale:** a firmware bug that stops a device from booting can only be fixed by a technician visiting it (or a recall). Rolling it to 10 million devices at once is a company-ending event.

**What makes this different from deploying to servers (Day 68, progressive rollouts):** servers are always reachable, cheap to replace and you can SSH in. Devices are reachable a few hours a day, on slow links, can't be reached at all once they fail to boot, and their failure is **silent**: a dead device sends no error, it just stops talking.

## 2. Key definitions
> **In one line:** a broker keeps connections, a shadow keeps state, a manifest describes an image, slots make updates reversible, waves make them gradual.

| Term | Meaning |
|---|---|
| **MQTT** | A small publish/subscribe protocol for devices over TCP/TLS: topics, a broker in the middle, keepalive pings |
| **QoS 0 / 1 / 2** | At most once / at least once (resend until `PUBACK`; may duplicate) / exactly once (a 4-step handshake; costly, rarely used across a fleet) |
| **Persistent session** | The broker remembers a device's subscriptions and queues QoS 1 messages while it's offline (MQTT 3.1.1 `cleanSession=false`, MQTT 5 session expiry) |
| **Last Will** | A message the broker publishes for a device if its connection dies without a goodbye: "device 42 went offline" |
| **Device shadow / twin** | The server's document per device: **desired** state (what we want), **reported** state (what the device says it has), and a **version** that increases on every change. AWS IoT calls it a shadow, Azure IoT Hub a device twin |
| **Delta** | The difference between desired and reported, sent to the device ("you should be on firmware 2") |
| **Manifest** | A signed description of an image: version, size, the SHA-256 of the whole image and of each chunk, the hardware it's for |
| **A/B slots** | Two copies of the firmware in flash. Install into the inactive one, boot it once on trial, and if it doesn't confirm itself healthy the bootloader goes back to the old one |
| **Wave** | A slice of the fleet getting the update: 1%, then 5%, then 25%, then everyone; members chosen by a stable hash of the device id |
| **Health gate** | A rule that stops the rollout: "more than 2% of reports are failures" or "devices that installed it went silent" |
| **Reconnect storm** | Every device reconnecting at the same moment after an outage, overloading the brokers again |
| **Full jitter** | Retry after a uniformly random wait in [0, min(cap, base × 2^attempt)), so retries spread out instead of arriving together |

## 3. Step 1: requirements
> **In one line:** connect, observe, configure and update millions of devices, with "never brick a device" and "stop a bad build early" as the requirements that shape everything.

**Functional:**
- Devices connect securely (a per-device X.509 certificate), publish telemetry and receive commands.
- Each device has a shadow: the server and apps read and set desired state; the device reports its state.
- Operators create a firmware release and a rollout plan (target devices by model, hardware revision, region), watch it, pause it, resume it, roll it back.
- Devices download images from a CDN, resume after drops, verify them, install them into the inactive slot and report the result.

**Non-functional:**
- **Never brick:** a failed update must leave the device on the old firmware, reachable.
- **Blast radius:** a build that fails on some hardware must be stopped after a few hundred devices, automatically.
- **Unreliable everything:** devices offline for hours or weeks, messages duplicated or late, reports lost; the system must converge anyway.
- **Scale:** 10 million devices, 1 telemetry message per minute each, 32 MB images, a release over about a week.
- **Battery and data:** few wakeups, small messages, no repeated downloads (metered cellular data costs money per MB).
- **Security:** only signed firmware installs; devices can't impersonate each other; no rollback to an old vulnerable version (anti-rollback counter).

## 4. Step 2: estimates
> **In one line:** 10 million connections need 20 to 30 broker nodes; telemetry is about 170,000 small messages per second; one release is 320 TB (64 TB as deltas); the hard part is not the average but the busiest wave and the reconnect after an outage.
>
> **Picture:** a stadium: holding 10 million seats is easy compared with everyone trying to come through the gates in the same minute.

```java
// FleetEstimates: back-of-envelope numbers for 10 million connected devices getting a firmware update.
public class FleetEstimates {
    static String gb(double bytes) { return bytes >= 1e12 ? String.format("%.1f TB", bytes / 1e12) : String.format("%.1f GB", bytes / 1e9); }
    public static void main(String[] a) {
        long N = 10_000_000L;
        System.out.println("== connections ==");
        long perNode = 500_000; double kbPerConn = 20;
        long nodes = (N + perNode - 1) / perNode, withSpare = (long) Math.ceil(nodes * 1.5);
        System.out.printf("  %,d persistent MQTT connections / %,d per broker node = %d nodes; with 50%% spare for a node or zone loss: %d%n", N, perNode, nodes, withSpare);
        System.out.printf("  connection state: %,d x %.0f KB = %s in total, %.0f GB per node%n", N, kbPerConn, gb(N * kbPerConn * 1e3), perNode * kbPerConn / 1e6);
        int keepalive = 60; System.out.printf("  keepalive every %d s: %,d pings per second (tiny, but each is a wakeup on a battery device)%n", keepalive, N / keepalive);
        System.out.println("== telemetry and shadows ==");
        int msgBytes = 200; long msgsPerSec = N / 60;
        System.out.printf("  1 message a minute of %d B: %,d messages/s, %.1f MB/s in, %s a day%n", msgBytes, msgsPerSec, msgsPerSec * msgBytes / 1e6, gb(msgsPerSec * msgBytes * 86400.0));
        System.out.printf("  shadows: %,d x 2 KB = %s (fits in memory on a few nodes; keep a durable copy)%n", N, gb(N * 2e3));
        System.out.println("== one firmware release ==");
        double img = 32e6, delta = 0.2;
        double full = N * img, del = full * delta;
        System.out.printf("  full image %.0f MB x %,d = %s; as a delta (%.0f%% of the image) %s%n", img / 1e6, N, gb(full), delta * 100, gb(del));
        double week = 7 * 86400; System.out.printf("  spread over 7 days: %.1f Gbps average full, %.1f Gbps with deltas%n", full * 8 / week / 1e9, del * 8 / week / 1e9);
        double last = 0.75 * full; System.out.printf("  the last wave (75%% of devices in 48 h): %.1f Gbps full -> serve from a CDN, not the brokers%n", last * 8 / (48 * 3600) / 1e9);
        double perGB = 0.02; System.out.printf("  CDN egress at $%.2f/GB: $%,.0f full, $%,.0f with deltas%n", perGB, full / 1e9 * perGB, del / 1e9 * perGB);
        double slow = 20e3; System.out.printf("  a meter on a %.0f kB/s cellular link: full image %.0f min, delta %.0f min (resume after every drop)%n", slow / 1e3, img / slow / 60, img * delta / slow / 60);
        System.out.println("== a reconnect storm after a regional outage ==");
        long acceptPerNode = 5_000; long accept = acceptPerNode * withSpare;
        System.out.printf("  brokers accept %,d new TLS connections/s each, %,d in total: at best %.0f s to bring %,d devices back%n", acceptPerNode, accept, (double) N / accept, N);
        double hsMs = 1.5; System.out.printf("  full TLS handshakes at %.1f ms of CPU each: %,.0f cores busy at that rate; session resumption cuts most of it%n", hsMs, accept * hsMs / 1000);
        System.out.printf("  spread the first try over a window of at least %.0f s (use 5 min) and back off with full jitter, or everyone retries in the same second%n", Math.ceil((double) N / accept));
        System.out.println("== how big must a wave be to see a failure rate? ==");
        for (double p : new double[]{0.05, 0.005, 0.0005}) {
            long n = (long) Math.ceil(10 / p);
            System.out.printf("  failure rate %.2f%%: about %,d devices for 10 expected failures (%.3f%% of the fleet)%n", p * 100, n, 100.0 * n / N);
        }
    }
}
```

Real output (JDK 21):

```text
== connections ==
  10,000,000 persistent MQTT connections / 500,000 per broker node = 20 nodes; with 50% spare for a node or zone loss: 30
  connection state: 10,000,000 x 20 KB = 200.0 GB in total, 10 GB per node
  keepalive every 60 s: 166,666 pings per second (tiny, but each is a wakeup on a battery device)
== telemetry and shadows ==
  1 message a minute of 200 B: 166,666 messages/s, 33.3 MB/s in, 2.9 TB a day
  shadows: 10,000,000 x 2 KB = 20.0 GB (fits in memory on a few nodes; keep a durable copy)
== one firmware release ==
  full image 32 MB x 10,000,000 = 320.0 TB; as a delta (20% of the image) 64.0 TB
  spread over 7 days: 4.2 Gbps average full, 0.8 Gbps with deltas
  the last wave (75% of devices in 48 h): 11.1 Gbps full -> serve from a CDN, not the brokers
  CDN egress at $0.02/GB: $6,400 full, $1,280 with deltas
  a meter on a 20 kB/s cellular link: full image 27 min, delta 5 min (resume after every drop)
== a reconnect storm after a regional outage ==
  brokers accept 5,000 new TLS connections/s each, 150,000 in total: at best 67 s to bring 10,000,000 devices back
  full TLS handshakes at 1.5 ms of CPU each: 225 cores busy at that rate; session resumption cuts most of it
  spread the first try over a window of at least 67 s (use 5 min) and back off with full jitter, or everyone retries in the same second
== how big must a wave be to see a failure rate? ==
  failure rate 5.00%: about 200 devices for 10 expected failures (0.002% of the fleet)
  failure rate 0.50%: about 2,000 devices for 10 expected failures (0.020% of the fleet)
  failure rate 0.05%: about 20,000 devices for 10 expected failures (0.200% of the fleet)
```

**What the numbers say:**
- **Connections are a memory problem:** each costs some kilobytes of TLS and session state, so the broker tier is sized by connections per node, not by messages.
- **Firmware must not go through the brokers.** The brokers carry the small "please update" message and the manifest; the 32 MB images come from a CDN over HTTPS with range requests, like any large download.
- **Deltas are worth it** when links are slow or metered: a 20% delta turns a 27-minute cellular download into 5 minutes and saves about 80% of the egress bill.
- **The storm, not the average, sizes the connection tier.** Accepting new TLS connections costs CPU (a full handshake is a public-key operation); 10 million devices at 150,000 per second is over a minute even when perfectly spread, and it's far worse when they all try in the same second.
- **Wave sizes come from statistics:** to see a 0.5% failure rate with about 10 failures you need about 2,000 devices in the wave; for 0.05%, 20,000. A wave that is too small finds only loud failures.

## 5. Step 3: the API
```text
Device side (MQTT topics; the device subscribes to its own topics only)
  $things/{id}/shadow/update            device -> server  {"reported": {"fw": 2, "slot": "B"}, "seq": 17}
  $things/{id}/shadow/update/delta      server -> device  {"desired": {"fw": 2}, "version": 5}       (QoS 1, persistent session)
  $things/{id}/jobs/notify              server -> device  {"job": "ota-2026-12", "manifestUrl": "..."}
  $things/{id}/telemetry                device -> server  {"t": ..., "temp": 21.5}                   (QoS 0 is fine)

Download (HTTPS from a CDN)
  GET /fw/2/manifest.json                -> {version, size, sha256, chunks: [sha256...], hwRevs, minBootloader, signature}
  GET /fw/2/image.bin  Range: bytes=262144-524287    -> one 256 KB chunk

Operator side (REST)
  POST /releases                         {version, imageUrl, manifest, signature}
  POST /rollouts                         {release, target: {model, hwRev, region}, waves: [1,5,25,100], gate: {maxFailure: 2%, minReports: 5, silentAfterInstall: 30m}}
  POST /rollouts/{id}:pause | :resume | :rollback
  GET  /rollouts/{id}                    -> {wave, asked, downloading, succeeded, failed, silent}
  GET  /devices/{id}/shadow              -> {desired, reported, version, lastSeen}
```
- **The device report carries its own sequence number** so the server can drop repeats (QoS 1 delivers at least once).
- **The delta carries the shadow version** so the device can ignore a late, older delta.
- **The manifest is signed** with a key the device trusts (in its bootloader or secure element); the CDN is untrusted.

## 6. Step 4: the data model
```text
devices           (device_id PK, model, hw_rev, region, cert_fingerprint, created_at)
shadows           (device_id PK, desired JSON, reported JSON, version BIGINT, last_report_seq BIGINT, last_seen TIMESTAMP)
releases          (version PK, image_url, size, sha256, chunk_hashes, signature, hw_revs, min_bootloader)
rollouts          (rollout_id PK, release, target_filter, waves, gate, state: RUNNING|PAUSED|HALTED|DONE, current_wave, wave_started_at)
rollout_devices   (rollout_id, device_id, wave, state: ASKED|DOWNLOADING|INSTALLED|FAILED|SILENT, updated_at)   PK (rollout_id, device_id)
telemetry         time-series store, partitioned by (device_id, day)
```
- **Shadows are small and hot:** a key-value store (DynamoDB, Cassandra, Redis with persistence) keyed by device id. Every update is a compare-and-set on `version`.
- **`last_report_seq`** is one number per device that makes repeated reports harmless.
- **Wave membership is computed, not stored first:** `hash(device_id, rollout_id) mod 10,000 < wave% × 100`. Deterministic, so a device asking twice gets the same answer; `rollout_devices` records what actually happened.
- **The device keeps its own small state** in flash: active slot, trial flag, the highest firmware version it ever booted (anti-rollback), the last shadow version applied, its report sequence number, and the download progress (version + chunks done).

## 7. Step 5: the high-level design
```text
 devices ──TLS/MQTT──► load balancer ──► broker nodes (connections, sessions, QoS 1 queues)
    │                                         │ rules: route by topic
    │                                         ├──► shadow service ──► shadow store (KV, CAS on version)
    │                                         ├──► telemetry pipeline ──► stream ──► time-series DB
    │                                         └──► jobs / rollout controller ──► rollout DB
    │                                                     │ every minute: count reports, check the gate,
    │                                                     │ open the next wave or halt
    └──HTTPS range requests──► CDN ──► object storage (images, manifests)
```
**One update, step by step:**
1. The operator uploads image 2 and its signed manifest; creates a rollout for model X, waves 1/5/25/100%.
2. The controller selects wave 1 (hash bucket < 100 of 10,000) and sets `desired.fw = 2` in each shadow (version + 1). The shadow service publishes a delta (QoS 1) to each device; offline devices get it from their persistent session when they connect.
3. The device checks the delta's version (newer than the last it applied?), fetches the manifest, checks its signature and hardware revision, and downloads the image in 256 KB chunks with range requests, verifying each chunk's SHA-256 and saving progress, so a drop costs one chunk, not the whole image.
4. With all chunks verified (and the whole-image hash), it writes the image into the inactive slot, marks it "trial", and reboots into it.
5. The new firmware runs its self-test (it connects to the broker, its sensors respond) and **confirms** itself; if it crashes or doesn't confirm, the bootloader returns to the old slot on the next boot.
6. The device reports `{fw: 2}` or `{fw: 1, failed: 2}` with its next sequence number, retrying until acknowledged.
7. The controller counts successes, failures and **silences** (devices that started installing and haven't reported within 30 minutes). If the failure rate passes the gate, it halts and sets `desired.fw = 1` for devices that haven't installed yet; otherwise, after the soak time and enough reports, it opens the next wave.

## 8. Deep dive: shadows, QoS 1 and idempotency
> **In one line:** every message can arrive twice or late, so every message carries a number, and every receiver keeps the highest number it has applied.
>
> **Picture:** numbered pages of a letter: a duplicate page 5 is thrown away, and a page 3 arriving after page 5 doesn't overwrite it.

**Server to device (desired state):**
- The shadow version increases on every desired change. The delta carries it. The device applies a delta only if its version is greater than the last one it applied, and stores that number.
- Why it matters: in the simulation's bad-build world, 45 old deltas arrived after a newer one (a "please install 2" arriving after the "cancel, stay on 1"). With the version check they were ignored. With the planted bug `STALE_DESIRED_APPLIED`, 7 devices went back to downloading firmware 2 after the cancel, and ended running something the server no longer wanted.
- On reconnect, the device can also simply **ask for the whole shadow** (AWS IoT's `get`, Azure's twin read), which fixes anything a lost delta would have missed. Deltas are an optimisation; the shadow is the truth.

**Device to server (reported state):**
- The device numbers its reports and **keeps the current one until it's acknowledged**, resending it on every connection. The server keeps `last_report_seq` per device and ignores anything not newer.
- QoS 1 duplicates are normal, not rare: if the `PUBACK` is lost, the device must resend, and the server sees the same report twice. In the simulation the server ignored 107 to 111 repeats per healthy world. Without the check (`DUP_REPORT_COUNTED`), it counted 2,107 to 2,111 successes for 2,000 devices, which would also distort the health gate.
- The planted bug `REPORT_LOST_ON_OFFLINE` (send once, never retry) left 96 to 115 shadows per world saying firmware 1 while the device ran 2: an operator would see a stuck rollout and the gate would be blind.

**Why not QoS 2 (exactly once)?** It costs two more packets and state per message, per device, at the broker, and it only covers one hop (device to broker). The effect you want is "applied once", and a sequence number gives you that end to end for the price of 8 bytes.

**Desired vs reported is the key idea:** the server never assumes a command worked. It writes what it wants, waits for the device to say what it has, and the difference (the delta) is the to-do list. A device offline for a month comes back, sees the delta, and catches up, the same pattern as Day 102's offline-first sync.

## 9. The simulation: a rollout through lost messages, flaky links, a bad build and a reconnect storm
> **In one line:** roll firmware 2 to 2,000 misbehaving devices in 4 worlds, let them settle, check every device against definitions, then plant 10 realistic bugs and check that each breaks something.
>
> **Picture:** the permission-slip experiment run with a class that loses slips, brings duplicates, has children off sick, and one batch of slips with a mistake in it.

```java
import java.util.*;

// FleetSim: a device fleet receiving an over-the-air firmware update through device shadows, health-gated waves,
// resumable chunked downloads with per-chunk hashes, and A/B slots; plus a reconnect storm after a broker restart.
// Every world ends with a settle period where all devices are online; the checks compare the result with definitions.
public class FleetSim {
    static final int D = 2000, TICKS = 4320, SETTLE = 3600, CHUNKS = 128, START = 60;   // 1 tick = 1 minute; 3 days; the last 12 h everyone is online
    static final double[] WAVES = {0.01, 0.05, 0.25, 1.0};
    static final double GATE = 0.02; static final int GATE_MIN = 5, SOAK = 120, WAVE_TIMEOUT = 480;
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    record World(String name, long seed, int badRev, double failP, double corrupt, double dup, double stale, double flaky, double absent) {}

    static final class Dev {
        int id, rev, rank, bw, type;            // type 0 always on, 1 daily, 2 flaky, 3 absent until the settle
        boolean online, bricked, rebootPending;
        int running = 1, slotOther = 0, badLocal = 0;     // badLocal: a version this device failed to boot
        int lastVer = 0, wantFw = 1;                       // newest shadow version applied, and the firmware it asked for
        int dlFw = 0, chunksDone = 0; BitSet fetched = new BitSet(CHUNKS); boolean corruptInImage; boolean wasOffline;
        int seq = 0, pendSeq = 0, pendFw = 0; boolean pendFailed, pendSent;
        ArrayDeque<int[]> inbox = new ArrayDeque<>(); List<int[]> history = new ArrayList<>();
        long bytes = 0; int refetched = 0, corruptions = 0, installs = 0, bootFails = 0, okBoots = 0, bootedBad = 0, waveGot = -1;
    }

    static final class Server {
        int[] desired = new int[D], ver = new int[D], reported = new int[D], lastSeq = new int[D];
        int wave = -1, waveStart = 0, assigned = 0, successes = 0, failures = 0, halted = -1;
        int[] waveTick = new int[WAVES.length]; long dupReports = 0;
        Server() { Arrays.fill(desired, 1); Arrays.fill(reported, 1); Arrays.fill(waveTick, -1); }
    }

    static int target(int w, int assignedSoFar) {                            // how many devices (by rank) wave w covers in total
        if (bug("WAVE_OF_REMAINING")) return assignedSoFar + (int) Math.ceil(WAVES[w] * (D - assignedSoFar));
        return (int) Math.ceil(WAVES[w] * D);
    }
    static double frac(long x) { x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; return (x >>> 11) / (double) (1L << 53); }

    static final class Result { String w; int halted, onV2, onV1, bricked, mismatchDesired, mismatchReported, refetchedTwice, badWave, failMismatch, exposed, exposedCap, stalesRejected, dupsRejected, corruptions; long bytes; int[] waveTick; int failures, trueFailures, successes, trueSuccesses; long dupReports; }

    static Result run(World W, StringBuilder dump) {
        Random r = new Random(W.seed()); Dev[] dv = new Dev[D]; Server s = new Server();
        Integer[] order = new Integer[D];
        for (int i = 0; i < D; i++) {
            Dev d = new Dev(); d.id = i; d.rev = r.nextInt(10) < 4 ? 0 : r.nextInt(10) < 5 ? 1 : 2; d.bw = 1 + r.nextInt(6);
            double u = r.nextDouble(); d.type = u < W.absent() ? 3 : u < W.absent() + W.flaky() ? 2 : r.nextBoolean() ? 0 : 1;
            d.online = d.type == 0; dv[i] = d; order[i] = i;
        }
        long[] key = new long[D]; for (int i = 0; i < D; i++) key[i] = (long) (frac(W.seed() * 1_000_003L + i) * (1L << 40));   // rollout order: a stable hash of the device id
        Arrays.sort(order, Comparator.comparingLong(i -> key[i])); for (int k = 0; k < D; k++) dv[order[k]].rank = k;
        int stales = 0, dups = 0;
        for (int t = 0; t < TICKS; t++) {
            boolean settle = t >= SETTLE;
            // 1. the rollout controller
            if (t == START) { s.wave = 0; s.waveStart = t; s.waveTick[0] = t; assign(s, dv, 0); }
            if (s.wave >= 0 && s.halted < 0) {
                int rep = s.successes + s.failures;
                if (!bug("NO_HEALTH_GATE") && rep >= GATE_MIN && s.failures > GATE * rep) {
                    s.halted = t;
                    for (Dev d : dv) if (s.desired[d.id] == 2 && s.reported[d.id] != 2) send(s, d, 1);   // cancel where it isn't installed yet
                } else if (s.wave < WAVES.length - 1) {
                    int inWave = 0, done = 0;
                    for (Dev d : dv) if (d.waveGot == s.wave) { inWave++; if (s.reported[d.id] == 2 || reportedFail(s, d)) done++; }
                    if (t - s.waveStart >= SOAK && (done >= 0.9 * inWave || t - s.waveStart >= WAVE_TIMEOUT)) { s.wave++; s.waveStart = t; s.waveTick[s.wave] = t; assign(s, dv, s.wave); }
                }
            }
            // 2. devices
            for (Dev d : dv) {
                if (d.bricked) continue;
                boolean was = d.online;
                if (settle) d.online = true;
                else if (d.type == 1) d.online = (t / 60 + d.id) % 24 < 8;                  // online 8 hours a day, staggered
                else if (d.type == 2) { if (r.nextDouble() < 0.05) d.online = !d.online; }
                else if (d.type == 3) d.online = false;
                if (!d.online) { if (d.dlFw != 0) d.wasOffline = true; continue; }
                if (d.rebootPending) { boot(d, W, s); continue; }                      // this minute is the reboot
                // receive queued shadow deltas (QoS 1: may arrive twice; an old one may be redelivered)
                List<int[]> got = new ArrayList<>();
                while (!d.inbox.isEmpty()) { int[] m = d.inbox.poll(); got.add(m); if (r.nextDouble() < W.dup()) got.add(m); }
                if (!d.history.isEmpty() && r.nextDouble() < W.stale()) got.add(d.history.get(r.nextInt(d.history.size())));   // a delayed copy of an earlier delta (another broker node, a retry)
                d.history.addAll(got);
                for (int[] m : got) {
                    if (m[1] <= d.lastVer && !bug("STALE_DESIRED_APPLIED")) { if (m[1] == d.lastVer) dups++; else stales++; continue; }
                    d.lastVer = Math.max(d.lastVer, m[1]); if (bug("STALE_DESIRED_APPLIED")) d.lastVer = m[1];
                    d.wantFw = m[0];
                }
                // the pending report (retried until the server has it)
                if (d.pendSeq > 0 && !(d.pendSent && bug("REPORT_LOST_ON_OFFLINE"))) {   // the bug: fire and forget, never retried
                    double u = r.nextDouble();                                           // QoS 1: the publish may be lost (u < 0.05), or arrive with its ack lost (u < 0.10)
                    if (u >= 0.05) receive(s, d, d.pendSeq, d.pendFw, d.pendFailed);
                    if (u >= 0.10) d.pendSeq = 0;                                        // acked; otherwise send the same seq again next minute
                    d.pendSent = true;
                }
                // download / install
                int want = d.wantFw;
                if (want == d.running || want == d.badLocal) { d.dlFw = 0; d.chunksDone = 0; d.fetched.clear(); continue; }
                if (d.dlFw != want) { d.dlFw = want; d.chunksDone = 0; d.fetched.clear(); d.corruptInImage = false; d.wasOffline = false; }
                if (d.wasOffline && bug("RESUME_FROM_ZERO")) { d.chunksDone = 0; d.corruptInImage = false; }
                d.wasOffline = false;
                for (int k = 0; k < d.bw && d.chunksDone < CHUNKS; k++) {
                    int c = d.chunksDone; d.bytes += 256 * 1024;
                    if (d.fetched.get(c)) d.refetched++;
                    boolean bad = r.nextDouble() < W.corrupt();
                    if (bad) { d.corruptions++; if (!bug("NO_CHUNK_HASH")) continue; d.corruptInImage = true; }   // the chunk's SHA-256 doesn't match the manifest: fetch it again
                    d.fetched.set(c); d.chunksDone++;
                }
                if (d.chunksDone == CHUNKS) {
                    if (d.corruptInImage) { d.chunksDone = 0; d.corruptInImage = false; continue; }   // the whole-image hash fails: start again
                    d.slotOther = want; d.rebootPending = true; d.installs++; d.dlFw = 0; d.chunksDone = 0; d.fetched.clear();
                }
            }
        }
        // checks against definitions
        Result R = new Result(); R.w = W.name(); R.halted = s.halted; R.waveTick = s.waveTick; R.failures = s.failures; R.successes = s.successes; R.dupReports = s.dupReports; R.stalesRejected = stales; R.dupsRejected = dups;
        int need2 = target(0, 0); boolean badWorld = W.badRev() >= 0;
        for (Dev d : dv) {
            if (d.running == 2) R.onV2++; else R.onV1++;
            if (d.bricked) R.bricked++;
            if (s.desired[d.id] != d.running) R.mismatchDesired++;
            if (s.reported[d.id] != d.running) R.mismatchReported++;
            R.refetchedTwice += d.refetched; R.bytes += d.bytes; R.corruptions += d.corruptions; R.trueFailures += d.bootFails; R.trueSuccesses += d.okBoots;
            if (d.waveGot >= 0 && d.rank >= (int) Math.ceil(WAVES[d.waveGot] * D)) R.badWave++;
            if (d.bootedBad > 0) R.exposed++;
            if (dump != null) dump.append(String.format("D %s %d %d %d %d %d %d %d %d %d %d %d%n", W.name(), d.id, d.rev, d.rank, d.waveGot, d.running, s.desired[d.id], s.reported[d.id], d.bootFails, d.bricked ? 1 : 0, d.bytes / (256 * 1024), d.corruptions));
        }
        if (s.failures != R.trueFailures) R.failMismatch = Math.abs(s.failures - R.trueFailures);
        int lastWave = 0; for (int w = 0; w < WAVES.length; w++) if (s.waveTick[w] >= 0 && (s.halted < 0 || s.waveTick[w] <= s.halted)) lastWave = w;
        R.exposedCap = badWorld ? (int) Math.ceil(WAVES[Math.min(1, WAVES.length - 1)] * D) : D;   // with a bad build, the gate must stop it within the first two waves
        if (dump != null) dump.append(String.format("W %s halted %d waves %s failures %d successes %d%n", W.name(), s.halted, Arrays.toString(s.waveTick).replace(" ", ""), s.failures, s.successes));
        return R;
    }
    static boolean reportedFail(Server s, Dev d) { return s.desired[d.id] == 1 && d.waveGot >= 0 && s.reported[d.id] == 1 && d.bootFails > 0 && s.lastSeq[d.id] > 0; }
    static void assign(Server s, Dev[] dv, int w) {
        int upTo = target(w, s.assigned);
        for (Dev d : dv) if (d.rank < upTo && d.waveGot < 0 && !d.bricked) { d.waveGot = w; send(s, d, 2); }
        s.assigned = Math.max(s.assigned, upTo);
    }
    static void send(Server s, Dev d, int fw) { s.desired[d.id] = fw; s.ver[d.id]++; d.inbox.add(new int[]{fw, s.ver[d.id]}); }
    static void receive(Server s, Dev d, int seq, int fw, boolean failed) {
        if (seq <= s.lastSeq[d.id] && !bug("DUP_REPORT_COUNTED")) { s.dupReports++; return; }
        boolean fresh = seq > s.lastSeq[d.id] || bug("DUP_REPORT_COUNTED");   // the bug: no de-duplication by sequence number
        s.lastSeq[d.id] = Math.max(s.lastSeq[d.id], seq); s.reported[d.id] = fw;
        if (failed) { s.failures++; if (fresh && s.desired[d.id] != 1) send(s, d, 1); }        // stop asking this device for the version it can't boot
        else if (fw == 2 && fresh) s.successes++;
    }
    static void boot(Dev d, World W, Server s) {
        d.rebootPending = false; int fw = d.slotOther;
        boolean fails = W.badRev() == d.rev && fw == 2 && frac(d.id * 7919L + W.seed()) < W.failP();
        if (fails) d.bootedBad++;
        if (!fails) { d.slotOther = d.running; d.running = fw; if (fw == 2) d.okBoots++; report(d, fw, false); return; }
        d.bootFails++;
        if (bug("SINGLE_SLOT")) { d.bricked = true; d.online = false; return; }       // nothing to fall back to
        d.badLocal = fw;                                                                // the bootloader returns to the old slot and remembers the failure
        report(d, bug("ROLLBACK_REPORTS_NEW") ? fw : d.running, true);
    }
    static void report(Dev d, int fw, boolean failed) { d.seq++; d.pendSeq = d.seq; d.pendFw = fw; d.pendFailed = failed; d.pendSent = false; }

    // the reconnect storm: D devices lose the broker at once; it accepts CAP connections per second
    static int[] storm(long seed, StringBuilder dump) {
        final int CAP = 50; final double WINDOW = 30, BASE = 2, MAXW = 60;
        Random r = new Random(seed); PriorityQueue<double[]> q = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Double.compare(x[0], y[0]) : Double.compare(x[1], y[1]));
        int[] tries = new int[D];
        for (int i = 0; i < D; i++) q.add(new double[]{bug("NO_JITTER") ? 0 : r.nextDouble() * WINDOW, i});
        TreeMap<Integer, Integer> perSec = new TreeMap<>(), acceptedPerSec = new TreeMap<>(); int connected = 0, attempts = 0; double last = 0;
        while (!q.isEmpty()) {
            double[] e = q.poll(); int sec = (int) e[0], dev = (int) e[1]; attempts++; tries[dev]++;
            perSec.merge(sec, 1, Integer::sum);
            if (dump != null) dump.append(String.format("S %d %d %.9f%n", dev, tries[dev], e[0]));
            if (acceptedPerSec.getOrDefault(sec, 0) < CAP) { acceptedPerSec.merge(sec, 1, Integer::sum); connected++; last = e[0]; continue; }
            double cap = Math.min(MAXW, BASE * Math.pow(2, tries[dev] - 1));
            q.add(new double[]{e[0] + (bug("NO_JITTER") ? cap : r.nextDouble() * cap), dev});   // full jitter: wait uniformly in [0, cap)
        }
        int peak = perSec.values().stream().max(Integer::compare).orElse(0);
        return new int[]{connected, attempts, peak, (int) Math.ceil(last)};
    }

    static final World[] WORLDS = {
        new World("good", 103_1, -1, 0, 0.002, 0.05, 0.002, 0.3, 0.0),
        new World("badC", 103_2, 2, 0.9, 0.002, 0.3, 0.002, 0.3, 0.0),
        new World("flaky", 103_3, -1, 0, 0.03, 0.10, 0.005, 0.6, 0.0),
        new World("away", 103_4, -1, 0, 0.005, 0.05, 0.002, 0.2, 0.25)};

    static List<String> violations(Result R, World W) {
        List<String> v = new ArrayList<>();
        if (R.bricked > 0) v.add("bricked " + R.bricked);
        if (R.mismatchDesired > 0) v.add("running != desired " + R.mismatchDesired);
        if (R.mismatchReported > 0) v.add("reported != running " + R.mismatchReported);
        if (R.refetchedTwice > 0) v.add("chunks fetched twice " + R.refetchedTwice);
        if (R.badWave > 0) v.add("outside its wave " + R.badWave);
        if (R.failMismatch > 0) v.add("failure count off by " + R.failMismatch);
        if (R.successes != R.trueSuccesses) v.add("success count " + R.successes + " vs " + R.trueSuccesses);
        if (W.badRev() >= 0 && (R.halted < 0 || R.exposed > R.exposedCap)) v.add("bad build not stopped: exposed " + R.exposed);
        if (W.badRev() < 0 && R.halted >= 0) v.add("good build halted");
        return v;
    }
    static String hm(int t) { return t < 0 ? "-" : String.format("%dh%02d", t / 60, t % 60); }

    public static void main(String[] a) {
        if (a.length > 0 && a[0].equals("dump")) { BUG = a.length > 1 ? a[1] : ""; StringBuilder sb = new StringBuilder(); for (World w : WORLDS) run(w, sb); storm(1039, sb); System.out.print(sb); return; }
        System.out.println("== 4 worlds: " + D + " devices, 3 days (1 tick = 1 minute, everyone online for the last 12 h), firmware 1 -> 2 (32 MB = 128 chunks) ==");
        for (World w : WORLDS) {
            Result R = run(w, null); List<String> v = violations(R, w);
            System.out.printf("  %-5s waves at %s, halted %s; on v2 %d, on v1 %d; boot failures %d (server counted %d), successes %d (server counted %d), devices that booted the bad build %d%n",
                w.name(), Arrays.stream(R.waveTick).mapToObj(FleetSim::hm).toList(), hm(R.halted), R.onV2, R.onV1, R.trueFailures, R.failures, R.trueSuccesses, R.successes, R.exposed);
            System.out.printf("        %,d MB downloaded (%.1f MB per device), %d corrupt chunks refetched; device ignored %d duplicate and %d stale deltas, server ignored %d repeated reports; checks: %s%n",
                R.bytes / (1 << 20), R.bytes / (1024.0 * 1024) / D, R.corruptions, R.dupsRejected, R.stalesRejected, R.dupReports, v.isEmpty() ? "all pass" : v);
        }
        int[] st = storm(1039, null);
        System.out.printf("== reconnect storm: %d devices, broker accepts 50/s, first try in [0, 30 s), full-jitter backoff 2 s doubling to 60 s ==%n  connected %d, attempts %d, peak %d attempts in one second, all back after %d s%n", D, st[0], st[1], st[2], st[3]);
        String[] bugs = {"NO_HEALTH_GATE", "WAVE_OF_REMAINING", "DUP_REPORT_COUNTED", "STALE_DESIRED_APPLIED", "RESUME_FROM_ZERO", "NO_CHUNK_HASH", "SINGLE_SLOT", "ROLLBACK_REPORTS_NEW", "REPORT_LOST_ON_OFFLINE", "NO_JITTER"};
        System.out.println("== planted bugs (each must break a check in at least one world) ==");
        int caught = 0;
        for (String b : bugs) {
            BUG = b; StringBuilder line = new StringBuilder(); int worlds = 0;
            for (World w : WORLDS) { List<String> v = violations(run(w, null), w); if (!v.isEmpty()) { worlds++; line.append(" ").append(w.name()).append(": ").append(v.get(0)).append(";"); } }
            int[] st2 = storm(1039, null); if (st2[2] > D / 4) { worlds++; line.append(" storm: peak ").append(st2[2]).append(" attempts/s;"); }
            if (worlds > 0) caught++;
            System.out.printf("  %-22s%s%n", b, worlds == 0 ? " NOT CAUGHT" : line.toString());
        }
        BUG = ""; System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 4 worlds: 2000 devices, 3 days (1 tick = 1 minute, everyone online for the last 12 h), firmware 1 -> 2 (32 MB = 128 chunks) ==
  good  waves at [1h00, 9h00, 17h00, 25h00], halted -; on v2 2000, on v1 0; boot failures 0 (server counted 0), successes 2000 (server counted 2000), devices that booted the bad build 0
        64,121 MB downloaded (32.1 MB per device), 484 corrupt chunks refetched; device ignored 8458 duplicate and 0 stale deltas, server ignored 110 repeated reports; checks: all pass
  badC  waves at [1h00, -, -, -], halted 2h06; on v2 3, on v1 1997; boot failures 3 (server counted 3), successes 3 (server counted 3), devices that booted the bad build 3
        299 MB downloaded (0.1 MB per device), 1 corrupt chunks refetched; device ignored 65 duplicate and 45 stale deltas, server ignored 0 repeated reports; checks: all pass
  flaky waves at [1h00, 9h00, 14h01, 20h25], halted -; on v2 2000, on v1 0; boot failures 0 (server counted 0), successes 2000 (server counted 2000), devices that booted the bad build 0
        65,987 MB downloaded (33.0 MB per device), 7949 corrupt chunks refetched; device ignored 21325 duplicate and 0 stale deltas, server ignored 111 repeated reports; checks: all pass
  away  waves at [1h00, 9h00, 17h00, 25h00], halted -; on v2 2000, on v1 0; boot failures 0 (server counted 0), successes 2000 (server counted 2000), devices that booted the bad build 0
        64,317 MB downloaded (32.2 MB per device), 1270 corrupt chunks refetched; device ignored 7313 duplicate and 0 stale deltas, server ignored 107 repeated reports; checks: all pass
== reconnect storm: 2000 devices, broker accepts 50/s, first try in [0, 30 s), full-jitter backoff 2 s doubling to 60 s ==
  connected 2000, attempts 5148, peak 209 attempts in one second, all back after 91 s
== planted bugs (each must break a check in at least one world) ==
  NO_HEALTH_GATE         badC: bad build not stopped: exposed 547;
  WAVE_OF_REMAINING      good: outside its wave 109; flaky: outside its wave 109; away: outside its wave 109;
  DUP_REPORT_COUNTED     good: success count 2110 vs 2000; flaky: success count 2111 vs 2000; away: success count 2107 vs 2000;
  STALE_DESIRED_APPLIED  badC: running != desired 7;
  RESUME_FROM_ZERO       good: chunks fetched twice 274447; badC: chunks fetched twice 263; flaky: chunks fetched twice 578905; away: chunks fetched twice 173740;
  NO_CHUNK_HASH          good: chunks fetched twice 73472; flaky: running != desired 842; away: running != desired 1;
  SINGLE_SLOT            badC: bricked 547;
  ROLLBACK_REPORTS_NEW   badC: reported != running 3;
  REPORT_LOST_ON_OFFLINE good: reported != running 96; badC: failure count off by 1; flaky: reported != running 115; away: reported != running 110;
  NO_JITTER              storm: peak 2000 attempts/s;
  10/10 planted bugs caught
```

**The independent check (`xcheck.py`, Python, from the dump):**
```text
Python 3.13.5
correct                8000 end states, 5148 storm attempts (peak 209/s): no violations
NO_HEALTH_GATE         8000 end states, 5148 storm attempts (peak 209/s): badC bad build not stopped 1
WAVE_OF_REMAINING      8000 end states, 5148 storm attempts (peak 209/s): away outside its wave 109; flaky outside its wave 109; good outside its wave 109
DUP_REPORT_COUNTED     8000 end states, 5148 storm attempts (peak 209/s): away server success count 1; flaky server success count 1; good server success count 1
STALE_DESIRED_APPLIED  8000 end states, 5148 storm attempts (peak 209/s): badC running != desired 7
RESUME_FROM_ZERO       8000 end states, 5148 storm attempts (peak 209/s): away chunks != 128 + corrupt refetches 340; flaky chunks != 128 + corrupt refetches 1056; good chunks != 128 + corrupt refetches 515
NO_CHUNK_HASH          8000 end states, 5148 storm attempts (peak 209/s): away chunks != 128 + corrupt refetches 914; away running != desired 1; flaky chunks != 128 + corrupt refetches 1963; flaky reported != running 1; flaky running != desired 842; flaky server success count 1; good chunks != 128 + corrupt refetches 449
SINGLE_SLOT            8000 end states, 5148 storm attempts (peak 209/s): badC bad build not stopped 1; badC bricked 547; badC running != desired 547; badC server failure count 1
ROLLBACK_REPORTS_NEW   8000 end states, 5148 storm attempts (peak 209/s): badC reported != running 3
REPORT_LOST_ON_OFFLINE 8000 end states, 5148 storm attempts (peak 209/s): away reported != running 110; away server success count 1; badC server failure count 1; flaky reported != running 115; flaky server success count 1; good reported != running 96; good server success count 1
NO_JITTER              8000 end states, 41000 storm attempts (peak 2000/s): storm peak 1
```

**Reading the output:**
- **Correct version, healthy worlds:** all 2,000 devices end on firmware 2 in the good, flaky and away worlds, with every shadow agreeing. Waves opened at 1 h, 9 h, 17 h and 25 h: each waited the full 8 hours because devices online 8 hours a day can't all report sooner. In the flaky world the waves opened faster (14 h 01 and 20 h 25) because more devices were online at random times. That's the real trade-off: **a gate that waits for most of a wave to report is slow when devices are rarely online.**
- **Corrupted chunks cost one chunk each:** 7,949 corrupt chunks in the flaky world (3% of chunks) cost 7,949 × 256 KB; total downloads were 33.0 MB per device for a 32 MB image. The Python byte accounting confirms every device downloaded exactly 128 chunks plus one per corruption.
- **The bad build was stopped after 3 failures:** the gate needs at least 5 reports and fails at more than 2% failures; it halted at 2 h 06, inside wave 1 (20 devices). 3 devices booted the bad build, all rolled back by their bootloaders, and the other 1,997 devices never downloaded it (299 MB in total instead of about 64 GB).
- **The storm:** with a random first try in [0, 30 s) and full-jitter backoff, 2,000 devices took 5,148 attempts and were all back after 91 s; the busiest second had 209 attempts against a capacity of 50. Without jitter (`NO_JITTER`), all 2,000 tried in the same second, again and again: 41,000 attempts.
- **Each bug fails, and how it fails is informative:**
  - `NO_HEALTH_GATE`: the bad build reached 547 devices instead of 3.
  - `WAVE_OF_REMAINING`: each wave took its percentage of the devices not yet asked instead of the whole fleet, so 109 devices got the update a wave early. Small, but in a real rollout that's the 5% wave silently being 6%.
  - `DUP_REPORT_COUNTED`: 2,107 to 2,111 successes counted for 2,000 devices.
  - `STALE_DESIRED_APPLIED`: 7 devices acted on an old delta after a cancel; only the bad-build world has devices with two deltas, so only it caught this.
  - `RESUME_FROM_ZERO`: every drop restarted the download: 173,740 to 578,905 chunks downloaded twice in each healthy world, several times the useful data on flaky links.
  - `NO_CHUNK_HASH`: with only the whole-image hash, any corrupted chunk throws away all 32 MB. At 3% corruption per chunk almost no download ever verifies (1 − 0.97^128 ≈ 98% of attempts fail): 842 devices in the flaky world never finished.
  - `SINGLE_SLOT`: no slot to fall back to: 547 devices bricked. And look at the Python check: it also flags **"bad build not stopped"**, because bricked devices never report, so the failure count stayed at 0 and the gate never fired. **Silence must count as failure.**
  - `ROLLBACK_REPORTS_NEW`: the device rolled back but reported the new version; the shadow lied for those 3 devices.
  - `REPORT_LOST_ON_OFFLINE`: reports sent once and never retried: 96 to 115 wrong shadows per world.
  - `NO_JITTER`: the storm: 2,000 attempts in one second instead of at most 209.
- **Two lessons from the bug list:** the dangerous failures are quiet ones (a dead device and a lost report both look like "nothing happened"), and half the bugs only appear on paths that happy-path testing never reaches (a second delta, a corrupted chunk, a dropped connection mid-download).

## 10. Deep dive: safe rollouts: waves, gates, A/B slots and signatures
> **In one line:** limit how many devices can be hurt (waves), notice quickly (gates, including silence), make every failure reversible on the device itself (A/B slots and a trial boot), and only ever install what you signed.
>
> **Picture:** testing a new recipe on one table, then a few, before the whole restaurant; with the old recipe kept ready in case.

**Waves:**
- Pick members by a **stable hash** of (device id, rollout id), not at random each time: a device asking twice gets the same answer, and the 5% wave contains the 1% wave. Measured below: bucketing 10 million ids takes 29.9–31.4 ms; sorting them by hash to get exactly 1% takes 849–954 ms.
- **Wave 1 should cover every hardware revision and region**, or a failure on a rare revision waits until the 100% wave. Stratify: 1% of each (model, hw_rev) group.
- Soak time matters as much as size: some failures appear after hours (a memory leak, a battery drain, a crash at midnight). Gate on a minimum time **and** a minimum number of reports.

**Gates:**
- Failure rate over reports, with a minimum count (5 here) so one early failure doesn't halt everything and one success doesn't open the next wave.
- **Silence:** a device that started installing and hasn't reported within N minutes is counted as failed. The `SINGLE_SLOT` bug showed why: dead devices don't send errors.
- Business signals too: crash reports, reconnect rates, battery drain, support tickets from the wave's devices.
- **Halt means:** stop opening waves, set desired back to the old version for devices that haven't installed (a cancel), and alert a human. Devices that installed successfully can stay; rolling them back is a separate decision.

**On the device:**
- **A/B slots:** download and install into the inactive slot while the device keeps working; reboot once into the new slot on trial; the new firmware must confirm itself (connect, self-test) or the bootloader returns to the old slot. Android's A/B "seamless" updates, Mender and RAUC work this way, as I know them. Cost: twice the flash for firmware.
- **Without A/B** (small microcontrollers): keep a minimal recovery image that can download again, or copy the old image aside first. Never overwrite the only bootable copy in place.
- **Verify before installing:** per-chunk SHA-256 from the manifest during download, whole-image SHA-256 at the end, and the manifest's signature (Ed25519 or ECDSA) with a public key in the bootloader. The CDN, the network and the broker are all untrusted; the signature is the only thing that is.
- **Anti-rollback:** store the highest security version booted in a monotonic counter (an eFuse or secure element), and refuse to boot older images signed before a vulnerability fix.
- **Preconditions:** battery above a threshold (or on mains), enough free space, the car parked: a power loss mid-install is safe with A/B, but it still wastes a download.

## 11. Deep dive: the costs, timed
> **In one line:** verifying an image is about 20 ms per 32 MB with SHA instructions, chunked or not; a versioned shadow update through `ConcurrentHashMap.compute` runs at tens of millions per second; choosing wave members by hash bucket is about 30 times cheaper than sorting.

```java
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// FleetBench: what the OTA path costs on the server and device side, timed on this machine.
public class FleetBench {
    static volatile long sink;
    static double best(int reps, Runnable r) { double b = Double.MAX_VALUE; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    record Shadow(int desired, int reported, long version) {}
    public static void main(String[] a) throws Exception {
        byte[] img = new byte[32 << 20]; new Random(1).nextBytes(img);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        System.out.println("== 1. verifying a 32 MB image (best of 5 after 3 warm-ups) ==");
        Runnable whole = () -> { md.reset(); md.update(img); sink += md.digest()[0]; };
        Runnable chunks = () -> { for (int off = 0; off < img.length; off += 256 << 10) { md.reset(); md.update(img, off, 256 << 10); sink += md.digest()[0]; } };
        best(3, whole); best(3, chunks);
        double w = best(5, whole), c = best(5, chunks);
        System.out.printf("  one SHA-256 over the image        %6.1f ms (%,d MB/s)%n", w, Math.round(32 / (w / 1000)));
        System.out.printf("  128 per-chunk SHA-256s (256 KB)   %6.1f ms (%,d MB/s): about the same work, and lets a device refetch 256 KB instead of 32 MB%n", c, Math.round(32 / (c / 1000)));
        System.out.println("== 2. shadow updates from 8 threads, 1,000,000 devices, 4,000,000 updates (best of 5) ==");
        int DEV = 1_000_000, OPS = 4_000_000, TH = 8;
        ExecutorService ex = Executors.newFixedThreadPool(TH);
        ConcurrentHashMap<Integer, Shadow> chm = new ConcurrentHashMap<>(); HashMap<Integer, Shadow> hm = new HashMap<>();
        for (int i = 0; i < DEV; i++) { chm.put(i, new Shadow(1, 1, 0)); hm.put(i, new Shadow(1, 1, 0)); }
        Callable<double[]> runChm = () -> timeThreads(ex, TH, OPS, (r, k) -> {
            int dev = r.nextInt(DEV); boolean stale = r.nextInt(8) == 0;                 // 1 in 8 reports is a repeat of the last one
            chm.compute(dev, (key, s) -> { long seq = stale ? s.version() : s.version() + 1; return seq > s.version() ? new Shadow(s.desired(), 2, seq) : s; });
        });
        Object lock = new Object();
        Callable<double[]> runSync = () -> timeThreads(ex, TH, OPS, (r, k) -> {
            int dev = r.nextInt(DEV); boolean stale = r.nextInt(8) == 0;
            synchronized (lock) { Shadow s = hm.get(dev); long seq = stale ? s.version() : s.version() + 1; if (seq > s.version()) hm.put(dev, new Shadow(s.desired(), 2, seq)); }
        });
        for (int i = 0; i < 2; i++) { runChm.call(); runSync.call(); }
        double bc = Double.MAX_VALUE, bs = Double.MAX_VALUE;
        for (int i = 0; i < 5; i++) { bc = Math.min(bc, runChm.call()[0]); bs = Math.min(bs, runSync.call()[0]); }
        System.out.printf("  ConcurrentHashMap.compute, seq check %6.1f ms = %,d updates/s%n", bc, Math.round(OPS / (bc / 1000)));
        System.out.printf("  HashMap under one lock, seq check     %6.1f ms = %,d updates/s%n", bs, Math.round(OPS / (bs / 1000)));
        ex.shutdown();
        System.out.println("== 3. choosing the first 1% of 10,000,000 devices for a wave (best of 5) ==");
        int N = 10_000_000; long[] ids = new long[N]; for (int i = 0; i < N; i++) ids[i] = 1_000_000_000L + i * 7L;
        double[] counts = new double[2];
        Runnable sortWay = () -> { long[] h = new long[N]; for (int i = 0; i < N; i++) h[i] = mix(ids[i]); Arrays.sort(h); long cut = h[N / 100 - 1]; int n = 0; for (int i = 0; i < N; i++) if (mix(ids[i]) <= cut) n++; counts[0] = n; };
        Runnable bucketWay = () -> { int n = 0; for (int i = 0; i < N; i++) if (Long.remainderUnsigned(mix(ids[i]), 10_000) < 100) n++; counts[1] = n; };
        best(2, sortWay); best(2, bucketWay);
        double s1 = best(5, sortWay), s2 = best(5, bucketWay);
        System.out.printf("  hash every id, sort, take the lowest 1%%  %7.1f ms (%,d devices exactly)%n", s1, (long) counts[0]);
        System.out.printf("  hash every id, keep bucket < 100 of 10,000 %5.1f ms (%,d devices, about 1%%; the same device stays in on every run)%n", s2, (long) counts[1]);
        System.out.println("(sink " + (sink != 42) + ")");
    }
    static long mix(long x) { x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; return x; }
    interface Op { void run(SplittableRandom r, int k); }
    static double[] timeThreads(ExecutorService ex, int th, int ops, Op op) throws Exception {
        List<Future<?>> fs = new ArrayList<>(); CountDownLatch go = new CountDownLatch(1); long[] t0 = new long[1];
        for (int t = 0; t < th; t++) { final int id = t; fs.add(ex.submit(() -> { SplittableRandom r = new SplittableRandom(id); try { go.await(); } catch (InterruptedException e) { throw new RuntimeException(e); } for (int k = 0; k < ops / th; k++) op.run(r, k); })); }
        t0[0] = System.nanoTime(); go.countDown(); for (Future<?> f : fs) f.get();
        return new double[]{(System.nanoTime() - t0[0]) / 1e6};
    }
}
```

Real output (JDK 21):

```text
== 1. verifying a 32 MB image (best of 5 after 3 warm-ups) ==
  one SHA-256 over the image          21.2 ms (1,509 MB/s)
  128 per-chunk SHA-256s (256 KB)     21.3 ms (1,505 MB/s): about the same work, and lets a device refetch 256 KB instead of 32 MB
== 2. shadow updates from 8 threads, 1,000,000 devices, 4,000,000 updates (best of 5) ==
  ConcurrentHashMap.compute, seq check  106.6 ms = 37,525,176 updates/s
  HashMap under one lock, seq check     1809.8 ms = 2,210,225 updates/s
== 3. choosing the first 1% of 10,000,000 devices for a wave (best of 5) ==
  hash every id, sort, take the lowest 1%    859.7 ms (100,000 devices exactly)
  hash every id, keep bucket < 100 of 10,000  30.4 ms (100,098 devices, about 1%; the same device stays in on every run)
(sink true)
```

- **Image verification:** one SHA-256 over 32 MB ran at 1,411–1,628 MB/s; 128 separate 256 KB hashes at 1,382–1,607 MB/s, about the same. So per-chunk hashes cost nothing noticeable and turn a corrupted chunk into a 256 KB refetch. (On a device microcontroller without SHA hardware, expect a few MB/s; that's still seconds, not minutes.)
- **Shadow updates:** 4 million versioned updates (1 in 8 a repeat that must be ignored) across 1 million devices from 8 threads ran at 28–38 million per second with `ConcurrentHashMap.compute` and 2.0–2.9 million per second with one lock around a `HashMap`. Either is far above 170,000 per second; the real cost of a shadow update is the durable write in the store, and the CAS on `version` is what keeps it correct.
- **Wave selection:** for 10 million devices, 29.9–31.4 ms with hash buckets against 849–954 ms for hash-and-sort. Buckets give "about 1%" (100,098) and never need the whole fleet in one place; sorting gives exactly 1% but needs a global view. Use buckets.

## 12. Deep dive: scaling: brokers, storms and the CDN
> **In one line:** shard connections across stateless-ish broker nodes, keep sessions somewhere that survives a node, spread reconnects, and keep big bytes off the brokers.

- **Broker tier:** each node holds hundreds of thousands of connections (an event loop per core, small per-connection buffers). A load balancer spreads new connections; a device sticks to its node until it reconnects. Sessions (subscriptions, queued QoS 1 messages) must survive a node loss: store them in a replicated store or replicate between broker nodes, or the device must re-subscribe and re-read its shadow on every connect (simpler, and it works because the shadow is the truth).
- **Routing:** the shadow service, telemetry and jobs subscribe to topic patterns through a rules engine; the broker doesn't need to know what the messages mean.
- **Reconnect storms:** after a broker or network outage, every device reconnects. Defences:
  - On the device: a random first try over a window sized from the estimate (at least N / acceptance rate; minutes, not seconds) and **full-jitter** exponential backoff with a cap. The simulation showed the difference: 209 versus 2,000 attempts in the busiest second.
  - On the server: admission control (reject early and cheaply before the TLS handshake when over capacity), TLS session resumption, and keeping some spare acceptance capacity.
  - Never let all devices share a schedule: no "check for updates at 03:00" without a per-device random offset.
- **Telemetry** goes from the broker into a stream (Day 6 for queues, Day 70 for stream processing) and a time-series database (Day 74), separately from the control path, so a telemetry surge doesn't delay shadow updates.
- **Images** go through a CDN with range requests. For a big release, pre-warm the CDN and let wave sizes follow CDN and origin capacity as well as risk.
- **Multi-region:** devices connect to their home region; shadows live there; a global rollout controller writes desired state through each region's shadow service.

## 13. Failures
> **In one line:** every failure is either retried (messages, chunks), reversed (slots), stopped (gates) or spread out (storms).

| Failure | What happens | Defence |
|---|---|---|
| Device offline for weeks | Misses deltas | Persistent session + reading the whole shadow on connect |
| Delta delivered twice or late | Re-applies or goes backwards | Shadow version check on the device |
| Report lost / ack lost | Server's view is stale / counts twice | Retry until acked; `last_report_seq` on the server |
| Chunk corrupted or connection drops | Wasted download | Per-chunk hashes, saved progress, range requests |
| Image fails to boot | Device stuck | A/B slots, trial boot, automatic return to the old slot |
| Device bricked anyway | Silent | Count silence after install as failure; halt |
| Bad build on one hardware revision | Could hit every such device | Stratified wave 1, failure-rate gate with a minimum count |
| Broker node dies | 500,000 devices reconnect | Spread over other nodes, jittered reconnect, sessions in a replicated store |
| Regional outage, then recovery | Reconnect storm | First-try window + full jitter + admission control |
| Signing key stolen | Attacker can push firmware | Keys in an HSM, separate signing service, key rotation baked into the bootloader, anti-rollback |
| CDN serves a wrong file | Corrupt or malicious image | Manifest signature and hashes; the device trusts nothing else |
| Power loss during install | Half-written slot | A/B: the active slot is untouched |

## 14. Java built-ins used today, explained
| Built-in | What it does | Cost / note |
|---|---|---|
| `MessageDigest.getInstance("SHA-256")` with `update(b, off, len)` | Hashes a slice of a buffer; `reset()` between chunks | 1,382–1,607 MB/s here per 256 KB chunk (the SHA intrinsic, Day 106 backend) |
| `ConcurrentHashMap.compute(key, fn)` | Runs `fn` atomically for one key (locks one bin, not the map) | 28–38 M updates/s from 8 threads here; keep `fn` short and side-effect free |
| `record Shadow(int desired, int reported, long version)` | An immutable value; replaced, never mutated, so readers never see half an update | One allocation per update |
| `BitSet` | One bit per chunk: which chunks are verified | 128 chunks = 16 bytes |
| `ArrayDeque<int[]>` | A device's queue of pending deltas (the persistent session) | O(1) add/poll |
| `PriorityQueue<double[]>` with a comparator | The storm's events ordered by time, then device id (deterministic ties) | O(log n) per event |
| `SplittableRandom` | A fast per-thread random source for the benchmark | Not thread-safe; one per thread |
| `Long.remainderUnsigned(h, 10_000)` | Bucket of a 64-bit hash without a negative remainder | Wave selection in O(n) |
| `ExecutorService` + `CountDownLatch` | Start 8 workers together and time them | `go.countDown()` releases all at once |

## 15. Common mistakes
1. **Pushing to everyone at once:** one bad build bricks the fleet. Waves, gates, a kill switch.
2. **Overwriting the only copy of the firmware:** a power cut or a crash bricks the device. A/B slots or a recovery image.
3. **Trusting the download:** no per-chunk hash means a whole-image retry for every bit flip (98% failure at 3% chunk corruption in the simulation); no signature means anyone who controls the CDN or DNS controls your fleet.
4. **Treating QoS 1 as exactly once:** duplicate reports inflate counts; duplicate deltas restart work. Sequence numbers both ways.
5. **Fire-and-forget reports:** a lost report leaves the shadow wrong forever. Retry until acknowledged.
6. **A gate that only counts errors:** dead devices don't send errors. Count silence.
7. **Wave 1 that misses a hardware revision:** the failure appears at 100%. Stratify.
8. **Synchronized reconnects and schedules:** "retry every 5 s" or "update at 03:00" makes a storm. Jitter everything.
9. **Sending firmware through the brokers:** they're sized for connections and small messages. Use a CDN.
10. **No anti-rollback:** an attacker re-installs an old signed but vulnerable image.

## 16. Every-corner checklist
- [ ] Per-device identity (certificate), per-device topic permissions.
- [ ] Shadow with desired, reported and version; compare-and-set on version.
- [ ] Delta version checked on the device; whole shadow read on reconnect.
- [ ] Reports numbered, retried until acked, de-duplicated by `last_report_seq`.
- [ ] Signed manifest; per-chunk and whole-image SHA-256; hardware revision and bootloader version checked.
- [ ] Resumable download with saved progress; range requests from a CDN.
- [ ] A/B slots, trial boot, self-test, automatic fallback; anti-rollback counter.
- [ ] Waves by stable hash, stratified by hardware and region; soak time and minimum reports.
- [ ] Gate on failure rate **and** silence; automatic halt + cancel; human resume.
- [ ] Reconnect: first-try window sized from the estimate, full-jitter backoff with a cap, admission control.
- [ ] Preconditions: battery, storage, device idle.
- [ ] Dashboards per wave: asked, downloading, installed, failed, silent.

## 17. Interview questions with answers
1. **What is a device shadow?** A server-side document per device with desired state, reported state and a version. Apps write desired; the device reports; the delta is what's left to do. It lets you manage devices that are offline.
2. **MQTT QoS levels?** 0 at most once, 1 at least once (duplicates possible), 2 exactly once (4-way handshake, expensive). Fleets mostly use 1 plus application-level de-duplication.
3. **How do you avoid bricking devices?** A/B slots with a trial boot and automatic fallback, verification of hashes and signature before installing, preconditions (battery), and waves with gates so a bad build reaches few devices.
4. **How does a device resume a download?** It saves which chunks are verified and asks the CDN for the rest with HTTP range requests; each chunk is checked against the signed manifest.
5. **How do you choose who gets the update first?** A stable hash of device id and rollout id into 10,000 buckets; wave k takes buckets below its percentage; stratify by hardware revision and region so wave 1 sees every variant.
6. **When do you stop a rollout?** When the failure rate among at least N reports exceeds a threshold, or devices go silent after installing, or other health signals degrade. Halt opens no new waves and cancels pending installs.
7. **What is a reconnect storm and how do you prevent it?** All devices reconnecting at once after an outage; prevent it with a randomised first try over a window and full-jitter exponential backoff, plus server-side admission control.
8. **Why sequence numbers if MQTT already acknowledges?** Acknowledgements are per hop and can be lost, which causes resends; only an end-to-end number makes "apply once" true.
9. **Why not send firmware over MQTT?** Brokers are sized for many connections and small messages; 32 MB per device would swamp them. Use a CDN; send only the manifest URL.
10. **How do you secure OTA?** Sign images offline with keys in an HSM, verify on the device with a key in the bootloader, use TLS with per-device certificates, enforce anti-rollback.

## 18. Scenario-based questions
1. **"The 1% wave looked fine, but at 25% thousands of devices stopped reporting."** The failure was rare in wave 1 or appeared after a delay, and the gate didn't count silence. Halt, cancel pending installs, count silent-after-install as failure, check whether wave 1 covered that hardware revision, extend soak time.
2. **"After a 20-minute regional outage, the brokers fell over again when it came back."** A reconnect storm: devices retrying on fixed intervals. Ship a firmware change with a randomised first try and full-jitter backoff; meanwhile, add admission control and spare capacity, and enable TLS session resumption.
3. **"The dashboard says 20% of devices are stuck on the old version, but support says they're updated."** Reports are lost: the device sends once and gives up. Retry until acknowledged, and have the device report its state on every connect.
4. **"Cellular data costs are three times the estimate."** Downloads restart from zero after a drop, or corrupted chunks force whole-image retries. Saved progress plus per-chunk hashes; deltas for small changes.
5. **"Security asks what happens if someone takes over our CDN."** Nothing installs without a valid signature from the offline signing key; the CDN only serves bytes.
6. **"Product wants to update all cars tonight for a recall."** Even urgent: a fast wave schedule (1% for an hour, 10%, then all), gates on, A/B on, preconditions (parked, battery). Explain that a halt after 1% costs an hour; a bad update to everyone costs a recall of the recall.

## 19. Practice tasks and quick revision
**Practice:** [day-103-practice-problems.md](day-103-practice-problems.md) has estimates (A1–A3), design questions (B1–B3) and 6 Java problems (C1–C6): a versioned shadow, de-duplicating reports, a resumable chunked download, wave membership by hash, a health gate that counts silence, and a full-jitter reconnect schedule.

**Try next:**
1. Add delta updates: send a binary diff when the device runs the previous version, and a full image otherwise; measure the bytes saved in the simulation.
2. Make the health gate count "silent 30 minutes after install" as failure and rerun the `SINGLE_SLOT` bug: the gate should now stop it.
3. Stratify wave 1 by hardware revision and compare how quickly the bad build is caught when the bad revision is only 2% of the fleet.

**Quick revision:**
- Shadow = desired + reported + version; the delta is the to-do list.
- QoS 1 duplicates: sequence numbers both ways, retry until acked.
- Firmware from a CDN; signed manifest; per-chunk SHA-256; resume.
- A/B slots, trial boot, fallback; anti-rollback.
- Waves by stable hash, stratified; gate on failures **and silence**.
- Storms: first-try window + full jitter + admission control.
