# System Design Day 73: A Distributed SQL Database (a strongly consistent, horizontally scaled SQL store in the style of Spanner, CockroachDB, YugabyteDB or TiDB: tables split into ranges, each range a consensus group, MVCC versions, transactions across ranges with two-phase commit and a durable transaction record, and timestamps from hybrid or bounded-uncertainty clocks; 40 TB in 74,506 ranges on 100 nodes; why one region commits in 1.5 ms and three regions in 66 ms; 2,000 random runs with crashing coordinators where the real design kept every transfer atomic and four broken variants failed 690 to 1,972 runs; and how often a transaction misses one that finished before it began under each clock design)

**Goal:**
- Design a SQL database that scales writes across many machines and still gives **serializable transactions** and **consistent snapshots**: data in **ranges** (key intervals) replicated by **Raft or Paxos** (LLD Day 73), **MVCC** versions per key, **write intents** as locks, **two-phase commit** across ranges with the decision in one durable **transaction record**, recovery of orphaned intents by whoever meets them, and timestamps that respect real-time order.
- Know the trade-offs: replica placement vs latency vs which outage you survive, classic 2PC vs parallel commits, a timestamp oracle vs hybrid logical clocks vs TrueTime-style commit-wait, uncertainty restarts, and the cost of keeping old versions.
- Ready for: "Design a globally distributed SQL database", "How do distributed transactions work without blocking forever?", "How does Spanner get external consistency?", "Why do CockroachDB transactions sometimes restart?", "What happens when a coordinator dies mid-commit?", "How would you lay out replicas across three regions?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real database was involved: workloads, round trips, disk sizes and clock errors are assumptions fed to arithmetic or to a simulation. What I say about Spanner, CockroachDB, YugabyteDB, TiDB, Percolator, Calvin, TrueTime and NTP is as I know them.
- `SqlEstimates` and `TxnSim` print the same output every run: the same md5 on 6 runs (`ab7b5e30` and `05b6d3da`), and the pasted outputs are a 7th.
- `TxnBench` times the simulation's own code; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`TxnSim`):**
  - **Each run:** 4 to 12 accounts of 100, each on its own shard; 5 to 30 transfers between two random accounts; steps interleave at random; before each step a transaction's coordinator crashes with probability 3% and never returns; snapshot auditors read every account at one timestamp; another auditor reads the newest value of one account per step. A background resolver sweeps leftover intents at the end.
  - **A transfer:** take a start timestamp, read both accounts at it, write an intent on each (aborting on a live intent or on a version newer than the start: "first committer wins"), write the transaction record COMMITTED with a commit timestamp (the commit point), then turn both intents into versions. Timestamps come from one counter (a timestamp oracle, as TiDB and Percolator use, as I know it); the clock experiment is separate.
  - **Checked:** money is conserved; every transfer changed both accounts or neither; no intent is left without a decision; every snapshot audit saw the right total.
- **What I changed after a run:**
  - **An intent resolved twice.** My first version crashed: a slow coordinator went on to finish its intent after another transaction had already finished it from the record. That is how recovery should work, so the coordinator now skips an intent that is no longer its own.
  - **The "decision only in the coordinator" variant** first let others read the decision after the coordinator had crashed, which is exactly what that variant lacks. After the fix it failed 805 runs instead of 690, all with intents stuck at the end.
  - **The clock experiment** first drew each clock's error from ±bound, so two clocks could differ by twice the bound, and uncertainty restarts missed 135 pairs whose clocks were within the bound of the truth. I now draw errors from [0, bound], so "clocks up to X ms apart" means what it says.
- **What the runs showed:**
  - **Sizing:** 40 TB in 512 MiB ranges is 74,506 ranges and 223,517 replicas on 100 nodes (2,235 replicas and about 745 leaseholders each); 60,000 write transactions a second at peak touch 150,000 range writes, 2.0 per range on average, but one hot key at 1% of traffic is 600 writes a second.
  - **Latency:** a commit is a round trip to the nearest majority plus an fsync: 1.5 ms with 3 replicas in one region (lost if that region goes down), 66 ms with one replica per region or 2 + 2 + 1 across three regions (survives any one region), and 1.5 ms with 3 + 1 + 1 (but writes stop if us-east goes down). Classic 2PC over two ranges is 132 ms there; a parallel commit 66 ms.
  - **Transactions:** the real design failed 0 of 2,000 runs with 4,429 crashed coordinators: 14,335 intents were finished from the record by other transactions, 1,192 were aborted by them, none stuck, and 42,920 snapshot audits all saw the right total, while account-by-account audits of the newest values were wrong 1,409 times. Without 2PC: 1,972 runs failed; with the decision only in the coordinator: 805 (1,439 stuck intents); without the write-write check: 1,829 (lost updates); with a recovery that aborts every orphan: 1,576.
  - **Clocks:** with clocks up to 5 ms apart, a transaction that started after another's acknowledgement missed it in 3,769 of 20,000 pairs using local clocks, in 0 using an HLC timestamp carried by the same client, in 0 with commit-wait (13 ms extra per write for a 7 ms bound) and in 0 with uncertainty restarts (3,769 restarts). With clocks 50 ms apart and a 7 ms bound, commit-wait missed 4,950 and restarts 6,752: both depend on the bound being true.
  - **Timed:** a transfer in the simulation took 732.2–889.2 ns through 2PC and 412.2–494.6 ns writing directly; a snapshot read took 3.0–3.6 ns on a key with 1 version, 82.1–95.9 ns with 1,000 and 236.6–313.2 ns with 100,000.
- It builds on Day 4 (databases at scale), Day 5 (CAP and consistency), Day 17 (payment system), Day 24 (distributed key-value store), Day 32 (unique ids), Day 38 (locks and leader election), Day 67 (multi-region active-active) and LLD Day 73 (Paxos).

---

## 1. The problem
> **In one line:** keep SQL, transactions and strong consistency while the data and the write load outgrow one machine and one region.
>
> **Picture:** a bank with branches in three cities, where a transfer between two branches must either happen in both ledgers or in neither, and an auditor at any moment must see the books balance.

