# Cloud and DevOps Day 2: Git Deep Dive

**Goal:** understand Git from the inside so nothing it does surprises you: how it stores files (blobs), folders (trees) and snapshots (commits) by the hash of their content, why a branch is just a 41-byte file, what really happens in a fast-forward, a three-way merge and a rebase, how conflicts arise and get resolved, how to undo almost anything, and which team workflow fits which situation. Every Git command here was really run with Git 2.47.3 in a throw-away sandbox folder with fixed author names and dates, so the commit ids you see are reproducible. Small JDK 21 programs rebuild Git's hashing and merge logic by hand.

**Facts used today:** everything about Git's object format (the `blob <size>` header, tree entries, commit fields, SHA-1 ids) is shown by Git itself in the sandbox sessions below (`git hash-object`, `git cat-file`), and the Java programs reproduce the same ids, which is the strongest check there is. No documentation was copied.

## 1. Words you need today
> **In one line:** Git keeps objects (blobs, trees, commits) in a database keyed by hash, plus refs (branches, tags, HEAD) that point at commits; the index is the draft of your next commit.
>
> **Picture:** a photo album where every photo is glued in forever and labelled by a fingerprint, plus sticky notes (branches) that say "we're up to this photo".

| Word | Meaning in one line | Where it lives |
|---|---|---|
| Blob | The content of one file, no name | `.git/objects` |
| Tree | One folder: names, modes and the ids of blobs and sub-trees | `.git/objects` |
| Commit | A snapshot: one tree, parent commit(s), author, message | `.git/objects` |
| Object id | The SHA-1 hash of an object's content (40 hex characters) | everywhere |
| Ref | A name that points at a commit id | `.git/refs/...` |
| Branch | A ref that moves forward when you commit | `.git/refs/heads/main` |
| HEAD | "Where you are": usually a pointer to a branch | `.git/HEAD` |
| Index (staging area) | The draft of the next commit's tree | `.git/index` |
| Working tree | The files you edit | your project folder |
| Remote | Another copy of the repository (`origin`) | `.git/config` |

## 2. Blobs: Git stores content by its hash
> **In one line:** a blob's id is the SHA-1 of `blob <size>` + a zero byte + the file's bytes, so the same content always gets the same id, anywhere in the world, and any change gives a new id.
>
> **Picture:** a cloakroom where your ticket number is worked out from the coat itself: two identical coats get the same number, and nobody can swap a coat without the number changing.

```bash
# sandbox: the same content always has the same id
git init -q -b main shop && cd shop                # a new, empty repository
printf 'hello\n' > a.txt                           # a 6-byte file
cp a.txt copy-of-a.txt                             # same content, different name
printf 'hello!\n' > b.txt                          # one character different
git hash-object a.txt copy-of-a.txt b.txt          # the blob id of each file
git hash-object -w a.txt > /dev/null               # -w writes the blob into the object database
find .git/objects -type f | sort                   # stored as objects/<first 2 hex>/<other 38>
git cat-file -t ce013625030ba8dba906f756967f9e9ca394464a   # the type of that object
git cat-file -s ce013625030ba8dba906f756967f9e9ca394464a   # its size in bytes
```

```text
ce013625030ba8dba906f756967f9e9ca394464a
ce013625030ba8dba906f756967f9e9ca394464a
4effa19f4f75f846c3229b9dbdbad14eff362f32
.git/objects/ce/013625030ba8dba906f756967f9e9ca394464a
blob
6
```

- **Names aren't in blobs.** `a.txt` and `copy-of-a.txt` share one blob; the names live in the tree (next section). Renaming a file doesn't create a new blob.
- **Objects are compressed** (zlib) on disk; `git cat-file` shows them uncompressed.
- **SHA-1 by default:** Git can also use SHA-256 repositories (`git init --object-format=sha256`), but most hosting still uses SHA-1.

This program computes blob ids with nothing but the JDK, to show there's no magic:

```java
import java.nio.charset.StandardCharsets;                                       // bytes of text
import java.security.MessageDigest;                                             // SHA-1 is in the JDK
import java.util.HexFormat;                                                     // bytes -> hex

public class BlobId {                                                           // git hash-object, by hand
    static String blobId(String content) throws Exception {                     // id of a file's content
        byte[] body = content.getBytes(StandardCharsets.UTF_8);                 // the file's bytes
        byte[] header = ("blob " + body.length + "\0").getBytes(StandardCharsets.UTF_8); // "blob <size>" + zero byte
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");                // the hash Git uses by default
        sha1.update(header); sha1.update(body);                                 // header first, then content
        return HexFormat.of().formatHex(sha1.digest());                         // 40 hex characters
    }                                                                           // end blobId

    public static void main(String[] args) throws Exception {                   // compare with the sandbox output
        System.out.println("hello\\n   -> " + blobId("hello\n"));               // a.txt
        System.out.println("hello!\\n  -> " + blobId("hello!\n"));              // b.txt: one byte more, a totally different id
        System.out.println("empty     -> " + blobId(""));                       // the empty file has a famous id
    }                                                                           // end main
}                                                                               // end class
```

