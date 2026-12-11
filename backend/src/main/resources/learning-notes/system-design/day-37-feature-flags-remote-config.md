# System Design Day 37: Design a Feature-Flag and Remote-Config Service Like LaunchDarkly or Unleash (requirements, estimates for 50,000 server instances and 20 million devices, evaluating flags in memory instead of over the network, percentage rollouts by hashing where salting with the flag key gives the expected 1% overlap between two 10% rollouts while an unsalted hash puts the same 10% in every experiment and `String.hashCode` gives only 546 users in both instead of about 10,000, polling vs streaming (p99 29.7 s for a 30 s poll, 0.61 s streaming), a reconnect storm where retrying at once against a first-come-first-served server leaves 7,000 of 10,000 clients disconnected after 180 s while a jittered first try plus backoff reconnects everyone in 10.1 s, a staged rollout with automatic rollback that limits a bad release to 18 extra failed requests instead of 9,000, the false rollbacks that come from checking every minute, and what new instances do when the flag service is down during a deploy)

**Goal:**
- Design the service that lets teams turn features on and off, roll them out to 1%, 10%, 50% of users, target by country or plan, and kill a broken feature in seconds, **without a deploy**.
- Be able to explain the hard parts: **evaluation must be local and fast** (flags are read millions of times a second), **assignment must be sticky and independent** (the same user always gets the same answer, and experiments don't overlap by accident), **changes must reach everyone quickly but not stampede the servers**, **the system must keep working when the flag service is down**, and **every change is risky** (a flag flip is a production change).
- Ready for: "Design a feature-flag system", "Design a remote config / A/B testing assignment service", "How do you roll out to 10% of users consistently?", "How do changes reach 50,000 servers in seconds?", "What happens when your flag service is down?", "How do you roll back automatically?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries, and printed the same output on 3 runs each (same md5). Four of them are **simulations with fixed seeds and made-up but stated numbers** (instances, poll intervals, server capacity, error rates), so their outputs are exact for those assumptions but describe a toy, not any vendor's system. Use them for directions and ratios.
- The bucketing program hashes 1,000,000 made-up ids (`u0` … `u999999`) with the JDK's real SHA-256 and `String.hashCode`; those counts are real for those ids.
- How LaunchDarkly, Unleash, Flagsmith, OpenFeature and similar products work is described **as I know them, not run here**; product details change, so check their documentation.
- One fix made while building it: the first outage simulation let every waiting instance start at the same moment once the service came back, which is not how a rolling deploy works; it now resumes one instance at a time, so the deploy finishes at 1,197 s, not 660 s.
- Builds on [Day 3](day-03-caching.md) (caching), [Day 6](day-06-message-queues-event-driven.md) (events), [Day 9](day-09-observability-reliability.md) (alerts and SLOs), [Day 12](day-12-chat-app.md) (long-lived connections), [Day 14](day-14-notification-system.md) (fan-out) and [Day 33](day-33-content-delivery-network.md) (CDN caching).

---

## 1. The problem
> **In one line:** let people change how running software behaves (which features are on, for whom, with which settings) in seconds, safely, without shipping new code.
>
> **Picture:** the light switches in a big building: the wiring (code) is already in the walls, and the switch panel (flags) decides which rooms are lit, without calling an electrician.

- **Release vs deploy:** code ships "dark" behind a flag; turning it on is a separate, reversible decision.
- **Kinds of flags:** release toggles (short-lived), experiments (A/B), operational kill switches (long-lived, e.g. "turn off recommendations under load"), permissions/entitlements, and remote config values (timeouts, limits, copy text).
- **The SDK lives inside every service** and every app; the flag service is the control panel and the source of truth.

## 2. Key definitions
> **In one line:** the vocabulary.
>
> **Picture:** the labels on the switch panel.

| Term | Meaning |
|---|---|
| Flag | a named decision point in code with two or more **variations** (on/off, or values such as `"blue"`, `250`) |
| Targeting rule | "if country = IN and plan = pro then variation B"; rules are checked in order |
| Context | the facts used for targeting: user id, country, app version, plan, tenant |
| Percentage rollout | serve a variation to X% of contexts, chosen by hashing |
| Bucket | the number 0–9,999 a context hashes to for one flag; below the threshold = in |
| Salt | extra text (usually the flag key) mixed into the hash so different flags pick different users |
| Sticky | the same context always gets the same variation while the rule doesn't change |
| Evaluation | turning (flag rules, context) into a variation; done **in the SDK, in memory** |
| Snapshot | all flag rules for one environment, as one document with a version |
| Streaming | a long-lived connection (server-sent events / WebSocket / gRPC stream) on which the service pushes changes |
| Relay proxy | a copy of the flag service running inside your network that SDKs connect to |
| Kill switch | a flag whose job is to turn something off fast in an incident |
| Guarded / staged rollout | raising the percentage in steps while comparing metrics of flag-on and flag-off users, rolling back automatically if worse |
| Flag debt | old flags nobody removes; dead branches and surprise interactions |

## 3. Step 1: requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the brief pinned above the switch panel.

**Functional:**
- Create flags with variations; targeting rules by attributes and segments; percentage rollouts; per-environment values (dev, staging, prod).
- Server-side SDKs (Java, Go, …) and client-side SDKs (web, mobile); changes visible within seconds.
- Audit log of who changed what; approvals for production; scheduled changes; automatic rollback on bad metrics.
- Experiments: record which variation each user saw (exposure events) for analysis.

**Non-functional:** evaluation in microseconds and **never** a network call in the request path; changes propagate within a few seconds (a target such as p99 under 5 s for server SDKs is an assumption); the application keeps working if the flag service is down; assignment is sticky; the control plane is strongly consistent (no lost edits), the data plane may be a few seconds stale.

**Out of scope (say so):** the statistics of experiment analysis, the billing of the product, a full rules language.

## 4. Step 2: estimates
> **In one line:** evaluations are enormous but local; the network cost is in shipping rules and changes, and it depends entirely on polling vs pushing and full vs delta.
>
> **Picture:** a town's water: everyone drinks from their own tap (local evaluation); the cost is the pipes that refill the tanks (propagation).

```java
// Back-of-the-envelope numbers for a feature-flag / remote-config service. Every input is an assumption stated here; change them and rerun.
public class FlagEstimates {
    public static void main(String[] a) {
        double services = 1_500, instances = 50_000, flags = 3_000, bytesPerFlag = 400;   // server-side SDKs: one per running instance
        double snapshot = flags * bytesPerFlag;
        System.out.printf("flag snapshot for one environment: %,.0f flags x %,.0f B = %,.1f MB of JSON (rules, targets, variations)%n", flags, bytesPerFlag, snapshot / 1e6);
        double evalsPerReq = 10, reqPerSec = 2e6;
        System.out.printf("flag evaluations: %,.0f requests/s across %,.0f services x %.0f flags each = %,.0f evaluations/s%n", reqPerSec, services, evalsPerReq, reqPerSec * evalsPerReq);
        System.out.printf("  if each evaluation were a network call of ~1 ms: %,.0f calls/s and +%.0f ms per request if made one after another; evaluated in memory: no network at all%n", reqPerSec * evalsPerReq, evalsPerReq);
        for (double poll : new double[]{10, 30, 60}) {
            double rps = instances / poll;
            System.out.printf("polling every %2.0f s: %,6.0f requests/s; full snapshot each time %,7.1f GB/s; with ETag/304 (300 B) %,.1f MB/s%n", poll, rps, rps * snapshot / 1e9, rps * 300 / 1e6);
        }
        double changesPerDay = 400;
        System.out.printf("changes: %,.0f flag edits/day; sending the full snapshot to every instance per change: %,.0f GB/day; sending only the changed flag (~%,.0f B): %,.1f GB/day%n",
                changesPerDay, changesPerDay * instances * snapshot / 1e9, bytesPerFlag, changesPerDay * instances * bytesPerFlag / 1e9);
        double devices = 20e6, mobilePerDay = 6;
        System.out.printf("mobile/web clients: %,.0f devices x %.0f fetches/day = %,.0f/s on average; evaluate on the server and send each device only its results (shipping all %,.0f flag rules would leak targeting rules)%n",
                devices, mobilePerDay, devices * mobilePerDay / 86_400, flags);
        double streamPerServer = 10_000;
        System.out.printf("streaming instead of polling: %,.0f open connections / %,.0f per server = %.0f config servers (plus spare for a restart)%n", instances, streamPerServer, Math.ceil(instances / streamPerServer));
        double auditRow = 2_000, years = 7;
        System.out.printf("audit log: %,.0f edits/day x %,.0f B x 365 x %.0f years = %,.1f GB: tiny, keep it all%n", changesPerDay, auditRow, years, changesPerDay * auditRow * 365 * years / 1e9);
    }
}
```

Real output (JDK 21):

```text
flag snapshot for one environment: 3,000 flags x 400 B = 1.2 MB of JSON (rules, targets, variations)
flag evaluations: 2,000,000 requests/s across 1,500 services x 10 flags each = 20,000,000 evaluations/s
  if each evaluation were a network call of ~1 ms: 20,000,000 calls/s and +10 ms per request if made one after another; evaluated in memory: no network at all
polling every 10 s:  5,000 requests/s; full snapshot each time     6.0 GB/s; with ETag/304 (300 B) 1.5 MB/s
polling every 30 s:  1,667 requests/s; full snapshot each time     2.0 GB/s; with ETag/304 (300 B) 0.5 MB/s
polling every 60 s:    833 requests/s; full snapshot each time     1.0 GB/s; with ETag/304 (300 B) 0.3 MB/s
changes: 400 flag edits/day; sending the full snapshot to every instance per change: 24,000 GB/day; sending only the changed flag (~400 B): 8.0 GB/day
mobile/web clients: 20,000,000 devices x 6 fetches/day = 1,389/s on average; evaluate on the server and send each device only its results (shipping all 3,000 flag rules would leak targeting rules)
streaming instead of polling: 50,000 open connections / 10,000 per server = 5 config servers (plus spare for a restart)
audit log: 400 edits/day x 2,000 B x 365 x 7 years = 2.0 GB: tiny, keep it all
```

- **20 million evaluations a second** is fine in memory and impossible as network calls; this one number decides the architecture: **ship the rules to the SDK, evaluate locally**.
- **Polling the full snapshot** costs 1–6 GB/s for 50,000 instances; with `ETag`/`If-None-Match` and `304 Not Modified` it falls to about a megabyte a second. Changes should travel as **deltas**, not whole snapshots (8 GB/day instead of 24,000 GB/day).
- **Client-side SDKs are different:** phones and browsers are not trusted, so the server evaluates for them and sends only their results (as I know it, this is how the main products' client SDKs work).
- Storage is tiny; the audit log can be kept forever.

## 5. Step 3: the API
> **In one line:** a management API for people, a delivery API for SDKs.
>
> **Picture:** the control room (management) and the cables to every building (delivery).

```text
Management (people, CI):
POST  /v1/projects/{p}/flags                       {key, variations, defaultOff}                 -> 201
PATCH /v1/projects/{p}/flags/{key}/envs/{env}      {rules, rollout, on}  If-Match: <version>      -> 200 {version}   (409 if someone else changed it)
POST  /v1/projects/{p}/flags/{key}/envs/{env}/schedule  {at, change}                             -> 202
GET   /v1/projects/{p}/audit?flag=&since=                                                         -> [{who, when, before, after, reason}]

Delivery (SDKs, with an SDK key per environment):
GET   /sdk/v1/snapshot             If-None-Match: "v8812"                                         -> 304 | 200 {version, flags}
GET   /sdk/v1/stream               (server-sent events)                                           -> put {snapshot} | patch {flag, version} | delete {flag}
POST  /sdk/v1/evaluate             {context}            (client-side SDKs)                         -> {flag: variation, ...}
POST  /sdk/v1/events               [{flag, variation, contextKey, time}] (batched exposures)      -> 202
```

- **`If-Match` with a version** stops two people overwriting each other's edits (optimistic locking).
- **Every patch carries the flag's version,** so an SDK ignores an older patch that arrives late.

## 6. Step 4: the data model
> **In one line:** flags and their per-environment rules in a strongly consistent database; an append-only audit log; a versioned snapshot per environment for delivery.
>
> **Picture:** the master switch diagram (database), the logbook (audit), and the printed copy in every building (snapshot).

```text
flags        (project, key, kind, variations_json, owner, created_at, expires_at, tags)
flag_envs    (project, key, env, on, rules_json, rollout_json, fallthrough, off_variation, version, updated_by, updated_at)
segments     (project, env, key, rules_json, included_keys)       -- big lists stored separately and versioned
audit        (id, project, env, flag, who, when, before_json, after_json, reason, approval_id)
env_versions (project, env, version)                              -- bumps on every change; the snapshot's ETag
```

- **One version counter per environment** gives a total order of changes; SDKs apply patches only if newer.
- **`expires_at` and an owner** on every release flag make cleanup reminders possible (flag debt).

## 7. Step 5: the high-level design
> **In one line:** a control plane where people edit flags, an event stream of changes, a delivery tier that streams them to SDKs, and SDKs that evaluate in memory and keep working on their last copy.
>
> **Picture:** a radio station (control plane) broadcasting changes through transmitters (delivery servers) to radios in every room (SDKs), each of which remembers the last song.

```text
UI / API / CI ─► management service ─► database (flags, rules, audit) ─► change events (outbox ─► stream)
                                                                                     │
                       ┌─────────────────────────────────────────────────────────────┘
                       ▼
            delivery servers (streaming + snapshot, behind a CDN for snapshots)  ◄── relay proxy in each cluster/region (optional)
                       │                                                                   │
        server SDK in every service instance: in-memory rules, evaluate locally,     client-side: /evaluate on the server,
        last-known-good copy, exposure events batched back                           results cached on the device
```

- **Write path:** a change is validated, saved with a version and audit row in one transaction, and published via an outbox ([Day 6](day-06-message-queues-event-driven.md)) so no committed change is lost.
- **Read path:** SDKs start by fetching a snapshot (version N), then stream patches > N. On reconnect they ask "anything after N?" or refetch the snapshot.
- **Evaluation:** off → off-variation; individual targets; rules in order; fallthrough (often a percentage rollout); bucket = hash(flag key + salt + context key) mod 10,000.

## 8. Deep dive: percentage rollouts and bucketing
> **In one line:** hash the flag key together with the user id to a number 0–9,999 and compare it with the threshold; the same input always gives the same bucket, and each flag shuffles users differently.
>
> **Picture:** every guest gets a raffle ticket number per prize draw; "10%" means tickets 0–999 win. A new draw (another flag) prints new numbers, so the same guests don't win everything.

```java
import java.nio.charset.StandardCharsets; import java.security.MessageDigest; import java.util.*;

// Percentage rollouts: which users get a flag? Compares bucketing by SHA-256(flag + ":" + user), by SHA-256(user) only, by String.hashCode,
// and by a coin flip on every request. 1,000,000 made-up user ids "u0".."u999999"; deterministic output.
public class Bucketing {
    static final MessageDigest SHA; static { try { SHA = MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new RuntimeException(e); } }
    static int sha(String s) {                                                   // first 4 bytes of SHA-256 as an unsigned number, then 0..9999
        byte[] d = SHA.digest(s.getBytes(StandardCharsets.UTF_8));
        long v = ((d[0] & 0xFFL) << 24) | ((d[1] & 0xFFL) << 16) | ((d[2] & 0xFFL) << 8) | (d[3] & 0xFFL);
        return (int) (v % 10_000);
    }
    static int salted(String flag, String user) { return sha(flag + ":" + user); }
    static int unsalted(String user) { return sha(user); }
    static int javaHash(String flag, String user) { return Math.floorMod((flag + ":" + user).hashCode(), 10_000); }
    public static void main(String[] a) {
        int n = 1_000_000; String[] users = new String[n]; for (int i = 0; i < n; i++) users[i] = "u" + i;
        System.out.println("1) Is 10% really 10%? (bucket < 1000 out of 0..9999)");
        for (String f : List.of("new-checkout", "dark-mode", "search-v2")) {
            int in = 0; for (String u : users) if (salted(f, u) < 1000) in++;
            System.out.printf("   %-13s %,d of %,d users = %.2f%%%n", f, in, n, 100.0 * in / n);
        }
        System.out.println("\n2) Raising new-checkout from 10% to 20%: does anyone lose the feature?");
        int was = 0, still = 0, gained = 0;
        for (String u : users) { int b = salted("new-checkout", u); if (b < 1000) { was++; if (b < 2000) still++; } else if (b < 2000) gained++; }
        System.out.printf("   in at 10%%: %,d; still in at 20%%: %,d; newly added: %,d (bucket stays, the threshold moves: nobody flips back)%n", was, still, gained);

        System.out.println("\n3) Two different 10% rollouts: how many users get BOTH? (independent would be about 1% = 10,000)");
        int both = 0, bothUns = 0, bothJava = 0;
        for (String u : users) {
            if (salted("new-checkout", u) < 1000 && salted("dark-mode", u) < 1000) both++;
            if (unsalted(u) < 1000 && unsalted(u) < 1000) bothUns++;
            if (javaHash("new-checkout", u) < 1000 && javaHash("dark-mode", u) < 1000) bothJava++;
        }
        System.out.printf("   SHA-256(flag:user):      %,d users in both%n", both);
        System.out.printf("   SHA-256(user), no flag:  %,d users in both (the SAME 10%% get every experiment)%n", bothUns);
        System.out.printf("   String.hashCode(flag:user): %,d users in both%n", bothJava);
        int[] cnt = new int[10]; for (String u : users) cnt[javaHash("dark-mode", u) / 1000]++;
        int[] cntS = new int[10]; for (String u : users) cntS[salted("dark-mode", u) / 1000]++;
        System.out.println("   users per 10% band, dark-mode, String.hashCode: " + Arrays.toString(cnt));
        System.out.println("   users per 10% band, dark-mode, SHA-256:         " + Arrays.toString(cntS));

        System.out.println("\n4) A coin flip on every request instead of a hash (20 page views per user, 10% rollout, 100,000 users):");
        Random r = new Random(37); int flicker = 0, sawOn = 0;
        for (int u = 0; u < 100_000; u++) { int on = 0; for (int v = 0; v < 20; v++) if (r.nextInt(10_000) < 1000) on++; if (on > 0) sawOn++; if (on > 0 && on < 20) flicker++; }
        System.out.printf("   users who saw the feature at least once: %,d (%.1f%%, not 10%%); users who saw it switch on and off: %,d%n", sawOn, sawOn / 1000.0, flicker);
    }
}
```

Real output (JDK 21):

```text
1) Is 10% really 10%? (bucket < 1000 out of 0..9999)
   new-checkout  99,804 of 1,000,000 users = 9.98%
   dark-mode     100,169 of 1,000,000 users = 10.02%
   search-v2     100,138 of 1,000,000 users = 10.01%

2) Raising new-checkout from 10% to 20%: does anyone lose the feature?
   in at 10%: 99,804; still in at 20%: 99,804; newly added: 99,887 (bucket stays, the threshold moves: nobody flips back)

3) Two different 10% rollouts: how many users get BOTH? (independent would be about 1% = 10,000)
   SHA-256(flag:user):      9,976 users in both
   SHA-256(user), no flag:  100,060 users in both (the SAME 10% get every experiment)
   String.hashCode(flag:user): 546 users in both
   users per 10% band, dark-mode, String.hashCode: [100051, 99866, 99620, 99753, 99835, 99891, 100146, 100367, 100345, 100126]
   users per 10% band, dark-mode, SHA-256:         [100169, 99936, 99760, 100174, 99984, 100067, 99590, 100023, 100259, 100038]

4) A coin flip on every request instead of a hash (20 page views per user, 10% rollout, 100,000 users):
   users who saw the feature at least once: 87,731 (87.7%, not 10%); users who saw it switch on and off: 87,731
```

- **Accuracy:** 10% gave 9.98–10.02% over a million ids. With a few hundred users, expect wider swings; percentages are only exact on average.
- **Sticky and monotonic:** raising 10% → 20% kept all 99,804 users and added 99,887; the bucket never changes, only the threshold. Lowering it removes the newest users first. Changing the **salt** reshuffles everyone (sometimes wanted, e.g. a fresh experiment).
- **Salt with the flag key:** two 10% rollouts shared 9,976 users (about 1% = independent). Without the flag in the hash, the **same 100,060 users** were in both: the same small group gets every new feature and every bug, and experiment results contaminate each other.
- **A weak hash is worse than it looks:** `String.hashCode` spread users evenly into bands (each about 100,000), so a simple histogram looks fine, yet only **546** users got both flags instead of about 10,000. `hashCode("flag:" + user)` is roughly `hashCode("flag:") × 31^len + hashCode(user)` (wrapping at 32 bits), so changing the flag mostly shifts every user's bucket by the same amount and the two rollouts become dependent. Use a well-mixed hash (SHA-1/SHA-256 or MurmurHash, as the main SDKs do as I know it) and test overlap, not only spread.
- **Never `Math.random()` per request:** with 20 views each, 87.7% of users saw the "10%" feature at least once and every one of them saw it switch on and off.
- **Which id to hash:** user id for logged-in features; a device or anonymous id before login (and decide what happens at login); tenant id for B2B features so a whole company switches together.

## 9. Deep dive: getting changes to 50,000 instances
> **In one line:** polling is simple and its delay is up to one interval; streaming is fast but needs care when many clients reconnect at once.
>
> **Picture:** checking the noticeboard every 30 minutes vs having a messenger run to every room; but if the messenger's office reopens after lunch, everyone rushing in at once blocks the door.

```java
import java.util.*;

// How fast does a flag change reach 50,000 instances, and what happens when 10,000 streaming clients reconnect at once?
// Made-up but stated numbers; fixed seeds, so the output is the same every run.
public class Propagation {
    static double pct(double[] s, double p) { return s[(int) Math.min(s.length - 1, Math.ceil(p * s.length) - 1)]; }
    public static void main(String[] a) {
        int n = 50_000; Random r = new Random(3701);
        System.out.println("1) Time from a flag change until each instance has it (seconds)");
        System.out.printf("   %-44s %7s %7s %7s%n", "method", "p50", "p99", "max");
        for (int poll : new int[]{10, 30, 60}) {
            double[] d = new double[n]; for (int i = 0; i < n; i++) d[i] = r.nextDouble() * poll;   // each instance's next poll is somewhere in the interval
            Arrays.sort(d); System.out.printf("   %-44s %7.1f %7.1f %7.1f%n", "poll every " + poll + " s", pct(d, .5), pct(d, .99), d[n - 1]);
        }
        double[] c = new double[n]; for (int i = 0; i < n; i++) c[i] = r.nextDouble() * 30 + r.nextDouble() * 60;   // a 60 s CDN cache in front of the API adds its age
        Arrays.sort(c); System.out.printf("   %-44s %7.1f %7.1f %7.1f%n", "poll every 30 s through a 60 s CDN cache", pct(c, .5), pct(c, .99), c[n - 1]);
        int servers = 5, perServer = n / servers, pushPerSec = 20_000; double[] s = new double[n];
        for (int i = 0; i < n; i++) s[i] = 0.05 + (i % perServer) / (double) pushPerSec + 0.02 + r.nextDouble() * 0.06;   // fan-out to the bus, then each server writes its clients one by one
        Arrays.sort(s); System.out.printf("   %-44s %7.2f %7.2f %7.2f   (each server writes %,d messages/s)%n", "streaming, 5 servers x 10,000 clients", pct(s, .5), pct(s, .99), s[n - 1], pushPerSec);

        System.out.println("\n2) One config server restarts: its 10,000 clients reconnect. The server can set up 1,000 connections/s");
        System.out.println("   (TLS + sending the snapshot); a client gives up on an attempt after 3 s and tries again.");
        System.out.printf("   %-42s %-26s %9s  %s%n", "strategy", "all back after", "attempts", "wasted server work");
        storm("retry at once, server serves oldest first", false, false, false);
        storm("retry at once, server drops expired ones", false, false, true);
        storm("exponential backoff with full jitter", true, false, false);
        storm("jittered first try (0-10 s) + backoff", true, true, false);
    }
    // 1 ms steps for 180 s. The server finishes one attempt per ms. An attempt the client has already given up on is wasted work.
    static void storm(String name, boolean backoff, boolean spreadFirst, boolean dropExpired) {
        int clients = 10_000, timeout = 3_000, horizon = 180_000; Random r = new Random(37);
        long[] next = new long[clients], sentAt = new long[clients]; int[] tries = new int[clients]; boolean[] ok = new boolean[clients];
        for (int i = 0; i < clients; i++) next[i] = spreadFirst ? r.nextInt(10_000) : 0;
        PriorityQueue<long[]> due = new PriorityQueue<>(Comparator.comparingLong(x -> x[0]));     // [time, client]: when a client will (re)try
        for (int i = 0; i < clients; i++) due.add(new long[]{next[i], i});
        PriorityQueue<long[]> expire = new PriorityQueue<>(Comparator.comparingLong(x -> x[0]));  // [time, client, sentAt]
        ArrayDeque<long[]> q = new ArrayDeque<>(); int done = 0; long attempts = 0, wasted = 0, finish = -1;
        for (long t = 0; t < horizon && done < clients; t++) {
            while (!due.isEmpty() && due.peek()[0] <= t) {
                int i = (int) due.poll()[1]; if (ok[i]) continue;
                attempts++; tries[i]++; sentAt[i] = t; q.add(new long[]{i, t}); expire.add(new long[]{t + timeout, i, t});
            }
            while (!expire.isEmpty() && expire.peek()[0] <= t) {                 // the client gives up on that attempt and schedules a new one
                long[] e = expire.poll(); int i = (int) e[1]; if (ok[i] || sentAt[i] != e[2]) continue;
                long wait = backoff ? (long) (r.nextDouble() * Math.min(30_000, 1_000L << Math.min(tries[i], 5))) : 0;
                due.add(new long[]{t + wait, i});
            }
            if (dropExpired) while (!q.isEmpty() && t - q.peek()[1] >= timeout) q.poll();   // the server checks the deadline before doing the work
            long[] job = q.poll();
            if (job != null) {
                int i = (int) job[0];
                if (!ok[i] && sentAt[i] == job[1] && t - job[1] < timeout) { ok[i] = true; done++; if (done == clients) finish = t; }
                else wasted++;
            }
        }
        System.out.printf("   %-42s %-26s %,9d  %,d attempts%n", name, finish < 0 ? "NOT in 180 s (" + String.format("%,d", done) + " back)" : String.format("%.1f s", finish / 1000.0), attempts, wasted);
    }
}
```

Real output (JDK 21):

```text
1) Time from a flag change until each instance has it (seconds)
   method                                           p50     p99     max
   poll every 10 s                                  5.0     9.9    10.0
   poll every 30 s                                 15.0    29.7    30.0
   poll every 60 s                                 30.0    59.4    60.0
   poll every 30 s through a 60 s CDN cache        45.1    84.1    89.7
   streaming, 5 servers x 10,000 clients           0.35    0.61    0.63   (each server writes 20,000 messages/s)

2) One config server restarts: its 10,000 clients reconnect. The server can set up 1,000 connections/s
   (TLS + sending the snapshot); a client gives up on an attempt after 3 s and tries again.
   strategy                                   all back after              attempts  wasted server work
   retry at once, server serves oldest first  NOT in 180 s (3,000 back)    423,000  177,000 attempts
   retry at once, server drops expired ones   10.0 s                        22,000  0 attempts
   exponential backoff with full jitter       69.5 s                        46,658  36,658 attempts
   jittered first try (0-10 s) + backoff      10.1 s                        10,000  0 attempts
```

- **Polling delay is uniform up to the interval:** p50 is half the interval, p99 nearly all of it. A CDN cache in front adds its own age (45 s median, 90 s max here). Fine for remote config, too slow for a kill switch in an incident.
- **Streaming reached p99 in 0.61 s** with 5 servers each writing 20,000 messages a second. Send small patches with versions; resend the snapshot only on reconnect or a version gap.
- **The reconnect storm:** 10,000 clients reconnecting to a server that sets up 1,000 connections a second, giving up after 3 s:
  - **Retry at once, oldest first:** the server spent its time on attempts the clients had already abandoned; after 180 s only 3,000 were back, with 423,000 attempts and 177,000 wasted. It never recovers by itself (congestion collapse).
  - **Server drops expired attempts** (it checks each request's deadline before doing the work): everyone back in 10.0 s.
  - **Backoff with full jitter alone:** 69.5 s and 36,658 wasted attempts, because the first wave still filled the queue with doomed attempts.
  - **Jittered first try over 10 s + backoff:** 10.1 s, exactly 10,000 attempts, nothing wasted. Spread the load *before* it arrives.
- **Combine:** jitter on reconnect, exponential backoff with jitter, deadlines checked by the server, connection limits per server, and serving the snapshot from a cache or CDN so a reconnect is cheap.

## 10. Deep dive: guarded rollouts and automatic rollback
> **In one line:** turn the feature on for a small share, compare errors of flag-on users against flag-off users, and step up only while they look the same; roll back automatically when they don't.
>
> **Picture:** testing a new bridge with one lorry, then five, then a convoy, watching for cracks each time.

```java
import java.util.*;

// A release behind a flag: all at once vs a staged rollout (1% -> 5% -> 25% -> 50% -> 100%, 10 minutes each) that compares the
// error rate of users with the flag on against users with it off every minute and rolls back automatically.
// 2,000 requests/s, normal error rate 0.50%. 300 runs with different seeds per case; all numbers are made up but stated.
public class GuardedRollout {
    static final int RPM = 120_000; static final double BASE = 0.005;
    static int binom(Random r, int n, double p) {                               // exact binomial by jumping between successes (geometric gaps)
        if (p <= 0 || n <= 0) return 0; int k = 0; double lq = Math.log(1 - p); long i = -1;
        while (true) { i += 1 + (long) Math.floor(Math.log(1 - r.nextDouble()) / lq); if (i >= n) return k; k++; }
    }
    // returns {extra errors caused by the release, minute of rollback or -1, false alarm 0/1}
    static double[] staged(Random r, double bad, double zLimit, boolean stagedRollout) {
        double[] stages = stagedRollout ? new double[]{.01, .05, .25, .50, 1.0} : new double[]{1.0}; double extra = 0; int minute = 0;
        long[] winT = new long[2], winC = new long[2];                          // [requests, errors] within the current stage, treatment and control
        long[] allMin = new long[60]; int allIdx = 0; long allErr = 0, allReq = 0; Deque<long[]> win = new ArrayDeque<>();
        for (double share : stages) {
            winT[0] = winT[1] = winC[0] = winC[1] = 0;
            for (int m = 0; m < 10; m++, minute++) {
                int nt = (int) Math.round(RPM * share), nc = RPM - nt;
                int et = binom(r, nt, bad), ec = binom(r, nc, BASE); extra += nt * (bad - BASE);
                winT[0] += nt; winT[1] += et; winC[0] += nc; winC[1] += ec;
                if (stagedRollout && nc > 0) {                                  // two-proportion z-test on this stage so far
                    double pt = (double) winT[1] / winT[0], pc = (double) winC[1] / winC[0], pp = (double) (winT[1] + winC[1]) / (winT[0] + winC[0]);
                    double z = (pt - pc) / Math.sqrt(pp * (1 - pp) * (1.0 / winT[0] + 1.0 / winC[0]));
                    if (z > zLimit) return new double[]{extra, minute + 1, bad == BASE ? 1 : 0};
                } else {                                                        // no control group: a global alarm on the 5-minute error rate
                    win.add(new long[]{nt + nc, et + ec}); allReq += nt + nc; allErr += et + ec;
                    if (win.size() > 5) { long[] o = win.poll(); allReq -= o[0]; allErr -= o[1]; }
                    if (win.size() == 5 && (double) allErr / allReq > 2 * BASE) return new double[]{extra, minute + 1, bad == BASE ? 1 : 0};
                }
            }
        }
        if (!stagedRollout) for (int m = 10; m < 50; m++) extra += RPM * (bad - BASE);   // all at once: it stays on for the same 50 minutes unless the alarm fires
        return new double[]{extra, -1, 0};
    }
    public static void main(String[] a) {
        System.out.printf("%-26s %-16s %-17s %-22s %s%n", "new code's error rate", "rollout", "runs rolled back", "median rollback minute", "extra failed requests (median of 300 runs)");
        for (double bad : new double[]{0.020, 0.0075, 0.006}) for (int mode = 0; mode < 2; mode++) {
            Random r = new Random(4242); int caught = 0; double[] ex = new double[300]; List<Double> mins = new ArrayList<>();
            for (int s = 0; s < 300; s++) { double[] o = staged(r, bad, 3.0, mode == 1); ex[s] = o[0]; if (o[1] > 0) { caught++; mins.add(o[1]); } }
            Arrays.sort(ex); Collections.sort(mins);
            System.out.printf("%-26s %-16s %-17s %-22s %,10.0f%n", String.format("%.2f%% (normal 0.50%%)", bad * 100), mode == 1 ? "staged + z-test" : "all at once", caught + " of 300",
                    mins.isEmpty() ? "-" : String.format("%.0f", mins.get(mins.size() / 2)), ex[150]);
        }
        System.out.println("\nA release that is fine (0.50% errors) checked every minute: how often is it rolled back by mistake?");
        for (double z : new double[]{2.0, 3.0, 4.0}) {
            Random r = new Random(99); int falseAlarms = 0;
            for (int s = 0; s < 300; s++) falseAlarms += (int) staged(r, BASE, z, true)[2];
            System.out.printf("   roll back when z > %.1f: %3d of 300 good releases rolled back (%.1f%%)%n", z, falseAlarms, falseAlarms / 3.0);
        }
    }
}
```

Real output (JDK 21):

```text
new code's error rate      rollout          runs rolled back  median rollback minute extra failed requests (median of 300 runs)
2.00% (normal 0.50%)       all at once      300 of 300        5                           9,000
2.00% (normal 0.50%)       staged + z-test  300 of 300        1                              18
0.75% (normal 0.50%)       all at once      0 of 300          -                          15,000
0.75% (normal 0.50%)       staged + z-test  300 of 300        6                              18
0.60% (normal 0.50%)       all at once      0 of 300          -                           6,000
0.60% (normal 0.50%)       staged + z-test  300 of 300        16                             48

A release that is fine (0.50% errors) checked every minute: how often is it rolled back by mistake?
   roll back when z > 2.0: 101 of 300 good releases rolled back (33.7%)
   roll back when z > 3.0:  12 of 300 good releases rolled back (4.0%)
   roll back when z > 4.0:   1 of 300 good releases rolled back (0.3%)
```

- **A clearly bad release (2% errors):** all at once, a global 5-minute alarm caught it at minute 5 after **9,000** extra failed requests; staged with a z-test, it was rolled back in minute 1 at 1% with **18**.
- **A subtle one (0.75% or 0.60%):** the global alarm (error rate > 1%) **never fired**, so it ran for the whole 50 minutes (15,000 and 6,000 extra failures). Comparing flag-on with flag-off users caught both (in minute 6 and minute 16), because the control group cancels out normal ups and downs.
- **Checking every minute has a price:** for a release that was fine, z > 2 rolled back 33.7% of good releases, z > 3 4.0%, z > 4 0.3%. Each look is another chance of a false alarm (the "peeking" problem). Use a strict threshold, a minimum sample, or sequential tests designed for repeated looks (as I know it, the main experimentation tools do this).
- **Compare like with like:** the same time window, the same traffic mix; watch latency and business metrics too, not only errors.

## 11. Deep dive: when the flag service is down
> **In one line:** running instances keep their in-memory copy; the hard case is a **new** instance starting during the outage.
>
> **Picture:** the power is out at the radio station: radios already on keep playing their last song, but a radio switched on now hears nothing unless it has a recording.

```java
import java.util.*;

// The config service is down for 10 minutes in the middle of a rolling deploy. What do NEW instances use for their flags?
// 200 instances replaced one every 3 s from t = 0; outage from t = 60 s to t = 660 s; each instance serves 50 requests/s, and each request reads
// 10 of the 3,000 flags at random. Old instances keep the flags they already hold in memory in every option. 1,200 flags are served with a value different from the default written in the code; 12 flags changed
// after the container image was built. Instances poll every 30 s once the service is back. Made-up but stated numbers; fixed seed.
public class Outage {
    public static void main(String[] a) {
        int inst = 200, every = 3, outFrom = 60, outTo = 660, rps = 50, flags = 3_000, perReq = 10, poll = 30;
        boolean[] notDefault = new boolean[flags], changedSinceBuild = new boolean[flags]; Random r = new Random(3737);
        for (int i = 0; i < 1_200; i++) notDefault[i] = true;
        for (int i = 0; i < 12; i++) changedSinceBuild[1_190 + i] = true;     // some of the changed flags also differ from the code default
        String[] names = {"code defaults, start anyway", "refuse to start (readiness fails)", "last-known-good file on local disk", "snapshot baked into the image", "relay proxy in the cluster"};
        System.out.printf("%-36s %-22s %-28s %s%n", "what a new instance does", "started in the outage", "requests with a wrong flag", "deploy finished at");
        for (int s = 0; s < names.length; s++) {
            Random rr = new Random(42); long wrongReq = 0; int startedInOutage = 0; long finish = 0, t = 0;
            for (int k = 0; k < inst; k++) {
                long start = k == 0 ? 0 : t + every;                            // one instance after another, every 3 s
                boolean down = start >= outFrom && start < outTo;
                if (s == 1 && down) { start = outTo; down = false; }            // the deploy waits: this instance can't become ready until the service is back
                if (down) startedInOutage++;
                t = start; finish = start;
                if (!down || s == 1 || s == 4) continue;                         // fresh flags from the service or the relay: nothing wrong
                long until = outTo + (long) (rr.nextDouble() * poll);           // wrong values until the first successful poll after the outage
                boolean[] wrong = (s == 3) ? changedSinceBuild : notDefault;    // the disk is empty on a NEW instance, so options 0 and 2 both fall back to code defaults
                for (long sec = start; sec < until; sec++)
                    for (int q = 0; q < rps; q++) { boolean bad = false; for (int f = 0; f < perReq; f++) bad |= wrong[rr.nextInt(flags)]; if (bad) wrongReq++; }
            }
            System.out.printf("%-36s %-22s %-28s %d s%s%n", names[s], s == 1 ? "0 (the deploy waits)" : String.valueOf(startedInOutage), String.format("%,d", wrongReq), finish, s == 1 ? " (paused for the outage)" : "");
        }
        System.out.printf("%nfor scale: 200 instances x 50 requests/s over the 660 s = %,d requests in total%n", 200L * 50 * 660);
    }
}
```

Real output (JDK 21):

```text
what a new instance does             started in the outage  requests with a wrong flag   deploy finished at
code defaults, start anyway          180                    3,099,211                    597 s
refuse to start (readiness fails)    0 (the deploy waits)   0                            1197 s (paused for the outage)
last-known-good file on local disk   180                    3,099,211                    597 s
snapshot baked into the image        180                    122,478                      597 s
relay proxy in the cluster           180                    0                            597 s

for scale: 200 instances x 50 requests/s over the 660 s = 6,600,000 requests in total
```

- **Code defaults** made 3.1 million of the deploy's requests use at least one wrong flag value, because 1,200 flags had been switched away from their code default long ago. The defaults in code silently rot.
- **A last-known-good file on local disk doesn't help a new container:** its disk is empty, so it behaved exactly like code defaults here. It helps restarts on the same machine.
- **A snapshot baked into the image** was right except for the 12 flags changed after the build: 122,478 requests. Better, but stale exactly where it matters (recent changes, often kill switches).
- **Refusing to start** served nothing wrong but paused the deploy for the outage (finished at 1,197 s instead of 597 s), and, as I know it, also stops old instances from restarting after a crash: availability is tied to the flag service.
- **A relay proxy or cache inside the cluster** (or a snapshot in object storage refreshed on every change) gave new instances current values: 0 wrong. Keep code defaults *safe* (the old, known path), and alert when an SDK is serving stale or default values.

## 12. Safety: changes are production changes
> **In one line:** a flag flip can break production as badly as a deploy, so give it the same controls.
>
> **Picture:** the big red switches are behind a glass cover with a logbook next to them.

- Audit every change (who, when, before/after, reason); approvals for production; scheduled changes.
- Validate rules (types, ranges for config values, no rule that targets 100% by accident).
- Separate SDK keys per environment; client-side keys can only read their own evaluated results.
- Owners and expiry dates on release flags; reports of flags at 100% for more than N days; delete the flag **and** the dead code.
- Test both sides of a flag in CI; avoid flags depending on other flags (prerequisites) without a clear order.

## 13. Caching
> **In one line:** the SDK's memory is the main cache; everything else exists to refill it cheaply.
>
> **Picture:** a fridge in every flat, refilled from the corner shop, refilled from the warehouse.

- **SDK in-memory rules** (the source for every evaluation), plus last-known-good on disk where disks persist.
- **Snapshots behind a CDN** with `ETag`; short TTL or purge on change ([Day 33](day-33-content-delivery-network.md)).
- **Relay proxies** per cluster or region: fewer connections to the vendor, survive upstream outages.
- **Client-side evaluated results** cached on the device and refreshed on app start and on a timer.

## 14. Failures
> **In one line:** what breaks, and what the user sees.
>
> **Picture:** the incident board.

| Failure | What happens | Handling |
|---|---|---|
| Flag service down | running SDKs keep last values; new ones need a fallback | relay/cache; safe code defaults; alert on stale SDKs |
| Delivery server restart | thousands of reconnects | jitter, backoff, deadlines, cheap snapshots |
| A bad rule is published | many users get the wrong variation | validation, staged rollout, instant revert from the audit log |
| Out-of-order patches | an old value overwrites a new one | per-flag versions; ignore older patches |
| Client SDK key leaked | someone reads flag results | client keys see only evaluated results; rotate keys |
| Exposure events overload analytics | lost or delayed experiment data | batch, sample, deduplicate per user per flag per day |
| Two edits at once | one is lost | `If-Match` version, 409 on conflict |

## 15. Java built-ins used today, explained
> **In one line:** what the programs lean on.
>
> **Picture:** the toolbox under the switch panel.

| Built-in | What it does | Cost / watch out |
|---|---|---|
| `MessageDigest.getInstance("SHA-256")` | a well-mixed hash for bucketing | not thread-safe: one per thread; slower than MurmurHash but fine here |
| `String.hashCode()` | Java's built-in string hash | fine for `HashMap`, poorly mixed for bucketing (546 overlap) |
| `Math.floorMod(x, m)` | a non-negative remainder | `x % m` is negative for negative `x` |
| `Random(seed)` | repeatable random numbers | same seed, same simulation |
| geometric gaps `log(1-u)/log(1-p)` | exact binomial counts without one draw per request | O(number of errors) instead of O(requests) |
| `PriorityQueue<long[]>` by time | the event queue of a simulation | O(log n) per event |
| `ArrayDeque` | the server's FIFO queue of attempts | O(1) at both ends |
| `Arrays.sort` + index | percentiles | p99 = the 99% position |

## 16. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** the switches someone labelled wrong.

1. Calling the flag service over the network on every evaluation.
2. `Math.random()` per request, or hashing the user id without the flag key.
3. A weak hash checked only by a histogram.
4. Polling full snapshots with no `ETag`; sending full snapshots on every change.
5. Reconnecting all clients immediately with no jitter or backoff; servers that work on expired requests.
6. Code defaults that no longer match production values; no plan for new instances during an outage.
7. Turning features to 100% at once; global alarms only, with no flag-on vs flag-off comparison.
8. Rolling back on a noisy check every minute with a loose threshold.
9. Shipping all flag rules to browsers and phones.
10. Never deleting flags.
11. No audit, approvals or versions on edits.

## 17. Every-corner checklist
> **In one line:** questions to answer before saying "done".
>
> **Picture:** the electrician's checklist.

- Where is a flag evaluated, and does any request wait on the network for it?
- Is assignment sticky, and independent across flags? What id is hashed before and after login?
- How long until a change reaches 99% of instances? Of mobile apps?
- What happens when all streaming clients reconnect at once?
- What does a new instance use if the flag service is down? Are code defaults safe?
- How is a bad change detected and reverted, and how many users are hurt first?
- Who changed this flag, when, and why? Can two people overwrite each other?
- Which flags are stale, and who owns them?

## 18. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **Where should flags be evaluated?** In the SDK, in memory, from rules pushed to it; never a network call per evaluation (20 million/s in the estimate).
2. **How do you do a 10% rollout?** bucket = hash(flagKey + userId) mod 10,000 < 1,000, with a well-mixed hash.
3. **Why include the flag key in the hash?** So different flags pick different users: 1% overlap between two 10% rollouts instead of the same 10% in all.
4. **How do you increase a rollout without flipping users back?** Keep the hash and salt, raise the threshold; existing users stay in.
5. **Polling or streaming?** Streaming for fast changes (p99 0.61 s in the simulation), polling with `ETag` as a fallback; delay of polling ≈ up to one interval.
6. **How do you avoid a reconnect storm?** Jittered reconnects, exponential backoff with jitter, server-side deadlines, cheap cached snapshots.
7. **What if the flag service is down?** Running SDKs keep last values; new instances use a relay/cache or a fresh snapshot; safe defaults; alert on staleness.
8. **How do you roll back automatically?** Staged rollout; compare flag-on vs flag-off users each step; a strict threshold to avoid false alarms.
9. **Client-side flags?** Evaluate on the server, send only results; never ship rules or targets to an untrusted device.
10. **How do you handle concurrent edits?** Versions and `If-Match`; audit every change.
11. **What is flag debt?** Old flags and dead branches; owners, expiry dates, reports, and removing the code.
12. **How do you record experiment exposure?** Batched exposure events (flag, variation, user, time), deduplicated, sent asynchronously.

## 19. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the incident board.

1. **"Users in the 10% test say the new checkout appears and disappears."** Assignment isn't sticky: a random draw per request or an id that changes (session id). Hash a stable id with the flag key.
2. **Every experiment shows the same group of power users.** The hash ignores the flag key. Salt with the flag key (this reshuffles current rollouts: plan it).
3. **After a flag-service node restarts, the whole fleet's flag updates stop for minutes.** A reconnect storm: add jitter and backoff, let servers drop expired requests, serve snapshots from cache.
4. **During an outage a deploy turned an old feature back on.** New pods fell back to stale code defaults. Add a relay or snapshot fallback; update defaults; alert on default-served evaluations.
5. **A kill switch took a minute to work in an incident.** The SDKs poll every 60 s through a CDN. Stream changes, or at least poll kill switches more often and purge the CDN on change.
6. **A good feature keeps getting rolled back automatically.** The check runs every minute with a loose threshold: raise it, require a minimum sample, or use a sequential test.

## 20. Practice tasks
> **In one line:** do the practice set.
>
> **Picture:** the past papers.

**Practice:** [Day 37 practice problems](day-37-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems.

## 21. Quick revision
> **In one line:** the flag service on one card.
>
> **Picture:** the sticky note on the switch panel.

- Control plane (edits, audit, versions) → change events → delivery (stream + snapshot) → SDK evaluates in memory.
- Bucket = well-mixed hash(flag key + id) mod 10,000; sticky; raise the threshold to grow; salted 9,976 vs unsalted 100,060 vs `String.hashCode` 546 users in two 10% rollouts.
- Polling: delay up to one interval (p99 29.7 s at 30 s); `ETag`/304; streaming p99 0.61 s.
- Reconnects: jitter + backoff + server deadlines (collapse: 3,000 of 10,000 back after 180 s; jittered + backoff: 10.1 s).
- Staged rollout with flag-on vs flag-off comparison: 18 vs 9,000 extra failures; subtle bugs invisible to global alarms; z > 3 still rolled back 4% of good releases when checked every minute.
- Outage: running SDKs keep values; new instances need a relay or fresh snapshot; code defaults rot (3.1 M wrong requests in the toy).
- Audit, approvals, versions; owners and expiry dates; delete old flags.
