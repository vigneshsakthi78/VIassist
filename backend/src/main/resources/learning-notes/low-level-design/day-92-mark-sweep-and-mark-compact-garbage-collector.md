# Day 92: Design a Mark-Sweep and Mark-Compact Garbage Collector (on a simulated heap: objects laid out in one `int[]`, each with a 3-word header; **mark** everything reachable from the roots with an explicit stack, then either **sweep** the dead objects onto a free list or **slide** the live ones down with the three-pass Lisp2 compaction, rewriting every pointer through a forwarding address)

**Goal:**
- Design a tiny **garbage collector** over a heap of `n` words: `alloc(fields)` returns an address or −1, the program ("mutator") keeps pointers in **root slots** and in object fields, and `collect(compact)` frees everything it can no longer reach.
- Get the details right:
  - **Layout:** an object is `[fields | mark/forwarding | class word | field 0 … field k−1]`; a free chunk is one word `−length` followed by junk, so the whole heap can be **walked** from address 0 by sizes.
  - **Mark:** shade the roots, then pop an object, shade its unmarked children, repeat; mark when *pushing*, so cycles end and nothing is pushed twice.
  - **Sweep:** walk the heap; unmarked objects become free, neighbouring free words merge into one chunk, survivors' marks are cleared for next time.
  - **Compact (Lisp2):** pass 1 gives each live object its new address (in its mark word); pass 2 rewrites roots and fields to the new addresses; pass 3 slides objects down; the rest of the heap is one free chunk.
  - **Allocation policy:** first fit on the free list; if nothing fits, mark-sweep and retry; if still nothing, mark-compact and retry; only then say "out of memory".
- Know what interviewers probe: reachability vs reference counting, why cycles are a problem only for counting, tri-colour marking, why compaction needs forwarding addresses, fragmentation, stop-the-world pauses and what HotSpot's collectors do.
- Ready for: "Implement a simple garbage collector", "How does mark-and-sweep work?", "Why does Java not leak cycles?", "What is compaction and why is it needed?", "Design memory management for a scripting language", "What happens in a full GC?".

