# Backend Day 91: How ReentrantReadWriteLock and StampedLock Work Inside (a `ReentrantReadWriteLock` is one AQS `int` split in two, 16 bits of read holds and 16 bits of write holds, so a thread hit `Error: Maximum lock count exceeded` at its 65,536th read hold; a `StampedLock` is one `long` of version, write bit and 7 reader bits, and an optimistic read is just a copy of that number, so with no writes it ran 1,804–2,431 million reads a second on 8 threads against 1.9–5.1 million for `ReentrantReadWriteLock`; my own versions of both, about 100 lines, gave the same answers as the real JDK locks on 2,000 random programs each)

**Goal:**
- Know what `ReentrantReadWriteLock` (RRWL) keeps: one AQS `state` whose high 16 bits count read holds (all threads together) and low 16 bits count the writer's reentrant holds, plus an owner thread and a per-thread read-hold count (`ThreadLocal`, with a cache for the first reader and the last one).
- Know its rules: many readers or one writer; the writer may also read (**downgrade** write → read is allowed); a reader may not take the write lock (**no upgrade**: `lock()` would wait forever); in the default non-fair mode a new reader waits if a writer is first in the queue, so writers don't starve, but `tryLock()` barges.
- Know what `StampedLock` keeps: one `long` state, bits 0–6 reader count (126 before an overflow counter takes over), bit 7 the write bit, bits 8+ a version that goes up by one each time a writer releases. A **stamp** is a snapshot of that number.
- Know the three modes: write (exclusive), read (shared), **optimistic read** (no lock at all: take the stamp, copy the fields, `validate(stamp)`; if a writer got in between, the version moved and validate says false).
- Know what `StampedLock` doesn't give you: it isn't reentrant, has no owner and no `Condition`, and its stamps don't identify the holder.
- Time 5 ways of guarding two fields on 8 threads with no writes, 1% writes and 10% writes.
- Ready for: "How does a read-write lock work inside?", "Why can't a reader upgrade?", "What is an optimistic read?", "Why does `validate` need a memory fence?", "When is a read-write lock slower than a plain lock?", "Is `StampedLock` reentrant?".

