# Day 29: Design an In-Memory File System (directories and files as a Composite tree, path rules with `.`, `..` and double slashes, mkdir with and without -p, write and append, ls, rm with and without -r, mv with the "into a directory" and "not into itself" rules, directory sizes cached at every ancestor, find with filters you can combine, a read-write lock, checked against a slow flat-map model on 2,000 random sequences)

**Goal:** design a small Unix-like file system in memory the way LLD rounds ask for it ("design a file system", or LeetCode-style `mkdir / ls / addContentToFile / readContentFromFile`, extended). A **directory** holds files and directories, so the tree is a **Composite**; every path is turned into a list of names first (`.` is ignored, `..` goes up, `..` at the root stays at the root); `mkdir -p` makes missing parents, plain `mkdir` doesn't; `rm` refuses a non-empty directory unless recursive; `mv` moves **into** a directory when the target is one, never overwrites, and refuses to move a directory **inside itself**; `du` is answered at once because every directory keeps the total size of everything below it; `find` takes small filters that combine with and/or/not (the **Specification** pattern). Proved with 13 tests (including 2,000 random sequences compared with a slow model and an 8-thread test) and 8 mutants.

**Run:** `java FileSystemLld.java` on JDK 21 (a couple of seconds, mostly the random comparison). **Practice set:** [Day 29 practice problems](day-29-practice-problems.md). Related: [Day 3 design patterns](day-03-design-patterns-for-lld.md) (Composite, Specification-like filters), [Day 5 concurrency](day-05-concurrency-in-lld.md) (read-write locks), [Day 20 KV store with TTL](day-20-kv-store-with-ttl.md) (a simpler in-memory store), [Day 24 text editor](day-24-text-editor-undo-redo.md) (commands on a document).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 13/13 tests passed, all 8 mutants killed). The `FsScale` program in §8 was run three times; its times change each run. Real file systems (ext4, NTFS, APFS) store inodes and blocks on disk with journaling and permissions; **this design is the in-memory model interviews ask for**, and rules like "mv never overwrites" and "find returns paths sorted" are stated as this design's choices (real `mv` overwrites files by default, as I know it).

---

## 1. Words you need today
> **In one line:** the file-system vocabulary this design uses.
>
> **Picture:** a cupboard of boxes: some boxes hold papers (files), some hold more boxes (directories).

| Word | Meaning |
|---|---|
| file | a node with content (bytes; here a string) |
| directory | a node that holds named children (files or directories) |
| root | the top directory, written `/` |
| absolute path | starts at the root: `/home/vig/notes` |
| relative path | starts elsewhere (`notes/day1.md`); this design rejects it as `INVALID` (no current directory) |
| `.` / `..` | this directory / the parent directory |
| normalising | turning `/a/./b/../c//d` into the names `[a, c, d]` |
| `mkdir -p` | make the directory and any missing parents; fine if it already exists |
| `rm -r` | remove a directory and everything inside |
| `du` | disk usage: total bytes under a path |
| Composite pattern | treat a single item and a group of items through the same type (`Node`) |
| Specification pattern | small yes/no rules (`nameEndsWith(".log")`) combined with and/or/not |
| read-write lock | many readers at once, or one writer alone |

## 2. Requirements
> **In one line:** agree on the operations and the error rules before the classes.
>
> **Picture:** the rules stuck on the cupboard door.

Functional:
- `mkdir(path, parents)`, `write(path, text, append)`, `read(path)`, `ls(path)`, `rm(path, recursive)`, `mv(src, dst)`, `du(path)`, `find(path, filter)`.
- Paths are absolute; `.`, `..` and repeated slashes are allowed; `..` at the root stays at the root.
- `ls` of a directory returns child names **sorted**, directories ending in `/`; `ls` of a file returns its own name.
- `write` creates the file if missing (the parent must exist); overwrite or append; returns the new size.
- `mv`: if the target is an existing directory, move inside it; otherwise move/rename to the target path. Never overwrite; never into its own subtree; moving onto itself does nothing.
- Errors, as one code each: `NOT_FOUND`, `NOT_A_DIRECTORY`, `IS_A_DIRECTORY`, `ALREADY_EXISTS`, `NOT_EMPTY`, `INVALID`.

Non-functional:
- Path operations cost O(depth), not O(size of the tree); `du` is O(depth).
- Safe with many threads; reads can run together.

Out of scope (say so): permissions and owners, symbolic and hard links, timestamps, disk blocks and persistence, a current working directory (all in §11).

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the cupboard, its boxes, the papers, and the librarian who follows paths.

| Class | Responsibility |
|---|---|
| `FileSystem` | parses paths, walks the tree, implements the eight operations, holds the lock |
| `Node` (abstract) | a name, a parent and a size: the common type (Composite) |
| `FileNode` | content in a `StringBuilder`; size = its length |
| `Dir` | children by name in a sorted map; `total` = bytes of all files below |
| `Filter` | a `Predicate<Entry>` with `and`, `or`, `negate` and ready-made rules (Specification) |
| `Entry` (record) | what a filter sees: path, is it a directory, size |
| `FsException` | an error code plus the path |

## 4. Class diagram
> **In one line:** one file system, a tree of nodes, filters on the side.
>
> **Picture:** a family tree of boxes.

```text
FileSystem ─── root: Dir ─── lock: ReentrantReadWriteLock
                  │
            Node (abstract: name, parent: Dir, size())
             ├── FileNode (content: StringBuilder)          size = content.length()
             └── Dir (children: TreeMap<String, Node>, total) size = total (cached)
Filter extends Predicate<Entry>: all(), files(), nameEndsWith(s), minSize(n), and(f), or(f), negate()
Entry(path, dir, size)          FsException(code: NOT_FOUND | NOT_A_DIRECTORY | IS_A_DIRECTORY | ALREADY_EXISTS | NOT_EMPTY | INVALID)
```

## 5. APIs
> **In one line:** eight methods; errors come back as codes.
>
> **Picture:** the eight buttons on the librarian's desk.

```text
String       mkdir(path, parents)        -> "ok"
long         write(path, text, append)   -> new size of the file
String       read(path)                  -> the content
List<String> ls(path)                    -> sorted names, directories end with "/"
int          rm(path, recursive)         -> number of nodes removed
String       mv(src, dst)                -> the final path
long         du(path)                    -> bytes under the path
List<String> find(path, filter)          -> matching paths below it, sorted
errors: FsException with a Code (the demo prints them as "ERR CODE")
```

## 6. The key design decisions
> **In one line:** seven choices, each guarded by a test and most by a mutant.
>
> **Picture:** the seven rules the librarian never breaks.

