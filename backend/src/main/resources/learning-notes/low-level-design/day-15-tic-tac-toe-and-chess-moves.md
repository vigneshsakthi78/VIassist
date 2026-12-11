# Day 15: Design Tic-Tac-Toe and Chess Move Validation

**Goal:** design two board games that interviewers love: an N×N tic-tac-toe with an O(1) win check, and a chess move validator that knows every piece's movement, blocking, captures, pawn rules and "you may not leave your own king in check". Both are proved with 14 tests and 6 mutants.

**Run:** `java BoardGamesLld.java` on JDK 21. **Practice set:** [Day 15 practice problems](day-15-practice-problems.md).

---

## 1. Words you need today
> **In one line:** board-game words, chess words, and the design words behind them.
>
> **Picture:** a tic-tac-toe grid drawn on paper next to a chessboard.

| Word | Meaning |
|---|---|
| N×N board | a square grid with N rows and N columns; tic-tac-toe is 3×3 |
| anti-diagonal | the diagonal from top-right to bottom-left: cells where `row + col = N − 1` |
| running sum | a counter per row, column and diagonal: +1 for X, −1 for O; a line is won when its absolute value reaches N |
| draw | the board is full and nobody has a line |
| rank / file | chess rows (1–8) and columns (a–h); "e4" = file e, rank 4 |
| pseudo-legal move | follows the piece's movement rules but may leave your own king in check |
| legal move | pseudo-legal **and** your king is not in check afterwards |
| check | your king is attacked |
| pin | a piece cannot move because moving it would expose its king |
| sliding piece | rook, bishop, queen: they move any distance but cannot jump over pieces |
| make–unmake | try a move on the board, test something, then undo it exactly |
| checkmate / stalemate | no legal moves while in check / while not in check (practice set) |

## 2. Requirements
> **In one line:** play tic-tac-toe of any size correctly, and decide whether any chess move is legal.
>
> **Picture:** a referee for each game.

**Questions to ask (tic-tac-toe):** Board size? Win length equal to N? Who starts? What happens on invalid moves? Do we need an AI opponent?

**Questions to ask (chess):** Full game or move validation only? Castling, en passant, promotion? Check and checkmate? Move history and undo? Time controls?

**Functional (agreed):**

1. Tic-tac-toe: N×N, X starts, players alternate; reject taken cells, off-board cells and moves after the end; report X wins, O wins or draw after every move.
2. Win check in O(1) per move.
3. Chess: standard start position or custom positions for tests; white moves first; players alternate.
4. Every piece's movement pattern; sliding pieces are blocked; knights jump.
5. No capturing your own pieces; pawns step forward (two from home), capture only diagonally.
6. A move that leaves your own king in check is illegal (pins, walking into check, ignoring a check).

**Out of scope:** castling, en passant, promotion, checkmate/stalemate detection, draws by repetition (practice set covers the first four).

## 3. Entities and responsibilities
> **In one line:** a board class per game; in chess, each piece kind owns its movement pattern.
>
> **Picture:** each chess piece carrying a little card that says how it moves.

| Class | Responsibility |
|---|---|
| `TicTacToe` | grid, turn, running sums, status, `play(r, c)` |
| `Status` | IN_PROGRESS, X_WINS, O_WINS, DRAW |
| `Color` | WHITE, BLACK, `other()` |
| `Kind` | enum with an abstract `pattern(...)` per piece kind (KING, QUEEN, ROOK, BISHOP, KNIGHT, PAWN) |
| `Piece` | colour + kind (immutable), symbol for printing |
| `Chess` | squares, turn, `pathClear`, `pawnOk`, `pseudoLegal`, `attacked`, `inCheck`, `legal`, `move` |

## 4. Class diagram
> **In one line:** two independent games; chess delegates movement to the piece kind.
>
> **Picture:** a referee asking each piece "can you go there?" before asking "is your king safe?".

