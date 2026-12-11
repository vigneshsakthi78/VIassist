# Day 20: Design an In-Memory Key-Value Store with TTL

**Goal:** design a small Redis-like store: `put`/`get`/`delete`, time-to-live per key with Redis semantics (`EXPIRE`, `PERSIST`, `TTL` codes, plain `SET` clears the TTL), **lazy** expiry on access plus an **active** sweeper driven by a min-heap with version checks, and an atomic `INCR` that is safe under many threads. Proved with 14 tests (including a forced race and a stress test) and 5 mutants.

**Run:** `java KvStoreLld.java` on JDK 21. **Practice set:** [Day 20 practice problems](day-20-practice-problems.md). Related: [Day 10 cache library](day-10-lru-lfu-cache.md), [Day 5 concurrency](day-05-concurrency-in-lld.md).

---

## 1. Words you need today
> **In one line:** key-value and expiry vocabulary, mostly borrowed from Redis.
>
> **Picture:** a wall of labelled lockers, some with a "clear out on" date.

| Word | Meaning |
|---|---|
| key-value store | a map from string keys to values, kept in memory for speed |
| TTL (time to live) | how long a key lives; after its deadline it behaves as if missing |
| deadline (`expiresAt`) | `now + ttl` at the time the TTL was set |
| lazy expiry | an expired key is removed only when someone touches it |
| active expiry (sweeper) | a background job that removes expired keys nobody touches, so memory is freed |
| min-heap | a priority queue that always gives the soonest deadline first |
| stale reminder | a heap entry for a key that has since been re-set or deleted; must be ignored |
| version | a number that changes on every write, used to tell current entries from stale reminders |
| `EXPIRE` / `PERSIST` | set a TTL on an existing key / remove its TTL |
| `TTL` codes | remaining time, −1 for "no expiry", −2 for "missing" (Redis convention since 2.8; older versions returned −1 for both). This design returns milliseconds, like Redis `PTTL`; Redis `TTL` itself returns seconds |
| `INCR` | atomic increment of a numeric value |
| `compute` | `ConcurrentHashMap` method that runs a function on one key atomically |

## 2. Requirements
> **In one line:** a fast, thread-safe map where keys can expire automatically.
>
> **Picture:** session tokens, OTPs and counters living side by side.

**Questions to ask:** Value types (strings only, or lists/hashes)? TTL precision (ms or s)? Should `SET` keep or clear an existing TTL? Must memory be freed for keys nobody reads? Atomic operations needed (increment, compare-and-set)? Memory limit and eviction? Persistence? Replication?

**Functional (agreed):**

1. `put(k, v)` and `put(k, v, ttlMs)`; a plain put clears any old TTL (Redis `SET` semantics).
2. `get` returns empty for missing or expired keys; expired keys are deleted on access.
3. A key with TTL 100 set at time 0 is gone **at** 100 (`now >= expiresAt`).
4. `delete`, `expire(k, ttl)` (live keys only), `persist(k)`, `ttl(k)` with −1/−2 codes.
5. `incr(k)`: missing or expired → 1; otherwise +1; keeps the TTL.
6. `sweep()` removes due keys without reads, skipping stale reminders.
7. `size()` counts live keys; null keys and values are rejected.

**Non-functional:** safe for many threads; no lost increments; O(1) average for get/put; sweeping costs O(log n) per expired key.

**Out of scope:** eviction under a memory limit, persistence, transactions, pub-sub (practice set).

## 3. Entities and responsibilities
> **In one line:** an immutable entry per key, a heap of reminders, and a store that keeps them consistent.
>
> **Picture:** lockers (map), a diary of clear-out dates (heap), and a caretaker (sweeper).

| Class | Responsibility |
|---|---|
| `Entry` | value, `expiresAt` (or `NO_EXPIRY`), version; immutable |
| `Expiry` | heap reminder: key, deadline, version |
| `KvStore` | map, heap, version counter, clock; `put`, `get`, `delete`, `expire`, `persist`, `ttl`, `incr`, `sweep`, `size` |

