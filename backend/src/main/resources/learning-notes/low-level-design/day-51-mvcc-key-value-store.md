# Day 51: Design an MVCC Key-Value Store with Snapshot Transactions (versions instead of locks for readers: each transaction reads one moment in time, buffers its writes, and commits all or nothing with first-committer-wins conflict checks; deletes as tombstones, garbage collection that never takes a version an open reader needs, write skew shown honestly, a model on 2,000 random scripts, 8 mutants, and 8 threads moving money while a reader sums every account)

**Goal:** design the classes behind "transactions where readers never block writers": the core of PostgreSQL, MySQL InnoDB, Oracle, CockroachDB and many in-memory stores, as I know them. Interviewers ask it as "design a key-value store with transactions", "implement snapshot isolation", "how does MVCC work?", or "add begin/commit/rollback to your KV store". The questions that sink candidates: **what a transaction sees** (its snapshot, plus its own writes), **when two transactions clash** (both wrote the same key since the snapshot), **how a delete works** (a version that says "gone"), **when old versions can go** (when no open snapshot can see them), and **what snapshot isolation still allows** (write skew).

**Run:** `java MvccStore.java` on JDK 21 (about 1 s). The race needs both files: `javac MvccStore.java MvccRace.java && java MvccRace` (about 2 s; its numbers change every run). **Practice set:** [Day 51 practice problems](day-51-practice-problems.md). Related: low-level design [Day 20 KV store with TTL](day-20-kv-store-with-ttl.md), [Day 24 text editor undo/redo](day-24-text-editor-undo-redo.md), [Day 46 idempotency keys](day-46-idempotency-keys.md), [Day 50 lease lock with fencing tokens](day-50-lease-lock-with-fencing-tokens.md); system design [Day 50 flash sale](../system-design/day-50-flash-sale.md) (compare-and-set on stock: the same idea for one key).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `MvccStore` was run 6 more times with identical output (md5 `22fca930…` each time: 12/12 tests passed, all 8 mutants killed). It has no threads or clocks and uses fixed seeds, so it's deterministic. `MvccRace` uses real threads on a box with 8 CPUs that other programs may share; its ranges come from 7 runs (6 before the build plus the one pasted). The store is in one process with one lock around its state; real databases use finer locking, write-ahead logs and disk pages, which are "as I know them", not run.

**Three things learned while building it:**
- **Snapshots make a reader's view consistent for free.** While 8 threads moved money between 10 accounts, a reader summed all 10 balances in one transaction 14,727–25,448 times per run and got exactly 10,000 every time. Reading the latest value of each key instead (no snapshot) gave a wrong sum in 41.7–66.8% of the reader's sums, although the money itself stayed right.
- **Without the conflict check, money appears and disappears.** Dropping the first-committer-wins check made every commit succeed, and after 160,000 transfers the total was 10,639–19,248 instead of 10,000: two transfers read the same balance and the second overwrote the first. With the check, 59,202–73,881 commits per run hit a conflict and were retried, and the total was 10,000 in all 7 runs.
- **My first random-script generator was too random to test deletes.** It mixed single operations at random, so most transactions never committed; one mutant (a delete that lets the older value show through) failed **0** of 2,000 random scripts, because only 13 scripts committed a delete over a value and none read that key afterwards. The hand-written test caught it, but I rewrote the generator to produce whole transactions (begin, 1–4 operations, commit or abort) interleaved across three lanes. Every mutant then failed 241–1,725 of 2,000 random scripts on its own. The design itself needed no fix.

---

## 1. Words you need today
> **In one line:** keep every version of a value, and let each transaction read the versions that existed when it began.
>
> **Picture:** a shared document with full version history. When you open it you get a frozen copy of "the version at 10:02"; your edits are drafts until you publish; if someone published a change to the same paragraph after 10:02, your publish is refused.

| Word | Meaning |
|---|---|
| Transaction | a group of reads and writes that commits all together or not at all |
| MVCC (multi-version concurrency control) | keep several versions of each value so readers see an old one while writers add a new one |
| Version | (commit timestamp, value); a delete is a version with no value |
| Commit timestamp | a number that goes up by one per committed transaction that wrote something |
| Snapshot | the commit timestamp a transaction started at; it sees versions with timestamp ≤ snapshot |
| Snapshot isolation (SI) | every transaction reads its snapshot and commits only if nobody else committed a write to the same keys after that snapshot |
| Write set | the keys a transaction wrote (buffered until commit) |
| First committer wins | of two transactions writing the same key, the first to commit succeeds; the other gets a conflict |
| Tombstone | a version that says "deleted" |
| Garbage collection (GC) / vacuum | removing versions no open snapshot can read |
| GC horizon | the oldest open snapshot (or the latest commit if none is open) |
| Lost update | two transactions read the same value and both write, so one write is lost |
| Write skew | two transactions read overlapping data, write different keys, and together break a rule neither broke alone |

## 2. Requirements
> **In one line:** consistent reads without blocking, atomic commits, no lost updates, bounded memory.
>
> **Picture:** the document's promises: your copy never changes under you, a publish is all or nothing, and old history is trimmed when nobody has it open.

**Functional:**
- `begin()` returns a transaction; `get`, `put`, `delete` inside it; `commit()` returns the commit timestamp or throws a conflict; `abort()` throws the writes away.
- A transaction sees its snapshot plus its own writes; nobody else sees its writes before commit.
- `gc()` frees versions no open snapshot can read; `versions(key)` for checking.

