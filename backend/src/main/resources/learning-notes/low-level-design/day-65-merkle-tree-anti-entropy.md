# Day 65: Design Merkle-Tree Anti-Entropy for a Replicated Key-Value Store (how replicas find and repair their differences without sending everything: keys hashed into 2^depth leaves, each leaf the sum of its entries' hashes so a write is O(1) at the leaf plus a path to the root; a two-way walk down only the subtrees whose hashes differ; last-writer-wins by (timestamp, replica); deletes as tombstones purged only after a grace period; 12 tests, 11 planted bugs plus two harmless-looking variants, a model check of 2 or 3 replicas on 2,000 random runs; one changed key among 100,000 cost 21 node comparisons and 162 entries; and, timed, syncing 100 differences in 500,000 keys took 1.14–1.49 ms against 1,106.0–1,333.6 ms for comparing everything)

**Goal:**
- Design the repair process of a leaderless replicated store (Dynamo, Cassandra and Riak use this idea, as I know them): each replica keeps a **Merkle tree** (a hash tree) of its data, two replicas compare trees from the root down, and only the leaves whose hashes differ have their entries exchanged and reconciled.
- Know what interviewers probe: why a **tree** and not one hash or a full scan, how a **write keeps the tree current**, how **depth** trades memory for repair traffic, how conflicts are **resolved** (last writer wins, ties), why **deletes must be tombstones**, and why tombstones can't be **purged** too early (resurrection).
- Ready for: "Design anti-entropy / read repair for a key-value store", "How does Cassandra repair work?", "Implement a Merkle tree and diff two of them", "Why did deleted data come back?", "How deep should the tree be?".

**Run:** `java MerkleSync.java` on JDK 21 (about 6 s; most of it is the 2,000-run model checks of the 11 mutants, the real design and the two harmless variants, and the 100,000-key examples at the end). The timed part: `javac MerkleSync.java MerkleTimed.java && java MerkleTimed` (about 8 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Cassandra, Dynamo, Riak and their repair, hinted handoff and `gc_grace_seconds` is as I know them; none of them ran today.
- `MerkleSync` printed the same output on 6 runs (md5 `12f789cf`), and the pasted output is a 7th; every random choice comes from a seeded `Random`. Its 12 tests passed, all 11 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:** each random run has 2 or 3 replicas whose clocks are skewed by 0 to 2 (so timestamps tie across replicas), a tree depth of 1 to 4, 3 to 32 keys and 300 steps: a write (45%), a delete (15%), a sync of two replicas (28%) or a purge of tombstones older than 50 steps (12%). After every sync, the two replicas must hold exactly the same entries (tombstones included) and the same root. Every 20 steps all pairs are synced, and then every replica's live data must equal the model (the newest version of every key, by (timestamp, replica)) and its root must equal one rebuilt from scratch.
- `MerkleTimed` builds two replicas of 500,000 keys, changes 100, and times a rebuild of the root, a tree sync and a full comparison; it checks that both find the 100 differences. Its times are ranges over 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:** one process holds all the replicas, and a sync is a method call (a real one sends hashes and entries over the network, level by level); one tree per replica over the whole key space (Cassandra builds one per token range, as I know it); a leaf's entries are exchanged whole; no hinted handoff or read repair (section 11).
- **Things I changed after a run:**
  - Three of my first tests failed on the real design: they built two replicas by writing "the same" data on each, but an entry's version includes the replica that coordinated the write, so the data really differed. Replicated writes now carry their coordinator's id (`put(key, value, ts, origin)`), as they do when one write is copied to every replica.
  - The mutant that buckets keys with `%` instead of `Math.floorMod` failed 0 of 2,000 random runs at first: my bucket used FNV-1a's raw value, and every short key `k0` to `k32` happened to hash to a positive number. Keys are now bucketed by the mixed hash (MurmurHash3's finaliser applied to FNV-1a), which spreads the sign as well, and the mutant fails 1,933 runs.
  - The mutant that leaves tombstones out of the leaf hash survived my 12 tests (while failing 1,990 random runs): no test deleted a key the other replica never had. Test 7 now does.

---

## 1. Words you need today
> **In one line:** the vocabulary of hash trees and repair.
>
> **Picture:** two librarians with the same catalogue, checking it shelf by shelf instead of book by book.

