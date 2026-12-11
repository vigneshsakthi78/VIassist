# Day 8: Design Splitwise (Expense Sharing)

**Goal:** design an expense-sharing app: users, expenses split equally, by exact amounts or by percentages, pairwise balances that cancel out, settle-up payments, and "simplify debts" that settles a group with the fewest transfers, all in exact integer paise.

**Run:** `java SplitwiseLld.java` on JDK 21. **Practice set:** [Day 8 practice problems](day-08-practice-problems.md).

---

## 1. Words you need today
> **In one line:** the money words used in this design.
>
> **Picture:** the back page of a shared trip notebook where everyone's spending is written.

| Word | Meaning |
|---|---|
| expense | one payment by one person for a group, e.g. "hotel Rs 1200 paid by Asha" |
| share | the part of an expense one person must bear |
| split type | how shares are computed: EQUAL, EXACT or PERCENT |
| remainder | paise left after rounding shares down; must be given to someone, never lost |
| balance (pairwise) | "Dev owes Asha Rs 300" |
| netting | cancelling opposite debts: A owes B 100 and B owes A 60 becomes A owes B 40 |
| net balance | one number per person: positive = gets money back, negative = owes |
| settle up | recording a real repayment that reduces a debt |
| simplify debts | replacing many pairwise debts with fewer transfers that give everyone the same net result |
| conservation | all net balances always add up to zero: money is neither created nor lost |

## 2. Requirements
> **In one line:** record expenses, compute who owes whom, settle, and simplify.
>
> **Picture:** the features list on the app's store page.

**Questions to ask:** Which split types? Groups or only friends? Currencies? Can expenses be edited or deleted? Rounding rules? Do we need history and notifications?

**Functional (agreed):**

1. Users are registered by name; unknown users are rejected.
2. Add an expense: payer, positive amount in paise, note, split type and participants.
3. EQUAL: everyone pays `amount / n`; leftover paise go one each to participants in list order.
4. EXACT: amounts per participant, which must add up to the total.
5. PERCENT: whole percents adding up to 100; floor each share, then spread leftover paise in list order.
6. The payer's own share creates no debt. Opposite debts between two people always net out, so a pair has at most one direction.
7. Settle up: repay part or all of a debt; repaying more than owed is rejected.
8. Show net balances (they sum to zero) and a simplified list of transfers (at most n−1, money flows only from debtors to creditors).

**Non-functional:** amounts are exact (`long` paise); expenses may be added from many threads.

**Out of scope:** groups, editing expenses, multi-currency, notifications (see the practice set).

## 3. Entities and responsibilities
> **In one line:** split strategies compute shares; the ledger turns shares into netted debts and answers queries.
>
> **Picture:** a calculator (strategy), a notebook (ledger) and receipts (expenses).

| Class | Responsibility |
|---|---|
| `SplitType` | EQUAL, EXACT, PERCENT |
| `SplitStrategy` + `EqualSplit`, `ExactSplit`, `PercentSplit` | amount, users, values → map of shares that sums exactly to the amount |
| `spreadRemainder` | the single rounding rule shared by EQUAL and PERCENT |
| `Expense` (record) | immutable history: id, payer, amount, note, shares |
| `Transfer` (record) | one suggested payment from a debtor to a creditor |
| `Ledger` | users, netted pairwise debts, history; `addExpense`, `settle`, `net`, `simplify`; synchronized |

## 4. Class diagram
> **In one line:** the ledger uses a strategy per expense and keeps expenses and debts.
>
> **Picture:** a ledger book with a calculator clipped to its cover.

