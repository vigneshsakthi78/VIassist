# Day 21: Design a Digital Wallet (Paytm/PhonePe/Google Pay-style balance, double-entry ledger, idempotent payments, fees, limits, reversals, lock ordering)

**Goal:** design the core of a wallet the way payment companies do it: money is stored as **integer paise**, every movement is a **double-entry ledger transaction** whose entries sum to zero, every API call carries an **idempotency key** so retries never double-charge, transfers lock both accounts **in id order** so they can't deadlock, and fees, daily limits, frozen accounts and **reversals** are explicit rules. Proved with 15 tests (including 8 threads of opposite transfers and 8 concurrent duplicates of one request) and 6 mutants.

**Run:** `java DigitalWalletLld.java` on JDK 21 (about 6 seconds: one mutant deadlocks on purpose and is caught by a 3-second timeout). **Practice set:** [Day 21 practice problems](day-21-practice-problems.md). Related: [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 8 Splitwise](day-08-splitwise.md), [Day 18 ATM](day-18-atm.md), [backend Day 23 locking](../backend/day-23-spring-data-jpa-deep-dive.md), [system design Day 17 payments](../system-design/day-17-payment-system.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 5 Dec 2026; its real output is pasted under it. The small `MiniLock` program in §8 was also run.

---

## 1. Words you need today
> **In one line:** wallet and ledger vocabulary, the way finance teams use it.
>
> **Picture:** a shop's cash book where every rupee that leaves one column enters another.

| Word | Meaning |
|---|---|
| wallet / account | a store of money for one user; here also system accounts like `SYS:BANK` and `SYS:FEES` |
| paise | 1/100 of a rupee; we store money as a `long` count of paise, never `double` |
| ledger | the append-only list of every transaction; the source of truth |
| double-entry | every transaction has entries that **sum to zero**: money only moves, it is never created or destroyed |
| entry | one line of a transaction: (account, +credit or −debit) |
| debit / credit | money leaving an account (−) / arriving (+) in this design |
| cached balance | the sum of an account's entries, stored for speed; must always equal the recomputed sum |
| idempotency key | a client-chosen id per request; the same key with the same request returns the first result instead of acting again |
| fingerprint | a summary of the request (type, accounts, amount) stored with the key to detect a reused key with a different request |
| reversal | a new transaction with the opposite entries of an old one (we never edit or delete ledger rows) |
| fee policy | a strategy object deciding the fee for an amount |
| daily limit | the most a sender may send per day |
| frozen account | blocked by compliance: may not send or receive |
| lock ordering | always lock accounts in the same global order (sorted ids) so no two transfers wait on each other in a circle |
| observer / listener | code notified after a transaction posts (notifications, analytics) |

## 2. Requirements
> **In one line:** clarify the money rules first; they decide every class.
>
> **Picture:** the bank's rule book on the counter.

**Functional**
1. Open wallets; top up from the bank; transfer wallet to wallet; check balance; see a statement.
2. Fees per transfer (pluggable: free, 1% with a minimum, flat).
3. A daily send limit per account (₹10,000 in the demo); exactly the limit is allowed.
4. Reverse (refund) a transfer, including its fee, at most once; fails if the receiver no longer has the money.
5. Frozen accounts can neither send nor receive.
6. Every call is idempotent by key.

**Non-functional**
- Correct under concurrency: no lost updates, no negative user balances, no deadlocks.
- Auditable: the ledger is append-only and always sums to zero; balances can be recomputed from it.
- Extensible: new fee rules, new transaction kinds, notifications without touching the core.

**Out of scope (say so):** KYC, multi-currency, interest, persistence (we keep it in memory but design as if each method were one database transaction).

## 3. Entities and responsibilities
> **In one line:** a `Wallet` service orchestrates; `Account` holds state and a lock; `Txn`/`Entry` are immutable facts; policies and listeners plug in.
>
> **Picture:** the clerk (service), the drawers (accounts), the cash book (ledger) and the rate card (fee policy).

| Class | Responsibility |
|---|---|
| `Wallet` | API: `open`, `topUp`, `transfer`, `reverse`, `balance`, `statement`; enforces rules; owns idempotency and the ledger |
| `Account` | id, status, cached balance, per-day sent totals, its own `ReentrantLock` |
| `Txn` (record) | immutable: id, kind, entries, reversed txn id, time |
| `Entry` (record) | immutable: account id, signed amount |
| `FeePolicy` (interface) | strategy: `fee(amount)` |
| `Listener` (interface) | observer: `posted(txn)` |
| `Result` (record) | what callers receive: txn id and fee |
| `WalletException` | business rule violations |

## 4. Class diagram
> **In one line:** one service, a map of accounts, an append-only ledger, two plug-in interfaces.
>
> **Picture:** a hub with spokes.

```text
+-------------------------------------------+        uses        +-------------------+
| Wallet                                    |------------------->| <<interface>>     |
|-------------------------------------------|                    | FeePolicy         |
| accounts: Map<String, Account>            |                    | fee(amount): long |
| ledger: List<Txn>  (append-only)          |                    +-------------------+
| idem: Map<String, {fingerprint, Result}>  |      notifies      +-------------------+
| reversed: Set<String>                     |------------------->| <<interface>>     |
| feePolicy, dailyLimit, clock              |                    | Listener          |
|-------------------------------------------|                    | posted(Txn)       |
| topUp(to, amt, key): Result               |                    +-------------------+
| transfer(from, to, amt, key): Result      |
| reverse(txnId, key): Result               |   1      *  +-------------------------+
| balance(id), statement(id)                |<>---------->| Account                 |
| -once(key, fp, action)  -post(...)        |             | id, status, balance     |
+-------------------------------------------+             | lock: ReentrantLock     |
              | 1                                          | sentPerDay: Map         |
              | *                                          +-------------------------+
        +-----------------------------+  1   2..*  +---------------------+
        | Txn (record)                |<>--------->| Entry (record)      |
        | id, kind, entries, reverses |            | account, amount     |
        +-----------------------------+            +---------------------+
```

## 5. APIs
> **In one line:** every write takes an idempotency key; amounts are positive paise.
>
> **Picture:** the counter's order form with a ticket number.

| Method | Rules | Errors |
|---|---|---|
| `open(id)` | unique id | exists |
| `topUp(to, amount, key)` | amount > 0; target not frozen | non-positive amount, frozen, unknown account |
| `transfer(from, to, amount, key)` | from ≠ to; balance ≥ amount + fee; today's sent + amount ≤ limit; neither frozen | insufficient funds, daily limit, frozen, same account |
| `reverse(txnId, key)` | only transfers; at most once; receiver (and fee account) entries are undone | already reversed, not a transfer, insufficient funds |
| `balance(id)`, `statement(id)` | read under the account lock / ledger lock | unknown account |

## 6. The key design decisions
> **In one line:** integers, a ledger, idempotency, lock order; each one prevents a famous production bug.
>
> **Picture:** four locks on the vault door.

1. **Integer paise, not `double`.** `0.1 + 0.2 != 0.3` in binary floating point; with `long` paise, ₹10.10 is exactly 1010. (`BigDecimal` also works, but needs `compareTo`, not `equals`, because `2.0` and `2.00` aren't `equals`.)
2. **Double-entry ledger.** A transfer of ₹200 with a ₹2 fee posts three entries: asha −202, ravi +200, FEES +2 (sum 0). If any code path "creates" money, the sum check fails at once. Balances are a cache of the ledger; an audit job recomputes them.
3. **Idempotency keys with a fingerprint.** Mobile networks time out after the server succeeded; the app retries. The first request stores `{fingerprint, result}` under the key; a retry gets the same result; the same key with a *different* request is an error (a client bug). A *failed* first attempt removes the key so the user can retry. Concurrent duplicates: the first reserves the key with `putIfAbsent`, the rest wait for its result.
4. **Lock all touched accounts, in sorted id order.** Transfer A→B locks A then B; B→A also locks A then B. No circle of waiting is possible, so no deadlock (backend Day 23 shows the database version).
5. **Reversal is a new transaction**, never an edit. The ledger stays append-only and auditable; a set of reversed ids makes it at-most-once.
6. **Strategy for fees, observer for notifications, injected clock** for limits and tests.

## 7. The full program
> **In one line:** the wallet, a demo with a retry, an overspend and a refund, 15 tests and 6 mutants.
>
> **Picture:** a mini payments company on one page.

```java
import java.util.*;                                                    // collections
import java.util.concurrent.*;                                         // executors, ConcurrentHashMap
import java.util.concurrent.atomic.*;                                  // AtomicLong
import java.util.concurrent.locks.*;                                   // ReentrantLock
import java.util.function.*;                                           // Supplier, Predicate

public class DigitalWalletLld {                                        // Day 21: digital wallet with a double-entry ledger
    enum Status { ACTIVE, FROZEN }                                     // account state
    enum Kind { TOP_UP, TRANSFER, REVERSAL }                           // what a transaction is
    record Entry(String account, long amount) {}                       // + credit, - debit, in paise
    record Txn(String id, Kind kind, List<Entry> entries, String reverses, long at) {} // immutable ledger record
    record Result(String txnId, long fee) {}                           // what callers get back
    static class WalletException extends RuntimeException { WalletException(String m) { super(m); } } // business errors

    static class Account {                                             // one wallet
        final String id; volatile Status status = Status.ACTIVE;       // identity and state
        long balance;                                                  // cached sum of entries, guarded by lock
        final ReentrantLock lock = new ReentrantLock();                // row lock
        final Map<Long, Long> sentPerDay = new HashMap<>();            // day -> paise sent, guarded by lock
        Account(String id) { this.id = id; }                           // constructor
    }

    interface FeePolicy { long fee(long amount); }                     // strategy: how much the sender pays extra
    static FeePolicy noFee() { return a -> 0; }                        // free transfers
    static FeePolicy percent(long basisPoints, long min) { return a -> Math.max(min, a * basisPoints / 10_000); } // e.g. 1% with a minimum
    interface Listener { void posted(Txn t); }                         // observer: notifications, analytics

    static class Wallet {                                              // the service
        static final String BANK = "SYS:BANK", FEES = "SYS:FEES";      // system accounts (may go negative: money entering the system)
        final Map<String, Account> accounts = new ConcurrentHashMap<>(); // id -> account
        final List<Txn> ledger = Collections.synchronizedList(new ArrayList<>()); // append-only
        final Map<String, Object[]> idem = new ConcurrentHashMap<>();  // idempotency key -> {request fingerprint, result}
        final Set<String> reversed = ConcurrentHashMap.newKeySet();    // transactions already reversed
        final List<Listener> listeners = new CopyOnWriteArrayList<>(); // observers
        final AtomicLong seq = new AtomicLong();                       // txn ids
        FeePolicy feePolicy = noFee();                                 // pluggable
        long dailyLimit = 1_000_000;                                   // ₹10,000 per day per sender, in paise
        LongSupplier clock = System::currentTimeMillis;                // injectable time
        Wallet() { accounts.put(BANK, new Account(BANK)); accounts.put(FEES, new Account(FEES)); } // system accounts

        Account open(String id) { Account a = new Account(id); if (accounts.putIfAbsent(id, a) != null) throw new WalletException("exists: " + id); return a; }
        Account acc(String id) { Account a = accounts.get(id); if (a == null) throw new WalletException("no account: " + id); return a; }
        long balance(String id) { Account a = acc(id); a.lock.lock(); try { return a.balance; } finally { a.lock.unlock(); } }
        void freeze(String id) { acc(id).status = Status.FROZEN; }    // compliance hold

        Result topUp(String to, long amount, String key) {             // money from the bank into a wallet
            return once(key, "TOPUP|" + to + "|" + amount, () -> post(Kind.TOP_UP, null, List.of(new Entry(BANK, -amount), new Entry(to, amount)), BANK, to, amount, 0, false));
        }
        Result transfer(String from, String to, long amount, String key) { // wallet to wallet
            if (from.equals(to)) throw new WalletException("same account");
            return once(key, "XFER|" + from + "|" + to + "|" + amount, () -> {
                long fee = feePolicy.fee(amount);                      // strategy
                List<Entry> es = new ArrayList<>(List.of(new Entry(from, -(amount + fee)), new Entry(to, amount))); // sender pays the fee
                if (fee > 0) es.add(new Entry(FEES, fee));             // fee income
                return post(Kind.TRANSFER, null, es, from, to, amount, fee, true);
            });
        }
        Result reverse(String txnId, String key) {                     // undo a transfer by posting the opposite entries
            return once(key, "REV|" + txnId, () -> {
                Txn t; synchronized (ledger) { t = ledger.stream().filter(x -> x.id().equals(txnId)).findFirst().orElseThrow(() -> new WalletException("no txn " + txnId)); }
                if (t.kind() != Kind.TRANSFER) throw new WalletException("only transfers can be reversed");
                if (!markReversed(txnId)) throw new WalletException("already reversed " + txnId);
                List<Entry> opp = new ArrayList<>(); for (Entry e : t.entries()) opp.add(new Entry(e.account(), -e.amount())); // mirror image
                try { return post(Kind.REVERSAL, txnId, opp, null, null, 0, 0, true); } catch (RuntimeException e) { reversed.remove(txnId); throw e; } // allow a later retry
            });
        }
        boolean markReversed(String id) { return reversed.add(id); }  // at most once

        Result once(String key, String fingerprint, Supplier<Result> action) { // idempotency: same key + same request = same result
            Object[] prev = idem.get(key);                             // fast path
            if (prev == null) {                                        // first time: reserve the key
                Object[] mine = { fingerprint, null }; prev = idem.putIfAbsent(key, mine);
                if (prev == null) {                                    // we own the key
                    try { Result r = action.get(); synchronized (mine) { mine[1] = r; mine.notifyAll(); } return r; }
                    catch (RuntimeException e) { idem.remove(key, mine); synchronized (mine) { mine.notifyAll(); } throw e; } // failures may be retried with the same key
                }
            }
            if (!prev[0].equals(fingerprint)) throw new WalletException("idempotency key reused with a different request");
            synchronized (prev) { while (prev[1] == null && idem.get(key) == prev) try { prev.wait(50); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw new WalletException("interrupted"); } }
            if (prev[1] == null) return once(key, fingerprint, action); // the first attempt failed: try ourselves
            return (Result) prev[1];                                   // replay the stored result
        }

        List<Account> lockOrder(List<Entry> es) {                      // every account touched, sorted by id: no deadlock cycles
            TreeMap<String, Account> m = new TreeMap<>(); for (Entry e : es) m.put(e.account(), acc(e.account())); return new ArrayList<>(m.values());
        }
        Result post(Kind kind, String reverses, List<Entry> es, String from, String to, long amount, long fee, boolean checkFunds) {
            if (kind != Kind.REVERSAL && amount <= 0) throw new WalletException("amount must be positive");
            long sum = 0; for (Entry e : es) sum += e.amount(); if (sum != 0) throw new WalletException("unbalanced"); // double-entry invariant
            List<Account> locks = lockOrder(es); List<Account> held = new ArrayList<>(); // lock in id order
            try {
                for (Account a : locks) { a.lock.lockInterruptibly(); held.add(a); } // interruptible so stuck threads can be cancelled
                for (Entry e : es) { Account a = acc(e.account()); if (a.status == Status.FROZEN) throw new WalletException("frozen: " + a.id); }
                if (checkFunds) for (Entry e : es) {                    // no user wallet may go negative
                    Account a = acc(e.account()); if (a.id.startsWith("SYS:") || e.amount() >= 0) continue;
                    if (!hasFunds(a, -e.amount())) throw new WalletException("insufficient funds in " + a.id);
                }
                long day = clock.getAsLong() / 86_400_000L;            // limits per calendar day (UTC here; IST in production)
                if (kind == Kind.TRANSFER) { Account f = acc(from); long sent = f.sentPerDay.getOrDefault(day, 0L); if (overLimit(sent, amount)) throw new WalletException("daily limit"); f.sentPerDay.put(day, sent + amount); }
                for (Entry e : es) acc(e.account()).balance += e.amount(); // apply all entries together, under all locks
                Txn t = new Txn("T" + seq.incrementAndGet(), kind, List.copyOf(es), reverses, clock.getAsLong()); ledger.add(t);
                for (Listener l : listeners) l.posted(t);              // notify (in production: after commit, via an outbox)
                return new Result(t.id(), fee);
            } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw new WalletException("interrupted"); }
            finally { for (int i = held.size() - 1; i >= 0; i--) held.get(i).lock.unlock(); }
        }
        boolean hasFunds(Account a, long need) { return a.balance >= need; } // exact balance is allowed
        boolean overLimit(long sentToday, long amount) { return sentToday + amount > dailyLimit; } // exactly the limit is allowed
        long ledgerSum() { long s = 0; synchronized (ledger) { for (Txn t : ledger) for (Entry e : t.entries()) s += e.amount(); } return s; }
        long recomputed(String id) { long s = 0; synchronized (ledger) { for (Txn t : ledger) for (Entry e : t.entries()) if (e.account().equals(id)) s += e.amount(); } return s; }
        List<String> statement(String id) { List<String> out = new ArrayList<>(); synchronized (ledger) { for (Txn t : ledger) for (Entry e : t.entries()) if (e.account().equals(id)) out.add(t.id() + " " + t.kind() + " " + (e.amount() > 0 ? "+" : "") + e.amount()); } return out; }
    }

    // ---------- mutants: each one breaks one rule ----------
    static class Overdraft extends Wallet { boolean hasFunds(Account a, long need) { return a.balance + 1 >= need; } }           // lets you go 1 paisa negative
    static class LimitOffByOne extends Wallet { boolean overLimit(long s, long a) { return s + a >= dailyLimit; } }               // rejects exactly the limit
    static class NoIdempotency extends Wallet { Result once(String k, String f, Supplier<Result> a) { return a.get(); } }       // retries double-charge
    static class ReverseTwice extends Wallet { boolean markReversed(String id) { reversed.add(id); return true; } }              // can undo twice
    static class RequestOrderLocks extends Wallet { List<Account> lockOrder(List<Entry> es) { LinkedHashMap<String, Account> m = new LinkedHashMap<>(); for (Entry e : es) m.put(e.account(), acc(e.account())); return new ArrayList<>(m.values()); } } // A->B and B->A can deadlock
    static class FeeVanishes extends Wallet { Result transfer(String from, String to, long amount, String key) { long fee = feePolicy.fee(amount); return once(key, "X" + from + to + amount, () -> post0(from, to, amount, fee)); }
        Result post0(String from, String to, long amount, long fee) { acc(from).lock.lock(); acc(to).lock.lock(); try { acc(from).balance -= amount + fee; acc(to).balance += amount; ledger.add(new Txn("T" + seq.incrementAndGet(), Kind.TRANSFER, List.of(new Entry(from, -amount - fee), new Entry(to, amount)), null, 0)); return new Result("T" + seq.get(), fee); } finally { acc(to).lock.unlock(); acc(from).lock.unlock(); } } } // money disappears

    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (WalletException e) { return true; } }
    static final ThreadFactory DAEMON = r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }; // stuck threads can't keep the JVM alive
    static final Map<String, Predicate<Supplier<Wallet>>> TESTS = new LinkedHashMap<>();
    static Wallet two(Supplier<Wallet> f, long a, long b) { Wallet w = f.get(); w.clock = () -> 0; w.open("A"); w.open("B"); if (a > 0) w.topUp("A", a, "seedA"); if (b > 0) w.topUp("B", b, "seedB"); return w; }
    static {
        TESTS.put("top-up and transfer move money", f -> { Wallet w = two(f, 500, 0); w.transfer("A", "B", 200, "k1"); return w.balance("A") == 300 && w.balance("B") == 200; });
        TESTS.put("can spend the exact balance, not 1 paisa more", f -> { Wallet w = two(f, 500, 0); boolean over = throwsIt(() -> w.transfer("A", "B", 501, "k1")); w.transfer("A", "B", 500, "k2"); return over && w.balance("A") == 0; });
        TESTS.put("ledger always sums to zero", f -> { Wallet w = two(f, 500, 100); w.feePolicy = percent(100, 5); w.transfer("A", "B", 200, "k1"); w.transfer("B", "A", 50, "k2"); return w.ledgerSum() == 0; });
        TESTS.put("fee charged to sender and credited to FEES", f -> { Wallet w = two(f, 1000, 0); w.feePolicy = percent(100, 5); Result r = w.transfer("A", "B", 200, "k1"); return r.fee() == 5 && w.balance("A") == 795 && w.balance(Wallet.FEES) == 5 && w.ledgerSum() == 0; });
        TESTS.put("same key, same request: charged once, same txn id", f -> { Wallet w = two(f, 500, 0); Result a = w.transfer("A", "B", 100, "k1"), b = w.transfer("A", "B", 100, "k1"); return a.txnId().equals(b.txnId()) && w.balance("A") == 400; });
        TESTS.put("same key, different request: rejected", f -> { Wallet w = two(f, 500, 0); w.transfer("A", "B", 100, "k1"); return throwsIt(() -> w.transfer("A", "B", 999, "k1")) && w.balance("A") == 400; });
        TESTS.put("failed request can be retried with the same key", f -> { Wallet w = two(f, 50, 0); boolean failed = throwsIt(() -> w.transfer("A", "B", 100, "k1")); w.topUp("A", 100, "more"); w.transfer("A", "B", 100, "k1"); return failed && w.balance("B") == 100; });
        TESTS.put("daily limit: exactly the limit is fine, 1 more is not", f -> { Wallet w = two(f, 3_000_000, 0); w.transfer("A", "B", 1_000_000, "k1"); boolean blocked = throwsIt(() -> w.transfer("A", "B", 1, "k2")); w.clock = () -> 86_400_000L; w.transfer("A", "B", 1, "k3"); return blocked && w.balance("B") == 1_000_001; });
        TESTS.put("reversal restores balances, only once", f -> { Wallet w = two(f, 500, 1000); Result r = w.transfer("A", "B", 200, "k1"); w.reverse(r.txnId(), "r1"); boolean twice = throwsIt(() -> w.reverse(r.txnId(), "r2")); return w.balance("A") == 500 && w.balance("B") == 1000 && twice && w.ledgerSum() == 0; }); // B could afford a second reversal: the rule must stop it
        TESTS.put("reversal fails if receiver already spent it", f -> { Wallet w = two(f, 500, 0); w.open("C"); Result r = w.transfer("A", "B", 200, "k1"); w.transfer("B", "C", 200, "k2"); return throwsIt(() -> w.reverse(r.txnId(), "r1")) && w.balance("A") == 300; });
        TESTS.put("frozen accounts can't send or receive", f -> { Wallet w = two(f, 500, 500); w.freeze("B"); return throwsIt(() -> w.transfer("A", "B", 1, "k1")) && throwsIt(() -> w.transfer("B", "A", 1, "k2")) && w.balance("A") == 500; });
        TESTS.put("bad input rejected", f -> { Wallet w = two(f, 500, 0); return throwsIt(() -> w.transfer("A", "B", 0, "k1")) && throwsIt(() -> w.transfer("A", "A", 5, "k2")) && throwsIt(() -> w.transfer("A", "Z", 5, "k3")) && throwsIt(() -> w.topUp("A", -5, "k4")); });
        TESTS.put("cached balances match the ledger", f -> { Wallet w = two(f, 900, 300); w.transfer("A", "B", 250, "k1"); w.transfer("B", "A", 75, "k2"); return w.balance("A") == w.recomputed("A") && w.balance("B") == w.recomputed("B"); });
        TESTS.put("concurrent duplicates with one key charge once", f -> { Wallet w = two(f, 1000, 0); ExecutorService ex = Executors.newFixedThreadPool(8, DAEMON); List<Future<Result>> fs = new ArrayList<>(); for (int i = 0; i < 8; i++) fs.add(ex.submit(() -> w.transfer("A", "B", 100, "same"))); try { Set<String> ids = new HashSet<>(); for (Future<Result> x : fs) ids.add(x.get(5, TimeUnit.SECONDS).txnId()); return ids.size() == 1 && w.balance("A") == 900; } catch (Exception e) { return false; } finally { ex.shutdownNow(); } });
        TESTS.put("8 threads of opposite transfers: no deadlock, money conserved", f -> { Wallet w = two(f, 100_000, 100_000); w.dailyLimit = Long.MAX_VALUE; ExecutorService ex = Executors.newFixedThreadPool(8, DAEMON); AtomicInteger k = new AtomicInteger(); List<Future<?>> fs = new ArrayList<>();
            for (int t = 0; t < 8; t++) { boolean ab = t % 2 == 0; fs.add(ex.submit(() -> { for (int i = 0; i < 2000; i++) { try { if (ab) w.transfer("A", "B", 3, "c" + k.incrementAndGet()); else w.transfer("B", "A", 3, "c" + k.incrementAndGet()); } catch (WalletException e) { } } })); }
            try { for (Future<?> x : fs) x.get(3, TimeUnit.SECONDS); return w.balance("A") + w.balance("B") == 200_000 && w.ledgerSum() == 0 && w.balance("A") == w.recomputed("A"); } catch (Exception e) { return false; } finally { ex.shutdownNow(); } });
    }
    static int failures(Supplier<Wallet> f, boolean print) {
        int bad = 0; for (var t : TESTS.entrySet()) { boolean ok; try { ok = t.getValue().test(f); } catch (RuntimeException e) { ok = false; } if (!ok) bad++; if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); } return bad;
    }

    public static void main(String[] args) {
        Wallet w = new Wallet(); w.clock = () -> 0; w.feePolicy = percent(100, 5);       // 1% fee, at least 5 paise
        w.listeners.add(t -> System.out.println("  notify: " + t.id() + " " + t.kind() + " " + t.entries()));
        w.open("asha"); w.open("ravi");                                                // two users
        w.topUp("asha", 50_000, "upi-001");                                            // ₹500
        Result r = w.transfer("asha", "ravi", 20_000, "pay-42");                       // ₹200 + 1% fee
        Result again = w.transfer("asha", "ravi", 20_000, "pay-42");                   // the app retries after a timeout
        System.out.println("retry returned " + again.txnId() + " (same as " + r.txnId() + "), asha=" + w.balance("asha") + " ravi=" + w.balance("ravi") + " fees=" + w.balance(Wallet.FEES));
        System.out.println("overspend: " + (throwsIt(() -> w.transfer("asha", "ravi", 30_000, "pay-43")) ? "rejected (insufficient funds)" : "ALLOWED"));
        w.reverse(r.txnId(), "rev-42");                                                // support refunds the payment, fee included
        System.out.println("after reversal asha=" + w.balance("asha") + " ravi=" + w.balance("ravi") + " fees=" + w.balance(Wallet.FEES) + " ledgerSum=" + w.ledgerSum());
        System.out.println("statement asha: " + w.statement("asha"));
        System.out.println("tests on the real design:");
        int bad = failures(Wallet::new, true); System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed");
        System.out.println("mutants (each must be killed):");
        Map<String, Supplier<Wallet>> m = new LinkedHashMap<>();
        m.put("overdraft by 1 paisa", Overdraft::new); m.put("daily limit off by one", LimitOffByOne::new); m.put("idempotency ignored", NoIdempotency::new);
        m.put("reversal allowed twice", ReverseTwice::new); m.put("locks in request order", RequestOrderLocks::new); m.put("fee never credited", FeeVanishes::new);
        for (var e : m.entrySet()) System.out.println("  " + e.getKey() + ": " + (failures(e.getValue(), false) > 0 ? "killed" : "SURVIVED"));
    }
}
```

Real output (JDK 21):

```text
  notify: T1 TOP_UP [Entry[account=SYS:BANK, amount=-50000], Entry[account=asha, amount=50000]]
  notify: T2 TRANSFER [Entry[account=asha, amount=-20200], Entry[account=ravi, amount=20000], Entry[account=SYS:FEES, amount=200]]
retry returned T2 (same as T2), asha=29800 ravi=20000 fees=200
overspend: rejected (insufficient funds)
  notify: T3 REVERSAL [Entry[account=asha, amount=20200], Entry[account=ravi, amount=-20000], Entry[account=SYS:FEES, amount=-200]]
after reversal asha=50000 ravi=0 fees=0 ledgerSum=0
statement asha: [T1 TOP_UP +50000, T2 TRANSFER -20200, T3 REVERSAL +20200]
tests on the real design:
  pass  top-up and transfer move money
  pass  can spend the exact balance, not 1 paisa more
  pass  ledger always sums to zero
  pass  fee charged to sender and credited to FEES
  pass  same key, same request: charged once, same txn id
  pass  same key, different request: rejected
  pass  failed request can be retried with the same key
  pass  daily limit: exactly the limit is fine, 1 more is not
  pass  reversal restores balances, only once
  pass  reversal fails if receiver already spent it
  pass  frozen accounts can't send or receive
  pass  bad input rejected
  pass  cached balances match the ledger
  pass  concurrent duplicates with one key charge once
  pass  8 threads of opposite transfers: no deadlock, money conserved
  15/15 passed
mutants (each must be killed):
  overdraft by 1 paisa: killed
  daily limit off by one: killed
  idempotency ignored: killed
  reversal allowed twice: killed
  locks in request order: killed
  fee never credited: killed
```

## 8. How the built-in pieces work inside
> **In one line:** the program leans on four JDK classes; know what each does internally and what it costs.
>
> **Picture:** opening the bonnet to see the engine parts.

| JDK piece | What it does inside | Cost |
|---|---|---|
| `ConcurrentHashMap.putIfAbsent(k, v)` | finds the bin by hash; an empty bin is filled with a CAS (compare-and-set) without locking; a non-empty bin is locked with `synchronized` on its first node while the list/tree is checked and updated. So "check and insert" is one atomic step per key. | O(1) average, O(log n) for a treeified bin |
| `ReentrantLock` | built on `AbstractQueuedSynchronizer`: an `int state` changed by CAS (0 → 1 to acquire), an owner thread, and a FIFO queue of parked waiters; re-entrant locks increment `state`; `lockInterruptibly` lets a waiting thread be cancelled. | uncontended: one CAS; contended: park/unpark |
| `TreeMap` (in `lockOrder`) | a red-black tree; iteration is in sorted key order, which gives the global lock order | O(k log k) for k accounts (k ≤ 3 here) |
| `CopyOnWriteArrayList` (listeners) | every add copies the array; iteration reads a snapshot without locks | add O(n), iterate O(n) with no locking: perfect for rarely changed listener lists |
| `Collections.synchronizedList` (ledger) | wraps every method in `synchronized (mutex)`; **iteration is not covered**, so the code wraps loops in `synchronized (ledger)` itself | O(1) append |

A miniature of the `ReentrantLock` idea, spinning instead of queueing:

```java
import java.util.concurrent.atomic.*;                                  // AtomicInteger for CAS

public class MiniLock {                                                // the idea inside ReentrantLock, without the queue
    static final class SpinLock {                                      // state 0 = free, 1 = held
        final AtomicInteger state = new AtomicInteger();               // AQS keeps an int "state" too
        volatile Thread owner;                                         // who holds it
        int holds;                                                     // re-entrant count (only touched by the owner)
        void lock() {                                                  // acquire
            Thread me = Thread.currentThread();                        // caller
            if (owner == me) { holds++; return; }                      // re-entrant: the owner may lock again
            while (!state.compareAndSet(0, 1)) Thread.onSpinWait();    // CAS 0 -> 1; real AQS parks the thread in a FIFO queue instead of spinning
            owner = me; holds = 1;                                     // we own it
        }
        void unlock() {                                                // release
            if (owner != Thread.currentThread()) throw new IllegalMonitorStateException(); // only the owner may unlock
            if (--holds == 0) { owner = null; state.set(0); }          // last unlock frees it (AQS then unparks the next waiter)
        }
    }
    public static void main(String[] args) throws Exception {
        SpinLock l = new SpinLock(); long[] balance = { 0 };            // shared balance guarded by l
        Thread[] ts = new Thread[4];                                    // 4 threads
        for (int i = 0; i < 4; i++) { ts[i] = new Thread(() -> { for (int k = 0; k < 100_000; k++) { l.lock(); try { l.lock(); try { balance[0]++; } finally { l.unlock(); } } finally { l.unlock(); } } }); ts[i].start(); }
        for (Thread t : ts) t.join();                                   // wait
        System.out.println("balance = " + balance[0] + " (expected 400000; re-entrant locking worked)");
    }
}
```

Real output (JDK 21):

```text
balance = 400000 (expected 400000; re-entrant locking worked)
```

Why the real lock queues instead of spinning: spinning burns CPU while waiting; AQS parks waiting threads (they sleep) and the unlocking thread unparks the first in the queue, which also gives (optional) fairness.

## 9. Dry run of the demo
> **In one line:** a top-up, a transfer with a fee, a retried request, a rejected overspend and a full refund.
>
> **Picture:** the cash book filling up line by line.

| Step | Call | Entries posted | asha | ravi | FEES | Ledger sum |
|---|---|---|---|---|---|---|
| 1 | `topUp(asha, 50000, upi-001)` | BANK −50000, asha +50000 | 50000 | 0 | 0 | 0 |
| 2 | `transfer(asha, ravi, 20000, pay-42)` | fee = max(5, 20000 × 100 / 10000) = 200 → asha −20200, ravi +20000, FEES +200 | 29800 | 20000 | 200 | 0 |
| 3 | same call again (retry) | none: key `pay-42` with the same fingerprint returns T2 | 29800 | 20000 | 200 | 0 |
| 4 | `transfer(asha, ravi, 30000, pay-43)` | none: needs 30300 > 29800 → insufficient funds; key released | 29800 | 20000 | 200 | 0 |
| 5 | `reverse(T2, rev-42)` | asha +20200, ravi −20000, FEES −200 | 50000 | 0 | 0 | 0 |

`SYS:BANK` ends at −50000: it represents money that entered the system from outside, so system accounts are allowed to be negative.

## 10. Concurrency
> **In one line:** every posting holds the locks of all accounts it touches, taken in sorted order, so checks and updates are atomic and deadlock-free.
>
> **Picture:** two people needing the same two keys always pick up the red key first.

- **Atomic check-then-act:** "balance ≥ amount" and "balance −= amount" happen under the same lock, so two concurrent ₹300 transfers from a ₹500 wallet can't both pass.
- **Deadlock freedom:** the `RequestOrderLocks` mutant locks in request order; the 8-thread test of A→B against B→A then hangs and is caught by the 3-second timeout.
- **Idempotency races:** 8 threads send the same key at once; `putIfAbsent` lets exactly one run, the others wait on the reserved slot and return its result (test: one txn id, charged once).
- **Lock scope:** listeners run inside the locks here for simplicity; in production, publish through an outbox after commit so a slow email can't hold account locks.
- **In a database:** the same design is `SELECT ... FOR UPDATE` on both account rows ordered by id, inserts of entry rows, and a unique index on `idempotency_key` (the insert of the key row is the `putIfAbsent`).

## 11. Extensibility: likely follow-ups
> **In one line:** most follow-ups are a new policy, a new transaction kind or a new listener.
>
> **Picture:** sockets on the wall for new appliances.

| Follow-up | Change |
|---|---|
| Cashback | a `TOP_UP`-like transaction from `SYS:PROMO` after a transfer, triggered by a listener |
| Multi-currency | `Money(amountMinor, currency)`; one ledger per currency, FX as a transaction with entries in two currencies via an FX account |
| Holds (authorise then capture) | a `HOLD` account per wallet: authorise moves money wallet → hold; capture moves hold → merchant; void moves it back |
| Per-user limits by KYC level | `LimitPolicy` strategy keyed by KYC tier |
| Scheduled payments | a scheduler (Day 19 HLD) calls `transfer` with key `schedule-id:run-date` |
| Partial refunds | reversal with an amount ≤ original minus already-refunded, tracked per txn |
| Statements by date range | index entries per account by time; in a DB, `(account_id, created_at)` index |

## 12. Common mistakes
> **In one line:** these lose real money.
>
> **Picture:** cracks in the vault floor.

1. `double` for money.
2. Updating a `balance` column with no ledger, so nothing can be audited or recomputed.
3. Read balance, check, then write without a lock or version (lost update, overdraft).
4. Locking in request order (deadlocks under load).
5. No idempotency key, or keys without a fingerprint (a reused key silently returns the wrong result).
6. Storing the key only after success, so concurrent duplicates both run.
7. Editing or deleting ledger rows for refunds.
8. Forgetting the fee in a reversal (FEES keeps money the user was refunded).
9. Off-by-one limits (`>=` vs `>`).
10. Sending notifications inside the money transaction.

## 13. Every-corner checklist
> **In one line:** tick each one before saying "done" in the interview.
>
> **Picture:** the pre-flight list.

- [ ] Money in integer minor units; no negative or zero amounts.
- [ ] Every transaction's entries sum to zero; system accounts named and allowed negative.
- [ ] Exact balance spendable; 1 paisa more rejected.
- [ ] Daily limit: exactly the limit allowed; reset by day; time zone of "day" stated.
- [ ] Idempotency: same key same request → same result; different request → error; failure → key released; concurrent duplicates → one execution.
- [ ] Reversal: only transfers, at most once, includes the fee, fails cleanly if funds are gone.
- [ ] Frozen accounts blocked both ways.
- [ ] Locks: all touched accounts, sorted order, released in `finally`.
- [ ] Cached balances equal the recomputed ledger.
- [ ] Notifications outside the critical section (outbox) in production.

## 14. Interview questions with answers
> **In one line:** what interviewers ask after you show the class diagram.
>
> **Picture:** the follow-up round.

1. **Why double-entry?** It makes "money only moves" a checkable invariant (sum of entries = 0), gives a full audit trail, and lets balances be recomputed.
2. **How do you stop double charges on retries?** An idempotency key per request stored atomically (`putIfAbsent` / unique index) with a fingerprint and the result.
3. **How do you prevent deadlocks in transfers?** Lock every involved account in a global order (sorted ids).
4. **Optimistic or pessimistic locking for wallets?** Pessimistic row locks for short transfers on possibly hot accounts; optimistic with retry also works when conflicts are rare. Either way the check and the update must be atomic.
5. **How do you refund?** Post a reversal transaction with opposite entries, at most once; never edit history.
6. **Where do fees go?** Into a fee account as a third entry, so the ledger still sums to zero.
7. **Why can `SYS:BANK` be negative?** It mirrors money that came from outside the system; its negative balance equals the total money held in wallets.
8. **How would you scale this?** Shard accounts by id; cross-shard transfers become a saga or a two-phase process with a holding account; keep the ledger per shard.
9. **What does `ConcurrentHashMap.putIfAbsent` guarantee?** Atomic check-and-insert per key: only one caller sees `null`.
10. **What if the listener throws?** In this demo it would abort the posting; in production, publish events after commit via an outbox and retry delivery separately.

## 15. Scenario-based questions
> **In one line:** production stories with the fix.
>
> **Picture:** the on-call diary.

1. **A user is charged twice after a network timeout.** The app generated a new key on retry. Generate the key once per user action and reuse it on retries; the server must store keys before acting.
2. **Finance finds total wallet balances ≠ −`SYS:BANK`.** Some code path changed `balance` without a ledger entry. Run the recompute job, find the account whose cached balance differs, add the sum-to-zero assertion in `post`.
3. **Thread dumps show transfers blocked forever at peak.** Locks taken in request order: A→B and B→A deadlock. Sort locks; add lock timeouts and alerting.
4. **A refund made the fee account negative.** Fee refunds are expected; decide the policy (refund fee or not) explicitly and test it.
5. **Users in India hit the daily limit at 5:30 AM.** "Day" computed in UTC. Use the business time zone (Asia/Kolkata) for limit windows.
6. **Support reverses a payment twice by double-clicking.** Reversal not at-most-once. Track reversed ids (unique constraint on `reverses`), and use an idempotency key per click.
7. **A slow SMS provider makes transfers take 3 s.** Notifications inside the locks. Move them to an outbox processed after commit.

## 16. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the sticky note on the vault door.

- Paise in `long`; every transaction's entries sum to 0; balances are a cache of the ledger.
- Every write: idempotency key + fingerprint, reserved with `putIfAbsent`, released on failure.
- Lock every touched account, sorted by id; check and update under the locks.
- Fees = third entry to `SYS:FEES`; reversal = opposite entries, at most once.
- Limits and frozen checks are explicit rules with exact boundaries; clock injected.
- Notify after commit (outbox).
