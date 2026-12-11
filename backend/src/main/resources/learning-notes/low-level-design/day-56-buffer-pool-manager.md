# Day 56: Design a Buffer Pool Manager (a fixed set of memory frames caching disk pages: a page table, a free list, pin counts so pages in use are never evicted, dirty flags so changed pages are written back before their frame is reused, and three eviction policies, LRU, CLOCK and LRU-2, measured against Belady's optimum on a workload with and without a large scan)

**Goal:**
- Design the layer between a database's index or table code and the disk, as in an LLD round: fetch a page, use it, unpin it, and let the pool decide what to keep in memory and when to write.
- Know what interviewers probe: why pin counts, why the dirty flag must be sticky, when a dirty page is written, LRU vs CLOCK vs LRU-K, what a sequential scan does to LRU, what happens when every frame is pinned, and how threads share the pool.
- Ready for: "Design a buffer pool", "Design a page cache", "How does a database decide which pages stay in memory?", "Why not just use LRU?", "What is a pin leak?", "How would you make it thread-safe?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. The "disk" is a `HashMap` of 16-byte pages that counts reads and writes; the workloads are synthetic and seeded.
- `BufferPool` printed the same output on 6 runs (md5 `848f8fc2`), and the pasted output is a 7th. Its 12 tests passed, all 8 planted bugs (mutants) were killed, and the real design failed 0 of 2,000 random scripts checked against a model of each page's bytes and pins, with every invariant checked after **every** step.
- `BPRace` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - The design compiled and passed on the first run. My first demo printed what write-through "would" write as 10% of the lookups (20,000), an estimate, and said write-back wrote "far fewer". I changed the program to count the real dirty unpins (20,228), and the comparison is only **1.2x** for LRU at 64 frames: with a 26% hit rate, most dirty pages are evicted before they are changed again. The sentence now gives the measured ratio.
  - **The scan workload, changed twice.** My first version inserted a 2,000-page scan after every 18,000 lookups. Its hit rates (LRU 23.5%, LRU-2 33.9%) looked like scan damage, but dividing by the lookups alone gave almost the same rates as without scans (LRU 26.1% → 26.2% at 64 frames), so that workload didn't show scan pollution at all: the hot pages came back within a few hundred lookups. I added a measured "hit rate on the lookups alone" to the output, then changed the workload to a report running **alongside** the lookups (half the accesses scan 50,000 cold pages in order), which is the case that hurts in practice. The numbers here are from that version.
  - To name which tests kill each mutant (section 6), I ran a throwaway copy of `BufferPool` once with every test result printed; that copy was deleted.
- **What the runs showed:**
  - **LRU-2 beat LRU and CLOCK on both workloads** (37.7% against 26.1% and 25.3% on point lookups; 17.8% against 9.0% and 8.5% with a report scanning alongside), but all three were well below Belady's optimum (51.3% and 25.4%), which needs to know the future.
  - **A scan floods LRU, not LRU-2:** at 512 frames the report cut the lookups' hit rate from 72.9% to 46.3% with LRU, and only from 76.5% to 74.4% with LRU-2.
  - **The model check finds correctness bugs, not policy bugs:** the six mutants that lose data or break the rules failed 1,444 to 1,993 of 2,000 random scripts; the two that only choose a worse victim failed 0, and only the hand-written policy tests catch them.
  - **Threads need two kinds of latch:** with one pool latch and a latch per page, 4 threads never lost an increment; with the pool latch alone they lost 33–81 of 800,000 in every run; with no latches the page table itself broke in every run.
- Builds on low-level design [Day 10](day-10-lru-lfu-cache.md) (LRU and LFU caches), [Day 41](day-41-connection-pool.md) (borrowing and returning a limited resource), [Day 52](day-52-write-ahead-log.md) (durability) and [Day 55](day-55-b-plus-tree-index.md) (the index that sits on top of a buffer pool).

---

## 1. Words you need today
> **In one line:** a buffer pool keeps copies of disk pages in a fixed number of memory frames and decides which page to throw out when it needs room.
>
> **Picture:** a reading room with 64 desks: a book is fetched from the store room onto a desk, readers mark when they are using it, and a librarian decides which book to send back when a new one is needed.

- **Page:** a fixed-size block of the file (8 KB in PostgreSQL, 16 KB in InnoDB, as I know them; 16 bytes here). **Page id:** its number.
- **Frame:** a slot in memory that can hold one page. The pool has a fixed number of frames.
- **Page table:** a map from page id to the frame holding it (a hash map here). It is not the operating system's page table.
- **Free list:** frames holding nothing; they are used before anything is evicted.
- **Pin count:** how many users are using the page now. A pinned page (pin > 0) must never be evicted, because someone holds a pointer into its frame.
- **Dirty flag:** the page in memory differs from the disk copy; it must be written back before its frame is reused.
- **Replacer (eviction policy):** chooses a victim among unpinned frames. **LRU** evicts the page used longest ago; **CLOCK** approximates it with one reference bit per frame and a sweeping hand; **LRU-K** evicts the page whose K-th most recent use is oldest (K = 2 here).
- **Hit rate:** the share of fetches found in memory. **Belady's MIN:** the best possible policy, evicting the page used furthest in the future; it needs the future, so it's only a yardstick.
- **Write-back vs write-through:** write-back writes a dirty page when it is evicted or flushed; write-through writes on every change.

## 2. Requirements
> **In one line:** a page cache that never loses a write and never pulls a page out from under its user.
>
> **Picture:** the reading room's rules: no book is taken from a desk while someone reads it, and any notes in its margins are copied into the store room's copy before it goes back.

**Functional:**
- `fetch(pageId)` returns the page pinned (reading it from disk on a miss), or `null` if every frame is pinned.
- `unpin(pageId, dirty)` drops one pin and records whether the caller changed the page; it returns false if the page isn't pinned.
- `newPage()` allocates a page id and returns a zeroed, pinned page. `delete(pageId)` frees it, but not while it is pinned.
- `flush(pageId)` and `flushAll()` write pages to disk and clear their dirty flags.
- The eviction policy is pluggable: LRU, CLOCK or LRU-2.

**Non-functional:**
- **Invariants after every operation:** every page-table entry points to a frame holding that page; no frame is in two places; free frames are empty; frames used + free = the pool size; a frame is evictable exactly when its pin count is 0; the replacer's count of evictable frames matches.
- **No lost writes:** after `flushAll`, the disk holds every page's last bytes.
- `fetch` and `unpin` are O(1) apart from the victim search (O(frames) here; O(1) with linked lists or a heap).
- Safe under several threads (section 10).

## 3. Entities and responsibilities
> **In one line:** frames hold bytes, the pool owns the bookkeeping, the replacer only picks victims, and the disk only counts.
>
> **Picture:** desks, the front desk's ledger, the librarian's rule for what to send back, and the store room.

| Entity | Holds | Responsible for |
|---|---|---|
| `Frame` | `pageId`, `pin`, `dirty`, `data` | one page in memory |
| `Pool` | frames, `table`, `free`, `rep`, hit and miss counts | fetch, unpin, newPage, flush, delete, `check()` |
| `Replacer` | per-frame history, which frames are evictable | `accessed`, `setEvictable`, `victim`, `remove` |
| `Lru`, `Clock`, `Lru2` | last use; a reference bit and a hand; the last two uses | three ways to choose a victim |
| `Disk` | pages by id, read and write counts | the slow storage underneath |