A single PostgreSQL or MySQL primary gives transactions but scales writes only vertically, and replicas are behind it. Sharding by hand (Day 4) scales writes but loses cross-shard transactions and joins. A distributed SQL database splits tables into **ranges** of keys, replicates each range with consensus so a majority decides every write, moves and splits ranges automatically, and runs **transactions across ranges** with a commit protocol on top. As I know them, Spanner (Google), CockroachDB, YugabyteDB and TiDB all follow this outline, with different choices for clocks and commit.

## 2. Key definitions
> **In one line:** the vocabulary of distributed transactions.
>
> **Picture:** the labels on the bank's ledgers and stamps.

- **Range (tablet, region):** a contiguous interval of keys, 64 to 512 MiB (sizes as I know them), split when it grows or gets hot.
- **Replica, leaseholder (leader):** each range has 3 or 5 replicas in a consensus group; one holds a **lease** and serves consistent reads and orders writes.
- **MVCC:** every write creates a new version with a timestamp; a read at timestamp t sees the newest version ≤ t. Old versions are garbage-collected after a retention window.
- **Write intent:** a provisional version that also acts as a lock, pointing to its transaction's record.
- **Transaction record:** one durable row per transaction holding its status (PENDING, COMMITTED with a commit timestamp, ABORTED). Writing COMMITTED is the commit point.
- **Two-phase commit (2PC):** prepare every participant (here, write intents), then commit. **Parallel commit:** write the intents and a STAGING record at once; the transaction is committed as soon as all are durable, and anyone can verify that.
- **Snapshot isolation / serializable:** reads at one timestamp; serializable additionally prevents write skew (with read timestamps tracked per key or with read locks).
- **Timestamp oracle (TSO):** one service handing out increasing timestamps. **HLC (hybrid logical clock):** physical time plus a counter, advanced to any timestamp a node receives. **TrueTime:** a clock API returning an interval guaranteed to contain the true time; **commit-wait** waits out that interval.
- **Uncertainty interval:** a read at t treats versions in (t, t + max clock offset] as possibly in its past and restarts above them.
- **External consistency (strict serializability):** if A commits before B starts in real time, B's timestamp is higher than A's.

## 3. Step 1: requirements
> **In one line:** SQL with serializable transactions, survival of a region, and single-digit-millisecond local commits.
>
> **Picture:** the bank's charter.

