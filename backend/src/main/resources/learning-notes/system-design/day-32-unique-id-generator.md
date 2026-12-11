# System Design Day 32: Design a Distributed Unique ID Generator (requirements, estimates with bit budgets and collision odds, the options: database counters, UUIDv4, UUIDv7, ranges from a counter, Snowflake; a Snowflake generator run on simulated clocks with 8,000,000 ids and no duplicates, a sequence that fills up within a millisecond, a clock jumping back 5 ms with three strategies, a real-thread run; segments with DB calls, crash gaps and prefetching; a B+tree leaf model showing why random keys hurt an index; worker ids, security and failures)

**Goal:**
- Design the service every other design quietly assumes: "give each new order, message, tweet or payment a unique id", at millions per second, across data centres, with no single point of failure.
- Be able to compare the options (auto-increment, UUIDs, ranges, Snowflake) on uniqueness, order, size, coordination and failure modes, and to explain the hard parts: **clocks that go backwards**, **worker id assignment** and **index locality**.
- Ready for: "Design a unique ID generator", "Why not UUIDs as primary keys?", "What if the clock goes back?", and as a building block in URL shortener, chat and payment rounds.

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries. The Snowflake tests use a **simulated clock** so the results are exact and repeatable; one extra run uses the real clock and only reports duplicates (how long it took varies by run). Every program printed the same output on repeated runs (same md5).
- The B+tree model is a simplified leaf level (pages of 100 keys, no upper levels or disk); real databases differ in details (as I know them, InnoDB fills pages to about 15/16 and has its own split rules). Coordination with ZooKeeper/etcd and the UUID library calls in section 10 were **not run**.
- Builds on [Day 4](day-04-databases-at-scale.md) (databases), [Day 10](day-10-url-shortener.md) (short codes from ids), [Day 24](day-24-distributed-key-value-store.md) (coordination) and backend [Day 35](../backend/day-35-serialization-formats-compression.md) (64-bit ids in JSON).

---

## 1. The problem
> **In one line:** hand out ids that are never repeated, fit in 64 bits, roughly follow creation time, and can be made by many machines at once without asking each other.
>
> **Picture:** a ticket machine at every counter of a huge post office: each machine prints its own numbers, and no two tickets anywhere may ever match.

- Every system needs ids: rows, messages, events, files, orders. With one database, `AUTO_INCREMENT` is enough. With many shards, regions and services, a single counter becomes a bottleneck and a single point of failure.
- The interviewer wants you to name the properties, compare a few designs, pick one and survive the follow-ups (clock skew, worker ids, ordering, exposure).

## 2. Key definitions
> **In one line:** the vocabulary of the id round.
>
> **Picture:** labels on the ticket machine.

