# Day 60: Design ARIES-Style Crash Recovery (a steal/no-force buffer pool, the WAL rule, LSNs on every page, a dirty page table and a transaction table, fuzzy checkpoints, the three passes analysis, redo and undo, compensation log records so a crash during recovery undoes nothing twice, a model on 2,000 random workloads with 9,087 crashes, 8 mutants, and 8 real threads appending to one log three ways)

**Goal:**
- Design the recovery manager of a database that lets dirty pages of **uncommitted** transactions reach the disk (steal) and doesn't write pages at commit (no-force), as in an LLD round: what goes in each log record, what each page must remember, what a checkpoint holds, and the three passes that bring the database back after a crash, including a crash in the middle of recovery.
- Know what interviewers probe: why steal needs undo and no-force needs redo; the WAL rule and when the log must be forced; what pageLSN, recLSN and the dirty page table are for; why redo **repeats history** (losers too) before undo; why undo writes **CLRs** and where `undoNext` points; what a fuzzy checkpoint saves; and why a COMMIT without an END is still a winner.
- Ready for: "How does a database recover after a crash?", "Explain ARIES", "Steal/no-force: why?", "What is a CLR?", "What happens if the system crashes during recovery?", "What does a checkpoint buy you?".

**Run:** `java Aries.java` on JDK 21 (about 0.9 s). The timed part needs both files: `javac Aries.java AriesRace.java && java AriesRace` (about 6 s; its numbers change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. The "disk" is two arrays in memory and a crash is a method call that throws away the buffer pool and the unflushed end of the log; nothing was written to a real disk.
- `Aries` printed the same output on 6 runs (md5 `3dddf484`), and the pasted output is a 7th. Its 12 tests passed, all 8 planted bugs (mutants) were killed, and the real design failed 0 of 2,000 random workloads. Each workload has 1 to 4 pages and 20 to 60 random steps (begin, write, commit, abort, flush a page, checkpoint, crash), with up to 3 transactions at a time holding page locks until they end. After every crash it recovers (4 times in 10 the first recovery is limited to 0 to 3 undo steps and, if that cuts it short, crashes again before a full one; pages are flushed at random during undo) and checks every page against a **model** kept outside the database: the sum of the deltas of committed transactions only. It also checks the WAL rule after every step (no page on disk has a pageLSN beyond the flushed log), that no transaction is left active, and, at the end, that recovering a second time changes nothing and writes no new CLR.
- `AriesRace` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:** a page holds one integer and every update adds a delta to it, so redo adds and undo subtracts (redoing an update twice would be visible, which is what makes the pageLSN check testable). The checkpoint is one record (ARIES writes a begin and an end record around a fuzzy checkpoint, as I know it). Page locks are kept by the workload, not by the database (Day 57 is the lock manager). The buffer pool has no size limit; pages are written by explicit flush steps. The database is single-threaded; only `AriesRace` uses threads.
- **Things I changed after a run:**
  - My first version did not checkpoint at the end of recovery, and the real design failed 637 of 2,000 workloads. Every page value was right; what failed was my check that a second recovery writes no new CLR. Recovery's own CLRs and ENDs were still in the unflushed log, so the crash right after recovery threw them away and the next recovery did the same work again. That is still correct (it repeats history and undoes again), but it is wasted work and can go on for ever if crashes keep coming. Recovery now ends with a checkpoint, which forces the log; the real design then failed 0.
  - That change broke my test 9, which expected the last record to be an END; it is now a CKPT, so the test looks for T1's END anywhere in the log. I also guarded the test against an empty log: under the `CommitNoForce` mutant nothing was ever flushed, the log was empty after the crash, and the test threw `IndexOutOfBoundsException`, which stopped the suite before tests 10 to 12.
  - My first `AriesRace` part B made 1,000,000 updates with checkpoints every 100,000 and 10,000, so the last checkpoint fell exactly at the crash and analysis read 12 records in both cases, which showed nothing. It now makes 1,055,000 updates. It also counted the records to scan after recovery had appended its own; it now counts before.
  - To name which tests kill each mutant (section 6), I ran a throwaway copy of `Aries` once with every failing test printed; that copy was deleted.
- **What the runs showed:**
  - **The 2,000 random workloads exercised the hard cases:** 9,087 crashes, 239 recoveries that crashed in the middle of undo, 1,524 flushes of a page holding an uncommitted change (steal), 4,588 CLRs, 13,607 redo records applied and 19,918 skipped because the page already had them, 1,698 losers rolled back, and 1,701 committed transactions whose END record was lost in the crash.
  - **Each rule is needed:** every mutant failed at least 412 of the 2,000 workloads (skipping the pageLSN check: 1,303; undo without CLRs: 1,104; flushing a page before its log: 956).
  - **Appending to one log from 8 threads:** taking the LSN from an atomic counter and then appending under a separate lock put 342,530–505,728 records after a record with a higher LSN; one lock for both put 0 out of order; reserving a slot whose index is the LSN and filling it without a lock also gave 0 and was the fastest (114–188 ms against 441–634 and 472–575 ms), but its flusher found an unfilled slot 19,906–373,835 times and had to wait.
  - **Checkpoints bound recovery:** after 1,055,000 updates, analysis read 1,265,998 records without a checkpoint and 5,998 with one every 10,000 updates. Redo applied exactly 10,019 records in every case (the changes really missing from the disk), and recovery took 248,143–293,914 µs, 15,924–34,902 µs and 7,966–10,691 µs.
- Builds on low-level design [Day 52](day-52-write-ahead-log.md) (a redo-only WAL with snapshots; today adds undo, page LSNs and fuzzy checkpoints), [Day 56](day-56-buffer-pool-manager.md) (the buffer pool whose dirty pages are flushed here), [Day 57](day-57-lock-manager.md) (the locks that keep two active transactions off one page) and [Day 51](day-51-mvcc-key-value-store.md) (another answer to "where do old values live").

---

## 1. Words you need today
> **In one line:** the log says what happened, each page says how much of it it has, and recovery uses both to redo what was lost and undo what never committed.
>
> **Picture:** a shop's day book and its shelves after a power cut: the day book lists every sale and return in order; each shelf has a tag saying the last day-book line it reflects; at opening time you replay the lines the shelves missed and then reverse the sales that were never paid for.

- **Steal:** the buffer pool may write a page to disk while a transaction that changed it is still running. Good for memory; it means the disk can hold uncommitted changes, so recovery needs **undo**.
- **No-force:** commit doesn't write the changed pages, only the log. Good for commit latency; it means the disk can miss committed changes, so recovery needs **redo**.
- **WAL rule (write-ahead logging):** a page may be written only after the log records describing its changes are on disk; and a commit is acknowledged only after its COMMIT record is on disk.
- **LSN (log sequence number):** a record's position in the log. Here the LSN is the index, from 1. **flushedLSN:** the log is durable up to here.
- **pageLSN:** stored in each page: the LSN of the last record applied to it. If pageLSN ≥ a record's LSN, the page already has that change.
- **Transaction table (ATT):** for each active transaction, its **lastLSN**. Records of one transaction are chained backwards by **prevLSN**.
- **Dirty page table (DPT):** for each page that is changed in memory but not on disk, its **recLSN**: the LSN that first made it dirty. Redo never needs to look before the smallest recLSN.
- **CLR (compensation log record):** written for each undo step: "subtract 7 from p1". It is redo-only (never undone) and carries **undoNext**, the next record of that transaction still to undo, so undo resumes there after a crash.
- **Fuzzy checkpoint:** a record holding copies of the ATT and the DPT, written without stopping transactions or flushing pages. The **master record** points to the last one.
- **Winners and losers:** after a crash, transactions with a durable COMMIT are winners; all other transactions still active in the log are losers and are rolled back.
- **Repeating history:** redo reapplies every logged change not on disk, losers' included, so the database is exactly as it was at the crash before undo starts. ARIES is the IBM algorithm (Mohan and others, 1992) that combined these ideas, as I know it.

## 2. Requirements
> **In one line:** committed changes survive any crash, uncommitted ones vanish, and recovery itself may crash any number of times.
>
> **Picture:** the shop's rules for opening after a power cut.

**Functional:**
- `begin`, `write(tx, page, delta)`, `commit`, `abort` (runtime rollback), `flushPage`, `checkpoint`, `crash`, `recover`.
- **Durability:** after `commit` returns, its changes survive any later crash.
- **Atomicity:** after recovery, no change of an uncommitted or aborted transaction is left on any page.
- **Recovery is restartable:** a crash at any point of recovery, followed by another recovery, gives the same result, and no change is undone twice.
- **Steal and no-force** are allowed: any dirty page may be flushed at any time, and commit flushes no page.

**Non-functional:**
- Commit costs one log force, no page writes.
- Recovery work is bounded by checkpoints: analysis reads from the last checkpoint; redo starts at the smallest recLSN.
- Normal operation never waits for a checkpoint (fuzzy).

## 3. Entities and responsibilities
> **In one line:** records are immutable, pages carry their LSN, two tables track what's active and what's dirty, and one class runs the protocol.
>
> **Picture:** the day book, the shelf tags, the list of open tabs, the list of shelves that need restocking, and the manager who follows the rules.

- **`Rec`:** one log record: LSN, type (`UPD`, `CLR`, `COMMIT`, `ABORT`, `END`, `CKPT`), transaction, page, delta, prevLSN, undoNext, and for a checkpoint copies of the ATT and DPT.
- **`Db`:** the disk (`dval`, `dlsn`: each page's value and pageLSN), the buffer pool (`buf`: page → {value, pageLSN}), the `dpt` and `att`, the `log` with `flushed` and `master`. It implements the normal operations and `recover`. Its small hook methods (`walRule`, `forceAtCommit`, …) exist so that each mutant changes exactly one rule.
- **The model (`randomRun`):** generates the workload, keeps page locks and each transaction's pending deltas, and the committed value of every page. It never looks at the log.

## 4. The flow of recovery
> **In one line:** analysis finds who and what, redo repeats history, undo rolls back the losers newest-first with CLRs.
>
> **Picture:** reading the day book from the last stocktake to find open tabs and unstocked shelves, replaying every line the shelves missed, then reversing the unpaid sales from the latest back.

1. **Analysis:** start from the checkpoint's copies of the ATT and DPT (empty if there is none). Read every record after it: an `UPD`, `CLR`, `COMMIT` or `ABORT` sets the transaction's lastLSN; an `UPD` or `CLR` adds its page to the DPT if absent, with this LSN as recLSN; `END` removes the transaction. A transaction with a `COMMIT` but no `END` is a winner: write its END now.
2. **Redo:** from the smallest recLSN, for every `UPD` and `CLR`: skip it if its page isn't in the DPT, or its LSN is below the page's recLSN, or the page's pageLSN is already ≥ its LSN. Otherwise apply it and set pageLSN. Losers' records are redone too.
3. **Undo:** put every loser's lastLSN in a max-heap. Repeatedly take the largest: an `UPD` is undone and a CLR is written (`undoNext` = the update's prevLSN); a `CLR` just jumps to its `undoNext`; an `ABORT` or `COMMIT` moves to prevLSN. When a transaction's chain reaches 0, write its `END`.
4. **Finish:** take a checkpoint, which forces the log, so recovery's own records survive the next crash.

A runtime `abort` is step 3 for one transaction, while the system is running.

## 5. APIs
> **In one line:** a handful of methods, each with one rule inside.
>
> **Picture:** the buttons on the shop manager's desk.

```java
void    Db.begin(int tx)
void    Db.write(int tx, int page, long delta)  // log UPD, apply, set pageLSN, put page in DPT if absent
void    Db.flushPage(int page)                  // WAL rule: force the log to pageLSN, then write the page
long    Db.commit(int tx)                       // log COMMIT, force the log through it, log END; returns COMMIT's LSN
void    Db.abort(int tx)                        // log ABORT, undo the chain with CLRs, log END
void    Db.checkpoint()                         // CKPT with copies of ATT and DPT; force; master = its LSN
void    Db.crash()                              // lose the buffer pool, the tables and the unflushed log
boolean Db.recover(int undoLimit, Random fl)    // analysis, redo, undo; false = "crashed" after undoLimit undo steps
```

## 6. The key design decisions
> **In one line:** every decision below is guarded by a planted bug that the tests and the model catch.
>
> **Picture:** the shop's rules, each with an example of what breaks without it.

| Decision | Mutant that breaks it | Killed by tests | Random workloads failed (of 2,000) |
|---|---|---|---|
| Force the log to a page's pageLSN before writing the page (WAL rule) | `NoWalRule` | 2, 3, 8, 12 | 956 |
| Force the log through COMMIT before commit returns | `CommitNoForce` | 1, 4, 5, 6, 9 | 743 |
| Redo only if pageLSN < LSN | `RedoIgnoresPageLsn` | 2, 5, 8, 12 | 1,303 |
| Redo repeats history: losers' records too | `RedoWinnersOnly` | 6 | 685 |
| Every undo step is logged as a CLR with undoNext | `UndoWithoutClr` | 7, 8, 12 | 1,104 |
| A COMMIT without an END is a winner | `CommitWithoutEndLoses` | 1, 5, 6, 9 | 666 |
| recLSN is the **first** LSN that dirtied the page | `RecLsnOverwritten` | 11 | 738 |
| The checkpoint records the active transactions | `CheckpointForgetsActive` | 10 | 412 |

- `NoWalRule` fails test 2 because the page reaches the disk with T1's +7 while the log record saying so is lost in the crash: recovery has no record to undo, and the uncommitted 7 stays. In the random workloads it also trips the WAL-rule check directly.
- `RedoIgnoresPageLsn` fails test 2 too: the page already has +7 on disk, redo adds it again (14), and undo subtracts 7 once, leaving 7. With "set to a value" updates instead of deltas, redoing twice would be harmless, which is why real systems that log physical images can be more relaxed here, as I understand it; logical or physiological records need the pageLSN check.
- `CommitWithoutEndLoses` fails test 1 as well as test 9: in test 1 the END was appended after the force and lost in the crash, exactly the case it gets wrong. That's common, not a corner: 1,701 of the random workloads' committed transactions lost their END.
- `RecLsnOverwritten` and `CheckpointForgetsActive` need a checkpoint to show up (without one, analysis rebuilds both tables from the start of the log), so they fail the fewest random workloads.
- **Why undo goes newest-first across all losers:** one backward pass in LSN order, so each record is read once; with deltas on separately locked pages, the order between losers wouldn't change the values here, but it does with real page layouts (a split, a reused slot), as I know it.

## 7. The full program
> **In one line:** the record, the database with the three passes, eight mutants, the model with random crashes, 12 tests and a traced crash.
>
> **Picture:** the shop, its rules and its inspector, built and run.

```java
import java.util.*;

public class Aries {                                                            // ARIES-style recovery: steal/no-force buffer, WAL rule, pageLSN, analysis/redo/undo, CLRs; 12 tests, 8 mutants, a model
    static final int UPD = 0, CLR = 1, COMMIT = 2, ABORT = 3, END = 4, CKPT = 5;
    static final String[] TYPE = {"UPD", "CLR", "COMMIT", "ABORT", "END", "CKPT"};
    static final class Rec {                                                    // one log record; LSN = position in the log, starting at 1
        final long lsn, prev, undoNext, delta; final int type, tx, page; final Map<Integer, Long> att, dpt;
        Rec(long lsn, int type, int tx, int page, long delta, long prev, long undoNext, Map<Integer, Long> att, Map<Integer, Long> dpt) {
            this.lsn = lsn; this.type = type; this.tx = tx; this.page = page; this.delta = delta; this.prev = prev; this.undoNext = undoNext; this.att = att; this.dpt = dpt; }
        public String toString() {
            String s = lsn + " " + TYPE[type] + (tx > 0 ? " T" + tx : "");
            if (type == UPD || type == CLR) s += " p" + page + " " + (delta >= 0 ? "+" : "") + delta;
            if (type == CLR) s += " undoNext " + undoNext; else if (type != CKPT) s += " prev " + prev;
            if (type == CKPT) s += " att " + att + " dpt " + dpt;
            return s;
        }
    }
    static class Db {
        final int P; final long[] dval, dlsn;                                   // the disk: each page's value and pageLSN
        final TreeMap<Integer, long[]> buf = new TreeMap<>();                   // the buffer pool: page -> {value, pageLSN}
        TreeMap<Integer, Long> dpt = new TreeMap<>(), att = new TreeMap<>();    // dirty page table (page -> recLSN), active transactions (tx -> lastLSN)
        final List<Rec> log = new ArrayList<>(); long flushed, master;          // records 1..flushed are durable; master = LSN of the last checkpoint
        long clrs, redoApplied, redoSkipped, losersUndone, endsAdded; Set<Integer> lastLosers = new TreeSet<>();
        Db(int P) { this.P = P; dval = new long[P]; dlsn = new long[P]; }
        // ---- hooks the mutants override ----
        boolean walRule() { return true; }                                      // flush the log up to a page's pageLSN before the page
        boolean forceAtCommit() { return true; }                                // flush the log up to the COMMIT record before returning
        boolean redoChecksPageLsn() { return true; }                            // redo only if pageLSN < the record's LSN
        boolean repeatHistory() { return true; }                                // redo losers' records too
        boolean undoLogsClr() { return true; }                                  // every undo step is logged as a CLR
        boolean commitWithoutEndWins() { return true; }                         // a COMMIT with no END is a winner
        boolean keepFirstRecLsn() { return true; }                              // recLSN = the LSN that first dirtied the page
        boolean checkpointHasAtt() { return true; }                             // the checkpoint records the active transactions
        // ----
        Rec rec(long l) { return log.get((int) l - 1); }
        long append(int type, int tx, int page, long delta, long prev, long undoNext, Map<Integer, Long> a, Map<Integer, Long> d) {
            long l = log.size() + 1; log.add(new Rec(l, type, tx, page, delta, prev, undoNext, a, d)); return l; }
        void flushLog(long upTo) { flushed = Math.max(flushed, Math.min(upTo, log.size())); }
        long[] page(int p) { return buf.computeIfAbsent(p, k -> new long[]{dval[k], dlsn[k]}); }
        long read(int p) { long[] x = buf.get(p); return x != null ? x[0] : dval[p]; }
        void dirty(int p, long l) { if (keepFirstRecLsn()) dpt.putIfAbsent(p, l); else dpt.put(p, l); }

        void begin(int tx) { att.put(tx, 0L); }
        void write(int tx, int p, long d) {
            long l = append(UPD, tx, p, d, att.get(tx), 0, null, null);
            long[] x = page(p); x[0] += d; x[1] = l; dirty(p, l); att.put(tx, l);
        }
        void flushPage(int p) {                                                 // steal: a page may go to disk while its writer is still active
            long[] x = buf.get(p); if (x == null || !dpt.containsKey(p)) return;
            if (walRule()) flushLog(x[1]);
            dval[p] = x[0]; dlsn[p] = x[1]; dpt.remove(p);
        }
        long commit(int tx) {                                                   // no-force: pages stay in the buffer; only the log is forced
            long l = append(COMMIT, tx, -1, 0, att.get(tx), 0, null, null);
            if (forceAtCommit()) flushLog(l);
            append(END, tx, -1, 0, l, 0, null, null); att.remove(tx); return l;
        }
        void abort(int tx) {
            long l = append(ABORT, tx, -1, 0, att.get(tx), 0, null, null); att.put(tx, l);
            for (long cur = l; cur != 0; ) cur = undoStep(rec(cur));
            append(END, tx, -1, 0, att.get(tx), 0, null, null); att.remove(tx);
        }
        long undoStep(Rec r) {                                                  // undo one record of a transaction; returns the next LSN of its chain to undo
            if (r.type == CLR) return r.undoNext;                               // already compensated: skip over what it undid
            if (r.type != UPD) return r.prev;
            long[] x = page(r.page);
            if (undoLogsClr()) {
                long l = append(CLR, r.tx, r.page, -r.delta, att.get(r.tx), r.prev, null, null);
                x[0] -= r.delta; x[1] = l; dirty(r.page, l); att.put(r.tx, l); clrs++;
            } else { x[0] -= r.delta; dpt.putIfAbsent(r.page, x[1]); }
            return r.prev;
        }
        void checkpoint() {                                                     // fuzzy: no page is flushed; the tables are copied into the record
            long l = append(CKPT, 0, -1, 0, 0, 0, checkpointHasAtt() ? new TreeMap<>(att) : new TreeMap<>(), new TreeMap<>(dpt));
            flushLog(l); master = l;
        }
        void crash() { buf.clear(); dpt.clear(); att.clear(); while (log.size() > flushed) log.remove(log.size() - 1); }

        boolean recover(int undoLimit, Random flusher) {                        // returns false if it "crashed" after undoLimit undo steps
            // analysis: from the last checkpoint, rebuild the active transactions and the dirty pages
            TreeMap<Integer, Long> a = new TreeMap<>(), d = new TreeMap<>(); Set<Integer> committed = new TreeSet<>();
            if (master > 0) { a.putAll(rec(master).att); d.putAll(rec(master).dpt); }
            for (long l = master + 1; l <= log.size(); l++) { Rec r = rec(l);
                if (r.type == UPD || r.type == CLR) { a.put(r.tx, l); d.putIfAbsent(r.page, l); }
                else if (r.type == COMMIT) { a.put(r.tx, l); committed.add(r.tx); }
                else if (r.type == ABORT) a.put(r.tx, l);
                else if (r.type == END) { a.remove(r.tx); committed.remove(r.tx); }
            }
            att = a; dpt = d;
            if (commitWithoutEndWins()) for (int tx : committed) { append(END, tx, -1, 0, att.get(tx), 0, null, null); att.remove(tx); endsAdded++; }
            lastLosers = new TreeSet<>(att.keySet());
            // redo: repeat history from the smallest recLSN, skipping pages that already have the change
            if (!dpt.isEmpty()) { long start = Collections.min(dpt.values()), end = log.size();
                for (long l = start; l <= end; l++) { Rec r = rec(l);
                    if (r.type != UPD && r.type != CLR) continue;
                    Long rl = dpt.get(r.page); if (rl == null || l < rl) continue;
                    if (!repeatHistory() && att.containsKey(r.tx)) continue;
                    long[] x = page(r.page);
                    if (redoChecksPageLsn() && x[1] >= l) { redoSkipped++; continue; }
                    x[0] += r.delta; x[1] = l; redoApplied++;
                } }
            // undo: roll back every loser, always taking the largest LSN next, logging a CLR for each step
            PriorityQueue<long[]> pq = new PriorityQueue<>((u, v) -> Long.compare(v[0], u[0]));
            for (var e : new ArrayList<>(att.entrySet())) {
                if (e.getValue() == 0) { append(END, e.getKey(), -1, 0, 0, 0, null, null); att.remove(e.getKey()); } else { pq.add(new long[]{e.getValue(), e.getKey()}); losersUndone++; } }
            int steps = 0;
            while (!pq.isEmpty()) {
                if (steps >= undoLimit) return false;
                if (flusher != null && !buf.isEmpty() && flusher.nextInt(10) < 4) { List<Integer> ps = new ArrayList<>(buf.keySet()); flushPage(ps.get(flusher.nextInt(ps.size()))); }
                long[] top = pq.poll(); int tx = (int) top[1]; long next = undoStep(rec(top[0])); steps++;
                if (next == 0) { append(END, tx, -1, 0, att.get(tx), 0, null, null); att.remove(tx); } else pq.add(new long[]{next, tx});
            }
            checkpoint();                                                       // makes recovery's own CLRs and ENDs durable, so a crash now doesn't repeat them
            return true;
        }
    }
    // ---- planted bugs (mutants) ----
    static class NoWalRule extends Db { NoWalRule(int p) { super(p); } boolean walRule() { return false; } }
    static class CommitNoForce extends Db { CommitNoForce(int p) { super(p); } boolean forceAtCommit() { return false; } }
    static class RedoIgnoresPageLsn extends Db { RedoIgnoresPageLsn(int p) { super(p); } boolean redoChecksPageLsn() { return false; } }
    static class RedoWinnersOnly extends Db { RedoWinnersOnly(int p) { super(p); } boolean repeatHistory() { return false; } }
    static class UndoWithoutClr extends Db { UndoWithoutClr(int p) { super(p); } boolean undoLogsClr() { return false; } }
    static class CommitWithoutEndLoses extends Db { CommitWithoutEndLoses(int p) { super(p); } boolean commitWithoutEndWins() { return false; } }
    static class RecLsnOverwritten extends Db { RecLsnOverwritten(int p) { super(p); } boolean keepFirstRecLsn() { return false; } }
    static class CheckpointForgetsActive extends Db { CheckpointForgetsActive(int p) { super(p); } boolean checkpointHasAtt() { return false; } }
    interface Maker { Db make(int pages); }

    // ---- the model: committed state only, kept outside the database ----
    static long[] stats = new long[8];                                          // crashes, interrupted recoveries, steal flushes of a loser's page, CLRs, redo applied, redo skipped, losers, ENDs added
    static boolean randomRun(Maker mk, long seed, boolean collect) {
        Random r = new Random(seed); int P = 1 + r.nextInt(4); Db db = mk.make(P); long[] committed = new long[P];
        Map<Integer, long[]> pending = new TreeMap<>(); Map<Integer, Integer> lock = new HashMap<>(); int nextTx = 1; boolean ok = true; long crashes = 0, interrupted = 0, steals = 0;
        int ops = 20 + r.nextInt(41);
        for (int i = 0; i <= ops && ok; i++) {
            int k = i == ops ? 99 : r.nextInt(100);
            List<Integer> act = new ArrayList<>(pending.keySet());
            if (k < 15) { if (act.size() < 3) { int tx = nextTx++; db.begin(tx); pending.put(tx, new long[P]); } }
            else if (k < 50) { if (!act.isEmpty()) { int tx = act.get(r.nextInt(act.size())), p = r.nextInt(P); Integer h = lock.get(p);
                if (h == null || h == tx) { long d = r.nextInt(19) - 9; if (d == 0) d = 10; db.write(tx, p, d); pending.get(tx)[p] += d; lock.put(p, tx); } } }
            else if (k < 60) { if (!act.isEmpty()) { int tx = act.get(r.nextInt(act.size())); db.commit(tx); long[] dl = pending.remove(tx); for (int p = 0; p < P; p++) committed[p] += dl[p]; lock.values().removeIf(v -> v == tx); } }
            else if (k < 66) { if (!act.isEmpty()) { int tx = act.get(r.nextInt(act.size())); db.abort(tx); pending.remove(tx); lock.values().removeIf(v -> v == tx); } }
            else if (k < 82) { int p = r.nextInt(P); Integer h = lock.get(p); if (h != null && db.dpt.containsKey(p)) steals++; db.flushPage(p); }
            else if (k < 87) db.checkpoint();
            else if (k < 95 || k == 99) {                                       // crash, recover (sometimes crashing again in the middle of undo), compare with the model
                db.crash(); crashes++; pending.clear(); lock.clear();
                if (r.nextInt(10) < 4 && !db.recover(r.nextInt(4), r)) { db.crash(); interrupted++; }
                ok &= db.recover(Integer.MAX_VALUE, r);
                for (int p = 0; p < P; p++) ok &= db.read(p) == committed[p];
                ok &= db.att.isEmpty();
                if (k == 99) {                                                  // recovery is idempotent: crash right after it, recover again, same pages, no new CLR
                    long c = db.clrs; db.crash(); ok &= db.recover(Integer.MAX_VALUE, null); for (int p = 0; p < P; p++) ok &= db.read(p) == committed[p]; ok &= db.clrs == c; }
            }
            for (int p = 0; p < P; p++) ok &= db.dlsn[p] <= db.flushed;         // the WAL rule, checked after every step
        }
        if (collect) { stats[0] += crashes; stats[1] += interrupted; stats[2] += steals; stats[3] += db.clrs; stats[4] += db.redoApplied; stats[5] += db.redoSkipped; stats[6] += db.losersUndone; stats[7] += db.endsAdded; }
        return ok;
    }

    // ---- tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static long clrsInLog(Db d) { return d.log.stream().filter(x -> x.type == CLR).count(); }
    static boolean suite(Maker mk) {
        int f0 = failed;
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 5); d.commit(1); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("1 a committed write survives a crash with no page flushed (no-force, redo)", d.read(0) == 5 && d.dval[0] == 0); }
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 7); d.flushPage(0); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("2 an uncommitted write already on disk is undone (steal, undo)", d.read(0) == 0); }
        { Db d = mk.make(2); d.begin(1); d.write(1, 0, 3); d.write(1, 1, 4); long before = d.flushed; d.flushPage(0);
          check("3 flushing a page first flushes the log up to its pageLSN (and no further)", before == 0 && d.flushed == 1 && d.dlsn[0] == 1); }
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 2); long c = d.commit(1);
          check("4 commit forces the log through COMMIT but writes no page", d.flushed == c && d.dval[0] == 0 && d.read(0) == 2); }
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 3); d.commit(1); d.flushPage(0); d.begin(2); d.write(2, 0, 1); d.commit(2); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("5 redo skips a record the page already has (pageLSN >= LSN): 3 + 1 = 4, not 7", d.read(0) == 4); }
        { Db d = mk.make(2); d.begin(1); d.write(1, 0, 4); d.begin(2); d.write(2, 1, 6); d.commit(2); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("6 redo repeats the loser's update too, so undo subtracts from the right value (0, 6)", d.read(0) == 0 && d.read(1) == 6); }
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 2); d.write(1, 0, 3); d.abort(1);
          check("7 a runtime abort rolls back with one CLR per update, then END", d.read(0) == 0 && clrsInLog(d) == 2 && d.log.get(d.log.size() - 1).type == END); }
        { Db d = mk.make(2); d.begin(1); d.write(1, 0, 1); d.write(1, 1, 10); d.flushPage(0); d.flushPage(1); d.crash();
          boolean done = d.recover(1, null); d.flushPage(0); d.flushPage(1); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("8 a crash in the middle of undo: the second recovery doesn't undo the same update twice", !done && d.read(0) == 0 && d.read(1) == 0 && clrsInLog(d) == 2); }
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 6); d.commit(1); d.crash(); boolean endLost = !d.log.isEmpty() && d.log.get(d.log.size() - 1).type == COMMIT; d.recover(Integer.MAX_VALUE, null);
          check("9 a COMMIT whose END was lost is a winner; recovery writes the END", endLost && d.read(0) == 6 && d.log.stream().anyMatch(x -> x.type == END && x.tx == 1)); }
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 8); d.flushPage(0); d.checkpoint(); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("10 the checkpoint's active-transaction table finds a loser with no record after it", d.read(0) == 0); }
        { Db d = mk.make(1); d.begin(1); d.write(1, 0, 1); d.commit(1); d.begin(2); d.write(2, 0, 2); d.commit(2); d.checkpoint(); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("11 recLSN is the first LSN that dirtied the page, so redo starts early enough (1 + 2 = 3)", d.read(0) == 3); }
        { Db d = mk.make(2); d.begin(1); d.write(1, 0, 5); d.commit(1); d.begin(2); d.write(2, 1, 9); d.flushPage(1); d.crash(); d.recover(Integer.MAX_VALUE, null);
          long c = clrsInLog(d), n = d.log.size(); d.crash(); d.recover(Integer.MAX_VALUE, null);
          check("12 recovery is idempotent: recovering again changes nothing and logs no new CLR", d.read(0) == 5 && d.read(1) == 0 && clrsInLog(d) == c && d.log.size() >= n && d.att.isEmpty()); }
        return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("tests on the real design:"); suite(Db::new); System.out.println("  " + passed + " passed, " + failed + " failed");
        Map<String, Maker> muts = new LinkedHashMap<>();
        muts.put("NoWalRule", NoWalRule::new); muts.put("CommitNoForce", CommitNoForce::new); muts.put("RedoIgnoresPageLsn", RedoIgnoresPageLsn::new); muts.put("RedoWinnersOnly", RedoWinnersOnly::new);
        muts.put("UndoWithoutClr", UndoWithoutClr::new); muts.put("CommitWithoutEndLoses", CommitWithoutEndLoses::new); muts.put("RecLsnOverwritten", RecLsnOverwritten::new); muts.put("CheckpointForgetsActive", CheckpointForgetsActive::new);
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String crash = "";
            try { survived = suite(mu.getValue()); } catch (RuntimeException ex) { survived = false; crash = ", then " + ex.getClass().getSimpleName() + " stopped the suite"; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + crash + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd, false)) bad++; } catch (RuntimeException ex) { bad++; } }
            alone.append(String.format("  %-24s fails %,d of 2,000 random workloads%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random workloads against the model alone (committed values only; no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Db::new, sd, true)) realBad++;
        System.out.println("  real design              fails " + realBad + " of 2,000 random workloads");
        System.out.printf("  what the 2,000 workloads exercised: %,d crashes, %,d recoveries crashed in the middle of undo, %,d steal flushes of a page an active transaction had locked,%n", stats[0], stats[1], stats[2]);
        System.out.printf("    %,d CLRs, %,d redo records applied and %,d skipped by pageLSN, %,d losers rolled back, %,d ENDs written for commits whose END was lost%n", stats[3], stats[4], stats[5], stats[6], stats[7]);
        demo();
    }
    static void demo() {
        System.out.println("one crash, traced: T1 adds 5 to p0 and commits; T2 adds 7 to p1, p1 is flushed (steal); checkpoint; T2 adds 2 to p0 (T1 has released it); crash before that record is flushed");
        Db d = new Db(2); d.begin(1); d.write(1, 0, 5); d.commit(1); d.begin(2); d.write(2, 1, 7); d.flushPage(1); d.checkpoint(); d.write(2, 0, 2); d.crash();
        System.out.println("  durable log after the crash:"); for (Rec x : d.log) System.out.println("    " + x);
        System.out.println("  disk: p0 = " + d.dval[0] + " (pageLSN " + d.dlsn[0] + "), p1 = " + d.dval[1] + " (pageLSN " + d.dlsn[1] + ")");
        int before = d.log.size(); d.recover(Integer.MAX_VALUE, null);
        System.out.println("  analysis found losers " + d.lastLosers + "; redo applied " + d.redoApplied + " record and skipped " + d.redoSkipped + " (p1 is not in the dirty page table: it was flushed before the checkpoint)");
        System.out.println("  records recovery appended:"); for (int i = before; i < d.log.size(); i++) System.out.println("    " + d.log.get(i));
        System.out.println("  pages after recovery: p0 = " + d.read(0) + ", p1 = " + d.read(1) + " (only T1's +5 survives)");
    }
}
```

Real output (JDK 21):

```text
tests on the real design:
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  NoWalRule: killed (4 failing tests)
  CommitNoForce: killed (5 failing tests)
  RedoIgnoresPageLsn: killed (4 failing tests)
  RedoWinnersOnly: killed (1 failing test)
  UndoWithoutClr: killed (3 failing tests)
  CommitWithoutEndLoses: killed (4 failing tests)
  RecLsnOverwritten: killed (1 failing test)
  CheckpointForgetsActive: killed (1 failing test)
  8/8 mutants killed
random workloads against the model alone (committed values only; no hand-written test):
  NoWalRule                fails 956 of 2,000 random workloads
  CommitNoForce            fails 743 of 2,000 random workloads
  RedoIgnoresPageLsn       fails 1,303 of 2,000 random workloads
  RedoWinnersOnly          fails 685 of 2,000 random workloads
  UndoWithoutClr           fails 1,104 of 2,000 random workloads
  CommitWithoutEndLoses    fails 666 of 2,000 random workloads
  RecLsnOverwritten        fails 738 of 2,000 random workloads
  CheckpointForgetsActive  fails 412 of 2,000 random workloads
  real design              fails 0 of 2,000 random workloads
  what the 2,000 workloads exercised: 9,087 crashes, 239 recoveries crashed in the middle of undo, 1,524 steal flushes of a page an active transaction had locked,
    4,588 CLRs, 13,607 redo records applied and 19,918 skipped by pageLSN, 1,698 losers rolled back, 1,701 ENDs written for commits whose END was lost
one crash, traced: T1 adds 5 to p0 and commits; T2 adds 7 to p1, p1 is flushed (steal); checkpoint; T2 adds 2 to p0 (T1 has released it); crash before that record is flushed
  durable log after the crash:
    1 UPD T1 p0 +5 prev 0
    2 COMMIT T1 prev 1
    3 END T1 prev 2
    4 UPD T2 p1 +7 prev 0
    5 CKPT att {2=4} dpt {0=1}
  disk: p0 = 0 (pageLSN 0), p1 = 7 (pageLSN 4)
  analysis found losers [2]; redo applied 1 record and skipped 0 (p1 is not in the dirty page table: it was flushed before the checkpoint)
  records recovery appended:
    6 CLR T2 p1 -7 undoNext 0
    7 END T2 prev 6
    8 CKPT att {} dpt {0=1, 1=6}
  pages after recovery: p0 = 5, p1 = 0 (only T1's +5 survives)
```

## 8. How the built-in pieces work inside
> **In one line:** what the JDK and real databases do in the same places, as I know them.
>
> **Picture:** the real shops this one imitates.

- **`TreeMap`** keeps the DPT and ATT sorted by page and transaction, so the printed tables and the order of ENDs are the same on every run; `HashMap` order would also be fixed here, but sorted output is easier to read.
- **`PriorityQueue` with a reversed comparator** is the max-heap of "next LSN to undo per loser".
- **`AtomicLong.incrementAndGet`, `AtomicLongArray`, `synchronized` and `Thread.onSpinWait`** are used in `AriesRace`; section 10 shows that two atomic steps are not one.
- **SQL Server** recovers with analysis, redo and undo passes in the ARIES style, as I know it, and **DB2** came from the same IBM work.
- **PostgreSQL** logs redo only: with MVCC, an aborted transaction's row versions stay on the page and are simply invisible, so no undo is needed; it writes a full page image after each checkpoint the first time a page changes, to survive torn pages, as I know it.
- **MySQL InnoDB** has a redo log and separate undo logs (kept in undo tablespaces), used for both rollback and MVCC reads, as I know it.
- **Group commit** (Day 52) is how real systems make "force the log at commit" cheap.

## 9. Dry run of two tests and the traced crash
> **In one line:** repeating history and CLRs are easiest to see on three pages of log.
>
> **Picture:** replaying the day book by hand.

**Test 6 (redo must repeat the loser's update):**
1. T1 adds 4 to p0 (LSN 1); T2 adds 6 to p1 (LSN 2) and commits (COMMIT at 3; the log is forced through 3; END at 4 is not forced). Crash: the disk still has 0 and 0.
2. Analysis: T1 (lastLSN 1) and T2 (lastLSN 3, committed, no END) are active; T2 is a winner and gets its END. The DPT is {p0: 1, p1: 2}.
3. Redo from LSN 1: p0 becomes 4, p1 becomes 6.
4. Undo T1: CLR "p0 −4", p0 = 0. Result 0 and 6.
5. `RedoWinnersOnly` skips LSN 1 because T1 is a loser, so p0 stays 0; undo then subtracts 4: **−4**, a value that never existed.

**Test 8 (a crash in the middle of undo):**
1. T1 adds 1 to p0 (LSN 1) and 10 to p1 (LSN 2); both pages are flushed (the WAL rule forces the log to 2). Crash.
2. First recovery: redo skips both (pageLSNs 1 and 2 already on disk). Undo takes LSN 2: CLR 3 "p1 −10, undoNext 1", p1 = 0. Then it "crashes" (`undoLimit` 1), after both pages are flushed (p1 is on disk as 0 with pageLSN 3).
3. Second recovery: T1's lastLSN is 3, a CLR, so undo jumps to its undoNext, LSN 1, and writes CLR 4 "p0 −1". Both pages are 0, and the log has exactly 2 CLRs.
4. `UndoWithoutClr` changes p1 to 0 without a record, so p1's pageLSN stays 2. The second recovery finds T1's lastLSN still 2 and undoes it again: p1 = **−10**.

**The traced crash in the output:** the durable log ends at the checkpoint (LSN 5), because T2's second write was never forced. The checkpoint's DPT is {p0: 1}: p1 was flushed (steal) before it, carrying T2's uncommitted +7. Analysis finds T2 a loser; redo applies 1 record (T1's +5 to p0) and doesn't even look at p1, which isn't dirty; undo writes CLR 6 "p1 −7". Only T1's +5 survives.

## 10. Concurrency and time: one log, 8 threads, and what checkpoints save (timed)
> **In one line:** a record's LSN and its place in the log must be assigned in one atomic step; checkpoints turn "read the whole log" into "read the last few thousand records".
>
> **Picture:** customers taking a ticket number at the door and then queueing at a single counter: the order at the counter isn't the ticket order.

`AriesRace` part A has 8 threads each append 200,000 records (the record is just its LSN) three ways: an atomic counter for the LSN and then a separate lock for the append; one lock for both; and reserving a slot whose index is the LSN (one atomic increment), filling it without a lock, while a flusher thread advances only over filled slots. It counts records placed after a record with a higher LSN, and is measured on the second of two rounds. Part B builds a log of 1,055,000 updates to 1,000 pages in transactions of 10, with a page writer that flushes the longest-dirty page every 20 updates, crashes with the last transaction unfinished, and times `recover`, with no checkpoint, one every 100,000 updates and one every 10,000 (after one untimed warm-up).

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class AriesRace {                                                        // A: 8 threads appending log records three ways; B: how checkpoints bound recovery (timed)
    static final int T = 8, N = 200_000;
    interface Log { void append(); long[] records(); }
    static long[] runA(Log lg) throws Exception {                               // returns {inversions, ms}
        ExecutorService ex = Executors.newFixedThreadPool(T); CountDownLatch go = new CountDownLatch(1); List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < T; t++) fs.add(ex.submit(() -> { go.await(); for (int i = 0; i < N; i++) lg.append(); return null; }));
        long t0 = System.nanoTime(); go.countDown(); for (var f : fs) f.get(); long ms = (System.nanoTime() - t0) / 1_000_000; ex.shutdown();
        long[] r = lg.records(); long inv = 0; for (int i = 1; i < r.length; i++) if (r[i] < r[i - 1]) inv++;
        if (r.length != (long) T * N) throw new AssertionError("lost records");
        return new long[]{inv, ms};
    }
    static final class TwoSteps implements Log {                                // the LSN from an atomic counter, then a separate lock for the append
        final AtomicLong next = new AtomicLong(); final long[] buf = new long[T * N]; int size;
        public void append() { long lsn = next.incrementAndGet(); synchronized (this) { buf[size++] = lsn; } }
        public long[] records() { return buf; }
    }
    static final class OneLock implements Log {                                 // LSN and position assigned under one lock
        long next; final long[] buf = new long[T * N]; int size;
        public synchronized void append() { buf[size++] = ++next; }
        public long[] records() { return buf; }
    }
    static final class Reserve implements Log {                                 // reserve a slot atomically (its index is the LSN), fill it without a lock; a flusher only passes filled slots
        final AtomicInteger next = new AtomicInteger(); final AtomicLongArray buf = new AtomicLongArray(T * N); volatile boolean done; long gaps;
        public void append() { int i = next.getAndIncrement(); buf.set(i, i + 1); }
        public long[] records() { long[] r = new long[T * N]; for (int i = 0; i < r.length; i++) r[i] = buf.get(i); return r; }
        Thread flusher() { return new Thread(() -> { int f = 0; while (f < T * N) { if (buf.get(f) != 0) f++; else { gaps++; if (f < next.get()) Thread.onSpinWait(); else Thread.yield(); } } }); }
    }
    static long[] partB(int ckEvery) {                                          // 1,055,000 updates on 1,000 pages, transactions of 10, a page writer, crash at the end; recovery measured
        Aries.Db d = new Aries.Db(1000); Random r = new Random(60); int tx = 0, inTx = 0;
        for (int i = 1; i <= 1_055_000; i++) {
            if (inTx == 0) { d.begin(++tx); }
            d.write(tx, r.nextInt(1000), 1 + r.nextInt(5)); inTx++;
            if (inTx == 10 && i < 1_055_000) { d.commit(tx); inTx = 0; }
            if (i % 20 == 0 && !d.dpt.isEmpty()) {                              // the page writer flushes the page dirty for longest
                int oldest = -1; long best = Long.MAX_VALUE; for (var e : d.dpt.entrySet()) if (e.getValue() < best) { best = e.getValue(); oldest = e.getKey(); }
                d.flushPage(oldest); }
            if (ckEvery > 0 && i % ckEvery == 0) d.checkpoint();
        }
        d.flushLog(d.log.size()); d.crash();
        long scanned = d.log.size() - d.master; long t0 = System.nanoTime(); d.recover(Integer.MAX_VALUE, null); long us = (System.nanoTime() - t0) / 1000;
        return new long[]{us, scanned, d.redoApplied, d.redoSkipped};
    }
    public static void main(String[] a) throws Exception {
        System.out.println("A. 8 threads append 200,000 log records each; an inversion is a record placed after one with a higher LSN");
        String[] nm = {"atomic LSN, then locked append", "one lock for LSN and append", "reserve a slot, fill, flusher"};
        for (int round = 0; round < 2; round++) {                               // round 0 warms up; round 1 is printed
            for (int k = 0; k < 3; k++) {
                long[] res;
                if (k == 2) { Reserve rv = new Reserve(); Thread fl = rv.flusher(); fl.start(); res = runA(rv); fl.join(); if (round == 1) System.out.printf("  %-32s inversions %,9d; %,5d ms; the flusher found an unfilled slot %,d times%n", nm[k], res[0], res[1], rv.gaps); }
                else { res = runA(k == 0 ? new TwoSteps() : new OneLock()); if (round == 1) System.out.printf("  %-32s inversions %,9d; %,5d ms%n", nm[k], res[0], res[1]); }
            }
        }
        System.out.println("B. recovery after 1,055,000 updates to 1,000 pages (a page writer flushes the oldest dirty page every 20 updates; the last transaction is a loser)");
        partB(100_000);                                                         // warm-up
        for (int ck : new int[]{0, 100_000, 10_000}) { long[] b = partB(ck);
            System.out.printf("  %-26s analysis scanned %,9d records; redo applied %,7d and skipped %,9d; recovery %,7d µs%n", ck == 0 ? "no checkpoint" : "checkpoint every " + String.format("%,d", ck), b[1], b[2], b[3], b[0]); }
    }
}
```

Real output (JDK 21):

```text
A. 8 threads append 200,000 log records each; an inversion is a record placed after one with a higher LSN
  atomic LSN, then locked append   inversions   462,525;   523 ms
  one lock for LSN and append      inversions         0;   472 ms
  reserve a slot, fill, flusher    inversions         0;   114 ms; the flusher found an unfilled slot 19,906 times
