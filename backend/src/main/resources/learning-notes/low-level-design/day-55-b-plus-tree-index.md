# Day 55: Design a B+ Tree Index (keys sorted in fixed-size nodes, values only in leaves, leaves linked for range scans; a leaf split copies its first right key up, an inner split moves its middle key up; a delete borrows from a sibling with a spare key or merges, and the root grows and shrinks at the top; an invariant checker after every step, a TreeMap model on 2,000 random scripts, 8 mutants, and 4 readers racing 2 writers on four designs)

**Goal:**
- Design the index structure behind almost every relational database in an LLD round: nodes, search, insert with splits, delete with borrow and merge, range scans along the leaf chain, and the rules (invariants) that make it correct.
- Know what interviewers probe: B tree vs B+ tree, why the separator is copied on a leaf split but moved on an inner split, why the tree stays balanced, how high a tree gets for a billion rows, why leaves are linked, what happens on delete, and how readers and writers share it.
- Ready for: "Design a B+ tree", "How does a database index find a row?", "Why B+ tree and not a hash or a binary tree?", "What happens when a node is full?", "How do range queries work?", "How would you make it concurrent?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share.
- `BPlusTree` printed the same output on 6 runs (the same md5). Its 12 tests passed, all 8 planted bugs (mutants) were killed, and the real design failed 0 of 2,000 random scripts checked against `java.util.TreeMap`, with the full invariant check after **every** operation. It has no threads and no timing, so its output is exact.
- `BTreeRace` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run, in order:**
  - My first compile failed: test 3 used a lambda over a variable `t` that the suite reassigned, and Java only lets lambdas read effectively final locals. I gave tests 3–6 their own tree `u`. No behaviour changed; after that, all 12 tests passed and all 8 mutants were killed on the first run.
  - That run said `MiddleStaysRight` and `NoCollapse` each had "3 failing tests", but a throwaway copy that printed every failing test listed only 2 for each: the third "failure" was an exception that stopped the suite, which my catch counted as a failure. The count was misleading, so the program now prints "2 failing tests, then IndexOutOfBoundsException stopped the suite". Throwaway copies also counted which rule each of two mutants breaks in its failing random scripts: all 1,501 of `MergeOnly`'s were "a node with more than m keys", and all 215 of `NoCollapse`'s were "inner root with one child".
  - Before writing section 10 I wanted to name the exceptions the broken design throws, so I ran a throwaway copy of `BTreeRace` once that also counted exception classes. That run printed `NullPointerException` 24 times, `ConcurrentModificationException` 2 and `IndexOutOfBoundsException` 1. That copy isn't the program below, and the mix will differ run to run.
- **What the runs showed:**
  - **The demo grows and shrinks at the top:** 10 keys with m = 3 make a tree of height 3; deleting 4 of them merges two leaves, then two inner nodes, and the root collapses to height 2. All leaves stay at the same depth throughout.
  - **The invariant checker is the strongest test:** every mutant fails some random scripts (215 to 1,997 of 2,000), and the one that only breaks shape, not answers (no root collapse), is caught only because `check()` runs after each step.
  - **Unlocked readers see a broken tree:** with readers taking no lock, every round of every run had missing keys that were never deleted, wrong range counts or exceptions; with a read-write lock, one mutex or the JDK's `ConcurrentSkipListMap`, none ever did.
- Builds on low-level design [Day 10](day-10-lru-lfu-cache.md) (an in-memory index), [Day 51](day-51-mvcc-key-value-store.md) (versions), [Day 52](day-52-write-ahead-log.md) (durability) and [Day 53](day-53-lsm-tree-key-value-store.md) (the other big storage-engine design); backend [Day 3](../backend/day-03-indexes-and-btrees.md) (indexes from the SQL side).

---

## 1. Words you need today
> **In one line:** a B+ tree keeps sorted keys in wide nodes so a lookup touches only a few nodes (a few disk pages), and its linked leaves turn a range query into one walk.
>
> **Picture:** a library: a signpost at the entrance (the root), signs at the end of each aisle (inner nodes), shelves of books in order (leaves), and each shelf ending with an arrow to the next one.

- **Order / fan-out:** how many children a node can have. Here **m** is the most **keys** a node may hold, so an inner node has at most m + 1 children. Real databases use one disk page per node (8 KB in PostgreSQL, 16 KB in InnoDB, as I know them), which gives hundreds of keys per node.
- **Leaf:** holds keys with their values (or row pointers). **Inner node:** holds only separator keys and child pointers.
- **Separator:** a key in an inner node that splits children: keys below it go left, keys equal to it or above go right (the convention used here).
- **Leaf chain:** each leaf points to the next leaf in key order; a range scan finds the first leaf and walks right.
- **Split:** a node over capacity divides in two and pushes a key up to its parent. **Borrow (redistribute):** an underfull node takes one key from a sibling that has a spare one. **Merge:** an underfull node and a sibling become one node, and the parent loses a separator.
- **Underfull:** a non-root leaf with fewer than ⌈m/2⌉ keys, or a non-root inner node with fewer than ⌊m/2⌋ + 1 children.
- **Height:** the number of levels. Every leaf is at the same depth: this is what "balanced" means.
- **B tree vs B+ tree:** a B tree keeps values in inner nodes too; a B+ tree keeps them only in leaves, so inner nodes hold more keys (shorter tree) and every lookup ends at a leaf.

## 2. Requirements
> **In one line:** an ordered map whose every operation touches O(log n) nodes and whose rules are checked, not hoped for.
>
> **Picture:** the library's rules: every shelf at the same floor, no shelf overfull or nearly empty, signs that never lie.

**Functional:**
- `put(k, v)` inserts, or replaces the value of an existing key; `get(k)`; `remove(k)` returns whether the key was there.
- `range(lo, hi)`: every key in [lo, hi] in order, inclusive at both ends.
- Configurable m (the tests use 3 and 4; the race uses 32).

**Non-functional:**
- Every operation touches one node per level: O(log n) nodes, height ⌈log base fan-out of n⌉.
- **Invariants after every operation:** keys strictly increasing in each node and inside the bounds the parent's separators give; no node over m keys; non-root nodes not underfull; an inner root has at least 2 children; inner nodes have keys + 1 children; all leaves at the same depth; the leaf chain lists every leaf in order; `size` equals the number of keys in leaves.
- Readers and writers can share it safely (section 10).

## 3. Entities and responsibilities
> **In one line:** two kinds of node, a tree that owns the algorithms, and a checker that owns the rules.
>
> **Picture:** shelves, aisle signs, the librarian who moves books, and the inspector with a clipboard.