```mermaid
classDiagram
    class Ledger {
        -Set~String~ users
        -Map~String,Long~ owes
        -List~Expense~ expenses
        +addUser(name)
        +addExpense(paidBy, amount, note, type, among, values) Expense
        +settle(from, to, amount)
        +owed(a, b) long
        +net() Map~String,Long~
        +simplify() List~Transfer~
    }
    class SplitStrategy {
        <<interface>>
        +shares(amount, users, values) Map~String,Long~
    }
    class Expense {
        +int id
        +String paidBy
        +long amount
        +Map shares
    }
    class Transfer {
        +String from
        +String to
        +long amount
    }
    SplitStrategy <|.. EqualSplit
    SplitStrategy <|.. ExactSplit
    SplitStrategy <|.. PercentSplit
    Ledger ..> SplitStrategy : uses per expense
    Ledger "1" *-- "0..*" Expense
    Ledger ..> Transfer : creates
```

## 5. APIs
> **In one line:** add, settle, and three read methods.
>
> **Picture:** the four big buttons on the app's home screen.

| Method | Returns | Errors |
|---|---|---|
| `addExpense(paidBy, amount, note, type, among, values)` | the `Expense` with its shares | unknown user, amount ≤ 0, exact sum mismatch, percents ≠ 100 |
| `settle(from, to, amount)` | nothing | unknown user, amount ≤ 0 or more than owed |
| `owed(a, b)` | paise `a` owes `b` | none |
| `net()` | name → net paise | none |
| `simplify()` | list of transfers | none |

## 6. Money and rounding rules
> **In one line:** use integer paise and a single, deterministic rule for leftover paise so totals always match.
>
> **Picture:** splitting Rs 1 among 3 friends: someone must get the extra paisa.

- `double` would turn Rs 0.10 + 0.20 into 0.30000000000000004; `long` paise is exact.
- EQUAL 100 among 3: floor is 33 each (99), leftover 1 → first in the list: 34, 33, 33.
- PERCENT 50/30/20 of 999: floors 499, 299, 199 (997), leftover 2 → 500, 300, 199.
- The rule lives in one function, `spreadRemainder`, so EQUAL and PERCENT cannot drift apart. Tests pin the exact numbers, and the "equal split drops the remainder" mutant shows how one lost paisa per expense would be caught.
- Other valid rules: give the remainder to the payer, or round half-even per share and fix the last one. State your rule.

## 7. Netting and simplifying debts
> **In one line:** keep one direction per pair as you go, and compute a greedy settlement from net balances when asked.
>
> **Picture:** two friends tearing up each other's IOUs, then a group finding the shortest way to square up.

**Netting (`addDebt`):** before adding "D owes C x", look at "C owes D r". If r ≥ x, reduce it to r − x. Otherwise clear it and record "D owes C x − r". So a pair never has debts both ways.

**Simplifying (`simplify`):**

1. Compute each person's net (credits − debts).
2. Repeatedly match the largest creditor with the largest debtor (ties by name), transfer `min(credit, debt)`, update both.
3. Stop when nobody is owed anything.

Each step zeroes at least one person, so there are at most n − 1 transfers. Finding the true minimum is NP-hard in general (it relates to partitioning people into zero-sum groups), so greedy is the standard interview answer. Money only flows from debtors to creditors; the mutant that moves the debtor's full debt makes a creditor pay someone, and the test checks for that.

## 8. The full program
> **In one line:** split strategies, a netting ledger, greedy simplification, a trip demo, 13 tests and 5 mutants.
>
> **Picture:** the trip notebook, with every page checked by an accountant.

