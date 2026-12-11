# Day 83: Design a Rope Text Buffer with Undo (an immutable balanced tree of short strings: leaves of at most 64 chars, nodes that cache the left length, the newline count and the height; split and join as the only two real operations, insert and delete built from them, AVL rotations in join, small leaves merged at the seam, and undo as a stack of old roots; one insert into 1,000,000 chars in 2.2–2.8 µs and keeping every old version for undo 180–247 times cheaper than copying the text)

**Goal:**
- Design a **rope**: `insert(i, s)`, `delete(from, to)`, `charAt(i)`, `substring(from, to)`, `length`, `lineCount()`, `offsetOfLine(k)` and `lineOf(i)`, and a **text buffer** on top of it with `undo` and `redo`.
- Get the details right:
  - **Leaves** hold at most `MAX` chars (64 in the experiments; 2 to 16 in the checks, so small texts still make deep trees), and no leaf is empty.
  - **Nodes** cache the length, the newline count and the height of their subtree. The **weight** of a node is the length of its left child, and it is what `charAt` compares against.
  - **Balance:** a node's children differ in height by at most 1 (AVL), so the height stays under 1.44 × log2 of the number of leaves.
  - **Immutable:** every change builds new nodes along one path and shares everything else, so an old root is a complete old version. Undo keeps roots.
  - **Merging:** a join that puts two short leaves side by side makes one leaf when they fit, so typing one char at a time still gives full leaves.
- Know what interviewers probe: why a tree beats a `StringBuilder` for big documents, what the weight is for, why split and join are enough, how to keep the tree balanced, how line numbers come out in O(log n), why immutability makes undo free, and where a rope loses (single-char reads, small texts).
- Ready for: "Design the buffer of a text editor", "Why do editors not use one big string?", "Implement a rope", "Make undo cheap for a 100 MB file", "Jump to line 50,000 quickly".

