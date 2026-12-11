# Day 18: Design an ATM

**Goal:** design an ATM that combines three classic LLD ideas: a **state machine** for the session (idle, card inserted, authenticated), a **chain of responsibility** of note cassettes that finds a payable combination, and a **thread-safe bank** where two ATMs on one joint account can never overdraw it. Proved with 13 tests (including a forced race) and 5 mutants.

**Run:** `java AtmLld.java` on JDK 21. **Practice set:** [Day 18 practice problems](day-18-practice-problems.md). Related: [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 12 vending machine](day-12-vending-machine.md).

---

## 1. Words you need today
> **In one line:** ATM and banking vocabulary plus the patterns used.
>
> **Picture:** a cash machine on a street corner connected by a cable to the bank.

| Word | Meaning |
|---|---|
| session | everything between inserting and ejecting a card |
| PIN | personal identification number; 3 wrong tries and the card is retained |
| card retention | the ATM keeps the card for security |
| cassette | a box holding notes of one denomination (2000, 500, 200, 100) |
| denomination | the value of a note |
| chain of responsibility | a chain of handlers, each doing its part and passing the rest on (here: each cassette pays what it can) |
| backtracking | trying fewer notes of a large denomination when the greedy choice leads to a dead end |
| daily limit | the most an account may withdraw per day (here 20,000) |
| joint account | one account with several cards; two ATMs may act on it at once |
| check-then-act | reading a value and acting on it later; unsafe unless both happen under one lock |
| compensation (reversal) | undoing a debit when the cash could not be dispensed |
| atomic | happens completely or not at all, with nobody seeing a half-done state |

## 2. Requirements
> **In one line:** let a cardholder check the balance and withdraw cash safely, with exact notes and correct limits.
>
> **Picture:** the instruction sticker on the ATM screen.

**Questions to ask:** Which operations (withdraw, balance, deposit, transfer, PIN change)? Denominations and how many of each? Daily limits? PIN tries before retention? What if the machine cannot make the amount? Multiple ATMs on one account? Receipts? Network failures?

**Functional (agreed):**

1. Insert card → enter PIN; 3 wrong PINs retain the card.
2. After authentication: balance inquiry and withdrawal; operations before the PIN are refused.
3. Withdrawals must be positive multiples of 100.
4. The machine first checks it can pay the amount with its notes (any valid combination, preferring large notes); otherwise nothing is debited.
5. The bank refuses insufficient funds and amounts above the 20,000 daily limit.
6. On success, the account is debited, notes are removed from cassettes, and cash is dispensed.
7. Eject ends the session.

**Non-functional:** no overdraft even with two ATMs on one account at the same instant; no money lost (debit only when cash can be paid); one customer per machine.

**Out of scope:** deposits, transfers, receipts, network failure handling, admin refill (practice set).

## 3. Entities and responsibilities
> **In one line:** the ATM runs the session; the dispenser plans notes; the bank owns money and limits.
>
> **Picture:** the machine's screen, its cash drawer, and the bank's server.

| Class | Responsibility |
|---|---|
| `Account` | id, PIN, balance, withdrawn today, wrong-PIN count |
| `Bank` | card → account; `verifyPin`, `balance`, `withdraw` (atomic check + debit per account), `reverse` |
| `NoteHandler` | one cassette (note, count, next); `plan(amount)` with backtracking down the chain |
| `Dispenser` | the chain head, `plan`, `take`, `cash` |
| `Atm` | state (IDLE, CARD_INSERTED, AUTHENTICATED), current card, retained cards; `insert`, `pin`, `balance`, `withdraw`, `eject` |
| `Result` | screen message plus notes dispensed |

## 4. Class diagram
> **In one line:** an ATM uses a dispenser (a chain of cassettes) and a bank (shared by all ATMs).
>
> **Picture:** many machines, one bank.