1. **Parse the path first, into a list of names.** One place handles `.`, `..` and `//`, and `..` at the root stays at the root (mutant `IgnoresDotDot` treats `..` as a name). Every operation then walks names; nothing does string tricks on paths.
2. **Composite tree with a sorted map of children.** `Dir.children` is a `TreeMap`, so lookups are O(log children) and `ls` is already sorted (mutant `UnsortedLs` uses a `LinkedHashMap`, giving creation order).
3. **Cached sizes at every ancestor.** Every change (create, overwrite, append, remove, move) sends a size **delta** up the parent chain, so `du` reads one field. Three mutants break it: only the parent is updated (`SizeOnlyParent`), detach forgets to subtract (`DetachKeepsSize`), and overwrite adds the new length without subtracting the old (`OverwriteKeepsOldSize`).
4. **Clear error rules.** Walking through a file is `NOT_A_DIRECTORY`; a missing name is `NOT_FOUND`; reading or writing a directory is `IS_A_DIRECTORY`; plain `mkdir` with a missing parent is `NOT_FOUND` (mutant `MkdirMakesParents`); `rm` of a non-empty directory without `-r` is `NOT_EMPTY` (mutant `RmNonEmpty`).
5. **`mv` rules in a fixed order:** move into an existing directory; same place → nothing; the target's parent must exist; **not into its own subtree** (it would cut the subtree off the tree and make a loop of parents); never overwrite. Then detach and attach, which moves the size between old and new ancestors.
6. **Filters as small objects that combine.** `find` walks the subtree (mutant `FindNotRecursive` stops after one level) and asks the filter about each entry; new rules (by size, by name, by type) need no change to `find`.
7. **One read-write lock around the tree.** Reads (`read`, `ls`, `du`, `find`) share it; changes take it alone. Simple and correct; §10 discusses finer locks.

## 7. The full program
> **In one line:** the whole design, a demo, 13 tests and 8 mutants in one file.
>
> **Picture:** the working cupboard.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;
import java.util.function.*;

public class FileSystemLld {
    enum Code { NOT_FOUND, NOT_A_DIRECTORY, IS_A_DIRECTORY, ALREADY_EXISTS, NOT_EMPTY, INVALID }
    static final class FsException extends RuntimeException {
        final Code code;
        FsException(Code code, String path) { super(code + ": " + path); this.code = code; }
    }

    // ---------- Composite: a directory holds nodes, a node is a file or a directory ----------
    static abstract class Node { String name; Dir parent; abstract long size(); }
    static final class FileNode extends Node { final StringBuilder content = new StringBuilder(); long size() { return content.length(); } }
    static final class Dir extends Node {
        final Map<String, Node> children; long total;                     // total = bytes of all files below, kept up to date
        Dir(Map<String, Node> children) { this.children = children; }
        long size() { return total; }
    }

    // ---------- Specification: small filters that combine ----------
    record Entry(String path, boolean dir, long size) {}
    interface Filter extends Predicate<Entry> {
        static Filter all() { return e -> true; }
        static Filter files() { return e -> !e.dir(); }
        static Filter nameEndsWith(String s) { return e -> e.path().endsWith(s); }
        static Filter minSize(long n) { return e -> !e.dir() && e.size() >= n; }
        default Filter and(Filter o) { return e -> test(e) && o.test(e); }
        default Filter or(Filter o) { return e -> test(e) || o.test(e); }
        default Filter negate() { return e -> !test(e); }
    }

    static class FileSystem {
        final Dir root = new Dir(newChildren());
        final ReadWriteLock lock = new ReentrantReadWriteLock();
        { root.name = ""; }

        // hooks (the mutants override one each)
        Map<String, Node> newChildren() { return new TreeMap<>(); }                        // sorted names for ls
        List<String> parse(String path) {                                                    // "/a/./b/../c" -> [a, c]
            if (path == null || !path.startsWith("/")) throw new FsException(Code.INVALID, String.valueOf(path));
            Deque<String> st = new ArrayDeque<>();
            for (String part : path.split("/")) {
                if (part.isEmpty() || part.equals(".")) continue;
                if (part.equals("..")) { if (!st.isEmpty()) st.removeLast(); }              // ".." at the root stays at the root
                else st.addLast(part);
            }
            return new ArrayList<>(st);
        }
        void addSize(Dir d, long delta) { for (Dir x = d; x != null; x = x.parent) x.total += delta; }   // every ancestor
        void detach(Node n) { n.parent.children.remove(n.name); addSize(n.parent, -n.size()); n.parent = null; }
        boolean mayRemove(Dir d, boolean recursive) { return recursive || d.children.isEmpty(); }
        long sizeDelta(FileNode f, String text, boolean append) { return append ? text.length() : text.length() - f.content.length(); }
        boolean createMissing(boolean parents) { return parents; }
        boolean goDeeper(int depth) { return true; }

        void attach(Dir parent, String name, Node n) { n.name = name; n.parent = parent; parent.children.put(name, n); addSize(parent, n.size()); }
        static String join(List<String> names) { return names.isEmpty() ? "/" : "/" + String.join("/", names); }
        Node walk(List<String> names, int count, String path) {
            Node cur = root;
            for (int i = 0; i < count; i++) {
                if (!(cur instanceof Dir d)) throw new FsException(Code.NOT_A_DIRECTORY, path);
                cur = d.children.get(names.get(i));
                if (cur == null) throw new FsException(Code.NOT_FOUND, path);
            }
            return cur;
        }
        Node resolve(List<String> n, String path) { return walk(n, n.size(), path); }
        Dir parentDir(List<String> n, String path) {
            if (!(walk(n, n.size() - 1, path) instanceof Dir d)) throw new FsException(Code.NOT_A_DIRECTORY, path);
            return d;
        }
        Node findOrNull(List<String> n) { try { return resolve(n, ""); } catch (FsException e) { return null; } }
        boolean insideOwnSubtree(Node src, Dir target) { for (Dir x = target; x != null; x = x.parent) if (x == src) return true; return false; }
        static int count(Node n) { int c = 1; if (n instanceof Dir d) for (Node ch : d.children.values()) c += count(ch); return c; }

        <T> T readLocked(Supplier<T> s) { lock.readLock().lock(); try { return s.get(); } finally { lock.readLock().unlock(); } }
        <T> T writeLocked(Supplier<T> s) { lock.writeLock().lock(); try { return s.get(); } finally { lock.writeLock().unlock(); } }

