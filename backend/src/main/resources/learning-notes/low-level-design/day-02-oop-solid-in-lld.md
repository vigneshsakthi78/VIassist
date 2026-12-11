# Day 2: OOP and SOLID Applied in an LLD Round

**Goal:** use the four OOP ideas and the five SOLID principles as practical tools while designing, so every class has a clear job and a change request touches as little code as possible.

**Before you start:** the theory of each principle, with small examples, is in [java-dsa Day 51: SOLID, one principle at a time](../java-dsa/day-51-solid-design-patterns.md#3-solid-one-principle-at-a-time). Today is about *applying* them in an interview design. Run today's program with `java SolidCheckoutLld.java` on JDK 21.

---

## 1. Words you need today
> **In one line:** the terms interviewers use when they talk about "clean OOP design".
>
> **Picture:** a builder's glossary pinned on the site office wall.

| Word | Meaning |
|---|---|
| encapsulation | keep data private and change it only through methods that protect the rules |
| abstraction | show *what* something does (an interface) and hide *how* it does it |
| inheritance | a class reuses and extends another class (`extends`): an "is-a" link |
| composition | a class holds other objects and uses them: a "has-a" link |
| polymorphism | one call (`pm.pay(...)`) runs different code depending on the real object |
| SRP | Single Responsibility: a class should have one reason to change |
| OCP | Open–Closed: open for extension (new classes), closed for modification (old code untouched) |
| LSP | Liskov Substitution: any subclass or implementation can stand in for its parent without surprises |
| ISP | Interface Segregation: many small interfaces beat one fat interface |
| DIP | Dependency Inversion: high-level code depends on interfaces; details plug in from outside |
| dependency injection | passing the parts an object needs into its constructor instead of creating them inside |
| value object | a small immutable object defined by its values, like `Item` or `Money` |
| test double | a fake used in tests, like `RecordingMailer`, which records emails instead of sending them |
| sealed interface | an interface that lists every allowed implementation, so a `switch` can cover all of them |

## 2. The four OOP ideas, as LLD tools
> **In one line:** encapsulation protects rules, abstraction marks change points, composition builds behaviour, polymorphism removes `if`-chains.
>
> **Picture:** a car: a locked bonnet (encapsulation), a steering wheel (abstraction), parts bolted together (composition), and any brand of tyre fits (polymorphism).

| Idea | In today's checkout | What it buys you |
|---|---|---|
| encapsulation | `Order` keeps `items` private; `add` refuses edits after payment; `items()` returns a read-only view | no caller can break the "locked after payment" rule |
| abstraction | `PaymentMethod`, `DiscountRule`, `OrderRepository`, `EmailSender` | the service is written once, against interfaces |
| composition | `CheckoutService` *has* a calculator, a repository and a mailer | parts can be swapped one at a time |
| polymorphism | `pm.pay(...)` runs `Wallet` or `Card` code | no `if (type == WALLET) ... else if (type == CARD)` |

## 3. Composition over inheritance
> **In one line:** prefer "has-a" plus an interface; use `extends` only for a true, stable "is-a".
>
> **Picture:** Lego bricks you snap together, instead of carving a new statue for every variation.

- Inheritance ties the child to the parent's insides: change the parent and children can break (the "fragile base class" problem).
- Inheritance explodes in combinations: `WalletWithCashbackAndEmi`, `CardWithCashback`... With composition, a `PaymentMethod` plus a list of `DiscountRule`s covers every mix.
- Good uses of `extends` in LLD: a template method in an abstract base class, or a true hierarchy that will not change (`Vehicle` → `Car`, `Bike` when every vehicle really behaves the same).
- In an interview, say: "I'll model the varying behaviour as an interface and inject it."

## 4. S: Single Responsibility in a design
> **In one line:** split classes by *who asks for changes*: pricing, payment, storage and messaging each change for different reasons.
>
> **Picture:** a restaurant: the chef cooks, the waiter serves, the cashier bills; nobody does all three.

Smell: an `OrderManager` that adds items, computes discounts, charges the card, writes SQL and sends emails. Five reasons to change, one class.

Fix in today's program:

| Class | Its one job | Who would ask to change it |
|---|---|---|
| `Order` | hold items and status, protect the lock rule | product team (order rules) |
| `PriceCalculator` | subtotal and discounts | marketing (offers) |
| `PaymentMethod` classes | take money | payments team |
| `OrderRepository` | store orders | platform team (database) |
| `EmailSender` | send messages | notifications team |
| `CheckoutService` | run the use case in the right order | the checkout flow owner |

## 5. O: Open–Closed with discount rules
> **In one line:** a new offer is a new class implementing `DiscountRule`; `PriceCalculator` never changes.
>
> **Picture:** a phone charger socket: new phones plug in, the wall wiring stays the same.

Smell: `if (code.equals("FLAT20")) ... else if (code.equals("TENPC")) ...` inside the calculator, edited for every campaign.

Fix: `interface DiscountRule { long apply(Order o, long current); }`, with `PercentOff` and `FlatOff` as records. A "buy 2 get 1" offer is one more record. The calculator applies the list in order, and the order is part of the requirements (flat first, then percent, gives Rs 81.00; the other way round gives Rs 79.00).

## 6. L: Liskov Substitution with payment methods
> **In one line:** every `PaymentMethod` must keep the same promise: return `Paid` or `Declined`, never surprise the caller with an exception for a normal "no".
>
> **Picture:** any brand of AA battery fits the torch; one that is AA-shaped but 12 volts breaks it.

- The contract is written in the interface's comment and in its return type: a sealed `PayResult` with two cases.
- A `Wallet` subclass that throws `IllegalStateException("no money")` compiles fine but breaks every caller that trusted the contract. That is an LSP violation, and the "wallet throws" mutant shows that tests catch it.
- Classic LSP traps to mention: `Square extends Rectangle` (setting width changes height), `ReadOnlyList extends ArrayList` (add throws), `Penguin extends Bird` with `fly()`.
- Fix pattern: change the hierarchy (separate `FlyingBird`), or make the contract honest (return a result type).

## 7. I: Interface Segregation for notifications
> **In one line:** split "fat" interfaces so no class is forced to implement methods it cannot support.
>
> **Picture:** a TV remote with five buttons you use, instead of one with sixty buttons for devices you do not own.

Smell: `interface Notifier { void email(...); void sms(...); void push(...); }`, so an email-only provider writes `sms() { throw new UnsupportedOperationException(); }`. That is also an LSP break.

Fix: `EmailSender` and `SmsSender` as separate interfaces. A provider that supports both implements both; `CheckoutService` asks only for `EmailSender`, so it cannot accidentally call SMS.

## 8. D: Dependency Inversion and injection
> **In one line:** `CheckoutService` depends on interfaces handed to its constructor, so tests and new technologies plug in without editing it.
>
> **Picture:** a lamp with a plug: it does not care which power station made the electricity.

- Smell: `new MySqlOrderRepository()` or `new SmtpMailer()` inside the service. You cannot test without a database and mail server.
- Fix: the constructor takes `PriceCalculator`, `OrderRepository` and `EmailSender`. `main` (the "composition root") chooses real or fake parts.
- Bonus: today's tests use `InMemoryOrders` and `RecordingMailer`, two test doubles, and still check real behaviour.
- Frameworks such as Spring do this wiring automatically, but the design idea is the same and works without any framework.

## 9. The full program: a SOLID checkout
> **In one line:** an order, discount rules, payment methods, a repository and a mailer, wired by a service, with a demo, 12 tests and 5 mutants.
>
> **Picture:** a shop counter where each person has one job and anyone can be replaced by a colleague.

How the mutants are built: a `Kit` class creates every part. Each mutant is a subclass of `Kit` that hands out one buggy part (a calculator without the zero clamp, a wallet that throws, and so on). The same 12 tests run against the real kit and every mutant kit.

```java
import java.util.*;                                            // List, Map, Optional, ArrayList
import java.util.function.*;                                   // Predicate

public class SolidCheckoutLld {                                // Day 2: OOP and SOLID applied to a small checkout
    enum Status { NEW, PAID, PAYMENT_FAILED }                  // the life of an order

    record Item(String name, long pricePaise, int qty) {       // value object: money in paise, never double
        Item {                                                 // compact constructor: guard the data
            if (pricePaise < 0 || qty <= 0) throw new IllegalArgumentException("bad item " + name); // no free negative items
        }
        long total() { return pricePaise * qty; }              // price of this line
    }

    static final class Order {                                 // encapsulation: fields private, rules inside
        private final String id;                               // order id
        private final String customer;                         // who to email
        private final List<Item> items = new ArrayList<>();    // hidden list
        private Status status = Status.NEW;                    // starts new
        Order(String id, String customer) { this.id = id; this.customer = customer; } // constructor
        void add(Item i) {                                     // the only way to add an item
            if (status != Status.NEW) throw new IllegalStateException("order " + id + " is locked"); // no edits after checkout
            items.add(i);                                      // keep it
        }
        List<Item> items() { return Collections.unmodifiableList(items); } // read-only view: callers cannot add behind our back
        long subtotal() { return items.stream().mapToLong(Item::total).sum(); } // before discounts
        String id() { return id; }                             // getter
        String customer() { return customer; }                 // getter
        Status status() { return status; }                     // getter
        void markPaid() { status = Status.PAID; }              // state change, package-private
        void markFailed() { status = Status.PAYMENT_FAILED; }  // state change
    }

    interface DiscountRule { long apply(Order o, long current); } // OCP: new rule = new class, calculator unchanged
    record PercentOff(int percent) implements DiscountRule {   // e.g. 10% off the running total
        public long apply(Order o, long current) { return current - current * percent / 100; } // integer paise
    }
    record FlatOff(long paise, long minSubtotal) implements DiscountRule { // e.g. Rs 20 off orders of Rs 100+
        public long apply(Order o, long current) { return o.subtotal() >= minSubtotal ? current - paise : current; } // only when eligible
    }

    static class PriceCalculator {                             // SRP: pricing only, no printing, no saving
        final List<DiscountRule> rules;                        // applied in this order
        PriceCalculator(List<DiscountRule> rules) { this.rules = List.copyOf(rules); } // defensive copy
        long total(Order o) {                                  // subtotal, then each rule on the running total
            long t = o.subtotal();                             // start
            for (DiscountRule r : rules) t = r.apply(o, t);    // one after another
            return clamp(t);                                   // never below zero
        }
        long clamp(long t) { return Math.max(0, t); }          // a refund is not a discount
    }

    sealed interface PayResult permits Paid, Declined {}       // LSP-friendly contract: a result, not an exception
    record Paid(String txn) implements PayResult {}            // success with a transaction id
    record Declined(String reason) implements PayResult {}     // a normal "no"

    interface PaymentMethod { PayResult pay(String orderId, long paise); } // every implementation must return, never throw for "no money"
    static class Wallet implements PaymentMethod {             // pays from a balance
        long balance;                                          // paise left
        int count;                                             // for transaction ids
        Wallet(long balance) { this.balance = balance; }       // starting balance
        public PayResult pay(String orderId, long paise) {     // honours the contract
            if (paise > balance) return new Declined("insufficient balance"); // a result, not a crash
            balance -= paise;                                  // take the money
            return new Paid("W" + (++count));                  // transaction id
        }
    }
    static class Card implements PaymentMethod {               // a card that always succeeds in this demo
        int count;                                             // for transaction ids
        public PayResult pay(String orderId, long paise) { return new Paid("C" + (++count)); } // approved
    }

    interface EmailSender { void email(String to, String text); } // ISP: small role interfaces
    interface SmsSender { void sms(String to, String text); }   // a class can implement just the one it supports
    static class RecordingMailer implements EmailSender {      // test double: remembers what was sent
        final List<String> sent = new ArrayList<>();           // outbox
        public void email(String to, String text) { sent.add(to + ": " + text); } // record it
    }

    interface OrderRepository { void save(Order o); Optional<Order> find(String id); } // DIP: the service sees only this
    static class InMemoryOrders implements OrderRepository {   // today's storage; a database class can replace it
        final Map<String, Order> byId = new LinkedHashMap<>(); // id -> order
        public void save(Order o) { byId.put(o.id(), o); }     // insert or update
        public Optional<Order> find(String id) { return Optional.ofNullable(byId.get(id)); } // lookup
    }

    static class CheckoutService {                             // high-level policy: depends on abstractions only
        final PriceCalculator calc;                            // pricing
        final OrderRepository repo;                            // storage
        final EmailSender mailer;                              // notification
        CheckoutService(PriceCalculator calc, OrderRepository repo, EmailSender mailer) { // constructor injection
            this.calc = calc; this.repo = repo; this.mailer = mailer; // keep them
        }
        PayResult checkout(Order o, PaymentMethod pm) {        // the use case
            checkAllowed(o);                                   // rules first
            long total = calc.total(o);                        // price it
            PayResult r = pm.pay(o.id(), total);               // any PaymentMethod works (LSP)
            switch (r) {                                       // exhaustive over the sealed interface
                case Paid p -> { o.markPaid(); mailer.email(o.customer(), "paid " + rupees(total) + " txn " + p.txn()); } // success path
                case Declined d -> o.markFailed();             // can be retried with another method
            }
            repo.save(o);                                      // save the outcome either way
            return r;                                          // tell the caller
        }
        void checkAllowed(Order o) {                           // guard rules
            if (o.status() == Status.PAID) throw new IllegalStateException("already paid"); // no double charge
            if (o.items().isEmpty()) throw new IllegalArgumentException("empty order"); // nothing to pay for
        }
    }

    static String rupees(long paise) { return String.format("Rs %d.%02d", paise / 100, paise % 100); } // 8100 -> Rs 81.00

    // ---------- a kit builds the objects; mutants are kits that build one buggy part ----------
    static class Kit {                                         // the real parts
        PriceCalculator calc(List<DiscountRule> rules) { return new PriceCalculator(rules); } // real pricing
        CheckoutService service(PriceCalculator c, OrderRepository r, EmailSender m) { return new CheckoutService(c, r, m); } // real service
        PaymentMethod wallet(long balance) { return new Wallet(balance); } // real wallet
    }
    static class NoClampKit extends Kit {                      // bug: totals can go negative
        @Override PriceCalculator calc(List<DiscountRule> rules) { return new PriceCalculator(rules) { @Override long clamp(long t) { return t; } }; } // forgot Math.max
    }
    static class RulesOnSubtotalKit extends Kit {              // bug: every rule works on the subtotal, order ignored
        @Override PriceCalculator calc(List<DiscountRule> rules) { // independent cuts added up
            return new PriceCalculator(rules) {                // anonymous subclass
                @Override long total(Order o) {                // the buggy version
                    long cut = 0;                              // sum of cuts
                    for (DiscountRule r : this.rules) cut += o.subtotal() - r.apply(o, o.subtotal()); // each on the subtotal
                    return clamp(o.subtotal() - cut);          // subtract all at once
                }
            };
        }
    }
    static class EmailOnDeclineKit extends Kit {               // bug: tells the customer "paid" even when declined
        @Override CheckoutService service(PriceCalculator c, OrderRepository r, EmailSender m) { // buggy service
            return new CheckoutService(c, r, m) {              // anonymous subclass
                @Override PayResult checkout(Order o, PaymentMethod pm) { PayResult x = super.checkout(o, pm); if (x instanceof Declined) m.email(o.customer(), "paid"); return x; } // extra email
            };
        }
    }
    static class NoPaidCheckKit extends Kit {                  // bug: a paid order can be charged again
        @Override CheckoutService service(PriceCalculator c, OrderRepository r, EmailSender m) { // buggy service
            return new CheckoutService(c, r, m) { @Override void checkAllowed(Order o) { } }; // guards removed
        }
    }
    static class ThrowingWalletKit extends Kit {               // bug: an LSP break, the wallet throws instead of declining
        @Override PaymentMethod wallet(long balance) {         // buggy wallet
            return new Wallet(balance) { @Override public PayResult pay(String id, long p) { if (p > balance) throw new IllegalStateException("no money"); return super.pay(id, p); } }; // surprise exception
        }
    }

    // ---------- test driver ----------
    static Order sample(String id) {                           // Rs 110 order used by most tests
        Order o = new Order(id, "asha@example.com");           // new order
        o.add(new Item("notebook", 4500, 2));                  // Rs 90
        o.add(new Item("pen", 2000, 1));                       // Rs 20
        return o;                                              // subtotal 11000 paise
    }
    static final List<DiscountRule> RULES = List.of(new FlatOff(2000, 10000), new PercentOff(10)); // Rs 20 off Rs 100+, then 10%
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule in the requirements
        TESTS.put("subtotal is price x qty summed", k -> sample("t").subtotal() == 11000); // 2*4500 + 2000
        TESTS.put("rules apply in order to the running total", k -> k.calc(RULES).total(sample("t")) == 8100); // 11000 -> 9000 -> 8100
        TESTS.put("total never below zero", k -> k.calc(List.of(new FlatOff(99999, 0))).total(sample("t")) == 0); // huge coupon
        TESTS.put("declined: status failed, no email", k -> { var m = new RecordingMailer(); var s = k.service(k.calc(RULES), new InMemoryOrders(), m); var o = sample("t"); return s.checkout(o, k.wallet(100)) instanceof Declined && o.status() == Status.PAYMENT_FAILED && m.sent.isEmpty(); }); // short wallet
        TESTS.put("paid: exactly one email with the total", k -> { var m = new RecordingMailer(); var s = k.service(k.calc(RULES), new InMemoryOrders(), m); s.checkout(sample("t"), new Card()); return m.sent.size() == 1 && m.sent.get(0).contains("Rs 81.00"); }); // success
        TESTS.put("paid order cannot be charged twice", k -> { var s = k.service(k.calc(RULES), new InMemoryOrders(), new RecordingMailer()); var o = sample("t"); s.checkout(o, new Card()); try { s.checkout(o, new Card()); return false; } catch (IllegalStateException e) { return true; } }); // guard
        TESTS.put("order is locked after payment", k -> { var s = k.service(k.calc(RULES), new InMemoryOrders(), new RecordingMailer()); var o = sample("t"); s.checkout(o, new Card()); try { o.add(new Item("x", 1, 1)); return false; } catch (IllegalStateException e) { return true; } }); // encapsulated rule
        TESTS.put("items view is read-only", k -> { try { sample("t").items().add(new Item("x", 1, 1)); return false; } catch (UnsupportedOperationException e) { return true; } }); // no back door
        TESTS.put("declined order can be retried with a card", k -> { var s = k.service(k.calc(RULES), new InMemoryOrders(), new RecordingMailer()); var o = sample("t"); s.checkout(o, k.wallet(0)); return s.checkout(o, new Card()) instanceof Paid && o.status() == Status.PAID; }); // retry
        TESTS.put("outcome is saved either way", k -> { var repo = new InMemoryOrders(); var s = k.service(k.calc(RULES), repo, new RecordingMailer()); s.checkout(sample("a"), k.wallet(0)); s.checkout(sample("b"), new Card()); return repo.find("a").get().status() == Status.PAYMENT_FAILED && repo.find("b").get().status() == Status.PAID; }); // repository
        TESTS.put("item with qty 0 is rejected", k -> { try { new Item("x", 100, 0); return false; } catch (IllegalArgumentException e) { return true; } }); // value object guard
        TESTS.put("LSP: every PaymentMethod answers a too-big amount", k -> { for (PaymentMethod pm : List.of(k.wallet(10), new Card())) { try { pm.pay("t", 1_000_000); } catch (RuntimeException e) { return false; } } return true; }); // substitutable
    }
    static int failures(Kit kit, boolean print) {              // runs all tests on one kit
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each test
            boolean ok;                                        // this result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        System.out.println("demo:");                           // the story
        Kit kit = new Kit();                                   // real parts
        var mailer = new RecordingMailer();                    // fake email
        var repo = new InMemoryOrders();                       // fake database
        var service = kit.service(kit.calc(RULES), repo, mailer); // wire it up (DIP: we choose the parts here)
        Order o = sample("o1");                                // Rs 110 order
        System.out.println("  subtotal " + rupees(o.subtotal()) + ", total " + rupees(kit.calc(RULES).total(o))); // pricing
        System.out.println("  wallet(Rs 50): " + service.checkout(o, kit.wallet(5000)) + ", status " + o.status()); // declined
        System.out.println("  card:          " + service.checkout(o, new Card()) + ", status " + o.status()); // paid
        System.out.println("  emails: " + mailer.sent);        // what the customer got
        System.out.println("tests on the real design:");       // checks
        int bad = failures(kit, true);                         // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("no clamp at zero", new NoClampKit());     // bug 1
        mutants.put("rules on subtotal, order ignored", new RulesOnSubtotalKit()); // bug 2
        mutants.put("email even when declined", new EmailOnDeclineKit()); // bug 3
        mutants.put("paid order charged again", new NoPaidCheckKit()); // bug 4
        mutants.put("wallet throws (LSP break)", new ThrowingWalletKit()); // bug 5
        for (var m : mutants.entrySet()) {                     // each mutant
            int f = failures(m.getValue(), false);             // how many tests fail
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  subtotal Rs 110.00, total Rs 81.00
  wallet(Rs 50): Declined[reason=insufficient balance], status PAYMENT_FAILED
  card:          Paid[txn=C1], status PAID
  emails: [asha@example.com: paid Rs 81.00 txn C1]
tests on the real design:
  pass  subtotal is price x qty summed
  pass  rules apply in order to the running total
  pass  total never below zero
  pass  declined: status failed, no email
  pass  paid: exactly one email with the total
  pass  paid order cannot be charged twice
  pass  order is locked after payment
  pass  items view is read-only
  pass  declined order can be retried with a card
  pass  outcome is saved either way
  pass  item with qty 0 is rejected
  pass  LSP: every PaymentMethod answers a too-big amount
  12/12 passed
mutants (each must be killed by at least one test):
  no clamp at zero: killed by 1 test(s)
  rules on subtotal, order ignored: killed by 2 test(s)
  email even when declined: killed by 1 test(s)
  paid order charged again: killed by 1 test(s)
  wallet throws (LSP break): killed by 4 test(s)
```

## 10. Dry run of the demo
> **In one line:** trace the Rs 110 order through pricing, a declined wallet, and a successful card.
>
> **Picture:** following one parcel through a sorting office.

| Step | Value | Why |
|---|---|---|
| subtotal | 2 × 4500 + 1 × 2000 = 11000 paise | `Item.total()` summed |
| `FlatOff(2000, 10000)` | 11000 − 2000 = 9000 | subtotal 11000 ≥ 10000, so eligible |
| `PercentOff(10)` | 9000 − 900 = 8100 | 10% of the running total |
| clamp | 8100 | already ≥ 0 |
| wallet with 5000 | `Declined`, status `PAYMENT_FAILED`, saved, no email | 8100 > 5000 |
| card | `Paid[txn=C1]`, status `PAID`, saved, one email | status was not `PAID`, so retry allowed |

## 11. Spotting SOLID problems in an interview design
> **In one line:** five quick questions to ask about any class you just drew.
>
> **Picture:** a doctor's quick check: pulse, temperature, blood pressure.

| Question | If the answer is "no", the fix |
|---|---|
| Can I describe the class's job without the word "and"? | split it (SRP) |
| Can I add the next likely variant without editing this class? | add an interface and a new implementation (OCP) |
| Could every implementation replace every other without callers noticing? | fix the hierarchy or the contract (LSP) |
| Does every implementer use every method of its interface? | split the interface (ISP) |
| Can I test this class without a database, network or clock? | inject the dependency (DIP) |

## 12. Extensions: likely follow-ups on the checkout
> **In one line:** each follow-up should be "add a class", not "edit the service"; that is the SOLID test in practice.
>
> **Picture:** new plug-in cards sliding into an existing slot.

| Follow-up | What you add | What stays unchanged | Principle |
|---|---|---|---|
| "Buy 2 get 1 free" | `BuyXGetY implements DiscountRule` | `PriceCalculator`, `CheckoutService` | O (open–closed) |
| UPI payments | `Upi implements PaymentMethod` returning `Paid` or `Declined` | the service, other methods | L (Liskov), D |
| SMS receipts too | a class implementing `SmsSender`; the service gets an optional `SmsSender` | `EmailSender` users | I (interface segregation) |
| Save orders in a database | `JdbcOrders implements OrderRepository` | `CheckoutService` | D (dependency inversion) |
| Taxes by state | a `TaxPolicy` interface applied after discounts | discount rules | S (single responsibility) |
| Refunds | `PaymentMethod.refund(txn, paise)` with a `Refunded`/`RefundFailed` result | `pay` | L: refunds also return results, never throw for "no" |
| Coupon stacking limits | a `DiscountPolicy` that picks which rules apply and in what order | each rule | S, O |

**How to answer:** name the interface the change plugs into, write the new class's signature, and say which existing classes need no edits. If the answer is "edit the service", the design probably mixes two jobs.

## 13. The concurrency angle: SOLID parts under many threads
> **In one line:** small, injected parts make concurrency easier: keep value objects immutable and put shared state behind one interface you can make thread-safe.
>
> **Picture:** many checkout counters sharing one ledger book.

- **Immutable values are free:** `Item` and the discount rules are records with no setters, so any number of threads can share them.
- **Shared mutable state lives in few places:** the `Wallet` balance and the `OrderRepository`. Make those safe and the rest follows.
- **Wallet:** `pay` reads the balance, checks it and subtracts; two payments at once can both pass the check and overdraw. Use a lock or an `AtomicLong` with `compareAndSet` in a loop.
- **Pay once:** the "is this order already paid?" check and the status change must be one atomic step, or a double-click charges twice. Lock per order, or a conditional update (`UPDATE ... WHERE status = 'NEW'`).
- **Repository:** `InMemoryOrders` should use a `ConcurrentHashMap`; the database version gets this from transactions.
- **DIP helps testing races:** because the service only sees interfaces, a test can inject a slow `PaymentMethod` that pauses mid-payment to force the race.

## 14. Common mistakes
> **In one line:** ways candidates "do SOLID" and still lose marks.
>
> **Picture:** wearing a suit with the price tag still on.

- **Interfaces for everything:** one interface per class with one implementation forever adds noise. Add an interface where change is likely or where you need a fake.
- **Inheritance for code reuse only:** `class Wallet extends Order` to reuse a field. Use composition.
- **`double` for money:** `0.1 + 0.2 != 0.3`. Use `long` paise or `BigDecimal`.
- **Getters that leak:** returning the real `List` lets callers bypass rules. Return `List.copyOf` or an unmodifiable view.
- **Exceptions as normal flow** in an interface contract, which breaks substitution.
- **`instanceof` chains** on your own types instead of polymorphism (pattern matching over a *sealed* result type is fine and exhaustive).
- **Creating dependencies with `new` inside services**, which makes testing impossible.

## 15. Every-corner checklist
> **In one line:** tick these before calling a design clean.
>
> **Picture:** a cleaning checklist on the back of a hotel room door.

- [ ] Each class has one reason to change.
- [ ] Varying behaviour is behind an interface (strategy) and injected.
- [ ] Contracts are written down: return types, errors, what "no" looks like.
- [ ] No implementation throws where the contract promises a result.
- [ ] Interfaces are small and role-based.
- [ ] Data is private; collections are returned read-only; value objects are immutable.
- [ ] Money is integer minor units or `BigDecimal`.
- [ ] The service can be tested with fakes.
- [ ] State changes (NEW → PAID) happen in one place and are guarded.
- [ ] Order of rules (discounts) is defined and tested.

## 16. Interview questions with answers
> **In one line:** the SOLID and OOP questions asked in LLD rounds.
>
> **Picture:** a quiz card deck.

1. **Explain SRP with a real example.** An `OrderManager` that prices, charges, saves and emails has four reasons to change; split it into a calculator, payment methods, a repository and a mailer, coordinated by a thin service.
2. **How does OCP show up in code?** As an interface with several implementations chosen at run time; adding a feature adds a class instead of editing an `if`-chain.
3. **Give an LSP violation that compiles.** A wallet subclass that throws on low balance when the interface promises a `Declined` result; or `Square extends Rectangle`.
4. **What is ISP and why does it matter?** Clients should not depend on methods they do not use; fat interfaces force fake implementations that throw.
5. **DIP vs dependency injection?** DIP is the principle (depend on abstractions); injection is the technique (pass the dependency in).
6. **Composition or inheritance for payment methods with cashback?** Composition: a `PaymentMethod` plus a `DiscountRule` (or a decorator), not a subclass per combination.
7. **Why make `Item` a record?** It is immutable data with value equality; its compact constructor validates once.
8. **How do you stop callers adding items after payment?** Keep the list private, expose a read-only view, and check status inside `add`.
9. **Why use a sealed interface for the payment result?** The compiler checks that the `switch` handles every case, and the type documents that "declined" is normal.
10. **Where do you create the concrete objects?** In one place, the composition root (`main`, a factory, or a DI container).
11. **How do you test a service that sends emails?** Inject a recording fake and assert on what it recorded.
12. **When is an interface overkill?** When there is one implementation, no fake needed for tests, and no change expected.
13. **What does "closed for modification" really mean?** Existing, tested code does not need edits for the new feature; it does not mean the code can never change.
14. **What is a fragile base class?** A parent whose internal change breaks subclasses that depended on its behaviour.
15. **How does SOLID relate to design patterns?** Patterns are ready-made applications of SOLID: strategy (OCP, DIP), adapter (ISP), decorator (OCP, SRP).

## 17. Scenario-based questions
> **In one line:** change requests that test whether your design really is SOLID.
>
> **Picture:** a stress test on a bridge.

1. **"Add UPI as a payment method."** A new `Upi implements PaymentMethod` returning `Paid` or `Declined`; no other class changes.
2. **"Marketing wants 'buy 2 notebooks, get Rs 10 off'."** A new `DiscountRule` record that counts notebooks in `o.items()`; add it to the list in the composition root.
3. **"Send an SMS too."** Inject an `SmsSender` into the service (or a composite notifier); `EmailSender` stays as it is.
4. **"Move orders to PostgreSQL."** A new `JdbcOrderRepository implements OrderRepository`; the service and tests are untouched.
5. **"A gift card can pay part of the amount."** Change the contract honestly: a `PartiallyPaid(remaining)` case in the sealed result, and the compiler shows every `switch` that must handle it.
6. **A colleague writes `class AdminOrder extends Order` to skip the lock check.** Reject it: it breaks LSP and the invariant; add an explicit, audited "amend order" use case instead.
7. **The interviewer asks why `PriceCalculator` is not an interface.** There is one pricing algorithm; the variation lives in the rules. Make it an interface only when a second algorithm appears.
8. **Discount totals are sometimes negative in production.** Add the clamp and the test "total never below zero", which kills the matching mutant.

## 18. Practice tasks
> **In one line:** apply each principle once more.
>
> **Picture:** five push-ups, one for each letter.

1. Add a `BuyXGetYFree` discount rule and a test for it, without editing `PriceCalculator`.
2. Write an email-and-SMS provider class that implements both small interfaces.
3. Write a mutant that saves the order *before* paying and only on success; check whether a test kills it, and add one if not.
4. Redraw the program as a mermaid class diagram (Day 4 explains the arrows).

## 19. Quick revision
> **In one line:** SOLID for LLD on one screen.
>
> **Picture:** a five-line poem you can recite.

- **S:** split by who asks for changes. **O:** new behaviour = new class. **L:** keep the contract; return results, do not surprise. **I:** small role interfaces. **D:** depend on interfaces, inject parts.
- Composition over inheritance; records for value objects; money in paise.
- Prove it with fakes, tests per rule, and mutants.
- Theory refresher: [java-dsa Day 51](../java-dsa/day-51-solid-design-patterns.md).
