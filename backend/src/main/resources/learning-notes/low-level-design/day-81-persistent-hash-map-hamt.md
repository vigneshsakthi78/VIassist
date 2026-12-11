# Day 81: Design a Persistent Hash Map (a hash array mapped trie: a map whose `put` and `remove` return a new version and leave the old one untouched, by copying only the 4 or 5 nodes on the path to the change and sharing everything else; 32-way nodes indexed by a bitmap and a bit count, collision lists for equal hashes, and a canonical shape so that the same entries always make the same tree; 1,000 versions of a 1,000,000-entry map cost 4,618 new nodes instead of 308 million; plus the price: gets and puts several times slower than `HashMap`)

**Goal:**
- Design a **persistent (immutable) hash map**: `put(k, v)` and `remove(k)` return a new map, `get(k)`, `size()`, iteration, `equals` and `hashCode`. Every old version stays valid and unchanged, so a version can be handed to another thread, kept as a snapshot, or used to undo, with no copying and no locks.
- Get the details right:
  - **Nodes:** a bitmap node has up to 32 slots; a 32-bit `bitmap` says which slots are used, and the used ones are packed into an array, in slot order. Each slot holds either a key and its value, or a child node.
  - **Indexing:** level d reads 5 bits of the hash, `(hash >>> 5d) & 31`; the slot's position in the array is the number of used slots below it, `Integer.bitCount(bitmap & (bit − 1))`.
  - **Path copying:** a change copies the nodes from the root to the change and points the copies at the old, untouched children.
  - **Collisions:** keys whose 32-bit hashes are all equal go into a collision node, a flat list compared with `equals`.
  - **Canonical shape:** a subtree with one key is stored inline in its parent, and a collision node alone in a bitmap node replaces it, so the tree depends only on the entries, not on the order of the changes.
  - **Bad input:** null keys and values are rejected.
- Know what interviewers probe: why the copy is cheap (O(log₃₂ n) nodes), how the bitmap and bit count avoid 32-slot arrays, what happens with equal hashes, why remove must shrink the tree back, why the hash's low bits matter, and what persistence costs in speed and memory.
- Ready for: "Design an immutable map", "How do Clojure's or Scala's maps work?", "Give each request a consistent snapshot of a config", "Implement undo for a key-value editor", "Share a map between threads without locks".