**Run:** `java RopeLab.java` on JDK 21 (about 2 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design, three harmless variants, and the experiments). The timed part: `javac RopeLab.java RopeTimed.java && java RopeTimed` (about 5 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `RopeLab` printed the same output on 6 runs (md5 `26be2c00`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run** picks a leaf limit of 2, 3, 4, 8 or 16 chars and makes 1 to 60 steps on a `TextBuffer`: inserts (mostly 1 to 6 chars, a fifth of them 1 to 120 chars, a quarter of them at the end; one char in ten is a newline), deletes (mostly 1 to 8 chars, a quarter of them up to the whole text, an eighth of them everything), `undo`, `redo`, and probe rounds.
  - **The model** is a `StringBuilder` plus two stacks of old strings for undo and redo.
  - **Checked after every step:** the length, the whole text, and the invariants: no empty leaf, no leaf over the limit, every node's length, newline count and height equal to what its children give, children's heights within 1, and the height under the AVL bound. A probe round also compares three `charAt`s, a `substring`, `lineCount`, one `offsetOfLine` and one `lineOf` with the model. At the end, undo is run back to the start, and every old version must equal the model's saved string.
  - 2,000 runs made 61,281 steps, inserted 366,020 chars, deleted 178,059, ran 12,193 undos and redos and 12,235 probe rounds.
  - The runs go one after another, because the leaf limit is one static field.
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off. A harmless variant is a switch that changes the code but not the behaviour.
- **What I simplified, on purpose:**
  - **Leaves are `String`s,** so a split copies up to 64 chars. Real ropes, as I know them, often keep leaves as slices of bigger buffers (like Day 24's piece table) to copy nothing.
  - **Chars, not code points or graphemes:** an index is a UTF-16 position; a real editor also counts code points, display columns and grapheme clusters (section 11).
  - **Every edit is one undo step;** Day 24 merged typing into word-sized steps, and that layer sits on top unchanged.
  - **No iterator or streaming reader;** `substring` and `text` build a `String`.
- **Things I changed after a run:**
  - **Test 3 failed on the first run of the real design:** inserting "llo wor" into "held" at 2 gives "hello world", and I had written "hello word" as the expected text. The test was wrong, not the rope.
  - **The sharing experiment first printed an upper bound** (64 chars for every new node, internal nodes included). It now counts the chars in the distinct leaves of all 1,001 versions.
  - **I expected the zig-zag inserts of test 8 to catch the "only single rotations" bug;** they don't. Tests 3 and 12 and 1,339 random runs do, because a split re-joins pieces of every shape.
- **What the runs showed:**
  - **Balanced:** 100,000 random inserts of 1 to 20 chars gave 1,051,421 chars in 24,409 leaves (43.1 chars each) and height 18, under the AVL bound of 20.7. Without rebalancing, typing 1,000 chars gave height 996: a linked list.
  - **Full leaves:** typing 100,000 chars one at a time, at the end or in the middle, gave leaves of 64.0 and 63.9 chars on average, height 11.
  - **Sharing:** 1,000 edits of a 1,000,000-char rope made 49.3 new nodes and leaves an edit; all 1,001 versions together held 57,863 distinct pieces and 1,066,493 chars, against 1,001,002,163 chars as separate strings.
  - **Timed:** one insert into 1,000,000 chars took 2.2–2.8 µs against 9.4–10.2 µs for `StringBuilder.insert`; a 10-char delete 1.9–2.2 µs against 8.4–9.0 µs; an edit that also keeps the old version for undo 1.0–1.6 µs against 193–315 µs for a `StringBuilder` plus a `String` copy. A random `charAt` was slower: 118–134 ns against 0.5–1.2 ns.
- It builds on Day 24 (a text editor with a piece table and undo commands), Day 81 (a persistent HAMT: path copying), DSA Day 21 (linked lists) and DSA Day 47 (immutability).

---

## 1. Words you need today
> **In one line:** rope, leaf, weight, split, join, rotation, persistent, version.
>
> **Picture:** a long scroll cut into index cards and kept in a binder of folders. Each folder's tab says how many letters its left half holds, so you find letter 500,000 by reading a few tabs, and you add a sentence by writing one new card and relabelling the folders above it.

- **Rope:** a string stored as a binary tree whose leaves hold short strings; reading the leaves left to right gives the text. Boehm, Atkinson and Plass described it in 1995, as I know it.
- **Leaf:** a short piece of the text (here at most `MAX` chars).
- **Weight:** the length of a node's left subtree. `charAt(i)` goes left if i is below it, else right with i minus it.
- **Split(t, i):** two ropes, the first i chars and the rest.
- **Join(a, b) (concat):** one rope, a then b, balanced.
- **Rotation:** a local rearrangement of three subtrees that keeps their order and fixes a height difference.
- **AVL balance:** every node's children differ in height by at most 1 (Adelson-Velsky and Landis, 1962).
- **Persistent (immutable) data structure:** a change returns a new version and leaves the old one valid, sharing the parts that didn't change.
- **Version:** one root; the text it stands for never changes.

## 2. Requirements
> **In one line:** edit anywhere in a big document in about log n steps, find lines fast, and keep old versions for undo almost for free.
>
> **Picture:** the binder's promise: "a sentence added on page 300 doesn't make you recopy the book."

- **Functional:** `insert`, `delete`, `charAt`, `substring`, `length`, `lineCount`, `offsetOfLine`, `lineOf`; a `TextBuffer` with `undo` and `redo`.
- **Guarantees:**
  - **Empty** has length 0 and one line, and `charAt(0)` throws (test 1).
  - **Built from a string,** a rope has leaves of at most `MAX` chars and reads back the same, char by char (test 2) and across leaf edges (test 6).
  - **Insert** in the middle, at 0 and at the end (test 3); a long insert is cut into leaves (test 10).
  - **Delete** a range, the first char, and everything, which gives the empty rope (test 4).
  - **Substring** across leaves, and of an empty range (test 5).
  - **Balanced and full:** typing 1,000 chars at the end gives full leaves and a balanced tree (test 7); 2,000 inserts at the front and 2,000 in the middle stay within the AVL bound (test 8).
  - **Lines:** "a\nbb\n\nccc" has 4 lines starting at 0, 2, 5 and 6, and `lineOf` is right at every offset (test 9).
  - **Undo and redo:** undo twice, redo once, a new edit clears redo, and an old version never changes (test 11).
  - **Sharing:** one insert into 10,000 chars makes O(log n) new nodes and shares the rest (test 12).
- **Not required:** thread safety beyond what immutability gives (section 10), Unicode beyond UTF-16 chars, saving to disk.

## 3. Entities and responsibilities
> **In one line:** one immutable node class, a handful of static functions, the buffer, and the checker.
>
> **Picture:** the cards, the folders, the clerk who files them, and the archive shelf of old binders.

- **`Rope`:** a leaf (`s`) or a node (`l`, `r`), with `len`, `nl` (newlines) and `h` (height) computed in the constructor; `weight()` is `l.len`. `EMPTY` is the one empty rope.
- **Building:** `build(s)` cuts a string into `MAX`-char leaves and builds a balanced tree over them.
- **Structure:** `join(a, b)` and `bal(a, b)` (one rotation when heights differ by 2); `split(t, i)`.
- **Edits:** `insert` = split, join, join; `delete` = split twice, join once.
- **Reads:** `charAt`, `substring` (through `append`), `text`, `lineCount`, `offsetOfLine`, `lineOf`.
- **`TextBuffer`:** the current root and two `ArrayDeque<Rope>` stacks.
- **The checker:** `check` (the invariants), `suite` (12 tests), `randomRun` (the model check), `experiments`; `MUTANTS` and `HARMLESS` name the switches.

## 4. The flow
> **In one line:** every edit is a split and a join; every read is a walk down by weights.
>
> **Picture:** cut the binder at a page, slot in new cards, tape it back, and relabel the folders on the way up.

1. **`charAt(i)`:** at a node, if i < weight go left, else go right with i − weight; at the leaf, read `s.charAt(i)`. That is height + 1 steps.
2. **`split(t, i)`:** if i is 0 or the length, one side is `EMPTY`. A leaf splits its string. A node with i < weight splits its left child into (a, b) and returns (a, join(b, right)); otherwise it splits its right child at i − weight into (a, b) and returns (join(left, a), b).
3. **`join(a, b)`:** if either is empty, return the other. If a is more than one level taller, join b into a's right child and rebalance: `bal(a.l, join(a.r, b))`; the mirror case goes down b's left side. When the heights are within 1, merge two leaves (or a leaf and its neighbour leaf in the other tree) if they fit in `MAX`, else make a new node.
4. **`bal(a, b)`:** if a is 2 taller, rotate right (single when a's left child is at least as tall as its right, else double); the mirror case rotates left; else a plain node.
5. **`insert(t, i, s)`:** split at i into (L, R), then join(join(L, build(s)), R).
6. **`delete(t, from, to)`:** join(split(t, from).left, split(t, to).right).
7. **`offsetOfLine(k)`:** walk down: if k <= left.nl go left, else subtract left.nl, add left.len to the offset and go right; in the leaf, find the k-th newline; the line starts one after it.
8. **`lineOf(i)`:** walk down by weight, adding the left newline counts when going right; count the newlines before i in the leaf.
9. **Undo:** each edit pushes the old root on the undo stack and clears redo; undo pushes the current root on redo and pops the old one.

## 5. APIs
> **In one line:** a string-like API whose edits return new ropes.
>
> **Picture:** the clerk's window: "give me page 300", "add this here", "give me yesterday's binder".

- **Caller:** `build(String)`, `insert(t, i, s)`, `delete(t, from, to)`, `charAt(t, i)`, `substring(t, from, to)`, `text(t)`, `t.len`, `lineCount(t)`, `offsetOfLine(t, k)`, `lineOf(t, i)`; `TextBuffer.insert`, `delete`, `undo`, `redo`, `text`.
- **Errors:** an index out of range throws `IndexOutOfBoundsException`; inserting at `len` (the end) is allowed.
- **For checks:** `check(t)`, `leaves(t)`, `nodes(t, seen)`, `made`.
- **In real systems, as I know them:** the SGI STL had `rope<char>`; Xi editor and Zed use ropes of B-tree nodes (the `ropey` and `xi-rope` crates in Rust); VS Code uses a piece tree (a piece table kept in a red-black tree); Emacs uses a gap buffer. The JDK has none; `StringBuilder` is one array.

## 6. The key design decisions
> **In one line:** twelve decisions; each planted bug undoes one, and three tempting changes turn out not to matter.
>
> **Picture:** the clerk's rules, each written after a lost page.

1. **`charAt` goes right at i == weight.** The weight is the left length, so index weight is the first char of the right side. Going left read past the end of a 4-char leaf: "Index 4 out of bounds for length 4" (2 tests, 1,363 of 2,000 random runs).
2. **The line count is newlines + 1.** An empty text has one line, and "a\nbb\n\nccc" has 4. Counting newlines gave 0 and 3 (2 tests, 1,868 runs).
3. **Join rebalances.** Without rotations, typing 1,000 chars at the end gave height 996: every `charAt` walked a list (5 tests, 1,697 runs).
4. **A double rotation for a zig-zag.** When the taller child is heavy on the inside, a single rotation only moves the problem to the other side: children of heights 2 and 0 after test 3's edits (2 tests, 1,339 runs).
5. **A long string becomes many leaves.** Keeping a 100-char insert as one leaf breaks the limit, and every later edit inside it copies all of it (5 tests, 1,770 runs).
6. **`delete(from, to)` is half-open:** it removes chars from to to − 1. Removing one more turned "abcdefghijklmnop" minus 3..9 into "abcklmnop" instead of "abcjklmnop" (2 tests, 1,574 runs).
7. **`substring` subtracts the weight on the right.** Without it, the right child was read at the parent's offsets: chars 3 to 13 came out as "37bf" instead of "3456789abc" (1 test, 1,556 runs).
8. **A node's newline count includes both children.** Counting only the left made line 2 of "a\nbb\n\nccc" "out of range" (1 test, 1,752 runs).
9. **`offsetOfLine` goes left when k <= the left count.** The k-th newline is in the left child if the left has at least k; with `<`, the walk went right too early and ran off the end of a leaf (1 test, 1,367 runs).
10. **Inserting at the end is allowed:** the valid insert positions are 0 to len. Rejecting `i == len` made every append, and every insert into the empty rope, throw (4 tests, 1,957 runs).
11. **Undo saves the version before the edit.** Saving the new one made the first undo do nothing: "ello world" twice (1 test, 1,957 runs).
12. **Leaves merge only up to `MAX`.** Merging up to twice the limit made leaves of 8 chars with a limit of 4 (5 tests, 1,781 runs).
- **Harmless:** splitting a node at exactly its weight by going into the left child (the left split returns the whole left child and `EMPTY`, and joining `EMPTY` changes nothing), a recursive `charAt` instead of the loop, and testing the "right side taller" case first in `join` (the two cases can't both hold). Each passed all 12 tests and all 2,000 random runs.

## 7. The full program
> **In one line:** the rope, the buffer, the planted bugs, the tests, the model check and the experiments, in one file.
>
> **Picture:** the cards, the clerk's rules and the auditor in one binder.

```java
import java.util.*;
import java.util.function.Supplier;

public class RopeLab {
    static String BUG = "";                                                      // the planted bug for a mutant run ("" = the real design)
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static int MAX = 8;                                                          // the longest leaf; tests and random runs use small values so the tree has shape
    static long made = 0;                                                        // nodes and leaves created, for the sharing experiments

    // ---------- the rope: immutable, so every old root stays a valid version ----------
    static final class Rope {
        final Rope l, r; final String s; final int len, nl, h;                   // a leaf has s; a node has l and r; len, newline count and height are cached
        Rope(String s) { this.l = null; this.r = null; this.s = s; len = s.length(); int c = 0; for (int i = 0; i < len; i++) if (s.charAt(i) == '\n') c++; nl = c; h = 0; made++; }
        Rope(Rope l, Rope r) { this.l = l; this.r = r; s = null; len = l.len + r.len; nl = bug("node newlines count only the left child") ? l.nl : l.nl + r.nl; h = 1 + Math.max(l.h, r.h); made++; }
        boolean leaf() { return s != null; }
        int weight() { return l.len; }                                            // the length of the left subtree: what charAt compares against
    }
    static final Rope EMPTY = new Rope("");

    static Rope build(String s) { return build(s, 0, s.length()); }
    static Rope build(String s, int from, int to) {                              // a balanced tree of leaves of at most MAX chars
        if (to - from == 0) return EMPTY;
        if (to - from <= MAX || bug("a long string becomes one leaf")) return new Rope(s.substring(from, to));
        int chunks = (to - from + MAX - 1) / MAX, mid = from + (chunks / 2) * MAX;
        return new Rope(build(s, from, mid), build(s, mid, to));
    }

    static Rope bal(Rope a, Rope b) {                                             // a node of a and b, rotated if their heights differ by 2
        if (a.h > b.h + 1) {
            if (a.l.h >= a.r.h || bug("only single rotations")) return new Rope(a.l, new Rope(a.r, b));
            return new Rope(new Rope(a.l, a.r.l), new Rope(a.r.r, b));
        }
        if (b.h > a.h + 1) {
            if (b.r.h >= b.l.h || bug("only single rotations")) return new Rope(new Rope(a, b.l), b.r);
            return new Rope(new Rope(a, b.l.l), new Rope(b.l.r, b.r));
        }
        return new Rope(a, b);
    }
    static int limit() { return bug("leaves merge up to twice the limit") ? 2 * MAX : MAX; }
    static Rope join(Rope a, Rope b) {                                            // a then b, balanced, merging small leaves at the seam
        if (a.len == 0) return b;
        if (b.len == 0) return a;
        if (bug("join never rebalances")) return a.leaf() && b.leaf() && a.len + b.len <= limit() ? new Rope(a.s + b.s) : new Rope(a, b);
        if (bug("join checks the right side first")) { if (b.h > a.h + 1) return bal(join(a, b.l), b.r); if (a.h > b.h + 1) return bal(a.l, join(a.r, b)); }
        if (a.h > b.h + 1) return bal(a.l, join(a.r, b));
        if (b.h > a.h + 1) return bal(join(a, b.l), b.r);
        if (a.leaf() && b.leaf() && a.len + b.len <= limit()) return new Rope(a.s + b.s);
        if (b.leaf() && !a.leaf() && a.r.leaf() && a.r.len + b.len <= limit()) return new Rope(a.l, new Rope(a.r.s + b.s));
        if (a.leaf() && !b.leaf() && b.l.leaf() && a.len + b.l.len <= limit()) return new Rope(new Rope(a.s + b.l.s), b.r);
        return new Rope(a, b);
    }
    static Rope[] split(Rope t, int i) {                                         // [first i chars, the rest]
        if (i == 0) return new Rope[] { EMPTY, t };
        if (i == t.len) return new Rope[] { t, EMPTY };
        if (t.leaf()) return new Rope[] { new Rope(t.s.substring(0, i)), new Rope(t.s.substring(i)) };
        int w = t.weight();
        if (i < w || (i == w && bug("split at the weight goes left"))) { Rope[] p = split(t.l, i); return new Rope[] { p[0], join(p[1], t.r) }; }
        Rope[] p = split(t.r, i - w); return new Rope[] { join(t.l, p[0]), p[1] };
    }
    static Rope insert(Rope t, int i, String s) {
        if (i < 0 || (bug("insert rejects the end") ? i >= t.len : i > t.len)) throw new IndexOutOfBoundsException("insert at " + i + " of " + t.len);
        Rope[] p = split(t, i); return join(join(p[0], build(s)), p[1]);
    }
    static Rope delete(Rope t, int from, int to) {                               // remove [from, to)
        if (bug("delete removes one more")) to = Math.min(t.len, to + 1);
        if (from < 0 || to > t.len || from > to) throw new IndexOutOfBoundsException("delete " + from + ".." + to + " of " + t.len);
        return join(split(t, from)[0], split(t, to)[1]);
    }
    static char charAt(Rope t, int i) {
        if (i < 0 || i >= t.len) throw new IndexOutOfBoundsException("charAt " + i + " of " + t.len);
        if (bug("charAt walks recursively")) return charAtRec(t, i);
        while (!t.leaf()) { int w = t.weight(); if (i < w || (i == w && bug("charAt goes left at the weight"))) t = t.l; else { i -= w; t = t.r; } }
        return t.s.charAt(i);
    }
    static char charAtRec(Rope t, int i) { return t.leaf() ? t.s.charAt(i) : i < t.weight() ? charAtRec(t.l, i) : charAtRec(t.r, i - t.weight()); }
    static String substring(Rope t, int from, int to) {
        if (from < 0 || to > t.len || from > to) throw new IndexOutOfBoundsException("substring " + from + ".." + to + " of " + t.len);
        StringBuilder sb = new StringBuilder(to - from); append(t, from, to, sb); return sb.toString();
    }
    static void append(Rope t, int from, int to, StringBuilder sb) {             // append chars [from, to) of t
        if (from >= to) return;
        if (t.leaf()) { sb.append(t.s, from, to); return; }
        int w = t.weight();
        if (from < w) append(t.l, from, Math.min(to, w), sb);
        if (to > w) { if (bug("substring forgets the weight on the right")) append(t.r, Math.max(from, 0), Math.min(to, t.r.len), sb); else append(t.r, Math.max(from - w, 0), to - w, sb); }
    }
    static String text(Rope t) { return substring(t, 0, t.len); }
    static int lineCount(Rope t) { return bug("line count is the newline count") ? t.nl : t.nl + 1; }
    static int offsetOfLine(Rope t, int k) {                                     // where line k (from 0) starts: just after the k-th newline
        if (k < 0 || k > t.nl) throw new IndexOutOfBoundsException("line " + k + " of " + (t.nl + 1));
        if (k == 0) return 0;
        int off = 0;
        while (!t.leaf()) { if (bug("offsetOfLine compares with <") ? k < t.l.nl : k <= t.l.nl) t = t.l; else { k -= t.l.nl; off += t.l.len; t = t.r; } }
        for (int i = 0; ; i++) if (t.s.charAt(i) == '\n' && --k == 0) return off + i + 1;
    }
    static int lineOf(Rope t, int i) {                                           // the line (from 0) holding offset i: the newlines before it
        if (i < 0 || i > t.len) throw new IndexOutOfBoundsException("offset " + i + " of " + t.len);
        int c = 0;
        while (!t.leaf()) { int w = t.weight(); if (i <= w) t = t.l; else { c += t.l.nl; i -= w; t = t.r; } }
        for (int j = 0; j < i; j++) if (t.s.charAt(j) == '\n') c++;
        return c;
    }
    static int leaves(Rope t) { return t.len == 0 ? 0 : t.leaf() ? 1 : leaves(t.l) + leaves(t.r); }
    static int nodes(Rope t, Set<Rope> seen) { if (t.len == 0 || !seen.add(t)) return 0; return t.leaf() ? 1 : 1 + nodes(t.l, seen) + nodes(t.r, seen); }
    static String check(Rope t) {                                                // the invariants; null if they hold
        if (t.len == 0) return t == EMPTY ? null : "an empty rope that isn't EMPTY";
        return check0(t);
    }
    static String check0(Rope t) {
        if (t.leaf()) { if (t.len == 0) return "an empty leaf"; if (t.len > MAX) return "a leaf of " + t.len + " chars (limit " + MAX + ")"; return null; }
        String e = check0(t.l); if (e == null) e = check0(t.r); if (e != null) return e;
        if (t.len != t.l.len + t.r.len) return "a wrong length";
        if (t.nl != t.l.nl + t.r.nl) return "a node with " + t.nl + " newlines, its children have " + (t.l.nl + t.r.nl);
        if (t.h != 1 + Math.max(t.l.h, t.r.h)) return "a wrong height";
        if (Math.abs(t.l.h - t.r.h) > 1) return "children of heights " + t.l.h + " and " + t.r.h;
        return null;
    }

    // ---------- the editor buffer: a root plus undo and redo stacks of roots ----------
    static final class TextBuffer {
        Rope rope = EMPTY; final ArrayDeque<Rope> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
        void apply(Rope next) { if (bug("undo saves the new version")) undo.push(next); else undo.push(rope); rope = next; redo.clear(); }
        void insert(int i, String s) { apply(RopeLab.insert(rope, i, s)); }
        void delete(int from, int to) { apply(RopeLab.delete(rope, from, to)); }
        boolean undo() { if (undo.isEmpty()) return false; redo.push(rope); rope = undo.pop(); return true; }
        boolean redo() { if (redo.isEmpty()) return false; undo.push(rope); rope = redo.pop(); return true; }
        String text() { return RopeLab.text(rope); }
    }

    // ---------- the tests ----------
    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String got; int m = MAX; try { got = body.get(); } catch (RuntimeException e) { got = e.getClass().getSimpleName() + ": " + e.getMessage(); } finally { MAX = m; }
        if (got == null) passed++; else failed++; if (!quiet) System.out.println("  " + (got == null ? "PASS " : "FAIL ") + name + (got == null ? "" : "  got: " + got));
    }
    static boolean throwsIOOBE(Runnable r) { try { r.run(); return false; } catch (IndexOutOfBoundsException e) { return true; } }
    static double avlBound(Rope t) { return 1.4405 * Math.log(leaves(t) + 2) / Math.log(2) - 0.3277; }
    static String bal(Rope t) { String e = check(t); return e != null ? e : t.h > avlBound(t) ? "height " + t.h + " over the AVL bound " + String.format("%.1f", avlBound(t)) : null; }
    static void suite() {
        MAX = 4;
        test("1. empty: length 0, one line, charAt(0) throws", () -> { Rope t = build(""); return t.len == 0 && lineCount(t) == 1 && text(t).isEmpty() && throwsIOOBE(() -> charAt(t, 0)) && offsetOfLine(t, 0) == 0 && check(t) == null ? null : "lines " + lineCount(t); });
        test("2. build 'hello, rope world' with 4-char leaves", () -> { String s = "hello, rope world"; Rope t = build(s); StringBuilder c = new StringBuilder(); for (int i = 0; i < t.len; i++) c.append(charAt(t, i));
            return c.toString().equals(s) && text(t).equals(s) && leaves(t) == 5 && check(t) == null ? null : "leaves " + leaves(t) + ", " + check(t); });
        test("3. insert in the middle, at 0 and at the end", () -> { Rope t = build("held"); t = insert(t, 2, "llo wor"); t = insert(t, 0, ">"); t = insert(t, t.len, "!");
            return text(t).equals(">hello world!") && check(t) == null ? null : text(t) + " " + check(t); });
        test("4. delete a middle range, the first char, and then everything", () -> { Rope t = build("abcdefghijklmnop"); t = delete(t, 3, 9); String a = text(t); t = delete(t, 0, 1); String b = text(t); t = delete(t, 0, t.len);
            return a.equals("abcjklmnop") && b.equals("bcjklmnop") && t == EMPTY ? null : a + " / " + b + " / '" + text(t) + "'"; });
        test("5. substring across three leaves", () -> { Rope t = build("0123456789abcdef"); String s = substring(t, 3, 13), e = substring(t, 7, 7);
            return s.equals("3456789abc") && e.isEmpty() && substring(t, 12, 16).equals("cdef") ? null : s + " | " + substring(t, 12, 16); });
        test("6. charAt on both sides of every leaf boundary", () -> { String s = "abcdefghijklmnopqrstuvwxyz"; Rope t = build(s); for (int i = 3; i < s.length(); i += 4) { if (charAt(t, i) != s.charAt(i) || charAt(t, i + 1 < s.length() ? i + 1 : i) != s.charAt(i + 1 < s.length() ? i + 1 : i)) return "charAt " + i + " = " + charAt(t, i) + ", " + (i + 1) + " = " + charAt(t, i + 1); } return null; });
        test("7. typing 1,000 chars one at a time at the end: full leaves, balanced", () -> { Rope t = EMPTY; StringBuilder m = new StringBuilder(); for (int i = 0; i < 1_000; i++) { char c = (char) ('a' + i % 26); t = insert(t, t.len, "" + c); m.append(c); }
            String e = bal(t); return e == null && text(t).contentEquals(m) && leaves(t) <= 1_000 / MAX * 2 ? e : "leaves " + leaves(t) + ", height " + t.h + ", " + e; });
        test("8. 2,000 inserts at the front, then 2,000 in the middle: height within the AVL bound", () -> { Rope t = EMPTY; for (int i = 0; i < 2_000; i++) t = insert(t, 0, "xy" + (char) ('a' + i % 26)); String e1 = bal(t);
            for (int i = 0; i < 2_000; i++) t = insert(t, t.len / 2 + (i % 3), "" + (char) ('A' + i % 26)); String e2 = bal(t); return e1 == null && e2 == null ? null : e1 + " / " + e2; });
        test("9. lines: 'a\\nbb\\n\\nccc' has 4 lines starting at 0, 2, 5, 6", () -> { Rope t = build("a\nbb\n\nccc"); int[] off = new int[4]; for (int k = 0; k < 4; k++) off[k] = offsetOfLine(t, k);
            int[] lo = new int[t.len + 1]; for (int i = 0; i <= t.len; i++) lo[i] = lineOf(t, i);
            return lineCount(t) == 4 && Arrays.equals(off, new int[] { 0, 2, 5, 6 }) && Arrays.equals(lo, new int[] { 0, 0, 1, 1, 1, 2, 3, 3, 3, 3 }) && check(t) == null ? null : "lines " + lineCount(t) + ", starts " + Arrays.toString(off) + ", lineOf " + Arrays.toString(lo) + ", " + check(t); });
        test("10. a 100-char insert is cut into 4-char leaves", () -> { String s = "x".repeat(50) + "y".repeat(50); Rope t = insert(build("ab"), 1, s); return text(t).equals("a" + s + "b") && check(t) == null && leaves(t) >= 26 ? null : "leaves " + leaves(t) + ", " + check(t); });
        test("11. undo twice, redo once; an old version never changes", () -> { TextBuffer b = new TextBuffer(); b.insert(0, "hello"); Rope v1 = b.rope; b.insert(5, " world"); b.delete(0, 1);
            String s3 = b.text(); b.undo(); String s2 = b.text(); b.undo(); String s1 = b.text(); b.redo(); String r = b.text(); b.insert(0, "J");
            return s3.equals("ello world") && s2.equals("hello world") && s1.equals("hello") && r.equals("hello world") && text(v1).equals("hello") && !b.redo() ? null : s3 + " | " + s2 + " | " + s1 + " | " + r; });
        test("12. one insert into 10,000 chars makes O(log n) new nodes and shares the rest", () -> { Rope t = build("z".repeat(10_000)); long m0 = made; Rope u = insert(t, 5_003, "Q"); long fresh = made - m0;
            Set<Rope> seen = new HashSet<>(); int a = nodes(t, seen), both = a + nodes(u, seen), shared = a + nodes(u, new HashSet<>()) - both;
            return fresh <= 6 * (t.h + 1) && shared >= nodes(u, new HashSet<>()) - 6 * (t.h + 1) && text(t).equals("z".repeat(10_000)) && charAt(u, 5_003) == 'Q' && check(u) == null ? null : "new " + fresh + ", shared " + shared + ", height " + t.h; });
    }
    static int failsOf(String mutant) { BUG = mutant; quiet = true; int f0 = failed, p0 = passed; suite(); int f = failed - f0; failed = f0; passed = p0; quiet = false; BUG = ""; return f; }

    static final String[] MUTANTS = { "charAt goes left at the weight", "line count is the newline count", "join never rebalances", "only single rotations",
        "a long string becomes one leaf", "delete removes one more", "substring forgets the weight on the right", "node newlines count only the left child",
        "offsetOfLine compares with <", "insert rejects the end", "undo saves the new version", "leaves merge up to twice the limit" };
    static final String[] HARMLESS = { "split at the weight goes left", "charAt walks recursively", "join checks the right side first" };

    // ---------- the model check: a TextBuffer against a StringBuilder and a list of old strings ----------
    static String rnd(Random r, int n) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < n; i++) { int k = r.nextInt(10); sb.append(k == 0 ? '\n' : (char) ('a' + r.nextInt(26))); } return sb.toString(); }
    static String randomRun(long seed, long[] st) {
        Random r = new Random(seed); int[] maxes = { 2, 3, 4, 8, 16 }; MAX = maxes[r.nextInt(maxes.length)];
        TextBuffer b = new TextBuffer(); StringBuilder m = new StringBuilder(); ArrayDeque<String> mu = new ArrayDeque<>(), mr = new ArrayDeque<>();
        int steps = 1 + r.nextInt(60);
        try {
            for (int step = 0; step < steps; step++) {
                st[0]++; int op = r.nextInt(10), n = m.length();
                if (op < 4) { int i = r.nextInt(n + 1), len = r.nextInt(5) == 0 ? 1 + r.nextInt(120) : 1 + r.nextInt(6); if (r.nextInt(4) == 0) i = n; String s = rnd(r, len);
                    mu.push(m.toString()); mr.clear(); m.insert(i, s); b.insert(i, s); st[1] += len; }
                else if (op < 6) { if (n == 0) continue; int f = r.nextInt(n), t = Math.min(n, f + (r.nextInt(4) == 0 ? r.nextInt(n + 1) : 1 + r.nextInt(8))); if (r.nextInt(8) == 0) { f = 0; t = n; }
                    mu.push(m.toString()); mr.clear(); m.delete(f, t); b.delete(f, t); st[2] += t - f; }
                else if (op == 6) { st[3]++; boolean u = b.undo(), mok = !mu.isEmpty(); if (u != mok) return "step " + step + ": undo returned " + u; if (mok) { mr.push(m.toString()); m.setLength(0); m.append(mu.pop()); } }
                else if (op == 7) { st[3]++; boolean u = b.redo(), mok = !mr.isEmpty(); if (u != mok) return "step " + step + ": redo returned " + u; if (mok) { mu.push(m.toString()); m.setLength(0); m.append(mr.pop()); } }
                else { // probes
                    Rope t = b.rope; n = m.length();
                    if (n > 0) for (int q = 0; q < 3; q++) { int i = r.nextInt(n); if (charAt(t, i) != m.charAt(i)) return "step " + step + ": charAt " + i + " = '" + charAt(t, i) + "', want '" + m.charAt(i) + "'"; }
                    int f = r.nextInt(n + 1), e = f + r.nextInt(n - f + 1); if (!substring(t, f, e).equals(m.substring(f, e))) return "step " + step + ": substring " + f + ".." + e + " differs";
                    int lines = 1; for (int i = 0; i < n; i++) if (m.charAt(i) == '\n') lines++; if (lineCount(t) != lines) return "step " + step + ": " + lineCount(t) + " lines, want " + lines;
                    int k = r.nextInt(lines), want = 0; for (int i = 0, c = 0; c < k; i++) if (m.charAt(i) == '\n' && ++c == k) want = i + 1;
                    if (offsetOfLine(t, k) != want) return "step " + step + ": line " + k + " starts at " + offsetOfLine(t, k) + ", want " + want;
                    int o = r.nextInt(n + 1), lw = 0; for (int i = 0; i < o; i++) if (m.charAt(i) == '\n') lw++; if (lineOf(t, o) != lw) return "step " + step + ": offset " + o + " on line " + lineOf(t, o) + ", want " + lw;
                    st[4]++; }
                if (b.rope.len != m.length()) return "step " + step + ": length " + b.rope.len + ", want " + m.length();
                String e = bal(b.rope); if (e != null) return "step " + step + ": " + e;
                if (!b.text().contentEquals(m)) return "step " + step + ": the text differs";
            }
            while (b.undo()) { if (mu.isEmpty()) return "an extra undo"; if (!b.text().equals(mu.pop())) return "an old version changed"; }
            if (!mu.isEmpty()) return "undo ran out " + mu.size() + " early";
        } catch (RuntimeException ex) { return ex.getClass().getSimpleName() + ": " + ex.getMessage(); }
        return null;
    }
    static String[] runs(long[][] st) { String[] res = new String[2_001]; for (int sd = 1; sd <= 2_000; sd++) res[sd] = randomRun(sd, st[sd]); return res; }

    // ---------- experiments ----------
    static void experiments() {
        MAX = 64; Random r = new Random(83);
        Rope t = EMPTY; long chars = 0; for (int i = 0; i < 100_000; i++) { String s = rnd(r, 1 + r.nextInt(20)); t = insert(t, r.nextInt(t.len + 1), s); chars += s.length(); }
        System.out.printf("100,000 random inserts of 1-20 chars (64-char leaves): %,d chars, %,d leaves (%.1f chars each), height %d (AVL bound %.1f, log2 of the leaves %.1f), invariants %s%n",
            t.len, leaves(t), t.len / (double) leaves(t), t.h, avlBound(t), Math.log(leaves(t)) / Math.log(2), check(t) == null ? "hold" : check(t));
        Rope big = build(rnd(new Random(1), 1_000_000)); Rope v = big; long m0 = made; Set<Rope> seen = new HashSet<>(); nodes(big, seen); List<Rope> versions = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) { if (r.nextBoolean()) v = insert(v, r.nextInt(v.len + 1), rnd(r, 1 + r.nextInt(10))); else { int f = r.nextInt(v.len - 10); v = delete(v, f, f + 1 + r.nextInt(10)); } versions.add(v); }
        long fresh = made - m0; for (Rope x : versions) nodes(x, seen); int perVersion = nodes(big, new HashSet<>());
        System.out.printf("1,000 versions of a 1,000,000-char rope (each one edit apart): %,d new nodes and leaves in all (%.1f an edit; the rope has %,d, height %d); all 1,001 versions together hold %,d distinct pieces, against %,d if each were a copy%n",
            fresh, fresh / 1_000.0, perVersion, big.h, seen.size(), 1_001L * perVersion);
        long copyChars = big.len, leafChars = 0; for (Rope x : versions) copyChars += x.len; for (Rope x : seen) if (x.leaf()) leafChars += x.len;
        System.out.printf("  every version as its own String: %,d chars; the distinct leaves of all 1,001 ropes: %,d chars (%,d more than the first rope)%n", copyChars, leafChars, leafChars - big.len);
        Rope typed = EMPTY; for (int i = 0; i < 100_000; i++) typed = insert(typed, typed.len, (i % 61 == 60) ? "\n" : "k");
        System.out.printf("typing 100,000 chars at the end one at a time: %,d leaves (%.1f chars each), height %d, %,d lines; line 1,000 starts at offset %,d; offset 50,000 is on line %,d%n",
            leaves(typed), typed.len / (double) leaves(typed), typed.h, lineCount(typed), offsetOfLine(typed, 1_000), lineOf(typed, 50_000));
        Rope mid = EMPTY; for (int i = 0; i < 100_000; i++) mid = insert(mid, mid.len / 2, "k");
        System.out.printf("typing 100,000 chars one at a time at the middle: %,d leaves (%.1f chars each), height %d%n", leaves(mid), mid.len / (double) leaves(mid), mid.h);
    }

    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int fails = failsOf(mu); if (fails > 0) killed++;
            BUG = mu; String[] res = runs(new long[2_001][5]); BUG = ""; int bad = 0; String first = null; for (int sd = 1; sd <= 2_000; sd++) if (res[sd] != null) { bad++; if (first == null) first = "seed " + sd + ": " + res[sd]; }
            System.out.printf("  %-44s %-17s | random runs: fails %,5d of 2,000; first: %s%n", mu, fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED", bad, first == null ? "-" : first); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        long[][] st = new long[2_001][5]; String[] res = runs(st); long[] stats = new long[5]; int realBad = 0;
        for (int sd = 1; sd <= 2_000; sd++) { for (int j = 0; j < 5; j++) stats[j] += st[sd][j]; if (res[sd] != null) { realBad++; System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("random runs (leaf limits 2, 3, 4, 8, 16; 1-60 steps of inserts, deletes, undo, redo and probes): real design fails %d of 2,000%n", realBad);
        System.out.printf("  steps %,d (chars inserted %,d, deleted %,d; undo or redo %,d; probe rounds %,d)%n", stats[0], stats[1], stats[2], stats[3], stats[4]);
        System.out.println("variants that look like bugs but never broke a test or a random run:");
        for (String mu : HARMLESS) { int fails = failsOf(mu); BUG = mu; String[] hr = runs(new long[2_001][5]); BUG = ""; int bad = 0; for (int sd = 1; sd <= 2_000; sd++) if (hr[sd] != null) bad++;
            System.out.printf("  %-44s %d failing tests, fails %d of 2,000%n", mu, fails, bad); }
        experiments();
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  PASS 1. empty: length 0, one line, charAt(0) throws
  PASS 2. build 'hello, rope world' with 4-char leaves
  PASS 3. insert in the middle, at 0 and at the end
  PASS 4. delete a middle range, the first char, and then everything
  PASS 5. substring across three leaves
  PASS 6. charAt on both sides of every leaf boundary
  PASS 7. typing 1,000 chars one at a time at the end: full leaves, balanced
  PASS 8. 2,000 inserts at the front, then 2,000 in the middle: height within the AVL bound
  PASS 9. lines: 'a\nbb\n\nccc' has 4 lines starting at 0, 2, 5, 6
  PASS 10. a 100-char insert is cut into 4-char leaves
  PASS 11. undo twice, redo once; an old version never changes
  PASS 12. one insert into 10,000 chars makes O(log n) new nodes and shares the rest
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  charAt goes left at the weight               killed by 2 tests | random runs: fails 1,363 of 2,000; first: seed 1: StringIndexOutOfBoundsException: Index 2 out of bounds for length 2
  line count is the newline count              killed by 2 tests | random runs: fails 1,868 of 2,000; first: seed 1: step 8: 1 lines, want 2
  join never rebalances                        killed by 5 tests | random runs: fails 1,697 of 2,000; first: seed 1: step 4: children of heights 1 and 3
  only single rotations                        killed by 2 tests | random runs: fails 1,339 of 2,000; first: seed 1: step 7: children of heights 4 and 1
  a long string becomes one leaf               killed by 5 tests | random runs: fails 1,770 of 2,000; first: seed 1: step 1: a leaf of 3 chars (limit 2)
  delete removes one more                      killed by 2 tests | random runs: fails 1,574 of 2,000; first: seed 1: step 11: length 22, want 23
  substring forgets the weight on the right    killed by 1 test  | random runs: fails 1,556 of 2,000; first: seed 1: step 8: substring 10..16 differs
  node newlines count only the left child      killed by 1 test  | random runs: fails 1,752 of 2,000; first: seed 1: step 6: a node with 0 newlines, its children have 1
  offsetOfLine compares with <                 killed by 1 test  | random runs: fails 1,367 of 2,000; first: seed 1: StringIndexOutOfBoundsException: Index 2 out of bounds for length 2
  insert rejects the end                       killed by 4 tests | random runs: fails 1,957 of 2,000; first: seed 1: IndexOutOfBoundsException: insert at 0 of 0
  undo saves the new version                   killed by 1 test  | random runs: fails 1,957 of 2,000; first: seed 1: step 18: length 35, want 31
  leaves merge up to twice the limit           killed by 5 tests | random runs: fails 1,781 of 2,000; first: seed 1: step 2: a leaf of 4 chars (limit 2)
  12/12 mutants killed
random runs (leaf limits 2, 3, 4, 8, 16; 1-60 steps of inserts, deletes, undo, redo and probes): real design fails 0 of 2,000
  steps 61,281 (chars inserted 366,020, deleted 178,059; undo or redo 12,193; probe rounds 12,235)
variants that look like bugs but never broke a test or a random run:
  split at the weight goes left                0 failing tests, fails 0 of 2,000
  charAt walks recursively                     0 failing tests, fails 0 of 2,000
  join checks the right side first             0 failing tests, fails 0 of 2,000
100,000 random inserts of 1-20 chars (64-char leaves): 1,051,421 chars, 24,409 leaves (43.1 chars each), height 18 (AVL bound 20.7, log2 of the leaves 14.6), invariants hold
1,000 versions of a 1,000,000-char rope (each one edit apart): 49,253 new nodes and leaves in all (49.3 an edit; the rope has 31,249, height 14); all 1,001 versions together hold 57,863 distinct pieces, against 31,280,249 if each were a copy
  every version as its own String: 1,001,002,163 chars; the distinct leaves of all 1,001 ropes: 1,066,493 chars (66,493 more than the first rope)
typing 100,000 chars at the end one at a time: 1,563 leaves (64.0 chars each), height 11, 1,640 lines; line 1,000 starts at offset 61,000; offset 50,000 is on line 819
typing 100,000 chars one at a time at the middle: 1,564 leaves (63.9 chars each), height 11
```

- **Balance:** a balanced tree of height h has at least F(h + 2) leaves (Fibonacci numbers), so h ≤ 1.4405 × log2(leaves + 2) − 0.3277; with 24,409 leaves that is 20.7, and the rope had height 18. A perfectly balanced tree would have about 15.
- **Leaves of 43 chars on average after random inserts:** splitting a leaf leaves two short ones, and a merge only happens when a join puts two pieces side by side that fit together. Typing in one place keeps merging into the same leaf, so it fills leaves to 64.
- **Sharing:** an edit of a 1,000,000-char rope of height 14 makes about 49 pieces: each split and join walks a path of about 14 nodes, and an insert does one split and two joins. The 1,001 versions held 57,863 distinct pieces, not 31 million.
- **Lines:** with a newline every 61 chars, line 1,000 starts at 61,000, and offset 50,000 is on line 819 (50,000 / 61 = 819.7).

## 8. How the built-in pieces work inside
> **In one line:** `String.substring` copies, compact strings, `System.arraycopy`, string concatenation, `ArrayDeque` as a stack, and identity hashing.
>
> **Picture:** the clerk's tools: scissors that copy, a glue stick, and a stack tray.

- **`String.substring` copies** the chars into a new string (since JDK 7u6, as I know it); it doesn't share the old array. So a split copies at most one leaf, which is why leaves are short.
- **Compact strings (JDK 9, JEP 254):** a `String` or `StringBuilder` of Latin-1 text stores one byte a char. This lab's text is ASCII, so `StringBuilder.insert` moves about 0.5 MB per insert on average, with one `System.arraycopy`.
- **`System.arraycopy`** is an intrinsic: a tuned memory move. That is why a `StringBuilder` insert into 1,000,000 chars is microseconds, not milliseconds, and why the rope wins by 3.4–4.4 times here, not by 1,000.
- **`a.s + b.s`:** string concatenation compiles to an `invokedynamic` call to `StringConcatFactory` (JDK 9, JEP 280), which sizes the result once.
- **`ArrayDeque` as a stack:** `push` and `pop` work at the head; it is faster than the old `Stack` class, which is synchronized.
- **`HashSet<Rope>`:** `Rope` doesn't override `equals` or `hashCode`, so the set counts distinct objects by identity, which is what "shared pieces" means.

## 9. Dry run of three tests
> **In one line:** follow the weights by hand.
>
> **Picture:** the clerk showing her working on the back of a card.

- **Test 2, build and `charAt`:** "hello, rope world" has 17 chars; with `MAX` 4 that is 5 chunks, split after 2 chunks (8 chars). The left half is node("hell", "o, r"); the right half (9 chars, 3 chunks) is node("ope ", node("worl", "d")). Heights 1 and 2: balanced. `charAt(13)`: root weight 8, 13 ≥ 8, go right with 5; weight 4, 5 ≥ 4, go right with 1; weight 4, 1 < 4, go left: "worl"[1] = 'o'. `charAt(4)`: root weight 8, go left with 4; weight 4: 4 is not < 4, so go right with 0: "o, r"[0] = 'o'. The planted bug went left at 4 == 4 and asked "hell" for index 4.
- **Test 9, lines:** "a\nbb\n\nccc" (9 chars) builds as node("a\nbb", node("\n\ncc", "c")): newline counts 1 on the left, 2 on the right, 3 at the root, so 4 lines. `offsetOfLine(2)`: k = 2 > 1 (left), so k = 1, offset 4, go right; k = 1 ≤ 2, go left into "\n\ncc"; the first newline is at 0, so line 2 starts at 4 + 0 + 1 = 5. `lineOf(5)`: 5 > weight 4, so count 1 and go right with 1; 1 ≤ 4, go left; one newline before index 1 of "\n\ncc": line 2.
- **Test 11, undo:** insert "hello" (undo stack: [EMPTY]), insert " world" at 5 (["hello", EMPTY]), delete 0..1 ("ello world"; ["hello world", "hello", EMPTY]). Undo: redo gets "ello world", current "hello world". Undo: current "hello". Redo: current "hello world". Insert "J" at 0: redo is cleared, so `redo()` returns false. The root saved after the first insert still reads "hello": nothing ever changed it.

## 10. Concurrency and time: where the rope wins, timed
> **In one line:** edits and old versions are cheap, single-char reads are slower, and immutability makes sharing between threads safe.
>
> **Picture:** the binder is quicker to edit than the scroll, slower to read one letter from, and anyone can be handed a copy of yesterday's binder for free.

```java
import java.util.*;

public class RopeTimed {                                                         // times RopeLab's rope (64-char leaves) against StringBuilder; numbers change on every run
    static volatile long sink;
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    interface Job { long run(); }
    static double time(Job j, int reps, double per) { for (int i = 0; i < 2; i++) sink += j.run(); double[] t = new double[reps]; for (int i = 0; i < reps; i++) { long s = System.nanoTime(); sink += j.run(); t[i] = (System.nanoTime() - s) / per; } return median(t); }
    public static void main(String[] a) {
        RopeLab.MAX = 64; Random r = new Random(831); String doc = RopeLab.rnd(r, 1_000_000);
        RopeLab.Rope base = RopeLab.build(doc); StringBuilder sbBase = new StringBuilder(doc);
        int[] pos = new int[10_000]; for (int i = 0; i < pos.length; i++) pos[i] = r.nextInt(900_000);
        double ri = time(() -> { RopeLab.Rope t = base; for (int p : pos) t = RopeLab.insert(t, p, "k"); return t.len; }, 5, pos.length),
               si = time(() -> { StringBuilder sb = new StringBuilder(sbBase); for (int p : pos) sb.insert(p, 'k'); return sb.length(); }, 5, pos.length);
        System.out.printf("1,000,000 chars, 10,000 one-char inserts at random places (median of 5, per insert): rope %.2f us, StringBuilder.insert %.2f us%n", ri / 1e3, si / 1e3);
        double rd = time(() -> { RopeLab.Rope t = base; for (int p : pos) t = RopeLab.delete(t, p, p + 10); return t.len; }, 5, pos.length),
               sd = time(() -> { StringBuilder sb = new StringBuilder(sbBase); for (int p : pos) sb.delete(p, p + 10); return sb.length(); }, 5, pos.length);
        System.out.printf("10,000 ten-char deletes: rope %.2f us, StringBuilder.delete %.2f us%n", rd / 1e3, sd / 1e3);
        int[] at = new int[1_000_000]; for (int i = 0; i < at.length; i++) at[i] = r.nextInt(1_000_000);
        double rc = time(() -> { long c = 0; for (int p : at) c += RopeLab.charAt(base, p); return c; }, 5, at.length),
               sc = time(() -> { long c = 0; for (int p : at) c += sbBase.charAt(p); return c; }, 5, at.length);
        System.out.printf("1,000,000 random charAt: rope %.1f ns, StringBuilder %.1f ns%n", rc, sc);
        double rt = time(() -> RopeLab.text(base).length(), 5, 1e6), st = time(() -> sbBase.toString().length(), 5, 1e6);
        System.out.printf("the whole text as a String: rope %.2f ms, StringBuilder.toString %.2f ms%n", rt, st);
        double rv = time(() -> { RopeLab.TextBuffer b = new RopeLab.TextBuffer(); b.rope = base; for (int i = 0; i < 1_000; i++) b.insert(pos[i], "k"); return b.undo.size(); }, 5, 1_000),
               sv = time(() -> { StringBuilder sb = new StringBuilder(sbBase); ArrayDeque<String> u = new ArrayDeque<>(); for (int i = 0; i < 1_000; i++) { u.push(sb.toString()); sb.insert(pos[i], 'k'); } return u.size(); }, 5, 1_000);
        System.out.printf("1,000 edits keeping every old version for undo (per edit): rope %.2f us, StringBuilder plus a String copy %.1f us%n", rv / 1e3, sv / 1e3);
        RopeLab.Rope t = base; StringBuilder sb = new StringBuilder(sbBase); for (int p : pos) { t = RopeLab.insert(t, p, "k"); sb.insert(p, 'k'); }
        System.out.println("check: after the inserts the texts are " + (RopeLab.text(t).contentEquals(sb) ? "equal" : "DIFFERENT") + ", height " + t.h + ", invariants " + (RopeLab.check(t) == null ? "hold" : RopeLab.check(t)));
    }
}
```

Real output (JDK 21):

```text
1,000,000 chars, 10,000 one-char inserts at random places (median of 5, per insert): rope 2.20 us, StringBuilder.insert 9.65 us
10,000 ten-char deletes: rope 2.18 us, StringBuilder.delete 8.96 us
1,000,000 random charAt: rope 125.5 ns, StringBuilder 0.5 ns
the whole text as a String: rope 0.66 ms, StringBuilder.toString 0.13 ms
1,000 edits keeping every old version for undo (per edit): rope 1.05 us, StringBuilder plus a String copy 216.7 us
check: after the inserts the texts are equal, height 17, invariants hold
```

- **Over 7 runs, a 1,000,000-char text, 64-char leaves:**

  | Operation | Rope (this lab) | `StringBuilder` |
  |---|---|---|
  | one-char insert at a random place | 2.2–2.8 µs | 9.4–10.2 µs |
  | ten-char delete at a random place | 1.9–2.2 µs | 8.4–9.0 µs |
  | an edit that keeps the old version for undo | 1.0–1.6 µs | 193–315 µs (with a `String` copy) |
  | random `charAt` | 118–134 ns | 0.5–1.2 ns |
  | the whole text as a `String` | 0.66–0.91 ms | 0.13–0.19 ms |

- **Edits:** the rope walks 14 to 17 levels and makes about 50 small objects; the `StringBuilder` moves half a megabyte. The gap grows with the text: at 100 MB the `StringBuilder` would move 100 times more and the rope would walk about 7 more levels.
- **Undo:** keeping the old version is one pointer for the rope and a 1,000,000-char copy for the `StringBuilder`; that is where the rope wins, by 180–247 times. This row's rope edit is quicker than the plain insert row because it times 1,000 edits from the original tree rather than 10,000; I didn't measure further why.
- **Reads:** a random `charAt` follows 15 pointers, most of them cache misses, against one array read. Editors read in runs (a screen of text), so they walk to a leaf once and then read on; an iterator over leaves (section 11) does that.
- **Threads:** a rope never changes after it is built, so any number of threads can read any version with no locks; that is how an editor can save, search or highlight a snapshot in the background while the user types. The `TextBuffer` itself is not thread-safe: keep its root in an `AtomicReference` or edit on one thread.
- **One machine's numbers:** another CPU or text gives other numbers; the ratios and how they grow are the point.

## 11. Extensibility: likely follow-ups
> **In one line:** B-tree nodes, slices instead of copies, more cached counts, iterators, and collaboration.
>
> **Picture:** the binder company's next models.

- **B-tree ropes:** nodes with up to 8 or 16 children and leaves of about 1 KB, like `ropey`, as I know it: fewer levels, fewer objects and better cache use than a binary tree.
- **Slices instead of copies:** leaves that point into an append-only buffer, the piece table of Day 24, so an insert copies nothing.
- **More cached counts:** code points, UTF-8 bytes and grapheme clusters per node, so a cursor can move by user-visible characters; the same walk as `lineOf`.
- **An iterator:** walk to the first leaf once, then step leaf by leaf (a stack of nodes), for search, rendering and saving at `StringBuilder` speed.
- **An undo tree and memory caps:** keep branches instead of clearing redo, and drop the oldest roots; Day 24's practice set has both.
- **Collaborative editing:** operational transforms or CRDTs on top; the rope stores the text, and immutable versions make "what did the other user see" easy to answer.

## 12. Common mistakes
> **In one line:** each of these appeared in today's runs.
>
> **Picture:** the clerk's lost pages.

1. **Going left at i == weight** (an index one past a leaf).
2. **Forgetting to subtract the weight when going right** (`substring` read the wrong chars).
3. **Joining without rebalancing** (height 996 for 1,000 chars).
4. **Only single rotations** (a zig-zag stays unbalanced).
5. **One leaf for a long insert,** or merges past the limit (huge leaves that every edit copies).
6. **A closed range in `delete`** (one char too many).
7. **A cached count that only adds the left child.**
8. **`<` instead of `<=` when choosing a child by count** (`offsetOfLine` ran off the leaf).
9. **Rejecting the end position for inserts** (no appends at all).
10. **Saving the new version on the undo stack** (the first undo does nothing).
11. **A wrong expected value in a test:** my "hello word" made the real design look broken.

## 13. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the head clerk's form.

- [ ] Leaves non-empty and at most `MAX` chars; the empty text is one shared `EMPTY`.
- [ ] Every node's length, newline count and height computed from its children, once, in the constructor.
- [ ] Children's heights within 1; single and double rotations, both sides.
- [ ] `charAt` goes right at i == weight; `lineOf` stays left there, because it counts the chars before i, and those are all in the left child.
- [ ] Ranges half-open; insert positions 0 to len; errors throw.
- [ ] Merge small neighbouring leaves at the seam, never past `MAX`.
- [ ] Nothing ever changes a node after it is built; old roots stay valid.
- [ ] Undo saves the version before the edit; a new edit clears redo.
- [ ] Checks: a `StringBuilder` model, the invariants after every step, every old version compared at the end.

## 14. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the clerk's FAQ.

1. **What is a rope?** A string kept as a balanced binary tree of short strings; each node stores the length of its left subtree so you can find any index in O(log n).
2. **Why not a `StringBuilder`?** An insert or delete in the middle moves everything after it: O(n). Here that was 9.4–10.2 µs against 2.2–2.8 µs for 1,000,000 chars, and it grows with the file. Keeping old versions means copying the whole text.
3. **What are the core operations?** Split and join; insert is split, join, join, and delete is split, split, join.
4. **How do you keep it balanced?** AVL rules in join: when one side is more than one level taller, join into its near side and rotate on the way back up. Or B-tree nodes.
5. **How do you find line 50,000?** Cache the newline count in each node and walk down by counts, then scan one leaf: O(log n + leaf size).
6. **Why is undo cheap?** The rope is immutable: an edit builds about 50 new nodes and shares the rest, so the old root is the old version. 1,000 versions of 1,000,000 chars held 1,066,493 chars in all.
7. **Where does a rope lose?** Single random reads (118–134 ns against 0.5–1.2 ns), small texts, and turning the whole thing into a `String`.
8. **Rope, gap buffer or piece table?** A gap buffer is best for typing in one place in small files (Emacs); a piece table never copies the original file and makes undo simple (Day 24, VS Code's piece tree); a rope gives O(log n) everywhere and cheap versions (Zed, Xi).

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the editor team's incident log.

1. **"Typing gets slower the longer the session runs."** No rebalancing (a list-shaped tree), or leaves that never merge (hundreds of thousands of 1-char leaves); check the height and the average leaf length.
2. **"The cursor lands one char off after a line jump."** `<` against `<=` in the line walk, or a newline count cached wrong; compare `offsetOfLine` with a scan.
3. **"Memory keeps growing during a long session."** Every version is kept for undo; cap the undo stack or drop old roots, so the garbage collector can free what only they share.
4. **"Opening a 2 GB log is slow."** `build` copies every char; use leaves that are slices of a memory-mapped file (a piece table) and build lazily.
5. **"Search is slower than in the old editor."** It uses `charAt` in a loop; iterate leaf by leaf instead.
6. **"Undo sometimes does nothing."** The stack saved the new version, or an edit was pushed twice.

## 16. Quick revision
> **In one line:** the pocket card.
>
> **Picture:** the clerk's card, kept in her pocket.

- Leaves of at most `MAX` chars; nodes cache length, newlines and height; weight = left length.
- `charAt`: i < weight go left, else right with i − weight.
- Split and join are the core; insert = split + 2 joins, delete = 2 splits + join.
- Join rebalances with single or double rotations and merges small leaves at the seam.
- Immutable: an edit makes O(log n) nodes; undo is a stack of old roots.
- Wins on edits and versions; loses on single-char reads.
- Practice: [Day 83 practice problems](day-83-practice-problems.md).