**Run:** `java StampLab.java` on JDK 21 (about 2 s). The timed part: `java StampTimed.java` (about 6 s; its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `StampLab` printed the same output on 6 runs (md5 `8b9ab604`); the pasted output is a 7th. Part A is single-threaded. Part B uses threads but prints only yes/no answers, and the one wait that matters is made safe by polling until the writer is really queued (`getQueueLength()`), then giving each timed attempt 200 ms.
- **The model check (part C)** uses the **real JDK locks as the reference**, not a model I wrote:
  - **`MiniStamped`** is my copy of `StampedLock`'s arithmetic on one `long`, single-threaded with no CAS. Each of 2,000 random programs (seeds 1 to 2,000) makes 5 to 34 calls from 14 kinds (`tryOptimisticRead`, `tryReadLock`, `tryWriteLock`, `validate`, the three unlocks, the three conversions, the two `tryUnlock`s, a burst of 100 to 140 read locks to reach the overflow, and a drain), with stamps taken from earlier results or made up. A real `StampedLock` runs the same program. Every result, the `toString` label and `getReadLockCount` must match after every call.
  - **`MiniRW`** is my copy of RRWL's `Sync`. Each of 2,000 programs makes 5 to 34 calls from 3 threads (try-read, try-write, the two unlocks, and a query of read count, my read holds, my write holds, write-locked, mine). The real RRWL runs them on 3 real threads, one call at a time (each thread is a single-thread executor and the program waits for each answer), so the answers are fixed.
  - Both Minis agreed with the real locks on all 2,000 programs (39,066 and 39,022 calls). **12 planted bugs**, each one rule broken, all disagreed with the real lock on some programs (85 to 1,760 of 2,000). Bugs 2 and 5 both scored 319; I checked that this is a coincidence: only 23 programs are in both sets.
- `StampTimed` numbers below are ranges over 7 runs (6 before the build plus the one pasted).
- **What I say about the JDK's code beyond the outputs** (field names such as `readerOverflow` and `cachedHoldCounter`, the `apparentlyFirstQueuedIsExclusive` rule, the fence in `validate`) is as I know it; this JDK has no `src.zip`, so I didn't read the source. The stamp numbers, the 126 cut-off, the 65,535 cap and every result in part C are measured.
- **Things I changed after a run:**
  - **Bug 12 crashed the lab the first time:** letting a thread release a read it doesn't hold drove the read count below zero, the 16-bit field wrapped to 65,535, and my Mini threw `Error: Maximum lock count exceeded`. The harness now records an `Error` as an answer like any other, so the mutant just disagrees.
  - **Both kinds of program first drew from the same random seed**, so they had identical lengths (39,066 calls each). RRWL programs now use seed −n.
  - **The torn-read reader in `StampTimed`:** in the first version the unlocked reader read two plain fields in a tight loop; it saw 2,690 torn pairs in 6.0 million reads, but nothing stopped the JIT from reading the fields once and reusing them. I added `VarHandle.acquireFence()` in the loop so every pass really reads memory. The torn rate then went up to 6–36% (the loop is slower and overlaps the writer more); the point, that it's above zero, held both times.
- It builds on backend [Day 68](day-68-locks-and-synchronizers.md) (using these locks), [Day 34](day-34-java-memory-model-concurrency.md) (memory model and fences) and [Day 85](day-85-how-abstractqueuedsynchronizer-works-inside.md) (AQS, which RRWL is built on).

---

## 1. Simple explanation
> **In one line:** both locks let many readers in at once and one writer alone; RRWL counts them in two halves of one `int`, and `StampedLock` adds a version number so a reader can skip locking and just check afterwards that nobody wrote.
>
> **Picture:** a museum room. RRWL is a door with a clicker for visitors and a sign for the cleaner: visitors come in together, the cleaner waits until the clicker shows zero. `StampedLock` also has a counter on the wall that goes up every time the cleaner leaves: a visitor can walk in without clicking, note the number, look around, and on the way out check the number; if it changed, the room was rearranged while they looked, so they look again properly.

- **Why read-write locks exist:** a plain lock lets one thread in at a time even when every thread only reads. If reads are long and frequent and writes rare, letting readers share is a big win.
- **RRWL:** an AQS lock (Day 85) whose `state` holds both counts: `state >>> 16` is the number of read holds, `state & 0xFFFF` is the writer's hold count. One CAS changes either, so "is anyone writing?" and "how many read?" are answered together.
- **StampedLock:** not AQS. One `long`: low 7 bits readers, bit 7 writer, the rest a version. Releasing the write lock adds 128 to the state, which clears the write bit and carries one into the version.
- **Optimistic read:** `tryOptimisticRead()` returns the state with the reader bits masked off (or 0 if a writer holds it). It writes nothing to shared memory, so readers don't fight over a cache line. That's where its speed comes from.
- **The cost:** your code must cope with reading inconsistent values between the stamp and the check, and must throw them away when `validate` fails.

## 2. Key definitions
> **In one line:** the words below are the fields and rules of the two locks.
>
> **Picture:** the clicker, the sign, and the counter on the wall.

- **Read hold / write hold:** one successful `lock()` of the read or write lock; reentrant holds count separately and each needs its own `unlock()`.
- **`SHARED_SHIFT = 16`, `SHARED_UNIT = 1 << 16`, `MAX_COUNT = 65,535`:** RRWL's split; `sharedCount(c) = c >>> 16`, `exclusiveCount(c) = c & 0xFFFF`. Acquiring a read adds 65,536; acquiring the write adds 1.
- **Read hold per thread:** RRWL must know how many reads *this* thread holds (to throw `IllegalMonitorStateException` on an unmatched unlock and to let a thread that already reads in past a queued writer). It keeps a `ThreadLocal` counter, with two shortcuts: `firstReader`/`firstReaderHoldCount` for the first thread to read, and `cachedHoldCounter` for the last thread that read.
- **Downgrade:** holding the write lock, take the read lock, then release the write lock; you keep reading what you wrote with no gap where another writer could get in. Allowed.
- **Upgrade:** holding the read lock, take the write lock. RRWL refuses: the write lock needs zero read holds, including yours, so `lock()` waits for yourself forever. `StampedLock.tryConvertToWriteLock` allows it only when you're the only reader.
- **Fair / non-fair:** fair mode (`new ReentrantReadWriteLock(true)`) makes every new acquire wait behind queued threads. Non-fair (default) lets writers barge, and makes a *new* reader wait only if the first queued thread is a writer (`readerShouldBlock` → `apparentlyFirstQueuedIsExclusive`).
- **StampedLock bits:** `LG_READERS = 7`, `RUNIT = 1`, `WBIT = 128`, `RBITS = 127`, `RFULL = 126`, `ABITS = 255`, `SBITS = ~127` (version + write bit), `ORIGIN = 256` (the first state).
- **Stamp:** the `long` a mode gives you. Write stamp = state with bit 7 set; read stamp = state including the reader count at that moment; optimistic stamp = state with reader bits cleared; 0 = failed.
- **`readerOverflow`:** an `int` field that counts readers past 126; the state's reader bits stay at 126 while it is non-zero.
- **`validate(stamp)`:** `(stamp & SBITS) == (state & SBITS)` after an acquire fence: true if no writer has taken the lock since the stamp (and none holds it now).
- **Acquire fence (`VarHandle.acquireFence()`):** stops loads after it from being moved before loads before it. In `validate` it makes sure your field reads happened before the state is checked.

## 3. The program: the real locks, then my own copies checked against them
> **In one line:** part A prints `StampedLock`'s stamps and edge cases, part B shows RRWL's split, cap, downgrade, upgrade and writer preference, and part C checks my two Mini locks against the real ones on 2,000 random programs each.
>
> **Picture:** read the numbers off the real counter on the wall, try the real door, then build a cardboard door and check it opens and refuses exactly when the real one does.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class StampLab {
    // ---------- MiniStamped: StampedLock's state arithmetic, single-threaded, no CAS ----------
    static int BUG = 0;                                // 0 = faithful; 1..12 = one planted bug
    static boolean bug(int k) { return BUG == k; }

    static final class MiniStamped {
        static final long RUNIT = 1, WBIT = 1L << 7, RBITS = WBIT - 1, RFULL = RBITS - 1;
        static final long ABITS = RBITS | WBIT, SBITS = ~RBITS, ORIGIN = WBIT << 1;
        long state = ORIGIN; int readerOverflow;       // readers past 126 are counted here

        long tryOptimisticRead() { long s = state; return ((s & WBIT) == 0 || bug(5)) ? s & SBITS : 0; }
        boolean validate(long st) { return bug(2) ? st == state : (st & SBITS) == (state & SBITS); }
        long tryWriteLock() { long s = state; if ((s & ABITS) != 0) return 0; return state = s | WBIT; }
        long tryReadLock() {
            long s = state, m = s & ABITS;
            if (m == WBIT) return 0;
            if (m < (bug(3) ? RBITS : RFULL)) return state = s + RUNIT;
            readerOverflow++; return s;                // the stamp stays at 126 readers
        }
        static long unlockWriteState(long s) { return (s += WBIT) == 0 ? ORIGIN : s; }   // clears W, bumps version
        void unlockWrite(long st) {
            if (state != st || (st & WBIT) == 0) throw new IllegalMonitorStateException();
            state = bug(1) ? state & ~WBIT : unlockWriteState(state);
        }
        long decRead() {                               // one reader leaves
            long s = state;
            if ((s & RBITS) < RFULL || bug(4)) return state = s - RUNIT;
            if (readerOverflow > 0) { readerOverflow--; return s; }
            return state = s - RUNIT;
        }
        void unlockRead(long st) {
            long s = state;
            if ((st & RBITS) == 0 || (!bug(8) && (s & SBITS) != (st & SBITS)) || (s & RBITS) == 0) throw new IllegalMonitorStateException();
            decRead();
        }
        void unlock(long st) { if ((st & WBIT) != 0) unlockWrite(st); else unlockRead(st); }
        boolean tryUnlockWrite() { if ((state & WBIT) == 0) return false; state = unlockWriteState(state); return true; }
        boolean tryUnlockRead() { long m = state & ABITS; if (m == 0 || m >= WBIT) return false; decRead(); return true; }
        long tryConvertToWriteLock(long st) {
            long a = st & ABITS, s = state, m = s & ABITS;
            if ((s & SBITS) != (st & SBITS)) return 0;
            if (m == 0) return a != 0 ? 0 : (state = s | WBIT);
            if (m == WBIT) return a == m ? st : 0;
            if ((m == RUNIT || (bug(6) && m < WBIT)) && a != 0) return state = s - RUNIT + WBIT;
            return 0;
        }
        long tryConvertToReadLock(long st) {
            long a = st & ABITS, s = state;
            if ((s & SBITS) != (st & SBITS)) return 0;
            if (a >= WBIT) { if (s != st) return 0; return state = (bug(7) ? s & ~WBIT : unlockWriteState(s)) + RUNIT; }
            if (a == 0) { if ((s & ABITS) < RFULL) return state = s + RUNIT; readerOverflow++; return s; }
            return (s & ABITS) == 0 ? 0 : st;
        }
        long tryConvertToOptimisticRead(long st) {
            long a = st & ABITS, s = state;
            if ((s & SBITS) != (st & SBITS)) return 0;
            if (a >= WBIT) { if (s != st) return 0; return state = unlockWriteState(s); }
            if (a == 0) return st;
            if ((s & ABITS) == 0) return 0;
            return decRead() & SBITS;
        }
        int getReadLockCount() { long m = state & RBITS; return (int) (m >= RFULL ? RFULL + readerOverflow : m); }
        boolean isWriteLocked() { return (state & WBIT) != 0; }
        boolean isReadLocked() { return (state & RBITS) != 0; }
        String label() { return (state & ABITS) == 0 ? "[Unlocked]" : (state & WBIT) != 0 ? "[Write-locked]" : "[Read-locks:" + getReadLockCount() + "]"; }
    }

    // ---------- MiniRW: ReentrantReadWriteLock's Sync, one int split 16/16 plus per-thread read holds ----------
    static final class MiniRW {
        static final int SHIFT = 16, UNIT = 1 << SHIFT, MAX = UNIT - 1, XMASK = UNIT - 1;
        int state, owner = -1; final int[] holds = new int[3];
        static int shared(int c) { return c >>> SHIFT; }
        static int excl(int c) { return c & XMASK; }
        boolean readTry(int t) {
            int c = state;
            if (excl(c) != 0 && owner != t && !bug(9)) return false;     // another thread writes
            if (shared(c) == MAX) throw new Error("Maximum lock count exceeded");
            state = c + UNIT; holds[t]++; return true;
        }
        boolean writeTry(int t) {
            int c = state;
            if (c != 0) {
                int w = excl(c);
                boolean onlyMyReads = bug(10) && w == 0 && shared(c) == holds[t];
                if (!onlyMyReads && (w == 0 || owner != t)) return false; // readers present, or another writer
                if (w == MAX) throw new Error("Maximum lock count exceeded");
            }
            state = c + 1; owner = t; return true;
        }
        void readUnlock(int t) {
            if (holds[t] == 0 && !bug(12)) throw new IllegalMonitorStateException();
            if (holds[t] > 0) holds[t]--;
            state -= UNIT;
        }
        void writeUnlock(int t) {
            if (owner != t) throw new IllegalMonitorStateException();
            int next = state - 1;
            if (excl(next) == 0 || bug(11)) owner = -1;
            state = next;
        }
        String query(int t) {
            return "r" + shared(state) + " h" + holds[t] + " w" + (owner == t ? excl(state) : 0) + (excl(state) != 0 ? " W" : "") + (owner == t ? " mine" : "");
        }
    }

    static String realQuery(ReentrantReadWriteLock l) {
        return "r" + l.getReadLockCount() + " h" + l.getReadHoldCount() + " w" + l.getWriteHoldCount() + (l.isWriteLocked() ? " W" : "") + (l.isWriteLockedByCurrentThread() ? " mine" : "");
    }

    // ---------- random programs ----------
    static final String[] SOPS = {"opt", "read", "write", "validate", "unlockRead", "unlockWrite", "unlock", "toWrite", "toRead", "toOpt", "tryUnlockRead", "tryUnlockWrite", "burst", "drain"};

    /** Runs one random StampedLock program on the real lock (mini == null) or on mini; returns one line per call. */
    static List<String> runStamped(long seed, MiniStamped mini) {
        Random r = new Random(seed); StampedLock real = mini == null ? new StampedLock() : null;
        List<Long> pool = new ArrayList<>(List.of(0L)); List<String> out = new ArrayList<>();
        int n = 5 + r.nextInt(30);
        for (int i = 0; i < n; i++) {
            String op = SOPS[r.nextInt(SOPS.length)];
            long st = r.nextInt(5) == 0 ? 256 + r.nextInt(2048) : pool.get(Math.max(0, pool.size() - 1 - r.nextInt(Math.min(4, pool.size()))));
            String res;
            try {
                res = switch (op) {
                    case "opt" -> keep(pool, mini != null ? mini.tryOptimisticRead() : real.tryOptimisticRead());
                    case "read" -> keep(pool, mini != null ? mini.tryReadLock() : real.tryReadLock());
                    case "write" -> keep(pool, mini != null ? mini.tryWriteLock() : real.tryWriteLock());
                    case "validate" -> "" + (mini != null ? mini.validate(st) : real.validate(st));
                    case "unlockRead" -> { if (mini != null) mini.unlockRead(st); else real.unlockRead(st); yield "ok"; }
                    case "unlockWrite" -> { if (mini != null) mini.unlockWrite(st); else real.unlockWrite(st); yield "ok"; }
                    case "unlock" -> { if (mini != null) mini.unlock(st); else real.unlock(st); yield "ok"; }
                    case "toWrite" -> keep(pool, mini != null ? mini.tryConvertToWriteLock(st) : real.tryConvertToWriteLock(st));
                    case "toRead" -> keep(pool, mini != null ? mini.tryConvertToReadLock(st) : real.tryConvertToReadLock(st));
                    case "toOpt" -> keep(pool, mini != null ? mini.tryConvertToOptimisticRead(st) : real.tryConvertToOptimisticRead(st));
                    case "tryUnlockRead" -> "" + (mini != null ? mini.tryUnlockRead() : real.tryUnlockRead());
                    case "tryUnlockWrite" -> "" + (mini != null ? mini.tryUnlockWrite() : real.tryUnlockWrite());
                    case "burst" -> { int k = 100 + r.nextInt(41); long last = 0; for (int j = 0; j < k; j++) last = mini != null ? mini.tryReadLock() : real.tryReadLock(); yield k + "x " + keep(pool, last); }
                    default -> { int k = 1 + r.nextInt(140); int okc = 0; for (int j = 0; j < k; j++) if (mini != null ? mini.tryUnlockRead() : real.tryUnlockRead()) okc++; yield k + "x ok" + okc; }
                };
            } catch (IllegalMonitorStateException e) { res = "IMSE"; }
            String lab = mini != null ? mini.label() : real.toString().substring(real.toString().indexOf('['));
            int rc = mini != null ? mini.getReadLockCount() : real.getReadLockCount();
            out.add(op + (op.startsWith("un") || op.startsWith("to") || op.equals("validate") ? "(" + st + ")" : "") + " -> " + res + " " + lab + " readers=" + rc);
        }
        return out;
    }
    static String keep(List<Long> pool, long s) { pool.add(s); return "" + s; }

    static final String[] ROPS = {"rTry", "wTry", "rUnlock", "wUnlock", "query"};

    /** Runs one random 3-thread ReentrantReadWriteLock program, one call at a time, on the real lock or on mini. */
    static List<String> runRW(long seed, MiniRW mini, ExecutorService[] th) throws Exception {
        Random r = new Random(-seed); ReentrantReadWriteLock real = mini == null ? new ReentrantReadWriteLock() : null;
        List<String> out = new ArrayList<>(); int n = 5 + r.nextInt(30);
        for (int i = 0; i < n; i++) {
            int t = r.nextInt(3); String op = ROPS[r.nextInt(ROPS.length)];
            Callable<String> c = () -> {
                try {
                    return switch (op) {
                        case "rTry" -> "" + (mini != null ? mini.readTry(t) : real.readLock().tryLock());
                        case "wTry" -> "" + (mini != null ? mini.writeTry(t) : real.writeLock().tryLock());
                        case "rUnlock" -> { if (mini != null) mini.readUnlock(t); else real.readLock().unlock(); yield "ok"; }
                        case "wUnlock" -> { if (mini != null) mini.writeUnlock(t); else real.writeLock().unlock(); yield "ok"; }
                        default -> mini != null ? mini.query(t) : realQuery(real);
                    };
                } catch (IllegalMonitorStateException e) { return "IMSE"; } catch (Error e) { return "Error: " + e.getMessage(); }
            };
            out.add("T" + t + " " + op + " -> " + (mini != null ? c.call() : th[t].submit(c).get()));
        }
        return out;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== A. StampedLock: what a stamp is made of ==");
        StampedLock s = new StampedLock();
        long o = s.tryOptimisticRead();
        System.out.println("fresh lock, optimistic stamp " + bits(o));
        long r1 = s.tryReadLock(), r2 = s.tryReadLock();
        System.out.println("two read locks " + r1 + ", " + r2 + "; validate(" + o + ") " + s.validate(o) + "; tryWriteLock " + s.tryWriteLock());
        s.unlockRead(r1); s.unlockRead(r1);
        System.out.println("unlockRead(" + r1 + ") twice: accepted, readers now " + s.getReadLockCount() + "; then unlockRead(" + r2 + "): " + imse(() -> s.unlockRead(r2)));
        long w = s.tryWriteLock();
        System.out.println("write stamp " + bits(w) + "; tryOptimisticRead " + s.tryOptimisticRead() + "; tryReadLock " + s.tryReadLock() + "; tryWriteLock again " + s.tryWriteLock() + " (not reentrant)");
        s.unlockWrite(w);
        long o2 = s.tryOptimisticRead();
        System.out.println("after unlockWrite " + bits(o2) + "; validate(" + o + ") " + s.validate(o) + " (version moved)");
        long cr = s.tryReadLock(), cw = s.tryConvertToWriteLock(cr), cr2 = s.tryConvertToReadLock(cw), co = s.tryConvertToOptimisticRead(cr2);
        System.out.println("convert read " + cr + " -> write " + cw + " -> read " + cr2 + " -> optimistic " + co + "; " + label(s));
        long a1 = s.tryReadLock(), a2 = s.tryReadLock();
        System.out.println("with 2 readers, tryConvertToWriteLock(" + a1 + ") = " + s.tryConvertToWriteLock(a1) + " (only a sole reader can upgrade)");
        s.unlockRead(a2); s.unlockRead(a1);
        long[] rs = new long[130]; for (int i = 0; i < rs.length; i++) rs[i] = s.tryReadLock();
        System.out.println("130 readers: stamps #1 " + rs[0] + ", #126 " + rs[125] + ", #127 " + rs[126] + ", #130 " + rs[129] + "; getReadLockCount " + s.getReadLockCount() + " (" + (130 - 126) + " in readerOverflow)");
        for (int i = 129; i >= 0; i--) s.unlockRead(rs[i]);
        System.out.println("all released: " + label(s) + ", optimistic stamp " + s.tryOptimisticRead() + " (readers don't move the version)");
        System.out.println("unlockRead(12345): " + imse(() -> s.unlockRead(12345)) + "; unlockWrite(" + s.tryOptimisticRead() + "): " + imse(() -> s.unlockWrite(s.tryOptimisticRead())));

        System.out.println("\n== B. ReentrantReadWriteLock: one int, 16 bits each ==");
        ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
        rw.writeLock().lock(); rw.writeLock().lock(); rw.readLock().lock();
        int packed = (rw.getReadLockCount() << 16) | rw.getWriteHoldCount();
        System.out.printf("write twice + read once on one thread: %s, packed state 0x%08X%n", rw.toString().substring(rw.toString().indexOf('[')), packed);
        rw.writeLock().unlock(); rw.writeLock().unlock();
        System.out.println("downgrade (write -> read, then release write): holding read " + rw.getReadHoldCount() + ", write-locked " + rw.isWriteLocked());
        System.out.println("upgrade (read -> write): writeLock().tryLock() " + rw.writeLock().tryLock() + " (lock() here would wait forever)");
        rw.readLock().unlock();
        int got = 0; String err = "none";
        try { for (int i = 0; i < 70_000; i++) { rw.readLock().lock(); got++; } } catch (Error e) { err = e.getMessage(); }
        System.out.printf("read holds on one thread: %,d taken, then Error \"%s\"%n", got, err);
        for (int i = 0; i < got; i++) rw.readLock().unlock();
        // A queued writer makes NEW readers wait (non-fair mode), but not a thread that already reads.
        ReentrantReadWriteLock q = new ReentrantReadWriteLock();
        CountDownLatch hold = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread reader = new Thread(() -> { q.readLock().lock(); hold.countDown(); try { release.await(); } catch (InterruptedException e) { }
            try { System.out.println("  existing reader asks again (timed): " + q.readLock().tryLock(200, TimeUnit.MILLISECONDS)); q.readLock().unlock(); } catch (InterruptedException e) { }
            q.readLock().unlock(); });
        reader.start(); hold.await();
        Thread writer = new Thread(() -> { q.writeLock().lock(); q.writeLock().unlock(); });
        writer.start();
        while (q.getQueueLength() < 1) Thread.sleep(5);
        boolean[] nr = new boolean[2];
        Thread newcomer = new Thread(() -> { try { nr[0] = q.readLock().tryLock(200, TimeUnit.MILLISECONDS); if (nr[0]) q.readLock().unlock(); } catch (InterruptedException e) { }
            nr[1] = q.readLock().tryLock(); if (nr[1]) q.readLock().unlock(); });
        newcomer.start(); newcomer.join();
        System.out.println("reader holds, writer queued: new reader tryLock(200 ms) " + nr[0] + ", new reader tryLock() " + nr[1] + " (barges)");
        release.countDown(); reader.join(); writer.join();
        System.out.println("  then the writer got in; lock now " + q.toString().substring(q.toString().indexOf('[')));

        System.out.println("\n== C. My Mini locks against the real JDK locks ==");
        MiniStamped demo = new MiniStamped(); List<String> realDemo = runStamped(7, null), miniDemo = runStamped(7, demo);
        System.out.println("StampedLock program 7 (real lock's answers; Mini's were identical: " + realDemo.equals(miniDemo) + "):");
        for (String line : realDemo.subList(0, Math.min(8, realDemo.size()))) System.out.println("  " + line);
        int P = 2000; List<List<String>> realS = new ArrayList<>(), realR = new ArrayList<>();
        long calls = 0; for (int p = 1; p <= P; p++) { realS.add(runStamped(p, null)); calls += realS.get(p - 1).size(); }
        ExecutorService[] th = new ExecutorService[3]; for (int i = 0; i < 3; i++) th[i] = Executors.newSingleThreadExecutor();
        long rcalls = 0; for (int p = 1; p <= P; p++) { realR.add(runRW(p, null, th)); rcalls += realR.get(p - 1).size(); }
        for (ExecutorService e : th) e.shutdown();
        System.out.println("RW program 3 (real answers, 3 threads):");
        for (String line : realR.get(2).subList(0, Math.min(6, realR.get(2).size()))) System.out.println("  " + line);
        String[] names = {"", "unlockWrite clears W without bumping the version", "validate compares the whole stamp", "reader bits fill to 127 before overflow",
            "a reader leaving ignores readerOverflow", "optimistic stamp given while write-locked", "any reader count can convert to write",
            "read->write->read conversion skips the version bump", "unlockRead doesn't check the version",
            "RW: read allowed while another thread writes", "RW: a sole reader may take the write lock", "RW: first write unlock drops ownership", "RW: unlock of a read you don't hold is allowed"};
        int caught = 0;
        for (int b = 0; b <= 12; b++) {
            BUG = b; int diff = 0;
            for (int p = 1; p <= P; p++) {
                boolean same = b == 0 || b <= 8 ? runStamped(p, new MiniStamped()).equals(realS.get(p - 1)) : true;
                if (same && (b == 0 || b > 8)) same = runRW(p, new MiniRW(), null).equals(realR.get(p - 1));
                if (!same) diff++;
            }
            if (b == 0) System.out.printf("faithful Minis disagree with the real locks on %d of %,d random programs each (%,d StampedLock and %,d ReentrantReadWriteLock calls compared)%n", diff, P, calls, rcalls);
            else { if (diff > 0) caught++; System.out.printf("bug %2d %-55s disagrees on %,5d%n", b, names[b], diff); }
        }
        BUG = 0;
        System.out.println(caught + "/12 planted bugs caught");
    }

    static String bits(long st) { return st + " = version " + (st >>> 8) + " | W " + ((st >>> 7) & 1) + " | readers " + (st & 127); }
    static String label(StampedLock s) { return s.toString().substring(s.toString().indexOf('[')); }
    static String imse(Runnable r) { try { r.run(); return "ok"; } catch (IllegalMonitorStateException e) { return "IllegalMonitorStateException"; } }
}
```

Real output (JDK 21):

```text
== A. StampedLock: what a stamp is made of ==
fresh lock, optimistic stamp 256 = version 1 | W 0 | readers 0
two read locks 257, 258; validate(256) true; tryWriteLock 0
unlockRead(257) twice: accepted, readers now 0; then unlockRead(258): IllegalMonitorStateException
write stamp 384 = version 1 | W 1 | readers 0; tryOptimisticRead 0; tryReadLock 0; tryWriteLock again 0 (not reentrant)
after unlockWrite 512 = version 2 | W 0 | readers 0; validate(256) false (version moved)
convert read 513 -> write 640 -> read 769 -> optimistic 768; [Unlocked]
with 2 readers, tryConvertToWriteLock(769) = 0 (only a sole reader can upgrade)
130 readers: stamps #1 769, #126 894, #127 894, #130 894; getReadLockCount 130 (4 in readerOverflow)
all released: [Unlocked], optimistic stamp 768 (readers don't move the version)
unlockRead(12345): IllegalMonitorStateException; unlockWrite(768): IllegalMonitorStateException

== B. ReentrantReadWriteLock: one int, 16 bits each ==
write twice + read once on one thread: [Write locks = 2, Read locks = 1], packed state 0x00010002
downgrade (write -> read, then release write): holding read 1, write-locked false
upgrade (read -> write): writeLock().tryLock() false (lock() here would wait forever)
read holds on one thread: 65,535 taken, then Error "Maximum lock count exceeded"
reader holds, writer queued: new reader tryLock(200 ms) false, new reader tryLock() true (barges)
  existing reader asks again (timed): true
  then the writer got in; lock now [Write locks = 0, Read locks = 0]

== C. My Mini locks against the real JDK locks ==
StampedLock program 7 (real lock's answers; Mini's were identical: true):
  burst -> 117x 373 [Read-locks:117] readers=117
  unlock(0) -> IMSE [Read-locks:117] readers=117
  unlockRead(373) -> ok [Read-locks:116] readers=116
  burst -> 104x 382 [Read-locks:220] readers=220
  toRead(382) -> 382 [Read-locks:220] readers=220
  validate(373) -> true [Read-locks:220] readers=220
  toRead(373) -> 373 [Read-locks:220] readers=220
  toRead(382) -> 382 [Read-locks:220] readers=220
RW program 3 (real answers, 3 threads):
  T0 wTry -> true
  T0 rTry -> true
  T1 wTry -> false
  T0 wTry -> true
  T2 wTry -> false
  T2 rUnlock -> IMSE
faithful Minis disagree with the real locks on 0 of 2,000 random programs each (39,066 StampedLock and 39,022 ReentrantReadWriteLock calls compared)
bug  1 unlockWrite clears W without bumping the version        disagrees on   132
bug  2 validate compares the whole stamp                       disagrees on   319
bug  3 reader bits fill to 127 before overflow                 disagrees on   817
bug  4 a reader leaving ignores readerOverflow                 disagrees on   640
bug  5 optimistic stamp given while write-locked               disagrees on   319
bug  6 any reader count can convert to write                   disagrees on   308
bug  7 read->write->read conversion skips the version bump     disagrees on    85
bug  8 unlockRead doesn't check the version                    disagrees on   286
bug  9 RW: read allowed while another thread writes            disagrees on   811
bug 10 RW: a sole reader may take the write lock               disagrees on   442
bug 11 RW: first write unlock drops ownership                  disagrees on   223
bug 12 RW: unlock of a read you don't hold is allowed          disagrees on 1,760
12/12 planted bugs caught
```

**What the output shows:**
- **A fresh `StampedLock` is 256** (`ORIGIN`): version 1, no writer, no readers. 0 is reserved to mean "failed", so the state never starts at 0.
- **Read stamps carry the count:** 257 and 258. Readers don't change the version, so the optimistic stamp 256 still validates while they hold the lock. A writer can't get in (0).
- **Stamps don't identify readers:** `unlockRead(257)` worked twice: the check is only "same version, and some reader is present". The second call released the other reader's hold, so the real holder of 258 got `IllegalMonitorStateException`. RRWL would have caught this: it tracks holds per thread.
- **The write stamp 384** is 256 + 128. While it's held, optimistic reads and read locks return 0, and so does a second `tryWriteLock` from the same thread: **not reentrant**; `writeLock()` there would block forever.
- **Releasing the write adds 128:** 384 + 128 = 512, version 2. The old optimistic stamp 256 no longer validates. That's the whole optimistic-read mechanism.
- **Conversions:** read 513 → write 640 (513 − 1 + 128: drop my read, set the write bit) → read 769 (640 + 128 + 1: release the write, bumping the version, and add a reader) → optimistic 768 (769 − 1, reader bits cleared). With 2 readers, conversion to write returned 0.
- **130 readers:** stamps go 769, 770 … up to 894 (= 768 + 126) and then stay at 894 for readers 127–130; the extra 4 are in `readerOverflow`. `getReadLockCount()` adds them back: 130. Unlocking decrements the overflow first.
- **Bad stamps:** `unlockRead(12345)` (wrong version) and `unlockWrite(768)` (not a write stamp) throw.
- **RRWL's split:** after 2 writes and 1 read on one thread, the counts are `[Write locks = 2, Read locks = 1]`, which packs as `0x00010002`: 1 in the high half, 2 in the low half.
- **Downgrade works, upgrade doesn't:** after releasing both writes the thread still holds its read; then `writeLock().tryLock()` says false.
- **The 16-bit cap:** 65,535 read holds, then `Error("Maximum lock count exceeded")` (an `Error`, not an exception). The cap is on total read holds by all threads, not per thread.
- **Writer preference:** a thread holds a read and a writer is queued. A *new* reader's `tryLock(200 ms)` (which obeys the rules) waited and failed; its plain `tryLock()` barged in and succeeded; the thread *already* reading got a second hold, because blocking it would deadlock (the writer waits for it). Then the writer got in.
- **Part C:** program 7 shows bursts going past 126 readers (117, then 220 readers) and conversions of read stamps returning themselves; RW program 3 shows reentrant write (T0 twice), downgrade (T0 reads while writing), other threads refused, and an unmatched unlock rejected. The faithful Minis agreed with the real locks on every call; each planted bug was caught.
- **Which bugs were rare:** bug 7 (85 of 2,000) needs a write stamp converted to read and then an old optimistic stamp validated; bug 1 (132) needs a write released and an older stamp checked. Bug 12 (1,760) is common because unmatched unlocks are a frequent random call.

## 4. Read-heavy throughput, timed
> **In one line:** with no writes, optimistic reads ran 1,804–2,431 million operations a second on 8 threads, against 11.1–14.7 for `StampedLock.readLock`, 1.9–5.1 for RRWL, 30.0–36.6 for `ReentrantLock` and 4.9–7.3 for `synchronized`; with 1% writes the optimistic path fell to 98.2–109.2 and with 10% to 67.6–73.7.
>
> **Picture:** visitors who only glance at the wall counter never queue at the clicker.

```java
import java.lang.invoke.VarHandle;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class StampTimed {
    static final int THREADS = 8, MS = 300;
    static long x, y;                                   // invariant under every lock: x == y
    interface Guard { long read(); void write(); }

    static final Object MON = new Object();
    static final ReentrantLock RL = new ReentrantLock();
    static final ReentrantReadWriteLock RW = new ReentrantReadWriteLock();
    static final StampedLock SL = new StampedLock();
    static final LongAdder FAILED = new LongAdder(), TORN = new LongAdder();

    static final Guard SYNC = new Guard() {
        public long read() { synchronized (MON) { return x + y; } }
        public void write() { synchronized (MON) { x++; y++; } } };
    static final Guard LOCK = new Guard() {
        public long read() { RL.lock(); try { return x + y; } finally { RL.unlock(); } }
        public void write() { RL.lock(); try { x++; y++; } finally { RL.unlock(); } } };
    static final Guard RWL = new Guard() {
        public long read() { RW.readLock().lock(); try { return x + y; } finally { RW.readLock().unlock(); } }
        public void write() { RW.writeLock().lock(); try { x++; y++; } finally { RW.writeLock().unlock(); } } };
    static void slWrite() { long s = SL.writeLock(); try { x++; y++; } finally { SL.unlockWrite(s); } }
    static final Guard SREAD = new Guard() {
        public long read() { long s = SL.readLock(); try { return x + y; } finally { SL.unlockRead(s); } }
        public void write() { slWrite(); } };
    static final Guard SOPT = new Guard() {
        public long read() {
            long s = SL.tryOptimisticRead(); long a = x, b = y;          // copy the fields, then validate
            if (SL.validate(s)) { if (a != b) TORN.increment(); return a + b; }
            FAILED.increment();
            s = SL.readLock(); try { return x + y; } finally { SL.unlockRead(s); }
        }
        public void write() { slWrite(); } };

    /** All threads run for MS ms; each op is a write with probability writePct%. Returns million ops per second. */
    static double run(Guard g, int writePct) throws Exception {
        x = y = 0; FAILED.reset(); TORN.reset();
        LongAdder ops = new LongAdder(); AtomicBoolean stop = new AtomicBoolean(); CountDownLatch go = new CountDownLatch(1);
        Thread[] ts = new Thread[THREADS];
        for (int i = 0; i < THREADS; i++) {
            ts[i] = new Thread(() -> {
                ThreadLocalRandom r = ThreadLocalRandom.current(); long n = 0, sink = 0;
                try { go.await(); } catch (InterruptedException e) { }
                while (!stop.get()) {
                    for (int k = 0; k < 64; k++) { if (writePct > 0 && r.nextInt(100) < writePct) g.write(); else sink += g.read(); }
                    n += 64;
                }
                ops.add(n); if (sink == 42) System.out.print("");
            });
            ts[i].start();
        }
        long t0 = System.nanoTime(); go.countDown(); Thread.sleep(MS); stop.set(true);
        for (Thread t : ts) t.join();
        if (x != y) throw new AssertionError("lost update");
        return ops.sum() / ((System.nanoTime() - t0) / 1e9) / 1e6;
    }

    public static void main(String[] args) throws Exception {
        String[] names = {"synchronized", "ReentrantLock", "ReentrantReadWriteLock", "StampedLock readLock", "StampedLock optimistic"};
        Guard[] gs = {SYNC, LOCK, RWL, SREAD, SOPT};
        for (Guard g : gs) run(g, 10);                                  // warm-up
        System.out.println(THREADS + " threads, " + MS + " ms each, " + Runtime.getRuntime().availableProcessors() + " CPUs; million operations per second");
        System.out.printf("%-24s %10s %10s %10s%n", "", "reads only", "1% writes", "10% writes");
        double[][] res = new double[gs.length][3]; long[] failed = new long[3], torn = new long[3];
        int[] mix = {0, 1, 10};
        for (int i = 0; i < gs.length; i++) {
            for (int m = 0; m < 3; m++) { res[i][m] = run(gs[i], mix[m]); if (i == 4) { failed[m] = FAILED.sum(); torn[m] = TORN.sum(); } }
            System.out.printf("%-24s %10.1f %10.1f %10.1f%n", names[i], res[i][0], res[i][1], res[i][2]);
        }
        System.out.printf("optimistic: reads that failed validate and retook a read lock %,d / %,d / %,d; torn pairs (x != y) that passed validate %d%n",
            failed[0], failed[1], failed[2], torn[0] + torn[1] + torn[2]);
        // No lock on the read side: a reader sees the writer's half-done update.
        x = y = 0; AtomicBoolean stop = new AtomicBoolean();
        Thread w = new Thread(() -> { while (!stop.get()) slWrite(); }); w.start();
        long reads = 0, tornSeen = 0, t0 = System.nanoTime();
        while (System.nanoTime() - t0 < 200_000_000L) { VarHandle.acquireFence(); long a = x, b = y;   // the fence only stops the JIT hoisting the reads out of the loop
            reads++; if (a != b) tornSeen++; }
        stop.set(true); w.join();
        System.out.printf("reader with no lock beside a writer: torn pairs (x != y) %,d of %,d reads (%.2f%%)%n", tornSeen, reads, 100.0 * tornSeen / reads);
    }
}
```

Real output (JDK 21):

```text
8 threads, 300 ms each, 8 CPUs; million operations per second
                         reads only  1% writes 10% writes
synchronized                    5.2        5.1        4.5
ReentrantLock                  31.5       29.2       29.8
ReentrantReadWriteLock          4.3        8.0       13.8
StampedLock readLock           13.1       24.4       23.1
StampedLock optimistic       1987.5      109.2       70.9
optimistic: reads that failed validate and retook a read lock 0 / 129,947 / 58,703; torn pairs (x != y) that passed validate 0
reader with no lock beside a writer: torn pairs (x != y) 298,429 of 3,001,565 reads (9.94%)
```

| Guard (million ops a second, 7 runs) | reads only | 1% writes | 10% writes |
|---|---|---|---|
| `synchronized` | 4.9–7.3 | 4.6–9.9 | 4.3–6.1 |
| `ReentrantLock` | 30.0–36.6 | 27.3–31.5 | 27.3–31.8 |
| `ReentrantReadWriteLock` | 1.9–5.1 | 7.4–29.1 | 12.2–15.7 |
| `StampedLock.readLock` | 11.1–14.7 | 20.6–36.6 | 19.9–30.1 |
| `StampedLock` optimistic | 1,804–2,431 | 98.2–109.2 | 67.6–73.7 |

- **What each operation does:** read two `long` fields and add them, or (as a write) increment both. The critical section is tiny on purpose: it shows the cost of the lock itself.
- **A read lock is still a write to shared memory:** RRWL and `StampedLock.readLock` CAS the state on every acquire and release, so 8 readers fight over one cache line exactly as they would with a plain lock. With no writes RRWL (1.9–5.1) was the slowest of all here, below `synchronized`; it also updates its per-thread hold counter on every read. I don't know for sure why RRWL got *faster* when writes were added (7.4–29.1 at 1%); my guess is that a writer makes readers park briefly, so fewer of them CAS at the same moment.
- **`ReentrantLock` beat RRWL at every mix in every run, and `StampedLock.readLock` in every cell but two** (one run, t4, at 1% writes 36.6 against 31.5 and at 10% writes 30.1 against 29.4): when the work inside is a few nanoseconds, sharing it doesn't save anything and the read-write bookkeeping costs more. Read-write locks pay off when reads take long (a scan, a copy, I/O-free computation over a big structure) and writes are rare.
- **Optimistic reads write nothing shared:** with no writes every reader's line stays cached on its own core, so 8 threads scale almost perfectly: 1,804–2,431 million a second, more than 50 times `ReentrantLock` in the same run and far more than the others. With 1% writes every write invalidates the line holding the state, and readers that overlapped retry with a read lock: 60,325–130,738 failed validations in a 300 ms run (none at 0%); 24,258–58,703 at 10%.
- **Correctness:** among optimistic reads that passed `validate`, torn pairs (x ≠ y) were 0 in every run. A reader with no lock at all, beside a busy writer, saw x ≠ y in 6–36% of its reads.
- **`synchronized` at 4.9–7.3 million:** the monitor inflated under contention and threads park and wake; `ReentrantLock` spins and barges more cheaply on this box. Day 68 saw the same ordering.
- **One machine's numbers:** the ratios are the point, and they change with the size of the critical section.

## 5. Patterns in production practice
> **In one line:** use a plain lock or a concurrent collection first, a read-write lock for long reads, and `StampedLock` optimistic reads for tiny hot reads of a few fields.
>
> **Picture:** don't build a turnstile for a room people glance into.

- **First choice is no lock of your own:** `ConcurrentHashMap` (Day 79), `CopyOnWriteArrayList` for read-mostly lists (Day 84), an immutable snapshot in a `volatile` field or `AtomicReference` (swap the whole object on write) for configuration and routing tables.
- **RRWL fits:** a large in-memory structure (a cache index, a rules table) read by many threads with reads that take microseconds or more, and rare writes; always `lock(); try { … } finally { unlock(); }`.
- **`StampedLock` optimistic fits:** a small value object of a few primitive fields (a point, a price and quantity, a counter pair) read very often. The JDK's own example is a `Point` with `distanceFromOrigin()`.
- **The optimistic pattern:** `long s = sl.tryOptimisticRead(); copy fields into locals; if (!sl.validate(s)) { s = sl.readLock(); try { copy again } finally { sl.unlockRead(s); } } use the locals.` Never act on the copies (index an array, follow a reference, call out) before validating.
- **Writers starve?** In non-fair RRWL, new readers wait behind a queued writer, so a steady read load doesn't starve writers. `StampedLock` has no fairness setting; its queue is FIFO for blocked threads (as I know it).
- **Downgrade for "update then read consistently":** write lock → read lock → unlock write; RRWL documents this, and `StampedLock.tryConvertToReadLock` does it in one call.
- **No reentrancy in `StampedLock`:** don't call a method that takes the lock from inside another that holds it; it deadlocks on itself with no error. Keep locked code flat.
- **Virtual threads:** both locks park through `LockSupport`, so they unmount a virtual thread (Day 90); `synchronized` pins in JDK 21.
- **Interrupts and timeouts:** `readLockInterruptibly`, `tryWriteLock(time, unit)` and the RRWL `tryLock(time, unit)` exist for code that must give up.

## 6. Java built-ins used today, explained
> **In one line:** what each call does inside, as far as the outputs and my knowledge of the JDK go.
>
> **Picture:** the gears behind each button.

- **`rw.readLock().lock()`** → AQS `acquireShared(1)` → `tryAcquireShared`: if another thread holds the write lock, fail; if `readerShouldBlock()` (a writer is first in the queue, non-fair; any queued predecessor, fair) and this thread holds no read, fail; otherwise CAS `state + 65,536` and bump this thread's hold count. A failure enqueues the thread and parks it (Day 85). At 65,535 reads it throws `Error`.
- **`rw.readLock().tryLock()`:** the same CAS loop but **without** the `readerShouldBlock` check: it barges past a queued writer (part B). The timed `tryLock(t, unit)` goes through the normal rules.
- **`rw.readLock().unlock()`:** decrements this thread's hold count (throws `IllegalMonitorStateException` if it is 0), then CAS `state − 65,536`; when the total reaches 0, wakes the queued writer.
- **`rw.writeLock().lock()`** → `tryAcquire`: if `state != 0`, succeed only if there are no reads and the owner is this thread (reentry, +1, `Error` at 65,535); if `state == 0`, CAS to 1 (non-fair: `writerShouldBlock()` is false) and set the owner. Otherwise queue and park.
- **`rw.writeLock().unlock()`:** owner check, `state − 1`; at write count 0 clear the owner and wake the next queued thread(s); a run of queued readers wakes one after another (shared propagation).
- **`getReadLockCount()`, `getReadHoldCount()`, `getWriteHoldCount()`, `isWriteLocked()`, `isWriteLockedByCurrentThread()`, `getQueueLength()`:** read `state`, the per-thread counter, the owner and the queue; `getWriteHoldCount()` is 0 unless you own the lock.
- **`sl.tryOptimisticRead()`:** one volatile read: `(s & WBIT) == 0 ? s & SBITS : 0`. O(1), no write.
- **`sl.validate(stamp)`:** `VarHandle.acquireFence()` then `(stamp & SBITS) == (state & SBITS)`. Without the fence, the field reads above it could be reordered after the state read and see a later write than the one validated.
- **`sl.tryReadLock()` / `readLock()`:** if the write bit is clear: below 126 readers, CAS `state + 1`; at 126, lock the reader bits briefly (set them to 127) and increment `readerOverflow`, returning the stamp with 126. `readLock()` queues and parks if a writer holds the lock or (as I know it) one is queued.
- **`sl.tryWriteLock()` / `writeLock()`:** if `state & ABITS == 0`, CAS to `state | 128`; the stamp is the new state.
- **`sl.unlockWrite(stamp)`:** throws unless `stamp == state` and has the write bit; then `state += 128` (and if that wraps to 0, set 256), which clears the write bit and bumps the version; wakes waiters.
- **`sl.unlockRead(stamp)`:** throws unless the stamp has reader bits, its version matches and some reader is present; then decrements `readerOverflow` if non-zero, else `state − 1`. It can't tell which reader you are (part A).
- **`sl.tryConvertToWriteLock(s)`:** from a write stamp: returns it; from an optimistic stamp with the lock free: takes the write lock; from a read stamp when you're the only reader: `state − 1 + 128`; otherwise 0.
- **`sl.tryConvertToReadLock(s)`:** from write: release (version + 1) and add a reader; from optimistic: take a read lock if no writer; from read: returns it.
- **`sl.tryConvertToOptimisticRead(s)`:** from write: release and return the new state; from read: release the read and return the masked state; from optimistic: returns it if still valid.
- **`sl.tryUnlockRead()` / `tryUnlockWrite()`:** release one read or the write without a stamp, for recovery code; return false if there's nothing to release.
- **`sl.asReadLock()`, `asWriteLock()`, `asReadWriteLock()`:** `Lock` views without stamps for APIs that need a `Lock`; still not reentrant, no conditions.
- **`VarHandle.acquireFence()`:** used in `StampTimed`'s unlocked reader only so the JIT can't hoist the field reads out of the loop.

## 7. Common mistakes
> **In one line:** most bugs come from expecting `StampedLock` to behave like RRWL, or RRWL to be fast.
>
> **Picture:** a cardboard turnstile on a busy door.

1. **Upgrading an RRWL read to write with `lock()`:** the thread waits for itself forever. Release the read and take the write, then re-check the condition, or use `StampedLock.tryConvertToWriteLock`.
2. **Re-entering a `StampedLock`:** a method holding the write lock calls another that takes it: self-deadlock, no exception, no owner in the thread dump.
3. **Using optimistic copies before `validate`:** an index read from one field and an array from another may not match; using them can throw `ArrayIndexOutOfBoundsException` or worse before you get to the check.
4. **Forgetting the fallback:** if `validate` fails you must re-read under a read lock (or retry); returning the bad copy is a race.
5. **Reading a mutable object optimistically:** copying a reference is fine, but reading fields of that object after validation isn't protected; copy primitives or immutable objects.
6. **Passing the wrong stamp:** stamps are values, not owners; `unlockRead` with another reader's stamp succeeds and releases their hold (part A). Keep each stamp in a local next to its `try`/`finally`.
7. **A read-write lock around a few nanoseconds of work:** slower than a plain lock (section 4). Measure first.
8. **Holding a read lock while calling out (I/O, a remote call):** every writer, and in non-fair RRWL every new reader behind that writer, waits for the slowest call.
9. **Expecting fairness to fix starvation for free:** fair mode makes every acquire check the queue and hands off more often; throughput drops.
10. **65,535 holds:** recursive code that takes a read lock per level can hit `Error("Maximum lock count exceeded")`; it's an `Error`, so ordinary `catch (Exception e)` won't see it.
11. **Unlocking in the wrong `finally`:** for RRWL, unlock the same lock you locked (read vs write); unlocking the write lock you don't own throws `IllegalMonitorStateException`.

## 8. Every-corner checklist
> **In one line:** the cases to think through before choosing or reviewing one of these locks.
>
> **Picture:** walk round the room before opening it.

- [ ] How long is a read, how long is a write, and how many of each per second? (A read-write lock helps only for long reads and rare writes.)
- [ ] Could a concurrent collection, `volatile` immutable snapshot or `AtomicReference` replace the lock?
- [ ] Does any code path re-enter the lock (callbacks, listeners, recursion)? Then not `StampedLock`.
- [ ] Does any reader ever need to become a writer? RRWL: release and re-check; `StampedLock`: `tryConvertToWriteLock` with a fallback.
- [ ] Optimistic reads: only primitives or immutable values copied into locals; nothing used before `validate`; a fallback under a read lock.
- [ ] Every `lock` paired with `unlock` in `finally`, with the same lock and the same stamp.
- [ ] Is anything slow (I/O, logging to a remote sink) done while holding the lock?
- [ ] Fair or non-fair? Default non-fair unless you measured writer starvation.
- [ ] Could total read holds reach 65,535 (deep recursion, many threads holding at once)?
- [ ] Interruptible or timed acquisition needed (request deadlines, shutdown)?
- [ ] Do you need a `Condition`? Only RRWL's write lock supports one.
- [ ] Virtual threads: both park and unmount; check no `synchronized` blocks around blocking calls (JDK 21).

## 9. Interview questions with answers
> **In one line:** short, exact answers you can say out loud.
>
> **Picture:** the counter on the wall, explained in a minute.

1. **How does `ReentrantReadWriteLock` store its state?** In AQS's single `int`: the high 16 bits count read holds by all threads, the low 16 bits count the writer's reentrant holds. Per-thread read counts live in a `ThreadLocal`, with caches for the first and last reader. So at most 65,535 of each.
2. **Why can't a reader upgrade to a writer?** The write lock needs zero read holds; your own read is one of them, so you'd wait for yourself. Two readers trying to upgrade would also deadlock each other. Release, take the write lock and re-check.
3. **Why is downgrading allowed?** A writer is alone, so it can add a read hold safely; releasing the write then leaves it reading with no window for another writer.
4. **Do writers starve in RRWL?** In non-fair mode a new reader waits if the first queued thread is a writer, so a stream of readers can't hold writers off forever; threads that already hold a read can still re-enter. `tryLock()` ignores that and barges.
5. **What's in a `StampedLock` stamp?** The lock's `long` state: a version in bits 8 and up, the write bit (bit 7), and a 7-bit reader count; readers past 126 go to an overflow counter. Releasing the write lock adds 128, bumping the version.
6. **How does an optimistic read work?** `tryOptimisticRead()` returns the state without reader bits (0 if write-locked); you copy the fields; `validate(stamp)` checks that the version and write bit haven't changed. No shared memory is written, so readers don't contend.
7. **Why does `validate` need a fence?** Your field loads must happen before the state is re-read. `validate` does an acquire fence first; without it the CPU or JIT could move a field read after the check and you'd accept a value written after the stamp.
8. **Is `StampedLock` reentrant?** No. A second `writeLock()` from the same thread blocks forever, and read stamps don't identify a thread. It has no `Condition` either.
9. **When is a read-write lock slower than a plain lock?** When the work inside is short: every read still CASes one shared word, and RRWL also keeps per-thread counts. In section 4 `ReentrantLock` beat RRWL at every mix in every run.
10. **What happens on the 65,536th read hold?** `Error("Maximum lock count exceeded")`, shown in part B.
11. **RRWL or `StampedLock`?** RRWL when you need reentrancy, conditions, owner tracking or the simpler API; `StampedLock` for very hot, very short reads of a few fields, with optimistic reads and careful code.
12. **What does `tryConvertToWriteLock` do from a read stamp?** If you're the only reader, it turns your read into the write lock in one step (state − 1 + 128); with other readers it returns 0 and you must release and retry.

## 10. Scenario-based questions
> **In one line:** real situations and what to do.
>
> **Picture:** the museum on a busy day.

1. **A pricing service keeps a 200 MB rules table, reloaded every 10 minutes, read by every request.** Don't lock reads at all: build the new table off to the side and swap a `volatile` reference (or `AtomicReference`). If in-place updates are required, RRWL with writes kept short.
2. **A hot `Position(lat, lon)` updated 10 times a second and read 1 million times a second.** `StampedLock` optimistic reads copying two doubles, with a read-lock fallback; or an immutable `Position` record in a `volatile` field, which is simpler and equally fast.
3. **A thread dump shows 200 threads `WAITING` on an RRWL read lock and one waiting on the write lock.** A reader holds the lock for a long time (look for it in `RUNNABLE` or in I/O); the writer is queued and new readers wait behind it. Shorten the read section; move I/O out.
4. **Production hangs; the dump shows a thread parked in `StampedLock.writeLock` and nobody else holding anything visible.** Likely re-entry: the same thread already holds it higher up the stack. `StampedLock` has no owner to show. Look at that thread's stack for two calls into locked methods.
5. **A colleague replaced `synchronized` with RRWL "for performance" around a `HashMap` get/put and throughput fell.** Expected for tiny critical sections (section 4); use `ConcurrentHashMap`.
6. **Code takes a read lock, finds a cache miss, then calls `writeLock().lock()` and freezes.** Upgrade deadlock. Release the read lock first, take the write lock, check again whether another thread filled the entry, then fill it.
7. **A recursive tree walker takes the read lock at every node and crashes with `Error: Maximum lock count exceeded` on a deep tree.** Take the lock once at the top and walk without re-locking.
8. **An optimistic reader sometimes throws `ArrayIndexOutOfBoundsException`.** It used the copied index on the copied array before `validate`. Copy, validate, then use; or check the index range before using it.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 91 practice problems](day-91-practice-problems.md): P01–P12, each modelling a piece of today's machinery exactly (the 16/16 split, per-thread holds, writer preference, stamps, overflow, conversions, validate), with Python cross-checks and planted bugs.
- **Quick revision:**
  - RRWL: AQS `int`, reads in the high 16 bits, writer holds in the low 16; per-thread holds in a `ThreadLocal`; cap 65,535 → `Error`.
  - Downgrade yes, upgrade no (self-deadlock); non-fair new readers wait behind a queued writer, `tryLock()` barges.
  - `StampedLock`: `long` = version | W (bit 7) | 7 reader bits; 126 readers then `readerOverflow`; write release adds 128.
  - Optimistic: stamp, copy to locals, `validate` (fence + version compare), fall back to a read lock.
  - Not reentrant, no owner, no `Condition`; stamps don't identify readers.
  - Timed here, no writes, million ops a second: optimistic 1,804–2,431, `StampedLock.readLock` 11.1–14.7, RRWL 1.9–5.1, `ReentrantLock` 30.0–36.6, `synchronized` 4.9–7.3.
