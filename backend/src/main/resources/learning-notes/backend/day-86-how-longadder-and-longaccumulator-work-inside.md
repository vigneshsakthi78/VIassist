# Backend Day 86: How LongAdder and LongAccumulator Work Inside (`Striped64`: one `base` field that every thread updates with a compare-and-set until two threads collide, then an array of cells, one per thread's hash, that grows by doubling up to the CPU count; `sum()` adds them up without locking; my model of base and cells agreed with the real classes after every one of 40,465 calls, with the contended path forced by reflection; and at 8 threads a `LongAdder` increment cost 0.83–1.15 ns of wall time against 14.97–16.18 ns for an `AtomicLong`)

**Goal:**
- Know what `LongAdder`, `LongAccumulator`, `DoubleAdder` and `DoubleAccumulator` are: subclasses of the package-private `Striped64`, which holds `volatile long base`, `volatile Cell[] cells` and a spin lock `cellsBusy`.
- Know the life of the cells: none while compare-and-sets on `base` succeed; an array of 2 after the first failure; one more cell each time a thread's slot is empty; doubling when threads keep colliding, up to the smallest power of two ≥ the CPU count; never shrunk, not even by `reset()`.
- Know how a thread picks its cell: its **probe**, a per-thread hash kept in `Thread` and set on first need, masked by the array length, and changed after a collision.
- Know what `sum()` and `get()` promise (an exact value only when nobody is updating) and what a `LongAccumulator` function must be (associative, commutative, and with a cell starting at the raw update), from outputs rather than from memory.
- Time `LongAdder` against `AtomicLong` and `synchronized` as threads are added, and see false sharing, the cache-line effect the cells are padded against.
- Ready for: "Why is `LongAdder` faster than `AtomicLong`?", "When should you not use it?", "Is `sum()` atomic?", "What does `@Contended` do?", "Why must the accumulator function be commutative?", "What is false sharing?".

**Run:** `java --add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED AdderLab.java` on JDK 21 (under 1 s). The flag lets the program read `base`, `cells` and each cell's `value`, and call `Striped64.longAccumulate` and `doubleAccumulate`, the methods a failed compare-and-set leads to; without it, the program prints what it needs and stops. The timed part: `javac AdderLab.java AdderTimed.java && java AdderTimed` (about 6 s; no flags; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `AdderLab` printed the same output on 6 runs (md5 `8e6e2b3d`), and on 2 more while 8 busy loops of mine kept every CPU occupied; the pasted output is a 9th.
- **How a program with threads gives the same output every time:** the thread experiments print only facts that hold whatever the timing: exact sums, "cells appeared within 200 trials", "a power of two, at most 8", "never went down". The rest of the program runs on one thread.
- **Forcing contention on one thread:** I can't make two threads collide on cue, so the program calls `longAccumulate(x, fn, true, probe)` by reflection, which is what `add` and `accumulate` call after a failed compare-and-set on `base`. The step-by-step part (section 2) runs on a fresh thread so that its probe starts at 0.
- **The model check (section 1):**
  - **1,000 random runs,** 250 each on a `LongAdder`, a `LongAccumulator(Long::max, Long.MIN_VALUE)`, a `LongAccumulator((a, x) -> a + 2 * x, 0)` and a `DoubleAdder`, with 1 to 80 calls each: updates (`add`, `accumulate`), forced contended updates, `sum`/`get`, `reset`, `sumThenReset`/`getThenReset` and `intValue`. Values include small numbers, random `long`s, `Long.MAX_VALUE`, `Long.MIN_VALUE`, ±2^62 and values just above `Integer.MAX_VALUE`, so sums wrap.
  - **The model** is mine: a `base` and an array of nullable cells, with rules written from my reading of the classes. It is checked after every call for the return value, `base`, and the whole cells array (length, which slots exist, and their values), read by reflection.
  - **Six broken rule sets** ran beside it on the same calls.
- `AdderTimed` times each case twice untimed, then 5 times, and prints the median. Its times are ranges over 7 runs (6 before the build plus the one pasted). Every run checks that no increment was lost.
- The JDK on this box has no `src.zip` (the link is broken), so I didn't read the source this time: field names, method signatures and the `@Contended` annotation on `Cell` were read from the running JDK by a probe, and what I say about the code beyond what the outputs show is as I know it.
- **Things I changed after a run:**
  - **The first model check gave 810 runs to one class and 0 to two others:** I picked the class with `new Random(seed).nextInt(4)` for seeds 1 to 1,000, and the first value of `java.util.Random` from consecutive seeds is far from random. The class is now `seed % 4`.
  - **The step-by-step part first ran on `main`,** whose probe the model check had already set, so it couldn't show a probe of 0. It now runs on a new thread.
  - **The first timed version** sent all three counter kinds through one interface call inside one loop, so the JIT saw three classes at one call site; `synchronized` measured 20 ns alone instead of about 5 ns. Each kind now has its own loop, as on Day 85.
