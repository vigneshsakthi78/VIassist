# Day 3: Design Patterns for LLD Rounds (and When to Use Each)

**Goal:** know the nine patterns that appear again and again in machine-coding rounds (strategy, factory, builder, singleton, observer, state, decorator, chain of responsibility, command), *which problem each one solves*, when **not** to use it, and how to code each in a few lines of Java 21.

**Background:** the textbook versions are in [java-dsa Day 51](../java-dsa/day-51-solid-design-patterns.md). Today every pattern lives inside one small coffee-shop program, `CoffeeShopPatterns.java`, with a test and a mutant for each.

---

## 1. Words you need today
> **In one line:** the pattern vocabulary in plain words.
>
> **Picture:** a recipe book index: each recipe name tells you what dish you get.

| Word | Meaning |
|---|---|
| design pattern | a named, proven shape of classes that solves a recurring design problem |
| creational pattern | about creating objects: factory, builder, singleton |
| structural pattern | about wrapping or combining objects: decorator (also adapter, composite) |
| behavioural pattern | about who does what and when: strategy, observer, state, chain of responsibility, command |
| fluent API | methods that return `this`, so calls chain: `builder.customer("ravi").add(tea).build()` |
| subscriber / listener | an object that asks to be told when something happens |
| handler | one link in a chain of responsibility; it handles a request or passes it on |
| undo stack | a stack of done commands; undo pops the top one and reverses it |
| transition | moving from one state to another, like PLACED → PREPARING |
| over-engineering | using patterns where a simple `if` or method would do |

## 2. Choosing a pattern from the problem statement
> **In one line:** listen for the trigger words; each one points to a pattern.
>
> **Picture:** a doctor matching symptoms to a medicine.

| Trigger in the requirements | Pattern | Coffee-shop example |
|---|---|---|
| "different ways to do X", "rule may change" | strategy | normal vs happy-hour pricing |
| "create the right kind of object from input" | factory | `beverage("tea")` |
| "many optional fields", "must be valid when created" | builder | `Order.Builder` |
| "exactly one shared instance" | singleton | `Ids.INSTANCE` |
| "notify others when something changes" | observer | kitchen display hears order changes |
| "behaviour depends on the current status", "allowed actions change" | state | cancel only while PLACED |
| "add features on top in any combination" | decorator | milk, extra shot |
| "pass a request up a line until someone handles it" | chain of responsibility | refund approvals |
| "undo, redo, queue, log actions" | command | till actions with undo |

## 3. Strategy
> **In one line:** put each interchangeable algorithm behind one interface and pick one at run time.
>
> **Picture:** choosing a route on a map app: fastest, shortest or no tolls, same destination.

- **Code:** `interface Pricing { long price(long base); }` with `NORMAL` and `HAPPY_HOUR` as lambdas; `kit.pricing(hour)` picks one with the half-open window `[16, 18)`.
- **Use when:** several algorithms for one job (pricing, parking-spot choice, elevator scheduling, rate-limit algorithm, payment).
- **Do not use when:** there is one algorithm and no sign of a second.
- **LLD problems:** parking lot (spot assignment), elevator (scheduling), Splitwise (equal/exact/percent split), rate limiter (token bucket vs sliding window).

## 4. Factory
> **In one line:** one method decides which class to create, so callers depend on the interface, not on concrete classes.
>
> **Picture:** a vending slot: press "B3" and the machine decides which item drops.

- **Code:** `beverage(String name)` uses a `switch` expression; unknown names throw.
- **Use when:** the concrete type depends on input or configuration (vehicle type, piece type in chess, payment type).
- **Variants:** simple static factory (today), factory method (subclasses decide), abstract factory (families of related objects).
- **Do not use when:** callers always know the exact class and there is only one.

## 5. Builder
> **In one line:** build a complex object step by step and validate everything once in `build()`.
>
> **Picture:** ordering a sandwich: pick bread, filling and sauce, then the cashier checks and hands over a finished sandwich.

- **Code:** `Order.Builder` with fluent setters; `build()` calls `validate()` and only then creates the order. An `Order` is never half-made.
- **Use when:** four or more fields, several optional, or rules across fields (an order needs a customer and at least one drink).
- **Java 21 note:** for small immutable data with all fields required, a record with a compact constructor is enough.
- **LLD problems:** order and booking objects, HTTP-request-like config, logger configuration.

## 6. Singleton
> **In one line:** exactly one instance for the whole program; in Java, an `enum` with one constant is the safest way.
>
> **Picture:** the one school bell that everybody hears.

