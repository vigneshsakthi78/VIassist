# System Design Day 5: CAP, PACELC and consistency models (what CAP really says, PACELC's latency trade-off, the consistency ladder from linearizable to eventual, a linearizability checker in Java, quorums R + W > N, last-write-wins and clock skew, version vectors, CRDTs, majorities and consensus, choosing per feature)

**Goal:**
- State CAP correctly (it's about what happens **during a network partition**), and use PACELC for the trade-off you face every day: latency vs consistency.
- Name the consistency models from strongest to weakest and say what each one lets a user see.
- Decide when two replicas disagree: last-write-wins, version vectors or CRDTs.
- Use quorums (R + W > N) and majorities, and know what they do and don't guarantee.
- Choose a consistency level per feature in a design, and say why out loud.

**How this was verified, honestly:**
- No distributed database is installed here and nothing was downloaded. Partitions, quorums, conflict resolution and consensus maths are **simulated in plain Java**, run with JDK 21, with real outputs pasted under each program; simulations use fixed seeds, and the key numbers were recomputed in Python.
- Product facts were read from public documentation on 4 Dec 2026: the **DynamoDB Developer Guide** ("Read consistency": eventually consistent reads are the default; `ConsistentRead=true` gives strongly consistent reads on tables and local secondary indexes; reads from global secondary indexes and streams are always eventually consistent; global tables default to multi-Region eventual consistency, with an optional multi-Region strong consistency mode); the **Apache Cassandra documentation** ("Dynamo" architecture page: consistency levels such as `ONE`, `QUORUM`, `LOCAL_QUORUM`, `ALL`; `W + R > RF` makes reads see acknowledged writes; writes always go to all replicas and the level only sets how many acknowledgements to wait for; conflicts resolved by last-write-wins timestamps; hinted handoff and read repair); and the PACELC article (Abadi, 2010 blog and 2012 paper) with its ratings: Dynamo, Cassandra and Riak default to PA/EL; Bigtable/HBase, VoltDB and Megastore are PC/EC; MongoDB is described as PA/EC; PNUTS as PC/EL.

---

## 1. Simple explanation
> **In one line:** when data lives on several machines, they can't always agree instantly; CAP says that while the network is broken you must choose between refusing requests and answering with possibly old data, and PACELC adds that even when the network is fine you choose between speed and freshness.
>
> **Picture:** two shop branches sharing one stock ledger by phone. If the phone line is cut, each branch either stops selling (consistent) or keeps selling and risks selling the same last item twice (available). Even with the phone working, checking with the other branch before every sale makes each sale slower.

On Day 4 you copied data to several machines. Today is about the question that copying creates: **if I read from any copy, what am I guaranteed to see?** The answers range from "exactly what a single machine would show" (strong) to "something that will eventually be right" (eventual). Stronger guarantees cost latency and, during network failures, availability.

## 2. Key definitions
> **In one line:** the words interviewers expect you to use precisely.
>
> **Picture:** the legend on a map, read before you follow the roads.

| Term | Meaning in plain words |
|---|---|
| Partition (network) | Some machines can't talk to others, though each is still running. |
| Consistency (in CAP) | **Linearizability**: every read sees the latest completed write, as if there were one copy. |
| Availability (in CAP) | Every request to a non-failed node gets a (non-error) response. |
| Partition tolerance | The system keeps working despite lost messages; in practice, not optional. |
| PACELC | If **P**artition: **A** or **C**; **E**lse: **L**atency or **C**onsistency. |
| Linearizable | Operations appear to happen instantly, at some moment between their start and end, in one order that respects real time. |
| Sequential consistency | One order that all agree on and that keeps each client's own order, but not necessarily real time. |
| Causal consistency | If B depends on A (a reply to a comment), everyone sees A before B; unrelated writes may appear in different orders. |
| Eventual consistency | If writes stop, all replicas end up the same; until then, reads can be stale or out of order. |
| Quorum | The number of replicas that must respond: W for writes, R for reads, out of N copies. |
| Last-write-wins (LWW) | Keep the write with the highest timestamp; silently drop the others. |
| Version vector | One counter per replica, attached to a value, that tells whether two versions are ordered or concurrent. |
| CRDT | A data type whose replicas can be updated independently and always merge to the same result. |
| Consensus | Several machines agreeing on one value or order (Raft, Paxos), needing a majority. |

## 3. CAP, stated properly
> **In one line:** a network partition will happen; while it lasts, a replica that can't reach the others must either refuse (staying consistent) or answer from what it has (staying available); outside partitions CAP says nothing.
>
> **Picture:** the phone line between branches is cut: branch C either puts up a "back soon" sign, or keeps selling from its own copy of the ledger.

What CAP does and doesn't say:
- **It's not "pick 2 of 3".** Partitions aren't optional in a real network (cables, switches, GC pauses, and misconfigured firewalls all cut machines off), so the real choice is **C or A during a partition**. A single-machine database is "CA" only because it has nothing to partition from.
- **C in CAP means linearizability**, a very specific, strong guarantee. It is not the C in ACID (which means "the database's rules hold").
- **A in CAP means every live node answers**, which is stricter than "99.99% uptime". A CP system can still be highly available in practice: only the minority side of a partition refuses.
- **It's per operation, not per product.** Many databases let you choose per request (Cassandra's consistency levels, DynamoDB's `ConsistentRead`).

The program runs three replicas A, B and C. A partition cuts C off from A and B. A client on each side tries to write `x`. In **CP** mode a write needs a majority (2 of 3) to succeed; in **AP** mode any replica accepts. Then the partition heals.

```java
import java.util.*;                                                             // maps and lists

public class PartitionSim {                                                     // what CP and AP do during a partition
    static Map<String, String> value = new TreeMap<>();                         // replica -> its value of x
    static Map<String, Long> stamp = new TreeMap<>();                           // replica -> timestamp of that value
    static List<String> sideA = List.of("A", "B"), sideC = List.of("C");       // the partition: {A, B} | {C} (lists keep a fixed order)

    static String write(String mode, String at, String v, long ts) {            // a client writes at one replica
        List<String> reach = sideA.contains(at) ? sideA : sideC;                // replicas this one can reach
        if (mode.equals("CP") && reach.size() < 2) return "write " + v + " at " + at + ": REFUSED (no majority)"; // CP needs 2 of 3
        for (String r : reach) { value.put(r, v); stamp.put(r, ts); }           // apply on every reachable replica
        return "write " + v + " at " + at + ": ok on " + reach;                 // accepted
    }                                                                           // end write

    static String read(String mode, String at) {                                // a client reads at one replica
        List<String> reach = sideA.contains(at) ? sideA : sideC;                // reachable replicas
        if (mode.equals("CP") && reach.size() < 2) return "read at " + at + ": REFUSED (no majority)"; // can't prove it's latest
        return "read at " + at + ": " + value.get(at);                          // answer from local data
    }                                                                           // end read

    static void run(String mode) {                                              // one scenario
        for (String r : List.of("A", "B", "C")) { value.put(r, "v0"); stamp.put(r, 0L); } // all agree before the partition
        System.out.println(mode + ":");                                         // header
        System.out.println("  " + write(mode, "A", "v1", 10));                  // a client on the majority side
        System.out.println("  " + write(mode, "C", "v2", 20));                  // a client on the minority side
        System.out.println("  " + read(mode, "A") + "; " + read(mode, "C"));    // reads on both sides
        if (mode.equals("CP")) { System.out.println("  healed: C copies the majority's " + value.get("A") + "; no acknowledged write is lost"); return; } // C only missed updates
        String win = stamp.get("A") >= stamp.get("C") ? value.get("A") : value.get("C"); // AP: heal with last-write-wins
        String loser = win.equals(value.get("A")) ? value.get("C") : value.get("A"); // the other side's write
        System.out.println("  healed: sides disagree; LWW keeps " + win + " and silently drops " + loser + ", which had been acknowledged"); // outcome
    }                                                                           // end run

    public static void main(String[] args) {                                    // both modes
        run("CP");                                                              // consistent: minority refuses
        run("AP");                                                              // available: both sides accept
    }                                                                           // end main
}                                                                               // end class
```

```text
CP:
  write v1 at A: ok on [A, B]
  write v2 at C: REFUSED (no majority)
  read at A: v1; read at C: REFUSED (no majority)
  healed: C copies the majority's v1; no acknowledged write is lost
AP:
  write v1 at A: ok on [A, B]
  write v2 at C: ok on [C]
  read at A: v1; read at C: v2
  healed: sides disagree; LWW keeps v2 and silently drops v1, which had been acknowledged
```

- **CP:** the majority side keeps working; the minority side (C) refuses reads and writes until it can reach a majority. No one ever sees a wrong value, but C's clients get errors. When the partition heals, C just copies the updates it missed.
- **AP:** everyone gets an answer, but the two sides now disagree (A says v1, C says v2). When the partition heals, the system must reconcile. Last-write-wins keeps v2 and **silently discards v1**, a write that was acknowledged. Better reconciliation (version vectors, CRDTs) comes later today.

## 4. PACELC: the trade-off you pay every day
> **In one line:** partitions are rare, but on every normal request a replicated system chooses between answering fast from one nearby copy (low latency) and waiting to coordinate with other copies (consistency).
>
> **Picture:** the branches' phone line works fine, but calling the other branch before every sale still adds a minute per customer.

Daniel Abadi's PACELC (2010 blog, 2012 paper): **if Partition, choose A or C; Else, choose L or C.** The "else" half matters more in practice, because it's paid on every request.

| Class | During a partition | Normal operation | Examples (default settings, from the PACELC ratings) |
|---|---|---|---|
| PA/EL | Stay available | Answer fast from any copy | Dynamo, Cassandra, Riak (tunable) |
| PC/EC | Refuse rather than be wrong | Pay latency to stay consistent | Bigtable/HBase, VoltDB, Megastore, single-leader SQL databases |
| PA/EC | Stay available | Consistent when healthy | MongoDB (as classified there), in-memory data grids |
| PC/EL | Refuse during partitions | Fast, weaker reads otherwise | PNUTS |

The program shows the latency side. Three replicas in three regions; a client in region 1 writes. Assumed round-trip times from region 1: 0 ms to itself, 70 ms to region 2, 140 ms to region 3 (round numbers in the style of the latency table from Day 1). It compares waiting for 1, a majority (2) and all 3 acknowledgements.

```java
import java.util.*;                                                             // Arrays

public class PacelcLatency {                                                    // write latency vs how many replicas must confirm
    public static void main(String[] args) {                                    // three regions
        int[] rttMs = {0, 70, 140};                                             // round trip from the writer to each replica (assumed)
        int local = 2;                                                          // time to write locally (ms)
        int[] sorted = rttMs.clone(); Arrays.sort(sorted);                      // fastest first
        String[] names = {"1 (local only, EL)", "2 (majority, EC)", "3 (all)"}; // the choices
        for (int w = 1; w <= 3; w++)                                            // wait for w acknowledgements
            System.out.printf("wait for %-18s: %3d ms per write; survives losing %d region(s) without losing the write%n", names[w - 1], local + sorted[w - 1], w - 1); // the k-th fastest decides
    }                                                                           // end main
}                                                                               // end class
```

```text
wait for 1 (local only, EL):   2 ms per write; survives losing 0 region(s) without losing the write
wait for 2 (majority, EC)  :  72 ms per write; survives losing 1 region(s) without losing the write
wait for 3 (all)           : 142 ms per write; survives losing 2 region(s) without losing the write
```

The write waits for the **w-th fastest** replica. Local-only is 2 ms but a region failure can lose the write; a majority costs one cross-region round trip (72 ms) and survives one region's loss; all three costs the slowest round trip and stalls if any region is down. That is PACELC's "else" choice, made on every write. Systems like Spanner pay the majority round trip (and add a short commit wait for clock uncertainty) to stay consistent everywhere; Cassandra at `LOCAL_ONE` or `LOCAL_QUORUM` stays inside one region and replicates to others in the background.

## 5. The consistency ladder
> **In one line:** from strongest to weakest: linearizable, sequential, causal, the session guarantees (read-your-writes, monotonic reads), eventual; each step down is cheaper and faster but lets users see stranger things.
>
> **Picture:** a ladder from "one copy, perfectly up to date" at the top to "all copies will agree, someday" at the bottom.

| Model | Guarantee in plain words | What a user may still see | Cost / typical use |
|---|---|---|---|
| **Linearizable** (strong) | Behaves like one copy; once a write finishes, every later read sees it | Nothing odd | A coordination round trip; leader reads, consensus. Locks, unique usernames, balances |
| **Sequential** | Everyone sees the same order, which keeps each client's own order, but it may lag real time | Slightly old data, but the same for everyone | Rare as a product promise |
| **Causal** | Cause before effect for everyone (a question before its answer); unrelated writes can appear in any order | Two unrelated posts in different orders on two screens | No global coordination; comments, chat |
| **Read-your-writes, monotonic reads** (session) | You see your own writes; your view never goes back in time | Other people's changes late | Sticky sessions, leader reads after writes (Day 4) |
| **Eventual** | If writes stop, copies converge | Stale reads, reads going back in time, out-of-order | Cheapest; counters, likes, view counts, DNS |

Interview tip: don't just say "eventual consistency". Say **how stale** (bounded? seconds?) and **which session guarantees** you add, because those are what users notice.

## 6. Linearizability, by example
> **In one line:** a history of reads and writes is linearizable if you can put every operation at one instant inside its own start-to-end interval so that every read returns the latest write before it.
>
> **Picture:** each operation is a bar on a timeline; you must stick one pin in each bar so that, reading the pins left to right, every read sees the last write's value.

The program checks small histories by brute force: it tries every order of the operations, keeps only orders that respect real time (if A finished before B started, A must come first), and checks that each read returns the latest written value (initially 0).

```java
import java.util.*;                                                             // lists

public class Linearizable {                                                     // brute-force check of a register history
    record Op(String who, char kind, int val, int start, int end) {}            // W or R, the value written or read, the time interval

    static List<Op> found;                                                      // a valid order, if any

    static boolean search(List<Op> ops, List<Op> order, boolean[] used) {       // try every order
        if (order.size() == ops.size()) { found = new ArrayList<>(order); return true; } // all placed: valid
        for (int i = 0; i < ops.size(); i++) {                                  // pick the next operation
            if (used[i]) continue;                                              // already placed
            Op o = ops.get(i); boolean ok = true;                               // candidate
            for (int j = 0; j < ops.size(); j++)                                // real-time rule
                if (!used[j] && j != i && ops.get(j).end() < o.start()) ok = false; // an unplaced op finished before o started: it must go first
            int current = 0;                                                    // the register's value so far
            for (Op p : order) if (p.kind() == 'W') current = p.val();          // replay writes in the order
            if (o.kind() == 'R' && o.val() != current) ok = false;              // a read must return the latest write
            if (!ok) continue;                                                  // this choice fails
            used[i] = true; order.add(o);                                       // place it
            if (search(ops, order, used)) return true;                          // go deeper
            used[i] = false; order.remove(order.size() - 1);                    // undo
        }                                                                       // end choices
        return false;                                                           // no order works
    }                                                                           // end search

    static void check(String name, Op... ops) {                                 // print the verdict
        found = null;                                                           // reset
        boolean yes = search(List.of(ops), new ArrayList<>(), new boolean[ops.length]); // search
        StringBuilder sb = new StringBuilder();                                 // the witness order
        if (yes) for (Op o : found) sb.append(o.who()).append(':').append(o.kind()).append(o.val()).append(' '); // e.g. A:W1
        System.out.println(name + ": " + (yes ? "linearizable, order " + sb.toString().trim() : "NOT linearizable")); // verdict
    }                                                                           // end check

    public static void main(String[] args) {                                    // four histories
        check("H1 read after the write finished, sees 1", new Op("A", 'W', 1, 0, 10), new Op("B", 'R', 1, 12, 15)); // fine
        check("H2 read after the write finished, sees 0", new Op("A", 'W', 1, 0, 10), new Op("B", 'R', 0, 12, 15)); // stale
        check("H3 two reads overlap the write, see 0 then 1", new Op("A", 'W', 1, 0, 10), new Op("B", 'R', 0, 5, 8), new Op("C", 'R', 1, 6, 9)); // either is allowed
        check("H4 B sees 1, then later C sees 0", new Op("A", 'W', 1, 0, 10), new Op("B", 'R', 1, 2, 4), new Op("C", 'R', 0, 5, 7)); // flip-flop
    }                                                                           // end main
}                                                                               // end class
```

```text
H1 read after the write finished, sees 1: linearizable, order A:W1 B:R1
H2 read after the write finished, sees 0: NOT linearizable
H3 two reads overlap the write, see 0 then 1: linearizable, order B:R0 A:W1 C:R1
H4 B sees 1, then later C sees 0: NOT linearizable
```

- **H2** is the classic stale read from a lagging replica: the write had finished, yet a later read saw the old value.
- **H3** is fine: while a write is in progress, a read may return either the old or the new value.
- **H4** is the subtle one: each read overlaps the write, so each alone is allowed, but **once anyone has seen 1, no later read may see 0**. A quorum system can do exactly this if one read hits the replica that got the write and the next hits two that haven't yet, which is why quorum reads alone aren't linearizable (section 8).

## 7. Causal consistency and session guarantees
> **In one line:** causal consistency keeps cause before effect for everyone without global coordination, and session guarantees make one user's own view sensible; together they fix most visible anomalies cheaply.
>
> **Picture:** in a group chat, everyone must see the question before the answer, but two unrelated messages can arrive in different orders.

- **The anomaly:** Asha posts "Lost my dog"; Ben replies "Found him!". A reader whose replica got Ben's reply first sees an answer to nothing. With causal consistency, the reply carries a dependency on the post, and replicas hold the reply until the post has arrived.
- **How it's tracked:** each write carries what it depends on (version vectors, section 10, or the log position the writer had seen). A replica applies a write only after its dependencies.
- **Session guarantees** (from Day 4): read-your-writes, monotonic reads, monotonic writes (your writes apply in your order) and writes-follow-reads (a reply is ordered after the post you read). They're implemented with sticky routing, client-side version tokens, or leader reads for a short window.

## 8. Quorums: R + W > N
> **In one line:** store each item on N replicas, wait for W to confirm a write and ask R on a read; if R + W > N, every read set overlaps every write set, so a read reaches at least one replica with the latest acknowledged write.
>
> **Picture:** 3 notebooks; a change is written in at least 2 before you say "done", and you check at least 2 before answering, so you always look in at least one updated notebook.

**Dry run of one quorum read** (N = 3, W = 2, R = 2; a write of version 7 reached replicas 1 and 2 before it was acknowledged, replica 3 still has version 6):

| Read asks | Versions returned | Highest | Result | Read repair |
|---|---|---|---|---|
| replicas 1 and 2 | 7, 7 | 7 | latest | none needed |
| replicas 1 and 3 | 7, 6 | 7 | latest | send version 7 to replica 3 |
| replicas 2 and 3 | 7, 6 | 7 | latest | send version 7 to replica 3 |

Any 2 out of 3 overlap the 2 that have version 7, so every read sees it. With R = 1, a read of replica 3 alone would return 6.

The program writes 20,000 times to N = 3 replicas whose copies arrive after 1–50 ms (random), acknowledges after W arrivals, reads 0–10 ms after the acknowledgement from R random replicas, and counts stale reads for each (W, R).

```java
import java.util.*;                                                             // Random, Arrays

public class Quorum {                                                           // stale-read rate for different W and R with N = 3
    public static void main(String[] args) {                                    // simulate
        int n = 3, trials = 20_000;                                             // replicas, writes
        int[][] combos = {{1, 1}, {1, 2}, {2, 1}, {2, 2}, {3, 1}, {1, 3}};      // (W, R) pairs
        for (int[] c : combos) {                                                // each setting
            int w = c[0], r = c[1], stale = 0; long ackSum = 0;                 // counters
            Random rnd = new Random(5);                                         // same random story for each setting
            for (int t = 0; t < trials; t++) {                                  // one write then one read
                int[] arrive = new int[n];                                      // when each replica gets the write
                for (int i = 0; i < n; i++) arrive[i] = 1 + rnd.nextInt(50);    // 1..50 ms
                int[] sorted = arrive.clone(); Arrays.sort(sorted);             // fastest first
                int ack = sorted[w - 1]; ackSum += ack;                         // acknowledged after the W-th arrival
                int readAt = ack + rnd.nextInt(11);                             // the read comes 0..10 ms later
                List<Integer> ids = new ArrayList<>(List.of(0, 1, 2)); Collections.shuffle(ids, rnd); // pick R random replicas
                boolean seen = false;                                           // did any chosen replica have it?
                for (int k = 0; k < r; k++) if (arrive[ids.get(k)] <= readAt) seen = true; // has it arrived there?
                if (!seen) stale++;                                             // the read returned the old value
            }                                                                   // end trials
            System.out.printf("W=%d R=%d (R+W%s3): stale reads %5.2f%%, average write wait %4.1f ms%n", w, r, w + r > n ? ">" : "<=", 100.0 * stale / trials, ackSum / (double) trials); // result
        }                                                                       // end combos
    }                                                                           // end main
}                                                                               // end class
```

```text
W=1 R=1 (R+W<=3): stale reads 55.77%, average write wait 13.0 ms
W=1 R=2 (R+W<=3): stale reads 23.91%, average write wait 13.0 ms
W=2 R=1 (R+W<=3): stale reads 24.25%, average write wait 25.5 ms
W=2 R=2 (R+W>3): stale reads  0.00%, average write wait 25.5 ms
W=3 R=1 (R+W>3): stale reads  0.00%, average write wait 38.1 ms
W=1 R=3 (R+W>3): stale reads  0.00%, average write wait 13.0 ms
```

Every setting with R + W > N had **zero** stale reads; the others didn't. W = 1, R = 1 is fastest but often stale. The cost moves around: W = 3 makes every write wait for the slowest replica (and fail if one is down); R = 3 does the same to reads. **W = 2, R = 2** is the usual balance for N = 3: Cassandra's `QUORUM` for both.

What quorums **don't** guarantee on their own:
- **Linearizability:** a read during an in-flight write can see the new value from one replica, and the next read can miss it (history H4). Fix: read repair *before* returning (write the latest value back to a quorum), as some systems do for quorum reads.
- **No conflicts:** two clients writing at once both get W acknowledgements; with last-write-wins, one is dropped (section 9).
- **Sloppy quorums:** with hinted handoff, if home replicas are unreachable, a write may be accepted by *other* nodes that hold it as a "hint", so R + W > N no longer guarantees overlap with the home replicas until the hints are delivered.
- **Failed writes may still be visible:** a write that reached 1 replica and then failed (fewer than W acks) can still be read later, and may even spread through read repair.

## 9. Last-write-wins and clock skew
> **In one line:** LWW keeps the value with the highest timestamp and silently drops the rest, and because server clocks drift apart, the write that really happened last can lose.
>
> **Picture:** two people edit a shared shopping list; whoever's watch runs fast always "wins", even when they wrote first.

Cassandra resolves conflicting writes by timestamp (LWW), so its documentation warns that every mutation is versioned by time. The program has two nodes whose clocks differ by 50 ms (well within what NTP drift and VM pauses produce) and three updates to a user's email that really happen in the order 1, 2, 3.

```java
import java.util.*;                                                             // lists

public class LwwSkew {                                                          // a later write loses because of clock skew
    record Write(String node, long realMs, String value) {}                     // which node took it, real time, value

    public static void main(String[] args) {                                    // three updates in real order
        Map<String, Long> skew = Map.of("n1", 50L, "n2", 0L);                   // n1's clock runs 50 ms fast
        List<Write> ws = List.of(                                               // the true order of events
            new Write("n1", 1_000, "asha@old.com"),                             // first
            new Write("n2", 1_020, "asha@new.com"),                             // 20 ms later, on the other node
            new Write("n2", 1_080, "asha@newest.com"));                         // 80 ms after the first
        String kept = null; long best = Long.MIN_VALUE;                         // LWW state
        for (Write w : ws) {                                                    // replicate all writes everywhere
            long stamp = w.realMs() + skew.get(w.node());                       // the timestamp the node attaches
            boolean wins = stamp > best;                                        // does it beat the kept value?
            if (wins) { best = stamp; kept = w.value(); }                       // the highest timestamp wins
            System.out.printf("real %d ms on %s, stamped %d: %-16s -> %s; LWW now holds %s%n", w.realMs(), w.node(), stamp, w.value(), wins ? "kept" : "DROPPED", kept); // what happened
        }                                                                       // end writes
        System.out.println("final: " + kept + "; between 1,020 and 1,080 ms every replica showed the old address, and the update to asha@new.com never existed as far as LWW is concerned"); // the outcome
    }                                                                           // end main
}                                                                               // end class
```

```text
real 1000 ms on n1, stamped 1050: asha@old.com     -> kept; LWW now holds asha@old.com
real 1020 ms on n2, stamped 1020: asha@new.com     -> DROPPED; LWW now holds asha@old.com
real 1080 ms on n2, stamped 1080: asha@newest.com  -> kept; LWW now holds asha@newest.com
final: asha@newest.com; between 1,020 and 1,080 ms every replica showed the old address, and the update to asha@new.com never existed as far as LWW is concerned
```

The second write is silently lost even though it happened 20 ms after the first: n1's fast clock stamped the older write later. The third write survives only because it came more than 50 ms after. LWW is fine when losing a concurrent update doesn't matter (a "last seen" time, a cache), and when each key has a single writer. For data where every update matters, use a single leader per key, conditional writes (compare-and-set on a version), version vectors or CRDTs.

## 10. Version vectors: ordered or concurrent?
> **In one line:** a version vector keeps one counter per replica; if every counter in A is ≤ B's, A happened before B and B can replace it; if each has a counter bigger than the other's, they're concurrent and both must be kept or merged.
>
> **Picture:** each branch keeps a tally of how many updates it has seen from every branch; comparing two tallies tells you who's behind, or whether both moved on separately.

Rules:
1. A replica that accepts a write increments **its own** entry.
2. Compare A and B entry by entry: all A ≤ B → A **before** B (discard A); all B ≤ A → B before A; some bigger on each side → **concurrent** (keep both as "siblings", or merge).
3. Merging takes the **entry-wise maximum**, then the merging replica increments its own entry for the merged write.

This is what Amazon's original Dynamo did for the shopping cart: concurrent versions were both returned, and the application merged them (union of items), so an "add to cart" was never lost.

```java
import java.util.*;                                                             // TreeMap

public class VersionVectors {                                                   // compare and merge version vectors
    static String compare(Map<String, Integer> a, Map<String, Integer> b) {     // before, after, equal or concurrent
        boolean aLess = false, bLess = false;                                   // does either have a smaller entry?
        Set<String> keys = new TreeSet<>(a.keySet()); keys.addAll(b.keySet());  // every replica mentioned
        for (String k : keys) {                                                 // entry by entry
            int x = a.getOrDefault(k, 0), y = b.getOrDefault(k, 0);             // missing = 0
            if (x < y) aLess = true;                                            // b knows something a doesn't
            if (y < x) bLess = true;                                            // a knows something b doesn't
        }                                                                       // end entries
        if (aLess && bLess) return "CONCURRENT";                                // both moved on separately
        if (aLess) return "a BEFORE b";                                         // b supersedes a
        if (bLess) return "b BEFORE a";                                         // a supersedes b
        return "EQUAL";                                                         // identical
    }                                                                           // end compare

    static Map<String, Integer> merge(Map<String, Integer> a, Map<String, Integer> b, String at) { // entry-wise max, then a new write at 'at'
        Map<String, Integer> m = new TreeMap<>(a);                              // copy a
        b.forEach((k, v) -> m.merge(k, v, Math::max));                          // take the larger counter
        m.merge(at, 1, Integer::sum);                                           // the merging write itself
        return m;                                                               // the merged vector
    }                                                                           // end merge

    public static void main(String[] args) {                                    // a shopping cart edited on two replicas
        Map<String, Integer> v1 = new TreeMap<>(Map.of("X", 1));                // cart [milk] written at X
        Map<String, Integer> v2 = new TreeMap<>(Map.of("X", 2));                // [milk, eggs] at X, after v1
        Map<String, Integer> v3 = new TreeMap<>(Map.of("X", 1, "Y", 1));        // [milk, bread] at Y, based on v1
        System.out.println("v1 " + v1 + " vs v2 " + v2 + ": " + compare(v1, v2)); // ordered
        System.out.println("v2 " + v2 + " vs v3 " + v3 + ": " + compare(v2, v3)); // concurrent: keep both
        Map<String, Integer> v4 = merge(v2, v3, "X");                           // the app merges the carts at X
        System.out.println("merged at X: " + v4 + " -> cart [milk, eggs, bread]"); // union of items
        System.out.println("v3 " + v3 + " vs v4 " + v4 + ": " + compare(v3, v4)); // the merge supersedes both
    }                                                                           // end main
}                                                                               // end class
```

```text
v1 {X=1} vs v2 {X=2}: a BEFORE b
v2 {X=2} vs v3 {X=1, Y=1}: CONCURRENT
merged at X: {X=3, Y=1} -> cart [milk, eggs, bread]
v3 {X=1, Y=1} vs v4 {X=3, Y=1}: a BEFORE b
```

**Dry run of the comparisons:**

| Pair | Entry X | Entry Y | Smaller on a's side? | Smaller on b's side? | Verdict |
|---|---|---|---|---|---|
| v1 {X=1} vs v2 {X=2} | 1 < 2 | 0 = 0 | yes | no | v1 before v2 |
| v2 {X=2} vs v3 {X=1, Y=1} | 2 > 1 | 0 < 1 | yes (Y) | yes (X) | concurrent |
| v3 {X=1, Y=1} vs v4 {X=3, Y=1} | 1 < 3 | 1 = 1 | yes | no | v3 before v4 |

Merging v2 and v3 gives max entries {X=2, Y=1}, then the merging write at X makes it {X=3, Y=1}, which is after both, so both siblings can be discarded. The cost: vectors grow with the number of replicas (or clients) that write, and the application must know how to merge (a union works for a cart, but a deleted item can reappear unless deletions are recorded too).

## 11. CRDTs: data that always merges
> **In one line:** a CRDT (conflict-free replicated data type) is designed so that replicas can be updated independently and merged in any order, any number of times, and always reach the same value.
>
> **Picture:** each branch keeps its own tally of sales; the total is the sum of every branch's latest tally, and comparing tallies twice changes nothing.

A **G-Counter** (grow-only counter) keeps one count per replica; a replica only increments its own entry; merge takes the maximum of each entry; the value is the sum. A **PN-Counter** is two G-Counters (increments and decrements), and the value is P − N. Other CRDTs: sets (OR-Set, where add wins over a concurrent remove), registers, maps, and sequences used in collaborative editors.

The program has three replicas counting "likes" independently, then gossiping in two different orders, and compares with a naive counter replicated by last-write-wins.

```java
import java.util.*;                                                             // arrays

public class CrdtCounter {                                                      // a G-Counter vs a naive LWW counter
    static int[] merge(int[] a, int[] b) {                                      // entry-wise maximum
        int[] m = new int[a.length];                                            // result
        for (int i = 0; i < a.length; i++) m[i] = Math.max(a[i], b[i]);         // keep the larger count per replica
        return m;                                                               // merged state
    }                                                                           // end merge

    static int value(int[] c) { return Arrays.stream(c).sum(); }               // the counter's value

    public static void main(String[] args) {                                    // 3 replicas, likes arrive at each
        int[] likes = {5, 3, 4};                                                // likes taken by replicas 0, 1, 2
        int[][] g = new int[3][3];                                              // each replica's G-Counter state
        for (int r = 0; r < 3; r++) g[r][r] = likes[r];                         // a replica only bumps its own entry
        int[] order1 = merge(merge(g[0], g[1]), g[2]);                          // gossip in one order
        int[] order2 = merge(g[2], merge(g[1], merge(g[0], g[0])));             // another order, with a duplicate merge
        System.out.println("G-Counter: order 1 " + Arrays.toString(order1) + " = " + value(order1) + ", order 2 " + Arrays.toString(order2) + " = " + value(order2)); // same answer
        int[] naive = likes.clone();                                            // naive: each replica keeps one number
        long[] stamp = {10, 30, 20};                                            // when each last wrote its number
        int best = 0; for (int r = 1; r < 3; r++) if (stamp[r] > stamp[best]) best = r; // LWW picks the latest
        System.out.println("naive LWW counter keeps " + naive[best] + " of " + value(likes) + " likes"); // the rest are lost
    }                                                                           // end main
}                                                                               // end class
```

```text
G-Counter: order 1 [5, 3, 4] = 12, order 2 [5, 3, 4] = 12
naive LWW counter keeps 3 of 12 likes
```

The G-Counter gets 12 whatever the order and even with a repeated merge (merge is commutative, associative and idempotent: the three properties that make a CRDT converge). The naive counter keeps only one replica's number. CRDTs are used for counters, presence and collaborative editing (Redis Enterprise's active-active databases and Riak offer CRDT types). The limits: only some operations fit (a counter can't enforce "never below 0" without coordination), and metadata can grow.

## 12. Majorities and consensus
> **In one line:** consensus protocols like Raft and Paxos make a group agree on one order of operations by requiring a majority for every decision, so 2f + 1 machines survive f failures, and any two majorities always share a member.
>
> **Picture:** a committee of 5 where any decision needs 3 votes; any two groups of 3 overlap, so two contradictory decisions can't both pass.

Raft in a paragraph: one node is **leader** for a numbered **term**; clients send it commands; it appends each to its log and sends it to followers; once a **majority** has stored the entry, it's committed and applied. If followers stop hearing heartbeats, one becomes a candidate, increments the term and asks for votes; a node votes at most once per term, and only for a candidate whose log is at least as up to date as its own, so a new leader always has every committed entry. Used inside etcd, Consul, CockroachDB, TiKV and Kafka's KRaft controller.

Why odd numbers: the program computes the chance that a majority is up, with each node up 99% of the time independently.

```java
public class Majority {                                                         // availability of a majority quorum
    static double choose(int n, int k) {                                        // n choose k
        double c = 1;                                                           // running product
        for (int i = 1; i <= k; i++) c = c * (n - k + i) / i;                   // multiplicative formula
        return c;                                                               // the coefficient
    }                                                                           // end choose

    public static void main(String[] args) {                                    // 1 to 7 nodes
        double p = 0.99;                                                        // each node is up 99% of the time
        for (int n = 1; n <= 7; n++) {                                          // cluster sizes
            int need = n / 2 + 1; double up = 0;                                // majority size, probability
            for (int k = need; k <= n; k++) up += choose(n, k) * Math.pow(p, k) * Math.pow(1 - p, n - k); // at least 'need' nodes up
            System.out.printf("%d nodes: majority %d, tolerates %d failure(s), majority available %.6f%%, down %6.1f min/year%n", n, need, n - need, 100 * up, (1 - up) * 525_960); // result
        }                                                                       // end sizes
    }                                                                           // end main
}                                                                               // end class
```

```text
1 nodes: majority 1, tolerates 0 failure(s), majority available 99.000000%, down 5259.6 min/year
2 nodes: majority 2, tolerates 0 failure(s), majority available 98.010000%, down 10466.6 min/year
3 nodes: majority 2, tolerates 1 failure(s), majority available 99.970200%, down  156.7 min/year
4 nodes: majority 3, tolerates 1 failure(s), majority available 99.940797%, down  311.4 min/year
5 nodes: majority 3, tolerates 2 failure(s), majority available 99.999015%, down    5.2 min/year
6 nodes: majority 4, tolerates 2 failure(s), majority available 99.998045%, down   10.3 min/year
7 nodes: majority 4, tolerates 3 failure(s), majority available 99.999966%, down    0.2 min/year
```

Going from 3 to 4 nodes makes things **worse**: a majority of 4 is 3, so it still tolerates only 1 failure but has one more machine that can fail. 3 nodes give about 99.97% and 5 about 99.999% with these assumptions (real failures are correlated, so spread nodes across zones). Every write pays a round trip to a majority, which is PACELC's "EC" price, and more nodes means more traffic per write, which is why consensus groups stay at 3 or 5 and data is sharded into many groups.

## 13. Three different "consistencies"
> **In one line:** ACID's C means the database's rules hold, CAP's C means linearizability, and isolation levels describe how concurrent transactions interfere; they're different questions.
>
> **Picture:** three people saying "consistent" about a bank: the accountant (balances add up), the network engineer (every branch shows the same number), the auditor (two transfers at once didn't trample each other).

| Term | Question it answers | Example |
|---|---|---|
| ACID consistency | Do my invariants hold after every transaction? | A balance never goes negative; foreign keys are valid |
| CAP / replica consistency | Do all copies show the latest write? | A read after a write on any replica sees it |
| Isolation (serializable, snapshot, read committed) | Can concurrent transactions see each other's partial work? | Two transfers from one account don't both pass a balance check |
| **Strict serializability** | Both at once: transactions in a real-time order, as if one at a time on one copy | Spanner's "external consistency" |

## 14. Choosing consistency per feature
> **In one line:** one system usually needs strong consistency for a few things (money, uniqueness, locks) and can use eventual consistency for most (counts, feeds, recommendations); say which is which in an interview.
>
> **Picture:** a bank's vault uses a double-locked door; its lobby brochure rack doesn't.

| Feature | Model | Why | How |
|---|---|---|---|
| Account balance, payments | Strong (linearizable, transactions) | Double spending costs money | Single leader per account, transactions, idempotency keys (Day 17) |
| Unique username, seat booking, coupon use | Linearizable compare-and-set | Two winners is a bug | Unique index or conditional write on the leader; consensus-backed locks |
| Inventory | Strong at reservation, eventual for display | Display can lag; the reserve step can't | Show cached stock; reserve in a transaction |
| Shopping cart | Eventual with merging | Never lose an "add" | Version vectors or an OR-Set CRDT |
| Likes, views | Eventual | Off by a few for seconds is fine | Counters, CRDTs, batched updates |
| Own profile edits | Read-your-writes | Users notice their own changes | Leader read window (Day 4) |
| Comments, chat | Causal | A reply before its question looks broken | Per-conversation ordering (one partition per chat, Day 12) |
| News feed, search results | Eventual, bounded staleness | Seconds of delay are invisible | Async fan-out, caches |

## 15. Common mistakes
> **In one line:** most mistakes come from quoting CAP as "pick 2", saying "eventual consistency" without saying how stale, and trusting timestamps or quorums to prevent conflicts.
>
> **Picture:** reading a recipe's title and skipping the method.

1. **"CAP: pick any two."** Partitions aren't optional; the choice is C or A *during* a partition, per operation.
2. **Calling a system "CA".** Any multi-machine system will see partitions.
3. **Confusing ACID's C with CAP's C.**
4. **"Eventually consistent" with no bound** and no session guarantees.
5. **Assuming R + W > N gives linearizability**, ignoring sloppy quorums, in-flight writes and LWW conflicts.
6. **Trusting wall-clock timestamps to order writes** across machines (section 9).
7. **Using LWW for data where every update matters** (counters, carts, balances).
8. **Even-sized consensus groups** (4 is worse than 3).
9. **Choosing one consistency level for the whole system** instead of per feature.
10. **Forgetting the latency cost of strong consistency across regions** (a majority round trip on every write).

## 16. Every-corner checklist
> **In one line:** questions to answer before you say a design is "consistent enough".
>
> **Picture:** a pre-flight checklist for data correctness.

- [ ] Which data needs linearizable operations (money, uniqueness, locks), and which can be eventual?
- [ ] During a partition, what does each feature do: refuse, or answer with possibly stale data?
- [ ] In normal operation, which reads may be stale, and by how much?
- [ ] Do users get read-your-writes and monotonic reads? How?
- [ ] For replicated writes: N, W and R? Is R + W > N? Sloppy quorums?
- [ ] How are concurrent writes resolved: single leader, compare-and-set, LWW, version vectors, CRDTs?
- [ ] If LWW, is losing a concurrent write acceptable? Are clocks synchronised and monitored?
- [ ] Consensus group sizes odd (3 or 5), spread across failure zones?
- [ ] Cross-region: what is the write latency for the chosen consistency?
- [ ] Is causal order needed (replies, chat)? How is it preserved?

## 17. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Explain CAP.**
When a network partition separates replicas, a replica that can't reach the others must either refuse requests (consistent) or answer from its own data (available). Partitions happen, so the real choice is C or A during a partition. C here means linearizability.

**Q2. What does PACELC add?**
Even without partitions, replicated systems trade latency for consistency on every request: waiting for other replicas is slower. So: if Partition, A or C; Else, L or C. Cassandra defaults to PA/EL; single-leader SQL and Spanner-style systems are PC/EC.

**Q3. Linearizability vs eventual consistency?**
Linearizable: behaves like one copy; after a write completes, every read sees it. Eventual: replicas converge once writes stop, but reads can be stale or go backwards until then.

**Q4. What does R + W > N guarantee?**
Read and write sets overlap, so a read contacts at least one replica with the latest acknowledged write. It doesn't by itself prevent concurrent-write conflicts, sloppy-quorum gaps or a read seeing a value that a later read misses.

**Q5. Why is last-write-wins dangerous?**
It silently drops concurrent writes, and with clock skew it can drop a write that really happened later.

**Q6. What are version vectors for?**
To tell whether two versions are ordered (one supersedes the other) or concurrent (both must be kept or merged), using one counter per replica.

**Q7. What is a CRDT? Give an example.**
A data type whose replicas merge in any order to the same value. A G-Counter: one count per replica, merge by entry-wise max, value is the sum.

**Q8. Why do consensus clusters have 3 or 5 nodes?**
They need a majority: 2f + 1 nodes tolerate f failures. An even number adds a machine without adding tolerance, and more nodes slow every write.

**Q9. What is causal consistency?**
Effects never appear before their causes (a reply after its question) for any reader, while unrelated writes can be seen in different orders. It needs no global coordination.

**Q10. ACID consistency vs CAP consistency?**
ACID's C: the database's rules hold after each transaction. CAP's C: all replicas behave like one up-to-date copy.

**Q11. How would you pick consistency for an e-commerce site?**
Strong for payments, orders and stock reservation; read-your-writes for a user's own profile and cart; eventual for product views, reviews and recommendations; cart merges via CRDT-like union.

**Q12. Is DynamoDB strongly consistent?**
Reads are eventually consistent by default; a `ConsistentRead=true` read on a table or local secondary index returns the latest data (at twice the read cost). Global secondary index reads are always eventually consistent.

## 18. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for consistency decisions.

1. **Two users claim the same username at the same moment in different regions.** Uniqueness needs a linearizable check: route all username claims to one leader (or a consensus-backed store) with a unique constraint; accept the cross-region latency for this rare operation.
2. **A Cassandra cluster with RF = 3 uses `ONE` for writes and reads; users see old data.** R + W = 2 ≤ 3. Use `QUORUM` for both (or `LOCAL_QUORUM` per region) where freshness matters.
3. **A network split cuts one datacenter off. The product team insists checkout must keep working there.** Checkout on the isolated side can't safely charge and reserve stock against global inventory. Options: accept orders as "pending" and confirm after healing (AP with compensation), or refuse (CP). Choose by the cost of overselling.
4. **A like counter replicated with LWW loses likes.** Use a G-Counter / PN-Counter, or route increments to one leader per post and batch them.
5. **A shopping cart loses an item added on a phone while the laptop removed another.** Concurrent writes with LWW. Use version vectors with merging, or an OR-Set CRDT.
6. **Users see a reply before the message it replies to.** Causal violation: keep each conversation in one partition with one order (Day 12), or carry dependencies with each message.
7. **A team wants a 4-node etcd cluster "for extra safety".** It still tolerates 1 failure like 3 nodes, but fails more often; use 3 or 5.
8. **Writes across 3 regions are slow (70+ ms).** That's the majority round trip. If the data can tolerate it, write locally and replicate async (EL); or home each user's data in their region so the majority is local.
9. **Clocks on two servers differ by 200 ms, and records "update in the wrong order".** LWW with skew. Use version numbers (compare-and-set) or hybrid logical clocks, and monitor clock offset.
10. **An interviewer asks: "Is your system CP or AP?"** Answer per operation: e.g. "payments are CP: the minority side refuses; the feed is AP: it serves cached results during a partition."
11. **A read after a successful write in DynamoDB returns old data.** It was an eventually consistent read (the default) or a GSI read. Use `ConsistentRead=true` on the table, or design for it.
12. **Quorum reads sometimes go "back in time" during writes.** In-flight write visible on one replica: add read repair before returning, or read from the leader for linearizable reads.
13. **A seat-booking system double-books under load.** The check and the booking weren't atomic: use a conditional write (`UPDATE seats SET holder = ? WHERE id = ? AND holder IS NULL`) on one leader, or a lock with a fencing token.
14. **The team wants "strong consistency everywhere" for a global social app.** Explain the cost: every write pays a cross-region majority round trip and minority regions refuse during partitions. Use strong consistency only for the few features that need it.

## 19. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `PartitionSim`, make the partition {A} | {B, C} and write at B and A. Predict CP and AP results first.
2. In `Linearizable`, write a history with two writes (1 and 2) and a read that returns 1 after both finished. Is it linearizable?
3. In `Quorum`, set N = 5 and try (W, R) = (3, 3), (2, 3), (1, 5).
4. In `LwwSkew`, set the skew to 10 ms. Is any write still lost?
5. In `VersionVectors`, add a third replica Z writing concurrently, and merge all three.
6. Turn `CrdtCounter` into a PN-Counter supporting unlikes.
7. In `Majority`, use p = 0.999 and p = 0.95. How do 3 vs 5 nodes compare?
8. In `PacelcLatency`, add a 4th region at 200 ms; what does a majority cost now?
9. Practice set: `day-05-practice-problems.md`.

## 20. Quick revision
> **In one line:** the whole day in a few lines.
>
> **Picture:** the back of a postcard.

- CAP: during a partition, choose C (refuse) or A (answer, maybe stale). Not "pick 2". C = linearizable.
- PACELC: else, choose Latency or Consistency, on every request.
- Ladder: linearizable > sequential > causal > session (read-your-writes, monotonic) > eventual.
- Linearizable: one pin per operation bar; once anyone has seen the new value, nobody later sees the old one.
- R + W > N: read and write sets overlap; zero stale reads in the simulation; not linearizable alone.
- LWW drops concurrent writes and suffers clock skew; version vectors detect concurrency; CRDTs merge automatically.
- Majorities: 2f + 1 nodes tolerate f failures; 3 or 5, never 4.
- ACID C ≠ CAP C ≠ isolation.
- Choose per feature: strong for money and uniqueness, eventual for counts and feeds, causal for chats.