- **Replica:** one copy of the data; in a leaderless store any replica accepts writes, so copies drift (a node was down, a message was lost).
- **Anti-entropy:** a background process that makes replicas agree again by comparing them.
- **Merkle tree (hash tree):** a binary tree where each leaf is a hash of a slice of the data and each inner node is a hash of its two children; equal roots mean equal data (up to a hash collision).
- **Leaf (bucket):** the slice of keys whose hash falls in one of 2^depth ranges; here `floorMod(mix(hash(key)), leaves)`.
- **Version:** (timestamp, replica id) here; the newer version wins (**last writer wins**, LWW); the replica id breaks ties.
- **Tombstone:** a record that a key was deleted, with its version; it wins against older values like any write.
- **Grace period:** how long a tombstone is kept before it may be **purged** (Cassandra's `gc_grace_seconds`, 10 days by default, as I know it).
- **Resurrection (zombie data):** a deleted value coming back because a replica that missed the delete repaired from nobody's tombstone.

## 2. Requirements
> **In one line:** find every difference, send little when replicas are nearly equal, and never undo a delete.
>
> **Picture:** the librarians must find every missing or changed book without reading the whole catalogue aloud.

**Functional:**
- `put(key, value, ts)`, `delete(key, ts)` and `get(key)` on each replica.
- `syncWith(other)`: after it, both replicas hold the same entries, each key at its newest version.
- `purge(now, grace)`: drop tombstones older than the grace period.

**Non-functional:**
- Equal replicas cost one comparison (the roots).
- A few differences cost about depth × 2 comparisons each and one leaf of entries, not the whole data.
- A write costs O(depth) hashes, not a rebuild.
- Correct when clocks tie and when replicas sync in any order.

## 3. Entities and responsibilities
> **In one line:** a replica owns its entries and its tree; a sync compares two trees and exchanges leaves.
>
> **Picture:** each librarian has the books and a summary card per shelf; comparing cards tells them which shelves to open.

| Entity | Holds | Does |
|---|---|---|
| `Entry` (a record) | value or tombstone, `ts`, `replica`, `deletedAt` | is immutable; compared by version |
| `Replica` | 2^depth buckets (`TreeMap`s), the tree as a `long[]` heap | `store` keeps the leaf and the path current; `put`, `delete`, `get`, `purge`, `syncWith`, `compare`, `newer` |
| `Factory` | — | makes the real design or a mutant (a subclass that overrides one hook) |

## 4. The flow
> **In one line:** a write updates a leaf and its path; a sync walks both trees together and repairs the leaves that differ.
>
> **Picture:** a changed book updates its shelf card and the cards of the aisle and the floor above it.

```text
put(k, v, ts):  bucket = floorMod(mix(hash(k)), leaves)
                leaf  -= hash(old entry)      (if there was one)
                leaf  += hash(new entry)
                for each ancestor up to the root: node = combine(left child, right child)

a.syncWith(b):  compare(root):  equal hashes -> stop; a leaf that differs -> record it; an inner node -> compare both children
                for each differing leaf: for each key on either side: copy the newer entry to the side that has the older (or none)
```

## 5. APIs
> **In one line:** the replica's surface.
>
> **Picture:** what each librarian will do on request.

```text
void   put(String key, String value, long ts)                 // a write coordinated here
void   put(String key, String value, long ts, int origin)     // a write coordinated by replica `origin`, copied here
void   delete(String key, long ts, long now)                  // stores a tombstone (deletedAt = now)
String get(String key)                                        // null if absent or deleted
int    purge(long now, long grace)                            // drops tombstones with deletedAt + grace <= now; returns how many
long[] syncWith(Replica other)                                // {nodes compared, leaves differing, entries exchanged, entries applied}
long   root()                                                 // the root hash
```

## 6. The key design decisions
> **In one line:** an order-independent leaf hash, an asymmetric inner hash, a two-way merge by version, and tombstones with a grace period.
>
> **Picture:** the rules the librarians agreed on before comparing anything.

1. **Leaf = the sum of its entries' hashes (mod 2^64).** Addition doesn't depend on order, so the same data gives the same leaf however it was written (test 2), and a write updates a leaf in O(1) by subtracting the old entry's hash and adding the new one. Forgetting the subtraction is a mutant: the leaf then depends on history, two replicas with equal data never compare equal, and repair never ends.
2. **The entry hash covers the key, the value, the version and the tombstone flag.** Hashing the key only is a mutant: a changed value would be invisible. Leaving tombstones out (hash 0) is another: a replica that never had the key looks equal to one with its tombstone, and the delete stops spreading.
3. **Inner node = an asymmetric mix of (left, right).** `l + r` would make the root just the sum of everything; it is listed as harmless because a collision still needs a 64-bit coincidence, but a mix is the safer habit (a real system uses a cryptographic or strong hash, as I know Cassandra does).
4. **Compare both children** whenever a parent differs; stopping at the first differing child misses differences in the other half (a mutant).
5. **Merge both ways, over the union of keys.** Copying only into the caller ("pull only"), or only looking at the caller's keys, leaves the other replica behind (two mutants).
6. **Last writer wins, ties by replica id.** Without a tie-break, two replicas with equal timestamps each keep their own value forever. LWW also means a write from a replica whose clock is behind loses to an earlier write from one that is ahead (test 5): that is the price of LWW, and why some stores use vector clocks or CRDTs instead.
7. **Deletes are tombstones,** and tombstones are purged only after a grace period longer than the time it takes every replica to be repaired; purging early lets a replica that missed the delete bring the value back (test 8 and a mutant).
8. **Buckets by `Math.floorMod`,** because `%` of a negative hash is negative in Java (a mutant that throws).

## 7. The full program
> **In one line:** the replica, the tests, the mutants, the model check and the examples, in one file.
>
> **Picture:** the librarians' rule book with every rule tried out.

```java
import java.util.*;

public class MerkleSync {                                                       // anti-entropy between replicas with a Merkle tree; 12 tests, 11 mutants, a model check
    static long mix(long z) { z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL; z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L; return z ^ (z >>> 33); }   // MurmurHash3's 64-bit finaliser
    static long hashStr(String s) { long h = 0xcbf29ce484222325L; for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return h; }   // FNV-1a, 64 bits
    record Entry(String value, long ts, int replica, boolean tomb, long deletedAt) {}   // a value or a tombstone, with its version (ts, replica)

    static class Replica {
        final int id, depth, leaves; final long[] tree; final List<TreeMap<String, Entry>> buckets = new ArrayList<>(); int size;
        Replica(int id, int depth) {
            this.id = id; this.depth = depth; leaves = 1 << depth; tree = new long[2 * leaves];   // tree[1] is the root; node i has children 2i and 2i+1; leaves at [leaves, 2 leaves)
            for (int i = 0; i < leaves; i++) buckets.add(new TreeMap<>());
            for (int i = leaves - 1; i >= 1; i--) tree[i] = combine(tree[2 * i], tree[2 * i + 1]);
        }
        // ---- hooks the mutants override ----
        boolean hashValueAndVersion() { return true; }
        boolean tombstoneOnDelete() { return true; }
        boolean tieByReplica() { return true; }
        boolean updatePath() { return true; }
        boolean bothChildren() { return true; }
        boolean floorModBucket() { return true; }
        boolean pushBack() { return true; }
        boolean respectGrace() { return true; }
        boolean hashTombstones() { return true; }
        boolean unionOfKeys() { return true; }
        boolean subtractOld() { return true; }
        boolean skipEqual() { return true; }                                    // harmless if false: correct, but compares every node
        boolean asymmetricCombine() { return true; }                            // harmless if false (in practice): l + r collides only by a 64-bit coincidence

        int leafOf(String k) { long h = mix(hashStr(k)); return floorModBucket() ? (int) Math.floorMod(h, (long) leaves) : (int) (h % leaves); }
        long entryHash(String k, Entry e) {
            if (e.tomb() && !hashTombstones()) return 0;
            long h = mix(hashStr(k));
            if (hashValueAndVersion()) h = mix(h ^ mix(e.tomb() ? 0x7f4a7c15L : hashStr(e.value())) ^ mix(e.ts() * 31 + e.replica()) ^ (e.tomb() ? mix(e.deletedAt() + 1) : 0));
            return h;
        }
        long combine(long l, long r) { return asymmetricCombine() ? mix(l * 0x9E3779B97F4A7C15L + r) : l + r; }
        void store(String k, Entry e) {                                         // every change goes through here: the leaf's sum and the path to the root stay current
            TreeMap<String, Entry> b = buckets.get(leafOf(k)); Entry old = e == null ? b.remove(k) : b.put(k, e);
            if (old == null && e != null) size++; else if (old != null && e == null) size--;
            int i = leaves + leafOf(k);
            if (old != null && subtractOld()) tree[i] -= entryHash(k, old);     // a leaf is the sum of its entries' hashes, so one write is O(1) at the leaf
            if (e != null) tree[i] += entryHash(k, e);
            if (updatePath()) for (i >>= 1; i >= 1; i >>= 1) tree[i] = combine(tree[2 * i], tree[2 * i + 1]);
        }
        void put(String k, String v, long ts) { put(k, v, ts, id); }
        void put(String k, String v, long ts, int origin) { store(k, new Entry(v, ts, origin, false, 0)); }   // a write coordinated by replica `origin` and copied here
        void delete(String k, long ts, long now) { if (tombstoneOnDelete()) store(k, new Entry(null, ts, id, true, now)); else store(k, null); }
        Entry entry(String k) { return buckets.get(leafOf(k)).get(k); }
        String get(String k) { Entry e = entry(k); return e == null || e.tomb() ? null : e.value(); }
        int purge(long now, long grace) {                                       // drop tombstones once every replica must have seen them
            int n = 0;
            for (TreeMap<String, Entry> b : buckets) for (var e : new ArrayList<>(b.entrySet()))
                if (e.getValue().tomb() && (!respectGrace() || e.getValue().deletedAt() + grace <= now)) { store(e.getKey(), null); n++; }
            return n;
        }
        boolean newer(Entry x, Entry y) {                                       // last writer wins: is x newer than y?
            if (x == null) return false; if (y == null) return true;
            if (x.ts() != y.ts()) return x.ts() > y.ts();
            return tieByReplica() && x.replica() > y.replica();
        }
        long[] syncWith(Replica b) {                                            // {nodes compared, leaves differing, entries exchanged, entries applied}
            long[] st = new long[4]; List<Integer> diff = new ArrayList<>(); compare(b, 1, diff, st); st[1] = diff.size();
            for (int leaf : diff) {
                TreeMap<String, Entry> mine = new TreeMap<>(buckets.get(leaf)), theirs = new TreeMap<>(b.buckets.get(leaf)); st[2] += mine.size() + theirs.size();
                TreeSet<String> keys = new TreeSet<>(mine.keySet()); if (unionOfKeys()) keys.addAll(theirs.keySet());
                for (String k : keys) {
                    Entry x = mine.get(k), y = theirs.get(k);
                    if (newer(y, x)) { store(k, y); st[3]++; }
                    if (newer(x, y) && pushBack()) { b.store(k, x); st[3]++; }
                }
            }
            return st;
        }
        void compare(Replica b, int i, List<Integer> diff, long[] st) {
            st[0]++;
            if (tree[i] == b.tree[i] && skipEqual()) return;                    // equal hashes: the whole subtree is (almost surely) equal
            if (i >= leaves) { if (tree[i] != b.tree[i]) diff.add(i - leaves); return; }
            if (bothChildren()) { compare(b, 2 * i, diff, st); compare(b, 2 * i + 1, diff, st); }
            else if (tree[2 * i] != b.tree[2 * i]) compare(b, 2 * i, diff, st); else compare(b, 2 * i + 1, diff, st);
        }
        long root() { return tree[1]; }
        long rebuiltRoot() {                                                    // the root computed from scratch, to check the incremental one
            long[] t = new long[2 * leaves];
            for (int l = 0; l < leaves; l++) for (var e : buckets.get(l).entrySet()) t[leaves + l] += entryHash(e.getKey(), e.getValue());
            for (int i = leaves - 1; i >= 1; i--) t[i] = combine(t[2 * i], t[2 * i + 1]); return t[1];
        }
        TreeMap<String, Entry> all() { TreeMap<String, Entry> m = new TreeMap<>(); for (var b : buckets) m.putAll(b); return m; }
        TreeMap<String, String> live() { TreeMap<String, String> m = new TreeMap<>(); for (var e : all().entrySet()) if (!e.getValue().tomb()) m.put(e.getKey(), e.getValue().value()); return m; }
    }

    interface Factory { Replica make(int id, int depth); }
    static final Factory REAL = Replica::new;
    static final Map<String, Factory> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("hash covers the key only", (i, d) -> new Replica(i, d) { boolean hashValueAndVersion() { return false; } });
        MUTANTS.put("delete without tombstone", (i, d) -> new Replica(i, d) { boolean tombstoneOnDelete() { return false; } });
        MUTANTS.put("no replica tie-break", (i, d) -> new Replica(i, d) { boolean tieByReplica() { return false; } });
        MUTANTS.put("write skips the path", (i, d) -> new Replica(i, d) { boolean updatePath() { return false; } });
        MUTANTS.put("one differing child only", (i, d) -> new Replica(i, d) { boolean bothChildren() { return false; } });
        MUTANTS.put("bucket by % (negative)", (i, d) -> new Replica(i, d) { boolean floorModBucket() { return false; } });
        MUTANTS.put("pull only, no push", (i, d) -> new Replica(i, d) { boolean pushBack() { return false; } });
        MUTANTS.put("purge ignores grace", (i, d) -> new Replica(i, d) { boolean respectGrace() { return false; } });
        MUTANTS.put("tombstones not hashed", (i, d) -> new Replica(i, d) { boolean hashTombstones() { return false; } });
        MUTANTS.put("only my keys compared", (i, d) -> new Replica(i, d) { boolean unionOfKeys() { return false; } });
        MUTANTS.put("old hash not subtracted", (i, d) -> new Replica(i, d) { boolean subtractOld() { return false; } });
        HARMLESS.put("descend into equal nodes", (i, d) -> new Replica(i, d) { boolean skipEqual() { return false; } });
        HARMLESS.put("combine as l + r", (i, d) -> new Replica(i, d) { boolean asymmetricCombine() { return false; } });
    }

    static int passed, failed; static boolean quiet;
    interface Check { boolean ok() throws Exception; }
    static void test(String name, Check c) {
        boolean ok; try { ok = c.ok(); } catch (Exception | Error e) { ok = false; }
        if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name);
    }
    static boolean same(Replica a, Replica b) { return a.all().equals(b.all()) && a.root() == b.root(); }
    static Replica filled(Factory f, int id, int n, int depth) { Replica r = f.make(id, depth); for (int i = 0; i < n; i++) r.put("key" + i, "v" + i, 1, 9); return r; }   // the same writes, coordinated by replica 9, on every replica
    static String negKey() { for (int i = 0; ; i++) if (mix(hashStr("neg" + i)) % 4 != 0 && mix(hashStr("neg" + i)) < 0) return "neg" + i; }
    static boolean suite(Factory f) {
        int before = failed;
        test("1 put, get, delete: a delete leaves a tombstone and get returns null", () -> { Replica a = f.make(0, 3); a.put("x", "1", 1); a.delete("x", 2, 2);
            return a.get("x") == null && a.entry("x") != null && a.entry("x").tomb() && a.size == 1; });
        test("2 the same data written in a different order gives the same root", () -> { Replica a = f.make(0, 4), b = f.make(1, 4);
            for (int i = 0; i < 50; i++) a.put("k" + i, "v", 7, 9); for (int i = 49; i >= 0; i--) b.put("k" + i, "v", 7, 9); b.put("k3", "w", 7, 9); b.put("k3", "v", 7, 9); return a.root() == b.root(); });
        test("3 one differing key: one leaf differs, and a sync makes them equal", () -> { Replica a = filled(f, 0, 200, 5), b = filled(f, 1, 200, 5); b.put("key17", "new", 2);
            long[] st = a.syncWith(b); return st[1] == 1 && st[3] == 1 && same(a, b) && "new".equals(a.get("key17")); });
        test("4 a sync is two-way: keys only on either side arrive", () -> { Replica a = f.make(0, 3), b = f.make(1, 3); a.put("onA", "1", 1); b.put("onB", "2", 1);
            a.syncWith(b); return "1".equals(b.get("onA")) && "2".equals(a.get("onB")) && same(a, b); });
        test("5 last writer wins on both sides, even against a write made later", () -> { Replica a = f.make(0, 3), b = f.make(1, 3);
            a.put("x", "late but behind", 5); b.put("x", "early but ahead", 9); b.syncWith(a); return "early but ahead".equals(a.get("x")) && same(a, b); });
        test("6 equal timestamps: the higher replica id wins everywhere", () -> { Replica a = f.make(0, 3), b = f.make(1, 3); a.put("x", "from 0", 4); b.put("x", "from 1", 4);
            a.syncWith(b); return "from 1".equals(a.get("x")) && same(a, b); });
        test("7 a delete reaches the other replica as a tombstone, even for a key it never had", () -> { Replica a = filled(f, 0, 20, 3), b = filled(f, 1, 20, 3); a.delete("key5", 3, 3); a.delete("never", 3, 3);
            b.syncWith(a); return b.get("key5") == null && b.entry("key5") != null && b.entry("key5").tomb() && b.entry("never") != null && same(a, b); });
        test("8 a tombstone is purged only after the grace period, and the purge doesn't resurrect", () -> { Replica a = filled(f, 0, 20, 3), b = filled(f, 1, 20, 3);
            a.delete("key5", 3, 3); int early = a.purge(10, 50); a.syncWith(b); int late = b.purge(60, 50) + a.purge(60, 50);
            return early == 0 && late == 2 && a.get("key5") == null && b.get("key5") == null && same(a, b); });
        test("9 after 1,000 random writes and deletes, the root equals one rebuilt from scratch", () -> { Replica a = f.make(0, 6); Random r = new Random(9);
            for (int i = 0; i < 1_000; i++) { String k = "k" + r.nextInt(150); if (r.nextInt(4) == 0) a.delete(k, i, i); else a.put(k, "v" + r.nextInt(3), i); } a.purge(2_000, 50);
            return a.root() == a.rebuiltRoot() && a.size == a.all().size(); });
        test("10 differences spread over the whole key space are all found", () -> { Replica a = filled(f, 0, 2_000, 6), b = filled(f, 1, 2_000, 6);
            for (int i = 0; i < 2_000; i += 13) b.put("key" + i, "changed", 2); a.syncWith(b); return same(a, b) && "changed".equals(a.get("key1989")); });
        test("11 keys with negative hashes land in a valid leaf", () -> { Replica a = f.make(0, 2), b = f.make(1, 2); String k = negKey(); a.put(k, "n", 1); a.syncWith(b); return "n".equals(b.get(k)); });
        test("12 replicas already equal: one node compared, nothing exchanged", () -> { Replica a = filled(f, 0, 500, 8), b = filled(f, 1, 500, 8);
            long[] st = a.syncWith(b); return st[0] == 1 && st[2] == 0 && st[3] == 0; });
        return failed == before;
    }

    // ---- the model check: random writes, deletes, syncs and purges on 2 or 3 replicas, against the newest version of each key ----
    static long[] stats = new long[10];
    static String randomRun(Factory f, long seed, boolean count) {
        Random r = new Random(seed); int n = 2 + r.nextInt(2), depth = 1 + r.nextInt(4), keys = 3 + r.nextInt(30); long grace = 50;
        Replica[] rep = new Replica[n]; long[] skew = new long[n]; for (int i = 0; i < n; i++) { rep[i] = f.make(i, depth); skew[i] = r.nextInt(3); }
        Map<String, Entry> model = new HashMap<>();
        try {
            for (int step = 1; step <= 300; step++) {
                int u = r.nextInt(100), a = r.nextInt(n); String k = "k" + r.nextInt(keys); long ts = step + skew[a];   // replica clocks are skewed by 0 to 2, so timestamps tie
                if (u < 45) { String v = "v" + r.nextInt(5); rep[a].put(k, v, ts); Entry e = new Entry(v, ts, a, false, 0); if (REAL.make(0, 0).newer(e, model.get(k))) model.put(k, e); if (count) stats[0]++; }
                else if (u < 60) { rep[a].delete(k, ts, step); Entry e = new Entry(null, ts, a, true, step); if (REAL.make(0, 0).newer(e, model.get(k))) model.put(k, e); if (count) stats[1]++; }
                else if (u < 88) { int b = (a + 1 + r.nextInt(n - 1)) % n; long[] st = rep[a].syncWith(rep[b]);
                    if (!same(rep[a], rep[b])) return "step " + step + ": after a sync of " + a + " and " + b + " they differ";
                    if (count) { stats[2]++; stats[3] += st[1]; stats[4] += st[3]; } }
                else { int p = rep[a].purge(step, grace); if (count) stats[5] += p; }
                if (step % 20 == 0 || step == 300) {                            // a full repair round: every pair
                    for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) rep[i].syncWith(rep[j]);
                    TreeMap<String, String> want = new TreeMap<>(); for (var e : model.entrySet()) if (!e.getValue().tomb()) want.put(e.getKey(), e.getValue().value());
                    for (int i = 0; i < n; i++) {
                        if (!rep[i].live().equals(want)) return "step " + step + ": replica " + i + " holds " + rep[i].live() + ", expected " + want;
                        if (rep[i].root() != rep[i].rebuiltRoot()) return "step " + step + ": replica " + i + "'s root is stale";
                    }
                }
            }
        } catch (RuntimeException e) { return "threw " + e.getClass().getSimpleName(); }
        if (count) { for (var e : model.values()) if (e.tomb()) stats[6]++; stats[7] += n; }
        return null;
    }

    public static void main(String[] args) {
        System.out.println("12 tests on the real design:");
        suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; boolean survived = suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, false); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-26s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first == null ? "-" : first.length() > 110 ? first.substring(0, 110) + "..." : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs against the newest version of each key (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, true); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design                fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d writes, %,d deletes, %,d syncs finding %,d differing leaves and applying %,d entries; %,d tombstones purged; %,d keys deleted at the end, over %,d replicas%n",
            stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], stats[6], stats[7]);
        System.out.println("variants that look like bugs but give the same answers (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl;
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, false) != null) bad++;
            Replica a = filled(mu.getValue(), 0, 1_000, 8), b = filled(mu.getValue(), 1, 1_000, 8); b.put("key1", "x", 2);
            System.out.printf("  %-26s %d failing tests, fails %d of 2,000 random runs; one differing key among 1,000 at depth 8: %d nodes compared%n", mu.getKey(), fails, bad, a.syncWith(b)[0]);
        }
        System.out.println("the cost of one sync: 100,000 keys on each replica, depth 10 (1,024 leaves), d keys changed on one side:");
        for (int d : new int[]{0, 1, 10, 100, 1_000, 10_000}) {
            Replica a = filled(REAL, 0, 100_000, 10), b = filled(REAL, 1, 100_000, 10); Random r = new Random(65);
            Set<Integer> ch = new HashSet<>(); while (ch.size() < d) ch.add(r.nextInt(100_000)); for (int i : ch) b.put("key" + i, "changed", 2);
            long[] st = a.syncWith(b);
            System.out.printf("  d = %,6d: %,5d nodes compared, %,5d leaves differ, %,7d entries exchanged (%5.1f%% of all 200,000), %,6d applied, equal after: %b%n", d, st[0], st[1], st[2], 100.0 * st[2] / 200_000, st[3], same(a, b));
        }
        System.out.println("tree depth against work, 100,000 keys, 100 changed keys:");
        for (int depth : new int[]{4, 8, 12, 16}) {
            Replica a = filled(REAL, 0, 100_000, depth), b = filled(REAL, 1, 100_000, depth); Random r = new Random(65);
            Set<Integer> ch = new HashSet<>(); while (ch.size() < 100) ch.add(r.nextInt(100_000)); for (int i : ch) b.put("key" + i, "changed", 2);
            long[] st = a.syncWith(b);
            System.out.printf("  depth %2d (%,6d leaves, %,8d bytes of hashes): %,6d nodes compared, %,3d leaves differ, %,6d entries exchanged%n", depth, 1 << depth, (2L << depth) * 8, st[0], st[1], st[2]);
        }
    }
}
```

Real output (JDK 21):

```text
12 tests on the real design:
  PASS 1 put, get, delete: a delete leaves a tombstone and get returns null
  PASS 2 the same data written in a different order gives the same root
  PASS 3 one differing key: one leaf differs, and a sync makes them equal
  PASS 4 a sync is two-way: keys only on either side arrive
  PASS 5 last writer wins on both sides, even against a write made later
  PASS 6 equal timestamps: the higher replica id wins everywhere
  PASS 7 a delete reaches the other replica as a tombstone, even for a key it never had
  PASS 8 a tombstone is purged only after the grace period, and the purge doesn't resurrect
  PASS 9 after 1,000 random writes and deletes, the root equals one rebuilt from scratch
  PASS 10 differences spread over the whole key space are all found
  PASS 11 keys with negative hashes land in a valid leaf
  PASS 12 replicas already equal: one node compared, nothing exchanged
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  hash covers the key only: killed (6 failing tests)
  delete without tombstone: killed (3 failing tests)
  no replica tie-break: killed (1 failing test)
  write skips the path: killed (9 failing tests)
  one differing child only: killed (3 failing tests)
  bucket by % (negative): killed (9 failing tests)
  pull only, no push: killed (4 failing tests)
  purge ignores grace: killed (1 failing test)
  tombstones not hashed: killed (1 failing test)
  only my keys compared: killed (2 failing tests)
  old hash not subtracted: killed (4 failing tests)
  11/11 mutants killed
random runs against the newest version of each key (no hand-written test):
  hash covers the key only   fails 2,000 of 2,000 random runs; first: seed 1: step 20: after a sync of 0 and 1 they differ
  delete without tombstone   fails 2,000 of 2,000 random runs; first: seed 1: step 20: replica 0 holds {k0=v2, k2=v0, k3=v0, k5=v4, k8=v2, k9=v4}, expected {k0=v2, k2=v0, k3=v0, k8...
  no replica tie-break       fails 1,333 of 2,000 random runs; first: seed 2: step 60: replica 0 holds {k0=v0, k10=v3, k11=v4, k12=v2, k15=v3, k16=v1, k17=v2, k18=v3, k19=v4, k2=v2...
  write skips the path       fails 2,000 of 2,000 random runs; first: seed 1: step 2: after a sync of 1 and 2 they differ
  one differing child only   fails 2,000 of 2,000 random runs; first: seed 1: step 16: after a sync of 0 and 1 they differ
  bucket by % (negative)     fails 1,933 of 2,000 random runs; first: seed 1: threw IndexOutOfBoundsException
  pull only, no push         fails 2,000 of 2,000 random runs; first: seed 1: step 2: after a sync of 1 and 2 they differ
  purge ignores grace        fails 1,825 of 2,000 random runs; first: seed 1: step 120: replica 0 holds {k0=v4, k3=v2, k5=v0, k6=v4, k7=v2, k8=v4, k9=v2}, expected {k0=v4, k3=v2, k...
  tombstones not hashed      fails 1,990 of 2,000 random runs; first: seed 1: step 49: after a sync of 1 and 0 they differ
  only my keys compared      fails 1,992 of 2,000 random runs; first: seed 1: step 16: after a sync of 0 and 1 they differ
  old hash not subtracted    fails 2,000 of 2,000 random runs; first: seed 1: step 16: after a sync of 0 and 1 they differ
  real design                fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 270,002 writes, 90,224 deletes, 167,947 syncs finding 295,822 differing leaves and applying 400,112 entries; 47,997 tombstones purged; 8,781 keys deleted at the end, over 6,000 replicas
variants that look like bugs but give the same answers (so not counted as mutants):
  descend into equal nodes   1 failing tests, fails 0 of 2,000 random runs; one differing key among 1,000 at depth 8: 511 nodes compared
  combine as l + r           0 failing tests, fails 0 of 2,000 random runs; one differing key among 1,000 at depth 8: 17 nodes compared
the cost of one sync: 100,000 keys on each replica, depth 10 (1,024 leaves), d keys changed on one side:
  d =      0:     1 nodes compared,     0 leaves differ,       0 entries exchanged (  0.0% of all 200,000),      0 applied, equal after: true
  d =      1:    21 nodes compared,     1 leaves differ,     162 entries exchanged (  0.1% of all 200,000),      1 applied, equal after: true
  d =     10:   141 nodes compared,    10 leaves differ,   1,950 entries exchanged (  1.0% of all 200,000),     10 applied, equal after: true
  d =    100:   721 nodes compared,    97 leaves differ,  19,108 entries exchanged (  9.6% of all 200,000),    100 applied, equal after: true
  d =  1,000: 1,869 nodes compared,   620 leaves differ, 121,978 entries exchanged ( 61.0% of all 200,000),  1,000 applied, equal after: true
  d = 10,000: 2,047 nodes compared, 1,024 leaves differ, 200,000 entries exchanged (100.0% of all 200,000), 10,000 applied, equal after: true
tree depth against work, 100,000 keys, 100 changed keys:
  depth  4 (    16 leaves,      256 bytes of hashes):     31 nodes compared,  16 leaves differ, 200,000 entries exchanged
  depth  8 (   256 leaves,    4,096 bytes of hashes):    377 nodes compared,  81 leaves differ, 63,266 entries exchanged
  depth 12 ( 4,096 leaves,   65,536 bytes of hashes):  1,111 nodes compared,  99 leaves differ,  5,024 entries exchanged
  depth 16 (65,536 leaves, 1,048,576 bytes of hashes):  1,865 nodes compared, 100 leaves differ,    482 entries exchanged
```

What the output says:
- **Every mutant is caught twice:** by the 12 tests and by the model check (1,333 to 2,000 failing runs of 2,000). "No replica tie-break" fails fewer runs (1,333) because it needs two replicas to write the same key with the same timestamp; "bucket by %" fails 1,933 because a run fails only once some key has a negative remainder.
- **The two harmless variants:** descending into equal subtrees is correct but compared all 511 nodes for one difference at depth 8, against 17; only test 12 (which checks the cost) fails. `l + r` passed everything.
- **Cost against differences:** with 1,024 leaves and 100,000 keys, one changed key cost 21 node comparisons (the root plus 2 per level) and 162 entries (the two copies of one leaf of about 80 keys); 100 changes hit 97 leaves and exchanged 9.6% of all entries; 1,000 changes hit 620 leaves (61.0%) and 10,000 hit them all, when the tree stops helping.
- **Depth:** for 100 changes, depth 4 (16 leaves) exchanged everything; depth 16 (65,536 leaves, 1 MB of hashes) exchanged 482 entries, but compared 1,865 nodes. Deeper trees cost memory and comparisons to save entry traffic.

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the design leans on.
>
> **Picture:** the librarians' tools.

- **A `long[]` as a heap-shaped tree:** node 1 is the root, node i has children 2i and 2i + 1, the leaves are `[leaves, 2 × leaves)`; parent of i is `i >> 1`. No objects per node.
- **`long` arithmetic wraps** modulo 2^64, so the leaf sum never overflows into an error; subtraction undoes addition exactly.
- **`Math.floorMod(h, n)`** returns a value in `[0, n)` for negative `h`; `h % n` doesn't.
- **`TreeMap` per bucket:** sorted keys, so two replicas' leaves can be walked in the same order; copied before a merge (`new TreeMap<>(...)`) because the merge changes them.
- **`record Entry`:** immutable, with `equals` over all fields, which the checks use to compare replicas.
- **FNV-1a and MurmurHash3's finaliser:** a fast string hash and a bit mixer; neither is cryptographic, so a malicious writer could craft collisions (section 11).

## 9. Dry run of two tests
> **In one line:** one changed key, and one delete that must not come back.
>
> **Picture:** following the librarians through two checks.

**Test 3 (one differing key, depth 5, 200 keys):** both replicas get the same 200 writes from replica 9; `b.put("key17", "new", 2)` changes one bucket's sum, then its 5 ancestors up to the root. `a.syncWith(b)`: the roots differ; at each level exactly one child differs, so the walk follows one path (1 + 2 × 5 = 11 nodes) and finds 1 leaf. In that leaf, `key17` on `b` has ts 2 against 1, so `a` stores `b`'s entry: 1 entry applied, and the roots are equal again.

**Test 8 (tombstones and grace):** `a` deletes `key5` at time 3 (a tombstone, `deletedAt` 3). `a.purge(10, 50)` keeps it (3 + 50 > 10). The sync gives `b` the tombstone (ts 3 beats ts 1). At time 60 both purge it (3 + 50 ≤ 60): 2 purged, `key5` absent on both, roots equal. The mutant that purges at once drops the tombstone at time 10; the sync then sees `b`'s old value and copies it back to `a`, and the deleted value is alive again.

## 10. Concurrency and time: syncing half a million keys, timed
> **In one line:** a tree sync touches a few leaves; comparing everything touches every entry.
>
> **Picture:** comparing shelf cards against reading out every book.

```java
import java.util.*;

public class MerkleTimed {                                                      // 500,000 keys on two replicas at depth 16: building, rebuilding, and syncing 100 differences with the tree or by comparing everything
    public static void main(String[] args) {
        int N = 500_000, D = 16; String[] keys = new String[N]; for (int i = 0; i < N; i++) keys[i] = "key" + i;
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is reported
            long t0 = System.nanoTime();
            MerkleSync.Replica a = new MerkleSync.Replica(0, D), b = new MerkleSync.Replica(1, D);
            for (int i = 0; i < N; i++) { a.put(keys[i], "v" + i, 1, 9); b.put(keys[i], "v" + i, 1, 9); }
            double build = (System.nanoTime() - t0) / 1e6;
            Random r = new Random(65); Set<Integer> ch = new HashSet<>(); while (ch.size() < 100) ch.add(r.nextInt(N)); for (int i : ch) b.put(keys[i], "changed", 2);
            t0 = System.nanoTime(); long rebuilt = a.rebuiltRoot(); double rebuild = (System.nanoTime() - t0) / 1e6;
            if (rebuilt != a.root()) throw new AssertionError("stale root");
            MerkleSync.Replica c = new MerkleSync.Replica(2, D); for (int i = 0; i < N; i++) c.put(keys[i], "v" + i, 1, 9);   // a copy of a for the full comparison
            t0 = System.nanoTime(); long[] st = a.syncWith(b); double tree = (System.nanoTime() - t0) / 1e6;
            t0 = System.nanoTime(); int diffs = 0; TreeMap<String, MerkleSync.Entry> x = c.all(), y = b.all();   // the naive way: send everything and compare entry by entry
            for (var e : y.entrySet()) if (!e.getValue().equals(x.get(e.getKey()))) diffs++;
            double full = (System.nanoTime() - t0) / 1e6;
            if (!MerkleSync.same(a, b) || diffs != 100 || st[3] != 100) throw new AssertionError("sync wrong");
            if (round == 1) {
                System.out.printf("build two replicas of %,d keys (each write updates a leaf and %d hashes above it): %,.0f ms%n", N, D, build);
                System.out.printf("rebuild one root from scratch: %,.1f ms%n", rebuild);
                System.out.printf("sync 100 differences with the tree: %,.2f ms (%,d nodes compared, %,d entries exchanged)%n", tree, st[0], st[2]);
                System.out.printf("compare all %,d entries of both replicas instead: %,.1f ms (found %d differences)%n", N, full, diffs);
            }
        }
    }
}
```

Real output (JDK 21):

```text
build two replicas of 500,000 keys (each write updates a leaf and 16 hashes above it): 687 ms
rebuild one root from scratch: 110.3 ms
sync 100 differences with the tree: 1.30 ms (1,945 nodes compared, 1,784 entries exchanged)
compare all 500,000 entries of both replicas instead: 1,220.8 ms (found 100 differences)
```

Over 7 runs: building two replicas of 500,000 keys took 600–744 ms (each write updates a leaf and 16 hashes above it); rebuilding one root from scratch took 103.2–117.7 ms; syncing the 100 differences with the tree took 1.14–1.49 ms, against 1,106.0–1,333.6 ms for building sorted copies of both replicas and comparing all 500,000 entries, at least 870 times longer in every run. Over a network the gap would be wider still, since the full comparison sends every entry, while the tree sync compared 1,945 hashes and exchanged 1,784 entries (the same in every run).

**Concurrency in a real replica:** writes keep arriving during a repair, so real systems build the tree from a snapshot (Cassandra builds it during a "validation compaction", as I know it) or lock per bucket; a difference written during the repair is simply found by the next one.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes when the interviewer pushes further.
>
> **Picture:** the librarians' next requests.

- **Per-range trees:** one tree per token range a node owns, so two nodes compare only the ranges they share.
- **Hinted handoff and read repair:** a coordinator stores writes for a down replica and replays them later; a read that sees differing replicas repairs them on the spot. Anti-entropy is the slow safety net behind both.
- **Incremental repair:** mark data already repaired and build trees only over new data, so repeated repairs don't rehash everything (as I know Cassandra's incremental repair).
- **Leaves too big:** split a hot leaf or stream it by key range; or exchange per-key hashes inside a leaf before the values.
- **Conflict resolution beyond LWW:** vector clocks with siblings (as I know Riak), or CRDTs that merge.
- **Hostile writers:** use a cryptographic hash (SHA-256) so collisions can't be crafted.

