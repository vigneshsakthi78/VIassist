# Day 91: Design a Buddy Memory Allocator (the scheme behind the Linux kernel's page allocator and many memory pools: an arena of 2^n bytes handed out in power-of-two blocks; a request is rounded up, a bigger free block is **split** in halves until it fits, and a freed block **merges** with its **buddy**, the other half it was split from, found with one XOR)

**Goal:**
- Design a **buddy allocator** over an arena of `2^maxOrder` bytes with a minimum block of `2^minOrder`: `alloc(size)` returns an offset or −1, `free(offset)` gives a block back, `freeBytes()` and `largestFree()` report the state.
- Get the details right:
  - **Orders:** a block of order k is `2^k` bytes and starts at a multiple of `2^k`; a request of `size` bytes gets order `max(minOrder, ⌈log₂ size⌉)`.
  - **Split:** take the smallest free block that fits; while it is too big, halve it, keep the lower half, put the upper half on the free list of the next order down.
  - **Merge:** the buddy of a block at offset `off` and order k is `off XOR 2^k`; if the buddy is free *as a whole block of the same order*, remove it, take the lower address, go up one order, repeat.
  - **Refuse bad frees:** a double free or an address that isn't the start of an allocated block must be an error, not silent corruption.
- Know what interviewers probe: internal against external fragmentation, why power-of-two blocks make merging O(log n), why the XOR, how the free lists are kept (sorted sets, linked lists through the free memory, bitmaps), how the kernel uses it, and what sits on top (slab allocators, per-CPU caches).
- Ready for: "Design malloc/free for a fixed arena", "Implement a buddy allocator", "How does the Linux page allocator work?", "Design a memory pool for network buffers", "What is fragmentation and how do you measure it?".

**Run:** `javac BuddyLab.java && java BuddyLab` on JDK 21 (about 10 s: the 12 tests, the 12 planted bugs against the tests and against 2,000 random runs each, the real design's 2,000 random runs, the fast version's 2,000 runs, and a fragmentation comparison). The timed part uses the lab's classes: `javac BuddyLab.java BuddyTimed.java && java BuddyTimed` (about 10 s; its times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. Offsets are plain `int`s into an imaginary arena; no real memory is managed. What I say about Linux, jemalloc, Netty and HotSpot is as I know it.
- `BuddyLab` printed the same output on 6 runs (md5 `c36f7a74`), and the pasted output is a 7th. Its 12 tests passed, all 12 planted bugs were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **The model** knows nothing about free lists, XOR or orders: it is a binary tree of nodes, each free, split or used, keyed by (size, offset). To allocate, it scans every node for the smallest free one that fits (lowest address first) and splits down its left side; to free, it marks the node free and, while the node's sibling under the same parent is also free, replaces both by the parent.
  - **Each random run** builds an arena of 8 to 64 bytes with a minimum block of 1 to 4 (and about 1 run in 20 asks for a minimum above the maximum, which must be refused), then does 60 random operations: allocate a random size from −1 to the arena size + 1, free a live block, free an old address again (a double free unless it was handed out again), or free a random address. Both must give the same offset, refusal or exception, the same free bytes and largest free block after every step, and the design's invariants must hold: every byte in exactly one block, every block aligned to its size, no two free buddies left unmerged.
  - 2,000 runs tried 57,244 allocations and 57,296 frees (16,669 of them legal); 91 runs asked for impossible orders and were refused.
- **`FastBuddy`** (free lists as doubly linked lists through arrays, the way the kernel does it) picks a different block than the model when several fit (the most recently freed, not the lowest address), so it is checked by the invariants alone, after every step of 2,000 random runs of 80 operations: it broke none.
- `BuddyTimed` checks that every allocator ends with its arena whole again after all blocks are freed. Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The planted bugs** are switches in the code (`bug("...")`), each turning one rule off.
- **What I simplified, on purpose:**
  - **Single-threaded.** A real allocator needs a lock per arena or per-CPU caches (section 11).
  - **No headers in the blocks.** The design keeps allocated orders in a map; a C allocator would store the order in a header or a side table. The "double free" bug imitates a C allocator that trusts a stale header.
  - **No `realloc`, alignment requests or returning memory to the OS.**
- **Things I changed after a run:**
  - **Test 11 didn't catch the "merges with a buddy that is merely not allocated" bug** in the first run (0 tests): its small block sat at the start of the buddy, which the bug happens to check. The test now frees that block first, so the buddy is split with a block in use deeper inside; the bug fails it.
  - **Test 5 didn't test what its name says:** it freed and reallocated the same block. It now allocates twice and checks that the second small request takes the free 4-byte block instead of splitting the 32.
  - **The mutant names were 63 characters for a 62-character column;** I widened it. The md5 above is from after all three changes.
  - **`BuddyTimed`'s first run also printed "same blocks as FastBuddy: false".** That comparison means nothing (the two pick different blocks by design), so I removed it. In that run the `TreeSet` design did 1.49 million pairs a second and `new byte[]` 1.59, below the 7 runs reported here.
- **What the runs showed:**
  - **Fragmentation, the same 200,000 requests on a 1 MiB arena:** when the buddy allocator first refused, only 75.0% of the arena held requested bytes (it had handed out 99.7%: the rest is rounding); first fit refused at 93.4% but 99.2% of its refusals came while enough bytes were free in total, in holes too small (buddy: 68.4%).
  - **Speed, one thread, 4,096 live blocks:** the tested `TreeSet` design 1.66–2.02 million alloc + free pairs a second; the linked-list `FastBuddy` 26.09–33.34; first fit over a `TreeMap` of holes 0.10–0.11; the JVM's own `new byte[size]` 1.98–2.32.
- It builds on Day 10 (LRU cache: linked lists through arrays), Day 20 (key-value store with TTL), Day 56 (buffer pool manager) and Day 82 (roaring bitmaps).

---

## 1. Words you need today
> **In one line:** arena, order, block, split, buddy, merge (coalesce), free list, internal fragmentation, external fragmentation, minimum block, header.
>
> **Picture:** a chocolate bar of 64 squares that you may only break exactly in half; you hand out pieces of 1, 2, 4, 8 … squares, and two halves that came from the same break may be stuck back together.

- **Arena:** the whole region managed, `2^maxOrder` bytes (64 in most tests, 1 MiB and 64 MiB in the measurements).
- **Order:** a block of order k has `2^k` bytes. The **minimum block** (`2^minOrder`) is the smallest piece handed out, big enough for any bookkeeping a block needs.
- **Block:** a piece of the arena of some order, starting at a multiple of its size (**aligned**).
- **Split:** cut a free block of order k into two blocks of order k − 1.
- **Buddy:** the other half from the same split. For a block at `off` of order k, the buddy is at `off XOR 2^k`: the left half has bit k clear, the right half has it set.
- **Merge (coalesce):** a free block and its free buddy of the same order become one block of order k + 1 at the lower address.
- **Free list:** for each order, the set of free blocks of that order.
- **Internal fragmentation:** bytes inside a granted block that weren't asked for (65 bytes asked → 128 granted: 63 wasted).
- **External fragmentation:** free bytes that can't be used because they are in pieces too small for the request.
- **Header:** in C allocators, a few bytes before the block that record its size; a stale header is how double frees turn into corruption.

