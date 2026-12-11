# Day 109: Design Booking Conflicts on an Augmented Interval Tree (answer "does anything overlap 10:00–11:00?" and "what overlaps it?" over **a million bookings in microseconds**: a balanced search tree ordered by start time where every node also remembers **the latest end time in its subtree**, so whole branches can be skipped; the core of room booking, calendar free/busy, ad-slot and resource reservation systems)

**Goal:**
- Design the core of a conflict checker:
  - **Half-open intervals** `[lo, hi)`: a meeting 10:00–11:00 and one 11:00–12:00 don't overlap. Two intervals overlap exactly when `a.lo < b.hi && b.lo < a.hi`.
  - **The tree:** a binary search tree ordered by `(lo, hi, id)`, kept balanced as a **treap** (each node gets a random priority and the tree is also a heap on priorities, fixed with rotations), and **augmented** with `max` = the largest `hi` in the node's subtree.
  - **`any(q)`:** walk one path from the root: if the node overlaps, done; otherwise go left only if `left.max > q.lo`, else go right. O(depth).
  - **`all(q)`:** visit a subtree only if its `max > q.lo`; stop going right once a node starts at or after `q.hi`. O(depth + answers) on a balanced tree, in practice.
  - **A booking service** on top: one tree per room, `book` rejects with the conflicting booking, `cancel`, and **free slots** across several rooms (whose bookings overlap each other, so busy times must be merged).
- Get the edge cases right: touching intervals, empty intervals, identical intervals with different ids, deletes that must update `max` all the way up, rotations that must update `max` of both nodes, sorted input that would turn a plain BST into a list.
- Know what interviewers probe: why the `any` walk can't miss an answer, what breaks when `max` goes stale, why `TreeMap` is enough when bookings never overlap, interval tree vs segment tree vs sorted list vs sweep line.
- Ready for: "Design a meeting room booking system", "Find all meetings that overlap a time range", "Implement an interval tree", "My calendar I/II/III", "Find a free slot for these attendees", "Why is my booking check slow with a million bookings?".

**Run:** `javac IntervalLab.java && java IntervalLab` on JDK 21 (about 1 s: a worked example, an exhaustive test on a small grid, 4 random worlds and a booking service compared with brute force, then 9 planted bugs each re-run). The timed part uses the lab's classes: `javac IntervalLab.java IntervalTimed.java && java IntervalTimed` (about 5 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The augmented tree is the textbook interval tree (CLRS, chapter 14) on a treap (Seidel and Aragon) as I know them; what I say about other libraries and products is from their public descriptions, not checked here.
- `IntervalLab` printed the same output on 6 runs (md5 `5aac10f1`), and the pasted output is a 7th.
- **Checks inside the lab**, all against brute force (a plain list scanned with the overlap rule, written separately from the tree and never planted with a bug):
  - **Exhaustive:** all 21 intervals `[a, b)` with 0 ≤ a < b ≤ 6, in 20 random insertion orders; every one of the 21 as a query (`any` and `all`) and 8 stab points (−1 to 6); then 10 random deletes and everything again: 840 range queries.
  - **4 seeded worlds** of 4,000 operations each (50% insert, 20% delete of a random live interval, 20% range query, 10% stab): a week of 15-minute-aligned meetings; long and short intervals (1 to 20,000 wide); **sorted inserts** (each start after the previous one, the worst case for an unbalanced tree); churn with many duplicates on a 46-point grid.
  - **Every 500 operations, the tree itself:** key order, heap order of priorities, every `max` and `size` field recomputed, node count, and depth ≤ 5 × log2(n + 1) + 5.
  - **Bookings:** 5 rooms, a week in minutes, 6,000 operations (book, cancel, free slots across 1–3 rooms) checked against a per-minute count array.
  - **9 planted bugs** must each break a check.
- **Checked by a separate program:** `java IntervalLab DIR` writes every operation, every answer and the final tree's nodes for each world, and every booking operation, for the correct code and each planted bug; `xcheck.py` keeps its own dictionary of live intervals, answers every query by brute force, **rebuilds the final tree from the node dump and checks its invariants itself**, and replays the bookings with plain lists (section 7).
- **What I changed after a run:** in the first run the planted `FREE_SLOTS_NO_MERGE` wasn't caught: free slots were asked for one room, whose bookings never overlap, so merging couldn't matter. I changed the query to "free in all of these 1–3 rooms" (overlapping busy times, the real use) and the bug was caught. The checker's busy array also became a count per minute (instead of "which booking owns this minute"), so cancelling one of two overlapping bookings accepted by a buggy run is tracked exactly; and the demo's `any` query changed from one that matched at the root to one that walks three nodes. The correct code passed every check in both runs.

**What you'll be able to do after this:**
- Write the augmented treap (insert, delete, `any`, `all`) from memory, and prove the `any` walk is safe.
- Explain exactly which field updates rotations and deletes need, and what goes wrong without them.
- Design a booking service and a free-slot finder, and say when a `TreeMap` is enough.

---

## 1. Words you need today
> **In one line:** an interval tree is a search tree ordered by start time where every node knows the latest end time below it; that one extra number lets a search skip branches that end too early.
>
> **Picture:** a library shelf of folders sorted by start date, where each section has a sticky note "the latest end date of anything in this section". Looking for things still running on 12 May? Any section whose note says "ends by 3 May" can be skipped unopened.

| Word | Meaning |
|---|---|
| **Interval `[lo, hi)`** | All times t with lo ≤ t < hi; **half-open**: includes the start, excludes the end |
| **Overlap** | Two intervals share at least one time: `a.lo < b.hi && b.lo < a.hi` |
| **Touching** | `a.hi == b.lo`: back-to-back meetings; **not** an overlap with half-open intervals |
| **Stab query** | Which intervals contain the point p? The same as overlapping `[p, p + 1)` for integer times |
| **BST** | Binary search tree: everything in the left subtree is smaller than the node, everything in the right is larger |
| **Augmented tree** | A search tree whose nodes store extra summary data about their subtree (here `max`), kept correct on every change |
| **`max`** | The largest `hi` among the node and everything below it |
| **Treap** | Tree + heap: a BST on keys that is also a max-heap on random priorities; expected depth O(log n) whatever the insertion order |
| **Rotation** | A local rearrangement of a parent and a child that keeps BST order and changes which one is on top |
| **Depth** | The number of nodes on the longest root-to-leaf path; every operation costs O(depth) |
| **Free slot** | A gap of at least the wanted length where none of the given rooms is booked |

## 2. Requirements
> **In one line:** insert and delete intervals, answer "anything overlapping?" and "everything overlapping?" exactly, book without conflicts, and find free slots, all in about O(log n).

**Functional:**
- `insert(iv)`, `delete(iv)`: intervals carry an id, so two identical time ranges are two entries.
- `any(lo, hi)`: one overlapping interval or `null`. Used for "can I book this?".
- `all(lo, hi)`: every overlapping interval, sorted by start. Used for calendars and free/busy.
- `stab(p)`: every interval containing p.
- `BookingService.book(room, lo, hi)`: accept with a new id, or reject naming a conflicting booking; reject empty intervals.
- `cancel(id)`; `freeSlots(rooms, from, to, minLen)`: gaps where all the given rooms are free.

**Non-functional:**
- O(log n) expected for insert, delete and `any`; `all` close to O(log n + answers).
- Balanced whatever the order of inserts (bookings often arrive in time order).
- Exact: never miss an overlap, never report a non-overlap; checked against brute force.
- Deterministic and testable: seeded priorities, seeded worlds.

## 3. Entities and responsibilities
> **In one line:** an interval record, a node with the summary field, the tree, the booking service, and the checker.

| Class | Responsibility |
|---|---|
| `Iv` | a record `(lo, hi, id)` |
| `Node` | `iv`, random `pri`, `max`, `size`, `left`, `right` |
| `IntervalTree` | insert, delete, rotations, `any`, `all`, `stab`, `depth`; `pull(n)` recomputes `max` and `size` from the children |
| `BookingService` | a tree per room, ids, `book`, `cancel`, `freeSlots` |
| `violations`, `checkQueries`, `checkStab`, `checkTree` | the checks: brute-force answers and recomputed invariants, never planted |

## 4. The flow
> **In one line:** insert like a BST, then rotate up while the child's priority beats the parent's; every node that changes recomputes `max` from its children; queries use `max` to skip subtrees.

```text
pull(n): n.max = max(n.hi, left.max, right.max); n.size = 1 + left.size + right.size

insert(n, x):                      (recursive; returns the new subtree root)
  if n is null: return x
  if key(x) < key(n): n.left = insert(n.left, x); pull(n); if n.left.pri > n.pri: n = rotateRight(n)
  else:               n.right = insert(n.right, x); pull(n); if n.right.pri > n.pri: n = rotateLeft(n)
  return n

rotateRight(n):  l = n.left; n.left = l.right; l.right = n; pull(n); pull(l); return l   (n first: it is now l's child)

delete(n, iv): find it; rotate it down towards the child with the higher priority until it has at most one child;
               replace it by that child; pull every node on the way back up

any(q):  n = root
         while n: if n overlaps q: return n
                  if n.left and n.left.max > q.lo: n = n.left else: n = n.right
         return null

all(n, q): if n is null or n.max <= q.lo: return           (nothing below ends after q starts)
           all(n.left, q)
           if n.lo >= q.hi: return                           (n and its whole right subtree start too late)
           if n overlaps q: report n
           all(n.right, q)
```