| Entity | Holds | Responsible for |
|---|---|---|
| `Node` | sorted `keys` | common shape |
| `Leaf` | keys, `vals`, `next` | the data and the chain |
| `Inner` | separator keys, `kids` | routing: `childIndex` |
| `Split` (record) | the key pushed up, the new right node | what a split hands its parent |
| `Tree` | `m`, `root`, `size` | put, get, remove, range, split, borrow, merge, collapse |
| `check()` | | every invariant in section 2, walking the whole tree |

Why a `Split` record and not parent pointers: insertion recurses down and returns the split up, so no node needs to know its parent. Parent pointers would have to be fixed on every split and merge, a classic source of bugs.

## 4. The flow of get, put, remove and range
> **In one line:** go down by separators, change one leaf, and fix overflow or underflow on the way back up.
>
> **Picture:** walk to the shelf, add or take a book, and if the shelf is now too full or too empty, sort it out with the neighbours and update the aisle sign.

**get(k):** from the root, follow `childIndex` (the number of separators ≤ k) to a leaf; binary search the leaf.

**put(k, v):**
1. Recurse down to the leaf. If k is there, replace the value and stop (size unchanged).
2. Insert in order. If the leaf now has m + 1 keys, **split** it: the left keeps ⌈(m+1)/2⌉, the right gets the rest, the right is linked into the chain, and the right's first key is **copied** up as the separator (it stays in the leaf, because only leaves hold data).
3. The parent inserts the separator and the new child. If it now has m + 1 keys, **split** it: the middle key **moves** up and appears in neither half (inner keys only route; a copy would route twice).
4. If the root splits, a new root with one key and two children is made: **the tree grows only at the top**, which is why all leaves stay at the same depth.

**remove(k):**
1. Recurse down and delete from the leaf (return false if absent).
2. On the way back, if the child is underfull: **borrow** from the left sibling if it has a spare key, else from the right one, and fix the separator between them; otherwise **merge** with a sibling and remove the separator from the parent.
3. A merge can make the parent underfull, so the fix repeats one level up.
4. If the root is an inner node with one child, that child becomes the root: **the tree shrinks only at the top.**

**range(lo, hi):** find the leaf for lo, then walk the chain until a key exceeds hi. Cost: the height plus the leaves the range spans.

## 5. APIs
> **In one line:** a sorted map's surface, plus the checker.
>
> **Picture:** the librarian's desk.

```java
String get(int k);                    // null if absent
void put(int k, String v);            // insert or replace
boolean remove(int k);                // true if it was there
List<Integer> range(int lo, int hi);  // inclusive at both ends, in order
int height();
String check();                       // null if every rule holds, else the first broken rule
```

In a database the value would be the row (a clustered index, as in InnoDB's primary key, as I know it) or a pointer to it (a secondary index, or PostgreSQL's heap). Keys would be byte strings compared as such, and duplicates in a non-unique index are usually made unique by appending the row id.

## 6. The key design decisions
> **In one line:** a few small choices decide whether the tree stays correct.
>
> **Picture:** the inspector's checklist written as rules for the librarian.

1. **Keys equal to a separator go right.** Then a leaf split's separator (the right leaf's first key) routes correctly, and `childIndex` is one comparison loop. Mutant `SepFromLeft` pushes up the left leaf's last key instead, and lookups of that key go the wrong way.
2. **Copy on a leaf split, move on an inner split.** The leaf must keep the key because it holds the value; an inner node must not, or there would be two routes to one key. Mutant `MiddleStaysRight` keeps it in the right half.
3. **Link the leaves when you split and merge.** Mutant `NoLeafLink` forgets, and ranges stop at the old boundary.
4. **Borrow before you merge.** A merge with a full sibling would overflow the node. Mutant `MergeOnly` always merges: in all 1,501 random scripts it failed, the broken rule was a node with more than m keys.
5. **After a borrow, update the separator.** Mutant `BorrowKeepsSeparator` leaves the old one, so the borrowed key sits on the wrong side of its sign.
6. **Collapse a one-child root.** Mutant `NoCollapse` leaves the tree taller than needed. Every answer stays right, so only the invariant checker notices.
7. **Recursion returns splits; nodes have no parent pointers.** Fewer pointers to keep consistent.
8. **Check every invariant after every random operation.** Comparing answers with a TreeMap finds wrong results; the checker finds wrong shapes before they turn into wrong results.

## 7. The full program
> **In one line:** the tree, the checker, 8 mutants, 12 tests and a TreeMap model on 2,000 random scripts.
>
> **Picture:** a working library, an inspector, and eight sabotaged copies of it.

