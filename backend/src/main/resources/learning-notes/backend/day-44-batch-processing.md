# Backend Day 44: Batch processing that survives crashes (chunks and the commit interval, what a commit really costs on disk, checkpoints and restart, why "write, then save the checkpoint" duplicates and "checkpoint, then write" loses, idempotent upserts, torn checkpoint files and atomic rename, skip and retry policies with a skip limit, finding the bad row by scanning or by halving, backpressure with bounded queues, the reader that hangs when the writer dies, and splitting a skewed job over workers)

**Goal:**
- Write a batch job (an import, an export, a nightly recalculation, a backfill) that can be killed at any moment and restarted without losing or duplicating a single row.
- Pick a chunk size from numbers rather than habit, handle bad rows and flaky writes with an explicit policy, keep memory flat with backpressure, and spread work over threads without breaking per-key order.
- Ready for: "How do you process 50 million rows safely?", "What happens if the job dies halfway?", "How do you make a batch job idempotent?", "How do you choose the commit interval?", "One bad row kills the whole nightly import; what do you do?", "Why does the import use 6 GB of heap?".

**How this was verified, honestly:**
- All six programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK: no database, no Spring Batch, no network. The "database" in §5 and §6 is a small in-memory model with explicit crash points, so every crash point can be tried; that is a model of a transactional store, not a real one.
- Four programs are deterministic (`Chunks`, `Restart`, `SkipRetry`, `Partition`: fixed seeds). Each printed identical output on 3 runs (the same md5). The output pasted below is the real output of the build run.
- Two programs measure time on this box and change every run: `Commit` (§4, real `FileChannel.force` calls on a temp file) and `Backpressure` (§7, real threads). Their ranges come from 7 runs. Disk numbers depend heavily on the disk; this box's disk is virtual, and other disks will differ, perhaps by a lot.
- **Two things I changed after a run showed them:**
  - My first `SkipRetry` table had the "no fault tolerance" and "retry only" policies fail at the same place, because a bad row in the second chunk came before any flaky write. I added a case with no bad rows, which shows what retries alone buy: without them the job died at chunk 8,301; with them it finished after 2 retries.
  - My first `Backpressure` version showed the bounded queue about 60% slower than the unbounded one. Handing items over one at a time makes the threads park and wake each other. A writer that takes batches with `drainTo` closed the gap (§7).
- Spring Batch, database bulk loaders and the other real systems in §10 are described **as I know them, not run**.
- Builds on backend [Day 4](day-04-transactions-and-isolation.md) (transactions), [Day 5](day-05-jdbc.md) (JDBC batching), [Day 26](day-26-performance-pools-virtual-threads.md) (thread pools), [Day 29](day-29-resilience-patterns.md) (retries with backoff), [Day 25](day-25-kafka-in-depth.md) (consumer offsets are checkpoints too) and [Day 40](day-40-java-io-nio.md) (files and `FileChannel`).

---

## 1. Simple explanation
> **In one line:** a batch job is a loop over many rows that must survive being killed: do the work in chunks, remember how far you got in the same step as the work itself, and decide in advance what to do with bad rows.
>
> **Picture:** moving house with boxes. You fill a box (a chunk), carry it to the van and tick it off the list (commit and checkpoint). If you get interrupted, you look at the list and continue from the next box. Ticking a box off before it is in the van loses it; carrying it without ticking it off means you might carry it twice.

- **Chunks:** process rows in groups (say 1,000) and commit once per group. One commit per row is slow; one commit for everything means a crash redoes everything and holds locks and memory for hours.
- **Checkpoints:** after each chunk, record where you are. The checkpoint and the chunk's output must be saved **together**, or the output must be safe to write twice (an upsert by key).
- **Bad rows:** retry errors that go away by themselves (a deadlock, a timeout); skip rows that can never succeed (a missing field), write them to a reject file, and stop the job if too many are bad.
- **Backpressure:** when reading is faster than writing, a bounded queue makes the reader wait instead of filling memory.
- **Parallel work:** split by key so each key stays on one worker, and balance by size, not by id range.

## 2. Key definitions
> **In one line:** the words used in every batch design review.
>
> **Picture:** the labels on the moving boxes and the checklist.

| Term | Meaning |
|---|---|
| Batch job | a program that processes a bounded set of data and ends (vs a service that runs forever) |
| Chunk / commit interval | the number of rows processed per transaction |
| Checkpoint | the saved position (last id, file offset, page token) to restart from |
| Restartable | can be stopped at any point and continued from the checkpoint |
| Idempotent write | writing the same row twice leaves the same result as once (upsert by a natural key) |
| At-least-once / exactly-once (effect) | every row is processed one or more times / the final data looks as if each was processed once |
| Torn write | a file left half-written by a crash |
| Atomic rename | replacing a file in one step, so readers see the old or the new content, never a mix |
| `fsync` / `force` | asking the OS to put written data on the disk itself, not just in memory |
| Transient error | an error that may succeed if retried (deadlock, lock timeout, connection reset) |
| Permanent error | an error that will fail every time (bad data, a constraint violation) |
| Skip / reject file | leaving a bad row out and recording it, with the reason, for a person to fix |
| Skip limit | the most rows a job may skip before it stops (a guard against a broken input file) |
| Scan / halve | ways to find the bad row in a failed chunk: one row per transaction, or binary splitting |
| Backpressure | a slow consumer slows the producer down (here: a full bounded queue blocks it) |
| Poison pill | a special item put in a queue to say "no more items" |
| Partitioning | splitting the input so several workers can run at once |
| Skew | a few keys owning most of the rows |
| Makespan | the time until the last worker finishes |

## 3. Chunk size: commits vs work redone
> **In one line:** a bigger chunk saves commits but loses more work on a crash and holds more locks and memory; past a few hundred rows the savings almost stop.
>
> **Picture:** carrying one plate per trip (slow) vs the whole cupboard at once (if you trip, everything breaks).

