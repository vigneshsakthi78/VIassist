# Day 11: Design a Rate Limiter Library

**Goal:** design a reusable rate limiter: one interface, three algorithms (fixed window, sliding log, token bucket), per-key limits, a factory driven by configuration, exact boundary behaviour, and a thread-safe design proven with a forced race and a stampede.

**Run:** `java RateLimiterLld.java` on JDK 21. **Practice set:** [Day 11 practice problems](day-11-practice-problems.md).

---

## 1. Words you need today
> **In one line:** rate-limiting vocabulary.
>
> **Picture:** a turnstile that lets only a few people through per minute.

| Word | Meaning |
|---|---|
| rate limit | the most requests a client may make in a time period, e.g. 100 per minute |
| key | who the limit applies to: user id, API key, IP address, endpoint |
| fixed window | count requests in fixed clock windows (00:00–00:59, 01:00–01:59, ...) |
| sliding log | remember the time of each allowed request; count those within the last window |
| sliding window counter | approximate sliding window from the current and previous window counts |
| token bucket | a bucket fills with tokens at a steady rate up to a capacity; each request spends a token |
| leaky bucket | requests queue and leave at a fixed rate; smooths bursts |
| burst | many requests at once |
| 429 Too Many Requests | the HTTP status for a rejected request, often with a `Retry-After` header |
| micro-token | a millionth of a token, used to keep fractional refills exact with integers |

## 2. Requirements
> **In one line:** decide per key whether a request is allowed, with a choice of algorithm, exactly and safely.
>
> **Picture:** the settings page of an API gateway.

**Questions to ask:** Limit per user, IP or endpoint? Which algorithm, and is bursting allowed? Single server or distributed? What happens on rejection (drop, queue, 429)? Different limits per plan?

**Functional (agreed):**

1. `RateLimiter.tryAcquire(key, nowMs)` returns `true` (allowed) or `false` (rejected). Time is passed in.
2. Each key has its own independent limit.
3. Fixed window: at most `limit` per aligned window; the boundary millisecond belongs to the **next** window.
4. Sliding log: at most `limit` in **any** window of `windowMs`; a request exactly `windowMs` old no longer counts.
5. Token bucket: starts full at `capacity`; refills at `perSecond`; never above capacity; fractional refills are not lost.
6. A factory creates a limiter from a name, limit and window; bad configuration is rejected.

**Non-functional:** many threads call `tryAcquire` at once; the limit is never exceeded; different keys do not block each other.

**Out of scope:** distributed limits, per-plan configuration, `Retry-After` (practice set).

## 3. Entities and responsibilities
> **In one line:** a shared per-key base class handles state and locking; each algorithm only decides.
>
> **Picture:** one turnstile frame with interchangeable counting mechanisms.

| Class | Responsibility |
|---|---|
| `RateLimiter` | the one-method interface callers use |
| `PerKeyLimiter<S>` | per-key state map (`ConcurrentHashMap.computeIfAbsent`), per-key lock, test hook |
| `FixedWindow` | state `{windowStart, count}` |
| `SlidingLog` | state: a deque of allowed timestamps |
| `TokenBucket` | state `{tokensMicro, lastRefillMs}` |
| `create(...)` | factory from configuration |

## 4. Class diagram
> **In one line:** template-style base class plus three algorithm subclasses behind one interface.
>
> **Picture:** a family tree with one parent and three children.

```mermaid
classDiagram
    class RateLimiter {
        <<interface>>
        +tryAcquire(key, nowMs) boolean
    }
    class PerKeyLimiter~S~ {
        <<abstract>>
        -ConcurrentHashMap~String,S~ states
        +tryAcquire(key, nowMs) boolean
        #fresh(nowMs) S
        #decide(state, nowMs) boolean
    }
    class FixedWindow {
        -int limit
        -long windowMs
    }
    class SlidingLog {
        -int limit
        -long windowMs
    }
    class TokenBucket {
        -long capacity
        -long perSecond
    }
    RateLimiter <|.. PerKeyLimiter
    PerKeyLimiter <|-- FixedWindow
    PerKeyLimiter <|-- SlidingLog
    PerKeyLimiter <|-- TokenBucket
```

