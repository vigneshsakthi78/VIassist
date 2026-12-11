# Backend Day 89: How Java Streams Work Inside (a stream is a linked list of stages that does nothing until a terminal operation; then each stage wraps the next one's `Sink`, back to front, and the source pushes elements through that chain one at a time; stages carry flags such as SIZED and SORTED, which let `count()` skip the work and a second `sorted()` do nothing; `limit` and `findFirst` stop the source by answering `cancellationRequested()`, while `sorted()` is a barrier that holds everything; my own pipeline of about 80 lines matched the real one, result and order of every peek, on 2,000 random pipelines)

**Goal:**
- Know the shape of a stream pipeline: a `Head` stage over a `Spliterator`, then one `AbstractPipeline` object per intermediate operation, linked by `previousStage`, each with its own operation flags and the combined flags known after it. Nothing runs until the terminal operation, and a stream can run only once.
- Know how it runs: the terminal operation builds a chain of `Sink`s from the last stage back to the first (`wrapSink`), calls `begin(size)`, pushes every element with `accept`, then calls `end()`. Elements go down the whole chain one at a time ("vertical" processing), not stage by stage.
- Know the flags (`DISTINCT`, `SORTED`, `ORDERED`, `SIZED`, `SHORT_CIRCUIT`, `SIZE_ADJUSTING`) and what they buy: `count()` without traversal when the size is known, `sorted()` and `distinct()` that do nothing on a stream already known to be sorted or distinct.
- Know short-circuiting: with `limit`, `findFirst`, `anyMatch` (and friends) the source asks `cancellationRequested()` before every element; `sorted()` holds every element until `end()`, then pushes them while checking cancellation.
- Know `Spliterator`: `tryAdvance`, `forEachRemaining`, `trySplit`, `characteristics`, `getExactSizeIfKnown`; why `ArrayList` splits in half and `LinkedList` splits badly.
- Time a loop against `IntStream`, `Stream<Integer>` and a parallel stream; `count()` with and without a known size; `sorted().findFirst()` against `min()`.
- Ready for: "Are streams lazy? Prove it", "Why didn't my `peek` print anything?", "In what order do `map` and `filter` run?", "How does `limit` stop an infinite stream?", "Why can't I reuse a stream?", "Is a stream slower than a loop?", "Why is `sorted().findFirst()` a bad idea?".

**Run:** `java --add-opens java.base/java.util.stream=ALL-UNNAMED StreamLab.java` on JDK 21 (under 1 s). The flag lets the program read the private fields `previousStage`, `depth`, `sourceOrOpFlags` and `combinedFlags` of `java.util.stream.AbstractPipeline`; without it, the program says what it needs and stops. The timed part: `javac StreamTimed.java && java StreamTimed` (about 7 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `StreamLab` printed the same output on 6 runs (md5 `1a2e6be4`); the pasted output is a 7th. Everything in it is sequential and seeded, so it doesn't depend on timing.
- **The model check (part 3):**
  - **2,000 random pipelines** (seeds 1 to 2,000). The source is a `List` of 0 to 12 digits, or (30% of the time) a `TreeSet` of them, which is known to be sorted and distinct. Then 0 to 5 operations from `map`, `filter`, `limit`, `skip`, `sorted()`, `sorted(reverseOrder())` and `distinct()`, then one of `toList`, `count`, `findFirst`, `anyMatch` and `reduce(0, Integer::sum)`.
  - **A `peek` after the source and after every operation** records "stage:element". The real stream and my `Mini` must produce the same result **and the same trace**, so the check covers the order in which elements move, when the source stops, and which work is skipped, not only the answer.
  - **`Mini`** is my own pipeline written from my understanding of the JDK's design (as I know it; this JDK has no `src.zip`, so I didn't read the source): a linked list of stages, flags, sinks wrapped back to front, and a cancel-aware source loop. It matched on all 2,000 pipelines on its first run (20,692 trace entries compared).
  - **12 planted bugs** in `Mini`, each one rule broken; every one disagreed with the real stream on some pipelines (39 to 1,383 of 2,000).
- `StreamTimed` runs each case 8 times and averages the last 5; its numbers below are ranges over 7 runs (6 before the build plus the one pasted).
- **What the flag names and bit positions are based on:** I read `StreamOpFlag`'s constants by reflection (DISTINCT at bit 0, SORTED 2, ORDERED 4, SIZED 6, SHORT_CIRCUIT 24, SIZE_ADJUSTING 26; two bits each: 01 = set, 10 = cleared). Everything else I say about the code beyond what the outputs show is marked "as I know it".
- **Things I changed after a run:**
  - **Before writing the lab I ran a scratch probe** of the same calls, to see JDK 21's behaviour rather than guess it. It showed two things I would have got wrong from memory: `skip` and `limit` keep the size known (so `peek().skip(2).limit(3).count()` runs nothing), and a second natural `sorted()` on a sorted stream is skipped. `Mini` was then written to match.
  - **The label of a `TreeSet` source** in the bug report lines first read `TreeSet[6, 1, 1, …]`, which looks like a set with duplicates; it now reads `TreeSet of [...]` (the digits it was built from). Nothing else changed.
- It builds on backend [Day 51](day-51-collections-and-streams.md) (using streams), [Day 67](day-67-parallel-streams-and-fork-join.md) (parallel streams) and [Day 88](day-88-how-forkjoinpool-works-inside.md) (the pool parallel streams run in).

---

## 1. Simple explanation
> **In one line:** writing `list.stream().filter(..).map(..)` only writes down a recipe; the terminal operation turns the recipe into a chain of workers, and the source hands each element to the first worker, who passes it on, all the way down, before the next element starts.
>
> **Picture:** an assembly line that is drawn on paper first. Nothing moves until an order comes in. Then the workers stand in a row, and each part travels the whole line before the next part is put on the belt. One worker (`sorted`) is different: they collect every part in a bin, sort the bin, and only then pass the parts on. A worker near the end can shout "enough!" (`limit`, `findFirst`), and the person loading the belt checks for that shout before each new part.

- **Lazy:** intermediate operations (`map`, `filter`, `sorted`, …) return a new stage object and do nothing else. Only a terminal operation (`toList`, `count`, `forEach`, `findFirst`, `reduce`, `collect`, …) runs the pipeline.
- **Vertical, not horizontal:** element 5 goes through `filter` and `map` and reaches the result before element 3 is even read. That's why the trace reads `a5, b5, a3, b3`, not `a5, a3, …, b5, b3`.
- **Short-circuiting:** some operations can finish without seeing everything: `limit`, `findFirst`, `findAny`, `anyMatch`, `allMatch`, `noneMatch`, `takeWhile`. That is how `Stream.iterate(1, x -> x * 2)` (infinite) can end.
- **Barriers:** `sorted()` can't pass anything on until it has seen everything. A `limit(2)` after it doesn't stop the source; it only stops the push after the sort.
- **Flags let the library skip work:** if the size is known, `count()` doesn't need to run anything at all, which is why a `peek` before `count()` may print nothing.
- **Once only:** a stage remembers that it has been used; a second terminal operation throws `IllegalStateException`.

