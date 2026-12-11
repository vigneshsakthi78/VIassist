# Backend Day 87: How CompletableFuture Works Inside (one `volatile Object result` field that holds nothing, a value, or a wrapped exception, and a lock-free stack of `Completion` objects, the dependents waiting on it; completing the future pops and runs them, newest first, on the completing thread; my model of what every future stores agreed with the real class after every one of 20,505 random steps, and six wrong rule sets each failed)

**Goal:**
- Know the two fields that make up a `CompletableFuture`: `result` (null while incomplete; the value itself; or an `AltResult` holding `null` for a null value, or the exception) and `stack` (a Treiber stack of `Completion` objects, one per dependent stage still waiting).
- Know when an exception is stored **raw** and when it is **wrapped** in a `CompletionException`: raw when you call `completeExceptionally`, `cancel` or `orTimeout` on the future itself; wrapped when it comes from a function or a source a dependent stage depends on. And know what `join`, `get`, `exceptionally` and `handle` then show.
- Know what completing does: one compare-and-set on `result` (the first completion wins, later ones return false), then `postComplete`, which pops the dependents and runs them on the completing thread, newest first; a stage added to an already-completed future runs at once, on the thread that adds it.
- Know how `thenCombine`, `allOf`, `anyOf` and `thenCompose` wait for more than one future, which exception `allOf` reports, and what `cancel` really does (a stored `CancellationException`; it interrupts nothing).
- Time a stage: built before completion, built after, and the plain function call; and an async hop through the common pool.
- Ready for: "Which thread runs my `thenApply`?", "Why does `join` throw `CompletionException` but `get` throw `ExecutionException`?", "Does `cancel(true)` interrupt the task?", "What does `allOf` return when two inputs fail?", "What happens if I complete a future twice?", "Why is my callback running on the HTTP client's thread?".

**Run:** `java --add-opens java.base/java.util.concurrent=ALL-UNNAMED CfLab.java` on JDK 21 (under 1 s). The flag lets the program read the private fields `result` and `stack`, `AltResult.ex` and `Completion.next`; without it, the program prints what it needs and stops. The timed part: `javac CfTimed.java && java CfTimed` (under 1 s; no flag needed).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `CfLab` printed the same output on 6 runs (md5 `1dce0089`), and on 2 more while 8 busy loops of mine kept every CPU occupied; the pasted output is a 9th.
- **How a program with threads gives the same output every time:** the model check (section 1) and almost all of section 2 run on one thread. The thread facts are printed as names with the worker number taken out ("ForkJoinPool.commonPool-worker-N"); the timeout facts wait for a 20 ms timer, and only say what happened, not when.
- **The model check (section 1):**
  - **1,000 random runs** (seeds 1 to 1,000) of 1 to 40 steps each. A step makes a new incomplete future, completes one (`complete` with a number or `null`, or `completeExceptionally` with an `IllegalStateException`), cancels one, or adds a dependent: `thenApply`, `exceptionally`, `handle`, `whenComplete`, `thenCompose` (returning another future of the run), `thenCombine`, `allOf` of 0 to 3 futures, or `anyOf` of 1 to 3. About one function in five throws.
  - **The model** is mine: a list of futures, each with a stored result written as `-`, `=v` or `!exception` and a list of waiting dependents, with rules written from my reading of the class. After every step the program compares every future's stored result (read from `result` by reflection), the argument each callback last saw, and how many times each callback ran; at the end it also compares `join()` on every finished future.
  - **Six broken rule sets** ran beside it on the same steps.
- `CfTimed` runs each case 8 times and averages the last 5; its numbers below are ranges over 7 runs (6 before the build plus the one pasted).
- The JDK on this box has no `src.zip`, so I didn't read the source: class and field names (`AltResult`, `UniApply`, `BiRelay`, `CoCompletion`, `AnyOf` and so on) were read from the running JDK by the program, and what I say about the code beyond what the outputs show is as I know it.
- **Things I changed after a run:**
  - **The first timed version had all its loops in `main`,** which the JIT compiles once, mid-loop (on-stack replacement); the plain function call came out at 38 ns. Each case now has its own method, and the plain call is 6.0–6.7 ns.
  - **The first step-by-step version made `anyOf` before printing `allOf`'s stacks,** so the `AnyOf` completions were already on top and the line didn't show what `allOf` alone pushes. The stacks are now printed in between.
- It builds on backend [Day 52](day-52-completablefuture-async-composition.md) (using `CompletableFuture`), [Day 69](day-69-lock-free-programming-cas-and-atomics.md) (compare-and-set and Treiber stacks), [Day 67](day-67-parallel-streams-and-fork-join.md) (the common pool) and [Day 83](day-83-how-threadpoolexecutor-works-inside.md) (executors).

---

## 1. Simple explanation
> **In one line:** a future is a box that is empty until someone fills it, plus a pile of notes saying "when this is filled, do X"; filling the box is a single atomic step, and whoever fills it then works through the pile.
>
> **Picture:** a parcel locker with a sticky-note pad on its door. People who want the parcel leave notes ("when it arrives, forward it to locker 7"). The courier who puts the parcel in also reads the notes, from the top one down, and does what each says; anyone who comes after the parcel is in just acts on it at once.

- **The box:** `result`. Empty is `null`. A value is stored as itself, except `null`, which needs a marker (an `AltResult` with no exception), so that "empty" and "completed with null" differ. A failure is an `AltResult` holding the exception.
- **The notes:** `stack`, a linked stack of `Completion` objects. `thenApply(fn)` on an empty box pushes a `UniApply` that knows the source, the function and the new future it must fill.
- **Filling the box:** `complete(v)` is a compare-and-set of `result` from `null`, so exactly one completion wins and the others return `false`. The winner then pops each note and runs it; running a note fills another box, whose notes are handled in turn.
- **Late arrivals:** a `thenApply` on a box that is already full doesn't push anything; it runs the function at once on the caller's thread. So the thread that runs a callback depends on a race: whoever is second, the completer or the registrant, does the work.
- **Failures travel wrapped:** when a stage can't run because its source failed, it stores the source's exception inside a `CompletionException` (unless it already is one), so further down a chain you see `CompletionException` with the real cause inside.

## 2. Key definitions
> **In one line:** result, AltResult, NIL, stack, Completion, tryFire, postComplete, raw vs wrapped, relay, async, default executor.
>
> **Picture:** the labels on the locker and its note pad.