`PerKeyLimiter.tryAcquire` is a **template method**: it fixes the steps (find or create state, lock it, decide) and leaves `fresh` and `decide` to subclasses.

## 5. The three algorithms compared
> **In one line:** fixed window is cheapest but bursty at boundaries, sliding log is exact but stores timestamps, token bucket allows controlled bursts with tiny state.
>
> **Picture:** a daily allowance (fixed), a rolling 24-hour count (sliding), and a piggy bank refilled every hour (bucket).

| Algorithm | Memory per key | Exact? | Bursts | Weakness |
|---|---|---|---|---|
| fixed window | 2 numbers | per window only | up to 2× limit across a boundary | boundary burst |
| sliding log | up to `limit` timestamps | yes, any window | none beyond limit | memory for big limits |
| sliding window counter | 2–3 numbers | approximately | small | estimate, not exact |
| token bucket | 2 numbers | yes, by rate | up to capacity | burst size must be chosen |
| leaky bucket | a queue | yes | smoothed (queued) | adds latency |

The test "fixed: allows a 2× burst across the boundary (known weakness)" pins this behaviour on purpose: 6 requests between 997 ms and 1002 ms all pass with limit 3, while the sliding log allows only 3.

## 6. Exact boundaries and integer maths
> **In one line:** decide which side each boundary falls on, and keep fractions exact with integer micro-tokens.
>
> **Picture:** a ruler marked in millimetres instead of a rough guess.

- Fixed window: `now >= start + window` starts a new window, so 1000 ms is in the second window.
- Sliding log: `now - t >= window` drops an entry, so a request at 0 stops counting at exactly 1000.
- Token bucket: tokens stored in millionths. Refill `(now − last) × perSecond × 1 000 000 / 1000` micro-tokens. With 5 tokens/s and calls every 100 ms, each call adds 500 000 micro-tokens; two calls make one full token. The "drops fractional tokens" mutant rounds each refill down to whole tokens and resets the timer, so a client calling every 100 ms never gets a token back.
- Never above capacity: `min(capacity, tokens + add)`; the "no capacity cap" mutant lets a minute of idleness bank 600 tokens.

## 7. Thread safety (the concurrency angle)
> **In one line:** state is created atomically per key, and each key's read-check-write runs under that key's own lock.
>
> **Picture:** one turnstile per door, each with its own counter that only one person can click at a time.

- `computeIfAbsent` guarantees one state object per key even when the first requests arrive together.
- `synchronized (state)` makes `decide` atomic per key; different keys lock different objects, so they never wait for each other.
- Forced race: the hook `gap` sits between "read tokens" and "write tokens". With the lock, the second thread waits outside and sees 0 tokens; the "without per-key lock" mutant lets both threads read 1 token and both pass.
- Stress: 16 threads × 10 tries at the same instant must give exactly the limit for all three algorithms.
- Distributed version: the state lives in Redis, and `decide` runs as one atomic Lua script per key (practice set).
- Lock-free alternative: pack (tokens, last refill time) into one `AtomicLong` and update it with a `compareAndSet` loop; under heavy contention on one key the retries cost more than a lock, so measure before switching.
- Memory under many keys: one state object per user grows forever; evict idle keys (for example with an access-ordered map or a scheduled sweep), because a key that has been idle longer than its window has a full bucket anyway.
- Clocks: use `System.nanoTime()` (monotonic) inside one JVM; across servers, take the time from the shared store so every server agrees.
- What to say in an interview: "Per-key atomicity with `computeIfAbsent` plus a per-key lock; different users never block each other; in a cluster the check-and-spend moves into one atomic script in the shared store."

## 8. The full program
> **In one line:** three algorithms, a factory, a side-by-side demo, 12 tests and 5 mutants.
>
> **Picture:** three turnstiles at one entrance, fed the same crowd.