| Term | Meaning |
|---|---|
| Unique | no two ids ever equal, across all machines and all time |
| k-sorted / roughly ordered | ids sort close to creation order (within a few ms), not exactly |
| Monotonic | each id from one generator is larger than the last |
| Snowflake | 64-bit id = timestamp + worker id + per-ms sequence (Twitter's 2010 design, as I know it) |
| Epoch | the custom zero time the timestamp counts from |
| Worker id | the number that makes one generator's ids different from every other's |
| Sequence | a counter inside one millisecond on one worker |
| UUIDv4 | 128 bits, 122 of them random |
| UUIDv7 | 128 bits: a 48-bit Unix-ms timestamp then random bits (RFC 9562, as I know it) |
| Segment / range allocation | a server takes a block of ids (e.g. 1,000) from a DB counter and hands them out locally |
| Clock skew / NTP step | clocks differ between machines; time sync can move a clock **backwards** |
| Birthday bound | random ids collide after about √(2^bits) of them |

## 3. Step 1: requirements
> **In one line:** ask about size, order, rate, coordination and exposure before picking a design.
>
> **Picture:** the post office manager's list of what the tickets must do.

**Functional:**
- `nextId()` returns a unique id; batch calls allowed (`nextIds(n)`).
- Ids are 64-bit integers (fit a `BIGINT` column and a Java `long`).
- Ids sort roughly by creation time (newest first feeds, time-range scans, Kafka keys).

**Non-functional:**
- Peak 10 M ids/s company-wide (an assumption to state); latency well under 1 ms (most designs generate in-process).
- Available even if a central service or a data centre is down; no duplicates ever, even across failures and clock changes.
- Out of scope: secret or unguessable ids (a separate token; section 13).

## 4. Step 2: estimates
> **In one line:** 41 bits of milliseconds last 69.7 years, 1,024 workers × 4,096 ids per ms is 4 billion ids/s, and 64-bit random ids collide after about a billion.
>
> **Picture:** dividing the 64 slots on the ticket between date, machine and counter.

```java
import java.time.*;

// Back-of-the-envelope numbers for a unique ID service: bit budgets, rates, sizes and collision odds.
public class IdEstimates {
    public static void main(String[] a) {
        long tsBits = 41, workerBits = 10, seqBits = 12;
        double years = Math.pow(2, tsBits) / 1000 / 86_400 / 365.25;
        Instant epoch = Instant.parse("2020-01-01T00:00:00Z"), end = epoch.plusMillis(1L << tsBits);
        System.out.printf("layout: 1 sign bit + %d bits of milliseconds + %d bits of worker + %d bits of sequence = 64%n", tsBits, workerBits, seqBits);
        System.out.printf("  %d bits of ms last %.1f years: from a 2020-01-01 epoch they run out on %s%n", tsBits, years, end.toString().substring(0, 10));
        System.out.printf("  %,d workers; %,d ids per ms per worker = %,d ids/s per worker; all workers: %,.0f ids/s%n",
            1L << workerBits, 1L << seqBits, (1L << seqBits) * 1000, Math.pow(2, workerBits + seqBits) * 1000);
        double peak = 10_000_000;                                             // assumed peak: 10 M new ids/s across the company
        System.out.printf("assumed peak %,.0f ids/s: at least %.0f workers by sequence space alone; run more for redundancy%n", peak, Math.ceil(peak / ((1L << seqBits) * 1000)));
        long rows = 10_000_000_000L;
        System.out.printf("primary key bytes for %,d rows: long 8 B = %.0f GB, UUID binary 16 B = %.0f GB, UUID text 36 B = %.0f GB (each secondary index repeats the key, as I know InnoDB)%n",
            rows, rows * 8 / 1e9, rows * 16 / 1e9, rows * 36 / 1e9);
        for (double n : new double[]{1e9, 1e12}) {                             // birthday bound: p ~ 1 - exp(-n^2 / 2^(bits+1))
            System.out.printf("collision odds after %.0e ids: random 64-bit %.3g, UUIDv4 (122 random bits) %.3g%n", n, -Math.expm1(-n * n / Math.pow(2, 65)), -Math.expm1(-n * n / Math.pow(2, 123)));
        }
        long now = Duration.between(epoch, Instant.parse("2026-12-06T00:00:00Z")).toMillis();
        long id = now << (workerBits + seqBits);
        System.out.printf("a snowflake id made on 2026-12-06: about %,d = 2^%.1f, above JavaScript's 2^53 - 1 = %,d -> send it as a string%n", id, Math.log(id) / Math.log(2), (1L << 53) - 1);
    }
}
```

Real output (JDK 21):

```text
layout: 1 sign bit + 41 bits of milliseconds + 10 bits of worker + 12 bits of sequence = 64
  41 bits of ms last 69.7 years: from a 2020-01-01 epoch they run out on 2089-09-06
  1,024 workers; 4,096 ids per ms per worker = 4,096,000 ids/s per worker; all workers: 4,194,304,000 ids/s
assumed peak 10,000,000 ids/s: at least 3 workers by sequence space alone; run more for redundancy
primary key bytes for 10,000,000,000 rows: long 8 B = 80 GB, UUID binary 16 B = 160 GB, UUID text 36 B = 360 GB (each secondary index repeats the key, as I know InnoDB)
collision odds after 1e+09 ids: random 64-bit 0.0267, UUIDv4 (122 random bits) 9.40e-20
collision odds after 1e+12 ids: random 64-bit 1.00, UUIDv4 (122 random bits) 9.40e-14
a snowflake id made on 2026-12-06: about 917,203,687,833,600,000 = 2^59.7, above JavaScript's 2^53 - 1 = 9,007,199,254,740,991 -> send it as a string
```

- **The bit budget is the design:** more worker bits means fewer ms or sequence bits. 10 worker bits (1,024 generators) and 12 sequence bits (4,096 per ms) is the classic split; a company can choose 5 data-centre bits + 5 machine bits instead.
- **Time runs out:** a 2020 epoch lasts until 2089. Pick the epoch near your launch date (a 1970 epoch would waste 50 years of range).
- **Rate isn't the limit:** 3 workers cover 10 M ids/s by sequence space; you run more for availability, and the real cap is CPU and the calls themselves.
- **Size matters at scale:** 10 billion rows cost 80 GB as 8-byte keys, 160 GB as binary UUIDs and 360 GB as text UUIDs, and every secondary index repeats the primary key (as I know InnoDB).
- **Random ids need many bits:** random 64-bit ids give a 2.7 % chance of a collision after 10^9; UUIDv4's 122 random bits stay at 10^-13 even after 10^12.
- **Snowflake ids are about 2^60:** far above JavaScript's 2^53 − 1, so JSON APIs send them as strings (backend Day 35).

## 5. Step 3: the API
> **In one line:** usually a library call inside each service; sometimes a small service for clients that can't hold a worker id.
>
> **Picture:** a ticket machine at each counter, plus one central machine for visitors.

```text
// in-process library (preferred: no network hop)
long id = ids.next();
long[] batch = ids.next(100);

// optional service (gRPC/HTTP)
POST /v1/ids?count=100     -> 200 {"ids": ["917203687833600000", ...]}   // strings for JavaScript clients
GET  /v1/ids/{id}/decode   -> 200 {"createdAt": "2026-12-06T00:00:00Z", "worker": 7, "seq": 0}
```

- **Batching** amortises the network call if it's a service.
- **Decoding** is handy for debugging: the id tells you when and where it was made.

## 6. Step 4: the data model
> **In one line:** a Snowflake id is three numbers packed into one `long`; the only stored state is who owns which worker id.
>
> **Picture:** a ticket printed as date | machine | counter.

```text
bit 63      bits 62..22                   bits 21..12        bits 11..0
  0     | milliseconds since the epoch | worker id (10)  | sequence (12)
          (41 bits)
id = (now - EPOCH) << 22 | worker << 12 | seq
```

- **Worker leases** (in ZooKeeper/etcd or a DB table): `worker_id → (host, lease expiry, last timestamp)`.
- **For segments:** one table `id_counter(name PK, max_id, step)` updated with `UPDATE ... SET max_id = max_id + step` in a transaction, then `SELECT max_id` (as I know the Meituan Leaf design; not run here).

## 7. Step 5: the high-level design and the options
> **In one line:** five common answers, each strong on some properties and weak on others; Snowflake (or UUIDv7 when 128 bits are fine) is the usual pick.
>
> **Picture:** five kinds of ticket machine laid side by side.

| Option | Unique how | Ordered | Size | Coordination | Weakness |
|---|---|---|---|---|---|
| One DB `AUTO_INCREMENT` | one counter | exact | 8 B | every insert | bottleneck, single point of failure |
| Multi-master step (`id = k·N + i`) | offsets per DB | no | 8 B | fixed N | adding a DB means re-numbering |
| UUIDv4 | randomness | no | 16 B | none | big, random index inserts (section 12) |
| UUIDv7 | time + randomness | roughly | 16 B | none | 128 bits; the random part can't be monotonic per ms unless the library adds a counter |
| Segments from a DB counter | ranges | per server only | 8 B | 1 DB call per range | gaps on crashes, order mixed across servers |
| Snowflake | time + worker + sequence | roughly | 8 B | worker id assignment only | clock trouble, the worker id must be unique |

```text
   service A        service B        service C
  [lib: worker 3]  [lib: worker 7]  [lib: worker 12]  --- ids made locally, no network hop
        \               |               /
         +-----  worker id leases  -----+
               (ZooKeeper / etcd / DB table, used only at start-up and renewals)
```

## 8. Deep dive: the Snowflake generator
> **In one line:** within one generator the timestamp never goes down and the sequence counts within a ms, so ids strictly increase; different worker ids make different generators' ids differ.
>
> **Picture:** each machine prints today's time, its own number and a counter that restarts every millisecond.

```java
import java.util.*;
import java.util.function.LongSupplier;

// A Snowflake-style generator with a pluggable clock: uniqueness, order, sequence overflow, and a clock that goes backwards.
public class Snowflake {
    static final long EPOCH = 1_577_836_800_000L;                              // 2020-01-01T00:00:00Z
    final long worker; final LongSupplier clock; final String onBackwards;     // "wait", "fail" or "ignore" (the naive version)
    long lastMs = -1, seq = 0; long waits = 0;
    Snowflake(long worker, LongSupplier clock, String onBackwards) { this.worker = worker; this.clock = clock; this.onBackwards = onBackwards; }
    synchronized long next() {
        long now = clock.getAsLong();
        if (now < lastMs) {
            if (onBackwards.equals("fail")) throw new IllegalStateException("clock moved back " + (lastMs - now) + " ms");
            if (onBackwards.equals("wait")) { while (now < lastMs) { now = clock.getAsLong(); waits++; } }
        }
        if (now == lastMs) {
            seq = (seq + 1) & 4095;
            if (seq == 0) { while (now <= lastMs) { now = clock.getAsLong(); waits++; } }   // 4,096 used up: wait for the next ms
        } else seq = 0;
        lastMs = now;
        return (now - EPOCH) << 22 | worker << 12 | seq;
    }
    static String decode(long id) { return "ms=" + ((id >>> 22) + EPOCH) + " worker=" + (id >>> 12 & 1023) + " seq=" + (id & 4095); }

    static class SimClock implements LongSupplier {                            // a fake clock: every read may move it forward
        long t; final Random r; final double tickChance;
        SimClock(long t, long seed, double tickChance) { this.t = t; r = new Random(seed); this.tickChance = tickChance; }
        public long getAsLong() { if (r.nextDouble() < tickChance) t++; return t; }
    }

    public static void main(String[] a) throws Exception {
        long start = 1_765_000_000_000L; int W = 8, N = 1_000_000;
        long[] all = new long[W * N]; int k = 0; boolean ordered = true;
        for (int w = 0; w < W; w++) {
            Snowflake g = new Snowflake(w, new SimClock(start, w, 0.001), "wait"); long prev = -1;
            for (int i = 0; i < N; i++) { long id = g.next(); if (id <= prev) ordered = false; prev = id; all[k++] = id; }
        }
        long[] s = all.clone(); Arrays.sort(s); int dup = 0; for (int i = 1; i < s.length; i++) if (s[i] == s[i - 1]) dup++;
        System.out.printf("8 workers x 1,000,000 ids on simulated clocks: duplicates %d, each worker strictly increasing: %b%n", dup, ordered);
        System.out.println("first id " + all[0] + " -> " + decode(all[0]) + "; worker 5's first id -> " + decode(all[5 * N]));

        SimClock frozen = new SimClock(start, 1, 0.0002);                       // the clock rarely ticks: a burst within one ms
        Snowflake g = new Snowflake(3, frozen, "wait"); long first = 0, last = 0;
        for (int i = 0; i < 10_000; i++) { long id = g.next(); if (i == 0) first = id; last = id; }
        System.out.printf("a burst of 10,000 ids: they span %d ms (4,096 per ms), the generator spun %,d clock reads waiting%n", (last >>> 22) - (first >>> 22) + 1, g.waits);

        for (String mode : new String[]{"ignore", "fail", "wait"}) {            // the clock jumps back 5 ms (an NTP correction) after 3,000 ids
            long[] t = {start}; int[] calls = {0};
            LongSupplier jumpy = () -> { calls[0]++; if (calls[0] == 3_001) t[0] -= 5; else if (calls[0] % 500 == 0) t[0]++; return t[0]; };
            Snowflake j = new Snowflake(1, jumpy, mode); Set<Long> seen = new HashSet<>(); int d = 0; String result = "ok";
            try { for (int i = 0; i < 6_000; i++) if (!seen.add(j.next())) d++; } catch (IllegalStateException e) { result = "stopped: " + e.getMessage(); }
            System.out.printf("clock back 5 ms, mode %-6s: %,d ids made, %d duplicates, %s%s%n", mode, seen.size(), d, result, mode.equals("wait") ? " (waited " + j.waits + " clock reads)" : "");
        }

        Snowflake real = new Snowflake(7, System::currentTimeMillis, "wait"); int T = 8, per = 200_000; long[][] got = new long[T][per];
        Thread[] ts = new Thread[T];
        for (int i = 0; i < T; i++) { int q = i; ts[i] = new Thread(() -> { for (int j = 0; j < per; j++) got[q][j] = real.next(); }); ts[i].start(); }
        for (Thread x : ts) x.join();
        long[] r = Arrays.stream(got).flatMapToLong(Arrays::stream).sorted().toArray(); int rd = 0; for (int i = 1; i < r.length; i++) if (r[i] == r[i - 1]) rd++;
        System.out.printf("real clock, 8 threads sharing one synchronized generator, 1,600,000 ids: duplicates %d (how many ms it took varies by run)%n", rd);
    }
}
```

Real output (JDK 21):

```text
8 workers x 1,000,000 ids on simulated clocks: duplicates 0, each worker strictly increasing: true
first id 785019358412800000 -> ms=1765000000000 worker=0 seq=0; worker 5's first id -> ms=1765000000000 worker=5 seq=0
a burst of 10,000 ids: they span 4 ms (4,096 per ms), the generator spun 5,951 clock reads waiting
clock back 5 ms, mode ignore: 3,500 ids made, 2500 duplicates, ok
clock back 5 ms, mode fail  : 3,000 ids made, 0 duplicates, stopped: clock moved back 5 ms
clock back 5 ms, mode wait  : 6,000 ids made, 0 duplicates, ok (waited 2499 clock reads)
real clock, 8 threads sharing one synchronized generator, 1,600,000 ids: duplicates 0 (how many ms it took varies by run)
```

- **8,000,000 ids, 0 duplicates, each worker strictly increasing:** worker 0 and worker 5 started on the same millisecond with sequence 0, and the worker bits kept them apart (the decode line shows it).
- **Sequence overflow:** after 4,096 ids in one ms the generator **waits for the next millisecond**. The burst of 10,000 needed at least 3 ms; it took 4 here because the simulated clock also moved on by itself during the burst, so not every ms was filled.
- **The generator must be `synchronized` (or a CAS on a packed state):** the real-clock run with 8 threads sharing one generator gave 0 duplicates; without the lock, two threads can read the same `seq` (backend Day 34's lost update).

## 9. Deep dive: clocks that go backwards
> **In one line:** if the clock steps back and the generator doesn't notice, it repeats milliseconds it has already used and makes duplicates; refuse, wait, or move to a new worker id.
>
> **Picture:** someone sets the post office clock back five minutes, and a machine starts reprinting tickets it already gave out.

- From the run above: the naive generator (`ignore`) produced **2,500 duplicates** out of 6,000 after a 5 ms step back, because it replayed those milliseconds with the sequence restarting at 0.
- **fail:** stop and raise an error (the caller retries elsewhere): 3,000 ids, then a clean stop.
- **wait:** spin until the clock passes the last used ms: 6,000 ids, 0 duplicates, at the cost of a short pause (fine for small steps; for large steps, fail and alert).
- **Also (as I know it):** run NTP in **slew** mode so it speeds up or slows down the clock instead of stepping it; persist the last timestamp so a restart after a big clock change notices; or take a fresh worker id when the clock is far behind.
- **Across machines, clocks are only roughly in sync**, so ids from different workers are only k-sorted (within the skew), never a global order. If you need a strict global order, you need a single sequencer (a counter or a log's offsets).

## 10. Deep dive: assigning worker ids (as I know it, not run)
> **In one line:** a worker id must be unique among live generators, so it's leased from a coordinator and released or expired when the process dies.
>
> **Picture:** machine number badges handed out at the door and collected when you leave.

- **Static config** (one per host): simple, but containers and autoscaling make it fragile.
- **Lease from ZooKeeper/etcd:** create an ephemeral/sequential node or a key with a TTL; the number is your worker id; renew the lease; if the lease is lost, **stop generating** (another process may get the same id).
- **DB table:** `UPDATE workers SET owner = ?, expires = now() + 30s WHERE id = ? AND expires < now()`.
- **Kubernetes StatefulSet ordinals** (`pod-0`, `pod-1`...) give stable small numbers per pod.
- **Wait out the old owner:** after a lease expires, the new owner should start at a timestamp later than the old owner's last one (persist it, or wait a lease period), or both could stamp the same ms.
- UUIDv7 in Java (not run): the JDK has `UUID.randomUUID()` (v4) only, as I know it; v7 needs a small library or a hand-written 48-bit-timestamp + random layout.

## 11. Deep dive: segments from a database counter
> **In one line:** each server takes a block of ids in one DB call and hands them out from memory; bigger blocks mean fewer calls but bigger gaps after crashes and less order across servers; fetching the next block early hides the DB latency.
>
> **Picture:** each counter grabs a roll of 1,000 tickets from the safe instead of asking for every ticket.

```java
import java.util.*;

// Range ("segment") allocation from a database counter: DB calls, ids lost in crashes, stalls with and without prefetching, and order.
public class Segments {
    public static void main(String[] a) {
        int servers = 4, total = 1_000_000;
        for (int size : new int[]{1, 100, 1_000, 10_000}) {
            Random r = new Random(32); long db = 0; long dbCalls = 0, lost = 0; long[] next = new long[servers], end = new long[servers];
            Arrays.fill(next, 0); Arrays.fill(end, 0); List<Long> issued = new ArrayList<>(total);
            for (int i = 0; i < total; i++) {
                int s = r.nextInt(servers);                                    // requests spread over the servers
                if (r.nextInt(200_000) == 0) { lost += end[s] - next[s]; next[s] = end[s] = 0; }   // the server restarts: its range is gone
                if (next[s] == end[s]) { next[s] = db + 1; end[s] = db + 1 + size; db += size; dbCalls++; }   // UPDATE counter = counter + size
                issued.add(next[s]++);
            }
            int down = 0; for (int i = 1; i < issued.size(); i++) if (issued.get(i) < issued.get(i - 1)) down++;
            System.out.printf("segment %,6d: %,9d DB calls, %,6d ids skipped by crashes, %4.1f%% of ids smaller than the one issued just before%n",
                size, dbCalls, lost, 100.0 * down / (total - 1));
        }
        int size = 1_000, perTick = 20;                                         // one server uses 20 ids per tick, so a segment lasts 50 ticks
        for (int latency : new int[]{30, 60})
            for (boolean prefetch : new boolean[]{false, true}) {
                long left = 0, made = 0, stalls = 0, readyAt = -1; boolean nextReady = false;
                for (long tick = 0; made < 200_000; tick++) {
                    if (readyAt >= 0 && tick >= readyAt) { nextReady = true; readyAt = -1; }       // the DB answered
                    if (left == 0 && nextReady) { left = size; nextReady = false; }              // switch to the spare segment
                    boolean ask = prefetch ? left <= size * 0.9 : left == 0;                     // early: once 10% is used
                    if (ask && !nextReady && readyAt < 0) readyAt = tick + latency;
                    if (left >= perTick) { left -= perTick; made += perTick; } else stalls++;
                }
                System.out.printf("segment 1,000 lasting 50 ticks, DB answers after %d ticks, %-40s %,6d stalled ticks for 200,000 ids%n", latency,
                    prefetch ? "fetch the next one at 10% used (2 buffers):" : "fetch only when empty:", stalls);
            }
    }
}
```

Real output (JDK 21):

```text
segment      1: 1,000,000 DB calls,      0 ids skipped by crashes,  0.0% of ids smaller than the one issued just before
segment    100:    10,003 DB calls,     83 ids skipped by crashes, 37.5% of ids smaller than the one issued just before
segment  1,000:     1,004 DB calls,    583 ids skipped by crashes, 37.5% of ids smaller than the one issued just before
segment 10,000:       104 DB calls,  9,583 ids skipped by crashes, 37.5% of ids smaller than the one issued just before
segment 1,000 lasting 50 ticks, DB answers after 30 ticks, fetch only when empty:                    6,000 stalled ticks for 200,000 ids
segment 1,000 lasting 50 ticks, DB answers after 30 ticks, fetch the next one at 10% used (2 buffers):     30 stalled ticks for 200,000 ids
segment 1,000 lasting 50 ticks, DB answers after 60 ticks, fetch only when empty:                   12,000 stalled ticks for 200,000 ids
segment 1,000 lasting 50 ticks, DB answers after 60 ticks, fetch the next one at 10% used (2 buffers):  3,045 stalled ticks for 200,000 ids
```

- **DB calls fall with the segment size:** 1,000,000 calls with no segments, 1,004 with 1,000, 104 with 10,000.
- **Crashes skip ids:** the random restarts in this run (about one per 200,000 requests) threw away 9,583 ids at segment 10,000. Gaps are harmless if nobody expects dense ids (don't promise "invoice numbers without gaps" from this design).
- **Order across servers is lost:** with 4 servers, 37.5 % of ids were smaller than the one issued just before. Per server the ids increase, so "sort by id" is only roughly "sort by time".
- **Prefetching (double buffer):** with a DB answer in 30 ticks and a segment lasting 50, fetching the next one at 10 % used left **only 30 stalled ticks** (the very first fetch) instead of 6,000. With a 60-tick DB, even early fetching stalled 3,045 ticks: the segment must **outlast** the DB latency, so grow it under load (Leaf does this dynamically, as I know it).

## 12. Deep dive: why random keys hurt an index
> **In one line:** increasing keys always go into the last page; random keys land on any page, so the database touches far more pages, splits more and leaves them about 69 % full.
>
> **Picture:** filing new cards at the end of a drawer vs. squeezing each one into a random drawer.

```java
import java.util.*;

// A B+tree leaf level as sorted pages of 100 keys: page count, fill and the working set for sequential, random and time-ordered keys.
public class IndexLocality {
    static final int CAP = 100;
    static String insertAll(String name, long[] keys, boolean rightAppendSplit) {
        TreeMap<Long, long[]> pages = new TreeMap<>(); Map<long[], Integer> size = new IdentityHashMap<>(); long splits = 0;
        Set<long[]> recent = Collections.newSetFromMap(new IdentityHashMap<>());
        long[] first = new long[CAP]; pages.put(Long.MIN_VALUE, first); size.put(first, 0);
        for (int i = 0; i < keys.length; i++) {
            long k = keys[i]; Map.Entry<Long, long[]> e = pages.floorEntry(k); long[] p = e.getValue(); int n = size.get(p);
            if (n == CAP) {                                                    // full: split
                splits++; boolean atEnd = rightAppendSplit && e.getKey().equals(pages.lastKey()) && k > p[n - 1];
                int keep = atEnd ? CAP : CAP / 2;                              // appending at the right edge: leave the old page full
                long[] q = new long[CAP]; System.arraycopy(p, keep, q, 0, CAP - keep); size.put(p, keep); size.put(q, CAP - keep);
                long qFirst = atEnd ? k : q[0]; pages.put(qFirst, q);
                if (k >= qFirst) { p = q; } n = size.get(p);
            }
            int at = Arrays.binarySearch(p, 0, n, k); at = at < 0 ? -at - 1 : at;
            System.arraycopy(p, at, p, at + 1, n - at); p[at] = k; size.put(p, n + 1);
            if (i >= keys.length - 10_000) recent.add(p);
        }
        long used = 0; for (int s : size.values()) used += s;
        return String.format("%-34s %,7d pages, %5.1f%% full, %,6d splits, the last 10,000 inserts touched %,5d different pages",
            name, pages.size(), 100.0 * used / (pages.size() * (long) CAP), splits, recent.size());
    }
    public static void main(String[] a) {
        int n = 1_000_000; Random r = new Random(32);
        long[] seq = new long[n], rnd = new long[n], v7 = new long[n];
        for (int i = 0; i < n; i++) {
            seq[i] = 1_000_000_000L + i;                                       // snowflake-like: always increasing
            rnd[i] = r.nextLong() >>> 1;                                       // UUIDv4-like: random
            v7[i] = (i / 1_000L) << 32 | (r.nextInt() >>> 1);                  // UUIDv7-like: a time prefix (1,000 ids per ms) + random bits
        }
        System.out.println(insertAll("sequential, split in half", seq, false));
        System.out.println(insertAll("sequential, right-edge split", seq, true));
        System.out.println(insertAll("random (UUIDv4-like)", rnd, true));
        System.out.println(insertAll("time prefix + random (UUIDv7-like)", v7, true));
    }
}
```

Real output (JDK 21):

```text
sequential, split in half           19,999 pages,  50.0% full, 19,998 splits, the last 10,000 inserts touched   200 different pages
sequential, right-edge split        10,000 pages, 100.0% full,  9,999 splits, the last 10,000 inserts touched   100 different pages
random (UUIDv4-like)                14,391 pages,  69.5% full, 14,390 splits, the last 10,000 inserts touched 7,148 different pages
time prefix + random (UUIDv7-like)  14,793 pages,  67.6% full, 14,792 splits, the last 10,000 inserts touched   148 different pages
```

- **Random (UUIDv4-like):** the last 10,000 inserts touched **7,148 different pages**, so the whole index must stay in memory or each insert reads a random page from disk. Pages ended **69.5 % full** (the classic ln 2 ≈ 69 % for random inserts with half splits).
- **Sequential:** 100 pages touched, and with the right-edge split pages are **100 % full**; with a naive half split they'd stay at 50 % (as I know it, real databases special-case appends for this reason).
- **Time prefix + random (UUIDv7-like):** 148 pages touched: **almost as good as sequential** for locality, even though the fill (67.6 %) is like random inserts, because keys inside one millisecond still arrive in random order.
- **So:** Snowflake ids or UUIDv7 make good primary keys; UUIDv4 is fine for a key-value store or as a public token, but costly as a clustered B-tree key.

## 13. Security and exposure
> **In one line:** sequential and time-based ids leak volume and creation time and can be guessed; don't use them as secrets, and consider a separate public id.
>
> **Picture:** ticket numbers tell anyone how busy the office was and when they came.

- **Enumeration:** `/orders/1001`, `/orders/1002`...: authorisation on every request is the real fix; unguessable ids are only defence in depth.
- **Business data leak:** two sequential ids a day apart reveal your order volume; a Snowflake id reveals its creation time (and the worker).
- **Options:** a random public id (UUIDv4 or 128-bit random, Base62-encoded) mapped to the internal id; or encrypt the internal id with a block cipher for display (as I know it, Hashids-style encodings are obfuscation, not encryption).
- Secrets (reset tokens, API keys) come from `SecureRandom`, never from an id generator.

## 14. Failures
> **In one line:** what can go wrong and what the design does.
>
> **Picture:** the post office's incident drills.

| Failure | Effect | Handling |
|---|---|---|
| Clock steps back | duplicate ids (naive) | wait for small steps, fail on big ones, slew NTP |
| Two processes with the same worker id | duplicates | leases with expiry; stop generating when the lease is lost |
| Sequence exhausted in a ms | a short wait | more sequence bits, or more workers |
| Coordinator (ZooKeeper/etcd) down | running generators keep going while leases are valid; new ones can't start | long leases, cached ids, alerting |
| Segment DB down | servers keep issuing from their current and spare segments | bigger segments, a replica, two DBs with odd/even ranges |
| Epoch overflow (2089) | ids wrap or go negative | plan an epoch/layout change long before |
| Ids parsed as doubles in JavaScript | wrong ids in the UI | send as strings |

## 15. Java built-ins used today, explained
> **In one line:** the library pieces in today's programs, what they do inside, and their cost.
>
> **Picture:** the gears of the ticket machine.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `x << 22 \| w << 12 \| s` | shifts and ORs bits into one `long` | `ByteBuffer` packing | O(1) |
| `id >>> 22`, `id & 4095` | logical shift / mask to unpack | division and modulo by powers of 2 | O(1) |
| `synchronized` method | one thread at a time on the generator's monitor | `AtomicLong` CAS on a packed (ms, seq) value | uncontended: cheap; contended: threads wait |
| `LongSupplier` clock | lets tests inject a fake clock | `java.time.Clock` | O(1) |
| `System.currentTimeMillis()` | wall-clock time; can jump back | `System.nanoTime()` (monotonic, but not a date) | cheap |
| `Arrays.sort(long[])` | dual-pivot quicksort for primitives | a `HashSet<Long>` | O(n log n), no boxing |
| `TreeMap.floorEntry` | red-black tree search for the page a key belongs to | a B+tree's inner levels | O(log pages) |
| `IdentityHashMap` / `newSetFromMap` | hashes by object identity (pages as arrays) | an id per page | O(1) |
| `Math.expm1(-x)` | e^(−x) − 1 accurately for tiny x (birthday odds) | `1 - Math.exp(-x)` (loses digits) | O(1) |
| `Instant.plusMillis` | adds to an instant (when the epoch runs out) | epoch arithmetic | O(1) |

## 16. Common mistakes
> **In one line:** what loses points in the round.
>
> **Picture:** the misprinted tickets.

1. Picking UUIDv4 for everything without mentioning index cost and size.
2. A single auto-increment service with no plan for its failure.
3. Ignoring clock steps backwards.
4. Hard-coding worker ids in containers that scale up and down.
5. Claiming Snowflake ids are globally ordered (they're k-sorted).
6. Promising gap-free ids from a segment design.
7. Using ids as secrets or exposing sequential ids without authorisation checks.
8. Sending 64-bit ids to JavaScript as numbers.
9. A 1970 epoch wasting decades of range.
10. Forgetting that the generator must be thread-safe.

## 17. Every-corner checklist
> **In one line:** questions to settle before you finish.
>
> **Picture:** the ticket machine's inspection list.

- 64 or 128 bits? Ordered, roughly ordered, or neither? Dense or gaps allowed?
- Rate per generator and total; bits for time, worker, sequence; when the epoch runs out.
- How worker ids are assigned, renewed and released; what happens on lease loss.
- What happens when the clock steps back (small and large).
- Index locality for the main table's primary key.
- Exposure: guessable? leaks volume? a public id needed?
- JSON clients: ids as strings.

## 18. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **Why not one auto-increment database?** It's a bottleneck and a single point of failure, and every id costs a network round trip.
2. **What's in a Snowflake id?** Timestamp (41 bits of ms), worker id (10), sequence (12), packed into 64 bits.
3. **How many ids per second?** 4,096 per ms per worker = 4.096 M/s per worker; 4 billion/s with 1,024 workers.
4. **What if the clock goes back?** Detect `now < lastMs`; wait for small steps, refuse for big ones; slew NTP.
5. **Are Snowflake ids ordered?** Per generator, strictly; globally only roughly (clock skew).
6. **UUIDv4 vs UUIDv7 vs Snowflake?** v4: random, 128 bits, bad index locality; v7: time-ordered 128 bits, no coordination; Snowflake: 64 bits, ordered, needs worker ids.
7. **How do you assign worker ids?** Leases from ZooKeeper/etcd or a DB with expiry; stop if the lease is lost.
8. **Why do random keys hurt a B-tree?** Inserts hit random pages: more page reads, more splits, ~69 % fill.
9. **What's segment allocation?** Take a block of ids per DB call; trade DB load against gaps.
10. **How do you hide the DB latency in segments?** Fetch the next segment early (double buffering), and make segments outlast the latency.
11. **How do you get a gap-free invoice number?** A single transactional counter per series (and accept its throughput), separate from the primary key.
12. **Can ids leak information?** Yes: creation time, volume, sometimes the host; use a random public id.

## 19. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the post office's incident log.

1. **Duplicate key errors appear across two services after a deploy.** Two pods got the same worker id (static config copied): move to leases.
2. **After a leap-second / NTP correction, inserts failed with duplicate keys for a few seconds.** The clock stepped back and the generator ignored it: add the backwards check; slew NTP.
3. **Insert throughput dropped as the orders table grew past memory.** UUIDv4 primary key with random page reads: switch new rows to time-ordered ids.
4. **The web UI shows order 917203687833600001 as ...600000.** A 64-bit id parsed as a double: send strings.
5. **The id service's DB went down and every service stopped creating orders.** No local segments or prefetching: hand out segments and keep a spare.
6. **Auditors complain about gaps in invoice numbers.** Use a separate per-series sequence in the same transaction as the invoice; keep the Snowflake id as the primary key.
7. **Competitors estimate your daily orders from order ids.** Expose a random public id; keep internal ids private.

## 20. Practice tasks
> **In one line:** estimates, designs and six Java problems are in [day-32-practice-problems.md](day-32-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A estimates, Part B designs (a URL shortener's codes, ids across regions, a gap-free invoice series), Part C Java problems on bit layouts, generators under a clock script, the k-sorted window, segments with crashes, worker leases and UUIDv7 ordering.

## 21. Quick revision
> **In one line:** the id design on one card.
>
> **Picture:** the sticky note on the ticket machine.

- Snowflake: 41 ms bits (69.7 years from your epoch) + 10 worker bits + 12 sequence bits; 4,096 per ms per worker.
- Strictly increasing per generator, only roughly ordered across them; synchronized generator.
- Clock back: detect, wait for small steps, fail for big ones; slew NTP.
- Worker ids from leases; stop when the lease is lost.
- Segments: fewer DB calls, gaps on crashes, prefetch the next segment.
- Random keys: thousands of pages touched and ~69 % full; time-ordered keys: tens of pages.
- Ids aren't secrets; send them to JavaScript as strings.