## 4. Class diagram
> **In one line:** one store owning a concurrent map of entries and a heap of reminders.
>
> **Picture:** a locker room with a diary on the caretaker's desk.

```mermaid
classDiagram
    class KvStore {
        -ConcurrentHashMap map
        -PriorityQueue heap
        -AtomicLong versions
        -LongSupplier clock
        +put(k, v, ttlMs)
        +get(k) Optional
        +delete(k) boolean
        +expire(k, ttlMs) boolean
        +persist(k) boolean
        +ttl(k) long
        +incr(k) long
        +sweep() int
        +size() long
    }
    class Entry {
        +value
        +expiresAt
        +version
    }
    class Expiry {
        +key
        +at
        +version
    }
    KvStore o-- Entry : map values
    KvStore o-- Expiry : heap
```

## 5. APIs
> **In one line:** Redis-shaped commands.
>
> **Picture:** a command line with SET, GET, DEL, EXPIRE, PERSIST, TTL, INCR.

| Method | Redis | Returns |
|---|---|---|
| `put(k, v)` / `put(k, v, ttl)` | `SET k v` / `SET k v PX ttl` | — |
| `get(k)` | `GET` | `Optional` value |
| `delete(k)` | `DEL` | true if a live key was removed |
| `expire(k, ttl)` | `PEXPIRE` | true if the key was live |
| `persist(k)` | `PERSIST` | true if a TTL was removed |
| `ttl(k)` | `PTTL` | ms left, −1, or −2 |
| `incr(k)` | `INCR` | new value |
| `sweep()` | (background) | keys removed |

## 6. Two kinds of expiry
> **In one line:** lazy expiry keeps reads correct; active expiry frees memory.
>
> **Picture:** a librarian who removes expired books when someone asks for them, plus a night shift that clears the shelves.

```mermaid
flowchart TD
    G[get key] --> E{entry exists?}
    E -- no --> M[empty]
    E -- yes --> X{now >= expiresAt?}
    X -- yes --> R[remove if unchanged, return empty]
    X -- no --> V[return value]
    S[sweep] --> P{heap top due?}
    P -- no --> D[done]
    P -- yes --> Q[pop reminder]
    Q --> C{map entry has same version and is expired?}
    C -- yes --> DEL[delete key]
    C -- no --> SKIP[stale reminder, skip]
    DEL --> P
    SKIP --> P
```

**Key decisions:**

- **Immutable entries + `compute`.** Each change replaces the entry atomically per key; readers never see half an update.
- **Conditional removal.** `map.remove(k, e)` and the version check in `removeIfCurrent` make sure we never delete a newer value that arrived after the expired one.
- **Heap with lazy deletion.** Re-setting a key does not search the heap; its old reminder simply becomes stale and is skipped. Redis instead samples random keys with TTLs; both are valid answers.
- **Injected clock.** Tests move time by setting a number, so boundaries (99 vs 100) are exact.
- **Redis semantics on purpose.** Interviewers often ask "what happens to the TTL when you overwrite?"; plain `SET` clears it, `INCR` keeps it.

## 7. The full program
> **In one line:** the store, a demo with sessions, an OTP and a counter, 14 tests and 5 mutants.
>
> **Picture:** a mini Redis on one page.

