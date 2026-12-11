# Day 13: Design a Library Management System

**Goal:** design a library that separates *titles* from *physical copies*, handles loans with limits, late fines through a pluggable policy, and a first-come-first-served reservation queue with pickup holds that expire, then prove it with 13 tests and 6 mutants.

**Run:** `java LibraryLld.java` on JDK 21. **Practice set:** [Day 13 practice problems](day-13-practice-problems.md).

---

## 1. Words you need today
> **In one line:** library vocabulary that becomes classes.
>
> **Picture:** the front desk of a neighbourhood library.

| Word | Meaning |
|---|---|
| title (book) | the abstract work, identified by ISBN; what members search for |
| ISBN | International Standard Book Number, a unique id for a title |
| copy | one physical item of a title, with its own id and status |
| loan | a record that a member has a copy, with a due date |
| due date | the last day to return without a fine (here 14 days after borrowing) |
| fine | money charged per day late (here 10 rupees) |
| reservation | a place in the queue for a title with no free copy |
| hold | a returned copy set aside for the first reserver for a few days |
| hold expiry | after the pickup window, the hold moves to the next reserver |
| facade | one class (`Library`) offering simple operations over many objects |
| fine policy | a strategy object that computes fines, so rules can change |

## 2. Requirements
> **In one line:** search, borrow, return, fines and reservations for members of one library.
>
> **Picture:** the rules poster next to the desk.

**Questions to ask:** Do we track individual copies? Loan length and limits? How are fines computed and do they block borrowing? Can members reserve? How long is a hold kept? Search by what? Librarian features (adding books, members)? Multiple branches?

**Functional (agreed):**

1. Librarians add titles with copies and register members.
2. Search titles by title or author, ignoring case.
3. Borrow: at most 3 loans, no unpaid fines, one copy per title per member; due in 14 days.
4. Return: fine of 10 rupees per day after the due date (the due date itself is free).
5. Reserve only when no copy is on the shelf; reservations are first come, first served.
6. A returned copy goes ON_HOLD for the first reserver for 3 days; others cannot take it.
7. A daily job expires holds and passes the copy to the next reserver (or back to the shelf).

**Non-functional:** a copy is in exactly one state; loans and copy states always agree.

**Out of scope:** payments gateway, multiple branches, notifications, concurrency (practice set).

## 3. Entities and responsibilities
> **In one line:** keep the title and the copy separate; everything else hangs off them.
>
> **Picture:** a catalogue card for the title, and barcode stickers on each copy.

| Class | Responsibility |
|---|---|
| `Book` | ISBN, title, author |
| `Copy` | id, book, status (AVAILABLE, ON_LOAN, ON_HOLD), hold details |
| `Member` | id, name, current loans, fine due |
| `Loan` | copy, member, borrowed date, due date |
| `FinePolicy` | strategy: `fine(due, returned)` |
| `Library` | facade: catalogue, members, reservations, borrow/return/reserve/expire/pay |

## 4. Class diagram
> **In one line:** one `Book` has many `Copy`s; a `Loan` links a `Member` and a `Copy`.
>
> **Picture:** a family tree from title to copies to loans.

```mermaid
classDiagram
    class Book {
        +isbn
        +title
        +author
    }
    class Copy {
        +id
        +status CopyStatus
        +heldFor
        +holdUntil
    }
    class CopyStatus {
        <<enumeration>>
        AVAILABLE
        ON_LOAN
        ON_HOLD
    }
    class Member {
        +id
        +name
        +fineDue
    }
    class Loan {
        +borrowed
        +due
    }
    class FinePolicy {
        <<interface>>
        +fine(due, returned) int
    }
    class PerDayFine
    class Library {
        +search(q) List
        +borrow(memberId, isbn, today) Loan
        +returnCopy(copyId, today) int
        +reserve(memberId, isbn)
        +expireHolds(today)
        +pay(memberId, amount)
    }
    Book "1" *-- "many" Copy
    Copy --> CopyStatus
    Member "1" o-- "0..3" Loan
    Loan --> Copy
    FinePolicy <|.. PerDayFine
    Library o-- Book
    Library o-- Member
    Library --> FinePolicy
```

