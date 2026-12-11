# Day 48: Design a Unique ID Generator (Snowflake style: 64-bit ids made of milliseconds since an epoch, a worker id and a per-millisecond sequence; ordered by time, generated without coordination; a full millisecond waits for the next; a clock that steps back a little is waited out and a big step is refused; worker ids and time bits checked; a model on 2,000 random scripts; 8 mutants; and real threads where one shared generator without a lock handed out 1,136,362–1,287,317 duplicate ids out of 1,600,000, while the locked one was held at its 4,096-per-millisecond ceiling and one generator per thread was 6–7 times faster)

**Goal:** design the class behind `nextId()` for orders, messages or tweets: unique across many machines, roughly sorted by time, 64 bits so it fits a `long` and a database `BIGINT`, and fast. Interviewers ask it as "design Twitter's Snowflake", "generate unique ids without a central database", or as the id part of a URL shortener or chat system. The questions that sink candidates: **what happens in the same millisecond**, **what happens when 4,096 ids are taken in one millisecond**, **what happens when the clock goes backwards**, **how worker ids are assigned**, and **what breaks with two threads**.

**Run:** `java SnowflakeLld.java` on JDK 21 (about 1 s) and `java SnowflakeRace.java` (about 3–4 s; its numbers change every run). **Practice set:** [Day 48 practice problems](day-48-practice-problems.md). Related: system design [Day 32 unique ID generator](../system-design/day-32-unique-id-generator.md) (the distributed view), [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 46 idempotency keys](day-46-idempotency-keys.md).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `SnowflakeLld` was run 6 more times with identical output (md5 `d01ff3ca…` each time: 12/12 tests passed, all 8 mutants killed). It uses a simulated clock, so it's deterministic. `SnowflakeRace` uses the real clock and real threads on a box with 8 CPUs; its ranges come from 7 runs. How Twitter's, Discord's or other real generators behave is described as I know it, not run.

**Three things learned while building it:**
- **Without a lock, most ids were duplicates.** One generator shared by 8 threads without `synchronized` returned 1,136,362–1,287,317 duplicate ids out of 1,600,000 in 7 runs, and 47,204–126,605 times a thread even got an id not larger than its previous one. Two threads read the same `last` and `seq` and build the same id.
- **The lock wasn't the bottleneck; the sequence was.** With 12 sequence bits one generator can make 4,096 ids per millisecond, so 1,600,000 ids need at least 390 ms. The synchronized generator took 395–416 ms, right at that ceiling, and a lock-free compare-and-swap version was no faster (412–488 ms). One generator per thread, each with its own worker id, took 56–65 ms.
- **Random scripts alone find some bugs only rarely.** Against the model, `NoExhaustCheck` differed in just 163 of 2,000 random scripts and `AlwaysRefuseBack` in 377, because running out of time bits and small clock steps are uncommon in random input. The hand-written tests for exhaustion and for a 3 ms step back are what make those failures certain.

---

## 1. Words you need today
> **In one line:** the parts of an id and the things that can go wrong with clocks.
>
> **Picture:** a ticket printed as "minute 1234, booth 42, ticket 7 of this minute".

| Word | Meaning |
|---|---|
| Epoch | the custom start time; ids count milliseconds from it (here 2024-01-01) |
| Time bits | how many bits hold the milliseconds since the epoch: 41 bits last about 69.7 years |
| Worker id | which generator made the id: 10 bits = 1,024 generators |
| Sequence | the counter inside one millisecond: 12 bits = 4,096 ids per ms per worker |
| k-sorted | sorted by time across machines, but only to within clock differences; within one generator, strictly increasing |
| Clock step back | the system clock moves backwards (NTP correction, VM migration, leap second handling) |
| Monotonic clock | a clock that never goes back (`System.nanoTime`), but has no meaning as a date |
| Exhaustion | the time bits run out; the generator must refuse rather than wrap around |

## 2. Requirements
> **In one line:** unique, 64-bit, time-ordered, fast, and safe when clocks misbehave.
>
> **Picture:** the ticket machine's spec sheet.

**Functional:**
- `nextId()` returns a 64-bit positive `long`, unique across all generators of the system.
- Ids from one generator strictly increase; ids from different generators sort by time to within clock skew.
- `decode(id)` returns time, worker and sequence (for debugging and for "created at" without another column).
- Configurable layout (time, worker, sequence bits) and epoch.

**Non-functional:**
- No network call per id; millions of ids per second per machine.
- Thread-safe.
- Clock steps back: small ones are waited out, big ones refused loudly.
- Misconfiguration (worker id too big, clock before epoch) refused, never silently wrapped.

## 3. Entities and responsibilities
> **In one line:** a generator, a clock it doesn't own, and a layout.
>
> **Picture:** the ticket machine, the wall clock, and the template the tickets are printed on.

| Class | Responsibility |
|---|---|
| `Layout` (record) | the number of bits for time, worker and sequence |
| `Clock` (interface) | `now()` and `sleep(ms)`; the real one uses the system clock, tests use `ManualClock` |
| `Generator` | holds `last` (the last millisecond used) and `seq`; `nextId()`, `decode()` |
| `Parts` (record) | the decoded time, worker and sequence |
| worker id source | outside the class: configuration, a coordination service, or a lease (§11) |