**Run:** `java HamtLab.java` on JDK 21 (about 10 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac HamtLab.java HamtTimed.java && java HamtTimed` (about 7 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `HamtLab` printed the same output on 6 runs (md5 `1948acf9`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks a hash function and 8 to 307 keys. The hash functions are the real one, one with only 37 values (so most keys collide fully), one that keeps only the top 12 bits (deep paths), and one that keeps 7 scattered bits. A run then makes 1 to 200 changes: a put (60%) or a remove of a random key.
  - **The model** is a `TreeMap`, copied whenever a version is kept.
  - **Checked after every change:** the size, every key's value, three absent keys, the iteration (every entry exactly once), the **shape** (the tree must be identical to one freshly built from the model's entries in key order), `equals` against that fresh map, and `hashCode` against the model's. A random old version (of up to the last 8 kept) is re-checked against its copy of the model.
  - 2,000 runs made 202,806 changes (121,514 puts, 81,292 removes) and re-checked an old version 196,930 times.
  - The runs go in parallel on the box's CPUs. Each seed's run is independent and writes only its own result, so the output is the same on every run.
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off. A harmless variant is a switch that changes the code but not the behaviour.
- **What I simplified, on purpose:**
  - **`put` walks the tree twice:** once (`containsKey`) to know whether the size grows, once to change it. A production version returns that from the single walk; the timed `put` pays for both.
  - **Iteration builds a list** of all entries first; a real iterator keeps a stack of positions.
  - **No transient (batch) mode:** Clojure's maps, as I know them, can be edited in place while being built and then frozen; here every change copies its path (section 11).
  - **Memory is estimated, not measured:** node and array sizes are added up from what I know of HotSpot's 64-bit layout with compressed references (12-byte object headers, 16-byte array headers, 4-byte references).
- **Things I changed after a run:**
  - **My first test 7 expected one level too many.** Keys whose hashes differ only in bits 30 and 31 share the first 6 levels (shifts 0 to 25) and split at the 7th node (shift 30), not an 8th. The test now checks that the four keys are found at the deepest level, split rather than in a collision node, which also holds for the 16-way variant.
  - **Two planted bugs survived the first tests:** "remove matches the slot, not the key" and "a lone collision node isn't lifted". The random runs caught them (1,707 and 95 failing runs), but no test did. Test 5 now removes an absent key whose slot holds another key, and test 6 removes the key that pushed a collision node down two levels.
  - **The first full run took 108 s,** too slow for my build's 60 s limit. The random runs now go in parallel and build the comparison map once per change, not twice. An experiment that re-walked all 308,023 nodes for each of 1,000 versions now walks only the new ones. The run takes about 10 s, and every number stayed the same.
- **What the runs showed:**
  - **Shallow:** 1,000,000 random keys sat at depth 4.64 on average (root = 1) in 308,023 nodes, an estimated 22.8 bytes an entry against 40.4 for a `HashMap` by the same rules.
  - **Cheap versions:** 1,000 versions, each one put after the last, created 4,618 new nodes in all (4.62 a version), where 1,000 full copies would be 308,023,000 nodes.
  - **The hash's low bits matter:** 100,000 keys that are multiples of 65,536 sat at depth 7.00 with the raw `hashCode` and 4.00 with the high bits folded into the low ones.
  - **Collisions degrade to lists:** with only 37 hash values, 10,000 keys made 43 nodes, about 270 keys a list.
  - **Timed:** with 100,000 keys, a persistent put cost 593–865 ns against 67–104 ns for `HashMap.put`, a get 76–98 ns against 13–17 ns, and a new version of a `HashMap` by copying it 3,865–4,508 µs.
- It builds on Day 10 (LRU and LFU caches: hash maps), Day 24 (undo and redo, which persistence makes trivial), Day 51 (MVCC: versions of data), Day 65 (Merkle trees, another tree of hashes with shared subtrees) and backend Day 23 (`HashMap` inside).

---

## 1. Words you need today
> **In one line:** persistent, path copying, structural sharing, trie, bitmap, bit count, collision node, canonical.
>
> **Picture:** a library catalogue kept as a tree of drawers. To change one card you copy that card's drawer and the chain of cabinets above it, and leave every other drawer where it is; yesterday's catalogue still points at the old drawer, so it stays exactly as it was.

- **Persistent data structure:** one whose operations return a new version and keep the old ones valid and unchanged. Not "saved to disk": the word is from Driscoll, Sarnak, Sleator and Tarjan (1989), as I know it.
- **Path copying:** copying the nodes on the path from the root to the change; everything else is shared.
- **Structural sharing:** two versions pointing at the same unchanged nodes.
- **Trie:** a tree where the path to a key is spelled by the key itself; here by 5-bit pieces of its hash.
- **Hash array mapped trie (HAMT):** Phil Bagwell's design (2001), as I know it: trie nodes that store only their used slots, located by a bitmap.
- **Bitmap and bit count:** bit s of `bitmap` says slot s is used; `bitCount(bitmap & (bit − 1))` counts the used slots below s, which is s's position in the packed array.
- **Collision node:** a list of the keys whose full hashes are equal.
- **Canonical shape:** one tree for one set of entries, whatever order they were added and removed in; CHAMP (Steindorfer and Vinju, 2015) made this a design goal, as I know it.

## 2. Requirements
> **In one line:** a map with values semantics: every change is a new version, old versions never change, and the same entries make the same tree.
>
> **Picture:** the catalogue's promise: "yesterday's catalogue is still on the shelf, unchanged, and two catalogues with the same cards have the same drawers."

- **Functional:** `PMap.empty(cfg)`, `get(k)` (null if absent), `containsKey(k)`, `put(k, v)`, `remove(k)`, `size()`, iteration, `equals`, `hashCode`; null keys and values rejected.
- **Guarantees:**
  - **An empty map** has size 0, and removing from it returns it unchanged (test 1).
  - **It is a map:** 1,000 puts are all found, absent keys aren't (test 2).
  - **Old versions never change** after later puts and removes (test 3).
  - **No-op changes return the same map:** putting an equal value (test 4), removing an absent key, even one whose slot holds another key (test 5).
  - **Collisions work:** ten keys with one hash code are all found and removable, and the last one goes back inline; removing a key that pushed a collision node down brings the tree back (test 6). Keys that differ only in the hash's top bits are found at the deepest level (test 7).
  - **Canonical:** putting 500 keys and removing 450 leaves the tree a fresh build of the 50 would make (test 8); two maps built in opposite orders have the same shape (test 12).
  - **Sharing:** a put into 100,000 entries creates at most 5 new nodes (test 9).
  - **Iteration** visits every entry once, including collision lists (test 10).
  - **Nulls rejected** (test 11); **`equals` and `hashCode`** follow `java.util.Map`'s rules (test 12).
- **Not required:** ordered iteration, a `java.util.Map` adapter, transient batch building, persistence to disk.

## 3. Entities and responsibilities
> **In one line:** two node kinds, a map wrapper, a configuration with the hash function, and the checker.
>
> **Picture:** the drawers, the cabinets, the list for cards that share a number, and the catalogue's front page.

- **`Node`:** the number of keys in its subtree.
- **`BNode`:** `bitmap` and `a` (key, value pairs or null, child); `index(bit)`.
- **`CNode`:** `hash` and `a` (key, value pairs with that hash).
- **Static functions:** `get`, `put`, `remove` (each returning the node itself when nothing changes), `pair` (the smallest subtree holding two keys), `only` (the one entry of a one-key subtree), and array helpers `with`, `insert`, `cut` that always copy.
- **`PMap`:** the root, the size and the `Cfg`; the public API, plus `shape()` and `nodes()` for the checks.
- **`Cfg`:** the `Hasher` and the bits per level (5).
- **The checker:** `suite` (12 tests), `randomRun` (the model check), `experiments`; `HARMLESS` and `MUTANTS` name the switches.

## 4. The flow
> **In one line:** read 5 bits a level; at the change, copy the path back up.
>
> **Picture:** walking down the cabinets by the digits of a card's number, then carrying copies back up.

1. **`get(k)`:** h = hash(k). At a bitmap node with shift s, bit = 1 << ((h >>> s) & 31). If the bit isn't set, the key is absent. Else i = bitCount(bitmap & (bit − 1)): an inline key is compared with `equals`; a child is searched with s + 5. A collision node compares every key with `equals`.
2. **`put(k, v)`:**
   - an unused slot: copy the node with the pair inserted at i;
   - the same key: return the node itself if the value is equal, else copy it with the new value;
   - a different key: copy the node with that slot replaced by `pair(s + 5, old, new)`, which builds bitmap nodes down to the first level where their slots differ, or a collision node if the hashes are equal;
   - a child: put into it, and copy this node pointing at the new child (or return this node if the child came back unchanged).
   - A collision node meeting a different hash first wraps itself in a one-slot bitmap node at the current level.
3. **`remove(k)`:** mirror of put. After removing from a child: if the child now holds one key, put that key inline here; if it is a bitmap node holding only a collision node, put the collision node here instead. That keeps the shape canonical.
4. **The map** records whether the size changes and wraps the new root; if the root came back unchanged, it returns itself.

## 5. APIs
> **In one line:** a small map API whose changes return maps, and the switches a planted bug flips.
>
> **Picture:** the catalogue's front desk.

- **Caller:** `get`, `containsKey`, `put`, `remove`, `size`, `iterator`, `equals`, `hashCode`.
- **For checks:** `shape()` (a string of the tree, collision lists sorted), `nodes()`.
- **In libraries, as I know them:** Clojure's `PersistentHashMap` is a HAMT with transients for batch building; Scala 2.13's immutable `HashMap` uses CHAMP; Vavr's `HashMap` is a HAMT for Java; the JDK has none, and `Map.copyOf` makes a full immutable copy; Guava's `ImmutableMap` is also a full copy, built once.

## 6. The key design decisions
> **In one line:** twelve decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the catalogue's rules, each written after a mix-up.

1. **The position is the count of used slots below the slot,** `bitCount(bitmap & (bit − 1))`. Counting every set bit points past the end of the array: `ArrayIndexOutOfBoundsException` (10 tests, 1,997 of 2,000 random runs).
2. **Copy, never write into a node.** Replacing a value in the old node's array changes every version that shares it: v1 had "changed" instead of "a5" in test 3 (1 test, 1,154 runs).
3. **A one-key subtree goes back inline.** Otherwise removing 9 of 10 colliding keys leaves a collision node with one key (test 6), and the tree after 450 removes isn't the one a fresh build gives (test 8; 2 tests, 1,040 runs). The map still answers correctly; the shape check is what catches it.
4. **A collision node alone in a bitmap node replaces it.** Without this, removing the key that pushed two colliding keys down two levels left `{10:{1:{0:C[a, b]}}}` instead of `{10:C[a, b]}` (test 6; 95 runs, the rarest).
5. **The size grows only for a new key.** Counting a replaced value as new gave 102 instead of 101 (tests 3 and 4, 1,725 runs).
6. **A collision node compares keys with `equals`.** Comparing hashes only returns the first key's value for every key in the list (4 tests, 919 runs).
7. **A collision node removes the pair it found.** Removing the next pair removes the wrong key (tests 6 and 8, 699 runs).
8. **Equal hashes make a collision node, not more levels.** Splitting them into bitmap nodes never ends: no level can tell them apart. Java's `>>>` uses only the low 5 bits of the shift count, so `hash >>> 35` is `hash >>> 3` and the levels repeat until `StackOverflowError` (4 tests, 920 runs).
9. **Remove checks the key in the slot.** Removing whatever sits in the slot deleted key 1 when asked to remove 33, which shares its slot at the root (test 5, 1,707 runs).
10. **`equals` compares values too.** Comparing keys only made two maps with a different value equal (test 12). No random run caught it, because they compare maps with the same values; only a test can.
11. **Iteration includes collision nodes.** Skipping them visited 0 of 300 entries in test 10, and `equals` (which iterates) then saw nothing to compare (tests 10 and 12, 920 runs).
12. **A new key in an occupied slot pushes both keys down.** Overwriting the other key loses it: key 0 was missing in test 2 (8 tests, 1,863 runs).
- **Harmless:** 16-way nodes (4 bits a level instead of 5: deeper trees, the same answers), `get` written as a loop instead of recursion, and adding a collision node's new pairs at the front (the order inside a list is free; the shape string sorts it). Each passed all 12 tests and all 2,000 random runs.

## 7. The full program
> **In one line:** the nodes, the map, the planted bugs, the tests, the model check and the experiments, in one file.
>
> **Picture:** the catalogue, its rule book and its auditor in one binder.

```java
import java.util.*; import java.util.function.*;

public class HamtLab {                                                          // a persistent hash map (a hash array mapped trie): every put and remove returns a new version that shares all untouched nodes with the old one
    static volatile String BUG = "";                                                   // the planted bug switched on for a mutant run ("" = the real design)
    static boolean bug(String name) { return BUG.equals(name); }
    interface Hasher { int hash(Object k); }
    static final Hasher SPREAD = k -> { int h = k.hashCode(); return h ^ (h >>> 16); };   // fold the high bits into the low ones, which the trie reads first
    record Cfg(Hasher h, int bits) { int mask() { return (1 << bits) - 1; } }
    static final Object NF = new Object();                                      // "not found", so a stored value can be anything non-null

    static abstract class Node { int keys; }                                    // keys: how many keys the subtree holds
    static final class BNode extends Node {                                     // up to 2^bits slots; a[2i] is a key (inline entry) or null (then a[2i+1] is a child node)
        final int bitmap; final Object[] a;
        BNode(int bitmap, Object[] a) { this.bitmap = bitmap; this.a = a; int n = 0; for (int i = 0; i < a.length; i += 2) n += a[i] != null ? 1 : ((Node) a[i + 1]).keys; keys = n; }
        int index(int bit) { return Integer.bitCount(bug("index counts every set bit, not only those below the slot") ? bitmap : bitmap & (bit - 1)); }
    }
    static final class CNode extends Node {                                     // keys whose full 32-bit hashes are equal: a flat list of pairs
        final int hash; final Object[] a; CNode(int hash, Object[] a) { this.hash = hash; this.a = a; keys = a.length / 2; }
    }
    static final BNode EMPTY = new BNode(0, new Object[0]);

    static Object get(Node n, int hash, Object key, int shift, Cfg c) {
        if (bug("get is a loop, not recursion")) {                              // harmless variant: the same walk as a loop
            while (true) {
                if (n instanceof CNode cn) { for (int i = 0; i < cn.a.length; i += 2) if (cn.a[i].equals(key)) return cn.a[i + 1]; return NF; }
                BNode b = (BNode) n; int bit = 1 << ((hash >>> shift) & c.mask()); if ((b.bitmap & bit) == 0) return NF; int i = 2 * b.index(bit);
                if (b.a[i] == null) { n = (Node) b.a[i + 1]; shift += c.bits(); continue; } return b.a[i].equals(key) ? b.a[i + 1] : NF;
            }
        }
        if (n instanceof CNode cn) {
            if (bug("a collision node's get compares hashes, not keys")) return cn.hash == hash ? cn.a[1] : NF;
            for (int i = 0; i < cn.a.length; i += 2) if (cn.a[i].equals(key)) return cn.a[i + 1]; return NF;
        }
        BNode b = (BNode) n; int bit = 1 << ((hash >>> shift) & c.mask()); if ((b.bitmap & bit) == 0) return NF;
        int i = 2 * b.index(bit);
        if (b.a[i] == null) return get((Node) b.a[i + 1], hash, key, shift + c.bits(), c);
        return b.a[i].equals(key) ? b.a[i + 1] : NF;
    }
    static Object[] with(Object[] a, int i, Object x, Object y) { Object[] b = a.clone(); b[i] = x; b[i + 1] = y; return b; }
    static Object[] insert(Object[] a, int i, Object x, Object y) { Object[] b = new Object[a.length + 2]; System.arraycopy(a, 0, b, 0, i); b[i] = x; b[i + 1] = y; System.arraycopy(a, i, b, i + 2, a.length - i); return b; }
    static Object[] cut(Object[] a, int i) { Object[] b = new Object[a.length - 2]; System.arraycopy(a, 0, b, 0, i); System.arraycopy(a, i + 2, b, i, a.length - i - 2); return b; }

    static Node pair(int shift, Object k1, Object v1, int h1, Object k2, Object v2, int h2, Cfg c) {   // the smallest subtree holding two keys
        if (h1 == h2 && !bug("equal hashes are split into bitmap nodes for ever")) return new CNode(h1, bug("a collision node adds new pairs at the front") ? new Object[] { k2, v2, k1, v1 } : new Object[] { k1, v1, k2, v2 });
        int s1 = (h1 >>> shift) & c.mask(), s2 = (h2 >>> shift) & c.mask();
        if (s1 == s2) return new BNode(1 << s1, new Object[] { null, pair(shift + c.bits(), k1, v1, h1, k2, v2, h2, c) });
        return s1 < s2 ? new BNode((1 << s1) | (1 << s2), new Object[] { k1, v1, k2, v2 }) : new BNode((1 << s1) | (1 << s2), new Object[] { k2, v2, k1, v1 });
    }
    static Node put(Node n, int hash, Object key, Object val, int shift, Cfg c) {   // returns n itself when nothing changes
        if (n instanceof CNode cn) {
            if (cn.hash != hash) return put(new BNode(1 << ((cn.hash >>> shift) & c.mask()), new Object[] { null, cn }), hash, key, val, shift, c);   // a different hash: wrap the list in a bitmap node at this level
            for (int i = 0; i < cn.a.length; i += 2) if (cn.a[i].equals(key)) return cn.a[i + 1].equals(val) ? cn : new CNode(hash, with(cn.a, i, key, val));
            return new CNode(hash, bug("a collision node adds new pairs at the front") ? insert(cn.a, 0, key, val) : insert(cn.a, cn.a.length, key, val));
        }
        BNode b = (BNode) n; int bit = 1 << ((hash >>> shift) & c.mask()), i = 2 * b.index(bit);
        if ((b.bitmap & bit) == 0) return new BNode(b.bitmap | bit, insert(b.a, i, key, val));
        Object k = b.a[i];
        if (k == null) { Node ch = (Node) b.a[i + 1], nc = put(ch, hash, key, val, shift + c.bits(), c); return nc == ch ? b : new BNode(b.bitmap, with(b.a, i, null, nc)); }
        if (k.equals(key)) {
            if (b.a[i + 1].equals(val)) return b;
            if (bug("put changes the old node's array in place")) { b.a[i + 1] = val; return new BNode(b.bitmap, b.a); }
            return new BNode(b.bitmap, with(b.a, i, key, val));
        }
        if (bug("a new key overwrites a different key in its slot")) return new BNode(b.bitmap, with(b.a, i, key, val));
        return new BNode(b.bitmap, with(b.a, i, null, pair(shift + c.bits(), k, b.a[i + 1], c.h().hash(k), key, val, hash, c)));   // two keys share the slot: push both one level down
    }
    static Node remove(Node n, int hash, Object key, int shift, Cfg c) {        // returns n itself when the key is absent
        if (n instanceof CNode cn) {
            if (cn.hash != hash) return cn;
            for (int i = 0; i < cn.a.length; i += 2) if (cn.a[i].equals(key)) return new CNode(hash, cut(cn.a, bug("a collision node removes the pair after the one asked for") && i + 2 < cn.a.length ? i + 2 : i));
            return cn;
        }
        BNode b = (BNode) n; int bit = 1 << ((hash >>> shift) & c.mask()); if ((b.bitmap & bit) == 0) return b;
        int i = 2 * b.index(bit); Object k = b.a[i];
        if (k == null) {
            Node ch = (Node) b.a[i + 1], nc = remove(ch, hash, key, shift + c.bits(), c); if (nc == ch) return b;
            if (nc.keys == 1 && !bug("a single remaining key isn't pulled up into its parent")) { Object[] e = only(nc); return new BNode(b.bitmap, with(b.a, i, e[0], e[1])); }   // canonical: a one-key subtree is an inline entry
            if (nc instanceof BNode nb && nb.a.length == 2 && nb.a[0] == null && nb.a[1] instanceof CNode lone && !bug("a lone collision node isn't lifted out of its bitmap node")) return new BNode(b.bitmap, with(b.a, i, null, lone));
            return new BNode(b.bitmap, with(b.a, i, null, nc));
        }
        if (!k.equals(key) && !bug("remove matches the slot, not the key")) return b;
        return new BNode(b.bitmap & ~bit, cut(b.a, i));
    }
    static Object[] only(Node n) { if (n instanceof CNode cn) return new Object[] { cn.a[0], cn.a[1] }; BNode b = (BNode) n; return b.a[0] != null ? new Object[] { b.a[0], b.a[1] } : only((Node) b.a[1]); }

    static final class PMap<K, V> implements Iterable<Map.Entry<K, V>> {
        final Node root; final int size; final Cfg c;
        PMap(Node root, int size, Cfg c) { this.root = root; this.size = size; this.c = c; }
        static <K, V> PMap<K, V> empty(Cfg c) { return new PMap<>(EMPTY, 0, c); }
        @SuppressWarnings("unchecked") V get(K key) { Object v = HamtLab.get(root, c.h().hash(Objects.requireNonNull(key)), key, 0, c); return v == NF ? null : (V) v; }
        boolean containsKey(K key) { return HamtLab.get(root, c.h().hash(Objects.requireNonNull(key)), key, 0, c) != NF; }
        PMap<K, V> put(K key, V val) {
            Objects.requireNonNull(key, "key"); Objects.requireNonNull(val, "value"); int h = c.h().hash(key);
            boolean had = containsKey(key); Node r = HamtLab.put(root, h, key, val, 0, c); if (r == root) return this;
            return new PMap<>(r, size + (had && !bug("size grows when a put replaces a value") ? 0 : 1), c);
        }
        PMap<K, V> remove(K key) { Node r = HamtLab.remove(root, c.h().hash(Objects.requireNonNull(key)), key, 0, c); return r == root ? this : new PMap<>(r, size - 1, c); }
        int size() { return size; }
        @SuppressWarnings("unchecked") public Iterator<Map.Entry<K, V>> iterator() { List<Map.Entry<K, V>> l = new ArrayList<>(); walk(root, (k, v) -> l.add(Map.entry((K) k, (V) v))); return l.iterator(); }
        static void walk(Node n, BiConsumer<Object, Object> f) {
            if (n instanceof CNode cn) { if (!bug("the iterator skips collision nodes")) for (int i = 0; i < cn.a.length; i += 2) f.accept(cn.a[i], cn.a[i + 1]); return; }
            BNode b = (BNode) n; for (int i = 0; i < b.a.length; i += 2) if (b.a[i] != null) f.accept(b.a[i], b.a[i + 1]); else walk((Node) b.a[i + 1], f);
        }
        @SuppressWarnings("unchecked") public boolean equals(Object o) {
            if (!(o instanceof PMap<?, ?> m) || m.size != size) return false;
            for (var e : this) { Object v = ((PMap<Object, Object>) m).get(e.getKey()); if (v == null || !(bug("equals compares keys only") || v.equals(e.getValue()))) return false; }
            return true;
        }
        public int hashCode() { int h = 0; for (var e : this) h += e.getKey().hashCode() ^ e.getValue().hashCode(); return h; }   // the java.util.Map rule: order doesn't matter
        String shape() { return shape(root); }
        static String shape(Node n) {                                           // the tree's structure, with a collision node's keys sorted (their order inside the node is free)
            if (n instanceof CNode cn) { List<String> ks = new ArrayList<>(); for (int i = 0; i < cn.a.length; i += 2) ks.add(cn.a[i] + "=" + cn.a[i + 1]); Collections.sort(ks); return "C" + ks; }
            BNode b = (BNode) n; StringBuilder sb = new StringBuilder("{"); int bits = b.bitmap, j = 0;
            while (bits != 0) { int s = Integer.numberOfTrailingZeros(bits); bits &= bits - 1; sb.append(s).append(':').append(b.a[j] != null ? b.a[j] + "=" + b.a[j + 1] : shape((Node) b.a[j + 1])).append(' '); j += 2; }
            return sb.append('}').toString();
        }
        int nodes() { return nodes(root); }
        static int nodes(Node n) { if (n instanceof CNode) return 1; BNode b = (BNode) n; int c = 1; for (int i = 0; i < b.a.length; i += 2) if (b.a[i] == null) c += nodes((Node) b.a[i + 1]); return c; }
    }
    static Cfg cfg(Hasher h) { return new Cfg(h, bug("16-way nodes (4-bit chunks) instead of 32-way") ? 4 : 5); }
    static <K, V> PMap<K, V> empty(Hasher h) { return PMap.empty(cfg(h)); }

    // ---------------------------------------------------------------- tests
    static final String[] MUTANTS = { "index counts every set bit, not only those below the slot", "put changes the old node's array in place", "a single remaining key isn't pulled up into its parent",
        "a lone collision node isn't lifted out of its bitmap node", "size grows when a put replaces a value", "a collision node's get compares hashes, not keys", "a collision node removes the pair after the one asked for",
        "equal hashes are split into bitmap nodes for ever", "remove matches the slot, not the key", "equals compares keys only", "the iterator skips collision nodes", "a new key overwrites a different key in its slot" };
    static final String[] HARMLESS = { "16-way nodes (4-bit chunks) instead of 32-way", "get is a loop, not recursion", "a collision node adds new pairs at the front" };
    record K(String name, int h) { public int hashCode() { return h; } }        // a key with a chosen hashCode, to force collisions
    static final Hasher RAW = Object::hashCode;
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String got; try { got = body.get(); } catch (RuntimeException | StackOverflowError e) { got = e.getClass().getSimpleName(); }
        if (got == null) passed++; else failed++; if (!quiet) System.out.println("  " + (got == null ? "PASS " : "FAIL ") + name + (got == null ? "" : "  got: " + got));
    }
    static <K, V> PMap<K, V> build(Hasher h, Map<K, V> m) { PMap<K, V> p = empty(h); for (var e : m.entrySet()) p = p.put(e.getKey(), e.getValue()); return p; }
    static void suite() {
        test("1. empty map: size 0, get null, remove returns the same map", () -> { PMap<Long, Long> m = empty(SPREAD); return m.size() == 0 && m.get(5L) == null && m.remove(5L) == m ? null : "wrong"; });
        test("2. 1,000 puts: every key found with its value, size 1,000, absent keys null", () -> {
            PMap<Long, Long> m = empty(SPREAD); for (long i = 0; i < 1_000; i++) m = m.put(i * 7919, i);
            for (long i = 0; i < 1_000; i++) if (!Long.valueOf(i).equals(m.get(i * 7919)) || m.get(i * 7919 + 1) != null) return "key " + i; return m.size() == 1_000 ? null : "size " + m.size(); });
        test("3. old versions don't change: v1 keeps its entries after v2 = v1.put(..) and v3 = v2.remove(..)", () -> {
            PMap<Long, String> v1 = empty(SPREAD); for (long i = 0; i < 100; i++) v1 = v1.put(i, "a" + i);
            PMap<Long, String> v2 = v1.put(5L, "changed").put(1_000L, "new"), v3 = v2.remove(7L);
            return v1.get(5L).equals("a5") && v1.get(1_000L) == null && v1.size() == 100 && v2.get(7L).equals("a7") && v2.size() == 101 && v3.get(7L) == null && v3.size() == 100 && v3.get(5L).equals("changed") ? null : "v1 " + v1.get(5L) + " " + v1.size() + ", v2 " + v2.get(7L) + " " + v2.size() + ", v3 " + v3.size(); });
        test("4. replacing a value keeps the size; putting an equal value returns the same map", () -> {
            PMap<String, Integer> m = PMap.<String, Integer>empty(cfg(SPREAD)).put("a", 1).put("b", 2); PMap<String, Integer> r = m.put("a", 3);
            return r.size() == 2 && r.get("a") == 3 && m.put("b", 2) == m ? null : "size " + r.size(); });
        test("5. removing an absent key returns the same map, even one whose slot holds another key; removing a present one shrinks it", () -> {
            PMap<Integer, Integer> m = empty(SPREAD); for (int i = 0; i < 50; i++) m = m.put(i, i); PMap<Integer, Integer> r = m.remove(10);
            PMap<Integer, Integer> one = PMap.<Integer, Integer>empty(cfg(SPREAD)).put(1, 1);   // 33 lands in key 1's slot at the root
            return m.remove(99) == m && one.remove(33) == one && one.remove(33).get(1) == 1 && r.size() == 49 && r.get(10) == null && r.get(11) == 11 ? null : "size " + r.size() + ", one " + one.remove(33).size(); });
        test("6. ten keys with one hashCode: all found, each removable, and the last one back inline", () -> {
            PMap<K, Integer> m = empty(RAW); for (int i = 0; i < 10; i++) m = m.put(new K("k" + i, 42), i);
            for (int i = 0; i < 10; i++) if (m.get(new K("k" + i, 42)) != i) return "get k" + i;
            PMap<K, Integer> r = m; for (int i = 0; i < 9; i++) { r = r.remove(new K("k" + i, 42)); if (r.size() != 9 - i || r.get(new K("k9", 42)) != 9) return "remove k" + i + " size " + r.size(); }
            if (!r.shape().equals("{10:K[name=k9, h=42]=9 }")) return r.shape();
            PMap<K, Integer> two = PMap.<K, Integer>empty(cfg(RAW)).put(new K("a", 42), 1).put(new K("b", 42), 2), three = two.put(new K("c", 42 + 1024), 3);   // c shares 42's first two slots
            return three.remove(new K("c", 42 + 1024)).shape().equals(two.shape()) ? null : "after removing c: " + three.remove(new K("c", 42 + 1024)).shape() + " vs " + two.shape(); });
        test("7. keys whose hashes differ only in their top bits: found at depth 7, and removable", () -> {
            PMap<K, Integer> m = empty(RAW); int[] hs = { 0, 1 << 30, 2 << 30, 3 << 30 }; for (int i = 0; i < 4; i++) m = m.put(new K("t" + i, hs[i]), i);
            for (int i = 0; i < 4; i++) if (m.get(new K("t" + i, hs[i])) != i) return "get t" + i;
            long[] hist = new long[12]; depths(m.root, 1, hist); int deepest = 0; for (int d = 0; d < 12; d++) if (hist[d] > 0) deepest = d;
            return hist[deepest] == 4 && deepest == 1 + (31 / m.c.bits()) && !m.shape().contains("C[") && m.remove(new K("t2", 2 << 30)).size() == 3 ? null : "depth " + deepest + ": " + m.shape(); });
        test("8. canonical form: put 500 keys, remove 450, and the tree equals one built from the 50 left", () -> {
            Hasher h = k -> (int) ((Long) k % 97) << 3;                         // many full collisions and shared prefixes
            PMap<Long, Long> m = empty(h); TreeMap<Long, Long> left = new TreeMap<>();
            for (long i = 0; i < 500; i++) m = m.put(i, i * i); for (long i = 0; i < 500; i++) if (i % 10 != 3) m = m.remove(i); else left.put(i, i * i);
            String a = m.shape(), b = build(h, left).shape(); return a.equals(b) && m.size() == 50 ? null : "shapes differ, sizes " + m.size(); });
        test("9. structural sharing: a put into 100,000 entries creates at most 5 new nodes and shares the rest", () -> {
            PMap<Long, Long> m = empty(SPREAD); for (long i = 0; i < 100_000; i++) m = m.put(i, i);
            PMap<Long, Long> m2 = m.put(123_456_789L, 1L); Set<Node> old = Collections.newSetFromMap(new IdentityHashMap<>()); collect(m.root, old);
            Set<Node> now = Collections.newSetFromMap(new IdentityHashMap<>()); collect(m2.root, now); int fresh = 0; for (Node x : now) if (!old.contains(x)) fresh++;
            return fresh <= 5 && now.size() - fresh >= old.size() - 5 ? null : fresh + " new nodes of " + now.size(); });
        test("10. iteration visits every entry once, including collision nodes", () -> {
            PMap<K, Integer> m = empty(RAW); for (int i = 0; i < 300; i++) m = m.put(new K("x" + i, i % 40), i); Map<K, Integer> seen = new HashMap<>();
            for (var e : m) if (seen.put(e.getKey(), e.getValue()) != null) return "twice " + e.getKey();
            return seen.size() == 300 && m.size() == 300 ? null : "visited " + seen.size(); });
        test("11. null keys and null values are rejected", () -> {
            PMap<String, String> m = empty(SPREAD); int n = 0; try { m.put(null, "x"); } catch (NullPointerException e) { n++; } try { m.put("x", null); } catch (NullPointerException e) { n++; }
            try { m.get(null); } catch (NullPointerException e) { n++; } return n == 3 ? null : n + " of 3 rejected"; });
        test("12. equals and hashCode: insertion order doesn't matter, values do", () -> {
            PMap<K, Integer> a = empty(RAW), b = empty(RAW), c = empty(RAW);
            for (int i = 0; i < 200; i++) { a = a.put(new K("e" + i, i % 13), i); b = b.put(new K("e" + (199 - i), (199 - i) % 13), 199 - i); c = c.put(new K("e" + i, i % 13), i == 77 ? -1 : i); }
            return a.equals(b) && a.hashCode() == b.hashCode() && !a.equals(c) && a.shape().equals(b.shape()) ? null : "a=b " + a.equals(b) + ", a=c " + a.equals(c); });
    }
    static void fresh(Node n, Set<Node> old, List<Node> out) { if (old.contains(n)) return; out.add(n); if (n instanceof BNode b) for (int i = 0; i < b.a.length; i += 2) if (b.a[i] == null) fresh((Node) b.a[i + 1], old, out); }   // a shared node's whole subtree is shared
    static void collect(Node n, Set<Node> s) { s.add(n); if (n instanceof BNode b) for (int i = 0; i < b.a.length; i += 2) if (b.a[i] == null) collect((Node) b.a[i + 1], s); }
    static int failsOf(String mutant) { BUG = mutant; quiet = true; int f0 = failed, p0 = passed; suite(); int f = failed - f0; failed = f0; passed = p0; quiet = false; BUG = ""; return f; }

    // ---------------------------------------------------------------- random runs against a model (a TreeMap per version)
    static String randomRun(long seed, long[] stats) {                         // stats: steps, puts, removes, old versions re-checked
        SplittableRandom r = new SplittableRandom(seed); int hk = r.nextInt(4); int range = 8 + r.nextInt(300);
        Hasher h = switch (hk) { case 0 -> SPREAD; case 1 -> k -> (int) ((Long) k % 37); case 2 -> k -> (int) ((Long) k * 2_654_435_761L) << 20; default -> k -> Long.hashCode((Long) k) & 0x8421_0841; };
        PMap<Long, Integer> m = empty(h); TreeMap<Long, Integer> model = new TreeMap<>(); List<PMap<Long, Integer>> vs = new ArrayList<>(); List<TreeMap<Long, Integer>> ms = new ArrayList<>();
        int steps = 1 + r.nextInt(200);
        try {
            for (int s = 0; s < steps; s++) {
                long k = r.nextInt(range); double u = r.nextDouble(); stats[0]++;
                if (u < 0.6) { int v = r.nextInt(10); m = m.put(k, v); model.put(k, v); stats[1]++; } else { m = m.remove(k); model.remove(k); stats[2]++; }
                if (m.size() != model.size()) return "step " + s + ": size " + m.size() + " vs " + model.size();
                for (var e : model.entrySet()) if (!e.getValue().equals(m.get(e.getKey()))) return "step " + s + ": get " + e.getKey();
                for (int t = 0; t < 3; t++) { long a = range + r.nextInt(range + 1); if (m.get(a) != null) return "step " + s + ": absent key " + a + " found"; }
                TreeMap<Long, Integer> it = new TreeMap<>(); for (var e : m) if (it.put(e.getKey(), e.getValue()) != null) return "step " + s + ": iterated twice " + e.getKey();
                if (!it.equals(model)) return "step " + s + ": iteration differs";
                PMap<Long, Integer> fresh = build(h, model);                    // the same entries put in key order
                if (!m.shape().equals(fresh.shape())) return "step " + s + ": not canonical";
                if (!m.equals(fresh) || m.hashCode() != model.hashCode()) return "step " + s + ": equals/hashCode";
                if (r.nextInt(4) == 0) { vs.add(m); ms.add(new TreeMap<>(model)); if (vs.size() > 8) { vs.remove(0); ms.remove(0); } }
                if (!vs.isEmpty()) { int j = r.nextInt(vs.size()); PMap<Long, Integer> old = vs.get(j); stats[3]++; TreeMap<Long, Integer> om = ms.get(j);
                    if (old.size() != om.size()) return "step " + s + ": an old version's size changed";
                    for (var e : om.entrySet()) if (!e.getValue().equals(old.get(e.getKey()))) return "step " + s + ": an old version changed at " + e.getKey(); }
            }
        } catch (RuntimeException | StackOverflowError e) { return e.getClass().getSimpleName(); }
        return null;
    }

    // ---------------------------------------------------------------- experiments
    static double depthSum; static long entries;
    static void depths(Node n, int d, long[] hist) {
        if (n instanceof CNode cn) { hist[Math.min(d, hist.length - 1)] += cn.keys; return; }
        BNode b = (BNode) n; for (int i = 0; i < b.a.length; i += 2) if (b.a[i] != null) hist[Math.min(d, hist.length - 1)]++; else depths((Node) b.a[i + 1], d + 1, hist);
    }
    static long refsBytes(Node n) {                                             // estimated bytes, as I know HotSpot's 64-bit layout: 12-byte object headers, 16-byte array headers, 4-byte references, padded to 8
        if (n instanceof CNode cn) return pad(12 + 4 + 4 + 4) + pad(16 + 4L * cn.a.length);
        BNode b = (BNode) n; long s = pad(12 + 4 + 4 + 4) + pad(16 + 4L * b.a.length); for (int i = 0; i < b.a.length; i += 2) if (b.a[i] == null) s += refsBytes((Node) b.a[i + 1]); return s;
    }
    static long pad(long x) { return (x + 7) / 8 * 8; }
    static void experiments() {
        System.out.println("depth of 1,000,000 random Long keys (root = depth 1):");
        SplittableRandom r = new SplittableRandom(811); PMap<Long, Long> m = empty(SPREAD); for (int i = 0; i < 1_000_000; i++) m = m.put(r.nextLong(), 1L);
        long[] hist = new long[9]; depths(m.root, 1, hist); double avg = 0; StringBuilder sb = new StringBuilder("  "); for (int d = 1; d < 9; d++) { if (hist[d] > 0) sb.append(String.format("depth %d: %,d  ", d, hist[d])); avg += d * hist[d]; }
        System.out.println(sb + String.format("| average %.2f, log32(1,000,000) = %.2f", avg / m.size(), Math.log(1e6) / Math.log(32)));
        System.out.printf("  %,d nodes; estimated %,d bytes of nodes and arrays = %.1f bytes an entry, before the keys and values themselves%n", m.nodes(), refsBytes(m.root), refsBytes(m.root) / (double) m.size());
        long table = Integer.highestOneBit((int) (m.size() / 0.75) - 1) << 1;   // a HashMap's table: the next power of two above size / 0.75
        System.out.printf("  a HashMap of the same entries, by the same rules: %,d entry objects x 32 bytes + a table of %,d references = %.1f bytes an entry%n", m.size(), table, (32.0 * m.size() + pad(16 + 4 * table)) / m.size());
        Set<Node> old = Collections.newSetFromMap(new IdentityHashMap<>()); collect(m.root, old);
        int[] fresh = new int[1]; long[] arr = new long[1]; PMap<Long, Long> v = m;
        for (int t = 0; t < 1_000; t++) { PMap<Long, Long> nv = v.put(r.nextLong(), 2L); List<Node> now = new ArrayList<>(); fresh(nv.root, old, now); for (Node x : now) { fresh[0]++; arr[0] += x instanceof BNode b ? b.a.length : 0; } old.addAll(now); v = nv; }
        System.out.printf("1,000 versions, each one put after the last: %,d new nodes in all (%.2f a version, %.1f array slots each); 1,000 full copies would be %,d nodes%n", fresh[0], fresh[0] / 1000.0, arr[0] / (double) fresh[0], 1000L * m.nodes());
        System.out.println("keys that are multiples of 65,536 (Integer hashCode = the value; 100,000 keys): average depth with the raw hashCode against the spread one");
        for (Hasher h : new Hasher[] { RAW, SPREAD }) { PMap<Integer, Integer> q = empty(h); for (int i = 0; i < 100_000; i++) q = q.put(i << 16, i); long[] hs = new long[9]; depths(q.root, 1, hs); double a = 0; for (int d = 1; d < 9; d++) a += d * hs[d];
            System.out.printf("  %-6s average depth %.2f, %,d nodes%n", h == RAW ? "raw" : "spread", a / q.size(), q.nodes()); }
        System.out.println("hashCodes with only 37 values (k % 37), 10,000 keys: lookups scan collision lists");
        PMap<Long, Integer> c = empty(k -> (int) ((Long) k % 37)); for (long i = 0; i < 10_000; i++) c = c.put(i, 0); long[] hc = new long[9]; depths(c.root, 1, hc);
        System.out.printf("  %,d nodes for %,d keys; about %d keys per collision list%n", c.nodes(), c.size(), c.size() / 37);
    }

    static String[] runs(long[][] st) {                                         // the 2,000 seeds in parallel; each run is independent and its result goes to its own slot, so the output doesn't depend on the threads
        String[] res = new String[2_001]; java.util.stream.IntStream.rangeClosed(1, 2_000).parallel().forEach(sd -> res[sd] = randomRun(sd, st[sd])); return res;
    }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) {
            int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][4]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd + ": " + res[sd]; }
            System.out.printf("  %-60s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first);
        }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][4]; String[] res = runs(st); long[] stats = new long[4]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 4; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (4 hash functions incl. heavy collisions; 8-307 keys; 1-200 puts and removes): real design fails %d of 2,000%n", realBad);
        System.out.printf("  steps %,d (puts %,d, removes %,d); old versions re-checked %,d%n", stats[0], stats[1], stats[2], stats[3]);
        System.out.println("variants that look like bugs but never broke a test or a random run:");
        for (String mu : HARMLESS) { int fails = failsOf(mu); BUG = mu; String[] hr = runs(new long[2_001][4]); BUG = ""; int bad = 0; for (int sd = 1; sd <= 2_000; sd++) if (hr[sd] != null) bad++;
            System.out.printf("  %-60s %d failing tests, fails %d of 2,000%n", mu, fails, bad); }
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. empty map: size 0, get null, remove returns the same map
  PASS 2. 1,000 puts: every key found with its value, size 1,000, absent keys null
  PASS 3. old versions don't change: v1 keeps its entries after v2 = v1.put(..) and v3 = v2.remove(..)
  PASS 4. replacing a value keeps the size; putting an equal value returns the same map
  PASS 5. removing an absent key returns the same map, even one whose slot holds another key; removing a present one shrinks it
  PASS 6. ten keys with one hashCode: all found, each removable, and the last one back inline
  PASS 7. keys whose hashes differ only in their top bits: found at depth 7, and removable
  PASS 8. canonical form: put 500 keys, remove 450, and the tree equals one built from the 50 left
  PASS 9. structural sharing: a put into 100,000 entries creates at most 5 new nodes and shares the rest
  PASS 10. iteration visits every entry once, including collision nodes
  PASS 11. null keys and null values are rejected
  PASS 12. equals and hashCode: insertion order doesn't matter, values do
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  index counts every set bit, not only those below the slot    killed by 10 tests | random runs: fails 1,997 of 2,000; first: seed 1: ArrayIndexOutOfBoundsException
  put changes the old node's array in place                    killed by 1 test  | random runs: fails 1,154 of 2,000; first: seed 2: step 41: an old version changed at 4
  a single remaining key isn't pulled up into its parent       killed by 2 tests | random runs: fails 1,040 of 2,000; first: seed 1: step 47: not canonical
  a lone collision node isn't lifted out of its bitmap node    killed by 1 test  | random runs: fails    95 of 2,000; first: seed 25: step 20: not canonical
  size grows when a put replaces a value                       killed by 2 tests | random runs: fails 1,725 of 2,000; first: seed 1: step 25: size 18 vs 17
  a collision node's get compares hashes, not keys             killed by 4 tests | random runs: fails   919 of 2,000; first: seed 1: step 10: get 101
  a collision node removes the pair after the one asked for    killed by 2 tests | random runs: fails   699 of 2,000; first: seed 1: step 64: get 101
  equal hashes are split into bitmap nodes for ever            killed by 4 tests | random runs: fails   920 of 2,000; first: seed 1: StackOverflowError
  remove matches the slot, not the key                         killed by 1 test  | random runs: fails 1,707 of 2,000; first: seed 1: step 7: size 5 vs 6
  equals compares keys only                                    killed by 1 test  | random runs: fails     0 of 2,000; first: -
  the iterator skips collision nodes                           killed by 2 tests | random runs: fails   920 of 2,000; first: seed 1: step 9: iteration differs
  a new key overwrites a different key in its slot             killed by 8 tests | random runs: fails 1,863 of 2,000; first: seed 1: step 9: get 43
  12/12 mutants killed