```java
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // ConcurrentHashMap, executors, barrier
import java.util.concurrent.atomic.*;                          // AtomicLong
import java.util.function.*;                                   // Predicate, LongSupplier

public class KvStoreLld {                                      // Day 20: in-memory key-value store with TTL (Redis-like semantics)
    record Entry(String value, long expiresAt, long version) { // NO_EXPIRY means "lives forever"; version tells heap entries apart
        static final long NO_EXPIRY = Long.MAX_VALUE;          // sentinel
    }
    record Expiry(String key, long at, long version) {}        // a reminder in the expiry heap

    static class KvStore {                                     // thread-safe store with lazy and active expiry
        final ConcurrentHashMap<String, Entry> map = new ConcurrentHashMap<>(); // the data
        final PriorityQueue<Expiry> heap = new PriorityQueue<>(Comparator.comparingLong(Expiry::at)); // soonest expiry first
        final AtomicLong versions = new AtomicLong();          // unique version per write
        LongSupplier clock = System::currentTimeMillis;        // injectable time
        volatile Runnable gap = () -> { };                     // test hook inside incr, to force races
        boolean expired(Entry e, long now) { return now >= e.expiresAt(); } // expired AT the deadline (TTL 100 set at 0 is gone at 100)
        void put(String k, String v) { put(k, v, -1); }        // no TTL
        void put(String k, String v, long ttlMs) {             // SET: replaces value AND any old TTL
            Objects.requireNonNull(k); Objects.requireNonNull(v); // no nulls
            long now = clock.getAsLong(), at = ttlMs < 0 ? Entry.NO_EXPIRY : now + ttlMs; // deadline
            Entry e = new Entry(v, at, versions.incrementAndGet()); // fresh version
            map.put(k, e); remember(k, e);                     // store and schedule
        }
        void remember(String k, Entry e) { if (e.expiresAt() != Entry.NO_EXPIRY) synchronized (heap) { heap.add(new Expiry(k, e.expiresAt(), e.version())); } } // only keys with a TTL
        Optional<String> get(String k) {                       // lazy expiry: an expired key is removed when touched
            Entry e = map.get(k); if (e == null) return Optional.empty(); // missing
            if (expired(e, clock.getAsLong())) { map.remove(k, e); return Optional.empty(); } // remove only if unchanged
            return Optional.of(e.value());                     // live
        }
        boolean delete(String k) { Entry e = map.remove(k); return e != null && !expired(e, clock.getAsLong()); } // true if a live key was removed
        boolean expire(String k, long ttlMs) {                 // EXPIRE: set a TTL on an existing live key
            long now = clock.getAsLong(); boolean[] done = { false }; // result holder
            map.computeIfPresent(k, (key, e) -> { if (expired(e, now)) return null; done[0] = true; Entry n = new Entry(e.value(), now + ttlMs, versions.incrementAndGet()); remember(key, n); return n; }); // atomic per key
            return done[0];                                    // false for missing or expired keys
        }
        boolean persist(String k) {                            // PERSIST: remove the TTL
            long now = clock.getAsLong(); boolean[] done = { false }; // result holder
            map.computeIfPresent(k, (key, e) -> { if (expired(e, now)) return null; if (e.expiresAt() == Entry.NO_EXPIRY) return e; done[0] = true; return withoutTtl(e); }); // atomic
            return done[0];                                    // true if a TTL was removed
        }
        Entry withoutTtl(Entry e) { return new Entry(e.value(), Entry.NO_EXPIRY, versions.incrementAndGet()); } // overridable for the mutant
        long ttl(String k) {                                   // TTL in ms: -2 missing, -1 no expiry (Redis convention)
            Entry e = map.get(k); long now = clock.getAsLong(); // read
            if (e == null || expired(e, now)) return -2;       // missing or dead
            return e.expiresAt() == Entry.NO_EXPIRY ? -1 : e.expiresAt() - now; // remaining
        }
        long incr(String k) {                                  // INCR: atomic read-modify-write, keeps the TTL
            long now = clock.getAsLong(); long[] out = new long[1]; // result holder
            map.compute(k, (key, e) -> { boolean live = e != null && !expired(e, now); long cur = live ? Long.parseLong(e.value()) : 0; gap.run(); out[0] = cur + 1; return new Entry(String.valueOf(cur + 1), live ? e.expiresAt() : Entry.NO_EXPIRY, live ? e.version() : versions.incrementAndGet()); }); // the whole step under the key's lock
            return out[0];                                     // new value
        }
        int sweep() {                                          // active expiry: pop due reminders, delete only if still current
            long now = clock.getAsLong(); int removed = 0;     // counters
            while (true) {                                     // until the soonest reminder is in the future
                Expiry x; synchronized (heap) { x = heap.peek(); if (x == null || x.at() > now) break; heap.poll(); } // due?
                if (removeIfCurrent(x, now)) removed++;        // stale reminders are skipped
            }
            return removed;                                    // for metrics
        }
        boolean removeIfCurrent(Expiry x, long now) { boolean[] r = { false }; map.computeIfPresent(x.key(), (k, e) -> { if (e.version() == x.version() && expired(e, now)) { r[0] = true; return null; } return e; }); return r[0]; } // version check
        long size() { long now = clock.getAsLong(); return map.values().stream().filter(e -> !expired(e, now)).count(); } // live keys only
    }

    // ---------- kit and mutants ----------
    static class Kit { final long[] now = { 0 }; KvStore store() { now[0] = 0; KvStore s = make(); s.clock = () -> now[0]; return s; } KvStore make() { return new KvStore(); } } // controllable clock, reset for every test (one Kit serves all tests)
    static class ExpiresLate extends Kit { @Override KvStore make() { return new KvStore() { @Override boolean expired(Entry e, long now) { return now > e.expiresAt(); } }; } } // bug: alive at the deadline
    static class SetKeepsTtl extends Kit { @Override KvStore make() { return new KvStore() { @Override void put(String k, String v, long ttl) { Entry old = map.get(k); if (ttl < 0 && old != null) { map.put(k, new Entry(v, old.expiresAt(), versions.incrementAndGet())); return; } super.put(k, v, ttl); } }; } } // bug: SET without TTL keeps the old one
    static class SweepTrustsHeap extends Kit { @Override KvStore make() { return new KvStore() { @Override boolean removeIfCurrent(Expiry x, long now) { return map.remove(x.key()) != null; } }; } } // bug: deletes keys that were re-set
    static class PersistNoop extends Kit { @Override KvStore make() { return new KvStore() { @Override Entry withoutTtl(Entry e) { return e; } }; } } // bug: TTL stays
    static class RacyIncr extends Kit { @Override KvStore make() { return new KvStore() { @Override long incr(String k) { long now = clock.getAsLong(); Entry e = map.get(k); long cur = e == null || expired(e, now) ? 0 : Long.parseLong(e.value()); gap.run(); map.put(k, new Entry(String.valueOf(cur + 1), Entry.NO_EXPIRY, versions.incrementAndGet())); return cur + 1; } }; } } // bug: read and write separately

    // ---------- test driver ----------
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static void rendezvous(CyclicBarrier b) { try { b.await(500, TimeUnit.MILLISECONDS); } catch (Exception e) { /* timeout: the other thread waits on the key lock, as it should */ } } // forced race helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one per rule
        TESTS.put("put then get", k -> { KvStore s = k.store(); s.put("a", "1"); return s.get("a").equals(Optional.of("1")) && s.get("zz").isEmpty(); }); // basics
        TESTS.put("a key with TTL 100 is gone exactly at 100", k -> { KvStore s = k.store(); s.put("a", "1", 100); k.now[0] = 99; boolean alive = s.get("a").isPresent(); k.now[0] = 100; return alive && s.get("a").isEmpty(); }); // boundary
        TESTS.put("plain SET clears an old TTL", k -> { KvStore s = k.store(); s.put("a", "1", 100); s.put("a", "2"); k.now[0] = 500; return s.get("a").equals(Optional.of("2")) && s.ttl("a") == -1; }); // Redis semantics
        TESTS.put("expire works on live keys only", k -> { KvStore s = k.store(); s.put("a", "1"); boolean set = s.expire("a", 50), missing = s.expire("nope", 50); k.now[0] = 50; return set && !missing && s.get("a").isEmpty(); }); // EXPIRE
        TESTS.put("persist removes the TTL", k -> { KvStore s = k.store(); s.put("a", "1", 100); boolean p = s.persist("a"); k.now[0] = 1000; return p && s.get("a").isPresent() && s.ttl("a") == -1; }); // PERSIST
        TESTS.put("ttl codes: remaining, -1 forever, -2 missing", k -> { KvStore s = k.store(); s.put("a", "1", 100); s.put("b", "2"); k.now[0] = 30; return s.ttl("a") == 70 && s.ttl("b") == -1 && s.ttl("c") == -2; }); // TTL
        TESTS.put("sweeper deletes expired keys nobody reads", k -> { KvStore s = k.store(); for (int i = 0; i < 5; i++) s.put("k" + i, "v", 10 * (i + 1)); k.now[0] = 30; int r = s.sweep(); return r == 3 && s.map.size() == 2; }); // k0..k2 due
        TESTS.put("sweeper skips stale reminders for re-set keys", k -> { KvStore s = k.store(); s.put("a", "1", 10); s.put("a", "2", 1000); k.now[0] = 50; int r = s.sweep(); return r == 0 && s.get("a").equals(Optional.of("2")); }); // version check
        TESTS.put("delete reports whether a live key existed", k -> { KvStore s = k.store(); s.put("a", "1"); s.put("b", "2", 5); k.now[0] = 10; return s.delete("a") && !s.delete("a") && !s.delete("b"); }); // DEL
        TESTS.put("incr starts at 1, keeps counting, keeps the TTL", k -> { KvStore s = k.store(); s.incr("c"); s.incr("c"); s.expire("c", 100); long v = s.incr("c"); return v == 3 && s.ttl("c") == 100; }); // INCR
        TESTS.put("incr on an expired key starts again from 1", k -> { KvStore s = k.store(); s.put("c", "41", 10); k.now[0] = 10; return s.incr("c") == 1; }); // expired = missing
        TESTS.put("size counts only live keys; nulls rejected", k -> { KvStore s = k.store(); s.put("a", "1"); s.put("b", "2", 5); k.now[0] = 5; return s.size() == 1 && throwsIt(() -> s.put(null, "x")) && throwsIt(() -> s.put("x", null)); }); // validation
        TESTS.put("forced race: two increments both count", k -> { KvStore s = k.store(); CyclicBarrier bar = new CyclicBarrier(2); s.gap = () -> rendezvous(bar); ExecutorService ex = Executors.newFixedThreadPool(2); try { Future<Long> a = ex.submit(() -> s.incr("hits")), b = ex.submit(() -> s.incr("hits")); a.get(5, TimeUnit.SECONDS); b.get(5, TimeUnit.SECONDS); s.gap = () -> { }; return s.get("hits").equals(Optional.of("2")); } catch (Exception e) { return false; } finally { ex.shutdownNow(); s.gap = () -> { }; } }); // atomic per key
        TESTS.put("8 threads x 1000 increments = 8000", k -> { KvStore s = k.store(); ExecutorService ex = Executors.newFixedThreadPool(8); for (int t = 0; t < 8; t++) ex.submit(() -> { for (int i = 0; i < 1000; i++) s.incr("n"); }); ex.shutdown(); try { ex.awaitTermination(20, TimeUnit.SECONDS); } catch (InterruptedException e) { return false; } return s.get("n").equals(Optional.of("8000")); }); // stress
    }
    static int failures(Kit kit, boolean print) {              // run all
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = good
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        Kit kit = new Kit(); KvStore s = kit.store();          // clock at 0
        s.put("session:asha", "token-1", 1000); s.put("config:theme", "dark"); s.put("otp:ravi", "4821", 300); // three keys
        System.out.println("t=0    ttl session " + s.ttl("session:asha") + ", config " + s.ttl("config:theme") + ", otp " + s.ttl("otp:ravi")); // 1000, -1, 300
        kit.now[0] = 300;                                      // OTP deadline
        System.out.println("t=300  get otp -> " + s.get("otp:ravi") + " (expired at its deadline)"); // lazy expiry
        s.put("session:asha", "token-2", 1000);                // re-login: new value, new TTL, old heap reminder now stale
        kit.now[0] = 1000;                                     // the old session deadline
        System.out.println("t=1000 sweep removed " + s.sweep() + " keys; session -> " + s.get("session:asha") + ", ttl " + s.ttl("session:asha")); // stale reminder skipped
        System.out.println("t=1000 incr page:views x3 -> " + s.incr("page:views") + ", " + s.incr("page:views") + ", " + s.incr("page:views") + "; live keys " + s.size()); // counter
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed; verdicts only, because thread timing varies):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("key still alive at its deadline", new ExpiresLate()); // 1
        mutants.put("plain SET keeps the old TTL", new SetKeepsTtl()); // 2
        mutants.put("sweeper trusts stale reminders", new SweepTrustsHeap()); // 3
        mutants.put("persist does nothing", new PersistNoop()); // 4
        mutants.put("incr reads and writes separately", new RacyIncr()); // 5
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
t=0    ttl session 1000, config -1, otp 300
t=300  get otp -> Optional.empty (expired at its deadline)
t=1000 sweep removed 0 keys; session -> Optional[token-2], ttl 300
t=1000 incr page:views x3 -> 1, 2, 3; live keys 3
tests on the real design:
  pass  put then get
  pass  a key with TTL 100 is gone exactly at 100
  pass  plain SET clears an old TTL
  pass  expire works on live keys only
  pass  persist removes the TTL
  pass  ttl codes: remaining, -1 forever, -2 missing
  pass  sweeper deletes expired keys nobody reads
  pass  sweeper skips stale reminders for re-set keys
  pass  delete reports whether a live key existed
  pass  incr starts at 1, keeps counting, keeps the TTL
  pass  incr on an expired key starts again from 1
  pass  size counts only live keys; nulls rejected
  pass  forced race: two increments both count
  pass  8 threads x 1000 increments = 8000
  14/14 passed
mutants (each must be killed; verdicts only, because thread timing varies):
  key still alive at its deadline: killed
  plain SET keeps the old TTL: killed
  sweeper trusts stale reminders: killed
  persist does nothing: killed
  incr reads and writes separately: killed
```

