# Day 5: Concurrency in LLD (Thread-Safe Designs, Locks, Booking Races)

**Goal:** spot the shared state in a design, find the race (check-then-act, read-modify-write), and fix it with the right tool (one lock, ordered fine-grained locks, or lock-free compare-and-set), then *prove* the fix with tests that force the bad timing on purpose.

**Run today's program:** `java SeatBookingConcurrency.java` on JDK 21 (about 10 seconds, because some tests deliberately wait for a timeout). Deeper theory is in the java-dsa concurrency days; today is about using it in designs.

---

## 1. Words you need today
> **In one line:** the concurrency terms that come up in LLD rounds.
>
> **Picture:** the rules of a busy road junction: lanes, signals and who goes first.

| Word | Meaning |
|---|---|
| thread | one path of execution; many threads run "at the same time" in one program |
| shared mutable state | data that more than one thread can change, like the seat map |
| race condition | the result depends on the timing of threads, and some timings are wrong |
| check-then-act | "if seat is free, take it" done in two steps; another thread can slip in between |
| read-modify-write | `count++` is read, add, write; two threads can both read 5 and both write 6 |
| critical section | code that must run by one thread at a time |
| lock / mutex | an object only one thread can hold; others wait |
| `synchronized` | Java keyword that locks an object's built-in monitor for a method or block |
| `ReentrantLock` | an explicit lock with extras: `tryLock` with a timeout, fairness, interruptible waits |
| deadlock | two threads each hold a lock the other needs, so both wait forever |
| lock ordering | always taking locks in one global order (for example by seat number) to make deadlock impossible |
| CAS (compare-and-set) | "set to X only if it is still Y", done atomically by the CPU; the base of lock-free code |
| atomic | happens completely or not at all, with no visible half-way state |
| visibility | whether one thread sees another thread's writes; locks, `volatile` and `join` guarantee it |
| happens-before | Java's rule for when one action's effects are guaranteed visible to another |
| latch / barrier | tools to line threads up: a `CountDownLatch` releases waiters once; a `CyclicBarrier` waits until N threads arrive |

## 2. Why LLD rounds ask about concurrency
> **In one line:** every real booking, wallet, inventory or rate limiter is used by many people at once, and the interviewer wants to see that you know where it breaks.
>
> **Picture:** one cinema seat and two people clicking "book" in the same second.

Typical prompts: "what if two users book the same seat?", "make the cache thread-safe", "the rate limiter is called from 100 threads", "two ATMs withdraw from one account". A good answer has four parts:

1. **Name the shared state** (seat map, balance, counters).
2. **Name the race** (check-then-act on a seat; read-modify-write on a balance).
3. **Pick a fix and its granularity** (one lock, a lock per seat or account, or CAS).
4. **Say how you would test it** (force the timing with a latch or barrier; run a stress test).

## 3. The two classic races
> **In one line:** "check, then act" and "read, change, write" both break when another thread runs in the gap.
>
> **Picture:** two people reading "1 cookie left" on a jar label, and both reaching in.

```text
check-then-act (booking)            read-modify-write (counter)
T1: seat 1 free? yes                T1: read count = 5
T2: seat 1 free? yes                T2: read count = 5
T1: seat 1 = asha                   T1: write 6
T2: seat 1 = ravi   <- both "won"   T2: write 6   <- one increment lost
```

In today's demo the "no lock" design gets **2 successful bookings for seat 1**. The test hook `betweenCheckAndAct` makes both threads wait at a `CyclicBarrier` right inside the gap, so the bad timing happens every run instead of once in a million.

## 4. Three ways to make shared state safe
> **In one line:** avoid sharing, share only immutable data, or guard every access to mutable data.
>
> **Picture:** give each child their own toy, give them a photo of the toy, or let them take turns with the one toy.

| Approach | How | Example |
|---|---|---|
| confinement | only one thread ever touches the data | each request builds its own `Order` object |
| immutability | data never changes after creation, so sharing is safe | records such as `Booking`, `List.copyOf` |
| synchronization | locks, atomics or concurrent collections around mutable data | the seat map |

Prefer the first two; use the third only for the state that truly must be shared.

## 5. Design 1: one lock (`synchronized`)
> **In one line:** make every method that touches the seat map `synchronized`, so one thread at a time does check-and-act.
>
> **Picture:** one key to the ticket office; whoever holds it serves one customer.