        // ---------- the API ----------
        String mkdir(String path, boolean parents) { return writeLocked(() -> {
            List<String> n = parse(path);
            if (n.isEmpty()) { if (parents) return "ok"; throw new FsException(Code.ALREADY_EXISTS, path); }
            Dir cur = root;
            for (int i = 0; i < n.size(); i++) {
                Node next = cur.children.get(n.get(i)); boolean last = i == n.size() - 1;
                if (next == null) {
                    if (!last && !createMissing(parents)) throw new FsException(Code.NOT_FOUND, path);
                    Dir d = new Dir(newChildren()); attach(cur, n.get(i), d); next = d;
                } else if (last) { if (!(next instanceof Dir) || !parents) throw new FsException(Code.ALREADY_EXISTS, path); }
                else if (!(next instanceof Dir)) throw new FsException(Code.NOT_A_DIRECTORY, path);
                cur = (Dir) next;
            }
            return "ok";
        }); }
        long write(String path, String text, boolean append) { return writeLocked(() -> {
            List<String> n = parse(path);
            if (n.isEmpty()) throw new FsException(Code.IS_A_DIRECTORY, path);
            Dir p = parentDir(n, path); String name = n.get(n.size() - 1); Node x = p.children.get(name);
            if (x instanceof Dir) throw new FsException(Code.IS_A_DIRECTORY, path);
            FileNode f = (FileNode) x;
            if (f == null) { f = new FileNode(); attach(p, name, f); }
            long delta = sizeDelta(f, text, append);
            if (!append) f.content.setLength(0);
            f.content.append(text); addSize(p, delta);
            return (long) f.content.length();
        }); }
        String read(String path) { return readLocked(() -> {
            if (resolve(parse(path), path) instanceof FileNode f) return f.content.toString();
            throw new FsException(Code.IS_A_DIRECTORY, path);
        }); }
        List<String> ls(String path) { return readLocked(() -> {
            Node x = resolve(parse(path), path);
            if (x instanceof FileNode) return List.of(x.name);
            List<String> out = new ArrayList<>();
            for (Node ch : ((Dir) x).children.values()) out.add(ch.name + (ch instanceof Dir ? "/" : ""));
            return out;
        }); }
        long du(String path) { return readLocked(() -> resolve(parse(path), path).size()); }      // O(depth): sizes are cached
        int rm(String path, boolean recursive) { return writeLocked(() -> {
            List<String> n = parse(path);
            if (n.isEmpty()) throw new FsException(Code.INVALID, path);
            Node x = resolve(n, path);
            if (x instanceof Dir d && !mayRemove(d, recursive)) throw new FsException(Code.NOT_EMPTY, path);
            int c = count(x); detach(x); return c;
        }); }
        String mv(String src, String dst) { return writeLocked(() -> {
            List<String> s = parse(src), t = parse(dst);
            if (s.isEmpty()) throw new FsException(Code.INVALID, src);
            Node x = resolve(s, src);
            List<String> target = new ArrayList<>(t);
            if (findOrNull(t) instanceof Dir) target.add(x.name);                                // into an existing directory
            if (target.equals(s)) return join(s);                                                // same place: nothing to do
            Dir tp = parentDir(target, dst); String name = target.get(target.size() - 1);
            if (insideOwnSubtree(x, tp)) throw new FsException(Code.INVALID, dst);              // would make a loop
            if (tp.children.containsKey(name)) throw new FsException(Code.ALREADY_EXISTS, dst);  // never overwrite
            detach(x); attach(tp, name, x);
            return join(target);
        }); }
        List<String> find(String path, Filter f) { return readLocked(() -> {
            Node x = resolve(parse(path), path); List<String> out = new ArrayList<>();
            if (x instanceof FileNode) { if (f.test(new Entry(join(parse(path)), false, x.size()))) out.add(join(parse(path))); }
            else collect((Dir) x, join(parse(path)), f, out, 0);
            Collections.sort(out); return out;
        }); }
        void collect(Dir d, String prefix, Filter f, List<String> out, int depth) {
            for (Node ch : d.children.values()) {
                String p = (prefix.equals("/") ? "/" : prefix + "/") + ch.name;
                if (f.test(new Entry(p, ch instanceof Dir, ch.size()))) out.add(p);
                if (ch instanceof Dir cd && goDeeper(depth)) collect(cd, p, f, out, depth + 1);
            }
        }
    }

    // ---------- mutants: each breaks one rule ----------
    static class IgnoresDotDot extends FileSystem { List<String> parse(String p) { List<String> n = super.parse(p.replace("..", "__dd__")); n.replaceAll(x -> x.replace("__dd__", "..")); return n; } }
    static class SizeOnlyParent extends FileSystem { void addSize(Dir d, long delta) { d.total += delta; } }
    static class DetachKeepsSize extends FileSystem { void detach(Node n) { n.parent.children.remove(n.name); n.parent = null; } }
    static class RmNonEmpty extends FileSystem { boolean mayRemove(Dir d, boolean r) { return true; } }
    static class OverwriteKeepsOldSize extends FileSystem { long sizeDelta(FileNode f, String t, boolean a) { return t.length(); } }
    static class UnsortedLs extends FileSystem { Map<String, Node> newChildren() { return new LinkedHashMap<>(); } }
    static class FindNotRecursive extends FileSystem { boolean goDeeper(int depth) { return false; } }
    static class MkdirMakesParents extends FileSystem { boolean createMissing(boolean p) { return true; } }

    // ---------- a slow, independent model: a flat map from full path to content (dirs in a set), scanned by prefix ----------
    static final class Model {
        final TreeMap<String, String> files = new TreeMap<>(); final TreeSet<String> dirs = new TreeSet<>(List.of("/"));
        static String err(Code c) { return "ERR " + c; }
        static List<String> norm(String p) {
            if (p == null || p.isEmpty() || p.charAt(0) != '/') return null;
            List<String> out = new ArrayList<>(); int i = 0;
            while (i < p.length()) {
                int j = p.indexOf('/', i); if (j < 0) j = p.length();
                String s = p.substring(i, j); i = j + 1;
                if (s.equals("..")) { if (!out.isEmpty()) out.remove(out.size() - 1); } else if (!s.isEmpty() && !s.equals(".")) out.add(s);
            }
            return out;
        }
        static String path(List<String> n, int k) { StringBuilder b = new StringBuilder(); for (int i = 0; i < k; i++) b.append('/').append(n.get(i)); return k == 0 ? "/" : b.toString(); }
        char type(String p) { return dirs.contains(p) ? 'D' : files.containsKey(p) ? 'F' : '-'; }
        String walkErr(List<String> n, int k) {                       // null if the first k names exist
            for (int i = 1; i <= k; i++) { if (type(path(n, i - 1)) == 'F') return err(Code.NOT_A_DIRECTORY); if (type(path(n, i)) == '-') return err(Code.NOT_FOUND); }
            return null;
        }
        static boolean under(String k, String p) { return p.equals("/") ? !k.equals("/") : k.startsWith(p + "/"); }
        static String parentOf(String k) { int i = k.lastIndexOf('/'); return i == 0 ? "/" : k.substring(0, i); }
        long du(String p) { if (files.containsKey(p)) return files.get(p).length(); long s = 0; for (var e : files.entrySet()) if (under(e.getKey(), p)) s += e.getValue().length(); return s; }