```mermaid
classDiagram
    class Atm {
        -StateName state
        -String card
        +insert(card) Result
        +pin(pin) Result
        +balance() Result
        +withdraw(amount) Result
        +eject() Result
    }
    class Dispenser {
        +plan(amount) Map
        +take(plan)
        +cash() long
    }
    class NoteHandler {
        +note
        +count
        +plan(amount) Map
    }
    class Bank {
        +verifyPin(card, pin) boolean
        +balance(card) long
        +withdraw(card, amount) String
        +reverse(card, amount)
    }
    class Account {
        +id
        +balance
        +withdrawnToday
        +wrongPins
    }
    class StateName {
        <<enumeration>>
        IDLE
        CARD_INSERTED
        AUTHENTICATED
    }
    Atm --> Dispenser
    Atm --> Bank
    Atm --> StateName
    Dispenser o-- NoteHandler
    NoteHandler --> NoteHandler : next
    Bank o-- Account
```

## 5. APIs
> **In one line:** five buttons on the machine, four calls to the bank.
>
> **Picture:** the keypad and the network cable.

| Method | Allowed in | Result |
|---|---|---|
| `insert(card)` | IDLE | "enter PIN" → CARD_INSERTED |
| `pin(p)` | CARD_INSERTED | "welcome" → AUTHENTICATED; "wrong PIN"; "card retained" → IDLE |
| `balance()` | AUTHENTICATED | "balance N" |
| `withdraw(amount)` | AUTHENTICATED | notes, or a reason; nothing debited on failure |
| `eject()` | any | "take your card" → IDLE |
| `Bank.withdraw(card, amount)` | — | "ok", "insufficient funds", "daily limit exceeded" |

## 6. Session states and the withdrawal sequence
> **In one line:** three states; withdrawal checks the machine first, then the bank, then dispenses.
>
> **Picture:** a three-step turnstile.

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> CARD_INSERTED : insert known card
    CARD_INSERTED --> CARD_INSERTED : wrong PIN (1st, 2nd)
    CARD_INSERTED --> IDLE : 3rd wrong PIN (card retained)
    CARD_INSERTED --> AUTHENTICATED : correct PIN
    AUTHENTICATED --> AUTHENTICATED : balance / withdraw
    AUTHENTICATED --> IDLE : eject
    CARD_INSERTED --> IDLE : eject
```

```mermaid
sequenceDiagram
    participant U as user
    participant A as ATM
    participant D as dispenser
    participant B as bank
    U->>A: withdraw 3800
    A->>A: multiple of 100?
    A->>D: plan(3800)
    D-->>A: 2000x1, 500x3, 200x1, 100x1
    A->>B: withdraw(card, 3800)
    B->>B: lock account, check balance and limit, debit
    B-->>A: ok
    A->>D: take(plan)
    A-->>U: cash
```

**Key decisions:**

- **Plan cash before debiting.** If the machine cannot pay, the customer's money is untouched (the "debit first" mutant shows the bug).
- **Check and debit inside one account lock.** Two ATMs on a joint account would otherwise both pass the balance check.
- **Chain with backtracking.** Each cassette tries its maximum, then fewer, asking the next cassette for the rest. Pure greedy fails cases like 600 from {500×1, 200×3}.
- **Machine-level `synchronized`.** One customer per machine; the session's state cannot be changed by two threads.
- **Compensation.** If the hardware fails after a debit, `reverse` credits the account (practice set covers the flow).

## 7. The full program
> **In one line:** bank, dispenser chain, ATM state machine, a demo, 13 tests and 5 mutants.
>
> **Picture:** the ATM with its front panel removed.

```java
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // barrier, executors
import java.util.function.*;                                   // Predicate

