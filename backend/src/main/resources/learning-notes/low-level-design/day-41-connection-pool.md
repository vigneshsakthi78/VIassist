# Day 41: Design a Database Connection Pool (like HikariCP: a fixed maximum of connections; borrow and return; a FIFO queue of waiters with a timeout; LIFO reuse of idle connections; a ping only for connections idle a while; retirement at a maximum lifetime; idle eviction that stops at minIdle; leak reports; broken and double returns; fail fast when the database is down; a list-scanning model on 2,000 random runs; 8 real threads where check-then-create opened up to 8 connections for a maximum of 4 and lent one connection to two threads hundreds of thousands of times; and 8 mutants)

**Goal:** design the object every backend service leans on and few people have written: a **connection pool**. Interviewers ask it as "design a connection pool", "design an object pool" or "design a thread-safe resource pool". The hard parts are not the data structures but the **rules**: never more than `maxSize`, a fair queue when the pool is full, never lending a dead connection, never lending one connection twice, retiring old connections before the database or a firewall kills them, and noticing when a caller forgets to return one. Proved with 12 tests (including 2,000 random runs against an independently written model) and 8 mutants, plus a real-thread race.

**Run:** `java ConnectionPoolLld.java` on JDK 21 (about a second, mostly the random runs) and `java PoolRace.java` (15–20 s; its numbers change every run). **Practice set:** [Day 41 practice problems](day-41-practice-problems.md). Related: [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 40 issue tracker](day-40-issue-tracker-workflow.md) (the same test style), and in the backend track the days on databases and on resilience (timeouts, circuit breakers).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `ConnectionPoolLld` was run 6 more times with identical output (the same md5 each time: 12/12 tests passed, all 8 mutants killed). Times there are plain millisecond numbers on a fake clock, not the real clock, so every run is the same. `PoolRace` uses real threads; the ranges quoted come from 6 runs and **change every run**. How HikariCP itself behaves (its setting names, its housekeeping thread, its sizing advice) is described **as I know it, not run here**.

**Three things learned while building it:**
- **My first versions of two tests were wrong, not the pool.** The "eviction stops at minIdle" test assumed client `a` held `C1`, but the pool had already created `C1` and `C2` as idle connections to reach minIdle 2 before the first borrow, and LIFO lent `C2` first. The "database down" test expected 3 connections in a pool of maximum 2. Both tests now ask the pool who holds what, or expect what the rules give.
- **My random-run checker had a bug of its own.** To test "time can't go backwards" it picked a time earlier than *this* step's clock, which could still be later than the previous call, so the pool correctly accepted it and the checker reported a failure. It now goes back from the previous call's time and expects the error.
- **Every mutant is also caught by the random runs alone**, from 134 of 2,000 runs (`AllowDoubleRelease`: it needs a return of a connection that is idle, not unknown) to 1,410 (`IdleFifo`). The real design failed 0 of 2,000.

---

## 1. Words you need today
> **In one line:** the vocabulary of connection pools.
>
> **Picture:** a library with a few copies of one popular book: you borrow a copy, read, and bring it back; if all copies are out, you wait in line.

| Word | Meaning |
|---|---|
| Connection | an open session to the database (a TCP socket, often TLS, plus a login); slow to open, so it is reused |
| Pool | a set of open connections shared by many threads or requests |
| Borrow (get, acquire, checkout) | take a connection from the pool for one unit of work |
| Return (release, close, checkin) | give it back; with a pool, `conn.close()` usually returns it instead of closing it |
| Idle | open and not borrowed |
| Total | idle + borrowed; must never exceed `maxSize` |
| `maxSize` (maximumPoolSize) | the most connections the pool may have open |
| `minIdle` | the pool tries to keep at least this many open (here: total, the way the program does it) |
| Waiter | a borrower queued because the pool is full |
| Borrow timeout (connectionTimeout) | how long a waiter waits before giving up with an error |
| Validation (ping, `SELECT 1`, `isValid`) | a cheap check that a connection still works |
| Idle timeout | close an idle connection not used for this long |
| Max lifetime | close a connection this old, even if it works, before the database or a firewall cuts it |
| Leak | a borrowed connection never returned; a leak detector reports one held longer than a threshold |
| Broken return | the caller says "this connection failed"; the pool closes it instead of reusing it |
| LIFO / FIFO | last in first out (a stack) / first in first out (a queue) |
| Fail fast | return an error at once instead of waiting, when waiting can't help |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the settings page of a pool library.

**Functional:**
- `borrow(client, now)` returns a connection id, or `WAIT` (queued), or `ERR cannot connect` (there is room to create one but the database is down: fail fast).
- Never more than `maxSize` open connections.
- Waiters are served first come, first served, as soon as a connection is returned; a waiter that reaches its deadline leaves the queue with a timeout.
- Idle connections are reused newest-returned first (LIFO).
- A connection idle at least `validateAfter` is pinged before it is lent; a failed ping closes it and the pool tries the next one.
- A connection older than `maxLifetime` is closed when it is returned or found idle.
- Idle connections unused for `idleTimeout` are closed, oldest first, but not below `minIdle`; the pool tops itself up to `minIdle`.
- A connection held longer than `leakThreshold` is reported once in the log (not closed: the holder may still be using it).
- `release(id, client, broken, now)`: the wrong client and a second return are refused; a broken connection is closed.
- `use(id, client, now)` runs a query on a connection the client holds.
- `stats()`: total, idle, borrowed, waiting, created.

**Non-functional:** every call takes the time, so tests and the model are exact; clear error strings; the same answers on every run; safe under real threads (§10).

**Out of scope (say so):** real JDBC drivers, statement caches, transactions and isolation levels, read replicas, metrics export, configuration reload (several are in the practice set).

## 3. Entities and responsibilities
> **In one line:** a small set of classes, each owning one thing.
>
> **Picture:** the books, the shelf, the borrowing desk and the line of people waiting.

| Class | Owns | Doesn't own |
|---|---|---|
| `Config` (record) | the seven settings; refuses `minIdle > maxSize` or `maxSize < 1` | runtime state |
| `Db` | whether the database is up, and a generation number that a restart increases (old sessions die) | the pool |
| `Conn` | id, created time, generation, last used, borrowed time, holder, "leak reported" | rules |
| `Waiter` (record) | client, since, deadline | which connection it gets |
| `Pool` | idle deque, borrowed map, open map, waiters deque, log, clock; every rule | the database |
| `Model` (tests only) | one flat list of connection records with a status (`idle`, `new`, `busy`), scanned and sorted on every call | anything in production |

## 4. Class diagram and the data flow
> **In one line:** every call first does housekeeping, then its own job.
>
> **Picture:** the librarian tidies the desk (late notices, worn-out books, the waiting line) before serving the next person.

