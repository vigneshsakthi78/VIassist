# Day 52: Design a Write-Ahead Log with Crash Recovery and Checkpoints (a commit is acknowledged only after its log record is fsynced; group commit shares one fsync among many commits; every record carries a checksum so a torn last record is found and cut off; checkpoints write a snapshot to a temp file, rename it, then drop the covered log; a simulated disk that loses unsynced writes, a model on 2,000 random scripts with crashes, 8 mutants, and 8 threads committing to a real file with fsync)

**Goal:** design the classes behind "a store that doesn't lose acknowledged data when the power goes": the write-ahead log (WAL) inside PostgreSQL, MySQL InnoDB, SQLite, RocksDB, etcd and Kafka's log, as I know them. Interviewers ask it as "make your key-value store durable", "design a WAL", "how does crash recovery work?", or "what does fsync have to do with commit?". The questions that sink candidates: **when a commit may be acknowledged** (after its record is durable, not after `write()`), **how to fsync less often without lying** (group commit), **what a crash leaves behind** (whole records, a torn last record, and maybe records nobody acknowledged), **how recovery knows where good data ends** (a checksum per record), and **how a checkpoint shortens the log without a window where data exists nowhere** (temp file, rename, then truncate).

**Run:** `java WalStore.java` on JDK 21 (about 1.5 s). The race needs both files: `javac WalStore.java WalRace.java && java WalRace` (about 3 s; it writes and deletes a temp file, and its numbers change every run). **Practice set:** [Day 52 practice problems](day-52-practice-problems.md). Related: low-level design [Day 20 KV store with TTL](day-20-kv-store-with-ttl.md), [Day 46 idempotency keys](day-46-idempotency-keys.md), [Day 51 MVCC key-value store](day-51-mvcc-key-value-store.md) (its section 11 left durability as a follow-up: this is it); backend [Day 4 transactions and isolation](../backend/day-04-transactions-and-isolation.md), [Day 25 Kafka in depth](../backend/day-25-kafka-in-depth.md) (a log as the product); system design [Day 24 distributed key-value store](../system-design/day-24-distributed-key-value-store.md).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `WalStore` was run 6 more times with identical output (md5 `0711de0e…` each time: 12/12 tests passed, all 8 mutants killed). It simulates the disk (no threads, no clocks, fixed seeds), so it's deterministic. `WalRace` writes a real file on ext4 and calls `FileChannel.force`, on a virtual machine with 8 CPUs that other programs may share; its ranges come from 7 runs (6 before the build plus the one pasted). The fsync here took well under a millisecond, which suggests the virtual disk has a write cache in front of it; on a laptop SSD or a cloud volume an fsync is often slower, as I know it, which makes group commit matter more, not less. Real databases' log formats, page writes and recovery (redo and undo) are "as I know them", not run.

**Three things learned while building it:**
- **Group commit is the cheap win.** With 8 threads each committing and waiting for durability, one fsync per commit ran 11,336–12,672 commits/s; letting one thread fsync for everyone who was waiting ran 45,736–57,693 commits/s (3.8–4.6× in the same run), with 4.0–4.2 commits sharing each fsync. Skipping fsync altogether ran 559,200–714,292 commits/s, which is the speed you get by giving up durability, and why "acknowledge before fsync" is tempting.
- **A checksum per record is how recovery finds the end.** In the race, cutting 7 bytes off the end of each real log file left a last line that failed its CRC in every run, and recovery kept all 19,999 whole records. In the simulation, the mutant that trusts records without a checksum read a torn `s:x=2,a:y=30` (its last character lost) as `s:x=2,a:y=3` and applied it: a commit nobody acknowledged, with a value nobody wrote.
- **Everything passed first time, so I looked harder at the tests.** The design, the model and all 12 tests agreed on the first run, which can mean the tests are weak. Each mutant failed at least one hand-written test (`AckBeforeFsync` failed 9 of the 11), and the random scripts alone caught each one 100–1,330 times out of 2,000, so the agreement wasn't from tests that check nothing. The weakest random coverage, 100 of 2,000, is for the checksum mutant, because it behaves differently only when a crash tears a record after its second `|`; a shorter piece fails to parse with or without the CRC.

---

## 1. Words you need today
> **In one line:** write what you're about to change to an append-only log, make it durable, then say "done".
>
> **Picture:** a shop's carbon-copy receipt book. Before handing over the goods, the clerk writes the sale in the book and presses hard enough that the copy is readable. If the till's memory is wiped overnight, the morning shift rebuilds the day from the book. A half-written last line, cut off when the pen slipped, is crossed out.

| Word | Meaning |
|---|---|
| Write-ahead log (WAL) | an append-only file where each change is recorded before it counts as committed |
| LSN (log sequence number) | the position of a record in the log; here a number that goes up by one per committed transaction |
| `write()` vs fsync | `write()` hands bytes to the operating system's cache; fsync (`FileChannel.force`) returns when they are on the disk |
| Durable | survives a crash or power loss |
| Acknowledge (ack) | tell the caller "committed"; must happen only after the record is durable |
| Group commit | one fsync makes many queued commits durable at once |
| Torn write | a crash in the middle of writing a record leaves only its first part on disk |
| Checksum (CRC32) | a short number computed from the record's bytes; a torn or corrupted record doesn't match it |
| Recovery | on start-up: load the latest snapshot, replay newer valid log records, cut the log at the first bad one |
| Checkpoint / snapshot | the full state as of an LSN, written to its own file so older log records can be dropped |
| Atomic rename | replacing a file by renaming another over it; readers see the old file or the new one, never half (on POSIX file systems, as I know them) |
| Redo-only log | the log holds only committed changes, so recovery only re-applies; no undo is needed |

## 2. Requirements
> **In one line:** no acknowledged commit is ever lost; recovery is automatic; the log doesn't grow forever.
>
> **Picture:** the receipt book's promises: every sale you were told about is in the book, the morning shift can rebuild the till without guessing, and old books go to storage once the totals are carried forward.

**Functional:**
- Transactions with `set`, `add` and `delete` on string keys with long values; `commit()` queues the transaction and returns its LSN; `flush()` makes everything queued durable and acknowledges it.
- Readers see acknowledged commits only; a transaction sees its own writes; `abort()` leaves no trace.
- `checkpoint()` writes a snapshot and drops covered log records; on start-up the store recovers from snapshot + log.

**Non-functional:**
- An acknowledged commit survives any crash; a commit that was never acknowledged may or may not survive, but never in part.
- A torn or corrupted record is detected, never applied.
- A crash at any step of a checkpoint loses nothing.
- Many threads can commit with far fewer fsyncs than commits.

**Out of scope:** disk pages and undo (databases that write pages before commit need undo, as I know them), replication, log segments and compaction (mentioned in section 11).

