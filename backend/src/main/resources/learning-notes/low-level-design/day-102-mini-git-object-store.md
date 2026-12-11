# Day 102: Design a Mini Git Object Store (store every file, directory and commit as an **object named by the SHA-1 of its content**, build **trees** from a working directory, diff two trees by **skipping subtrees whose ids match**, and find the **merge base** of two commits in a history with merges)

**Goal:**
- Design the core of Git, at a size you can write in an interview:
  - **The object store:** `put(type, body)` returns the SHA-1 of `"type length\0body"`. Three object types: **blob** (file content), **tree** (a directory listing), **commit** (a tree plus parents plus metadata). The same content always gets the same id, so it is stored once.
  - **write-tree:** turn `{path -> content}` into nested trees, bottom-up, with Git's exact byte format and sort order, so the ids match the real `git write-tree` byte for byte.
  - **Tree diff:** list added, deleted and modified paths between two trees, and skip any subtree whose id is the same on both sides.
  - **Merge base:** the best common ancestors of two commits (`git merge-base --all`), which can be more than one commit.
- Get the edge cases right: a non-ASCII file (`café` is 5 characters but 6 bytes), the empty file and the empty tree, `a.txt` vs the directory `a` (the directory sorts as `a/`, so `a.txt` comes first), executable files (`100755`), the directory mode written as `40000` (not `040000`), a file replaced by a directory with the same name, and two commits with two equally good merge bases.
- Know what interviewers probe: why content addressing gives free deduplication and integrity, why a commit id covers the whole history, why a tree stores raw 20-byte ids, how diff stays fast on a huge repository, what a merge base is and why there can be two, and how real Git adds compression, packfiles and SHA-256.
- Ready for: "Design a version control system", "Implement git add/commit/log/diff in memory", "Design content-addressable storage", "Design a file sync service that detects changes fast" (Dropbox-style), "Find the lowest common ancestor in a DAG".