- **`result`:** `volatile Object`; `null` = incomplete. Set once by compare-and-set, except by `obtrudeValue`/`obtrudeException`, which overwrite it.
- **`AltResult`:** a private holder class with one field, `ex`. `AltResult(null)` (the `NIL` constant, as I know it) means "completed with `null`"; `AltResult(e)` means "completed with exception e".
- **`stack`:** `volatile Completion`, the top of a Treiber stack (pushed and popped by compare-and-set, Day 69) of dependents still waiting.
- **`Completion`:** an abstract class with a `next` link and a method `tryFire(mode)`. Its subclasses name the stage kinds: `UniApply`, `UniAccept`, `UniRun`, `UniWhenComplete`, `UniHandle`, `UniExceptionally`, `UniCompose`, `UniRelay`, `BiApply` (`thenCombine`), `BiRelay` (inside `allOf`), `CoCompletion` (a second-source pointer to a `Bi…` completion), `AnyOf`, `Signaller` (a thread blocked in `join`/`get`).
- **`postComplete`:** after a successful completion, pop the dependents and fire them; dependents of dependents are handled by the same loop instead of recursion, so a long chain doesn't overflow the stack.
- **Raw and wrapped:** "raw" = the exception you passed (`!ISE:boom`); "wrapped" = a `CompletionException` with it as the cause (`!CE[ISE:boom]`). A `CompletionException` is never wrapped twice.
- **Relay:** what a stage stores when its function isn't called because its source failed: the source's exception, wrapped.
- **Dependent:** a future made by a stage method (`thenApply` and the rest); its **source** is the future the method was called on.
- **`…Async` methods:** the same stages, but the function runs as a task in an executor: `ForkJoinPool.commonPool()` unless you pass one (or a thread per task when the common pool has parallelism 1, as I know it).

## 3. The program: a model of what a future stores, checked after every step
> **In one line:** check my rules for stored results against the real class over 1,000 random runs, then read the private fields step by step: the stack, the firing order, the exception forms, `cancel`, `allOf`/`anyOf`, threads and timeouts.
>
> **Picture:** an inspector who can open every locker and read every note on the pad.