- **Code:** `enum Ids { INSTANCE; ... }` with an `AtomicInteger`, so ids are unique even with many threads.
- **Use when:** truly global, stateless or carefully thread-safe things: id generator, configuration, a logger registry.
- **Dangers:** hidden global state makes tests depend on each other; prefer injecting one shared instance (DIP) and keep singletons rare.
- **Five ways and their traps** (eager, lazy, double-checked, holder, enum) are covered in java-dsa Day 51 section 4.

## 7. Observer
> **In one line:** a subject keeps a list of listeners and calls each one when something changes.
>
> **Picture:** a YouTube subscription: the channel uploads, every subscriber gets a notification.

- **Code:** `Order.subscribe`, `unsubscribe`, and `move()`, which loops over a **copy** of the listener list, so a listener may unsubscribe during the loop without a `ConcurrentModificationException`.
- **Use when:** one change must trigger several independent reactions (kitchen display, customer SMS, analytics).
- **Watch out for:** memory leaks (forgotten unsubscribe), slow listeners blocking the subject (use a queue or executor), and order of notification (do not rely on it).
- **LLD problems:** pub-sub queue, stock price alerts, elevator displays, auction bids.

## 8. State
> **In one line:** each state is an object that knows which moves are allowed, so the order never has a big `switch` on its status.
>
> **Picture:** a traffic light: what happens on "next" depends on the colour it shows now.

- **Code:** `OrderState` with default methods that throw; `Placed` allows `next` and `cancel`, `Preparing` only `next`, and so on. `Order.advance()` simply asks the current state.
- **Use when:** many states, actions allowed or forbidden per state, and the rules will grow (vending machine, ATM, order lifecycle, elevator door).
- **Simpler alternative:** an `enum` plus a transition table `Map<Status, Set<Status>>` when states have no behaviour of their own.
- **Invariant:** a forbidden move throws and leaves the state unchanged (tested in "no cancel while preparing").

## 9. Decorator
> **In one line:** wrap an object in another object of the same interface that adds one feature, and stack wrappers in any order.
>
> **Picture:** Russian dolls, each one adding a layer around the last.

```mermaid
classDiagram
    class Beverage {
        <<interface>>
        +desc() String
        +cost() long
    }
    class Espresso
    class AddOn {
        <<abstract>>
        #Beverage inner
    }
    class Milk
    class Shot
    Beverage <|.. Espresso
    Beverage <|.. AddOn
    AddOn <|-- Milk
    AddOn <|-- Shot
    AddOn o-- Beverage : wraps
```

- **Code:** `new Shot(new Milk(new Espresso()))` costs 10000 + 2000 + 3000 = 15000 paise; each wrapper calls `inner` and adds its part.
- **Use when:** optional features combine freely (add-ons, logging around a service, retry around a client, compression around a stream). Without it you would need a subclass per combination.
- **Real Java example:** `new BufferedReader(new InputStreamReader(System.in))`.

## 10. Chain of responsibility
> **In one line:** a request travels along a line of handlers; each one handles it or passes it to the next.
>
> **Picture:** a complaint going from the shop assistant to the manager to the owner.

- **Code:** `Approver` with a `limit` and a `next`; `approve` returns its name when the amount fits, otherwise passes it on; the end of the chain says `"rejected"`.
- **Use when:** several possible handlers in a fixed order (approval levels, ATM note dispensing 2000 → 500 → 100, logger levels, request filters/middleware).
- **Watch out for:** a request that nobody handles (always define the end), and a link that "swallows" requests it should pass on (the mutant).

## 11. Command
> **In one line:** turn an action into an object with `execute` and `undo`, so actions can be stored, queued, logged and reversed.
>
> **Picture:** a to-do list where each note says how to do the job and how to take it back.

- **Code:** `record AddLine(cart, b)` with `execute` and `undo`; `Pos` pushes executed commands on a stack and `undo()` pops and reverses the newest one, doing nothing on an empty stack.
- **Use when:** undo/redo (text editor, chess move takeback), job queues, macro recording, remote controls, transaction logs.
- **Redo:** keep a second stack; push undone commands there and clear it on any new command.

## 12. The full program: nine patterns in one coffee shop
> **In one line:** a demo that touches every pattern, 14 tests, and 7 mutants (one per behavioural rule) built by a `Kit` subclass.
>
> **Picture:** a small model town where every kind of building appears once.