## 3. Entities and responsibilities
> **In one line:** a record format, a disk that forgets unsynced writes, a store that logs and recovers, and a transaction buffer.
>
> **Picture:** the line format in the receipt book, the book itself (with a pencil draft that isn't pressed in yet), the till, and the clerk's notepad.

| Class | Responsibility |
|---|---|
| `Op(kind, key, n)` | one change: set, add or delete |
| `encode` / `decode` | one line per transaction: `lsn\|crc\|ops`; decode returns `null` for anything that fails the CRC |
| `Disk` | durable log lines, pending lines (written but not fsynced), the snapshot file and a temp file; `crash(keep, torn)` keeps a prefix of pending lines and a torn piece of the next |
| `Store` | in-memory state of acknowledged commits, the queue waiting for the flush, LSNs; `submit`, `flush`, `checkpoint`, `recover`, `crash` |
| `Tx` | a list of ops; reads overlay them on the acknowledged state; nothing reaches the store before commit |

## 4. The flow of commit, flush and recovery
> **In one line:** append, fsync, apply, acknowledge; on start-up, snapshot, replay, cut.
>
> **Picture:** write the sale, press it into the book, put the money in the till, hand over the goods.

**Commit and flush:**
1. `commit()`: a finished transaction is refused; no ops → return −1 (`c-`), nothing written.
2. Otherwise take the next LSN, encode the ops with their CRC, `append` the line (it goes to the OS cache), and queue the transaction. Return the LSN (`q3`); this is **not** an acknowledgement yet.
3. `flush()`: if anything is queued, **fsync once**, then apply each queued transaction to the state in LSN order and acknowledge it (`f3` = three acknowledged by one fsync).

**Recovery** (on start-up, after a crash):
1. Delete any leftover temp file. Load the snapshot if there is one: state and its LSN.
2. Read the log line by line. The first line that fails `decode` (wrong CRC, cut short) ends the good part.
3. Apply each good record whose LSN is greater than the snapshot's; skip the ones the snapshot already holds.
4. **Truncate the log at the first bad line**, so new records don't land after garbage.
5. The next LSN is the highest LSN seen (snapshot or log) + 1.

**Checkpoint:** write the snapshot (state + last acknowledged LSN) to a temp file and fsync it → rename the temp file over the snapshot → drop log lines with LSN ≤ the snapshot's. A crash after step 1 leaves the old snapshot and the full log; after step 2, the new snapshot and a log whose older lines recovery skips.

## 5. APIs
> **In one line:** the transaction interface, plus the durability controls.
>
> **Picture:** the clerk's buttons: write, cancel, press into the book, carry the totals forward.

```java
Store s = new Store(disk);        // runs recovery
Tx t = new Tx(s);
t.set("alice", 100); t.add("bob", 30); t.delete("carol");
long lsn = t.commit();            // queued, not yet durable; -1 if no ops
int n = s.flush();                // one fsync; acknowledges and applies all queued commits
String k = s.checkpoint(0);       // "k<lsn>"; checkpoint(1 or 2) crashes after that step (for tests)
String r = s.crash(keep, torn);   // simulated power loss + recovery; returns "r<last LSN>"
```

## 6. The key design decisions
> **In one line:** log first, fsync before ack, batch the fsyncs, checksum every record, checkpoint by rename.
>
> **Picture:** the rules printed inside the receipt book's cover.

| Decision | Why | Alternative |
|---|---|---|
| Log the whole transaction as one record | one record is either whole (CRC matches) or not, so a transaction is all or nothing after a crash | a record per op plus a commit record (also works; recovery must then ignore transactions without one) |
| fsync before acknowledging | `write()` only reaches the OS cache; a power loss drops it (`AckBeforeFsync` failed 10 of 12 tests) | ack after `write()` (fast, and loses acknowledged data) |
| Group commit | one fsync for everyone waiting: 3.8–4.6× the commits/s in the race | fsync per commit (simple, slow); a timer-based flush (adds latency even when idle) |
| Apply to the state after the flush | readers never see something that could vanish in a crash | apply at commit (readers may see data that a crash then removes) |
| CRC32 per record | detects a torn tail and most corruption cheaply | a length prefix only (catches truncation, not corruption) |
| Stop at the first bad record and truncate there | later bytes can't be trusted, and new records must not follow garbage | skip bad records and continue (may apply records from a broken region) |
| Snapshot via temp file + fsync + rename, then truncate | at every moment the data is in the old snapshot + log or the new snapshot + log | write the snapshot in place (a crash leaves half a snapshot); truncate first (`TruncateFirst` loses data) |
| Records carry LSNs; replay only LSN > snapshot | an `add` applied twice is wrong, so records must be skipped exactly | replay everything (only safe if every op is idempotent) |
| Next LSN = highest LSN seen + 1 | LSNs never repeat, even when the log is empty after a checkpoint | count log lines (`LsnFromLineCount` reuses LSNs and loses commits) |

## 7. The full program
> **In one line:** the record format, a simulated disk, the store, the transaction, 8 mutants, a scripted runner, an independent model, 12 tests and a demo.
>
> **Picture:** the whole receipt book on one page.

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import java.util.zip.CRC32;

public class WalStore {
    record Op(char kind, String key, long n) {}                                 // 's' set, 'a' add, 'd' delete
    record Rec(long lsn, List<Op> ops) {}

    // ---- one log line per committed transaction: "lsn|crc|ops", ops like "s:x=5,a:y=2,d:z"; crc = CRC32 of "lsn|ops"
    static String encode(long lsn, List<Op> ops) {
        StringJoiner j = new StringJoiner(",");
        for (Op o : ops) j.add(o.kind() == 'd' ? "d:" + o.key() : o.kind() + ":" + o.key() + "=" + o.n());
        return lsn + "|" + crc(lsn + "|" + j) + "|" + j;
    }
    static String crc(String s) { CRC32 c = new CRC32(); c.update(s.getBytes(StandardCharsets.UTF_8)); return Long.toHexString(c.getValue()); }
    static Rec decode(String line, boolean checkCrc) {                          // null = not a whole, valid record
        String[] p = line.split("\\|", 3); if (p.length < 3) return null;
        long lsn; try { lsn = Long.parseLong(p[0]); } catch (NumberFormatException e) { return null; }
        if (checkCrc && !crc(p[0] + "|" + p[2]).equals(p[1])) return null;
        List<Op> ops = new ArrayList<>();
        for (String o : p[2].split(",")) { Op op = parseOp(o); if (op != null) ops.add(op); }   // only a mutant without the CRC check meets a bad op
        return new Rec(lsn, ops);
    }
    static Op parseOp(String o) {
        if (o.length() < 3 || o.charAt(1) != ':') return null;
        char k = o.charAt(0); String rest = o.substring(2);
        if (k == 'd') return new Op('d', rest, 0);
        int eq = rest.indexOf('='); if ((k != 's' && k != 'a') || eq <= 0 || eq == rest.length() - 1) return null;
        try { return new Op(k, rest.substring(0, eq), Long.parseLong(rest.substring(eq + 1))); } catch (NumberFormatException e) { return null; }
    }
    static void apply(Map<String, Long> m, Op o) {
        switch (o.kind()) { case 's' -> m.put(o.key(), o.n()); case 'a' -> m.merge(o.key(), o.n(), Long::sum); default -> m.remove(o.key()); }
    }
    static String encodeSnap(long lsn, Map<String, Long> m) {                   // "lsn|k=v,k=v" (keys sorted)
        StringJoiner j = new StringJoiner(","); new TreeMap<>(m).forEach((k, v) -> j.add(k + "=" + v)); return lsn + "|" + j;
    }

    static final class Disk {                                                   // a simulated disk: only what fsync made durable survives a crash
        final List<String> log = new ArrayList<>();                             // durable log lines
        final List<String> pending = new ArrayList<>();                         // written to the OS, not yet fsynced
        String snap, tmp;                                                       // the snapshot file and a temp file being prepared
        int fsyncs;
        void append(String line) { pending.add(line); }
        void fsync() { log.addAll(pending); pending.clear(); fsyncs++; }
        void crash(int keep, int torn) {                                        // the OS happened to write `keep` pending lines, then `torn` chars of the next
            for (int i = 0; i < pending.size(); i++) {
                if (i < keep) { log.add(pending.get(i)); continue; }
                if (torn > 0) log.add(pending.get(i).substring(0, Math.min(torn, pending.get(i).length() - 1)));
                break;
            }
            pending.clear();
        }
    }

    static class Store {
        final Disk disk; final Map<String, Long> state = new TreeMap<>();      // acknowledged commits only
        final List<Rec> queued = new ArrayList<>();                             // committed by the caller, waiting for the flush
        long nextLsn = 1, durableLsn = 0;
        Store(Disk d) { disk = d; recover(); }
        void recover() {                                                        // snapshot, then every valid newer record; cut the log at the first bad one
            state.clear(); queued.clear(); disk.tmp = null; long snapLsn = 0, last = 0;
            if (disk.snap != null) {
                String[] p = disk.snap.split("\\|", 2); snapLsn = last = Long.parseLong(p[0]);
                if (!p[1].isEmpty()) for (String kv : p[1].split(",")) { String[] f = kv.split("="); state.put(f[0], Long.parseLong(f[1])); }
            }
            int good = disk.log.size();
            for (int i = 0; i < disk.log.size(); i++) {
                Rec r = decode(disk.log.get(i), checkCrc());
                if (r == null) { good = i; break; }                             // a torn tail: nothing after it can be trusted
                if (replays(r.lsn(), snapLsn)) for (Op o : r.ops()) apply(state, o);
                last = Math.max(last, r.lsn());
            }
            if (cutTornTail()) disk.log.subList(good, disk.log.size()).clear();
            durableLsn = last; nextLsn = lsnAfterRecovery(last);
        }
        long submit(Tx t) {                                                     // -1 when there is nothing to write
            t.done = true; if (t.ops.isEmpty()) return -1;
            Rec r = new Rec(nextLsn++, List.copyOf(t.ops));
            disk.append(encode(r.lsn(), toLog(r.ops()))); queued.add(r); return r.lsn();
        }
        int flush() {                                                           // group commit: one fsync acknowledges everything queued
            if (queued.isEmpty()) return 0;
            if (fsyncBeforeAck()) disk.fsync();
            for (Rec r : queued) { if (!applyAtWrite()) for (Op o : r.ops()) apply(state, o); durableLsn = r.lsn(); }
            int n = queued.size(); queued.clear(); return n;
        }
        String checkpoint(int crashAfter) {                                     // write temp + fsync, rename over the snapshot, drop covered log lines
            long lsn = durableLsn;
            String[] steps = steps();
            for (int i = 0; i < steps.length; i++) {
                switch (steps[i]) {
                    case "tmp" -> { disk.tmp = encodeSnap(lsn, state); disk.fsyncs++; }
                    case "rename" -> { disk.snap = disk.tmp; disk.tmp = null; }   // atomic on a real file system, as I know it
                    default -> disk.log.removeIf(l -> { Rec r = decode(l, true); return r != null && r.lsn() <= lsn; });
                }
                if (crashAfter == i + 1) return "k" + lsn + "! " + crash(0, 0);
            }
            return "k" + lsn;
        }
        String crash(int keep, int torn) { disk.crash(keep, torn); recover(); return "r" + (nextLsn - 1); }
        // ---- the steps that the mutants below override
        protected boolean fsyncBeforeAck() { return true; }
        protected boolean checkCrc() { return true; }
        protected boolean cutTornTail() { return true; }
        protected String[] steps() { return new String[]{"tmp", "rename", "truncate"}; }
        protected boolean replays(long lsn, long snapLsn) { return lsn > snapLsn; }
        protected long lsnAfterRecovery(long last) { return last + 1; }
        protected boolean applyAtWrite() { return false; }
        protected List<Op> toLog(List<Op> ops) { return ops; }
    }

    static final class Tx {                                                     // buffers its writes; nothing reaches the store before commit
        final Store s; final List<Op> ops = new ArrayList<>(); boolean done;
        Tx(Store s) { this.s = s; }
        void ensureOpen() { if (done) throw new IllegalStateException("finished"); }
        String get(String k) {
            ensureOpen(); checkKey(k); Map<String, Long> view = new HashMap<>();
            if (s.state.containsKey(k)) view.put(k, s.state.get(k));
            if (!s.applyAtWrite()) for (Op o : ops) if (o.key().equals(k)) apply(view, o);
            return view.containsKey(k) ? String.valueOf(view.get(k)) : "-";
        }
        void set(String k, long v) { write(new Op('s', k, v)); }
        void add(String k, long n) { write(new Op('a', k, n)); }
        void delete(String k) { write(new Op('d', k, 0)); }
        void write(Op o) { ensureOpen(); checkKey(o.key()); ops.add(o); if (s.applyAtWrite()) apply(s.state, o); }
        long commit() { ensureOpen(); return s.submit(this); }
        void abort() { ensureOpen(); done = true; }
        static void checkKey(String k) { if (k == null || !k.matches("[a-z0-9]+")) throw new IllegalArgumentException("bad key " + k); }
    }

    // ---- mutants: each breaks one rule
    static class AckBeforeFsync extends Store { AckBeforeFsync(Disk d) { super(d); } protected boolean fsyncBeforeAck() { return false; } }
    static class NoChecksum extends Store { NoChecksum(Disk d) { super(d); } protected boolean checkCrc() { return false; } }
    static class KeepsTornTail extends Store { KeepsTornTail(Disk d) { super(d); } protected boolean cutTornTail() { return false; } }
    static class TruncateFirst extends Store { TruncateFirst(Disk d) { super(d); } protected String[] steps() { return new String[]{"truncate", "tmp", "rename"}; } }
    static class ReplaysSnapshotLsn extends Store { ReplaysSnapshotLsn(Disk d) { super(d); } protected boolean replays(long l, long s) { return l >= s; } }
    static class LsnFromLineCount extends Store { LsnFromLineCount(Disk d) { super(d); } protected long lsnAfterRecovery(long last) { return disk.log.size() + 1; } }
    static class WritesInPlace extends Store { WritesInPlace(Disk d) { super(d); } protected boolean applyAtWrite() { return true; } }
    static class DeleteNotLogged extends Store {
        DeleteNotLogged(Disk d) { super(d); }
        protected List<Op> toLog(List<Op> ops) { return ops.stream().filter(o -> o.kind() != 'd').toList(); }
    }
    static final Function<Disk, Store> REAL = Store::new;

    // ---- a scripted run, ops separated by ";": "B t" begin, "W t k v" set, "I t k n" add, "D t k" delete, "R t k" read in t,
    //      "C t" commit (queued), "X t" abort, "F" flush, "G k" read acknowledged state, "K" checkpoint ("K1"/"K2" crash after step 1/2),
    //      "Z keep torn" crash and recover, "L" durable log lines, "S" fsyncs so far
    static String script(Function<Disk, Store> f, String ops) {
        Disk d = new Disk(); Store s = f.apply(d); Map<String, Tx> txs = new HashMap<>(); StringJoiner out = new StringJoiner(" ");
        for (String op : ops.split(";")) {
            String[] p = op.trim().split(" ");
            try {
                switch (p[0]) {
                    case "F" -> out.add("f" + s.flush());
                    case "G" -> out.add(s.state.containsKey(p[1]) ? String.valueOf(s.state.get(p[1])) : "-");
                    case "K" -> out.add(s.checkpoint(0));
                    case "K1", "K2" -> { out.add(s.checkpoint(p[0].charAt(1) - '0')); txs.clear(); }
                    case "Z" -> { out.add(s.crash(Integer.parseInt(p[1]), Integer.parseInt(p[2]))); txs.clear(); }
                    case "L" -> out.add("log:" + d.log.size());
                    case "S" -> out.add("fsyncs:" + d.fsyncs);
                    case "B" -> { Tx old = txs.get(p[1]); if (old != null && !old.done) { out.add("ERR " + p[1] + " is open"); continue; }
                                  txs.put(p[1], new Tx(s)); out.add("ok"); }
                    default -> {
                        Tx t = txs.get(p[1]); if (t == null) { out.add("ERR no " + p[1]); continue; }
                        switch (p[0]) {
                            case "W" -> { t.set(p[2], Long.parseLong(p[3])); out.add("ok"); }
                            case "I" -> { t.add(p[2], Long.parseLong(p[3])); out.add("ok"); }
                            case "D" -> { t.delete(p[2]); out.add("ok"); }
                            case "R" -> out.add(t.get(p[2]));
                            case "C" -> { long l = t.commit(); out.add(l < 0 ? "c-" : "q" + l); }
                            default -> { t.abort(); out.add("aborted"); }
                        }
                    }
                }
            } catch (IllegalArgumentException | IllegalStateException e) { out.add("ERR " + e.getMessage()); }
        }
        return out.toString();
    }

    // the model: no strings, no CRC; the disk is a list of record objects with a "torn" flag, and recovery is a fold over them
    static final class MRec { final long lsn; final List<Object[]> ops; final boolean torn; MRec(long l, List<Object[]> o, boolean t) { lsn = l; ops = o; torn = t; } }
    static void mApply(Map<String, Long> m, Object[] o) {
        String k = (String) o[1]; long n = (long) o[2];
        if (o[0].equals("W")) m.put(k, n); else if (o[0].equals("I")) m.put(k, m.getOrDefault(k, 0L) + n); else m.remove(k);
    }
    static String model(String ops) {
        List<MRec> durable = new ArrayList<>(), pend = new ArrayList<>(); Map<String, Long> snap = new HashMap<>(); long snapLsn = 0;
        Map<String, Long> acked = new HashMap<>(); long lastAcked = 0, next = 1; int fsyncs = 0;
        Map<String, List<Object[]>> open = new HashMap<>(); Set<String> finished = new HashSet<>(); List<String> out = new ArrayList<>();
        for (String op : ops.split(";")) {
            String[] p = op.trim().split(" ");
            String c = p[0];
            if (c.equals("Z") || c.equals("K1") || c.equals("K2") || c.equals("K")) {
                String pre = "";
                if (!c.equals("Z")) {
                    int stop = c.equals("K") ? 3 : c.charAt(1) - '0'; pre = "k" + lastAcked;
                    if (stop >= 2) { snap = new HashMap<>(acked); snapLsn = lastAcked; fsyncs++; }
                    else fsyncs++;                                              // the temp file was written and fsynced, then lost
                    if (stop == 3) { final long sl = snapLsn; durable.removeIf(r -> r.lsn <= sl); out.add(pre); continue; }
                    pre += "! ";
                }
                int keep = c.equals("Z") ? Integer.parseInt(p[1]) : 0, torn = c.equals("Z") ? Integer.parseInt(p[2]) : 0;
                for (int i = 0; i < pend.size(); i++) {
                    if (i < keep) { durable.add(pend.get(i)); continue; }
                    if (torn > 0) durable.add(new MRec(pend.get(i).lsn, pend.get(i).ops, true));
                    break;
                }
                pend.clear(); acked = new HashMap<>(snap); long last = snapLsn; int cut = durable.size();
                for (int i = 0; i < durable.size(); i++) {
                    MRec r = durable.get(i); if (r.torn) { cut = i; break; }
                    if (r.lsn > snapLsn) for (Object[] o : r.ops) mApply(acked, o);
                    last = Math.max(last, r.lsn);
                }
                durable = new ArrayList<>(durable.subList(0, cut)); lastAcked = last; next = last + 1;
                for (String t : open.keySet()) finished.remove(t);
                open.clear(); finished.clear();
                out.add(pre + "r" + last); continue;
            }
            switch (c) {
                case "F" -> {
                    if (pend.isEmpty() || pend.get(pend.size() - 1).lsn <= lastAcked) { out.add("f0"); continue; }
                    int n = 0; fsyncs++;
                    for (MRec r : pend) { durable.add(r); if (r.lsn > lastAcked) { for (Object[] o : r.ops) mApply(acked, o); lastAcked = r.lsn; n++; } }
                    pend.clear(); out.add("f" + n); continue;
                }
                case "G" -> { out.add(acked.containsKey(p[1]) ? String.valueOf(acked.get(p[1])) : "-"); continue; }
                case "L" -> { out.add("log:" + durable.size()); continue; }
                case "S" -> { out.add("fsyncs:" + fsyncs); continue; }
                case "B" -> { if (open.containsKey(p[1])) { out.add("ERR " + p[1] + " is open"); continue; } open.put(p[1], new ArrayList<>()); finished.remove(p[1]); out.add("ok"); continue; }
                default -> {}
            }
            if (!open.containsKey(p[1]) && !finished.contains(p[1])) { out.add("ERR no " + p[1]); continue; }
            if (finished.contains(p[1])) { out.add("ERR finished"); continue; }
            List<Object[]> w = open.get(p[1]);
            if ((c.equals("W") || c.equals("I") || c.equals("D") || c.equals("R")) && !p[2].matches("[a-z0-9]+")) { out.add("ERR bad key " + p[2]); continue; }
            switch (c) {
                case "W", "I" -> { w.add(new Object[]{c, p[2], Long.parseLong(p[3])}); out.add("ok"); }
                case "D" -> { w.add(new Object[]{c, p[2], 0L}); out.add("ok"); }
                case "R" -> { Map<String, Long> v = new HashMap<>(); if (acked.containsKey(p[2])) v.put(p[2], acked.get(p[2]));
                              for (Object[] o : w) if (o[1].equals(p[2])) mApply(v, o); out.add(v.containsKey(p[2]) ? String.valueOf(v.get(p[2])) : "-"); }
                case "C" -> { open.remove(p[1]); finished.add(p[1]);
                              if (w.isEmpty()) out.add("c-"); else { pend.add(new MRec(next, w, false)); out.add("q" + next++); } }
                default -> { open.remove(p[1]); finished.add(p[1]); out.add("aborted"); }
            }
        }
        return String.join(" ", out);
    }
    static String randomOps(Random r) {                                         // 2 lanes of whole transactions, interleaved with flushes, checkpoints and crashes
        String[] tx = {"p", "q"}, keys = {"x", "y", "z"}; List<Deque<String>> lanes = new ArrayList<>();
        for (String t : tx) {
            Deque<String> d = new ArrayDeque<>();
            for (int b = 0, blocks = 1 + r.nextInt(5); b < blocks; b++) {
                d.add("B " + t);
                for (int i = 0, n = 1 + r.nextInt(4); i < n; i++) {
                    String k = keys[r.nextInt(3)];
                    d.add(switch (r.nextInt(8)) { case 0, 1 -> "R " + t + " " + k; case 2, 3 -> "W " + t + " " + k + " " + r.nextInt(100);
                                                   case 4, 5 -> "I " + t + " " + k + " " + (1 + r.nextInt(50)); default -> "D " + t + " " + k; });
                }
                d.add(r.nextInt(5) == 0 ? "X " + t : "C " + t);
            }
            lanes.add(d);
        }
        List<String> ops = new ArrayList<>(); int[] tornLen = {0, 0, 5, 12, 20, 99};
        while (lanes.stream().anyMatch(d -> !d.isEmpty())) {
            Deque<String> d = lanes.get(r.nextInt(2)); if (!d.isEmpty()) ops.add(d.poll());
            switch (r.nextInt(16)) {
                case 0, 1, 2 -> ops.add("F");
                case 3 -> ops.add("G " + keys[r.nextInt(3)]);
                case 4 -> ops.add(new String[]{"K", "K1", "K2"}[r.nextInt(3)]);
                case 5 -> ops.add("Z " + r.nextInt(4) + " " + tornLen[r.nextInt(tornLen.length)]);
                case 6 -> ops.add(r.nextBoolean() ? "L" : "S");
                default -> {}
            }
        }
        ops.add("F"); ops.add("Z 0 0"); for (String k : keys) ops.add("G " + k); ops.add("L");
        return String.join(";", ops);
    }
    static boolean randomRun(Function<Disk, Store> f, long seed) {
        String ops = randomOps(new Random(seed)); String got;
        try { got = script(f, ops); } catch (Throwable t) { got = "THREW " + t; }
        return got.equals(model(ops));
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static boolean suite(Function<Disk, Store> f, boolean loud) {
        quiet = !loud; int f0 = failed;
        check("an acknowledged commit survives a crash; a commit never flushed is lost", script(f, "B a;W a x 5;C a;F;B b;W b x 7;C b;Z 0 0;G x").equals("ok ok q1 f1 ok ok q2 r1 5"));
        check("readers see acknowledged commits only; a transaction sees its own writes; abort leaves nothing",
            script(f, "B a;W a x 1;R a x;G x;C a;G x;F;G x;B b;I b x 4;X b;G x;S").equals("ok ok 1 - q1 - f1 1 ok ok aborted 1 fsyncs:1"));
        check("one fsync acknowledges a whole group of commits", script(f, "B a;W a x 1;C a;B b;I b x 2;C b;B c;I c x 3;C c;F;G x;S;L").equals("ok ok q1 ok ok q2 ok ok q3 f3 6 fsyncs:1 log:3"));
        check("a torn last record is detected by its checksum and dropped; a whole record before it is recovered",
            script(f, "B a;W a x 1;C a;B b;W b x 2;I b y 30;C b;Z 1 99;G x;G y;L").equals("ok ok q1 ok ok ok q2 r1 1 - log:1"));
        check("recovery cuts the torn tail, so commits written after it survive the next crash",
            script(f, "B a;W a x 1;C a;B b;W b x 2;C b;Z 1 99;B c;W c z 9;C c;F;Z 0 0;G z;L").equals("ok ok q1 ok ok q2 r1 ok ok q2 f1 r2 9 log:2"));
        check("checkpoint: snapshot, then drop covered log lines; recovery = snapshot + newer records",
            script(f, "B a;W a x 1;C a;B b;I b x 2;C b;F;K;L;B c;I c x 4;C c;F;Z 0 0;G x;L").equals("ok ok q1 ok ok q2 f2 k2 log:0 ok ok q3 f1 r3 7 log:1"));
        check("a crash after the temp snapshot is written recovers from the old state and the full log",
            script(f, "B a;W a x 1;C a;B b;I b x 2;C b;F;K1;G x;L").equals("ok ok q1 ok ok q2 f2 k2! r2 3 log:2"));
        check("a crash after the rename doesn't apply a record twice that the snapshot already holds",
            script(f, "B a;I a x 5;C a;F;B b;I b x 1;C b;F;K2;G x;L").equals("ok ok q1 f1 ok ok q2 f1 k2! r2 6 log:2"));
        check("LSNs keep growing after recovering from a snapshot with an empty log",
            script(f, "B a;W a x 1;C a;F;K;Z 0 0;B b;W b y 2;C b;F;Z 0 0;G y").equals("ok ok q1 f1 k1 r1 ok ok q2 f1 r2 2"));
        check("a delete is logged, so the key stays deleted after a crash", script(f, "B a;W a x 1;C a;F;B b;D b x;C b;F;Z 0 0;G x").equals("ok ok q1 f1 ok ok q2 f1 r2 -"));
        check("finished transactions, open names, unknown names, empty commits and bad keys are refused",
            script(f, "B a;C a;W a x 1;B b;B b;R z x;W b k,y 1;X b;X b").equals("ok c- ERR finished ok ERR b is open ERR no z ERR bad key k,y aborted ERR finished")
            && throwsIae(() -> new Tx(f.apply(new Disk())).set(" ", 1)));
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("2,000 random scripts (2 transactions, 3 keys, flushes, checkpoints, crashes with torn tails) match the model", ok); }
        quiet = false; return failed == f0;
    }
    static boolean throwsIae(Runnable r) { try { r.run(); return false; } catch (IllegalArgumentException e) { return true; } }

    public static void main(String[] args) {
        System.out.println("demo: two accounts, a transfer acknowledged, then two more commits written but not flushed when the power goes");
        Disk d = new Disk(); Store s = new Store(d);
        Tx t0 = new Tx(s); t0.set("alice", 100); t0.set("bob", 100); t0.commit();
        Tx t1 = new Tx(s); t1.add("alice", -30); t1.add("bob", 30); t1.commit(); System.out.println("  flush acknowledged " + s.flush() + " commits with one fsync");
        Tx t2 = new Tx(s); t2.add("alice", -20); t2.add("bob", 20); t2.commit();
        Tx t3 = new Tx(s); t3.add("bob", -5); t3.set("carol", 5); t3.commit();
        System.out.println("  durable log:  " + d.log); System.out.println("  OS cache:     " + d.pending);
        System.out.println("  crash: the OS had written the first pending line and 15 chars of the second -> " + s.crash(1, 15));
        System.out.println("  log after recovery: " + d.log + "  state: " + s.state);
        System.out.println("tests on the real design:");
        boolean ok = suite(REAL, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Function<Disk, Store>> muts = new LinkedHashMap<>();
        muts.put("AckBeforeFsync", AckBeforeFsync::new); muts.put("NoChecksum", NoChecksum::new); muts.put("KeepsTornTail", KeepsTornTail::new);
        muts.put("TruncateFirst", TruncateFirst::new); muts.put("ReplaysSnapshotLsn", ReplaysSnapshotLsn::new); muts.put("LsnFromLineCount", LsnFromLineCount::new);
        muts.put("WritesInPlace", WritesInPlace::new); muts.put("DeleteNotLogged", DeleteNotLogged::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(mu.getValue(), sd)) bad++;
            alone.append(String.format("  %-20s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(REAL, sd)) realBad++;
        System.out.println("  real design          fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: two accounts, a transfer acknowledged, then two more commits written but not flushed when the power goes
  flush acknowledged 2 commits with one fsync
  durable log:  [1|848f508b|s:alice=100,s:bob=100, 2|b153c744|a:alice=-30,a:bob=30]
  OS cache:     [3|7eee4d05|a:alice=-20,a:bob=20, 4|1625d69c|a:bob=-5,s:carol=5]
  crash: the OS had written the first pending line and 15 chars of the second -> r3
  log after recovery: [1|848f508b|s:alice=100,s:bob=100, 2|b153c744|a:alice=-30,a:bob=30, 3|7eee4d05|a:alice=-20,a:bob=20]  state: {alice=50, bob=150}
tests on the real design:
  PASS an acknowledged commit survives a crash; a commit never flushed is lost
  PASS readers see acknowledged commits only; a transaction sees its own writes; abort leaves nothing
  PASS one fsync acknowledges a whole group of commits
  PASS a torn last record is detected by its checksum and dropped; a whole record before it is recovered
  PASS recovery cuts the torn tail, so commits written after it survive the next crash
  PASS checkpoint: snapshot, then drop covered log lines; recovery = snapshot + newer records
  PASS a crash after the temp snapshot is written recovers from the old state and the full log
  PASS a crash after the rename doesn't apply a record twice that the snapshot already holds
  PASS LSNs keep growing after recovering from a snapshot with an empty log
  PASS a delete is logged, so the key stays deleted after a crash
  PASS finished transactions, open names, unknown names, empty commits and bad keys are refused
  PASS 2,000 random scripts (2 transactions, 3 keys, flushes, checkpoints, crashes with torn tails) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  AckBeforeFsync: killed (10 failing tests)
  NoChecksum: killed (3 failing tests)
  KeepsTornTail: killed (3 failing tests)
  TruncateFirst: killed (3 failing tests)
  ReplaysSnapshotLsn: killed (2 failing tests)
  LsnFromLineCount: killed (3 failing tests)
  WritesInPlace: killed (2 failing tests)
  DeleteNotLogged: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  AckBeforeFsync       fails 1,330 of 2,000 random runs
  NoChecksum           fails 100 of 2,000 random runs
  KeepsTornTail        fails 133 of 2,000 random runs
  TruncateFirst        fails 956 of 2,000 random runs
  ReplaysSnapshotLsn   fails 167 of 2,000 random runs
  LsnFromLineCount     fails 487 of 2,000 random runs
  WritesInPlace        fails 1,269 of 2,000 random runs
  DeleteNotLogged      fails 409 of 2,000 random runs
  real design          fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts behind the programs, and what they cost.
>
> **Picture:** the tools in the clerk's drawer.

| Built-in | What it does | Used for |
|---|---|---|
| `java.util.zip.CRC32` | a 32-bit cyclic redundancy check over bytes; `getValue()` returns it as a long | the per-record checksum |
| `String.split("\\|", 3)` | splits into at most 3 parts, so `\|` inside the third part (none here) would be kept | parsing `lsn\|crc\|ops` |
| `record Op`, `record Rec` | immutable values with equals and toString | ops and decoded records |
| `List.copyOf` | an unmodifiable copy | freezing a transaction's ops at commit |
| `List.subList(i, n).clear()` | removes a range in one call | cutting the log at the first bad line |
| `FileChannel.write` / `force(false)` | `write` goes to the OS page cache; `force` asks the OS to put the file's data on the device (`false` skips metadata such as modification time) | the race's real log |
| `FileChannel.truncate` | cuts a file to a length | simulating a torn last record on a real file |
| `synchronized` + `wait` / `notifyAll` | a monitor: one thread inside, others sleep until notified | group commit's leader and followers |
| `Files.createTempDirectory`, `deleteIfExists` | a fresh directory under `/tmp`, removed at the end | the race cleans up after itself |

## 9. Dry run of the demo and two tests
> **In one line:** follow the lines on the disk.
>
> **Picture:** the receipt book's last page, line by line.

**Demo:** commits 1 (alice = 100, bob = 100) and 2 (move 30) are acknowledged by one fsync, so they're in the durable log. Commits 3 (move 20) and 4 (bob −5, carol = 5) were written but not flushed: they sit in the OS cache. The power goes; the OS happened to have written line 3 and the first 15 characters of line 4 (`4|1625d69c|a:bo`). Recovery reads line 1 and line 2, then line 3: its CRC matches, so it's applied even though nobody acknowledged it (allowed: its caller never heard "committed", and it is whole). Line 4 fails its CRC, so it is cut. State: alice 50, bob 150, no carol; the next LSN is 4.

**Test "recovery cuts the torn tail, so commits written after it survive the next crash":**

| Step | Event | Durable log | Output |
|---|---|---|---|
| 1 | commit x=1 (LSN 1), commit x=2 (LSN 2), no flush | (both pending) | `q1 q2` |
| 2 | crash: line 1 written, line 2 torn | `1\|…\|s:x=1`, `2\|…\|s:x=` (cut) | |
| 3 | recovery: line 1 good, line 2 bad → cut | `1\|…` | `r1` |
| 4 | commit z=9 (LSN 2), flush | `1\|…`, `2\|…\|s:z=9` | `q2 f1` |
| 5 | crash with nothing pending; recovery | both lines good | `r2`, z = 9, `log:2` |

`KeepsTornTail` skips step 3's cut: the torn line stays, z=9 is written after it, and the next recovery stops at the torn line and loses z, an acknowledged commit.

**Test "a crash after the rename doesn't apply a record twice":** LSN 1 adds 5 to x and LSN 2 adds 1; both are flushed (x = 6). The checkpoint writes `2|x=6` to the temp file, renames it, and crashes before dropping the log. Recovery loads x = 6 at LSN 2 and skips both log lines (LSN ≤ 2), so x = 6. `ReplaysSnapshotLsn` uses `>=` and applies LSN 2 again: x = 7.

## 10. Concurrency: group commit on a real file
> **In one line:** eight threads commit and wait for durability; one fsync per commit against one fsync per batch.
>
> **Picture:** eight clerks sharing one receipt book: either each presses their own line in turn, or one presses the whole page for everyone waiting.

`WalRace` runs 8 threads, each committing 2,500 transactions (add 1 to its own counter and to `total`) and waiting until the commit is durable. **fsync per commit** holds a lock across write + fsync. **Group commit** lets the first thread that finds no flush running take every queued line, write them, fsync once and wake everyone those lines covered, while new commits queue for the next batch. **No fsync** only writes, for scale. Afterwards the program reads its file back the way recovery would: every line's CRC, LSNs 1..20,000 with none missing, every counter right. Then it cuts the file 7 bytes short and reads it again. Ranges over 7 runs:

```java
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public class WalRace {                                                          // needs WalStore.java compiled alongside; writes real files and fsyncs them
    static final int THREADS = 8, PER_THREAD = 2_500;
    interface Log { long commit(List<WalStore.Op> ops) throws IOException; }   // returns once the record is durable (or, for "no fsync", written)

    static final class PerCommit implements Log {                               // lock, write, fsync, unlock: one fsync per commit
        final FileChannel ch; long next = 1; int fsyncs; PerCommit(FileChannel c) { ch = c; }
        public synchronized long commit(List<WalStore.Op> ops) throws IOException {
            long lsn = next++; write(ch, WalStore.encode(lsn, ops)); ch.force(false); fsyncs++; return lsn;
        }
    }
    static final class NoFsync implements Log {                                 // write only: fast, and a crash loses whatever the OS hadn't written
        final FileChannel ch; long next = 1; NoFsync(FileChannel c) { ch = c; }
        public synchronized long commit(List<WalStore.Op> ops) throws IOException { long lsn = next++; write(ch, WalStore.encode(lsn, ops)); return lsn; }
    }
    static final class Group implements Log {                                   // group commit: whoever finds no flush running writes and fsyncs everyone's lines
        final FileChannel ch; long next = 1, durable = 0; boolean flushing; int fsyncs; final List<String> buf = new ArrayList<>();
        Group(FileChannel c) { ch = c; }
        public long commit(List<WalStore.Op> ops) throws IOException {
            long lsn; List<String> mine = null;
            synchronized (this) {
                lsn = next++; buf.add(WalStore.encode(lsn, ops));
                while (durable < lsn) {
                    if (!flushing) { flushing = true; mine = new ArrayList<>(buf); buf.clear(); break; }   // become the leader for this batch
                    try { wait(); } catch (InterruptedException e) { throw new IOException(e); }
                }
                if (mine == null) return lsn;                                   // a leader already made it durable
            }
            while (true) {                                                      // leader: write and fsync outside the lock, so others can queue
                StringBuilder sb = new StringBuilder(); for (String l : mine) sb.append(l).append('\n');
                ch.write(ByteBuffer.wrap(sb.toString().getBytes(StandardCharsets.UTF_8))); ch.force(false);
                synchronized (this) {
                    fsyncs++; durable = Math.max(durable, lsnOf(mine.get(mine.size() - 1))); notifyAll();
                    if (durable >= lsn) { flushing = false; notifyAll(); return lsn; }
                    mine = new ArrayList<>(buf); buf.clear();                   // my own line was not in that batch: flush the next one too
                }
            }
        }
        static long lsnOf(String line) { return Long.parseLong(line.substring(0, line.indexOf('|'))); }
    }
    static void write(FileChannel ch, String line) throws IOException { ch.write(ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.UTF_8))); }

    static String run(String name, Path dir, int mode) throws Exception {
        Path f = dir.resolve("wal-" + mode + ".log");
        try (FileChannel ch = FileChannel.open(f, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            Log log = mode == 0 ? new PerCommit(ch) : mode == 1 ? new Group(ch) : new NoFsync(ch);
            ExecutorService pool = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1); List<Future<?>> fs = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                final String me = "c" + t;
                fs.add(pool.submit(() -> { go.await(); for (int i = 0; i < PER_THREAD; i++) log.commit(List.of(new WalStore.Op('a', me, 1), new WalStore.Op('a', "total", 1))); return null; }));
            }
            long t0 = System.nanoTime(); go.countDown(); for (Future<?> x : fs) x.get(); long ns = System.nanoTime() - t0; pool.shutdown();
            int fsyncs = log instanceof PerCommit p ? p.fsyncs : log instanceof Group g ? g.fsyncs : 0;
            // read the file back as recovery would: every line must pass its checksum, LSNs 1..N with none missing, every count right
            List<String> lines = Files.readAllLines(f); Map<String, Long> state = new TreeMap<>(); Set<Long> lsns = new TreeSet<>(); int bad = 0;
            for (String l : lines) { WalStore.Rec r = WalStore.decode(l, true); if (r == null) { bad++; continue; } lsns.add(r.lsn()); for (WalStore.Op o : r.ops()) WalStore.apply(state, o); }
            int n = THREADS * PER_THREAD; boolean countsOk = state.getOrDefault("total", 0L) == n;
            for (int t = 0; t < THREADS; t++) countsOk &= state.getOrDefault("c" + t, 0L) == PER_THREAD;
            boolean lsnOk = lsns.size() == n && lsns.iterator().next() == 1 && ((TreeSet<Long>) lsns).last() == n;
            ch.truncate(Files.size(f) - 7);                                     // as if a crash tore the last record: drop its final 7 bytes
            int valid = 0; boolean tornSeen = false;
            for (String l : Files.readAllLines(f)) { if (WalStore.decode(l, true) == null) { tornSeen = true; break; } valid++; }
            double ms = ns / 1e6;
            return String.format("%-36s %,6.0f ms  %,8.0f commits/s  fsyncs %,5d  (%5.1f commits per fsync)  file: %,d lines, %d bad, LSNs 1..%,d %s, counts %s; cut 7 bytes short: %,d records recovered, last line %s",
                name, ms, n / (ms / 1000), fsyncs, fsyncs == 0 ? 0.0 : n / (double) fsyncs, lines.size(), bad, n, lsnOk ? "complete" : "BROKEN", countsOk ? "right" : "WRONG", valid, tornSeen ? "rejected by its checksum" : "NOT DETECTED");
        } finally { Files.deleteIfExists(f); }
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("walrace");
        try {
            System.out.printf("%d threads x %,d commits each = %,d commits on a real file (ext4); a commit returns only when its record is durable%n", THREADS, PER_THREAD, THREADS * PER_THREAD);
            System.out.println(run("fsync per commit (lock held)", dir, 0));
            System.out.println(run("group commit (one fsync per batch)", dir, 1));
            System.out.println(run("no fsync (not durable; for scale)", dir, 2));
        } finally { Files.deleteIfExists(dir); }
    }
}
```

Real output (JDK 21):

```text
8 threads x 2,500 commits each = 20,000 commits on a real file (ext4); a commit returns only when its record is durable
fsync per commit (lock held)          1,702 ms    11,753 commits/s  fsyncs 20,000  (  1.0 commits per fsync)  file: 20,000 lines, 0 bad, LSNs 1..20,000 complete, counts right; cut 7 bytes short: 19,999 records recovered, last line rejected by its checksum
group commit (one fsync per batch)      437 ms    45,736 commits/s  fsyncs 4,963  (  4.0 commits per fsync)  file: 20,000 lines, 0 bad, LSNs 1..20,000 complete, counts right; cut 7 bytes short: 19,999 records recovered, last line rejected by its checksum
no fsync (not durable; for scale)        36 ms   559,200 commits/s  fsyncs     0  (  0.0 commits per fsync)  file: 20,000 lines, 0 bad, LSNs 1..20,000 complete, counts right; cut 7 bytes short: 19,999 records recovered, last line rejected by its checksum
```

| 8 threads, 20,000 commits | Time | Commits/s | fsyncs | Commits per fsync |
|---|---|---|---|---|
| fsync per commit | 1,578–1,764 ms | 11,336–12,672 | 20,000 | 1.0 |
| group commit | 347–437 ms | 45,736–57,693 | 4,819–4,973 | 4.0–4.2 |
| no fsync (not durable) | 28–36 ms | 559,200–714,292 | 0 | – |

- **Group commit was 3.8–4.6× faster in the same run,** with the same guarantee: no thread returned before its record was on disk.
- **Why about 4 per batch with 8 threads:** as I read it, while the leader fsyncs one batch, the others queue the next, so roughly half the threads land in each batch. More threads, or a slower disk, make batches bigger, as I know it, so group commit gains more where fsync is slower.
- **No fsync was 559,200–714,292 commits/s:** the gap to group commit is the price of durability on this disk. Some systems offer exactly this trade as a setting (PostgreSQL's `synchronous_commit = off`, Kafka's acknowledgement and flush settings, as I know them): fast, with a window of acknowledged data a crash can lose.
- **Every file read back whole:** 20,000 lines, 0 bad, LSNs complete and counters right in all 3 modes in all 7 runs. With the last 7 bytes cut off, 19,999 records were recovered and the last line failed its CRC each time.
- **The leader writes outside the lock:** commits keep queueing during the fsync. Holding the lock across the fsync, as the per-commit version does, is what makes it slow.

## 11. Extensibility: likely follow-ups
> **In one line:** the questions that come after "it works".
>
> **Picture:** the next tickets on the storage team's board.

- **Log segments:** split the log into files of fixed size; a checkpoint deletes whole old segments instead of rewriting one file. Kafka and RocksDB do this, as I know them.
- **Pages and undo:** a database that writes changed pages to disk before commit (to free memory) must log undo information too, and recovery redoes then undoes (ARIES, as I know it). Our redo-only log needs no undo because nothing reaches the state before commit.
- **Replication:** ship log records to followers; a commit is acknowledged when a majority has them durable (Raft, etcd, as I know them). The log is the replication stream.
- **Flush policy:** flush when the queue reaches N records or after T ms, whichever comes first, so a lone commit isn't kept waiting.
- **fsync failures:** if fsync reports an error, the safe move is to crash and recover rather than retry, because the OS may have dropped the dirty pages (the PostgreSQL "fsyncgate" discussion of 2018, as I know it).
- **Directory fsync:** after creating or renaming a file, fsync the directory too, or the rename itself may not survive a crash on some file systems, as I know them.

## 12. Common mistakes
> **In one line:** the slips that lose data or corrupt recovery.
>
> **Picture:** the warning signs on the storage room door.

- **Acknowledging after `write()` instead of after fsync:** `AckBeforeFsync` failed 10 of 12 tests and 1,330 of 2,000 random scripts.
- **Trusting records without a checksum:** a torn `a:y=30` reads as `a:y=3` and is applied (`NoChecksum`).
- **Not truncating the torn tail:** the next recovery stops at the old garbage and loses everything written after it (`KeepsTornTail`).
- **Truncating the log before the snapshot is safely in place:** a crash in between loses the data (`TruncateFirst`, 956 of 2,000 random scripts).
- **Replaying the record the snapshot already contains:** increments double (`ReplaysSnapshotLsn`).
- **Deriving the next LSN from the number of log lines:** after a checkpoint empties the log, LSNs repeat and recovery skips the new records (`LsnFromLineCount`).
- **Applying writes before commit:** readers see uncommitted data and abort can't undo it (`WritesInPlace`).
- **Forgetting to log one kind of change:** deletes applied in memory but not logged come back after a crash (`DeleteNotLogged`).

## 13. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the closing checklist.

- [ ] Ack only after fsync; readers see only acknowledged commits.
- [ ] One record per transaction (or a commit record), each with a CRC and an LSN.
- [ ] Recovery: snapshot, replay LSN > snapshot, stop at the first bad record, truncate there, next LSN = highest + 1.
- [ ] Checkpoint: temp file + fsync, rename, then truncate; leftover temp files deleted on start-up.
- [ ] A crash at every step (before flush, mid-record, after each checkpoint step) is tested.
- [ ] Unacknowledged commits may appear after recovery, whole; callers must not assume either way (idempotency keys, Day 46).
- [ ] Group commit so fsyncs < commits under load.
- [ ] Bad input (blank keys, finished transactions) refused.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **What is a write-ahead log?** An append-only file where each change is recorded, and made durable, before the change counts as committed; after a crash, replaying it rebuilds the state.
2. **Why "write-ahead"?** The log record must reach disk before the data it describes is considered changed, so the log is never behind.
3. **When can a commit be acknowledged?** After fsync of its record returns, not after `write()`, which only reaches the OS cache.
4. **Isn't an fsync per commit too slow?** Group commit: one fsync covers every commit waiting. The race got 3.8–4.6× with 8 threads.
5. **What can a crash leave in the log?** Whole records (acknowledged or not), then possibly one torn record; nothing valid after it.
6. **How does recovery find the torn record?** Each record has a checksum; the first record that fails it ends the log, and the log is truncated there.
7. **Can a commit that was never acknowledged survive?** Yes, if its record reached disk whole. The client didn't hear "committed", so it must retry safely (idempotency).
8. **Why checkpoints?** To bound the log and the recovery time: start from a snapshot and replay only newer records.
9. **How is a checkpoint crash-safe?** Temp file, fsync, atomic rename, then truncate; at every moment one complete copy exists.
10. **Why LSNs?** To skip exactly the records a snapshot already holds, which matters for non-idempotent ops like add.
11. **Redo or undo?** Our log holds only committed changes, so recovery only redoes. Databases that write uncommitted pages need undo too.
12. **How would you test it?** Simulate the disk so crashes are exact (keep N pending lines, tear the next), script each rule, compare random scripts with an independent model, and plant a mutant for each rule.

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"After a power cut, orders confirmed to customers are missing."** Commits were acknowledged before fsync (or the disk's write cache lied about durability). Ack after fsync, use group commit to keep speed, and check that the disk honours flushes.
2. **"The service won't start after a crash: 'corrupt record'."** Recovery treats a torn tail as fatal. Stop at the first bad record, truncate, start; alert only if the bad record isn't the last.
3. **"Recovery takes 40 minutes."** The log is never checkpointed. Checkpoint every N MB or minutes and drop covered segments.
4. **"A counter is higher after every restart."** Replay includes records the snapshot already holds; replay strictly after the snapshot's LSN.
5. **"Commits got 4× slower after moving to a cloud disk."** fsync is slower there. Bigger group commit batches, or a flush window of a millisecond or two, as long as no ack precedes the fsync.
6. **"Some records written after a crash vanished at the next crash."** The torn tail from the first crash wasn't truncated, so the new records sat after garbage. Truncate during recovery.

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Append the record, fsync, then apply and ack; readers see acked only.
- Group commit: one fsync per batch.
- Every record: LSN + CRC; recovery stops at the first bad one and truncates there.
- Replay only LSN > snapshot; next LSN = highest seen + 1.
- Checkpoint: temp + fsync, rename, then truncate.
- Unacked commits may survive whole; never in part.