        String mkdir(String p, boolean parents) {
            List<String> n = norm(p); if (n == null) return err(Code.INVALID);
            if (n.isEmpty()) return parents ? "ok" : err(Code.ALREADY_EXISTS);
            for (int i = 1; i <= n.size(); i++) {
                String q = path(n, i); char t = type(q); boolean last = i == n.size();
                if (t == '-') { if (!last && !parents) return err(Code.NOT_FOUND); dirs.add(q); }
                else if (last) { if (t == 'F' || !parents) return err(Code.ALREADY_EXISTS); }
                else if (t == 'F') return err(Code.NOT_A_DIRECTORY);
            }
            return "ok";
        }
        String write(String p, String text, boolean append) {
            List<String> n = norm(p); if (n == null) return err(Code.INVALID);
            if (n.isEmpty()) return err(Code.IS_A_DIRECTORY);
            String e = walkErr(n, n.size() - 1); if (e != null) return e;
            if (type(path(n, n.size() - 1)) == 'F') return err(Code.NOT_A_DIRECTORY);
            String q = path(n, n.size()); if (type(q) == 'D') return err(Code.IS_A_DIRECTORY);
            String now = (append && files.containsKey(q) ? files.get(q) : "") + text; files.put(q, now); return String.valueOf(now.length());
        }
        String resolveErr(String p) { List<String> n = norm(p); if (n == null) return err(Code.INVALID); return walkErr(n, n.size()); }
        String read(String p) { String e = resolveErr(p); if (e != null) return e; String q = path(norm(p), norm(p).size()); return type(q) == 'D' ? err(Code.IS_A_DIRECTORY) : files.get(q); }
        String ls(String p) {
            String e = resolveErr(p); if (e != null) return e; String q = path(norm(p), norm(p).size());
            if (type(q) == 'F') return List.of(q.substring(q.lastIndexOf('/') + 1)).toString();
            List<String> out = new ArrayList<>();
            TreeSet<String> names = new TreeSet<>();
            for (String d : dirs) if (!d.equals("/") && parentOf(d).equals(q)) names.add(d.substring(d.lastIndexOf('/') + 1) + "/");
            for (String f : files.keySet()) if (parentOf(f).equals(q)) names.add(f.substring(f.lastIndexOf('/') + 1));
            for (String s : names) out.add(s);
            out.sort(Comparator.comparing(s -> s.endsWith("/") ? s.substring(0, s.length() - 1) : s));
            return out.toString();
        }
        String duS(String p) { String e = resolveErr(p); return e != null ? e : String.valueOf(du(path(norm(p), norm(p).size()))); }
        String rm(String p, boolean rec) {
            List<String> n = norm(p); if (n == null) return err(Code.INVALID); if (n.isEmpty()) return err(Code.INVALID);
            String e = walkErr(n, n.size()); if (e != null) return e; String q = path(n, n.size());
            int c = 1; for (String d : dirs) if (under(d, q)) c++; for (String f : files.keySet()) if (under(f, q)) c++;
            if (type(q) == 'D' && c > 1 && !rec) return err(Code.NOT_EMPTY);
            dirs.removeIf(d -> d.equals(q) || under(d, q)); files.keySet().removeIf(f -> f.equals(q) || under(f, q));
            return String.valueOf(c);
        }
        String mv(String src, String dst) {
            List<String> s = norm(src), t = norm(dst); if (s == null || t == null) return err(Code.INVALID);
            if (s.isEmpty()) return err(Code.INVALID);
            String e = walkErr(s, s.size()); if (e != null) return e; String sp = path(s, s.size());
            List<String> target = new ArrayList<>(t);
            if (walkErr(t, t.size()) == null && type(path(t, t.size())) == 'D') target.add(s.get(s.size() - 1));
            String tp = path(target, target.size()); if (tp.equals(sp)) return sp;
            String pe = walkErr(target, target.size() - 1); if (pe != null) return pe;
            if (type(path(target, target.size() - 1)) == 'F') return err(Code.NOT_A_DIRECTORY);
            if (tp.startsWith(sp + "/")) return err(Code.INVALID);
            if (type(tp) != '-') return err(Code.ALREADY_EXISTS);
            TreeSet<String> nd = new TreeSet<>(); for (String d : dirs) nd.add(d.equals(sp) || under(d, sp) ? tp + d.substring(sp.length()) : d);
            TreeMap<String, String> nf = new TreeMap<>(); for (var f : files.entrySet()) nf.put(f.getKey().equals(sp) || under(f.getKey(), sp) ? tp + f.getKey().substring(sp.length()) : f.getKey(), f.getValue());
            dirs.clear(); dirs.addAll(nd); files.clear(); files.putAll(nf); return tp;
        }
        String find(String p, Filter f) {
            String e = resolveErr(p); if (e != null) return e; String q = path(norm(p), norm(p).size()); List<String> out = new ArrayList<>();
            if (type(q) == 'F') { if (f.test(new Entry(q, false, du(q)))) out.add(q); return out.toString(); }
            for (String d : dirs) if (under(d, q) && f.test(new Entry(d, true, du(d)))) out.add(d);
            for (String x : files.keySet()) if (under(x, q) && f.test(new Entry(x, false, du(x)))) out.add(x);
            Collections.sort(out); return out.toString();
        }
    }
    static String call(Supplier<?> s) { try { return String.valueOf(s.get()); } catch (FsException e) { return "ERR " + e.code; } }