```java
import java.util.*;                                            // List, Map, Deque, ArrayList
import java.util.concurrent.atomic.AtomicInteger;              // thread-safe counter for the singleton
import java.util.function.*;                                   // Predicate

public class CoffeeShopPatterns {                              // Day 3: nine LLD patterns in one small coffee shop
    // ---------- decorator: add-ons wrap a drink ----------
    interface Beverage { String desc(); long cost(); }         // every drink, plain or decorated; cost in paise
    record Espresso() implements Beverage {                    // a base drink
        public String desc() { return "espresso"; }            // name
        public long cost() { return 10000; }                   // Rs 100
    }
    record Tea() implements Beverage {                         // another base drink
        public String desc() { return "tea"; }                 // name
        public long cost() { return 6000; }                    // Rs 60
    }
    static abstract class AddOn implements Beverage {          // decorator base: is a Beverage and has a Beverage
        final Beverage inner;                                  // the wrapped drink
        AddOn(Beverage inner) { this.inner = inner; }          // wrap it
    }
    static class Milk extends AddOn {                          // + Rs 20
        Milk(Beverage b) { super(b); }                         // wrap
        public String desc() { return inner.desc() + " + milk"; } // add to the description
        public long cost() { return inner.cost() + 2000; }     // add to the cost
    }
    static class Shot extends AddOn {                          // + Rs 30
        Shot(Beverage b) { super(b); }                         // wrap
        public String desc() { return inner.desc() + " + shot"; } // add to the description
        public long cost() { return inner.cost() + 3000; }     // add to the cost
    }

    // ---------- factory: create a drink from its name ----------
    static Beverage beverage(String name) {                    // callers never write new Espresso()
        return switch (name) {                                 // one place knows the classes
            case "espresso" -> new Espresso();                 // base 1
            case "tea" -> new Tea();                           // base 2
            default -> throw new IllegalArgumentException("unknown drink " + name); // fail loudly
        };
    }

    // ---------- strategy: how to price ----------
    interface Pricing { long price(long base); }               // interchangeable pricing rules
    static final Pricing NORMAL = base -> base;                // full price
    static final Pricing HAPPY_HOUR = base -> base * 80 / 100; // 20% off

    // ---------- singleton: one id generator for the whole app ----------
    enum Ids {                                                 // enum singleton: one instance, safe with threads and serialization
        INSTANCE;                                              // the only instance
        private final AtomicInteger next = new AtomicInteger(1); // next number
        String next() { return "O" + next.getAndIncrement(); } // O1, O2, ...
    }

    // ---------- state: each order state is an object that knows its moves ----------
    interface OrderState {                                     // one class per state
        String name();                                         // for printing
        default OrderState next() { throw new IllegalStateException("cannot advance from " + name()); } // default: not allowed
        default OrderState cancel() { throw new IllegalStateException("cannot cancel when " + name()); } // default: not allowed
    }
    static class Placed implements OrderState {                // just ordered
        public String name() { return "PLACED"; }              // name
        public OrderState next() { return new Preparing(); }   // barista starts
        public OrderState cancel() { return new Cancelled(); } // free cancel
    }
    static class Preparing implements OrderState {             // being made: no cancel
        public String name() { return "PREPARING"; }           // name
        public OrderState next() { return new Ready(); }       // done
    }
    static class Ready implements OrderState {                 // on the counter
        public String name() { return "READY"; }               // name
        public OrderState next() { return new Delivered(); }   // handed over
    }
    static class Delivered implements OrderState { public String name() { return "DELIVERED"; } } // final state
    static class Cancelled implements OrderState { public String name() { return "CANCELLED"; } } // final state

    // ---------- observer: listeners hear about state changes ----------
    interface OrderListener { void changed(Order o, String from, String to); } // subscriber callback

    // ---------- builder: readable, validated construction ----------
    static class Order {                                       // the order, built only by its Builder
        final String id;                                       // from the singleton
        final String customer;                                 // who ordered
        final List<Beverage> items;                            // immutable copy
        final boolean takeaway;                                // optional flag
        private OrderState state;                              // current state object
        private final List<OrderListener> listeners = new ArrayList<>(); // subscribers
        Order(Builder b) {                                     // copy from the builder
            id = Ids.INSTANCE.next(); customer = b.customer; items = List.copyOf(b.items); takeaway = b.takeaway; state = b.start; // fields
        }
        String state() { return state.name(); }                // current state name
        void subscribe(OrderListener l) { listeners.add(l); }  // add a subscriber
        void unsubscribe(OrderListener l) { listeners.remove(l); } // remove a subscriber
        void advance() { move(state.next()); }                 // the state object decides
        void cancel() { move(state.cancel()); }                // the state object decides
        private void move(OrderState to) {                     // change state, then notify
            String from = state.name();                        // old name
            state = to;                                        // switch
            for (OrderListener l : List.copyOf(listeners)) l.changed(this, from, to.name()); // copy: a listener may unsubscribe while we loop
        }
        long total(Pricing p) { return p.price(items.stream().mapToLong(Beverage::cost).sum()); } // strategy applied to the sum
        static class Builder {                                 // the builder
            String customer;                                   // required
            final List<Beverage> items = new ArrayList<>();    // at least one
            boolean takeaway;                                  // optional, default false
            OrderState start = new Placed();                   // first state
            Builder customer(String c) { customer = c; return this; } // fluent setter
            Builder add(Beverage b) { items.add(b); return this; } // fluent add
            Builder takeaway(boolean t) { takeaway = t; return this; } // fluent setter
            Builder startIn(OrderState s) { start = s; return this; } // used by the kit
            void validate() {                                  // rules checked once, at build time
                if (customer == null || customer.isBlank()) throw new IllegalArgumentException("customer required"); // required field
                if (items.isEmpty()) throw new IllegalArgumentException("order needs at least one drink"); // required content
            }
            Order build() { validate(); return new Order(this); } // never returns a half-made order
        }
    }

    // ---------- chain of responsibility: refund approvals ----------
    static class Approver {                                    // one link in the chain
        final String name;                                     // who
        final long limit;                                      // max paise this person may approve
        Approver next;                                         // who to pass to
        Approver(String name, long limit) { this.name = name; this.limit = limit; } // constructor
        Approver then(Approver n) { next = n; return n; }      // link and return the new tail
        String approve(long paise) {                           // handle or pass on
            if (paise <= limit) return name;                   // I can handle it
            return next == null ? "rejected" : next.approve(paise); // pass it up, or nobody can
        }
    }

    // ---------- command: actions as objects, with undo ----------
    interface Command { void execute(); void undo(); }         // an action you can store and reverse
    record AddLine(List<Beverage> cart, Beverage b) implements Command { // add one drink to a cart
        public void execute() { cart.add(b); }                 // do
        public void undo() { cart.remove(cart.lastIndexOf(b)); } // undo: remove that drink's last copy
    }
    static class Pos {                                         // the till: runs commands and remembers them
        final Deque<Command> history = new ArrayDeque<>();     // most recent on top
        void run(Command c) { c.execute(); history.push(c); }  // do and remember
        void undo() { if (!history.isEmpty()) history.pop().undo(); } // safe on empty
    }

    // ---------- kit: builds each part; a mutant kit builds one buggy part ----------
    static class Kit {                                         // the real parts
        Beverage milk(Beverage b) { return new Milk(b); }      // decorator
        Pricing pricing(int hour) { return hour >= 16 && hour < 18 ? HAPPY_HOUR : NORMAL; } // strategy chosen by time, [16, 18)
        OrderState start() { return new Placed(); }            // state
        Order.Builder builder() { return new Order.Builder().startIn(start()); } // builder
        Approver chain() {                                     // barista -> manager -> owner
            Approver head = new Approver("barista", 20000);    // up to Rs 200
            head.then(new Approver("manager", 100000)).then(new Approver("owner", 500000)); // Rs 1000, Rs 5000
            return head;                                       // first link
        }
        Pos pos() { return new Pos(); }                        // command runner
    }
    static class MilkForgetsDrink extends Kit {                // bug: add-on cost ignores the wrapped drink
        @Override Beverage milk(Beverage b) { return new Milk(b) { @Override public long cost() { return 2000; } }; } // only the milk
    }
    static class HappyHourTill18 extends Kit {                 // bug: boundary, 18:00 still discounted
        @Override Pricing pricing(int hour) { return hour >= 16 && hour <= 18 ? HAPPY_HOUR : NORMAL; } // <= instead of <
    }
    static class CancelWhilePreparing extends Kit {            // bug: preparing orders can be cancelled
        @Override OrderState start() { return new Placed() { @Override public OrderState next() { return new Preparing() { @Override public OrderState cancel() { return new Cancelled(); } }; } }; } // lenient state
    }
    static class UnsubscribeIgnored extends Kit {              // bug: unsubscribe does nothing
        @Override Order.Builder builder() { return new Order.Builder() { @Override Order build() { validate(); return new Order(this) { @Override void unsubscribe(OrderListener l) { } }; } }; } // leak
    }
    static class BuilderSkipsChecks extends Kit {              // bug: empty orders get built
        @Override Order.Builder builder() { return new Order.Builder() { @Override void validate() { } }; } // no rules
    }
    static class ManagerApprovesAll extends Kit {              // bug: a link handles requests above its limit
        @Override Approver chain() {                           // same chain, buggy middle link
            Approver head = new Approver("barista", 20000);    // fine
            head.then(new Approver("manager", 100000) { @Override String approve(long p) { return name; } }).then(new Approver("owner", 500000)); // never passes on
            return head;                                       // first link
        }
    }
    static class UndoForgets extends Kit {                     // bug: undo drops the command without reversing it
        @Override Pos pos() { return new Pos() { @Override void undo() { history.poll(); } }; } // nothing undone
    }

    // ---------- test driver ----------
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static {                                                   // one or two tests per pattern
        TESTS.put("factory makes drinks, rejects unknown", k -> beverage("espresso").cost() == 10000 && throwsIt(() -> beverage("soda"))); // factory
        TESTS.put("decorators stack cost and description", k -> { Beverage b = new Shot(k.milk(beverage("espresso"))); return b.cost() == 15000 && b.desc().equals("espresso + milk + shot"); }); // decorator
        TESTS.put("happy hour at 16:00 is 20% off", k -> k.pricing(16).price(10000) == 8000); // strategy
        TESTS.put("18:00 is full price", k -> k.pricing(18).price(10000) == 10000); // boundary
        TESTS.put("builder rejects an empty order", k -> throwsIt(() -> k.builder().customer("ravi").build())); // builder
        TESTS.put("builder rejects a blank customer", k -> throwsIt(() -> k.builder().customer(" ").add(new Tea()).build())); // builder
        TESTS.put("singleton gives unique ids", k -> !k.builder().customer("a").add(new Tea()).build().id.equals(k.builder().customer("a").add(new Tea()).build().id) && Ids.valueOf("INSTANCE") == Ids.INSTANCE); // singleton
        TESTS.put("state: full happy path", k -> { Order o = k.builder().customer("a").add(new Tea()).build(); o.advance(); o.advance(); o.advance(); return o.state().equals("DELIVERED"); }); // state
        TESTS.put("state: no cancel while preparing", k -> { Order o = k.builder().customer("a").add(new Tea()).build(); o.advance(); return throwsIt(o::cancel) && o.state().equals("PREPARING"); }); // state guard
        TESTS.put("observer hears each change", k -> { Order o = k.builder().customer("a").add(new Tea()).build(); List<String> seen = new ArrayList<>(); o.subscribe((x, f, t) -> seen.add(f + ">" + t)); o.advance(); o.advance(); return seen.equals(List.of("PLACED>PREPARING", "PREPARING>READY")); }); // observer
        TESTS.put("observer: unsubscribe stops events", k -> { Order o = k.builder().customer("a").add(new Tea()).build(); List<String> seen = new ArrayList<>(); OrderListener l = (x, f, t) -> seen.add(t); o.subscribe(l); o.advance(); o.unsubscribe(l); o.advance(); return seen.size() == 1; }); // observer
        TESTS.put("chain picks the right approver", k -> { Approver c = k.chain(); return c.approve(15000).equals("barista") && c.approve(80000).equals("manager") && c.approve(300000).equals("owner") && c.approve(600000).equals("rejected"); }); // chain
        TESTS.put("command undo removes the last add", k -> { List<Beverage> cart = new ArrayList<>(); Pos p = k.pos(); p.run(new AddLine(cart, new Espresso())); p.run(new AddLine(cart, new Tea())); p.undo(); return cart.equals(List.of(new Espresso())); }); // command
        TESTS.put("command undo on empty history is safe", k -> { Pos p = k.pos(); p.undo(); return p.history.isEmpty(); }); // edge case
    }
    static int failures(Kit kit, boolean print) {              // runs every test on one kit
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each test
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    static String rs(long paise) { return String.format("Rs %d.%02d", paise / 100, paise % 100); } // paise to rupees

    public static void main(String[] args) {                   // demo, tests, mutants
        Kit kit = new Kit();                                   // real parts
        System.out.println("demo:");                           // the story
        Beverage latte = new Shot(kit.milk(beverage("espresso"))); // factory + two decorators
        Beverage chai = kit.milk(beverage("tea"));             // factory + one decorator
        System.out.println("  decorator: " + latte.desc() + " = " + rs(latte.cost()) + "; " + chai.desc() + " = " + rs(chai.cost())); // stacked
        Order o = kit.builder().customer("ravi").add(latte).add(chai).takeaway(true).build(); // builder
        System.out.println("  builder: " + o.id + " for " + o.customer + ", " + o.items.size() + " drinks, takeaway=" + o.takeaway); // built
        System.out.println("  strategy: 12:00 " + rs(o.total(kit.pricing(12))) + ", 17:00 " + rs(o.total(kit.pricing(17)))); // two prices
        o.subscribe((ord, from, to) -> System.out.println("  observer: kitchen sees " + ord.id + " " + from + " -> " + to)); // a listener
        o.advance();                                           // PLACED -> PREPARING
        o.advance();                                           // PREPARING -> READY
        try { o.cancel(); } catch (IllegalStateException e) { System.out.println("  state: " + e.getMessage()); } // guarded move
        Approver chain = kit.chain();                          // chain of responsibility
        for (long rupees : new long[] {150, 800, 3000, 6000}) System.out.println("  chain: refund Rs " + rupees + " -> " + chain.approve(rupees * 100)); // who approves
        List<Beverage> cart = new ArrayList<>();               // a till cart
        Pos pos = kit.pos();                                   // command runner
        pos.run(new AddLine(cart, new Espresso()));            // add
        pos.run(new AddLine(cart, new Tea()));                 // add
        pos.undo();                                            // undo the tea
        System.out.println("  command: after undo, cart = " + cart); // [Espresso[]]
        System.out.println("tests on the real design:");       // checks
        int bad = failures(kit, true);                         // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("decorator forgets the drink", new MilkForgetsDrink()); // bug 1
        mutants.put("strategy boundary 18:00", new HappyHourTill18()); // bug 2
        mutants.put("state allows cancel while preparing", new CancelWhilePreparing()); // bug 3
        mutants.put("observer unsubscribe ignored", new UnsubscribeIgnored()); // bug 4
        mutants.put("builder skips validation", new BuilderSkipsChecks()); // bug 5
        mutants.put("chain link never passes on", new ManagerApprovesAll()); // bug 6
        mutants.put("command undo forgets to undo", new UndoForgets()); // bug 7
        for (var m : mutants.entrySet()) {                     // each mutant
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  decorator: espresso + milk + shot = Rs 150.00; tea + milk = Rs 80.00
  builder: O1 for ravi, 2 drinks, takeaway=true
  strategy: 12:00 Rs 230.00, 17:00 Rs 184.00
  observer: kitchen sees O1 PLACED -> PREPARING
  observer: kitchen sees O1 PREPARING -> READY
  state: cannot cancel when READY
  chain: refund Rs 150 -> barista
  chain: refund Rs 800 -> manager
  chain: refund Rs 3000 -> owner
  chain: refund Rs 6000 -> rejected
  command: after undo, cart = [Espresso[]]
tests on the real design:
  pass  factory makes drinks, rejects unknown
  pass  decorators stack cost and description
  pass  happy hour at 16:00 is 20% off
  pass  18:00 is full price
  pass  builder rejects an empty order
  pass  builder rejects a blank customer
  pass  singleton gives unique ids
  pass  state: full happy path
  pass  state: no cancel while preparing
  pass  observer hears each change
  pass  observer: unsubscribe stops events
  pass  chain picks the right approver
  pass  command undo removes the last add
  pass  command undo on empty history is safe
  14/14 passed
mutants (each must be killed by at least one test):
  decorator forgets the drink: killed by 1 test(s)
  strategy boundary 18:00: killed by 1 test(s)
  state allows cancel while preparing: killed by 1 test(s)
  observer unsubscribe ignored: killed by 1 test(s)
  builder skips validation: killed by 2 test(s)
  chain link never passes on: killed by 1 test(s)
  command undo forgets to undo: killed by 1 test(s)
```