## 5. APIs
> **In one line:** desk operations, each validating its own rules.
>
> **Picture:** the buttons on the librarian's screen.

| Method | Rules checked | Result |
|---|---|---|
| `search(q)` | none | matching titles |
| `borrow(member, isbn, today)` | limit, fines, same title, a copy for this member | `Loan` or error |
| `returnCopy(copyId, today)` | copy on loan | fine charged |
| `reserve(member, isbn)` | no shelf copy, not already reserved | joins queue |
| `expireHolds(today)` | holds past `holdUntil` | hold moves on |
| `pay(member, amount)` | none | fine reduced |

## 6. Copy states
> **In one line:** a copy moves between shelf, loan and hold.
>
> **Picture:** a barcode sticker that changes colour.

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE
    AVAILABLE --> ON_LOAN : borrow
    ON_LOAN --> AVAILABLE : return, nobody waiting
    ON_LOAN --> ON_HOLD : return, someone reserved
    ON_HOLD --> ON_LOAN : reserver borrows
    ON_HOLD --> ON_HOLD : hold expires, next reserver
    ON_HOLD --> AVAILABLE : hold expires, queue empty
```

**Key decisions:**

- **Copy vs title.** Members reserve a *title* (any copy will do) but borrow a *copy* (it has a barcode). Mixing them is the most common LLD mistake here.
- **Fine policy as a strategy.** Students might pay less, weekends might not count; a new class handles it.
- **Hold expiry is a daily job**, not a timer per copy: simple and testable with an injected date.
- **Facade.** One `Library` class keeps the API small; inside, it could delegate to `LoanService`, `ReservationService` and `Catalogue` as it grows.

## 7. The full program
> **In one line:** the library, a demo, 13 tests and 6 mutants.
>
> **Picture:** the desk on a quiet Monday morning.

```java
import java.time.*;                                            // LocalDate
import java.time.temporal.ChronoUnit;                          // DAYS.between
import java.util.*;                                            // collections
import java.util.function.*;                                   // Predicate

public class LibraryLld {                                      // Day 13: library management with copies, loans, fines and reservations
    static final int LOAN_DAYS = 14, MAX_LOANS = 3, FINE_PER_DAY = 10, HOLD_DAYS = 3; // policy numbers agreed with the interviewer

    record Book(String isbn, String title, String author) {}   // the title (what you search for)
    enum CopyStatus { AVAILABLE, ON_LOAN, ON_HOLD }            // a physical copy's state
    static class Copy {                                        // one physical book on a shelf
        final String id; final Book book; CopyStatus status = CopyStatus.AVAILABLE; // identity and state
        String heldFor; LocalDate holdUntil;                   // set only when ON_HOLD
        Copy(String id, Book book) { this.id = id; this.book = book; } // new copies start available
    }
    static class Member {                                      // a library user
        final String id, name; int fineDue;                    // unpaid fines in rupees
        final List<Loan> loans = new ArrayList<>();            // current loans
        Member(String id, String name) { this.id = id; this.name = name; } // register
    }
    record Loan(Copy copy, Member member, LocalDate borrowed, LocalDate due) {} // who has which copy until when

    interface FinePolicy { int fine(LocalDate due, LocalDate returned); } // strategy: how late returns are charged
    static class PerDayFine implements FinePolicy {            // 10 rupees per day after the due date
        public int fine(LocalDate due, LocalDate returned) { long late = ChronoUnit.DAYS.between(due, returned); return late > 0 ? (int) late * FINE_PER_DAY : 0; } // returning on the due date is free
    }