```mermaid
classDiagram
    class TicTacToe {
        -char[][] cell
        -int[] rows
        -int[] cols
        -int diag
        -int anti
        +play(r, c) Status
    }
    class Status {
        <<enumeration>>
        IN_PROGRESS
        X_WINS
        O_WINS
        DRAW
    }
    class Kind {
        <<enumeration>>
        KING
        QUEEN
        ROOK
        BISHOP
        KNIGHT
        PAWN
        +pattern(board, from, to) boolean
    }
    class Piece {
        +color
        +kind
    }
    class Chess {
        -Piece[][] sq
        -Color turn
        +legal(from, to) boolean
        +move(from, to)
        +inCheck(color) boolean
    }
    TicTacToe --> Status
    Chess o-- Piece
    Piece --> Kind
    Kind ..> Chess : asks pathClear, pawnOk
```

## 5. APIs
> **In one line:** one method to play tic-tac-toe, two to validate and play chess.
>
> **Picture:** the buttons a game app would call.

| Method | Meaning |
|---|---|
| `new TicTacToe(n).play(r, c)` | place the current mark; returns the status; throws on invalid moves |
| `Chess.standard()` / `new Chess().put("e1", WHITE, KING)` | starting or custom position |
| `legal("e2", "e4")` | true if the side to move may play it |
| `move("e2", "e4")` | validate, apply, switch sides |
| `inCheck(color)` | is that king attacked? |

## 6. How each check works
> **In one line:** sums for tic-tac-toe; three layers for chess.
>
> **Picture:** three filters stacked on top of each other.

**Tic-tac-toe in O(1):** each move adds ±1 to its row, its column, and to `diag` if `r == c`, and `anti` if `r + c == N − 1`. Only lines through the last move can become complete, so checking four numbers is enough. No board scan.

**Chess legality, layer by layer:**

```mermaid
flowchart TD
    A[move from to] --> B{piece of the side to move?}
    B -- no --> X[illegal]
    B -- yes --> C{target holds own piece?}
    C -- yes --> X
    C -- no --> D{piece pattern ok? blocked? pawn rules?}
    D -- no --> X
    D -- yes --> E[make the move on the board]
    E --> F{own king attacked?}
    F --> G[unmake the move]
    G --> H{attacked?}
    H -- yes --> X
    H -- no --> L[legal]
```

- **Pawn attacks differ from pawn moves:** a pawn *moves* straight but *attacks* diagonally, so `attacks()` treats pawns separately when asking "is this square attacked?".
- **Make–unmake** is simpler and safer than predicting pins; it handles pins, walking into check and answering a check with one rule.