B. recovery after 1,055,000 updates to 1,000 pages (a page writer flushes the oldest dirty page every 20 updates; the last transaction is a loser)
  no checkpoint              analysis scanned 1,265,998 records; redo applied  10,019 and skipped 1,044,981; recovery 268,380 µs
  checkpoint every 100,000   analysis scanned    65,998 records; redo applied  10,019 and skipped    54,932; recovery  34,902 µs
  checkpoint every 10,000    analysis scanned     5,998 records; redo applied  10,019 and skipped     5,045; recovery  10,691 µs
```

What 7 runs showed:
- **Two atomic steps aren't one:** the atomic counter plus a lock put 342,530–505,728 records behind a higher LSN. A thread takes LSN 41 and is descheduled; another takes 42 and appends first. "The log is flushed up to LSN 42" would then not include 41, which breaks the WAL rule and the commit rule at once.
- **One lock** gave 0 out of order in every run. It was faster than the atomic counter plus a lock in 6 of 7 runs (472–575 ms against 441–634 ms): the counter saves nothing when every append takes a lock anyway.
- **Reserving a slot** gave 0 out of order too, because the slot index is the LSN, and it was the fastest in all 7 runs (114–188 ms). The cost moved to the flusher, which found an unfilled slot 19,906–373,835 times: it may not pass a reserved slot until its writer has filled it. As I know it, real log buffers (InnoDB's, PostgreSQL's WAL insertion locks) work this way: reserve space quickly, copy in parallel, and flush only up to the oldest unfinished copy.
- **Checkpoints:** without one, analysis read all 1,265,998 records (1,055,000 updates plus a COMMIT and an END for each of 105,499 finished transactions) and redo checked 1,055,000 updates to find the 10,019 missing from the disk; recovery took 248,143–293,914 µs. With a checkpoint every 100,000 updates: 65,998 records, 15,924–34,902 µs; every 10,000: 5,998 records, 7,966–10,691 µs. Redo applied exactly 10,019 records in all three cases: the checkpoint doesn't change what is missing, only how far back recovery must look to find it, and the page writer decides how far back the smallest recLSN is.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up changes what a record describes or who waits for whom.
>
> **Picture:** a bigger shop with more counters.

- **Physiological records:** "insert this row in slot 5 of page 17" instead of a delta; redo stays page-local, undo may have to be logical (the row moved to another page after a split), as I know ARIES describes.
- **Nested top actions:** a page split inside a transaction that must not be undone even if the transaction aborts; logged as a dummy CLR whose undoNext skips the split.
- **Savepoints and partial rollback:** undo a transaction's chain back to a saved LSN, with CLRs, and continue.
- **Media recovery:** an archived backup plus the log from the backup's LSN.
- **Parallel redo:** records for different pages are independent; split redo by page.
- **Group commit and asynchronous commit:** batch the forces (Day 52), or acknowledge before the force and accept losing the last few milliseconds, as PostgreSQL's `synchronous_commit = off` does, as I know it.

## 12. Common mistakes
> **In one line:** the bugs the mutants planted, and a few more.
>
> **Picture:** the mistakes pinned on the shop's notice board.

- Writing a page before its log records (the WAL rule), or acknowledging a commit before its record is durable.
- Redoing without the pageLSN check when records aren't idempotent.
- Redoing only winners: undo then subtracts changes that were never reapplied.
- Undoing without CLRs, so a crash during undo repeats it.
- Treating a COMMIT whose END was lost as a loser.
- Updating recLSN on every write, so redo starts too late.
- A checkpoint without the active transactions, or a checkpoint that stops the world and flushes every page.
- Not making recovery's own work durable (my first version).
- Assigning LSNs and log positions in two separate atomic steps (section 10).

## 13. Every-corner checklist
> **In one line:** the cases to try before saying "done".
>
> **Picture:** the inspector's list.

- A committed change only in the buffer pool; an uncommitted change already on disk.
- A page flushed between two updates of one transaction (pageLSN in the middle of its chain).
- A crash right after COMMIT is forced and before END.
- A crash during undo (0, 1, 2 … steps in), with and without pages flushed during undo, and a crash right after recovery.
- A runtime abort, then a crash before its CLRs are flushed.
- Checkpoints with active transactions that write nothing afterwards; a page dirtied twice before a checkpoint.
- A transaction that began but never wrote; a recovery with nothing to do.

## 14. Interview questions with answers
> **In one line:** short, honest answers to the questions this design invites.
>
> **Picture:** the shop manager explaining the rules to a new hire.

1. **Why steal and no-force?** Steal lets the buffer pool evict any page, so memory doesn't limit transaction size; no-force makes commit one sequential log write instead of random page writes. The price is that recovery needs both undo and redo.
2. **What is the WAL rule?** A page may reach disk only after the log records describing it are durable, and a commit only after its COMMIT record is durable.
3. **What do pageLSN and recLSN do?** pageLSN tells redo whether a page already has a change; recLSN tells it where to start.
4. **Why repeat history?** So that undo works on the exact state at the crash; otherwise a loser's undo can be applied to a page that never had the change (test 6).
5. **What is a CLR?** The log record of an undo step. It is never undone, and its undoNext tells a later recovery where to continue, so nothing is undone twice (test 8).
6. **What if the system crashes during recovery?** Recovery starts again; redo repeats the CLRs already written and undo continues from their undoNext.
7. **What does a checkpoint contain?** The ATT and the DPT, written while transactions keep running. It bounds analysis to the records after it and redo to the smallest recLSN; section 10 measured 1,265,998 against 5,998 records read.
8. **How do several threads share one log?** The LSN and the position must be one atomic step (one lock, or reserving a slot whose position is the LSN); section 10 measured hundreds of thousands of records out of order otherwise.

## 15. Scenario-based questions
> **In one line:** what you would do in a real system.
>
> **Picture:** real power cuts at real shops.

- **Restart after a crash takes 40 minutes.** Recovery is reading too much log: checkpoint more often, and make the page writer flush long-dirty pages, because the smallest recLSN, not the checkpoint, sets where redo starts.
- **A long-running batch transaction is aborted.** Its undo writes one CLR per update; that's as much log as the batch wrote. Commit in chunks, or use savepoints.
- **After a disk controller reset, some pages are half-written.** pageLSN can't help with a torn page; use page checksums and full page images in the log after each checkpoint (PostgreSQL), or a doublewrite buffer (InnoDB), as I know them.
- **The log disk fills up.** The log can only be truncated before the smallest of the oldest active transaction's first LSN and the smallest recLSN: find the long-running transaction or the page that never gets flushed.
- **Commit latency jumps when another tenant shares the disk.** Every commit waits for a log force: put the log on its own device, and use group commit.

## 16. Quick revision
> **In one line:** log first, LSN on every page, three passes, CLRs for undo.
>
> **Picture:** the card behind the shop counter.

- Steal → undo; no-force → redo. WAL: log before page; COMMIT durable before acknowledging.
- Analysis from the checkpoint: ATT and DPT; COMMIT without END = winner.
- Redo from the smallest recLSN, every record, skipping pageLSN ≥ LSN.
- Undo losers newest-first; each step a CLR with undoNext; END when the chain is done.
- End recovery with a checkpoint. Assign LSN and log position in one atomic step.