```java
import java.util.*;                                            // List, Map, TreeMap
import java.util.function.*;                                   // Predicate

public class SplitwiseLld {                                    // Day 8: Splitwise, expenses, balances and debt simplification
    enum SplitType { EQUAL, EXACT, PERCENT }                   // how an expense is divided

    interface SplitStrategy { Map<String, Long> shares(long amount, List<String> users, List<Long> values); } // user -> paise owed for this expense

    static Map<String, Long> spreadRemainder(Map<String, Long> base, long amount, List<String> users) { // give leftover paise one by one, in list order
        long left = amount - base.values().stream().mapToLong(Long::longValue).sum(); // paise lost to rounding down
        for (int i = 0; left > 0; i = (i + 1) % users.size(), left--) base.merge(users.get(i), 1L, Long::sum); // first users get +1
        return base;                                           // now sums to amount exactly
    }
    static class EqualSplit implements SplitStrategy {         // 100 among 3 -> 34, 33, 33
        public Map<String, Long> shares(long amount, List<String> users, List<Long> values) { // values unused
            Map<String, Long> m = new LinkedHashMap<>();       // keep order
            for (String u : users) m.put(u, amount / users.size()); // floor share
            return spreadRemainder(m, amount, users);          // fix rounding
        }
    }
    static class ExactSplit implements SplitStrategy {         // amounts given; must add up
        public Map<String, Long> shares(long amount, List<String> users, List<Long> values) { // values = paise each
            if (values.size() != users.size()) throw new IllegalArgumentException("one amount per user"); // shape
            if (values.stream().mapToLong(Long::longValue).sum() != amount) throw new IllegalArgumentException("exact amounts must add up to " + amount); // the key rule
            Map<String, Long> m = new LinkedHashMap<>();       // keep order
            for (int i = 0; i < users.size(); i++) m.put(users.get(i), values.get(i)); // copy
            return m;                                          // done
        }
    }
    static class PercentSplit implements SplitStrategy {       // whole percents adding to 100
        public Map<String, Long> shares(long amount, List<String> users, List<Long> values) { // values = percents
            if (values.size() != users.size()) throw new IllegalArgumentException("one percent per user"); // shape
            if (values.stream().mapToLong(Long::longValue).sum() != 100) throw new IllegalArgumentException("percents must add up to 100"); // rule
            Map<String, Long> m = new LinkedHashMap<>();       // keep order
            for (int i = 0; i < users.size(); i++) m.put(users.get(i), amount * values.get(i) / 100); // floor
            return spreadRemainder(m, amount, users);          // fix rounding
        }
    }
    static SplitStrategy strategy(SplitType t) {               // factory
        return switch (t) { case EQUAL -> new EqualSplit(); case EXACT -> new ExactSplit(); case PERCENT -> new PercentSplit(); }; // exhaustive
    }

    record Expense(int id, String paidBy, long amount, String note, Map<String, Long> shares) {} // immutable record of what happened
    record Transfer(String from, String to, long amount) {}    // "from pays to"

    static class Ledger {                                      // the service
        final Set<String> users = new TreeSet<>();             // registered users, sorted for stable output
        final Map<String, Long> owes = new TreeMap<>();        // "a>b" -> paise a owes b; only one direction per pair is kept
        final List<Expense> expenses = new ArrayList<>();      // history
        int nextId = 1;                                        // expense ids
        void addUser(String u) { users.add(u); }               // register
        void check(String u) { if (!users.contains(u)) throw new IllegalArgumentException("unknown user " + u); } // validation
        SplitStrategy strategyFor(SplitType t) { return strategy(t); } // overridable for mutants
        synchronized Expense addExpense(String paidBy, long amount, String note, SplitType type, List<String> among, List<Long> values) { // record an expense
            if (amount <= 0) throw new IllegalArgumentException("amount must be positive"); // rule
            check(paidBy); among.forEach(this::check);         // all known
            Map<String, Long> shares = strategyFor(type).shares(amount, among, values); // who owes what
            for (var e : shares.entrySet()) if (!e.getKey().equals(paidBy)) addDebt(e.getKey(), paidBy, e.getValue()); // the payer does not owe himself
            Expense ex = new Expense(nextId++, paidBy, amount, note, Map.copyOf(shares)); // record
            expenses.add(ex);                                  // history
            return ex;                                         // caller can show it
        }
        void addDebt(String debtor, String creditor, long amt) { // net against the reverse direction
            long reverse = owes.getOrDefault(creditor + ">" + debtor, 0L); // creditor already owes debtor?
            if (reverse >= amt) { put(creditor, debtor, reverse - amt); return; } // reduce the reverse debt
            put(creditor, debtor, 0);                          // reverse cleared
            owes.merge(debtor + ">" + creditor, amt - reverse, Long::sum); // the rest is new debt
        }
        void put(String a, String b, long v) { if (v == 0) owes.remove(a + ">" + b); else owes.put(a + ">" + b, v); } // keep the map clean
        long owed(String a, String b) { return owes.getOrDefault(a + ">" + b, 0L); } // how much a owes b
        synchronized void settle(String from, String to, long amt) { // record a repayment
            check(from); check(to);                            // known users
            if (amt <= 0 || amt > owed(from, to)) throw new IllegalArgumentException("can only repay up to " + owed(from, to)); // no overpay
            put(from, to, owed(from, to) - amt);               // reduce
        }
        synchronized Map<String, Long> net() {                 // + gets money back, - owes money
            Map<String, Long> n = new TreeMap<>();             // sorted
            for (String u : users) n.put(u, 0L);               // everyone listed
            for (var e : owes.entrySet()) { String[] ab = e.getKey().split(">"); n.merge(ab[0], -e.getValue(), Long::sum); n.merge(ab[1], e.getValue(), Long::sum); } // debtor down, creditor up
            return n;                                          // sums to 0
        }
        synchronized List<Transfer> simplify() {               // fewest transfers that settle everything (greedy)
            Map<String, Long> n = new TreeMap<>(net());        // working copy
            List<Transfer> out = new ArrayList<>();            // result
            while (true) {                                     // match biggest debtor with biggest creditor
                String cr = null, dr = null;                   // candidates
                for (var e : n.entrySet()) {                   // find extremes, ties by name (TreeMap order)
                    if (e.getValue() > 0 && (cr == null || e.getValue() > n.get(cr))) cr = e.getKey(); // largest credit
                    if (e.getValue() < 0 && (dr == null || e.getValue() < n.get(dr))) dr = e.getKey(); // largest debt
                }
                if (cr == null || dr == null) return out;      // all settled
                long x = transferAmount(n.get(cr), -n.get(dr)); // how much moves
                out.add(new Transfer(dr, cr, x));              // debtor pays creditor
                n.merge(cr, -x, Long::sum); n.merge(dr, x, Long::sum); // update
            }
        }
        long transferAmount(long credit, long debt) { return Math.min(credit, debt); } // settle the smaller side fully
    }

    // ---------- kit and mutants ----------
    static class Kit { Ledger ledger() { Ledger l = make(); for (String u : List.of("asha", "ravi", "meena", "dev")) l.addUser(u); return l; } Ledger make() { return new Ledger(); } } // 4 users
    static class EqualDropsRemainder extends Kit {             // bug: 100 / 3 -> 33 each, 1 paisa vanishes
        @Override Ledger make() { return new Ledger() { @Override SplitStrategy strategyFor(SplitType t) { return t != SplitType.EQUAL ? strategy(t) : (a, us, v) -> { Map<String, Long> m = new LinkedHashMap<>(); for (String u : us) m.put(u, a / us.size()); return m; }; } }; } // no remainder
    }
    static class ExactNoSumCheck extends Kit {                 // bug: exact amounts not validated
        @Override Ledger make() { return new Ledger() { @Override SplitStrategy strategyFor(SplitType t) { return t != SplitType.EXACT ? strategy(t) : (a, us, v) -> { Map<String, Long> m = new LinkedHashMap<>(); for (int i = 0; i < us.size(); i++) m.put(us.get(i), v.get(i)); return m; }; } }; } // trusts input
    }
    static class NoNetting extends Kit {                       // bug: A owes B and B owes A both kept
        @Override Ledger make() { return new Ledger() { @Override void addDebt(String d, String c, long amt) { owes.merge(d + ">" + c, amt, Long::sum); } }; } // never cancels
    }
    static class OverpayAllowed extends Kit {                  // bug: repay more than owed
        @Override Ledger make() { return new Ledger() { @Override synchronized void settle(String f, String t, long amt) { put(f, t, Math.max(0, owed(f, t) - amt)); } }; } // silently accepts
    }
    static class SimplifyMovesTooMuch extends Kit {            // bug: always moves the debtor's full debt
        @Override Ledger make() { return new Ledger() { @Override long transferAmount(long credit, long debt) { return debt; } }; } // overshoots the creditor, who then has to pay someone
    }

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final List<String> ARD = List.of("asha", "ravi", "dev"); // a common group of three
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("equal 100 among 3 -> 34, 33, 33", k -> k.ledger().addExpense("asha", 100, "tea", SplitType.EQUAL, ARD, List.of()).shares().equals(Map.of("asha", 34L, "ravi", 33L, "dev", 33L))); // remainder to first
        TESTS.put("exact amounts must add up", k -> throwsIt(() -> k.ledger().addExpense("asha", 100, "x", SplitType.EXACT, List.of("asha", "ravi"), List.of(60L, 30L)))); // 90 != 100
        TESTS.put("percent 50/30/20 of 999 -> 500, 300, 199", k -> k.ledger().addExpense("asha", 999, "x", SplitType.PERCENT, ARD, List.of(50L, 30L, 20L)).shares().equals(Map.of("asha", 500L, "ravi", 300L, "dev", 199L))); // floors 499, 299, 199 + 2
        TESTS.put("percents must add up to 100", k -> throwsIt(() -> k.ledger().addExpense("asha", 100, "x", SplitType.PERCENT, ARD, List.of(50L, 30L, 30L)))); // 110
        TESTS.put("payer does not owe himself", k -> { Ledger l = k.ledger(); l.addExpense("asha", 300, "x", SplitType.EQUAL, ARD, List.of()); return l.owed("ravi", "asha") == 100 && l.owed("dev", "asha") == 100 && !l.owes.containsKey("asha>asha"); }); // 2 debts
        TESTS.put("opposite debts cancel", k -> { Ledger l = k.ledger(); l.addExpense("asha", 200, "x", SplitType.EQUAL, List.of("asha", "ravi"), List.of()); l.addExpense("ravi", 200, "y", SplitType.EQUAL, List.of("asha", "ravi"), List.of()); return l.owes.isEmpty(); }); // 100 each way
        TESTS.put("partial netting keeps one direction", k -> { Ledger l = k.ledger(); l.addExpense("asha", 200, "x", SplitType.EQUAL, List.of("asha", "ravi"), List.of()); l.addExpense("ravi", 60, "y", SplitType.EXACT, List.of("asha"), List.of(60L)); return l.owed("ravi", "asha") == 40 && l.owed("asha", "ravi") == 0; }); // 100 - 60
        TESTS.put("settle reduces debt; overpay rejected", k -> { Ledger l = k.ledger(); l.addExpense("asha", 300, "x", SplitType.EQUAL, ARD, List.of()); l.settle("ravi", "asha", 40); return l.owed("ravi", "asha") == 60 && throwsIt(() -> l.settle("ravi", "asha", 61)); }); // 100 - 40
        TESTS.put("net balances sum to zero", k -> { Ledger l = k.ledger(); l.addExpense("asha", 1000, "x", SplitType.EQUAL, List.of("asha", "ravi", "meena"), List.of()); l.addExpense("meena", 500, "y", SplitType.PERCENT, List.of("ravi", "dev"), List.of(40L, 60L)); return l.net().values().stream().mapToLong(Long::longValue).sum() == 0; }); // conservation
        TESTS.put("chain A->B->C simplifies to A->C", k -> { Ledger l = k.ledger(); l.addExpense("ravi", 100, "x", SplitType.EXACT, List.of("asha"), List.of(100L)); l.addExpense("meena", 100, "y", SplitType.EXACT, List.of("ravi"), List.of(100L)); return l.simplify().equals(List.of(new Transfer("asha", "meena", 100))); }); // one transfer
        TESTS.put("simplify keeps everyone's net and uses <= n-1 transfers", k -> { Ledger l = k.ledger(); l.addExpense("asha", 1200, "x", SplitType.EQUAL, List.of("asha", "ravi", "meena", "dev"), List.of()); l.addExpense("ravi", 400, "y", SplitType.EQUAL, List.of("meena", "dev"), List.of()); Map<String, Long> n = new TreeMap<>(l.net()); List<Transfer> ts = l.simplify(); for (Transfer t : ts) { n.merge(t.from(), t.amount(), Long::sum); n.merge(t.to(), -t.amount(), Long::sum); } Map<String, Long> before = l.net(); boolean onlyDebtorsPay = ts.stream().allMatch(t -> before.get(t.from()) < 0 && before.get(t.to()) > 0); return ts.size() <= 3 && n.values().stream().allMatch(v -> v == 0) && onlyDebtorsPay; }); // settles all; money flows only from debtors to creditors
        TESTS.put("unknown user and bad amount rejected", k -> throwsIt(() -> k.ledger().addExpense("zoe", 100, "x", SplitType.EQUAL, ARD, List.of())) && throwsIt(() -> k.ledger().addExpense("asha", 0, "x", SplitType.EQUAL, ARD, List.of()))); // validation
        TESTS.put("8 threads x 50 expenses: totals exact", k -> { Ledger l = k.ledger(); List<Thread> ts = new ArrayList<>(); for (int t = 0; t < 8; t++) { Thread th = new Thread(() -> { for (int i = 0; i < 50; i++) l.addExpense("asha", 300, "x", SplitType.EQUAL, ARD, List.of()); }); ts.add(th); th.start(); } for (Thread th : ts) { try { th.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } return l.owed("ravi", "asha") == 400 * 100 && l.expenses.size() == 400; }); // no lost updates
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
    static String rs(long p) { return String.format("Rs %d.%02d", p / 100, p % 100); } // paise to rupees

    public static void main(String[] args) {                   // demo, tests, mutants
        Ledger l = new Kit().ledger();                         // asha, dev, meena, ravi
        System.out.println("demo: a weekend trip");            // the story
        l.addExpense("asha", 120000, "hotel", SplitType.EQUAL, List.of("asha", "ravi", "meena", "dev"), List.of()); // Rs 1200 / 4
        l.addExpense("ravi", 90000, "cab", SplitType.EXACT, List.of("asha", "meena", "dev"), List.of(30000L, 40000L, 20000L)); // exact
        l.addExpense("meena", 50000, "dinner", SplitType.PERCENT, List.of("asha", "ravi", "meena"), List.of(40L, 40L, 20L)); // percent
        for (var e : l.owes.entrySet()) System.out.println("  " + e.getKey().replace(">", " owes ") + " " + rs(e.getValue())); // pairwise after netting
        System.out.println("  net: " + l.net());               // + gets back, - pays
        System.out.println("  simplified: " + l.simplify());   // fewer transfers
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("equal split drops the remainder", new EqualDropsRemainder()); // bug 1
        mutants.put("exact split not validated", new ExactNoSumCheck()); // bug 2
        mutants.put("no netting of opposite debts", new NoNetting()); // bug 3
        mutants.put("overpayment allowed", new OverpayAllowed()); // bug 4
        mutants.put("simplify moves the full debt", new SimplifyMovesTooMuch()); // bug 5
        for (var m : mutants.entrySet()) {                     // each
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo: a weekend trip
  dev owes asha Rs 300.00
  dev owes ravi Rs 200.00
  meena owes asha Rs 100.00
  meena owes ravi Rs 200.00
  net: {asha=40000, dev=-50000, meena=-30000, ravi=40000}
  simplified: [Transfer[from=dev, to=asha, amount=40000], Transfer[from=meena, to=ravi, amount=30000], Transfer[from=dev, to=ravi, amount=10000]]
tests on the real design:
  pass  equal 100 among 3 -> 34, 33, 33
  pass  exact amounts must add up
  pass  percent 50/30/20 of 999 -> 500, 300, 199
  pass  percents must add up to 100
  pass  payer does not owe himself
  pass  opposite debts cancel
  pass  partial netting keeps one direction
  pass  settle reduces debt; overpay rejected
  pass  net balances sum to zero
  pass  chain A->B->C simplifies to A->C
  pass  simplify keeps everyone's net and uses <= n-1 transfers
  pass  unknown user and bad amount rejected
  pass  8 threads x 50 expenses: totals exact
  13/13 passed
mutants (each must be killed by at least one test):
  equal split drops the remainder: killed by 1 test(s)
  exact split not validated: killed by 1 test(s)
  no netting of opposite debts: killed by 2 test(s)
  overpayment allowed: killed by 1 test(s)
  simplify moves the full debt: killed by 1 test(s)
```

