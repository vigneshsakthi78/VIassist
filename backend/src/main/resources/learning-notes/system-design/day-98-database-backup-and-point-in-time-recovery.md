# System Design Day 98: A Database Backup and Point-in-Time Recovery (PITR) Service, like Amazon RDS automated backups, Aurora's continuous backup, pgBackRest, WAL-G or Percona XtraBackup with binlogs (take **base backups** of a running database, archive its **write-ahead log (WAL)** continuously, and on request rebuild the database **as it was at any second** inside a retention window, for example "just before someone ran `DELETE` without a `WHERE`")

**Goal:**
- Design a backup and PITR service end to end: online (fuzzy) base backups, continuous WAL archiving, a catalog of backups and WAL ranges, the restore planner, retention, encryption and immutability, cross-region copies, and restore drills.
- Understand why a restore needs **the WAL from the backup's start**, why the target must be **after the backup finished**, why transactions open at the target must be **rolled back**, why one lost WAL file breaks every restore that needs it, and why retention must keep **one backup older than the window**.
- Know the numbers: WAL volume and upload rate for a fleet, storage per database for each schedule, restore time (download plus replay), and how much data a crash loses (RPO) under each archiving policy.
- Ready for: "Design a backup service for 10,000 databases", "How does point-in-time recovery work?", "What are RPO and RTO and how do you improve each?", "Full, differential or incremental?", "How do you know your backups work?", "Someone dropped a table at 14:03; what do you do?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real database or backup tool was involved: sizes and rates are my assumptions, the simulations are seeded models, and what I say about PostgreSQL, MySQL, RDS, Aurora, pgBackRest, WAL-G and XtraBackup is as I know them.
- `PitrEstimates` and `PitrSim` print the same output every run: the same md5 on 6 runs (`b17e712c` and `5bc0233d`), and the pasted outputs are a 7th.
- `PitrBench` times checksums and WAL replay in memory; its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulations (`PitrSim`), with their checks:**
  - **1, restore correctness:** a small key-value database whose WAL records carry a before-image and an after-image (the way InnoDB's redo plus undo or the ARIES papers work; PostgreSQL instead keeps old row versions and never needs undo). Transactions use strict two-phase locking; 80% commit, the rest abort and log compensation writes. A backup copies one key per second while writes go on, and records where replay must start (the oldest open transaction's first record) and the point where the copy becomes consistent. WAL is cut into segments, and in 30% of worlds each segment is lost with probability 0.15. The restore picks the newest backup that **finished** by the target time T and whose WAL is complete, replays (redo) from its start up to the last record at or before T, then rolls back transactions still open. **The check:** 2,000 random worlds, 6 targets each; the result must equal an independent "truth" (apply committed transactions in commit order, each one's last write per key), a restore must be refused exactly when no backup can serve T, and retention must never make a servable T in the window unservable.
  - **2, RPO:** one database for 30 days, WAL 8 KB/s at night up to about 1 MB/s mid-afternoon (with noise); 20,000 random crash times; four archiving policies.
  - **3, RTO and storage:** a 400 GB database, 40 GB of WAL a day, 10% of pages changing a day, 14-day window; four backup schedules; 20,000 random restore targets.
  - **6 planted bugs** must each fail a check.
- **What I changed after a run:**
  - The first RPO run used 60 KB/s at night; a 16 MB segment then filled in under 300 s, so `archive_timeout = 300 s` never fired and its row was identical to "full segments only". I lowered the night rate to 8 KB/s, which is what a quiet database looks like (many are quieter still).
  - My first fourth schedule was "daily full + hourly cumulative incremental", which stored 6,466 GB and made no sense; I replaced it with "weekly full + daily incremental" (each copies the pages changed since the previous backup) to contrast it with a differential.
  - The first parallel replay applied each record with a single array store; four workers were no faster (memory-bound). I kept that line and added a version where applying a record costs CPU, which is where parallel redo pays off.
  - I split the refused restores into "a needed segment was lost" and "before any backup finished", and switched the estimates from 1,024 to 1,000 MB per GB to match the simulation. All of this was before the md5 runs.
- **What the runs showed:**
  - **Sizing:** 10,000 databases write 400 TB of WAL a day (1.5 GB/s compressed, 289 segment uploads a second). With weekly fulls and daily incrementals a 400 GB database needs up to 1,440 GB of backup storage (3.6×); daily fulls need 3,200 GB. A restore downloads 400 GB in 800 s and replays a day of WAL in another 800 s.
  - **Correctness:** 5,581 restores matched the truth and 6,419 were correctly refused (2,152 because of a lost segment); 0 of 2,000 worlds failed, and all 6 planted bugs were caught (replaying from the backup's end: 1,228 worlds; using a backup that hadn't finished by T: 935; no undo: 1,454; stopping before commits in the target second: 1,294; skipping a lost segment: 596; retention without the anchor backup: 858).
  - **RPO:** archiving only full segments lost a median 37 s but up to 2,115 s (35 minutes) at night; `archive_timeout = 60 s` capped it at 60 s for 34% more uploads; streaming the WAL lost about 1 s.
  - **RTO and storage:** weekly fulls stored 800 GB but took up to 6,400 s to restore; daily fulls stored 3,187 GB, at most 1,600 s; weekly full + daily differential 1,533 GB, at most 1,975 s; weekly full + daily incremental 1,060 GB, at most 2,080 s.
  - **Timed:** CRC32 and CRC32C both checked about 8,094–10,618 MB/s (checksums are never the bottleneck); replay into a `HashMap` took 736–914 ms against 58–63 ms for a `long[]`; with a costly apply, 4 workers took 314–459 ms against 856–917 ms for one thread.
- It builds on Day 4 (databases at scale: replication), Day 24 (distributed key-value stores: WAL and logs), Day 59 (change data capture, which reads the same log), Day 61 (object storage, where backups live), Day 58 (key management, which encrypts them), Day 67 (multi-region active-active) and Day 73 (distributed SQL databases).

---

## 1. The problem
> **In one line:** be able to give a customer back their database exactly as it was at any second of the last N days, quickly, even after the original machine, disk or region is gone.
>
> **Picture:** a notary who photographs a ledger every Sunday and keeps a carbon copy of every entry written since; to show the ledger as it was on Wednesday at 14:02, take Sunday's photo and copy the entries up to 14:02 onto it.

- **Who:** application teams who make mistakes (a bad migration, a `DELETE` without `WHERE`, a bug that corrupts rows); operators who lose disks, machines or whole regions; security teams facing ransomware; auditors who need last quarter's data.
- **What replication does not solve:** a replica copies the mistake within milliseconds. Only a copy of the **past** helps, and a daily dump loses up to a day of writes.
- **The core tensions:** how much data a failure may lose (RPO) against archiving cost; how fast a restore must finish (RTO) against storage for frequent full backups; keeping backups long and safe (immutable, encrypted, in another region) against cost and deletion requests.

## 2. Key definitions
> **In one line:** the words of backup and recovery.
>
> **Picture:** the notary's glossary.

| Word | Meaning |
|---|---|
| **WAL (write-ahead log)** | The database's append-only log of changes, written before data pages; called WAL in PostgreSQL, redo log in InnoDB and Oracle; MySQL's binlog is a separate logical log |
| **LSN** | Log sequence number: a position in the WAL, always increasing |
| **WAL segment** | A WAL file of fixed size (16 MB by default in PostgreSQL); the unit that gets archived |
| **Base backup** | A copy of the data files; taken **online** it is **fuzzy** (pages copied at different moments) and is usable only with the WAL written during the copy |
| **Backup start / consistent point** | Where replay must begin, and the WAL position after which the restored copy is consistent (PostgreSQL writes the start into `backup_label`, and recovery must pass the backup's end location before the database may open) |
| **Redo / undo** | Re-applying logged changes / rolling back changes of transactions that never committed |
| **Full / differential / incremental** | A copy of everything / of pages changed since the last full / of pages changed since the previous backup of any kind |
| **PITR** | Point-in-time recovery: restore a base backup, then replay WAL up to a chosen time, transaction or LSN |
| **Recovery target** | Where replay stops: a time, a transaction id, an LSN or a named restore point; "inclusive" means commits exactly at the target are kept (PostgreSQL's default) |
| **RPO / RTO** | Recovery point objective: how much recent data a failure may lose / recovery time objective: how long a restore may take |
| **Retention window** | How far back a restore must be possible (RDS lets you pick 1 to 35 days, as I know it) |
| **Timeline** | PostgreSQL's history branch: a restore that stops early starts a new timeline so its WAL never overwrites the old history |
| **Restore drill** | Regularly restoring real backups and checking the result, because a backup that has never been restored is a hope, not a backup |

## 3. Step 1: requirements
> **In one line:** back up continuously without hurting the database, restore to any second in the window, and prove it works.
>
> **Picture:** the notary's service contract.

**Functional:**
1. Take scheduled base backups of running databases without stopping writes (full, and optionally differential or incremental).
2. Archive WAL continuously; know at all times which time range each database can be restored to.
3. Restore to: the latest possible point, a timestamp, a transaction or LSN, or a named restore point, into a **new** database (never over the original).
4. Retention per database (1–35 days, plus long-term monthly or yearly copies); legal hold.
5. Copy backups to another region or account; encrypt with per-tenant keys.
6. Run restore drills automatically and report restorable windows, RPO and the last successful drill.

**Non-functional:**
- **Low overhead:** backups throttle themselves; archiving must never block the database (or must alert loudly before its disk fills).
- **Durability:** backups in object storage with 11 nines (as S3 advertises), in a second region for disasters.
- **RPO:** about a minute by default, about a second with WAL streaming; **RTO:** under an hour for a 400 GB database.
- **Safety:** immutable for the retention period (object lock), separate credentials, so a compromised database account can't delete its own backups.

**Out of scope:** logical exports for migration (`pg_dump`, `mysqldump`) beyond a mention; high availability failover (Day 4), which handles machine failure in seconds but not mistakes.

## 4. Step 2: estimates
> **In one line:** WAL volume drives upload and storage; database size and WAL since the last backup drive restore time.
>
> **Picture:** the notary's paper and courier bill.

```java
public class PitrEstimates {                                                    // System design Day 98: sizing a managed backup + point-in-time recovery service (assumptions in the comments)
    public static void main(String[] a) {
        int dbs = 10_000;                   // databases in one region
        double sizeGb = 400;                // average database size
        double walGbDay = 40;               // WAL written per database per day (10% of its size)
        double walZip = 3, dataZip = 2;     // compression ratios: WAL compresses well, data pages less
        int retentionDays = 14;             // the recovery window customers asked for
        double changedShare = 0.10;         // share of pages changed in a day (what a daily incremental copies)
        System.out.println("== WAL archive ==");
        double walGbs = dbs * walGbDay / 86_400;
        System.out.printf("  %,d databases x %.0f GB/day = %,.0f GB/day raw = %.1f GB/s average; compressed /%.0f = %.1f GB/s; peak (3x average) %.1f GB/s%n", dbs, walGbDay, dbs * walGbDay, walGbs, walZip, walGbs / walZip, 3 * walGbs / walZip);
        double segMb = 16;                  // PostgreSQL's default WAL segment size
        double fullSegs = dbs * walGbDay * 1000 / segMb / 86_400;
        System.out.printf("  full %.0f MB segments: %,.0f uploads/s; with archive_timeout = 60 s every database sends at least 1 a minute: %,.0f uploads/s floor%n", segMb, fullSegs, dbs / 60.0);
        System.out.println("\n== Storage per database (weekly full + daily incremental, 14-day window) ==");
        double full = sizeGb / dataZip, incr = sizeGb * changedShare / dataZip, walDay = walGbDay / walZip;
        int keptDays = retentionDays + 7;   // the full before the window start must be kept too, so up to 21 days of chain
        int fulls = keptDays / 7 + 1, incrs = keptDays - fulls + 1;
        double perDb = fulls * full + incrs * incr + keptDays * walDay;
        System.out.printf("  up to %d fulls x %.0f GB + %d incrementals x %.0f GB + %d days of WAL x %.1f GB = %,.0f GB (%.1fx the database)%n", fulls, full, incrs, incr, keptDays, walDay, perDb, perDb / sizeGb);
        System.out.printf("  daily fulls instead: %d x %.0f GB + %d days of WAL x %.1f GB = %,.0f GB%n", retentionDays + 1, full, retentionDays + 1, walDay, (retentionDays + 1) * (full + walDay));
        System.out.printf("  fleet: %,d x %,.0f GB = %.1f PB; with a cross-region copy %.1f PB%n", dbs, perDb, dbs * perDb / 1e6, 2 * dbs * perDb / 1e6);
        System.out.println("\n== Restore time (RTO) for one database ==");
        double downMbs = 500, replayMbs = 50;   // download from object storage; single-threaded WAL replay (raw WAL); 1 GB = 1,000 MB here
        double baseS = sizeGb * 1000 / downMbs;
        System.out.printf("  download %.0f GB at %.0f MB/s: %,.0f s%n", sizeGb, downMbs, baseS);
        System.out.printf("  replay a day of WAL (%.0f GB at %.0f MB/s): %,.0f s; a week (%.0f GB): %,.0f s = %.1f h%n", walGbDay, replayMbs, walGbDay * 1000 / replayMbs, 7 * walGbDay, 7 * walGbDay * 1000 / replayMbs, 7 * walGbDay * 1000 / replayMbs / 3600);
        System.out.printf("  worst case with daily backups: %,.0f s = %.1f h; with weekly fulls only: %,.0f s = %.1f h%n", baseS + walGbDay * 1000 / replayMbs, (baseS + walGbDay * 1000 / replayMbs) / 3600, baseS + 7 * walGbDay * 1000 / replayMbs, (baseS + 7 * walGbDay * 1000 / replayMbs) / 3600);
        System.out.println("\n== Data loss window (RPO) ==");
        double quietMbMin = 2;              // WAL per minute at night on a quiet database
        System.out.printf("  a quiet database writing %.0f MB a minute fills a %.0f MB segment in %.0f minutes: that is the RPO without archive_timeout%n", quietMbMin, segMb, segMb / quietMbMin);
        System.out.printf("  with archive_timeout = 60 s: about 60 s plus the upload; streaming WAL (pg_receivewal style): about a second%n");
        System.out.println("\n== Restore drills ==");
        int drillsPerDbMonth = 1; double drillHours = 1.0;  // restore every database once a month and run checks on it
        System.out.printf("  %,d drills a month = %,.0f a day; at %.0f h each: %.0f restore instances busy on average%n", dbs * drillsPerDbMonth, dbs * drillsPerDbMonth / 30.0, drillHours, dbs * drillsPerDbMonth / 30.0 * drillHours / 24);
    }
}
```

Real output (JDK 21):

```text
== WAL archive ==
  10,000 databases x 40 GB/day = 400,000 GB/day raw = 4.6 GB/s average; compressed /3 = 1.5 GB/s; peak (3x average) 4.6 GB/s
  full 16 MB segments: 289 uploads/s; with archive_timeout = 60 s every database sends at least 1 a minute: 167 uploads/s floor

== Storage per database (weekly full + daily incremental, 14-day window) ==
  up to 4 fulls x 200 GB + 18 incrementals x 20 GB + 21 days of WAL x 13.3 GB = 1,440 GB (3.6x the database)
  daily fulls instead: 15 x 200 GB + 15 days of WAL x 13.3 GB = 3,200 GB
  fleet: 10,000 x 1,440 GB = 14.4 PB; with a cross-region copy 28.8 PB

== Restore time (RTO) for one database ==
  download 400 GB at 500 MB/s: 800 s
  replay a day of WAL (40 GB at 50 MB/s): 800 s; a week (280 GB): 5,600 s = 1.6 h
  worst case with daily backups: 1,600 s = 0.4 h; with weekly fulls only: 6,400 s = 1.8 h

== Data loss window (RPO) ==
  a quiet database writing 2 MB a minute fills a 16 MB segment in 8 minutes: that is the RPO without archive_timeout
  with archive_timeout = 60 s: about 60 s plus the upload; streaming WAL (pg_receivewal style): about a second

== Restore drills ==
  10,000 drills a month = 333 a day; at 1 h each: 14 restore instances busy on average
```

- **WAL dominates the write path:** 1.5 GB/s compressed for the region at average, 4.6 GB/s at peak. Uploads are 289 a second with full segments; `archive_timeout = 60 s` adds a floor of 167 a second from quiet databases (which mostly fill few segments).
- **Storage is 3.6× the data** with weekly fulls and daily incrementals over a 14-day window, because up to 21 days of chain must be kept (see section 12): the full before the window start anchors it. Daily fulls cost 3,200 GB, more than twice as much.
- **Restore time is download plus replay:** 800 s to download 400 GB and 800 s per day of WAL; weekly fulls without incrementals can mean 1.8 hours of replay at the end of the week.
- **RPO without `archive_timeout`** is the time to fill a segment: 8 minutes for a database writing 2 MB a minute, hours for a nearly idle one.
- **Drills:** restoring every database monthly needs about 14 restore machines busy all the time: cheap compared with finding out during an incident.

## 5. Step 3: the API
> **In one line:** configure policies, list what can be restored, start a restore, and watch it.
>
> **Picture:** the notary's request forms.

```http
PUT  /v1/databases/{db}/backup-policy      {"retentionDays":14,"fullEvery":"7d","incrementalEvery":"1d","archiveTimeoutSec":60,
                                            "copyToRegion":"ap-south-2","immutable":true,"kmsKeyId":"k-tenant-42"}
GET  /v1/databases/{db}/recoverable-window   -> {"earliest":"2026-11-24T02:10:31Z","latest":"2026-12-08T09:14:58Z","gaps":[]}
GET  /v1/databases/{db}/backups              -> [{"id":"b-901","type":"full","start":"...","consistentAt":"...","startLsn":"5A/1C000028","bytes":214748364800}]
POST /v1/restores                            {"sourceDb":"orders","target":{"time":"2026-12-08T14:02:59+05:30","inclusive":true},
                                              "newDb":"orders-restore-1402","instanceClass":"r6.4xlarge"}   -> 202 {"restoreId":"r-77"}
GET  /v1/restores/r-77                        -> {"state":"REPLAYING","downloadedBytes":...,"replayedUpTo":"2026-12-08T11:40:12Z","eta":"14 min"}
POST /v1/databases/{db}/restore-points       {"name":"before-migration-311"}   # marks a WAL position by name
```

- The restore **always creates a new database**: overwriting the original destroys the evidence and any writes made since.
- `recoverable-window` is computed from the catalog (backups plus contiguous WAL), never assumed: a gap shows up here before anyone needs it.
- Time targets need a time zone: "14:02" in a ticket has caused restores to the wrong hour.

## 6. Step 4: the data model
> **In one line:** a catalog of backups and WAL ranges per database and timeline, and the files themselves in object storage.
>
> **Picture:** the notary's index cards and the vault.

```text
catalog (a replicated SQL database):
  backup(db, id, type full|diff|incr, parent_id, timeline, start_time, consistent_time, start_lsn, consistent_lsn,
         bytes, manifest_key, kms_key_id, state RUNNING|DONE|FAILED|EXPIRED, verified_at)
  wal_segment(db, timeline, segment_no, start_lsn, end_lsn, first_commit_time, last_commit_time, bytes, checksum, object_key)
  timeline(db, id, parent_timeline, branch_lsn, created_by_restore_id)
  restore(id, source_db, target, chosen_backup_id, state, started_at, finished_at, result_checks)
object storage, per tenant bucket with object lock:
  /{db}/base/{backup_id}/manifest.json        # every file with size and checksum; for incrementals, which blocks changed
  /{db}/base/{backup_id}/data/...             # compressed, encrypted file chunks
  /{db}/wal/{timeline}/{segment}.zst           # compressed, encrypted segments
  /{db}/wal/{timeline}.history                 # where each timeline branched
```

- **Per-segment commit times** let the planner map a target time to segments without opening them.
- **Manifests with checksums** make verification and incremental backups possible (PostgreSQL 17's incremental `pg_basebackup` uses a WAL summary of changed blocks and `pg_combinebackup`, as I know it).

## 7. Step 5: the high-level design
> **In one line:** an agent next to each database ships WAL and base backups to object storage; a control plane keeps the catalog, schedules work and plans restores.
>
> **Picture:** a courier at each notary office, a central filing office, and a workshop that rebuilds ledgers.

```text
  DATABASE HOST                          OBJECT STORAGE (object lock, per-tenant KMS keys)
  +----------------------------+         +------------------------------------+
  | PostgreSQL / MySQL         |  WAL    |  /db/wal/<timeline>/<segment>      |
  |   archive_command / stream |-------->|  /db/base/<backup>/manifest + data |---copy---> second region
  | backup agent (throttled,   |  base   |                                    |
  |   checksums, encryption)   |-------->|                                    |
  +----------------------------+ backups +------------------------------------+
               ^                                   |
               | schedules                         | download
  +----------------------------+         +------------------------------------+
  | CONTROL PLANE              |         | RESTORE WORKERS                    |
  |  scheduler, catalog,       |-------->|  download, combine incrementals,   |
  |  retention, restore        |  plans  |  replay to the target, roll back,  |
  |  planner, drills, alerts   |         |  run checks, hand over a new DB    |
  +----------------------------+         +------------------------------------+
```

1. **Archiving:** the database closes a segment when it is full or after `archive_timeout`; `archive_command` (or `archive_library`) hands it to the agent, which compresses, encrypts, checksums, uploads and only then reports success. PostgreSQL keeps the segment until then, so a broken archive fills the database's disk; alert on the archive lag, long before that.
2. **Streaming instead:** `pg_receivewal` (or a replica-style connection) receives WAL as it is written, so RPO is about a second; it can even be a synchronous standby for zero loss, at a latency cost.
3. **Base backups:** `pg_basebackup` or pgBackRest copies files while the database runs; the backup starts with a checkpoint, records the start LSN, copies (throttled), and ends with a record marking the consistent point. MySQL: XtraBackup copies InnoDB files and the redo log, then "prepares" (replays) it; the binlog gives PITR after that.
4. **Restore:** pick the newest backup that finished by the target and whose WAL is complete; download (in parallel); combine with incrementals; replay with `restore_command` fetching segments; stop at the target; open the database on a new timeline; run checks; hand it over.
5. **Retention:** expire backups and WAL only when no restore inside the window could need them (section 12).

## 8. Deep dive: fuzzy backups, redo and undo
> **In one line:** an online copy is a mix of moments, and only replaying the WAL from before the copy started to after it ended turns it into one moment.
>
> **Picture:** photographing a ledger page by page while clerks keep writing; the photos disagree with each other until you re-apply every entry written during the session.

- **Why replay starts at the backup's start, not its end:** page 1 was copied at 10:00:01, page 9 at 10:00:09. A write to page 1 at 10:00:05 is missing from the copy. Starting replay at 10:00:09 would never re-apply it. The planted bug `REPLAY_FROM_END` broke 1,228 of 2,000 worlds.
- **Why replaying "too much" is harmless:** page 9 already contains the 10:00:05 write; re-applying it (or skipping it because the page's LSN is newer, which PostgreSQL and InnoDB both check) gives the same result. Redo with after-images and page LSNs is idempotent.
- **Why the target must be after the consistent point:** before the copy ended some pages may hold changes from **after** T, and replay only moves forward. The bug `BACKUP_STARTED_BY_T` (choosing a backup that had started but not finished) broke 935 worlds.
- **Why open transactions are rolled back:** at T some transactions have written but not committed. Restoring "as of T" means as of the committed state. With undo logging (InnoDB, ARIES, my model) recovery undoes them using the before-images; this is why my backups start replay at the **oldest open transaction's** first record. PostgreSQL keeps old row versions and marks the transaction aborted, so nothing needs undoing. The bug `NO_UNDO` broke 1,454 worlds.
- **Inclusive targets:** with `recovery_target_inclusive = true` (PostgreSQL's default, as I know it) a commit at exactly the target time is kept. My bug `TARGET_EXCLUSIVE` (stopping before every record of the target second) broke 1,294 worlds. In practice, give the target as the last good time, or better, the LSN or transaction just before the mistake (find it with `pg_waldump` or `mysqlbinlog`).

## 9. The simulation: correctness, RPO and RTO
> **In one line:** restore 12,000 times against an independent truth, crash a database 20,000 times under four archiving policies, and restore to 20,000 targets under four schedules.
>
> **Picture:** the notary rebuilding test ledgers and comparing them with the originals, entry by entry.

```java
import java.util.*;

public class PitrSim {                                                          // System design Day 98: backup and point-in-time recovery, simulated (seeded, deterministic)
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ---------- the database model: redo/undo WAL, fuzzy online backups ----------
    // WAL record types; every write carries a before-image and an after-image (like InnoDB or ARIES, not PostgreSQL's MVCC).
    static final int BEGIN = 0, WRITE = 1, COMMIT = 2, ABORT = 3;
    record Rec(int lsn, int ts, int type, int txn, int key, long before, long after) {}
    record Backup(int startTs, int endTs, int startLsn, int endLsn, long[] val, int[] pageLsn) {}
    static final class World {
        int keys, seg; List<Rec> wal = new ArrayList<>(); List<Backup> backups = new ArrayList<>(); Set<Integer> missingSegs = new HashSet<>(); int horizon;
    }

    // Build a random world: transactions under strict two-phase locking (a key is held by one open transaction at a time),
    // aborts write compensation records (the before-images, in reverse order) before the ABORT record, backups copy one key per second.
    static World world(Random r, int keys, int horizon, int nBackups, int seg, double missingP) {
        World w = new World(); w.keys = keys; w.seg = seg; w.horizon = horizon;
        long[] cur = new long[keys]; int[] lockedBy = new int[keys]; Arrays.fill(lockedBy, -1);
        record Open(int id, List<int[]> plan, List<Rec> mine, boolean commit) {}
        List<Open> open = new ArrayList<>(); int nextTxn = 0;
        // backups: start times and a random copy order of keys; key i of the order is copied at the end of second start + 1 + i
        int[] bStart = new int[nBackups]; for (int b = 0; b < nBackups; b++) bStart[b] = r.nextInt(Math.max(1, horizon - keys - 2));
        Arrays.sort(bStart);
        int[][] order = new int[nBackups][]; long[][] bval = new long[nBackups][keys]; int[][] bpl = new int[nBackups][keys]; int[] bStartLsn = new int[nBackups];
        for (int b = 0; b < nBackups; b++) { List<Integer> o = new ArrayList<>(); for (int k = 0; k < keys; k++) o.add(k); Collections.shuffle(o, r); order[b] = o.stream().mapToInt(Integer::intValue).toArray(); }
        int[] pageLsn = new int[keys];
        for (int t = 0; t <= horizon; t++) {
            // backups starting at the end of second t-1 note where replay must begin: the oldest open transaction's BEGIN, or the next record
            for (int b = 0; b < nBackups; b++) if (bStart[b] == t) {
                int s = w.wal.size(); for (Open o : open) s = Math.min(s, o.mine.get(0).lsn); bStartLsn[b] = s;
            }
            int n = r.nextInt(4);                                               // new transactions this second
            for (int i = 0; i < n; i++) {
                int nw = 1 + r.nextInt(3); List<int[]> plan = new ArrayList<>();
                for (int j = 0; j < nw; j++) plan.add(new int[]{t + r.nextInt(4), r.nextInt(keys), r.nextInt(1000)});
                plan.sort(Comparator.comparingInt(x -> x[0]));
                Open o = new Open(nextTxn++, plan, new ArrayList<>(), r.nextDouble() < 0.8);
                Rec b = new Rec(w.wal.size(), t, BEGIN, o.id, -1, 0, 0); w.wal.add(b); o.mine.add(b); open.add(o);
            }
            for (Iterator<Open> it = open.iterator(); it.hasNext(); ) {
                Open o = it.next();
                while (!o.plan.isEmpty() && o.plan.get(0)[0] <= t) {
                    int[] p = o.plan.remove(0); int k = p[1];
                    if (lockedBy[k] != -1 && lockedBy[k] != o.id) continue;     // the key is busy: skip this write (keeps the model simple)
                    lockedBy[k] = o.id;
                    Rec x = new Rec(w.wal.size(), t, WRITE, o.id, k, cur[k], p[2]); w.wal.add(x); o.mine.add(x); cur[k] = p[2]; pageLsn[k] = x.lsn;
                }
                if (o.plan.isEmpty() && r.nextInt(3) == 0) {                    // finish a second or more after the last write
                    if (!o.commit) for (int j = o.mine.size() - 1; j >= 1; j--) { Rec m = o.mine.get(j); if (m.type != WRITE) continue;
                        Rec c = new Rec(w.wal.size(), t, WRITE, o.id, m.key, cur[m.key], m.before); w.wal.add(c); cur[m.key] = m.before; pageLsn[m.key] = c.lsn; }
                    w.wal.add(new Rec(w.wal.size(), t, o.commit ? COMMIT : ABORT, o.id, -1, 0, 0));
                    for (Rec m : o.mine) if (m.type == WRITE) lockedBy[m.key] = -1;
                    it.remove();
                }
            }
            for (int b = 0; b < nBackups; b++) { int i = t - bStart[b] - 1; if (i >= 0 && i < keys) { int k = order[b][i]; bval[b][k] = cur[k]; bpl[b][k] = pageLsn[k]; } }
        }
        for (int b = 0; b < nBackups; b++) {
            int endTs = bStart[b] + keys; int endLsn = -1; for (Rec x : w.wal) if (x.ts <= endTs) endLsn = x.lsn;
            w.backups.add(new Backup(bStart[b], endTs, bStartLsn[b], endLsn, bval[b], bpl[b]));
        }
        int nSeg = w.wal.size() / seg + 1; for (int s = 0; s < nSeg; s++) if (r.nextDouble() < missingP) w.missingSegs.add(s);
        return w;
    }

    static int targetLsn(World w, int T) { int t = -1; for (Rec x : w.wal) { if (x.ts > T || (bug("TARGET_EXCLUSIVE") && x.ts == T)) break; t = x.lsn; } return t; }
    static boolean segsPresent(World w, int from, int to) { for (int s = from / w.seg; s <= to / w.seg; s++) if (w.missingSegs.contains(s)) return false; return true; }

    // The restore: newest backup that finished by T and whose WAL is complete; redo from its start, then undo transactions still open at T.
    static long[] restore(World w, int T) {
        int tl = targetLsn(w, T);
        List<Backup> cand = new ArrayList<>(w.backups); cand.sort((x, y) -> y.endTs - x.endTs);
        for (Backup b : cand) {
            if (bug("BACKUP_STARTED_BY_T") ? b.startTs > T : b.endTs > T) continue;
            int from = bug("REPLAY_FROM_END") ? b.endLsn + 1 : b.startLsn;
            if (tl >= from && !bug("IGNORE_GAPS") && !segsPresent(w, from, tl)) continue;
            long[] v = b.val.clone(); int[] pl = b.pageLsn.clone(); Map<Integer, List<Rec>> openW = new LinkedHashMap<>();
            for (int l = Math.max(0, from); l <= tl; l++) {
                if (bug("IGNORE_GAPS") && w.missingSegs.contains(l / w.seg)) continue;
                Rec x = w.wal.get(l);
                if (x.type == BEGIN) openW.put(x.txn, new ArrayList<>());
                else if (x.type == WRITE) { if (x.lsn > pl[x.key]) { v[x.key] = x.after; pl[x.key] = x.lsn; } openW.computeIfAbsent(x.txn, z -> new ArrayList<>()).add(x); }
                else openW.remove(x.txn);
            }
            if (!bug("NO_UNDO")) for (List<Rec> ws : openW.values()) for (int j = ws.size() - 1; j >= 0; j--) v[ws.get(j).key] = ws.get(j).before;
            return v;
        }
        return null;                                                            // not recoverable to T
    }

    // Independent truth: apply committed transactions (commit at or before T) in commit order, each one's last write per key.
    static long[] truth(World w, int T) {
        long[] v = new long[w.keys]; Map<Integer, Map<Integer, Long>> last = new HashMap<>();
        for (Rec x : w.wal) {
            if (x.ts > T) break;
            if (x.type == WRITE) last.computeIfAbsent(x.txn, z -> new HashMap<>()).put(x.key, x.after);
            if (x.type == COMMIT && last.containsKey(x.txn)) for (var e : last.get(x.txn).entrySet()) v[e.getKey()] = e.getValue();
        }
        return v;
    }
    // Independent recoverability: some backup finished by T has every segment from its start LSN through the last record at or before T.
    static boolean recoverable(World w, int T) {
        int tl = -1; for (Rec x : w.wal) if (x.ts <= T) tl = x.lsn;
        for (Backup b : w.backups) if (b.endTs <= T && (tl < b.startLsn || segsPresent(w, b.startLsn, tl))) return true;
        return false;
    }

    // Retention: keep every backup that ended inside the window, plus the newest one that ended before it; WAL from that one's start.
    static List<Backup> retain(World w, int now, int window) {
        List<Backup> keep = new ArrayList<>(); Backup anchor = null;
        for (Backup b : w.backups) { if (b.endTs > now) continue; if (b.endTs >= now - window) keep.add(b); else if (!bug("RETAIN_CUT") && (anchor == null || b.endTs > anchor.endTs)) anchor = b; }
        if (anchor != null) keep.add(anchor);
        return keep;
    }

    static int checkWorlds(int n, long seed, boolean print) {
        Random r = new Random(seed); int bad = 0, restores = 0, refused = 0, refusedGap = 0, gapWorlds = 0, retainChecks = 0;
        for (int i = 0; i < n; i++) {
            int keys = 3 + r.nextInt(8), horizon = 40 + r.nextInt(80);
            World w = world(r, keys, horizon, 1 + r.nextInt(4), 3 + r.nextInt(10), r.nextDouble() < 0.3 ? 0.15 : 0);
            if (!w.missingSegs.isEmpty()) gapWorlds++;
            boolean ok = true;
            for (int q = 0; q < 6 && ok; q++) {
                int T = r.nextInt(horizon + 1); long[] got = restore(w, T); boolean rec = recoverable(w, T);
                if (got == null) { refused++; if (rec) ok = false; final int TT = T; if (w.backups.stream().anyMatch(b -> b.endTs <= TT)) refusedGap++; }
                else { restores++; if (!rec || !Arrays.equals(got, truth(w, T))) ok = false; }
            }
            // retention: with no lost segments, every T in [now - window, now] that some backup could serve before pruning must still be served after it
            if (ok && w.missingSegs.isEmpty()) {
                int now = horizon, window = r.nextInt(horizon); World p = new World(); p.keys = w.keys; p.seg = w.seg; p.wal = w.wal; p.horizon = w.horizon; p.backups = retain(w, now, window);
                for (int T = now - window; T <= now && ok; T++) { retainChecks++; if (recoverable(w, T) && !recoverable(p, T)) ok = false; }
            }
            if (!ok) bad++;
        }
        if (print) System.out.printf("  %,d random worlds (3–10 keys, 40–119 s, 1–4 backups, %,d with lost WAL segments): %,d restores matched the commit-order truth, %,d correctly refused (%,d because a needed segment was lost, the rest before any backup had finished), %,d retention points checked; worlds failing: %d%n", n, gapWorlds, restores, refused, refusedGap, retainChecks, bad);
        return bad;
    }

    public static void main(String[] args) {
        System.out.println("== 1. Restore to a point in time: correctness ==");
        Random r = new Random(98);
        World w = world(r, 6, 60, 2, 8, 0);
        System.out.printf("  example world: %d keys, %d WAL records over %d s, segments of %d records%n", w.keys, w.wal.size(), w.horizon, w.seg);
        for (Backup b : w.backups) System.out.printf("  backup copied from %d s to %d s: replay must start at LSN %d (the oldest open transaction), consistent from LSN %d%n", b.startTs, b.endTs, b.startLsn, b.endLsn);
        int[] Ts = {20, w.backups.get(0).endTs, 45, 60};
        for (int T : Ts) { long[] g = restore(w, T); System.out.printf("  restore to %2d s: %s, truth %s%n", T, g == null ? "refused (no backup finished by then)" : Arrays.toString(g), Arrays.toString(truth(w, T))); }
        int checks = checkWorlds(2000, 1998, true);
        String[] bugs = {"REPLAY_FROM_END", "BACKUP_STARTED_BY_T", "NO_UNDO", "TARGET_EXCLUSIVE", "IGNORE_GAPS", "RETAIN_CUT"}; int caught = 0;
        for (String b : bugs) { BUGS.add(b); int f = checkWorlds(2000, 1998, false); BUGS.remove(b); caught += f > 0 ? 1 : 0; System.out.printf("  planted bug %-20s worlds failing: %,d%n", b, f); }
        System.out.printf("  real design: %d of 2,000 worlds failing; %d/%d planted bugs caught%n", checks, caught, bugs.length);

        System.out.println("\n== 2. How much is lost when the primary dies (RPO) ==");
        rpo();
        System.out.println("\n== 3. Restore time (RTO) and storage by backup schedule ==");
        rto();
    }

    // ---------- part 2: WAL archiving policies; one database for 30 days, busy days and quiet nights ----------
    static void rpo() {
        Random r = new Random(9898); int D = 30 * 86_400; double seg = 16 * 1024 * 1024;
        double[] bytes = new double[D];                                         // WAL bytes written in each second
        for (int s = 0; s < D; s++) { double hour = (s % 86_400) / 3600.0; double rate = 8_000 + 992_000 * Math.max(0, Math.sin(Math.PI * (hour - 7) / 14)); // 8 KB/s at night, up to 1 MB/s mid-afternoon
            bytes[s] = rate * (0.5 + r.nextDouble()); }
        String[] names = {"full segments only", "archive_timeout = 300 s", "archive_timeout = 60 s", "streaming (1 s behind)"}; int[] timeouts = {Integer.MAX_VALUE, 300, 60, 1};
        double upload = 0.7;                                                    // seconds to upload and confirm a segment
        int crashes = 20_000; int[] crashAt = new int[crashes]; for (int i = 0; i < crashes; i++) crashAt[i] = 86_400 + r.nextInt(D - 86_400);
        System.out.printf("  one database, 30 days, WAL 8 KB/s at night to about 1 MB/s at 2 pm (%.1f GB/day); %,d crash times at random after day 1; a segment is safe %.1f s after it is closed%n", Arrays.stream(bytes).sum() / 30 / 1e9, crashes, upload);
        System.out.printf("  %-26s %10s %10s %10s %10s %12s%n", "policy", "median", "p99", "worst", "night p50", "uploads/day");
        for (int p = 0; p < names.length; p++) {
            // closeAt[k] = the second segment k (or a forced switch) was closed; everything written before it is in that segment or earlier
            List<Integer> closes = new ArrayList<>(); double fill = 0; int last = 0;
            for (int s = 0; s < D; s++) { fill += bytes[s]; if (fill >= seg || (s + 1 - last >= timeouts[p] && fill > 0)) { closes.add(s + 1); fill = fill >= seg ? fill - seg : 0; last = s + 1; } }
            int[] c = closes.stream().mapToInt(Integer::intValue).toArray(); double[] loss = new double[crashes]; List<Double> night = new ArrayList<>();
            for (int i = 0; i < crashes; i++) {
                double t = crashAt[i]; int j = Arrays.binarySearch(c, (int) Math.floor(t - upload)); if (j < 0) j = -j - 2;   // last close whose upload finished
                loss[i] = t - c[j]; int hour = (crashAt[i] % 86_400) / 3600; if (hour < 6) night.add(loss[i]);
            }
            Arrays.sort(loss); Collections.sort(night);
            System.out.printf("  %-26s %8.0f s %8.0f s %8.0f s %8.0f s %12s%n", names[p], loss[crashes / 2], loss[(int) (crashes * 0.99)], loss[crashes - 1], night.get(night.size() / 2), timeouts[p] == 1 ? "(a stream)" : String.format("%,.0f", c.length / 30.0));
        }
    }

    // ---------- part 3: schedules over a 14-day window; random restore targets ----------
    static void rto() {
        double size = 400, walDay = 40, change = 0.10, down = 0.5, replay = 0.05, zipD = 2, zipW = 3;   // GB, GB/day, share, GB/s, GB/s; download sizes are uncompressed, stored sizes compressed
        int window = 14, days = 120; Random r = new Random(989898);
        String[] names = {"weekly full", "daily full", "weekly full + daily differential", "weekly full + daily incremental"};
        System.out.printf("  400 GB database, 40 GB of WAL a day, 10%% of pages change a day; download 0.5 GB/s, replay 50 MB/s; %d-day window; 20,000 random targets inside it on day %d%n", window, days);
        System.out.printf("  %-34s %12s %10s %10s %10s%n", "schedule", "stored", "median", "p99", "worst");
        for (int p = 0; p < names.length; p++) {
            // backups: (time in hours, isFull); an incremental's size grows with the hours since the last full (pages changed since then; a page changed twice counts once)
            List<double[]> bk = new ArrayList<>(); double lastFull = 0;
            for (int h = 0; h <= days * 24; h++) {
                boolean full = p == 1 ? h % 24 == 0 : h % 168 == 0;
                boolean inc = !full && p >= 2 && h % 24 == 0;
                if (full) { bk.add(new double[]{h, 1, size}); lastFull = h; }
                else if (inc) bk.add(new double[]{h, 0, p == 2 ? size * (1 - Math.pow(1 - change, (h - lastFull) / 24.0)) : size * change});   // differential: since the full; incremental: since the previous backup
            }
            double now = days * 24, ws = now - window * 24;
            // retention: everything from the newest full that finished at or before the window start
            double anchor = 0; for (double[] b : bk) if (b[1] == 1 && b[0] <= ws) anchor = b[0];
            double stored = 0; for (double[] b : bk) if (b[0] >= anchor && b[0] <= now) stored += b[2] / zipD;
            stored += (now - anchor) / 24 * walDay / zipW;
            double[] t = new double[20_000];
            for (int i = 0; i < t.length; i++) {
                double T = ws + r.nextDouble() * (now - ws); double[] lastB = null; double fullS = 0, since = 0;
                for (double[] b : bk) { if (b[0] > T) break; if (b[1] == 1) { fullS = b[2]; since = 0; } else since = p == 2 ? b[2] : since + b[2]; lastB = b; }
                double dl = fullS + since;                                      // the full plus the latest differential, or the full plus every incremental since it
                t[i] = dl / down + (T - lastB[0]) / 24 * walDay / replay;
            }
            Arrays.sort(t);
            System.out.printf("  %-34s %,9.0f GB %8.0f s %8.0f s %8.0f s%n", names[p], stored, t[t.length / 2], t[(int) (t.length * 0.99)], t[t.length - 1]);
        }
    }
}
```

Real output (JDK 21):

```text
== 1. Restore to a point in time: correctness ==
  example world: 6 keys, 281 WAL records over 60 s, segments of 8 records
  backup copied from 1 s to 7 s: replay must start at LSN 0 (the oldest open transaction), consistent from LSN 32
  backup copied from 34 s to 40 s: replay must start at LSN 124 (the oldest open transaction), consistent from LSN 191
  restore to 20 s: [198, 0, 352, 257, 264, 302], truth [198, 0, 352, 257, 264, 302]
  restore to  7 s: [0, 0, 0, 202, 750, 961], truth [0, 0, 0, 202, 750, 961]
  restore to 45 s: [364, 512, 141, 677, 417, 396], truth [364, 512, 141, 677, 417, 396]
  restore to 60 s: [364, 630, 184, 84, 814, 904], truth [364, 630, 184, 84, 814, 904]
  2,000 random worlds (3–10 keys, 40–119 s, 1–4 backups, 616 with lost WAL segments): 5,581 restores matched the commit-order truth, 6,419 correctly refused (2,152 because a needed segment was lost, the rest before any backup had finished), 54,542 retention points checked; worlds failing: 0
  planted bug REPLAY_FROM_END      worlds failing: 1,228
  planted bug BACKUP_STARTED_BY_T  worlds failing: 935
  planted bug NO_UNDO              worlds failing: 1,454
  planted bug TARGET_EXCLUSIVE     worlds failing: 1,294
  planted bug IGNORE_GAPS          worlds failing: 596
  planted bug RETAIN_CUT           worlds failing: 858
  real design: 0 of 2,000 worlds failing; 6/6 planted bugs caught

== 2. How much is lost when the primary dies (RPO) ==
  one database, 30 days, WAL 8 KB/s at night to about 1 MB/s at 2 pm (32.5 GB/day); 20,000 crash times at random after day 1; a segment is safe 0.7 s after it is closed
  policy                         median        p99      worst  night p50  uploads/day
  full segments only               37 s     2041 s     2115 s     1030 s        1,938
  archive_timeout = 300 s          28 s      294 s      300 s      148 s        2,044
  archive_timeout = 60 s           18 s       59 s       60 s       31 s        2,593
  streaming (1 s behind)            1 s        1 s        1 s        1 s   (a stream)

== 3. Restore time (RTO) and storage by backup schedule ==
  400 GB database, 40 GB of WAL a day, 10% of pages change a day; download 0.5 GB/s, replay 50 MB/s; 14-day window; 20,000 random targets inside it on day 120
  schedule                                 stored     median        p99      worst
  weekly full                              800 GB     3586 s     6345 s     6400 s
  daily full                             3,187 GB     1200 s     1592 s     1600 s
  weekly full + daily differential       1,533 GB     1408 s     1924 s     1975 s
  weekly full + daily incremental        1,060 GB     1445 s     2024 s     2080 s
```

- **Part 1:** in the example world, the first backup copied keys from 1 s to 7 s; replay starts at LSN 0 (a transaction was open) and the copy is consistent from LSN 32. A restore to 7 s, the very second the copy finished, works; a restore to 45 s uses the second backup. In the 2,000 worlds every restore matched the commit-order truth, every refusal was right (a target before any backup had finished, or a needed segment lost), and pruning never shrank the window. Each planted bug failed the checks in 596 to 1,454 worlds.
- **Part 2:** see section 10.
- **Part 3:** see section 11.

## 10. Deep dive: RPO: how much a crash loses
> **In one line:** whatever WAL has not reached the archive is lost with the machine, so RPO is the age of the oldest unarchived write; segments that fill slowly make it long.
>
> **Picture:** a courier who leaves only when his bag is full: at night, the bag waits for hours.

- **Full segments only:** median loss 37 s (a segment fills in about 17 s at the afternoon peak), but at night a 16 MB segment takes about 35 minutes, so the worst loss was 2,115 s and the night median 1,030 s.
- **`archive_timeout`:** forces a switch after N seconds if anything was written. 300 s capped loss at 300 s; 60 s capped it at 60 s (median 18 s) for 2,593 uploads a day instead of 1,938. PostgreSQL pads a switched segment to 16 MB, but it compresses to almost nothing, so the cost is the number of uploads, not bytes.
- **Streaming:** about 1 s, at the cost of a long-lived connection per database to a receiver that must itself be highly available.
- **Zero loss** needs a synchronous copy (a synchronous standby or a synchronous WAL receiver in another zone): every commit waits for a network round trip. Most services offer about a minute by default and second-level with streaming.
- **Monitor the archive lag** (now minus the newest archived commit time), not just "archiving succeeded": a stuck `archive_command` makes RPO grow silently and then fills the disk.

## 11. Deep dive: RTO: schedules, and replay speed timed
> **In one line:** restore time = download the base + apply incrementals + replay WAL since the last backup; frequent backups shorten replay and cost storage.
>
> **Picture:** rebuilding the ledger from Sunday's photo takes longer on Saturday than on Monday.

- **Weekly full:** cheapest (800 GB) but up to 6,400 s, most of it replaying six days of WAL.
- **Daily full:** at most 1,600 s, but 3,187 GB stored.
- **Weekly full + daily differential:** each differential holds every page changed since the full, so a restore downloads two files (at most 1,975 s); 1,533 GB stored.
- **Weekly full + daily incremental:** each holds only the pages changed since the previous backup, so storage is lowest among the frequent schedules (1,060 GB), but a restore must download the full plus up to six incrementals (at most 2,080 s), and losing one breaks the chain. pgBackRest offers all three types, as I know it.
- These are one day's figures (day 120, 15 days of chain kept); the estimate's 1,440 GB is the worst case, when the window starts just after a full and 21 days must be kept.
- **Replay speed** is the other lever. Timed in memory:

```java
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public class PitrBench {                                                        // System design Day 98: the CPU side of a restore, timed (numbers vary by run)
    static long sink;
    static double best(Runnable job, int reps) { double b = Double.MAX_VALUE; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); job.run(); b = Math.min(b, (System.nanoTime() - t) / 1e6); } return b; }
    static long mix(long old, long x) { long h = old ^ x; for (int i = 0; i < 64; i++) { h ^= h << 13; h ^= h >>> 7; h ^= h << 17; } return h; }   // depends on the old value, so order per key matters
    public static void main(String[] a) throws Exception {
        Random r = new Random(98);
        int MB = 256; byte[] seg = new byte[MB << 20]; r.nextBytes(seg); int block = 8192;
        System.out.printf("== Checksums: verifying %d MB of WAL in %,d-byte blocks (best of 5) ==%n", MB, block);
        double t32 = best(() -> { CRC32 c = new CRC32(); long s = 0; for (int o = 0; o < seg.length; o += block) { c.reset(); c.update(seg, o, block); s += c.getValue(); } sink += s; }, 5);
        double t32c = best(() -> { CRC32C c = new CRC32C(); long s = 0; for (int o = 0; o < seg.length; o += block) { c.reset(); c.update(seg, o, block); s += c.getValue(); } sink += s; }, 5);
        System.out.printf("  CRC32:  %6.1f ms = %,6.0f MB/s%n  CRC32C: %6.1f ms = %,6.0f MB/s%n", t32, MB / (t32 / 1000), t32c, MB / (t32c / 1000));

        int N = 8_000_000, K = 1_000_000;                                       // WAL records: lsn (8 B), key (4 B), pad (4 B), value (8 B) = 24 B
        ByteBuffer wal = ByteBuffer.allocate(N * 24);
        for (int i = 0; i < N; i++) { int k = r.nextDouble() < 0.5 ? r.nextInt(K / 100) : r.nextInt(K); wal.putLong(i).putInt(k).putInt(0).putLong(r.nextInt(1_000_000)); }
        System.out.printf("%n== Replay: %,d records (%,d MB) onto %,d keys, half the writes on 1%% of the keys (best of 3) ==%n", N, N * 24 / 1_000_000, K);
        long[][] res = new long[3][];
        double tMap = best(() -> { HashMap<Integer, Long> m = new HashMap<>(); ByteBuffer b = wal.duplicate().rewind();
            for (int i = 0; i < N; i++) { b.getLong(); int k = b.getInt(); b.getInt(); m.put(k, b.getLong()); }
            long[] v = new long[K]; m.forEach((k, x) -> v[k] = x); res[0] = v; }, 3);
        double tArr = best(() -> { long[] v = new long[K]; ByteBuffer b = wal.duplicate().rewind();
            for (int i = 0; i < N; i++) { b.getLong(); int k = b.getInt(); b.getInt(); v[k] = b.getLong(); } res[1] = v; }, 3);
        int W = 4; ExecutorService ex = Executors.newFixedThreadPool(W);
        double tPar = best(() -> { long[] v = new long[K]; List<Future<?>> fs = new ArrayList<>();
            for (int w = 0; w < W; w++) { int me = w; fs.add(ex.submit(() -> { ByteBuffer b = wal.duplicate().rewind();   // each worker reads every record and applies its own keys: order per key is kept
                for (int i = 0; i < N; i++) { int base = i * 24; int k = b.getInt(base + 8); if (k % W == me) v[k] = b.getLong(base + 16); } })); }
            try { for (Future<?> f : fs) f.get(); } catch (Exception e) { throw new RuntimeException(e); } res[2] = v; }, 3);
        // the same two ways when applying a record costs real CPU (64 rounds of mixing stand in for decoding and updating a page)
        long[][] heavy = new long[2][];
        double hSer = best(() -> { long[] v = new long[K]; ByteBuffer b = wal.duplicate().rewind();
            for (int i = 0; i < N; i++) { int base = i * 24; int k = b.getInt(base + 8); v[k] = mix(v[k], b.getLong(base + 16)); } heavy[0] = v; }, 3);
        double hPar = best(() -> { long[] v = new long[K]; List<Future<?>> fs = new ArrayList<>();
            for (int w = 0; w < W; w++) { int me = w; fs.add(ex.submit(() -> { ByteBuffer b = wal.duplicate().rewind();
                for (int i = 0; i < N; i++) { int base = i * 24; int k = b.getInt(base + 8); if (k % W == me) v[k] = mix(v[k], b.getLong(base + 16)); } })); }
            try { for (Future<?> f : fs) f.get(); } catch (Exception e) { throw new RuntimeException(e); } heavy[1] = v; }, 3);
        ex.shutdown();
        System.out.printf("  HashMap<Integer, Long>:           %6.0f ms = %,5.0f MB/s%n", tMap, N * 24 / 1e6 / (tMap / 1000));
        System.out.printf("  long[] by key:                    %6.0f ms = %,5.0f MB/s%n", tArr, N * 24 / 1e6 / (tArr / 1000));
        System.out.printf("  long[], %d workers split by key:   %6.0f ms = %,5.0f MB/s%n", W, tPar, N * 24 / 1e6 / (tPar / 1000));
        System.out.printf("  with a costly apply, 1 thread:     %6.0f ms = %,5.0f MB/s%n", hSer, N * 24 / 1e6 / (hSer / 1000));
        System.out.printf("  with a costly apply, %d workers:   %6.0f ms = %,5.0f MB/s%n", W, hPar, N * 24 / 1e6 / (hPar / 1000));
        System.out.printf("  costly apply: serial and parallel states equal: %b%n", Arrays.equals(heavy[0], heavy[1]));
        System.out.printf("  HashMap and long[] states equal: %b%n  serial and parallel states equal: %b%n", Arrays.equals(res[0], res[1]), Arrays.equals(res[1], res[2]));
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
== Checksums: verifying 256 MB of WAL in 8,192-byte blocks (best of 5) ==
  CRC32:    27.5 ms =  9,303 MB/s
  CRC32C:   27.2 ms =  9,404 MB/s

== Replay: 8,000,000 records (192 MB) onto 1,000,000 keys, half the writes on 1% of the keys (best of 3) ==
  HashMap<Integer, Long>:              868 ms =   221 MB/s
  long[] by key:                        63 ms = 3,024 MB/s
  long[], 4 workers split by key:       65 ms = 2,974 MB/s
  with a costly apply, 1 thread:        883 ms =   217 MB/s
  with a costly apply, 4 workers:      356 ms =   539 MB/s
  costly apply: serial and parallel states equal: true
  HashMap and long[] states equal: true
  serial and parallel states equal: true
```

- **Checksums** (CRC32 9,303–10,430 MB/s, CRC32C 8,094–10,618 MB/s) are far faster than a network or disk, so verify every segment and block on upload and on restore.
- **Where the records go matters:** applying 8 million records to a `HashMap<Integer, Long>` took 736–914 ms (boxing and hashing), to a `long[]` 58–63 ms. Real redo is bound by reading and writing pages, which is why a replica's replay can fall behind its primary.
- **Parallel redo:** splitting records by key keeps the per-key order (which is all redo needs). With a trivial apply 4 workers took 62–69 ms, no faster than one, because each still reads the whole log; with a costly apply they took 314–459 ms against 856–917 ms. Real systems do versions of this, as I know them: MySQL replicas apply independent transactions in parallel (by write sets), Aurora's storage nodes apply redo per page, and PostgreSQL 15 prefetches the pages recovery will need.
- **Other tricks:** restore from a recent storage snapshot (EBS-style) plus WAL; keep a delayed replica (an hour behind) for fast "undo the last hour"; download in parallel streams.

## 12. Deep dive: retention, timelines and safety
> **In one line:** keep everything a restore inside the window could need, never let two histories overwrite each other, and make backups impossible to delete by the people (or malware) who can delete the database.
>
> **Picture:** the vault keeps last Sunday's photo even though it is older than two weeks, because Monday's entries need it.

- **The anchor rule:** to restore to the window's first second you need the newest full (and its incrementals) that finished **before** that second, plus WAL from that backup's start. Deleting "everything older than 14 days" shrinks the real window to 7–14 days. The bug `RETAIN_CUT` broke 858 worlds.
- **Expire WAL by backup, not by age:** WAL older than the oldest kept backup's start LSN can go; nothing else.
- **Timelines:** restoring to 14:02 and opening the database creates timeline 2 branching at that LSN; timeline 1's later WAL still exists. Without the `.history` file and timeline ids, the new database's segments would overwrite the old ones and a second restore (to 14:10 on the old history) would be impossible.
- **A gap is fatal:** one lost segment makes every target after it unreachable from every backup before it (the bug `IGNORE_GAPS` silently skipped one and restored wrong data in 596 worlds). Check continuity in the catalog and after uploads, and take a new full immediately when a gap appears.
- **Ransomware and mistakes:** object lock (write once, read many) for the retention period, a separate account and keys for the backup bucket, deletion only by the expiry job, MFA for policy changes, a copy in another region. Encrypt with a per-tenant KMS key, and back up the key policy: if the key is deleted, so are the backups.
- **Deletion requests:** when a customer deletes a database, keep its backups only as long as the contract says (often a final snapshot), then delete everything including copies; record it.

## 13. Failures
> **In one line:** what breaks, and what the service does.
>
> **Picture:** the notary's fire drill.

| Failure | What happens | What we do |
|---|---|---|
| Object storage slow or down | Segments queue on the database disk | Retry with backoff; alert on archive lag; the database disk is the buffer, size it and watch it |
| A segment upload half-written | Restore would read garbage | Upload to a temporary name, verify the checksum, then rename; report success only after |
| A lost or corrupt segment | Restores past it fail | Catalog continuity check; take a new full at once; show the gap in `recoverable-window` |
| Backup agent crashes mid-backup | Half a backup | Mark FAILED; never use a backup without its consistent point; restart it |
| Primary dies | Unarchived WAL lost | RPO as designed (section 10); restore to the latest archived point, or promote a replica |
| Wrong target time (time zone) | Restored to the wrong hour | Targets carry a zone; show the nearest commits before restoring; restores never overwrite |
| Restore takes too long | RTO missed | Parallel download and replay; recent snapshot; delayed replica; more frequent backups |
| Region lost | Backups there gone | Cross-region copies with their own keys; tested restores in the second region |
| Encryption key deleted | Backups unreadable | Key deletion waiting period; key policy backed up; alarm on key state |

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces the programs lean on.
>
> **Picture:** the notary's tools.

| Built-in | What it does here | Cost |
|---|---|---|
| `java.util.zip.CRC32` / `CRC32C` | Checksums each 8 KB block of WAL | O(n), about 10 GB/s here (both use CPU instructions) |
| `ByteBuffer.getLong(int)` / `getInt(int)` | Reads WAL records at fixed offsets without copying | O(1) each |
| `ByteBuffer.duplicate()` | A separate position per worker over the same bytes | O(1) |
| `HashMap<Integer, Long>` | The slow replay target: boxing plus hashing | O(1) average, many allocations |
| `long[]` | The fast replay target when keys are dense | O(1) |
| `ExecutorService` / `Future.get()` | Runs parallel redo workers and waits for them | Thread start once; `get` blocks |
| `Arrays.binarySearch` | Finds the last archived segment before a crash time | O(log n); returns −(insertion point) − 1 when absent |
| `record` | WAL records and backups as immutable values | Fields, `equals` and `hashCode` for free |
| `Collections.shuffle(list, rnd)` | The order a backup copies keys in | O(n), deterministic with a seeded `Random` |

## 15. Common mistakes
> **In one line:** the ways backups turn out not to work when needed.
>
> **Picture:** the empty vault discovered on the day of the fire.

1. **Never restoring:** backups that fail on restore (missing WAL, wrong key, incompatible version) are found during the incident. Run drills.
2. **Treating replicas as backups:** a replica copies `DROP TABLE` in milliseconds.
3. **Retention by age only:** deleting the full that anchors the window (section 12).
4. **Copying files without the WAL of the copy period:** a fuzzy copy is not a backup on its own.
5. **No `archive_timeout` on quiet databases:** RPO of hours at night (2,115 s worst here).
6. **Restoring over the original:** destroys evidence and newer good data; restore to a new database and copy back what is needed.
7. **Ignoring archive failures:** the database's disk fills with WAL and it stops.
8. **Backups deletable with the database's credentials:** ransomware deletes both.
9. **Target times without a time zone, or exclusive when inclusive was meant:** the last good transaction is lost or the bad one is kept.
10. **Incremental chains never re-based:** one lost incremental breaks every later restore; take fulls regularly.

## 16. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the notary's checklist.

- [ ] Restore target exactly at a backup's consistent point (works) and one second before (uses the previous backup or is refused).
- [ ] Target before the first backup finished: refused clearly, with the earliest restorable time.
- [ ] A transaction open across the target: rolled back (or invisible).
- [ ] A commit exactly at the target time: kept when inclusive.
- [ ] A lost segment: detected in the catalog, shown as a gap, a new full started.
- [ ] Retention keeps the anchor full and its WAL; the window's first second restores.
- [ ] Restore after a previous restore: timelines respected.
- [ ] Quiet databases: `archive_timeout` or streaming.
- [ ] Archive outage: alert before the database disk fills.
- [ ] Restores land in a new database; checks run before hand-over.
- [ ] Cross-region copy restorable in the other region, with its own keys.
- [ ] Deleted database: backups kept and deleted as the contract says.

## 17. Interview questions with answers
> **In one line:** short answers worth memorising.
>
> **Picture:** the notary's exam.

1. **How does PITR work?** Restore a base backup, replay WAL from the backup's start to the target, roll back what was uncommitted at the target, and open the database on a new timeline.
2. **Why do you need WAL from the start of the base backup?** The copy is fuzzy: pages copied early miss writes made during the copy.
3. **RPO vs RTO?** RPO: how much data may be lost (driven by archiving); RTO: how long a restore may take (driven by download plus replay).
4. **How do you reduce RPO?** `archive_timeout`, WAL streaming, or a synchronous copy for zero loss.
5. **How do you reduce RTO?** More frequent fulls or differentials, parallel download and replay, storage snapshots, a delayed replica, restoring to bigger machines.
6. **Full vs differential vs incremental?** Everything / pages changed since the full / pages changed since the previous backup; differentials restore in two steps, incrementals store less but chain.
7. **Why isn't a replica a backup?** It replicates mistakes and corruption immediately; it protects against machine loss, not history loss.
8. **What is a timeline?** A branch of WAL history created when a restore opens the database before the end of the old history; it keeps both histories.
9. **How do you know backups work?** Automated restore drills with checks (row counts, checksums, application queries), and alerts on archive lag and gaps.
10. **What retention rule is correct?** Keep every backup inside the window plus the newest one before it, and WAL from that one's start.
11. **How do you protect backups from ransomware?** Object lock, separate account and keys, cross-region copy, no delete permission for database credentials.
12. **Someone ran `DELETE` without `WHERE` at 14:03. What now?** Find the transaction's LSN (`pg_waldump`, `mysqlbinlog`), restore a new database to just before it, then copy the deleted rows back into production; don't restore over production.

## 18. Scenario-based questions
> **In one line:** short scenarios with the answer to give.
>
> **Picture:** the notary's case files.

1. **"Our quiet database lost 30 minutes of data when its disk died."** Without `archive_timeout`, a segment took that long to fill; set it to 60 s or stream WAL.
2. **"Restoring last Saturday's state takes two hours."** Six days of replay after a weekly full; add daily differentials or incrementals, or parallel replay.
3. **"The restore says it can't reach 03:10 even though retention is 14 days."** A segment is missing; the catalog should have shown the gap and triggered a new full.
4. **"We need 5 minutes RTO for a 2 TB database."** A download-and-replay restore can't do it; keep a warm standby or delayed replica, or restore from storage snapshots.
5. **"Storage bills for backups doubled."** Daily fulls or too long a chain; move to weekly fulls with incrementals, compress, and expire by the anchor rule.
6. **"An attacker deleted our database and its snapshots."** Snapshots in the same account; use object lock and a separate backup account, and copy to another region.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-98-practice-problems.md](day-98-practice-problems.md): estimates (WAL upload rate, backup storage, restore time), three design exercises with model answers, and six Java problems (choosing the backup for a target, the replay range, rolling back open transactions, finding WAL gaps, the retention anchor, and the RPO under `archive_timeout`).
- **Quick revision:**
  - PITR = base backup + WAL from its start + stop at the target + undo open transactions + new timeline.
  - Target must be after the backup's consistent point; inclusive keeps commits at the target.
  - RPO: archive full segments only (2,115 s worst at night), `archive_timeout = 60 s` (60 s), streaming (1 s).
  - RTO: download + replay; weekly full 6,400 s worst, daily full 1,600 s, differential 1,975 s, incremental 2,080 s.
  - Retention: keep the anchor backup before the window; expire WAL by backup.
  - Safety: object lock, separate account and keys, cross-region copy, drills.
