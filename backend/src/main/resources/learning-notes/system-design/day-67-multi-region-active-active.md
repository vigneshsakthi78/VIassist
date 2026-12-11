# System Design Day 67: A Multi-Region Active-Active Service (how one user-profile service takes reads and writes in three regions at once: 60,000 writes a second ship 123 MB/s across regions; last-writer-wins on wall clocks with a 100 ms clock spread let 41 writes lose to the very value they had replaced, hybrid logical clocks made that 0, but both lost about 190 of 44,794 counter increments that a CRDT counter or a home region kept; an async region that died lost 2,199 acknowledged writes at 100 ms mean lag where waiting for one other region lost none but cost p50 147 ms; and, timed, one thread applied 6.08–7.34 million replicated writes a second)

**Goal:**
- Design a service (user profiles, settings, carts, sessions) that runs **active-active** in three regions: every region serves reads and writes for nearby users, data replicates between regions, and losing a whole region doesn't stop the service. Cover replication (async, semi-sync, consensus), conflict handling (**last-writer-wins**, **hybrid logical clocks**, **version vectors**, **CRDTs**, **home-region ownership**), read-your-writes across regions, failover (detection, DNS, **RPO** and **RTO**), and capacity for a lost region.
- Know the trade-offs: write latency against data loss, availability against one agreed order, and when a piece of data must not be active-active at all.
- Ready for: "Design a multi-region service", "Active-active or active-passive?", "How do you resolve write conflicts across regions?", "What's your RPO and RTO?", "How much capacity do you need to lose a region?", "Why did my user's update disappear?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Nothing ran across real regions: the round trips (75, 120 and 190 ms), the clock offsets, the extra replication delay and the traffic are assumptions fed to simulations. What I say about real databases (DynamoDB global tables, Cassandra, Spanner, CockroachDB, MySQL semi-sync) and DNS behaviour is as I know them.
- `MrEstimates`, `ReplSim` and `FailoverSim` print the same output every run: the same md5 on 6 runs (`8acd413d`, `e3677103` and `70f019ee`), and the pasted output is a 7th. Their randomness is seeded.
- `MrBench` times real hash-map work; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Its counts (keys, merged versions) don't depend on timing and were the same in every run.
- **What I changed after a run:**
  - My first `ReplSim` workload was too sparse: writes to the same user were seconds apart, far longer than the replication delay, so no strategy lost anything and the comparison showed nothing. I made it denser (300 users, about 1.7 operations per user a second) so that writes of one user do overlap with replication.
  - I first counted "lost to an earlier write" in each region as writes were applied. In home-region mode that counted normal events (a replication message overtaken by a later one and correctly ignored), so the three modes weren't measured the same way. Every mode is now judged on its final order: each user's writes in real-time order, pair by pair (section 8).
  - `FailoverSim` first added eu-west's return trip to every semi-sync write, even when ap-south confirmed first; it now uses whichever confirmation arrives back first.
  - `MrBench`'s counter first added each message's delta, which isn't how a state-based CRDT merges; messages now carry the region's slot value and the receiver keeps the larger.
- **What the runs showed:**
  - **Size and bandwidth:** 300 M profiles of 2 KB are 0.61 TB, 5.53 TB stored with 3 copies in each of 3 regions; 60,000 writes a second of 1 KB change records to 2 other regions are 123 MB/s (0.98 Gbit/s).
  - **Latency:** a local commit is about 3 ms; waiting for one other region costs at least 75 ms from us-east and eu-west and 120 ms from ap-south.
  - **Conflicts (300,000 operations, 105,115 pairs of consecutive profile writes):** LWW on wall clocks ordered 389 pairs against real time, 41 of them where the later write had replaced the earlier one; LWW on hybrid logical clocks 302 and 0; home-region ownership 510 and 0. Treating a counter as a register lost 192 and 187 of 44,794 increments under the two LWW modes and none with a home region; a CRDT counter lost none in every mode.
  - **Reading your own write from another region:** stale 81% of the time within 100 ms of the write, about 2% at 0.1–1 s, never after 1 s.
  - **Failover:** at 20,000 writes a second, async replication lost 868, 2,199 and 11,093 acknowledged writes at mean lags of 10, 100 and 1,000 ms; semi-sync lost none at p50 85, 147 and 481 ms per write. Detection with 3 failed checks 10 s apart took p50 26.0 s, and clients moved after p50 55.9 s, p99 87.5 s with a 60 s DNS TTL.
  - **Capacity:** regions built for 50% of global peak run 67% busy and reach 100% after a failover; built for 40%, 125% (overloaded).
  - **Timed:** applying 2,000,000 replicated writes on one thread ran 6.08–7.34 million a second with LWW, 4.25–5.48 million with version vectors and 5.40–6.65 million with CRDT counter slots.
- It builds on [Day 5](day-05-cap-pacelc-consistency.md) (CAP and PACELC), [Day 24](day-24-distributed-key-value-store.md) (replication, quorums and version vectors in one region), [Day 59](day-59-change-data-capture-pipeline.md) (shipping a change stream), [Day 63](day-63-service-discovery-and-health-checking.md) (health checks) and [Day 51](day-51-load-balancer.md); LLD [Day 66](../low-level-design/day-66-crdt-counters-registers-and-sets.md) builds the CRDTs used here, and backend [Day 37](../backend/day-37-dates-times-time-zones.md) covers clocks.

---

## 1. The problem
> **In one line:** let users anywhere read and write with local latency, keep every region's copy converging, and survive a whole region going away.
>
> **Picture:** three branch offices of one bank, each with its own copy of the customer files, posting updates to each other by courier; a customer can walk into any branch.

With one primary region, users far away pay a cross-ocean round trip for every write, and losing that region means an outage until a standby is promoted. **Active-active** puts a full copy in each region and lets each accept writes. That buys local latency and availability, and costs the one thing a single primary gave for free: an agreed order of writes. Two regions can accept conflicting writes to the same record before either hears of the other, and the design must say what happens then.

## 2. Key definitions
> **In one line:** the words of multi-region design.
>
> **Picture:** the labels on the couriers' envelopes.