## 2. Requirements
> **In one line:** hand out aligned power-of-two blocks quickly, never give the same byte to two owners, merge everything back when it is freed, and refuse bad frees.
>
> **Picture:** the chocolate bar's rules.

- **Functional:** `new Buddy(maxOrder, minOrder)` refuses `minOrder > maxOrder`; `int alloc(int size)`; `void free(int offset)`; `long freeBytes()`; `int largestFree()`.
- **Guarantees:**
  - **Rounding up to a power of two** (test 1), and at least the minimum block (test 9).
  - **Splitting frees every upper half** on the way down (test 2).
  - **Everything merges back** when all blocks are freed (test 3), all the way up from one free (test 10).
  - **Only true buddies merge:** neighbours from different splits don't (test 4); a buddy that is split and partly in use doesn't (test 11).
  - **The smallest free block that fits is used**, so big blocks stay whole (test 5).
  - **A full arena refuses, and a free makes room** (test 6); the whole arena can be taken, more is refused (test 7).
  - **Double frees and inner addresses are errors** (test 8); a request of 0 bytes is an error (test 12).
- **Not required today:** threads, `realloc`, alignment above the block size, growing the arena.

## 3. Entities and responsibilities
> **In one line:** the allocator, a model, a fast variant, a first-fit rival, and the test machinery.
>
> **Picture:** the bar, an inspector with a drawing of every break, a faster clerk, and a rival shop that cuts any size.

- **`Buddy`:** `maxOrder`, `minOrder`, `free` (one `TreeSet<Integer>` of offsets per order), `used` (`TreeMap` offset → order); `orderFor`, `alloc`, `free`, `freeBytes`, `largestFree`, `freeLists` (for tests), `check` (the invariants).
- **`Model`:** the tree of nodes (header above).
- **`FastBuddy`:** `head[k]` (first free block of order k), `next`/`prev` arrays (the doubly linked lists, indexed by block number = offset ÷ minimum block), `freeOrder` (the order of a free block starting here, or −1) and `usedOrder` (order + 1 of a used block starting here, or 0).
- **`FirstFit`:** a `TreeMap` of holes (offset → length), coalescing with both neighbours on free.
- **The test machinery:** `suite()` (12 tests), `failsOf(mutant)`, `run(seed)` (one random run against the model), `fastRun(seed)`, `frag(buddy)`.

## 4. The flow
> **In one line:** round up, find the smallest free order that fits, split down; on free, look up the order, then merge with the buddy for as long as it is free.
>
> **Picture:** break the smallest bar that's big enough until it's the right size; put returned pieces back together with their other halves.

1. **Order:** `o = max(minOrder, ⌈log₂ size⌉)`; with `size ≥ 1`, `⌈log₂ size⌉ = 32 − numberOfLeadingZeros(size − 1)`. If `o > maxOrder`, refuse (−1).
2. **Find:** the smallest `k ≥ o` with a non-empty free list; none → −1. Take its lowest offset.
3. **Split:** while `k > o`: `k −= 1`, put `off + 2^k` (the upper half) on free list k. The lower half continues.
4. **Record:** `used[off] = o`; return `off`.
5. **Free:** `o = used.remove(off)`, or throw if `off` isn't the start of an allocated block.
6. **Merge:** while `k < maxOrder`: buddy `b = off XOR 2^k`; if `b` is on free list k, remove it, `off = min(off, b)`, `k += 1`; else stop.
7. **Put back:** add `off` to free list k.

## 5. APIs
> **In one line:** a constructor, alloc, free and two numbers.
>
> **Picture:** the shop's counter.

- `Buddy(int maxOrder, int minOrder)`: `IllegalArgumentException` unless `0 ≤ minOrder ≤ maxOrder ≤ 30`.
- `int alloc(int size)`: the offset, or −1 when no block fits; `IllegalArgumentException` for `size ≤ 0`.
- `void free(int offset)`: `IllegalStateException` unless `offset` is the start of an allocated block.
- `long freeBytes()`, `int largestFree()`: what a caller can still get, and the biggest single request that would succeed.
- **The Linux shape, as I know it:** `alloc_pages(gfp, order)` and `__free_pages(page, order)` (the caller passes the order back), free lists per order per zone (`MAX_ORDER` 11 means orders 0–10, 4 KiB to 4 MiB pages), `/proc/buddyinfo` shows how many free blocks each order has.

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random runs failed (of 2,000).
>
> **Picture:** the chocolate bar's rule card.

1. **Round the order up, not down.** Rounding down gives a block smaller than the request, so two owners share bytes (2 tests, 1,908 runs).
2. **Respect the minimum block.** Ignoring it hands out 1-byte blocks that can't hold any bookkeeping (1 test, 772 runs).
3. **Refuse a request of 0 bytes.** Accepting it hands out a block nobody asked for (1 test, 1,616 runs).
4. **The whole arena is a valid request** (`o > maxOrder` refuses, not `≥`) (1 test, 1,719 runs).
5. **Split the smallest free block that fits,** not the largest: splitting the largest breaks up the big blocks that big requests need (5 tests, 972 runs).
6. **Every split frees its upper half.** Forgetting it leaks half the block at every level (10 tests, 1,892 runs).
7. **Detect double frees** with the allocator's own record, not a header left in freed memory: trusting the header puts the block on a free list twice, and two later allocations get the same bytes (1 test, 1,878 runs).
8. **The buddy is `off XOR 2^k`.** `off + 2^k` is right only for a left half; for a right half it names the next block over, and they merge into a misaligned block (1 test, 1,055 runs).
9. **Merge only with a buddy that is free as a whole block of the same order.** "Not allocated" isn't enough: a split buddy has no allocation at its own address but has blocks in use inside (1 test, 321 runs).
10. **Keep merging up** while the buddy is free; stopping after one level leaves the arena in pieces (2 tests, 1,397 runs).
11. **A merged block starts at the lower address** (2 tests, 1,809 runs).
12. **Freeing an address inside a block is an error,** not a free of that block (1 test, 1,908 runs).

**Where a buddy allocator loses, by design:** rounding to powers of two wastes up to half of every block (25% on average for sizes spread evenly, as I know the usual estimate; here requested bytes were 75.0% of the arena when it first refused, though 99.7% was handed out); two free neighbours that aren't buddies can't merge; and a long-lived small block can pin a large region. That's why kernels put **slab allocators** on top for small objects (section 11).

## 7. The full program
> **In one line:** the allocator, the model, the tests, the random runs, the fast variant and the fragmentation comparison, in one file.
>
> **Picture:** the bar, the inspector's drawing and a day's trading.