## 12. Common mistakes
> **In one line:** the ways anti-entropy usually goes wrong.
>
> **Picture:** the librarians' list of past blunders.

1. Hashing only the keys: changed values are invisible.
2. An order-dependent leaf hash, or forgetting to subtract the old entry: equal data, different hashes, endless repair.
3. Updating the leaf but not its ancestors: the root says "equal" when it isn't.
4. Following only one differing child.
5. A one-way merge, or merging only the caller's keys.
6. LWW without a tie-break.
7. Deleting instead of writing a tombstone.
8. Purging tombstones before every replica has been repaired: deleted data comes back.
9. `%` on a negative hash.
10. A leaf hash of 0 for tombstones, so deletes of unknown keys don't spread.
11. A tree too shallow for the data (depth 4 for 100,000 keys exchanged everything for 100 changes).
12. Comparing trees built from data that changes during the comparison without a snapshot.

## 13. Every-corner checklist
> **In one line:** what to cover before calling the design done.
>
> **Picture:** the librarians' checklist.

- [ ] The bucket function: uniform, non-negative.
- [ ] The entry hash: key, value, version, tombstone.
- [ ] The leaf hash: order-independent and incremental (subtract old, add new).
- [ ] The inner hash: asymmetric; a strong hash if writers can be hostile.
- [ ] The walk: stop at equal nodes; both children of a differing one.
- [ ] The merge: both directions, union of keys, newest version wins, ties by replica.
- [ ] Tombstones: written on delete, hashed, purged only after the grace period, and repair run more often than the grace period.
- [ ] Depth: leaves per replica against entries per leaf.
- [ ] Concurrency: snapshot or per-bucket locking.
- [ ] Metrics: repair duration, leaves differing, entries streamed, tombstones purged.