## 13. Dry run of the demo
> **In one line:** see which pattern produced each line of output.
>
> **Picture:** labelling every part of an engine diagram.

| Output line | Pattern | Calculation |
|---|---|---|
| `espresso + milk + shot = Rs 150.00` | factory + decorator | 10000 + 2000 + 3000 |
| `tea + milk = Rs 80.00` | factory + decorator | 6000 + 2000 |
| `builder: O1 for ravi` | builder + singleton | first id from `Ids.INSTANCE` |
| `12:00 Rs 230.00, 17:00 Rs 184.00` | strategy | 23000 normal; 23000 × 80 / 100 = 18400 at 17 ∈ [16, 18) |
| two `observer` lines | observer + state | `advance()` twice notifies the listener |
| `cannot cancel when READY` | state | `Ready` does not override `cancel` |
| `chain` lines | chain of responsibility | 15000 ≤ 20000 barista; 80000 ≤ 100000 manager; 300000 ≤ 500000 owner; 600000 rejected |
| `cart = [Espresso[]]` | command | add, add, undo removes the tea |

## 14. Which pattern in which upcoming problem
> **In one line:** a map of where you will meet each pattern in Days 6–20.
>
> **Picture:** a bus route map with the stops marked.

| Day | Problem | Main patterns |
|---|---|---|
| 6 | parking lot | strategy (spot choice), factory (vehicle), singleton-like lot |
| 7 | elevator | state (door, direction), strategy (scheduling), observer (displays) |
| 8 | Splitwise | strategy (split type), factory |
| 9 | BookMyShow | builder (booking), state (seat hold), observer |
| 10 | LRU/LFU cache | strategy (eviction policy), decorator (stats) |
| 11 | rate limiter | strategy (algorithm), factory |
| 12 | vending machine | state |
| 13 | library | observer (reservation notify), strategy (fine) |
| 14 | snake and ladder | strategy (dice), builder (board) |
| 15 | tic-tac-toe, chess | factory (pieces), strategy (move rules), command (undo) |
| 16 | logger | chain of responsibility (levels), singleton, strategy (appenders) |
| 17 | pub-sub queue | observer |
| 18 | ATM | state, chain of responsibility (note dispensing) |
| 19 | food delivery | state (order lifecycle), strategy (assignment), observer |
| 20 | key-value store | decorator (TTL, stats), command (transactions) |