## 8. Dry run of the demo
> **In one line:** the OTP dies at its deadline, a re-login makes the old reminder stale, and the counter counts.
>
> **Picture:** a timeline from 0 to 1000 ms.

| Time | Action | Map / heap | Output |
|---|---|---|---|
| 0 | put session (TTL 1000), config (none), otp (TTL 300) | heap: otp@300 v3, session@1000 v1 | ttl 1000, −1, 300 |
| 300 | get otp | 300 >= 300 → expired; removed | Optional.empty |
| 300 | put session token-2 (TTL 1000) | entry v4 expires at 1300; heap adds session@1300 v4; session@1000 v1 is now stale | — |
| 1000 | sweep | pops otp@300 v3 (key already gone → skip), session@1000 v1 (version 4 ≠ 1 → skip); session@1300 not due | removed 0; session token-2, ttl 300 |
| 1000 | incr page:views ×3 | 1, 2, 3 (no TTL) | live keys: session, config, page:views = 3 |

## 9. Extensibility: likely follow-ups
> **In one line:** eviction, transactions, persistence and richer types build on the same entry model.
>
> **Picture:** extra modules plugged into the locker room.

| Follow-up | Change |
|---|---|
| memory limit with LRU eviction | track recency (Day 10) and evict when over the limit (practice set) |
| transactions (MULTI/EXEC) | queue commands and apply them under a store-wide lock (practice set) |
| append-only persistence | log each write; replay on startup, skipping expired keys (practice set) |
| compare-and-set | `replace(k, expected, new)` via `compute` |
| lists, hashes, sorted sets | typed values; type errors on wrong commands |
| key-space notifications | observer on expiry and delete events |
| sharding | consistent hashing across nodes (system design) |

