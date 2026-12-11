# Day 14: Design Snake and Ladder

**Goal:** design a snake-and-ladder game with a validated board, pluggable dice, configurable rules (exact finish, extra turn on six) and a clean turn loop, then prove it with 13 tests and 5 mutants. This is a favourite "machine coding" round because it is small enough to finish in 60–90 minutes.

**Run:** `java SnakeLadderLld.java` on JDK 21. **Practice set:** [Day 14 practice problems](day-14-practice-problems.md).

---

## 1. Words you need today
> **In one line:** game vocabulary and the design words behind it.
>
> **Picture:** a printed board, two counters and one die.

| Word | Meaning |
|---|---|
| cell | a numbered square, 1 to `size` (here 30 in tests, 100 in the classic game) |
| jump | a snake (moves you down) or a ladder (moves you up) from one cell to another |
| snake head / tail | where a snake starts (higher) / ends (lower) |
| ladder bottom / top | where a ladder starts (lower) / ends (higher) |
| exact finish | you must land exactly on the last cell; overshooting means you stay |
| turn order | players take turns in a fixed rotation (a queue) |
| extra turn | an optional rule: rolling a six lets the same player roll again |
| dice strategy | an interface for rolling, so tests can script the rolls |
| seed | a starting number for a random generator; the same seed gives the same rolls |
| chain | a jump ending where another jump starts; forbidden here so one move = at most one jump |
| machine coding round | an interview round where you write working, runnable code for a small system in about 90 minutes |

## 2. Requirements
> **In one line:** N players race on a board with snakes and ladders; first to land exactly on the last cell wins.
>
> **Picture:** the rules printed inside the game box lid.

**Questions to ask:** Board size? Who defines snakes and ladders, and can they be invalid? How many dice? Exact finish or not? Extra turn on six? What happens after someone wins (stop, or play for 2nd place)? Do we need a UI or just a log?

**Functional (agreed):**

1. Board of `size` cells with snakes and ladders; invalid boards are rejected when built.
2. 2+ players start at 0 (off the board) and play in order.
3. A turn: roll, move, apply at most one jump.
4. Overshooting the last cell: stay put.
5. Landing exactly on the last cell wins; the game then stops.
6. Optional rule: a six gives another roll (off by default).
7. Dice are pluggable: random with a seed, or scripted.

**Non-functional:** deterministic tests; a printable move log; easy to change rules.

**Out of scope:** UI, network play, saving games (practice set).

## 3. Entities and responsibilities
> **In one line:** board knows cells and jumps; game knows players, order and rules; dice know rolling.
>
> **Picture:** the board, the box of counters, and the die are separate objects on the table.

| Class | Responsibility |
|---|---|
| `Board` | size, jumps, validation (direction, range, no duplicates, no chains), `land(cell)` |
| `Dice` | interface `roll()`; `RandomDice(seed)`, `FixedDice(...)` |
| `Player` | name, position |
| `Turn` | the record of one move, for logs and tests |
| `Game` | queue of players, rules (`sixGivesExtraTurn`), winner, `playTurn()` |

## 4. Class diagram
> **In one line:** the game uses a board and a dice strategy and rotates a queue of players.
>
> **Picture:** a referee holding the board and the die.

```mermaid
classDiagram
    class Dice {
        <<interface>>
        +roll() int
    }
    class RandomDice {
        -Random rnd
    }
    class FixedDice {
        -Deque rolls
    }
    class Board {
        +size
        -Map jumps
        +snake(head, tail) Board
        +ladder(bottom, top) Board
        +land(cell) int
    }
    class Player {
        +name
        +pos
    }
    class Turn {
        +player
        +roll
        +from
        +to
        +note
    }
    class Game {
        -Deque order
        +sixGivesExtraTurn
        +winner
        +playTurn() Turn
        +current() String
    }
    Dice <|.. RandomDice
    Dice <|.. FixedDice
    Game --> Board
    Game --> Dice
    Game o-- "2..*" Player
    Game ..> Turn : creates
```

## 5. APIs
> **In one line:** a builder-style board and a one-method turn loop.
>
> **Picture:** set up the board, then press "next turn" until someone wins.

| Method | Meaning |
|---|---|
| `new Board(30).ladder(3, 22).snake(27, 1)` | build and validate the board |
| `new Game(board, dice, sixGivesExtraTurn, names...)` | set up players in order |
| `playTurn()` | one roll by the current player; returns a `Turn`; throws after the game ends |
| `current()` | whose turn it is |
| `winner` | the winner or null |

