# Day 57: Design a Lock Manager (shared and exclusive row locks for transactions: a lock table of FIFO queues, batch grants to readers, upgrades that jump the queue, strict two-phase locking, and three ways to deal with deadlock (detection with a waits-for graph, wait-die and wound-wait), measured on simulated transfers and with real threads)

**Goal:**
- Design the component a database uses to let transactions lock rows, as in an LLD round: `lock(txn, row, S or X)`, `commit(txn)`, `abort(txn)`, and what happens to everyone who is waiting.
- Know what interviewers probe: the compatibility matrix, why requests queue in FIFO order (writer starvation), why an upgrade goes to the front of the queue, why locks are held until commit (strict 2PL), how a deadlock is found and who is aborted, how wait-die and wound-wait avoid deadlock without a graph, why a restarted transaction keeps its age, and how lock ordering removes deadlock altogether.
- Ready for: "Design a lock manager", "Implement a read-write lock table", "How does a database detect deadlocks?", "Wait-die vs wound-wait?", "Why two-phase locking?", "Why can't a reader skip a waiting writer?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. The lock manager is single-threaded code; the thread-safe version wraps it in one monitor. The workloads are synthetic and seeded.
- `LockManager` printed the same output on 6 runs (md5 `be4dbb2e`), and the pasted output is a 7th. Its 12 tests passed, all 8 planted bugs (mutants) were killed, and the real design failed 0 of 2,000 random scripts checked against a separate model, with every rule checked after **every** step. The model stores only each queue's order and **derives** who holds what by walking it, and finds deadlocks by transitive closure (Warshall) instead of the real code's depth-first search.
- `LMRace` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - The design, the model and the mutants agreed on the first run. My first writer-starvation demo showed no starvation: the `Barging` mutant appended a barging reader **after** the waiting writer, so the grant logic, which only looks at the front of the queue, didn't see that reader and granted the writer while readers still held the row. That is a broken mutant, not a lesson. I changed the real code so a new grant is always placed at the end of the holders, which changes nothing for the real design (it grants only when nobody waits) and makes `Barging` differ from it only in skipping the queue. The demo then showed the starvation it was meant to show.
  - In the first run `Barging` was killed only by an exception: test 3 called `commit` on a transaction the mutant had left waiting. I made the test commit only an active transaction, so the mutant now fails the test's checks (tests 3 and 12).
  - My first wait-die test granted the older transaction because the younger one had already died and released its row, so it didn't show an older transaction waiting at all. I rewrote it so the older one waits for a younger holder, and a third, younger transaction dies.
  - To name which tests kill each mutant (section 6), I ran a throwaway copy of `LockManager` once with every test result printed; that copy was deleted.
- **What the runs showed:**
  - **Deadlock detection wasted the least work under contention:** with 12 accounts, detection aborted 65.1 transactions per 100 commits against 152.3 for wound-wait and 619.7 for wait-die, which threw away 68.8% of its lock steps. With 1,000 accounts all three were close (0–4.9 aborts per 100 commits).
  - **Locking in a fixed order needs no deadlock handling at all:** sorted lock order with no policy committed all 20,000 transfers with 0 aborts at every contention level; random order with no policy stuck forever after 13 to 5,047 commits.
  - **Keeping the original age on restart limits starvation:** with 12 accounts, the most restarts of one transaction went from 55 to 112 under wait-die and from 9 to 24 under wound-wait when restarts took a new id.
  - **FIFO stops writer starvation:** with a new reader every step, a writer waited 2 steps in a FIFO queue; when readers could skip it, it was still waiting after 1,000 steps, with 995 readers granted after it arrived.
  - **Strict 2PL is what makes reads consistent:** with real threads, audits under strict 2PL never saw a wrong total; releasing each lock right after its write let 1,962–1,977 of 2,000 audits see money in flight, and no locks at all lost or created money (23,646–56,220 at the end instead of 16,000).
- Builds on low-level design [Day 5](day-05-concurrency-in-lld.md) (locks and deadlock), [Day 47](day-47-task-dependency-executor.md) (cycles in a graph), [Day 50](day-50-lease-lock-with-fencing-tokens.md) (distributed locks), [Day 51](day-51-mvcc-key-value-store.md) (MVCC, the alternative to read locks) and [Day 56](day-56-buffer-pool-manager.md) (latches, which protect memory, not transactions).

---

## 1. Words you need today
> **In one line:** a lock manager decides which transaction may read or write each row now, who must wait, and who must give up.
>
> **Picture:** a library where each book has a queue card: many people may read it at once, only one may write in it, and newcomers join the back of the queue.

- **Transaction (txn):** a unit of work that commits or aborts as a whole. Here its id is also its **age**: a smaller id started earlier.
- **Shared lock (S):** for reading; many transactions may hold S on one row. **Exclusive lock (X):** for writing; only one holder, and no S holders at the same time.
- **Compatibility matrix:** S with S is allowed; any pair involving X is not.
- **Lock table:** a map from row id to a **queue** of requests: the granted ones at the front, then the waiting ones in arrival order.
- **Upgrade:** a transaction that holds S asks for X on the same row.
- **Two-phase locking (2PL):** a transaction takes locks while it runs and releases none until it starts releasing all of them. **Strict 2PL:** it releases all of them at commit or abort. This is what makes the result serialisable and keeps other transactions from reading uncommitted writes.
- **Waits-for graph:** an edge T1 → T2 means T1 waits for a lock T2 holds or asked for first. A **cycle** is a deadlock.
- **Victim:** the transaction aborted to break a deadlock.
- **Wait-die:** an older requester may wait for a younger holder; a younger requester that would wait for an older one aborts itself ("dies"). **Wound-wait:** an older requester aborts ("wounds") a younger holder; a younger requester waits. Both make every edge point the same way in age, so no cycle can form.
- **Latch vs lock:** a latch is a short mutex protecting memory (Day 56); a lock protects data for a whole transaction and is managed by this component.

## 2. Requirements
> **In one line:** correct grants, fair queues, no deadlock left standing, and nothing held after a transaction ends.
>
> **Picture:** the library's rules for the queue cards.

**Functional:**
- `lock(txn, row, mode)` returns GRANTED, WAITING or ABORTED; a waiting transaction is told when it is granted or aborted.
- `commit(txn)` and `abort(txn)` release everything it holds or waits for and wake whoever can now run.
- Re-asking for a lock already held is granted at once; S is implied by X.
- Upgrades S → X; two readers upgrading the same row at once is a deadlock that must be resolved.
- One of three policies: detect deadlocks (abort the youngest in the cycle), wait-die, or wound-wait.

**Non-functional:**
- No incompatible grants, ever; a waiter is never forgotten (no lost wakeups).
- Fair: requests are granted in arrival order, so a stream of readers can't starve a writer.
- Fast: a lock call is a hash lookup and a short queue scan; deadlock checks only involve waiting transactions.
- Thread-safe: many transaction threads call it at once (section 10).

## 3. Entities and responsibilities
> **In one line:** one class owns the table and the transaction states; a request is just (txn, mode, granted, upgrade).
>
> **Picture:** the queue cards, the borrowers' register, and the librarian who enforces the rules.

| Entity | Holds | Responsibility |
|---|---|---|
| `Req` | txn, mode, granted, upgrade | one entry in a row's queue |
| `LM` (the lock manager) | `table`: row → queue; `state`: txn → ACTIVE, WAITING, ABORTED or DONE; `waitingOn`: txn → row; `held`: txn → rows | grant, queue, wake, detect and resolve deadlocks |
| policy (a string here) | DETECT, WAIT_DIE, WOUND_WAIT or NONE | decides who is aborted when waiting is unsafe |
| `Model` | queues in order, no granted flags | an independent version used only to check the real one |
| `Blocking` (in `LMRace`) | one `LM` and its monitor | makes callers `wait()` while WAITING |

## 4. The flow of lock, commit and deadlock resolution
> **In one line:** a request is granted at once only if it fits the holders and nobody is waiting; otherwise it queues; every release re-grants from the front; after every change the policy runs until nothing is unsafe.
>
> **Picture:** a newcomer may walk straight in only if the room is compatible and the queue is empty; otherwise they take a ticket.

