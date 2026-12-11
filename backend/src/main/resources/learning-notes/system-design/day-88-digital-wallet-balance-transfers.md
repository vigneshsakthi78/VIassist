# System Design Day 88: Digital Wallet, Balances and Transfers at a Million a Second, like PayPal, Paytm, Google Pay or Venmo balances (1,000,000 transfers a second is 2,000,000 balance changes, 2,000 database nodes at 1,000 a node or 20 in-memory shards at 100,000; with 100 shards 99% of transfers touch two of them; in a seeded run, unlocked read-check-write created 3,064 units of money out of nothing in 20,000 transfers, two plain cross-shard writes lost 59,489 units when processes crashed, two-phase commit lost nothing but held row locks for 48,106 seconds waiting for crashed coordinators, and replaying an event log rebuilt the exact balances every time)

**Goal:**
- Design a wallet service that holds **balances** and moves money between them: a **transfer** debits one wallet and credits another, exactly once, never leaving money created, lost or overdrawn, at very high rates.
- Know the trade-offs: one database transaction against shards; locks against conditional updates; two-phase commit against TC/C (try, confirm, cancel) against sagas; storing balances against **event sourcing** (an append-only log of facts plus derived state); idempotency keys; hot accounts.
- Ready for: "Design a digital wallet", "How do you transfer money between two shards?", "2PC vs saga?", "What is TC/C?", "Why event sourcing for money?", "How do you make retries safe?", "What about a merchant receiving 5% of all payments?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real money, account or payment system was involved: rates, sizes, crash and loss probabilities are assumptions fed to arithmetic or seeded simulations. What I say about real products (PayPal, Paytm, Google Pay, Venmo, the "System Design Interview Volume 2" chapter on a digital wallet, Seata's TCC mode, Apache Kafka, LMAX) is as I know it.
- `WalletEstimates` and `WalletSim` print the same output every run: the same md5 on 6 runs (`e2f4f895` and `fe914a34`), and the pasted outputs are a 7th.
- `WalletBench` times real Java transfers on 8 threads; its numbers are ranges over 7 runs (6 before the build plus the one pasted), and every run checks that the total money is unchanged and no balance is negative.
- **The simulations (`WalletSim`):**
  - **A, one database, many workers:** 100 wallets of 100 units; 20,000 transfer requests (1–50 units, seeded) taken by 8 workers. Each transfer is split into steps (reads, checks, writes, lock acquisitions) and a seeded scheduler runs one step of a random worker at a time, so the interleavings are those real threads could produce, and the run is exact. Four strategies.
  - **B, two shards, processes that crash:** 100,000 transfers between wallets on different shards. Each protocol step has a 0.2% chance that the process doing it crashes, and recovery takes 30 s; 1% of transfers are refused by the receiving side (account closed, limit reached). Every protocol sees the same transfers, crashes and refusals. It counts money lost, the time money was unusable, and the time rows were locked.
  - **C, event sourcing:** 1,000,000 transfer commands on 10,000 wallets of 1,000; accepted ones become events. It replays the events, measures recovery with snapshots at 100 random crash points, and then changes the validation rule to show why you replay events and not commands.
  - **D, retries and hot accounts:** 200,000 transfers whose requests or responses are lost 2% of the time, with up to 3 attempts; and 1,000,000 transfers on 100 shards where one merchant receives 5% of them, split into 1, 16 or 64 sub-accounts.
- **What I changed after a run:**
  - **Part A first used 1,000 wallets** and showed 0 deadlocks for "lock from-row then to-row" and 0 "below zero" for the unlocked strategy. Neither was wrong, but neither showed anything: deadlocks need two workers to hold each other's rows at once, which is rare across 1,000 rows, and the unlocked code never writes a negative balance (it writes `old − amount` after a check on the old value); its damage is *lost updates*. A now uses 100 wallets and counts lost updates instead.
  - **Part B first drew a different number of random numbers per protocol,** so each protocol saw different transfers (their completed counts differed). Every transfer now draws the same five crash chances; the completed and refused counts are the same for the three real protocols.
  - **Part B's 2PC lock time** first charged B's lock for the whole transfer and even when B had refused (B never locks then). It now starts B's lock at B's prepare and skips it on a refusal.
  - **Part D's first duplicate count was −1:** I subtracted the number of transfers from the number of applications, and one transfer never arrived at all (all 3 attempts lost). It now counts extra applications per transfer.
  - **The snapshot table** printed means rounded to whole events that all ended in 00 (419,700, 49,700, 4,900). That is real (the sums of the crash points share their last digits, because `p % 10,000` keeps the last 4 digits of `p`), but it looked made up, so it now prints one decimal.
- **What the runs showed:**
  - **Sizing:** 1,000,000 transfers a second = 2,000,000 balance changes; 2,000 nodes at 1,000 changes a node, 200 at 10,000, 20 at 100,000 (an in-memory shard); 10 GB of balances; 200 MB/s of events, 17.3 TB a day; with 100 shards, 99.0% of transfers cross shards.
  - **A:** unlocked read-check-write created 3,064 units (2,351 lost updates); a conditional debit then credit, and both lock orders, created none; locking from-row then to-row deadlocked 10 times; lower-id-first never did.
  - **B:** two plain writes lost 59,489 units; 2PC, TC/C and the saga lost 0; 2PC held row locks for 48,106 s in total (988 transfers stalled 30 s or more with rows locked); TC/C and the saga locked nothing, but money was unusable (frozen or in flight) for 23,710 s and 11,751 s.
  - **C:** replaying 840,302 events gave exactly the live balances; recovery replayed 419,699.8 events on average with no snapshots, 4,899.8 with a snapshot every 10,000; after a rule change, replaying commands changed 69,581 decisions and 9,982 of 10,000 balances, replaying events changed 0.
  - **D:** without idempotency keys, 4,119 duplicate transfers; with the key saved in the same transaction, 0; saved after the update, 4. A merchant receiving 5% of transfers made its shard 3.51 times as busy as the average; 16 sub-accounts: 1.28; 64: 1.10.
  - **Timed:** one global lock 5.1–12.3 million transfers a second; two row locks 23.3–52.8; CAS debit then credit 74.4–142.3; 8 shard-local single writers 332.6–470.0; one thread applying a log 336.8–372.3.
- It builds on Day 4 (databases at scale), Day 5 (consistency), Day 6 (queues and events), Day 17 (payment system), Day 24 (sharding and consistent hashing), Day 27 (ticket booking and contention), Day 50 (flash sale and hot items) and Day 73 (distributed SQL).

---

## 1. The problem
> **In one line:** keep every wallet's balance right while millions of transfers a second move money between wallets that live on different machines, some of which crash.
>
> **Picture:** a bank where every customer's cash box is in a different branch, and a transfer means taking notes out of one box and putting them into another across town, while couriers sometimes fall asleep halfway.

- **What users do:** see their balance and history, top up from a bank or card, pay a merchant or a friend from the balance, withdraw to a bank, request money.
- **What the system stores:** a balance per wallet (or the facts it is derived from), every transfer, idempotency keys, limits and holds.
- **How it differs from the payment system (Day 17):** Day 17 is about talking to the outside world (card networks, payment service providers, reconciliation with their reports). A wallet is mostly an **internal ledger**: both sides are ours, so we can make a transfer exactly right, but at a scale where one database can't hold it.
- **What makes it hard:** correctness is absolute (an extra unit of money is a bug that costs money and trust), the rate is huge, the two wallets of a transfer are usually on different shards, processes crash between steps, clients retry, and some accounts (big merchants) are far hotter than others.
- **Out of scope today:** card acquiring and bank rails (Day 17), fraud scoring (Day 57), KYC, currency exchange.