**Run:** `javac GcLab.java && java GcLab` on JDK 21 (about 2 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, and the real design's 2,000 random runs). The timed part uses the lab's classes: `javac GcLab.java GcTimed.java && java GcTimed` (about 5 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. The heap is a plain `int[]`; no real memory is managed and the JVM's own collector is untouched. What I say about HotSpot, Go, CPython, V8 and Lisp history is as I know it.
- `GcLab` printed the same output on 6 runs (md5 `9b83d74a`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **The model** knows nothing about addresses, words, marks, free chunks or forwarding: it is a `HashMap` from object id to an array of field ids, plus the root ids. "Live" means "reachable from the roots by a graph search"; an allocation succeeds if the live objects plus the new one fit in `n` words.
  - **Each random run** builds a heap of 30 to 179 words with 1 to 4 root slots, then does 80 random steps: allocate an object of 0–4 fields into a root slot, point a field of a live object at another live object or at null, clear a root, copy a pointer into a root, or ask for a collection (sweeping or compacting, half each).
  - **After every step** both must agree on whether the allocation succeeded and on the reachable graph (root ids, then every reachable object's field ids), and the heap must pass its invariants: the walk ends exactly at `n`, the free list equals the free chunks in the heap, no two free chunks touch, no mark is left set, every pointer names an object start. **After every collection the heap's used words must equal the model's live words** exactly: nothing live freed, nothing dead kept.
  - 2,000 runs did 63,713 allocations (34 refused, rightly), set 35,026 fields and asked for 16,084 collections (8,119 compacting); allocations also triggered collections of their own.
- `GcTimed` checks after every sweep and every compaction that the heap passes its invariants and that the used words equal the live words. Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **Single-threaded and stop-the-world.** The mutator waits while the collector runs; section 11 covers incremental and concurrent marking.
  - **Every field is a pointer.** Real objects also hold numbers; the collector then needs a **map** of which words are pointers (HotSpot's oop maps, as I know them).
  - **The class word holds a serial id** so the checks can tell objects apart; in a real VM it points at the class.
  - **Roots are a small array.** Real roots are thread stacks, registers, static fields and JNI handles.
- **Things I changed after a run:**
  - **Tests 4 and 11 failed in the first run, and the design was right both times.** Test 4 expected the surviving cycle at address 16, but four 1-field objects take 4 words each, so it sits at 8; I fixed the expected layout. Test 11 meant to force a compaction, but the object it unrooted was next to an existing hole, so the sweep alone made room (two holes merged). I rebuilt the test so the holes are separated by live objects; now it reaches compaction, and its last allocation fails as it should.
  - **`GcTimed`'s first JVM figure was 3,702 million allocations a second:** the arrays never left the loop, so HotSpot's escape analysis removed them (as I read it). Each array is now stored in a 1,024-slot ring, and the figure fell to about 100 million. I also print the number of compactions instead of claiming there were none.
  - The md5 above is from after these changes.
- **What the runs showed:**
  - **Marking costs per live object; sweeping per heap word.** On a 4 MiB heap, mark took 15.2–16.6 ns per live object at 90% live and 29.9–43.5 at 10%; sweep 1.86–2.16 ns per heap word at 10% live and 4.37–4.96 at 50%.
  - **Mark + compact** took 36.3–38.0 ns per live object at 90% live (6.2–6.5 ms) and 152.3–192.3 at 10% (2.9–3.7 ms): compaction walks the whole heap three times, however little is live.
  - **Allocation:** this heap, first fit plus sweeps, did 36.8–41.9 million small objects a second; the JVM's own `new int[4..7]` did 99.7–131.2.
- It builds on Day 51 (MVCC store: versions that must be garbage-collected), Day 56 (buffer pool manager), Day 87 (Bitcask: merging away dead records) and Day 91 (buddy allocator: free lists and fragmentation); Backend Day 33 covers the JVM's real collectors.

---

## 1. Words you need today
> **In one line:** heap, word, object, header, field (pointer), null, root, reachable, live, garbage, mutator, collector, mark, sweep, compact, free list, first fit, fragmentation, forwarding address, tri-colour, stop-the-world, live ratio.
>
> **Picture:** a toy room after a party. The roots are the toys children are holding; anything tied to a held toy by a string is still wanted. Mark: follow every string and put a sticker on each toy. Sweep: put every toy without a sticker in the bin and note the empty floor spots. Compact: push all kept toys to one wall, so the free floor is one big space.

- **Heap:** the memory where objects live; here an `int[]` of `n` **words** (one `int` each; 1,048,576 words = 4 MiB in `GcTimed`).
- **Object:** a run of words: a **header** of 3 words, then its **fields**.
  - **Header word 0:** the number of fields k (≥ 0). For a free chunk it holds `−length` instead, which is how the walk tells the two apart.
  - **Header word 1, the mark word:** 0 = not marked; during marking 1; during compaction "new address + 1" (the **forwarding address**).
  - **Header word 2, the class word:** a real VM points it at the object's class; here a serial id (1, 2, 3 …) so tests can name objects (`#3`).
- **Field (pointer):** a word holding another object's address, or **null** (−1 here, `NIL`).
- **Root:** a pointer the program holds outside the heap (a local variable, a static field); here `heap.roots[]`.
- **Reachable / live:** there is a path of pointers from some root to the object. **Garbage:** not reachable; the program can never use it again, so its words may be reused.
- **Mutator:** the program that allocates and changes pointers. **Collector:** the code that finds garbage.
- **Mark phase:** find every reachable object and set its mark. **Sweep phase:** walk the heap, free the unmarked. **Compaction:** move the live objects together so free space is one block.
- **Free list:** the free chunks, here a `TreeMap` from address to length, in address order. **First fit:** take the lowest-address chunk that is big enough, split off the rest.
- **Fragmentation:** free words scattered in chunks too small for a request; 30 free words in ten 3-word holes can't hold one 4-word object.
- **Tri-colour:** **white** = not reached yet, **grey** = reached but its fields not scanned (on the stack), **black** = reached and scanned.
- **Stop-the-world (STW):** the mutator is paused for the whole collection. **Pause time** is how long that takes.
- **Live ratio:** live words ÷ heap words (10%, 50%, 90% in `GcTimed`).
- **Lisp2:** the name of the three-pass sliding compaction used here, after the Lisp 2 system of the 1960s (as I know the history).

## 2. Requirements
> **In one line:** allocate, keep everything reachable, free everything else, and make room by compacting when the free space is in pieces.
>
> **Picture:** the toy-room rules.

- **Functional:** `new Heap(words, rootSlots)`; `int alloc(int fields)` (address or −1); `get(obj, j)` / `set(obj, j, target)`; `roots[i]`; `collect(boolean compact)`.
- **Guarantees:**
  - **A fresh heap is one free chunk; alloc takes the lowest address and splits the rest off** (test 1).
  - **Anything reachable survives:** through a chain of fields (test 2), from any root slot including the last (test 5), through any field including the last (test 6).
  - **Anything unreachable is freed,** and neighbouring free words become one chunk (test 3); an unreachable cycle is freed and a reachable one survives (test 4).
  - **Marks are cleared** after a collection, so the next collection frees what died in between (test 7); the last object in the heap is swept too (test 8).
  - **Compaction slides survivors down in order,** leaving one free chunk on top (test 9), and **rewrites roots and fields** while leaving nulls alone (test 10).
  - **An exact fit is used; when nothing fits, alloc sweeps, then compacts, and fails only when live data leaves no room** (test 11).
  - **Overlapping moves keep contents,** and a collection after a compaction still sees everything live (test 12).
- **Not required today:** threads, incremental or concurrent collection, generations, finalizers, weak references, non-pointer data.

## 3. Entities and responsibilities
> **In one line:** the heap (allocator + collector), a model, and the test machinery.
>
> **Picture:** the toy room, an inspector with a list of who holds what, and a day of children playing.

- **`Heap`:** `w` (the words), `n`, `roots`, `free` (`TreeMap` address → length), `nextId`, counters; `alloc`, `fit`, `get`, `set`, `collect`, `mark`, `sweep`, `compact`; for tests `layout`, `check`, `graph`, `usedWords`, `liveWords`, `addrOf`.
- **`Model`:** ids → field-id arrays and root ids; `reachable`, `liveWords`, `alloc`, `graph`.
- **The test machinery:** `suite()` (12 tests), `failsOf(mutant)`, `run(seed)` (one random run against the model).

## 4. The flow
> **In one line:** allocate by first fit; when that fails, mark from the roots, then sweep or compact, and try again.
>
> **Picture:** look for a free floor spot; if none, put stickers on wanted toys, bin the rest, and if the spots are still too small, push everything to one wall.

1. **Alloc(k):** need = 3 + k words. If need > n, return −1. First fit: the lowest chunk with length ≥ need; take it, put the remainder (if any) back as a chunk. Write the header (k, mark 0, next id) and set every field to null.
2. **No fit:** `collect(false)` (mark + sweep), fit again; still none: `collect(true)` (mark + compact), fit again; still none: −1.
3. **Mark:** for each root that isn't null and isn't marked, mark it and push it (grey). While the stack isn't empty: pop (it turns black); for each field that isn't null and points at an unmarked object, mark it and push it.
4. **Sweep:** walk `a = 0, a += size`: an unmarked object or a free chunk extends the current free run; a marked object ends the run (store it as one chunk) and gets its mark cleared. A run reaching the end of the heap is stored too.
5. **Compact pass 1:** `to = 0`; walk; for each marked object, mark word = `to + 1`, `to += size`.
6. **Compact pass 2:** each non-null root becomes `w[root + 1] − 1`; walk again, and each non-null field of a marked object becomes `w[field + 1] − 1`.
7. **Compact pass 3:** walk; read the size first, then for each marked object copy its words to `w[a + 1] − 1` and set the mark word of the copy to 0.
8. **After compaction:** the free list is one chunk `[to, n)` (none if `to = n`).

## 5. APIs
> **In one line:** a constructor, alloc, field access, roots and collect.
>
> **Picture:** the toy room's rule board.

- `Heap(int words, int rootSlots)`: `IllegalArgumentException` if `words < 3` or no root slot.
- `int alloc(int fields)`: the address, or −1; `IllegalArgumentException` for `fields < 0`. May run one or two collections.
- `int get(int obj, int j)`, `void set(int obj, int j, int target)`: `IllegalArgumentException` if `obj` isn't an object or `j` is out of range. `target` is an address or −1.
- `int[] roots`: the mutator writes addresses here; compaction rewrites them.
- `void collect(boolean compact)`: one full stop-the-world collection.
- **Rule for callers:** after any call that may collect (`alloc`, `collect`), addresses held anywhere except the roots and fields are stale, because compaction moves objects. In a real VM the compiler arranges that every live pointer is in a root the GC can see and rewrite (as I know it, at **safepoints**).

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random runs failed (of 2,000).
>
> **Picture:** the toy room's rule card.

1. **Scan every root slot.** Skipping the last one frees objects the program still holds (11 tests, 1,984 runs).
2. **Scan every field.** Skipping the last field frees objects reachable only through it (5 tests, 486 runs).
3. **Clear survivors' marks after the sweep.** Left set, the next mark treats them as already done and never scans their fields, so their new children are freed while in use (7 tests, 1,973 runs).
4. **Sweep the whole heap, to the last object** (1 test, 79 runs: only runs whose last object happened to die).
5. **Merge neighbouring free words into one chunk.** Otherwise two 3-word holes can't hold a 6-word object, and the free list no longer describes the heap's runs (4 tests, 1,921 runs).
6. **Split a chunk on allocation.** Handing out the whole chunk loses the remainder, and the heap can no longer be walked (12 tests, 2,000 runs).
7. **A chunk that fits exactly is a fit** (`≥`, not `>`) (2 tests, 10 runs). Random runs rarely notice: after the fallback compaction, the one free chunk must be exactly the requested size.
8. **Forwarding addresses count the whole object, header included.** Counting only fields makes later objects overlap earlier ones (4 tests, 1,940 runs).
9. **Compaction rewrites the roots.** Otherwise the program's roots point into the middle of other objects (4 tests, 1,908 runs).
10. **Null stays null.** "Forwarding" −1 reads the word at address 0 and writes junk into the field (2 tests, 1,267 runs).
11. **Copy each object first word first** (or with an overlap-safe copy). An object moved down by less than its own size overlaps its old place; copying from the top overwrites words not yet copied (2 tests, 725 runs).
12. **Reset the mark word of a moved object.** Leaving the forwarding address there looks like "already marked" to the next collection, which then never scans the object's fields (4 tests, 1,940 runs).

**Where these collectors lose, by design:**
- **Mark-sweep** never moves objects, so free space stays in pieces and allocation has to search a free list.
- **Mark-compact** fixes that, but walks the whole heap three times and touches every live word.
- **Both stop the world,** for a time that grows with the live data (mark) or the whole heap (sweep, compact).
- That's why production collectors add generations, copying, and concurrent marking (section 11).

## 7. The full program
> **In one line:** the heap, the collector, the model, the tests and the random runs, in one file.
>
> **Picture:** the toy room, the inspector's list and a day of play.

```java
import java.util.*;
import java.util.function.*;

public class GcLab {                                                            // Day 92: a mark-sweep and mark-compact garbage collector on a simulated heap (an int[] of words)
    static String BUG = "";                                                     // the planted bugs: each name turns one rule off
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static final String LASTROOT = "the last root slot is not scanned", MARKLAST = "mark skips an object's last field",
        KEEPMARKS = "sweep leaves the mark bits of survivors set", SWEEPLAST = "sweep never frees the last object in the heap",
        NOCOAL = "sweep doesn't merge neighbouring free chunks", NOSPLIT = "alloc hands out a whole chunk without splitting off the rest",
        EXACT = "alloc skips a chunk that fits exactly", FWDNOHDR = "forwarding addresses forget the header words",
        ROOTSTALE = "compaction doesn't update the roots", FWDNULL = "compaction 'forwards' null fields too",
        COPYBACK = "an object is copied last word first", FWDLEFT = "a moved object keeps its forwarding word as a mark";
    static final String[] MUTANTS = {LASTROOT, MARKLAST, KEEPMARKS, SWEEPLAST, NOCOAL, NOSPLIT, EXACT, FWDNOHDR, ROOTSTALE, FWDNULL, COPYBACK, FWDLEFT};

    static final int HDR = 3, NIL = -1;                                         // header words: [0] fields (or -words of a free chunk), [1] mark / forwarding, [2] class word (here: a serial id)

    /** the design: objects laid out in one int[]; a free list of chunks (address order, for first fit); roots held by the "mutator" */
    static final class Heap {
        final int n; final int[] w; final int[] roots; final TreeMap<Integer, Integer> free = new TreeMap<>();
        int nextId = 1; long collections, compactions, maxStack;
        Heap(int words, int rootSlots) {
            if (words < HDR || rootSlots < 1) throw new IllegalArgumentException("heap " + words + " words, " + rootSlots + " roots");
            n = words; w = new int[words]; roots = new int[rootSlots]; Arrays.fill(roots, NIL); setFree(0, n);
        }
        void setFree(int a, int len) { w[a] = -len; free.put(a, len); }      // a free chunk: header = -length, so the heap can be walked
        int sizeAt(int a) { return w[a] < 0 ? -w[a] : HDR + w[a]; }
        boolean isObj(int a) { return w[a] >= 0; }

        /** allocate an object with nf pointer fields (all null); if nothing fits: mark-sweep, then mark-compact, then give up (-1) */
        int alloc(int nf) {
            if (nf < 0) throw new IllegalArgumentException("fields " + nf);
            int need = HDR + nf; if (need > n) return NIL;
            int a = fit(need);
            if (a < 0) { collect(false); a = fit(need); }
            if (a < 0) { collect(true); a = fit(need); }
            if (a < 0) return NIL;
            w[a] = nf; w[a + 1] = 0; w[a + 2] = nextId++;
            for (int j = 0; j < nf; j++) w[a + HDR + j] = NIL;
            return a;
        }
        int fit(int need) {                                                     // first fit: the lowest-address chunk that is big enough
            for (Map.Entry<Integer, Integer> e : free.entrySet()) {
                int a = e.getKey(), len = e.getValue();
                if (bug(EXACT) ? len > need : len >= need) {
                    free.remove(a);
                    if (len > need && !bug(NOSPLIT)) setFree(a + need, len - need);   // the rest stays free
                    return a;
                }
            }
            return NIL;
        }
        int get(int obj, int j) { checkField(obj, j); return w[obj + HDR + j]; }
        void set(int obj, int j, int target) { checkField(obj, j); w[obj + HDR + j] = target; }
        void checkField(int obj, int j) { if (obj < 0 || obj >= n || !isObj(obj) || j < 0 || j >= w[obj]) throw new IllegalArgumentException("no field " + j + " at " + obj); }

        void collect(boolean compact) { collections++; mark(); if (compact) { compactions++; compact(); } else sweep(); }

        /** mark: tri-colour with an explicit stack; white = mark 0, grey = marked and on the stack, black = marked and its fields scanned */
        void mark() {
            int[] stack = new int[n / HDR + 1]; int sp = 0;
            int r = bug(LASTROOT) ? roots.length - 1 : roots.length;
            for (int i = 0; i < r; i++) { int a = roots[i]; if (a != NIL && w[a + 1] == 0) { w[a + 1] = 1; stack[sp++] = a; } }   // shade the roots grey
            maxStack = Math.max(maxStack, sp);
            while (sp > 0) {
                int a = stack[--sp]; int lim = bug(MARKLAST) ? w[a] - 1 : w[a];                // pop a grey object; it turns black
                for (int j = 0; j < lim; j++) { int c = w[a + HDR + j]; if (c != NIL && w[c + 1] == 0) { w[c + 1] = 1; stack[sp++] = c; } }   // mark when pushing, so each object is pushed once
                maxStack = Math.max(maxStack, sp);
            }
        }
        /** sweep: walk the heap; unmarked objects become free, neighbouring free words merge into one chunk, survivors' marks are cleared */
        long sweep() {
            free.clear(); long freed = 0; int run = -1;
            for (int a = 0; a < n; ) {
                int size = sizeAt(a); boolean dead = !isObj(a) || w[a + 1] == 0;
                if (bug(SWEEPLAST) && isObj(a) && a + size == n) dead = false;
                if (dead) { if (isObj(a)) freed += size; if (run < 0) run = a; if (bug(NOCOAL)) { setFree(run, a + size - run); run = -1; } }
                else { if (!bug(KEEPMARKS)) w[a + 1] = 0; if (run >= 0) { setFree(run, a - run); run = -1; } }
                a += size;
            }
            if (run >= 0) setFree(run, n - run);
            return freed;
        }
        /** Lisp2 sliding compaction, three passes over the heap after marking */
        void compact() {
            int to = 0;
            for (int a = 0; a < n; a += sizeAt(a))                              // pass 1: each live object's new address goes in its mark word (+1, so 0 still means "dead")
                if (isObj(a) && w[a + 1] != 0) { w[a + 1] = to + 1; to += bug(FWDNOHDR) ? w[a] : HDR + w[a]; }
            if (!bug(ROOTSTALE)) for (int i = 0; i < roots.length; i++) if (roots[i] != NIL) roots[i] = w[roots[i] + 1] - 1;
            for (int a = 0; a < n; a += sizeAt(a))                              // pass 2: every pointer in a live object now names the new address
                if (isObj(a) && w[a + 1] != 0)
                    for (int j = 0; j < w[a]; j++) { int c = w[a + HDR + j]; if (c != NIL || bug(FWDNULL)) w[a + HDR + j] = w[Math.max(c, 0) + 1] - 1; }
            for (int a = 0; a < n; ) {                                          // pass 3: slide each live object down; new address <= old, so going up the heap never overwrites an unmoved object
                int size = sizeAt(a);
                if (isObj(a) && w[a + 1] != 0) {
                    int dst = w[a + 1] - 1;
                    if (bug(COPYBACK)) for (int j = size - 1; j >= 0; j--) w[dst + j] = w[a + j];
                    else System.arraycopy(w, a, w, dst, size);                  // arraycopy handles overlap as if through a temporary copy
                    if (!bug(FWDLEFT)) w[dst + 1] = 0;
                }
                a += size;
            }
            free.clear(); if (to < n) setFree(to, n - to);                      // everything above the survivors is one free chunk
        }

        long usedWords() { long u = 0; for (int a = 0; a < n; a += sizeAt(a)) if (isObj(a)) u += sizeAt(a); return u; }
        int addrOf(int id) { for (int a = 0; a < n; a += sizeAt(a)) if (isObj(a) && w[a + 2] == id) return a; return NIL; }
        String layout() {                                                       // for tests: "#id(fields->ids)" for objects, "_len" for free chunks
            StringBuilder sb = new StringBuilder();
            for (int a = 0; a < n; a += sizeAt(a)) {
                if (sb.length() > 0) sb.append(' ');
                if (!isObj(a)) { sb.append('_').append(-w[a]); continue; }
                sb.append('#').append(w[a + 2]).append('@').append(a);
                if (w[a] > 0) { sb.append('('); for (int j = 0; j < w[a]; j++) { int c = w[a + HDR + j]; sb.append(j > 0 ? "," : "").append(c == NIL ? "-" : "#" + w[c + 2]); } sb.append(')'); }
            }
            return sb.toString();
        }
        /** the invariants: the walk ends exactly at n, the free list equals the free chunks, no two free chunks touch, no marks left, every pointer names an object */
        String check() {
            Set<Integer> objs = new HashSet<>(); TreeMap<Integer, Integer> chunks = new TreeMap<>(); boolean prevFree = false; int a = 0;
            for (; a < n; a += sizeAt(a)) {
                if (isObj(a)) { if (a + HDR + w[a] > n) return "object at " + a + " runs off the heap"; if (w[a + 1] != 0) return "mark left set at " + a; objs.add(a); prevFree = false; }
                else { if (prevFree) return "two free chunks touch at " + a; chunks.put(a, -w[a]); prevFree = true; }
            }
            if (a != n) return "heap walk ends at " + a + ", not " + n;
            if (!chunks.equals(free)) return "free list " + free + " vs heap " + chunks;
            for (int r : roots) if (r != NIL && !objs.contains(r)) return "root " + r + " names no object";
            for (int o : objs) for (int j = 0; j < w[o]; j++) { int c = w[o + HDR + j]; if (c != NIL && !objs.contains(c)) return "field " + j + " of " + o + " names no object"; }
            return null;
        }
        /** the reachable graph by ids, for comparing with the model: "id:f1,f2 ..." sorted by id, then the root ids */
        String graph() {
            TreeMap<Integer, String> seen = new TreeMap<>(); Deque<Integer> todo = new ArrayDeque<>(); Set<Integer> vis = new HashSet<>();
            for (int r : roots) if (r != NIL && vis.add(r)) todo.push(r);
            while (!todo.isEmpty()) {
                int o = todo.pop(); StringBuilder f = new StringBuilder();
                for (int j = 0; j < w[o]; j++) { int c = w[o + HDR + j]; f.append(j > 0 ? "," : "").append(c == NIL ? "-" : String.valueOf(w[c + 2])); if (c != NIL && vis.add(c)) todo.push(c); }
                seen.put(w[o + 2], f.toString());
            }
            StringBuilder sb = new StringBuilder(); for (int r : roots) sb.append(r == NIL ? "-" : String.valueOf(w[r + 2])).append(' ');
            return sb + "| " + seen;
        }
        long liveWords() { long s = 0; Set<Integer> vis = new HashSet<>(); Deque<Integer> t = new ArrayDeque<>(); for (int r : roots) if (r != NIL && vis.add(r)) t.push(r);
            while (!t.isEmpty()) { int o = t.pop(); s += HDR + w[o]; for (int j = 0; j < w[o]; j++) { int c = w[o + HDR + j]; if (c != NIL && vis.add(c)) t.push(c); } } return s; }
    }

    /** the model: objects by id with their field ids; knows nothing about addresses, marks, chunks or forwarding */
    static final class Model {
        final int n; final int[] roots; final Map<Integer, int[]> obj = new HashMap<>(); int nextId = 1;
        Model(int n, int slots) { this.n = n; roots = new int[slots]; Arrays.fill(roots, NIL); }
        Set<Integer> reachable() { Set<Integer> s = new TreeSet<>(); Deque<Integer> t = new ArrayDeque<>(); for (int r : roots) if (r != NIL && s.add(r)) t.push(r);
            while (!t.isEmpty()) for (int c : obj.get(t.pop())) if (c != NIL && s.add(c)) t.push(c); return s; }
        long liveWords() { long s = 0; for (int id : reachable()) s += HDR + obj.get(id).length; return s; }
        int alloc(int nf) { if (liveWords() + HDR + nf > n) return NIL; int id = nextId++; int[] f = new int[nf]; Arrays.fill(f, NIL); obj.put(id, f); return id; }
        String graph() { TreeMap<Integer, String> m = new TreeMap<>(); for (int id : reachable()) { StringBuilder f = new StringBuilder(); int[] fs = obj.get(id);
                for (int j = 0; j < fs.length; j++) f.append(j > 0 ? "," : "").append(fs[j] == NIL ? "-" : String.valueOf(fs[j])); m.put(id, f.toString()); }
            StringBuilder sb = new StringBuilder(); for (int r : roots) sb.append(r == NIL ? "-" : String.valueOf(r)).append(' '); return sb + "| " + m; }
    }

    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String err; try { err = body.get(); } catch (RuntimeException e) { err = "threw " + e; }
        if (err == null) passed++; else failed++;
        if (!quiet) System.out.println((err == null ? "  ok   " : "  FAIL ") + name + (err == null ? "" : ": " + err));
    }
    static String same(Object got, Object want) { return Objects.equals(String.valueOf(got), String.valueOf(want)) ? null : "got " + got + ", want " + want; }
    static String both(String a, String b) { return a != null ? a : b; }
    static void suite() {
        test("1. a fresh heap is one free chunk; alloc takes the lowest address and splits the rest off", () -> { Heap h = new Heap(20, 2);
            String s0 = h.layout(); int a = h.alloc(1), b = h.alloc(0); return both(same(s0 + " / " + a + " " + b + " / " + h.layout(), "_20 / 0 4 / #1@0(-) #2@4 _13"), h.check()); });
        test("2. an object reachable only through a chain of fields survives", () -> { Heap h = new Heap(30, 1);
            int a = h.alloc(1), b = h.alloc(1), c = h.alloc(0); h.set(a, 0, b); h.set(b, 0, c); h.roots[0] = a; h.collect(false); return both(same(h.layout(), "#1@0(#2) #2@4(#3) #3@8 _19"), h.check()); });
        test("3. unreachable objects are freed and neighbouring free words merge into one chunk", () -> { Heap h = new Heap(30, 1);
            int a = h.alloc(0), b = h.alloc(0), c = h.alloc(0), d = h.alloc(0); h.roots[0] = d; h.collect(false); return both(same(h.layout(), "_9 #4@9 _18"), h.check()); });
        test("4. an unreachable cycle is freed; a reachable cycle survives and marking ends", () -> { Heap h = new Heap(40, 1);
            int a = h.alloc(1), b = h.alloc(1), c = h.alloc(1), d = h.alloc(1); h.set(a, 0, b); h.set(b, 0, a); h.set(c, 0, d); h.set(d, 0, c); h.roots[0] = c;
            h.collect(false); return both(same(h.layout(), "_8 #3@8(#4) #4@12(#3) _24"), h.check()); });
        test("5. every root slot counts, the last one too", () -> { Heap h = new Heap(30, 3); int a = h.alloc(0), b = h.alloc(0), c = h.alloc(0);
            h.roots[0] = a; h.roots[2] = c; h.collect(false); return both(same(h.layout(), "#1@0 _3 #3@6 _21"), h.check()); });
        test("6. every field is followed, the last one too", () -> { Heap h = new Heap(30, 1); int a = h.alloc(2), b = h.alloc(0), c = h.alloc(0);
            h.set(a, 1, c); h.roots[0] = a; h.collect(false); return both(same(h.layout(), "#1@0(-,#3) _3 #3@8 _19"), h.check()); });
        test("7. marks are cleared after a collection, so the next one frees what died in between", () -> { Heap h = new Heap(30, 1); int a = h.alloc(1), b = h.alloc(0);
            h.set(a, 0, b); h.roots[0] = a; h.collect(false); h.set(a, 0, NIL); h.collect(false); return both(same(h.layout(), "#1@0(-) _26"), h.check()); });
        test("8. an object at the very end of the heap is swept", () -> { Heap h = new Heap(9, 1); int a = h.alloc(0), b = h.alloc(0), c = h.alloc(0);
            h.roots[0] = a; h.collect(false); return both(same(h.layout(), "#1@0 _6"), h.check()); });
        test("9. compaction slides survivors down in order and leaves one free chunk on top", () -> { Heap h = new Heap(40, 2);
            int a = h.alloc(0), b = h.alloc(1), c = h.alloc(0), d = h.alloc(2), e = h.alloc(0); h.set(d, 0, b); h.roots[0] = d; h.roots[1] = e;
            h.collect(true); return both(same(h.layout() + " roots " + h.roots[0] + "," + h.roots[1], "#2@0(-) #4@4(#2,-) #5@9 _28 roots 4,9"), h.check()); });
        test("10. compaction updates roots and fields and leaves null fields null", () -> { Heap h = new Heap(40, 1);
            int g = h.alloc(3), a = h.alloc(2), b = h.alloc(0); h.set(a, 1, b); h.set(b == 0 ? a : a, 0, NIL); h.roots[0] = a; h.collect(true);
            int na = h.roots[0]; return both(same(na + " " + h.get(na, 0) + " " + h.get(na, 1) + " " + h.layout(), "0 -1 5 #2@0(-,#3) #3@5 _32"), h.check()); });
        test("11. alloc uses a chunk that fits exactly; when nothing fits it collects, compacts, and fails only when live data leaves no room", () -> { Heap h = new Heap(19, 4);
            int[] o = new int[6]; for (int k = 0; k < 6; k++) o[k] = h.alloc(k == 5 ? 1 : 0); h.roots[0] = o[1]; h.roots[1] = o[3]; h.roots[2] = o[5];   // full: 5 objects of 3 words and one of 4
            int g = h.alloc(0); h.roots[3] = g;                                 // the sweep frees #1, #3, #5 (three 3-word holes); an exact fit at 0
            String s1 = h.layout(); int f = h.alloc(1);                         // 4 words: no hole is big enough, nothing is dead -> compact -> 6 free on top
            String s2 = h.layout(); h.set(h.roots[2], 0, f); int x = h.alloc(0);   // #8 is kept alive by #6; nothing can be freed: 2 words left -> -1
            return both(same(g + " | " + s1 + " | " + f + " " + s2 + " | " + x + " " + h.collections + " " + h.compactions,
                "0 | #7@0 #2@3 _3 #4@9 _3 #6@15(-) | 13 #7@0 #2@3 #4@6 #6@9(-) #8@13(-) _2 | -1 5 2"), h.check()); });
        test("12. overlapping moves keep contents, and a collection after compaction still sees everything live", () -> { Heap h = new Heap(40, 1);
            int a = h.alloc(0), b = h.alloc(4), c = h.alloc(4); h.set(b, 0, c); h.set(b, 3, b); h.set(c, 2, b); h.set(c, 3, c); h.roots[0] = b;
            h.collect(true); String s1 = h.layout(); h.collect(false); h.collect(true);
            return both(same(s1 + " / " + h.layout(), "#2@0(#3,-,-,#2) #3@7(-,-,#2,#3) _26 / #2@0(#3,-,-,#2) #3@7(-,-,#2,#3) _26"), h.check()); });
    }
    static int failsOf(String m) { BUG = m; int f0 = failed, p0 = passed; quiet = true; suite(); quiet = false; BUG = ""; int f = failed - f0; failed = f0; passed = p0; return f; }

    /** one random run: a mutator allocating, linking, dropping roots and asking for collections, checked against the model after every step */
    static String run(long seed, long[] st) {
        Random rnd = new Random(seed * 0x9E3779B97F4A7C15L + 92); int n = 30 + rnd.nextInt(150), slots = 1 + rnd.nextInt(4);
        Heap h = new Heap(n, slots); Model m = new Model(n, slots);
        try {
            for (int step = 0; step < 80; step++) {
                int op = rnd.nextInt(10); boolean exact = false;
                if (op <= 3) {
                    int nf = rnd.nextInt(5), r = rnd.nextInt(slots); int a = h.alloc(nf), id = m.alloc(nf); st[0]++;
                    if ((a == NIL) != (id == NIL)) return "alloc(" + nf + ") " + a + " vs model " + id;
                    if (a != NIL) { if (h.w[a + 2] != id) return "id " + h.w[a + 2] + " vs " + id; h.roots[r] = a; m.roots[r] = id; } else st[1]++;
                } else if (op <= 6) {
                    List<Integer> live = new ArrayList<>(m.reachable()); if (live.isEmpty()) continue;
                    int x = live.get(rnd.nextInt(live.size())); int[] f = m.obj.get(x); if (f.length == 0) continue;
                    int j = rnd.nextInt(f.length), t = rnd.nextInt(4) == 0 ? NIL : live.get(rnd.nextInt(live.size()));
                    f[j] = t; h.set(h.addrOf(x), j, t == NIL ? NIL : h.addrOf(t)); st[2]++;
                } else if (op == 7) { int r = rnd.nextInt(slots); h.roots[r] = NIL; m.roots[r] = NIL; }
                else if (op == 8) {                                             // copy a pointer into a root: another root or a field of a live object
                    List<Integer> live = new ArrayList<>(m.reachable()); if (live.isEmpty()) continue;
                    int x = live.get(rnd.nextInt(live.size())), r = rnd.nextInt(slots); h.roots[r] = h.addrOf(x); m.roots[r] = x;
                } else { boolean c = rnd.nextBoolean(); h.collect(c); st[3]++; if (c) st[4]++; exact = true; }
                String e = h.check(); if (e != null) return "step " + step + ": " + e;
                String hg = h.graph(), mg = m.graph(); if (!hg.equals(mg)) return "step " + step + ": graph " + hg + " vs model " + mg;
                if (exact && h.usedWords() != m.liveWords()) return "after a collection " + h.usedWords() + " words used, " + m.liveWords() + " live";
            }
        } catch (RuntimeException e) { return "threw " + e; }
        return null;
    }
    static int runFails(long[] st) { int f = 0; for (int sd = 1; sd <= 2_000; sd++) if (run(sd, st) != null) f++; return f; }

    public static void main(String[] a) {
        System.out.println("tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        long[] st = new long[5]; int real = runFails(st);
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int f = failsOf(mu); if (f > 0) killed++; BUG = mu; int rf = runFails(new long[5]); BUG = "";
            System.out.printf("  %-60s killed by %d test%s | random runs: fails %,d%n", mu, f, f == 1 ? "" : "s", rf); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        System.out.printf("real design fails %d of 2,000 random runs against the model (allocs %,d, refused %,d, fields set %,d, collections asked %,d, of them compacting %,d)%n", real, st[0], st[1], st[2], st[3], st[4]);
    }
}
```

Real output (JDK 21):

```text
tests:
  ok   1. a fresh heap is one free chunk; alloc takes the lowest address and splits the rest off
  ok   2. an object reachable only through a chain of fields survives
  ok   3. unreachable objects are freed and neighbouring free words merge into one chunk
  ok   4. an unreachable cycle is freed; a reachable cycle survives and marking ends
  ok   5. every root slot counts, the last one too
  ok   6. every field is followed, the last one too
  ok   7. marks are cleared after a collection, so the next one frees what died in between
  ok   8. an object at the very end of the heap is swept
  ok   9. compaction slides survivors down in order and leaves one free chunk on top
  ok   10. compaction updates roots and fields and leaves null fields null
  ok   11. alloc uses a chunk that fits exactly; when nothing fits it collects, compacts, and fails only when live data leaves no room
  ok   12. overlapping moves keep contents, and a collection after compaction still sees everything live
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  the last root slot is not scanned                            killed by 11 tests | random runs: fails 1,984
  mark skips an object's last field                            killed by 5 tests | random runs: fails 486
  sweep leaves the mark bits of survivors set                  killed by 7 tests | random runs: fails 1,973
  sweep never frees the last object in the heap                killed by 1 test | random runs: fails 79
  sweep doesn't merge neighbouring free chunks                 killed by 4 tests | random runs: fails 1,921
  alloc hands out a whole chunk without splitting off the rest killed by 12 tests | random runs: fails 2,000
  alloc skips a chunk that fits exactly                        killed by 2 tests | random runs: fails 10
  forwarding addresses forget the header words                 killed by 4 tests | random runs: fails 1,940
  compaction doesn't update the roots                          killed by 4 tests | random runs: fails 1,908
  compaction 'forwards' null fields too                        killed by 2 tests | random runs: fails 1,267
  an object is copied last word first                          killed by 2 tests | random runs: fails 725
  a moved object keeps its forwarding word as a mark           killed by 4 tests | random runs: fails 1,940
  12/12 mutants killed
real design fails 0 of 2,000 random runs against the model (allocs 63,713, refused 34, fields set 35,026, collections asked 16,084, of them compacting 8,119)
```

## 8. How the built-in pieces work inside
> **In one line:** `System.arraycopy` (an overlap-safe memory move), `TreeMap` iteration (in address order), `Arrays.fill`, `ArrayDeque`, `HashSet`, and the JVM's own allocation.
>
> **Picture:** the tools in the toy room's cupboard.

- **`System.arraycopy(src, srcPos, dst, dstPos, len)`:** copies `len` elements. When `src == dst` and the ranges overlap, the result is **as if** the elements were first copied to a temporary array (the Javadoc's rule). HotSpot turns it into an intrinsic, a tuned memory move that picks the copy direction (as I know it). Time O(len), space O(1). A simple equivalent:

  ```java
  static void move(int[] w, int src, int dst, int len) {   // overlap-safe copy inside one array
      if (dst <= src) for (int i = 0; i < len; i++) w[dst + i] = w[src + i];        // moving down: go up, so a word is read before it's overwritten
      else for (int i = len - 1; i >= 0; i--) w[dst + i] = w[src + i];              // moving up: go down
  }
  ```

  Compaction only moves objects down, so "go up" is always right; the planted bug 11 goes down and corrupts the overlap.
- **`TreeMap<Integer, Integer>` (the free list):** a red-black tree; `entrySet()` iterates in key order, so the first entry that is big enough is the lowest-address fit. The first step costs O(log c) for c chunks and each next step O(1) amortised; a first fit that walks many small chunks costs O(c). `put` and `remove` are O(log c). Real allocators keep **segregated** lists by size so a fit is found in O(1) (as I know it).
- **`Arrays.fill(roots, NIL)`:** a loop writing one value; O(n) time, O(1) space. Equivalent: `for (int i = 0; i < a.length; i++) a[i] = v;`.
- **`new int[n]` (the mark stack, the heap itself):** the JVM hands out zeroed memory, so a fresh heap is all 0 words until `setFree` writes the header. The mark stack is `n / 3 + 1` ints because every object takes at least 3 words and each is pushed at most once.
- **`ArrayDeque` and `HashSet` in `graph()` and `liveWords()`:** a separate graph search used only by the checks; it doesn't trust the mark bits the collector sets.
- **The JVM's own `new`:** in a thread's **TLAB** (thread-local allocation buffer) allocation is a pointer bump and a zeroing; when the young generation fills, a copying collection moves the few live objects and drops the rest without touching them. That's why `new int[4..7]` ran at 99.7–131.2 million a second here, while this heap's first fit plus whole-heap sweeps ran at 36.8–41.9.
- **HotSpot's object header, as I know it:** a **mark word** (8 bytes: hash, lock bits, GC age; during a full GC it can hold the forwarding pointer, exactly like word 1 here) and a **class pointer** (4 bytes compressed), then the fields; HotSpot also knows which fields are references from the class's layout.

## 9. Dry run of four tests
> **In one line:** a cycle, a three-pass compaction, an allocation that falls back to compaction, and an overlapping move.
>
> **Picture:** the stickers, the slide and the shove, step by step.

1. **Test 4, heap 40, four 1-field objects (4 words each):** #1@0, #2@4, #3@8, #4@12, free `_24` at 16. Pointers: #1↔#2, #3↔#4; root = #3.
   - Mark: push #3 (marked). Pop #3, its field is #4, unmarked: mark, push. Pop #4, its field is #3, already marked: skip. Stack empty: done. Without the "already marked" check, #3 and #4 would push each other forever.
   - Sweep: #1 and #2 unmarked → a free run from 0; #3 marked ends it: chunk `_8` at 0; #4 marked; the old chunk at 16 starts a run to the end: `_24`. Result `_8 #3@8(#4) #4@12(#3) _24`.
2. **Test 9, heap 40:** #1@0 (3 words), #2@3 (1 field, 4), #3@7 (3), #4@10 (2 fields, 5), #5@15 (3), free 22 at 18. #4.field0 = #2; roots #4, #5.
   - Mark: push #4, #5. Pop #5 (no fields). Pop #4: push #2. Pop #2. Marked: #2, #4, #5.

   | Pass | #2 (at 3) | #4 (at 10) | #5 (at 15) |
   |---|---|---|---|
   | 1: new address, `to` after | 0, to = 4 | 4, to = 9 | 9, to = 12 |
   | 2: pointers | — | field 0: 3 → 0 | — |
   | 3: move | 3..6 → 0..3 | 10..14 → 4..8 | 15..17 → 9..11 |

   Roots 10, 15 become 4, 9; free `_28` at 12. Result `#2@0(-) #4@4(#2,-) #5@9 _28`.
3. **Test 11, heap 19, 4 roots:** six objects fill it (#1–#5 of 3 words, #6 of 4); roots #2, #4, #6.
   - `alloc(0)`: no chunk. Sweep frees #1, #3, #5: holes `_3` at 0, 6, 12, not touching. Fit: the chunk at 0 is exactly 3: #7@0 (the "exact" bug skips it, sweeps again, compacts, and gets a different layout). `roots[3]` = #7.
   - `alloc(1)` needs 4: holes of 3 and 3. Sweep frees nothing. Compact: #7, #2, #4 slide to 0, 3, 6 and #6 (4 words) to 9..12, so the free chunk is `[13, 19)`, 6 words. Fit at 13: #8@13, `_2` left.
   - #6.field0 = #8. `alloc(0)` needs 3, only 2 free, nothing dead: sweep, compact, fit fails: −1. Collections 1 + 2 + 2 = 5, of them compacting 2.
4. **Test 12, heap 40:** #1@0 (3 words, garbage), #2@3 and #3@10 (4 fields, 7 words each). #2 moves 3 → 0 and #3 moves 10 → 7: each moves down by 3, less than its 7 words.
   - Copying #2 first word first: `w[0] = w[3]`, `w[1] = w[4]`, `w[2] = w[5]`, then `w[3] = w[6]` (word 3 was already read in the first step), … safe.
   - Last word first: the first step `w[6] = w[9]` overwrites `w[6]`, which is also #2's own word 3 (its field 0) not yet copied; the later step `w[3] = w[6]` then copies the wrong value, and #2's field 0 ends up pointing at the wrong place.
   - Then a second `collect(false)` and `collect(true)` must leave the same layout: proof that the mark words were reset and the pointers still name object starts.

## 10. Mark, sweep and compact, measured
> **In one line:** marking costs per live object, sweeping per heap word, compaction per heap object plus every live word; the JVM's young-generation allocation was 2.6–3.4 times faster than this heap's first fit with whole-heap sweeps.
>
> **Picture:** stickers cost per wanted toy; binning costs per square metre of floor; shoving costs both.

```java
import java.util.*;
public class GcTimed {                                                          // Day 92: mark, sweep and compact speed by live ratio on a 4 MiB simulated heap, against the JVM's own allocation
    static final int WORDS = 1 << 20;                                           // 1,048,576 int words = 4 MiB
    /** fill the heap with objects of 0-4 fields; each new object is kept (linked from the previous kept one) with probability live, else left as garbage */
    static GcLab.Heap build(double live, long seed) {
        Random r = new Random(seed); GcLab.Heap h = new GcLab.Heap(WORDS, 1); int last = GcLab.NIL; List<Integer> kept = new ArrayList<>();
        while (true) {
            int nf = 1 + r.nextInt(4), a = h.fit(GcLab.HDR + nf); if (a < 0) break;   // fit, not alloc: never collect while building
            h.w[a] = nf; h.w[a + 1] = 0; h.w[a + 2] = h.nextId++; for (int j = 0; j < nf; j++) h.w[a + GcLab.HDR + j] = GcLab.NIL;
            if (r.nextDouble() < live) {
                if (last == GcLab.NIL) h.roots[0] = a; else h.w[last + GcLab.HDR] = a;                         // field 0: the chain that keeps kept objects alive
                for (int j = 1; j < nf; j++) if (!kept.isEmpty()) h.w[a + GcLab.HDR + j] = kept.get(r.nextInt(kept.size()));   // other fields: random earlier kept objects
                last = a; kept.add(a);
            }
        }
        return h;
    }
    public static void main(String[] args) {
        System.out.println("4 MiB heap (1,048,576 words), objects of 1-4 fields (4-7 words); times in ns, best of 5 builds each:");
        for (double live : new double[]{0.1, 0.5, 0.9}) {
            long bm = Long.MAX_VALUE, bs = Long.MAX_VALUE, bc = Long.MAX_VALUE; long liveObj = 0, liveW = 0, freed = 0;
            for (int rep = 0; rep < 5; rep++) {
                GcLab.Heap h = build(live, 92 + rep); liveW = h.liveWords();
                long t0 = System.nanoTime(); h.mark(); long t1 = System.nanoTime(); freed = h.sweep(); long t2 = System.nanoTime();
                bm = Math.min(bm, t1 - t0); bs = Math.min(bs, t2 - t1);
                if (h.check() != null || h.usedWords() != liveW) throw new AssertionError("sweep broke the heap");
                GcLab.Heap g = build(live, 92 + rep); long u0 = System.nanoTime(); g.mark(); g.compact(); long u1 = System.nanoTime();
                bc = Math.min(bc, u1 - u0);
                if (g.check() != null || g.usedWords() != liveW || g.free.size() != 1) throw new AssertionError("compaction broke the heap");
                liveObj = 0; for (int a = 0; a < g.n; a += g.sizeAt(a)) if (g.isObj(a)) liveObj++;
            }
            System.out.printf("live %2.0f%%: %,7d live objects; mark %6.1f ns/live object | sweep %5.2f ns/heap word | mark+compact %6.1f ns/live object (%5.1f ms) | freed %,d words%n",
                live * 100, liveObj, (double) bm / liveObj, (double) bs / WORDS, (double) bc / liveObj, bc / 1e6, freed);
        }
        long sink = 0; int[][] ring = new int[1024][]; double bestOur = 0, bestJvm = 0; int N = 5_000_000;
        for (int rep = 0; rep < 5; rep++) {
            Random r = new Random(rep); GcLab.Heap h = new GcLab.Heap(WORDS, 1); long t0 = System.nanoTime(), made = 0;
            for (int i = 0; i < N; i++) { int a = h.alloc(1 + (i & 3)); if (a == GcLab.NIL) throw new AssertionError(); made++; sink += a; }   // nothing is rooted: every collection frees all
            long t1 = System.nanoTime(); bestOur = Math.max(bestOur, made * 1e3 / (t1 - t0));
            long u0 = System.nanoTime(); for (int i = 0; i < N; i++) { int[] o = new int[GcLab.HDR + 1 + (i & 3)]; ring[i & 1023] = o; /* kept in a ring so escape analysis can't remove the allocation */ } long u1 = System.nanoTime();
            bestJvm = Math.max(bestJvm, N * 1e3 / (u1 - u0));
            if (rep == 4) System.out.printf("alloc of 5,000,000 garbage objects: this heap %.1f M/s (%,d collections, %d of them compacting) | JVM new int[4..7] %.1f M/s (ring holds %d)%n", bestOur, h.collections, h.compactions, bestJvm, ring[(int) (sink & 1023)].length);
        }
    }
}
```

Real output (JDK 21):

```text
4 MiB heap (1,048,576 words), objects of 1-4 fields (4-7 words); times in ns, best of 5 builds each:
live 10%:  19,054 live objects; mark   34.7 ns/live object | sweep  2.12 ns/heap word | mark+compact  192.3 ns/live object (  3.7 ms) | freed 943,711 words
live 50%:  95,497 live objects; mark   20.5 ns/live object | sweep  4.96 ns/heap word | mark+compact   69.2 ns/live object (  6.6 ms) | freed 523,717 words
live 90%: 171,752 live objects; mark   15.9 ns/live object | sweep  1.71 ns/heap word | mark+compact   36.8 ns/live object (  6.3 ms) | freed 103,762 words
alloc of 5,000,000 garbage objects: this heap 36.8 M/s (26 collections, 0 of them compacting) | JVM new int[4..7] 104.8 M/s (ring holds 4)
```

| 4 MiB heap, objects of 1–4 fields | live 10% | live 50% | live 90% |
|---|---|---|---|
| mark, ns per live object | 29.9–43.5 | 16.9–20.5 | 15.2–16.6 |
| sweep, ns per heap word | 1.86–2.16 | 4.37–4.96 | 1.67–1.91 |
| mark + compact, ns per live object | 152.3–192.3 | 61.7–69.7 | 36.3–38.0 |
| mark + compact, ms | 2.9–3.7 | 5.9–6.7 | 6.2–6.5 |

| 5,000,000 small garbage objects | million allocations a second (7 runs) |
|---|---|
| this heap: first fit, sweeping when full | 36.8–41.9 |
| JVM `new int[4..7]` | 99.7–131.2 |

- **The deterministic parts are identical on every run:** 19,054 / 95,497 / 171,752 live objects, and 943,711 / 523,717 / 103,762 words freed by the sweep. Every sweep and compaction passed the invariants and kept exactly the live words.
- **Mark per live object is highest at 10% live.** My reading, not measured separately: the 10% live objects are spread thinly over the heap, so each visit is more likely a cache miss, and the fixed costs (the stack array of about 350,000 ints, the root scan) are shared by fewer objects.
- **Sweep per word is highest at 50% live.** My reading: the "dead or alive?" branch is a coin flip at 50%, so the CPU's branch predictor guesses wrong half the time; at 10% and 90% it is mostly right. The sweep's work is otherwise one header read per object or chunk.
- **Compaction per live object is 4 to 5 times higher at 10% live** (152.3–192.3 against 36.3–38.0 ns), yet the pause in ms is about half (2.9–3.7 against 6.2–6.5): the three walks cost the same at any live ratio, and copying costs per live word.
- **Why the JVM allocates faster:** a TLAB bump pointer instead of a tree search, and a young-generation copying collector that never touches garbage; this heap's sweep walks all 4 MiB at each of its 26 collections.

## 11. Extensibility: likely follow-ups
> **In one line:** concurrency, generations, weak references and finalizers, big objects, and better free lists.
>
> **Picture:** a bigger toy room with children who keep playing while you tidy.

1. **Incremental or concurrent marking:** the mutator runs while marking. The danger is a black object getting a pointer to a white one that loses its other path: it would be freed while live. A **write barrier** prevents it: **incremental update** (grey the target, or the black object, on each pointer store; CMS did this) or **snapshot-at-the-beginning** (record the *old* value being overwritten; G1 does this), as I know them. Practice A1.
2. **Generations:** most objects die young. Allocate in a small **nursery**, collect it often by copying the few survivors out, and remember old→young pointers in a **card table** (one byte per 512 bytes of old space in HotSpot, as I know it) so a minor collection doesn't scan the whole old space. Practice A2.
3. **Weak references and finalizers:** a weak reference doesn't keep its target alive; after marking, clear weak references to unmarked targets. Finalizers resurrect objects and need a second marking from them; Java deprecated finalization for removal (JEP 421). Practice A3.
4. **Large objects:** don't move them; give them their own space (a large-object space, or G1's humongous regions). Practice A4.
5. **Segregated free lists and bump allocation:** free lists per size class make allocation O(1); after compaction the free space is one chunk, so allocation can be a pointer bump. Practice A5 and C4.
6. **Parallel and concurrent compaction:** split the heap into regions, compute forwarding per region in parallel; ZGC and Shenandoah move objects while the program runs, using a read (load) barrier that fixes stale pointers as they are loaded, as I know it. Practice A6.

## 12. Common mistakes
> **In one line:** the planted bugs plus the ones that don't show in a single-threaded lab.
>
> **Picture:** the stickers that fall off, and the toys pushed onto each other.

- Marking when popping instead of pushing: correct, but objects are pushed many times and cycles need an extra check.
- Recursion instead of an explicit stack: a 100,000-object linked list overflows the Java stack.
- Forgetting to clear marks (decision 3) or forwarding words (decision 12).
- Forwarding null (decision 10), or forgetting a kind of root (static fields, a second thread's stack).
- Using an address saved in a local variable across a call that may compact (section 5).
- Copying objects with the wrong direction when they overlap (decision 11).
- Not merging neighbouring free chunks (decision 5).
- Reference counting without a cycle collector: two objects pointing at each other never reach 0.

## 13. Every-corner checklist
> **In one line:** what to say before you write code.
>
> **Picture:** the inspector's clipboard.

- [ ] Object layout and how the heap is walked (sizes in headers, free chunks marked).
- [ ] What the roots are, and that every one is scanned.
- [ ] Mark with an explicit stack; mark when pushing; cycles end.
- [ ] Sweep: free unmarked, merge neighbours, clear marks.
- [ ] Compaction: forwarding addresses, pointer update (roots and fields, not null), move in address order with an overlap-safe copy, reset marks, one free chunk.
- [ ] Allocation policy: fit, sweep, compact, then out of memory.
- [ ] Edge cases: zero-field objects, self-pointers, duplicate roots, an object that fills the heap, a request bigger than the heap, an exact fit.
- [ ] Cost: mark O(live objects + live pointers); sweep O(heap objects and chunks); compact O(heap objects + live words); mark stack O(live objects) words.
- [ ] Pauses, and what concurrent and generational collectors change.

## 14. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How does mark-and-sweep work?** Mark every object reachable from the roots; then walk the heap and free every unmarked object, clearing the marks of the rest.
2. **Why doesn't Java leak cycles?** Its collectors trace reachability from roots; a cycle nobody can reach is never marked. Reference counting (CPython's main scheme, as I know it) needs a separate cycle detector.
3. **Why compact?** Free space gets fragmented; compaction makes it one block, so large objects fit and allocation can be a pointer bump.
4. **What is a forwarding address?** The new address of a moved object, stored in the old copy's header, so every pointer to it can be rewritten.
5. **Why three passes in Lisp2?** You must know every object's new address before rewriting pointers (pointers go forward and backward), and you can't move objects before the pointers are rewritten, since the forwarding addresses live in the old copies.
6. **What is tri-colour marking?** White unvisited, grey visited but not scanned, black scanned; the invariant "no black points to white" makes concurrent marking safe when kept by a write barrier.
7. **Cost of each phase?** Mark: live objects and pointers. Sweep: the whole heap. Compact: the whole heap plus copying live words; here 6.2–6.5 ms at 90% live on 4 MiB.
8. **Mark-sweep or mark-compact?** Sweep is cheaper per collection and doesn't move objects; compaction fixes fragmentation. Collectors often sweep usually and compact when fragmentation is high.
9. **What does HotSpot do, as I know it?** Young generation: copying (evacuation). Old generation: mark-compact in Serial and Parallel; G1 evacuates regions and falls back to a full mark-compact; ZGC and Shenandoah compact concurrently.
10. **What is stop-the-world?** The program pauses during collection; the pause grows with the live data or the heap, which concurrent collectors shorten.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"OutOfMemoryError while the heap is only half full."** Fragmentation with a non-moving collector, or a huge array that needs one contiguous block; check whether the collector compacts and the size of the failing allocation.
2. **"Objects disappear after a collection: fields suddenly point at other objects."** A missing root (a JNI handle, a pointer held across a safepoint), a skipped field, or stale marks; check the root set first.
3. **"Full GC pauses grow as the cache grows."** Marking and compaction cost scales with live data; shrink the live set, move the cache off-heap, or use a concurrent collector.
4. **"Memory never goes down although the objects are no longer used."** They are still reachable: a static map, a listener list, a `ThreadLocal`; a heap dump's path to the GC root shows who holds them.
5. **"CPU is high and the GC log shows back-to-back collections."** The live set is near the heap size, so each collection frees little; raise the heap or cut the live data.
6. **"After a GC change, a native library crashes."** It kept a raw address of a Java object across a collection that moved it; pin the object or copy the data out.

## 16. Quick revision
> **In one line:** the pocket card.

- **Practice:** [Day 92 practice problems](day-92-practice-problems.md): 6 change requests with model answers (A1–A6) and 6 Java problems (C1–C6).
- Header `[fields | mark/forward | class]`; free chunk `−length`; walk by sizes.
- Mark: roots grey, pop → black, mark children when pushing.
- Sweep: free unmarked, merge neighbours, clear marks. Compact: forward, rewrite (not null), slide up the heap, reset marks.
- Fit → sweep → compact → out of memory.
- Here: mark 15.2–16.6 ns per live object at 90% live, sweep 1.86–2.16 ns per word at 10%, mark + compact 6.2–6.5 ms on 4 MiB at 90%; JVM `new` 99.7–131.2 million a second against 36.8–41.9.
