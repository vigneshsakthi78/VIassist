# Day 53: Design an LSM-Tree Key-Value Store (writes go to a sorted memtable and are flushed as immutable sorted tables; reads check the memtable, then tables newest first, skipping tables by key range and bloom filter; deletes are tombstones that may only be dropped at the bottom level; compaction merges tables and keeps the newest version; a model on 2,000 random scripts, 8 mutants, and 4 writers with 4 readers racing a background flush)

**Goal:** design the classes behind the storage engine of RocksDB, LevelDB, Cassandra, HBase and ScyllaDB, as I know them: the log-structured merge tree (LSM tree). Interviewers ask it as "design a write-heavy key-value store", "how does Cassandra write so fast?", "what is compaction?", or "how does a delete work if files are immutable?". The questions that sink candidates: **where the newest version of a key is** (memtable, then the newest table, never the oldest), **how a delete works** (a tombstone that hides older versions), **when a tombstone may be thrown away** (only when nothing older can exist below it), **how reads stay fast with many files** (key ranges and bloom filters), and **how a flush happens while readers and writers keep going** (freeze the memtable, build the table, then swap both in one step).

**Run:** `java LsmStore.java` on JDK 21 (about 1 s). The race needs both files: `javac LsmStore.java LsmRace.java && java LsmRace` (about 3 s; its numbers change every run). **Practice set:** [Day 53 practice problems](day-53-practice-problems.md). Related: low-level design [Day 10 LRU/LFU cache](day-10-lru-lfu-cache.md), [Day 20 KV store with TTL](day-20-kv-store-with-ttl.md), [Day 51 MVCC key-value store](day-51-mvcc-key-value-store.md) (versions by sequence number), [Day 52 write-ahead log](day-52-write-ahead-log.md) (how the memtable survives a crash); system design [Day 24 distributed key-value store](../system-design/day-24-distributed-key-value-store.md), [Day 52 centralised logging](../system-design/day-52-centralised-logging-system.md) (bloom filters per chunk).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `LsmStore` was run 6 more times with identical output (md5 `66af377e…` each time: 12/12 tests passed, all 8 mutants killed). It uses no threads, clocks or unseeded randomness, so it's deterministic. `LsmRace` runs real threads on a virtual machine with 8 CPUs that other programs may share; its ranges come from 7 runs (6 before the build plus the one pasted). The tables live in memory: there are no files, no write-ahead log and no block cache here. Real engines' file formats, leveled and tiered compaction and their tuning are "as I know them", not run.

**Three things learned while building it:**
- **Everything passed first time, so I checked the tests, and two were too weak.** The design, the model and all 12 tests agreed on the first run. But `ScanResurrects` and `TablesBeforeMemtable` failed only test 12 (the random scripts), not any hand-written test. Test 7's tombstone had already been removed by a compaction before the scan, and no test had a newer value in the memtable over a flushed one. I strengthened tests 3 and 7. Now every mutant fails at least one hand-written test (`RangeOffByOne` fails 8 of the 12 tests), and the random scripts alone catch each one 454–1,770 times out of 2,000. The weakest is `OldestFirstL0` (454), because it only differs when two L0 tables hold the same key and no compaction has merged them yet.
- **Bloom filters do most of the work for missing keys.** Over 8 tables of 20 keys each, 1,000 lookups of missing keys searched a table only 32 times; the rest were skipped by a filter of about 10 bits per key, and no present key was ever skipped.
- **The flush is where concurrency goes wrong.** Swapping in an empty memtable and adding the new table a moment later left a window where recent writes were nowhere: readers saw a key's value go backwards 15,684–51,330 times per run and saw keys vanish 55–479 times. Keeping the old memtable readable as "frozen" and replacing it with the table in one atomic swap gave 0 in all 7 runs, at 1,333,610–1,681,106 puts/s against 439,698–586,687 for one lock around everything.

---

## 1. Words you need today
> **In one line:** write to memory, spill sorted files, read newest first, and merge files in the background.
>
> **Picture:** a clerk writes new orders on a notepad on the desk. When the page is full, it's sorted and filed as a new folder at the front of the cabinet. To answer "what's the latest on order X?" she checks the notepad, then folders from the front. At night, someone merges old folders into fewer, tidier ones and shreds cancelled orders once no older folder could mention them.

| Word | Meaning |
|---|---|
| Memtable | a sorted in-memory map that takes every write; here a `TreeMap` (a skip list in many engines) |
| SSTable (sorted string table) | an immutable sorted file of key-value rows written when the memtable is flushed; here a `Table` object |
| Flush | turning a full memtable into a new table |
| L0, L1 | levels: L0 holds recent flushes, which may overlap in key range; L1 (the bottom here) holds tables that never overlap |
| Compaction | merging tables into new ones, keeping the newest version of each key and dropping what is dead |
| Tombstone | a row that says "this key was deleted"; it hides older versions until compaction removes both |
| Sequence number | a counter on every write; higher means newer, and it decides which version wins |
| Bloom filter | a small bit array per table that says "definitely not here" or "maybe here" |
| Write amplification | rows written to tables (flushes and compactions) divided by rows the user wrote |
| Read amplification | how many tables a read has to look in |

## 2. Requirements
> **In one line:** fast writes, correct reads of the newest version, deletes that work, and background merging that never changes an answer.
>
> **Picture:** the clerk's rule card: newest wins, cancellations count, and tidying must never change an answer.

**Functional:**
- `put(key, value)`, `delete(key)`, `get(key)` returning the newest value or nothing, `scan(from, to)` returning live keys in order.
- Flush when the memtable reaches a size limit; compact when L0 has too many tables.
- Deleted keys stay deleted through flushes and compactions.

**Non-functional:**
- Writes touch only memory (plus a log append, Day 52): no read-modify-write of files.
- A read checks as few tables as possible: key ranges and bloom filters skip the rest.
- Flush and compaction run while readers and writers continue, and never make a value disappear or go backwards.
- Every result equals what a plain sorted map would return for the same operations (the model).

**Out of scope:** the write-ahead log and crash recovery (Day 52), block caches, compression, multiple levels below L1, snapshots and range deletes. Section 11 lists them as follow-ups.

## 3. Entities and responsibilities
> **In one line:** a store that owns a memtable and two levels of tables; tables own their rows, range and filter.
>
> **Picture:** the desk (memtable), the front of the cabinet (L0), the tidy archive (L1), and a sticker on each folder (range and filter).