## 4. The flow of `nextId()`
> **In one line:** read the clock, compare with the last millisecond, pick the sequence, check, commit, compose.
>
> **Picture:** the booth clerk looks at the clock, checks whether the minute changed, and tears off the next ticket.

```text
t = clock.now()
t < epoch                      -> refuse "clock N ms before epoch"
t < last  (clock went back)    -> back <= limit: wait until the clock reaches last, t = last
                                  back >  limit: refuse "clock moved back N ms"
t == last                      -> s = seq + 1; if s overflows: wait until last + 1, s = 0
t >  last                      -> s = 0
t - epoch doesn't fit          -> refuse "time bits exhausted"
commit: last = t, seq = s      (only now, after every check)
id = (t - epoch) << (workerBits + seqBits) | worker << seqBits | s
```

## 5. APIs
> **In one line:** small on purpose.
>
> **Picture:** one button and a decoder ring.

```java
Generator(Layout layout, long epochMs, long workerId, long maxBackwardsMs, Clock clock)  // throws if workerId doesn't fit
synchronized long nextId()            // throws IllegalStateException: before epoch, clock moved back too far, time bits exhausted
Parts decode(long id)                 // time (epoch added back), worker, sequence
```

## 6. The key design decisions
> **In one line:** each choice answers one of the interview's trick questions.
>
> **Picture:** the decisions pinned above the ticket machine.

| Decision | Why |
|---|---|
| Time in the highest bits | ids sort by time; B-tree indexes get appends at the end instead of random inserts |
| 41 / 10 / 12 bits, top bit 0 | 69.7 years, 1,024 workers, 4,096 per ms; positive in a signed `long` (Java and SQL `BIGINT`) |
| Custom epoch | starting at 1970 would waste 54 years of the 69.7 |
| Wait when a millisecond is full | the alternative (borrowing the next millisecond early) makes ids run ahead of the clock |
| Wait out small clock steps, refuse big ones | waiting 2 ms is invisible; waiting 10 minutes would hang every request, so fail loudly and let monitoring react |
| Commit after checks | a refused call leaves `last` and `seq` as they were, so the next id continues correctly |
| Clock injected | tests and the model control time exactly; the real clock is one line |
| `synchronized nextId()` | the read-modify-write of `last` and `seq` must be one step (§10) |
| Worker id checked at construction | a worker id of 1024 with 10 bits would spill into the time bits and collide with other ids |

## 7. The full program
> **In one line:** the generator, 8 mutants, a model, 12 tests and a demo in one file.
>
> **Picture:** the machine, the broken copies, and the inspector.