    static class Library {                                     // the facade the desk staff use
        final Map<String, Book> books = new LinkedHashMap<>(); // isbn -> book
        final Map<String, List<Copy>> copies = new HashMap<>(); // isbn -> copies
        final Map<String, Copy> copyById = new HashMap<>();    // copy id -> copy
        final Map<String, Member> members = new HashMap<>();   // id -> member
        final Map<String, Deque<String>> reservations = new HashMap<>(); // isbn -> member ids waiting, first come first served
        final Map<String, Loan> loanByCopy = new HashMap<>();  // active loans
        FinePolicy finePolicy = new PerDayFine();              // pluggable
        void addBook(Book b, String... copyIds) { books.put(b.isbn(), b); for (String id : copyIds) { Copy c = new Copy(id, b); copies.computeIfAbsent(b.isbn(), x -> new ArrayList<>()).add(c); copyById.put(id, c); } } // catalogue + shelf
        Member register(String id, String name) { Member m = new Member(id, name); members.put(id, m); return m; } // new member
        List<Book> search(String q) { String s = q.toLowerCase(); return books.values().stream().filter(b -> b.title().toLowerCase().contains(s) || b.author().toLowerCase().contains(s)).toList(); } // title or author, ignoring case
        boolean canBorrow(Member m) { return m.loans.size() < MAX_LOANS && m.fineDue == 0; } // limit and fines
        Optional<Copy> copyFor(String isbn, Member m) {        // a copy this member may take
            for (Copy c : copies.getOrDefault(isbn, List.of())) if (c.status == CopyStatus.ON_HOLD && m.id.equals(c.heldFor)) return Optional.of(c); // their held copy first
            for (Copy c : copies.getOrDefault(isbn, List.of())) if (c.status == CopyStatus.AVAILABLE) return Optional.of(c); // otherwise any free copy
            return Optional.empty();                           // none
        }
        Loan borrow(String memberId, String isbn, LocalDate today) { // the main use case
            Member m = members.get(memberId);                  // who
            if (!canBorrow(m)) throw new IllegalStateException(m.fineDue > 0 ? "pay fines first" : "loan limit reached"); // rules
            if (m.loans.stream().anyMatch(l -> l.copy().book.isbn().equals(isbn))) throw new IllegalStateException("already has this title"); // one copy per title
            Copy c = copyFor(isbn, m).orElseThrow(() -> new IllegalStateException("no copy available; reserve it")); // pick a copy
            if (c.status == CopyStatus.ON_HOLD) reservations.get(isbn).remove(memberId); // hold collected
            c.status = CopyStatus.ON_LOAN; c.heldFor = null; c.holdUntil = null; // copy leaves the shelf
            Loan loan = new Loan(c, m, today, today.plusDays(LOAN_DAYS)); // due in 14 days
            m.loans.add(loan); loanByCopy.put(c.id, loan);     // record
            return loan;                                       // receipt
        }
        int returnCopy(String copyId, LocalDate today) {       // returns the fine charged
            Loan loan = loanByCopy.remove(copyId);             // must be on loan
            if (loan == null) throw new IllegalStateException("copy is not on loan"); // wrong copy
            loan.member().loans.remove(loan);                  // member has it no longer
            int fine = finePolicy.fine(loan.due(), today);     // strategy
            loan.member().fineDue += fine;                     // owe it
            releaseCopy(loan.copy(), today);                   // shelf or hold
            return fine;                                       // shown at the desk
        }
        void releaseCopy(Copy c, LocalDate today) {            // a copy came back or a hold expired
            Deque<String> q = reservations.getOrDefault(c.book.isbn(), new ArrayDeque<>()); // waiting list
            String next = nextWaiting(q, c.book.isbn());       // first member without a hold already
            if (next == null) { c.status = CopyStatus.AVAILABLE; c.heldFor = null; c.holdUntil = null; return; } // nobody waiting
            c.status = CopyStatus.ON_HOLD; c.heldFor = next; c.holdUntil = today.plusDays(HOLD_DAYS); // keep it for them
        }
        String nextWaiting(Deque<String> q, String isbn) {     // the head of the queue that is not already holding a copy
            for (String id : q) if (copies.get(isbn).stream().noneMatch(c -> id.equals(c.heldFor))) return id; // FIFO
            return null;                                       // nobody
        }
        void reserve(String memberId, String isbn) {           // join the waiting list
            if (copies.getOrDefault(isbn, List.of()).stream().anyMatch(c -> c.status == CopyStatus.AVAILABLE)) throw new IllegalStateException("a copy is available; borrow it"); // no pointless reservations
            Deque<String> q = reservations.computeIfAbsent(isbn, x -> new ArrayDeque<>()); // queue
            if (q.contains(memberId)) throw new IllegalStateException("already reserved"); // once
            q.addLast(memberId);                               // join at the back
        }
        void expireHolds(LocalDate today) {                    // run every morning
            for (Copy c : copyById.values()) if (c.status == CopyStatus.ON_HOLD && today.isAfter(c.holdUntil)) { reservations.get(c.book.isbn()).remove(c.heldFor); c.heldFor = null; releaseCopy(c, today); } // missed pickup: next in line
        }
        void pay(String memberId, int amount) { Member m = members.get(memberId); m.fineDue = Math.max(0, m.fineDue - amount); } // settle fines
    }