```text
Pool ──owns──► idle:     ArrayDeque<Conn>    front = newest returned (LIFO), back = oldest
     ──owns──► borrowed: LinkedHashMap<id, Conn>  (in borrow order, for leak reports)
     ──owns──► open:     HashMap<id, Conn>   (total = open.size())
     ──owns──► waiters:  ArrayDeque<Waiter>  FIFO
     ──uses──► Db (up, generation)            hooks: respectMax, validateIdle, expireWaiters, fifoWaiters,
                                                     refuseDoubleRelease, enforceLifetime, keepMinIdle, lifoIdle
every call:  advance(now) -> maintain(now) -> the call's own work
maintain:    1 expire waiters  2 close too-old idle  3 evict idle-too-long from the back while total > minIdle
             4 report leaks once  5 serve waiters in order via acquire()  6 create up to minIdle (if db up)
acquire:     take idle (front) -> too old? close, next -> idle >= validateAfter and ping fails? close, next
             -> none left: create if total < maxSize, else null
```

## 5. APIs
> **In one line:** five methods; each takes the time.
>
> **Picture:** the four windows at the library desk, plus the noticeboard.

```java
String borrow(String client, long now)                              // "C3", "WAIT" or "ERR cannot connect"
String use(String id, String client, long now)                      // "query ok" / "query failed" / "ERR b does not hold C1"
String release(String id, String client, boolean broken, long now)  // "ok" / "ERR C1 is not borrowed" / "ERR C1 is held by a, not b"
String tick(long now)                                               // housekeeping only (a real pool runs it on a timer)
String stats()                                                      // "total=2 idle=0 borrowed=2 waiting=0 created=2"
```

A time earlier than the last call throws `IllegalStateException("time went backwards")`; a bad config throws `IllegalArgumentException`.

## 6. The key design decisions
> **In one line:** a hard cap, a fair line, reuse the warmest connection, check only when in doubt, and retire before something else kills it.
>
> **Picture:** a library that never buys more copies than its shelf holds, serves the line in order, and checks a book that sat untouched for a while before lending it.