```text
hello\n   -> ce013625030ba8dba906f756967f9e9ca394464a
hello!\n  -> 4effa19f4f75f846c3229b9dbdbad14eff362f32
empty     -> e69de29bb2d1d6434b8b29ae775ad8c2e48c5391
```

**Dry run: what gets hashed for `hello\n`**

| Part | Bytes | Count |
|---|---|---|
| `blob` | b l o b | 4 |
| space | ` ` | 1 |
| size in decimal | `6` | 1 |
| zero byte | `\0` | 1 |
| content | h e l l o `\n` | 6 |
| **total hashed** | | **13 bytes → `ce0136…464a`** |

The ids match Git's exactly. That's why Git can tell in microseconds whether two files are identical, and why history can't be changed quietly: changing one byte changes the blob id, which changes the tree id, which changes the commit id, and every commit after it.

## 3. Trees and commits
> **In one line:** a tree lists a folder's entries (mode, name, id), a commit points at one root tree plus its parent commits, author, committer and message, and both are hashed the same way as blobs.
>
> **Picture:** a tree is a table of contents; a commit is the dated cover page that says which table of contents this edition uses and which edition came before.

```bash
# sandbox: look inside a tree and a commit
git init -q -b main shop && cd shop                # a new repository
mkdir src                                          # a folder
printf 'hello\n' > README.md                       # a file at the top
printf 'class App {}\n' > src/App.java             # a file in the folder
git add . && git commit -q -m 'First commit'       # snapshot everything
echo '--- the commit'                              # heading
git cat-file -p HEAD                               # print the commit object
echo '--- the root tree'                           # heading
git cat-file -p 'HEAD^{tree}'                      # print the tree the commit points at
echo '--- the src tree'                            # heading
git cat-file -p 'HEAD:src'                         # print the sub-tree for src
echo '--- object count'                            # heading
git count-objects -v | grep '^count'               # 1 commit + 2 trees + 2 blobs = 5 loose objects
echo '--- HEAD'                                    # heading
git rev-parse HEAD                                 # the commit id the Java program must match
```

```text
--- the commit
tree a753c71170689c96966a87263a94c848ea429d0c
author Dev <dev@example.com> 1767261600 +0000
committer Dev <dev@example.com> 1767261600 +0000

First commit
--- the root tree
100644 blob ce013625030ba8dba906f756967f9e9ca394464a	README.md
040000 tree e32ef1ac1fbf2245cc15228ee619e4ea946d9380	src
--- the src tree
100644 blob c9ff7826ecbf3abd69c4dd08dbaddd463d9d9055	App.java
--- object count
count: 5
--- HEAD
6595208dfe6d683f0d63fe2e17d0b2271613a649
```

| Mode in a tree | Meaning |
|---|---|
| `100644` | normal file |
| `100755` | executable file (Git tracks only the `x` bit, not full permissions) |
| `040000` | sub-tree (a folder) |
| `120000` | symbolic link |
| `160000` | submodule (a commit in another repository) |

- **Git doesn't store empty folders:** a tree only exists if something is inside it. That's why projects add `.gitkeep` files.
- **Author vs committer:** the author wrote the change; the committer applied it (they differ after a rebase or a cherry-pick, or when a maintainer applies a patch). Each has a timestamp in seconds since 1970 and a time zone.
- **The commit id covers everything:** tree, parents, author, committer, dates and message. Change the message (`git commit --amend`) and you get a new commit with a new id.

This program builds the same tree and commit objects byte by byte and gets Git's ids. A tree entry is `<mode> <name>` + zero byte + the 20 raw bytes of the id; entries are sorted by name:

```java
import java.io.ByteArrayOutputStream;                                           // build bytes
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.security.MessageDigest;                                             // SHA-1
import java.util.HexFormat;                                                     // hex <-> bytes

public class TreeAndCommit {                                                    // rebuild git's ids for the sandbox repo
    static final HexFormat HEX = HexFormat.of();                                // helper

    static String hash(String type, byte[] body) throws Exception {             // "<type> <size>\0" + body
        MessageDigest md = MessageDigest.getInstance("SHA-1");                  // Git's default hash
        md.update((type + " " + body.length + "\0").getBytes(StandardCharsets.UTF_8)); // header
        return HEX.formatHex(md.digest(body));                                  // hash of header + body
    }                                                                           // end hash

    static byte[] tree(String[][] entries) throws Exception {                   // entries already sorted by name
        ByteArrayOutputStream out = new ByteArrayOutputStream();                // tree body
        for (String[] e : entries) {                                            // mode, name, id
            out.write((e[0] + " " + e[1] + "\0").getBytes(StandardCharsets.UTF_8)); // "100644 README.md\0"
            out.write(HEX.parseHex(e[2]));                                      // 20 raw bytes, not hex text
        }                                                                       // end entries
        return out.toByteArray();                                               // body
    }                                                                           // end tree

    public static void main(String[] args) throws Exception {                   // same files as the sandbox
        String readme = hash("blob", "hello\n".getBytes(StandardCharsets.UTF_8)); // README.md
        String app = hash("blob", "class App {}\n".getBytes(StandardCharsets.UTF_8)); // src/App.java
        String src = hash("tree", tree(new String[][]{{"100644", "App.java", app}})); // the src folder
        String root = hash("tree", tree(new String[][]{{"100644", "README.md", readme}, {"40000", "src", src}})); // folders are written "40000" inside the object
        String commit = hash("commit", ("tree " + root + "\n"                   // the root tree
            + "author Dev <dev@example.com> 1767261600 +0000\n"                 // fixed sandbox author and date
            + "committer Dev <dev@example.com> 1767261600 +0000\n"              // same committer
            + "\nFirst commit\n").getBytes(StandardCharsets.UTF_8));            // blank line, then the message
        System.out.println("blob README.md   " + readme);                       // compare with git cat-file
        System.out.println("blob App.java    " + app);                          // the src blob
        System.out.println("tree src         " + src);                          // sub-tree
        System.out.println("tree root        " + root);                         // root tree
        System.out.println("commit           " + commit);                       // the commit id = HEAD
    }                                                                           // end main
}                                                                               // end class
```

