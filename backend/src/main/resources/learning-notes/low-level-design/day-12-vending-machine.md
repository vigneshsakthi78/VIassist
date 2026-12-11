# Day 12: Design a Vending Machine (State Pattern)

**Goal:** design a coin-operated vending machine whose buttons behave differently in each state (idle, has money, maintenance), that always gives exact change when it can and refunds safely when it cannot, then prove it with 13 tests and 5 mutants.

**Run:** `java VendingMachineLld.java` on JDK 21. **Practice set:** [Day 12 practice problems](day-12-practice-problems.md). The state pattern itself was introduced in [Day 3](day-03-design-patterns-for-lld.md).

---

## 1. Words you need today
> **In one line:** vending-machine and state-pattern vocabulary.
>
> **Picture:** the snack machine in an office corridor with a small display.

| Word | Meaning |
|---|---|
| state | the situation the machine is in, which decides what each button does |
| state pattern | one class per state; the machine (the "context") forwards each button press to its current state object |
| context | the object that owns the data and holds the current state (here `Machine`) |
| transition | moving from one state to another, for example IDLE → HAS_MONEY on the first coin |
| escrow | holding the customer's coins separately until the sale succeeds, so they can be returned exactly |
| denomination | a coin or note value (here 1, 2, 5, 10, 20 rupees) |
| exact change | paying back precisely `balance − price` using coins the machine really has |
| greedy change | always taking the largest coin that fits; fails with limited coin counts |
| coin box | the machine's stock of coins for giving change |
| maintenance mode | operator mode for restocking and loading coins; customers are refused |
| atomic sale | either everything happens (item, change, stock, coins) or nothing does |

## 2. Requirements
> **In one line:** sell items for coins, give exact change, refund on cancel or failure, and let an operator service the machine.
>
> **Picture:** the sticker on the machine listing "insert coins, choose, collect".

**Questions to ask:** Which coins and notes? Cards or UPI? One item per transaction? What if there is no change? Can a customer change their choice? Is there an operator mode? Do we need a display message for every action?

**Functional (agreed):**

1. Accept coins of 1, 2, 5, 10, 20; any other value comes straight back.
2. The balance builds up as coins are inserted.
3. Selecting a product: unknown code, sold out or too little money keeps the money and shows a message.
4. A sale dispenses the item and the change, updates stock and the coin box, and returns to IDLE.
5. If exact change is impossible, the sale is aborted and **all** inserted coins come back.
6. Cancel returns exactly the coins inserted.
7. Maintenance mode refuses customers; restocking and loading coins are allowed only there.

**Non-functional:** no money is ever lost or invented (coin box + returned coins always add up); every button press gets a clear message.

**Out of scope:** cards and UPI, multiple items per sale, concurrency (one customer at a time; see section 11), persistence (practice set).

## 3. Entities and responsibilities
> **In one line:** the machine holds data; state objects hold behaviour.
>
> **Picture:** a remote control whose buttons are rewired depending on the mode switch.

| Class | Responsibility |
|---|---|
| `Product` | code, name, price |
| `Result` | message, optional item, coins handed out |
| `State` | interface: `insert`, `select`, `cancel`, with "refuse" defaults |
| `Idle` | accepts the first coin, refuses everything else |
| `HasMoney` | accepts more coins, sells, cancels |
| `Maintenance` | refuses customers (returns the coin at once) |
| `Machine` | the context: products, stock, coin box, escrow, current state; shared helpers `accept`, `sell`, `makeChange`, `refundAll` |

## 4. Class diagram
> **In one line:** `Machine` has one `State` at a time; three classes implement `State`.
>
> **Picture:** a socket with three different plugs that fit it.

