# Dev Essentials Day 9: Git in Daily Use (the commit graph, branching, merge vs rebase, conflicts, cherry-pick, revert, reset, reflog, stash, fixups, bisect, tags, and PR habits)

**Goal:**
- Understand Git's model well enough to never fear it: **snapshots**, **commits in a graph**, **branches as movable labels**, **HEAD**, and the three places a file lives (**working tree, index, repository**).
- Do the daily moves confidently: branch, commit well, keep up with main, **merge or rebase**, resolve **conflicts**, **cherry-pick** a fix, **revert** a bad commit, **reset** safely, recover with **reflog**, **stash**, squash with **fixups**, find a bug with **bisect**, and tag releases.
- Know team habits: commit messages, small PRs, `--force-with-lease`, branching strategies (trunk-based, GitHub flow, GitFlow), protected branches.
- Ready for: "Merge vs rebase?", "How do you resolve a conflict?", "How do you undo a pushed commit?", "reset vs revert?", "I lost my commit, can you get it back?", "What is a fast-forward?", "What does cherry-pick do?", "How would you find which commit broke the build?", "What is your branching strategy?".

**How this relates to the others:** [Day 4](day-04-ci-cd-pipelines-github-actions-and-jenkins.md) used tags and `git describe` for versions; [Day 8](day-08-working-effectively-with-ai-coding-tools.md) used worktrees to isolate agents and showed how diffs are applied; [Day 22](INDEX.md) covers code review itself.

**How this was verified, honestly:**
- **Everything in Sections 2–9 was run with real git 2.47.3 on the box** (9 Dec 2026, IST) by `gitlab.sh`, in a throwaway repository under `/tmp` that is deleted at the end. Fixed author names and dates make the commit IDs repeatable: 6 runs gave the same output (md5 `03878ff3` of what the script prints). The pasted output is a 7th run. Hosting features (GitHub/GitLab/Bitbucket pull requests, protected branches, merge buttons) are **from memory, not run on the box**.
- `GitDag` is one Java file with no libraries that models the commit graph: **merge-base --all**, `A..B` counts, ahead/behind and is-ancestor. Same output on 6 runs (md5 `3429810a`); the pasted output is a 7th run.
- **Independent checks:** `xcheck.py` makes 3,000 random commit graphs (1–12 commits, merges with 2–3 parents, sometimes a second root, a quarter starting from a criss-cross) and asks a pair of commits each. Python with plain sets: **0 of 3,000 differ**. **Real git** (the first 400 graphs built with `git commit-tree`; `merge-base --all`, `rev-list --count`, `merge-base --is-ancestor`): **0 of 400 differ**, including 6 criss-cross cases with two merge bases and 24 with none. A test of the test spoils 20 answers and the check detects exactly **20**.
- **What I changed after a run, disclosed:**
  - The first `gitlab.sh` run used `git bisect start -q`, which git rejects (`'-q' is not a valid commit`), so section 9 printed errors; I removed the flag and print the bisect result from its log instead.
  - The first `xcheck.py` run had **0** criss-cross cases among the 400 git graphs, so it never tested two merge bases; I made a quarter of the graphs start from a criss-cross. Both runs had 0 differences.

---

## 1. Words you need today
> **In one line:** Git stores **snapshots** of your project as **commits** that point to their parents, forming a graph; a **branch** is just a label on one commit that moves forward when you commit.
>
> **Picture:** a family tree of photographs of your project: each photo knows its parent photo(s); branch names are sticky notes on some photos; HEAD is the "you are here" sticker.

- **Repository (repo):** the `.git` folder with all history. **Working tree:** the files you edit. **Index (staging area):** the next commit being prepared (`git add` puts changes there).
- **Commit:** a snapshot of the whole project plus author, date, message and **parent(s)**; identified by a **hash** (SHA-1, 40 hex characters; the short form is the first 7+). **Root commit:** no parent. **Merge commit:** 2+ parents.
- **Branch:** a movable name for a commit (`main`, `feature/DMS-101`). **HEAD:** the commit/branch you are on. **Detached HEAD:** HEAD points to a commit, not a branch (new commits there belong to no branch).
- **Remote:** another copy of the repo (`origin`). **Remote-tracking branch:** your last-known view of it (`origin/main`). **Upstream:** the remote branch your branch pushes/pulls by default.
- **Fast-forward:** moving a branch label forward along existing commits, no new commit. **Merge base:** the best common ancestor of two commits. **Ahead/behind:** commits you have that the other doesn't, and the reverse.
- **Merge:** join two histories with a merge commit. **Rebase:** replay your commits on top of another commit, creating new commits. **Squash:** combine commits into one. **Cherry-pick:** copy one commit's change onto another branch. **Revert:** a new commit that undoes an old one.
- **Conflict:** both sides changed the same lines (or one changed and one deleted); Git stops for you to decide. **Conflict markers:** `<<<<<<<`, `=======`, `>>>>>>>`.
- **Reflog:** a local log of where HEAD and each branch pointed, kept about 90 days (from memory: 90 for reachable entries, 30 for unreachable by default); your undo history.
- **Stash:** a shelf for uncommitted changes. **Tag:** a fixed name for a commit (`v1.4.0`); **annotated** tags carry a message and author. **Bisect:** binary search through history for the commit that introduced a bug.

## 2. The model: snapshots, a graph and labels
> **In one line:** a commit is a small text object pointing to a tree of files and to its parents; branches and tags are names pointing to commits; almost every command just moves names or creates commits.
>
> **Picture:** a railway map: stations are commits, tracks lead back to earlier stations, branch names are trains parked at stations; committing drives your train one station further.

**What a commit really is** (real output, section 10 of the script): `git cat-file -p HEAD` shows `tree <hash>`, `parent <hash>`, `author …`, `committer …`, a blank line and the message. The tree lists files (`100644 blob <hash> Fee.java`). Each object's ID is the hash of its content, so changing anything (even the date) gives a new ID; that is why a **rebase creates new commits**.
- **Objects:** blob (file content), tree (a folder listing), commit, annotated tag. Stored compressed in `.git/objects`, later packed with deltas (`git gc`); `count-objects -v` showed 84 loose objects in the demo.
- **Snapshots, not diffs:** each commit has the full tree; identical files share the same blob, so it is cheap. Diffs are computed when you ask.
- **The three places:** working tree → `git add` → index → `git commit` → repository. `git status` compares all three; `git diff` = working tree vs index; `git diff --staged` = index vs HEAD.