- **Active-passive:** one region takes writes, the others are standbys (they may serve reads). **Active-active:** every region takes writes.
- **Async replication:** a write is acknowledged after the local commit and shipped later. **Semi-sync:** acknowledged once at least one other region has it. **Synchronous / consensus:** acknowledged once a majority of regions agree on its place in the order (Raft or Paxos across regions).
- **Replication lag:** how far behind a region is in applying another region's writes.
- **RPO (recovery point objective):** how much acknowledged data you may lose in a disaster. **RTO (recovery time objective):** how long until service is back.
- **Last-writer-wins (LWW):** each write carries a timestamp; the highest wins, ties broken by region id.
- **Hybrid logical clock (HLC):** a timestamp that follows physical time but never goes backwards and is always above any timestamp the region has seen, so a write made after seeing another always gets a larger one.
- **Version vector:** one counter per region; it tells whether one version descends from another or whether they are **concurrent** (siblings to merge).
- **CRDT:** a data type whose merge is commutative, associative and idempotent, so all replicas converge with no coordination (a counter with a slot per region, merged by max).
- **Home region (ownership):** each record belongs to one region, which orders its writes; other regions forward writes to it.
- **Read-your-writes:** after you write, you see your write, even from another region.

## 3. Step 1: requirements
> **In one line:** local reads and writes everywhere, convergence within a second, and no full outage when a region dies.
>
> **Picture:** the bank's promise on the door of every branch.

**Functional:**
- Read and update a user's profile and settings; increment counters (for example a profile's view count or a loyalty balance).
- A user may use the service from any region (travel, a second device, a VPN).
- Usernames and email addresses are unique across the world.

**Non-functional (assumed):**
- 300 M users, 2 KB a profile; 600,000 reads and 60,000 writes a second at global peak, spread over us-east, eu-west and ap-south.
- p99 under 50 ms for reads and ordinary writes in the user's region.
- Regions converge within about a second; a user sees their own write at once, wherever they read.
- Losing a region: service back within about 90 s for its users; profile updates lost in a disaster are acceptable if rare and few; uniqueness and money are never wrong.

## 4. Step 2: estimates
> **In one line:** the data and bandwidth are modest; the hard numbers are the round trips, which decide what can be synchronous.
>
> **Picture:** the courier's timetable between the branches.

```java
public class MrEstimates {                                                      // back-of-envelope numbers for a three-region active-active profile service; every input is an assumption
    public static void main(String[] a) {
        String[] reg = { "us-east", "eu-west", "ap-south" };
        int[][] rtt = { { 0, 75, 190 }, { 75, 0, 120 }, { 190, 120, 0 } };      // assumed round trips in ms, roughly typical public numbers
        long users = 300_000_000L, profileBytes = 2_048; int inRegionCopies = 3, regions = 3;
        double peakWrites = 60_000, peakReads = 600_000, changeRecord = 1_024;
        System.out.printf("data: %,d users x %,d B = %.2f TB once; x %d copies in a region x %d regions = %.2f TB stored%n",
            users, profileBytes, users * profileBytes / 1e12, inRegionCopies, regions, users * profileBytes * inRegionCopies * regions / 1e12);
        double repl = peakWrites * (regions - 1) * changeRecord;
        System.out.printf("replication: %,.0f writes/s x %d other regions x %,.0f B = %.0f MB/s (%.2f Gbit/s) leaving the regions in total at peak%n", peakWrites, regions - 1, changeRecord, repl / 1e6, repl * 8 / 1e9);
        System.out.println("write latency, from each region:");
        for (int r = 0; r < 3; r++) {
            int near = Integer.MAX_VALUE, far = 0; for (int s = 0; s < 3; s++) if (s != r) { near = Math.min(near, rtt[r][s]); far = Math.max(far, rtt[r][s]); }
            System.out.printf("  %-8s  local commit ~%d ms | wait for one other region (2 of 3) >= %d ms | wait for both >= %d ms%n", reg[r], 3, near, far);
        }
        double share = peakReads / regions;
        System.out.printf("capacity: each region serves 1/3 of peak (%,.0f reads/s); if one region fails, the other two serve 1/2 each (%,.0f reads/s)%n", share, peakReads / 2);
        System.out.printf("  so each region must be built for %,.0f reads/s and runs at %.0f%% of that on a normal day%n", peakReads / 2, 100.0 * share / (peakReads / 2));
        for (double lagMs : new double[]{ 100, 1_000, 10_000 })
            System.out.printf("RPO with async replication: a region taking %,.0f writes/s that fails with %,.0f ms of lag loses about %,.0f acknowledged writes%n", peakWrites / regions, lagMs, peakWrites / regions * lagMs / 1000);
        int detect = 3 * 10, ttl = 60;
        System.out.printf("RTO, DNS failover: 3 failed health checks 10 s apart (%d s) + a DNS TTL of %d s = about %d s before most clients move; anycast or a global load balancer skips the TTL%n", detect, ttl, detect + ttl);
    }
}
```

Real output (JDK 21):

```text
data: 300,000,000 users x 2,048 B = 0.61 TB once; x 3 copies in a region x 3 regions = 5.53 TB stored
replication: 60,000 writes/s x 2 other regions x 1,024 B = 123 MB/s (0.98 Gbit/s) leaving the regions in total at peak
write latency, from each region:
  us-east   local commit ~3 ms | wait for one other region (2 of 3) >= 75 ms | wait for both >= 190 ms
  eu-west   local commit ~3 ms | wait for one other region (2 of 3) >= 75 ms | wait for both >= 120 ms
  ap-south  local commit ~3 ms | wait for one other region (2 of 3) >= 120 ms | wait for both >= 190 ms
capacity: each region serves 1/3 of peak (200,000 reads/s); if one region fails, the other two serve 1/2 each (300,000 reads/s)
  so each region must be built for 300,000 reads/s and runs at 67% of that on a normal day
RPO with async replication: a region taking 20,000 writes/s that fails with 100 ms of lag loses about 2,000 acknowledged writes
RPO with async replication: a region taking 20,000 writes/s that fails with 1,000 ms of lag loses about 20,000 acknowledged writes
RPO with async replication: a region taking 20,000 writes/s that fails with 10,000 ms of lag loses about 200,000 acknowledged writes
RTO, DNS failover: 3 failed health checks 10 s apart (30 s) + a DNS TTL of 60 s = about 90 s before most clients move; anycast or a global load balancer skips the TTL
```

