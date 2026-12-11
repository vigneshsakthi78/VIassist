# Day 94: Design a Diff Engine on Myers' Algorithm, like `git diff` (find the shortest list of line deletions and insertions that turns one file into another by searching diagonals of an edit graph, d edits at a time, sliding for free along runs of equal lines; then group the edits into unified-diff hunks with 3 lines of context, and apply a hunk only where its context still matches)

**Goal:**
- Design a **diff engine**: `diff(oldLines, newLines)` returns an **edit script** (keep, delete, insert, line by line) with the fewest deletions plus insertions; `unified(script, context)` prints it as `@@ -a,b +c,d @@` hunks; `apply(oldLines, hunks)` rebuilds the new file and refuses a hunk whose lines no longer match.
- Get the details right:
  - **The edit graph:** old lines across (x), new lines down (y); a step right deletes a line, a step down inserts one, and a diagonal step, allowed only where the two lines are equal, is free. The shortest edit script is the path from the top-left to the bottom-right corner with the fewest non-diagonal steps.
  - **Myers' search:** for d = 0, 1, 2, …, keep for every diagonal k = x − y the furthest point reachable with exactly d edits; extend each by one step from its neighbour diagonal and then along the free diagonal (the "snake"). The first d that reaches the corner is the answer. Time O((N + M) × D), where D is the number of edits.
  - **The walk back:** keep each round's furthest points, then walk from the corner back to the start to read off the script.
  - **Hunks:** changes closer than 2 × context lines share a hunk; each hunk starts and ends with up to `context` unchanged lines; a side with no lines names the line **before** the hunk (`-4,0`).
- Know what interviewers probe: LCS against shortest edit script, why Myers beats the O(N × M) table on similar files and loses nothing in the worst case's order, ties (many shortest scripts), linear memory, patience and histogram diffs, and three-way merge.
- Ready for: "Design a diff tool", "Implement `git diff`", "How does `patch` know where a hunk goes?", "Why does git show a different diff from my tool?", "Diff two 1 GB logs", "How would you build three-way merge on this?".

**Run:** `javac DiffLab.java && java DiffLab` on JDK 21 (about 1.5 s: the classic example, a 26-line hunk example, 12 tests, 2,000 random pairs and 12 planted bugs). The timed part uses the lab's classes: `javac DiffLab.java DiffTimed.java && java DiffTimed` (about 3 s; times change on every run, step counts and distances don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about git, GNU diff, Eugene Myers' 1986 paper and other tools is as I know it.
- `DiffLab` printed the same output on 6 runs (md5 `1c0dd4a9`), and the pasted output is a 7th. All 12 tests passed, all 12 planted bugs failed at least one check, and the real design passed all 2,000 random pairs.
- **The checks, on every test and random pair:**
  - Myers' number of edits must equal **n + m − 2 × LCS** from an independent longest-common-subsequence table (the textbook dynamic programme, java-dsa Day 29).
  - The script must contain exactly that many deletions and insertions, and replaying it on the old file must give the new file (every kept and deleted line is compared).
  - The unified diff must rebuild the new file through the strict `apply`, and must be **well formed**: header counts equal the hunk's lines, every hunk begins and ends with exactly 3 unchanged lines (fewer only at the file's ends), and no hunk holds a run of more than 6 unchanged lines.
  - **Random pairs (seed 94):** 2,000 pairs of files of 0–24 lines over 4 or 5 different lines; half the new files are the old file with up to 4 random edits, half are unrelated. A pair fails if any check fails or anything throws.