```java
import java.util.*;                                            // Map, ArrayDeque, List
import java.util.concurrent.*;                                 // ConcurrentHashMap, CyclicBarrier, CountDownLatch
import java.util.concurrent.atomic.AtomicInteger;              // counters
import java.util.function.*;                                   // Predicate, Supplier

public class RateLimiterLld {                                  // Day 11: a rate limiter library with three algorithms
    interface RateLimiter { boolean tryAcquire(String key, long nowMs); } // true = allowed; time is passed in

    static abstract class PerKeyLimiter<S> implements RateLimiter { // shared plumbing: one state object per key
        final ConcurrentHashMap<String, S> states = new ConcurrentHashMap<>(); // key -> state, created atomically
        volatile Runnable gap = () -> { };                     // test hook between reading and writing the state
        abstract S fresh(long nowMs);                          // new state for a first-seen key
        abstract boolean decide(S state, long nowMs);          // the algorithm; called with the state's lock held
        public boolean tryAcquire(String key, long nowMs) {    // per-key lock: different keys never block each other
            S s = states.computeIfAbsent(key, k -> fresh(nowMs)); // atomic create
            synchronized (s) { return decide(s, nowMs); }      // read-check-write is atomic for this key
        }
    }

    static class FixedWindow extends PerKeyLimiter<long[]> {   // at most `limit` per window [start, start + window)
        final int limit; final long windowMs;                  // config
        FixedWindow(int limit, long windowMs) { this.limit = limit; this.windowMs = windowMs; } // constructor
        long[] fresh(long now) { return new long[] {now - now % windowMs, 0}; } // {windowStart, count}, windows aligned to the clock
        boolean newWindow(long[] s, long now) { return now >= s[0] + windowMs; } // boundary belongs to the next window
        boolean decide(long[] s, long now) {                   // count in the current window
            if (newWindow(s, now)) { s[0] = now - now % windowMs; s[1] = 0; } // reset
            long count = s[1];                                 // read
            gap.run();                                         // test hook
            if (count >= limit) return false;                  // full
            s[1] = count + 1;                                  // write
            return true;                                       // allowed
        }
    }

    static class SlidingLog extends PerKeyLimiter<ArrayDeque<Long>> { // at most `limit` in ANY window of length windowMs
        final int limit; final long windowMs;                  // config
        SlidingLog(int limit, long windowMs) { this.limit = limit; this.windowMs = windowMs; } // constructor
        ArrayDeque<Long> fresh(long now) { return new ArrayDeque<>(); } // timestamps of allowed requests
        boolean tooOld(long t, long now) { return now - t >= windowMs; } // a request exactly one window ago no longer counts
        boolean decide(ArrayDeque<Long> log, long now) {       // drop old, then count
            while (!log.isEmpty() && tooOld(log.peekFirst(), now)) log.pollFirst(); // slide
            int size = log.size();                             // read
            gap.run();                                         // test hook
            if (size >= limit) return false;                   // full
            log.addLast(now);                                  // write
            return true;                                       // allowed
        }
    }

    static class TokenBucket extends PerKeyLimiter<long[]> {   // bucket of `capacity` tokens, refilled at `perSecond`; 1 token per request
        static final long MICRO = 1_000_000;                   // tokens are stored in millionths to keep fractions exact
        final long capacity; final long perSecond;             // config
        TokenBucket(long capacity, long perSecond) { this.capacity = capacity; this.perSecond = perSecond; } // constructor
        long[] fresh(long now) { return new long[] {capacity * MICRO, now}; } // {tokensMicro, lastRefillMs}: starts full
        void refill(long[] s, long now) {                      // add tokens for the time that passed
            long add = (now - s[1]) * perSecond * MICRO / 1000; // micro-tokens earned, exact for whole ms
            s[0] = Math.min(capacity * MICRO, s[0] + add);     // never above capacity
            s[1] = now;                                        // remember
        }
        boolean decide(long[] s, long now) {                   // refill, then spend one token
            refill(s, now);                                    // top up
            long tokens = s[0];                                // read
            gap.run();                                         // test hook
            if (tokens < MICRO) return false;                  // less than one token
            s[0] = tokens - MICRO;                             // write
            return true;                                       // allowed
        }
    }

    static RateLimiter create(String algorithm, int limit, long windowMs) { // factory used by configuration
        if (limit <= 0 || windowMs <= 0) throw new IllegalArgumentException("limit and window must be positive"); // guard
        return switch (algorithm) {                            // by name
            case "fixed" -> new FixedWindow(limit, windowMs);  // simplest
            case "sliding-log" -> new SlidingLog(limit, windowMs); // exact
            case "token-bucket" -> new TokenBucket(limit, Math.max(1, limit * 1000L / windowMs)); // limit tokens, refilled over one window
            default -> throw new IllegalArgumentException("unknown algorithm " + algorithm); // fail loudly
        };
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // builds limiters
        FixedWindow fixed(int l, long w) { return new FixedWindow(l, w); } // real
        SlidingLog log(int l, long w) { return new SlidingLog(l, w); } // real
        TokenBucket bucket(long c, long r) { return new TokenBucket(c, r); } // real
    }
    static class FixedBoundaryLate extends Kit {               // bug: the boundary millisecond still counts in the old window
        @Override FixedWindow fixed(int l, long w) { return new FixedWindow(l, w) { @Override boolean newWindow(long[] s, long now) { return now > s[0] + windowMs; } }; } // > instead of >=
    }
    static class LogKeepsBoundary extends Kit {                // bug: a request exactly one window old still counts
        @Override SlidingLog log(int l, long w) { return new SlidingLog(l, w) { @Override boolean tooOld(long t, long now) { return now - t > windowMs; } }; } // > instead of >=
    }
    static class BucketNoCap extends Kit {                     // bug: tokens pile up beyond capacity after idle time
        @Override TokenBucket bucket(long c, long r) { return new TokenBucket(c, r) { @Override void refill(long[] s, long now) { s[0] += (now - s[1]) * perSecond * MICRO / 1000; s[1] = now; } }; } // no Math.min
    }
    static class BucketWholeTokens extends Kit {               // bug: refill rounds down to whole tokens and drops the fraction
        @Override TokenBucket bucket(long c, long r) { return new TokenBucket(c, r) { @Override void refill(long[] s, long now) { long whole = (now - s[1]) * perSecond / 1000; s[0] = Math.min(capacity * MICRO, s[0] + whole * MICRO); s[1] = now; } }; } // frequent callers never refill
    }
    static class BucketNoLock extends Kit {                    // bug: read-check-write without the per-key lock
        @Override TokenBucket bucket(long c, long r) { return new TokenBucket(c, r) { @Override public boolean tryAcquire(String key, long now) { return decide(states.computeIfAbsent(key, k -> fresh(now)), now); } }; } // racy
    }

    // ---------- test driver ----------
    static Runnable rendezvous(CyclicBarrier b) { return () -> { try { b.await(500, TimeUnit.MILLISECONDS); } catch (TimeoutException | BrokenBarrierException e) { } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }; } // meet or time out
    static int allowed(RateLimiter r, String key, long... times) { int n = 0; for (long t : times) if (r.tryAcquire(key, t)) n++; return n; } // helper
    static int stampede(RateLimiter r, int threads, long now) { // all threads at the same instant
        CountDownLatch go = new CountDownLatch(1); AtomicInteger ok = new AtomicInteger(); List<Thread> ts = new ArrayList<>(); // tools
        for (int i = 0; i < threads; i++) { Thread t = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } for (int j = 0; j < 10; j++) if (r.tryAcquire("api", now)) ok.incrementAndGet(); }); ts.add(t); t.start(); } // 10 tries each
        go.countDown();                                        // fire
        for (Thread t : ts) { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } // wait
        return ok.get();                                       // must equal the limit
    }
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("fixed: 3 per second, 4th rejected", k -> allowed(k.fixed(3, 1000), "u", 0, 100, 200, 300) == 3); // limit
        TESTS.put("fixed: new window at exactly 1000 ms", k -> { FixedWindow f = k.fixed(3, 1000); allowed(f, "u", 0, 1, 2); return f.tryAcquire("u", 1000); }); // boundary
        TESTS.put("fixed: allows a 2x burst across the boundary (known weakness)", k -> allowed(k.fixed(3, 1000), "u", 997, 998, 999, 1000, 1001, 1002) == 6); // pinned behaviour
        TESTS.put("sliding log: no 2x burst across the boundary", k -> allowed(k.log(3, 1000), "u", 997, 998, 999, 1000, 1001, 1002) == 3); // exact
        TESTS.put("sliding log: entry exactly 1000 ms old is dropped", k -> { SlidingLog s = k.log(1, 1000); s.tryAcquire("u", 0); return !s.tryAcquire("u", 999) && s.tryAcquire("u", 1000); }); // boundary
        TESTS.put("bucket: burst up to capacity", k -> allowed(k.bucket(5, 1), "u", 0, 0, 0, 0, 0, 0) == 5); // starts full
        TESTS.put("bucket: refills fractions exactly (5/s, calls every 100 ms)", k -> { TokenBucket b = k.bucket(1, 5); b.tryAcquire("u", 0); return !b.tryAcquire("u", 100) && b.tryAcquire("u", 200); }); // 0.5 + 0.5 = 1 token
        TESTS.put("bucket: idle time never exceeds capacity", k -> allowed(k.bucket(2, 10), "u", 0, 0, 60_000, 60_000, 60_000) == 4); // 2, then 2 again after a minute
        TESTS.put("keys are independent", k -> { FixedWindow f = k.fixed(1, 1000); return f.tryAcquire("a", 0) && f.tryAcquire("b", 0) && !f.tryAcquire("a", 1); }); // per key
        TESTS.put("factory builds by name, rejects bad config", k -> create("sliding-log", 2, 1000) instanceof SlidingLog && throwsIt(() -> create("magic", 2, 1000)) && throwsIt(() -> create("fixed", 0, 1000))); // factory
        TESTS.put("forced race: 1 token, 2 threads, 1 allowed", k -> { TokenBucket b = k.bucket(1, 1); b.gap = rendezvous(new CyclicBarrier(2)); AtomicInteger ok = new AtomicInteger(); List<Thread> ts = new ArrayList<>(); for (int i = 0; i < 2; i++) { Thread t = new Thread(() -> { if (b.tryAcquire("api", 0)) ok.incrementAndGet(); }); ts.add(t); t.start(); } for (Thread t : ts) { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } return ok.get() == 1; }); // deterministic race
        TESTS.put("16 threads x 10 tries: exactly the limit (all 3 algorithms)", k -> stampede(k.fixed(25, 1000), 16, 5) == 25 && stampede(k.log(25, 1000), 16, 5) == 25 && stampede(k.bucket(25, 1), 16, 5) == 25); // stress
    }
    static int failures(Kit kit, boolean print) {              // run all tests
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        System.out.println("demo: 3 requests per 1000 ms, the same traffic through each algorithm"); // compare
        long[] traffic = {0, 100, 200, 300, 990, 1000, 1010, 1020, 1500, 2100}; // request times in ms
        for (String alg : List.of("fixed", "sliding-log", "token-bucket")) { // each algorithm
            RateLimiter r = create(alg, 3, 1000);              // from the factory
            StringBuilder sb = new StringBuilder();            // + allowed, - rejected
            for (long t : traffic) sb.append(r.tryAcquire("user1", t) ? '+' : '-'); // run
            System.out.println("  " + String.format("%-13s", alg) + sb); // one line per algorithm
        }
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("fixed window boundary late", new FixedBoundaryLate()); // bug 1
        mutants.put("sliding log keeps boundary entry", new LogKeepsBoundary()); // bug 2
        mutants.put("bucket without capacity cap", new BucketNoCap()); // bug 3
        mutants.put("bucket drops fractional tokens", new BucketWholeTokens()); // bug 4
        mutants.put("bucket without per-key lock", new BucketNoLock()); // bug 5
        for (var m : mutants.entrySet()) {                     // each
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed" : "SURVIVED")); // verdict only: the stress test can catch the lock-free mutant a varying number of times
        }
    }
}
```