## 10. Concurrency
> **In one line:** per-key atomicity comes from `ConcurrentHashMap.compute`; the heap has its own small lock.
>
> **Picture:** each locker has its own key; the diary has one pen.

- `incr`, `expire`, `persist` and sweeper deletions use `compute`/`computeIfPresent`, which lock only that key's bin.
- The forced race: both threads pause inside `incr` (`gap` + `CyclicBarrier`). In the real store the second thread waits for the first's `compute` to finish, so the final value is 2. The mutant reads and writes separately: both read 0 and both write 1.
- The stress test (8 threads × 1000) checks exactly 8000.
- The heap is guarded by `synchronized (heap)`; it is touched only when TTLs are set and when sweeping.
- Single-threaded alternative (Redis): one event loop executes all commands in order, so no locks are needed; it scales by running many processes.

## 11. Common mistakes
> **In one line:** key-value-store bugs that interviewers look for.
>
> **Picture:** a locker emptied while its new owner was using it.

- Off-by-one at the deadline (`>` instead of `>=`), or mixing seconds and milliseconds.
- Keeping an old TTL after a plain overwrite (or dropping it on `INCR`).
- A sweeper that trusts stale heap entries and deletes re-set keys.
- Only lazy expiry: memory grows forever with keys nobody reads.
- Scanning the whole map to sweep (O(n) per run).
- `get` then `put` for increments (lost updates).
- Unconditional `remove(k)` when expiring, deleting a value written a moment later.
- In tests: sharing a mutable clock between tests without resetting it (this program's first run failed 6 tests for exactly that reason).

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the caretaker's checklist.

- [ ] Get/put/delete; nulls rejected.
- [ ] Deadline boundary exact.
- [ ] SET clears TTL; INCR keeps it; EXPIRE only on live keys; PERSIST.
- [ ] TTL codes −1 and −2.
- [ ] Sweeper removes due keys; skips stale reminders.
- [ ] Size counts live keys only.
- [ ] Atomic INCR: forced race and stress.
- [ ] Clock injected and reset per test.

## 13. Interview questions with answers
> **In one line:** key-value-store questions.
>
> **Picture:** the interviewer typing commands into redis-cli.

1. **How do you implement TTL?** Store a deadline per key; treat `now >= deadline` as missing.
2. **Lazy or active expiry?** Both: lazy keeps reads correct; active frees memory for untouched keys.
3. **How does the sweeper find due keys quickly?** A min-heap ordered by deadline; pop while the top is due.
4. **What is a stale reminder and how do you handle it?** A heap entry for an older version of a key; compare versions and skip it.
5. **How does Redis expire keys actively?** It samples random keys with TTLs several times a second and deletes expired ones, repeating if many were expired.
6. **What happens to the TTL when you overwrite a key?** In Redis, plain `SET` clears it; `INCR` and similar commands keep it.
7. **How do you make `INCR` thread-safe?** Do the read and write in one atomic step: `compute`, a lock, or a single-threaded event loop.
8. **Why are entries immutable?** Readers see either the old or the new entry, never a mix.
9. **What does `TTL` return for missing keys?** −2; for keys without expiry −1.
10. **How would you add a memory limit?** Track size and recency; evict by LRU/LFU or only among keys with TTLs (Redis policies).
11. **How would you persist the store?** Append-only log of writes (replay on start) or periodic snapshots, or both.
12. **Why inject a clock?** Exact, fast, deterministic tests of expiry.
13. **How is this different from a cache library (Day 10)?** A store is the source of truth with commands and TTL; a cache sits in front of something slower and evicts freely.
14. **How would you scale it?** Shard keys across nodes with consistent hashing; replicate each shard.

## 14. Scenario-based questions
> **In one line:** production situations with a key-value store.
>
> **Picture:** a memory graph that keeps climbing.

1. **"Memory keeps growing though all keys have TTLs."** Only lazy expiry; add the sweeper.
2. **"A user was logged out right after logging in again."** The sweeper deleted the re-set session using a stale reminder.
3. **"OTPs work one millisecond too long."** Deadline compared with `>`.
4. **"Page counters are lower than the access logs."** Non-atomic increments.
5. **"After overwriting a config key it disappeared an hour later."** Overwrite kept the old TTL.
6. **"`TTL` returns 0 for keys that do not exist."** Use −2 for missing keys.
7. **"The sweeper pauses the server."** It scans the whole map; use the heap or bounded sampling per run.
8. **"After a restart all data was gone."** No persistence; add an append-only log.

## 15. Quick revision
> **In one line:** the store on one screen.
>
> **Picture:** lockers, a diary of deadlines, and a caretaker.

- Entry(value, expiresAt, version), immutable; expired when `now >= expiresAt`.
- Lazy expiry on access + heap sweeper with version checks.
- SET clears TTL; INCR keeps it; TTL codes −1/−2; `compute` for atomic per-key changes.
- Practice: [Day 20 practice problems](day-20-practice-problems.md).