What it says:
- **The data is small** (0.61 TB once), so every region can hold a full copy; this is a latency and availability design, not a sharding one.
- **Replication is 123 MB/s** at peak in total, under 1 Gbit/s: cross-region bandwidth costs money, but it isn't a limit.
- **Any synchronous step costs a round trip:** at least 75 ms for one other region and up to 190 ms for both. Against a 50 ms write budget, ordinary writes must commit locally and replicate async; only writes that must be exact pay the round trip (section 12).
- **Capacity:** with 3 regions each region must serve half the peak after a failure, so it runs at 67% of what it was built for on a normal day.
- **RPO and RTO:** async replication loses roughly lag × write rate (2,000 writes at 100 ms of lag); DNS failover takes about 90 s. `FailoverSim` checks both (section 9). The RPO line ignores the base network delay, so the simulation loses somewhat more.

## 5. Step 3: the API
> **In one line:** ordinary reads and writes, plus a token that carries "what you have seen" from region to region.
>
> **Picture:** a receipt the customer shows at the next branch.

```text
GET   /users/{id}/profile              header X-Min-Version: <token>   → 200 { profile, version_token }
PATCH /users/{id}/profile              { displayName: "..." }  If-Match: <token>   → 200 { version_token } | 412 conflict
POST  /users/{id}/counters/{name}:add  { delta: 1, request_id }           → 200 { value }
POST  /usernames                        { name, user_id }  (global, linearizable)  → 201 | 409 taken
```

- `version_token` encodes the write's HLC timestamp or version vector. A region that hasn't applied it yet waits briefly, forwards the read, or answers from the home region (section 10).
- Counter changes are **operations** (`add 1`), not new values, so they can merge; `request_id` makes retries safe.
- Global uniqueness is a different API on purpose: it goes to a consensus-backed store and costs a cross-region round trip.

## 6. Step 4: the data model
> **In one line:** a full copy per region, every record tagged with its version metadata, and a durable outbound log per region.
>
> **Picture:** each branch's files, each sheet stamped with when and where it was last changed.

- **Profile record:** user id, fields, `home_region`, and either an HLC timestamp with the writing region (LWW per field, or per record) or a version vector.
- **Counters:** a slot per region (`{us-east: 41, eu-west: 7, ap-south: 0}` plus a slot for decrements); the value is the sum; merge takes the max of each slot (LLD [Day 66](../low-level-design/day-66-crdt-counters-registers-and-sets.md)).
- **Tombstones:** a delete is a versioned write too, kept long enough that a late replicated update can't resurrect the record.
- **Replication log:** each region's committed changes in commit order, with a position per destination region, so a region that comes back resumes where it stopped (CDC, [Day 59](day-59-change-data-capture-pipeline.md)).
- **Global tables:** usernames and emails in a consensus store spanning the three regions.

## 7. Step 5: the high-level design
> **In one line:** geo-routing sends users to the nearest healthy region; each region is a complete stack; replicators ship change logs to the other two.
>
> **Picture:** three full branches with couriers running between every pair, and a sign at the airport sending customers to the nearest open one.

```text
users ──► GeoDNS / anycast global load balancer (health-checked) ──► nearest healthy region
   region (x3): [ stateless API ] ──► [ regional database: 3 replicas, local quorum commit ]
                                   ──► change log ──► replicator ──► the other two regions (async)
                                   ◄── replicator ◄── changes from the other two (apply with the conflict rule)
   global: consensus store for usernames / emails (one vote per region; a write needs 2 of 3)
```

- **Inside a region** the database is replicated as on [Day 24](day-24-distributed-key-value-store.md); a local quorum commit survives one machine or one zone.
- **Between regions** replication is async and every region applies the same deterministic conflict rule, so all three converge on the same value once the same writes have arrived.
- **Routing:** GeoDNS or anycast picks the nearest region; a user's session can stick to one region so their own writes are local (section 10).

## 8. Deep dive: what each conflict rule loses
> **In one line:** wall-clock LWW can throw away a write in favour of the value it replaced; hybrid clocks fix that; no register rule saves a read-modify-write counter; a home region or a CRDT does.
>
> **Picture:** two branches update the same customer file a moment apart; when the couriers cross, each branch must decide which sheet to keep, and the stamps on the sheets are all they have.

`ReplSim` plays 300,000 operations by 300 users through three regions with the assumed round trips. 90% of a user's operations come from their home region (user id mod 3). Each replication message takes half the round trip plus an exponential wait averaging 30 ms. Region clocks are off by 0, +40 and −60 ms. Half the operations are reads, 35% profile writes and 15% counter increments, done the naive way: read the local value, add one, write it back. The same operations run under three rules:
- **LWW, wall clocks:** a write's timestamp is the region's (skewed) clock.
- **LWW, HLC:** the timestamp is max(clock, last seen + 1), and a region moves its HLC forward whenever it applies a remote write.
- **Home-region ownership:** writes go to the user's home region, which numbers them in arrival order; the client waits for that.

For the judgement, each user's profile writes are listed in real-time order, and every pair of consecutive writes is checked against the final order. A pair "ordered against real time" means the earlier write won over the later one. A pair where "the later write had replaced the earlier one" means the later write was made in a region that had already applied the earlier one, so its author saw the old value and changed it, and the change was still lost.

