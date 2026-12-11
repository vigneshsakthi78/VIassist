# System Design Day 38: Design a Distributed Lock Service and Leader Election Like Chubby, ZooKeeper or etcd (requirements, estimates for 50,000 client sessions, leases instead of forever-locks, why a lease alone is not safe when a client freezes: 38,303 writes by clients that had already lost the lock in a simulation, 19,161 even when the client checks its lease right before writing, 5,031 with fencing tokens checked only on write, and 0 when the new holder registers its token at once, starting the lease clock when the request is sent, clock drift and safety margins, Raft-style elections where fixed 150 ms timeouts elected a leader in only 65 of 1,000 runs and randomized 150–300 ms timeouts in all 1,000 with a median of 201 ms, a partitioned minority pushing its term to 27 and deposing a healthy leader on heal unless pre-vote is used, waiter queues without a thundering herd, and when not to use a distributed lock at all)

**Goal:**
- Design the service other services use to agree on things: **who holds a lock**, **who is the leader**, **which config is current**. Examples: one scheduler instance running a cron job, one primary database, one writer per partition.
- Explain the hard parts: **a holder can crash or freeze while holding the lock** (so locks must expire), **an expired holder may not know it has expired** (so the resource must reject it), **clocks drift and messages are delayed** (so the client must be conservative), **elections must finish quickly but never produce two leaders in one term**, and **the service itself must survive server failures** (a majority quorum).
- Ready for: "Design a distributed lock", "How does leader election work?", "Is Redis `SET NX PX` a safe lock?", "What is a fencing token?", "Why does Raft use random election timeouts?", "Why 5 servers and not 4?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries, and printed the same output on 3 runs each (same md5).
- Three of them are **simulations with fixed seeds and made-up but stated numbers** (lease 10 s, pauses of 5–30 s for 10% of writes, message delays 5–15 ms, 5 nodes). Their outputs are exact for those assumptions but describe a toy. Use them for directions and ratios, not for real-world rates.
- `Election` is a **simplified** Raft election: votes, terms, randomized timeouts, heartbeats and pre-vote, but **no log**, so the "is the candidate's log up to date?" vote rule is left out. Its safety check (never two leaders in one term) passed in every run.
- How Chubby, ZooKeeper, etcd, Consul and Redis (including Redlock) behave is described **as I know them, not run here**. Check their documentation for details that matter to you.
- One correction made while building it: the election table's first column was labelled "avg elections" but counted the highest term minus 1, which includes split rounds; it is now named **rounds** and explained in the program.

---

## 1. The problem
> **In one line:** many machines must agree on one owner for a job, a lock or a leader role, even when machines crash, freeze, or lose the network.
>
> **Picture:** one talking stick in a meeting: only the person holding it may speak. If they faint while holding it, the group must take it back; and if they wake up, they must not start talking again over the new holder.

- A **lock service** hands out named locks to clients, for a limited time (a **lease**), and tells waiting clients when a lock frees up.
- **Leader election** is the same thing with one well-known lock: whoever holds `/service/leader` is the leader.
- The lock service itself runs on **3 or 5 servers** that agree through a consensus protocol (Raft in etcd and Consul, Zab in ZooKeeper, Paxos in Chubby, as I know them), so it survives one or two of them failing.
- It is a **coordination** service: small data, few writes, very high importance. It is not a database for application data.

## 2. Key definitions
> **In one line:** the vocabulary of agreeing on an owner.
>
> **Picture:** the rules printed on the back of the talking stick.

| Term | Meaning |
|---|---|
| Mutual exclusion | at most one holder at a time |
| Lease | a lock that expires after a fixed time unless renewed |
| Session | a client's connection to the lock service, kept alive by heartbeats; its locks die with it |
| Keep-alive / renew | a message that extends the session or lease |
| Process pause | the client stops running for a while (GC, VM migration, swapping, a laptop lid) without knowing it |
| Fencing token | a number that grows with every grant; the protected resource rejects requests carrying an older number |
| Clock drift | a clock running a bit fast or slow; quoted in ppm (parts per million: 100 ppm = 0.01% = 8.6 s a day) |
| Consensus | servers agreeing on one sequence of decisions despite failures (Raft, Paxos, Zab) |
| Quorum / majority | more than half the servers: 3 of 5; any two majorities share a server |
| Term (epoch) | a numbered period with at most one leader; every election starts a new term |
| Election timeout | how long a follower waits without hearing from a leader before starting an election |
| Split vote | several candidates split the votes so nobody gets a majority; a new round is needed |
| Pre-vote | asking "would you vote for me?" before starting an election, so a cut-off node can't push the term up |
| Ephemeral node | (ZooKeeper) an entry deleted automatically when its session ends |
| Sequential node | (ZooKeeper) an entry whose name gets a growing number; used for fair queues |
| Watch | a one-time notification when an entry changes |
| Thundering herd | many waiters woken at once, all trying at once, most failing |
| Linearizable | every read sees the latest completed write, as if there were one copy |

## 3. Step 1: requirements
> **In one line:** safety first (never two holders that can both act), then liveness (a lock frees up when its holder dies), then speed.
>
> **Picture:** the talking stick's rules before its colour.

**Functional:**
- `acquire(name, lease)` → granted with a fencing token, or wait / fail; `release(name, token)`; `renew(session)`.
- Waiting: block until free, or "notify me" with fairness (first come, first served).
- Leader election for a service, and "who is the leader now?" for everyone else.
- Small key-value entries with versions and watches (config, membership), as Chubby and ZooKeeper offer.