```java
import java.util.*;

public class Chunks {                                                           // chunk size (commit interval): commits, cost, and work redone after a crash
    public static void main(String[] args) {
        int rows = 100_000; long perRow = 1, perCommit = 200;                  // cost units: 1 per row written, 200 per commit (a round trip + a disk flush)
        System.out.println("a job of " + rows + " rows; cost = 1 per row + 200 per commit; a crash at a random row (1,000 seeded crash points):");
        System.out.printf("  %-6s %8s %10s %12s %14s %16s%n", "chunk", "commits", "cost", "vs chunk=1", "redone (avg)", "held in memory");
        long base = 0;
        for (int chunk : new int[]{1, 10, 100, 1_000, 10_000, 100_000}) {
            long commits = (rows + chunk - 1) / chunk, cost = rows * perRow + commits * perCommit; if (chunk == 1) base = cost;
            Random r = new Random(44); long redone = 0;
            for (int k = 0; k < 1_000; k++) { int crashAt = r.nextInt(rows); redone += crashAt % chunk; }   // rows done since the last commit are lost and redone
            System.out.printf("  %-6d %,8d %,10d %11.1f%% %,14.1f %,16d%n", chunk, commits, cost, 100.0 * cost / base, redone / 1000.0, chunk);
        }
        System.out.println("the average redone is about (chunk - 1) / 2: the work since the last commit.");
        System.out.println("lock time: a chunk of 10,000 updates keeps up to 10,000 rows locked until its commit; a chunk of 100 keeps 100.");
    }
}
```

Real output (JDK 21):

```text
a job of 100000 rows; cost = 1 per row + 200 per commit; a crash at a random row (1,000 seeded crash points):
  chunk   commits       cost   vs chunk=1   redone (avg)   held in memory
  1       100,000 20,100,000       100.0%            0.0                1
  10       10,000  2,100,000        10.4%            4.6               10
  100       1,000    300,000         1.5%           50.2              100
  1000        100    120,000         0.6%          512.4            1,000
  10000        10    102,000         0.5%        5,124.4           10,000
  100000        1    100,200         0.5%       50,764.4          100,000
the average redone is about (chunk - 1) / 2: the work since the last commit.
lock time: a chunk of 10,000 updates keeps up to 10,000 rows locked until its commit; a chunk of 100 keeps 100.
```

- With a commit costing 200 times a row, going from 1 to 100 rows per chunk cut the cost to **1.5%**; going on to 100,000 rows saved only another point (0.5%), while the work redone after a crash grew from about 50 rows to about 50,000.
- The redone work is about half a chunk on average: the rows done since the last commit.
- Big chunks have other costs that the table doesn't show: locks held until the commit (other users wait), memory for the chunk, and a long transaction that the database must keep undo data for. Typical values are 100 to 5,000, as I know it; measure with your own commit cost (§4).

## 4. What a commit costs: forcing data to disk
> **In one line:** a durable commit waits for the disk, which costs much more than writing a row; on this box one `force` cost about 70–110 µs.
>
> **Picture:** writing in a notebook is quick; walking to the safe to lock the notebook away after every line is not.

```java
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;

public class Commit {                                                           // real cost of making data durable: FileChannel.force after every N records
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("b44commit"); int records = 4_000; byte[] rec = new byte[100]; java.util.Arrays.fill(rec, (byte) 'x'); rec[99] = '\n';
        System.out.println(records + " records of 100 bytes, written to a file and forced to disk every N records (5 rounds; best and worst round):");
        try {
            for (int n : new int[]{1, 10, 100, 1_000, records}) {
                long best = Long.MAX_VALUE, worst = 0;
                for (int round = 0; round < 5; round++) {
                    Path f = dir.resolve("out" + n + "_" + round);
                    long t0 = System.nanoTime();
                    try (FileChannel ch = FileChannel.open(f, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                        for (int i = 1; i <= records; i++) { ch.write(ByteBuffer.wrap(rec)); if (i % n == 0) ch.force(false); }
                        ch.force(false);
                    }
                    long us = (System.nanoTime() - t0) / 1_000; best = Math.min(best, us); worst = Math.max(worst, us); Files.delete(f);
                }
                System.out.printf("  force every %-5d (%,5d forces): %,8d to %,8d microseconds in total, %6.2f to %6.2f per record%n", n, records / n, best, worst, (double) best / records, (double) worst / records);
            }
        } finally { Files.delete(dir); }
    }
}
```

Real output (JDK 21):

```text
4000 records of 100 bytes, written to a file and forced to disk every N records (5 rounds; best and worst round):
  force every 1     (4,000 forces):  301,993 to  441,720 microseconds in total,  75.50 to 110.43 per record
  force every 10    (  400 forces):   33,920 to   41,558 microseconds in total,   8.48 to  10.39 per record
  force every 100   (   40 forces):    6,610 to   17,594 microseconds in total,   1.65 to   4.40 per record
  force every 1000  (    4 forces):    2,820 to    4,167 microseconds in total,   0.71 to   1.04 per record
  force every 4000  (    1 forces):    2,855 to    4,419 microseconds in total,   0.71 to   1.10 per record
```

Over 7 runs (best and worst round of 5 in each run), per record:

| Force every | Forces | µs per record |
|---|---|---|
| 1 | 4,000 | 72.04–110.43 |
| 10 | 400 | 8.33–23.15 |
| 100 | 40 | 1.57–4.40 |
| 1,000 | 4 | 0.64–1.35 |
| 4,000 | 1 | 0.57–1.10 |

- Forcing after every 100-byte record was **roughly 100× slower** than forcing once at the end (65–195× between the extremes of the ranges). A database commit does at least one such flush of its log (unless configured not to), plus a network round trip, as I know it, which is why §3's model gives a commit the cost of 200 rows.
- The ratio, not the absolute number, is the lesson: a laptop SSD, a cloud volume and a spinning disk will each give different times, and some disks report a flush before the data is really safe.
- Don't "fix" slow commits by turning durability off (`synchronous_commit=off`, no fsync) unless losing the last moments of work is acceptable; use bigger chunks first.

## 5. Checkpoints and restart: crash after every step
> **In one line:** the chunk's output and the checkpoint must be saved in one step, or the output must be an upsert; any other order duplicates or loses rows.
>
> **Picture:** tick the box off the list in the same moment it goes into the van, or make carrying it twice harmless.