## 9. Dry run of the trip
> **In one line:** follow each expense into the pairwise table, then the nets, then the simplification.
>
> **Picture:** the notebook page filled in line by line.

| Step | Effect on debts (after netting) |
|---|---|
| hotel 120000, Asha, EQUAL among 4 | Ravi, Meena, Dev each owe Asha 30000 |
| cab 90000, Ravi, EXACT 30000/40000/20000 | Asha owes Ravi 30000 cancels Ravi owes Asha 30000 → 0; Meena owes Ravi 40000; Dev owes Ravi 20000 |
| dinner 50000, Meena, PERCENT 40/40/20 | Asha owes Meena 20000 reduces Meena→Asha 30000 to 10000; Ravi owes Meena 20000 reduces Meena→Ravi 40000 to 20000 |
| final pairs | Dev→Asha 30000, Dev→Ravi 20000, Meena→Asha 10000, Meena→Ravi 20000 (4 transfers) |
| nets | Asha +40000, Ravi +40000, Dev −50000, Meena −30000 (sum 0) |
| simplify step 1 | largest creditor Asha (tie with Ravi, name order), largest debtor Dev: Dev pays Asha 40000 |
| step 2 | Ravi +40000, Meena −30000: Meena pays Ravi 30000 |
| step 3 | Ravi +10000, Dev −10000: Dev pays Ravi 10000 → 3 transfers instead of 4 |