    // ---------- kit and mutants ----------
    static final LocalDate D = LocalDate.of(2026, 1, 5);      // day 0 of every test
    static class Kit {                                         // a small library
        Library lib() { Library l = make(); l.addBook(new Book("111", "Clean Code", "Robert Martin"), "CC-1"); l.addBook(new Book("222", "Effective Java", "Joshua Bloch"), "EJ-1", "EJ-2"); l.addBook(new Book("333", "Java Concurrency in Practice", "Brian Goetz"), "JC-1"); l.addBook(new Book("444", "Refactoring", "Martin Fowler"), "RF-1"); for (String n : List.of("asha", "ravi", "meena")) l.register(n, n); return l; } // 4 titles, 5 copies, 3 members
        Library make() { return new Library(); }               // overridable
    }
    static class FineCountsDueDay extends Kit { @Override Library make() { Library l = new Library(); l.finePolicy = (due, ret) -> { long late = ChronoUnit.DAYS.between(due, ret) + 1; return late > 0 ? (int) late * FINE_PER_DAY : 0; }; return l; } } // bug: off by one
    static class LimitOffByOne extends Kit { @Override Library make() { return new Library() { @Override boolean canBorrow(Member m) { return m.loans.size() <= MAX_LOANS && m.fineDue == 0; } }; } } // bug: allows 4
    static class HoldIgnored extends Kit { @Override Library make() { return new Library() { @Override Optional<Copy> copyFor(String isbn, Member m) { for (Copy c : copies.getOrDefault(isbn, List.of())) if (c.status != CopyStatus.ON_LOAN) return Optional.of(c); return Optional.empty(); } }; } } // bug: anyone takes a held copy
    static class ReservationLifo extends Kit { @Override Library make() { return new Library() { @Override void reserve(String memberId, String isbn) { super.reserve(memberId, isbn); Deque<String> q = reservations.get(isbn); q.addFirst(q.removeLast()); } }; } } // bug: newest first
    static class FinesIgnored extends Kit { @Override Library make() { return new Library() { @Override boolean canBorrow(Member m) { return m.loans.size() < MAX_LOANS; } }; } } // bug: unpaid fines do not block
    static class HoldNeverExpires extends Kit { @Override Library make() { return new Library() { @Override void expireHolds(LocalDate today) { } }; } } // bug: no expiry job

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("borrow a free copy, due in 14 days", k -> { Library l = k.lib(); Loan x = l.borrow("asha", "111", D); return x.due().equals(D.plusDays(14)) && x.copy().status == CopyStatus.ON_LOAN; }); // basic
        TESTS.put("fourth loan is refused", k -> { Library l = k.lib(); l.borrow("asha", "111", D); l.borrow("asha", "222", D); l.borrow("asha", "333", D); return throwsIt(() -> l.borrow("asha", "444", D)); }); // limit 3
        TESTS.put("no free copy: borrow refused, reserve allowed", k -> { Library l = k.lib(); l.borrow("asha", "111", D); boolean refused = throwsIt(() -> l.borrow("ravi", "111", D)); l.reserve("ravi", "111"); return refused && l.reservations.get("111").contains("ravi"); }); // waiting list
        TESTS.put("cannot reserve while a copy is on the shelf", k -> throwsIt(() -> k.lib().reserve("asha", "222"))); // pointless reservation
        TESTS.put("return on the due date costs nothing", k -> { Library l = k.lib(); l.borrow("asha", "111", D); return l.returnCopy("CC-1", D.plusDays(14)) == 0; }); // boundary
        TESTS.put("3 days late costs 30", k -> { Library l = k.lib(); l.borrow("asha", "111", D); return l.returnCopy("CC-1", D.plusDays(17)) == 30; }); // per-day fine
        TESTS.put("unpaid fine blocks borrowing until paid", k -> { Library l = k.lib(); l.borrow("asha", "111", D); l.returnCopy("CC-1", D.plusDays(16)); boolean blocked = throwsIt(() -> l.borrow("asha", "222", D.plusDays(16))); l.pay("asha", 20); l.borrow("asha", "222", D.plusDays(16)); return blocked; }); // 20 owed
        TESTS.put("returned copy is held for the first reserver", k -> { Library l = k.lib(); l.borrow("asha", "111", D); l.reserve("ravi", "111"); l.returnCopy("CC-1", D.plusDays(5)); Copy c = l.copyById.get("CC-1"); return c.status == CopyStatus.ON_HOLD && "ravi".equals(c.heldFor) && throwsIt(() -> l.borrow("meena", "111", D.plusDays(5))); }); // others cannot take it
        TESTS.put("reserver collects the held copy", k -> { Library l = k.lib(); l.borrow("asha", "111", D); l.reserve("ravi", "111"); l.returnCopy("CC-1", D.plusDays(5)); Loan x = l.borrow("ravi", "111", D.plusDays(6)); return x.copy().id.equals("CC-1") && l.reservations.get("111").isEmpty(); }); // collected
        TESTS.put("reservations are first come, first served", k -> { Library l = k.lib(); l.borrow("asha", "111", D); l.reserve("ravi", "111"); l.reserve("meena", "111"); l.returnCopy("CC-1", D.plusDays(2)); return "ravi".equals(l.copyById.get("CC-1").heldFor); }); // FIFO
        TESTS.put("search by title or author ignores case", k -> { Library l = k.lib(); return l.search("MARTIN").size() == 2 && l.search("java").size() == 2 && l.search("python").isEmpty(); }); // Martin x2, Java x2
        TESTS.put("one copy per title per member", k -> { Library l = k.lib(); l.borrow("asha", "222", D); return throwsIt(() -> l.borrow("asha", "222", D)); }); // EJ has 2 copies, still refused
        TESTS.put("missed pickup passes the hold to the next reserver", k -> { Library l = k.lib(); l.borrow("asha", "111", D); l.reserve("ravi", "111"); l.reserve("meena", "111"); l.returnCopy("CC-1", D.plusDays(2)); l.expireHolds(D.plusDays(5)); boolean still = "ravi".equals(l.copyById.get("CC-1").heldFor); l.expireHolds(D.plusDays(6)); Copy c = l.copyById.get("CC-1"); return still && "meena".equals(c.heldFor) && c.holdUntil.equals(D.plusDays(9)); }); // hold until day 5 inclusive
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
        Library l = new Kit().lib();                           // the library
        System.out.println("demo:");                           // a short story
        System.out.println("  search 'java': " + l.search("java").stream().map(Book::title).toList()); // catalogue
        Loan a = l.borrow("asha", "111", D);                   // Asha borrows Clean Code
        System.out.println("  asha borrows " + a.copy().id + " on " + a.borrowed() + ", due " + a.due()); // receipt
        try { l.borrow("ravi", "111", D.plusDays(1)); } catch (IllegalStateException e) { System.out.println("  ravi borrows 111 -> " + e.getMessage()); } // no copy
        l.reserve("ravi", "111");                              // joins the queue
        System.out.println("  ravi reserves 111; queue " + l.reservations.get("111")); // waiting
        int fine = l.returnCopy("CC-1", D.plusDays(16));       // 2 days late
        Copy c = l.copyById.get("CC-1");                       // the copy
        System.out.println("  asha returns on " + D.plusDays(16) + ": fine " + fine + ", copy " + c.status + " for " + c.heldFor + " until " + c.holdUntil); // hold
        try { l.borrow("asha", "222", D.plusDays(16)); } catch (IllegalStateException e) { System.out.println("  asha borrows 222 -> " + e.getMessage()); } // blocked
        l.pay("asha", 20);                                     // pays
        System.out.println("  asha pays 20, borrows " + l.borrow("asha", "222", D.plusDays(16)).copy().id); // allowed now
        System.out.println("  ravi collects " + l.borrow("ravi", "111", D.plusDays(17)).copy().id); // hold collected
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("fine counts the due date", new FineCountsDueDay()); // 1
        mutants.put("loan limit off by one", new LimitOffByOne()); // 2
        mutants.put("held copy given to anyone", new HoldIgnored()); // 3
        mutants.put("reservations newest first", new ReservationLifo()); // 4
        mutants.put("unpaid fines ignored", new FinesIgnored()); // 5
        mutants.put("holds never expire", new HoldNeverExpires()); // 6
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  search 'java': [Effective Java, Java Concurrency in Practice]
  asha borrows CC-1 on 2026-01-05, due 2026-01-19
  ravi borrows 111 -> no copy available; reserve it
  ravi reserves 111; queue [ravi]
  asha returns on 2026-01-21: fine 20, copy ON_HOLD for ravi until 2026-01-24
  asha borrows 222 -> pay fines first
  asha pays 20, borrows EJ-1
  ravi collects CC-1
tests on the real design:
  pass  borrow a free copy, due in 14 days
  pass  fourth loan is refused
  pass  no free copy: borrow refused, reserve allowed
  pass  cannot reserve while a copy is on the shelf
  pass  return on the due date costs nothing
  pass  3 days late costs 30
  pass  unpaid fine blocks borrowing until paid
  pass  returned copy is held for the first reserver
  pass  reserver collects the held copy
  pass  reservations are first come, first served
  pass  search by title or author ignores case
  pass  one copy per title per member
  pass  missed pickup passes the hold to the next reserver
  13/13 passed
mutants (each must be killed by at least one test):
  fine counts the due date: killed by 3 test(s)
  loan limit off by one: killed by 1 test(s)
  held copy given to anyone: killed by 1 test(s)
  reservations newest first: killed by 2 test(s)
  unpaid fines ignored: killed by 1 test(s)
  holds never expire: killed by 1 test(s)
```

## 8. Dry run of the demo
> **In one line:** a loan, a reservation, a late return with a hold, a blocked borrow, payment, and pickup.
>
> **Picture:** three weeks at the desk in six lines.

| Date | Event | Result |
|---|---|---|
| 5 Jan | asha borrows Clean Code (CC-1) | due 19 Jan |
| 6 Jan | ravi tries Clean Code | no copy; he reserves; queue [ravi] |
| 21 Jan | asha returns CC-1 | 2 days late → fine 20; CC-1 ON_HOLD for ravi until 24 Jan |
| 21 Jan | asha tries Effective Java | "pay fines first" |
| 21 Jan | asha pays 20 | borrows EJ-1 |
| 22 Jan | ravi collects | CC-1 is his; queue empty |

## 9. Extensibility: likely follow-ups
> **In one line:** renewals, notifications, branches and other rules slot in without reshaping the core.
>
> **Picture:** new counters added to the same desk.

| Follow-up | Change |
|---|---|
| renewals | extend the due date if nobody is waiting (practice set) |
| notifications | observer on hold creation and due-soon (practice set) |
| member types (student, staff) | `MembershipPlan` with loan limit, loan days, fine policy (practice set) |
| multiple branches | `Branch` owns copies; transfers between branches |
| e-books | a copy type with unlimited or licensed concurrent loans |
| lost or damaged copies | new copy states `LOST`, `DAMAGED` and a replacement fee |

## 10. Concurrency
> **In one line:** two desks may try to lend the last copy at once, so borrowing must be atomic per title.
>
> **Picture:** two librarians reaching for the same book.

- Lock per ISBN (or `synchronized` on the library for a small system) around "pick a copy and mark it ON_LOAN".
- In a database: `UPDATE copy SET status='ON_LOAN' WHERE id=? AND status='AVAILABLE'` and check that one row changed (optimistic update), the same idea as the Day 9 seat booking.
- The hold-expiry job and a returning member can collide; run both under the same per-ISBN lock.

## 11. Common mistakes
> **In one line:** library-design bugs that interviewers look for.
>
> **Picture:** a book on the shelf that the system says is lent out.

- Modelling only `Book` with a count, so you cannot say *which* copy is late.
- Fining the due date itself (off by one).
- Letting anyone borrow a copy on hold.
- Reservation queue as a stack (newest first).
- Ignoring unpaid fines or the loan limit.
- Holds that never expire, so a copy waits forever.
- Reservations allowed while a copy is on the shelf.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the librarian's opening checklist.

- [ ] Title vs copy separated.
- [ ] Loan limit, fines block, one copy per title.
- [ ] Due date boundary: on time free, each late day charged.
- [ ] Reserve only when needed; FIFO queue; no duplicates.
- [ ] Hold for the first reserver; others refused; hold expiry moves on.
- [ ] Search ignores case, covers title and author.
- [ ] Copy state and loans always agree.

## 13. Interview questions with answers
> **In one line:** library-design questions.
>
> **Picture:** the interviewer holding a book with two barcodes.

1. **Why separate `Book` and `Copy`?** Searching and reserving work on titles; lending, fines and loss work on physical copies.
2. **Where do the rules live?** In the facade's methods (or services behind it); entities hold data and simple state.
3. **Why a `FinePolicy` interface?** Fine rules change (member type, holidays); the strategy pattern isolates them.
4. **How is the due-date boundary handled?** `daysBetween(due, returned)`; only positive values are charged.
5. **Why a FIFO queue for reservations?** Fairness: first to ask is first served.
6. **What happens when a reserved copy is returned?** It goes ON_HOLD for the queue head until `holdUntil`.
7. **How do holds expire?** A daily job releases holds past their date to the next reserver or the shelf.
8. **How do you stop two desks lending the last copy?** Per-title lock or a conditional database update.
9. **How would you add renewals?** Allowed if nobody is waiting and the member has no fines; new due date from today or from the old due date (decide).
10. **What is a facade and why use it?** One simple entry point hiding the catalogue, loans and reservations; clients stay simple.
11. **How do you make search fast for a big catalogue?** An inverted index (word → titles) or a search engine; here a simple scan.
12. **How would you add notifications?** Observer events (`HoldReady`, `DueSoon`, `Overdue`) consumed by email or SMS senders.
13. **What about a lost book?** Mark `LOST`, close the loan, charge a replacement fee, remove from available copies.
14. **How do you test it?** Fixed dates, boundary cases (due date, hold end), and mutants for each rule.

## 14. Scenario-based questions
> **In one line:** situations from a real library.
>
> **Picture:** a member at the desk with a complaint.

1. **"I returned on the due date and was fined."** Off-by-one in the fine policy.
2. **"Someone else got the book I reserved."** Hold not respected when picking a copy.
3. **"The book has been 'on hold' for a month."** Hold-expiry job not running.
4. **"I reserved first but my friend got it."** Queue order bug.
5. **"Two people were given the same copy."** Missing atomic borrow.
6. **"Staff should borrow 10 books for 30 days."** Membership plans.
7. **"Remind me two days before the due date."** A daily job plus notifications.
8. **"We opened a second branch."** Copies belong to branches; reservations can be fulfilled by transfer.

## 15. Quick revision
> **In one line:** the library on one screen.
>
> **Picture:** title card, copy barcode, loan slip, waiting list.

- Book (title) vs Copy (physical); Loan links Member and Copy.
- Borrow rules: limit 3, no fines, one per title; due +14 days.
- Fine strategy: 10/day after due. Reserve when none on shelf; FIFO; 3-day holds that expire.
- Practice: [Day 13 practice problems](day-13-practice-problems.md).