    static final String[] NAMES = {"a", "b", "c", "x.log"};
    static String randomPath(Random r) {
        if (r.nextInt(30) == 0) return "a/b";                                  // relative: INVALID
        StringBuilder b = new StringBuilder();
        int depth = r.nextInt(4);
        for (int i = 0; i < depth; i++) { int k = r.nextInt(14); b.append(k == 0 ? "/.." : k == 1 ? "/." : k == 2 ? "//" + NAMES[r.nextInt(4)] : "/" + NAMES[r.nextInt(4)]); }
        return b.length() == 0 ? "/" : b.toString();
    }
    static Filter randomFilter(Random r) {
        Filter[] base = {Filter.all(), Filter.files(), Filter.nameEndsWith(".log"), Filter.minSize(3)};
        Filter f = base[r.nextInt(4)];
        int k = r.nextInt(4);
        if (k == 1) f = f.and(base[r.nextInt(4)]); else if (k == 2) f = f.or(base[r.nextInt(4)]); else if (k == 3) f = f.negate();
        return f;
    }
    static boolean randomRun(Supplier<FileSystem> mk, long seed) {
        Random r = new Random(seed); FileSystem fs = mk.get(); Model m = new Model();
        for (int step = 0; step < 40; step++) {
            String p = randomPath(r), want, got;
            switch (r.nextInt(9)) {
                case 0, 1 -> { boolean par = r.nextBoolean(); want = m.mkdir(p, par); got = call(() -> fs.mkdir(p, par)); }
                case 2, 3 -> { boolean ap = r.nextBoolean(); String text = "xyz".substring(r.nextInt(3)) + (r.nextBoolean() ? "" : "12"); want = m.write(p, text, ap); got = call(() -> fs.write(p, text, ap)); }
                case 4 -> { want = m.read(p); got = call(() -> fs.read(p)); }
                case 5 -> { want = m.ls(p); got = call(() -> fs.ls(p)); }
                case 6 -> { boolean rec = r.nextBoolean(); want = m.rm(p, rec); got = call(() -> fs.rm(p, rec)); }
                case 7 -> { String q = randomPath(r); want = m.mv(p, q); got = call(() -> fs.mv(p, q)); }
                default -> { Filter f = randomFilter(r); want = m.find(p, f); got = call(() -> fs.find(p, f)); }
            }
            if (!want.equals(got)) return false;
            String q = randomPath(r);
            if (!m.duS(q).equals(call(() -> fs.du(q))) || !m.find("/", Filter.all()).equals(call(() -> fs.find("/", Filter.all())))) return false;
        }
        return true;
    }

    // ---------- tests ----------
    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static boolean suite(Supplier<FileSystem> mk, boolean verbose) {
        int p0 = passed, f0 = failed; quiet = !verbose;
        { FileSystem fs = mk.get(); fs.mkdir("/a/b", true); fs.write("/a/b/f", "hi", false);
          check("paths: '.', '..', double slashes; '..' at the root stays at the root",
              call(() -> fs.read("/a/./b/../b//f")).equals("hi") && call(() -> fs.read("/../../a/b/f")).equals("hi") && call(() -> fs.ls("/a/b/..")).equals("[b/]")); }
        { FileSystem fs = mk.get();
          check("a relative path is INVALID", call(() -> fs.read("a/b")).equals("ERR INVALID") && call(() -> fs.mkdir("x", true)).equals("ERR INVALID")); }
        { FileSystem fs = mk.get();
          check("mkdir: missing parent NOT_FOUND, -p makes the chain, existing ALREADY_EXISTS, -p on existing ok",
              call(() -> fs.mkdir("/x/y", false)).equals("ERR NOT_FOUND") && call(() -> fs.ls("/")).equals("[]")
              && call(() -> fs.mkdir("/x/y/z", true)).equals("ok") && call(() -> fs.ls("/x/y")).equals("[z/]")
              && call(() -> fs.mkdir("/x", false)).equals("ERR ALREADY_EXISTS") && call(() -> fs.mkdir("/x", true)).equals("ok")); }
        { FileSystem fs = mk.get(); fs.write("/f", "1", false);
          check("mkdir through or onto a file: NOT_A_DIRECTORY / ALREADY_EXISTS",
              call(() -> fs.mkdir("/f/g", true)).equals("ERR NOT_A_DIRECTORY") && call(() -> fs.mkdir("/f", true)).equals("ERR ALREADY_EXISTS")); }
        { FileSystem fs = mk.get(); fs.mkdir("/d", false);
          check("write, append, read; errors for a directory, a missing parent, a file as parent",
              call(() -> fs.write("/d/n", "abc", false)).equals("3") && call(() -> fs.write("/d/n", "de", true)).equals("5") && call(() -> fs.read("/d/n")).equals("abcde")
              && call(() -> fs.write("/d", "x", false)).equals("ERR IS_A_DIRECTORY") && call(() -> fs.read("/d")).equals("ERR IS_A_DIRECTORY")
              && call(() -> fs.write("/nope/n", "x", false)).equals("ERR NOT_FOUND") && call(() -> fs.write("/d/n/m", "x", false)).equals("ERR NOT_A_DIRECTORY")); }
        { FileSystem fs = mk.get(); fs.mkdir("/z", false); fs.write("/m", "", false); fs.mkdir("/b", false); fs.write("/a.txt", "1", false);
          check("ls: sorted names, directories end with '/', ls of a file gives its name",
              call(() -> fs.ls("/")).equals("[a.txt, b/, m, z/]") && call(() -> fs.ls("/a.txt")).equals("[a.txt]")); }
        { FileSystem fs = mk.get(); fs.mkdir("/a/b/c", true); fs.write("/a/b/c/f", "12345", false); fs.write("/a/g", "xy", false);
          boolean s1 = fs.du("/") == 7 && fs.du("/a") == 7 && fs.du("/a/b") == 5 && fs.du("/a/b/c/f") == 5;
          fs.write("/a/b/c/f", "1", false); boolean s2 = fs.du("/") == 3 && fs.du("/a/b") == 1;
          fs.write("/a/b/c/f", "234", true); boolean s3 = fs.du("/") == 6 && fs.du("/a/b/c") == 4;
          check("du is kept at every ancestor through create, overwrite (smaller) and append", s1 && s2 && s3); }
        { FileSystem fs = mk.get(); fs.mkdir("/a/b", true); fs.write("/a/b/f", "xyz", false); fs.write("/a/g", "1", false);
          check("rm: non-empty without -r is NOT_EMPTY, -r removes the subtree and its bytes, root is INVALID",
              call(() -> fs.rm("/a", false)).equals("ERR NOT_EMPTY") && call(() -> fs.rm("/a/b", true)).equals("2") && fs.du("/") == 1 && fs.du("/a") == 1
              && call(() -> fs.rm("/", true)).equals("ERR INVALID") && call(() -> fs.rm("/a/b", true)).equals("ERR NOT_FOUND")); }
        { FileSystem fs = mk.get(); fs.mkdir("/src/deep", true); fs.write("/src/deep/f", "abcd", false); fs.mkdir("/dst", false);
          String m1 = call(() -> fs.mv("/src/deep", "/dst"));
          check("mv into an existing directory carries the subtree and moves its bytes between ancestors",
              m1.equals("/dst/deep") && call(() -> fs.read("/dst/deep/f")).equals("abcd") && fs.du("/src") == 0 && fs.du("/dst") == 4 && fs.du("/") == 4); }
        { FileSystem fs = mk.get(); fs.mkdir("/a/b", true); fs.write("/f", "1", false); fs.write("/g", "2", false);
          check("mv rules: rename, into own subtree INVALID, onto an existing file ALREADY_EXISTS, same place is a no-op",
              call(() -> fs.mv("/f", "/h")).equals("/h") && call(() -> fs.mv("/a", "/a/b")).equals("ERR INVALID") && call(() -> fs.mv("/a", "/a")).equals("ERR INVALID")
              && call(() -> fs.mv("/h", "/g")).equals("ERR ALREADY_EXISTS") && call(() -> fs.mv("/g", "/g")).equals("/g") && call(() -> fs.ls("/")).equals("[a/, g, h]")); }
        { FileSystem fs = mk.get(); fs.mkdir("/var/log/app", true); fs.write("/var/log/app/a.log", "12345", false); fs.write("/var/log/b.log", "1", false); fs.write("/var/x.txt", "123456", false);
          check("find with combined filters searches the whole subtree",
              call(() -> fs.find("/", Filter.nameEndsWith(".log"))).equals("[/var/log/app/a.log, /var/log/b.log]")
              && call(() -> fs.find("/var", Filter.minSize(5))).equals("[/var/log/app/a.log, /var/x.txt]")
              && call(() -> fs.find("/", Filter.nameEndsWith(".log").and(Filter.minSize(5)).or(Filter.nameEndsWith(".txt")))).equals("[/var/log/app/a.log, /var/x.txt]")
              && call(() -> fs.find("/var", Filter.files().negate())).equals("[/var/log, /var/log/app]")); }
        { boolean ok = true; for (long seed = 1; seed <= 2_000 && ok; seed++) ok = randomRun(mk, seed);
          check("2,000 random sequences of 40 operations match the slow model (results, du, full listing)", ok); }
        { FileSystem fs = mk.get(); fs.mkdir("/shared", false); ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<?>> fu = new ArrayList<>();
          for (int t = 0; t < 8; t++) { int id = t; fu.add(ex.submit(() -> { for (int i = 0; i < 300; i++) { fs.write("/shared/t" + id + "-" + i, "abc", false); fs.write("/shared/log", "x", true); fs.du("/"); fs.ls("/shared"); } })); }
          boolean ok = true; for (Future<?> f : fu) try { f.get(); } catch (Exception e) { ok = false; } ex.shutdown();
          check("8 threads x 300 writes and appends under one read-write lock: 2,401 entries, log 2,400 bytes, du 9,600",
              ok && fs.ls("/shared").size() == 2401 && fs.read("/shared/log").length() == 2400 && fs.du("/") == 9600 && fs.du("/shared") == 9600); }
        quiet = false;
        return failed - f0 == 0 && passed - p0 == 13;
    }