```text
blob README.md   ce013625030ba8dba906f756967f9e9ca394464a
blob App.java    c9ff7826ecbf3abd69c4dd08dbaddd463d9d9055
tree src         e32ef1ac1fbf2245cc15228ee619e4ea946d9380
tree root        a753c71170689c96966a87263a94c848ea429d0c
commit           6595208dfe6d683f0d63fe2e17d0b2271613a649
```

The commit id matches HEAD in the sandbox. Notice that `git cat-file -p` prints the folder mode as `040000`, but inside the object it's stored as `40000`; small details like that are why you let Git do the hashing in real life.

## 4. Refs, HEAD and branches
> **In one line:** a branch is a tiny file holding one commit id; HEAD usually names the current branch; committing writes a new commit whose parent is the old tip and moves the branch to it.
>
> **Picture:** a bookmark in a book: moving it is instant and costs nothing, and you can have as many as you like.

```bash
# sandbox: branches are just files with a commit id
git init -q -b main shop && cd shop                # a new repository
printf 'v1\n' > app.txt && git add app.txt && git commit -q -m 'v1'   # first commit
cat .git/HEAD                                      # HEAD points at a branch, not a commit
cat .git/refs/heads/main                           # the branch file: one commit id
git branch feature                                 # create a branch: writes one more small file
cat .git/refs/heads/feature                        # same commit as main
git switch -q feature                              # move HEAD to feature
printf 'v2\n' > app.txt && git commit -q -am 'v2 on feature'   # commit on feature
git log --oneline --all                            # feature moved, main didn't
git switch -q --detach HEAD~1                      # point HEAD straight at a commit
cat .git/HEAD                                      # detached HEAD: a commit id, no branch
git switch -q main                                 # back on a branch
git rev-parse --abbrev-ref HEAD                    # which branch HEAD names
```

```text
ref: refs/heads/main
cd4e0f635a3d9da9a04109c17f4e83aa2c592a1e
cd4e0f635a3d9da9a04109c17f4e83aa2c592a1e
d9bd8f2 v2 on feature
cd4e0f6 v1
cd4e0f635a3d9da9a04109c17f4e83aa2c592a1e
main
```

- **Creating a branch is free:** Git writes 41 bytes. That's why branching per feature or bug is normal.
- **Detached HEAD** means HEAD holds a commit id directly. New commits there belong to no branch; create one (`git switch -c rescue`) before switching away, or find them later in the reflog.
- **`HEAD~1`** is the first parent of HEAD, `HEAD~2` its grandparent; **`HEAD^2`** is the second parent of a merge commit.
- **Tags** are refs that never move; annotated tags (`git tag -a v1.0 -m ...`) are objects with a message and tagger, and are what releases should use.
- **Remote-tracking branches** like `origin/main` are your local copy of where `main` was on the remote at your last `fetch`; they only move when you fetch or pull.

## 5. Merging: fast-forward and three-way
> **In one line:** if your branch is simply behind, a merge just moves the pointer (fast-forward); if both sides have new commits, Git finds the merge base (the newest common ancestor), combines both sets of changes against it, and records a merge commit with two parents.
>
> **Picture:** two people edit copies of the same document; to combine them you compare each copy with the original they both started from, not with each other.

```bash
# sandbox: a fast-forward, then a real three-way merge
git init -q -b main shop && cd shop                # a new repository
printf 'line 1\nline 2\nline 3\n' > app.txt && git add app.txt && git commit -q -m 'base'   # common starting point
git switch -q -c fix                               # a branch for a fix
printf 'line 1\nline 2 fixed\nline 3\n' > app.txt && git commit -q -am 'fix line 2'   # one commit on fix
git switch -q main && git merge fix | sed -n 1,2p # main hasn't moved: fast-forward, no merge commit
git log --oneline | cat                            # straight line, still 2 commits
git switch -q -c feature                           # now a feature branch
printf 'line 0\nline 1\nline 2 fixed\nline 3\n' > app.txt && git commit -q -am 'add line 0'   # feature changes the top
git switch -q main                                 # meanwhile on main
printf 'line 1\nline 2 fixed\nline 3\nline 4\n' > app.txt && git commit -q -am 'add line 4'   # main changes the bottom
echo "merge base: $(git merge-base main feature | cut -c1-7)"   # the newest common ancestor
git merge -q --no-edit feature                     # both sides moved: a three-way merge
git log --oneline --graph | cat                    # the merge commit has two parents
cat app.txt                                        # both changes are in
git cat-file -p HEAD | grep -c '^parent'           # two parent lines
```