- `SynchronizedBooker` overrides `book`, `cancel` and even `owner` with `synchronized`, so reads also see the latest writes (visibility).
- **Pros:** simplest correct answer, impossible to deadlock with a single lock, easy to explain.
- **Cons:** all bookings queue behind one lock, even for different seats or different shows.
- **Interview line:** "I'd start with a coarse lock for correctness, then make it finer if contention matters."

## 6. Design 2: a lock per seat, taken in order
> **In one line:** lock only the seats you need, always in ascending seat order, with a `tryLock` timeout as a safety net.
>
> **Picture:** many small doors, and everyone agrees to open them from left to right so nobody gets stuck between two.

- `OrderedLockBooker` keeps one `ReentrantLock` per seat. `withLocks` sorts the seats, locks each with `tryLock(3 s)`, runs the check-and-act, and unlocks in `finally` in reverse order.
- **Why the order?** If T1 locks seat 1 then wants 2, while T2 locks seat 2 then wants 1, both wait forever (deadlock). If both must lock 1 before 2, T2 simply waits for T1.
- The mutant "locks in caller order" shows the danger: both threads time out on each other's lock. The test detects it because a correct design never needs a timeout (`lockTimeouts() == 0`).
- The mutant "lock only the first seat" shows a subtler bug: it locks only the *lowest* seat of each request. For `[1,2]` and `[2,3]` it locks seat 1 and seat 2 respectively, so seat 2 is checked by both threads at once and both bookings succeed.
- **Pros:** different seats proceed in parallel. **Cons:** more code; every path must lock in the same order.

## 7. Design 3: lock-free compare-and-set with rollback
> **In one line:** claim each seat with an atomic "set only if still empty", and give back what you claimed if any seat is lost.
>
> **Picture:** putting your coat on chairs one by one; if one chair is already taken, you pick your coats back up.

- `CasBooker` stores owners in an `AtomicReferenceArray`. `compareAndSet(s, null, user)` succeeds for exactly one thread per seat.
- Multi-seat booking claims seats in sorted order; on the first failure it calls `rollback` for the seats it already holds. The "CAS without rollback" mutant leaks seats.
- **Pros:** no blocking, no deadlock. **Cons:** another thread can briefly *see* a seat that is later rolled back; fine for a seat map, not fine where half-states must never be visible (use a lock or a transaction there).
- Single-key version in real code: `ConcurrentHashMap.putIfAbsent(seat, user)` or `compute`.

## 8. Deadlock: the four conditions and how to break one
> **In one line:** deadlock needs mutual exclusion, hold-and-wait, no pre-emption and a circular wait; remove any one and it cannot happen.
>
> **Picture:** four cars at a four-way stop, each waiting for the car on its right.

| Condition | How designs break it |
|---|---|
| mutual exclusion | lock-free CAS, immutable data |
| hold and wait | take all locks at once (one coarse lock) |
| no pre-emption | `tryLock` with a timeout, then release and retry |
| circular wait | a global lock order (sort by seat id, account id) |

Bank transfer version: lock the account with the **smaller id first**, never "from, then to".

## 9. Concurrent tools you should name in LLD
> **In one line:** the `java.util.concurrent` classes that solve common LLD needs without hand-written locks.
>
> **Picture:** power tools instead of a hand saw.

| Need | Tool |
|---|---|
| thread-safe map, atomic per-key update | `ConcurrentHashMap` with `putIfAbsent`, `compute`, `merge` |
| counters | `AtomicInteger`, `AtomicLong`, `LongAdder` (many writers) |
| listener lists read far more than changed | `CopyOnWriteArrayList` |
| producer–consumer queue | `BlockingQueue` (`ArrayBlockingQueue`, `LinkedBlockingQueue`) |
| run tasks on a pool | `ExecutorService` |
| many readers, few writers | `ReentrantReadWriteLock` |
| limit concurrent users of a resource | `Semaphore` |
| wait for N things | `CountDownLatch`, `CyclicBarrier`, `CompletableFuture.allOf` |

Note: `Collections.synchronizedMap` makes each call atomic, but "check then put" across two calls is still a race. Use `putIfAbsent`/`compute`.

## 10. Booking races beyond one JVM
> **In one line:** with several servers, a Java lock is not enough; the database or a distributed lock must guard the seat.
>
> **Picture:** two ticket offices in different towns selling the same seat: their door locks don't help each other.