```java
import java.util.*;

public class ReplSim {                                                          // three regions, async replication, skewed clocks: what each conflict strategy loses, and what it costs
    static final int R = 3, USERS = 300, OPS = 300_000; static final int[][] RTT = { { 0, 75, 190 }, { 75, 0, 120 }, { 190, 120, 0 } };
    static final double[] SKEW = { 0, 40, -60 };                                // assumed clock offsets of the regions, ms
    record Op(double t, int user, int region, int kind) { }                     // kind 0 read, 1 set the profile, 2 increment the counter
    static List<Op> ops() {
        Random r = new Random(67); List<Op> l = new ArrayList<>(); double t = 0;
        for (int i = 0; i < OPS; i++) {
            t += -Math.log(1 - r.nextDouble()) * 2;                             // ~500 operations a second, ~1.7 per user per second
            int u = r.nextInt(USERS), home = u % R, reg = r.nextDouble() < 0.9 ? home : (home + 1 + r.nextInt(R - 1)) % R;   // 10% from another region (travel, a second device)
            double k = r.nextDouble(); l.add(new Op(t, u, reg, k < 0.5 ? 0 : k < 0.85 ? 1 : 2));
        }
        return l;
    }
    static final class W { int id, user, origin; boolean counter; long ts; int tie; long value; int pred = -1; double issued; }
    static boolean newer(W a, W b) { return b == null || a.ts > b.ts || (a.ts == b.ts && a.tie > b.tie); }
    static void run(String name, int mode, List<Op> ops) {                    // mode 0 LWW wall clock, 1 LWW hybrid logical clock, 2 home-region ownership
        Random net = new Random(670); PriorityQueue<double[]> q = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Double.compare(x[0], y[0]) : Double.compare(x[3], y[3]));
        W[][] prof = new W[R][USERS], cnt = new W[R][USERS]; long[][][] crdt = new long[R][USERS][R]; long[] hlc = new long[R], homeSeq = new long[USERS];
        List<W> ws = new ArrayList<>(); BitSet[] applied = { new BitSet(), new BitSet(), new BitSet() }; int[] lastWrite = new int[USERS]; Arrays.fill(lastWrite, -1);
        long[] lat = new long[OPS]; int nl = 0, incs = 0; int[] staleB = new int[3], movedB = new int[3]; double seq = 0;
        int oi = 0;
        while (oi < ops.size() || !q.isEmpty()) {
            boolean takeOp = oi < ops.size() && (q.isEmpty() || ops.get(oi).t() <= q.peek()[0]);
            if (!takeOp) {                                                      // a delivery: {time, region, write id, seq, home-arrival flag}
                double[] e = q.poll(); int reg = (int) e[1]; W w = ws.get((int) e[2]);
                if (e[4] == 1) {                                                // arrived at the home region: order it there, then replicate
                    w.ts = ++homeSeq[w.user]; w.tie = 0;
                    if (w.counter) { W c = cnt[reg][w.user]; w.value = (c == null ? 0 : c.value) + 1; }
                    apply(reg, w, prof, cnt, applied); for (int s = 0; s < R; s++) if (s != reg) q.add(new double[]{ e[0] + RTT[reg][s] / 2.0 + exp(net, 30), s, w.id, seq++, 0 });
                    continue;
                }
                if (mode == 1) hlc[reg] = Math.max(hlc[reg], w.ts);
                apply(reg, w, prof, cnt, applied); continue;
            }
            Op o = ops.get(oi++); int reg = o.region();
            if (o.kind() == 0) {                                                // a read: does this region show the user's own latest write?
                int lw = lastWrite[o.user()];
                if (lw >= 0 && ws.get(lw).origin != reg) {
                    double gap = o.t() - ws.get(lw).issued; int b = gap < 100 ? 0 : gap < 1000 ? 1 : 2; movedB[b]++;
                    if (!applied[reg].get(lw)) staleB[b]++;
                }
                continue;
            }
            W w = new W(); w.id = ws.size(); w.user = o.user(); w.origin = reg; w.counter = o.kind() == 2; w.issued = o.t(); ws.add(w); lastWrite[o.user()] = w.id;
            if (w.counter) { incs++; crdt[reg][o.user()][reg]++; }
            if (mode == 2) {                                                    // forward to the home region; the client waits for it
                int home = o.user() % R; lat[nl++] = 3 + RTT[reg][home];
                if (!w.counter && prof[reg][o.user()] != null) w.pred = prof[reg][o.user()].id;
                q.add(new double[]{ o.t() + (home == reg ? 0 : RTT[reg][home] / 2.0 + exp(net, 30)), home, w.id, seq++, 1 });
                continue;
            }
            long phys = (long) ((o.t() + SKEW[reg]) * 1000);                    // microseconds
            w.ts = mode == 0 ? phys : (hlc[reg] = Math.max(phys, hlc[reg] + 1)); w.tie = reg;
            if (w.counter) { W c = cnt[reg][o.user()]; w.value = (c == null ? 0 : c.value) + 1; }   // read the local value, add one, write it back
            else if (prof[reg][o.user()] != null) w.pred = prof[reg][o.user()].id;   // the value this write replaces where it was made
            apply(reg, w, prof, cnt, applied); lat[nl++] = 3;
            for (int s = 0; s < R; s++) if (s != reg) q.add(new double[]{ o.t() + RTT[reg][s] / 2.0 + exp(net, 30), s, w.id, seq++, 0 });
        }
        for (int s = 1; s < R; s++) for (int u = 0; u < USERS; u++) if (prof[s][u] != prof[0][u] || cnt[s][u] != cnt[0][u]) throw new AssertionError("not converged");
        int[] lastProf = new int[USERS]; Arrays.fill(lastProf, -1); int keys = 0, notLast = 0; long kept = 0;
        for (W w : ws) if (!w.counter) lastProf[w.user] = w.id;
        for (int u = 0; u < USERS; u++) {
            if (lastProf[u] >= 0) { keys++; if (prof[0][u].id != lastProf[u]) notLast++; }
            if (cnt[0][u] != null) kept += cnt[0][u].value;
        }
        long crdtSum = 0; for (int u = 0; u < USERS; u++) for (int s = 0; s < R; s++) { long m = 0; for (int x = 0; x < R; x++) m = Math.max(m, crdt[x][u][s]); crdtSum += m; }
        long[] l = Arrays.copyOf(lat, nl); Arrays.sort(l); long remote = Arrays.stream(l).filter(x -> x > 3).count();
        Map<Integer, List<W>> byUser = new HashMap<>(); for (W w : ws) if (!w.counter) byUser.computeIfAbsent(w.user, k -> new ArrayList<>()).add(w);
        int pairs = 0, inverted = 0, causalInv = 0;                            // consecutive writes of one user, in real time: does the final order agree?
        for (List<W> l2 : byUser.values()) for (int i = 0; i + 1 < l2.size(); i++) { W x = l2.get(i), y = l2.get(i + 1); pairs++; if (newer(x, y)) { inverted++; if (y.pred == x.id) causalInv++; } }
        System.out.printf("%-26s profile: %,d pairs of consecutive writes; ordered against real time %,d, of which the later write had replaced the earlier one %,d; final value not the last write %d of %d users%n",
            name, pairs, inverted, causalInv, notLast, keys);
        System.out.printf("%-26s counter as a register: %,d of %,d increments lost | write latency p50 %d ms, p99 %d ms, %.1f%% cross-region%n", "", incs - kept, incs, l[nl / 2], l[(int) (nl * 0.99)], 100.0 * remote / nl);
        System.out.printf("%-26s reads of your own write from another region: stale %s; a CRDT counter (a slot per region, merged by max) lost %d%n", "", buckets(staleB, movedB), incs - crdtSum);
    }
    static String buckets(int[] s, int[] m) { String[] n = { "< 100 ms after it", "0.1-1 s", "> 1 s" }; StringBuilder b = new StringBuilder();
        for (int i = 0; i < 3; i++) b.append(i > 0 ? ", " : "").append(String.format("%s %d of %d (%.0f%%)", n[i], s[i], m[i], m[i] == 0 ? 0 : 100.0 * s[i] / m[i])); return b.toString(); }
    static double exp(Random r, double mean) { return -Math.log(1 - r.nextDouble()) * mean; }
    static void apply(int reg, W w, W[][] prof, W[][] cnt, BitSet[] applied) { W[][] t = w.counter ? cnt : prof; if (newer(w, t[reg][w.user])) t[reg][w.user] = w; applied[reg].set(w.id); }
    public static void main(String[] a) {
        List<Op> ops = ops(); System.out.printf("%,d operations by %,d users over %.0f simulated seconds; 90%% from the user's home region; clock offsets %s ms; one-way delay = RTT/2 + an exponential wait (mean 30 ms)%n", OPS, USERS, ops.get(OPS - 1).t() / 1000, Arrays.toString(SKEW));
        run("LWW, wall clocks", 0, ops); run("LWW, hybrid logical clocks", 1, ops); run("home-region ownership", 2, ops);
    }
}
```