```java
import java.util.*; import java.util.function.*;
public class BPlusTree {                                                        // a B+ tree index: splits, borrows, merges, linked leaves; 12 tests, 8 mutants, a TreeMap model
    static abstract class Node { final List<Integer> keys = new ArrayList<>(); }
    static final class Leaf extends Node { final List<String> vals = new ArrayList<>(); Leaf next; }
    static final class Inner extends Node { final List<Node> kids = new ArrayList<>(); }
    record Split(int key, Node right) {}

    static class Tree {
        final int m; Node root = new Leaf(); int size;                          // m = the most keys a node may hold
        Tree(int m) { this.m = m; }
        int minLeaf() { return (m + 1) / 2; }                                   // fewest keys in a non-root leaf
        int minKids() { return (m + 2) / 2; }                                   // fewest children of a non-root inner node
        static int childIndex(Inner n, int k) { int i = 0; while (i < n.keys.size() && n.keys.get(i) <= k) i++; return i; }   // keys equal to a separator go right
        Leaf leafFor(int k) { Node n = root; while (n instanceof Inner in) n = in.kids.get(childIndex(in, k)); return (Leaf) n; }

        String get(int k) { Leaf l = leafFor(k); int i = Collections.binarySearch(l.keys, k); return i >= 0 ? l.vals.get(i) : null; }
        void put(int k, String v) {
            Split s = insert(root, k, v);
            if (s != null) { Inner r = new Inner(); r.keys.add(s.key()); r.kids.add(root); r.kids.add(s.right()); root = r; }   // the tree grows at the top
        }
        Split insert(Node n, int k, String v) {
            if (n instanceof Leaf l) { leafPut(l, k, v); return l.keys.size() > m ? splitLeaf(l) : null; }
            Inner in = (Inner) n; int i = childIndex(in, k); Split s = insert(in.kids.get(i), k, v);
            if (s == null) return null;
            in.keys.add(i, s.key()); in.kids.add(i + 1, s.right());
            return in.keys.size() > m ? splitInner(in) : null;
        }
        void leafPut(Leaf l, int k, String v) {
            int i = Collections.binarySearch(l.keys, k);
            if (i >= 0) { l.vals.set(i, v); return; }                           // an existing key: replace, size unchanged
            l.keys.add(-i - 1, k); l.vals.add(-i - 1, v); size++;
        }
        Split splitLeaf(Leaf l) {
            int keep = (l.keys.size() + 1) / 2; Leaf r = new Leaf();
            r.keys.addAll(l.keys.subList(keep, l.keys.size())); r.vals.addAll(l.vals.subList(keep, l.vals.size()));
            l.keys.subList(keep, l.keys.size()).clear(); l.vals.subList(keep, l.vals.size()).clear();
            r.next = l.next; l.next = r;                                        // keep the leaf chain in order for range scans
            return new Split(r.keys.get(0), r);                                 // the separator is COPIED up: it stays in the right leaf
        }
        Split splitInner(Inner n) {
            int mid = n.keys.size() / 2; int up = n.keys.get(mid); Inner r = new Inner();
            r.keys.addAll(n.keys.subList(mid + 1, n.keys.size())); r.kids.addAll(n.kids.subList(mid + 1, n.kids.size()));
            n.keys.subList(mid, n.keys.size()).clear(); n.kids.subList(mid + 1, n.kids.size()).clear();
            return new Split(up, r);                                            // the middle key MOVES up: it leaves both halves
        }

        boolean remove(int k) {
            boolean removed = delete(root, k);
            collapseRoot();
            return removed;
        }
        void collapseRoot() { if (root instanceof Inner in && in.kids.size() == 1) root = in.kids.get(0); }   // the tree shrinks at the top
        boolean delete(Node n, int k) {
            if (n instanceof Leaf l) { int i = Collections.binarySearch(l.keys, k); if (i < 0) return false; l.keys.remove(i); l.vals.remove(i); size--; return true; }
            Inner in = (Inner) n; int i = childIndex(in, k); boolean removed = delete(in.kids.get(i), k);
            if (removed && underfull(in.kids.get(i))) fix(in, i);
            return removed;
        }
        boolean underfull(Node c) { return c instanceof Leaf ? c.keys.size() < minLeaf() : ((Inner) c).kids.size() < minKids(); }
        boolean spare(Node c) { return c instanceof Leaf ? c.keys.size() > minLeaf() : ((Inner) c).kids.size() > minKids(); }
        void fix(Inner p, int i) {
            Node left = i > 0 ? p.kids.get(i - 1) : null, right = i + 1 < p.kids.size() ? p.kids.get(i + 1) : null;
            if (left != null && spare(left)) borrowLeft(p, i);
            else if (right != null && spare(right)) borrowRight(p, i);
            else if (left != null) merge(p, i - 1);
            else merge(p, i);
        }
        void borrowLeft(Inner p, int i) {
            Node c = p.kids.get(i), left = p.kids.get(i - 1);
            if (c instanceof Leaf cl) { Leaf ll = (Leaf) left; int last = ll.keys.size() - 1;
                cl.keys.add(0, ll.keys.remove(last)); cl.vals.add(0, ll.vals.remove(last)); p.keys.set(i - 1, cl.keys.get(0)); }
            else { Inner ci = (Inner) c, li = (Inner) left;                     // rotate through the parent
                ci.keys.add(0, p.keys.get(i - 1)); ci.kids.add(0, li.kids.remove(li.kids.size() - 1)); p.keys.set(i - 1, li.keys.remove(li.keys.size() - 1)); }
        }
        void borrowRight(Inner p, int i) {
            Node c = p.kids.get(i), right = p.kids.get(i + 1);
            if (c instanceof Leaf cl) { Leaf rl = (Leaf) right;
                cl.keys.add(rl.keys.remove(0)); cl.vals.add(rl.vals.remove(0)); p.keys.set(i, rl.keys.get(0)); }   // the separator becomes the right leaf's new first key
            else { Inner ci = (Inner) c, ri = (Inner) right;
                ci.keys.add(p.keys.get(i)); ci.kids.add(ri.kids.remove(0)); p.keys.set(i, ri.keys.remove(0)); }
        }
        void merge(Inner p, int a) {                                            // children a and a+1 become one; their separator goes away
            Node l = p.kids.get(a), r = p.kids.get(a + 1);
            if (l instanceof Leaf ll) { Leaf rl = (Leaf) r; ll.keys.addAll(rl.keys); ll.vals.addAll(rl.vals); ll.next = rl.next; }
            else { Inner li = (Inner) l, ri = (Inner) r; li.keys.add(p.keys.get(a)); li.keys.addAll(ri.keys); li.kids.addAll(ri.kids); }
            p.keys.remove(a); p.kids.remove(a + 1);
        }
        List<Integer> range(int lo, int hi) {                                   // inclusive at both ends, along the leaf chain
            List<Integer> out = new ArrayList<>();
            for (Leaf l = leafFor(lo); l != null; l = l.next) {
                for (int k : l.keys) { if (k > hi) return out; if (k >= lo) out.add(k); }
            }
            return out;
        }
        int height() { int h = 1; Node n = root; while (n instanceof Inner in) { n = in.kids.get(0); h++; } return h; }

        // every rule a B+ tree must keep; returns null if all hold, or the first broken rule
        String check() {
            List<Leaf> leaves = new ArrayList<>(); int[] depth = {-1}; String e = check(root, Long.MIN_VALUE, Long.MAX_VALUE, 1, true, leaves, depth);
            if (e != null) return e;
            for (int i = 0; i < leaves.size(); i++) if (leaves.get(i).next != (i + 1 < leaves.size() ? leaves.get(i + 1) : null)) return "leaf chain broken after leaf " + i;
            int n = 0; for (Leaf l : leaves) n += l.keys.size(); if (n != size) return "size " + size + " but " + n + " keys in leaves";
            return null;
        }
        String check(Node n, long lo, long hi, int d, boolean isRoot, List<Leaf> leaves, int[] depth) {
            for (int i = 0; i < n.keys.size(); i++) { int k = n.keys.get(i); if (k < lo || k >= hi) return "key " + k + " outside [" + lo + "," + hi + ")"; if (i > 0 && n.keys.get(i - 1) >= k) return "keys not strictly increasing"; }
            if (n.keys.size() > m) return "node with " + n.keys.size() + " keys > " + m;
            if (n instanceof Leaf l) {
                if (l.vals.size() != l.keys.size()) return "values and keys differ";
                if (!isRoot && l.keys.size() < minLeaf()) return "leaf with " + l.keys.size() + " keys < " + minLeaf();
                if (depth[0] < 0) depth[0] = d; else if (depth[0] != d) return "leaves at different depths";
                leaves.add(l); return null;
            }
            Inner in = (Inner) n;
            if (in.kids.size() != in.keys.size() + 1) return "inner node with " + in.keys.size() + " keys and " + in.kids.size() + " children";
            if (isRoot && in.kids.size() < 2) return "inner root with one child";
            if (!isRoot && in.kids.size() < minKids()) return "inner node with " + in.kids.size() + " children < " + minKids();
            for (int i = 0; i < in.kids.size(); i++) {
                String e = check(in.kids.get(i), i == 0 ? lo : in.keys.get(i - 1), i == in.keys.size() ? hi : in.keys.get(i), d + 1, false, leaves, depth);
                if (e != null) return e;
            }
            return null;
        }
        String show() {                                                         // one line per level
            StringBuilder sb = new StringBuilder(); List<Node> level = List.of(root);
            while (!level.isEmpty()) { List<Node> next = new ArrayList<>(); StringJoiner j = new StringJoiner(" ");
                for (Node n : level) { j.add(n.keys.toString().replace(", ", " ")); if (n instanceof Inner in) next.addAll(in.kids); }
                sb.append("    ").append(j).append('\n'); level = next; }
            return sb.toString();
        }
    }

    // ---- planted bugs: each overrides one step ----
    static class SepFromLeft extends Tree { SepFromLeft(int m) { super(m); }
        Split splitLeaf(Leaf l) { Split s = super.splitLeaf(l); return new Split(l.keys.get(l.keys.size() - 1), s.right()); } }   // separator = last key of the LEFT leaf
    static class NoLeafLink extends Tree { NoLeafLink(int m) { super(m); }
        Split splitLeaf(Leaf l) { Leaf oldNext = l.next; Split s = super.splitLeaf(l); l.next = oldNext; ((Leaf) s.right()).next = null; return s; } }
    static class MiddleStaysRight extends Tree { MiddleStaysRight(int m) { super(m); }
        Split splitInner(Inner n) { int mid = n.keys.size() / 2, up = n.keys.get(mid); Split s = super.splitInner(n); ((Inner) s.right()).keys.add(0, up); return s; } }
    static class MergeOnly extends Tree { MergeOnly(int m) { super(m); }
        void fix(Inner p, int i) { if (i > 0) merge(p, i - 1); else merge(p, i); } }   // never borrows: a merge can overflow
    static class BorrowKeepsSeparator extends Tree { BorrowKeepsSeparator(int m) { super(m); }
        void borrowRight(Inner p, int i) { int old = p.keys.get(i); super.borrowRight(p, i); if (p.kids.get(i) instanceof Leaf) p.keys.set(i, old); } }
    static class NoCollapse extends Tree { NoCollapse(int m) { super(m); } void collapseRoot() { } }
    static class PutDuplicates extends Tree { PutDuplicates(int m) { super(m); }
        void leafPut(Leaf l, int k, String v) { int i = Collections.binarySearch(l.keys, k); if (i < 0) i = -i - 1; l.keys.add(i, k); l.vals.add(i, v); size++; } }
    static class RangeOneLeaf extends Tree { RangeOneLeaf(int m) { super(m); }
        List<Integer> range(int lo, int hi) { List<Integer> out = new ArrayList<>(); for (int k : leafFor(lo).keys) if (k >= lo && k <= hi) out.add(k); return out; } }

    // ---- tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static Tree build(IntFunction<Tree> f, int m, int... keys) { Tree t = f.apply(m); for (int k : keys) t.put(k, "v" + k); return t; }
    static int[] seq(int from, int to) { int[] x = new int[to - from + 1]; for (int i = 0; i < x.length; i++) x[i] = from + i; return x; }
    static boolean suite(IntFunction<Tree> f) {
        int before = failed;
        Tree t = build(f, 3, 10, 20, 30);
        check("1 a leaf holds up to m keys without splitting", t.height() == 1 && t.check() == null && t.size == 3);
        t.put(40, "v40");
        check("2 the (m+1)th key splits the leaf: separator copied up, still in the right leaf", t.height() == 2 && t.check() == null && t.root.keys.equals(List.of(30)) && "v30".equals(t.get(30)));
        Tree u = build(f, 3, seq(1, 10));
        check("3 inner splits move the middle key up; every key still found", u.check() == null && u.height() == 3 && Arrays.stream(seq(1, 10)).allMatch(k -> ("v" + k).equals(u.get(k))));
        u.put(5, "five");
        check("4 putting an existing key replaces its value; size unchanged", u.check() == null && u.size == 10 && "five".equals(u.get(5)));
        check("5 a range crosses leaves and is inclusive at both ends", u.range(3, 8).equals(List.of(3, 4, 5, 6, 7, 8)) && u.range(10, 99).equals(List.of(10)) && u.range(7, 6).isEmpty());
        check("6 missing keys and empty ranges", u.get(11) == null && u.get(0) == null && u.range(11, 20).isEmpty());
        Tree b = build(f, 3, 10, 20, 30, 40, 50);                              // leaves [10 20] [30 40 50], separator 30
        b.remove(10);                                                           // the left leaf underflows; its right sibling has a spare key
        check("7 a delete borrows from a sibling with a spare key and fixes the separator", b.check() == null && b.root.keys.equals(List.of(40)) && b.get(30) != null && b.range(0, 99).equals(List.of(20, 30, 40, 50)));
        Tree c = build(f, 3, 10, 20, 30, 40);                                   // leaves [10 20] [30 40]: no spare keys
        c.remove(40);
        check("8 a delete with no spare key merges leaves and the root collapses", c.check() == null && c.height() == 1 && c.range(0, 99).equals(List.of(10, 20, 30)));
        Tree d = build(f, 3, seq(1, 30));
        for (int k = 1; k <= 30; k += 2) d.remove(k);
        check("9 deleting half the keys keeps every rule and the rest", d.check() == null && d.size == 15 && d.range(0, 99).equals(Arrays.stream(seq(1, 30)).filter(k -> k % 2 == 0).boxed().toList()));
        for (int k = 2; k <= 30; k += 2) d.remove(k);
        check("10 deleting every key leaves an empty leaf root", d.check() == null && d.size == 0 && d.height() == 1 && d.range(0, 99).isEmpty());
        check("11 deleting a missing key changes nothing", !d.remove(7) && d.size == 0);
        Tree e = f.apply(4); Random r = new Random(55); TreeMap<Integer, String> model = new TreeMap<>(); boolean ok = true;
        for (int i = 0; i < 3_000 && ok; i++) { int k = r.nextInt(400); if (r.nextInt(3) > 0) { e.put(k, "x" + i); model.put(k, "x" + i); } else { e.remove(k); model.remove(k); }
            ok = e.check() == null && e.size == model.size(); }
        check("12 3,000 random puts and deletes (m = 4): every rule holds after each, and the leaf chain lists exactly the model's keys", ok && e.range(Integer.MIN_VALUE, Integer.MAX_VALUE).equals(new ArrayList<>(model.keySet())));
        return failed == before;
    }
    // the model: a TreeMap must give the same answer for every operation of a random script
    static boolean randomRun(IntFunction<Tree> f, long seed) {
        Random r = new Random(seed); int m = 3 + r.nextInt(4), space = 10 + r.nextInt(200); Tree t = f.apply(m); TreeMap<Integer, String> model = new TreeMap<>();
        for (int i = 0, ops = 20 + r.nextInt(300); i < ops; i++) {
            int k = r.nextInt(space), op = r.nextInt(10);
            if (op < 5) { t.put(k, "v" + i); model.put(k, "v" + i); }
            else if (op < 8) { if (t.remove(k) != (model.remove(k) != null)) return false; }
            else if (op < 9) { if (!Objects.equals(t.get(k), model.get(k))) return false; }
            else { int hi = k + r.nextInt(30); if (!t.range(k, hi).equals(new ArrayList<>(model.subMap(k, true, hi, true).keySet()))) return false; }
            if (t.size != model.size() || t.check() != null) return false;
        }
        return true;
    }
    public static void main(String[] args) {
        System.out.println("demo: m = 3 (at most 3 keys per node); put 1..10, then delete 1, 2, 3, 4:");
        Tree t = new Tree(3); for (int k = 1; k <= 10; k++) t.put(k, "v" + k);
        System.out.print("  after put 1..10 (height " + t.height() + "):\n" + t.show());
        for (int k = 1; k <= 4; k++) t.remove(k);
        System.out.print("  after delete 1..4 (height " + t.height() + "):\n" + t.show());
        System.out.println("  range(5, 8) along the leaf chain: " + t.range(5, 8) + "; rules: " + (t.check() == null ? "all hold" : t.check()));
        System.out.println("tests on the real design:");
        boolean ok = suite(Tree::new);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        Map<String, IntFunction<Tree>> muts = new LinkedHashMap<>();
        muts.put("SepFromLeft", SepFromLeft::new); muts.put("NoLeafLink", NoLeafLink::new); muts.put("MiddleStaysRight", MiddleStaysRight::new); muts.put("MergeOnly", MergeOnly::new);
        muts.put("BorrowKeepsSeparator", BorrowKeepsSeparator::new); muts.put("NoCollapse", NoCollapse::new); muts.put("PutDuplicates", PutDuplicates::new); muts.put("RangeOneLeaf", RangeOneLeaf::new);
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String crash = "";
            try { survived = suite(mu.getValue()); } catch (RuntimeException ex) { survived = false; crash = ", then " + ex.getClass().getSimpleName() + " stopped the suite"; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + crash + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd)) bad++; } catch (RuntimeException ex) { bad++; } }
            alone.append(String.format("  %-22s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs against the TreeMap model alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Tree::new, sd)) realBad++;
        System.out.println("  real design            fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: m = 3 (at most 3 keys per node); put 1..10, then delete 1, 2, 3, 4:
  after put 1..10 (height 3):
    [7]
    [3 5] [9]
    [1 2] [3 4] [5 6] [7 8] [9 10]
  after delete 1..4 (height 2):
    [7 9]
    [5 6] [7 8] [9 10]
  range(5, 8) along the leaf chain: [5, 6, 7, 8]; rules: all hold
tests on the real design:
  PASS 1 a leaf holds up to m keys without splitting
  PASS 2 the (m+1)th key splits the leaf: separator copied up, still in the right leaf
  PASS 3 inner splits move the middle key up; every key still found
  PASS 4 putting an existing key replaces its value; size unchanged
  PASS 5 a range crosses leaves and is inclusive at both ends
  PASS 6 missing keys and empty ranges
  PASS 7 a delete borrows from a sibling with a spare key and fixes the separator
  PASS 8 a delete with no spare key merges leaves and the root collapses
  PASS 9 deleting half the keys keeps every rule and the rest
  PASS 10 deleting every key leaves an empty leaf root
  PASS 11 deleting a missing key changes nothing
  PASS 12 3,000 random puts and deletes (m = 4): every rule holds after each, and the leaf chain lists exactly the model's keys
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed by the 12 tests):
  SepFromLeft: killed (5 failing tests)
  NoLeafLink: killed (7 failing tests)
  MiddleStaysRight: killed (2 failing tests, then IndexOutOfBoundsException stopped the suite)
  MergeOnly: killed (3 failing tests)
  BorrowKeepsSeparator: killed (2 failing tests)
  NoCollapse: killed (2 failing tests, then IndexOutOfBoundsException stopped the suite)
  PutDuplicates: killed (3 failing tests)
  RangeOneLeaf: killed (4 failing tests)
  8/8 mutants killed
random runs against the TreeMap model alone (no hand-written test):
  SepFromLeft            fails 1,997 of 2,000 random runs
  NoLeafLink             fails 1,997 of 2,000 random runs
  MiddleStaysRight       fails 1,485 of 2,000 random runs
  MergeOnly              fails 1,501 of 2,000 random runs
  BorrowKeepsSeparator   fails 1,197 of 2,000 random runs
  NoCollapse             fails 215 of 2,000 random runs
  PutDuplicates          fails 1,932 of 2,000 random runs
  RangeOneLeaf           fails 1,844 of 2,000 random runs
  real design            fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK's sorted maps and real databases make different trade-offs with the same goal.
>
> **Picture:** three libraries: one with a single long shelf of linked books, one with a binary signpost at every fork, and one with wide aisles.

- **`TreeMap`** (the model here) is a red-black tree: a binary tree, so its height is about log₂ n. That's fine in memory, but each level is a separate object, and on disk each level would be a page read. A B+ tree with a fan-out of a few hundred has height 3–4 for a billion keys.
- **`ConcurrentSkipListMap`** (the race's baseline) is a sorted linked list with express lanes, changed with compare-and-set, so readers never lock. That is why it was fastest in the race.
- **Real databases**, as I know them: a node is a disk page; the upper levels stay cached in memory, so a lookup often costs about one disk read; writes go to a write-ahead log first (Day 52); concurrent access uses short page latches with lock crabbing or the Lehman–Yao "B-link" design (a right-link and a high key per node, so a reader that lands on a just-split node can move right). PostgreSQL's btree is a B-link tree, as I read its documentation.
- **Arithmetic for a feel:** with 8-byte keys and 8-byte pointers in an 8 KB page, a node holds about 500 children. 500³ = 125 million and 500⁴ = 62.5 billion, so a billion rows need 4 levels at most; with the top 2 or 3 levels cached, a lookup is 1–2 page reads.

## 9. Dry run of the demo and two tests
> **In one line:** trace the demo by hand and you will see each split, each merge, and the collapse.
>
> **Picture:** shelves of 3 books, filled and then emptied.

**Put 1..10 with m = 3** (a leaf splits when it reaches 4 keys and keeps ⌈4/2⌉ = 2):
1. 1, 2, 3 fill the root leaf. **4** makes [1 2 3 4] → [1 2] [3 4]; 3 is copied up; root [3].
2. **6** splits [3 4 5 6] → [3 4] [5 6]; root [3 5]. **8** splits [5 6 7 8]; root [3 5 7].
3. **10** splits [7 8 9 10] → [7 8] [9 10]; the root becomes [3 5 7 9], 4 keys, so it splits: the middle key 7 (index 4/2 = 2) **moves** up; the halves are [3 5] and [9]; a new root [7]. Height 3, as printed.

**Delete 1, 2, 3, 4** (a non-root leaf needs 2 keys; a non-root inner node needs 2 children):
1. **1:** [1 2] → [2], underfull. No left sibling; the right sibling [3 4] has no spare key, so they **merge** into [2 3 4], and the inner node [3 5] loses 3 and becomes [5] with 2 children: still legal.
2. **2:** [2 3 4] → [3 4], still 2 keys. Nothing else changes; the separator 5 still routes correctly.
3. **3:** [3 4] → [4], underfull; the right sibling [5 6] has no spare, so they merge into [4 5 6]. Now the inner node has 1 child, underfull. Its right sibling [9] has 2 children, no spare, so the two inner nodes **merge**, pulling the root's separator 7 down between them: [7 9] with children [4 5 6] [7 8] [9 10]. The root now has 1 child and **collapses**. Height 2.
4. **4:** [4 5 6] → [5 6]. Final tree: root [7 9] over [5 6] [7 8] [9 10], as printed.

**Test 7 (borrow):** with m = 3, putting 10..50 gives leaves [10 20] [30 40 50] under separator 30. Deleting 10 leaves [20]; the right sibling has a spare key, so 30 moves left and the separator becomes the right leaf's new first key, **40**. The test checks the root is [40]; mutant `BorrowKeepsSeparator` leaves it at 30, so key 30 now sits left of a sign that says "30 and up go right", and both the checker and test 7 catch it.

**Test 8 (merge and collapse):** leaves [10 20] [30 40]; deleting 40 leaves [30], and the left sibling [10 20] has no spare, so they merge into [10 20 30]; the root has one child and collapses. Height 1. `NoCollapse` keeps a one-child root and fails here and in test 9; then an `IndexOutOfBoundsException` stops its suite. As I read the code, a later underflow below that one-child root finds no sibling, and `merge(p, 0)` asks for a child that doesn't exist. It also fails 215 random scripts, and the same throwaway copy showed all 215 were caught by the check after each step saying "inner root with one child", before any wrong answer or crash.

## 10. Concurrency: four designs under 4 readers and 2 writers
> **In one line:** a tree that writers change in several steps must not be read in the middle of a change.
>
> **Picture:** a shelf being split: for a moment the books are on the floor and the sign still points to the old shelf.

**The setup:** a tree with m = 32 is preloaded with the even keys 0..200,000. Two writers insert and delete random **odd** keys, which keeps splitting and merging leaves. Four readers look up random even keys (which are never deleted, so `get` must never return null) and count the even keys in [k, k + 100] (always 51). Any other answer, or any exception, is an anomaly. Each run has 5 rounds per design, interleaved, after a warm-up.

- **Read-write lock:** readers share a read lock, writers take the write lock.
- **One mutex:** everyone takes the same lock.
- **Writers lock, readers don't:** the classic mistake ("reads don't change anything, so they don't need a lock").
- **`ConcurrentSkipListMap`:** the JDK's lock-free sorted map, as a baseline (it isn't a B+ tree).

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.concurrent.locks.*;
public class BTreeRace {                                                        // 4 readers and 2 writers on one index: who sees a broken tree?
    interface Index { String get(int k); void put(int k, String v); void remove(int k); int count(int lo, int hi); }
    static final int EVENS = 100_001, READERS = 4, WRITERS = 2, READ_OPS = 300_000, WRITE_OPS = 150_000, M = 32;
    static BPlusTree.Tree preload() { BPlusTree.Tree t = new BPlusTree.Tree(M); for (int k = 0; k < 2 * EVENS; k += 2) t.put(k, "v"); return t; }
    static int evens(BPlusTree.Tree t, int lo, int hi) {                       // even keys in [lo, hi] (odd ones come and go); a step limit stops a broken read looping forever
        int n = 0, steps = 0; for (BPlusTree.Leaf l = t.leafFor(lo); l != null && steps++ < 1_000; l = l.next) for (int k : l.keys) { if (k > hi) return n; if (k >= lo && k % 2 == 0) n++; } return n;
    }
    static Index rwLock() { BPlusTree.Tree t = preload(); ReentrantReadWriteLock rw = new ReentrantReadWriteLock(); Lock r = rw.readLock(), w = rw.writeLock();
        return new Index() {
            public String get(int k) { r.lock(); try { return t.get(k); } finally { r.unlock(); } }
            public void put(int k, String v) { w.lock(); try { t.put(k, v); } finally { w.unlock(); } }
            public void remove(int k) { w.lock(); try { t.remove(k); } finally { w.unlock(); } }
            public int count(int lo, int hi) { r.lock(); try { return evens(t, lo, hi); } finally { r.unlock(); } } }; }
    static Index oneMutex() { BPlusTree.Tree t = preload(); Object lock = new Object();
        return new Index() {
            public String get(int k) { synchronized (lock) { return t.get(k); } }
            public void put(int k, String v) { synchronized (lock) { t.put(k, v); } }
            public void remove(int k) { synchronized (lock) { t.remove(k); } }
            public int count(int lo, int hi) { synchronized (lock) { return evens(t, lo, hi); } } }; }
    static Index writersOnly() { BPlusTree.Tree t = preload(); Object lock = new Object();                    // broken: readers take no lock
        return new Index() {
            public String get(int k) { return t.get(k); }
            public void put(int k, String v) { synchronized (lock) { t.put(k, v); } }
            public void remove(int k) { synchronized (lock) { t.remove(k); } }
            public int count(int lo, int hi) { return evens(t, lo, hi); } }; }
    static Index skipList() { ConcurrentSkipListMap<Integer, String> m = new ConcurrentSkipListMap<>(); for (int k = 0; k < 2 * EVENS; k += 2) m.put(k, "v");
        return new Index() {
            public String get(int k) { return m.get(k); }
            public void put(int k, String v) { m.put(k, v); }
            public void remove(int k) { m.remove(k); }
            public int count(int lo, int hi) { int n = 0; for (int k : m.subMap(lo, true, hi, true).keySet()) if (k % 2 == 0) n++; return n; } }; }
    // returns {missing evens, wrong range counts, exceptions, ops per second}
    static long[] round(Index ix, long seed) throws Exception {
        AtomicLong missing = new AtomicLong(), wrongRange = new AtomicLong(), errors = new AtomicLong();
        CyclicBarrier start = new CyclicBarrier(READERS + WRITERS); List<Thread> ts = new ArrayList<>();
        for (int w = 0; w < WRITERS; w++) { long s = seed * 31 + w; ts.add(new Thread(() -> { Random r = new Random(s); try { start.await(); } catch (Exception e) { }
            for (int i = 0; i < WRITE_OPS; i++) { int k = 2 * r.nextInt(EVENS - 1) + 1; try { if (r.nextBoolean()) ix.put(k, "o"); else ix.remove(k); } catch (RuntimeException e) { errors.incrementAndGet(); } } })); }
        for (int q = 0; q < READERS; q++) { long s = seed * 97 + q; ts.add(new Thread(() -> { Random r = new Random(s); try { start.await(); } catch (Exception e) { }
            for (int i = 0; i < READ_OPS; i++) { int k = 2 * r.nextInt(EVENS - 60);
                try { if (i % 4 == 3) { if (count(ix, k) != 51) wrongRange.incrementAndGet(); } else if (ix.get(k) == null) missing.incrementAndGet(); }
                catch (RuntimeException e) { errors.incrementAndGet(); } } })); }
        long t0 = System.nanoTime(); for (Thread t : ts) t.start(); for (Thread t : ts) t.join();
        double sec = (System.nanoTime() - t0) / 1e9;
        return new long[]{missing.get(), wrongRange.get(), errors.get(), (long) ((READERS * READ_OPS + WRITERS * WRITE_OPS) / sec)};
    }
    static int count(Index ix, int k) { return ix.count(k, k + 100); }
    public static void main(String[] a) throws Exception {
        String[] names = {"read-write lock", "one mutex", "writers lock, readers don't", "ConcurrentSkipListMap (JDK)"};
        System.out.printf("tree of m = %d preloaded with the %,d even keys 0..200,000 (never deleted); %d writers put/delete odd keys (%,d ops each), %d readers look up even keys and count evens in [k, k+100] (%,d ops each); 5 rounds per design, interleaved%n", M, EVENS, WRITERS, WRITE_OPS, READERS, READ_OPS);
        long[][] tot = new long[4][3]; int[] badRounds = new int[4]; long[] lo = new long[4], hi = new long[4]; Arrays.fill(lo, Long.MAX_VALUE);
        round(rwLock(), 0); round(skipList(), 0);                               // warm-up
        for (int rnd = 1; rnd <= 5; rnd++) for (int d = 0; d < 4; d++) {
            Index ix = d == 0 ? rwLock() : d == 1 ? oneMutex() : d == 2 ? writersOnly() : skipList();
            long[] r = round(ix, rnd * 10 + d);
            for (int i = 0; i < 3; i++) tot[d][i] += r[i]; if (r[0] + r[1] + r[2] > 0) badRounds[d]++;
            lo[d] = Math.min(lo[d], r[3]); hi[d] = Math.max(hi[d], r[3]);
        }
        for (int d = 0; d < 4; d++)
            System.out.printf("  %-28s rounds with a wrong answer %d of 5 | missing evens %,d, wrong range counts %,d, exceptions %,d | %,d-%,d ops/s%n", names[d], badRounds[d], tot[d][0], tot[d][1], tot[d][2], lo[d], hi[d]);
    }
}
```