## 2. Key definitions
> **In one line:** pipeline, stage, `Head`, intermediate and terminal operation, `Sink`, `wrapSink`, flags, short-circuit, barrier (stateful operation), `Spliterator`, characteristics.
>
> **Picture:** the labels on the assembly line.

- **`AbstractPipeline`:** the package-private base class of every stage (`ReferencePipeline` for objects, `IntPipeline`, `LongPipeline`, `DoublePipeline` for primitives). Fields read in part 1: `previousStage` (the stage before), `depth` (0 for the head), `sourceOrOpFlags` (this stage's own flags) and `combinedFlags` (what is known after this stage).
- **`Head`:** the first stage; it holds the source `Spliterator`. Its flags come from the spliterator's characteristics.
- **Intermediate operation:** returns a new stage. **Stateless** ones (`map`, `filter`, `peek`, `flatMap`) look at one element at a time. **Stateful** ones (`sorted`, `distinct`, `limit`, `skip`) remember something across elements.
- **Terminal operation:** runs the pipeline and produces a result or a side effect.
- **`Sink`:** an interface extending `Consumer` with `begin(long size)`, `accept(t)`, `end()` and `cancellationRequested()`. Each stage turns the downstream sink into its own (`opWrapSink`); `Sink.ChainedReference` forwards `begin`, `end` and `cancellationRequested` to the downstream sink by default.
- **`wrapSink`:** walks from the last stage back to the head, wrapping the terminal sink in each stage's sink; the result is the sink the source pushes into.
- **`copyInto` / `copyIntoWithCancel`:** the two ways to push. Without short-circuiting: `begin`, `spliterator.forEachRemaining(sink)`, `end`. With it: `begin`, then "while not `cancellationRequested()` and `tryAdvance(sink)`", then `end` (as I know it; `Mini` does the same and matched).
- **`StreamOpFlag`:** an enum of properties, two bits each in an `int`: `DISTINCT`, `SORTED`, `ORDERED`, `SIZED`, `SHORT_CIRCUIT`, `SIZE_ADJUSTING`. An operation's flags say which properties it sets (01), clears (10) or leaves alone (00).
- **Barrier:** a stage that must see all elements before passing any on: `sorted` in a sequential stream.
- **`Spliterator<T>`:** the source's iterator that can split: `tryAdvance(action)` (one element, false at the end), `forEachRemaining(action)` (all), `trySplit()` (hand off a prefix as a new spliterator, or `null`), `estimateSize()`, `getExactSizeIfKnown()` (−1 if unknown), `characteristics()`.
- **Characteristics:** bits on a spliterator: `ORDERED 0x10`, `DISTINCT 0x1`, `SORTED 0x4`, `SIZED 0x40`, `NONNULL 0x100`, `IMMUTABLE 0x400`, `CONCURRENT 0x1000`, `SUBSIZED 0x4000` (its splits know their sizes too).

## 3. The program: the real pipeline read by reflection, then my own pipeline checked against it
> **In one line:** part 1 prints the stages and their flags; part 2 uses peeks to show laziness, order, short-circuits, the barrier and skipped work; part 3 runs 2,000 random pipelines on the real stream and on my `Mini` and compares results and traces.
>
> **Picture:** first the drawing of the assembly line, then a camera on each worker, then a second line built by hand from the drawing, run side by side with the real one.

```java
import java.lang.reflect.*;
import java.util.*;
import java.util.stream.*;

public class StreamLab {
    // ---------- part 1: the real pipeline, read by reflection ----------
    static Object field(Object o, String name) throws Exception { Field f = Class.forName("java.util.stream.AbstractPipeline").getDeclaredField(name); f.setAccessible(true); return f.get(o); }
    static final String[] FLAGS = { "DISTINCT", "SORTED", "ORDERED", "SIZED", "SHORT_CIRCUIT", "SIZE_ADJUSTING" }; static final int[] BIT = { 0, 2, 4, 6, 24, 26 };
    static String opFlags(int f) {                                               // an op's own flags: 01 = sets the property, 10 = clears it, 00 = leaves it alone
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < FLAGS.length; i++) { int v = (f >>> BIT[i]) & 3; if (v == 1) b.append(" +").append(FLAGS[i]); else if (v == 2) b.append(" -").append(FLAGS[i]); }
        return b.length() == 0 ? " (none)" : b.toString();
    }
    static String known(int f) {                                                 // the combined flags: 01 = known to hold; anything else = not known
        StringBuilder b = new StringBuilder(); for (int i = 0; i < 4; i++) if (((f >>> BIT[i]) & 3) == 1) b.append(b.length() == 0 ? "" : ",").append(FLAGS[i]);
        return b.length() == 0 ? "-" : b.toString();
    }
    static void stages(String title, Stream<?> s) throws Exception {
        System.out.println("  " + title + ":");
        List<String> lines = new ArrayList<>();
        for (Object st = s; st != null; st = field(st, "previousStage")) {
            String name = st.getClass().getName().replace("java.util.stream.", "");
            lines.add(String.format("    depth %d  %-28s own flags%-34s known after it: %s", (int) field(st, "depth"), name, opFlags((int) field(st, "sourceOrOpFlags")), known((int) field(st, "combinedFlags"))));
        }
        Collections.reverse(lines); lines.forEach(System.out::println);
    }

    // ---------- part 3: my own small stream, built the same way ----------
    static String BUG = "";                                                      // the planted bug for a mutant run ("" = my faithful version)
    static boolean bug(String n) { return !BUG.isEmpty() && BUG.equals(n); }
    interface Sink { default void begin(long size) {} void accept(int x); default void end() {} default boolean cancellationRequested() { return false; } }
    static abstract class Chained implements Sink { final Sink down; Chained(Sink d) { down = d; }
        public void begin(long size) { down.begin(size); } public void end() { down.end(); } public boolean cancellationRequested() { return down.cancellationRequested(); } }
    static final int DISTINCT = 1, SORTED = 2, SIZED = 4;                         // the properties my stages track (ORDERED always holds here)

    static final class Mini {                                                    // a stage: like AbstractPipeline, a linked list from the newest stage back to the head
        final Mini prev; final int depth; final String op; final int arg; final int known; final boolean shortCircuit; final List<String> trace; final int[] src; final boolean noop;
        Mini(int[] src, int known, List<String> trace) { prev = null; depth = 0; op = "head"; arg = 0; this.known = known; shortCircuit = false; this.trace = trace; this.src = src; noop = false; }
        Mini(Mini p, String op, int arg) {
            prev = p; depth = p.depth + 1; this.op = op; this.arg = arg; trace = p.trace; src = p.src;
            int k = p.known; boolean sc = p.shortCircuit, nop = false;
            switch (op) {
                case "map" -> k &= bug("map keeps SORTED") ? ~DISTINCT : ~(DISTINCT | SORTED);
                case "filter" -> { if (!bug("filter keeps SIZED")) k &= ~SIZED; }
                case "distinct" -> { nop = (k & DISTINCT) != 0; k |= DISTINCT; if (!bug("distinct keeps SIZED")) k &= ~SIZED; }
                case "sorted" -> { nop = (k & SORTED) != 0 && !bug("sorted on a sorted stream sorts again"); k |= SORTED; }
                case "sortedDesc" -> k = bug("a reverse sort sets SORTED") ? k | SORTED : k & ~SORTED;
                case "limit" -> sc = !bug("limit is not short-circuiting") || sc;
                default -> { }                                                   // skip and peek change no property
            }
            known = k; shortCircuit = sc; noop = nop;
        }
        Mini then(String op, int arg) { return new Mini(this, op, arg); }
        Sink wrap(Sink down) {                                                   // this stage's sink, in front of the downstream one
            return switch (op) {
                case "peek" -> new Chained(down) { public void accept(int x) { trace.add(arg + ":" + x); down.accept(x); } };
                case "map" -> new Chained(down) { public void accept(int x) { down.accept((x * arg + 1) % 10); } };
                case "filter" -> new Chained(down) { public void accept(int x) { if (x % 3 != arg) down.accept(x); } };
                case "skip" -> new Chained(down) { int n = arg; public void accept(int x) { if (n > 0) n--; else down.accept(x); } };
                case "limit" -> new Chained(down) { int m = arg; public void accept(int x) { if (m > 0) { m--; down.accept(x); } }
                    public boolean cancellationRequested() { return (m == 0 && !bug("limit is not short-circuiting")) || down.cancellationRequested(); } };
                case "distinct" -> noop ? down : new Chained(down) { final Set<Integer> seen = new HashSet<>(); public void accept(int x) { if (seen.add(x)) down.accept(x); } };
                case "sorted", "sortedDesc" -> noop ? down : new Chained(down) {      // a barrier: buffer everything, sort in end(), then push downstream
                    final List<Integer> buf = new ArrayList<>(); boolean asked;
                    public void begin(long size) { }                             // downstream begins only in end()
                    public void accept(int x) { buf.add(x); }
                    public boolean cancellationRequested() { asked = true; return false; }   // never stop the upstream: the barrier needs every element
                    public void end() { buf.sort(op.equals("sorted") ? Comparator.naturalOrder() : Comparator.reverseOrder()); down.begin(buf.size());
                        for (int x : buf) { if (asked && !bug("sorted ignores downstream cancellation") && down.cancellationRequested()) break; down.accept(x); }
                        down.end(); } };
                default -> throw new IllegalStateException(op);
            };
        }
        void run(Sink terminal, boolean terminalShortCircuits) {                 // build the chain back to front, then push the source through it
            Sink s = terminal; List<Mini> st = new ArrayList<>(); for (Mini m = this; m.depth > 0; m = m.prev) st.add(m);
            if (bug("sinks are wrapped front to back")) Collections.reverse(st);
            for (Mini m : st) s = m.wrap(s);
            s.begin((known & SIZED) != 0 ? src.length : -1);
            if (shortCircuit || terminalShortCircuits) {                         // copyIntoWithCancel: ask before every element
                int i = 0;
                if (bug("the source asks after pushing")) { do { if (i < src.length) s.accept(src[i]); i++; } while (i < src.length && !s.cancellationRequested()); }
                else while (!s.cancellationRequested() && i < src.length) s.accept(src[i++]);
            } else for (int x : src) s.accept(x);                                // forEachRemaining: no questions asked
            s.end();
        }
        long exactSize() {                                                       // what count() can know without running: the source size, adjusted by skip and limit
            long n = src.length; List<Mini> st = new ArrayList<>(); for (Mini m = this; m.depth > 0; m = m.prev) st.add(0, m);
            for (Mini m : st) if (!bug("count forgets skip and limit")) { if (m.op.equals("skip")) n = Math.max(0, n - m.arg); else if (m.op.equals("limit")) n = Math.min(n, m.arg); }
            return n;
        }
        String toList() { List<Integer> out = new ArrayList<>(); run(out::add, false); return out.toString(); }
        String count() {
            if ((known & SIZED) != 0 && !bug("count always runs the pipeline")) return "" + exactSize();
            long[] c = { 0 }; run(x -> c[0]++, false); return "" + c[0];
        }
        String sum() { int[] c = { 0 }; run(x -> c[0] += x, false); return "" + c[0]; }
        String findFirst() { Integer[] f = { null }; run(new Sink() { public void accept(int x) { if (f[0] == null) f[0] = x; } public boolean cancellationRequested() { return f[0] != null; } }, true);
            return f[0] == null ? "Optional.empty" : "Optional[" + f[0] + "]"; }
        String anyMatch(int v) { boolean[] f = { false }; run(new Sink() { public void accept(int x) { if (x == v) f[0] = true; } public boolean cancellationRequested() { return f[0] && !bug("anyMatch keeps going after a match"); } }, true);
            return "" + f[0]; }
    }

    // ---------- the model check: random pipelines on the real Stream and on Mini ----------
    record Plan(boolean treeSet, int[] data, List<String> ops, List<Integer> args, String terminal, int targ) {}
    static Plan plan(long seed) {
        Random r = new Random(seed); int n = r.nextInt(13); int[] d = new int[n]; for (int i = 0; i < n; i++) d[i] = r.nextInt(10);
        boolean ts = r.nextInt(10) < 3; List<String> ops = new ArrayList<>(); List<Integer> args = new ArrayList<>();
        String[] kinds = { "map", "filter", "limit", "skip", "sorted", "sortedDesc", "distinct" }; int nops = r.nextInt(6);
        for (int i = 0; i < nops; i++) { String k = kinds[r.nextInt(kinds.length)]; ops.add(k);
            args.add(switch (k) { case "map" -> new int[] { 1, 2, 3, 7 }[r.nextInt(4)]; case "filter" -> r.nextInt(3); case "limit", "skip" -> r.nextInt(6); default -> 0; }); }
        String[] terms = { "toList", "count", "findFirst", "anyMatch", "sum" };
        return new Plan(ts, d, ops, args, terms[r.nextInt(terms.length)], r.nextInt(10));
    }
    static int[] source(Plan p) { return p.treeSet ? new TreeSet<>(Arrays.stream(p.data).boxed().toList()).stream().mapToInt(Integer::intValue).toArray() : p.data; }
    static String real(Plan p) {
        List<String> tr = new ArrayList<>();
        Collection<Integer> c = p.treeSet ? new TreeSet<>(Arrays.stream(p.data).boxed().toList()) : Arrays.stream(p.data).boxed().toList();
        Stream<Integer> s = c.stream().peek(x -> tr.add("0:" + x));
        for (int i = 0; i < p.ops.size(); i++) {
            int a = p.args.get(i), tag = i + 1;
            s = switch (p.ops.get(i)) {
                case "map" -> s.map(x -> (x * a + 1) % 10); case "filter" -> s.filter(x -> x % 3 != a); case "limit" -> s.limit(a); case "skip" -> s.skip(a);
                case "sorted" -> s.sorted(); case "sortedDesc" -> s.sorted(Comparator.reverseOrder()); default -> s.distinct(); };
            s = s.peek(x -> tr.add(tag + ":" + x));
        }
        String res = switch (p.terminal) { case "toList" -> s.toList().toString(); case "count" -> "" + s.count(); case "findFirst" -> s.findFirst().toString();
            case "anyMatch" -> "" + s.anyMatch(x -> x == p.targ); default -> "" + s.reduce(0, Integer::sum); };
        return res + " " + tr;
    }
    static String mini(Plan p) {
        List<String> tr = new ArrayList<>(); int[] src = source(p);
        Mini m = new Mini(src, SIZED | (p.treeSet ? DISTINCT | SORTED : 0), tr).then("peek", 0);
        for (int i = 0; i < p.ops.size(); i++) m = m.then(p.ops.get(i), p.args.get(i)).then("peek", i + 1);
        String res = switch (p.terminal) { case "toList" -> m.toList(); case "count" -> m.count(); case "findFirst" -> m.findFirst(); case "anyMatch" -> m.anyMatch(p.targ); default -> m.sum(); };
        return res + " " + tr;
    }
    static String describe(Plan p) { StringBuilder b = new StringBuilder(p.treeSet ? "TreeSet of " : "List").append(Arrays.toString(p.data));
        for (int i = 0; i < p.ops.size(); i++) b.append('.').append(p.ops.get(i)).append(p.ops.get(i).matches("map|filter|limit|skip") ? "(" + p.args.get(i) + ")" : "()");
        return b.append('.').append(p.terminal).append(p.terminal.equals("anyMatch") ? "(" + p.targ + ")" : "()").toString(); }
    static final String[] MUTANTS = { "the source asks after pushing", "limit is not short-circuiting", "sorted ignores downstream cancellation", "count always runs the pipeline",
        "filter keeps SIZED", "map keeps SORTED", "sorted on a sorted stream sorts again", "distinct keeps SIZED", "count forgets skip and limit", "sinks are wrapped front to back",
        "anyMatch keeps going after a match", "a reverse sort sets SORTED" };

    static List<String> t;
    static void show(String what, String result) { System.out.println("  " + what + " -> " + result + "   trace " + t); t.clear(); }
    public static void main(String[] a) throws Exception {
        boolean open = Object.class.getModule().isOpen("java.util.stream", StreamLab.class.getModule());
        if (!open) { System.out.println("run with --add-opens java.base/java.util.stream=ALL-UNNAMED to read the pipeline's private fields"); return; }
        System.out.println("1. a pipeline is a linked list of stages; nothing runs until the terminal operation");
        List<Integer> l = List.of(5, 3, 8, 1, 9, 2);
        stages("List.of(5, 3, 8, 1, 9, 2).stream().map(x -> x + 1).filter(x -> x > 2).sorted()", l.stream().map(x -> x + 1).filter(x -> x > 2).sorted());
        stages("new TreeSet<>(...).stream().limit(3).distinct()", new TreeSet<>(l).stream().limit(3).distinct());
        Stream<Integer> once = l.stream().map(x -> x * 2); once.toList();
        try { once.toList(); } catch (IllegalStateException e) { System.out.println("  a second terminal operation on the same stream: IllegalStateException: " + e.getMessage()); }

        System.out.println("2. what the peeks show (each peek adds a tag and the element to the trace)");
        t = new ArrayList<>();
        show("filter(x > 2).limit(2)", l.stream().peek(x -> t.add("a" + x)).filter(x -> x > 2).peek(x -> t.add("b" + x)).limit(2).toList().toString());
        show("sorted().limit(2)", l.stream().peek(x -> t.add("a" + x)).sorted().peek(x -> t.add("b" + x)).limit(2).toList().toString());
        show("sorted().findFirst()", l.stream().peek(x -> t.add("a" + x)).sorted().peek(x -> t.add("b" + x)).findFirst().toString());
        show("limit(3).sorted().findFirst()", l.stream().peek(x -> t.add("a" + x)).limit(3).peek(x -> t.add("b" + x)).sorted().peek(x -> t.add("c" + x)).findFirst().toString());
        show("anyMatch(x == 8)", "" + l.stream().peek(x -> t.add("a" + x)).anyMatch(x -> x == 8));
        show("peek().count()", "" + l.stream().peek(x -> t.add("a" + x)).count());
        show("peek().skip(2).limit(3).count()", "" + l.stream().peek(x -> t.add("a" + x)).skip(2).limit(3).count());
        show("peek().filter(x > 2).count()", "" + l.stream().peek(x -> t.add("a" + x)).filter(x -> x > 2).count());
        show("sorted().limit(2).sorted() (the second sort is skipped)", l.stream().peek(x -> t.add("a" + x)).sorted().peek(x -> t.add("b" + x)).limit(2).sorted().peek(x -> t.add("c" + x)).toList().toString());
        show("Stream.iterate(1, x -> x * 2).filter(x > 100).findFirst() (an infinite source)", Stream.iterate(1, x -> x * 2).peek(x -> t.add("" + x)).filter(x -> x > 100).findFirst().toString());
        System.out.println("  spliterators (characteristics: ORDERED 0x10, DISTINCT 0x1, SORTED 0x4, SIZED 0x40, SUBSIZED 0x4000, NONNULL 0x100):");
        for (Collection<Integer> c : List.<Collection<Integer>>of(new ArrayList<>(l), new LinkedList<>(l), new ArrayDeque<>(l), new HashSet<>(l), new TreeSet<>(l))) {
            Spliterator<Integer> sp = c.spliterator(); int ch = sp.characteristics(); long size = sp.getExactSizeIfKnown(); Spliterator<Integer> pre = sp.trySplit();
            System.out.printf("    %-10s 0x%04x, exact size %d; trySplit -> %s + %d%n", c.getClass().getSimpleName(), ch, size, pre == null ? "null" : pre.estimateSize(), sp.estimateSize()); }

        System.out.println("3. my own pipeline (Mini) against the real one: 2,000 random pipelines with a peek after every stage; result and trace must match");
        int bad = 0; int[] term = new int[5]; long traced = 0; List<String> tn = List.of("toList", "count", "findFirst", "anyMatch", "sum");
        for (int sd = 1; sd <= 2_000; sd++) { Plan p = plan(sd); term[tn.indexOf(p.terminal)]++; String x = real(p), y = mini(p); traced += x.chars().filter(ch -> ch == ':').count();
            if (!x.equals(y)) { bad++; if (bad <= 3) System.out.println("  seed " + sd + ": " + describe(p) + "\n    real " + x + "\n    mini " + y); } }
        System.out.printf("  faithful Mini disagrees on %d of 2,000 (terminals: toList %d, count %d, findFirst %d, anyMatch %d, sum %d; %,d trace entries compared)%n", bad, term[0], term[1], term[2], term[3], term[4], traced);
        int caught = 0;
        for (String mu : MUTANTS) { BUG = mu; int b = 0; String first = null;
            for (int sd = 1; sd <= 2_000; sd++) { Plan p = plan(sd); String x = real(p), y; try { y = mini(p); } catch (RuntimeException e) { y = e.toString(); } if (!x.equals(y)) { b++; if (first == null) first = "seed " + sd + ": " + describe(p); } }
            BUG = ""; if (b > 0) caught++;
            System.out.printf("  %-40s disagrees on %,5d of 2,000; first: %s%n", mu, b, first == null ? "-" : first); }
        System.out.println("  " + caught + "/" + MUTANTS.length + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
1. a pipeline is a linked list of stages; nothing runs until the terminal operation
  List.of(5, 3, 8, 1, 9, 2).stream().map(x -> x + 1).filter(x -> x > 2).sorted():
    depth 0  ReferencePipeline$Head       own flags +ORDERED +SIZED                   known after it: ORDERED,SIZED
    depth 1  ReferencePipeline$3          own flags -DISTINCT -SORTED                 known after it: ORDERED,SIZED
    depth 2  ReferencePipeline$2          own flags -SIZED                            known after it: ORDERED
    depth 3  SortedOps$OfRef              own flags +SORTED +ORDERED                  known after it: SORTED,ORDERED
  new TreeSet<>(...).stream().limit(3).distinct():
    depth 0  ReferencePipeline$Head       own flags +DISTINCT +SORTED +ORDERED +SIZED known after it: DISTINCT,SORTED,ORDERED,SIZED
    depth 1  SliceOps$1                   own flags +SHORT_CIRCUIT +SIZE_ADJUSTING    known after it: DISTINCT,SORTED,ORDERED,SIZED
    depth 2  DistinctOps$1                own flags +DISTINCT -SIZED                  known after it: DISTINCT,SORTED,ORDERED
  a second terminal operation on the same stream: IllegalStateException: stream has already been operated upon or closed
2. what the peeks show (each peek adds a tag and the element to the trace)
  filter(x > 2).limit(2) -> [5, 3]   trace [a5, b5, a3, b3]
  sorted().limit(2) -> [1, 2]   trace [a5, a3, a8, a1, a9, a2, b1, b2]
  sorted().findFirst() -> Optional[1]   trace [a5, a3, a8, a1, a9, a2, b1]
  limit(3).sorted().findFirst() -> Optional[3]   trace [a5, b5, a3, b3, a8, b8, c3]
  anyMatch(x == 8) -> true   trace [a5, a3, a8]
  peek().count() -> 6   trace []
  peek().skip(2).limit(3).count() -> 3   trace []
  peek().filter(x > 2).count() -> 4   trace [a5, a3, a8, a1, a9, a2]
  sorted().limit(2).sorted() (the second sort is skipped) -> [1, 2]   trace [a5, a3, a8, a1, a9, a2, b1, c1, b2, c2]
  Stream.iterate(1, x -> x * 2).filter(x > 100).findFirst() (an infinite source) -> Optional[128]   trace [1, 2, 4, 8, 16, 32, 64, 128]
  spliterators (characteristics: ORDERED 0x10, DISTINCT 0x1, SORTED 0x4, SIZED 0x40, SUBSIZED 0x4000, NONNULL 0x100):
    ArrayList  0x4050, exact size 6; trySplit -> 3 + 3
    LinkedList 0x4050, exact size 6; trySplit -> 6 + 0
    ArrayDeque 0x4150, exact size 6; trySplit -> 3 + 3
    HashSet    0x0041, exact size 6; trySplit -> 3 + 3
    TreeSet    0x0055, exact size 6; trySplit -> 3 + 3
3. my own pipeline (Mini) against the real one: 2,000 random pipelines with a peek after every stage; result and trace must match
  faithful Mini disagrees on 0 of 2,000 (terminals: toList 417, count 400, findFirst 385, anyMatch 374, sum 424; 20,692 trace entries compared)
  the source asks after pushing            disagrees on    66 of 2,000; first: seed 37: TreeSet of [3].limit(0).skip(1).filter(1).sortedDesc().count()
  limit is not short-circuiting            disagrees on   313 of 2,000; first: seed 6: List[6, 6, 8, 1].map(2).limit(4).map(3).limit(1).sorted().anyMatch(0)
  sorted ignores downstream cancellation   disagrees on   229 of 2,000; first: seed 17: TreeSet of [0, 4, 6, 2, 3, 4, 5, 2, 8, 3, 5].skip(0).skip(3).sortedDesc().findFirst()
  count always runs the pipeline           disagrees on   167 of 2,000; first: seed 16: TreeSet of [2, 5, 0, 3, 2, 3, 0, 0, 5, 1, 0, 6].skip(3).map(1).skip(4).map(3).sorted().count()
  filter keeps SIZED                       disagrees on    82 of 2,000; first: seed 3: List[0, 0, 1, 8, 2].filter(1).sorted().map(7).sortedDesc().count()
  map keeps SORTED                         disagrees on    39 of 2,000; first: seed 20: TreeSet of [6, 1, 1, 5, 5, 3, 5, 3, 8, 6].sorted().skip(2).map(2).sorted().distinct().toList()
  sorted on a sorted stream sorts again    disagrees on   138 of 2,000; first: seed 20: TreeSet of [6, 1, 1, 5, 5, 3, 5, 3, 8, 6].sorted().skip(2).map(2).sorted().distinct().toList()
  distinct keeps SIZED                     disagrees on    70 of 2,000; first: seed 12: List[2, 6, 3, 4, 1, 0, 5, 6, 1, 8, 2, 1].distinct().count()
  count forgets skip and limit             disagrees on    64 of 2,000; first: seed 16: TreeSet of [2, 5, 0, 3, 2, 3, 0, 0, 5, 1, 0, 6].skip(3).map(1).skip(4).map(3).sorted().count()
  sinks are wrapped front to back          disagrees on 1,383 of 2,000; first: seed 1: List[8, 7, 3, 4].filter(1).distinct().sum()
  anyMatch keeps going after a match       disagrees on    89 of 2,000; first: seed 41: TreeSet of [7, 6, 9, 5, 9, 2, 8, 0, 1, 5, 9, 1].sorted().distinct().skip(5).filter(0).anyMatch(8)
  a reverse sort sets SORTED               disagrees on    80 of 2,000; first: seed 2: List[2, 0, 7, 9, 0].sortedDesc().skip(2).sorted().sum()
  12/12 planted bugs caught
```

**What the output shows:**
- **Part 1, the chain:** `map` is a `ReferencePipeline$3` that clears DISTINCT and SORTED (a mapped value can repeat or be out of order) but keeps SIZED; `filter` (`ReferencePipeline$2`) clears SIZED (it can drop elements); `sorted()` sets SORTED. A `TreeSet` source starts with all four properties known. `limit` (`SliceOps$1`) sets SHORT_CIRCUIT and SIZE_ADJUSTING and leaves SIZED alone: the size stays known and can be adjusted. `distinct` sets DISTINCT and clears SIZED, even on a stream that was already distinct.
- **`filter(x > 2).limit(2)`:** `a5, b5, a3, b3` and stop. Each element goes all the way through before the next is read, and once `limit` has 2, the source doesn't read 8.
- **`sorted().limit(2)`:** every element passes `a` (the barrier collects all six), then only `b1, b2`: after the sort, `sorted` pushes while asking downstream whether to stop.
- **`limit(3).sorted().findFirst()`:** the source stops after 3 elements (`limit` before the barrier does stop it), the sort sees 5, 3, 8, and `findFirst` takes 3.
- **`peek().count()` and `peek().skip(2).limit(3).count()`:** an empty trace. The size is known (SIZED survives `peek`, `skip` and `limit`), so `count()` returns the adjusted size without running a single stage, peeks included.
- **`peek().filter(..).count()`:** the trace has all six; `filter` cleared SIZED, so counting means running.
- **`sorted().limit(2).sorted()`:** `b1, c1, b2, c2`: the second `sorted()` didn't collect anything. The stream was already known to be SORTED (natural order), so its stage passes elements straight through.
- **`Stream.iterate(...).filter(x > 100).findFirst()`:** 8 elements of an infinite source, then stop.
- **Spliterators:** `ArrayList` is ORDERED, SIZED and SUBSIZED (0x4050) and splits 3 + 3; `LinkedList` reports the same bits but its `trySplit` handed off all 6 elements in one batch (`6 + 0`): it copies a prefix into an array, so a small list doesn't split usefully. `HashSet` is DISTINCT and SIZED (0x41) but not ORDERED; `TreeSet` is DISTINCT, SORTED, ORDERED and SIZED (0x55).
- **Part 3:** `Mini` agreed on all 2,000 pipelines. Each planted bug breaks one rule:
  - **"the source asks after pushing"** pushes one element past a cancel (66 pipelines, e.g. after `limit(0)`).
  - **"limit is not short-circuiting"** reads the whole source; results agree, traces don't (313).
  - **"sorted ignores downstream cancellation"** pushes every sorted element even after `findFirst` has its answer (229).
  - **"count always runs the pipeline"** runs peeks the real `count()` skips (167).
  - **"filter keeps SIZED"** and **"distinct keeps SIZED"** make `count()` return the source size: wrong answers (82 and 70).
  - **"map keeps SORTED"** and **"a reverse sort sets SORTED"** make a later `sorted()` think it has nothing to do: wrong order (39 and 80).
  - **"sorted on a sorted stream sorts again"** gives the right answer with the wrong trace: it holds elements that the real stream passes straight through (138).
  - **"count forgets skip and limit"** returns the unadjusted size (64).
  - **"sinks are wrapped front to back"** applies the operations in reverse order (1,383).
  - **"anyMatch keeps going after a match"** (89).

## 4. What streams cost, timed
> **In one line:** on this box a plain loop took 3.68–4.18 ns an element, `IntStream` 4.73–5.42 ns, `Stream<Integer>` 10.4–15.1 ns (boxing), and a parallel `IntStream` 0.82–1.14 ns; `count()` with a known size took 34–40 µs for 10 million elements against 31,048–36,024 µs when it had to run; `sorted().findFirst()` took 238–324 ms for 1 million elements against 10.1–13.7 ms for `min()`.
>
> **Picture:** the assembly line costs a little per part to set up and hand over; boxing every part in its own crate costs more; sorting a whole bin to find the smallest part costs far more.

```java
import java.util.*;
import java.util.stream.*;

public class StreamTimed {                                                      // timed: a loop against streams, count() with and without a known size, sorted().findFirst() against min()
    static final int N = 10_000_000; static int[] arr; static List<Integer> list, small; static long sink;
    static double loop() { long t0 = System.nanoTime(), s = 0; for (int x : arr) if ((x & 1) == 1) s += (long) x * x; sink += s; return (System.nanoTime() - t0) / (double) N; }
    static double intStream() { long t0 = System.nanoTime(); sink += IntStream.of(arr).filter(x -> (x & 1) == 1).asLongStream().map(x -> x * x).sum(); return (System.nanoTime() - t0) / (double) N; }
    static double boxed() { long t0 = System.nanoTime(); sink += list.stream().filter(x -> (x & 1) == 1).map(x -> (long) x * x).reduce(0L, Long::sum); return (System.nanoTime() - t0) / (double) N; }
    static double parallel() { long t0 = System.nanoTime(); sink += IntStream.of(arr).parallel().filter(x -> (x & 1) == 1).asLongStream().map(x -> x * x).sum(); return (System.nanoTime() - t0) / (double) N; }
    static double countSized() { long t0 = System.nanoTime(); sink += list.stream().map(x -> x + 1).count(); return (System.nanoTime() - t0) / 1e3; }   // microseconds for the whole call
    static double countUnsized() { long t0 = System.nanoTime(); sink += list.stream().filter(x -> true).count(); return (System.nanoTime() - t0) / 1e3; }
    static double sortedFirst() { long t0 = System.nanoTime(); sink += small.stream().sorted().findFirst().get(); return (System.nanoTime() - t0) / 1e6; }   // milliseconds
    static double min() { long t0 = System.nanoTime(); sink += small.stream().min(Comparator.naturalOrder()).get(); return (System.nanoTime() - t0) / 1e6; }
    public static void main(String[] a) {
        Random r = new Random(89); arr = new int[N]; for (int i = 0; i < N; i++) arr[i] = r.nextInt(1_000);
        list = new ArrayList<>(N); for (int x : arr) list.add(x); small = new ArrayList<>(list.subList(0, 1_000_000)); Collections.shuffle(small, new Random(1));
        double[] s = new double[8]; String[] names = { "for loop", "IntStream", "Stream<Integer>", "parallel IntStream", "count sized", "count unsized", "sorted().findFirst()", "min()" };
        for (int round = 0; round < 8; round++) {                                // 8 rounds; the first 3 warm up the JIT and are not counted
            double[] v = { loop(), intStream(), boxed(), parallel(), countSized(), countUnsized(), sortedFirst(), min() };
            if (round >= 3) for (int i = 0; i < 8; i++) s[i] += v[i] / 5;
        }
        System.out.printf("sum of squares of the odd values of 10,000,000 ints: for loop %.2f ns an element; IntStream %.2f; Stream<Integer> %.2f; parallel IntStream (%d workers) %.2f%n",
            s[0], s[1], s[2], ForkJoinPool_parallelism(), s[3]);
        System.out.printf("count() on 10,000,000 Integers: after map (size known) %.1f us; after filter (size unknown) %.0f us%n", s[4], s[5]);
        System.out.printf("smallest of 1,000,000 shuffled Integers: sorted().findFirst() %.1f ms; min() %.1f ms%n", s[6], s[7]);
        System.out.println("(checksum " + (sink != 0) + ")");
    }
    static int ForkJoinPool_parallelism() { return java.util.concurrent.ForkJoinPool.getCommonPoolParallelism(); }
}
```

Real output (JDK 21):

```text
sum of squares of the odd values of 10,000,000 ints: for loop 4.18 ns an element; IntStream 5.42; Stream<Integer> 11.20; parallel IntStream (7 workers) 1.14
count() on 10,000,000 Integers: after map (size known) 39.5 us; after filter (size unknown) 32860 us
smallest of 1,000,000 shuffled Integers: sorted().findFirst() 259.7 ms; min() 13.7 ms
(checksum true)
```

- **Over 7 runs:** loop 3.68–4.18 ns an element, `IntStream` 4.73–5.42, `Stream<Integer>` 10.4–15.1, parallel `IntStream` 0.82–1.14 (7 common-pool workers plus the caller). `count()`: 34–40 µs with the size known, 31,048–36,024 µs without. Smallest of a million: `sorted().findFirst()` 238–324 ms, `min()` 10.1–13.7 ms.
- **Why the loop wins a little:** the JIT inlines the lambdas of a simple `IntStream` pipeline well, but there is still the sink chain and a less regular loop shape. The gap is small next to almost any real work per element.
- **Why `Stream<Integer>` costs more:** every element is an `Integer` object reached through a pointer (here from a list of 10 million), and `map(x -> (long) x * x)` boxes a new `Long` for each odd value. Use `mapToInt`/`IntStream` for numbers.
- **Why parallel helped here:** 10 million cheap, independent elements in an array that splits evenly; the work is split across the common pool (Day 88). With small inputs, or a `LinkedList`, or blocking work, it won't help.
- **`count()`:** with SIZED known, the call does no traversal at all. The tens of microseconds that remain don't come from the 10 million elements (running through them takes about a thousand times longer, as the unsized line shows); I didn't measure where they go.
- **`sorted().findFirst()`:** the barrier sorts all 1,000,000 elements (O(n log n), and a copy) to return one; `min()` is a single pass (O(n)).
- **One machine's numbers:** the ratios are the point.

## 5. Patterns in production practice
> **In one line:** keep lambdas pure, use primitive streams for numbers, never rely on `peek` for side effects, avoid `sorted()` when you need only the top few, and reach for `parallel()` only after measuring.
>
> **Picture:** the line's standing orders.

- **No side effects in `map`/`filter`/`peek`:** whether they run at all, and how often, depends on flags and short-circuits (part 2: `count()` skipped every peek). `peek` is for debugging.
- **Order matters for cost:** put cheap, selective `filter`s before expensive `map`s, and `limit` before `sorted` only if that is what you mean (it changes the answer).
- **Top k:** `min`/`max` for one; for k smallest use a bounded `PriorityQueue` or `sorted().limit(k)` only for small inputs.
- **Primitive streams:** `mapToInt`, `IntStream.range`, `sum()`, `summaryStatistics()` avoid boxing.
- **Don't reuse streams:** pass a `Supplier<Stream<T>>` if you need to run the same pipeline twice.
- **Infinite sources need a short-circuit:** `Stream.iterate`/`generate` with `limit`, `takeWhile` or a `find…`/`…Match` terminal.
- **`parallel()`:** only for CPU-bound work on a source that splits well (arrays, `ArrayList`, `IntStream.range`), with enough elements; never with blocking calls inside (Day 88).
- **`toList()` (JDK 16+)** returns an unmodifiable list; `collect(Collectors.toList())` makes no such promise (today an `ArrayList`).

## 6. Java built-ins used today, explained
> **In one line:** what each library call does inside, a simple equivalent, and its cost.
>
> **Picture:** the line's equipment list.

- **`Collection.stream()`:** `StreamSupport.stream(spliterator(), false)`: wraps the collection's spliterator in a `Head` stage. O(1). Simple equivalent: `new Mini(src, flagsFromCharacteristics, trace)`.
- **`map(f)`, `filter(p)`, `peek(a)`:** each creates one stage object whose sink calls `f`/`p`/`a` and then `down.accept`. O(1) to create; O(1) per element when run. Simple equivalent:
  ```java
  Sink wrap(Sink down) { return new Chained(down) { public void accept(int x) { if (x % 3 != arg) down.accept(x); } }; }   // filter
  ```
- **`limit(n)` / `skip(n)`:** a counter in the sink. `limit` also answers `cancellationRequested()` with `m == 0 || down.cancellationRequested()`. O(1) per element. Both keep SIZED and adjust the size, on this JDK (part 2).
- **`sorted()`:** collects into a list (an `ArrayList`, or a fixed array when the size is known), sorts in `end()` with `List.sort` (TimSort, O(n log n) time, O(n) space), then pushes. If the stream is already SORTED by natural order, it adds no sink at all. `sorted(comparator)` always sorts.
- **`distinct()`:** in a sequential stream, a `HashSet` of seen elements (O(1) average per element, O(distinct) space); on a stream known to be DISTINCT it does nothing; it always clears SIZED.
- **`count()`:** if SIZED is known, returns the adjusted exact size (O(1), no traversal); otherwise runs the pipeline counting `accept` calls (O(n)).
- **`findFirst()`, `anyMatch(p)`:** sinks whose `cancellationRequested()` turns true once they have their answer; the source loop then stops (O(position of the answer) when nothing upstream is a barrier).
- **`reduce(identity, op)`, `toList()`:** run everything; `toList()` collects into an array, then wraps it as an unmodifiable list.
- **`Stream.iterate(seed, f)`:** an infinite ORDERED spliterator; `tryAdvance` computes the next value on demand.
- **`Spliterator.trySplit()`:** `ArrayList` splits its index range in half (O(1)); `LinkedList` copies a batch of elements into an array (as I know it, batches start at 1,024, which is why 6 elements came out as one batch); `HashSet` splits its table.
- **`IntStream.of(arr)`, `asLongStream()`, `sum()`; `ForkJoinPool.getCommonPoolParallelism()`:** used in the timed part.
- **Reflection:** `Class.forName("java.util.stream.AbstractPipeline").getDeclaredField(..)` plus `setAccessible(true)`, which needs `--add-opens java.base/java.util.stream=ALL-UNNAMED`; `Module.isOpen` checks it first.

## 7. Common mistakes
> **In one line:** each of these appears in the outputs above.
>
> **Picture:** the line's incident log.

1. **Logging or counting in `peek` and calling `count()`:** nothing runs when the size is known (part 2).
2. **Expecting `map` to run on every element before `filter` starts:** elements go one at a time through the whole chain.
3. **`sorted()` before `limit` or `findFirst` to "save work":** the barrier reads everything (part 2; 238–324 ms against 10.1–13.7 ms).
4. **Reusing a stream:** `IllegalStateException: stream has already been operated upon or closed`.
5. **An infinite stream without a short-circuit:** it never ends.
6. **Boxing numbers:** `Stream<Integer>` with `reduce(0, Integer::sum)` instead of `mapToInt(..).sum()`.
7. **`parallel()` by habit:** on small inputs or `LinkedList`s or with blocking work it is slower or freezes the common pool.
8. **Side effects that must happen:** whether a stage runs depends on flags and short-circuits; put required effects in the terminal operation (`forEach`) or outside the stream.

## 8. Every-corner checklist
> **In one line:** the cases a reviewer will ask about.
>
> **Picture:** the line's pre-shift checklist.

- An empty source: `findFirst` is `Optional.empty`, `count` is 0, `sum` is 0 (the random pipelines include empty lists).
- `limit(0)`: the source pushes nothing (the cancel check comes first).
- `skip(n)` beyond the size: an empty result, and `count()` = 0 without running.
- `sorted()` on a `TreeSet` stream: no sort happens. `sorted(reverseOrder())` on it: a sort happens, and SORTED is cleared.
- `distinct()` on a `TreeSet` stream: no set is built, but `count()` after it still runs the pipeline (SIZED cleared).
- A `limit` before a barrier stops the source; a `limit` after it stops only the push after the sort.
- A stream used twice; a stream closed with `close()` (same exception).
- `null` elements: allowed in `Stream<T>` (not in `IntStream`); `findFirst` throws `NullPointerException` if the first element is `null`.

## 9. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the flashcards for this day.

1. **Are streams lazy? How do you show it?** Yes: intermediate operations only build stages. Put a `peek` in and don't call a terminal operation: nothing prints. With `count()` on a sized source, nothing prints even with the terminal operation.
2. **In what order do `filter` and `map` see elements?** Element by element: 5 through `filter` and `map`, then 3, and so on.
3. **What is a `Sink`?** The consumer each stage builds around the next one, with `begin`, `accept`, `end` and `cancellationRequested`. The terminal operation wraps them back to front and pushes elements into the first.
4. **How does `limit(10)` stop `Stream.iterate`?** The pipeline is short-circuiting, so the source asks `cancellationRequested()` before each element; the `limit` sink answers true once it has passed 10.
5. **Why does `sorted().limit(2)` still read everything?** `sorted` is a barrier: it can't know the two smallest until it has seen all. Its sink never asks the source to stop; after sorting it pushes only while downstream wants more.
6. **What are stream flags for?** Skipping work: `count()` on a sized stream returns the size, `sorted()` on a sorted stream and `distinct()` on a distinct stream do nothing, and `toArray` can allocate the exact size.
7. **Why can't a stream be reused?** Each stage marks itself linked or consumed; the source spliterator has been used up. Build a new stream (or keep a `Supplier`).
8. **What does `Spliterator` add over `Iterator`?** `trySplit` for parallelism, characteristics, sizes, and `tryAdvance`/`forEachRemaining` that push into a consumer instead of `hasNext`/`next`.
9. **Is a stream slower than a loop?** Slightly, for trivial work per element (3.68–4.18 against 4.73–5.42 ns here for `IntStream`), more with boxing (10.4–15.1 ns). For real work per element the difference disappears.
10. **When does `parallel()` help?** CPU-bound, independent work on many elements from a source that splits evenly; measured 0.82–1.14 ns against 4.73–5.42 ns an element here.
11. **Why can `distinct()` before `count()` be slower than you expect?** It clears SIZED, so `count()` must run the pipeline and build a set.
12. **What changed for `skip`/`limit` and `count()`?** On this JDK 21, `skip` and `limit` keep the size known and adjust it, so `count()` after them still doesn't run the pipeline (part 2; as I know it, older JDKs cleared SIZED there).

## 10. Scenario-based questions
> **In one line:** what you would do, and why.
>
> **Picture:** situations from code review and on-call.

1. **"An audit log written in `peek` is missing entries."** The terminal was `count()` on a list: nothing ran. Move the side effect into `forEach`, or out of the stream.
2. **"A dashboard query does `orders.stream().sorted(byTotal).findFirst()` on 2 million orders and is slow."** Use `max(byTotal)`: one pass instead of a full sort (here 10.1–13.7 against 238–324 ms for 1 million).
3. **"After adding `.parallel()` the endpoint got slower."** Small inputs, a `LinkedList` source, a shared lock or I/O in the lambda, or the common pool already busy. Measure; usually remove it.
4. **"A method returns a `Stream` and two callers iterate it."** The second fails with `IllegalStateException`. Return a collection or a `Supplier<Stream<T>>`.
5. **"A test with `Stream.generate(random::nextInt).filter(x -> x > 0)` hangs."** No short-circuit: add `limit` or use `findFirst`.
6. **"`map` with a counter gives different counts in different versions."** The counter depends on which elements the library chose to process; never count in intermediate operations.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the line's training day and pocket card.

- **Practice:** [Day 89 practice problems](day-89-practice-problems.md): 12 Java problems on pipelines as stage lists, sink chains, vertical order, short-circuits, barriers, flags, `count()` without running, skipped sorts, slice sizes, spliterator splits, a `takeWhile` sink, and a reduce.
- **Quick revision:**
  - Stages: `Head` → one object per operation, linked by `previousStage`; nothing runs until the terminal operation; once only.
  - Run: wrap sinks back to front, `begin`, push each element through the whole chain, `end`.
  - Short-circuit: ask `cancellationRequested()` before each element; `limit`/`findFirst`/`anyMatch` answer it.
  - Barrier: `sorted` collects all, sorts in `end`, pushes while downstream wants more.
  - Flags: `map` clears DISTINCT, SORTED; `filter` and `distinct` clear SIZED; `skip`/`limit` keep SIZED and adjust it; `sorted()` sets SORTED.
  - `count()` on SIZED: no traversal, peeks skipped. Second natural `sorted()`: skipped.
  - Costs here: loop 3.68–4.18, `IntStream` 4.73–5.42, boxed 10.4–15.1, parallel 0.82–1.14 ns an element; `sorted().findFirst()` 238–324 ms against `min()` 10.1–13.7 ms.