## 14. Interview questions with answers
> **In one line:** short answers worth knowing by heart.
>
> **Picture:** the librarians' rehearsal cards.

1. **Why a Merkle tree and not one hash of everything?** One hash says only "different"; the tree says *where*, in about 2 × depth comparisons per difference.
2. **Why not compare every key?** It costs all the data on every repair; with few differences the tree exchanges a tiny fraction (one leaf of about 80 keys for one difference among 100,000 here).
3. **How does a write keep the tree current?** The leaf is a sum of entry hashes, so subtract the old, add the new, and rehash the depth ancestors: O(depth).
4. **How deep should the tree be?** Enough that a leaf holds a manageable number of keys (tens to thousands), balanced against the tree's memory (16 bytes a leaf here, counting inner nodes) and comparisons; for 100,000 keys and 100 changes, depth 12 exchanged 5,024 entries and depth 8 63,266.
5. **Why did deleted data come back?** A tombstone was purged before a replica that missed the delete was repaired; that replica's old value then looked newer than nothing. Repair more often than the grace period.
6. **Why must a tombstone be hashed?** Otherwise a replica with the tombstone and one that never had the key look equal, and the delete never reaches a third replica that still has the value.
7. **What does LWW lose?** Concurrent writes: one silently wins, and a write from a node with a slow clock can lose to an older one.
8. **What happens to writes during repair?** Build from a snapshot or accept that the next repair catches them.
9. **How do you tell which leaves differ over a network?** Exchange hashes level by level (or whole trees for small depths), then stream the differing leaves' entries.
10. **What is read repair?** On a read with several replicas, the coordinator writes the newest version back to the stale ones.
11. **Is FNV or Murmur enough?** Against accidents, yes; against an attacker who chooses keys and values, use a cryptographic hash.
12. **Why are equal replicas cheap?** Equal roots: one comparison, nothing exchanged (test 12).