```java
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class Restart {                                                          // crash after every single step, restart from the checkpoint, and look at the result
    static final int ROWS = 1_000, CHUNK = 100;
    static final class Crash extends RuntimeException {}
    static final class Store { List<Integer> appended = new ArrayList<>(); Map<Integer, Integer> upserted = new TreeMap<>(); int checkpoint = 0; }
    static int steps, crashAfter;
    static void step() { if (++steps == crashAfter) throw new Crash(); }      // every write and every checkpoint is one step

    // one pass of the job, starting at the checkpoint; strategy: A write then checkpoint, B checkpoint then write, C like A but upsert, D one transaction
    static void run(Store s, char strategy) {
        for (int from = s.checkpoint; from < ROWS; from += CHUNK) {
            int to = Math.min(ROWS, from + CHUNK);
            if (strategy == 'B') { s.checkpoint = to; step(); }
            if (strategy == 'D') {                                              // the rows and the checkpoint commit together or not at all
                List<Integer> buf = new ArrayList<>(); for (int r = from + 1; r <= to; r++) { buf.add(r); step(); }
                s.appended.addAll(buf); s.checkpoint = to; step(); continue;
            }
            for (int r = from + 1; r <= to; r++) { if (strategy == 'C') s.upserted.put(r, r * 10); else s.appended.add(r); step(); }
            if (strategy == 'A' || strategy == 'C') { s.checkpoint = to; step(); }
        }
    }
    public static void main(String[] args) throws Exception {
        System.out.println(ROWS + " rows in chunks of " + CHUNK + "; a crash after each possible step (each row written, each checkpoint), then a restart from the checkpoint:");
        System.out.printf("  %-44s %6s %7s %15s %12s%n", "strategy", "crashes", "exact", "with duplicates", "with loss");
        String[] names = {"A write rows, then save checkpoint (append)", "B save checkpoint, then write rows", "C write rows, then checkpoint, rows upserted", "D rows + checkpoint in one transaction"};
        for (int k = 0; k < 4; k++) {
            char st = "ABCD".charAt(k); int total = 0, exact = 0, dupRuns = 0, lossRuns = 0, maxDup = 0, maxLoss = 0;
            steps = 0; crashAfter = -1; run(new Store(), st); int all = steps;     // how many steps a run without a crash takes
            for (int c = 1; c <= all; c++) {
                Store s = new Store(); steps = 0; crashAfter = c;
                try { run(s, st); } catch (Crash e) { /* the process died here */ }
                crashAfter = -1; run(s, st);                                    // restart
                Map<Integer, Integer> count = new HashMap<>();
                for (int r : st == 'C' ? s.upserted.keySet() : s.appended) count.merge(r, 1, Integer::sum);
                int dup = 0, lost = 0; for (int r = 1; r <= ROWS; r++) { int n = count.getOrDefault(r, 0); if (n == 0) lost++; else dup += n - 1; }
                total++; if (dup == 0 && lost == 0) exact++; if (dup > 0) dupRuns++; if (lost > 0) lossRuns++; maxDup = Math.max(maxDup, dup); maxLoss = Math.max(maxLoss, lost);
            }
            System.out.printf("  %-44s %,7d %,7d %,7d (max %3d) %,5d (max %2d)%n", names[k], total, exact, dupRuns, maxDup, lossRuns, maxLoss);
        }

        System.out.println("a torn checkpoint file (real files): the job is at row 900; the crash comes after 6 bytes of the new checkpoint are written");
        Path dir = Files.createTempDirectory("b44ckpt"); Path ck = dir.resolve("checkpoint");
        try {
            Files.writeString(ck, "lastRow=800\n");
            byte[] next = "lastRow=900\n".getBytes(StandardCharsets.US_ASCII);
            Files.write(ck, Arrays.copyOf(next, 6), StandardOpenOption.TRUNCATE_EXISTING);   // overwrite in place, then the crash
            System.out.println("  in place:       the file now holds \"" + Files.readString(ck).strip() + "\" -> " + parse(ck));
            Files.writeString(ck, "lastRow=800\n");
            Path tmp = dir.resolve("checkpoint.tmp");
            Files.write(tmp, Arrays.copyOf(next, 6));                           // the crash hits while writing the temp file
            System.out.println("  temp + rename:  the file still holds \"" + Files.readString(ck).strip() + "\" -> " + parse(ck) + " (the half-written temp file is ignored)");
            Files.write(tmp, next); Files.move(tmp, ck, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("  temp + rename, no crash: \"" + Files.readString(ck).strip() + "\" -> " + parse(ck));
        } finally { Files.deleteIfExists(dir.resolve("checkpoint.tmp")); Files.deleteIfExists(ck); Files.delete(dir); }
    }
    static String parse(Path p) throws Exception {
        String s = Files.readString(p).strip();
        if (!s.matches("lastRow=\\d+")) return "unreadable: a strict job stops; a lenient one starts again at row 0 and redoes 900 rows";
        return "restart after row " + s.substring(8);
    }
}
```

Real output (JDK 21):

```text
1000 rows in chunks of 100; a crash after each possible step (each row written, each checkpoint), then a restart from the checkpoint:
  strategy                                     crashes   exact with duplicates    with loss
  A write rows, then save checkpoint (append)    1,010      10   1,000 (max 100)     0 (max  0)
  B save checkpoint, then write rows             1,010      10       0 (max   0) 1,000 (max 100)
  C write rows, then checkpoint, rows upserted   1,010   1,010       0 (max   0)     0 (max  0)
  D rows + checkpoint in one transaction         1,010   1,010       0 (max   0)     0 (max  0)
a torn checkpoint file (real files): the job is at row 900; the crash comes after 6 bytes of the new checkpoint are written
  in place:       the file now holds "lastRo" -> unreadable: a strict job stops; a lenient one starts again at row 0 and redoes 900 rows
  temp + rename:  the file still holds "lastRow=800" -> restart after row 800 (the half-written temp file is ignored)
  temp + rename, no crash: "lastRow=900" -> restart after row 900
```