```text
Updating 31fe54e..ee556ee
Fast-forward
ee556ee fix line 2
31fe54e base
merge base: ee556ee
Auto-merging app.txt
*   5d026f0 Merge branch 'feature'
|\  
| * db8514f add line 0
* | 05be301 add line 4
|/  
* ee556ee fix line 2
* 31fe54e base
line 0
line 1
line 2 fixed
line 3
line 4
2
```

| Situation | What `git merge feature` does | History looks like |
|---|---|---|
| main is an ancestor of feature | fast-forward: moves main to feature's tip | a straight line |
| both have new commits, no overlapping edits | three-way merge, new merge commit | a diamond |
| both changed the same lines | stops with a conflict (section 7) | a diamond, after you resolve |
| `--no-ff` | always creates a merge commit | keeps the feature visible as a group |
| `--squash` | stages all feature changes as one; you commit them | one new commit on main, no link to the branch |

Finding the merge base is a graph problem: walk back from both tips and find the newest commit both can reach. This program does it on a small history:

```java
import java.util.*;                                                             // maps, sets, queues

public class MergeBase {                                                        // newest common ancestor of two commits
    static final Map<String, List<String>> PARENTS = new HashMap<>();           // commit -> its parents
    static final Map<String, Integer> TIME = new HashMap<>();                   // commit -> commit time (bigger = newer)

    static void commit(String id, int time, String... parents) {                // add a commit to the graph
        PARENTS.put(id, List.of(parents)); TIME.put(id, time);                  // record it
    }                                                                           // end commit

    static Set<String> ancestors(String tip) {                                  // every commit reachable from tip, tip included
        Set<String> seen = new HashSet<>(); Deque<String> todo = new ArrayDeque<>(List.of(tip)); // breadth-first walk
        while (!todo.isEmpty()) { String c = todo.poll(); if (seen.add(c)) todo.addAll(PARENTS.get(c)); } // follow parents
        return seen;                                                            // all ancestors
    }                                                                           // end ancestors

    static String mergeBase(String a, String b) {                               // common ancestors, keep the newest
        Set<String> common = ancestors(a); common.retainAll(ancestors(b));      // reachable from both
        return common.stream().max(Comparator.comparing(TIME::get)).orElse("none"); // newest of them
    }                                                                           // end mergeBase

    public static void main(String[] args) {                                    // A-B on main, then C (feature) and D (main), merge M, then E (feature) and F (main)
        commit("A", 1); commit("B", 2, "A");                                    // shared history
        commit("C", 3, "B"); commit("D", 4, "B");                               // feature C, main D
        commit("M", 5, "D", "C");                                               // main merged feature
        commit("E", 6, "C"); commit("F", 7, "M");                               // more work on both
        System.out.println("base(D, C) = " + mergeBase("D", "C"));              // before the merge
        System.out.println("base(F, E) = " + mergeBase("F", "E"));              // after the merge: C, not B
        System.out.println("base(F, C) = " + mergeBase("F", "C"));              // C is already in F: fast-forward impossible, merge is a no-op
    }                                                                           // end main
}                                                                               // end class
```

```text
base(D, C) = B
base(F, E) = C
base(F, C) = C
```

**Dry run: `mergeBase("F", "E")`**

| Step | Set |
|---|---|
| ancestors(F) | F, M, D, C, B, A |
| ancestors(E) | E, C, B, A |
| common | C, B, A |
| newest by time | **C** (time 3) |

After main merged the feature once, the next merge only needs to combine changes made since C. That's why merging regularly keeps each merge small. (Real Git compares the graph, not timestamps; with a messy history there can even be several merge bases. Times keep this demo short.)

## 6. Rebasing: replaying your commits
> **In one line:** `git rebase main` takes the commits on your branch that main doesn't have, and replays them one by one on top of main's tip, creating new commits with new ids; the history becomes a straight line, but you've rewritten it.
>
> **Picture:** instead of stapling your chapter onto the book with a note "merged here", you retype your chapter on fresh pages after the latest chapter.

```bash
# sandbox: rebase rewrites commit ids
git init -q -b main shop && cd shop                # a new repository
printf 'a\n' > a.txt && git add a.txt && git commit -q -m 'base'   # shared base
git switch -q -c feature                           # start a feature
printf 'f1\n' > f1.txt && git add f1.txt && git commit -q -m 'feature 1'   # first feature commit
printf 'f2\n' > f2.txt && git add f2.txt && git commit -q -m 'feature 2'   # second feature commit
echo "before: $(git log --format=%h -2 | tr '\n' ' ')"   # ids of the two feature commits
git switch -q main                                 # main moves on
printf 'm\n' > m.txt && git add m.txt && git commit -q -m 'main work'   # a commit on main
git switch -q feature                              # back to the feature
GIT_COMMITTER_DATE='2026-01-01T11:00:00Z' git rebase -q main   # replay feature 1 and 2 on top of main (later committer time)
echo "after:  $(git log --format=%h -2 | tr '\n' ' ')"   # same changes, new ids
git log --oneline --graph --all | cat              # a straight line, no merge commit
git log -1 --format='author %ad / committer %cd' --date=format:%H:%M   # the author time is kept, the committer time is new
```