```java
import java.util.*;
import java.util.function.*;

public class BuddyLab {                                                         // Day 91: a buddy memory allocator: power-of-two blocks, split on alloc, merge with the buddy on free
    static String BUG = "";                                                     // the planted bugs: each name turns one rule off
    static boolean bug(String name) { return !BUG.isEmpty() && BUG.equals(name); }
    static final String FLOOR = "the order is rounded down, not up", NOMIN = "the minimum block size is ignored", ZERO = "a request of 0 bytes is accepted",
        WHOLE = "a request for the whole arena is refused", LARGEST = "alloc splits the largest free block, not the smallest that fits",
        LEAK = "a split forgets to free the upper half", DOUBLE = "a double free is not detected (the old header is trusted)",
        BUDDYADD = "the buddy is offset + size, not offset XOR size", MERGEUSED = "a block merges with a buddy that is merely not allocated",
        ONCE = "free merges only one level", ADDR = "a merged block keeps the buddy's address, not the lower one",
        INNER = "freeing an address inside a block frees that block";
    static final String[] MUTANTS = {FLOOR, NOMIN, ZERO, WHOLE, LARGEST, LEAK, DOUBLE, BUDDYADD, MERGEUSED, ONCE, ADDR, INNER};

    static int ceilLog2(int size) { return size <= 1 ? 0 : 32 - Integer.numberOfLeadingZeros(size - 1); }

    /** the design: one free list per order (a TreeSet, so the lowest address goes first), and a map of allocated blocks to their order */
    static final class Buddy {
        final int maxOrder, minOrder; final List<TreeSet<Integer>> free = new ArrayList<>(); final TreeMap<Integer, Integer> used = new TreeMap<>();
        final Map<Integer, Integer> header = new HashMap<>();                   // what a C allocator would find in the block's header, even after it was freed
        Buddy(int maxOrder, int minOrder) {
            if (minOrder < 0 || minOrder > maxOrder || maxOrder > 30) throw new IllegalArgumentException("orders " + minOrder + ".." + maxOrder);
            this.maxOrder = maxOrder; this.minOrder = minOrder;
            for (int k = 0; k <= maxOrder; k++) free.add(new TreeSet<>());
            free.get(maxOrder).add(0);
        }
        int orderFor(int size) {
            if (size <= 0 && !bug(ZERO)) throw new IllegalArgumentException("size must be positive: " + size);
            int o = bug(FLOOR) ? 31 - Integer.numberOfLeadingZeros(Math.max(size, 1)) : ceilLog2(size);
            return bug(NOMIN) ? o : Math.max(o, minOrder);
        }
        int alloc(int size) {
            int o = orderFor(size);
            if (bug(WHOLE) ? o >= maxOrder : o > maxOrder) return -1;
            int k = -1;
            if (bug(LARGEST)) { for (int j = maxOrder; j >= o; j--) if (!free.get(j).isEmpty()) { k = j; break; } }
            else for (int j = o; j <= maxOrder; j++) if (!free.get(j).isEmpty()) { k = j; break; }   // the smallest free block that fits
            if (k < 0) return -1;
            int off = free.get(k).pollFirst();
            while (k > o) { k--; if (!bug(LEAK)) free.get(k).add(off + (1 << k)); }   // split: keep the lower half, free the upper half
            used.put(off, o); header.put(off, o); return off;
        }
        void free(int off) {
            Integer o = used.remove(off);
            if (o == null) {
                Map.Entry<Integer, Integer> in = used.floorEntry(off);
                if (bug(INNER) && in != null && off < in.getKey() + (1 << in.getValue())) { off = in.getKey(); o = used.remove(off); }
                else if (bug(DOUBLE) && header.containsKey(off)) o = header.get(off);
                else throw new IllegalStateException("not an allocated block: " + off);
            }
            int k = o;
            while (k < maxOrder) {
                int b = bug(BUDDYADD) ? off + (1 << k) : off ^ (1 << k);         // the buddy differs from the block in exactly bit k
                boolean buddyFree = bug(MERGEUSED) ? b < (1 << maxOrder) && !used.containsKey(b) : free.get(k).contains(b);
                if (!buddyFree) break;
                free.get(k).remove(b); off = bug(ADDR) ? b : Math.min(off, b); k++;
                if (bug(ONCE)) break;
            }
            free.get(k).add(off);
        }
        long freeBytes() { long s = 0; for (int k = 0; k <= maxOrder; k++) s += (long) free.get(k).size() << k; return s; }
        int largestFree() { for (int k = maxOrder; k >= 0; k--) if (!free.get(k).isEmpty()) return 1 << k; return 0; }
        String freeLists() { StringBuilder sb = new StringBuilder(); for (int k = 0; k <= maxOrder; k++) if (!free.get(k).isEmpty()) sb.append(sb.length() > 0 ? " " : "").append(1 << k).append(":").append(free.get(k)); return sb.toString(); }
        /** every unit in exactly one block, blocks aligned, no two free buddies left unmerged */
        String check() {
            int n = 1 << maxOrder; int[] cover = new int[n];
            for (int k = 0; k <= maxOrder; k++) for (int off : free.get(k)) { if (off % (1 << k) != 0 || off + (1 << k) > n) return "free block " + off + "/" + (1 << k) + " misaligned"; for (int i = off; i < off + (1 << k); i++) cover[i]++;
                if (k < maxOrder && free.get(k).contains(off ^ (1 << k))) return "free buddies " + off + " and " + (off ^ (1 << k)) + " not merged"; }
            for (Map.Entry<Integer, Integer> e : used.entrySet()) { int off = e.getKey(), k = e.getValue(); if (off % (1 << k) != 0 || off + (1 << k) > n) return "used block " + off + " misaligned"; for (int i = off; i < off + (1 << k); i++) cover[i]++; }
            for (int i = 0; i < n; i++) if (cover[i] != 1) return "unit " + i + " covered " + cover[i] + " times";
            return null;
        }
    }

    /** the model: a binary tree of nodes (free, split or used), searched in full; nothing about free lists, XOR or orders of offsets */
    static final class Model {
        final int max, min; final TreeMap<Long, Integer> node = new TreeMap<>();   // key: size * 2^32 + offset; value 0 free, 1 split, 2 used
        Model(int max, int min) { this.max = max; this.min = min; node.put(key(0, 1 << max), 0); }
        static long key(int off, int size) { return ((long) size << 32) | off; }
        int alloc(int size) {
            if (size <= 0) throw new IllegalArgumentException("size " + size);
            int need = 1; while (need < size) need *= 2; need = Math.max(need, 1 << min);
            if (need > (1 << max)) return -1;
            long best = -1;
            for (Map.Entry<Long, Integer> e : node.entrySet()) { long k = e.getKey(); int sz = (int) (k >>> 32); if (e.getValue() == 0 && sz >= need) { best = k; break; } }   // keys sort by size, then offset
            if (best < 0) return -1;
            int off = (int) best, sz = (int) (best >>> 32);
            while (sz > need) { node.put(key(off, sz), 1); sz /= 2; node.put(key(off, sz), 0); node.put(key(off + sz, sz), 0); }
            node.put(key(off, sz), 2); return off;
        }
        void free(int off) {
            int sz = -1; for (int s = 1; s <= (1 << max); s *= 2) if (Objects.equals(node.get(key(off, s)), 2)) sz = s;
            if (sz < 0) throw new IllegalStateException("not allocated " + off);
            node.put(key(off, sz), 0);
            while (sz < (1 << max)) {
                int parent = off - off % (2 * sz), left = parent, right = parent + sz;
                if (!Objects.equals(node.get(key(left, sz)), 0) || !Objects.equals(node.get(key(right, sz)), 0)) break;
                node.remove(key(left, sz)); node.remove(key(right, sz)); sz *= 2; off = parent; node.put(key(off, sz), 0);
            }
        }
        long freeBytes() { long s = 0; for (Map.Entry<Long, Integer> e : node.entrySet()) if (e.getValue() == 0) s += e.getKey() >>> 32; return s; }
        int largestFree() { int m = 0; for (Map.Entry<Long, Integer> e : node.entrySet()) if (e.getValue() == 0) m = Math.max(m, (int) (e.getKey() >>> 32)); return m; }
    }

    static int passed, failed; static boolean quiet;
    static void test(String name, Supplier<String> body) {
        String err; try { err = body.get(); } catch (RuntimeException e) { err = "threw " + e; }
        if (err == null) passed++; else failed++;
        if (!quiet) System.out.println((err == null ? "  ok   " : "  FAIL ") + name + (err == null ? "" : ": " + err));
    }
    static String same(Object got, Object want) { return Objects.equals(String.valueOf(got), String.valueOf(want)) ? null : "got " + got + ", want " + want; }
    static String ok(Buddy b) { return b.check(); }
    static void suite() {
        test("1. sizes round up to a power of two", () -> { Buddy b = new Buddy(6, 0); int x = b.alloc(3), y = b.alloc(5), z = b.alloc(8);
            return same(x + "/" + b.used.get(x) + " " + y + "/" + b.used.get(y) + " " + z + "/" + b.used.get(z), "0/2 8/3 16/3"); });
        test("2. the first alloc splits the arena down, freeing every upper half", () -> { Buddy b = new Buddy(6, 0); b.alloc(8); return same(b.freeLists(), "8:[8] 16:[16] 32:[32]"); });
        test("3. freeing everything merges back into one block", () -> { Buddy b = new Buddy(6, 0); int[] o = {b.alloc(8), b.alloc(16), b.alloc(4), b.alloc(30)};
            for (int x : o) b.free(x); String e = ok(b); return e != null ? e : same(b.freeLists(), "64:[0]"); });
        test("4. only true buddies merge: blocks at 8 and 16 are neighbours, not buddies", () -> { Buddy b = new Buddy(5, 0); int a = b.alloc(8), c = b.alloc(8), d = b.alloc(8), e = b.alloc(8);
            b.free(c); b.free(d); String x = ok(b); return x != null ? x : same(b.freeLists(), "8:[8, 16]"); });
        test("5. a small alloc uses the smallest free block that fits", () -> { Buddy b = new Buddy(6, 0); b.alloc(4); int d = b.alloc(4);   // a 4 is free at 4; 32 must stay whole
            return same(d + " " + b.freeLists(), "4 8:[8] 16:[16] 32:[32]"); });
        test("6. a full arena refuses; one free makes room again", () -> { Buddy b = new Buddy(4, 0); int a = b.alloc(8), c = b.alloc(8);
            if (b.alloc(1) != -1) return "a full arena gave a block"; b.free(c); return same(b.alloc(5), 8); });
        test("7. the whole arena can be taken; more than it is refused", () -> { Buddy b = new Buddy(5, 0); if (b.alloc(33) != -1) return "gave more than the arena"; return same(b.alloc(32), 0); });
        test("8. double frees and addresses that aren't block starts are refused", () -> { Buddy b = new Buddy(5, 0); int a = b.alloc(16), c = b.alloc(4); b.free(a);
            try { b.free(a); return "double free accepted"; } catch (IllegalStateException e) { }
            try { b.free(c + 1); return "inner address accepted"; } catch (IllegalStateException e) { }
            return ok(b); });
        test("9. the minimum block size applies to tiny requests", () -> { Buddy b = new Buddy(8, 4); int a = b.alloc(1), c = b.alloc(1); return same(a + " " + c + " " + b.used.get(c), "0 16 4"); });
        test("10. one free can merge all the way up", () -> { Buddy b = new Buddy(6, 0); int a = b.alloc(1); b.free(a); return same(b.freeLists(), "64:[0]"); });
        test("11. no merge with a buddy that is split and partly in use", () -> { Buddy b = new Buddy(5, 0); int a = b.alloc(16), c = b.alloc(4), d = b.alloc(4); b.free(c); b.free(a);   // 16..31 is split: 20 is in use
            String x = ok(b); return x != null ? x : same(b.freeLists(), "4:[16] 8:[24] 16:[0]"); });
        test("12. a request of 0 or fewer bytes is refused", () -> { Buddy b = new Buddy(5, 0); try { b.alloc(0); return "0 accepted"; } catch (IllegalArgumentException e) { return null; } });
    }
    static int failsOf(String m) { BUG = m; int f0 = failed, p0 = passed; quiet = true; suite(); quiet = false; BUG = ""; int f = failed - f0; failed = f0; passed = p0; return f; }

    /** one random run: the same random operations on the design and on the model; the first difference or broken invariant fails it */
    static String run(long seed, long[] st) {
        Random rnd = new Random(seed * 0x9E3779B97F4A7C15L); int max = 3 + rnd.nextInt(4), min = rnd.nextInt(20) == 0 ? max + 1 : rnd.nextInt(3);
        Buddy b; try { b = new Buddy(max, min); } catch (IllegalArgumentException e) { st[4]++; return min <= max ? "ctor " + e : null; }
        if (min > max) return "orders " + min + ".." + max + " accepted";
        Model m = new Model(max, min); List<Integer> live = new ArrayList<>(), gone = new ArrayList<>();
        try {
            for (int step = 0; step < 60; step++) {
                int op = rnd.nextInt(6);
                if (op <= 2) {
                    int size = rnd.nextInt((1 << max) + 3) - 1; String a, c;
                    try { a = String.valueOf(b.alloc(size)); } catch (IllegalArgumentException e) { a = "IAE"; }
                    try { c = String.valueOf(m.alloc(size)); } catch (IllegalArgumentException e) { c = "IAE"; }
                    st[0]++; if (!a.equals(c)) return "alloc(" + size + ") " + a + " vs " + c;
                    if (!a.equals("IAE") && !a.equals("-1")) { live.add(Integer.parseInt(a)); gone.remove(Integer.valueOf(Integer.parseInt(a))); }
                } else {
                    int off;
                    if (op <= 3 && !live.isEmpty()) off = live.remove(rnd.nextInt(live.size()));
                    else if (op == 4 && !gone.isEmpty()) off = gone.get(rnd.nextInt(gone.size()));   // a double free (unless the address was handed out again)
                    else off = rnd.nextInt(1 << max);
                    String a = "ok", c = "ok";
                    try { b.free(off); } catch (IllegalStateException e) { a = "ISE"; }
                    try { m.free(off); } catch (IllegalStateException e) { c = "ISE"; }
                    st[1]++; if (!a.equals(c)) return "free(" + off + ") " + a + " vs " + c;
                    if (a.equals("ok")) { live.remove(Integer.valueOf(off)); gone.add(off); st[2]++; }
                }
                if (b.freeBytes() != m.freeBytes() || b.largestFree() != m.largestFree()) return "free bytes " + b.freeBytes() + "/" + b.largestFree() + " vs " + m.freeBytes() + "/" + m.largestFree();
                String e = b.check(); if (e != null) return e;
            }
        } catch (RuntimeException e) { return "threw " + e; }
        return null;
    }
    static int runFails(long[] st) { int f = 0; for (int sd = 1; sd <= 2_000; sd++) if (run(sd, st) != null) f++; return f; }

    /** the fast version, like the kernel's: free lists as doubly linked lists through arrays indexed by block, and one byte per block for its state */
    static final class FastBuddy {
        final int max, min; final int[] next, prev, head; final byte[] freeOrder, usedOrder;   // freeOrder: order of a free block starting here, or -1; usedOrder: order + 1 of a used block, or 0
        FastBuddy(int max, int min) {
            this.max = max; this.min = min; int n = 1 << (max - min); next = new int[n]; prev = new int[n]; freeOrder = new byte[n]; usedOrder = new byte[n];
            head = new int[max + 1]; Arrays.fill(head, -1); Arrays.fill(freeOrder, (byte) -1); push(0, max);
        }
        void push(int i, int k) { next[i] = head[k]; prev[i] = -1; if (head[k] >= 0) prev[head[k]] = i; head[k] = i; freeOrder[i] = (byte) k; }
        void unlink(int i, int k) { if (prev[i] >= 0) next[prev[i]] = next[i]; else head[k] = next[i]; if (next[i] >= 0) prev[next[i]] = prev[i]; freeOrder[i] = -1; }
        int alloc(int size) {
            if (size <= 0) throw new IllegalArgumentException("size " + size);
            int o = Math.max(min, ceilLog2(size)); if (o > max) return -1;
            int k = o; while (k <= max && head[k] < 0) k++; if (k > max) return -1;
            int i = head[k]; unlink(i, k);
            while (k > o) { k--; push(i + (1 << (k - min)), k); }
            usedOrder[i] = (byte) (o + 1); return i << min;
        }
        void free(int off) {
            int i = off >> min; if ((off & ((1 << min) - 1)) != 0 || i < 0 || i >= usedOrder.length || usedOrder[i] == 0) throw new IllegalStateException("not allocated " + off);
            int k = usedOrder[i] - 1; usedOrder[i] = 0;
            while (k < max) { int b = i ^ (1 << (k - min)); if (freeOrder[b] != k) break; unlink(b, k); i = Math.min(i, b); k++; }
            push(i, k);
        }
        String check() {                                                        // the same invariants as Buddy.check, read from the arrays
            int n = 1 << (max - min); int[] cover = new int[n];
            for (int k = min; k <= max; k++) for (int i = head[k], c = 0; i >= 0; i = next[i]) { if (++c > n || freeOrder[i] != k || i % (1 << (k - min)) != 0) return "free list " + k + " broken";
                for (int j = i; j < i + (1 << (k - min)); j++) cover[j]++; if (k < max && freeOrder[i ^ (1 << (k - min))] == k) return "free buddies not merged"; }
            for (int i = 0; i < n; i++) if (usedOrder[i] != 0) for (int j = i; j < i + (1 << (usedOrder[i] - 1 - min)); j++) cover[j]++;
            for (int i = 0; i < n; i++) if (cover[i] != 1) return "block " + i + " covered " + cover[i] + " times";
            return null;
        }
    }
    static String fastRun(long seed, long[] st) {
        Random rnd = new Random(seed * 0x9E3779B97F4A7C15L + 1); int max = 3 + rnd.nextInt(5), min = rnd.nextInt(3); FastBuddy f = new FastBuddy(max, min); List<Integer> live = new ArrayList<>();
        for (int step = 0; step < 80; step++) {
            try {
                if (rnd.nextInt(5) < 3) { int a = f.alloc(1 + rnd.nextInt(1 << max)); st[0]++; if (a >= 0) live.add(a); }
                else if (!live.isEmpty() && rnd.nextInt(4) > 0) { f.free(live.remove(rnd.nextInt(live.size()))); st[1]++; }
                else { int off = rnd.nextInt(1 << max); boolean isLive = live.contains(off); try { f.free(off); if (!isLive) return "freed " + off + " that wasn't allocated"; live.remove(Integer.valueOf(off)); } catch (IllegalStateException e) { if (isLive) return "refused a live block " + off; } }
            } catch (RuntimeException e) { return "threw " + e; }
            String e = f.check(); if (e != null) return e;
        }
        return null;
    }

    /** first fit over an address-ordered free list with coalescing: no rounding, but holes */
    static final class FirstFit {
        final TreeMap<Integer, Integer> free = new TreeMap<>(); final HashMap<Integer, Integer> used = new HashMap<>();
        FirstFit(int n) { free.put(0, n); }
        int alloc(int size) {
            for (Map.Entry<Integer, Integer> e : free.entrySet()) if (e.getValue() >= size) { int off = e.getKey(), len = e.getValue(); free.remove(off); if (len > size) free.put(off + size, len - size); used.put(off, size); return off; }
            return -1;
        }
        void free(int off) {
            Integer len = used.remove(off); if (len == null) throw new IllegalStateException("not allocated " + off);
            int start = off, end = off + len; Map.Entry<Integer, Integer> lo = free.floorEntry(off);
            if (lo != null && lo.getKey() + lo.getValue() == off) { start = lo.getKey(); free.remove(start); }
            Integer hi = free.remove(end); if (hi != null) end += hi;
            free.put(start, end - start);
        }
        long freeBytes() { long s = 0; for (int v : free.values()) s += v; return s; }
    }
    static int sizeOf(Random r) { int p = r.nextInt(100); return p < 70 ? 16 + r.nextInt(241) : p < 95 ? 257 + r.nextInt(3840) : 4097 + r.nextInt(61440); }
    /** the same request stream on a 1 MiB arena: allocate until refused, then free a random live block; 200,000 steps */
    static String frag(boolean buddy) {
        Random r = new Random(91); int n = 1 << 20; Buddy b = buddy ? new Buddy(20, 4) : null; FirstFit ff = buddy ? null : new FirstFit(n);
        List<int[]> live = new ArrayList<>(); long refusals = 0, holes = 0, liveReq = 0, liveGranted = 0, utilAtRefusal = 0, grantedAtRefusal = 0;
        for (int step = 0; step < 200_000; step++) {
            int size = sizeOf(r); int off = buddy ? b.alloc(size) : ff.alloc(size);
            if (off >= 0) { int g = buddy ? 1 << b.used.get(off) : size; live.add(new int[]{off, size, g}); liveReq += size; liveGranted += g; continue; }
            refusals++; long freeB = buddy ? b.freeBytes() : ff.freeBytes(); if (freeB >= size) holes++;
            utilAtRefusal += liveReq; grantedAtRefusal += liveGranted;
            int[] x = live.remove(r.nextInt(live.size())); if (buddy) b.free(x[0]); else ff.free(x[0]); liveReq -= x[1]; liveGranted -= x[2];
        }
        return String.format("refused %,d requests, %,d of them (%.1f%%) while enough bytes were free in total; when refusing, requested bytes live = %.1f%% of the arena, granted = %.1f%%",
            refusals, holes, 100.0 * holes / refusals, 100.0 * utilAtRefusal / refusals / n, 100.0 * grantedAtRefusal / refusals / n);
    }

    public static void main(String[] a) {
        System.out.println("tests:"); suite(); System.out.println("  " + passed + " passed, " + failed + " failed");
        long[] st = new long[5]; int real = runFails(st);
        System.out.println("mutants (each must fail at least one test), and the same mutants in 2,000 random runs:"); int killed = 0;
        for (String mu : MUTANTS) { int f = failsOf(mu); if (f > 0) killed++; BUG = mu; int rf = runFails(new long[5]); BUG = "";
            System.out.printf("  %-64s killed by %d test%s | random runs: fails %,d%n", mu, f, f == 1 ? "" : "s", rf); }
        System.out.println("  " + killed + "/" + MUTANTS.length + " mutants killed");
        System.out.printf("real design fails %d of 2,000 random runs against the tree model (%,d refused orders min > max; allocs %,d, frees tried %,d, frees done %,d)%n", real, st[4], st[0], st[1], st[2]);
        long[] fs = new long[5]; int ff = 0; for (int sd = 1; sd <= 2_000; sd++) if (fastRun(sd, fs) != null) ff++;
        System.out.printf("FastBuddy (linked lists in arrays) breaks an invariant in %d of 2,000 random runs (allocs %,d, frees %,d)%n", ff, fs[0], fs[1]);
        System.out.println("fragmentation, 1 MiB arena, sizes 16 B-64 KiB (70% small, 25% medium, 5% large), 200,000 steps:");
        System.out.println("  buddy (min block 16 B): " + frag(true));
        System.out.println("  first fit:              " + frag(false));
    }
}
```