## 6. One turn as a flowchart
> **In one line:** roll, check overshoot, move, jump, check win, rotate.
>
> **Picture:** the referee's script for every turn.

```mermaid
flowchart TD
    A[roll the dice] --> B{pos + roll > size?}
    B -- yes --> C[stay put]
    B -- no --> D[move to pos + roll]
    D --> E{jump on this cell?}
    E -- yes --> F[follow snake or ladder]
    E -- no --> G[stay on cell]
    F --> H{on last cell?}
    G --> H
    C --> I
    H -- yes --> W[winner, game over]
    H -- no --> I{six and extra-turn rule?}
    I -- yes --> J[same player again]
    I -- no --> K[next player]
```

**Key decisions:**

- **Validate the board at build time**, so the game loop never meets an impossible board (snake going up, jump on the last cell, chained jumps).
- **Dice as a strategy**: tests script exact rolls; real games use a seeded random die, so a reported bug can be replayed.
- **Queue for turn order**: `pollFirst` + `addLast` is a natural round robin and handles any number of players.
- **Rules as flags or strategies**: the overshoot rule is one method (`overshoot`), easy to replace with a "bounce back" rule (practice set).

## 7. The full program
> **In one line:** board, dice, game, a scripted demo, a seeded random game, 13 tests and 5 mutants.
>
> **Picture:** the game box opened on the table.