```text
before: 042f4e1 fe99f42 
after:  97ccb2a 66d53bf 
* 97ccb2a feature 2
* 66d53bf feature 1
* 89b6203 main work
* c5f30b7 base
author 10:00 / committer 11:00
```

| | Merge | Rebase |
|---|---|---|
| History | true: shows when branches joined | linear: looks as if you worked on the latest main |
| Commit ids | unchanged | **new ids** for every replayed commit |
| Conflicts | resolved once, in the merge commit | may be resolved once per replayed commit |
| Safe on shared branches? | yes | **no**: others still have the old commits |
| Good for | integrating finished work, release branches | cleaning up your own branch before a pull request |

- **The golden rule:** never rebase commits that other people already have (a pushed, shared branch). They'd have the old commits, you'd have new ones with the same changes, and the next merge duplicates everything.
- **After rebasing your own pushed branch** you must force-push; use `git push --force-with-lease`, which refuses if someone else pushed in the meantime.
- **Interactive rebase** (`git rebase -i main`) lets you reorder, squash, reword or drop your commits before review. Not run here because it opens an editor.
- **`git pull --rebase`** replays your unpushed local commits on top of what you fetched instead of creating a merge commit.

## 7. Conflicts: when both sides changed the same lines
> **In one line:** a conflict happens when, compared with the merge base, both sides changed the same lines differently; Git writes both versions into the file between markers, and you decide the final text, `git add` it and commit.
>
> **Picture:** two editors changed the same sentence in different ways; the publisher puts both versions on the page and asks the author to choose.

```bash
# sandbox: create a conflict, see the markers, resolve it
git init -q -b main shop && cd shop                # a new repository
printf 'timeout=30\nretries=3\n' > app.conf && git add app.conf && git commit -q -m 'base'   # base config
git switch -q -c feature                           # feature branch
printf 'timeout=60\nretries=3\n' > app.conf && git commit -q -am 'longer timeout'   # feature changes line 1
git switch -q main                                 # main
printf 'timeout=10\nretries=3\n' > app.conf && git commit -q -am 'shorter timeout'   # main changes line 1 differently
git merge feature > merge.out 2>&1 || true         # the merge stops
grep CONFLICT merge.out                            # what Git reports
git status --short                                 # UU = unmerged, changed on both sides
cat app.conf                                       # both versions with markers
printf 'timeout=45\nretries=3\n' > app.conf        # your decision: a value both teams agree on
git add app.conf && git commit -q --no-edit        # mark resolved and finish the merge
git log --oneline --graph | cat                    # the merge commit is there
```

```text
CONFLICT (content): Merge conflict in app.conf
UU app.conf
?? merge.out
<<<<<<< HEAD
timeout=10
=======
timeout=60
>>>>>>> feature
retries=3
*   f9402b2 Merge branch 'feature'
|\  
| * 8399dd6 longer timeout
* | cd490aa shorter timeout
|/  
* 7d5965c base
```