random runs (4 hash functions incl. heavy collisions; 8-307 keys; 1-200 puts and removes): real design fails 0 of 2,000
  steps 202,806 (puts 121,514, removes 81,292); old versions re-checked 196,930
variants that look like bugs but never broke a test or a random run:
  16-way nodes (4-bit chunks) instead of 32-way                0 failing tests, fails 0 of 2,000
  get is a loop, not recursion                                 0 failing tests, fails 0 of 2,000
  a collision node adds new pairs at the front                 0 failing tests, fails 0 of 2,000
depth of 1,000,000 random Long keys (root = depth 1):
  depth 4: 385,610  depth 5: 584,731  depth 6: 28,939  depth 7: 720  | average 4.64, log32(1,000,000) = 3.99
  308,023 nodes; estimated 22,785,096 bytes of nodes and arrays = 22.8 bytes an entry, before the keys and values themselves
  a HashMap of the same entries, by the same rules: 1,000,000 entry objects x 32 bytes + a table of 2,097,152 references = 40.4 bytes an entry
1,000 versions, each one put after the last: 4,618 new nodes in all (4.62 a version, 50.9 array slots each); 1,000 full copies would be 308,023,000 nodes
keys that are multiples of 65,536 (Integer hashCode = the value; 100,000 keys): average depth with the raw hashCode against the spread one
  raw    average depth 7.00, 16,916 nodes
  spread average depth 4.00, 33,825 nodes