```java
import java.util.*;                                            // collections
import java.util.function.*;                                   // Predicate

public class SnakeLadderLld {                                  // Day 14: snake and ladder with a validated board, pluggable dice and rules
    interface Dice { int roll(); }                             // strategy: tests use fixed rolls, games use random ones
    static class RandomDice implements Dice {                  // a fair six-sided die
        final Random rnd; RandomDice(long seed) { rnd = new Random(seed); } // seeded, so a game can be replayed
        public int roll() { return rnd.nextInt(6) + 1; }       // 1..6
    }
    static class FixedDice implements Dice {                   // scripted rolls for tests and demos
        final Deque<Integer> rolls; FixedDice(Integer... r) { rolls = new ArrayDeque<>(List.of(r)); } // in order
        public int roll() { if (rolls.isEmpty()) throw new IllegalStateException("script ran out"); return rolls.poll(); } // next roll
    }

    static class Board {                                       // cells 1..size, plus jumps
        final int size; final Map<Integer, Integer> jumps = new HashMap<>(); // from -> to (snakes go down, ladders up)
        Board(int size) { if (size < 2) throw new IllegalArgumentException("board too small"); this.size = size; } // sanity
        Board snake(int head, int tail) { if (tail >= head) throw new IllegalArgumentException("snake must go down"); return add(head, tail); } // validated
        Board ladder(int bottom, int top) { if (top <= bottom) throw new IllegalArgumentException("ladder must go up"); return add(bottom, top); } // validated
        Board add(int from, int to) {                          // common checks
            if (from < 2 || from >= size || to < 1 || to > size) throw new IllegalArgumentException("jump out of range: " + from + "->" + to); // not on start or last cell
            if (jumps.containsKey(from)) throw new IllegalArgumentException("cell " + from + " already has a jump"); // one per cell
            if (jumps.containsKey(to) || jumps.containsValue(from)) throw new IllegalArgumentException("jumps may not chain at " + from + "/" + to); // no chains, no loops
            jumps.put(from, to); return this;                  // fluent builder style
        }
        int land(int cell) { return jumps.getOrDefault(cell, cell); } // apply at most one jump
    }

    static class Player { final String name; int pos; Player(String n) { name = n; } } // starts off the board at 0
    record Turn(String player, int roll, int from, int to, String note) { // one move, for the log
        public String toString() { return player + " rolls " + roll + ": " + from + " -> " + to + (note.isEmpty() ? "" : " (" + note + ")"); } // readable
    }

    static class Game {                                        // turn order, rules, winner
        final Board board; final Dice dice; final Deque<Player> order = new ArrayDeque<>(); // queue of players
        final boolean sixGivesExtraTurn; Player winner;        // rule switch; set when someone reaches the last cell
        Game(Board b, Dice d, boolean six, String... names) { board = b; dice = d; sixGivesExtraTurn = six; for (String n : names) order.add(new Player(n)); if (order.size() < 2) throw new IllegalArgumentException("need 2+ players"); } // setup
        Turn playTurn() {                                      // one roll of the current player
            if (winner != null) throw new IllegalStateException("game over: " + winner.name + " won"); // no moves after the end
            Player p = order.peekFirst(); int roll = dice.roll(), from = p.pos; // who and what
            String note = "";                                  // explanation
            int target = from + roll;                          // naive move
            if (target > board.size) { target = overshoot(from, roll); note = "needs exact roll"; } // rule: stay put
            else { int after = board.land(target); if (after < target) note = "snake " + target + "->" + after; if (after > target) note = "ladder " + target + "->" + after; target = after; } // jump
            p.pos = target;                                    // move
            if (p.pos == board.size) { winner = p; note = note.isEmpty() ? "wins" : note + ", wins"; } // exact finish
            else if (!(sixGivesExtraTurn && roll == 6)) rotate(); // next player, unless a six earns another roll
            return new Turn(p.name, roll, from, target, note); // log
        }
        int overshoot(int from, int roll) { return from; }     // stay where you are
        void rotate() { order.addLast(order.pollFirst()); }    // front to back
        String current() { return order.peekFirst().name; }   // whose turn
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // a 30-cell board used by the tests
        Board board() { return new Board(30).ladder(3, 22).ladder(5, 8).ladder(11, 26).snake(27, 1).snake(21, 9).snake(17, 4).snake(19, 7); } // classic small board
        Game game(Dice d, boolean six) { return new Game(board(), d, six, "asha", "ravi"); } // overridable
    }
    static class OvershootWins extends Kit { @Override Game game(Dice d, boolean six) { return new Game(board(), d, six, "asha", "ravi") { @Override int overshoot(int from, int roll) { return board.size; } }; } } // bug: clamps to the end
    static class SnakesIgnored extends Kit { @Override Board board() { return new Board(30) { @Override int land(int c) { int to = jumps.getOrDefault(c, c); return to < c ? c : to; } }.ladder(3, 22).ladder(5, 8).ladder(11, 26).snake(27, 1).snake(21, 9).snake(17, 4).snake(19, 7); } } // bug: no bites
    static class NoRotation extends Kit { @Override Game game(Dice d, boolean six) { return new Game(board(), d, six, "asha", "ravi") { @Override void rotate() { } }; } } // bug: same player forever
    static class AlwaysExtraTurn extends Kit { @Override Game game(Dice d, boolean six) { return new Game(board(), d, true, "asha", "ravi"); } } // bug: rule switch ignored
    static class UpwardSnakeAllowed extends Kit { @Override Board board() { return new Board(30) { @Override Board snake(int h, int t) { return add(h, t); } }.ladder(3, 22).ladder(5, 8).ladder(11, 26).snake(27, 1).snake(21, 9).snake(17, 4).snake(19, 7); } } // bug: no direction check

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one per rule
        TESTS.put("a snake must go down", k -> throwsIt(() -> k.board().snake(12, 25))); // validation
        TESTS.put("a ladder must go up", k -> throwsIt(() -> k.board().ladder(12, 10))); // validation
        TESTS.put("no jump on the last cell or a used cell", k -> throwsIt(() -> k.board().snake(30, 2)) && throwsIt(() -> k.board().ladder(3, 10))); // 30 is the end; 3 is taken
        TESTS.put("jumps may not chain", k -> throwsIt(() -> k.board().ladder(2, 21)) && throwsIt(() -> k.board().snake(22, 10))); // ladder 2 would end on snake 21; snake 22 would start where ladder 3 ends
        TESTS.put("a plain move", k -> { Game g = k.game(new FixedDice(4), false); Turn t = g.playTurn(); return t.to() == 4 && t.note().isEmpty(); }); // 0 -> 4
        TESTS.put("a ladder lifts you", k -> k.game(new FixedDice(3), false).playTurn().to() == 22); // 3 -> 22
        TESTS.put("a snake bites", k -> { Game g = k.game(new FixedDice(3, 1, 5), false); g.playTurn(); g.playTurn(); return g.playTurn().to() == 1; }); // asha 22 + 5 = 27 -> 1
        TESTS.put("overshooting the end means staying put", k -> { Game g = k.game(new FixedDice(3, 1, 4, 1, 6), false); g.playTurn(); g.playTurn(); g.playTurn(); g.playTurn(); Turn t = g.playTurn(); return t.from() == 26 && t.to() == 26 && g.winner == null; }); // asha 22 -> 26, then 6 overshoots
        TESTS.put("exact roll wins and ends the game", k -> { Game g = k.game(new FixedDice(3, 1, 4, 1, 4), false); for (int i = 0; i < 5; i++) g.playTurn(); return g.winner != null && g.winner.name.equals("asha") && throwsIt(g::playTurn); }); // 26 + 4 = 30
        TESTS.put("turns rotate", k -> { Game g = k.game(new FixedDice(2, 2), false); String a = g.current(); g.playTurn(); String b = g.current(); g.playTurn(); return a.equals("asha") && b.equals("ravi") && g.current().equals("asha"); }); // round robin
        TESTS.put("a six earns another roll when enabled", k -> { Game g = k.game(new FixedDice(6, 2), true); g.playTurn(); return g.current().equals("asha"); }); // same player
        TESTS.put("by default a six does not", k -> { Game g = k.game(new FixedDice(6), false); g.playTurn(); return g.current().equals("ravi"); }); // rotates
        TESTS.put("seeded dice are fair-ranged and repeatable", k -> { RandomDice a = new RandomDice(7), b = new RandomDice(7); for (int i = 0; i < 1000; i++) { int x = a.roll(); if (x < 1 || x > 6 || x != b.roll()) return false; } return true; }); // replayable games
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
        System.out.println("demo: scripted game on the 30-cell board"); // fixed rolls for a readable story
        Game g = new Kit().game(new FixedDice(3, 5, 4, 6, 6, 3, 4), false); // ladder, plain move, overshoot, snake, exact win
        while (g.winner == null) System.out.println("  " + g.playTurn()); // play until someone wins
        Game r = new Kit().game(new RandomDice(42), false);    // a random but repeatable game
        int turns = 0; while (r.winner == null) { r.playTurn(); turns++; } // play it out
        System.out.println("random game (seed 42): " + r.winner.name + " wins after " + turns + " turns"); // same every run
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("overshoot counts as a win", new OvershootWins()); // 1
        mutants.put("snakes ignored", new SnakesIgnored());    // 2
        mutants.put("turns never rotate", new NoRotation());   // 3
        mutants.put("six always gives an extra turn", new AlwaysExtraTurn()); // 4
        mutants.put("upward snake accepted", new UpwardSnakeAllowed()); // 5
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo: scripted game on the 30-cell board
  asha rolls 3: 0 -> 22 (ladder 3->22)
  ravi rolls 5: 0 -> 8 (ladder 5->8)
  asha rolls 4: 22 -> 26
  ravi rolls 6: 8 -> 14
  asha rolls 6: 26 -> 26 (needs exact roll)
  ravi rolls 3: 14 -> 4 (snake 17->4)
  asha rolls 4: 26 -> 30 (wins)
random game (seed 42): asha wins after 7 turns
tests on the real design:
  pass  a snake must go down
  pass  a ladder must go up
  pass  no jump on the last cell or a used cell
  pass  jumps may not chain
  pass  a plain move
  pass  a ladder lifts you
  pass  a snake bites
  pass  overshooting the end means staying put
  pass  exact roll wins and ends the game
  pass  turns rotate
  pass  a six earns another roll when enabled
  pass  by default a six does not
  pass  seeded dice are fair-ranged and repeatable
  13/13 passed
mutants (each must be killed by at least one test):
  overshoot counts as a win: killed by 1 test(s)
  snakes ignored: killed by 1 test(s)
  turns never rotate: killed by 5 test(s)
  six always gives an extra turn: killed by 1 test(s)
  upward snake accepted: killed by 1 test(s)
```