Real output (JDK 21):

```text
demo: 3 requests per 1000 ms, the same traffic through each algorithm
  fixed        +++--+++-+
  sliding-log  +++--+--++
  token-bucket +++-+++-++
tests on the real design:
  pass  fixed: 3 per second, 4th rejected
  pass  fixed: new window at exactly 1000 ms
  pass  fixed: allows a 2x burst across the boundary (known weakness)
  pass  sliding log: no 2x burst across the boundary
  pass  sliding log: entry exactly 1000 ms old is dropped
  pass  bucket: burst up to capacity
  pass  bucket: refills fractions exactly (5/s, calls every 100 ms)
  pass  bucket: idle time never exceeds capacity
  pass  keys are independent
  pass  factory builds by name, rejects bad config
  pass  forced race: 1 token, 2 threads, 1 allowed
  pass  16 threads x 10 tries: exactly the limit (all 3 algorithms)
  12/12 passed
mutants (each must be killed by at least one test):
  fixed window boundary late: killed
  sliding log keeps boundary entry: killed
  bucket without capacity cap: killed
  bucket drops fractional tokens: killed
  bucket without per-key lock: killed
```

## 9. Dry run of the demo
> **In one line:** ten requests at fixed times, limit 3 per 1000 ms, through each algorithm.
>
> **Picture:** three rows of green ticks and red crosses.