```java
import java.util.*;

// A Snowflake-style unique id generator: 64-bit ids = time since epoch | worker id | sequence, ordered by time, no coordination.
public class SnowflakeLld {
    interface Clock { long now(); void sleep(long ms); }
    static class ManualClock implements Clock {                                  // simulated milliseconds: tests decide when time moves
        long t; int sleeps; ManualClock(long t) { this.t = t; }
        public long now() { return t; } public void sleep(long ms) { t += ms; sleeps++; }
    }
    record Layout(int timeBits, int workerBits, int seqBits) { static final Layout DEFAULT = new Layout(41, 10, 12); }
    record Parts(long time, long worker, long seq) {}

    static class Generator {
        final Layout lay; final long epoch, worker, maxBackMs; final Clock clock;
        long last = -1, seq = 0;                                                 // the last millisecond used and its sequence
        Generator(Layout lay, long epoch, long worker, long maxBackMs, Clock clock) {
            this.lay = lay; this.epoch = epoch; this.worker = worker; this.maxBackMs = maxBackMs; this.clock = clock; checkWorker();
        }
        protected void checkWorker() {
            if (worker < 0 || worker >= (1L << lay.workerBits())) throw new IllegalArgumentException("worker id " + worker + " outside 0.." + ((1L << lay.workerBits()) - 1));
        }
        synchronized long nextId() {
            long t = clock.now();
            if (t < epoch) throw new IllegalStateException("clock " + (epoch - t) + " ms before epoch");
            if (t < last) t = handleBackwards(t);
            long mask = (1L << lay.seqBits()) - 1, s;
            if (t == last) { s = (seq + 1) & mask; if (s == 0) { t = handleOverflow(); s = seqForNewMs(); } }   // this millisecond is full: wait for the next
            else s = seqForNewMs();
            long d = sinceEpoch(t); checkExhausted(d);
            last = t; seq = s;                                                   // commit only after every check passed
            return compose(d, s);
        }
        protected long handleBackwards(long t) {
            long back = last - t;
            if (back > maxBackMs) throw new IllegalStateException("clock moved back " + back + " ms");
            return waitUntil(last);                                              // small step back: wait it out, then continue in 'last'
        }
        protected long handleOverflow() { return waitUntil(last + 1); }
        protected long seqForNewMs() { return 0; }
        protected long sinceEpoch(long t) { return t - epoch; }
        protected void checkExhausted(long d) { if (d >= (1L << lay.timeBits())) throw new IllegalStateException("time bits exhausted"); }
        protected long compose(long d, long s) { return d << (lay.workerBits() + lay.seqBits()) | worker << lay.seqBits() | s; }
        long waitUntil(long target) { long now; while ((now = clock.now()) < target) clock.sleep(1); return now; }
        Parts decode(long id) {
            int sb = lay.seqBits(), wb = lay.workerBits();
            return new Parts((id >>> (wb + sb)) + epoch, (id >>> sb) & ((1L << wb) - 1), id & ((1L << sb) - 1));
        }
    }
    // ---- mutants: each breaks one rule
    static class NoBackwardsCheck extends Generator { NoBackwardsCheck(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected long handleBackwards(long t) { return t; } }
    static class AlwaysRefuseBack extends Generator { AlwaysRefuseBack(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected long handleBackwards(long t) { throw new IllegalStateException("clock moved back " + (last - t) + " ms"); } }
    static class OverflowNoWait extends Generator { OverflowNoWait(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected long handleOverflow() { return last; } }
    static class SeqNotReset extends Generator { SeqNotReset(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected long seqForNewMs() { return seq; } }
    static class WorkerShiftWrong extends Generator { WorkerShiftWrong(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected long compose(long d, long s) { return d << (lay.workerBits() + lay.seqBits()) | worker << lay.workerBits() | s; } }
    static class EpochIgnored extends Generator { EpochIgnored(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected long sinceEpoch(long t) { return t; } }
    static class NoExhaustCheck extends Generator { NoExhaustCheck(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected void checkExhausted(long d) {} }
    static class WorkerUnchecked extends Generator { WorkerUnchecked(Layout l, long e, long w, long m, Clock c) { super(l, e, w, m, c); } protected void checkWorker() {} }
    interface Factory { Generator make(Layout l, long epoch, long worker, long maxBack, Clock c); }

    // ---- a scripted run: ops are "+k" (move the clock by k ms, may be negative) or "id"
    static String script(Factory f, Layout l, long epoch, long worker, long maxBack, long start, List<String> ops) {
        ManualClock c = new ManualClock(start); Generator g;
        try { g = f.make(l, epoch, worker, maxBack, c); } catch (IllegalArgumentException e) { return "ERR " + e.getMessage(); }
        StringJoiner j = new StringJoiner(" ");
        for (String op : ops) {
            if (op.startsWith("+")) { c.t += Long.parseLong(op.substring(1)); continue; }
            try { j.add(Long.toString(g.nextId())); } catch (IllegalStateException e) { j.add("ERR " + e.getMessage()); }
        }
        return j + " | clock " + c.t;
    }
    // the model: the same rules written as arithmetic on plain numbers (multiplication, not shifts), with the waits computed directly
    static String model(Layout l, long epoch, long worker, long maxBack, long start, List<String> ops) {
        long wPow = 1, sPow = 1, tPow = 1;
        for (int i = 0; i < l.workerBits(); i++) wPow *= 2; for (int i = 0; i < l.seqBits(); i++) sPow *= 2; for (int i = 0; i < l.timeBits(); i++) tPow *= 2;
        if (worker < 0 || worker >= wPow) return "ERR worker id " + worker + " outside 0.." + (wPow - 1);
        long clock = start, last = -1, seq = 0; List<String> out = new ArrayList<>();
        for (String op : ops) {
            if (op.startsWith("+")) { clock += Long.parseLong(op.substring(1)); continue; }
            if (clock < epoch) { out.add("ERR clock " + (epoch - clock) + " ms before epoch"); continue; }
            if (clock < last && last - clock > maxBack) { out.add("ERR clock moved back " + (last - clock) + " ms"); continue; }
            if (clock < last) clock = last;                                      // waited until the clock reached 'last'
            long t = clock, s;
            if (t == last && seq + 1 == sPow) { t = last + 1; clock = t; s = 0; }   // full: the clock was slept to the next ms
            else s = t == last ? seq + 1 : 0;
            if (t - epoch >= tPow) { out.add("ERR time bits exhausted"); continue; }
            last = t; seq = s; out.add(Long.toString((t - epoch) * wPow * sPow + worker * sPow + s));
        }
        return String.join(" ", out) + " | clock " + clock;
    }
    static Object[] randomCase(Random r) {
        Layout l = new Layout(5 + r.nextInt(6), 1 + r.nextInt(3), 1 + r.nextInt(3));
        long epoch = r.nextInt(50), worker = r.nextInt((1 << l.workerBits()) + 1) - (r.nextInt(40) == 0 ? 2 : 0), maxBack = r.nextInt(4), start = epoch - 2 + r.nextInt(6);
        List<String> ops = new ArrayList<>();
        for (int i = 0, n = 5 + r.nextInt(40); i < n; i++) ops.add(r.nextInt(3) == 0 ? "+" + (r.nextInt(11) - 5 + (r.nextInt(8) == 0 ? 30 : 0)) : "id");
        return new Object[]{l, epoch, worker, maxBack, start, ops};
    }
    @SuppressWarnings("unchecked")
    static boolean randomRun(Factory f, long seed) {
        Object[] c = randomCase(new Random(seed));
        Layout l = (Layout) c[0]; long e = (long) c[1], w = (long) c[2], m = (long) c[3], st = (long) c[4]; List<String> ops = (List<String>) c[5];
        String got; try { got = script(f, l, e, w, m, st, ops); } catch (Throwable x) { got = "THREW " + x; }
        return got.equals(model(l, e, w, m, st, ops));
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static List<String> ops(String s) { return List.of(s.split(" ")); }
    static final Layout D = Layout.DEFAULT, TINY = new Layout(3, 2, 2);
    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed;
        check("the bit layout: 5 ms after the epoch, worker 3, first id = 5<<22 | 3<<12", script(f, D, 1000, 3, 5, 1005, ops("id")).equals((5L << 22 | 3L << 12) + " | clock 1005"));
        check("ids in the same millisecond count up 0, 1, 2; a new millisecond starts again at 0",
            script(f, D, 0, 0, 5, 7, ops("id id id +1 id")).equals((7L << 22) + " " + (7L << 22 | 1) + " " + (7L << 22 | 2) + " " + (8L << 22) + " | clock 8"));
        check("a full millisecond waits for the next one (2 sequence bits: the 5th id moves to the next ms)",
            script(f, TINY, 0, 1, 5, 2, ops("id id id id id")).equals("36 37 38 39 52 | clock 3"));
        check("a clock that steps back 3 ms (limit 5) is waited out, and ids keep increasing",
            script(f, D, 0, 0, 5, 10, ops("id +-3 id")).equals((10L << 22) + " " + (10L << 22 | 1) + " | clock 10"));
        check("a clock that steps back 10 ms (limit 5) is refused; ids continue when time catches up",
            script(f, D, 0, 0, 5, 10, ops("id +-10 id +11 id")).equals((10L << 22) + " ERR clock moved back 10 ms " + (11L << 22) + " | clock 11"));
        check("a worker id that doesn't fit in its bits is refused when the generator is made", script(f, D, 0, 1024, 5, 0, ops("id")).equals("ERR worker id 1024 outside 0..1023")
            && script(f, D, 0, -1, 5, 0, ops("id")).equals("ERR worker id -1 outside 0..1023"));
        check("a clock before the epoch is refused", script(f, D, 1000, 0, 5, 990, ops("id")).equals("ERR clock 10 ms before epoch | clock 990"));
        check("when the time bits run out, ids are refused instead of wrapping (3 time bits: 8 ms of ids)",
            script(f, TINY, 0, 0, 5, 7, ops("id +1 id")).equals("112 ERR time bits exhausted | clock 8"));
        check("decode gives back time, worker and sequence", decodeOk(f));
        check("two workers in the same millisecond never collide, and their ids sort by time", twoWorkersOk(f));
        check("a refused id doesn't change the state: the next id continues the sequence",
            script(f, D, 0, 0, 2, 20, ops("id id +-5 id +5 id")).equals((20L << 22) + " " + (20L << 22 | 1) + " ERR clock moved back 5 ms " + (20L << 22 | 2) + " | clock 20"));
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("2,000 random scripts (tiny layouts, clock jumps both ways, full milliseconds, bad workers, exhaustion) match the model", ok); }
        quiet = false; return failed == f0;
    }
    static boolean decodeOk(Factory f) {
        ManualClock c = new ManualClock(1_700_000_000_123L); Generator g = f.make(D, 1_600_000_000_000L, 517, 5, c);
        g.nextId(); long id = g.nextId(); Parts p = g.decode(id);
        return p.equals(new Parts(1_700_000_000_123L, 517, 1));
    }
    static boolean twoWorkersOk(Factory f) {
        ManualClock c = new ManualClock(100); Generator a = f.make(D, 0, 1, 5, c), b = f.make(D, 0, 2, 5, c);
        Set<Long> all = new HashSet<>(); List<Long> order = new ArrayList<>();
        for (int ms = 0; ms < 3; ms++) { for (int i = 0; i < 3; i++) { long x = a.nextId(), y = b.nextId(); all.add(x); all.add(y); order.add(x); order.add(y); } c.t++; }
        List<Long> sorted = new ArrayList<>(order); Collections.sort(sorted);
        boolean timeSorted = true; for (int i = 1; i < sorted.size(); i++) if (a.decode(sorted.get(i)).time() < a.decode(sorted.get(i - 1)).time()) timeSorted = false;
        return all.size() == 18 && timeSorted;
    }

    public static void main(String[] args) {
        System.out.println("demo: default layout (41 time bits, 10 worker bits, 12 sequence bits), epoch 2024-01-01, worker 42");
        long epoch = 1_704_067_200_000L; ManualClock c = new ManualClock(epoch + 86_400_000L * 340 + 1234);
        Generator g = new Generator(Layout.DEFAULT, epoch, 42, 5, c);
        for (int i = 0; i < 3; i++) { long id = g.nextId(); System.out.println("  " + id + " -> " + g.decode(id)); }
        c.t -= 2; long id = g.nextId(); System.out.println("  clock stepped back 2 ms -> waited " + c.sleeps + " ms, " + id + " -> " + g.decode(id));
        for (int i = 0; i < 4092; i++) g.nextId();
        id = g.nextId(); System.out.println("  after 4,096 ids in one ms the next waited (" + c.sleeps + " sleeps so far): " + g.decode(id));
        c.t -= 50; try { g.nextId(); } catch (IllegalStateException e) { System.out.println("  clock stepped back 50 ms -> " + e.getMessage()); }
        System.out.printf("  41 time bits last %.1f years from the epoch; 4,096 ids per ms per worker = %,d per second; 1,024 workers%n", (1L << 41) / (365.25 * 86_400_000), 4096 * 1000);
        System.out.println("tests on the real design:");
        boolean ok = suite(Generator::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("NoBackwardsCheck", NoBackwardsCheck::new); muts.put("AlwaysRefuseBack", AlwaysRefuseBack::new); muts.put("OverflowNoWait", OverflowNoWait::new); muts.put("SeqNotReset", SeqNotReset::new);
        muts.put("WorkerShiftWrong", WorkerShiftWrong::new); muts.put("EpochIgnored", EpochIgnored::new); muts.put("NoExhaustCheck", NoExhaustCheck::new); muts.put("WorkerUnchecked", WorkerUnchecked::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; threw = e2.getClass().getSimpleName(); }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ", then a test threw " + threw + ")" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(mu.getValue(), sd)) bad++;
            alone.append(String.format("  %-20s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Generator::new, sd)) realBad++;
        System.out.println("  real design          fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: default layout (41 time bits, 10 worker bits, 12 sequence bits), epoch 2024-01-01, worker 42
  123211879479943168 -> Parts[time=1733443201234, worker=42, seq=0]
  123211879479943169 -> Parts[time=1733443201234, worker=42, seq=1]
  123211879479943170 -> Parts[time=1733443201234, worker=42, seq=2]
  clock stepped back 2 ms -> waited 2 ms, 123211879479943171 -> Parts[time=1733443201234, worker=42, seq=3]
  after 4,096 ids in one ms the next waited (3 sleeps so far): Parts[time=1733443201235, worker=42, seq=0]
  clock stepped back 50 ms -> clock moved back 50 ms
  41 time bits last 69.7 years from the epoch; 4,096 ids per ms per worker = 4,096,000 per second; 1,024 workers
tests on the real design:
  PASS the bit layout: 5 ms after the epoch, worker 3, first id = 5<<22 | 3<<12
  PASS ids in the same millisecond count up 0, 1, 2; a new millisecond starts again at 0
  PASS a full millisecond waits for the next one (2 sequence bits: the 5th id moves to the next ms)
  PASS a clock that steps back 3 ms (limit 5) is waited out, and ids keep increasing
  PASS a clock that steps back 10 ms (limit 5) is refused; ids continue when time catches up
  PASS a worker id that doesn't fit in its bits is refused when the generator is made
  PASS a clock before the epoch is refused
  PASS when the time bits run out, ids are refused instead of wrapping (3 time bits: 8 ms of ids)
  PASS decode gives back time, worker and sequence
  PASS two workers in the same millisecond never collide, and their ids sort by time
  PASS a refused id doesn't change the state: the next id continues the sequence
  PASS 2,000 random scripts (tiny layouts, clock jumps both ways, full milliseconds, bad workers, exhaustion) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  NoBackwardsCheck: killed (4 failing tests)
  AlwaysRefuseBack: killed (2 failing tests)
  OverflowNoWait: killed (2 failing tests)
  SeqNotReset: killed (3 failing tests)
  WorkerShiftWrong: killed (3 failing tests)
  EpochIgnored: killed (3 failing tests)
  NoExhaustCheck: killed (2 failing tests)
  WorkerUnchecked: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  NoBackwardsCheck     fails 892 of 2,000 random runs
  AlwaysRefuseBack     fails 377 of 2,000 random runs
  OverflowNoWait       fails 711 of 2,000 random runs
  SeqNotReset          fails 1,092 of 2,000 random runs
  WorkerShiftWrong     fails 670 of 2,000 random runs
  EpochIgnored         fails 1,405 of 2,000 random runs
  NoExhaustCheck       fails 163 of 2,000 random runs
  WorkerUnchecked      fails 436 of 2,000 random runs
  real design          fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** shifts, masks and a monitor.
>
> **Picture:** the gears inside the ticket machine.

| Piece | What it does here |
|---|---|
| `<<`, `\|` | place each part in its bits: `d << 22 \| worker << 12 \| s` |
| `>>>` and `& mask` | decode: unsigned shift right, then keep the low bits; `>>>` avoids sign extension |
| `(1L << bits) - 1` | a mask of `bits` ones; the `L` matters: `1 << 41` on an `int` is wrong |
| `synchronized` method | one thread at a time per generator; also makes `last` and `seq` visible to the next thread |
| `record Layout`, `record Parts` | immutable value types with `equals` for tests |
| `System.currentTimeMillis()` | wall-clock time, which can step back; `System.nanoTime()` can't but isn't a date |
| `Thread.onSpinWait()` | a hint to the CPU while busy-waiting for the next millisecond (in `SnowflakeRace`) |
| `AtomicLong.compareAndSet` | the lock-free version: pack (ms, seq) in one `long` and swap it atomically |

## 9. Dry run of the demo and two tests
> **In one line:** follow the numbers bit by bit.
>
> **Picture:** the clerk's notebook.

- **Demo, first id:** epoch 2024-01-01 (1,704,067,200,000), clock 340 days and 1,234 ms later. `d = 29,376,001,234`; `d << 22` = 123,211,879,479,771,136; plus `42 << 12` = 172,032; plus seq 0 = **123211879479943168** (the run's first line). Decode gives back the time, worker 42 and seq 0.
- **Clock back 2 ms:** `t < last` and the step (2) is within the limit (5): the generator sleeps 2 times 1 ms until `t == last`, then takes seq 3 in the same millisecond. Ids still increase.
- **Full millisecond:** seq reached 4,095; the next call computes 4,096 & 4,095 = 0, so it waits until `last + 1` and starts at seq 0 in the next millisecond (the run shows time …235, seq 0, after 3 sleeps in total).
- **Test 3 with the tiny layout** (3 time bits, 2 worker bits, 2 sequence bits), worker 1, clock 2: ids are `2 << 4 | 1 << 2 | s` = 36, 37, 38, 39; the 5th call overflows, waits to 3: `3 << 4 | 4 | 0` = **52**, clock 3.
- **Test "refused id doesn't change state":** ids at 20 (seq 0, 1); the clock goes back 5 with a limit of 2: refused; the clock returns to 20: the next id has seq **2**, not 0 or 1.

## 10. Concurrency: many threads, one generator
> **In one line:** without a lock, two threads build the same id; with a lock, one generator is limited by its sequence bits; one generator per thread scales.
>
> **Picture:** two clerks tearing tickets from the same pad without looking at each other.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// 8 threads take 200,000 ids each from the real clock. Duplicates, speed, and the 4,096-per-millisecond ceiling.
public class SnowflakeRace {
    static final int THREADS = 8, PER = 200_000, SEQ_BITS = 12; static final long MASK = (1 << SEQ_BITS) - 1, EPOCH = 1_704_067_200_000L;
    interface Gen { long next(); }
    static class Unsafe implements Gen {                                          // the textbook code with 'synchronized' forgotten
        final long worker; long last = -1, seq; int waits; Unsafe(long w) { worker = w; }
        public long next() {
            long t = System.currentTimeMillis();
            if (t == last) { seq = (seq + 1) & MASK; if (seq == 0) { waits++; while ((t = System.currentTimeMillis()) <= last) Thread.onSpinWait(); } } else seq = 0;
            last = t; return (t - EPOCH) << 22 | worker << SEQ_BITS | seq;
        }
    }
    static class Locked extends Unsafe { Locked(long w) { super(w); } public synchronized long next() { return super.next(); } }
    static class Cas implements Gen {                                            // lock-free: state = (ms << 12 | seq) in one AtomicLong
        final long worker; final AtomicLong state = new AtomicLong(); final LongAdder waits = new LongAdder(); Cas(long w) { worker = w; }
        public long next() {
            while (true) {
                long old = state.get(), lastMs = old >>> SEQ_BITS, t = System.currentTimeMillis() - EPOCH, nu;
                if (t < lastMs) t = lastMs;                                      // (no clock steps in this test)
                if (t == lastMs) { long s = (old & MASK) + 1; if (s > MASK) { waits.increment(); Thread.onSpinWait(); continue; } nu = old + 1; }   // full: spin and retry
                else nu = t << SEQ_BITS;
                if (state.compareAndSet(old, nu)) return (nu >>> SEQ_BITS) << 22 | worker << SEQ_BITS | (nu & MASK);
            }
        }
    }
    static long[] run(java.util.function.IntFunction<Gen> genFor) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1); List<Future<long[]>> fs = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) { Gen g = genFor.apply(t); fs.add(ex.submit(() -> { go.await(); long[] ids = new long[PER]; for (int i = 0; i < PER; i++) ids[i] = g.next(); return ids; })); }
        long t0 = System.nanoTime(); go.countDown(); long[] all = new long[THREADS * PER]; int k = 0; int notIncreasing = 0;
        for (Future<long[]> f : fs) { long[] ids = f.get(); for (int i = 0; i < PER; i++) { if (i > 0 && ids[i] <= ids[i - 1]) notIncreasing++; all[k++] = ids[i]; } }
        long ms = (System.nanoTime() - t0) / 1_000_000; ex.shutdown();
        Arrays.sort(all); long dups = 0; for (int i = 1; i < all.length; i++) if (all[i] == all[i - 1]) dups++;
        return new long[]{ms, dups, notIncreasing};
    }
    public static void main(String[] a) throws Exception {
        System.out.printf("%d threads x %,d ids = %,d ids; 12 sequence bits = 4,096 ids per ms per generator%n", THREADS, PER, THREADS * PER);
        for (int round = 0; round < 2; round++) {                                 // round 0 warms up the JIT; round 1 is printed
            Unsafe shared = new Unsafe(1); long[] u = run(t -> shared);
            Locked lk = new Locked(1); long[] l = run(t -> lk);
            Cas cas = new Cas(1); long[] c = run(t -> cas);
            Locked[] own = new Locked[THREADS]; for (int t = 0; t < THREADS; t++) own[t] = new Locked(t);
            long[] o = run(t -> own[t]);
            if (round == 0) continue;
            int ownWaits = 0; for (Locked x : own) ownWaits += x.waits;
            show("one generator, no lock", u, shared.waits);
            show("one generator, synchronized", l, lk.waits);
            show("one generator, lock-free CAS (waits = spins)", c, (int) Math.min(Integer.MAX_VALUE, cas.waits.sum()));
            show("8 generators, one per thread (workers 0-7)", o, ownWaits);
        }
        System.out.printf("ceiling for one generator: %,d ids/s, so %,d ids need at least %d ms%n", 4096 * 1000, THREADS * PER, THREADS * PER / 4096);
    }
    static void show(String name, long[] r, int waits) {
        System.out.printf("  %-44s %5d ms  %,11.0f ids/s  duplicates %,7d  out of order within a thread %,d  full-ms waits %,d%n", name, r[0], THREADS * (double) PER / Math.max(1, r[0]) * 1000, r[1], r[2], waits);
    }
}
```