## 8. Dry run of the demo
> **In one line:** seven scripted rolls show a ladder, a plain move, an overshoot, a snake and an exact win.
>
> **Picture:** two counters racing up a 30-cell board.

Board: ladders 3→22, 5→8, 11→26; snakes 27→1, 21→9, 17→4, 19→7.

| Turn | Player | Roll | Move | Why |
|---|---|---|---|---|
| 1 | asha | 3 | 0 → 22 | ladder 3→22 |
| 2 | ravi | 5 | 0 → 8 | ladder 5→8 |
| 3 | asha | 4 | 22 → 26 | plain cell |
| 4 | ravi | 6 | 8 → 14 | plain (extra-turn rule is off) |
| 5 | asha | 6 | 26 → 26 | 32 > 30, needs exact roll |
| 6 | ravi | 3 | 14 → 4 | snake 17→4 |
| 7 | asha | 4 | 26 → 30 | exact finish, wins |

The seeded random game prints the same winner and turn count on every run, which is why the assembler can run the program twice and compare outputs.

## 9. Extensibility: likely follow-ups
> **In one line:** rule variants and board features plug in as strategies.
>
> **Picture:** house rules written on a sticky note.

| Follow-up | Change |
|---|---|
| bounce back on overshoot | replace `overshoot` (practice set) |
| three sixes in a row cancel the turn | count consecutive sixes per turn (practice set) |
| two dice | `Dice` that sums two rolls; size checks unchanged |
| play on for 2nd, 3rd place | remove finished players from the queue (practice set) |
| special cells (skip a turn, extra roll) | `Cell` effects as a strategy map |
| save and resume | serialise positions, order and dice state |
| online multiplayer | the game becomes a server-side object; players send "roll" commands |