| Marker | Meaning |
|---|---|
| `<<<<<<< HEAD` | start of your side (the branch you're on) |
| `=======` | divider |
| `>>>>>>> feature` | end of their side (the branch you're merging in) |

- **Line 2 (`retries=3`) didn't conflict:** only lines both sides changed do. Changes on different lines merge automatically.
- **Abort** with `git merge --abort` to go back to before the merge.
- **`git diff`** during a conflict shows both sides; `git config merge.conflictStyle diff3` also shows the base version between `|||||||` markers, which makes the right answer much easier to see.
- **A clean merge isn't always correct:** if one branch renames a method and the other adds a call to the old name, Git merges without conflict but the build breaks. That's why CI builds the merge result (Day 8).

This program is the core of a three-way merge, line by line, for files that keep the same number of lines:

```java
import java.util.*;                                                             // lists

public class ThreeWayLines {                                                    // merge line i using base, ours, theirs
    static List<String> merge(List<String> base, List<String> ours, List<String> theirs) { // same length for simplicity
        List<String> out = new ArrayList<>();                                   // merged file
        for (int i = 0; i < base.size(); i++) {                                 // each line
            String b = base.get(i), o = ours.get(i), t = theirs.get(i);         // the three versions
            if (o.equals(t)) out.add(o);                                        // both same (changed alike or untouched)
            else if (o.equals(b)) out.add(t);                                   // only theirs changed: take theirs
            else if (t.equals(b)) out.add(o);                                   // only ours changed: take ours
            else out.add("<<<<<<< ours: " + o + " ======= theirs: " + t + " >>>>>>>"); // both changed differently
        }                                                                       // end lines
        return out;                                                             // result
    }                                                                           // end merge

    public static void main(String[] args) {                                    // a small config file
        List<String> base = List.of("timeout=30", "retries=3", "pool=10", "log=INFO"); // merge base
        List<String> ours = List.of("timeout=10", "retries=3", "pool=20", "log=INFO"); // main
        List<String> theirs = List.of("timeout=60", "retries=5", "pool=20", "log=INFO"); // feature
        merge(base, ours, theirs).forEach(System.out::println);                 // print the merged file
    }                                                                           // end main
}                                                                               // end class
```

```text
<<<<<<< ours: timeout=10 ======= theirs: timeout=60 >>>>>>>
retries=5
pool=20
log=INFO
```

**Dry run**

| Line | Base | Ours | Theirs | Rule | Result |
|---|---|---|---|---|---|
| 1 | timeout=30 | timeout=10 | timeout=60 | both changed differently | conflict |
| 2 | retries=3 | retries=3 | retries=5 | only theirs changed | retries=5 |
| 3 | pool=10 | pool=20 | pool=20 | both changed the same way | pool=20 |
| 4 | log=INFO | log=INFO | log=INFO | nobody changed it | log=INFO |

Real Git first lines up insertions and deletions with a diff algorithm, then applies the same four rules to each changed region ("hunk").

## 8. Undoing things
> **In one line:** `restore` throws away uncommitted edits, `reset` moves the branch back (`--soft` keeps changes staged, `--mixed` keeps them unstaged, `--hard` deletes them), `revert` adds a new commit that undoes an old one, and the reflog remembers where HEAD has been, so lost commits can almost always be found.
>
> **Picture:** an editor's toolbox: an eraser (restore), a time machine for your own desk (reset), a published correction notice (revert), and a diary of every page you visited (reflog).

| Goal | Command | Safe on pushed commits? |
|---|---|---|
| Discard edits to a file | `git restore app.txt` | yes (nothing committed changes) |
| Unstage a file | `git restore --staged app.txt` | yes |
| Fix the last commit's message or add a forgotten file | `git commit --amend` | no: new commit id |
| Undo the last commit, keep its changes staged | `git reset --soft HEAD~1` | no |
| Undo the last commit, keep changes as edits | `git reset HEAD~1` (mixed) | no |
| Throw away the last commit and its changes | `git reset --hard HEAD~1` | no, and edits are lost |
| Undo a pushed commit | `git revert <id>` | **yes**: adds a new commit |
| Find a "lost" commit | `git reflog`, then `git switch -c rescue <id>` | yes |

```bash
# sandbox: reset, revert and the reflog
git init -q -b main shop && cd shop                # a new repository
for v in 1 2 3; do printf "v$v\n" > app.txt; git add app.txt; git commit -q -m "v$v"; done   # three commits
git reset -q --soft HEAD~1                         # undo v3, keep its change staged
git status --short                                 # M in the first column = staged
git log --oneline | cat                            # v3 is gone from the branch
git commit -q -m 'v3 again'                        # commit it again (a new id)
git reset -q --hard HEAD~1                         # now really throw it away
cat app.txt                                        # back to v2 content
git reflog --format='%gs' | sed -n 1,4p           # the reflog still knows every move (newest first)
git switch -q -c rescue 'HEAD@{1}'                 # bring back the commit before the hard reset
cat app.txt                                        # v3 is back on the rescue branch
git switch -q main && git revert --no-edit HEAD > /dev/null   # undo v2 publicly with a new commit
git log --oneline | cat                            # history kept, plus the revert
cat app.txt                                        # content back to v1
```

```text
M  app.txt
cb026e7 v2
cd4e0f6 v1
v2
reset: moving to HEAD~1
commit: v3 again
reset: moving to HEAD~1
commit: v3
v3
0cf6d96 Revert "v2"
cb026e7 v2
cd4e0f6 v1
v1
```

- **The reflog is local and expires** (unreachable entries after 30 days by default, reachable ones after 90). It isn't pushed.
- **`reset --hard` also wipes uncommitted edits** in tracked files; those were never committed, so the reflog can't bring them back. Run `git stash` first if unsure.
- **Revert a merge** with `git revert -m 1 <merge-id>` (keep parent 1, usually main).

## 9. Team workflows
> **In one line:** trunk-based development (short branches merged into main daily, features hidden behind flags) suits teams that deploy often; GitHub flow (a branch and a pull request per change) is the common default; GitFlow (develop, release and hotfix branches) suits software released in versions.
>
> **Picture:** three ways to run a kitchen: one shared counter where every dish goes out fast (trunk), each cook plating on a side table before the head chef checks (pull requests), or a separate kitchen for each banquet (release branches).

| Workflow | Branches | Fits | Watch out for |
|---|---|---|---|
| Trunk-based | main + branches living hours to a day or two | continuous deployment, strong CI, feature flags | needs good tests and flags for unfinished work |
| GitHub flow | main + one branch per change, merged by pull request after review and CI | most web services | long-lived branches drift and conflict |
| GitFlow | main, develop, feature/*, release/*, hotfix/* | versioned products, several supported versions | slow, complex, many merges |

**Rules that make any workflow work:**
- **Protect main:** no direct pushes; merges only through pull requests with passing CI and a review.
- **Small pull requests:** under about 400 changed lines get real reviews; huge ones get rubber-stamped.
- **Merge often:** the longer a branch lives, the bigger and riskier its merge.
- **Pick one merge style per repository:** merge commits (true history), squash merges (one commit per pull request, tidy main) or rebase merges (linear, keeps each commit).
- **Write useful messages:** a short summary line (about 50 characters), a blank line, then why the change was made. Conventions like `feat:`/`fix:` (Conventional Commits) can drive changelogs and version numbers.
- **Never commit secrets.** Removing them later needs a history rewrite and the secret must be rotated anyway; use `.gitignore` and secret scanning (Day 8, Day 13).

## 10. Power tools: stash, cherry-pick and bisect
> **In one line:** `stash` shelves uncommitted work, `cherry-pick` copies one commit onto another branch, and `bisect` finds the commit that broke something by binary search, automatically if you give it a test script.
>
> **Picture:** a drawer for half-finished work, a photocopier for one page, and a "higher or lower" game that finds the bad page in a few guesses.

```bash
# sandbox: git bisect finds the commit that broke a check, in a few steps
git init -q -b main shop && cd shop                # a new repository
for v in 1 2 3 4 5 6 7 8; do t=$((v < 6 ? 30 : 0)); printf "version=$v\ntimeout=$t\n" > app.conf; git add app.conf; git commit -q -m "change $v"; done   # change 6 sets timeout to 0 (the bug)
printf '#!/bin/sh\n! grep -q "timeout=0" app.conf\n' > check.sh && chmod +x check.sh   # exit 0 = good, 1 = bad (kept outside Git)
git bisect start HEAD HEAD~7 > /dev/null           # bad = newest, good = the first commit
git bisect run ./check.sh | grep -E 'is the first bad commit|^    change'   # Git tests the middle commits for us
git bisect log | grep -c '^git bisect \(good\|bad\)'   # commits Git had to test: changes 4, 6 and 5
git bisect reset > /dev/null 2>&1                  # back to where we started
```

```text
6b701fe43a290335ad965e347c2ba9e45706c8de is the first bad commit
    change 6
3
```

With 8 commits, Git needs about log₂(8) = 3 tests; with 1,000 commits about 10. The script must exit 0 for good, 1–127 (except 125) for bad, and 125 to skip a commit that can't be tested.

```bash
# not run: stash and cherry-pick need a real project; shown with their usual use
git stash push -m 'half-done search'               # shelve uncommitted edits, working tree is clean again
git switch hotfix                                  # go and fix something urgent
git stash pop                                      # later: bring the shelved edits back
git cherry-pick 4f2a9c1                            # copy one commit (say a fix made on main) onto the release branch
git cherry-pick -x 4f2a9c1                         # -x adds "(cherry picked from commit ...)" to the message
```

- **Cherry-pick creates a new commit** with the same change and a new id; if the branches are merged later, Git usually notices the change is already there.
- **Stashes are local** and easy to forget; `git stash list` shows them. Prefer a small "WIP" commit on a branch for anything you'll leave overnight.

## 11. Common mistakes
> **In one line:** most Git pain comes from rewriting shared history, long-lived branches, huge commits, and secrets or build output committed by accident.
>
> **Picture:** the usual kitchen accidents: tidying a shared shelf while someone is reaching for it.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Rebasing or amending pushed shared commits | teammates get duplicate commits and confusing merges | rebase only your own unshared branch; revert on shared ones |
| `git push --force` | silently deletes commits others pushed | `--force-with-lease`, and only on your own branch |
| Branches living for weeks | huge conflicts, late surprises | merge main into your branch often, or keep branches short |
| One giant commit "lots of fixes" | impossible to review, revert or bisect | small commits, each one building and doing one thing |
| Committing `target/`, `.idea/`, `.env` | noisy diffs, leaked secrets | a `.gitignore` from day one; secret scanning |
| `git reset --hard` with uncommitted work | edits gone for good | `git stash` first, or commit to a branch |
| Resolving a conflict by keeping "mine" blindly | the other change silently disappears | read both sides (diff3 style), run the tests |
| Assuming a clean merge compiles | semantic conflicts break the build | CI builds and tests the merge result |
| Committing on a detached HEAD and switching away | commits seem lost | `git switch -c name` first; the reflog can rescue them |
| Huge binary files in Git | the repository grows forever | an artifact store, or Git LFS for assets |

## 12. Every-corner checklist
> **In one line:** ten questions before you call a repository or a workflow healthy.
>
> **Picture:** the safety card in the seat pocket.

1. Is main protected (no direct pushes, required review and CI)?
2. Does `.gitignore` cover build output, IDE files and local env files?
3. Is there secret scanning, and a plan to rotate a leaked secret (not just delete it)?
4. Is the merge style (merge, squash, rebase) agreed for the repository?
5. Are branches short-lived, with main merged in regularly?
6. Do commits build on their own (so bisect and revert work)?
7. Are releases tagged with annotated tags?
8. Do people use `--force-with-lease` instead of `--force`?
9. Is `merge.conflictStyle diff3` (or `zdiff3`) set, so conflicts show the base?
10. Do people know the reflog exists before they panic?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **What are blobs, trees and commits?** A blob is a file's content, a tree is a folder (names, modes, ids), a commit is a snapshot pointing at a root tree and its parents with author, committer and message; all are stored by the SHA-1 of their content.
2. **What is a branch, physically?** A small file under `.git/refs/heads` holding one commit id; committing moves it.
3. **What is HEAD?** The current position; normally it names a branch, and "detached" means it holds a commit id directly.
4. **Fast-forward vs three-way merge?** Fast-forward just moves the branch pointer when there's nothing new on your side; a three-way merge combines both sides' changes against the merge base and creates a commit with two parents.
5. **Merge vs rebase?** Merge keeps true history and doesn't change ids; rebase replays your commits on a new base with new ids, giving a linear history; never rebase shared commits.
6. **How does a conflict happen?** Both sides changed the same lines differently compared with the merge base; Git marks both versions and you resolve, add and commit.
7. **How do you undo a commit that's already pushed?** `git revert <id>`, which adds a new commit; don't reset shared history.
8. **reset --soft vs --mixed vs --hard?** All move the branch; soft keeps changes staged, mixed keeps them as unstaged edits, hard discards them.
9. **You lost commits after a bad reset. What now?** `git reflog` shows where HEAD was; create a branch at the right entry.
10. **How would you find which commit introduced a bug?** `git bisect` with a good and a bad commit, ideally `git bisect run <test script>`; it takes about log₂(N) tests.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **You pushed an API key to a public repository.** Rotate the key immediately (assume it's stolen); then remove it from history if needed with a history-rewrite tool, tell the team to re-clone, and add secret scanning so it can't happen again.
2. **A teammate force-pushed and your commits disappeared from the remote.** Your local branch or reflog still has them: push them back to a branch, then agree on protected branches and `--force-with-lease`.
3. **Your feature branch is 3 weeks old and the merge has 40 conflicts.** Merge main into it in steps (or rebase if it's only yours), resolve with diff3, run tests; next time keep branches short and merge main weekly.
4. **A release branch needs one fix that's already on main.** `git cherry-pick -x <fix id>` onto the release branch, run CI, tag a patch release.
5. **Production broke after a deploy of 25 commits.** Revert the merge (or roll back the deploy) first; then `git bisect run` with a failing test to find the commit.
6. **`git pull` keeps creating "Merge branch 'main' of ..." commits.** Use `git pull --rebase` (or set `pull.rebase=true`) for your unpushed local commits.
7. **You committed on a detached HEAD and then switched branches.** `git reflog` to find the commit, `git switch -c rescue <id>`.
8. **The merge was clean but the build fails.** A semantic conflict: one side renamed or changed something the other side uses. Fix on main; make CI build the merge result before merging.
9. **The repository is 4 GB because someone committed build artifacts.** Remove them, add `.gitignore`, and if size matters rewrite history (coordinated with everyone); store artifacts in an artifact repository (Day 8).
10. **Two people resolve the same conflict differently in parallel PRs.** Agree on the intended behaviour, merge one, rebase or merge the other on top, and add a test that pins the behaviour.
11. **You need to undo a merge on main that's already pushed.** `git revert -m 1 <merge id>`; remember that re-merging the same branch later needs reverting the revert.
12. **Code review is slow because PRs have 2,000 changed lines.** Split work into small PRs behind a feature flag; stack PRs if needed.
13. **Someone amended a commit that was already pushed, and now everyone's history diverges.** The amended commit has a new id. If nobody built on it yet, the author force-pushes with lease and others reset to the remote; otherwise revert instead of rewriting.
14. **You want to see who changed a line and why.** `git blame -L 40,60 File.java`, then `git show <id>` for the full commit and its message; `git log -S 'text'` finds when a string appeared or disappeared.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs and sandbox sessions above.
>
> **Picture:** practice scales before playing a piece.

1. In `BlobId`, hash `hello` without the newline. Predict whether the id shares anything with `ce0136…` (it won't), then run it.
2. In `TreeAndCommit`, change the commit message to `First commit!` and predict which of the five ids change.
3. In `MergeBase`, add a commit G on feature with parent E and a merge N on main with parents F and G. What's `mergeBase("N", "G")`?
4. In `ThreeWayLines`, make `ours` and `theirs` both change line 4 to `log=DEBUG`. What happens and why?
5. In the bisect sandbox, make change 3 the bug. How many tests does Git need now?
6. Then do the [Day 2 practice set](day-02-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Objects: blob (content), tree (folder), commit (snapshot + parents + author + message); id = SHA-1 of `type size\0content`.
- Same content → same id; one changed byte changes every id above it.
- A branch is a file with a commit id; HEAD names the current branch (or a commit, when detached).
- Fast-forward moves a pointer; a three-way merge uses the merge base and makes a two-parent commit.
- Rebase replays commits with new ids: linear history, but never on shared commits; push with `--force-with-lease`.
- Conflicts = both sides changed the same lines; resolve, `git add`, commit; diff3 shows the base.
- restore (edits), reset soft/mixed/hard (move the branch), revert (new undo commit), reflog (find anything).
- Workflows: trunk-based, GitHub flow, GitFlow; protect main, small PRs, merge often.
- stash shelves, cherry-pick copies one commit, bisect finds a bad commit in about log₂(N) tests.
- Never commit secrets or build output; a leaked secret must be rotated.

---

**Next:** [Day 2 practice set](day-02-practice-problems.md), then [Day 3: Networking for developers](day-03-networking-for-developers.md).