Times: 0, 100, 200, 300, 990, 1000, 1010, 1020, 1500, 2100.

| Time | Fixed window | Sliding log (entries counted) | Token bucket (tokens before → after) |
|---|---|---|---|
| 0 | + (1) | + [0] | 3 → 2 + |
| 100 | + (2) | + [0,100] | 2.3 → 1.3 + |
| 200 | + (3) | + [0,100,200] | 1.6 → 0.6 + |
| 300 | − full | − 3 entries | 0.9 − |
| 990 | − full | − 3 entries | 2.97 → 1.97 + |
| 1000 | + new window (1) | + (0 dropped) [100,200,1000] | 2.0 → 1.0 + |
| 1010 | + (2) | − 3 entries | 1.03 → 0.03 + |
| 1020 | + (3) | − 3 entries | 0.06 − |
| 1500 | − full | + (100, 200 dropped) [1000,1500] | 1.5 → 0.5 + |
| 2100 | + new window | + (1000 dropped) [1500,2100] | 2.3 → 1.3 + |

Fixed window lets 6 through between 0 and 1020 (two windows); the sliding log never lets more than 3 into any 1000 ms span; the token bucket allows a steady 3 per second with a burst at the start and smooth refills.

## 10. Extensibility: likely follow-ups
> **In one line:** new algorithms, per-plan limits, retry hints and distributed state plug into the same interface.
>
> **Picture:** new turnstile models fitting the same door frame.

