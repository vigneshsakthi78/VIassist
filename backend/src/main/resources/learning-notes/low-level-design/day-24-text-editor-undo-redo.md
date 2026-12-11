# Day 24: Design a Text Editor with Undo/Redo (a piece table for storage, the Command pattern with execute/undo, a composite command for replace-all, two stacks for undo and redo, merging typed characters into word-sized undo steps, cursor restore, a bounded history, checked against a snapshot model on 2,000 random runs)

**Goal:** design the core of a text editor the way LLD rounds expect: text lives in a **piece table** (the original text plus an append-only buffer, so typing never shifts the whole document), every change is a **Command** object that can **execute** and **undo** itself, undo and redo are **two stacks** (a new edit clears redo), typing is **merged into word-sized steps**, "replace all" is **one composite step**, and undo puts the **cursor** back where it was. Proved with 13 tests, including 2,000 random edit/undo/redo runs compared after every operation with a plain-string snapshot model, and 6 mutants.

**Run:** `java TextEditorLld.java` on JDK 21 (about 1 second). **Practice set:** [Day 24 practice problems](day-24-practice-problems.md). Related: [Day 3 design patterns](day-03-design-patterns-for-lld.md) (Command, Composite, Memento), [system design Day 21 collaborative editing](../system-design/day-21-collaborative-editing-google-docs.md) (what changes when many people edit), [Day 16 logger](day-16-logger-framework.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 5 Dec 2026; its real output is pasted under it (it was also run 6 more times with the same result: 13/13 tests passed, all 6 mutants killed). The small `CopyCost` program in §8 was also run.

---

## 1. Words you need today
> **In one line:** the editor vocabulary this design uses.
>
> **Picture:** a notebook, a pencil, an eraser, and a list of everything you did so you can take it back.

| Word | Meaning |
|---|---|
| buffer | the place where text is stored |
| piece table | the text described as a list of pieces, each pointing to a slice of the **original** text or of an **add** buffer where all typed text is appended |
| piece | (which buffer, start, length) |
| cursor | the position between two characters where typing goes (0 = before the first character) |
| Command pattern | each action is an object with `execute()` and `undo()` |
| undo stack / redo stack | done commands (newest on top) / undone commands waiting to be redone |
| composite command | a command made of several commands that undo together, in reverse order |
| coalescing (merging) | joining consecutive typed characters into one undo step |
| Memento | saving a snapshot of state to restore later (the alternative to Command for undo) |
| bounded history | keeping only the newest N undo steps to cap memory |
| gap buffer | another editor structure: one array with a movable empty gap at the cursor |
| rope | another structure: a balanced tree of string chunks |

## 2. Requirements
> **In one line:** agree on the rules before writing classes.
>
> **Picture:** the rule card stuck on the side of the notebook.

Functional:
1. Open a document with some text; the cursor starts at the end.
2. Type characters at the cursor; backspace; delete a range; move the cursor.
3. Undo and redo any number of steps; a new edit after undo discards the redo steps.
4. Typing a word (and the space after it) is one undo step; moving the cursor or deleting ends the step.
5. Replace all occurrences of a string, undone as one step.
6. Undo puts the cursor back where it was before that step.
7. Keep at most N undo steps (oldest dropped first).
8. Reject edits outside the text.

Non-functional: each keystroke is fast even in a large document; memory for history is bounded; easy to add new commands (bold, indent, paste).

Out of scope (say so): rendering, line wrapping, multiple users (that's system design Day 21), files and autosave.

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the paper, the actions, and the person holding the pencil.

| Class | Job |
|---|---|
| `PieceTable` | stores text; `insert`, `delete` (returns what it removed), `substring`, `text` |
| `PieceTable.Piece` | one slice: which buffer, start, length |
| `Command` (interface) | `execute(editor)` and `undo(editor)` |
| `Insert`, `Delete` | the two basic edits; each remembers what it needs to undo (the position, the removed text, the cursor before) |
| `Composite` | a list of commands executed in order and undone in reverse |
| `Editor` | cursor, undo/redo stacks, typing-run state; turns user actions into commands |

## 4. Class diagram
> **In one line:** an editor that owns a piece table and two stacks of commands.
>
> **Picture:** a desk with one notebook and two trays of action cards.

```text
Editor ──has──> PieceTable ──has──> List<Piece>(add?, start, len), String original, StringBuilder addBuf
   │
   ├── Deque<Command> undo   (top = newest)
   ├── Deque<Command> redo
   └── cursor, typingRun, lastWasSpace, maxHistory

«interface» Command { execute(Editor); undo(Editor) }
      ├── Insert(pos, text, cursorBefore)
      ├── Delete(pos, n, cursorBefore, removed)
      └── Composite(parts: List<Command>)
```

## 5. APIs
> **In one line:** the buttons on the keyboard and the Edit menu.
>
> **Picture:** the keys you'd actually press.

```text
void    type(char) / type(String)     -> insert at the cursor (merged into word-sized steps)
void    backspace()                    -> delete the character before the cursor
void    deleteRange(from, to)          -> delete [from, to)
void    moveTo(pos)                    -> move the cursor (clamped to the text)
int     replaceAll(find, with)         -> non-overlapping, left to right; one undo step; returns the count
boolean undo() / redo()                -> false when there is nothing to undo/redo
String  text()
```

## 6. The key design decisions
> **In one line:** five choices carry the whole design.
>
> **Picture:** five rules written on the notebook's cover.

1. **Piece table, not one string.** Inserting into the middle of a `StringBuilder` shifts every character after it; a piece table appends the typed text to the add buffer and splits one piece, so the original text is never copied (§8 counts the difference).
2. **Command, not snapshots.** Each command stores only what it needs to reverse itself (a delete stores the removed text), so history costs memory proportional to the edits, not to the document size times the number of steps. Snapshots (Memento) are simpler but cost a full copy per step, unless the storage is immutable and shared (a persistent rope).
3. **Two stacks.** Undo pops from `undo` and pushes onto `redo`; redo does the reverse; **any new edit clears `redo`**, because the "future" it described no longer exists.
4. **Merge typing.** Users expect undo to remove a word, not one letter. A typed character joins the previous `Insert` if the typing run is still going, the cursor is right after that insert, and it doesn't start a new word (a letter after a space). Moves, deletes, undo and redo end the run.
5. **Composite for multi-part edits.** Replace-all is a delete + insert per hit, wrapped in one `Composite`, undone in reverse order, so one undo restores everything.

## 7. The full program
> **In one line:** the whole design, a demo, 13 tests and 6 mutants in one file.
>
> **Picture:** the working notebook on the table.

```java
import java.util.*;                                                      // ArrayList, ArrayDeque, Deque, Random ...
import java.util.function.*;                                             // Supplier, Predicate

public class TextEditorLld {
    // ---------- storage: a piece table (original text + an append-only "add" buffer + a list of pieces) ----------
    static class PieceTable {
        record Piece(boolean add, int start, int len) {}                  // a slice of one of the two buffers
        final String original; final StringBuilder addBuf = new StringBuilder(); final List<Piece> pieces = new ArrayList<>(); int length;
        PieceTable(String text) { original = text; if (!text.isEmpty()) pieces.add(new Piece(false, 0, text.length())); length = text.length(); }

        int splitAt(int pos) {                                            // make a piece boundary at pos; return the index of the first piece at or after pos
            int at = 0;
            for (int i = 0; i < pieces.size(); i++) {
                Piece p = pieces.get(i);
                if (pos == at) return i;
                if (pos < at + p.len()) {                                 // pos falls inside piece i: cut it in two
                    int left = pos - at;
                    pieces.set(i, new Piece(p.add(), p.start(), left));
                    pieces.add(i + 1, new Piece(p.add(), p.start() + left, p.len() - left));
                    return i + 1;
                }
                at += p.len();
            }
            return pieces.size();                                         // pos == length: the end
        }
        void insert(int pos, String s) {
            if (pos < 0 || pos > length) throw new IndexOutOfBoundsException("insert at " + pos);
            if (s.isEmpty()) return;
            int i = splitAt(pos); pieces.add(i, new Piece(true, addBuf.length(), s.length())); addBuf.append(s); length += s.length(); // text is never copied or moved
        }
        String delete(int pos, int n) {                                   // returns the removed text (needed for undo)
            if (pos < 0 || n < 0 || pos + n > length) throw new IndexOutOfBoundsException("delete " + pos + "+" + n);
            String removed = substring(pos, pos + n);
            int i = splitAt(pos), j = splitAt(pos + n);
            for (int k = i; k < j; k++) pieces.remove(i);                 // drop the whole pieces between the two cuts
            length -= n; return removed;
        }
        String substring(int from, int to) {
            StringBuilder sb = new StringBuilder(); int at = 0;
            for (Piece p : pieces) {
                int a = Math.max(from, at), b = Math.min(to, at + p.len());
                if (a < b) { CharSequence buf = p.add() ? addBuf : original; sb.append(buf, p.start() + a - at, p.start() + b - at); }
                at += p.len(); if (at >= to) break;
            }
            return sb.toString();
        }
        String text() { return substring(0, length); }
    }

    // ---------- commands: each edit knows how to do and undo itself ----------
    interface Command { void execute(Editor e); void undo(Editor e); }
    static final class Insert implements Command {
        final int pos; String text; final int cursorBefore;
        Insert(int pos, String text, int cursorBefore) { this.pos = pos; this.text = text; this.cursorBefore = cursorBefore; }
        public void execute(Editor e) { e.doc.insert(pos, text); e.cursor = pos + text.length(); }
        public void undo(Editor e) { e.doc.delete(pos, text.length()); e.cursor = cursorBefore; }
    }
    static final class Delete implements Command {
        final int pos, n, cursorBefore; String removed;
        Delete(int pos, int n, int cursorBefore) { this.pos = pos; this.n = n; this.cursorBefore = cursorBefore; }
        public void execute(Editor e) { removed = e.doc.delete(pos, n); e.cursor = pos; }
        public void undo(Editor e) { e.doc.insert(pos, removed); e.cursor = cursorBefore; }   // put back exactly what was removed
    }
    static final class Composite implements Command {                    // several edits that undo as one step (e.g. replace all)
        final List<Command> parts = new ArrayList<>();
        public void execute(Editor e) { for (Command c : parts) c.execute(e); }
        public void undo(Editor e) { for (int i = parts.size() - 1; i >= 0; i--) parts.get(i).undo(e); } // reverse order
    }

    // ---------- the editor: cursor, undo/redo stacks, typing merged into words ----------
    static class Editor {
        final PieceTable doc; int cursor; final int maxHistory;
        final Deque<Command> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
        boolean typingRun;                                                // true while consecutive typed characters may merge into one undo step
        boolean lastWasSpace;                                             // the previous typed character was whitespace
        Editor(String text, int maxHistory) { doc = new PieceTable(text); cursor = text.length(); this.maxHistory = maxHistory; }

        void record(Command c) {
            undo.push(c); clearRedo();                                    // a new edit makes the old "future" impossible
            if (undo.size() > maxHistory) dropOldest();
        }
        void clearRedo() { redo.clear(); }
        void dropOldest() { undo.removeLast(); }                         // the bottom of the stack is the oldest edit
        boolean merges(char ch) {                                        // merge into the previous Insert if typing continues the same word
            boolean newWord = lastWasSpace && !Character.isWhitespace(ch);  // "hello " is one step; the 'w' of "world" starts the next
            return typingRun && !newWord && !undo.isEmpty() && undo.peek() instanceof Insert last && last.pos + last.text.length() == cursor;
        }
        void type(char ch) {
            if (merges(ch)) { Insert last = (Insert) undo.peek(); doc.insert(cursor, String.valueOf(ch)); last.text += ch; cursor++; clearRedo(); }
            else { Command c = new Insert(cursor, String.valueOf(ch), cursor); c.execute(this); record(c); }
            typingRun = true; lastWasSpace = Character.isWhitespace(ch);
        }
        void type(String s) { for (char ch : s.toCharArray()) type(ch); }
        void backspace() { if (cursor == 0) return; Command c = new Delete(cursor - 1, 1, cursor); c.execute(this); record(c); typingRun = false; }
        void deleteRange(int from, int to) { if (from >= to) return; Command c = new Delete(from, to - from, cursor); c.execute(this); record(c); typingRun = false; }
        void moveTo(int pos) { cursor = Math.max(0, Math.min(doc.length, pos)); typingRun = false; }   // moving the cursor ends a typing run
        int replaceAll(String find, String with) {
            if (find.isEmpty()) return 0;
            String t = doc.text(); List<Integer> hits = new ArrayList<>();
            for (int i = t.indexOf(find); i >= 0; i = t.indexOf(find, i + find.length())) hits.add(i);   // non-overlapping, left to right
            if (hits.isEmpty()) return 0;
            Composite all = new Composite(); int shift = 0, cur = cursor;
            for (int h : hits) {                                          // positions move as earlier replacements change the length
                int p = h + shift;
                all.parts.add(new Delete(p, find.length(), cur)); all.parts.add(new Insert(p, with, p));
                shift += with.length() - find.length(); cur = p + with.length();
            }
            int before = cursor; all.execute(this); record(all); cursor = Math.min(before, doc.length); typingRun = false;
            return hits.size();
        }
        boolean undo() { if (undo.isEmpty()) return false; Command c = undo.pop(); c.undo(this); redo.push(c); typingRun = false; return true; }
        boolean redo() { if (redo.isEmpty()) return false; Command c = redo.pop(); c.execute(this); undo.push(c); typingRun = false; return true; }
        String text() { return doc.text(); }
        String show() { String t = text(); return "\"" + t.substring(0, cursor) + "|" + t.substring(cursor) + "\""; }
    }

    // ---------- mutants: each breaks one rule ----------
    static class RedoSurvivesEdits extends Editor { RedoSurvivesEdits(String t, int m) { super(t, m); } void clearRedo() { } }
    static class DropsNewest extends Editor { DropsNewest(String t, int m) { super(t, m); } void dropOldest() { undo.removeFirst(); } }
    static class MergesAcrossMoves extends Editor { MergesAcrossMoves(String t, int m) { super(t, m); }
        boolean merges(char ch) { return !undo.isEmpty() && undo.peek() instanceof Insert last && !(lastWasSpace && !Character.isWhitespace(ch)) && last.pos + last.text.length() <= doc.length; } } // ignores cursor moves
    static class ReplaceStepByStep extends Editor { ReplaceStepByStep(String t, int m) { super(t, m); }
        int replaceAll(String f, String w) { int n = 0; for (int i = text().indexOf(f); !f.isEmpty() && i >= 0; i = text().indexOf(f, i + w.length())) { int c = cursor; Command d = new Delete(i, f.length(), c); d.execute(this); record(d); Command in = new Insert(i, w, i); in.execute(this); record(in); n++; } return n; } }
    static class SplitOffByOne extends Editor { SplitOffByOne(String t, int m) { super(t, m); }
        void type(char ch) { super.type(ch); if (doc.pieces.size() > 2 && ch == 'z') { var p = doc.pieces.get(0); doc.pieces.set(0, new PieceTable.Piece(p.add(), p.start(), Math.max(0, p.len() - 1))); doc.length--; } } } // corrupts a piece when a 'z' is typed
    static class CursorNotRestored extends Editor { CursorNotRestored(String t, int m) { super(t, m); }
        boolean undo() { int c = cursor; boolean r = super.undo(); cursor = Math.min(c, doc.length); return r; } }

    interface Factory { Editor make(String text, int maxHistory); }
    // ---------- a slow, obviously-right model: plain strings and a list of (before, after) snapshots ----------
    record Step(String beforeText, int beforeCursor, String afterText, int afterCursor) {}
    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); String t = r.nextBoolean() ? "" : "hello world"; int c = t.length();
        Editor e = f.make(t, 1_000); List<Step> steps = new ArrayList<>(); int done = 0;   // steps[0..done) can be undone, steps[done..) redone
        boolean run = false, lastSpace = false; int runEnd = -1; String alphabet = "abcz ";
        for (int k = 0; k < 60; k++) {
            int op = r.nextInt(7);
            switch (op) {
                case 0, 1 -> {
                    char ch = alphabet.charAt(r.nextInt(alphabet.length())); boolean ws = ch == ' ';
                    String nt = t.substring(0, c) + ch + t.substring(c); boolean merge = run && c == runEnd && !(lastSpace && !ws) && done > 0;
                    if (merge) { Step last = steps.get(done - 1); steps.set(done - 1, new Step(last.beforeText(), last.beforeCursor(), nt, c + 1)); }
                    else { steps.subList(done, steps.size()).clear(); steps.add(new Step(t, c, nt, c + 1)); done++; }
                    t = nt; c++; run = true; runEnd = c; lastSpace = ws; e.type(ch);
                }
                case 2 -> { if (c > 0) { String nt = t.substring(0, c - 1) + t.substring(c); steps.subList(done, steps.size()).clear(); steps.add(new Step(t, c, nt, c - 1)); done++; t = nt; c--; run = false; } e.backspace(); }
                case 3 -> { int a = r.nextInt(t.length() + 1), b = r.nextInt(t.length() + 1), lo = Math.min(a, b), hi = Math.max(a, b);
                            if (lo < hi) { String nt = t.substring(0, lo) + t.substring(hi); steps.subList(done, steps.size()).clear(); steps.add(new Step(t, c, nt, lo)); done++; t = nt; c = lo; run = false; }
                            e.deleteRange(lo, hi); }
                case 4 -> { c = r.nextInt(t.length() + 1); run = false; e.moveTo(c); }
                case 5 -> { boolean did = e.undo(); if (did != (done > 0)) return false; if (did) { Step st = steps.get(--done); t = st.beforeText(); c = st.beforeCursor(); run = false; } }
                case 6 -> { boolean did = e.redo(); if (did != (done < steps.size())) return false; if (did) { Step st = steps.get(done++); t = st.afterText(); c = st.afterCursor(); run = false; } }
            }
            if (!e.text().equals(t) || e.cursor != c) return false;      // text and cursor must match the model after every operation
        }
        return true;
    }

    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (IndexOutOfBoundsException e) { return true; } }
    static final Map<String, Predicate<Factory>> TESTS = new LinkedHashMap<>();
    static {
        TESTS.put("typing a word and its space is one undo step", f -> { Editor e = f.make("", 100); e.type("hello world"); e.undo(); return e.text().equals("hello ") && e.undo() && e.text().isEmpty() && !e.undo(); });
        TESTS.put("moving the cursor ends a typing run", f -> { Editor e = f.make("", 100); e.type("ab"); e.moveTo(0); e.type("x"); e.undo(); return e.text().equals("ab"); });
        TESTS.put("undo then redo gives the same text and cursor", f -> { Editor e = f.make("abc", 100); e.moveTo(1); e.type("XY"); e.undo(); e.redo(); return e.text().equals("aXYbc") && e.cursor == 3; });
        TESTS.put("a new edit clears redo", f -> { Editor e = f.make("abc", 100); e.backspace(); e.undo(); e.moveTo(0); e.type("Q"); return !e.redo() && e.text().equals("Qabc"); });
        TESTS.put("undo restores the cursor to where it was", f -> { Editor e = f.make("hello", 100); e.moveTo(2); e.deleteRange(0, 5); e.undo(); return e.text().equals("hello") && e.cursor == 2; });
        TESTS.put("delete undo puts back exactly the removed text", f -> { Editor e = f.make("the quick brown fox", 100); e.deleteRange(4, 10); e.undo(); return e.text().equals("the quick brown fox"); });
        TESTS.put("replace all is one undo step", f -> { Editor e = f.make("cat and cat and cat", 100); int n = e.replaceAll("cat", "dog"); boolean mid = e.text().equals("dog and dog and dog"); e.undo(); return n == 3 && mid && e.text().equals("cat and cat and cat"); });
        TESTS.put("replace all handles longer and shorter replacements", f -> { Editor e = f.make("aXbXc", 100); e.replaceAll("X", "--"); boolean a = e.text().equals("a--b--c"); e.replaceAll("--", ""); return a && e.text().equals("abc"); });
        TESTS.put("history keeps only the newest N steps", f -> { Editor e = f.make("", 2); e.type("a b c"); int n = 0; while (e.undo()) n++; return n == 2 && e.text().equals("a "); });
        TESTS.put("backspace at the start does nothing", f -> { Editor e = f.make("abc", 100); e.moveTo(0); e.backspace(); return e.text().equals("abc") && !e.undo(); });
        TESTS.put("piece table: inserts in the middle never copy the original", f -> { Editor e = f.make("0123456789", 100); e.moveTo(5); e.type("ab"); e.moveTo(0); e.type("z"); return e.text().equals("z01234ab56789") && e.doc.original.equals("0123456789"); });
        TESTS.put("out-of-range edits are rejected", f -> { PieceTable p = new PieceTable("abc"); return throwsIt(() -> p.insert(4, "x")) && throwsIt(() -> p.delete(2, 2)) && p.text().equals("abc"); });
        TESTS.put("2,000 random edit/undo/redo runs match a snapshot model", f -> { for (long s = 0; s < 2_000; s++) if (!randomRun(f, s)) return false; return true; });
    }
    static int failures(Factory f, boolean print) {
        int bad = 0; for (var t : TESTS.entrySet()) { boolean ok; try { ok = t.getValue().test(f); } catch (RuntimeException ex) { ok = false; } if (!ok) bad++; if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); } return bad;
    }

    public static void main(String[] args) {
        Editor e = new Editor("", 100);
        e.type("Hello wrld"); System.out.println("typed:            " + e.show() + "  undo steps: " + e.undo.size());
        e.moveTo(7); e.type("o");  System.out.println("fixed a typo:     " + e.show());
        e.moveTo(e.doc.length); e.type("! Hello again"); System.out.println("more typing:      " + e.show());
        System.out.println("replaced " + e.replaceAll("Hello", "Hi") + ":       " + e.show());
        e.undo(); System.out.println("undo:             " + e.show());
        e.undo(); e.undo(); System.out.println("undo x2:          " + e.show());
        e.redo(); System.out.println("redo:             " + e.show());
        System.out.println("pieces: " + e.doc.pieces.size() + ", add buffer: \"" + e.doc.addBuf + "\"");
        System.out.println("tests on the real design:");
        Factory real = Editor::new; int bad = failures(real, true); System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed");
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> m = new LinkedHashMap<>();
        m.put("redo survives new edits", RedoSurvivesEdits::new); m.put("history drops the newest step", DropsNewest::new); m.put("typing merges across cursor moves", MergesAcrossMoves::new);
        m.put("replace all is many undo steps", ReplaceStepByStep::new); m.put("piece length off by one", SplitOffByOne::new); m.put("undo leaves the cursor where it is", CursorNotRestored::new);
        for (var en : m.entrySet()) System.out.println("  " + en.getKey() + ": " + (failures(en.getValue(), false) > 0 ? "killed" : "SURVIVED"));
    }
}
```

Real output (JDK 21):

```text
typed:            "Hello wrld|"  undo steps: 2
fixed a typo:     "Hello wo|rld"
more typing:      "Hello world! Hello again|"
replaced 2:       "Hi world! Hi again|"
undo:             "Hello world! Hello again|"
undo x2:          "Hello world! |"
redo:             "Hello world! Hello |"
pieces: 10, add buffer: "Hello wrldo! Hello againHiHiHelloHelloHello "
tests on the real design:
  pass  typing a word and its space is one undo step
  pass  moving the cursor ends a typing run
  pass  undo then redo gives the same text and cursor
  pass  a new edit clears redo
  pass  undo restores the cursor to where it was
  pass  delete undo puts back exactly the removed text
  pass  replace all is one undo step
  pass  replace all handles longer and shorter replacements
  pass  history keeps only the newest N steps
  pass  backspace at the start does nothing
  pass  piece table: inserts in the middle never copy the original
  pass  out-of-range edits are rejected
  pass  2,000 random edit/undo/redo runs match a snapshot model
  13/13 passed
mutants (each must be killed):
  redo survives new edits: killed
  history drops the newest step: killed
  typing merges across cursor moves: killed
  replace all is many undo steps: killed
  piece length off by one: killed
  undo leaves the cursor where it is: killed
```

## 8. How the built-in pieces work inside
> **In one line:** what each library call does underneath, an equivalent written by hand, and its cost.
>
> **Picture:** the pencil sharpener with its cover off.

Why not just a `StringBuilder`, and the undo stack in action:

```java
import java.util.*;                                                      // ArrayDeque, Random

public class CopyCost {                                                 // why editors don't keep the text in one String/StringBuilder
    public static void main(String[] args) {
        int n = 1_000_000, edits = 1_000; Random r = new Random(24);
        long sbMoved = 0, len = n;                                       // StringBuilder.insert shifts every character after the position
        long pieceOps = 0; int pieces = 1;                               // piece table: split one piece + add one piece; text never moves
        for (int i = 0; i < edits; i++) {
            long pos = (long) (r.nextDouble() * len);
            sbMoved += len - pos; len += 1;
            pieces += 2; pieceOps += pieces;                             // a list insert shifts piece entries (an ArrayList of small records here)
        }
        System.out.printf("1,000 one-character inserts at random places in a 1,000,000-character document:%n");
        System.out.printf("  StringBuilder: about %,d characters shifted (average %,d per keystroke)%n", sbMoved, sbMoved / edits);
        System.out.printf("  piece table  : 0 characters shifted; at most %,d piece-list entries shifted in total (%,d pieces at the end)%n", pieceOps, pieces);
        System.out.println("  (real editors keep pieces in a balanced tree, so each edit is O(log pieces))");

        Deque<String> stack = new ArrayDeque<>();                        // ArrayDeque used as the undo stack
        stack.push("type 'Hello '"); stack.push("type 'wrld'"); stack.push("backspace");
        System.out.println("undo stack top=" + stack.peek() + ", oldest=" + stack.peekLast() + ", size=" + stack.size());
        stack.removeLast(); System.out.println("after dropping the oldest: " + stack);
    }
}
```

Real output (JDK 21):

```text
1,000 one-character inserts at random places in a 1,000,000-character document:
  StringBuilder: about 502,763,191 characters shifted (average 502,763 per keystroke)
  piece table  : 0 characters shifted; at most 1,002,000 piece-list entries shifted in total (2,001 pieces at the end)
  (real editors keep pieces in a balanced tree, so each edit is O(log pieces))
undo stack top=backspace, oldest=type 'Hello ', size=3
after dropping the oldest: [backspace, type 'wrld']
```

| Call | What it does inside | Equivalent by hand | Cost |
|---|---|---|---|
| `StringBuilder.insert(i, s)` | grows the array if needed (about doubling), shifts chars i..end right with `System.arraycopy`, copies s in | loop moving each char right | O(length − i + \|s\|) |
| `StringBuilder.append(cs, start, end)` | copies chars start..end−1 of `cs` to the end | loop with `charAt` | O(end − start) |
| `ArrayList.add(i, x)` / `remove(i)` | shifts later elements by one with `System.arraycopy` | loop | O(size − i) |
| `ArrayDeque.push / pop / peek` | `push` = `addFirst`, `pop` = `removeFirst`, `peek` = `peekFirst` on a circular array (head index moves) | `a[--head & mask] = x` | O(1) amortised |
| `ArrayDeque.removeLast` | removes at the tail index: the **oldest** entry when used as a stack | `a[--tail & mask]` | O(1) |
| `Deque.clear()` | nulls out the used slots so the GC can free the commands | loop setting null | O(size) |
| `x instanceof Insert last` | type test + cast + new variable in one step (pattern matching, Java 16+) | `if (x instanceof Insert) { Insert last = (Insert) x; ... }` | O(1) |
| `String.indexOf(s, from)` | scans for the first char match, then compares the rest (simple search) | nested loops | O(n·m) worst case, usually near O(n) |
| `List.subList(a, b).clear()` | a view on the list; `clear` removes that range from the backing list in one shift | `for (k = b - 1; k >= a; k--) list.remove(k)` | O(size − a) |
| `Character.isWhitespace(c)` | Unicode check (space, tab, newline, and other space separators except no-break spaces) | `c == ' ' \|\| c == '\t' \|\| c == '\n' ...` | O(1) |
| record `Piece` | generated constructor, accessors, `equals`/`hashCode`/`toString` | write them by hand | O(1) |

Costs of the design: `splitAt` walks the piece list (O(pieces)); with a balanced tree keyed by text offset it becomes O(log pieces). Redo re-appends the inserted text to the add buffer (the demo's add buffer shows `Hello` repeated); a refinement is to let `Insert` remember its piece and reuse it.

## 9. Dry run of the demo
> **In one line:** follow the first lines of output by hand.
>
> **Picture:** tracing the pencil on the page.

| Step | What the code does | Undo stack (top first) | Text and cursor |
|---|---|---|---|
| type "Hello wrld" | H new step; e,l,l,o,space merge; w follows a space → new step; r,l,d merge | ["wrld"], ["Hello "] | `Hello wrld\|` (2 steps) |
| moveTo(7), type "o" | the move ends the run → a new Insert at 7 | ["o"@7], ... | `Hello wo\|rld` |
| moveTo(end), type "! Hello again" | "! " one step, "Hello " one step, "again" one step | ["again"], ["Hello "], ["! "], ... | `Hello world! Hello again\|` |
| replaceAll("Hello", "Hi") | hits at 0 and 13; parts: Delete(0,5), Insert(0,"Hi"), Delete(10,5) (13 − 3 shift), Insert(10,"Hi"); one Composite; cursor clamped to the old position | [Composite], ... | `Hi world! Hi again\|` |
| undo | Composite undone in reverse: un-insert at 10, re-insert "Hello" at 10, un-insert at 0, re-insert "Hello" at 0 | ["again"], ... | `Hello world! Hello again\|` |
| undo ×2 | removes "again", then "Hello " | ["! "], ... | `Hello world! \|` |
| redo | re-executes Insert("Hello ") | ["Hello "], ... | `Hello world! Hello \|` |

## 10. Concurrency
> **In one line:** an editor is single-threaded by design; other threads talk to it through a queue.
>
> **Picture:** only one person holds the pencil; others pass notes.

- Key presses, undo and redo run on one UI thread (Swing's event dispatch thread, a browser's main thread), so the editor needs no locks; that's a design choice, not an accident.
- Background work (spell check, autosave, syntax highlighting) reads a **snapshot**: a piece table is cheap to snapshot because buffers are append-only; copy the piece list (or share an immutable tree) and the background thread can read it while typing continues.
- Changes from background threads (e.g. "apply formatting") are posted to the UI thread as commands, so they also go through undo.
- Many users editing the same document is a different problem: positions shift under each other (OT/CRDT, system design Day 21).

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up should touch one or two classes.
>
> **Picture:** adding a new tool to the pencil case.

| Follow-up | Change |
|---|---|
| "Bold / italic" | a style layer: runs of (start, length, style) adjusted on insert/delete; a `SetStyle` command stores old styles for undo |
| "Paste" | one `Insert` with the whole clipboard text (one undo step) |
| "Undo by time (go back 5 minutes)" | timestamp each command; undo while the top is newer than the target |
| "Undo a selection only" | hard in general (later edits depend on it); usually offered only as "revert this block" creating a new command |
| "Save memory on huge histories" | bounded history (done), or compress old steps into one snapshot |
| "Very large files" | load the original lazily from disk (the piece table only stores offsets into it) |
| "Line numbers" | store line-break counts per piece (or in tree nodes) to find line k quickly |

## 12. Common mistakes
> **In one line:** the traps that make undo surprising.
>
> **Picture:** potholes on the road, painted bright yellow.

1. Not clearing redo after a new edit (redo then applies to text it was never made for).
2. A delete command that doesn't remember the removed text (it can't be undone).
3. Undoing a composite in forward order (positions no longer match).
4. One undo step per character, or one for the whole session.
5. Merging typing across a cursor move (undo then removes text in two places).
6. Not restoring the cursor on undo.
7. Dropping the newest step instead of the oldest when the history is full.
8. Replace-all positions computed on the original text without shifting for earlier replacements.
9. Off-by-one when splitting a piece (a lost or duplicated character).
10. Storing a full copy of the document per step for a big file.
11. Letting background threads change the text directly.

## 13. Every-corner checklist
> **In one line:** tick these before you say "done" in the round.
>
> **Picture:** the pilot's pre-flight card.

- [ ] Storage choice explained (piece table / gap buffer / rope) with costs
- [ ] Command interface with execute and undo; delete keeps removed text
- [ ] Two stacks; new edit clears redo
- [ ] Typing merged into word steps; what ends a run
- [ ] Composite for replace-all, undone in reverse
- [ ] Cursor restored on undo
- [ ] Bounded history, oldest dropped
- [ ] Bounds checks
- [ ] Single-threaded editor; snapshots for background readers
- [ ] Tests: each rule, plus random runs against a simple model

## 14. Interview questions with answers
> **In one line:** short, confident answers to the usual questions.
>
> **Picture:** flash cards.

1. **How do you implement undo/redo?** Command objects with execute/undo on an undo stack; undo moves them to a redo stack; any new command clears redo.
2. **Command or Memento?** Command stores small deltas (cheap for big documents); Memento stores snapshots (simple; cheap only with immutable shared structures).
3. **Why does a new edit clear redo?** Redo steps were made for a text that no longer exists after the new edit; applying them would corrupt it. (Some editors keep an undo tree instead of discarding.)
4. **How is "typing a word" one undo step?** Merge consecutive inserts while the run continues; end it on a move, a delete, undo/redo, or a letter after a space.
5. **What data structure stores the text?** A piece table (VS Code moved to a piece tree, as I know it), a gap buffer (Emacs, as I know it), or a rope. All avoid shifting the whole text per keystroke.
6. **How does a piece table insert work?** Append the text to the add buffer, split the piece at the position, and insert a new piece between the halves.
7. **How do you undo replace-all?** One composite of delete+insert pairs, undone in reverse order.
8. **How do you limit memory?** Cap the number of steps (drop the oldest), and since commands store deltas, each step is small.
9. **How would you test it?** Unit tests per rule, plus random sequences compared after every operation with a slow model that stores full text snapshots.
10. **How do you support multiple cursors?** Apply each edit at all cursors, as one composite, processing positions from right to left so earlier edits don't shift later ones.
11. **What changes with collaborative editing?** Positions shift under you because of other users' edits: you need OT or CRDTs, and undo must undo *your* edit transformed against others.
12. **Which patterns appear?** Command, Composite, (Memento as the alternative), and the editor as a small façade over the storage.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the bug tracker.

1. **"Undo removes my text one letter at a time."** No coalescing. Merge typing into word steps.
2. **"Redo after typing scrambled my document."** Redo wasn't cleared on a new edit. Clear it (or build an undo tree).
3. **"After replace-all, undo only reverted the last match."** Each replacement was its own step. Use a composite.
4. **"Typing in a 200 MB log file is laggy."** The editor stores one big string and shifts it per key. Use a piece table or rope.
5. **"Undo history uses 2 GB."** Snapshots of the whole file per step. Store deltas (commands) and cap the history.
6. **"After undo, the cursor jumps to the end."** The command didn't store `cursorBefore`. Store and restore it.
7. **"A character disappeared after many edits in the middle."** An off-by-one in piece splitting. Random tests against a simple model catch it.
8. **"Spell check sometimes crashes while I type."** It read the live structure from another thread. Give it a snapshot.

## 16. Quick revision
> **In one line:** the whole design on one screen.
>
> **Picture:** the sticky note on the monitor.

- Storage: piece table (original + append-only add buffer + pieces); insert = append + split.
- Command: `execute`/`undo`; Delete keeps removed text; Insert/Delete keep `cursorBefore`.
- Undo/redo: two stacks; new edit clears redo; bounded history drops the oldest.
- Typing: merge while the run lasts; a letter after a space, a move, a delete, undo/redo end it.
- Replace-all: one Composite, undone in reverse.
- Single-threaded; snapshots for background readers.
- 13 tests (2,000 random runs vs a snapshot model), 6 mutants killed.