## 2. Key definitions
> **In one line:** balance, transfer, ledger, double entry, shard, transaction, lock, conditional update, 2PC, TC/C, saga, compensation, event sourcing, snapshot, idempotency key, hot account.
>
> **Picture:** the words in the branch manager's handbook.

- **Balance:** the money a wallet holds now. Either stored and updated in place, or computed from the history.
- **Transfer:** move `amount` from wallet A to wallet B: A − amount, B + amount, both or neither, and A must have enough.
- **Ledger and double entry:** each transfer is recorded as two entries, a debit and a credit, that sum to zero; the sum of all balances never changes except by top-ups and withdrawals, which go through accounts that represent the outside world.
- **Shard:** a slice of the wallets (by `hash(walletId)`) on its own database or process.
- **Database transaction:** a unit of work that commits all of its changes or none (atomic), isolated from concurrent ones; easy on one shard, hard across two.
- **Row lock:** a lock on one wallet's row held until the transaction ends; two transactions locking rows in different orders can **deadlock**.
- **Conditional update:** `UPDATE wallet SET balance = balance − 10 WHERE id = A AND balance >= 10`: the check and the write are one atomic statement, and the affected-row count says whether it worked.
- **Two-phase commit (2PC):** a coordinator asks every shard to **prepare** (lock and promise to commit), and if all say yes, tells them to **commit**; a participant that has prepared must wait for the decision, holding its locks, even if the coordinator crashes.
- **TC/C (try, confirm, cancel):** each side offers three business operations: *try* reserves (freezes 10 on A), *confirm* makes it final (remove the frozen 10 from A, add 10 to B), *cancel* undoes the try (unfreeze). Each is a local transaction; no lock spans them.
- **Saga:** a sequence of local transactions (debit A, then credit B); if a later step fails, earlier steps are undone by **compensating** transactions (refund A).
- **Event sourcing:** store the facts ("10 moved from A to B at time t, id x") in an append-only log; balances are a projection rebuilt by replaying the log; a **snapshot** saves the projection at some log position so a restart replays only what came after.
- **Command vs event:** a command is a request that may be rejected ("move 10 from A to B"); an event is a fact that happened ("10 moved"). Validation happens once, when a command becomes an event.
- **Idempotency key:** a client-chosen id sent with each request and its retries; the server applies the first and returns the stored result for the rest.
- **Hot account:** a wallet that takes part in a large share of transfers (a big merchant, a payroll account).

## 3. Step 1: requirements
> **In one line:** exactly-once, never negative, money conserved, auditable, a million transfers a second, low latency for the user, and available through machine failures.
>
> **Picture:** the bank's charter.

- **Functional:**
  - Transfer between two wallets; balance and history reads; top-up and withdrawal through external providers (Day 17).
  - Every transfer has an id; the history shows it on both wallets.
  - Limits: no overdraft (or a fixed overdraft limit), daily limits, holds.