Real output (JDK 21):

```text
tests:
  ok   1. sizes round up to a power of two
  ok   2. the first alloc splits the arena down, freeing every upper half
  ok   3. freeing everything merges back into one block
  ok   4. only true buddies merge: blocks at 8 and 16 are neighbours, not buddies
  ok   5. a small alloc uses the smallest free block that fits
  ok   6. a full arena refuses; one free makes room again
  ok   7. the whole arena can be taken; more than it is refused
  ok   8. double frees and addresses that aren't block starts are refused
  ok   9. the minimum block size applies to tiny requests
  ok   10. one free can merge all the way up
  ok   11. no merge with a buddy that is split and partly in use
  ok   12. a request of 0 or fewer bytes is refused
  12 passed, 0 failed
mutants (each must fail at least one test), and the same mutants in 2,000 random runs:
  the order is rounded down, not up                                killed by 2 tests | random runs: fails 1,908
  the minimum block size is ignored                                killed by 1 test | random runs: fails 772
  a request of 0 bytes is accepted                                 killed by 1 test | random runs: fails 1,616
  a request for the whole arena is refused                         killed by 1 test | random runs: fails 1,719
  alloc splits the largest free block, not the smallest that fits  killed by 5 tests | random runs: fails 972
  a split forgets to free the upper half                           killed by 10 tests | random runs: fails 1,892
  a double free is not detected (the old header is trusted)        killed by 1 test | random runs: fails 1,878
  the buddy is offset + size, not offset XOR size                  killed by 1 test | random runs: fails 1,055
  a block merges with a buddy that is merely not allocated         killed by 1 test | random runs: fails 321
  free merges only one level                                       killed by 2 tests | random runs: fails 1,397
  a merged block keeps the buddy's address, not the lower one      killed by 2 tests | random runs: fails 1,809
  freeing an address inside a block frees that block               killed by 1 test | random runs: fails 1,908
  12/12 mutants killed
real design fails 0 of 2,000 random runs against the tree model (91 refused orders min > max; allocs 57,244, frees tried 57,296, frees done 16,669)
FastBuddy (linked lists in arrays) breaks an invariant in 0 of 2,000 random runs (allocs 95,968, frees 36,329)
fragmentation, 1 MiB arena, sizes 16 B-64 KiB (70% small, 25% medium, 5% large), 200,000 steps:
  buddy (min block 16 B): refused 96,526 requests, 66,072 of them (68.4%) while enough bytes were free in total; when refusing, requested bytes live = 75.0% of the arena, granted = 99.7%
  first fit:              refused 95,387 requests, 94,652 of them (99.2%) while enough bytes were free in total; when refusing, requested bytes live = 93.4% of the arena, granted = 93.4%
```

