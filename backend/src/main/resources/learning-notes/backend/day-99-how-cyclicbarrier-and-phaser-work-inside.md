# Backend Day 99: How CyclicBarrier and Phaser Work Inside (`CyclicBarrier` is a **`ReentrantLock`, one `Condition`, a counter and a `Generation` object** whose `broken` flag tells every waiter at once that the round failed; `Phaser` keeps its **whole state in one 64-bit word**: a termination bit, a 31-bit phase, 16 bits of registered parties and 16 bits of parties still to arrive, changed by compare-and-set, with waiters that **spin before they park**; rebuilt here and checked against the JDK, bit for bit for the Phaser; and, timed, a `Phaser` round at 4,647.2–6,363.2 thousand per second against 203.7–226.0 thousand for `CyclicBarrier` with 2 threads)

**Goal:**
- Know `CyclicBarrier`'s parts: `lock`, `trip` (the condition), `parties`, `count`, `barrierCommand` and `generation`; how `await` counts down, who runs the barrier action (the last thread to arrive), what index each thread gets back, and how a timeout, an interrupt, a failing action or `reset()` **breaks** the barrier for everyone.
- Know `Phaser`'s state word and its special values: `EMPTY` (counts = 1, meaning "no parties"), the termination bit (which makes `getPhase()` negative), the phase wrapping at `Integer.MAX_VALUE`, and the 65,535-party limit; what `register`, `arrive`, `arriveAndDeregister`, `arriveAndAwaitAdvance`, `awaitAdvance` and `onAdvance` do to it.
- Know how waiting works: the barrier parks every waiter on a condition; the phaser spins a few hundred times first, then pushes a node on one of two lock-free stacks (by phase parity) and parks through `ForkJoinPool.managedBlock`; and tiered phasers (children registered with a parent) to spread contention.
- Ready for: "How is CyclicBarrier implemented?", "What happens to the other threads when one times out?", "What's the difference between CyclicBarrier, CountDownLatch and Phaser?", "How does Phaser store its state?", "Why does getPhase() return a negative number?", "Why is Phaser so much faster in a microbenchmark?".