## 10. Extensibility: likely follow-ups
> **In one line:** new split types are new strategies; groups, edits and currencies extend the ledger.
>
> **Picture:** new pages added at the back of the notebook.

| Follow-up | Change |
|---|---|
| split by shares (2:1:1) | new `ShareSplit` strategy using `spreadRemainder` (practice set) |
| groups | a `Group` with members and its own ledger, or a group id on each debt (practice set) |
| delete or edit an expense | reverse its shares (add the opposite debts), then apply the new version (practice set) |
| multi-currency | store currency per expense; balances per currency, or convert at a recorded rate |
| reminders | observer on debts older than N days |
| activity feed | the expense list is already an event log |
| receipts and notes | fields on `Expense` |

## 11. Concurrency
> **In one line:** adding an expense updates several debts at once, so the whole update is one critical section.
>
> **Picture:** one person writing in the notebook at a time.

- `addExpense`, `settle`, `net` and `simplify` are `synchronized`. Without it, two threads could both read "Ravi owes Asha 100" and both write 200, losing one expense.
- The test "8 threads × 50 expenses" checks exact totals after 400 concurrent expenses.
- At scale: shard ledgers by group; inside a group, one lock (or one database transaction) per expense keeps all debts consistent.

## 12. Common mistakes
> **In one line:** errors that make balances wrong.
>
> **Picture:** a paisa falling through a crack in the table.