```mermaid
classDiagram
    class State {
        <<interface>>
        +insert(Machine, int) Result
        +select(Machine, String) Result
        +cancel(Machine) Result
        +name() String
    }
    class Idle
    class HasMoney
    class Maintenance
    class Machine {
        -State state
        -Map products
        -Map stock
        -TreeMap coins
        -List inserted
        +insert(int) Result
        +select(String) Result
        +cancel() Result
        +enterMaintenance()
        +restock(String, int)
        +loadCoins(int, int)
        +exitMaintenance()
    }
    class Product {
        +code
        +name
        +price
    }
    class Result {
        +message
        +item
        +coinsOut
    }
    State <|.. Idle
    State <|.. HasMoney
    State <|.. Maintenance
    Machine o-- State : current
    Machine o-- Product
    Machine ..> Result
```

## 5. APIs
> **In one line:** three customer buttons and four operator actions.
>
> **Picture:** the front panel and the key-operated panel inside the door.

| Method | Who | Result |
|---|---|---|
| `insert(coin)` | customer | balance message, or the coin back |
| `select(code)` | customer | item + change, or a message (money kept) |
| `cancel()` | customer | all inserted coins back |
| `enterMaintenance()` | operator | refused while a customer has money in |
| `restock(code, n)` | operator | only in maintenance |
| `loadCoins(coin, n)` | operator | only in maintenance |
| `exitMaintenance()` | operator | back to IDLE |

## 6. States and transitions
> **In one line:** IDLE ↔ HAS_MONEY for customers, and MAINTENANCE for the operator.
>
> **Picture:** a three-position switch.

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> HAS_MONEY : valid coin
    HAS_MONEY --> HAS_MONEY : coin / short money / sold out / unknown code
    HAS_MONEY --> IDLE : sale done
    HAS_MONEY --> IDLE : cancel (refund)
    HAS_MONEY --> IDLE : no exact change (refund)
    IDLE --> MAINTENANCE : operator key
    MAINTENANCE --> IDLE : operator done
```

| State \ button | insert | select | cancel |
|---|---|---|---|
| IDLE | accept → HAS_MONEY | "insert money first" | "nothing to cancel" |
| HAS_MONEY | accept | sell or message | refund → IDLE |
| MAINTENANCE | coin back | "out of service" | "nothing to cancel" |

**Why the state pattern and not `if (state == ...)` everywhere?** Each new state (for example "card payment pending") becomes one new class instead of edits in every method; the table above maps one-to-one onto the classes.

## 7. Exact change with limited coins
> **In one line:** a small depth-first search over coin counts finds the fewest coins that the machine really has.
>
> **Picture:** trying combinations of coins in your palm until they add up.

- Greedy (largest first) is correct for Indian coins **when the supply is unlimited**, but the machine has limited counts.
- Example from the tests: change 6, coin box {5×1, 2×3}. Greedy takes 5, then needs 1 and has none → fails. The search tries 5×0 and finds 2+2+2.
- The pool includes the customer's own inserted coins, because they will be in the machine after the sale.
- The search prunes branches that are already longer than the best answer; amounts are small, so it is fast.
- If no combination works, the sale is aborted **before** anything changes, so stock and coin box stay untouched.

## 8. The full program
> **In one line:** states, the machine, exact change, a demo, 13 tests and 5 mutants.
>
> **Picture:** the machine on a test bench with its panel open.

```java
import java.util.*;                                            // Map, List, TreeMap
import java.util.function.*;                                   // Predicate

public class VendingMachineLld {                               // Day 12: vending machine with the state pattern and exact change
    static final List<Integer> ACCEPTED = List.of(20, 10, 5, 2, 1); // rupee coins and notes, largest first

    record Product(String code, String name, int price) {}     // price in whole rupees
    record Result(String message, Optional<Product> item, List<Integer> coinsOut) { // what the customer sees and gets back
        static Result say(String m) { return new Result(m, Optional.empty(), List.of()); } // message only
    }