| Follow-up | Change |
|---|---|
| sliding window counter (memory-cheap, almost exact) | new subclass (practice set) |
| `Retry-After` hint | return a decision with "wait ms" instead of a boolean (practice set) |
| different limits per plan (free 10/min, pro 100/min) | a limiter registry keyed by plan (practice set) |
| several limits at once (10/s and 1000/day) | a composite limiter that allows only if all allow, without consuming on rejection (practice set) |
| distributed | Redis with an atomic Lua script per key |
| memory cleanup for idle keys | evict states not used for a while (a cache with TTL, Day 10) |
| weighted requests (cost 5 tokens) | `tryAcquire(key, now, cost)` |

## 11. Common mistakes
> **In one line:** rate-limiter bugs that let floods through or block good users.
>
> **Picture:** a turnstile stuck open, or one stuck shut.

- Using wall-clock time inside the algorithm, which makes tests flaky.
- Off-by-one at window boundaries.
- Losing fractional refills; letting tokens grow without a cap.
- A global lock for all keys (slow) or no lock at all (over-admits under load).
- Check and increment in two steps without atomicity.
- Unbounded per-key state for millions of IPs (memory leak).
- Composite limits that consume from one limiter even when another rejects.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the gateway's go-live checklist.

- [ ] Time injected; boundaries defined and tested.
- [ ] Each algorithm's rule tested with exact numbers.
- [ ] Known weaknesses stated (fixed-window burst).
- [ ] Fractions exact; capacity capped.
- [ ] Per-key isolation; atomic state creation.
- [ ] Per-key lock; forced race; stress test.
- [ ] Factory validates configuration.
- [ ] Idle-key cleanup and distributed plan described.

