# Day 63: Design a Timer Service with a Hierarchical Timing Wheel (O(1) schedule and cancel on a virtual clock: levels of W slots chosen by the distance to the deadline, slots chosen by the deadline itself, cascading a higher level's slot when it comes round, an overflow list beyond the wheel, schedule order among equal deadlines; 12 tests, 9 planted bugs plus two harmless-looking halves of one, a model check against a priority queue on 2,000 random runs with 300,255 timers; and, timed, 1,000,000 mostly cancelled timeouts on a wheel, a heap and a sorted set)

**Goal:**
- Design the component behind every timeout in a server: request deadlines, retries with back-off, session expiry, delayed messages, a TCP stack's retransmissions. It must handle millions of timers, most of them cancelled before they fire, at O(1) per operation.
- Know what interviewers probe: why a **heap** (`PriorityQueue`, `DelayQueue`) is O(log n) and keeps cancelled entries, how a **timing wheel** gets O(1) by bucketing deadlines, why a **hierarchy** of wheels covers long delays with few slots, what **cascading** is and in which order it must run, what happens **beyond the wheel's range**, how to keep **equal deadlines in schedule order**, why a delay of 0 must still wait a tick, and how cancel stays O(1).
- Ready for: "Design a timer service", "Implement a scheduler for 10 million timeouts", "How does Kafka (or Netty) do request timeouts?", "Heap or timing wheel?", "How do you cancel a timer in O(1)?", "What does cascading cost?".

