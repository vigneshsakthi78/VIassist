# Day 87: Design Bitcask, a log-structured hash table (every write is appended to the end of a log file, an in-memory hash map called the keydir remembers where each key's newest value lives, so a read is one lookup plus one disk read; a CRC on every record lets recovery cut off a half-written tail after a crash, a merge rewrites only live values into new files with hint files beside them, and a reopen after a merge read 220,000 bytes of hints instead of 25,620,000 bytes of log; syncing every write cost 97–157 µs a put on this box, against 2.9–4.0 µs with a sync every 100 writes)

**Goal:**
- Design **Bitcask** (Sheehy and Smith, "Bitcask: A Log-Structured Hash Table for Fast Key/Value Data", Basho, 2010, the storage engine behind Riak, as I know it): `put(k, v)`, `get(k)`, `delete(k)`, `sync()`, `merge()`, `close()`, and recovery on open.
- Get the details right:
  - **Append only.** A record is `crc | key length | value length | key | value`; a delete appends a **tombstone** (value length −1). Nothing in a file is ever changed in place.
  - **The keydir** maps every live key to `(file id, value offset, value length)`. It lives in memory and is rebuilt on open.
  - **Files rotate** at a size limit; the old file is synced and never written again. Only the newest file (the **active** one) can have a torn tail.
  - **Recovery** reads files in id order and records in file order (later wins), checks every CRC, and in the active file cuts the log at the first bad record.
  - **Merge** copies live records into new files, writes a **hint file** per merged file (key, value position, length), commits them by sync plus rename, and only then deletes the old files, oldest first. Merged files get ids between the old files and the active file.
- Know what interviewers probe: why appends are fast, why every key must fit in memory, what happens on a crash in the middle of a write or a merge, how deletes survive a merge, how sync policy trades durability for speed, and how Bitcask compares with an LSM tree (Day 53) and a B+ tree (Day 55).
- Ready for: "Design a key-value store that persists to disk", "Design the storage engine for a cache that must survive restarts", "How does a log-structured store recover from a crash?", "How do you compact an append-only log?", "Bitcask vs LSM tree".