1. **Count before you create.** The cap is on *total* (idle + borrowed + being created). §10 shows what happens when code checks the count, connects, and only then counts.
2. **Waiters are FIFO.** A returned connection goes straight to the longest-waiting caller; otherwise a caller can starve while newer callers keep winning. The `LifoWaiters` mutant breaks this.
3. **Idle is LIFO.** The newest-returned connection is lent first, so under light load the same few connections are used and the rest stay at the back, unused, until idle eviction closes them. With FIFO every connection is touched in turn, so none ever reaches the idle timeout (the `IdleFifo` mutant: the eviction test fails). HikariCP also prefers recently used connections, as I know it.
4. **Validate only when in doubt.** A ping costs a round trip. A connection used 10 ms ago is almost surely fine, so the pool pings only those idle for at least `validateAfter` (5 s here). HikariCP has a similar short bypass window (about 500 ms by default), as I know it. The trade-off is in the demo: right after a restart, a recently used idle connection would be lent without a ping and fail its first query; the caller then returns it as broken.
5. **Max lifetime below every outside timeout.** Databases, proxies and firewalls close connections they think are idle or old. Retiring them first means the pool, not the network, decides when a connection dies. The usual advice is to set it some seconds or minutes shorter than the shortest such limit, as I know it.
6. **Fail fast when the database is down.** If there is room to create a connection and creating fails, waiting won't help; the caller gets an error now (and the service can show "try later" or trip a circuit breaker). If the pool is full, the caller waits, because a return can help.
7. **Leaks are reported, not killed.** Closing a connection under a slow but honest caller would break its transaction. A log line with the holder and the borrow time is enough to find the bug.
8. **Housekeeping on every call, with an explicit clock.** It makes every rule testable to the millisecond. A real pool also runs it on a background timer, so evictions happen when nobody calls (HikariCP's housekeeper runs every 30 s, as I know it).
9. **The pool knows who holds what.** The borrowed map has the holder, so a wrong-client return or a second return is refused instead of putting one connection in the idle list twice (which would later lend it to two callers).

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working library desk.

```java
import java.util.*;
import java.util.concurrent.Callable;

public class ConnectionPoolLld {                                                // a database connection pool (like HikariCP), driven by an explicit clock so every run is the same
    record Config(int minIdle, int maxSize, long borrowTimeout, long idleTimeout, long maxLifetime, long validateAfter, long leakThreshold) {
        Config { if (maxSize < 1 || minIdle < 0 || minIdle > maxSize) throw new IllegalArgumentException("need 0 <= minIdle <= maxSize, maxSize >= 1"); }
    }
    static final class Db { boolean up = true; int generation = 1; }           // the database: can be down; a restart kills every open session
    static final class Conn {
        final String id; final long createdAt; final int gen; long lastUsed, borrowedAt; String holder; boolean leakReported;
        Conn(String id, long t, int gen) { this.id = id; createdAt = t; lastUsed = t; this.gen = gen; }
    }
    record Waiter(String client, long since, long deadline) {}

    static class Pool {
        final Config cfg; final Db db;
        final Deque<Conn> idle = new ArrayDeque<>();                            // front = most recently returned (LIFO keeps a few connections warm)
        final Map<String, Conn> borrowed = new LinkedHashMap<>(), open = new HashMap<>();
        final Deque<Waiter> waiters = new ArrayDeque<>();                       // FIFO: first come, first served
        final List<String> log = new ArrayList<>(); int next = 1, created = 0; long clock = 0;
        Pool(Config cfg, Db db) { this.cfg = cfg; this.db = db; }

        // ---- hooks: one rule each (the tests' mutants override them) ----
        boolean respectMax() { return true; }
        boolean validateIdle() { return true; }
        boolean expireWaiters() { return true; }
        boolean fifoWaiters() { return true; }
        boolean refuseDoubleRelease() { return true; }
        boolean enforceLifetime() { return true; }
        boolean keepMinIdle() { return true; }
        boolean lifoIdle() { return true; }

        int total() { return open.size(); }
        void advance(long now) { if (now < clock) throw new IllegalStateException("time went backwards"); clock = now; }
        Conn create(long now) {
            if (!db.up) { log.add(now + " connect failed (database down)"); return null; }
            Conn c = new Conn("C" + next++, now, db.generation); open.put(c.id, c); created++; log.add(now + " created " + c.id); return c;
        }
        void close(Conn c, String why, long now) { open.remove(c.id); log.add(now + " closed " + c.id + " (" + why + ")"); }
        boolean tooOld(Conn c, long now) { return enforceLifetime() && now - c.createdAt >= cfg.maxLifetime(); }
        boolean works(Conn c) { return db.up && c.gen == db.generation; }       // what a ping (SELECT 1) would find

        Conn acquire(long now) {                                                // a working idle connection, else a new one if there is room, else null
            while (!idle.isEmpty()) {
                Conn c = lifoIdle() ? idle.pollFirst() : idle.pollLast();
                if (tooOld(c, now)) { close(c, "max lifetime", now); continue; }
                if (validateIdle() && now - c.lastUsed >= cfg.validateAfter() && !works(c)) { close(c, "failed validation", now); continue; }   // ping only if idle a while
                return c;
            }
            return total() < cfg.maxSize() || !respectMax() ? create(now) : null;
        }
        void lend(Conn c, String client, long now) { c.holder = client; c.borrowedAt = now; c.leakReported = false; borrowed.put(c.id, c); }

        void maintain(long now) {                                               // runs at the start of every call: timeouts, retirement, eviction, leaks, waiters, minimum idle
            for (Iterator<Waiter> it = waiters.iterator(); it.hasNext(); ) {
                Waiter w = it.next();
                if (expireWaiters() && now >= w.deadline()) { it.remove(); log.add(now + " " + w.client() + " timed out after " + (now - w.since()) + " ms"); }
            }
            for (Iterator<Conn> it = idle.iterator(); it.hasNext(); ) { Conn c = it.next(); if (tooOld(c, now)) { it.remove(); close(c, "max lifetime", now); } }
            while (!idle.isEmpty() && now - idle.peekLast().lastUsed >= cfg.idleTimeout() && (!keepMinIdle() || total() > cfg.minIdle())) close(idle.pollLast(), "idle too long", now);
            for (Conn c : borrowed.values())
                if (!c.leakReported && now - c.borrowedAt >= cfg.leakThreshold()) { c.leakReported = true; log.add(now + " leak? " + c.id + " held by " + c.holder + " since " + c.borrowedAt); }
            while (!waiters.isEmpty()) {
                Conn c = acquire(now); if (c == null) break;
                Waiter w = fifoWaiters() ? waiters.pollFirst() : waiters.pollLast();
                lend(c, w.client(), now); log.add(now + " " + w.client() + " got " + c.id + " after " + (now - w.since()) + " ms");
            }
            while (total() < cfg.minIdle() && db.up) idle.addFirst(create(now));
        }

        String borrow(String client, long now) {
            advance(now); maintain(now);
            if (waiters.isEmpty()) {                                            // nobody ahead of us
                Conn c = acquire(now);
                if (c != null) { lend(c, client, now); log.add(now + " lent " + c.id + " to " + client); return c.id; }
                if (total() < cfg.maxSize()) return "ERR cannot connect";       // room to create, but the database is down: fail fast
            }
            waiters.addLast(new Waiter(client, now, now + cfg.borrowTimeout())); log.add(now + " " + client + " waits"); return "WAIT";
        }
        String use(String id, String client, long now) {                        // the client runs a query on its connection
            advance(now); maintain(now); Conn c = borrowed.get(id);
            if (c == null || !c.holder.equals(client)) return "ERR " + client + " does not hold " + id;
            return works(c) ? "query ok" : "query failed";
        }
        String release(String id, String client, boolean broken, long now) {
            advance(now); maintain(now); Conn c = borrowed.get(id);
            if (c == null) {
                if (refuseDoubleRelease() || !open.containsKey(id)) return "ERR " + id + " is not borrowed";
                c = open.get(id);                                               // (mutant path: accept it anyway)
            } else if (!c.holder.equals(client)) return "ERR " + id + " is held by " + c.holder + ", not " + client;
            borrowed.remove(id); c.holder = null; c.lastUsed = now;
            if (broken) close(c, "reported broken", now);
            else if (tooOld(c, now)) close(c, "max lifetime", now);
            else idle.addFirst(c);
            maintain(now); return "ok";
        }
        String tick(long now) { advance(now); maintain(now); return "ok"; }
        String stats() { return "total=" + total() + " idle=" + idle.size() + " borrowed=" + borrowed.size() + " waiting=" + waiters.size() + " created=" + created; }
    }

    // ---- an independent model: one flat list of connection records with a status, scanned every time ----
    static final class Model {
        static final class K { String id, st = "idle", holder; long created, last, since, seq, lendSeq; int gen; boolean leak; }
        final Config cf; final Db db; final List<K> ks = new ArrayList<>(); final List<Object[]> ws = new ArrayList<>(); final List<String> log = new ArrayList<>();
        int n = 1, made = 0; long clock = -1, seq = 0, lseq = 0;
        Model(Config cf, Db db) { this.cf = cf; this.db = db; }
        List<K> by(String st, boolean newestFirst, boolean byLend) {
            List<K> r = new ArrayList<>(); for (K k : ks) if (k.st.equals(st)) r.add(k);
            r.sort(Comparator.comparingLong((K k) -> byLend ? k.lendSeq : k.seq)); if (newestFirst) Collections.reverse(r); return r;
        }
        K find(String id) { for (K k : ks) if (k.id.equals(id)) return k; return null; }
        void time(long now) { if (now < clock) throw new IllegalStateException("time went backwards"); clock = now; }
        K make(long now) {
            if (!db.up) { log.add(now + " connect failed (database down)"); return null; }
            K k = new K(); k.id = "C" + n++; k.created = now; k.last = now; k.gen = db.generation; k.seq = ++seq; ks.add(k); made++; log.add(now + " created " + k.id); return k;
        }
        void kill(K k, String why, long now) { ks.remove(k); log.add(now + " closed " + k.id + " (" + why + ")"); }
        boolean old(K k, long now) { return now - k.created >= cf.maxLifetime(); }
        K get(long now) {
            for (K k : by("idle", true, false)) {                               // newest returned first
                if (old(k, now)) { kill(k, "max lifetime", now); continue; }
                if (now - k.last >= cf.validateAfter() && !(db.up && k.gen == db.generation)) { kill(k, "failed validation", now); continue; }
                return k;
            }
            if (ks.size() < cf.maxSize()) { K k = make(now); if (k != null) k.st = "new"; return k; }
            return null;
        }
        void give(K k, String client, long now) { k.st = "busy"; k.holder = client; k.since = now; k.leak = false; k.lendSeq = ++lseq; }
        void upkeep(long now) {
            for (Object[] w : new ArrayList<>(ws)) if (now >= (long) w[2]) { ws.remove(w); log.add(now + " " + w[0] + " timed out after " + (now - (long) w[1]) + " ms"); }
            for (K k : by("idle", true, false)) if (old(k, now)) kill(k, "max lifetime", now);
            for (K k : by("idle", false, false)) { if (now - k.last >= cf.idleTimeout() && ks.size() > cf.minIdle()) kill(k, "idle too long", now); else break; }
            for (K k : by("busy", false, true)) if (!k.leak && now - k.since >= cf.leakThreshold()) { k.leak = true; log.add(now + " leak? " + k.id + " held by " + k.holder + " since " + k.since); }
            while (!ws.isEmpty()) { K k = get(now); if (k == null) break; Object[] w = ws.remove(0); give(k, (String) w[0], now); log.add(now + " " + w[0] + " got " + k.id + " after " + (now - (long) w[1]) + " ms"); }
            while (ks.size() < cf.minIdle() && db.up) make(now);
        }
        String borrow(String cl, long now) {
            time(now); upkeep(now);
            if (ws.isEmpty()) { K k = get(now); if (k != null) { give(k, cl, now); log.add(now + " lent " + k.id + " to " + cl); return k.id; } if (ks.size() < cf.maxSize()) return "ERR cannot connect"; }
            ws.add(new Object[]{cl, now, now + cf.borrowTimeout()}); log.add(now + " " + cl + " waits"); return "WAIT";
        }
        String use(String id, String cl, long now) { time(now); upkeep(now); K k = find(id); if (k == null || !k.st.equals("busy") || !k.holder.equals(cl)) return "ERR " + cl + " does not hold " + id; return db.up && k.gen == db.generation ? "query ok" : "query failed"; }
        String release(String id, String cl, boolean broken, long now) {
            time(now); upkeep(now); K k = find(id);
            if (k == null || !k.st.equals("busy")) return "ERR " + id + " is not borrowed";
            if (!k.holder.equals(cl)) return "ERR " + id + " is held by " + k.holder + ", not " + cl;
            k.holder = null; k.last = now;
            if (broken) kill(k, "reported broken", now); else if (old(k, now)) kill(k, "max lifetime", now); else { k.st = "idle"; k.seq = ++seq; }
            upkeep(now); return "ok";
        }
        String tick(long now) { time(now); upkeep(now); return "ok"; }
        String stats() { int i = 0, b = 0; for (K k : ks) { if (k.st.equals("idle")) i++; if (k.st.equals("busy")) b++; } return "total=" + ks.size() + " idle=" + i + " borrowed=" + b + " waiting=" + ws.size() + " created=" + made; }
        String holderOf(String id) { K k = find(id); return k != null && k.st.equals("busy") ? k.holder : null; }
    }

    // ---- mutants: each breaks one rule ----
    static class ExceedsMax extends Pool { ExceedsMax(Config c, Db d) { super(c, d); } boolean respectMax() { return false; } }
    static class NoValidation extends Pool { NoValidation(Config c, Db d) { super(c, d); } boolean validateIdle() { return false; } }
    static class WaitersNeverTimeOut extends Pool { WaitersNeverTimeOut(Config c, Db d) { super(c, d); } boolean expireWaiters() { return false; } }
    static class LifoWaiters extends Pool { LifoWaiters(Config c, Db d) { super(c, d); } boolean fifoWaiters() { return false; } }
    static class AllowDoubleRelease extends Pool { AllowDoubleRelease(Config c, Db d) { super(c, d); } boolean refuseDoubleRelease() { return false; } }
    static class KeepsOldConnections extends Pool { KeepsOldConnections(Config c, Db d) { super(c, d); } boolean enforceLifetime() { return false; } }
    static class EvictBelowMin extends Pool { EvictBelowMin(Config c, Db d) { super(c, d); } boolean keepMinIdle() { return false; } }
    static class IdleFifo extends Pool { IdleFifo(Config c, Db d) { super(c, d); } boolean lifoIdle() { return false; } }
    interface Factory { Pool make(Config c, Db d); }

    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static String err(Callable<String> c) { try { return c.call(); } catch (IllegalStateException | IllegalArgumentException e) { return "ERR " + e.getMessage(); } catch (Exception e) { return "EXC " + e; } }
    static Config cfg(int min, int max) { return new Config(min, max, 500, 60_000, 1_800_000, 5_000, 30_000); }   // ms: wait 0.5 s, idle 1 min, life 30 min, ping after 5 s idle, leak after 30 s

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); int max = 1 + r.nextInt(4), min = r.nextInt(max + 1);
        Config c = new Config(min, max, 10 + r.nextInt(200), 50 + r.nextInt(400), 200 + r.nextInt(2_000), r.nextInt(100), 100 + r.nextInt(500));
        Db d1 = new Db(), d2 = new Db(); Pool p = f.make(c, d1); Model m = new Model(c, d2);
        String[] clients = {"a", "b", "c", "d", "e", "f"}; long now = 0; int ops = 10 + r.nextInt(60);
        for (int k = 0; k < ops; k++) {
            long last = now; now += r.nextInt(3) == 0 ? 0 : r.nextInt(150); final long nw = now; double x = r.nextDouble(); String a, b;
            List<String> held = new ArrayList<>(); for (Model.K q : m.ks) if (q.st.equals("busy")) held.add(q.id);
            if (x < .35 || held.isEmpty() && x < .7) { String cl = clients[r.nextInt(clients.length)]; a = err(() -> p.borrow(cl, nw)); b = err(() -> m.borrow(cl, nw)); }
            else if (x < .75 && !held.isEmpty()) {
                String id = r.nextInt(12) == 0 ? "C" + (1 + r.nextInt(m.n)) : held.get(r.nextInt(held.size()));
                String h = m.holderOf(id), cl = h == null || r.nextInt(15) == 0 ? clients[r.nextInt(clients.length)] : h;
                boolean broken = r.nextInt(8) == 0 || "query failed".equals(m.holderOf(id) == null ? "" : (d2.up && m.find(id).gen == d2.generation ? "query ok" : "query failed"));
                a = err(() -> p.release(id, cl, broken, nw)); b = err(() -> m.release(id, cl, broken, nw));
            }
            else if (x < .82 && !held.isEmpty()) { String id = held.get(r.nextInt(held.size())); String cl = m.holderOf(id); a = err(() -> p.use(id, cl, nw)); b = err(() -> m.use(id, cl, nw)); }
            else if (x < .88) { boolean restart = r.nextBoolean(); if (restart) { d1.generation++; d2.generation++; } else { d1.up = !d1.up; d2.up = d1.up; } a = err(() -> p.tick(nw)); b = err(() -> m.tick(nw)); }
            else if (x < .90 && last > 0) { long back = Math.max(0, last - 1 - r.nextInt(5)); a = err(() -> p.tick(back)); b = err(() -> m.tick(back)); if (!a.equals("ERR time went backwards")) return false; now = last; }
            else { a = err(() -> p.tick(nw)); b = err(() -> m.tick(nw)); }
            if (!a.equals(b) || !p.log.equals(m.log) || !p.stats().equals(m.stats())) return false;
        }
        return true;
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed;
        { Pool p = f.make(cfg(0, 3), new Db()); String a = p.borrow("w1", 0), b = p.borrow("w2", 10); p.release(a, "w1", false, 20); p.release(b, "w2", false, 30); String c = p.borrow("w3", 40);
          check("happy path: two borrows create C1 and C2; after both return, the next borrow gets the most recently returned one (C2, LIFO)", a.equals("C1") && b.equals("C2") && c.equals("C2") && p.stats().equals("total=2 idle=1 borrowed=1 waiting=0 created=2")); }
        { Pool p = f.make(cfg(0, 2), new Db()); p.borrow("w1", 0); p.borrow("w2", 0); String c = p.borrow("w3", 100); p.release("C1", "w1", false, 250);
          check("at maxSize the third borrower waits, and a release hands the connection straight to it", c.equals("WAIT") && p.log.contains("250 w3 got C1 after 150 ms") && p.stats().equals("total=2 idle=0 borrowed=2 waiting=0 created=2")); }
        { Pool p = f.make(cfg(0, 1), new Db()); p.borrow("w1", 0); p.borrow("w2", 100); p.tick(599); boolean still = p.waiters.size() == 1; p.tick(600);
          check("a waiter times out exactly at its deadline (100 + 500 ms) and leaves the queue", still && p.log.contains("600 w2 timed out after 500 ms") && p.waiters.isEmpty()); }
        { Pool p = f.make(cfg(0, 1), new Db()); p.borrow("w1", 0); p.borrow("w2", 10); p.borrow("w3", 20); p.release("C1", "w1", false, 30); p.release("C1", "w2", false, 40);
          check("waiters are served first come, first served: w2 before w3", p.log.contains("30 w2 got C1 after 20 ms") && p.log.contains("40 w3 got C1 after 20 ms")); }
        { Db db = new Db(); Pool p = f.make(cfg(0, 3), db); p.borrow("a", 0); p.borrow("b", 0); p.release("C1", "a", false, 0); db.generation++;   // the database restarts
          String x = p.use("C2", "b", 1_000); p.release("C2", "b", x.equals("query failed"), 1_000); String y = p.borrow("c", 10_000);
          check("after a database restart: a busy connection fails its query and is closed as broken; an idle one older than 5 s is pinged on borrow, fails and is replaced",
              x.equals("query failed") && p.log.contains("1000 closed C2 (reported broken)") && p.log.contains("10000 closed C1 (failed validation)") && y.equals("C3")); }
        { Pool p = f.make(cfg(0, 2), new Db()); p.borrow("a", 0); p.release("C1", "a", false, 1_800_000); String y = p.borrow("b", 1_800_001);
          check("max lifetime (30 min): a connection that comes back too old is closed instead of reused", p.log.contains("1800000 closed C1 (max lifetime)") && y.equals("C2")); }
        { Pool p = f.make(cfg(2, 5), new Db()); for (String w : List.of("a", "b", "c", "d", "e")) p.borrow(w, 0);
          for (Conn c : new ArrayList<>(p.borrowed.values())) p.release(c.id, c.holder, false, 1_000);
          p.tick(61_000);
          check("idle eviction after 1 min stops at minIdle 2: three closed, two kept", p.stats().startsWith("total=2 idle=2") && p.log.stream().filter(s -> s.contains("idle too long")).count() == 3); }
        { Pool p = f.make(cfg(0, 2), new Db()); p.borrow("a", 0); String x = p.release("C1", "b", false, 1); p.release("C1", "a", false, 2); String y = p.release("C1", "a", false, 3); String z1 = p.borrow("b", 4), z2 = p.borrow("c", 5);
          check("returns are checked: the wrong client is refused, a second return is refused, and the connection is never lent twice",
              x.equals("ERR C1 is held by a, not b") && y.equals("ERR C1 is not borrowed") && z1.equals("C1") && z2.equals("C2")); }
        { Pool p = f.make(cfg(0, 2), new Db()); p.borrow("slow-report", 0); p.tick(29_999); boolean none = p.log.stream().noneMatch(s -> s.contains("leak?")); p.tick(30_000); p.tick(90_000);
          check("leak detection: a connection held 30 s is reported once (not again at 90 s)", none && p.log.stream().filter(s -> s.contains("leak? C1 held by slow-report since 0")).count() == 1); }
        { Db db = new Db(); Pool p = f.make(cfg(1, 2), db); p.tick(0); db.up = false; p.borrow("a", 10); String b = p.borrow("b", 20); db.up = true; String c = p.borrow("c", 30);
          check("database down: a recently used idle connection is lent without a ping, then with no idle one a borrow fails fast; when the database is back the pool creates again",
              b.equals("ERR cannot connect") && c.equals("C2") && p.log.contains("20 connect failed (database down)") && p.stats().equals("total=2 idle=0 borrowed=2 waiting=0 created=2")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random runs (borrows, returns, broken returns, queries, restarts, outages, time going backwards) match the list model", ok); }
        { Pool p = f.make(cfg(0, 1), new Db()); p.borrow("a", 100);
          check("time can't go backwards, a non-holder can't use a connection, and a bad config is refused",
              err(() -> p.tick(50)).equals("ERR time went backwards") && p.use("C1", "b", 100).equals("ERR b does not hold C1") && err(() -> cfg(3, 2).toString()).startsWith("ERR need 0 <= minIdle")); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo (milliseconds; minIdle 1, maxSize 2, wait 500 ms, idle 60 s, lifetime 30 min, ping after 5 s idle, leak after 30 s):");
        Db db = new Db(); Pool g = new Pool(cfg(1, 2), db);
        Object[][] steps = {
            {"start-up fills minIdle", (Callable<String>) () -> g.tick(0) + " / " + g.stats()},
            {"orders borrows at 10", (Callable<String>) () -> g.borrow("orders", 10)},
            {"reports borrows at 20", (Callable<String>) () -> g.borrow("reports", 20)},
            {"checkout borrows at 30 (pool full)", (Callable<String>) () -> g.borrow("checkout", 30)},
            {"orders returns C1 at 120", (Callable<String>) () -> g.release("C1", "orders", false, 120) + " / " + g.stats()},
            {"search borrows at 130 and waits", (Callable<String>) () -> g.borrow("search", 130)},
            {"nobody returns: tick at 630", (Callable<String>) () -> g.tick(630) + " / " + g.stats()},
            {"reports still holds C2 at 30,020", (Callable<String>) () -> g.tick(30_020)},
            {"the database restarts at 40,000", (Callable<String>) () -> { db.generation++; return "generation " + db.generation; }},
            {"checkout queries on C1", (Callable<String>) () -> g.use("C1", "checkout", 40_100)},
            {"checkout returns C1 as broken", (Callable<String>) () -> g.release("C1", "checkout", true, 40_100) + " / " + g.stats()},
            {"reports returns C2 twice", (Callable<String>) () -> g.release("C2", "reports", false, 41_000) + ", then " + g.release("C2", "reports", false, 41_001)},
            {"orders borrows at 50,000 (C2 idle 9 s: ping)", (Callable<String>) () -> g.borrow("orders", 50_000) + " / " + g.stats()},
            {"log", (Callable<String>) () -> g.log.size() + " lines"}};
        for (Object[] s : steps) { try { System.out.printf("  %-46s -> %s%n", s[0], ((Callable<?>) s[1]).call()); } catch (Exception e) { throw new RuntimeException(e); } }
        for (String l : g.log) System.out.println("    " + l);
        System.out.println("tests on the real design:");
        boolean ok = suite(Pool::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("ExceedsMax", ExceedsMax::new); muts.put("NoValidation", NoValidation::new); muts.put("WaitersNeverTimeOut", WaitersNeverTimeOut::new); muts.put("LifoWaiters", LifoWaiters::new);
        muts.put("AllowDoubleRelease", AllowDoubleRelease::new); muts.put("KeepsOldConnections", KeepsOldConnections::new); muts.put("EvictBelowMin", EvictBelowMin::new); muts.put("IdleFifo", IdleFifo::new);
        int killed = 0;
        for (var mu : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (RuntimeException e2) { survived = false; threw = e2.toString(); }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing tests, then a test threw: " + threw + ")" : "killed (" + fails + " failing tests)"));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo (milliseconds; minIdle 1, maxSize 2, wait 500 ms, idle 60 s, lifetime 30 min, ping after 5 s idle, leak after 30 s):
  start-up fills minIdle                         -> ok / total=1 idle=1 borrowed=0 waiting=0 created=1
  orders borrows at 10                           -> C1
  reports borrows at 20                          -> C2
  checkout borrows at 30 (pool full)             -> WAIT
  orders returns C1 at 120                       -> ok / total=2 idle=0 borrowed=2 waiting=0 created=2
  search borrows at 130 and waits                -> WAIT
  nobody returns: tick at 630                    -> ok / total=2 idle=0 borrowed=2 waiting=0 created=2
  reports still holds C2 at 30,020               -> ok
  the database restarts at 40,000                -> generation 2
  checkout queries on C1                         -> query failed
  checkout returns C1 as broken                  -> ok / total=1 idle=0 borrowed=1 waiting=0 created=2
  reports returns C2 twice                       -> ok, then ERR C2 is not borrowed
  orders borrows at 50,000 (C2 idle 9 s: ping)   -> C3 / total=1 idle=0 borrowed=1 waiting=0 created=3
  log                                            -> 14 lines
    0 created C1
    10 lent C1 to orders
    20 created C2
    20 lent C2 to reports
    30 checkout waits
    120 checkout got C1 after 90 ms
    130 search waits
    630 search timed out after 500 ms
    30020 leak? C2 held by reports since 20
    40100 leak? C1 held by checkout since 120
    40100 closed C1 (reported broken)
    50000 closed C2 (failed validation)
    50000 created C3
    50000 lent C3 to orders
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  ExceedsMax: killed (4 failing tests)
  NoValidation: killed (2 failing tests)
  WaitersNeverTimeOut: killed (2 failing tests)
  LifoWaiters: killed (2 failing tests)
  AllowDoubleRelease: killed (2 failing tests)
  KeepsOldConnections: killed (2 failing tests)
  EvictBelowMin: killed (2 failing tests)
  IdleFifo: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the Java pieces used here do, with equivalent code and cost.
>
> **Picture:** the gears behind the desk.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `ArrayDeque` (idle, waiters) | a circular array with head and tail indexes; grows by doubling | a ring buffer | O(1) `addFirst`, `pollFirst`, `pollLast`, `peekLast` |
| `Iterator.remove()` on a deque | removes the element just returned and shifts the shorter side | `for` loop with an index | O(n) |
| `LinkedHashMap` (borrowed) | hash map + a linked list in insertion order | map + list | O(1) |
| `HashMap` (open) | buckets of entries by hash | array of lists | O(1) average |
| `record Config(...)` with a compact constructor | the checks run before the fields are set | a constructor that validates | O(1) |
| `Semaphore(n, fair)` (§10) | an `AbstractQueuedSynchronizer` whose state is the permit count; `acquire` decrements it with compare-and-set or parks the thread in a queue; fair mode lets a newcomer in only if nobody is queued | a counter guarded by a lock with a condition | O(1), parks when 0 |
| `ConcurrentLinkedDeque` (§10) | linked nodes changed with compare-and-set, no lock; `pollFirst` removes one node exactly once | a deque under a lock | O(1) |
| `synchronized` + `wait`/`notify` (§10) | the object's monitor; `wait` releases it and sleeps until `notify`; always wait in a `while` loop because wake-ups can be spurious or stolen | a lock with a condition variable | O(1), one thread at a time |
| `Thread.onSpinWait()` | a hint to the CPU that this is a busy-wait loop (on x86 a PAUSE instruction, as I know it) | an empty loop | tiny |
| `AtomicInteger.accumulateAndGet(t, Math::max)` | compare-and-set loop | lock, compare, write | O(1) |
| `CyclicBarrier` | all threads wait until the last one arrives, then all go | a countdown each thread waits on | O(n) |

## 9. Dry run of the demo
> **In one line:** the demo's story, line by line.
>
> **Picture:** watching the desk over one minute of a busy morning.

Config: minIdle 1, maxSize 2, borrow timeout 500 ms, idle timeout 60 s, lifetime 30 min, ping after 5 s idle, leak after 30 s.

| Time (ms) | Action | Rule at work | Result |
|---|---|---|---|
| 0 | tick | fill to minIdle 1 | C1 created, idle |
| 10 | orders borrows | C1 idle 10 ms < 5 s: no ping | C1 to orders |
| 20 | reports borrows | idle empty, total 1 < 2 | C2 created and lent |
| 30 | checkout borrows | total 2 = max | **WAIT** |
| 120 | orders returns C1 | maintain serves the first waiter | checkout gets C1 after 90 ms |
| 130 | search borrows | full, nothing idle | **WAIT**, deadline 630 |
| 630 | tick | deadline reached (exactly 500 ms) | search timed out |
| 30,020 | tick | C2 held since 20, ≥ 30 s | **leak?** C2 by reports (once) |
| 40,000 | the database restarts | generation 1 → 2 | both sessions are dead |
| 40,100 | checkout queries C1 | generation differs | query failed; also leak? C1 (held since 120) |
| 40,100 | checkout returns C1 as broken | broken → close | total 1; minIdle 1 still met, no fill |
| 41,000 | reports returns C2, then again | second return refused | ok, then **ERR C2 is not borrowed** |
| 50,000 | orders borrows | C2 idle 9 s ≥ 5 s → ping fails (old generation) | C2 closed, C3 created and lent |

The log has 14 lines. Two things to notice: the leak report for C1 appears only when the next call happens (40,100), because housekeeping runs on calls; and the restart was found two different ways, by a failed query (C1, busy) and by a failed ping (C2, idle).

## 10. Concurrency: 8 threads share a pool of 4
> **In one line:** "check the count, connect, then count it" opens too many connections, and "peek, then remove" lends one connection to two threads; a semaphore or one lock does neither.
>
> **Picture:** eight people see "2 copies left" on the screen at the same moment and all walk to the shelf.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class PoolRace {                                                         // 8 real threads share a pool of max 4 connections; three pool designs
    static final int THREADS = 8, MAX = 4, CYCLES = 100_000;
    static final class Conn { final int id; final AtomicInteger users = new AtomicInteger(); Conn(int id) { this.id = id; } }
    interface P { Conn borrow() throws InterruptedException; void release(Conn c); int total(); }

    static final AtomicInteger doubleLends = new AtomicInteger(), peakTotal = new AtomicInteger();
    static void connect() { for (int i = 0; i < 20_000; i++) Thread.onSpinWait(); }   // opening a real connection (TCP + TLS + login) takes a while
    static void noteTotal(int t) { peakTotal.accumulateAndGet(t, Math::max); }

    static final class Naive implements P {                                     // check-then-act: looks fine, is not
        final ConcurrentLinkedDeque<Conn> idle = new ConcurrentLinkedDeque<>(); final AtomicInteger total = new AtomicInteger();
        public Conn borrow() {
            while (true) {
                Conn c = idle.peekFirst();
                if (c != null) { for (int i = 0; i < 20; i++) Thread.onSpinWait(); idle.remove(c); return c; }   // BUG: peek, then remove; ignores remove()'s false
                if (total.get() < MAX) { connect(); int t = total.incrementAndGet(); noteTotal(t); return new Conn(t); }   // BUG: check, connect, then count
                Thread.onSpinWait();
            }
        }
        public void release(Conn c) { idle.addFirst(c); }
        public int total() { return total.get(); }
    }
    static final class SemaphorePool implements P {                             // a permit per connection: at most MAX borrowed at once
        final Semaphore permits; final ConcurrentLinkedDeque<Conn> idle = new ConcurrentLinkedDeque<>(); final AtomicInteger total = new AtomicInteger();
        SemaphorePool(boolean fair) { permits = new Semaphore(MAX, fair); }
        public Conn borrow() throws InterruptedException {
            permits.acquire();
            Conn c = idle.pollFirst();                                          // poll is atomic: one taker per connection
            if (c == null) { connect(); int t = total.incrementAndGet(); noteTotal(t); c = new Conn(t); }   // the permit already reserved the slot
            return c;
        }
        public void release(Conn c) { idle.addFirst(c); permits.release(); }
        public int total() { return total.get(); }
    }
    static final class SyncPool implements P {                                  // one lock; wait/notify for the full case
        final ArrayDeque<Conn> idle = new ArrayDeque<>(); int total;
        public synchronized Conn borrow() throws InterruptedException {
            while (idle.isEmpty() && total >= MAX) wait();
            if (!idle.isEmpty()) return idle.pollFirst();
            total++; noteTotal(total); connect(); return new Conn(total);       // (connecting under the lock: simple, but blocks everyone meanwhile)
        }
        public synchronized void release(Conn c) { idle.addFirst(c); notify(); }
        public synchronized int total() { return total; }
    }

    static long run(P p) throws Exception {
        doubleLends.set(0); peakTotal.set(0);
        CountDownLatch go = new CountDownLatch(1); List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) ts.add(new Thread(() -> {
            try { go.await();
                for (int i = 0; i < CYCLES; i++) {
                    Conn c = p.borrow();
                    if (c.users.incrementAndGet() > 1) doubleLends.incrementAndGet();   // someone else is using it right now
                    for (int s = 0; s < 10; s++) Thread.onSpinWait();               // "run a query"
                    c.users.decrementAndGet(); p.release(c);
                }
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        ts.forEach(Thread::start); long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) t.join(); return (System.nanoTime() - t0) / 1_000_000;
    }

    static int burst(P p) throws Exception {                                    // cold start: 8 threads borrow from an empty pool at the same instant, hold briefly, return
        doubleLends.set(0); peakTotal.set(0); CyclicBarrier go = new CyclicBarrier(THREADS); List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) ts.add(new Thread(() -> {
            try { go.await(); Conn c = p.borrow(); if (c.users.incrementAndGet() > 1) doubleLends.incrementAndGet(); for (int s = 0; s < 200; s++) Thread.onSpinWait(); c.users.decrementAndGet(); p.release(c); }
            catch (Exception e) { throw new RuntimeException(e); }
        }));
        ts.forEach(Thread::start); for (Thread t : ts) t.join(); return peakTotal.get();
    }

    public static void main(String[] args) throws Exception {
        Map<String, Callable<P>> pools = new LinkedHashMap<>();
        pools.put("naive check-then-act", Naive::new); pools.put("Semaphore (fair) + ConcurrentLinkedDeque", () -> new SemaphorePool(true));
        pools.put("Semaphore (unfair) + ConcurrentLinkedDeque", () -> new SemaphorePool(false)); pools.put("synchronized + wait/notify", SyncPool::new);
        System.out.println("cold-start burst, 200 fresh pools each: " + THREADS + " threads borrow at once, maxSize " + MAX + ":");
        for (var e : pools.entrySet()) {
            int over = 0, worst = 0, dl = 0; for (int k = 0; k < 200; k++) { int pk = burst(e.getValue().call()); if (pk > MAX) over++; worst = Math.max(worst, pk); dl += doubleLends.get(); }
            System.out.printf("  %-42s pools over max %3d/200, worst peak %d, double lends %d%n", e.getKey(), over, worst, dl);
        }
        System.out.println(THREADS + " threads x " + CYCLES + " borrow/use/return cycles, maxSize " + MAX + ":");
        for (int w = 0; w < 2; w++) for (Callable<P> c : pools.values()) run(c.call());   // warm-up
        for (var e : pools.entrySet()) {
            P p = e.getValue().call(); long ms = run(p);
            System.out.printf("  %-42s peak connections %2d (max %d: %s), double lends %,9d, %5d ms%n", e.getKey(), peakTotal.get(), MAX,
                peakTotal.get() > MAX ? "EXCEEDED" : "kept", doubleLends.get(), ms);
        }
    }
}
```

Real output (JDK 21):

```text
cold-start burst, 200 fresh pools each: 8 threads borrow at once, maxSize 4:
  naive check-then-act                       pools over max 196/200, worst peak 8, double lends 6
  Semaphore (fair) + ConcurrentLinkedDeque   pools over max   0/200, worst peak 4, double lends 0
  Semaphore (unfair) + ConcurrentLinkedDeque pools over max   0/200, worst peak 4, double lends 0
  synchronized + wait/notify                 pools over max   0/200, worst peak 3, double lends 0
8 threads x 100000 borrow/use/return cycles, maxSize 4:
  naive check-then-act                       peak connections  3 (max 4: kept), double lends   432,207,   711 ms
  Semaphore (fair) + ConcurrentLinkedDeque   peak connections  4 (max 4: kept), double lends         0,  4991 ms
  Semaphore (unfair) + ConcurrentLinkedDeque peak connections  4 (max 4: kept), double lends         0,   640 ms
  synchronized + wait/notify                 peak connections  4 (max 4: kept), double lends         0,   622 ms
```

Each design gets the same simulated connect cost (`connect()`, a 20,000-iteration spin, standing in for TCP + TLS + login) and the same "query" (a 10-iteration spin). Results over 6 runs (the 5 before the build plus the one pasted above):

| Design | Cold start, 200 fresh pools | Worst peak | 100,000 cycles × 8 threads: peak | Double lends | Time |
|---|---|---|---|---|---|
| naive check-then-act | over max in 195–199 of 200 (and 1–6 double lends) | 8 (max 4) | 2–8; over max in 4 of 6 runs | 263,547–432,207 | 339–711 ms |
| `Semaphore` fair + `ConcurrentLinkedDeque` | 0 | 4 | 4 | 0 | 3,368–4,991 ms |
| `Semaphore` unfair + `ConcurrentLinkedDeque` | 0 | 3–4 | 4 | 0 | 348–671 ms |
| `synchronized` + `wait`/`notify` | 0 | 3–4 | 4 | 0 | 558–639 ms |

- **Too many connections.** Eight threads read `total = 0 < 4`, all connect, all count: up to 8 open for a maximum of 4. In a real system that's how a fleet of services exceeds the database's `max_connections` during a deploy, when every pool starts cold at once. My first race version had only a 20-spin gap between check and count and exceeded the maximum in 0–1 of 200 pools; the gap a real connect leaves is far longer, which is why the version above uses `connect()`.
- **One connection, two threads.** `peekFirst()` then `remove(c)` lets two threads see the same connection, and the naive code ignores `remove` returning `false`. Two threads then send queries on one socket at once: in real life, mixed-up results or a protocol error. The naive pool also *looks* fast and small (peak 2 in some runs) precisely because threads share connections they shouldn't.
- **The fix is one atomic step.** The semaphore reserves a slot before anything else (so the cap holds even while connecting), and `pollFirst()` hands each idle connection to exactly one taker. The synchronized pool does check and count under one lock; it connects under the lock too, which is simple but makes every borrower wait while one connects. Real pools connect outside the lock with the slot already reserved, as I know it.
- **Fairness has a price.** The fair semaphore was 7–12× slower than the unfair one in the same run: every release hands the permit to a parked thread, which has to wake up, instead of letting the running thread take it again. My reading of that is from how AQS works, as I know it; the measured gap is what the table shows. The main design keeps fairness in the waiter queue, where it matters for timeouts, at the cost of a lock.
- **The main `Pool` is not thread-safe by itself.** In a service you'd put one lock around each public method, or build it from a semaphore plus a lock-free idle deque as above.

## 11. Extensibility: likely follow-ups
> **In one line:** where the next requirement plugs in.
>
> **Picture:** spare shelves in the library.

- **Several databases or tenants:** a `Map<key, Pool>` with a cap per pool and an optional global cap (a semaphore shared by all pools).
- **Read replicas:** a pool per replica, a router that picks one (round robin or least borrowed), and the primary for writes and for reads right after a write.
- **Metrics:** borrow wait time (the most useful one), borrowed count, waiters, timeouts, creations per minute, connections closed by reason.
- **Resizing at runtime:** raising `maxSize` serves waiters at once; lowering it closes idle connections and closes borrowed ones on return until total fits.
- **Graceful shutdown:** stop new borrows, fail the waiters, close idle ones now, close borrowed ones as they come back, force-close after a deadline.
- **Statement cache:** per connection, an LRU map from SQL text to prepared statement; cleared when the connection closes.
- **Sizing:** busy connections ≈ queries per second × seconds each query holds a connection (Little's law): for example 400/s × 0.025 s = 10 on average (simple arithmetic, not run). HikariCP's wiki suggests starting near `cores × 2 + spindles` on the database side, as I know it; more connections than the database can run at once just queue inside the database.

## 12. Common mistakes
> **In one line:** the bugs that show up in real pools and in the code that uses them.
>
> **Picture:** the library's lost-and-found box.

1. **Check-then-create without reserving a slot** (§10): too many connections at cold start.
2. **Lending one connection twice** after a double return or a non-atomic take.
3. **No borrow timeout**: requests pile up forever when the database is slow.
4. **LIFO waiters** or no queue at all: some callers starve.
5. **Pinging on every borrow**: one extra round trip per query.
6. **Never pinging**: the first request after a restart or a network blip fails.
7. **No max lifetime**, or one longer than the database or firewall timeout: random "connection reset" errors.
8. **Evicting below minIdle**, so the next burst pays the connect cost.
9. **FIFO idle**, so idle eviction never finds an unused connection.
10. **Forgetting to return** (no try-with-resources): a leak that ends with every request timing out.
11. **Putting a broken connection back** instead of closing it.
12. **A pool far bigger than the database can serve**: queries queue inside the database instead, with more memory used.

## 13. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the closing checklist at the library desk.

- [ ] Total never exceeds `maxSize`, including connections being created.
- [ ] Waiters FIFO, served on every return; deadline is exact; a timed-out waiter is gone.
- [ ] Idle reused LIFO.
- [ ] Ping only after `validateAfter` idle; failed ping closes and tries the next.
- [ ] Max lifetime on return and on idle; set below outside timeouts.
- [ ] Idle eviction from the oldest end, stopping at minIdle; top up to minIdle when the database is up.
- [ ] Leak reported once per borrow, with holder and time.
- [ ] Wrong-client and double returns refused; broken returns closed.
- [ ] Database down: fail fast if there is room, wait if full.
- [ ] Time can't go backwards; config checked.
- [ ] Under threads: one atomic step for "reserve slot" and for "take idle".

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **Why pool connections at all?** Opening one costs network round trips, TLS and a login; a pool pays that once and reuses it.
2. **What happens when the pool is full?** The caller waits in a FIFO queue up to the borrow timeout, then gets an error.
3. **Why LIFO for idle connections?** It keeps a few connections busy and lets the rest age out, and the most recently used one is the most likely to still work.
4. **When do you validate?** Only when a connection has been idle a while; otherwise a ping per borrow doubles round trips.
5. **What is max lifetime for?** Retiring connections before the database, a proxy or a firewall closes them silently.
6. **How do you detect leaks?** Record holder and borrow time; report any held longer than a threshold; don't force-close by default.
7. **How do you stop double returns?** Track borrowed connections by id with their holder; refuse returns that don't match.
8. **What if the database is down?** Fail fast when there is room to create; wait when full; tie it into a circuit breaker.
9. **How do you make it thread-safe?** Reserve a slot atomically (semaphore or lock) before connecting; take idle connections with an atomic poll; serve waiters under the same lock.
10. **How big should the pool be?** Little's law from throughput and hold time, capped by what the database can run in parallel; measure borrow wait time.
11. **How did you test it?** Hand cases for each rule, a separately written model compared on 2,000 random sequences, 8 mutants, and a real-thread race.
12. **What does a fair semaphore cost?** Here 7–12× the time of an unfair one under heavy contention, because every permit goes through a thread wake-up.

## 15. Scenario-based questions
> **In one line:** real incident reports and what you'd do.
>
> **Picture:** the on-call channel.

1. **"After the database failover, the first requests on every server failed."** Idle connections pointed at the old primary; validate idle ones (and retire on error), and return broken connections as broken.
2. **"Every few hours we get `connection reset` from one service."** A firewall drops idle sessions at, say, 1 hour; set max lifetime and idle timeout below it.
3. **"During the deploy the database refused connections: too many clients."** Many cold pools at once; reserve before connecting, lower `maxSize` per instance, or start with a small minIdle.
4. **"All requests time out after the new feature shipped."** A code path borrows without returning; turn on leak detection, find the holder in the log, use try-with-resources.
5. **"One tenant's slow reports starve everyone."** Separate pools (bulkheads) or per-tenant caps.
6. **"p99 latency doubled when we raised the pool from 20 to 200."** The database is now running more queries at once than it has cores; size down and measure.
7. **"Queries return another user's data, rarely."** A connection lent to two threads at once (§10); check the pool's take and return paths and any custom wrapper.

## 16. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the sticky note on the desk.

- Total ≤ max; reserve before connect.
- Waiters FIFO with deadline; idle LIFO.
- Ping only if idle ≥ validateAfter.
- Retire at max lifetime; evict idle from the back to minIdle; refill.
- Leak: report once. Broken: close. Double return: refuse.
- Database down: fail fast if room, wait if full.
- Threads: semaphore + atomic poll, or one lock with `while (...) wait()`.