Real output (JDK 21):

```text
8 threads x 200,000 ids = 1,600,000 ids; 12 sequence bits = 4,096 ids per ms per generator
  one generator, no lock                          81 ms   19,753,086 ids/s  duplicates 1,287,317  out of order within a thread 49,376  full-ms waits 248
  one generator, synchronized                    398 ms    4,020,101 ids/s  duplicates       0  out of order within a thread 0  full-ms waits 357
  one generator, lock-free CAS (waits = spins)   466 ms    3,433,476 ids/s  duplicates       0  out of order within a thread 0  full-ms waits 215,983
  8 generators, one per thread (workers 0-7)      62 ms   25,806,452 ids/s  duplicates       0  out of order within a thread 0  full-ms waits 381
ceiling for one generator: 4,096,000 ids/s, so 1,600,000 ids need at least 390 ms
```

Ranges over 7 runs:

| Design | Time for 1,600,000 ids | Duplicates | Out of order within a thread |
|---|---|---|---|
| one generator, no lock | 81–122 ms | 1,136,362–1,287,317 | 47,204–126,605 |
| one generator, `synchronized` | 395–416 ms | 0 | 0 |
| one generator, lock-free CAS | 412–488 ms | 0 | 0 |
| 8 generators, one per thread | 56–65 ms | 0 | 0 |