## 3. Branching and staying up to date
> **In one line:** create a short-lived branch per task, commit small logical steps, and bring in main's changes regularly by merge or rebase.
>
> **Picture:** borrowing a copy of the master drawing to work on your room; every day you check what others changed on the master so your copy doesn't drift.

**Daily flow (all real commands):**
1. `git switch main && git pull --rebase` (or `git fetch` then decide).
2. `git switch -c feature/DMS-101-free-days`.
3. Edit; `git add -p` (choose hunks; review as you stage); `git commit` with a good message.
4. `git fetch && git rebase origin/main` (or `git merge origin/main`) to stay current.
5. `git push -u origin feature/DMS-101-free-days`; open a PR; address review with more commits or fixups (Section 7).
6. After merge: `git switch main && git pull && git branch -d feature/DMS-101-free-days`.

**Section 1 of the script (real):** the feature branch has two commits; main got "Add rounding mode"; `git log --oneline --graph --all` draws the fork. The **merge base** is "Initial fee config".

**Commit messages that help reviewers and future you:**
- Subject ≤ ~50 characters, imperative ("Allow 5 free days", not "Allowed"/"Allowing"), with the ticket key (`DMS-101: …`) or a Conventional Commits type (`feat: …`, `fix: …`, Day 4).
- A blank line, then a body (wrapped ~72) saying **why**, not just what; link the ticket.
- One logical change per commit; never "misc fixes" mixing a refactor and a feature.

**`git switch`/`git restore` vs `git checkout`:** `checkout` does both "move to a branch" and "overwrite files"; the newer `switch` (branches) and `restore` (files) split them so you don't destroy work by accident (`git restore file` discards changes in the working tree; `git restore --staged file` unstages).

## 4. Merge vs rebase
> **In one line:** merge records that two lines of work joined (true history, a merge commit); rebase rewrites your commits on top of the other branch (straight history, new commit IDs); never rebase commits others have already built on.
>
> **Picture:** merge = two roads joining at a roundabout you can see on the map; rebase = repainting your road so it seems to have started after the other road ended.

**Real output, Section 2 of the script:**
- **Merge:** `Merge branch 'main' into try-merge` with two parents; the original DMS-101 commit IDs are kept; the graph shows the diamond.
- **Rebase:** the two DMS-101 commits get **new IDs** and sit on top of "Add rounding mode"; history is a straight line. The old commits still exist (reflog) until garbage-collected.

| | Merge | Rebase |
|---|---|---|
| History | True shape, merge commits | Linear, easier `log`/`bisect` |
| Commit IDs | Unchanged | New for every replayed commit |
| Conflicts | Resolved once, in the merge | Possibly once per replayed commit |
| Safe on shared branches | Yes | **No** (others have the old IDs) |
| Typical use | Merging a PR into main; long-lived branches | Updating your own feature branch; cleaning before the PR |