## 8. How the built-in pieces work inside
> **In one line:** `TreeSet` and `TreeMap` (red-black trees of boxed keys), `Integer.numberOfLeadingZeros` (one CPU instruction), XOR, arrays as linked lists, and what `new byte[n]` costs in the JVM.
>
> **Picture:** the shop's tools, and the JVM's own shop next door.

- **`TreeSet<Integer>`:** a `TreeMap` underneath, a red-black tree; `add`, `remove`, `contains` and `pollFirst` (remove and return the smallest) are O(log n) and each element is a boxed `Integer` in a tree node of five references. Correct and simple, but every operation chases pointers and allocates; that's most of the gap between the tested design (1.66–2.02 million pairs a second) and `FastBuddy` (26.09–33.34).
- **`TreeMap.floorEntry(k)`:** the entry with the greatest key ≤ k; `FirstFit` uses it to find the hole just before a freed block, and the "inner address" bug uses it to find the block an address falls in.
- **`Integer.numberOfLeadingZeros(x)`:** the number of zero bits above the highest one bit; HotSpot turns it into `LZCNT` on x86 (as I know it), so `⌈log₂ size⌉` is one instruction plus a subtraction.
- **`off ^ (1 << k)`:** flips bit k: left half ↔ right half. Aligned blocks of order k have their low k bits zero, so flipping bit k is exactly "the other half of the parent".
- **Linked lists through arrays (`FastBuddy`):** `next[i]`, `prev[i]` and `head[k]` are `int`s, so pushing and unlinking a block are a few array writes with no allocation; `freeOrder[b] == k` answers "is my buddy free at my order?" in one read. The kernel keeps the same lists in `struct page` (as I know it).
- **`new byte[n]`:** the JVM bumps a pointer in the thread's TLAB (thread-local allocation buffer), then must **zero** the n bytes; when the young generation fills up, a GC copies the live arrays and drops the rest. Here that cost 1.98–2.32 million pairs a second for blocks averaging about 2.4 KB, mostly zeroing and GC, not finding space.
- **`HashMap<Integer, Integer>` header:** only for the double-free bug, to imitate the header a C allocator would read from freed memory.