- **No lock:** two threads read the same `last` and `seq`, both add 1, both return the same id. In every run more than 1.1 million of the 1.6 million ids repeated an id that had already been handed out. "Fast" here means "wrong".
- **The ceiling:** 4,096 ids per ms per generator means at least 390 ms for 1.6 million ids. The synchronized version hit it; a lock-free CAS loop on one `AtomicLong` couldn't beat it either and burned CPU spinning while the millisecond was full (76,511–1,263,208 retries a run).
- **Scale out, not in:** 8 generators with worker ids 0–7 shared nothing and finished in about 60 ms. That's the Snowflake idea in miniature: give each thread, process or machine its own worker id. If one process needs more than 4,096 ids per ms, give it several worker ids or more sequence bits (and fewer worker bits).

## 11. Extensibility: likely follow-ups
> **In one line:** what the interviewer asks next, and what changes.
>
> **Picture:** the add-on modules for the ticket machine.

| Follow-up | Change |
|---|---|
| "How are worker ids assigned?" | a config value per pod (StatefulSet ordinal), or a lease from ZooKeeper/etcd/a database row with expiry, renewed while alive; never reuse an id while its old owner might still run (as I know it) |
| "More workers, fewer ids per ms" | change the `Layout`: e.g. 41/13/9 gives 8,192 workers and 512 ids per ms |
| "Ids must not reveal volume" | sequence starting at a random value per ms, or encrypt the id for public use; Snowflake ids leak creation time and rough rate |
| "We need a string id" | Base62 or Crockford Base32 of the `long`: 11 or 13 characters, still sortable if fixed width |
| "Clock steps back by minutes" | refuse and alert; or keep a logical clock: use `max(now, last)` and keep counting, accepting ids that run ahead of real time |
| "Multiple datacenters" | split the worker bits: 5 for the datacenter, 5 for the machine (the original Twitter layout, as I know it) |
| "UUIDs instead?" | UUIDv7 has a time prefix too, 128 bits, no worker ids needed; costs twice the space |