Real output (JDK 21):

```text
300,000 operations by 300 users over 601 simulated seconds; 90% from the user's home region; clock offsets [0.0, 40.0, -60.0] ms; one-way delay = RTT/2 + an exponential wait (mean 30 ms)
LWW, wall clocks           profile: 105,115 pairs of consecutive writes; ordered against real time 389, of which the later write had replaced the earlier one 41; final value not the last write 3 of 300 users
                           counter as a register: 192 of 44,794 increments lost | write latency p50 3 ms, p99 3 ms, 0.0% cross-region
                           reads of your own write from another region: stale < 100 ms after it 1721 of 2121 (81%), 0.1-1 s 236 of 13655 (2%), > 1 s 0 of 11790 (0%); a CRDT counter (a slot per region, merged by max) lost 0
LWW, hybrid logical clocks profile: 105,115 pairs of consecutive writes; ordered against real time 302, of which the later write had replaced the earlier one 0; final value not the last write 1 of 300 users
                           counter as a register: 187 of 44,794 increments lost | write latency p50 3 ms, p99 3 ms, 0.0% cross-region
                           reads of your own write from another region: stale < 100 ms after it 1721 of 2121 (81%), 0.1-1 s 236 of 13655 (2%), > 1 s 0 of 11790 (0%); a CRDT counter (a slot per region, merged by max) lost 0
home-region ownership      profile: 105,115 pairs of consecutive writes; ordered against real time 510, of which the later write had replaced the earlier one 0; final value not the last write 0 of 300 users
                           counter as a register: 0 of 44,794 increments lost | write latency p50 3 ms, p99 193 ms, 10.0% cross-region
                           reads of your own write from another region: stale < 100 ms after it 1724 of 2121 (81%), 0.1-1 s 294 of 13655 (2%), > 1 s 0 of 11790 (0%); a CRDT counter (a slot per region, merged by max) lost 0
```