public class AtmLld {                                          // Day 18: ATM with a state machine, a note-dispensing chain, and a thread-safe bank
    // ---------- bank side ----------
    static class Account {                                     // one bank account (may be joint: two cards, one account)
        final String id, pin; long balance, withdrawnToday; int wrongPins; // money in rupees
        Account(String id, String pin, long balance) { this.id = id; this.pin = pin; this.balance = balance; } // open
    }
    static class Bank {                                        // the bank's server; every ATM talks to it
        static final long DAILY_LIMIT = 20_000;                // per account per day
        final Map<String, Account> byCard = new HashMap<>();   // card number -> account
        volatile Runnable gap = () -> { };                     // test hook between the check and the debit, to force races
        boolean verifyPin(String card, String pin) { Account a = byCard.get(card); synchronized (a) { if (a.pin.equals(pin)) { a.wrongPins = 0; return true; } a.wrongPins++; return false; } } // counts failures
        int wrongPins(String card) { Account a = byCard.get(card); synchronized (a) { return a.wrongPins; } } // for retention
        long balance(String card) { Account a = byCard.get(card); synchronized (a) { return a.balance; } } // inquiry
        String withdraw(String card, long amount) {            // check and debit as one atomic step per account
            Account a = byCard.get(card);                      // the (possibly joint) account
            synchronized (a) {                                 // two ATMs on one account are serialised here
                if (amount > a.balance) return "insufficient funds"; // check 1
                if (a.withdrawnToday + amount > DAILY_LIMIT) return "daily limit exceeded"; // check 2
                gap.run();                                     // test hook: a forced pause after checking
                a.balance -= amount; a.withdrawnToday += amount; // debit
                return "ok";                                   // success
            }
        }
        void reverse(String card, long amount) { Account a = byCard.get(card); synchronized (a) { a.balance += amount; a.withdrawnToday -= amount; } } // compensation if the machine fails to dispense
    }

    // ---------- cash dispenser: chain of responsibility with backtracking ----------
    static class NoteHandler {                                 // one cassette of one denomination, linked to the next smaller one
        final int note; int count; NoteHandler next;           // value, notes left, next in chain
        NoteHandler(int note, int count) { this.note = note; this.count = count; } // load
        Map<Integer, Integer> plan(int amount) {               // a combination for `amount` using this and later cassettes, or null
            if (amount == 0) return new TreeMap<>(Comparator.reverseOrder()); // done: empty plan
            for (int k = Math.min(count, amount / note); k >= 0; k--) { // most notes first, then fewer
                int rest = amount - k * note;                  // what remains
                Map<Integer, Integer> tail = rest == 0 ? new TreeMap<>(Comparator.reverseOrder()) : next == null ? null : next.plan(rest); // ask the chain
                if (tail != null) { if (k > 0) tail.put(note, k); return tail; } // found
            }
            return null;                                       // impossible with these cassettes
        }
    }
    static class Dispenser {                                   // the cassettes as a chain
        final NoteHandler head; final Map<Integer, NoteHandler> byNote = new LinkedHashMap<>(); // first handler and lookup
        Dispenser(int[][] loads) { NoteHandler prev = null, first = null; for (int[] l : loads) { NoteHandler h = new NoteHandler(l[0], l[1]); byNote.put(l[0], h); if (prev == null) first = h; else prev.next = h; prev = h; } head = first; } // largest first
        Map<Integer, Integer> plan(int amount) { return head.plan(amount); } // overridable
        void take(Map<Integer, Integer> plan) { plan.forEach((note, k) -> byNote.get(note).count -= k); } // remove the notes
        long cash() { long s = 0; for (NoteHandler h : byNote.values()) s += (long) h.note * h.count; return s; } // total inside
    }