## 15. Extensions: follow-ups as the coffee shop grows
> **In one line:** a good pattern choice turns each new requirement into one new class; list the class and the pattern that makes it easy.
>
> **Picture:** a menu board where new items slide in without repainting the board.

| Follow-up | Pattern doing the work | What you add |
|---|---|---|
| Oat milk, caramel syrup | Decorator | `OatMilk extends AddOn`, `Caramel extends AddOn` |
| Student discount, loyalty pricing | Strategy | a new `Pricing` implementation |
| A new drink type (cold brew) | Factory | one `case` in the factory, or a registry map from name to supplier |
| An "on hold" state | State | `OnHold implements OrderState` plus its allowed moves |
| SMS when the order is ready | Observer | a new `OrderListener`; the order class is untouched |
| Refunds above Rs 500 need the owner | Chain of responsibility | a new `Approver` link with a higher limit |
| Redo after undo | Command | a second stack; `execute` again when redoing |
| Orders with optional notes, table number | Builder | new optional builder methods with defaults |

**Watch out:** do not add a pattern because a follow-up *might* come; add it when the requirement shows two or more variants. Interviewers reward the reason, not the pattern name.

## 16. The concurrency angle: which patterns need care with threads
> **In one line:** Singleton, Observer and State hold shared state, so they need thread safety; Strategy, Decorator and Builder results are usually immutable and safe.
>
> **Picture:** baristas and the till all touching the same order at once.