Real output (JDK 21):

```text
tree of m = 32 preloaded with the 100,001 even keys 0..200,000 (never deleted); 2 writers put/delete odd keys (150,000 ops each), 4 readers look up even keys and count evens in [k, k+100] (300,000 ops each); 5 rounds per design, interleaved
  read-write lock              rounds with a wrong answer 0 of 5 | missing evens 0, wrong range counts 0, exceptions 0 | 2,165,554-2,383,508 ops/s
  one mutex                    rounds with a wrong answer 0 of 5 | missing evens 0, wrong range counts 0, exceptions 0 | 1,439,184-1,733,291 ops/s
  writers lock, readers don't  rounds with a wrong answer 5 of 5 | missing evens 6, wrong range counts 56, exceptions 32 | 7,068,588-8,362,229 ops/s
  ConcurrentSkipListMap (JDK)  rounds with a wrong answer 0 of 5 | missing evens 0, wrong range counts 0, exceptions 0 | 4,830,961-7,038,557 ops/s
```

**What 7 runs showed:**
- **Unlocked readers are wrong:** 5 of 5 rounds had anomalies in every run, with 2–10 missing evens, 41–68 wrong range counts and 19–43 exceptions per run. A reader can land on a leaf whose keys a split just moved to a new right leaf (a "missing" key that was never deleted), or walk a chain mid-merge. Wrong answers are rare per operation, but they happen every round, and some reads crash outright.
- **Locked designs were never wrong:** 0 anomalies in all 35 rounds each for the read-write lock and the mutex, and for the skip list.
- **Throughput (ops per second, lowest and highest round over 7 runs):** read-write lock 1.70–2.56 million; one mutex 1.31–1.97 million; unlocked readers 5.16–8.67 million; `ConcurrentSkipListMap` 4.04–7.20 million. The read-write lock's best round beat the mutex's best round in 7 of 7 runs: readers share, but two writers still stop everyone. The skip list was fastest of the correct designs because readers never wait. The unlocked design is fast only because it is wrong.
- **What a database does instead:** latches per node, not one lock for the tree. Readers hold a node's latch only until they have the child's ("crabbing"); writers latch the path and release ancestors once the child can't split or merge. Or they use the B-link design from section 8, so readers need almost no latches. Building that here is the follow-up in section 11.