    // ---------- ATM: state pattern ----------
    enum StateName { IDLE, CARD_INSERTED, AUTHENTICATED }      // the machine's states
    record Result(String message, Map<Integer, Integer> notes) { static Result say(String m) { return new Result(m, Map.of()); } } // screen + cash
    static class Atm {                                         // one machine, one customer at a time
        final Bank bank; final Dispenser cash; StateName state = StateName.IDLE; String card; // context data
        final List<String> retained = new ArrayList<>();       // cards swallowed after 3 wrong PINs
        Atm(Bank bank, Dispenser cash) { this.bank = bank; this.cash = cash; } // wiring
        synchronized Result insert(String c) { if (state != StateName.IDLE) return Result.say("card already inside"); if (!bank.byCard.containsKey(c)) return Result.say("card not recognised"); card = c; state = StateName.CARD_INSERTED; return Result.say("enter PIN"); } // IDLE -> CARD_INSERTED
        synchronized Result pin(String p) {                    // CARD_INSERTED -> AUTHENTICATED, or retain
            if (state != StateName.CARD_INSERTED) return Result.say("insert card first"); // wrong state
            if (bank.verifyPin(card, p)) { state = StateName.AUTHENTICATED; return Result.say("welcome"); } // ok
            if (retainAfter(bank.wrongPins(card))) { retained.add(card); card = null; state = StateName.IDLE; return Result.say("card retained"); } // third strike
            return Result.say("wrong PIN");                    // try again
        }
        boolean retainAfter(int wrong) { return wrong >= 3; }  // overridable policy
        synchronized Result balance() { if (state != StateName.AUTHENTICATED) return Result.say("enter PIN first"); return Result.say("balance " + bank.balance(card)); } // inquiry
        synchronized Result withdraw(int amount) {             // the main use case
            if (state != StateName.AUTHENTICATED) return Result.say("enter PIN first"); // wrong state
            if (amount <= 0 || amount % 100 != 0) return Result.say("amount must be a multiple of 100"); // smallest note
            Map<Integer, Integer> plan = cash.plan(amount);    // can this machine pay it? (checked BEFORE debiting)
            if (plan == null) return Result.say("cannot dispense " + amount + " with available notes"); // nothing debited
            String r = debit(amount);                          // the bank decides
            if (!r.equals("ok")) return Result.say(r);         // refused: nothing dispensed
            cash.take(plan);                                   // notes leave the cassettes
            return new Result("take your cash", plan);         // dispensed
        }
        String debit(int amount) { return bank.withdraw(card, amount); } // overridable
        synchronized Result eject() { card = null; state = StateName.IDLE; return Result.say("take your card"); } // end of session
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // a bank with two accounts (one joint) and an ATM factory
        Bank bank() { Bank b = new Bank(); Account asha = new Account("A1", "1234", 50_000), joint = new Account("J1", "9999", 10_000); b.byCard.put("CARD-ASHA", asha); b.byCard.put("CARD-J1", joint); b.byCard.put("CARD-J2", joint); return b; } // joint account has two cards
        Dispenser cash() { return dispenser(new int[][] { { 2000, 10 }, { 500, 20 }, { 200, 20 }, { 100, 20 } }); } // 20,000 + 10,000 + 4,000 + 2,000 = 36,000 inside
        Dispenser dispenser(int[][] loads) { return new Dispenser(loads); } // overridable, so mutants also affect custom cassettes
        Atm atm(Bank b, Dispenser d) { return new Atm(b, d); } // overridable
        Atm ready(Bank b, String card, String pin) { Atm a = atm(b, cash()); a.insert(card); a.pin(pin); return a; } // logged-in helper
    }
    static class NoRetention extends Kit { @Override Atm atm(Bank b, Dispenser d) { return new Atm(b, d) { @Override boolean retainAfter(int w) { return false; } }; } } // bug: unlimited guesses
    static class DebitFirst extends Kit { @Override Atm atm(Bank b, Dispenser d) { return new Atm(b, d) { @Override synchronized Result withdraw(int amount) { if (state != StateName.AUTHENTICATED) return Result.say("enter PIN first"); String r = debit(amount); if (!r.equals("ok")) return Result.say(r); Map<Integer, Integer> p = cash.plan(amount); if (p == null) return Result.say("cannot dispense"); cash.take(p); return new Result("take your cash", p); } }; } } // bug: money taken, no cash
    static class GreedyOnly extends Kit { @Override Dispenser dispenser(int[][] loads) { return new Dispenser(loads) { @Override Map<Integer, Integer> plan(int amount) { Map<Integer, Integer> p = new TreeMap<>(Comparator.reverseOrder()); for (NoteHandler h = head; h != null; h = h.next) { int k = Math.min(h.count, amount / h.note); if (k > 0) p.put(h.note, k); amount -= k * h.note; } return amount == 0 ? p : null; } }; } } // bug: no backtracking
    static class NoDailyLimit extends Kit { @Override Bank bank() { Bank b = super.bank(); Bank nb = new Bank() { @Override String withdraw(String card, long amount) { Account a = byCard.get(card); synchronized (a) { if (amount > a.balance) return "insufficient funds"; a.balance -= amount; a.withdrawnToday += amount; return "ok"; } } }; nb.byCard.putAll(b.byCard); return nb; } } // bug: limit ignored
    static class UnlockedAccount extends Kit { @Override Bank bank() { Bank b = super.bank(); Bank nb = new Bank() { @Override String withdraw(String card, long amount) { Account a = byCard.get(card); if (amount > a.balance) return "insufficient funds"; if (a.withdrawnToday + amount > DAILY_LIMIT) return "daily limit exceeded"; gap.run(); synchronized (a) { a.balance -= amount; a.withdrawnToday += amount; } return "ok"; } }; nb.byCard.putAll(b.byCard); return nb; } } // bug: check outside the lock