**Run:** `javac GitLab.java && java GitLab` on JDK 21 (about 2.5 s: Git's known ids, a demo, 2,000 random working trees, 2,000 random changes, 300 random commit graphs, then 9 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac GitLab.java GitTimed.java && java GitTimed` (about 2 s; times change on every run, the ids and counts don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `GitLab` printed the same output on 6 runs (md5 `22c6a182`), and the pasted output is a 7th.
- **The demo's ids** (the blobs `587be6b4…`, `975fbec8…`, `8b2fe543…`, the tree `844a4388…` and the commit `870ac0a8…`) and the criss-cross example in section 6 (merge bases `1` and `2`) were also checked by hand with `git` 2.47.3 in a scratch repository.
- **Hand cases:** three ids that every Git user can check (`echo hello | git hash-object --stdin` gives `ce013625…`, the empty blob is `e69de29b…`, the empty tree is `4b825dc6…`). All 3 matched.
- **Checks inside the lab:** 2,000 random working trees (paths up to 3 levels deep, names chosen to collide in sort order, contents with emoji and Japanese) read back exactly as written, with the right modes. 2,000 random changes: the fast tree diff equals a brute-force diff that flattens both trees, 0 differences. 300 random commit graphs with merges: merge bases equal the definition computed by brute force, 0 differences. **Their limit:** they share my store and my format, so a wrong format (say, the wrong sort rule) would pass them. That is what the next check is for.
- **Checked against the real Git:** `xcheck.py` drives the system's `git` 2.47.3 (already on the box) in a throwaway repository under `/tmp`. `java GitLab dump 200` prints 200 random working trees with Java's tree and commit ids, the diff between consecutive trees, and 50 random commit graphs with Java's merge bases. For each, the script writes the files to disk, runs `git add -A`, `git write-tree`, `git commit-tree` (with the same author, date and message), `git diff-tree -r --name-status` and `git merge-base --all`. It also hashes every tree a second time in Python with `hashlib`. **Result: 0 differences** in 200 tree ids, 200 commit ids, 199 diffs and 50 merge bases, and Python agreed with `git` on all 200 trees. Every planted bug differs from `git` (section 10).
- `GitTimed` checks that every fast path gives the same answer as the slow one. Its ids and counts were identical on all 6 runs; times are ranges over 7 runs (6 plus the one pasted).
- **Things I changed after a run:**
  - The first run showed **2 differences of 2,000** between the fast diff and the brute force. Printing them showed the bug was in my **test generator**, not the diff: `mutate` kept a list of the original paths, could delete `b/README.md`, add a file `b`, and then "edit" `b/README.md` from the stale list, which put it back. That made a working tree where `b` is both a file and a directory, which can't exist on disk. Now an edit only touches a path that is still there. The diff code didn't change, and both checks then showed 0.
  - `dump` crashed under the planted bug `HEX_IN_TREE` (a tree with 40-character ids can't be read back as 20-byte ids). It now prints `D ERROR` for that diff, which `xcheck.py` counts as a difference.
  - My first `xcheck.py` run was interrupted by the tool runner partway through the bug list; I re-ran it in full. The output in section 10 is from that full run.
  - The md5 runs were after all of these.

**What you'll be able to do after this:**
- Write a content-addressed object store, write-tree, tree diff and merge-base from memory, with ids that match real Git.
- Explain why Git is fast at `status`, `diff` and `commit` on huge repositories.
- Answer "design a version control system" with the right data model in the first five minutes.

---

## 1. Words you need today

**One-line summary:** Git is a key-value store whose keys are hashes of the values, plus three kinds of value.

| Word | Meaning | Example |
|---|---|---|
| **Object** | One stored value: a header `"type length\0"` plus a body | `blob 6\0hello\n` (13 bytes) |
| **Object id (oid)** | SHA-1 of the whole object (header + body), 40 hex characters | `ce013625030ba8dba906f756967f9e9ca394464a` |
| **Content addressing** | Naming data by its hash, so the name proves the content | two identical files share one blob |
| **Blob** | A file's bytes, with no name and no mode | `"hello\n"` |
| **Tree** | A directory: sorted entries `mode name\0` + 20 raw id bytes | `100644 a.txt`, `40000 a`, `100755 run.sh` |
| **Mode** | What an entry is: `100644` file, `100755` executable, `40000` directory, `120000` symlink, `160000` submodule | `run.sh` is `100755` |
| **Commit** | Text: `tree`, zero or more `parent`, `author`, `committer`, a blank line, the message | section 9 |
| **Root commit** | A commit with no parent | the first commit |
| **Merge commit** | A commit with two or more parents | `git merge` |
| **DAG** | Directed acyclic graph: commits point to parents, never in a cycle | the history |
| **Ancestor** | A commit reachable by following parents (here a commit is its own ancestor, as in Git) | |
| **Merge base** | A common ancestor of A and B that is not an ancestor of another common ancestor ("best") | `git merge-base --all A B` |
| **Criss-cross merge** | Two branches merged into each other both ways, which can give two merge bases | section 6 |
| **Ref** | A name pointing to a commit id (`refs/heads/main`); not built today | |
| **Index (staging area)** | Git's file of `path -> (blob id, mode, file stat)` between the working tree and a commit | section 11 |
| **Loose object / packfile** | Git stores each object zlib-compressed in its own file, or many objects delta-compressed in one pack | section 8 |

---

## 2. Requirements

**One-line summary:** a store, a tree writer, a diff and a merge base, with Git's exact formats.

**Functional:**
1. `Store.put(type, body) -> id`, `type(id)`, `body(id)`; putting the same bytes twice stores them once.
2. `writeTree(store, {path -> content})` returns the root tree id; paths use `/`; `.sh` files are executable.
3. `readEntries(tree)` and `flatten(tree)` read a tree back.
4. `diffTrees(a, b)` returns sorted `A path`, `D path`, `M path` lines for files (like `git diff-tree -r --name-status`, no rename detection).
5. `commit(tree, parents, who, time, zone, message) -> id`.
6. `mergeBases(a, b)` returns all best common ancestors, sorted.

**Non-functional:**
- **Ids equal real Git's** for the same files, author, time and message (checked with `git` 2.47.3).
- **Diff time grows with what changed, not with the repository:** 0.039–0.051 ms to diff two 10,000-file trees that differ in one file, against 8.87–9.98 ms for flattening both (measured).
- **Write-tree after one edit re-hashes only the trees on the edited path:** 3 trees, 0.071–0.114 ms per edit, against 18.8–22.4 ms for a full rebuild (measured).
- Objects are immutable. Nothing is ever changed in place, which makes the store easy to cache, copy and share.

**Out of scope (say so in the interview):** refs and branches, the index file, checkout, merging file contents (3-way merge), rename detection, symlinks and submodules, compression on disk, packfiles, and the network protocol. Section 11 shows where each would go.

---

## 3. Entities and responsibilities

**One-line summary:** one store and one small record; everything else is a static function over ids.

```text
            put(type, body) -> id = sha1("type len\0" + body)
   Store  ------------------------------------------------>  Map<id, raw bytes>
     ^
     |  writeTree(files)      bottom-up: blobs, then each directory's tree
     |  readEntries(tree)     parse "mode name\0<20 bytes>" repeatedly
     |  diff(a, b)            walk both trees by name, skip equal ids
     |  commit(tree, parents) text object
     |  mergeBases(a, b)      ancestors(a) ∩ ancestors(b), minus the non-best
```

| Class / function | Responsibility | Why separate |
|---|---|---|
| `Store` | Hash, store, deduplicate, read the header back | The only place that knows the object format |
| `Entry(mode, name, id)` | One tree line | A record: immutable, `equals` for free |
| `writeTreeEntries` | Sort and serialise one directory | The exact byte format lives in one place |
| `writeTree` | Split paths into directories, recurse | Builds the nesting |
| `readEntries`, `flatten` | Parse trees back | Diff and checks need them |
| `diff`, `diffTrees`, `diffBrute` | Fast diff, sort, and the brute force it is checked against | The brute force is the specification |
| `commit`, `parents`, `ancestors` | Write and read the history | |
| `mergeBases` | Best common ancestors | |

---

## 4. The flow

**One-line summary:** files become blobs, directories become trees, a snapshot becomes a commit; each step only stores hashes of the step below.

```text
working tree                        objects
------------                        -------
a.txt   "x\n"           blob 587be6b4…  <-┐
a/b     "y\n"           blob 975fbec8…  <-┼-┐
run.sh  "echo hi\n"     blob 8b2fe543…  <-┼-┼-┐
                                          | | |
                        tree (a/)  "100644 b\0" + id(y) ----┘ |
                        tree (root)                           |
                          100644 a.txt  -> blob x             |
                          40000  a      -> tree (a/)          |
                          100755 run.sh -> blob echo hi  -----┘
                        commit
                          tree <root id>
                          parent <previous commit id>   (none for the first)
                          author / committer / message
```

1. **Hash every file** into a blob. The blob holds only bytes: no name, no mode.
2. **For each directory, deepest first,** make its entry list: files with their blob ids, subdirectories with the tree ids just made. Sort with Git's rule and serialise.
3. **The root tree id** names the whole snapshot. Change one byte anywhere and the ids on the path to the root change, and nothing else does.
4. **A commit** names the root tree and its parents. Because it contains the parent's id, which contains the grandparent's id, a commit id covers the whole history behind it.
5. **Diff** starts at two root ids. Equal ids mean equal content all the way down, so it returns at once; otherwise it pairs entries by name and goes down only into subtrees that differ.

---

## 5. APIs

**One-line summary:** six calls, all over plain strings and maps.

```java
String id = st.put("blob", bytes);                     // SHA-1 of "blob <len>\0" + bytes, stored once
String root = GitLab.writeTree(st, Map.of("a.txt", "x\n", "a/b", "y\n"));
List<Entry> es = GitLab.readEntries(st, root);         // [100644 a.txt <id>, 40000 a <id>]
List<String> d = GitLab.diffTrees(st, oldRoot, newRoot); // ["D a.txt", "M a/b", "A new/c"]
String c = GitLab.commit(st, root, List.of(parentId), "Vignesh <v@example.com>", 1765170000L, "+0530", "first");
List<String> mb = GitLab.mergeBases(st, c1, c2);       // sorted ids; 0, 1 or more
```

| Real Git command | What it does here |
|---|---|
| `git hash-object -w file` | `st.put("blob", bytes)` |
| `git write-tree` | `writeTree` (Git reads the index; we read a map) |
| `git ls-tree <tree>` | `readEntries` |
| `git ls-tree -r <tree>` | `flatten` |
| `git commit-tree <tree> -p <parent> -m msg` | `commit` |
| `git diff-tree -r --name-status a b` | `diffTrees` |
| `git merge-base --all a b` | `mergeBases` |
| `git cat-file -p <id>` | `body(id)` |

---

## 6. The key design decisions

**One-line summary:** hash the content, sort exactly like Git, store raw ids, and let equal ids prune the work.

1. **The id is the hash of header + body.** The header `"blob 6\0"` puts the type and the **byte** length in the hash, so a blob and a tree with the same body get different ids. The length is bytes, not characters: `"café\n"` has 5 characters and 6 bytes in UTF-8. The planted bug `HEADER_CHAR_LENGTH` uses the character count, and 1,996 of 2,000 random trees then got wrong ids (almost every random tree has a non-ASCII file somewhere).
2. **Deduplication is free.** `objects.putIfAbsent(id, raw)`: the second time the same content arrives, it costs one hash and no space. In the lab, 4,000 trees written gave 23,756 objects, because unchanged files and directories are shared between versions. This is also how Git can keep every version of a repository without storing every file every time.
3. **The sort rule: a directory sorts as if its name ended in `/`.** Entries are compared as unsigned bytes. `a.txt` vs directory `a`: compare `a.txt` with `a/`; `.` is byte 46 and `/` is 47, so `a.txt` comes first. A plain name sort puts `a` first and gives a different tree id. The planted bug `TREE_SORT_PLAIN` did that: 369 of 2,000 random trees got a wrong id, and `git` disagreed on 35 of 200 trees. Git needs one fixed order, otherwise the same directory could get two ids.
4. **Raw 20-byte ids inside trees, 40 hex characters everywhere else.** A tree entry is `mode SP name NUL` then 20 bytes. Hex in trees would double that part (`HEX_IN_TREE` gave wrong ids on all 2,000 trees, and the trees couldn't even be read back). Commits are text, so they use hex: `tree 844a4388…`.
5. **The directory mode is `40000`, with no leading zero.** Git writes it without the zero, and `git` agrees only with that spelling (`DIR_MODE_040000` changed 192 of 200 tree ids against `git`).
6. **The mode belongs to the tree entry, not to the blob.** Making a file executable changes the tree, not the blob. `EXEC_MODE_LOST` (everything `100644`) changed 68 of 200 tree ids against `git`.
7. **Diff prunes by id.** If two subtrees have the same id, skip them: equal hash means equal content all the way down (unless someone finds a SHA-1 collision, see Q7). This is why the diff of two 10,000-file trees with one change took 0.039–0.051 ms here, against 8.87–9.98 ms for the flatten-everything brute force.
8. **A file replaced by a directory is a delete plus adds.** When `x` is a file in one tree and a directory in the other, the diff reports `D x` and `A x/…` for each file inside, which is exactly what `git diff-tree -r` printed in all 199 diffs.
9. **Merge bases are a set, not one commit.** The definition: common ancestors of A and B, minus any that is an ancestor of another common ancestor. In a criss-cross history there can be two:

```text
        1 -------- 3 = merge(1, 2) ---- 5   (tip A)
       / \        /
      0   \  ____/
       \   \/
        \  /\____
         \/      \
          2 ------ 4 = merge(2, 1) ---- 6   (tip B)

ancestors of 5: {5, 3, 1, 2, 0}      ancestors of 6: {6, 4, 2, 1, 0}
common: {0, 1, 2}; 0 is an ancestor of 1 (and of 2), so it is not best
merge bases: {1, 2}, and neither is an ancestor of the other
```

   The lab found 2 such pairs among its 300 random graphs. The planted bug `MERGE_BASE_FIRST_COMMON` (breadth-first search from A, return the first common commit) returned a single, sometimes wrong, commit on 18 of 300 graphs, and differed from `git merge-base --all` on 3 of 50.

---

## 7. The full program

**One-line summary:** about 290 lines: store, trees, diff, commits, merge base, random inputs, checks and planted bugs.

```java
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

// A mini Git object store: blobs, trees and commits hashed exactly like Git (SHA-1 over "type length\0body"),
// plus write-tree, read-tree, tree diff and merge-base. Checked by hand cases with known Git ids, round trips, brute force and planted bugs.
public class GitLab {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static final HexFormat HEX = HexFormat.of();

    // ---------- the object store ----------
    static final class Store {
        final Map<String, byte[]> objects = new HashMap<>();       // id -> "type len\0body" (real Git zlib-compresses this on disk)
        long bytes;
        String put(String type, byte[] body) {
            int len = bug("HEADER_CHAR_LENGTH") ? new String(body, StandardCharsets.UTF_8).length() : body.length;
            byte[] head = (type + " " + len + "\0").getBytes(StandardCharsets.US_ASCII);
            byte[] raw = new byte[head.length + body.length];
            System.arraycopy(head, 0, raw, 0, head.length); System.arraycopy(body, 0, raw, head.length, body.length);
            String id = sha1(raw);
            if (objects.putIfAbsent(id, raw) == null) bytes += raw.length;   // content addressing: the same content is stored once
            return id;
        }
        String type(String id) { byte[] r = objects.get(id); int sp = 0; while (r[sp] != ' ') sp++; return new String(r, 0, sp, StandardCharsets.US_ASCII); }
        byte[] body(String id) { byte[] r = objects.get(id); int z = 0; while (r[z] != 0) z++; return Arrays.copyOfRange(r, z + 1, r.length); }
    }
    static String sha1(byte[] b) {
        try { return HEX.formatHex(MessageDigest.getInstance("SHA-1").digest(b)); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    // ---------- trees ----------
    record Entry(String mode, String name, String id) {}
    static String sortKey(Entry e) { return e.mode().equals("40000") && !bug("TREE_SORT_PLAIN") ? e.name() + "/" : e.name(); }   // Git compares a directory as "name/"
    static String writeTreeEntries(Store st, List<Entry> entries) {
        List<Entry> es = new ArrayList<>(entries);
        es.sort((x, y) -> Arrays.compareUnsigned(sortKey(x).getBytes(StandardCharsets.UTF_8), sortKey(y).getBytes(StandardCharsets.UTF_8)));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Entry e : es) {
            String mode = e.mode().equals("40000") && bug("DIR_MODE_040000") ? "040000" : e.mode();
            out.writeBytes((mode + " " + e.name() + "\0").getBytes(StandardCharsets.UTF_8));
            out.writeBytes(bug("HEX_IN_TREE") ? e.id().getBytes(StandardCharsets.US_ASCII) : HEX.parseHex(e.id()));   // 20 raw bytes, not 40 hex characters
        }
        return st.put("tree", out.toByteArray());
    }
    static String mode(String path) { return path.endsWith(".sh") && !bug("EXEC_MODE_LOST") ? "100755" : "100644"; }
    // files: path -> content; builds blobs and nested trees bottom-up, returns the root tree id
    static String writeTree(Store st, Map<String, String> files) {
        Map<String, Map<String, String>> sub = new TreeMap<>(); List<Entry> here = new ArrayList<>();
        for (var e : files.entrySet()) {
            int slash = e.getKey().indexOf('/');
            if (slash < 0) here.add(new Entry(mode(e.getKey()), e.getKey(), st.put("blob", e.getValue().getBytes(StandardCharsets.UTF_8))));
            else sub.computeIfAbsent(e.getKey().substring(0, slash), k -> new TreeMap<>()).put(e.getKey().substring(slash + 1), e.getValue());
        }
        for (var e : sub.entrySet()) here.add(new Entry("40000", e.getKey(), writeTree(st, e.getValue())));
        return writeTreeEntries(st, here);
    }
    static List<Entry> readEntries(Store st, String treeId) {
        byte[] b = st.body(treeId); List<Entry> out = new ArrayList<>(); int i = 0;
        while (i < b.length) {
            int sp = i; while (b[sp] != ' ') sp++; int z = sp; while (b[z] != 0) z++;
            String mode = new String(b, i, sp - i, StandardCharsets.US_ASCII), name = new String(b, sp + 1, z - sp - 1, StandardCharsets.UTF_8);
            out.add(new Entry(mode, name, HEX.formatHex(b, z + 1, z + 21))); i = z + 21;
        }
        return out;
    }
    // path -> "mode id" for every file under the tree
    static void flatten(Store st, String treeId, String prefix, Map<String, String> out) {
        for (Entry e : readEntries(st, treeId)) {
            if (e.mode().equals("40000")) flatten(st, e.id(), prefix + e.name() + "/", out); else out.put(prefix + e.name(), e.mode() + " " + e.id());
        }
    }

    // ---------- tree diff: walk both trees together, skip identical subtrees by id ----------
    static void diff(Store st, String a, String b, String prefix, List<String> out) {
        if (a != null && a.equals(b)) return;                       // same id = same content all the way down: nothing to look at
        Map<String, Entry> ma = new TreeMap<>(), mb = new TreeMap<>();
        if (a != null) for (Entry e : readEntries(st, a)) ma.put(e.name(), e);
        if (b != null) for (Entry e : readEntries(st, b)) mb.put(e.name(), e);
        TreeSet<String> names = new TreeSet<>(ma.keySet()); names.addAll(mb.keySet());
        for (String n : names) {
            Entry x = ma.get(n), y = mb.get(n); boolean dx = x != null && x.mode().equals("40000"), dy = y != null && y.mode().equals("40000");
            if (dx || dy) {
                if (bug("DIFF_SKIP_SAME_NAME") && dx && dy) continue;
                if (bug("DIFF_NO_RECURSE") && dx && dy) { if (!x.id().equals(y.id())) out.add("M " + prefix + n + "/"); continue; }
                diff(st, dx ? x.id() : null, dy ? y.id() : null, prefix + n + "/", out);
                if (x != null && !dx) out.add("D " + prefix + n);         // a file replaced by a directory, or the other way round
                if (y != null && !dy) out.add("A " + prefix + n);
            } else if (x == null) out.add("A " + prefix + n);
            else if (y == null) out.add("D " + prefix + n);
            else if (!x.id().equals(y.id()) || !x.mode().equals(y.mode())) out.add("M " + prefix + n);
        }
    }
    static List<String> diffTrees(Store st, String a, String b) { List<String> out = new ArrayList<>(); diff(st, a, b, "", out); out.sort(Comparator.comparing((String s) -> s.substring(2)).thenComparing(s -> s)); return out; }
    static List<String> diffBrute(Store st, String a, String b) {   // flatten both and compare every path
        Map<String, String> fa = new TreeMap<>(), fb = new TreeMap<>(); flatten(st, a, "", fa); flatten(st, b, "", fb);
        List<String> out = new ArrayList<>(); TreeSet<String> all = new TreeSet<>(fa.keySet()); all.addAll(fb.keySet());
        for (String p : all) { String x = fa.get(p), y = fb.get(p); if (x == null) out.add("A " + p); else if (y == null) out.add("D " + p); else if (!x.equals(y)) out.add("M " + p); }
        out.sort(Comparator.comparing((String s) -> s.substring(2)).thenComparing(s -> s)); return out;
    }

    // ---------- commits ----------
    static String commit(Store st, String tree, List<String> parents, String who, long time, String tz, String msg) {
        StringBuilder sb = new StringBuilder("tree " + tree + "\n");
        for (String p : parents) sb.append("parent ").append(p).append('\n');
        sb.append("author ").append(who).append(' ').append(time).append(' ').append(tz).append('\n');
        sb.append("committer ").append(who).append(' ').append(time).append(' ').append(tz).append('\n');
        sb.append('\n').append(msg).append(bug("COMMIT_NO_TRAILING_NEWLINE") ? "" : "\n");
        return st.put("commit", sb.toString().getBytes(StandardCharsets.UTF_8));
    }
    static List<String> parents(Store st, String c) {
        List<String> out = new ArrayList<>();
        for (String line : new String(st.body(c), StandardCharsets.UTF_8).split("\n")) { if (line.isEmpty()) break; if (line.startsWith("parent ")) out.add(line.substring(7)); }
        return out;
    }
    static Set<String> ancestors(Store st, String c) {             // c and everything reachable from it
        Set<String> seen = new HashSet<>(); Deque<String> q = new ArrayDeque<>(List.of(c));
        while (!q.isEmpty()) { String x = q.poll(); if (seen.add(x)) q.addAll(parents(st, x)); }
        return seen;
    }
    // best common ancestors (like git merge-base --all): common ancestors that are not ancestors of another common ancestor
    static List<String> mergeBases(Store st, String a, String b) {
        Set<String> common = ancestors(st, a); common.retainAll(ancestors(st, b));
        if (bug("MERGE_BASE_FIRST_COMMON")) {                       // BFS from a, return the first common commit met
            Deque<String> q = new ArrayDeque<>(List.of(a)); Set<String> seen = new HashSet<>();
            while (!q.isEmpty()) { String x = q.poll(); if (!seen.add(x)) continue; if (common.contains(x)) return List.of(x); q.addAll(parents(st, x)); }
            return List.of();
        }
        Set<String> notBest = new HashSet<>();
        for (String c : common) for (String p : parents(st, c)) notBest.addAll(ancestors(st, p));
        List<String> out = new ArrayList<>(); for (String c : common) if (!notBest.contains(c)) out.add(c);
        Collections.sort(out); return out;
    }

    // ---------- random inputs ----------
    static final String[] NAMES = {"a", "a.txt", "a-b", "a0", "b", "README.md", "run.sh", "src", "lib", "Main.java", "util", "x.y", "z"};
    static final String[] WORDS = {"hello", "world", "café", "naïve", "über", "😀", "日本", "return 0;", "", "line"};
    static String content(Random r) { StringBuilder sb = new StringBuilder(); int n = r.nextInt(5); for (int i = 0; i < n; i++) sb.append(WORDS[r.nextInt(WORDS.length)]).append(r.nextInt(3) == 0 ? "" : "\n"); return sb.toString(); }
    static Map<String, String> randomFiles(Random r) {
        Map<String, String> m = new TreeMap<>(); int n = 1 + r.nextInt(12);
        for (int i = 0; i < n; i++) {
            int depth = r.nextInt(3); StringBuilder p = new StringBuilder();
            for (int d = 0; d < depth; d++) p.append(NAMES[r.nextInt(NAMES.length)]).append('/');
            p.append(NAMES[r.nextInt(NAMES.length)]);
            String path = p.toString(); boolean clash = false;
            for (String q : m.keySet()) if (q.startsWith(path + "/") || path.startsWith(q + "/")) clash = true;   // a path can't be both a file and a directory
            if (!clash) m.put(path, content(r));
        }
        return m;
    }
    static Map<String, String> mutate(Random r, Map<String, String> m0) {
        Map<String, String> m = new TreeMap<>(m0); List<String> ks = new ArrayList<>(m.keySet());
        int k = r.nextInt(4);
        for (int i = 0; i <= k; i++) {
            int op = r.nextInt(3);
            if (op == 0 && !ks.isEmpty()) { String k2 = ks.get(r.nextInt(ks.size())); String c2 = content(r); if (m.containsKey(k2)) m.put(k2, c2); }   // edit only a file that is still there
            else if (op == 1 && m.size() > 1) m.remove(ks.get(r.nextInt(ks.size())));
            else { Map<String, String> extra = randomFiles(r); for (var e : extra.entrySet()) { boolean clash = false; for (String q : m.keySet()) if (q.startsWith(e.getKey() + "/") || e.getKey().startsWith(q + "/")) clash = true; if (!clash) m.put(e.getKey(), e.getValue()); } }
        }
        return m;
    }
    // a random commit DAG with merges; returns commit ids in creation order
    static List<String> randomDag(Store st, Random r, int n) {
        List<String> cs = new ArrayList<>(); String tree = writeTree(st, Map.of("f", "x"));
        for (int i = 0; i < n; i++) {
            List<String> ps = new ArrayList<>();
            if (i > 0) { ps.add(cs.get(Math.max(0, i - 1 - r.nextInt(Math.min(i, 4))))); if (i > 2 && r.nextInt(4) == 0) { String p2 = cs.get(r.nextInt(i)); if (!ps.contains(p2)) ps.add(p2); } }
            cs.add(commit(st, tree, ps, "Dev <dev@example.com>", 1_765_000_000L + i * 60L, "+0530", "c" + i));
        }
        return cs;
    }

    // ---------- checks ----------
    static int hand(Store st) {
        int ok = 0;
        String[][] cases = {
            {"blob \"hello\\n\"", st.put("blob", "hello\n".getBytes(StandardCharsets.UTF_8)), "ce013625030ba8dba906f756967f9e9ca394464a"},
            {"empty blob", st.put("blob", new byte[0]), "e69de29bb2d1d6434b8b29ae775ad8c2e48c5391"},
            {"empty tree", writeTreeEntries(st, List.of()), "4b825dc642cb6eb9a060e54bf8d69288fbee4904"},
        };
        for (String[] c : cases) { boolean g = c[1].equals(c[2]); if (g) ok++; System.out.println("  " + c[0] + " -> " + c[1] + (g ? " (Git's well-known id)" : " EXPECTED " + c[2])); }
        return ok;
    }
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { if (args.length > 2) BUGS.add(args[2]); dump(Integer.parseInt(args[1])); return; }
        Store st = new Store();
        System.out.println("== hand cases ==");
        int handOk = hand(st);
        String helloBlob = st.put("blob", "hello\n".getBytes(StandardCharsets.UTF_8));
        System.out.println("  raw object for \"hello\\n\": \"" + new String(st.objects.get(helloBlob), StandardCharsets.UTF_8).replace("\0", "\\0").replace("\n", "\\n") + "\" (" + st.objects.get(helloBlob).length + " bytes)");
        String cafe = st.put("blob", "café\n".getBytes(StandardCharsets.UTF_8));
        System.out.println("  \"café\\n\" is 5 chars but " + "café\n".getBytes(StandardCharsets.UTF_8).length + " bytes; header \"blob 6\\0\"; id " + cafe);
        Map<String, String> demo = new TreeMap<>(Map.of("a.txt", "x\n", "a/b", "y\n", "run.sh", "echo hi\n"));
        String demoTree = writeTree(st, demo); List<Entry> es = readEntries(st, demoTree);
        System.out.println("  tree of {a.txt, a/b, run.sh}: " + demoTree + "; entries in order: " + es.stream().map(e -> e.mode() + " " + e.name()).toList() + " (a.txt before a/ because '.' < '/')");
        System.out.println("  tree body is " + st.body(demoTree).length + " bytes: 3 x (mode + space + name + NUL + 20-byte id)");
        String c1 = commit(st, demoTree, List.of(), "Vignesh <v@example.com>", 1_765_170_000L, "+0530", "first");
        System.out.println("  commit text:\n    " + new String(st.body(c1), StandardCharsets.UTF_8).replace("\n", "\n    ").stripTrailing());
        System.out.println("  commit id " + c1);
        Map<String, String> demo2 = new TreeMap<>(demo); demo2.put("a/b", "z\n"); demo2.remove("a.txt"); demo2.put("new/c", "c\n");
        String t2 = writeTree(st, demo2);
        System.out.println("  diff: " + diffTrees(st, demoTree, t2) + "; subtree a/ changed id, run.sh skipped by id");
        System.out.println("== checks ==");
        Random r = new Random(102); long roundBad = 0, diffBad = 0, dedupBlobs = 0, totalFiles = 0, mbBad = 0, mbMulti = 0, trees = 0;
        for (int i = 0; i < 2000; i++) {
            Map<String, String> f = randomFiles(r); String t = writeTree(st, f); trees++;
            Map<String, String> flat = new TreeMap<>(); flatten(st, t, "", flat); totalFiles += f.size();
            Map<String, String> back = new TreeMap<>(); for (var e : flat.entrySet()) back.put(e.getKey(), new String(st.body(e.getValue().substring(7)), StandardCharsets.UTF_8));
            if (!back.equals(f) || !st.type(t).equals("tree")) roundBad++;
            for (var e : flat.entrySet()) if (!e.getValue().startsWith(mode(e.getKey()) + " ")) roundBad++;
            Map<String, String> g = mutate(r, f); String t2b = writeTree(st, g);
            if (!diffTrees(st, t, t2b).equals(diffBrute(st, t, t2b))) diffBad++;
        }
        Store dag = new Store(); Random rd = new Random(1020);
        for (int k = 0; k < 300; k++) {
            List<String> cs = randomDag(dag, rd, 5 + rd.nextInt(30)); String a = cs.get(rd.nextInt(cs.size())), b = cs.get(rd.nextInt(cs.size()));
            List<String> got = mergeBases(dag, a, b);
            Set<String> common = ancestors(dag, a); common.retainAll(ancestors(dag, b));       // brute: a common ancestor no other common ancestor descends from
            List<String> want = new ArrayList<>();
            for (String c : common) { boolean best = true; for (String d : common) if (!d.equals(c) && ancestors(dag, d).contains(c)) best = false; if (best) want.add(c); }
            Collections.sort(want); if (!got.equals(want)) mbBad++; if (want.size() > 1) mbMulti++;
        }
        System.out.println("hand cases: " + handOk + " of 3 equal Git's known ids");
        System.out.println("2,000 random working trees (" + String.format("%,d", totalFiles) + " files): read back equal to what was written, modes right; differences " + roundBad);
        System.out.println("2,000 random changes: tree diff (skipping equal subtrees) vs flattening both trees: differences " + diffBad);
        System.out.println("300 random commit graphs with merges: merge bases vs the definition: differences " + mbBad + " (" + mbMulti + " pairs have more than one best common ancestor)");
        System.out.println("store: " + String.format("%,d", st.objects.size()) + " objects, " + String.format("%,d", st.bytes) + " bytes, for " + String.format("%,d", trees * 2) + " trees written (identical content stored once)");
        System.out.println("== planted bugs ==");
        String[] bugs = {"HEADER_CHAR_LENGTH", "TREE_SORT_PLAIN", "DIR_MODE_040000", "HEX_IN_TREE", "COMMIT_NO_TRAILING_NEWLINE", "EXEC_MODE_LOST", "DIFF_NO_RECURSE", "DIFF_SKIP_SAME_NAME", "MERGE_BASE_FIRST_COMMON"};
        int caught = 0;
        for (String bg : bugs) {
            BUGS.clear(); BUGS.add(bg); Store s2 = new Store(); int h = 3 - handOkQuiet(s2);
            String c = commit(s2, writeTreeEntries(s2, List.of()), List.of(), "Vignesh <v@example.com>", 1_765_170_000L, "+0530", "first");
            Store s3 = new Store(); String ref = null; BUGS.clear(); ref = commit(s3, writeTreeEntries(s3, List.of()), List.of(), "Vignesh <v@example.com>", 1_765_170_000L, "+0530", "first"); BUGS.add(bg);
            if (!c.equals(ref)) h++;
            Random rr = new Random(102); long d = 0, idDiff = 0;
            for (int i = 0; i < 2000; i++) {
                Map<String, String> f = randomFiles(rr); Map<String, String> g = mutate(rr, f);
                String tb = writeTree(s2, f), tg = writeTree(s2, g);
                BUGS.clear(); String tbRef = writeTree(s3, f); BUGS.add(bg);
                if (!tb.equals(tbRef)) idDiff++;
                Map<String, String> flat = new TreeMap<>(); try { flatten(s2, tb, "", flat); } catch (RuntimeException ex) { d++; continue; }
                List<String> x = diffTrees(s2, tb, tg); BUGS.clear(); List<String> y = diffBrute(s2, tb, tg); BUGS.add(bg); if (!x.equals(y)) d++;
            }
            Store dg = new Store(); Random rd2 = new Random(1020); long m = 0;
            for (int k = 0; k < 300; k++) { List<String> cs = randomDag(dg, rd2, 5 + rd2.nextInt(30)); String a = cs.get(rd2.nextInt(cs.size())), b = cs.get(rd2.nextInt(cs.size()));
                List<String> got = mergeBases(dg, a, b); BUGS.clear(); List<String> want = mergeBases(dg, a, b); BUGS.add(bg); if (!got.equals(want)) m++; }
            BUGS.clear(); boolean hit = h + idDiff + d + m > 0; if (hit) caught++;
            System.out.printf("%-27s hand %d, tree ids differing from correct %,d of 2,000, diffs wrong %,d, merge bases wrong %d of 300%n", bg, h, idDiff, d, m);
        }
        System.out.println(caught + "/" + bugs.length + " planted bugs caught");
    }
    static int handOkQuiet(Store st) {
        int ok = 0;
        if (st.put("blob", "hello\n".getBytes(StandardCharsets.UTF_8)).equals("ce013625030ba8dba906f756967f9e9ca394464a")) ok++;
        if (st.put("blob", new byte[0]).equals("e69de29bb2d1d6434b8b29ae775ad8c2e48c5391")) ok++;
        if (writeTreeEntries(st, List.of()).equals("4b825dc642cb6eb9a060e54bf8d69288fbee4904")) ok++;
        return ok;
    }

    // For xcheck.py: random working trees with their tree and commit ids, diffs between consecutive trees, and merge bases in random graphs
    static void dump(int n) {
        Store st = new Store(); Random r = new Random(4102); StringBuilder sb = new StringBuilder(); String prevTree = null, prevCommit = null;
        for (int i = 0; i < n; i++) {
            Map<String, String> f = randomFiles(r); String t = writeTree(st, f);
            String c = commit(st, t, prevCommit == null ? List.of() : List.of(prevCommit), "Dev <dev@example.com>", 1_765_000_000L + i, "+0530", "commit " + i);
            sb.append("T ").append(i).append(' ').append(t).append(' ').append(c).append('\n');
            for (var e : f.entrySet()) sb.append("F ").append(e.getKey()).append(' ').append(HEX.formatHex(e.getValue().getBytes(StandardCharsets.UTF_8))).append('\n');
            if (prevTree != null) { String dl; try { dl = String.join(",", diffTrees(st, prevTree, t)); } catch (RuntimeException ex) { dl = "ERROR " + ex.getClass().getSimpleName(); } sb.append("D ").append(dl).append('\n'); }
            prevTree = t; prevCommit = c;
        }
        Store dag = new Store(); Random rd = new Random(4103);
        for (int k = 0; k < n / 4; k++) {
            int size = 5 + rd.nextInt(25); List<String> cs = new ArrayList<>(); StringBuilder g = new StringBuilder("G");
            String tree = writeTree(dag, Map.of("f", "x"));
            for (int i = 0; i < size; i++) {
                List<String> ps = new ArrayList<>(); List<Integer> pi = new ArrayList<>();
                if (i > 0) { int p1 = Math.max(0, i - 1 - rd.nextInt(Math.min(i, 4))); ps.add(cs.get(p1)); pi.add(p1); if (i > 2 && rd.nextInt(4) == 0) { int p2 = rd.nextInt(i); if (!pi.contains(p2)) { ps.add(cs.get(p2)); pi.add(p2); } } }
                cs.add(commit(dag, tree, ps, "Dev <dev@example.com>", 1_765_000_000L + i * 60L, "+0530", "c" + i));
                g.append(' ').append(pi.isEmpty() ? "-" : pi.stream().map(String::valueOf).reduce((x, y) -> x + "+" + y).get());
            }
            int a = rd.nextInt(size), b = rd.nextInt(size);
            sb.append(g).append('\n').append("M ").append(a).append(' ').append(b).append(' ').append(String.join(",", mergeBases(dag, cs.get(a), cs.get(b)))).append('\n');
        }
        System.out.print(sb);
    }
}
```

Real output (JDK 21):

```text
== hand cases ==
  blob "hello\n" -> ce013625030ba8dba906f756967f9e9ca394464a (Git's well-known id)
  empty blob -> e69de29bb2d1d6434b8b29ae775ad8c2e48c5391 (Git's well-known id)
  empty tree -> 4b825dc642cb6eb9a060e54bf8d69288fbee4904 (Git's well-known id)
  raw object for "hello\n": "blob 6\0hello\n" (13 bytes)
  "café\n" is 5 chars but 6 bytes; header "blob 6\0"; id 572eb43fe8e34fb87d01c69e01151ff696022924
  tree of {a.txt, a/b, run.sh}: 844a438889ae59d89c3c704f03d5b0dd21d803fd; entries in order: [100644 a.txt, 40000 a, 100755 run.sh] (a.txt before a/ because '.' < '/')
  tree body is 95 bytes: 3 x (mode + space + name + NUL + 20-byte id)
  commit text:
    tree 844a438889ae59d89c3c704f03d5b0dd21d803fd
    author Vignesh <v@example.com> 1765170000 +0530
    committer Vignesh <v@example.com> 1765170000 +0530
    
    first
  commit id 870ac0a88f523ec0f1ba373a869306d0665aac86
  diff: [D a.txt, M a/b, A new/c]; subtree a/ changed id, run.sh skipped by id
== checks ==
hand cases: 3 of 3 equal Git's known ids
2,000 random working trees (11,352 files): read back equal to what was written, modes right; differences 0
2,000 random changes: tree diff (skipping equal subtrees) vs flattening both trees: differences 0
300 random commit graphs with merges: merge bases vs the definition: differences 0 (2 pairs have more than one best common ancestor)
store: 23,756 objects, 1,617,824 bytes, for 4,000 trees written (identical content stored once)
== planted bugs ==
HEADER_CHAR_LENGTH          hand 0, tree ids differing from correct 1,996 of 2,000, diffs wrong 0, merge bases wrong 0 of 300
TREE_SORT_PLAIN             hand 0, tree ids differing from correct 369 of 2,000, diffs wrong 0, merge bases wrong 0 of 300
DIR_MODE_040000             hand 0, tree ids differing from correct 1,916 of 2,000, diffs wrong 0, merge bases wrong 0 of 300
HEX_IN_TREE                 hand 0, tree ids differing from correct 2,000 of 2,000, diffs wrong 2,000, merge bases wrong 0 of 300
COMMIT_NO_TRAILING_NEWLINE  hand 1, tree ids differing from correct 0 of 2,000, diffs wrong 0, merge bases wrong 0 of 300
EXEC_MODE_LOST              hand 0, tree ids differing from correct 717 of 2,000, diffs wrong 0, merge bases wrong 0 of 300
DIFF_NO_RECURSE             hand 0, tree ids differing from correct 0 of 2,000, diffs wrong 1,316, merge bases wrong 0 of 300
DIFF_SKIP_SAME_NAME         hand 0, tree ids differing from correct 0 of 2,000, diffs wrong 1,316, merge bases wrong 0 of 300
MERGE_BASE_FIRST_COMMON     hand 0, tree ids differing from correct 0 of 2,000, diffs wrong 0, merge bases wrong 18 of 300
9/9 planted bugs caught
```

---

## 8. How the built-in pieces work inside

**One-line summary:** where the time goes in each JDK call used today, with Big-O.

| Built-in | What it does inside | Cost |
|---|---|---|
| `MessageDigest.getInstance("SHA-1")` | Looks up the `SUN` provider's `SHA` class; `digest(bytes)` pads the message and runs 80 rounds per 64-byte block. HotSpot replaces the block loop with CPU SHA instructions when the CPU has them | O(n); measured 1,389–1,778 MB/s for SHA-1 and 1,425–1,616 MB/s for SHA-256 here |
| `HexFormat.of().formatHex / parseHex` | A table lookup per nibble, into a `String` of Latin-1 bytes | O(n) |
| `String.getBytes(UTF_8)` | A fast path copies ASCII bytes as they are; anything else is encoded 2–4 bytes per character | O(n) |
| `Arrays.compareUnsigned(byte[], byte[])` | Finds the first differing byte with a vectorised mismatch (8 bytes at a time), then compares that byte as unsigned | O(common prefix) |
| `ByteArrayOutputStream.writeBytes` | Appends to an array that doubles when full | amortised O(1) per byte |
| `HashMap.putIfAbsent` | One hash of the 40-character id string (cached in the `String` after the first time), one bucket probe | O(1) average |
| `TreeMap` in `diff` and `writeTree` | Red-black tree ordered by `String.compareTo` (UTF-16 code units). Used only to pair names and to group paths; the Git byte order is applied separately in `writeTreeEntries` | O(log n) per operation |
| `ArrayDeque` in `ancestors` | A circular array as the BFS queue | O(1) per push or poll |
| `PriorityQueue` in `GitTimed.paint` | A binary heap; `remove(Object)` is a linear scan, acceptable at these sizes | O(log n) add/poll, O(n) remove |
| `Deflater` | Native zlib (DEFLATE: LZ77 matching plus Huffman coding), level 6 by default | O(n); about 183.8–215.7 ms for 5.5 MB of small objects here |

- **How real Git stores an object:** zlib-compress `"type len\0body"` and write it to `.git/objects/ab/cdef…` (the first two hex digits are the folder). `git gc` packs objects into a **packfile**, where similar objects are stored as deltas against each other. That's why a repository with 1,000 versions of a file is not 1,000 times bigger. Here, zlib alone took the lab's objects to 66.8% of their size; much of what's left is tree ids, which are random bytes and don't compress.
- **Git doesn't use plain SHA-1 any more:** since 2.13 it uses SHA-1DC, which detects the SHAttered collision attack and is slower than plain SHA-1. Repositories can also be created with `git init --object-format=sha256`. The ids are then 64 hex characters, and everything else in this design stays the same.

---

## 9. Dry run: the demo tree and commit

**One-line summary:** follow the bytes for `{a.txt: "x\n", a/b: "y\n", run.sh: "echo hi\n"}`.

**Step 1: the blobs.** `"x\n"` is 2 bytes, so the object is `blob 2\0x\n`, and its SHA-1 is the blob id. Same for `"y\n"` and `"echo hi\n"` (8 bytes: `blob 8\0echo hi\n`).

**Step 2: the deepest directory, `a/`.** One entry: `100644 b\0` + the 20 bytes of `"y\n"`'s blob id. Its body is 9 + 20 = 29 bytes; the object is `tree 29\0` + body.

**Step 3: the root.** Three entries. Sort keys: `a.txt` (file), `a/` (directory `a` gets a slash), `run.sh`.

| Entry | Sort key | Bytes |
|---|---|---|
| `100644 a.txt` | `a.txt` | 6 + 1 + 5 + 1 + 20 = 33 |
| `40000 a` | `a/` | 5 + 1 + 1 + 1 + 20 = 28 |
| `100755 run.sh` | `run.sh` | 6 + 1 + 6 + 1 + 20 = 34 |

`a.txt` < `a/` because they share `a` and then `.` (46) < `/` (47). The body is 33 + 28 + 34 = **95 bytes**, which the program printed, and the root id is `844a4388…`, which `git write-tree` also gave when I wrote these three files to disk (with `run.sh` executable) and ran it.

**Step 4: the commit.**

```text
tree 844a438889ae59d89c3c704f03d5b0dd21d803fd
author Vignesh <v@example.com> 1765170000 +0530
committer Vignesh <v@example.com> 1765170000 +0530

first
```

No `parent` line, since it is a root commit. The time is Unix seconds plus the zone as written; `+0530` is IST. The message ends with `\n`. Leave it out (`COMMIT_NO_TRAILING_NEWLINE`) and every commit id changes, while the tree ids stay right: `git` disagreed on 200 of 200 commits and 0 trees.

**Step 5: the diff after an edit.** New files: `a/b` = `"z\n"`, `a.txt` removed, `new/c` added, `run.sh` unchanged.
- Roots differ, so pair entries by name: `a`, `a.txt`, `new`, `run.sh`.
- `a`: a directory on both sides with different ids, so go down: `b` has different blob ids, so `M a/b`.
- `a.txt`: only in the old tree, so `D a.txt`.
- `new`: only in the new tree, a directory, so recurse with no old side: `A new/c`.
- `run.sh`: same blob id and same mode, so nothing, and it is never read.
- Sorted by path: `[D a.txt, M a/b, A new/c]`, as printed.

---

## 10. Sizes and speed, measured

**One-line summary:** hashing is about 1–2 GB/s, a one-file edit costs 3 tree hashes, and pruning by id makes a small diff almost free.

```java
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.Deflater;

// Timings for Day 102: hashing speed, full vs incremental write-tree, tree diff vs flat diff, merge-base walks, zlib on the stored objects.
public class GitTimed {
    static double ms(long t0) { return (System.nanoTime() - t0) / 1e6; }
    static Map<String, String> bigRepo(int files, Random r) {           // 10 top dirs x 10 sub dirs x files/100 files each
        Map<String, String> m = new TreeMap<>();
        for (int i = 0; i < files; i++) m.put("d" + (i % 10) + "/s" + (i / 10 % 10) + "/f" + i + ".java", "class F" + i + " { int v = " + r.nextInt(1000) + "; }\n".repeat(1 + r.nextInt(20)));
        return m;
    }
    // A directory node that remembers its tree id; changing one file re-hashes only the trees on that file's path
    static final class Dir {
        final TreeMap<String, Dir> dirs = new TreeMap<>(); final TreeMap<String, String> blobs = new TreeMap<>(); String id; int hashed;
        void put(GitLab.Store st, String path, String content) {
            int s = path.indexOf('/'); id = null;
            if (s < 0) blobs.put(path, st.put("blob", content.getBytes(StandardCharsets.UTF_8)));
            else dirs.computeIfAbsent(path.substring(0, s), k -> new Dir()).put(st, path.substring(s + 1), content);
        }
        String write(GitLab.Store st, int[] count) {
            if (id != null) return id;
            List<GitLab.Entry> es = new ArrayList<>();
            for (var e : blobs.entrySet()) es.add(new GitLab.Entry(GitLab.mode(e.getKey()), e.getKey(), e.getValue()));
            for (var e : dirs.entrySet()) es.add(new GitLab.Entry("40000", e.getKey(), e.getValue().write(st, count)));
            count[0]++; return id = GitLab.writeTreeEntries(st, es);
        }
    }
    public static void main(String[] args) throws Exception {
        byte[] data = new byte[64 << 20]; new Random(1).nextBytes(data);
        for (String alg : new String[]{"SHA-1", "SHA-256", "SHA-1", "SHA-256"}) {
            MessageDigest md = MessageDigest.getInstance(alg); long t0 = System.nanoTime(); md.digest(data); double t = ms(t0);
            System.out.printf("hash 64 MB with %-7s: %.1f ms = %.0f MB/s%n", alg, t, 64 / (t / 1000));
        }
        Random r = new Random(2); Map<String, String> repo = bigRepo(10_000, r);
        GitLab.Store st = new GitLab.Store();
        String full = null; double tFull = 0;
        for (int k = 0; k < 3; k++) { long t0 = System.nanoTime(); full = GitLab.writeTree(st, repo); tFull = ms(t0); }
        Dir root = new Dir(); for (var e : repo.entrySet()) root.put(st, e.getKey(), e.getValue());
        int[] cnt = {0}; String inc0 = root.write(st, cnt);
        System.out.printf("write-tree of 10,000 files: %.1f ms from scratch (%d trees hashed by the cached version on first write); same id: %b%n", tFull, cnt[0], inc0.equals(full));
        long t0 = System.nanoTime(); int trees = 0; String last = null; Map<String, String> changed = new TreeMap<>(repo);
        for (int k = 0; k < 1000; k++) { String p = "d" + (k % 10) + "/s" + (k % 7) + "/f" + (k % 10 + 10 * (k % 7) + 100 * k % 9900) + ".java";
            if (!changed.containsKey(p)) p = changed.keySet().iterator().next();
            changed.put(p, "edit " + k + "\n"); root.put(st, p, "edit " + k + "\n"); cnt[0] = 0; last = root.write(st, cnt); trees += cnt[0]; }
        double tInc = ms(t0);
        System.out.printf("1,000 one-file edits with cached trees: %.3f ms per edit, %.1f trees re-hashed per edit; final id equals a full rebuild: %b%n", tInc / 1000, trees / 1000.0, last.equals(GitLab.writeTree(st, changed)));
        String a = full, b = GitLab.writeTree(st, changed);
        Map<String, String> one = new TreeMap<>(repo); one.put("d3/s4/f43.java", "changed\n"); String c = GitLab.writeTree(st, one);
        for (int k = 0; k < 2; k++) {
            t0 = System.nanoTime(); List<String> d1 = null; for (int j = 0; j < 100; j++) d1 = GitLab.diffTrees(st, a, c); double tr = ms(t0) / 100;
            t0 = System.nanoTime(); List<String> d2 = null; for (int j = 0; j < 20; j++) d2 = GitLab.diffBrute(st, a, c); double tb = ms(t0) / 20;
            System.out.printf("diff 10,000-file trees, 1 file changed: tree walk %.3f ms vs flatten both %.2f ms (%s, same: %b)%n", tr, tb, d1, d1.equals(d2));
        }
        t0 = System.nanoTime(); List<String> dd = GitLab.diffTrees(st, a, b); double tr2 = ms(t0); t0 = System.nanoTime(); boolean same = dd.equals(GitLab.diffBrute(st, a, b)); double tb2 = ms(t0);
        System.out.printf("diff after the 1,000 edits (%,d paths changed): tree walk %.2f ms vs flatten both %.2f ms, same: %b%n", dd.size(), tr2, tb2, same);
        // merge-base: the ancestor-set definition vs a generation-ordered "paint" walk like Git's
        for (int n : new int[]{250, 500, 1000, 2000}) {
            GitLab.Store g = new GitLab.Store(); Random rg = new Random(n); List<String> cs = new ArrayList<>(); Map<String, Integer> gen = new HashMap<>();
            String tree = GitLab.writeTree(g, Map.of("f", "x"));
            for (int i = 0; i < n; i++) { List<String> ps = new ArrayList<>(); if (i > 0) ps.add(cs.get(i - 1 - rg.nextInt(Math.min(i, 3)))); if (i > 5 && rg.nextInt(10) == 0) { String p2 = cs.get(rg.nextInt(i - 1)); if (!ps.contains(p2)) ps.add(p2); }
                String id = GitLab.commit(g, tree, ps, "Dev <d@e>", i, "+0000", "c" + i); cs.add(id); int gg = 1; for (String p : ps) gg = Math.max(gg, gen.get(p) + 1); gen.put(id, gg); }
            String x = cs.get(n - 1), y = cs.get(n - 2 - rg.nextInt(3));
            t0 = System.nanoTime(); List<String> slow = GitLab.mergeBases(g, x, y); double ts = ms(t0);
            t0 = System.nanoTime(); List<String> fast = paint(g, gen, x, y); double tp = ms(t0);
            System.out.printf("merge-base, %,5d commits: ancestor sets %8.1f ms, paint walk %6.2f ms, same answer: %b%n", n, ts, tp, slow.equals(fast));
        }
        int agree = 0; Random rd = new Random(1020);
        for (int k = 0; k < 300; k++) { GitLab.Store g = new GitLab.Store(); List<String> cs = GitLab.randomDag(g, rd, 5 + rd.nextInt(30)); Map<String, Integer> gen = new HashMap<>();
            for (String id : cs) { int gg = 1; for (String p : GitLab.parents(g, id)) gg = Math.max(gg, gen.get(p) + 1); gen.put(id, gg); }
            String x = cs.get(rd.nextInt(cs.size())), y = cs.get(rd.nextInt(cs.size())); if (paint(g, gen, x, y).equals(GitLab.mergeBases(g, x, y))) agree++; }
        System.out.println("paint walk vs the definition on the 300 random graphs: " + agree + " of 300 agree");
        long raw = 0, packed = 0; Deflater def = new Deflater(); byte[] buf = new byte[1 << 20]; t0 = System.nanoTime();
        for (byte[] o : st.objects.values()) { def.reset(); def.setInput(o); def.finish(); raw += o.length; while (!def.finished()) packed += def.deflate(buf); }
        System.out.printf("zlib (Deflater level 6) over all %,d stored objects: %,d -> %,d bytes (%.1f%%) in %.1f ms%n", st.objects.size(), raw, packed, 100.0 * packed / raw, ms(t0));
    }
    // Git's idea: walk from both tips in generation order, mark what reaches each side; a commit marked by both is a candidate and stops its line
    static List<String> paint(GitLab.Store st, Map<String, Integer> gen, String a, String b) {
        Map<String, Integer> flag = new HashMap<>(); final int P1 = 1, P2 = 2, STALE = 4;
        PriorityQueue<String> q = new PriorityQueue<>(Comparator.comparing((String s) -> -gen.get(s)).thenComparing(s -> s));
        flag.merge(a, P1, (u, v) -> u | v); flag.merge(b, P2, (u, v) -> u | v); q.add(a); if (!a.equals(b)) q.add(b);
        List<String> cand = new ArrayList<>();
        while (!q.isEmpty()) {
            boolean live = false; for (String s : q) if ((flag.get(s) & STALE) == 0) { live = true; break; }
            if (!live) break;
            String c = q.poll(); int f = flag.get(c) & (P1 | P2 | STALE);
            if (f == (P1 | P2)) { cand.add(c); f |= STALE; }
            for (String p : GitLab.parents(st, c)) { int old = flag.getOrDefault(p, 0); if ((old | f) != old) { flag.put(p, old | f); q.remove(p); q.add(p); } }
        }
        List<String> out = new ArrayList<>();                           // drop a candidate that is an ancestor of another candidate
        for (String c : cand) { boolean keep = true; for (String o : cand) if (!o.equals(c) && GitLab.ancestors(st, o).contains(c)) keep = false; if (keep) out.add(c); }
        Collections.sort(out); return out;
    }
}
```

Real output (JDK 21):

```text
hash 64 MB with SHA-1  : 56.0 ms = 1142 MB/s
hash 64 MB with SHA-256: 52.2 ms = 1227 MB/s
hash 64 MB with SHA-1  : 46.0 ms = 1391 MB/s
hash 64 MB with SHA-256: 42.9 ms = 1492 MB/s
write-tree of 10,000 files: 19.1 ms from scratch (111 trees hashed by the cached version on first write); same id: true
1,000 one-file edits with cached trees: 0.075 ms per edit, 3.0 trees re-hashed per edit; final id equals a full rebuild: true
diff 10,000-file trees, 1 file changed: tree walk 0.160 ms vs flatten both 12.65 ms ([M d3/s4/f43.java], same: true)
diff 10,000-file trees, 1 file changed: tree walk 0.039 ms vs flatten both 9.24 ms ([M d3/s4/f43.java], same: true)
diff after the 1,000 edits (1,000 paths changed): tree walk 3.21 ms vs flatten both 9.37 ms, same: true
merge-base,   250 commits: ancestor sets     22.5 ms, paint walk   1.74 ms, same answer: true
merge-base,   500 commits: ancestor sets     87.3 ms, paint walk   0.10 ms, same answer: true
merge-base, 1,000 commits: ancestor sets     85.3 ms, paint walk   0.07 ms, same answer: true
merge-base, 2,000 commits: ancestor sets    240.0 ms, paint walk   2.13 ms, same answer: true
paint walk vs the definition on the 300 random graphs: 300 of 300 agree
zlib (Deflater level 6) over all 14,115 stored objects: 5,548,757 -> 3,708,558 bytes (66.8%) in 215.6 ms
```

- **Hashing:** after warm-up, 1,389–1,778 MB/s for SHA-1 and 1,425–1,616 MB/s for SHA-256 (the first pass of each is slower while the JIT compiles). On this CPU they are close, so SHA-256 is not a speed problem for a new design.
- **write-tree:** 18.8–22.4 ms for 10,000 files from scratch (111 trees: 1 root, 10 top directories, 100 subdirectories). With trees that remember their ids, one edit re-hashes only 3 trees (the file's directory, its parent, the root): 0.071–0.114 ms per edit. The id after 1,000 edits equals a full rebuild. Real Git gets the same effect from the cache-tree extension in its index.
- **Diff:** one file changed in 10,000: 0.039–0.051 ms by walking and pruning, 8.87–9.98 ms by flattening both trees. After 1,000 edits spread over all 100 directories the walk visits most trees and the gap closes (3.21–3.79 ms against 8.43–13.76 ms), as it should, since cost follows the number of changed directories.
- **Merge base:** on 2,000 commits, computing ancestor sets took 203.1–251.1 ms and the paint walk took 1.96–2.79 ms, with the same answer, and the walk agreed with the definition on all 300 random graphs. The definition calls `ancestors` for each parent of each common commit, so it grows about quadratically; the walk stops as soon as no unfinished line is left, which is why it was much faster when the two tips were close.
- **zlib:** the lab's 14,115 objects (5,548,757 bytes) compressed to 3,708,558 bytes (66.8%) in 183.8–215.7 ms.

**The independent check against real Git (`xcheck.py`):**

```python
# Independent check of GitLab against (1) the real git 2.47 binary and (2) a separate Python hashing of blobs and trees.
# java GitLab dump N prints random working trees with Java's tree and commit ids (T, F lines), the diff between consecutive trees (D),
# and random commit graphs with Java's merge bases (G, M). git rebuilds everything in a throwaway repository under /tmp.
import sys, os, subprocess, hashlib, shutil, tempfile
d, N = sys.argv[1], sys.argv[2]
ENV = dict(os.environ, GIT_CONFIG_GLOBAL='/dev/null', GIT_CONFIG_NOSYSTEM='1', GIT_AUTHOR_NAME='Dev', GIT_AUTHOR_EMAIL='dev@example.com', GIT_COMMITTER_NAME='Dev', GIT_COMMITTER_EMAIL='dev@example.com')
def git(repo, *args, inp=None, date=None):
    env = dict(ENV, **({'GIT_AUTHOR_DATE': date, 'GIT_COMMITTER_DATE': date} if date else {}))
    return subprocess.run(['git', '-C', repo] + list(args), input=inp, capture_output=True, text=True, env=env, check=True).stdout.strip()
def py_tree(files):                                             # Python's own Git hashing: blobs, then nested trees, sorted with the "dir/" rule
    def obj(t, body): return hashlib.sha1(f'{t} {len(body)}\0'.encode() + body).hexdigest()
    def build(fs):
        here, sub = [], {}
        for p, c in fs.items():
            if '/' in p: a, rest = p.split('/', 1); sub.setdefault(a, {})[rest] = c
            else: here.append(('100755' if p.endswith('.sh') else '100644', p, obj('blob', c)))
        for a, s in sub.items(): here.append(('40000', a, build(s)))
        here.sort(key=lambda e: (e[1] + '/' if e[0] == '40000' else e[1]).encode())
        return obj('tree', b''.join(f'{m} {n}\0'.encode() + bytes.fromhex(i) for m, n, i in here))
    return build(files)
def key(s): return (s[2:], s)
def run(bug=None):
    out = subprocess.run(['java', '-cp', d, 'GitLab', 'dump', N] + ([bug] if bug else []), capture_output=True, text=True, check=True).stdout.splitlines()
    repo = tempfile.mkdtemp(prefix='l102x-'); git(repo, 'init', '-q')
    work = os.path.join(repo, 'w'); recs = []; cur = None
    for line in out:
        if line.startswith('T '): cur = {'i': int(line.split()[1]), 'tree': line.split()[2], 'commit': line.split()[3], 'files': {}}; recs.append(cur)
        elif line.startswith('F '): _, p, h = line.split(' ', 2); cur['files'][p] = bytes.fromhex(h)
        elif line.startswith('D '): cur['diff'] = line[2:]
        elif line.startswith('G '): recs.append({'graph': line.split()[1:]})
        elif line.startswith('M '): a, b, *bases = line.split(' ')[1:]; recs[-1]['mb'] = (int(a), int(b), bases[0] if bases else '')
    bad_tree = bad_commit = bad_diff = bad_py = bad_mb = n_tree = n_diff = n_mb = 0; prev_tree = prev_commit = None
    for r in recs:
        if 'tree' in r:
            n_tree += 1
            for name in os.listdir(repo):
                if name != '.git': shutil.rmtree(os.path.join(repo, name)) if os.path.isdir(os.path.join(repo, name)) else os.remove(os.path.join(repo, name))
            for p, c in r['files'].items():
                fp = os.path.join(repo, p); os.makedirs(os.path.dirname(fp), exist_ok=True)
                with open(fp, 'wb') as f: f.write(c)
                os.chmod(fp, 0o755 if p.endswith('.sh') else 0o644)
            git(repo, 'add', '-A'); t = git(repo, 'write-tree')
            if py_tree(r['files']) != t: bad_py += 1
            c = git(repo, 'commit-tree', t, *(['-p', prev_commit] if prev_commit else []), '-m', f"commit {r['i']}", date=f"{1765000000 + r['i']} +0530")
            if t != r['tree']: bad_tree += 1
            if c != r['commit']: bad_commit += 1
            if prev_tree is not None:
                n_diff += 1
                g = sorted((l.replace('\t', ' ', 1) for l in git(repo, 'diff-tree', '-r', '--name-status', prev_tree, t).splitlines()), key=key)
                if ','.join(g) != r.get('diff', ''): bad_diff += 1
            prev_tree, prev_commit = t, c
        else:
            n_mb += 1
            blob = git(repo, 'hash-object', '-w', '--stdin', inp='x'); tree = git(repo, 'mktree', inp=f'100644 blob {blob}\tf\n'); cs = []
            for i, ps in enumerate(r['graph']):
                pargs = [] if ps == '-' else sum((['-p', cs[int(x)]] for x in ps.split('+')), [])
                cs.append(git(repo, 'commit-tree', tree, *pargs, '-m', f'c{i}', date=f'{1765000000 + i * 60} +0530'))
            a, b, want = r['mb']
            got = ','.join(sorted(git(repo, 'merge-base', '--all', cs[a], cs[b]).split()))
            if got != want: bad_mb += 1
    shutil.rmtree(repo)
    return n_tree, bad_tree, bad_commit, bad_py, n_diff, bad_diff, n_mb, bad_mb
v = subprocess.run(['git', '--version'], capture_output=True, text=True).stdout.strip()
n_tree, bt, bc, bp, n_diff, bd, n_mb, bm = run()
print(f'{v}; Python hashing vs git write-tree: {bp} of {n_tree} trees differ')
print(f'GitLab vs git: tree ids {bt} of {n_tree} differ, commit ids {bc} of {n_tree}, diffs {bd} of {n_diff}, merge bases {bm} of {n_mb}')
for bug in ['HEADER_CHAR_LENGTH', 'TREE_SORT_PLAIN', 'DIR_MODE_040000', 'HEX_IN_TREE', 'COMMIT_NO_TRAILING_NEWLINE', 'EXEC_MODE_LOST', 'DIFF_NO_RECURSE', 'DIFF_SKIP_SAME_NAME', 'MERGE_BASE_FIRST_COMMON']:
    _, bt, bc, _, _, bd, _, bm = run(bug)
    print(f'{bug}: tree ids {bt}, commit ids {bc}, diffs {bd}, merge bases {bm}')
```

Output (`python3 xcheck.py <classes dir> 200`):

```text
git version 2.47.3; Python hashing vs git write-tree: 0 of 200 trees differ
GitLab vs git: tree ids 0 of 200 differ, commit ids 0 of 200, diffs 0 of 199, merge bases 0 of 50
HEADER_CHAR_LENGTH: tree ids 200, commit ids 200, diffs 0, merge bases 0
TREE_SORT_PLAIN: tree ids 35, commit ids 189, diffs 0, merge bases 0
DIR_MODE_040000: tree ids 192, commit ids 200, diffs 199, merge bases 0
HEX_IN_TREE: tree ids 200, commit ids 200, diffs 199, merge bases 50
COMMIT_NO_TRAILING_NEWLINE: tree ids 0, commit ids 200, diffs 0, merge bases 50
EXEC_MODE_LOST: tree ids 68, commit ids 200, diffs 0, merge bases 0
DIFF_NO_RECURSE: tree ids 0, commit ids 0, diffs 94, merge bases 0
DIFF_SKIP_SAME_NAME: tree ids 0, commit ids 0, diffs 94, merge bases 0
MERGE_BASE_FIRST_COMMON: tree ids 0, commit ids 0, diffs 0, merge bases 3
```

- **Real `git` agrees on everything:** 200 tree ids, 200 commit ids, 199 diffs and 50 merge-base sets, and a separate Python hash of every tree agreed with `git` too.
- **Every planted bug is caught here.** Reading the rows:
  - A bug that changes tree bytes changes tree ids, and then commit ids, because a commit names its tree and its parent. That's why `TREE_SORT_PLAIN` has 35 wrong trees but 189 wrong commits: once one commit is wrong, every later one is.
  - Merge-base sets are compared as ids, so a bug that changes every commit id (`HEX_IN_TREE`, `COMMIT_NO_TRAILING_NEWLINE`) shows up there as well, even though the walk is right. The row that tests the walk itself is `MERGE_BASE_FIRST_COMMON`: 3 of 50.
  - `DIFF_NO_RECURSE` and `DIFF_SKIP_SAME_NAME` change no id but get 94 of 199 diffs wrong: every diff where a directory with the same name changed.
  - `DIR_MODE_040000` also breaks the diff (199), because the reader no longer sees `040000` entries as directories.

---

## 11. Extensibility: likely follow-ups

**One-line summary:** each follow-up adds a layer on top; the object model doesn't change.

- **Branches and HEAD:** a `Map<String, String>` from `refs/heads/main` to a commit id, and `HEAD` pointing to a ref. Committing = write the commit, then move the ref with compare-and-set (old id → new id), so two writers can't lose each other's commits.
- **The index (staging area):** `path -> (blob id, mode, size, mtime)`. `git status` compares file stat data with the index first, and hashes a file only when its size or time changed. That is why `status` is fast on 100,000 files.
- **Checkout:** flatten the target tree, write files that differ, delete files that are gone. Use the diff, not a full rewrite.
- **Log:** walk parents from a commit in commit-time order with a priority queue (merges have two parents).
- **3-way merge:** find the merge base, diff base→ours and base→theirs, take one-sided changes, and merge the files changed on both sides line by line. With two merge bases Git's default strategy (`ort`) first merges the bases into a virtual one.
- **Rename detection:** after the diff, pair `D` and `A` entries whose blobs are similar (Git's default threshold is 50% similar) and report `R`.
- **Storage:** zlib per object, then packfiles with deltas; a pack index for lookup by id; `git gc` to repack and remove unreachable objects (mark from all refs, sweep the rest).
- **Network:** fetch = find what the other side has (by comparing ids), send only the missing objects in one pack. Content addressing makes "what's missing" a set difference of ids.
- **Big repositories:** commit-graph files (generation numbers make merge-base and log faster), partial clone (fetch blobs on demand), sparse checkout.

---

## 12. Common mistakes

**One-line summary:** almost every mistake changes an id, so compare with real Git early.

| Mistake | What happens | Fix |
|---|---|---|
| Length in characters, not bytes | Wrong id for any non-ASCII file (`HEADER_CHAR_LENGTH`: 1,996/2,000 trees) | `body.length` of the UTF-8 bytes |
| Hashing only the body | Blob and tree with the same bytes collide; ids don't match Git | Hash `"type len\0" + body` |
| Plain name sort | Wrong id when a file and a directory share a prefix (369/2,000) | Directory sorts as `name/`, unsigned bytes |
| Sorting with `String.compareTo` | UTF-16 order differs from UTF-8 byte order when a character above U+FFFF (an emoji) meets one in U+E000–U+FFFF | Compare UTF-8 bytes unsigned |
| Hex ids inside trees | Ids wrong, trees unreadable as Git trees | 20 raw bytes |
| `040000` for directories | Every tree with a subdirectory has a wrong id | `40000` |
| Executable bit dropped | Wrong id; `chmod +x` changes not seen | Mode in the tree entry |
| No newline after the message | Every commit id wrong | Git's `commit-tree -m` adds `\n` |
| Diff doesn't recurse | `M dir/` instead of the files | Go down into directories that differ |
| Diff skips same-name directories | Changes inside directories vanish (94/199) | Skip only when the ids are equal |
| Merge base = first common commit in BFS | Wrong or missing base in criss-cross histories (18/300) | Remove commits that are ancestors of other common ancestors |
| Test generator makes impossible trees | False alarms (it happened today: a path that was both a file and a directory) | Generate only states a file system can hold |

---

## 13. Every-corner checklist

**One-line summary:** say each of these out loud before you say "done".

- [ ] `put` hashes header + body; length in bytes.
- [ ] Same content → same id → stored once.
- [ ] Empty blob `e69de29b…`, empty tree `4b825dc6…`, `hello\n` `ce013625…`.
- [ ] Tree entries: `mode SP name NUL 20-bytes`, sorted with the `name/` rule as unsigned bytes.
- [ ] Modes `100644`, `100755`, `40000` (no leading zero).
- [ ] Non-ASCII names and contents are UTF-8 bytes.
- [ ] Commit text: `tree`, `parent`×n, `author`, `committer`, blank line, message, `\n`.
- [ ] Diff: equal ids → return; pair by name; file↔directory → delete + adds.
- [ ] Diff output sorted the same way as the reference you compare with.
- [ ] Merge base: a set; may be empty (unrelated histories) or have several members.
- [ ] A commit is its own ancestor (merge-base of a commit and its descendant is the commit).
- [ ] Objects are immutable; refs are the only mutable thing, and they move with compare-and-set.

---

## 14. Interview questions with answers

**Q1. Why name objects by their hash?** Three things for free: deduplication (same content, same id, stored once), integrity (re-hash the bytes and compare with the name to detect corruption), and cheap comparison (two directories with the same id are equal all the way down, without reading them).

**Q2. What is in a Git object id?** SHA-1 of `"<type> <byte length>\0<body>"`. For `"hello\n"`: `blob 6\0hello\n` → `ce013625…`. The type in the header keeps a blob and a tree with the same bytes apart.

**Q3. How is a directory stored?** As a tree object: one entry per child, `mode name\0` and the child's 20-byte id, sorted by name with directories compared as `name/`. A subdirectory is just another tree id, so the snapshot is a Merkle tree.

**Q4. Why does changing one file not copy the repository?** Only the objects on the path change: the new blob, the trees from that directory up to the root, and the new commit. Everything else is shared by id. Here a one-file edit re-hashed 3 trees out of 111.

**Q5. Why is a commit id a fingerprint of the whole history?** It includes the root tree id (all content) and the parent ids, which include their parents, and so on. Change any old commit and every id after it changes. That's also why rewriting history (rebase) gives new ids.

**Q6. How do you diff two snapshots fast?** Walk both trees together, pair entries by name, skip any pair with equal ids, recurse into directories that differ. Cost follows what changed: 0.039–0.051 ms against 8.87–9.98 ms for a full comparison on 10,000 files with one change.

**Q7. Isn't SHA-1 broken?** Collisions can be made with a lot of work (SHAttered, 2017). Git answered with SHA-1DC, which detects those attack patterns, and with the SHA-256 object format. A store should treat the hash function as a parameter: same design, longer ids.

**Q8. What is a merge base and why can there be two?** A best common ancestor: common to both commits and not an ancestor of another common one. After a criss-cross merge, two commits can both be best, and neither is an ancestor of the other. `git merge-base --all` lists both; the lab saw 2 such pairs in 300 random graphs.

**Q9. How does Git find the merge base without computing all ancestors?** It walks back from both commits in date (or generation) order, marking commits reached from A, from B, or both. A commit reached from both is a candidate, and everything below it is marked stale; the walk stops when only stale commits are left. Then it drops candidates that are ancestors of other candidates. Measured: 1.96–2.79 ms against 203.1–251.1 ms on 2,000 commits.

**Q10. Why store raw bytes for ids in trees but hex in commits?** Trees are binary and read by machines, so 20 bytes is half the size. Commits are text that people read with `cat-file -p`, so hex.

**Q11. Where does the executable bit live?** In the tree entry's mode. The blob is the same; the tree changes.

**Q12. How would you garbage-collect?** Mark: start from all refs (and the reflog), follow commit → tree → blob and commit → parents, mark everything reached. Sweep: delete unmarked objects older than a grace period, so you don't delete an object a running command just wrote but hasn't referenced yet.

---

## 15. Scenario-based questions

**S1. "Design Dropbox-style sync: detect what changed between the client and the server."** Build a tree of hashes on both sides (blocks or files → directory hashes). Compare root hashes; if different, compare children and descend only where they differ. Upload only blobs the server doesn't have, found by asking for a set of ids. This is today's diff plus content addressing.

**S2. "Two people commit to main at the same time."** The objects never conflict (they are new, immutable, named by hash). Only the ref update can conflict: use compare-and-set from the old commit id to the new one. The loser fetches, merges or rebases, and retries. That's what `git push` rejection ("non-fast-forward") is.

**S3. "The repository is 50 GB and `git status` is slow."** Status should compare stat data with the index and hash only files that changed (Git can also use a file system monitor). Diff should prune by tree id. Add sparse checkout for parts nobody works on, partial clone for big blobs, and a commit-graph file for history walks.

**S4. "A disk flipped one bit in a stored object."** Reading it back and re-hashing gives a different id from its name, so the corruption is detected (`git fsck`). Recovery: fetch the object by id from any other copy; any copy with that id has the correct content.

**S5. "Merge says there are two merge bases."** It's a criss-cross history. Options: pick one (simple, can show conflicts that were already solved), or merge the bases into a virtual base first (Git's recursive/ort strategy). Mention `git merge-base --all` to see them.

**S6. "Store 1,000 versions of a 10 MB log file cheaply."** Content addressing alone stores each different version once (10 GB if all differ). Delta compression in packfiles stores one full version plus differences, and zlib on top. Measured here: zlib alone reached 66.8% on small objects; deltas are where the big savings come from for similar versions.

---

## 16. Quick revision

**One-line summary:** the whole day in a few lines.

- id = SHA-1(`"type len\0" + body`), length in bytes; same content → same id → stored once.
- blob = bytes; tree = sorted `mode name\0<20 raw bytes>`; commit = `tree`, `parent`s, `author`, `committer`, blank line, message `\n`.
- Sort rule: directories compare as `name/`, unsigned bytes; modes `100644`, `100755`, `40000`.
- Known ids: `hello\n` `ce013625…`, empty blob `e69de29b…`, empty tree `4b825dc6…`.
- Diff: equal ids → skip; pair by name; recurse into changed directories; file↔directory = delete + adds.
- Merge base: common ancestors minus those below another common ancestor; can be several; walk from both tips and mark.
- Measured: one-file diff on 10,000 files 0.039–0.051 ms vs 8.87–9.98 ms flat; one edit re-hashes 3 trees; `git` 2.47.3 agreed on 200 trees, 200 commits, 199 diffs and 50 merge bases; 9/9 planted bugs caught.