- **Unique constraint:** a table `booking(show_id, seat_no)` with a unique key; the second insert fails. Simple and strong.
- **Pessimistic lock:** `SELECT ... FOR UPDATE` on the seat rows inside a transaction.
- **Optimistic lock:** a `version` column; `UPDATE seat SET owner=?, version=version+1 WHERE id=? AND version=?`, and 0 rows updated means "someone else won, retry or refuse".
- **Seat hold with expiry:** "held for 10 minutes" while paying (Day 9), released by a timer if unpaid.
- **Distributed lock** (for example Redis-based) for non-database resources; mention lease timeouts and fencing tokens.

## 11. How to test concurrent code
> **In one line:** force the dangerous interleaving with hooks and barriers for deterministic tests, then add a stress test for confidence.
>
> **Picture:** a crash-test dummy placed exactly where the impact will be, plus thousands of random test drives.

- **Hooks:** `betweenCheckAndAct` and `afterFirstLock` are no-ops in production and barriers in tests.
- **Barrier with a timeout:** in a safe design the second thread is blocked by the lock and never reaches the barrier, so the first thread's wait times out (500 ms) and it carries on. In an unsafe design both arrive and run the gap together.
- **Latch stampede:** 16 threads wait on one `CountDownLatch`, then all book seat 5; exactly 1 must win, 20 rounds in a row.
- **Deterministic output:** print counts and verdicts, never thread names or timings. Mutant kill counts can vary with timing here (the stress test sometimes also catches the unsafe design), so this program prints only "killed" or "SURVIVED".
- **Join before asserting:** `Thread.join()` creates a happens-before edge, so the main thread sees the workers' writes.

## 12. The full program: one seat map, three safe designs
> **In one line:** an unsafe baseline, three safe designs, 9 tests run against each design, and 4 concurrency mutants.
>
> **Picture:** four ticket offices side by side, one of them without a lock on the door.

