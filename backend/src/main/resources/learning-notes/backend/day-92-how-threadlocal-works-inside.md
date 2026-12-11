# Backend Day 92: How ThreadLocal Works Inside (a `ThreadLocal` stores nothing itself: each `Thread` has a field `threadLocals` pointing to a small hash table, keyed by the `ThreadLocal` object through a weak reference, with linear probing and hashes that step by `0x61c88647` so consecutive `ThreadLocal`s land on different slots; when a `ThreadLocal` is garbage collected its value stays in the table until a later call happens to clean that slot, which is how a pooled thread kept 162,254–166,221 KB of values from 200,000 forgotten requests here; a lookup cost 2.31–3.10 ns, and my 100-line copy of the table gave exactly the same slot-by-slot layout as the real one on 2,000 random programs)

**Goal:**
- Know where the values live: not in the `ThreadLocal` but in `Thread.threadLocals`, a `ThreadLocal.ThreadLocalMap` created on the thread's first `set` or `get`; the `ThreadLocal` is only the key.
- Know the map: an array of `Entry` objects (each a `WeakReference` to the `ThreadLocal` plus a strong `value`), a power-of-two length starting at 16, the slot `hash & (length − 1)`, **linear probing** on collisions, a threshold of 2/3 of the length, and doubling when the table is still 3/4 of the threshold full after cleaning.
- Know the hash: each new `ThreadLocal` gets the previous one's hash plus `0x61c88647` (2³² divided by the golden ratio), which spreads consecutive keys perfectly over a power-of-two table.
- Know **stale entries**: when a `ThreadLocal` is collected, its entry's key becomes `null` but the value stays; `get`, `set` and `remove` clean stale entries they meet (`expungeStaleEntry`, `cleanSomeSlots`, `replaceStaleEntry`), and a resize cleans all of them, but nothing cleans a slot nobody touches.
- Know the traps around it: thread pools reuse threads, so a value set during one request is still there for the next unless you `remove()`; `InheritableThreadLocal` copies values (by reference) when a thread is created, not later; each virtual thread has its own map.
- Ready for: "How does ThreadLocal work?", "Why are the keys weak references but the values not?", "How do ThreadLocals leak memory?", "Why must you call remove() in a thread pool?", "What is 0x61c88647?", "How does InheritableThreadLocal work, and why is it bad with pools?", "ThreadLocal with virtual threads?".