## 12. Common mistakes
> **In one line:** each of these produced a duplicate or a wrong id in some run or test.
>
> **Picture:** the incident board.

1. **No synchronization:** 1,136,362–1,287,317 duplicates here.
2. **Ignoring the clock going back:** the `NoBackwardsCheck` mutant reused old milliseconds with seq 0; 892 of 2,000 random scripts differed.
3. **Refusing every step back,** even 1 ms: the `AlwaysRefuseBack` mutant failed requests for tiny NTP corrections.
4. **Wrapping the sequence without waiting:** `OverflowNoWait` returned the first id of the millisecond again.
5. **Not resetting the sequence in a new millisecond:** ids stay unique but the layout is wrong and capacity drops (`SeqNotReset`).
6. **Shifting the worker id by the wrong amount:** `WorkerShiftWrong` overlapped the worker and sequence bits.
7. **Forgetting the epoch:** `EpochIgnored` used up the time bits from 1970 and produced different ids.
8. **No exhaustion check:** ids wrap around to small values after the time bits run out (`NoExhaustCheck`).
9. **Not validating the worker id:** worker 1024 in 10 bits spills into the time bits (`WorkerUnchecked`).
10. **`1 << 41` instead of `1L << 41`:** an `int` shift wraps around (`1 << 41` is `1 << 9` = 512).
11. **Two processes with the same worker id** (a copied config, a pod restarted while the old one still runs): duplicates that no code inside one generator can detect.