- Each strategy was crashed after **every one of its 1,010 steps** (1,000 row writes and 10 checkpoints), then restarted from its checkpoint.
- **A (write, then checkpoint, appending):** only the 10 crashes that came right after a checkpoint were exact; the other 1,000 left duplicates, up to 100 rows (a whole chunk written again).
- **B (checkpoint, then write):** the mirror image: 1,000 crash points lost rows, up to a whole chunk. Losing data silently is worse than duplicating it.
- **C (A with upserts):** the same order as A, but writing a row twice just overwrites it, so all 1,010 were exact. This is at-least-once processing with an idempotent write: the most common practical answer.
- **D (one transaction):** rows and checkpoint commit together (for example a `job_progress` table in the same database as the output). Also 1,010 of 1,010 exact.
- **Torn checkpoint files:** overwriting the checkpoint in place left `lastRo` after the simulated crash (only the first 6 bytes written), which a strict job can't parse and a lenient one reads as "start from 0". Writing a temp file and renaming it over the old one with `ATOMIC_MOVE` left the old checkpoint intact. For full durability you would also `force` the temp file before the rename and sync the directory after it, as I know it; the program doesn't test power loss.

## 6. Bad rows and flaky writes: retry, skip, and the skip limit
> **In one line:** retry what may go away, skip what never will, record what you skipped, and stop when too much is bad.
>
> **Picture:** a sorting machine: a jammed belt is restarted (retry); a broken parcel goes into the "damaged" bin (skip); if half the parcels are broken, someone stops the line.

```java
import java.util.*;

public class SkipRetry {                                                        // bad records and flaky writes: what each fault-tolerance policy does
    static final int ROWS = 10_000, CHUNK = 100, RETRIES = 3;
    static Set<Integer> bad; static Random flaky; static int attempts, commits, retries, written; static List<Integer> rejected;
    static final class JobFailed extends RuntimeException { JobFailed(String m) { super(m); } }

    static String attempt(List<Integer> items) {                                // one transaction: "ok", "transient" (a deadlock, a timeout) or "bad" (the data can never be written)
        attempts++;
        if (flaky.nextDouble() < 0.02) return "transient";
        for (int i : items) if (bad.contains(i)) return "bad";
        commits++; written += items.size(); return "ok";
    }
    static String withRetry(List<Integer> items, boolean retry) {
        for (int k = 0; ; k++) {
            String r = attempt(items);
            if (!r.equals("transient") || !retry || k == RETRIES) return r;
            retries++;
        }
    }
    static void skip(int i, int limit) { rejected.add(i); if (rejected.size() > limit) throw new JobFailed("skip limit " + limit + " exceeded at row " + i); }
    static void halve(List<Integer> items, int limit) {                         // split the failing set in two until the bad row is alone
        String r = withRetry(items, true);
        if (r.equals("transient")) throw new JobFailed("still failing after " + RETRIES + " retries");
        if (r.equals("ok")) return;
        if (items.size() == 1) { skip(items.get(0), limit); return; }
        int m = items.size() / 2; halve(items.subList(0, m), limit); halve(items.subList(m, items.size()), limit);
    }
    static String run(String policy, double badRate, int limit) {
        Random r = new Random(4444); bad = new HashSet<>(); for (int i = 1; i <= ROWS; i++) if (r.nextDouble() < badRate) bad.add(i);
        flaky = new Random(77); attempts = commits = retries = written = 0; rejected = new ArrayList<>(); String end = "completed";
        try {
            for (int from = 1; from <= ROWS; from += CHUNK) {
                List<Integer> items = new ArrayList<>(); for (int i = from; i < from + CHUNK && i <= ROWS; i++) items.add(i);
                boolean retry = !policy.equals("none");
                String res = withRetry(items, retry);
                if (res.equals("ok")) continue;
                if (res.equals("transient")) throw new JobFailed(retry ? "still failing after " + RETRIES + " retries at chunk " + from : "transient error at chunk " + from);
                switch (policy) {
                    case "none", "retry" -> throw new JobFailed("bad row in chunk " + from);
                    case "scan" -> { for (int i : items) { String one = withRetry(List.of(i), true); if (one.equals("bad")) skip(i, limit); else if (one.equals("transient")) throw new JobFailed("still failing after retries"); } }
                    case "halve" -> halve(items, limit);
                }
            }
        } catch (JobFailed e) { end = "FAILED: " + e.getMessage(); }
        return String.format("%-58s written %,6d  rejected %3d  commits %,5d  attempts %,5d  retries %3d", end, written, rejected.size(), commits, attempts, retries);
    }
    public static void main(String[] args) {
        System.out.println(ROWS + " rows, chunks of " + CHUNK + ", 2% of write attempts fail for a moment, retries up to " + RETRIES + ":");
        System.out.println(" no bad rows (only the flaky writes):");
        for (String p : new String[]{"none", "retry"}) System.out.printf("  %-6s %s%n", p, run(p, 0.0, 50));
        System.out.println(" 0.3% bad rows (" + countBad(0.003) + " of them), skip limit 50:");
        for (String p : new String[]{"none", "retry", "scan", "halve"}) System.out.printf("  %-6s %s%n", p, run(p, 0.003, 50));
        System.out.println(" 1% bad rows (" + countBad(0.01) + " of them), skip limit 50:");
        for (String p : new String[]{"scan", "halve"}) System.out.printf("  %-6s %s%n", p, run(p, 0.01, 50));
        System.out.println(" 1% bad rows, skip limit 200:");
        for (String p : new String[]{"scan", "halve"}) System.out.printf("  %-6s %s%n", p, run(p, 0.01, 200));
    }
    static int countBad(double rate) { Random r = new Random(4444); int n = 0; for (int i = 1; i <= ROWS; i++) if (r.nextDouble() < rate) n++; return n; }
}
```

Real output (JDK 21):