**Non-functional:**
- Readers never wait for writers and never fail (a read-only transaction always commits).
- No lost updates: a write to a key someone else committed after my snapshot is refused.
- Correct under many threads; memory doesn't grow without bound when GC runs.

**Out of scope:** durability (a write-ahead log), range scans and phantoms, serializable isolation (mentioned in section 11).

## 3. Entities and responsibilities
> **In one line:** a store of version lists, a transaction with a snapshot and a write buffer, and a version record.
>
> **Picture:** the archive room, the frozen copy you are reading, and your draft folder.

| Class | Responsibility |
|---|---|
| `Version(ts, value)` | one committed value of a key; `value == null` is a tombstone |
| `Store` | key → versions (oldest first), the commit clock, open snapshots; reads at a snapshot, commits, GC |
| `Tx` | snapshot number, a write buffer (`LinkedHashMap`, so conflicts are reported in write order), open/finished; one thread uses it |
| `Conflict` | thrown by commit with the first clashing key |

## 4. The flow of `commit`
> **In one line:** check every written key, then apply all writes with one new timestamp, then close the transaction.
>
> **Picture:** before publishing, check that nobody changed any paragraph you edited since you opened the document; then publish all your edits as one new version.

1. A finished transaction is refused (`IllegalStateException`).
2. No writes: nothing to check or apply; return −1 (printed `c-`).
3. For each key in the write set: if its newest version's timestamp is greater than my snapshot, throw `Conflict(key)` and write nothing.
4. Otherwise take `ts = ++clock` and append `Version(ts, value)` to each key.
5. Always (commit, conflict or no writes): mark finished and remove my snapshot from the open set, so GC can move on.

## 5. APIs
> **In one line:** a small, familiar transaction interface.
>
> **Picture:** the buttons on the document: open, edit, delete, publish, discard.

```java
Tx t = store.begin();             // snapshot = the latest commit timestamp
String v = t.get("acct1");        // own write, else the newest version <= snapshot, else null
t.put("acct1", "70");             // buffered; null values refused (use delete)
t.delete("acct2");                // buffered tombstone
long ts = t.commit();             // new timestamp, -1 if read-only, or throws Conflict("conflict:acct1")
t.abort();                        // discard; the snapshot stops holding GC back
int freed = store.gc();           // versions removed
```

## 6. The key design decisions
> **In one line:** versions, snapshots, buffered writes, a check at commit, and GC tied to open snapshots.
>
> **Picture:** the five rules pinned in the archive room.