## 13. Every-corner checklist
> **In one line:** go through this before you say "done".
>
> **Picture:** the pre-flight card.

- [ ] Bit layout adds up to 63 (top bit 0); epoch chosen; lifetime calculated (69.7 years for 41 bits).
- [ ] Same millisecond: sequence + 1; new millisecond: 0.
- [ ] Full millisecond: wait for the next one.
- [ ] Clock back: wait if small, refuse if big; limit configurable; metric and alert on refusals.
- [ ] Before the epoch and exhaustion refused.
- [ ] Worker id validated and unique across the fleet (lease or config).
- [ ] `nextId()` is atomic; state committed only after checks.
- [ ] `decode()` uses `>>>` and masks; round-trip tested.
- [ ] Throughput need checked against 4,096 per ms per worker.
- [ ] Clock injected for tests.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **What's in a Snowflake id?** 1 unused sign bit, 41 bits of milliseconds since a custom epoch, 10 bits of worker id, 12 bits of sequence.
2. **Why time first?** Ids sort by creation time, and database indexes get mostly appends.
3. **How many ids per second?** 4,096 per ms per worker = about 4.1 million per second per worker; 1,024 workers.
4. **What if 4,096 ids are taken in one ms?** Wait (spin or sleep) until the next millisecond, then sequence 0.
5. **What if the clock goes backwards?** Small steps: wait until the clock passes the last used millisecond. Large steps: refuse and alert, rather than risk duplicates or hang.
6. **How do you assign worker ids?** From configuration (pod ordinal) or a lease in a coordination service; the lease must expire before the id is reused.
7. **Is it unique without coordination?** Yes, as long as worker ids are unique and each generator's clock doesn't go back unnoticed; there's no per-id network call.
8. **Are ids globally sorted?** Only roughly: across machines, by clock skew (k-sorted); within one generator, strictly.
9. **How long does it last?** 2^41 ms ≈ 69.7 years from the epoch.
10. **Thread safety?** `nextId()` must be atomic: `synchronized` or a CAS on packed (ms, seq) state. Better scaling: one generator (worker id) per thread or process.
11. **Snowflake vs UUID vs database sequence?** Snowflake: 64-bit, sorted, no coordination per id, needs worker ids. UUIDv4: 128-bit, random, no ordering. UUIDv7: 128-bit with time prefix. Database sequence: simple, but a central bottleneck and a network call (or cached ranges).
12. **What does an id reveal?** Creation time to the millisecond and roughly how many ids that worker made in that millisecond.