- **Singleton:** the enum singleton is created safely by the JVM, and its counter is an `AtomicInteger`, so two tills never get the same order number. A lazily created singleton with a plain null check is the classic race (two instances).
- **Observer:** listeners can be added while notifications run. Iterate over a copy or use `CopyOnWriteArrayList`. Call listeners outside any lock so a slow listener cannot block orders.
- **State:** two baristas pressing "ready" and "cancel" at once must not both win. Make the transition method `synchronized` per order, or compare-and-set the state reference.
- **Decorator and Strategy:** stateless or immutable objects; share them freely.
- **Builder:** a builder is used by one thread; the built `Order` should be safe to publish (final fields, or published through a thread-safe queue).
- **Command:** the undo stack belongs to one till; if several threads share it, guard it with a lock, because undo must reverse the most recent command.

## 17. Common mistakes
> **In one line:** pattern errors interviewers spot immediately.
>
> **Picture:** a costume that does not fit the play.

- **Naming patterns without a reason.** Always say which change the pattern protects you from.
- **Singleton everywhere**, which creates hidden global state and order-dependent tests.
- **State as a giant `switch`** spread over many methods; one forgotten case breaks the machine.
- **Observer that iterates the live list** while a listener unsubscribes, giving `ConcurrentModificationException`.
- **Decorator that forgets to call `inner`** (the mutant): totals silently drop the base price.
- **Builder that returns invalid objects** because `build()` does not validate.
- **Chain without an end**: a `NullPointerException` or a silently lost request.
- **Command undo that only pops** the history and never reverses the change.