```text
10000 rows, chunks of 100, 2% of write attempts fail for a moment, retries up to 3:
 no bad rows (only the flaky writes):
  none   FAILED: transient error at chunk 8301                      written  8,300  rejected   0  commits    83  attempts    84  retries   0
  retry  completed                                                  written 10,000  rejected   0  commits   100  attempts   102  retries   2
 0.3% bad rows (35 of them), skip limit 50:
  none   FAILED: bad row in chunk 101                               written    100  rejected   0  commits     1  attempts     2  retries   0
  retry  FAILED: bad row in chunk 101                               written    100  rejected   0  commits     1  attempts     2  retries   0
  scan   completed                                                  written  9,965  rejected  35  commits 2,936  attempts 3,072  retries  72
  halve  completed                                                  written  9,965  rejected  35  commits   288  attempts   590  retries  15
 1% bad rows (98 of them), skip limit 50:
  scan   FAILED: skip limit 50 exceeded at row 5468                 written  5,417  rejected  51  commits 3,536  attempts 3,712  retries  89
  halve  FAILED: skip limit 50 exceeded at row 5468                 written  5,417  rejected  51  commits   313  attempts   727  retries  16
 1% bad rows, skip limit 200:
  scan   completed                                                  written  9,902  rejected  98  commits 6,437  attempts 6,749  retries 149
  halve  completed                                                  written  9,902  rejected  98  commits   593  attempts 1,378  retries  31
```

- **No fault tolerance** died at chunk 8,301 on a flaky write even with perfect data. **Retries** (up to 3) finished with 2 retries.
- With 35 bad rows, both died at the second chunk. **Scan** (retry the failed chunk one row per transaction) and **halve** (split it in two until the bad row is alone) both wrote all 9,965 good rows and rejected the 35 bad ones.
- **Halving was about 10× cheaper:** 288 commits vs 2,936, because a chunk of 100 with one bad row needs about 2 × log₂(100) ≈ 14 attempts instead of 100. Scanning is simpler and gives the same result.
- **The skip limit did its job:** with 98 bad rows and a limit of 50, both stopped at row 5,468, after 5,417 good rows. That's the point of a limit: 1% bad usually means a broken file or a changed format, not 98 separate mistakes. With a limit of 200 both finished.
- Rows written before the job stopped stay written; a restart continues from the checkpoint (§5).

## 7. Backpressure: a fast reader and a slow writer
> **In one line:** an unbounded queue between a fast reader and a slow writer fills memory; a bounded one makes the reader wait; and the reader must notice when the writer dies.
>
> **Picture:** a conveyor belt into a packing station: if the belt has no end stop, boxes pile up on the floor.

```java
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class Backpressure {                                                     // a fast reader and a slow writer joined by a queue
    static final int N = 200_000; static final byte[] END = new byte[0];       // END is the "poison pill": no more items
    static void slowWrite() { for (int i = 0; i < 40; i++) Thread.onSpinWait(); }

    static String pipeline(BlockingQueue<byte[]> q, int failAt, boolean watchFailure) throws Exception { return pipeline(q, failAt, watchFailure, false); }
    static String pipeline(BlockingQueue<byte[]> q, int failAt, boolean watchFailure, boolean batch) throws Exception {
        AtomicInteger peak = new AtomicInteger(), written = new AtomicInteger(), read = new AtomicInteger(); AtomicReference<String> failed = new AtomicReference<>();
        Thread writer = new Thread(() -> {
            try {
                java.util.List<byte[]> buf = new java.util.ArrayList<>();
                while (true) {
                    buf.clear(); buf.add(q.take()); if (batch) q.drainTo(buf, 99);   // drainTo: take up to 99 more without blocking, under one lock
                    for (byte[] b : buf) { if (b == END) return; if (written.get() == failAt) throw new IllegalStateException("bad row " + failAt); slowWrite(); written.incrementAndGet(); }
                }
            }
            catch (Exception e) { failed.set(e.getMessage()); }
        });
        Thread reader = new Thread(() -> {
            try {
                for (int i = 0; i < N; i++) {
                    byte[] item = new byte[256];                                // one row as read from a file
                    if (watchFailure) { while (!q.offer(item, 20, TimeUnit.MILLISECONDS)) if (failed.get() != null) return; if (failed.get() != null) return; }
                    else q.put(item);
                    read.incrementAndGet(); peak.accumulateAndGet(q.size(), Math::max);
                }
                q.put(END);
            } catch (InterruptedException e) { /* stopped by the watchdog */ }
        });
        long t0 = System.nanoTime(); writer.start(); reader.start(); writer.join();
        reader.join(1_000); boolean stuck = reader.isAlive(); if (stuck) { reader.interrupt(); reader.join(); }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        return String.format("read %,7d  written %,7d  peak queue %,7d (about %,6.1f MB of rows)  %,5d ms%s%s", read.get(), written.get(), peak.get(), peak.get() * 256 / 1e6, ms,
            failed.get() == null ? "" : "  writer failed: " + failed.get(), stuck ? "  READER STUCK (blocked in put; stopped after 1 s)" : "");
    }
    public static void main(String[] args) throws Exception {
        for (int w = 0; w < 2; w++) { pipeline(new LinkedBlockingQueue<>(), -1, false); pipeline(new ArrayBlockingQueue<>(1_000), -1, false); pipeline(new ArrayBlockingQueue<>(1_000), -1, false, true); }   // warm-up
        System.out.println(N + " rows of 256 bytes; the writer is slower than the reader:");
        System.out.printf("  %-36s %s%n", "unbounded LinkedBlockingQueue", pipeline(new LinkedBlockingQueue<>(), -1, false));
        System.out.printf("  %-36s %s%n", "bounded ArrayBlockingQueue(1,000)", pipeline(new ArrayBlockingQueue<>(1_000), -1, false));
        System.out.printf("  %-36s %s%n", "bounded, writer takes batches", pipeline(new ArrayBlockingQueue<>(1_000), -1, false, true));
        System.out.println("the writer fails at row 50,000:");
        System.out.printf("  %-36s %s%n", "unbounded, plain put", pipeline(new LinkedBlockingQueue<>(), 50_000, false));
        System.out.printf("  %-36s %s%n", "bounded, plain put", pipeline(new ArrayBlockingQueue<>(1_000), 50_000, false));
        System.out.printf("  %-36s %s%n", "bounded, offer + failure check", pipeline(new ArrayBlockingQueue<>(1_000), 50_000, true));
    }
}
```