## 7. The full program
> **In one line:** both games, two demos (a drawn tic-tac-toe game and the Scholar's mate), 14 tests and 6 mutants.
>
> **Picture:** two boards side by side on the desk.

```java
import java.util.*;                                            // collections
import java.util.function.*;                                   // Predicate

public class BoardGamesLld {                                   // Day 15: tic-tac-toe with O(1) win checks, and chess move validation
    // ================= tic-tac-toe =================
    enum Status { IN_PROGRESS, X_WINS, O_WINS, DRAW }          // game result
    static class TicTacToe {                                   // N x N, N in a row wins
        final int n; final char[][] cell; int moves; char turn = 'X'; Status status = Status.IN_PROGRESS; // board and state
        final int[] rows, cols; int diag, anti;                // running sums: +1 for X, -1 for O
        TicTacToe(int n) { this.n = n; cell = new char[n][n]; rows = new int[n]; cols = new int[n]; } // empty board
        Status play(int r, int c) {                            // place the current player's mark
            if (status != Status.IN_PROGRESS) throw new IllegalStateException("game over: " + status); // no moves after the end
            if (r < 0 || c < 0 || r >= n || c >= n) throw new IllegalArgumentException("off the board"); // range
            if (cell[r][c] != 0) throw new IllegalArgumentException("cell taken"); // occupied
            cell[r][c] = turn; moves++;                        // place
            int v = turn == 'X' ? 1 : -1;                      // X counts up, O counts down
            rows[r] += v; cols[c] += v;                        // this row and column
            if (r == c) diag += v;                             // main diagonal
            if (r + c == n - 1) anti += v;                     // anti-diagonal
            if (won(r, c)) status = turn == 'X' ? Status.X_WINS : Status.O_WINS; // n in a line
            else if (moves == n * n) status = Status.DRAW;     // board full
            turn = turn == 'X' ? 'O' : 'X';                    // alternate
            return status;                                     // result after this move
        }
        boolean won(int r, int c) { return Math.abs(rows[r]) == n || Math.abs(cols[c]) == n || Math.abs(diag) == n || Math.abs(anti) == n; } // O(1) check
    }

    // ================= chess move validation =================
    enum Color { WHITE, BLACK; Color other() { return this == WHITE ? BLACK : WHITE; } } // sides
    enum Kind {                                                // each kind knows its movement pattern (polymorphism via enum methods)
        KING { boolean pattern(Chess b, int fr, int fc, int tr, int tc) { return Math.max(Math.abs(tr - fr), Math.abs(tc - fc)) == 1; } }, // one step any way
        QUEEN { boolean pattern(Chess b, int fr, int fc, int tr, int tc) { return ROOK.pattern(b, fr, fc, tr, tc) || BISHOP.pattern(b, fr, fc, tr, tc); } }, // rook or bishop
        ROOK { boolean pattern(Chess b, int fr, int fc, int tr, int tc) { return (fr == tr || fc == tc) && b.pathClear(fr, fc, tr, tc); } }, // straight, nothing between
        BISHOP { boolean pattern(Chess b, int fr, int fc, int tr, int tc) { return Math.abs(tr - fr) == Math.abs(tc - fc) && b.pathClear(fr, fc, tr, tc); } }, // diagonal, nothing between
        KNIGHT { boolean pattern(Chess b, int fr, int fc, int tr, int tc) { int dr = Math.abs(tr - fr), dc = Math.abs(tc - fc); return dr * dc == 2; } }, // L shape, jumps
        PAWN { boolean pattern(Chess b, int fr, int fc, int tr, int tc) { return b.pawnOk(fr, fc, tr, tc); } }; // special: direction, double step, diagonal capture
        abstract boolean pattern(Chess b, int fr, int fc, int tr, int tc); // geometry plus blocking; ignores checks
    }
    record Piece(Color color, Kind kind) {                     // an immutable piece
        char symbol() { char s = "KQRBNP".charAt(kind.ordinal()); return color == Color.WHITE ? s : Character.toLowerCase(s); } // K = white king, k = black king
    }
    static class Chess {                                       // the board and the rules
        final Piece[][] sq = new Piece[8][8]; Color turn = Color.WHITE; // row 0 = rank 1
        static int[] at(String s) { return new int[] { s.charAt(1) - '1', s.charAt(0) - 'a' }; } // "e2" -> {1, 4}
        Chess put(String s, Color c, Kind k) { int[] p = at(s); sq[p[0]][p[1]] = new Piece(c, k); return this; } // custom positions
        static Chess standard() {                              // the starting position
            Chess b = new Chess(); Kind[] back = { Kind.ROOK, Kind.KNIGHT, Kind.BISHOP, Kind.QUEEN, Kind.KING, Kind.BISHOP, Kind.KNIGHT, Kind.ROOK }; // a..h
            for (int c = 0; c < 8; c++) { b.sq[0][c] = new Piece(Color.WHITE, back[c]); b.sq[1][c] = new Piece(Color.WHITE, Kind.PAWN); b.sq[6][c] = new Piece(Color.BLACK, Kind.PAWN); b.sq[7][c] = new Piece(Color.BLACK, back[c]); } // both sides
            return b;                                          // ready
        }
        boolean pathClear(int fr, int fc, int tr, int tc) {    // squares strictly between from and to are empty
            int dr = Integer.signum(tr - fr), dc = Integer.signum(tc - fc); // step direction
            for (int r = fr + dr, c = fc + dc; r != tr || c != tc; r += dr, c += dc) if (sq[r][c] != null) return false; // blocked
            return true;                                       // clear
        }
        boolean pawnOk(int fr, int fc, int tr, int tc) {       // pawn rules without en passant or promotion
            Piece p = sq[fr][fc]; int dir = p.color() == Color.WHITE ? 1 : -1, start = p.color() == Color.WHITE ? 1 : 6; // forward and home rank
            if (tc == fc && tr == fr + dir) return sq[tr][tc] == null; // one step onto an empty square
            if (tc == fc && fr == start && tr == fr + 2 * dir) return sq[fr + dir][fc] == null && sq[tr][tc] == null; // double step, both squares empty
            if (Math.abs(tc - fc) == 1 && tr == fr + dir) return sq[tr][tc] != null; // diagonal only to capture
            return false;                                      // anything else
        }
        boolean pseudoLegal(int fr, int fc, int tr, int tc) {  // the piece can go there, ignoring whether its king is left in check
            Piece p = sq[fr][fc];                              // mover
            if (p == null || (fr == tr && fc == tc)) return false; // nothing there, or no movement
            Piece target = sq[tr][tc];                         // destination
            if (target != null && target.color() == p.color()) return false; // never capture your own piece
            return p.kind().pattern(this, fr, fc, tr, tc);     // the kind's own rule
        }
        boolean attacked(int r, int c, Color by) {             // can any piece of `by` capture on (r, c)?
            for (int i = 0; i < 8; i++) for (int j = 0; j < 8; j++) { Piece p = sq[i][j]; if (p != null && p.color() == by && attacks(i, j, r, c)) return true; } // try all
            return false;                                      // safe
        }
        boolean attacks(int fr, int fc, int tr, int tc) {      // like pseudoLegal, but a pawn attacks diagonally even if the square is empty
            Piece p = sq[fr][fc];                              // attacker
            if (p.kind() == Kind.PAWN) return Math.abs(tc - fc) == 1 && tr == fr + (p.color() == Color.WHITE ? 1 : -1); // diagonal threat
            return pseudoLegalIgnoringTarget(fr, fc, tr, tc);  // others: same as moving there
        }
        boolean pseudoLegalIgnoringTarget(int fr, int fc, int tr, int tc) { return (fr != tr || fc != tc) && sq[fr][fc].kind().pattern(this, fr, fc, tr, tc); } // geometry only
        boolean inCheck(Color c) {                             // is c's king attacked?
            for (int i = 0; i < 8; i++) for (int j = 0; j < 8; j++) { Piece p = sq[i][j]; if (p != null && p.color() == c && p.kind() == Kind.KING) return attacked(i, j, c.other()); } // find the king
            return false;                                      // no king (test positions)
        }
        boolean legal(String from, String to) {                // full validation: turn, piece rules, and own king safety
            int[] f = at(from), t = at(to);                    // parse
            Piece p = sq[f[0]][f[1]];                          // mover
            if (p == null || p.color() != turn) return false;  // wrong side or empty square
            if (!pseudoLegal(f[0], f[1], t[0], t[1])) return false; // piece rules
            return !leavesKingInCheck(f, t, p);                // pins and walking into check
        }
        boolean leavesKingInCheck(int[] f, int[] t, Piece p) { // try the move on the board, look, then undo it
            Piece captured = sq[t[0]][t[1]];                   // remember
            sq[t[0]][t[1]] = p; sq[f[0]][f[1]] = null;         // make the move
            boolean bad = inCheck(p.color());                  // our king attacked?
            sq[f[0]][f[1]] = p; sq[t[0]][t[1]] = captured;     // undo
            return bad;                                        // illegal if true
        }
        void move(String from, String to) {                    // apply a legal move
            if (!legal(from, to)) throw new IllegalArgumentException("illegal move " + from + "-" + to); // validate first
            int[] f = at(from), t = at(to); sq[t[0]][t[1]] = sq[f[0]][f[1]]; sq[f[0]][f[1]] = null; turn = turn.other(); // move and switch sides
        }
        String row(int r) { StringBuilder s = new StringBuilder(); for (int c = 0; c < 8; c++) s.append(sq[r][c] == null ? '.' : sq[r][c].symbol()); return s.toString(); } // for printing
    }

    // ---------- kit and mutants ----------
    static class Kit { TicTacToe ttt(int n) { return new TicTacToe(n); } Chess chess() { return new Chess(); } Chess standard() { Chess s = chess(); Chess st = Chess.standard(); for (int r = 0; r < 8; r++) s.sq[r] = st.sq[r]; return s; } } // overridable factories
    static class NoAntiDiagonal extends Kit { @Override TicTacToe ttt(int n) { return new TicTacToe(n) { @Override boolean won(int r, int c) { return Math.abs(rows[r]) == n || Math.abs(cols[c]) == n || Math.abs(diag) == n; } }; } } // bug: forgets one diagonal
    static class RookIgnoresBlocks extends Kit { @Override Chess chess() { return new Chess() { @Override boolean pathClear(int fr, int fc, int tr, int tc) { return true; } }; } } // bug: slides through pieces
    static class PawnCapturesForward extends Kit { @Override Chess chess() { return new Chess() { @Override boolean pawnOk(int fr, int fc, int tr, int tc) { int dir = sq[fr][fc].color() == Color.WHITE ? 1 : -1; return (tc == fc && tr == fr + dir) || super.pawnOk(fr, fc, tr, tc); } }; } } // bug: forward step onto a piece
    static class IgnoresSelfCheck extends Kit { @Override Chess chess() { return new Chess() { @Override boolean leavesKingInCheck(int[] f, int[] t, Piece p) { return false; } }; } } // bug: pins ignored
    static class CapturesOwnPiece extends Kit { @Override Chess chess() { return new Chess() { @Override boolean pseudoLegal(int fr, int fc, int tr, int tc) { Piece p = sq[fr][fc]; return p != null && (fr != tr || fc != tc) && p.kind().pattern(this, fr, fc, tr, tc); } }; } } // bug: no colour check
    static class NoDrawDetection extends Kit { @Override TicTacToe ttt(int n) { return new TicTacToe(n) { @Override Status play(int r, int c) { Status s = super.play(r, c); if (s == Status.DRAW) status = Status.IN_PROGRESS; return status; } }; } } // bug: full board still "in progress"

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static Status playAll(TicTacToe g, int... rc) { Status s = null; for (int i = 0; i < rc.length; i += 2) s = g.play(rc[i], rc[i + 1]); return s; } // play pairs
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // tic-tac-toe, then chess
        TESTS.put("ttt: a full row wins", k -> playAll(k.ttt(3), 0, 0, 1, 0, 0, 1, 1, 1, 0, 2) == Status.X_WINS); // X on row 0
        TESTS.put("ttt: the anti-diagonal wins", k -> playAll(k.ttt(3), 0, 2, 0, 0, 1, 1, 0, 1, 2, 0) == Status.X_WINS); // (0,2) (1,1) (2,0)
        TESTS.put("ttt: a full board with no line is a draw", k -> playAll(k.ttt(3), 0, 0, 0, 1, 0, 2, 1, 1, 1, 0, 1, 2, 2, 1, 2, 0, 2, 2) == Status.DRAW); // rows: X O X / X O O / O X X, no line
        TESTS.put("ttt: taken cell, off-board and after-the-end moves are refused", k -> { TicTacToe g = k.ttt(3); g.play(1, 1); boolean a = throwsIt(() -> g.play(1, 1)), b = throwsIt(() -> g.play(3, 0)); playAll(g, 0, 0, 2, 2, 0, 1, 2, 1, 1, 0, 2, 0); return a && b && g.status == Status.X_WINS && throwsIt(() -> g.play(0, 2)); }); // X wins row 2
        TESTS.put("ttt: works for 4x4", k -> playAll(k.ttt(4), 0, 0, 1, 0, 1, 1, 2, 0, 2, 2, 3, 1, 3, 3) == Status.X_WINS); // main diagonal of 4
        TESTS.put("chess: white moves first, sides alternate", k -> { Chess b = k.standard(); boolean blackFirst = b.legal("e7", "e5"); b.move("e2", "e4"); return !blackFirst && b.legal("e7", "e5") && !b.legal("d2", "d4"); }); // turn
        TESTS.put("chess: knights jump, rooks and bishops do not", k -> { Chess b = k.standard(); return b.legal("g1", "f3") && !b.legal("a1", "a3") && !b.legal("c1", "e3"); }); // blocked by own pawns
        TESTS.put("chess: pawn one or two steps from home, not three", k -> { Chess b = k.standard(); return b.legal("e2", "e3") && b.legal("e2", "e4") && !b.legal("e2", "e5"); }); // pawn steps
        TESTS.put("chess: pawn cannot step onto a piece", k -> { Chess b = k.chess().put("e4", Color.WHITE, Kind.PAWN).put("e5", Color.BLACK, Kind.PAWN); return !b.legal("e4", "e5"); }); // blocked
        TESTS.put("chess: pawn captures diagonally only onto a piece", k -> { Chess b = k.chess().put("e4", Color.WHITE, Kind.PAWN).put("d5", Color.BLACK, Kind.KNIGHT); return b.legal("e4", "d5") && !b.legal("e4", "f5"); }); // capture
        TESTS.put("chess: you cannot capture your own piece", k -> { Chess b = k.chess().put("a1", Color.WHITE, Kind.ROOK).put("a4", Color.WHITE, Kind.KNIGHT); return !b.legal("a1", "a4") && b.legal("a1", "a3"); }); // own piece
        TESTS.put("chess: a pinned piece may not move", k -> { Chess b = k.chess().put("e1", Color.WHITE, Kind.KING).put("e2", Color.WHITE, Kind.BISHOP).put("e8", Color.BLACK, Kind.ROOK); return !b.legal("e2", "d3"); }); // pin on the e-file
        TESTS.put("chess: the king may not step into check", k -> { Chess b = k.chess().put("e1", Color.WHITE, Kind.KING).put("d8", Color.BLACK, Kind.ROOK); return !b.legal("e1", "d1") && b.legal("e1", "f1"); }); // d-file is covered
        TESTS.put("chess: a check must be answered", k -> { Chess b = k.chess().put("e1", Color.WHITE, Kind.KING).put("a2", Color.WHITE, Kind.PAWN).put("e8", Color.BLACK, Kind.ROOK).put("c1", Color.WHITE, Kind.BISHOP); return b.inCheck(Color.WHITE) && !b.legal("a2", "a3") && b.legal("c1", "e3"); }); // block with the bishop
    }
    static int failures(Kit kit, boolean print) {              // run all
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = good
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        System.out.println("demo 1: tic-tac-toe 3x3");         // first game
        TicTacToe g = new TicTacToe(3);                        // empty
        int[][] moves = { { 1, 1 }, { 0, 0 }, { 0, 2 }, { 2, 0 }, { 1, 0 }, { 1, 2 }, { 0, 1 }, { 2, 1 }, { 2, 2 } }; // a drawn game
        for (int[] m : moves) { char who = g.turn; System.out.println("  " + who + " at (" + m[0] + "," + m[1] + ") -> " + g.play(m[0], m[1])); } // play out
        System.out.println("demo 2: chess, Scholar's-mate opening checked move by move"); // second game
        Chess b = Chess.standard();                            // start
        String[][] line = { { "e2", "e4" }, { "e7", "e5" }, { "f1", "c4" }, { "b8", "c6" }, { "d1", "h5" }, { "g8", "f6" }, { "h5", "f7" } }; // a famous trap
        for (String[] m : line) { System.out.println("  " + b.turn + " " + m[0] + "-" + m[1] + (b.legal(m[0], m[1]) ? " legal" : " ILLEGAL")); b.move(m[0], m[1]); } // validate then play
        System.out.println("  black in check: " + b.inCheck(Color.BLACK) + "; king takes queen e8-f7 legal: " + b.legal("e8", "f7")); // f7 defended by the bishop
        for (int r = 7; r >= 0; r--) System.out.println("  " + (r + 1) + " " + b.row(r)); // board, rank 8 at the top
        System.out.println("    abcdefgh");                    // files
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("ttt forgets the anti-diagonal", new NoAntiDiagonal()); // 1
        mutants.put("ttt never declares a draw", new NoDrawDetection()); // 2
        mutants.put("sliding pieces ignore blockers", new RookIgnoresBlocks()); // 3
        mutants.put("pawn captures straight ahead", new PawnCapturesForward()); // 4
        mutants.put("own-king safety ignored", new IgnoresSelfCheck()); // 5
        mutants.put("own pieces can be captured", new CapturesOwnPiece()); // 6
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo 1: tic-tac-toe 3x3
  X at (1,1) -> IN_PROGRESS
  O at (0,0) -> IN_PROGRESS
  X at (0,2) -> IN_PROGRESS
  O at (2,0) -> IN_PROGRESS
  X at (1,0) -> IN_PROGRESS
  O at (1,2) -> IN_PROGRESS
  X at (0,1) -> IN_PROGRESS
  O at (2,1) -> IN_PROGRESS
  X at (2,2) -> DRAW
demo 2: chess, Scholar's-mate opening checked move by move
  WHITE e2-e4 legal
  BLACK e7-e5 legal
  WHITE f1-c4 legal
  BLACK b8-c6 legal
  WHITE d1-h5 legal
  BLACK g8-f6 legal
  WHITE h5-f7 legal
  black in check: true; king takes queen e8-f7 legal: false
  8 r.bqkb.r
  7 pppp.Qpp
  6 ..n..n..
  5 ....p...
  4 ..B.P...
  3 ........
  2 PPPP.PPP
  1 RNB.K.NR
    abcdefgh
tests on the real design:
  pass  ttt: a full row wins
  pass  ttt: the anti-diagonal wins
  pass  ttt: a full board with no line is a draw
  pass  ttt: taken cell, off-board and after-the-end moves are refused
  pass  ttt: works for 4x4
  pass  chess: white moves first, sides alternate
  pass  chess: knights jump, rooks and bishops do not
  pass  chess: pawn one or two steps from home, not three
  pass  chess: pawn cannot step onto a piece
  pass  chess: pawn captures diagonally only onto a piece
  pass  chess: you cannot capture your own piece
  pass  chess: a pinned piece may not move
  pass  chess: the king may not step into check
  pass  chess: a check must be answered
  14/14 passed
mutants (each must be killed by at least one test):
  ttt forgets the anti-diagonal: killed by 1 test(s)
  ttt never declares a draw: killed by 1 test(s)
  sliding pieces ignore blockers: killed by 2 test(s)
  pawn captures straight ahead: killed by 1 test(s)
  own-king safety ignored: killed by 3 test(s)
  own pieces can be captured: killed by 1 test(s)
```

## 8. Dry run of the demos
> **In one line:** the sums never reach ±3 in the tic-tac-toe game; in chess, f7 is defended, so the king cannot take the queen.
>
> **Picture:** the referee's notebook for both games.

**Tic-tac-toe (final board):**

| | col 0 | col 1 | col 2 |
|---|---|---|---|
| row 0 | O | X | X |
| row 1 | X | X | O |
| row 2 | O | O | X |

Row sums: +1, +1, −1; column sums: −1, +1, +1; diag (O, X, X) = +1; anti (X, X, O) = +1. None is ±3 and all 9 cells are used, so the 9th move returns DRAW.

**Chess (Scholar's mate):**

| Move | Side | Why it is legal |
|---|---|---|
| e2-e4 | white | pawn double step from home, e3 and e4 empty |
| e7-e5 | black | same for black (direction −1) |
| f1-c4 | white | bishop diagonal f1-e2-d3-c4, e2 now empty |
| b8-c6 | black | knight L-shape, jumps over pawns |
| d1-h5 | white | queen diagonal d1-e2-f3-g4-h5, all empty |
| g8-f6 | black | knight |
| h5-f7 | white | queen diagonal h5-g6-f7, captures the f7 pawn |

After the last move, black is in check (queen on f7 attacks e8). `e8-f7` is illegal because, after making it, the bishop on c4 attacks f7 (c4-d5-e6-f7 is clear). Other replies also fail, so this is checkmate; detecting that automatically is change request 1 in the practice set.

## 9. Extensibility: likely follow-ups
> **In one line:** special chess moves, game end detection and other variants slot into the same layers.
>
> **Picture:** extra pages added to the rule book.

| Follow-up | Change |
|---|---|
| checkmate and stalemate | generate all legal moves; none + in check = mate, none + not in check = stalemate (practice set) |
| castling | king two squares if neither has moved, path empty and not through check (practice set) |
| en passant and promotion | remember the last double step; pawn reaching the last rank becomes a chosen piece (practice set) |
| move history and undo | command pattern with captured piece stored |
| tic-tac-toe with K in a row on a big board | scan outward from the last move in 4 directions |
| AI opponent | minimax with alpha-beta pruning for tic-tac-toe |
| other games (Connect Four, Othello) | same `Game` interface: `legal`, `play`, `status` |

## 10. Concurrency
> **In one line:** a game is a single sequence of moves; serialise moves per game and validate whose turn it is.
>
> **Picture:** one referee per board, many boards in the hall.

- Online play: process each game's moves on one thread or under one lock; two "move" requests from the same player must not both be applied.
- Optimistic version number per game: the client sends the move number it saw; a stale move is rejected.
- Move validation is a pure function of the position, so many games can be validated in parallel; make–unmake must not be shared across threads (copy the board for parallel analysis).

## 11. Common mistakes
> **In one line:** board-game bugs that interviewers look for.
>
> **Picture:** a rook that teleports through a pawn.

- Scanning the whole board after every tic-tac-toe move (O(N²)) instead of O(1) sums.
- Forgetting the anti-diagonal, or adding the centre to only one diagonal.
- No draw detection.
- Sliding pieces that ignore blockers; knights that are blocked.
- Pawns capturing forward or moving diagonally to empty squares.
- Allowing capture of your own pieces.
- Ignoring pins and "king walks into check".
- Using pawn movement rules to decide attacked squares.
- Giant `switch` on piece type instead of polymorphism.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the arbiter's checklist.

- [ ] Tic-tac-toe: rows, columns, both diagonals, draw, N other than 3.
- [ ] Taken cell, off-board, moves after the end refused.
- [ ] Chess: turn order; empty source square; own-piece capture.
- [ ] Each piece's pattern; sliding blocked; knight jumps.
- [ ] Pawn: one step, double step from home only, diagonal capture only.
- [ ] Pins, king into check, ignoring a check.
- [ ] Board printed for debugging.

## 13. Interview questions with answers
> **In one line:** board-game questions.
>
> **Picture:** the interviewer sliding a pawn forward.

1. **How do you check a tic-tac-toe win in O(1)?** Running sums per row, column and diagonal; check only the four lines through the last move.
2. **How do you detect a draw?** Count moves; when it reaches N² without a win, it is a draw.
3. **How would you model chess pieces?** An enum (or class hierarchy) where each kind implements its movement pattern; the board answers questions like "is the path clear?".
4. **Enum with methods or a class hierarchy?** Enum is compact for a fixed set; classes help when pieces carry state (has moved, for castling).
5. **What is the difference between pseudo-legal and legal?** Legal also requires your own king to be safe afterwards.
6. **How do you check for pins?** Make the move, test whether your king is attacked, unmake it.
7. **Why are pawn attacks special?** Pawns move straight but attack diagonally, so attacked-square checks must use the diagonal rule.
8. **How do you check that a sliding path is clear?** Step from source to target with the sign of the difference and check each square in between.
9. **How do you detect checkmate?** No legal moves while in check: try every move of every piece.
10. **How would you add castling?** Track whether king and rook have moved; require empty squares and no attacked squares on the king's path.
11. **How would you support undo?** Store each move with the captured piece and special flags; reverse it.
12. **How would you test chess rules?** Small custom positions per rule (pins, blocks, captures) plus known games; mutants for each rule.
13. **What is a bitboard?** A 64-bit number per piece type; fast move generation with bit operations, used by chess engines.
14. **How would you scale an online chess service?** Each game is a small state machine processed on one thread; games are sharded across servers.

## 14. Scenario-based questions
> **In one line:** situations from real game apps.
>
> **Picture:** a bug report with a screenshot of a board.

1. **"X won with a diagonal but the game went on."** Anti-diagonal missing from the win check.
2. **"A full board shows 'in progress'."** No draw detection.
3. **"My bishop jumped over a pawn."** Path check missing.
4. **"The app let me move a pinned knight."** Own-king safety not checked.
5. **"My king captured a defended piece."** Attacked-square check after the move is missing.
6. **"A pawn captured straight ahead."** Forward step must require an empty square.
7. **"Two moves were applied when I double-tapped."** Serialise moves per game; check turn and move number.
8. **"Players want 5-in-a-row on 15×15 (gomoku)."** Count outward from the last move in four directions.

## 15. Quick revision
> **In one line:** both games on one screen.
>
> **Picture:** a 3×3 grid with sums in the margins, and a chessboard with a pinned bishop.

- Tic-tac-toe: ±1 sums per line; win at ±N; draw at N² moves.
- Chess: turn → own-piece capture → piece pattern (blocking, pawn rules) → make, check king, unmake.
- Pawn attacks are diagonal; knights jump; sliding pieces need a clear path.
- Practice: [Day 15 practice problems](day-15-practice-problems.md).