    public static void main(String[] args) {
        FileSystem fs = new FileSystem();
        System.out.println("demo:");
        System.out.println("  mkdir /home/vig/notes -p      -> " + call(() -> fs.mkdir("/home/vig/notes", true)));
        System.out.println("  write notes/day1.md (12 B)    -> " + call(() -> fs.write("/home/vig/notes/day1.md", "hello, files", false)));
        System.out.println("  append notes/day1.md (+1 B)   -> " + call(() -> fs.write("/home/vig/notes/day1.md", "!", true)));
        System.out.println("  write /home/vig/app.log       -> " + call(() -> fs.write("/home/vig/app.log", "started\n", false)));
        System.out.println("  read /home/vig/./notes/../notes/day1.md -> " + call(() -> fs.read("/home/vig/./notes/../notes/day1.md")));
        System.out.println("  ls /home/vig                  -> " + call(() -> fs.ls("/home/vig")));
        System.out.println("  du / , du /home/vig/notes     -> " + call(() -> fs.du("/")) + ", " + call(() -> fs.du("/home/vig/notes")));
        System.out.println("  mkdir /tmp/x (no -p)          -> " + call(() -> fs.mkdir("/tmp/x", false)));
        System.out.println("  rm /home/vig (no -r)          -> " + call(() -> fs.rm("/home/vig", false)));
        System.out.println("  mv /home/vig/notes /home/vig/notes/inner -> " + call(() -> fs.mv("/home/vig/notes", "/home/vig/notes/inner")));
        System.out.println("  mkdir /archive; mv notes there -> " + call(() -> fs.mkdir("/archive", false)) + ", " + call(() -> fs.mv("/home/vig/notes", "/archive")));
        System.out.println("  du /home/vig, du /archive     -> " + call(() -> fs.du("/home/vig")) + ", " + call(() -> fs.du("/archive")));
        System.out.println("  find / files >= 10 B          -> " + call(() -> fs.find("/", Filter.minSize(10))));
        System.out.println("  find / *.log or *.md          -> " + call(() -> fs.find("/", Filter.nameEndsWith(".log").or(Filter.nameEndsWith(".md")))));
        System.out.println("  rm -r /archive                -> " + call(() -> fs.rm("/archive", true)) + " nodes removed, du / now " + call(() -> fs.du("/")));
        System.out.println("tests on the real design:");
        boolean ok = suite(FileSystem::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Supplier<FileSystem>> muts = new LinkedHashMap<>();
        muts.put("IgnoresDotDot", IgnoresDotDot::new); muts.put("SizeOnlyParent", SizeOnlyParent::new); muts.put("DetachKeepsSize", DetachKeepsSize::new); muts.put("RmNonEmpty", RmNonEmpty::new);
        muts.put("OverwriteKeepsOldSize", OverwriteKeepsOldSize::new); muts.put("UnsortedLs", UnsortedLs::new); muts.put("FindNotRecursive", FindNotRecursive::new); muts.put("MkdirMakesParents", MkdirMakesParents::new);
        int killed = 0;
        for (var m : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived;
            try { survived = suite(m.getValue(), false); } catch (RuntimeException e2) { survived = false; }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)"));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo:
  mkdir /home/vig/notes -p      -> ok
  write notes/day1.md (12 B)    -> 12
  append notes/day1.md (+1 B)   -> 13
  write /home/vig/app.log       -> 8
  read /home/vig/./notes/../notes/day1.md -> hello, files!
  ls /home/vig                  -> [app.log, notes/]
  du / , du /home/vig/notes     -> 21, 13
  mkdir /tmp/x (no -p)          -> ERR NOT_FOUND
  rm /home/vig (no -r)          -> ERR NOT_EMPTY
  mv /home/vig/notes /home/vig/notes/inner -> ERR INVALID
  mkdir /archive; mv notes there -> ok, /archive/notes
  du /home/vig, du /archive     -> 8, 13
  find / files >= 10 B          -> [/archive/notes/day1.md]
  find / *.log or *.md          -> [/archive/notes/day1.md, /home/vig/app.log]
  rm -r /archive                -> 3 nodes removed, du / now 8
tests on the real design:
  13 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  IgnoresDotDot: killed (2 failing tests)
  SizeOnlyParent: killed (5 failing tests)
  DetachKeepsSize: killed (3 failing tests)
  RmNonEmpty: killed (2 failing tests)
  OverwriteKeepsOldSize: killed (2 failing tests)
  UnsortedLs: killed (2 failing tests)
  FindNotRecursive: killed (2 failing tests)
  MkdirMakesParents: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the librarian's tools.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `path.split("/")` | takes a fast path for a single plain character (no regex engine), as I know the JDK source; `"/a//b"` gives `["", "a", "", "b"]` (empty parts are skipped by the parser) | `indexOf('/')` in a loop (the model does this) | O(length) |
| `ArrayDeque` as a stack | a growable circular array; `addLast` / `removeLast` | an `ArrayList` used at its end | O(1) |
| `TreeMap<String, Node>` | a red-black tree sorted by `String.compareTo` (character codes, so `B` sorts before `a`) | a sorted array with binary search | O(log n) get/put/remove |
| `StringBuilder.append` / `setLength(0)` | a growable char array; `setLength(0)` just resets the length | `char[]` plus a count | amortised O(1) per char |
| `ReentrantReadWriteLock` | a counter of readers and a writer flag on one `AbstractQueuedSynchronizer`; waiting threads queue | `synchronized` that lets readers share | uncontended lock/unlock is cheap; contended threads park |
| `x instanceof Dir d` | a type test plus a typed variable (pattern matching, Java 16+) | `if (x instanceof Dir) { Dir d = (Dir) x; ... }` | O(1) |
| `interface Filter extends Predicate<Entry>` with `default` methods | combinators return new lambdas that call the old ones | classes `And(a, b)`, `Or(a, b)`, `Not(a)` | O(1) to build, O(rules) per test |
| `Executors.newFixedThreadPool(8)` | 8 worker threads taking tasks from one queue | 8 `Thread`s you start yourself | - |

Why cached sizes matter, measured (`FsScale`): 100,000 files in 1,000 directories; 1,000 rounds of "append one byte to a random file, then `du /`", once with sizes cached at every ancestor and once walking the tree for every `du` (a separate small program):

```java
import java.util.*;

public class FsScale {                                                          // cached directory sizes vs walking the tree for every du
    static final class Node { final Node parent; final TreeMap<String, Node> kids = new TreeMap<>(); long bytes, total; Node(Node p) { parent = p; } }
    static long walk(Node n) { long s = n.bytes; for (Node k : n.kids.values()) s += walk(k); return s; }
    public static void main(String[] a) {
        Node root = new Node(null); List<Node> files = new ArrayList<>(); Random r = new Random(29);
        for (int i = 0; i < 100; i++) { Node d = new Node(root); root.kids.put("d" + i, d);
            for (int j = 0; j < 10; j++) { Node s = new Node(d); d.kids.put("s" + j, s);
                for (int k = 0; k < 100; k++) { Node f = new Node(s); s.kids.put("f" + k, f); f.bytes = r.nextInt(5_000); files.add(f);
                    for (Node x = f; x != null; x = x.parent) x.total += f.bytes; } } }
        System.out.printf("tree: %,d files in 1,000 directories, %,d bytes%n", files.size(), root.total);
        int rounds = 1_000; long[] lastCached = new long[1], lastWalk = new long[1];
        for (int warm = 0; warm < 2; warm++) {
            Random w = new Random(7); long t0 = System.nanoTime(), hops = 0;
            for (int i = 0; i < rounds; i++) {                                  // cached: append updates every ancestor, du reads one field
                Node f = files.get(w.nextInt(files.size())); f.bytes++; for (Node x = f; x != null; x = x.parent) { x.total++; hops++; }
                lastCached[0] = root.total;
            }
            long cached = System.nanoTime() - t0;
            w = new Random(7); for (int i = 0; i < rounds; i++) { Node f = files.get(w.nextInt(files.size())); f.bytes--; for (Node x = f; x != null; x = x.parent) x.total--; }   // undo, not timed
            w = new Random(7); t0 = System.nanoTime(); long visits = 0;
            for (int i = 0; i < rounds; i++) {                                  // walking: append touches one file, du visits every node
                Node f = files.get(w.nextInt(files.size())); f.bytes++;
                lastWalk[0] = walk(root); visits += 1 + 100 + 1_000 + files.size();
            }
            long walked = System.nanoTime() - t0;
            w = new Random(7); for (int i = 0; i < rounds; i++) files.get(w.nextInt(files.size())).bytes--;   // undo, not timed
            if (warm == 1) {
                System.out.printf("%,d rounds of (append 1 byte to a random file, then du /):%n", rounds);
                System.out.printf("  cached sizes : %,d ancestor updates, du reads 1 field each time, %6.1f ms, final du %,d%n", hops, cached / 1e6, lastCached[0]);
                System.out.printf("  walk the tree: %,d node visits, %6.1f ms, final du %,d%n", visits, walked / 1e6, lastWalk[0]);
                System.out.printf("  walking took %.0fx longer here (times vary run to run)%n", (double) walked / cached);
            }
        }
    }
}
```

Real output (JDK 21):

```text
tree: 100,000 files in 1,000 directories, 250,324,399 bytes
1,000 rounds of (append 1 byte to a random file, then du /):
  cached sizes : 4,000 ancestor updates, du reads 1 field each time,    0.1 ms, final du 250,325,399
  walk the tree: 101,101,000 node visits,  995.9 ms, final du 250,325,399
  walking took 15320x longer here (times vary run to run)
```

- Both ways ended at **the same total, 250,325,399 bytes**: the cache is right, just faster.
- The cache did **4,000 ancestor updates** in total (4 levels per append); walking did **101,101,000 node visits** and took about a second. The ratio was in the thousands but changed a lot between runs (4,757x to 19,154x over the runs while writing this), because the cached side takes only a fraction of a millisecond and its timing is mostly noise.
- The price of the cache: every change costs O(depth), and every place that changes sizes must send the delta (three of the eight mutants are exactly those mistakes).

## 9. Dry run of the demo
> **In one line:** follow the tree through the demo, line by line.
>
> **Picture:** the librarian's notebook.

1. `mkdir -p /home/vig/notes`: `home`, `vig`, `notes` are missing; `-p` creates all three. → `ok`.
2. `write day1.md` with 12 bytes: the parent exists, the file is new; the delta +12 goes to `notes`, `vig`, `home`, `/`. → `12`. Append `!`: delta +1 → `13`.
3. `write /home/vig/app.log` (8 bytes): `vig`, `home`, `/` get +8. `du /` is 13 + 8 = **21**; `du notes` is **13**.
4. `read /home/vig/./notes/../notes/day1.md`: parsed to `[home, vig, notes, day1.md]` → `hello, files!`.
5. `ls /home/vig` → `[app.log, notes/]` (sorted, `/` marks the directory).
6. `mkdir /tmp/x` without `-p`: `tmp` is missing → `NOT_FOUND`. `rm /home/vig` without `-r`: not empty → `NOT_EMPTY`.
7. `mv notes notes/inner`: `inner` doesn't exist, so the target is the path `/home/vig/notes/inner`, whose parent is `notes` itself: moving a directory inside itself → `INVALID`.
8. `mkdir /archive`, then `mv notes /archive`: `/archive` is a directory, so the target is `/archive/notes`. Detach subtracts 13 from `vig`, `home`, `/`; attach adds 13 to `archive`, `/`. `du /home/vig` = **8**, `du /archive` = **13**.
9. `find / files >= 10 B` → only `day1.md` (13 bytes; `app.log` has 8). `find / *.log or *.md` → both.
10. `rm -r /archive`: `archive`, `notes`, `day1.md` → **3 nodes**; `du /` = **8**.

## 10. Concurrency
> **In one line:** one read-write lock is simple and correct; finer locks are faster and harder.
>
> **Picture:** one key to the cupboard room: many people may look at once, only one may rearrange.

- **This design:** every public method takes the read or write lock of one `ReentrantReadWriteLock`. The 8-thread test (300 creates and 300 appends to one shared log per thread, with `du` and `ls` in between) always ends with **2,401 entries, a 2,400-byte log and du 9,600**.
- **Why not `synchronized` on each node?** `mv` and size updates touch nodes in two branches and all ancestors; locking them one by one in different orders can deadlock.
- **Finer options** (say them, don't build them in 45 minutes): **lock coupling** (hand-over-hand down the path, holding at most parent and child); locking the **lowest common ancestor** for `mv`; or a single writer thread with a queue (like [Day 28](day-28-order-matching-engine.md)) and immutable snapshots for readers.
- **Cached sizes and concurrency:** the size deltas must be applied under the same lock as the change, or `du` can be read half-updated.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design grows when the interviewer adds rules.
>
> **Picture:** extra drawers added to the cupboard.

- **Current directory (`cd`):** keep a `cwd` per session; a relative path is resolved by prefixing it before parsing.
- **Permissions:** owner, group and mode bits on `Node`; check read/write/execute (execute = may walk through a directory) during the walk.
- **Symbolic links:** a `Link` node holding a path; the walk follows it with a hop limit (to stop loops) and returns `NOT_FOUND` for broken links.
- **Hard links:** the content lives in an inode object shared by several names; delete when the last name goes.
- **Large files:** content in fixed-size blocks; sparse files; `read(path, offset, length)`.
- **Persistence:** a write-ahead log of operations replayed at start-up, plus periodic snapshots.
- **Watchers:** an Observer per path, notified on change (like `inotify`).
- **Quotas:** cached sizes already give the bytes under any directory; refuse a write that would exceed the quota.

## 12. Common mistakes
> **In one line:** what goes wrong in interviews and in code.
>
> **Picture:** the boxes that ended up in the wrong place.

1. String manipulation on raw paths instead of parsing to names first: `..` and `//` break it.
2. Letting `..` go above the root, or treating it as a name.
3. `mkdir` that silently makes parents, or `-p` that fails when the directory exists.
4. `rm` of a non-empty directory without `-r`.
5. `mv` of a directory into its own subtree: the subtree disappears from the tree.
6. `mv` that overwrites silently, or that renames instead of moving into an existing directory.
7. Cached sizes updated only at the parent, or forgotten on remove, move or overwrite.
8. `ls` in creation order because of a hash map.
9. A `find` with one hard-coded condition instead of composable filters.
10. Fine-grained node locks taken in different orders: deadlocks.

## 13. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard at the cupboard.

- Relative paths, `.`, `..` at root, `//`, a trailing `/`?
- Walking through a file; a missing middle name; writing a directory; reading a directory?
- `mkdir` with and without `-p`, on existing directories and files?
- `rm` of root, of a non-empty directory, twice?
- `mv` into a directory, onto itself, into itself, onto an existing name, to root?
- Sizes after create, overwrite smaller, append, remove, move; at every ancestor?
- `ls` order, `ls` of a file, `find` order and depth?
- Locks: readers together, writers alone, sizes updated under the lock?

## 14. Interview questions with answers
> **In one line:** short answers for the file-system round.
>
> **Picture:** the whiteboard round.

1. **What pattern fits the tree?** Composite: files and directories share `Node`; directories hold nodes.
2. **How do you handle paths?** Parse once into names (skip empty and `.`, pop on `..`, stay at root), then walk from the root.
3. **What data structure for children?** A `TreeMap` (sorted `ls`, O(log n)), or a `HashMap` plus sorting in `ls`.
4. **How do you make `du` fast?** Cache the total in each directory and send size deltas up the parent chain on every change.
5. **Why can't you move a directory into itself?** It would leave the subtree pointing at itself, unreachable from the root; check that the target's parent chain doesn't contain the source.
6. **What should `mv` do if the target exists?** If it's a directory, move inside it; otherwise this design refuses (real `mv` overwrites files by default).
7. **How would you design `find`?** A walk plus filter objects combined with and/or/not (Specification).
8. **How do you make it thread-safe?** A read-write lock around the tree; finer: lock coupling or a single writer.
9. **How would you add symbolic links?** A link node holding a path, followed during the walk with a hop limit.
10. **How would you test it?** Tests per rule, a slow flat-map model compared on random sequences, invariants (sizes equal the sum of files), and mutants.
11. **How would you persist it?** Log operations before applying them and snapshot the tree; replay on start-up.
12. **What would change for very large directories?** Children in a B-tree or hash index on disk, paginated `ls`, as real file systems do, as I know them.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the cupboard's incident notebook.

1. **`du` on the root takes seconds.** It walks the tree; cache sizes per directory.
2. **After a move, the old folder still shows the moved bytes.** Detach didn't subtract the size from old ancestors.
3. **A directory vanished after `mv a a/b`.** No check for moving into its own subtree.
4. **`ls` order changes after restarts.** Children were in a hash map; use a sorted map or sort in `ls`.
5. **A path with `..` escaped the sandbox root.** `..` popped past the root; clamp at the root.
6. **Two users renaming folders at once froze the service.** Per-node locks taken in different orders; use one lock or a fixed lock order.
7. **Overwriting a big log with a small one made quotas worse.** Overwrite added the new size without subtracting the old.
8. **A cleanup job deleted a whole tree.** `rm` ignored the recursive flag; refuse non-empty directories without `-r`.

## 16. Quick revision
> **In one line:** the file system on one card.
>
> **Picture:** the sticky note on the cupboard door.

- Composite tree: `Node` → `FileNode` | `Dir` (sorted children, cached total).
- Parse paths to names (`.`, `..` clamped at root, `//`); walk; clear error codes.
- `mkdir -p` vs plain; `rm -r` vs plain; `mv` into directories, never into itself, never overwrite.
- Size deltas up every ancestor on every change; `du` is O(depth).
- `find` = walk + composable filters; one read-write lock.