**Why `any` can't miss an answer:** suppose at node n (no overlap) the walk goes **right** because `left.max ≤ q.lo`: every interval on the left ends at or before q starts, so none overlaps. Suppose it goes **left** because `left.max > q.lo`: some interval x on the left has `x.hi = left.max > q.lo`. If x overlaps q, the left side has an answer. If not, then `x.lo ≥ q.hi` (it ends after q starts, so it must start too late). Every interval on the right has a key ≥ n's ≥ x's, so starts at ≥ x.lo ≥ q.hi: none of them overlaps either. So going left never abandons the only answers. The proof needs `left.max` to be **exactly** the largest end on the left: a stale, too-large `max` breaks it (section 6, bug 3).

## 5. APIs
```java
final class IntervalTree {
    void insert(Iv iv);
    boolean delete(Iv iv);                 // by (lo, hi, id): removes exactly that entry
    Iv any(int lo, int hi);                // one overlap or null
    List<Iv> all(int lo, int hi);          // every overlap, sorted by (lo, hi, id)
    List<Iv> stab(int p);                  // = all(p, p + 1)
}
final class BookingService {
    String book(String room, int lo, int hi);                         // "ok #id" | "rejected: conflicts with #id" | "rejected: empty interval"
    boolean cancel(int id);
    List<int[]> freeSlots(List<String> rooms, int from, int to, int minLen);
}
record Iv(int lo, int hi, int id) {}
```
- **Half-open everywhere,** in the API docs too: `book(A, 600, 660)` is 10:00 to 11:00, and 11:00 is free.
- **A rejection names the conflict,** so the UI can say "Room A is taken by Standup (#2)". `any` returns some conflict, not necessarily the earliest; if the product needs all of them, call `all`.
- **Times as integers** (minutes since the start of the week here; epoch seconds in a real system, in one time zone, UTC).

## 6. The key design decisions
> **In one line:** half-open overlap, a full key with the id, `max` recomputed on every change (rotations and deletes included), a balancing scheme, and a correct walk.