## 10. Concurrency
> **In one line:** a turn-based game needs no locking inside one game, but a server running many games must keep each game single-threaded.
>
> **Picture:** one referee per table.

- Process each game's commands on one thread (an actor or a per-game queue), so turns cannot interleave.
- Reject "roll" commands from players whose turn it is not (and duplicates from double-clicks).
- Games are independent, so many games scale across threads easily.

## 11. Common mistakes
> **In one line:** snake-and-ladder bugs that interviewers look for.
>
> **Picture:** a counter that flies off the end of the board.

- Clamping an overshoot to the last cell (an instant win).
- Not validating jumps (snake going up, jump on cell 100, two jumps on one cell, loops).
- Hard-coded `Random` with no seed, so tests are flaky.
- Turn order with an index that is never wrapped, or not rotated after a move.
- Continuing to accept turns after a win.
- Mixing board logic and game logic in one god class.
- Using `if` chains for every snake and ladder instead of a map.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the referee's checklist before the game starts.

- [ ] Board validation: direction, range, duplicates, chains.
- [ ] Plain move, ladder, snake.
- [ ] Overshoot rule and exact win.
- [ ] Game stops after a win.
- [ ] Turn rotation; extra-turn rule on and off.
- [ ] Dice injectable; random dice seeded and in range.
- [ ] A readable move log.

## 13. Interview questions with answers
> **In one line:** snake-and-ladder questions.
>
> **Picture:** the interviewer rolling a die on the table.

1. **What are the main classes?** Board, Dice (strategy), Player, Game, and a Turn record for the log.
2. **Why a map for jumps?** O(1) lookup by cell and no `if` chains; snakes and ladders are just jumps with a direction.
3. **Why forbid chains?** One move = at most one jump keeps the rules clear and prevents infinite loops.
4. **How do you test a random game?** Inject `FixedDice`; for random games, seed the generator.
5. **What is the overshoot rule?** Stay put if the roll goes past the end; some variants bounce back.
6. **How do you represent turn order?** A queue: take the front player, move, put them at the back.
7. **How would you add an extra turn on six?** Do not rotate when the rule is on and the roll is six.
8. **How do you stop after a win?** Store the winner and throw (or return a status) on further turns.
9. **What patterns did you use?** Strategy (dice, rules), builder-style board setup, and a simple state (playing or finished).
10. **How would you support 2nd and 3rd places?** Remove finished players from the queue and record the finishing order.
11. **Can the game loop forever?** With snakes it can in theory, but each turn makes progress with positive probability; for simulations, cap the number of turns.
12. **How do you make the board configurable?** Load size and jumps from a file or JSON and validate on build.
13. **What would change for an online version?** A server-side game object, per-game single-thread processing, and turn validation by player id.
14. **What does a good machine-coding submission include?** Clear classes, validation, a runnable demo, and tests for every rule.

## 14. Scenario-based questions
> **In one line:** situations in a real product.
>
> **Picture:** a game app's support inbox.

1. **"A player won by rolling 6 at 98."** Overshoot clamped to 100.
2. **"The same player keeps rolling."** Rotation missing, or the six rule always on.
3. **"A user reports an impossible move; we cannot reproduce."** Seed the dice and log the seed with each game.
4. **"The board editor let a designer place a snake that goes up."** Validation in `Board` rejects it.
5. **"Kids want 'bounce back' rules."** Swap the overshoot strategy.
6. **"We want four players and a leaderboard."** Queue handles N players; record finishing order.
7. **"A double-click rolled twice."** Reject commands when it is not that player's turn or the command id repeats.
8. **"Simulate 1 million games to balance the board."** Seeded dice, no printing, a cap on turns, many threads with separate games.

## 15. Quick revision
> **In one line:** snake and ladder on one screen.
>
> **Picture:** the board, a die and a queue of counters.

- Board (validated jumps map) + Dice strategy + Game (queue, rules, winner).
- Turn: roll → overshoot? → move → one jump → win? → rotate unless six-rule.
- Tests use scripted dice; random dice are seeded.
- Practice: [Day 14 practice problems](day-14-practice-problems.md).