## 11. Extensibility: likely follow-ups
> **In one line:** what comes next once the core tree is right.
>
> **Picture:** the library adds a basement, a catalogue and a second door.

- **Disk pages:** a node becomes a fixed-size byte page with a page id; children are page ids; a buffer pool (an LRU cache of pages) sits in between. A split allocates a page, and a WAL record makes the change crash-safe.
- **Bulk loading:** sort the keys and fill leaves left to right to a fill factor (say 90%), then build inner levels from the leaves' first keys. It is much faster than n inserts and leaves fewer half-empty pages.
- **Variable-length keys:** split by bytes, not count; prefix and suffix compression of separators (a separator only needs enough bytes to divide its children).
- **Duplicates (non-unique index):** append the row id to the key, so every key is unique.
- **Reverse and open-ended ranges:** a `prev` pointer too, or descend for the upper bound.
- **Concurrency:** per-node latches with crabbing, or B-link right-links (section 10).
- **Lazy deletes:** many databases don't merge on every delete and reclaim pages later (vacuum); the invariants loosen to "not empty".

## 12. Common mistakes
> **In one line:** these are the bugs the mutants planted.
>
> **Picture:** a sign that points to the wrong shelf.

- Moving the separator up on a leaf split (the value disappears from the leaves) or copying it on an inner split (`MiddleStaysRight`).
- Pushing up the left half's last key instead of the right half's first key (`SepFromLeft`), so keys equal to the separator are looked for on the wrong side.
- Forgetting to update the leaf chain on a split or merge (`NoLeafLink`).
- Merging when you should borrow (`MergeOnly`): nodes over capacity.
- Not updating the parent separator after a borrow (`BorrowKeepsSeparator`).
- Never shrinking the root (`NoCollapse`).
- Inserting a duplicate key instead of replacing (`PutDuplicates`).
- A range that reads only the first leaf (`RangeOneLeaf`).
- Off-by-one minimums: for m = 3, a leaf needs 2 keys and an inner node 2 children; write the minimums as functions and test them with m = 3 and m = 4.
- Letting readers skip the lock (section 10).