What it shows:
- **Wall-clock LWW lost 41 updates to the very value they replaced.** A user writes in eu-west (clock +40 ms), then, from ap-south (clock −60 ms), changes that value; the second write's timestamp is lower, so every region keeps the old value. No error is raised anywhere. The final value was not the user's last write for 3 of 300 users.
- **HLC made those 0:** a region that has applied a write always stamps its next write higher. The 302 remaining pairs are **concurrent** writes (neither region had seen the other's), which some rule must order; "real time" between two regions is not something either can observe.
- **Home-region ownership had the most pairs against real time (510)** and still the best result: the home orders writes by when they *arrive*, so a write made 50 ms later in the home region beats one made earlier far away. None was a lost update of something the writer had seen, and every user's final value was their last write. Its cost is latency: the 10% of writes made away from home waited a round trip (p99 193 ms).
- **A counter stored as a register lost increments under both LWW rules** (192 and 187 of 44,794): two regions read 7, both write 8. HLC doesn't help, because the problem isn't the order, it's that one write overwrites the other. A home region (one writer) or a **CRDT counter** (a slot per region, merged by max) lost none.
- **Stale reads are about timing, not the rule:** a user who wrote and then read from another region within 100 ms saw the old value 81% of the time; after a second, never. Section 10 fixes this with routing and tokens.

## 9. Deep dive: losing a region
> **In one line:** async replication loses what was in flight, waiting for one other region loses nothing but costs a round trip on every write, and moving traffic takes tens of seconds.
>
> **Picture:** a branch burns down; whatever the couriers hadn't collected is gone, and customers keep walking to it until the airport sign changes.

`FailoverSim` sends 20,000 writes a second to us-east for 10 s and kills it at 10 s. Each write reaches eu-west and ap-south after half the round trip plus an exponential lag. A write is lost if neither had it when us-east died. Then it simulates detection (health checks every 10 s, 3 failures in a row, a 2 s timeout) and clients following a DNS change (TTL 60 s), and the load on the survivors.

```java
import java.util.*;

public class FailoverSim {                                                      // a region fails: acknowledged writes lost with async replication, the cost of waiting for one other region, and how long until traffic moves
    static double exp(Random r, double mean) { return -Math.log(1 - r.nextDouble()) * mean; }
    public static void main(String[] a) {
        double rate = 20.0, failAt = 10_000;                                    // us-east takes 20 writes per ms (20,000 a second) and dies at 10 s
        double[] toOthers = { 75 / 2.0, 190 / 2.0 };                            // one-way base delay to eu-west and ap-south, ms
        System.out.println("us-east takes 20,000 writes/s and fails at t = 10 s; each write ships to eu-west and ap-south after RTT/2 + an exponential lag:");
        for (double lag : new double[]{ 10, 100, 1_000 }) {
            Random r = new Random(6700 + (long) lag); int writes = 0, lost = 0; double[] semi = new double[400_000]; int ns = 0; double t = 0;
            while ((t += exp(r, 1 / rate)) < failAt) {
                writes++; double first = Double.MAX_VALUE, ack = Double.MAX_VALUE;
                for (double base : toOthers) { double arrive = base + exp(r, lag); first = Math.min(first, arrive); ack = Math.min(ack, arrive + base); }
                if (t + first > failAt) lost++;                                 // acknowledged locally, but no other region had it when us-east died
                if (ns < semi.length) semi[ns++] = 3 + ack;                     // semi-sync: wait until the first region's confirmation is back
            }
            double[] s = Arrays.copyOf(semi, ns); Arrays.sort(s);
            System.out.printf("  mean lag %,6.0f ms: async lost %,6d of %,d acknowledged writes | semi-sync lost 0, its write latency p50 %.0f ms, p99 %.0f ms (async: ~3 ms)%n", lag, lost, writes, s[ns / 2], s[(int) (ns * 0.99)]);
        }
        Random r = new Random(6767); int n = 100_000; double[] det = new double[n], moved = new double[n];
        for (int i = 0; i < n; i++) {
            double phase = r.nextDouble() * 10;                                 // the failure lands somewhere between two health checks 10 s apart
            det[i] = phase + 2 * 10 + r.nextDouble() * 2;                       // 3 failed checks in a row (each times out within 2 s)
            moved[i] = det[i] + r.nextDouble() * 60;                            // then a client's cached DNS answer expires somewhere within the 60 s TTL
        }
        Arrays.sort(det); Arrays.sort(moved);
        System.out.printf("detection (checks every 10 s, 3 failures, 2 s timeout): p50 %.1f s, p99 %.1f s | a client moved (DNS TTL 60 s): p50 %.1f s, p99 %.1f s%n", det[n / 2], det[(int) (n * 0.99)], moved[n / 2], moved[(int) (n * 0.99)]);
        System.out.println("load on the survivors when us-east's third of the traffic moves to them:");
        for (double built : new double[]{ 0.40, 0.50, 0.67 }) {                 // what each region can serve, as a share of global peak
            double after = 0.5 / built;
            System.out.printf("  each region built for %.0f%% of global peak: %.0f%% busy on a normal day, %.0f%% after the failover%s%n", built * 100, 100 / 3.0 / built, after * 100, after > 1 ? " (overloaded: shed load or fail in turn)" : "");
        }
    }
}
```

Real output (JDK 21):

```text
us-east takes 20,000 writes/s and fails at t = 10 s; each write ships to eu-west and ap-south after RTT/2 + an exponential lag:
  mean lag     10 ms: async lost    868 of 200,558 acknowledged writes | semi-sync lost 0, its write latency p50 85 ms, p99 124 ms (async: ~3 ms)
  mean lag    100 ms: async lost  2,199 of 199,724 acknowledged writes | semi-sync lost 0, its write latency p50 147 ms, p99 365 ms (async: ~3 ms)
  mean lag  1,000 ms: async lost 11,093 of 200,219 acknowledged writes | semi-sync lost 0, its write latency p50 481 ms, p99 2433 ms (async: ~3 ms)
detection (checks every 10 s, 3 failures, 2 s timeout): p50 26.0 s, p99 31.4 s | a client moved (DNS TTL 60 s): p50 55.9 s, p99 87.5 s
load on the survivors when us-east's third of the traffic moves to them:
  each region built for 40% of global peak: 83% busy on a normal day, 125% after the failover (overloaded: shed load or fail in turn)
  each region built for 50% of global peak: 67% busy on a normal day, 100% after the failover
  each region built for 67% of global peak: 50% busy on a normal day, 75% after the failover
```

What it shows:
- **Async loss grows with lag:** 868 acknowledged writes lost at 10 ms mean lag, 2,199 at 100 ms, 11,093 at 1 s. The base delay (37.5 ms to eu-west) is in every write, which is why even small lags lose hundreds. A lag that grows during an incident (a slow link, a backlog) is exactly when the loss is largest, so alert on lag.
- **Semi-sync lost nothing** and paid for it on every write: p50 85 ms at small lags, 147 ms at 100 ms and 481 ms at 1 s, against about 3 ms async. It's also a new failure mode: if both other regions are slow, writes stall.
- **Traffic moves slowly:** detection took p50 26.0 s (p99 31.4 s), and clients moved after p50 55.9 s, p99 87.5 s, because each client keeps its DNS answer until the TTL runs out (and some ignore TTLs, as I know it). Anycast or a global load balancer moves traffic without waiting for DNS caches.
- **Survivors need headroom:** a region built for 40% of the global peak runs 83% busy normally and 125% after a failover, which can fail the second region too (a cascade). At 50% it reaches exactly 100%, which is too close; 67% leaves room for the failover burst (cold caches, reconnect storms).

## 10. Deep dive: read-your-writes across regions
> **In one line:** keep a user in one region, and carry a version token so another region can tell it is behind.
>
> **Picture:** the receipt the customer brings to the next branch: "show me my file as of this stamp or later".

- **Sticky routing:** route a user to their home region (or the last region they wrote to) for a while after a write; most stale reads in section 8 happened within 100 ms of a write from another region.
- **Version tokens:** the write returns its HLC timestamp or version vector; the next read sends it; a region that hasn't applied it can wait (most lag is under 100 ms), forward the read to the region that has it, or return the cached newer value from the client.
- **Monotonic reads:** the same token stops a user from seeing a newer value and then an older one when two requests hit different regions.

## 11. Deep dive: applying the replication stream (timed)
> **In one line:** checking a timestamp or a version vector per write is cheap; one thread keeps up with far more than the whole service's write rate.
>
> **Picture:** the clerk who files the couriers' sheets: comparing stamps takes no time next to carrying the paper.

`MrBench` applies 2,000,000 replicated writes over 1,000,000 keys three ways: LWW (keep the higher timestamp, region as tie-break), version vectors (keep the incoming version if it dominates, merge if concurrent) and CRDT counter slots (keep the higher slot value). One warm-up pass, then one timed pass.

```java
import java.util.*;

public class MrBench {                                                          // how fast one thread applies a replication stream with three conflict rules
    record Rw(long key, long ts, int region, int[] vv, long slot) { }
    public static void main(String[] a) {
        int n = 2_000_000, keys = 1_000_000; Random r = new Random(67); Rw[] in = new Rw[n];
        for (int i = 0; i < n; i++) { int reg = r.nextInt(3); int[] vv = { r.nextInt(50), r.nextInt(50), r.nextInt(50) }; in[i] = new Rw(r.nextInt(keys), r.nextLong() & 0xffffffffffL, reg, vv, r.nextInt(1_000)); }
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            HashMap<Long, long[]> lww = new HashMap<>(); long t0 = System.nanoTime();
            for (Rw w : in) { long[] cur = lww.get(w.key()); if (cur == null || w.ts() > cur[0] || (w.ts() == cur[0] && w.region() > cur[1])) lww.put(w.key(), new long[]{ w.ts(), w.region() }); }
            double lwwMs = (System.nanoTime() - t0) / 1e6;
            HashMap<Long, int[]> vvs = new HashMap<>(); long siblings = 0; t0 = System.nanoTime();
            for (Rw w : in) {                                                   // keep the incoming version if it dominates; count concurrent pairs (siblings to resolve)
                int[] cur = vvs.get(w.key());
                if (cur == null) { vvs.put(w.key(), w.vv()); continue; }
                boolean ge = true, le = true; for (int i = 0; i < 3; i++) { if (w.vv()[i] < cur[i]) ge = false; if (w.vv()[i] > cur[i]) le = false; }
                if (ge) vvs.put(w.key(), w.vv()); else if (!le) { siblings++; int[] m = new int[3]; for (int i = 0; i < 3; i++) m[i] = Math.max(cur[i], w.vv()[i]); vvs.put(w.key(), m); }
            }
            double vvMs = (System.nanoTime() - t0) / 1e6;
            HashMap<Long, long[]> pn = new HashMap<>(); t0 = System.nanoTime();
            for (Rw w : in) { long[] c = pn.computeIfAbsent(w.key(), k -> new long[3]); c[w.region()] = Math.max(c[w.region()], w.slot()); }
            double pnMs = (System.nanoTime() - t0) / 1e6;
            if (round == 0) continue;
            System.out.printf("applying %,d replicated writes over %,d keys on one thread:%n", n, keys);
            System.out.printf("  LWW (timestamp, region)        %7.1f ms  %5.2f M writes/s%n", lwwMs, n / lwwMs / 1e3);
            System.out.printf("  version vectors (3 regions)    %7.1f ms  %5.2f M writes/s  (%,d concurrent versions merged)%n", vvMs, n / vvMs / 1e3, siblings);
            System.out.printf("  CRDT counter slots (max)       %7.1f ms  %5.2f M writes/s%n", pnMs, n / pnMs / 1e3);
            System.out.printf("  keys: %,d LWW, %,d versioned, %,d counters%n", lww.size(), vvs.size(), pn.size());
        }
    }
}
```

Real output (JDK 21):

```text
applying 2,000,000 replicated writes over 1,000,000 keys on one thread:
  LWW (timestamp, region)          329.1 ms   6.08 M writes/s
  version vectors (3 regions)      470.5 ms   4.25 M writes/s  (756,943 concurrent versions merged)
  CRDT counter slots (max)         370.7 ms   5.40 M writes/s
  keys: 864,698 LWW, 864,698 versioned, 864,698 counters
```

What it shows:
- **One thread applied 6.08–7.34 million writes a second with LWW, 4.25–5.48 million with version vectors and 5.40–6.65 million with counter slots** over 7 runs. The slowest run of any rule was still at least 70 times the 60,000 writes a second of the whole service, so the conflict rule's CPU cost doesn't matter; the database writes and the network do.
- **Version vectors were slower than LWW in every run** (more per-write work: three comparisons, and an array allocated for every merge). Random vectors made 756,943 of the 2 M writes concurrent, far more than a real stream would have, so this is a worst case for merging.
- What does cost something is **ordering:** applying a region's log in commit order per key, and keeping a position per source region so a replicator can resume after a restart.

## 12. Consistency: what must be exact
> **In one line:** most data can merge, but uniqueness, money and limited stock need one agreed order, so they get a home region or a consensus store and pay the round trip.
>
> **Picture:** the branches can each update a customer's address, but only head office may hand out account numbers.

- **Mergeable (active-active, async):** profile fields (LWW per field with HLC), settings, carts (add/remove sets), view counts and likes (CRDT counters), session data.
- **Not mergeable:** a username must belong to one user, a balance must not go below zero, the last seat must be sold once. Two regions can't both say yes and fix it later. Options:
  - a **global consensus store** (a write needs 2 of 3 regions; at least 75–120 ms here);
  - **home-region ownership** for the record (one writer, others forward);
  - **reservations:** give each region a quota (for example 100 units of stock each), so most writes stay local and only refilling the quota is global.
- **Say it in the interview:** "active-active for the profile, with HLC LWW per field and CRDT counters; global uniqueness and balances through a consensus-backed store."

## 13. Failures and changes
> **In one line:** a region down, a region cut off, a slow link, and adding a region.
>
> **Picture:** the branch on fire, the branch with its phone line cut, and the courier stuck in traffic.

- **A region dies:** health checks fail, traffic moves (section 9); async writes in flight may be lost (the RPO); when it comes back, its replicator ships what it committed but never sent, and the conflict rule merges it.
- **A region is cut off but alive (a partition):** both sides keep taking writes (that's the availability active-active buys); conflicts merge when the link heals. Consensus-backed writes stop on the minority side, as CAP says ([Day 5](day-05-cap-pacelc-consistency.md)).
- **Replication lag grows:** alert on lag per region pair, because RPO and stale reads both grow with it; shed bulk replication (backfills) before live writes.
- **Clock trouble:** HLC tolerates skew but not a clock far in the future (every later write would carry it); reject remote timestamps more than a few seconds ahead, and alert.
- **Adding a region:** copy a snapshot, start replicating from the snapshot's log positions, let it catch up, then route users to it.
- **Failback:** don't move traffic back until the region has caught up; otherwise users see their newest writes disappear.

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces the four programs use.
>
> **Picture:** the clerk's tools.

- **`PriorityQueue<double[]>`** with a comparator on (time, sequence): the event queue of `ReplSim`; the sequence number makes ties deterministic.
- **`java.util.Random(seed)`** with `-Math.log(1 - r.nextDouble()) * mean`: exponential delays and gaps, the same every run.
- **`BitSet`:** which writes each region has applied, for the stale-read check.
- **`record`:** `Op` and `Rw`, immutable inputs.
- **`HashMap.computeIfAbsent`:** the counter slots in `MrBench`.
- **`System.nanoTime()`:** the timings; a warm-up pass runs first so the JIT has compiled the loops.

## 15. Common mistakes
> **In one line:** the mistakes that turn active-active into silent data loss.
>
> **Picture:** the branches' list of lessons learned.

1. LWW on wall clocks: 41 lost updates here from a 100 ms clock spread, with no error anywhere.
2. Storing counters and balances as values with read-modify-write: increments lost under any register rule.
3. Calling a design "active-active" without saying what happens when two regions write the same record.
4. Making every write wait for another region "to be safe": at least 75 ms on every write here.
5. Ignoring RPO: async replication loses what is in flight, more when lag is high.
6. Sizing regions for their normal share: they overload when a region fails.
7. Forgetting read-your-writes: a user writes in one region and reads the old value from another.
8. Putting global uniqueness (usernames) in an active-active table.
9. Deletes without tombstones: a late update brings the record back.
10. Failing back before the recovered region has caught up.
11. DNS failover with a long TTL and no anycast: minutes before clients move.
12. Testing failover never: the first test is the real disaster.

## 16. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the head office's inspection of every branch.

- Which data is active-active and which needs one agreed order; the rule for each.
- Conflict rule per field: HLC LWW, version vectors with merge, or a CRDT.
- Replication: async or semi-sync per table, lag metrics, resume positions, ordering.
- RPO and RTO written down and matched to the replication choice.
- Capacity: each region sized for its share after losing one region, plus headroom.
- Routing: GeoDNS or anycast, health checks, stickiness, version tokens.
- Deletes: tombstones and how long they are kept.
- Clocks: NTP, HLC, rejecting timestamps far in the future.
- Failover and failback runbooks, and regular game days.
- Cost: cross-region bandwidth and three full copies.

## 17. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards in the branch manager's pocket.

1. **Active-active or active-passive?** Active-active for local writes and fast failover when data can merge; active-passive (or a home region) when you need one order and can pay the cross-region latency for far users.
2. **Why not make every write synchronous across regions?** It costs at least one round trip (75–120 ms here) on every write; keep that for data that must be exact.
3. **How do you resolve conflicts?** Per field: LWW with hybrid logical clocks for simple fields, CRDTs for counters and sets, version vectors with an application merge for the rest; a home region where one writer is simpler.
4. **What's wrong with last-writer-wins?** On wall clocks a skewed clock makes an older value win: 41 lost updates here; with any clock it loses concurrent read-modify-writes: about 190 of 44,794 increments.
5. **What does a hybrid logical clock fix?** A write made after seeing another always gets a larger timestamp, so causally later writes win (0 lost here); it doesn't merge concurrent writes.
6. **How do you count across regions?** A CRDT counter: one slot per region, sum to read, max to merge; 0 increments lost.
7. **What's your RPO?** With async replication, roughly write rate × lag: 2,199 writes lost at 100 ms mean lag here; zero with semi-sync, at p50 147 ms a write.
8. **What's your RTO?** Detection (26 s at p50 with 3 checks 10 s apart) plus moving clients (p99 87.5 s with a 60 s DNS TTL); anycast or a global load balancer shortens it.
9. **How much capacity do you need?** With 3 regions, each must serve half the peak after a failure, so it runs about 67% busy normally.
10. **How does a user read their own write in another region?** Sticky routing, plus a version token that the other region waits for or forwards on.
11. **How do you keep usernames unique?** A consensus-backed global table (2 of 3 regions), not the active-active profile table.
12. **Is applying the replication stream a bottleneck?** No: one thread applied millions of writes a second here; the network and the database writes are the cost.

## 18. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the branches' incident book.

1. **A user changed their name and it reverted a minute later.** LWW on wall clocks, a skewed clock in one region; switch to HLC, check NTP, and reject far-future timestamps.
2. **Loyalty points went missing after a busy weekend.** Points stored as a value updated by read-modify-write in two regions; make it a CRDT counter or give balances a home region.
3. **After a region outage, a few hundred orders were gone.** Async replication lag at the moment of failure; measure lag, alert on it, and use semi-sync for orders.
4. **Two users got the same username.** The username table was active-active; move it to a consensus store.
5. **The surviving region fell over 10 minutes after the first one failed.** It was sized for its normal share; add headroom, shed non-essential traffic, and test with a game day.
6. **Users in Europe still hit the dead region for over a minute.** DNS TTL and resolvers that cache longer; use anycast or a global load balancer, and lower the TTL.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the branch manager's homework and pocket card.

- **Practice:** [Day 67 practice problems](day-67-practice-problems.md): estimates (A1–A3), design answers (B1–B3), and six coding tasks checked against Python (C1–C6).
- **Quick revision:**
  - The round trip decides what can be synchronous.
  - Mergeable data goes active-active; uniqueness and money get one order.
  - HLC LWW, not wall clocks; CRDTs for counters.
  - RPO ≈ write rate × lag; RTO = detection + moving clients.
  - Size each region for its share after a failure.
  - Read-your-writes: stickiness and version tokens.