```java
import java.util.*;                                            // List, Map, Optional, ArrayList
import java.util.concurrent.*;                                 // CyclicBarrier, CountDownLatch, TimeUnit
import java.util.concurrent.atomic.*;                          // AtomicInteger, AtomicReferenceArray
import java.util.concurrent.locks.ReentrantLock;               // explicit locks with tryLock
import java.util.function.*;                                   // Supplier, Predicate

public class SeatBookingConcurrency {                          // Day 5: thread-safe designs for a booking race
    static final long BARRIER_MS = 500;                        // how long a forced rendezvous waits for the other thread
    static final long LOCK_WAIT_MS = 3000;                     // tryLock timeout, longer than the barrier wait

    static abstract class Booker {                             // common API for every design
        final int seats;                                       // seats are numbered 1..seats
        volatile Runnable betweenCheckAndAct = () -> { };      // test hook: pause after "is it free?" and before "take it"
        volatile Runnable afterFirstLock = () -> { };          // test hook: pause after the first seat is locked or taken
        Booker(int seats) { this.seats = seats; }              // constructor
        void validate(List<Integer> want) {                    // input rules, same for all designs
            if (want.isEmpty()) throw new IllegalArgumentException("no seats"); // at least one
            if (new HashSet<>(want).size() != want.size()) throw new IllegalArgumentException("duplicate seat"); // no repeats
            for (int s : want) if (s < 1 || s > seats) throw new IllegalArgumentException("no seat " + s); // in range
        }
        abstract boolean book(String user, List<Integer> want); // all-or-nothing: every seat or none
        abstract boolean cancel(String user, List<Integer> want); // only the owner may cancel, all-or-nothing
        abstract Optional<String> owner(int seat);             // who holds a seat
        int lockTimeouts() { return 0; }                       // how often a lock wait gave up (only lock-based designs count)
    }

    static class ArrayBooker extends Booker {                  // NO locking: correct alone, broken under threads
        final String[] owner;                                  // owner[seat] or null
        ArrayBooker(int seats) { super(seats); owner = new String[seats + 1]; } // index 0 unused
        boolean checkAndAct(String user, List<Integer> want) { // the critical section: check, then act
            for (int s : want) if (owner[s] != null) return false; // any seat taken -> refuse
            betweenCheckAndAct.run();                          // the dangerous gap
            for (int s : want) owner[s] = user;                // take them all
            return true;                                       // booked
        }
        boolean cancelChecked(String user, List<Integer> want) { // check ownership, then free
            for (int s : want) if (!user.equals(owner[s])) return false; // must own every seat
            for (int s : want) owner[s] = null;                // free them
            return true;                                       // cancelled
        }
        boolean book(String user, List<Integer> want) { validate(want); return checkAndAct(user, want); } // unsafe: no lock, so no lock hook
        boolean cancel(String user, List<Integer> want) { validate(want); return cancelChecked(user, want); } // unsafe
        Optional<String> owner(int seat) { return Optional.ofNullable(owner[seat]); } // read
    }

    static class SynchronizedBooker extends ArrayBooker {      // design 1: one lock (the object's monitor) for everything
        SynchronizedBooker(int seats) { super(seats); }        // constructor
        @Override synchronized boolean book(String user, List<Integer> want) { return super.book(user, want); } // whole method is atomic
        @Override synchronized boolean cancel(String user, List<Integer> want) { return super.cancel(user, want); } // same lock
        @Override synchronized Optional<String> owner(int seat) { return super.owner(seat); } // reads use the lock too, for visibility
    }

    static class OrderedLockBooker extends ArrayBooker {       // design 2: one lock per seat, always taken in ascending order
        final ReentrantLock[] locks;                           // locks[seat]
        final AtomicInteger timeouts = new AtomicInteger();    // tryLock calls that gave up: a sign of deadlock
        @Override int lockTimeouts() { return timeouts.get(); } // reported to tests
        OrderedLockBooker(int seats) {                         // constructor
            super(seats);                                      // storage
            locks = new ReentrantLock[seats + 1];              // one per seat
            for (int i = 1; i <= seats; i++) locks[i] = new ReentrantLock(); // create them
        }
        List<Integer> lockOrder(List<Integer> want) { return want.stream().sorted().toList(); } // global order prevents deadlock
        boolean withLocks(List<Integer> want, BooleanSupplier body) { // lock, run, always unlock
            Deque<ReentrantLock> held = new ArrayDeque<>();    // locks we hold, newest on top
            try {                                              // unlock in finally
                for (int s : lockOrder(want)) {                // ascending seat numbers
                    ReentrantLock l = locks[s];                // this seat's lock
                    if (!l.tryLock(LOCK_WAIT_MS, TimeUnit.MILLISECONDS)) { timeouts.incrementAndGet(); return false; } // give up instead of waiting forever
                    held.push(l);                              // remember it
                    if (held.size() == 1) afterFirstLock.run(); // test hook
                }
                return body.getAsBoolean();                    // all needed locks held
            } catch (InterruptedException e) {                 // someone asked us to stop
                Thread.currentThread().interrupt();            // keep the interrupt flag
                return false;                                  // not booked
            } finally {                                        // always runs
                while (!held.isEmpty()) held.pop().unlock();   // release in reverse order
            }
        }
        @Override boolean book(String user, List<Integer> want) { validate(want); return withLocks(want, () -> checkAndAct(user, want)); } // locked check-and-act
        @Override boolean cancel(String user, List<Integer> want) { validate(want); return withLocks(want, () -> cancelChecked(user, want)); } // locked
        @Override Optional<String> owner(int seat) { return withLocks(List.of(seat), () -> true) ? super.owner(seat) : Optional.empty(); } // read under the seat lock
    }

    static class CasBooker extends Booker {                    // design 3: lock-free compare-and-set per seat, with rollback
        final AtomicReferenceArray<String> owner;              // owner[seat], atomic slots
        CasBooker(int seats) { super(seats); owner = new AtomicReferenceArray<>(seats + 1); } // constructor
        @Override boolean book(String user, List<Integer> want) { // claim seats one by one
            validate(want);                                    // rules
            betweenCheckAndAct.run();                          // test hook: line both threads up
            List<Integer> got = new ArrayList<>();             // seats claimed so far
            for (int s : want.stream().sorted().toList()) {    // same order for everyone
                if (!owner.compareAndSet(s, null, user)) { rollback(user, got); return false; } // lost the race: undo and refuse
                got.add(s);                                    // claimed
                if (got.size() == 1) afterFirstLock.run();     // test hook
            }
            return true;                                       // all claimed
        }
        void rollback(String user, List<Integer> got) { for (int s : got) owner.compareAndSet(s, user, null); } // give back what we took
        @Override boolean cancel(String user, List<Integer> want) { // free seats we own
            validate(want);                                    // rules
            for (int s : want) if (!user.equals(owner.get(s))) return false; // must own all
            for (int s : want) owner.compareAndSet(s, user, null); // free each
            return true;                                       // cancelled
        }
        @Override Optional<String> owner(int seat) { return Optional.ofNullable(owner.get(seat)); } // atomic read
    }

    // ---------- mutants ----------
    static class LockOnlyFirstSeat extends OrderedLockBooker { // bug: multi-seat booking locks only its lowest seat
        LockOnlyFirstSeat(int n) { super(n); }                 // constructor
        @Override List<Integer> lockOrder(List<Integer> want) { return List.of(Collections.min(want)); } // other seats unprotected
    }
    static class UnorderedLocks extends OrderedLockBooker {    // bug: locks in the caller's order -> deadlock risk
        UnorderedLocks(int n) { super(n); }                    // constructor
        @Override List<Integer> lockOrder(List<Integer> want) { return want; } // no global order
    }
    static class CasNoRollback extends CasBooker {             // bug: a failed booking keeps the seats it already took
        CasNoRollback(int n) { super(n); }                     // constructor
        @Override void rollback(String user, List<Integer> got) { } // leaks seats
    }

    // ---------- helpers for forcing interleavings ----------
    static Runnable rendezvous(CyclicBarrier b) {              // wait for the other thread, but never forever
        return () -> {                                         // the hook
            try { b.await(BARRIER_MS, TimeUnit.MILLISECONDS); } // both threads meet here if both can reach it
            catch (TimeoutException | BrokenBarrierException e) { } // the other thread is blocked by a lock: carry on
            catch (InterruptedException e) { Thread.currentThread().interrupt(); } // keep the flag
        };
    }
    static int race(Booker b, String u1, List<Integer> s1, String u2, List<Integer> s2) { // two threads, returns how many succeeded
        AtomicInteger ok = new AtomicInteger();                // success count
        Thread t1 = new Thread(() -> { if (b.book(u1, s1)) ok.incrementAndGet(); }); // first customer
        Thread t2 = new Thread(() -> { if (b.book(u2, s2)) ok.incrementAndGet(); }); // second customer
        t1.start(); t2.start();                                // go
        try { t1.join(); t2.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } // wait for both
        return ok.get();                                       // join() makes their writes visible here
    }
    static int stampede(Booker b, int threads, int seat) {     // many threads, one seat, released together
        CountDownLatch go = new CountDownLatch(1);             // starting gun
        AtomicInteger ok = new AtomicInteger();                // winners
        List<Thread> ts = new ArrayList<>();                   // our threads
        for (int i = 0; i < threads; i++) {                    // create
            String u = "u" + i;                                // user name
            Thread t = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } if (b.book(u, List.of(seat))) ok.incrementAndGet(); }); // wait, then book
            ts.add(t); t.start();                              // start, it waits at the latch
        }
        go.countDown();                                        // fire
        for (Thread t : ts) { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } // wait for all
        return ok.get();                                       // must be 1
    }

    // ---------- test driver ----------
    static final Map<String, Predicate<IntFunction<Booker>>> TESTS = new LinkedHashMap<>(); // name -> test over a factory
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (IllegalArgumentException e) { return true; } } // helper
    static {                                                   // single-thread rules first, then races
        TESTS.put("books free seats", f -> { Booker b = f.apply(10); return b.book("a", List.of(1, 2)) && b.owner(2).equals(Optional.of("a")); }); // basic
        TESTS.put("taken seat -> refuse, nothing changes", f -> { Booker b = f.apply(10); b.book("a", List.of(2)); return !b.book("b", List.of(1, 2)) && b.owner(1).isEmpty(); }); // all-or-nothing
        TESTS.put("bad input is rejected", f -> { Booker b = f.apply(10); return throwsIt(() -> b.book("a", List.of(11))) && throwsIt(() -> b.book("a", List.of(3, 3))); }); // validation
        TESTS.put("only the owner can cancel", f -> { Booker b = f.apply(10); b.book("a", List.of(1, 2)); return !b.cancel("b", List.of(1)) && b.cancel("a", List.of(1, 2)) && b.owner(1).isEmpty(); }); // ownership
        TESTS.put("16-thread stampede: 1 winner (x20)", f -> { for (int r = 0; r < 20; r++) if (stampede(f.apply(10), 16, 5) != 1) return false; return true; }); // stress
        TESTS.put("forced gap between check and act: 1 winner", f -> { Booker b = f.apply(10); b.betweenCheckAndAct = rendezvous(new CyclicBarrier(2)); return race(b, "a", List.of(1), "b", List.of(1)) == 1; }); // deterministic race
        TESTS.put("forced overlap [1,2] vs [2,3]: 1 winner", f -> { Booker b = f.apply(10); b.betweenCheckAndAct = rendezvous(new CyclicBarrier(2)); return race(b, "a", List.of(1, 2), "b", List.of(2, 3)) == 1; }); // multi-seat
        TESTS.put("opposite order [1,2] vs [2,1]: no deadlock, 1 winner", f -> { Booker b = f.apply(10); b.afterFirstLock = rendezvous(new CyclicBarrier(2)); return race(b, "a", List.of(1, 2), "b", List.of(2, 1)) == 1 && b.lockTimeouts() == 0; }); // lock ordering: nobody had to time out
        TESTS.put("lost race leaves no partial hold", f -> { Booker b = f.apply(10); b.book("x", List.of(2)); b.book("y", List.of(1, 2)); return b.owner(1).isEmpty(); }); // rollback
    }
    static int failures(IntFunction<Booker> f, boolean print) { // run all tests on one design
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each test
            boolean ok;                                        // result
            try { ok = t.getValue().test(f); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("    " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    public static void main(String[] args) {                   // demo, tests on 3 safe designs, mutants
        Map<String, IntFunction<Booker>> designs = new LinkedHashMap<>(); // the three safe designs
        designs.put("synchronized", SynchronizedBooker::new);  // one big lock
        designs.put("ordered per-seat locks", OrderedLockBooker::new); // fine-grained locks
        designs.put("lock-free CAS", CasBooker::new);          // compare-and-set
        System.out.println("demo: two customers, one seat, forced to check at the same moment"); // the classic race
        Map<String, IntFunction<Booker>> all = new LinkedHashMap<>(); // unsafe first, then safe
        all.put("no lock", ArrayBooker::new);                  // the broken baseline
        all.putAll(designs);                                   // the fixes
        for (var d : all.entrySet()) {                         // each design
            Booker b = d.getValue().apply(10);                 // 10 seats
            b.betweenCheckAndAct = rendezvous(new CyclicBarrier(2)); // force the gap
            int wins = race(b, "asha", List.of(1), "ravi", List.of(1)); // both want seat 1
            System.out.println("  " + d.getKey() + ": " + wins + " successful booking(s) for seat 1" + (wins > 1 ? "  <- DOUBLE BOOKED" : "")); // verdict
        }
        System.out.println("tests:");                          // every safe design must pass every test
        for (var d : designs.entrySet()) {                     // each design
            System.out.println("  " + d.getKey() + ":");       // header
            int bad = failures(d.getValue(), true);            // print each test
            System.out.println("    " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        }
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, IntFunction<Booker>> mutants = new LinkedHashMap<>(); // name -> buggy design
        mutants.put("no lock at all", ArrayBooker::new);       // bug 1
        mutants.put("lock only the first seat", LockOnlyFirstSeat::new); // bug 2
        mutants.put("locks in caller order", UnorderedLocks::new); // bug 3
        mutants.put("CAS without rollback", CasNoRollback::new); // bug 4
        for (var m : mutants.entrySet()) {                     // each mutant
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed" : "SURVIVED")); // the count can vary with thread timing, so print only the verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo: two customers, one seat, forced to check at the same moment
  no lock: 2 successful booking(s) for seat 1  <- DOUBLE BOOKED
  synchronized: 1 successful booking(s) for seat 1
  ordered per-seat locks: 1 successful booking(s) for seat 1
  lock-free CAS: 1 successful booking(s) for seat 1
tests:
  synchronized:
    pass  books free seats
    pass  taken seat -> refuse, nothing changes
    pass  bad input is rejected
    pass  only the owner can cancel
    pass  16-thread stampede: 1 winner (x20)
    pass  forced gap between check and act: 1 winner
    pass  forced overlap [1,2] vs [2,3]: 1 winner
    pass  opposite order [1,2] vs [2,1]: no deadlock, 1 winner
    pass  lost race leaves no partial hold
    9/9 passed
  ordered per-seat locks:
    pass  books free seats
    pass  taken seat -> refuse, nothing changes
    pass  bad input is rejected
    pass  only the owner can cancel
    pass  16-thread stampede: 1 winner (x20)
    pass  forced gap between check and act: 1 winner
    pass  forced overlap [1,2] vs [2,3]: 1 winner
    pass  opposite order [1,2] vs [2,1]: no deadlock, 1 winner
    pass  lost race leaves no partial hold
    9/9 passed
  lock-free CAS:
    pass  books free seats
    pass  taken seat -> refuse, nothing changes
    pass  bad input is rejected
    pass  only the owner can cancel
    pass  16-thread stampede: 1 winner (x20)
    pass  forced gap between check and act: 1 winner
    pass  forced overlap [1,2] vs [2,3]: 1 winner
    pass  opposite order [1,2] vs [2,1]: no deadlock, 1 winner
    pass  lost race leaves no partial hold
    9/9 passed
mutants (each must be killed by at least one test):
  no lock at all: killed
  lock only the first seat: killed
  locks in caller order: killed
  CAS without rollback: killed
```