| Decision | Why | Alternative |
|---|---|---|
| Keep versions per key, oldest first | a reader at an old snapshot still finds its value; a new write never touches old ones | update in place + locks (readers wait for writers) |
| Snapshot = last commit timestamp at begin | one number decides visibility: `ts <= snapshot` | reading the newest value (sees half of others' work, as the demo shows) |
| Buffer writes in the transaction | nobody sees them before commit; abort is free | write-in-place with undo logs (how some databases do it, as I know them) |
| Check write-write conflicts at commit (optimistic) | no locks while working; only clashing writers retry | lock each key on first write (pessimistic; waits instead of retries) |
| One timestamp per commit, all keys at once | a later snapshot sees all of a transaction or none of it | a timestamp per key (no atomic view) |
| A delete is a tombstone | an older snapshot still sees the value; a newer one sees "gone" | removing the versions (breaks older readers) |
| GC up to the oldest open snapshot | never frees a version someone can still read | GC by age (breaks long readers) or never (memory grows) |
| Every transaction ends by commit or abort, and both release the snapshot | a forgotten transaction would pin GC forever | timeouts that abort idle transactions (a real system needs these too) |

## 7. The full program
> **In one line:** the store, the transaction, 8 mutants, a scripted runner, an independent model, 12 tests and a demo.
>
> **Picture:** the whole archive room on one page.

```java
import java.util.*;
import java.util.function.*;

public class MvccStore {
    record Version(long ts, String value) {}                                     // value null = a delete (a tombstone)
    static final class Conflict extends RuntimeException { final String key; Conflict(String k) { super("conflict:" + k); key = k; } }

    static class Store {
        protected final Map<String, List<Version>> data = new HashMap<>();      // key -> versions, oldest first
        protected long clock = 0;                                               // the last commit timestamp
        protected final TreeMap<Long, Integer> active = new TreeMap<>();        // snapshot -> number of open transactions on it
        public synchronized Tx begin() { active.merge(clock, 1, Integer::sum); return new Tx(this, clock); }
        synchronized String readAt(String key, long snap) {                    // the newest version committed at or before the snapshot
            List<Version> vs = data.getOrDefault(key, List.of());
            for (int i = vs.size() - 1; i >= 0; i--) {
                Version v = vs.get(i);
                if (!visible(v, snap)) continue;
                if (v.value() == null) { if (tombstoneHides()) return null; continue; }
                return v.value();
            }
            return null;
        }
        synchronized long commit(Tx t) {                                        // -1 for a read-only transaction
            t.ensureOpen();
            try { return t.writes.isEmpty() ? -1 : doCommit(t); } finally { finish(t, true); }
        }
        protected long doCommit(Tx t) {                                         // check every key first, then apply all: all or nothing
            for (String k : t.writes.keySet()) if (conflicts(latestTs(k), t.snap)) throw new Conflict(k);
            long ts = ++clock;
            for (var e : t.writes.entrySet()) data.computeIfAbsent(e.getKey(), x -> new ArrayList<>()).add(new Version(ts, e.getValue()));
            return ts;
        }
        synchronized void abort(Tx t) { t.ensureOpen(); finish(t, unregisterOnAbort()); }
        protected void finish(Tx t, boolean unregister) {
            t.done = true;
            if (unregister) active.computeIfPresent(t.snap, (s, n) -> n == 1 ? null : n - 1);
        }
        protected long latestTs(String k) { List<Version> vs = data.get(k); return vs == null || vs.isEmpty() ? 0 : vs.get(vs.size() - 1).ts(); }
        public synchronized int gc() {                                          // drop versions no open snapshot can ever read
            long h = gcHorizon(); int removed = 0;
            for (Iterator<List<Version>> it = data.values().iterator(); it.hasNext(); ) {
                List<Version> vs = it.next(); int base = -1;
                for (int i = 0; i < vs.size(); i++) if (vs.get(i).ts() <= h) base = i;   // the newest version the oldest snapshot sees
                if (base < 0) continue;
                int drop = vs.get(base).value() == null ? base + 1 : base;      // a tombstone at the base reads the same as nothing
                vs.subList(0, drop).clear(); removed += drop;
                if (vs.isEmpty()) it.remove();
            }
            return removed;
        }
        public synchronized int versions(String key) { return data.getOrDefault(key, List.of()).size(); }
        // ---- the steps that the mutants below override
        protected boolean visible(Version v, long snap) { return v.ts() <= snap; }
        protected boolean conflicts(long latestTs, long snap) { return latestTs > snap; }   // someone committed this key after my snapshot
        protected boolean seeOwnWrites() { return true; }
        protected boolean tombstoneHides() { return true; }
        protected boolean unregisterOnAbort() { return true; }
        protected long gcHorizon() { return active.isEmpty() ? clock : active.firstKey(); }
    }

    static final class Tx {                                                     // one transaction, used by one thread
        final Store store; final long snap; boolean done;
        final Map<String, String> writes = new LinkedHashMap<>();               // buffered until commit; null = delete
        Tx(Store s, long snap) { store = s; this.snap = snap; }
        void ensureOpen() { if (done) throw new IllegalStateException("transaction is finished"); }
        public String get(String key) {
            ensureOpen(); checkKey(key);
            if (store.seeOwnWrites() && writes.containsKey(key)) return writes.get(key);
            return store.readAt(key, snap);
        }
        public void put(String key, String value) {
            ensureOpen(); checkKey(key);
            if (value == null) throw new IllegalArgumentException("value must not be null; use delete");
            writes.put(key, value);
        }
        public void delete(String key) { ensureOpen(); checkKey(key); writes.put(key, null); }
        public long commit() { return store.commit(this); }
        public void abort() { store.abort(this); }
        static void checkKey(String k) { if (k == null || k.isBlank()) throw new IllegalArgumentException("key must not be blank"); }
    }

    // ---- mutants: each breaks one rule
    static class SeesFuture extends Store { protected boolean visible(Version v, long snap) { return true; } }
    static class NoOwnWrites extends Store { protected boolean seeOwnWrites() { return false; } }
    static class NoConflictCheck extends Store { protected boolean conflicts(long l, long s) { return false; } }
    static class ConflictInclusive extends Store { protected boolean conflicts(long l, long s) { return l >= s && l > 0; } }
    static class PartialCommit extends Store {                                  // applies each key as it checks it
        protected long doCommit(Tx t) {
            long ts = clock + 1;
            for (var e : t.writes.entrySet()) {
                if (conflicts(latestTs(e.getKey()), t.snap)) { clock = ts; throw new Conflict(e.getKey()); }
                data.computeIfAbsent(e.getKey(), x -> new ArrayList<>()).add(new Version(ts, e.getValue()));
            }
            return clock = ts;
        }
    }
    static class GcIgnoresSnapshots extends Store { protected long gcHorizon() { return clock; } }
    static class AbortLeaksSnapshot extends Store { protected boolean unregisterOnAbort() { return false; } }
    static class TombstoneResurrects extends Store { protected boolean tombstoneHides() { return false; } }
    static final Supplier<Store> REAL = Store::new;

    // ---- a scripted run, ops separated by ";": "B t" begin, "R t k" read, "W t k v" write, "D t k" delete,
    //      "C t" commit, "A t" abort, "G" garbage-collect, "V k" stored versions of k
    static String script(Supplier<Store> f, String ops) {
        Store s = f.get(); Map<String, Tx> txs = new HashMap<>(); StringJoiner out = new StringJoiner(" ");
        for (String op : ops.split(";")) {
            String[] p = op.trim().split(" ");
            try {
                switch (p[0]) {
                    case "G" -> out.add("gc" + s.gc());
                    case "V" -> out.add(p[1] + ":" + s.versions(p[1]));
                    case "B" -> { Tx old = txs.get(p[1]); if (old != null && !old.done) { out.add("ERR " + p[1] + " is open"); continue; }
                                  Tx t = s.begin(); txs.put(p[1], t); out.add(p[1] + "@" + t.snap); }
                    default -> {
                        Tx t = txs.get(p[1]); if (t == null) { out.add("ERR no " + p[1]); continue; }
                        switch (p[0]) {
                            case "R" -> { String v = t.get(p[2]); out.add(v == null ? "-" : v); }
                            case "W" -> { t.put(p[2], p[3]); out.add("ok"); }
                            case "D" -> { t.delete(p[2]); out.add("ok"); }
                            case "C" -> { long ts = t.commit(); out.add(ts < 0 ? "c-" : "c" + ts); }
                            default -> { t.abort(); out.add("aborted"); }
                        }
                    }
                }
            } catch (Conflict c) { out.add(c.getMessage()); }
              catch (IllegalArgumentException | IllegalStateException e) { out.add("ERR " + e.getMessage()); }
        }
        return out.toString();
    }

    // the model: no version lists; a log of every committed transaction, read by scanning it, and a set of versions GC dropped
    @SuppressWarnings("unchecked")
    static String model(String ops) {
        List<Object[]> log = new ArrayList<>();                                 // {ts, Map writes}
        Map<String, Object[]> txs = new HashMap<>();                            // name -> {snap, Map writes, open?}
        Set<String> dropped = new HashSet<>(); long clock = 0; List<String> out = new ArrayList<>();
        for (String op : ops.split(";")) {
            String[] p = op.trim().split(" ");
            if (p[0].equals("G")) {
                long h = clock; for (Object[] t : txs.values()) if ((boolean) t[2]) h = Math.min(h, (long) t[0]);
                Set<String> keys = new TreeSet<>(); for (Object[] e : log) keys.addAll(((Map<String, String>) e[1]).keySet());
                int n = 0;
                for (String k : keys) {
                    long newest = -1; String nv = null;
                    for (Object[] e : log) { Map<String, String> w = (Map<String, String>) e[1]; if (w.containsKey(k) && (long) e[0] <= h) { newest = (long) e[0]; nv = w.get(k); } }
                    for (Object[] e : log) { Map<String, String> w = (Map<String, String>) e[1]; long ts = (long) e[0];
                        if (w.containsKey(k) && (ts < newest || (ts == newest && nv == null)) && dropped.add(k + "@" + ts)) n++; }
                }
                out.add("gc" + n); continue;
            }
            if (p[0].equals("V")) { int n = 0; for (Object[] e : log) if (((Map<String, String>) e[1]).containsKey(p[1]) && !dropped.contains(p[1] + "@" + e[0])) n++; out.add(p[1] + ":" + n); continue; }
            Object[] t = txs.get(p[1]);
            if (p[0].equals("B")) {
                if (t != null && (boolean) t[2]) { out.add("ERR " + p[1] + " is open"); continue; }
                txs.put(p[1], new Object[]{clock, new LinkedHashMap<String, String>(), true}); out.add(p[1] + "@" + clock); continue;
            }
            if (t == null) { out.add("ERR no " + p[1]); continue; }
            if (!(boolean) t[2]) { out.add("ERR transaction is finished"); continue; }
            Map<String, String> w = (Map<String, String>) t[1]; long snap = (long) t[0];
            switch (p[0]) {
                case "R" -> {
                    if (w.containsKey(p[2])) { out.add(w.get(p[2]) == null ? "-" : w.get(p[2])); break; }
                    String v = null; for (Object[] e : log) { Map<String, String> m = (Map<String, String>) e[1]; if ((long) e[0] <= snap && m.containsKey(p[2])) v = m.get(p[2]); }
                    out.add(v == null ? "-" : v);
                }
                case "W" -> { w.put(p[2], p[3]); out.add("ok"); }
                case "D" -> { w.put(p[2], null); out.add("ok"); }
                case "A" -> { t[2] = false; out.add("aborted"); }
                default -> {
                    t[2] = false;
                    if (w.isEmpty()) { out.add("c-"); break; }
                    String bad = null;
                    for (String k : w.keySet()) { for (Object[] e : log) if ((long) e[0] > snap && ((Map<String, String>) e[1]).containsKey(k)) { bad = k; break; } if (bad != null) break; }
                    if (bad != null) { out.add("conflict:" + bad); break; }
                    log.add(new Object[]{++clock, new LinkedHashMap<>(w)}); out.add("c" + clock);
                }
            }
        }
        return String.join(" ", out);
    }
    static String randomOps(Random r) {                                     // 3 lanes of whole transactions, interleaved at random
        String[] tx = {"p", "q", "r"}, keys = {"x", "y", "z"}; List<Deque<String>> lanes = new ArrayList<>();
        for (String t : tx) {
            Deque<String> d = new ArrayDeque<>();
            for (int b = 0, blocks = 1 + r.nextInt(4); b < blocks; b++) {
                d.add("B " + t);
                for (int i = 0, n = 1 + r.nextInt(4); i < n; i++) {
                    String k = keys[r.nextInt(r.nextInt(3) == 0 ? 3 : 2)];
                    d.add(switch (r.nextInt(7)) { case 0, 1, 2 -> "R " + t + " " + k; case 3, 4 -> "W " + t + " " + k + " v" + r.nextInt(10); default -> "D " + t + " " + k; });
                }
                d.add(r.nextInt(5) == 0 ? "A " + t : "C " + t);
            }
            lanes.add(d);
        }
        List<String> ops = new ArrayList<>();
        while (lanes.stream().anyMatch(d -> !d.isEmpty())) {
            Deque<String> d = lanes.get(r.nextInt(3)); if (!d.isEmpty()) ops.add(d.poll());
            int e = r.nextInt(14); if (e == 0) ops.add("G"); else if (e == 1) ops.add("V " + keys[r.nextInt(3)]);
        }
        switch (r.nextInt(6)) { case 0 -> ops.add("R p x"); case 1 -> ops.add("B q"); case 2 -> ops.add("C z"); default -> {} }   // finished, reopened, unknown
        return String.join(";", ops);
    }
    static boolean randomRun(Supplier<Store> f, long seed) {
        String ops = randomOps(new Random(seed)); String got;
        try { got = script(f, ops); } catch (Throwable t) { got = "THREW " + t; }
        return got.equals(model(ops));
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static boolean suite(Supplier<Store> f, boolean loud) {
        quiet = !loud; int f0 = failed;
        check("a transaction reads its snapshot, not later commits (repeatable read)", script(f, "B a;W a x 1;C a;B r;R r x;B b;W b x 2;C b;R r x;B s;R s x").equals("a@0 ok c1 r@1 1 b@1 ok c2 1 s@2 2"));
        check("own writes are visible inside, invisible to others until commit", script(f, "B a;W a x 1;R a x;B b;R b x;C a;R b x;B c;R c x").equals("a@0 ok 1 b@0 - c1 - c@1 1"));
        check("first committer wins: the second writer of x gets a conflict and writes nothing", script(f, "B a;B b;W a x 1;W b x 2;W b y 2;C a;C b;B c;R c x;R c y").equals("a@0 b@0 ok ok ok c1 conflict:x c@1 1 -"));
        check("different keys never conflict; a later snapshot sees both", script(f, "B a;B b;W a x 1;W b y 2;C a;C b;B c;R c x;R c y").equals("a@0 b@0 ok ok c1 c2 c@2 1 2"));
        check("a transaction that began after a commit may overwrite it", script(f, "B a;W a x 1;C a;B b;W b x 2;C b;B c;W c x 3;C c").equals("a@0 ok c1 b@1 ok c2 c@2 ok c3"));
        check("a delete hides the key from later snapshots; an older snapshot still sees it", script(f, "B a;W a x 1;C a;B old;B d;D d x;C d;R old x;B n;R n x;W n x 2;C n").equals("a@0 ok c1 old@1 d@1 ok c2 1 n@2 - ok c3"));
        check("commit is all or nothing: a conflict on y leaves x untouched", script(f, "B a;B b;W b y 9;C b;W a x 1;W a y 1;C a;B c;R c x;R c y").equals("a@0 b@0 ok c1 ok ok conflict:y c@1 - 9"));
        check("GC keeps what an open snapshot needs, and frees it once that snapshot ends", script(f, "B a;W a x 1;C a;B r;B b;W b x 2;C b;B c;W c x 3;C c;G;R r x;V x;C r;G;V x").equals("a@0 ok c1 r@1 b@1 ok c2 c@2 ok c3 gc0 1 x:3 c- gc2 x:1"));
        check("an aborted transaction doesn't hold GC back, and GC drops a final delete entirely", script(f, "B a;W a x 1;C a;B r;A r;B d;D d x;C d;G;V x;B n;R n x").equals("a@0 ok c1 r@1 aborted d@1 ok c2 gc2 x:0 n@2 -"));
        check("write skew is allowed (both doctors go off call); writing the key you read stops it",
            script(f, "B s;W s ann on;W s bob on;C s;B a;B b;R a bob;R b ann;W a ann off;W b bob off;C a;C b;B q;R q ann;R q bob").equals("s@0 ok ok c1 a@1 b@1 on on ok ok c2 c3 q@3 off off")
            && script(f, "B s;W s ann on;W s bob on;C s;B a;B b;R a bob;R b ann;W a ann off;W a bob on;W b bob off;W b ann on;C a;C b").equals("s@0 ok ok c1 a@1 b@1 on on ok ok ok ok c2 conflict:bob"));
        check("finished transactions, open names, unknown names and bad input are refused",
            script(f, "B a;C a;R a x;B b;B b;R z x;A b;A b").equals("a@0 c- ERR transaction is finished b@0 ERR b is open ERR no z aborted ERR transaction is finished")
            && throwsIae(() -> f.get().begin().put("x", null)) && throwsIae(() -> f.get().begin().get(" ")));
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("2,000 random scripts (3 transactions, 3 keys, reads, writes, deletes, commits, aborts, GC) match the model", ok); }
        quiet = false; return failed == f0;
    }
    static boolean throwsIae(Runnable r) { try { r.run(); return false; } catch (IllegalArgumentException e) { return true; } }

    public static void main(String[] args) {
        System.out.println("demo: a report reads two accounts while a transfer of 30 commits between its two reads");
        String story = "B s;W s a 100;W s b 100;C s;B rep;R rep a;B t;W t a 70;W t b 130;C t;R rep b;C rep;B after;R after a;R after b";
        System.out.println("  snapshot reads:      " + script(REAL, story));
        System.out.println("  latest-value reads:  " + script(SeesFuture::new, story));
        System.out.println("tests on the real design:");
        boolean ok = suite(REAL, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Supplier<Store>> muts = new LinkedHashMap<>();
        muts.put("SeesFuture", SeesFuture::new); muts.put("NoOwnWrites", NoOwnWrites::new); muts.put("NoConflictCheck", NoConflictCheck::new);
        muts.put("ConflictInclusive", ConflictInclusive::new); muts.put("PartialCommit", PartialCommit::new); muts.put("GcIgnoresSnapshots", GcIgnoresSnapshots::new);
        muts.put("AbortLeaksSnapshot", AbortLeaksSnapshot::new); muts.put("TombstoneResurrects", TombstoneResurrects::new);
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
demo: a report reads two accounts while a transfer of 30 commits between its two reads
  snapshot reads:      s@0 ok ok c1 rep@1 100 t@1 ok ok c2 100 c- after@2 70 130
  latest-value reads:  s@0 ok ok c1 rep@1 100 t@1 ok ok c2 130 c- after@2 70 130
tests on the real design:
  PASS a transaction reads its snapshot, not later commits (repeatable read)
  PASS own writes are visible inside, invisible to others until commit
  PASS first committer wins: the second writer of x gets a conflict and writes nothing
  PASS different keys never conflict; a later snapshot sees both
  PASS a transaction that began after a commit may overwrite it
  PASS a delete hides the key from later snapshots; an older snapshot still sees it
  PASS commit is all or nothing: a conflict on y leaves x untouched
  PASS GC keeps what an open snapshot needs, and frees it once that snapshot ends
  PASS an aborted transaction doesn't hold GC back, and GC drops a final delete entirely
  PASS write skew is allowed (both doctors go off call); writing the key you read stops it
  PASS finished transactions, open names, unknown names and bad input are refused
  PASS 2,000 random scripts (3 transactions, 3 keys, reads, writes, deletes, commits, aborts, GC) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  SeesFuture: killed (5 failing tests)
  NoOwnWrites: killed (2 failing tests)
  NoConflictCheck: killed (4 failing tests)
  ConflictInclusive: killed (7 failing tests)
  PartialCommit: killed (3 failing tests)
  GcIgnoresSnapshots: killed (2 failing tests)
  AbortLeaksSnapshot: killed (2 failing tests)
  TombstoneResurrects: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  SeesFuture           fails 595 of 2,000 random runs
  NoOwnWrites          fails 1,268 of 2,000 random runs
  NoConflictCheck      fails 1,725 of 2,000 random runs
  ConflictInclusive    fails 1,541 of 2,000 random runs
  PartialCommit        fails 1,672 of 2,000 random runs
  GcIgnoresSnapshots   fails 1,091 of 2,000 random runs
  AbortLeaksSnapshot   fails 1,038 of 2,000 random runs
  TombstoneResurrects  fails 241 of 2,000 random runs
  real design          fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts behind the program, and what they cost.
>
> **Picture:** the tools in the archive room's drawer.

| Built-in | What it does | Used for |
|---|---|---|
| `record Version(long ts, String value)` | an immutable pair with equals and toString | one committed version |
| `HashMap<String, List<Version>>` | key → `ArrayList` of versions; appends are amortised O(1) | the version store |
| `List.subList(0, n).clear()` | removes the first n elements in one call (shifts the rest once) | GC trimming old versions |
| `TreeMap<Long, Integer>` with `merge` / `computeIfPresent` | sorted keys; `firstKey()` is the smallest; returning `null` removes the entry | counting open transactions per snapshot; the GC horizon |
| `LinkedHashMap` | a map that keeps insertion order | the write buffer (conflicts reported in write order) |
| `synchronized` methods | one thread inside the store at a time | atomic commit and consistent reads |
| `RuntimeException` subclass | an unchecked exception with a field | `Conflict(key)` |
| `ExecutorService`, `CountDownLatch`, `AtomicLong`, `AtomicBoolean` | a thread pool, a start gate, lock-free counters, a stop flag | the race |

## 9. Dry run of the demo and two tests
> **In one line:** follow the timestamps.
>
> **Picture:** the version history panel, line by line.

**Demo (snapshot reads):** `s` writes a=100, b=100 and commits at ts 1. The report `rep` begins at snapshot 1 and reads a = 100. Transfer `t` begins at snapshot 1, writes a=70, b=130 and commits at ts 2. `rep` reads b: the newest version ≤ 1 is 100, so the report sums 200, the right total. With latest-value reads it reads b = 130 and reports 230: 30 that never existed. A later transaction (`after@2`) sees 70 and 130.

**Test "commit is all or nothing":**

| Step | Event | Store | Output |
|---|---|---|---|
| 1 | `B a`, `B b` | clock 0 | `a@0 b@0` |
| 2 | b writes y=9, commits | y: [(1, 9)] | `ok c1` |
| 3 | a writes x=1, y=1, commits | check x: newest 0 ≤ 0, fine; check y: newest 1 > 0, conflict | `ok ok conflict:y` |
| 4 | `B c` reads x, y | x never written | `c@1 - 9` |

The check runs over all keys before anything is applied, so x stays empty. The `PartialCommit` mutant applies x before it reaches y and leaves x = 1 behind.

**Test "GC keeps what an open snapshot needs":** x gets versions at ts 1, 2, 3; a reader `r` is open at snapshot 1. GC's horizon is 1: the base version (ts 1) is the newest ≤ 1, and nothing is older, so it frees 0 and `r` still reads 1. After `r` commits, the horizon is 3: ts 1 and 2 go (`gc2`) and one version is left.

## 10. Concurrency: snapshots, conflicts and lost updates
> **In one line:** eight threads move money and retry on conflict; a ninth reads everything at once; two broken stores show what each rule buys.
>
> **Picture:** eight cashiers moving cash between ten tills while an auditor counts every till from one photo.

`MvccRace` runs 8 writer threads, each doing 20,000 transfers of 1–50 between two of 10 accounts (skipped if the balance is too low), retrying the same transfer after a conflict and calling `gc()` every 2,000. A reader thread keeps summing all 10 accounts in one transaction until the writers finish. Ranges over 7 runs:

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

public class MvccRace {                                                         // needs MvccStore.java compiled alongside
    static final int ACCOUNTS = 10, START = 1_000, WRITERS = 8, PER_WRITER = 20_000;
    static String run(String name, Supplier<MvccStore.Store> f) throws Exception {
        MvccStore.Store s = f.get();
        MvccStore.Tx init = s.begin(); for (int i = 0; i < ACCOUNTS; i++) init.put("acct" + i, String.valueOf(START)); init.commit();
        AtomicLong conflicts = new AtomicLong(), reads = new AtomicLong(), wrongSums = new AtomicLong(); AtomicBoolean writing = new AtomicBoolean(true);
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS + 1); CountDownLatch go = new CountDownLatch(1); List<Future<?>> fs = new ArrayList<>();
        long t0 = System.nanoTime();
        for (int w = 0; w < WRITERS; w++) {
            final int seed = w;
            fs.add(pool.submit(() -> {
                Random r = new Random(seed); go.await();
                for (int done = 0; done < PER_WRITER; ) {
                    int a = r.nextInt(ACCOUNTS), b = (a + 1 + r.nextInt(ACCOUNTS - 1)) % ACCOUNTS, amt = 1 + r.nextInt(50);
                    while (true) {                                              // retry the same transfer until it commits
                        MvccStore.Tx t = s.begin();
                        int x = Integer.parseInt(t.get("acct" + a)), y = Integer.parseInt(t.get("acct" + b));
                        if (x >= amt) { t.put("acct" + a, String.valueOf(x - amt)); t.put("acct" + b, String.valueOf(y + amt)); }
                        try { t.commit(); break; } catch (MvccStore.Conflict c) { conflicts.incrementAndGet(); }
                    }
                    if (++done % 2_000 == 0) s.gc();
                }
                return null;
            }));
        }
        Future<?> reader = pool.submit(() -> {
            go.await();
            while (writing.get()) {                                             // one snapshot: all ten balances as of one moment
                MvccStore.Tx t = s.begin(); long sum = 0;
                for (int i = 0; i < ACCOUNTS; i++) sum += Integer.parseInt(t.get("acct" + i));
                t.commit(); reads.incrementAndGet(); if (sum != (long) ACCOUNTS * START) wrongSums.incrementAndGet();
            }
            return null;
        });
        go.countDown(); for (Future<?> x : fs) x.get(); writing.set(false); reader.get(); pool.shutdown();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        MvccStore.Tx end = s.begin(); long total = 0; for (int i = 0; i < ACCOUNTS; i++) total += Integer.parseInt(end.get("acct" + i)); end.commit();
        s.gc(); int left = 0; for (int i = 0; i < ACCOUNTS; i++) left += s.versions("acct" + i);
        return String.format("%-28s: total %,7d (should be %,d) after %,d transfers, %,7d conflicts retried; reader: %,6d snapshots, %,6d with the wrong sum; versions after GC %d; %,5d ms",
            name, total, ACCOUNTS * START, WRITERS * PER_WRITER, conflicts.get(), reads.get(), wrongSums.get(), left, ms);
    }
    public static void main(String[] args) throws Exception {
        System.out.printf("%d writer threads move money between %d accounts (%,d transfers each) while a reader sums all %d in one transaction%n", WRITERS, ACCOUNTS, PER_WRITER, ACCOUNTS);
        System.out.println(run("real (snapshots + conflicts)", MvccStore.Store::new));
        System.out.println(run("no conflict check", MvccStore.NoConflictCheck::new));
        System.out.println(run("reads see the latest value", MvccStore.SeesFuture::new));
    }
}
```

Real output (JDK 21):

```text
8 writer threads move money between 10 accounts (20,000 transfers each) while a reader sums all 10 in one transaction
real (snapshots + conflicts): total  10,000 (should be 10,000) after 160,000 transfers,  71,029 conflicts retried; reader: 25,448 snapshots,      0 with the wrong sum; versions after GC 10; 1,204 ms
no conflict check           : total  13,367 (should be 10,000) after 160,000 transfers,       0 conflicts retried; reader:  7,135 snapshots,  7,127 with the wrong sum; versions after GC 10;   512 ms
reads see the latest value  : total  10,000 (should be 10,000) after 160,000 transfers,  54,615 conflicts retried; reader: 10,137 snapshots,  5,737 with the wrong sum; versions after GC 10;   693 ms
```

| 8 writers, 160,000 transfers | Final total | Conflicts retried | Reader sums that were wrong | Time |
|---|---|---|---|---|
| real (snapshots + conflict check) | 10,000 in all 7 | 59,202–73,881 | 0 of 14,727–25,448 | 707–1,204 ms |
| no conflict check | 10,639–19,248 | 0 | 99.9–100.0% (the money itself was wrong) | 395–579 ms |
| reads see the latest value | 10,000 in all 7 | 51,173–65,376 | 41.7–66.8% | 477–693 ms |

- **The conflict check prevents lost updates.** Without it two transfers read the same balance and the later commit overwrites the earlier, so money is created or destroyed; the totals drifted to 10,639–19,248 in the 7 runs (all up; a trial run before them ended at 9,860, down). Which way it drifts depends on whether the lost write was a debit or a credit. The reader's snapshots were still consistent, but they summed money that was really wrong.
- **Snapshots give consistent reads.** With latest-value reads the totals stayed right (the writers' conflict check still uses their snapshot), but the reader saw some accounts before a transfer and some after, and 41.7–66.8% of its sums were wrong.
- **Conflicts are the price:** with only 10 accounts and 8 writers, 59,202–73,881 commits per run had to retry. More keys or fewer writers on the same keys means fewer retries; a hot key needs a different design (an atomic increment, or a queue).
- **GC keeps memory flat:** each run ended with exactly 10 versions after a final `gc()`, one per account, after 160,000 transfers, each of which that moved money added two versions.
- **One lock is a simplification:** every read and commit takes the store's monitor. Real MVCC engines read without a global lock, as I know them; the visibility rule is the same.

## 11. Extensibility: likely follow-ups
> **In one line:** the questions that come after "it works".
>
> **Picture:** the next tickets on the archive team's board.

- **Serializable isolation:** also track the read set and refuse a commit if someone committed a write to a key I *read* after my snapshot (optimistic serializable). Test 10's fix does this by hand: writing the key you read turns write skew into a write-write conflict. PostgreSQL's serializable snapshot isolation does a smarter version, as I know it.
- **Range scans:** versions in a sorted map (`TreeMap<String, List<Version>>`); a scan applies the same `ts <= snapshot` rule per key. Phantoms need predicate or range tracking for serializable.
- **Durability:** append each commit (ts plus its writes) to a write-ahead log and fsync before returning; replay on start.
- **Long transactions:** a timeout that aborts idle transactions, because one forgotten transaction pins GC for the whole store.
- **Retries:** a helper `inTransaction(fn, maxTries)` that retries on `Conflict` with a small random back-off.
- **Distributed:** timestamps from a central oracle or hybrid logical clocks; the visibility and conflict rules stay the same.

## 12. Common mistakes
> **In one line:** the slips that break isolation or leak memory.
>
> **Picture:** the warning signs in the archive room.

- **Reading the newest value instead of the snapshot:** 41.7–66.8% of the reader's sums were wrong.
- **No write-write check:** the total drifted to 10,639–19,248.
- **Applying writes while checking:** a conflict on a later key leaves earlier keys written (`PartialCommit`).
- **`>=` instead of `>` in the conflict check:** a transaction that began right after a commit is refused for nothing (`ConflictInclusive` failed 7 tests).
- **Not reading your own writes:** `put` then `get` returns the old value.
- **Deleting by removing versions:** older snapshots lose the value; or, the opposite slip, skipping tombstones when reading, which brings deleted values back.
- **GC by the latest commit instead of the oldest open snapshot:** long readers lose their versions.
- **An abort that doesn't release the snapshot:** GC stops freeing anything older.
- **Thinking snapshot isolation is serializable:** write skew (test 10) passes both commits.

## 13. Every-corner checklist
> **In one line:** what to cover before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Visibility: `ts <= snapshot`, own writes first, tombstones read as "missing".
- [ ] Commit: check all keys, then apply all with one timestamp; read-only commits always succeed.
- [ ] Conflict: newest version newer than my snapshot; report which key.
- [ ] Finish: commit, conflict and abort all release the snapshot; finished transactions refuse operations.
- [ ] GC: horizon = oldest open snapshot; keep the newest version at or below it; drop a tombstone at the base.
- [ ] Input: blank keys and null values refused.
- [ ] Concurrency: the store's state changes atomically; retries on conflict.
- [ ] Known limits: write skew, phantoms, long transactions.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **What is MVCC?** Keeping several versions of each value so a reader uses the version from its snapshot while writers add new ones; readers and writers don't block each other.
2. **What does a transaction see?** Versions with commit timestamp ≤ its snapshot, plus its own buffered writes.
3. **When does commit fail?** When any key it wrote has a committed version newer than its snapshot (first committer wins).
4. **Why buffer writes?** Nobody can see uncommitted data, and abort just throws the buffer away.
5. **How is commit atomic?** All keys are checked first, then all get the same new timestamp under one lock; a snapshot either includes that timestamp or doesn't.
6. **How does delete work?** It writes a tombstone; older snapshots still see the old value, newer ones see nothing.
7. **When can a version be removed?** When a newer version exists that is ≤ the oldest open snapshot; a tombstone at that point can go too.
8. **What breaks GC?** Long-running or forgotten transactions: they pin the horizon. Add timeouts.
9. **What anomaly does snapshot isolation allow?** Write skew: two doctors each check that the other is on call and go off call; both commit. Fix with serializable isolation or by writing a shared key.
10. **Optimistic or pessimistic?** Optimistic (check at commit) suits low contention; pessimistic locks suit hot keys where retries would pile up: with 10 accounts and 8 writers, 59,202–73,881 retries per run.
11. **How do read-only transactions behave?** They never conflict and never wait; they always commit.
12. **How would you test it?** Scripted scenarios for each rule, an independent model on random interleavings, mutants for each rule, and a threaded invariant (total money).

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"The nightly report's totals don't add up."** It reads with several queries outside one transaction, or at read-committed, so each query sees a different moment. Run it in one snapshot transaction.
2. **"Account balances drift over time."** Lost updates: read-modify-write without a conflict check. Use the check (or `UPDATE … SET balance = balance − ?`, or `SELECT … FOR UPDATE`).
3. **"Memory keeps growing."** A transaction is left open (a leaked connection, a paused job), pinning GC. Find and abort it; add an idle timeout.
4. **"Users get many conflict errors at peak."** Many writers on the same few keys. Retry with back-off, shrink transactions, split hot keys, or use atomic increments.
5. **"Two people booked the last two on-call slots off."** Write skew; make the rule a write (a counter row both must update) or use serializable isolation.
6. **"A deleted product reappeared."** Reads skip tombstones, or GC removed the tombstone but left an older version. GC must drop older versions before (or with) the tombstone.

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- Versions per key; a delete is a tombstone.
- Snapshot = last commit at begin; see `ts <= snapshot` plus own writes.
- Commit: check all written keys (newest > snapshot → conflict), then apply all with one new timestamp.
- Every end (commit, conflict, abort) releases the snapshot.
- GC up to the oldest open snapshot; keep the newest at or below it.
- SI ≠ serializable: write skew; fix by writing what you read.