    // ---------- test driver ----------
    static void rendezvous(CyclicBarrier bar) { try { bar.await(500, TimeUnit.MILLISECONDS); } catch (Exception e) { /* timed out: the other thread is waiting on the lock, which is the correct behaviour */ } } // used by the forced race
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one per rule
        TESTS.put("operations before the PIN are refused", k -> { Bank b = k.bank(); Atm a = k.atm(b, k.cash()); a.insert("CARD-ASHA"); return a.withdraw(500).message().equals("enter PIN first") && a.state == StateName.CARD_INSERTED; }); // state guard
        TESTS.put("three wrong PINs retain the card", k -> { Bank b = k.bank(); Atm a = k.atm(b, k.cash()); a.insert("CARD-ASHA"); a.pin("0000"); a.pin("1111"); Result r = a.pin("2222"); return r.message().equals("card retained") && a.retained.contains("CARD-ASHA") && a.state == StateName.IDLE; }); // security
        TESTS.put("correct PIN authenticates and shows the balance", k -> { Atm a = k.ready(k.bank(), "CARD-ASHA", "1234"); return a.state == StateName.AUTHENTICATED && a.balance().message().equals("balance 50000"); }); // inquiry
        TESTS.put("3800 is paid as 2000 + 3x500 + 200 + 100", k -> { Bank b = k.bank(); Atm a = k.ready(b, "CARD-ASHA", "1234"); Result r = a.withdraw(3800); return r.notes().equals(Map.of(2000, 1, 500, 3, 200, 1, 100, 1)) && b.balance("CARD-ASHA") == 46_200; }); // fewest large notes first
        TESTS.put("amounts must be multiples of 100", k -> k.ready(k.bank(), "CARD-ASHA", "1234").withdraw(250).message().equals("amount must be a multiple of 100")); // validation
        TESTS.put("insufficient funds: nothing dispensed", k -> { Bank b = k.bank(); Atm a = k.ready(b, "CARD-J1", "9999"); Result r = a.withdraw(12_000); return r.message().equals("insufficient funds") && r.notes().isEmpty() && a.cash.cash() == 36_000; }); // 10,000 in the joint account; machine untouched
        TESTS.put("daily limit of 20000 across withdrawals", k -> { Bank b = k.bank(); Atm a = k.ready(b, "CARD-ASHA", "1234"); a.withdraw(15_000); return a.withdraw(6_000).message().equals("daily limit exceeded") && a.withdraw(5_000).message().equals("take your cash"); }); // 15k + 5k = 20k ok
        TESTS.put("machine short of notes: no debit", k -> { Bank b = k.bank(); Atm a = k.atm(b, k.dispenser(new int[][] { { 2000, 1 }, { 500, 0 }, { 200, 0 }, { 100, 0 } })); a.insert("CARD-ASHA"); a.pin("1234"); Result r = a.withdraw(3000); return r.message().startsWith("cannot dispense") && b.balance("CARD-ASHA") == 50_000; }); // check cash first
        TESTS.put("600 from {500x1, 200x3} is 3x200", k -> { Bank b = k.bank(); Atm a = k.atm(b, k.dispenser(new int[][] { { 2000, 0 }, { 500, 1 }, { 200, 3 }, { 100, 0 } })); a.insert("CARD-ASHA"); a.pin("1234"); return a.withdraw(600).notes().equals(Map.of(200, 3)); }); // backtracking beats greedy
        TESTS.put("cassettes are reduced after dispensing", k -> { Bank b = k.bank(); Atm a = k.ready(b, "CARD-ASHA", "1234"); a.withdraw(4500); return a.cash.byNote.get(2000).count == 8 && a.cash.byNote.get(500).count == 19 && a.cash.cash() == 31_500; }); // 2x2000 + 500 taken from 36,000
        TESTS.put("eject ends the session", k -> { Atm a = k.ready(k.bank(), "CARD-ASHA", "1234"); a.eject(); return a.state == StateName.IDLE && a.balance().message().equals("enter PIN first"); }); // no leftover session
        TESTS.put("forced race: two ATMs on one joint account never overdraw", k -> { Bank b = k.bank(); Atm x = k.ready(b, "CARD-J1", "9999"), y = k.ready(b, "CARD-J2", "9999"); CyclicBarrier bar = new CyclicBarrier(2); b.gap = () -> rendezvous(bar); ExecutorService ex = Executors.newFixedThreadPool(2); Future<Result> f1 = ex.submit(() -> x.withdraw(6000)), f2 = ex.submit(() -> y.withdraw(6000)); try { int ok = (f1.get(5, TimeUnit.SECONDS).message().equals("take your cash") ? 1 : 0) + (f2.get(5, TimeUnit.SECONDS).message().equals("take your cash") ? 1 : 0); return ok == 1 && b.balance("CARD-J1") == 4000; } catch (Exception e) { return false; } finally { ex.shutdownNow(); b.gap = () -> { }; } }); // check-then-act inside the lock
        TESTS.put("20 parallel 1000 withdrawals on 10000: exactly 10 succeed", k -> { Bank b = k.bank(); List<Atm> atms = new ArrayList<>(); for (int i = 0; i < 20; i++) atms.add(k.ready(b, i % 2 == 0 ? "CARD-J1" : "CARD-J2", "9999")); ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<Result>> fs = new ArrayList<>(); for (Atm a : atms) fs.add(ex.submit(() -> a.withdraw(1000))); int ok = 0; try { for (Future<Result> f : fs) if (f.get(5, TimeUnit.SECONDS).message().equals("take your cash")) ok++; } catch (Exception e) { return false; } finally { ex.shutdown(); } return ok == 10 && b.balance("CARD-J1") == 0; }); // invariant, not timing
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
        Kit kit = new Kit(); Bank bank = kit.bank(); Atm atm = kit.atm(bank, kit.cash()); // one machine
        System.out.println("demo:");                           // story
        System.out.println("  insert CARD-ASHA -> " + atm.insert("CARD-ASHA").message() + " [" + atm.state + "]"); // IDLE -> CARD_INSERTED
        System.out.println("  PIN 1111 -> " + atm.pin("1111").message()); // wrong once
        System.out.println("  PIN 1234 -> " + atm.pin("1234").message() + " [" + atm.state + "]"); // AUTHENTICATED
        Result r = atm.withdraw(3800);                         // cash
        System.out.println("  withdraw 3800 -> " + r.message() + " " + r.notes()); // notes
        System.out.println("  withdraw 17000 -> " + atm.withdraw(17_000).message()); // 3800 + 17000 > 20000
        System.out.println("  " + atm.balance().message());    // 46200
        System.out.println("  eject -> " + atm.eject().message() + " [" + atm.state + "]"); // IDLE
        System.out.println("  cash left in machine: " + atm.cash.cash()); // 36000 - 3800
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed; verdicts only, because thread timing varies):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("card never retained", new NoRetention()); // 1
        mutants.put("debit before checking cash", new DebitFirst()); // 2
        mutants.put("greedy dispensing only", new GreedyOnly()); // 3
        mutants.put("daily limit ignored", new NoDailyLimit()); // 4
        mutants.put("balance check outside the account lock", new UnlockedAccount()); // 5
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  insert CARD-ASHA -> enter PIN [CARD_INSERTED]
  PIN 1111 -> wrong PIN
  PIN 1234 -> welcome [AUTHENTICATED]
  withdraw 3800 -> take your cash {2000=1, 500=3, 200=1, 100=1}
  withdraw 17000 -> daily limit exceeded
  balance 46200
  eject -> take your card [IDLE]
  cash left in machine: 32200