## 13. Interview questions with answers
> **In one line:** rate-limiter questions.
>
> **Picture:** the interviewer drawing a timeline on the board.

1. **Which algorithm would you choose for an API?** Token bucket: tiny state, allows reasonable bursts, steady average rate.
2. **What is the fixed-window problem?** Up to twice the limit can pass in a short span across the boundary.
3. **How does the sliding log fix it?** It counts requests in the last `windowMs` from *now*, so no span exceeds the limit.
4. **Why not always use the sliding log?** Memory grows with the limit per key; for large limits use the sliding window counter.
5. **How do you keep token refills exact?** Integer micro-tokens and computing refills from elapsed time, never rounding per call.
6. **How do you make it thread-safe?** Atomic state creation per key and a per-key lock (or CAS on an immutable state).
7. **How do you rate-limit across many servers?** Shared state in Redis with an atomic script per key, or local limits with a share of the global budget.
8. **What should the client see when rejected?** HTTP 429 with `Retry-After`.
9. **How do you clean up state for millions of IPs?** Store states in a cache with TTL; idle keys disappear.
10. **What is a template method here?** `PerKeyLimiter.tryAcquire` fixes the steps; subclasses fill in `fresh` and `decide`.
11. **How do you test a rate limiter without sleeping?** Pass times as numbers; tests jump the clock.
12. **Token bucket vs leaky bucket?** Token bucket allows bursts up to capacity; leaky bucket queues and outputs at a constant rate.
13. **How do you combine per-second and per-day limits?** Check all, and consume from all only if all allow.
14. **Where should the limiter run?** At the edge (API gateway) for cheap rejection, plus inside services for internal protection.

## 14. Scenario-based questions
> **In one line:** incidents and requests from production.
>
> **Picture:** the on-call engineer's phone at 3 a.m.

1. **"Users get blocked right after midnight even though they made few requests."** Probably a daily fixed window with a timezone bug; align windows explicitly and test.
2. **"A bot sends 200 requests at 11:59:59 and 200 at 12:00:00."** Fixed-window boundary burst; switch to sliding log, sliding counter or token bucket.
3. **"Memory keeps growing on the gateway."** Per-IP states are never removed; add TTL-based cleanup.
4. **"Limits are exceeded under heavy load."** Missing per-key atomicity; add the lock and a forced-race test.
5. **"We added a second gateway and limits doubled."** Each node counts separately; centralise state or split the budget.
6. **"Premium users need higher limits."** A registry of limiters per plan, chosen by the user's plan.
7. **"Clients retry immediately and make it worse."** Return `Retry-After`; clients use exponential backoff with jitter.
8. **"Some endpoints are expensive."** Weighted tokens: costly endpoints spend more tokens.

## 15. Quick revision
> **In one line:** the rate limiter on one screen.
>
> **Picture:** the turnstile's spec plate.

- Interface + per-key template + three algorithms + factory.
- Fixed: cheap, 2× boundary burst. Sliding log: exact, stores timestamps. Token bucket: bursts up to capacity, steady rate.
- Boundaries: next window at `>=`; drop at `>=`; micro-tokens; cap at capacity.
- `computeIfAbsent` + per-key lock; forced race; stampede.
- Practice: [Day 11 practice problems](day-11-practice-problems.md).