| Class | Responsibility |
|---|---|
| `Entry` (record) | key, value or `null` for a tombstone, sequence number |
| `Bloom` | m bits, k hash positions per key (double hashing); `add`, `mightContain` |
| `Table` | an immutable sorted list of entries, its min and max key, its bloom filter, binary search `find` |
| `Store` | the memtable, L0 (newest first), L1 (sorted, non-overlapping); `put`, `delete`, `get`, `scan`, `flush`, `compact`; statistics |
| eight mutant subclasses | each overrides one hook to plant one realistic bug |
| `model` | a plain `TreeMap` of current values that every script is compared with |
| `LsmRace.Lsm` | a thread-safe version: one `State` object (active memtable, frozen memtables, tables) swapped atomically |

## 4. The flow of put, flush, get and compaction
> **In one line:** put goes to the memtable; a full memtable becomes the newest L0 table; too many L0 tables are merged into L1.
>
> **Picture:** notepad, new folder at the front, nightly merge into the archive.

1. **put/delete:** give the write the next sequence number and store it in the memtable (a delete stores a tombstone). If the memtable has reached its limit, flush.
2. **flush:** write the memtable's rows, already sorted, as a new table at the front of L0, tombstones included. Start a new memtable. If L0 now has `l0Trigger` tables, compact.
3. **get:** the memtable first; then each L0 table from newest to oldest; then the one L1 table whose range can hold the key. For each table, skip it if the key is outside its range or the bloom filter says no. The first entry found decides: a tombstone means "not found".
4. **compact:** take all of L0 and the L1 tables whose ranges overlap it, merge them keeping the highest sequence number per key, drop tombstones (L1 is the bottom, so nothing older can be hiding), split the result into tables of at most `tableMax` rows, and replace the inputs with them.
5. **scan:** collect entries in `[from, to)` from every source, keep the newest per key, and hide tombstones.

## 5. APIs
> **In one line:** the four operations users see, and the two the engine runs itself.
>
> **Picture:** the clerk's counter and the back office.

```java
void put(String key, String value);
void delete(String key);                 // writes a tombstone
String get(String key);                  // newest value, or null
List<String> scan(String from, String to);   // live "key=value" in [from, to), in key order
void flush();                            // memtable -> new L0 table (called when full)
void compact();                          // L0 + overlapping L1 -> new L1 tables (called when L0 is full)
```

## 6. The key design decisions
> **In one line:** newest wins by sequence number, tombstones live until the bottom, tables never change, and L1 never overlaps.
>
> **Picture:** the clerk's four golden rules.