Real output (JDK 21):

```text
200000 rows of 256 bytes; the writer is slower than the reader:
  unbounded LinkedBlockingQueue        read 200,000  written 200,000  peak queue 172,275 (about   44.1 MB of rows)     93 ms
  bounded ArrayBlockingQueue(1,000)    read 200,000  written 200,000  peak queue   1,000 (about    0.3 MB of rows)    290 ms
  bounded, writer takes batches        read 200,000  written 200,000  peak queue   1,000 (about    0.3 MB of rows)     98 ms
the writer fails at row 50,000:
  unbounded, plain put                 read 200,000  written  50,000  peak queue 174,846 (about   44.8 MB of rows)     76 ms  writer failed: bad row 50000
  bounded, plain put                   read  51,001  written  50,000  peak queue   1,000 (about    0.3 MB of rows)  1,042 ms  writer failed: bad row 50000  READER STUCK (blocked in put; stopped after 1 s)
  bounded, offer + failure check       read  51,001  written  50,000  peak queue   1,000 (about    0.3 MB of rows)     69 ms  writer failed: bad row 50000
```

Over 7 runs:

| Setup | Peak queue | Time | Note |
|---|---|---|---|
| unbounded queue | 157,446–178,187 rows (up to about 45 MB) | 93–160 ms | memory grows with the speed gap |
| bounded (1,000), one item at a time | 1,000 | 162–290 ms | threads park and wake for each hand-over |
| bounded, writer takes batches (`drainTo`) | 1,000 | 92–105 ms | the gap mostly closes |
| writer fails, unbounded | 149,999–179,995 | – | the reader still reads all 200,000 rows into memory |
| writer fails, bounded, plain `put` | 1,000 | – | **the reader is stuck forever** (stopped by a watchdog after 1 s) in every run |
| writer fails, bounded, `offer` + failure check | 1,000 | 62–82 ms | reader stops after 51,001 rows in all 7 runs (one earlier test run stopped at 50,131: the reader may notice the failure before the queue is full) rows |

- In a real job the reader is a file or a database cursor and the writer is a database; 200,000 rows here stand in for 200 million there, where an unbounded queue means an `OutOfMemoryError`.
- **The hang is the classic bug:** the writer thread dies with an exception, nobody takes from the queue again, and the reader blocks in `put` forever. The job never ends and never fails. Use `offer` with a timeout and check a shared failure flag, or run both sides in an executor and cancel the reader when the writer's future fails.
- The **poison pill** (`END` here) tells the writer that the input is finished, so it can exit cleanly.

## 8. Splitting work over workers when the data is skewed
> **In one line:** balance by size, not by id range; keep each key on one worker if order matters; no split beats the biggest key.
>
> **Picture:** four checkout lanes; sending everyone whose name starts with A–F to lane 1 doesn't work if most customers are called Anand.

```java
import java.util.*;

public class Partition {                                                        // split one big job over 4 workers when a few customers own most rows
    public static void main(String[] args) {
        int customers = 200, workers = 4; long total = 1_000_000;
        double h = 0; for (int k = 1; k <= customers; k++) h += 1.0 / k;
        long[] rows = new long[customers + 1]; long sum = 0;
        for (int k = 1; k <= customers; k++) { rows[k] = Math.round(total / h / k); sum += rows[k]; }   // Zipf: customer k has 1/k of customer 1's rows
        System.out.printf("%,d rows over %d customers (customer 1 has %,d rows, customer 200 has %,d); %d workers; time = rows handled by the busiest worker%n", sum, customers, rows[1], rows[customers], workers);
        System.out.printf("  %-44s %10s %9s %20s%n", "strategy", "time", "speed-up", "customers split up");
        print("one worker", new long[]{sum}, sum, 0);
        long[] w = new long[workers];
        for (int k = 1; k <= customers; k++) w[(k - 1) / (customers / workers)] += rows[k];
        print("by id range (1-50, 51-100, ...)", w, sum, 0);
        w = new long[workers]; for (int k = 1; k <= customers; k++) w[Integer.hashCode(k * 31 + 7) % workers] += rows[k];
        print("by hash of customer id", w, sum, 0);
        w = new long[workers]; Integer[] bySize = new Integer[customers]; for (int k = 1; k <= customers; k++) bySize[k - 1] = k;
        Arrays.sort(bySize, (a, b) -> Long.compare(rows[b], rows[a]));
        for (int k : bySize) { int min = 0; for (int i = 1; i < workers; i++) if (w[i] < w[min]) min = i; w[min] += rows[k]; }
        print("biggest customer first to the least busy", w, sum, 0);
        int chunk = 10_000; w = new long[workers]; List<Set<Integer>> seen = new ArrayList<>(); for (int k = 0; k <= customers; k++) seen.add(new HashSet<>());
        long pos = 0; int c = 1; long left = rows[1]; int nChunks = (int) ((sum + chunk - 1) / chunk);
        for (int i = 0; i < nChunks; i++) {                                     // equal chunks of rows in file order; the next free worker takes the next chunk
            int min = 0; for (int j = 1; j < workers; j++) if (w[j] < w[min]) min = j;
            long take = Math.min(chunk, sum - pos); w[min] += take; pos += take;
            while (take > 0) { long t = Math.min(take, left); seen.get(c).add(min); take -= t; left -= t; if (left == 0 && c < customers) left = rows[++c]; }
        }
        int split = 0; for (int k = 1; k <= customers; k++) if (seen.get(k).size() > 1) split++;
        print("chunks of 10,000 rows to whoever is free", w, sum, split);
        System.out.printf("lower bound for any split that keeps a customer on one worker: max(%,d / %d, %,d) = %,d%n", sum, workers, rows[1], Math.max(sum / workers, rows[1]));
    }
    static void print(String name, long[] w, long sum, int split) {
        long mx = Arrays.stream(w).max().getAsLong();
        System.out.printf("  %-44s %,10d %8.2fx %20s   per worker %s%n", name, mx, (double) sum / mx, split == 0 ? "0" : split + " (order lost)", Arrays.toString(w));
    }
}
```