**Run:** `javac BitcaskLab.java && java BitcaskLab` on JDK 21 (about 9 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design's 2,000 random runs, and the experiments). The timed part writes real files in a temporary folder next to it and deletes them: `java BitcaskTimed.java` (about 2 s; its times change on every run and on every disk).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share; its disk is a virtual disk, so the timed numbers say little about a laptop SSD or a cloud volume.
- `BitcaskLab` printed the same output on 6 runs (md5 `ed607842`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The disk is simulated** so that crashes can be exact: each file has its bytes and a count of how many are synced. `crash()` keeps every synced byte plus a random part of the unsynced ones, and one time in three turns one of the kept unsynced bytes into garbage (a half-written sector).
- **The model check:**
  - **Each random run** picks a file limit of 48, 96, 256 or 4,096 bytes, 1 to 12 keys, sync-every-write or not, and 1 to 200 steps: puts (45%), deletes (10%), gets (20%), `sync` (5%), merges (5%, half of them cut short by a crash at a random operation), crashes (10%) and clean reopens (5%).
  - **The model** is a `TreeMap` of what the store should hold, plus the list of **allowed states**: every state since the last point that is durable (a `sync`, a rotation, a finished merge, a clean close; every write in sync-every-write mode). After a crash, the recovered keys and values must equal one of the allowed states exactly. That is the contract of an append-only log: a crash loses a suffix of unsynced writes, never a write in the middle, and never invents a value.
  - **Checked after every step:** every key's value against the model; every `get`.
  - 2,000 runs made 200,966 steps (90,940 puts, 20,105 deletes), 9,881 merges and 22,794 crashes, each followed by recovery.
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **Renames and deletes are atomic and durable at once** in the simulated disk. On a real file system you also sync the directory after a rename or create (section 11).
  - **One thread.** Real Bitcask lets readers run while one writer appends; section 10 says how.
  - **`get` trusts the keydir** and doesn't re-check the CRC on every read; recovery checks every record.
  - **No expiry, no key-size limits, no file handles to manage.**
- **Things I changed after a run:**
  - **Test 7 first failed in the real design.** I had set a file limit of 40 bytes expecting one 20-byte record per file, but two fit, so the newest file held k4 and k5, and the crash dropped both. The code was right; the test now uses a 20-byte limit.
  - **The first recovery read each record's header twice** (once to check it, once to parse it), so "bytes read on reopen" came out at 31,920,000 for 25,620,000 bytes of log. Recovery now reads each record once and checks the CRC on that copy; the mutant and random-run results didn't change.
- **What the runs showed:**
  - **Space:** 10,000 keys written once and then updated 200,000 times (Zipf-skewed, 100-byte values) left 25,620,000 bytes on disk for 1,220,000 bytes of live data: 21.0 times the space. One merge copied exactly the live 1,220,000 bytes.
  - **Recovery:** without hints, a reopen read all 25,620,000 bytes; after the merge, the hint files let it read 220,000 bytes and rebuild the same keydir.
  - **Timed, puts of 122-byte records:** `force()` after every put 97–157 µs, after every 100 puts 2.9–4.0 µs, never 1.1–1.9 µs.
  - **Timed, recovery scan:** 24,400,000 bytes with every CRC checked in 74–113 ms (216–332 MB/s).
  - **Timed, gets:** keydir lookup plus one positioned read from the page cache 965–1,313 ns; the same lookups in an in-memory `HashMap` 89–112 ns.
- It builds on Day 20 (a key-value store with TTL), Day 52 (the write-ahead log), Day 53 (the LSM tree), Day 55 (the B+ tree) and Day 60 (crash recovery).

---

## 1. Words you need today
> **In one line:** append-only log, record, CRC, tombstone, keydir, active file, rotation, torn write, fsync, merge (compaction), hint file, space amplification, write amplification.
>
> **Picture:** a ledger book that is only ever written at the end, plus an index card in your pocket for each customer saying "page 14, line 3". When the book is full you start a new one; once in a while you copy each customer's latest line into a fresh book and throw the old ones away.

- **Append-only log:** a file written only at its end. Appends are the fastest thing a disk does: no seeks, and the OS can batch them.
- **Record:** one entry: `crc (4) | key length (4) | value length (4) | key | value`. The real Bitcask also stores a timestamp, as I know it.
- **CRC (cyclic redundancy check):** a 32-bit checksum of the record's bytes. If any byte changes, the CRC almost certainly won't match (a random error passes with chance about 1 in 4 billion).
- **Tombstone:** a record saying "this key is deleted". Needed because the old value is still in an older file; without a tombstone, recovery would bring it back.
- **Keydir:** the in-memory hash map from key to `(file id, value offset, value length)`. Every live key must fit; values stay on disk.
- **Active file:** the one file being appended to. Older files are **immutable**: closed, synced, read-only.
- **Rotation:** when the active file reaches its size limit, sync it, close it, start a new one with a higher id.
- **Torn write:** a write cut off by a crash: half a record, or a full-length record with garbage in it. Only data not yet synced can be torn.
- **fsync (`FileChannel.force`):** ask the OS to put the file's data on the disk before returning. Until then, written data lives in the page cache and a power cut can lose it.
- **Merge (compaction):** rewrite the live records of immutable files into new files and delete the old ones, to get the space back.
- **Hint file:** written next to each merged file: for each record, the key, value position and length, without the value, so recovery can rebuild the keydir without reading values.
- **Space amplification:** bytes on disk ÷ bytes of live data. **Write amplification:** bytes written to disk ÷ bytes the user wrote (merge copies add to it).

## 2. Requirements
> **In one line:** a persistent key-value store with one disk read per `get`, sequential writes, crash recovery that never loses a synced write or invents a value, and compaction that's safe to interrupt.
>
> **Picture:** a ledger you can drop in a puddle (a crash) at any moment and still read everything you had signed off.

- **Functional:** `put(k, v)`, `get(k)` (the value or `null`), `delete(k)` (true if the key was live), `sync()`, `merge()`, `close()`; open on an existing directory recovers the state.
- **Guarantees:**
  - **Basic map behaviour:** put, get, overwrite, delete, a missing key is `null` (test 1).
  - **A clean close and reopen** restores every key, across many rotated files (test 2).
  - **Deletes survive** a reopen (test 3).
  - **A torn tail is cut off** at the last good record (test 4), and **a full-length record with a garbage byte** fails its CRC and is dropped (test 5).
  - **After a cut,** later writes and later reopens work (test 6).
  - **Rotation syncs** the old file, so a crash loses at most the active file's unsynced tail (test 7).
  - **Merge keeps live values,** frees the space, and deleted keys stay deleted after a reopen (test 8).
  - **A write after a merge beats the merged copy** after a reopen (test 9).
  - **Reopen after a merge reads hints,** not values (test 10).
  - **A crash at any step of a merge** recovers the same state (test 11).
  - **Sync-every-write mode** keeps every acknowledged write through a crash, and a reopen never reuses an existing file (test 12).
- **Not required:** range queries (keys are unordered), more keys than memory holds, multiple writers.

## 3. Entities and responsibilities
> **In one line:** a crashable disk, the store with its keydir, records, and the test machinery.
>
> **Picture:** the ledger books, the pocket index, and an inspector who keeps knocking the desk over.

- **`Disk`:** files as byte arrays with a `synced` count each; `create` (empties an existing file, like `O_TRUNC`), `append`, `sync`, `truncate`, `read`, `rename`, `delete`, `list`; `crash(rng)`; `failAfter` throws a `Crash` at the n-th operation, to stop a merge half-way.
- **`Bitcask`:** `keydir` (`HashMap<String, Loc>`), `active` file id and size, `rotations`, `recoveryBytes`. Methods `put`, `get`, `delete`, `sync`, `close`, `merge`, `open` (recovery), `record` (encode with CRC), `recordAt` (read one record and check it), `readHint`, `rotate`, `state`.
- **`Loc`:** a record of `(file, pos, len)` for one value.
- **File names:** `000000001000.data` for active files (ids are multiples of 1,000), `000000001001.data` and `.hint` for merged files placed between, `*.tmp` for a merge's files before they are committed.
- **The test machinery:** `suite()` (12 tests), `failsOf(mutant)`, `run(seed)` (one random run against the model), `experiments()`.

## 4. The flow
> **In one line:** a put appends and updates the keydir; a get is one lookup and one read; recovery replays files in order; a merge copies live records, commits them, then deletes the old files.
>
> **Picture:** writing a line, looking up a card, rebuilding the cards from the books, and copying the books.

1. **`put(k, v)`:** encode the record with its CRC. If the active file isn't empty and the record would pass the limit, **rotate** (sync, new file id + 1,000). Append. In sync-every-write mode, sync. Set `keydir[k] = (active, offset of the value, length)`.
2. **`delete(k)`:** if `k` isn't live, return false. Append a tombstone (same rotation and sync rules), remove `k` from the keydir.
3. **`get(k)`:** `Loc l = keydir.get(k)`; `null` if absent; else read `l.len` bytes at `l.pos` of file `l.file`.
4. **`open()`:**
   - Delete leftover `.tmp` files (a merge that never committed).
   - For each data file in id order: if it has a hint file, apply the hint entries; else scan records. For each record: check the length fits and the CRC matches; apply it (tombstone: remove; else: point the keydir at it).
   - A bad record in the newest file: truncate the file there, sync, stop. A bad record in an older file: that file was synced, so this is real corruption: refuse to open.
   - Start a new active file with the next multiple of 1,000 as its id.
5. **`merge()`:**
   - Rotate, so every file but the new active one is immutable.
   - Scan the immutable files; a record is **live** if the keydir points exactly at it. Tombstones and older versions are dropped.
   - Write the live records to `id.data.tmp` and their hints to `id.hint.tmp` (ids just above the old active one, below the new one), sync both, rename them into place, point the keydir at the new copies.
   - Delete the old files, oldest first.

## 5. APIs
> **In one line:** a small map-like surface plus `sync`, `merge` and `close`.
>
> **Picture:** the ledger desk's buttons.

- `Bitcask(Disk d, int maxFileBytes, boolean syncEveryWrite)`: opens and recovers.
- `void put(String k, String v)`: throws `NullPointerException` for a `null` key or value.
- `String get(String k)`: the value or `null`.
- `boolean delete(String k)`: true if the key was live.
- `void sync()`: everything written so far survives a crash after this returns.
- `long merge()`: returns the bytes copied.
- `void close()`: syncs.
- `TreeMap<String, String> state()`, `long diskBytes()`, `long recoveryBytes`: for tests and experiments.

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random runs failed (of 2,000).
>
> **Picture:** the ledger keeper's rule card.

1. **Every record carries a CRC, and recovery checks it.** A crash can leave a record whose lengths look right but whose bytes are garbage; without the CRC, recovery serves a value nobody wrote (1 test, 239 runs: it needs a full-length torn record, which only some crashes make).
2. **Recovery cuts off a torn tail.** If it only stops reading, the garbage stays in the file; the next reopen finds it in an *older* file, where it looks like real corruption, or later records become unreachable (2 tests, 888 runs).
3. **A delete writes a tombstone.** Removing the key only from the keydir works until the next reopen, when the old value comes back (3 tests, 1,541 runs).
4. **Merged files get ids below the active file.** Recovery's rule is "later file wins". If merged copies sit above the active file, after a reopen they beat the newer values written since the merge (1 test, 1,434 runs).
5. **Merge copies only live records.** Copying every old put brings back deleted keys (their tombstones are dropped, their old puts aren't) and wastes space (2 tests, 1,146 runs).
6. **Merge commits the new files before deleting the old ones.** Deleting first means a crash in between loses data that existed in no other file (1 test, 1,052 runs).
7. **The hint records the value's position,** the same thing the keydir needs. Recording the record start makes every read after a hinted reopen return the header and key bytes (3 tests, 1,597 runs).
8. **In sync-every-write mode, sync before acknowledging.** Otherwise an acknowledged write can vanish in a crash (1 test, 929 runs: only half the runs use this mode).
9. **Rotation syncs the old file before writing to the new one.** Otherwise a crash can lose the end of the old file while keeping the start of the new one: a hole in the middle of history, not a lost suffix (2 tests, 518 runs).
10. **Recovery deletes leftover `.tmp` files.** A merge that crashed before its rename never happened; reading its half-written file as data can hit a torn record in a file that isn't the newest (1 test, 846 runs).
11. **An overwrite points the keydir at the new record** (4 tests, 1,915 runs: stale reads straight away).
12. **A new active file never reuses an id.** Opening the highest existing id for writing empties it (`O_TRUNC`) and destroys its records (7 tests, 1,883 runs).

**Where Bitcask loses, by design:** every key must fit in memory (about 100 bytes each in a Java `HashMap`, so a billion keys need about 100 GB of RAM), there are no range scans (keys are hashed, not sorted), and space amplification grows with overwrites until a merge runs: 21.0 times in the experiment.

## 7. The full program
> **In one line:** the crashable disk, the store, the tests, the random runs against the allowed-states model, and the experiments, in one file.
>
> **Picture:** the ledger books, the pocket index, the inspector and the clerk's statistics.

```java
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;
import java.util.zip.CRC32;

public class BitcaskLab {                                                       // Day 87: Bitcask, a log-structured hash table: append-only files on disk, a hash map of every key in memory
    static String BUG = "";                                                     // the planted bugs: each name turns one rule off
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static final String[] MUTANTS = { "recovery doesn't check the CRC", "recovery doesn't cut off a torn tail", "delete writes no tombstone",
        "merged files get ids above the active file", "merge copies every put, not only live ones", "merge deletes old files before committing new ones",
        "the hint records the record start, not the value", "a put isn't synced in sync-every-write mode", "rotation doesn't sync the old file",
        "recovery reads leftover .tmp files", "an overwrite keeps the old keydir entry", "a new active file reuses the highest id" };

    // ---------- a disk we can crash: each file knows how many of its bytes are synced ----------
    static class Crash extends RuntimeException { Crash() { super("crash", null, false, false); } }
    static class Disk {
        static class Buf { byte[] b = new byte[64]; int len, synced; }
        final TreeMap<String, Buf> files = new TreeMap<>(); int failAfter = -1; long bytesRead;
        void tick() { if (failAfter > 0 && --failAfter == 0) throw new Crash(); }   // a crash injected at the n-th operation from now
        void create(String n) { tick(); files.put(n, new Buf()); }               // like O_CREAT | O_TRUNC: an existing file is emptied
        boolean exists(String n) { return files.containsKey(n); }
        int size(String n) { return files.get(n).len; }
        void append(String n, byte[] d) { tick(); Buf f = files.get(n); if (f.len + d.length > f.b.length) f.b = Arrays.copyOf(f.b, Math.max(f.b.length * 2, f.len + d.length)); System.arraycopy(d, 0, f.b, f.len, d.length); f.len += d.length; }
        void sync(String n) { tick(); Buf f = files.get(n); f.synced = f.len; }
        void truncate(String n, int len) { tick(); Buf f = files.get(n); f.len = len; f.synced = Math.min(f.synced, len); }
        byte[] read(String n, int off, int len) { Buf f = files.get(n); if (off < 0 || len < 0 || off + len > f.len) throw new IllegalStateException("read past the end of " + n); bytesRead += len; return Arrays.copyOfRange(f.b, off, off + len); }
        void rename(String a, String b) { tick(); files.put(b, files.remove(a)); } // atomic and durable (a simplification: see the lesson)
        void delete(String n) { tick(); files.remove(n); }
        List<String> list() { return new ArrayList<>(files.keySet()); }
        void crash(Random r) {                                                   // power cut: each file keeps its synced bytes plus a random part of the rest; sometimes one kept byte is garbage
            failAfter = -1;
            for (Buf f : files.values()) {
                int un = f.len - f.synced, keep = f.synced + (un == 0 ? 0 : r.nextInt(un + 1));
                if (keep > f.synced && r.nextInt(3) == 0) f.b[f.synced + r.nextInt(keep - f.synced)] ^= (byte) (1 + r.nextInt(255));
                f.len = keep; f.synced = keep;
            }
        }
    }

    // ---------- the store ----------
    static class Bitcask {
        record Loc(long file, int pos, int len) {}                              // where a value lives: file id, offset of the value, its length
        static final int HDR = 12;                                               // crc 4 | key length 4 | value length 4 (-1 = tombstone)
        final Disk d; final int maxFile; final boolean syncEach;
        final HashMap<String, Loc> keydir = new HashMap<>(); long active; int activeSize, rotations; long recoveryBytes;
        Bitcask(Disk d, int maxFile, boolean syncEach) { this.d = d; this.maxFile = maxFile; this.syncEach = syncEach; open(); }
        static String data(long id) { return String.format("%012d.data", id); }
        static String hint(long id) { return String.format("%012d.hint", id); }

        static byte[] record(String k, String v) {                              // one log record; the CRC covers everything after it
            byte[] kb = k.getBytes(StandardCharsets.UTF_8), vb = v == null ? new byte[0] : v.getBytes(StandardCharsets.UTF_8);
            ByteBuffer b = ByteBuffer.allocate(HDR + kb.length + vb.length); b.putInt(0).putInt(kb.length).putInt(v == null ? -1 : vb.length).put(kb).put(vb);
            CRC32 c = new CRC32(); c.update(b.array(), 4, b.capacity() - 4); b.putInt(0, (int) c.getValue()); return b.array();
        }
        void open() {
            for (String n : d.list()) if (n.endsWith(".tmp") && !bug("recovery reads leftover .tmp files")) d.delete(n);   // a merge that crashed before its rename never happened
            TreeMap<Long, String> ids = new TreeMap<>();
            for (String n : d.list()) { if (n.endsWith(".data")) ids.put(Long.parseLong(n.substring(0, 12)), n); else if (n.endsWith(".data.tmp")) ids.put(Long.parseLong(n.substring(0, 12)), n); }
            long before = d.bytesRead, last = ids.isEmpty() ? 0 : ids.lastKey();
            for (var e : ids.entrySet()) {
                long id = e.getKey(); String n = e.getValue();
                if (d.exists(hint(id))) { readHint(id); continue; }               // a merged file: its hint lists keys and positions, so the values aren't read
                int pos = 0, size = d.size(n);
                while (pos < size) {
                    byte[] rec = recordAt(n, pos, size);
                    if (rec == null) {                                              // a record that is cut short or fails its CRC
                        if (id != last) throw new IllegalStateException("corrupt record in " + n + " at " + pos);   // only the newest file can have a torn tail
                        if (!bug("recovery doesn't cut off a torn tail")) { d.truncate(n, pos); d.sync(n); }
                        break;
                    }
                    ByteBuffer h = ByteBuffer.wrap(rec); h.getInt(); int kl = h.getInt(), vl = h.getInt();
                    String k = new String(rec, HDR, kl, StandardCharsets.UTF_8);
                    if (vl < 0) keydir.remove(k); else keydir.put(k, new Loc(id, pos + HDR + kl, vl));   // later records win: files in id order, records in file order
                    pos += rec.length;
                }
            }
            recoveryBytes = d.bytesRead - before;
            active = bug("a new active file reuses the highest id") && last > 0 ? last : (last / 1000 + 1) * 1000;   // active files are multiples of 1,000; merged files sit between
            d.create(data(active)); activeSize = 0;
        }
        byte[] recordAt(String n, int pos, int size) {                           // the whole record, read once, or null if it is torn or corrupt
            if (size - pos < HDR) return null;
            byte[] hd = d.read(n, pos, HDR); ByteBuffer h = ByteBuffer.wrap(hd); int crc = h.getInt(), kl = h.getInt(), vl = h.getInt();
            if (kl < 0 || vl < -1 || (long) pos + HDR + kl + Math.max(vl, 0) > size) return null;   // a length that runs past the end: cut short
            byte[] rec = Arrays.copyOf(hd, HDR + kl + Math.max(vl, 0)); System.arraycopy(d.read(n, pos + HDR, rec.length - HDR), 0, rec, HDR, rec.length - HDR);
            if (!bug("recovery doesn't check the CRC")) { CRC32 c = new CRC32(); c.update(rec, 4, rec.length - 4); if ((int) c.getValue() != crc) return null; }
            return rec;
        }
        void readHint(long id) {
            String n = hint(id); int pos = 0, size = d.size(n);
            while (pos < size) { ByteBuffer h = ByteBuffer.wrap(d.read(n, pos, 12)); int kl = h.getInt(), vl = h.getInt(), vp = h.getInt();
                keydir.put(new String(d.read(n, pos + 12, kl), StandardCharsets.UTF_8), new Loc(id, vp, vl)); pos += 12 + kl; }
        }
        void append(String k, String v) {
            byte[] r = record(k, v);
            if (activeSize > 0 && activeSize + r.length > maxFile) rotate();
            int pos = activeSize; d.append(data(active), r); activeSize += r.length;
            if (syncEach && !bug("a put isn't synced in sync-every-write mode")) d.sync(data(active));
            int kl = k.getBytes(StandardCharsets.UTF_8).length, vl = r.length - HDR - kl;
            if (v != null && !(bug("an overwrite keeps the old keydir entry") && keydir.containsKey(k))) keydir.put(k, new Loc(active, pos + HDR + kl, vl));
        }
        void rotate() { if (!bug("rotation doesn't sync the old file")) d.sync(data(active)); active += 1000; rotations++; d.create(data(active)); activeSize = 0; }
        void put(String k, String v) { append(Objects.requireNonNull(k), Objects.requireNonNull(v)); }
        boolean delete(String k) { if (!keydir.containsKey(k)) return false; if (!bug("delete writes no tombstone")) append(k, null); keydir.remove(k); return true; }
        String get(String k) { Loc l = keydir.get(k); return l == null ? null : new String(d.read(data(l.file()), l.pos(), l.len()), StandardCharsets.UTF_8); }
        void sync() { d.sync(data(active)); }
        void close() { sync(); }
        long merge() {                                                          // rewrite the live records of all closed files; returns the bytes copied
            rotate();                                                           // the active file becomes closed too; writes go on in the new one
            List<Long> olds = new ArrayList<>(); for (String n : d.list()) if (n.endsWith(".data")) { long id = Long.parseLong(n.substring(0, 12)); if (id < active) olds.add(id); }
            List<Object[]> live = new ArrayList<>();                            // {key, value bytes, still the keydir's entry?}
            for (long id : olds) { String n = data(id); int pos = 0, size = d.size(n);
                while (pos < size) { ByteBuffer h = ByteBuffer.wrap(d.read(n, pos, HDR)); h.getInt(); int kl = h.getInt(), vl = h.getInt();
                    String k = new String(d.read(n, pos + HDR, kl), StandardCharsets.UTF_8); Loc cur = keydir.get(k);
                    boolean isLive = vl >= 0 && cur != null && cur.file() == id && cur.pos() == pos + HDR + kl;
                    if (isLive || (vl >= 0 && bug("merge copies every put, not only live ones"))) live.add(new Object[] { k, d.read(n, pos + HDR + kl, vl), isLive });
                    pos += HDR + kl + Math.max(vl, 0); } }
            if (bug("merge deletes old files before committing new ones")) for (long id : olds) { d.delete(data(id)); if (d.exists(hint(id))) d.delete(hint(id)); }
            long base = bug("merged files get ids above the active file") ? active : active - 1000, out = base + 1, copied = 0;
            int i = 0;
            while (i < live.size()) {                                          // fill merged files up to maxFile each
                String dn = data(out) + ".tmp", hn = hint(out) + ".tmp"; d.create(dn); d.create(hn); int size = 0; List<Object[]> moved = new ArrayList<>();
                while (i < live.size()) { Object[] e = live.get(i); String k = (String) e[0]; byte[] v = (byte[]) e[1]; byte[] r = record(k, new String(v, StandardCharsets.UTF_8));
                    if (size > 0 && size + r.length > maxFile) break;
                    int kl = r.length - HDR - v.length; d.append(dn, r);
                    d.append(hn, ByteBuffer.allocate(12 + kl).putInt(kl).putInt(v.length).putInt(bug("the hint records the record start, not the value") ? size : size + HDR + kl).put(k.getBytes(StandardCharsets.UTF_8)).array());
                    if ((Boolean) e[2]) moved.add(new Object[] { k, size + HDR + kl, v.length });
                    size += r.length; copied += r.length; i++; }
                d.sync(dn); d.sync(hn); d.rename(dn, data(out)); d.rename(hn, hint(out));   // commit: synced, then renamed into place
                for (Object[] m : moved) keydir.put((String) m[0], new Loc(out, (Integer) m[1], (Integer) m[2]));
                out++;
            }
            if (!bug("merge deletes old files before committing new ones")) for (long id : olds) { d.delete(data(id)); if (d.exists(hint(id))) d.delete(hint(id)); }   // oldest first
            return copied;
        }
        TreeMap<String, String> state() { TreeMap<String, String> m = new TreeMap<>(); for (String k : keydir.keySet()) m.put(k, get(k)); return m; }
        long diskBytes() { long s = 0; for (String n : d.list()) if (n.endsWith(".data")) s += d.size(n); return s; }
    }

    // ---------- the tests ----------
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String err; try { err = body.get(); } catch (RuntimeException e) { err = e.getClass().getSimpleName() + ": " + e.getMessage(); }
        if (err == null) { passed++; if (!quiet) System.out.println("  PASS " + name); } else { failed++; if (!quiet) System.out.println("  FAIL " + name + ": " + err); }
    }
    static String same(Object got, Object want) { return Objects.equals(got, want) ? null : "got " + got + ", want " + want; }
    static void suite() {
        test("1. put, get, overwrite and delete; a missing key is null", () -> { Bitcask b = new Bitcask(new Disk(), 4096, false);
            b.put("a", "1"); b.put("b", "2"); b.put("a", "3"); boolean del = b.delete("b"), again = b.delete("b");
            return same(b.get("a") + " " + b.get("b") + " " + del + " " + again + " " + b.get("zz"), "3 null true false null"); });
        test("2. a clean close and reopen restores every key, across rotated files", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 64, false);
            for (int i = 0; i < 30; i++) b.put("k" + i % 7, "v" + i); b.close(); TreeMap<String, String> want = b.state();
            Bitcask c = new Bitcask(d, 64, false); return b.rotations < 5 ? "only " + b.rotations + " rotations" : same(c.state(), want); });
        test("3. a delete survives a reopen (the tombstone)", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 4096, false);
            b.put("a", "1"); b.put("b", "2"); b.delete("a"); b.close(); return same(new Bitcask(d, 4096, false).state().toString(), "{b=2}"); });
        test("4. a torn tail: the unsynced half record is cut off and the file ends at the last good record", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 4096, false);
            b.put("a", "1"); b.put("b", "2"); b.sync(); int good = d.size(Bitcask.data(b.active)); b.put("c", "33333333");
            Disk.Buf f = d.files.get(Bitcask.data(b.active)); f.len = good + 9; f.synced = f.len;   // the power went out 9 bytes into the record
            Bitcask c = new Bitcask(d, 4096, false); return same(c.state() + " " + d.size(Bitcask.data(1000)), "{a=1, b=2} " + good); });
        test("5. a full-length record with one garbage byte fails its CRC and is dropped", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 4096, false);
            b.put("a", "1"); b.sync(); int good = d.size(Bitcask.data(b.active)); b.put("a", "2222"); d.files.get(Bitcask.data(b.active)).b[good + 14] ^= 0x20;
            d.files.get(Bitcask.data(b.active)).synced = d.size(Bitcask.data(b.active)); return same(new Bitcask(d, 4096, false).state().toString(), "{a=1}"); });
        test("6. after a torn tail is cut, more writes and a second reopen still work", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 4096, false);
            b.put("a", "1"); b.sync(); b.put("b", "22"); Disk.Buf f = d.files.get(Bitcask.data(b.active)); f.len -= 3; f.synced = f.len;
            Bitcask c = new Bitcask(d, 4096, false); c.put("c", "3"); c.close(); return same(new Bitcask(d, 4096, false).state().toString(), "{a=1, c=3}"); });
        test("7. rotation syncs the old file: a crash loses at most the new file's unsynced tail", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 20, false);   // 20-byte records: one per file
            for (int i = 0; i < 6; i++) b.put("k" + i, "value" + i); TreeMap<String, String> want = b.state();
            d.crash(new Random(4)); TreeMap<String, String> got = new Bitcask(d, 20, false).state(); want.remove("k5");   // k5 is the only record in the newest, unsynced file
            return got.size() >= 5 && got.headMap("k5").equals(want) ? null : "got " + got; });
        test("8. merge keeps live values, drops dead ones and tombstones, and deleted keys stay deleted after a reopen", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 128, false);
            for (int i = 0; i < 40; i++) b.put("k" + i % 4, "v" + i); b.delete("k1"); long before = b.diskBytes(); b.merge(); long after = b.diskBytes();
            TreeMap<String, String> want = b.state(); b.close(); TreeMap<String, String> got = new Bitcask(d, 128, false).state();
            return after * 5 > before ? "disk " + before + " -> " + after : same(got + " " + want.containsKey("k1"), "{k0=v36, k2=v38, k3=v39} false"); });
        test("9. a value written after a merge beats the merged copy after a reopen", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 4096, false);
            b.put("a", "old"); b.merge(); b.put("a", "new"); b.close(); return same(new Bitcask(d, 4096, false).get("a"), "new"); });
        test("10. a reopen after a merge reads the hint files, not the values", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 1 << 20, false);
            for (int i = 0; i < 50; i++) b.put("key" + i, "x".repeat(200)); b.merge(); b.close(); Bitcask c = new Bitcask(d, 1 << 20, false);
            return c.recoveryBytes > 2_000 ? "read " + c.recoveryBytes + " bytes" : same(c.get("key7"), "x".repeat(200)); });
        test("11. a crash at every step of a merge recovers the same keys and values", () -> {
            for (int at = 1; at < 60; at++) { Disk d = new Disk(); Bitcask b = new Bitcask(d, 64, false);
                for (int i = 0; i < 20; i++) b.put("k" + i % 5, "v" + i); b.delete("k2"); b.sync(); TreeMap<String, String> want = b.state();
                d.failAfter = at; try { b.merge(); } catch (Crash c) { } d.crash(new Random(at));
                TreeMap<String, String> got = new Bitcask(d, 64, false).state(); if (!got.equals(want)) return "crash at step " + at + ": " + got; }
            return null; });
        test("12. in sync-every-write mode, every acknowledged write survives a crash, and the new active file is a fresh one", () -> { Disk d = new Disk(); Bitcask b = new Bitcask(d, 4096, true);
            b.put("a", "1"); b.put("b", "2"); b.delete("a"); TreeMap<String, String> want = b.state(); d.crash(new Random(1)); Bitcask c = new Bitcask(d, 4096, true);
            return c.active == b.active ? "reused file id " + c.active : same(c.state(), want); });
    }
    static int failsOf(String mutant) { BUG = mutant; int f0 = failed; quiet = true; suite(); quiet = false; BUG = ""; return failed - f0; }

    // ---------- random runs: every recovered state must be the state after some prefix of the writes since the last durable point ----------
    static String run(long seed, long[] st) {
        Random r = new Random(seed); Disk d = new Disk(); int[] sizes = { 48, 96, 256, 4096 }; int max = sizes[r.nextInt(4)]; boolean syncEach = r.nextBoolean();
        int nk = 1 + r.nextInt(12), steps = 1 + r.nextInt(200); Bitcask b = new Bitcask(d, max, syncEach);
        TreeMap<String, String> cur = new TreeMap<>(); List<TreeMap<String, String>> allowed = new ArrayList<>(List.of(new TreeMap<>()));
        try {
            for (int s = 0; s < steps; s++) {
                double u = r.nextDouble(); String k = "k" + r.nextInt(nk); st[0]++;
                if (u < 0.55) {                                                 // a write: put or delete
                    TreeMap<String, String> before = new TreeMap<>(cur); int rot = b.rotations;
                    if (u < 0.45) { String v = "v" + s + "x".repeat(r.nextInt(8)); b.put(k, v); cur.put(k, v); st[1]++; } else { b.delete(k); cur.remove(k); st[2]++; }
                    if (syncEach) allowed = new ArrayList<>(List.of(new TreeMap<>(cur)));
                    else { if (b.rotations != rot) allowed = new ArrayList<>(List.of(before)); allowed.add(new TreeMap<>(cur)); }
                } else if (u < 0.75) { String got = b.get(k); if (!Objects.equals(got, cur.get(k))) return "step " + s + ": get " + k + " = " + got + ", want " + cur.get(k); }
                else if (u < 0.80) { b.sync(); allowed = new ArrayList<>(List.of(new TreeMap<>(cur))); }
                else if (u < 0.85) {                                            // a merge, sometimes cut short by a crash
                    st[3]++; boolean crash = r.nextBoolean(); if (crash) d.failAfter = 1 + r.nextInt(40);
                    try { b.merge(); d.failAfter = -1; allowed = new ArrayList<>(List.of(new TreeMap<>(cur))); }
                    catch (Crash c) { st[4]++; d.crash(r); b = new Bitcask(d, max, syncEach); TreeMap<String, String> got = b.state();
                        if (!allowed.contains(got)) return "step " + s + ": after a crash during merge got " + got + ", allowed " + allowed;
                        cur = got; allowed = new ArrayList<>(List.of(new TreeMap<>(cur))); }
                } else if (u < 0.95) { st[4]++; d.crash(r); b = new Bitcask(d, max, syncEach); TreeMap<String, String> got = b.state();
                    if (!allowed.contains(got)) return "step " + s + ": after a crash got " + got + ", allowed " + allowed;
                    cur = got; allowed = new ArrayList<>(List.of(new TreeMap<>(cur))); }
                else { b.close(); b = new Bitcask(d, max, syncEach); if (!b.state().equals(cur)) return "step " + s + ": after a clean reopen got " + b.state() + ", want " + cur;
                    allowed = new ArrayList<>(List.of(new TreeMap<>(cur))); }
                if (!b.state().equals(cur)) return "step " + s + ": state " + b.state() + ", want " + cur;
            }
        } catch (RuntimeException e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); }
        return null;
    }
    static String[] runs(long[][] st) { String[] res = new String[2_001]; for (int sd = 1; sd <= 2_000; sd++) res[sd] = run(sd, st[sd]); return res; }

    // ---------- experiments ----------
    static void experiments() {
        Random r = new Random(87); int keys = 10_000, puts = 200_000; double[] cdf = new double[keys]; double s = 0;
        for (int i = 0; i < keys; i++) { s += 1 / Math.pow(i + 1, 0.99); cdf[i] = s; }
        Disk d = new Disk(); Bitcask b = new Bitcask(d, 1 << 20, false); String val = "x".repeat(100); long written = 0;
        for (int i = 0; i < keys; i++) { b.put(String.format("user:%05d", i), val); written++; }   // every key once, then Zipf-skewed updates
        for (int i = 0; i < puts; i++) { int j = Arrays.binarySearch(cdf, r.nextDouble() * s); j = j < 0 ? -j - 1 : j; b.put(String.format("user:%05d", Math.min(j, keys - 1)), val); written++; }
        int rec = Bitcask.HDR + 10 + 100; long disk = b.diskBytes(), liveB = (long) b.keydir.size() * rec; long files = d.list().stream().filter(n -> n.endsWith(".data")).count();
        System.out.printf("experiment: %,d keys written once, then %,d Zipf(0.99) updates; values 100 bytes, records %d bytes, files of 1 MB%n", keys, puts, rec);
        System.out.printf("  before merge: %,d bytes in %d files, live %,d bytes (%.1f%%); space amplification %.1fx%n", disk, files, liveB, 100.0 * liveB / disk, (double) disk / liveB);
        b.close(); d.bytesRead = 0; Bitcask scan = new Bitcask(d, 1 << 20, false);
        System.out.printf("  reopen without hints: read %,d bytes (every record of every file)%n", scan.recoveryBytes);
        long copied = scan.merge(); long after = scan.diskBytes(); scan.close();
        System.out.printf("  merge: copied %,d bytes; after: %,d bytes of data (%.1f%% of before)%n", copied, after, 100.0 * after / disk);
        Bitcask hinted = new Bitcask(d, 1 << 20, false); long hintBytes = 0; for (String n : d.list()) if (n.endsWith(".hint")) hintBytes += d.size(n);
        System.out.printf("  reopen with hints: read %,d bytes (hint files %,d bytes); %s%n", hinted.recoveryBytes, hintBytes, hinted.state().equals(scan.state()) ? "same keys and values" : "MISMATCH");
        System.out.printf("  keydir: %,d entries; at about 100 bytes each in a HashMap (key, node, Loc), 1 billion keys would need about 100 GB of RAM%n", hinted.keydir.size());
        int[] maxes = { 1 << 12, 1 << 16, 1 << 20 };
        for (int m : maxes) { Disk dd = new Disk(); Bitcask bb = new Bitcask(dd, m, false); for (int i = 0; i < 20_000; i++) bb.put("k" + i % 500, val);
            System.out.printf("  file limit %,9d bytes: %,4d files for %,d bytes written%n", m, dd.list().size(), bb.diskBytes()); }
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][5]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd; }
            System.out.printf("  %-52s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][5]; String[] res = runs(st); long[] stats = new long[5]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 5; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (file limits 48 to 4,096 bytes; 1 to 12 keys; half with a sync on every write): real design fails %d of 2,000%n", realBad);
        System.out.printf("  steps %,d (puts %,d, deletes %,d); merges %,d; crashes %,d (each followed by recovery and a check against every allowed state)%n", stats[0], stats[1], stats[2], stats[3], stats[4]);
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. put, get, overwrite and delete; a missing key is null
  PASS 2. a clean close and reopen restores every key, across rotated files
  PASS 3. a delete survives a reopen (the tombstone)
  PASS 4. a torn tail: the unsynced half record is cut off and the file ends at the last good record
  PASS 5. a full-length record with one garbage byte fails its CRC and is dropped
  PASS 6. after a torn tail is cut, more writes and a second reopen still work
  PASS 7. rotation syncs the old file: a crash loses at most the new file's unsynced tail
  PASS 8. merge keeps live values, drops dead ones and tombstones, and deleted keys stay deleted after a reopen
  PASS 9. a value written after a merge beats the merged copy after a reopen
  PASS 10. a reopen after a merge reads the hint files, not the values
  PASS 11. a crash at every step of a merge recovers the same keys and values
  PASS 12. in sync-every-write mode, every acknowledged write survives a crash, and the new active file is a fresh one
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  recovery doesn't check the CRC                       killed by 1 test  | random runs: fails   239 of 2,000; first: seed 1
  recovery doesn't cut off a torn tail                 killed by 2 tests | random runs: fails   888 of 2,000; first: seed 1
  delete writes no tombstone                           killed by 3 tests | random runs: fails 1,541 of 2,000; first: seed 2
  merged files get ids above the active file           killed by 1 test  | random runs: fails 1,434 of 2,000; first: seed 1
  merge copies every put, not only live ones           killed by 2 tests | random runs: fails 1,146 of 2,000; first: seed 1
  merge deletes old files before committing new ones   killed by 1 test  | random runs: fails 1,052 of 2,000; first: seed 2
  the hint records the record start, not the value     killed by 3 tests | random runs: fails 1,597 of 2,000; first: seed 1
  a put isn't synced in sync-every-write mode          killed by 1 test  | random runs: fails   929 of 2,000; first: seed 3
  rotation doesn't sync the old file                   killed by 2 tests | random runs: fails   518 of 2,000; first: seed 2
  recovery reads leftover .tmp files                   killed by 1 test  | random runs: fails   846 of 2,000; first: seed 2
  an overwrite keeps the old keydir entry              killed by 4 tests | random runs: fails 1,915 of 2,000; first: seed 1
  a new active file reuses the highest id              killed by 7 tests | random runs: fails 1,883 of 2,000; first: seed 1
  12/12 mutants killed
random runs (file limits 48 to 4,096 bytes; 1 to 12 keys; half with a sync on every write): real design fails 0 of 2,000
  steps 200,966 (puts 90,940, deletes 20,105); merges 9,881; crashes 22,794 (each followed by recovery and a check against every allowed state)
experiment: 10,000 keys written once, then 200,000 Zipf(0.99) updates; values 100 bytes, records 122 bytes, files of 1 MB
  before merge: 25,620,000 bytes in 25 files, live 1,220,000 bytes (4.8%); space amplification 21.0x
  reopen without hints: read 25,620,000 bytes (every record of every file)
  merge: copied 1,220,000 bytes; after: 1,220,000 bytes of data (4.8% of before)
  reopen with hints: read 220,000 bytes (hint files 220,000 bytes); same keys and values
  keydir: 10,000 entries; at about 100 bytes each in a HashMap (key, node, Loc), 1 billion keys would need about 100 GB of RAM
  file limit     4,096 bytes:  572 files for 2,315,600 bytes written
  file limit    65,536 bytes:   36 files for 2,315,600 bytes written
  file limit 1,048,576 bytes:    3 files for 2,315,600 bytes written
```

## 8. How the built-in pieces work inside
> **In one line:** `CRC32` is a table-driven checksum the JVM speeds up with CPU instructions, `ByteBuffer` lays out the record in big-endian bytes, `FileChannel.force` is fsync, and `HashMap` is the keydir.
>
> **Picture:** the ledger's ink, ruler, safe and index box.

- **`java.util.zip.CRC32`:** `update(bytes, off, len)` feeds bytes; `getValue()` returns the 32-bit checksum as a `long`. Inside, it's the standard CRC-32 polynomial; the JVM uses CPU instructions (carry-less multiply) on x86 and ARM for it, as I know it, so it runs at gigabytes a second. A simple, slow equivalent, one bit at a time:
  ```java
  int crc = 0xFFFFFFFF;
  for (byte b : data) {
      crc ^= (b & 0xFF);                                     // bring in 8 new bits
      for (int i = 0; i < 8; i++)                            // divide by the polynomial, bit by bit
          crc = (crc >>> 1) ^ (0xEDB88320 & -(crc & 1));     // -(crc & 1) is all ones if the low bit is set
  }
  return ~crc;                                               // O(8n) time, O(1) space; the JDK's is table- or instruction-driven
  ```
- **`ByteBuffer.allocate(n).putInt(..).put(bytes)`:** a byte array with a position; `putInt` writes 4 bytes big-endian (most significant first), the same order on every machine, so files are portable. `putInt(0, x)` writes at index 0 without moving the position, used to fill in the CRC after computing it over the rest. `ByteBuffer.wrap(arr).getInt()` reads it back.
- **`FileChannel.write(buf)`** copies into the OS page cache and returns; **`force(false)`** waits until the file's data (not necessarily metadata such as its modification time) is on the device: `fdatasync` on Linux. **`read(buf, position)`** is a positioned read (`pread`): it doesn't move a shared file pointer, so many readers can share one channel.
- **`HashMap<String, Loc>`:** O(1) average lookups; each entry costs the key `String` (about 40 bytes plus its characters, as I know it), a `HashMap.Node` (32 bytes) and the `Loc` (about 32 bytes with its header and padding), plus a slot in the table, with compressed pointers. That's why the lesson says about 100 bytes per key.
- **`record Loc(long file, int pos, int len)`:** a final, immutable class with `equals`, `hashCode` and accessors generated. Merge's "is this record live?" compares the keydir's `Loc` with the record's position.
- **`TreeMap` in the model:** sorted keys so that two states compare equal with `equals` and print in a stable order.
- **`String.format("%012d.data", id)`:** zero-padded names sort in id order as strings, so `TreeMap<String, ...>` of files is also id order.

## 9. Dry run of four tests
> **In one line:** follow the bytes, the synced count and the keydir by hand.
>
> **Picture:** the ledger keeper's working on scrap paper.

- **Test 4 (torn tail):** `put a=1` writes a 14-byte record (12 + 1 + 1) at offset 0; `put b=2` another at 14; `sync`: synced = 28. `put c=33333333` writes 21 bytes at 28 (12 + 1 + 8). The power goes out 9 bytes into it: the file is 37 bytes. Reopen: record at 0 is fine (a), at 14 fine (b); at 28 only 9 bytes remain, fewer than a 12-byte header: torn. It's the newest file, so truncate to 28 and stop. State `{a=1, b=2}`, file length 28.
- **Test 8 (merge with a delete):** 40 puts over 4 keys and a tombstone for k1 fill many 128-byte files. Merge rotates, scans the closed files: for each key, only the record the keydir points at is live (k0's v36, k2's v38, k3's v39); k1 has no keydir entry, so its puts and its tombstone are all dropped. Three records are copied into one merged file with a hint, renamed into place, and the old files deleted. On reopen, k1 has no record anywhere, so it stays deleted. Disk shrank by more than 5 times.
- **Test 9 (ids):** `put a=old` goes to file 1000. Merge rotates to 2000 and copies a=old into 1001 (between 1000 and 2000), deletes 1000. `put a=new` goes to 2000. Reopen reads 1001 (old) then 2000 (new): new wins. With the planted bug the copy goes to 2001, read last: old wins.
- **Test 11 (crash anywhere in a merge):** for each of 59 crash points: before the renames, the `.tmp` files are deleted on reopen and the old files are intact; between the two renames, the data file is in place without its hint, so recovery scans it; after the renames but before all deletes, old and merged files both exist, and replaying old files first and then the merged copies gives the same values; a tombstone in a not-yet-deleted old file is newer than any put of that key in an older, already-deleted file, so deleting oldest first never brings a key back.

## 10. Concurrency and time: what durability costs, timed
> **In one line:** on this box, syncing every put cost 55–128 times a plain append; syncing every 100 puts (group commit) cost a few microseconds each; a get is one hash lookup plus one positioned read.
>
> **Picture:** walking to the safe after every ledger line, or after every page.

```java
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;

public class BitcaskTimed {                                                     // Day 87: what durability costs on a real file, and what a Bitcask read costs (times change on every run)
    static final int KEYS = 100_000, REC = 12 + 10 + 100;
    static ByteBuffer record(int key, byte[] val) {                             // the same layout as the lab: crc | key length | value length | key | value
        byte[] k = String.format("user:%05d", key).getBytes(); ByteBuffer b = ByteBuffer.allocate(REC);
        b.putInt(0).putInt(k.length).putInt(val.length).put(k).put(val); CRC32 c = new CRC32(); c.update(b.array(), 4, REC - 4); b.putInt(0, (int) c.getValue()); b.flip(); return b;
    }
    static double puts(Path f, int n, int syncEvery, byte[] val, Random r) throws IOException {   // microseconds per put
        try (FileChannel ch = FileChannel.open(f, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) { ByteBuffer b = record(i < KEYS ? i : r.nextInt(KEYS), val); while (b.hasRemaining()) ch.write(b); if (syncEvery > 0 && (i + 1) % syncEvery == 0) ch.force(false); }
            if (syncEvery > 0) ch.force(false);
            return (System.nanoTime() - t0) / 1e3 / n;
        }
    }
    public static void main(String[] a) throws IOException {
        Path dir = Files.createTempDirectory(Path.of("."), "bitcask-bench"); byte[] val = new byte[100]; Arrays.fill(val, (byte) 'x'); Random r = new Random(87);
        try {
            puts(dir.resolve("warm.data"), 50_000, 0, val, r);                  // warm-up: JIT and file system
            double each = puts(dir.resolve("a.data"), 1_000, 1, val, r), group = puts(dir.resolve("b.data"), 100_000, 100, val, r), none = puts(dir.resolve("c.data"), 200_000, 0, val, r);
            System.out.printf("puts of %d-byte records: force() after every put %,.1f us; after every 100 (group commit) %,.2f us; never (the OS writes later) %,.2f us%n", REC, each, group, none);
            System.out.printf("  so syncing every put was %,.0fx slower than group commit and %,.0fx slower than not syncing%n", each / group, each / none);
            Path c = dir.resolve("c.data"); HashMap<String, long[]> keydir = new HashMap<>(); long t0 = System.nanoTime(), bytes = 0;   // recovery: scan the file, check every CRC, build the keydir
            try (FileChannel ch = FileChannel.open(c, StandardOpenOption.READ)) {
                ByteBuffer buf = ByteBuffer.allocate(1 << 20); long pos = 0; int bad = 0;
                while (ch.read(buf, pos) > 0) { buf.flip(); while (buf.remaining() >= REC) { int at = buf.position(); int crc = buf.getInt(), kl = buf.getInt(), vl = buf.getInt(); byte[] k = new byte[kl]; buf.get(k); buf.position(buf.position() + vl);
                        CRC32 cc = new CRC32(); cc.update(buf.array(), at + 4, REC - 4); if ((int) cc.getValue() != crc) bad++; keydir.put(new String(k), new long[] { pos + at + 12 + kl, vl }); }
                    pos += buf.position(); bytes = pos; buf.clear(); }
                double ms = (System.nanoTime() - t0) / 1e6;
                System.out.printf("recovery scan: %,d bytes, %,d records, %,d keys, %d bad CRCs in %,.0f ms (%,.0f MB/s)%n", bytes, bytes / REC, keydir.size(), bad, ms, bytes / 1e6 / (ms / 1e3));
                String[] ks = keydir.keySet().toArray(new String[0]); ByteBuffer one = ByteBuffer.allocate(100); long sum = 0;
                for (int rep = 0; rep < 2; rep++) {                             // round 0 warms up
                    long t1 = System.nanoTime();
                    for (int i = 0; i < 200_000; i++) { long[] loc = keydir.get(ks[r.nextInt(ks.length)]); one.clear(); ch.read(one, loc[0]); sum += one.get(0); }   // one hash lookup + one positioned read
                    if (rep == 1) System.out.printf("random gets: keydir lookup + one positioned read (the file is in the page cache): %,.0f ns a get%n", (System.nanoTime() - t1) / 200_000.0);
                }
                HashMap<String, byte[]> mem = new HashMap<>(); for (String k : ks) mem.put(k, val);
                long t2 = System.nanoTime(); for (int i = 0; i < 200_000; i++) sum += mem.get(ks[r.nextInt(ks.length)])[0];
                System.out.printf("  for scale: the same lookups in a HashMap holding the values in memory %,.0f ns a get (checksum %d)%n", (System.nanoTime() - t2) / 200_000.0, sum % 7);
            }
        } finally { try (var s = Files.list(dir)) { for (Path p : s.toList()) Files.delete(p); } Files.delete(dir); }
    }
}
```

Real output (JDK 21):

```text
puts of 122-byte records: force() after every put 104.8 us; after every 100 (group commit) 4.05 us; never (the OS writes later) 1.90 us
  so syncing every put was 26x slower than group commit and 55x slower than not syncing
recovery scan: 24,400,000 bytes, 200,000 records, 100,000 keys, 0 bad CRCs in 113 ms (216 MB/s)
random gets: keydir lookup + one positioned read (the file is in the page cache): 1,313 ns a get
  for scale: the same lookups in a HashMap holding the values in memory 96 ns a get (checksum 2)
```

- **Over 7 runs,** µs per put of a 122-byte record: `force()` after every put 97–157, after every 100 2.9–4.0, never 1.1–1.9. Syncing every put was 26–43 times slower than group commit and 55–128 times slower than not syncing.
- **Group commit is the usual answer:** collect the writes that arrive within a millisecond or two, append them, sync once, then acknowledge all of them. Each write waits a little longer, and throughput goes up by the batch size. Real Bitcask offers `sync on every write`, `sync every n seconds` and `never (leave it to the OS)`, as I know it.
- **Recovery scan:** 74–113 ms for 24,400,000 bytes (216–332 MB/s) with every CRC checked; a 100 GB data set would take minutes to reopen this way, which is why hint files exist.
- **Gets:** 965–1,313 ns for a keydir lookup plus one `pread` from the page cache, against 89–112 ns for a pure in-memory `HashMap`: the system call is most of the cost. A get that misses the page cache costs one disk read (around 100 µs on a cloud SSD, as I know it), still exactly one.
- **Readers and the writer:** reads never change files, and closed files never change at all, so many threads can `pread` concurrently. The keydir needs a concurrent map (`ConcurrentHashMap`) or a lock around updates; one writer appends to the active file. Merge runs in the background: it reads closed files and, at the end, updates each keydir entry only if it still points at the old location (a compare-and-set), so a put that arrived during the merge isn't overwritten.
- **One machine's numbers:** the box's disk is virtual and shared; the ratios are the point.

## 11. Extensibility: likely follow-ups
> **In one line:** expiry, bigger-than-memory key sets, directory syncs, checksums on read, and when to merge.
>
> **Picture:** the ledger keeper's wish list.

- **Expiry (TTL):** store an expiry time in each record; `get` treats expired values as absent; merge drops them. Riak used this for caches, as I know it.
- **Keys that don't fit in memory:** that's the line where you switch to an LSM tree (Day 53) or a B+ tree (Day 55), which keep a sparse or paged index on disk. Bitcask is for "all keys in RAM, values on disk".
- **Directory sync:** after creating, renaming or deleting a file, sync the directory too (open it and `force`), or the new name might not survive a crash on some file systems. The simulated disk treats these as durable at once.
- **CRC on read:** check the CRC on every `get` (read the whole record) to catch disk corruption early; it costs a little CPU per read.
- **When to merge:** track dead bytes per file (each overwrite or delete makes the old record dead) and merge files whose dead fraction passes a threshold (say 50%), at quiet hours, and limit merge I/O so it doesn't starve foreground reads.
- **Replication:** ship the log's appends to a replica (Day 52's write-ahead log idea); Riak replicated at a higher level, by key, as I know it.
- **Large values:** store them in separate files and keep only a pointer in the log, so merges don't copy them (the WiscKey idea for LSM trees).

## 12. Common mistakes
> **In one line:** forgetting tombstones, trusting a record without a CRC, deleting before committing, and placing merged files after the active one.
>
> **Picture:** the ledger keeper's list of rookie errors.

1. **No tombstone on delete:** deleted keys come back after a restart.
2. **No CRC, or not checking it on recovery:** a half-written record becomes a value nobody wrote.
3. **Stopping at a torn tail instead of truncating it:** the garbage becomes "corruption" in an older file later.
4. **Merged files numbered after the active file:** stale values win after a reopen.
5. **Merging everything, including dead puts:** deleted keys come back, space isn't freed.
6. **Deleting old files before the merged ones are synced and renamed.**
7. **Hints with a different offset convention than the keydir.**
8. **Acknowledging before syncing** in a mode that promises durability.
9. **Not syncing at rotation:** a hole in history after a crash.
10. **Reading leftover temporary files as data after a crash.**
11. **Reopening the newest file with truncate** instead of starting a fresh one.
12. **Using Bitcask for more keys than memory holds,** or when you need range queries.

## 13. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the ledger keeper's end-of-day form.

- [ ] Every record has a CRC covering lengths, key and value; recovery checks it.
- [ ] A bad record is allowed only at the end of the newest file, and is truncated away; elsewhere, refuse to start.
- [ ] Deletes write tombstones; merges drop tombstones only when no older file outside the merge could hold the key.
- [ ] Rotation syncs the old file; the sync policy is explicit (every write, group commit, or interval).
- [ ] Merge: live records only, written to temporary files, synced, renamed, then old files deleted oldest first.
- [ ] Merged files sit between the merged inputs and the active file in recovery order.
- [ ] Hint files use the same offsets as the keydir and are optional (recovery works without them).
- [ ] New active files get fresh ids; nothing is ever opened with truncate except a brand-new file.
- [ ] Crash tests cover every operation of a merge and torn writes of every length.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the ledger keeper's FAQ.

1. **Why is Bitcask fast for writes?** Every write is a sequential append; there's no in-place update and no tree to rebalance. Durability cost depends on the sync policy: here 97–157 µs a put when syncing each, 2.9–4.0 µs with group commit.
2. **Why is it fast for reads?** The keydir gives the exact file and offset, so a read is one disk read at most, and usually a page-cache hit.
3. **What's its main limit?** Every key must fit in memory, and there are no range queries.
4. **How does it recover after a crash?** Replay files in order, records in order, later wins; check every CRC; cut the newest file at the first bad record; use hint files for merged files.
5. **How do deletes work?** A tombstone record; the keydir entry is removed; merge drops the tombstone and the old values together.
6. **How does merge stay safe if it crashes?** It writes temporary files, syncs, renames them into place, and only then deletes old files, oldest first; leftover temporary files are deleted on open.
7. **Bitcask vs LSM tree?** Both append; Bitcask keeps a hash of all keys in memory and is simplest and fastest for point reads; an LSM tree keeps sorted runs with a sparse index, so it handles more keys than memory and supports range scans, at the cost of read amplification across levels.
8. **How would you make it multi-threaded?** One writer (or a lock around appends), concurrent `pread`s, a concurrent keydir, and a merge that updates the keydir with compare-and-set.
9. **What's space amplification and how do you control it?** Disk bytes over live bytes: 21.0 times after 20 overwrites per key in the experiment; merge files when their dead fraction passes a threshold.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the ledger keeper's incident log.

1. **"After a power cut, a key has a value with garbage in it."** Recovery doesn't check CRCs, or checks only lengths.
2. **"A deleted user's data came back after a restart."** No tombstone, or merge copied an old put and dropped its tombstone.
3. **"Restart takes 20 minutes."** No hint files, or merges never run, so recovery scans every record ever written.
4. **"The disk is full but the data set is small."** Merges aren't running or can't keep up with overwrites; check dead bytes per file.
5. **"After a merge and a restart, some keys show old values."** Merged files are ordered after the active file, or the merge overwrote keydir entries that changed during it.
6. **"The service refuses to start: corrupt record in an old file."** A file that should have been synced wasn't (rotation without sync), or a real disk error; restore the replica.
7. **"Writes are slow, about a millisecond each."** Sync on every write; switch to group commit if the durability contract allows.

## 16. Quick revision
> **In one line:** append, index in memory, check, cut, merge, hint.
>
> **Picture:** the ledger keeper's pocket card.

- Record = `crc | klen | vlen | key | value`; delete = tombstone (vlen −1).
- Keydir: key → (file, value offset, length); all keys in RAM; one disk read per get.
- Rotate at a size limit; sync the old file; only the newest file can be torn.
- Recovery: files in id order, records in order, later wins; CRC each record; truncate the torn tail; hints for merged files.
- Merge: live records only → `.tmp` + hint → sync → rename → delete old files oldest first; merged ids between old files and the active one.
- Sync policy: every write (slow, 97–157 µs here), group commit (2.9–4.0 µs), or the OS's choice (1.1–1.9 µs).
- Space amplification grows with overwrites until a merge: 21.0 times in the experiment.
- Practice: [Day 87 practice problems](day-87-practice-problems.md).