**Run:** `javac BarLab.java && java BarLab` on JDK 21 (about 25 s, most of it planted barrier bugs that make threads wait for timeouts; part 1 starts a child JVM with `--add-opens java.base/java.util.concurrent=ALL-UNNAMED` to read the Phaser's private `state` field, so run it from compiled classes, not the single-file launcher). The timed part uses the lab's classes: `javac BarLab.java BarTimed.java && java BarTimed` (about 15 s).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The JDK source wasn't on the box: I read `CyclicBarrier` and `Phaser` with `javap -p -constants` and `javap -c -p` (the field list, the constants, and the bytecode of `doArrive`, `doRegister`, `forceTermination` and `internalAwaitAdvance`). What I say about the source's comments and design history is as I know it.
- `BarLab` printed the same output on 6 runs (md5 `39021cdf`), and the pasted output is a 7th.
- **The checks, with the real JDK as the reference:**
  - **Phaser, behaviour:** 2,000 random operation sequences (seeds 99,000 to 100,999, spread by multiplying by a large odd constant): 0–4 starting parties, half with an `onAdvance` that stops after phase 0–3, and 1–40 operations each (`arrive`, `arriveAndDeregister`, `register`, `bulkRegister` with 0–3, 65,530–65,535 or −1, `arriveAndAwaitAdvance` only when it can't block, `awaitAdvance` of another phase, `forceTermination`). After every step the return value or exception class and all five getters must match. Plus 7 scripted tests.
  - **Phaser, raw bits:** the same 2,000 sequences in a child JVM that reads the JDK's private `state` with a `VarHandle`: my `MiniPhaser`'s 64-bit word must equal the JDK's after every step. The child also sets a JDK phaser's state to phase 2,147,483,647 and shows the wrap to 0.
  - **CyclicBarrier:** 6 thread scenarios (normal rounds, timeout then reset, interrupt, a throwing action, reset with a waiter, a broken barrier staying broken) run on both the JDK's barrier and my `MiniBarrier`; outcomes are sorted lists of what each thread got, so thread timing doesn't change them. Plus a stress run: 4 threads × 2,000 rounds.
  - **12 planted bugs** (6 in each copy) must each change at least one result.
- `BarTimed`'s numbers are ranges over 7 runs (6 before the build plus the one pasted), each the best of 3 repetitions of 20,000 rounds. The CPU column comes from `OperatingSystemMXBean.getProcessCpuTime()`, which on this box moves in steps of about 10 ms, so per-round values are multiples of 0.5 µs.
- **What I changed after a run:**
  - `BarTimed`'s first version hung: my tiered-phaser setup gave each thread its own child (`kids[next++]`) instead of one child per pair, so the third thread got an `ArrayIndexOutOfBoundsException`, died, and its partner waited forever. I found it with `jstack` (the waiter was parked in `Phaser$QNode.block` via `ForkJoinPool.managedBlock`), fixed it to `kids[next++ / 2]`, and reran.
  - After the first timed run showed the `Phaser` about 20 times faster, I added the `MiniPhaser+spin` row and the CPU column to test my explanation (spinning before parking). For that row `MiniPhaser.state` became `volatile`, and I reran the lab's 6 md5 runs afterwards; the md5 above is from after the change.
  - Small clean-ups in the lab before the md5 runs: a clearer scenario 2, the table's dummy step removed, an `EMPTY` example row added.
- It builds on backend Day 68 (locks and synchronizers: the APIs), Day 85 (`AbstractQueuedSynchronizer`, which `CountDownLatch` and `ReentrantLock` use), Day 69 (CAS and atomics) and Day 88 (`ForkJoinPool`, whose `managedBlock` the phaser calls).

---

## 1. Simple explanation
> **In one line:** a barrier makes a group of threads wait until all of them have arrived, then lets them all go and starts again; a phaser is the same idea where threads can join and leave between rounds.
>
> **Picture:** a tour guide at each museum room. `CyclicBarrier`: a fixed group of 4; the guide counts heads, and when the 4th arrives the guide reads a note (the barrier action) and everyone moves to the next room. If one tourist gives up waiting, the guide tells *everyone* the tour is broken. `Phaser`: a guide with a clicker showing "room number, people in the group, people still missing"; people can join or leave the group at any room.

- **`CountDownLatch`:** one gate, opens once when a count reaches 0 (Day 85: it's an AQS with the count in `state`).
- **`CyclicBarrier`:** N threads meet, again and again; optional action when all have arrived.
- **`Phaser`:** like a barrier, but the number of parties can change, threads can arrive without waiting, and phases are numbered.

## 2. Key definitions
> **In one line:** party, generation, broken barrier, arrival index, phase, the state word, EMPTY, termination, tiering.
>
> **Picture:** the guide's clipboard.

- **Party:** a participant the barrier or phaser waits for (usually a thread, but a phaser counts registrations, not threads).
- **Generation (`CyclicBarrier$Generation`):** one object per round with a single `boolean broken`. A waiter remembers its generation; when it wakes, "my generation was replaced" means the round finished, "my generation is broken" means it failed.
- **Broken barrier:** after a timeout, an interrupt, a failing action or a `reset()`, the current generation is marked broken and every waiter gets `BrokenBarrierException` (the one that caused it gets its own exception); new `await` calls fail immediately until `reset()`.
- **Arrival index:** `await()` returns `parties − 1` for the first thread to arrive and 0 for the last, which is the one that ran the action.
- **Phase:** the round number of a phaser, 0, 1, 2, …, wrapping from 2,147,483,647 back to 0.
- **State word:** the phaser's `private volatile long state`: bit 63 terminated, bits 32–62 phase, bits 16–31 registered parties, bits 0–15 unarrived parties.
- **EMPTY:** the value 1 in the low 32 bits, meaning "0 parties". It can't be 0, because 0 unarrived with some parties means "everyone has arrived, advancing now".
- **Termination:** when `onAdvance(phase, registeredParties)` returns true (by default: when no parties are left) or `forceTermination()` is called, bit 63 is set, so `getPhase()` (the top 32 bits as an `int`) is negative: `Integer.MIN_VALUE + phase`.
- **Tiered phaser:** a phaser created with a parent; it registers with the parent as one party while it has parties of its own, so many threads hit many small state words instead of one.

## 3. The program: both classes rebuilt and compared with the JDK
> **In one line:** part 1 shows the JDK's state word changing and compares it with mine bit for bit, part 2 compares behaviour on 2,000 random sequences, part 3 runs thread scenarios on both barriers, part 4 plants 12 bugs.
>
> **Picture:** the guide's clicker opened up, and a stand-in guide shadowing the real one.

```java
import java.lang.invoke.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;
import java.util.function.*;

public class BarLab {                                                           // Backend Day 99: how CyclicBarrier and Phaser work inside, rebuilt and checked against the JDK
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }

    // ================= MiniPhaser: the JDK's single 64-bit state word =================
    // bit 63: terminated | bits 32-62: phase | bits 16-31: registered parties | bits 0-15: parties not yet arrived
    static final class MiniPhaser {
        static final long TERM = 1L << 63, PARTIES_MASK = 0xffff0000L; static final int EMPTY = 1, MAXP = 0xffff, MAX_PHASE = Integer.MAX_VALUE;
        volatile long state; final int stopAfter;                                // volatile so a spinning waiter can read it without the lock                                         // stopAfter < 0: the default onAdvance (stop when nobody is registered)
        MiniPhaser(int parties, int stopAfter) {
            if (parties < 0 || parties > MAXP) throw new IllegalArgumentException("Illegal number of parties");
            this.stopAfter = stopAfter;
            state = parties == 0 ? (bug("NOEMPTY") ? 0 : EMPTY) : ((long) parties << 16) | parties;   // "no parties" can't be counts 0: that means "everyone arrived"
        }
        boolean onAdvance(int phase, int registered) { return stopAfter >= 0 ? phase >= stopAfter || registered == 0 : registered == 0; }
        static int unarrivedOf(long s) { int c = (int) s; return c == EMPTY ? 0 : c & 0xffff; }
        synchronized int getPhase() { return (int) (state >>> 32); }
        synchronized int getRegisteredParties() { return (int) state >>> 16; }
        synchronized int getUnarrivedParties() { return unarrivedOf(state); }
        synchronized int getArrivedParties() { int c = (int) state; return c == EMPTY ? 0 : (c >>> 16) - (c & 0xffff); }
        synchronized boolean isTerminated() { return state < 0; }
        synchronized void forceTermination() { if (state >= 0) { state |= TERM; notifyAll(); } }
        int register() { return doRegister(1); }
        int bulkRegister(int r) { if (r < 0) throw new IllegalArgumentException(); if (r == 0) return getPhase(); return doRegister(r); }
        synchronized int doRegister(int r) {
            long s = state, adj = ((long) r << 16) | r; int counts = (int) s, parties = counts >>> 16, unarrived = counts & 0xffff, phase = (int) (s >>> 32);
            if (!bug("REGCHECKAFTERTERM") && r > MAXP - parties) throw new IllegalStateException("too many parties");   // checked before the terminated check
            if (phase < 0) return phase;                                         // terminated: registering does nothing
            if (bug("REGCHECKAFTERTERM") && r > MAXP - parties) throw new IllegalStateException("too many parties");
            if (counts != EMPTY) { if (unarrived == 0) throw new IllegalStateException("would wait for the advance"); state = s + adj; }
            else state = ((long) phase << 32) | adj;                             // from EMPTY: the counts become exactly the new parties
            return phase;
        }
        int arrive() { return doArrive(1, false); }
        int arriveAndDeregister() { return doArrive(bug("DEREGNOPARTY") ? 1 : 0x10001, false); }
        synchronized int doArrive(int adj, boolean await) {
            long s = state; int phase = (int) (s >>> 32);
            if (phase < 0) return phase;
            int counts = (int) s, unarrived = counts == EMPTY && !bug("ARRIVEEMPTY") ? 0 : counts & 0xffff;
            if (unarrived <= 0) throw new IllegalStateException("arrived more than registered");
            s -= adj; state = s;
            if (unarrived == 1) {                                                // the last arrival advances the phase
                long n = s & PARTIES_MASK; int nextUnarrived = (int) n >>> 16;
                if (onAdvance(bug("ONADVANCENEXTPHASE") ? phase + 1 : phase, nextUnarrived)) n |= TERM;
                else if (nextUnarrived == 0) n |= bug("NOEMPTY") ? 0 : EMPTY;
                else n |= bug("NEXTUNARRIVEDZERO") ? 0 : nextUnarrived;
                int next = (phase + 1) & MAX_PHASE;
                n |= (long) (bug("TERMNOPHASE") && n < 0 ? phase : next) << 32;
                state = n; notifyAll();
                return await ? next : phase;                                     // arriveAndAwaitAdvance returns the next phase, even if it just terminated
            }
            if (!await) return phase;
            while ((int) (state >>> 32) == phase) { try { wait(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return (int) (state >>> 32); } }
            return (int) (state >>> 32);
        }
        int arriveAndAwaitAdvance() { return doArrive(1, true); }
        int arriveSpinThenWait(int spins) {                                      // for BarTimed: spin on the phase first (as the JDK's Phaser does), then block
            int phase = doArrive(1, false); if (phase < 0) return phase;
            for (int i = 0; i < spins; i++) { int p = (int) (state >>> 32); if (p != phase) return p; Thread.onSpinWait(); }
            synchronized (this) { while ((int) (state >>> 32) == phase) { try { wait(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; } } return (int) (state >>> 32); }
        }
        synchronized int awaitAdvance(int phase) { if (phase < 0) return phase; while (getPhase() == phase) { try { wait(); } catch (InterruptedException e) { return getPhase(); } } return getPhase(); }
    }

    // ---- random operation sequences, run on the JDK and on the mini version ----
    static Phaser jdkPhaser(int p, int stopAfter) {
        return stopAfter < 0 ? new Phaser(p) : new Phaser(p) { protected boolean onAdvance(int ph, int reg) { return ph >= stopAfter || reg == 0; } };
    }
    interface Ops { int reg(); int bulk(int r); int arrive(); int dereg(); int aaa(); int awaitAdv(int p); void force(); int phase(); int registered(); int arrived(); int unarrived(); boolean term(); }
    static Ops ops(Phaser p) { return new Ops() { public int reg() { return p.register(); } public int bulk(int r) { return p.bulkRegister(r); } public int arrive() { return p.arrive(); } public int dereg() { return p.arriveAndDeregister(); }
        public int aaa() { return p.arriveAndAwaitAdvance(); } public int awaitAdv(int x) { return p.awaitAdvance(x); } public void force() { p.forceTermination(); } public int phase() { return p.getPhase(); }
        public int registered() { return p.getRegisteredParties(); } public int arrived() { return p.getArrivedParties(); } public int unarrived() { return p.getUnarrivedParties(); } public boolean term() { return p.isTerminated(); } }; }
    static Ops ops(MiniPhaser p) { return new Ops() { public int reg() { return p.register(); } public int bulk(int r) { return p.bulkRegister(r); } public int arrive() { return p.arrive(); } public int dereg() { return p.arriveAndDeregister(); }
        public int aaa() { return p.arriveAndAwaitAdvance(); } public int awaitAdv(int x) { return p.awaitAdvance(x); } public void force() { p.forceTermination(); } public int phase() { return p.getPhase(); }
        public int registered() { return p.getRegisteredParties(); } public int arrived() { return p.getArrivedParties(); } public int unarrived() { return p.getUnarrivedParties(); } public boolean term() { return p.isTerminated(); } }; }
    record Seq(int parties, int stopAfter, int[] ops, int[] args) {}
    static Seq seq(long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); int n = 1 + r.nextInt(40); int[] o = new int[n], a = new int[n];
        for (int i = 0; i < n; i++) { int u = r.nextInt(100); o[i] = u < 30 ? 0 : u < 50 ? 1 : u < 65 ? 2 : u < 75 ? 3 : u < 77 ? 4 : u < 78 ? 5 : u < 88 ? 6 : u < 94 ? 7 : u < 97 ? 8 : 9;
            a[i] = o[i] == 3 ? r.nextInt(4) : o[i] == 4 ? 65_530 + r.nextInt(6) : o[i] == 7 ? (r.nextBoolean() ? 1 : -1 - r.nextInt(3)) : 0; }
        return new Seq(r.nextInt(5), r.nextBoolean() ? -1 : r.nextInt(4), o, a);
    }
    // 0 arrive, 1 arriveAndDeregister, 2 register, 3 bulkRegister(0..3), 4 bulkRegister(65,530..65,535), 5 bulkRegister(-1), 6 arriveAndAwaitAdvance (only if it can't block), 7 awaitAdvance(another phase), 8 forceTermination, 9 nothing
    static final String[] NAMES = {"arrive", "deregister", "register", "bulk", "bulkBig", "bulkNeg", "arriveAndAwait", "awaitAdvance", "force", "look"};
    static String trace(Ops p, Seq s, LongSupplier raw) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.ops().length; i++) {
            int op = s.ops()[i]; String res;
            if (op == 6 && !(p.term() || p.unarrived() <= 1)) op = 9;            // arriveAndAwaitAdvance would block: skip it
            try { res = switch (op) { case 0 -> "" + p.arrive(); case 1 -> "" + p.dereg(); case 2 -> "" + p.reg(); case 3, 4 -> "" + p.bulk(s.args()[i]); case 5 -> "" + p.bulk(-1); case 6 -> "" + p.aaa();
                    case 7 -> { int x = s.args()[i] > 0 ? p.phase() + 1 : s.args()[i]; if (x == p.phase()) x++; yield "" + p.awaitAdv(x); } case 8 -> { p.force(); yield "-"; } default -> "-"; }; }
            catch (RuntimeException e) { res = e.getClass().getSimpleName(); }
            sb.append(NAMES[op]).append('=').append(res).append(" [").append(p.phase()).append(',').append(p.registered()).append(',').append(p.arrived()).append(',').append(p.unarrived()).append(',').append(p.term() ? 'T' : '-').append(raw == null ? "" : "," + Long.toHexString(raw.getAsLong())).append("] ");
        }
        return sb.toString();
    }
    static int phaserMismatches(int n) {
        int bad = 0;
        for (int k = 0; k < n; k++) { Seq s = seq(99_000 + k); String a, b;
            try { a = trace(ops(jdkPhaser(s.parties(), s.stopAfter())), s, null); } catch (Throwable t) { a = "jdk " + t; }
            try { b = trace(ops(new MiniPhaser(s.parties(), s.stopAfter())), s, null); } catch (Throwable t) { b = "mini " + t; }
            if (!a.equals(b)) bad++; }
        return bad;
    }

    // ---- the child JVM: compare the raw 64-bit state word (needs --add-opens) ----
    static void rawCheck() throws Exception {
        VarHandle st = MethodHandles.privateLookupIn(Phaser.class, MethodHandles.lookup()).findVarHandle(Phaser.class, "state", long.class);
        int bad = 0;
        for (int k = 0; k < 2_000; k++) { Seq s = seq(99_000 + k); Phaser jp = jdkPhaser(s.parties(), s.stopAfter()); MiniPhaser mp = new MiniPhaser(s.parties(), s.stopAfter());
            if (!trace(ops(jp), s, () -> (long) st.get(jp)).equals(trace(ops(mp), s, () -> mp.state))) bad++; }
        System.out.println("  raw state word: " + bad + " of 2,000 sequences differ between the JDK's Phaser and MiniPhaser");
        Phaser p = new Phaser(3); String[] steps = {"new Phaser(3)", "arrive()", "arrive()", "register()", "arriveAndDeregister()", "arrive()  (the last one: advance)", "arriveAndDeregister() x2", "forceTermination()"};
        System.out.printf("  %-34s %-18s %s%n", "after", "state (hex)", "terminated | phase | parties | unarrived");
        Runnable[] act = {() -> {}, p::arrive, p::arrive, p::register, p::arriveAndDeregister, p::arrive, () -> { p.arriveAndDeregister(); p.arriveAndDeregister(); }, p::forceTermination};
        for (int i = 0; i < act.length; i++) { act[i].run(); long v = (long) st.get(p);
            System.out.printf("  %-34s %016x   %d | %d | %d | %d%s%n", steps[i], v, v >>> 63, (v >>> 32) & 0x7fffffff, (v >>> 16) & 0xffff, v & 0xffff, (int) v == 1 ? "  (counts = 1: the EMPTY marker, no parties)" : ""); }
        Phaser e = new Phaser(0) { protected boolean onAdvance(int ph, int reg) { return false; } }; e.register(); e.arriveAndDeregister(); long v = (long) st.get(e);
        System.out.printf("  %-34s %016x   counts = 1: the EMPTY marker (0 parties), so the phaser didn't terminate%n", "never-stopping: register, leave", v);
        Phaser w = new Phaser(2); st.set(w, ((long) Integer.MAX_VALUE << 32) | (2L << 16) | 2); w.arrive(); w.arrive();
        System.out.println("  phase wrap: state set to phase 2,147,483,647 with 2 parties; after 2 arrivals getPhase() = " + w.getPhase() + " (masked with MAX_PHASE, never negative)");
    }

    // ================= MiniBarrier: a lock, one condition, a generation object =================
    interface Bar { int await(long ms) throws Exception; void reset(); boolean isBroken(); int waiting(); }
    static final class MiniBarrier implements Bar {
        static final class Generation { boolean broken; }
        final ReentrantLock lock = new ReentrantLock(); final Condition trip = lock.newCondition(); final int parties; final Runnable action; Generation gen = new Generation(); int count;
        MiniBarrier(int parties, Runnable action) { this.parties = parties; this.action = action; count = parties; }
        void nextGeneration() { trip.signalAll(); if (!bug("NORESETCOUNT")) count = parties; gen = new Generation(); }
        void breakBarrier() { gen.broken = true; count = parties; trip.signalAll(); }
        public int await(long ms) throws Exception {                             // ms <= 0: wait without a timeout
            lock.lock();
            try {
                Generation g = gen;
                if (g.broken) throw new BrokenBarrierException();
                if (Thread.interrupted()) { breakBarrier(); throw new InterruptedException(); }
                int index = --count;
                if (index == 0) {                                                // the last to arrive runs the action, then opens the next generation
                    boolean ran = false;
                    try { if (action != null) action.run(); ran = true; nextGeneration(); return 0; }
                    finally { if (!ran && !bug("ACTIONNOBREAK")) breakBarrier(); }
                }
                long nanos = TimeUnit.MILLISECONDS.toNanos(ms);
                for (;;) {
                    try { if (ms <= 0) trip.await(); else if (nanos > 0) nanos = trip.awaitNanos(nanos); }
                    catch (InterruptedException ie) { if (g == gen && !g.broken) { if (!bug("INTERRUPTNOBREAK")) breakBarrier(); throw ie; } Thread.currentThread().interrupt(); }
                    if (g.broken) throw new BrokenBarrierException();
                    if (g != gen) return bug("INDEXUP") ? parties - 1 - index : index;
                    if (ms > 0 && nanos <= 0) { if (!bug("TIMEOUTNOBREAK")) breakBarrier(); throw new TimeoutException(); }
                }
            } finally { lock.unlock(); }
        }
        public void reset() { lock.lock(); try { if (!bug("RESETNOBREAK")) breakBarrier(); nextGeneration(); } finally { lock.unlock(); } }
        public boolean isBroken() { lock.lock(); try { return gen.broken; } finally { lock.unlock(); } }
        public int waiting() { lock.lock(); try { return parties - count; } finally { lock.unlock(); } }
    }
    static Bar jdkBar(int parties, Runnable action) { CyclicBarrier b = new CyclicBarrier(parties, action); return new Bar() {
        public int await(long ms) throws Exception { return ms <= 0 ? b.await() : b.await(ms, TimeUnit.MILLISECONDS); } public void reset() { b.reset(); } public boolean isBroken() { return b.isBroken(); } public int waiting() { return b.getNumberWaiting(); } }; }

    // ---- thread scenarios: each returns a sorted list of what happened ----
    static final class Run {
        final List<String> out = Collections.synchronizedList(new ArrayList<>()); final List<Thread> ts = new ArrayList<>();
        Thread start(String name, Bar b, long ms) { Thread t = new Thread(() -> { try { out.add(name + ":" + b.await(ms)); } catch (Exception e) { out.add(name + ":" + e.getClass().getSimpleName()); } }); t.start(); ts.add(t); return t; }
        boolean until(BooleanSupplier c) { long end = System.nanoTime() + 3_000_000_000L; while (!c.getAsBoolean()) { if (System.nanoTime() > end) { out.add("stuck"); return false; } Thread.onSpinWait(); } return true; }
        String done(Bar b) throws InterruptedException { for (Thread t : ts) { t.join(4_000); if (t.isAlive()) { out.add("hung"); t.interrupt(); t.join(); } } List<String> s = new ArrayList<>(out); Collections.sort(s); return s + " broken=" + b.isBroken() + " waiting=" + b.waiting(); }
    }
    interface Scenario { String run(BiFunction<Integer, Runnable, Bar> make) throws Exception; }
    static final Scenario[] SCENARIOS = {
        make -> { AtomicInteger acts = new AtomicInteger(); Bar b = make.apply(3, acts::incrementAndGet); StringBuilder sb = new StringBuilder();   // 1: 3 parties, 3 rounds; indices 2, 1, 0 in arrival order
            for (int round = 0; round < 3; round++) { Run r = new Run(); r.start("x", b, 2_000); r.until(() -> b.waiting() == 1); r.start("y", b, 2_000); r.until(() -> b.waiting() == 2); r.start("z", b, 2_000); sb.append(r.done(b)).append(' '); }
            return sb + "actions=" + acts.get(); },
        make -> { Bar b = make.apply(3, null); Run r = new Run(); r.start("a", b, 2_000); r.until(() -> b.waiting() == 1); r.start("t", b, 50); String s = r.done(b);   // 2: a timeout breaks the barrier for everyone
            b.reset(); Run r2 = new Run(); r2.start("p", b, 2_000); r2.until(() -> b.waiting() == 1); r2.start("q", b, 2_000); r2.until(() -> b.waiting() == 2); r2.start("r", b, 2_000); return s + " | after reset: " + r2.done(b); },
        make -> { Bar b = make.apply(3, null); Run r = new Run(); r.start("a", b, 2_000); r.until(() -> b.waiting() == 1); Thread t = r.start("i", b, 2_000); r.until(() -> b.waiting() == 2); t.interrupt(); return r.done(b); },   // 3: an interrupt breaks it
        make -> { Bar b = make.apply(2, () -> { throw new IllegalStateException("action failed"); }); Run r = new Run(); r.start("a", b, 2_000); r.until(() -> b.waiting() == 1); r.start("last", b, 2_000); return r.done(b); },   // 4: the action throws
        make -> { Bar b = make.apply(3, null); Run r = new Run(); r.start("a", b, 2_000); r.until(() -> b.waiting() == 1); b.reset(); String s = r.done(b); Run r2 = new Run(); r2.start("late", b, 100); return s + " | " + r2.done(b); },   // 5: reset with a waiter
        make -> { Bar b = make.apply(2, null); Run r = new Run(); r.start("a", b, 30); String s = r.done(b); Run r2 = new Run(); r2.start("b", b, 2_000); r2.start("c", b, 2_000); return s + " | without reset: " + r2.done(b); },   // 6: a broken barrier stays broken
    };
    static String stress(BiFunction<Integer, Runnable, Bar> make) throws Exception {   // 4 threads x 2,000 rounds: one action per round, indices 0..3 once each per round
        int T = 4, ROUNDS = 2_000; AtomicInteger acts = new AtomicInteger(); AtomicIntegerArray seen = new AtomicIntegerArray(T); Bar b = make.apply(T, acts::incrementAndGet);
        Thread[] th = new Thread[T]; AtomicInteger errors = new AtomicInteger();
        for (int i = 0; i < T; i++) { th[i] = new Thread(() -> { for (int k = 0; k < ROUNDS; k++) try { int idx = b.await(3_000); if (idx < 0 || idx >= T) errors.incrementAndGet(); else seen.incrementAndGet(idx); } catch (Exception e) { errors.incrementAndGet(); return; } }); th[i].start(); }
        for (Thread t : th) { t.join(10_000); if (t.isAlive()) { t.interrupt(); t.join(); } }
        StringBuilder sb = new StringBuilder("actions " + acts.get() + ", errors " + errors.get() + ", index counts"); for (int i = 0; i < T; i++) sb.append(' ').append(seen.get(i)); return sb.toString();
    }

    // ---- scripted phaser tests ----
    interface PT { String run(); }
    static final PT[] PTESTS = {
        () -> { MiniPhaser m = new MiniPhaser(0, -1); return m.state == 1 && m.register() == 0 && m.state == 0x10001L ? null : "EMPTY " + m.state; },   // 1: no parties = counts 1 (EMPTY)
        () -> { MiniPhaser m = new MiniPhaser(2, -1); m.arrive(); m.arrive(); return m.getPhase() == 1 && m.getUnarrivedParties() == 2 ? null : "advance"; },   // 2: the last arrival resets unarrived to parties
        () -> { MiniPhaser m = new MiniPhaser(1, -1); m.arriveAndDeregister(); return m.isTerminated() && m.getPhase() == Integer.MIN_VALUE + 1 ? null : "phase " + m.getPhase(); },   // 3: last party leaves: terminates, phase MIN + 1
        () -> { MiniPhaser m = new MiniPhaser(2, -1); m.arriveAndDeregister(); m.arrive(); return m.getRegisteredParties() == 1 && m.getPhase() == 1 ? null : "dereg"; },   // 4: deregister shrinks parties too
        () -> { MiniPhaser m = new MiniPhaser(0, -1); try { m.arrive(); return "no exception"; } catch (IllegalStateException e) { return null; } },   // 5: arriving with no parties throws
        () -> { MiniPhaser m = new MiniPhaser(1, -1); m.forceTermination(); try { m.bulkRegister(65_535); return "no exception"; } catch (IllegalStateException e) { return null; } },   // 6: the bound is checked even after termination
        () -> { MiniPhaser m = new MiniPhaser(1, 0); int r = m.arriveAndAwaitAdvance(); return r == 1 && m.isTerminated() ? null : "aaa " + r; },   // 7: onAdvance(0) stops it; arriveAndAwaitAdvance still returns 1
    };

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("raw")) { rawCheck(); return; }
        System.out.println("== 1. Phaser: one 64-bit word holds everything (read in a child JVM with --add-opens) ==");
        ProcessBuilder pb = new ProcessBuilder(ProcessHandle.current().info().command().orElse("java"), "--add-opens", "java.base/java.util.concurrent=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"), "BarLab", "raw");
        pb.redirectErrorStream(true); Process pr = pb.start(); System.out.print(new String(pr.getInputStream().readAllBytes())); pr.waitFor();
        System.out.println("\n== 2. Phaser behaviour: MiniPhaser against java.util.concurrent.Phaser ==");
        int pt = 0; for (PT t : PTESTS) { String r; try { r = t.run(); } catch (Throwable e) { r = e.toString(); } if (r == null) pt++; }
        System.out.println("  " + pt + "/" + PTESTS.length + " scripted tests pass");
        System.out.println("  " + phaserMismatches(2_000) + " of 2,000 random sequences differ (every return value, exception and getter after every step)");
        System.out.println("\n== 3. CyclicBarrier: MiniBarrier against the JDK in 6 thread scenarios ==");
        BiFunction<Integer, Runnable, Bar> J = BarLab::jdkBar, M = MiniBarrier::new; int same = 0;
        String[] labels = {"3 rounds", "timeout, then reset", "interrupt", "action throws", "reset with a waiter", "stays broken"};
        for (int i = 0; i < SCENARIOS.length; i++) { String x = SCENARIOS[i].run(J), y = SCENARIOS[i].run(M); if (x.equals(y)) same++; System.out.println("  " + (i + 1) + ". " + labels[i] + ": " + x + (x.equals(y) ? "" : "   MINI DIFFERS: " + y)); }
        System.out.println("  " + same + "/6 scenarios give the same outcome");
        String sj = stress(J), sm = stress(M); System.out.println("  stress, JDK:  " + sj + "\n  stress, mini: " + sm);
        System.out.println("\n== 4. Planted bugs ==");
        String[] pbugs = {"NOEMPTY", "REGCHECKAFTERTERM", "DEREGNOPARTY", "ARRIVEEMPTY", "ONADVANCENEXTPHASE", "TERMNOPHASE"}, bbugs = {"NORESETCOUNT", "TIMEOUTNOBREAK", "INTERRUPTNOBREAK", "ACTIONNOBREAK", "RESETNOBREAK", "INDEXUP"};
        int caught = 0;
        for (String bg : pbugs) { BUGS.add(bg); int t = 0; for (PT x : PTESTS) { String r; try { r = x.run(); } catch (Throwable e) { r = "x"; } if (r != null) t++; } int m = phaserMismatches(2_000); BUGS.clear(); if (t + m > 0) caught++;
            System.out.printf("  phaser  %-19s %d scripted tests fail, %,5d of 2,000 sequences differ%n", bg, t, m); }
        for (String bg : bbugs) { int d = 0; for (Scenario s : SCENARIOS) { String x = s.run(J); BUGS.add(bg); String y = s.run(M); BUGS.clear(); if (!x.equals(y)) d++; } BUGS.add(bg); boolean st = !stress(M).equals(sj); BUGS.clear(); if (d > 0 || st) caught++;
            System.out.printf("  barrier %-19s %d of 6 scenarios differ, stress %s%n", bg, d, st ? "differs" : "same"); }
        System.out.println("  " + caught + "/12 planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
== 1. Phaser: one 64-bit word holds everything (read in a child JVM with --add-opens) ==
  raw state word: 0 of 2,000 sequences differ between the JDK's Phaser and MiniPhaser
  after                              state (hex)        terminated | phase | parties | unarrived
  new Phaser(3)                      0000000000030003   0 | 0 | 3 | 3
  arrive()                           0000000000030002   0 | 0 | 3 | 2
  arrive()                           0000000000030001   0 | 0 | 3 | 1
  register()                         0000000000040002   0 | 0 | 4 | 2
  arriveAndDeregister()              0000000000030001   0 | 0 | 3 | 1
  arrive()  (the last one: advance)  0000000100030003   0 | 1 | 3 | 3
  arriveAndDeregister() x2           0000000100010001   0 | 1 | 1 | 1
  forceTermination()                 8000000100010001   1 | 1 | 1 | 1
  never-stopping: register, leave    0000000100000001   counts = 1: the EMPTY marker (0 parties), so the phaser didn't terminate
  phase wrap: state set to phase 2,147,483,647 with 2 parties; after 2 arrivals getPhase() = 0 (masked with MAX_PHASE, never negative)

== 2. Phaser behaviour: MiniPhaser against java.util.concurrent.Phaser ==
  7/7 scripted tests pass
  0 of 2,000 random sequences differ (every return value, exception and getter after every step)

== 3. CyclicBarrier: MiniBarrier against the JDK in 6 thread scenarios ==
  1. 3 rounds: [x:2, y:1, z:0] broken=false waiting=0 [x:2, y:1, z:0] broken=false waiting=0 [x:2, y:1, z:0] broken=false waiting=0 actions=3
  2. timeout, then reset: [a:BrokenBarrierException, t:TimeoutException] broken=true waiting=0 | after reset: [p:2, q:1, r:0] broken=false waiting=0
  3. interrupt: [a:BrokenBarrierException, i:InterruptedException] broken=true waiting=0
  4. action throws: [a:BrokenBarrierException, last:IllegalStateException] broken=true waiting=0
  5. reset with a waiter: [a:BrokenBarrierException] broken=false waiting=0 | [late:TimeoutException] broken=true waiting=0
  6. stays broken: [a:TimeoutException] broken=true waiting=0 | without reset: [b:BrokenBarrierException, c:BrokenBarrierException] broken=true waiting=0
  6/6 scenarios give the same outcome
  stress, JDK:  actions 2000, errors 0, index counts 2000 2000 2000 2000
  stress, mini: actions 2000, errors 0, index counts 2000 2000 2000 2000

== 4. Planted bugs ==
  phaser  NOEMPTY             1 scripted tests fail,   343 of 2,000 sequences differ
  phaser  REGCHECKAFTERTERM   1 scripted tests fail,   125 of 2,000 sequences differ
  phaser  DEREGNOPARTY        2 scripted tests fail, 1,460 of 2,000 sequences differ
  phaser  ARRIVEEMPTY         1 scripted tests fail,   274 of 2,000 sequences differ
  phaser  ONADVANCENEXTPHASE  0 scripted tests fail,   218 of 2,000 sequences differ
  phaser  TERMNOPHASE         1 scripted tests fail,   668 of 2,000 sequences differ
  barrier NORESETCOUNT        2 of 6 scenarios differ, stress differs
  barrier TIMEOUTNOBREAK      3 of 6 scenarios differ, stress same
  barrier INTERRUPTNOBREAK    1 of 6 scenarios differ, stress same
  barrier ACTIONNOBREAK       1 of 6 scenarios differ, stress same
  barrier RESETNOBREAK        1 of 6 scenarios differ, stress same
  barrier INDEXUP             2 of 6 scenarios differ, stress differs
  12/12 planted bugs caught
```

- **Part 1:** `new Phaser(3)` is `0x0000000000030003`: 3 parties, 3 unarrived. Each `arrive()` subtracts 1 (`ONE_ARRIVAL`); `register()` adds `0x10001` (`ONE_PARTY | ONE_ARRIVAL`, one more party that hasn't arrived); `arriveAndDeregister()` subtracts `0x10001` (`ONE_DEREGISTER`). The last arrival builds the next word from the parties: unarrived = parties, phase + 1. `forceTermination()` just ORs in bit 63. When the only party leaves a phaser whose `onAdvance` never stops it, the counts become 1, the `EMPTY` marker.
- **Part 2's quirks, all matched:** `arriveAndAwaitAdvance()` by the last party returns the *next* phase (1) even when that advance terminated the phaser (scripted test 7); `bulkRegister` checks the 65,535 limit *before* it checks for termination, so a terminated phaser still throws `IllegalStateException` for too many parties (test 6); arriving on a phaser with no parties throws `IllegalStateException`.
- **Part 3:** the arrival indices are 2, 1, 0 in arrival order, and the action ran once per round. A 50 ms timeout broke the barrier for the other waiter (`BrokenBarrierException`), and `reset()` made it usable again. `reset()` with one thread waiting gave that thread `BrokenBarrierException` and left the barrier *not* broken (it starts a fresh generation). Without `reset()`, a broken barrier rejects every later `await` at once.
- **Part 4:** the phaser bugs that touch only rare cases (the party limit after termination, `onAdvance` given the wrong phase) are caught by fewer sequences; each is caught by at least one. Four barrier bugs (timeout, interrupt, failing action, reset) can't show up in the stress run, which never times out, interrupts, throws or resets; the scenarios catch them.

## 4. Timed: how fast threads can meet
> **In one line:** the JDK's `Phaser` did 20–29 times as many rounds as `CyclicBarrier` with 2 threads, because its waiters spin before parking; a spinning version of my monitor-based phaser got most of that gain, and parking costs more CPU than spinning here.
>
> **Picture:** waiting at the door and glancing down the corridor for a moment, against going to sleep and needing someone to wake you.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

public class BarTimed {
    static final com.sun.management.OperatingSystemMXBean OS = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();                                                         // Backend Day 99: how fast threads can meet, round after round
    interface Meet { void await(int round) throws Exception; }
    static double roundsPerSec(int threads, int rounds, Function<Integer, Meet> make) throws Exception {   // each of `threads` threads crosses `rounds` barriers; returns rounds per second
        Meet m = make.apply(rounds); CountDownLatch start = new CountDownLatch(1); Thread[] th = new Thread[threads]; Exception[] err = new Exception[1];
        for (int i = 0; i < threads; i++) { int id = i; th[i] = new Thread(() -> { try { start.await(); for (int r = 0; r < rounds; r++) m.await(r); } catch (Exception e) { err[0] = e; } }); th[i].start(); }
        long t0 = System.nanoTime(); start.countDown(); for (Thread t : th) t.join(); long t1 = System.nanoTime();
        if (err[0] != null) throw err[0];
        return rounds / ((t1 - t0) / 1e9);
    }
    static Function<Integer, Meet> kind(String k, int threads) {
        return rounds -> switch (k) {
            case "CyclicBarrier" -> { CyclicBarrier b = new CyclicBarrier(threads); yield r -> b.await(); }
            case "Phaser" -> { Phaser p = new Phaser(threads); yield r -> p.arriveAndAwaitAdvance(); }
            case "tiered Phaser" -> { Phaser root = new Phaser(); Phaser[] kids = new Phaser[threads / 2]; for (int i = 0; i < kids.length; i++) kids[i] = new Phaser(root, 2);   // pairs of threads share a child
                Map<Thread, Phaser> mine = new ConcurrentHashMap<>(); int[] next = {0};
                yield r -> { Phaser c = mine.computeIfAbsent(Thread.currentThread(), t -> { synchronized (next) { return kids[next[0]++ / 2]; } }); c.arriveAndAwaitAdvance(); }; }
            case "MiniBarrier" -> { BarLab.MiniBarrier b = new BarLab.MiniBarrier(threads, null); yield r -> b.await(0); }
            case "MiniPhaser" -> { BarLab.MiniPhaser p = new BarLab.MiniPhaser(threads, -1); yield r -> p.arriveAndAwaitAdvance(); }
            case "MiniPhaser+spin" -> { BarLab.MiniPhaser p = new BarLab.MiniPhaser(threads, -1); yield r -> p.arriveSpinThenWait(20_000); }
            default -> { CountDownLatch[] l = new CountDownLatch[rounds]; for (int i = 0; i < rounds; i++) l[i] = new CountDownLatch(threads); yield r -> { l[r].countDown(); l[r].await(); }; }   // a new latch per round
        };
    }
    public static void main(String[] a) throws Exception {
        String[] kinds = {"CyclicBarrier", "Phaser", "tiered Phaser", "MiniBarrier", "MiniPhaser", "MiniPhaser+spin", "latch per round"};
        int[] ts = {2, 4, 8}; int rounds = 20_000;
        for (String k : kinds) for (int t : ts) roundsPerSec(t, 2_000, kind(k, t));    // warm-up
        System.out.println("== Barrier rounds per second (thousands), best of 3; " + rounds + " rounds each; " + Runtime.getRuntime().availableProcessors() + " CPUs ==");
        System.out.printf("  %-16s %10s %10s %10s %14s%n", "", "2 threads", "4 threads", "8 threads", "CPU us/round*");
        for (String k : kinds) {
            StringBuilder sb = new StringBuilder(String.format("  %-16s", k));
            double cpu = 0;
            for (int t : ts) { double best = 0; for (int rep = 0; rep < 3; rep++) { long c0 = OS.getProcessCpuTime(); best = Math.max(best, roundsPerSec(t, rounds, kind(k, t))); if (t == 4 && rep == 0) cpu = (OS.getProcessCpuTime() - c0) / 1e3 / rounds; } sb.append(String.format(" %10.1f", best / 1e3)); }
            sb.append(String.format(" %14.1f", cpu));
            System.out.println(sb);
        }
        System.out.println("  * process CPU time per round with 4 threads (first of the 3 repetitions), all threads together");
        System.out.println("  (the tiered Phaser: a root with one child per pair of threads; every round still needs all of them; MiniPhaser+spin spins up to 20,000 times before blocking)");
    }
}
```

Real output (JDK 21):

```text
== Barrier rounds per second (thousands), best of 3; 20000 rounds each; 8 CPUs ==
                    2 threads  4 threads  8 threads  CPU us/round*
  CyclicBarrier         224.9       68.9       28.1           12.5
  Phaser               4647.2     1511.4      635.9            3.0
  tiered Phaser        2946.9     1303.8      728.9            3.0
  MiniBarrier           218.9       69.0       29.1           11.5
  MiniPhaser            222.1       70.4       29.7           12.0
  MiniPhaser+spin      1983.0      763.7      202.0            5.0
  latch per round       220.9       73.6       29.2           11.5
  * process CPU time per round with 4 threads (first of the 3 repetitions), all threads together
  (the tiered Phaser: a root with one child per pair of threads; every round still needs all of them; MiniPhaser+spin spins up to 20,000 times before blocking)
```

**Reading it (thousands of rounds per second, ranges over 7 runs):**

| | 2 threads | 4 threads | 8 threads | CPU µs per round (4 threads) |
|---|---|---|---|---|
| `CyclicBarrier` | 203.7–226.0 | 67.2–71.9 | 28.1–30.3 | 11.5–13.0 |
| `Phaser` | 4,647.2–6,363.2 | 1,450.8–1,724.2 | 172.1–717.3 | 2.0–3.5 |
| tiered `Phaser` | 2,665.7–3,205.6 | 1,226.5–1,450.1 | 235.9–728.9 | 3.0–3.5 |
| `MiniBarrier` | 213.6–234.9 | 68.7–71.8 | 28.3–30.2 | 11.0–12.0 |
| `MiniPhaser` (monitor) | 199.1–227.3 | 64.8–71.4 | 27.9–30.4 | 11.0–12.5 |
| `MiniPhaser+spin` | 1,864.2–2,154.9 | 733.9–837.6 | 166.1–244.9 | 4.5–8.5 |
| a `CountDownLatch` per round | 211.3–232.2 | 67.4–73.6 | 29.2–31.2 | 11.5–12.5 |

- **Everything that parks costs about the same:** `CyclicBarrier`, my `MiniBarrier`, my monitor `MiniPhaser` and a fresh latch per round all land near 203.7–226.0 thousand rounds per second with 2 threads: each round wakes every waiter through the OS (`LockSupport.park`/`unpark` or `Object.wait`/`notifyAll`), a few microseconds each.
- **The JDK's `Phaser` spins first.** `internalAwaitAdvance` spins `SPINS_PER_ARRIVAL` = 256 times (1 on a single-CPU machine, from the static initializer), adds another 256 each time it sees another party arrive while fewer than `NCPU` are missing, calls `Thread.onSpinWait()` in the loop, and only then pushes a `QNode` and parks. With threads ≤ CPUs the partner usually arrives within the spin, so nobody parks.
- **My spinning copy confirms it:** adding a 20,000-iteration spin to `MiniPhaser` lifted it from 199.1–227.3 to 1,864.2–2,154.9 thousand rounds per second with 2 threads. It stays below the JDK's because arrival still takes a monitor lock.
- **Spinning used less CPU per round here, not more:** 2.0–3.5 µs against 11.5–13.0 µs for `CyclicBarrier` with 4 threads, because a park/unpark pair is a system call each way. That flips when threads outnumber CPUs or rounds are long: a spinner then burns a core while the thread it waits for can't run.
- **Tiering didn't clearly help at 8 threads:** 235.9–728.9 against 172.1–717.3 (the ranges overlap). A child adds a second level (its last arrival must arrive at the root, and children follow the root's phase lazily via `reconcileState`); the design aims at hundreds of parties on many cores, where one shared word becomes a CAS hot spot.
- **More threads, fewer rounds:** every round waits for the slowest thread, and with 8 threads on 8 shared CPUs someone is often descheduled. That is also why the spinning rows swing so much at 8 threads (`Phaser` 172.1–717.3): when a spinner's partner isn't running, the spin is wasted and the waiter parks after all.

## 5. Patterns in production practice
> **In one line:** prefer higher-level tools, always use timeouts, and decide what a broken round means.
>
> **Picture:** the tour company's rules.

1. **Most services never need a barrier.** Parallel steps are usually `CompletableFuture.allOf` (Day 87) or an `ExecutorService.invokeAll`; barriers fit iterative algorithms (simulations, parallel matrix steps) and tests that must start N threads at the same instant.
2. **Always `await(timeout)`** in production code: one stuck party otherwise holds every other thread forever. A timeout breaks the barrier for everyone, which is usually what you want: fail the round loudly.
3. **Keep the barrier action short and exception-safe:** it runs in the last arriving thread while all others wait; if it throws, that thread gets the exception and the others get `BrokenBarrierException`.
4. **Use `Phaser` when the group changes:** workers that finish early call `arriveAndDeregister()`; new work calls `register()`; `onAdvance` decides when to stop (return true after N phases).
5. **Threads ≤ cores for spinning to pay off:** with more threads than cores, the phaser's spin is wasted; consider fewer threads.
6. **Tests:** a `CyclicBarrier(n)` (or `CountDownLatch` start gate) makes N threads hit the code under test together, which is how race conditions get reproduced.

## 6. Java built-ins used today, explained
> **In one line:** the two classes' fields and methods with what each costs, and the tools used to read them.
>
> **Picture:** the clipboard's columns.

| Built-in | What it does inside | Cost |
|---|---|---|
| `new CyclicBarrier(parties, action)` | stores `parties`, `count = parties`, a new `ReentrantLock`, `trip = lock.newCondition()`, a first `Generation` | O(1) |
| `CyclicBarrier.await()` / `await(t, unit)` | both call `dowait(timed, nanos)`: lock; if `generation.broken` throw; if interrupted, break and throw; `index = --count`; if 0, run the action, `nextGeneration()` (`signalAll`, `count = parties`, new `Generation`) and return 0; else wait on `trip` until the generation changes, breaks or the time runs out. `await()` wraps an impossible `TimeoutException` in an `Error` (visible in the bytecode) | O(1) plus a park; the last thread does O(parties) wake-ups |
| `reset()` | `breakBarrier()` (broken = true, `count = parties`, `signalAll`) then `nextGeneration()` | O(waiters) |
| `isBroken()`, `getNumberWaiting()` | read `generation.broken` and `parties − count` under the lock | O(1) |
| `new Phaser(parties)` / `new Phaser(parent, parties)` | `state = parties == 0 ? EMPTY : parties << 16 \| parties`; with a parent, the child registers with it when it gets its first party | O(1) |
| `register()` / `bulkRegister(n)` | CAS `state + (n << 16 \| n)`; from `EMPTY` the counts become exactly `n << 16 \| n`; checks the 65,535 limit first; returns the phase (negative if terminated, with no change) | O(1), retried on CAS failure |
| `arrive()` / `arriveAndDeregister()` | CAS `state − 1` or `state − 0x10001`; the last arrival calls `onAdvance` and builds the next word (or sets bit 63, or `EMPTY`), then `releaseWaiters` | O(1); the last one wakes the waiters |
| `arriveAndAwaitAdvance()` | arrive, then spin and park until the phase changes; the last party returns the next phase directly | spin up to a few hundred `onSpinWait`s, then a park |
| `awaitAdvance(phase)` | returns at once if `phase` isn't current (or is negative); otherwise waits | as above |
| `getPhase()` | `(int) (root.state >>> 32)`: negative once terminated | O(1) volatile read |
| `onAdvance(phase, registered)` | protected hook; default `registered == 0` | your code |
| `MethodHandles.privateLookupIn` + `findVarHandle` | reads a private field when the package is opened (`--add-opens`); how the lab read `state` | test-only |
| `javap -p -constants` / `javap -c -p` | lists private fields with constant values; disassembles bytecode | — |

## 7. Common mistakes
> **In one line:** waiting forever, ignoring broken barriers, and misreading phases.
>
> **Picture:** a tour that never leaves the room.

1. **Untimed `await()`** with a party that can fail: everyone hangs forever.
2. **Catching `BrokenBarrierException` and calling `await()` again** without `reset()`: it fails immediately, forever.
3. **Calling `reset()` while threads are waiting** and expecting them to continue: they get `BrokenBarrierException`.
4. **More threads than parties on one `CyclicBarrier`:** extra threads silently join the next round.
5. **A slow or throwing barrier action:** it stalls every party, and a throw breaks the barrier.
6. **Treating a negative `getPhase()` as a bug:** it means terminated; `phase − Integer.MIN_VALUE` (or `phase & Integer.MAX_VALUE`) is the phase it reached.
7. **Forgetting that `onAdvance` returning true terminates the phaser,** or that by default the last deregistration terminates it.
8. **Registering more than 65,535 parties on one phaser:** `IllegalStateException`; use tiering.
9. **Comparing phases with `<`:** phases wrap at `Integer.MAX_VALUE`; compare for equality.
10. **Expecting `Phaser` speed with more threads than cores:** the spin wastes CPU then.

## 8. Every-corner checklist
> **In one line:** say these before you use either class.
>
> **Picture:** the guide's checklist before each room.

- [ ] Every `await` has a timeout, and the code handles `TimeoutException`, `BrokenBarrierException` and `InterruptedException`.
- [ ] Who resets a broken barrier, and do all parties know the round failed?
- [ ] The barrier action is short and doesn't throw (or a throw is meant to fail the round).
- [ ] The number of threads equals `parties`.
- [ ] Phaser: who registers and deregisters, and when does it terminate (`onAdvance`)?
- [ ] Phaser: a negative phase is handled; phases compared with `==`.
- [ ] Threads ≤ cores if you rely on fast rounds.
- [ ] More than 65,535 parties → tiered phasers.
- [ ] Interrupts: a waiting thread interrupted breaks a `CyclicBarrier`; `Phaser.arriveAndAwaitAdvance` is *not* interruptible (use `awaitAdvanceInterruptibly`).

## 9. Interview questions with answers
> **In one line:** 30-second answers.
>
> **Picture:** the guide's exam.

1. **How is `CyclicBarrier` implemented?** A `ReentrantLock`, one `Condition` (`trip`), `count`, and a `Generation` object. `await` decrements `count` under the lock; the last thread runs the action and starts a new generation with `signalAll`; the others wait on the condition until their generation changes or breaks.
2. **Why a `Generation` object and not just a counter?** A waiter must tell "my round finished" from "my round broke" even after the barrier has been reused; comparing its saved generation to the current one, and checking `broken`, does that without a race.
3. **What happens when one thread times out?** It breaks the barrier: `broken = true`, `count` reset, all waiters woken; it gets `TimeoutException`, the others `BrokenBarrierException`; later `await`s fail until `reset()`.
4. **Who runs the barrier action?** The last thread to arrive, before anyone is released; its `await` returns 0.
5. **Latch vs barrier vs phaser?** Latch: count down to 0 once, waiters and counters can differ. Barrier: N parties meet repeatedly, fixed N. Phaser: numbered phases, dynamic registration, arrive without waiting, tiering, termination.
6. **How does `Phaser` store its state?** One `volatile long`: termination bit, 31-bit phase, 16-bit parties, 16-bit unarrived, updated by CAS. Arrive subtracts 1, register adds `0x10001`, deregister subtracts `0x10001`; the last arrival builds the next phase's word.
7. **Why is `getPhase()` negative?** Terminated: bit 63 is set, and `getPhase()` returns the top 32 bits as an `int`, so it's `Integer.MIN_VALUE + phase`.
8. **What's `EMPTY`?** The value 1 in the counts, meaning zero parties, distinct from counts 0 ("all arrived, advancing").
9. **Why is `Phaser` faster in a microbenchmark?** Its waiters spin a few hundred times before parking, so with spare cores they rarely park; measured here 20–29× over `CyclicBarrier` with 2 threads, and my monitor phaser went from 199.1–227.3 to 1,864.2–2,154.9 thousand rounds per second just by spinning first.
10. **What's a tiered phaser for?** Spreading CAS contention: children each count their own parties and register with the parent as one party; useful with very many parties.
11. **Is `arriveAndAwaitAdvance` interruptible?** No; it keeps waiting and restores the interrupt status. Use `awaitAdvanceInterruptibly(phase)` with a timeout.

## 10. Scenario-based questions
> **In one line:** what you'd do.
>
> **Picture:** the tour company's incident log.

1. **"A nightly simulation hangs at random."** One worker threw before reaching `await()` and the others wait forever. Use `await(timeout)`, catch failures in workers and call `reset()` (or break the barrier) so everyone fails fast; log which party didn't arrive.
2. **"Workers finish at different times; the barrier waits for workers that are already done."** Switch to a `Phaser` and have finished workers `arriveAndDeregister()`.
3. **"A load test needs 500 threads to send requests at the same instant."** A `CountDownLatch(1)` start gate (all threads `await`, the main thread `countDown`), or a `CyclicBarrier(500)`; expect the start to spread over milliseconds anyway.
4. **"Our phaser-based pipeline uses 100% CPU on a 2-core VM."** More threads than cores, so the spin before parking is wasted; reduce threads or restructure the work.
5. **"After `onAdvance` returned true, threads still call `arrive()` and nothing happens."** The phaser terminated; every call returns a negative phase. Check `isTerminated()` and stop.
6. **"We need 100,000 parties."** One phaser allows 65,535; build a tree of phasers (each child with a few hundred parties) under one root.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then read the summary.

- **Practice:** [day-99-practice-problems.md](day-99-practice-problems.md): 12 problems on decoding and encoding the state word, arrive/register/deregister steps, the advance rule, termination and negative phases, the party limit, a barrier's arrival indices, breaking and resetting a barrier, generations, phase wrapping, tiered phasers, and choosing between latch, barrier and phaser.
- **Quick revision:**
  - `CyclicBarrier` = lock + condition + count + `Generation{broken}`; the last arrival runs the action, gets index 0 and starts a new generation.
  - Timeout, interrupt, throwing action or `reset()` → broken → everyone else gets `BrokenBarrierException`; `reset()` to reuse.
  - `Phaser.state`: bit 63 terminated | phase (31 bits) | parties (16) | unarrived (16). Arrive −1, register +0x10001, deregister −0x10001.
  - `EMPTY` = counts 1 = no parties. Terminated → `getPhase()` = `Integer.MIN_VALUE + phase`. Phase wraps to 0 after 2,147,483,647.
  - Default `onAdvance`: terminate when registered parties = 0. Limit 65,535 parties; tier beyond that.
  - Phaser waiters spin (256 per arrival seen) before parking: 20–29× faster here with spare cores, bad when threads exceed cores.