## 9. Dry run of four tests
> **In one line:** follow four tests through the free lists by hand.
>
> **Picture:** the breaks of the bar drawn on paper.

1. **Test 2, arena 64, `alloc(8)`:** order 3. Free lists: only 64:[0]. Split: k 6 → 5, free 32 at 32; k 5 → 4, free 16 at 16; k 4 → 3, free 8 at 8. Return 0. Free lists: `8:[8] 16:[16] 32:[32]`.
2. **Test 4, arena 32, four `alloc(8)`:** offsets 0, 8, 16, 24. Free 8: its buddy is `8 XOR 8 = 0`, in use, stop: 8:[8]. Free 16: buddy `16 XOR 8 = 24`, in use, stop: 8:[8, 16]. 8 and 16 touch, but they came from different splits (8 is the right half of 0..15, 16 the left half of 16..31), so they must not merge.
3. **Test 11, arena 32:** `alloc(16)` = 0 (free 16:[16]); `alloc(4)` splits 16 → 8 at 24, 4 at 20, returns 16; `alloc(4)` = 20. Free 16: buddy 20 in use, stop: 4:[16]. Free 0: buddy `0 XOR 16 = 16`; free list 16 doesn't contain 16 (only a 4-byte piece starts there), stop. Result `4:[16] 8:[24] 16:[0]`. The bug that checks only "is 16 allocated?" says no and merges 0..31 while 20..23 is in use.
4. **Test 10, arena 64, `alloc(1)` then `free(0)`:** the alloc splits 64 down to 1, leaving 1:[1] 2:[2] 4:[4] … 32:[32]. The free finds buddy 1 at order 0, merges to 0/2; buddy 2 at order 1, merges to 0/4; … six merges to 64:[0].