```java
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

public class CfLab {
    static Field RESULT, STACK, ALT_EX, NEXT;                                    // CompletableFuture.result, .stack, AltResult.ex, Completion.next (read by reflection)

    // ---------- reading the real class's inside ----------
    static String stored(CompletableFuture<?> f) {                               // "-" incomplete, "=v" a value, "!desc" an exception as stored
        try { Object r = RESULT.get(f); if (r == null) return "-";
            if (r.getClass().getSimpleName().equals("AltResult")) { Throwable x = (Throwable) ALT_EX.get(r); return x == null ? "=null" : "!" + desc(x); }
            return "=" + r; } catch (IllegalAccessException e) { throw new RuntimeException(e); }
    }
    static String stack(CompletableFuture<?> f) {                                // the dependents waiting on f, top of the stack first
        try { List<String> l = new ArrayList<>(); for (Object c = STACK.get(f); c != null; c = NEXT.get(c)) l.add(c.getClass().getSimpleName()); return l.isEmpty() ? "empty" : String.join(" -> ", l); }
        catch (IllegalAccessException e) { throw new RuntimeException(e); }
    }
    static String desc(Throwable t) {
        if (t == null) return "null";
        if (t instanceof CompletionException) return "CE[" + desc(t.getCause()) + "]";
        if (t instanceof CancellationException) return "Cancel";
        if (t instanceof ExecutionException) return "EE[" + desc(t.getCause()) + "]";
        String n = t.getClass().getSimpleName(); n = n.equals("IllegalStateException") ? "ISE" : n;
        return t.getMessage() == null ? n : n + ":" + t.getMessage();
    }
    static String joinView(CompletableFuture<?> f) { try { return "=" + f.join(); } catch (CompletionException | CancellationException e) { return "throws " + desc(e); } }
    static String getView(CompletableFuture<?> f) { try { return "=" + f.get(); } catch (ExecutionException | CancellationException e) { return "throws " + desc(e); } catch (InterruptedException e) { return "interrupted"; } }

    // ---------- my model of stored results and dependents ----------
    static String BROKEN = "";                                                   // a broken rule set for the model ("" = my real rules)
    static boolean broken(String n) { return BROKEN.equals(n); }
    static final class MF { String st = "-"; List<int[]> deps = new ArrayList<>(); }  // st as stored(): "-", "=v", "!desc"
    static final class Model {
        final List<MF> f = new ArrayList<>(); final Map<Integer, String> arg = new TreeMap<>(); final Map<Integer, Integer> runs = new TreeMap<>();
        final Map<Integer, int[]> spec = new HashMap<>();                       // dependent index -> {kind, a, b, id, throws, g} ; lists for allOf/anyOf in lists
        final Map<Integer, int[]> lists = new HashMap<>();
        static String wrap(String s) { return s.startsWith("!CE[") ? s : "!CE[" + s.substring(1) + "]"; }
        static boolean ok(String s) { return s.startsWith("="); }
        static Integer val(String s) { return s.equals("=null") ? null : Integer.valueOf(s.substring(1)); }
        int add() { f.add(new MF()); return f.size() - 1; }
        void set(int i, String st) { MF m = f.get(i); if (!m.st.equals("-")) return; m.st = st; for (int[] d : new ArrayList<>(m.deps)) fire(d[0]); }
        void ran(int id, String a) { runs.merge(id, 1, Integer::sum); if (a != null) arg.put(id, a); }
        void dep(int t, int kind, int a, int b, int id, int thr, int g) { spec.put(t, new int[] { kind, a, b, id, thr, g });
            if (kind == 7 || kind == 8) { for (int x : lists.get(t)) if (x >= 0) f.get(x).deps.add(new int[] { t }); } else { f.get(a).deps.add(new int[] { t }); if (kind == 6) f.get(b).deps.add(new int[] { t }); }
            if (kind == 8) { for (int x : lists.get(t)) if (!f.get(x).st.equals("-")) { set(t, relay(f.get(x).st)); return; } return; }
            fire(t); }
        String relay(String s) { return ok(s) ? s : (broken("dependents store the source's exception unwrapped") ? s : wrap(s)); }
        void fire(int t) {
            int[] s = spec.get(t); int kind = s[0], id = s[3]; boolean thr = s[4] == 1; MF d = f.get(t);
            if (kind == 7) { int[] l = lists.get(t); String bad = null; for (int x : l) { String q = f.get(x).st; if (q.equals("-")) return; if (!ok(q) && (bad == null || broken("allOf takes the last exception"))) bad = q; } if (d.st.equals("-")) set(t, bad == null ? "=null" : relay(bad)); return; }
            if (kind == 8) { for (int x : lists.get(t)) { String q = f.get(x).st; if (!q.equals("-")) { set(t, relay(q)); return; } } return; }
            if (kind == 9) { String q = f.get(s[1]).st; if (!q.equals("-")) set(t, relay(q)); return; }   // the relay behind thenCompose
            String a = f.get(s[1]).st; if (a.equals("-")) return;
            if (kind == 6) { String b = f.get(s[2]).st;
                if (b.equals("-") && !(broken("thenCombine fails as soon as one side fails") && !ok(a))) return;
                if (!d.st.equals("-")) return;
                if (!ok(a)) { set(t, relay(a)); return; } if (!b.equals("-") && !ok(b)) { set(t, relay(b)); return; } if (b.equals("-")) return;
                ran(id, null); set(t, thr ? "!CE[ISE:b" + id + "]" : "=" + (nz(val(a)) + nz(val(b)) + id)); return; }
            if (!d.st.equals("-") && !broken("a dependent completed by hand still runs its function")) return;
            boolean live = d.st.equals("-");
            switch (kind) {
                case 1 -> { if (!ok(a)) { set(t, relay(a)); return; } ran(id, null); if (live) set(t, thr ? "!CE[ISE:f" + id + "]" : "=" + (nz(val(a)) + id)); }
                case 2 -> { if (ok(a)) { set(t, a); return; } ran(id, a.substring(1)); if (live) set(t, thr ? "!CE[ISE:x" + id + "]" : "=" + (100 * id)); }
                case 3 -> { ran(id, ok(a) ? "v" + a.substring(1) : a.substring(1)); if (live) set(t, thr ? "!CE[ISE:h" + id + "]" : ok(a) ? "=" + (nz(val(a)) + id) : "=" + (-id)); }
                case 4 -> { ran(id, ok(a) ? "v" + a.substring(1) : a.substring(1)); if (live) set(t, thr && ok(a) ? "!CE[ISE:w" + id + "]" : relay(a)); }
                case 5 -> { if (!ok(a)) { set(t, relay(a)); return; } ran(id, null); if (!live) return; if (thr) { set(t, "!CE[ISE:c" + id + "]"); return; }
                    int g = s[5]; spec.put(t, new int[] { 9, g, 0, id, 0, g }); f.get(g).deps.add(new int[] { t }); fire(t); }
            }
        }
        static int nz(Integer x) { return x == null ? 0 : x; }
        boolean complete(int i, String st) { if (!f.get(i).st.equals("-")) return false; set(i, st); return true; }
        boolean cancel(int i) { if (f.get(i).st.equals("-")) { set(i, "!Cancel"); return true; } return broken("cancel returns only whether this call cancelled") ? false : f.get(i).st.equals("!Cancel"); }
    }

    // ---------- the model check: the same random operations on real futures and on the model ----------
    static final Map<Integer, String> realArg = new TreeMap<>(); static final Map<Integer, Integer> realRuns = new TreeMap<>();
    static void rec(int id, String a) { realRuns.merge(id, 1, Integer::sum); if (a != null) realArg.put(id, a); }
    static int nz(Object o) { return o == null ? 0 : (Integer) o; }
    @SuppressWarnings({ "unchecked", "rawtypes" })
    static String randomRun(long seed, long[] st) {
        Random r = new Random(seed); realArg.clear(); realRuns.clear();
        List<CompletableFuture<Object>> real = new ArrayList<>(); List<Integer> roots = new ArrayList<>(); Model m = new Model(); int steps = 1 + r.nextInt(40), id = 0;
        for (int step = 0; step < steps; step++) {
            st[0]++; int op = real.isEmpty() ? 0 : r.nextInt(16) % 15, n = real.size(); boolean thr = r.nextInt(10) < 3; String what;
            if (op == 0 || (op <= 8 && n >= 14)) { if (n >= 14) continue; real.add(new CompletableFuture<>()); roots.add(m.add()); what = "new root"; }
            else if (op <= 6) {
                int a = r.nextInt(n), b = r.nextInt(n), g = roots.get(r.nextInt(roots.size())), k = ++id; CompletableFuture<Object> s = real.get(a), d;
                d = switch (op) {
                    case 1 -> s.thenApply(v -> { rec(k, null); if (thr) throw new IllegalStateException("f" + k); return nz(v) + k; });
                    case 2 -> s.exceptionally(x -> { rec(k, desc(x)); if (thr) throw new IllegalStateException("x" + k); return 100 * k; });
                    case 3 -> s.handle((v, x) -> { rec(k, x == null ? "v" + v : desc(x)); if (thr) throw new IllegalStateException("h" + k); return x == null ? nz(v) + k : -k; });
                    case 4 -> s.whenComplete((v, x) -> { rec(k, x == null ? "v" + v : desc(x)); if (thr) throw new IllegalStateException("w" + k); });
                    case 5 -> s.thenCompose(v -> { rec(k, null); if (thr) throw new IllegalStateException("c" + k); return real.get(g); });
                    default -> s.thenCombine(real.get(b), (v, w) -> { rec(k, null); if (thr) throw new IllegalStateException("b" + k); return nz(v) + nz(w) + k; });
                };
                real.add(d); int t = m.add(); m.dep(t, op, a, b, k, thr ? 1 : 0, g); what = "dependent kind " + op + " of " + a; st[1]++;
            } else if (op == 7) { int k = r.nextInt(4); int[] l = new int[k]; CompletableFuture[] cs = new CompletableFuture[k]; for (int i = 0; i < k; i++) { l[i] = r.nextInt(n); cs[i] = real.get(l[i]); }
                real.add((CompletableFuture) CompletableFuture.allOf(cs)); int t = m.add(); m.lists.put(t, l); m.dep(t, 7, 0, 0, ++id, 0, 0); what = "allOf " + Arrays.toString(l); st[1]++;
            } else if (op == 8) { int k = 1 + r.nextInt(3); int[] l = new int[k]; CompletableFuture[] cs = new CompletableFuture[k]; for (int i = 0; i < k; i++) { l[i] = roots.get(r.nextInt(roots.size())); cs[i] = real.get(l[i]); }
                real.add(CompletableFuture.anyOf(cs)); int t = m.add(); m.lists.put(t, l); m.dep(t, 8, 0, 0, ++id, 0, 0); what = "anyOf " + Arrays.toString(l); st[1]++;
            } else if (op <= 11) { int i = r.nextInt(n); Integer v = r.nextInt(10) == 0 ? null : r.nextInt(50);
                boolean x = real.get(i).complete(v), y = m.complete(i, "=" + v); what = "complete " + i; st[2]++; if (x != y) return "step " + step + ": complete returned " + x + ", model " + y;
            } else if (op <= 13) { int i = r.nextInt(n); String msg = "m" + step;
                boolean x = real.get(i).completeExceptionally(new IllegalStateException(msg)), y = m.complete(i, broken("completeExceptionally stores a CompletionException") ? "!CE[ISE:" + msg + "]" : "!ISE:" + msg); what = "fail " + i; st[2]++;
                if (x != y) return "step " + step + ": completeExceptionally returned " + x + ", model " + y;
            } else { int i = r.nextInt(n); boolean x = real.get(i).cancel(r.nextBoolean()), y = m.cancel(i); what = "cancel " + i; st[3]++; if (x != y) return "step " + step + ": cancel returned " + x + ", model " + y; }
            for (int i = 0; i < real.size(); i++) { String a = stored(real.get(i)), b = m.f.get(i).st; if (!a.equals(b)) return "step " + step + " (" + what + "): future " + i + " stores " + a + ", model " + b; }
            if (!realArg.equals(m.arg)) return "step " + step + " (" + what + "): callbacks saw " + realArg + ", model " + m.arg;
            if (!realRuns.equals(m.runs)) return "step " + step + " (" + what + "): callbacks ran " + realRuns + ", model " + m.runs;
        }
        for (CompletableFuture<Object> f : real) if (f.isDone()) { st[4]++; String s = stored(f), j = joinView(f);       // the stored form decides what join() throws
            String want = s.startsWith("=") ? s : s.equals("!Cancel") ? "throws Cancel" : s.startsWith("!CE[") ? "throws " + s.substring(1) : "throws CE[" + s.substring(1) + "]";
            if (!j.equals(want)) return "join of " + s + " gave " + j; }
        return null;
    }
    static String[] runs(long[][] st) { String[] res = new String[1_001]; for (int sd = 1; sd <= 1_000; sd++) res[sd] = randomRun(sd, st[sd]); return res; }
    static final String[] BROKEN_SETS = { "dependents store the source's exception unwrapped", "completeExceptionally stores a CompletionException", "a dependent completed by hand still runs its function",
        "thenCombine fails as soon as one side fails", "allOf takes the last exception", "cancel returns only whether this call cancelled" };

    // ---------- step by step: the stack, the order dependents run in, and which thread runs them ----------
    static void stepByStep() throws Exception {
        CompletableFuture<Integer> f = new CompletableFuture<>(); List<String> order = new ArrayList<>();
        System.out.println("  new future: result " + stored(f) + ", stack " + stack(f));
        CompletableFuture<Integer> d1 = f.thenApply(v -> { order.add("d1"); return v + 1; });
        System.out.println("  after thenApply (d1): stack " + stack(f) + "; d1 " + stored(d1));
        f.thenAccept(v -> order.add("d2")); f.thenRun(() -> order.add("d3")); d1.thenAccept(v -> order.add("d1's child"));
        f.whenComplete((v, x) -> order.add("d4")); f.exceptionally(x -> { order.add("never"); return 0; });
        System.out.println("  after thenAccept, thenRun, whenComplete, exceptionally on f: stack " + stack(f) + "; d1's stack " + stack(d1));
        f.complete(41);
        System.out.println("  complete(41): result " + stored(f) + ", stack " + stack(f) + "; d1 " + stored(d1) + "; ran in order " + order);
        CompletableFuture<Object> n = new CompletableFuture<>(); n.complete(null); System.out.println("  complete(null): result " + stored(n) + " (null is stored as a marker), getNow(7) = " + n.getNow(7) + ", join = " + n.join());
        CompletableFuture<Integer> e = new CompletableFuture<>(); e.completeExceptionally(new IllegalStateException("boom")); CompletableFuture<Integer> ed = e.thenApply(v -> v + 1);
        System.out.println("  completeExceptionally(ISE boom): result " + stored(e) + "; a thenApply on it " + stored(ed));
        System.out.println("    join: root " + joinView(e) + ", dependent " + joinView(ed) + "; get: root " + getView(e) + ", dependent " + getView(ed));
        System.out.println("    exceptionally sees: root " + e.exceptionally(x -> { order.add(desc(x)); return 0; }).join() + " after " + order.get(order.size() - 1)
            + "; dependent " + ed.exceptionally(x -> { order.add(desc(x)); return 0; }).join() + " after " + order.get(order.size() - 1));
        CompletableFuture<Integer> c = new CompletableFuture<>(); CompletableFuture<Integer> cd = c.thenApply(v -> v); boolean c1 = c.cancel(true), c2 = c.cancel(false);
        System.out.println("  cancel(true) on an incomplete future: " + c1 + ", again " + c2 + "; result " + stored(c) + ", isCancelled " + c.isCancelled() + ", isCompletedExceptionally " + c.isCompletedExceptionally()
            + "; join " + joinView(c) + ", get " + getView(c) + "; its dependent stores " + stored(cd) + " and isCancelled " + cd.isCancelled());
        CompletableFuture<Integer> o = CompletableFuture.completedFuture(1); o.obtrudeValue(2); boolean late = o.complete(3);
        System.out.println("  obtrudeValue(2) on a future holding 1: " + stored(o) + "; complete(3) afterwards returns " + late);
        CompletableFuture<Integer> a1 = new CompletableFuture<>(), a2 = new CompletableFuture<>(), a3 = new CompletableFuture<>();
        CompletableFuture<Void> all = CompletableFuture.allOf(a1, a2, a3);
        System.out.print("  allOf(a1, a2, a3): the inputs' stacks " + stack(a1) + " | " + stack(a2) + " | " + stack(a3));
        CompletableFuture<Object> any = CompletableFuture.anyOf(a1, a2, a3);
        System.out.println("; anyOf(a1, a2, a3) then pushes " + stack(a1).split(" -> ")[0] + " on each");
        a2.completeExceptionally(new IllegalStateException("second")); a3.complete(3);
        System.out.println("    a2 fails, a3 completes: allOf " + stored(all) + ", anyOf " + stored(any) + "; then a1 fails too: ");
        a1.completeExceptionally(new IllegalStateException("first"));
        System.out.println("    allOf " + stored(all) + " (the lowest index wins, not the first to fail), anyOf still " + stored(any));
        System.out.println("  allOf() of nothing: " + stored(CompletableFuture.allOf()) + "; anyOf() of nothing: " + stored(CompletableFuture.anyOf()));

        // which thread runs a dependent
        CompletableFuture<String> t = new CompletableFuture<>();
        CompletableFuture<String> before = t.thenApply(v -> Thread.currentThread().getName());
        Thread completer = new Thread(() -> t.complete("x"), "completer"); completer.start(); completer.join();
        String after = t.thenApply(v -> Thread.currentThread().getName()).join();
        String async = t.thenApplyAsync(v -> Thread.currentThread().getName()).join();
        System.out.println("  registered before completion, runs in: " + before.join() + "; registered after: " + after + "; thenApplyAsync: " + async.replaceAll("\\d+$", "N")
            + " (common pool parallelism " + ForkJoinPool.getCommonPoolParallelism() + ", " + Runtime.getRuntime().availableProcessors() + " CPUs)");
        CompletableFuture<Integer> slow = new CompletableFuture<>(); CompletableFuture<Integer> to = slow.orTimeout(20, TimeUnit.MILLISECONDS);
        System.out.println("  orTimeout(20 ms) on a future nobody completes: same object " + (to == slow) + "; join " + joinView(to) + "; stored " + stored(slow)
            + "; completeOnTimeout(9, 20 ms): " + new CompletableFuture<Integer>().completeOnTimeout(9, 20, TimeUnit.MILLISECONDS).join());
    }

    public static void main(String[] a) throws Exception {
        try { RESULT = CompletableFuture.class.getDeclaredField("result"); STACK = CompletableFuture.class.getDeclaredField("stack"); RESULT.setAccessible(true); STACK.setAccessible(true);
            Class<?> alt = Class.forName("java.util.concurrent.CompletableFuture$AltResult"); ALT_EX = alt.getDeclaredField("ex"); ALT_EX.setAccessible(true);
            Class<?> comp = Class.forName("java.util.concurrent.CompletableFuture$Completion"); NEXT = comp.getDeclaredField("next"); NEXT.setAccessible(true);
        } catch (RuntimeException e) { System.out.println("needs --add-opens java.base/java.util.concurrent=ALL-UNNAMED to read CompletableFuture's fields (" + e.getClass().getSimpleName() + ")"); return; }
        System.out.println("1. my model of what a future stores, checked after every operation in 1,000 random runs:");
        long[][] st = new long[1_001][5]; String[] res = runs(st); long[] tot = new long[5]; int bad = 0;
        for (int sd = 1; sd <= 1_000; sd++) { for (int j = 0; j < 5; j++) tot[j] += st[sd][j]; if (res[sd] != null) { bad++; if (bad <= 5) System.out.println("  seed " + sd + ": " + res[sd]); } }
        System.out.printf("  my rules disagreed in %d of 1,000 runs; %,d steps (%,d dependents made, %,d completions, %,d cancels); %,d finished futures also checked through join()%n", bad, tot[0], tot[1], tot[2], tot[3], tot[4]);
        System.out.println("  broken rule sets on the same operations:");
        for (String b : BROKEN_SETS) { BROKEN = b; String[] br = runs(new long[1_001][5]); BROKEN = ""; int n = 0; String first = null;
            for (int sd = 1; sd <= 1_000; sd++) if (br[sd] != null) { n++; if (first == null) first = "seed " + sd + ": " + br[sd]; }
            System.out.printf("    %-54s disagreed in %4d of 1,000; first: %s%n", b, n, first == null ? "-" : first.length() > 150 ? first.substring(0, 150) + "..." : first); }
        System.out.println("2. step by step, read from the private fields:");
        stepByStep();
    }
}
```