**Run:** `java --add-opens java.base/java.lang=ALL-UNNAMED ThreadLocalLab.java` on JDK 21 (about 5 s; the flag lets the lab read the JDK's private fields by reflection). The timed part: `java --add-opens java.base/java.lang=ALL-UNNAMED ThreadLocalTimed.java` (about 14 s; its numbers change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- `ThreadLocalLab` printed the same output on 6 runs (md5 `9a61e3a1`); the pasted output is a 7th. Part B depends on `System.gc()` clearing a weak reference; it did on every run, and the lab calls it up to 5 times until it has.
- **The model check (part D)** uses the **real `ThreadLocalMap` as the reference**:
  - **`MiniMap`** is my copy of the map, written from how I understand the JDK's code: the same probing, `expungeStaleEntry`, `cleanSomeSlots`, `replaceStaleEntry`, `rehash` and `resize`. **`MiniThread`** adds what `ThreadLocal.get`, `set` and `remove` do around it (a `get` that misses stores the initial value, `null` here).
  - **Each of 2,000 random programs** (seeds 1 to 2,000) runs on a new platform thread and makes 10 to 79 calls: create a new `ThreadLocal` and set it, `set`, `get`, `remove`, or "collect" a key. Before each new key it creates 0 to 59 `ThreadLocal`s the thread never uses, as other code in a real application would, so the hashes this thread sees are spread unevenly and collisions happen.
  - **"Collect"** clears the entry's weak reference by hand (`Reference.clear()`), which is exactly what the garbage collector does to a key nobody references, but at a moment I choose, so the programs are repeatable.
  - **After every call** the real table (read by reflection: every slot as empty, stale with its value, or key and value; then `size` and `threshold`) must equal the Mini's, and every `get` must return the same value. The Mini uses the real `ThreadLocal`s' hash codes.
  - All 2,000 programs agreed (87,848 calls, 1,187 resizes, 56,942 stale entries and 86,255 entries away from their home slot seen along the way). **12 planted bugs**, each one rule broken, all disagreed on some programs (6 to 2,000 of 2,000).
- `ThreadLocalTimed` numbers below are ranges over 7 runs (6 before the build plus the one pasted).
- **What I say about the JDK's code beyond the outputs** (method names such as `expungeStaleEntry`, `Entry extends WeakReference`, `childValue`) is as I know it; this JDK has no `src.zip`, so I didn't read the source. The layouts in part D, the growth points, the hash step and every number in part B are measured, and the Mini's exact agreement on every slot is strong evidence that its rules are the JDK's.
- **Things I changed after a run:**
  - **Two planted bugs looked harmless at first:** "expunging doesn't move the entries after it" disagreed on only 2 programs, and a twelfth bug, "resize copies stale entries too", on none. The first programs created their keys one after another, so the golden-ratio step put every key in its own slot and almost nothing was ever away from home. I added the unused `ThreadLocal`s between keys (above); the first bug then disagreed on 905 programs.
  - **"Resize copies stale entries too" still disagreed on none, and can't:** `rehash` expunges every stale entry just before `resize`, so in a single thread `resize` never sees one (only a collection between the two could make one). I replaced it with "a set that finds its key past a stale slot doesn't swap it in", which disagrees on 104.
  - **`ThreadLocalTimed`'s first version had the counters of different threads next to each other in memory,** and the `ConcurrentHashMap` row varied from 5 to 38 ns between threads in a quick test; I padded every counter (a `long[16]` using only element 8, so at least 56 bytes of the array lie on each side of it), which makes it unlikely that two threads' counters share a 64-byte cache line. The `ConcurrentHashMap` row stayed around 22–25 ns, also with one thread alone; I didn't dig further into why.
  - **The 1,000-entry `ThreadLocal.get()` row was slower than I expected** (12.5 ns in the first run). The entry turned out not to be in its home slot in some threads' maps: the 8 threads created their 1,000 `ThreadLocal`s at the same time, so each thread's keys aren't consecutive and collide. The program now prints how far the entry sits from its home slot in each thread.
- It builds on backend [Day 70](day-70-thread-local-state-and-request-context.md) (using thread-local context), [Day 76](day-76-how-hashmap-works-inside.md) (HashMap's chaining, for contrast with probing), [Day 33](day-33-jvm-memory-garbage-collection.md) (weak references and GC) and [Day 90](day-90-how-virtual-threads-work-inside.md) (virtual threads).

---

## 1. Simple explanation
> **In one line:** every thread carries its own little locker room; a `ThreadLocal` is a locker number that means the same thing in every room, and `get()` opens that locker in the room of whichever thread is asking.
>
> **Picture:** the lockers are labelled with sticky notes that fall off when the label's owner is gone, but the coats inside stay until a cleaner happens to walk past that locker.

- `tl.set(v)` finds the current thread's map (creating it on first use) and stores `v` under the key `tl`. `tl.get()` looks up `tl` in the current thread's map; if it's not there, it calls `initialValue()` (or the supplier of `withInitial`), stores that, and returns it.
- Two threads calling `tl.get()` look in two different maps, so they never see each other's values and need no locks.
- The map holds the key weakly, so a `ThreadLocal` that nobody uses any more can be collected; but it holds the value strongly, so the value stays until the stale slot is cleaned or the thread dies.
- In a thread pool the thread never dies, so whatever a request leaves behind is still there for the next request on that thread.

## 2. Key definitions
> **In one line:** the fields and rules of the map behind every `ThreadLocal`.
>
> **Picture:** the locker room's floor plan and the cleaner's route.

- **`Thread.threadLocals`:** the field holding this thread's `ThreadLocalMap`, `null` until the first `set` or `get`. **`Thread.inheritableThreadLocals`:** a second map, for `InheritableThreadLocal`.
- **`Entry`:** extends `WeakReference<ThreadLocal<?>>` and adds a strong `Object value`.
- **`threadLocalHashCode`:** a final `int` in each `ThreadLocal`, taken from a global counter that adds `HASH_INCREMENT = 0x61c88647` for every new `ThreadLocal`.
- **Slot:** `hash & (table.length − 1)`; the table length is always a power of two (16, 32, 64, …).
- **Linear probing (open addressing):** on a collision, try the next slot, wrapping at the end; there are no chains as in `HashMap`.
- **Run:** a stretch of occupied slots between two empty ones. A lookup only ever searches the run its home slot is in, which is why a removal must re-place the entries after it (otherwise a gap would cut the run and hide them).
- **Stale entry:** an `Entry` whose weak reference has been cleared (its key collected); its value is still strongly held.
- **`expungeStaleEntry(i)`:** clear slot `i` and walk to the end of the run, removing other stale entries and moving every live entry that isn't in its home slot to the first free slot from its home.
- **`cleanSomeSlots(i, n)`:** look at about log₂(n) slots after `i`; whenever one is stale, expunge from there and look at log₂(length) more. A cheap, partial sweep run after inserts.
- **`replaceStaleEntry`:** what `set` does when its probe meets a stale slot before its key: reuse that slot (swapping the key in if it's further along the run) and expunge the stale entries around it.
- **Threshold:** `length × 2 / 3`. When an insert reaches it and `cleanSomeSlots` removed nothing, `rehash()` expunges every stale entry and then doubles the table if `size ≥ threshold − threshold / 4` (3/4 of the threshold, half the table).
- **`InheritableThreadLocal`:** a `ThreadLocal` whose values are copied into a new thread's `inheritableThreadLocals` when the thread is constructed; `childValue(parentValue)` decides the copy (the same reference by default).

## 3. The program: the real map, then my copy checked against it
> **In one line:** part A reads the real table's growth and hashes, part B watches a value outlive its collected key, part C shows pools, inheritance and virtual threads, and part D checks my copy of the map against the real one slot by slot.
>
> **Picture:** measure the real locker room, then build a cardboard one and check every locker matches after every move.

```java
import java.lang.ref.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

public class ThreadLocalLab {                                                   // Backend Day 92: how ThreadLocal works inside (run with --add-opens java.base/java.lang=ALL-UNNAMED)
    // ---------------- reflection into the real ThreadLocalMap ----------------
    static final Field THREAD_LOCALS, TABLE, SIZE, THRESHOLD, VALUE, HASH;
    static {
        try {
            THREAD_LOCALS = Thread.class.getDeclaredField("threadLocals");
            Class<?> map = Class.forName("java.lang.ThreadLocal$ThreadLocalMap"), entry = Class.forName("java.lang.ThreadLocal$ThreadLocalMap$Entry");
            TABLE = map.getDeclaredField("table"); SIZE = map.getDeclaredField("size"); THRESHOLD = map.getDeclaredField("threshold");
            VALUE = entry.getDeclaredField("value"); HASH = ThreadLocal.class.getDeclaredField("threadLocalHashCode");
            for (Field f : new Field[]{THREAD_LOCALS, TABLE, SIZE, THRESHOLD, VALUE, HASH}) f.setAccessible(true);
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }
    static Object get(Field f, Object o) { try { return f.get(o); } catch (IllegalAccessException e) { throw new RuntimeException(e); } }
    static int hash(ThreadLocal<?> k) { return (int) get(HASH, k); }
    static Object realMap() { return get(THREAD_LOCALS, Thread.currentThread()); }
    static Object[] realTable() { Object m = realMap(); return m == null ? null : (Object[]) get(TABLE, m); }
    /** the current thread's real map as text: per slot '.' empty, 'x' stale (key gone; value kept), or key id=value; then size and threshold */
    static String realSnapshot(List<ThreadLocal<Integer>> keys) {
        Object m = realMap(); if (m == null) return "no map";
        StringBuilder sb = new StringBuilder();
        for (Object e : (Object[]) get(TABLE, m)) {
            if (e == null) { sb.append(". "); continue; }
            Object k = ((Reference<?>) e).get(), v = get(VALUE, e);
            sb.append(k == null ? "x" + (v == null ? "" : "=" + v) : keyId(keys, k) + "=" + v).append(' ');
        }
        return sb.append("| size ").append(get(SIZE, m)).append(" threshold ").append(get(THRESHOLD, m)).toString();
    }
    static String keyId(List<ThreadLocal<Integer>> keys, Object k) { for (int i = 0; i < keys.size(); i++) if (keys.get(i) == k) return "k" + i; return "?"; }
    /** what a garbage collector does to a key nobody references any more: clear the weak reference in its entry, leave the value */
    static void clearKey(ThreadLocal<?> k) { Object[] t = realTable(); if (t != null) for (Object e : t) if (e != null && ((Reference<?>) e).get() == k) ((Reference<?>) e).clear(); }

    // ---------------- my copy of ThreadLocalMap, written from how I understand the JDK code ----------------
    static String BUG = "";
    static boolean bug(String n) { return !BUG.isEmpty() && BUG.equals(n); }
    static final String[] MUTANTS = { "the slot is hash % length after Math.abs", "probing goes backwards", "set never reuses a stale slot",
        "expunging a stale entry doesn't move the entries after it", "remove leaves the entry stale instead of expunging it", "a get that meets a stale entry steps over it",
        "no cleanSomeSlots after an insert", "the threshold is 3/4 of the table", "rehash resizes without expunging first", "resize when size >= threshold, not 3/4 of it",
        "get on a missing key doesn't store the initial value", "a set that finds its key past a stale slot doesn't swap it in" };

    static final class MiniMap {                                                // entries are {Integer key id or null when stale, value}; hashes come from the real ThreadLocals
        static final class E { Integer key; final int hash; Object value; E(Integer k, int h, Object v) { key = k; hash = h; value = v; } }
        E[] tab; int size, threshold;
        MiniMap(int key, int h, Object v) { tab = new E[16]; tab[idx(h, 16)] = new E(key, h, v); size = 1; setThreshold(16); }
        void setThreshold(int len) { threshold = bug("the threshold is 3/4 of the table") ? len * 3 / 4 : len * 2 / 3; }
        static int idx(int h, int len) { return bug("the slot is hash % length after Math.abs") ? Math.abs(h % len) : h & (len - 1); }
        static int next(int i, int len) { return bug("probing goes backwards") ? (i - 1 >= 0 ? i - 1 : len - 1) : (i + 1 < len ? i + 1 : 0); }
        static int prev(int i, int len) { return i - 1 >= 0 ? i - 1 : len - 1; }
        E getEntry(int key, int h) {
            int i = idx(h, tab.length); E e = tab[i];
            while (e != null) {
                if (e.key != null && e.key == key) return e;
                if (e.key == null && !bug("a get that meets a stale entry steps over it")) expunge(i); else i = next(i, tab.length);
                e = tab[i];
            }
            return null;
        }
        void set(int key, int h, Object v) {
            int len = tab.length, i = idx(h, len);
            for (E e = tab[i]; e != null; e = tab[i = next(i, len)]) {
                if (e.key != null && e.key == key) { e.value = v; return; }
                if (e.key == null && !bug("set never reuses a stale slot")) { replaceStale(key, h, v, i); return; }
            }
            tab[i] = new E(key, h, v); int sz = ++size;
            if (!(bug("no cleanSomeSlots after an insert") ? false : cleanSomeSlots(i, sz)) && sz >= threshold) rehash();
        }
        void remove(int key, int h) {
            int len = tab.length, i = idx(h, len);
            for (E e = tab[i]; e != null; e = tab[i = next(i, len)])
                if (e.key != null && e.key == key) { e.key = null; if (!bug("remove leaves the entry stale instead of expunging it")) expunge(i); return; }
        }
        void replaceStale(int key, int h, Object v, int stale) {
            int len = tab.length, slotToExpunge = stale; E e;
            for (int i = prev(stale, len); (e = tab[i]) != null; i = prev(i, len)) if (e.key == null) slotToExpunge = i;   // the start of this run's stale entries
            for (int i = next(stale, len); (e = tab[i]) != null; i = next(i, len)) {
                if (e.key != null && e.key == key) {                             // the key is further on: swap it into the stale slot
                    e.value = v; if (bug("a set that finds its key past a stale slot doesn't swap it in")) return;
                    tab[i] = tab[stale]; tab[stale] = e;
                    if (slotToExpunge == stale) slotToExpunge = i;
                    cleanSomeSlots(expunge(slotToExpunge), len); return;
                }
                if (e.key == null && slotToExpunge == stale) slotToExpunge = i;
            }
            tab[stale].value = null; tab[stale] = new E(key, h, v);
            if (slotToExpunge != stale) cleanSomeSlots(expunge(slotToExpunge), len);
        }
        int expunge(int stale) {                                                 // clear this slot, then re-place every entry up to the next empty slot
            int len = tab.length; tab[stale].value = null; tab[stale] = null; size--;
            E e; int i;
            for (i = next(stale, len); (e = tab[i]) != null; i = next(i, len)) {
                if (e.key == null) { e.value = null; tab[i] = null; size--; }
                else if (!bug("expunging a stale entry doesn't move the entries after it")) {
                    int r = idx(e.hash, len);
                    if (r != i) { tab[i] = null; while (tab[r] != null) r = next(r, len); tab[r] = e; }
                }
            }
            return i;
        }
        boolean cleanSomeSlots(int i, int n) {                                   // look at about log2(n) slots after i; if one is stale, look at log2(length) more
            boolean removed = false; int len = tab.length;
            do { i = next(i, len); E e = tab[i]; if (e != null && e.key == null) { n = len; removed = true; i = expunge(i); } } while ((n >>>= 1) != 0);
            return removed;
        }
        void rehash() {
            if (!bug("rehash resizes without expunging first")) for (int j = 0; j < tab.length; j++) { E e = tab[j]; if (e != null && e.key == null) expunge(j); }
            if (size >= (bug("resize when size >= threshold, not 3/4 of it") ? threshold : threshold - threshold / 4)) resize();
        }
        void resize() {
            int newLen = tab.length * 2; E[] nt = new E[newLen]; int count = 0;
            for (E e : tab) {
                if (e == null) continue;
                if (e.key == null) { e.value = null; continue; }               // unreachable here: rehash expunged them all just before
                int r = idx(e.hash, newLen); while (nt[r] != null) r = next(r, newLen); nt[r] = e; count++;
            }
            setThreshold(newLen); size = count; tab = nt;
        }
        String snapshot() {
            StringBuilder sb = new StringBuilder();
            for (E e : tab) sb.append(e == null ? "." : e.key == null ? "x" + (e.value == null ? "" : "=" + e.value) : "k" + e.key + "=" + e.value).append(' ');
            return sb.append("| size ").append(size).append(" threshold ").append(threshold).toString();
        }
    }
    static final class MiniThread {                                              // what ThreadLocal.get/set/remove do around the map
        MiniMap map;
        Object get(int key, int h) { if (map != null) { MiniMap.E e = map.getEntry(key, h); if (e != null) return e.value; }
            if (bug("get on a missing key doesn't store the initial value")) return null;
            if (map != null) map.set(key, h, null); else map = new MiniMap(key, h, null); return null; }
        void set(int key, int h, Object v) { if (map != null) map.set(key, h, v); else map = new MiniMap(key, h, v); }
        void remove(int key, int h) { if (map != null) map.remove(key, h); }
        void clearKey(int key) { if (map != null) for (MiniMap.E e : map.tab) if (e != null && e.key != null && e.key == key) e.key = null; }
        String snapshot() { return map == null ? "no map" : map.snapshot(); }
    }

    // ---------------- one random program: the same calls on a real fresh thread and on MiniThread ----------------
    static long calls, resizes, stalesSeen, offHome;
    static String program(long seed) throws Exception {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); int n = 10 + r.nextInt(70); String[] result = new String[1];
        Thread t = new Thread(() -> {
            List<ThreadLocal<Integer>> keys = new ArrayList<>(); MiniThread mini = new MiniThread(); int lastLen = 0;
            for (int step = 0; step < n; step++) {
                int op = keys.isEmpty() ? 0 : r.nextInt(10); String what;
                if (op <= 2) { int gap = r.nextInt(4) == 0 ? 0 : r.nextInt(60); for (int g = 0; g < gap; g++) new ThreadLocal<Integer>();   // ThreadLocals this thread never uses, as in a real app: they spread the hashes this thread sees
                    ThreadLocal<Integer> k = new ThreadLocal<>(); keys.add(k); int v = r.nextInt(100); k.set(v); mini.set(keys.size() - 1, hash(k), v); what = "new k" + (keys.size() - 1) + ".set(" + v + ")"; }
                else {
                    int id = r.nextInt(keys.size()); ThreadLocal<Integer> k = keys.get(id); int h = hash(k);
                    if (op <= 4) { int v = r.nextInt(100); k.set(v); mini.set(id, h, v); what = "k" + id + ".set(" + v + ")"; }
                    else if (op <= 6) { Object a = k.get(), b = mini.get(id, h); what = "k" + id + ".get()"; if (!Objects.equals(a, b)) { result[0] = "step " + step + " " + what + ": real " + a + ", mini " + b; return; } }
                    else if (op == 7) { k.remove(); mini.remove(id, h); what = "k" + id + ".remove()"; }
                    else { clearKey(k); mini.clearKey(id); what = "k" + id + " collected"; }
                }
                calls++;
                String a = realSnapshot(keys), b = mini.snapshot();
                if (!a.equals(b)) { result[0] = "step " + step + " " + what + ":\n      real " + a + "\n      mini " + b; return; }
                Object[] tab = realTable(); if (tab != null) { if (lastLen != 0 && tab.length > lastLen) resizes++; lastLen = tab.length;
                    for (int s = 0; s < tab.length; s++) { Object e = tab[s]; if (e == null) continue; Object k = ((Reference<?>) e).get(); if (k == null) stalesSeen++; else if ((hash((ThreadLocal<?>) k) & (tab.length - 1)) != s) offHome++; } }
            }
        });
        t.start(); t.join(); return result[0];
    }

    public static void main(String[] args) throws Exception {
        System.out.println("A. the hash and the table (a fresh platform thread, reflection into java.lang.ThreadLocal$ThreadLocalMap)");
        Thread ta = new Thread(() -> {
            System.out.println("  before any ThreadLocal is used, Thread.threadLocals = " + realMap());
            List<ThreadLocal<Integer>> ks = new ArrayList<>(); StringBuilder growth = new StringBuilder(); int len = 0;
            for (int i = 1; i <= 45; i++) {
                ThreadLocal<Integer> k = new ThreadLocal<>(); ks.add(k); k.set(i); Object m = realMap(); int l = ((Object[]) get(TABLE, m)).length;
                if (l != len) { growth.append(String.format("%n    from the %d%s value: table %d, threshold %s", i, i % 10 == 1 && i != 11 ? "st" : i % 10 == 2 && i != 12 ? "nd" : "th", l, get(THRESHOLD, m))); len = l; }
            }
            System.out.println("  table growth while setting 45 new ThreadLocals:" + growth);
            StringBuilder d = new StringBuilder(); for (int i = 1; i < 5; i++) d.append(String.format("0x%08x ", hash(ks.get(i)) - hash(ks.get(i - 1))));
            System.out.println("  threadLocalHashCode steps between consecutive ThreadLocals: " + d.toString().trim() + " (" + 0x61c88647 + " = 2^32 / golden ratio, as a signed int)");
            int base = hash(ks.get(0)); StringBuilder s16 = new StringBuilder(); boolean[] used = new boolean[16];
            for (int i = 0; i < 16; i++) { int slot = (hash(ks.get(i)) - base) & 15; used[slot] = true; s16.append(slot).append(i < 15 ? " " : ""); }
            int distinct = 0; for (boolean b : used) if (b) distinct++;
            System.out.println("  slots of 16 consecutive keys in a 16-slot table (relative to the first): " + s16 + " -> " + distinct + " distinct");
            int[] collide = new int[4]; int[] sizes = {16, 64, 1024, 1 << 16};
            for (int z = 0; z < 4; z++) { int L = sizes[z], cnt = L * 2 / 3; Set<Integer> sl = new HashSet<>(); for (int i = 0; i < cnt; i++) sl.add((i * 0x61c88647) & (L - 1)); collide[z] = cnt - sl.size(); }
            System.out.printf("  collisions among the first 2/3·L consecutive hashes in a table of L: L=16: %d, L=64: %d, L=1,024: %d, L=65,536: %d%n", collide[0], collide[1], collide[2], collide[3]);
        });
        ta.start(); ta.join();

        System.out.println("B. what happens to a value when its ThreadLocal is garbage collected (real GC)");
        Thread tb = new Thread(() -> {
            ThreadLocal<Integer> keep = new ThreadLocal<>(); keep.set(1);
            WeakReference<ThreadLocal<byte[]>> w = setAndForget();
            System.out.println("  set a 1 MB value in a ThreadLocal, dropped the ThreadLocal; entries: " + summary());
            for (int i = 0; i < 5 && w.get() != null; i++) System.gc();
            System.out.println("  after System.gc(): key collected " + (w.get() == null) + "; entries: " + summary());
            for (int i = 0; i < 3; i++) keep.get();
            System.out.println("  after 3 get() calls on another ThreadLocal that hit its own slot directly: " + summary());
            List<ThreadLocal<Integer>> more = new ArrayList<>(); int i = 0;
            while (stale() > 0) { ThreadLocal<Integer> k = new ThreadLocal<>(); more.add(k); k.set(i++); }
            System.out.println("  new ThreadLocals set until the stale entry was cleaned up: " + i + "; entries: " + summary());
            keep.remove(); for (ThreadLocal<Integer> k : more) k.remove();
            System.out.println("  after remove() on all of them: " + summary());
        });
        tb.start(); tb.join();

        System.out.println("C. thread pools, inheritance, virtual threads");
        ThreadLocal<String> user = new ThreadLocal<>(); ExecutorService pool = Executors.newSingleThreadExecutor();
        pool.submit(() -> user.set("alice")).get();
        System.out.println("  pool thread, request 1 set user=alice without remove(); request 2 sees user=" + pool.submit(user::get).get());
        pool.submit(() -> { try { user.set("bob"); } finally { user.remove(); } }).get();
        System.out.println("  after a request that cleans up with try/finally remove(): request 3 sees user=" + pool.submit(user::get).get());
        pool.shutdown();
        InheritableThreadLocal<String> tenant = new InheritableThreadLocal<>(); InheritableThreadLocal<List<String>> tags = new InheritableThreadLocal<>();
        tenant.set("p1"); tags.set(new ArrayList<>(List.of("a"))); CountDownLatch go = new CountDownLatch(1); String[] seen = new String[2];
        Thread child = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } seen[0] = tenant.get(); tags.get().add("from-child"); seen[1] = String.valueOf(tags.get()); });
        child.start(); tenant.set("p2"); go.countDown(); child.join();
        System.out.println("  InheritableThreadLocal: parent had p1 when the child was created, then set p2; child sees " + seen[0] + "; the child added to the inherited list: parent's list is now " + tags.get() + " (the same object, copied by reference)");
        ThreadLocal<String> vt = new ThreadLocal<>(); vt.set("main's"); String[] inV = new String[2];
        Thread v = Thread.ofVirtual().start(() -> { inV[0] = String.valueOf(vt.get()); vt.set("virtual's"); inV[1] = vt.get(); }); v.join();
        System.out.println("  a virtual thread sees " + inV[0] + " at start and " + inV[1] + " after its own set; main still has " + vt.get() + " (each virtual thread has its own map)");
        InheritableThreadLocal<String> itlV = new InheritableThreadLocal<>(); itlV.set("inherited"); String[] iv = new String[1];
        Thread v2 = Thread.ofVirtual().start(() -> iv[0] = itlV.get()); v2.join();
        Thread v3 = Thread.ofVirtual().inheritInheritableThreadLocals(false).start(() -> iv[0] += ", " + itlV.get()); v3.join();
        System.out.println("  virtual threads inherit InheritableThreadLocals by default, or not when the builder says so: " + iv[0]);

        System.out.println("D. MiniThreadLocalMap (my copy of the JDK's map) against the REAL map, 2,000 random programs");
        int bad = 0; for (int s = 1; s <= 2_000; s++) { String e = program(s); if (e != null) { bad++; if (bad <= 3) System.out.println("  seed " + s + ": " + e); } }
        System.out.printf("  disagreements: %d of 2,000 programs (%,d calls; the whole table compared after every call; %,d resizes; %,d stale entries and %,d entries away from their home slot seen)%n", bad, calls, resizes, stalesSeen, offHome);
        int caught = 0;
        for (String mu : MUTANTS) {
            BUG = mu; int fails = 0; String first = null;
            for (int s = 1; s <= 2_000; s++) { String e = program(s); if (e != null) { fails++; if (first == null) first = "seed " + s; } }
            BUG = ""; if (fails > 0) caught++;
            System.out.printf("  bug: %-62s disagrees on %,5d; first %s%n", mu, fails, first == null ? "-" : first);
        }
        System.out.println("  " + caught + "/" + MUTANTS.length + " planted bugs caught");
    }
    static WeakReference<ThreadLocal<byte[]>> setAndForget() { ThreadLocal<byte[]> t = new ThreadLocal<>(); t.set(new byte[1 << 20]); return new WeakReference<>(t); }
    static int stale() { int c = 0; Object[] t = realTable(); for (Object e : t) if (e != null && ((Reference<?>) e).get() == null) c++; return c; }
    static String summary() {
        Object[] t = realTable(); int live = 0, st = 0; long bytes = 0;
        for (Object e : t) if (e != null) { if (((Reference<?>) e).get() == null) { st++; Object v = get(VALUE, e); if (v instanceof byte[] b) bytes += b.length; } else live++; }
        return String.format("%d live, %d stale holding %,d bytes, table %d", live, st, bytes, t.length);
    }
}
```

Real output (JDK 21):

```text
A. the hash and the table (a fresh platform thread, reflection into java.lang.ThreadLocal$ThreadLocalMap)
  before any ThreadLocal is used, Thread.threadLocals = null
  table growth while setting 45 new ThreadLocals:
    from the 1st value: table 16, threshold 10
    from the 10th value: table 32, threshold 21
    from the 21st value: table 64, threshold 42
    from the 42nd value: table 128, threshold 85
  threadLocalHashCode steps between consecutive ThreadLocals: 0x61c88647 0x61c88647 0x61c88647 0x61c88647 (1640531527 = 2^32 / golden ratio, as a signed int)
  slots of 16 consecutive keys in a 16-slot table (relative to the first): 0 7 14 5 12 3 10 1 8 15 6 13 4 11 2 9 -> 16 distinct
  collisions among the first 2/3·L consecutive hashes in a table of L: L=16: 0, L=64: 0, L=1,024: 0, L=65,536: 0
B. what happens to a value when its ThreadLocal is garbage collected (real GC)
  set a 1 MB value in a ThreadLocal, dropped the ThreadLocal; entries: 2 live, 0 stale holding 0 bytes, table 16
  after System.gc(): key collected true; entries: 1 live, 1 stale holding 1,048,576 bytes, table 16
  after 3 get() calls on another ThreadLocal that hit its own slot directly: 1 live, 1 stale holding 1,048,576 bytes, table 16
  new ThreadLocals set until the stale entry was cleaned up: 2; entries: 3 live, 0 stale holding 0 bytes, table 16
  after remove() on all of them: 0 live, 0 stale holding 0 bytes, table 16
C. thread pools, inheritance, virtual threads
  pool thread, request 1 set user=alice without remove(); request 2 sees user=alice
  after a request that cleans up with try/finally remove(): request 3 sees user=null
  InheritableThreadLocal: parent had p1 when the child was created, then set p2; child sees p1; the child added to the inherited list: parent's list is now [a, from-child] (the same object, copied by reference)
  a virtual thread sees null at start and virtual's after its own set; main still has main's (each virtual thread has its own map)
  virtual threads inherit InheritableThreadLocals by default, or not when the builder says so: inherited, null
D. MiniThreadLocalMap (my copy of the JDK's map) against the REAL map, 2,000 random programs
  disagreements: 0 of 2,000 programs (87,848 calls; the whole table compared after every call; 1,187 resizes; 56,942 stale entries and 86,255 entries away from their home slot seen)
  bug: the slot is hash % length after Math.abs                       disagrees on 1,966; first seed 1
  bug: probing goes backwards                                         disagrees on 1,844; first seed 1
  bug: set never reuses a stale slot                                  disagrees on 1,512; first seed 1
  bug: expunging a stale entry doesn't move the entries after it      disagrees on   905; first seed 1
  bug: remove leaves the entry stale instead of expunging it          disagrees on 1,801; first seed 1
  bug: a get that meets a stale entry steps over it                   disagrees on   366; first seed 3
  bug: no cleanSomeSlots after an insert                              disagrees on 1,469; first seed 2
  bug: the threshold is 3/4 of the table                              disagrees on 2,000; first seed 1
  bug: rehash resizes without expunging first                         disagrees on     6; first seed 130
  bug: resize when size >= threshold, not 3/4 of it                   disagrees on   366; first seed 4
  bug: get on a missing key doesn't store the initial value           disagrees on 1,730; first seed 1
  bug: a set that finds its key past a stale slot doesn't swap it in  disagrees on   104; first seed 4
  12/12 planted bugs caught
```

- **Part A, growth:** the table starts at 16 with threshold 10 and doubles when the 10th, 21st and 42nd values are set: with no stale entries, `rehash` finds `size` (10, 21, 42) ≥ 3/4 of the threshold, so it resizes as soon as the threshold is reached. The map exists only after the first use.
- **Part A, the hash:** consecutive `ThreadLocal`s differ by exactly `0x61c88647`. Sixteen consecutive keys fill all 16 slots of a 16-slot table, and the first 2/3·L consecutive hashes never collide in tables up to 65,536. That's Fibonacci hashing: multiples of the golden ratio spread as evenly as possible around a circle.
- **Part B, the stale value:** after the `ThreadLocal` was collected, its 1 MB value stayed reachable from the thread. Three `get()` calls on another key didn't free it (each found its own slot at once and looked no further). Setting 2 new `ThreadLocal`s did: an insert ran `cleanSomeSlots` (or reused the stale slot) and reached it. In a real program, which call cleans a given slot is a matter of luck.
- **Part C:** the pool thread handed `alice` to the next request; `remove()` in `finally` fixed it. The inherited value is a copy taken at construction (`p1`, not `p2`), and only the reference is copied: the child's change to the list showed up in the parent's list. A virtual thread started with an empty map of its own; the builder decides whether it inherits.
- **Part D:** every slot of every table matched after every one of 87,848 calls. The bug counts show what each rule protects:
  - **Slot by `&`, probing forward, threshold 2/3:** broken in almost every program (1,844 to 2,000), because they change where everything goes.
  - **Remove expunges, set reuses stale slots, `get` stores the initial value, `cleanSomeSlots` after inserts:** 1,469 to 1,801; these decide when stale entries go away.
  - **Moving the entries after an expunged slot:** 905, once collisions were common.
  - **Expunging during a `get` miss** (366), **resizing at 3/4 of the threshold** (366), **swapping the key into the stale slot** (104) and **expunging before resizing** (6): rarer situations, still caught.

## 4. Lookup cost and forgotten values, timed
> **In one line:** a `ThreadLocal.get()` is a few nanoseconds (a field read, an array index and a reference comparison), slower when its entry has been pushed out of its home slot; a map keyed by thread was about 8 to 10 times slower and a synchronized one hundreds of times slower; and forgetting `remove()` on a pooled thread kept about 160 MB of values alive.
>
> **Picture:** opening your own locker versus asking at a shared front desk.

```java
import java.lang.ref.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

public class ThreadLocalTimed {                                                 // Backend Day 92, timed: what a ThreadLocal lookup costs, and what forgetting remove() leaves behind
    static final int THREADS = 8, OPS = 20_000_000;
    static volatile long sink; static final int[] PROBES = new int[THREADS];
    static int probes(ThreadLocal<?> k) {                                       // how many slots past its home slot this thread's entry for k sits
        try { Field h = ThreadLocal.class.getDeclaredField("threadLocalHashCode"); h.setAccessible(true); Object[] t = table(); int home = (int) h.get(k) & (t.length - 1);
              for (int d = 0; d < t.length; d++) { Object e = t[(home + d) & (t.length - 1)]; if (e != null && ((Reference<?>) e).get() == k) return d; } return -1; } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }
    // every counter is a long[16] and only element 8 is used: at least 56 bytes of padding on each side, so two threads' counters are unlikely to share a 64-byte cache line
    static final ThreadLocal<long[]> TL = ThreadLocal.withInitial(() -> new long[16]);
    static final ConcurrentHashMap<Thread, long[]> CHM = new ConcurrentHashMap<>();
    static final Map<Thread, long[]> SYNC = Collections.synchronizedMap(new HashMap<>());
    static double nsPerOp(Function<Integer, Runnable> body) throws Exception {   // best of 3 rounds; each round: 8 threads x OPS lookups
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            CyclicBarrier start = new CyclicBarrier(THREADS + 1); Thread[] ts = new Thread[THREADS];
            for (int i = 0; i < THREADS; i++) { Runnable r = body.apply(i); ts[i] = new Thread(() -> { try { start.await(); } catch (Exception e) { return; } r.run(); }); ts[i].start(); }
            Thread.sleep(50); long t0 = System.nanoTime(); start.await(); for (Thread t : ts) t.join(); long el = System.nanoTime() - t0;
            best = Math.min(best, (double) el / OPS);                           // ns per lookup in one thread (all threads run at once)
        }
        return best;
    }
    public static void main(String[] a) throws Exception {
        System.out.printf("lookups of this thread's counter, %d threads at once, %,d each, best of 3 rounds (ns per lookup in one thread)%n", THREADS, OPS);
        double field = nsPerOp(i -> { long[] mine = new long[16]; return () -> { long s = 0; for (int k = 0; k < OPS; k++) { mine[8]++; s += mine[8]; } sink += s; }; });
        double tl = nsPerOp(i -> () -> { long s = 0; for (int k = 0; k < OPS; k++) { long[] c = TL.get(); c[8]++; s += c[8]; } sink += s; });
        double tlFull = nsPerOp(i -> () -> {
            List<ThreadLocal<Object>> others = new ArrayList<>(); for (int j = 0; j < 1_000; j++) { ThreadLocal<Object> o = new ThreadLocal<>(); o.set(j); others.add(o); }
            TL.get(); PROBES[i] = probes(TL);
            long s = 0; for (int k = 0; k < OPS; k++) { long[] c = TL.get(); c[8]++; s += c[8]; } sink += s + others.size(); });
        double chm = nsPerOp(i -> () -> { Thread me = Thread.currentThread(); CHM.put(me, new long[16]); long s = 0; for (int k = 0; k < OPS; k++) { long[] c = CHM.get(Thread.currentThread()); c[8]++; s += c[8]; } sink += s; });
        double sync = nsPerOp(i -> () -> { SYNC.put(Thread.currentThread(), new long[16]); long s = 0; for (int k = 0; k < OPS / 10; k++) { long[] c = SYNC.get(Thread.currentThread()); c[8]++; s += c[8]; } sink += s; }) * 10;
        System.out.printf("  %-52s %8.2f%n", "a local array (no lookup at all)", field);
        System.out.printf("  %-52s %8.2f%n", "ThreadLocal.get(), 1 entry in the map", tl);
        System.out.printf("  %-52s %8.2f%n", "ThreadLocal.get(), 1,000 other entries in the map", tlFull);
        int[] pr = PROBES.clone(); Arrays.sort(pr);
        System.out.printf("    (in the last round its entry sat %s slots past its home slot in the 8 threads' maps)%n", Arrays.toString(pr));
        System.out.printf("  %-52s %8.2f%n", "ConcurrentHashMap.get(Thread.currentThread())", chm);
        System.out.printf("  %-52s %8.2f%n", "synchronizedMap(HashMap).get(currentThread()) *", sync);
        System.out.println("  (* run for a tenth of the lookups and scaled up: 8 threads take turns on one lock)");

        System.out.println("a pooled thread serving 200,000 requests; each request makes a new ThreadLocal holding 1 KB");
        for (boolean clean : new boolean[]{false, true}) {
            ExecutorService pool = Executors.newSingleThreadExecutor();
            long[] r = pool.submit(() -> {
                long peakLen = 0, t0 = System.nanoTime();
                for (int i = 0; i < 200_000; i++) {
                    ThreadLocal<byte[]> perRequest = new ThreadLocal<>(); perRequest.set(new byte[1024]);
                    if (clean) perRequest.remove();
                    if ((i & 1023) == 0) peakLen = Math.max(peakLen, table().length);
                }
                long ms = (System.nanoTime() - t0) / 1_000_000; System.gc();
                Object[] t = table(); long live = 0, stale = 0; for (Object e : t) if (e != null) { if (((Reference<?>) e).get() == null) stale++; else live++; }
                return new long[]{peakLen, t.length, live, stale, ms};
            }).get();
            pool.shutdown();
            System.out.printf("  %-26s largest table seen %,7d slots; after the last request and a GC: table %,7d, %,d live, %,d stale entries%s; %,d ms%n",
                clean ? "with remove() each time:" : "without remove():", r[0], r[1], r[2], r[3], r[3] > 0 ? String.format(" still holding %,d KB of values", r[3]) : "", r[4]);
        }
    }
    static Object[] table() {
        try { Field f = Thread.class.getDeclaredField("threadLocals"); f.setAccessible(true); Object m = f.get(Thread.currentThread()); if (m == null) return new Object[0];
              Field t = m.getClass().getDeclaredField("table"); t.setAccessible(true); return (Object[]) t.get(m); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }
}
```

Real output (JDK 21):

```text
lookups of this thread's counter, 8 threads at once, 20,000,000 each, best of 3 rounds (ns per lookup in one thread)
  a local array (no lookup at all)                         0.65
  ThreadLocal.get(), 1 entry in the map                    2.39
  ThreadLocal.get(), 1,000 other entries in the map        7.69
    (in the last round its entry sat [0, 0, 0, 0, 1, 1, 1, 8] slots past its home slot in the 8 threads' maps)
  ConcurrentHashMap.get(Thread.currentThread())           21.94
  synchronizedMap(HashMap).get(currentThread()) *       1560.99
  (* run for a tenth of the lookups and scaled up: 8 threads take turns on one lock)
a pooled thread serving 200,000 requests; each request makes a new ThreadLocal holding 1 KB
  without remove():          largest table seen 262,144 slots; after the last request and a GC: table 262,144, 0 live, 166,205 stale entries still holding 166,205 KB of values; 160 ms
  with remove() each time:   largest table seen      16 slots; after the last request and a GC: table      16, 0 live, 0 stale entries; 137 ms
```

- **`ThreadLocal.get()` with one entry: 2.31–3.10 ns,** against 0.35–0.65 ns for a counter the loop already holds. The work is `Thread.currentThread()` (an intrinsic), `threadLocals`, `table[hash & mask]`, and a check that the entry refers to this key.
- **With 1,000 other entries: 4.52–8.95 ns.** The entry sat up to 2–8 slots past its home slot in some threads (the 8 threads made their 1,000 keys at the same time, so each thread's keys were not consecutive and collided); each extra slot is another probe in `getEntryAfterMiss`. A big map also spreads over more cache lines.
- **`ConcurrentHashMap` keyed by `Thread`: 21.9–25.4 ns;** `synchronizedMap`: 1,186–1,627 ns, because all 8 threads queue on one lock. A per-thread table needs no coordination at all.
- **Forgotten values:** a pooled thread that made a new `ThreadLocal` per request and never called `remove()` ended with a table of 262,144 slots and 162,254–166,221 stale entries still holding their 1 KB values after a GC; only the inserts' partial sweeps had cleaned the rest. With `remove()` the table stayed at 16 slots. The loop took 148–265 ms without `remove()` and 96–137 ms with it.
- **One machine's numbers:** the ratios are the point.

## 5. Patterns in production practice
> **In one line:** use a `static final` `ThreadLocal`, set it at the start of a unit of work and remove it in `finally`, keep values small, and prefer passing context explicitly or, on newer JDKs, scoped values.
>
> **Picture:** borrow a locker for one visit and empty it on the way out.

- **`static final` keys:** one `ThreadLocal` per purpose for the life of the application. Creating a new `ThreadLocal` per object or per request is what fills tables with stale entries (section 4).
- **Set and remove around the work:** `CTX.set(c); try { handle(); } finally { CTX.remove(); }`, usually in a filter or interceptor so no handler can forget it. Frameworks do this for you (as I know it: Spring's `RequestContextHolder` and transaction synchronisation, SLF4J's `MDC`, Spring Security's `SecurityContextHolder` in its default mode).
- **Per-thread reusable objects:** a non-thread-safe but expensive object (`SimpleDateFormat`, a `MessageDigest`, a `Cipher`, a large `StringBuilder`) kept per thread with `ThreadLocal.withInitial`. Prefer a thread-safe alternative where one exists (`DateTimeFormatter`). With virtual threads, which are many and short-lived, a per-thread cache creates one object per task and helps nothing.
- **Crossing threads:** `CompletableFuture`, `@Async` and executors run code on other threads, which don't see the caller's `ThreadLocal`s. Capture the value and set it in the task (a decorating `Runnable`, Spring's `TaskDecorator`), and remove it at the end.
- **`InheritableThreadLocal` and pools:** pool threads are created once, so they inherit whatever the thread that first triggered their creation had, and keep it. Don't rely on inheritance with pools; pass the value into the task.
- **Undeploying web applications:** a `ThreadLocal` value whose class came from the application's class loader, left on a container thread, keeps the whole class loader alive after undeploy; Tomcat warns about these at shutdown (as I know it).
- **Scoped values:** `ScopedValue` (a preview API in JDK 21, as I know it) binds a value for the duration of a call, immutably, and is inherited by structured child tasks; there's nothing to remove and nothing to leak.
- **Faster variants:** Netty's `FastThreadLocal` gives each key an index into an array on its own thread class instead of hashing (as I know it).

## 6. Java built-ins used today, explained
> **In one line:** what each call does inside, as far as the outputs and my knowledge of the JDK go.
>
> **Picture:** the gears behind each locker door.

- **`tl.get()`** → `map = Thread.currentThread().threadLocals`; if not `null`, `map.getEntry(tl)`: `i = hash & (len − 1)`; if `table[i]` refers to `tl`, return its value; otherwise `getEntryAfterMiss` walks the run, expunging stale entries it meets, until it finds the key or an empty slot. On a miss, `setInitialValue()` stores `initialValue()` (`null` by default) and returns it. So **a `get` can insert an entry**, and the lab's Mini had to do the same (bug 11: 1,730 programs disagreed without it).
- **`tl.set(v)`** → probe from the home slot: the key found → replace the value; a stale slot met first → `replaceStaleEntry`; an empty slot → insert there, `size++`, then `cleanSomeSlots`, and `rehash` if nothing was cleaned and `size ≥ threshold`.
- **`tl.remove()`** → find the entry, `clear()` its reference, then `expungeStaleEntry` at that slot, which also tidies the rest of the run.
- **`ThreadLocal.withInitial(supplier)`:** a subclass whose `initialValue()` calls the supplier.
- **`WeakReference` and `Reference.clear()`:** a weak reference doesn't keep its referent alive; the collector clears it (sets it to `null`) once the referent is reachable only weakly. `clear()` does the same by hand, without the collector; the lab uses it to make collections repeatable.
- **`System.gc()`:** a request for a full collection; with G1, the default here, it ran one and cleared the weak reference on every run, but the JVM is allowed to ignore it (`-XX:+DisableExplicitGC`).
- **`InheritableThreadLocal`:** the `Thread` constructor copies the parent's `inheritableThreadLocals` map into the child, calling `childValue` for each value. Later changes on either side are not shared, except through a shared mutable value, as part C showed.
- **`Thread.ofVirtual().inheritInheritableThreadLocals(false)`:** a builder switch (JDK 21) that starts virtual threads with no inherited values.
- **Reflection with `--add-opens java.base/java.lang=ALL-UNNAMED`:** `setAccessible(true)` on private fields of `java.lang` classes is refused by the module system unless the package is opened to the caller; the flag opens it to code on the class path. Fine for a lab, not for production.

## 7. Common mistakes
> **In one line:** no `remove()` on pooled threads, new `ThreadLocal`s per request, big values, trusting inheritance with pools, and expecting a value on another thread.

1. **No `remove()` in a thread pool:** the next request on the thread sees the previous user's context (part C), and values pile up.
2. **A new `ThreadLocal` per request or per object** instead of one `static final`: every one becomes a stale entry when collected (section 4: 262,144 slots).
3. **Thinking weak keys prevent leaks:** only the key is weak; the value stays until its slot is cleaned or the thread ends.
4. **Large values** (a 1 MB buffer per thread) on hundreds of pool threads, or on a million virtual threads.
5. **Expecting `@Async` or `CompletableFuture.supplyAsync` code to see the caller's `ThreadLocal`.**
6. **`InheritableThreadLocal` with pools:** values copied once, at thread creation, from whoever happened to create the thread.
7. **Sharing a mutable object through `InheritableThreadLocal`** and expecting isolation: only the reference is copied.
8. **Per-thread caches on virtual threads:** one cached object per task, never reused.
9. **Calling `get()` to check whether a value exists:** it inserts the initial value.
10. **Values that reference the web application's classes left on container threads:** a class-loader leak on undeploy.

## 8. Every-corner checklist
> **In one line:** the questions to answer before shipping code that uses `ThreadLocal`.

- [ ] One `static final` `ThreadLocal` per purpose.
- [ ] `set` at the start of the unit of work, `remove` in `finally`, ideally in one filter or interceptor.
- [ ] Values small; no buffers per thread on large pools or virtual threads.
- [ ] Context passed explicitly into tasks that run on other threads (`TaskDecorator`, wrapping `Runnable`).
- [ ] No reliance on `InheritableThreadLocal` with pools; copies deep enough if used.
- [ ] `get()` not used as an existence check when the initial value matters.
- [ ] Virtual threads: no per-thread caches; consider `ScopedValue` where available.
- [ ] Container threads cleaned before undeploy (no application classes left in values).
- [ ] A heap dump check: no `ThreadLocalMap` tables with thousands of entries on pool threads.

## 9. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **Where are ThreadLocal values stored?** In a map on each `Thread` (`threadLocals`); the `ThreadLocal` object is only the key.
2. **What kind of hash table is it?** Open addressing with linear probing, a power-of-two array of entries, threshold 2/3, doubling when still 3/4 of the threshold full after removing stale entries.
3. **Why the constant `0x61c88647`?** It's 2³² divided by the golden ratio; adding it for each new `ThreadLocal` spreads consecutive keys evenly over any power-of-two table (16 keys, 16 different slots).
4. **Why are keys weak and values strong?** Weak keys let an unused `ThreadLocal` be collected even while the thread lives; values must be strong or they'd vanish while still in use. The price is stale entries whose values linger.
5. **When are stale entries cleaned?** When `get`, `set` or `remove` probes into them, by the partial sweep after inserts, during a `rehash`, or when the thread dies. Not on a schedule.
6. **How do ThreadLocals leak?** Pool threads live forever, so values set and never removed stay; a new `ThreadLocal` per request multiplies stale entries; values can pin a class loader.
7. **Why call `remove()` instead of `set(null)`?** `set(null)` keeps the entry (and the key) in the map; `remove()` deletes the entry and tidies the run.
8. **How does `InheritableThreadLocal` work?** The `Thread` constructor copies the parent's inheritable map, calling `childValue` per value; after that the two are independent.
9. **ThreadLocal and virtual threads?** Works, each virtual thread has its own map; but with millions of short-lived threads, per-thread caches don't help and large values multiply. `ScopedValue` is the intended replacement for context.
10. **Why not a `ConcurrentHashMap<Thread, V>`?** It needs coordination and a hash lookup on a shared structure (21.9–25.4 ns here against 2.31–3.10), and entries for dead threads must be removed by hand.

## 10. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"A user occasionally sees another user's name in the page header."** A request-context `ThreadLocal` without `remove()` on a pooled thread; find where it's set and add `finally { remove(); }`.
2. **"Heap grows slowly; a heap dump shows `ThreadLocalMap$Entry` arrays with hundreds of thousands of slots on worker threads."** A `ThreadLocal` created per request or per object; make it `static final`, and remove values.
3. **"Logs from `@Async` methods have no trace id."** MDC is thread-local; copy it into the task with a `TaskDecorator`.
4. **"After redeploying the web app five times, the server ran out of metaspace."** Values on container threads reference the old class loaders; remove them at the end of each request and on shutdown.
5. **"Tenant ids are wrong in background jobs."** `InheritableThreadLocal` was copied when the pool's threads were created; pass the tenant into each job.
6. **"We moved to virtual threads and memory went up."** Per-thread caches or big thread-local buffers, now one per task; share a thread-safe object or pool it.
7. **"`cache.get()` returns an empty object we never put there."** `ThreadLocal.withInitial` created it on a `get` used as an existence check.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 92 practice problems](day-92-practice-problems.md): P01–P12, each modelling one piece of the map exactly (the hash step, slots and probing, `get` storing the initial value, expunging, the partial sweep, stale-slot reuse, growth, pool leaks, inheritance), with Python cross-checks and planted bugs.
- **Quick revision:**
  - Values live in `Thread.threadLocals`; the `ThreadLocal` is the key, held weakly; the value is strong.
  - Hash step `0x61c88647`; slot `hash & (len − 1)`; linear probing; table 16, threshold 2/3, resize when 3/4 of the threshold after expunging (at the 10th, 21st, 42nd value with no stale entries).
  - Stale entries cleaned only when touched: `get` misses, `set`, `remove`, partial sweeps, rehash.
  - Pools: `set` … `finally { remove(); }`; one `static final` key per purpose.
  - Inheritable: copied at thread construction, by reference; bad with pools.
  - Timed here: `get()` 2.31–3.10 ns; `ConcurrentHashMap` by thread 21.9–25.4 ns; forgotten per-request `ThreadLocal`s left 162,254–166,221 stale 1 KB values.