1. **Half-open intervals.** `CLOSED_INTERVALS` (overlap with `<=`) rejected back-to-back meetings: **320 wrong booking decisions**, plus 3,204 extra answers in the worlds. Inclusive ends also make "10:00–11:00" and "11:00–12:00" contend for the same minute, which no calendar user expects.
2. **Recompute `max` and `size` after every rotation, the old parent (now the child) first.** For `max` alone the order happens not to matter: the new parent covers exactly the nodes the old parent covered, so the old parent's stale `max` is still the right maximum. For `size` it does matter: the wrong order counts the subtree twice (practice C2 plants exactly this). `NO_MAX_AFTER_ROTATION` left 8,241 stale `max` fields; `all` then skipped subtrees it should have visited: **6,178 missing answers** and 116 wrong booking decisions (bookings accepted on top of existing ones).
3. **Recompute `max` on the way back up after a delete.** `NO_MAX_AFTER_DELETE` leaves `max` too large (the deleted interval's end lingers). `all` stays right (it only visits more), but **`any` goes left into a subtree with nothing in it and returns `null` while an overlap exists on the right: 16 wrong answers** in the worlds and 43 in the exhaustive test. This is the subtle one: a test suite that only checks `all` passes.
4. **Walk left on `left.max > q.lo`, not `> q.hi`.** `ANY_PRUNES_WITH_QHI` went right when the left had an overlap ending before `q.hi`: 64 wrong `any` answers, **447 wrong booking decisions**. `ANY_ALWAYS_LEFT` (left whenever there is a left child) got 2,280 wrong.
5. **Don't stop at the first match in `all`.** `ALL_STOPS_AT_FIRST` skipped the right subtree of every match: **79,405 missing answers**, 879 wrong free-slot answers.
6. **The key is `(lo, hi, id)`, not `lo`.** `KEY_BY_START_ONLY` treats two bookings starting at 10:00 as the same key: deleting one finds whichever comes first. 18,627 missing and 18,992 extra answers, 4,056 order violations. A `TreeMap<Integer, Booking>` keyed by start has the same flaw: the second 10:00 booking overwrites the first.
7. **Balance.** `NO_ROTATIONS` is a plain BST: every answer was still right, but on sorted inserts the depth was **1,193 for 1,204 nodes** instead of 22: a linked list. Only the depth check caught it (and the heap check, which is the treap's own invariant). Balance is a performance property; test it explicitly.
8. **Merge busy intervals for free slots.** Across several rooms, busy times overlap. `FREE_SLOTS_NO_MERGE` moved the cursor to each busy interval's end even when that was earlier than the cursor: **315 wrong answers** (it reported free time inside a longer meeting).

## 7. The full program
```java
import java.io.*;
import java.util.*;

// Booking conflicts on an augmented interval tree: a treap ordered by (start, end, id) where every node also stores the
// largest end in its subtree. Intervals are half-open [lo, hi): a meeting 10-11 and one 11-12 don't overlap.
public class IntervalLab {
    enum Bug { NONE, CLOSED_INTERVALS, NO_MAX_AFTER_ROTATION, NO_MAX_AFTER_DELETE, ANY_PRUNES_WITH_QHI, ANY_ALWAYS_LEFT,
               ALL_STOPS_AT_FIRST, KEY_BY_START_ONLY, NO_ROTATIONS, FREE_SLOTS_NO_MERGE }
    static Bug bug = Bug.NONE;

    record Iv(int lo, int hi, int id) { public String toString() { return "[" + lo + "," + hi + ")#" + id; } }
    static boolean overlaps(int alo, int ahi, int blo, int bhi) {
        return bug == Bug.CLOSED_INTERVALS ? alo <= bhi && blo <= ahi : alo < bhi && blo < ahi;
    }
    static boolean trueOverlap(Iv a, int lo, int hi) { return a.lo() < hi && lo < a.hi(); }   // the checks' own rule, never planted

    static final class Node {
        final Iv iv; final int pri; int max, size = 1; Node left, right;
        Node(Iv iv, int pri) { this.iv = iv; this.pri = pri; this.max = iv.hi(); }
    }

    static final class IntervalTree {
        Node root; final Random rnd; long visits; final List<String> trace = new ArrayList<>(); boolean tracing;
        IntervalTree(long seed) { rnd = new Random(seed); }
        static int max(Node n) { return n == null ? Integer.MIN_VALUE : n.max; }
        static int size(Node n) { return n == null ? 0 : n.size; }
        static void pull(Node n) { n.max = Math.max(n.iv.hi(), Math.max(max(n.left), max(n.right))); n.size = 1 + size(n.left) + size(n.right); }
        static void pullSizeOnly(Node n) { n.size = 1 + size(n.left) + size(n.right); }
        static int cmp(Iv a, Iv b) {
            int c = Integer.compare(a.lo(), b.lo());
            if (c != 0 || bug == Bug.KEY_BY_START_ONLY) return c;
            c = Integer.compare(a.hi(), b.hi()); return c != 0 ? c : Integer.compare(a.id(), b.id());
        }
        Node rotR(Node n) { Node l = n.left; n.left = l.right; l.right = n; fixRot(n); fixRot(l); return l; }
        Node rotL(Node n) { Node r = n.right; n.right = r.left; r.left = n; fixRot(n); fixRot(r); return r; }
        static void fixRot(Node n) { if (bug == Bug.NO_MAX_AFTER_ROTATION) pullSizeOnly(n); else pull(n); }

        void insert(Iv iv) { root = ins(root, new Node(iv, rnd.nextInt())); }
        Node ins(Node n, Node x) {
            if (n == null) return x;
            if (cmp(x.iv, n.iv) < 0) { n.left = ins(n.left, x); pull(n); if (bug != Bug.NO_ROTATIONS && n.left.pri > n.pri) n = rotR(n); }
            else { n.right = ins(n.right, x); pull(n); if (bug != Bug.NO_ROTATIONS && n.right.pri > n.pri) n = rotL(n); }
            return n;
        }
        boolean delete(Iv iv) { boolean[] done = new boolean[1]; root = del(root, iv, done); return done[0]; }
        Node del(Node n, Iv iv, boolean[] done) {
            if (n == null) return null;
            int c = cmp(iv, n.iv);
            if (c < 0) n.left = del(n.left, iv, done);
            else if (c > 0) n.right = del(n.right, iv, done);
            else { done[0] = true; n = removeTop(n); if (n == null) return null; }
            fixDel(n); return n;
        }
        Node removeTop(Node n) {                                     // rotate the node down until it has at most one child, then drop it
            if (n.left == null) return n.right;
            if (n.right == null) return n.left;
            if (n.left.pri > n.right.pri) { n = rotR(n); n.right = removeTop(n.right); }
            else { n = rotL(n); n.left = removeTop(n.left); }
            fixDel(n); return n;
        }
        static void fixDel(Node n) { if (bug == Bug.NO_MAX_AFTER_DELETE) pullSizeOnly(n); else pull(n); }

        // any one booking that overlaps [qlo, qhi), or null
        Iv any(int qlo, int qhi) {
            Node n = root;
            while (n != null) {
                visits++;
                if (overlaps(n.iv.lo(), n.iv.hi(), qlo, qhi)) { if (tracing) trace.add("visit " + n.iv + " max " + n.max + ": overlaps -> answer"); return n.iv; }
                boolean left = bug == Bug.ANY_ALWAYS_LEFT ? n.left != null
                             : n.left != null && (bug == Bug.ANY_PRUNES_WITH_QHI ? n.left.max > qhi : n.left.max > qlo);
                if (tracing) trace.add("visit " + n.iv + " max " + n.max + ": no overlap; left max " + (n.left == null ? "-" : n.left.max) + " -> go " + (left ? "left" : "right"));
                n = left ? n.left : n.right;
            }
            return null;
        }
        // every booking that overlaps [qlo, qhi), in key order
        List<Iv> all(int qlo, int qhi) { List<Iv> out = new ArrayList<>(); all(root, qlo, qhi, out); return out; }
        void all(Node n, int qlo, int qhi, List<Iv> out) {
            if (n == null) return;
            visits++;
            if (n.max <= qlo) { if (tracing) trace.add("skip subtree of " + n.iv + ": max " + n.max + " <= " + qlo); return; }
            all(n.left, qlo, qhi, out);
            if (n.iv.lo() >= qhi) { if (tracing) trace.add("stop at " + n.iv + ": starts at or after " + qhi + ", so does its right subtree"); return; }
            if (overlaps(n.iv.lo(), n.iv.hi(), qlo, qhi)) { out.add(n.iv); if (tracing) trace.add("report " + n.iv); if (bug == Bug.ALL_STOPS_AT_FIRST) return; }
            all(n.right, qlo, qhi, out);
        }
        List<Iv> stab(int p) { return all(p, p + 1); }
        int depth() { return depth(root); }
        static int depth(Node n) { return n == null ? 0 : 1 + Math.max(depth(n.left), depth(n.right)); }
        void inorder(Node n, List<Node> out) { if (n == null) return; inorder(n.left, out); out.add(n); inorder(n.right, out); }
    }

    // invariant violations: key order (full key), heap order of priorities, max and size fields
    static int[] violations(IntervalTree t) {
        Bug b = bug; bug = Bug.NONE;
        List<Node> in = new ArrayList<>(); t.inorder(t.root, in); int order = 0, heap = 0, mx = 0, sz = 0;
        for (int i = 1; i < in.size(); i++) if (IntervalTree.cmp(in.get(i - 1).iv, in.get(i).iv) >= 0) order++;
        for (Node n : in) {
            if (n.left != null && n.left.pri > n.pri) heap++; if (n.right != null && n.right.pri > n.pri) heap++;
            int m = Math.max(n.iv.hi(), Math.max(trueMax(n.left), trueMax(n.right))); if (m != n.max) mx++;
            if (n.size != 1 + count(n.left) + count(n.right)) sz++;
        }
        bug = b; return new int[] { order, heap, mx, sz };
    }
    static int trueMax(Node n) { return n == null ? Integer.MIN_VALUE : Math.max(n.iv.hi(), Math.max(trueMax(n.left), trueMax(n.right))); }
    static int count(Node n) { return n == null ? 0 : 1 + count(n.left) + count(n.right); }

    // ---------- the booking service ----------
    static final class BookingService {
        final Map<String, IntervalTree> rooms = new TreeMap<>(); final Map<Integer, String> roomOf = new HashMap<>(); final Map<Integer, Iv> byId = new HashMap<>();
        int nextId = 1;
        String book(String room, int lo, int hi) {
            if (lo >= hi) return "rejected: empty interval";
            IntervalTree t = rooms.computeIfAbsent(room, r -> new IntervalTree(room.hashCode()));
            Iv c = t.any(lo, hi);
            if (c != null) return "rejected: conflicts with #" + c.id();
            Iv iv = new Iv(lo, hi, nextId++); t.insert(iv); roomOf.put(iv.id(), room); byId.put(iv.id(), iv);
            return "ok #" + iv.id();
        }
        boolean cancel(int id) { Iv iv = byId.remove(id); if (iv == null) return false; return rooms.get(roomOf.remove(id)).delete(iv); }
        // gaps of at least minLen inside [from, to) when every one of the given rooms is free (their bookings may overlap each other)
        List<int[]> freeSlots(List<String> rs, int from, int to, int minLen) {
            List<Iv> busy = new ArrayList<>();
            for (String room : rs) { IntervalTree t = rooms.get(room); if (t != null) busy.addAll(t.all(from, to)); }
            busy.sort(Comparator.comparingInt(Iv::lo).thenComparingInt(Iv::hi));
            List<int[]> out = new ArrayList<>(); int cursor = from;
            for (Iv b : busy) {
                if (b.lo() > cursor && b.lo() - cursor >= minLen) out.add(new int[] { cursor, b.lo() });
                cursor = bug == Bug.FREE_SLOTS_NO_MERGE ? Math.max(from, b.hi()) : Math.max(cursor, b.hi());
            }
            if (to - cursor >= minLen) out.add(new int[] { cursor, to });
            return out;
        }
    }
    static String slots(List<int[]> l) { StringBuilder sb = new StringBuilder(); for (int[] s : l) sb.append(sb.length() == 0 ? "" : " ").append("[").append(s[0]).append(",").append(s[1]).append(")"); return sb.length() == 0 ? "none" : sb.toString(); }

    // ---------- checks ----------
    static final class Stats { long anyWrong, missing, extra, stabWrong, order, heap, maxWrong, sizeWrong, depthBad, bookWrong, freeWrong, queries, visitsAll, nodesAtAll; int depth, size, finalDepth; IntervalTree tree; long countWrong;
        long total() { return anyWrong + missing + extra + stabWrong + order + heap + maxWrong + sizeWrong + depthBad + bookWrong + freeWrong + countWrong; } }

    static void checkQueries(IntervalTree t, List<Iv> brute, int qlo, int qhi, Stats st, PrintWriter dump) {
        List<Iv> want = new ArrayList<>(); for (Iv b : brute) if (trueOverlap(b, qlo, qhi)) want.add(b);
        Iv a = t.any(qlo, qhi);
        boolean ok = a == null ? want.isEmpty() : want.contains(a); if (!ok) st.anyWrong++;
        long before = t.visits; List<Iv> got = t.all(qlo, qhi); st.visitsAll += t.visits - before; st.nodesAtAll += brute.size(); st.queries++;
        Set<Iv> g = new HashSet<>(got), w = new HashSet<>(want);
        for (Iv x : w) if (!g.contains(x)) st.missing++;
        for (Iv x : g) if (!w.contains(x)) st.extra++;
        if (dump != null) { dump.println("A " + qlo + " " + qhi + " " + (a == null ? "-" : a.id())); StringBuilder sb = new StringBuilder("L " + qlo + " " + qhi); for (Iv x : got) sb.append(' ').append(x.id()); dump.println(sb); }
    }
    static void checkStab(IntervalTree t, List<Iv> brute, int p, Stats st, PrintWriter dump) {
        Set<Iv> want = new HashSet<>(); for (Iv b : brute) if (b.lo() <= p && p < b.hi()) want.add(b);
        List<Iv> got = t.stab(p); if (!new HashSet<>(got).equals(want) || got.size() != want.size()) st.stabWrong++;
        if (dump != null) { StringBuilder sb = new StringBuilder("S " + p); for (Iv x : got) sb.append(' ').append(x.id()); dump.println(sb); }
    }
    static void checkTree(IntervalTree t, List<Iv> brute, Stats st) {
        int[] v = violations(t); st.order += v[0]; st.heap += v[1]; st.maxWrong += v[2]; st.sizeWrong += v[3];
        if (IntervalTree.size(t.root) != brute.size() || count(t.root) != brute.size()) st.countWrong++;
        int d = t.depth(); st.depth = Math.max(st.depth, d);
        if (d > 5 * (32 - Integer.numberOfLeadingZeros(brute.size() + 1)) + 5) st.depthBad++;
    }

    // exhaustive: every interval [a, b) with 0 <= a < b <= 6 (21 of them), 20 insertion orders
    static Stats exhaustive() {
        Stats st = new Stats(); List<Iv> all = new ArrayList<>(); int id = 0;
        for (int a = 0; a < 6; a++) for (int b = a + 1; b <= 6; b++) all.add(new Iv(a, b, id++));
        for (int order = 0; order < 20; order++) {
            Random r = new Random(1090 + order); List<Iv> ins = new ArrayList<>(all); Collections.shuffle(ins, r);
            IntervalTree t = new IntervalTree(order); List<Iv> brute = new ArrayList<>();
            for (Iv iv : ins) { t.insert(iv); brute.add(iv); }
            for (int round = 0; round < 2; round++) {
                for (Iv q : all) checkQueries(t, brute, q.lo(), q.hi(), st, null);
                for (int p = -1; p <= 6; p++) checkStab(t, brute, p, st, null);
                checkTree(t, brute, st);
                if (round == 0) for (int k = 0; k < 10; k++) { Iv x = brute.remove(r.nextInt(brute.size())); t.delete(x); }
            }
        }
        return st;
    }

    // worlds: 0 a week of meetings, 1 long and short, 2 sorted inserts, 3 churn with duplicates
    static final String[] WORLD = { "week of meetings", "long and short", "sorted inserts", "churn with duplicates" };
    static Stats world(int w, PrintWriter dump) {
        Random r = new Random(10900 + w); IntervalTree t = new IntervalTree(w * 7 + 1); List<Iv> brute = new ArrayList<>(); Stats st = new Stats();
        int id = 0, clock = 0;
        for (int op = 0; op < 4000; op++) {
            double x = r.nextDouble();
            if (x < 0.5 || brute.isEmpty()) {
                int lo, hi;
                switch (w) {
                    case 0 -> { lo = 15 * r.nextInt(672); hi = lo + 15 * (1 + r.nextInt(8)); }
                    case 1 -> { lo = r.nextInt(100_000); hi = lo + (r.nextBoolean() ? 1 + r.nextInt(10) : 1 + r.nextInt(20_000)); }
                    case 2 -> { clock += r.nextInt(30); lo = clock; hi = lo + 1 + r.nextInt(60); }
                    default -> { lo = r.nextInt(40); hi = lo + 1 + r.nextInt(6); }
                }
                Iv iv = new Iv(lo, hi, id++); t.insert(iv); brute.add(iv); if (dump != null) dump.println("I " + lo + " " + hi + " " + iv.id());
            } else if (x < 0.7) {
                Iv iv = brute.remove(r.nextInt(brute.size())); t.delete(iv); if (dump != null) dump.println("D " + iv.lo() + " " + iv.hi() + " " + iv.id());
            } else if (x < 0.9) {
                int span = w == 0 ? 10_080 : w == 1 ? 120_000 : w == 2 ? clock + 60 : 46; int qlo = r.nextInt(span), qhi = qlo + 1 + r.nextInt(w == 3 ? 6 : span / 50);
                checkQueries(t, brute, qlo, qhi, st, dump);
            } else { int span = w == 0 ? 10_080 : w == 1 ? 120_000 : w == 2 ? clock + 60 : 46; int p = r.nextInt(span); checkStab(t, brute, p, st, dump); }
            if (op % 500 == 499) checkTree(t, brute, st);
        }
        checkTree(t, brute, st); st.size = brute.size(); st.finalDepth = t.depth(); st.tree = t;
        if (dump != null) { dump.println("R " + (t.root == null ? -1 : t.root.iv.id())); List<Node> in = new ArrayList<>(); t.inorder(t.root, in);
            for (Node n : in) dump.println("N " + n.iv.id() + " " + n.iv.lo() + " " + n.iv.hi() + " " + n.pri + " " + n.max + " " + n.size + " " + (n.left == null ? -1 : n.left.iv.id()) + " " + (n.right == null ? -1 : n.right.iv.id())); }
        return st;
    }

    // bookings: 5 rooms, a week in minutes, book / cancel / free slots against a minute-array brute force
    static Stats bookings(PrintWriter dump) {
        Random r = new Random(10909); BookingService s = new BookingService(); Stats st = new Stats();
        String[] rooms = { "Everest", "K2", "Lhotse", "Makalu", "Cho Oyu" }; Map<String, int[]> busy = new HashMap<>(); Map<Integer, int[]> live = new HashMap<>();
        for (String rm : rooms) busy.put(rm, new int[10_080]);
        for (int op = 0; op < 6000; op++) {
            String rm = rooms[r.nextInt(5)]; double x = r.nextDouble();
            if (x < 0.6) {
                int lo = 15 * r.nextInt(672), hi = Math.min(10_080, lo + 15 * (1 + r.nextInt(12)));
                int[] b = busy.get(rm); boolean conflict = false; for (int m = lo; m < hi; m++) if (b[m] > 0) { conflict = true; break; }   // b[m] = bookings covering minute m
                String res = s.book(rm, lo, hi);
                if (res.startsWith("ok")) { if (conflict) st.bookWrong++; int id = Integer.parseInt(res.substring(4)); for (int m = lo; m < hi; m++) b[m]++; live.put(id, new int[] { lo, hi }); }
                else if (!conflict) st.bookWrong++;
                else { int cid = Integer.parseInt(res.substring(res.indexOf('#') + 1)); int[] c = live.get(cid); if (c == null || !(c[0] < hi && lo < c[1])) st.bookWrong++; }
                if (dump != null) dump.println("B " + rm.replace(' ', '_') + " " + lo + " " + hi + " " + res.replace(' ', '_'));
            } else if (x < 0.75 && !live.isEmpty()) {
                List<Integer> ids = new ArrayList<>(live.keySet()); Collections.sort(ids); int id = ids.get(r.nextInt(ids.size()));
                String room = s.roomOf.get(id); int[] iv = live.remove(id); int[] b = busy.get(room); for (int m = iv[0]; m < iv[1]; m++) b[m]--;
                s.cancel(id); if (dump != null) dump.println("X " + id);
            } else {
                int from = 60 * r.nextInt(160), to = Math.min(10_080, from + 60 * (1 + r.nextInt(12))), min = 15 * (1 + r.nextInt(4));
                List<String> rs = new ArrayList<>(List.of(rooms)); Collections.shuffle(rs, r); rs = new ArrayList<>(rs.subList(0, 1 + r.nextInt(3)));
                boolean[] taken = new boolean[10_080]; for (String q : rs) { int[] b = busy.get(q); for (int m = from; m < to; m++) taken[m] |= b[m] > 0; }
                List<int[]> want = new ArrayList<>(); int m = from;
                while (m < to) { if (taken[m]) { m++; continue; } int e = m; while (e < to && !taken[e]) e++; if (e - m >= min) want.add(new int[] { m, e }); m = e; }
                String got = slots(s.freeSlots(rs, from, to, min)); if (!got.equals(slots(want))) st.freeWrong++;
                if (dump != null) dump.println("F " + String.join(",", rs).replace(' ', '_') + " " + from + " " + to + " " + min + " " + got.replace(' ', '_'));
            }
        }
        return st;
    }

    static String line(Stats s) {
        return String.format("any wrong %d, missing %d, extra %d, stab wrong %d, order %d, heap %d, max wrong %d, size field %d, count wrong %d, depth over bound %d",
            s.anyWrong, s.missing, s.extra, s.stabWrong, s.order, s.heap, s.maxWrong, s.sizeWrong, s.countWrong, s.depthBad);
    }

    public static void main(String[] args) throws Exception {
        Thread th = new Thread(null, () -> { try { run(args); } catch (Exception e) { throw new RuntimeException(e); } }, "main", 1 << 28);
        th.start(); th.join();
    }
    static void run(String[] args) throws IOException {
        String dumpDir = args.length > 0 ? args[0] : null;
        System.out.println("1. A day of bookings in one room (hours, half-open)");
        IntervalTree t = new IntervalTree(42);
        int[][] day = { { 9, 10 }, { 10, 12 }, { 13, 14 }, { 11, 13 }, { 15, 18 }, { 9, 17 }, { 16, 17 }, { 14, 15 } };
        for (int i = 0; i < day.length; i++) t.insert(new Iv(day[i][0], day[i][1], i + 1));
        System.out.println("   inserted " + Arrays.deepToString(day).replace("], [", ") [").replace("[[", "[").replace("]]", ")"));
        System.out.println("   tree (root first, children indented; max = the largest end in the subtree):");
        print(t.root, "   ", "");
        t.tracing = true;
        t.trace.clear(); Iv a = t.any(13, 14); System.out.println("   any([13,14)) = " + a); t.trace.forEach(x -> System.out.println("     " + x));
        t.trace.clear(); List<Iv> l = t.all(12, 14); System.out.println("   all([12,14)) = " + l); t.trace.forEach(x -> System.out.println("     " + x));
        t.tracing = false;
        System.out.println("   stab(12) = " + t.stab(12) + ", stab(18) = " + t.stab(18) + ", any([18,20)) = " + t.any(18, 20));
        BookingService s = new BookingService();
        System.out.println("   booking room A: " + s.book("A", 9 * 60, 10 * 60) + "; " + s.book("A", 10 * 60, 11 * 60) + "; " + s.book("A", 9 * 60 + 30, 10 * 60 + 15) + "; " + s.book("A", 12 * 60, 12 * 60));
        System.out.println("   free slots of at least 30 min in [08:00, 13:00) for room A: " + slots(s.freeSlots(List.of("A"), 8 * 60, 13 * 60, 30)) + " (minutes)");
        System.out.println("   room B: " + s.book("B", 8 * 60, 9 * 60 + 30) + "; " + s.book("B", 9 * 60 + 30, 9 * 60 + 45) + "; rooms A and B both free for 30 min: " + slots(s.freeSlots(List.of("A", "B"), 8 * 60, 13 * 60, 30)));

        System.out.println("2. Exhaustive: all 21 intervals [a,b) on 0..6, 20 insertion orders, 21 queries + 8 stabs, delete 10, again");
        Stats ex = exhaustive();
        System.out.println("   " + ex.queries + " queries: " + line(ex));
        System.out.println("3. Worlds (4,000 operations each: 50% insert, 20% delete, 20% range query, 10% stab)");
        Stats[] base = new Stats[4];
        for (int w = 0; w < 4; w++) {
            PrintWriter pw = dumpDir == null ? null : new PrintWriter(new FileWriter(dumpDir + "/w" + w + "-NONE.txt"));
            Stats st = base[w] = world(w, pw); if (pw != null) { pw.println("C " + counts(st)); pw.close(); }
            System.out.printf("   %-22s size %,d, depth %d; nodes visited per range query %.1f%% of the tree%n", WORLD[w], st.size, st.depth, 100.0 * st.visitsAll / st.nodesAtAll);
            System.out.println("      " + line(st));
        }
        PrintWriter bp = dumpDir == null ? null : new PrintWriter(new FileWriter(dumpDir + "/book-NONE.txt"));
        Stats bk = bookings(bp); if (bp != null) { bp.println("C " + bk.bookWrong + " " + bk.freeWrong); bp.close(); }
        System.out.println("   bookings (5 rooms, a week, 6,000 operations): booking decisions wrong " + bk.bookWrong + ", free-slot answers wrong " + bk.freeWrong);
        boolean pass = ex.total() == 0 && bk.bookWrong + bk.freeWrong == 0; for (Stats st : base) pass &= st.total() == 0;
        System.out.println("   checks: " + (pass ? "all pass" : "FAIL"));

        System.out.println("4. Planted bugs (each must fail a check)");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; bug = b; Stats e = exhaustive(); Stats sum = new Stats(); long fails = e.total();
            for (int w = 0; w < 4; w++) {
                PrintWriter pw = dumpDir == null ? null : new PrintWriter(new FileWriter(dumpDir + "/w" + w + "-" + b + ".txt"));
                Stats st = world(w, pw); if (pw != null) { pw.println("C " + counts(st)); pw.close(); }
                fails += st.total(); add(sum, st);
            }
            PrintWriter bq = dumpDir == null ? null : new PrintWriter(new FileWriter(dumpDir + "/book-" + b + ".txt"));
            Stats bs = bookings(bq); if (bq != null) { bq.println("C " + bs.bookWrong + " " + bs.freeWrong); bq.close(); }
            fails += bs.bookWrong + bs.freeWrong; caught += fails > 0 ? 1 : 0;
            System.out.printf("   %-22s exhaustive %,d | worlds %s (max depth %d) | bookings %d, free %d%s%n", b, e.total(), line(sum), sum.depth, bs.bookWrong, bs.freeWrong, fails > 0 ? "" : "  NOT CAUGHT");
        }
        bug = Bug.NONE;
        System.out.println("   " + caught + "/" + (Bug.values().length - 1) + " planted bugs caught");
    }
    static void add(Stats a, Stats b) { a.depth = Math.max(a.depth, b.depth); a.anyWrong += b.anyWrong; a.missing += b.missing; a.extra += b.extra; a.stabWrong += b.stabWrong; a.order += b.order; a.heap += b.heap; a.maxWrong += b.maxWrong; a.sizeWrong += b.sizeWrong; a.countWrong += b.countWrong; a.depthBad += b.depthBad; }
    static String counts(Stats s) { return s.anyWrong + " " + s.missing + " " + s.extra + " " + s.stabWrong + " " + s.finalDepth + " " + IntervalTree.size(s.tree.root) + " " + count(s.tree.root); }
    static void print(Node n, String ind, String tag) {
        if (n == null) return;
        System.out.println(ind + tag + n.iv + " max " + n.max);
        print(n.left, ind + "   ", "L: "); print(n.right, ind + "   ", "R: ");
    }
}
```

Real output (JDK 21):

```text
1. A day of bookings in one room (hours, half-open)
   inserted [9, 10) [10, 12) [13, 14) [11, 13) [15, 18) [9, 17) [16, 17) [14, 15)
   tree (root first, children indented; max = the largest end in the subtree):
   [15,18)#5 max 18
      L: [10,12)#2 max 17
         L: [9,17)#6 max 17
            L: [9,10)#1 max 10
         R: [11,13)#4 max 15
            R: [14,15)#8 max 15
               L: [13,14)#3 max 14
      R: [16,17)#7 max 17
   any([13,14)) = [9,17)#6
     visit [15,18)#5 max 18: no overlap; left max 17 -> go left
     visit [10,12)#2 max 17: no overlap; left max 17 -> go left
     visit [9,17)#6 max 17: overlaps -> answer
   all([12,14)) = [[9,17)#6, [11,13)#4, [13,14)#3]
     skip subtree of [9,10)#1: max 10 <= 12
     report [9,17)#6
     report [11,13)#4
     report [13,14)#3
     stop at [14,15)#8: starts at or after 14, so does its right subtree
     stop at [15,18)#5: starts at or after 14, so does its right subtree
   stab(12) = [[9,17)#6, [11,13)#4], stab(18) = [], any([18,20)) = null
   booking room A: ok #1; ok #2; rejected: conflicts with #2; rejected: empty interval
   free slots of at least 30 min in [08:00, 13:00) for room A: [480,540) [660,780) (minutes)
   room B: ok #3; ok #4; rooms A and B both free for 30 min: [660,780)
2. Exhaustive: all 21 intervals [a,b) on 0..6, 20 insertion orders, 21 queries + 8 stabs, delete 10, again
   840 queries: any wrong 0, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0
3. Worlds (4,000 operations each: 50% insert, 20% delete, 20% range query, 10% stab)
   week of meetings       size 1,249, depth 22; nodes visited per range query 4.2% of the tree
      any wrong 0, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0
   long and short         size 1,240, depth 23; nodes visited per range query 14.0% of the tree
      any wrong 0, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0
   sorted inserts         size 1,204, depth 22; nodes visited per range query 3.6% of the tree
      any wrong 0, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0
   churn with duplicates  size 1,208, depth 23; nodes visited per range query 16.5% of the tree
      any wrong 0, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0
   bookings (5 rooms, a week, 6,000 operations): booking decisions wrong 0, free-slot answers wrong 0
   checks: all pass
4. Planted bugs (each must fail a check)
   CLOSED_INTERVALS       exhaustive 887 | worlds any wrong 231, missing 0, extra 3204, stab wrong 389, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0 (max depth 23) | bookings 320, free 0
   NO_MAX_AFTER_ROTATION  exhaustive 472 | worlds any wrong 47, missing 6178, extra 0, stab wrong 614, order 0, heap 0, max wrong 8241, size field 0, count wrong 0, depth over bound 0 (max depth 23) | bookings 116, free 134
   NO_MAX_AFTER_DELETE    exhaustive 43 | worlds any wrong 16, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 1506, size field 0, count wrong 0, depth over bound 0 (max depth 23) | bookings 0, free 0
   ANY_PRUNES_WITH_QHI    exhaustive 2 | worlds any wrong 64, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0 (max depth 23) | bookings 447, free 0
   ANY_ALWAYS_LEFT        exhaustive 59 | worlds any wrong 2280, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0 (max depth 23) | bookings 2823, free 0
   ALL_STOPS_AT_FIRST     exhaustive 6,702 | worlds any wrong 0, missing 79405, extra 0, stab wrong 1090, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0 (max depth 23) | bookings 0, free 879
   KEY_BY_START_ONLY      exhaustive 2,712 | worlds any wrong 90, missing 18627, extra 18992, stab wrong 540, order 4056, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0 (max depth 25) | bookings 0, free 0
   NO_ROTATIONS           exhaustive 291 | worlds any wrong 0, missing 0, extra 0, stab wrong 0, order 0, heap 12780, max wrong 0, size field 0, count wrong 0, depth over bound 9 (max depth 1193) | bookings 0, free 0
   FREE_SLOTS_NO_MERGE    exhaustive 0 | worlds any wrong 0, missing 0, extra 0, stab wrong 0, order 0, heap 0, max wrong 0, size field 0, count wrong 0, depth over bound 0 (max depth 23) | bookings 0, free 315
   9/9 planted bugs caught
```

**The Python re-check** (`xcheck.py`): `java IntervalLab DIR` writes one file per world and bug setting with every insert (`I lo hi id`), delete (`D`), `any` answer (`A`), `all` answer (`L`), stab answer (`S`), the final tree's nodes (`N id lo hi pri max size left right`) and the lab's counts (`C`), plus one booking file per setting (`B`, `X`, `F`):

```python
# Independent check of IntervalLab's dumps: Python keeps its own multiset of intervals (a dict, no tree), answers every query by
# brute force, recounts the lab's wrong answers, rebuilds the final tree from its node dump and checks its invariants itself,
# and replays the bookings with plain lists of intervals per room.
import sys, os
from collections import defaultdict

def world(fn):
    live, c = {}, defaultdict(int); nodes = {}; root = -1; java = None
    for line in open(fn):
        t = line.split(); k = t[0]
        if k == 'I': live[int(t[3])] = (int(t[1]), int(t[2]))
        elif k == 'D': del live[int(t[3])]
        elif k in 'AL':
            lo, hi = int(t[1]), int(t[2]); want = {i for i, (a, b) in live.items() if a < hi and lo < b}
            if k == 'A':
                ans = t[3]
                if (ans == '-' and want) or (ans != '-' and int(ans) not in want): c['any'] += 1
            else:
                got = [int(x) for x in t[3:]]; c['missing'] += len(want - set(got)); c['extra'] += len(set(got) - want)
        elif k == 'S':
            p = int(t[1]); want = {i for i, (a, b) in live.items() if a <= p < b}; got = [int(x) for x in t[2:]]
            if set(got) != want or len(got) != len(want): c['stab'] += 1
        elif k == 'R': root = int(t[1])
        elif k == 'N': nodes[int(t[1])] = tuple(map(int, t[2:]))          # lo hi pri max size left right
        elif k == 'C': java = list(map(int, t[1:]))
    # the final tree, checked from scratch
    def depth(n): return 0 if n < 0 else 1 + max(depth(nodes[n][5]), depth(nodes[n][6]))
    inv = defaultdict(int); order = []
    def walk(n):
        if n < 0: return (float('-inf'), 0)
        lo, hi, pri, mx, sz, l, r = nodes[n]
        ml, sl = walk(l); order.append((lo, hi, n)); mr, sr = walk(r)
        for ch in (l, r):
            if ch >= 0 and nodes[ch][2] > pri: inv['heap'] += 1
        m = max(hi, ml, mr)
        if m != mx: inv['max'] += 1
        if sz != 1 + sl + sr: inv['size'] += 1
        return (m, 1 + sl + sr)
    sys.setrecursionlimit(100000); _, cnt = walk(root)
    inv['order'] = sum(order[i - 1] >= order[i] for i in range(1, len(order)))
    py = [c['any'], c['missing'], c['extra'], c['stab'], depth(root), nodes[root][4] if root >= 0 else 0, cnt]
    return py, java, {k: v for k, v in inv.items() if v}, len(live)

def book(fn):
    rooms = defaultdict(list); bw = fw = 0; java = None
    for line in open(fn):
        t = line.split(); k = t[0]
        if k == 'B':
            rm, lo, hi, res = t[1], int(t[2]), int(t[3]), t[4]
            clash = [i for (a, b, i) in rooms[rm] if a < hi and lo < b]
            if res.startswith('ok'):
                if clash: bw += 1
                rooms[rm].append((lo, hi, int(res.split('#')[1])))
            elif res.startswith('rejected:_conflicts'):
                if int(res.split('#')[1]) not in clash: bw += 1
            else: bw += 1
        elif k == 'X':
            i = int(t[1])
            for rm in rooms: rooms[rm] = [x for x in rooms[rm] if x[2] != i]
        elif k == 'F':
            rs, lo, hi, mn, got = t[1].split(','), int(t[2]), int(t[3]), int(t[4]), t[5]
            busy = sorted((max(a, lo), min(b, hi)) for rm in rs for (a, b, _) in rooms[rm] if a < hi and lo < b)
            free, cur = [], lo
            for a, b in busy:                                  # union of busy intervals, then the gaps
                if a > cur and a - cur >= mn: free.append(f'[{cur},{a})')
                cur = max(cur, b)
            if hi - cur >= mn: free.append(f'[{cur},{hi})')
            fw += ('_'.join(free) or 'none') != got
        elif k == 'C': java = list(map(int, t[1:]))
    return [bw, fw], java

d = sys.argv[1]; allok = True
for f in sorted(os.listdir(d), key=lambda x: (x.split('-', 1)[1] != 'NONE.txt', x)):
    if f.startswith('w'):
        py, java, inv, n = world(os.path.join(d, f)); ok = py == java and n == py[6]
        if 'NONE' in f: ok &= not any(inv.values())
        allok &= ok
        print(f'{f:30s} any/missing/extra/stab/depth/size/nodes {py} {"equal" if py == java else "DIFFER " + str(java)}; final tree invariants broken {inv if any(inv.values()) else "none"}; live intervals {n}')
    else:
        py, java = book(os.path.join(d, f)); allok &= py == java
        print(f'{f:30s} bookings wrong {py[0]}, free slots wrong {py[1]}: {"equal" if py == java else "DIFFER " + str(java)}')
print('all equal to the lab:', allok)
```

```text
book-NONE.txt                  bookings wrong 0, free slots wrong 0: equal
w0-NONE.txt                    any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 22, 1249, 1249] equal; final tree invariants broken none; live intervals 1249
w1-NONE.txt                    any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 23, 1240, 1240] equal; final tree invariants broken none; live intervals 1240
w2-NONE.txt                    any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 22, 1204, 1204] equal; final tree invariants broken none; live intervals 1204
w3-NONE.txt                    any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 23, 1208, 1208] equal; final tree invariants broken none; live intervals 1208
book-ALL_STOPS_AT_FIRST.txt    bookings wrong 0, free slots wrong 879: equal
book-ANY_ALWAYS_LEFT.txt       bookings wrong 2823, free slots wrong 0: equal
book-ANY_PRUNES_WITH_QHI.txt   bookings wrong 447, free slots wrong 0: equal
book-CLOSED_INTERVALS.txt      bookings wrong 320, free slots wrong 0: equal
book-FREE_SLOTS_NO_MERGE.txt   bookings wrong 0, free slots wrong 315: equal
book-KEY_BY_START_ONLY.txt     bookings wrong 0, free slots wrong 0: equal
book-NO_MAX_AFTER_DELETE.txt   bookings wrong 0, free slots wrong 0: equal
book-NO_MAX_AFTER_ROTATION.txt bookings wrong 116, free slots wrong 134: equal
book-NO_ROTATIONS.txt          bookings wrong 0, free slots wrong 0: equal
w0-ALL_STOPS_AT_FIRST.txt      any/missing/extra/stab/depth/size/nodes [0, 6128, 0, 247, 22, 1249, 1249] equal; final tree invariants broken none; live intervals 1249
w0-ANY_ALWAYS_LEFT.txt         any/missing/extra/stab/depth/size/nodes [696, 0, 0, 0, 22, 1249, 1249] equal; final tree invariants broken none; live intervals 1249
w0-ANY_PRUNES_WITH_QHI.txt     any/missing/extra/stab/depth/size/nodes [22, 0, 0, 0, 22, 1249, 1249] equal; final tree invariants broken none; live intervals 1249
w0-CLOSED_INTERVALS.txt        any/missing/extra/stab/depth/size/nodes [6, 0, 27, 4, 22, 1249, 1249] equal; final tree invariants broken none; live intervals 1249
w0-FREE_SLOTS_NO_MERGE.txt     any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 22, 1249, 1249] equal; final tree invariants broken none; live intervals 1249
w0-KEY_BY_START_ONLY.txt       any/missing/extra/stab/depth/size/nodes [20, 722, 731, 119, 21, 1249, 1249] equal; final tree invariants broken {'order': 292}; live intervals 1249
w0-NO_MAX_AFTER_DELETE.txt     any/missing/extra/stab/depth/size/nodes [1, 0, 0, 0, 22, 1249, 1249] equal; final tree invariants broken {'max': 31}; live intervals 1249
w0-NO_MAX_AFTER_ROTATION.txt   any/missing/extra/stab/depth/size/nodes [23, 595, 0, 77, 22, 1249, 1249] equal; final tree invariants broken {'max': 353}; live intervals 1249
w0-NO_ROTATIONS.txt            any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 32, 1249, 1249] equal; final tree invariants broken {'heap': 582}; live intervals 1249
w1-ALL_STOPS_AT_FIRST.txt      any/missing/extra/stab/depth/size/nodes [0, 17453, 0, 337, 23, 1240, 1240] equal; final tree invariants broken none; live intervals 1240
w1-ANY_ALWAYS_LEFT.txt         any/missing/extra/stab/depth/size/nodes [488, 0, 0, 0, 23, 1240, 1240] equal; final tree invariants broken none; live intervals 1240
w1-ANY_PRUNES_WITH_QHI.txt     any/missing/extra/stab/depth/size/nodes [8, 0, 0, 0, 23, 1240, 1240] equal; final tree invariants broken none; live intervals 1240
w1-CLOSED_INTERVALS.txt        any/missing/extra/stab/depth/size/nodes [0, 0, 2, 1, 23, 1240, 1240] equal; final tree invariants broken none; live intervals 1240
w1-FREE_SLOTS_NO_MERGE.txt     any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 23, 1240, 1240] equal; final tree invariants broken none; live intervals 1240
w1-KEY_BY_START_ONLY.txt       any/missing/extra/stab/depth/size/nodes [0, 3, 14, 11, 23, 1240, 1240] equal; final tree invariants broken {'order': 6}; live intervals 1240
w1-NO_MAX_AFTER_DELETE.txt     any/missing/extra/stab/depth/size/nodes [11, 0, 0, 0, 23, 1240, 1240] equal; final tree invariants broken {'max': 59}; live intervals 1240
w1-NO_MAX_AFTER_ROTATION.txt   any/missing/extra/stab/depth/size/nodes [19, 3677, 0, 305, 23, 1240, 1240] equal; final tree invariants broken {'max': 441}; live intervals 1240
w1-NO_ROTATIONS.txt            any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 27, 1240, 1240] equal; final tree invariants broken {'heap': 580}; live intervals 1240
w2-ALL_STOPS_AT_FIRST.txt      any/missing/extra/stab/depth/size/nodes [0, 3856, 0, 93, 22, 1204, 1204] equal; final tree invariants broken none; live intervals 1204
w2-ANY_ALWAYS_LEFT.txt         any/missing/extra/stab/depth/size/nodes [627, 0, 0, 0, 22, 1204, 1204] equal; final tree invariants broken none; live intervals 1204
w2-ANY_PRUNES_WITH_QHI.txt     any/missing/extra/stab/depth/size/nodes [32, 0, 0, 0, 22, 1204, 1204] equal; final tree invariants broken none; live intervals 1204
w2-CLOSED_INTERVALS.txt        any/missing/extra/stab/depth/size/nodes [10, 0, 17, 9, 22, 1204, 1204] equal; final tree invariants broken none; live intervals 1204
w2-FREE_SLOTS_NO_MERGE.txt     any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 22, 1204, 1204] equal; final tree invariants broken none; live intervals 1204
w2-KEY_BY_START_ONLY.txt       any/missing/extra/stab/depth/size/nodes [3, 46, 47, 7, 22, 1204, 1204] equal; final tree invariants broken {'order': 11}; live intervals 1204
w2-NO_MAX_AFTER_DELETE.txt     any/missing/extra/stab/depth/size/nodes [3, 0, 0, 0, 22, 1204, 1204] equal; final tree invariants broken {'max': 176}; live intervals 1204
w2-NO_MAX_AFTER_ROTATION.txt   any/missing/extra/stab/depth/size/nodes [3, 18, 0, 8, 22, 1204, 1204] equal; final tree invariants broken {'max': 614}; live intervals 1204
w2-NO_ROTATIONS.txt            any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 1193, 1204, 1204] equal; final tree invariants broken {'heap': 613}; live intervals 1204
w3-ALL_STOPS_AT_FIRST.txt      any/missing/extra/stab/depth/size/nodes [0, 51968, 0, 413, 23, 1208, 1208] equal; final tree invariants broken none; live intervals 1208
w3-ANY_ALWAYS_LEFT.txt         any/missing/extra/stab/depth/size/nodes [469, 0, 0, 0, 23, 1208, 1208] equal; final tree invariants broken none; live intervals 1208
w3-ANY_PRUNES_WITH_QHI.txt     any/missing/extra/stab/depth/size/nodes [2, 0, 0, 0, 23, 1208, 1208] equal; final tree invariants broken none; live intervals 1208
w3-CLOSED_INTERVALS.txt        any/missing/extra/stab/depth/size/nodes [215, 0, 3158, 375, 23, 1208, 1208] equal; final tree invariants broken none; live intervals 1208
w3-FREE_SLOTS_NO_MERGE.txt     any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 23, 1208, 1208] equal; final tree invariants broken none; live intervals 1208
w3-KEY_BY_START_ONLY.txt       any/missing/extra/stab/depth/size/nodes [67, 17856, 18200, 403, 25, 1208, 1208] equal; final tree invariants broken {'order': 501}; live intervals 1208
w3-NO_MAX_AFTER_DELETE.txt     any/missing/extra/stab/depth/size/nodes [1, 0, 0, 0, 23, 1208, 1208] equal; final tree invariants broken {'max': 7}; live intervals 1208
w3-NO_MAX_AFTER_ROTATION.txt   any/missing/extra/stab/depth/size/nodes [2, 1888, 0, 224, 23, 1208, 1208] equal; final tree invariants broken {'max': 138}; live intervals 1208
w3-NO_ROTATIONS.txt            any/missing/extra/stab/depth/size/nodes [0, 0, 0, 0, 32, 1208, 1208] equal; final tree invariants broken {'heap': 558}; live intervals 1208
all equal to the lab: True
```

- For the correct code and all 9 planted bugs, Python's recount of wrong `any`, missing, extra and wrong stab answers, the final depth, size and node count, and the wrong bookings and free slots equal the lab's numbers in all 50 files.
- Python rebuilt each final tree from its node lines and checked it independently: **no invariant broken** for the correct code; for the bugs it found exactly the kind of damage each one should do (stale `max` for the two `max` bugs, broken key order for `KEY_BY_START_ONLY`, broken heap order and depth 1,193 for `NO_ROTATIONS`).

## 8. How the built-in pieces work inside
> **In one line:** a `record` for the interval, `Random.nextInt()` for priorities, recursion for the tree, a `Comparator` chain to sort busy times, and a big-stack thread so the planted unbalanced tree doesn't overflow.

- **`record Iv(int lo, int hi, int id)`** gives `equals` and `hashCode` over all three fields, so the checks can put intervals in a `HashSet` and two identical time ranges with different ids stay different.
- **`Random.nextInt()`** for priorities: a seeded linear congruential generator, so the same inserts give the same tree on every run (the md5 check depends on it). Ties between priorities are possible (2^32 values) and harmless: the heap check uses `>`.
- **Recursion depth:** a treap's depth is O(log n) with high probability (22 for 1,200 nodes, 52 for a million in section 10); recursion is fine. The planted `NO_ROTATIONS` reaches depth 1,193, so the lab runs in a `Thread` with a 256 MB stack request (`new Thread(null, r, "main", 1 << 28)`) to survive it.
- **`Comparator.comparingInt(Iv::lo).thenComparingInt(Iv::hi)`** sorts busy intervals from several rooms (each tree's `all` is already sorted, but their concatenation isn't); `List.sort` is TimSort, which notices the already-sorted runs.
- **`TreeMap`** (section 10's comparison) is a red-black tree; `floorEntry(x)` and `ceilingKey(x)` are O(log n). It can't be augmented from outside, which is why an interval tree is its own class.
- **`Integer.numberOfLeadingZeros`** gives ⌊log2⌋ cheaply for the depth bound: `32 − nlz(n + 1)` is the number of bits of n + 1.

## 9. Dry run: the demo
> **In one line:** 8 bookings in one day (hours), then `any([13,14))`, `all([12,14))`, stabs, and the booking service.

1. **The tree** after the 8 inserts (their random priorities decided the shape): root `[15,18)` with `max 18`; its left child `[10,12)` has `max 17` because `[9,17)` sits below it. Every `max` is the largest end in its subtree: `[11,13)` has `max 15` because `[14,15)` is below it.
2. **`any([13,14))`:** at `[15,18)`: starts at 15 ≥ 14, no overlap; left `max 17 > 13`, go left. At `[10,12)`: ends at 12 ≤ 13, no overlap; left `max 17 > 13`, go left. At `[9,17)`: 9 < 14 and 13 < 17, **overlap**: answer. Three nodes visited. (`[13,14)#3` also overlaps; `any` returns the first it meets.)
3. **`all([12,14))`:** the left subtree of `[9,17)` is `[9,10)` with `max 10 ≤ 12`: skipped. `[9,17)` is reported; `[10,12)` doesn't overlap (it ends exactly at 12, half-open); `[11,13)` and `[13,14)` are reported. At `[14,15)` the walk stops: it starts at 14 ≥ 14, and so does everything to its right; the same at the root `[15,18)`, so its whole right subtree (`[16,17)`) is never visited.
4. **Stabs:** 12 is inside `[9,17)` and `[11,13)`; 18 is inside nothing (`[15,18)` ends at 18). `any([18,20))` is `null`.
5. **Bookings:** room A takes 9:00–10:00 (#1) and 10:00–11:00 (#2, touching is fine); 9:30–10:15 is rejected, naming #2; 12:00–12:00 is empty. Free slots of 30+ minutes in 8:00–13:00 are 8:00–9:00 and 11:00–13:00 (480–540 and 660–780 in minutes). Room B is busy 8:00–9:45; **both rooms** are free only 11:00–13:00: the busy times 8:00–9:30, 9:00–10:00, 9:30–9:45 and 10:00–11:00 overlap and merge into one block 8:00–11:00.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Times IntervalLab's tree on JDK 21 (best of several rounds inside one run; times change on every run, counts don't).
public class IntervalTimed {
    public static void main(String[] args) {
        int n = 1_000_000; Random r = new Random(109);
        IntervalLab.Iv[] ivs = new IntervalLab.Iv[n];
        for (int i = 0; i < n; i++) { int lo = r.nextInt(100_000_000); ivs[i] = new IntervalLab.Iv(lo, lo + 1 + r.nextInt(1_000), i); }
        double build = Double.MAX_VALUE; IntervalLab.IntervalTree t = null;
        for (int round = 0; round < 3; round++) { long s = System.nanoTime(); t = new IntervalLab.IntervalTree(1); for (IntervalLab.Iv iv : ivs) t.insert(iv); build = Math.min(build, (System.nanoTime() - s) / 1e6); }
        int[] q = new int[10_000]; for (int i = 0; i < q.length; i++) q[i] = r.nextInt(100_000_000);
        long found = 0, hits = 0; double any = Double.MAX_VALUE, all = Double.MAX_VALUE, scan = Double.MAX_VALUE;
        for (int round = 0; round < 5; round++) { long s = System.nanoTime(); found = 0; for (int x : q) if (t.any(x, x + 500) != null) found++; any = Math.min(any, (System.nanoTime() - s) / 1e3 / q.length); }
        t.visits = 0;
        for (int round = 0; round < 5; round++) { long s = System.nanoTime(); hits = 0; for (int x : q) hits += t.all(x, x + 500).size(); all = Math.min(all, (System.nanoTime() - s) / 1e3 / q.length); }
        long visitsPer = t.visits / 5 / q.length;
        int[] lo = new int[n], hi = new int[n]; for (int i = 0; i < n; i++) { lo[i] = ivs[i].lo(); hi[i] = ivs[i].hi(); }
        long scanHits = 0;
        for (int round = 0; round < 3; round++) { long s = System.nanoTime(); scanHits = 0; for (int k = 0; k < 200; k++) { int x = q[k]; for (int i = 0; i < n; i++) if (lo[i] < x + 500 && x < hi[i]) scanHits++; } scan = Math.min(scan, (System.nanoTime() - s) / 1e3 / 200); }
        long check = 0; for (int k = 0; k < 200; k++) check += t.all(q[k], q[k] + 500).size();
        // non-overlapping bookings only: a TreeMap start -> end answers "conflict?" with floor and ceiling
        TreeMap<Integer, Integer> tm = new TreeMap<>(); int at = 0; while (tm.size() < n) { at += 1 + r.nextInt(100); int len = 1 + r.nextInt(50); tm.put(at, at + len); at += len; }
        double tmq = Double.MAX_VALUE; long tmc = 0; int end = at;
        for (int round = 0; round < 5; round++) { long s = System.nanoTime(); tmc = 0; for (int x0 : q) { int x = x0 % end, y = x + 30; Map.Entry<Integer, Integer> f = tm.floorEntry(x); Integer c = tm.ceilingKey(x);
            if ((f != null && f.getValue() > x) || (c != null && c < y)) tmc++; } tmq = Math.min(tmq, (System.nanoTime() - s) / 1e3 / q.length); }
        System.out.printf("build: %,d intervals inserted in %.0f ms (%.2f us each); depth %d%n", n, build, build * 1e3 / n, t.depth());
        System.out.printf("any(q) for a 500-wide window: %.2f us (%,d of %,d windows overlap something)%n", any, found, q.length);
        System.out.printf("all(q) for a 500-wide window: %.2f us, %.1f results and %,d nodes visited per query%n", all, hits / (double) q.length, visitsPer);
        System.out.printf("linear scan of all %,d intervals for one window: %,.0f us (same answers as the tree on 200 windows: %b)%n", n, scan, scanHits == check);
        System.out.printf("TreeMap floor + ceiling conflict check, %,d non-overlapping bookings: %.2f us (%,d of %,d conflict)%n", tm.size(), tmq, tmc, q.length);
    }
}
```

Real output (JDK 21):

```text
build: 1,000,000 intervals inserted in 1092 ms (1.09 us each); depth 52
any(q) for a 500-wide window: 0.76 us (10,000 of 10,000 windows overlap something)
all(q) for a 500-wide window: 2.07 us, 10.0 results and 49 nodes visited per query
linear scan of all 1,000,000 intervals for one window: 2,360 us (same answers as the tree on 200 windows: true)
TreeMap floor + ceiling conflict check, 1,000,000 non-overlapping bookings: 0.84 us (6,689 of 10,000 conflict)
```

- **Building a tree of a million intervals** took 985–1,172 ms (0.99–1.17 µs per insert, with rotations); depth 52, about 2.6 × log2(10^6).
- **`any`** for a 500-wide window: 0.74–0.78 µs; **`all`**: 1.94–2.07 µs for about 10 results, visiting 49 nodes per query. **A linear scan** of the million intervals took 2,360–2,433 µs per window: over a thousand times slower, with the same answers.
- **When bookings never overlap** (one room), a `TreeMap<start, end>` answers "conflict?" with `floorEntry` and `ceilingKey` in 0.77–0.87 µs: about as fast, and in the JDK. The interval tree earns its keep when stored intervals overlap each other (calendars of many people, reservations of shared resources, "everything that was running at 10:15").

## 11. Extensibility: likely follow-ups
- **"Book if free" under concurrency:** two requests for the same room and time must not both succeed. Lock per room (or a striped lock), check and insert in one critical section; in a database, an exclusion constraint (PostgreSQL's `EXCLUDE USING gist (room WITH =, during WITH &&)`) or a `SELECT … FOR UPDATE` on the room row.
- **Recurring meetings:** expand occurrences in a window (Day 39) and check each, or store the rule and expand lazily for queries.
- **Capacity > 1** ("at most 3 overlapping bookings", My Calendar III): stab counts at each start, or a sweep over sorted endpoints; a segment tree over time slots with range add and range max.
- **Persisted:** one row per booking with an index on (room, lo); "overlaps" as `lo < :hi AND hi > :lo`. A B-tree index on `lo` alone narrows only one side; PostgreSQL range types with a GiST index do both.
- **Order statistics:** `size` is already in each node; "the k-th booking of the day" walks by sizes.
- **Time zones and DST:** store UTC instants; convert at the edges.

## 12. Common mistakes
- Closed intervals or `<=` in the overlap test: back-to-back meetings conflict.
- Forgetting to update `max` after a rotation, or updating the new parent before its new child (sizes come out wrong; `max` survives only by luck).
- Forgetting to update `max` on the way back up after a delete: `any` returns `null` wrongly (only `any`, which makes it hard to notice).
- Going left in `any` on the wrong condition (`left.max > q.hi`, or "always left").
- Returning after the first match in `all`.
- Keying the tree (or a `TreeMap`) by start time only: equal starts overwrite or delete each other.
- No balancing: sorted inserts make a list, and every query becomes O(n).
- Free time across several calendars without merging overlapping busy intervals.
- Mixing time zones, or minutes and seconds, between bookings.

## 13. Every-corner checklist
- [ ] Half-open `[lo, hi)`; empty intervals rejected; touching allowed.
- [ ] Key `(lo, hi, id)`; delete by exact key.
- [ ] `pull` after every child change: inserts, both rotations (child first), deletes and the rotations inside them.
- [ ] `any`: left iff `left.max > q.lo`; proof in mind.
- [ ] `all`: skip when `max ≤ q.lo`; stop right when `lo ≥ q.hi`; continue after a match.
- [ ] Balance under sorted input; depth tested.
- [ ] Stab = `[p, p + 1)` for integer times.
- [ ] Free slots: collect, sort, merge, gaps ≥ minLen, clipped to the window.
- [ ] Concurrency: check and insert atomically per room.
- [ ] Invariant checker (order, heap, `max`, `size`) in tests.

## 14. Interview questions with answers
1. **What is an interval tree?** A BST of intervals ordered by start, where each node also stores the maximum end in its subtree; that lets overlap queries skip subtrees.
2. **When do two intervals overlap?** `a.lo < b.hi && b.lo < a.hi` for half-open intervals; touching ones don't.
3. **Why does `any` only need one path?** If the left subtree's max end is ≤ q.lo nothing there overlaps; if it is > q.lo, either the left has an overlap or the interval with that end starts after q, and then everything on the right does too (section 4).
4. **What's the cost of `all`?** O(k log n) in the worst case for k answers on a balanced tree, often close to O(log n + k): 49 nodes visited for 10 answers in a million (section 10).
5. **What must change in a rotation?** Recompute `max` and `size` of the old parent first, then of the new parent (the wrong order breaks `size`; `max` happens to survive).
6. **What happens if `max` is stale after a delete?** `all` still works (it only visits more) but `any` can go left into an empty side and miss an overlap on the right; the lab found 16 such wrong answers.
7. **Why a treap?** Simple balancing with only rotations and random priorities; expected O(log n) depth for any insertion order. A red-black or AVL tree works too, with the same `max` updates in their rotations.
8. **Do I always need an interval tree for bookings?** No: if intervals in one structure never overlap, a `TreeMap<start, end>` with floor and ceiling checks suffices. You need the tree when stored intervals overlap.
9. **Interval tree vs segment tree?** An interval tree stores arbitrary intervals and answers overlap queries; a segment tree is built over fixed coordinates (time slots) and answers range aggregates (counts, max) with range updates.
10. **How do you find a common free slot for several people?** Collect their busy intervals in the window, sort by start, merge, and report the gaps of at least the wanted length.

## 15. Scenario-based questions
1. **"Users can't book 11:00–12:00 right after a 10:00–11:00 meeting."** The overlap test is closed (`<=`). Make intervals half-open everywhere, including the UI's meaning of the end time.
2. **"A conflict check says the room is free, but the calendar shows a meeting."** Probably a stale `max` (a rotation or delete path that skips the update) making `any` miss. Run an invariant check on the tree; compare `any` with `all(...).isEmpty()` in tests.
3. **"Booking got slow after we imported last year's data."** The import inserted in time order into an unbalanced tree: depth ≈ n. Use a balanced tree or shuffle/bulk-build.
4. **"Two people booked the same room at the same time."** Check-then-insert without a lock per room (a race), not a tree bug. Make it atomic.
5. **"The 'find a time' feature suggests 10:30 although Priya has 10:00–12:00."** Busy intervals weren't merged; another person's 10:00–10:30 moved the cursor back.
6. **"Cancelling one of two identical bookings removed the other."** The key lacks the id; delete by `(lo, hi, id)`.

## 16. Quick revision
- `[lo, hi)`; overlap = `a.lo < b.hi && b.lo < a.hi`.
- Treap ordered by `(lo, hi, id)`; random priorities; rotations.
- `max` = largest end in the subtree; `pull` after every change, child first in rotations.
- `any`: left iff `left.max > q.lo`. `all`: skip if `max ≤ q.lo`; stop right if `lo ≥ q.hi`.
- Stale `max` after delete breaks `any` only; no balancing breaks only speed (depth 1,193 vs 22).
- Free slots: sort, merge, gaps.
- Costs: 1 M intervals: insert 0.99–1.17 µs, `any` 0.74–0.78 µs, `all` 1.94–2.07 µs, scan 2,360–2,433 µs.