Real output (JDK 21):

```text
1. my model of what a future stores, checked after every operation in 1,000 random runs:
  my rules disagreed in 0 of 1,000 runs; 20,505 steps (7,466 dependents made, 6,102 completions, 1,244 cancels); 8,153 finished futures also checked through join()
  broken rule sets on the same operations:
    dependents store the source's exception unwrapped      disagreed in  521 of 1,000; first: seed 2: step 4 (allOf [0, 1]): future 2 stores !CE[Cancel], model !Cancel
    completeExceptionally stores a CompletionException     disagreed in  534 of 1,000; first: seed 1: step 8 (fail 2): future 2 stores !ISE:m8, model !CE[ISE:m8]
    a dependent completed by hand still runs its function  disagreed in  141 of 1,000; first: seed 7: step 35 (complete 6): callbacks ran {1=1, 6=1, 9=1}, model {1=1, 6=1, 8=1, 9=1}
    thenCombine fails as soon as one side fails            disagreed in   48 of 1,000; first: seed 24: step 7 (dependent kind 6 of 1): future 6 stores -, model !CE[Cancel]
    allOf takes the last exception                         disagreed in   37 of 1,000; first: seed 2: step 4 (allOf [0, 1]): future 2 stores !CE[Cancel], model !CE[ISE:m3]
    cancel returns only whether this call cancelled        disagreed in   41 of 1,000; first: seed 7: step 15: cancel returned true, model false
2. step by step, read from the private fields:
  new future: result -, stack empty
  after thenApply (d1): stack UniApply; d1 -
  after thenAccept, thenRun, whenComplete, exceptionally on f: stack UniExceptionally -> UniWhenComplete -> UniRun -> UniAccept -> UniApply; d1's stack UniAccept
  complete(41): result =41, stack empty; d1 =42; ran in order [d4, d3, d2, d1, d1's child]
  complete(null): result =null (null is stored as a marker), getNow(7) = null, join = null
  completeExceptionally(ISE boom): result !ISE:boom; a thenApply on it !CE[ISE:boom]
    join: root throws CE[ISE:boom], dependent throws CE[ISE:boom]; get: root throws EE[ISE:boom], dependent throws EE[ISE:boom]
    exceptionally sees: root 0 after ISE:boom; dependent 0 after CE[ISE:boom]
  cancel(true) on an incomplete future: true, again true; result !Cancel, isCancelled true, isCompletedExceptionally true; join throws Cancel, get throws Cancel; its dependent stores !CE[Cancel] and isCancelled false
  obtrudeValue(2) on a future holding 1: =2; complete(3) afterwards returns false
  allOf(a1, a2, a3): the inputs' stacks BiRelay | CoCompletion | CoCompletion; anyOf(a1, a2, a3) then pushes AnyOf on each
    a2 fails, a3 completes: allOf -, anyOf !CE[ISE:second]; then a1 fails too: 
    allOf !CE[ISE:first] (the lowest index wins, not the first to fail), anyOf still !CE[ISE:second]
  allOf() of nothing: =null; anyOf() of nothing: -
  registered before completion, runs in: completer; registered after: main; thenApplyAsync: ForkJoinPool.commonPool-worker-N (common pool parallelism 7, 8 CPUs)
  orTimeout(20 ms) on a future nobody completes: same object true; join throws CE[TimeoutException]; stored !TimeoutException; completeOnTimeout(9, 20 ms): 9
```