- **One more check outside the lab:** with a small helper (not part of the lesson's code) I wrote 500 more random pairs (seed 7) to files and ran GNU `diff -U3 --minimal` (diffutils 3.10) on them. Its number of `+` and `-` lines equalled mine on all 500, so both found shortest scripts; the hunks were identical on 298 of 500. The others differ only in **which** shortest script was chosen (section 6, decision 12).
- `DiffTimed` checks that Myers and the two-row LCS table give the same distance wherever both run. Times are ranges over 7 runs (6 before the build plus the one pasted); steps and distances are the same on every run.
- **Things I changed after a run:**
  - **Three planted bugs first caught nothing.** "Store the round's furthest points after the round instead of before" turned out to be harmless: round d writes only diagonals of d's parity, so the neighbours the walk back reads still hold round d − 1's values either way. "No trailing context" passed because the checks only rebuilt the file, which works without trailing context; that's why the well-formed check above exists, and it now catches it. The third was a placeholder I had listed but never written into the code. I replaced the first and the third with "the snake compares old line x with new line x" and "a count of 0 is left out of the header like a count of 1".
  - I also corrected a section title in the output that said "two changes" where the example has three.
  - The md5 above is from after these changes.
- **What the runs showed:**
  - **The classic example** `ABCABBA` → `CBABAC` needs 5 edits; the furthest points per round are printed and match the usual drawings of this example.
  - **Random pairs:** Myers did 150,057 steps in all where the LCS tables filled 388,321 cells, with an average distance of 7.83 on these small files.
  - **Similar big files (20 edits):** at 10,000 lines Myers took 3.3–4.7 ms against 482–541 ms for the table (99,959,995 cells); at 100,000 lines Myers took 31–41 ms, and the table would need 10 billion cells.
  - **Unrelated files (Myers' worst case, D = N + M):** at 4,000 lines each Myers took 263–279 ms and the two-row table 30–34 ms, and the lab's trace held 8,001 arrays of 16,003 ints, about 512 MB.
- It builds on java-dsa Day 29 (LCS and edit distance with a table: the same answer, slower), Day 24 (text editor undo/redo), Day 83 (rope text buffer) and Day 21 of system design (collaborative editing).

---

## 1. Words you need today
> **In one line:** line, edit script, LCS, edit distance, edit graph, diagonal k, snake, D-path, furthest-reaching point, trace, hunk, context, unified format, patch, fuzz, tie.
>
> **Picture:** a city grid. The old file's lines are the streets running east, the new file's lines run south. Going east (deleting a line) or south (inserting one) costs a coin; where an east street and a south street carry the same name there is a free diagonal shortcut. Myers sends walkers out in waves: wave d has spent exactly d coins, and each walker takes every free shortcut it can.

- **Line:** the unit of comparison; two lines are equal if their text is equal. (The lab uses one character per line so tests stay short.)
- **Edit script:** a list of `keep`, `delete` and `insert` steps that turns the old file into the new one. **Shortest edit script (SES):** fewest deletes plus inserts.
- **LCS (longest common subsequence):** the most lines you can keep in order. SES size = N + M − 2 × LCS for files of N and M lines.
- **Edit graph:** the grid of points (x, y), 0 ≤ x ≤ N, 0 ≤ y ≤ M. Right = delete old line x + 1; down = insert new line y + 1; diagonal = keep, only if old line x + 1 equals new line y + 1.
- **Diagonal k:** all points with x − y = k. After d edits you can only be on diagonals −d, −d + 2, …, d.
- **Snake:** one non-diagonal step followed by as many free diagonal steps as possible.
- **D-path:** a path with exactly d non-diagonal steps. **Furthest-reaching point:** for each diagonal, the largest x a d-path can reach; Myers keeps only these, in an array `V[k]`.
- **Trace:** a copy of `V` per round, used to walk back from the end and read the script.
- **Hunk:** one block of a unified diff: a header `@@ -oldStart,oldCount +newStart,newCount @@`, then lines starting with ` ` (context), `-` or `+`.
- **Context:** unchanged lines shown around changes (3 by default) so a patch can find its place and a reader can follow.
- **Patch / apply:** replay hunks on a file. **Fuzz:** tolerating context that moved or changed slightly (GNU patch does; the lab is strict).
- **Tie:** two different shortest scripts for the same files; tools choose differently, which is why diffs of the same files can look different.

## 2. Requirements
> **In one line:** a shortest script, readable hunks, a safe apply, in time that grows with the size of the change, not the size of the files squared.
>
> **Picture:** the city's map and route rules.

- **Functional:** `Result myers(List<String> a, List<String> b)`; `List<String> unified(List<Edit> script, int context)`; `List<String> apply(List<String> a, List<String> hunks)` (throws if a hunk doesn't match).
- **Guarantees (each pinned by tests and the random pairs):**
  - **Shortest:** the number of edits equals the LCS table's distance (all tests).
  - **Correct:** replaying the script gives the new file; so does applying the unified diff.
  - **Edge files:** both empty, one empty (all inserts or all deletes), identical (no hunks), a change at the first or last line.
  - **Hunks:** exactly `context` lines of context except at the file's ends; changes within 2 × context lines merged; GNU-style headers (`,1` left out, an empty side names the line before).
  - **Apply is strict:** a changed context line stops it with the line number.
- **Performance:** O((N + M) × D) time; the lab's simple trace uses O((N + M) × D) memory (section 11 shows how to get O(N + M)).
- **Not required today:** word-level diffs, ignoring whitespace, binary files, rename detection, three-way merge (section 11).

## 3. Entities and responsibilities
> **In one line:** an edit record, the search, the walk back, a reference table, a hunk printer, an applier, and the checks.
>
> **Picture:** the walkers, the logbook, the referee with the full map, and the printer of route cards.

- **`Edit`:** a record `(kind, oldLine, newLine, text)` with kind `EQ`, `DEL` or `INS`; prints as ` x`, `-x`, `+x`.
- **`Result`:** distance `d`, `script`, `steps` (work done) and `trace`.
- **`myers`:** the forward search; **`backtrack`:** turns the trace into the script.
- **`lcsDistance`:** the reference: an (N + 1) × (M + 1) table.
- **`unified`** and **`range`:** hunks and their headers. **`apply`:** strict patching. **`applyScript`:** replays a script.
- **`wellFormed`:** the hunk-shape checker. **Test machinery:** `TESTS`, `randomFailures`, `BUGS`.

## 4. The flow
> **In one line:** search outward in waves of d edits until one reaches the corner, walk back through the saved waves, then cut the script into hunks.
>
> **Picture:** walkers fan out wave by wave; the first to reach the far corner wins; then you retrace its route from the logbook.

1. **Start:** `V[1] = 0`, a virtual point that makes round 0 start at (0, 0).
2. **Round d** (d = 0, 1, …, N + M): save a copy of `V`; for k = −d, −d + 2, …, d:
   - **Choose the neighbour:** come **down** from diagonal k + 1 (an insert) if k = −d, or if k ≠ d and `V[k − 1] < V[k + 1]`; otherwise come **right** from k − 1 (a delete).
   - `x = V[k + 1]` (down) or `V[k − 1] + 1` (right); `y = x − k`.
   - **Snake:** while `x < N`, `y < M` and `a[x]` equals `b[y]`: x++, y++.
   - `V[k] = x`. If x ≥ N and y ≥ M, the answer is d.
3. **Walk back:** from (N, M), for d down to 0: with the copy saved at the start of round d, work out which neighbour diagonal this point came from (the same rule), emit the snake's lines as `EQ` (backwards), then one `INS` or `DEL`, and move to that neighbour's point.
4. **Hunks:** find the next change; start `context` lines before it; keep adding changes while the gap of unchanged lines is at most 2 × context; end `context` lines after the last; count each side's lines for the header.
5. **Apply:** for each hunk, copy old lines up to its start, then check each context and deleted line against the old file, write context and inserted lines, skip deleted ones.

## 5. APIs
> **In one line:** diff, print, apply.
>
> **Picture:** compare two maps, print the route card, follow it.

- `Result myers(List<String> a, List<String> b)`: never fails for valid lists; equal lines by `equals`.
- `List<String> unified(List<Edit> s, int ctx)`: no `---`/`+++` file headers (a caller adds them); empty list if the files are equal.
- `List<String> apply(List<String> a, List<String> hunks)`: `IllegalStateException("hunk doesn't apply at line n")`.
- A real tool would also take options: context size, ignore whitespace or case, and an algorithm choice (`--minimal`, `--patience`, `--histogram` in git).

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random pairs that failed a check (of 2,000).
>
> **Picture:** the walkers' rule card.

1. **Start from a virtual point:** `V[1] = 0` so that round 0 "comes down" from diagonal 1 to (0, 0). Starting it at −1 shifts every path (12 tests, 2,000 pairs).
2. **Follow snakes:** after the one edit, slide along equal lines for free. Without the slide the search finds no diagonal steps at all and reports far too many edits (9 tests, 1,837).
3. **Step k by 2:** after d edits only diagonals of d's parity are reachable; stepping by 1 also computes the other parity's diagonals from neighbours that don't belong to round d − 1, and overwrites values the walk back needs (7 tests, 1,314).
4. **Choose the neighbour that got further:** down from k + 1 if `V[k − 1] < V[k + 1]`. Flipping the comparison in the forward search (the walk back keeps the right rule) fails 2 tests and 915 pairs.
5. **Walk back with the same rule:** the neighbour you came from is k + 1 for a down step. Swapping them reads the wrong point (11 tests, 1,934).
6. **Compare the right lines in the snake:** old line x with new line y. Comparing with new line x is a typical index slip (6 tests, 1,474).
7. **Search up to N + M rounds:** two unrelated files need all of them. Stopping at max(N, M) throws "no path found" whenever more edits are needed (1 test, 83).
8. **Merge hunks whose gap is at most 2 × context.** Merging only up to 1 × context makes gaps of 4–6 lines give two hunks whose context overlaps (the same old lines in both); the random pairs catch it (0 tests, 158), the hand tests don't.
9. **Trailing context:** end each hunk with up to `context` unchanged lines. Without it the file still rebuilds, so only the well-formed check notices (3 tests, 590).
10. **An empty side names the line before:** inserting at the top is `-0,0`, not `-1,0`. Getting it wrong puts insertions one line late (1 test, 50).
11. **Hunk starts are 1-based:** the applier subtracts 1 (9 tests, 1,713).
12. **Leave out only `,1`:** a count of 0 must be written (`-4,0`), or a reader assumes 1 (2 tests, 107).

**Ties, and why tools disagree:** decision 4 prefers deletions when two neighbours reach equally far, so deletions come before insertions in a change; other tools break ties differently, slide changes to nicer positions (git's indent heuristic), or match unique lines first (patience). All shortest scripts are equally correct; only readability differs. GNU `diff --minimal` agreed with my counts on 500 of 500 pairs and with my exact hunks on 298.

## 7. The full program
> **In one line:** Myers' search and walk back, the LCS reference, hunks, apply, the checks and planted bugs, in one file.
>
> **Picture:** the walkers, the logbook, the referee and the printer.

```java
import java.util.*;

public class DiffLab {                                                          // LLD Day 94: a diff engine on Myers' O(ND) algorithm, checked against an LCS table
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return !BUGS.isEmpty() && BUGS.contains(b); }

    // ---------- the edit script ----------
    enum Kind { EQ, DEL, INS }
    record Edit(Kind kind, int oldLine, int newLine, String text) {             // oldLine/newLine are 0-based; -1 when the line isn't on that side
        public String toString() { return (kind == Kind.EQ ? " " : kind == Kind.DEL ? "-" : "+") + text; }
    }
    static final class Result { int d; List<Edit> script; long steps; List<int[]> trace; }

    // ---------- Myers: greedy forward search over diagonals k = x - y ----------
    static Result myers(List<String> a, List<String> b) {
        int n = a.size(), m = b.size(), max = n + m, off = max + 1;
        int[] v = new int[2 * max + 3];
        v[off + 1] = bug("VSTART") ? -1 : 0;                                     // a virtual start: "x = 0 on diagonal 1" makes d = 0 begin at (0, 0)
        List<int[]> trace = new ArrayList<>(); Result r = new Result();
        int dMax = bug("DMAXSMALL") ? Math.max(n, m) : max;
        for (int d = 0; d <= dMax; d++) {
            trace.add(v.clone());                                                // the furthest points of round d - 1, kept for the walk back
            for (int k = -d; k <= d; k += bug("KSTEP1") ? 1 : 2) {
                boolean down = k == -d || (k != d && (bug("CHOICEFLIP") ? v[off + k - 1] > v[off + k + 1] : v[off + k - 1] < v[off + k + 1]));
                int x = down ? v[off + k + 1] : v[off + k - 1] + 1;              // down = insert a line of b; right = delete a line of a
                int y = x - k;
                while (!bug("NOSNAKE") && x < n && y < m && a.get(x).equals(b.get(bug("SNAKEINDEX") ? Math.min(x, m - 1) : y))) { x++; y++; r.steps++; }   // follow the snake of equal lines for free
                v[off + k] = x; r.steps++;
                if (x >= n && y >= m) {
                    r.d = d; r.trace = trace; r.script = backtrack(a, b, trace, d, off); return r;
                }
            }
        }
        throw new IllegalStateException("no path found");
    }
    static List<Edit> backtrack(List<String> a, List<String> b, List<int[]> trace, int dEnd, int off) {
        LinkedList<Edit> out = new LinkedList<>(); int x = a.size(), y = b.size();
        for (int d = dEnd; d >= 0; d--) {
            int[] v = trace.get(d); int k = x - y;
            boolean down = k == -d || (k != d && v[off + k - 1] < v[off + k + 1]);
            int prevK = bug("BACKK") ? (down ? k - 1 : k + 1) : (down ? k + 1 : k - 1);
            int prevX = v[off + prevK], prevY = prevX - prevK;
            while (x > prevX && y > prevY) { out.addFirst(new Edit(Kind.EQ, x - 1, y - 1, a.get(x - 1))); x--; y--; }   // walk back down the snake
            if (d > 0) out.addFirst(x == prevX ? new Edit(Kind.INS, -1, y - 1, b.get(y - 1)) : new Edit(Kind.DEL, x - 1, -1, a.get(x - 1)));
            x = prevX; y = prevY;
        }
        return out;
    }

    // ---------- the reference: an LCS table ----------
    static int lcsDistance(List<String> a, List<String> b) {
        int n = a.size(), m = b.size(); int[][] t = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--) t[i][j] = a.get(i).equals(b.get(j)) ? t[i + 1][j + 1] + 1 : Math.max(t[i + 1][j], t[i][j + 1]);
        return n + m - 2 * t[0][0];                                              // shortest edit script = lines not in a longest common subsequence
    }

    // ---------- unified diff: hunks with context ----------
    static String range(int start, int count) { return (bug("OMITZERO") ? count <= 1 : count == 1) ? String.valueOf(start) : start + "," + count; }   // GNU style: ",1" left out
    static List<String> unified(List<Edit> s, int ctx) {
        List<String> out = new ArrayList<>(); int i = 0, n = s.size();
        while (i < n) {
            while (i < n && s.get(i).kind() == Kind.EQ) i++;                    // next change
            if (i == n) break;
            int start = Math.max(0, i - ctx), end = i;                          // end = last change in this hunk
            for (int j = i + 1; j < n; j++) if (s.get(j).kind() != Kind.EQ) { if (j - end - 1 <= (bug("MERGECTX") ? ctx : 2 * ctx)) end = j; else break; }   // changes closer than 2 x context share a hunk
            int stop = Math.min(n, end + 1 + (bug("NOTRAIL") ? 0 : ctx));
            int oldCount = 0, newCount = 0, oldStart = 0, newStart = 0;
            for (int j = 0; j < start; j++) { if (s.get(j).kind() != Kind.INS) oldStart++; if (s.get(j).kind() != Kind.DEL) newStart++; }   // lines before the hunk
            for (int j = start; j < stop; j++) { if (s.get(j).kind() != Kind.INS) oldCount++; if (s.get(j).kind() != Kind.DEL) newCount++; }
            int o = oldCount == 0 && !bug("EMPTYSTART") ? oldStart : oldStart + 1, nn = newCount == 0 && !bug("EMPTYSTART") ? newStart : newStart + 1;   // an empty side names the line before it
            out.add("@@ -" + range(o, oldCount) + " +" + range(nn, newCount) + " @@");
            for (int j = start; j < stop; j++) out.add(s.get(j).toString());
            i = stop;
        }
        return out;
    }
    // ---------- applying a unified diff: strict, no fuzz ----------
    static List<String> apply(List<String> a, List<String> hunks) {
        List<String> out = new ArrayList<>(); int pos = 0;
        for (int h = 0; h < hunks.size(); ) {
            String[] hd = hunks.get(h).split(" "); String o = hd[1].substring(1); int c = o.indexOf(',');
            int oStart = Integer.parseInt(c < 0 ? o : o.substring(0, c)), oCount = c < 0 ? 1 : Integer.parseInt(o.substring(c + 1));
            int at = oCount == 0 ? oStart : oStart - (bug("APPLY0") ? 0 : 1);  // 0-based index of the first old line the hunk covers
            while (pos < at) out.add(a.get(pos++));
            for (h++; h < hunks.size() && !hunks.get(h).startsWith("@@"); h++) {
                String line = hunks.get(h); char k = line.charAt(0); String text = line.substring(1);
                if (k == '+') { out.add(text); continue; }
                if (pos >= a.size() || !a.get(pos).equals(text)) throw new IllegalStateException("hunk doesn't apply at line " + (pos + 1));
                if (k == ' ') out.add(text);
                pos++;
            }
        }
        while (pos < a.size()) out.add(a.get(pos++));
        return out;
    }
    static List<String> applyScript(List<String> a, List<Edit> s) {             // the script itself must turn a into b
        List<String> out = new ArrayList<>(); int x = 0;
        for (Edit e : s) switch (e.kind()) {
            case EQ -> { if (!a.get(x).equals(e.text())) throw new IllegalStateException("EQ mismatch"); out.add(e.text()); x++; }
            case DEL -> { if (!a.get(x).equals(e.text())) throw new IllegalStateException("DEL mismatch"); x++; }
            case INS -> out.add(e.text());
        }
        if (x != a.size()) throw new IllegalStateException("script stops early");
        return out;
    }
    static boolean wellFormed(List<Edit> s, List<String> hunks, int ctx) {     // headers match bodies; context is exactly ctx lines (less only at the file's ends); no long context run inside a hunk
        int lead = 0; while (lead < s.size() && s.get(lead).kind() == Kind.EQ) lead++;
        int trail = 0; while (trail < s.size() && s.get(s.size() - 1 - trail).kind() == Kind.EQ) trail++;
        List<List<String>> bodies = new ArrayList<>(); List<String> heads = new ArrayList<>();
        for (String l : hunks) if (l.startsWith("@@")) { heads.add(l); bodies.add(new ArrayList<>()); } else bodies.get(bodies.size() - 1).add(l);
        for (int h = 0; h < bodies.size(); h++) {
            List<String> body = bodies.get(h); int o = 0, nn = 0;
            for (String l : body) { if (l.charAt(0) != '+') o++; if (l.charAt(0) != '-') nn++; }
            String[] hd = heads.get(h).split(" "); String os = hd[1].substring(1), ns = hd[2].substring(1);
            int oc = os.contains(",") ? Integer.parseInt(os.split(",")[1]) : 1, nc = ns.contains(",") ? Integer.parseInt(ns.split(",")[1]) : 1;
            if (oc != o || nc != nn) return false;
            int l = 0; while (l < body.size() && body.get(l).charAt(0) == ' ') l++;
            int t = 0; while (t < body.size() && body.get(body.size() - 1 - t).charAt(0) == ' ') t++;
            if (l != (h == 0 ? Math.min(ctx, lead) : ctx) || t != (h == bodies.size() - 1 ? Math.min(ctx, trail) : ctx)) return false;
            int run = 0; for (String x : body) { run = x.charAt(0) == ' ' ? run + 1 : 0; if (run > 2 * ctx) return false; }
        }
        return true;
    }
    static List<String> lines(String s) { return s.isEmpty() ? List.of() : Arrays.asList(s.split("")); }   // one character = one line, to keep tests short

    // ---------- checks ----------
    static boolean ok(List<String> a, List<String> b) {
        try {
            Result r = myers(a, b); int edits = (int) r.script.stream().filter(e -> e.kind() != Kind.EQ).count();
            return r.d == lcsDistance(a, b) && edits == r.d && applyScript(a, r.script).equals(b) && apply(a, unified(r.script, 3)).equals(b) && wellFormed(r.script, unified(r.script, 3), 3);
        } catch (RuntimeException e) { return false; }
    }
    static List<String> randomLines(Random rnd, int n) { List<String> l = new ArrayList<>(); for (int i = 0; i < n; i++) l.add(String.valueOf((char) ('a' + rnd.nextInt(4)))); return l; }
    static List<String> mutate(Random rnd, List<String> a) {
        List<String> b = new ArrayList<>(a); int edits = rnd.nextInt(5);
        for (int e = 0; e < edits; e++) { int c = rnd.nextInt(3);
            if (c == 0 && !b.isEmpty()) b.remove(rnd.nextInt(b.size())); else if (c == 1) b.add(rnd.nextInt(b.size() + 1), String.valueOf((char) ('a' + rnd.nextInt(5)))); else if (!b.isEmpty()) b.set(rnd.nextInt(b.size()), String.valueOf((char) ('a' + rnd.nextInt(5)))); }
        return b;
    }
    static int randomFailures() {
        Random rnd = new Random(94); int bad = 0;
        for (int i = 0; i < 2_000; i++) {
            List<String> a = randomLines(rnd, rnd.nextInt(25)); List<String> b = rnd.nextBoolean() ? mutate(rnd, a) : randomLines(rnd, rnd.nextInt(25));
            if (!ok(a, b)) bad++;
        }
        return bad;
    }
    static final String[][] TESTS = {
        {"ABCABBA", "CBABAC"}, {"", ""}, {"", "abc"}, {"abc", ""}, {"abc", "abc"}, {"abcdefghij", "abcdXfghij"},
        {"aaaa", "aa"}, {"abc", "cba"}, {"abcdefghijklmnopqrstuvwxyz", "abcdefghijklmnopqrstuvwxyZ"}, {"abcdefghijklmnop", "Xbcdefghijklmnoq"},
        {"xyz", "xaybzc"}, {"aXbXcXd", "abcd"}};
    static int tests() {
        int fails = 0;
        for (String[] t : TESTS) if (!ok(lines(t[0]), lines(t[1]))) fails++;
        return fails;
    }

    public static void main(String[] args) {
        System.out.println("== 1. The classic example: ABCABBA -> CBABAC (one character = one line) ==");
        List<String> a = lines("ABCABBA"), b = lines("CBABAC"); Result r = myers(a, b);
        System.out.println("  shortest edit script: " + r.d + " edits (the LCS table says " + lcsDistance(a, b) + ")");
        int off = a.size() + b.size() + 1;
        for (int d = 1; d < r.trace.size(); d++) {                               // trace.get(d) holds the furthest x per diagonal after round d - 1
            StringJoiner sj = new StringJoiner(" "); int[] v = r.trace.get(d);
            for (int k = -(d - 1); k <= d - 1; k += 2) sj.add("k" + k + ":(" + v[off + k] + "," + (v[off + k] - k) + ")");
            System.out.println("  after d = " + (d - 1) + ": " + sj);
        }
        StringJoiner sc = new StringJoiner(" "); for (Edit e : r.script) sc.add(e.toString()); System.out.println("  script: " + sc);
        System.out.println("  unified diff with 1 line of context:"); for (String l : unified(r.script, 1)) System.out.println("    " + l);
        System.out.println("\n== 2. Hunks: 26 lines, three changes with 10 unchanged lines between them, 3 lines of context ==");
        List<String> big = new ArrayList<>(), big2 = new ArrayList<>(); for (int i = 1; i <= 26; i++) { big.add("line" + i); big2.add(i == 5 ? "LINE5" : "line" + i); } big2.add(15, "new"); big2.remove("line26");
        for (String l : unified(myers(big, big2).script, 3)) System.out.println("    " + l);
        System.out.println("  applying it gives the new file: " + apply(big, unified(myers(big, big2).script, 3)).equals(big2));
        try { List<String> moved = new ArrayList<>(big); moved.set(3, "changed"); apply(moved, unified(myers(big, big2).script, 3)); }
        catch (IllegalStateException e) { System.out.println("  applying it to a file whose line 4 changed: " + e.getMessage()); }
        System.out.println("\n== 3. Tests and random pairs ==");
        System.out.println("  " + (TESTS.length - tests()) + "/" + TESTS.length + " tests pass (each: edits = LCS table's distance, script and unified diff both rebuild the new file)");
        System.out.println("  real design: " + randomFailures() + " of 2,000 random pairs fail");
        Random rs = new Random(94); long steps = 0, dsum = 0, nm = 0;
        for (int i = 0; i < 2_000; i++) { List<String> x = randomLines(rs, rs.nextInt(25)); List<String> y = rs.nextBoolean() ? mutate(rs, x) : randomLines(rs, rs.nextInt(25)); Result q = myers(x, y); steps += q.steps; dsum += q.d; nm += (long) (x.size() + 1) * (y.size() + 1); }
        System.out.printf("  Myers did %,d steps in all, the LCS tables %,d cells; average distance %.2f%n", steps, nm, dsum / 2000.0);
        String[] bugs = {"VSTART", "NOSNAKE", "KSTEP1", "CHOICEFLIP", "BACKK", "SNAKEINDEX", "DMAXSMALL", "MERGECTX", "NOTRAIL", "EMPTYSTART", "APPLY0", "OMITZERO"};
        int caught = 0;
        for (String bg : bugs) { BUGS.add(bg); int t = tests(), f = randomFailures(); BUGS.clear(); if (t > 0 || f > 0) caught++; System.out.printf("  planted bug %-11s %2d tests failed, %,5d of 2,000 random pairs%n", bg, t, f); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. The classic example: ABCABBA -> CBABAC (one character = one line) ==
  shortest edit script: 5 edits (the LCS table says 5)
  after d = 0: k0:(0,0)
  after d = 1: k-1:(0,1) k1:(1,0)
  after d = 2: k-2:(2,4) k0:(2,2) k2:(3,1)
  after d = 3: k-3:(3,6) k-1:(4,5) k1:(5,4) k3:(5,2)
  after d = 4: k-4:(3,7) k-2:(4,6) k0:(5,5) k2:(7,5) k4:(7,3)
  script: -A -B  C +B  A  B -B  A +C
  unified diff with 1 line of context:
    @@ -1,7 +1,6 @@
    -A
    -B
     C
    +B
     A
     B
    -B
     A
    +C

== 2. Hunks: 26 lines, three changes with 10 unchanged lines between them, 3 lines of context ==
    @@ -2,7 +2,7 @@
     line2
     line3
     line4
    -line5
    +LINE5
     line6
     line7
     line8
    @@ -13,6 +13,7 @@
     line13
     line14
     line15
    +new
     line16
     line17
     line18
    @@ -23,4 +24,3 @@
     line23
     line24
     line25
    -line26
  applying it gives the new file: true
  applying it to a file whose line 4 changed: hunk doesn't apply at line 4

== 3. Tests and random pairs ==
  12/12 tests pass (each: edits = LCS table's distance, script and unified diff both rebuild the new file)
  real design: 0 of 2,000 random pairs fail
  Myers did 150,057 steps in all, the LCS tables 388,321 cells; average distance 7.83
  planted bug VSTART      12 tests failed, 2,000 of 2,000 random pairs
  planted bug NOSNAKE      9 tests failed, 1,837 of 2,000 random pairs
  planted bug KSTEP1       7 tests failed, 1,314 of 2,000 random pairs
  planted bug CHOICEFLIP   2 tests failed,   915 of 2,000 random pairs
  planted bug BACKK       11 tests failed, 1,934 of 2,000 random pairs
  planted bug SNAKEINDEX   6 tests failed, 1,474 of 2,000 random pairs
  planted bug DMAXSMALL    1 tests failed,    83 of 2,000 random pairs
  planted bug MERGECTX     0 tests failed,   158 of 2,000 random pairs
  planted bug NOTRAIL      3 tests failed,   590 of 2,000 random pairs
  planted bug EMPTYSTART   1 tests failed,    50 of 2,000 random pairs
  planted bug APPLY0       9 tests failed, 1,713 of 2,000 random pairs
  planted bug OMITZERO     2 tests failed,   107 of 2,000 random pairs
  12/12 planted bugs caught
```

## 8. How the built-in pieces work inside
> **In one line:** `int[]` with an offset for negative diagonals, `clone()` for the trace, `LinkedList.addFirst` for the walk back, `String.equals` for lines, `List.equals` for the checks, and `split("")`.
>
> **Picture:** the tools in the walkers' backpacks.

- **`V` with an offset:** diagonals run from −(N + M) to N + M, so `V[k]` is stored at `v[off + k]` with `off = N + M + 1`; a plain array is O(1) per access. A simple equivalent of the idea:

  ```java
  int[] v = new int[2 * max + 3]; int off = max + 1;
  int get(int k) { return v[off + k]; }        // k may be negative
  ```

- **`int[].clone()`:** a new array with the same values, O(length). The trace clones the whole `V` every round, so memory is O((N + M) × D); real implementations copy only the 2d + 1 entries in use, or use the linear-space version.
- **`LinkedList.addFirst`:** O(1) at the head, so the walk back can build the script from the end without reversing. (An `ArrayList` filled backwards and then reversed works too.)
- **`String.equals`:** compares lengths, then characters; O(line length). Real tools hash every line once and compare hashes (and only then the text), so a comparison is O(1) on average.
- **`List.equals`:** same size and pairwise `equals`, O(n); the checks use it to compare rebuilt files.
- **`String.split("")`:** one string per character (JDK 8+ gives no empty first element); the lab's shorthand for "one character = one line".
- **`Math.min`/`Math.max`:** hunk boundaries at the file's ends.

## 9. Dry run: `ABCABBA` → `CBABAC`
> **In one line:** five waves; the last walker reaches (7, 6) on diagonal 1 in round 5.
>
> **Picture:** the walkers' positions after each wave.

| After round | Furthest points (x, y) per diagonal k | How the new points were reached |
|---|---|---|
| d = 0 | k0 (0, 0) | the virtual start; `A` ≠ `C`, so no free steps |
| d = 1 | k−1 (0, 1), k1 (1, 0) | insert `C` (then `A` ≠ `B`); delete `A` (then `B` ≠ `C`) |
| d = 2 | k−2 (2, 4), k0 (2, 2), k2 (3, 1) | k−2: down from (0, 1) to (0, 2), then `A`=`A`, `B`=`B` slide to (2, 4); k0: V[−1] = 0 < V[1] = 1, so right from (1, 0) to (1, 1), then `B`=`B` slides to (2, 2); k2: right to (2, 0), then `C`=`C` slides to (3, 1) |
| d = 3 | k−3 (3, 6), k−1 (4, 5), k1 (5, 4), k3 (5, 2) | k−3 must come down and k3 must go right (the edge diagonals); k−1 and k1 come from the further neighbour; each then slides |
| d = 4 | k−4 (3, 7), k−2 (4, 6), k0 (5, 5), k2 (7, 5), k4 (7, 3) | (3, 7) is outside the grid (y > M = 6): the plain algorithm doesn't clip the outermost diagonals; the snake loop checks y < M, and all tests and random pairs pass with it |
| d = 5 | k1 reaches (7, 6) | V[0] = 5 < V[2] = 7, so down from (7, 5): insert `C`. Corner reached: D = 5 |

- **The script read back:** `-A -B  C +B  A  B -B  A +C`: delete A, delete B, keep C, insert B, keep A, keep B, delete B, keep A, insert C. 5 edits, 4 lines kept (`C A B A`, an LCS of length 4: 7 + 6 − 2 × 4 = 5).
- **The hunk:** with 1 line of context the whole thing is one hunk, `@@ -1,7 +1,6 @@`, because no gap between changes is longer than 2 lines.
- **The 26-line example:** line 5 is replaced, a line is inserted after line 15, and line 26 is deleted. Between the changes there are 10 unchanged lines, more than 2 × 3, so they make three hunks. The first starts at line 2 (3 lines before line 5) and holds 7 old and 7 new lines; the third, `@@ -23,4 +24,3 @@`, starts at new line 24 because of the insertion earlier.

## 10. Myers against the LCS table, measured
> **In one line:** on similar files Myers' work grows with the file size times the (small) number of edits, while the table grows with the size squared; on unrelated files both are quadratic and the table's simple loop is faster.
>
> **Picture:** walkers who stop as soon as one arrives, against a surveyor who maps every block of the city first.

```java
import java.util.*;

public class DiffTimed {                                                        // LLD Day 94, timed: Myers against the LCS table on big files with few edits, and on unrelated files
    static List<String> file(Random r, int n) { List<String> l = new ArrayList<>(); for (int i = 0; i < n; i++) l.add("line " + r.nextInt(1_000_000)); return l; }
    static List<String> edit(Random r, List<String> a, int edits) { List<String> b = new ArrayList<>(a); for (int e = 0; e < edits; e++) { int c = r.nextInt(3), p = r.nextInt(b.size());
        if (c == 0) b.remove(p); else if (c == 1) b.add(p, "new " + r.nextInt(1_000_000)); else b.set(p, "changed " + r.nextInt(1_000_000)); } return b; }
    static int lcsTwoRows(List<String> a, List<String> b) {                      // the table with two rows: O(n x m) time, O(m) memory, distance only
        int m = b.size(); int[] prev = new int[m + 1], cur = new int[m + 1];
        for (int i = a.size() - 1; i >= 0; i--) { for (int j = m - 1; j >= 0; j--) cur[j] = a.get(i).equals(b.get(j)) ? prev[j + 1] + 1 : Math.max(prev[j], cur[j + 1]); int[] t = prev; prev = cur; cur = t; }
        return a.size() + m - 2 * prev[0];
    }
    static double best(Runnable r, int rounds) { double b = Double.MAX_VALUE; for (int i = 0; i < rounds; i++) { long t0 = System.nanoTime(); r.run(); b = Math.min(b, (System.nanoTime() - t0) / 1e6); } return b; }
    public static void main(String[] args) {
        System.out.println("== Similar files: n lines, 20 random edits (best of 3; ms) ==");
        for (int n : new int[]{2_000, 10_000, 100_000}) {
            Random r = new Random(n); List<String> a = file(r, n), b = edit(r, a, 20);
            DiffLab.Result[] res = new DiffLab.Result[1]; double tm = best(() -> res[0] = DiffLab.myers(a, b), 3);
            String dp;
            if (n <= 10_000) { int[] d = new int[1]; double td = best(() -> d[0] = lcsTwoRows(a, b), 3); if (d[0] != res[0].d) throw new AssertionError("distance differs"); dp = String.format("LCS table %,d cells in %.1f ms", (long) (n + 1) * (b.size() + 1), td); }
            else dp = String.format("LCS table would need %,d cells (not run)", (long) (n + 1) * (b.size() + 1));
            System.out.printf("  n = %,7d: distance %,d | Myers %,d steps in %.2f ms | %s%n", n, res[0].d, res[0].steps, tm, dp);
        }
        System.out.println("== Unrelated files (no line in common): Myers' worst case ==");
        for (int n : new int[]{1_000, 4_000}) {
            Random r = new Random(n + 7); List<String> a = file(r, n), b = new ArrayList<>(); for (String s : file(r, n)) b.add("other " + s);
            DiffLab.Result[] res = new DiffLab.Result[1]; double tm = best(() -> res[0] = DiffLab.myers(a, b), 3);
            int[] d = new int[1]; double td = best(() -> d[0] = lcsTwoRows(a, b), 3); if (d[0] != res[0].d) throw new AssertionError("distance differs");
            System.out.printf("  n = %,5d: distance %,d | Myers %,d steps in %.1f ms, trace %,d arrays | LCS table %,d cells in %.1f ms%n", n, res[0].d, res[0].steps, tm, res[0].trace.size(), (long) (n + 1) * (n + 1), td);
        }
    }
}
```

Real output (JDK 21):

```text
== Similar files: n lines, 20 random edits (best of 3; ms) ==
  n =   2,000: distance 26 | Myers 2,352 steps in 0.94 ms | LCS table 4,008,003 cells in 10.1 ms
  n =  10,000: distance 24 | Myers 10,301 steps in 4.27 ms | LCS table 99,959,995 cells in 526.1 ms
  n = 100,000: distance 26 | Myers 100,352 steps in 34.68 ms | LCS table would need 10,000,400,003 cells (not run)
== Unrelated files (no line in common): Myers' worst case ==
  n = 1,000: distance 2,000 | Myers 2,002,001 steps in 26.8 ms, trace 2,001 arrays | LCS table 1,002,001 cells in 4.3 ms
  n = 4,000: distance 8,000 | Myers 32,008,001 steps in 270.7 ms, trace 8,001 arrays | LCS table 16,008,001 cells in 32.5 ms
```

| Similar files, 20 edits | 2,000 lines | 10,000 lines | 100,000 lines |
|---|---|---|---|
| Myers (ms, best of 3; 7 runs) | 0.78–1.12 | 3.3–4.7 | 31–41 |
| LCS table, two rows (ms) | 9.2–10.4 | 482–541 | not run (10 billion cells) |

- **Similar files:** Myers' steps grew with N (2,352 → 10,301 → 100,352) because D stayed about 25; the table grew with N² (4 million → 100 million cells). That's the normal case for source code under version control.
- **Myers' time at 100,000 lines** (31–41 ms) is mostly the trace: 27 rounds each cloned an array of 400,003 ints (about 43 MB in all) for 100,352 steps of real work. Copying only the live part of `V` would remove that.
- **Unrelated files:** D = 2N, so Myers does about (N + M) × D / 2 steps (32,008,001 at 4,000 lines; 263–279 ms) and its trace held 8,001 arrays of 16,003 ints, about 512 MB. The two-row table did 16 million cells in 30–34 ms with O(M) memory. Diff tools cap the effort for such inputs (GNU diff and git give up on a minimal answer and use a heuristic, as I know them) and say the files are simply different.

## 11. Extensibility: likely follow-ups
> **In one line:** linear memory, faster equality, nicer diffs, words instead of lines, and three-way merge.
>
> **Picture:** new tools for the walkers.

- **Linear space (Myers' "middle snake"):** run the search from both corners at once until they meet, find the middle snake, and recurse on the two halves; O(N + M) memory, still O((N + M) × D) time. This is what GNU diff and git's xdiff do (as I know them).
- **Hash lines first:** map every distinct line to an int once; comparisons become int compares.
- **Trim the common prefix and suffix** before searching: free, and most edits are in the middle of a file.
- **Patience / histogram diff:** match lines that occur exactly once in both files first, then diff between them; produces more readable diffs for moved functions (git `--patience`, `--histogram`).
- **Words and characters:** run the same algorithm on tokens inside a changed hunk to highlight the changed words (`git diff --word-diff`).
- **Ignore whitespace or case:** normalise lines before hashing them; print the originals.
- **Three-way merge:** diff base → ours and base → theirs; take hunks that change different regions, and mark a conflict where both change the same region (`diff3`, git merge).
- **Fuzzy apply:** search for the hunk's context a few lines up or down (offset), and allow ignoring the outermost context lines (fuzz), as GNU patch does.

## 12. Common mistakes
> **In one line:** index slips, parity, ties mistaken for bugs, and quadratic memory.
>
> **Picture:** walkers who miscount the blocks.

- Starting `V` wrong, or forgetting the `k == -d` / `k == d` edge cases (reading outside the reached diagonals).
- Stepping k by 1 instead of 2.
- Walking back with a different neighbour rule from the forward search.
- Saving the trace in a way that loses round d − 1's values (in this lab saving after the round turned out to be safe, because of parity, but copying the wrong array or the same reference every round is not).
- Treating a different-looking diff as a wrong one: compare sizes, not text, with another tool.
- A full (N + 1) × (M + 1) table for big files: 10 billion cells at 100,000 lines.
- Hunk headers: 0-based starts, `,0` dropped, or an empty side pointing at the wrong line.
- Applying hunks without checking context, or after an earlier hunk shifted the lines without tracking the offset.

## 13. Every-corner checklist
> **In one line:** what to test before you trust a diff tool.
>
> **Picture:** the city inspector's list.

- [ ] Both files empty; one empty; identical files.
- [ ] Change at the first line, at the last line, and of the only line.
- [ ] Repeated lines (`aaaa` → `aa`): many ties.
- [ ] Unrelated files (D = N + M).
- [ ] A reversed file (`abc` → `cba`).
- [ ] Changes exactly 2 × context apart (one hunk) and 2 × context + 1 apart (two hunks).
- [ ] Insertions at the top (`-0,0`) and at the bottom.
- [ ] Apply after the old file changed (must refuse); apply twice (must refuse the second time).
- [ ] Lines differing only in trailing spaces or line endings (`\r\n`).
- [ ] No newline at the end of the file (GNU prints `\ No newline at end of file`).

## 14. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **What does a diff compute?** A shortest edit script: the fewest line deletions and insertions, equivalently a longest common subsequence kept.
2. **How does Myers' algorithm work?** Breadth-first over the number of edits d: for each diagonal keep the furthest x reachable with d edits, extend from the better neighbour by one edit, then slide along equal lines; stop when the corner is reached.
3. **Complexity?** O((N + M) × D) time; O(N + M) memory with the middle-snake version (the simple trace is O((N + M) × D)).
4. **Why is it faster than the LCS table?** Real diffs have small D; the table always does N × M work (here 482–541 ms against 3.3–4.7 ms for Myers at 10,000 lines).
5. **Why do git and my tool show different diffs?** Many shortest scripts exist; tools break ties and post-process differently. The sizes are equal.
6. **What do the hunk header numbers mean?** Start line and line count in the old and new file; a count of 0 means nothing on that side, and the start is then the line before.
7. **How does `patch` place a hunk?** At its start line, checking the context and removed lines; GNU patch also tries nearby offsets and can ignore outer context (fuzz).
8. **How would you diff two 1 GB logs?** Hash lines, trim common prefix and suffix, linear-space Myers or patience on unique lines; cap the effort and fall back to "files differ" in a region.
9. **How would you show changed words?** Diff the lines first, then diff the words of each changed pair of lines.
10. **How does three-way merge use diff?** Diff base against both sides; non-overlapping hunks merge cleanly, overlapping ones are conflicts.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Our diff tool runs out of memory on big generated files."** The trace or a full table is quadratic; use the middle-snake version, trim prefix and suffix, and cap the effort.
2. **"A patch fails to apply although the change looks right."** The context changed (someone edited nearby) or line endings differ; check with `--dry-run`, regenerate the diff, or allow fuzz.
3. **"Our code review tool shows a function as deleted and re-added."** Ties and repeated lines (`}` and blank lines) confuse plain Myers; try patience or histogram diff.
4. **"Diffs of minified JSON are one giant hunk."** Everything is on one line; diff a pretty-printed copy or at token level.
5. **"Two engineers' diffs of the same files differ."** Different tools or options; compare edit counts, not text.
6. **"Insertions at the top of a file appear one line too low after applying."** The empty-side rule in the header (`-0,0`) is wrong in the generator or the applier.
7. **"Diff is slow on two completely different files."** That's Myers' worst case (D = N + M); detect a low similarity early and print the files as replaced.

## 16. Quick revision
> **In one line:** the summary to read the night before.

- Edit graph: right = delete, down = insert, diagonal (equal lines) = free; shortest path = shortest edit script = N + M − 2 × LCS.
- Myers: for d = 0…N + M, for k = −d…d step 2: down from k + 1 if k = −d or (k ≠ d and V[k − 1] < V[k + 1]), else right from k − 1; snake; stop at the corner.
- Walk back through saved copies of V with the same rule.
- O((N + M) × D) time; linear memory with the middle snake.
- Hunks: 3 lines of context, merge gaps ≤ 6, headers 1-based, `,1` omitted, empty side = line before.
- Apply strictly: check context and removed lines.
- Here: 0 of 2,000 random pairs failed, 12/12 bugs caught; 10,000 similar lines 3.3–4.7 ms (Myers) vs 482–541 ms (table); same counts as GNU `diff --minimal` on 500 of 500.
