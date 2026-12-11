# Day 66: Design CRDTs: Counters, a Register and an Add-Wins Set That Merge Without Coordination (replicas that accept writes on their own and still converge: a PN-counter with one slot per replica merged by max; a last-writer-wins register ordered by (timestamp, replica); an observed-remove set that keeps a dot (replica, counter) per add and a version vector instead of tombstones, so a concurrent add beats a remove; 12 tests, 11 planted bugs plus two harmless-looking variants, a model check of 2 to 4 replicas on 2,000 random runs against the operation history; after 100,000 operations the set stored 647 dots and 3 counters where a tombstone set stored 98,678 tags; and, timed, 200,000 operations with merges took 559–702 ms with dots against 6,665–7,318 ms with tombstones)

**Goal:**
- Design the data types that let replicas accept writes **without coordination** and still agree once they have exchanged state: **CRDTs** (conflict-free replicated data types). State-based ones: every replica holds a state, and `merge` combines two states so that the order, repetition and grouping of merges don't matter.
- Know what interviewers probe: why a counter needs **one slot per replica** and a merge by **max**, what **idempotent, commutative, associative** mean and why they are the whole trick, why a register needs a **tie-break**, what **add-wins** means when an add and a remove are concurrent, how **dots and a version vector** let a set forget removed elements without tombstones, and what CRDTs cannot do (invariants like "never below zero").
- Ready for: "Design a distributed counter for likes", "How do collaborative apps merge offline edits?", "Implement a G-counter / PN-counter / OR-Set", "Why did a removed item come back?", "Why did our counter double after a retry?", "CRDT or consensus?".