What it shows:
- **My model holds (1):** 0 of 1,000 runs disagreed over 20,505 steps (7,466 dependents made, 6,102 completions, 1,244 cancels), each checked for every future's stored result, each callback's argument and run count; 8,153 finished futures were also checked through `join()`. The six broken rule sets disagreed in 37 to 534 runs:

  | Broken rule set | Runs that disagreed (of 1,000) | The real rule |
  |---|---|---|
  | dependents store the source's exception unwrapped | 521 | a dependent stores `CompletionException(cause)`; the first failing step shown is an `allOf` over a cancelled future: it stores `!CE[Cancel]`, not `!Cancel` |
  | `completeExceptionally` stores a `CompletionException` | 534 | `completeExceptionally(e)` stores e as it is |
  | a dependent completed by hand still runs its function | 141 | if you complete a dependent yourself before its source completes, its function never runs: the stage finds its future already done |
  | `thenCombine` fails as soon as one side fails | 48 | `thenCombine` waits for **both** sources, even when the first one failed; then it relays the first source's exception if there is one, else the other's |
  | `allOf` takes the last exception | 37 | `allOf` waits for all inputs and stores the exception of the lowest-index input that failed |
  | `cancel` returns only whether this call cancelled | 41 | `cancel` returns `true` whenever the future ends up cancelled, also on a second call |