- It builds on backend [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (compare-and-set and atomics), [Day 79](day-79-how-concurrenthashmap-works-inside.md) (`ConcurrentHashMap`, whose size counter uses the same cells idea), [Day 34](day-34-java-memory-model-concurrency.md) (the memory model) and [Day 85](day-85-how-abstractqueuedsynchronizer-works-inside.md) (what a lock costs).

---

## 1. Simple explanation
> **In one line:** instead of every thread fighting over one counter, each thread that has had to fight gets its own counter, and reading the total adds them all up.
>
> **Picture:** a toll plaza. With little traffic, one booth takes every car. When cars start queuing, the operator opens a second booth, then more, up to one per lane; each driver keeps using the booth their lane leads to. At the end of the day the manager adds up every booth's till; while cars are still passing, the total is only roughly right.

- **One number first:** `base` is a `volatile long`, updated with a compare-and-set. With one thread, or threads that never collide, that is all a `LongAdder` is.
- **Cells after a collision:** when a compare-and-set on `base` fails (another thread changed it in between), the thread goes to the cells: an array of small objects, each with its own `volatile long value`. The thread's hash picks a cell, and threads with different cells never contend.
- **The total is computed:** `sum()` reads `base` and adds every cell's value. Nothing is locked, so a sum taken during updates may miss some of them.
- **The cost:** more memory (a 128-byte padded cell per slot, as I know it), and a read that walks the array; that is why `AtomicLong` stays the better choice when you need `incrementAndGet()`'s exact value back, or when you read as often as you write.

## 2. Key definitions
> **In one line:** base, cells, cell, probe, collision, cellsBusy, NCPU, padding, false sharing, accumulator function.
>
> **Picture:** the labels on the toll plaza's plan.

- **`Striped64`:** the package-private base class of the four adders and accumulators (Doug Lea, JDK 8, as I know it).
- **`base`:** the value used until there is contention, and still part of every sum afterwards.
- **`cells`:** `null`, or an array whose length is a power of two; a slot is `null` until a thread needs it.
- **`Cell`:** an object with one `volatile long value`, annotated `@jdk.internal.vm.annotation.Contended` (read from the running JDK), so the JVM pads it to keep each cell on its own cache lines.
- **Probe:** a per-thread hash (a field of `Thread`, set through `ThreadLocalRandom`, 0 until first needed); a thread's slot is `probe & (cells.length − 1)`. After a collision on a cell, the thread moves its probe to another value (`advanceProbe`).
- **`cellsBusy`:** a spin lock (0 or 1, taken with compare-and-set) held only while creating the array, adding a cell or doubling the array.
- **`NCPU`:** `Runtime.availableProcessors()` when the class loads (8 here); the array stops doubling once its length reaches it.
- **False sharing:** two threads writing different variables on the same cache line (64 bytes on x86) slow each other down, because the line must move between their cores on every write.
- **Accumulator function:** the `LongBinaryOperator` of a `LongAccumulator`, called as `f(current, update)`; `get()` folds `base` and each cell with it.

## 3. The program: a model of base and cells, checked after every call
> **In one line:** check my rules for base and cells against the real classes over 1,000 random runs, then force the cells into being step by step, break a non-commutative accumulator, and let real threads collide.
>
> **Picture:** an inspector with a key to every booth's till, who can also wave a car into the second lane on purpose.

```java
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

public class AdderLab {                                                         // run with --add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED
    static Field CELLS, BASE, VALUE; static Method LONG_ACC, DOUBLE_ACC, PROBE; static int NCPU;
    static void open() throws Exception {
        Class<?> s = Class.forName("java.util.concurrent.atomic.Striped64");
        CELLS = s.getDeclaredField("cells"); BASE = s.getDeclaredField("base"); VALUE = Class.forName("java.util.concurrent.atomic.Striped64$Cell").getDeclaredField("value");
        LONG_ACC = s.getDeclaredMethod("longAccumulate", long.class, LongBinaryOperator.class, boolean.class, int.class);
        DOUBLE_ACC = s.getDeclaredMethod("doubleAccumulate", double.class, DoubleBinaryOperator.class, boolean.class, int.class);
        PROBE = s.getDeclaredMethod("getProbe"); Field n = s.getDeclaredField("NCPU");
        for (AccessibleObject o : new AccessibleObject[] { CELLS, BASE, VALUE, LONG_ACC, DOUBLE_ACC, PROBE, n }) o.setAccessible(true);
        NCPU = n.getInt(null);
    }
    static int probe() { try { return (int) PROBE.invoke(null); } catch (Exception e) { throw new RuntimeException(e); } }
    static long base(Object o) { try { return BASE.getLong(o); } catch (Exception e) { throw new RuntimeException(e); } }
    static Long[] cells(Object o) {                                              // null when there is no array; a null slot is a cell not yet made
        try { Object[] cs = (Object[]) CELLS.get(o); if (cs == null) return null; Long[] v = new Long[cs.length]; for (int i = 0; i < cs.length; i++) v[i] = cs[i] == null ? null : VALUE.getLong(cs[i]); return v; }
        catch (Exception e) { throw new RuntimeException(e); }
    }
    static void forceLong(Object o, long x, LongBinaryOperator fn) { try { LONG_ACC.invoke(o, x, fn, true, probe()); } catch (Exception e) { throw new RuntimeException(e); } }      // the path a failed CAS on base takes
    static void forceDouble(Object o, double x) { try { DOUBLE_ACC.invoke(o, x, null, true, probe()); } catch (Exception e) { throw new RuntimeException(e); } }

    // ---------- my model of base and cells, on one thread ----------
    static final class Model {
        final LongBinaryOperator fn; final long identity; final boolean dbl; long base; Long[] cells; String rule = "";   // fn == null means plain addition; dbl stores double bits
        Model(LongBinaryOperator fn, long identity, boolean dbl) { this.fn = fn; this.identity = identity; this.dbl = dbl; base = identity; }
        boolean broken(String r) { return rule.equals(r); }
        long f(long a, long x) { if (dbl) return Double.doubleToRawLongBits(Double.longBitsToDouble(a) + Double.longBitsToDouble(x)); return fn == null ? a + x : fn.applyAsLong(a, x); }
        int slot(int probe) { return probe & (cells.length - 1); }
        void update(long x, int probe) {                                        // add / accumulate: base while there are no cells, else this thread's cell
            if (cells == null || broken("the contended path adds to base when cells exist")) { base = f(base, x); return; }
            int j = slot(probe); cells[j] = cells[j] == null ? start(x) : f(cells[j], x);
        }
        long start(long x) { return broken("a new cell starts at fn(identity, x)") ? f(identity, x) : x; }   // a new cell holds the raw x
        void forced(long x, int probe) {                                        // the contended path: make the array of 2 (or the missing cell), else update the cell
            if (cells == null) { if (broken("the contended path adds to base when cells exist")) { cells = new Long[2]; cells[probe & 1] = start(x); return; } cells = new Long[2]; cells[probe & 1] = start(x); return; }
            update(x, probe);
        }
        long value() {                                                          // sum() or get(): base, then each cell in index order
            if (broken("sum reads only base")) return base;
            if (broken("get folds the cells first, then base")) { Long r = null; if (cells != null) for (Long c : cells) if (c != null) r = r == null ? c : f(r, c); return r == null ? base : f(r, base); }
            long r = base; if (cells != null) for (Long c : cells) if (c != null) r = f(r, c); return r;
        }
        void reset() { base = identity; if (broken("reset drops the cells array")) { cells = null; return; } if (cells != null) for (int i = 0; i < cells.length; i++) if (cells[i] != null) cells[i] = identity; }
        long valueThenReset() { long v = value(); reset(); return v; }
        int intValue() { long v = value(); return broken("intValue saturates") ? (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, v)) : (int) v; }
    }
    static final String[] BROKEN = { "sum reads only base", "reset drops the cells array", "a new cell starts at fn(identity, x)", "get folds the cells first, then base",
        "the contended path adds to base when cells exist", "intValue saturates" };

    static String kindName(int k) { return new String[] { "LongAdder", "LongAccumulator(max)", "LongAccumulator((a, x) -> a + 2x)", "DoubleAdder" }[k]; }
    static long rndLong(Random r) { switch (r.nextInt(6)) { case 0: return r.nextInt(11) - 5; case 1: return r.nextLong(); case 2: return r.nextBoolean() ? Long.MAX_VALUE : Long.MIN_VALUE; case 3: return (r.nextBoolean() ? 1 : -1) * (1L << 62); case 4: return r.nextInt(1 << 30); default: return Integer.MAX_VALUE + (long) r.nextInt(3); } }
    static double rndDouble(Random r) { switch (r.nextInt(4)) { case 0: return 0.1; case 1: return r.nextBoolean() ? 1e16 : -1e16; case 2: return r.nextInt(7) - 3; default: return r.nextDouble() * 1e6; } }
    static String same(String what, long got, long want) { return got == want ? null : what + " " + got + ", model " + want; }
    static String cellsOf(Long[] c) { return c == null ? "null" : Arrays.toString(c); }

    // one random run on a fresh object; the real class is read by reflection after every call and compared with every model
    static String[] run(long seed, long[] stats) {
        Random r = new Random(seed); int kind = (int) (seed % 4); int calls = 1 + r.nextInt(80);
        Object real; LongBinaryOperator fn = null; long id = 0;
        if (kind == 1) { fn = Long::max; id = Long.MIN_VALUE; } else if (kind == 2) { LongBinaryOperator g = (p, x) -> p + 2 * x; fn = g; }
        real = kind == 0 ? new LongAdder() : kind == 3 ? new DoubleAdder() : new LongAccumulator(fn, id);
        Model[] ms = new Model[BROKEN.length + 1]; for (int i = 0; i < ms.length; i++) { ms[i] = new Model(kind == 0 || kind == 3 ? null : fn, id, kind == 3); ms[i].rule = i == 0 ? "" : BROKEN[i - 1]; }
        String[] fail = new String[ms.length];
        for (int c = 0; c < calls; c++) {
            stats[0]++; int op = r.nextInt(10); long x = kind == 3 ? Double.doubleToRawLongBits(rndDouble(r)) : rndLong(r); long ret = 0; boolean hasRet = false; String name;
            if (op < 4) { name = "update"; if (kind == 0) ((LongAdder) real).add(x); else if (kind == 3) ((DoubleAdder) real).add(Double.longBitsToDouble(x)); else ((LongAccumulator) real).accumulate(x); }
            else if (op < 6) { name = "forced"; stats[1]++; if (kind == 3) forceDouble(real, Double.longBitsToDouble(x)); else forceLong(real, x, kind == 0 ? null : fn); }
            else if (op == 6) { name = "value"; hasRet = true; ret = kind == 0 ? ((LongAdder) real).sum() : kind == 3 ? Double.doubleToRawLongBits(((DoubleAdder) real).sum()) : ((LongAccumulator) real).get(); }
            else if (op == 7) { name = "reset"; stats[2]++; if (kind == 0) ((LongAdder) real).reset(); else if (kind == 3) ((DoubleAdder) real).reset(); else ((LongAccumulator) real).reset(); }
            else if (op == 8) { name = "valueThenReset"; hasRet = true; stats[2]++; ret = kind == 0 ? ((LongAdder) real).sumThenReset() : kind == 3 ? Double.doubleToRawLongBits(((DoubleAdder) real).sumThenReset()) : ((LongAccumulator) real).getThenReset(); }
            else { name = "intValue"; hasRet = true; ret = kind == 0 ? ((LongAdder) real).intValue() : kind == 3 ? ((DoubleAdder) real).intValue() : ((LongAccumulator) real).intValue(); }
            int p = probe(); long rb = base(real); Long[] rc = cells(real);
            for (int i = 0; i < ms.length; i++) {
                if (fail[i] != null) continue; Model m = ms[i]; long want = 0;
                switch (name) {
                    case "update" -> m.update(x, p); case "forced" -> m.forced(x, p); case "value" -> want = m.value(); case "reset" -> m.reset();
                    case "valueThenReset" -> want = m.valueThenReset();
                    default -> want = kind == 3 ? (int) Double.longBitsToDouble(m.value()) : m.intValue();
                }
                String e = hasRet ? same(name + " returned", ret, want) : null;
                if (e == null) e = same("base", rb, m.base);
                if (e == null && !Arrays.equals(rc, m.cells)) e = "cells " + cellsOf(rc) + ", model " + cellsOf(m.cells);
                if (e != null) fail[i] = kindName(kind) + ", call " + (c + 1) + " (" + name + "): " + e;
            }
        }
        return fail;
    }

    static String hammer(LongAdder a, int threads, int each) throws Exception {
        CyclicBarrier go = new CyclicBarrier(threads); Thread[] ts = new Thread[threads];
        for (int t = 0; t < threads; t++) { ts[t] = new Thread(() -> { try { go.await(); } catch (Exception e) { throw new RuntimeException(e); } for (int i = 0; i < each; i++) a.increment(); }); ts[t].start(); }
        for (Thread t : ts) t.join(); return null;
    }
    static void steps() throws Exception {
        LongAdder la = new LongAdder(); int p0 = probe(); la.add(7);
        System.out.println("  new LongAdder, add(7): base " + base(la) + ", cells " + cellsOf(cells(la)) + "; this thread's probe is " + (p0 == 0 ? "0 (not yet set)" : "already set"));
        forceLong(la, 5, null); int p1 = probe();
        System.out.println("  contended add(5): base " + base(la) + ", cells " + cellsOf(cells(la)) + " (slot probe & 1 = " + (p1 & 1) + "), sum " + la.sum() + "; probe now " + (p1 != 0 ? "set (non-zero)" : "still 0"));
        la.add(3); System.out.println("  add(3) now goes to the same cell: base " + base(la) + ", cells " + cellsOf(cells(la)) + ", sum " + la.sum());
        la.reset(); System.out.println("  reset(): base " + base(la) + ", cells " + cellsOf(cells(la)) + " (the array stays)");
        la.add(4); System.out.println("  add(4), sumThenReset() returns " + la.sumThenReset() + "; then base " + base(la) + ", cells " + cellsOf(cells(la)));
        long sum1 = 0; LongAdder one = new LongAdder(); for (int i = 0; i < 1_000_000; i++) one.increment(); sum1 = one.sum();
        System.out.println("  1,000,000 increments on one thread: sum " + sum1 + ", cells " + cellsOf(cells(one)) + " (a CAS on base never fails without another thread)");
        int[] probes = new int[2]; Thread t = new Thread(() -> { probes[0] = probe(); forceLong(new LongAdder(), 1, null); probes[1] = probe(); }); t.start(); t.join();
        System.out.println("  another new thread's probe: " + (probes[0] == 0 ? "0" : "non-zero") + " at start, " + (probes[1] != 0 ? "non-zero" : "0") + " after its first contended call; " + (probes[1] != p1 ? "different from this thread's" : "the same as this thread's"));

    }
    public static void main(String[] args) throws Exception {
        try { open(); } catch (Exception e) { System.out.println("needs --add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED: " + e); return; }
        System.out.println("JDK " + System.getProperty("java.version") + ", " + System.getProperty("os.arch") + ", Striped64.NCPU = " + NCPU);

        System.out.println("1. one thread: my model of base and cells against the real classes, 1,000 random runs (the contended path forced through Striped64.longAccumulate / doubleAccumulate):");
        long[] st = new long[3]; int[] bad = new int[BROKEN.length + 1]; String[] first = new String[BROKEN.length + 1]; int[] kinds = new int[4];
        for (long seed = 1; seed <= 1_000; seed++) { kinds[(int) (seed % 4)]++; String[] f = run(seed, st); for (int i = 0; i < f.length; i++) if (f[i] != null) { bad[i]++; if (first[i] == null) first[i] = "seed " + seed + ", " + f[i]; } }
        System.out.printf("  runs per class: LongAdder %d, LongAccumulator(max) %d, LongAccumulator((a, x) -> a + 2x) %d, DoubleAdder %d; calls %,d (forced contended %,d, resets %,d)%n", kinds[0], kinds[1], kinds[2], kinds[3], st[0], st[1], st[2]);
        System.out.println("  my model: failed " + bad[0] + " of 1,000 runs" + (first[0] == null ? "" : "; first: " + first[0]));
        System.out.println("  broken rule sets run beside it on the same calls:");
        for (int i = 1; i <= BROKEN.length; i++) System.out.printf("    %-50s fails %3d of 1,000; first: %s%n", BROKEN[i - 1], bad[i], first[i] == null ? "-" : first[i]);

        System.out.println("2. the cells, step by step, on a new thread (its probe starts at 0):");
        Thread steps = new Thread(() -> { try { steps(); } catch (Exception e) { throw new RuntimeException(e); } }); steps.start(); steps.join();

        System.out.println("3. a function that is not commutative and associative breaks LongAccumulator once cells exist:");
        LongBinaryOperator twice = (p, x) -> p + 2 * x; LongAccumulator seq = new LongAccumulator(twice, 0); seq.accumulate(5); seq.accumulate(5);
        LongAccumulator con = new LongAccumulator(twice, 0); forceLong(con, 5, twice); long g1 = con.get(); con.accumulate(5);
        System.out.println("  (a, x) -> a + 2x from 0, accumulate(5) twice: on base " + seq.get() + "; with the first call contended: after one call get() " + g1 + ", after two " + con.get() + " (the cell started at the raw 5 and get() applied the function to it again)");
        LongAccumulator mx = new LongAccumulator(Long::max, Long.MIN_VALUE); forceLong(mx, 5, Long::max); mx.accumulate(3); mx.accumulate(9);
        System.out.println("  Long::max with the same calls (5 contended, then 3 and 9): get() " + mx.get() + ", base " + base(mx) + ", cells " + cellsOf(cells(mx)));

        System.out.println("4. threads (only facts that don't depend on timing are printed):");
        int trials = 0; LongAdder h = null; boolean sumsExact = true;
        while (trials < 200) { trials++; h = new LongAdder(); hammer(h, 8, 200_000); if (h.sum() != 1_600_000) sumsExact = false; if (cells(h) != null) break; }
        Long[] hc = cells(h); int len = hc == null ? 0 : hc.length; long inCells = 0; if (hc != null) for (Long v : hc) if (v != null) inCells += v;
        System.out.println("  8 threads x 200,000 increments: cells appeared within 200 trials: " + (hc != null) + "; every trial's sum was exactly 1,600,000: " + sumsExact);
        System.out.println("  that trial's array: length a power of two " + (len > 0 && Integer.bitCount(len) == 1) + ", at most " + Integer.highestOneBit(Math.max(1, NCPU - 1)) * 2 + " (the next power of two >= NCPU): " + (len <= Integer.highestOneBit(Math.max(1, NCPU - 1)) * 2) + "; base + cells = " + (base(h) + inCells));
        LongAdder big = new LongAdder(); int maxLen = 0; for (int k = 0; k < 20; k++) { hammer(big, 16, 100_000); Long[] bc = cells(big); if (bc != null) maxLen = Math.max(maxLen, bc.length); }
        System.out.println("  16 threads, 20 rounds on one adder: the array never grew past the next power of two >= NCPU: " + (maxLen <= Integer.highestOneBit(Math.max(1, NCPU - 1)) * 2) + "; sum " + big.sum());
        LongAdder mono = new LongAdder(); long[] seen = new long[2]; Thread reader = new Thread(() -> { long last = 0; boolean ok = true; while (mono.sum() < 800_000) { long s = mono.sum(); if (s < last) ok = false; last = s; } seen[0] = ok ? 1 : 0; });
        reader.start(); hammer(mono, 8, 100_000); reader.join();
        System.out.println("  a reader calling sum() while 8 threads only increment: every value it saw was >= the one before: " + (seen[0] == 1) + " (sum() is not a snapshot, but with only increments it can't go down)");
    }
}
```

Real output (JDK 21):

```text
JDK 21.0.13.1, amd64, Striped64.NCPU = 8
1. one thread: my model of base and cells against the real classes, 1,000 random runs (the contended path forced through Striped64.longAccumulate / doubleAccumulate):
  runs per class: LongAdder 250, LongAccumulator(max) 250, LongAccumulator((a, x) -> a + 2x) 250, DoubleAdder 250; calls 40,465 (forced contended 8,084, resets 8,108)
  my model: failed 0 of 1,000 runs
  broken rule sets run beside it on the same calls:
    sum reads only base                                fails 892 of 1,000; first: seed 1, LongAccumulator(max), call 3 (valueThenReset): valueThenReset returned 9223372036854775807, model -9223372036854775808
    reset drops the cells array                        fails 886 of 1,000; first: seed 1, LongAccumulator(max), call 3 (valueThenReset): cells [null, -9223372036854775808], model null
    a new cell starts at fn(identity, x)               fails 233 of 1,000; first: seed 2, LongAccumulator((a, x) -> a + 2x), call 5 (forced): cells [null, 9223372036854775807], model [null, -2]
    get folds the cells first, then base               fails 227 of 1,000; first: seed 2, LongAccumulator((a, x) -> a + 2x), call 6 (intValue): intValue returned -2, model -1
    the contended path adds to base when cells exist   fails 932 of 1,000; first: seed 1, LongAccumulator(max), call 4 (update): base -9223372036854775808, model 2943695534161593524
    intValue saturates                                 fails 598 of 1,000; first: seed 1, LongAccumulator(max), call 12 (intValue): intValue returned -1, model 2147483647
2. the cells, step by step, on a new thread (its probe starts at 0):
  new LongAdder, add(7): base 7, cells null; this thread's probe is 0 (not yet set)
  contended add(5): base 7, cells [5, null] (slot probe & 1 = 0), sum 12; probe now set (non-zero)
  add(3) now goes to the same cell: base 7, cells [8, null], sum 15
  reset(): base 0, cells [0, null] (the array stays)
  add(4), sumThenReset() returns 4; then base 0, cells [0, null]
  1,000,000 increments on one thread: sum 1000000, cells null (a CAS on base never fails without another thread)
  another new thread's probe: 0 at start, non-zero after its first contended call; different from this thread's
3. a function that is not commutative and associative breaks LongAccumulator once cells exist:
  (a, x) -> a + 2x from 0, accumulate(5) twice: on base 20; with the first call contended: after one call get() 10, after two 30 (the cell started at the raw 5 and get() applied the function to it again)
  Long::max with the same calls (5 contended, then 3 and 9): get() 9, base -9223372036854775808, cells [null, 9]
4. threads (only facts that don't depend on timing are printed):
  8 threads x 200,000 increments: cells appeared within 200 trials: true; every trial's sum was exactly 1,600,000: true
  that trial's array: length a power of two true, at most 8 (the next power of two >= NCPU): true; base + cells = 1600000
  16 threads, 20 rounds on one adder: the array never grew past the next power of two >= NCPU: true; sum 32000000
  a reader calling sum() while 8 threads only increment: every value it saw was >= the one before: true (sum() is not a snapshot, but with only increments it can't go down)
```

What it shows:
- **My model holds (1):** 0 of 1,000 runs disagreed over 40,465 calls (8,084 of them forced contended updates), each checked for the return value, `base` and the whole cells array. The six broken rule sets disagreed in 227 to 932 runs:

  | Broken rule set | Runs that disagreed (of 1,000) | The real rule |
  |---|---|---|
  | `sum` reads only `base` | 892 | `sum()` and `get()` read `base` and then every cell |
  | `reset` drops the cells array | 886 | `reset()` sets `base` and every existing cell back to 0 (or the identity) and keeps the array |
  | a new cell starts at `fn(identity, x)` | 233 | a new cell holds the raw update x; only the a + 2x accumulator can tell the difference, so only its 250 runs could fail |
  | `get` folds the cells first, then `base` | 227 | `get()` starts from `base` and applies the function to each cell in index order; for `max` and `+` the order doesn't matter |
  | the contended path adds to `base` when cells exist | 932 | once the array exists, every update goes to the thread's cell, never to `base` |
  | `intValue` saturates | 598 | `intValue()` is `(int) sum()`: it keeps the low 32 bits, so 2^31 becomes −2,147,483,648 |

- **The cells step by step (2):** a new thread's `add(7)` went to `base` and left `cells` null. A forced contended `add(5)` set the thread's probe and made an array of 2 with only the thread's slot filled: `[5, null]`, sum 12. The next `add(3)` went into the same cell (`[8, null]`): once cells exist, every update skips `base`. `reset()` zeroed the cell and kept the array, and `sumThenReset()` returned 4. One thread doing 1,000,000 increments never made cells: on x86, a compare-and-set on `base` fails only if another thread wrote it.
- **Probes are per thread:** another new thread started with probe 0 and had a different non-zero probe after its first contended call, so the two threads land in different slots of a 2-cell array or not, depending on their hashes.
- **A bad accumulator function (3):** `(a, x) -> a + 2x` from 0, given 5 twice, gave 20 on `base` alone. With the first call contended, `get()` gave 10 after one call and 30 after two: the cell started at the raw 5, the second call made it 5 + 2 × 5 = 15, and `get()` applied the function once more, 0 + 2 × 15. The same calls on `Long::max` gave 9 either way. The Javadoc's rule, as I know it, is that the function must be side-effect-free and that the order of updates must not matter; this one breaks it, and the answer depends on contention nobody can see.
- **Real threads (4):** 8 threads doing 200,000 increments each made cells in the first 200 trials, and every trial's sum was exactly 1,600,000. The array's length was a power of two and at most 8, and 16 threads hammering one adder for 20 rounds never grew it past 8: the array stops at the smallest power of two ≥ `NCPU`, even with more threads than CPUs. A reader calling `sum()` during the increments never saw the total go down.

## 4. What a counter costs, timed
> **In one line:** alone, `AtomicLong` and `synchronized` are 1.7–1.8 times as fast as `LongAdder`; with 8 threads, `LongAdder` is 14–18 times faster than `AtomicLong` and 58–80 times faster than `synchronized`.
>
> **Picture:** one booth is quickest when the road is empty; at rush hour, eight booths win easily.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

public class AdderTimed {                                                       // counters under contention; times change on every run
    interface Setup { Runnable worker(int id, int n); long get(); }             // each kind writes its own loop, so no call site sees two kinds
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    static double nsPerOp(Supplier<Setup> make, int threads, int each) throws Exception {
        double[] t = new double[5];
        for (int rep = -2; rep < 5; rep++) {
            Setup c = make.get(); CyclicBarrier go = new CyclicBarrier(threads + 1); Thread[] ts = new Thread[threads];
            for (int k = 0; k < threads; k++) { Runnable w = c.worker(k, each); ts[k] = new Thread(() -> { try { go.await(); } catch (Exception e) { throw new RuntimeException(e); } w.run(); }); ts[k].start(); }
            go.await(); long s = System.nanoTime(); for (Thread x : ts) x.join(); long e = System.nanoTime();
            if (c.get() != (long) threads * each) throw new AssertionError("lost increments: " + c.get());
            if (rep >= 0) t[rep] = (e - s) / (double) ((long) threads * each);
        }
        return median(t);
    }
    static Setup atomic() { AtomicLong x = new AtomicLong(); return new Setup() { public Runnable worker(int id, int n) { return () -> { for (int i = 0; i < n; i++) x.incrementAndGet(); }; } public long get() { return x.get(); } }; }
    static Setup adder() { LongAdder x = new LongAdder(); return new Setup() { public Runnable worker(int id, int n) { return () -> { for (int i = 0; i < n; i++) x.increment(); }; } public long get() { return x.sum(); } }; }
    static final class Box { long v; synchronized void inc() { v++; } synchronized long get() { return v; } }
    static Setup sync() { Box x = new Box(); return new Setup() { public Runnable worker(int id, int n) { return () -> { for (int i = 0; i < n; i++) x.inc(); }; } public long get() { return x.get(); } }; }
    static Setup slots(int stride) { AtomicLongArray x = new AtomicLongArray(8 * stride); return new Setup() { public Runnable worker(int id, int n) { int j = id * stride; return () -> { for (int i = 0; i < n; i++) x.incrementAndGet(j); }; }
        public long get() { long s = 0; for (int i = 0; i < 8; i++) s += x.get(i * stride); return s; } }; }
    public static void main(String[] a) throws Exception {
        int each = 2_000_000;
        System.out.println("increments, ns per increment of all threads together (wall time / total increments; median of 5):");
        for (int th : new int[] { 1, 2, 4, 8 }) {
            double al = nsPerOp(AdderTimed::atomic, th, each), ad = nsPerOp(AdderTimed::adder, th, each), sy = nsPerOp(AdderTimed::sync, th, each / 8);
            System.out.printf("  %d thread%s: AtomicLong %.2f ns, LongAdder %.2f ns, synchronized %.2f ns%n", th, th == 1 ? " " : "s", al, ad, sy);
        }
        System.out.println("8 threads, each incrementing its own slot of one AtomicLongArray (no shared values, only shared cache lines):");
        double adj = nsPerOp(() -> slots(1), 8, each / 4), pad = nsPerOp(() -> slots(16), 8, each);
        System.out.printf("  slots next to each other (8 bytes apart) %.2f ns; slots 128 bytes apart %.2f ns%n", adj, pad);
        LongAdder r = new LongAdder(); for (int i = 0; i < 1_000; i++) r.add(i);
        double[] st = new double[5]; long s = 0; for (int rep = -2; rep < 5; rep++) { long t0 = System.nanoTime(); for (int i = 0; i < 1_000_000; i++) s += r.sum(); if (rep >= 0) st[rep] = (System.nanoTime() - t0) / 1e6; }
        System.out.printf("sum() of an adder with no cells, 1,000,000 calls: %.2f ns each (check %d)%n", median(st), s / 7_000_000);
    }
}
```

Real output (JDK 21):

```text
increments, ns per increment of all threads together (wall time / total increments; median of 5):
  1 thread : AtomicLong 4.98 ns, LongAdder 8.61 ns, synchronized 4.63 ns
  2 threads: AtomicLong 13.68 ns, LongAdder 4.25 ns, synchronized 10.37 ns
  4 threads: AtomicLong 14.08 ns, LongAdder 2.19 ns, synchronized 22.85 ns
  8 threads: AtomicLong 15.17 ns, LongAdder 0.87 ns, synchronized 69.51 ns
8 threads, each incrementing its own slot of one AtomicLongArray (no shared values, only shared cache lines):
  slots next to each other (8 bytes apart) 20.84 ns; slots 128 bytes apart 3.51 ns
sum() of an adder with no cells, 1,000,000 calls: 0.27 ns each (check 499500)
```

- **Over 7 runs,** ns of wall time per increment, counting all threads' increments together (so a lower number means more total throughput):

  | Threads | `AtomicLong` | `LongAdder` | `synchronized` |
  |---|---|---|---|
  | 1 | 4.59–5.34 | 8.19–9.13 | 4.63–5.10 |
  | 2 | 12.68–14.05 | 4.12–4.61 | 9.83–15.18 |
  | 4 | 13.67–15.33 | 2.08–2.36 | 22.85–27.13 |
  | 8 | 14.97–16.18 | 0.83–1.15 | 66–70 |

  | 8 threads, own slot in one `AtomicLongArray` | ns per increment |
  |---|---|
  | slots 8 bytes apart (sharing cache lines) | 20.3–24.2 |
  | slots 128 bytes apart | 3.3–4.2 |

- **Alone:** `AtomicLong.incrementAndGet` is one atomic add (`lock xadd` on x86, as I know HotSpot); `LongAdder.increment` reads `cells`, then does a compare-and-set on `base`, about twice the cost. An uncontended `synchronized` is about as cheap as `AtomicLong` here.
- **Contended:** every `AtomicLong` increment needs the one cache line that holds the value, so the threads take turns at it: from 2 threads on, the total stayed at 12 to 17 ns per increment however many threads there were. The adder's threads soon have cells of their own, and the total throughput grows with the threads: 0.83–1.15 ns per increment at 8 threads, each thread doing one about every 8 ns. `synchronized` gets slower with every thread (66–70 ns at 8).
- **False sharing is the same effect without any shared variable:** 8 threads each incrementing their own slot of a `long` array were 5–7 times slower when the slots were adjacent (20.3–24.2 ns) than when they were 128 bytes apart (3.3–4.2 ns). That is why `Cell` is `@Contended`.
- **Reading:** `sum()` of an adder without cells took 0.25–0.39 ns (one volatile read, in a loop the JIT keeps tight); with cells it also walks the array, so a counter read in a hot loop is better as an `AtomicLong`.
- **One machine's numbers:** another CPU gives other numbers, especially the contended ones (how many cores, how they share caches); the shapes are the point.

## 5. Patterns in production practice
> **In one line:** `LongAdder` for hot counters that are written far more than read; `AtomicLong` when you need the new value back or read it often; `LongAccumulator` only with associative, commutative functions.
>
> **Picture:** many booths for rush-hour traffic; one booth when you need each car's ticket number.

- **Metrics and statistics:** request counts, bytes sent, errors per endpoint; Micrometer's cumulative counters (a `DoubleAdder`, as I know it) and `ConcurrentHashMap<String, LongAdder>` frequency maps (`map.computeIfAbsent(k, x -> new LongAdder()).increment()`) are the usual shapes.
- **Not for ids or sequence numbers:** `LongAdder` has no `incrementAndGet`; two threads can't tell which of them was first. Use `AtomicLong` (or Day 66's id generators).
- **Not for "check then act" on the total:** `sum()` during updates is not a snapshot, so "if (count.sum() < limit) count.increment()" lets more than `limit` through. Use a `Semaphore` or `AtomicLong.compareAndSet`.
- **`LongAccumulator`** for running max/min (`Long::max` with `Long.MIN_VALUE`), sums, or bitwise OR of flags; never for functions where the order matters (a + 2x above, "last writer wins", averages).
- **`sumThenReset()` for per-interval rates** is not atomic either: an increment that lands between the read and the reset of a cell is lost. For exact intervals, swap in a new adder and read the old one after a grace period.
- **Memory:** an adder under contention holds up to `NCPU` padded cells (8 here, about 1 KB, as I know the padding); a million of them in a map is real memory.

## 6. Java built-ins used today, explained
> **In one line:** the four Striped64 classes, their methods, the hidden pieces the program reached by reflection, and the tools for cache lines.
>
> **Picture:** the plaza's equipment list.

- **`LongAdder`:** `add`, `increment`, `decrement`, `sum`, `reset`, `sumThenReset`, `intValue`/`longValue` (= `sum()` narrowed). Its `equals` is `Object`'s: two adders with the same sum are not equal.
- **`LongAccumulator(fn, identity)`:** `accumulate`, `get`, `reset` (back to identity), `getThenReset`. **`DoubleAdder`** and **`DoubleAccumulator`:** the same over `double`s, stored as raw long bits; their sums can change with the order of additions, which depends on which cells exist.
- **`Striped64` internals (reached by reflection, names read from the running JDK):** fields `base`, `cells`, `cellsBusy`, `NCPU`; methods `casBase`, `longAccumulate(long, LongBinaryOperator, boolean, int)`, `doubleAccumulate`, `getProbe`, `advanceProbe`, `casCellsBusy`; the class `Cell` with `volatile long value`.
- **`@jdk.internal.vm.annotation.Contended`:** asks HotSpot to pad a field or class onto its own cache lines; outside the JDK it works only with `-XX:-RestrictContended`, as I know it, so application code pads by hand (spread slots apart, as the timed program did).
- **`AtomicLongArray`:** atomic operations on elements of a `long[]`; used for the false-sharing test.
- **`CyclicBarrier`:** starts all threads at once, so the timing covers only the increments.
- **`--add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED`:** needed for `setAccessible(true)` on the private fields and package-private methods; otherwise `InaccessibleObjectException`.

## 7. Common mistakes
> **In one line:** using an adder where an exact, current value matters, and trusting a function that isn't order-free.
>
> **Picture:** the toll manager's wrong conclusions.

1. **Using `sum()` for a decision while others are updating** (a limit, a uniqueness check).
2. **Using `LongAdder` as an id generator.**
3. **A non-commutative `LongAccumulator` function:** 20 on one thread became 30 with contention, in section 3.
4. **Expecting `reset()` to free the cells:** the array stays (section 2).
5. **Expecting `intValue()` to clamp:** it keeps the low 32 bits.
6. **`sumThenReset()` for exact intervals** (updates between the read and the reset are lost).
7. **Replacing every `AtomicLong` with `LongAdder`:** alone it was about twice as slow (8.19–9.13 ns against 4.59–5.34 ns).
8. **Per-thread counters in adjacent array slots:** false sharing (20.3–24.2 ns against 3.3–4.2 ns).
9. **Timing several implementations through one call site:** my first timed program made `synchronized` look 4 times slower than it was.

## 8. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the plaza inspector's form.

- [ ] Written far more often than read, and no one needs the value an update produced: `LongAdder`; otherwise `AtomicLong`.
- [ ] Nothing decides anything from a `sum()` taken during updates.
- [ ] `LongAccumulator` functions associative, commutative and side-effect-free, with the right identity (`Long.MIN_VALUE` for max).
- [ ] Interval rates: swap adders, or accept that `sumThenReset` may lose a few.
- [ ] Per-thread slots padded to 128 bytes, or use `LongAdder`.
- [ ] Memory for many adders under contention counted (up to `NCPU` cells each).
- [ ] Benchmarks: one loop per implementation, warm-up, several threads counts, a check that no update was lost.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the plaza's FAQ.

1. **Why is `LongAdder` faster than `AtomicLong` under contention?** Threads that collide get separate cells, each on its own cache lines, so they stop fighting over one line; at 8 threads here, 0.83–1.15 ns against 14.97–16.18 ns per increment.
2. **When is `AtomicLong` better?** With one thread or little contention (4.59–5.34 against 8.19–9.13 ns), when you need the new value back (`incrementAndGet`), or when you read it as often as you write.
3. **Is `sum()` atomic?** No: it reads `base` and the cells one after another without locking; it is exact only when no update runs at the same time.
4. **When are cells created?** On the first failed compare-and-set on `base`: an array of 2, then a cell per new slot, doubling after repeated collisions up to the smallest power of two ≥ the CPU count; never shrunk.
5. **How does a thread choose its cell?** Its probe (a per-thread hash) masked by the array length; after a collision it re-hashes its probe.
6. **What does `@Contended` do?** It pads each `Cell` so that two cells never share a cache line; without it, separate cells would still slow each other down (false sharing: 20.3–24.2 against 3.3–4.2 ns).
7. **Why must the accumulator function be commutative and associative?** Updates are spread over cells and combined later in index order, and a new cell starts at the raw update; `(a, x) -> a + 2x` gave 20 without contention and 30 with it.
8. **What does `reset()` do under concurrent updates?** It writes `base` and each cell back to the identity one after another; updates in between may survive or vanish. It's meant for quiet moments.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the plaza's incident log.

1. **"Our request counter is a hot spot in the profiler with 32 threads."** An `AtomicLong` (or a `synchronized` counter) shared by all threads; switch to `LongAdder` if nobody needs the incremented value.
2. **"The rate limiter lets 5% more requests through than the limit."** It checks `adder.sum() < limit` and then increments; use a `Semaphore`, a compare-and-set loop on an `AtomicLong`, or a token bucket.
3. **"The max-latency gauge sometimes shows a value that was never measured."** The accumulator function isn't a pure max (it scales or averages); with cells it is applied more than once.
4. **"Heap grew after we added a counter per customer."** A `LongAdder` per key under contention holds up to `NCPU` padded cells; count per shard or aggregate per endpoint instead.
5. **"Per-minute counts don't add up to the daily total."** `sumThenReset()` lost increments that landed mid-reset; swap adders each minute.
6. **"Our per-thread counters in a `long[]` don't scale."** False sharing; space them 128 bytes apart, or use a `LongAdder`.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 86 practice problems](day-86-practice-problems.md): 12 Java problems on base and cells after a sequence of updates, slots from probes, collisions and doubling, `sum` and `reset`, `intValue` wrapping, accumulator functions that are and aren't order-free, a frequency map of adders, interval counts with swapping, false-sharing layouts, a striped counter of your own, and choosing between `AtomicLong` and `LongAdder`.
- **Quick revision:**
  - `Striped64` = `volatile long base` + lazily made `Cell[] cells` (power of two, up to ≥ NCPU) + `cellsBusy` spin lock.
  - No contention: compare-and-set on `base`. First failure: cells `[2]`. Then: the thread's slot = probe & (n − 1); collisions re-hash and double.
  - `sum()`/`get()` = base, then each cell in order; not a snapshot; `reset()` keeps the array.
  - New cell = raw update; functions must be associative and commutative.
  - `@Contended` cells avoid false sharing.
  - 8 threads: adder 0.83–1.15 ns vs atomic 14.97–16.18 ns; 1 thread: adder 8.19–9.13 ns vs atomic 4.59–5.34 ns.