## 18. Every-corner checklist
> **In one line:** checks for each pattern you use.
>
> **Picture:** a quality-control stamp on each product.

- [ ] Strategy: boundaries of the selection rule tested (16:00 discounted, 18:00 not).
- [ ] Factory: unknown input fails loudly.
- [ ] Builder: required fields and cross-field rules checked in `build()`.
- [ ] Singleton: thread-safe; prefer an enum; avoid in tests where possible.
- [ ] Observer: iterate a copy; unsubscribe works; slow listeners considered.
- [ ] State: forbidden transitions throw and leave the state unchanged; final states allow nothing.
- [ ] Decorator: each wrapper delegates to `inner`; order of wrapping considered.
- [ ] Chain: the end of the chain is defined; each link passes on what it cannot handle.
- [ ] Command: undo truly reverses; undo on empty is safe; redo cleared on a new command.

## 19. Interview questions with answers
> **In one line:** the questions you will be asked about patterns in LLD rounds.
>
> **Picture:** practice questions on the back of a textbook chapter.

1. **Strategy vs state?** Both delegate to an interface. Strategy is chosen by the client and rarely changes itself; state objects change the context's state as part of their behaviour.
2. **Factory vs builder?** A factory chooses *which* class to create; a builder controls *how* one complex object is assembled and validated.
3. **Why is an enum the best singleton in Java?** The JVM guarantees one instance, thread-safe creation, and protection against reflection and serialization copies.
4. **Decorator vs inheritance?** Decorators combine at run time in any order; inheritance would need a subclass per combination.
5. **Observer: push or pull?** Push sends the changed data to listeners (`changed(o, from, to)`); pull sends a signal and listeners read what they need. Push is simpler; pull avoids sending large data.
6. **How do you avoid `ConcurrentModificationException` in an observer?** Iterate over a copy (`List.copyOf`) or use `CopyOnWriteArrayList`.
7. **Where does chain of responsibility appear in real Java frameworks?** Servlet filters, Spring Security filter chains, logging handlers.
8. **How would you add redo to the command example?** A redo stack: undo pushes the command there, redo pops and re-executes, any new command clears it.
9. **When would you use an enum instead of state classes?** When states have no behaviour and transitions fit in a table.
10. **What is the risk of a singleton in tests?** Shared state leaks between tests; ids and caches depend on test order.
11. **What pattern is `Comparator` in `list.sort(cmp)`?** Strategy: the sorting algorithm is fixed, the comparison is pluggable.
12. **What pattern is `java.io.BufferedInputStream`?** Decorator: it wraps any `InputStream` and adds buffering.
13. **What pattern is `Runnable` submitted to an executor?** Command: an action packaged as an object to run later.
14. **How do you make a builder enforce required fields at compile time?** A step builder: each step returns an interface that only offers the next required step.
15. **Which pattern for "send email, SMS and push when an order ships"?** Observer, with one listener per channel.