- **The stack (2):** five stages added to one incomplete future left `UniExceptionally -> UniWhenComplete -> UniRun -> UniAccept -> UniApply`: newest on top. A stage on a stage (`d1.thenAccept`) went on `d1`'s own stack, not on the root's.
- **Firing order:** `complete(41)` emptied the stack and ran the stages newest first, `[d4, d3, d2, d1, d1's child]`: the child of d1 ran after all the root's own stages. Don't rely on any order; it is the order of a stack, not a promise.
- **Null is a value:** `complete(null)` stored the marker, shown `=null`; `getNow(7)` gave `null`, because the future is complete; 7 is only for an incomplete one.
- **Raw at the root, wrapped further down:** `completeExceptionally(ISE boom)` stored `!ISE:boom`; a `thenApply` on it stored `!CE[ISE:boom]`. Then:

  | | root (`!ISE:boom`) | dependent (`!CE[ISE:boom]`) |
  |---|---|---|
  | `join()` throws | `CompletionException(ISE)` | `CompletionException(ISE)` |
  | `get()` throws | `ExecutionException(ISE)` | `ExecutionException(ISE)` |
  | `exceptionally` gets | `ISE` | `CompletionException(ISE)` |

  `join` wraps a raw exception and leaves a wrapped one as is; `get` unwraps a `CompletionException` and puts the cause in an `ExecutionException`. Only the callbacks (`exceptionally`, `handle`, `whenComplete`) see what is stored, so they must look inside a `CompletionException`.
- **`cancel` (both `true` and `false` do the same):** returned `true`, and `true` again; the future stores a raw `CancellationException`, so `isCancelled()` and `isCompletedExceptionally()` are both true, and `join`/`get` throw `CancellationException` itself. Its dependent stores `!CE[Cancel]` and is **not** cancelled. Nothing was interrupted: a future doesn't know what thread, if any, works on it.
- **`obtrudeValue(2)`** replaced a stored 1 with 2; a later `complete(3)` returned `false`. Only for error recovery; dependents that already ran saw 1.
- **`allOf` and `anyOf`:** `allOf` of three futures pushed a `BiRelay` on the first and a `CoCompletion` on each of the other two (as I know it, `allOf` builds a balanced tree of two-source relays); `anyOf` pushed an `AnyOf` on each. When a2 failed and a3 completed, `anyOf` at once stored a2's exception, wrapped (the first to complete wins, failure or not) and `allOf` was still waiting. When a1 failed too, `allOf` stored a1's exception: the lowest index wins, not the first to fail. `allOf()` of nothing is complete with `null`; `anyOf()` of nothing never completes.
- **Threads:** a stage registered before completion ran on the thread that completed the source ("completer"); one registered after ran at once on the caller (main); a `thenApplyAsync` ran on a common-pool worker (parallelism 7 = 8 CPUs − 1).
- **Timeouts (JDK 9):** `orTimeout(20 ms)` returned the same future, which a timer thread later completed with a raw `TimeoutException` (`join` showed it wrapped); `completeOnTimeout(9, 20 ms)` completed with 9 instead.

## 4. What a stage costs, timed
> **In one line:** a stage added before completion costs about 60–67 ns, one added to a completed future about 18–19 ns, against 6.0–6.7 ns for the function call itself; a hop through the common pool costs about 9.5–11.1 µs.
>
> **Picture:** leaving a note and having it read later costs more than handing the parcel over in person; calling a second courier costs far more than either.

```java
import java.util.concurrent.*;
import java.util.function.Function;

public class CfTimed {                                                          // timed: what a stage costs, and what an async hop costs
    static final int CHAINS = 20_000, LEN = 10, HOPS = 2_000;
    static final Function<Integer, Integer> INC = v -> v + 1;
    static long lazy() {                                                         // 10 stages on an incomplete future, then complete it: each stage is pushed, then popped and run
        long s = 0;
        for (int c = 0; c < CHAINS; c++) { CompletableFuture<Integer> f = new CompletableFuture<>(), g = f; for (int i = 0; i < LEN; i++) g = g.thenApply(INC); f.complete(c); s += g.join(); }
        return s;
    }
    static long eager() {                                                        // the same stages on a completed future: each runs at once, nothing is pushed
        long s = 0;
        for (int c = 0; c < CHAINS; c++) { CompletableFuture<Integer> g = CompletableFuture.completedFuture(c); for (int i = 0; i < LEN; i++) g = g.thenApply(INC); s += g.join(); }
        return s;
    }
    static long plain() {                                                        // the functions alone, with the same boxing
        long s = 0;
        for (int c = 0; c < CHAINS; c++) { Integer v = c; for (int i = 0; i < LEN; i++) v = INC.apply(v); s += v; }
        return s;
    }
    static long hop() { long s = 0; for (int h = 0; h < HOPS; h++) s += CompletableFuture.supplyAsync(() -> 1).join(); return s; }   // a task to the common pool and back
    static long hopAfter() { long s = 0; for (int h = 0; h < HOPS; h++) s += CompletableFuture.completedFuture(1).thenApplyAsync(v -> v + 1).join(); return s; }
    public static void main(String[] a) {
        double[] t = new double[5]; long sink = 0;
        for (int round = 0; round < 8; round++) {                                // 8 rounds; the first 3 warm up the JIT and are not counted
            long t0 = System.nanoTime(); sink += lazy(); long t1 = System.nanoTime(); sink += eager(); long t2 = System.nanoTime(); sink += plain(); long t3 = System.nanoTime();
            sink += hop(); long t4 = System.nanoTime(); sink += hopAfter(); long t5 = System.nanoTime();
            if (round >= 3) { double st = CHAINS * LEN; t[0] += (t1 - t0) / st; t[1] += (t2 - t1) / st; t[2] += (t3 - t2) / st; t[3] += (t4 - t3) / 1000.0 / HOPS; t[4] += (t5 - t4) / 1000.0 / HOPS; }
        }
        System.out.printf("a thenApply stage built on an incomplete future, then run on complete: %.1f ns%n", t[0] / 5);
        System.out.printf("a thenApply stage on a completed future (runs at once): %.1f ns%n", t[1] / 5);
        System.out.printf("the function call alone, with the same boxing: %.1f ns%n", t[2] / 5);
        System.out.printf("supplyAsync(...).join() through the common pool: %.1f us; completedFuture(1).thenApplyAsync(...).join(): %.1f us%n", t[3] / 5, t[4] / 5);
        System.out.println("check: " + (sink > 0 ? "all chains gave positive sums" : "?"));
    }
}
```