```
lock(t, row, m)
  t aborted?                         -> ABORTED
  t holds X, or holds S and asks S  -> GRANTED (nothing changes)
  t holds S and asks X (upgrade):
      t is the only holder          -> mode becomes X, GRANTED
      else                          -> insert an upgrade request right after the holders; t WAITING
  else:
      queue all granted and m fits every holder -> append as granted, GRANTED
      else                          -> append as a waiter; t WAITING
  resolve()                          -> may abort t or others
  return t's state

commit(t) / abort(t)
  mark DONE / ABORTED; remove all of t's entries; for each row t touched: grant()
  resolve()

grant(row)        repeat: the first waiter fits all holders (an upgrade: t is the only other holder)?
                  grant it (an upgrade replaces t's S entry); else stop

resolve()         DETECT:     while some waiter is on a cycle: abort the youngest txn on any cycle
                  WAIT_DIE:   while some waiter waits for an older txn: abort that waiter (the smallest id first)
                  WOUND_WAIT: while some waiter waits for a younger txn: abort the youngest txn it waits for
```

- **"Nobody is waiting" is the fairness rule:** without it, readers that keep arriving would always fit the current readers and a writer would wait forever (section 7's demo).
- **Grant in a batch, stop at the first misfit:** when a writer leaves, every reader at the front of the queue goes in together; the first waiter that doesn't fit stops the scan, so nobody behind it overtakes it.
- **Resolve after every change, until nothing is unsafe:** a release can create new waits-for edges (a new holder), and an abort can create others, so the check repeats. For wait-die, the smallest-id waiter that waits for an older transaction is the one that dies; the rule is applied in id order so the result is the same every time.

## 5. APIs
> **In one line:** three calls for transactions, two for tests.
>
> **Picture:** the borrower's form and the inspector's checklist.

```java
Status lock(int txn, int row, Mode m);   // GRANTED, WAITING or ABORTED
void   commit(int txn);                  // only an ACTIVE txn may commit
void   abort(int txn);                   // any time, also while WAITING (a lock timeout)
void   begin(int txn);                   // restart an aborted txn with the same id (keeps its age)
Tx     state(int txn);                   // ACTIVE, WAITING, ABORTED, DONE
String check();                          // null, or the first rule broken
```

- **Non-blocking core:** `lock` returns WAITING instead of blocking, so the core is single-threaded and easy to test step by step. The blocking version (section 10) waits on a monitor until the state changes.
- **`begin` with the same id** is how a restarted transaction keeps its age under wait-die and wound-wait; the demo shows why it matters.

## 6. The key design decisions
> **In one line:** each decision below has a planted bug that breaks it, and the tests that catch the bug.
>
> **Picture:** the library's rulebook, with the incident behind each rule.

1. **FIFO: a new request waits if anyone is waiting.** Mutant `Barging` grants a request that fits the holders even when a writer waits; tests 3 and 12 fail. In the demo it starved a writer for 1,000 steps.
2. **X is compatible with nothing.** Mutant `XSharesWithS` lets X share with S: 7 of 12 tests fail (2, 3, 4, 6, 10, 11 and 12).
3. **Grant every compatible waiter at the front, not just one.** Mutant `OneAtATime` grants one waiter per release, so the second reader waits for nothing until another release happens; tests 4 and 12 fail.
4. **Upgrades go to the front of the waiters.** Mutant `UpgradeAtBack` queues the upgrade behind a waiting writer, which waits for the upgrader's S lock: a deadlock that the front position avoids. Tests 6 and 12 fail.
5. **The victim is the youngest on the cycle.** Mutant `OldestVictim` aborts the oldest, which has usually done the most work and, if it keeps its age, may be chosen again and again; tests 8, 9, 10 and 12 fail.
6. **An aborted transaction releases everything.** Mutant `AbortKeepsLocks` only removes the victim's waiting request; tests 8, 9 and 10 fail, then wound-wait in test 11 picks the same victim again and the resolve loop's guard throws.
7. **Wait-die kills the younger requester, not the older.** Mutant `WaitDieBackwards` kills the older; tests 11 and 12 fail.
8. **Every release wakes the queue.** Mutant `NoWakeup` removes entries but never grants: 9 of 12 tests fail, and the checker reports a "lost wakeup".
9. **The model catches every mutant on its own:** the random scripts alone failed 108 (`UpgradeAtBack`, which needs two readers and a writer on one row in the right order) to 1,988 of 2,000 runs. Unlike Day 56's policy mutants, every bug here changes who holds what, which the model sees.

## 7. The full program
> **In one line:** the lock manager, the model, the checker, 8 mutants, 12 tests, 2,000 random scripts, and a simulation of transfers under each policy.
>
> **Picture:** a working library, an inspector, and eight sabotaged copies.

**The simulation:** 20,000 transfers must commit. Each locks 2–4 random accounts with X, one per step, then commits in one more step, so the best possible is about 4 steps per commit. 8 transfers run at once; each step, a seeded scheduler picks one transfer that is not waiting. An aborted transfer restarts from its first lock, with the same id (age) unless stated. "Wasted lock steps" are the lock steps of attempts that were later aborted.

```java
import java.util.*;
public class LockManager {                                                      // a lock manager: S/X locks, FIFO queues, upgrades, strict 2PL, deadlock detection, wait-die, wound-wait; 12 tests, 8 mutants, a model
    enum Mode { S, X }
    enum Status { GRANTED, WAITING, ABORTED }
    enum Tx { ACTIVE, WAITING, ABORTED, DONE }
    static final class Req { final int txn; Mode mode; boolean granted, upgrade; Req(int t, Mode m, boolean u) { txn = t; mode = m; upgrade = u; } }
    static class LM {
        final String policy;                                                    // DETECT, WAIT_DIE, WOUND_WAIT or NONE
        final Map<Integer, ArrayList<Req>> table = new TreeMap<>();             // rid -> queue: granted entries first, then waiters in arrival order
        final Map<Integer, Tx> state = new TreeMap<>();
        final Map<Integer, Integer> waitingOn = new HashMap<>();                // txn -> rid it waits for
        final Map<Integer, Set<Integer>> held = new HashMap<>();                // txn -> rids where it has any entry
        int deadlocks, aborted;
        LM(String policy) { this.policy = policy; }
        Tx state(int t) { return state.getOrDefault(t, Tx.ACTIVE); }
        void begin(int t) { if (held.containsKey(t) && !held.get(t).isEmpty()) throw new IllegalStateException("still holds locks"); state.put(t, Tx.ACTIVE); }
        boolean compatible(Mode a, Mode b) { return a == Mode.S && b == Mode.S; }
        static int grantedCount(List<Req> q) { int g = 0; while (g < q.size() && q.get(g).granted) g++; return g; }
        boolean canGrantNew(List<Req> q, Mode m) { if (grantedCount(q) != q.size()) return false; for (Req r : q) if (!compatible(r.mode, m)) return false; return true; }
        int upgradeIndex(List<Req> q) { return grantedCount(q); }
        Status lock(int t, int rid, Mode m) {
            Tx st = state(t);
            if (st == Tx.ABORTED) return Status.ABORTED;
            if (st != Tx.ACTIVE) throw new IllegalStateException("txn " + t + " is " + st);
            ArrayList<Req> q = table.computeIfAbsent(rid, k -> new ArrayList<>());
            Req mine = null; for (Req r : q) if (r.txn == t) mine = r;
            if (mine != null && (mine.mode == Mode.X || m == Mode.S)) return Status.GRANTED;   // already strong enough
            if (mine != null) {                                                 // S -> X upgrade
                if (grantedCount(q) == 1) { mine.mode = Mode.X; return Status.GRANTED; }   // the only holder
                q.add(upgradeIndex(q), new Req(t, Mode.X, true)); waitOn(t, rid);
            } else {
                Req r = new Req(t, m, false); q.add(r); held.computeIfAbsent(t, k -> new TreeSet<>()).add(rid);
                if (canGrantNew(q.subList(0, q.size() - 1), m)) { q.remove(q.size() - 1); q.add(grantedCount(q), r); r.granted = true; } else waitOn(t, rid);   // a grant joins the holders at the front
            }
            resolve();
            Tx now = state(t); return now == Tx.ACTIVE ? Status.GRANTED : now == Tx.WAITING ? Status.WAITING : Status.ABORTED;
        }
        void waitOn(int t, int rid) { state.put(t, Tx.WAITING); waitingOn.put(t, rid); }
        boolean grantable(List<Req> q, int i) {                                 // may the first waiter (index i) be granted?
            Req e = q.get(i);
            for (int j = 0; j < i; j++) { Req g = q.get(j); if (g.txn == e.txn) continue; if (e.upgrade || !compatible(g.mode, e.mode)) return false; }
            return true;
        }
        void grant(int rid) {                                                   // grant waiters from the front while they fit; stop at the first that doesn't (FIFO)
            ArrayList<Req> q = table.get(rid); if (q == null) return;
            while (true) {
                int i = grantedCount(q); if (i == q.size() || !grantable(q, i)) break;
                Req e = q.get(i);
                if (e.upgrade) { q.removeIf(r -> r.txn == e.txn && r != e); e.upgrade = false; }
                e.granted = true; state.put(e.txn, Tx.ACTIVE); waitingOn.remove(e.txn);
                if (!batch()) break;
            }
            if (q.isEmpty()) table.remove(rid);
        }
        boolean batch() { return true; }
        void release(int t) {                                                   // strict 2PL: everything goes at commit or abort
            Set<Integer> rids = held.remove(t); waitingOn.remove(t); if (rids == null) return;
            for (int rid : rids) { ArrayList<Req> q = table.get(rid); if (q != null) q.removeIf(r -> r.txn == t); }
            for (int rid : rids) wake(rid);
        }
        void wake(int rid) { grant(rid); }
        void commit(int t) { if (state(t) != Tx.ACTIVE) throw new IllegalStateException("txn " + t + " is " + state(t)); state.put(t, Tx.DONE); release(t); resolve(); }
        void abort(int t) { if (state(t) == Tx.DONE || state(t) == Tx.ABORTED) return; abortInternal(t); resolve(); }
        void abortInternal(int t) { state.put(t, Tx.ABORTED); aborted++; release(t); }
        List<Integer> blockers(int t) {                                         // the waits-for edges out of a waiting txn
            List<Integer> out = new ArrayList<>(); Integer rid = waitingOn.get(t); if (rid == null) return out;
            ArrayList<Req> q = table.get(rid); int k = 0; while (q.get(k).granted || q.get(k).txn != t) k++;
            Req e = q.get(k);
            for (int j = 0; j < k; j++) { Req o = q.get(j); if (o.txn != t && !compatible(o.mode, e.mode) && !out.contains(o.txn)) out.add(o.txn); }
            return out;
        }
        int pickVictim(Set<Integer> cycle) { return Collections.max(cycle); }   // the youngest (largest id) has done the least work
        boolean dies(int waiter, int blocker) { return waiter > blocker; }      // wait-die: a younger txn waiting for an older one dies
        void kill(int v) { if (state(v) == Tx.ABORTED) throw new IllegalStateException("resolve chose an aborted txn"); abortInternal(v); }
        void resolve() {
            while (true) {
                if (policy.equals("DETECT")) {
                    Set<Integer> cyc = new TreeSet<>();
                    for (int t : waitingOn.keySet()) if (reaches(t, t)) cyc.add(t);
                    if (cyc.isEmpty()) return; deadlocks++; kill(pickVictim(cyc));
                } else if (policy.equals("WAIT_DIE")) {
                    int v = -1; for (int t : new TreeSet<>(waitingOn.keySet())) { for (int b : blockers(t)) if (dies(t, b)) { v = t; break; } if (v >= 0) break; }
                    if (v < 0) return; kill(v);
                } else if (policy.equals("WOUND_WAIT")) {
                    int victim = -1; for (int t : new TreeSet<>(waitingOn.keySet())) { for (int b : blockers(t)) if (b > t) victim = Math.max(victim, b); if (victim >= 0) break; }
                    if (victim < 0) return; kill(victim);              // an older waiter wounds the youngest younger blocker
                } else return;
            }
        }
        boolean reaches(int from, int target) {                                 // depth-first search over waits-for edges
            Deque<Integer> st = new ArrayDeque<>(blockers(from)); Set<Integer> seen = new HashSet<>();
            while (!st.isEmpty()) { int x = st.pop(); if (x == target) return true; if (seen.add(x)) st.addAll(blockers(x)); }
            return false;
        }
        Set<String> grants() { Set<String> s = new TreeSet<>(); table.forEach((rid, q) -> { for (Req r : q) if (r.granted) s.add(r.txn + ":" + rid + ":" + r.mode); }); return s; }
        String check() {                                                        // the rules that must hold after every operation
            for (var en : table.entrySet()) {
                List<Req> q = en.getValue(); int g = grantedCount(q);
                for (int i = g; i < q.size(); i++) if (q.get(i).granted) return "granted entry behind a waiter on " + en.getKey();
                for (int i = 0; i < g; i++) for (int j = i + 1; j < g; j++) { if (q.get(i).txn == q.get(j).txn) return "two grants for one txn"; if (!compatible(q.get(i).mode, q.get(j).mode)) return "incompatible grants on " + en.getKey(); }
                if (g < q.size() && grantable(q, g)) return "lost wakeup on " + en.getKey();
                for (Req r : q) { Tx s = state(r.txn); if (s == Tx.ABORTED || s == Tx.DONE) return "finished txn " + r.txn + " still queued"; if (!r.granted && s != Tx.WAITING) return "waiter not WAITING"; }
            }
            for (int t : waitingOn.keySet()) { if (state(t) != Tx.WAITING) return "waitingOn for a non-waiter"; if (!policy.equals("NONE") && reaches(t, t)) return "deadlock left unresolved"; }
            for (var e : state.entrySet()) if (e.getValue() == Tx.WAITING && !waitingOn.containsKey(e.getKey())) return "WAITING with no request";
            return null;
        }
    }
    // ---- planted bugs (mutants) ----
    static class Barging extends LM { Barging(String p) { super(p); }                // a new request skips the waiters if it fits the holders
        boolean canGrantNew(List<Req> q, Mode m) { for (Req r : q) if (r.granted && !compatible(r.mode, m)) return false; return true; } }
    static class XSharesWithS extends LM { XSharesWithS(String p) { super(p); } boolean compatible(Mode a, Mode b) { return !(a == Mode.X && b == Mode.X); } }
    static class OneAtATime extends LM { OneAtATime(String p) { super(p); } boolean batch() { return false; } }
    static class UpgradeAtBack extends LM { UpgradeAtBack(String p) { super(p); } int upgradeIndex(List<Req> q) { return q.size(); } }
    static class OldestVictim extends LM { OldestVictim(String p) { super(p); } int pickVictim(Set<Integer> c) { return Collections.min(c); } }
    static class AbortKeepsLocks extends LM { AbortKeepsLocks(String p) { super(p); }
        void abortInternal(int t) { state.put(t, Tx.ABORTED); aborted++; Integer rid = waitingOn.remove(t); if (rid != null) { table.get(rid).removeIf(r -> r.txn == t && !r.granted); grant(rid); } } }
    static class WaitDieBackwards extends LM { WaitDieBackwards(String p) { super(p); } boolean dies(int w, int b) { return w < b; } }
    static class NoWakeup extends LM { NoWakeup(String p) { super(p); } void wake(int rid) { ArrayList<Req> q = table.get(rid); if (q != null && q.isEmpty()) table.remove(rid); } }
    interface Maker { LM make(String policy); }
    // ---- the model: queues in arrival order with no granted flags; who holds what is derived by walking each queue; cycles by transitive closure ----
    static final class Model {
        final String policy; final Map<Integer, List<int[]>> q = new TreeMap<>(); final Set<Integer> finished = new HashSet<>(), abortedSet = new HashSet<>();   // entry {txn, mode 0=S 1=X, upgrade}
        Model(String p) { policy = p; }
        int prefix(List<int[]> l) {                                             // how many entries at the front hold the lock; folds a grantable upgrade into the holder
            for (int i = 0; i < l.size(); i++) {
                int[] e = l.get(i); boolean ok = true;
                for (int j = 0; j < i; j++) if (l.get(j)[0] != e[0] && (e[2] == 1 || l.get(j)[1] + e[1] > 0)) ok = false;
                if (!ok) return i;
                if (e[2] == 1) { l.removeIf(x -> x[0] == e[0] && x != e); e[2] = 0; return prefix(l); }
            }
            return l.size();
        }
        void norm() { for (List<int[]> l : q.values()) prefix(l); q.values().removeIf(List::isEmpty); }
        Integer waitIdx(int t, int[] ridOut) { for (var en : q.entrySet()) { List<int[]> l = en.getValue(); int p = prefix(l); for (int i = p; i < l.size(); i++) if (l.get(i)[0] == t) { ridOut[0] = en.getKey(); return i; } } return null; }
        Tx state(int t) { if (abortedSet.contains(t)) return Tx.ABORTED; if (finished.contains(t)) return Tx.DONE; return waitIdx(t, new int[1]) != null ? Tx.WAITING : Tx.ACTIVE; }
        Set<Integer> txns() { Set<Integer> s = new TreeSet<>(); for (List<int[]> l : q.values()) for (int[] e : l) s.add(e[0]); return s; }
        Set<Integer> edges(int t) {
            Set<Integer> out = new TreeSet<>(); int[] rid = new int[1]; Integer k = waitIdx(t, rid); if (k == null) return out;
            List<int[]> l = q.get(rid[0]); int[] e = l.get(k);
            for (int j = 0; j < k; j++) if (l.get(j)[0] != t && l.get(j)[1] + e[1] > 0) out.add(l.get(j)[0]);
            return out;
        }
        void drop(int t) { for (List<int[]> l : q.values()) l.removeIf(e -> e[0] == t); norm(); }
        void resolve() {
            while (true) {
                List<Integer> ts = new ArrayList<>(txns()); Map<Integer, Set<Integer>> E = new HashMap<>(); for (int t : ts) E.put(t, edges(t));
                int victim = -1;
                if (policy.equals("DETECT")) {
                    Map<Integer, Set<Integer>> reach = new HashMap<>(); for (int t : ts) reach.put(t, new TreeSet<>(E.get(t)));
                    for (int k : ts) for (int i : ts) if (reach.get(i).contains(k)) reach.get(i).addAll(reach.get(k));   // Warshall
                    for (int t : ts) if (reach.get(t).contains(t)) victim = Math.max(victim, t);
                } else if (policy.equals("WAIT_DIE")) {
                    for (int t : ts) if (E.get(t).stream().anyMatch(b -> b < t)) { victim = t; break; }
                } else if (policy.equals("WOUND_WAIT")) {
                    for (int t : ts) { int y = E.get(t).stream().filter(b -> b > t).max(Integer::compare).orElse(-1); if (y >= 0) { victim = y; break; } }
                }
                if (victim < 0) return; abortedSet.add(victim); drop(victim);
            }
        }
        Status lock(int t, int rid, int m) {
            if (abortedSet.contains(t)) return Status.ABORTED;
            List<int[]> l = q.computeIfAbsent(rid, k -> new ArrayList<>()); int p = prefix(l); int[] mine = null;
            for (int i = 0; i < p; i++) if (l.get(i)[0] == t) mine = l.get(i);
            if (mine != null && (mine[1] == 1 || m == 0)) return Status.GRANTED;
            if (mine != null) { if (p == 1) mine[1] = 1; else l.add(p, new int[]{t, 1, 1}); }
            else l.add(new int[]{t, m, 0});
            norm(); resolve();
            Tx s = state(t); return s == Tx.ACTIVE ? Status.GRANTED : s == Tx.WAITING ? Status.WAITING : Status.ABORTED;
        }
        void commit(int t) { finished.add(t); drop(t); resolve(); }
        void abort(int t) { if (finished.contains(t) || abortedSet.contains(t)) return; abortedSet.add(t); drop(t); resolve(); }
        void begin(int t) { abortedSet.remove(t); finished.remove(t); }
        Set<String> grants() { Set<String> s = new TreeSet<>(); q.forEach((rid, l) -> { int p = prefix(l); for (int i = 0; i < p; i++) s.add(l.get(i)[0] + ":" + rid + ":" + (l.get(i)[1] == 1 ? "X" : "S")); }); return s; }
    }
    static final String[] POLICIES = {"DETECT", "WAIT_DIE", "WOUND_WAIT"};
    static boolean script(Maker mk, Random r, String pol, int n, int rids, int steps) {
        LM lm = mk.make(pol); Model md = new Model(pol);
        for (int s = 0; s < steps; s++) {
            int t = 1 + r.nextInt(n); Tx st = lm.state(t); if (st != md.state(t)) return false; int op = r.nextInt(20);
            if (st == Tx.ABORTED || st == Tx.DONE) { if (op < 10) { lm.begin(t); md.begin(t); } }
            else if (st == Tx.WAITING) { if (op < 2) { lm.abort(t); md.abort(t); } }                         // a lock timeout
            else if (op < 13) { int rid = r.nextInt(rids); Mode m = r.nextInt(3) == 0 ? Mode.X : Mode.S; if (lm.lock(t, rid, m) != md.lock(t, rid, m == Mode.X ? 1 : 0)) return false; }
            else if (op < 17) { lm.commit(t); md.commit(t); }
            else { lm.abort(t); md.abort(t); }
            if (lm.check() != null || !lm.grants().equals(md.grants())) return false;
            for (int u = 1; u <= n; u++) if (lm.state(u) != md.state(u)) return false;
        }
        for (int guard = 0; guard < 100; guard++) {                              // drain: commit whoever can run; nobody may stay stuck
            int t = -1; for (int u = 1; u <= n; u++) if (lm.state(u) == Tx.ACTIVE && lm.held.containsKey(u)) { t = u; break; }
            if (t < 0) break; lm.commit(t); md.commit(t); if (lm.check() != null || !lm.grants().equals(md.grants())) return false;
        }
        for (int u = 1; u <= n; u++) if (lm.state(u) == Tx.WAITING) return false;
        return lm.table.isEmpty();
    }
    static boolean randomRun(Maker mk, long seed) { Random r = new Random(seed); return script(mk, r, POLICIES[r.nextInt(3)], 2 + r.nextInt(5), 1 + r.nextInt(4), 20 + r.nextInt(300)); }
    // ---- tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static final Mode S = Mode.S, X = Mode.X; static final Status G = Status.GRANTED, W = Status.WAITING, A = Status.ABORTED;
    static boolean suite(Maker mk) {
        int before = failed;
        LM a = mk.make("DETECT"); Status a1 = a.lock(1, 7, S), a2 = a.lock(2, 7, S);
        check("1 two shared locks on one row are both granted", a1 == G && a2 == G && a.check() == null);
        LM b = mk.make("DETECT"); b.lock(1, 7, X); Status b2 = b.lock(2, 7, S); b.commit(1);
        check("2 an exclusive lock makes a reader wait; the commit wakes it", b2 == W && b.state(2) == Tx.ACTIVE && b.grants().equals(Set.of("2:7:S")) && b.check() == null);
        LM c = mk.make("DETECT"); c.lock(1, 7, S); Status c2 = c.lock(2, 7, X), c3 = c.lock(3, 7, S); c.commit(1); boolean writerFirst = c.grants().equals(Set.of("2:7:X")) && c.state(3) == Tx.WAITING; if (c.state(2) == Tx.ACTIVE) c.commit(2);
        check("3 FIFO: a reader arriving behind a waiting writer waits, though it fits the current reader", c2 == W && c3 == W && writerFirst && c.grants().equals(Set.of("3:7:S")) && c.check() == null);
        LM d = mk.make("DETECT"); d.lock(1, 7, X); d.lock(2, 7, S); d.lock(3, 7, S); d.lock(4, 7, X); d.commit(1);
        check("4 a release grants every compatible waiter at the front at once (2 and 3), and stops at the writer", d.grants().equals(Set.of("2:7:S", "3:7:S")) && d.state(4) == Tx.WAITING && d.check() == null);
        LM e = mk.make("DETECT"); e.lock(1, 7, S); Status e1 = e.lock(1, 7, X);
        check("5 the only reader upgrades to exclusive at once", e1 == G && e.grants().equals(Set.of("1:7:X")) && e.check() == null);
        LM f = mk.make("DETECT"); f.lock(1, 7, S); f.lock(2, 7, S); f.lock(3, 7, X); Status f1 = f.lock(1, 7, X); boolean waits = f1 == W && f.deadlocks == 0; f.commit(2);
        check("6 an upgrade waits at the front of the queue: when 2 leaves, 1 gets X before the earlier writer 3, with no deadlock", waits && f.grants().equals(Set.of("1:7:X")) && f.state(3) == Tx.WAITING && f.check() == null);
        LM g = mk.make("DETECT"); g.lock(1, 7, X); Status g1 = g.lock(1, 7, X), g2 = g.lock(1, 7, S);
        check("7 asking again for a lock already held, or for S while holding X, is granted with no new entry", g1 == G && g2 == G && g.table.get(7).size() == 1);
        LM h = mk.make("DETECT"); h.lock(1, 1, X); h.lock(2, 2, X); Status h1 = h.lock(1, 2, X), h2 = h.lock(2, 1, X);
        check("8 a deadlock is found when it forms; the younger txn (2) is aborted and its locks go to 1", h1 == W && h2 == A && h.state(1) == Tx.ACTIVE && h.grants().equals(Set.of("1:1:X", "1:2:X")) && h.deadlocks == 1 && h.check() == null);
        LM k = mk.make("DETECT"); k.lock(1, 1, X); k.lock(3, 2, X); k.lock(3, 1, X); Status k1 = k.lock(1, 2, X);
        check("9 the victim is the youngest in the cycle even when the older txn closes it (3 aborted, 1 granted)", k1 == G && k.state(3) == Tx.ABORTED && k.grants().equals(Set.of("1:1:X", "1:2:X")) && k.check() == null);
        LM m = mk.make("DETECT"); m.lock(1, 7, S); m.lock(2, 7, S); Status m1 = m.lock(1, 7, X), m2 = m.lock(2, 7, X);
        check("10 two readers upgrading at once deadlock; the younger is aborted and the older gets X", m1 == W && m2 == A && m.grants().equals(Set.of("1:7:X")) && m.check() == null);
        LM wd = mk.make("WAIT_DIE"); wd.lock(2, 2, X); Status old = wd.lock(1, 2, S), young = wd.lock(3, 2, S); wd.commit(2); boolean oldGot = wd.grants().equals(Set.of("1:2:S"));
        LM ww = mk.make("WOUND_WAIT"); ww.lock(2, 1, X); ww.lock(1, 2, X); Status wound = ww.lock(1, 1, X), wwait = ww.lock(3, 2, S);
        check("11 wait-die: an older requester waits for a younger holder, a younger one dies; wound-wait: the older aborts the younger holder, a younger requester waits",
            old == W && young == A && oldGot && wd.check() == null && wound == G && ww.state(2) == Tx.ABORTED && wwait == W && ww.check() == null);
        boolean all = true; int sd = 0; for (String pol : POLICIES) all &= script(mk, new Random(5700 + sd++), pol, 5, 3, 3_000);
        check("12 one 3,000-step random script per policy matches the model, with every rule checked after each step", all);
        return failed == before;
    }
    // ---- the demo: transfers locking 2-4 accounts each, 8 at a time, interleaved one step at a time by a seeded scheduler ----
    static final class T { int id, step, restarts, work; int[] acc; }
    static String sim(String policy, int accounts, boolean sorted, boolean keepAge, long seed) {
        Random r = new Random(seed); LM lm = new LM(policy); int[] nextId = {1}; T[] slot = new T[8];
        java.util.function.Supplier<T> fresh = () -> { T t = new T(); t.id = nextId[0]++; int k = 2 + r.nextInt(3); Set<Integer> s = new LinkedHashSet<>(); while (s.size() < k) s.add(r.nextInt(accounts));
            t.acc = s.stream().mapToInt(Integer::intValue).toArray(); if (sorted) Arrays.sort(t.acc); return t; };
        for (int i = 0; i < 8; i++) slot[i] = fresh.get();
        int commits = 0, aborts = 0, maxRestarts = 0; long ticks = 0, wasted = 0, useful = 0;
        while (commits < 20_000) {
            ticks++; List<Integer> ready = new ArrayList<>(); for (int i = 0; i < 8; i++) if (lm.state(slot[i].id) == Tx.ACTIVE) ready.add(i);
            if (ready.isEmpty()) return String.format("STUCK after %,d steps and %,d commits: all 8 transactions wait for each other forever", ticks, commits);
            T x = slot[ready.get(r.nextInt(ready.size()))];
            if (x.step < x.acc.length) { lm.lock(x.id, x.acc[x.step], Mode.X); x.step++; x.work++; }
            else { lm.commit(x.id); commits++; useful += x.work + 1; maxRestarts = Math.max(maxRestarts, x.restarts); for (int i = 0; i < 8; i++) if (slot[i] == x) slot[i] = fresh.get(); }
            for (T y : slot) if (lm.state(y.id) == Tx.ABORTED) {                // restart: same accounts; same id (keeps its age) or a new one
                aborts++; wasted += y.work; y.work = 0; y.step = 0; y.restarts++;
                if (keepAge) lm.begin(y.id); else y.id = nextId[0]++;
            }
        }
        return String.format("steps per commit %5.2f   aborts per 100 commits %6.1f   wasted lock steps %5.1f%%   deadlocks found %,6d   most restarts of one txn %3d",
            (double) ticks / commits, 100.0 * aborts / commits, 100.0 * wasted / (wasted + useful), lm.deadlocks, maxRestarts);
    }
    static String starve(Maker mk) {                                            // a new reader every step, each holding S for 3 steps; one writer arrives at step 5
        LM lm = mk.make("DETECT"); Deque<int[]> readers = new ArrayDeque<>(); int id = 1, writer = 1_000_000, grantedAt = -1, readersAhead = 0;
        for (int step = 1; step <= 1_000 && grantedAt < 0; step++) {
            while (!readers.isEmpty() && readers.peek()[1] <= step) { int rd = readers.poll()[0]; if (lm.state(rd) == Tx.ACTIVE) lm.commit(rd); }
            if (step == 5) lm.lock(writer, 1, Mode.X);
            int rd = id++; Status s = lm.lock(rd, 1, Mode.S); if (s == Status.GRANTED && step > 5) readersAhead++;
            readers.add(new int[]{rd, step + 3});
            if (step >= 5 && lm.state(writer) == Tx.ACTIVE) grantedAt = step;
        }
        return grantedAt < 0 ? String.format("writer still waiting after 1,000 steps; %,d readers were granted after it arrived", readersAhead) : "writer granted at step " + grantedAt + ", " + (grantedAt - 5) + " steps after it asked; readers granted after it arrived: " + readersAhead;
    }
    public static void main(String[] args) {
        System.out.println("demo: 20,000 committed transfers, each locking 2-4 accounts (X) one step at a time, 8 running at once, seed 57");
        for (int accounts : new int[]{1_000, 50, 12}) {
            System.out.printf("  %,d accounts:%n", accounts);
            for (String pol : new String[]{"DETECT", "WAIT_DIE", "WOUND_WAIT"}) System.out.printf("    %-11s %s%n", pol, sim(pol, accounts, false, true, 57));
            System.out.printf("    %-11s %s%n", "sorted+NONE", sim("NONE", accounts, true, true, 57));
            System.out.printf("    %-11s %s%n", "NONE", sim("NONE", accounts, false, true, 57));
        }
        System.out.println("  restarting with a new id instead of keeping the old one (12 accounts):");
        for (String pol : new String[]{"WAIT_DIE", "WOUND_WAIT"}) System.out.printf("    %-11s %s%n", pol, sim(pol, 12, false, false, 57));
        System.out.println("  a writer among a stream of readers:");
        System.out.println("    FIFO queue:       " + starve(LM::new));
        System.out.println("    readers barge in: " + starve(Barging::new));
        System.out.println("tests on the real design:");
        boolean ok = suite(LM::new);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        Map<String, Maker> muts = new LinkedHashMap<>();
        muts.put("Barging", Barging::new); muts.put("XSharesWithS", XSharesWithS::new); muts.put("OneAtATime", OneAtATime::new); muts.put("UpgradeAtBack", UpgradeAtBack::new);
        muts.put("OldestVictim", OldestVictim::new); muts.put("AbortKeepsLocks", AbortKeepsLocks::new); muts.put("WaitDieBackwards", WaitDieBackwards::new); muts.put("NoWakeup", NoWakeup::new);
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String crash = "";
            try { survived = suite(mu.getValue()); } catch (RuntimeException ex) { survived = false; crash = ", then " + ex.getClass().getSimpleName() + " stopped the suite"; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + crash + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd)) bad++; } catch (RuntimeException ex) { bad++; } }
            alone.append(String.format("  %-22s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs against the model alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(LM::new, sd)) realBad++;
        System.out.println("  real design            fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: 20,000 committed transfers, each locking 2-4 accounts (X) one step at a time, 8 running at once, seed 57
  1,000 accounts:
    DETECT      steps per commit  4.00   aborts per 100 commits    0.0   wasted lock steps   0.0%   deadlocks found      1   most restarts of one txn   1
    WAIT_DIE    steps per commit  4.09   aborts per 100 commits    4.9   wasted lock steps   2.0%   deadlocks found      0   most restarts of one txn  11
    WOUND_WAIT  steps per commit  4.03   aborts per 100 commits    1.0   wasted lock steps   0.5%   deadlocks found      0   most restarts of one txn   1
    sorted+NONE steps per commit  4.00   aborts per 100 commits    0.0   wasted lock steps   0.0%   deadlocks found      0   most restarts of one txn   0
    NONE        STUCK after 20,218 steps and 5,047 commits: all 8 transactions wait for each other forever
  50 accounts:
    DETECT      steps per commit  4.06   aborts per 100 commits    2.0   wasted lock steps   1.3%   deadlocks found    402   most restarts of one txn   2
    WAIT_DIE    steps per commit  5.77   aborts per 100 commits  111.2   wasted lock steps  30.6%   deadlocks found      0   most restarts of one txn  34
    WOUND_WAIT  steps per commit  4.46   aborts per 100 commits   22.7   wasted lock steps  10.4%   deadlocks found      0   most restarts of one txn   4
    sorted+NONE steps per commit  4.00   aborts per 100 commits    0.0   wasted lock steps   0.0%   deadlocks found      0   most restarts of one txn   0
    NONE        STUCK after 146 steps and 33 commits: all 8 transactions wait for each other forever
  12 accounts:
    DETECT      steps per commit  5.47   aborts per 100 commits   65.1   wasted lock steps  26.8%   deadlocks found 13,013   most restarts of one txn   8
    WAIT_DIE    steps per commit 12.80   aborts per 100 commits  619.7   wasted lock steps  68.8%   deadlocks found      0   most restarts of one txn  55
    WOUND_WAIT  steps per commit  6.68   aborts per 100 commits  152.3   wasted lock steps  40.3%   deadlocks found      0   most restarts of one txn   9
    sorted+NONE steps per commit  4.01   aborts per 100 commits    0.0   wasted lock steps   0.0%   deadlocks found      0   most restarts of one txn   0
    NONE        STUCK after 62 steps and 13 commits: all 8 transactions wait for each other forever
  restarting with a new id instead of keeping the old one (12 accounts):
    WAIT_DIE    steps per commit 12.46   aborts per 100 commits  614.6   wasted lock steps  67.9%   deadlocks found      0   most restarts of one txn 112
    WOUND_WAIT  steps per commit  6.19   aborts per 100 commits  127.5   wasted lock steps  35.5%   deadlocks found      0   most restarts of one txn  24
  a writer among a stream of readers:
    FIFO queue:       writer granted at step 7, 2 steps after it asked; readers granted after it arrived: 0
    readers barge in: writer still waiting after 1,000 steps; 995 readers were granted after it arrived
tests on the real design:
  PASS 1 two shared locks on one row are both granted
  PASS 2 an exclusive lock makes a reader wait; the commit wakes it
  PASS 3 FIFO: a reader arriving behind a waiting writer waits, though it fits the current reader
  PASS 4 a release grants every compatible waiter at the front at once (2 and 3), and stops at the writer
  PASS 5 the only reader upgrades to exclusive at once
  PASS 6 an upgrade waits at the front of the queue: when 2 leaves, 1 gets X before the earlier writer 3, with no deadlock
  PASS 7 asking again for a lock already held, or for S while holding X, is granted with no new entry
  PASS 8 a deadlock is found when it forms; the younger txn (2) is aborted and its locks go to 1
  PASS 9 the victim is the youngest in the cycle even when the older txn closes it (3 aborted, 1 granted)
  PASS 10 two readers upgrading at once deadlock; the younger is aborted and the older gets X
  PASS 11 wait-die: an older requester waits for a younger holder, a younger one dies; wound-wait: the older aborts the younger holder, a younger requester waits
  PASS 12 one 3,000-step random script per policy matches the model, with every rule checked after each step
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed by the 12 tests):
  Barging: killed (2 failing tests)
  XSharesWithS: killed (7 failing tests)
  OneAtATime: killed (2 failing tests)
  UpgradeAtBack: killed (2 failing tests)
  OldestVictim: killed (4 failing tests)
  AbortKeepsLocks: killed (3 failing tests, then IllegalStateException stopped the suite)
  WaitDieBackwards: killed (2 failing tests)
  NoWakeup: killed (9 failing tests)
  8/8 mutants killed
random runs against the model alone (no hand-written test):
  Barging                fails 682 of 2,000 random runs
  XSharesWithS           fails 1,943 of 2,000 random runs
  OneAtATime             fails 564 of 2,000 random runs
  UpgradeAtBack          fails 108 of 2,000 random runs
  OldestVictim           fails 346 of 2,000 random runs
  AbortKeepsLocks        fails 1,988 of 2,000 random runs
  WaitDieBackwards       fails 659 of 2,000 random runs
  NoWakeup               fails 1,912 of 2,000 random runs
  real design            fails 0 of 2,000 random runs
```

**What the demo shows:**
- **Low contention (1,000 accounts): the policy hardly matters.** Detection found 1 deadlock in 20,000 transfers; wait-die aborted 4.9 per 100 commits, because it kills a younger transaction whenever it would merely wait for an older one, deadlock or not.
- **High contention (12 accounts): detection wins.** 5.47 steps per commit and 26.8% wasted lock steps, against 6.68 and 40.3% for wound-wait and 12.80 and 68.8% for wait-die. Detection aborts only when a cycle really exists (13,013 times); the other two abort on suspicion. My reading of why wound-wait wasted less than wait-die here: it aborts only when an older transaction is blocked, while wait-die aborts every time a younger one would wait, and younger transactions ask more often in a busy system.
- **Lock ordering removes deadlock:** sorted order with no policy needed 4.00–4.01 steps per commit and aborted nothing; random order with no policy got stuck for good, after 5,047 commits at 1,000 accounts and after 13 at 12 accounts. Ordering is the cheapest fix when you know all the rows up front, as transfers do; general SQL doesn't, which is why databases detect.
- **Keep the age on restart:** a new id makes a restarted transaction the youngest again, so it can be killed again and again. With 12 accounts, the most restarts of one transaction rose from 55 to 112 (wait-die) and from 9 to 24 (wound-wait). The totals didn't get worse: wait-die's aborts stayed about the same (619.7 against 614.6 per 100 commits) and wound-wait's fell (152.3 to 127.5). What a new id worsens is the unluckiest transaction, which is what starvation means.
- **FIFO prevents writer starvation:** the writer got the row 2 steps after asking (once the 3 readers ahead of it left). With barging readers it was still waiting after 1,000 steps.
- **Tests and mutants:** 12 of 12 pass; 8 of 8 mutants killed (section 6); the real design failed 0 of 2,000 random scripts.

## 8. How the built-in pieces work inside
> **In one line:** what the JDK and real databases do in the same places, as I know them.
>
> **Picture:** the real libraries this one imitates.

- **`TreeMap`** holds the table and the states here, so iteration order (and therefore the output) is the same every run. A real lock table is a hash table split into partitions, each with its own latch.
- **`ArrayList` queues** with a granted prefix: the scan is short because few transactions wait for one row.
- **`ReentrantReadWriteLock`** in the JDK is a single S/X lock for threads, not transactions: no deadlock detection, no upgrade (a thread holding the read lock that asks for the write lock deadlocks itself, as I know it), and an optional fair mode that is FIFO-like, like the queue here.
- **PostgreSQL**, as I know it, waits `deadlock_timeout` (1 s by default) before searching the waits-for graph, because most waits end quickly and the search is not free; it aborts the transaction that ran the check, not necessarily the youngest.
- **InnoDB**, as I know it, detects deadlocks immediately when a request waits and rolls back the transaction that has changed the fewest rows; it also has a lock wait timeout (50 s by default) as a safety net.
- **MVCC (Day 51)** lets most readers skip S locks entirely by reading a snapshot; writers still take X locks on rows, so this component remains.

## 9. Dry run of three tests
> **In one line:** trace the upgrade, the victim and the FIFO rule, and each mutant's failure becomes obvious.
>
> **Picture:** one book, three readers, and a writer with a ticket.

**Test 6 (an upgrade waits at the front):**
1. T1 and T2 take S on row 7: queue [T1:S ✓, T2:S ✓].
2. T3 asks X: it doesn't fit, so it waits: [T1:S ✓, T2:S ✓, T3:X].
3. T1 asks X (upgrade). It isn't the only holder, so an upgrade entry goes right after the holders: [T1:S ✓, T2:S ✓, T1:X↑, T3:X]. T1 waits for T2 only; T3 waits for T1 and T2. No cycle.
4. T2 commits: [T1:S ✓, T1:X↑, T3:X]. The first waiter is T1's upgrade, and the only other holder is T1 itself, so it is granted and replaces the S: [T1:X ✓, T3:X]. T3 still waits.
5. Mutant `UpgradeAtBack` puts the upgrade after T3: T1 waits for T3 (ahead of it, and X conflicts) and T3 waits for T1's S. That is a cycle, so detection aborts T3 (the youngest); the test expected T3 still waiting with no deadlock, so it fails.

**Test 9 (the youngest is the victim, though the older txn closes the cycle):**
1. T1 holds X on row 1; T3 holds X on row 2. T3 asks for row 1 and waits: T3 → T1.
2. T1 asks for row 2 and waits: T1 → T3. Now there is a cycle {T1, T3}.
3. The youngest on it is T3, so T3 is aborted; its X on row 2 is released, and T1, at the front of row 2's queue, is granted. T1's call returns GRANTED although it was the one that closed the cycle.
4. Mutant `OldestVictim` aborts T1 instead: its call returns ABORTED, and T3 gets row 1.

**Test 3 (FIFO):** T1 holds S on row 7, T2 asks X and waits, and T3 asks S. T3 fits T1, but T2 is waiting, so T3 waits too: [T1:S ✓, T2:X, T3:S]. When T1 commits, T2 gets X; when T2 commits, T3 gets S. Mutant `Barging` grants T3 at once, so T2 must wait for both readers, and with readers arriving all the time it would wait forever.

## 10. Concurrency: real threads, four designs
> **In one line:** wrap the single-threaded lock manager in one monitor, make callers wait while WAITING, and wake everyone after every change; then strict 2PL keeps every read consistent.
>
> **Picture:** one librarian at the desk; borrowers who must wait sit down until the librarian calls out a change.

**The setup:** 16 accounts of 1,000 each (16,000 in total). 6 threads each make 20,000 transfers of 1–50 between two random accounts; each transfer reads a balance, yields the CPU, and writes it back, to widen any race. 2 threads each run 1,000 audits that sum all 16 accounts, taking S locks in account order. A deadlock victim retries as a new transaction. A warm-up trial runs first and isn't printed.
- **Strict 2PL, random lock order:** X on both accounts (in the order drawn), update both, commit.
- **Strict 2PL, sorted lock order:** the same, always locking the smaller account number first.
- **Release each lock after its write:** the debit is one transaction and the credit another, so each lock is held only for its own write. Each lock is still correct on its own; this is what "lock only while you touch it" looks like.
- **No locks.**

The `Blocking` wrapper's `lock` calls the core, then `notifyAll()` (a deadlock victim may be another thread, which must wake up and see ABORTED), then `wait()`s while its own state is WAITING.

```java
import java.util.*; import java.util.concurrent.atomic.*;
public class LMRace {                                                           // real threads through the lock manager: 6 transfer threads and 2 auditors on 16 accounts (timed; numbers vary run to run)
    static final int ACCOUNTS = 16, TRANSFERS = 20_000, AUDITS = 1_000; static final long START = 1_000;
    static final class Aborted extends Exception { Aborted() { super(null, null, false, false); } }
    static final class Blocking {                                               // one monitor around the single-threaded LockManager: wait() while WAITING
        final LockManager.LM lm = new LockManager.LM("DETECT");
        synchronized void lock(int t, int rid, LockManager.Mode m) throws Aborted {
            lm.lock(t, rid, m); notifyAll();                                    // a deadlock victim may be another thread: wake it so it sees ABORTED
            while (lm.state(t) == LockManager.Tx.WAITING) try { wait(); } catch (InterruptedException e) { throw new RuntimeException(e); }
            if (lm.state(t) == LockManager.Tx.ABORTED) throw new Aborted();
        }
        synchronized void commit(int t) { lm.commit(t); notifyAll(); }
        synchronized int deadlocks() { return lm.deadlocks; }
    }
    static String trial(String design) throws Exception {
        long[] bal = new long[ACCOUNTS]; Arrays.fill(bal, START); Blocking bl = new Blocking(); AtomicInteger ids = new AtomicInteger(1), retries = new AtomicInteger(), badAudits = new AtomicInteger();
        boolean locks = !design.equals("no locks"), sorted = design.startsWith("strict 2PL, sorted"), early = design.startsWith("release");
        Thread[] ts = new Thread[8]; long t0 = System.nanoTime();
        for (int k = 0; k < 8; k++) { final int me = k; ts[k] = new Thread(() -> { Random r = new Random(570 + me);
            try {
                if (me < 6) for (int i = 0; i < TRANSFERS; i++) {
                    int a = r.nextInt(ACCOUNTS), b = r.nextInt(ACCOUNTS - 1); if (b >= a) b++; long amt = 1 + r.nextInt(50);
                    int first = sorted ? Math.min(a, b) : a, second = sorted ? Math.max(a, b) : b;
                    while (true) {
                        int t = ids.getAndIncrement();
                        try {
                            if (early) {                                        // two separate transactions: debit, commit, credit, commit
                                bl.lock(t, a, LockManager.Mode.X); long x = bal[a]; Thread.yield(); bal[a] = x - amt; bl.commit(t);
                                int t2 = ids.getAndIncrement(); while (true) { try { bl.lock(t2, b, LockManager.Mode.X); long y = bal[b]; bal[b] = y + amt; bl.commit(t2); break; } catch (Aborted e) { retries.incrementAndGet(); t2 = ids.getAndIncrement(); } }
                            } else {
                                if (locks) { bl.lock(t, first, LockManager.Mode.X); bl.lock(t, second, LockManager.Mode.X); }
                                long x = bal[a]; Thread.yield(); bal[a] = x - amt; long y = bal[b]; bal[b] = y + amt;
                                if (locks) bl.commit(t);
                            }
                            break;
                        } catch (Aborted e) { retries.incrementAndGet(); }      // the victim's locks are already released; retry as a new txn
                    }
                }
                else for (int i = 0; i < AUDITS; i++) while (true) {
                    int t = ids.getAndIncrement();
                    try { long sum = 0; for (int c = 0; c < ACCOUNTS; c++) { if (locks) bl.lock(t, c, LockManager.Mode.S); sum += bal[c]; } if (locks) bl.commit(t); if (sum != START * ACCOUNTS) badAudits.incrementAndGet(); break; }
                    catch (Aborted e) { retries.incrementAndGet(); }
                }
            } catch (Exception e) { throw new RuntimeException(e); } }); ts[k].start(); }
        for (Thread t : ts) t.join(60_000);
        if (Arrays.stream(ts).anyMatch(Thread::isAlive)) return String.format("%-34s HUNG after 60 s", design);
        long ms = (System.nanoTime() - t0) / 1_000_000, sum = 0; for (long v : bal) sum += v; String chk = bl.lm.check();
        return String.format("%-34s %,6d ms   money at the end %,6d (should be %,d)   audits that saw a wrong total %,5d of %,d   deadlock aborts %,6d   retries %,6d   lock table %s",
            design, ms, sum, START * ACCOUNTS, badAudits.get(), 2 * AUDITS, bl.deadlocks(), retries.get(), bl.lm.table.isEmpty() && chk == null ? "empty" : "NOT EMPTY");
    }
    public static void main(String[] args) throws Exception {
        System.out.printf("6 threads x %,d transfers between 2 of %d accounts, and 2 threads x %,d audits summing all %d accounts%n", TRANSFERS, ACCOUNTS, AUDITS, ACCOUNTS);
        trial("strict 2PL, random lock order");                                // warm-up, not printed
        for (String d : new String[]{"strict 2PL, random lock order", "strict 2PL, sorted lock order", "release each lock after its write", "no locks"}) System.out.println("  " + trial(d));
    }
}
```

Real output (JDK 21):

```text
6 threads x 20,000 transfers between 2 of 16 accounts, and 2 threads x 1,000 audits summing all 16 accounts
  strict 2PL, random lock order       1,496 ms   money at the end 16,000 (should be 16,000)   audits that saw a wrong total     0 of 2,000   deadlock aborts  8,117   retries  8,117   lock table empty
  strict 2PL, sorted lock order       1,526 ms   money at the end 16,000 (should be 16,000)   audits that saw a wrong total     0 of 2,000   deadlock aborts      0   retries      0   lock table empty
  release each lock after its write   1,825 ms   money at the end 16,000 (should be 16,000)   audits that saw a wrong total 1,969 of 2,000   deadlock aborts      0   retries      0   lock table empty
  no locks                               44 ms   money at the end 50,302 (should be 16,000)   audits that saw a wrong total 2,000 of 2,000   deadlock aborts      0   retries      0   lock table empty
```

**What 7 runs showed:**
- **Strict 2PL is always right:** 16,000 at the end, 0 of 2,000 audits saw a wrong total, and the lock table was empty, in all 7 runs and in both lock orders.
- **Random lock order deadlocks constantly; sorted order never does.** Random order had 7,398–10,649 deadlock aborts (each retried); sorted order had 0 in every run, because the audits also lock in account order, so no cycle can form. The times were close (1,399–1,528 ms random, 1,431–1,526 ms sorted): with 8 threads on one monitor, the queueing dominates the cost of the retries.
- **Releasing early keeps the money but breaks the reads:** 16,000 at the end in every run, but 1,962–1,977 of 2,000 audits saw a wrong total, because an audit could run between a debit and its credit. That is a non-serialisable schedule, and the reason locks are held to the end. Its time was 1,645–1,825 ms.
- **No locks: fast and wrong.** 39–48 ms, but the money at the end was 23,646–56,220 instead of 16,000 (lost updates can create money as well as lose it), and every audit was wrong.
- **One monitor serialises the lock manager:** the correct designs took 1,399–1,528 ms (random order) and 1,431–1,526 ms (sorted) against 39–48 ms unlocked. Real lock managers, as I know them, partition the lock table by hash with a latch per partition, and put each waiting transaction to sleep on its own condition or semaphore instead of waking everyone with `notifyAll`.

## 11. Extensibility: likely follow-ups
> **In one line:** what comes next once the core lock manager is right.
>
> **Picture:** the library adds shelves, reading rooms and a night guard.

- **Lock timeouts:** a waiter that has waited too long aborts itself (the scripts' `abort` while WAITING); a safety net when detection is lazy or the cycle crosses systems.
- **Intention locks (IS, IX, SIX) and lock granularity:** lock a table with IX before rows with X, so a whole-table S lock can check one entry instead of every row. The compatibility matrix grows to five modes; the queue logic stays.
- **Lock escalation:** a transaction holding thousands of row locks swaps them for one table lock to save memory.
- **Predicate and range locks:** to prevent phantoms (rows inserted into a range someone read), lock key ranges or index gaps, as InnoDB's next-key locks do, as I know them.
- **Lazy detection:** search for cycles only after a waiter has waited a while (PostgreSQL's approach), or in a background thread every few milliseconds.
- **Distributed deadlocks:** a waits-for graph spread over machines; usually handled with timeouts or wound-wait using global timestamps.

## 12. Common mistakes
> **In one line:** lock managers that look right and aren't.
>
> **Picture:** a library whose queue cards don't quite work.

- Granting a new reader that fits the holders while a writer waits (writer starvation).
- Granting only one waiter per release (readers wait for nothing).
- Queuing an upgrade at the back (a deadlock with any waiting writer).
- Releasing locks before commit (other transactions see uncommitted or half-done work).
- Aborting a victim but leaving its locks, or forgetting to wake the queue after a release.
- Restarting a wait-die or wound-wait victim with a new timestamp (starvation).
- Using `notify()` instead of `notifyAll()` with one monitor: the woken thread may not be the one whose state changed.

## 13. Every-corner checklist
> **In one line:** what to cover before the interviewer asks.
>
> **Picture:** the library's opening checklist.

- Re-requesting a held lock; S while holding X.
- Upgrade as the only holder (immediate) and with other holders (front of the queue).
- Two upgraders on one row (a deadlock).
- A release that grants several readers at once, then stops at a writer.
- Deadlock with two transactions, with three, and one closed by an older transaction (the youngest still dies).
- Abort while waiting (timeout): remove the request and wake the queue behind it.
- Victim selection rule and why; what happens to a victim's caller.
- Wait-die vs wound-wait, and keeping the age on restart.
- Lock ordering when the rows are known up front.
- Thread safety: one latch or partitions; who wakes whom.

## 14. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **What does the compatibility matrix look like?** S–S allowed; S–X, X–S and X–X not.
2. **Why can't a new reader skip a waiting writer?** The writer would starve: with a new reader every step, it was still waiting after 1,000 steps; with FIFO it waited 2.
3. **Why does an upgrade go to the front?** Behind a waiting writer, the writer would wait for the upgrader's S and the upgrader for the writer: a deadlock every time.
4. **Why hold locks until commit?** Releasing after each write let 1,962–1,977 of 2,000 audits see a wrong total; strict 2PL gave 0 (in all 7 runs). It also stops others reading uncommitted data that might roll back.
5. **How do you detect a deadlock?** Build the waits-for graph from the queues (a waiter points at the earlier entries it conflicts with) and look for a cycle when someone starts waiting; abort the youngest on it.
6. **Wait-die vs wound-wait?** Both use age to make every wait go one way, so no cycle forms. Wait-die: the younger requester dies. Wound-wait: the older requester aborts the younger holder. With 12 accounts, wait-die aborted 619.7 per 100 commits, wound-wait 152.3, detection 65.1.
7. **Why keep the original timestamp on restart?** So a transaction eventually becomes the oldest and can't be killed again; with new ids the worst case went from 55 to 112 restarts (wait-die).
8. **How do you avoid deadlocks without any of this?** Lock rows in one global order: 0 aborts and 0 deadlocks in the simulation and with real threads. It needs the rows known in advance.
9. **How does a waiting thread learn it was granted or aborted?** The lock manager changes its state and signals; here every change calls `notifyAll()` on one monitor, and each waiter re-checks its own state.
10. **Lock vs latch?** A latch protects memory for nanoseconds (Day 56's page latch); a lock protects data for a transaction, can be waited on for a long time, and takes part in deadlock handling.

## 15. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the library's incident log.

1. **Deadlock errors spike after a release.** A new code path locks rows in a different order from the old one (for example, order then customer instead of customer then order); make both use one order.
2. **A nightly report waits for minutes behind writers, and writers behind it.** Long S locks under strict 2PL; run the report on a snapshot (MVCC) or a replica instead of taking read locks.
3. **One batch job keeps getting killed as the deadlock victim.** It is always the youngest, or restarts with a new timestamp; keep its age, or pick victims by work done, or split the job into smaller transactions.
4. **Lock memory grows without bound during a bulk update.** Millions of row locks in one transaction; escalate to a table lock, or commit in batches.
5. **Throughput falls as cores are added.** One latch around the lock table (section 10); partition it by row hash.
6. **A writer waits forever on a busy row.** The lock manager lets readers barge; enforce FIFO.

## 16. Quick revision
- S shares with S; X shares with nothing.
- Grant at once only if it fits and nobody waits; batch-grant from the front; stop at the first misfit.
- Upgrades go to the front; two upgraders deadlock.
- Strict 2PL: release everything at commit or abort.
- Detect: waits-for cycle, abort the youngest; 65.1 aborts per 100 commits at high contention.
- Wait-die (younger dies) and wound-wait (older wounds) need no graph but abort more; keep the age on restart.
- Lock in a fixed order and deadlock can't happen.

**Practice:** [Day 57 practice problems](day-57-practice-problems.md): 6 change requests with model answers, and 6 Java problems checked against independent Python versions.