## 13. Every-corner checklist
> **In one line:** the cases to say out loud before the interviewer does.
>
> **Picture:** the inspector's clipboard.

- An empty tree: `get` is null, `range` is empty, `remove` is false.
- A leaf root may have any number of keys from 0 to m; an inner root needs at least 2 children.
- Putting an existing key replaces the value and keeps `size` (test 4).
- A key equal to a separator is in the right child.
- `range(lo, hi)` with lo > hi is empty; lo or hi outside the keys; a range spanning many leaves (test 5).
- Delete the first key of a leaf: the separator above may now be smaller than every key in the right leaf. That's still correct (it only has to divide), so this design doesn't rewrite it.
- A merge that cascades to the root, and a root that collapses (the demo).
- Deleting every key (test 10) and deleting a missing key (test 11).
- Odd and even m (3 and 4), because the minimums round differently.

## 14. Interview questions with answers
> **In one line:** the questions that come up, with short answers.
>
> **Picture:** flash cards.

1. **Why a B+ tree and not a binary search tree?** A disk read costs the same for 8 bytes or 8 KB, so put hundreds of keys in a node: height 3–4 for a billion rows instead of about 30 levels.
2. **Why not a hash index?** A hash can't do ranges, ordering, or prefix searches; a B+ tree does all three and point lookups in a few page reads.
3. **B tree vs B+ tree?** In a B+ tree only leaves hold values, so inner nodes fit more keys and every search ends at a leaf; linked leaves make range scans sequential.
4. **What happens when a node is full?** It splits in two; a leaf copies the right half's first key up, an inner node moves its middle key up; if the root splits, the tree gets one level taller.
5. **Why does the tree stay balanced?** It only grows (root split) and shrinks (root collapse) at the top, so every leaf is always at the same depth.
6. **What happens on delete?** Remove from the leaf; if it's underfull, borrow from a sibling with a spare key and update the separator, else merge and remove a separator from the parent, repeating upward.
7. **How does a range query work?** Descend to the leaf for the low key, then follow the leaf links until the high key.
8. **What's the cost?** O(log_f n) nodes per operation, where f is the fan-out; a range adds the leaves it spans.
9. **How do databases make it concurrent?** Per-page latches with crabbing, or B-link trees with right-links so readers can recover from a concurrent split.
10. **B+ tree vs LSM tree (Day 53)?** A B+ tree updates in place: fast reads, random writes; an LSM tree appends and compacts: fast writes, reads may check several levels.
11. **How would you test it?** An invariant checker after every operation, a model (a TreeMap) on random scripts, and hand-written tests for each split, borrow, merge and collapse case.

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Inserts with random UUID keys got slow and the index is twice the expected size."** Random keys split pages all over the tree and leave them half-full, and every insert touches a cold page; use time-ordered keys (UUIDv7, Day 48) so inserts go to the rightmost leaf.
2. **"A range query on an indexed column is slow."** Check it can use the index (a function on the column, or a type mismatch, prevents it), and whether each match needs a heap lookup; a covering index answers from the leaves alone.
3. **"After deleting most rows, the index is still huge."** Lazy deletes leave empty or sparse pages; rebuild or reindex, or rely on vacuum to reuse them.
4. **"An in-memory index returns null for keys we never deleted, but only under load."** Readers without a lock see half-done splits (section 10); add a read-write lock, or use a concurrent structure.
5. **"How many disk reads to find one row among 2 billion?"** Fan-out about 500 gives 4 levels; the top levels are cached, so 1–2 reads, plus one for the row if the index isn't clustered.
6. **"Should we index this column?"** Every index slows writes (each insert updates every index) and costs space; index columns used in selective filters, joins and ordering.

## 16. Quick revision
- Values only in leaves; leaves linked.
- Leaf split: copy the right half's first key up. Inner split: move the middle key up.
- Equal to a separator → go right.
- Delete: borrow (fix the separator) or merge (drop a separator), repeat upward.
- Grow and shrink only at the root → always balanced.
- Fan-out 500 → 4 levels for a billion keys.
- Test: invariant checker after every step + a TreeMap model.
- Concurrent: lock readers too; databases latch per node or use B-link trees.

**Practice:** [Day 55 practice problems](day-55-practice-problems.md): 6 change requests with model answers and 6 Java problems checked against independent Python versions.