Real output (JDK 21):

```text
a thenApply stage built on an incomplete future, then run on complete: 60.0 ns
a thenApply stage on a completed future (runs at once): 19.3 ns
the function call alone, with the same boxing: 6.4 ns
supplyAsync(...).join() through the common pool: 10.8 us; completedFuture(1).thenApplyAsync(...).join(): 11.0 us
check: all chains gave positive sums
```

- **Over 7 runs,** for chains of 10 `thenApply(v -> v + 1)` stages, 20,000 chains per round:

  | Case | Time per stage or hop |
  |---|---|
  | stage built on an incomplete future, then run when the root completes | 60–67 ns |
  | stage on a completed future (runs at once) | 18–19 ns |
  | the function call alone, with the same `Integer` boxing | 6.0–6.7 ns |
  | `supplyAsync(() -> 1).join()` | 9.5–11.1 µs |
  | `completedFuture(1).thenApplyAsync(v -> v + 1).join()` | 9.7–11.0 µs |

- **Built before completion** a stage allocates two objects (the new future and its `UniApply`), pushes it with a compare-and-set, and later pops it with another and fills the new future with a third: 3.1–3.5 times the cost of a stage that runs at once.
- **Built after completion** it allocates only the new future, runs the function and stores the result: about 2.8–3.1 times the bare call.
- **An async hop** puts a task on the pool, wakes a parked worker, and parks the caller in `join` until the worker wakes it up again: hundreds of times the cost of a stage. For a few microseconds of work, `…Async` costs more than it saves; it pays for work that blocks or takes long, or to move work off a thread that mustn't run it.
- **One machine's numbers:** another CPU or JVM gives other numbers; the shapes are the point.

## 5. Patterns in production practice
> **In one line:** decide which thread runs each stage, keep blocking work off the common pool, look inside `CompletionException`, and always bound waiting with a timeout.
>
> **Picture:** the locker company's handbook.