- **Search order is correctness, not speed.** The memtable, then L0 newest first, then L1. `OldestFirstL0` and `TablesBeforeMemtable` return stale values.
- **A tombstone is a real row.** If a flush drops it (`EarlyTombstoneDrop`), the older value in an older table comes back to life. It may only be dropped when merging into the bottom level, where nothing older can exist.
- **Merges compare sequence numbers.** The newest version wins; `CompactOlderWins` resurrects old values in a single compaction.
- **Tables are immutable.** A flush or compaction makes new tables and swaps them in; readers holding the old list still see a consistent picture. Test 10 checks that a compaction leaves the L1 tables it didn't need as the very same objects.
- **L1 tables never overlap**, so a read needs one binary search to find the only L1 table that can hold the key. `CompactionIgnoresL1` breaks this, and reads then look in the wrong table.
- **Range and filter checks may skip, never hide.** The range is inclusive at both ends (`RangeOffByOne` misses each table's last key), and a bloom filter never says "no" for a key it holds.

## 7. The full program
> **In one line:** about 250 lines: the store, its hooks, eight mutants, a script runner, a model and twelve tests.
>
> **Picture:** the whole office on one page.

```java
import java.util.*;
import java.util.function.*;

public class LsmStore {
    record Entry(String key, String val, long seq) { boolean dead() { return val == null; } }   // val == null is a tombstone

    static final class Bloom {                                                  // k bits per key in an m-bit array; never says "no" for a key it holds
        final BitSet bits; final int m, k;
        Bloom(int m, int k) { this.m = m; this.k = k; bits = new BitSet(m); }
        int bit(String key, int i) { int h1 = key.hashCode(), h2 = Integer.rotateLeft(h1 * 0x9E3779B9, 13) | 1; return Math.floorMod(h1 + i * h2, m); }
        void add(String key) { for (int i = 0; i < k; i++) bits.set(bit(key, i)); }
        boolean mightContain(String key) { for (int i = 0; i < k; i++) if (!bits.get(bit(key, i))) return false; return true; }
    }

    static final class Table {                                                  // an immutable sorted run ("SSTable"): rows, key range, bloom filter
        final int id; final List<Entry> rows; final String min, max; final Bloom bloom;
        Table(int id, List<Entry> rows) {
            this.id = id; this.rows = List.copyOf(rows); min = rows.get(0).key(); max = rows.get(rows.size() - 1).key();
            bloom = new Bloom(Math.max(64, rows.size() * 10), 3); for (Entry e : rows) bloom.add(e.key());   // about 10 bits per key
        }
        Entry find(String key) {
            int lo = 0, hi = rows.size() - 1;
            while (lo <= hi) { int mid = (lo + hi) >>> 1; int c = rows.get(mid).key().compareTo(key); if (c == 0) return rows.get(mid); if (c < 0) lo = mid + 1; else hi = mid - 1; }
            return null;
        }
        public String toString() { StringJoiner j = new StringJoiner(",", "T" + id + "[", "]"); for (Entry e : rows) j.add(e.key() + "=" + (e.dead() ? "~" : e.val())); return j.toString(); }
    }

    static class Store {
        final int memLimit, l0Trigger, tableMax;
        TreeMap<String, Entry> mem = new TreeMap<>();
        final List<Table> l0 = new ArrayList<>();                               // newest first; ranges may overlap
        List<Table> l1 = new ArrayList<>();                                     // sorted by key, ranges never overlap: the bottom level
        long seq; int nextId = 1;
        long probes, bloomSkips, rangeSkips, written, userWrites;              // statistics for tests
        Store(int memLimit, int l0Trigger, int tableMax) { this.memLimit = memLimit; this.l0Trigger = l0Trigger; this.tableMax = tableMax; }

        void put(String k, String v) { mem.put(k, new Entry(k, v, ++seq)); userWrites++; if (mem.size() >= memLimit) flush(); }
        void delete(String k) { put(k, null); }

        // ---- hooks the mutants override
        List<Table> l0Order() { return l0; }                                    // newest first, so the newest version is found first
        List<Entry> flushRows(Collection<Entry> rows) { return new ArrayList<>(rows); }   // tombstones must be kept: older tables may hold the key
        Entry pickNewer(Entry a, Entry b) { return a.seq() > b.seq() ? a : b; }
        boolean inRange(Table t, String k) { return k.compareTo(t.min) >= 0 && k.compareTo(t.max) <= 0; }
        boolean scanKeepsTombstones() { return true; }
        boolean compactWithL1() { return true; }
        boolean memtableFirst() { return true; }
        List<List<Entry>> split(List<Entry> rows) {
            List<List<Entry>> out = new ArrayList<>();
            for (int i = 0; i < rows.size(); i += tableMax) out.add(rows.subList(i, Math.min(rows.size(), i + tableMax)));
            return out;
        }

        void flush() {
            if (mem.isEmpty()) return;
            List<Entry> rows = flushRows(mem.values());
            if (!rows.isEmpty()) { l0.add(0, new Table(nextId++, rows)); written += rows.size(); }
            mem = new TreeMap<>();
            if (l0.size() >= l0Trigger) compact();
        }

        void compact() {                                                        // all of L0 plus the L1 tables they overlap -> new, non-overlapping L1 tables
            if (l0.isEmpty()) return;
            String lo = null, hi = null;
            for (Table t : l0) { if (lo == null || t.min.compareTo(lo) < 0) lo = t.min; if (hi == null || t.max.compareTo(hi) > 0) hi = t.max; }
            List<Table> inputs = new ArrayList<>(l0), keep = new ArrayList<>();
            for (Table t : l1) { boolean overlaps = t.max.compareTo(lo) >= 0 && t.min.compareTo(hi) <= 0; if (overlaps && compactWithL1()) inputs.add(t); else keep.add(t); }
            TreeMap<String, Entry> merged = new TreeMap<>();
            for (Table t : inputs) for (Entry e : t.rows) merged.merge(e.key(), e, this::pickNewer);
            List<Entry> live = new ArrayList<>(); for (Entry e : merged.values()) if (!e.dead()) live.add(e);   // bottom level: nothing older below, so tombstones can go
            for (List<Entry> part : split(live)) { keep.add(new Table(nextId++, part)); written += part.size(); }
            keep.sort(Comparator.comparing(t -> t.min)); l1 = keep; l0.clear();
        }

        String get(String k) {
            if (memtableFirst()) { Entry e = mem.get(k); if (e != null) return e.dead() ? null : e.val(); }
            for (Table t : l0Order()) { Entry e = probe(t, k); if (e != null) return e.dead() ? null : e.val(); }
            int lo = 0, hi = l1.size() - 1, at = -1;                            // the last L1 table whose min <= k
            while (lo <= hi) { int mid = (lo + hi) >>> 1; if (l1.get(mid).min.compareTo(k) <= 0) { at = mid; lo = mid + 1; } else hi = mid - 1; }
            if (at >= 0) { Entry e = probe(l1.get(at), k); if (e != null) return e.dead() ? null : e.val(); }
            if (!memtableFirst()) { Entry e = mem.get(k); if (e != null) return e.dead() ? null : e.val(); }
            return null;
        }
        Entry probe(Table t, String k) {
            if (!inRange(t, k)) { rangeSkips++; return null; }
            if (!t.bloom.mightContain(k)) { bloomSkips++; return null; }
            probes++; return t.find(k);
        }

        List<String> scan(String from, String to) {                             // keys in [from, to), newest version of each, tombstones hidden
            TreeMap<String, Entry> best = new TreeMap<>();
            List<Collection<Entry>> sources = new ArrayList<>(); sources.add(mem.values());
            for (Table t : l0) sources.add(t.rows); for (Table t : l1) sources.add(t.rows);
            for (Collection<Entry> src : sources) for (Entry e : src) {
                if (e.key().compareTo(from) < 0 || e.key().compareTo(to) >= 0) continue;
                if (e.dead() && !scanKeepsTombstones()) continue;
                best.merge(e.key(), e, (a, b) -> a.seq() > b.seq() ? a : b);
            }
            List<String> out = new ArrayList<>(); for (Entry e : best.values()) if (!e.dead()) out.add(e.key() + "=" + e.val());
            return out;
        }
        String shape() { return "mem" + mem.keySet() + " L0" + l0 + " L1" + l1; }
    }

    // ---- eight plausible bugs, each a one-method change
    static class OldestFirstL0 extends Store { OldestFirstL0(int a, int b, int c) { super(a, b, c); } List<Table> l0Order() { List<Table> r = new ArrayList<>(l0); Collections.reverse(r); return r; } }
    static class EarlyTombstoneDrop extends Store { EarlyTombstoneDrop(int a, int b, int c) { super(a, b, c); } List<Entry> flushRows(Collection<Entry> rows) { List<Entry> r = new ArrayList<>(); for (Entry e : rows) if (!e.dead()) r.add(e); return r; } }
    static class CompactOlderWins extends Store { CompactOlderWins(int a, int b, int c) { super(a, b, c); } Entry pickNewer(Entry a, Entry b) { return a.seq() < b.seq() ? a : b; } }
    static class RangeOffByOne extends Store { RangeOffByOne(int a, int b, int c) { super(a, b, c); } boolean inRange(Table t, String k) { return k.compareTo(t.min) >= 0 && k.compareTo(t.max) < 0; } }
    static class ScanResurrects extends Store { ScanResurrects(int a, int b, int c) { super(a, b, c); } boolean scanKeepsTombstones() { return false; } }
    static class CompactionIgnoresL1 extends Store { CompactionIgnoresL1(int a, int b, int c) { super(a, b, c); } boolean compactWithL1() { return false; } }
    static class TablesBeforeMemtable extends Store { TablesBeforeMemtable(int a, int b, int c) { super(a, b, c); } boolean memtableFirst() { return false; } }
    static class SplitDropsBoundary extends Store {
        SplitDropsBoundary(int a, int b, int c) { super(a, b, c); }
        List<List<Entry>> split(List<Entry> rows) { List<List<Entry>> out = new ArrayList<>(); for (int i = 0; i < rows.size(); i += tableMax) out.add(rows.subList(i, Math.min(rows.size(), i + tableMax - (i + tableMax < rows.size() ? 1 : 0)))); return out; }
    }
    interface Factory { Store make(int memLimit, int l0Trigger, int tableMax); }
    static final Factory REAL = Store::new;

    // ---- a script: "P k v" put, "D k" delete, "G k" get, "S a b" scan [a, b), "F" flush, "C" compact, "N" live key count
    static String run(Factory f, int memLimit, int l0Trigger, int tableMax, String script) {
        Store s = f.make(memLimit, l0Trigger, tableMax); List<String> out = new ArrayList<>();
        for (String op : script.split(";")) {
            String[] p = op.trim().split(" ");
            switch (p[0]) {
                case "P" -> s.put(p[1], p[2]);
                case "D" -> s.delete(p[1]);
                case "G" -> { String v = s.get(p[1]); out.add(v == null ? "-" : v); }
                case "S" -> { List<String> r = s.scan(p[1], p[2]); out.add(r.isEmpty() ? "()" : String.join(",", r)); }
                case "F" -> s.flush();
                case "C" -> s.compact();
                case "N" -> out.add("n" + s.scan("", "\uffff").size());
                default -> throw new IllegalArgumentException(op);
            }
        }
        return String.join(" ", out);
    }

    // ---- the model: one sorted map of current values; no levels, no tables, no tombstones
    static String model(String script) {
        TreeMap<String, String> m = new TreeMap<>(); List<String> out = new ArrayList<>();
        for (String op : script.split(";")) {
            String[] p = op.trim().split(" ");
            switch (p[0]) {
                case "P" -> m.put(p[1], p[2]);
                case "D" -> m.remove(p[1]);
                case "G" -> out.add(m.getOrDefault(p[1], "-"));
                case "S" -> { StringJoiner j = new StringJoiner(","); m.subMap(p[1], p[2]).forEach((k, v) -> j.add(k + "=" + v)); out.add(j.length() == 0 ? "()" : j.toString()); }
                case "N" -> out.add("n" + m.size());
                default -> { }                                                 // flush and compact change nothing a reader can see
            }
        }
        return String.join(" ", out);
    }
    static String randomScript(long seed) {
        Random r = new Random(seed); List<String> ops = new ArrayList<>(); String keys = "abcdef";
        for (int i = 0; i < 40; i++) {
            int x = r.nextInt(100); String k = String.valueOf(keys.charAt(r.nextInt(keys.length())));
            if (x < 40) ops.add("P " + k + " v" + i);
            else if (x < 55) ops.add("D " + k);
            else if (x < 80) ops.add("G " + k);
            else if (x < 90) { char a = keys.charAt(r.nextInt(6)); ops.add("S " + a + " " + (char) (a + 1 + r.nextInt(4))); }
            else if (x < 95) ops.add("F");
            else ops.add("C");
        }
        ops.add("N"); return String.join(";", ops);
    }
    static boolean randomRun(Factory f, long seed) {
        String sc = randomScript(seed); Random r = new Random(seed * 31 + 7);
        int mem = 2 + r.nextInt(3), trig = 2 + r.nextInt(3), max = 2 + r.nextInt(3);
        return run(f, mem, trig, max, sc).equals(model(sc));
    }

    // ---- tests
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static boolean suite(Factory f, boolean verbose) {
        quiet = !verbose; int f0 = failed;
        { Store s = f.make(10, 3, 4); s.put("a", "1"); s.put("b", "2"); check("1 a put is readable from the memtable before any flush", "1".equals(s.get("a")) && s.l0.isEmpty()); }
        { Store s = f.make(10, 3, 4); s.put("a", "1"); s.flush(); check("2 after a flush the value is read from an L0 table", "1".equals(s.get("a")) && s.mem.isEmpty() && s.l0.size() == 1 && s.probes == 1); }
        { Store s = f.make(10, 9, 4); s.put("a", "old"); s.put("b", "old"); s.flush(); s.put("a", "new"); s.put("b", "new"); s.flush(); s.put("a", "newest");
          check("3 the memtable beats the newest L0 table, which beats the older one", "newest".equals(s.get("a")) && "new".equals(s.get("b")) && s.l0.size() == 2); }
        { Store s = f.make(10, 9, 4); s.put("a", "1"); s.put("b", "2"); s.flush(); s.delete("a"); s.put("c", "3"); s.flush();
          check("4 a tombstone in a newer table hides the older value", s.get("a") == null && "2".equals(s.get("b")) && s.l0.get(0).find("a") != null && s.l0.get(0).find("a").dead()); }
        { Store s = f.make(10, 9, 4); s.put("a", "1"); s.put("b", "2"); s.flush(); s.delete("a"); s.flush(); s.compact();
          boolean gone = s.l1.stream().noneMatch(t -> t.find("a") != null);
          check("5 compaction into the bottom level drops the tombstone and the value it hid", s.get("a") == null && gone && "2".equals(s.get("b")) && s.l0.isEmpty()); }
        { Store s = f.make(10, 9, 2); for (String k : "a b c d e".split(" ")) s.put(k, k + "1"); s.flush(); s.put("c", "c2"); s.put("f", "f1"); s.flush(); s.compact();
          boolean sorted = true; for (int i = 1; i < s.l1.size(); i++) sorted &= s.l1.get(i - 1).max.compareTo(s.l1.get(i).min) < 0;
          boolean sizes = s.l1.stream().allMatch(t -> t.rows.size() <= 2); int total = s.l1.stream().mapToInt(t -> t.rows.size()).sum();
          check("6 compaction keeps the newest version, writes non-overlapping L1 tables of at most 2 rows, and loses no key", "c2".equals(s.get("c")) && sorted && sizes && total == 6); }
        { Store s = f.make(4, 9, 4); s.put("a", "1"); s.put("b", "1"); s.put("c", "1"); s.flush(); s.put("d", "1"); s.put("b", "2"); s.delete("c"); s.flush(); s.compact();
          s.put("e", "1"); s.put("c", "5"); s.flush(); s.put("a", "3"); s.delete("d");     // L1: a=1,b=2,d=1   L0: c=5,e=1   memtable: a=3,d=~
          boolean shape = s.l1.size() == 1 && s.l0.size() == 1 && s.mem.size() == 2;
          check("7 a scan merges the memtable, L0 and L1, keeps the newest version, hides tombstones, and stops before its end key", shape && String.join(",", s.scan("a", "e")).equals("a=3,b=2,c=5")); }
        { Store s = f.make(100, 99, 100); for (int t = 0; t < 8; t++) { for (int i = 0; i < 20; i++) s.put("k" + (t * 20 + i), "v"); s.flush(); }
          boolean all = true; for (int i = 0; i < 160; i++) all &= "v".equals(s.get("k" + i));
          long before = s.probes + s.bloomSkips + s.rangeSkips; s.probes = 0; s.bloomSkips = 0; s.rangeSkips = 0;
          for (int i = 0; i < 1000; i++) s.get("k" + (1000 + i) + "x");     // missing keys
          check("8 bloom filters never hide a present key, and skip most tables for missing keys (" + s.probes + " probes for 1,000 misses over 8 tables)", all && before > 0 && s.probes < 200); }
        { Store s = f.make(100, 99, 100); s.put("m", "1"); s.put("p", "1"); s.flush(); s.put("q", "1"); s.put("t", "1"); s.flush(); s.probes = 0; s.bloomSkips = 0; s.rangeSkips = 0;
          check("9 a key outside every table's range costs no probe and no bloom check", s.get("a") == null && s.get("z") == null && s.probes == 0 && s.bloomSkips == 0 && s.rangeSkips == 4 && "1".equals(s.get("p")) && "1".equals(s.get("t"))); }
        { Store s = f.make(100, 99, 2); for (String k : "a b c d e f g h".split(" ")) s.put(k, "1"); s.flush(); s.compact(); Table first = s.l1.get(0), last = s.l1.get(s.l1.size() - 1);
          s.put("d", "2"); s.flush(); s.compact();
          check("10 a later compaction rewrites only the L1 tables that overlap L0; the others are kept as they are", s.l1.get(0) == first && s.l1.get(s.l1.size() - 1) == last && "2".equals(s.get("d")) && s.l1.size() == 4); }
        { Store s = f.make(4, 2, 4); for (int i = 0; i < 16; i++) s.put("k" + (i % 8), "v" + i); s.flush();
          check("11 write amplification for 16 puts of 8 keys (memtable 4, compact at 2 L0 tables): " + s.written + " rows written = " + String.format("%.2f", s.written / 16.0) + "x", s.written == 32 && s.userWrites == 16); }
        { boolean ok = true; quiet = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); quiet = !verbose;
          check("12 2,000 random scripts (6 keys, puts, deletes, gets, scans, flushes, compactions; memtable 2-4, L0 trigger 2-4, tables of 2-4 rows) match the model", ok); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo: memtable of 3, compact when L0 has 2 tables, tables of up to 3 rows");
        Store s = new Store(3, 2, 3);
        s.put("apple", "1"); s.put("cherry", "1"); s.put("banana", "1");     System.out.println("  3 puts fill the memtable and flush: " + s.shape());
        s.put("apple", "2"); s.delete("cherry"); s.put("date", "1");         System.out.println("  3 more flush again, then L0 has 2 tables and compacts: " + s.shape());
        s.put("banana", "3"); s.delete("date");                               System.out.println("  a newer banana and a delete wait in the memtable: " + s.shape());
        System.out.println("  get apple=" + s.get("apple") + " banana=" + s.get("banana") + " cherry=" + s.get("cherry") + " date=" + s.get("date") + "; scan [a, z) = " + s.scan("a", "z"));
        System.out.println("tests on the real design:");
        boolean ok = suite(REAL, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("OldestFirstL0", OldestFirstL0::new); muts.put("EarlyTombstoneDrop", EarlyTombstoneDrop::new); muts.put("CompactOlderWins", CompactOlderWins::new);
        muts.put("RangeOffByOne", RangeOffByOne::new); muts.put("ScanResurrects", ScanResurrects::new); muts.put("CompactionIgnoresL1", CompactionIgnoresL1::new);
        muts.put("TablesBeforeMemtable", TablesBeforeMemtable::new); muts.put("SplitDropsBoundary", SplitDropsBoundary::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd)) bad++; } catch (RuntimeException e3) { bad++; } }
            alone.append(String.format("  %-22s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(REAL, sd)) realBad++;
        System.out.println("  real design            fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: memtable of 3, compact when L0 has 2 tables, tables of up to 3 rows
  3 puts fill the memtable and flush: mem[] L0[T1[apple=1,banana=1,cherry=1]] L1[]
  3 more flush again, then L0 has 2 tables and compacts: mem[] L0[] L1[T3[apple=2,banana=1,date=1]]
  a newer banana and a delete wait in the memtable: mem[banana, date] L0[] L1[T3[apple=2,banana=1,date=1]]
  get apple=2 banana=3 cherry=null date=null; scan [a, z) = [apple=2, banana=3]
tests on the real design:
  PASS 1 a put is readable from the memtable before any flush
  PASS 2 after a flush the value is read from an L0 table
  PASS 3 the memtable beats the newest L0 table, which beats the older one
  PASS 4 a tombstone in a newer table hides the older value
  PASS 5 compaction into the bottom level drops the tombstone and the value it hid
  PASS 6 compaction keeps the newest version, writes non-overlapping L1 tables of at most 2 rows, and loses no key
  PASS 7 a scan merges the memtable, L0 and L1, keeps the newest version, hides tombstones, and stops before its end key
  PASS 8 bloom filters never hide a present key, and skip most tables for missing keys (32 probes for 1,000 misses over 8 tables)
  PASS 9 a key outside every table's range costs no probe and no bloom check
  PASS 10 a later compaction rewrites only the L1 tables that overlap L0; the others are kept as they are
  PASS 11 write amplification for 16 puts of 8 keys (memtable 4, compact at 2 L0 tables): 32 rows written = 2.00x
  PASS 12 2,000 random scripts (6 keys, puts, deletes, gets, scans, flushes, compactions; memtable 2-4, L0 trigger 2-4, tables of 2-4 rows) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  OldestFirstL0: killed (3 failing tests)
  EarlyTombstoneDrop: killed (3 failing tests)
  CompactOlderWins: killed (5 failing tests)
  RangeOffByOne: killed (8 failing tests)
  ScanResurrects: killed (2 failing tests)
  CompactionIgnoresL1: killed (2 failing tests)
  TablesBeforeMemtable: killed (2 failing tests)
  SplitDropsBoundary: killed (4 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  OldestFirstL0          fails 454 of 2,000 random runs
  EarlyTombstoneDrop     fails 1,587 of 2,000 random runs
  CompactOlderWins       fails 1,770 of 2,000 random runs
  RangeOffByOne          fails 1,591 of 2,000 random runs
  ScanResurrects         fails 1,164 of 2,000 random runs
  CompactionIgnoresL1    fails 1,142 of 2,000 random runs
  TablesBeforeMemtable   fails 1,108 of 2,000 random runs
  SplitDropsBoundary     fails 1,088 of 2,000 random runs
  real design            fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts the store leans on.
>
> **Picture:** the clerk's tools.

| Built-in | What it does inside | Used for |
|---|---|---|
| `TreeMap` | a red-black tree: sorted keys, O(log n) get and put, ordered iteration | the memtable, merging during compaction and scans |
| `TreeMap.merge(k, v, fn)` | puts v, or replaces the old value with fn(old, v) | "keep the newer entry" in one call |
| `BitSet` | a growable array of longs, one bit per position | bloom filters |
| `Integer.rotateLeft`, `Math.floorMod` | bit rotation; a remainder that is never negative | the second hash and bit positions |
| `List.copyOf` | an unmodifiable copy | tables that can't change after they're built |
| `List.subList` | a view of part of a list | splitting compaction output into tables |
| `ConcurrentSkipListMap` | a sorted map many threads can read and write at once | the race's memtables |
| `AtomicReference<State>` | a reference swapped atomically | publishing memtables and tables in one step |
| `ReentrantReadWriteLock` | many holders of the read lock, or one of the write lock | many writers at once, but none during the freeze |

## 9. Dry run of the demo and two tests
> **In one line:** follow six writes through two flushes and a compaction.
>
> **Picture:** watching the notepad fill, the folders appear and the merge happen.

The demo uses a memtable of 3, compaction at 2 L0 tables, and tables of up to 3 rows:
1. `put apple, cherry, banana`: the memtable reaches 3 and flushes as `T1[apple=1, banana=1, cherry=1]` (sorted).
2. `put apple=2`, `delete cherry`, `put date=1`: the second flush makes `T2[apple=2, cherry=~, date=1]` (`~` is the tombstone). L0 now has 2 tables, so compaction merges T1 and T2: apple=2 beats apple=1 by sequence number, cherry's tombstone beats cherry=1, and because L1 is the bottom both cherry rows go. The result is `T3[apple=2, banana=1, date=1]`.
3. `put banana=3`, `delete date`: both wait in the memtable.
4. `get banana` finds 3 in the memtable before looking at T3's banana=1; `get date` finds the tombstone in the memtable and returns null, even though T3 still holds date=1. The scan merges both and prints `[apple=2, banana=3]`.

**Test 4** (a tombstone hides an older value): `a=1, b=2` flushed; then `delete a`, `c=3` flushed. The newest table holds `a=~`, so `get a` stops there and returns null. Under `EarlyTombstoneDrop` the second table has no `a` row, the read continues to the older table and returns 1.

**Test 7** (scan): memtable of 4, flushes called by hand. `a, b, c` flushed; `d, b=2, delete c` flushed; compact, so L1 holds `a=1, b=2, d=1` (c's tombstone and value are gone). Then `e, c=5` flushed into L0, and `a=3, delete d` wait in the memtable. The scan of `[a, e)` must merge all three: `a=3` from the memtable beats L1's a=1, `b=2` comes from L1, `c=5` from L0, `d` is hidden by the memtable's tombstone, and `e` is excluded because the end is exclusive: `a=3,b=2,c=5`. Under `ScanResurrects`, which skips tombstones while merging instead of letting them win, `d=1` comes back. My first version of this test had no tombstone left at scan time (compaction had removed it), so this mutant passed it and only the random scripts caught it.

## 10. Concurrency: flushing while others read and write
> **In one line:** freeze the memtable but keep it readable, build the table outside any lock, then swap the table in and the frozen memtable out in one step.
>
> **Picture:** the full notepad page stays on the desk, marked "being filed", until its folder is in the cabinet; only then is the page thrown away.

`LsmRace`: 4 writers each put 250,000 increasing values over their own 10,000 keys; 4 readers read random keys and check that a key's value never goes backwards and never disappears once seen; a background thread flushes every 20,000 puts and compacts when there are more than 4 tables. Ranges over 7 runs:

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class LsmRace {                                                          // needs LsmStore.java compiled alongside; numbers change every run
    static final int WRITERS = 4, READERS = 4, PUTS = 250_000, KEYS_PER_WRITER = 10_000, MEM_LIMIT = 20_000;
    // everything a reader needs, swapped as one object: the active memtable, frozen memtables waiting to be flushed, and tables (newest first)
    record State(ConcurrentSkipListMap<String, String> active, List<ConcurrentSkipListMap<String, String>> frozen, List<LsmStore.Table> tables) {}
    interface Kv { void put(String k, String v); String get(String k); void maybeFlush(); int flushes(); }

    static class Lsm implements Kv {                                            // the correct design
        final AtomicReference<State> state = new AtomicReference<>(new State(new ConcurrentSkipListMap<>(), List.of(), List.of()));
        final ReentrantReadWriteLock swap = new ReentrantReadWriteLock(); final Object publish = new Object(); final AtomicInteger ids = new AtomicInteger(), nFlush = new AtomicInteger(); final AtomicLong sinceFlush = new AtomicLong();
        public void put(String k, String v) { swap.readLock().lock(); try { state.get().active().put(k, v); sinceFlush.incrementAndGet(); } finally { swap.readLock().unlock(); } }   // many writers at once
        public String get(String k) {                                           // lock-free: one State, searched newest to oldest
            State s = state.get(); String v = s.active().get(k); if (v != null) return v;
            for (var f : s.frozen()) { v = f.get(k); if (v != null) return v; }
            for (LsmStore.Table t : s.tables()) { if (k.compareTo(t.min) < 0 || k.compareTo(t.max) > 0 || !t.bloom.mightContain(k)) continue; LsmStore.Entry e = t.find(k); if (e != null) return e.val(); }
            return null;
        }
        public int flushes() { return nFlush.get(); }
        public void maybeFlush() {
            if (sinceFlush.get() < MEM_LIMIT) return;                           // flush by writes, as a memtable sized in bytes would
            sinceFlush.set(0);
            ConcurrentSkipListMap<String, String> frozen;
            swap.writeLock().lock();                                            // wait for in-flight puts, then freeze: the data stays visible as "frozen"
            try { synchronized (publish) { State s = state.get(); frozen = s.active(); List<ConcurrentSkipListMap<String, String>> fz = new ArrayList<>(); fz.add(frozen); fz.addAll(s.frozen());
                  state.set(new State(new ConcurrentSkipListMap<>(), List.copyOf(fz), s.tables())); } }
            finally { swap.writeLock().unlock(); }
            LsmStore.Table t = build(frozen);                                   // slow part, outside every lock
            synchronized (publish) {                                            // one swap: the table appears and the frozen memtable goes in the same step
                State s = state.get(); List<ConcurrentSkipListMap<String, String>> fz = new ArrayList<>(s.frozen()); fz.remove(frozen);
                List<LsmStore.Table> ts = new ArrayList<>(); ts.add(t); ts.addAll(s.tables()); state.set(new State(s.active(), List.copyOf(fz), List.copyOf(ts)));
            }
            nFlush.incrementAndGet(); maybeCompact();
        }
        void maybeCompact() {
            List<LsmStore.Table> snap = state.get().tables(); if (snap.size() <= 4) return;
            TreeMap<String, LsmStore.Entry> m = new TreeMap<>();
            for (int i = snap.size() - 1; i >= 0; i--) for (LsmStore.Entry e : snap.get(i).rows) m.put(e.key(), e);   // oldest first, so newer overwrite
            LsmStore.Table merged = new LsmStore.Table(ids.incrementAndGet(), new ArrayList<>(m.values()));
            synchronized (publish) { State s = state.get(); List<LsmStore.Table> ts = new ArrayList<>(s.tables()); ts.removeAll(snap); ts.add(merged); state.set(new State(s.active(), s.frozen(), List.copyOf(ts))); }
        }
        LsmStore.Table build(Map<String, String> mem) { List<LsmStore.Entry> rows = new ArrayList<>(); long seq = 0; for (var e : mem.entrySet()) rows.add(new LsmStore.Entry(e.getKey(), e.getValue(), ++seq)); return new LsmStore.Table(ids.incrementAndGet(), rows); }
    }
    static class BrokenLsm extends Lsm {                                        // swaps in an empty memtable first and adds the table later: a window where the data is nowhere
        @Override public void maybeFlush() {
            if (sinceFlush.get() < MEM_LIMIT) return;
            sinceFlush.set(0);
            ConcurrentSkipListMap<String, String> old;
            swap.writeLock().lock();
            try { synchronized (publish) { State s = state.get(); old = s.active(); state.set(new State(new ConcurrentSkipListMap<>(), s.frozen(), s.tables())); } }
            finally { swap.writeLock().unlock(); }
            LsmStore.Table t = build(old);
            synchronized (publish) { State s = state.get(); List<LsmStore.Table> ts = new ArrayList<>(); ts.add(t); ts.addAll(s.tables()); state.set(new State(s.active(), s.frozen(), List.copyOf(ts))); }
            nFlush.incrementAndGet(); maybeCompact();
        }
    }
    static class Coarse extends Lsm {                                           // one lock around everything: simple and correct, but readers wait for writers and flushes
        @Override public synchronized void put(String k, String v) { super.put(k, v); }
        @Override public synchronized String get(String k) { return super.get(k); }
        @Override public synchronized void maybeFlush() { super.maybeFlush(); }
    }

    static String run(String name, Kv kv) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS + READERS + 1); CountDownLatch go = new CountDownLatch(1); AtomicBoolean done = new AtomicBoolean();
        AtomicLong reads = new AtomicLong(), backwards = new AtomicLong(), vanished = new AtomicLong(); List<Future<?>> ws = new ArrayList<>(), rs = new ArrayList<>();
        for (int t = 0; t < WRITERS; t++) { final int me = t;
            ws.add(pool.submit(() -> { go.await(); for (int i = 1; i <= PUTS; i++) kv.put("k" + me + "-" + (i % KEYS_PER_WRITER), String.valueOf(i)); return null; })); }
        for (int t = 0; t < READERS; t++) { final int me = t;
            rs.add(pool.submit(() -> { go.await(); Random r = new Random(me); HashMap<String, Integer> seen = new HashMap<>(); long n = 0;
                while (!done.get()) {
                    String k = "k" + r.nextInt(WRITERS) + "-" + r.nextInt(KEYS_PER_WRITER); String v = kv.get(k); n++;
                    Integer before = seen.get(k);
                    if (v == null) { if (before != null) vanished.incrementAndGet(); continue; }   // seen once, gone now
                    int x = Integer.parseInt(v); if (before != null && x < before) backwards.incrementAndGet(); else seen.put(k, x);
                }
                reads.addAndGet(n); return null; })); }
        Future<?> fl = pool.submit(() -> { go.await(); while (!done.get()) { kv.maybeFlush(); Thread.onSpinWait(); } return null; });
        long t0 = System.nanoTime(); go.countDown(); for (Future<?> w : ws) w.get(); long ns = System.nanoTime() - t0; done.set(true);
        for (Future<?> r : rs) r.get(); fl.get(); pool.shutdown();
        boolean finalOk = true; for (int t = 0; t < WRITERS; t++) for (int j = 0; j < KEYS_PER_WRITER; j++) { int last = PUTS - Math.floorMod(PUTS - j, KEYS_PER_WRITER); finalOk &= String.valueOf(last).equals(kv.get("k" + t + "-" + j)); }
        double sec = ns / 1e9;
        return String.format("%-34s %,7.0f ms  puts %,10.0f/s  gets %,10.0f/s  flushes %3d  reads that went backwards %,6d  vanished %,6d  final values %s",
            name, ns / 1e6, WRITERS * PUTS / sec, reads.get() / sec, kv.flushes(), backwards.get(), vanished.get(), finalOk ? "all right" : "WRONG");
    }
    public static void main(String[] args) throws Exception {
        System.out.printf("%d writers x %,d puts over %,d keys each, %d readers checking every key only moves forward, a flush every %,d puts%n", WRITERS, PUTS, KEYS_PER_WRITER, READERS, MEM_LIMIT);
        System.out.println(run("frozen memtable + one state swap", new Lsm()));
        System.out.println(run("broken: empty memtable first", new BrokenLsm()));
        System.out.println(run("one lock around everything", new Coarse()));
    }
}
```

Real output (JDK 21):

```text
4 writers x 250,000 puts over 10,000 keys each, 4 readers checking every key only moves forward, a flush every 20,000 puts
frozen memtable + one state swap       656 ms  puts  1,525,392/s  gets  2,336,251/s  flushes  26  reads that went backwards      0  vanished      0  final values all right
broken: empty memtable first           497 ms  puts  2,011,452/s  gets  2,291,404/s  flushes  23  reads that went backwards 34,521  vanished     81  final values all right
one lock around everything           2,274 ms  puts    439,698/s  gets    541,034/s  flushes  49  reads that went backwards      0  vanished      0  final values all right
```

| Design | Puts/s | Gets/s | Reads that went backwards | Keys that vanished |
|---|---|---|---|---|
| frozen memtable + one atomic state swap | 1,333,610–1,681,106 | 1,943,102–2,735,658 | 0 in all 7 runs | 0 |
| broken: empty memtable first, table added later | 1,890,804–2,236,886 | 2,291,404–3,044,423 | 15,684–51,330 | 55–479 |
| one lock around everything | 439,698–586,687 | 505,640–613,871 | 0 | 0 |

- **The broken design has a window where data is nowhere:** the old memtable has left the state but its table hasn't arrived yet. A reader in that window falls through to older tables and sees an older value or none. Every run showed it, and the final values were still right, so a test that only checks the end state would pass.
- **The frozen memtable closes the window:** readers search active, then frozen, then tables, all from one `State` object they read once. The table replaces the frozen memtable in a single `AtomicReference.set`.
- **Writers share a read lock; the freeze takes the write lock** for a moment, so no put can land in a memtable that is already being turned into a table.
- **One big lock is correct but slow:** puts ran 2.5–3.5 times faster and gets 3.2–5.4 times faster with the lock-free design in the same run, because readers never wait for the table build.
- **Speed alone would have picked the bug:** in every run the broken design did more puts per second than the correct one (1,890,804–2,236,886 against 1,333,610–1,681,106). I haven't pinned down why the correct design was slower here, so I won't guess; the point is that only the readers' checks showed the broken one was wrong.
- **Flush counts differ** (21–33 for the correct design, 49 for one lock) because the background thread polls a put counter; with one lock, puts can't outrun it.

## 11. Extensibility: likely follow-ups
> **In one line:** what interviewers add next, and where it goes in this design.
>
> **Picture:** the extra drawers the office could add.

- **Durability:** append every put and delete to a write-ahead log before the memtable (Day 52); after a crash, replay the log into a new memtable; delete the log segment once its memtable is flushed.
- **More levels:** L1 → L2 → … each about 10x bigger; compaction picks one table and merges it with the overlapping tables one level down (leveled compaction, as I know RocksDB does). Tombstones may then only be dropped at the last level.
- **Tiered compaction** (as I know Cassandra's size-tiered): merge several similar-sized tables at once; less write amplification, more read amplification and space.
- **Snapshots and MVCC:** keep several versions per key and drop a version only when no snapshot older than the next version exists (Day 51).
- **Range deletes:** one "range tombstone" instead of a tombstone per key.
- **Block index and cache:** tables split into blocks with an index of first keys, so a read loads one block; a cache keeps hot blocks.
- **Compression and checksums per block** (Day 52's CRC idea).
- **Write stalls:** slow or stop writes when L0 has too many tables, so reads don't degrade without limit.

## 12. Common mistakes
> **In one line:** the slips that return wrong data or slow everything down.
>
> **Picture:** the warning list on the cabinet.

- Searching L0 oldest first, or tables before the memtable: stale reads.
- Dropping tombstones at flush or at a non-bottom level: deleted data comes back.
- Choosing the merged version by table order instead of sequence number.
- An exclusive range check: each table's last key disappears.
- Letting L1 tables overlap: the binary search finds the wrong table.
- An off-by-one when splitting compaction output: keys vanish at table boundaries.
- Publishing a flush in two steps: a window where recent writes are invisible.
- One lock around everything: correct, but reads wait for every flush.
- No write stall: L0 grows without limit and every read checks every table.

## 13. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Search order: memtable, L0 newest first, L1 by binary search.
- [ ] Sequence numbers decide the winner everywhere: get, scan, compaction.
- [ ] Tombstones: kept by flush, hide older versions, dropped only at the bottom.
- [ ] Range check inclusive at both ends; bloom filter never gives a false "no".
- [ ] L1 non-overlapping after every compaction; untouched tables reused.
- [ ] Split without losing boundary keys.
- [ ] Concurrency: frozen memtable stays readable; one atomic swap; no lost writes during the freeze.
- [ ] Amplification: write (flush + compaction rows ÷ user rows), read (tables checked), space (dead rows kept).

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **Why are LSM writes fast?** A write goes to memory (and a sequential log append); files are written later in big sorted batches, never updated in place.
2. **How does a read find the newest value?** Memtable, then L0 newest to oldest, then the one L1 table for the key; the first hit wins, and a tombstone means "deleted".
3. **How does a delete work with immutable files?** It writes a tombstone with a newer sequence number, which hides older versions until compaction removes both.
4. **When can a tombstone be dropped?** When it is merged into the bottom level, so no older version can exist below it (and, with snapshots, when no snapshot needs the older version).
5. **What does compaction do?** Merges tables, keeps the newest version per key, drops dead rows, and keeps lower levels non-overlapping, so reads check fewer tables.
6. **What are bloom filters for?** Skipping tables that can't hold a key: here 1,000 missing-key reads over 8 tables searched only 32 tables.
7. **What is write amplification?** Rows written to tables ÷ rows the user wrote; test 11's small run wrote 32 rows for 16 puts (2.00x). Real engines often see 10x or more with many levels, as I know it.
8. **LSM tree or B-tree?** LSM for heavy writes and cheap sequential I/O, at the cost of compaction work and reads that may check several tables; B-trees for read-heavy work with in-place updates, as I know them.
9. **What is L0 and why can it overlap?** Each flush writes one table covering whatever keys were in the memtable, so L0 tables overlap; compaction moves them into a level that doesn't.
10. **How do you flush without blocking readers?** Freeze the memtable, keep it readable, build the table outside locks, then swap the table in and the frozen memtable out in one atomic step.
11. **What happens if compaction falls behind?** L0 grows, reads check more tables, space grows; engines stall writes to let compaction catch up.
12. **How is the memtable made durable?** A write-ahead log, replayed on start-up; its segment is deleted after the memtable is flushed (Day 52).

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Deleted users reappeared after a compaction."** Tombstones were dropped at a level that wasn't the bottom, or before an older table holding the key was merged; only drop them at the bottom level.
2. **"Reads slowed down over the day, then recovered at night."** L0 piled up while compaction lagged behind writes; add compaction threads, write stalls, or a bigger memtable.
3. **"A key's value briefly showed an old value during heavy writes."** The flush published in two steps; keep the frozen memtable readable until its table is swapped in.
4. **"Disk usage is three times the data size."** Dead versions and tombstones waiting for compaction, plus overlapping tiers; compact more often or use leveled compaction.
5. **"Missing-key lookups are slow."** Bloom filters are missing, too small, or not loaded in memory; size them at about 10 bits per key.
6. **"Writes are fast but the SSD is wearing out quickly."** High write amplification from many levels; consider tiered compaction or bigger tables.
7. **"A scan returned a deleted key."** The scan ignored tombstones instead of letting them win the merge (`ScanResurrects`).

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Write: log + memtable; flush full memtables as immutable sorted tables.
- Read: memtable → L0 newest first → one L1 table; skip by range and bloom filter.
- Newest wins by sequence number; tombstones hide older versions.
- Drop tombstones only at the bottom level.
- Compaction keeps L1 non-overlapping and reuses untouched tables.
- Flush: freeze, build outside locks, one atomic swap.