**Run:** `java CrdtLab.java` on JDK 21 (about 20 s; most of it is the 2,000-run model checks of the 11 mutants, the real design and the two harmless variants, and the 100,000-operation size comparison). The timed part: `javac CrdtLab.java CrdtTimed.java && java CrdtTimed` (about 15 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Riak, Redis, Automerge and the research papers is as I know them; none of those ran today.
- `CrdtLab` printed the same output on 6 runs (md5 `857341a0`), and the pasted output is a 7th; every random choice comes from a seeded `Random`. Its 12 tests passed, all 11 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:** each random run has 2 to 4 replicas with clocks skewed by 0 to 2 (so register timestamps tie), 1 to 6 set elements and 200 steps: a one-way merge (25%), an increment (15%), a decrement (10%), a register write (12%), an add (20%) or a remove (18%). Every operation gets an id, and the check keeps, for each replica, the set of operation ids it has seen (a merge takes the union). That history alone gives the expected answer: the counter is increments minus decrements; the register holds the write with the highest (timestamp, replica); an element is in the set if some add of it was seen by **no** remove of it (add-wins). Every merge is done twice, and the second must change nothing (idempotence); a replica's register must never move back to an older write. Every 25 steps the replicas gossip (two rounds of every ordered pair), then all must hold the same state and match the history.
- `CrdtTimed` runs the same 20,000 and 200,000 random operations on both set designs and times them; its times are ranges over 7 runs (6 before the build plus the one pasted), and every run checks that both designs end with the same elements.
- **What I simplified, on purpose:** one process holds all the replicas, and a merge is a method call with the whole state (a real system sends the state, or only a **delta**, over the network: section 11); the three types share one replica object; no garbage collection of version-vector entries for replicas that left.
- **Things I changed after a run:**
  - My first model check failed the **real** design on 550 of 2,000 runs. The bug was in the check: the gossip rounds merged the replicas but didn't update the check's record of what each replica had seen, so later removes looked as if they had seen fewer adds than they had. After gossip every replica's history is now the union of all.
  - The mutant that drops a dot only one side has, even when the other side never saw it, survived my 12 tests: test 9 merged in an order where the surviving add was on the side being merged in. Test 9 now merges the other way first.
  - The mutant whose register write doesn't compare with the held value failed 0 of 2,000 random runs at first. Each replica's clock only moves forward, so the newer value always survives at its own writer, and after gossip everyone converged; the bug shows only as a replica's read going back to an older value. The model check now also requires that a replica's register never moves backwards (a state only grows), and the mutant fails 46 runs.
  - The first run took 52 s: the size comparison merged the tombstone set every 10 operations, and every merge copies the whole growing set. It merges every 100 operations now (about 20 s in all), and that cost is what `CrdtTimed` measures.

---

## 1. Words you need today
> **In one line:** the vocabulary of merging without asking anyone.
>
> **Picture:** three notebooks kept by three people who can't call each other, with rules for copying one notebook into another so that all three end up the same, whatever order the copies happen in.

- **CRDT:** a data type whose replicas can be updated independently and always converge once they have seen the same updates. **State-based** (convergent): replicas send their state and `merge` it; **operation-based** (commutative): replicas send operations over a reliable, causal channel. Here: state-based.
- **Join (merge):** combines two states; it must be **commutative** (a ⋈ b = b ⋈ a), **associative** ((a ⋈ b) ⋈ c = a ⋈ (b ⋈ c)) and **idempotent** (a ⋈ a = a). Then duplicates, reordering and regrouping of messages don't matter.
- **G-counter:** grow-only; one slot per replica, each replica increments only its own slot, merge takes the max per slot, the value is the sum.
- **PN-counter:** two G-counters, increments (P) and decrements (N); value = ΣP − ΣN.
- **LWW register:** a value with a (timestamp, replica) tag; the higher tag wins; the replica id breaks ties.
- **OR-Set (observed-remove set), add-wins:** a remove removes only the adds it has seen; an add concurrent with a remove survives.
- **Dot:** (replica, counter), a unique name for one add. **Version vector (causal context):** for each replica r, the highest counter of r's dots seen here; since states are merged whole, a replica that has seen r's dot c has seen all of r's dots 1..c.
- **Tombstone:** a record that something was removed, kept so merges don't bring it back; the dot design doesn't need them for the set.

## 2. Requirements
> **In one line:** accept every write locally, merge in any order, converge, and keep the state small.
>
> **Picture:** the three notebooks must agree after copying, however often and in whatever order they are copied.

**Functional:**
- Counter: `inc()`, `dec()`, `value()`.
- Register: `write(value, ts)`, `read()`.
- Set: `add(e)`, `remove(e)`, `contains(e)`, `elements()`.
- `merge(other)`: after replicas have merged each other's states (directly or through others), they hold the same state.

**Non-functional:**
- No coordination on writes: every operation is local and O(1) or O(size of one element's dots).
- Merge is idempotent, commutative and associative, so retries and duplicates are harmless.
- A state never moves backwards (a read on one replica never returns an older register value than before).
- The set's state grows with live elements and replicas, not with the number of removes.

## 3. Entities and responsibilities
> **In one line:** one replica object holds the three types; a factory makes the real design or a mutant.
>
> **Picture:** each person's notebook has a tally page, a sticky note and a list.

| Entity | Holds | Does |
|---|---|---|
| `Node` (a replica) | `P`, `N` (replica → count), `reg`/`regTs`/`regRep`, `entries` (element → dots), `ctx` (replica → highest counter) | `inc`, `dec`, `value`, `write`, `read`, `add`, `remove`, `contains`, `merge`, `state` (canonical, for comparisons) |
| `Factory` | — | makes the real design or a mutant (a subclass that overrides one hook) |
| `Op` (a record, in the model check only) | kind, replica, element or value, timestamp, the adds a remove had seen | the history that the expected answer is computed from |
| `TombSet` | element → tags, the set of removed tags | the tombstone design, for the size and time comparison |

## 4. The flow
> **In one line:** updates touch only the local state; a merge takes maxima, the newer tag, and the dots that the other side hasn't removed.
>
> **Picture:** copying a notebook: for each tally, keep the bigger number; for the note, keep the newer one; for the list, keep an entry unless the other notebook has crossed it out.

```text
inc():          P[me] += 1                       dec(): N[me] += 1
write(v, ts):   if (ts, me) > (regTs, regRep): reg = v, tag = (ts, me)
add(e):         c = ctx[me] + 1; ctx[me] = c; entries[e] = { (me, c) }      (replaces the dots of e I had seen)
remove(e):      entries.remove(e)                                           (ctx still remembers those dots)

a.merge(b):     P[r] = max(Pa[r], Pb[r]); N likewise
                register: the higher (ts, replica) tag
                for each element e on either side:
                    keep a dot both have
                    keep a dot only a has   unless b's ctx has seen it  (then b removed it)
                    keep a dot only b has   unless a's ctx has seen it  (then a removed it)
                ctx[r] = max(ctxa[r], ctxb[r])
```

## 5. APIs
> **In one line:** the replica's surface.
>
> **Picture:** what each notebook keeper will do on request.

```text
void    inc() / dec()            long    value()
void    write(String v, long ts) String  read()
void    add(String e)            void    remove(String e)
boolean contains(String e)       TreeSet<String> elements()
void    merge(Node other)        // changes this replica only; call both ways (or gossip) to converge
String  state()                  // canonical text of the whole state, used by the checks
```

## 6. The key design decisions
> **In one line:** one slot per writer, max not sum, a total order for the register, unique dots for adds, and a version vector instead of tombstones.
>
> **Picture:** the copying rules the three people agreed on before they went offline.

1. **One counter slot per replica, merged by max.** A single shared number can't be merged: max loses increments, sum double-counts on every repeated merge. With slots, each replica's own count only grows, so max per slot is exact and idempotent. Summing slots is a mutant (it fails 3 tests and all 2,000 random runs, because every repeated merge counts again); so is counting everyone in slot 0 (two replicas' increments then collapse into one max).
2. **Decrements in a second counter.** Subtracting in the same slot breaks "only grows", so max would drop decrements; a PN-counter keeps two grow-only halves. Forgetting N in `value()` is a mutant.
3. **The register is ordered by (timestamp, replica).** Without the replica id, two writes with equal timestamps leave each replica with its own value forever (a mutant, 236 failing runs). A local write that is older than the held value must be ignored, or a replica's reads go backwards (a mutant).
4. **Each add gets a new dot,** even if the element is already present. A remove elsewhere that saw the old dot must not remove the new add; keeping the old dot on re-add is a mutant (test 8).
5. **A remove just drops the element's dots;** the version vector remembers that those dots were seen, so a merge with an old copy recognises them as removed (test 10). Keeping a seen dot that only the other side has is the mutant that brings removed elements back; dropping a dot the other side has never seen loses a concurrent add.
6. **The version vector merges by max, and "seen" means counter ≤ ctx[replica].** Min loses knowledge (a mutant that even breaks idempotence); `<` instead of `<=` treats the last seen dot as unseen, and removed elements come back.
7. **No tombstones for the set:** the state is the live elements' dots plus one number per replica. The tombstone design keeps every tag ever added and every tag ever removed.

## 7. The full program
> **In one line:** the replica, the tests, the mutants, the model check and the size comparison, in one file.
>
> **Picture:** the three notebooks' rule book with every rule tried out.

```java
import java.util.*;

public class CrdtLab {                                                          // state-based CRDTs: a PN-counter, an LWW register and an add-wins OR-Set without tombstones; 12 tests, 11 mutants, a model check
    static long dot(int replica, int counter) { return ((long) replica << 32) | counter; }
    static int rep(long d) { return (int) (d >>> 32); }
    static int ctr(long d) { return (int) d; }

    static class Node {
        final int id;
        final Map<Integer, Long> P = new TreeMap<>(), N = new TreeMap<>();      // PN-counter: one increment slot and one decrement slot per replica
        String reg; long regTs = -1; int regRep = -1;                           // LWW register: value, timestamp, writer
        final Map<String, Set<Long>> entries = new TreeMap<>();                 // OR-Set: each live element with the dots (replica, counter) of the adds that keep it
        final Map<Integer, Integer> ctx = new TreeMap<>();                      // the version vector: replica r's adds 1..ctx[r] have been seen here
        Node(int id) { this.id = id; }
        // ---- hooks the mutants override ----
        boolean mergeByMax() { return true; }                                   // counter slots merge by max (idempotent), not by sum
        boolean valueSubtractsN() { return true; }
        boolean incrementOwnSlot() { return true; }
        boolean lwwTieByReplica() { return true; }
        boolean lwwWriteCompares() { return true; }                             // a local write older than the held one is ignored
        boolean newDotOnReAdd() { return true; }
        boolean dropCoveredDots() { return true; }                              // a dot only the other side has, that I have seen, was removed here: drop it
        boolean keepUnseenDots() { return true; }                               // a dot only I have, that the other side hasn't seen, is a new add: keep it
        boolean ctxByMax() { return true; }
        boolean advanceCounter() { return true; }
        boolean seenInclusive() { return true; }
        boolean removeDeletesEntry() { return true; }                           // harmless if false: an empty dot set is left, and value() skips it
        boolean mineFirst() { return true; }                                    // harmless if false: merge visits the other side's elements first

        void inc() { P.merge(incrementOwnSlot() ? id : 0, 1L, Long::sum); }
        void dec() { N.merge(incrementOwnSlot() ? id : 0, 1L, Long::sum); }
        long value() { long s = 0; for (long v : P.values()) s += v; if (valueSubtractsN()) for (long v : N.values()) s -= v; return s; }
        boolean newer(long ts, int r, long ts2, int r2) { return ts > ts2 || (ts == ts2 && lwwTieByReplica() && r > r2); }
        void write(String v, long ts) { if (!lwwWriteCompares() || newer(ts, id, regTs, regRep)) { reg = v; regTs = ts; regRep = id; } }
        String read() { return reg; }
        boolean seen(Map<Integer, Integer> c, long d) { int have = c.getOrDefault(rep(d), 0); return seenInclusive() ? ctr(d) <= have : ctr(d) < have; }
        void add(String e) {
            if (!newDotOnReAdd() && entries.containsKey(e) && !entries.get(e).isEmpty()) return;
            int c = ctx.getOrDefault(id, 0) + (advanceCounter() ? 1 : 0); ctx.put(id, c);
            Set<Long> s = new TreeSet<>(); s.add(dot(id, c)); entries.put(e, s);  // the new add replaces the adds I had seen for e
        }
        void remove(String e) { if (removeDeletesEntry()) entries.remove(e); else if (entries.containsKey(e)) entries.put(e, new TreeSet<>()); }   // the dots disappear; the version vector remembers them
        boolean contains(String e) { Set<Long> s = entries.get(e); return s != null && !s.isEmpty(); }
        TreeSet<String> elements() { TreeSet<String> t = new TreeSet<>(); for (var x : entries.entrySet()) if (!x.getValue().isEmpty()) t.add(x.getKey()); return t; }

        void merge(Node o) {
            for (var x : o.P.entrySet()) P.merge(x.getKey(), x.getValue(), mergeByMax() ? Math::max : Long::sum);
            for (var x : o.N.entrySet()) N.merge(x.getKey(), x.getValue(), mergeByMax() ? Math::max : Long::sum);
            if (o.regRep >= 0 && newer(o.regTs, o.regRep, regTs, regRep)) { reg = o.reg; regTs = o.regTs; regRep = o.regRep; }
            List<String> keys = new ArrayList<>(); Set<String> seenKeys = new HashSet<>();
            for (Map<String, Set<Long>> m : mineFirst() ? List.of(entries, o.entries) : List.of(o.entries, entries)) for (String k : m.keySet()) if (seenKeys.add(k)) keys.add(k);
            for (String k : keys) {
                Set<Long> mine = entries.getOrDefault(k, Set.of()), theirs = o.entries.getOrDefault(k, Set.of()), out = new TreeSet<>();
                for (long d : mine) if (theirs.contains(d) || !keepUnseenDots() ? theirs.contains(d) : !seen(o.ctx, d)) out.add(d);
                for (long d : theirs) if (!mine.contains(d) && (!dropCoveredDots() || !seen(ctx, d))) out.add(d);
                if (!out.isEmpty()) entries.put(k, out); else if (removeDeletesEntry() || !entries.containsKey(k)) entries.remove(k); else entries.put(k, out);
            }
            for (var x : o.ctx.entrySet()) { int a = ctx.getOrDefault(x.getKey(), 0), b = x.getValue(); ctx.put(x.getKey(), ctxByMax() ? Math.max(a, b) : Math.min(a, b)); }
        }
        String state() {                                                        // canonical: what two converged replicas must agree on (empty dot sets left out)
            TreeMap<String, Set<Long>> e = new TreeMap<>(); for (var x : entries.entrySet()) if (!x.getValue().isEmpty()) e.put(x.getKey(), x.getValue());
            return P + "|" + N + "|" + reg + "@" + regTs + "/" + regRep + "|" + e + "|" + ctx;
        }
    }
    interface Factory { Node make(int id); }
    static final Factory REAL = Node::new;
    static final Map<String, Factory> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("counter merge sums slots", i -> new Node(i) { boolean mergeByMax() { return false; } });
        MUTANTS.put("value ignores decrements", i -> new Node(i) { boolean valueSubtractsN() { return false; } });
        MUTANTS.put("everyone counts in slot 0", i -> new Node(i) { boolean incrementOwnSlot() { return false; } });
        MUTANTS.put("LWW tie keeps mine", i -> new Node(i) { boolean lwwTieByReplica() { return false; } });
        MUTANTS.put("LWW write doesn't compare", i -> new Node(i) { boolean lwwWriteCompares() { return false; } });
        MUTANTS.put("re-add keeps the old dot", i -> new Node(i) { boolean newDotOnReAdd() { return false; } });
        MUTANTS.put("seen dots come back", i -> new Node(i) { boolean dropCoveredDots() { return false; } });
        MUTANTS.put("unseen dots dropped", i -> new Node(i) { boolean keepUnseenDots() { return false; } });
        MUTANTS.put("version vector by min", i -> new Node(i) { boolean ctxByMax() { return false; } });
        MUTANTS.put("add reuses the last dot", i -> new Node(i) { boolean advanceCounter() { return false; } });
        MUTANTS.put("seen means < not <=", i -> new Node(i) { boolean seenInclusive() { return false; } });
        HARMLESS.put("remove leaves an empty set", i -> new Node(i) { boolean removeDeletesEntry() { return false; } });
        HARMLESS.put("merge visits theirs first", i -> new Node(i) { boolean mineFirst() { return false; } });
    }

    interface Check { boolean ok(); }
    static int passed, failed; static boolean quiet;
    static void test(String name, Check c) {
        boolean ok; try { ok = c.ok(); } catch (RuntimeException e) { ok = false; }
        if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name);
    }
    static void both(Node a, Node b) { a.merge(b); b.merge(a); }
    static boolean suite(Factory f) {
        int before = failed;
        test("1 counter: increments on two replicas add up after merging both ways", () -> { Node a = f.make(1), b = f.make(2); for (int i = 0; i < 3; i++) a.inc(); b.inc(); b.inc(); both(a, b); return a.value() == 5 && b.value() == 5; });
        test("2 merging the same state twice changes nothing", () -> { Node a = f.make(1), b = f.make(2); a.inc(); a.inc(); b.inc(); a.merge(b); a.merge(b); return a.value() == 3; });
        test("3 PN-counter: decrements on another replica count", () -> { Node a = f.make(1), b = f.make(2); for (int i = 0; i < 5; i++) a.inc(); b.dec(); b.dec(); both(a, b); return a.value() == 3 && b.value() == 3; });
        test("4 each replica counts in its own slot", () -> { Node a = f.make(1), b = f.make(2); a.inc(); b.inc(); both(a, b); return a.value() == 2; });
        test("5 LWW: equal timestamps, the higher replica id wins on both sides", () -> { Node a = f.make(1), b = f.make(2); a.write("A", 5); b.write("B", 5); both(a, b); return "B".equals(a.read()) && "B".equals(b.read()); });
        test("6 LWW: a local write older than the held value is ignored", () -> { Node a = f.make(1), b = f.make(2); b.write("new", 9); a.merge(b); a.write("old", 3); b.merge(a); return "new".equals(a.read()) && "new".equals(b.read()); });
        test("7 OR-Set: add then remove at one replica, and the other replica agrees", () -> { Node a = f.make(1), b = f.make(2); a.add("x"); a.remove("x"); both(a, b); return !a.contains("x") && !b.contains("x"); });
        test("8 a re-add concurrent with a remove wins", () -> { Node a = f.make(1), b = f.make(2); a.add("x"); b.merge(a); a.remove("x"); b.add("x"); both(a, b); return a.contains("x") && b.contains("x"); });
        test("9 a remove removes only the adds it has seen", () -> { Node a = f.make(1), b = f.make(2); a.add("x"); b.add("x"); a.remove("x"); b.merge(a); a.merge(b); return a.contains("x") && b.contains("x"); });
        test("10 an old copy doesn't bring a removed element back", () -> { Node a = f.make(1), b = f.make(2); a.add("x"); b.merge(a); a.remove("x"); a.merge(b); return !a.contains("x"); });
        test("11 a remove made after a merge reaches the replica that added", () -> { Node a = f.make(1), b = f.make(2); a.add("x"); b.merge(a); b.remove("x"); a.merge(b); return !a.contains("x"); });
        test("12 no tombstones: 1,000 adds and removes leave nothing but the version vector", () -> { Node a = f.make(1); for (int i = 0; i < 1000; i++) a.add("e" + i); for (int i = 0; i < 1000; i++) a.remove("e" + i);
            Node b = f.make(2); b.merge(a); b.add("e7"); a.merge(b); return a.elements().equals(Set.of("e7")) && a.ctx.equals(Map.of(1, 1000, 2, 1)); });
        return failed == before;
    }

    // ---- the model check: every operation gets an id; replicas know sets of operation ids (merges take the union); the expected value is computed from that history alone ----
    record Op(int kind, int replica, String elem, long ts, Set<Integer> sawAdds) {}    // kind: 0 inc, 1 dec, 2 write, 3 add, 4 remove
    static long[] stats = new long[8];
    static String randomRun(Factory f, long seed, boolean count) {
        Random r = new Random(seed); int n = 2 + r.nextInt(3), elems = 1 + r.nextInt(6);
        Node[] rep = new Node[n]; List<Set<Integer>> know = new ArrayList<>(); long[] skew = new long[n];
        for (int i = 0; i < n; i++) { rep[i] = f.make(i + 1); know.add(new HashSet<>()); skew[i] = r.nextInt(3); }
        List<Op> ops = new ArrayList<>();
        try {
            for (int step = 1; step <= 200; step++) {
                int u = r.nextInt(100), a = r.nextInt(n); String e = "e" + r.nextInt(elems);
                if (u < 25) {                                                   // a one-way merge, a <- b
                    int b = (a + 1 + r.nextInt(n - 1)) % n; long ts0 = rep[a].regTs; int rr0 = rep[a].regRep; rep[a].merge(rep[b]); know.get(a).addAll(know.get(b));
                    if (rep[a].newer(ts0, rr0, rep[a].regTs, rep[a].regRep)) return "step " + step + ": a merge moved replica " + a + "'s register back";
                    String once = rep[a].state(); rep[a].merge(rep[b]); if (!rep[a].state().equals(once)) return "step " + step + ": merging the same state again changed replica " + a;
                    if (count) stats[0]++; continue;
                }
                Op op; long ts0 = rep[a].regTs; int rr0 = rep[a].regRep;
                if (u < 40) { rep[a].inc(); op = new Op(0, a, null, 0, null); }
                else if (u < 50) { rep[a].dec(); op = new Op(1, a, null, 0, null); }
                else if (u < 62) { long ts = step + skew[a]; rep[a].write("v" + step, ts); op = new Op(2, a, "v" + step, ts, null); }
                else if (u < 82) { rep[a].add(e); op = new Op(3, a, e, 0, null); }
                else { Set<Integer> saw = new HashSet<>(); for (int id : know.get(a)) if (ops.get(id).kind == 3 && ops.get(id).elem.equals(e)) saw.add(id); rep[a].remove(e); op = new Op(4, a, e, 0, saw); }
                if (rep[a].newer(ts0, rr0, rep[a].regTs, rep[a].regRep)) return "step " + step + ": replica " + a + "'s register went back to an older write";   // a state only moves forward
                know.get(a).add(ops.size()); ops.add(op); if (count) stats[1 + op.kind]++;
                if (step % 25 == 0 || step == 200) {                            // gossip until everyone has everything: two rounds of every ordered pair
                    for (int round = 0; round < 2; round++) for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) if (i != j) rep[i].merge(rep[j]);
                    Set<Integer> all = new HashSet<>(); for (Set<Integer> k : know) all.addAll(k); for (Set<Integer> k : know) k.addAll(all);   // after gossip every replica has seen every operation
                    Set<Integer> removedAdds = new HashSet<>(); for (Op o : ops) if (o.kind == 4) removedAdds.addAll(o.sawAdds);
                    long want = 0; String wv = null; long wts = -1; int wr = -1; TreeSet<String> ws = new TreeSet<>();
                    for (int id = 0; id < ops.size(); id++) { Op o = ops.get(id);
                        if (o.kind == 0) want++; else if (o.kind == 1) want--;
                        else if (o.kind == 2 && (o.ts > wts || (o.ts == wts && o.replica + 1 > wr))) { wv = o.elem; wts = o.ts; wr = o.replica + 1; }
                        else if (o.kind == 3 && !removedAdds.contains(id)) ws.add(o.elem); }       // an element is in the set if some add of it was seen by no remove
                    for (int i = 0; i < n; i++) {
                        if (!rep[i].state().equals(rep[0].state())) return "step " + step + ": replicas 0 and " + i + " differ after gossip";
                        if (rep[i].value() != want) return "step " + step + ": counter " + rep[i].value() + ", expected " + want;
                        if (!Objects.equals(rep[i].read(), wv)) return "step " + step + ": register " + rep[i].read() + ", expected " + wv;
                        if (!rep[i].elements().equals(ws)) return "step " + step + ": set " + rep[i].elements() + ", expected " + ws;
                    }
                    if (count) stats[6]++;
                }
            }
        } catch (RuntimeException ex) { return "threw " + ex.getClass().getSimpleName(); }
        if (count) { for (Node x : rep) stats[7] += x.entries.values().stream().mapToInt(Set::size).sum(); }
        return null;
    }

    // ---- the same set with tombstones: every add gets a unique tag, every removed tag is kept forever ----
    static class TombSet {
        final int id; int next; final Map<String, Set<Long>> tags = new HashMap<>(); final Set<Long> tomb = new HashSet<>();
        TombSet(int id) { this.id = id; }
        void add(String e) { tags.computeIfAbsent(e, k -> new HashSet<>()).add(dot(id, ++next)); }
        void remove(String e) { Set<Long> t = tags.get(e); if (t != null) tomb.addAll(t); }
        void merge(TombSet o) { for (var x : o.tags.entrySet()) tags.computeIfAbsent(x.getKey(), k -> new HashSet<>()).addAll(x.getValue()); tomb.addAll(o.tomb); }
        TreeSet<String> elements() { TreeSet<String> s = new TreeSet<>(); for (var x : tags.entrySet()) for (long t : x.getValue()) if (!tomb.contains(t)) { s.add(x.getKey()); break; } return s; }
        long stored() { long s = tomb.size(); for (Set<Long> t : tags.values()) s += t.size(); return s; }
    }
    static String churn(int ops, int elems, int mergeEvery, long seed) {         // the same random operations on both designs; returns sizes, and checks they agree
        Random r = new Random(seed); Node[] a = {new Node(1), new Node(2), new Node(3)}; TombSet[] b = {new TombSet(1), new TombSet(2), new TombSet(3)};
        for (int i = 1; i <= ops; i++) {
            int k = r.nextInt(3); String e = "e" + r.nextInt(elems);
            if (r.nextBoolean()) { a[k].add(e); b[k].add(e); } else { a[k].remove(e); b[k].remove(e); }
            if (i % mergeEvery == 0) { int x = r.nextInt(3), y = (x + 1 + r.nextInt(2)) % 3; a[x].merge(a[y]); b[x].merge(b[y]); }
        }
        for (int round = 0; round < 2; round++) for (int x = 0; x < 3; x++) for (int y = 0; y < 3; y++) if (x != y) { a[x].merge(a[y]); b[x].merge(b[y]); }
        if (!a[0].elements().equals(b[0].elements())) throw new AssertionError("designs disagree");
        long dots = a[0].entries.values().stream().mapToInt(Set::size).sum();
        return String.format("%,d live elements; dots and version vector: %,d dots + %d counters; tombstone set: %,d tags + %,d tombstones = %,d", a[0].elements().size(), dots, a[0].ctx.size(), b[0].stored() - b[0].tomb.size(), b[0].tomb.size(), b[0].stored());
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
            alone.append(String.format("  %-26s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first == null ? "-" : first.length() > 100 ? first.substring(0, 100) + "..." : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs against the operation history (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, true); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design                fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d one-way merges (each repeated to check idempotence), %,d increments, %,d decrements, %,d register writes, %,d adds, %,d removes; %,d full gossip checks; %,d dots stored at the end over all replicas%n",
            stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], stats[6], stats[7]);
        System.out.println("variants that look like bugs but give the same answers (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; suite(mu.getValue()); int fails = failed - fl; passed = ps; failed = fl;
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, false) != null) bad++;
            System.out.printf("  %-26s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad);
        }
        System.out.println("what each design stores after churn on 3 replicas (half adds, half removes, a one-way merge every 100 operations, then full gossip):");
        for (int[] c : new int[][]{{1_000, 10}, {10_000, 10}, {100_000, 10}, {100_000, 1_000}}) System.out.printf("  %,7d operations on %,5d elements: %s%n", c[0], c[1], churn(c[0], c[1], 100, 66));
    }
}
```

Real output (JDK 21):

```text
12 tests on the real design:
  PASS 1 counter: increments on two replicas add up after merging both ways
  PASS 2 merging the same state twice changes nothing
  PASS 3 PN-counter: decrements on another replica count
  PASS 4 each replica counts in its own slot
  PASS 5 LWW: equal timestamps, the higher replica id wins on both sides
  PASS 6 LWW: a local write older than the held value is ignored
  PASS 7 OR-Set: add then remove at one replica, and the other replica agrees
  PASS 8 a re-add concurrent with a remove wins
  PASS 9 a remove removes only the adds it has seen
  PASS 10 an old copy doesn't bring a removed element back
  PASS 11 a remove made after a merge reaches the replica that added
  PASS 12 no tombstones: 1,000 adds and removes leave nothing but the version vector
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  counter merge sums slots: killed (3 failing tests)
  value ignores decrements: killed (1 failing test)
  everyone counts in slot 0: killed (3 failing tests)
  LWW tie keeps mine: killed (1 failing test)
  LWW write doesn't compare: killed (1 failing test)
  re-add keeps the old dot: killed (1 failing test)
  seen dots come back: killed (1 failing test)
  unseen dots dropped: killed (1 failing test)
  version vector by min: killed (2 failing tests)
  add reuses the last dot: killed (3 failing tests)
  seen means < not <=: killed (2 failing tests)
  11/11 mutants killed
random runs against the operation history (no hand-written test):
  counter merge sums slots   fails 2,000 of 2,000 random runs; first: seed 1: step 25: counter -3, expected -1
  value ignores decrements   fails 2,000 of 2,000 random runs; first: seed 1: step 25: counter 0, expected -1
  everyone counts in slot 0  fails 1,997 of 2,000 random runs; first: seed 1: step 50: counter 1, expected 2
  LWW tie keeps mine         fails   236 of 2,000 random runs; first: seed 8: step 150: register v149, expected v150
  LWW write doesn't compare  fails    46 of 2,000 random runs; first: seed 4: step 151: replica 0's register went back to an older write
  re-add keeps the old dot   fails 1,606 of 2,000 random runs; first: seed 1: step 100: set [e0, e1], expected [e0, e1, e4]
  seen dots come back        fails 1,590 of 2,000 random runs; first: seed 1: step 100: set [e0, e1, e2, e4], expected [e0, e1, e4]
  unseen dots dropped        fails 1,985 of 2,000 random runs; first: seed 1: step 25: set [e4], expected [e0, e4]
  version vector by min      fails 1,930 of 2,000 random runs; first: seed 1: step 22: merging the same state again changed replica 1
  add reuses the last dot    fails 2,000 of 2,000 random runs; first: seed 1: step 25: set [], expected [e0, e4]
  seen means < not <=        fails 1,676 of 2,000 random runs; first: seed 1: step 100: set [e0, e1, e2, e4], expected [e0, e1, e4]
  real design                fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 100,032 one-way merges (each repeated to check idempotence), 59,552 increments, 40,431 decrements, 47,568 register writes, 79,610 adds, 72,807 removes; 12,078 full gossip checks; 17,185 dots stored at the end over all replicas
variants that look like bugs but give the same answers (so not counted as mutants):
  remove leaves an empty set 0 failing tests, fails 0 of 2,000 random runs
  merge visits theirs first  0 failing tests, fails 0 of 2,000 random runs
what each design stores after churn on 3 replicas (half adds, half removes, a one-way merge every 100 operations, then full gossip):
    1,000 operations on    10 elements: 9 live elements; dots and version vector: 14 dots + 3 counters; tombstone set: 511 tags + 475 tombstones = 986
   10,000 operations on    10 elements: 8 live elements; dots and version vector: 15 dots + 3 counters; tombstone set: 5,048 tags + 5,023 tombstones = 10,071
  100,000 operations on    10 elements: 10 live elements; dots and version vector: 17 dots + 3 counters; tombstone set: 49,931 tags + 49,892 tombstones = 99,823
  100,000 operations on 1,000 elements: 570 live elements; dots and version vector: 647 dots + 3 counters; tombstone set: 49,931 tags + 48,747 tombstones = 98,678
```

What the output says:
- **Every mutant is caught twice:** by the 12 tests and by the model check. The counter mutants fail nearly every run (1,997 to 2,000), because every run counts. "LWW tie keeps mine" fails 236 runs: it needs two replicas to write the register at the same timestamp, with that tie deciding the newest write at a check. "LWW write doesn't compare" fails 46: it needs a replica to hold a newer value from elsewhere when it writes an older one, and it is caught only by the "never backwards" rule.
- **The real design fails none,** over 100,032 merges, 79,610 adds and 72,807 removes; at the end the replicas stored 17,185 dots in all.
- **The two harmless variants:** leaving an empty dot set after a remove (with `elements()` skipping it) and visiting the other side's elements first passed every test and every run.
- **Size:** after 100,000 operations on 1,000 elements, the dot design stored 647 dots for 570 live elements plus 3 version-vector counters; the tombstone set stored 49,931 tags and 48,747 tombstones (98,678 in all). With 10 elements the dots stayed at 14 to 17 while the tombstone set grew with the operations (986, 10,071, 99,823). There are more dots than live elements when concurrent adds of one element are both kept until one replica sees both.

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the design leans on.
>
> **Picture:** the notebook keepers' tools.

- **A dot packed in a `long`:** `(replica << 32) | counter`; `>>> 32` and a cast to `int` take it apart. One object less per dot, and `Long` equality compares both parts.
- **`Map.merge(key, value, Math::max)`:** the counter merge in one call per slot; `Long::sum` there is exactly the mutant.
- **`TreeMap` and `TreeSet`:** sorted, so `state()` prints the same text for equal states, which the checks compare.
- **`Set.of()` as a default:** an immutable empty set for "this side has no dots for e"; never added to, so it is safe.
- **`record Op`:** immutable history entries for the model check.
- **`Random(seed)`:** every run of the check is reproducible from its seed (the output names the first failing seed of each mutant).

## 9. Dry run of two tests
> **In one line:** a concurrent re-add that must win, and an old copy that must not bring a removed element back.
>
> **Picture:** following two notebooks through two copies.

**Test 8 (a re-add concurrent with a remove wins):** `a.add("x")` makes dot (1,1), ctx {1:1}. `b.merge(a)`: b gets x with (1,1), ctx {1:1}. `a.remove("x")`: a drops x, keeps ctx {1:1}. `b.add("x")`: a new dot (2,1) replaces (1,1) on b, ctx {1:1, 2:1}. `a.merge(b)`: b's dot (2,1) is not in a's ctx (a has seen nothing of replica 2), so a keeps it: x is back on a, as add-wins requires. `b.merge(a)`: both now hold (2,1), so it is kept. The mutant that keeps the old dot on re-add leaves b with (1,1), which a's ctx has seen: a drops it, then b drops it, and x is gone.

**Test 10 (an old copy doesn't bring a removed element back):** `a.add("x")` (1,1); `b.merge(a)`; `a.remove("x")`; `a.merge(b)`: b has (1,1) and a doesn't; a's ctx {1:1} has seen it, so a removed it, and the merge drops it. The mutant that keeps seen dots puts x back, and with `<` instead of `<=`, (1,1) doesn't count as seen by ctx 1, so x comes back too.

## 10. Concurrency and time: the cost of tombstones, timed
> **In one line:** the tombstone set is cheaper at first and then pays for everything it remembers on every merge.
>
> **Picture:** two notebooks: one where crossed-out lines are erased, one where they are kept forever and copied every time.

```java
import java.util.*;

public class CrdtTimed {                                                        // the same churn on both OR-Set designs, timed: merges get slower as tombstones pile up
    public static void main(String[] args) {
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is reported
            for (int ops : new int[]{20_000, 200_000}) {
                Random r = new Random(66); int E = 1_000, every = 100; String[] names = new String[E]; for (int i = 0; i < E; i++) names[i] = "e" + i;
                int[] k = new int[ops], e = new int[ops]; boolean[] add = new boolean[ops]; int[] mx = new int[ops / every], my = new int[ops / every];
                for (int i = 0; i < ops; i++) { k[i] = r.nextInt(3); e[i] = r.nextInt(E); add[i] = r.nextBoolean(); }
                for (int i = 0; i < ops / every; i++) { mx[i] = r.nextInt(3); my[i] = (mx[i] + 1 + r.nextInt(2)) % 3; }
                long t0 = System.nanoTime(); CrdtLab.Node[] a = {new CrdtLab.Node(1), new CrdtLab.Node(2), new CrdtLab.Node(3)};
                for (int i = 0; i < ops; i++) { if (add[i]) a[k[i]].add(names[e[i]]); else a[k[i]].remove(names[e[i]]); if ((i + 1) % every == 0) a[mx[i / every]].merge(a[my[i / every]]); }
                double dotsMs = (System.nanoTime() - t0) / 1e6;
                t0 = System.nanoTime(); CrdtLab.TombSet[] b = {new CrdtLab.TombSet(1), new CrdtLab.TombSet(2), new CrdtLab.TombSet(3)};
                for (int i = 0; i < ops; i++) { if (add[i]) b[k[i]].add(names[e[i]]); else b[k[i]].remove(names[e[i]]); if ((i + 1) % every == 0) b[mx[i / every]].merge(b[my[i / every]]); }
                double tombMs = (System.nanoTime() - t0) / 1e6;
                boolean same = true; for (int x = 0; x < 3; x++) same &= a[x].elements().equals(b[x].elements());
                if (round == 1) System.out.printf("%,7d operations on 1,000 elements, 3 replicas, a merge every 100: dots %,.1f ms, tombstones %,.1f ms (%.1f times as long); the same elements on every replica: %b%n", ops, dotsMs, tombMs, tombMs / dotsMs, same);
            }
        }
    }
}
```

Real output (JDK 21):

```text
 20,000 operations on 1,000 elements, 3 replicas, a merge every 100: dots 63.6 ms, tombstones 43.3 ms (0.7 times as long); the same elements on every replica: true
200,000 operations on 1,000 elements, 3 replicas, a merge every 100: dots 615.7 ms, tombstones 6,664.7 ms (10.8 times as long); the same elements on every replica: true
```

Over 7 runs: 20,000 operations took 58.7–65.6 ms with dots and 40.0–44.0 ms with tombstones (the tombstone set was the faster one in every run: its operations are simpler, and it has not grown yet); 200,000 operations took 559–702 ms with dots and 6,665–7,318 ms with tombstones, at least 10 times as long. Every merge of the tombstone set copies all tags and tombstones seen so far, so its cost per merge grows with the history; the dot set's merge grows only with the live elements.

**Concurrency in a real replica:** each replica's state is changed by its own operations and by merges, so a replica serialises them (one thread or one lock per replica); between replicas there is no locking at all, which is the point. Merges are usually sent as **deltas** (only what changed since the last exchange), as section 11 says.

## 11. Extensibility: likely follow-ups
> **In one line:** what changes when the interviewer pushes further.
>
> **Picture:** the notebook keepers' next requests.

- **Delta-state CRDTs:** send only the part of the state an operation changed (a dot and an entry, a counter slot), and merge deltas with the same join; this keeps network traffic small (as I know the work of Almeida, Shoker and Baquero).
- **Garbage collection of replicas that left:** their version-vector entries and counter slots stay forever unless the remaining replicas agree to fold them (that needs coordination).
- **Maps and nested types:** a map of CRDTs, with the same dots deciding when a key is removed (as I know Riak's maps).
- **Text and lists:** sequence CRDTs (RGA, Logoot, as used in collaborative editors such as Automerge and Yjs, as I know them) order inserts by unique ids.
- **Invariants:** "stock never below zero" can't be guaranteed without coordination; split the stock into per-replica quotas (escrow), much like the budget leases of system design Day 65.
- **Remove-wins** instead of add-wins, if the application prefers removes.

## 12. Common mistakes
> **In one line:** the ways CRDTs usually go wrong.
>
> **Picture:** the notebook keepers' list of past blunders.

1. One shared counter merged by max or by sum.
2. Summing slots on merge: every retry counts again.
3. Decrementing in the increment slot.
4. LWW without a replica tie-break.
5. A local write that overwrites a newer value.
6. Reusing a tag for a re-add.
7. Removing by value without knowing which adds were seen.
8. Merging version vectors by min, or treating the last seen dot as unseen.
9. Dropping dots the other side has never seen.
10. Keeping tombstones forever "to be safe": the state grows with every remove.
11. Expecting a CRDT to keep an invariant like "not below zero".
12. Testing merges in one order only: test both orders, repeats and three-way groupings.

## 13. Every-corner checklist
> **In one line:** what to cover before calling the design done.
>
> **Picture:** the notebook keepers' checklist.

- [ ] Merge: idempotent, commutative, associative (test repeats and both orders).
- [ ] Counter: one slot per replica, max per slot, P and N halves.
- [ ] Register: total order (timestamp, replica); local writes compared too.
- [ ] Set semantics: add-wins or remove-wins, said out loud.
- [ ] Dots: unique per add; a re-add gets a new one.
- [ ] Version vector: max on merge; "seen" is counter ≤ entry.
- [ ] State size: live data plus one entry per replica; no unbounded tombstones.
- [ ] Monotonic reads on one replica.
- [ ] Transport: full state or deltas; retries are harmless.
- [ ] Replicas joining and leaving: ids never reused.

## 14. Interview questions with answers
> **In one line:** short answers worth knowing by heart.
>
> **Picture:** the notebook keepers' rehearsal cards.

1. **What makes a state-based CRDT converge?** A merge that is commutative, associative and idempotent, and updates that only move the state up; then any delivery order, duplicates included, gives the same result.
2. **Why can't a counter be one number?** Merging two numbers by max loses increments and by sum double-counts on retries; one slot per replica with max per slot is exact.
3. **How do you support decrements?** A PN-counter: a grow-only counter for increments and one for decrements.
4. **What does LWW lose?** Concurrent writes: one silently wins; and a replica with a fast clock wins against later writes from others.
5. **Add-wins: what does it mean?** If an add and a remove of the same element are concurrent, the element stays; a remove only removes the adds it has seen.
6. **Why a dot per add?** So a remove can name exactly the adds it saw, and a new add can't be confused with an old one.
7. **How do you avoid tombstones?** Keep a version vector: a dot that the vector covers but the entries lack was removed; here 100,000 operations left 647 dots and 3 counters against 98,678 entries in a tombstone set.
8. **Why is "seen" counter ≤ ctx?** Merges send whole states, so seeing r's dot c means having seen r's dots 1..c; `<` would treat the last as unseen.
9. **CRDT or consensus?** CRDTs for availability and offline writes where merging is meaningful (counters, sets, documents); consensus for invariants and uniqueness (a balance, a username).
10. **How would you test a CRDT?** Random operations and merges on several replicas against an independent model of the history, plus repeated merges, both orders and three-way groupings.
11. **What does a merge cost?** Full state: proportional to the state; deltas: proportional to the change.
12. **What about replicas that leave?** Their slots and vector entries stay unless the others coordinate to fold them.

## 15. Scenario-based questions
> **In one line:** situations, and what I'd do.
>
> **Picture:** the notebook keepers' worst days.

1. **Like counts jumped after a network retry storm.** The merge summed slots or the counter was one number; use one slot per replica merged by max.
2. **A removed item reappears in a shopping cart after a phone comes back online.** The set compares by value or merges without a causal context; use dots and a version vector (or say it is add-wins by design, if the phone's add was concurrent).
3. **Two users edit a profile field at the same second and different people see different values forever.** LWW without a replica tie-break.
4. **The set's storage grows every day although it holds few items.** Tombstones that are never collected; switch to the dot design or garbage-collect with coordination.
5. **Stock went negative after a regional partition.** A CRDT counter can't enforce "≥ 0"; split the stock into per-region quotas, or take the decrement through consensus.

## 16. Quick revision
> **In one line:** the design on one card.
>
> **Picture:** the notebook keepers' pocket card.

- Merge = join: idempotent, commutative, associative; states only grow.
- Counter: slot per replica, max per slot; PN = two counters.
- Register: highest (timestamp, replica) wins; ignore older local writes.
- OR-Set: a dot per add; remove drops the dots; the version vector remembers them.
- Merge a dot: keep if both have it, or if the side without it has never seen it.
- No tombstones: live dots + one counter per replica.
- **Practice:** [Day 66 practice problems](day-66-practice-problems.md): six change requests with model answers (A1–A6) and six Java problems checked against Python (C1–C6).