- **Pass your own executor to `…Async` for anything that blocks** (database calls, HTTP with a blocking client, files): the common pool has only CPUs − 1 threads (7 here), shared by every parallel stream and every default `…Async` call in the JVM. On JDK 21, an executor of virtual threads (`Executors.newVirtualThreadPerTaskExecutor()`) is a good fit for blocking stages.
- **Know which thread a non-async stage runs on:** the completer's if it's still waiting, yours if it's already done. With `HttpClient.sendAsync` or a Netty-based client, a `thenApply` may run on the client's I/O thread; keep such stages short, or use `thenApplyAsync(fn, executor)`.
- **Unwrap in callbacks:** in `exceptionally`/`handle`/`whenComplete`, write `Throwable cause = (e instanceof CompletionException && e.getCause() != null) ? e.getCause() : e;` before checking the type, because the same failure is raw at the root and wrapped one stage later.
- **Timeouts:** `orTimeout(d, unit)` to fail, `completeOnTimeout(v, d, unit)` to fall back; or `get(d, unit)` at the very end. The work itself keeps running; stop it yourself (a flag, `Future.cancel(true)` on the executor's task, a client with its own timeout).
- **Fan-out:** `allOf(fs).thenApply(v -> fs.stream().map(CompletableFuture::join).toList())`; join inside is safe because all are done. To keep partial results, give each future a `handle` or `exceptionally` before `allOf`, since `allOf` fails if any fails (and reports only one exception).
- **Bridging a callback API:** create a `new CompletableFuture<>()`, call `complete` from the success callback and `completeExceptionally` from the error callback; a second call is harmlessly ignored (returns `false`), which suits APIs that may call back twice.
- **Return `CompletionStage` from APIs** (or `copy()`/`minimalCompletionStage()`, JDK 9) so callers can't complete or obtrude your future.
- **Name your threads:** with your own executor and a `ThreadFactory`, a thread dump shows which stage is stuck.

## 6. Java built-ins used today, explained
> **In one line:** the stage methods and their completion classes, the ways to complete, the ways to read, and the private fields read by reflection.
>
> **Picture:** the locker's equipment list.

- **Stages:** `thenApply` (`UniApply`), `thenAccept` (`UniAccept`), `thenRun` (`UniRun`), `whenComplete` (`UniWhenComplete`: sees value and exception, passes the original result on unless the source succeeded and the action throws), `handle` (`UniHandle`: sees both and returns a new value), `exceptionally` (`UniExceptionally`: only on failure), `thenCompose` (`UniCompose`, then a `UniRelay` from the inner future), `thenCombine` (`BiApply` on the first source plus a `CoCompletion` on the second), `allOf` (`BiRelay` tree), `anyOf` (`AnyOf` on each input). Each has `…Async(fn)` and `…Async(fn, executor)` forms.
- **Completing:** `complete`, `completeExceptionally`, `cancel(mayInterrupt)` (the flag is ignored), `obtrudeValue`, `obtrudeException`, `orTimeout`, `completeOnTimeout`, `completeAsync(supplier[, executor])`. Static: `completedFuture`, `failedFuture` (JDK 9), `supplyAsync`, `runAsync`.
- **Reading:** `join()` (unchecked `CompletionException`/`CancellationException`), `get()` (checked `ExecutionException`/`InterruptedException`), `get(timeout, unit)`, `getNow(valueIfAbsent)`, `resultNow()`/`exceptionNow()`/`state()` (JDK 19, from `Future`), `isDone`, `isCancelled`, `isCompletedExceptionally`, `getNumberOfDependents()` (the stack's length, for monitoring).
- **Exceptions:** `CompletionException` (unchecked, the wrapper), `ExecutionException` (checked, what `get` throws), `CancellationException`, `TimeoutException`.
- **`ForkJoinPool.commonPool()`** and `getParallelism()`: the default executor (Day 67).
- **Reflection with `--add-opens java.base/java.util.concurrent=ALL-UNNAMED`:** for `setAccessible(true)` on `result`, `stack`, `AltResult.ex` and `Completion.next`; otherwise `InaccessibleObjectException`.

## 7. Common mistakes
> **In one line:** guessing which thread runs a stage, catching the wrong exception type, and believing `cancel` stops work.
>
> **Picture:** the locker company's complaint file.

1. **Checking `e instanceof TimeoutException` (or your own type) in `exceptionally` without unwrapping:** one stage down it is a `CompletionException` (section 3).
2. **Expecting `cancel(true)` to interrupt the running task:** it only stores a `CancellationException`; the work goes on.
3. **Blocking calls in default `…Async` stages:** they tie up the 7 common-pool threads that parallel streams and everyone else share.
4. **Assuming a non-async stage runs on a background thread:** on a completed future it runs on yours, at once.
5. **Calling `join()` inside a stage on the common pool** for a future that needs another common-pool task to finish: with few threads that can deadlock or starve.
6. **Relying on the order in which dependents run:** it was newest first here, but it is not specified.
7. **Expecting `allOf` to report every failure:** it reports one (the lowest index); collect the others yourself.
8. **Exposing the `CompletableFuture` itself:** any caller can `complete` or `obtrudeValue` it.
9. **Forgetting that `whenComplete` doesn't recover:** the failure passes on; use `handle` or `exceptionally` to replace it.
10. **Timing stages with all the loops in `main`:** my first timed program made a plain call look 5 times slower than it is.

## 8. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the locker inspector's form.

- [ ] Every stage that blocks has an explicit executor; no blocking on the common pool.
- [ ] Stages that may run on an I/O or library thread are short, or `…Async` with an executor.
- [ ] Every exception check in a callback unwraps `CompletionException` first.
- [ ] Every chain the caller waits on has `orTimeout`/`completeOnTimeout` or a `get` with a timeout, and the work itself can be stopped.
- [ ] Fan-outs handle each input's failure if partial results matter; one failure doesn't hide the rest in logs.
- [ ] No code depends on the order of dependents or on which of two completers wins.
- [ ] APIs return `CompletionStage` or a `copy()`.
- [ ] Every future gets completed on every path (success, error, timeout), or callers hang.

## 9. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the locker company's FAQ.

1. **Which thread runs `thenApply`?** If the source is still incomplete when you call it, the thread that later completes the source; if it is already complete, your thread, at once. `thenApplyAsync` runs it in an executor (the common pool by default).
2. **How does a future store its state?** One `volatile Object result` (null = incomplete; the value; an `AltResult` for null or an exception) and a Treiber stack of `Completion` objects, the waiting stages.
3. **What happens if two threads complete a future?** The first compare-and-set on `result` wins; the other's `complete` returns `false` and its value is dropped (unless it uses `obtrudeValue`).
4. **Why does `join` throw `CompletionException` but `get` throw `ExecutionException`?** `get` comes from the checked-exception `Future` interface; `join` was added as an unchecked alternative for use inside lambdas. Both carry the original exception as the cause.
5. **What does an `exceptionally` callback receive?** What is stored: the raw exception if the future it's on was completed exceptionally directly, a `CompletionException` if the failure came from an earlier stage.
6. **Does `cancel(true)` interrupt?** No; the flag is ignored. It completes the future with a `CancellationException`; dependents fail with a `CompletionException` wrapping it.
7. **What does `allOf` give when two inputs fail?** It waits for all, then fails with the exception of the lowest-index failed input (wrapped); its value on success is `null`, so read the inputs with `join`.
8. **How does `thenCompose` differ from `thenApply`?** The function returns a future; the stage completes when that inner future does (through a relay), instead of holding a future of a future.
9. **What does a stage cost?** Here about 60–67 ns if built before completion and 18–19 ns after, against 6.0–6.7 ns for the call; an async hop about 9.5–11.1 µs.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the locker company's incident log.

1. **"Our Netty event loop is blocked, and the stack trace shows our JSON parsing in `thenApply`."** The response future completed on the I/O thread and ran the stage there; use `thenApplyAsync(fn, workerPool)`.
2. **"Parallel streams got slow after we added an async call."** Default `supplyAsync` stages block on JDBC in the common pool; give them their own executor.
3. **"The timeout fallback never triggers; we see `CompletionException` in the logs."** `exceptionally(e -> e instanceof TimeoutException ? fallback : …)` one stage after `orTimeout`; unwrap the cause.
4. **"We cancel the future but the database query keeps running."** `cancel` doesn't reach the work; cancel the statement or the executor's task too.
5. **"A request hangs forever under load."** A future that some error path never completes, or a `join` on a common-pool thread waiting for a task queued behind it; add timeouts and check every path completes.
6. **"Only one of the three failed calls appears in the error report."** `allOf` stores one exception; log each input's failure with `whenComplete` or `handle` before combining.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the inspector's training day and pocket card.

- **Practice:** [Day 87 practice problems](day-87-practice-problems.md): 12 Java problems on what a chain of stages stores and shows, `join`/`get`/`getNow` views, dependents completed by hand, `thenCombine`'s exception, `allOf` and `anyOf` over a sequence of completions, the order dependents fire in, `cancel` and its dependents, which thread runs a stage, a callback API bridged to a future, a fan-out with a deadline and fallbacks, and unwrapping an exception before matching it.
- **Quick revision:**
  - `result`: null / value / `AltResult(null)` for null / `AltResult(ex)`. One compare-and-set wins; `obtrude…` overwrites.
  - `stack`: Treiber stack of `Completion`s; completing pops and fires them, newest first, on the completing thread.
  - Stage on a done future: runs now, on the caller. `…Async`: the common pool (CPUs − 1 threads) unless you pass one.
  - Raw at the root (`completeExceptionally`, `cancel`, `orTimeout`); `CompletionException(cause)` in dependents; `join` wraps, `get` gives `ExecutionException(cause)`.
  - `cancel` = store `CancellationException`; no interrupt. `allOf`: lowest-index failure; `anyOf`: first to complete.
  - Stage 60–67 ns before completion, 18–19 ns after; async hop 9.5–11.1 µs.