- **Non-functional:**
  - **Correctness first:** money never created or lost; balances never below the allowed limit; each transfer applied exactly once. This rules out eventual-consistency shortcuts on the money itself.
  - **Scale:** 1,000,000 transfers a second at the peak (the book's figure); 100 million wallets.
  - **Latency:** a user-facing transfer answers within a few hundred milliseconds.
  - **Availability:** a crashed machine must not lose committed transfers, and should not block other wallets for long.
  - **Auditability:** be able to explain every balance from its history and reproduce the state at any past time.

## 4. Step 2: estimates
> **In one line:** a million transfers is two million balance changes; the number of nodes depends entirely on how fast each node can apply changes, and almost every transfer crosses shards.
>
> **Picture:** the bank's staffing plan.

```java
public class WalletEstimates {
    static void line(String what, String value) { System.out.printf("%-58s %s%n", what, value); }
    public static void main(String[] args) {
        long tps = 1_000_000;                                  // assumed peak transfers a second
        long wallets = 100_000_000, balanceBytes = 100, eventBytes = 200;
        System.out.println("== Load ==");
        line("transfers a second (peak, assumed)", String.format("%,d", tps));
        line("balance changes a second (debit + credit)", String.format("%,d", 2 * tps));
        System.out.println("\n== Database nodes needed for 2,000,000 balance changes a second ==");
        for (long per : new long[]{1_000, 10_000, 100_000})
            line(String.format("at %,d changes a second a node", per), String.format("%,d nodes", 2 * tps / per));
        System.out.println("\n== Cross-shard transfers (both accounts chosen at random) ==");
        for (int s : new int[]{1, 10, 100, 1000})
            line(String.format("%,d shard%s", s, s == 1 ? "" : "s"), String.format("%.1f%% of transfers touch two shards", 100.0 * (1 - 1.0 / s)));
        System.out.println("\n== State and log ==");
        line(String.format("balances: %,d wallets x %d B", wallets, balanceBytes), String.format("%.0f GB", wallets * balanceBytes / 1e9));
        double logPerSec = tps * eventBytes;
        line(String.format("event log: %,d events/s x %d B", tps, eventBytes), String.format("%.0f MB/s, %.1f TB a day, %.1f PB a year", logPerSec / 1e6, logPerSec * 86400 / 1e12, logPerSec * 86400 * 365 / 1e15));
        line("with 3 replicas", String.format("%.1f TB a day", 3 * logPerSec * 86400 / 1e12));
        System.out.println("\n== Recovery of one shard (100 shards, 10,000 events/s each) ==");
        long perShard = tps / 100, replay = 1_000_000;          // assumed replay speed: 1 million events a second
        for (long snapEvery : new long[]{0, 3600, 300}) {
            String what = snapEvery == 0 ? "no snapshot, replay one day" : "snapshot every " + (snapEvery >= 3600 ? snapEvery / 3600 + " h" : snapEvery / 60 + " min") + ", worst case";
            long events = perShard * (snapEvery == 0 ? 86400 : snapEvery);
            line(what, String.format("%,d events, %.1f s at 1M events/s", events, (double) events / replay));
        }
        System.out.println("\n== Two-phase commit cost for one cross-shard transfer ==");
        line("messages: prepare, vote, commit, ack to 2 participants", "8");
        line("forced log writes: 2 prepares + coordinator decision + 2 commits", "5");
        line("at 0.5 ms a round trip inside a region, 2 rounds", "about 1 ms of locks held per transfer");
        line("Little's law: 1M transfers/s x 2 accounts x 1 ms", String.format("%,d account locks held at any moment", 2 * tps / 1000));
    }
}
```

Real output (JDK 21):

```text
== Load ==
transfers a second (peak, assumed)                         1,000,000
balance changes a second (debit + credit)                  2,000,000

== Database nodes needed for 2,000,000 balance changes a second ==
at 1,000 changes a second a node                           2,000 nodes
at 10,000 changes a second a node                          200 nodes
at 100,000 changes a second a node                         20 nodes

== Cross-shard transfers (both accounts chosen at random) ==
1 shard                                                    0.0% of transfers touch two shards
10 shards                                                  90.0% of transfers touch two shards
100 shards                                                 99.0% of transfers touch two shards
1,000 shards                                               99.9% of transfers touch two shards

== State and log ==
balances: 100,000,000 wallets x 100 B                      10 GB
event log: 1,000,000 events/s x 200 B                      200 MB/s, 17.3 TB a day, 6.3 PB a year
with 3 replicas                                            51.8 TB a day

== Recovery of one shard (100 shards, 10,000 events/s each) ==
no snapshot, replay one day                                864,000,000 events, 864.0 s at 1M events/s
snapshot every 1 h, worst case                             36,000,000 events, 36.0 s at 1M events/s
snapshot every 5 min, worst case                           3,000,000 events, 3.0 s at 1M events/s

== Two-phase commit cost for one cross-shard transfer ==
messages: prepare, vote, commit, ack to 2 participants     8
forced log writes: 2 prepares + coordinator decision + 2 commits 5
at 0.5 ms a round trip inside a region, 2 rounds           about 1 ms of locks held per transfer
Little's law: 1M transfers/s x 2 accounts x 1 ms           2,000 account locks held at any moment
```

- **Nodes depend on the per-node rate:** a relational database doing a durable transaction per change at about 1,000 a second needs 2,000 nodes; an in-memory state machine applying a replicated log at 100,000 a second needs 20 (section 12 measured far more than that for the pure in-memory part).
- **Cross-shard is the normal case:** with random wallets, 1 − 1/S of transfers touch two shards: 99% at 100 shards. A design that works only inside one shard doesn't work.
- **The state is small, the history is big:** 10 GB of balances fit in memory across a few machines; the log grows by 17.3 TB a day (51.8 TB with 3 replicas), so it is tiered to cheap storage and compacted into snapshots.
- **Snapshots bound recovery:** replaying a day on one shard at 1 million events a second is 864 s; a snapshot every 5 minutes makes the worst case 3 s.
- **2PC holds locks for round trips:** about 1 ms a transfer at best; by Little's law about 2,000 rows are locked at any moment at full rate, and any crash holds them far longer (section 9).

## 5. Step 3: the API
> **In one line:** a transfer call with an idempotency key, balance and history reads, all synchronous to the user, plus internal events.
>
> **Picture:** the counter window and the back office's pneumatic tubes.

- `POST /v1/transfers` with header `Idempotency-Key: 7f3c…` and body `{"from": "w_123", "to": "w_456", "amount": "10.00", "currency": "INR", "note": "lunch"}` → `201 {"transferId": "t_9a1", "status": "completed", "balance": "90.00"}`; a retry with the same key returns the same answer; `409` if the key was used with a different body; `422 insufficient_funds`.
- `GET /v1/wallets/{id}/balance` → `{"available": "90.00", "frozen": "0.00", "asOf": "…"}`.
- `GET /v1/wallets/{id}/transactions?cursor=…` → pages of history.
- **Amounts are decimal strings or integer minor units** (paise, cents), never floating point (backend Day 42).
- **Internal events:** `TransferCompleted{id, from, to, amount, ts}` on a log for history, notifications, analytics and reconciliation.

## 6. Step 4: the data model
> **In one line:** wallets with balances (or a log of events and a projection), transfers with their state, idempotency keys, all keyed by wallet id so that a wallet's rows live on one shard.
>
> **Picture:** each branch's cash book, its daybook and its stack of receipts.

- **`wallet(id, owner_id, currency, available, frozen, version)`** sharded by `id`; `version` for optimistic concurrency.
- **`entry(wallet_id, transfer_id, amount, ts)`** with `amount` negative for a debit; on the wallet's shard; the sum of a wallet's entries equals its balance (a check you can run).
- **`transfer(id, from, to, amount, state, created_at)`** where `state` is `tried | confirmed | cancelled` (TC/C) or the saga step; stored by the coordinator, so it can continue after a crash.
- **`idempotency(key, request_hash, response, created_at)`** stored **in the same transaction** as the entry on the debit shard; expires after a day or more.
- **Event-sourced version:** per shard, an append-only log of events (Kafka partition or a Raft log), a projection `wallet → balance` in memory, snapshots every few minutes to object storage.

## 7. Step 5: the high-level design
> **In one line:** an API layer checks the idempotency key and hands the transfer to a coordinator; wallets live on shards that apply local transactions; the coordinator drives a TC/C or saga protocol across the two shards and logs every step so it can resume after a crash.
>
> **Picture:** the counter clerk writes the slip, the courier office records each leg of the journey in its book, and each branch only ever changes its own cash box.

```text
 client ──► API (auth, limits, Idempotency-Key) ──► transfer coordinator (state in its own log/DB)
                                                     │ 1. try:     shard(A): available -= 10, frozen += 10   (local txn)
                                                     │ 2. log "tried"
                                                     │ 3. confirm: shard(A): frozen -= 10                    (local txn)
                                                     │             shard(B): available += 10                 (local txn)
                                                     │ 4. log "confirmed" ──► TransferCompleted on the event log
 shards: [wallets 0..] [wallets ..] ... each a state machine replicated with Raft, or a SQL primary + replicas
```

1. **Same shard:** if A and B hash to the same shard, one local transaction does it: conditional debit, credit, entries, idempotency row.
2. **Different shards:** the coordinator records the transfer, then *try* on A (freeze the money with a conditional update), records "tried", then *confirm* on A and B. If B refuses (closed, limit), *cancel* on A unfreezes.
3. **Crash recovery:** the coordinator's log says where every transfer stopped; on restart it retries confirm or cancel. Each operation is idempotent (keyed by transfer id), so repeating one is safe.
4. **Reads:** balances from the shard (strongly consistent) or from a replica with a version for "at least as fresh as my last write".
5. **History and analytics:** consumers of `TransferCompleted` build history pages, notifications and reconciliation reports.

- **Why not 2PC:** it works and conserves money, but a crashed coordinator leaves prepared rows locked until it comes back (section 9); TC/C keeps only the money frozen, and the rest of the wallet stays usable.
- **Why not "debit, then credit, and hope":** a crash between the two loses money for good (section 9).

## 8. Deep dive: transfers on one database
> **In one line:** never read a balance, check it in the application and write it back; use a conditional update or lock both rows in a fixed order.
>
> **Picture:** two clerks both look at the same cash box showing 60, both hand out 50, and both write "10" in the book.

```java
import java.util.*;

public class WalletSim {
    // ================= A. concurrent transfers on one database, interleaved step by step =================
    static final int NA = 100, START = 100, REQ = 20_000, WORKERS = 8;
    static long[] bal; static int[] lockOwner;

    /** Returns {completed, rejected, money created, lost updates, deadlocks, blocked steps, max in flight}. */
    static long[] partA(int strategy) {
        Random r = new Random(88);
        int[][] req = new int[REQ][];
        for (int i = 0; i < REQ; i++) { int f = r.nextInt(NA), t = r.nextInt(NA - 1); if (t >= f) t++; req[i] = new int[]{f, t, 1 + r.nextInt(50)}; }
        bal = new long[NA]; Arrays.fill(bal, START); lockOwner = new int[NA]; Arrays.fill(lockOwner, -1);
        int next = 0; int[] cur = new int[WORKERS], step = new int[WORKERS]; long[] rf = new long[WORKERS], rt = new long[WORKERS];
        Arrays.fill(cur, -1); long done = 0, rejected = 0, deadlocks = 0, blocked = 0, inFlight = 0, maxFlight = 0, lostUpd = 0;
        Random sched = new Random(8888);
        while (true) {
            for (int w = 0; w < WORKERS; w++) if (cur[w] < 0 && next < REQ) { cur[w] = next++; step[w] = 0; }
            boolean any = false; for (int w = 0; w < WORKERS; w++) if (cur[w] >= 0) any = true;
            if (!any) break;
            int w; do w = sched.nextInt(WORKERS); while (cur[w] < 0);
            int f = req[cur[w]][0], t = req[cur[w]][1], a = req[cur[w]][2]; boolean finished = false;
            switch (strategy) {
                case 0 -> {                                         // read, read, check, write, write: no locks, no transaction
                    switch (step[w]++) {
                        case 0 -> rf[w] = bal[f];
                        case 1 -> rt[w] = bal[t];
                        case 2 -> { if (rf[w] < a) { rejected++; finished = true; } }
                        case 3 -> { if (bal[f] != rf[w]) lostUpd++; bal[f] = rf[w] - a; }   // someone changed it since we read it: their change is lost
                        default -> { if (bal[t] != rt[w]) lostUpd++; bal[t] = rt[w] + a; done++; finished = true; }
                    }
                }
                case 1 -> {                                         // UPDATE .. SET bal = bal - a WHERE id = f AND bal >= a; then credit
                    if (step[w]++ == 0) { if (bal[f] >= a) { bal[f] -= a; inFlight += a; maxFlight = Math.max(maxFlight, inFlight); } else { rejected++; finished = true; } }
                    else { bal[t] += a; inFlight -= a; done++; finished = true; }
                }
                default -> {                                        // a transaction locking both rows: in id order (2) or from-then-to (3)
                    int first = strategy == 2 ? Math.min(f, t) : f, second = strategy == 2 ? Math.max(f, t) : t;
                    int s = step[w];
                    if (s == 0 || s == 1) {
                        int acc = s == 0 ? first : second;
                        if (lockOwner[acc] < 0) { lockOwner[acc] = w; step[w]++; }
                        else {
                            blocked++;
                            if (strategy == 3 && cycle(w, acc, req, cur, step)) {   // deadlock: abort this one and retry it
                                deadlocks++; if (lockOwner[first] == w) lockOwner[first] = -1; step[w] = 0;
                            }
                        }
                    } else {
                        if (bal[f] >= a) { bal[f] -= a; bal[t] += a; done++; } else rejected++;
                        lockOwner[first] = -1; lockOwner[second] = -1; finished = true;
                    }
                }
            }
            if (finished) cur[w] = -1;
        }
        long sum = 0; for (long b : bal) sum += b;
        return new long[]{done, rejected, sum - (long) NA * START, lostUpd, deadlocks, blocked, maxFlight};
    }
    /** Does worker w, waiting for account acc, close a cycle of workers waiting for each other? */
    static boolean cycle(int w, int acc, int[][] req, int[] cur, int[] step) {
        int holder = lockOwner[acc];
        for (int hops = 0; hops < WORKERS && holder >= 0; hops++) {
            if (holder == w) return true;
            if (cur[holder] < 0 || step[holder] != 1) return false;    // the holder isn't waiting for its second lock
            holder = lockOwner[req[cur[holder]][1]];
        }
        return false;
    }

    // ================= B. cross-shard transfers when processes crash =================
    static final double CRASH = 0.002, BUSINESS_FAIL = 0.01; static final int STEP_MS = 1, RECOVER_MS = 30_000;
    /** Returns {completed, aborted or compensated, money lost, money-unavailable ms, lock ms, transfers stalled 30 s or more}. */
    static long[] partB(int protocol) {
        Random r = new Random(881);                                 // the same transfers, crashes and refusals for every protocol
        int N = 100_000; long done = 0, undone = 0, lost = 0, unavailableMs = 0, lockMs = 0, stalled = 0;
        for (int i = 0; i < N; i++) {
            long amt = 1 + r.nextInt(100); boolean bizFail = r.nextDouble() < BUSINESS_FAIL;
            int steps = switch (protocol) { case 0 -> 2; case 1 -> 5; case 2 -> 4; default -> 3; };
            long[] crashAt = new long[5]; boolean anyCrash = false;          // always draw 5, so every protocol sees the same transfers
            for (int s = 0; s < 5; s++) if (r.nextDouble() < CRASH) { crashAt[s] = RECOVER_MS; if (s < steps) anyCrash = true; }
            long t = 0;                                             // time since the first step
            switch (protocol) {
                case 0 -> {                                         // debit shard A, then credit shard B, nothing remembered
                    t += STEP_MS;
                    if (crashAt[0] > 0) { lost += amt; continue; }  // the app died between the two writes: the money is gone
                    if (bizFail) { undone++; lost += amt; continue; } // credit refused and nobody refunds
                    t += STEP_MS; done++; unavailableMs += STEP_MS;   // 1 ms between the writes
                }
                case 1 -> {                                         // 2PC: prepare A, prepare B, log decision, commit A, commit B
                    t += STEP_MS + crashAt[0];                      // prepare A: A's row is locked from time 0
                    long bLockedAt = t; t += STEP_MS + crashAt[1];  // prepare B: B votes yes (row locked) or no (refused)
                    t += STEP_MS + crashAt[2];                      // decision logged; until then a crash leaves A (and B) in doubt
                    t += STEP_MS + crashAt[3]; long lockA = t;      // commit (or abort) A: A's lock released
                    if (bizFail) lockMs += lockA;                   // B voted no and never locked; no commit B step
                    else { t += STEP_MS + crashAt[4]; lockMs += lockA + (t - bLockedAt); }
                    if (bizFail) undone++; else done++;
                    unavailableMs += t;                             // nobody can use the money while it is locked
                }
                case 2 -> {                                         // TC/C: try (freeze on A), log, confirm A (remove frozen), confirm B (add)
                    t += STEP_MS + crashAt[0] + crashAt[1] + crashAt[2] + STEP_MS * 2;
                    if (bizFail) { undone++; t += STEP_MS; } else { t += crashAt[3] + STEP_MS; done++; }
                    unavailableMs += t;                             // frozen, not locked: other transfers on A still run
                }
                default -> {                                        // saga: debit A (committed), credit B; refund A if B refuses
                    t += STEP_MS + crashAt[0] + crashAt[1] + STEP_MS;
                    if (bizFail) { undone++; t += crashAt[2] + STEP_MS; } else done++;
                    unavailableMs += t;                             // in flight: debited, not yet credited (or refunded)
                }
            }
            if (anyCrash && t >= RECOVER_MS) stalled++;
        }
        return new long[]{done, undone, lost, unavailableMs, lockMs, stalled};
    }

    // ================= C. event sourcing: replay, snapshots, commands vs events =================
    static void partC() {
        int ACC = 10_000, CMDS = 1_000_000; Random r = new Random(8);
        int[][] cmd = new int[CMDS][];
        for (int i = 0; i < CMDS; i++) { int f = r.nextInt(ACC), t = r.nextInt(ACC - 1); if (t >= f) t++; cmd[i] = new int[]{f, t, 1 + r.nextInt(400)}; }
        long[] live = new long[ACC]; Arrays.fill(live, 1000); List<int[]> events = new ArrayList<>();
        for (int[] c : cmd) if (live[c[0]] >= c[2]) { live[c[0]] -= c[2]; live[c[1]] += c[2]; events.add(c); }   // rule v1: no overdraft
        long[] replay = new long[ACC]; Arrays.fill(replay, 1000);
        for (int[] e : events) { replay[e[0]] -= e[2]; replay[e[1]] += e[2]; }   // events are facts: apply, never re-check
        System.out.printf("commands %,d, accepted as events %,d (%.1f%%), rejected %,d; replaying all events gives the live state: %b%n",
            CMDS, events.size(), 100.0 * events.size() / CMDS, CMDS - events.size(), Arrays.equals(live, replay));
        int E = events.size(); Random crash = new Random(80);
        int[] points = new int[100]; for (int i = 0; i < 100; i++) points[i] = 1 + crash.nextInt(E);
        System.out.printf("%-32s %18s %18s%n", "recovery at 100 random crash points", "events replayed: mean", "max");
        for (int every : new int[]{0, 100_000, 10_000}) {
            long sum = 0, max = 0;
            for (int p : points) { long n = every == 0 ? p : p % every; sum += n; max = Math.max(max, n); }
            System.out.printf("%-32s %,22.1f %,18d%n", every == 0 ? "no snapshots" : String.format("snapshot every %,d", every), sum / 100.0, max);
        }
        long[] v2 = new long[ACC]; Arrays.fill(v2, 1000); int changed = 0, pos = 0;
        for (int[] c : cmd) {                                       // rule v2: overdraft up to 50 allowed, replayed over the old commands
            boolean v1Accepted = pos < E && events.get(pos) == c; if (v1Accepted) pos++;
            boolean ok = v2[c[0]] + 50 >= c[2]; if (ok != v1Accepted) changed++;
            if (ok) { v2[c[0]] -= c[2]; v2[c[1]] += c[2]; }
        }
        int diff = 0; for (int i = 0; i < ACC; i++) if (v2[i] != live[i]) diff++;
        System.out.printf("after changing the rule to allow a 50 overdraft: replaying COMMANDS changes %,d decisions and %,d of %,d balances; replaying EVENTS changes 0%n", changed, diff, ACC);
    }

    // ================= D. retries and hot accounts =================
    static void partD() {
        Random r = new Random(888); int N = 200_000; double LOSE = 0.02, CRASH_BETWEEN = 0.001;
        long dup0 = 0, dup1 = 0, dup2 = 0, retries = 0, never = 0;
        for (int i = 0; i < N; i++) {
            boolean keyStored1 = false, keyStored2 = false; int applied0 = 0, applied1 = 0, applied2 = 0;
            for (int attempt = 0; attempt < 3; attempt++) {
                boolean reqLost = r.nextDouble() < LOSE, respLost = r.nextDouble() < LOSE, crash = r.nextDouble() < CRASH_BETWEEN;
                if (attempt > 0) retries++;
                if (!reqLost) {
                    applied0++;                                     // no key: every attempt that arrives moves money
                    if (!keyStored1) { applied1++; keyStored1 = true; }               // key in the same transaction as the update
                    if (!keyStored2) { applied2++; if (!crash) keyStored2 = true; }   // key saved after the update: a crash in between forgets it
                }
                if (!reqLost && !respLost) break;                   // the client got an answer
            }
            dup0 += Math.max(0, applied0 - 1); dup1 += Math.max(0, applied1 - 1); dup2 += Math.max(0, applied2 - 1); if (applied1 == 0) never++;
        }
        System.out.printf("%,d transfers, 2%% of requests and 2%% of responses lost, up to 3 attempts: %,d retries, %,d never arrived%n", N, retries, never);
        System.out.printf("%-48s %,10d duplicates%n", "no idempotency key", dup0);
        System.out.printf("%-48s %,10d duplicates%n", "key saved in the same transaction as the update", dup1);
        System.out.printf("%-48s %,10d duplicates%n", "key saved after the update (0.1% crash between)", dup2);
        int SH = 100, T = 1_000_000; long merchant = 7_777_777L;
        for (int split : new int[]{1, 16, 64}) {
            long[] load = new long[SH]; Random h = new Random(8);
            for (int i = 0; i < T; i++) {
                long from = h.nextInt(100_000_000), to = h.nextDouble() < 0.05 ? merchant * 1000 + h.nextInt(split) : h.nextInt(100_000_000);
                load[shard(from, SH)]++; load[shard(to, SH)]++;
            }
            long max = Arrays.stream(load).max().getAsLong(); double mean = 2.0 * T / SH;
            System.out.printf("merchant gets 5%% of transfers, %2d sub-account%s: busiest shard %.2f x the mean%n", split, split == 1 ? " " : "s", max / mean);
        }
    }
    static int shard(long id, int n) { long z = id * 0x9E3779B97F4A7C15L; z ^= z >>> 31; z *= 0xBF58476D1CE4E5B9L; z ^= z >>> 29; return (int) Math.floorMod(z, (long) n); }

    public static void main(String[] args) {
        System.out.println("== A. 20,000 transfers by 8 workers interleaved step by step (100 accounts of 100) ==");
        String[] an = {"read, check, write (no locks)", "conditional debit, then credit", "lock both rows in id order", "lock from-row then to-row"};
        System.out.printf("%-32s %9s %8s %8s %8s %9s %8s%n", "strategy", "completed", "rejected", "money+", "lost upd", "deadlocks", "waits");
        for (int s = 0; s < 4; s++) { long[] x = partA(s); System.out.printf("%-32s %,9d %,8d %,8d %,8d %,9d %,8d%s%n", an[s], x[0], x[1], x[2], x[3], x[4], x[5], s == 1 ? "   (up to " + x[6] + " in flight between the two steps)" : ""); }

        System.out.println("\n== B. 100,000 cross-shard transfers; 0.2% chance a step's process crashes (30 s to recover); 1% refused by B ==");
        String[] bn = {"two plain writes", "two-phase commit", "TC/C (try, confirm, cancel)", "saga with refund"};
        System.out.printf("%-28s %9s %9s %10s %16s %14s %9s%n", "protocol", "completed", "undone", "money lost", "unavailable s", "row locks s", "stalled");
        for (int p = 0; p < 4; p++) { long[] x = partB(p); System.out.printf("%-28s %,9d %,9d %,10d %,16.1f %,14.1f %,9d%n", bn[p], x[0], x[1], x[2], x[3] / 1000.0, x[4] / 1000.0, x[5]); }

        System.out.println("\n== C. Event sourcing: 1,000,000 transfer commands on 10,000 accounts of 1,000 ==");
        partC();
        System.out.println("\n== D. Retries and hot accounts ==");
        partD();
    }
}
```

Real output (JDK 21):

```text
== A. 20,000 transfers by 8 workers interleaved step by step (100 accounts of 100) ==
strategy                         completed rejected   money+ lost upd deadlocks    waits
read, check, write (no locks)       16,309    3,691    3,064    2,351         0        0
conditional debit, then credit      15,665    4,335        0        0         0        0   (up to 282 in flight between the two steps)
lock both rows in id order          15,656    4,344        0        0         0    7,213
lock from-row then to-row           15,628    4,372        0        0        10    6,749

== B. 100,000 cross-shard transfers; 0.2% chance a step's process crashes (30 s to recover); 1% refused by B ==
protocol                     completed    undone money lost    unavailable s    row locks s   stalled
two plain writes                98,787     1,028     59,489             98.8            0.0         0
two-phase commit                98,969     1,031          0         30,289.0       48,105.9       988
TC/C (try, confirm, cancel)     98,969     1,031          0         23,710.0            0.0       773
saga with refund                98,969     1,031          0         11,751.0            0.0       385

== C. Event sourcing: 1,000,000 transfer commands on 10,000 accounts of 1,000 ==
commands 1,000,000, accepted as events 840,302 (84.0%), rejected 159,698; replaying all events gives the live state: true
recovery at 100 random crash points events replayed: mean                max
no snapshots                                  419,699.8            839,881
snapshot every 100,000                         49,699.8             98,564
snapshot every 10,000                           4,899.8              9,948
after changing the rule to allow a 50 overdraft: replaying COMMANDS changes 69,581 decisions and 9,982 of 10,000 balances; replaying EVENTS changes 0

== D. Retries and hot accounts ==
200,000 transfers, 2% of requests and 2% of responses lost, up to 3 attempts: 8,256 retries, 1 never arrived
no idempotency key                                    4,119 duplicates
key saved in the same transaction as the update           0 duplicates
key saved after the update (0.1% crash between)           4 duplicates
merchant gets 5% of transfers,  1 sub-account : busiest shard 3.51 x the mean
merchant gets 5% of transfers, 16 sub-accounts: busiest shard 1.28 x the mean
merchant gets 5% of transfers, 64 sub-accounts: busiest shard 1.10 x the mean
```

- **Read, check, write without locks** created 3,064 units of money in 20,000 transfers: 2,351 lost updates, where a worker wrote a balance computed from a value another worker had already changed. Notice it also "completed" more transfers (16,309 against about 15,650): it spent money that didn't exist.
- **A conditional debit, then a credit** created nothing and had no waits: the `WHERE balance >= amount` check and the write are one statement. Between the two statements up to 282 units were "in flight" (debited, not yet credited); inside one database transaction nobody else would see that, but as two separate statements a reader could.
- **Locking both rows in id order** conserved money with 7,213 waits and no deadlocks: every worker takes the lower id first, so no cycle can form.
- **Locking the from-row then the to-row** conserved money too but deadlocked 10 times (A→B and B→A at once); each was broken by aborting one transfer and retrying it. Databases detect this and kill one transaction; the application must retry.
- **In SQL:** `BEGIN; UPDATE wallet SET available = available - 10 WHERE id = 'A' AND available >= 10; -- 1 row? UPDATE wallet SET available = available + 10 WHERE id = 'B'; INSERT entries…; INSERT idempotency…; COMMIT;` with the two updates ordered by wallet id.

## 9. Deep dive: transfers across two shards
> **In one line:** two plain writes lose money when something crashes between them; 2PC never loses money but holds locks through crashes; TC/C and sagas never lose money and hold no locks, at the price of visible intermediate states and compensation logic.
>
> **Picture:** the courier either carries a sealed envelope that both branches must sign for (2PC), or puts the money in a "reserved" tray first and logs every leg (TC/C), or hands it over and has a refund ready if the other branch refuses (saga).

- **Two plain writes** (the output's part B): 185 transfers crashed between the debit and the credit and 1,028 were refused by B with nobody refunding A: 59,489 units lost. This is what a naive microservice call chain does.
- **2PC:** 0 lost. But 988 transfers stalled for 30 s or more, and row locks were held for 48,106 s in total: while a coordinator is down, its prepared participants can't commit or abort on their own, and every other transfer touching those wallets waits. At 1 million transfers a second over 100 million wallets, an ordinary wallet sees a transfer every 50 s, so a 30 s stall blocks about 0.6 others; a merchant receiving 1,000 a second would block 30,000.
- **TC/C:** 0 lost, no row locks. While a transfer is between *try* and *confirm*, the amount is **frozen**: unusable for the sender but the rest of the balance works. Money was unusable for 23,710 s in total, almost all of it in the 773 stalled transfers.
- **Saga with refund:** 0 lost, no locks, 11,751 s unusable (debited, not yet credited) because it has fewer steps. The cost is semantic: between the debit and the credit, A's money is gone and B doesn't have it yet; a refund is a new visible entry, not an undo. Sagas suit flows where that is acceptable (and the steps can't be reserved).
- **TC/C vs saga:** TC/C reserves first, so cancelling is an unfreeze nobody else could have spent; a saga commits the debit first, so its compensation is a real refund, and the order of steps matters (debit first, never credit first: a credit that must be clawed back might already be spent).
- **The coordinator's log is what makes recovery possible:** every protocol except the first records each step durably before moving on, and every participant operation is idempotent by transfer id, so "repeat the last step" is always safe.

## 10. Deep dive: event sourcing and replay
> **In one line:** store validated facts in an append-only log, rebuild balances by replaying them, snapshot to bound recovery, and never replay commands.
>
> **Picture:** the daybook is the truth; the cash book is a summary anyone can redo from the daybook.

- **Replay is exact:** 840,302 accepted transfers replayed onto starting balances gave exactly the live balances: events are applied without re-checking.
- **Snapshots bound recovery:** with no snapshots, a crash at a random point meant replaying 419,699.8 events on average (up to 839,881); a snapshot every 100,000 cut that to 49,699.8 (max 98,564), every 10,000 to 4,899.8 (max 9,948). Recovery time = events since the last snapshot ÷ replay speed.
- **Why events, not commands:** when the overdraft rule changed from 0 to 50, replaying the old *commands* under the new rule changed 69,581 accept/reject decisions and 9,982 of 10,000 final balances; replaying *events* changed nothing. History must not change because the code changed.
- **Determinism:** the state machine must be a pure function of the events (no clock reads, no random, no external calls inside `apply`); then any replica that applies the same log reaches the same state, which is how Raft-replicated shards and audits work.
- **Reproducibility:** "what was A's balance at 10:32 yesterday?" is a replay up to that log position. Auditors love it.
- **The command path:** a shard reads a command, validates it against the current state, appends the event (replicated, durable), applies it, then answers. One thread per shard can do this in order without locks (section 12), with batching for the durable append.

## 11. Deep dive: retries, idempotency and hot accounts
> **In one line:** clients will retry, so every transfer carries a key stored atomically with its effect; and a wallet that receives a big share of transfers must be split.
>
> **Picture:** a receipt number on every slip, and a big shop with several tills instead of one.

- **Retries happen:** with 2% of requests and 2% of responses lost and up to 3 attempts, 200,000 transfers needed 8,256 retries.
- **No idempotency key:** 4,119 duplicates, each one a double payment. A lost *response* is the dangerous case: the server did the transfer, the client doesn't know.
- **Key in the same transaction as the money:** 0 duplicates; the retry finds the key and returns the stored response.
- **Key saved after the money, separately:** 4 duplicates, from the 0.1% of attempts where the process crashed between the two writes. Rare, but money; the key must commit with the effect.
- **Key scope:** per client and per endpoint; store a hash of the request so a reused key with a different body gets `409`.
- **Hot account:** a merchant receiving 5% of all transfers made its shard 3.51 times as busy as the average; every one of those credits serialises on one row or one shard thread.
- **Split it:** 16 sub-accounts (credits spread at random, each sub-account hashed to its own shard) brought the busiest shard to 1.28 times the average, 64 to 1.10. The merchant's balance is the sum of its sub-accounts; payouts sweep them periodically. Credits are easy to spread; debits from a split account need a sub-account with enough money, so hot *payers* are handled with batching instead.

## 12. Deep dive: how fast can one shard apply transfers, timed
> **In one line:** on 8 threads in memory, one global lock did 5.1–12.3 million transfers a second, two row locks 23.3–52.8, a CAS debit then credit 74.4–142.3, and 8 single-writer shards with only local transfers 332.6–470.0; one thread replaying a log did 336.8–372.3.
>
> **Picture:** one clerk for the whole bank, one per cash box, or one per branch with nobody else allowed in.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class WalletBench {
    static final int ACC = 100_000, THREADS = 8, MS = 300; static final long START = 1_000;
    interface Transfer { void apply(int from, int to, long amt); }

    static long[] bal; static final Object GLOBAL = new Object(); static ReentrantLock[] locks; static AtomicLongArray abal;

    /** THREADS threads do random transfers for MS ms; returns million transfers a second; checks no money was made or lost. */
    static double run(String name, Transfer tr, boolean atomic, boolean shardLocal) throws Exception {
        bal = new long[ACC]; Arrays.fill(bal, START); abal = new AtomicLongArray(ACC); for (int i = 0; i < ACC; i++) abal.set(i, START);
        LongAdder ops = new LongAdder(); AtomicBoolean stop = new AtomicBoolean(); CountDownLatch go = new CountDownLatch(1); Thread[] ts = new Thread[THREADS];
        for (int k = 0; k < THREADS; k++) {
            final int me = k;
            ts[k] = new Thread(() -> {
                ThreadLocalRandom r = ThreadLocalRandom.current(); long n = 0; int per = ACC / THREADS;
                try { go.await(); } catch (InterruptedException e) { }
                while (!stop.get()) {
                    for (int j = 0; j < 256; j++) {
                        int f, t;
                        if (shardLocal) { f = me * per + r.nextInt(per); t = me * per + r.nextInt(per - 1); if (t >= f) t++; }   // both accounts in my shard
                        else { f = r.nextInt(ACC); t = r.nextInt(ACC - 1); if (t >= f) t++; }
                        tr.apply(f, t, 1 + r.nextInt(50));
                    }
                    n += 256;
                }
                ops.add(n);
            });
            ts[k].start();
        }
        long t0 = System.nanoTime(); go.countDown(); Thread.sleep(MS); stop.set(true); for (Thread t : ts) t.join();
        double secs = (System.nanoTime() - t0) / 1e9; long sum = 0, neg = 0;
        for (int i = 0; i < ACC; i++) { long b = atomic ? abal.get(i) : bal[i]; sum += b; if (b < 0) neg++; }
        if (sum != ACC * START || neg != 0) throw new AssertionError(name + " sum " + sum + " negative " + neg);
        return ops.sum() / secs / 1e6;
    }
    static void move(int f, int t, long a) { if (bal[f] >= a) { bal[f] -= a; bal[t] += a; } }

    public static void main(String[] args) throws Exception {
        locks = new ReentrantLock[ACC]; for (int i = 0; i < ACC; i++) locks[i] = new ReentrantLock();
        Transfer global = (f, t, a) -> { synchronized (GLOBAL) { move(f, t, a); } };
        Transfer perAccount = (f, t, a) -> {
            ReentrantLock x = locks[Math.min(f, t)], y = locks[Math.max(f, t)];   // always lock the lower id first: no deadlock
            x.lock(); try { y.lock(); try { move(f, t, a); } finally { y.unlock(); } } finally { x.unlock(); }
        };
        Transfer cas = (f, t, a) -> {
            while (true) { long b = abal.get(f); if (b < a) return; if (abal.compareAndSet(f, b, b - a)) break; }   // conditional debit
            abal.addAndGet(t, a);                                                    // then credit: in flight in between
        };
        Transfer local = (f, t, a) -> move(f, t, a);                                 // a single owner per shard: no lock at all
        String[] names = {"one global lock", "two row locks, lower id first", "CAS debit, then credit", "shard-local single writer"};
        Transfer[] trs = {global, perAccount, cas, local}; boolean[] atomic = {false, false, true, false}, sl = {false, false, false, true};
        for (int i = 0; i < 4; i++) run(names[i], trs[i], atomic[i], sl[i]);          // warm-up
        System.out.println(THREADS + " threads, " + String.format("%,d", ACC) + " accounts, " + MS + " ms each, " + Runtime.getRuntime().availableProcessors() + " CPUs; total money checked after every run");
        for (int i = 0; i < 4; i++) System.out.printf("%-34s %7.1f million transfers a second%n", names[i], run(names[i], trs[i], atomic[i], sl[i]));
        // one thread replaying a log of transfers into an array: how an event-sourced shard applies them
        int N = 20_000_000; int[] lf = new int[N], lt = new int[N]; int[] la = new int[N]; Random r = new Random(1);
        for (int i = 0; i < N; i++) { lf[i] = r.nextInt(ACC); int t = r.nextInt(ACC - 1); lt[i] = t >= lf[i] ? t + 1 : t; la[i] = 1 + r.nextInt(50); }
        double best = 0;
        for (int rep = 0; rep < 3; rep++) {
            bal = new long[ACC]; Arrays.fill(bal, START); long t0 = System.nanoTime();
            for (int i = 0; i < N; i++) move(lf[i], lt[i], la[i]);
            best = Math.max(best, N / ((System.nanoTime() - t0) / 1e9) / 1e6);
        }
        long sum = 0; for (long b : bal) sum += b; if (sum != ACC * START) throw new AssertionError();
        System.out.printf("%-34s %7.1f million transfers a second (best of 3 passes over 20,000,000)%n", "one thread applying a log", best);
    }
}
```

Real output (JDK 21):

```text
8 threads, 100,000 accounts, 300 ms each, 8 CPUs; total money checked after every run
one global lock                        5.1 million transfers a second
two row locks, lower id first         52.8 million transfers a second
CAS debit, then credit               142.3 million transfers a second
shard-local single writer            452.1 million transfers a second
one thread applying a log            363.8 million transfers a second (best of 3 passes over 20,000,000)
```

| Approach (million transfers a second, 7 runs) | Range |
|---|---|
| one global lock | 5.1–12.3 |
| two row locks, lower id first | 23.3–52.8 |
| CAS debit, then credit (no lock; money in flight between) | 74.4–142.3 |
| 8 shard-local single writers (both wallets in the thread's shard) | 332.6–470.0 |
| one thread applying a log | 336.8–372.3 |

- **Money was checked after every run:** the total stayed at 100,000,000 units and no balance went negative, in every approach.
- **Locks cost more than the work:** a transfer is two array updates (nanoseconds); the global lock serialises everything, and two `ReentrantLock`s a transfer add their own cost and contention.
- **CAS is faster but not atomic as a pair:** between the debit and the credit the money is in flight, as with a saga; fine inside a process if nobody reads the total mid-way, not a database answer.
- **One thread with no locks** applied 336.8–372.3 million a second: this is why event-sourced and LMAX-style designs put one thread per shard in front of the state. The bottleneck moves to the durable, replicated log append (batched, a few milliseconds a batch) and to cross-shard coordination, not to applying transfers.
- **8 shard-local threads were not always faster than one thread:** 332.6–470.0 against 336.8–372.3; in one of the earlier runs (t4) they were slower. The random-number generation and memory traffic of 8 threads on a shared box cap them, and the box had other work. The single-threaded number is the one that matters for sizing a shard.
- **The 100,000 changes a node in section 4 are far below these numbers** on purpose: real shards fsync and replicate every batch, validate, write entries and idempotency rows, and serve reads.

## 13. Failures
> **In one line:** every failure must end in "transfer done exactly once" or "transfer not done", never in between for long.
>
> **Picture:** the branch manager's emergency card.

| Failure | Effect | What the design does |
|---|---|---|
| Coordinator crashes after *try* | A's money frozen | on restart the log says "tried"; it confirms or cancels; frozen money waits, nothing is lost |
| Shard B down during *confirm* | B not credited yet | retry confirm with backoff (idempotent by transfer id); alert if it takes too long; A's side is already final |
| Client times out | doesn't know the result | retries with the same idempotency key and gets the stored answer |
| Duplicate message to a shard | could apply twice | operations keyed by transfer id; a second confirm is a no-op |
| Shard primary fails | writes stop on that shard | Raft or a synchronous replica elects a new leader with every committed event; seconds of unavailability for those wallets |
| Bug in the projection code | wrong balances | fix the code and rebuild the projection from the log; the events are untouched |
| Reconciliation mismatch | entries don't sum to balances, or the total moved | page a human; freeze affected wallets; replay to find the first bad event |
| Hot merchant shard overloaded | slow transfers for everyone on that shard | sub-accounts, or a dedicated shard, plus batching of credits |
| Region outage | the region's shards are down | replicas in another region with synchronous (or quorum) replication for the log; failover; never two active writers for one wallet |

## 14. Java built-ins used today, explained
> **In one line:** what the programs use, and what each does inside.
>
> **Picture:** the tools on the clerk's desk.

- **`long` balances in minor units:** integers can't drift; `Math.addExact` would throw on overflow in real code. `BigDecimal` (backend Day 42) for amounts with currency scale at the edges.
- **`Random(seed)`:** a 48-bit linear congruential generator; the same seed gives the same sequence, which is what makes `WalletSim` exact and repeatable.
- **`synchronized (GLOBAL)`:** a monitor; contended, it inflates and parks threads; one lock for all wallets serialises every transfer.
- **`ReentrantLock[]` locked lower id first:** AQS locks (backend Day 85); a total order on lock acquisition makes a wait-for cycle impossible.
- **`AtomicLongArray.compareAndSet(i, expect, update)`:** one CPU compare-and-swap on element i; the loop re-reads and retries if another thread changed it, which is the in-memory twin of `UPDATE … WHERE balance >= amount`.
- **`LongAdder`:** striped counters summed at the end; used to count transfers without a shared hot counter (backend Day 86).
- **`ThreadLocalRandom.current()`:** a per-thread generator with no shared state, so threads don't contend on the random numbers.
- **`CountDownLatch` and `AtomicBoolean`:** start all threads together and stop them together.
- **`Arrays.equals(long[], long[])`:** element-by-element comparison, used to prove replay equals the live state.
- **`Math.floorMod`:** a non-negative remainder for shard numbers even when the hash is negative.

## 15. Common mistakes
> **In one line:** most wallet bugs create or lose money in a window someone thought was too short to matter.
>
> **Picture:** the clerk who glances away for a second.

1. **Read the balance, check in code, write it back:** lost updates and double spends (section 8).
2. **Floating-point amounts:** 0.1 + 0.2 ≠ 0.3; use integer minor units or `BigDecimal`.
3. **Two independent writes across shards with no log:** a crash between them loses money (section 9).
4. **Credit first, debit second in a saga:** the credit can be spent before the debit fails.
5. **Idempotency key stored outside the transaction:** duplicates on crashes (section 11).
6. **Locking rows in request order:** deadlocks; always order by wallet id.
7. **Replaying commands instead of events after a code change:** history changes (section 10).
8. **Non-deterministic `apply`:** reading the clock or calling a service inside the state machine makes replicas disagree.
9. **2PC across services on the hot path:** locks held through coordinator failures block hot wallets.
10. **Deleting or editing entries to fix a mistake:** append a correcting entry; the history must stay explainable.
11. **One row for a merchant that receives a large share of payments:** a hot shard (section 11).
12. **Showing the frozen amount as available, or as gone:** show "available" and "pending" separately.

## 16. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.
>
> **Picture:** the auditor's list.

- [ ] Is every balance change a conditional update or under a lock, inside a transaction with its entries?
- [ ] Are locks always taken in wallet-id order?
- [ ] Cross-shard: which protocol, where is its log, and is every step idempotent by transfer id?
- [ ] What does the user see while a transfer is frozen or in flight?
- [ ] Is the idempotency key committed with the money, scoped per client, checked against the request hash, kept long enough?
- [ ] Are amounts integer minor units, with the currency stored?
- [ ] Is the state machine deterministic, and are events (not commands) what you replay?
- [ ] How often are snapshots taken, and what is the worst-case recovery time?
- [ ] What happens to a hot merchant or payroll account?
- [ ] Is there a reconciliation job that sums entries against balances and the total against top-ups minus withdrawals?
- [ ] How are corrections made (new entries, never edits)?
- [ ] What is replicated synchronously, and what is the failover story per shard?

## 17. Interview questions with answers
> **In one line:** short answers you can give out loud.
>
> **Picture:** the interviewer's favourite ten.

1. **How do you prevent double spending on one database?** A conditional update (`WHERE balance >= amount`, check the row count) or row locks in id order, inside one transaction with the credit and the entries.
2. **How do you transfer across shards?** A coordinator with a durable log drives TC/C: freeze on A, then confirm on A and credit B; cancel on refusal; every step idempotent; on a crash, continue from the log. 2PC also works but holds locks through coordinator failures.
3. **2PC vs saga vs TC/C?** 2PC: atomic and isolated, but blocking and lock-heavy. Saga: local commits plus compensations; intermediate states visible; compensation is a new action. TC/C: a saga whose first step reserves, so cancelling is an unfreeze and nobody can spend money that might come back.
4. **Why event sourcing for a wallet?** The log is an audit trail by construction, the state can be rebuilt or inspected at any point, replicas stay identical by applying the same log, and one thread can apply events very fast.
5. **What if the projection code has a bug?** Fix it and rebuild from the events; events are facts and stay as they are.
6. **How do you make retries safe?** An idempotency key from the client, stored in the same transaction as the effect, returning the stored result on repeats.
7. **How many shards for a million transfers a second?** It depends on the per-shard rate: 2,000,000 balance changes ÷ 100,000 a shard = 20 in-memory event-sourced shards; ÷ 1,000 = 2,000 database nodes. State is only about 10 GB.
8. **What about a merchant who gets 5% of payments?** Split it into sub-accounts on different shards for credits, sum them for the balance, sweep for payouts.
9. **How do you show the balance during a transfer?** Available and frozen (or pending) separately; the sender sees the money leave at *try*, the receiver sees it at *confirm*.
10. **How do you know the system is right?** Double entry (every transfer sums to zero), reconciliation jobs (entries vs balances, total vs top-ups minus withdrawals), and replays that must reproduce the balances.

## 18. Scenario-based questions
> **In one line:** real situations and what to do.
>
> **Picture:** the incident board.

1. **Finance reports that the sum of all balances grew by 3,000 overnight.** Money was created: look for read-check-write code paths or a retry without an idempotency key; replay the log to find the first transfer whose effect differs from its event; freeze, correct with compensating entries.
2. **A coordinator node was down for 10 minutes; users complain about "pending" money.** Expected with TC/C: on restart it finishes confirms and cancels from its log. Add a standby coordinator reading the same log, and alert on transfers stuck in "tried" for more than a minute.
3. **A big merchant's sale causes timeouts for unrelated wallets on the same shard.** Hot account: split the merchant into sub-accounts on several shards, or give it its own shard; batch credits.
4. **A client SDK retries on timeout without sending the same key.** Duplicates; require the key (reject requests without one), and make the SDK generate it once per user action.
5. **You need to change the overdraft rule.** Deploy it for new commands only; past events stay; never replay commands to "apply the new rule" to history.
6. **An auditor asks for every balance at the end of last quarter.** Replay the log up to the last event of the quarter (or start from the nearest snapshot before it) into a fresh projection.
7. **A shard's leader fails mid-batch.** Raft elects a leader with every committed event; uncommitted ones were never acknowledged, so clients retry with their keys.
8. **The team proposes 2PC through the database's XA support across all shards.** Point at the lock time and blocking during coordinator failures (section 9), and at the hot-account effect; prefer TC/C with idempotent steps.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 88 practice problems](day-88-practice-problems.md): estimates A1–A3, design questions B1–B3 with model answers, and Java problems C1–C6 (conditional debits, lock ordering, TC/C state machine, idempotency, snapshot replay, sub-account routing), checked against Python with planted bugs.
- **Quick revision:**
  - 1M transfers/s = 2M changes; nodes = 2M ÷ per-node rate; 99% cross-shard at 100 shards.
  - One database: conditional update or locks in id order; never read-check-write.
  - Cross-shard: TC/C with a coordinator log and idempotent steps; 2PC blocks; plain writes lose money.
  - Event sourcing: events are facts, replay them, never commands; snapshots bound recovery; deterministic apply.
  - Idempotency key committed with the money. Hot accounts: sub-accounts.
  - Here: read-check-write created 3,064; plain writes lost 59,489; 2PC locked rows 48,106 s; one thread applied 336.8–372.3 million transfers a second.