**Run:** `java TimingWheel.java` on JDK 21 (about 10 s; most of it is the 22,000 random runs). The timed part: `javac TimingWheel.java TimerTimed.java && java TimerTimed` (about 15 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Time is a virtual clock of whole ticks, advanced by the caller; nothing sleeps. What I say about Kafka, Netty, the Linux kernel and the Varghese and Lauck paper on timing wheels is as I know them; none of them was run today.
- `TimingWheel` printed the same output on 6 runs (md5 `bf4a5a0f`), and the pasted output is a 7th. Its 12 tests passed, all 9 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:** each random run picks 2 to 4 bits a level (4 to 16 slots) and 1 to 3 levels, then does 300 random operations: schedule (half of them; delays of 0 to 2, near every level boundary, inside the wheel, and beyond it), cancel a random earlier timer, or advance the clock by 1 tick, part of a wheel, or a long jump. The same operations go to a priority queue ordered by (deadline, schedule order), with a set of cancelled ids. After every advance, the run checks that exactly the same timers fired, in the same order, at the same ticks, that the pending count agrees, and that `cancel` returned what the model expects.
- `TimerTimed` runs one seeded workload on three implementations and checks that all three fire the same timers in the same order (an order hash); its times are ranges over 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:** a single thread drives the wheel (no locks); ticks are abstract (a real service maps milliseconds to ticks, section 11); timers live in memory only (lost on a crash).
- **Things I changed after a run:**
  - Test 3 first didn't kill "ties in bucket order". It scheduled the two later timers at tick 290, when they still landed in level 1, so cascading kept them in schedule order. It now schedules them at tick 294, straight into level 0, so the earlier timer cascades in *behind* them.
  - My first version of the planted bug "cascade one level down" survived the tests and all 2,000 random runs. It is harmless: cascading runs from the top level down within a tick, so a timer dropped one level into that level's current slot is cascaded again in the same tick. Running the levels bottom-up with full re-placement is harmless too. Only the two together are a bug, so the planted bug is now that pair, and the program shows each half passing everything (section 6).
  - To name which tests kill each mutant (section 6), I ran a throwaway copy once with every failing test printed; that copy was deleted.
- **What the runs showed:**
  - **The model exercised the hard cases:** 300,255 timers scheduled, 8,630 cancelled, 283,460 fired; 151,848 moves down a level by cascading and 174,804 re-reads from the overflow list.
  - **Random runs found every real bug, but not equally:** 7 of the 9 failed at least 1,976 of 2,000 runs, "ties in bucket order" 1,307, and the cascading-order pair only 662, because it needs a timer to fall into a slot the same tick has already passed.
  - **Timed, 1,000,000 timeouts, 90% cancelled:** the wheel took 138–238 ms, a heap with lazy cancel 539–613 ms, and a sorted set with eager removal 1,254–1,743 ms. All three fired the same 100,441 timers in the same order, but the heap held up to 500,377 entries (cancelled ones wait until their deadline) against 275,436 for the other two.
- Builds on low-level design [Day 26](day-26-job-scheduler.md) (a job scheduler with a heap), [Day 11](day-11-rate-limiter.md) (timestamps against a clock), [Day 43](day-43-circuit-breaker.md) (timeouts that open a breaker) and [Day 54](day-54-thread-pool-executor.md) (the thread that would run fired tasks), and backend [Day 65](../backend/day-65-in-process-caching-eviction-and-stampedes.md), where TTLs are timers.

---

## 1. Words you need today
> **In one line:** the vocabulary of timer services, with the names used in the code.
>
> **Picture:** a clock face with 8 hooks for the next 8 minutes, a second face with 8 hooks for the next 8 blocks of 8 minutes, and a third for blocks of 64; a ticket hangs on the face that matches how far away it is.

- **Timer:** a task to run at a deadline (here a tick number). **Tick:** one step of the virtual clock; `now` is the last tick processed.
- **Delay:** deadline − now; a delay of 0 is rounded up to 1, so a timer never fires during the call that scheduled it.
- **Timing wheel:** an array of W **slots** (buckets); a timer with deadline d hangs in slot d mod W, and each tick fires one slot. O(1) to schedule, cancel and fire (Varghese and Lauck, as I know the paper).
- **Hierarchical wheel:** L levels of W slots; level k holds timers whose distance is in [W^k, W^(k+1)), in slot (d / W^k) mod W. Range: W^L ticks with L·W slots instead of W^L.
- **Cascade:** when a higher level's slot comes round (now is a multiple of W^k), its timers are placed again, now closer, into lower levels.
- **Overflow list:** timers beyond W^L ticks; re-read every W^L ticks.
- **Schedule order (seq):** a counter per timer; timers with equal deadlines fire in schedule order.
- **Lazy cancel:** mark the timer cancelled and skip it later; **eager cancel:** unlink it now. Here buckets are doubly linked lists, so eager cancel is O(1).

## 2. Requirements
> **In one line:** schedule, cancel and advance, firing each timer exactly once at exactly its deadline, in schedule order among ties.
>
> **Picture:** the clock-maker's contract.

**Functional:**
- `schedule(delay, id, task)` returns a handle; `cancel(handle)` returns true only if the timer was pending; `advanceTo(t)` runs every pending timer with deadline ≤ t, in order of deadline, then of schedule order; `size` is the number pending.
- A task may schedule or cancel timers from inside its callback.
- Time never goes back; a negative delay is an error.

**Non-functional (what the tests and the model check):**
- Exactness: a timer fires at the first tick ≥ its deadline, never early, never late (on the virtual clock).
- O(1) schedule and cancel; per tick, O(1) plus the timers fired or cascaded.
- Memory proportional to pending timers, not to cancelled ones (section 10).

## 3. Entities and responsibilities
> **In one line:** timers, buckets, the wheel, mutants as subclasses, and the model.
>
> **Picture:** the tickets, the hooks, the clock faces and the inspector's clock.

| Class | Responsibility |
|---|---|
| `Timer` | id, schedule order, deadline, task, state (pending, fired, cancelled), and its links in a bucket |
| `Bucket` | an intrusive doubly linked list: `add`, `remove` and `drain`, all O(1) per timer |
| `Wheel` | `schedule`, `cancel`, `advanceTo`; `place` (choose level and slot), `cascade`, `fire`; ten hooks the mutants override |
| `Factory`, `MUTANTS`, `HARMLESS` | build a wheel or a subclass with one rule changed |
| `suite`, `randomRun` | the 12 tests, and the model check against a priority queue |

## 4. The flow
> **In one line:** place by distance, cascade from the top down when a slot comes round, then fire level 0's slot in schedule order.
>
> **Picture:** each minute, the clock-maker first moves tickets from the bigger faces down to the hooks they now belong on, then takes the tickets off this minute's hook.

1. **Schedule:** deadline = now + max(1, delay). If deadline − now ≥ W^L, append it to the overflow list. Otherwise find the level k with W^k ≤ distance < W^(k+1) (level 0 below W) and append it to slot (deadline >> bits·k) & (W − 1).
2. **Advance to t:** for each tick from now + 1 to t: set now, **cascade**, then **fire**.
3. **Cascade:** if now is a multiple of W^L, drain the overflow list and place each timer again. Then, for k from L − 1 down to 1, if now is a multiple of W^k, drain level k's slot (now >> bits·k) & (W − 1) and place each timer again (by its new, shorter distance).
4. **Fire:** drain level 0's slot now & (W − 1), sort it by schedule order, and run each pending timer.
5. **Cancel:** if pending, mark it cancelled, unlink it from its bucket, and decrement the count.

## 5. APIs
> **In one line:** the entry points, as the code has them.
>
> **Picture:** the clock's buttons.

```java
Wheel(int bits, int levels)                       // W = 2^bits slots per level; range W^levels ticks before the overflow list
Timer schedule(long delay, long id, Runnable task) // fires at now + max(1, delay); IllegalArgumentException if delay < 0
boolean cancel(Timer t)                            // true only if it was pending
void advanceTo(long target)                        // runs every due timer; IllegalArgumentException if target < now
int size                                           // timers pending
```

## 6. The key design decisions
> **In one line:** each rule below is a hook; turning it off is a planted bug; the tests and the model show what breaks.
>
> **Picture:** each clock-making rule, and the clock that ignored it.

- **Choose the level by the distance, the slot by the deadline** (tests 3, 4, 5, 8, 9, 10 and 11; the model: 2,000 failing runs). Choosing the level by the deadline itself puts a timer scheduled late on the clock (a large deadline, a short distance) in the overflow list or a high level, so it is re-read too late and fires late or at the wrong tick. The slot must come from the absolute deadline, so that the slot comes round exactly when the deadline does.
- **Cascade before firing** (test 9; 1,993 runs). A timer cascaded into level 0 at tick T with deadline T lands in the slot being fired; if firing ran first, it would wait a full rotation of W ticks.
- **Cascade from the top down, or place fully** (tests 4, 8, 9 and 10; 662 runs for the pair). If cascading moves a timer only one level down, the order matters: from the top down, the lower level's current slot is cascaded later in the same tick, so the timer moves on again. If levels are cascaded bottom-up, full placement still sends it straight to the right level. The program shows each half alone passing all 12 tests and all 2,000 runs; only the pair is wrong.
- **Re-read the overflow list every W^L ticks** (tests 5, 9, 10 and 11; 2,000 runs). Without it, long timers never fire. Re-reading every W^L ticks is enough: a timer in the list is at least W^L away when added, so the next re-read comes no later than its deadline.
- **Round a delay of 0 up to one tick** (tests 2, 8 and 9; 2,000 runs). A deadline equal to now goes in the slot that was just fired, so it would fire a full rotation late. "Next tick" is also the only sane meaning for a task that reschedules itself with delay 0.
- **Equal deadlines fire in schedule order** (test 3; 1,307 runs). A timer cascaded down can arrive in a slot *behind* a timer scheduled later for the same tick; sorting the drained slot by schedule order (it is usually tiny) restores it. Without that, a retry can overtake the timeout it was supposed to follow.
- **Cancel unlinks, O(1)** (tests 6 and 10; 1,976 runs). A mutant that only marks the timer and doesn't check the mark fires cancelled timers. Unlinking from a doubly linked bucket also frees the memory at once (section 10).
- **The count drops on cancel, and cancel after firing is false** (tests 6, 10 and 11, and test 7; 1,976 and 2,000 runs). Callers use the return value to know whether the timeout already ran ("did my request time out, or did I cancel it in time?").

## 7. The full program
> **In one line:** timers, buckets, the wheel with its hooks, 9 mutants and 2 harmless variants, 12 tests, and the model check.
>
> **Picture:** the clock, built, inspected and run against a reference clock.

```java
import java.util.*;

public class TimingWheel {                                                      // a hierarchical timing wheel on a virtual clock: 12 tests, 9 mutants, a model check against a priority queue
    static class Timer {
        final long id, seq; long deadline; Runnable task; int state;            // 0 pending, 1 fired, 2 cancelled
        Timer prev, next; Bucket bucket;
        Timer(long id, long seq, long deadline, Runnable task) { this.id = id; this.seq = seq; this.deadline = deadline; this.task = task; }
    }
    static class Bucket {                                                       // an intrusive doubly linked list: O(1) add and remove
        Timer head, tail;
        void add(Timer t) { t.bucket = this; t.prev = tail; t.next = null; if (tail == null) head = t; else tail.next = t; tail = t; }
        void remove(Timer t) {
            if (t.prev == null) head = t.next; else t.prev.next = t.next;
            if (t.next == null) tail = t.prev; else t.next.prev = t.prev;
            t.prev = t.next = null; t.bucket = null;
        }
        List<Timer> drain() { List<Timer> l = new ArrayList<>(); for (Timer t = head; t != null; ) { Timer n = t.next; t.prev = t.next = null; t.bucket = null; l.add(t); t = n; } head = tail = null; return l; }
    }
    static class Wheel {
        final int bits, levels, W; final long[] span; final Bucket[][] b; final Bucket overflow = new Bucket();
        long now, seq; int size; long cascaded, fromOverflow; int topUsed;
        Wheel(int bits, int levels) {
            this.bits = bits; this.levels = levels; W = 1 << bits; span = new long[levels + 1];
            for (int k = 0; k <= levels; k++) span[k] = 1L << (bits * k);            // level k holds distances in [W^k, W^(k+1))
            b = new Bucket[levels][W]; for (Bucket[] row : b) for (int i = 0; i < W; i++) row[i] = new Bucket();
        }
        // ---- hooks the mutants override ----
        boolean roundUpZero() { return true; }
        boolean levelByDistance() { return true; }
        boolean cascadeFirst() { return true; }
        boolean sortBySeq() { return true; }
        boolean unlinkOnCancel() { return true; }
        boolean reinsertOverflow() { return true; }
        boolean replaceFully() { return true; }
        boolean topDown() { return true; }
        boolean decrementOnCancel() { return true; }
        boolean falseAfterFire() { return true; }

        Timer schedule(long delay, long id, Runnable task) {
            if (delay < 0) throw new IllegalArgumentException("negative delay");
            Timer t = new Timer(id, seq++, now + (roundUpZero() ? Math.max(1, delay) : delay), task); size++; place(t); return t;
        }
        void place(Timer t) {                                                   // choose a level by distance and a slot by the absolute deadline
            long dist = levelByDistance() ? t.deadline - now : t.deadline;
            if (dist >= span[levels]) { overflow.add(t); return; }
            int k = 0; while (dist >= span[k + 1]) k++;
            topUsed = Math.max(topUsed, k); putAt(t, k);
        }
        void putAt(Timer t, int k) { b[k][(int) ((t.deadline >> (bits * k)) & (W - 1))].add(t); }
        boolean cancel(Timer t) {
            if (t.state != 0) return !falseAfterFire() && t.state == 1;
            t.state = 2; if (decrementOnCancel()) size--;
            if (unlinkOnCancel() && t.bucket != null) t.bucket.remove(t);
            return true;
        }
        void advanceTo(long target) {
            if (target < now) throw new IllegalArgumentException("time can't go back: " + target + " < " + now);
            while (now < target) { now++; if (cascadeFirst()) { cascade(); fire(); } else { fire(); cascade(); } }
        }
        void cascade() {                                                        // when a higher level's slot comes round, spread its timers over the lower levels
            if (reinsertOverflow() && (now & (span[levels] - 1)) == 0) for (Timer t : overflow.drain()) { fromOverflow++; place(t); }
            for (int i = 1; i < levels; i++) {
                int k = topDown() ? levels - i : i;
                if ((now & (span[k] - 1)) != 0) continue;
                for (Timer t : b[k][(int) ((now >> (bits * k)) & (W - 1))].drain()) {
                    cascaded++;
                    if (replaceFully()) place(t); else if (t.deadline == now) b[0][(int) (now & (W - 1))].add(t); else putAt(t, k - 1);
                }
            }
        }
        void fire() {
            List<Timer> due = b[0][(int) (now & (W - 1))].drain();
            if (sortBySeq()) due.sort(Comparator.comparingLong(t -> t.seq));     // a cascaded timer may sit behind one scheduled later for the same tick
            for (Timer t : due) { if (t.state == 2 && unlinkOnCancel()) continue; if (t.state == 0) size--; t.state = 1; t.task.run(); }
        }
    }
    interface Factory { Wheel make(int bits, int levels); }
    static final LinkedHashMap<String, Factory> MUTANTS = new LinkedHashMap<>();
    static {
        MUTANTS.put("delay 0 not rounded up", (bi, l) -> new Wheel(bi, l) { boolean roundUpZero() { return false; } });
        MUTANTS.put("level by deadline", (bi, l) -> new Wheel(bi, l) { boolean levelByDistance() { return false; } });
        MUTANTS.put("fire before cascading", (bi, l) -> new Wheel(bi, l) { boolean cascadeFirst() { return false; } });
        MUTANTS.put("ties in bucket order", (bi, l) -> new Wheel(bi, l) { boolean sortBySeq() { return false; } });
        MUTANTS.put("cancel leaves it queued", (bi, l) -> new Wheel(bi, l) { boolean unlinkOnCancel() { return false; } });
        MUTANTS.put("overflow never re-read", (bi, l) -> new Wheel(bi, l) { boolean reinsertOverflow() { return false; } });
        MUTANTS.put("one level down, bottom-up", (bi, l) -> new Wheel(bi, l) { boolean replaceFully() { return false; } boolean topDown() { return false; } });
        MUTANTS.put("size kept on cancel", (bi, l) -> new Wheel(bi, l) { boolean decrementOnCancel() { return false; } });
        MUTANTS.put("cancel after fire = true", (bi, l) -> new Wheel(bi, l) { boolean falseAfterFire() { return false; } });
    }
    static final Factory REAL = Wheel::new;
    static final LinkedHashMap<String, Factory> HARMLESS = new LinkedHashMap<>();   // each half of the bug above, alone
    static {
        HARMLESS.put("one level down only", (bi, l) -> new Wheel(bi, l) { boolean replaceFully() { return false; } });
        HARMLESS.put("bottom-up only", (bi, l) -> new Wheel(bi, l) { boolean topDown() { return false; } });
    }

    // ---- 12 tests (W = 8 slots, 3 levels: distances up to 511 ticks on the wheel, beyond that the overflow list) ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static List<long[]> log;                                                    // {id, tick fired}
    static Timer at(Wheel w, long delay, long id) { return w.schedule(delay, id, () -> log.add(new long[]{id, w.now})); }
    static String fired() { StringJoiner j = new StringJoiner(" "); for (long[] f : log) j.add(f[0] + "@" + f[1]); return j.toString(); }
    static boolean suite(Factory f) {
        int before = failed;
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); at(w, 5, 1); w.advanceTo(4); boolean early = log.isEmpty(); w.advanceTo(5);
          check("1 a timer fires at its deadline, not a tick before", early && fired().equals("1@5")); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); w.advanceTo(3); at(w, 0, 1); at(w, 1, 2); w.advanceTo(3); boolean none = log.isEmpty(); w.advanceTo(4);
          check("2 delays 0 and 1 both fire on the next tick, never on the current one", none && fired().equals("1@4 2@4")); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); at(w, 300, 1); w.advanceTo(294); at(w, 6, 2); at(w, 6, 3); w.advanceTo(300);   // 2 and 3 go straight to level 0; 1 joins them at 296
          check("3 equal deadlines fire in schedule order, even when one was cascaded from a higher level", fired().equals("1@300 2@300 3@300")); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); w.advanceTo(5); long[] ds = {7, 8, 9, 63, 64, 65, 511}; for (int i = 0; i < ds.length; i++) at(w, ds[i], i + 1); w.advanceTo(600);
          check("4 delays at every level boundary fire exactly on time", fired().equals("1@12 2@13 3@14 4@68 5@69 6@70 7@516")); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); w.advanceTo(100); at(w, 512, 1); at(w, 3 * 512 + 5, 2); w.advanceTo(3000);
          check("5 delays beyond the wheel wait in the overflow list and still fire on time", fired().equals("1@612 2@1641")); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); Timer a = at(w, 4, 1); at(w, 4, 2); boolean c1 = w.cancel(a), c2 = w.cancel(a); int sz = w.size; w.advanceTo(10);
          check("6 cancel before firing: it never fires, returns true once, and the count drops", c1 && !c2 && sz == 1 && fired().equals("2@4") && w.size == 0); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); Timer a = at(w, 2, 1); w.advanceTo(2);
          check("7 cancel after firing returns false", !w.cancel(a) && w.size == 0); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); w.schedule(3, 1, () -> { log.add(new long[]{1, w.now}); at(w, 0, 2); at(w, 64, 3); }); w.advanceTo(100);
          check("8 a task that schedules timers from inside its callback: they fire on the next tick and 64 later", fired().equals("1@3 2@4 3@67")); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); Random r = new Random(8); List<long[]> want = new ArrayList<>();
          for (int i = 0; i < 200; i++) { long d = r.nextInt(700); at(w, d, i); want.add(new long[]{Math.max(1, d), i}); }
          want.sort((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); w.advanceTo(1000);
          boolean ok = log.size() == 200; for (int i = 0; ok && i < 200; i++) ok = log.get(i)[0] == want.get(i)[1] && log.get(i)[1] == want.get(i)[0];
          check("9 one big jump fires 200 random timers in deadline order, ties in schedule order", ok); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); Timer hi = at(w, 100, 1); at(w, 100, 2); Timer ov = at(w, 900, 3); at(w, 900, 4); w.cancel(hi); w.cancel(ov); w.advanceTo(1000);
          check("10 cancelling timers in a higher level and in the overflow list leaves their neighbours alone", fired().equals("2@100 4@900") && w.size == 0); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); Timer a = at(w, 10, 1); at(w, 20, 2); at(w, 600, 3); int s3 = w.size; w.cancel(a); int s2 = w.size; w.advanceTo(25); int s1 = w.size; w.advanceTo(700);
          check("11 the pending count follows schedule, cancel and fire", s3 == 3 && s2 == 2 && s1 == 1 && w.size == 0); }
        { log = new ArrayList<>(); Wheel w = f.make(3, 3); w.advanceTo(10); boolean back = false, neg = false;
          try { w.advanceTo(9); } catch (IllegalArgumentException e) { back = true; } try { w.schedule(-1, 1, () -> {}); } catch (IllegalArgumentException e) { neg = true; }
          check("12 time can't go back and a delay can't be negative", back && neg && w.now == 10); }
        return failed == before;
    }

    // ---- the model check: the same random operations on the wheel and on a priority queue ----
    static long[] stats = new long[8];
    static String randomRun(Factory f, long seed, boolean count) {
        Random r = new Random(seed); int bits = 2 + r.nextInt(3), levels = 1 + r.nextInt(3); Wheel w = f.make(bits, levels);
        long range = 1L << (bits * levels); List<long[]> got = new ArrayList<>(), want = new ArrayList<>();
        PriorityQueue<long[]> ref = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));   // {deadline, seq, id}
        Set<Long> cancelled = new HashSet<>(), done = new HashSet<>(); List<Timer> handles = new ArrayList<>(); long refNow = 0, id = 0;
        for (int op = 0; op < 300; op++) {
            double u = r.nextDouble();
            if (u < 0.5) {
                long d = switch (r.nextInt(5)) { case 0 -> r.nextInt(3); case 1 -> r.nextInt((int) Math.min(range, 1 << 12)); case 2 -> Math.max(0, (1L << (bits * (1 + r.nextInt(levels)))) + r.nextInt(3) - 1);
                    case 3 -> range + r.nextInt((int) range * 3); default -> r.nextInt(2 * (1 << bits)); };
                long me = id++; Timer t = w.schedule(d, me, () -> got.add(new long[]{me, w.now})); handles.add(t);
                ref.add(new long[]{refNow + Math.max(1, d), me, me}); if (count) stats[0]++;
            } else if (u < 0.65 && !handles.isEmpty()) {
                Timer t = handles.get(r.nextInt(handles.size())); boolean a = w.cancel(t);
                boolean e = !cancelled.contains(t.id) && !done.contains(t.id); if (e) cancelled.add(t.id);
                if (a != e) return "cancel(" + t.id + ") returned " + a + ", expected " + e;
                if (count && e) stats[1]++;
            } else {
                long to = refNow + switch (r.nextInt(3)) { case 0 -> 1; case 1 -> r.nextInt(1 << bits); default -> r.nextInt((int) Math.min(4 * range, 1 << 14)); };
                w.advanceTo(to);
                while (!ref.isEmpty() && ref.peek()[0] <= to) { long[] x = ref.poll(); if (!cancelled.contains(x[2])) { want.add(new long[]{x[2], x[0]}); done.add(x[2]); } }
                refNow = to;
                if (got.size() != want.size()) return "after advancing to " + to + ": " + got.size() + " fired, expected " + want.size();
                for (int i = 0; i < got.size(); i++) if (got.get(i)[0] != want.get(i)[0] || got.get(i)[1] != want.get(i)[1])
                    return "firing " + i + ": timer " + got.get(i)[0] + " at " + got.get(i)[1] + ", expected " + want.get(i)[0] + " at " + want.get(i)[1];
                int pending = 0; for (long[] x : ref) if (!cancelled.contains(x[2])) pending++;
                if (w.size != pending) return "size " + w.size + ", expected " + pending;
            }
        }
        if (count) { stats[2] += got.size(); stats[3] += w.cascaded; stats[4] += w.fromOverflow; stats[5] = Math.max(stats[5], w.topUsed); stats[6] += w.size; }
        return null;
    }

    public static void main(String[] args) {
        System.out.println("12 tests on the real design:");
        suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; boolean survived = suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, false); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-25s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs against a priority-queue model (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, true); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design               fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised (2 to 4 bits a level, 1 to 3 levels): %,d timers scheduled, %,d cancelled, %,d fired, %,d still pending at the end,%n", stats[0], stats[1], stats[2], stats[6]);
        System.out.printf("    %,d moves down a level by cascading, %,d re-read from the overflow list, highest level used %d%n", stats[3], stats[4], stats[5]);
        System.out.println("each half of \"one level down, bottom-up\" alone (equivalent to the real design, so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; boolean ok = suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl;
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, false) != null) bad++;
            System.out.printf("  %-25s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad);
        }
    }
}
```

Real output (JDK 21):

```text
12 tests on the real design:
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  delay 0 not rounded up: killed (3 failing tests)
  level by deadline: killed (7 failing tests)
  fire before cascading: killed (1 failing test)
  ties in bucket order: killed (1 failing test)
  cancel leaves it queued: killed (2 failing tests)
  overflow never re-read: killed (4 failing tests)
  one level down, bottom-up: killed (4 failing tests)
  size kept on cancel: killed (3 failing tests)
  cancel after fire = true: killed (1 failing test)
  9/9 mutants killed
random runs against a priority-queue model (no hand-written test):
  delay 0 not rounded up    fails 2,000 of 2,000 random runs; first: seed 1: after advancing to 107: 3 fired, expected 4
  level by deadline         fails 2,000 of 2,000 random runs; first: seed 1: after advancing to 58: 1 fired, expected 2
  fire before cascading     fails 1,993 of 2,000 random runs; first: seed 1: firing 1: timer 1 at 24, expected 1 at 20
  ties in bucket order      fails 1,307 of 2,000 random runs; first: seed 1: firing 38: timer 47 at 388, expected 44 at 388
  cancel leaves it queued   fails 1,976 of 2,000 random runs; first: seed 1: after advancing to 58: 3 fired, expected 2
  overflow never re-read    fails 2,000 of 2,000 random runs; first: seed 1: after advancing to 58: 1 fired, expected 2
  one level down, bottom-up fails   662 of 2,000 random runs; first: seed 3: firing 26: timer 39 at 21004, expected 39 at 20748
  size kept on cancel       fails 1,976 of 2,000 random runs; first: seed 1: size 1, expected 0
  cancel after fire = true  fails 2,000 of 2,000 random runs; first: seed 1: cancel(2) returned true, expected false
  real design               fails 0 of 2,000 random runs
  what the 2,000 runs exercised (2 to 4 bits a level, 1 to 3 levels): 300,255 timers scheduled, 8,630 cancelled, 283,460 fired, 8,165 still pending at the end,
    151,848 moves down a level by cascading, 174,804 re-read from the overflow list, highest level used 2
each half of "one level down, bottom-up" alone (equivalent to the real design, so not counted as mutants):
  one level down only       0 failing tests, fails 0 of 2,000 random runs
  bottom-up only            0 failing tests, fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the design uses or replaces, and their costs.
>
> **Picture:** what's inside the drawers.

- **`PriorityQueue`** (the model, and the heap in section 10): a binary heap in an array; `add` and `poll` are O(log n), `peek` O(1), but `remove(Object)` is a linear search, O(n). So heap-based timers cancel lazily, and cancelled entries stay until they reach the top. `ScheduledThreadPoolExecutor` uses a heap that remembers each task's index, which makes removal O(log n), with `setRemoveOnCancelPolicy(true)`, as I know it. `DelayQueue` is a `PriorityQueue` behind a lock.
- **`TreeSet`** (section 10): a red-black tree; `add`, `remove`, `first` and `pollFirst` are O(log n), with a node object per entry.
- **Bit arithmetic:** with W = 2^bits, `d & (W − 1)` is d mod W and `d >> (bits·k)` is d / W^k for non-negative d; `(now & (span[k] − 1)) == 0` tests "now is a multiple of W^k".
- **The intrusive list:** each `Timer` carries its own `prev`, `next` and `bucket`, so removal needs no search and no extra node objects.
- **`List.sort` with `Comparator.comparingLong`**: a stable merge sort (TimSort), O(m log m) for a slot of m timers, usually tiny; on an already sorted slot it is one pass.
- **Anonymous subclasses** overriding one hook each are the mutants; the `Factory` lambda builds them, so the tests and the model run unchanged on each.

## 9. Dry run of two tests
> **In one line:** where each timer hangs, and when it moves.
>
> **Picture:** following three tickets around the clock faces.

**Test 4 (W = 8, 3 levels, now = 5), delays 7, 8, 9, 63, 64, 65 and 511:**
- Delay 7, deadline 12: distance 7 < 8, level 0, slot 12 & 7 = 4; fires at 12.
- Delays 8 and 9, deadlines 13 and 14: level 1, slot (13 >> 3) & 7 = 1 for both; at tick 8 (a multiple of 8, and (8 >> 3) & 7 = 1) they cascade to level 0, slots 5 and 6, and fire at 13 and 14.
- Delay 63, deadline 68: distance 63 < 64, level 1, slot (68 >> 3) & 7 = 0; that slot comes round at tick 64, when it moves to level 0 slot 4 and fires at 68.
- Delays 64 and 65, deadlines 69 and 70: level 2, slot (69 >> 6) & 7 = 1; at tick 64 level 2's slot 1 is cascaded *first* (top-down), straight to level 0, firing at 69 and 70.
- Delay 511, deadline 516: level 2, slot (516 >> 6) & 7 = 0; it comes round at 512, moves to level 0 and fires at 516.

**Test 3: equal deadlines:**
- Timer 1, deadline 300, scheduled at 0: distance 300, level 2, slot 4. At 256 it cascades to level 1, slot (300 >> 3) & 7 = 5.
- At 294, timers 2 and 3 with delay 6 (deadline 300) go straight to level 0, slot 300 & 7 = 4.
- At 296, level 1's slot 5 comes round and timer 1 is placed in level 0 slot 4, **behind** 2 and 3. At 300, the slot drains as [2, 3, 1]; sorting by schedule order fires 1, 2, 3.

## 10. Concurrency and time: a million timeouts (timed)
> **In one line:** on a workload where 90% of timers are cancelled, the wheel was the fastest and held only live timers; the heap was faster than the sorted set but held nearly twice the entries.
>
> **Picture:** three clerks managing a million tickets: one with hooks, one with a pile sorted from the top, one with a sorted ledger.

`TimerTimed` schedules 1,000,000 timers over 60,000 ticks (about 17 a tick) with delays of 1 to 60,000 ticks, and cancels 90% of them at a random tick before their deadline, like request timeouts where most requests answer in time (seed 63). It runs the same workload on the wheel (6 bits, 4 levels: 64 slots a level, 16.7 million ticks of range), a `PriorityQueue` with lazy cancel, and a `TreeSet` with eager removal, twice each in one JVM, and prints the second round. It also prints the most entries each held (sampled every 256 ticks) and a hash of the firing order.

```java
import java.util.*;

public class TimerTimed {                                                       // the same timeout workload on a timing wheel, a heap with lazy cancel, and a sorted set
    static final int N = 1_000_000, SPREAD = 60_000, MAXD = 60_000;
    static long[] at = new long[N], delay = new long[N], cancelAt = new long[N];   // cancelAt = -1: the timer is left to fire
    interface Impl { void schedule(int i, long now); void cancel(int i); void advance(long now); long held(); }
    static long fired, hash, peak;
    static void onFire(int i, long now) { fired++; hash = hash * 31 + i * 7 + now; }
    public static void main(String[] args) {
        Random r = new Random(63);
        for (int i = 0; i < N; i++) { at[i] = (long) i * SPREAD / N; delay[i] = 1 + r.nextInt(MAXD); cancelAt[i] = r.nextDouble() < 0.9 ? at[i] + 1 + r.nextInt(Math.max(1, (int) delay[i] - 1)) : -1; }
        for (int i = 0; i < N; i++) if (cancelAt[i] >= at[i] + delay[i]) cancelAt[i] = -1;    // a cancel at or after the deadline is too late: it fires
        String[] names = {"timing wheel (64 slots x 4)", "heap, lazy cancel", "sorted set, eager cancel"};
        System.out.println("-- 1,000,000 timers over 60,000 ticks, delays 1 to 60,000, 90% cancelled before their deadline; second of two rounds --");
        for (int round = 0; round < 2; round++) {
            for (int k = 0; k < 3; k++) {
                Impl m = make(k); fired = hash = peak = 0;
                List<List<Integer>> cancels = new ArrayList<>(); for (int t = 0; t <= SPREAD + MAXD + 1; t++) cancels.add(null);
                for (int i = 0; i < N; i++) if (cancelAt[i] >= 0) { List<Integer> l = cancels.get((int) cancelAt[i]); if (l == null) cancels.set((int) cancelAt[i], l = new ArrayList<>()); l.add(i); }
                long t0 = System.nanoTime(); int next = 0;
                for (long now = 0; now <= SPREAD + MAXD + 1; now++) {
                    m.advance(now);
                    List<Integer> c = cancels.get((int) now); if (c != null) for (int i : c) m.cancel(i);
                    while (next < N && at[next] == now) m.schedule(next++, now);
                    if ((now & 255) == 0) peak = Math.max(peak, m.held());
                }
                long ms = (System.nanoTime() - t0) / 1_000_000;
                if (round == 1) System.out.printf("%-28s | %,6d ms | %,7d fired | most entries held %,9d | order hash %016x%n", names[k], ms, fired, peak, hash);
            }
        }
    }
    static Impl make(int k) {
        if (k == 0) return new Impl() {
            final TimingWheel.Wheel w = new TimingWheel.Wheel(6, 4); final TimingWheel.Timer[] h = new TimingWheel.Timer[N];
            public void schedule(int i, long now) { h[i] = w.schedule(at[i] + delay[i] - w.now, i, () -> onFire(i, w.now)); }
            public void cancel(int i) { w.cancel(h[i]); h[i] = null; }
            public void advance(long now) { w.advanceTo(now); }
            public long held() { return w.size; }
        };
        if (k == 1) return new Impl() {
            final PriorityQueue<long[]> q = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); final boolean[] dead = new boolean[N];
            public void schedule(int i, long now) { q.add(new long[]{at[i] + delay[i], i}); }
            public void cancel(int i) { dead[i] = true; }                        // O(1), but the entry stays until its deadline
            public void advance(long now) { while (!q.isEmpty() && q.peek()[0] <= now) { long[] x = q.poll(); if (!dead[(int) x[1]]) onFire((int) x[1], now); } }
            public long held() { return q.size(); }
        };
        return new Impl() {
            final TreeSet<long[]> s = new TreeSet<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); final long[][] e = new long[N][];
            public void schedule(int i, long now) { e[i] = new long[]{at[i] + delay[i], i}; s.add(e[i]); }
            public void cancel(int i) { s.remove(e[i]); e[i] = null; }
            public void advance(long now) { while (!s.isEmpty() && s.first()[0] <= now) { long[] x = s.pollFirst(); onFire((int) x[1], now); } }
            public long held() { return s.size(); }
        };
    }
}
```

Real output (JDK 21):

```text
-- 1,000,000 timers over 60,000 ticks, delays 1 to 60,000, 90% cancelled before their deadline; second of two rounds --
timing wheel (64 slots x 4)  |    238 ms | 100,441 fired | most entries held   275,436 | order hash b6be07458ee9eb1b
heap, lazy cancel            |    613 ms | 100,441 fired | most entries held   500,377 | order hash b6be07458ee9eb1b
sorted set, eager cancel     |  1,743 ms | 100,441 fired | most entries held   275,436 | order hash b6be07458ee9eb1b
```

What 7 runs showed:
- **Time:** the wheel took 138–238 ms for the whole workload, the heap 539–613 ms and the sorted set 1,254–1,743 ms. For 1 million schedules, about 900,000 cancels and 120,002 ticks, the wheel did O(1) work; the heap paid O(log n) per schedule and per poll; the tree paid O(log n) per schedule and per cancel, plus a node allocation and rebalancing each time.
- **Memory:** the heap's lazy cancel kept cancelled timers until their deadline came round: 500,377 entries at most against 275,436 live timers for the wheel and the tree. With longer timeouts and more cancels, that ratio grows; it is why Netty's and Kafka's timers unlink cancelled entries (as I know them) and why `ScheduledThreadPoolExecutor` has a remove-on-cancel policy.
- **Correctness:** all three fired the same 100,441 timers in the same order (the same hash in every run), the ones not cancelled before their deadline.
- **What this doesn't show:** threads. A real timer service has many threads scheduling and cancelling, and one timer thread advancing (section 11).

## 11. Extensibility: likely follow-ups
> **In one line:** real time, threads, skipping idle ticks, periodic timers, and durability.
>
> **Picture:** the same clock, wired into a building.

- **Real time:** a timer thread sleeps one tick (say 1 ms or 10 ms), then advances to `ceil(elapsed / tick)`. A delay in ms becomes `ceil(delay / tick)` ticks, so a timer can fire up to one tick late but never early. Coarser ticks mean less work and less precision.
- **Threads:** keep the wheel single-threaded. Other threads put "schedule" and "cancel" requests on a lock-free queue that the timer thread drains each tick (Netty's `HashedWheelTimer` works this way, as I know it), and fired tasks are handed to an executor (Day 54) so a slow task doesn't delay the clock.
- **Skipping idle ticks:** with few timers, ticking every millisecond wastes CPU. Kafka's timer keeps non-empty buckets in a `DelayQueue` and sleeps until the next one is due, as I know it; that keeps O(1) schedule and cancel and costs O(log buckets) only per bucket.
- **Periodic and rescheduled timers:** a task that reschedules itself (test 8), with back-off and jitter (backend Day 41) for retries.
- **Durability:** timers here vanish on a crash. Durable timers (reminders, scheduled jobs) are stored in a database and loaded into the wheel near their deadline (Day 26, system design Day 19).
- **Sharding:** one wheel per core or per connection group, to avoid a single timer thread becoming the bottleneck.

## 12. Common mistakes
> **In one line:** what breaks timer code.
>
> **Picture:** the clock-maker's incident book.

- Choosing the level from the deadline instead of the distance, or the slot from the distance instead of the deadline.
- Firing a slot before cascading into it; a timer due now waits a full rotation.
- Moving timers one level down *and* cascading bottom-up (each alone was harmless here).
- Forgetting the overflow list, or never re-reading it.
- A delay of 0 hung on the slot just fired.
- Assuming a slot's timers are in schedule order after cascading.
- Cancelling lazily in a heap and leaking memory under heavy cancellation (500,377 entries against 275,436 here); or `PriorityQueue.remove(Object)`, which is O(n).
- Running slow tasks on the timer thread, so every later timer is late.
- Converting ms to ticks by rounding down, so timers fire early.

## 13. Every-corner checklist
> **In one line:** questions to answer before calling the timer service done.
>
> **Picture:** the inspector's list for the clock.

- [ ] Tick size, and how milliseconds map to ticks (rounding up)?
- [ ] Range: bits × levels; what happens beyond it?
- [ ] Order of cascade and fire within a tick; order among equal deadlines?
- [ ] Delay 0, negative delays, time going back?
- [ ] Cancel: O(1)? Return value before and after firing? Memory freed?
- [ ] Tasks that schedule or cancel from inside a callback?
- [ ] Threads: who may call `schedule` and `cancel`, and who advances?
- [ ] Slow tasks: run on an executor?
- [ ] Idle CPU when there are few timers?
- [ ] Crash: are timers allowed to vanish?

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** the clock-maker explaining the clock.

1. **Heap or timing wheel?** A heap is O(log n) per operation and simple; a wheel is O(1) with bounded precision (one tick). With a million timeouts, 90% cancelled, the wheel took 138–238 ms against the heap's 539–613 ms here.
2. **How does a hierarchical wheel cover long delays?** L levels of W slots cover W^L ticks: 4 levels of 64 slots cover 16.7 million ticks (4.6 hours at 1 ms) with 256 slots.
3. **What is cascading?** When a higher level's slot comes round, its timers are placed again in lower levels; each timer moves at most L times in its life.
4. **Why cascade from the top down?** So a timer moved one level down into that level's current slot is cascaded again in the same tick; or place fully, and the order doesn't matter.
5. **How do you cancel in O(1)?** Keep a handle with links into a doubly linked bucket and unlink it.
6. **What does a delay of 0 mean?** The next tick; the current slot has already fired.
7. **How do Kafka and Netty use this?** Kafka's request purgatory uses hierarchical wheels with a `DelayQueue` of buckets; Netty's `HashedWheelTimer` is a single wheel with rounds, as I know them.
8. **What about precision?** One tick, and only late, never early: a 1 ms tick fires a 10.2 ms timer at 11 ms.

## 15. Scenario-based questions
> **In one line:** what you would do.
>
> **Picture:** calls to the clock-maker.

- **A gateway with 2 million in-flight requests, each with a 30 s timeout, runs out of heap.** A heap of timers with lazy cancel keeps every completed request's timer until 30 s pass; unlink on cancel, or use a wheel.
- **Retries fire before the timeout they were meant to follow.** Equal deadlines in arbitrary order; fire in schedule order.
- **Timeouts fire up to 5 seconds late under load.** Slow callbacks on the timer thread; hand fired tasks to an executor.
- **Session expiry for 50 million users.** A wheel with coarse ticks (1 s) and enough levels for the longest session; or lazy expiry checked on access, plus a wheel for cleanup.
- **A product asks for reminders a year ahead that survive restarts.** A database of timers, and a wheel loaded with the next hour's.

## 16. Quick revision
> **In one line:** the six lines to remember.
>
> **Picture:** the clock-maker's card.

- Level by distance, slot by deadline; overflow beyond W^L.
- Each tick: cascade (overflow, then top level down), then fire level 0's slot.
- Delay 0 means next tick; equal deadlines in schedule order.
- Cancel by unlinking, O(1); true only if pending.
- A heap is O(log n) and keeps lazily cancelled entries; a wheel is O(1) to one tick's precision.
- One thread owns the wheel; tasks run on an executor.