## 20. Scenario-based questions
> **In one line:** interviewer change requests and the pattern that answers each.
>
> **Picture:** a toolbox opened at the right drawer.

1. **"Add a 'student discount' pricing on weekdays."** A new `Pricing` strategy and a selection rule; existing strategies are untouched.
2. **"Add oat milk that costs Rs 40."** A new `OatMilk extends AddOn`; nothing else changes.
3. **"Orders can be 'on hold' between PLACED and PREPARING."** A new `OnHold` state; `Placed.next()` or a new `hold()` method returns it.
4. **"Refunds above Rs 5000 go to the regional head."** Append one more `Approver` to the chain.
5. **"The till needs redo and an audit log of every action."** Command: add a redo stack and log each executed command.
6. **"The kitchen display is slow and blocks orders."** Observer listeners run on an executor or receive events through a queue (Day 17).
7. **"We need ids unique across two servers."** The in-process singleton is not enough: use a prefix per server, a database sequence, or UUIDs.
8. **"The interviewer says your state classes are overkill for three states."** Agree if states have no behaviour; switch to an enum plus a transition map and keep the tests.

## 21. Practice tasks
> **In one line:** one exercise per group of patterns.
>
> **Picture:** practice scales on a piano.

1. Add a `Caramel` decorator and a `StudentPricing` strategy with tests.
2. Add redo to `Pos` and a test "undo then redo restores the tea".
3. Replace the state classes with an enum and a transition map; keep all 14 tests green.
4. Write a mutant where the observer is notified *before* the state changes; does any test kill it? If not, add one.

## 22. Quick revision
> **In one line:** nine patterns, nine trigger phrases.
>
> **Picture:** nine keys on one key ring, each labelled.

- Strategy = "many ways". Factory = "make the right kind". Builder = "many fields, valid at birth". Singleton = "only one". Observer = "tell everyone". State = "depends on status". Decorator = "add-ons in any mix". Chain = "pass it up". Command = "undo, queue, log".
- Always state the change a pattern protects you from; skip it when nothing will change.