hashCodes with only 37 values (k % 37), 10,000 keys: lookups scan collision lists
  43 nodes for 10,000 keys; about 270 keys per collision list
```

- **Depth:** 1,000,000 random keys need log₃₂ 1,000,000 = 3.99 levels if nodes were full; nodes near the leaves are sparse, so entries sat at 4.64 on average, and 720 at depth 7.
- **Memory:** 308,023 nodes, an estimated 22.8 bytes an entry for nodes and arrays; a `HashMap` by the same rules, about 40.4 (a 32-byte entry object per key plus its table). The keys and values themselves are extra in both.
- **Versions:** 1,000 single-put versions created 4.62 new nodes each, about the depth, with 50.9 array slots per new node on average (the root alone has 64). Copies of the whole map would have been 308 million nodes.
- **Hash quality:** keys that are multiples of 65,536 have hash codes whose low 16 bits are all 0; the first three levels then have one used slot each, and entries sat at depth 7.00. Folding the high bits into the low ones (`h ^ (h >>> 16)`, as `HashMap` does) put them at 4.00.
- **Collisions:** 37 hash values for 10,000 keys made 43 nodes: the root, 5 bitmap nodes for the values that share a root slot, and 37 lists of about 270 keys, each searched with `equals`.

## 8. How the built-in pieces work inside
> **In one line:** bit counting, unsigned shifts, array copies and identity sets.
>
> **Picture:** the catalogue's tools: a counting stamp, a drawer copier, a tag that says "this exact drawer".

- **`Integer.bitCount`:** the number of 1 bits; as I know HotSpot, it compiles to the CPU's `popcnt` instruction, so finding a slot's position is one instruction.
- **`>>>` and the shift count:** for an `int`, Java uses only the low 5 bits of the shift count (JLS 15.19), so a trie must stop splitting before the shift passes 31; equal hashes stop it here.
- **`Object[].clone()` and `System.arraycopy`:** a node copy is one array copy of up to 64 references.
- **`Collections.newSetFromMap(new IdentityHashMap<>())`:** a set that compares by `==`, used to count which nodes two versions share; `equals` would call different nodes with equal contents the same.
- **`Objects.requireNonNull`:** throws `NullPointerException` for a null key or value, as `Map.of` does.
- **`IntStream.rangeClosed(1, 2_000).parallel()`:** runs the random checks on all CPUs; each writes its own array slot, so the result doesn't depend on the scheduling.

## 9. Dry run of three tests
> **In one line:** follow the bits by hand.
>
> **Picture:** the catalogue clerk showing her working on a chalkboard.

- **Test 7, hashes 0, 2^30, 2^31 and 3 × 2^30:** their bits 0 to 29 are all 0, so the levels at shifts 0, 5, 10, 15, 20 and 25 each read slot 0 for all four: a chain of six one-slot nodes. At shift 30, `(h >>> 30) & 31` is 0, 1, 2 and 3: four inline entries in the 7th node. The test reads the deepest level from the depth histogram (7) and checks that all four are there, with no collision node.
- **Test 6, ten keys with hash 42:** the first two meet at slot 42 & 31 = 10 of the root; their hashes are equal, so `pair` makes a collision node there at once, and the next eight join its list. Removing nine of them shrinks the list to one key; the parent sees a one-key child and puts it inline: `{10:K[name=k9, h=42]=9 }`. Then a, b (hash 42) and c (hash 42 + 1,024): c shares slot 10 at the root and slot (42 >>> 5) & 31 = 1 at the next level, and differs at shift 10 (0 against 1). Putting c wraps the list in bitmap nodes down to that level. Removing c leaves a bitmap node holding only the list; it is lifted twice, back to `{10:C[a, b]}`.
- **Test 9, a put into 100,000 entries:** the new key's path is about 4 nodes deep. The put copies those nodes, and the copies point at the same children as the originals except along the path. Counting by identity, at most 5 nodes of the new version aren't in the old one, and every other node is shared.

## 10. Concurrency and time: the cost of persistence, timed
> **In one line:** several times slower per operation than `HashMap`, thousands of times cheaper than copying for a new version, and safe to share between threads.
>
> **Picture:** a clerk who copies a few drawers for every change, against one who edits in place, against one who photocopies the whole catalogue.

```java
import java.util.*;