- `double` money; rounding without assigning the remainder.
- No validation that exact amounts or percents add up.
- Storing both "A owes B" and "B owes A".
- Letting the payer owe himself.
- Settle-up that accepts overpayment, silently turning a debtor into a creditor.
- Simplification that changes someone's net or makes creditors pay.
- Mixing up the sign convention for net balances; say "positive means gets money back".

## 13. Every-corner checklist
> **In one line:** tick before calling it done.
>
> **Picture:** an accountant's month-end checklist.

- [ ] Integer paise everywhere.
- [ ] Each split type's validation and rounding tested with exact numbers.
- [ ] Payer excluded from his own debts.
- [ ] Netting: full cancel, partial cancel, new direction.
- [ ] Settle: partial, full, overpay rejected.
- [ ] Nets sum to zero.
- [ ] Simplify: preserves nets, ≤ n−1 transfers, debtors pay creditors only.
- [ ] Unknown users and non-positive amounts rejected.
- [ ] Concurrent expenses do not lose updates.

## 14. Interview questions with answers
> **In one line:** common Splitwise questions.
>
> **Picture:** the interviewer reading your class diagram aloud.

1. **Why a strategy for split types?** Each type validates and computes differently; new types (shares, adjustments) are new classes.
2. **How do you handle Rs 100 split three ways?** Integer paise: 34, 33, 33, with a stated rule for who gets leftover paise.
3. **How are balances stored?** A map from ordered pair to amount, with only one direction per pair after netting.
4. **What does simplify debts do?** Finds transfers that give everyone the same net with fewer payments; greedy largest-creditor/largest-debtor gives at most n−1.
5. **Is greedy optimal?** Not always; the true minimum is NP-hard, but greedy is simple, fast and usually close.
6. **How do you check correctness of simplify?** Apply the transfers to the nets and check every net becomes zero, with transfers only from debtors to creditors.
7. **Why are net balances guaranteed to sum to zero?** Every debt subtracts from one person and adds to another by the same amount.
8. **How do you delete an expense?** Apply its shares in reverse (creditor owes debtors), which netting turns back into the original state.
9. **How would groups work?** A group owns its member list and expenses; balances can be per group or global across groups.
10. **How do you make it thread-safe?** One lock (or transaction) per expense update, because several pairwise debts change together.
11. **Why record expenses if you already have balances?** History, editing, auditing and recomputing balances after a bug.
12. **Where can precision still go wrong?** Percent splits with fractional percents, and currency conversion; use basis points or `BigDecimal` with a stated rounding mode.
13. **How do you show "you owe" and "you are owed" for one user?** Scan pairs where the user is debtor or creditor, or keep per-user indexes.
14. **What if a user leaves the group with a balance?** Block leaving until settled, or transfer the balance to a settlement record.