## 13. Dry run of the forced race
> **In one line:** follow the two threads in the "no lock" and "synchronized" designs.
>
> **Picture:** a split-screen replay of two runners.

| Time | No lock | Synchronized |
|---|---|---|
| t0 | T1 checks seat 1: free | T1 enters `book` (holds the monitor), checks: free |
| t1 | T2 checks seat 1: free | T2 tries to enter `book`: blocked |
| t2 | both reach the barrier, it opens | T1 waits at the barrier alone |
| t3 | T1 writes asha, T2 writes ravi | after 500 ms T1's wait times out; T1 writes asha, leaves |
| t4 | both return `true`: **2 bookings** | T2 enters, checks: taken, returns `false`: **1 booking** |

The ordered-lock design behaves like the synchronized one for one seat (T2 waits on seat 1's lock). The CAS design lets both reach the barrier, but then only one `compareAndSet(1, null, ...)` succeeds.

## 14. Extensions: follow-ups on the seat map
> **In one line:** each follow-up stresses one design; pick the design whose strengths match the new requirement.
>
> **Picture:** the same seat map with new features bolted on.

| Follow-up | Best fit | Why |
|---|---|---|
| Holds that expire after 10 minutes | per-seat locks or CAS with a hold state and deadline | the seat needs a third state (HELD) and a timestamp; a sweeper releases expired holds |
| Book any 4 adjacent seats | one lock per row | the search and the claim must see a stable row |
| Millions of seats, few conflicts | CAS per seat | no lock overhead; retries are rare |
| Several app servers | the database or a distributed lock with a fencing token | in-memory locks only protect one JVM |
| Fair order (first come, first served) | `ReentrantLock(true)` or a queue per show | a plain `synchronized` lets late threads jump ahead |
| Report "seats left" live | an `AtomicInteger` counter updated with each claim, or a snapshot | counting the array under contention is slow and gives a moving answer |
| Cancel and rebook in one step (swap seats) | ordered locks over old and new seats | both changes must be atomic; ordering avoids deadlock |

**How to choose aloud:** "Contention is low and bookings are small, so compare-and-set with rollback; if bookings span many seats and conflict often, a lock per seat in ascending order; if we scale out, the database's row locks or a conditional update."

## 15. Common mistakes
> **In one line:** the concurrency slips that interviewers probe for.
>
> **Picture:** cracks in a dam that only leak under pressure.

- **Locking writes but not reads**: readers may see stale or half-updated data.
- **Using a thread-safe map but racing between two calls** (`containsKey` then `put`).
- **Locking on different objects** in different methods, so the "lock" protects nothing.
- **Locks in inconsistent order** across code paths: deadlock.
- **Forgetting `unlock()` in `finally`**: one exception leaves the lock held forever.
- **`volatile` for compound actions**: `volatile int count; count++` is still a race.
- **Holding a lock while calling slow or unknown code** (network, listeners): everyone waits.
- **Testing with `Thread.sleep` hoping for a race**: flaky; use barriers and latches.
- **Assuming a Java lock works across servers.**

## 16. Every-corner checklist
> **In one line:** questions to answer for any shared object in your design.
>
> **Picture:** a safety inspection before opening a stadium.

- [ ] What state is shared, and by which threads?
- [ ] Every check-then-act and read-modify-write is atomic.
- [ ] Reads use the same lock, `volatile`, or atomics (visibility).
- [ ] Lock granularity chosen and explained (global vs per key).
- [ ] Multiple locks are always taken in one global order; unlocks in `finally`.
- [ ] Multi-step updates are all-or-nothing (rollback or a single critical section).
- [ ] No slow calls while holding a lock.
- [ ] Tests force the bad interleaving and include a stress test.
- [ ] Multi-server answer ready: unique constraint, row lock or version column.

## 17. Interview questions with answers
> **In one line:** concurrency questions in LLD form.
>
> **Picture:** a quiz at the end of a driving lesson.

1. **What is a race condition?** A bug where the result depends on thread timing, such as two threads both seeing a seat as free.
2. **`synchronized` vs `ReentrantLock`?** Both give mutual exclusion and visibility. `ReentrantLock` adds `tryLock` with timeouts, interruptible waits, fairness and multiple conditions; it needs `unlock()` in `finally`.
3. **How do you avoid deadlock when booking several seats?** Lock them in a global order (sorted seat ids), or use one coarse lock, or `tryLock` with timeout and retry.
4. **What is CAS and when is it better than a lock?** An atomic "set if unchanged"; better for single-variable updates under contention because threads never block.
5. **Why is `count++` not thread-safe even with `volatile`?** It is three steps (read, add, write); `volatile` gives visibility, not atomicity. Use `AtomicInteger` or a lock.
6. **Is `ConcurrentHashMap` enough to make booking safe?** Only if the whole check-and-act is one atomic call (`putIfAbsent`, `compute`); separate `get` and `put` still race.
7. **What does a `CountDownLatch` do in a test?** Holds many threads at a starting line and releases them together to maximise contention.
8. **How do you make a race reproducible in a test?** Insert a hook in the gap and make both threads meet at a `CyclicBarrier` there.
9. **Coarse or fine-grained locks?** Start coarse for correctness; go finer (per seat, per show) when contention is measured or expected.
10. **How do you handle the same booking race across many servers?** A database unique constraint, `SELECT FOR UPDATE`, or an optimistic `version` column; Java locks only cover one JVM.
11. **What is a read-write lock good for?** Many concurrent readers and rare writers, such as a seat map that is viewed far more than booked.
12. **What is lock contention?** Threads waiting for the same lock; it lowers throughput and shows up as idle CPU with slow requests.
13. **Why unlock in reverse order?** Not required for correctness, but it mirrors acquisition and keeps nested code clear; ordering *acquisition* is what prevents deadlock.
14. **What happens if a thread is interrupted while waiting in `tryLock`?** It throws `InterruptedException`; restore the flag with `Thread.currentThread().interrupt()` and stop.
15. **Optimistic vs pessimistic locking?** Pessimistic locks first and blocks others; optimistic proceeds and checks a version at write time, retrying on conflict. Optimistic wins when conflicts are rare.

## 18. Scenario-based questions
> **In one line:** real situations and the right concurrency answer.
>
> **Picture:** a fire marshal walking through "what if" drills.

1. **Two users click "book seat A5" in the same millisecond.** One critical section around check-and-act (lock per seat or `putIfAbsent`); the loser gets "seat just taken".
2. **A user books A5 and A6 while another books A6 and A7.** Lock both seats in sorted order, or claim with CAS and roll back on failure; exactly one gets A6.
3. **Transfer money between two wallets from many threads.** Lock both wallets in id order, check balance, move money, unlock in `finally`.
4. **The global lock makes the booking service slow on a big release.** Split the lock per show (or per seat), use `ConcurrentHashMap` per show, and measure.
5. **The team uses `Collections.synchronizedMap` and still double-books.** They call `get` then `put`; replace with `putIfAbsent` or `compute`.
6. **Payment takes 5 seconds; should you hold the seat lock during payment?** No: mark the seat HELD with an expiry inside a short critical section, release the lock, pay, then confirm or release.
7. **Two app servers book from one database.** Add a unique key on `(show_id, seat_no)` and handle the duplicate-key error as "seat taken".
8. **A test for thread safety passes locally but fails in CI once a week.** It relies on timing; rewrite with barriers, latches and hooks, and print only deterministic aggregates.

## 19. Practice tasks
> **In one line:** exercises that build concurrency instincts.
>
> **Picture:** fire drills until they feel routine.

1. Add a `ReadWriteBooker` using `ReentrantReadWriteLock` (reads with the read lock) and run all 9 tests on it.
2. Write a `Wallet.transfer(from, to, amount)` with ordered locks and a forced-interleaving test for opposite transfers.
3. Write a mutant where `owner()` in `OrderedLockBooker` reads without the lock. Can a test kill it? Explain why visibility bugs are hard to test.
4. Add a seat hold with expiry: `hold(user, seats, until)` and `confirm(user)`, with a fake clock.

## 20. Quick revision
> **In one line:** concurrency for LLD on one screen.
>
> **Picture:** the four rules painted on a factory floor.

- Find shared state; find check-then-act and read-modify-write.
- Fix: one lock → per-key locks in a global order → CAS with rollback; unlock in `finally`.
- Deadlock = circular wait; sort your locks.
- Test with hooks, barriers and latches; print only deterministic results.
- Across servers: unique key, row lock, or version column.