public class HamtTimed {                                                        // timed: the persistent map against HashMap for gets, puts, and "a new version per change"
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    public static void main(String[] a) {
        int n = 100_000; SplittableRandom r = new SplittableRandom(812); Long[] keys = new Long[n]; for (int i = 0; i < n; i++) keys[i] = r.nextLong();
        Long[] probe = new Long[n]; for (int i = 0; i < n; i++) probe[i] = keys[r.nextInt(n)];
        double[][] t = new double[5][5]; long sink = 0;
        for (int rep = -2; rep < 5; rep++) {                                    // 2 untimed warm-up rounds, then 5 timed
            long t0 = System.nanoTime(); HamtLab.PMap<Long, Long> p = HamtLab.empty(HamtLab.SPREAD); for (Long k : keys) p = p.put(k, k);
            long t1 = System.nanoTime(); HashMap<Long, Long> h = new HashMap<>(); for (Long k : keys) h.put(k, k);
            long t2 = System.nanoTime(); for (Long k : probe) sink += p.get(k);
            long t3 = System.nanoTime(); for (Long k : probe) sink += h.get(k);
            long t4 = System.nanoTime(); HashMap<Long, Long> cow = h; for (int i = 0; i < 200; i++) { HashMap<Long, Long> c = new HashMap<>(cow); c.put((long) i, 1L); cow = c; }   // copy-on-write: a new version per change
            long t5 = System.nanoTime();
            if (rep >= 0) { t[0][rep] = (t1 - t0) / (double) n; t[1][rep] = (t2 - t1) / (double) n; t[2][rep] = (t3 - t2) / (double) n; t[3][rep] = (t4 - t3) / (double) n; t[4][rep] = (t5 - t4) / 200.0 / 1000; sink += cow.size(); }
        }
        System.out.printf("%,d random Long keys (median of 5):%n", n);
        System.out.printf("  put, a new version each time: persistent map %.0f ns; HashMap.put (changes the map) %.0f ns%n", median(t[0]), median(t[1]));
        System.out.printf("  get: persistent map %.0f ns; HashMap %.0f ns%n", median(t[2]), median(t[3]));
        System.out.printf("  a new version of a %,d-entry HashMap by copying it, then one put: %.0f us%n", n, median(t[4]));
        System.out.println("(checksum " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
100,000 random Long keys (median of 5):
  put, a new version each time: persistent map 598 ns; HashMap.put (changes the map) 67 ns
  get: persistent map 84 ns; HashMap 13 ns
  a new version of a 100,000-entry HashMap by copying it, then one put: 3949 us
(checksum true)
```

- **Over 7 runs, 100,000 random `Long` keys:**

  | Operation | Persistent map | `HashMap` |
  |---|---|---|
  | put (persistent: a new version) | 593–865 ns | 67–104 ns |
  | get | 76–98 ns | 13–17 ns |
  | a new version with one change | 593–865 ns | 3,865–4,508 µs (copy, then put) |

- **Why slower:** a get follows 4 to 5 pointers through separate arrays, each a likely cache miss, where `HashMap` reads one table slot and one entry. A put also allocates about 5 nodes and their arrays, and here walks the tree twice (see the notes at the top).
- **Why it can still win:** when you need versions (snapshots, undo, a consistent view for each request), the alternative is a full copy: 3,865–4,508 µs per change for 100,000 entries, thousands of times the persistent put.
- **Threads:** a version never changes after it is built, so any number of threads can read it without locks once it is safely published. The map's and the nodes' references are final; each node's key count is a plain field set in its constructor, so publish versions through a `volatile` field or an `AtomicReference` (which order the writes before the read), or make that field final too in production code. Writers coordinate on one thing only: which version is current, for example an `AtomicReference<PMap>` updated with compare-and-set, retrying on conflict (backend Day 34).

## 11. Extensibility: likely follow-ups
> **In one line:** transients, CHAMP's layout, sets, ordered maps, and diffing.
>
> **Picture:** the catalogue's next edition.

- **Transient batch building:** give nodes an owner token; while building, a node owned by the current builder is edited in place, and freezing the map clears the owner. Bulk loads then allocate once per node, not once per put (Clojure's transients, as I know them).
- **CHAMP layout:** two bitmaps per node, one for inline entries and one for children, with entries packed first and children last. That saves the null markers and speeds iteration and equality (Steindorfer and Vinju), as I know it.
- **A persistent set:** the same trie with keys only.
- **Ordered persistent maps:** persistent red-black trees or B-trees, copying a path of O(log n) nodes.
- **Diffing two versions:** walk both trees together and skip every shared node by identity; a diff of two versions that share almost everything is almost free, the same idea as Day 65's Merkle trees.
- **Better collision handling:** for keys that are `Comparable`, keep a collision list sorted, or as a small tree (as `HashMap` does with tree bins).

## 12. Common mistakes
> **In one line:** each of these appeared in today's runs.
>
> **Picture:** the catalogue clerks' mix-ups.

1. **Writing into a shared node** (an old version changed).
2. **Counting every set bit for the position** (`ArrayIndexOutOfBoundsException`).
3. **Splitting equal hashes for ever** (`StackOverflowError`, because `>>>` wraps at 32).
4. **Comparing hashes instead of keys in a collision list** (every key gets the first key's value).
5. **Removing whatever is in the slot** (key 1 removed when asked for 33).
6. **Not shrinking the tree back on remove** (correct answers, a non-canonical shape, and equal maps with different trees).
7. **Counting a replaced value as a new entry** (size 102 instead of 101).
8. **An `equals` that ignores values**, which no random run with equal values catches.
9. **Expecting my own test to be right** (test 7 expected one level too many).
10. **Using a raw `hashCode` whose low bits don't vary** (depth 7.00 instead of 4.00).

## 13. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the head clerk's form.

- [ ] Position = `bitCount(bitmap & (bit − 1))`; 5 bits a level from the low end.
- [ ] Every change copies its path; no array of an existing node is ever written.
- [ ] Unchanged child: return the same node; no-op put or remove: return the same map.
- [ ] Two keys in one slot: push down to the first differing level; equal hashes: a collision node.
- [ ] Collision lists compared with `equals`; a different hash wraps the list in a bitmap node.
- [ ] Remove: a one-key child goes inline; a lone collision node is lifted.
- [ ] Size changes only for added or removed keys.
- [ ] Iteration covers inline entries, children and collision lists.
- [ ] `equals` compares values; `hashCode` is the sum of key hash XOR value hash.
- [ ] Null keys and values rejected; the hash's high bits folded into the low ones.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the catalogue's FAQ.

1. **How can a map be immutable and still cheap to change?** Each change copies only the path from the root to the change, 4 to 5 nodes for a million entries, and shares everything else: 4.62 new nodes a version here.
2. **What is in a node?** A 32-bit bitmap of used slots and a packed array of the used ones; each slot is an inline key and value or a child. The position is the bit count below the slot.
3. **What if two keys have the same hash?** A collision node: a list compared with `equals`. Lookups degrade towards a list scan if the hash is bad (270 keys a list with 37 hash values).
4. **Why does remove need care?** To keep the tree canonical: a one-key subtree goes back inline, so equal maps have equal trees and stay shallow.
5. **How fast is it?** Here 76–98 ns a get against 13–17 for `HashMap`, and 593–865 ns a persistent put against 67–104 ns; but a new version costs 593–865 ns instead of a 3,865–4,508 µs copy.
6. **Why is it thread-safe?** Nothing changes after construction; publish versions through an `AtomicReference` and update with compare-and-set.
7. **Where is it used?** Clojure's and Scala's maps, as I know them; config snapshots, undo, MVCC-like versions, functional state in UIs.
8. **How do you build one quickly from a million entries?** Transient mode: edit nodes in place while building, then freeze.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the catalogue's incident log.

1. **"Yesterday's snapshot shows today's value."** A node written in place; check every path that assigns into an existing array.
2. **"Lookups in one map are 50 times slower than in others."** A poor hash: many full collisions or low bits that never vary; fold the high bits and check the keys' `hashCode`.
3. **"Two maps with the same entries aren't equal, or iterate in different orders."** A non-canonical shape after removes, or an `equals` comparing structure instead of entries.
4. **"`StackOverflowError` when adding keys."** Equal hashes being split into ever deeper levels.
5. **"`size()` drifts from the real count."** A replaced value counted as new, or a no-op remove counted as a removal.
6. **"GC pressure after moving to immutable maps."** Every put allocates a path; batch the updates with a transient builder, or keep a mutable map where versions aren't needed.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the clerk's card, kept in her pocket.

- Slot = (h >>> 5d) & 31; position = bitCount(bitmap & (bit − 1)).
- Put: insert, replace, or push two keys down to their first differing level; equal hashes → collision list.
- Remove: mirror; inline a one-key child; lift a lone collision list.
- Every change copies its path (about log₃₂ n nodes); old versions untouched; share by identity.
- Fold the hash's high bits into the low ones; reject nulls; `equals` by entries.
- Slower than `HashMap` per operation, far cheaper than copying for versions; thread-safe by immutability.
- Practice: [Day 81 practice problems](day-81-practice-problems.md).