## 15. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **A unique-key violation on order ids, twice in a year.** Two processes with the same worker id (a restarted pod while the old one lived), or a clock that stepped back without being detected. Check worker id assignment and clock-step metrics.
2. **Order creation latency spikes by exactly 1 ms under load.** Full milliseconds: one generator is at 4,096 per ms; add worker ids per process or more sequence bits.
3. **After a VM migration, all requests fail with "clock moved back 600 ms".** The limit is doing its job; the host clock jumped. Decide: wait (600 ms latency), fail over to another instance, or switch to a logical clock temporarily.
4. **Ids from new services sort before ids from 2019.** A different epoch per service; one epoch per id space.
5. **Customers infer daily order volume from order ids.** Ids reveal time and sequence; expose an opaque public id instead.
6. **Ids became negative.** The layout uses all 64 bits or the time bits overflowed (no exhaustion check), or someone shifted with `int`.
7. **One generator serves 10 threads and CPU is high while waiting.** A CAS spin loop during full milliseconds; use a lock with a short sleep, or per-thread generators.
8. **A test that "checks uniqueness" with 2 threads passes, yet production has duplicates.** Races show up only sometimes; test with many threads and many ids, and count duplicates as `SnowflakeRace` does.

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the note on the monitor.

- id = (ms − epoch) << 22 | worker << 12 | seq; top bit 0; 69.7 years, 1,024 workers, 4,096 per ms.
- Same ms: seq + 1; full: wait; new ms: seq 0.
- Clock back: small → wait; big → refuse and alert.
- Check: before epoch, exhausted, worker range. Commit after checks.
- Atomic `nextId()`; scale with more worker ids, not a faster lock.
- Worker ids unique across the fleet (config or lease).