**Non-functional:**
- **Safety:** at most one valid holder per lock, and the protected resource can tell an old holder from the current one.
- **Liveness:** a crashed holder's lock frees within the lease time (seconds).
- **Availability:** survives 1 of 3 or 2 of 5 servers failing; a minority partition must stop granting locks.
- **Latency:** acquire in a few ms within one zone; tens of ms across regions.
- **Scale:** tens of thousands of sessions, thousands of lock operations a second (coarse-grained locks held for seconds to hours, not one lock per row).

## 4. Step 2: estimates
> **In one line:** keep-alives are the bulk of the traffic; writes are few but each waits for a majority and a disk sync.
>
> **Picture:** a doorman who nods at thousands of regulars (cheap) but writes only the rare new name in the book (slow).

```java
// Back-of-the-envelope numbers for a lock / coordination service (like Chubby, ZooKeeper or etcd). All inputs are stated assumptions.
public class LockEstimates {
    public static void main(String[] a) {
        double clients = 50_000, lease = 10, renewEvery = lease / 3;
        System.out.printf("1) %,.0f client sessions, %.0f s lease, renew every %.1f s -> %,.0f keep-alives/s (in ZooKeeper-like systems these are not disk writes, as I know them)%n", clients, lease, renewEvery, clients / renewEvery);
        double acquires = 2_000, rtt = 0.5, fsync = 2.0;
        System.out.printf("2) %,.0f lock acquires/s, each a replicated write: one round trip to a majority (%.1f ms) + an fsync (%.1f ms) -> about %.1f ms per write in one zone;%n   with a release for each acquire the leader must sustain %,.0f writes/s (batching many writes per fsync is how such systems reach that, as I know them)%n",
            acquires, rtt, fsync, rtt + fsync, acquires * 2);
        double crossRtt = 70;
        System.out.printf("3) the same 5 servers spread over 3 regions: each write waits ~%.0f ms (assumed round trip to the nearest other region) for the majority -> about %.0f ms per acquire%n", crossRtt, crossRtt + fsync);
        double waiters = 1_000;
        System.out.printf("4) %,.0f waiters watching one lock: on each release, 'everyone watches the lock' sends %,.0f notifications and %,.0f retries (a thundering herd);%n   'each waiter watches only the one before it' (a queue of sequential nodes) sends 1 notification%n", waiters, waiters, waiters);
        double nodes5 = 5, nodes3 = 3;
        System.out.printf("5) %.0f servers tolerate %.0f failures (majority %.0f); %.0f servers tolerate %.0f; 4 servers still tolerate only 1, so use an odd number%n", nodes5, (nodes5 - 1) / 2, Math.floor(nodes5 / 2) + 1, nodes3, (nodes3 - 1) / 2);
        double data = 50_000 * 1.0;
        System.out.printf("6) state: %,.0f sessions + locks at ~1 KB each = %.0f MB; it all fits in memory on every server, which is the usual design%n", data, data / 1_000);
    }
}
```

Real output (JDK 21):

```text
1) 50,000 client sessions, 10 s lease, renew every 3.3 s -> 15,000 keep-alives/s (in ZooKeeper-like systems these are not disk writes, as I know them)
2) 2,000 lock acquires/s, each a replicated write: one round trip to a majority (0.5 ms) + an fsync (2.0 ms) -> about 2.5 ms per write in one zone;
   with a release for each acquire the leader must sustain 4,000 writes/s (batching many writes per fsync is how such systems reach that, as I know them)
3) the same 5 servers spread over 3 regions: each write waits ~70 ms (assumed round trip to the nearest other region) for the majority -> about 72 ms per acquire
4) 1,000 waiters watching one lock: on each release, 'everyone watches the lock' sends 1,000 notifications and 1,000 retries (a thundering herd);
   'each waiter watches only the one before it' (a queue of sequential nodes) sends 1 notification
5) 5 servers tolerate 2 failures (majority 3); 3 servers tolerate 1; 4 servers still tolerate only 1, so use an odd number
6) state: 50,000 sessions + locks at ~1 KB each = 50 MB; it all fits in memory on every server, which is the usual design
```

- The whole state is tens of MB, so **every server keeps it in memory**; the disk holds a log and snapshots.
- Throughput is bounded by the **leader's write rate**, so coarse locks (one per job or partition) are fine and one lock per request is not.
- Cross-region placement makes every write cost a cross-region round trip; keep the lock service in one region unless the lock truly must be global.

## 5. Step 3: the API
> **In one line:** sessions, locks with tokens, and watches.
>
> **Picture:** a ticket machine: take a numbered ticket, wait for your number, return the ticket.

```text
openSession(ttl=10s)                           -> sessionId          ; kept alive by keepAlive(sessionId) every ttl/3
acquire(sessionId, "/locks/report-job", wait=30s) -> {granted, fencingToken=4711} | {timeout}
release(sessionId, "/locks/report-job", 4711)  -> ok | not-owner      ; a release with an old token is ignored
get("/locks/report-job")                        -> {holder, token, version}
watch("/locks/report-job/queue/n-0042")        -> event when it is deleted
campaign("/election/billing", myAddress)        -> becomes leader (blocks) ; leader() -> current address + term
```