Why the replacer doesn't know about pins: the pool tells it which frames are evictable (`setEvictable`), so a policy is a small class with one job and can be swapped without touching the pin and dirty logic. BusTub, the teaching database used in CMU's database course, splits it the same way, as I know it.

## 4. The flow of fetch, unpin and eviction
> **In one line:** look in the table; on a miss take a free frame or a victim, write the victim back if dirty, read the new page, pin it.
>
> **Picture:** the reader asks for a book; if it's on a desk, they get it; if not, the librarian clears a desk, copying notes back if there are any, and fetches the book.

**fetch(pid):**
1. If `table` has pid: a **hit**; pin it (pin + 1, record the use, mark it not evictable) and return the frame.
2. Otherwise a **miss**: take a frame from the free list; if there is none, ask the replacer for a victim among unpinned frames. If there is no victim either, return `null`: every frame is pinned.
3. If the victim is dirty, **write it to disk first**. Remove the victim's page from `table` and the replacer.
4. Read pid from disk into the frame, set `dirty = false`, add pid to `table`, pin it.

**unpin(pid, dirty):** if the page isn't here or isn't pinned, return false. Otherwise `frame.dirty |= dirty` (sticky: a clean unpin never clears another user's change), pin − 1, and if the pin count reaches 0, tell the replacer the frame is evictable.

**newPage():** like a miss, but the page id comes from the disk's allocator and the frame is zeroed and marked dirty (the page doesn't exist on disk yet).

**delete(pid):** refuse if pinned; otherwise remove it from `table` and the replacer, empty the frame, put it on the free list, and free the page on disk.

**The three policies:**
- **LRU:** remember each frame's last use; evict the evictable frame with the oldest one.
- **CLOCK:** each use sets the frame's reference bit. To find a victim, the hand sweeps the frames: an evictable frame with its bit set gets the bit cleared and a second chance; the first evictable frame with its bit clear is the victim.
- **LRU-2:** remember each frame's last two uses. A frame used only once has infinite "backward 2-distance" and goes first (oldest single use first); otherwise evict the frame whose second-to-last use is oldest. A page read once by a scan never reaches its second use, so it never pushes out pages used twice.

## 5. APIs
> **In one line:** five calls on the pool, four on the replacer.
>
> **Picture:** the front desk's forms.

```java
Frame fetch(int pageId);                 // pinned, or null if every frame is pinned
boolean unpin(int pageId, boolean dirty); // false if not pinned here
Frame newPage();                         // a fresh id, zeroed, pinned, dirty
boolean flush(int pageId); void flushAll();
boolean delete(int pageId);              // false if pinned
String check();                          // null if every rule holds

interface Replacer { void accessed(int frame, long time); void setEvictable(int frame, boolean e); int victim(); void remove(int frame); }
```