## 15. Scenario-based questions
> **In one line:** situations, and what I'd do.
>
> **Picture:** the librarians' worst days.

1. **A node was down for an hour and comes back.** Hinted handoff replays most writes; anti-entropy finds what hints missed; with many differences, repair streams many leaves, so throttle it.
2. **Deleted rows reappear after a node returned from a two-week outage.** It was down longer than the grace period; its old values were repaired back after the tombstones had been purged. Don't let a node rejoin after more than the grace period without wiping and re-streaming it.
3. **Repair never finishes and always finds differences.** Check that the leaf hash is order-independent and that writes subtract the old entry's hash; check for clock ties without a tie-break.
4. **Repair saturates the network.** The tree is too shallow (whole large leaves are streamed) or too many differences exist; deepen the tree, repair smaller ranges more often, throttle.
5. **Two replicas disagree but their roots are equal.** A stale tree (writes not updating ancestors) or a hash that ignores something (values, tombstones).

## 16. Quick revision
> **In one line:** the design on one card.
>
> **Picture:** the librarians' pocket card.

- Leaf = Σ hash(key, value, version, tombstone); write: −old, +new, rehash the path.
- Walk from the root; stop at equal nodes; both children of a differing one.
- Exchange differing leaves both ways; newest (ts, replica) wins.
- Delete = tombstone; purge after a grace period longer than the repair interval.
- One difference costs about 2 × depth + 1 comparisons and one leaf.
- `Math.floorMod`, not `%`.