## 15. Scenario-based questions
> **In one line:** situations from real use.
>
> **Picture:** a group chat arguing about money.

1. **"Totals are off by a paisa after hundreds of expenses."** A split drops remainders; add the rounding rule and exact-number tests.
2. **"Ravi was charged twice for one dinner."** Make `addExpense` idempotent with a client request id, so a retried request does not record a second expense.
3. **"Asha paid but entered the wrong amount."** Edit = reverse the old shares and apply new ones, recorded as two events for audit.
4. **"Simplify told me to pay someone I've never met."** That is expected in group simplification; offer a "pairwise only" view as well.
5. **"We want a split where the host pays nothing."** EXACT with zero for the host, or a share split with weight 0.
6. **"A trip in Europe uses euros."** Store currency per expense and keep balances per currency; convert only at settle time with a recorded rate.
7. **"Two phones added the same expense at once and the balance doubled."** Concurrency was fine but the request was duplicated; see the idempotency answer.
8. **"Show who owes the most."** Sort nets ascending; the most negative owes the most.

## 16. Quick revision
> **In one line:** Splitwise on one screen.
>
> **Picture:** the app's summary card.

- Strategies for EQUAL, EXACT, PERCENT with one remainder rule; integer paise.
- Netting keeps one direction per pair; payer excluded.
- Nets sum to zero; greedy simplify ≤ n−1 transfers, debtors pay creditors.
- Synchronized updates; tests with exact paise.
- Practice: [Day 8 practice problems](day-08-practice-problems.md).