Callers must pair every `fetch` with exactly one `unpin`. In real code that pairing is wrapped in a guard object or try/finally (a "page guard" in BusTub, as I know it), because one forgotten unpin on an error path pins a frame forever (section 7's pin-leak demo).

## 6. The key design decisions
> **In one line:** each decision below has a planted bug that breaks it, and a test that catches the bug.
>
> **Picture:** the reading room's rulebook, with the incident that led to each rule.

1. **Pinned frames are never victims.** Mutant `EvictPinned` forgets to mark a re-pinned page unevictable, so a page in use can be evicted and its frame refilled under the user. Only the random script (test 12) caught it: the hand-written tests never re-pin a page and then force an eviction. It failed 1,611 of 2,000 random scripts.
2. **Write back dirty victims before reuse.** Mutant `NoWriteBack` loses changes (tests 3, 4, 5 and 12).
3. **Remove the victim's page-table entry.** Mutant `StaleTable` keeps it, so a later fetch of the old page returns a frame holding a different page: 8 of 12 tests fail.
4. **The dirty flag is sticky (`|=`).** Mutant `DirtyOverwrite` sets `dirty = flag`, so a reader's clean unpin after a writer's dirty one loses the write (tests 5 and 12).
5. **Every fetch pins, hits included.** Mutant `HitNoPin` doesn't pin on a hit, so the second unpin fails and the page is evictable while in use (tests 6 and 12).
6. **CLOCK must honour the reference bit.** Mutant `ClockIgnoresRef` turns CLOCK into FIFO. Every answer is still right, so only test 8 catches it.
7. **LRU-2 must look at the second-to-last use.** Mutant `Lru2IsLru` turns it into LRU; only test 9 catches it.
8. **Never delete a pinned page.** Mutant `DeletePinned` frees a frame someone is using (tests 10 and 12).
9. **The model checks correctness; hand tests check policy.** The random scripts know each page's bytes and pins, not which page should have been evicted, so they can't tell a worse policy from a good one: 0 of 2,000 failures for both policy mutants.

## 7. The full program
> **In one line:** the pool, three replacers, the checker, 8 mutants, 12 tests, a model on 2,000 random scripts, and a workload demo.
>
> **Picture:** a working reading room, an inspector, and eight sabotaged copies of it.

```java
import java.util.*;
public class BufferPool {                                                       // a buffer pool manager: page table, free list, pins, dirty write-back, LRU / CLOCK / LRU-2; 12 tests, 8 mutants, a model
    static final int PAGE = 16;                                                 // bytes per page here (real systems: 4-16 KB)
    static final class Disk {                                                   // the "disk": counts every page read and write
        final Map<Integer, byte[]> pages = new HashMap<>(); int reads, writes, next;
        void read(int id, byte[] buf) { reads++; byte[] p = pages.get(id); if (p == null) Arrays.fill(buf, (byte) 0); else System.arraycopy(p, 0, buf, 0, PAGE); }
        void write(int id, byte[] buf) { writes++; pages.put(id, buf.clone()); }
        int allocate() { return next++; }
        void free(int id) { pages.remove(id); }
        byte[] peek(int id) { return pages.getOrDefault(id, new byte[PAGE]); }
    }
    interface Replacer { void accessed(int f, long t); void setEvictable(int f, boolean e); int victim(); void remove(int f); boolean isEvictable(int f); int size(); }
    static abstract class Base implements Replacer {                            // shared bookkeeping: which frames are present and evictable
        final boolean[] present, evictable; int size;
        Base(int n) { present = new boolean[n]; evictable = new boolean[n]; }
        public void accessed(int f, long t) { present[f] = true; touch(f, t); }
        abstract void touch(int f, long t);
        public void setEvictable(int f, boolean e) { if (!present[f] || evictable[f] == e) return; evictable[f] = e; size += e ? 1 : -1; }
        public void remove(int f) { if (evictable[f]) size--; evictable[f] = false; present[f] = false; forget(f); }
        void forget(int f) {}
        public boolean isEvictable(int f) { return evictable[f]; }
        public int size() { return size; }
    }
    static class Lru extends Base {                                             // evict the frame used longest ago
        final long[] last; Lru(int n) { super(n); last = new long[n]; }
        void touch(int f, long t) { last[f] = t; }
        public int victim() { int b = -1; for (int f = 0; f < last.length; f++) if (evictable[f] && (b < 0 || last[f] < last[b])) b = f; return b; }
    }
    static class Clock extends Base {                                           // a hand sweeps the frames; a set reference bit buys one more lap
        final boolean[] ref; int hand; Clock(int n) { super(n); ref = new boolean[n]; }
        void touch(int f, long t) { ref[f] = true; }
        void forget(int f) { ref[f] = false; }
        public int victim() {
            if (size == 0) return -1;
            while (true) { int f = hand; hand = (hand + 1) % ref.length; if (evictable[f]) { if (secondChance(f)) ref[f] = false; else return f; } }
        }
        boolean secondChance(int f) { return ref[f]; }
    }
    static class Lru2 extends Base {                                            // LRU-K with K = 2: evict the largest distance back to the 2nd-last use; one use = infinite
        final long[] last, prev; final int[] uses; Lru2(int n) { super(n); last = new long[n]; prev = new long[n]; uses = new int[n]; }
        void touch(int f, long t) { prev[f] = last[f]; last[f] = t; uses[f]++; }
        void forget(int f) { uses[f] = 0; }
        long key(int f) { return uses[f] < 2 ? last[f] - Long.MAX_VALUE / 2 : prev[f]; }   // single-use frames first (oldest first), then oldest 2nd-last use
        public int victim() { int b = -1; for (int f = 0; f < last.length; f++) if (evictable[f] && (b < 0 || key(f) < key(b))) b = f; return b; }
    }
    static final class Frame { int pageId = -1, pin; boolean dirty; final byte[] data = new byte[PAGE]; }
    static class Pool {
        final Frame[] frames; final Map<Integer, Integer> table = new HashMap<>(); final ArrayDeque<Integer> free = new ArrayDeque<>();
        final Disk disk; final Replacer rep; long time; int hits, misses;
        Pool(int n, Disk disk, String policy) { this.disk = disk; frames = new Frame[n]; for (int i = 0; i < n; i++) { frames[i] = new Frame(); free.add(i); } rep = replacer(policy, n); }
        Replacer replacer(String p, int n) { return switch (p) { case "LRU" -> new Lru(n); case "CLOCK" -> new Clock(n); default -> new Lru2(n); }; }
        Frame fetch(int pid) {                                                  // returns the page pinned, or null if every frame is pinned
            time++; Integer f = table.get(pid);
            if (f != null) { hits++; hit(frames[f], f); return frames[f]; }
            misses++; int v = grab(); if (v < 0) return null;
            Frame fr = frames[v]; fr.pageId = pid; fr.dirty = false; disk.read(pid, fr.data); table.put(pid, v); pin(fr, v); return fr;
        }
        void hit(Frame fr, int f) { pin(fr, f); }
        void pin(Frame fr, int f) { fr.pin++; rep.accessed(f, time); rep.setEvictable(f, false); }
        int grab() {                                                            // a free frame first, else a victim; a dirty victim is written back first
            if (!free.isEmpty()) return free.poll();
            int v = rep.victim(); if (v < 0) return -1;
            Frame old = frames[v]; if (old.dirty) writeBack(old); dropOld(old); rep.remove(v); return v;
        }
        void writeBack(Frame old) { disk.write(old.pageId, old.data); }
        void dropOld(Frame old) { table.remove(old.pageId); }
        boolean unpin(int pid, boolean dirty) {
            Integer f = table.get(pid); if (f == null || frames[f].pin == 0) return false;
            Frame fr = frames[f]; markDirty(fr, dirty); if (--fr.pin == 0) rep.setEvictable(f, true); return true;
        }
        void markDirty(Frame fr, boolean dirty) { fr.dirty |= dirty; }       // sticky: a clean unpin must not undo another user's write
        Frame newPage() {
            time++; int v = grab(); if (v < 0) return null;
            Frame fr = frames[v]; fr.pageId = disk.allocate(); Arrays.fill(fr.data, (byte) 0); fr.dirty = true; table.put(fr.pageId, v); pin(fr, v); return fr;
        }
        boolean flush(int pid) { Integer f = table.get(pid); if (f == null) return false; disk.write(pid, frames[f].data); frames[f].dirty = false; return true; }
        void flushAll() { for (Frame fr : frames) if (fr.pageId >= 0 && fr.dirty) { disk.write(fr.pageId, fr.data); fr.dirty = false; } }
        boolean delete(int pid) {
            Integer f = table.get(pid);
            if (f != null) { if (pinnedBlocksDelete(frames[f])) return false; table.remove(pid); rep.remove(f); Frame fr = frames[f]; fr.pageId = -1; fr.pin = 0; fr.dirty = false; free.add(f); }
            disk.free(pid); return true;
        }
        boolean pinnedBlocksDelete(Frame fr) { return fr.pin > 0; }
        String check() {                                                        // the invariants, checked after every step of the model runs
            Set<Integer> used = new HashSet<>(); int evictable = 0;
            for (var e : table.entrySet()) { int f = e.getValue(); Frame fr = frames[f];
                if (!used.add(f)) return "two pages in frame " + f;
                if (fr.pageId != e.getKey()) return "table says page " + e.getKey() + " is in frame " + f + " but it holds " + fr.pageId;
                if (fr.pin < 0) return "negative pin";
                if (rep.isEvictable(f) != (fr.pin == 0)) return "frame " + f + " evictable=" + rep.isEvictable(f) + " with pin " + fr.pin;
                if (fr.pin == 0) evictable++; }
            for (int f : free) { if (used.contains(f)) return "frame " + f + " free and used"; if (frames[f].pageId != -1 || frames[f].pin != 0) return "free frame " + f + " not empty"; }
            if (table.size() + free.size() != frames.length) return "frames lost: " + table.size() + " used + " + free.size() + " free of " + frames.length;
            if (rep.size() != evictable) return "replacer has " + rep.size() + " evictable, expected " + evictable;
            return null;
        }
    }
    // ---- planted bugs (mutants) ----
    static class EvictPinned extends Pool { EvictPinned(int n, Disk d, String p) { super(n, d, p); } void pin(Frame fr, int f) { fr.pin++; rep.accessed(f, time); } }   // a re-pinned page stays evictable
    static class NoWriteBack extends Pool { NoWriteBack(int n, Disk d, String p) { super(n, d, p); } void writeBack(Frame old) {} }
    static class StaleTable extends Pool { StaleTable(int n, Disk d, String p) { super(n, d, p); } void dropOld(Frame old) {} }            // the victim's page-table entry is kept
    static class DirtyOverwrite extends Pool { DirtyOverwrite(int n, Disk d, String p) { super(n, d, p); } void markDirty(Frame fr, boolean dirty) { fr.dirty = dirty; } }
    static class HitNoPin extends Pool { HitNoPin(int n, Disk d, String p) { super(n, d, p); } void hit(Frame fr, int f) { rep.accessed(f, time); } }
    static class ClockIgnoresRef extends Pool { ClockIgnoresRef(int n, Disk d, String p) { super(n, d, p); }
        Replacer replacer(String p, int n) { return p.equals("CLOCK") ? new Clock(n) { boolean secondChance(int f) { return false; } } : super.replacer(p, n); } }
    static class Lru2IsLru extends Pool { Lru2IsLru(int n, Disk d, String p) { super(n, d, p); }
        Replacer replacer(String p, int n) { return p.equals("LRU2") ? new Lru2(n) { long key(int f) { return last[f]; } } : super.replacer(p, n); } }
    static class DeletePinned extends Pool { DeletePinned(int n, Disk d, String p) { super(n, d, p); } boolean pinnedBlocksDelete(Frame fr) { return false; } }
    interface Maker { Pool make(int n, Disk d, String policy); }
    // ---- tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static void use(Pool p, int... ids) { for (int id : ids) { p.fetch(id); p.unpin(id, false); } }
    static Set<Integer> resident(Pool p) { return new TreeSet<>(p.table.keySet()); }
    static boolean suite(Maker mk) {
        int before = failed;
        Disk d1 = new Disk(); Pool a = mk.make(2, d1, "LRU"); use(a, 1, 1);
        check("1 a miss reads the disk once; a hit reads nothing", d1.reads == 1 && a.misses == 1 && a.hits == 1 && a.check() == null);
        Pool b = mk.make(2, new Disk(), "LRU"); b.fetch(1); b.fetch(2); boolean full = b.fetch(3) == null; b.unpin(1, false); Frame c = b.fetch(3);
        check("2 with every frame pinned a fetch fails; unpinning page 1 lets page 3 take its frame", full && c != null && c.pageId == 3 && resident(b).equals(Set.of(2, 3)) && b.check() == null);
        Disk d3 = new Disk(); Pool r = mk.make(1, d3, "LRU"); r.fetch(5).data[0] = 42; r.unpin(5, true); use(r, 6); Frame y = r.fetch(5);
        check("3 a dirty victim is written back before its frame is reused, so the change survives", y.pageId == 5 && y.data[0] == 42 && d3.writes == 1);
        r.unpin(5, false); use(r, 7);
        check("4 a clean victim is dropped without a write", d3.writes == 1 && resident(r).equals(Set.of(7)) && r.check() == null);
        Pool s = mk.make(1, new Disk(), "LRU"); Frame z = s.fetch(1); s.fetch(1); z.data[0] = 7; s.unpin(1, true); s.unpin(1, false); use(s, 2); Frame z3 = s.fetch(1);
        check("5 the dirty flag is sticky: a second user's clean unpin doesn't undo the first user's write", z3.data[0] == 7);
        Pool t = mk.make(2, new Disk(), "LRU"); t.fetch(1); t.fetch(1); boolean u1 = t.unpin(1, false), u2 = t.unpin(1, false), u3 = t.unpin(1, false), u4 = t.unpin(9, false);
        check("6 two fetches need two unpins; a third unpin, or one for a page not here, returns false", u1 && u2 && !u3 && !u4 && t.check() == null);
        Pool l = mk.make(3, new Disk(), "LRU"); use(l, 1, 2, 3, 1, 4);
        check("7 LRU evicts the least recently used page (2, not 1)", resident(l).equals(Set.of(1, 3, 4)));
        Pool k = mk.make(3, new Disk(), "CLOCK"); use(k, 1, 2, 3, 4, 2, 5);
        check("8 CLOCK gives a recently used page a second chance (page 2 stays, 3 goes)", resident(k).equals(Set.of(2, 4, 5)));
        Pool w = mk.make(3, new Disk(), "LRU2"); use(w, 1, 1, 2, 2, 10, 11, 12, 13, 14, 15); int h = w.hits; use(w, 1, 2);
        check("9 LRU-2 keeps pages used twice through a one-pass scan", w.hits == h + 2 && w.check() == null);
        Pool n = mk.make(2, new Disk(), "LRU"); Frame p1 = n.newPage(), p2 = n.newPage(); boolean ids = p1.pageId != p2.pageId && Arrays.equals(p2.data, new byte[PAGE]);
        boolean refused = !n.delete(p1.pageId); n.unpin(p1.pageId, false); boolean del = n.delete(p1.pageId);
        check("10 new pages get fresh ids and zeroed bytes; a pinned page can't be deleted; an unpinned one frees its frame", ids && refused && del && n.free.size() == 1 && n.check() == null);
        Disk df = new Disk(); Pool fa = mk.make(4, df, "CLOCK"); for (int i = 0; i < 4; i++) { fa.fetch(i).data[1] = (byte) (i + 1); fa.unpin(i, true); }
        fa.flushAll(); int w1 = df.writes; fa.flushAll(); Pool fresh = new Pool(4, df, "LRU"); boolean same = true; for (int i = 0; i < 4; i++) same &= fresh.fetch(i).data[1] == i + 1;
        check("11 flushAll writes each dirty page once, a second flushAll writes nothing, and a new pool reads the same bytes", w1 == 4 && df.writes == 4 && same);
        boolean all = true; int sd = 0; for (String pol : POLICIES) all &= script(mk, new Random(5600 + sd++), 4, pol, 12, 3_000);
        check("12 one 3,000-step random script per policy matches the model, with every rule checked after each step", all);
        return failed == before;
    }
    static final String[] POLICIES = {"LRU", "CLOCK", "LRU2"};
    static byte[] truthOf(Map<Integer, byte[]> truth, int id) { return truth.getOrDefault(id, new byte[PAGE]); }
    // the model: what each page's bytes should be, and which pages are pinned; the pool must agree after every step
    static boolean script(Maker mk, Random r, int n, String pol, int space, int steps) {
        Disk d = new Disk(); d.next = space; Pool p = mk.make(n, d, pol); Map<Integer, byte[]> truth = new HashMap<>();
        List<Integer> ids = new ArrayList<>(); for (int i = 0; i < space; i++) ids.add(i);
        List<int[]> held = new ArrayList<>(); List<Frame> hf = new ArrayList<>();             // {page, modified} per pin we hold
        for (int s = 0; s < steps; s++) {
            Set<Integer> pinned = new HashSet<>(); for (int[] h : held) pinned.add(h[0]);
            int op = r.nextInt(10);
            if (op < 4) { int pid = ids.get(r.nextInt(ids.size())); Frame fr = p.fetch(pid); boolean mustFail = pinned.size() == n && !pinned.contains(pid);
                if (mustFail) { if (fr != null) return false; }
                else { if (fr == null || fr.pageId != pid || !Arrays.equals(fr.data, truthOf(truth, pid))) return false; held.add(new int[]{pid, 0}); hf.add(fr); } }
            else if (op < 6) { if (held.isEmpty()) continue; int i = r.nextInt(held.size()); Frame fr = hf.get(i); fr.data[r.nextInt(PAGE)]++; truth.put(held.get(i)[0], fr.data.clone()); held.get(i)[1] = 1; }
            else if (op < 8) { if (held.isEmpty()) continue; int i = r.nextInt(held.size()); int[] h = held.remove(i); hf.remove(i); if (!p.unpin(h[0], h[1] == 1 || r.nextInt(4) == 0)) return false; }
            else if (op == 8) { int pid = ids.get(r.nextInt(ids.size())); if (!pinned.contains(pid) && p.unpin(pid, false)) return false; if (r.nextBoolean()) p.flushAll(); else p.flush(pid); }
            else if (r.nextBoolean()) { int pid = ids.get(r.nextInt(ids.size())); boolean ok = p.delete(pid); if (ok == pinned.contains(pid)) return false; if (ok) truth.remove(pid); }
            else { Frame fr = p.newPage(); if ((fr == null) != (pinned.size() == n)) return false;
                if (fr != null) { if (ids.contains(fr.pageId) || !Arrays.equals(fr.data, new byte[PAGE])) return false; ids.add(fr.pageId); held.add(new int[]{fr.pageId, 1}); hf.add(fr); } }
            if (p.check() != null) return false;
            for (int i = 0; i < held.size(); i++) if (hf.get(i).pageId != held.get(i)[0] || !Arrays.equals(hf.get(i).data, truthOf(truth, held.get(i)[0]))) return false;
        }
        for (int[] h : held) if (!p.unpin(h[0], h[1] == 1)) return false;
        p.flushAll(); for (int id : ids) if (!Arrays.equals(d.peek(id), truthOf(truth, id))) return false;
        return p.check() == null;
    }
    static boolean randomRun(Maker mk, long seed) { Random r = new Random(seed); int n = 2 + r.nextInt(5); String pol = POLICIES[r.nextInt(3)]; return script(mk, r, n, pol, n + r.nextInt(3 * n + 1), 20 + r.nextInt(300)); }
    // ---- the demo: skewed point lookups on 1,000 hot pages, alone or with a report scanning 50,000 cold pages alongside ----
    static int[] workload(long seed, boolean scans) {
        Random r = new Random(seed); int[] a = new int[200_000]; int cursor = 0;
        for (int i = 0; i < a.length; i++)
            if (scans && r.nextBoolean()) a[i] = 1_000 + cursor++ % 50_000;                                           // the report: each cold page once, in order
            else a[i] = (int) (1_000 * Math.pow(r.nextDouble(), 3));                                                   // skewed: low ids are hot
        return a;
    }
    static int[] run(int[] a, int frames, String pol, long seed) {             // {hits, reads, writes, dirty unpins, hits on point lookups}; 10% of point lookups write
        Disk d = new Disk(); Pool p = new Pool(frames, d, pol); Random r = new Random(seed); int dirty = 0, lookupHits = 0;
        for (int pid : a) { int h0 = p.hits; Frame fr = p.fetch(pid); if (pid < 1_000 && p.hits > h0) lookupHits++; boolean w = pid < 1_000 && r.nextInt(10) == 0; if (w) { fr.data[0]++; dirty++; } p.unpin(pid, w); }
        p.flushAll(); return new int[]{p.hits, d.reads, d.writes, dirty, lookupHits};
    }
    static int belady(int[] a, int frames) {                                    // the optimum: evict the page used furthest in the future (needs the future)
        int[] next = new int[a.length]; Map<Integer, Integer> seen = new HashMap<>();
        for (int i = a.length - 1; i >= 0; i--) { next[i] = seen.getOrDefault(a[i], Integer.MAX_VALUE); seen.put(a[i], i); }
        TreeSet<long[]> byNext = new TreeSet<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); Map<Integer, long[]> in = new HashMap<>(); int hits = 0;
        for (int i = 0; i < a.length; i++) {
            long[] e = in.get(a[i]);
            if (e != null) { hits++; byNext.remove(e); } else if (in.size() == frames) { long[] v = byNext.pollLast(); in.remove((int) v[1]); }
            long[] ne = {next[i], a[i]}; byNext.add(ne); in.put(a[i], ne);
        }
        return hits;
    }
    public static void main(String[] args) {
        System.out.println("demo: 200,000 accesses, 10% of point lookups write; pool of 64 frames unless stated");
        for (boolean scans : new boolean[]{false, true}) {
            int[] a = workload(56, scans);
            System.out.println(scans ? "  with a report alongside (half the accesses scan 50,000 cold pages once each, in order):" : "  point lookups only (1,000 pages, skewed):");
            for (String pol : POLICIES) { int[] x = run(a, 64, pol, 7); System.out.printf("    %-5s hit rate %5.1f%%   disk reads %,7d   disk writes %,6d%n", pol, 100.0 * x[0] / a.length, x[1], x[2]); }
            System.out.printf("    MIN   hit rate %5.1f%%   (Belady's optimum, which needs to know the future)%n", 100.0 * belady(a, 64) / a.length);
        }
        int[] sc = workload(56, true), pt = workload(56, false); int scLookups = 0; for (int pid : sc) if (pid < 1_000) scLookups++;
        System.out.printf("  hit rate on the point lookups alone (200,000 without the report -> %,d with it), by pool size:%n", scLookups);
        for (int f : new int[]{32, 64, 128, 256, 512}) { StringBuilder sb = new StringBuilder(String.format("    %3d frames:", f));
            for (String pol : POLICIES) sb.append(String.format("  %-5s %4.1f%% -> %4.1f%%", pol, 100.0 * run(pt, f, pol, 7)[4] / 200_000, 100.0 * run(sc, f, pol, 7)[4] / scLookups));
            System.out.println(sb); }
        int[] lo = run(workload(56, false), 64, "LRU", 7);
        System.out.printf("  write-through (a disk write on every dirty unpin) would write %,d pages on the lookups-only run; write-back with LRU wrote %,d (%.1fx fewer)%n", lo[3], lo[2], (double) lo[3] / lo[2]);
        Pool leak = new Pool(8, new Disk(), "LRU"); int[] a = workload(57, false); int at = -1;
        for (int i = 0; i < a.length; i++) { if (leak.fetch(a[i]) == null) { at = i + 1; break; } if (i % 100 != 99) leak.unpin(a[i], false); }   // an error path forgets 1 unpin in 100
        int pinned = 0; for (Frame fr : leak.frames) if (fr.pin > 0) pinned++;
        System.out.printf("  a pin leak (1 forgotten unpin in 100 requests, 8 frames): the first failed fetch was request %,d, with %d of 8 frames pinned%n", at, pinned);
        System.out.println("tests on the real design:");
        boolean ok = suite(Pool::new);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        Map<String, Maker> muts = new LinkedHashMap<>();
        muts.put("EvictPinned", EvictPinned::new); muts.put("NoWriteBack", NoWriteBack::new); muts.put("StaleTable", StaleTable::new); muts.put("DirtyOverwrite", DirtyOverwrite::new);
        muts.put("HitNoPin", HitNoPin::new); muts.put("ClockIgnoresRef", ClockIgnoresRef::new); muts.put("Lru2IsLru", Lru2IsLru::new); muts.put("DeletePinned", DeletePinned::new);
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String crash = "";
            try { survived = suite(mu.getValue()); } catch (RuntimeException ex) { survived = false; crash = ", then " + ex.getClass().getSimpleName() + " stopped the suite"; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + crash + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd)) bad++; } catch (RuntimeException ex) { bad++; } }
            alone.append(String.format("  %-22s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs against the model alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Pool::new, sd)) realBad++;
        System.out.println("  real design            fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: 200,000 accesses, 10% of point lookups write; pool of 64 frames unless stated
  point lookups only (1,000 pages, skewed):
    LRU   hit rate  26.1%   disk reads 147,732   disk writes 17,532
    CLOCK hit rate  25.3%   disk reads 149,356   disk writes 17,791
    LRU2  hit rate  37.7%   disk reads 124,531   disk writes 12,733
    MIN   hit rate  51.3%   (Belady's optimum, which needs to know the future)
  with a report alongside (half the accesses scan 50,000 cold pages once each, in order):
    LRU   hit rate   9.0%   disk reads 182,061   disk writes  9,340
    CLOCK hit rate   8.5%   disk reads 182,933   disk writes  9,584
    LRU2  hit rate  17.8%   disk reads 164,488   disk writes  6,653
    MIN   hit rate  25.4%   (Belady's optimum, which needs to know the future)
  hit rate on the point lookups alone (200,000 without the report -> 100,087 with it), by pool size:
     32 frames:  LRU   18.7% -> 12.5%  CLOCK 17.9% -> 11.6%  LRU2  29.8% -> 28.9%
     64 frames:  LRU   26.1% -> 17.9%  CLOCK 25.3% -> 17.1%  LRU2  37.7% -> 35.5%
    128 frames:  LRU   36.9% -> 24.7%  CLOCK 35.9% -> 23.7%  LRU2  46.7% -> 44.3%
    256 frames:  LRU   51.9% -> 33.9%  CLOCK 50.9% -> 32.6%  LRU2  59.9% -> 57.5%
    512 frames:  LRU   72.9% -> 46.3%  CLOCK 72.2% -> 44.4%  LRU2  76.5% -> 74.4%
  write-through (a disk write on every dirty unpin) would write 20,228 pages on the lookups-only run; write-back with LRU wrote 17,532 (1.2x fewer)
  a pin leak (1 forgotten unpin in 100 requests, 8 frames): the first failed fetch was request 801, with 8 of 8 frames pinned
tests on the real design:
  PASS 1 a miss reads the disk once; a hit reads nothing
  PASS 2 with every frame pinned a fetch fails; unpinning page 1 lets page 3 take its frame
  PASS 3 a dirty victim is written back before its frame is reused, so the change survives
  PASS 4 a clean victim is dropped without a write
  PASS 5 the dirty flag is sticky: a second user's clean unpin doesn't undo the first user's write
  PASS 6 two fetches need two unpins; a third unpin, or one for a page not here, returns false
  PASS 7 LRU evicts the least recently used page (2, not 1)
  PASS 8 CLOCK gives a recently used page a second chance (page 2 stays, 3 goes)
  PASS 9 LRU-2 keeps pages used twice through a one-pass scan
  PASS 10 new pages get fresh ids and zeroed bytes; a pinned page can't be deleted; an unpinned one frees its frame
  PASS 11 flushAll writes each dirty page once, a second flushAll writes nothing, and a new pool reads the same bytes
  PASS 12 one 3,000-step random script per policy matches the model, with every rule checked after each step
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed by the 12 tests):
  EvictPinned: killed (1 failing test)
  NoWriteBack: killed (4 failing tests)
  StaleTable: killed (8 failing tests)
  DirtyOverwrite: killed (2 failing tests)
  HitNoPin: killed (2 failing tests)
  ClockIgnoresRef: killed (1 failing test)
  Lru2IsLru: killed (1 failing test)
  DeletePinned: killed (2 failing tests)
  8/8 mutants killed
random runs against the model alone (no hand-written test):
  EvictPinned            fails 1,611 of 2,000 random runs
  NoWriteBack            fails 1,515 of 2,000 random runs
  StaleTable             fails 1,865 of 2,000 random runs
  DirtyOverwrite         fails 1,444 of 2,000 random runs
  HitNoPin               fails 1,993 of 2,000 random runs
  ClockIgnoresRef        fails 0 of 2,000 random runs
  Lru2IsLru              fails 0 of 2,000 random runs
  DeletePinned           fails 1,651 of 2,000 random runs
  real design            fails 0 of 2,000 random runs
```

**What the demo shows:**
- **LRU-2 wins even without scans:** on skewed point lookups it hit 37.7% against LRU's 26.1%. Remembering two uses separates pages that are used often from pages that were used once recently, which plain LRU can't do.
- **CLOCK costs a little hit rate for much less work:** 25.3% against 26.1% on point lookups and 8.5% against 9.0% with the report; on the lookups-alone rows CLOCK trailed LRU by 0.7–1.9 points. A use only sets a bit, with no list to reorder, which is why real systems use CLOCK variants (PostgreSQL's clock sweep with a usage count, as I know it).
- **A scan alongside the lookups floods LRU and CLOCK.** Every scan page is new, so with LRU it lands at the "recently used" end and pushes hot pages out; the lookups' hit rate fell by 31–39% (relative) at every size for both (51.9% → 33.9% for LRU at 256 frames). LRU-2 lost 0.9–2.4 points: a page read once has only one use, so it is always evicted before a page used twice.
- **A better policy can be worth more memory:** with the report running, LRU-2 on 32 frames (28.9% of lookups hit) beat LRU on 128 (24.7%). The overall hit rates with the report (9.0% for LRU, 17.8% for LRU-2) include the scan's accesses, which can never hit; MIN (25.4%) shows the headroom left for any policy.
- **The lookups-alone rows fix a trap in my first workload:** a short scan burst between long runs of lookups barely mattered (see "Things I changed"); pollution matters when the scan runs at the same time and keeps going.
- **Write-back saved only 1.2x here:** 20,228 dirty unpins against 17,532 writes for LRU. Write-back pays off when a page is changed several times while it stays in memory; with a low hit rate, most pages leave after one change. LRU-2, which keeps hot pages longer, wrote 12,733.
- **The pin leak:** forgetting one unpin in 100 requests filled all 8 frames with pinned pages by request 800, and request 801 failed. A real pool would stall or throw the same way, just later.

## 8. How the built-in pieces work inside
> **In one line:** what the JDK and real databases do in the same places, as I know them.
>
> **Picture:** the real reading rooms this one imitates.

- **`HashMap`** is the page table here; real pools use a hash table split into partitions, each with its own latch, so threads looking up different pages don't wait for each other.
- **`ArrayDeque`** is the free list: O(1) at both ends.
- **`LinkedHashMap` with access order** (Day 10) gives O(1) LRU; this design uses an O(frames) scan instead so that the three policies share one shape and the code stays short.
- **PostgreSQL**, as I know it, uses a clock sweep with a small usage count per buffer (capped at 5) instead of one bit, and gives large sequential scans a small ring of buffers so they don't flush the cache.
- **InnoDB**, as I know it, uses LRU with a midpoint: new pages enter at about 3/8 from the tail and move to the head only if used again after a delay, which has the same aim as LRU-2.
- **The operating system** also caches pages; databases often bypass it (`O_DIRECT`) so a page isn't cached twice and they control when it is written.
- **The write-ahead log (Day 52)** sets one more rule real pools obey: a dirty page may be written only after the log records describing its changes are on disk.

## 9. Dry run of three tests and the pin leak
> **In one line:** trace the hand, the two-use rule and the sticky flag, and each mutant's failure becomes obvious.
>
> **Picture:** three desks, a librarian with a clock hand, and two readers sharing a book.

**Test 8 (CLOCK, 3 frames, pages used in the order 1, 2, 3, 4, 2, 5):**
1. Pages 1, 2, 3 take free frames 0, 1, 2; each use sets its reference bit. The hand is at frame 0.
2. **4** misses with no free frame. The hand clears frame 0's bit, then 1's, then 2's, comes back to frame 0, finds its bit clear and evicts page 1. Page 4 goes into frame 0; the hand is now at frame 1.
3. **2** hits and sets frame 1's bit again.
4. **5** misses. The hand finds frame 1 (page 2) with its bit set, clears it and moves on; frame 2 (page 3) has its bit clear, so page 3 is evicted. Resident: {2, 4, 5}, as the test expects.
5. Mutant `ClockIgnoresRef` evicts whatever the hand points at: page 1 the first time (the same), then **page 2** the second time, so the resident set is {3, 4, 5} and test 8 fails. Every other test passes, because no test but this one checks which page left.

**Test 9 (LRU-2, 3 frames, uses 1, 1, 2, 2, then a scan of 10–15, then 1 and 2):**
1. After 1, 1, 2, 2, pages 1 and 2 each have two uses; page 10 takes the last free frame with one use.
2. **11** needs a victim. Page 10 has one use (infinite distance), so it goes, even though it was used most recently. The same happens for 12, 13, 14 and 15: each scan page evicts the previous one.
3. Fetching 1 and 2 afterwards are two hits. Under plain LRU (mutant `Lru2IsLru`), 11 would evict page 1 and 12 page 2, so both later fetches miss.

**Test 5 (the sticky dirty flag, 1 frame):** reader A and reader B both fetch page 1 (pin 2). A writes 7 and unpins dirty; B unpins clean. With `dirty |= flag` the page stays dirty, so fetching page 2 writes it back first, and the later fetch of page 1 reads 7. Mutant `DirtyOverwrite` sets `dirty = false` on B's unpin, the eviction drops A's write, and page 1 comes back as 0.

**The pin leak (8 frames):** requests 100, 200, ..., 800 each forget their unpin. Those 8 pages differed, so after request 800 all 8 frames are pinned, and request 801's fetch fails: the free list is empty and the replacer has no evictable frame. Nothing is wrong with any single request; the pool just runs out.

## 10. Concurrency: three designs under 4 threads
> **In one line:** the pool's bookkeeping needs one latch, and the page's bytes need another.
>
> **Picture:** the front desk's ledger must be updated by one clerk at a time, and two readers writing in the same margin must take turns.

**The setup:** 4 threads each do 200,000 rounds of: fetch a random page among 32 through an **8-frame** pool (so eviction is constant), add 1 to a counter in its first 4 bytes, unpin it dirty. At the end, `flushAll` and sum the 32 counters on disk: it must equal the number of increments. "Wrong page" counts fetches that returned a frame holding another page. A warm-up trial runs first and isn't printed.
- **Pool latch + page latches:** `fetch`, `unpin` and `flushAll` are `synchronized` on the pool; the increment holds the frame's monitor.
- **Pool latch only:** the same, but the increment takes no lock.
- **No latches:** the plain pool, shared.

```java
import java.util.*; import java.util.concurrent.atomic.*;
public class BPRace {                                                           // 4 threads increment counters in 32 pages through an 8-frame pool, under three locking designs
    static class SyncPool extends BufferPool.Pool {                             // one latch around the page table, free list and replacer
        SyncPool(int n, BufferPool.Disk d) { super(n, d, "LRU"); }
        synchronized BufferPool.Frame fetch(int pid) { return super.fetch(pid); }
        synchronized boolean unpin(int pid, boolean dirty) { return super.unpin(pid, dirty); }
        synchronized void flushAll() { super.flushAll(); }
    }
    static int get(byte[] b) { return (b[0] & 255) << 24 | (b[1] & 255) << 16 | (b[2] & 255) << 8 | (b[3] & 255); }
    static void put(byte[] b, int v) { b[0] = (byte) (v >>> 24); b[1] = (byte) (v >>> 16); b[2] = (byte) (v >>> 8); b[3] = (byte) v; }
    static final int THREADS = 4, OPS = 200_000, PAGES = 32, FRAMES = 8;
    static String trial(String design, int threads, int ops) throws Exception {
        BufferPool.Disk disk = new BufferPool.Disk(); boolean poolLatch = !design.equals("no latches"), pageLatch = design.startsWith("pool latch + page");
        BufferPool.Pool pool = poolLatch ? new SyncPool(FRAMES, disk) : new BufferPool.Pool(FRAMES, disk, "LRU");
        AtomicLong done = new AtomicLong(), nulls = new AtomicLong(), wrong = new AtomicLong(), exceptions = new AtomicLong();
        Thread[] ts = new Thread[threads]; long t0 = System.nanoTime();
        for (int t = 0; t < threads; t++) { final int me = t; ts[t] = new Thread(() -> {
            Random r = new Random(5600 + me);
            for (int i = 0; i < ops; i++) {
                int pid = r.nextInt(PAGES);
                try {
                    BufferPool.Frame fr = pool.fetch(pid);
                    if (fr == null) { nulls.incrementAndGet(); continue; }
                    if (fr.pageId != pid) wrong.incrementAndGet();
                    if (pageLatch) synchronized (fr) { put(fr.data, get(fr.data) + 1); } else put(fr.data, get(fr.data) + 1);
                    done.incrementAndGet(); pool.unpin(pid, true);
                } catch (RuntimeException ex) { exceptions.incrementAndGet(); }
            } }); ts[t].setDaemon(true); ts[t].start(); }
        for (Thread t : ts) t.join(20_000);
        boolean hung = Arrays.stream(ts).anyMatch(Thread::isAlive); long ms = (System.nanoTime() - t0) / 1_000_000;
        if (hung) return String.format("%-28s HUNG after 20 s (a thread never finished)", design);
        pool.flushAll(); long sum = 0; for (int p = 0; p < PAGES; p++) sum += get(disk.peek(p));
        String chk = pool.check();
        return String.format("%-28s %,6d ms  increments done %,9d  on disk %,9d  lost %,7d  null fetches %,6d  wrong page %,6d  exceptions %,6d  rules: %s",
            design, ms, done.get(), sum, done.get() - sum, nulls.get(), wrong.get(), exceptions.get(), chk == null ? "hold" : "BROKEN (" + chk + ")");
    }
    public static void main(String[] args) throws Exception {
        System.out.printf("%d threads x %,d increments on %d pages through %d frames (LRU); every fetch pins, every unpin is dirty%n", THREADS, OPS, PAGES, FRAMES);
        trial("pool latch + page latches", THREADS, OPS / 10);                   // warm-up, not printed
        System.out.println("  " + trial("pool latch + page latches", 1, THREADS * OPS).replace("pool latch + page latches   ", "same, 1 thread doing it all "));
        for (String d : new String[]{"pool latch + page latches", "pool latch only", "no latches"}) System.out.println("  " + trial(d, THREADS, OPS));
    }
}
```

Real output (JDK 21):

```text
4 threads x 200,000 increments on 32 pages through 8 frames (LRU); every fetch pins, every unpin is dirty
  same, 1 thread doing it all      91 ms  increments done   800,000  on disk   800,000  lost       0  null fetches      0  wrong page      0  exceptions      0  rules: hold
  pool latch + page latches       873 ms  increments done   800,000  on disk   800,000  lost       0  null fetches      0  wrong page      0  exceptions      0  rules: hold
  pool latch only                 689 ms  increments done   800,000  on disk   799,932  lost      68  null fetches      0  wrong page      0  exceptions      0  rules: hold
  no latches                      226 ms  increments done   774,679  on disk   743,755  lost  30,924  null fetches 25,321  wrong page 624,850  exceptions      0  rules: BROKEN (table says page 0 is in frame 6 but it holds 20)
```

**What 7 runs showed:**
- **Both latches: always right.** 800,000 increments, 800,000 on disk, 0 null fetches, 0 wrong pages, every rule held, in all 7 runs.
- **Pool latch only: a few lost increments every run (33–81).** Two threads that fetch the same page both pin the same frame, both read the counter, and both write it plus one. The pool's own rules held every time; the bug is in the data, not the bookkeeping. It is rare here because the increment is a few nanoseconds; with real page edits it would be common.
- **No latches: the pool itself breaks.** Lost increments 30,924–200,311, fetches that returned another page's frame 599,366–698,124, null fetches 162–25,321 (frames that looked pinned forever), exceptions 0–1, and at the end the page table pointed at frames holding other pages in every run. Its time (211–275 ms) is the fastest only because it is wrong.
- **One latch serialises everything.** The correct design took 633–873 ms with 4 threads against 88–108 ms for one thread doing all 800,000: 6.7–9.6x slower with more threads, because every fetch and unpin queues on one monitor and the threads keep handing it over. The pool latch alone took 566–689 ms.
- **What real systems do instead,** as I know them: split the page table into partitions with a latch each, keep per-frame latches (read-write, so readers share a page), make pin counts atomic, and never hold the pool latch during disk I/O (mark the frame "being read", release the latch, read, then wake the waiters).

## 11. Extensibility: likely follow-ups
> **In one line:** what comes next once the core pool is right.
>
> **Picture:** the reading room gets a bigger store room, a log book and a night shift.

- **Background writer:** a thread that flushes dirty unpinned pages ahead of time, so an eviction rarely has to wait for a write.
- **WAL rule:** record each page's latest log sequence number (LSN); before writing a dirty page, make sure the log is flushed up to that LSN (Day 52).
- **Checkpoints:** flush dirty pages periodically so recovery replays less log.
- **Scan rings:** give a sequential scan its own small ring of frames, as PostgreSQL does, as I know it.
- **LRU-K history for evicted pages:** keep the last uses of recently evicted pages for a while, so a page that comes back soon isn't treated as new.
- **Other policies:** 2Q, ARC (adapts between recency and frequency) and CLOCK-Pro; measure them against MIN on your own traces.
- **Prefetch:** when a scan is detected, read the next pages before they are asked for.
- **Page guards:** return an object that unpins in `close()`, used with try-with-resources, so pin leaks can't happen.

## 12. Common mistakes
> **In one line:** these are the bugs the mutants planted.
>
> **Picture:** a book taken off a desk while someone is reading it.

- Letting a pinned page be evicted (`EvictPinned`), often by forgetting to re-mark a page unevictable on a hit.
- Dropping a dirty victim without writing it (`NoWriteBack`).
- Keeping the victim's page-table entry (`StaleTable`).
- `dirty = flag` instead of `dirty |= flag` (`DirtyOverwrite`).
- Not pinning on a hit (`HitNoPin`).
- A CLOCK that ignores reference bits (`ClockIgnoresRef`), or an LRU-K that only looks at the last use (`Lru2IsLru`): correct answers, worse performance, invisible to a correctness model.
- Deleting a pinned page (`DeletePinned`).
- Forgetting an unpin on an error path (the pin leak).
- Holding one latch over disk I/O, or editing page bytes without a page latch (section 10).

## 13. Every-corner checklist
> **In one line:** the cases to say out loud before the interviewer does.
>
> **Picture:** the inspector's clipboard.

- Every frame pinned: `fetch` and `newPage` fail (test 2); say whether the real system waits, retries or throws.
- A page fetched twice needs two unpins; a third unpin returns false (test 6).
- A clean unpin after a dirty one keeps the page dirty (test 5).
- A clean victim costs no write (test 4); a dirty one costs a write before the read.
- Fetching a page that is pinned by someone else is a hit, even when every frame is pinned.
- `delete` of a pinned page fails; of a page not in memory, it just frees the disk page.
- `flush` of a pinned page is allowed (it writes the current bytes) but the user may change it again.
- A new page is dirty: it doesn't exist on disk until it is written.
- The CLOCK hand may lap several times when most bits are set; with every frame pinned it must not spin forever (this design checks the evictable count first).

## 14. Interview questions with answers
> **In one line:** the questions that come up, with short answers.
>
> **Picture:** flash cards.

1. **Why does a database need its own buffer pool instead of the OS page cache?** It must control when pages are written (the WAL rule), what stays cached (it knows about scans and indexes), and avoid caching each page twice.
2. **What is a pin?** A count of current users; a pinned page can't be evicted, because users hold pointers into its frame.
3. **When is a dirty page written?** On eviction, on a flush or checkpoint, or by a background writer, and only after its log records are durable.
4. **Why not plain LRU?** One sequential scan pushes out every hot page (here 72.9% → 46.3% of lookups hit at 512 frames). LRU-K, 2Q or a midpoint insertion fix that.
5. **LRU vs CLOCK?** CLOCK approximates LRU with one bit per frame and no list to reorder on every hit, so hits are cheap; it trailed LRU by 0.5–1.9 points of hit rate here.
6. **What is LRU-K?** Evict the page whose K-th most recent use is oldest; pages used once (scans) go first.
7. **What does Belady's MIN tell you?** The best any policy could do on that trace (51.3% here against LRU-2's 37.7%), so you know how much headroom is left.
8. **What if every frame is pinned?** `fetch` fails; usually the caller waits or the query aborts. Repeated failures point to a pin leak or a pool too small for the concurrency.
9. **How do you make it thread-safe?** A latch for the page table and replacer (partitioned in practice), a latch per page for its bytes, atomic pins, and no latch held during I/O.
10. **How would you test it?** An invariant checker after every step, a model of every page's bytes and pins on random scripts, and hand-written tests for each eviction policy, because the model can't judge policies.

## 15. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Every night, when the reporting job runs, daytime queries get slow for an hour."** The report's scan floods the cache; use a scan-resistant policy or a scan ring, or run the report on a replica.
2. **"After a few days the service starts failing with 'no free buffer'."** A pin leak: an error path that skips the unpin. Count pins per call site, and use page guards.
3. **"A crash lost a change we had committed."** Either the dirty page was dropped without a write and the log wasn't replayed, or a page was written before its log record (breaking the WAL rule); check both.
4. **"Doubling the pool's memory didn't help much."** The working set may be far larger, or the access pattern is a scan; compare the hit rate with MIN on a trace to see whether any policy could do better.
5. **"With more threads, throughput went down."** One latch around the pool serialises everything (here 4 threads were 6.7–9.6x slower than 1); partition the page table and drop the latch during I/O.
6. **"Disk writes are high even though few rows change."** Every change dirties a whole page, and evicting it soon after costs a full page write; a bigger pool or a better policy keeps hot pages longer (LRU-2 wrote 12,733 pages against LRU's 17,532 here).

## 16. Quick revision
- Page table + free list + frames; the replacer only picks victims.
- Pinned → never evicted; every fetch pins, every fetch needs one unpin.
- `dirty |= flag`; write dirty victims back first; new pages are dirty.
- LRU is fooled by scans; CLOCK is a cheap LRU; LRU-2 resists scans.
- MIN is the yardstick; measure on your own trace.
- Threads: a pool latch and page latches; no latch during I/O.
- Test: invariants after every step, a model of the bytes, and hand tests for the policies.

**Practice:** [Day 56 practice problems](day-56-practice-problems.md): 6 change requests with model answers and 6 Java problems checked against independent Python versions.