Real output (JDK 21):

```text
1,000,001 rows over 200 customers (customer 1 has 170,125 rows, customer 200 has 851); 4 workers; time = rows handled by the busiest worker
  strategy                                           time  speed-up   customers split up
  one worker                                    1,000,001     1.00x                    0   per worker [1000001]
  by id range (1-50, 51-100, ...)                 765,426     1.31x                    0   per worker [765426, 117071, 68699, 48805]
  by hash of customer id                          345,970     2.89x                    0   per worker [212781, 249894, 345970, 191356]
  biggest customer first to the least busy        250,428     3.99x                    0   per worker [250425, 249574, 249574, 250428]
  chunks of 10,000 rows to whoever is free        250,001     4.00x      59 (order lost)   per worker [250001, 250000, 250000, 250000]
lower bound for any split that keeps a customer on one worker: max(1,000,001 / 4, 170,125) = 250,000
```

- **Id ranges** put the largest customers together: 1.31× faster with 4 workers.
- **Hashing** spreads keys at random: 2.89×, but luck decides which worker gets the biggest customer.
- **Biggest first to the least busy worker** reached 3.99× and kept every customer on one worker, so per-customer order holds.
- **Equal chunks to whoever is free** reached 4.00× but split 59 customers across workers. Fine when rows are independent; wrong when one customer's rows must be applied in order (balances, events).
- **The limit:** if customer 1 alone had 40% of the rows, no split that keeps a customer on one worker could finish faster than that customer's rows. Then you either split that customer by a finer key, or accept it.

## 9. A restartable job, end to end
> **In one line:** the pieces of §3–§8 put together in the order they run.
>
> **Picture:** the moving company's checklist for one house.

```text
start:    read checkpoint (missing = start at the beginning); refuse to start if another run holds the job lock
loop:     read the next chunk after the checkpoint (keyset: WHERE id > :last ORDER BY id LIMIT :n, not OFFSET)
          process each row; bad rows -> reject file with the reason; count skips, stop above the limit
          write the chunk as upserts, or write it + the new checkpoint in one transaction
          transient error -> roll back, back off, retry the chunk (bounded); permanent -> scan or halve
          save the checkpoint (same transaction, or temp file + atomic rename)
end:      mark the run complete with counts (read, written, skipped, retried); release the lock
restart:  same command; continues after the checkpoint; a completed run is not repeated
```

(This outline was not run as one program; each step was run separately in §3–§8.) Reading with `WHERE id > :last` instead of `OFFSET` matters: offset paging gets slower with every page, and rows inserted during the run shift the pages, as I know it from backend [Day 32](day-32-api-design-in-depth.md).

## 10. Real systems (as I know them, not run)
> **In one line:** frameworks package these same ideas; databases have faster bulk paths.
>
> **Picture:** a professional moving company with its own forms for the same checklist.

- **Spring Batch:** a `Job` made of `Step`s; a chunk-oriented step has an `ItemReader`, an optional `ItemProcessor` and an `ItemWriter`, with a commit interval. The `JobRepository` (database tables) stores each execution and the reader's position (`ExecutionContext`) in the same transaction as the chunk, which is strategy D in §5. `faultTolerant()` adds `retry`/`retryLimit` and `skip`/`skipLimit`; when a chunk fails on a skippable error it re-processes the items one by one to find the bad one (the scan in §6). Partitioned steps split the input over workers (§8). A failed job restarted with the same parameters continues where it stopped.
- **Database bulk paths:** JDBC `addBatch`/`executeBatch` (and `reWriteBatchedInserts` for PostgreSQL), `COPY` in PostgreSQL, `LOAD DATA` in MySQL: often 10× or more faster than row-by-row inserts, but with coarser error handling.
- **Big data tools** (Spark, Flink, Beam) do the same at cluster scale: partitions, retries of failed tasks, checkpoints, and the same rule that outputs must be idempotent or transactional for exactly-once results.
- **Schedulers:** cron, Kubernetes `CronJob`, Quartz. Make sure two runs can't overlap (a lock or `concurrencyPolicy: Forbid`) and that a missed run is either caught up or skipped on purpose.
- **Kafka consumers** (Day 25) are endless batch jobs: the committed offset is the checkpoint, and "process, then commit the offset" is strategy A, which is why consumers should be idempotent.

## 11. Java built-ins used today, explained
> **In one line:** every API in today's programs.
>
> **Picture:** the toolbox on the moving van.

| Built-in | What it does here |
|---|---|
| `FileChannel.open(path, CREATE, WRITE)` | a channel for writing bytes at a position |
| `FileChannel.write(ByteBuffer.wrap(bytes))` | copies the bytes to the OS (page cache); not yet safe from power loss |
| `FileChannel.force(false)` | asks the OS to write the file's data to the disk (`fdatasync`-like; `true` also writes metadata) |
| `Files.createTempDirectory` / `Files.delete` | the programs' own scratch folders, removed at the end |
| `Files.write(path, bytes, TRUNCATE_EXISTING)` | overwrite in place: the file is emptied first, which is why a crash can leave it half-written |
| `Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING)` | a rename in one step on the same file system; throws `AtomicMoveNotSupportedException` if it can't |
| `ArrayBlockingQueue(n)` | a bounded queue on an array with one lock; `put` waits when full, `take` waits when empty |
| `LinkedBlockingQueue()` | linked nodes with separate locks for head and tail; unbounded by default (`Integer.MAX_VALUE`) |
| `offer(e, timeout, unit)` | waits up to the timeout for space, then returns `false` instead of blocking forever |
| `drainTo(list, max)` | moves up to `max` waiting items into a list under one lock acquisition |
| `Thread.join(millis)` / `interrupt()` | wait a bounded time for a thread / wake a thread blocked in `put` or `take` with `InterruptedException` |
| `AtomicReference`, `AtomicInteger.accumulateAndGet` | a failure flag shared by threads; a lock-free running maximum |
| `Random(seed)` | the same "random" bad rows and flaky writes every run, so results can be compared |
| `List.subList(a, b)` | a view of part of a list without copying, used when halving a chunk |