- **Functional:** SQL tables with secondary indexes; multi-statement transactions across any rows; consistent snapshot reads ("as of" queries); online schema changes; follower reads with bounded staleness for far-away readers.
- **Non-functional (assumed):** 40 TB logical, 20,000 write transactions a second (60,000 at peak), 300,000 reads a second; serializable by default; no acknowledged write lost if a zone or a region fails; local commits of a few milliseconds, cross-region commits under 150 ms; automatic rebalancing.
- **Out of scope:** analytics scans (Day 72's column store, fed by change data capture, Day 59), full-text search, and Byzantine faults.

## 4. Step 2: estimates
> **In one line:** ranges, nodes, per-range load, commit latency per replica layout, and the price of clock uncertainty.
>
> **Picture:** the bank's back-of-envelope ledger.

```java
public class SqlEstimates {                                                     // sizing and latency arithmetic for a distributed SQL database; every input is an assumption
    public static void main(String[] a) {
        double users = 200e6, writeTx = 20_000, peak = 3, readQ = 300_000, logicalTB = 40, rangeMiB = 512, repl = 3, nodeTB = 2.0, fill = 0.6;
        double ranges = logicalTB * 1e12 / (rangeMiB * 1024 * 1024), replicas = ranges * repl, nodes = Math.ceil(logicalTB * repl / (nodeTB * fill));
        System.out.println("1. size and ranges");
        System.out.printf("   %,.0f users, %,.0f TB logical, %.0f replicas: %,.0f TB stored; ranges of %,.0f MiB: %,.0f ranges, %,.0f replicas%n", users, logicalTB, repl, logicalTB * repl, rangeMiB, ranges, replicas);
        System.out.printf("   nodes with %.0f TB disks filled to %.0f%%: %,.0f nodes, %,.0f range replicas per node, about %,.0f leaseholders per node%n", nodeTB, fill * 100, nodes, replicas / nodes, ranges / nodes);
        double rangeWrites = 2.5, perRangeLimit = 1_000;                        // average ranges touched by a write transaction; writes a single range can absorb per second (assumed)
        System.out.println("2. load");
        System.out.printf("   %,.0f write transactions/s (%,.0f at peak), touching %.1f ranges each: %,.0f range writes/s at peak, %,.1f per range on average%n", writeTx, writeTx * peak, rangeWrites, writeTx * peak * rangeWrites, writeTx * peak * rangeWrites / ranges);
        System.out.printf("   a hot range at %,.0f writes/s must split or the key design must change: 1%% of peak traffic on one key is %,.0f writes/s%n", perRangeLimit, writeTx * peak * 0.01);
        System.out.printf("   %,.0f reads/s served by leaseholders: %,.0f per node%n", readQ, readQ / nodes);
        System.out.println("3. commit latency (one consensus write = a round trip to the nearest majority + an fsync of 1 ms)");
        String[] reg = { "us-east", "us-west", "eu-west" }; double[][] rtt = { { 0.5, 65, 80 }, { 65, 0.5, 140 }, { 80, 140, 0.5 } };   // round trips in ms (assumed); 0.5 within a region
        int[][] layouts = { { 0, 0, 0 }, { 0, 1, 2 }, { 0, 0, 1, 1, 2 }, { 0, 0, 0, 1, 2 } };
        String[] names = { "3 replicas in us-east (3 zones)", "3 replicas, one per region", "5 replicas, 2 us-east + 2 us-west + 1 eu-west", "5 replicas, 3 us-east + 1 us-west + 1 eu-west" };
        for (int l = 0; l < layouts.length; l++) {
            int[] lay = layouts[l]; int q = lay.length / 2 + 1; double[] d = new double[lay.length];
            for (int i = 0; i < lay.length; i++) d[i] = i == 0 ? 0 : rtt[0][lay[i]];      // the leaseholder is replica 0, in us-east; its own write needs no round trip
            java.util.Arrays.sort(d); double commit = d[q - 1] + 1;
            StringBuilder lost = new StringBuilder();                               // which single-region outage leaves no majority
            for (int r = 0; r < 3; r++) { int left = 0; for (int x : lay) if (x != r) left++; if (left < q) lost.append(lost.length() > 0 ? ", " : "").append(reg[r]); }
            System.out.printf("   %-46s majority %d of %d: commit %5.1f ms; a region outage that stops writes: %s%n", names[l], q, lay.length, commit, lost.length() == 0 ? "none" : lost);
        }
        System.out.printf("   a read at the us-east leaseholder costs %.1f ms in us-east and %.0f ms from eu-west, unless eu-west may read a slightly stale follower%n", rtt[0][0], rtt[2][0]);
        System.out.println("4. a transaction over 2 ranges, leaseholders in us-east, replicas one per region (65 ms majority)");
        double c = 65 + 1;
        System.out.printf("   classic 2PC: prepare (write intents, %.0f ms) then commit record (%.0f ms) = %.0f ms before the client hears; resolving intents happens after%n", c, c, 2 * c);
        System.out.printf("   parallel commit (intents and a STAGING record written together) = %.0f ms, with the commit made explicit afterwards%n", c);
        System.out.println("5. clocks");
        for (double eps : new double[] { 1, 7, 250 }) System.out.printf("   uncertainty %5.0f ms: commit-wait about %5.0f ms per write (wait until the timestamp is surely past everywhere); or a read restarts if it sees a value inside its %3.0f ms window%n", eps, eps, eps);
        System.out.printf("   at %,.0f write transactions/s, a %.0f ms commit-wait keeps %,.0f transactions waiting at any moment (Little's law)%n", writeTx, 7.0, writeTx * 0.007);
    }
}
```

Real output (JDK 21):

```text
1. size and ranges
   200,000,000 users, 40 TB logical, 3 replicas: 120 TB stored; ranges of 512 MiB: 74,506 ranges, 223,517 replicas
   nodes with 2 TB disks filled to 60%: 100 nodes, 2,235 range replicas per node, about 745 leaseholders per node
2. load
   20,000 write transactions/s (60,000 at peak), touching 2.5 ranges each: 150,000 range writes/s at peak, 2.0 per range on average
   a hot range at 1,000 writes/s must split or the key design must change: 1% of peak traffic on one key is 600 writes/s
   300,000 reads/s served by leaseholders: 3,000 per node
3. commit latency (one consensus write = a round trip to the nearest majority + an fsync of 1 ms)
   3 replicas in us-east (3 zones)                majority 2 of 3: commit   1.5 ms; a region outage that stops writes: us-east
   3 replicas, one per region                     majority 2 of 3: commit  66.0 ms; a region outage that stops writes: none
   5 replicas, 2 us-east + 2 us-west + 1 eu-west  majority 3 of 5: commit  66.0 ms; a region outage that stops writes: none
   5 replicas, 3 us-east + 1 us-west + 1 eu-west  majority 3 of 5: commit   1.5 ms; a region outage that stops writes: us-east
   a read at the us-east leaseholder costs 0.5 ms in us-east and 80 ms from eu-west, unless eu-west may read a slightly stale follower
4. a transaction over 2 ranges, leaseholders in us-east, replicas one per region (65 ms majority)
   classic 2PC: prepare (write intents, 66 ms) then commit record (66 ms) = 132 ms before the client hears; resolving intents happens after
   parallel commit (intents and a STAGING record written together) = 66 ms, with the commit made explicit afterwards
5. clocks
   uncertainty     1 ms: commit-wait about     1 ms per write (wait until the timestamp is surely past everywhere); or a read restarts if it sees a value inside its   1 ms window
   uncertainty     7 ms: commit-wait about     7 ms per write (wait until the timestamp is surely past everywhere); or a read restarts if it sees a value inside its   7 ms window
   uncertainty   250 ms: commit-wait about   250 ms per write (wait until the timestamp is surely past everywhere); or a read restarts if it sees a value inside its 250 ms window
   at 20,000 write transactions/s, a 7 ms commit-wait keeps 140 transactions waiting at any moment (Little's law)
```

- **Ranges are the unit of everything:** 74,506 of them, each its own consensus group; 2,235 replicas per node means the system must batch heartbeats and coalesce Raft traffic (as I know it, CockroachDB and TiKV both do).
- **Average load is tiny, hot keys are not:** 2.0 writes a second per range on average, but a counter or a "latest" row taking 1% of traffic is 600 writes a second on one range; no split helps a single key.
- **Latency is placement:** a majority must acknowledge each write, so the commit latency is the round trip to the second-nearest (3 replicas) or third-nearest (5 replicas) replica. Keeping a majority in one region makes commits fast and makes that region a single point of failure for writes.
- **Clock uncertainty is paid on every write** (commit-wait) or on some reads (restarts); 7 ms of commit-wait at 20,000 transactions a second keeps 140 transactions waiting at any moment.

## 5. Step 3: the API
> **In one line:** SQL over a wire protocol, with a few distributed extras.
>
> **Picture:** the bank's counter windows.

- **SQL:** `BEGIN; SELECT …; UPDATE …; COMMIT;` over the PostgreSQL wire protocol (CockroachDB, YugabyteDB) or MySQL's (TiDB), as I know them.
- **Errors the client must handle:** a **retryable** serialization error (SQLSTATE 40001) when a transaction restarts; the driver or the application retries the whole transaction, so transactions must be idempotent or retried as a unit.
- **Time travel:** `SELECT … AS OF SYSTEM TIME '-10s'` (CockroachDB syntax) for a consistent, slightly stale, lock-free read served by any replica.
- **Placement:** per table or per row (`REGIONAL BY ROW`, partitioning by a region column) so a user's rows live near the user.
- **Admin:** `SPLIT AT`, zone configurations (replicas, constraints, lease preferences), and `SHOW RANGES`.

## 6. Step 4: the data model
> **In one line:** a sorted key-value map underneath, with SQL rows and index entries encoded as keys.
>
> **Picture:** every ledger line rewritten as one entry in a giant sorted card index.

- **Row key:** `/table/index/primary-key` → the row's columns; a **secondary index** entry is `/table/index2/indexed-columns/primary-key` → nothing or covering columns. One SQL `UPDATE` can therefore touch several ranges (the row and each index), which is why `SqlEstimates` assumed 2.5 ranges per write transaction.
- **MVCC versions:** `key@timestamp` → value, newest first, plus at most one intent per key.
- **Transaction records:** stored in the range of the transaction's first written key (its "anchor"), so the record is replicated like any data.
- **Primary keys:** sequential keys (auto-increment, timestamps) send every insert to the last range; use UUIDs, hash-sharded indexes, or a leading shard column (Day 32).

## 7. Step 5: the high-level design
> **In one line:** a stateless SQL layer over a transactional, replicated, range-partitioned key-value layer, with a placement driver and clocks.
>
> **Picture:** clerks at the counter, ledgers in many vaults each kept by a committee, and one office deciding which vault holds which ledger.

1. **SQL gateway (any node):** parses and plans, then runs the plan as reads and writes to ranges; it is the **coordinator** of the client's transaction.
2. **Range lookup:** a two-level index of ranges (meta ranges), cached in every gateway; a stale cache gets a redirect.
3. **Ranges:** each a Raft (or Paxos) group; the leaseholder serves reads at its lease and proposes writes; followers serve stale reads.
4. **Transactions:** intents on every written key, the record at the anchor, commit by writing COMMITTED (or STAGING with parallel commits), and asynchronous intent resolution.
5. **Placement driver:** splits, merges and moves ranges and leases by size, load and constraints (the PD in TiDB, as I know it; gossip-based in CockroachDB).
6. **Clocks:** a TSO, an HLC with a maximum offset enforced by self-checks, or TrueTime with GPS and atomic clocks; the choice decides how external consistency is achieved (section 10).
7. **Garbage collection** of versions older than the retention window, and of transaction records after their intents are resolved.

## 8. Deep dive: atomic commit and recovery
> **In one line:** one durable record per transaction is the single source of truth, so anyone can finish or abort a transaction whose coordinator died.
>
> **Picture:** the transfer slip filed in one vault; a clerk who finds a half-done transfer checks the slip instead of waiting for the clerk who started it.

```java
import java.util.*;

public class TxnSim {                                                           // distributed transactions over sharded MVCC: 2PC with a durable record, recovery, snapshot reads, and clocks
    enum Rec { NONE, COMMITTED, ABORTED }
    record Ver(int value, int txn) {}
    record Intent(int txn, int value) {}
    static final class Txn { int id, a, b, amt, step; long startTs, commitTs; boolean dead, done; int va, vb; Txn(int id, int a, int b, int amt) { this.id = id; this.a = a; this.b = b; this.amt = amt; } }
    static final class Variant { final String name; boolean atomic = true, durableRecord = true, conflictCheck = true, blindAbort; Variant(String n) { name = n; } }
    static final class World {
        final Variant v; final int keys; final List<TreeMap<Long, Ver>> vers = new ArrayList<>(); final Intent[] intent; final Map<Integer, Rec> record = new HashMap<>(); final Map<Integer, Txn> txns = new HashMap<>();
        long now; int committed, conflicts, declined, crashed, resolvedByOthers, abortedByOthers, blockedReads;
        World(Variant v, int keys) { this.v = v; this.keys = keys; intent = new Intent[keys]; for (int k = 0; k < keys; k++) { TreeMap<Long, Ver> m = new TreeMap<>(); m.put(0L, new Ver(100, -1)); vers.add(m); } }
        long next() { return ++now; }
        Rec rec(int t) { if (!v.durableRecord && txns.containsKey(t) && txns.get(t).dead) return Rec.NONE; return record.getOrDefault(t, Rec.NONE); }   // without a durable record, the decision dies with the coordinator
        boolean ownerGone(Intent in) { Txn o = txns.get(in.txn()); return o.dead; }
        void resolve(int k) {                                                   // what anyone may do with an intent left by a dead coordinator
            Intent in = intent[k]; if (in == null) return; Rec r = rec(in.txn());
            if (r == Rec.COMMITTED && !v.blindAbort) { vers.get(k).put(txns.get(in.txn()).commitTs, new Ver(in.value(), in.txn())); intent[k] = null; resolvedByOthers++; }
            else if (r == Rec.ABORTED || (r == Rec.COMMITTED && v.blindAbort)) { intent[k] = null; abortedByOthers++; }
            else if (ownerGone(in) && v.durableRecord) { record.put(in.txn(), Rec.ABORTED); intent[k] = null; abortedByOthers++; }   // no record yet: abort it, durably, so it can never commit
        }
        Integer read(int k, long ts, int self) {                                // a snapshot read; null means "must wait"
            Intent in = intent[k];
            if (in != null && in.txn() != self) {
                if (ownerGone(in) || rec(in.txn()) != Rec.NONE) resolve(k);
                in = intent[k];
                if (in != null && in.txn() != self && rec(in.txn()) == Rec.NONE && ownerGone(in)) return null;   // undecided and nobody can decide: blocked
            }
            return vers.get(k).floorEntry(ts).getValue().value();               // a live, undecided intent will commit above every timestamp already handed out
        }
        void abortSelf(Txn t) { for (int k : new int[] { t.a, t.b }) if (intent[k] != null && intent[k].txn() == t.id) intent[k] = null; record.put(t.id, Rec.ABORTED); t.done = true; }
        boolean prepare(Txn t, int k, int value) {
            Intent in = intent[k];
            if (in != null && in.txn() != t.id) { resolve(k); in = intent[k]; if (in != null) { conflicts++; abortSelf(t); return false; } }   // held by a live transaction: give up (no waiting, no deadlock)
            if (v.conflictCheck && vers.get(k).lastKey() > t.startTs) { conflicts++; abortSelf(t); return false; }   // someone committed after our snapshot: first committer wins
            if (!v.atomic) { vers.get(k).put(next(), new Ver(value, t.id)); return true; }   // the broken variant: each shard commits on its own
            intent[k] = new Intent(t.id, value); return true;
        }
        void step(Txn t) {
            switch (t.step++) {
                case 0 -> t.startTs = next();
                case 1 -> { Integer a = read(t.a, t.startTs, t.id), b = read(t.b, t.startTs, t.id); if (a == null || b == null) { blockedReads++; conflicts++; abortSelf(t); return; } t.va = a; t.vb = b; if (a < t.amt) { declined++; t.done = true; } }
                case 2 -> prepare(t, t.a, t.va - t.amt);
                case 3 -> { if (prepare(t, t.b, t.vb + t.amt) && !v.atomic) { committed++; t.done = true; } }
                case 4 -> { if (rec(t.id) == Rec.NONE) { t.commitTs = next(); record.put(t.id, Rec.COMMITTED); committed++; } else t.done = true; }   // the commit point: one durable write
                case 5 -> finish(t, t.a);
                default -> { finish(t, t.b); t.done = true; }
            }
        }
        void finish(Txn t, int k) {                                             // make the write a committed version, unless a reader already did
            if (intent[k] != null && intent[k].txn() == t.id) { vers.get(k).put(t.commitTs, new Ver(intent[k].value(), t.id)); intent[k] = null; }
        }
        int total(long ts) { int s = 0; for (int k = 0; k < keys; k++) { Integer x = read(k, ts, -1); if (x == null) return Integer.MIN_VALUE; s += x; } return s; }
    }
    static String run(Variant v, long seed, long[] st) {                        // one random run; returns the first violation or null
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); int keys = 4 + r.nextInt(9), n = 5 + r.nextInt(26); World w = new World(v, keys); List<Txn> live = new ArrayList<>();
        int snapBad = 0, latestBad = 0, audits = 0; int[] latestAudit = null; int auditPos = 0;
        for (int i = 0; i < n; i++) { int a = r.nextInt(keys), b = (a + 1 + r.nextInt(keys - 1)) % keys; Txn t = new Txn(i, a, b, 1 + r.nextInt(60)); w.txns.put(i, t); }
        int started = 0;
        while (started < n || !live.isEmpty()) {
            double u = r.nextDouble();
            if (started < n && (live.isEmpty() || u < 0.25)) { live.add(w.txns.get(started++)); continue; }
            if (u < 0.30) { audits++; if (w.total(w.next()) != 100 * keys) snapBad++; continue; }   // an auditor reads every account at one snapshot
            if (u < 0.40) {                                                     // another auditor reads the newest committed value of one account per step
                if (latestAudit == null) { latestAudit = new int[keys]; auditPos = 0; }
                latestAudit[auditPos] = w.vers.get(auditPos).lastEntry().getValue().value(); if (++auditPos == keys) { if (Arrays.stream(latestAudit).sum() != 100 * keys) latestBad++; latestAudit = null; }
                continue;
            }
            if (live.isEmpty()) continue;
            Txn t = live.get(r.nextInt(live.size()));
            if (r.nextDouble() < 0.03) { t.dead = true; w.crashed++; live.remove(t); continue; }   // the coordinator dies before this step
            w.step(t); if (t.done) live.remove(t);
        }
        int stuck = 0; for (int k = 0; k < keys; k++) { w.resolve(k); if (w.intent[k] != null) stuck++; }   // a background resolver sweeps what is left
        int sum = 0; for (int k = 0; k < keys; k++) sum += w.vers.get(k).lastEntry().getValue().value();
        Map<Integer, Integer> writes = new HashMap<>(); for (TreeMap<Long, Ver> m : w.vers) for (Ver x : m.values()) if (x.txn() >= 0) writes.merge(x.txn(), 1, Integer::sum);
        String bad = null;
        if (stuck > 0) bad = stuck + " intents stuck with no decision";
        else if (sum != 100 * keys) bad = "money not conserved: " + sum + " instead of " + 100 * keys;
        else for (Txn t : w.txns.values()) { int c = writes.getOrDefault(t.id, 0); if (c != 0 && c != 2) { bad = "transaction " + t.id + " applied on 1 of 2 accounts"; break; } }
        if (bad == null && snapBad > 0) bad = snapBad + " snapshot audits saw a wrong total";
        if (st != null) { st[0] += n; st[1] += w.committed; st[2] += w.conflicts; st[3] += w.declined; st[4] += w.crashed; st[5] += w.resolvedByOthers; st[6] += w.abortedByOthers; st[7] += audits; st[8] += snapBad; st[9] += latestBad; st[10] += stuck; st[11] += w.blockedReads; }
        return bad;
    }
    // ---- clocks: does a transaction that starts after another one's acknowledgement see it? ----
    static String clocks(String how, double skew, double eps, long seed) {
        Random r = new Random(seed); int bad = 0, restarts = 0; double wait = 0; int pairs = 20_000;
        for (int i = 0; i < pairs; i++) {
            double offX = r.nextDouble() * skew, offY = r.nextDouble() * skew, tA = 1_000 + r.nextDouble() * 1_000, gap = r.nextDouble() * 2;
            double tsA = tA + offX, ack = tA + 1, tsB;
            if (how.equals("commit-wait")) { tsA = tA + offX + eps; double until = tsA + eps - offX; ack = Math.max(ack, until); wait += Math.max(0, until - (tA + 1)); }   // wait until the local clock minus eps passes tsA
            double tB = ack + gap, localB = tB + offY;
            switch (how) {
                case "HLC, same client" -> tsB = Math.max(localB, tsA);         // the client carries the highest timestamp it has seen
                case "commit-wait" -> tsB = localB + eps;
                case "uncertainty restart" -> { tsB = localB; if (tsA > tsB && tsA <= tsB + eps) { tsB = tsA; restarts++; } }   // a value in (ts, ts + max offset] might be in the past: restart above it
                default -> tsB = localB;                                        // local clock, or HLC without a token from the writer
            }
            if (tsB < tsA) bad++;
        }
        return String.format("%-26s clocks up to %4.1f ms apart, bound %4.1f ms: B missed A in %,6d of %,d pairs; restarts %,6d; average commit-wait %5.2f ms", how, skew, eps, bad, pairs, restarts, wait / pairs);
    }
    public static void main(String[] a) {
        Variant real = new Variant("real design: 2PC, durable record, recovery");
        Variant noAtomic = new Variant("each shard commits on its own (no 2PC)"); noAtomic.atomic = false;
        Variant noRecord = new Variant("2PC, decision kept only in the coordinator"); noRecord.durableRecord = false;
        Variant noCheck = new Variant("no write-write conflict check"); noCheck.conflictCheck = false;
        Variant blind = new Variant("recovery aborts every orphaned intent"); blind.blindAbort = true;
        System.out.println("1. 2,000 random runs each: 4-12 accounts of 100 on their own shards, 5-30 transfers, coordinators crash with 3% per step, auditors read totals:");
        for (Variant v : List.of(real, noAtomic, noRecord, noCheck, blind)) {
            long[] st = new long[12]; int bad = 0; String first = null;
            for (long s = 1; s <= 2_000; s++) { String x = run(v, s, st); if (x != null) { bad++; if (first == null) first = "seed " + s + ": " + x; } }
            System.out.printf("   %-44s failing runs %,5d of 2,000%s%n", v.name, bad, first == null ? "" : "; first: " + first);
            if (v == real) {
                System.out.printf("      %,d transfers: %,d committed, %,d aborted on conflicts, %,d declined (too little money), %,d coordinators crashed%n", st[0], st[1], st[2], st[3], st[4]);
                System.out.printf("      orphaned intents: %,d committed by others from the record, %,d aborted by others; stuck at the end: %d%n", st[5], st[6], st[10]);
                System.out.printf("      audits: %,d snapshot audits, %d with a wrong total; audits of the newest value account by account: %,d with a wrong total%n", st[7], st[8], st[9]);
            }
            if (v == noRecord) System.out.printf("      intents stuck at the end over all runs: %,d; transactions aborted because a read found an undecided intent: %,d%n", st[10], st[11]);
        }
        System.out.println("2. clocks: transaction A writes on node X; after its acknowledgement, B starts on node Y and reads (20,000 pairs per row; the bound is the uncertainty a design assumes):");
        String[] hows = { "local clock", "HLC, same client", "HLC, another client", "commit-wait", "uncertainty restart" };
        for (double skew : new double[] { 0.5, 5, 50 }) for (String h : hows) System.out.println("   " + clocks(h, skew, 7, 73));
    }
}
```

Real output (JDK 21):

```text
1. 2,000 random runs each: 4-12 accounts of 100 on their own shards, 5-30 transfers, coordinators crash with 3% per step, auditors read totals:
   real design: 2PC, durable record, recovery   failing runs     0 of 2,000
      35,120 transfers: 10,157 committed, 20,617 aborted on conflicts, 522 declined (too little money), 4,429 coordinators crashed
      orphaned intents: 14,335 committed by others from the record, 1,192 aborted by others; stuck at the end: 0
      audits: 42,920 snapshot audits, 0 with a wrong total; audits of the newest value account by account: 1,409 with a wrong total
   each shard commits on its own (no 2PC)       failing runs 1,972 of 2,000; first: seed 1: 5 snapshot audits saw a wrong total
   2PC, decision kept only in the coordinator   failing runs   805 of 2,000; first: seed 1: 1 intents stuck with no decision
      intents stuck at the end over all runs: 1,439; transactions aborted because a read found an undecided intent: 2,595
   no write-write conflict check                failing runs 1,829 of 2,000; first: seed 1: money not conserved: 842 instead of 900
   recovery aborts every orphaned intent        failing runs 1,576 of 2,000; first: seed 1: money not conserved: 828 instead of 900
2. clocks: transaction A writes on node X; after its acknowledgement, B starts on node Y and reads (20,000 pairs per row; the bound is the uncertainty a design assumes):
   local clock                clocks up to  0.5 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   HLC, same client           clocks up to  0.5 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   HLC, another client        clocks up to  0.5 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   commit-wait                clocks up to  0.5 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait 13.00 ms
   uncertainty restart        clocks up to  0.5 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   local clock                clocks up to  5.0 ms apart, bound  7.0 ms: B missed A in  3,769 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   HLC, same client           clocks up to  5.0 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   HLC, another client        clocks up to  5.0 ms apart, bound  7.0 ms: B missed A in  3,769 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   commit-wait                clocks up to  5.0 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait 13.00 ms
   uncertainty restart        clocks up to  5.0 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts  3,769; average commit-wait  0.00 ms
   local clock                clocks up to 50.0 ms apart, bound  7.0 ms: B missed A in  9,266 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   HLC, same client           clocks up to 50.0 ms apart, bound  7.0 ms: B missed A in      0 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   HLC, another client        clocks up to 50.0 ms apart, bound  7.0 ms: B missed A in  9,266 of 20,000 pairs; restarts      0; average commit-wait  0.00 ms
   commit-wait                clocks up to 50.0 ms apart, bound  7.0 ms: B missed A in  4,950 of 20,000 pairs; restarts      0; average commit-wait 13.00 ms
   uncertainty restart        clocks up to 50.0 ms apart, bound  7.0 ms: B missed A in  6,752 of 20,000 pairs; restarts  2,514; average commit-wait  0.00 ms
```

- **The real design held:** 0 failing runs of 2,000, with 4,429 coordinators crashing at random steps. Other transactions met 15,527 orphaned or unfinished intents: 14,335 belonged to transactions whose record said COMMITTED and were finished from it; 1,192 belonged to dead transactions with no record and were aborted, durably, so the dead coordinator could never commit them later. No intent was left stuck.
- **Each variant breaks one rule:**
  - **Each shard commits on its own:** 1,972 failing runs. A crash between the two writes destroys or creates money, and snapshot audits see half-done transfers.
  - **Decision only in the coordinator (classic blocking 2PC):** 805 failing runs, 1,439 intents stuck at the end with nobody able to decide, and 2,595 transactions aborted because they met an undecided intent. That is 2PC's well-known blocking problem; the durable record (replicated by consensus) removes it.
  - **No write-write check:** 1,829 failing runs. Two transfers read the same balance at their snapshots and both write, and one update is lost.
  - **Recovery that aborts every orphan:** 1,576 failing runs. A transaction whose record says COMMITTED had one intent finished by its coordinator and the other aborted by a stranger: half a transfer.
- **Contention is real:** 20,617 of 35,120 transfers aborted on conflicts, because a few accounts took up to 30 overlapping transfers. Real systems wait in a queue for the lock holder instead of aborting at once, and push the holder's timestamp, as I know it, so conflicts cost latency rather than retries.

## 9. Deep dive: snapshots and MVCC
> **In one line:** a read at one timestamp sees one consistent state of every range, without locking anything.
>
> **Picture:** the auditor photographs every ledger at the same instant.

- **The audit result:** 42,920 snapshot audits, 0 with a wrong total; 1,409 account-by-account audits of the newest values had a wrong total, because they mixed states from different moments.
- **Why an undecided intent can be skipped here:** a live transaction gets its commit timestamp only when it writes its record, from the same counter, so its commit timestamp will be above every snapshot already handed out. With real clocks this is not automatic: a reader that meets an intent with a timestamp below its own must wait for or push the writer (as I know it, CockroachDB pushes the writer's timestamp forward).
- **Versions cost reads:** `TxnBench` read one key at random snapshots in 3.0–3.6 ns with 1 version, 82.1–95.9 ns with 1,000, and 236.6–313.2 ns with 100,000. GC keeps the version list short; a very long retention window or a hot key updated thousands of times a second makes reads slower.

## 10. Deep dive: clocks and external consistency
> **In one line:** a timestamp from a skewed clock can be lower than one handed out earlier elsewhere; carry timestamps along causal paths, wait out the uncertainty, or restart when in doubt.
>
> **Picture:** two branch clocks that disagree by a few minutes: a transfer stamped 10:02 in one city looks "after" a deposit stamped 10:04 in the other, although it happened later.

- **The pairs experiment:** A writes on node X; after A's acknowledgement, B starts on node Y and reads. With clocks up to 0.5 ms apart, every design was fine (B starts at least 1 ms later). With clocks up to 5 ms apart:
  - **Local clocks:** B missed A in 3,769 of 20,000 pairs.
  - **HLC with the client carrying A's timestamp:** 0. **HLC with a different client** (no causal path): 3,769, the same as local clocks. HLC orders causally related events, not unrelated ones.
  - **Commit-wait with a 7 ms bound** (TrueTime's approach, as I know it): 0, at 13 ms extra per write (2 × 7 ms, minus the 1 ms commit).
  - **Uncertainty restart with a 7 ms bound** (CockroachDB's approach, as I know it): 0 misses, paid by 3,769 restarts.
- **When the bound is false** (clocks 50 ms apart, bound 7 ms), commit-wait missed 4,950 pairs and restarts 6,752. Both designs are only as correct as their clock bound, which is why Spanner invests in GPS and atomic clocks and CockroachDB nodes shut themselves down when their clock drifts too far from the others, as I know it.
- **A timestamp oracle** avoids the problem entirely at the price of a round trip to one service per transaction (TiDB, Percolator).

## 11. Deep dive: the cost of a transaction, timed
> **In one line:** in-process, 2PC bookkeeping is a few hundred nanoseconds; on a network, round trips dominate everything.
>
> **Picture:** the paperwork of a transfer vs the walk between vaults.

```java
import java.util.*;
import java.util.function.*;

public class TxnBench {                                                         // in-process cost of a 2PC transfer, and of snapshot reads as versions pile up
    static long sink;
    static double median(DoubleSupplier f) { double[] t = new double[5]; f.getAsDouble(); for (int i = 0; i < 5; i++) t[i] = f.getAsDouble(); Arrays.sort(t); return t[2]; }
    static double transfers(boolean atomic, int n) {                           // uncontended transfers between neighbouring accounts, no crashes
        return median(() -> {
            TxnSim.Variant v = new TxnSim.Variant("bench"); v.atomic = atomic; TxnSim.World w = new TxnSim.World(v, 1_000); long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) { TxnSim.Txn t = new TxnSim.Txn(i, i % 1_000, (i + 1) % 1_000, 1); w.txns.put(i, t); while (!t.done) w.step(t); }
            sink += w.committed; if (w.committed != n) throw new AssertionError(w.committed + " of " + n);
            return (System.nanoTime() - t0) / (double) n;
        });
    }
    static double reads(int versions) {                                         // snapshot reads at random timestamps on one key with many versions
        TreeMap<Long, TxnSim.Ver> m = new TreeMap<>(); for (int i = 0; i < versions; i++) m.put((long) i * 10, new TxnSim.Ver(i, i));
        Random r = new Random(73); long[] ts = new long[1 << 16]; for (int i = 0; i < ts.length; i++) ts[i] = r.nextInt(versions * 10);
        return median(() -> { long t0 = System.nanoTime(), s = 0; for (int k = 0; k < 20; k++) for (long t : ts) s += m.floorEntry(t).getValue().value(); sink += s; return (System.nanoTime() - t0) / (20.0 * ts.length); });
    }
    public static void main(String[] a) {
        System.out.printf("transfer through 2PC (2 intents, a record, 2 resolves)   %7.1f ns%n", transfers(true, 200_000));
        System.out.printf("transfer with each shard writing directly (no 2PC)     %7.1f ns%n", transfers(false, 200_000));
        for (int v : new int[] { 1, 1_000, 100_000 }) System.out.printf("snapshot read, %,7d versions of the key                 %7.1f ns%n", v, reads(v));
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
transfer through 2PC (2 intents, a record, 2 resolves)     732.2 ns
transfer with each shard writing directly (no 2PC)       412.2 ns
snapshot read,       1 versions of the key                     3.0 ns
snapshot read,   1,000 versions of the key                    82.1 ns
snapshot read, 100,000 versions of the key                   236.6 ns
```

- **Over 7 runs:** an uncontended transfer took 732.2–889.2 ns through 2PC and 412.2–494.6 ns writing directly, so the 2PC path took 1.8–2.0 times as long: intents, the record and their resolution added 320–443 ns. Both include creating versions on 1,000 accounts.
- **On a network,** section 4 is what matters: 66 ms per consensus round across regions, 132 ms for classic 2PC; batching, parallel commits, one-phase commits for single-range transactions and pipelined writes are how real systems cut round trips (as I know it).

## 12. Schema changes, splits and rebalancing
> **In one line:** everything that moves data does so online, one range at a time.
>
> **Picture:** moving a ledger to a new vault while clerks keep writing in it.

- **Splits:** when a range passes its size or load threshold, it splits at a key; the split is itself a transaction on the meta range.
- **Rebalancing:** add a replica on a new node (snapshot plus log catch-up), then remove one old replica; move leases to follow load or region preferences.
- **Online schema changes:** in versioned steps (as I know it, from Google's F1 paper) so that no two nodes more than one schema version apart can disagree: add a column as "write-only", backfill, then make it public.
- **Hot spots:** load-based splitting, hash-sharded indexes for sequential keys, and application changes for single hot keys (sharded counters, Day 47).

## 13. Failures and changes
> **In one line:** consensus covers replicas, the record covers coordinators, and clock checks cover time.
>
> **Picture:** the bank's emergency plan.

- **A node dies:** its leases move after they expire (a few seconds); ranges with a majority left keep working; the placement driver re-replicates.
- **A coordinator dies:** its record (replicated) decides; intents are resolved by whoever meets them (section 8).
- **A region dies:** with one replica per region or 2 + 2 + 1, writes continue at about the same latency; with a majority in the lost region, writes to those ranges stop (section 4).
- **A network partition:** the side with a majority of a range keeps it; the other side's leaseholder loses its lease and stops serving consistent reads.
- **Clock drift beyond the bound:** the node must stop (section 10); silently continuing risks stale reads.
- **A long-running transaction:** holds intents and blocks GC; limit transaction size and duration, and use `AS OF SYSTEM TIME` for big reads.

## 14. Java built-ins used today, explained
> **In one line:** a few collections carried the whole simulation.
>
> **Picture:** the clerk's filing tools.

- **`TreeMap<Long, Ver>` per key:** MVCC versions. `floorEntry(ts)` is a snapshot read (O(log v), timed in section 9); `lastKey()` is the newest commit, for the first-committer-wins check.
- **`record Ver`, `record Intent`:** immutable versions and intents.
- **`HashMap<Integer, Rec>`:** the transaction records; `getOrDefault` gives NONE for a transaction that never wrote one.
- **`enum Rec`:** NONE, COMMITTED, ABORTED, the status machine of the record.
- **`Random` with a scrambled seed:** reproducible interleavings and crashes (the scrambling avoids the correlated first values of `java.util.Random` with small seeds, LLD Day 73).

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from the estimates.
>
> **Picture:** the transfers that went wrong.

1. **Committing each shard independently** (1,972 failing runs).
2. **Keeping the commit decision only in the coordinator** (805 runs, stuck intents).
3. **Snapshot isolation without a write-write check** (1,829 runs, lost updates).
4. **Recovering by aborting everything orphaned** (1,576 runs, half transfers).
5. **Auditing with "latest" reads instead of one snapshot** (1,409 wrong totals).
6. **Trusting local clocks for ordering** (3,769 of 20,000 misses at 5 ms).
7. **Assuming a clock bound you can't enforce** (4,950 misses with commit-wait at 50 ms).
8. **Putting a majority of replicas in one region** and calling it multi-region (section 4).
9. **Sequential primary keys** that send all inserts to one range.
10. **Not retrying serialization errors** in the client.

## 16. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the auditor's form.

- [ ] Ranges replicated by consensus; leaseholders for reads; replicas spread so the expected outage leaves a majority.
- [ ] One durable transaction record per transaction; commit = writing it.
- [ ] Intents resolved by anyone from the record; a dead transaction without a record is aborted durably.
- [ ] First committer wins (or locks) on write-write conflicts; serializable needs read tracking too.
- [ ] Snapshot reads at one timestamp across ranges.
- [ ] Clock design chosen: TSO, HLC with max-offset checks and uncertainty restarts, or commit-wait with a real bound.
- [ ] Retryable errors surfaced and retried by clients.
- [ ] MVCC GC window vs long transactions and time-travel queries.
- [ ] Hot-key and sequential-key plans.
- [ ] Online schema changes in versioned steps.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the bank's FAQ.

1. **How do you commit across shards?** Write intents everywhere, then one durable record; the record decides, and intents follow it.
2. **What if the coordinator dies?** Anyone who meets an intent reads the record: COMMITTED → finish it; no record and the owner is dead → write ABORTED and remove it.
3. **Why does classic 2PC block?** Participants that voted yes can't decide alone; if the decision lived only in the coordinator, they wait for it (805 failing runs here).
4. **How do snapshot reads work?** MVCC: read the newest version ≤ t on every range.
5. **How does Spanner order transactions?** TrueTime gives an interval; the commit timestamp is the interval's top, and the commit waits until that time has surely passed everywhere (2ε).
6. **And CockroachDB?** HLC timestamps, a maximum clock offset, and reads that restart when they see a version in their uncertainty window (3,769 restarts here, 0 misses).
7. **Why not a timestamp oracle?** It's simplest and correct, but every transaction pays a round trip to one service, which is hard across regions.
8. **How many replicas, where?** 3 in one region for speed (lost with the region), 3 across regions or 2 + 2 + 1 for region survival at cross-region commit latency (66 ms here).
9. **Hot rows?** Splits don't help one key; redesign (sharded counters), or batch.
10. **Serializable vs snapshot isolation?** SI allows write skew (two transactions each read what the other writes); serializable systems track reads or use timestamp ordering to prevent it.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the bank's incident log.

1. **Many 40001 retry errors after a launch.** A hot row or index range; check contention metrics and the key design.
2. **p99 commit latency jumped from 5 to 70 ms.** A lease or a replica majority moved to another region; check lease preferences and zone constraints.
3. **Reads slow down over the day and recover at night.** Versions piling up on hot keys (section 9) or GC falling behind.
4. **A node logs that its clock is too far off and exits.** The max-offset check working; fix NTP before restarting.
5. **Inserts all go to one node.** A sequential primary key; switch to UUIDs or hash-sharded indexes.
6. **A region outage stopped writes although "we have 5 replicas".** Three of them were in that region (the 3 + 1 + 1 row of section 4).

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the bank's training day and pocket card.

- **Practice:** [Day 73 practice problems](day-73-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (MVCC snapshot reads, intents and first-committer-wins, the transaction record and recovery, commit latency per replica layout, hybrid logical clocks, and uncertainty restarts).
- **Quick revision:**
  - Ranges + consensus per range; leaseholders serve reads.
  - Intents + one durable record; anyone resolves from the record.
  - MVCC snapshots: newest version ≤ t; GC old versions.
  - Clocks: TSO, HLC + uncertainty restarts, or TrueTime + commit-wait; all need a true bound or one oracle.
  - Placement decides latency and which outage you survive.