- **Every grant returns a fencing token** (ZooKeeper's `zxid` or a node version, etcd's revision, as I know them), and every call to the protected resource carries it.
- Release takes the token, so an old holder can't release the new holder's lock (the simulation's "release only my own lease").

## 6. Step 4: the data model
> **In one line:** a small replicated tree of entries, each with an owner session, a version and a growing revision number.
>
> **Picture:** a filing cabinet with numbered folders, kept identical in five offices.

| Entry | Fields |
|---|---|
| session | id, client address, ttl, last keep-alive (on the leader) |
| lock node `/locks/<name>/n-<seq>` | owner session, created revision (the fencing token), ephemeral |
| election node `/election/<svc>/n-<seq>` | candidate address; lowest sequence = leader |
| config entry | key, value, version, modified revision |
| log on disk | every change in order, with term and index; snapshots compact it |

- The **revision** is a single counter for the whole store that grows with every write, so it orders all grants and makes a natural fencing token.
- Waiters form a **queue of sequential nodes**: the lowest number holds the lock; each other waiter watches only the node just before it (no herd).

## 7. Step 5: the high-level design
> **In one line:** five servers run consensus; one is the leader and orders all writes; clients keep sessions; locks are entries that vanish with their session.
>
> **Picture:** five clerks with identical ledgers; one head clerk writes every change and the others copy it; a change counts once three ledgers have it.

```text
 clients (sessions, keep-alives, watches)
        |            \
   [server 1]  [server 2 = LEADER]  [server 3]  [server 4]  [server 5]
        \_________ replicate log entries, commit on 3 of 5 ________/
                              |
   protected resources (DB, storage, queue) check the fencing token on every request
```

1. A client opens a session with any server; writes are forwarded to the leader.
2. `acquire` = create a sequential, ephemeral lock node. The leader appends it to the log, replicates it, and commits it when a majority has it on disk.
3. If the client's node is the lowest, it holds the lock and gets the node's revision as its token. Otherwise it watches the node before it.
4. The client uses the token on every write to the protected resource.
5. Missing keep-alives for the session ttl → the session expires → its ephemeral nodes are deleted → the next waiter is notified.
6. If the leader server dies, the others elect a new one (§10); sessions survive because the session state is replicated (ZooKeeper extends session timeouts across a leader change, as I know it).

## 8. Deep dive: leases alone are not safe, fencing tokens are
> **In one line:** a client that freezes past its lease still believes it holds the lock and writes; only the resource can stop it, by rejecting older tokens.
>
> **Picture:** a hotel key card. When the room is re-let, the door is reprogrammed to accept only the new guest's card number; the old guest's card still looks fine to the old guest, but the door says no.

Three clients share a 10 s lease. Before writing, a client sometimes freezes for 5–30 s (10% of writes; half the freezes come before its own "is my lease still valid?" check, half after).

```java
import java.util.*;

// A lease lock (10 s) shared by 3 clients that each: acquire, work 0.5-3 s, write to storage, release.
// 10% of the time a client freezes for 5-30 s (a GC pause, a VM stall) somewhere before its write: half the time before
// its "is my lease still valid?" check, half the time after it. A write is UNSAFE if another client got the lock after
// this one (the writer no longer owns it). Fixed seeds, 2,000 runs of 10 simulated minutes per mode.
public class Fencing {
    static final long LEASE = 10_000, RUN = 600_000;
    // mode 0: plain lease; 1: client checks its lease right before writing; 2: fencing token checked on write;
    // 3: fencing token, and a new holder registers its token with the storage as soon as it gets the lock
    static long[] sim(int mode, long seed) {
        Random r = new Random(seed); long token = 0, expiry = -1; int holder = -1; long maxSeen = 0; long writes = 0, unsafe = 0, rejected = 0, abandoned = 0;
        PriorityQueue<long[]> q = new PriorityQueue<>(Comparator.<long[]>comparingLong(e -> e[0]).thenComparingLong(e -> e[1]));   // {time, client, kind, myToken}
        for (int c = 0; c < 3; c++) q.add(new long[]{r.nextInt(1_000), c, 0, 0});
        while (!q.isEmpty()) {
            long[] e = q.poll(); long t = e[0]; int c = (int) e[1];
            if (t > RUN) break;
            if (e[2] == 0) {                                                  // try to acquire
                if (holder == -1 || t >= expiry) {
                    holder = c; token++; expiry = t + LEASE; long my = token;
                    if (mode == 3) maxSeen = Math.max(maxSeen, my);           // e.g. the holder's first read carries its token
                    long work = 500 + r.nextInt(2_500), pause = r.nextDouble() < 0.10 ? 5_000 + r.nextInt(25_000) : 0;
                    boolean pauseBeforeCheck = r.nextBoolean();
                    long checkAt = t + work + (pauseBeforeCheck ? pause : 0), writeAt = t + work + pause;
                    if (mode == 1 && checkAt >= t + LEASE) { abandoned++; q.add(new long[]{checkAt + r.nextInt(1_000), c, 0, 0}); continue; }   // own clock says expired: give up
                    q.add(new long[]{writeAt, c, 1, my});
                } else q.add(new long[]{t + 200, c, 0, 0});                    // busy: retry soon
            } else {                                                          // write, then release
                long my = e[3]; writes++;
                boolean stale = token > my;                                   // someone else acquired after me
                if (mode >= 2 && my < maxSeen) rejected++;                    // storage refuses an older token
                else { if (stale) unsafe++; maxSeen = Math.max(maxSeen, my); }
                if (holder == c && token == my) holder = -1;                  // release only my own lease
                q.add(new long[]{t + r.nextInt(1_000), c, 0, 0});
            }
        }
        return new long[]{writes, unsafe, rejected, abandoned};
    }
    public static void main(String[] a) {
        String[] names = {"plain lease, no checks", "client checks its lease before writing", "fencing token checked on write", "fencing token + new holder registers it at once"};
        System.out.printf("%-48s %10s %16s %15s %10s%n", "mode (2,000 runs x 10 min, 3 clients)", "writes", "UNSAFE accepted", "stale rejected", "abandoned");
        for (int m = 0; m < 4; m++) {
            long[] tot = new long[4]; int runsWithUnsafe = 0;
            for (long s = 1; s <= 2_000; s++) { long[] x = sim(m, s); for (int i = 0; i < 4; i++) tot[i] += x[i]; if (x[1] > 0) runsWithUnsafe++; }
            System.out.printf("%-48s %,10d %,16d %,15d %,10d   runs with an unsafe write: %,d of 2,000%n", names[m], tot[0], tot[1], tot[2], tot[3], runsWithUnsafe);
        }
    }
}
```

Real output (JDK 21):

```text
mode (2,000 runs x 10 min, 3 clients)                writes  UNSAFE accepted  stale rejected  abandoned
plain lease, no checks                              454,989           38,303               0          0   runs with an unsafe write: 2,000 of 2,000
client checks its lease before writing              436,031           19,161               0     19,919   runs with an unsafe write: 2,000 of 2,000
fencing token checked on write                      454,989            5,031          33,272          0   runs with an unsafe write: 1,842 of 2,000
fencing token + new holder registers it at once     454,989                0          38,303          0   runs with an unsafe write: 0 of 2,000
```

- **Plain lease: 38,303 unsafe writes**, in every one of the 2,000 runs. Each is a client writing after someone else had taken the lock. With data, that means lost updates or corruption.
- **Checking the lease before writing halves it, but 19,161 remain:** the freeze can happen between the check and the write. Any check made by the client is already old when the write lands.
- **Fencing tokens checked on write: 5,031 still slip through.** The storage only knows the highest token it has *seen*. If the new holder hasn't written yet, the old holder's write is accepted. Then the new holder's write may be based on data it read before that.
- **Fencing with the token registered as soon as the new holder starts (for example, its first read carries the token): 0 unsafe writes.** All 38,303 stale writes were rejected.
- **Lesson:** the safety must be enforced **at the resource**, with a number that the lock service increases on every grant. A resource that can't check tokens (an old API, a file on NFS) can't be protected by a lease lock alone; then use the resource's own conditional writes (compare-and-set on a version) instead.
- This is why "Redis `SET key value NX PX 10000`" is fine for **efficiency** locks (avoid doing the same work twice; rare duplicates are OK) but not for **correctness** locks, unless the resource checks a token. Redlock (several independent Redis nodes) doesn't add fencing tokens either; this is the argument from Martin Kleppmann's 2016 article, as I know it, and Redis's author disputed parts of it.

## 9. Deep dive: clocks, delays and the safety margin
> **In one line:** start your lease clock when you **send** the request, assume your clock may run slow, and stop using the lease a margin before it ends.
>
> **Picture:** a parking ticket bought by post. Count your time from when you posted the letter, not from when the ticket arrived, and leave a few minutes early in case your watch is slow.

The server starts a 10 s lease when the request arrives (request and reply each take 1–200 ms). The client decides when it thinks the lease ends, with its own clock.

```java
import java.util.*;

// When does a client THINK its 10 s lease ends, versus when the server really ends it?
// The server's clock is taken as true. Request and response each take 1-200 ms. The client's clock runs at rate 1+d,
// d uniform in [-rho, +rho] (a slow clock, d<0, makes the client think less time has passed). 100,000 leases per row, fixed seed.
public class ClockDrift {
    public static void main(String[] a) {
        long L = 10_000;
        System.out.printf("%-34s %-12s %-8s %14s %18s%n", "lease clock starts when client...", "drift rho", "margin", "UNSAFE leases", "worst overrun ms");
        Object[][] rows = {{"RECEIVES the reply", 0.0, 0.0}, {"SENDS the request", 0.0, 0.0}, {"SENDS the request", 50e-6, 0.0}, {"SENDS the request", 1e-3, 0.0},
                {"SENDS the request", 0.01, 0.0}, {"SENDS the request", 0.01, 0.02}, {"SENDS the request", 0.10, 0.02}, {"SENDS the request", 0.10, 0.10}};
        for (Object[] row : rows) {
            boolean atSend = ((String) row[0]).startsWith("SENDS"); double rho = (double) row[1], m = (double) row[2];
            Random r = new Random(38); int unsafe = 0; double worst = 0;
            for (int i = 0; i < 100_000; i++) {
                double d1 = 1 + r.nextInt(200), d2 = 1 + r.nextInt(200), rate = 1 + (r.nextDouble() * 2 - 1) * rho;
                double serverEnd = d1 + L;                                   // the server starts the lease when the request arrives
                double start = atSend ? 0 : d1 + d2;
                double clientEnd = start + L * (1 - m) / rate;              // L*(1-m) on the client's clock, in real time
                if (clientEnd > serverEnd) { unsafe++; worst = Math.max(worst, clientEnd - serverEnd); }
            }
            System.out.printf("%-34s %-12s %-8s %,14d %18.1f%n", row[0], rho == 0 ? "0" : String.format("%,.0f ppm", rho * 1e6), String.format("%.0f%%", m * 100), unsafe, worst);
        }
    }
}
```

Real output (JDK 21):

```text
lease clock starts when client...  drift rho    margin    UNSAFE leases   worst overrun ms
RECEIVES the reply                 0            0%              100,000              200.0
SENDS the request                  0            0%                    0                0.0
SENDS the request                  50 ppm       0%                    0                0.0
SENDS the request                  1,000 ppm    0%                1,112                9.0
SENDS the request                  10,000 ppm   0%               12,263               99.6
SENDS the request                  10,000 ppm   2%                    0                0.0
SENDS the request                  100,000 ppm  2%               34,944              884.9
SENDS the request                  100,000 ppm  10%                   0                0.0
```

- **Counting from the reply is always unsafe** (100,000 of 100,000): the client starts late by the reply's travel time, up to 200 ms here.
- **Counting from the send is safe with a good clock.** Server clocks drift by tens of ppm (as I know it), which is 0.5 ms over 10 s and was safe in every case here.
- **A badly behaved clock needs a margin larger than its drift:** with ±1% drift, 12,263 leases overran by up to 99.6 ms; a 2% margin made all of them safe. With ±10% (think a clock that is being slewed or a VM that loses ticks) a 2% margin was not enough, and 10% was.
- Use a **monotonic clock** (`System.nanoTime` in Java) for lease timing. Wall-clock time (`System.currentTimeMillis`) can jump when NTP corrects it.
- None of this helps against a **process pause** (§8): a frozen process doesn't run its clock checks at all. Margins reduce risk; fencing removes it.

## 10. Deep dive: electing the lock service's own leader (Raft-style)
> **In one line:** a follower that hears nothing for a random while asks for votes in a new term; a majority makes it leader; random timeouts keep candidates from colliding.
>
> **Picture:** a class whose teacher left. If everyone stands up to volunteer at the same second, nobody wins; if each waits a random few seconds, usually one stands up first and the others say "fine, you".

```java
import java.util.*;

// Raft-style leader election on 5 simulated nodes (event-driven, fixed seeds). Messages take 5-15 ms.
// Part 1: the leader has crashed; how long until a new one, with fixed vs randomized election timeouts?
// Part 2: a network partition isolates 2 nodes for 5 s while the leader stays in the majority; what happens on heal,
// with and without "pre-vote"? Safety check everywhere: never two leaders in the same term.
// "rounds" = the highest term reached minus 1 = how many elections were started, counting split ones.
public class Election {
    static final int N = 5, MAJ = 3, HB = 50, MIN_TO = 150;
    static final int TIMEOUT = 0, VOTE_REQ = 1, VOTE_RESP = 2, HEARTBEAT = 3, HB_REPLY = 4, PRE_REQ = 5, PRE_RESP = 6, HB_TICK = 7;
    final Random r; final int toLo, toHi; final boolean preVote;
    final long[] term = new long[N], lastLeader = new long[N]; final int[] voted = new int[N], role = new int[N], gen = new int[N];   // role 0 follower, 1 candidate, 2 leader
    final List<Set<Integer>> votes = new ArrayList<>(), pre = new ArrayList<>(); final boolean[] alive = new boolean[N];
    final PriorityQueue<long[]> q = new PriorityQueue<>(Comparator.<long[]>comparingLong(e -> e[0]).thenComparingLong(e -> e[1]));
    long seq, partFrom = -1, partTo = -1, firstLeader = -1, now; final Map<Long, Integer> leaderOf = new HashMap<>(); int twoLeaders = 0;
    Election(long seed, int toLo, int toHi, boolean preVote) {
        r = new Random(seed); this.toLo = toLo; this.toHi = toHi; this.preVote = preVote;
        for (int i = 0; i < N; i++) { votes.add(new HashSet<>()); pre.add(new HashSet<>()); alive[i] = true; voted[i] = -1; term[i] = 1; }
    }
    boolean link(int a, int b) { return !(now >= partFrom && now < partTo) || (a <= 2) == (b <= 2); }   // partition: {0,1,2} | {3,4}
    void push(long t, int type, int to, int from, long tm, long flag) { q.add(new long[]{t, seq++, type, to, from, tm, flag}); }
    void send(int from, int to, int type, long tm, long flag) { if (alive[to] && link(from, to)) push(now + 5 + r.nextInt(11), type, to, from, tm, flag); }
    void reset(int i) { gen[i]++; push(now + toLo + (toHi > toLo ? r.nextInt(toHi - toLo + 1) : 0), TIMEOUT, i, i, 0, gen[i]); }
    void stepDown(int i, long tm) { if (tm > term[i]) { term[i] = tm; voted[i] = -1; } role[i] = 0; }
    void becomeLeader(int i) {
        role[i] = 2; Integer old = leaderOf.putIfAbsent(term[i], i); if (old != null && old != i) twoLeaders++;
        if (firstLeader < 0) firstLeader = now; lastLeader[i] = now; push(now, HB_TICK, i, i, term[i], 0);
    }
    void startElection(int i) {
        term[i]++; role[i] = 1; voted[i] = i; votes.get(i).clear(); votes.get(i).add(i);
        for (int j = 0; j < N; j++) if (j != i) send(i, j, VOTE_REQ, term[i], 0);
        reset(i);
    }
    void step(long[] e) {
        now = e[0]; int type = (int) e[2], me = (int) e[3], from = (int) e[4]; long tm = e[5], flag = e[6];
        if (!alive[me]) return;
        switch (type) {
            case TIMEOUT -> {
                if (flag != gen[me] || role[me] == 2) return;
                if (preVote) { pre.get(me).clear(); pre.get(me).add(me); for (int j = 0; j < N; j++) if (j != me) send(me, j, PRE_REQ, term[me] + 1, 0); reset(me); }
                else startElection(me);
            }
            case PRE_REQ -> send(me, from, PRE_RESP, tm, (tm > term[me] && role[me] != 2 && now - lastLeader[me] >= MIN_TO) ? 1 : 0);   // "would you vote?" changes nothing
            case PRE_RESP -> {
                if (flag == 1 && role[me] != 2 && tm == term[me] + 1) { pre.get(me).add(from); if (pre.get(me).size() == MAJ) startElection(me); }
            }
            case VOTE_REQ -> {
                if (tm > term[me]) stepDown(me, tm);
                boolean grant = tm == term[me] && (voted[me] == -1 || voted[me] == from);
                if (grant) { voted[me] = from; reset(me); }
                send(me, from, VOTE_RESP, term[me], grant ? 1 : 0);
            }
            case VOTE_RESP -> {
                if (tm > term[me]) { stepDown(me, tm); return; }
                if (role[me] == 1 && tm == term[me] && flag == 1) { votes.get(me).add(from); if (votes.get(me).size() == MAJ) becomeLeader(me); }
            }
            case HEARTBEAT -> {
                if (tm < term[me]) { send(me, from, HB_REPLY, term[me], 0); return; }   // tell an old leader about the newer term
                stepDown(me, tm); lastLeader[me] = now; reset(me);
            }
            case HB_REPLY -> { if (tm > term[me]) stepDown(me, tm); }
            case HB_TICK -> {
                if (role[me] != 2 || tm != term[me]) return;
                lastLeader[me] = now; for (int j = 0; j < N; j++) if (j != me) send(me, j, HEARTBEAT, term[me], 0);
                push(now + HB, HB_TICK, me, me, term[me], 0);
            }
        }
    }
    int leaders() { int c = 0; for (int i = 0; i < N; i++) if (alive[i] && role[i] == 2) c++; return c; }

    public static void main(String[] a) {
        System.out.println("Part 1: the leader (node 0) crashed; the 4 others last heard from it 0-10 ms apart. 1,000 runs each, 10 s limit.");
        System.out.printf("%-30s %10s %10s %10s %10s %14s %12s%n", "election timeout", "elected", "median ms", "p99 ms", "max ms", "avg rounds", "two leaders");
        int[][] cfg = {{150, 150}, {150, 155}, {150, 300}, {150, 450}};
        for (int[] c : cfg) {
            List<Long> times = new ArrayList<>(); long elections = 0; int bad = 0;
            for (long s = 1; s <= 1_000; s++) {
                Election x = new Election(s, c[0], c[1], false); x.alive[0] = false;
                for (int i = 1; i < N; i++) { x.now = x.r.nextInt(11); x.reset(i); }
                while (!x.q.isEmpty() && x.firstLeader < 0) { long[] e = x.q.poll(); if (e[0] > 10_000) break; x.step(e); }
                if (x.firstLeader >= 0) times.add(x.firstLeader);
                long mx = 0; for (long t : x.term) mx = Math.max(mx, t); elections += mx - 1; bad += x.twoLeaders;
            }
            Collections.sort(times); String name = c[0] == c[1] ? "fixed " + c[0] + " ms" : "random " + c[0] + "-" + c[1] + " ms";
            System.out.printf("%-30s %,10d %10s %10s %10s %14.2f %12d%n", name, times.size(), times.isEmpty() ? "-" : times.get(times.size() / 2) + "", times.isEmpty() ? "-" : times.get((int) (times.size() * 0.99)) + "",
                times.isEmpty() ? "-" : times.get(times.size() - 1) + "", elections / 1000.0, bad);
        }
        System.out.println();
        System.out.println("Part 2: leader 0 is healthy; nodes 3 and 4 are cut off from t=1,000 to t=6,000 ms. Timeouts random 150-300 ms. 200 runs each, to t=10,000 ms.");
        System.out.printf("%-12s %22s %26s %24s %26s %12s%n", "pre-vote", "max term on {3,4}", "majority leaderless ms", "leader 0 deposed", "leaderless ms after heal", "two leaders");
        for (boolean pv : new boolean[]{false, true}) {
            long maxTerm = 0, majGap = 0, afterGap = 0; int deposed = 0, bad = 0;
            for (long s = 1; s <= 200; s++) {
                Election x = new Election(1_000 + s, 150, 300, pv); x.partFrom = 1_000; x.partTo = 6_000;
                x.role[0] = 2; x.leaderOf.put(1L, 0); x.firstLeader = 0; x.push(0, HB_TICK, 0, 0, 1, 0);
                for (int i = 1; i < N; i++) { x.now = 0; x.reset(i); }
                long last = 0; boolean wasDeposed = false; long tMax = 0;
                while (!x.q.isEmpty()) {
                    long[] e = x.q.poll(); if (e[0] > 10_000) break;
                    long dt = e[0] - last;
                    boolean majHasLeader = false; for (int i = 0; i <= 2; i++) if (x.role[i] == 2) majHasLeader = true;
                    if (last >= 1_000 && last < 6_000 && !majHasLeader) majGap += dt;
                    if (last >= 6_000 && x.leaders() == 0) afterGap += dt;
                    last = e[0]; x.step(e);
                    if (x.now < 6_000) tMax = Math.max(tMax, Math.max(x.term[3], x.term[4]));
                    if (x.role[0] != 2 && !wasDeposed) wasDeposed = true;
                }
                maxTerm = Math.max(maxTerm, tMax); if (wasDeposed) deposed++; bad += x.twoLeaders;
            }
            System.out.printf("%-12s %22d %26d %24s %26s %12d%n", pv ? "ON" : "off", maxTerm, majGap, deposed + " of 200 runs", String.format("%.1f avg", afterGap / 200.0), bad);
        }
    }
}
```

Real output (JDK 21):

```text
Part 1: the leader (node 0) crashed; the 4 others last heard from it 0-10 ms apart. 1,000 runs each, 10 s limit.
election timeout                  elected  median ms     p99 ms     max ms     avg rounds  two leaders
fixed 150 ms                           65        466       3170       3170          61.97            0
random 150-155 ms                     974       1698       9303       9923          16.62            0
random 150-300 ms                   1,000        201        441        631           1.07            0
random 150-450 ms                   1,000        224        472        628           1.03            0

Part 2: leader 0 is healthy; nodes 3 and 4 are cut off from t=1,000 to t=6,000 ms. Timeouts random 150-300 ms. 200 runs each, to t=10,000 ms.
pre-vote          max term on {3,4}     majority leaderless ms         leader 0 deposed   leaderless ms after heal  two leaders
off                              27                          0          200 of 200 runs                  100.7 avg            0
ON                                1                          0            0 of 200 runs                    0.0 avg            0
```

**Part 1, leader crashed:**
- **Fixed 150 ms timeouts elected a leader in only 65 of 1,000 runs** within 10 s. All four followers time out at nearly the same moment, each votes for itself, and the votes split. Every run repeats the same collision, because they all reset their timers together. On average 62 rounds were started.
- **A tiny random range (150–155 ms) helped a lot but was slow** (median 1.7 s, 26 runs still without a leader): the gap between candidates rarely beat the 5–15 ms message delay.
- **150–300 ms elected a leader in every run, median 201 ms, p99 441 ms, about 1.07 rounds.** The random spread is much larger than the message delay, so one candidate usually asks first and wins. Widening to 450 ms didn't speed it up; it only adds waiting.
- **Rule of thumb (as Raft's paper puts it, as I know it):** message time ≪ election timeout ≪ time between failures, and the random range should be several times the message delay.
- **0 terms with two leaders in all runs:** each node votes at most once per term and a leader needs a majority, and any two majorities share a node.

**Part 2, a partition:**
- **Without pre-vote**, the two cut-off nodes kept timing out and starting elections they could never win, pushing their term to 27. When the network healed, their higher term made the healthy leader step down in all 200 runs, and the cluster had no leader for about 100 ms on average. Nothing was gained.
- **With pre-vote**, a node first asks "would you vote for me in the next term?" without changing anything. Nodes that heard from a leader recently say no, so the cut-off nodes never raised their term (it stayed 1) and the leader was never deposed.
- **The majority side was never leaderless** in either mode: the leader kept its 3 of 5.

## 11. Deep dive: waiting, fairness and the herd
> **In one line:** let each waiter watch only the waiter before it, so a release wakes exactly one client.
>
> **Picture:** a deli queue with numbered tickets: when 41 is served, only 42 looks up.

- **Naive:** everyone watches `/locks/x`; on release, all 1,000 wake up and race to create it; 999 fail and watch again. That is 1,000 notifications and 1,000 writes per release (estimate 4).
- **Queue recipe (ZooKeeper's, as I know it):** each waiter creates `/locks/x/n-<seq>` (ephemeral and sequential). The lowest number holds the lock. Each other waiter watches only the next lower node. A release (or a crash, through the ephemeral node) wakes one waiter, which checks that it is now the lowest.
- The same recipe gives **leader election with succession**: the lowest node is the leader; the next one takes over when it vanishes.
- **etcd** offers similar lock and election APIs built on leases and revisions (as I know it).

## 12. Deep dive: do you need a distributed lock at all?
> **In one line:** often a conditional write, a unique key or a single partition owner does the job with less risk.
>
> **Picture:** instead of guarding the cookie jar, give each child their own labelled bag.

- **Compare-and-set** on a version column (`UPDATE ... WHERE version = 7`) protects one row without any lock service.
- **A unique constraint** or an idempotency key prevents duplicate jobs or payments (backend Day 41).
- **Partition ownership** from Kafka consumer groups or a shard map gives one writer per partition; the broker fences old consumers with generation numbers (as I know it).
- **A database advisory lock** (Postgres `pg_advisory_lock`) is enough when everything already uses one database; it is tied to the database connection.
- Use a lock service when many services must agree on a leader or own a resource that can **check a token**, and when the lock lasts seconds or more.

## 13. Caching
> **In one line:** clients may cache reads, but only with watches that invalidate them; lock state itself is never answered from a stale cache.
>
> **Picture:** a notice board copy that's torn down the moment the original changes.

- Chubby clients cache file contents and the server invalidates the caches before a change completes (as I know it), so cached reads stay consistent.
- ZooKeeper reads served by a follower may be slightly behind; call `sync` before a read that must be current (as I know it). etcd's default reads are linearizable and go through the leader's confirmation (as I know it).
- "Who is the leader?" can be cached by clients **if** the leader's actions carry its term or token, so a stale cache only causes a rejected request, not a wrong action.

## 14. Failures
> **In one line:** for each failure, ask what happens to holders, waiters and the leader.
>
> **Picture:** a fire drill for every room.

| Failure | What happens | Mitigation |
|---|---|---|
| Lock holder crashes | session expires after its ttl, lock freed, next waiter notified | short ttl (seconds); work must be resumable |
| Lock holder freezes (GC, VM) | lease expires, another client takes the lock, the frozen one wakes and writes | **fencing tokens** at the resource (§8) |
| Holder cut off from the lock service but not from the resource | same as a freeze from the service's view | fencing; the client stops when it can't renew for a margin before ttl |
| One lock server dies | 4 of 5 continue, no data lost | 5 servers, spread over 3 zones |
| Lock-service leader dies | election in ~150–450 ms (§10), writes paused meanwhile | random timeouts; clients retry |
| Partition: 2 servers cut off | the minority can't commit or grant; the majority continues | majority quorum; pre-vote (§10) |
| Clock jumps on a client | lease misjudged | monotonic clock, margin, start at send (§9) |
| A thousand waiters | a herd on each release | sequential-node queue (§11) |
| The lock service is down for everyone | no new locks; existing holders can't renew | holders stop at lease end; design jobs to pause safely; alert |

## 15. Java built-ins used today, explained
> **In one line:** the few JDK classes the simulations use.
>
> **Picture:** the clerk's stationery.

| Built-in | What it does here |
|---|---|
| `PriorityQueue<long[]>` with `Comparator.comparingLong(...).thenComparingLong(...)` | the event queue: next event by time, ties by insertion order, so runs are repeatable |
| `new Random(seed)` | fixed seeds make every simulated run repeatable |
| `Random.nextInt(n)`, `nextDouble()`, `nextBoolean()` | message delays, pauses, timeouts, clock rates |
| `HashMap.putIfAbsent(term, node)` | records the first leader of each term; a different second one would count as a safety violation |
| `Collections.sort` + index | median and p99 of election times |
| `System.out.printf("%,d")` | thousands separators in tables |
| `System.nanoTime()` (mentioned, not needed here) | the monotonic clock to use for real lease timing |

## 16. Common mistakes
> **In one line:** the ways a lock service design fails the interview.
>
> **Picture:** the classic ways the talking stick gets misused.

1. **Locks without expiry:** a crashed holder blocks everyone forever.
2. **Trusting the lease alone for correctness:** freezes make two writers (§8).
3. **"I check the lease right before writing":** still unsafe, the check is old by the time the write lands.
4. **Fencing only on write when the new holder reads first:** stale writes slip in between (5,031 in §8).
5. **Starting the lease clock on reply, or using wall-clock time.**
6. **Fixed election timeouts:** split votes for ever (65 of 1,000 elected).
7. **An even number of servers:** 4 tolerate no more failures than 3.
8. **No pre-vote:** a flapping node deposes good leaders.
9. **Everyone watches one lock:** a thundering herd.
10. **Fine-grained locks (one per request) on a consensus service:** the leader's write rate is the limit.
11. **A single Redis instance as the lock for money movement.**
12. **Using a lock where a compare-and-set or unique key would do.**

## 17. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the pre-flight list.

- [ ] Safety stated: at most one holder that the resource accepts.
- [ ] Leases with ttl; sessions with keep-alives at ttl/3.
- [ ] Fencing token on every grant; every resource checks it; new holders register it early.
- [ ] Client timing: monotonic clock, starts at send, margin, stops renewing work before ttl.
- [ ] 3 or 5 servers over 3 zones; majority writes; linearizable reads where needed.
- [ ] Election: randomized timeouts several times the message delay; pre-vote; terms.
- [ ] Waiters queue with sequential nodes; no herd.
- [ ] Release requires the token; old holders can't release new locks.
- [ ] Behaviour when the lock service is down is defined.
- [ ] Coarse locks only; write rate estimated.
- [ ] Alternatives considered: CAS, unique keys, partition ownership.

## 18. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **Why must locks expire?** A crashed holder would block everyone forever; a lease frees the lock after its ttl.
2. **Why is a lease not enough?** A frozen client wakes up believing it still holds the lock; in the simulation 38,303 writes came from clients that had lost it.
3. **What is a fencing token?** A number that grows with each grant; the resource rejects requests with a number lower than the highest it has seen.
4. **Is Redis `SET NX PX` a safe lock?** For avoiding duplicate work, yes; for correctness, only if the resource checks a token, which Redis doesn't provide by itself.
5. **When should a client start its lease timer?** When it sends the request, on a monotonic clock, minus a margin for drift.
6. **Why random election timeouts?** So one follower usually times out first and wins before others start; fixed timeouts split votes repeatedly.
7. **Why can't there be two leaders in one term?** Each node votes once per term, a leader needs a majority, and two majorities always share a node.
8. **What does pre-vote fix?** A cut-off node raising its term and deposing a healthy leader when it reconnects.
9. **Why 5 servers?** A majority of 3 tolerates 2 failures; 4 servers need 3 and still tolerate only 1.
10. **How do you avoid a thundering herd of waiters?** Sequential nodes; each waiter watches only its predecessor.
11. **What happens when the lock service leader dies?** Writes pause for an election (hundreds of ms); sessions survive; clients retry.
12. **When would you not use a lock service?** When a conditional write, a unique key or partition ownership solves it.

## 19. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** a fire drill.

1. **Two instances of a nightly billing job ran at once after a long GC pause.** The job held a Redis lease lock. Add a fencing token (the lock service's revision) and make the billing table reject older tokens; make the job idempotent per invoice.
2. **After a network blip, the coordination cluster loses its leader every few minutes.** One flapping node starts elections with ever-higher terms. Enable pre-vote (etcd and others support it, as I know it) and fix the node's network.
3. **Leader election takes 10+ seconds after a crash.** Election timeouts are fixed or too close together. Randomize over a range several times the message delay.
4. **Lock acquire latency jumped from 3 ms to 80 ms.** Someone added a server in another region to the voting set. Keep voters in one region (with zones), add read-only observers elsewhere.
5. **Every release causes a CPU spike on the lock servers.** A thousand clients watch the same lock node. Switch to the sequential-node queue.
6. **Locks are lost when the client's clock is adjusted by NTP.** It used wall-clock time; switch to a monotonic clock and start at send.
7. **The team wants a lock per user request to prevent double submits.** Too many writes for a consensus service; use an idempotency key with a unique constraint.

## 20. Practice tasks
> **In one line:** the practice set has 3 estimates, 3 designs and 6 Java problems.
>
> **Picture:** the drills after the lecture.

[Day 38 practice problems](day-38-practice-problems.md): estimates for keep-alives, write rate and quorum sizes; designs for a cron scheduler with exactly one runner, a primary database failover, and a lock across regions; Java problems for a fencing-token resource, a lease client's safe deadline, Raft vote handling, a majority commit index, a sequential-node lock queue and a session-expiry sweep, each checked against an independent Python version.

## 21. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the talking stick with its rules written on it.

- Lease = a lock that expires; sessions renew at ttl/3.
- Lease alone is unsafe with pauses; **fencing token checked by the resource**, registered early.
- Client timing: start at send, monotonic clock, margin > drift.
- 3 or 5 servers, majority writes; any two majorities overlap.
- Elections: terms, one vote per term, random timeouts ≫ message delay; pre-vote stops term inflation.
- Waiter queue: sequential nodes, watch the predecessor.
- Coarse locks only; prefer CAS, unique keys or partition ownership when they suffice.