## 12. Common mistakes
> **In one line:** the bugs that make nightly jobs fail at 3 am.
>
> **Picture:** the moving company's list of broken-dish stories.

1. **One transaction for the whole job:** hours of locks, huge undo, and a crash at 99% redoes everything.
2. **A commit per row:** 100× slower than needed (§4).
3. **Checkpoint saved apart from the output and the writes not idempotent:** duplicates or lost rows after a crash (§5).
4. **Overwriting the checkpoint file in place:** a torn file (§5).
5. **`OFFSET` paging over a table that changes during the run:** skipped or repeated rows, and slower pages.
6. **No retry for transient errors:** one deadlock kills a 3-hour job.
7. **Retrying permanent errors:** the same bad row retried forever.
8. **Skipping without recording why,** or without a limit, so a broken input file "succeeds" with 90% of rows skipped.
9. **Unbounded queues between stages:** memory grows with the speed gap (§7).
10. **A reader blocked forever after the writer died:** the job never ends (§7).
11. **Partitioning by id range on skewed data:** one worker does most of the work (§8).
12. **Two runs of the same job at once:** duplicate work and conflicting checkpoints; take a lock.

## 13. Every-corner checklist
> **In one line:** tick these before the job goes to production.
>
> **Picture:** the clipboard at the van door.

- [ ] Chunk size chosen from the commit cost; locks and memory per chunk acceptable.
- [ ] Checkpoint saved with the output in one transaction, or output written as upserts.
- [ ] Checkpoint file (if a file) written to a temp file, forced, renamed atomically.
- [ ] Reads by keyset after the checkpoint, not by offset.
- [ ] Transient errors retried with backoff and a limit; permanent errors not retried.
- [ ] Bad rows written to a reject file with the reason; skip limit set; the job fails loudly above it.
- [ ] Bounded queues between stages; a poison pill to finish; failures stop every thread.
- [ ] Work split by key and balanced by size; per-key order kept where it matters.
- [ ] Only one run at a time; restart with the same parameters continues; a completed run is not repeated.
- [ ] Counts at the end: read, written, skipped, retried, time; alerts on failure and on unusual counts.

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How do you make a batch job restartable?** Process in chunks; save a checkpoint with each chunk in the same transaction, or make writes idempotent; restart from the checkpoint.
2. **Write first or checkpoint first?** Write first, then checkpoint, with idempotent writes: a crash then repeats work but never loses it. Checkpoint first loses rows (§5: 1,000 of 1,010 crash points).
3. **How do you pick the commit interval?** Measure the commit cost; take the smallest chunk where commits are a small share of the time (often 100–5,000), and check lock time and memory.
4. **What is an idempotent write?** One that can be repeated without changing the result, such as `INSERT ... ON CONFLICT (key) DO UPDATE`.
5. **One bad row fails the import; what do you do?** Classify errors; retry transient ones; skip bad rows into a reject file with a skip limit; find the bad row in a failed chunk by scanning or halving.
6. **Why a skip limit?** Many bad rows usually mean a broken input or a format change; stopping is better than loading a fraction quietly.
7. **Why does the import run out of memory?** Usually an unbounded queue or a list holding the whole input; use bounded queues and streaming reads.
8. **How do you stop a pipeline when one stage fails?** A shared failure flag checked with timed `offer`/`poll`, or futures in an executor that cancel the other side; never a bare `put` on a queue nobody drains.
9. **How do you parallelise a job safely?** Partition by a key that must stay ordered, balance partitions by size, make each partition restartable on its own.
10. **Why not `OFFSET` for paging through a table?** It rescans skipped rows and shifts when rows are inserted or deleted; use `WHERE id > :last`.
11. **How do you write a checkpoint file safely?** Write a temp file, force it, atomically rename it over the old one.
12. **How is this like a Kafka consumer?** The committed offset is the checkpoint; processing then committing is at-least-once, so the handler must be idempotent.

## 15. Scenario-based questions
> **In one line:** real incident reports and what you'd do.
>
> **Picture:** the on-call channel the morning after.

1. **"The nightly import was killed by a deploy at 80% and the rerun loaded duplicates."** Writes weren't idempotent and the checkpoint was separate; switch to upserts or a progress table in the same transaction; dedupe today's data by key.
2. **"Customers were charged twice after a batch restart."** Same root cause, with an outside side effect; give each charge an idempotency key (the row id + run date) that the payment provider deduplicates.
3. **"The job takes 9 hours; a colleague set the commit interval to 1."** Commits dominate (§4); raise it to a few hundred and remeasure.
4. **"The job ran all night and never finished, with no error in the logs."** A stage died and the other blocked on a queue (§7); add timed hand-offs and a failure flag, plus a job-level timeout alarm.
5. **"The CSV export from the partner had a new column and we loaded 0 rows, successfully."** Every row was skipped and there was no limit; add a skip limit and a check that the header is the expected one.
6. **"Adding 8 workers made the job only 30% faster."** Skew: one partition holds the big customers (§8); balance by size, or split the biggest key further.
7. **"Two copies of the job ran at once after a scheduler hiccup."** No job lock; take one (a database row with a lease or `SELECT ... FOR UPDATE SKIP LOCKED`) and make the scheduler forbid overlap.

## 16. Practice tasks and quick revision
> **In one line:** do the practice set, then keep this card.
>
> **Picture:** the card on the van's dashboard.

**Practice:** [Day 44 practice problems](day-44-practice-problems.md): 12 problems that implement these rules by hand and check them against Python.

**Quick revision:**
- Chunks of hundreds to thousands; commit cost measured, not guessed.
- Output + checkpoint in one transaction, or upserts + checkpoint after.
- Checkpoint files: temp, force, atomic rename.
- Keyset reads after the checkpoint, never `OFFSET`.
- Retry transient (bounded, with backoff), skip permanent (reject file + limit), find the bad row by halving.
- Bounded queues, poison pill, a failure flag that stops everyone.
- Partition by key, balance by size; the biggest key sets the floor.