## 10. Fragmentation and speed, measured
> **In one line:** buddy wastes space inside blocks but its free space stays usable; first fit wastes nothing inside blocks but leaves holes and is slow to search; the array-based buddy did 26.09–33.34 million alloc + free pairs a second.
>
> **Picture:** a shop that only sells whole halves against one that cuts any size and ends up with crumbs.

```java
import java.util.*;
public class BuddyTimed {                                                       // Day 91: alloc + free pairs a second for the buddy designs, first fit, and the JVM's own new byte[]
    interface Alloc { int alloc(int size); void free(int off); }
    static final int ORDER = 26, MIN = 4, LIVE = 4096;                         // a 64 MiB arena, 16-byte minimum blocks, 4,096 live blocks
    static int[] SIZES;
    static double run(String name, Alloc a, int ops, long[] check) {
        int[] off = new int[LIVE], sz = new int[LIVE]; Arrays.fill(off, -1); Random r = new Random(9191); long sum = 0; int refused = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < ops; i++) {
            int s = r.nextInt(LIVE);
            if (off[s] >= 0) a.free(off[s]);
            int size = SIZES[i & (SIZES.length - 1)]; off[s] = a.alloc(size); sz[s] = size;
            if (off[s] < 0) refused++; else sum += off[s];
        }
        long ns = System.nanoTime() - t0;
        for (int s = 0; s < LIVE; s++) if (off[s] >= 0) a.free(off[s]);         // everything back: the arena must be whole again
        check[0] = sum; check[1] = refused; return ops / (ns / 1e3);
    }
    public static void main(String[] args) {
        Random g = new Random(91); SIZES = new int[1 << 16]; for (int i = 0; i < SIZES.length; i++) SIZES[i] = BuddyLab.sizeOf(g);
        int ops = 2_000_000;
        for (int w = 0; w < 2; w++) {                                           // warm up the JIT on every variant
            BuddyLab.Buddy b = new BuddyLab.Buddy(ORDER, MIN); run("", new Alloc() { public int alloc(int s) { return b.alloc(s); } public void free(int o) { b.free(o); } }, 300_000, new long[2]);
            BuddyLab.FastBuddy f = new BuddyLab.FastBuddy(ORDER, MIN); run("", new Alloc() { public int alloc(int s) { return f.alloc(s); } public void free(int o) { f.free(o); } }, 300_000, new long[2]);
            BuddyLab.FirstFit ff = new BuddyLab.FirstFit(1 << ORDER); run("", new Alloc() { public int alloc(int s) { return ff.alloc(s); } public void free(int o) { ff.free(o); } }, 100_000, new long[2]);
        }
        long[] c1 = new long[2], c2 = new long[2], c3 = new long[2], c4 = new long[2];
        BuddyLab.Buddy b = new BuddyLab.Buddy(ORDER, MIN);
        double tb = run("buddy", new Alloc() { public int alloc(int s) { return b.alloc(s); } public void free(int o) { b.free(o); } }, ops, c1);
        BuddyLab.FastBuddy f = new BuddyLab.FastBuddy(ORDER, MIN);
        double tf = run("fast", new Alloc() { public int alloc(int s) { return f.alloc(s); } public void free(int o) { f.free(o); } }, ops, c2);
        BuddyLab.FirstFit ff = new BuddyLab.FirstFit(1 << ORDER);
        double tff = run("firstfit", new Alloc() { public int alloc(int s) { return ff.alloc(s); } public void free(int o) { ff.free(o); } }, ops / 4, c3);
        byte[][] keep = new byte[LIVE][]; long[] jsum = {0};
        double tj = run("jvm", new Alloc() { int slot; public int alloc(int s) { byte[] x = new byte[s]; keep[slot++ & (LIVE - 1)] = x; jsum[0] += x.length; return 0; } public void free(int o) { } }, ops, c4);
        System.out.printf("%-58s %7.2f  refused %d, whole again %s%n", "buddy, TreeSet free lists (the tested design)", tb, c1[1], b.freeBytes() == 1L << ORDER);
        System.out.printf("%-58s %7.2f  refused %d, whole again %s, invariants %s%n", "buddy, linked lists in arrays (FastBuddy)", tf, c2[1], f.head[ORDER] == 0, f.check() == null ? "ok" : "BROKEN");
        System.out.printf("%-58s %7.2f  refused %d, whole again %s (%,d pairs)%n", "first fit, TreeMap of holes", tff, c3[1], ff.freeBytes() == 1L << ORDER && ff.free.size() == 1, ops / 4);
        System.out.printf("%-58s %7.2f  bytes allocated %,d%n", "new byte[size] (the JVM's allocator and GC)", tj, jsum[0]);
        System.out.println("(million alloc + free pairs a second, one thread, 4,096 live blocks of 16 B-64 KiB in a 64 MiB arena)");
    }
}
```

Real output (JDK 21):

```text
buddy, TreeSet free lists (the tested design)                 1.94  refused 0, whole again true
buddy, linked lists in arrays (FastBuddy)                    31.81  refused 0, whole again true, invariants ok
first fit, TreeMap of holes                                   0.11  refused 0, whole again true (500,000 pairs)
new byte[size] (the JVM's allocator and GC)                   1.98  bytes allocated 4,722,837,684
(million alloc + free pairs a second, one thread, 4,096 live blocks of 16 B-64 KiB in a 64 MiB arena)
```