    interface State {                                          // each state decides what every button does
        default Result insert(Machine m, int coin) { return Result.say("not accepting coins now"); } // default: refuse
        default Result select(Machine m, String code) { return Result.say("insert money first"); } // default: refuse
        default Result cancel(Machine m) { return Result.say("nothing to cancel"); } // default: nothing
        String name();                                         // for display
    }
    static class Idle implements State {                       // waiting for a customer
        public String name() { return "IDLE"; }                // label
        public Result insert(Machine m, int coin) { return m.accept(coin); } // first coin moves us to HAS_MONEY
    }
    static class HasMoney implements State {                   // a customer has inserted money
        public String name() { return "HAS_MONEY"; }           // label
        public Result insert(Machine m, int coin) { return m.accept(coin); } // more coins
        public Result select(Machine m, String code) { return m.sell(code); } // try to buy
        public Result cancel(Machine m) { return m.refundAll("cancelled"); } // money back
    }
    static class Maintenance implements State {                // operator mode: customers are refused
        public String name() { return "MAINTENANCE"; }         // label
        public Result insert(Machine m, int coin) { return new Result("out of service", Optional.empty(), List.of(coin)); } // coin falls straight back
        public Result select(Machine m, String code) { return Result.say("out of service"); } // refuse
    }

    static class Machine {                                     // the context: holds data, delegates buttons to the current state
        State state = new Idle();                              // start idle
        final Map<String, Product> products = new LinkedHashMap<>(); // code -> product
        final Map<String, Integer> stock = new HashMap<>();    // code -> items left
        final TreeMap<Integer, Integer> coins = new TreeMap<>(Comparator.reverseOrder()); // coin -> count in the machine, largest first
        final List<Integer> inserted = new ArrayList<>();      // this customer's coins, kept separate until a sale
        int balance() { return inserted.stream().mapToInt(Integer::intValue).sum(); } // money inserted so far
        Result insert(int coin) { return state.insert(this, coin); } // button
        Result select(String code) { return state.select(this, code); } // button
        Result cancel() { return state.cancel(this); }         // button
        Result accept(int coin) {                              // shared by Idle and HasMoney
            if (!ACCEPTED.contains(coin)) return new Result("coin " + coin + " not accepted", Optional.empty(), List.of(coin)); // returned at once
            inserted.add(coin);                                // hold it in the escrow tray
            state = new HasMoney();                            // transition
            return Result.say("balance " + balance());         // display
        }
        Result sell(String code) {                             // the heart of HasMoney.select
            Product p = products.get(code);                    // look up
            if (p == null) return Result.say("unknown product " + code); // stay in HAS_MONEY
            if (stock.getOrDefault(code, 0) == 0) return Result.say(p.name() + " sold out"); // stay
            if (balance() < p.price()) return Result.say("insert " + (p.price() - balance()) + " more"); // stay
            Map<Integer, Integer> pool = new TreeMap<>(Comparator.reverseOrder()); pool.putAll(coins); // coins usable for change: machine + this customer's
            for (int c : inserted) pool.merge(c, 1, Integer::sum); // the customer's coins can be given back as change too
            Optional<List<Integer>> change = makeChange(balance() - p.price(), pool); // can we pay back exactly?
            if (change.isEmpty()) return refundAll("exact change not available"); // abort the sale safely
            for (int c : inserted) coins.merge(c, 1, Integer::sum); // money moves into the machine
            inserted.clear();                                  // escrow empty
            for (int c : change.get()) takeCoin(c);            // pay out change
            stock.merge(code, -1, Integer::sum);               // one item fewer
            state = new Idle();                                // done
            return new Result("enjoy your " + p.name(), Optional.of(p), change.get()); // item + change
        }
        void takeCoin(int c) { coins.merge(c, -1, Integer::sum); if (coins.get(c) == 0) coins.remove(c); } // one coin out of the machine
        Optional<List<Integer>> makeChange(int amount, Map<Integer, Integer> pool) { // fewest coins with LIMITED counts; exact search
            List<Integer> types = new ArrayList<>(pool.keySet()); // largest first
            List<Integer> best = search(amount, types, 0, pool, new ArrayList<>(), null); // depth-first search
            return Optional.ofNullable(best);                  // empty = impossible
        }
        List<Integer> search(int left, List<Integer> types, int i, Map<Integer, Integer> pool, List<Integer> used, List<Integer> best) { // try counts of each coin type
            if (left == 0) return best == null || used.size() < best.size() ? new ArrayList<>(used) : best; // a solution; keep the shortest
            if (i == types.size() || (best != null && used.size() >= best.size())) return best; // dead end or no better
            int c = types.get(i);                              // this coin type
            for (int k = Math.min(pool.get(c), left / c); k >= 0; k--) { // most of this coin first
                for (int j = 0; j < k; j++) used.add(c);       // take k coins
                best = search(left - k * c, types, i + 1, pool, used, best); // next type
                for (int j = 0; j < k; j++) used.remove(used.size() - 1); // put them back
            }
            return best;                                       // best found
        }
        Result refundAll(String why) { List<Integer> back = List.copyOf(inserted); inserted.clear(); state = new Idle(); return new Result(why, Optional.empty(), back); } // exact coins back
        void enterMaintenance() { if (!inserted.isEmpty()) throw new IllegalStateException("finish the customer first"); state = new Maintenance(); } // operator key
        void restock(String code, int n) { if (!(state instanceof Maintenance)) throw new IllegalStateException("restock only in maintenance"); stock.merge(code, n, Integer::sum); } // operator
        void loadCoins(int coin, int n) { if (!(state instanceof Maintenance)) throw new IllegalStateException("load coins only in maintenance"); coins.merge(coin, n, Integer::sum); } // operator
        void exitMaintenance() { state = new Idle(); }         // back in service
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // a stocked machine
        Machine machine() { Machine m = make(); m.products.put("A1", new Product("A1", "cola", 25)); m.products.put("A2", new Product("A2", "chips", 14)); m.products.put("B1", new Product("B1", "juice", 30)); m.stock.put("A1", 2); m.stock.put("A2", 5); m.stock.put("B1", 0); m.coins.put(5, 1); m.coins.put(2, 3); return m; } // 5x1, 2x3 in the coin box
        Machine make() { return new Machine(); }               // overridable
    }
    static class GreedyChange extends Kit {                    // bug: greedy change fails when a mix of smaller coins would work
        @Override Machine make() { return new Machine() { @Override Optional<List<Integer>> makeChange(int amount, Map<Integer, Integer> pool) { List<Integer> out = new ArrayList<>(); for (var e : pool.entrySet()) for (int k = 0; k < e.getValue() && amount >= e.getKey(); k++) { out.add(e.getKey()); amount -= e.getKey(); } return amount == 0 ? Optional.of(out) : Optional.empty(); } }; } // largest first, no backtracking
    }
    static class CancelKeepsMoney extends Kit {                // bug: cancel says "cancelled" but returns nothing
        @Override Machine make() { return new Machine() { @Override Result refundAll(String why) { inserted.clear(); state = new Idle(); return Result.say(why); } }; } // coins swallowed
    }
    static class SellsWhenShort extends Kit {                  // bug: no balance check
        @Override Machine make() { return new Machine() { @Override int balance() { return Math.max(100, super.balance()); } }; } // pretends there is always enough
    }
    static class MaintenanceTakesCoins extends Kit {           // bug: operator mode still accepts customer coins
        @Override Machine make() { return new Machine() { @Override void enterMaintenance() { state = new Maintenance() { @Override public Result insert(Machine m, int c) { return m.accept(c); } }; } }; } // coin accepted
    }
    static class ChangeNotDeducted extends Kit {               // bug: change paid out but the coin box is not reduced
        @Override Machine make() { return new Machine() { @Override void takeCoin(int c) { } }; } // phantom coins
    }

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("select without money is refused, stays IDLE", k -> { Machine m = k.machine(); return m.select("A1").message().equals("insert money first") && m.state.name().equals("IDLE"); }); // state default
        TESTS.put("coins build a balance in HAS_MONEY", k -> { Machine m = k.machine(); m.insert(20); return m.insert(5).message().equals("balance 25") && m.state.name().equals("HAS_MONEY"); }); // transition
        TESTS.put("exact payment: item, no change, back to IDLE", k -> { Machine m = k.machine(); m.insert(20); m.insert(5); Result r = m.select("A1"); return r.item().isPresent() && r.coinsOut().isEmpty() && m.state.name().equals("IDLE"); }); // sale
        TESTS.put("too little money: asks for more, keeps state", k -> { Machine m = k.machine(); m.insert(20); return m.select("A1").message().equals("insert 5 more") && m.state.name().equals("HAS_MONEY") && m.balance() == 20; }); // short
        TESTS.put("sold out is refused, money kept for another choice", k -> { Machine m = k.machine(); m.insert(20); m.insert(10); return m.select("B1").message().equals("juice sold out") && m.balance() == 30; }); // stock 0
        TESTS.put("cancel returns the exact coins", k -> { Machine m = k.machine(); m.insert(10); m.insert(2); m.insert(2); Result r = m.cancel(); return r.coinsOut().equals(List.of(10, 2, 2)) && m.state.name().equals("IDLE"); }); // refund
        TESTS.put("unknown coin comes straight back", k -> { Machine m = k.machine(); Result r = m.insert(3); return r.coinsOut().equals(List.of(3)) && m.state.name().equals("IDLE"); }); // validation
        TESTS.put("change 6 with coins {5x1, 2x3} is 2+2+2", k -> { Machine m = k.machine(); m.insert(20); Result r = m.select("A2"); return r.coinsOut().equals(List.of(2, 2, 2)); }); // greedy would fail: 5 then needs 1
        TESTS.put("no exact change: full refund, stock unchanged", k -> { Machine m = k.machine(); m.coins.clear(); m.insert(20); m.insert(10); Result r = m.select("A1"); return r.message().equals("exact change not available") && r.coinsOut().equals(List.of(20, 10)) && m.stock.get("A1") == 2; }); // safe abort
        TESTS.put("coin box is updated after a sale", k -> { Machine m = k.machine(); m.insert(20); m.select("A2"); return m.coins.getOrDefault(2, 0) == 0 && m.coins.get(20) == 1 && m.coins.get(5) == 1; }); // 2s paid out, 20 kept
        TESTS.put("maintenance refuses customers, allows restock", k -> { Machine m = k.machine(); m.enterMaintenance(); Result r = m.insert(10); m.restock("B1", 4); m.exitMaintenance(); return r.coinsOut().equals(List.of(10)) && m.stock.get("B1") == 4 && m.state.name().equals("IDLE"); }); // operator mode
        TESTS.put("restock outside maintenance is rejected", k -> throwsIt(() -> k.machine().restock("A1", 1))); // guard
        TESTS.put("unknown product keeps the money", k -> { Machine m = k.machine(); m.insert(10); return m.select("Z9").message().equals("unknown product Z9") && m.balance() == 10; }); // stay
    }
    static int failures(Kit kit, boolean print) {              // run all tests
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        Machine m = new Kit().machine();                       // stocked machine
        System.out.println("demo:");                           // a few customers
        String said = m.insert(20).message();                  // first coin moves IDLE -> HAS_MONEY
        System.out.println("  insert 20 -> " + said + ", state " + m.state.name()); // show the new state
        Result r = m.select("A2");                             // chips cost 14
        System.out.println("  select chips -> " + r.message() + ", change " + r.coinsOut() + ", state " + m.state.name()); // 6 = 2+2+2, back to IDLE
        m.insert(10); m.insert(10);                            // next customer: 20
        System.out.println("  select juice -> " + m.select("B1").message()); // sold out
        r = m.select("A1");                                    // cola 25, balance 20
        System.out.println("  select cola -> " + r.message()); // needs 5 more
        r = m.cancel();                                        // gives up
        System.out.println("  cancel -> " + r.message() + ", returned " + r.coinsOut() + ", state " + m.state.name()); // refund
        System.out.println("  coin box now: " + m.coins);      // after the chips sale
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("greedy change", new GreedyChange());      // bug 1
        mutants.put("cancel keeps the money", new CancelKeepsMoney()); // bug 2
        mutants.put("sells when money is short", new SellsWhenShort()); // bug 3
        mutants.put("maintenance accepts coins", new MaintenanceTakesCoins()); // bug 4
        mutants.put("change not deducted from coin box", new ChangeNotDeducted()); // bug 5
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // tests that noticed
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  insert 20 -> balance 20, state HAS_MONEY
  select chips -> enjoy your chips, change [2, 2, 2], state IDLE
  select juice -> juice sold out
  select cola -> insert 5 more
  cancel -> cancelled, returned [10, 10], state IDLE
  coin box now: {20=1, 5=1}
tests on the real design:
  pass  select without money is refused, stays IDLE
  pass  coins build a balance in HAS_MONEY
  pass  exact payment: item, no change, back to IDLE
  pass  too little money: asks for more, keeps state
  pass  sold out is refused, money kept for another choice
  pass  cancel returns the exact coins
  pass  unknown coin comes straight back
  pass  change 6 with coins {5x1, 2x3} is 2+2+2
  pass  no exact change: full refund, stock unchanged
  pass  coin box is updated after a sale
  pass  maintenance refuses customers, allows restock
  pass  restock outside maintenance is rejected
  pass  unknown product keeps the money
  13/13 passed
mutants (each must be killed by at least one test):
  greedy change: killed by 2 test(s)
  cancel keeps the money: killed by 2 test(s)
  sells when money is short: killed by 7 test(s)
  maintenance accepts coins: killed by 1 test(s)
  change not deducted from coin box: killed by 1 test(s)
```

## 9. Dry run of the demo
> **In one line:** one customer buys chips with change, the next one tries juice and cola, then cancels.
>
> **Picture:** two people at the machine one after another.

Start: cola (A1) 25 ×2, chips (A2) 14 ×5, juice (B1) 30 ×0; coin box {5×1, 2×3}.

| Step | State before | Action | Result | State after |
|---|---|---|---|---|
| 1 | IDLE | insert 20 | balance 20 | HAS_MONEY |
| 2 | HAS_MONEY | select chips (14) | change 6 = 2+2+2; coin box {20×1, 5×1} | IDLE |
| 3 | IDLE | insert 10, insert 10 | balance 20 | HAS_MONEY |
| 4 | HAS_MONEY | select juice | sold out, money kept | HAS_MONEY |
| 5 | HAS_MONEY | select cola (25) | "insert 5 more" | HAS_MONEY |
| 6 | HAS_MONEY | cancel | [10, 10] returned | IDLE |

The coin box ends as {20×1, 5×1}: the 20 from step 2 stays, the three 2s were paid out, and the cancelled 10s never entered the coin box (escrow).

## 10. Extensibility: likely follow-ups
> **In one line:** new payment types, states and policies plug in as new classes.
>
> **Picture:** extra modules clipped onto the machine.

| Follow-up | Change |
|---|---|
| card / UPI payment | a `PaymentPending` state and a `PaymentGateway` interface (practice set) |
| multiple items in one go | a cart in `HasMoney`; sell all or nothing |
| "exact change only" light | check before accepting money whether change is likely (practice set) |
| timeout refund | a timer that calls `cancel()` after N seconds idle in HAS_MONEY (practice set) |
| price changes and discounts | a `PricingStrategy` |
| remote monitoring | an observer on sales and low-stock events |
| out-of-order hardware | a `Broken` state that refuses everything except the operator |

## 11. Concurrency
> **In one line:** a physical machine serves one customer at a time, so a single lock per machine is enough; a remote API needs more care.
>
> **Picture:** one slot, one person at a time.

- Make the public button methods `synchronized` (or use one `ReentrantLock`) so a remote "restock" and a customer sale cannot interleave.
- If the machine is controlled over a network, use idempotency keys so a retried "select" does not dispense twice.
- Hardware events (coin sensor, motor done) arrive on other threads; push them into a single event queue processed in order.

## 12. Common mistakes
> **In one line:** vending-machine bugs that interviewers look for.
>
> **Picture:** a machine that eats your coins.

- Greedy change with limited coin counts.
- Mixing escrow coins into the coin box before the sale succeeds, so a cancel cannot return the exact coins.
- Dispensing first and checking change afterwards (item gone, no change).
- Forgetting to reduce the coin box when paying change.
- Giant `switch(state)` in every method instead of state classes.
- Letting maintenance accept coins, or restocking while a customer is mid-purchase.
- Not handling "sold out" and "unknown code" while keeping the money.

## 13. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the operator's service checklist.

- [ ] Coin validation; invalid coins returned at once.
- [ ] Balance builds; select refused without money.
- [ ] Unknown code, sold out, short money: money kept, message shown.
- [ ] Exact change with limited coins; abort and refund if impossible.
- [ ] Sale updates stock and coin box atomically.
- [ ] Cancel returns the exact coins.
- [ ] Maintenance refuses customers; operator actions only in maintenance.
- [ ] State table matches the classes.

## 14. Interview questions with answers
> **In one line:** vending-machine questions.
>
> **Picture:** the interviewer pointing at your state diagram.

1. **Why the state pattern here?** Every button behaves differently per state; one class per state avoids scattered `if` chains and makes new states cheap.
2. **Who owns the data, the machine or the states?** The machine (context); states are stateless behaviour objects, so they can even be shared singletons.
3. **Who performs transitions?** Here the machine's helpers set the next state; alternatively each state returns the next state. Pick one and be consistent.
4. **Why is greedy change wrong here?** With limited coin counts, the largest coin can block a valid answer (6 with {5×1, 2×3}).
5. **What if exact change is impossible?** Abort before changing anything and refund all inserted coins.
6. **Why keep inserted coins in escrow?** So cancel returns the same coins and the coin box only changes on a successful sale.
7. **How do you guarantee no money is lost?** Atomic sale: check everything first, then apply all changes; tests compare the coin box before and after.
8. **How would you add card payment?** A `PaymentPending` state; the gateway's callback moves to dispensing or back to idle.
9. **How do you handle a dispensing motor failure?** A `Dispensing` state; on failure, refund and move to `Broken` until the operator fixes it.
10. **Can a customer change their choice?** Yes, while in HAS_MONEY the money is kept after any refusal.
11. **How do you add an "exact change only" light?** Before accepting a note, check whether common prices could still be changed with the current coin box.
12. **Where is the Open/Closed principle visible?** New states and payment types are new classes; existing states stay untouched.
13. **Enum-based state machine or classes?** An enum with abstract methods works for small fixed machines; classes are better when states need dependencies or data.
14. **How would you test it?** One test per cell of the state table, plus change-making edge cases and atomicity checks; mutants prove the tests catch bugs.

## 15. Scenario-based questions
> **In one line:** situations from real machines.
>
> **Picture:** a complaint form taped to the machine.

1. **"A customer paid 20 for chips (14) and got nothing back."** Change not available and the code dispensed anyway; check change before dispensing.
2. **"The coin box report shows more 2s than were loaded."** Change paid out without being deducted (the fifth mutant).
3. **"Customers complain the machine keeps their money when they walk away."** Add a timeout that refunds after inactivity.
4. **"The operator restocked during a sale and the stock went negative."** Restock only in maintenance, and maintenance only when no customer money is inside.
5. **"Prices change every week."** Load prices from configuration; a pricing strategy for discounts.
6. **"We want to know when an item runs low."** Observer on stock changes, notifying a monitoring service.
7. **"The machine rejected a valid 5-rupee coin."** Sensor issue; log rejected coins for maintenance.
8. **"Remote double-click dispensed two items."** Idempotency key per request.

## 16. Quick revision
> **In one line:** the vending machine on one screen.
>
> **Picture:** the three-position switch and the coin tray.

- States: IDLE, HAS_MONEY, MAINTENANCE; one class each; the machine forwards buttons.
- Escrow until sale; exact change by search over limited coins; abort and refund if impossible.
- Sale is atomic: stock, coin box, change, state.
- Practice: [Day 12 practice problems](day-12-practice-problems.md).