tests on the real design:
  pass  operations before the PIN are refused
  pass  three wrong PINs retain the card
  pass  correct PIN authenticates and shows the balance
  pass  3800 is paid as 2000 + 3x500 + 200 + 100
  pass  amounts must be multiples of 100
  pass  insufficient funds: nothing dispensed
  pass  daily limit of 20000 across withdrawals
  pass  machine short of notes: no debit
  pass  600 from {500x1, 200x3} is 3x200
  pass  cassettes are reduced after dispensing
  pass  eject ends the session
  pass  forced race: two ATMs on one joint account never overdraw
  pass  20 parallel 1000 withdrawals on 10000: exactly 10 succeed
  13/13 passed
mutants (each must be killed; verdicts only, because thread timing varies):
  card never retained: killed
  debit before checking cash: killed
  greedy dispensing only: killed
  daily limit ignored: killed
  balance check outside the account lock: killed
```

## 8. Dry run of the demo
> **In one line:** one wrong PIN, a 3800 withdrawal, a refused 17,000 withdrawal, then eject.
>
> **Picture:** one customer at the machine.

Machine cash: 2000×10 + 500×20 + 200×20 + 100×20 = 36,000. Asha's balance: 50,000.

| Step | State | Action | Result |
|---|---|---|---|
| 1 | IDLE | insert CARD-ASHA | "enter PIN" → CARD_INSERTED |
| 2 | CARD_INSERTED | PIN 1111 | "wrong PIN" (1 of 3) |
| 3 | CARD_INSERTED | PIN 1234 | "welcome" → AUTHENTICATED (counter reset) |
| 4 | AUTHENTICATED | withdraw 3800 | plan: 2000 takes 1 (1800 left), 500 takes 3 (300 left), 200 takes 1, 100 takes 1; bank ok |
| 5 | AUTHENTICATED | withdraw 17,000 | plan exists, but 3800 + 17,000 > 20,000 → "daily limit exceeded" |
| 6 | AUTHENTICATED | balance | 50,000 − 3800 = 46,200 |
| 7 | AUTHENTICATED | eject | → IDLE; machine cash 36,000 − 3800 = 32,200 |

**The 600 case (backtracking):** cassettes {500×1, 200×3}. 500 tries 1 note → 100 left → 200 cannot pay 100, 100-cassette empty → dead end. 500 tries 0 notes → 600 left → 200 takes 3 → done.

## 9. Extensibility: likely follow-ups
> **In one line:** new transactions, failures and admin tasks fit the same structure.
>
> **Picture:** new buttons added to the ATM screen.

| Follow-up | Change |
|---|---|
| deposit | a new transaction type; cassettes for deposits; bank credit after counting (practice set) |
| dispense failure after debit | reverse the debit; mark the machine OUT_OF_SERVICE (practice set) |
| session timeout | eject or retain the card after inactivity (practice set) |
| transfers, PIN change, mini statement | more transaction classes (command pattern) |
| low-cash alerts and refill | observer on cassette counts; admin mode like Day 12's maintenance |
| different note preferences | a strategy: "large notes" vs "mix of small notes" |
| network failures | idempotent transaction ids; the bank ignores repeated requests |

## 10. Concurrency
> **In one line:** the danger is not one ATM, it is many ATMs and branch counters acting on one account.
>
> **Picture:** two people with cards for the same joint account at two machines, pressing "withdraw" together.

- `Bank.withdraw` checks balance and limit and debits inside `synchronized (account)`. The forced race test makes both threads pause after checking (`gap` + `CyclicBarrier`); with the lock, the second thread waits outside, so exactly one 6000 withdrawal succeeds on 10,000. The "check outside the lock" mutant lets both succeed.
- The stress test: 20 parallel 1000 withdrawals on 10,000 → exactly 10 succeed and the balance is 0, regardless of timing.
- In a real bank this is a database transaction: `UPDATE account SET balance = balance − ? WHERE id = ? AND balance >= ?` and check the row count.
- Each `Atm` method is `synchronized`, so one machine handles one action at a time.
- Lock ordering matters for transfers (two accounts): always lock the smaller id first (Day 5).

## 11. Common mistakes
> **In one line:** ATM bugs interviewers look for.
>
> **Picture:** a receipt saying 3800 was debited, with no cash in the tray.

- Debiting before confirming the machine can pay.
- Greedy note selection without backtracking.
- Checking balance outside the lock (overdraft under concurrency).
- Not resetting the wrong-PIN counter after success, or not retaining the card.
- Allowing operations before authentication.
- Forgetting the daily limit across several withdrawals.
- Not updating cassette counts.
- One giant class doing session, cash and banking.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the bank's certification checklist for a new ATM model.

- [ ] State guards for every button.
- [ ] 3 wrong PINs retain; success resets the counter.
- [ ] Amount validation (positive, multiple of 100).
- [ ] Machine cash planned before debit; backtracking.
- [ ] Insufficient funds; daily limit across withdrawals.
- [ ] Cassettes reduced; total cash correct.
- [ ] Eject clears the session.
- [ ] Joint-account race and parallel stress test.

## 13. Interview questions with answers
> **In one line:** ATM questions.
>
> **Picture:** the interviewer holding two cards for one account.

1. **Which patterns fit an ATM?** State (session), chain of responsibility (cassettes), command (transaction types), singleton-ish bank client, observer (low-cash alerts).
2. **Why plan cash before debiting?** So the customer is never charged for cash the machine cannot give.
3. **Why is greedy not enough?** With limited notes, taking the largest note can make the rest impossible; backtracking tries fewer large notes.
4. **How do you stop overdrafts with joint accounts?** Check and debit atomically under a per-account lock or a conditional database update.
5. **Where should the daily limit be enforced?** At the bank, per account, not per machine, because the user can use several ATMs.
6. **What happens if the dispenser jams after the debit?** Reverse the debit (compensation) and mark the machine out of service.
7. **How do you handle a network timeout during withdrawal?** Retry with the same transaction id; the bank applies it once (idempotency).
8. **Why retain the card after 3 wrong PINs?** To stop guessing attacks; the count lives with the account so it works across machines.
9. **How would you add deposits?** A deposit transaction, a note counter, and credit only after counting succeeds.
10. **How do you keep the ATM class small?** Separate state handling, cash planning and bank communication into collaborators.
11. **How do you test it?** One test per state transition and rule, cash-combination edge cases, and concurrency tests with forced races.
12. **Why print verdicts only for mutants here?** Thread timing can change how many tests fail; whether a mutant is killed is stable.
13. **What does `synchronized` on the ATM protect?** The session state and cassette counts of that machine.
14. **How would you support different currencies or note sets?** The dispenser is built from a list of cassettes; configuration decides them.

## 14. Scenario-based questions
> **In one line:** situations from a real ATM network.
>
> **Picture:** a customer complaint at a bank branch.

1. **"I was debited but got no cash."** Debit before dispense without compensation; add planning first and reversal on hardware failure.
2. **"Two of us withdrew at the same time and the account went negative."** Check-then-act outside a lock.
3. **"The ATM said it cannot give 600 but it had 200s."** Greedy only; add backtracking.
4. **"I withdrew 20,000 at one ATM and 20,000 at another on the same day."** Limit enforced per machine, not per account.
5. **"My card was retained after one wrong PIN."** Counter not reset after earlier successful logins.
6. **"The machine ran out of 500s every Friday."** Low-cash alerts and better refill planning.
7. **"The network dropped and I was debited twice."** No idempotent transaction id.
8. **"The ATM froze mid-session with my card inside."** Session timeout that ejects or retains the card.

## 15. Quick revision
> **In one line:** the ATM on one screen.
>
> **Picture:** a keypad, a cash drawer, and a cable to the bank.

- States: IDLE → CARD_INSERTED → AUTHENTICATED; 3 wrong PINs retain.
- Withdraw: validate → plan notes (chain + backtracking) → bank check + debit under the account lock → take notes.
- Bank enforces balance and daily limit; reverse on dispense failure.
- Practice: [Day 18 practice problems](day-18-practice-problems.md).