| One thread, 4,096 live blocks of 16 B–64 KiB in a 64 MiB arena | Million alloc + free pairs a second (7 runs) |
|---|---|
| buddy, `TreeSet` free lists (the tested design) | 1.66–2.02 |
| buddy, linked lists in arrays (`FastBuddy`) | 26.09–33.34 |
| first fit, `TreeMap` of holes | 0.10–0.11 |
| `new byte[size]` (the JVM's allocator and GC) | 1.98–2.32 |

- **Fragmentation (`BuddyLab`'s last lines, deterministic):** with the same 200,000 requests on a 1 MiB arena, the buddy allocator first said no when requested bytes filled 75.0% of the arena; it had handed out 99.7%, so a quarter was rounding. First fit said no at 93.4%, with no rounding at all, but 99.2% of its refusals happened while enough bytes were free in total, in holes too small; for buddy it was 68.4%.
- **Speed:** both buddy versions do at most `maxOrder − minOrder` splits or merges per call (22 here), so their cost doesn't grow with the number of live blocks. The array version is 14–19 times faster (by run) than the `TreeSet` version only because of the data structure (section 8). First fit walks its holes from the lowest address on every request, so it gets slower as holes pile up; here it was the slowest by far. (In this run of 4,096 live blocks I didn't count the holes it walked, so that is my reading of the code, not a measurement.)
- **`new byte[]` isn't a fair rival:** it zeroes every block and pays for garbage collection, but it has no free at all; it's here to show the order of magnitude a managed runtime pays.
- **What real allocators do, as I know them:** small objects never reach the buddy allocator; a slab allocator (kernel) or size classes with thread caches (jemalloc, tcmalloc) serve them from pages that the page allocator handed out in bulk.

## 11. Extensibility: likely follow-ups
> **In one line:** threads, small objects, realloc, bitmaps instead of lists, and giving memory back.
>
> **Picture:** more clerks, a sweet counter for single squares, and a bar that can grow.

- **Threads:** one lock per arena is simplest; Linux adds per-CPU lists of single pages so most order-0 allocations take no lock at all, and several arenas cut contention (jemalloc gives threads different arenas).
- **Small objects (slab allocator):** take one page (order 0) or a few, cut it into equal slots for one size (64-byte objects, say), keep a free list of slots; the page goes back to the buddy allocator when all its slots are free. This removes rounding for small sizes.
- **`realloc` in place:** to grow a block of order k, check whether its buddy is free (and the block is the left half); if so, merge without copying. Otherwise allocate, copy, free.
- **Bitmaps instead of lists:** one bit per buddy pair saying "exactly one of the two is free" (the classic trick, as I know it): free toggles the bit, and if it becomes 0 both are free and merge. Very compact; finding a free block then needs a list or a scan.
- **Netty's pooled buffers, as I know them:** a 16 MiB chunk (older versions) managed as a binary tree of pages, in the spirit of a buddy allocator, with small sizes served by subpages, all per thread-local caches.
- **Giving memory back:** when the arena is mostly free, release whole top-order blocks to the OS (`madvise`/`munmap` in C).
- **Alignment requests:** a block of order k is aligned to `2^k`, so "4 KiB aligned" just means order ≥ 12.

## 12. Common mistakes
> **In one line:** rounding the wrong way, the wrong buddy, merging with a split buddy, stopping merges early, and trusting the caller's pointer.

1. **Rounding the order down,** or forgetting the minimum block.
2. **Buddy = `off + size`:** wrong for right halves.
3. **Merging when the buddy is "not allocated"** instead of "free at the same order".
4. **Merging one level only,** or keeping the higher address.
5. **Forgetting to free the upper halves when splitting.**
6. **Splitting the largest free block** instead of the smallest that fits.
7. **Trusting a header in freed memory:** double frees corrupt the free lists.
8. **Accepting inner pointers in `free`.**
9. **Ignoring internal fragmentation:** a 65-byte request takes 128 bytes.
10. **Using a buddy allocator for tiny objects** without a slab or size classes on top.

## 13. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.

- [ ] Order = `max(minOrder, ⌈log₂ size⌉)`; 0 and negative sizes refused; the whole arena allowed.
- [ ] The smallest free order that fits; every split frees its upper half.
- [ ] Buddy = `off XOR 2^k`; merge only with a free block of the same order; keep going up; keep the lower address.
- [ ] Double frees and inner addresses rejected from the allocator's own records.
- [ ] Invariants: every byte in one block, blocks aligned, no free buddy pairs left.
- [ ] How free lists are stored (sorted sets, linked lists, bitmaps) and what each op costs.
- [ ] Threads: one lock, per-CPU caches, or several arenas.
- [ ] Small objects: slab or size classes on top.
- [ ] How fragmentation is measured and reported (`buddyinfo`-style counts per order).

## 14. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How does a buddy allocator work?** Blocks are powers of two; allocate by splitting the smallest free block that fits in halves; free by merging with the buddy while it's free.
2. **How do you find the buddy?** `off XOR size`: aligned blocks differ from their buddy only in the bit for their size.
3. **Why powers of two?** Every block has exactly one buddy at a computable address, so merging is O(log n) without searching, and blocks are naturally aligned.
4. **Internal or external fragmentation?** Buddy trades internal (rounding, here a quarter of the arena) for low external; first fit has no internal waste but holes (here 99.2% of its refusals had enough free bytes in total).
5. **What's the complexity?** O(maxOrder) splits or merges per call, plus the cost of the free-list operations: O(1) with linked lists, O(log n) with sorted sets.
6. **How does Linux use it?** For physical pages: free lists per order (0–10) per zone; slab allocators and per-CPU page lists sit on top.
7. **Why merge only with a free buddy of the same order?** A buddy can be split with parts in use; merging would hand out bytes someone owns.
8. **How do you detect double frees?** Keep your own record of allocated blocks (or a bit per block) and check it on free; never trust a size written in freed memory.
9. **How do you reduce rounding waste?** Size classes or slabs for small sizes; for large ones, allocate several smaller blocks or round to a page multiple instead.
10. **Thread safety?** A lock per arena, several arenas, and per-CPU caches for the most common small orders.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Two buffers occasionally contain each other's data."** Overlapping blocks: the order rounded down, a wrong buddy, a merge with a split buddy, or a double free that put a block on a list twice.
2. **"Free memory is high but large allocations fail."** External fragmentation: long-lived small blocks pinning big regions; check per-order counts, group long-lived allocations, or use a separate arena for them.
3. **"Memory use is 40% above what the program asks for."** Rounding: requests just above a power of two (65, 130, 257 bytes); add size classes or change the request sizes.
4. **"After a burst, the arena never becomes whole again."** Merges stop early, or some upper halves were never freed during splits (a leak at every split).
5. **"A crash happens long after a buggy free."** A double free or an inner pointer accepted silently; reject them at the call.
6. **"Allocation got slow as the program ran."** A first-fit or sorted-list design walking ever more holes; a buddy allocator's cost doesn't grow with the number of blocks.

## 16. Quick revision
> **In one line:** the pocket card.

- **Practice:** [Day 91 practice problems](day-91-practice-problems.md): 6 change requests with model answers (A1–A6) and 6 Java problems (C1–C6).
- Order = `max(minOrder, ⌈log₂ size⌉)`; smallest free order that fits; split, freeing upper halves.
- Buddy = `off XOR 2^k`; merge while it's free at the same order; lower address.
- Reject double frees and inner pointers from your own records.
- Here: buddy refused at 75.0% requested / 99.7% granted; first fit at 93.4% but 99.2% of refusals with enough free bytes; `FastBuddy` 26.09–33.34 million pairs a second, the `TreeSet` design 1.66–2.02.