- **Fast-forward:** if main has nothing new, merging the feature just moves the label (`--ff-only` insists on that; `--no-ff` forces a merge commit to keep the feature visible).
- **Squash merge** (the PR button): all feature commits become one commit on main; tidy, but the branch's history is gone from main (and `git branch -d` won't know it was merged).
- **After a rebase of a pushed branch**, you must force-push: use `git push --force-with-lease`, which refuses if the remote moved since you last fetched (plain `--force` can delete a colleague's push).
- **`git pull` = fetch + merge** by default; `git pull --rebase` (or `pull.rebase=true`) = fetch + rebase, which avoids "Merge branch 'main' of …" noise in your branch.

**Merge base, inside (the lab):** Git finds the **best common ancestors**: commits reachable from both tips that are not ancestors of another common ancestor. The lab computes ancestor sets with a depth-first walk and keeps the non-dominated common ones; real git does a smarter walk ordered by commit date and **generation numbers** from the commit-graph file (from memory), but must agree on the answer, and did on 400 random graphs.
- **Criss-cross merges** (two branches merged into each other both ways) can have **two** best bases (lab: `mb=1,2`); Git's default `ort` strategy merges the bases into a virtual one first (from memory).
- **Unrelated histories** have no base; `git merge` refuses unless `--allow-unrelated-histories`.
- **Ahead/behind:** `git rev-list --count main..feature` (ahead) and `feature..main` (behind); the lab's everyday case is 2 ahead, 1 behind.

## 5. Conflicts, step by step
> **In one line:** a conflict means both sides changed the same lines since the merge base; Git writes both versions into the file with markers, and you decide, test, `git add` and continue.
>
> **Picture:** two editors changed the same sentence in a shared document; the software highlights both versions and waits for a human.

**Real output, Section 3:** main changed `rate=10` to `rate=12`; the branch changed it to `rate=11`. `git merge main` prints `CONFLICT (content): Merge conflict in fee.properties`; `git status --short` shows `UU`; the file contains:
```text
<<<<<<< HEAD
rate=11
=======
rate=12
>>>>>>> main
```
**Steps:**
1. `git status` to list conflicted files (`UU` = both modified; `AA` both added; `DU`/`UD` deleted by one side).
2. Open each file; understand **both** intents (read the commits: `git log -p --merge`); write the correct result, which may be neither side (here the business decided on 12).
3. Remove all markers; build and run tests.
4. `git add <file>`, then `git commit` (merge) or `git rebase --continue` (rebase) or `git cherry-pick --continue`.
5. Lost? `git merge --abort` / `git rebase --abort` returns to before.

**Tips and gotchas:**
- `git config merge.conflictStyle zdiff3` (or `diff3`) also shows the **base** version between the markers, which tells you what each side changed.
- **During a rebase "ours" and "theirs" swap:** "ours" is the branch you are rebasing onto (main), "theirs" is your commit being replayed. `git checkout --ours/--theirs file` takes one side entirely.
- `git rerere` ("reuse recorded resolution") remembers how you solved a conflict and reapplies it when it recurs (long-running branches, repeated rebases).
- Binary files and lock files (`package-lock.json`) can't be merged line by line: regenerate them.
- Prevent conflicts: small PRs, merge often, don't reformat whole files in feature branches, agree on formatters.

## 6. Undoing things: revert, reset, restore, reflog, cherry-pick
> **In one line:** on shared history, undo by adding a commit (`revert`); on your own unpushed history, you may move labels (`reset`); and almost nothing committed is ever lost, thanks to the reflog.
>
> **Picture:** in a shared accounts book you never tear out a page, you add a correcting entry (revert); in your private notebook you may rip pages out (reset), and the bin (reflog) keeps them for a while.

**revert (real, Section 4):** "Oops: wrong rate" set `rate=99`; `git revert --no-edit HEAD` made `Revert "Oops: wrong rate"` and `rate=12` is back. History keeps both: safe after a push. Reverting a **merge** needs `-m 1` (which parent is the mainline), and re-merging that branch later needs a revert of the revert (from memory).

**cherry-pick (real, Section 4):** "Fix NPE in Fee" from main was copied to `release/1.4` with `-x`, which adds `(cherry picked from commit …)` to the message; the copy has a **new ID**. Use it for hotfixes on release branches; don't use it to move whole features (duplicates and conflicts later).

**reset (real, Section 5):** all three move the current branch label; they differ in what else they reset.

| Command | Branch label | Index (staging) | Working tree | Typical use |
|---|---|---|---|---|
| `git reset --soft X` | → X | kept | kept | Squash my last commits into one (they stay staged) |
| `git reset --mixed X` (default) | → X | reset to X | kept | Unstage / redo the commits but keep the edits |
| `git reset --hard X` | → X | reset to X | **reset to X** | Throw away local commits and edits (dangerous) |

- Script output: after `--soft HEAD~2`, `M ` (staged); after `--mixed HEAD~1`, ` M` (unstaged); after `--hard`, clean: the edit is gone from the files.
- `reset --hard` deletes **uncommitted** changes for good (they were never in a commit, so no reflog). Commit or stash first.

**reflog (real, Section 6):** after the hard reset, `git reflog` lists `HEAD@{1} … commit: One clean commit again`; `git branch rescued <id>` gets it back. Works for bad rebases too (`git reset --hard ORIG_HEAD` or a reflog entry). The reflog is **local** only.

**restore:** `git restore file` (discard working changes), `git restore --staged file` (unstage), `git restore --source=HEAD~3 file` (an old version of one file).

## 7. Stash, fixups and interactive rebase
> **In one line:** stash shelves unfinished work; fixup commits plus `rebase -i --autosquash` turn review fixes into a clean history before merging.
>
> **Picture:** stash = putting your half-built Lego model in a box to clear the table; autosquash = before handing in the essay, folding each "correction" sticky note into the page it corrects.

**stash (real, Section 7):** `git stash push -m "half-done draft"` cleans the working tree; `stash list` shows it; `stash pop` brings it back (and removes it; `stash apply` keeps it). Untracked files need `-u`. Stashes are easy to forget: prefer a WIP commit on a branch for anything longer than an hour.

**fixups (real, Section 8):** a review comment on "DMS-103: cap free days at 30" → `git commit --fixup=<that commit>` creates `fixup! DMS-103: cap free days at 30`. Before merge, `git rebase -i --autosquash main` moves it under its target and melts it in: three commits became two (the script runs the editor step automatically with `GIT_SEQUENCE_EDITOR=true`).
- `rebase -i` also lets you **reword**, **edit**, **drop**, **reorder** and **squash** commits. Only on your own branch, before or during review (then `--force-with-lease`).
- Teams using **squash merge** don't need this; teams using rebase-merge or merge commits benefit from clean commits.

## 8. Finding bugs in history: bisect, log -S, blame
> **In one line:** `git bisect` binary-searches the history for the first bad commit, and `bisect run` does it automatically with any script that exits 0 for good and non-zero for bad.
>
> **Picture:** finding which of 1,000 dominoes was placed wrong by checking the middle one, then the middle of the half that's wrong, and so on: 10 checks, not 1,000.

**Real output, Section 9:** 8 commits after a known-good main, one of which added `BUG`; `git bisect start HEAD main` + `git bisect run ./test.sh` found "Change 6" in **3** test runs (log₂ 8 = 3).
- **Steps:** `git bisect start <bad> <good>`; test; `git bisect good|bad` (or `run <script>`; exit code **125** means "can't test this one, skip"); repeat; `git bisect reset` to return.
- **Cost:** about ⌈log₂ n⌉ tests: 1,000 commits → about 10 builds. Linear, small commits make bisect precise; a huge squash commit only tells you "somewhere in these 3,000 lines".
- **`git log -S "rate="`** (pickaxe): commits that changed the number of occurrences of a string; `-G regex` for lines matching. **`git log -L :rate:Fee.java`**: the history of one function.
- **`git blame -w -C file`**: who last changed each line, ignoring whitespace (`-w`) and following moved/copied lines (`-C`); put big reformatting commits in `.git-blame-ignore-revs`.

## 9. Tags, releases and housekeeping
> **In one line:** tag what you ship, keep secrets and binaries out of history, and know the handful of settings that prevent daily pain.
>
> **Picture:** labelling each batch that leaves the factory, and not storing the safe's combination in the shipping log.

- **Tags (real, Section 11):** `git tag -a v1.4.0 -m "Release 1.4.0" <commit>`; `git describe --tags` → `v1.4.0-1-gc6b2c64` (1 commit after the tag, at that commit). Push tags explicitly (`git push origin v1.4.0`). Don't move published tags.
- **.gitignore:** `target/`, `*.log`, `.env`, IDE folders; `git check-ignore -v file` says which rule matched. Ignoring doesn't untrack a file already committed (`git rm --cached`).
- **Committed a secret?** Rotate it **immediately** (it's compromised the moment it's pushed); then remove it from history with `git filter-repo` if required, and force-push with coordination; add secret scanning (from memory).
- **Large binaries:** each version is stored whole (deltas compress binaries poorly), so history grows forever; use Git LFS or an artifact store.
- **Line endings:** `core.autocrlf=input` on Linux/macOS, `true` on Windows, or a `.gitattributes` with `* text=auto`, so Windows and Linux developers don't produce whole-file diffs.
- **Detached HEAD:** after `git switch --detach <id>` or checking out a tag; commit there and then `git switch -c new-branch` to keep the work.
- **Shallow clones** (`--depth 1`) are fast for CI but break `describe`, `merge-base` and bisect (Day 4).

**Branching strategies (from experience and memory):**
- **Trunk-based:** short branches (hours to 1–2 days), merged to main behind feature flags; main always releasable. Best with good CI.
- **GitHub flow:** a branch and PR per change, merge to main, deploy main. The common default.
- **GitFlow:** `develop`, `release/*`, `hotfix/*`, `main`; suits scheduled releases and several supported versions (common in enterprise products), at the cost of more merging.
- **Release branches** + cherry-picked fixes (Section 4) for products where customers run older versions.

**PR habits:** small (under ~400 changed lines), one purpose, a description with why/what/how tested and screenshots or logs, self-review the diff first, draft PRs for early feedback, respond to every comment, keep the branch up to date, never merge your own red build.

## 10. The lab: the commit graph in Java

```java
import java.io.*; import java.util.*;
// Dev Essentials Day 9 lab: Git's history is a DAG (directed acyclic graph) of commits. This models the questions Git answers on it:
// merge-base --all (best common ancestors), A..B (commits in B not in A), ahead/behind, is-ancestor (can it fast-forward?).
// "java GitDag.java" prints worked examples; "java GitDag.java batch" answers "parents#A B" lines for the checker.
public class GitDag {
    static BitSet ancestors(int[][] par, int c) {                    // c and everything reachable through parents (iterative DFS)
        BitSet seen = new BitSet(); Deque<Integer> st = new ArrayDeque<>(); st.push(c);
        while (!st.isEmpty()) { int x = st.pop(); if (seen.get(x)) continue; seen.set(x); for (int p : par[x]) st.push(p); }
        return seen;
    }
    static List<Integer> mergeBases(int[][] par, int a, int b) {
        BitSet common = ancestors(par, a); common.and(ancestors(par, b)); List<Integer> best = new ArrayList<>();
        for (int c = common.nextSetBit(0); c >= 0; c = common.nextSetBit(c + 1)) {
            boolean dominated = false;                              // a common ancestor that is an ancestor of another common ancestor is not "best"
            for (int d = common.nextSetBit(0); d >= 0 && !dominated; d = common.nextSetBit(d + 1)) if (d != c && ancestors(par, d).get(c)) dominated = true;
            if (!dominated) best.add(c);
        }
        return best;
    }
    static int range(int[][] par, int a, int b) { BitSet s = ancestors(par, b); s.andNot(ancestors(par, a)); return s.cardinality(); }   // git rev-list --count a..b
    static boolean isAncestor(int[][] par, int a, int b) { return ancestors(par, b).get(a); }
    static int[][] parse(String s) {
        String[] f = s.split(";"); int[][] p = new int[f.length][];
        for (int i = 0; i < f.length; i++) p[i] = f[i].equals("-") ? new int[0] : Arrays.stream(f[i].split(",")).mapToInt(Integer::parseInt).toArray();
        return p;
    }
    static String answer(int[][] par, int a, int b) {
        StringJoiner j = new StringJoiner(","); for (int x : mergeBases(par, a, b)) j.add("" + x);
        return "mb=" + (j.length() == 0 ? "none" : j) + " a..b=" + range(par, a, b) + " b..a=" + range(par, b, a) + " anc=" + (isAncestor(par, a, b) ? "yes" : "no");
    }
    public static void main(String[] args) throws IOException {
        if (args.length > 0) {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); String l; StringBuilder o = new StringBuilder();
            while ((l = in.readLine()) != null) { String[] f = l.split("#"); String[] ab = f[1].split(" ");
                o.append(answer(parse(f[0]), Integer.parseInt(ab[0]), Integer.parseInt(ab[1]))).append('\n'); }
            System.out.print(o); return;
        }
        // 0 <- 1 <- 2 (main) and 1 <- 3 <- 4 (feature): the everyday case
        int[][] g1 = parse("-;0;1;1;3");
        System.out.println("Everyday: main=2, feature=4 -> " + answer(g1, 2, 4) + "   (feature is 2 ahead, 1 behind; base 1)");
        System.out.println("After a fast-forward-able change: main=1, feature=4 -> " + answer(g1, 1, 4) + "   (main is an ancestor: git can fast-forward)");
        // criss-cross: 1 and 2 both branch from 0; 3 = merge(1,2), 4 = merge(2,1)
        int[][] g2 = parse("-;0;0;1,2;2,1");
        System.out.println("Criss-cross: 3 vs 4 -> " + answer(g2, 3, 4) + "   (two best bases: the 'ort' strategy merges them into a virtual base)");
        // unrelated histories (two roots)
        int[][] g3 = parse("-;0;-;2");
        System.out.println("Unrelated: 1 vs 3 -> " + answer(g3, 1, 3) + "   (git merge refuses without --allow-unrelated-histories)");
        System.out.println("Same commit: 2 vs 2 -> " + answer(g1, 2, 2));
    }
}
```

Real output (JDK 21):

```text
Everyday: main=2, feature=4 -> mb=1 a..b=2 b..a=1 anc=no   (feature is 2 ahead, 1 behind; base 1)
After a fast-forward-able change: main=1, feature=4 -> mb=1 a..b=2 b..a=0 anc=yes   (main is an ancestor: git can fast-forward)
Criss-cross: 3 vs 4 -> mb=1,2 a..b=1 b..a=1 anc=no   (two best bases: the 'ort' strategy merges them into a virtual base)
Unrelated: 1 vs 3 -> mb=none a..b=2 b..a=2 anc=no   (git merge refuses without --allow-unrelated-histories)
Same commit: 2 vs 2 -> mb=2 a..b=0 b..a=0 anc=yes
```

**How the built-ins work:**
- **`BitSet`:** a `long[]` where bit i says "commit i is in the set". `and`/`andNot` combine 64 commits per machine instruction (O(n/64)); `cardinality()` adds `Long.bitCount` of each word; `nextSetBit(i)` uses `Long.numberOfTrailingZeros` to jump to the next 1 bit. Equivalent code for one word:
```java
long set = 0;                         // up to 64 commits
set |= 1L << 5;                       // add commit 5
boolean has5 = (set & (1L << 5)) != 0;
long common = setA & setB, onlyB = setB & ~setA;
int count = Long.bitCount(onlyB);     // git rev-list --count A..B
```
- **`ArrayDeque` as a stack:** a circular array with `head`; `push`/`pop` are O(1) amortised (it doubles when full); faster than the legacy `Stack` (which is synchronised).
- **Complexity of the lab's merge-base:** O(n²·(n + e)) for n commits and e parent links (it recomputes ancestor sets); fine for teaching. Git's walk is roughly linear in the commits between the tips and the base.

**The independent check (Python sets and real git):**

```python
# Independent check of GitDag (seed 1909): random commit graphs, answered by (1) Python with plain sets and (2) REAL git 2.47.3
# (commits made with `git commit-tree` in a throwaway repo under /tmp; queries: merge-base --all, rev-list --count, merge-base --is-ancestor).
import random, subprocess, tempfile, shutil, os, sys
R = random.Random(1909)
def gen():
    n = R.randint(1, 12); par = []
    if R.random() < 0.25: par = [[], [0], [0], [1, 2], [1, 2]]; n = max(n, 5)   # start from a criss-cross: two merges of the same two commits
    for i in range(len(par), n):
        if i == 0 or R.random() < 0.06: par.append([])                       # a root (sometimes a second, unrelated one)
        else: k = 1 if R.random() < 0.7 else min(i, R.choice([2, 2, 3])); par.append(sorted(R.sample(range(i), k)))
    return par, R.randrange(n), R.randrange(n)
def anc(par, c):
    s, todo = set(), [c]
    while todo:
        x = todo.pop()
        if x not in s: s.add(x); todo += par[x]
    return s
def py(par, a, b):
    com = anc(par, a) & anc(par, b); best = sorted(c for c in com if not any(c != d and c in anc(par, d) for d in com))
    return f"mb={','.join(map(str, best)) or 'none'} a..b={len(anc(par, b) - anc(par, a))} b..a={len(anc(par, a) - anc(par, b))} anc={'yes' if a in anc(par, b) else 'no'}"
enc = lambda par: ';'.join(','.join(map(str, p)) or '-' for p in par)
cases = [gen() for _ in range(3000)]
got = subprocess.run(['java', 'GitDag.java', 'batch'], input=''.join(f'{enc(p)}#{a} {b}\n' for p, a, b in cases), capture_output=True, text=True).stdout.split('\n')
bad = sum(got[i] != py(*c) for i, c in enumerate(cases))
print(f'Java vs Python sets: {bad} of {len(cases)} differ')
if 'damage' in sys.argv: got = [g + ' x' if i % 150 == 0 else g for i, g in enumerate(got)]; print('test of the test: spoiled', sum(1 for i in range(len(cases)) if i % 150 == 0), '-> detected', sum(got[i] != py(*c) for i, c in enumerate(cases)))
d = tempfile.mkdtemp(); env = dict(os.environ, GIT_AUTHOR_NAME='t', GIT_AUTHOR_EMAIL='t@x', GIT_COMMITTER_NAME='t', GIT_COMMITTER_EMAIL='t@x', GIT_AUTHOR_DATE='2026-12-09T10:00:00+05:30', GIT_COMMITTER_DATE='2026-12-09T10:00:00+05:30')
g = lambda *a, inp=None: subprocess.run(['git', '-C', d] + list(a), capture_output=True, text=True, input=inp, env=env)
g('init', '-q'); tree = g('mktree', inp='').stdout.strip(); gbad = 0; stats = {'criss-cross (2+ bases)': 0, 'no base': 0, 'ancestor': 0}
for k, (par, a, b) in enumerate(cases[:400]):
    h = []
    for i, p in enumerate(par): h.append(g('commit-tree', tree, '-m', f'case {k} commit {i}', *sum((['-p', h[x]] for x in p), [])).stdout.strip())
    idx = {x: i for i, x in enumerate(h)}
    mb = sorted(idx[x] for x in g('merge-base', '--all', h[a], h[b]).stdout.split())
    ab = int(g('rev-list', '--count', f'{h[a]}..{h[b]}').stdout); ba = int(g('rev-list', '--count', f'{h[b]}..{h[a]}').stdout)
    an = g('merge-base', '--is-ancestor', h[a], h[b]).returncode == 0
    gitans = f"mb={','.join(map(str, mb)) or 'none'} a..b={ab} b..a={ba} anc={'yes' if an else 'no'}"
    gbad += gitans != got[k]; stats['criss-cross (2+ bases)'] += len(mb) > 1; stats['no base'] += not mb; stats['ancestor'] += an
print(f'Java vs real git: {gbad} of 400 differ; among them', ', '.join(f'{k}: {v}' for k, v in stats.items()))
shutil.rmtree(d)
```

Real output:

```text
Java vs Python sets: 0 of 3000 differ
Java vs real git: 0 of 400 differ; among them criss-cross (2+ bases): 6, no base: 24, ancestor: 189
test of the test: spoiled 20 -> detected 20
```

## 11. The real git session

```bash
#!/bin/bash
# REAL git 2.47.3 on the box: the daily Git moves, in a throwaway repo under /tmp (deleted at the end). Fixed names and dates make the
# commit IDs repeatable, so the output is the same on every run.
set -u; D=$(mktemp -d /tmp/d09git.XXXX); cd "$D"; N=0
export GIT_AUTHOR_NAME=Vicky GIT_AUTHOR_EMAIL=v@example.com GIT_COMMITTER_NAME=Vicky GIT_COMMITTER_EMAIL=v@example.com GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
tick() { N=$((N+1)); export GIT_AUTHOR_DATE="2026-12-09T10:$(printf %02d $N):00+05:30" GIT_COMMITTER_DATE="2026-12-09T10:$(printf %02d $N):00+05:30"; }
c() { tick; git commit -qam "$1"; }
say() { echo; echo "## $1"; }
run() { echo "\$ $*"; "$@" 2>&1; }
git init -q -b main . && git config user.name Vicky && git config user.email v@example.com
printf 'rate=10\nfree=3\ncurrency=INR\n' > fee.properties; printf 'class Fee {}\n' > Fee.java; git add .; tick; git commit -qm "Initial fee config"
say "1. A feature branch, and main moving on"
run git switch -c feature/DMS-101-free-days
sed -i 's/free=3/free=5/' fee.properties; c "DMS-101: allow 5 free days"
printf 'class Fee { int free() { return 5; } }\n' > Fee.java; c "DMS-101: read free days in Fee"
git switch -q main; sed -i 's/currency=INR/currency=INR\nround=HALF_UP/' fee.properties; c "Add rounding mode"
run git log --oneline --graph --all
say "2. merge (keeps history, adds a merge commit) vs rebase (replays commits on top, new IDs)"
git branch -q try-merge feature/DMS-101-free-days; git branch -q try-rebase feature/DMS-101-free-days
git switch -q try-merge; tick; run git merge -q --no-edit main; run git log --oneline --graph -5
git switch -q try-rebase; tick; run git rebase -q main; run git log --oneline --graph -4
echo "(the two DMS-101 commits got NEW IDs after the rebase; the old ones are still in the reflog)"
say "3. A conflict, step by step"
git switch -q main; sed -i 's/rate=10/rate=12/' fee.properties; c "Raise rate to 12"
git switch -q -c feature/DMS-102-rate HEAD~1; sed -i 's/rate=10/rate=11/' fee.properties; c "DMS-102: rate 11 for Chennai"
tick; run git merge main
run git status --short
run cat fee.properties
printf 'rate=12\nfree=3\ncurrency=INR\nround=HALF_UP\n' > fee.properties; git add fee.properties; tick; git commit -q --no-edit
run git log --oneline -1
say "4. cherry-pick one fix onto a release branch, and revert a bad commit"
git switch -q main; git switch -q -c release/1.4 HEAD~2
git switch -q main; printf 'class Fee { /* null-safe */ }\n' > Fee.java; c "Fix NPE in Fee"; FIX=$(git rev-parse --short HEAD)
git switch -q release/1.4; tick; run git cherry-pick -x "$FIX"; run git log --format='%h %s%n    %b' -1
git switch -q main; sed -i 's/rate=12/rate=99/' fee.properties; c "Oops: wrong rate"; tick; run git revert --no-edit HEAD; run git log --oneline -3; run grep rate fee.properties
say "5. reset --soft / --mixed / --hard (on a scratch branch)"
git switch -q -c scratch; echo 'tmp=1' >> fee.properties; c "WIP 1"; echo 'tmp=2' >> fee.properties; c "WIP 2"
run git reset --soft HEAD~2; run git status --short; git commit -qm "One clean commit" ; tick
run git reset --mixed HEAD~1; run git status --short
git commit -qam "One clean commit again"; tick
run git reset --hard HEAD~1; run git status --short; echo "(clean: the change is gone from the working tree)"
say "6. reflog: getting the 'lost' commit back"
run git reflog -4 --format='%gd %h %gs'
LOST=$(git rev-parse --short 'HEAD@{1}'); run git branch rescued "$LOST"; run git log --oneline -1 rescued
say "7. stash"
git switch -q main; echo 'draft=1' >> fee.properties; run git stash push -m "half-done draft"; run git status --short; run git stash list; run git stash pop -q; run git status --short; git checkout -q -- fee.properties
say "8. fixup commits and an automatic squash before the PR"
git switch -q -c feature/DMS-103; echo 'cap=30' >> fee.properties; c "DMS-103: cap free days at 30"; C1=$(git rev-parse HEAD)
echo 'cap.reason=policy' >> fee.properties; tick; git commit -qam "fixup! DMS-103: cap free days at 30"; echo 'x=1' >> Fee.java; c "DMS-103: log the cap"
run git log --oneline main..HEAD
tick; GIT_SEQUENCE_EDITOR=true run git rebase -q -i --autosquash main; run git log --oneline main..HEAD
say "9. bisect: find the commit that broke the build, automatically"
git switch -q -c bisect-demo main; for i in 1 2 3 4 5 6 7 8; do echo "step=$i" >> Fee.java; [ $i = 6 ] && echo 'BUG' >> Fee.java; c "Change $i"; done
printf '#!/bin/sh\n! grep -q BUG Fee.java\n' > /tmp/d09test.sh; chmod +x /tmp/d09test.sh
echo '$ git bisect start HEAD main && git bisect run ./test.sh      # test.sh exits 0 = good, 1 = bad'
git bisect start HEAD main >/dev/null 2>&1; git bisect run /tmp/d09test.sh > /tmp/d09bisect.txt 2>&1
echo "test runs: $(grep -c '^running' /tmp/d09bisect.txt) for 8 candidate commits"; grep 'is the first bad commit' /tmp/d09bisect.txt
git log --format='first bad: %h %s' -1 refs/bisect/bad; git bisect reset >/dev/null 2>&1; rm -f /tmp/d09test.sh /tmp/d09bisect.txt
say "10. Inside: a commit is a small text object pointing to a tree (a folder listing) and its parents"
run git cat-file -t HEAD; run git cat-file -p HEAD; run git cat-file -p 'HEAD^{tree}'
run git count-objects -v
say "11. tags and describe"
git switch -q main; tick; git tag -a v1.4.0 -m "Release 1.4.0" HEAD~1; run git describe --tags; run git describe --tags --abbrev=0
cd /; rm -rf "$D"
```

Real output:

```text

## 1. A feature branch, and main moving on
$ git switch -c feature/DMS-101-free-days
Switched to a new branch 'feature/DMS-101-free-days'
$ git log --oneline --graph --all
* 506d393 Add rounding mode
| * 69a65b6 DMS-101: read free days in Fee
| * 6d3a030 DMS-101: allow 5 free days
|/  
* 71d38f0 Initial fee config

## 2. merge (keeps history, adds a merge commit) vs rebase (replays commits on top, new IDs)
$ git merge -q --no-edit main
Auto-merging fee.properties
$ git log --oneline --graph -5
*   e7d0106 Merge branch 'main' into try-merge
|\  
| * 506d393 Add rounding mode
* | 69a65b6 DMS-101: read free days in Fee
* | 6d3a030 DMS-101: allow 5 free days
|/  
* 71d38f0 Initial fee config
$ git rebase -q main
$ git log --oneline --graph -4
* 933c229 DMS-101: read free days in Fee
* fdf3ebd DMS-101: allow 5 free days
* 506d393 Add rounding mode
* 71d38f0 Initial fee config
(the two DMS-101 commits got NEW IDs after the rebase; the old ones are still in the reflog)

## 3. A conflict, step by step
$ git merge main
Auto-merging fee.properties
CONFLICT (content): Merge conflict in fee.properties
Automatic merge failed; fix conflicts and then commit the result.
$ git status --short
UU fee.properties
$ cat fee.properties
<<<<<<< HEAD
rate=11
=======
rate=12
>>>>>>> main
free=3
currency=INR
round=HALF_UP
$ git log --oneline -1
8051eea Merge branch 'main' into feature/DMS-102-rate

## 4. cherry-pick one fix onto a release branch, and revert a bad commit
$ git cherry-pick -x 02ab14a
[release/1.4 c208291] Fix NPE in Fee
 Date: Wed Dec 9 10:11:00 2026 +0530
 1 file changed, 1 insertion(+), 1 deletion(-)
$ git log --format=%h %s%n    %b -1
c208291 Fix NPE in Fee
    (cherry picked from commit 02ab14a59589f9bb5a80e772e4251afd870ed879)

$ git revert --no-edit HEAD
[main c6b2c64] Revert "Oops: wrong rate"
 Date: Wed Dec 9 10:14:00 2026 +0530
 1 file changed, 1 insertion(+), 1 deletion(-)
$ git log --oneline -3
c6b2c64 Revert "Oops: wrong rate"
142e9ef Oops: wrong rate
02ab14a Fix NPE in Fee
$ grep rate fee.properties
rate=12

## 5. reset --soft / --mixed / --hard (on a scratch branch)
$ git reset --soft HEAD~2
$ git status --short
M  fee.properties
$ git reset --mixed HEAD~1
Unstaged changes after reset:
M	fee.properties
$ git status --short
 M fee.properties
$ git reset --hard HEAD~1
HEAD is now at c6b2c64 Revert "Oops: wrong rate"
$ git status --short
(clean: the change is gone from the working tree)

## 6. reflog: getting the 'lost' commit back
$ git reflog -4 --format=%gd %h %gs
HEAD@{0} c6b2c64 reset: moving to HEAD~1
HEAD@{1} 9b7f70e commit: One clean commit again
HEAD@{2} c6b2c64 reset: moving to HEAD~1
HEAD@{3} 5bf9b38 commit: One clean commit
$ git branch rescued 9b7f70e
$ git log --oneline -1 rescued
9b7f70e One clean commit again

## 7. stash
$ git stash push -m half-done draft
Saved working directory and index state On main: half-done draft
$ git status --short
$ git stash list
stash@{0}: On main: half-done draft
$ git stash pop -q
$ git status --short
 M fee.properties

## 8. fixup commits and an automatic squash before the PR
$ git log --oneline main..HEAD
6cdb89f DMS-103: log the cap
5b6b58d fixup! DMS-103: cap free days at 30
2f6b281 DMS-103: cap free days at 30
$ git rebase -q -i --autosquash main
$ git log --oneline main..HEAD
e556159 DMS-103: log the cap
123f228 DMS-103: cap free days at 30

## 9. bisect: find the commit that broke the build, automatically
$ git bisect start HEAD main && git bisect run ./test.sh      # test.sh exits 0 = good, 1 = bad
test runs: 3 for 8 candidate commits
5a3e07071b85520e38f7cbddd72e0ac9059f1c99 is the first bad commit
first bad: 5a3e070 Change 6

## 10. Inside: a commit is a small text object pointing to a tree (a folder listing) and its parents
$ git cat-file -t HEAD
commit
$ git cat-file -p HEAD
tree 9f2bfb682e0642d2a83e2a4b527b76c23588edd2
parent 345a604e59224fe441cdd0e2b71293d61a7fe140
author Vicky <v@example.com> 1796792400 +0530
committer Vicky <v@example.com> 1796792400 +0530

Change 8
$ git cat-file -p HEAD^{tree}
100644 blob 3483db76dd1c1d4e52db6cf630de8b7a76768c16	Fee.java
100644 blob ae8c031cb69805f2590b05d7d30a70c0509443f5	fee.properties
$ git count-objects -v
count: 84
size: 336
in-pack: 0
packs: 0
size-pack: 0
prune-packable: 0
garbage: 0
size-garbage: 0

## 11. tags and describe
$ git describe --tags
v1.4.0-1-gc6b2c64
$ git describe --tags --abbrev=0
v1.4.0
```

## 12. Common mistakes
| Mistake | What happens | Fix |
|---|---|---|
| Rebasing a branch others use | Their history diverges; duplicate commits | Rebase only your own branch; merge shared ones |
| `git push --force` | Deletes a colleague's pushed commits | `--force-with-lease`; protected branches |
| `git reset --hard` with uncommitted work | Work lost for good (no reflog) | Commit or stash first; `git status` before |
| Committing a secret | Leaked credentials | Rotate now; filter-repo; secret scanning; `.gitignore` |
| Huge PRs and "misc fixes" commits | Slow reviews, useless history, imprecise bisect | Small PRs, one logical change per commit |
| Resolving conflicts by picking one side blindly | The other side's change silently lost | Read both intents; zdiff3; tests after resolving |
| Long-lived feature branches | Conflict hell at the end | Merge/rebase daily; feature flags; short branches |
| Reformatting whole files in a feature PR | Every line conflicts and blame breaks | Separate formatting commits; `.git-blame-ignore-revs` |
| Working in detached HEAD and switching away | Commits "disappear" | `git switch -c` first; reflog to rescue |
| Cherry-picking whole features between branches | Duplicates, conflicts later | Merge, or cherry-pick only small fixes with `-x` |

## 13. Every-corner checklist
- [ ] I can explain commit, tree, blob, branch, HEAD, index, remote-tracking branch, merge base.
- [ ] `pull.rebase` set as the team agrees; `merge.conflictStyle zdiff3`; `rerere.enabled true` for long branches.
- [ ] Branch per task, short-lived; up to date with main daily.
- [ ] Commits: small, logical, imperative subject with ticket key, body says why.
- [ ] Conflicts: understand both sides, test, then `add` + continue; know `--abort`.
- [ ] Undo: revert for shared history; reset only for local; reflog for rescue; restore for files.
- [ ] Force-push only with `--force-with-lease`, only on my own branch.
- [ ] Fixups + autosquash (or squash merge) before merging.
- [ ] Bisect with a script for regressions; `log -S`, `log -L`, `blame -w -C` for archaeology.
- [ ] Tags for releases; `.gitignore`, `.gitattributes`; no secrets or big binaries in history.

## 14. Interview questions with answers
1. **Merge vs rebase?** Merge joins histories with a merge commit and keeps IDs; rebase replays commits on a new base with new IDs and gives linear history. I rebase my own branch to stay current and clean, and merge (or squash-merge) into main; I never rebase shared branches.
2. **What is a fast-forward merge?** When the target branch is an ancestor of the source, Git just moves the label forward; no merge commit. `--no-ff` forces one.
3. **How do you resolve a conflict?** See which files conflict, read both sides' changes (with the base via zdiff3), write the correct combined result, remove markers, build and test, `git add`, continue the merge/rebase; abort if needed.
4. **reset vs revert?** Reset moves the branch label (rewriting local history: soft keeps staged, mixed keeps edits, hard discards); revert adds a new commit that undoes an old one, safe on pushed history.
5. **How do you undo a commit that's already pushed to main?** `git revert <id>` and push; for a merge commit `git revert -m 1 <merge>`. Never reset and force-push shared branches.
6. **I ran `reset --hard` and lost my commit. Can you recover it?** Yes, if it was committed: `git reflog` shows where HEAD was; `git branch rescue HEAD@{1}` (or the ID). Uncommitted changes are gone.
7. **What does cherry-pick do?** Applies the change of one commit onto the current branch as a new commit (new ID); used for hotfixes on release branches, with `-x` to record the source.
8. **How would you find which commit broke the build?** `git bisect start bad good` and `git bisect run` with a test script; about log₂(n) builds.
9. **What is the merge base?** The best common ancestor of two commits; a three-way merge compares each side with it. Criss-cross histories can have more than one.
10. **What is `--force-with-lease`?** A force-push that fails if the remote branch moved since my last fetch, so I can't overwrite someone else's push.
11. **What's your branching strategy?** GitHub flow / trunk-based with short branches, PRs with CI and review, squash or rebase merges, release tags, and release branches with cherry-picked fixes when customers run older versions.
12. **What happens in `git pull`?** `git fetch` then merge (or rebase with `--rebase`/`pull.rebase`) of the upstream into the current branch.
13. **What is the staging area for?** Building the next commit deliberately: `git add -p` stages only some hunks, so a commit holds one logical change.
14. **A secret was committed and pushed. What now?** Rotate/revoke it immediately; then remove it from history (filter-repo) with coordination, and add secret scanning and `.gitignore` rules.

## 15. Scenario-based questions
1. **Your feature branch is 3 weeks old and 200 commits behind main.** Rebase (or merge main) now, in steps if needed; resolve conflicts with the authors of the conflicting changes; next time merge main daily and keep branches short.
2. **A release customer needs one fix from main but not the new features.** Cherry-pick the fix commit(s) with `-x` onto `release/1.4`, run its tests, tag `v1.4.1`.
3. **After a rebase, `git push` is rejected.** Expected: the commits have new IDs. Use `git push --force-with-lease` on your own branch; if it's shared, stop and merge instead.
4. **The build broke sometime in the last 400 commits and nobody knows why.** `git bisect` with a script that builds and runs the failing test: about 9 builds; then read that commit.
5. **A colleague force-pushed and your local commits seem gone from the remote.** Your local branch or reflog still has them; push them to a new branch, then fix the remote together; enable branch protection.
6. **You committed to `main` by mistake (not pushed).** `git branch feature/x` (keeps the commit), `git reset --hard origin/main` on main, `git switch feature/x`.
7. **Every PR in the team conflicts on `pom.xml` versions.** Use a version managed by CI or a parent POM/BOM, keep dependency bumps in separate PRs (bots), merge often.
8. **A teammate deleted a file in their branch that you modified in yours.** A modify/delete conflict (`UD`/`DU`): talk to them; keep your version (`git add file`) or confirm the deletion (`git rm file`).

## 16. Practice tasks
**Practice:** [12 problems](day-09-practice-problems.md):
- **3 estimates:** bisect steps, history growth from committed binaries, and conflict stops during a rebase.
- **3 design questions:** a branching strategy for a product with supported releases, cleaning up after a leaked secret, and repo rules (protection, checks, merge methods).
- **6 Java problems:** what each reset mode leaves, merge bases in a commit graph, `git log A..B`, the merge outcome (up to date, fast-forward or a true merge), a commit-message linter, and a bisect simulation.

## 17. Quick revision
- Commits = snapshots + parents (a graph); IDs are content hashes; branches/tags are names; HEAD = where you are; working tree → index → repo.
- Daily: branch per task, `add -p`, good messages, stay current (rebase your own branch), PR, delete the branch after merge.
- Merge keeps history and IDs; rebase rewrites (new IDs), never on shared branches; `--force-with-lease`.
- Conflicts: markers, understand both sides (zdiff3), test, add, continue; ours/theirs swap in rebase; `--abort`.
- Undo: revert (shared), reset soft/mixed/hard (local), restore (files), reflog (rescue), cherry-pick -x (copy a fix).
- Stash for short shelves; fixup + `rebase -i --autosquash` for clean PRs.
- Bisect = binary search (≈ log₂ n tests; lab: 8 commits in 3 runs); `log -S`, `log -L`, `blame -w -C`.
- Merge base = best common ancestors (criss-cross can have two; unrelated histories none).
- Tags for releases; no secrets or big binaries; `.gitattributes` for line endings.

**Revision plan:**
1. Today: run Sections 2–6 of the script's commands in your own scratch repo.
2. Tomorrow: explain reset soft/mixed/hard and revert to a friend with the table.
3. In 3 days: practice problems C1, C2 and C6 again.

**Next:** Dev Essentials Day 10, SQL tuning with EXPLAIN.
